"""Huawei wearable link protocol (framing, CRC, TLV, crypto wrapper), ported from Gadgetbridge's
description (HuaweiPacket / HuaweiTLV / HuaweiCrypto). Transport-independent."""
import binascii
import os
import struct

MAGIC = 0x5A


def crc16(data: bytes) -> int:
    return binascii.crc_hqx(data, 0)  # CRC-16/XMODEM


# ---------------- TLV ----------------
def varint(n: int) -> bytes:
    out = [n & 0x7F]
    n >>= 7
    while n:
        out.insert(0, (n & 0x7F) | 0x80)
        n >>= 7
    return bytes(out)


def read_varint(b: bytes, i: int):
    v = 0
    while True:
        x = b[i]; i += 1
        v = (v << 7) | (x & 0x7F)
        if not x & 0x80:
            return v, i


class TLV:
    def __init__(self, items=None):
        self.items = list(items or [])  # list of (tag, bytes)

    def put(self, tag, value=None):
        if value is None:
            v = b""
        elif isinstance(value, TLV):
            v = value.serialize()
        elif isinstance(value, bool):
            v = b"\x01" if value else b"\x00"
        elif isinstance(value, (bytes, bytearray)):
            v = bytes(value)
        elif isinstance(value, str):
            v = value.encode("utf-8")
        else:
            raise TypeError("use put_u8/u16/u32 for ints")
        self.items.append((tag, v))
        return self

    def put_u8(self, tag, n): self.items.append((tag, bytes([n & 0xFF]))); return self
    def put_u16(self, tag, n): self.items.append((tag, struct.pack(">H", n & 0xFFFF))); return self
    def put_u32(self, tag, n): self.items.append((tag, struct.pack(">I", n & 0xFFFFFFFF))); return self
    def put_i32(self, tag, n): self.items.append((tag, struct.pack(">i", n))); return self

    def serialize(self) -> bytes:
        return b"".join(bytes([t]) + varint(len(v)) + v for t, v in self.items)

    @classmethod
    def parse(cls, b: bytes):
        t, i, items = cls(), 0, []
        while i < len(b):
            if i == len(b) - 1 and b[i] == 0:
                break  # trailing 0x00 quirk
            tag = b[i]; i += 1
            ln, i = read_varint(b, i)
            items.append((tag, b[i:i + ln])); i += ln
        t.items = items
        return t

    def get(self, tag, default=None):
        for t, v in self.items:
            if t == tag:
                return v
        return default

    def all(self, tag):
        return [v for t, v in self.items if t == tag]

    def has(self, tag):
        return any(t == tag for t, _ in self.items)

    def int(self, tag, default=None):
        v = self.get(tag)
        if v is None or len(v) == 0:
            return default
        return int.from_bytes(v[:4], "big")

    def sub(self, tag):
        v = self.get(tag)
        return TLV.parse(v) if v is not None else None

    def __repr__(self):
        return "TLV(" + ", ".join(f"{t:02X}={v.hex()}" for t, v in self.items) + ")"


# ---------------- framing ----------------
def frame_unsliced(sid, cid, body: bytes) -> bytes:
    f = bytes([MAGIC]) + struct.pack(">H", 3 + len(body)) + bytes([0, sid, cid]) + body
    return f + struct.pack(">H", crc16(f))


def frames(sid, cid, body: bytes, slice_size=0xF4, sliced=True):
    max_body = slice_size - 7
    if not sliced or -(-(len(body) + 2) // max_body) <= 1:
        return [frame_unsliced(sid, cid, body)]
    data = bytes([sid, cid]) + body
    chunks = [data[i:i + max_body] for i in range(0, len(data), max_body)]
    out = []
    for i, ch in enumerate(chunks):
        flag = 1 if i == 0 else (3 if i == len(chunks) - 1 else 2)
        f = bytes([MAGIC]) + struct.pack(">H", 2 + len(ch)) + bytes([flag, i & 0xFF]) + ch
        out.append(f + struct.pack(">H", crc16(f)))
    return out


RAW_BODIES = {(0x0A, 0x05), (0x28, 0x06), (0x2C, 0x05), (0x1C, 0x05)}


class Reassembler:
    """Feed stream bytes; yields (sid, cid, body_bytes)."""

    def __init__(self):
        self.buf = b""
        self.acc = b""

    def feed(self, data: bytes):
        self.buf += data
        out = []
        while True:
            b = self.buf
            if not b:
                break
            if b[0] != MAGIC:
                j = b.find(bytes([MAGIC]))
                self.buf = b[j:] if j > 0 else b""
                self.acc = b""
                continue
            if len(b) < 3:
                break
            L = struct.unpack(">H", b[1:3])[0]
            if len(b) < L + 5:
                break
            frame, self.buf = b[:L + 5], b[L + 5:]
            if crc16(frame[:3 + L]) != struct.unpack(">H", frame[3 + L:5 + L])[0]:
                self.acc = b""
                out.append(("crcerr", frame.hex()))
                continue
            marker = frame[3]
            if marker in (1, 2, 3):
                self.acc += frame[5:3 + L]
                if marker != 3:
                    continue
                payload, self.acc = self.acc, b""
            else:
                payload = frame[4:3 + L]
            out.append((payload[0], payload[1], payload[2:]))
        return out


# ---------------- crypto wrapper ----------------
def encrypt_body(inner: bytes, key: bytes, use_gcm: bool, iv: bytes) -> bytes:
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    from cryptography.hazmat.primitives import padding
    from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
    if use_gcm:
        ct = AESGCM(key).encrypt(iv, inner, None)
    else:
        p = padding.PKCS7(128).padder()
        data = p.update(inner) + p.finalize()
        e = Cipher(algorithms.AES(key), modes.CBC(iv)).encryptor()
        ct = e.update(data) + e.finalize()
    return TLV().put_u8(0x7C, 1).put(0x7D, iv).put(0x7E, ct).serialize()


def decrypt_tlv(t: TLV, key: bytes, use_gcm: bool) -> TLV:
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    from cryptography.hazmat.primitives import padding
    from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
    iv, ct = t.get(0x7D), t.get(0x7E)
    if use_gcm:
        pt = AESGCM(key).decrypt(iv, ct, None)
    else:
        d = Cipher(algorithms.AES(key), modes.CBC(iv)).decryptor()
        data = d.update(ct) + d.finalize()
        u = padding.PKCS7(128).unpadder()
        pt = u.update(data) + u.finalize()
    return TLV.parse(pt)


class IvCounter:
    def __init__(self):
        self.counter = 0

    def next(self, device_support_type):
        if device_support_type == 4:
            return os.urandom(16)
        self.counter = 1 if self.counter == 0xFFFFFFFF else self.counter + 1
        return os.urandom(12) + struct.pack(">I", self.counter)


if __name__ == "__main__":
    # self-test against the spec's worked example
    f = frame_unsliced(1, 1, TLV().put(1).put(2).put(3).put(4).serialize())
    assert f.hex() == "5a000b0001010100020003000400f13b", f.hex()
    assert varint(300) == b"\x82\x2c" and read_varint(b"\x82\x2c", 0)[0] == 300
    r = Reassembler().feed(f[:5] + f[5:])
    assert r == [(1, 1, bytes.fromhex("0100020003000400"))], r
    print("self-test ok")
