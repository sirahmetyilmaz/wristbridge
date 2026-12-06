package com.saatpaneli;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Haylou Solar LS05 over BLE. Port of watch.py. Blocking API: call from a worker thread. */
@SuppressLint("MissingPermission")
public class Haylou {
    static final UUID CMD = UUID.fromString("00006001-0000-1000-8000-00805f9b34fb");
    static final UUID RSP = UUID.fromString("00006002-0000-1000-8000-00805f9b34fb");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final UUID DATA = UUID.fromString("00006101-0000-1000-8000-00805f9b34fb");   // bulk channel (watch faces)
    static final int USER_ID = 0x0C1A0D05;   // same id as the PC panel, the watch already knows it

    public static class Err extends Exception {
        Err(String m) { super(m); }
    }

    interface Match { boolean ok(byte[] d); }

    private static final class Waiter {
        final Match m;
        final CountDownLatch latch = new CountDownLatch(1);
        volatile byte[] result;
        Waiter(Match m) { this.m = m; }
    }

    final Context ctx;
    final Sink sink;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic cmd, dataCh;
    private volatile byte[] readValue;
    private volatile int mtu = 23;
    volatile boolean ready;
    private final List<Waiter> waiters = new ArrayList<>();
    private volatile CountDownLatch opLatch;
    private volatile int opStatus;
    private volatile CountDownLatch connLatch;
    private final Object writeLock = new Object();

    public Haylou(Context ctx, Sink sink) {
        this.ctx = ctx.getApplicationContext();
        this.sink = sink;
    }

    private BluetoothAdapter adapter() throws Err {
        BluetoothAdapter ad = ctx.getSystemService(BluetoothManager.class).getAdapter();
        if (ad == null || !ad.isEnabled()) throw new Err("telefonun Bluetooth'u kapalı");
        return ad;
    }

