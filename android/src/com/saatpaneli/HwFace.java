package com.saatpaneli;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds our own Huawei watch face (the watchface.bin inside a .hwt) for a rectangular screen such as the
 * Watch Fit 2 (336x480, screen code HWHD11). Verified on a Fit 2 (firmware 2.1.0.215). Layout schema "v1",
 * as found in real .hwt files (see docs/huawei-hwt-format.md):
 *
 *  header (16 B, LE): u16 version=1, u16 layoutLen, u32 tableLen = 8 * images, u32 binLen = 8 + body, u32 0
 *  layout: repeated { 1: element, 2: title, 3: title }
 *    element type 0: 2 { 1: image "NNN", 2: x, 3: y }                    static image
 *    element type 6: 8 { 1: x, 2: y, 3: value type, 4: 5, 10: { 1..15: image per value } }   digit / text sprite
 *  table: { u32 offset (from the signature, first image = 8), u32 size } per image
 *  signature: 2E 2E 2E 2E 01 00 00 01, then the images back to back
 *  image: 45 23 88 88, u16 w, u16 h, BGRA pixels (straight alpha); a run is 89 67 45 23 + BGRA + u32 count
 *
 * Images are referred to by their 1-based table position as three digits ("001" = the first one, the preview).
 * Value types used here: 59/60 hour tens/ones, 61/62 minute tens/ones, 70/71 day tens/ones,
 * 52 weekday (slot 2 = Monday ... slot 8 = Sunday), 51 month (slot 2 = January; inferred, not yet seen on the watch).
 */
final class HwFace {
    static final int W = 336, H = 480;
    static final String SCREEN = "HWHD11";

    /** Movable parts of the face. */
    static final String[] GROUP_KEYS = {"hours", "minutes", "date", "month", "line"};
    static final String[] GROUP_NAMES = {"Saat rakamları", "Dakika", "Gün ve tarih", "Ay", "Çizgi"};

    /** Colours for a part; 0 = automatic (follows the theme). */
    static final int[] COLORS = {0, 0xFFFFFFFF, 0xFFB8C0CC, 0xFF3DD6F5, 0xFF4F8CFF, 0xFFA87BFF, 0xFFFF6FA8,
            0xFFFF4D4D, 0xFFFF8A3D, 0xFFFFD54A, 0xFF5BE38A, 0xFF6B7280};

    /** Colours for the plain and gradient backgrounds. */
    static final int[] BG_COLORS = {0xFF000000, 0xFF1E1E22, 0xFF0B1A3A, 0xFF0F3D4A, 0xFF0E3B2E, 0xFF2E1250,
            0xFF4A0E1E, 0xFF7A2E00, 0xFFB03A5B, 0xFF2A6FDB, 0xFF3DD6F5, 0xFFFFC896};

    static final String[] THEME_KEYS = {"gece", "spor", "gunbatimi", "minimal", "renk", "gecis", "foto"};
    static final String[] THEME_NAMES = {"Gece Mavisi", "Karbon Spor", "Gün Batımı", "Minimal (siyah)", "Düz renk",
            "Renk geçişi", "Kendi fotoğrafım"};

    static final String[] FONT_KEYS = {"condensed", "black", "thin", "light", "serif", "mono", "outline"};
    static final String[] FONT_NAMES = {"Dar kalın", "Kalın", "İnce", "Hafif", "Klasik", "Daktilo", "Dış çizgili"};

    static final class Result {
        Huawei.Hwt hwt;              // only from build()
        Bitmap preview;
        Map<String, Rect> boxes;     // where each movable part is, in face pixels
    }

    // ---------------- settings (stored as JSON) ----------------
    static JSONObject defaults() {
        JSONObject o = new JSONObject();
        try {
            o.put("theme", "gece");
            o.put("font", "condensed");
            o.put("bg1", 0xFF0B1A3A);
            o.put("bg2", 0xFF000000);
            o.put("show_date", true);
            o.put("show_line", true);
            o.put("show_month", false);
        } catch (Exception ignored) { }
        return o;
    }

    static int themeAccent(String theme) {
        switch (theme) {
            case "spor": return 0xFFFF6A00;
            case "gunbatimi": return 0xFFFFC896;
            case "minimal": return 0xFFBDBDBD;
            case "foto": return 0xFFFFFFFF;
            default: return 0xFF3DD6F5;
        }
    }

