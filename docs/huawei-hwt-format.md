# Huawei lite-wearable watch face format (.hwt): Watch Fit 2 notes

Notes for building our own faces. Our generator is `android/src/com/saatpaneli/HwFace.java`.

**Status (2026-12-06):** a face built by `HwFace` was uploaded to a Watch Fit 2 (firmware 2.1.0.215) and works. It shows the hours, minutes, weekday and day correctly. The watch accepts unsigned faces.

Sources:
- two real `.hwt` files from [Silenttttttt/hwt-gt2e](https://github.com/Silenttttttt/hwt-gt2e) (`templates/SimpleItalic.hwt`, `templates/Carrera.hwt`, made for the Watch GT 2e), which were read byte by byte
- Gadgetbridge (`HuaweiFwHelper`, `HuaweiInstallHandler`) for the upload flow

Marks: **✔** checked on real files or on the watch, **~** inferred, **?** still open.

## Container (.hwt = ZIP)

- ✔ It contains `com.huawei.watchface`, `description.xml` and `preview/cover.jpg`; `preview/icon_small.jpg` and `preview/aod.jpg` are optional.
- ✔ `com.huawei.watchface` is either the plain `watchface.bin` or an inner ZIP that holds `watchface.bin`. Only `watchface.bin` is sent to the watch.
- ✔ `description.xml` has the root `<HwTheme>`, with the fields `title`, `title-cn`, `author`, `designer`, `screen`, `version`, `font`, `font-cn` and `briefinfo`.
- ✔ The Fit 2 uses `<screen>HWHD11</screen>` (= "480*336", height*width), which matches the watch's 27/01 answer.

## Upload (27/01, FileUpload 0x28, 27/05)

- ✔ The watch's 27/01 answer includes:
  - tag 2 = width 336, tag 3 = height 480
  - tag 6 = the supported theme versions ("2.1,2.2,…,2.6")
- ✔ Upload flow: file type 1, name `<9-digit id>_1.0.0`. After the transfer (status 01), the watch confirms with 27/05 and the face is added to its list and selected.

## watchface.bin

Header (16 bytes, little-endian):

| Field | Meaning |
|---|---|
| `u16 version` | ✔ 1 in every file seen, digital or analogue |
| `u16 layoutLen` | length of the layout |
| `u32 tableLen` | 8 × image count |
| `u32 binLen` | 8 + Σ image size |
| `u32 reserved` | 0 |

After the header come:
1. the layout (`layoutLen` bytes)
2. the table: one `<u32 offset, u32 size>` pair per image. The offset is counted from the start of the signature, so the first image is at 8. A table entry with size 0 is an empty slot.
3. an 8-byte signature
4. the images back to back, with no padding

- ✔ Signature bytes: `2E 2E 2E 2E 01 00 00 01` (used by us) or `55 55 55 55 01 00 00 01`. Locate it from the header, not by searching for it.
- ✔ Total length = 16 + layoutLen + tableLen + binLen. There is no CRC or hash.

## Image

- ✔ 8-byte header `45 23 88 88` + `u16 w` + `u16 h`, then BGRA pixels with straight (not premultiplied) alpha.
- ✔ Run: `89 67 45 23` + BGRA + `u32 count`. A single pixel equal to the marker must be written as a run of 1. We write runs from 4 equal pixels.
- ✔ Images are referred to by their 1-based table position as three digits: `"001"` = the first image.
- ✔ Image 001 is the face's preview. In the samples it is not used by the layout. We put a half-size render (168×240) there.
- ~ Limits from the GT 2e tests: an image over ~690 KB encoded can crash the watch. Our whole face is 160 KB.

## Layout (protobuf, "v1")

The layout is a repeated sequence of `{ 1: element, 2: title, 3: title }`. Elements are drawn in order, so earlier ones are below later ones.

| Element `1:` type | Body | Use |
|---|---|---|
| 0 | `2 { 1: image "NNN", 2: x, 3: y }` | ✔ static image (background) |
| 6 | `8 { 1: x, 2: y, 3: value type, 4: 5, 10: { 1..15: image per value or "" } }` | ✔ digit or text sprite |
| 3 | `5 { 1: x, 2: y, 3: w, 4: font size, 5–7: R G B, 8: data, 9: 0, 10: 1, 11: ?, 12: alpha }` | ~ text in the watch's own font (seen in Carrera) |
| 1 | `3 { 1: image, 2/3: pivot in image, 4/5: ?, 6: value, 7: ?, 8/9: f32 start/end angle, 10: ? }` | ~ rotating hand |

The `4: 5` in type 6 is constant in every sample; its meaning is unknown.

Value types for type 6, where slot `n` shows the image for value `n − 1`:

| Value | Meaning | Status |
|---|---|---|
| 59 / 60 | hour tens / ones | ✔ on the Fit 2 |
| 61 / 62 | minute tens / ones | ✔ on the Fit 2 |
| 70 / 71 | day tens / ones | ✔ on the Fit 2 |
| 52 | weekday; slot 2 = Monday … slot 8 = Sunday | ✔ on the Fit 2 |
| 51 | month; slot 2 = January … slot 13 = December | ~ |

Data values for type 3 (from Carrera): 0 steps, 2 heart rate, 9 battery, 17 day (~).

Open questions:
- ? AOD (always-on) elements
- ? steps, heart rate and battery as sprites
- ? the meaning of `11:` in type 3

## Signing

- ✔ The Fit 2 on 2.1.0.215 accepts our unsigned face.
- ~ Newer firmware (6.0.0.328+ on other models) requires a Huawei server signature.
