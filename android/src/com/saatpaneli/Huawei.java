package com.saatpaneli;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

/** Huawei Watch Fit 2 over RFCOMM. Port of huawei_watch.py (protocol as in Gadgetbridge). Blocking API. */
@SuppressLint("MissingPermission")
public class Huawei {
    static final UUID SPP = UUID.fromString("82FF3820-8411-400C-B85A-55BDB32CF060");
    static final long OK = 100000;
    static final String GROUP_ID = "7B0BC0CBCE474F6C238D9661C63400B797B166EA7849B3A370FC73A9A236E989";
    static final String SECRET_V1 = "70FB6C24035FDB552F38898AEEDE3F69";
    static final String SECRET_V2 = "93ACDEF76ACB09857DBFE5261AABCD78";
    static final String SECRET_V3 = "9C2763A9CCE134766DE3FF6118200553";
    static final Map<Integer, int[]> CANDIDATES = new LinkedHashMap<>();
    static {
        CANDIDATES.put(0x01, new int[]{0x04, 0x07, 0x08, 0x09, 0x0A, 0x0D, 0x0E, 0x10, 0x11, 0x12, 0x13, 0x14, 0x1B, 0x1A, 0x1D,
                0x21, 0x22, 0x23, 0x24, 0x29, 0x2A, 0x2B, 0x32, 0x2E, 0x31, 0x30, 0x35, 0x36, 0x37, 0x2F});
        CANDIDATES.put(0x02, new int[]{0x01, 0x04, 0x05, 0x06, 0x07, 0x08});
        CANDIDATES.put(0x03, new int[]{0x01, 0x03, 0x04});
        CANDIDATES.put(0x07, new int[]{0x01, 0x03, 0x05, 0x07, 0x08, 0x09, 0x0A, 0x0E, 0x10, 0x13, 0x16, 0x15, 0x17, 0x18,
                0x1B, 0x1C, 0x1D, 0x1E, 0x21, 0x22, 0x23, 0x24, 0x25, 0x28, 0x29, 0x06, 0x1F});
        CANDIDATES.put(0x08, new int[]{0x01, 0x02, 0x03});
        CANDIDATES.put(0x09, new int[]{0x01, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F});
        CANDIDATES.put(0x0B, new int[]{0x01, 0x03});
        CANDIDATES.put(0x0C, new int[]{0x01});
        CANDIDATES.put(0x0F, new int[]{0x01, 0x03, 0x05, 0x06, 0x07, 0x08, 0x0A, 0x0B, 0x0C});
        CANDIDATES.put(0x17, new int[]{0x01, 0x04, 0x06, 0x07, 0x0B, 0x0C, 0x10, 0x12, 0x15, 0x17});
        CANDIDATES.put(0x18, new int[]{0x01, 0x02, 0x04, 0x05, 0x06, 0x09});
        CANDIDATES.put(0x19, new int[]{0x01, 0x04});
        CANDIDATES.put(0x20, new int[]{0x01, 0x02, 0x03, 0x04, 0x09, 0x0A});
        CANDIDATES.put(0x25, new int[]{0x02, 0x04, 0x0E});
        CANDIDATES.put(0x27, new int[]{0x01, 0x0E});
        CANDIDATES.put(0x2D, new int[]{0x01});
    }
    static final String[] MEDIA = {null, "play", "pause", "prev", "next", "volup", "voldown"};

    public static class Err extends Exception {
        Err(String m) { super(m); }
    }

    final Context ctx;
    final String mac;
    final Sink sink;
    private BluetoothSocket sock;
    private InputStream in;
    private OutputStream out;
    volatile boolean alive, ready;
    private final Object cv = new Object();
    private final Map<Integer, Tlv> waiting = new HashMap<>();
    private static final Tlv PENDING = new Tlv();
    private final Object reqLock = new Object(), sendLock = new Object();
    int sliceSize = 0xF4, dst = 0, encryptMethod = 0, authVersion = 1, protocolVersion = 0;
    private byte[] key;
    int contentLen = 127;
    private int notifId = 0;
    private long[] weatherBits;
    final Set<Integer> cmds = new HashSet<>();
    byte[] caps = new byte[0];
    private final List<long[]> rri = new ArrayList<>();
    boolean hrRunning;
    String androidId, authkey;
    final Map<String, String> info = new HashMap<>();

    public Huawei(Context ctx, String mac, Sink sink) {
        this.ctx = ctx.getApplicationContext();
        this.mac = mac.toUpperCase(Locale.US);
        this.sink = sink;
        loadState();
    }

    // ---------- pairing key storage ----------
    private SharedPreferences sp() { return ctx.getSharedPreferences("hw_state", Context.MODE_PRIVATE); }

    private void loadState() {
        SharedPreferences p = sp();
        androidId = p.getString("androidId_" + mac, null);
        authkey = p.getString("authkey_" + mac, null);
        if (androidId == null) {
            // first run: reuse the PC panel's pairing (bundled in assets), so the watch knows us already
            try (InputStream is = ctx.getAssets().open("huawei_state.json")) {
                JSONObject all = new JSONObject(new String(St.readAll(is), StandardCharsets.UTF_8));
                JSONObject st = all.optJSONObject(mac);
                if (st != null) {
                    androidId = st.optString("androidId", null);
                    authkey = st.optString("authkey", null);
                }
            } catch (Exception ignored) {
            }
            if (androidId == null) androidId = Hex.of(Hex.rand(16));
            saveState();
        }
    }

    private void saveState() {
        SharedPreferences.Editor e = sp().edit().putString("androidId_" + mac, androidId);
        if (authkey != null) e.putString("authkey_" + mac, authkey); else e.remove("authkey_" + mac);
        e.apply();
    }

    /** Forget the PC's pairing and bind this phone as a new device on the next connect (PIN + confirm on the watch). */
    public void newPairing() {
        androidId = Hex.of(Hex.rand(16));
        authkey = null;
        sp().edit().putString("name_" + mac, android.os.Build.MODEL).apply();
        saveState();
    }

    boolean gcm() { return dst == 4 || encryptMethod == 1; }

    private static int k(int sid, int cid) { return (sid << 8) | cid; }

    // ---------- transport ----------
    private void open() throws Err {
        BluetoothAdapter ad = ctx.getSystemService(BluetoothManager.class).getAdapter();
        if (ad == null || !ad.isEnabled()) throw new Err("telefonun Bluetooth'u kapalı");
        BluetoothDevice dev = ad.getRemoteDevice(mac);
        if (dev.getBondState() != BluetoothDevice.BOND_BONDED)
            throw new Err("saat bu telefonla eşleşmemiş (Ayarlar sekmesi > Huawei'yi Bluetooth'ta eşleştir)");
        ad.cancelDiscovery();
        BluetoothSocket s = null;
        IOException last = null;
        for (int attempt = 0; attempt < 2 && s == null; attempt++) {
            BluetoothSocket t = null;
            try {
                t = attempt == 0 ? dev.createRfcommSocketToServiceRecord(SPP) : dev.createInsecureRfcommSocketToServiceRecord(SPP);
                t.connect();
                s = t;
            } catch (IOException e) {
                last = e;
                try { if (t != null) t.close(); } catch (IOException ignored) { }
            }
        }
        if (s == null) throw new Err("saate ulaşılamadı (" + (last != null ? last.getMessage() : "?") +
                "). Saat yakında mı, bilgisayardaki panel kapalı mı?");
        try {
            in = s.getInputStream();
            out = s.getOutputStream();
        } catch (IOException e) {
            throw new Err("soket açılamadı: " + e.getMessage());
        }
        sock = s;
        alive = true;
        Thread th = new Thread(this::reader, "huawei-rx");
        th.setDaemon(true);
        th.start();
    }

    public void close() {
        alive = ready = false;
        BluetoothSocket s = sock;
        sock = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
        synchronized (cv) { cv.notifyAll(); }
    }

    private void send(int sid, int cid, Tlv tlv, boolean encrypted, boolean sliced) throws Err {
        sendBody(sid, cid, tlv.serialize(), encrypted, sliced);
    }

    /** Body may be TLV or raw bytes (file data records); encryption wraps it in 7C/7D/7E. */
    private void sendBody(int sid, int cid, byte[] body, boolean encrypted, boolean sliced) throws Err {
        if (encrypted) {
            try {
                byte[] iv = dst == 4 ? Hex.rand(16) : Hex.cat(Hex.rand(12), new byte[]{0, 0, 0, 1});
                byte[] ct = gcm() ? Hex.gcm(true, key, iv, null, body) : Hex.cbc(true, key, iv, body);
                body = new Tlv().u8(0x7C, 1).put(0x7D, iv).put(0x7E, ct).serialize();
            } catch (Exception e) {
                throw new Err("şifreleme hatası: " + e);
            }
        }
        synchronized (sendLock) {
            if (sock == null) throw new Err("saat bağlı değil");
            try {
                for (byte[] f : Tlv.frames(sid, cid, body, sliceSize, sliced)) out.write(f);
                out.flush();
            } catch (IOException e) {
                throw new Err("gönderilemedi: " + e.getMessage());
            }
        }
    }

    void send(int sid, int cid, Tlv tlv) throws Err { send(sid, cid, tlv, true, true); }

