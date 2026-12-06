"""wristbridge PC panel, "Saat Paneli" (Haylou + Huawei) - local web app. Run: python app.py  ->  http://127.0.0.1:8765"""
import asyncio
import ctypes
import datetime
import json
import os
import sys
import traceback
import urllib.parse
import urllib.request
import webbrowser
from pathlib import Path

from aiohttp import web, WSMsgType

from watch import HaylouWatch, WatchError, NOTIFY_TYPES
from huawei_watch import HuaweiWatch, HuaweiError, NOTIFY_KINDS as HW_KINDS, DATA_FILE as DATA_PATH

HERE = Path(__file__).resolve().parent
CONFIG_PATH = HERE / "config.json"
HOST, PORT = "127.0.0.1", int(os.environ.get("HAYLOU_PORT", "8765"))

DEFAULT_SETTINGS = {
    "hour24": True, "metric": True, "language": "tr", "hr_auto": True,
    "profile": {"height": 175, "weight": 70, "age": 25, "sex": "male", "step_goal": 8000,
                "screen_on": 5, "raise_wrist": True, "lost_warning": False, "hr_high": 0, "hr_low": 0},
    "sedentary": {"enabled": False, "interval": 60, "start": "09:00", "end": "18:00", "noon_dnd": True},
    "dnd": {"enabled": False, "start": "23:00", "end": "07:00"},
    "alarms": [{"enabled": False, "time": "07:00", "days": [1, 2, 3, 4, 5]} for _ in range(3)],
}

DEFAULT_CONFIG = {
    "city": "Ankara", "lat": 39.925, "lon": 32.837, "label": "Ank",
    "auto_connect": True, "auto_weather": True, "media_keys": True,
    "settings": DEFAULT_SETTINGS,
    "huawei": {"mac": "", "auto_connect": True, "auto_weather": True, "auto_sync": True,
               "settings": {
                   "general": {"raise_wrist": True, "rotate": False, "wear": "left", "time24": True,
                               "language": "tr-TR"},
                   "dnd": {"enabled": False, "start": "23:00", "end": "07:00", "days": [0, 1, 2, 3, 4, 5, 6]},
                   "health": {"auto_hr": True, "continuous_hr": False, "hr_high": 0, "hr_low": 0,
                              "spo2_auto": False, "spo2_low": 0, "trusleep": False, "sleep_breath": False,
                              "stress": False},
                   "reminder": {"enabled": False, "interval": 60, "start": "09:00", "end": "21:00",
                                "days": [1, 2, 3, 4, 5]},
                   "profile": {"height": 175, "weight": 70, "birthday": "1995-01-01", "sex": "male",
                               "step_goal": 8000},
               }},
}


def hw_summary(data, goal=8000):
    """Turn huawei_data.json content into what the panel draws."""
    now = datetime.datetime.now()
    today0 = datetime.datetime(now.year, now.month, now.day).timestamp()
    hourly = [0] * 24
    days = {}
    hr = []
    last_hr = None
    for k, s in (data.get("samples") or {}).items():
        ts = int(k)
        st = s.get("steps") or 0
        dt = datetime.datetime.fromtimestamp(ts)
        days[dt.strftime("%Y-%m-%d")] = days.get(dt.strftime("%Y-%m-%d"), 0) + st
        if ts >= today0:
            hourly[dt.hour] += st
        if s.get("hr") and ts >= now.timestamp() - 86400:
            hr.append([ts, s["hr"]])
    hr.sort()
    if hr:
        last_hr = {"bpm": hr[-1][1], "at": datetime.datetime.fromtimestamp(hr[-1][0]).strftime("%H:%M")}
    week = []
    for i in range(6, -1, -1):
        d = (now - datetime.timedelta(days=i)).strftime("%Y-%m-%d")
        week.append({"date": d, "steps": days.get(d, 0)})
    # last night: sleep blocks that end within the last 18 h, grouped
    night = [x for x in data.get("sleep") or [] if x[1] >= now.timestamp() - 18 * 3600]
    sleep = None
    if night:
        deep = sum(e - s for s, e, t in night if t == 7) // 60
        light = sum(e - s for s, e, t in night if t == 6) // 60
        sleep = {"start": datetime.datetime.fromtimestamp(min(x[0] for x in night)).strftime("%H:%M"),
                 "end": datetime.datetime.fromtimestamp(max(x[1] for x in night)).strftime("%H:%M"),
                 "deep": deep, "light": light, "total": deep + light,
                 "blocks": [[s, e, t] for s, e, t in sorted(night)]}
    synced = data.get("last_sync")
    return {"hourly": hourly, "week": week, "hr": hr[-288:], "last_hr": last_hr, "sleep": sleep,
            "synced": datetime.datetime.fromtimestamp(synced).strftime("%d.%m %H:%M") if synced else None}