    /** Scan for the watch by name; returns its address. */
    String scan(long ms) throws Err {
        BluetoothLeScanner sc = adapter().getBluetoothLeScanner();
        if (sc == null) throw new Err("BLE tarayıcı yok");
        AtomicReference<String> found = new AtomicReference<>();
        CountDownLatch l = new CountDownLatch(1);
        ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                String n = r.getScanRecord() != null ? r.getScanRecord().getDeviceName() : null;
                if (n == null) n = r.getDevice().getName();
                if (n != null && n.startsWith("Haylou")) {
                    found.compareAndSet(null, r.getDevice().getAddress());
                    l.countDown();
                }
            }
        };
        sc.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        try { l.await(ms, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
        try { sc.stopScan(cb); } catch (Exception ignored) { }
        return found.get();
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                CountDownLatch l = connLatch;
                if (l != null) l.countDown();
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                boolean was = ready;
                ready = false;
                synchronized (waiters) {
                    for (Waiter w : waiters) w.latch.countDown();
                    waiters.clear();
                }
                CountDownLatch l = connLatch;
                if (l != null) l.countDown();
                CountDownLatch o = opLatch;
                if (o != null) { opStatus = -1; o.countDown(); }
                if (g == gatt) { gatt = null; }
                try { g.close(); } catch (Exception ignored) { }
                if (was) sink.ev("hl", "status", "disconnected");
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) { done(status); }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) { done(status); }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { done(status); }
        @Override public void onMtuChanged(BluetoothGatt g, int m, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = m;
            done(status);
        }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value, int status) {
            readValue = value;
            done(status);
        }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            readValue = c.getValue();
            done(status);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            onNotify(value);
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            onNotify(c.getValue());
        }
    };

    private void done(int status) {
        CountDownLatch o = opLatch;
        opStatus = status;
        if (o != null) o.countDown();
    }

    private boolean gattOp(Runnable start, long ms) {
        CountDownLatch l = new CountDownLatch(1);
        opLatch = l;
        start.run();
        try {
            return l.await(ms, TimeUnit.MILLISECONDS) && opStatus == BluetoothGatt.GATT_SUCCESS;
        } catch (InterruptedException e) {
            return false;
        }
    }

    // ---------- connection ----------
    public void connect() throws Err {
        if (ready) return;
        String addr = St.s(ctx, "hl_addr", null);
        if (addr == null) {
            sink.ev("hl", "status", "aranıyor");
            addr = scan(15000);
            if (addr == null) throw new Err("Haylou bulunamadı. Saatin ekranını aç, bilgisayardaki panel bağlı olmasın.");
            St.set(ctx, "hl_addr", addr);
        }
        Err last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                connectOnce(addr);
                return;
            } catch (Err e) {
                last = e;
                if (e.getMessage().startsWith("Eşleşme") || e.getMessage().startsWith("Saat eşleşmeyi")) throw e;
                try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
            }
        }
        throw last;
    }

    @SuppressWarnings("deprecation")
    private void connectOnce(String addr) throws Err {
        sink.ev("hl", "status", "bağlanıyor");
        BluetoothDevice dev = adapter().getRemoteDevice(addr);
        CountDownLatch l = new CountDownLatch(1);
        connLatch = l;
        BluetoothGatt g = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
        gatt = g;
        try {
            if (!l.await(20, TimeUnit.SECONDS) || gatt != g) throw new Err("Haylou'ya bağlanılamadı (saat yakında mı?)");
            if (!gattOp(g::discoverServices, 15000)) throw new Err("Haylou servisleri okunamadı");
            BluetoothGattCharacteristic rsp = null;
            cmd = null;
            dataCh = null;
            mtu = 23;
            for (BluetoothGattService s : g.getServices()) {
                if (s.getCharacteristic(CMD) != null) cmd = s.getCharacteristic(CMD);
                if (s.getCharacteristic(DATA) != null) dataCh = s.getCharacteristic(DATA);
                if (s.getCharacteristic(RSP) != null) rsp = s.getCharacteristic(RSP);
            }
            if (cmd == null || rsp == null) throw new Err("Haylou komut kanalı bulunamadı");
            g.setCharacteristicNotification(rsp, true);
            BluetoothGattDescriptor d = rsp.getDescriptor(CCCD);
            if (d != null) {
                d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                gattOp(() -> g.writeDescriptor(d), 5000);
            }
            Thread.sleep(400);
            ready = true;
            bind();
        } catch (Err e) {
            close();
            throw e;
        } catch (InterruptedException e) {
            close();
            throw new Err("kesildi");
        }
        sink.ev("hl", "status", "connected");
    }

    public void close() {
        ready = false;
        BluetoothGatt g = gatt;
        gatt = null;
        if (g != null) {
            try { g.disconnect(); } catch (Exception ignored) { }
            try { g.close(); } catch (Exception ignored) { }
        }
        synchronized (waiters) {
            for (Waiter w : waiters) w.latch.countDown();
            waiters.clear();
        }
    }

    // ---------- low level ----------
    private void onNotify(byte[] d) {
        if (d == null || d.length == 0) return;
        synchronized (waiters) {
            for (int i = 0; i < waiters.size(); i++) {
                Waiter w = waiters.get(i);
                if (w.m.ok(d)) {
                    waiters.remove(i);
                    w.result = d;
                    w.latch.countDown();
                    return;
                }
            }
        }
        unsolicited(d);
    }

    private void unsolicited(byte[] d) {
        int a = d[0] & 0xFF, b = d.length > 1 ? d[1] & 0xFF : -1;
        if (a == 0x12 && b == 0x0A) {
            Boolean state = null;
            if (d.length >= 3) state = (d.length >= 4 ? d[3] : d[2]) != 0;
            St.log("Haylou telefonu bul paketi: " + Hex.of(d));
            sink.ev("hl", "findphone", state);
        } else if (a == 0x12 && (b == 0x07 || b == 0x08 || b == 0x09 || b == 0x0D || b == 0x0E)) {
            sink.ev("hl", "media", b == 0x07 ? "playpause" : b == 0x08 ? "next" : b == 0x09 ? "prev" : b == 0x0D ? "volup" : "voldown");
        } else if (a == 0x0E && b == 0x02) {
            sink.ev("hl", "shutter", 0);
        } else if (a == 0x16 && b == 0x11 && d.length >= 4) {
            if (d[3] != 0) sink.ev("hl", "hr", d[3] & 0xFF);
        } else if (a == 0x18 && b == 0x03 && d.length >= 9) {
            sink.ev("hl", "hr", d[8] & 0xFF);
        } else if (a == 0x03 && d.length >= 3) {
            sink.ev("hl", "battery", d[1] & 0xFF);
        }
    }

    @SuppressWarnings("deprecation")
    void send(byte[] data) throws Err {
        synchronized (writeLock) {
            BluetoothGatt g = gatt;
            if (!ready || g == null || cmd == null) throw new Err("Haylou bağlı değil");
            cmd.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            cmd.setValue(data);
            for (int i = 0; i < 20; i++) {
                if (gattOp(() -> {
                    if (!g.writeCharacteristic(cmd)) { opStatus = -2; opLatch.countDown(); }
                }, 3000)) return;
                if (!ready) break;
                try { Thread.sleep(60); } catch (InterruptedException e) { break; }
            }
            throw new Err("Haylou'ya yazılamadı");
        }
    }

    private static Match prefix(byte[] p) {
        return d -> {
            if (d.length < p.length) return false;
            for (int i = 0; i < p.length; i++) if (d[i] != p[i]) return false;
            return true;
        };
    }

    private Waiter expect(Match m) {
        Waiter w = new Waiter(m);
        synchronized (waiters) { waiters.add(w); }
        return w;
    }

    private void drop(Waiter w) { synchronized (waiters) { waiters.remove(w); } }

    private byte[] await(Waiter w, long ms) {
        try { w.latch.await(ms, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
        drop(w);
        return w.result;
    }

    byte[] request(byte[] data, Match m, long ms) throws Err {
        Waiter w = expect(m);
        try {
            send(data);
        } catch (Err e) {
            drop(w);
            throw e;
        }
        return await(w, ms);
    }

    byte[] request(byte[] data, byte[] pfx, long ms) throws Err { return request(data, prefix(pfx), ms); }

    private static byte[] b(int... v) {
        byte[] r = new byte[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i];
        return r;
    }

    // ---------- commands ----------
    private void bind() throws Err {
        Waiter w = expect(prefix(b(0x20, 0x04)));
        send(b(0x20, 0x02, USER_ID >>> 24, USER_ID >> 16, USER_ID >> 8, USER_ID));
        while (true) {
            byte[] r = await(w, 45000);
            if (r == null) throw new Err("Saat eşleşmeye cevap vermedi");
            int code = r.length > 2 ? r[2] & 0xFF : -1;
            if (code == 1 || code == 2) return;
            if (code == 5) throw new Err("Eşleşme saatte iptal edildi");
            if (code != 3 && code != 4) throw new Err("Saat eşleşmeyi reddetti (kod " + code + "). Başka bir uygulamaya bağlı olabilir.");
            if (code == 4) sink.ev("hl", "toast", "Haylou: saatte onay bekleniyor");
            w = expect(prefix(b(0x20, 0x04)));
        }
    }

    void syncTime() throws Err {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(St.now(ctx));
        int off = TimeZone.getDefault().getOffset(c.getTimeInMillis()) / 3600000;
        int y = c.get(Calendar.YEAR);
        byte[] p = b(0x04, y >> 8, y, c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND), off & 0xFF);
        if (request(p, b(0x04), 5000) == null) throw new Err("saat zamanı onaylamadı");
    }

    int battery() throws Err {
        byte[] r = request(b(0x03), b(0x03), 5000);
        if (r != null && r.length > 1) St.hlBattery = r[1] & 0xFF;
        return St.hlBattery;
    }

    String firmware() throws Err {
        byte[] r = request(b(0x02), b(0x02), 5000);
        if (r != null && r.length > 1) St.hlFirmware = new String(r, 1, r.length - 1, StandardCharsets.US_ASCII).replace("\u0000", "").trim();
        return St.hlFirmware;
    }

    static int lang(String code) {
        switch (code) {
            case "en": return 2; case "de": return 5; case "fr": return 7; case "es": return 6; case "it": return 8;
            case "pt": return 9; case "ru": return 14; case "ar": return 10; case "nl": return 15; case "pl": return 13;
            case "uk": return 88; case "fa": return 40; case "zh": return 1; case "ja": return 4; case "ko": return 3;
            default: return 16;  // tr
        }
    }

    void setLanguage(String code) throws Err { request(b(0x25, 0xAB, lang(code)), b(0x25), 2000); }

    /** typ: 4 general, 3 sms, 7 whatsapp, 13 instagram, 24 telegram, 19 gmail ... */
    void notify(String text, int typ) throws Err {
        byte[] data = text.getBytes(StandardCharsets.UTF_16BE);
        if (data.length > 254) data = java.util.Arrays.copyOf(data, 254);
        List<byte[]> frames = new ArrayList<>();
        int first = Math.min(16, data.length);
        byte[] f0 = new byte[4 + first];
        f0[0] = 0x0F; f0[1] = 0; f0[2] = (byte) typ; f0[3] = (byte) data.length;
        System.arraycopy(data, 0, f0, 4, first);
        frames.add(f0);
        int pos = first, seq = 1;
        while (pos < data.length) {
            int n = Math.min(18, data.length - pos);
            byte[] f = new byte[2 + n];
            f[0] = 0x0F; f[1] = (byte) seq++;
            System.arraycopy(data, pos, f, 2, n);
            frames.add(f);
            pos += n;
        }
        frames.add(b(0x0F, 0xFD));
        for (byte[] f : frames)
            if (request(f, new byte[]{f[0], f[1]}, 3000) == null) throw new Err("Saat bildirimi onaylamadı");
    }

    int[] steps() throws Err {
        byte[] r = request(b(0x09), b(0x09), 5000);
        if (r == null || r.length < 18) throw new Err("Adım verisi alınamadı");
        int walk = ((r[16] & 0xFF) << 8) | (r[17] & 0xFF);
        int run = ((r[11] & 0xFF) << 8) | (r[12] & 0xFF);
        St.hlSteps = new int[]{walk, run, walk + run};
        return St.hlSteps;
    }

    void startHr() throws Err { request(b(0x16, 0x11), b(0x16, 0x11), 3000); }

    static int wmoToIcon(int w) {
        if (w == 0 || w == 1) return 1;
        if (w == 2) return 2;
        if (w == 3 || w == 45 || w == 48) return 3;
        if (w == 80 || w == 81 || w == 82) return 4;
        if (w == 95 || w == 96 || w == 99) return 5;
        int[] snow = {56, 57, 66, 67, 71, 73, 75, 77, 85, 86};
        for (int s : snow) if (s == w) return 6;
        return 7;
    }

    static int tempByte(double t) {
        long r = Math.round(t);
        return (int) (Math.min(Math.abs(r), 127) | (r < 0 ? 0x80 : 0));
    }

    void weather(JSONObject fc, String label) throws Err {
        try {
            JSONObject dl = fc.getJSONObject("daily"), cur = fc.getJSONObject("current");
            JSONArray wc = dl.getJSONArray("weather_code"), mx = dl.getJSONArray("temperature_2m_max"), mn = dl.getJSONArray("temperature_2m_min");
            int[][] days = new int[7][3];
            for (int i = 0; i < 7; i++)
                days[i] = new int[]{wmoToIcon(wc.getInt(i)), tempByte(mx.getDouble(i)), tempByte(mn.getDouble(i))};
            int c0 = wmoToIcon(cur.getInt("weather_code"));
            byte[] f1 = new byte[19];
            f1[0] = 0x11; f1[1] = 1; f1[2] = (byte) c0; f1[3] = (byte) (c0 >> 8);
            f1[4] = (byte) tempByte(cur.getDouble("temperature_2m"));
            f1[5] = (byte) days[0][1]; f1[6] = (byte) days[0][2];
            String lb = label.length() > 4 ? label.substring(0, 4) : label;
            byte[] name = lb.getBytes(StandardCharsets.UTF_16BE);
            System.arraycopy(name, 0, f1, 11, Math.min(name.length, 8));
            byte[] f2 = new byte[18], f3 = new byte[10];
            f2[0] = 0x11; f2[1] = 2; f3[0] = 0x11; f3[1] = 3;
            for (int i = 0; i < 4; i++) put4(f2, 2 + i * 4, days[1 + i]);
            for (int i = 0; i < 2; i++) put4(f3, 2 + i * 4, days[5 + i]);
            for (byte[] f : new byte[][]{f1, f2, f3})
                if (request(f, new byte[]{f[0], f[1]}, 3000) == null) throw new Err("Saat hava durumunu onaylamadı");
        } catch (org.json.JSONException e) {
            throw new Err("hava verisi okunamadı: " + e.getMessage());
        }
    }

    private static void put4(byte[] f, int o, int[] d) {
        f[o] = (byte) d[0]; f[o + 1] = (byte) (d[0] >> 8); f[o + 2] = (byte) d[1]; f[o + 3] = (byte) d[2];
    }

    // ---------- settings ----------
    private boolean ack(byte[] pkt) throws Err { return request(pkt, new byte[]{pkt[0]}, 3000) != null; }

    private static int[] hm(String s) {
        String[] p = s.split(":");
        return new int[]{Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim())};
    }

    boolean setFormats(boolean hour24, boolean metric) throws Err { return ack(b(0x01, metric ? 1 : 2, hour24 ? 1 : 2)); }

    boolean setProfile(JSONObject p, String lang, boolean metric) throws Err {
        int hi = p.optInt("hr_high"), lo = p.optInt("hr_low");
        int h = p.optInt("height", 175), w = p.optInt("weight", 70);
        long goal = p.optLong("step_goal", 8000);
        return ack(b(0x05, h >> 8, h, w >> 8, w, Math.max(1, Math.min(255, p.optInt("screen_on", 10))),
                (int) (goal >> 24), (int) (goal >> 16), (int) (goal >> 8), (int) goal,
                p.optBoolean("raise_wrist") ? 1 : 0, hi > 0 && hi < 255 ? hi : 255, 0, p.optInt("age", 25),
                "male".equals(p.optString("sex", "male")) ? 1 : 0, p.optBoolean("lost_warning") ? 1 : 0,
                lang(lang), metric ? 1 : 2, lo > 0 && lo < 255 ? lo : 0));
    }

    boolean setSedentary(JSONObject s) throws Err {
        int[] a = hm(s.optString("start", "09:00")), e = hm(s.optString("end", "18:00"));
        return ack(b(0x14, s.optBoolean("enabled") ? 1 : 0, s.optInt("interval", 60), 2, 5, 0, 0, a[0], a[1], e[0], e[1],
                s.optBoolean("noon_dnd") ? 1 : 0));
    }

    boolean setDnd(JSONObject s) throws Err {
        int[] a = hm(s.optString("start", "23:00")), e = hm(s.optString("end", "07:00"));
        return ack(b(0x15, 0, a[0], a[1], e[0], e[1], s.optBoolean("enabled") ? 1 : 0));
    }

    boolean setHrAuto(boolean auto) throws Err { return ack(b(0x18, auto ? 1 : 2)); }

    void findWatch(boolean start) throws Err {
        request(start ? b(0x06, 0, 0, 0, 1, 2, 7, 1) : b(0x06, 0, 0, 0, 0, 0, 0, 0), b(0x06), 2000);
    }

    void powerOff() throws Err { send(b(0x17, 0x11)); }

    void factoryReset() throws Err { send(b(0x07, 0x00)); }

    // ---------- watch face upload (port of watch.py upload_face) ----------
    interface Progress { void on(int pct); }

    private static final class Retry extends Exception {
        Retry(String m) { super(m); }
    }

    private static boolean faceReply(byte[] d) {
        return d.length >= 2 && ((d[0] & 0xFF) == 0x1A || (d[0] & 0xFF) == 0x26);
    }

    /** "1a01" -> current face id, screen size, max file size. */
    JSONObject faceInfo() throws Err {
        byte[] r = request(b(0x1A, 0x01), b(0x1A, 0x01), 5000);
        if (r == null || r.length < 15) throw new Err("Kadran bilgisi alınamadı");
        try {
            JSONObject o = new JSONObject();
            o.put("current", Hex.of(java.util.Arrays.copyOfRange(r, 2, 6)));
            o.put("width", ((r[6] & 0xFF) << 8) | (r[7] & 0xFF));
            o.put("height", ((r[8] & 0xFF) << 8) | (r[9] & 0xFF));
            o.put("max_bytes", ((long) (r[11] & 0xFF) << 24) | ((r[12] & 0xFF) << 16) | ((r[13] & 0xFF) << 8) | (r[14] & 0xFF));
            return o;
        } catch (Exception e) {
            throw new Err("Kadran bilgisi okunamadı");
        }
    }

    @SuppressWarnings("deprecation")
    private void writeData(byte[] v) throws Err {
        synchronized (writeLock) {
            BluetoothGatt g = gatt;
            if (!ready || g == null || dataCh == null) throw new Err("Haylou bağlı değil");
            dataCh.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            dataCh.setValue(v);
            for (int i = 0; i < 40; i++) {
                if (gattOp(() -> {
                    if (!g.writeCharacteristic(dataCh)) { opStatus = -2; opLatch.countDown(); }
                }, 3000)) return;
                if (!ready) break;
                try { Thread.sleep(20); } catch (InterruptedException e) { break; }
            }
            throw new Err("Kadran verisi yazılamadı");
        }
    }

    /** Packet payload size: what the watch reports on DATA, limited by the negotiated ATT MTU. */
    private int faceChunk() throws Err {
        BluetoothGatt g = gatt;
        if (!ready || g == null) throw new Err("Haylou bağlı değil");
        if (dataCh == null) throw new Err("Saatte kadran kanalı bulunamadı");
        int want = 128;
        readValue = null;
        synchronized (writeLock) {
            if (gattOp(() -> {
                if (!g.readCharacteristic(dataCh)) { opStatus = -2; opLatch.countDown(); }
            }, 5000)) {
                byte[] v = readValue;
                if (v != null && v.length >= 2) {
                    int m = ((v[0] & 0xFF) << 8) | (v[1] & 0xFF);
                    if (m > 0) want = m;
                }
            }
            final int ask = Math.min(want, 517);
            if (mtu < want) gattOp(() -> {
                if (!g.requestMtu(ask)) { opStatus = -2; opLatch.countDown(); }
            }, 5000);
        }
        int chunk = Math.min(want, mtu) - 3;
        St.log("Haylou kadran: saat MTU " + want + ", bağlantı MTU " + mtu + ", paket " + chunk + " B");
        if (chunk < 17) throw new Err("Bağlantı paket boyutu çok küçük (" + mtu + ")");
        return chunk;
    }

    void uploadFace(byte[] data, Progress progress) throws Err {
        if (data.length > 1024 * 1024) throw new Err("Kadran dosyası 1 MB'tan büyük");
        int chunk = faceChunk();
        List<byte[]> packets = new ArrayList<>();
        for (int i = 0; i < data.length; i += 4096) {
            int end = Math.min(data.length, i + 4096);
            for (int j = i; j < end; j += chunk)
                packets.add(java.util.Arrays.copyOfRange(data, j, Math.min(end, j + chunk)));
        }
        int[][] pacing = {{10, 30}, {5, 30}, {2, 20}};   // (every n packets, sleep ms)
        String last = null;
        boolean ok = false;
        for (int attempt = 0; attempt < pacing.length && !ok; attempt++) {
            if (attempt > 0) {
                St.log("Haylou kadran aktarımı kesildi (" + last + "), baştan deneniyor (" + (attempt + 1) + "/" + pacing.length + ")");
                if (progress != null) progress.on(0);
                try { Thread.sleep(3000); } catch (InterruptedException e) { throw new Err("kesildi"); }
            }
            try {
                transferFace(packets, pacing[attempt][0], pacing[attempt][1], progress);
                ok = true;
            } catch (Retry e) {
                last = e.getMessage();
            }
        }
        if (!ok) throw new Err("Kadran aktarımı " + pacing.length + " denemede de kesildi (" + last + "). Saati telefona yaklaştırıp tekrar dene.");
        try { Thread.sleep(1000); } catch (InterruptedException e) { throw new Err("kesildi"); }
        // final verdict only: x 03 00/01/02 (ignore a late block ack x 03 04)
        byte[] r = request(b(0x1A, 0x03, 0x00), d -> faceReply(d) && d.length >= 3 && d[1] == 3 && d[2] >= 0 && d[2] <= 2, 20000);
        if (r == null) throw new Err("Saat yükleme sonucunu bildirmedi");
        if (r[2] == 0) {
            if (progress != null) progress.on(100);
            return;
        }
        throw new Err("Saat kadranı reddetti: " + (r[2] == 1 ? "dosya doğrulaması (checksum) hatalı" : r[2] == 2 ? "dosya çok büyük" : Hex.of(r)));
    }

    private void transferFace(List<byte[]> packets, int every, int pauseMs, Progress progress) throws Err, Retry {
        byte[] r = request(b(0x1A, 0x02), Haylou::faceReply, 10000);
        if (r == null || r[1] != 2) throw new Err("Saat kadran yüklemeye hazırlanamadı");
        int idx = 0, inBlock = 0, n = packets.size();
        while (idx < n) {
            byte[] p = packets.get(idx);
            boolean blockEnd = inBlock + p.length >= 4096 && idx + 1 < n;
            Waiter w = blockEnd ? expect(Haylou::faceReply) : null;   // register before writing
            byte[] pkt = new byte[p.length + 3];
            pkt[0] = 0x1B;
            pkt[1] = (byte) (idx >> 8);
            pkt[2] = (byte) idx;
            System.arraycopy(p, 0, pkt, 3, p.length);
            try {
                writeData(pkt);
            } catch (Err e) {
                if (w != null) drop(w);
                throw e;
            }
            inBlock += p.length;
            if (idx % every == every - 1) {
                try { Thread.sleep(pauseMs); } catch (InterruptedException e) { throw new Err("kesildi"); }
            }
            if (blockEnd) {
                r = await(w, 12000);
                if (r != null && r.length >= 3 && r[1] == 3 && r[2] == 4) {
                    inBlock = 0;
                    idx++;
                    if (progress != null) progress.on(idx * 100 / n);
                    continue;
                }
                if (r != null && r.length >= 5 && r[1] == 3 && r[2] == 3) {
                    idx = ((r[3] & 0xFF) << 8) | (r[4] & 0xFF);
                    inBlock = 0;
                    continue;
                }
                if (!ready) throw new Err("Haylou bağlantısı koptu");
                throw new Retry(r != null ? Hex.of(r) : "cevap yok");
            }
            idx++;
        }
    }
}