    /** The stored colour of a part (0 = automatic). Older settings kept the minute colour as "accent". */
    static int storedColor(JSONObject cfg, String g) {
        if (cfg.has("c_" + g)) return cfg.optInt("c_" + g, 0);
        return "minutes".equals(g) ? cfg.optInt("accent", 0) : 0;
    }

    static void setColor(JSONObject cfg, String g, int color) {
        try { cfg.put("c_" + g, color); } catch (Exception ignored) { }
    }

    /** The colour a part is drawn in. */
    static int color(JSONObject cfg, String g) {
        int c = storedColor(cfg, g);
        if (c != 0) return c;
        String theme = cfg.optString("theme", "gece");
        switch (g) {
            case "hours": return 0xFFFFFFFF;
            case "minutes": return themeAccent(theme);
            case "line": return color(cfg, "minutes");
            default: return "foto".equals(theme) ? 0xFFF0F0F0 : 0xFFB8C0CC;   // weekday and month names
        }
    }

    // ---------------- sizes ----------------
    /** Range of the size setting of a part: digit height, text height or line length. */
    static int[] sizeRange(String g) {
        switch (g) {
            case "hours": case "minutes": return new int[]{60, 200};
            case "line": return new int[]{30, W};
            default: return new int[]{20, 60};
        }
    }

    static int defaultSize(JSONObject cfg, String g) {
        switch (g) {
            case "hours": case "minutes": return "medium".equals(cfg.optString("size")) ? 120 : 160;   // older settings
            case "line": return W - 80;
            default: return 36;
        }
    }

    static int sizeOf(JSONObject cfg, String g) {
        int[] r = sizeRange(g);
        return Math.max(r[0], Math.min(r[1], cfg.optInt("s_" + g, defaultSize(cfg, g))));
    }

    static void setSize(JSONObject cfg, String g, int v) {
        try { cfg.put("s_" + g, v); } catch (Exception ignored) { }
    }

    static final int LINE_H = 6;

    /** Digit box of hours/minutes, or of the small day digits. */
    static int digitW(int h) { return Math.round(h * 0.75f); }

    static int smallW(int h) { return Math.round(h * 0.72f); }

    static int labelW(int h) { return Math.round(h * 2.5f); }

    static int gap(int h) { return Math.round(h * 0.22f); }

    /** Size of a movable part. */
    static int[] size(JSONObject cfg, String g) {
        int s = sizeOf(cfg, g);
        switch (g) {
            case "hours": case "minutes": return new int[]{2 * digitW(s), s};
            case "date": return new int[]{labelW(s) + gap(s) + 2 * smallW(s), s};
            case "month": return new int[]{labelW(s), s};
            default: return new int[]{s, LINE_H};
        }
    }

    /** Default top-left of a part. */
    static int[] defaultPos(JSONObject cfg, String g) {
        int[] s = size(cfg, g);
        int x = (W - s[0]) / 2;
        switch (g) {
            case "hours": return new int[]{x, Math.max(0, 220 - s[1])};
            case "minutes": return new int[]{x, 262};
            case "date": return new int[]{x, 438};
            case "month": return new int[]{x, 14};
            default: return new int[]{x, 236};
        }
    }

    /** Current top-left of a part, kept inside the screen. */
    static int[] pos(JSONObject cfg, String g) {
        int[] p = defaultPos(cfg, g);
        JSONObject all = cfg.optJSONObject("pos");
        JSONArray a = all != null ? all.optJSONArray(g) : null;
        if (a != null && a.length() == 2) p = new int[]{a.optInt(0), a.optInt(1)};
        return clamp(cfg, g, p[0], p[1]);
    }

    static int[] clamp(JSONObject cfg, String g, int x, int y) {
        int[] s = size(cfg, g);
        return new int[]{Math.max(0, Math.min(W - s[0], x)), Math.max(0, Math.min(H - s[1], y))};
    }

    static void setPos(JSONObject cfg, String g, int x, int y) {
        try {
            JSONObject all = cfg.optJSONObject("pos");
            if (all == null) { all = new JSONObject(); cfg.put("pos", all); }
            int[] p = clamp(cfg, g, x, y);
            all.put(g, new JSONArray(p));
        } catch (Exception ignored) { }
    }