def deep_merge(base, over):
    out = json.loads(json.dumps(base))
    for k, v in (over or {}).items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = deep_merge(out[k], v)
        else:
            out[k] = v
    return out


def load_config():
    cfg = deep_merge(DEFAULT_CONFIG, {})
    if CONFIG_PATH.exists():
        try:
            cfg = deep_merge(cfg, json.loads(CONFIG_PATH.read_text("utf-8")))
        except Exception:
            pass
    return cfg


def save_config(cfg):
    CONFIG_PATH.write_text(json.dumps(cfg, ensure_ascii=False, indent=2), "utf-8")


# ---------- Windows media keys ----------
VK = {"playpause": 0xB3, "next": 0xB0, "prev": 0xB1, "volup": 0xAF, "voldown": 0xAE}


def press_media_key(action):
    if sys.platform != "win32" or action not in VK:
        return
    u = ctypes.windll.user32
    u.keybd_event(VK[action], 0, 0, 0)
    u.keybd_event(VK[action], 0, 2, 0)  # KEYEVENTF_KEYUP


def http_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": "haylou-panel/1.0"})
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.load(r)


def fetch_forecast(lat, lon):
    return http_json(
        "https://api.open-meteo.com/v1/forecast?latitude=%s&longitude=%s"
        "&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,"
        "temperature_2m_min&hourly=temperature_2m,weather_code&forecast_hours=24"
        "&timezone=auto&forecast_days=7" % (lat, lon))


def geocode(name):
    q = urllib.parse.urlencode({"name": name, "count": 6, "language": "tr", "format": "json"})
    res = http_json("https://geocoding-api.open-meteo.com/v1/search?" + q).get("results") or []
    return [{"name": r["name"], "admin": r.get("admin1", ""), "country": r.get("country", ""),
             "lat": r["latitude"], "lon": r["longitude"]} for r in res]


