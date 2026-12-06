package com.saatpaneli;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds our own Huawei watch face (the watchface.bin inside a .hwt) for a rectangular screen such as the
 * Watch Fit 2 (336x480, screen code HWHD11). Layout schema "v1", as found in real .hwt files:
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
 * 52 weekday (slot 2 = Monday ... slot 8 = Sunday).
 */
final class HwFace {
    static final int W = 336, H = 480;
    static final String SCREEN = "HWHD11";

    static final class Result {
        Huawei.Hwt hwt;
        Bitmap preview;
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

    // ---------------- design ----------------
    private static Bitmap digit(char ch, int w, int h, Typeface tf, int color) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(tf);
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        String s = String.valueOf(ch);
        float size = h;
        Rect r = new Rect();
        // largest size at which the glyph fits the box
        do { p.setTextSize(size); p.getTextBounds("0", 0, 1, r); size -= 2; } while ((r.height() > h * 0.92f || p.measureText("0") > w) && size > 8);
        c.drawText(s, w / 2f, h / 2f + r.height() / 2f, p);
        return b;
    }

    private static Bitmap label(String s, int w, int h, Typeface tf, int color) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(tf);
        p.setColor(color);
        p.setTextSize(h * 0.8f);
        p.setTextAlign(Paint.Align.LEFT);
        Rect r = new Rect();
        p.getTextBounds("MTWFS", 0, 5, r);
        c.drawText(s, 0, h / 2f + r.height() / 2f, p);
        return b;
    }

    private static Bitmap background(int top, int bottom, int accent) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, H, top, bottom, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        p.setColor(accent);
        c.drawRoundRect(40, 236, W - 40, 242, 3, 3, p);   // divider between hours and minutes
        return b;
    }

    // positions (top-left of each sprite)
    static final int DW = 120, DH = 160;                     // big digits
    static final int HX = W / 2 - DW, HY = 60, MY = 262;     // hours row, minutes row
    static final int SW = 26, SH = 36;                       // small digits (day)
    static final int LW = 90, LH = 36;                       // weekday label
    static final int DATE_Y = 438;

    /** Builds the face. {@code labels} = weekday names Monday..Sunday. */
    static Result build(String title, int accent, String[] labels) {
        Typeface big = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        Typeface small = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        int white = Color.WHITE, grey = 0xFFB8C0CC;

        List<byte[]> images = new ArrayList<>();
        images.add(null);                                               // 001: preview, filled in last
        Bitmap bg = background(0xFF0B1A2E, 0xFF000000, accent);
        images.add(encode(bg));                                         // 002: background
        int bigWhite = images.size() + 1;
        Bitmap[] bw = new Bitmap[10], ba = new Bitmap[10], sd = new Bitmap[10], wd = new Bitmap[7];
        for (int i = 0; i < 10; i++) { bw[i] = digit((char) ('0' + i), DW, DH, big, white); images.add(encode(bw[i])); }
        int bigAccent = images.size() + 1;
        for (int i = 0; i < 10; i++) { ba[i] = digit((char) ('0' + i), DW, DH, big, accent); images.add(encode(ba[i])); }
        int smallDigits = images.size() + 1;
        for (int i = 0; i < 10; i++) { sd[i] = digit((char) ('0' + i), SW, SH, small, white); images.add(encode(sd[i])); }
        int weekdays = images.size() + 1;
        for (int i = 0; i < 7; i++) { wd[i] = label(labels[i], LW, LH, small, grey); images.add(encode(wd[i])); }

        // layout
        ByteArrayOutputStream layout = new ByteArrayOutputStream();
        addElement(layout, title, new Pb().num(1, 0).msg(2, new Pb().str(1, ref(2)).num(2, 0).num(3, 0)));
        addDigits(layout, title, HX, HY, 59, bigWhite, 0);
        addDigits(layout, title, HX + DW, HY, 60, bigWhite, 0);
        addDigits(layout, title, HX, MY, 61, bigAccent, 0);
        addDigits(layout, title, HX + DW, MY, 62, bigAccent, 0);
        int dateX = (W - (LW + 8 + 2 * SW)) / 2;
        addDigits(layout, title, dateX, DATE_Y, 52, weekdays, 1);       // weekday: slot 2 = Monday
        addDigits(layout, title, dateX + LW + 8, DATE_Y, 70, smallDigits, 0);
        addDigits(layout, title, dateX + LW + 8 + SW, DATE_Y, 71, smallDigits, 0);

        // preview: the face as it would look at 10:08 on a Monday the 16th
        Bitmap full = bg.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(full);
        c.drawBitmap(bw[1], HX, HY, null);
        c.drawBitmap(bw[0], HX + DW, HY, null);
        c.drawBitmap(ba[0], HX, MY, null);
        c.drawBitmap(ba[8], HX + DW, MY, null);
        c.drawBitmap(wd[0], dateX, DATE_Y, null);
        c.drawBitmap(sd[1], dateX + LW + 8, DATE_Y, null);
        c.drawBitmap(sd[6], dateX + LW + 8 + SW, DATE_Y, null);
        images.set(0, encode(Bitmap.createScaledBitmap(full, W / 2, H / 2, true)));

        Result r = new Result();
        r.preview = full;
        r.hwt = new Huawei.Hwt();
        r.hwt.title = title;
        r.hwt.screen = SCREEN;
        r.hwt.version = "1.0.0";
        r.hwt.author = "Wristfree";
        r.hwt.payload = pack(layout.toByteArray(), images);
        return r;
    }

    private static void addElement(ByteArrayOutputStream layout, String title, Pb element) {
        byte[] b = new Pb().msg(1, element).str(2, title).str(3, title).o.toByteArray();
        layout.write(b, 0, b.length);
    }

    /** Digit/text sprite: slot (first + value) shows image (firstImage + value). */
    private static void addDigits(ByteArrayOutputStream layout, String title, int x, int y, int valueType, int firstImage, int firstSlot) {
        int count = valueType == 52 ? 7 : 10;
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