    /** Back to the default place, size and colour. */
    static void resetPart(JSONObject cfg, String g) {
        JSONObject all = cfg.optJSONObject("pos");
        if (all != null) all.remove(g);
        cfg.remove("s_" + g);
        cfg.remove("c_" + g);
        if ("minutes".equals(g)) cfg.remove("accent");
    }

    static boolean shown(JSONObject cfg, String g) {
        if ("date".equals(g)) return cfg.optBoolean("show_date", true);
        if ("line".equals(g)) return cfg.optBoolean("show_line", true);
        if ("month".equals(g)) return cfg.optBoolean("show_month", false);
        return true;
    }

    // ---------------- image encoding ----------------
    private static final byte[] RUN = {(byte) 0x89, 0x67, 0x45, 0x23};

    static byte[] encode(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        ByteArrayOutputStream o = new ByteArrayOutputStream(w * h);
        o.write(0x45); o.write(0x23); o.write(0x88); o.write(0x88);
        le16(o, w); le16(o, h);
        for (int i = 0; i < px.length; ) {
            int c = norm(px[i]), n = 1;
            while (i + n < px.length && norm(px[i + n]) == c) n++;
            // a pixel that looks like the run marker must be written as a run, or it would be misread
            if (n >= 4 || isMarker(c)) {
                o.write(RUN, 0, 4);
                bgra(o, c);
                le32(o, n);
            } else {
                for (int k = 0; k < n; k++) bgra(o, c);
            }
            i += n;
        }
        return o.toByteArray();
    }

    /** Fully transparent pixels all become 00000000, so they pack into runs. */
    private static int norm(int argb) { return (argb >>> 24) == 0 ? 0 : argb; }

    private static boolean isMarker(int argb) {   // B=89 G=67 R=45 A=23
        return argb == ((0x23 << 24) | (0x45 << 16) | (0x67 << 8) | 0x89);
    }

    private static void bgra(ByteArrayOutputStream o, int argb) {
        o.write(argb & 0xFF); o.write((argb >> 8) & 0xFF); o.write((argb >> 16) & 0xFF); o.write(argb >>> 24);
    }

    private static void le16(ByteArrayOutputStream o, int v) { o.write(v & 0xFF); o.write((v >> 8) & 0xFF); }

    private static void le32(ByteArrayOutputStream o, long v) { for (int i = 0; i < 4; i++) o.write((int) (v >> (8 * i)) & 0xFF); }

    // ---------------- protobuf writing ----------------
    private static final class Pb {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();

        Pb num(int f, long v) { varint((long) f << 3); varint(v); return this; }

        Pb str(int f, String s) { return bytes(f, s.getBytes(StandardCharsets.UTF_8)); }

        Pb msg(int f, Pb m) { return bytes(f, m.o.toByteArray()); }

        Pb bytes(int f, byte[] b) { varint(((long) f << 3) | 2); varint(b.length); o.write(b, 0, b.length); return this; }

        private void varint(long v) {
            while ((v & ~0x7FL) != 0) { o.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; }
            o.write((int) v);
        }
    }

    private static String ref(int index) { return String.format(java.util.Locale.US, "%03d", index); }

    // ---------------- drawing ----------------
    /** Typeface of the big digits. */
    static Typeface bigFont(String key) {
        switch (key) {
            case "black": return Typeface.create("sans-serif-black", Typeface.NORMAL);
            case "thin": return Typeface.create("sans-serif-thin", Typeface.NORMAL);
            case "light": return Typeface.create("sans-serif-light", Typeface.NORMAL);
            case "serif": return Typeface.create(Typeface.SERIF, Typeface.BOLD);
            case "mono": return Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            default: return Typeface.create("sans-serif-condensed", Typeface.BOLD);   // condensed, outline
        }
    }

    /** Typeface of the small texts (weekday, day, month): a bit heavier than the digits, so it stays readable. */
    static Typeface smallFont(String key) {
        switch (key) {
            case "black": return Typeface.create("sans-serif-black", Typeface.NORMAL);
            case "thin": case "light": return Typeface.create("sans-serif", Typeface.NORMAL);
            case "serif": return Typeface.create(Typeface.SERIF, Typeface.BOLD);
            case "mono": return Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            default: return Typeface.create("sans-serif-medium", Typeface.NORMAL);
        }
    }