class Panel:
    def __init__(self):
        self.cfg = load_config()
        self.sockets = set()
        self.watch = HaylouWatch(self.emit)
        self.state = "disconnected"
        self.last_weather = None
        self.connect_task = None
        self.logs = []
        self.loop = None
        self.hw = HuaweiWatch(self.cfg["huawei"]["mac"], log=self._hw_log, on_event=self._hw_event_threadsafe)
        self.hw_state = "disconnected"
        self.hw_lock = asyncio.Lock()
        self.hw_last_weather = datetime.datetime.min
        self.hw_last_sync = datetime.datetime.min
        self.hw_last_activity = None

    # ---------- Huawei ----------
    def _hw_log(self, text):
        if self.loop:
            self.loop.call_soon_threadsafe(self.emit, {"type": "hwlog", "text": "Huawei: " + text})

    def _hw_event_threadsafe(self, ev):
        if self.loop:
            self.loop.call_soon_threadsafe(self._hw_event, ev)

    def _hw_event(self, ev):
        if ev["type"] == "hw_status":
            self.hw_state = ev["state"]
        if ev["type"] == "hw_weather_request":
            asyncio.ensure_future(self._safe_hw_weather())
            return
        self.emit(ev)

    async def _safe_hw_weather(self):
        try:
            await self.hw_push_weather()
        except Exception as e:
            self.emit({"type": "toast", "level": "error", "text": f"Huawei hava durumu: {e}"})

    async def hw_call(self, fn, *a):
        async with self.hw_lock:
            try:
                return await asyncio.to_thread(fn, *a)
            except HuaweiError as e:
                raise WatchError(f"Huawei: {e}") from None

    def hw_ready_or_fail(self):
        if not self.hw.ready:
            raise WatchError("Huawei saat bağlı değil")

    async def hw_connect(self):
        if self.hw.ready:
            return self.hw.info
        self.emit({"type": "hw_status", "state": "connecting"})
        self.hw_state = "connecting"
        try:
            # re-checked under the lock: a parallel connect may have finished meanwhile
            await self.hw_call(lambda: self.hw.ready or self.hw.connect())
        except Exception:
            self.emit({"type": "hw_status", "state": "disconnected"})
            raise
        self.emit({"type": "hw_status", "state": "connected"})
        self.emit({"type": "hw_info", **self.hw.info, "features": self.hw.features()})
        self.emit({"type": "toast", "text": "Huawei saate bağlandı, saat ayarlandı"})
        if self.cfg["huawei"].get("auto_weather"):
            await self._safe_hw_weather()
        if self.cfg["huawei"].get("auto_sync", True):
            asyncio.ensure_future(self._safe_hw_sync())
        return self.hw.info

    async def hw_activity(self, sync=False):
        self.hw_ready_or_fail()
        tot = await self.hw_call(self.hw.totals)
        if sync:
            data = await self.hw_call(self.hw.sync_history)
            self.hw_last_sync = datetime.datetime.now()
        else:
            data = self.hw_data()
        res = {"totals": tot, "goal": self.cfg["huawei"]["settings"]["profile"].get("step_goal", 8000),
               **hw_summary(data)}
        self.hw_last_activity = res
        self.emit({"type": "hw_activity", **res})
        return res

    @staticmethod
    def hw_data():
        try:
            return json.loads(Path(DATA_PATH).read_text("utf-8"))
        except Exception:
            return {}

    async def _safe_hw_sync(self):
        try:
            await self.hw_activity(sync=True)
        except Exception as e:
            self.emit({"type": "toast", "level": "error", "text": f"Huawei veri eşitleme: {e}"})

    async def hw_push_weather(self):
        self.hw_ready_or_fail()
        fc = await asyncio.to_thread(fetch_forecast, self.cfg["lat"], self.cfg["lon"])
        await self.hw_call(self.hw.weather, fc, self.cfg["city"])
        self.hw_last_weather = datetime.datetime.now()
        self.hw_weather_info = {"sent": self.hw_last_weather.strftime("%H:%M"), "city": self.cfg["city"],
                                "temp": fc["current"]["temperature_2m"]}
        self.emit({"type": "hw_weather", **self.hw_weather_info})
        return True

    async def hw_keeper(self):
        fails, last_batt = 0, datetime.datetime.min
        while True:
            try:
                hc = self.cfg["huawei"]
                if not self.hw.ready:
                    if hc.get("auto_connect") and self.hw_state != "connecting":
                        try:
                            await self.hw_connect()
                            fails, last_batt = 0, datetime.datetime.now()
                        except WatchError:
                            fails += 1
                else:
                    now = datetime.datetime.now()
                    if hc.get("auto_weather") and now - self.hw_last_weather > datetime.timedelta(hours=3):
                        await self._safe_hw_weather()
                    if now - last_batt > datetime.timedelta(minutes=5):
                        b = await self.hw_call(self.hw.battery)
                        self.emit({"type": "hw_battery", "percent": b})
                        last_batt = now
                        if hc.get("auto_sync", True):
                            # totals every 5 min, full history once an hour
                            await self.hw_activity(sync=now - self.hw_last_sync > datetime.timedelta(hours=1))
            except Exception as e:
                self.emit({"type": "toast", "level": "error", "text": str(e)})
            # retry quickly at first, then back off while the watch is away
            await asyncio.sleep(30 if fails < 3 else 120)

    # ---------- events to browser ----------
    def emit(self, ev):
        ev.setdefault("ts", datetime.datetime.now().strftime("%H:%M:%S"))
        if ev["type"] == "status":
            self.state = ev["state"]
        if ev["type"] == "media" and self.cfg.get("media_keys"):
            press_media_key(ev["action"])
        if ev["type"] == "log":
            self.logs = (self.logs + [ev])[-200:]
        for ws in list(self.sockets):
            asyncio.ensure_future(self._safe_send(ws, ev))

    async def _safe_send(self, ws, ev):
        try:
            await ws.send_json(ev)
        except Exception:
            self.sockets.discard(ws)

    # ---------- background ----------
    async def on_connected(self):
        await self.watch.firmware()
        b = await self.watch.battery()
        self.emit({"type": "info", **self.watch.info})
        self.emit({"type": "battery", "percent": b})
        r = await self.watch.sync_time()
        self.emit({"type": "toast", "text": f"Saat ayarlandı: {r['time']}"})
        if self.cfg.get("auto_weather"):
            try:
                await self.push_weather()
            except Exception as e:
                self.emit({"type": "toast", "level": "error", "text": f"Hava durumu: {e}"})

    async def connect(self):
        if self.watch.connected:
            return
        await self.watch.connect()
        await self.on_connected()

    async def keeper(self):
        """Auto-connect + periodic weather/battery."""
        last_weather = datetime.datetime.min
        while True:
            try:
                if not self.watch.connected and self.cfg.get("auto_connect"):
                    try:
                        await self.connect()
                        last_weather = datetime.datetime.now()
                    except WatchError:
                        pass
                elif self.watch.connected:
                    if self.state != "connected":  # resync the UI if a status event was missed
                        self.emit({"type": "status", "state": "connected"})
                    now = datetime.datetime.now()
                    if self.cfg.get("auto_weather") and now - last_weather > datetime.timedelta(hours=3):
                        await self.push_weather()
                        last_weather = now
                    b = await self.watch.battery()
                    self.emit({"type": "battery", "percent": b})
            except Exception as e:
                self.emit({"type": "toast", "level": "error", "text": str(e)})
            await asyncio.sleep(30)

    async def push_weather(self):
        fc = await asyncio.to_thread(fetch_forecast, self.cfg["lat"], self.cfg["lon"])
        await self.watch.weather(fc, self.cfg["label"])
        self.last_weather = {"city": self.cfg["city"], "label": self.cfg["label"],
                             "current": fc["current"], "daily": fc["daily"],
                             "sent": datetime.datetime.now().strftime("%H:%M")}
        self.emit({"type": "weather", **self.last_weather})
        return self.last_weather

    def snapshot(self):
        state = self.state
        if self.watch.connected:
            state = "connected"
        elif state == "connected":
            state = "disconnected"
        return {"state": state, "info": self.watch.info, "config": self.cfg,
                "weather": self.last_weather, "notify_types": list(NOTIFY_TYPES), "logs": self.logs[-80:],
                "hw": {"state": "connected" if self.hw.ready else
                       ("connecting" if self.hw_state == "connecting" else "disconnected"),
                       "info": self.hw.info, "kinds": list(HW_KINDS),
                       "features": self.hw.features() if self.hw.ready else None,
                       "activity": self.hw_last_activity or {**hw_summary(self.hw_data()), "totals": None,
                                                             "goal": self.cfg["huawei"]["settings"]["profile"]
                                                             .get("step_goal", 8000)},
                       "weather": getattr(self, "hw_weather_info", None),
                       "weather_sent": None if self.hw_last_weather == datetime.datetime.min
                       else self.hw_last_weather.strftime("%H:%M")}}


