package com.saatpaneli;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.CRC32;

/** Haylou Solar LS05 watch-face (.bin) builder. Port of app/face.py (themes + the horizontal "yatay" layout).
 *  Format: 24 B header, 24 B descriptors sorted by type, 00 00, then RGB565 big-endian frames
 *  (0x0000 = transparent). Digit strips have 14 frames: - . / 0..9 : */
final class Face {
    static final int W = 240, H = 240;
    static final String STRIP = "-./0123456789:";
    static final String[] WEEK_TR = {"PAZ", "PZT", "SAL", "ÇAR", "PER", "CUM", "CMT"};   // 0 = Sunday

    static final int T_PREVIEW = 10, T_DATESEP = 14, T_WEEK = 15, T_BG = 17;
    static final int T_BATT = 8, T_BT = 9, T_HEARTICON = 18, T_STEPICON = 24;
    static final int[] T_HR = {35, 36, 37};
    static final int[] T_STEP = {38, 39, 40, 41, 42};
    static final int T_WICON = 20, T_WTEMP = 21, T_WUNIT = 22;
    static final int T_H1 = 57, T_H2 = 58, T_M1 = 59, T_M2 = 60;
    static final int T_MON1 = 63, T_MON2 = 64, T_DAY1 = 65, T_DAY2 = 66;

    static final String[] THEME_KEYS = {"gece", "spor", "gunbatimi", "minimal", "foto"};
    static final String[] THEME_NAMES = {"Gece Mavisi", "Karbon Spor", "Gün Batımı", "Minimal", "Kendi fotoğrafım"};
    static final String[] WIDGETS = {"battery", "bt", "steps", "hr", "weather"};
    static final String[] WIDGET_NAMES = {"Pil", "Bluetooth", "Adım", "Nabız", "Hava durumu"};
    static final String[] GROUP_KEYS = {"time", "week", "date", "steps", "hr", "weather", "bt", "battery"};
    static final String[] GROUP_NAMES = {"Saat", "Gün adı", "Tarih", "Adım", "Nabız", "Hava", "Bluetooth", "Pil"};
    static final int MAX_SHIFT = 60;

    // "yatay" (horizontal) layout: hh:mm on one line, weekday + date underneath, widgets around
    private static Map<String, int[]> layout() {
        Map<String, int[]> L = new HashMap<>();
        L.put("digit", new int[]{38, 66}); L.put("small", new int[]{13, 22}); L.put("week", new int[]{44, 22});
        L.put("h1", new int[]{36, 76}); L.put("h2", new int[]{75, 76}); L.put("m1", new int[]{127, 76}); L.put("m2", new int[]{166, 76});
        L.put("colon", new int[]{120, 109}); L.put("date", new int[]{88, 170}); L.put("week_pos", new int[]{98, 146});
        L.put("wdigit", new int[]{9, 15}); L.put("steps", new int[]{64, 42}); L.put("stepicon", new int[]{111, 43});
        L.put("hr", new int[]{130, 42}); L.put("hearticon", new int[]{159, 43}); L.put("bt", new int[]{96, 199});
        L.put("battery", new int[]{114, 201}); L.put("wicon", new int[]{92, 19}); L.put("wtemp", new int[]{114, 21});
        L.put("wunit", new int[]{134, 21});
        return L;
    }

    private static String[] group(String g) {
        switch (g) {
            case "time": return new String[]{"h1", "h2", "m1", "m2", "colon"};
            case "week": return new String[]{"week_pos"};
            case "date": return new String[]{"date"};
            case "steps": return new String[]{"steps", "stepicon"};
            case "hr": return new String[]{"hr", "hearticon"};
            case "bt": return new String[]{"bt"};
            case "battery": return new String[]{"battery"};
            case "weather": return new String[]{"wicon", "wtemp", "wunit"};
            default: return new String[0];
        }
    }

    static int clampShift(int v) { return Math.max(-MAX_SHIFT, Math.min(MAX_SHIFT, v)); }

    private static final class Theme {
        int color, minute, accent;
        String weight;
    }

