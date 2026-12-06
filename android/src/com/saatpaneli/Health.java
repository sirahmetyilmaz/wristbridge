package com.saatpaneli;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/** Summary of the Huawei history file (huawei_data.json) for the UI. */
final class Health {
    float[] hourly = new float[24];
    float[] week = new float[7];
    String[] weekLabels = new String[7];
    int lastHr, hrMin, hrMax, spo2, rhr;
    String lastHrAt = "", synced = "hiç";
    int deep, light, rem, other;
    String sleepRange = "";
    boolean any;

    private static long cachedMod = -1;
    private static Health cached;

    static synchronized Health load(File f) {
        long mod = f.exists() ? f.lastModified() : 0;
        if (cached != null && mod == cachedMod) return cached;
        cachedMod = mod;
        cached = compute(St.readJson(f));
        return cached;
    }

    private static long dayStart(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis() / 1000;
    }

    static Health compute(JSONObject data) {
        Health h = new Health();
        long now = System.currentTimeMillis();
        long today = dayStart(now);
        long[] starts = new long[8];
        Calendar c = Calendar.getInstance();
        SimpleDateFormat dm = new SimpleDateFormat("dd/MM", Locale.US);
        for (int i = 0; i < 7; i++) {
            c.setTimeInMillis(now);
            c.add(Calendar.DAY_OF_YEAR, i - 6);
            starts[i] = dayStart(c.getTimeInMillis());
            h.weekLabels[i] = dm.format(new Date(starts[i] * 1000));
        }
        starts[7] = today + 86400 * 2;
        long last = data.optLong("last_sync", 0);
        if (last > 0) h.synced = new SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new Date(last * 1000));
        JSONObject s = data.optJSONObject("samples");
        long lastHrTs = 0, lastSpTs = 0, lastRhrTs = 0;
        h.hrMin = 999;
        if (s != null) {
            for (Iterator<String> it = s.keys(); it.hasNext(); ) {
                String k = it.next();
                long ts;
                try { ts = Long.parseLong(k); } catch (NumberFormatException e) { continue; }
                JSONObject o = s.optJSONObject(k);
                if (o == null) continue;
                h.any = true;
                int steps = o.optInt("steps", 0);
                if (ts >= today && ts < today + 86400) {
                    c.setTimeInMillis(ts * 1000);
                    h.hourly[c.get(Calendar.HOUR_OF_DAY)] += steps;
                }
                for (int i = 0; i < 7; i++) if (ts >= starts[i] && ts < starts[i] + 86400) h.week[i] += steps;
                int hr = o.optInt("hr", 0);
                if (hr > 0) {
                    if (ts > lastHrTs) { lastHrTs = ts; h.lastHr = hr; }
                    if (ts >= today) { h.hrMin = Math.min(h.hrMin, hr); h.hrMax = Math.max(h.hrMax, hr); }
                }
                int sp = o.optInt("spo2", 0);
                if (sp > 0 && ts > lastSpTs) { lastSpTs = ts; h.spo2 = sp; }
                int r = o.optInt("rhr", 0);
                if (r > 0 && ts > lastRhrTs) { lastRhrTs = ts; h.rhr = r; }
            }
        }
        if (h.hrMin == 999) h.hrMin = 0;
        if (lastHrTs > 0) h.lastHrAt = new SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new Date(lastHrTs * 1000));
        JSONArray sl = data.optJSONArray("sleep");
        long from = now / 1000 - 20 * 3600, first = Long.MAX_VALUE, end = 0;
        if (sl != null) for (int i = 0; i < sl.length(); i++) {
            JSONArray x = sl.optJSONArray(i);
            if (x == null || x.optLong(1) < from) continue;
            int mins = (int) ((x.optLong(1) - x.optLong(0)) / 60);
            int type = x.optInt(2);
            if (type == 7) h.deep += mins; else if (type == 6) h.light += mins; else if (type == 8) h.rem += mins; else h.other += mins;
            first = Math.min(first, x.optLong(0));
            end = Math.max(end, x.optLong(1));
        }
        if (end > 0) {
            SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
            h.sleepRange = hm.format(new Date(first * 1000)) + " – " + hm.format(new Date(end * 1000));
        }
        return h;
    }

    static String dur(int mins) { return (mins / 60) + " sa " + (mins % 60) + " dk"; }
}