panel = Panel()
routes = web.RouteTableDef()


def api(fn):
    async def handler(request):
        try:
            body = await request.json() if request.can_read_body else {}
            res = await fn(body)
            return web.json_response({"ok": True, "result": res})
        except WatchError as e:
            return web.json_response({"ok": False, "error": str(e)})
        except Exception as e:
            traceback.print_exc()
            return web.json_response({"ok": False, "error": f"{type(e).__name__}: {e}"})
    return handler


@routes.get("/")
async def index(_):
    return web.FileResponse(HERE / "static" / "index.html")


@routes.get("/ws")
async def ws_handler(request):
    ws = web.WebSocketResponse(heartbeat=20)
    await ws.prepare(request)
    panel.sockets.add(ws)
    await ws.send_json({"type": "snapshot", **panel.snapshot()})
    async for msg in ws:
        if msg.type == WSMsgType.ERROR:
            break
    panel.sockets.discard(ws)
    return ws


async def _connect(_):
    panel.cfg["auto_connect"] = True; save_config(panel.cfg)
    await panel.connect()
    if panel.watch.connected:
        panel.emit({"type": "status", "state": "connected"})
    return panel.watch.info

async def _disconnect(_):
    panel.cfg["auto_connect"] = False; save_config(panel.cfg)
    await panel.watch.disconnect(); return True