    private static Theme theme(String key) {
        Theme t = new Theme();
        t.color = Color.WHITE;
        switch (key) {
            case "spor": t.minute = 0xFFFF6A00; t.accent = 0xFFFF6A00; t.weight = "bold"; break;
            case "gunbatimi": t.minute = Color.WHITE; t.accent = 0xFFFFE0C8; t.weight = "semi"; break;
            case "minimal": t.minute = 0xFF00E68C; t.accent = 0xFF9AA0A6; t.weight = "condensed"; break;
            case "foto": t.minute = Color.WHITE; t.accent = Color.WHITE; t.weight = "bold"; break;
            default: t.minute = 0xFFD4AF37; t.accent = 0xFFD4AF37; t.weight = "light"; break;   // gece
        }
        return t;
    }

    static final class Result {
        byte[] bin;
        Bitmap preview;
        /** Group key ("time", "date", "steps"...) → its area on the 240×240 face. */
        Map<String, android.graphics.Rect> boxes;
    }

    private static void box(Map<String, android.graphics.Rect> out, Map<Integer, Block> blocks, String key, int... tags) {
        android.graphics.Rect r = null;
        for (int t : tags) {
            Block b = blocks.get(t);
            if (b == null) continue;
            Bitmap f = b.frames.get(0);
            if (r == null) r = new android.graphics.Rect(b.x, b.y, b.x + f.getWidth(), b.y + f.getHeight());
            else r.union(b.x, b.y, b.x + f.getWidth(), b.y + f.getHeight());
        }
        if (r != null) out.put(key, r);
    }

    private static final class Block {
        final List<Bitmap> frames;
        final int x, y;
        Block(List<Bitmap> f, int[] p) { frames = f; x = p[0]; y = p[1]; }
        Block(Bitmap b, int[] p) { this(one(b), p); }
    }

    private static List<Bitmap> one(Bitmap b) { List<Bitmap> l = new ArrayList<>(); l.add(b); return l; }