    private void reader() {
        Tlv.Reassembler rx = new Tlv.Reassembler();
        byte[] buf = new byte[4096];
        try {
            while (alive) {
                int n = in.read(buf);
                if (n < 0) break;
                for (Object[] item : rx.feed(buf, n)) {
                    int sid = (Integer) item[0], cid = (Integer) item[1];
                    Tlv t = Tlv.parse((byte[]) item[2]);
                    byte[] enc = t.get(0x7C);
                    if (key != null && enc != null && enc.length == 1 && enc[0] == 1) {
                        try {
                            byte[] iv = t.get(0x7D), ct = t.get(0x7E);
                            t = Tlv.parse(gcm() ? Hex.gcm(false, key, iv, null, ct) : Hex.cbc(false, key, iv, ct));
                        } catch (Exception e) {
                            St.log(String.format("Huawei: çözülemeyen paket %02X/%02X", sid, cid));
                            continue;
                        }
                    }
                    boolean taken = false;
                    synchronized (cv) {
                        if (waiting.get(k(sid, cid)) == PENDING) {
                            waiting.put(k(sid, cid), t);
                            cv.notifyAll();
                            taken = true;
                        }
                    }
                    if (!taken && ready) {
                        try {
                            handleAsync(sid, cid, t);
                        } catch (Exception e) {
                            St.log(String.format("Huawei paketi işlenemedi %02X/%02X: %s", sid, cid, e.getMessage()));
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        } finally {
            boolean was = alive;
            alive = ready = false;
            synchronized (cv) { cv.notifyAll(); }
            if (was) sink.ev("hw", "status", "disconnected");
        }
    }

    Tlv ask(int sid, int cid, Tlv tlv, boolean encrypted, long timeoutMs, boolean sliced, boolean check) throws Err {
        Tlv t;
        synchronized (reqLock) {
            synchronized (cv) { waiting.put(k(sid, cid), PENDING); }
            try {
                send(sid, cid, tlv, encrypted, sliced);
                long end = System.currentTimeMillis() + timeoutMs;
                synchronized (cv) {
                    while (waiting.get(k(sid, cid)) == PENDING && alive) {
                        long left = end - System.currentTimeMillis();
                        if (left <= 0) break;
                        try { cv.wait(left); } catch (InterruptedException e) { break; }
                    }
                    t = waiting.get(k(sid, cid));
                }
            } finally {
                synchronized (cv) { waiting.remove(k(sid, cid)); }
            }
        }
        if (t == null || t == PENDING)
            throw new Err(!alive ? "saat bağlantısı koptu" : String.format("saat yanıt vermedi (%02X/%02X)", sid, cid));
        if (check && t.has(0x7F) && t.num(0x7F, OK) != OK)
            throw new Err(String.format("saat hata kodu döndü %02X/%02X: %s", sid, cid, Hex.of(t.get(0x7F))));
        return t;
    }

    Tlv ask(int sid, int cid, Tlv tlv) throws Err { return ask(sid, cid, tlv, true, 5000, true, true); }

    Tlv tryAsk(int sid, int cid, Tlv tlv, long timeoutMs, boolean check) {
        try {
            return ask(sid, cid, tlv, true, timeoutMs, true, check);
        } catch (Err e) {
            St.log("Huawei: " + e.getMessage());
            return null;
        }
    }

    // ---------- packets the watch sends by itself ----------
    private void handleAsync(int sid, int cid, Tlv t) throws Err {
        int key = k(sid, cid);
        java.util.concurrent.BlockingQueue<Object[]> uq = upQ;
        if (uq != null && (sid == 0x28 || key == k(0x27, 0x05))) {   // file upload in progress
            uq.offer(new Object[]{sid, cid, t});
            return;
        }
        if (key == k(0x02, 0x10)) {                    // reply typed / picked on the watch
            int type = (int) t.num(1, 0), enc = (int) t.num(2, 0);
            String rk = t.has(4) ? t.str(4) : "";
            byte[] raw = t.get(6);
            String text = raw == null ? "" : new String(raw, enc == 3 ? java.nio.charset.StandardCharsets.UTF_16 : java.nio.charset.StandardCharsets.UTF_8);
            St.log("Huawei yanıt: tür " + type + ", anahtar " + rk + ", metin \"" + text + "\"");
            if (type == 1) send(0x02, 0x10, new Tlv().u8(7, 0xFF));   // SMS reply ack, as Gadgetbridge
            if (!rk.isEmpty() && !text.isEmpty()) sink.ev("hw", "reply", new String[]{rk, text, String.valueOf(type)});
            return;
        }
        if (key == k(0x04, 0x02)) {                    // "message" on the call screen: 02 = number, 03 = text
            String num = t.has(2) ? t.str(2) : "", text = t.has(3) ? t.str(3) : "";
            St.log("Huawei aramaya mesajla cevap: \"" + text + "\"");
            callMsgId = -1;
            if (!text.isEmpty()) sink.ev("hw", "call_sms", new String[]{num, text});
            return;
        }
        if (key == k(0x04, 0x01)) {                    // call buttons on the watch: 1 reject, 2 accept
            int a = first(t.get(1));
            St.log("Huawei arama tuşu: " + Hex.of(t.serialize()));
            callMsgId = -1;
            sink.ev("hw", "call", a == 2 ? "accept" : "reject");
            return;
        }
        if (key == k(0x01, 0x27)) {                    // battery changed
            int lvl = t.has(1) ? t.i(1, 0) : first(t.get(2));
            sink.ev("hw", "battery", lvl);
        } else if (key == k(0x01, 0x10)) {             // phone info request
            if (t.num(0x7F, 0) == OK && t.items.size() == 1) return;
            Tlv r = new Tlv();
            for (Tlv.Item it : t.items) {
                int tag = it.tag;
                if (tag == 0x00 || tag == 0x0F) continue;
                if (tag == 0x02 || tag == 0x04 || tag == 0x15) r.put(tag);
                else if (tag == 0x08) r.put(tag, "14");
                else if (tag == 0x11) r.put(tag, Hex.parse("5F5FA398"));
                else r.u8(tag, 0);
            }
            send(0x01, 0x10, r);
        } else if (key == k(0x01, 0x38)) {             // permission check
            // permission 1 = SMS (asked when "message" is pressed on the call screen). Status 0 made the watch say
            // "give the Health app the SMS permission", so answer 1 for SMS when this app may send SMS.
            byte[] perm = t.get(1);
            int p = perm == null ? 0 : perm.length >= 2 ? ((perm[0] & 0xFF) << 8) | (perm[1] & 0xFF) : perm[0] & 0xFF;
            boolean sms = ctx.checkSelfPermission(android.Manifest.permission.SEND_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
            int status = p == 1 ? (sms ? 1 : 0) : 0;
            St.log("Huawei izin sorusu: " + Hex.of(t.serialize()) + " → durum " + status + (p == 1 ? (sms ? " (SMS izni var)" : " (SMS izni yok)") : ""));
            send(0x01, 0x38, new Tlv().put(1, perm != null ? perm : new byte[2]).u16(2, status));
        } else if (key == k(0x0F, 0x04)) {             // watch asks for weather
            St.log("Huawei hava isteği: " + Hex.of(t.serialize()));
            if (t.num(0x7F, 0) == 0x186AA) {
                // the watch often asks twice at once; a second full send restarts (0F/09) right after the forecast
                // and after each send it asks again every few seconds; resending restarts its screen each time
                // ("updating" -> 127 -> real values), so within a minute of a send keep what it already has
                long nowMs = System.currentTimeMillis();
                if (nowMs - lastWeatherReq <= 5000) St.log("Huawei hava isteği tekrarı atlandı");
                else if (nowMs - lastWeatherSent < 60000) St.log("Huawei hava isteği atlandı (1 dk içinde gönderildi)");
                else sink.ev("hw", "weather_request", null);
                lastWeatherReq = nowMs;
            }
            else send(0x0F, 0x04, new Tlv().u32(1, OK), false, true);
        } else if (key == k(0x0B, 0x01)) {             // find phone
            St.log("Huawei telefonu bul paketi: " + Hex.of(t.serialize()));
            sink.ev("hw", "findphone", first(t.get(1)) == 1);   // GB: start = (tag 1 == 1)
        } else if (sid == 0x0B) {                       // any other find-phone packet from the watch = stop ringing
            St.log(String.format("Huawei telefonu bul %02X/%02X: %s", sid, cid, Hex.of(t.serialize())));
            sink.ev("hw", "findphone", false);
        } else if (key == k(0x25, 0x01)) {             // music screen opened
            send(0x25, 0x01, new Tlv().u32(0x7F, OK));
            musicInfo();
        } else if (key == k(0x19, 0x05)) {             // live HR (RR intervals)
            long now = System.currentTimeMillis();
            if (t.has(0x82)) {
                for (byte[] e : t.sub(0x82).all(0x83)) {
                    Tlv s = Tlv.parse(e);
                    long r = s.num(4, 0), q = s.num(5, 0);
                    if (q != 0 && r >= 250 && r <= 2500) rri.add(new long[]{now, r});
                }
            }
            Iterator<long[]> it = rri.iterator();
            while (it.hasNext()) if (now - it.next()[0] > 8000) it.remove();
            while (rri.size() > 12) rri.remove(0);
            if (!rri.isEmpty()) {
                long sum = 0;
                for (long[] x : rri) sum += x[1];
                sink.ev("hw", "hr", (int) Math.round(60000.0 / (sum / (double) rri.size())));
            }
        } else if (key == k(0x27, 0x05)) {             // watchface install confirm
            send(0x27, 0x05, new Tlv().put(1, nz(t.get(1))).put(2, nz(t.get(2))).u32(0x7F, OK));
        } else if (sid == 0x37 || key == k(0x25, 0x02) || key == k(0x19, 0x01) || key == k(0x01, 0x2A)) {
            // acks we don't wait for
        } else if (key == k(0x01, 0x29)) {             // camera remote
            sink.ev("hw", "shutter", first(t.get(1)));
        } else if (key == k(0x25, 0x03)) {             // music button
            byte[] v = t.get(1);
            int b = v != null && v.length > 0 ? v[v.length - 1] & 0xFF : 0;
            if (b != 0x64) St.log("Huawei müzik tuşu: " + t);   // 0x64 (left the music screen) comes very often
            // 0x64 / 100 = the watch left the music screen: no ack, no info (as Gadgetbridge)
            if (t.has(2) || (b >= 1 && b <= 6)) send(0x25, 0x03, new Tlv().u32(0x7F, OK));
            if (t.has(2) && (b == 0 || b == 5 || b == 6)) {
                sink.ev("hw", "media", "vol:" + first(t.get(2)));   // the watch's volume slider: absolute level
            } else if (b < MEDIA.length && MEDIA[b] != null) {
                sink.ev("hw", "media", MEDIA[b]);
                // answer at once, still "playing": a late or "paused" answer makes the watch say "start music on the phone".
                // The new song's name follows when the player has switched.
                if (b == 3 || b == 4) musicInfo(3);
            }
        } else {
            St.log(String.format("Huawei: saattan paket %02X/%02X %s", sid, cid, t));
        }
    }

    private static int first(byte[] b) { return b != null && b.length > 0 ? b[0] & 0xFF : 0; }
    private static byte[] nz(byte[] b) { return b != null ? b : new byte[0]; }

    void musicInfo() throws Err { musicInfo(-1); }

    /** Sends the now-playing info. Play state uses Android's PlaybackState numbers (3 playing, 2 paused, 0 none);
     *  state >= 0 overrides it. */
    void musicInfo(int state) throws Err {
        Object[] m = sink.music();
        int s = state >= 0 ? state : (Integer) m[2];
        St.log("Huawei müzik bilgisi: " + m[1] + (((String) m[0]).isEmpty() ? "" : " – " + m[0])
                + " (" + (s == 3 ? "çalıyor" : s == 2 ? "duraklatıldı" : "müzik yok") + ", ses " + m[4] + ")");
        send(0x25, 0x02, new Tlv().put(1, (String) m[0]).put(2, (String) m[1]).u8(3, s)
                .u8(4, (Integer) m[3]).u8(5, (Integer) m[4]));
    }

    // ---------- link setup ----------
    private void linkParams() throws Err {
        Tlv t = ask(0x01, 0x01, new Tlv().put(1).put(2).put(3).put(4), false, 5000, false, true);
        sliceSize = t.i(2, 0xF4);
        byte[] a5 = t.get(5);
        authVersion = a5 != null && a5.length > 1 ? a5[1] & 0xFF : 1;
        dst = t.i(7, 0);
        encryptMethod = t.i(0x0C, 0);
        protocolVersion = t.i(1, 0);
    }

    private int securityNegotiation() throws Err {
        int authMode = dst == 4 ? 4 : 2;
        Tlv tl = new Tlv().u8(1, authMode).u8(2, 1).put(5, androidId.getBytes(StandardCharsets.US_ASCII)).u8(3, 1).u8(4, 0);
        if (authMode == 4) tl.put(6).put(7, sp().getString("name_" + mac, "PC"));
        if (encryptMethod == 1) tl.u8(0x0D, 1);
        Tlv t = ask(0x01, 0x33, tl, false, 5000, true, false);
        int authType = -1, pw = -1;
        if (t.has(1)) {
            int v = first(t.get(1));
            if (v == 1) authType = 0x186A0;
            if (v == 4) pw = 4;
        }
        if (t.has(2) && t.get(2).length > 0) {
            authType = t.get(2)[0];
            if (pw != -1) authType ^= pw;
        }
        if (t.has(0x7F) && t.get(0x7F).length > 0) authType = t.get(0x7F)[0];
        return authType;
    }

    private byte[] pincode() throws Err {
        Tlv t = ask(0x01, 0x2C, new Tlv().put(1), false, 5000, true, true);
        byte[] enc = t.get(1), iv = t.get(2);
        String sec = authVersion == 1 || authVersion == 4 ? SECRET_V1 : authVersion == 2 ? SECRET_V2 : SECRET_V3;
        try {
            return encryptMethod == 1 ? Hex.gcm(false, Hex.parse(sec), iv, null, enc) : Hex.cbc(false, Hex.parse(sec), iv, enc);
        } catch (Exception e) {
            throw new Err("PIN çözülemedi: " + e);
        }
    }

    // ---------- HiChain ISO ----------
    private JSONObject hichainStep(int op, long requestId, int message, JSONObject payload, long timeout) throws Err {
        try {
            JSONObject value = new JSONObject();
            value.put("authForm", 0);
            JSONObject pl = new JSONObject();
            pl.put("version", new JSONObject().put("minVersion", "1.0.0").put("currentVersion", "2.0.16"));
            for (Iterator<String> it = payload.keys(); it.hasNext(); ) {
                String kk = it.next();
                pl.put(kk, payload.get(kk));
            }
            value.put("payload", pl);
            value.put("groupAndModuleVersion", "2.0.1");
            value.put("message", message);
            if (op == 1) {
                value.put("requestId", String.valueOf(requestId)).put("groupId", GROUP_ID).put("groupName", "health_group_name")
                        .put("groupOp", 2).put("groupType", 256).put("peerDeviceId", androidId)
                        .put("connDeviceId", androidId).put("appId", "com.huawei.health").put("ownerName", "");
            } else if (message == 0x11 || message == 0x12) {
                value.put("isDeviceLevel", false);
            }
            byte[] rid = new byte[8];
            for (int i = 0; i < 8; i++) rid[i] = (byte) (requestId >> (56 - 8 * i));
            Tlv tl = new Tlv().put(1, value.toString()).u8(2, op).put(3, rid);
            Tlv t = ask(0x01, 0x28, tl, false, timeout, true, true);
            if (!t.has(4)) throw new Err("HiChain beklenmeyen yanıt: " + t);
            if (t.num(4, 0) != 0) return null;
            JSONObject data = new JSONObject(new String(t.get(1), StandardCharsets.UTF_8));
            JSONObject p = data.optJSONObject("payload");
            if (p == null) p = data;
            if (p.has("errorCode") || data.has("errorCode"))
                throw new Err("HiChain hata (op " + op + ", mesaj " + message + "): " + data);
            return p;
        } catch (org.json.JSONException e) {
            throw new Err("HiChain JSON hatası: " + e.getMessage());
        }
    }

    private void hichain(int op, byte[] pin, long timeout) throws Err {
        try {
            long requestId = System.currentTimeMillis();
            byte[] selfId = androidId.getBytes(StandardCharsets.US_ASCII);
            byte[] randSelf = Hex.rand(16), seed = Hex.rand(32);
            int m1 = op == 1 ? 1 : 0x11, m2 = op == 1 ? 2 : 0x12;
            JSONObject pl = new JSONObject().put("isoSalt", Hex.of(randSelf)).put("peerAuthId", Hex.of(selfId))
                    .put("operationCode", op).put("seed", Hex.of(seed)).put("peerUserType", 0);
            if (op == 2) pl.put("pkgName", "com.huawei.devicegroupmanage").put("serviceType", GROUP_ID).put("keyLength", 32);
            JSONObject r1 = hichainStep(op, requestId, m1, pl, timeout);
            if (r1 == null) throw new Err("HiChain adım 1 yanıtsız");
            byte[] randPeer = Hex.parse(r1.getString("isoSalt")), peerId = Hex.parse(r1.getString("peerAuthId"));
            byte[] k = op == 1 ? Hex.sha256(Hex.of(pin).getBytes(StandardCharsets.US_ASCII)) : Hex.parse(authkey);
            byte[] psk = Hex.hmac(k, seed);
            if (!java.util.Arrays.equals(Hex.parse(r1.getString("token")), Hex.hmac(psk, Hex.cat(randPeer, randSelf, selfId, peerId))))
                throw new Err("HiChain adım 1 token doğrulanamadı (op " + op + ")");
            byte[] tok = Hex.hmac(psk, Hex.cat(randSelf, randPeer, peerId, selfId));
            JSONObject r2 = hichainStep(op, requestId, m2, new JSONObject().put("peerAuthId", Hex.of(selfId)).put("token", Hex.of(tok)), timeout);
            if (r2 == null || !java.util.Arrays.equals(Hex.parse(r2.getString("returnCodeMac")), Hex.hmac(psk, new byte[4])))
                throw new Err("HiChain adım 2 doğrulanamadı (op " + op + ")");
            byte[] sk = Hex.hkdf(psk, Hex.cat(randSelf, randPeer), "hichain_iso_session_key".getBytes(StandardCharsets.US_ASCII), 32);
            if (op == 1) {
                byte[] challenge = Hex.rand(16), nonce = Hex.rand(12);
                byte[] enc = Hex.gcm(true, sk, nonce, "hichain_iso_exchange".getBytes(StandardCharsets.US_ASCII), challenge);
                JSONObject r3 = hichainStep(op, requestId, 3, new JSONObject().put("nonce", Hex.of(nonce)).put("encData", Hex.of(enc)), timeout);
                if (r3 == null) throw new Err("HiChain adım 3 yanıtsız");
                byte[] token = Hex.gcm(false, sk, Hex.parse(r3.getString("nonce")), challenge, Hex.parse(r3.getString("encAuthToken")));
                authkey = Hex.of(token);
                saveState();
            }
            byte[] nonce = Hex.rand(12);
            byte[] enc = Hex.gcm(true, sk, nonce, "hichain_iso_result".getBytes(StandardCharsets.US_ASCII), new byte[4]);
            hichainStep(op, requestId, op == 1 ? 4 : 0x13,
                    new JSONObject().put("nonce", Hex.of(nonce)).put("encResult", Hex.of(enc)).put("operationCode", op), timeout);
            if (op == 2) key = Hex.hkdf(sk, Hex.cat(randSelf, randPeer), "hichain_return_key".getBytes(StandardCharsets.US_ASCII), 32);
        } catch (Err e) {
            throw e;
        } catch (Exception e) {
            throw new Err("HiChain: " + e);
        }
    }

    /** Open, authenticate and configure. Blocking. */
    public void connect() throws Err {
        close();
        key = null;
        weatherBits = null;
        open();
        try {
            linkParams();
            ask(0x01, 0x16, new Tlv().put(1), false, 5000, true, true);   // device status
            if (dst < 1 || dst > 4) throw new Err("desteklenmeyen saat modu (deviceSupportType " + dst + ")");
            int authType = securityNegotiation();
            if (authType != 0x186A0 && authType != 5 && authType != 6)
                throw new Err("saat eşleşmeyi reddetti (authType " + authType + "). Saat başka bir telefona bağlı olabilir.");
            if (authkey == null || authkey.isEmpty()) {
                byte[] pin = pincode();
                sink.ev("hw", "toast", "Huawei: saatin ekranında onay çıkarsa ✓ dokun");
                hichain(1, pin, 30000);
            }
            try {
                hichain(2, null, 5000);
            } catch (Err e) {
                if (authType == 5) {   // watch says "not bonded": the stored key is stale
                    authkey = null;
                    saveState();
                }
                throw e;
            }
            ready = true;
            configure();
        } catch (Err e) {
            close();
            throw e;
        } catch (RuntimeException e) {
            close();
            throw new Err("beklenmeyen hata: " + e);
        }
    }

    private void configure() throws Err {
        queryCapabilities();
        productInfo();
        setTime();
        battery();
        finishSetup();      // GB sends the set-up messages right after product info / time / battery
        tryAsk(0x01, 0x32, timeTlv().put(3, TimeZone.getDefault().getID()), 2000, true);
        tryAsk(0x01, 0x04, new Tlv().put(0x81, new Tlv().u8(2, 3).u8(3, 2)), 2000, true);
        tryAsk(0x02, 0x04, new Tlv().put(0x81, new Tlv().u8(2, 1).u8(3, 1)), 2000, true);
        // "do not disturb when not worn" (value is inverted: 1 = notifications pop up even off the wrist)
        boolean dndNotWorn = St.json(ctx, "hw_notify").optBoolean("dnd_not_worn");
        St.log("Huawei 02/08: " + tryAsk(0x02, 0x08, new Tlv().u8(1, dndNotWorn ? 0 : 1), 1500, false));
        if (protocolVersion == 2) {
            Tlv t = tryAsk(0x02, 0x02, new Tlv().put(1), 2000, true);
            if (t != null) {
                for (byte[] item : t.sub(0x81).sub(0x82).sub(0x90).all(0x91)) {
                    Tlv c = Tlv.parse(item);
                    if (c.num(0x12, 0) == 1) contentLen = c.i(0x14, contentLen);
                }
            }
        }
        if (supports(0x25, 0x02)) try { musicInfo(); } catch (Err ignored) { }
    }

    /** What Huawei Health / Gadgetbridge send after pairing so the watch leaves its "pair with phone" screen. */
    private void finishSetup() {
        // GB init order: ExtendedAccount -> SettingRelated -> AcceptAgreements -> ReverseCapabilities
        //   -> SetUpDeviceStatus -> ActivityType -> WearStatus -> ConnectStatus -> Account -> CountryCode
        St.log("Huawei 1A/05: " + tryAsk(0x1A, 0x05, new Tlv().put(1, new byte[]{0}), 1500, false));   // extended account: none
        St.log("Huawei 01/31: " + tryAsk(0x01, 0x31, new Tlv().put(1).put(2).put(3).put(4).put(5).put(6), 1500, false));   // setting related
        {      // accept agreements
            Tlv list = new Tlv();
            for (String n : new String[]{"software_update_service_statement", "device_information_management", "user_license_agreement"})
                list.put(0x82, new Tlv().put(3, n).u8(4, 1).put(5, "20230508-20230508-0-0")
                        .put(6, String.valueOf(System.currentTimeMillis())));   // as in GB: byte 1, timestamp as text (ms)
            St.log("Huawei 01/30: " + tryAsk(0x01, 0x30, new Tlv().put(0x81, list), 2000, false));
        }
        St.log("Huawei 01/3F: " + tryAsk(0x01, 0x3F, new Tlv().put(1,
                new byte[]{(byte) 0xFD, (byte) 0xF7, 0x33, (byte) 0xFA, 0x29, 0x37}), 1500, false));   // reverse capabilities
        try {                            // set-up done, this phone is the main device (watch never answers)
            String name = info.containsKey("name") && !info.get("name").isEmpty() ? info.get("name") : "HUAWEI WATCH FIT 2";
            send(0x01, 0x3E, new Tlv().u8(1, 1).put(2, name).u8(3, 0));
        } catch (Err e) {
            St.log("Huawei kurulum durumu: " + e.getMessage());
        }
        try { Thread.sleep(100); } catch (InterruptedException ignored) { }
        St.log("Huawei 01/12: " + tryAsk(0x01, 0x12, new Tlv().put(1), 1500, false));            // activity type
        St.log("Huawei 01/3D: " + tryAsk(0x01, 0x3D, new Tlv().put(1), 1500, false));            // wear status
        St.log("Huawei 01/35: " + tryAsk(0x01, 0x35, new Tlv().u8(1, 1), 1500, false));          // connect status: phone connected
        St.log("Huawei 1A/01: " + tryAsk(0x1A, 0x01, new Tlv().put(1), 1500, false));            // account: none
        St.log("Huawei 1A/0A: " + tryAsk(0x1A, 0x0A, new Tlv().put(1, "TR"), 1500, false));       // country code
    }

    // ---------- capabilities ----------
    private void queryCapabilities() {
        Tlv inner = new Tlv();
        for (Map.Entry<Integer, int[]> e : CANDIDATES.entrySet()) {
            byte[] c = new byte[e.getValue().length];
            for (int i = 0; i < c.length; i++) c[i] = (byte) e.getValue()[i];
            inner.u8(2, e.getKey()).put(3, c);
        }
        Tlv t = tryAsk(0x01, 0x03, new Tlv().put(0x81, inner), 4000, false);
        cmds.clear();
        if (t != null && t.has(0x81)) {
            Integer svc = null;
            for (Tlv.Item it : t.sub(0x81).items) {
                if (it.tag == 2 && it.v.length > 0) svc = it.v[0] & 0xFF;
                else if (it.tag == 4 && svc != null && CANDIDATES.containsKey(svc)) {
                    int[] cand = CANDIDATES.get(svc);
                    for (int i = 0; i < Math.min(cand.length, it.v.length); i++) if (it.v[i] == 1) cmds.add(k(svc, cand[i]));
                }
            }
        }
        Tlv c = supports(0x01, 0x37) ? tryAsk(0x01, 0x37, new Tlv().put(1), 2000, false) : null;
        caps = c != null && c.get(1) != null ? c.get(1) : new byte[0];
    }

    boolean supports(int sid, int cid) { return cmds.contains(k(sid, cid)); }

    boolean expand(int n) { return n < caps.length * 8 && (caps[n / 8] & (1 << (n % 8))) != 0; }

    public JSONObject features() {
        JSONObject f = new JSONObject();
        try {
            f.put("raise_wrist", supports(1, 0x09)).put("dnd", supports(1, 0x0A)).put("language", supports(0x0C, 1))
                    .put("date_format", supports(1, 0x04)).put("reminder", supports(7, 0x07)).put("trusleep", supports(7, 0x16))
                    .put("sleep_breath", supports(0x2D, 1)).put("auto_hr", supports(7, 0x17)).put("hr_high", supports(7, 0x1D))
                    .put("hr_low", supports(7, 0x22)).put("spo2", supports(7, 0x24)).put("spo2_low", supports(7, 0x25))
                    .put("stress", supports(0x20, 0x09)).put("goal", supports(7, 0x01)).put("hr_test", supports(0x19, 0x01))
                    .put("find", expand(83)).put("faces", supports(0x27, 0x01)).put("alarms", supports(8, 0x03))
                    .put("music", supports(0x25, 0x02)).put("camera", supports(1, 0x29));
        } catch (Exception ignored) {
        }
        return f;
    }

    // ---------- commands ----------
    void productInfo() throws Err {
        Tlv tl = new Tlv();
        for (int tag : new int[]{0x01, 0x02, 0x07, 0x09, 0x0A, 0x11, 0x12, 0x16, 0x1A, 0x1D, 0x1E, 0x1F, 0x20, 0x21, 0x22, 0x23}) tl.put(tag);
        Tlv t = ask(0x01, 0x07, tl);
        info.put("software", t.str(7));
        info.put("model", t.str(0x0A));
        info.put("name", t.str(0x11));
    }

    Tlv timeTlv() {
        long now = St.now(ctx);
        int off = TimeZone.getDefault().getOffset(now) / 1000;
        int hh = off >= 0 ? off / 3600 : (-off) / 3600 + 128;
        int mm = ((off / 60) % 60) & 0xFF;
        return new Tlv().u32(1, now / 1000).put(2, new byte[]{(byte) hh, (byte) mm});
    }

    void setTime() throws Err { ask(0x01, 0x05, timeTlv()); }

    int battery() throws Err {
        Tlv t = ask(0x01, 0x08, new Tlv().put(1));
        int lvl = t.has(1) ? t.i(1, 0) : first(t.get(2));
        St.hwBattery = lvl;
        return lvl;
    }

    /** ntype: 0x01 call, 0x02 message, 0x0F e-mail, 0x7F generic. */
    void notify(String title, String text, int ntype, String app) throws Err { notify(title, text, ntype, app, null); }

    /** replyKey != null: the watch offers replies; its answer comes back on 02/10 with this key. */
    void notify(String title, String text, int ntype, String app, String replyKey) throws Err {
        if (text == null) text = "";
        if (text.length() > contentLen) {
            int cut = Math.max(contentLen - 3, 1);
            if (Character.isHighSurrogate(text.charAt(cut - 1))) cut--;   // never split a surrogate pair
            text = text.substring(0, cut) + "...";
        }
        notifId = notifId >= 256 ? 1 : notifId + 1;
        String t0 = title == null || title.isEmpty() ? "Telefon" : title;
        Tlv elems = new Tlv().put(0x8D, el(0x03, t0)).put(0x8D, el(0x02, title == null ? "" : title)).put(0x8D, el(0x01, text));
        Tlv tl = new Tlv().u16(1, notifId).u8(2, ntype).u8(3, 1).put(0x84, new Tlv().put(0x8C, elems)).put(0x11, app);
        if (replyKey != null) tl.put(0x18, replyKey);
        try {
            ask(0x02, 0x01, tl);
        } catch (Err e) {
            if (replyKey == null) throw e;
            St.log("Huawei yanıtlı bildirimi kabul etmedi (" + e.getMessage() + "), yanıtsız gönderiliyor");
            notify(title, text, ntype, app, null);
        }
    }

    /** Favourite contacts shown in the watch's Contacts app (service 0x03, as in Gadgetbridge). Returns how many were sent. */
    int setContacts(List<String[]> list) throws Err {
        Tlv c = tryAsk(0x03, 0x02, new Tlv().put(1).put(2), 2000, false);
        int max = c != null && c.has(1) ? first(c.get(1)) : 10;
        if (max <= 0) max = 10;
        Tlv all = new Tlv();
        for (int i = 0; i < max; i++) {
            Tlv one = new Tlv().u8(3, i + 1);
            if (i < list.size())
                one.put(4, list.get(i)[0]).put(0x85, new Tlv().put(0x86, new Tlv().put(7, "Mobile").put(8, list.get(i)[1])));
            all.put(0x82, one);
        }
        ask(0x03, 0x01, new Tlv().put(0x81, all));
        return Math.min(max, list.size());
    }

    // ---------- calls (as in Gadgetbridge: notification type 0x01, stop with 0x0C, watch buttons on 04/01) ----------
    private volatile int callMsgId = -1;

    void callIncoming(String name) throws Err { callIncoming(name, null); }

    /** number: also sent (element type 0x07, as Gadgetbridge) so the watch can answer with an SMS. */
    void callIncoming(String name, String number) throws Err {
        notifId = notifId >= 256 ? 1 : notifId + 1;
        callMsgId = notifId;
        Tlv elems = new Tlv().put(0x8D, el(0x01, name == null || name.isEmpty() ? "Bilinmeyen numara" : name));
        if (number != null && !number.isEmpty()) elems.put(0x8D, el(0x07, number));
        try {
            ask(0x02, 0x01, new Tlv().u16(1, callMsgId).u8(2, 0x01).u8(3, 1).put(0x84, new Tlv().put(0x8C, elems)));
        } catch (Err e) {
            if (number == null || number.isEmpty()) throw e;
            St.log("Huawei numaralı aramayı kabul etmedi (" + e.getMessage() + "), numarasız gönderiliyor");
            callIncoming(name, null);
        }
    }

    /** Stops the ringing screen on the watch (answered, rejected or ended on the phone). */
    void callStop() throws Err {
        int id = callMsgId;
        if (id < 0) return;
        callMsgId = -1;
        Tlv e = new Tlv().u8(0x0E, 0x01).u8(0x0F, 2).put(0x10, "");
        send(0x02, 0x01, new Tlv().u16(1, id).u8(2, 0x0C).u8(3, 1).put(0x84, new Tlv().put(0x8C, new Tlv().put(0x8D, e))));
    }

    boolean callActive() { return callMsgId >= 0; }

    private static Tlv el(int tt, String s) {
        Tlv e = new Tlv().u8(0x0E, tt).u8(0x0F, 2);   // format stays 0x02 (0x03 is rejected)
        if (s != null && !s.isEmpty()) e.put(0x10, s);
        return e;
    }

    void stopFindPhone() throws Err { send(0x0B, 0x02, new Tlv().u8(1, 2)); }

    static int wmoToHuawei(int c) {
        switch (c) {
            case 0: return 0x00;
            case 1: case 2: return 0x01;
            case 3: return 0x02;
            case 45: case 48: return 0x12;
            case 51: case 53: case 61: return 0x07;
            case 55: case 63: return 0x08;
            case 65: return 0x09;
            case 56: case 57: case 66: case 67: return 0x13;
            case 71: return 0x0E;
            case 73: case 86: return 0x0F;
            case 75: return 0x10;
            case 77: case 85: return 0x0D;
            case 80: case 81: return 0x03;
            case 82: return 0x0A;
            case 95: return 0x04;
            case 96: case 99: return 0x05;
            default: return 0x63;
        }
    }

    static byte[] s8(double n) { return new byte[]{(byte) Math.max(-128, Math.min(127, Math.round(n)))}; }

    /** Hourly (next 24 h) and daily (7 days) forecast, 0x0F/0x08, as Gadgetbridge sends it after the current weather. */
    /** Moon phase 1..8 (1 new, 3 first quarter, 5 full, 7 third quarter) from a known new moon. */
    static int moonPhase(long unix) {
        double age = ((unix - 947182440L) / 86400.0) % 29.530588853;   // 2000-01-06 18:14 UTC new moon
        if (age < 0) age += 29.530588853;
        return (int) Math.floor(age / 29.530588853 * 8 + 0.5) % 8 + 1;
    }

    long lastWeatherReq = 0, lastWeatherSent = 0;

    /**
     * Forecast in the form the Watch Fit 2 displays (found by testing): 1-byte temperatures, hourly entries only for
     * hours still ahead, each day stamped at local noon. Gadgetbridge's form (past hour, day = now + n days) is accepted
     * but shown as placeholders (127°C, 06:00).
     */
    private void weatherForecast(JSONObject fc, boolean icon, boolean minMax, boolean temp, boolean extHourly, boolean sun, boolean moon)
            throws org.json.JSONException {
        long now = System.currentTimeMillis() / 1000;
        Tlv hours = new Tlv();
        JSONObject h = fc.optJSONObject("hourly");
        if (h != null) {
            org.json.JSONArray ts = h.getJSONArray("time"), tc = h.getJSONArray("temperature_2m"), wc = h.getJSONArray("weather_code");
            org.json.JSONArray pp = h.optJSONArray("precipitation_probability"), uvs = h.optJSONArray("uv_index");
            int n = 0;
            for (int i = 0; i < ts.length() && n < 24; i++) {
                long t = ts.getLong(i);
                if (t < now) continue;   // hours still ahead only
                Tlv one = new Tlv().u32(3, t);
                if (icon) one.u8(4, wmoToHuawei(wc.optInt(i, 3)));
                if (temp) one.put(5, s8(tc.optDouble(i, 0)));
                if (extHourly) {   // exactly as Gadgetbridge: only with the extended-hourly capability
                    one.u8(6, pp != null ? pp.optInt(i, 0) : 0);
                    one.u8(7, uvs != null ? (int) Math.round(uvs.optDouble(i, 0)) : 0);
                }
                hours.put(0x82, one);
                n++;
            }
        }
        Tlv days = new Tlv();
        JSONObject d = fc.getJSONObject("daily");
        org.json.JSONArray hi = d.getJSONArray("temperature_2m_max"), lo = d.getJSONArray("temperature_2m_min"),
                dc = d.getJSONArray("weather_code"), sr = d.optJSONArray("sunrise"), ss = d.optJSONArray("sunset");
        for (int i = 0; i < Math.min(8, hi.length()); i++) {
            long dts = now + 86400L * i;
            long off = TimeZone.getDefault().getOffset(dts * 1000) / 1000;
            dts = Math.floorDiv(dts + off, 86400L) * 86400L + 12 * 3600 - off;   // local noon of that day
            Tlv one = new Tlv().u32(0x12, dts);
            if (icon) one.u8(0x13, wmoToHuawei(dc.optInt(i, 3)));
            if (minMax) one.put(0x14, s8(hi.optDouble(i, 0))).put(0x15, s8(lo.optDouble(i, 0)));
            // tag order as Gadgetbridge / a working Fit 2 client: 12 13 14 15 16 17 1A 1B 1E
            long dayStart = ((now + 86400L * i) / 86400) * 86400;   // UTC day; times outside it make the watch show nothing
            if (sun) {
                // as Gadgetbridge: real times only, left out when outside the UTC day; no invented moonrise/set
                long a = sr != null ? sr.optLong(i, 0) : 0, z = ss != null ? ss.optLong(i, 0) : 0;
                if (a > dayStart && a <= dayStart + 86400) one.u32(0x16, a);
                if (z > dayStart && z <= dayStart + 86400) one.u32(0x17, z);
            }
            if (moon) one.u8(0x1E, moonPhase(now + 86400L * i));
            days.put(0x91, one);
        }
        Tlv tl = new Tlv();
        if (!hours.items.isEmpty()) tl.put(0x81, hours);
        tl.put(0x90, days);
        if (hours.items.size() > 2) St.log("Huawei tahmin saat örneği: " + Hex.of(hours.items.get(2).v));
        if (!days.items.isEmpty()) St.log("Huawei tahmin bugün: " + Hex.of(days.items.get(0).v));
        Tlv r = tryAsk(0x0F, 0x08, tl, 4000, false);
        St.log("Huawei hava tahmini: " + r);
        if (r != null && r.num(0x7F, OK) != OK && !hours.items.isEmpty()) {   // rejected: resend hours without tags 06/07
            Tlv plain = new Tlv();
            for (Tlv.Item it : hours.items) {
                Tlv src = Tlv.parse(it.v), one = new Tlv();
                for (Tlv.Item f : src.items) if (f.tag != 6 && f.tag != 7) one.put(f.tag, f.v);
                plain.put(0x82, one);
            }
            St.log("Huawei hava tahmini (yağış/UV'siz): " + tryAsk(0x0F, 0x08, new Tlv().put(0x81, plain).put(0x90, days), 4000, false));
        }
    }

    static byte[] f64le(double v) {
        long b = Double.doubleToLongBits(v);
        byte[] o = new byte[8];
        for (int i = 0; i < 8; i++) o[i] = (byte) (b >> (8 * i));
        return o;
    }

    /** GpsAndTime 0x18/0x07: the phone's position (GB sends it between current weather and forecast). */
    private void sendLocation() {
        double lat = WatchService.num(St.lat(ctx), 39.925), lon = WatchService.num(St.lon(ctx), 32.837);
        Tlv tl = new Tlv().u32(1, System.currentTimeMillis() / 1000 - 86400).put(2, f64le(lat)).put(3, f64le(lon));
        St.log("Huawei konum gönderimi (18/07, destek=" + supports(0x18, 0x06) + "): " + tryAsk(0x18, 0x07, tl, 2000, false));
    }

    /** Tells the watch the weather could not be fetched, so its weather screen stops waiting. 0 = network, 2 = disabled. */
    void weatherError(int code) {
        try { send(0x0F, 0x07, new Tlv().u8(1, code)); } catch (Err ignored) { }
    }

    /** Current weather (the forecast command is always rejected by the Fit 2). */
    void weather(JSONObject fc, String city) throws Err {
        try {
            // full Gadgetbridge sequence every time: start -> unit -> support -> extended -> sun/moon -> current -> forecast
            Tlv t = ask(0x0F, 0x09, new Tlv().u8(1, 3), true, 3000, true, false);
            long code = t.num(0x7F, OK);
            if (code != OK && code != 0x186A3) throw new Err("saat hava durumunu kabul etmedi (" + Long.toHexString(code) + ")");
            boolean celsius = St.json(ctx, "hw_general").optBoolean("celsius", true);
            if (supports(0x0F, 0x05)) tryAsk(0x0F, 0x05, new Tlv().u8(1, celsius ? 0 : 1), 2000, false);
            Tlv b = tryAsk(0x0F, 0x02, new Tlv().put(1), 2000, false);
            Tlv x = supports(0x0F, 0x06) ? tryAsk(0x0F, 0x06, new Tlv().put(1), 2000, false) : null;
            Tlv sm = supports(0x0F, 0x0A) ? tryAsk(0x0F, 0x0A, new Tlv().put(1), 2000, false) : null;
            weatherBits = new long[]{b != null ? b.num(1, 0xFF) : 0xFF, x != null ? x.num(1, 0) : 0, sm != null ? sm.num(1, 0) : 0};
            long bits = weatherBits[0], ext = weatherBits[1];
            boolean extHourly = expand(0xC0), uv = expand(0x2F);
            St.log(String.format(Locale.US, "Huawei hava desteği: bit=%X ek=%X günışığı=%X tahmin=%b saatlikEk=%b uv=%b",
                    bits, ext, weatherBits[2], supports(0x0F, 0x08), extHourly, uv));
            JSONObject cur = fc.getJSONObject("current");
            JSONObject daily = fc.getJSONObject("daily");
            boolean iconOk = (ext & 0x04) != 0;
            Tlv tl = new Tlv();
            if (iconOk || (bits & 0x02) != 0) {
                Tlv inner = new Tlv();
                if (iconOk) inner.u8(2, wmoToHuawei(cur.getInt("weather_code")));
                if ((bits & 0x02) != 0) inner.u16(3, 0);
                tl.put(0x81, inner);
            }
            if ((bits & 0x08) != 0)
                tl.put(0x85, new Tlv().put(6, s8(daily.getJSONArray("temperature_2m_min").getDouble(0)))
                        .put(7, s8(daily.getJSONArray("temperature_2m_max").getDouble(0))));
            if ((bits & 0x10) != 0) tl.put(0x08, city);
            if ((bits & 0x20) != 0) tl.put(0x09, s8(cur.getDouble("temperature_2m")));
            if ((bits & 0x40) != 0) tl.u8(0x0A, celsius ? 0 : 1);
            if ((ext & 0x01) != 0) tl.u32(0x0C, System.currentTimeMillis() / 1000);
            if ((ext & 0x02) != 0) tl.put(0x0E, "Open-Meteo");
            if (uv) tl.u8(0x0F, (int) Math.round(cur.optDouble("uv_index", 0)));
            if (extHourly) {
                tl.u8(0x10, cur.optInt("relative_humidity_2m", 50));
                tl.u32(0x11, Math.round(cur.optDouble("wind_speed_10m", 0)));
                tl.u32(0x12, Math.round(cur.optDouble("apparent_temperature", cur.optDouble("temperature_2m", 0))));
            }
            ask(0x0F, 0x01, tl, true, 3000, true, true);
            sendLocation();
            if (supports(0x0F, 0x08))
                weatherForecast(fc, iconOk, (bits & 0x08) != 0, (bits & 0x28) != 0, extHourly, (weatherBits[2] & 1) != 0,
                        (weatherBits[2] & 2) != 0);
            else St.log("Huawei hava: saat tahmin komutunu desteklemiyor");
            lastWeatherSent = System.currentTimeMillis();
        } catch (org.json.JSONException e) {
            throw new Err("hava verisi okunamadı: " + e.getMessage());
        }
    }

    // ---------- settings ----------
    private boolean setp(int sid, int cid, Tlv tl, boolean required) throws Err {
        if (required && !supports(sid, cid)) return false;
        try {
            ask(sid, cid, tl, true, 2500, true, true);
        } catch (Err e) {
            if (!e.getMessage().contains("yanıt vermedi")) throw e;
        }
        return true;
    }

    private static byte[] hm(String s) {
        String[] p = s.split(":");
        return new byte[]{(byte) Integer.parseInt(p[0].trim()), (byte) Integer.parseInt(p[1].trim())};
    }

    public List<String> applySettings(String section, JSONObject d) throws Err {
        List<String> sent = new ArrayList<>();
        switch (section) {
            case "general":
                if (setp(1, 0x09, new Tlv().u8(1, d.optBoolean("raise_wrist") ? 1 : 0), true)) sent.add("bilek kaldırma");
                if (setp(1, 0x04, new Tlv().put(0x81, new Tlv().u8(2, 3).u8(3, d.optBoolean("time24", true) ? 2 : 1)), true))
                    sent.add("saat biçimi");
                if (setp(0x0C, 1, new Tlv().put(1, d.optString("language", "tr-TR")).u8(2, d.optBoolean("metric", true) ? 0 : 1), true))
                    sent.add("dil ve birim");
                if (setp(0x0C, 5, new Tlv().u8(1, d.optBoolean("celsius", true) ? 0 : 1), false)) sent.add("sıcaklık birimi");
                if (setp(1, 0x1A, new Tlv().u8(1, "left".equals(d.optString("wear", "left")) ? 1 : 0), true)) sent.add("takılan kol");
                if (setp(1, 0x1B, new Tlv().u8(1, d.optBoolean("rotate") ? 1 : 0), true)) sent.add("bilek çevirme");
                if (setp(0x0B, 0x03, new Tlv().u8(1, d.optBoolean("bt_alert", true) ? 1 : 0), true)) sent.add("bağlantı kopma uyarısı");
                break;
            case "notify": {
                // value is inverted: 1 = show notifications even when the watch is not worn
                if (setp(2, 0x08, new Tlv().u8(1, d.optBoolean("dnd_not_worn") ? 0 : 1), false)) sent.add("takılı değilken bildirim");
                if (supports(1, 0x0A)) {
                    setp(1, 0x0B, new Tlv().put(0x81, new Tlv().u8(2, 1)), false);
                    boolean on = d.optBoolean("dnd");
                    Tlv dnd = new Tlv().u8(2, 1).u8(3, on ? 1 : 0).u8(4, 0)
                            .put(5, on ? hm(d.optString("dnd_start", "23:00")) : new byte[]{0, 0})
                            .put(6, on ? hm(d.optString("dnd_end", "07:00")) : new byte[]{23, 59}).u8(7, 0x7F);
                    if (supports(1, 0x1D)) {
                        int type = 0;
                        if (d.optBoolean("dnd_lift")) {
                            Tlv r = tryAsk(1, 0x1D, new Tlv().put(1), 2000, false);
                            if (r != null && r.has(1)) type = r.i(1, 0) & 0xFFFF;
                        }
                        dnd.u16(8, type);
                    }
                    setp(1, 0x0C, new Tlv().put(0x81, dnd), false);
                    sent.add("rahatsız etmeyin");
                }
                break;
            }
            case "alarms": {
                if (!supports(8, 1)) break;
                org.json.JSONArray a = d.optJSONArray("list");
                Tlv all = new Tlv();
                int n = a == null ? 0 : Math.min(5, a.length());
                for (int i = 0; i < n; i++) {
                    JSONObject o = a.optJSONObject(i);
                    byte[] t = hm(o.optString("time", "07:00"));
                    String name = o.optString("name", "Alarm");
                    all.put(0x82, new Tlv().u8(3, i + 1).u8(4, o.optBoolean("enabled", true) ? 1 : 0)
                            .u16(5, ((t[0] & 0xFF) << 8) | (t[1] & 0xFF)).u8(6, o.optInt("mask", 0x7F))
                            .put(7, name.isEmpty() ? "Alarm" : name));
                }
                if (n == 0) all.put(0x82, new Tlv().u8(3, 1));   // empty list = all alarms off
                setp(8, 1, new Tlv().put(0x81, all), false);
                sent.add(n + " alarm");
                break;
            }
            case "health": {
                if (d.optBoolean("realtime_hr") && supports(7, 0x1C)) {
                    if (setp(7, 0x1C, new Tlv().u8(1, d.optBoolean("auto_hr") ? 1 : 0), true)) sent.add("sürekli nabız");
                } else if (setp(7, 0x17, new Tlv().u8(1, d.optBoolean("auto_hr") ? 1 : 0), true)) sent.add("otomatik nabız");
                int[][] hr = {{0x1D, d.optInt("hr_high")}, {0x22, d.optInt("hr_low")}};
                for (int[] x : hr) {
                    Tlv tl = x[1] > 0 ? new Tlv().u8(1, 1).u8(2, x[1]) : new Tlv().u8(1, 0);
                    if (setp(7, x[0], tl, true)) sent.add(x[0] == 0x1D ? "yüksek nabız uyarısı" : "düşük nabız uyarısı");
                }
                if (setp(7, 0x24, new Tlv().u8(1, d.optBoolean("spo2_auto") ? 1 : 0), true)) sent.add("SpO2");
                int v = d.optInt("spo2_low");
                if (setp(7, 0x25, v > 0 ? new Tlv().u8(1, 1).u8(2, v) : new Tlv().u8(1, 0), true)) sent.add("SpO2 uyarısı");
                if (setp(7, 0x16, new Tlv().u8(1, d.optBoolean("trusleep") ? 1 : 0), true)) sent.add("TruSleep");
                if (setp(0x2D, 1, new Tlv().u8(1, d.optBoolean("sleep_breath") ? 2 : 0), true)) sent.add("uyku solunumu");
                if (!d.optBoolean("stress") && setp(0x20, 0x09, new Tlv().u8(1, 2), true)) sent.add("stres kapalı");
                break;
            }
            case "reminder": {
                Tlv tl = new Tlv().u8(2, d.optBoolean("enabled") ? 1 : 0).u8(3, d.optInt("interval", 60))
                        .put(4, hm(d.optString("start", "09:00"))).put(5, hm(d.optString("end", "21:00")))
                        .u8(6, d.optBoolean("weekdays_only") ? 0x1F : 0x7F);
                if (setp(7, 0x07, new Tlv().put(0x81, tl), true)) sent.add("hareketsizlik uyarısı");
                break;
            }
            case "profile": {
                int h = d.optInt("height", 175), w = d.optInt("weight", 70);
                int y = 1995, mo = 1, da = 1;
                try {
                    String[] p = d.optString("birthday", "1995-01-01").split("-");
                    y = Integer.parseInt(p[0]); mo = Integer.parseInt(p[1]); da = Integer.parseInt(p[2]);
                } catch (Exception ignored) { }
                Calendar c = Calendar.getInstance();
                int age = c.get(Calendar.YEAR) - y;
                if (c.get(Calendar.MONTH) + 1 < mo || (c.get(Calendar.MONTH) + 1 == mo && c.get(Calendar.DAY_OF_MONTH) < da)) age--;
                Tlv tl = new Tlv().u8(1, h).u8(2, w).u8(3, age).u32(4, ((long) y << 16) | (mo << 8) | da)
                        .u8(5, "female".equals(d.optString("sex")) ? 2 : 1).u8(6, (int) Math.round(0.42 * h)).u8(7, (int) Math.round(0.83 * h));
                setp(7, 0x02, tl, false);
                sent.add("profil");
                Tlv g = new Tlv().put(0x81, new Tlv().put(0x82, new Tlv().u8(3, 1).u8(4, 0).u32(5, d.optInt("step_goal", 8000))));
                if (setp(7, 0x01, g, true)) sent.add("adım hedefi");
                break;
            }
            default:
                throw new Err("bilinmeyen ayar bölümü");
        }
        return sent;
    }

    // ---------- fitness ----------
    long[] totals() throws Err {
        Tlv t = ask(0x07, 0x03, new Tlv().put(1));
        long steps = 0, kcal = 0, dist = 0;
        for (byte[] e : t.sub(0x81).all(0x83)) {
            Tlv x = Tlv.parse(e);
            steps += x.num(5, 0);
            kcal += x.num(6, 0) & 0xFFFF;
            dist += x.num(7, 0);
        }
        St.hwTotals = new long[]{steps, kcal, dist};
        return St.hwTotals;
    }

    private List<Tlv> history(int countCid, int dataCid, long start, long end) throws Err {
        Tlv t = ask(0x07, countCid, new Tlv().put(0x81).u32(3, start).u32(4, end), true, 5000, true, true);
        int n = t.has(0x81) ? t.sub(0x81).i(2, 0) : 0;
        List<Tlv> out = new ArrayList<>();
        int i = 0;
        while (i < n) {
            Tlv r = ask(0x07, dataCid, new Tlv().put(0x81, new Tlv().u16(2, i)), true, 5000, true, true);
            Tlv s = r.sub(0x81);
            out.add(s);
            int num = s.i(2, i);
            i = (num > i ? num : i) + 1;
        }
        return out;
    }

    static JSONObject parseStepSample(byte[] d) throws org.json.JSONException {
        int i = 0;
        int b1 = d[i++] & 0xFF, b2 = 0;
        if ((b1 & 0x80) != 0) b2 = d[i++] & 0xFF;
        Map<Integer, Integer> r = new HashMap<>();
        for (int bit : new int[]{0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40}) {
            if ((b1 & bit) != 0) {
                if (bit == 0x20 || bit == 0x40) r.put(bit, d[i++] & 0xFF);
                else { r.put(bit, ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF)); i += 2; }
            }
        }
        for (int bit : new int[]{0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80})
            if ((b2 & bit) != 0) r.put(0x100 | bit, d[i++] & 0xFF);
        JSONObject o = new JSONObject();
        String[] names = {"steps", "kcal", "dist", "hr", "spo2", "rhr"};
        int[] keys = {0x02, 0x04, 0x08, 0x40, 0x101, 0x102};
        for (int j = 0; j < keys.length; j++) if (r.containsKey(keys[j])) o.put(names[j], r.get(keys[j]));
        return o;
    }

    /** Reads step samples and sleep since the last sync into huawei_data.json (30 days kept). */
    JSONObject syncHistory(File file, int days) throws Err {
        try {
            JSONObject data = St.readJson(file);
            long now = System.currentTimeMillis() / 1000;
            long start = Math.max(data.optLong("last_sync", 0) - 3600, now - days * 86400L);
            JSONObject samples = data.optJSONObject("samples");
            if (samples == null) samples = new JSONObject();
            for (Tlv m : history(0x0A, 0x0B, start, now)) {
                long base = m.num(3, 0);
                for (byte[] e : m.all(0x84)) {
                    Tlv x = Tlv.parse(e);
                    long ts = base + 60 * (x.num(5, 0) & 0x7F);
                    byte[] raw = x.get(6);
                    if (raw != null && raw.length > 0) {
                        try { samples.put(String.valueOf(ts), parseStepSample(raw)); } catch (RuntimeException ignored) { }
                    }
                }
            }
            Map<String, JSONArray> sleep = new LinkedHashMap<>();
            JSONArray old = data.optJSONArray("sleep");
            if (old != null) for (int i = 0; i < old.length(); i++) {
                JSONArray s = old.getJSONArray(i);
                sleep.put(s.getLong(0) + "-" + s.getLong(1), s);
            }
            for (Tlv m : history(0x0C, 0x0D, start, now)) {
                for (byte[] e : m.all(0x83)) {
                    Tlv x = Tlv.parse(e);
                    byte[] v = x.get(5);
                    if (v != null && v.length >= 6) {
                        long s0 = ((long) (v[0] & 0xFF) << 24) | ((v[1] & 0xFF) << 16) | ((v[2] & 0xFF) << 8) | (v[3] & 0xFF);
                        int dur = ((v[4] & 0xFF) << 8) | (v[5] & 0xFF);
                        sleep.put(s0 + "-" + (s0 + dur * 60L), new JSONArray().put(s0).put(s0 + dur * 60L).put(x.num(4, 0)));
                    }
                }
            }
            long cutoff = now - 30 * 86400L;
            JSONObject keep = new JSONObject();
            for (Iterator<String> it = samples.keys(); it.hasNext(); ) {
                String kk = it.next();
                if (Long.parseLong(kk) >= cutoff) keep.put(kk, samples.get(kk));
            }
            List<JSONArray> sl = new ArrayList<>();
            for (JSONArray s : sleep.values()) if (s.getLong(1) >= cutoff) sl.add(s);
            java.util.Collections.sort(sl, (a, b) -> Long.compare(a.optLong(0), b.optLong(0)));
            JSONObject out = new JSONObject().put("last_sync", now).put("samples", keep).put("sleep", new JSONArray(sl));
            St.writeJson(file, out);
            return out;
        } catch (org.json.JSONException e) {
            throw new Err("veri kaydedilemedi: " + e.getMessage());
        }
    }

    void hrTest(boolean start) throws Err {
        rri.clear();
        setp(0x19, 0x01, new Tlv().u8(1, start ? 3 : 4), false);
        hrRunning = start;
    }

    // ---------- device actions ----------
    void findDevice(boolean start) throws Err {
        Tlv tl = new Tlv().put(1, "hw.unitedevice.finddevice").put(2, "findDevice")
                .put(0x83, new Tlv().put(0x84, new Tlv().u32(5, 900100002).u8(6, start ? 2 : 1)));
        send(0x37, 0x01, tl);
    }

    JSONArray watchfaces() throws Err {
        try {
            Tlv t = ask(0x27, 0x02, new Tlv().put(1).u8(6, 3), true, 4000, true, true);
            JSONArray faces = new JSONArray();
            for (byte[] e : t.sub(0x81).all(0x82)) {
                Tlv x = Tlv.parse(e);
                long typ = x.num(5, 0);
                faces.put(new JSONObject().put("file", x.str(3)).put("version", x.str(4)).put("type", typ)
                        .put("current", (typ & 1) != 0).put("factory", (typ & 2) != 0).put("photo", (typ & 0x20) != 0));
            }
            if (faces.length() > 0) {
                Tlv names = new Tlv();
                for (int i = 0; i < faces.length(); i++) names.put(0x83, new Tlv().put(4, faces.getJSONObject(i).getString("file")));
                Tlv r = tryAsk(0x27, 0x06, new Tlv().u8(1, 1).put(0x82, names), 4000, false);
                Map<String, String> nm = new HashMap<>();
                if (r != null) for (byte[] e : r.sub(0x82).all(0x83)) {
                    Tlv x = Tlv.parse(e);
                    nm.put(x.str(4), x.str(5));
                }
                for (int i = 0; i < faces.length(); i++) {
                    JSONObject f = faces.getJSONObject(i);
                    String n = nm.get(f.getString("file"));
                    f.put("name", n != null && !n.isEmpty() ? n : f.getString("file"));
                }
            }
            return faces;
        } catch (org.json.JSONException e) {
            throw new Err(e.getMessage());
        }
    }

    void setWatchface(String file, String version) throws Err {
        ask(0x27, 0x03, new Tlv().put(1, file).put(2, version).u8(3, 1), true, 4000, true, true);
    }

    // ---------- watch face install from a .hwt file (flow as in Gadgetbridge: FileUpload 0x28, Watchface 0x27) ----------
    interface Progress { void on(int pct); }

    private volatile java.util.concurrent.BlockingQueue<Object[]> upQ;
    private Object[] faceConfirm;

    static final class Hwt {
        String title = "", screen = "", version = "", author = "";
        byte[] payload;
    }

    private static final Map<String, String> SCREENS = new HashMap<>();
    static {
        String[] s = {"HWHD01", "390*390", "HWHD02", "454*454", "HWHD03", "240*120", "HWHD04", "160*80", "HWHD05", "460*188",
                "HWHD06", "456*280", "HWHD07", "368*194", "HWHD08", "320*320", "HWHD09", "466*466", "HWHD10", "360*320",
                "HWHD11", "480*336", "HWHD12", "240*240", "HWHD13", "480*408", "HWHD14", "482*286",
                "HNHD01", "466*466", "HNHD02", "368*194", "HNHD03", "450*390", "HNHD04", "454*454", "HNHD05", "402*256",
                "QXHD01", "402*256", "QXHD02", "502*410"};
        for (int i = 0; i < s.length; i += 2) SCREENS.put(s[i], s[i + 1]);
    }

    static String screenSize(String code) { return SCREENS.get(code); }

    private static Map<String, byte[]> unzip(byte[] zip, long limit) throws java.io.IOException {
        Map<String, byte[]> out = new HashMap<>();
        long total = 0;
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = z.read(buf)) > 0) {
                    total += n;
                    if (total > limit) throw new java.io.IOException("arşiv çok büyük");
                    o.write(buf, 0, n);
                }
                out.put(e.getName(), o.toByteArray());
            }
        }
        return out;
    }

