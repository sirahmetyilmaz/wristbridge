package com.saatpaneli;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Shared app state, preferences and a tiny change bus for the UI. */
public final class St {
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    // ---- live state (written by the service, read by the UI) ----
    public static volatile String hwState = "kapalı", hlState = "kapalı";
    public static volatile int hwBattery = -1, hlBattery = -1, hwBpm = 0, hlBpm = 0;
    public static volatile String hwModel = "", hwSoftware = "", hlFirmware = "";
    public static volatile JSONObject hwFeatures = new JSONObject();
    public static volatile long[] hwTotals = null;           // steps, kcal, dist(m)
    public static volatile int[] hlSteps = null;             // walk, run, total
    public static volatile JSONArray hwFaces = null, hwAlarms = null;
    public static volatile boolean hwHrRunning = false;
    public static volatile String weather = "";
    public static volatile boolean serviceOn = false;

    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static Runnable listener;

    public static void setListener(Runnable r) { listener = r; }

    public static void changed() {
        MAIN.post(() -> { if (listener != null) listener.run(); });
    }

    public static void log(String s) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + s;
        synchronized (LOG) {
            LOG.addFirst(line);
            while (LOG.size() > 300) LOG.removeLast();
        }
        android.util.Log.i("SaatPaneli", s);
        changed();
    }

    public static String logText() {
        synchronized (LOG) { return String.join("\n", LOG); }
    }

    // ---- preferences ----
    static SharedPreferences p(Context c) { return c.getSharedPreferences("cfg", Context.MODE_PRIVATE); }

    public static String mode(Context c) { return p(c).getString("mode", "app"); }
    public static boolean presence(Context c) { return "presence".equals(mode(c)); }
    public static boolean on(Context c, String k, boolean def) { return p(c).getBoolean(k, def); }
    public static void set(Context c, String k, boolean v) { p(c).edit().putBoolean(k, v).apply(); }
    public static String s(Context c, String k, String def) { return p(c).getString(k, def); }
    public static void set(Context c, String k, String v) { p(c).edit().putString(k, v).apply(); }
    public static int i(Context c, String k, int def) { return p(c).getInt(k, def); }
    public static void set(Context c, String k, int v) { p(c).edit().putInt(k, v).apply(); }

    /** Time sent to the watches: the phone's clock, or the phone's clock plus the offset of a manually entered time. */
    public static long now(Context c) {
        long t = System.currentTimeMillis();
        return on(c, "auto_time", true) ? t : t + p(c).getLong("time_offset", 0);
    }

    public static String hwMac(Context c) { return s(c, "hw_mac", local(c, "hw_mac", "")).toUpperCase(Locale.US); }

    // ---- personal defaults: assets/local_defaults.json (not in the repository; see local_defaults.example.json) ----
    private static JSONObject localDefaults;

    /** A default from the owner's local_defaults.json, else fallback. Saved settings always win over this. */
    public static synchronized String local(Context c, String key, String fallback) {
        if (localDefaults == null) {
            localDefaults = new JSONObject();
            try (java.io.InputStream in = c.getAssets().open("local_defaults.json")) {
                localDefaults = new JSONObject(new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) { }
        }
        return localDefaults.optString(key, fallback);
    }

    public static String city(Context c) { return s(c, "city", local(c, "city", "Ankara")); }
    public static String label(Context c) { return s(c, "label", local(c, "label", "Ank")); }
    public static String lat(Context c) { return s(c, "lat", local(c, "lat", "39.925")); }
    public static String lon(Context c) { return s(c, "lon", local(c, "lon", "32.837")); }

    public static final Set<String> DEFAULT_FWD = new HashSet<>(Arrays.asList(
            "com.whatsapp", "com.whatsapp.w4b", "com.samsung.android.messaging", "com.google.android.apps.messaging",
            "com.samsung.android.dialer", "com.samsung.android.incallui", "com.google.android.dialer",
            "com.android.server.telecom", "org.telegram.messenger", "com.instagram.android", "com.google.android.gm"));

    public static Set<String> fwd(Context c) {
        return new HashSet<>(p(c).getStringSet("fwd", DEFAULT_FWD));
    }

    public static void setFwd(Context c, Set<String> s) { p(c).edit().putStringSet("fwd", new HashSet<>(s)).apply(); }

    /** Settings section stored as JSON, falling back to defaults. */
    public static JSONObject json(Context c, String key) {
        try {
            JSONObject def = new JSONObject(DEFAULTS.getString(key));
            String v = p(c).getString("j_" + key, null);
            if (v != null) {
                JSONObject cur = new JSONObject(v);
                for (java.util.Iterator<String> it = cur.keys(); it.hasNext(); ) {
                    String k = it.next();
                    def.put(k, cur.get(k));
                }
            }
            return def;
        } catch (Exception e) { return new JSONObject(); }
    }

    public static void putJson(Context c, String key, JSONObject o) { p(c).edit().putString("j_" + key, o.toString()).apply(); }

    static final JSONObject DEFAULTS = new JSONObject();
    static {
        try {
            DEFAULTS.put("hw_general", "{\"raise_wrist\":false,\"time24\":true,\"language\":\"tr-TR\",\"metric\":true," +
                    "\"celsius\":true,\"wear\":\"left\",\"rotate\":false,\"bt_alert\":true}");
            DEFAULTS.put("hw_notify", "{\"dnd_not_worn\":false,\"dnd\":false,\"dnd_start\":\"23:00\",\"dnd_end\":\"07:00\",\"dnd_lift\":false}");
            DEFAULTS.put("hw_health", "{\"auto_hr\":false,\"realtime_hr\":false,\"hr_high\":0,\"hr_low\":0,\"spo2_auto\":false,\"spo2_low\":0," +
                    "\"trusleep\":false,\"sleep_breath\":false,\"stress\":false}");
            DEFAULTS.put("hw_reminder", "{\"enabled\":false,\"interval\":60,\"start\":\"09:00\",\"end\":\"21:00\",\"weekdays_only\":false}");
            DEFAULTS.put("hw_profile", "{\"height\":175,\"weight\":70,\"birthday\":\"1995-01-01\",\"sex\":\"male\",\"step_goal\":8000}");
            DEFAULTS.put("hl_formats", "{\"hour24\":true,\"metric\":true,\"language\":\"tr\",\"hr_auto\":false}");
            DEFAULTS.put("hl_profile", "{\"height\":175,\"weight\":70,\"age\":25,\"sex\":\"male\",\"step_goal\":8000," +
                    "\"screen_on\":10,\"raise_wrist\":false,\"lost_warning\":false,\"hr_high\":0,\"hr_low\":0}");
            DEFAULTS.put("hl_sedentary", "{\"enabled\":false,\"interval\":60,\"start\":\"09:00\",\"end\":\"18:00\",\"noon_dnd\":true}");
            DEFAULTS.put("hl_dnd", "{\"enabled\":false,\"start\":\"23:00\",\"end\":\"07:00\"}");
        } catch (Exception ignored) {
        }
    }

    // ---- small file helpers ----
    public static JSONObject readJson(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
        } catch (Exception e) { return new JSONObject(); }
    }

    public static void writeJson(File f, JSONObject o) {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { return; }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    public static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        return o.toByteArray();
    }
}
