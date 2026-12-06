"""Huawei Watch Fit 2 client over Bluetooth Classic RFCOMM (Windows, Python socket).
Link setup + HiChain (ISO) authentication + encrypted commands. Blocking API (call from a worker
thread); a background reader thread routes replies and handles packets the watch sends on its own.
Protocol as implemented by Gadgetbridge (see huawei_proto.py)."""
import datetime
import hashlib
import hmac
import json
import math
import os
import socket
import struct
import sys
import threading
import time

from huawei_proto import TLV, frames, Reassembler, encrypt_body, decrypt_tlv

STATE_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "huawei_state.json")
SERVICE_CHANNEL = 16
OK = 100000  # 0x186A0: "success" in tag 0x7F
GROUP_ID = "7B0BC0CBCE474F6C238D9661C63400B797B166EA7849B3A370FC73A9A236E989"
DIGEST_SECRET = {1: "70FB6C24035FDB552F38898AEEDE3F69", 4: "70FB6C24035FDB552F38898AEEDE3F69",
                 2: "93ACDEF76ACB09857DBFE5261AABCD78"}
DIGEST_SECRET_V3 = "9C2763A9CCE134766DE3FF6118200553"

# panel notification kinds -> (huawei type, source app package)
NOTIFY_KINDS = {
    "genel": (0x7F, "com.huawei.health"), "sms": (0x02, "com.android.mms"),
    "whatsapp": (0x02, "com.whatsapp"), "instagram": (0x02, "com.instagram.android"),
    "telegram": (0x02, "org.telegram.messenger"), "gmail": (0x0F, "com.google.android.gm"),
    "e-posta": (0x0F, "com.android.email"),
}
MEDIA = {1: "playpause", 2: "playpause", 3: "prev", 4: "next", 5: "volup", 6: "voldown"}

# GB's SupportedCommands candidate lists (the reply bitmap is positional against these)
CANDIDATES = {
    0x01: [0x04, 0x07, 0x08, 0x09, 0x0A, 0x0D, 0x0E, 0x10, 0x11, 0x12, 0x13, 0x14, 0x1B, 0x1A, 0x1D, 0x21, 0x22,
           0x23, 0x24, 0x29, 0x2A, 0x2B, 0x32, 0x2E, 0x31, 0x30, 0x35, 0x36, 0x37, 0x2F],
    0x02: [0x01, 0x04, 0x05, 0x06, 0x07, 0x08], 0x03: [0x01, 0x03, 0x04],
    0x07: [0x01, 0x03, 0x05, 0x07, 0x08, 0x09, 0x0A, 0x0E, 0x10, 0x13, 0x16, 0x15, 0x17, 0x18, 0x1B, 0x1C, 0x1D,
           0x1E, 0x21, 0x22, 0x23, 0x24, 0x25, 0x28, 0x29, 0x06, 0x1F],
    0x08: [0x01, 0x02, 0x03], 0x09: [0x01, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F], 0x0B: [0x01, 0x03], 0x0C: [0x01],
    0x0F: [0x01, 0x03, 0x05, 0x06, 0x07, 0x08, 0x0A, 0x0B, 0x0C], 0x17: [0x01, 0x04, 0x06, 0x07, 0x0B, 0x0C, 0x10,
                                                                        0x12, 0x15, 0x17],
    0x19: [0x01, 0x04], 0x20: [0x01, 0x02, 0x03, 0x04, 0x09, 0x0A], 0x25: [0x02, 0x04, 0x0E], 0x27: [0x01, 0x0E],
    0x2D: [0x01],
}
DATA_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "huawei_data.json")


def hm(s):
    """'HH:MM' -> bytes [h, m]"""
    h, m = (int(x) for x in s.split(":"))
    return bytes([h, m])


def day_mask(days):
    """panel weekday numbers (0=Sun..6=Sat) -> Huawei mask (Mon=0x01 .. Sun=0x40)"""
    m = 0
    for d in days:
        m |= 1 << ((int(d) + 6) % 7)
    return m


def parse_step_sample(d):
    i = 0
    b1 = d[i]; i += 1
    b2 = 0
    if b1 & 0x80:
        b2 = d[i]; i += 1
    r = {}
    for bit in (0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40):
        if b1 & bit:
            if bit in (0x20, 0x40):
                r[bit] = d[i]; i += 1
            else:
                r[bit] = int.from_bytes(d[i:i + 2], "big"); i += 2
    for bit in (0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80):
        if b2 & bit:
            r[0x100 | bit] = d[i]; i += 1
    out = {"steps": r.get(0x02), "kcal": r.get(0x04), "dist": r.get(0x08), "hr": r.get(0x40),
           "spo2": r.get(0x101), "rhr": r.get(0x102)}
    return {k: v for k, v in out.items() if v is not None}


class HuaweiError(Exception):
    pass


def H(b: bytes) -> str:
    return b.hex().upper()


def hmac256(key: bytes, data: bytes) -> bytes:
    return hmac.new(key, data, hashlib.sha256).digest()


def hkdf(ikm: bytes, salt: bytes, info: bytes, n=32) -> bytes:
    prk = hmac256(salt, ikm)
    out, t, i = b"", b"", 1
    while len(out) < n:
        t = hmac256(prk, t + info + bytes([i]))
        out += t
        i += 1
    return out[:n]


