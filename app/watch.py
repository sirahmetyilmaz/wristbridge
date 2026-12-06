"""Haylou Solar LS05(-1) BLE client.

Protocol: github.com/eralpozcan/haylou-ls05 (PROTOCOL.md) + own testing.
Commands go to 0x6001 (write without response), replies come on 0x6002.
"""
import asyncio
import datetime
import struct

from bleak import BleakClient, BleakScanner

NAME = "Haylou Solar"
CMD = "00006001-0000-1000-8000-00805f9b34fb"
RSP = "00006002-0000-1000-8000-00805f9b34fb"
USER_ID = 0x0C1A0D05  # fixed id for this PC; the watch remembers it after first bind

# Codes below come from the official Haylou Fun app (Youcy/UTE controller).
LANGS = {"tr": 16, "en": 2, "de": 5, "fr": 7, "es": 6, "it": 8, "pt": 9, "ru": 14, "ar": 10,
         "nl": 15, "pl": 13, "uk": 88, "fa": 40, "zh": 1, "ja": 4, "ko": 3}
NOTIFY_TYPES = {"genel": 4, "sms": 3, "whatsapp": 7, "instagram": 13, "telegram": 24,
                "facebook": 5, "messenger": 9, "twitter": 6, "gmail": 19, "youtube": 23,
                "snapchat": 17, "linkedin": 12, "skype": 8, "line": 11, "viber": 14, "vk": 16}
BIND_CODES = {1: "bağlı", 2: "saatte onaylandı", 3: "bekleniyor",
              4: "saatte onay bekleniyor (~35 sn)", 5: "saatte iptal edildi"}
MEDIA_EVENTS = {0x07: "playpause", 0x08: "next", 0x09: "prev", 0x0D: "volup", 0x0E: "voldown"}
DATA = "00006101-0000-1000-8000-00805f9b34fb"