async def _time(_):
    return await panel.watch.sync_time()

async def _battery(_):
    b = await panel.watch.battery(); panel.emit({"type": "battery", "percent": b}); return b

async def _notify(b):
    text = (b.get("text") or "").strip()
    if not text:
        raise WatchError("Mesaj boş")
    title = (b.get("title") or "").strip()
    return await panel.watch.notify(f"{title}: {text}" if title else text,
                                    NOTIFY_TYPES.get(b.get("kind", "genel"), 4))

async def _steps(_):
    return await panel.watch.steps()

async def _hr(_):
    return await panel.watch.start_hr()

async def _language(b):
    lang = b.get("lang", "tr")
    await panel.watch.set_language(lang)
    panel.cfg["settings"]["language"] = lang
    save_config(panel.cfg)
    return True

async def _weather(_):
    return await panel.push_weather()

async def _geocode(b):
    return await asyncio.to_thread(geocode, b.get("q", ""))

async def _config(b):
    allowed = {"city", "lat", "lon", "label", "auto_connect", "auto_weather", "media_keys"}
    for k, v in b.items():
        if k in allowed:
            panel.cfg[k] = v
    panel.cfg["label"] = (panel.cfg.get("label") or panel.cfg["city"])[:4]
    save_config(panel.cfg)
    return panel.cfg

async def _face_info(_):
    return await panel.watch.face_info()

def _face_args(b):
    import base64
    bg = b.get("image")
    if bg and "," in bg:
        bg = bg.split(",", 1)[1]
    return dict(bg_bytes=base64.b64decode(bg) if bg else None,
                color=b.get("color", "#ffffff"), layout=b.get("layout", "orta"),
                date_order=b.get("date_order", "dm"),
                c1=b.get("c1", "#0f2027"), c2=b.get("c2", "#2c5364"))

def _face_build(b):
    from face import build_face, build_theme, THEMES
    theme = b.get("theme")
    widgets = [w for w in (b.get("widgets") or []) if w in ("battery", "bt", "steps", "hr", "weather")]
    offsets = {k: v for k, v in (b.get("offsets") or {}).items()
               if isinstance(v, (list, tuple)) and len(v) == 2}
    # remember the face settings (without the image) so the panel restores them next time
    panel.cfg["face"] = {k: v for k, v in b.items() if k not in ("image", "confirm")}
    save_config(panel.cfg)
    if theme in THEMES:
        return build_theme(theme, b.get("date_order", "dm"), widgets=widgets, offsets=offsets)
    return build_face(widgets=widgets, offsets=offsets, **_face_args(b))

async def _face_preview(b):
    import base64
    binary, png = await asyncio.to_thread(_face_build, b)
    return {"png": "data:image/png;base64," + base64.b64encode(png).decode(), "size": len(binary)}

async def _face_upload(b):
    if b.get("confirm") != "EVET":
        raise WatchError("Onay eksik")
    binary, _ = await asyncio.to_thread(_face_build, b)
    last = [-1]
    def prog(p):
        if p != last[0]:
            last[0] = p
            panel.emit({"type": "face_progress", "percent": p})
    res = await panel.watch.upload_face(binary, prog)
    panel.emit({"type": "toast", "text": "Kadran yüklendi 🎨"})
    return res

async def _media_test(b):
    press_media_key(b.get("action", "playpause")); return True

