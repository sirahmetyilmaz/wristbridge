# Huawei lite-wearable kadran biçimi (.hwt) — Watch Fit 2 notları

Kendi kadranımızı üretmek için derlenen notlar. Kaynaklar: [Mo3ses/dd2-watchface](https://github.com/Mo3ses/dd2-watchface) (Watch Fit SE, en yakın), [Silenttttttt/hwt-gt2e](https://github.com/Silenttttttt/hwt-gt2e), [emrahb-ai/Huawei-hwt-Watchface-Tools](https://github.com/emrahb-ai/Huawei-hwt-Watchface-Tools), Gadgetbridge (`HuaweiFwHelper`, `HuaweiInstallHandler`).

Durum: **✔ kaynak kodda doğrulandı**, **~ çıkarım**, **? gerçek bir Fit 2 dosyasıyla doğrulanmalı**.

## Kapsayıcı (.hwt = ZIP)

- ✔ `com.huawei.watchface`, `description.xml`, `preview/cover.jpg`, `preview/aod.jpg`, `preview/icon_small.jpg`
- ✔ `com.huawei.watchface` ya düz `watchface.bin`, ya da içinde `watchface.bin` olan iç ZIP (`PK` ile başlar). Saate yalnızca `watchface.bin` gönderilir.
- ✔ `description.xml`: kök `<HwTheme>`; `title`, `title-cn`, `author`, `designer`, `screen`, `version`, `font`, `font-cn`, `briefinfo`.
- ✔ Fit 2 için `<screen>HWHD11</screen>` (= "480*336", yükseklik*genişlik). Saatin 27/01 cevabıyla birebir uyuyor.
- ? Fit 2 hangi biçimi kullanıyor (iç ZIP / düz), alan sırası, `version` değeri.

## watchface.bin

Başlık (16 bayt, little-endian): `u16 version (1|2)`, `u16 layoutLen`, `u32 tableLen = 8 × resimSayısı`, `u32 binLen = 8 + Σ resimBoyutu`, `u32 reserved = 0`.

Sonra: protobuf yerleşim (`layoutLen`) → tablo (`<offset u32, size u32>` × n; offset imza dahil bin bölümünün başından, ilk resim 8) → 8 bayt imza (`55 55 55 55 01 00 00 01` ya da `2E 2E 2E 2E 01 00 00 01`) → resimler art arda, hizalama yok.

- ✔ Toplam uzunluk = 16 + layoutLen + tableLen + binLen. Dosyada CRC/özet yok.
- ? Fit 2'nin başlık sürümü ve imza baytları.

## Resim

- ✔ 8 bayt başlık `45 23 88 88` + `u16 w` + `u16 h`, sonra BGRA piksel.
- ✔ RLE: tekrar = `89 67 45 23` + BGRA + `u32 adet`; 4+ tekrar RLE yazılır, kaçış baytlarına eşit tek piksel de 1'lik tekrar olarak yazılır.
- ✔ Sınırlar: resim ≤ 750 KB, Σ w·h·4 ≤ 4 MiB, bin ≤ 9,5 MB. 336×480 tam ekran ARGB ≈ 645 KB → az sayıda tam ekran resim.
- ✔ Yerleşim resimlere 1'den başlayan 3 haneli adla başvurur: `"001"` = tablo 0. Tablo 0 = saatteki kadran seçici küçük resmi.

## Yerleşim (protobuf, "şema v2")

| Mesaj | Alanlar |
|---|---|
| Watchface | 1 element*, 2 title_en, 3 title_cn |
| Element | 1 label, 2 is_support_option, 4 res_preview, 5 layer*, 8 container* |
| Layer | 1 index, 2 draw_type, 4 single, 5 selected, 6 combined |
| Container | 1 index, 2 is_support_option (0 yazılmalı), 5 rect, 6 layer*, 8 data_type |
| Combined | 1 res_name* (0–9 rakam), 2 res_default (boş), 3 position, 4 align, 5 value_type, 6 res_sign (boş), 7 x_offset, 8 y_offset, 13 ambient |
| Selected | 1 res_name*, 2 position, 3 value_type, 6 ambient |
| Single | 1 res_name, 2 position, 5 ambient |
| Point / Rect | 1 x, 2 y (, 3 w, 4 h) |

- Element label: 0 arka plan, 1 saat, 2 tarih, 3 widget, 4 complication.
- Draw type: 1 single, 2 selected, 3 combined (rakam dizisi), 5 akrep/yelkovan…
- Align: 0 sol, 1 orta, 2 sağ. Ambient: 0 normal, 1 AOD, 2 ikisi.
- value_type (✔ dd2'de saatte denenmiş): 0 adım, 2 nabız, 4 sıcaklık, 9 pil, 12 saat, 13 dakika, 17 gün, 51 ay, 52 haftanın günü, 248 hava durumu simgesi. ~ 59/60 saat onlar/birler, 61/62 dakika onlar/birler.
- Container data_type: 10 adım, 11 nabız, 17 pil, 21 hava.
- Çizim sırası = element sırası (önceki altta kalır).
- ? Arka plan ve saat elemanlarının tam yapısı, haftanın günü sırası (Pzt=1 mi Paz=1 mi), kalori value_type.

## İmza

- ✔ Yeni yazılımlarda (6.0.0.328+) Huawei sunucu imzası şart; özel kadran yüklenemez.
- ~ Fit SE 2.x yazılımı imzasız kadranı kabul ediyor; Fit 2 (2.1.0.215) için de büyük ihtimalle geçerli — ilk yüklemede doğrulanacak.