def gcm_enc(key, nonce, aad, pt):
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    return AESGCM(key).encrypt(nonce, pt, aad)


def gcm_dec(key, nonce, aad, ct):
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    return AESGCM(key).decrypt(nonce, ct, aad)


def s8(n):
    return struct.pack("b", max(-128, min(127, int(round(n)))))


def wmo_to_huawei(code):
    """Open-Meteo WMO weather code -> Huawei weather icon byte."""
    c = int(code)
    table = {0: 0x00, 1: 0x01, 2: 0x01, 3: 0x02, 45: 0x12, 48: 0x12, 51: 0x07, 53: 0x07, 55: 0x08,
             56: 0x13, 57: 0x13, 61: 0x07, 63: 0x08, 65: 0x09, 66: 0x13, 67: 0x13, 71: 0x0E, 73: 0x0F,
             75: 0x10, 77: 0x0D, 80: 0x03, 81: 0x03, 82: 0x0A, 85: 0x0D, 86: 0x0F, 95: 0x04,
             96: 0x05, 99: 0x05}
    return table.get(c, 0x63)


def load_state(mac):
    try:
        allst = json.load(open(STATE_FILE, encoding="utf-8"))
    except (OSError, ValueError):
        allst = {}
    st = allst.get(mac.upper()) or {}
    if "androidId" not in st:
        st["androidId"] = H(os.urandom(16))
    return allst, st


def save_state(mac, st):
    allst, _ = load_state(mac)
    allst[mac.upper()] = st
    tmp = STATE_FILE + ".tmp"
    json.dump(allst, open(tmp, "w", encoding="utf-8"), indent=1)
    os.replace(tmp, STATE_FILE)


