"""Watch-face (.bin) builder for Haylou Solar LS05 (UTE "dialsdk" format, uncompressed).

Format (from the official app's dial SDK):
  header 24 B: FE FF FF FF | LE32 len(file)-24 | LE32 crc32(file[24:]) | LE16 w | LE16 h
               | 00 (screen) | 01 (has bg) | FF | FF (=raw, no RLE) | FF FF FF FF
  descriptors, 24 B each, sorted by type: LE16 type, LE16 w, LE32 abs offset, LE16 h,
               LE16 x, LE16 y, LE16 anim=0, u8 frames, 7 x 00 ; then 00 00
  data: per block all frames, RGB565 big-endian, 0x0000 = transparent.
Digit strips have 14 frames in the order  - . / 0 1 2 3 4 5 6 7 8 9 :
Weekday strip (type 15) has 14 frames: Sun..Sat (Chinese UI), Sun..Sat (other UI).
"""
import datetime
import io
import math
import os
import struct
import zlib

from PIL import Image, ImageDraw, ImageFont, ImageFilter

W = H = 240
STRIP = "-./0123456789:"
WEEK_TR = ["PAZ", "PZT", "SAL", "ÇAR", "PER", "CUM", "CMT"]  # index 0 = Sunday

T_PREVIEW, T_DATESEP, T_WEEK, T_BG = 10, 14, 15, 17
# widgets (verified on the watch 2026-12-06 with a lettered test face):
#  battery: frame = level 0..4 (91% -> 4); extra frames padded as "full"
#  bt: frame 0 = connected, 1 = disconnected
#  step digits 5 / heart digits 3: same 14-frame strip, right-aligned, leading zeros hidden,
#  heart shows "--" (frame 0) when not measured
T_BATT, T_BT, T_HEARTICON, T_STEPICON = 8, 9, 18, 24
T_HR = (35, 36, 37)
T_STEP = (38, 39, 40, 41, 42)
#  weather (verified 2026-12-06): 20 icon, frame = icon code we send (watch.wmo_to_icon, 1..7);
#  21 temperature, one block drawn per digit with the 14-frame strip (negatives use the "-"
#  frame; -28 verified); 22 unit picture (1 frame)
T_WICON, T_WTEMP, T_WUNIT = 20, 21, 22
T_H1, T_H2, T_M1, T_M2 = 57, 58, 59, 60
T_MON1, T_MON2, T_DAY1, T_DAY2 = 63, 64, 65, 66

FONTS = {
    "bold": [(r"C:\Windows\Fonts\bahnschrift.ttf", "Bold"), (r"C:\Windows\Fonts\arialbd.ttf", None)],
    "semi": [(r"C:\Windows\Fonts\bahnschrift.ttf", "SemiBold"), (r"C:\Windows\Fonts\arial.ttf", None)],
    "light": [(r"C:\Windows\Fonts\bahnschrift.ttf", "Light"), (r"C:\Windows\Fonts\segoeuil.ttf", None)],
    "condensed": [(r"C:\Windows\Fonts\bahnschrift.ttf", "SemiBold Condensed"), (r"C:\Windows\Fonts\arialbd.ttf", None)],
}


def _font(size, weight="bold"):
    for path, var in FONTS.get(weight, FONTS["bold"]):
        if os.path.exists(path):
            try:
                ft = ImageFont.truetype(path, size)
                if var:
                    try:
                        ft.set_variation_by_name(var)
                    except Exception:
                        pass
                return ft
            except Exception:
                continue
    return ImageFont.load_default()


def hex_rgb(s):
    s = s.lstrip("#")
    return tuple(int(s[i:i + 2], 16) for i in (0, 2, 4))


