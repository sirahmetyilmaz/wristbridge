// UI language for the PC panel (Turkish / English).
// The page is written in Turkish; in English mode every text node, placeholder, title and
// dialog is passed through a Turkish → English dictionary. Texts built from several pieces
// are translated piece by piece. The Bluetooth log (#log) stays as it is.
(function () {
  "use strict";

  const TR_EN = {
    // header
    "Saat Paneli": "wristbridge",
    "Haylou Solar LS05 · Huawei Watch Fit 2 · uygulamasız kontrol": "Haylou Solar LS05 · Huawei Watch Fit 2 · no vendor apps",
    "Paneli kapat": "Close panel",
    "Paneli tamamen kapatır": "Shuts the panel down completely",
    "Bağlı değil": "Not connected",
    "Bağlı": "Connected",
    "Bağlanıyor…": "Connecting…",
    "Saat aranıyor…": "Searching for the watch…",
    "Panel kapalı": "Panel off",
    "Bağlan": "Connect",
    "Bağlantıyı kes": "Disconnect",
    "bağlı": "connected",
    // Haylou cards
    "Saat": "Watch",
    "Saati şimdi eşitle": "Sync time now",
    "Pil": "Battery",
    "Yazılım": "Firmware",
    "Bildirim gönder": "Send notification",
    "Gönder": "Send",
    "Başlık (isteğe bağlı)": "Title (optional)",
    "Saate gidecek mesaj… (Türkçe karakter ve emoji olur)": "Message for the watch… (accents and emoji work)",
    "Saate gidecek mesaj… (500 karaktere kadar)": "Message for the watch… (up to 500 characters)",
    "Sağlık": "Health",
    "Nabız ölç": "Measure heart rate",
    "Adımları yenile": "Refresh steps",
    "Toplam adım": "Total steps",
    "Yürüme": "Walking",
    "Koşu": "Running",
    "Hava durumu": "Weather",
    "Saate gönder": "Send to watch",
    "Ara": "Search",
    "Şehir / ilçe ara (ör. Kadıköy)": "Search city / district (e.g. London)",
    "Saatte görünen ad (4 harf):": "Name shown on the watch (4 letters):",
    "Kaydet": "Save",
    "Müzik kontrolü": "Music control",
    "Saatteki müzik ekranından çal/durdur, ileri, geri tuşlarına bastığında bilgisayardaki müzik (Spotify, YouTube…) kontrol edilir.":
      "Play/pause, next and previous on the watch's music screen control the music on this PC (Spotify, YouTube…).",
    "Saatten gelen son komut:": "Last command from the watch:",
    "Önceki": "Previous",
    "Çal/Durdur": "Play/Pause",
    "Sonraki": "Next",
    "⏯ çal/durdur": "⏯ play/pause",
    "⏮ önceki": "⏮ previous",
    "⏭ sonraki": "⏭ next",
    "Panel ayarları": "Panel settings",
    "Otomatik bağlan": "Connect automatically",
    "Hava durumunu 3 saatte bir güncelle": "Update weather every 3 hours",
    "Saat tuşlarıyla müzik ve ses kontrolü": "Music and volume control from the watch",
    "Saatin kendi ayarları aşağıdaki \"Saat ayarları\" bölümünde.": "The watch's own settings are in \"Watch settings\" below.",
    "Saat ayarları": "Watch settings",
    "resmi uygulamadaki ayarlar": "settings from the official app",
    "Saatten oku": "Read from watch",
    "Bilek kaldırma, hareketsizlik ve rahatsız etmeyin durumlarını saatten okur": "Reads raise-to-wake, inactivity and do-not-disturb from the watch",
    "Genel": "General",
    "Saat formatı": "Time format",
    "24 saat": "24-hour",
    "12 saat (ÖÖ/ÖS)": "12-hour (AM/PM)",
    "Birim": "Units",
    "Kilometre": "Kilometres",
    "Mil": "Miles",
    "Dil": "Language",
    "Ekran açık kalma (sn)": "Screen-on time (s)",
    "Bileği kaldırınca ekran açılsın": "Raise wrist to wake",
    "Telefondan uzaklaşınca uyar": "Alert when away from the phone",
    "Uygula": "Apply",
    "Profil": "Profile",
    "(kalori ve mesafe hesabı için)": "(for calories and distance)",
    "Boy (cm)": "Height (cm)",
    "Kilo (kg)": "Weight (kg)",
    "Yaş": "Age",
    "Cinsiyet": "Sex",
    "Erkek": "Male",
    "Kadın": "Female",
    "Günlük adım hedefi": "Daily step goal",
    "Nabız": "Heart rate",
    "Gün boyu otomatik nabız ölçümü": "Automatic heart rate all day",
    "Yüksek nabız uyarısı": "High heart rate alert",
    "Düşük nabız uyarısı": "Low heart rate alert",
    "0 yazarsan o uyarı kapalı olur.": "Enter 0 to turn that alert off.",
    "0 = kapalı": "0 = off",
    "Hareketsizlik hatırlatması": "Inactivity reminder",
    "Açık": "On",
    "Her": "Every",
    "dk": "min",
    "hareketsizlikte": "of inactivity",
    "Saatler": "Hours",
    "Öğle arası (12:00–14:00) sessiz": "Quiet at lunch (12:00–14:00)",
    "Rahatsız etmeyin": "Do not disturb",
    "Bu saatlerde saat bildirimlerde titremez.": "The watch won't vibrate for notifications during these hours.",
    "Alarmlar": "Alarms",
    "Saati bul / Telefonu bul": "Find watch / Find phone",
    "Saati titret": "Vibrate watch",
    "Durdur": "Stop",
    "Saatteki \"Telefonu bul\" özelliğini kullanınca bu panel ses çalar ve ekranda uyarı gösterir.":
      "When you use \"Find phone\" on the watch, this panel plays a sound and shows an alert.",
    "Tehlikeli bölge": "Danger zone",
    "Fabrika ayarları saatteki tüm verileri siler ve eşleşmeyi bozar.": "A factory reset deletes all data on the watch and removes the pairing.",
    "Saati kapat": "Power off watch",
    "Fabrika ayarlarına dön": "Factory reset",
    // Haylou face
    "Kadran": "Watch face",
    "deneysel": "experimental",
    "önizleme": "preview",
    "Tema: Gece Mavisi": "Theme: Midnight Blue",
    "Tema: Karbon Spor": "Theme: Carbon Sport",
    "Tema: Gün Batımı": "Theme: Sunset",
    "Tema: Minimal": "Theme: Minimal",
    "Kendim tasarlayacağım ↓": "I'll design my own ↓",
    "Arka plan resmi": "Background image",
    "Resmi kaldır": "Remove image",
    "Renk 1": "Colour 1",
    "Renk 2": "Colour 2",
    "Yazı": "Text",
    "Saat:dakika yan yana + gün": "Hour:minute side by side + day",
    "Büyük saat, alt alta": "Large time, stacked",
    "Küçük saat, sağda": "Small time, on the right",
    "Adım": "Steps",
    "Hava": "Weather",
    "👟 Adım": "👟 Steps",
    "❤️ Nabız": "❤️ Heart rate",
    "🔋 Pil": "🔋 Battery",
    "🌤 Hava": "🌤 Weather",
    "Göstergeler \"saat:dakika yan yana\" yerleşiminde çıkar.": "Widgets appear in the \"hour:minute side by side\" layout.",
    "Tarih: gün/ay": "Date: day/month",
    "Tarih: ay/gün": "Date: month/day",
    "↔ Konum ayarı (öğeleri kaydır)": "↔ Positions (move elements)",
    "Saat (rakamlar)": "Time (digits)",
    "Gün adı": "Day name",
    "Tarih": "Date",
    "1 piksel": "1 pixel",
    "3 piksel": "3 pixels",
    "8 piksel": "8 pixels",
    "kaydırma yok": "no offset",
    "Bu öğeyi sıfırla": "Reset this element",
    "Hepsini sıfırla": "Reset all",
    "Önizle": "Preview",
    "Saate yükle": "Upload to watch",
    "Yükleme 2-4 dakika sürer, bu sırada saat ekranı kapanabilir; panelden ayrılma.": "Upload takes 2–4 minutes and the watch screen may turn off; don't leave the panel.",
    "Kadran bilgisi okunmadı": "Watch face info not read",
    "Kadran bilgisini oku": "Read watch face info",
    "Yükleniyor… %": "Uploading… %",
    "· kadran alanı": "· face storage",
    "MB · yüklü özel kadran:": "MB · installed custom face:",
    "KB · yükleme 2-4 dakika sürer, panelden ayrılma.": "KB · upload takes 2–4 minutes, don't leave the panel.",
    "Bu kadran saate yüklensin mi? Yükleme sırasında saatten uzaklaşma.": "Upload this face to the watch? Stay near the watch during the upload.",
    "✅ Kadran yüklendi. Saatte kadran seçiminden özel kadranı seç.": "✅ Face uploaded. Pick the custom face in the watch's face selection.",
    "❌ Yükleme tamamlanamadı (saat geçici olarak varsayılan kadrana döner). Tekrar \"Saate yükle\"ye bas.":
      "❌ Upload didn't finish (the watch falls back to its default face for now). Press \"Upload to watch\" again.",
    // Huawei tab
    "Pili yenile": "Refresh battery",
    "Bugün": "Today",
    "eşitlenmedi": "not synced",
    "eşitlendi": "synced",
    "eşitleniyor…": "syncing…",
    "Eşitle": "Sync",
    "hedef": "goal",
    "adım · hedef": "steps · goal",
    "adım": "steps",
    "Kalori": "Calories",
    "Mesafe": "Distance",
    "Saatlik adımlar": "Steps per hour",
    "Canlı ölç": "Measure live",
    "Grafik: son 24 saatte saatin kaydettiği nabızlar. Canlı ölçümde saat bileğinde olmalı.": "Chart: heart rates recorded by the watch in the last 24 hours. Wear the watch for live measuring.",
    "Uyku": "Sleep",
    "Derin": "Deep",
    "Hafif": "Light",
    "Son 7 gün": "Last 7 days",
    "Günlük ortalama": "Daily average",
    "Kayıt yok": "No records",
    "Şehir Haylou sekmesindeki hava durumu kartından değişir; ikisi aynı şehri kullanır.": "The city is changed in the Haylou tab's weather card; both use the same city.",
    "Saati bul · Müzik": "Find watch · Music",
    "Saatte \"telefonu bul\" dersen bu panel çalar. Saatin müzik ekranındaki tuşlar bilgisayardaki müziği kontrol eder": "\"Find phone\" on the watch makes this panel ring. The buttons on the watch's music screen control the music on this PC",
    "(Haylou sekmesindeki \"müzik ve ses kontrolü\" ayarına bağlı).": "(depends on the \"music and volume control\" setting in the Haylou tab).",
    "Kadranlar": "Watch faces",
    "\"Saatten oku\" ile saatteki kadranları listele, birine dokunup etkinleştir.": "Use \"Read from watch\" to list the faces on the watch, tap one to activate it.",
    "Kadran bulunamadı": "No watch face found",
    "· hazır": "· ready",
    "kadranı etkin": "face is active",
    "Huawei Health'teki ayarlar": "Settings from Huawei Health",
    "Bileği kaldırınca ekranı aç": "Raise wrist to wake",
    "Bileği çevirince bilgi değiştir": "Rotate wrist to switch info",
    "24 saat biçimi": "24-hour format",
    "Takıldığı kol": "Worn on",
    "Sol": "Left",
    "Sağ": "Right",
    "Sağlık izleme": "Health monitoring",
    "Otomatik nabız ölçümü": "Automatic heart rate",
    "Sürekli nabız (daha çok pil)": "Continuous heart rate (more battery)",
    "Otomatik SpO₂ ölçümü": "Automatic SpO₂",
    "Düşük SpO₂ uyarısı (%)": "Low SpO₂ alert (%)",
    "TruSleep (gelişmiş uyku)": "TruSleep (advanced sleep)",
    "Uykuda solunum takibi": "Breathing during sleep",
    "Otomatik stres ölçümü yalnızca kapatılabilir (açmak için Huawei'nin kalibrasyonu gerekir).": "Automatic stress can only be turned off (turning it on needs Huawei's calibration).",
    "Başlangıç": "Start",
    "Bitiş": "End",
    "Hareketsizlik uyarısı": "Inactivity reminder",
    "Profil ve hedef": "Profile and goal",
    "Doğum tarihi": "Date of birth",
    "Saatte kurulu alarmları gösterir (panel alarm kurmaz).": "Shows the alarms set on the watch (the panel doesn't set alarms).",
    "Panel": "Panel",
    "Hava durumunu 3 saatte bir gönder": "Send weather every 3 hours",
    "Adım/uyku verisini otomatik eşitle": "Sync step/sleep data automatically",
    "Saatteki adım, nabız ve uyku kayıtlarını çeker": "Fetches step, heart rate and sleep records from the watch",
    "Saat Windows Bluetooth'ta eşleşmiş olmalı. Eşleşme anahtarı huawei_state.json dosyasında.": "The watch must be paired in Windows Bluetooth. The pairing key is in huawei_state.json.",
    "Tehlikeli": "Danger",
    "Fabrika ayarlarına döndürmek saatteki tüm verileri ve bu bilgisayarla eşleşmeyi siler.": "A factory reset deletes all data on the watch and the pairing with this PC.",
    "Fabrika ayarlarına döndür": "Factory reset",
    "Bluetooth trafiği ve olaylar": "Bluetooth traffic and events",
    "Saat seni arıyor!": "The watch is looking for you!",
    "Buldum, sustur": "Found it, stop",
    "· canlı": "· live",
    // toasts and dialogs
    "Panel kapalı. Masaüstündeki \"Saat Paneli.bat\" ile tekrar aç.": "Panel is off. Start it again with \"Saat Paneli.bat\".",
    "gönderildi": "sent",
    "📸 Saatten deklanşör": "📸 Shutter from the watch",
    "Eşleşme:": "Pairing:",
    "Saatin ekranındaki onaya dokun!": "Tap the confirmation on the watch screen!",
    "Saate bağlandı": "Connected to the watch",
    "Bağlantı kesildi, saat artık telefona bağlanabilir": "Disconnected, the watch can now connect to the phone",
    "Panel kapatılsın mı? Saat bağlantısı da kesilir.": "Close the panel? The watch connection will be closed too.",
    "Panel kapatıldı 👋": "Panel closed 👋",
    "Bu sekmeyi kapatabilirsin. Tekrar açmak için masaüstündeki \"Saat Paneli.bat\".": "You can close this tab. To open it again, run \"Saat Paneli.bat\".",
    "Saat ayarlandı:": "Time set:",
    "Saat cevap vermedi": "The watch didn't answer",
    "Nabız ölçümü başladı. Saat bileğinde olmalı.": "Heart rate measurement started. Wear the watch.",
    "Sonuç bulunamadı": "No results",
    "Saate uygulandı:": "Applied to the watch:",
    ", rahatsız etmeyin": ", do not disturb",
    "Saat titriyor 📳": "The watch is vibrating 📳",
    "Saat kapatılacak. Onaylamak için EVET yaz.": "The watch will power off. Type YES to confirm.",
    "Saat kapatılıyor": "Powering off the watch",
    "DİKKAT: Saat fabrika ayarlarına dönecek, içindeki tüm veriler silinecek.\nOnaylamak için EVET yaz.": "WARNING: The watch will be factory reset and all its data deleted.\nType YES to confirm.",
    "Fabrika ayarlarına dönülüyor": "Factory resetting",
    "Bu saat bu özelliği desteklemiyor": "This watch doesn't support this feature",
    "Huawei saate uygulandı:": "Applied to the Huawei:",
    "Huawei bağlantısı kesildi": "Huawei disconnected",
    "Huawei saat ayarlandı:": "Huawei time set:",
    "Huawei verileri eşitlendi": "Huawei data synced",
    "Canlı nabız başladı, saat bileğinde olmalı": "Live heart rate started, wear the watch",
    "DİKKAT: Huawei saat fabrika ayarlarına dönecek, tüm veriler ve bu bilgisayarla eşleşme silinecek.\nOnaylamak için EVET yaz.":
      "WARNING: The Huawei will be factory reset; all data and the pairing with this PC will be deleted.\nType YES to confirm.",
    "Huawei saat fabrika ayarlarına dönüyor": "Factory resetting the Huawei",
    // messages from the server
    "Huawei saat bağlı değil": "Huawei watch not connected",
    "Huawei saate bağlandı, saat ayarlandı": "Connected to the Huawei, time set",
    "Huawei veri eşitleme:": "Huawei data sync:",
    "Mesaj boş": "Message is empty",
    "Kadran yüklendi 🎨": "Watch face uploaded 🎨",
    "Bilinmeyen ayar bölümü": "Unknown settings section",
    "Saat ayarı onaylamadı (kaydedildi, tekrar dene)": "The watch didn't confirm the setting (saved, try again)",
    "Bilinmeyen işlem": "Unknown action",
    "Bu saat bu ayarları desteklemiyor (kaydedildi)": "This watch doesn't support these settings (saved)",
    "saatte onaylandı": "confirmed on the watch",
    "Bağlanılamadı:": "Couldn't connect:",
    "Saat bulunamadı. Ekranını aç ve telefonun Bluetooth'unu kapat.": "Watch not found. Turn its screen on and turn off the phone's Bluetooth.",
    "bağlantı kurulurken koptu": "dropped while connecting",
    "Bağlantı koptu": "Connection lost",
    "Saat bağlı değil": "Watch not connected",
    "Saat eşleşmeye cevap vermedi": "The watch didn't answer the pairing",
    "Eşleşme saatte iptal edildi": "Pairing was cancelled on the watch",
    "Saat eşleşmeyi reddetti (kod": "The watch refused pairing (code",
    "). Başka bir uygulamaya bağlı olabilir.": "). It may be connected to another app.",
    "Saat bildirimi onaylamadı": "The watch didn't confirm the notification",
    "Adım verisi alınamadı": "Couldn't get step data",
    "Saat hava durumunu onaylamadı": "The watch didn't confirm the weather",
    "Ayarlar okunamadı": "Couldn't read the settings",
    "Kadran dosyası 1 MB'tan büyük": "Watch face file is larger than 1 MB",
    "Saat kadran yüklemeye hazırlanamadı": "The watch couldn't get ready for the upload",
    "Aktarım kesildi (": "Transfer interrupted (",
    "), baştan deneniyor (": "), retrying from the start (",
    "Kadran aktarımı": "Face transfer",
    "Saati bilgisayara yaklaştırıp tekrar dene.": "Bring the watch closer to the PC and try again.",
    "Saat yükleme sonucunu bildirmedi": "The watch didn't report the upload result",
    "dosya doğrulaması (checksum) hatalı": "file checksum is wrong",
    "dosya çok büyük": "file too large",
    "Saat kadranı reddetti:": "The watch refused the face:",
    "Kadran bilgisi alınamadı": "Couldn't get watch face info",
    "saate ulaşılamadı (": "couldn't reach the watch (",
    "). Saat açık ve yakında mı?": "). Is the watch on and nearby?",
    "saat bağlı değil": "watch not connected",
    "saat bağlantısı koptu": "watch connection lost",
    "saat yanıt vermedi (": "the watch didn't answer (",
    "saat hata kodu döndü": "the watch returned an error code",
    "Saat başka bir telefona bağlı olabilir.": "The watch may be connected to another phone.",
    "Huawei: saatin ekranında onay çıkarsa ✓ dokun": "Huawei: tap ✓ if the watch asks",
    "yanıt vermedi": "didn't answer",
    "bilek kaldırma": "raise to wake",
    "bilek çevirme": "wrist rotation",
    "takıldığı kol": "worn on",
    "saat biçimi": "time format",
    "rahatsız etmeyin": "do not disturb",
    "sürekli nabız": "continuous heart rate",
    "otomatik nabız": "automatic heart rate",
    "nabız uyarısı": "heart rate alert",
    "SpO2 uyarısı": "SpO2 alert",
    "stres kapalı": "stress off",
    "hareketsizlik uyarısı": "inactivity reminder",
    "adım hedefi": "step goal",
    "bilinmeyen ayar bölümü": "unknown settings section",
    "bildirim sınırı": "notification limit",
    // short day names
    "Pzt": "Mon", "Sal": "Tue", "Çar": "Wed", "Per": "Thu", "Cum": "Fri", "Cmt": "Sat", "Paz": "Sun",
  };

  /** Pieces this short, or listed here, are translated only when they are the whole text. */
  const MIN_FRAG = 4;
  const WHOLE_ONLY = new Set(["Saat", "Pil", "Açık", "Ara", "Her", "Dil", "Yaş", "Mil", "Sol", "Sağ", "Adım", "Hava", "Tarih",
    "Kadran", "Genel", "Birim", "Uyku", "Derin", "Hafif", "Nabız", "Profil", "Panel", "Kaydet", "Gönder", "Durdur", "Saatler",
    "Bağlı", "bağlı", "hedef", "adım", "gönderildi", "Uygula", "Eşitle"]);

  const keys = Object.keys(TR_EN).filter(k => k.trim().length >= MIN_FRAG && !WHOLE_ONLY.has(k.trim()))
    .sort((a, b) => b.length - a.length);
  const esc = s => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const isWord = c => /[\p{L}\p{N}]/u.test(c);
  const FRAG = new RegExp(keys.map(k =>
    (isWord(k[0]) ? "(?<![\\p{L}\\p{N}])" : "") + esc(k) + (isWord(k[k.length - 1]) ? "(?![\\p{L}\\p{N}])" : "")).join("|"), "gu");
  // whole words inside longer texts (numbers around them)
  const WORDS = [[/(?<![\p{L}])adım(?![\p{L}])/gu, "steps"], [/(?<![\p{L}])hedef(?![\p{L}])/gu, "goal"],
                 [/(?<![\p{L}])bağlı(?![\p{L}])/gu, "connected"], [/(?<![\p{L}])Pil(?![\p{L}])/gu, "Battery"]];

  let lang = localStorage.getItem("lang") || ((navigator.language || "").toLowerCase().startsWith("tr") ? "tr" : "en");
  const cache = new Map();

  function t(s) {
    if (lang !== "en" || !s) return s;
    if (cache.has(s)) return cache.get(s);
    let out;
    const trimmed = s.trim();
    if (Object.prototype.hasOwnProperty.call(TR_EN, trimmed)) out = s.replace(trimmed, TR_EN[trimmed]);
    else {
      out = s.replace(FRAG, m => TR_EN[m] ?? m);
      for (const [re, en] of WORDS) out = out.replace(re, en);
    }
    if (cache.size > 5000) cache.clear();
    cache.set(s, out);
    return out;
  }

  // ---- DOM ----
  const ORIG = new WeakMap();      // text node / element → original Turkish text (so TR can be restored)
  const MINE = new WeakMap();      // text node → the text we last wrote
  const ATTRS = ["placeholder", "title"];
  const skip = n => { const e = n.nodeType === 1 ? n : n.parentElement; return !e || e.closest("script,style,#log,[data-noi18n]"); };

  function doText(n) {
    if (skip(n)) return;
    const cur = n.nodeValue;
    if (MINE.get(n) === cur) return;          // our own write
    ORIG.set(n, cur);                         // the page wrote a new Turkish text
    const out = t(cur);
    MINE.set(n, out);
    if (out !== cur) n.nodeValue = out;
  }
  function doAttrs(e) {
    if (skip(e)) return;
    for (const a of ATTRS) {
      if (!e.hasAttribute(a)) continue;
      const cur = e.getAttribute(a), key = "__i18n_" + a;
      if (e[key] && e[key].out === cur) continue;
      const out = t(cur);
      e[key] = {orig: cur, out};
      if (out !== cur) e.setAttribute(a, out);
    }
  }
  function walk(root) {
    if (root.nodeType === 3) { doText(root); return; }
    if (root.nodeType !== 1) return;
    doAttrs(root);
    const tw = document.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
    let n;
    while ((n = tw.nextNode())) n.nodeType === 3 ? doText(n) : doAttrs(n);
  }
  function restore(root) {
    const tw = document.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
    let n;
    while ((n = tw.nextNode())) {
      if (n.nodeType === 3) {
        if (ORIG.has(n) && MINE.get(n) === n.nodeValue) n.nodeValue = ORIG.get(n);
        MINE.delete(n);
      } else for (const a of ATTRS) {
        const k = n["__i18n_" + a];
        if (k && n.getAttribute(a) === k.out) { n.setAttribute(a, k.orig); n["__i18n_" + a] = null; }
      }
    }
  }

  const obs = new MutationObserver(list => {
    if (lang !== "en") return;
    for (const m of list) {
      if (m.type === "characterData") doText(m.target);
      else if (m.type === "attributes") doAttrs(m.target);
      else m.addedNodes.forEach(walk);
    }
  });

  // dialogs: translated text; "YES" counts as the Turkish confirmation word
  const _alert = window.alert.bind(window), _confirm = window.confirm.bind(window), _prompt = window.prompt.bind(window);
  window.alert = m => _alert(t(String(m)));
  window.confirm = m => _confirm(t(String(m)));
  window.prompt = (m, d) => {
    const r = _prompt(t(String(m)), d);
    return lang === "en" && r != null && r.trim().toUpperCase() === "YES" ? "EVET" : r;
  };

  /** Locale for dates and numbers on the page. */
  window.uiLocale = () => (lang === "en" ? "en-GB" : "tr");

  function apply() {
    document.documentElement.lang = lang;
    document.title = lang === "en" ? "wristbridge" : "Saat Paneli";
    const b = document.getElementById("btnLang");
    if (b) b.textContent = lang === "en" ? "TR" : "EN";
    if (b) b.title = lang === "en" ? "Türkçe'ye geç" : "Switch to English";
    if (lang === "en") walk(document.body); else restore(document.body);
  }

  window.setLang = l => { lang = l; localStorage.setItem("lang", l); cache.clear(); apply(); };

  function start() {
    obs.observe(document.body, {subtree: true, childList: true, characterData: true, attributes: true, attributeFilter: ATTRS});
    const b = document.getElementById("btnLang");
    if (b) b.onclick = () => window.setLang(lang === "en" ? "tr" : "en");
    apply();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start); else start();
})();