    private static String xmlTag(String xml, String tag) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<" + tag + ">\\s*([^<]*?)\\s*</" + tag + ">").matcher(xml);
        return m.find() ? m.group(1) : "";
    }

    /** Reads a .hwt (zip with description.xml and com.huawei.watchface). Only parses it, nothing in it is run. */
    static Hwt parseHwt(byte[] file) throws Err {
        try {
            Map<String, byte[]> z = unzip(file, 64L << 20);
            byte[] desc = z.get("description.xml");
            if (desc == null) throw new Err("Bu bir Huawei kadran dosyası değil (description.xml yok)");
            String xml = new String(desc, java.nio.charset.StandardCharsets.UTF_8).replace("﻿", "");
            Hwt h = new Hwt();
            h.title = xmlTag(xml, "title");
            if (h.title.isEmpty()) h.title = xmlTag(xml, "title-cn");
            h.screen = xmlTag(xml, "screen");
            h.version = xmlTag(xml, "version");
            h.author = xmlTag(xml, "author");
            byte[] inner = z.get("com.huawei.watchface");
            if (inner == null) inner = z.get("com.honor.watchface");
            if (inner == null) throw new Err("Kadran dosyasında com.huawei.watchface yok");
            if (inner.length > 4 && inner[0] == 'P' && inner[1] == 'K') {   // new format: upload only watchface.bin
                byte[] bin = unzip(inner, 64L << 20).get("watchface.bin");
                if (bin == null) throw new Err("Kadran dosyasında watchface.bin yok");
                h.payload = bin;
            } else h.payload = inner;
            return h;
        } catch (java.io.IOException e) {
            throw new Err("Kadran dosyası okunamadı: " + e.getMessage());
        }
    }

    /** Screen size the watch reports for faces ("height*width"), or null. */
    String faceScreen() {
        Tlv t = tryAsk(0x27, 0x01, new Tlv().put(1).put(2).put(3).put(4).put(5).put(0x0E).put(0x0F), 4000, false);
        if (t == null || !t.has(2) || !t.has(3)) return null;
        St.log("Huawei kadran parametreleri: " + Hex.of(t.serialize()));
        return t.num(3, 0) + "*" + t.num(2, 0);
    }

    private Object[] upWait(java.util.concurrent.BlockingQueue<Object[]> q, long ms, int... cids) throws Err {
        long end = System.currentTimeMillis() + ms;
        while (true) {
            long left = end - System.currentTimeMillis();
            Object[] it = null;
            if (left > 0) try { it = q.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException e) { throw new Err("kesildi"); }
            if (it == null) throw new Err(!alive ? "saat bağlantısı koptu" : "saat yükleme sırasında yanıt vermedi");
            int sid = (Integer) it[0], cid = (Integer) it[1];
            Tlv t = (Tlv) it[2];
            if (sid == 0x28 && cid == 0x08)
                throw new Err("saat dosyayı reddetti (kod " + Hex.of(t.get(0x7F)) + ")");
            for (int c : cids) if (sid == 0x28 && cid == c) return it;
            if (sid == 0x27 && cid == 0x05) faceConfirm = it;
            else St.log(String.format("Huawei yükleme: beklenmeyen %02X/%02X %s", sid, cid, Hex.of(t.serialize())));
        }
    }

    void installWatchface(Hwt h, Progress progress) throws Err {
        byte[] data = h.payload;
        String want = screenSize(h.screen);
        String have = faceScreen();
        if (have == null) throw new Err("Saat kadran yüklemeyi desteklemiyor ya da ekran bilgisini vermedi");
        if (want == null || !want.equals(have))
            throw new Err("Bu kadran bu saate göre yapılmamış (dosya " + h.screen + (want != null ? " " + want : "") + ", saat " + have + ")");
        String id = String.format(Locale.US, "%09d", new java.util.Random().nextInt(1_000_000_000));
        String name = id + "_1.0.0";
        uploadFile(data, new Tlv().put(1, name).u32(2, data.length).u8(3, 1).put(5, id).put(6, "1.0.0"), true, progress);
    }

    // ---------- photo ("gallery") watch face: our own picture as background (Gadgetbridge PR #5938 flow) ----------
    /** [width, height] the watch uses for faces, from 27/01. */
    int[] faceSize() throws Err {
        String s = faceScreen();
        if (s == null) throw new Err("Saat kadran bilgisini vermedi");
        String[] p = s.split("\\*");
        return new int[]{Integer.parseInt(p[1]), Integer.parseInt(p[0])};
    }

    /** The built-in photo face from the installed list (type flag 0x20, or a gallery-like name). */
    JSONObject photoFace() throws Err {
        JSONArray all = watchfaces();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < all.length(); i++) {
            JSONObject f = all.optJSONObject(i);
            sb.append(f.optString("name")).append('=').append(Long.toHexString(f.optLong("type"))).append("  ");
        }
        St.log("Huawei kadran türleri: " + sb);
        for (int i = 0; i < all.length(); i++) if (all.optJSONObject(i).optBoolean("photo")) return all.optJSONObject(i);
        for (int i = 0; i < all.length(); i++) {
            String n = all.optJSONObject(i).optString("name").toLowerCase(Locale.ROOT);
            if (n.contains("galer") || n.contains("gallery") || n.contains("foto") || n.contains("photo") || n.contains("resim"))
                return all.optJSONObject(i);
        }
        return null;
    }

    /** 27/08: max images, image type (2 = Huawei BIN), current position/style/value indexes, option. */
    JSONObject photoParams() throws Err {
        Tlv t = ask(0x27, 0x08, new Tlv().put(1).put(2).put(3).put(4).put(8).put(9), true, 4000, true, false);
        int pics = t.has(0x84) ? t.sub(0x84).all(0x85).size() : 0;
        St.log("Huawei Galeri kadranı şu an: konum " + t.num(8, -1) + ", stil " + t.num(9, -1) + ", ek bilgi " + t.num(0x0A, -1)
                + ", seçenek " + t.num(0x0B, -1) + ", saatteki resim " + pics);
        try {
            return new JSONObject().put("max", t.num(1, -1)).put("imageType", t.num(3, -1))
                    .put("position", t.num(8, -1)).put("style", t.num(9, -1)).put("value", t.num(0x0A, -1))
                    .put("option", t.num(0x0B, -1));
        } catch (org.json.JSONException e) { throw new Err(e.getMessage()); }
    }

    /** Read-only: asks the Gallery face settings with every tag 1..0x14 and logs all that the watch answers
     *  (to find options beyond position / style / extra info). Changes nothing on the watch. */
    String galleryProbe() throws Err {
        Tlv req = new Tlv();
        for (int i = 1; i <= 0x14; i++) if (i != 4) req.put(i);   // 4 = the picture list, asked as 0x84 below
        req.put(0x84);
        Tlv t = ask(0x27, 0x08, req, true, 5000, true, false);
        StringBuilder sb = new StringBuilder();
        for (Tlv.Item it : t.items) {
            if (it.tag == 0x84) { sb.append("84=[").append(Tlv.parse(it.v).all(0x85).size()).append(" resim] "); continue; }
            sb.append(String.format("%02X=%s ", it.tag, Hex.of(it.v)));
        }
        St.log("Huawei Galeri seçenekleri (tümü): " + sb);
        return sb.toString();
    }

    /** Huawei BIN image: 45 23 | format | LE16 w | LE16 h | pixels (no run-length packing, which is optional). */
    static byte[] huaweiBin(android.graphics.Bitmap b, int option) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        boolean rgb565 = option == 2;
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(8 + px.length * (rgb565 ? 2 : 4));
        int fmt = rgb565 ? 0x65F5 : option == 1 ? 0x8808 : 0x8888;
        o.write(0x45); o.write(0x23); o.write(fmt >> 8); o.write(fmt & 0xFF);
        o.write(w & 0xFF); o.write(w >> 8); o.write(h & 0xFF); o.write(h >> 8);
        if (rgb565) {
            for (int i = 0; i < px.length; i += 2) {
                int a = px[i], c = i + 1 < px.length ? px[i + 1] : px[i];
                int p0 = ((a >> 19 & 0x1F) << 11) | ((a >> 10 & 0x3F) << 5) | (a >> 3 & 0x1F);
                int p1 = ((c >> 19 & 0x1F) << 11) | ((c >> 10 & 0x3F) << 5) | (c >> 3 & 0x1F);
                if (p0 == 0x6789 && p1 == 0x2345) p1 ^= 1;   // never write the run-length marker by accident
                o.write(p0 & 0xFF); o.write(p0 >> 8);
                if (i + 1 < px.length) { o.write(p1 & 0xFF); o.write(p1 >> 8); }
            }
        } else {
            for (int a : px) {
                int v = a | 0xFF000000;
                if (v == 0x23456789) v ^= 1;
                o.write(v & 0xFF); o.write((v >> 8) & 0xFF); o.write((v >> 16) & 0xFF); o.write((v >>> 24));
            }
        }
        return o.toByteArray();
    }

    private JSONObject galleryFace;

    /** Live preview: changes only the clock position / style of the Gallery face, reusing the background already
     *  on the watch (bgName from the last upload). False if the watch no longer has that image. */
    boolean photoFaceStyle(String bgName, int position, int style, int value) throws Err {
        if (galleryFace == null) galleryFace = photoFace();
        if (galleryFace == null) throw new Err("Saatte Galeri kadranı yok");
        photoParams();   // logs the watch's current settings
        Tlv bg = new Tlv().put(0x83, new Tlv().u8(4, 0).put(5, bgName));
        // the watch counts position / style from 1; a 0 makes it ignore the whole request
        Tlv r = ask(0x27, 0x09, new Tlv().u8(1, 1).put(0x82, bg).u8(6, position + 1).u8(7, style + 1).u8(9, value), true, 5000, true, true);
        St.log("Huawei canlı önizleme: konum " + (position + 1) + ", stil " + (style + 1) + ", ek bilgi " + value + " → " + r);
        if (r.num(8, 0) > 0) return false;   // the watch wants the image again
        try { setWatchface(galleryFace.optString("file"), galleryFace.optString("version")); }
        catch (Err e) { St.log("Huawei Galeri kadranı seçilemedi: " + e.getMessage()); }
        return true;
    }

    /** Sends img (already at the watch's face size) as the photo face background and switches to that face.
     *  Returns the image's name on the watch. */
    String uploadPhotoFace(android.graphics.Bitmap img, int position, int style, int extra, Progress progress) throws Err {
        JSONObject face = photoFace();
        galleryFace = face;
        if (face == null) throw new Err("Saatte fotoğraflı (Galeri) kadran bulunamadı. Saatin kadran listesinde 'Galeri' var mı?");
        JSONObject p = photoParams();
        int type = p.optInt("imageType", -1), opt = p.optInt("option", -1);
        // the watch counts position / style from 1 (0 = request ignored); position/style here are 0-based, -1 = keep
        position = position < 0 ? Math.max(1, p.optInt("position", 1)) : position + 1;
        style = style < 0 ? Math.max(1, p.optInt("style", 1)) : style + 1;
        int value = extra >= 0 ? extra : Math.max(0, p.optInt("value", 0));
        String name = "bg_" + System.currentTimeMillis() + ".png";
        byte[] data;
        if (type == 2) data = huaweiBin(img, opt);
        else {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            img.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o);
            data = o.toByteArray();
        }
        St.log("Huawei fotoğraflı kadran: " + img.getWidth() + "x" + img.getHeight() + ", biçim " + (type == 2 ? "BIN" : "PNG")
                + ", " + data.length + " B, konum " + position + ", stil " + style);
        Tlv bg = new Tlv().put(0x83, new Tlv().u8(4, 0).put(5, name));
        Tlv r = ask(0x27, 0x09, new Tlv().u8(1, 1).put(0x82, bg).u8(6, position).u8(7, style).u8(9, value), true, 5000, true, true);
        long count = r.num(8, 1);
        if (count > 0) uploadFile(data, new Tlv().put(1, name).u32(2, data.length).u8(3, 3), false, progress);
        else St.log("Huawei: saat resmi zaten var dedi, yalnızca ayar gönderildi");
        try { setWatchface(face.optString("file"), face.optString("version")); }
        catch (Err e) { St.log("Huawei fotoğraflı kadran seçilemedi: " + e.getMessage()); }
        if (progress != null) progress.on(100);
        return name;
    }

    /** FileUpload 0x28 flow. info = the 28/02 TLV (name, size, type...). faceStep: answer the 27/05 confirm afterwards. */
    private void uploadFile(byte[] data, Tlv info, boolean faceStep, Progress progress) throws Err {
        byte[] sha;
        try { sha = java.security.MessageDigest.getInstance("SHA-256").digest(data); }
        catch (Exception e) { throw new Err("SHA-256 yok"); }
        java.util.concurrent.BlockingQueue<Object[]> q = new java.util.concurrent.LinkedBlockingQueue<>();
        faceConfirm = null;
        upQ = q;
        try {
            ask(0x28, 0x02, info, true, 8000, true, true);
            Tlv t = (Tlv) upWait(q, 10000, 0x03)[2];
            int fileId = first(t.get(1));
            send(0x28, 0x03, new Tlv().u8(1, fileId).put(3, sha));
            t = (Tlv) upWait(q, 10000, 0x04)[2];
            int unit = (int) t.num(5, 0);
            boolean noEnc = t.num(9, 0) == 1;
            St.log("Huawei kadran yükleme: dosya " + fileId + ", parça " + unit + " B, şifresiz " + noEnc + ", " + data.length + " B");
            if (unit <= 0) throw new Err("saat parça boyutu vermedi");
            Tlv ack = new Tlv().u32(0x7F, OK).u8(1, fileId);
            if (noEnc) ack.u8(9, 1);
            send(0x28, 0x04, ack);
            while (true) {
                Object[] it = upWait(q, 30000, 0x05, 0x07);
                t = (Tlv) it[2];
                if ((Integer) it[1] == 0x07) {
                    St.log("Huawei kadran yükleme bitti, durum " + Hex.of(t.get(2)));
                    send(0x28, 0x07, new Tlv().u32(0x7F, OK).u8(1, fileId));
                    break;
                }
                int off = (int) t.num(2, 0), size = (int) t.num(3, 0);
                if (off < 0 || off >= data.length || size <= 0) continue;
                size = Math.min(size, data.length - off);
                for (int i = 0, pos = off; pos < off + size; i++, pos += unit) {
                    int len = Math.min(unit, off + size - pos);
                    byte[] rec = new byte[6 + len];
                    rec[0] = (byte) fileId;
                    rec[1] = (byte) i;
                    rec[2] = (byte) (pos >>> 24); rec[3] = (byte) (pos >>> 16); rec[4] = (byte) (pos >>> 8); rec[5] = (byte) pos;
                    System.arraycopy(data, pos, rec, 6, len);
                    sendBody(0x28, 0x06, rec, !noEnc, true);
                }
                if (progress != null) progress.on((int) ((off + size) * 100L / data.length));
            }
            // the watch confirms the new face (27/05); answer it and switch to it when it asks
            if (faceStep) try {
                Object[] it = faceConfirm;
                long end = System.currentTimeMillis() + 15000;
                while (it == null && System.currentTimeMillis() < end) {
                    Object[] x = q.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (x != null && (Integer) x[0] == 0x27 && (Integer) x[1] == 0x05) { it = x; break; }
                }
                if (it != null) {
                    Tlv c = (Tlv) it[2];
                    String fn = c.str(1), fv = c.str(2);
                    St.log("Huawei kadran onayı: " + Hex.of(c.serialize()));
                    send(0x27, 0x05, new Tlv().put(1, fn).put(2, fv).u32(0x7F, OK));
                    if (c.num(3, 0) == 2) {
                        try { setWatchface(fn, fv); } catch (Err e) { St.log("Huawei kadran seçilemedi: " + e.getMessage()); }
                    }
                } else St.log("Huawei kadran onayı gelmedi; saat listesinden seçilebilir");
            } catch (InterruptedException ignored) { }
            if (progress != null) progress.on(100);
        } finally {
            upQ = null;
        }
    }

    JSONArray alarms() {
        JSONArray out = new JSONArray();
        Tlv t = tryAsk(0x08, 0x03, new Tlv().put(1), 3000, false);
        if (t == null) return out;
        for (byte[] e : t.sub(0x81).all(0x82)) {
            Tlv x = Tlv.parse(e);
            try {
                long hh = x.num(5, -1);
                out.put(new JSONObject().put("enabled", x.num(4, 0) == 1)
                        .put("time", hh < 0 ? "--:--" : String.format(Locale.US, "%02d:%02d", hh >> 8, hh & 0xFF))
                        .put("mask", x.num(6, 0)).put("name", x.has(7) ? x.str(7) : "Alarm"));
            } catch (org.json.JSONException ignored) { }
        }
        return out;
    }

    void factoryReset() throws Err {
        send(0x01, 0x0D, new Tlv().u8(1, 1));
        authkey = null;
        saveState();
    }
}
