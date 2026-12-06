# wristbridge

> Control Huawei Watch Fit 2 & Haylou Solar without vendor apps — notifications, calls, music, weather and custom watch faces. Reverse-engineered BLE/RFCOMM protocols, Android (Java).

Huawei Watch Fit 2 ve Haylou Solar (LS05) saatlerini üretici uygulaması olmadan yöneten kişisel proje. Uygulamanın telefondaki adı **Saat Paneli**.

## İçerik

- `android/`: Android uygulaması (Java, Gradle gerektirmez).
  - **Huawei:** RFCOMM + HiChain şifreli bağlantı. Bildirimler, aramalar (cevapla/reddet, saatten SMS ile cevap), WhatsApp yanıtları, müzik kontrolü, hava durumu, fotoğraflı (Galeri) kadran ve `.hwt` kadran yükleme.
  - **Haylou:** BLE bağlantı, kadran tasarımcısı (sürükle-bırak) ve kadran yükleme.
- `app/`: Bilgisayar paneli (Python). İlk bulgular ve protokol denemeleri burada yapıldı.

## Derleme (Android)

```powershell
cd android
.\build.ps1
```

Ya da `android/` klasörünü Android Studio'da açıp ▶ Run ile kur.

İmza anahtarı (`saatpaneli.jks`, `keystore-parola.txt`) depoda yoktur. Kendi anahtarını oluşturman gerekir; aynı anahtarla imzalanmayan sürüm, telefondaki eski sürümün üzerine kurulmaz.

## Depoya konmayanlar

`.gitignore` ile dışarıda bırakılır:

- `huawei_state.json`: saatin eşleşme anahtarı.
- İmza anahtarı ve parolası.
- Konum ve sağlık verisi (`app/config.json`, `app/huawei_data.json`).
- Derleme çıktıları ve sanal ortam.

## Kişisel ayarlar

Saatin Bluetooth adresi ve varsayılan konum koda yazılı değildir. Kendi değerlerini `android/local_defaults.example.json` dosyasını `android/assets/local_defaults.json` olarak kopyalayıp düzenleyerek verebilirsin; bu dosya depoya girmez. Hepsi uygulamanın Ayarlar ekranından da değiştirilebilir.

## Lisans

[GNU AGPL-3.0](https://www.gnu.org/licenses/agpl-3.0.html). Huawei protokolü Gadgetbridge (AGPL-3.0) kodundan öğrenildiği için aynı lisans kullanılır.

## Teşekkür

Huawei protokolünün büyük kısmı [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) projesinin açık kaynak kodundan öğrenildi.