# ---------------- layouts ----------------
# digit/small/week = frame sizes; positions are top-left corners.
LAYOUTS = {
    "orta": {"digit": (40, 70), "small": (14, 24),
             "h1": (78, 40), "h2": (122, 40), "m1": (78, 116), "m2": (122, 116),
             "date": (85, 194)},
    "sag": {"digit": (27, 49), "small": (11, 19),
            "h1": (154, 51), "h2": (184, 51), "m1": (154, 105), "m2": (184, 105),
            "date": (154, 170)},
    # hh:mm on one line, weekday + date underneath
    "yatay": {"digit": (38, 66), "small": (13, 22), "week": (44, 22),
              "h1": (36, 76), "h2": (75, 76), "m1": (127, 76), "m2": (166, 76),
              "colon": (120, 109), "date": (88, 170), "week_pos": (98, 146),
              # widgets: top row steps + heart, bottom bt + battery
              "wdigit": (9, 15), "steps": (64, 42), "stepicon": (111, 43),
              "hr": (130, 42), "hearticon": (159, 43), "bt": (96, 199), "battery": (114, 201),
              "wicon": (92, 19), "wtemp": (114, 21), "wunit": (134, 21)},
}


# movable groups -> layout keys (positions shifted together)
GROUPS = {
    "time": ("h1", "h2", "m1", "m2", "colon"),
    "week": ("week_pos",),
    "date": ("date",),
    "steps": ("steps", "stepicon"),
    "hr": ("hr", "hearticon"),
    "bt": ("bt",),
    "battery": ("battery",),
    "weather": ("wicon", "wtemp", "wunit"),
}
MAX_SHIFT = 60


def apply_offsets(L, offsets):
    L = dict(L)
    for g, (dx, dy) in (offsets or {}).items():
        dx = max(-MAX_SHIFT, min(MAX_SHIFT, int(dx)))
        dy = max(-MAX_SHIFT, min(MAX_SHIFT, int(dy)))
        for k in GROUPS.get(g, ()):
            if k in L:
                L[k] = (L[k][0] + dx, L[k][1] + dy)
    return L


def _check_bounds(blocks):
    for t, (frames, (x, y)) in blocks.items():
        w, h = frames[0].size
        if x < 0 or y < 0 or x + w > W or y + h > H:
            raise ValueError("Bir öğe ekranın dışına taştı, biraz geri kaydır.")


# ---------------- widget icons (drawn 4x, downsampled) ----------------
def _icon(w, h, draw):
    S = 4
    im = Image.new("RGBA", (w * S, h * S), (0, 0, 0, 0))
    draw(ImageDraw.Draw(im), S)
    return im.resize((w, h), Image.LANCZOS)


def battery_frames(col, n=11):
    frames = []
    for i in range(n):
        lvl = min(i, 4)
        def dr(d, S, lvl=lvl):
            c = col + (255,)
            fill = (230, 70, 60, 255) if lvl == 0 else c
            d.rounded_rectangle((1 * S, 1 * S, 26 * S, 13 * S), radius=3 * S, outline=c, width=int(1.5 * S))
            d.rectangle((27 * S, 5 * S, 29 * S, 9 * S), fill=c)
            wfill = [2, 6, 11, 16, 21][lvl]
            d.rectangle((3.5 * S, 3.5 * S, (3.5 + wfill) * S, 10.5 * S), fill=fill)
        frames.append(_icon(30, 14, dr))
    return frames


def bt_frames(col, off=(90, 98, 120)):
    def rune(c):
        def dr(d, S):
            p = lambda x, y: (x * S, y * S)
            d.line([p(3, 4.5), p(10, 11), p(6.5, 14.5), p(6.5, 1.5), p(10, 5), p(3, 11.5)],
                   fill=c + (255,), width=int(1.6 * S), joint="curve")
        return _icon(13, 16, dr)
    return [rune(col), rune(off)]