class HuaweiWatch:
    def __init__(self, mac, channel=SERVICE_CHANNEL, log=print, on_event=None):
        self.mac, self.channel, self.log = mac.upper(), channel, log
        self.on_event = on_event or (lambda ev: None)
        self.sock = None
        self.alive = False
        self.ready = False          # authenticated
        self.cv = threading.Condition()
        self.waiting = {}           # (sid, cid) -> None (waiting) or TLV
        self.req_lock = threading.Lock()
        self.send_lock = threading.Lock()
        self.slice_size = 0xF4
        self.dst = 0                # deviceSupportType
        self.encrypt_method = 0
        self.auth_version = 1
        self.key = None             # session key after auth
        self.content_len = 127
        self.content_fmt = 2
        self.notif_id = 0
        self.weather_bits = None
        self.info = {}
        self.cmds = set()           # supported (sid, cid)
        self.caps = b""             # expand capability bitmap
        self.rri = []               # recent (time, rri ms) from the HR test
        self.hr_running = False
        _, self.st = load_state(self.mac)

    @property
    def gcm(self):
        return self.dst == 4 or self.encrypt_method == 1

    # ---------- transport ----------
    def open(self):
        s = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
        s.settimeout(20)
        try:
            s.connect((self.mac, self.channel))
        except OSError as e:
            s.close()
            raise HuaweiError(f"saate ulaşılamadı ({e.strerror or e}). Saat açık ve yakında mı?")
        s.settimeout(1.0)
        self.sock, self.alive = s, True
        threading.Thread(target=self._reader, daemon=True, name="huawei-rx").start()

    def close(self):
        self.alive = self.ready = False
        s, self.sock = self.sock, None
        if s:
            try:
                s.close()
            except OSError:
                pass
        with self.cv:
            self.cv.notify_all()

    def _send(self, sid, cid, tlv: TLV, encrypted=True, sliced=True):
        body = tlv.serialize()
        if encrypted:
            iv = os.urandom(16) if self.dst == 4 else os.urandom(12) + b"\0\0\0\1"
            body = encrypt_body(body, self.key, self.gcm, iv)
        with self.send_lock:
            if not self.sock:
                raise HuaweiError("saat bağlı değil")
            for f in frames(sid, cid, body, slice_size=self.slice_size, sliced=sliced):
                self.sock.sendall(f)

    def _reader(self):
        rx = Reassembler()
        try:
            while self.alive:
                try:
                    d = self.sock.recv(4096)
                except socket.timeout:
                    continue
                if not d:
                    break
                for item in rx.feed(d):
                    if item[0] == "crcerr":
                        continue
                    sid, cid, body = item
                    t = TLV.parse(body)
                    if self.key and t.get(0x7C) == b"\x01":
                        try:
                            t = decrypt_tlv(t, self.key, self.gcm)
                        except Exception:
                            self.log(f"çözülemeyen paket {sid:02X}/{cid:02X}")
                            continue
                    with self.cv:
                        if (sid, cid) in self.waiting and self.waiting[(sid, cid)] is None:
                            self.waiting[(sid, cid)] = t
                            self.cv.notify_all()
                            continue
                    if self.ready:
                        try:
                            self._handle_async(sid, cid, t)
                        except Exception as e:
                            self.log(f"saat paketi işlenemedi {sid:02X}/{cid:02X}: {e}")
        except OSError:
            pass
        finally:
            was = self.alive
            self.alive = self.ready = False
            with self.cv:
                self.cv.notify_all()
            if was:
                self.on_event({"type": "hw_status", "state": "disconnected"})

    def ask(self, sid, cid, tlv, encrypted=True, timeout=5.0, sliced=True, check=True):
        with self.req_lock:
            with self.cv:
                self.waiting[(sid, cid)] = None
            try:
                self._send(sid, cid, tlv, encrypted, sliced)
                with self.cv:
                    self.cv.wait_for(lambda: self.waiting[(sid, cid)] is not None or not self.alive, timeout)
                    t = self.waiting[(sid, cid)]
            finally:
                with self.cv:
                    self.waiting.pop((sid, cid), None)
        if t is None:
            raise HuaweiError("saat bağlantısı koptu" if not self.alive else
                              f"saat yanıt vermedi ({sid:02X}/{cid:02X})")
        if check and t.has(0x7F) and t.int(0x7F) != OK:
            raise HuaweiError(f"saat hata kodu döndü {sid:02X}/{cid:02X}: {t.get(0x7F).hex()}")
        return t

    def try_ask(self, *a, **kw):
        try:
            return self.ask(*a, **kw)
        except HuaweiError as e:
            self.log(str(e))
            return None

    # ---------- packets the watch sends by itself ----------
    def _handle_async(self, sid, cid, t):
        if (sid, cid) == (0x01, 0x27):  # battery changed
            lvl = t.int(1) if t.has(1) else ((t.get(2) or b"\0")[0])
            self.info["battery"] = lvl
            self.on_event({"type": "hw_battery", "percent": lvl})
        elif (sid, cid) == (0x01, 0x10):  # phone info request
            if t.int(0x7F) == OK and len(t.items) == 1:
                return
            r = TLV()
            for tag, _ in t.items:
                if tag in (0x00, 0x0F):
                    continue
                if tag in (0x02, 0x04, 0x15):
                    r.put(tag)
                elif tag == 0x08:
                    r.put(tag, b"14")
                elif tag == 0x11:
                    r.put(tag, bytes.fromhex("5F5FA398"))
                else:
                    r.put_u8(tag, 0)
            self._send(0x01, 0x10, r)
        elif (sid, cid) == (0x01, 0x38):  # permission check
            perm = t.get(1) or b"\0\0"
            self._send(0x01, 0x38, TLV().put(1, perm).put_u16(2, 0))
        elif (sid, cid) == (0x0F, 0x04):  # watch asks for weather
            if t.int(0x7F) == 0x186AA:
                self.on_event({"type": "hw_weather_request"})
            else:
                self._send(0x0F, 0x04, TLV().put_u32(1, OK), encrypted=False)
        elif (sid, cid) == (0x0B, 0x01):  # find phone
            self.on_event({"type": "findphone", "state": bool((t.get(1) or b"\0")[0]), "src": "huawei"})
        elif (sid, cid) == (0x25, 0x01):  # music screen opened
            self._send(0x25, 0x01, TLV().put_u32(0x7F, OK))
            self._music_info()
        elif (sid, cid) == (0x19, 0x05):  # HR/RRI test samples
            now = time.time()
            for e in (t.sub(0x82).all(0x83) if t.has(0x82) else []):
                s = TLV.parse(e)
                rri, sqi = s.int(4, 0), s.int(5, 0)
                if sqi and 250 <= rri <= 2500:
                    self.rri.append((now, rri))
            self.rri = [x for x in self.rri if now - x[0] < 8][-12:]
            if self.rri:
                avg = sum(r for _, r in self.rri) / len(self.rri)
                self.on_event({"type": "hw_hr", "bpm": round(60000 / avg)})
        elif (sid, cid) == (0x27, 0x05):  # watchface upload confirm
            self._send(0x27, 0x05, TLV().put(1, t.get(1) or b"").put(2, t.get(2) or b"").put_u32(0x7F, OK))
        elif sid == 0x37 or (sid, cid) in ((0x25, 0x02), (0x19, 0x01), (0x01, 0x2A)):  # acks we don't wait for
            pass
        elif (sid, cid) == (0x01, 0x29):  # camera remote event
            self.on_event({"type": "shutter", "event": (t.get(1) or b"\0")[0]})
        elif (sid, cid) == (0x25, 0x03):  # music button
            self._send(0x25, 0x03, TLV().put_u32(0x7F, OK))
            v = t.get(1)
            if v:
                act = MEDIA.get(v[-1])
                if act:
                    self.on_event({"type": "media", "action": act})
            self._music_info()
        else:
            self.log(f"saattan paket {sid:02X}/{cid:02X}: {t}")

    def _music_info(self):
        self._send(0x25, 0x02, TLV().put(1, "Bilgisayar").put(2, "Müzik").put_u8(3, 3)
                   .put_u8(4, 100).put_u8(5, 50))

    # ---------- link setup ----------
    def link_params(self):
        t = self.ask(0x01, 0x01, TLV().put(1).put(2).put(3).put(4), encrypted=False, sliced=False)
        self.slice_size = t.int(2, 0xF4)
        a5 = t.get(5) or b""
        self.auth_version = a5[1] if len(a5) > 1 else 1
        self.dst = t.int(7, 0)
        self.encrypt_method = t.int(0x0C, 0)
        self.protocol_version = t.int(1, 0)

    def device_status(self):
        t = self.ask(0x01, 0x16, TLV().put(1), encrypted=False)
        return t.int(1, -1)

    def security_negotiation(self):
        auth_mode = 4 if self.dst == 4 else 2
        tl = TLV().put_u8(1, auth_mode).put_u8(2, 1).put(5, self.st["androidId"].encode()) \
            .put_u8(3, 1).put_u8(4, 0)
        if auth_mode == 4:
            tl.put(6).put(7, "PC")
        if self.encrypt_method == 1:
            tl.put_u8(0x0D, 1)
        t = self.ask(0x01, 0x33, tl, encrypted=False, check=False)
        auth_type, pw = -1, -1
        if t.has(1):
            v = t.get(1)[0]
            if v == 1:
                auth_type = 0x186A0
            if v == 4:
                pw = 4
        if t.has(2):
            auth_type = struct.unpack("b", t.get(2)[:1])[0]
            if pw != -1:
                auth_type ^= pw
        if t.has(0x7F):
            auth_type = struct.unpack("b", t.get(0x7F)[:1])[0]
        return auth_type

    def pincode(self):
        from cryptography.hazmat.primitives import padding
        from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
        t = self.ask(0x01, 0x2C, TLV().put(1), encrypted=False)
        enc, iv = t.get(1), t.get(2)
        key = bytes.fromhex(DIGEST_SECRET.get(self.auth_version, DIGEST_SECRET_V3))
        if self.encrypt_method == 1:
            return gcm_dec(key, iv, None, enc)
        d = Cipher(algorithms.AES(key), modes.CBC(iv)).decryptor()
        data = d.update(enc) + d.finalize()
        u = padding.PKCS7(128).unpadder()
        return u.update(data) + u.finalize()

    # ---------- HiChain ISO ----------
    def _hichain_step(self, op, request_id, message, payload, timeout):
        value = {"authForm": 0,
                 "payload": {"version": {"minVersion": "1.0.0", "currentVersion": "2.0.16"}, **payload},
                 "groupAndModuleVersion": "2.0.1",
                 "message": message}
        if op == 1:
            value.update({"requestId": str(request_id), "groupId": GROUP_ID, "groupName": "health_group_name",
                          "groupOp": 2, "groupType": 256, "peerDeviceId": self.st["androidId"],
                          "connDeviceId": self.st["androidId"], "appId": "com.huawei.health", "ownerName": ""})
        elif message in (0x11, 0x12):
            value["isDeviceLevel"] = False
        js = json.dumps(value, separators=(",", ":"))
        tl = TLV().put(1, js).put_u8(2, op).put(3, struct.pack(">Q", request_id))
        t = self.ask(0x01, 0x28, tl, encrypted=False, timeout=timeout)
        typ = t.int(4)
        if typ is None:
            raise HuaweiError(f"HiChain beklenmeyen yanıt: {t}")
        if typ != 0:
            return None
        data = json.loads(t.get(1).decode("utf-8"))
        p = data.get("payload", data) if isinstance(data, dict) else {}
        if "errorCode" in p or "errorCode" in data:
            raise HuaweiError(f"HiChain hata (op {op}, mesaj {message}): {data}")
        return p

    def hichain(self, op, pin=None, timeout=5.0):
        request_id = int(time.time() * 1000)
        self_id = self.st["androidId"].encode()
        rand_self, seed = os.urandom(16), os.urandom(32)
        m = (lambda n: n) if op == 1 else (lambda n: n | 0x10)
        pl = {"isoSalt": H(rand_self), "peerAuthId": H(self_id), "operationCode": op,
              "seed": H(seed), "peerUserType": 0}
        if op == 2:
            pl.update({"pkgName": "com.huawei.devicegroupmanage", "serviceType": GROUP_ID, "keyLength": 32})
        r1 = self._hichain_step(op, request_id, m(1), pl, timeout)
        rand_peer, peer_id = bytes.fromhex(r1["isoSalt"]), bytes.fromhex(r1["peerAuthId"])
        key = hashlib.sha256(H(pin).encode()).digest() if op == 1 else bytes.fromhex(self.st["authkey"])
        psk = hmac256(key, seed)
        if bytes.fromhex(r1["token"]) != hmac256(psk, rand_peer + rand_self + self_id + peer_id):
            raise HuaweiError(f"HiChain adım 1 token doğrulanamadı (op {op})")
        tok = hmac256(psk, rand_self + rand_peer + peer_id + self_id)
        r2 = self._hichain_step(op, request_id, m(2), {"peerAuthId": H(self_id), "token": H(tok)}, timeout)
        if bytes.fromhex(r2["returnCodeMac"]) != hmac256(psk, b"\0\0\0\0"):
            raise HuaweiError(f"HiChain adım 2 doğrulanamadı (op {op})")
        sk = hkdf(psk, rand_self + rand_peer, b"hichain_iso_session_key")
        if op == 1:
            challenge, nonce = os.urandom(16), os.urandom(12)
            enc = gcm_enc(sk, nonce, b"hichain_iso_exchange", challenge)
            r3 = self._hichain_step(op, request_id, 3, {"nonce": H(nonce), "encData": H(enc)}, timeout)
            token = gcm_dec(sk, bytes.fromhex(r3["nonce"]), challenge, bytes.fromhex(r3["encAuthToken"]))
            self.st["authkey"] = H(token)
            save_state(self.mac, self.st)
        nonce = os.urandom(12)
        enc = gcm_enc(sk, nonce, b"hichain_iso_result", b"\0\0\0\0")
        self._hichain_step(op, request_id, 4 if op == 1 else 0x13,
                           {"nonce": H(nonce), "encResult": H(enc), "operationCode": op}, timeout)
        if op == 2:
            self.key = hkdf(sk, rand_self + rand_peer, b"hichain_return_key")

    def connect(self):
        """Open, authenticate and run the basic configuration. Blocking."""
        self.close()
        self.key = None
        self.weather_bits = None
        self.open()
        try:
            self.link_params()
            self.device_status()
            if self.dst not in (1, 2, 3, 4):
                raise HuaweiError(f"desteklenmeyen saat modu (deviceSupportType {self.dst})")
            auth_type = self.security_negotiation()
            if auth_type not in (0x186A0, 5, 6):
                raise HuaweiError(f"saat eşleşmeyi reddetti (authType {auth_type}). "
                                  "Saat başka bir telefona bağlı olabilir.")
            if not self.st.get("authkey"):
                pin = self.pincode()
                self.on_event({"type": "toast", "text": "Huawei: saatin ekranında onay çıkarsa ✓ dokun"})
                self.hichain(1, pin=pin, timeout=30)
            try:
                self.hichain(2)
            except HuaweiError:
                if auth_type == 5:   # watch says "not bonded": the stored key is stale
                    self.st.pop("authkey", None)
                    save_state(self.mac, self.st)
                raise
            self.ready = True
            self._configure()
        except Exception:
            self.close()
            raise

    def _configure(self):
        self.query_capabilities()
        self.info.update(self.product_info())
        self.set_time()
        self.info["battery"] = self.battery()
        self.try_ask(0x01, 0x32, self._time_tlv().put(3, "Europe/Istanbul"), timeout=2)   # time zone id
        self.try_ask(0x01, 0x04, TLV().put(0x81, TLV().put_u8(2, 3).put_u8(3, 2)), timeout=2)  # dd.MM, 24h
        self.try_ask(0x02, 0x04, TLV().put(0x81, TLV().put_u8(2, 1).put_u8(3, 1)), timeout=2)  # notifications on
        if getattr(self, "protocol_version", 0) == 2:
            t = self.try_ask(0x02, 0x02, TLV().put(1), timeout=2)
            if t:
                self._parse_constraints(t)
        if self.supports(0x25, 0x02):
            try:
                self._music_info()
            except HuaweiError:
                pass

    # ---------- capabilities ----------
    def query_capabilities(self):
        inner = TLV()
        for svc, cmds in CANDIDATES.items():
            inner.put_u8(2, svc).put(3, bytes(cmds))
        t = self.try_ask(0x01, 0x03, TLV().put(0x81, inner), timeout=4, check=False)
        self.cmds = set()
        if t and t.has(0x81):
            svc = None
            for tag, v in t.sub(0x81).items:
                if tag == 2 and v:
                    svc = v[0]
                elif tag == 4 and svc in CANDIDATES:
                    self.cmds |= {(svc, c) for c, b in zip(CANDIDATES[svc], v) if b == 1}
        t = self.try_ask(0x01, 0x37, TLV().put(1), timeout=2, check=False) if (0x01, 0x37) in self.cmds else None
        self.caps = (t.get(1) or b"") if t else b""

    def supports(self, sid, cid):
        return (sid, cid) in self.cmds

    def expand(self, n):
        return n < len(self.caps) * 8 and bool(self.caps[n // 8] & (1 << (n % 8)))

    def features(self):
        s = self.supports
        return {
            "raise_wrist": s(1, 0x09), "rotate": s(1, 0x1B), "wear": s(1, 0x1A), "dnd": s(1, 0x0A),
            "language": s(0x0C, 1), "date_format": s(1, 0x04), "reminder": s(7, 0x07), "trusleep": s(7, 0x16),
            "sleep_breath": s(0x2D, 1), "auto_hr": s(7, 0x17), "continuous_hr": s(7, 0x1C),
            "hr_high": s(7, 0x1D), "hr_low": s(7, 0x22), "spo2": s(7, 0x24), "spo2_low": s(7, 0x25),
            "stress": s(0x20, 0x09), "goal": s(7, 0x01), "hr_test": s(0x19, 0x01),
            "find": self.expand(83), "faces": s(0x27, 0x01), "alarms": s(8, 0x03), "music": s(0x25, 0x02),
            "camera": s(1, 0x29), "workouts": s(0x17, 0x01),
        }

    def _parse_constraints(self, t):
        try:
            for item in t.sub(0x81).sub(0x82).sub(0x90).all(0x91):
                c = TLV.parse(item)
                if c.int(0x12) == 1:
                    # format stays 0x02: GB notes the watch rejects 0x03 even when it reports it
                    self.content_len = c.int(0x14, self.content_len)
        except AttributeError:
            pass

    # ---------- commands ----------
    def product_info(self):
        tl = TLV()
        for tag in (0x01, 0x02, 0x07, 0x09, 0x0A, 0x11, 0x12, 0x16, 0x1A, 0x1D, 0x1E, 0x1F, 0x20, 0x21, 0x22, 0x23):
            tl.put(tag)
        t = self.ask(0x01, 0x07, tl)
        g = lambda k: (t.get(k) or b"").decode("utf-8", "replace").strip("\0 ")
        return {"software": g(7), "serial": g(9), "model": g(0x0A), "name": g(0x11)}

    @staticmethod
    def _time_tlv(now=None):
        now = time.time() if now is None else now
        off = int(datetime.datetime.fromtimestamp(now).astimezone().utcoffset().total_seconds())
        hh = off // 3600 if off >= 0 else (-off) // 3600 + 128
        mm = int(math.fmod(int(off / 60), 60)) & 0xFF
        return TLV().put_u32(1, int(now)).put(2, bytes([hh, mm]))

    def set_time(self):
        self.ask(0x01, 0x05, self._time_tlv())
        return datetime.datetime.now().strftime("%H:%M:%S")

    def battery(self):
        t = self.ask(0x01, 0x08, TLV().put(1))
        lvl = t.int(1) if t.has(1) else ((t.get(2) or b"\0")[0])
        self.info["battery"] = lvl
        return lvl

    def notify(self, title, text, kind="genel"):
        ntype, app = NOTIFY_KINDS.get(kind, NOTIFY_KINDS["genel"])
        if len(text) > self.content_len:
            text = text[:max(self.content_len - 3, 1)] + "..."
        self.notif_id = 1 if self.notif_id >= 256 else self.notif_id + 1
        fmt = self.content_fmt

        def el(tt, s):
            e = TLV().put_u8(0x0E, tt).put_u8(0x0F, fmt)
            if s:
                e.put(0x10, s)
            return e
        elems = TLV().put(0x8D, el(0x03, title or "Bilgisayar")).put(0x8D, el(0x02, title or "")) \
            .put(0x8D, el(0x01, text))
        tl = TLV().put_u16(1, self.notif_id).put_u8(2, ntype).put_u8(3, 1) \
            .put(0x84, TLV().put(0x8C, elems)).put(0x11, app)
        self.ask(0x02, 0x01, tl)
        return True

    def stop_find_phone(self):
        self._send(0x0B, 0x02, TLV().put_u8(1, 2))

    def weather(self, fc, city):
        """fc = Open-Meteo forecast (current, daily, optional hourly)."""
        if self.weather_bits is None:
            t = self.ask(0x0F, 0x09, TLV().put_u8(1, 3), timeout=3, check=False)
            if t.int(0x7F, OK) not in (OK, 0x186A3):
                raise HuaweiError(f"saat hava durumunu kabul etmedi ({t.get(0x7F).hex()})")
            self.try_ask(0x0F, 0x05, TLV().put_u8(1, 0), timeout=2)  # Celsius
            t = self.try_ask(0x0F, 0x02, TLV().put(1), timeout=2)
            bits = t.int(1, 0xFF) if t else 0xFF
            t = self.try_ask(0x0F, 0x06, TLV().put(1), timeout=2)
            ext = t.int(1, 0) if t else 0
            self.weather_bits = (bits, ext)
        else:
            self.try_ask(0x0F, 0x09, TLV().put_u8(1, 3), timeout=3, check=False)
        bits, ext = self.weather_bits
        cur, daily = fc["current"], fc["daily"]
        icon_ok = bool(ext & 0x04)
        tl = TLV()
        if icon_ok or bits & 0x02:
            inner = TLV()
            if icon_ok:
                inner.put_u8(2, wmo_to_huawei(cur["weather_code"]))
            if bits & 0x02:
                inner.put_u16(3, 0)
            tl.put(0x81, inner)
        if bits & 0x08:
            tl.put(0x85, TLV().put(6, s8(daily["temperature_2m_min"][0])).put(7, s8(daily["temperature_2m_max"][0])))
        if bits & 0x10:
            tl.put(0x08, city)
        if bits & 0x20:
            tl.put(0x09, s8(cur["temperature_2m"]))
        if bits & 0x40:
            tl.put_u8(0x0A, 0)
        now = int(time.time())
        if ext & 0x01:
            tl.put_u32(0x0C, now)
        if ext & 0x02:
            tl.put(0x0E, "Open-Meteo")
        self.ask(0x0F, 0x01, tl, timeout=3)
        # forecast
        hourly = TLV()
        h = fc.get("hourly") or {}
        off = fc.get("utc_offset_seconds", 0)
        tz = datetime.timezone(datetime.timedelta(seconds=off))
        for ts, code, temp in list(zip(h.get("time", []), h.get("weather_code", []), h.get("temperature_2m", [])))[:24]:
            when = int(datetime.datetime.fromisoformat(ts).replace(tzinfo=tz).timestamp())
            e = TLV().put_u32(3, when)
            if icon_ok:
                e.put_u8(4, wmo_to_huawei(code))
            e.put(5, s8(temp))
            hourly.put(0x82, e)
        days = TLV()
        for i in range(min(8, len(daily["time"]))):
            e = TLV().put_u32(0x12, now + 86400 * i)
            if icon_ok:
                e.put_u8(0x13, wmo_to_huawei(daily["weather_code"][i]))
            if bits & 0x08:
                e.put(0x14, s8(daily["temperature_2m_max"][i])).put(0x15, s8(daily["temperature_2m_min"][i]))
            days.put(0x91, e)
        self.try_ask(0x0F, 0x08, TLV().put(0x81, hourly).put(0x90, days), timeout=3)
        return True

    # ---------- settings ----------
    def setp(self, sid, cid, tl, required=True):
        """Send a setting. Replies are 7F=OK; some settings get no reply (fire-and-forget in GB)."""
        if required and not self.supports(sid, cid):
            return False
        try:
            self.ask(sid, cid, tl, timeout=2.5)
        except HuaweiError as e:
            if "yanıt vermedi" not in str(e):
                raise
        return True

    def apply_settings(self, section, d):
        """Apply one settings section (dict from the panel). Returns list of what was sent."""
        b = lambda k: 1 if d.get(k) else 0
        sent = []
        if section == "general":
            if self.setp(1, 0x09, TLV().put_u8(1, b("raise_wrist"))): sent.append("bilek kaldırma")
            if self.setp(1, 0x1B, TLV().put_u8(1, b("rotate"))): sent.append("bilek çevirme")
            if self.setp(1, 0x1A, TLV().put_u8(1, 1 if d.get("wear") == "left" else 0)): sent.append("takıldığı kol")
            if self.setp(1, 0x04, TLV().put(0x81, TLV().put_u8(2, 3).put_u8(3, 2 if d.get("time24", True) else 1))):
                sent.append("saat biçimi")
            if self.setp(0x0C, 1, TLV().put(1, d.get("language") or "tr-TR").put_u8(2, 0)): sent.append("dil")
        elif section == "dnd":
            if self.supports(1, 0x0A):
                self.setp(1, 0x0B, TLV().put(0x81, TLV().put_u8(2, 1)), required=False)
                on = bool(d.get("enabled"))
                tl = TLV().put_u8(2, 1).put_u8(3, 1 if on else 0).put_u8(4, 0) \
                    .put(5, hm(d.get("start", "23:00"))).put(6, hm(d.get("end", "07:00"))) \
                    .put_u8(7, day_mask(d.get("days", range(7))) or 0x7F)
                if self.supports(1, 0x1D):
                    tl.put_u16(8, 0)
                self.setp(1, 0x0C, TLV().put(0x81, tl), required=False)
                sent.append("rahatsız etmeyin")
        elif section == "health":
            if d.get("continuous_hr") and self.supports(7, 0x1C):
                self.setp(7, 0x1C, TLV().put_u8(1, 1)); sent.append("sürekli nabız")
            else:
                if self.supports(7, 0x1C):
                    self.setp(7, 0x1C, TLV().put_u8(1, 0))
                if self.setp(7, 0x17, TLV().put_u8(1, b("auto_hr"))): sent.append("otomatik nabız")
            for cid, key in ((0x1D, "hr_high"), (0x22, "hr_low")):
                v = int(d.get(key) or 0)
                tl = TLV().put_u8(1, 1).put_u8(2, v) if v > 0 else TLV().put_u8(1, 0)
                if self.setp(7, cid, tl): sent.append("nabız uyarısı")
            if self.setp(7, 0x24, TLV().put_u8(1, b("spo2_auto"))): sent.append("SpO2")
            v = int(d.get("spo2_low") or 0)
            if self.setp(7, 0x25, TLV().put_u8(1, 1).put_u8(2, v) if v > 0 else TLV().put_u8(1, 0)):
                sent.append("SpO2 uyarısı")
            if self.setp(7, 0x16, TLV().put_u8(1, b("trusleep"))): sent.append("TruSleep")
            if self.setp(0x2D, 1, TLV().put_u8(1, 2 if d.get("sleep_breath") else 0)): sent.append("uyku solunumu")
            if not d.get("stress") and self.setp(0x20, 0x09, TLV().put_u8(1, 2)): sent.append("stres kapalı")
        elif section == "reminder":
            tl = TLV().put_u8(2, b("enabled")).put_u8(3, int(d.get("interval") or 60)) \
                .put(4, hm(d.get("start", "09:00"))).put(5, hm(d.get("end", "21:00"))) \
                .put_u8(6, day_mask(d.get("days", range(7))) or 0x7F)
            if self.setp(7, 0x07, TLV().put(0x81, tl)): sent.append("hareketsizlik uyarısı")
        elif section == "profile":
            h, w = int(d.get("height") or 175), int(d.get("weight") or 70)
            try:
                y, mo, da = (int(x) for x in (d.get("birthday") or "1995-01-01").split("-"))
            except ValueError:
                y, mo, da = 1995, 1, 1
            today = datetime.date.today()
            age = today.year - y - ((today.month, today.day) < (mo, da))
            tl = TLV().put_u8(1, h).put_u8(2, w).put_u8(3, age).put_i32(4, (y << 16) | (mo << 8) | da) \
                .put_u8(5, 2 if d.get("sex") == "female" else 1).put_u8(6, round(0.42 * h)).put_u8(7, round(0.83 * h))
            self.setp(7, 0x02, tl, required=False); sent.append("profil")
            goal = int(d.get("step_goal") or 8000)
            if self.setp(7, 0x01, TLV().put(0x81, TLV().put(0x82, TLV().put_u8(3, 1).put_u8(4, 0).put_u32(5, goal)))):
                sent.append("adım hedefi")
        else:
            raise HuaweiError("bilinmeyen ayar bölümü")
        return sent

    # ---------- fitness ----------
    def totals(self):
        t = self.ask(0x07, 0x03, TLV().put(1))
        steps = kcal = dist = 0
        if t.has(0x81):
            for e in t.sub(0x81).all(0x83):
                e = TLV.parse(e)
                steps += e.int(5, 0)
                kcal += (e.int(6, 0) or 0) & 0xFFFF
                dist += e.int(7, 0)
        return {"steps": steps, "kcal": kcal, "dist": dist}

    def _history(self, count_cid, data_cid, start, end):
        t = self.ask(0x07, count_cid, TLV().put(0x81).put_u32(3, start).put_u32(4, end), timeout=5)
        n = t.sub(0x81).int(2, 0) if t.has(0x81) else 0
        out, i = [], 0
        while i < n:
            r = self.ask(0x07, data_cid, TLV().put(0x81, TLV().put_u16(2, i)), timeout=5)
            out.append(r.sub(0x81))
            num = out[-1].int(2, i)
            i = (num if num > i else i) + 1
        return out

    def sync_history(self, days=7):
        """Read step samples and sleep since the last sync; merges into huawei_data.json."""
        try:
            data = json.load(open(DATA_FILE, encoding="utf-8"))
        except (OSError, ValueError):
            data = {}
        now = int(time.time())
        start = max(int(data.get("last_sync", 0)) - 3600, now - days * 86400)
        samples = data.get("samples", {})
        for m in self._history(0x0A, 0x0B, start, now):
            base = m.int(3, 0)
            for e in m.all(0x84):
                e = TLV.parse(e)
                ts = base + 60 * (e.int(5, 0) & 0x7F)
                raw = e.get(6)
                if raw:
                    try:
                        samples[str(ts)] = parse_step_sample(raw)
                    except IndexError:
                        pass
        sleep = {tuple(x[:2]): x for x in data.get("sleep", [])}
        for m in self._history(0x0C, 0x0D, start, now):
            for e in m.all(0x83):
                e = TLV.parse(e)
                v = e.get(5) or b""
                if len(v) >= 6:
                    s0 = int.from_bytes(v[:4], "big")
                    dur = int.from_bytes(v[4:6], "big")
                    sleep[(s0, s0 + dur * 60)] = [s0, s0 + dur * 60, e.int(4, 0)]
        cutoff = now - 30 * 86400
        data = {"last_sync": now,
                "samples": {k: v for k, v in samples.items() if int(k) >= cutoff},
                "sleep": sorted(v for v in sleep.values() if v[1] >= cutoff)}
        tmp = DATA_FILE + ".tmp"
        json.dump(data, open(tmp, "w", encoding="utf-8"))
        os.replace(tmp, DATA_FILE)
        return data

    def hr_test(self, start):
        self.rri = []
        self.setp(0x19, 0x01, TLV().put_u8(1, 3 if start else 4), required=False)
        self.hr_running = bool(start)
        return True

    # ---------- device actions ----------
    def find_device(self, start=True):
        tl = TLV().put(1, "hw.unitedevice.finddevice").put(2, "findDevice") \
            .put(0x83, TLV().put(0x84, TLV().put_u32(5, 900100002).put_u8(6, 2 if start else 1)))
        self._send(0x37, 0x01, tl)
        return True

    def watchfaces(self):
        t = self.ask(0x27, 0x02, TLV().put(1).put_u8(6, 3), timeout=4)
        faces = []
        for e in (t.sub(0x81).all(0x82) if t.has(0x81) else []):
            e = TLV.parse(e)
            typ = e.int(5, 0)
            faces.append({"file": (e.get(3) or b"").decode("utf-8", "replace"),
                          "version": (e.get(4) or b"").decode("utf-8", "replace"),
                          "current": bool(typ & 0x01), "factory": bool(typ & 0x02)})
        if faces:
            names = TLV()
            for f in faces:
                names.put(0x83, TLV().put(4, f["file"]))
            r = self.try_ask(0x27, 0x06, TLV().put_u8(1, 1).put(0x82, names), timeout=4, check=False)
            if r and r.has(0x82):
                nm = {}
                for e in r.sub(0x82).all(0x83):
                    e = TLV.parse(e)
                    nm[(e.get(4) or b"").decode("utf-8", "replace")] = (e.get(5) or b"").decode("utf-8", "replace")
                for f in faces:
                    f["name"] = nm.get(f["file"]) or f["file"]
        for f in faces:
            f.setdefault("name", f["file"])
        return faces

    def set_watchface(self, file, version):
        self.ask(0x27, 0x03, TLV().put(1, file).put(2, version).put_u8(3, 1), timeout=4)
        return True

    def alarms(self):
        out = []
        t = self.try_ask(0x08, 0x03, TLV().put(1), timeout=3, check=False)
        for e in (t.sub(0x81).all(0x82) if t and t.has(0x81) else []):
            e = TLV.parse(e)
            hhmm = e.int(5)
            out.append({"index": e.int(3, 0), "enabled": e.int(4, 0) == 1,
                        "time": f"{hhmm >> 8:02d}:{hhmm & 0xFF:02d}" if hhmm is not None else "--:--",
                        "mask": e.int(6, 0), "name": (e.get(7) or b"Alarm").decode("utf-8", "replace")})
        return out

    def factory_reset(self):
        self._send(0x01, 0x0D, TLV().put_u8(1, 1))
        self.st.pop("authkey", None)
        save_state(self.mac, self.st)
        return True


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) < 2:
        sys.exit("Kullanım: python huawei_watch.py <saatin MAC adresi>")
    w = HuaweiWatch(sys.argv[1],
                    on_event=lambda ev: print("olay:", ev))
    try:
        w.connect()
        print("Bilgi:", w.info, "| bildirim sınırı", w.content_len, "fmt", w.content_fmt)
    finally:
        w.close()
