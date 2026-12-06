package com.saatpaneli;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.service.notification.NotificationListenerService;
import android.view.KeyEvent;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Holds the watch connections. Runs only while needed: while the app is open (mode "app") or while a
 * watch is nearby (mode "presence", started/stopped by PresenceService). Never sticky.
 */
public class WatchService extends Service implements Sink {
    static volatile WatchService inst;
    static final String CH_CONN = "conn", CH_FIND = "find";
    static final int NOTIF_ID = 1, FIND_ID = 2;

    Huawei hw;
    Haylou hl;
    final ExecutorService hwEx = Executors.newSingleThreadExecutor(), hlEx = Executors.newSingleThreadExecutor();
    final Handler h = new Handler(Looper.getMainLooper());
    volatile boolean hwWanted, hlWanted, hwBusy, hlBusy;
    int hwRetry, hlRetry;
    long lastSync, lastWeather, lastMusic;
    Ringtone ring;
    Vibrator vib;

    public interface HwTask { Object run(Huawei h) throws Exception; }
    public interface HlTask { Object run(Haylou h) throws Exception; }

    // ---------- entry points ----------
    static void send(Context c, String action, String addr) {
        Intent i = new Intent(c, WatchService.class).setAction(action);
        if (addr != null) i.putExtra("addr", addr);
        try {
            c.startForegroundService(i);
        } catch (Exception e) {
            St.log("Servis başlatılamadı: " + e.getMessage());
        }
    }

    static void hw(Context c, String label, HwTask t) {
        WatchService s = inst;
        if (s == null || s.hw == null || !s.hw.ready) { toast(c, "Huawei bağlı değil"); return; }
        s.hwEx.submit(() -> s.runHw(label, t));
    }

    static void hl(Context c, String label, HlTask t) {
        WatchService s = inst;
        if (s == null || s.hl == null || !s.hl.ready) { toast(c, "Haylou bağlı değil"); return; }
        s.hlEx.submit(() -> s.runHl(label, t));
    }

    static void toast(Context c, String s) {
        St.MAIN.post(() -> Toast.makeText(c.getApplicationContext(), L.t(s), Toast.LENGTH_SHORT).show());
    }

    private void runHw(String label, HwTask t) {
        try {
            Object r = t.run(hw);
            if (r instanceof String) toast(this, (String) r);
        } catch (Exception e) {
            St.log("Huawei " + label + ": " + e.getMessage());
            toast(this, label + ": " + e.getMessage());
        }
        St.changed();
    }

    private void runHl(String label, HlTask t) {
        try {
            Object r = t.run(hl);
            if (r instanceof String) toast(this, (String) r);
        } catch (Exception e) {
            St.log("Haylou " + label + ": " + e.getMessage());
            toast(this, label + ": " + e.getMessage());
        }
        St.changed();
    }

    // ---------- lifecycle ----------
    @Override public void onCreate() {
        super.onCreate();
        inst = this;
        L.init(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_CONN, L.t("Saat bağlantısı"), NotificationManager.IMPORTANCE_LOW));
        NotificationChannel f = new NotificationChannel(CH_FIND, L.t("Telefonu bul"), NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(f);
        goForeground();
        St.serviceOn = true;
        try {
            NotificationListenerService.requestRebind(new ComponentName(this, NotifListener.class));
        } catch (Exception ignored) {
        }
        h.postDelayed(tick, 5 * 60 * 1000);
        startPhoneRx();
        watchMedia();
        h.postDelayed(() -> St.log(NotifListener.inst != null ? "Bildirim dinleyici hazır ✓"
                : "Bildirim dinleyici bağlı değil! Ayarlar > Bildirim erişimi'ni kapatıp aç"), 3000);
        St.log("Servis başladı (" + (St.presence(this) ? "saat yakındayken" : "uygulama açıkken") + " modu)");
        St.changed();
    }