def heart_icon(col):
    def dr(d, S):
        d.ellipse((1 * S, 1.5 * S, 6.5 * S, 7 * S), fill=col + (255,))
        d.ellipse((5.5 * S, 1.5 * S, 11 * S, 7 * S), fill=col + (255,))
        d.polygon([(1.3 * S, 5.2 * S), (10.7 * S, 5.2 * S), (6 * S, 11 * S)], fill=col + (255,))
    return _icon(12, 12, dr)


def weather_frames(col, n=16):
    """Frame index = icon code: 1 sunny, 2 partly cloudy, 3 cloudy/fog, 4 showers,
    5 thunder, 6 snow, 7 rain; others -> cloud."""
    sun = col + (255,)
    cl = (225, 232, 245, 255)
    drop = (110, 190, 255, 255)

    def cloud(d, S, dx=0, dy=0, c=cl):
        d.ellipse(((3 + dx) * S, (6 + dy) * S, (10 + dx) * S, (13 + dy) * S), fill=c)
        d.ellipse(((7 + dx) * S, (3 + dy) * S, (15 + dx) * S, (11 + dy) * S), fill=c)
        d.ellipse(((11 + dx) * S, (7 + dy) * S, (17 + dx) * S, (13 + dy) * S), fill=c)
        d.rectangle(((6 + dx) * S, (9 + dy) * S, (14 + dx) * S, (13 + dy) * S), fill=c)

    def sunny(d, S, cx=9, cy=8, r=4):
        for i in range(8):
            a = math.radians(i * 45)
            d.line(((cx + (r + 1.5) * math.cos(a)) * S, (cy + (r + 1.5) * math.sin(a)) * S,
                    (cx + (r + 3.5) * math.cos(a)) * S, (cy + (r + 3.5) * math.sin(a)) * S), fill=sun, width=int(1.3 * S))
        d.ellipse(((cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S), fill=sun)

    def drops(d, S, c=drop, n=3):
        for i in range(n):
            x = 6 + i * 4
            d.line((x * S, 13.5 * S, (x - 1.2) * S, 16 * S), fill=c, width=int(1.4 * S))

    def draw(code):
        def dr(d, S):
            if code == 1:
                sunny(d, S)
            elif code == 2:
                sunny(d, S, 7, 6, 3.5); cloud(d, S, 1, 1)
            elif code == 4:
                sunny(d, S, 5, 4, 3); cloud(d, S, 1, -2); drops(d, S, n=2)
            elif code == 5:
                cloud(d, S, 0, -2)
                d.polygon([(10 * S, 10 * S), (6.5 * S, 14 * S), (9 * S, 14 * S), (7.5 * S, 17.5 * S), (12 * S, 12.5 * S), (9.5 * S, 12.5 * S)], fill=sun)
            elif code == 6:
                cloud(d, S, 0, -2)
                for x in (6, 10, 14):
                    d.ellipse(((x - 1) * S, 13.5 * S, (x + 1) * S, 15.5 * S), fill=cl)
            elif code == 7:
                cloud(d, S, 0, -2); drops(d, S)
            else:
                cloud(d, S, 0, 0, (200, 208, 225, 255) if code == 3 else cl)
        return _icon(20, 18, dr)
    return [draw(i) for i in range(n)]


def unit_c(col):
    def dr(d, S):
        d.ellipse((1 * S, 1.5 * S, 4.5 * S, 5 * S), outline=col + (255,), width=int(1.2 * S))
    im = _icon(14, 15, dr)
    f = make_strip(9, 15, col, "semi", chars="C")[0]
    im.alpha_composite(f, (5, 0))
    return im


def step_icon(col):
    def dr(d, S):
        c = col + (255,)
        d.ellipse((1 * S, 1 * S, 5 * S, 7.5 * S), fill=c); d.ellipse((1.5 * S, 8.3 * S, 4.5 * S, 10.8 * S), fill=c)
        d.ellipse((7 * S, 2.5 * S, 11 * S, 9 * S), fill=c); d.ellipse((7.5 * S, 9.8 * S, 10.5 * S, 12 * S), fill=c)
    return _icon(12, 13, dr)


def make_strip(w, h, color, weight="bold", chars=STRIP, size=None):
    S = 4  # 4x supersampling for smooth edges
    base = (size or h) * S
    frames = []
    for ch in chars:
        im = Image.new("RGBA", (w * S, h * S), (0, 0, 0, 0))
        f = _font(base, weight)
        d = ImageDraw.Draw(im)
        box = d.textbbox((0, 0), ch, font=f)
        tw, th = box[2] - box[0], box[3] - box[1]
        if tw > w * S or th > h * S:  # shrink to fit
            k = min(w * S / tw, h * S / th) * 0.95
            f = _font(int(base * k), weight)
            box = d.textbbox((0, 0), ch, font=f)
            tw, th = box[2] - box[0], box[3] - box[1]
        d.text(((w * S - tw) / 2 - box[0], (h * S - th) / 2 - box[1]), ch, font=f, fill=color + (255,))
        frames.append(im.resize((w, h), Image.LANCZOS))
    return frames


def default_background(c1="#0f2027", c2="#2c5364"):
    a, b = hex_rgb(c1), hex_rgb(c2)
    im = Image.new("RGB", (W, H))
    px = im.load()
    for y in range(H):
        for x in range(W):
            t = (x + y) / (W + H - 2)
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return im


def load_background(data, c1="#0f2027", c2="#2c5364"):
    if not data:
        return default_background(c1, c2)
    if isinstance(data, Image.Image):
        return data.convert("RGB").resize((W, H), Image.LANCZOS)
    im = Image.open(io.BytesIO(data)).convert("RGB")
    s = min(im.size)
    left, top = (im.width - s) // 2, (im.height - s) // 2
    return im.crop((left, top, left + s, top + s)).resize((W, H), Image.LANCZOS)


def circle_mask(im):
    out = Image.new("RGB", (W, H), (0, 0, 0))
    m = Image.new("L", (W, H), 0)
    ImageDraw.Draw(m).ellipse((0, 0, W - 1, H - 1), fill=255)
    out.paste(im, (0, 0), m)
    return out


def rgb565(r, g, b):
    return ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3)