async def _settings_apply(b):
    """Apply one settings section to the watch and remember it."""
    s = panel.cfg["settings"]
    section, data = b.get("section"), b.get("data") or {}
    w = panel.watch
    if section == "general":
        for k in ("hour24", "metric", "language"):
            if k in data:
                s[k] = data[k]
        s["profile"].update({k: data[k] for k in ("screen_on", "raise_wrist", "lost_warning") if k in data})
        r1 = await w.set_formats(s["hour24"], s["metric"])
        r2 = await w.set_profile(s["profile"], s["language"], s["metric"])
        res = {"ok": r1["ok"] and r2["ok"]}
    elif section == "profile":
        s["profile"].update(data)
        res = await w.set_profile(s["profile"], s["language"], s["metric"])
    elif section == "hr":
        if "hr_auto" in data:
            s["hr_auto"] = bool(data["hr_auto"])
        s["profile"].update({k: int(data[k] or 0) for k in ("hr_high", "hr_low") if k in data})
        r1 = await w.set_hr_auto(s["hr_auto"])
        r2 = await w.set_profile(s["profile"], s["language"], s["metric"])
        res = {"ok": r1["ok"] and r2["ok"]}
    elif section == "sedentary":
        s["sedentary"].update(data)
        res = await w.set_sedentary(s["sedentary"])
    elif section == "dnd":
        s["dnd"].update(data)
        res = await w.set_dnd(s["dnd"])
    elif section == "alarm":
        slot = int(b.get("slot", 1))
        s["alarms"][slot - 1].update(data)
        res = await w.set_alarm(slot, s["alarms"][slot - 1])
    else:
        raise WatchError("Bilinmeyen ayar bölümü")
    save_config(panel.cfg)
    if not res.get("ok"):
        raise WatchError("Saat ayarı onaylamadı (kaydedildi, tekrar dene)")
    return panel.cfg["settings"]

async def _settings_read(_):
    sw = await panel.watch.read_switches()
    s = panel.cfg["settings"]
    s["profile"]["raise_wrist"] = sw["raise_wrist"]
    s["sedentary"]["enabled"] = sw["sedentary"]
    s["dnd"]["enabled"] = sw["dnd"]
    save_config(panel.cfg)
    return {"switches": sw, "settings": s}

async def _findwatch(b):
    return await panel.watch.find_watch(bool(b.get("start", True)))

async def _danger(b):
    action = b.get("action")
    if b.get("confirm") != "EVET":
        raise WatchError("Onay metni eksik")
    if action == "poweroff":
        return await panel.watch.power_off()
    if action == "reset":
        return await panel.watch.factory_reset()
    raise WatchError("Bilinmeyen işlem")

async def _hw_connect(_):
    panel.cfg["huawei"]["auto_connect"] = True; save_config(panel.cfg)
    return await panel.hw_connect()

async def _hw_disconnect(_):
    panel.cfg["huawei"]["auto_connect"] = False; save_config(panel.cfg)
    panel.hw.close()
    panel.hw_state = "disconnected"
    panel.emit({"type": "hw_status", "state": "disconnected"})
    return True

async def _hw_time(_):
    panel.hw_ready_or_fail()
    return await panel.hw_call(panel.hw.set_time)

async def _hw_battery(_):
    panel.hw_ready_or_fail()
    b = await panel.hw_call(panel.hw.battery)
    panel.emit({"type": "hw_battery", "percent": b})
    return b

async def _hw_notify(b):
    panel.hw_ready_or_fail()
    text = (b.get("text") or "").strip()
    if not text:
        raise WatchError("Mesaj boş")
    return await panel.hw_call(panel.hw.notify, (b.get("title") or "").strip(), text, b.get("kind", "genel"))

async def _hw_weather(_):
    return await panel.hw_push_weather()

async def _hw_config(b):
    for k in ("auto_connect", "auto_weather", "auto_sync"):
        if k in b:
            panel.cfg["huawei"][k] = bool(b[k])
    save_config(panel.cfg)
    return panel.cfg["huawei"]