def utc_offset_byte():
    off = datetime.datetime.now().astimezone().utcoffset()
    return int(off.total_seconds() // 3600) & 0xFF


class WatchError(Exception):
    pass


def wmo_to_icon(w):
    for codes, ic in (((0, 1), 1), ((2,), 2), ((3, 45, 48), 3), ((80, 81, 82), 4),
                      ((95, 96, 99), 5), ((56, 57, 66, 67, 71, 73, 75, 77, 85, 86), 6)):
        if w in codes:
            return ic
    return 7


def temp_byte(t):
    t = round(t)
    return min(abs(t), 127) | (0x80 if t < 0 else 0)


class HaylouWatch:
    def __init__(self, emit):
        """emit(event: dict) is called for log lines and unsolicited watch events."""
        self.emit = emit
        self.client = None
        self.lock = asyncio.Lock()
        self._conn_lock = asyncio.Lock()
        self._link_ready = False
        self.waiters = []  # list of (prefix, future)
        self.info = {}

    # ---------- connection ----------
    @property
    def connected(self):
        # _link_ready: GATT connect + notify finished (before that writes fail with BleakError)
        return bool(self.client and self._link_ready and self.client.is_connected)

    async def connect(self):
        # one connection attempt at a time (auto-connect loop + "Bağlan" (Connect) button used to race)
        async with self._conn_lock:
            if self.connected:
                return
            last = None
            for attempt in range(2):
                try:
                    await self._connect_once()
                    return
                except WatchError:
                    raise
                except Exception as e:
                    last = e
                    await asyncio.sleep(2)
            raise WatchError(f"Bağlanılamadı: {last}")

    async def _connect_once(self):
        self.emit({"type": "status", "state": "scanning"})
        dev = await BleakScanner.find_device_by_name(NAME, timeout=15.0)
        if not dev:
            self.emit({"type": "status", "state": "disconnected"})
            raise WatchError("Saat bulunamadı. Ekranını aç ve telefonun Bluetooth'unu kapat.")
        self.emit({"type": "status", "state": "connecting"})
        client = BleakClient(dev, timeout=20.0, disconnected_callback=self._on_disconnect)
        self._link_ready = False
        self.client = client
        try:
            await client.connect()
            await client.start_notify(RSP, self._on_notify)
            await asyncio.sleep(0.4)
            self._link_ready = True
            if self.client is not client or not client.is_connected:
                raise ConnectionError("bağlantı kurulurken koptu")
            await self.bind()
        except Exception:
            if self.client is client:
                self.client = None
                self._link_ready = False
            try:
                await client.disconnect()
            except Exception:
                pass
            self.emit({"type": "status", "state": "disconnected"})
            raise
        self.emit({"type": "status", "state": "connected", "address": dev.address})

    async def disconnect(self):
        c, self.client = self.client, None
        self._link_ready = False
        if c:
            try:
                await c.disconnect()
            except Exception:
                pass
        self.emit({"type": "status", "state": "disconnected"})

    def _on_disconnect(self, client):
        if self.client is not None and client is not self.client:
            return  # stale callback from an older connection
        for _, fut in self.waiters:
            if not fut.done():
                fut.set_exception(WatchError("Bağlantı koptu"))
        self.waiters.clear()
        self.client = None
        self._link_ready = False
        self.emit({"type": "status", "state": "disconnected"})

    # ---------- low level ----------
    def _on_notify(self, _char, data):
        data = bytes(data)
        self.emit({"type": "log", "dir": "in", "hex": data.hex()})
        for i, (prefix, fut) in enumerate(self.waiters):
            hit = prefix(data) if callable(prefix) else data.startswith(prefix)
            if hit and not fut.done():
                self.waiters.pop(i)
                fut.set_result(data)
                return
        self._unsolicited(data)

    def _unsolicited(self, d):
        if len(d) >= 2 and d[0] == 0x12 and d[1] == 0x0A:
            # find phone: 12 0A [x]; byte 2 (or 3) = 1 start, 0 stop; bare 12 0A toggles
            state = None
            if len(d) >= 3:
                state = bool(d[3] if len(d) >= 4 else d[2])
            self.emit({"type": "findphone", "state": state})
        elif len(d) >= 2 and d[0] == 0x12 and d[1] in MEDIA_EVENTS:
            self.emit({"type": "media", "action": MEDIA_EVENTS[d[1]]})
        elif len(d) >= 2 and d[0] == 0x0E and d[1] == 0x02:
            self.emit({"type": "shutter"})
        elif len(d) >= 4 and d[0] == 0x16 and d[1] == 0x11:
            if d[3]:
                self.emit({"type": "hr", "bpm": d[3]})
        elif len(d) >= 9 and d[0] == 0x18 and d[1] == 0x03:
            self.emit({"type": "hr", "bpm": d[8], "source": "minute"})
        elif len(d) >= 3 and d[0] == 0x03:
            self.emit({"type": "battery", "percent": d[1]})

    def _expect(self, prefix):
        fut = asyncio.get_running_loop().create_future()
        self.waiters.append((prefix, fut))
        return fut

    def _drop(self, fut):
        self.waiters = [(p, f) for p, f in self.waiters if f is not fut]

    async def send(self, data: bytes):
        if not self.connected:
            raise WatchError("Saat bağlı değil")
        self.emit({"type": "log", "dir": "out", "hex": data.hex()})
        await self.client.write_gatt_char(CMD, data, response=False)

    async def request(self, data: bytes, prefix: bytes | None, timeout=5.0):
        """Send and wait for the first reply starting with prefix (None = fire and forget)."""
        if prefix is None:
            await self.send(data)
            return None
        fut = self._expect(prefix)
        try:
            await self.send(data)
            return await asyncio.wait_for(fut, timeout)
        except asyncio.TimeoutError:
            return None
        finally:
            self._drop(fut)

    # ---------- commands ----------
    async def bind(self):
        fut = self._expect(b"\x20\x04")
        await self.send(bytes([0x20, 0x02]) + struct.pack(">I", USER_ID))
        while True:
            try:
                r = await asyncio.wait_for(fut, 45)
            except asyncio.TimeoutError:
                self._drop(fut)
                raise WatchError("Saat eşleşmeye cevap vermedi")
            code = r[2] if len(r) > 2 else -1
            self.emit({"type": "bind", "code": code, "text": BIND_CODES.get(code, "?")})
            if code in (1, 2):
                return code
            if code == 5:
                raise WatchError("Eşleşme saatte iptal edildi")
            if code not in (3, 4):
                raise WatchError(f"Saat eşleşmeyi reddetti (kod {code}). Başka bir uygulamaya bağlı olabilir.")
            fut = self._expect(b"\x20\x04")

    async def sync_time(self):
        async with self.lock:
            now = datetime.datetime.now()
            pkt = bytes([0x04]) + struct.pack(">H", now.year) + bytes(
                [now.month, now.day, now.hour, now.minute, now.second, utc_offset_byte()])
            r = await self.request(pkt, b"\x04")
            return {"ok": r is not None, "time": now.strftime("%d.%m.%Y %H:%M:%S")}

    async def battery(self):
        async with self.lock:
            r = await self.request(b"\x03", b"\x03")
            if r and len(r) > 1:
                self.info["battery"] = r[1]
            return self.info.get("battery")

    async def firmware(self):
        async with self.lock:
            r = await self.request(b"\x02", b"\x02")
            if r:
                self.info["firmware"] = r[1:].decode("ascii", "replace").strip("\x00")
            return self.info.get("firmware")

    async def set_language(self, code):
        async with self.lock:
            await self.request(bytes([0x25, 0xAB, LANGS[code]]), b"\x25", timeout=2)

    async def notify(self, text, typ=4):
        data = text.encode("utf-16-be")[:254]
        frames = [bytes([0x0F, 0x00, typ, len(data)]) + data[:16]]
        rest, seq = data[16:], 1
        while rest:
            frames.append(bytes([0x0F, seq]) + rest[:18])
            rest, seq = rest[18:], seq + 1
        frames.append(b"\x0f\xfd")
        async with self.lock:
            for f in frames:
                r = await self.request(f, f[:2], timeout=3)
                if r is None:
                    raise WatchError("Saat bildirimi onaylamadı")
        return {"ok": True}

    async def steps(self):
        async with self.lock:
            r = await self.request(b"\x09", b"\x09")
        if not r or len(r) < 18:
            raise WatchError("Adım verisi alınamadı")
        walk = struct.unpack(">H", r[16:18])[0]
        run = struct.unpack(">H", r[11:13])[0]
        return {"walk": walk, "run": run, "total": walk + run}

    async def start_hr(self):
        async with self.lock:
            r = await self.request(b"\x16\x11", b"\x16\x11", timeout=3)
        return {"ok": r is not None}

    async def weather(self, forecast: dict, label: str):
        """forecast: Open-Meteo response with current + 7 daily entries."""
        dl, cur = forecast["daily"], forecast["current"]
        days = [(wmo_to_icon(dl["weather_code"][i]), dl["temperature_2m_max"][i],
                 dl["temperature_2m_min"][i]) for i in range(7)]
        c0 = wmo_to_icon(cur["weather_code"])
        f1 = bytearray([0x11, 1, c0 & 0xFF, c0 >> 8, temp_byte(cur["temperature_2m"]),
                        temp_byte(days[0][1]), temp_byte(days[0][2]), 0, 0, 0, 0] + [0] * 8)
        name = label[:4].encode("utf-16-be")
        f1[11:11 + len(name)] = name
        f2, f3 = bytearray([0x11, 2] + [0] * 16), bytearray([0x11, 3] + [0] * 8)
        for frame, chunk in ((f2, days[1:5]), (f3, days[5:7])):
            for i, (c, h, l) in enumerate(chunk):
                frame[2 + i * 4:6 + i * 4] = bytes([c & 0xFF, c >> 8, temp_byte(h), temp_byte(l)])
        async with self.lock:
            for f in (f1, f2, f3):
                if await self.request(bytes(f), bytes(f[:2]), timeout=3) is None:
                    raise WatchError("Saat hava durumunu onaylamadı")
        return {"ok": True}

    # ---------- settings (byte layouts from the official app) ----------
    async def _ack(self, pkt, timeout=3.0):
        async with self.lock:
            r = await self.request(pkt, pkt[:1], timeout=timeout)
        return {"ok": r is not None}

    async def set_formats(self, hour24: bool, metric: bool):
        """01 <distance 1=km 2=mile> <time 1=24h 2=12h>"""
        return await self._ack(bytes([0x01, 1 if metric else 2, 1 if hour24 else 2]))

    async def set_profile(self, p: dict, lang="tr", metric=True):
        """05 frame: user profile + display/alert switches."""
        hr_high = int(p.get("hr_high") or 0)
        hr_low = int(p.get("hr_low") or 0)
        pkt = (bytes([0x05]) + struct.pack(">HH", int(p["height"]), int(p["weight"]))
               + bytes([max(1, min(255, int(p["screen_on"])))])
               + struct.pack(">I", int(p["step_goal"]))
               + bytes([1 if p.get("raise_wrist") else 0,
                        hr_high if 0 < hr_high < 255 else 255,
                        0, int(p["age"]), 1 if p.get("sex") == "male" else 0,
                        1 if p.get("lost_warning") else 0,
                        LANGS.get(lang, 16), 1 if metric else 2,
                        hr_low if 0 < hr_low < 255 else 0]))
        return await self._ack(pkt)

    async def set_sedentary(self, s: dict):
        """14 en interval 02 05 00 00 sh sm eh em noonDnd"""
        sh, sm = map(int, s["start"].split(":"))
        eh, em = map(int, s["end"].split(":"))
        pkt = bytes([0x14, 1 if s.get("enabled") else 0, int(s["interval"]), 2, 5, 0, 0,
                     sh, sm, eh, em, 1 if s.get("noon_dnd") else 0])
        return await self._ack(pkt)

    async def set_dnd(self, s: dict):
        """15 00 sh sm eh em en"""
        sh, sm = map(int, s["start"].split(":"))
        eh, em = map(int, s["end"].split(":"))
        return await self._ack(bytes([0x15, 0, sh, sm, eh, em, 1 if s.get("enabled") else 0]))

    async def read_switches(self):
        """0C 02 -> byte2 bits: 1 raise-to-wake, 2 sedentary, 3 DND"""
        async with self.lock:
            r = await self.request(b"\x0c\x02", b"\x0c")
        if not r or len(r) < 3:
            raise WatchError("Ayarlar okunamadı")
        b = r[2]
        return {"raise_wrist": bool(b >> 1 & 1), "sedentary": bool(b >> 2 & 1), "dnd": bool(b >> 3 & 1)}

    async def set_hr_auto(self, auto: bool):
        return await self._ack(bytes([0x18, 1 if auto else 2]))

    async def set_alarm(self, slot: int, a: dict):
        """06 repeat hh mm 02 08 06 00 slot  (disabled: 06 60 00 00 00 00 00 00 slot)
        repeat bits: 0 Sun, 1 Mon ... 6 Sat"""
        if not a.get("enabled"):
            pkt = bytes([0x06, 0x60, 0, 0, 0, 0, 0, 0, slot])
        else:
            hh, mm = map(int, a["time"].split(":"))
            rep = 0
            for d in a.get("days", []):
                rep |= 1 << int(d)
            pkt = bytes([0x06, rep, hh, mm, 2, 8, 6, 0, slot])
        return await self._ack(pkt)

    async def alarm_slots(self):
        async with self.lock:
            r = await self.request(b"\x87\x00", b"\x87")
        return r[1] if r and len(r) >= 2 else 3

    async def find_watch(self, start=True):
        pkt = bytes([0x06, 0, 0, 0, 1, 2, 7, 1]) if start else bytes([0x06, 0, 0, 0, 0, 0, 0, 0])
        async with self.lock:
            await self.request(pkt, b"\x06", timeout=2)
        return {"ok": True}

    async def power_off(self):
        async with self.lock:
            await self.send(b"\x17\x11")
        return {"ok": True}

    async def factory_reset(self):
        async with self.lock:
            await self.send(b"\x07\x00")
        return {"ok": True}

    # ---------- watch face upload (protocol from Haylou Fun 4.0.7 UpdateWatchUIEvent) ----------
    async def upload_face(self, data: bytes, progress=None):
        if len(data) > 1024 * 1024:
            raise WatchError("Kadran dosyası 1 MB'tan büyük")
        fut = None

        async def wait_face(t):
            nonlocal fut
            try:
                return await asyncio.wait_for(fut, t)
            except asyncio.TimeoutError:
                return None
            finally:
                self._drop(fut)

        mtu = struct.unpack(">H", bytes(await self.client.read_gatt_char(DATA)))[0] or 128
        chunk = mtu - 3
        packets = []
        for i in range(0, len(data), 4096):
            block = data[i:i + 4096]
            packets += [block[j:j + chunk] for j in range(0, len(block), chunk)]

        def face_reply(d):
            return d[0] in (0x1A, 0x26)

        # Writes are without response (fast), so Windows can occasionally drop a packet; the
        # watch then aborts with x 03 01. In that case restart from scratch, a bit slower.
        PACING = [(10, 0.03), (5, 0.03), (2, 0.02)]  # (every n packets, sleep s)

        async def transfer(every, pause):
            nonlocal fut
            fut = self._expect_fn(face_reply)
            await self.send(b"\x1a\x02")
            r = await wait_face(10)
            if not r or r[1] != 2:
                raise WatchError("Saat kadran yüklemeye hazırlanamadı")
            idx, in_block = 0, 0
            while idx < len(packets):
                p = packets[idx]
                block_end = in_block + len(p) >= 4096 and idx + 1 < len(packets)
                if block_end:  # register before writing, so a fast ack can't be missed
                    fut = self._expect_fn(face_reply)
                await self.client.write_gatt_char(DATA, bytes([0x1B, idx >> 8, idx & 0xFF]) + p, response=False)
                in_block += len(p)
                if idx % every == every - 1:
                    await asyncio.sleep(pause)
                if block_end:
                    r = await wait_face(12)
                    if r and r[1:3] == b"\x03\x04":
                        in_block = 0; idx += 1
                        if progress:
                            progress(idx * 100 // len(packets))
                        continue
                    if r and r[1:3] == b"\x03\x03" and len(r) >= 5:
                        idx = (r[3] << 8) | r[4]; in_block = 0
                        continue
                    raise _Retry(r.hex() if r else "cevap yok")
                idx += 1

        class _Retry(Exception):
            pass

        async with self.lock:
            last = None
            for attempt, (every, pause) in enumerate(PACING):
                if attempt:
                    self.emit({"type": "toast", "level": "error",
                               "text": f"Aktarım kesildi ({last}), baştan deneniyor ({attempt + 1}/{len(PACING)})…"})
                    if progress:
                        progress(0)
                    await asyncio.sleep(3)  # let the watch drop the failed session
                try:
                    await transfer(every, pause)
                    break
                except _Retry as e:
                    last = str(e)
            else:
                raise WatchError(f"Kadran aktarımı {len(PACING)} denemede de kesildi ({last}). "
                                 "Saati bilgisayara yaklaştırıp tekrar dene.")
            await asyncio.sleep(1.0)
            # final verdict only: x 03 00/01/02 (ignore a late block ack x 03 04)
            fut = self._expect_fn(lambda d: d[0] in (0x1A, 0x26) and len(d) >= 3
                                  and d[1] == 3 and d[2] in (0, 1, 2))
            await self.send(b"\x1a\x03\x00")
            r = await wait_face(20)
        if not r:
            raise WatchError("Saat yükleme sonucunu bildirmedi")
        if r[1:3] == b"\x03\x00":
            if progress:
                progress(100)
            return {"ok": True}
        codes = {1: "dosya doğrulaması (checksum) hatalı", 2: "dosya çok büyük"}
        raise WatchError("Saat kadranı reddetti: " + codes.get(r[2], r.hex()))

    def _expect_fn(self, pred):
        fut = asyncio.get_running_loop().create_future()
        self.waiters.append((pred, fut))
        return fut

    async def face_info(self):
        async with self.lock:
            r = await self.request(b"\x1a\x01", b"\x1a\x01")
        if not r or len(r) < 15:
            raise WatchError("Kadran bilgisi alınamadı")
        # 1a01 | id u32 | w u16 | h u16 | 00 | max u32
        return {"raw": r.hex(), "current": r[2:6].hex(),
                "width": struct.unpack(">H", r[6:8])[0], "height": struct.unpack(">H", r[8:10])[0],
                "max_bytes": struct.unpack(">I", r[11:15])[0]}