def encode_opaque(im):
    px = im.convert("RGB").tobytes()
    out = bytearray(len(px) // 3 * 2)
    for i in range(0, len(px) // 3):
        v = rgb565(px[3 * i], px[3 * i + 1], px[3 * i + 2])
        out[2 * i] = v >> 8
        out[2 * i + 1] = v & 0xFF
    return bytes(out)


def encode_element(frame, bg, x, y):
    """alpha 0 -> 0x0000 (transparent); partial alpha blended over bg; near-black lifted."""
    w, h = frame.size
    fp = frame.load()
    bp = bg.load()
    out = bytearray(w * h * 2)
    i = 0
    for j in range(h):
        for k in range(w):
            r, g, b, a = fp[k, j]
            if a < 8:
                v = 0
            else:
                if a < 255:
                    br, bgc, bb = bp[min(x + k, W - 1), min(y + j, H - 1)]
                    r = (r * a + br * (255 - a)) // 255
                    g = (g * a + bgc * (255 - a)) // 255
                    b = (b * a + bb * (255 - a)) // 255
                if r <= 16 and g <= 8 and b <= 16:
                    r, g, b = 17, 9, 17
                v = rgb565(r, g, b)
            out[i] = v >> 8
            out[i + 1] = v & 0xFF
            i += 2
    return bytes(out)


def build_face(bg_bytes=None, color="#ffffff", layout="orta", date_order="dm",
               c1="#0f2027", c2="#2c5364", now=None, minute_color=None, accent=None,
               weight="bold", week=None, decorate=None, widgets=(), icon_color=None,
               sample=None, offsets=None):
    """Return (bin_bytes, preview_png_bytes).
    minute_color: separate colour for minutes; accent: colour for date/weekday;
    week: include weekday (default: if layout has a slot); decorate(img, layout) draws static
    things (rings, colon...) onto the background."""
    now = now or datetime.datetime.now()
    L = apply_offsets(LAYOUTS[layout], offsets)
    col = hex_rgb(color)
    mcol = hex_rgb(minute_color) if minute_color else col
    acol = hex_rgb(accent) if accent else col
    bg = load_background(bg_bytes, c1, c2)
    if decorate:
        bg = decorate(bg.copy(), L) or bg
    if "colon" in L and not decorate:
        d = ImageDraw.Draw(bg)
        cx, cy = L["colon"]
        for dy in (-12, 12):
            d.ellipse((cx - 4, cy + dy - 4, cx + 4, cy + dy + 4), fill=col)
    bg = circle_mask(bg)

    dw, dh = L["digit"]
    sw, sh = L["small"]
    bigH = make_strip(dw, dh, col, weight)
    bigM = bigH if mcol == col else make_strip(dw, dh, mcol, weight)
    small = make_strip(sw, sh, acol, "semi")
    sep = [small[STRIP.index("/")]]

    x0, y0 = L["date"]
    first, second = ((T_DAY1, T_DAY2), (T_MON1, T_MON2)) if date_order == "dm" else ((T_MON1, T_MON2), (T_DAY1, T_DAY2))
    pos = {first[0]: (x0, y0), first[1]: (x0 + sw, y0), T_DATESEP: (x0 + 2 * sw, y0),
           second[0]: (x0 + 3 * sw, y0), second[1]: (x0 + 4 * sw, y0)}

    blocks = {
        T_BG: ([bg.convert("RGBA")], (0, 0)),
        T_H1: (bigH, L["h1"]), T_H2: (bigH, L["h2"]), T_M1: (bigM, L["m1"]), T_M2: (bigM, L["m2"]),
        T_DATESEP: (sep, pos[T_DATESEP]),
        T_MON1: (small, pos[T_MON1]), T_MON2: (small, pos[T_MON2]),
        T_DAY1: (small, pos[T_DAY1]), T_DAY2: (small, pos[T_DAY2]),
    }
    if week is None:
        week = "week" in L
    if week and "week" in L:
        ww, wh = L["week"]
        names = WEEK_TR + WEEK_TR
        wf = make_strip(ww, wh, acol, "semi", chars=names, size=wh - 4)
        blocks[T_WEEK] = (wf, L["week_pos"])

    widgets = set(widgets or ()) if "wdigit" in L else set()
    icol = hex_rgb(icon_color) if icon_color else acol
    if widgets & {"steps", "hr"}:
        wd = make_strip(*L["wdigit"], col, "semi")
    if "steps" in widgets:
        for i, t in enumerate(T_STEP):
            blocks[t] = (wd, (L["steps"][0] + i * L["wdigit"][0], L["steps"][1]))
        blocks[T_STEPICON] = ([step_icon(icol)], L["stepicon"])
    if "hr" in widgets:
        for i, t in enumerate(T_HR):
            blocks[t] = (wd, (L["hr"][0] + i * L["wdigit"][0], L["hr"][1]))
        blocks[T_HEARTICON] = ([heart_icon((230, 80, 90))], L["hearticon"])
    if "battery" in widgets:
        blocks[T_BATT] = (battery_frames(icol), L["battery"])
    if "bt" in widgets:
        blocks[T_BT] = (bt_frames(icol), L["bt"])
    if "weather" in widgets and "wicon" in L:
        blocks[T_WICON] = (weather_frames(icol), L["wicon"])
        blocks[T_WTEMP] = (make_strip(*L["wdigit"], col, "semi"), L["wtemp"])
        blocks[T_WUNIT] = ([unit_c(col)], L["wunit"])

    _check_bounds(blocks)
    prev = bg.copy().convert("RGBA")

    def put(t, idx):
        frames, (px, py) = blocks[t]
        prev.alpha_composite(frames[idx] if len(frames) > 1 else frames[0], (px, py))
    D = lambda ch: STRIP.index(ch)
    hh, mm, dd, mo = f"{now.hour:02d}", f"{now.minute:02d}", f"{now.day:02d}", f"{now.month:02d}"
    put(T_H1, D(hh[0])); put(T_H2, D(hh[1])); put(T_M1, D(mm[0])); put(T_M2, D(mm[1]))
    put(T_DAY1, D(dd[0])); put(T_DAY2, D(dd[1])); put(T_MON1, D(mo[0])); put(T_MON2, D(mo[1]))
    put(T_DATESEP, 0)
    if T_WEEK in blocks:
        put(T_WEEK, 7 + (now.weekday() + 1) % 7)
    sample = {"steps": 6420, "hr": 72, "battery": 4, "wicon": 2, "temp": 12, **(sample or {})}

    def put_num(types, value):  # right-aligned, no leading zeros
        s = str(value)[-len(types):]
        for t, ch in zip(types[len(types) - len(s):], s):
            put(t, D(ch))
    if T_STEP[0] in blocks:
        put_num(T_STEP, sample["steps"]); put(T_STEPICON, 0)
    if T_HR[0] in blocks:
        put_num(T_HR, sample["hr"]); put(T_HEARTICON, 0)
    if T_BATT in blocks:
        put(T_BATT, sample["battery"])
    if T_BT in blocks:
        put(T_BT, 0)
    if T_WICON in blocks:
        put(T_WICON, sample["wicon"]); put(T_WUNIT, 0)
        frames, (tx, ty) = blocks[T_WTEMP]
        for i, ch in enumerate(str(sample["temp"])):
            prev.alpha_composite(frames[D(ch)], (tx + i * frames[0].size[0], ty))
    prev = prev.convert("RGB")
    blocks[T_PREVIEW] = ([prev.convert("RGBA")], (0, 0))

    order = sorted(blocks)
    data_start = (len(order) + 1) * 24 + 2
    desc, payload = bytearray(), bytearray()
    addr = data_start
    for t in order:
        frames, (x, y) = blocks[t]
        w, h = frames[0].size
        if t in (T_BG, T_PREVIEW):
            raw = encode_opaque(frames[0])
        else:
            raw = b"".join(encode_element(f, bg, x, y) for f in frames)
        desc += struct.pack("<HHIHHHHB", t, w, addr, h, x, y, 0, len(frames)) + bytes(7)
        payload += raw
        addr += len(raw)
    body = bytes(desc) + b"\x00\x00" + bytes(payload)
    header = (b"\xFE\xFF\xFF\xFF" + struct.pack("<II", len(body), zlib.crc32(body) & 0xFFFFFFFF)
              + struct.pack("<HH", W, H) + bytes([0x00, 0x01, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF]))
    binary = header + body

    buf = io.BytesIO()
    prev.save(buf, "PNG")
    return binary, buf.getvalue()


# ---------------- ready-made themes ----------------
_S = 4


def _canvas(color=(0, 0, 0)):
    return Image.new("RGB", (W * _S, H * _S), color)


def _done(im):
    return im.resize((W, H), Image.LANCZOS)


def _ticks(d, col, minor, r_out=118, long=12, short=5, wl=3, ws=1):
    c = W * _S / 2
    for i in range(60):
        a = math.radians(i * 6 - 90)
        major = i % 5 == 0
        L, w = (long, wl) if major else (short, ws)
        r1, r2 = (r_out - L) * _S, r_out * _S
        d.line((c + r1 * math.cos(a), c + r1 * math.sin(a), c + r2 * math.cos(a), c + r2 * math.sin(a)),
               fill=col if major else minor, width=w * _S)


def _colon(d, L, col):
    if "colon" not in L:
        return
    cx, cy = L["colon"]
    for dy in (-12, 12):
        d.ellipse(((cx - 4) * _S, (cy + dy - 4) * _S, (cx + 4) * _S, (cy + dy + 4) * _S), fill=col)


def _bg_navy(_, L):
    im = _canvas((8, 14, 30))
    g = Image.new("L", im.size, 0)
    ImageDraw.Draw(g).ellipse((40 * _S, 20 * _S, 200 * _S, 180 * _S), fill=110)
    g = g.filter(ImageFilter.GaussianBlur(30 * _S))
    im.paste((25, 45, 90), (0, 0), g)
    d = ImageDraw.Draw(im)
    _ticks(d, (212, 175, 55), (70, 82, 115))
    _colon(d, L, (212, 175, 55))
    return _done(im)


def _bg_sport(_, L):
    im = _canvas((10, 10, 12))
    d = ImageDraw.Draw(im)
    for y in range(0, W * _S, 6 * _S):
        d.line((0, y, W * _S, y - W * _S // 3), fill=(20, 20, 24), width=2 * _S)
    m = 8 * _S
    d.arc((m, m, W * _S - m, H * _S - m), 135, 405, fill=(40, 40, 46), width=7 * _S)
    d.arc((m, m, W * _S - m, H * _S - m), 135, 300, fill=(255, 106, 0), width=7 * _S)
    _colon(d, L, (255, 106, 0))
    return _done(im)


def _bg_sunset(_, L):
    im = _canvas()
    d = ImageDraw.Draw(im)
    a, b, c = (255, 94, 98), (122, 40, 160), (20, 10, 50)
    for y in range(H * _S):
        t = y / (H * _S)
        p, q, u = (a, b, t * 2) if t < .5 else (b, c, (t - .5) * 2)
        d.line((0, y, W * _S, y), fill=tuple(int(p[i] + (q[i] - p[i]) * u) for i in range(3)))
    d.ellipse((150 * _S, 18 * _S, 196 * _S, 64 * _S), fill=(255, 200, 150))
    _colon(d, L, (255, 255, 255))
    return _done(im)


def _bg_minimal(_, L):
    im = _canvas((0, 0, 0))
    d = ImageDraw.Draw(im)
    m = 4 * _S
    d.ellipse((m, m, W * _S - m, H * _S - m), outline=(45, 45, 45), width=2 * _S)
    _colon(d, L, (0, 230, 140))
    return _done(im)


THEMES = {
    "gece": ("Gece Mavisi", dict(decorate=_bg_navy, color="#ffffff", minute_color="#d4af37",
                                 accent="#d4af37", weight="light", layout="yatay")),
    "spor": ("Karbon Spor", dict(decorate=_bg_sport, color="#ffffff", minute_color="#ff6a00",
                                 accent="#ff6a00", weight="bold", layout="yatay")),
    "gunbatimi": ("Gün Batımı", dict(decorate=_bg_sunset, color="#ffffff", accent="#ffe0c8",
                                     weight="semi", layout="yatay")),
    "minimal": ("Minimal", dict(decorate=_bg_minimal, color="#ffffff", minute_color="#00e68c",
                                accent="#9aa0a6", weight="condensed", layout="yatay")),
}


WIDGETS = ("battery", "bt", "steps", "hr", "weather")


def build_theme(name, date_order="dm", now=None, widgets=(), offsets=None):
    _, kw = THEMES[name]
    return build_face(date_order=date_order, now=now, widgets=widgets, offsets=offsets, **kw)


if __name__ == "__main__":
    import sys
    b, p = build_face(layout=sys.argv[1] if len(sys.argv) > 1 else "orta")
    out = sys.argv[2] if len(sys.argv) > 2 else "face"
    open(out + ".bin", "wb").write(b)
    open(out + "_preview.png", "wb").write(p)
    print(len(b), "bytes")