async def _hw_settings_apply(b):
    section, data = b.get("section"), b.get("data") or {}
    s = panel.cfg["huawei"]["settings"]
    if section not in s:
        raise WatchError("Bilinmeyen ayar bölümü")
    s[section].update(data)
    save_config(panel.cfg)
    panel.hw_ready_or_fail()
    sent = await panel.hw_call(panel.hw.apply_settings, section, s[section])
    if not sent:
        raise WatchError("Bu saat bu ayarları desteklemiyor (kaydedildi)")
    return {"settings": s, "sent": sent}

async def _hw_activity(b):
    return await panel.hw_activity(sync=bool(b.get("sync")))

async def _hw_hr(b):
    panel.hw_ready_or_fail()
    return await panel.hw_call(panel.hw.hr_test, bool(b.get("start", True)))

async def _hw_find(b):
    panel.hw_ready_or_fail()
    return await panel.hw_call(panel.hw.find_device, bool(b.get("start", True)))

async def _hw_faces(_):
    panel.hw_ready_or_fail()
    return await panel.hw_call(panel.hw.watchfaces)

async def _hw_face_set(b):
    panel.hw_ready_or_fail()
    await panel.hw_call(panel.hw.set_watchface, b["file"], b["version"])
    return await panel.hw_call(panel.hw.watchfaces)

async def _hw_alarms(_):
    panel.hw_ready_or_fail()
    return await panel.hw_call(panel.hw.alarms)

async def _hw_reset(b):
    if b.get("confirm") != "EVET":
        raise WatchError("Onay metni eksik")
    panel.hw_ready_or_fail()
    panel.cfg["huawei"]["auto_connect"] = False; save_config(panel.cfg)
    await panel.hw_call(panel.hw.factory_reset)
    await asyncio.sleep(1)
    panel.hw.close()
    return True

async def _hw_findphone_stop(_):
    if panel.hw.ready:
        await panel.hw_call(panel.hw.stop_find_phone)
    return True

async def _shutdown(_):
    async def stop():
        await asyncio.sleep(0.5)
        panel.hw.close()
        await panel.watch.disconnect()
        os._exit(0)
    asyncio.create_task(stop())
    return True


for path, fn in {"connect": _connect, "disconnect": _disconnect, "time": _time, "battery": _battery,
                 "notify": _notify, "steps": _steps, "hr": _hr, "language": _language,
                 "weather": _weather, "geocode": _geocode, "config": _config,
                 "face_info": _face_info, "face_preview": _face_preview, "face_upload": _face_upload,
                 "media_test": _media_test, "shutdown": _shutdown,
                 "settings_apply": _settings_apply, "settings_read": _settings_read,
                 "findwatch": _findwatch, "danger": _danger,
                 "hw_connect": _hw_connect, "hw_disconnect": _hw_disconnect, "hw_time": _hw_time,
                 "hw_battery": _hw_battery, "hw_notify": _hw_notify, "hw_weather": _hw_weather,
                 "hw_config": _hw_config, "hw_findphone_stop": _hw_findphone_stop,
                 "hw_settings_apply": _hw_settings_apply, "hw_activity": _hw_activity, "hw_hr": _hw_hr,
                 "hw_find": _hw_find, "hw_faces": _hw_faces, "hw_face_set": _hw_face_set,
                 "hw_alarms": _hw_alarms, "hw_reset": _hw_reset}.items():
    routes.post(f"/api/{path}")(api(fn))


async def on_startup(app):
    panel.loop = asyncio.get_running_loop()
    app["keeper"] = asyncio.create_task(panel.keeper())
    app["hw_keeper"] = asyncio.create_task(panel.hw_keeper())


async def on_cleanup(app):
    app["keeper"].cancel()
    app["hw_keeper"].cancel()
    panel.hw.close()
    await panel.watch.disconnect()


def main():
    app = web.Application(client_max_size=25 * 1024 * 1024)
    app.add_routes(routes)
    app.router.add_static("/static", HERE / "static")
    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)
    url = f"http://{HOST}:{PORT}"
    print(f"Saat Paneli: {url}  (kapatmak için bu pencereyi kapat)")
    if "--no-browser" not in sys.argv:
        import threading
        threading.Timer(1.2, webbrowser.open, args=(url,)).start()
    web.run_app(app, host=HOST, port=PORT, print=None)


if __name__ == "__main__":
    main()