    private void goForeground() {
        try {
            startForeground(NOTIF_ID, buildNotif(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (Exception e) {
            St.log("Ön plan servisi başlatılamadı: " + e.getMessage());
        }
    }

    private Notification buildNotif() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, WatchService.class).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = "Huawei: " + L.t(St.hwState) + "  ·  Haylou: " + L.t(St.hlState);
        return new Notification.Builder(this, CH_CONN)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(L.t("Saat Paneli"))
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, L.t("Kapat"), stop).build())
                .build();
    }

    void updateNotif() {
        if (inst == this) getSystemService(NotificationManager.class).notify(NOTIF_ID, buildNotif());
        St.changed();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        String a = intent != null && intent.getAction() != null ? intent.getAction() : "start";
        String addr = intent != null ? intent.getStringExtra("addr") : null;
        switch (a) {
            case "start":
                hwWanted = St.on(this, "en_hw", true);
                hlWanted = St.on(this, "en_hl", true);
                if (hwWanted) connectHw();
                if (hlWanted) connectHl();
                if (!hwWanted && !hlWanted) St.log("Ayarlar'da iki saat de kapalı");
                break;
            case "connect_hw": hwWanted = true; hwRetry = 0; connectHw(); break;
            case "phone_rx": startPhoneRx(); break;
            case "repair_hw": {
                Huawei old = hw;
                hw = null;
                hwWanted = true;
                hwRetry = 0;
                hwEx.submit(() -> {
                    if (old != null) old.close();
                    Huawei n = new Huawei(this, St.hwMac(this), this);
                    n.newPairing();
                    hw = n;
                    St.log("Huawei: yeni eşleşme başlıyor – saatte onay çıkarsa ✓ dokun");
                });
                connectHw();
                break;
            }
            case "connect_hl": hlWanted = true; hlRetry = 0; connectHl(); break;
            case "disconnect_hw": hwWanted = false; dropHw(); maybeStop(); break;
            case "disconnect_hl": hlWanted = false; dropHl(); maybeStop(); break;
            case "appeared":
                if (addr != null && addr.equalsIgnoreCase(St.hwMac(this)) && St.on(this, "en_hw", true)) {
                    hwWanted = true; hwRetry = 0; connectHw();
                } else if (addr != null && addr.equalsIgnoreCase(St.s(this, "hl_addr", "")) && St.on(this, "en_hl", true)) {
                    hlWanted = true; hlRetry = 0; connectHl();
                }
                maybeStop();
                break;
            case "disappeared":
                if (addr != null && addr.equalsIgnoreCase(St.hwMac(this))) { hwWanted = false; dropHw(); }
                if (addr != null && addr.equalsIgnoreCase(St.s(this, "hl_addr", ""))) { hlWanted = false; dropHl(); }
                maybeStop();
                break;
            case "stopfind":
                ring(false);
                if (hw != null && hw.ready) hwEx.submit(() -> { try { hw.stopFindPhone(); } catch (Exception ignored) { } });
                break;
            case "stop":
                stopAll();
                break;
        }
        return START_NOT_STICKY;
    }

    void maybeStop() {
        if (!hwWanted && !hlWanted) h.postDelayed(() -> { if (!hwWanted && !hlWanted) stopAll(); }, 3000);
    }

    void stopAll() {
        hwWanted = hlWanted = false;
        dropHw();
        dropHl();
        ring(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        if (!St.presence(this)) stopAll();   // "only while the app is open"
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (phoneRxOn) { try { unregisterReceiver(phoneRx); } catch (Exception ignored) { } phoneRxOn = false; }
        try {
            if (sessionsRx != null) getSystemService(MediaSessionManager.class).removeOnActiveSessionsChangedListener(sessionsRx);
            if (watched != null) watched.unregisterCallback(mediaCb);
        } catch (Exception ignored) { }
        if (inst == this) inst = null;
        Huawei a = hw; Haylou b = hl;
        new Thread(() -> { if (a != null) a.close(); if (b != null) b.close(); }).start();
        hwEx.shutdownNow();
        hlEx.shutdownNow();
        St.serviceOn = false;
        St.hwState = "kapalı";
        St.hlState = "kapalı";
        // the notification listener stays bound (Android does not reliably rebind it later); it ignores
        // everything while the service is off
        St.log("Servis durdu");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    // ---------- connections ----------
    void connectHw() {
        if (hwBusy || (hw != null && hw.ready)) return;
        hwBusy = true;
        St.hwState = "bağlanıyor";
        updateNotif();
        hwEx.submit(() -> {
            try {
                String mac = St.hwMac(this);
                if (hw == null || !hw.mac.equals(mac)) hw = new Huawei(this, mac, this);
                hw.connect();
                St.hwState = "bağlı";
                St.hwFeatures = hw.features();
                St.hwModel = hw.info.containsKey("name") ? hw.info.get("name") : "";
                St.hwSoftware = hw.info.containsKey("software") ? hw.info.get("software") : "";
                hwRetry = 0;
                St.log("Huawei bağlandı: " + St.hwModel + " " + St.hwSoftware + ", pil %" + St.hwBattery);
                hwBusy = false;
                updateNotif();
                afterHwConnect();
            } catch (Exception e) {
                hwBusy = false;
                St.hwState = "bağlanamadı";
                St.log("Huawei: " + e.getMessage());
                updateNotif();
                retryHw();
            } finally {
                hwBusy = false;
            }
        });
    }

    private void afterHwConnect() {
        try { St.hwTotals = hw.totals(); } catch (Exception e) { St.log("Huawei adımlar: " + e.getMessage()); }
        if (St.on(this, "auto_weather", true)) pushWeather(true, false);
        if (St.on(this, "auto_sync", true) && System.currentTimeMillis() - lastSync > 3600_000L) syncHw();
        St.changed();
    }

    void syncHw() {
        try {
            hw.syncHistory(new File(getFilesDir(), "huawei_data.json"), 7);
            lastSync = System.currentTimeMillis();
            St.log("Huawei geçmişi senkronize edildi");
        } catch (Exception e) {
            St.log("Huawei senkron: " + e.getMessage());
        }
        St.changed();
    }

    void retryHw() {
        if (!hwWanted) return;
        long delay = Math.min(300, 30L << Math.min(hwRetry++, 4)) * 1000;
        h.postDelayed(() -> { if (hwWanted && inst == this) connectHw(); }, delay);
    }

    void dropHw() {
        Huawei a = hw;
        if (a != null) hwEx.submit(a::close);
        St.hwState = "kapalı";
        updateNotif();
    }

    void connectHl() {
        if (hlBusy || (hl != null && hl.ready)) return;
        hlBusy = true;
        St.hlState = "bağlanıyor";
        updateNotif();
        hlEx.submit(() -> {
            try {
                if (hl == null) hl = new Haylou(this, this);
                hl.connect();
                St.hlState = "bağlı";
                hlRetry = 0;
                hlBusy = false;
                try { hl.syncTime(); } catch (Exception e) { St.log("Haylou saat: " + e.getMessage()); }
                try { hl.battery(); hl.firmware(); hl.steps(); } catch (Exception e) { St.log("Haylou: " + e.getMessage()); }
                St.log("Haylou bağlandı, pil %" + St.hlBattery);
                updateNotif();
                if (St.on(this, "auto_weather", true)) pushWeather(false, true);
            } catch (Exception e) {
                St.hlState = "bağlanamadı";
                St.log("Haylou: " + e.getMessage());
                updateNotif();
                retryHl();
            } finally {
                hlBusy = false;
            }
        });
    }

    void retryHl() {
        if (!hlWanted) return;
        long delay = Math.min(300, 30L << Math.min(hlRetry++, 4)) * 1000;
        h.postDelayed(() -> { if (hlWanted && inst == this) connectHl(); }, delay);
    }

    void dropHl() {
        Haylou a = hl;
        if (a != null) hlEx.submit(a::close);
        St.hlState = "kapalı";
        updateNotif();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            boolean hourly = System.currentTimeMillis() - lastWeather > 3600_000L;
            if (hw != null && hw.ready) hwEx.submit(() -> {
                try { hw.battery(); St.hwTotals = hw.totals(); } catch (Exception e) { St.log("Huawei: " + e.getMessage()); }
                if (St.on(WatchService.this, "auto_sync", true) && System.currentTimeMillis() - lastSync > 3600_000L) syncHw();
                St.changed();
            });
            if (hl != null && hl.ready) hlEx.submit(() -> {
                try { hl.battery(); hl.steps(); } catch (Exception e) { St.log("Haylou: " + e.getMessage()); }
                St.changed();
            });
            if (hourly && St.on(WatchService.this, "auto_weather", true))
                pushWeather(hw != null && hw.ready, hl != null && hl.ready);
            updateNotif();
            h.postDelayed(this, 5 * 60 * 1000);
        }
    };

    // ---------- weather ----------
    static double num(String s, double def) {
        try { return Double.parseDouble(s.replace(',', '.')); } catch (Exception e) { return def; }
    }

    JSONObject forecast() throws Exception {
        try { Loc.update(this); } catch (Exception ignored) { }
        JSONObject fc = Weather.fetch(num(St.lat(this), 39.925), num(St.lon(this), 32.837));
        JSONObject cur = fc.getJSONObject("current");
        St.weather = String.format(Locale.US, "%s %.0f°C, %s", St.city(this),
                cur.getDouble("temperature_2m"), Weather.describe(cur.getInt("weather_code")));
        lastWeather = System.currentTimeMillis();
        return fc;
    }

    void pushWeather(boolean toHw, boolean toHl) {
        if (toHw && hw != null) hwEx.submit(() -> {
            Huawei w = hw;
            if (w == null) return;
            JSONObject fc;
            try {
                fc = forecast();
            } catch (Exception e) {
                St.log("Hava durumu alınamadı (internet?): " + e.getMessage());
                w.weatherError(0);
                St.changed();
                return;
            }
            try {
                w.weather(fc, St.city(this));
                St.log("Huawei'ye hava durumu gönderildi: " + St.weather);
            } catch (Exception e) { St.log("Huawei hava: " + e.getMessage()); }
            St.changed();
        });
        if (toHl && hl != null) hlEx.submit(() -> {
            try {
                hl.weather(forecast(), St.label(this));
                St.log("Haylou'ya hava durumu gönderildi: " + St.weather);
            } catch (Exception e) { St.log("Haylou hava: " + e.getMessage()); }
            St.changed();
        });
    }

    // ---------- notification forwarding ----------
    static int hlType(String pkg) {
        switch (pkg) {
            case "com.whatsapp": case "com.whatsapp.w4b": return 7;
            case "com.samsung.android.messaging": case "com.google.android.apps.messaging": return 3;
            case "com.instagram.android": return 13;
            case "org.telegram.messenger": return 24;
            case "com.google.android.gm": return 19;
            case "com.facebook.katana": return 5;
            case "com.facebook.orca": return 9;
            case "com.twitter.android": return 6;
            case "com.google.android.youtube": return 23;
            case "com.snapchat.android": return 17;
            case "com.linkedin.android": return 12;
            case "com.skype.raider": return 8;
            case "jp.naver.line.android": return 11;
            case "com.viber.voip": return 14;
            default: return 4;
        }
    }

    static int hwType(String pkg) {
        switch (pkg) {
            case "com.whatsapp": case "com.whatsapp.w4b": case "com.samsung.android.messaging":
            case "com.google.android.apps.messaging": case "org.telegram.messenger": case "com.instagram.android":
            case "com.facebook.orca": case "com.viber.voip":
                return 0x02;
            case "com.google.android.gm": case "com.samsung.android.email.provider": case "com.microsoft.office.outlook":
                return 0x0F;
            default:
                return 0x7F;
        }
    }

    void forward(String pkg, String label, String title, String text, boolean call) { forward(pkg, label, title, text, call, false, null); }

    void forward(String pkg, String label, String title, String text, boolean call, boolean missed, String replyKey) {
        String t = title == null ? "" : Emoji.text(title).trim(), x = text == null ? "" : Emoji.text(text).trim();
        if (missed && hw != null && hw.ready) {
            // missed call: try the watch's missed-call type (0x0E) so it lands in its call list; fall back to a normal notification
            // phone app: title "Missed call", text = name; WhatsApp: title = name, text "Missed voice call"
            String tl = t.toLowerCase(new Locale("tr", "TR"));
            boolean titleIsLabel = t.isEmpty() || tl.contains("missed") || tl.contains("cevapsız");
            String who = titleIsLabel ? (x.isEmpty() ? t : x) : t, mt = t, mx = x;
            hwEx.submit(() -> {
                try {
                    hw.notify(who, "Cevapsız arama", 0x0E, pkg);
                    St.log("Huawei: cevapsız arama gönderildi (" + who + ")");
                } catch (Exception e) {
                    St.log("Huawei cevapsız arama türü kabul edilmedi (" + e.getMessage() + "), bildirim olarak gönderiliyor");
                    try { hw.notify(label + " · " + mt, mx, hwType(pkg), pkg); } catch (Exception ignored) { }
                }
            });
            if (hl != null && hl.ready) hlEx.submit(() -> {
                try { hl.notify("Cevapsız: " + who, 4); } catch (Exception ignored) { }
            });
            St.log("İletildi (" + label + "): cevapsız arama – " + who);
            return;
        }
        if (call) {
            x = t.isEmpty() ? "Gelen arama" : t + " arıyor";
            t = "Gelen arama";
        }
        if (t.isEmpty() && x.isEmpty()) return;
        final String ft = t, fx = x;
        if (hw != null && hw.ready && call) hwEx.submit(() -> {
            try { hw.callIncoming(title == null ? "" : title.trim()); }
            catch (Exception e) { St.log("Huawei arama: " + e.getMessage()); }
        });
        else if (hw != null && hw.ready) hwEx.submit(() -> {
            try {
                int type = hwType(pkg);
                String head = type == 0x7F && !call ? label + (ft.isEmpty() ? "" : " · " + ft) : ft;
                hw.notify(head.isEmpty() ? label : head, fx, type, pkg, replyKey);
            } catch (Exception e) { St.log("Huawei bildirim: " + e.getMessage()); }
        });
        if (hl != null && hl.ready) hlEx.submit(() -> {
            try {
                String s = call ? "Arama: " + (title == null || title.isEmpty() ? "?" : title)
                        : (ft.isEmpty() ? label : ft) + (fx.isEmpty() ? "" : ": " + fx);
                hl.notify(s, call ? 4 : hlType(pkg));
            } catch (Exception e) { St.log("Haylou bildirim: " + e.getMessage()); }
        });
        St.log("İletildi (" + label + "): " + (t.isEmpty() ? "" : t + " – ") + (x.length() > 60 ? x.substring(0, 60) + "…" : x));
    }

    // ---------- phone calls from the system's phone state (as Gadgetbridge does), not from notifications ----------
    boolean phoneRxOn, ringPending, ringSent, ringUnknown;
    String ringNum, voipName = "", voipRaw = "", voipPkg = "", voipLabel = "", voipNum = "";

    /** Phone number of the contact with exactly this display name, or null. */
    String contactNumber(String name) {
        if (name == null || name.isEmpty() || checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return null;
        try (android.database.Cursor cu = getContentResolver().query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER},
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " = ?", new String[]{name}, null)) {
            if (cu != null && cu.moveToFirst()) return cu.getString(0);
        } catch (Exception ignored) { }
        return null;
    }

    private static String lastDigits(String s) {
        String d = s == null ? "" : s.replaceAll("\\D", "");
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }
    long voipAt;

    /** A call from an app (WhatsApp, Telegram...): its notification carries the caller's name. */
    void voipCall(String pkg, String label, String title) {
        String raw = title == null ? "" : title.trim();
        String name = Emoji.text(raw);
        String who = (name.isEmpty() ? "Arama" : name) + " (" + label + ")";
        // the watch only answers "message" for a real-looking number: use the contact's number (or a dummy one);
        // when it comes back in 04/02 we know it was this app call and reply inside the app
        String cn = contactNumber(raw);
        if (cn == null && raw.replaceAll("[^0-9]", "").length() >= 7 && raw.matches("[+0-9 ()\\-~]+")) cn = raw.replaceAll("[^+0-9]", "");   // unsaved: WhatsApp shows the number
        String fake = cn != null ? cn : "0000000000";
        h.post(() -> {
            voipName = who;
            voipRaw = raw;
            voipNum = fake;
            voipPkg = pkg;
            voipLabel = label;
            voipAt = System.currentTimeMillis();
            if (ringPending) { St.log("Uygulama araması: " + who); return; }   // sendRing will use the name
            if (ringSent && !ringUnknown) return;
            ringSent = true;
            ringUnknown = false;
            St.log("Uygulama araması saate gönderiliyor: " + who);
            if (hw != null && hw.ready) hwEx.submit(() -> {
                // the caller's name goes in the number field, so "message" on the watch works for app calls too
                try { hw.callStop(); hw.callIncoming(who, fake); } catch (Exception e) { St.log("Huawei arama: " + e.getMessage()); }
            });
            if (hl != null && hl.ready) hlEx.submit(() -> {
                try { hl.notify("Arama: " + who, 4); } catch (Exception e) { St.log("Haylou arama: " + e.getMessage()); }
            });
        });
    }

    void startPhoneRx() {
        if (phoneRxOn) return;
        if (!phoneStateOk(this)) { St.log("Telefon durumu izni yok: aramalar bildirimden algılanacak"); return; }
        try {
            registerReceiver(phoneRx, new android.content.IntentFilter(android.telephony.TelephonyManager.ACTION_PHONE_STATE_CHANGED));
            phoneRxOn = true;
            St.log("Arama dinleyici çalışıyor ✓");
        } catch (Exception e) { St.log("Arama dinleyici kurulamadı: " + e.getMessage()); }
    }

    static boolean phoneStateOk(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private final android.content.BroadcastReceiver phoneRx = new android.content.BroadcastReceiver() {
        @Override @SuppressWarnings("deprecation")
        public void onReceive(Context c, Intent i) {
            String st = i.getStringExtra(android.telephony.TelephonyManager.EXTRA_STATE);
            String num = i.getStringExtra(android.telephony.TelephonyManager.EXTRA_INCOMING_NUMBER);
            if (android.telephony.TelephonyManager.EXTRA_STATE_RINGING.equals(st)) {
                if (num != null && !num.isEmpty()) {
                    ringNum = num;
                    if (ringPending) {   // the number is here: no need to wait any longer
                        h.removeCallbacks(sendRing);
                        h.post(sendRing);
                        return;
                    }
                }
                if (!ringPending && !ringSent) {
                    if (System.currentTimeMillis() - voipAt < 5000) {   // WhatsApp etc. already sent with its name
                        ringSent = true;
                        St.log("Telefon çalıyor (uygulama araması, zaten gönderildi)");
                        return;
                    }
                    // the broadcast comes twice (without, then with the number): wait a moment for the number;
                    // an app call (WhatsApp...) has no number, its notification brings the name a bit later
                    ringPending = true;
                    St.log("Telefon çalıyor");
                    h.postDelayed(sendRing, ringNum != null ? 0 : 1500);
                }
            } else {
                h.removeCallbacks(sendRing);
                boolean was = ringSent;
                ringPending = ringSent = false;
                ringNum = null;
                if (was) {
                    St.log(android.telephony.TelephonyManager.EXTRA_STATE_OFFHOOK.equals(st) ? "Arama açıldı" : "Arama bitti");
                    callEnded();
                }
            }
        }
    };

    private final Runnable sendRing = () -> {
        if (!ringPending) return;
        ringPending = false;
        ringSent = true;
        String num = ringNum;
        if (num != null) voipAt = 0;   // a real phone call: "message" must go out as SMS
        String name = contactName(num);
        String who;
        if (name != null) who = Emoji.text(name);
        else if (num != null) who = num;
        else if (System.currentTimeMillis() - voipAt < 8000 && !voipName.isEmpty()) { who = voipName; num = voipNum; }
        else who = "Bilinmeyen numara";
        ringUnknown = name == null && num == null && "Bilinmeyen numara".equals(who);
        St.log("Gelen arama saate gönderiliyor: " + who);
        final String fnum = num;
        if (hw != null && hw.ready) hwEx.submit(() -> {
            try {
                hw.callIncoming(who, fnum);
                St.log("Huawei'ye arama gönderildi ✓" + (fnum != null ? " (numara ile)" : ""));
            } catch (Exception e) {
                St.log("Huawei arama hatası: " + e.getMessage() + " – bildirim olarak deneniyor");
                try { hw.notify("Gelen arama", who + " arıyor", 0x7F, "com.android.phone"); } catch (Exception ignored) { }
            }
        });
        else St.log("Huawei bağlı değil, arama saate gidemedi");
        if (hl != null && hl.ready) hlEx.submit(() -> {
            try { hl.notify("Arama: " + who, 4); } catch (Exception e) { St.log("Haylou arama: " + e.getMessage()); }
        });
    };

    String contactName(String num) {
        if (num == null || num.isEmpty() || checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return null;
        try (android.database.Cursor cu = getContentResolver().query(
                android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(num)),
                new String[]{android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (cu != null && cu.moveToFirst()) return cu.getString(0);
        } catch (Exception ignored) { }
        return null;
    }

    /** Reply chosen on the watch for an SMS or a ringing call ("message" button): send it as SMS; if the
     *  phone is ringing, reject the call too (that is what the button means). */
    @SuppressWarnings("deprecation")
    void smsReply(String number, String text) {
        if (checkSelfPermission(android.Manifest.permission.SEND_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            St.log("SMS gönderilemedi: SMS izni yok");
            return;
        }
        boolean ringing = ringSent || ringPending;
        try {
            android.telephony.SmsManager sm = android.os.Build.VERSION.SDK_INT >= 31
                    ? getSystemService(android.telephony.SmsManager.class) : android.telephony.SmsManager.getDefault();
            java.util.ArrayList<String> parts = sm.divideMessage(text);
            sm.sendMultipartTextMessage(number, null, parts, null, null);
            St.log("SMS gönderildi (" + number + "): " + text);
        } catch (Exception e) {
            St.log("SMS gönderilemedi: " + e.getMessage());
        }
        if (ringing) callControl("reject");
    }

    /** "Message" pressed on the watch's call screen. For a phone call the watch gives the number: send an SMS.
     *  For an app call (WhatsApp...) we gave the watch the caller's name instead of a number: answer in that app
     *  through the reply box of the caller's latest message notification. Then reject the call. */
    void callMessage(String num, String text) {
        boolean recent = System.currentTimeMillis() - voipAt < 120000;
        boolean app = recent && (lastDigits(num).equals(lastDigits(voipNum)) || num.equals(voipRaw) || !num.matches(".*\\d{5,}.*"));
        St.log("Aramaya mesaj: " + (app ? voipLabel + " araması, uygulamadan cevaplanıyor" : "telefon araması, SMS"));
        if (app) {
            if (!NotifListener.replyTo(this, voipPkg, voipRaw, text))
                St.log(voipLabel + " cevabı gönderilemedi: bu kişiden telefonda okunmamış mesaj bildirimi yok");
            callControl("reject");
        } else if (!num.isEmpty()) {
            smsReply(num, text);
        } else St.log("Aramaya mesaj gönderilemedi: numara yok");
    }

    /** True while phone calls come from the phone state (then the dialer's own call notification is not forwarded). */
    boolean phoneCallsHandled() { return phoneRxOn; }

    /** The call was answered, rejected or ended on the phone: stop the ringing screen on the watch. */
    void callEnded() {
        h.post(() -> {   // app calls (WhatsApp) never bring the phone back to "idle": reset here too
            h.removeCallbacks(sendRing);
            ringPending = ringSent = ringUnknown = false;
        });
        if (hw != null && hw.ready && hw.callActive()) hwEx.submit(() -> {
            try { hw.callStop(); St.log("Huawei: arama ekranı kapatıldı"); }
            catch (Exception e) { St.log("Huawei arama durdurma: " + e.getMessage()); }
        });
    }

    /** Accept / reject pressed on the watch. Needs the "phone calls" permission (ANSWER_PHONE_CALLS). */
    @SuppressWarnings("deprecation")
    private void callControl(String action) {
        boolean accept = "accept".equals(action);
        // 1) press the button on the call notification itself (works for the phone app and WhatsApp alike)
        android.app.Notification.Action[] acts = NotifListener.callActions;
        if (acts != null) {
            String[] words = accept ? new String[]{"cevap", "yanıt", "answer", "accept", "kabul"}
                    : new String[]{"reddet", "decline", "reject", "kapat", "hang up", "sonlandır", "dismiss", "end"};
            for (android.app.Notification.Action a : acts) {
                if (a == null || a.title == null || a.actionIntent == null) continue;
                String ti = a.title.toString().toLowerCase(new Locale("tr", "TR"));
                for (String w : words) if (ti.contains(w)) {
                    try {
                        a.actionIntent.send();
                        St.log("Saatten arama " + (accept ? "cevaplandı" : "reddedildi") + " (bildirim tuşu: " + a.title + ")");
                        return;
                    } catch (Exception e) {
                        St.log("Bildirim tuşu çalışmadı: " + e.getMessage());
                    }
                }
            }
            StringBuilder sb = new StringBuilder();
            for (android.app.Notification.Action a : acts) if (a != null) sb.append(a.title).append(" | ");
            St.log("Arama bildirimindeki tuşlar: " + sb);
        }
        // 2) fall back to the system call API (phone calls only)
        android.telecom.TelecomManager tm = getSystemService(android.telecom.TelecomManager.class);
        if (tm == null) return;
        if (checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            St.log("Saatten arama " + ("accept".equals(action) ? "cevaplanamadı" : "reddedilemedi") + ": 'Telefon aramaları' izni yok (uygulamayı açınca istenir)");
            if (!"accept".equals(action)) try { tm.silenceRinger(); } catch (Exception ignored) { }
            return;
        }
        try {
            if ("accept".equals(action)) {
                tm.acceptRingingCall();
                St.log("Arama saatten cevaplandı");
            } else {
                boolean ok = tm.endCall();
                if (!ok) tm.silenceRinger();
                St.log(ok ? "Arama saatten reddedildi" : "Arama reddedilemedi, zil susturuldu");
            }
        } catch (Exception e) {
            St.log("Arama kontrolü: " + e.getMessage());
        }
    }

    /** Something about the playing music changed: send the now-playing info shortly (several changes in a row = one send). */
    void onMediaChanged() {
        h.removeCallbacks(pushMusic);
        h.postDelayed(pushMusic, 350);
    }

    private String lastMusicSig = "";
    private long mediaKeyAt, skipAt;
    private boolean forceMusic;
    private final Runnable pushMusic = () -> {
        Huawei w = hw;
        if (w == null || !w.ready || !w.supports(0x25, 0x02)) return;
        Object[] m = music();
        long now = System.currentTimeMillis();
        // right after next / prev the player is briefly empty: wait instead of telling the watch "no music"
        // (and briefly "paused"): wait for the new song instead of telling the watch it stopped
        if (now - skipAt < 4000 && (Integer) m[2] != PlaybackState.STATE_PLAYING) { onMediaChanged(); return; }
        if (now - mediaKeyAt < 4000 && (Integer) m[2] == PlaybackState.STATE_NONE) { onMediaChanged(); return; }
        String sig = m[0] + "|" + m[1] + "|" + m[2] + "|" + m[4];
        if (!forceMusic && sig.equals(lastMusicSig) && now - lastMusic < 10_000) return;   // nothing new
        forceMusic = false;
        lastMusicSig = sig;
        lastMusic = now;
        hwEx.submit(() -> { try { w.musicInfo(); } catch (Exception ignored) { } });
    };

    // follow the active player directly: the media notification is not always re-posted when the song changes
    private MediaSessionManager.OnActiveSessionsChangedListener sessionsRx;
    private MediaController watched;
    private final MediaController.Callback mediaCb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata md) { onMediaChanged(); }
        @Override public void onPlaybackStateChanged(PlaybackState st) { onMediaChanged(); }
        @Override public void onSessionDestroyed() { onMediaChanged(); }
    };

    void watchMedia() {
        try {
            MediaSessionManager m = getSystemService(MediaSessionManager.class);
            ComponentName cn = new ComponentName(this, NotifListener.class);
            if (sessionsRx == null) {
                sessionsRx = this::follow;
                m.addOnActiveSessionsChangedListener(sessionsRx, cn, h);
            }
            follow(m.getActiveSessions(cn));
        } catch (Exception e) {
            sessionsRx = null;   // no notification access yet; tried again on the next media notification
        }
    }

    private void follow(List<MediaController> l) {
        MediaController c = l == null || l.isEmpty() ? null : l.get(0);
        if (watched != null && c != null && watched.getSessionToken().equals(c.getSessionToken())) return;
        if (watched != null) try { watched.unregisterCallback(mediaCb); } catch (Exception ignored) { }
        watched = c;
        if (c != null) c.registerCallback(mediaCb, h);
        onMediaChanged();
    }

    // ---------- Sink ----------
    @Override public void ev(String src, String type, Object v) {
        boolean isHw = "hw".equals(src);
        switch (type) {
            case "status":
                if ("disconnected".equals(v)) {
                    if (isHw) { St.hwState = "koptu"; St.hwHrRunning = false; St.log("Huawei bağlantısı koptu"); retryHw(); }
                    else { St.hlState = "koptu"; St.log("Haylou bağlantısı koptu"); retryHl(); }
                    updateNotif();
                } else if (!isHw && !"connected".equals(v)) {
                    St.hlState = String.valueOf(v);
                    updateNotif();
                }
                break;
            case "battery":
                if (isHw) St.hwBattery = (Integer) v; else St.hlBattery = (Integer) v;
                break;
            case "hr":
                if (isHw) St.hwBpm = (Integer) v; else St.hlBpm = (Integer) v;
                break;
            case "findphone":
                h.post(() -> {
                    boolean on = v == null ? ring == null : (Boolean) v;
                    // some watches send "start" again when stop is pressed: a second start while ringing means stop
                    if (on && ring != null && System.currentTimeMillis() - ringStart > 2000) on = false;
                    St.log((isHw ? "Huawei" : "Haylou") + " telefonu bul: " + (on ? "başlat" : "durdur"));
                    ring(on);
                });
                break;
            case "media":
                h.post(() -> media((String) v));
                break;
            case "call":
                h.post(() -> callControl((String) v));
                break;
            case "call_sms": {
                String[] r = (String[]) v;
                h.post(() -> callMessage(r[0], r[1]));
                break;
            }
            case "reply": {
                String[] r = (String[]) v;
                if ("1".equals(r[2])) h.post(() -> smsReply(r[0], r[1]));   // SMS: key is the phone number
                else h.post(() -> NotifListener.reply(this, r[0], r[1]));
                break;
            }
            case "shutter":
                St.log((isHw ? "Huawei" : "Haylou") + ": kamera deklanşörüne basıldı");
                break;
            case "weather_request":
                pushWeather(true, false);
                break;
            case "toast":
                toast(this, String.valueOf(v));
                St.log(String.valueOf(v));
                break;
        }
        St.changed();
    }

    @Override public Object[] music() {
        String artist = "", title = "Müzik yok";
        // the watch uses Android's PlaybackState numbers: 3 playing, 2 paused, 0 nothing (1 = stopped)
        int state = PlaybackState.STATE_NONE;
        try {
            MediaSessionManager m = getSystemService(MediaSessionManager.class);
            List<MediaController> l = m.getActiveSessions(new ComponentName(this, NotifListener.class));
            if (!l.isEmpty()) {
                MediaController c = l.get(0);
                MediaMetadata md = c.getMetadata();
                String t = null;
                if (md != null) {
                    String a = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                    t = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                    if (a != null) artist = a;
                    if (t != null && !t.isEmpty()) title = t;
                }
                PlaybackState ps = c.getPlaybackState();
                if (ps != null) {
                    int s = ps.getState();
                    // switching songs (buffering / skipping) still counts as playing, so the watch keeps its player open
                    boolean playing = s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
                            || s == PlaybackState.STATE_CONNECTING || s == PlaybackState.STATE_SKIPPING_TO_NEXT
                            || s == PlaybackState.STATE_SKIPPING_TO_PREVIOUS || s == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM
                            || s == PlaybackState.STATE_FAST_FORWARDING || s == PlaybackState.STATE_REWINDING;
                    state = playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
                    if (!playing && (t == null || t.isEmpty()) && (s == PlaybackState.STATE_NONE || s == PlaybackState.STATE_STOPPED)) state = PlaybackState.STATE_NONE;
                }
            }
        } catch (Exception ignored) {
        }
        AudioManager am = getSystemService(AudioManager.class);
        return new Object[]{artist, title, state, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), am.getStreamVolume(AudioManager.STREAM_MUSIC)};
    }

    void media(String action) {
        AudioManager am = getSystemService(AudioManager.class);
        int code = 0;
        mediaKeyAt = System.currentTimeMillis();
        forceMusic = true;   // the watch waits for an answer even if nothing visible changed
        if (action.equals("next") || action.equals("prev")) skipAt = mediaKeyAt;
        if (action.startsWith("vol:")) {
            try {
                int want = Integer.parseInt(action.substring(4)), max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(max, want)), 0);
                St.log("Saatten ses: " + want + "/" + max);
            } catch (Exception e) { St.log("Ses ayarlanamadı: " + e.getMessage()); }
            onMediaChanged();
            return;
        }
        switch (action) {
            case "playpause": code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
            case "play": code = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pause": code = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "next": code = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "prev": code = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "volup": am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); break;
            case "voldown": am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); break;
        }
        if (code != 0) {
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        }
        // the player needs a moment to switch songs; the session callbacks also report it
        h.postDelayed(this::onMediaChanged, 700);
        h.postDelayed(this::onMediaChanged, 2000);
    }

    // ---------- find phone ----------
    long ringStart;

    void ring(boolean on) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (on) {
            if (ring != null) return;
            ringStart = System.currentTimeMillis();
            St.log("Saat telefonu arıyor");
            try {
                Uri u = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
                if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                ring = RingtoneManager.getRingtone(this, u);
                ring.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
                ring.setLooping(true);
                ring.play();
            } catch (Exception e) {
                St.log("Zil çalınamadı: " + e.getMessage());
            }
            try {
                vib = getSystemService(VibratorManager.class).getDefaultVibrator();
                vib.vibrate(VibrationEffect.createWaveform(new long[]{0, 600, 400}, 0));
            } catch (Exception ignored) {
            }
            PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, WatchService.class).setAction("stopfind"),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(FIND_ID, new Notification.Builder(this, CH_FIND)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle(L.t("Telefon aranıyor"))
                    .setContentText(L.t("Saatten başlatıldı. Durdurmak için dokun."))
                    .setContentIntent(stop).setDeleteIntent(stop).setAutoCancel(true)
                    .addAction(new Notification.Action.Builder(null, L.t("Durdur"), stop).build())
                    .build());
            h.postDelayed(() -> ring(false), 60_000);
        } else {
            if (ring != null) { try { ring.stop(); } catch (Exception ignored) { } ring = null; }
            if (vib != null) { vib.cancel(); vib = null; }
            nm.cancel(FIND_ID);
        }
    }
}