    // ---------------- drawing helpers ----------------
    private static Paint fill(int c) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(c);
        p.setStyle(Paint.Style.FILL);
        return p;
    }

    private static Paint stroke(int c, float w) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(c);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    private static Bitmap blank(int w, int h) { return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); }

    private static Typeface font(String weight) {
        switch (weight) {
            case "light": return Typeface.create("sans-serif-light", Typeface.NORMAL);
            case "semi": return Typeface.create("sans-serif-medium", Typeface.NORMAL);
            case "condensed": return Typeface.create("sans-serif-condensed", Typeface.BOLD);
            default: return Typeface.create("sans-serif", Typeface.BOLD);
        }
    }

    /** One frame per char, each glyph centred in a w x h box, shrunk to fit. */
    static List<Bitmap> strip(int w, int h, int color, String weight, String[] chars, Integer size) {
        List<Bitmap> out = new ArrayList<>();
        Typeface tf = font(weight);
        for (String ch : chars) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            p.setTypeface(tf);
            p.setColor(color);
            float sz = size != null ? size : h;
            p.setTextSize(sz);
            Rect r = new Rect();
            p.getTextBounds(ch, 0, ch.length(), r);
            if (r.width() > w || r.height() > h) {
                float k = Math.min((float) w / Math.max(1, r.width()), (float) h / Math.max(1, r.height())) * 0.95f;
                p.setTextSize(sz * k);
                p.getTextBounds(ch, 0, ch.length(), r);
            }
            Bitmap b = blank(w, h);
            new Canvas(b).drawText(ch, (w - r.width()) / 2f - r.left, (h - r.height()) / 2f - r.top, p);
            out.add(b);
        }
        return out;
    }

    static List<Bitmap> digits(int w, int h, int color, String weight) {
        String[] c = new String[STRIP.length()];
        for (int i = 0; i < c.length; i++) c[i] = String.valueOf(STRIP.charAt(i));
        return strip(w, h, color, weight, c, null);
    }

    static List<Bitmap> batteryFrames(int col) {
        List<Bitmap> out = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            int lvl = Math.min(i, 4);
            Bitmap b = blank(30, 14);
            Canvas c = new Canvas(b);
            c.drawRoundRect(new RectF(1.75f, 1.75f, 25.25f, 12.25f), 2.5f, 2.5f, stroke(col, 1.5f));
            c.drawRect(27, 5, 29, 9, fill(col));
            float wf = new float[]{2, 6, 11, 16, 21}[lvl];
            c.drawRect(3.5f, 3.5f, 3.5f + wf, 10.5f, fill(lvl == 0 ? 0xFFE6463C : col));
            out.add(b);
        }
        return out;
    }

    static List<Bitmap> btFrames(int col) {
        List<Bitmap> out = new ArrayList<>();
        for (int c0 : new int[]{col, 0xFF5A6278}) {
            Bitmap b = blank(13, 16);
            Path p = new Path();
            p.moveTo(3, 4.5f); p.lineTo(10, 11); p.lineTo(6.5f, 14.5f); p.lineTo(6.5f, 1.5f); p.lineTo(10, 5); p.lineTo(3, 11.5f);
            new Canvas(b).drawPath(p, stroke(c0, 1.6f));
            out.add(b);
        }
        return out;
    }

    static Bitmap heartIcon(int col) {
        Bitmap b = blank(12, 12);
        Canvas c = new Canvas(b);
        Paint f = fill(col);
        c.drawOval(new RectF(1, 1.5f, 6.5f, 7), f);
        c.drawOval(new RectF(5.5f, 1.5f, 11, 7), f);
        Path p = new Path();
        p.moveTo(1.3f, 5.2f); p.lineTo(10.7f, 5.2f); p.lineTo(6, 11); p.close();
        c.drawPath(p, f);
        return b;
    }

    static Bitmap stepIcon(int col) {
        Bitmap b = blank(12, 13);
        Canvas c = new Canvas(b);
        Paint f = fill(col);
        c.drawOval(new RectF(1, 1, 5, 7.5f), f); c.drawOval(new RectF(1.5f, 8.3f, 4.5f, 10.8f), f);
        c.drawOval(new RectF(7, 2.5f, 11, 9), f); c.drawOval(new RectF(7.5f, 9.8f, 10.5f, 12), f);
        return b;
    }

    private static void cloud(Canvas c, float dx, float dy, int col) {
        Paint f = fill(col);
        c.drawOval(new RectF(3 + dx, 6 + dy, 10 + dx, 13 + dy), f);
        c.drawOval(new RectF(7 + dx, 3 + dy, 15 + dx, 11 + dy), f);
        c.drawOval(new RectF(11 + dx, 7 + dy, 17 + dx, 13 + dy), f);
        c.drawRect(6 + dx, 9 + dy, 14 + dx, 13 + dy, f);
    }

    private static void sun(Canvas c, int col, float cx, float cy, float r) {
        Paint s = stroke(col, 1.3f);
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(i * 45);
            c.drawLine((float) (cx + (r + 1.5) * Math.cos(a)), (float) (cy + (r + 1.5) * Math.sin(a)),
                    (float) (cx + (r + 3.5) * Math.cos(a)), (float) (cy + (r + 3.5) * Math.sin(a)), s);
        }
        c.drawCircle(cx, cy, r, fill(col));
    }

    private static void drops(Canvas c, int n) {
        Paint s = stroke(0xFF6EBEFF, 1.4f);
        for (int i = 0; i < n; i++) {
            float x = 6 + i * 4;
            c.drawLine(x, 13.5f, x - 1.2f, 16, s);
        }
    }

    /** Frame index = icon code: 1 sunny, 2 partly cloudy, 3 cloudy/fog, 4 showers, 5 thunder, 6 snow, 7 rain. */
    static List<Bitmap> weatherFrames(int col) {
        int cl = 0xFFE1E8F5;
        List<Bitmap> out = new ArrayList<>();
        for (int code = 0; code < 16; code++) {
            Bitmap b = blank(20, 18);
            Canvas c = new Canvas(b);
            switch (code) {
                case 1: sun(c, col, 9, 8, 4); break;
                case 2: sun(c, col, 7, 6, 3.5f); cloud(c, 1, 1, cl); break;
                case 4: sun(c, col, 5, 4, 3); cloud(c, 1, -2, cl); drops(c, 2); break;
                case 5: {
                    cloud(c, 0, -2, cl);
                    Path p = new Path();
                    p.moveTo(10, 10); p.lineTo(6.5f, 14); p.lineTo(9, 14); p.lineTo(7.5f, 17.5f); p.lineTo(12, 12.5f); p.lineTo(9.5f, 12.5f); p.close();
                    c.drawPath(p, fill(col));
                    break;
                }
                case 6:
                    cloud(c, 0, -2, cl);
                    for (int x : new int[]{6, 10, 14}) c.drawCircle(x, 14.5f, 1, fill(cl));
                    break;
                case 7: cloud(c, 0, -2, cl); drops(c, 3); break;
                default: cloud(c, 0, 0, code == 3 ? 0xFFC8D0E1 : cl); break;
            }
            out.add(b);
        }
        return out;
    }

    static Bitmap unitC(int col) {
        Bitmap b = blank(14, 15);
        Canvas c = new Canvas(b);
        c.drawOval(new RectF(1.6f, 2.1f, 3.9f, 4.4f), stroke(col, 1.2f));
        c.drawBitmap(strip(9, 15, col, "semi", new String[]{"C"}, null).get(0), 5, 0, null);
        return b;
    }

    // ---------------- backgrounds ----------------
    private static void colon(Canvas c, Map<String, int[]> L, int col) {
        int[] p = L.get("colon");
        for (int dy : new int[]{-12, 12}) c.drawCircle(p[0], p[1] + dy, 4, fill(col));
    }

    private static void ticks(Canvas c, int col, int minor) {
        float cx = W / 2f;
        for (int i = 0; i < 60; i++) {
            double a = Math.toRadians(i * 6 - 90);
            boolean major = i % 5 == 0;
            float len = major ? 12 : 5, r2 = 118, r1 = r2 - len;
            Paint s = stroke(major ? col : minor, major ? 3 : 1);
            c.drawLine((float) (cx + r1 * Math.cos(a)), (float) (cx + r1 * Math.sin(a)),
                    (float) (cx + r2 * Math.cos(a)), (float) (cx + r2 * Math.sin(a)), s);
        }
    }

    private static Bitmap background(String key, Map<String, int[]> L, Bitmap photo) {
        Bitmap b = blank(W, H);
        Canvas c = new Canvas(b);
        switch (key) {
            case "spor": {
                c.drawColor(0xFF0A0A0C);
                Paint s = stroke(0xFF141418, 2);
                for (int y = 0; y < W; y += 6) c.drawLine(0, y, W, y - W / 3f, s);
                RectF r = new RectF(11.5f, 11.5f, W - 11.5f, H - 11.5f);
                c.drawArc(r, 135, 270, false, stroke(0xFF28282E, 7));
                c.drawArc(r, 135, 165, false, stroke(0xFFFF6A00, 7));
                colon(c, L, 0xFFFF6A00);
                break;
            }
            case "gunbatimi": {
                Paint g = new Paint();
                g.setShader(new LinearGradient(0, 0, 0, H, new int[]{0xFFFF5E62, 0xFF7A28A0, 0xFF140A32},
                        new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, W, H, g);
                c.drawOval(new RectF(150, 18, 196, 64), fill(0xFFFFC896));
                colon(c, L, Color.WHITE);
                break;
            }
            case "minimal":
                c.drawColor(Color.BLACK);
                c.drawOval(new RectF(5, 5, W - 5, H - 5), stroke(0xFF2D2D2D, 2));
                colon(c, L, 0xFF00E68C);
                break;
            case "foto":
                c.drawColor(0xFF0F2027);
                if (photo != null) {
                    int s = Math.min(photo.getWidth(), photo.getHeight());
                    Rect src = new Rect((photo.getWidth() - s) / 2, (photo.getHeight() - s) / 2,
                            (photo.getWidth() - s) / 2 + s, (photo.getHeight() - s) / 2 + s);
                    Paint pp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                    c.drawBitmap(photo, src, new Rect(0, 0, W, H), pp);
                    // gentle darkening in the middle so white digits stay readable
                    Paint shade = new Paint();
                    shade.setShader(new RadialGradient(W / 2f, H / 2f, 130, 0x73000000, 0x26000000, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, W, H, shade);
                }
                colon(c, L, Color.WHITE);
                break;
            default: {   // gece
                c.drawColor(0xFF080E1E);
                Paint g = new Paint();
                g.setShader(new RadialGradient(120, 100, 115, new int[]{0x6E192D5A, 0x3C192D5A, 0x00192D5A},
                        new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, W, H, g);
                ticks(c, 0xFFD4AF37, 0xFF465273);
                colon(c, L, 0xFFD4AF37);
                break;
            }
        }
        // circle mask on black
        Bitmap out = blank(W, H);
        Canvas oc = new Canvas(out);
        oc.drawColor(Color.BLACK);
        Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
        m.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        oc.drawCircle(W / 2f, H / 2f, W / 2f - 0.5f, m);
        return out;
    }

    // ---------------- encoding ----------------
    private static int rgb565(int r, int g, int b) { return ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3); }

    private static void encodeOpaque(Bitmap im, ByteArrayOutputStream out) {
        int[] px = new int[W * H];
        im.getPixels(px, 0, W, 0, 0, W, H);
        for (int c : px) {
            int v = rgb565((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF);
            out.write(v >> 8);
            out.write(v & 0xFF);
        }
    }

    /** alpha 0 -> 0x0000 (transparent); partial alpha blended over bg; near-black lifted. */
    private static void encodeElement(Bitmap f, int[] bg, int x, int y, ByteArrayOutputStream out) {
        int w = f.getWidth(), h = f.getHeight();
        int[] px = new int[w * h];
        f.getPixels(px, 0, w, 0, 0, w, h);
        for (int j = 0; j < h; j++) {
            for (int k = 0; k < w; k++) {
                int c = px[j * w + k];
                int a = c >>> 24, r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
                int v;
                if (a < 8) v = 0;
                else {
                    if (a < 255) {
                        int bc = bg[Math.min(y + j, H - 1) * W + Math.min(x + k, W - 1)];
                        r = (r * a + ((bc >> 16) & 0xFF) * (255 - a)) / 255;
                        g = (g * a + ((bc >> 8) & 0xFF) * (255 - a)) / 255;
                        b = (b * a + (bc & 0xFF) * (255 - a)) / 255;
                    }
                    if (r <= 16 && g <= 8 && b <= 16) { r = 17; g = 9; b = 17; }
                    v = rgb565(r, g, b);
                }
                out.write(v >> 8);
                out.write(v & 0xFF);
            }
        }
    }

    private static void le16(ByteArrayOutputStream o, int v) { o.write(v & 0xFF); o.write((v >> 8) & 0xFF); }
    private static void le32(ByteArrayOutputStream o, long v) { le16(o, (int) (v & 0xFFFF)); le16(o, (int) ((v >> 16) & 0xFFFF)); }

    // ---------------- build ----------------
    /** Builds the face. sample: steps, hr, battery(0..4), wicon(1..7), temp — only for the preview. */
    static Result build(String themeKey, String dateOrder, Set<String> widgets, Map<String, int[]> offsets,
                        Bitmap photo, Calendar now, int[] sample) {
        Map<String, int[]> L = layout();
        if (offsets != null) for (Map.Entry<String, int[]> e : offsets.entrySet()) {
            int dx = clampShift(e.getValue()[0]), dy = clampShift(e.getValue()[1]);
            for (String k : group(e.getKey())) {
                int[] p = L.get(k);
                if (p != null) L.put(k, new int[]{p[0] + dx, p[1] + dy});
            }
        }
        Theme th = theme(themeKey);
        Bitmap bg = background(themeKey, L, photo);
        int[] bgPx = new int[W * H];
        bg.getPixels(bgPx, 0, W, 0, 0, W, H);

        int[] dg = L.get("digit"), sm = L.get("small");
        List<Bitmap> bigH = digits(dg[0], dg[1], th.color, th.weight);
        List<Bitmap> bigM = th.minute == th.color ? bigH : digits(dg[0], dg[1], th.minute, th.weight);
        List<Bitmap> small = digits(sm[0], sm[1], th.accent, "semi");
        int sw = sm[0];
        int[] d0 = L.get("date");
        boolean dm = !"md".equals(dateOrder);
        int[] first = dm ? new int[]{T_DAY1, T_DAY2} : new int[]{T_MON1, T_MON2};
        int[] second = dm ? new int[]{T_MON1, T_MON2} : new int[]{T_DAY1, T_DAY2};

        TreeMap<Integer, Block> blocks = new TreeMap<>();
        blocks.put(T_BG, new Block(bg, new int[]{0, 0}));
        blocks.put(T_H1, new Block(bigH, L.get("h1"))); blocks.put(T_H2, new Block(bigH, L.get("h2")));
        blocks.put(T_M1, new Block(bigM, L.get("m1"))); blocks.put(T_M2, new Block(bigM, L.get("m2")));
        if (!widgets.contains("no_date")) {
            blocks.put(first[0], new Block(small, new int[]{d0[0], d0[1]}));
            blocks.put(first[1], new Block(small, new int[]{d0[0] + sw, d0[1]}));
            blocks.put(T_DATESEP, new Block(small.get(STRIP.indexOf('/')), new int[]{d0[0] + 2 * sw, d0[1]}));
            blocks.put(second[0], new Block(small, new int[]{d0[0] + 3 * sw, d0[1]}));
            blocks.put(second[1], new Block(small, new int[]{d0[0] + 4 * sw, d0[1]}));
        }
        if (!widgets.contains("no_week")) {
            int[] wk = L.get("week");
            String[] names = new String[14];
            for (int i = 0; i < 14; i++) names[i] = WEEK_TR[i % 7];
            blocks.put(T_WEEK, new Block(strip(wk[0], wk[1], th.accent, "semi", names, wk[1] - 4), L.get("week_pos")));
        }

        int icol = th.accent;
        int[] wd = L.get("wdigit");
        List<Bitmap> wdig = null;
        if (widgets.contains("steps") || widgets.contains("hr") || widgets.contains("weather"))
            wdig = digits(wd[0], wd[1], th.color, "semi");
        if (widgets.contains("steps")) {
            int[] s = L.get("steps");
            for (int i = 0; i < T_STEP.length; i++) blocks.put(T_STEP[i], new Block(wdig, new int[]{s[0] + i * wd[0], s[1]}));
            blocks.put(T_STEPICON, new Block(stepIcon(icol), L.get("stepicon")));
        }
        if (widgets.contains("hr")) {
            int[] s = L.get("hr");
            for (int i = 0; i < T_HR.length; i++) blocks.put(T_HR[i], new Block(wdig, new int[]{s[0] + i * wd[0], s[1]}));
            blocks.put(T_HEARTICON, new Block(heartIcon(0xFFE6505A), L.get("hearticon")));
        }
        if (widgets.contains("battery")) blocks.put(T_BATT, new Block(batteryFrames(icol), L.get("battery")));
        if (widgets.contains("bt")) blocks.put(T_BT, new Block(btFrames(icol), L.get("bt")));
        if (widgets.contains("weather")) {
            blocks.put(T_WICON, new Block(weatherFrames(icol), L.get("wicon")));
            blocks.put(T_WTEMP, new Block(wdig, L.get("wtemp")));
            blocks.put(T_WUNIT, new Block(unitC(th.color), L.get("wunit")));
        }

        for (Block b : blocks.values()) {
            Bitmap f = b.frames.get(0);
            if (b.x < 0 || b.y < 0 || b.x + f.getWidth() > W || b.y + f.getHeight() > H)
                throw new IllegalArgumentException("Bir öğe ekranın dışına taştı, biraz geri kaydır.");
        }

        // where each movable element sits (for tapping / dragging it on the preview)
        Map<String, android.graphics.Rect> boxes = new HashMap<>();
        box(boxes, blocks, "time", T_H1, T_H2, T_M1, T_M2);
        box(boxes, blocks, "date", T_DAY1, T_DAY2, T_MON1, T_MON2, T_DATESEP);
        box(boxes, blocks, "week", T_WEEK);
        box(boxes, blocks, "steps", T_STEP[0], T_STEP[1], T_STEP[2], T_STEP[3], T_STEP[4], T_STEPICON);
        box(boxes, blocks, "hr", T_HR[0], T_HR[1], T_HR[2], T_HEARTICON);
        box(boxes, blocks, "weather", T_WICON, T_WTEMP, T_WUNIT);
        box(boxes, blocks, "bt", T_BT);
        box(boxes, blocks, "battery", T_BATT);
        if (boxes.containsKey("weather")) {   // the temperature can have up to 3 digits
            android.graphics.Rect r = boxes.get("weather");
            Block t = blocks.get(T_WTEMP);
            r.union(t.x, t.y, t.x + 3 * t.frames.get(0).getWidth(), t.y + t.frames.get(0).getHeight());
        }

        // preview = background + current values
        Bitmap prev = bg.copy(Bitmap.Config.ARGB_8888, true);
        Canvas pc = new Canvas(prev);
        Calendar n = now != null ? now : Calendar.getInstance();
        String hh = two(n.get(Calendar.HOUR_OF_DAY)), mm = two(n.get(Calendar.MINUTE));
        String dd = two(n.get(Calendar.DAY_OF_MONTH)), mo = two(n.get(Calendar.MONTH) + 1);
        put(pc, blocks, T_H1, D(hh.charAt(0))); put(pc, blocks, T_H2, D(hh.charAt(1)));
        put(pc, blocks, T_M1, D(mm.charAt(0))); put(pc, blocks, T_M2, D(mm.charAt(1)));
        put(pc, blocks, T_DAY1, D(dd.charAt(0))); put(pc, blocks, T_DAY2, D(dd.charAt(1)));
        put(pc, blocks, T_MON1, D(mo.charAt(0))); put(pc, blocks, T_MON2, D(mo.charAt(1)));
        put(pc, blocks, T_DATESEP, 0);
        put(pc, blocks, T_WEEK, 7 + n.get(Calendar.DAY_OF_WEEK) - 1);
        int[] smp = sample != null ? sample : new int[]{6420, 72, 4, 2, 12};
        if (blocks.containsKey(T_STEP[0])) { putNum(pc, blocks, T_STEP, smp[0]); put(pc, blocks, T_STEPICON, 0); }
        if (blocks.containsKey(T_HR[0])) { putNum(pc, blocks, T_HR, smp[1]); put(pc, blocks, T_HEARTICON, 0); }
        if (blocks.containsKey(T_BATT)) put(pc, blocks, T_BATT, Math.max(0, Math.min(4, smp[2])));
        if (blocks.containsKey(T_BT)) put(pc, blocks, T_BT, 0);
        if (blocks.containsKey(T_WICON)) {
            put(pc, blocks, T_WICON, Math.max(1, Math.min(7, smp[3])));
            put(pc, blocks, T_WUNIT, 0);
            Block t = blocks.get(T_WTEMP);
            String s = String.valueOf(smp[4]);
            for (int i = 0; i < s.length(); i++)
                pc.drawBitmap(t.frames.get(D(s.charAt(i))), t.x + i * t.frames.get(0).getWidth(), t.y, null);
        }
        blocks.put(T_PREVIEW, new Block(prev, new int[]{0, 0}));

        // ---- serialise ----
        int count = blocks.size();
        long addr = (count + 1) * 24L + 2;
        ByteArrayOutputStream desc = new ByteArrayOutputStream(), payload = new ByteArrayOutputStream();
        for (Map.Entry<Integer, Block> e : blocks.entrySet()) {
            int t = e.getKey();
            Block b = e.getValue();
            Bitmap f0 = b.frames.get(0);
            int before = payload.size();
            if (t == T_BG || t == T_PREVIEW) encodeOpaque(f0, payload);
            else for (Bitmap f : b.frames) encodeElement(f, bgPx, b.x, b.y, payload);
            le16(desc, t); le16(desc, f0.getWidth()); le32(desc, addr); le16(desc, f0.getHeight());
            le16(desc, b.x); le16(desc, b.y); le16(desc, 0); desc.write(b.frames.size());
            for (int i = 0; i < 7; i++) desc.write(0);
            addr += payload.size() - before;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] d = desc.toByteArray();
        body.write(d, 0, d.length);
        body.write(0); body.write(0);
        byte[] p = payload.toByteArray();
        body.write(p, 0, p.length);
        byte[] bb = body.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(bb);
        ByteArrayOutputStream file = new ByteArrayOutputStream(bb.length + 24);
        file.write(0xFE); file.write(0xFF); file.write(0xFF); file.write(0xFF);
        le32(file, bb.length); le32(file, crc.getValue());
        le16(file, W); le16(file, H);
        for (int v : new int[]{0x00, 0x01, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF}) file.write(v);
        file.write(bb, 0, bb.length);

        Result r = new Result();
        r.bin = file.toByteArray();
        r.preview = prev;
        r.boxes = boxes;
        return r;
    }

    // ---------------- Huawei photo-face backgrounds (rectangular screen; the watch draws the time itself) ----------------
    static final String[] HW_THEME_KEYS = {"gece", "spor", "gunbatimi", "minimal", "foto"};
    static final String[] HW_THEME_NAMES = {"Gece Mavisi", "Karbon Spor", "Gün Batımı", "Minimal (siyah)", "Kendi fotoğrafım"};

    static Bitmap huaweiBackground(String key, Bitmap photo, int w, int h) {
        Bitmap b = blank(w, h);
        Canvas c = new Canvas(b);
        float k = Math.min(w, h) / 240f;
        switch (key) {
            case "spor": {
                c.drawColor(0xFF0A0A0C);
                Paint s = stroke(0xFF16161B, 2 * k);
                for (float y = -w; y < h + w; y += 6 * k) c.drawLine(0, y, w, y - w / 3f, s);
                Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
                band.setShader(new LinearGradient(0, h, w, 0, new int[]{0xFFFF6A00, 0x00FF6A00}, new float[]{0, 0.6f}, Shader.TileMode.CLAMP));
                Path p = new Path();
                p.moveTo(0, h * 0.78f); p.lineTo(w, h * 0.62f); p.lineTo(w, h * 0.66f); p.lineTo(0, h * 0.82f); p.close();
                c.drawPath(p, band);
                break;
            }
            case "gunbatimi": {
                Paint g = new Paint();
                g.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xFFFF5E62, 0xFF7A28A0, 0xFF140A32},
                        new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, g);
                c.drawCircle(w * 0.72f, h * 0.16f, 24 * k, fill(0xFFFFC896));
                break;
            }
            case "minimal":
                c.drawColor(Color.BLACK);
                c.drawRoundRect(new RectF(3 * k, 3 * k, w - 3 * k, h - 3 * k), 28 * k, 28 * k, stroke(0xFF2D2D2D, 2 * k));
                break;
            case "foto":
                c.drawColor(0xFF0F2027);
                if (photo != null) {
                    float sc = Math.max((float) w / photo.getWidth(), (float) h / photo.getHeight());
                    float sw = w / sc, sh = h / sc;
                    Rect src = new Rect((int) ((photo.getWidth() - sw) / 2), (int) ((photo.getHeight() - sh) / 2),
                            (int) ((photo.getWidth() + sw) / 2), (int) ((photo.getHeight() + sh) / 2));
                    c.drawBitmap(photo, src, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
                    Paint shade = new Paint();
                    shade.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.6f, 0x59000000, 0x14000000, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, shade);
                }
                break;
            default: {   // gece
                c.drawColor(0xFF080E1E);
                Paint g = new Paint();
                g.setShader(new RadialGradient(w / 2f, h * 0.42f, Math.max(w, h) * 0.55f, new int[]{0x8C192D5A, 0x3C192D5A, 0x00192D5A},
                        new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, g);
                c.drawRoundRect(new RectF(4 * k, 4 * k, w - 4 * k, h - 4 * k), 30 * k, 30 * k, stroke(0x99D4AF37, 1.5f * k));
                break;
            }
        }
        return b;
    }

    private static String two(int v) { return v < 10 ? "0" + v : String.valueOf(v); }

    private static int D(char c) { return STRIP.indexOf(c); }

    private static void put(Canvas c, Map<Integer, Block> blocks, int t, int idx) {
        Block b = blocks.get(t);
        if (b == null) return;
        c.drawBitmap(b.frames.size() > 1 ? b.frames.get(idx) : b.frames.get(0), b.x, b.y, null);
    }

    /** Right-aligned, no leading zeros (like the watch draws it). */
    private static void putNum(Canvas c, Map<Integer, Block> blocks, int[] types, int value) {
        String s = String.valueOf(value);
        if (s.length() > types.length) s = s.substring(s.length() - types.length);
        int start = types.length - s.length();
        for (int i = 0; i < s.length(); i++) put(c, blocks, types[start + i], D(s.charAt(i)));
    }
}