    private static Bitmap digit(char ch, int w, int h, Typeface tf, int color, boolean outline) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(tf);
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        String s = String.valueOf(ch);
        float size = h;
        Rect r = new Rect();
        float room = outline ? 0.88f : 0.92f;
        // largest size at which the glyph fits the box
        do { p.setTextSize(size); p.getTextBounds("0", 0, 1, r); size -= 2; } while ((r.height() > h * room || p.measureText("0") > w * room) && size > 8);
        float x = w / 2f, y = h / 2f + r.height() / 2f;
        if (outline) {
            // a thick stroke, then the glyph itself cut out: only the outer edge is left, without the
            // lines where the font's contours cross inside the glyph
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(4f, h * 0.06f));
            p.setStrokeJoin(Paint.Join.ROUND);
            c.drawText(s, x, y, p);
            p.setStyle(Paint.Style.FILL);
            p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
            c.drawText(s, x, y, p);
        } else {
            c.drawText(s, x, y, p);
        }
        return b;
    }

    private static Bitmap label(String s, int w, int h, Typeface tf, int color) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(tf);
        p.setColor(color);
        p.setTextSize(h * 0.8f);
        while (p.measureText(s) > w && p.getTextSize() > 6) p.setTextSize(p.getTextSize() - 1);
        p.setTextAlign(Paint.Align.LEFT);
        Rect r = new Rect();
        p.getTextBounds("MTWFS", 0, 5, r);
        c.drawText(s, 0, h / 2f + r.height() / 2f, p);
        return b;
    }

    private static Bitmap line(int w, int color) {
        Bitmap b = Bitmap.createBitmap(w, LINE_H, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        new Canvas(b).drawRoundRect(0, 0, w, LINE_H, LINE_H / 2f, LINE_H / 2f, p);
        return b;
    }

    static Bitmap background(JSONObject cfg, Bitmap photo) {
        String theme = cfg.optString("theme", "gece");
        int c1 = cfg.optInt("bg1", 0xFF0B1A3A), c2 = cfg.optInt("bg2", 0xFF000000);
        if ("renk".equals(theme)) {
            Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            b.eraseColor(c1);
            return b;
        }
        if ("gecis".equals(theme)) {   // top to bottom: every row is one colour, so it packs well
            Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Paint p = new Paint();
            p.setDither(false);
            p.setShader(new LinearGradient(0, 0, 0, H, c1, c2, Shader.TileMode.CLAMP));
            new Canvas(b).drawRect(0, 0, W, H, p);
            return b;
        }
        return Face.huaweiBackground(theme, photo, W, H);
    }

    /** All the pictures of one design. */
    private static final class Parts {
        Bitmap bg, line;
        Bitmap[] hourDigits = new Bitmap[10], minuteDigits = new Bitmap[10], dayDigits = new Bitmap[10],
                weekdays = new Bitmap[7], months = new Bitmap[12];
    }

    private static Parts parts(JSONObject cfg, Bitmap photo, String[] days, String[] months) {
        Parts p = new Parts();
        String font = cfg.optString("font", "condensed");
        boolean outline = "outline".equals(font);
        Typeface big = bigFont(font), small = smallFont(font);
        p.bg = background(cfg, photo);
        if (shown(cfg, "line")) p.line = line(sizeOf(cfg, "line"), color(cfg, "line"));
        int hh = sizeOf(cfg, "hours"), mh = sizeOf(cfg, "minutes"), dh = sizeOf(cfg, "date");
        boolean date = shown(cfg, "date");
        int dateColor = storedColor(cfg, "date") != 0 ? color(cfg, "date") : 0xFFFFFFFF;   // auto: white digits, grey name
        for (int i = 0; i < 10; i++) {
            char ch = (char) ('0' + i);
            p.hourDigits[i] = digit(ch, digitW(hh), hh, big, color(cfg, "hours"), outline);
            p.minuteDigits[i] = digit(ch, digitW(mh), mh, big, color(cfg, "minutes"), outline);
            if (date) p.dayDigits[i] = digit(ch, smallW(dh), dh, small, dateColor, false);
        }
        if (date) for (int i = 0; i < 7; i++) p.weekdays[i] = label(days[i], labelW(dh), dh, small, color(cfg, "date"));
        if (shown(cfg, "month")) {
            int nh = sizeOf(cfg, "month");
            for (int i = 0; i < 12; i++) p.months[i] = label(months[i], labelW(nh), nh, small, color(cfg, "month"));
        }
        return p;
    }

    /** The face at 10:08 on Monday the 16th, with the boxes of the movable parts. */
    private static Result draw(JSONObject cfg, Parts p, int month) {
        Bitmap full = p.bg.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(full);
        Map<String, Rect> boxes = new HashMap<>();
        for (String g : GROUP_KEYS) {
            if (!shown(cfg, g)) continue;
            int[] xy = pos(cfg, g), s = size(cfg, g);
            boxes.put(g, new Rect(xy[0], xy[1], xy[0] + s[0], xy[1] + s[1]));
            int h = sizeOf(cfg, g);
            switch (g) {
                case "line": c.drawBitmap(p.line, xy[0], xy[1], null); break;
                case "hours": c.drawBitmap(p.hourDigits[1], xy[0], xy[1], null); c.drawBitmap(p.hourDigits[0], xy[0] + digitW(h), xy[1], null); break;
                case "minutes": c.drawBitmap(p.minuteDigits[0], xy[0], xy[1], null); c.drawBitmap(p.minuteDigits[8], xy[0] + digitW(h), xy[1], null); break;
                case "month": c.drawBitmap(p.months[month], xy[0], xy[1], null); break;
                default: {
                    int dx = xy[0] + labelW(h) + gap(h);
                    c.drawBitmap(p.weekdays[0], xy[0], xy[1], null);
                    c.drawBitmap(p.dayDigits[1], dx, xy[1], null);
                    c.drawBitmap(p.dayDigits[6], dx + smallW(h), xy[1], null);
                }
            }
        }
        Result r = new Result();
        r.preview = full;
        r.boxes = boxes;
        return r;
    }

    private static int thisMonth() { return java.util.Calendar.getInstance().get(java.util.Calendar.MONTH); }

    /** Fast: only the preview and boxes (for the editor). {@code days} = Monday..Sunday, {@code months} = January..December. */
    static Result preview(JSONObject cfg, Bitmap photo, String[] days, String[] months) {
        return draw(cfg, parts(cfg, photo, days, months), thisMonth());
    }

    /** The full face, ready to upload. */
    static Result build(JSONObject cfg, Bitmap photo, String[] days, String[] months, String title) {
        Parts p = parts(cfg, photo, days, months);
        Result r = draw(cfg, p, thisMonth());

        List<byte[]> images = new ArrayList<>();
        images.add(encode(Bitmap.createScaledBitmap(r.preview, W / 2, H / 2, true)));   // 001: preview for the face list
        images.add(encode(p.bg));                                                         // 002: background
        ByteArrayOutputStream layout = new ByteArrayOutputStream();
        addElement(layout, title, new Pb().num(1, 0).msg(2, new Pb().str(1, ref(2)).num(2, 0).num(3, 0)));
        for (String g : GROUP_KEYS) {
            if (!shown(cfg, g)) continue;
            int[] xy = pos(cfg, g);
            int h = sizeOf(cfg, g);
            switch (g) {
                case "line": {
                    images.add(encode(p.line));
                    addElement(layout, title, new Pb().num(1, 0).msg(2, new Pb().str(1, ref(images.size())).num(2, xy[0]).num(3, xy[1])));
                    break;
                }
                case "hours": {
                    int first = addAll(images, p.hourDigits);
                    addDigits(layout, title, xy[0], xy[1], 59, first, 0);
                    addDigits(layout, title, xy[0] + digitW(h), xy[1], 60, first, 0);
                    break;
                }
                case "minutes": {
                    int first = addAll(images, p.minuteDigits);
                    addDigits(layout, title, xy[0], xy[1], 61, first, 0);
                    addDigits(layout, title, xy[0] + digitW(h), xy[1], 62, first, 0);
                    break;
                }
                case "month": {
                    int first = addAll(images, p.months);
                    addDigits(layout, title, xy[0], xy[1], 51, first, 1);   // month: slot 2 = January
                    break;
                }
                default: {
                    int wd = addAll(images, p.weekdays);
                    addDigits(layout, title, xy[0], xy[1], 52, wd, 1);   // weekday: slot 2 = Monday
                    int dd = addAll(images, p.dayDigits);
                    int dx = xy[0] + labelW(h) + gap(h);
                    addDigits(layout, title, dx, xy[1], 70, dd, 0);
                    addDigits(layout, title, dx + smallW(h), xy[1], 71, dd, 0);
                }
            }
        }
        r.hwt = new Huawei.Hwt();
        r.hwt.title = title;
        r.hwt.screen = SCREEN;
        r.hwt.version = "1.0.0";
        r.hwt.author = "Wristfree";
        r.hwt.payload = pack(layout.toByteArray(), images);
        return r;
    }

    /** Adds the pictures; returns the 1-based number of the first. */
    private static int addAll(List<byte[]> images, Bitmap[] b) {
        int first = images.size() + 1;
        for (Bitmap x : b) images.add(encode(x));
        return first;
    }

    private static void addElement(ByteArrayOutputStream layout, String title, Pb element) {
        byte[] b = new Pb().msg(1, element).str(2, title).str(3, title).o.toByteArray();
        layout.write(b, 0, b.length);
    }

    /** Digit/text sprite: slot (firstSlot + value + 1) shows image (firstImage + value). */
    private static void addDigits(ByteArrayOutputStream layout, String title, int x, int y, int valueType, int firstImage, int firstSlot) {
        int count = valueType == 52 ? 7 : valueType == 51 ? 12 : 10;
        Pb slots = new Pb();
        for (int s = 1; s <= 15; s++) {
            int v = s - 1 - firstSlot;
            slots.str(s, v >= 0 && v < count ? ref(firstImage + v) : "");
        }
        addElement(layout, title, new Pb().num(1, 6).msg(8, new Pb().num(1, x).num(2, y).num(3, valueType).num(4, 5).msg(10, slots)));
    }

    static byte[] pack(byte[] layout, List<byte[]> images) {
        if (layout.length > 0xFFFF) throw new IllegalArgumentException("layout too big");
        ByteArrayOutputStream table = new ByteArrayOutputStream(), body = new ByteArrayOutputStream();
        int pos = 8;
        for (byte[] img : images) {
            le32(table, pos);
            le32(table, img.length);
            body.write(img, 0, img.length);
            pos += img.length;
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le16(o, 1);
        le16(o, layout.length);
        le32(o, table.size());
        le32(o, 8 + body.size());
        le32(o, 0);
        o.write(layout, 0, layout.length);
        byte[] t = table.toByteArray();
        o.write(t, 0, t.length);
        byte[] sig = {0x2E, 0x2E, 0x2E, 0x2E, 0x01, 0x00, 0x00, 0x01};
        o.write(sig, 0, sig.length);
        byte[] b = body.toByteArray();
        o.write(b, 0, b.length);
        return o.toByteArray();
    }

    /** A complete .hwt file (zip), e.g. to save and inspect. */
    static byte[] hwtFile(Result r) throws java.io.IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(o)) {
            z.putNextEntry(new java.util.zip.ZipEntry("com.huawei.watchface"));
            z.write(r.hwt.payload);
            z.closeEntry();
            String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<HwTheme>\n  <title>" + r.hwt.title + "</title>\n  <title-cn>"
                    + r.hwt.title + "</title-cn>\n  <author>Wristfree</author>\n  <designer>Wristfree</designer>\n  <screen>" + SCREEN
                    + "</screen>\n  <version>1.0.0</version>\n  <font>Default</font>\n  <font-cn>Default</font-cn>\n  <briefinfo>{}</briefinfo>\n</HwTheme>\n";
            z.putNextEntry(new java.util.zip.ZipEntry("description.xml"));
            z.write(xml.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new java.util.zip.ZipEntry("preview/cover.jpg"));
            r.preview.compress(Bitmap.CompressFormat.JPEG, 90, z);
            z.closeEntry();
        }
        return o.toByteArray();
    }
}
