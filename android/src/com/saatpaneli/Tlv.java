package com.saatpaneli;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Huawei TLV (tag, varint length, value) + link framing. Port of huawei_proto.py. */
public final class Tlv {
    public static final class Item {
        public final int tag;
        public final byte[] v;
        Item(int tag, byte[] v) { this.tag = tag; this.v = v; }
    }

    public final List<Item> items = new ArrayList<>();

    public Tlv put(int tag) { return put(tag, new byte[0]); }
    public Tlv put(int tag, byte[] v) { items.add(new Item(tag, v)); return this; }
    public Tlv put(int tag, String s) { return put(tag, s.getBytes(StandardCharsets.UTF_8)); }
    public Tlv put(int tag, Tlv t) { return put(tag, t.serialize()); }
    public Tlv u8(int tag, int n) { return put(tag, new byte[]{(byte) n}); }
    public Tlv u16(int tag, int n) { return put(tag, new byte[]{(byte) (n >> 8), (byte) n}); }
    public Tlv u32(int tag, long n) {
        return put(tag, new byte[]{(byte) (n >> 24), (byte) (n >> 16), (byte) (n >> 8), (byte) n});
    }

    public byte[] serialize() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Item it : items) {
            o.write(it.tag);
            byte[] l = varint(it.v.length);
            o.write(l, 0, l.length);
            o.write(it.v, 0, it.v.length);
        }
        return o.toByteArray();
    }

    static byte[] varint(int n) {
        int count = 1;
        for (int x = n >>> 7; x != 0; x >>>= 7) count++;
        byte[] b = new byte[count];
        for (int i = count - 1; i >= 0; i--) {
            b[i] = (byte) ((n & 0x7F) | (i == count - 1 ? 0 : 0x80));
            n >>>= 7;
        }
        return b;
    }

    public static Tlv parse(byte[] b) {
        Tlv t = new Tlv();
        int i = 0;
        try {
            while (i < b.length) {
                if (i == b.length - 1 && b[i] == 0) break; // trailing 0x00 quirk
                int tag = b[i++] & 0xFF;
                int ln = 0;
                while (true) {
                    int x = b[i++] & 0xFF;
                    ln = (ln << 7) | (x & 0x7F);
                    if ((x & 0x80) == 0) break;
                }
                int end = Math.min(b.length, i + ln);
                t.items.add(new Item(tag, Arrays.copyOfRange(b, i, end)));
                i = end;
            }
        } catch (ArrayIndexOutOfBoundsException ignored) {
        }
        return t;
    }

    public byte[] get(int tag) {
        for (Item it : items) if (it.tag == tag) return it.v;
        return null;
    }

    public List<byte[]> all(int tag) {
        List<byte[]> r = new ArrayList<>();
        for (Item it : items) if (it.tag == tag) r.add(it.v);
        return r;
    }

    public boolean has(int tag) { return get(tag) != null; }

    public long num(int tag, long def) {
        byte[] v = get(tag);
        if (v == null || v.length == 0) return def;
        long r = 0;
        for (int i = 0; i < Math.min(4, v.length); i++) r = (r << 8) | (v[i] & 0xFF);
        return r;
    }

    public int i(int tag, int def) { return (int) num(tag, def); }

    public Tlv sub(int tag) {
        byte[] v = get(tag);
        return v == null ? new Tlv() : parse(v);
    }

    public String str(int tag) {
        byte[] v = get(tag);
        return v == null ? "" : new String(v, StandardCharsets.UTF_8).replace("\u0000", "").trim();
    }

    @Override public String toString() {
        StringBuilder sb = new StringBuilder("TLV(");
        for (Item it : items) sb.append(String.format("%02X", it.tag)).append('=').append(Hex.of(it.v)).append(' ');
        return sb.append(')').toString();
    }

    // ---------------- framing ----------------
    static final int MAGIC = 0x5A;

    static int crc16(byte[] d, int off, int len) {
        int crc = 0;
        for (int i = off; i < off + len; i++) {
            crc ^= (d[i] & 0xFF) << 8;
            for (int k = 0; k < 8; k++) crc = ((crc & 0x8000) != 0) ? ((crc << 1) ^ 0x1021) : (crc << 1);
            crc &= 0xFFFF;
        }
        return crc;
    }

    private static byte[] seal(byte[] head) {
        int c = crc16(head, 0, head.length);
        byte[] f = Arrays.copyOf(head, head.length + 2);
        f[head.length] = (byte) (c >> 8);
        f[head.length + 1] = (byte) c;
        return f;
    }

    static byte[] frameUnsliced(int sid, int cid, byte[] body) {
        int n = 3 + body.length;
        byte[] h = new byte[6 + body.length];
        h[0] = (byte) MAGIC; h[1] = (byte) (n >> 8); h[2] = (byte) n;
        h[3] = 0; h[4] = (byte) sid; h[5] = (byte) cid;
        System.arraycopy(body, 0, h, 6, body.length);
        return seal(h);
    }

    static List<byte[]> frames(int sid, int cid, byte[] body, int sliceSize, boolean sliced) {
        List<byte[]> out = new ArrayList<>();
        int maxBody = sliceSize - 7;
        if (!sliced || (body.length + 2 + maxBody - 1) / maxBody <= 1) {
            out.add(frameUnsliced(sid, cid, body));
            return out;
        }
        byte[] data = new byte[body.length + 2];
        data[0] = (byte) sid; data[1] = (byte) cid;
        System.arraycopy(body, 0, data, 2, body.length);
        int count = (data.length + maxBody - 1) / maxBody;
        for (int i = 0; i < count; i++) {
            int a = i * maxBody, b = Math.min(data.length, a + maxBody);
            int flag = i == 0 ? 1 : (i == count - 1 ? 3 : 2);
            int n = 2 + (b - a);
            byte[] h = new byte[5 + (b - a)];
            h[0] = (byte) MAGIC; h[1] = (byte) (n >> 8); h[2] = (byte) n;
            h[3] = (byte) flag; h[4] = (byte) i;
            System.arraycopy(data, a, h, 5, b - a);
            out.add(seal(h));
        }
        return out;
    }

    /** Stream reassembler: feed bytes, get (sid, cid, body) packets. */
    static final class Reassembler {
        private byte[] buf = new byte[0];
        private ByteArrayOutputStream acc = new ByteArrayOutputStream();

        List<Object[]> feed(byte[] data, int len) {
            byte[] nb = Arrays.copyOf(buf, buf.length + len);
            System.arraycopy(data, 0, nb, buf.length, len);
            buf = nb;
            List<Object[]> out = new ArrayList<>();
            while (buf.length > 0) {
                if ((buf[0] & 0xFF) != MAGIC) {
                    int j = -1;
                    for (int k = 1; k < buf.length; k++) if ((buf[k] & 0xFF) == MAGIC) { j = k; break; }
                    buf = j > 0 ? Arrays.copyOfRange(buf, j, buf.length) : new byte[0];
                    acc.reset();
                    continue;
                }
                if (buf.length < 3) break;
                int L = ((buf[1] & 0xFF) << 8) | (buf[2] & 0xFF);
                if (buf.length < L + 5) break;
                byte[] frame = Arrays.copyOf(buf, L + 5);
                buf = Arrays.copyOfRange(buf, L + 5, buf.length);
                int crc = ((frame[3 + L] & 0xFF) << 8) | (frame[4 + L] & 0xFF);
                if (crc16(frame, 0, 3 + L) != crc) { acc.reset(); continue; }
                int marker = frame[3] & 0xFF;
                byte[] payload;
                if (marker == 1 || marker == 2 || marker == 3) {
                    acc.write(frame, 5, L - 2);
                    if (marker != 3) continue;
                    payload = acc.toByteArray();
                    acc.reset();
                } else {
                    payload = Arrays.copyOfRange(frame, 4, 3 + L);
                }
                if (payload.length < 2) continue;
                out.add(new Object[]{payload[0] & 0xFF, payload[1] & 0xFF, Arrays.copyOfRange(payload, 2, payload.length)});
            }
            return out;
        }
    }
}
