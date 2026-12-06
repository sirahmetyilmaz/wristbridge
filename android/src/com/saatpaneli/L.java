package com.saatpaneli;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * UI language. The app is written in Turkish; in English mode every text on screen
 * (views, dialogs, toasts) is passed through {@link #t}, which looks the Turkish text up
 * in {@link #TR_EN}. Texts glued together from several pieces are translated piece by piece.
 * The Log tab stays as it is (developer output).
 */
final class L {
    static boolean en;

    /** Reads the saved language. A fresh install follows the phone's language; an existing install stays Turkish. */
    static void init(Context c) {
        String v = St.s(c, "lang", "");
        if (v.isEmpty()) {
            boolean existing = St.on(c, "watch_chosen", false);
            v = existing || "tr".equals(Locale.getDefault().getLanguage()) ? "tr" : "en";
            St.set(c, "lang", v);
        }
        en = "en".equals(v);
    }

    static void set(Context c, boolean english) {
        St.set(c, "lang", english ? "en" : "tr");
        en = english;
    }

    // ---------------- translation ----------------
    private static final Map<String, String> EXACT = new HashMap<>();
    private static final Map<String, String> FRAG = new HashMap<>();
    private static Pattern fragPattern;
    private static final Map<String, String> cache = new HashMap<>();

    static synchronized String t(CharSequence cs) {
        if (cs == null) return null;
        String s = cs.toString();
        if (!en || s.isEmpty()) return s;
        String hit = cache.get(s);
        if (hit != null) return hit;
        String out = translate(s);
        if (cache.size() > 3000) cache.clear();
        cache.put(s, out);
        return out;
    }

    private static String translate(String s) {
        String x = EXACT.get(s);
        if (x != null) return x;
        String trimmed = s.trim();
        if (!trimmed.isEmpty() && trimmed.length() != s.length()) {
            x = EXACT.get(trimmed);
            if (x != null) {
                int a = s.indexOf(trimmed);
                return s.substring(0, a) + x + s.substring(a + trimmed.length());
            }
        }
        for (int i = 0; i < RULES.length; i++) s = RULES[i].matcher(s).replaceAll(RULE_TO[i]);
        Matcher m = pattern().matcher(s);
        StringBuffer sb = null;
        while (m.find()) {
            if (sb == null) sb = new StringBuffer();
            String rep = FRAG.get(m.group());
            m.appendReplacement(sb, Matcher.quoteReplacement(rep == null ? m.group() : rep));
        }
        if (sb == null) return s;
        m.appendTail(sb);
        return sb.toString();
    }

    /** One pass over all pieces, longest first, so an English result is never translated again. */
    private static synchronized Pattern pattern() {
        if (fragPattern != null) return fragPattern;
        List<String> keys = new ArrayList<>(FRAG.keySet());
        Collections.sort(keys, (a, b) -> b.length() - a.length());
        StringBuilder re = new StringBuilder();
        for (String k : keys) {
            if (re.length() > 0) re.append('|');
            if (Character.isLetterOrDigit(k.charAt(0))) re.append("(?<![\\p{L}\\p{N}])");
            re.append(Pattern.quote(k));
            if (Character.isLetterOrDigit(k.charAt(k.length() - 1))) re.append("(?![\\p{L}\\p{N}])");
        }
        fragPattern = Pattern.compile(re.length() == 0 ? "(?!)" : re.toString());
        return fragPattern;
    }

    // ---------------- applying to views ----------------
    private static final Map<View, Boolean> SKIP = new WeakHashMap<>();
    private static final Map<TextView, String> DONE = new WeakHashMap<>();
    private static final Map<TextView, String> HINTS = new WeakHashMap<>();

    /** Leaves this view (and its children) untranslated. */
    static void skip(View v) { SKIP.put(v, true); }

    /** Translates the window's texts before every frame; only texts that changed are looked at. */
    static void attach(View root) {
        root.getViewTreeObserver().addOnPreDrawListener(() -> !en || !walk(root));
    }

    /** @return true if a text was changed (the frame is then redrawn with the new layout) */
    private static boolean walk(View v) {
        if (SKIP.containsKey(v)) return false;
        boolean changed = false;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) changed |= walk(g.getChildAt(i));
        }
        if (!(v instanceof TextView)) return changed;
        TextView tv = (TextView) v;
        CharSequence hint = tv.getHint();
        if (hint != null) {
            String h = hint.toString();
            if (!h.equals(HINTS.get(tv))) {
                String tr = t(h);
                if (!tr.equals(h)) { tv.setHint(tr); changed = true; }
                HINTS.put(tv, tr);
            }
        }
        if (tv instanceof EditText) return changed;   // never touch what the user typed
        CharSequence cur = tv.getText();
        if (cur == null || cur.length() == 0) return changed;
        String s = cur.toString();
        if (s.equals(DONE.get(tv))) return changed;
        String tr = t(s);
        if (!tr.equals(s)) {
            tv.setText(cur instanceof Spanned ? keepSpans((Spanned) cur, tr) : tr);
            changed = true;
        }
        DONE.put(tv, tr);
        return changed;
    }

    /** Keeps the spans that sit in the unchanged start of the text (e.g. a coloured status dot). */
    private static CharSequence keepSpans(Spanned src, String tr) {
        int same = 0, n = Math.min(src.length(), tr.length());
        while (same < n && src.charAt(same) == tr.charAt(same)) same++;
        SpannableStringBuilder sb = new SpannableStringBuilder(tr);
        for (Object span : src.getSpans(0, src.length(), Object.class)) {
            int a = src.getSpanStart(span), b = src.getSpanEnd(span);
            if (b <= same) sb.setSpan(span, a, b, src.getSpanFlags(span));
        }
        return sb;
    }

    static String[] all(String[] in) {
        if (!en) return in;
        String[] out = new String[in.length];
        for (int i = 0; i < in.length; i++) out[i] = t(in[i]);
        return out;
    }

    /** AlertDialog.Builder that translates its texts and the views put into it. */
    static final class Dlg extends AlertDialog.Builder {
        Dlg(Context c) { super(c); }
        @Override public Dlg setTitle(CharSequence s) { super.setTitle(t(s)); return this; }
        @Override public Dlg setMessage(CharSequence s) { super.setMessage(t(s)); return this; }
        @Override public Dlg setPositiveButton(CharSequence s, DialogInterface.OnClickListener l) { super.setPositiveButton(t(s), l); return this; }
        @Override public Dlg setNegativeButton(CharSequence s, DialogInterface.OnClickListener l) { super.setNegativeButton(t(s), l); return this; }
        @Override public Dlg setNeutralButton(CharSequence s, DialogInterface.OnClickListener l) { super.setNeutralButton(t(s), l); return this; }
        @Override public Dlg setView(View v) { super.setView(v); return this; }
        @Override public Dlg setItems(CharSequence[] items, DialogInterface.OnClickListener l) {
            CharSequence[] x = new CharSequence[items.length];
            for (int i = 0; i < items.length; i++) x[i] = t(items[i]);
            super.setItems(x, l);
            return this;
        }
        @Override public AlertDialog show() {
            AlertDialog d = super.show();
            if (d.getWindow() != null) attach(d.getWindow().getDecorView());
            return d;
        }
    }

    /** Texts with numbers inside, and words that mean different things in different places. */
    private static final Pattern[] RULES = {
            Pattern.compile("(\\d+) sa (\\d+) dk"),
            Pattern.compile("%(\\d+)"),
            Pattern.compile("(?<![\\p{L}])Pil (\\d+%)"), Pattern.compile("(?<![\\p{L}])pil (\\d+%)"),
            Pattern.compile("(°C, )kapalı"), Pattern.compile("(°C, )açık"), Pattern.compile("(°C, )az bulutlu"),
            Pattern.compile("(°C, )yağmurlu"), Pattern.compile("(°C, )karlı"), Pattern.compile("(°C, )kar sağanağı"),
            Pattern.compile("(°C, )sağanak"), Pattern.compile("(°C, )fırtınalı"), Pattern.compile("(°C, )sisli"),
    };
    private static final String[] RULE_TO = {
            "$1 h $2 min",
            "$1%",
            "Battery $1", "battery $1",
            "$1overcast", "$1clear", "$1partly cloudy",
            "$1rainy", "$1snowy", "$1snow showers",
            "$1showers", "$1stormy", "$1foggy",
    };

    // ---------------- dictionary (Turkish → English) ----------------
    /** Pieces shorter than this, or listed here, are only translated when they are the whole text. */
    private static final int MIN_FRAG = 4;
    private static final String[] WHOLE_ONLY = {"Saat", "Kapalı", "Açık", "Seç", "Oku", "Yaz", "Ara", "Sil", "Aç", "Ad", "Alt", "Üst",
            "Yok", "Pil", "Tema", "Tarih", "Liste", "Mesaj", "Başlık", "Telefon", "Arama", "Alarm", "Nabız", "Uyku", "Adım", "Kalori",
            "Hareket", "Dil", "Yaş", "Genel", "Tamam", "Kaydet", "Yükle", "Eşle", "Bitiş", "Tekrar", "Zaman", "Enlem", "Boylam",
            "Ay", "Renk", "Boyut", "Uzunluk", "Kalın", "İnce", "Hafif", "Klasik", "Daktilo",
            "Süs", "Yazı", "Gölge", "Galeri", "Neon", "Tasarla", "Tasarım"};

    private static final String[] TR_EN = {
            // header, tabs, status
            "Bağlan", "Connect",
            "Kapat", "Close",
            "Servis açık", "Service on",
            "Servis kapalı", "Service off",
            "saat yakına gelince bağlanır", "connects when the watch is nearby",
            "uygulama açıkken bağlanır", "connects while the app is open",
            "Ayarlar", "Settings",
            "Günlük", "Log",
            "bağlı", "connected",
            "bağlanıyor", "connecting",
            "bağlanamadı", "connection failed",
            "kapalı", "off",
            "Bağlı", "Connected",
            "Kendi fotoğrafım", "My photo",
            "Gece Mavisi", "Midnight Blue",
            "Karbon Spor", "Carbon Sport",
            "Gün Batımı", "Sunset",
            "Minimal (siyah)", "Minimal (black)",
            "Bağlanıyor", "Connecting",
            "Bağlanamadı", "Connection failed",
            "Pil %", "Battery %",
            "Pil", "Battery",
            // background
            "Arka planda çalışma", "Run in the background",
            "Açık · arka planda kapanmaz", "On · keeps running in the background",
            "Kapalı · pil tasarrufu uygulanıyor", "Off · battery saving applies",
            "Telefon uygulamayı uyutmaz; bildirim ve aramalar saate gecikmeden gider. Biraz daha pil harcayabilir.",
            "The phone won't put the app to sleep; notifications and calls reach the watch without delay. May use a little more battery.",
            "Telefon uzun süre sonra uygulamayı uyutabilir; bildirimler gecikebilir veya gelmeyebilir.",
            "The phone may put the app to sleep after a while; notifications can be late or missing.",
            "Arka plan iznini kapat", "Turn off background permission",
            "Android bunu uygulamanın kendisinin kapatmasına izin vermiyor.\n\nAçılacak listede üstten \"Tümü\"nü seç, \"Wristfree\"ye dokun ve \"Optimize et\"i seç. Geri döndüğünde burası kendiliğinden güncellenir.",
            "Android doesn't let an app turn this off by itself.\n\nIn the list that opens, choose \"All\" at the top, tap \"Wristfree\" and pick \"Optimize\". This page updates by itself when you come back.",
            "Ayarları aç", "Open settings",
            "Ayar açılamadı", "Couldn't open settings",
            "Vazgeç", "Cancel",
            "Samsung ayrıca Ayarlar › Pil › Arka plan kullanım sınırları'nda uygulamayı \"Hiç uyumayan uygulamalar\"a ekleyebilir.",
            "On Samsung you can also add the app to \"Never sleeping apps\" under Settings › Battery › Background usage limits.",
            // watch choice
            "Huawei · dikdörtgen ekran", "Huawei · rectangular screen",
            "Haylou · yuvarlak ekran", "Haylou · round screen",
            "Hangi saatleri kullanıyorsun?", "Which watches do you use?",
            "Uygulama yalnızca seçtiğin saatleri gösterir. İstediğin zaman Ayarlar'dan değiştirebilirsin.",
            "The app shows only the watches you pick. You can change this any time in Settings.",
            "İkisiyle devam et", "Continue with both",
            "Huawei ile devam et", "Continue with Huawei",
            "Haylou ile devam et", "Continue with Haylou",
            "Bir saat seç", "Pick a watch",
            // permissions
            "Bazı arama izinleri verilmedi – aramalar saate tam iletilemeyebilir (Ayarlar > Uygulamalar'dan açılabilir)",
            "Some call permissions were denied – calls may not fully reach the watch (enable them in Settings > Apps)",
            "Arama izinleri tamam", "Call permissions granted",
            "Konum izni verilmedi – konum elle girilir", "Location permission denied – enter the location by hand",
            "Rehber izni verilmedi – tek tek seçmek için 'Tek kişi' kullan", "Contacts permission denied – use 'One contact' to pick one by one",
            "Bluetooth izni olmadan saatlere bağlanılamaz", "Can't connect to the watches without Bluetooth permission",
            // Huawei tab
            "Model bilgisi bağlanınca gelir", "Model info appears once connected",
            "Bağlantıyı kes", "Disconnect",
            "Saati eşitle", "Sync time",
            "Huawei saati eşitlendi", "Huawei time synced",
            "Pili oku", "Read battery",
            "Huawei pil %", "Huawei battery %",
            "Bugün", "Today",
            "— adım", "— steps",
            "adım", "steps",
            "hedef", "goal",
            "Bağlanınca güncellenir", "Updates once connected",
            "Saatlik adımlar", "Steps per hour",
            "Son 7 gün", "Last 7 days",
            "Son nabız", "Last heart rate",
            "Bugün en düşük / yüksek", "Today's low / high",
            "Dinlenme nabzı", "Resting heart rate",
            "Son SpO2", "Last SpO2",
            "Uyku", "Sleep",
            "Uyku evreleri", "Sleep stages",
            "derin", "deep",
            "hafif", "light",
            "Son senkron: ", "Last sync: ",
            "Yenile", "Refresh",
            "Geçmişi çek", "Fetch history",
            "Geçmiş okunuyor…", "Reading history…",
            "Geçmiş güncellendi", "History updated",
            "Hızlı işlemler", "Quick actions",
            "Canlı nabız", "Live heart rate",
            "  · ölçülüyor", "  · measuring",
            "Ölçülüyor… saati sabit tut", "Measuring… keep the watch still",
            "Kapalı", "Off",
            "Başlat", "Start",
            "Durdur", "Stop",
            "Saati bul", "Find watch",
            "Saat titrer", "The watch vibrates",
            "Titret", "Vibrate",
            "Hava durumu", "Weather",
            "Henüz gönderilmedi", "Not sent yet",
            "Şimdi gönder", "Send now",
            "Huawei bağlı değil", "Huawei not connected",
            "Saatteki içerik", "On the watch",
            "Rehber (favori kişiler)", "Contacts (favorites)",
            "Liste boş", "List is empty",
            " kişi", " contacts",
            "Kişi ekle, sonra Saate gönder.", "Add contacts, then Send to watch.",
            "Rehberden seç", "Pick from contacts",
            "Tek kişi", "One contact",
            "Rehber açılamadı", "Couldn't open contacts",
            "Temizle", "Clear",
            "Saate gönder", "Send to watch",
            " kişi gönderildi", " contacts sent",
            "Alarmlar", "Alarms",
            "Okumak için aç", "Open to read",
            " alarm", " alarms",
            "Oku ile saattekileri getir, düzenle, Saate yaz. En fazla 5 alarm.", "Use Read to load the watch's alarms, edit them, then Write to watch. Up to 5 alarms.",
            "Oku", "Read",
            " alarm okundu", " alarms read",
            "Alarm ekle", "Add alarm",
            "En fazla 5 alarm", "Up to 5 alarms",
            "Saate yaz", "Write to watch",
            "Alarmlar saate yazılsın mı?", "Write alarms to the watch?",
            "Saatteki alarmların yerine bu liste (", "This list (",
            " alarm) yazılır.", " alarms) replaces the alarms on the watch.",
            "Yaz", "Write",
            "Bu saat alarm yazmayı desteklemiyor", "This watch doesn't support writing alarms",
            "Saate yazıldı: ", "Written to watch: ",
            "Kadranlar", "Watch faces",
            "Listelemek için aç", "Open to list",
            "Seçili: ", "Selected: ",
            " kadran", " faces",
            "Listeyi getir'e dokun.", "Tap Load list.",
            "Seç", "Select",
            "Kadran değişti", "Watch face changed",
            "Listeyi getir", "Load list",
            "Dosyadan kadran (.hwt)", "Watch face from file (.hwt)",
            "Hazır Huawei kadran dosyası yükle", "Install a ready-made Huawei watch face file",
            "Dosyadan kadran yükle (.hwt)", "Install watch face from file (.hwt)",
            "Huawei'nin resmi Theme Studio aracıyla yaptığın ya da güvendiğin bir yerden aldığın .hwt dosyasını seç. ",
            "Pick a .hwt file made with Huawei's official Theme Studio or taken from a source you trust. ",
            "Dosya yalnızca okunur, içinden hiçbir şey çalıştırılmaz; ekran boyutu saate uymazsa yüklenmez.",
            "The file is only read, nothing in it is run; it is refused if its screen size doesn't match the watch.",
            "Dosya seç ve yükle", "Choose file and install",
            "Huawei kadran dosyası (.hwt)", "Huawei watch face file (.hwt)",
            "Dosya seçici açılamadı", "Couldn't open the file picker",
            "Kendi kadranını tasarla", "Design your own face",
            "Kadranı uygulama kendisi üretir: saat, dakika, gün ve tarih senin seçtiğin yerde ve renkte olur. Saatin kadran listesine ayrı bir kadran olarak eklenir.",
            "The app builds the face itself: hours, minutes, weekday and date go where you put them, in your colours. It is added to the watch's face list as a separate face.",
            "Fotoğraflı kadran daha büyük olur, yüklemesi daha uzun sürer.", "A photo face is bigger and takes longer to upload.",
            "Dakika rengi", "Minute colour",
            "Rakam boyutu", "Digit size",
            "Temanın rengi", "Theme colour",
            "Camgöbeği", "Cyan",
            "Turuncu", "Orange",
            "Yeşil", "Green",
            "Pembe", "Pink",
            "Sarı", "Yellow",
            "Beyaz", "White",
            "Büyük", "Large",
            "Orta", "Medium",
            "Düz renk", "Plain colour",
            "Renk geçişi", "Colour gradient",
            "Arka plan rengi", "Background colour",
            "Üstteki renk", "Top colour",
            "Alttaki renk", "Bottom colour",
            "Yazı tipi", "Font",
            "Dar kalın", "Condensed bold",
            "Kalın", "Heavy",
            "İnce", "Thin",
            "Hafif", "Light",
            "Klasik", "Classic",
            "Daktilo", "Typewriter",
            "Dış çizgili", "Outline",
            "Renk", "Colour",
            "Boyut", "Size",
            "Uzunluk", "Length",
            "Ay", "Month",
            "Ay (deneysel)", "Month (experimental)",
            "Tasarla", "Design",
            "Saattekiler", "On watch",
            "Galeri", "Gallery",
            "Dosyadan", "From file",
            "Saatte yüklü kadranlar. Birine dokunup seçebilirsin.", "Faces installed on the watch. Tap one to select it.",
            "Hazır tasarımlar", "Ready-made designs",
            "Tasarım", "Design",
            "Üst üste", "Stacked",
            "Yan yana", "Side by side",
            "Sola yaslı", "Left aligned",
            "Rakam efekti", "Digit effect",
            "Gölge", "Shadow",
            "Parıltı", "Glow",
            "Süs", "Decoration",
            "İnce çerçeve", "Fine frame",
            "Köşe çizgileri", "Corner marks",
            "Noktalar", "Dots",
            "Çapraz çizgiler", "Diagonal lines",
            "Geçiş rengi (aşağı doğru)", "Fade to (downwards)",
            "İki nokta", "Colon",
            "Kendi yazım", "My text",
            "Yazı", "Text",
            "Baştaki 0'ı gizle", "Hide leading 0",
            "Kadranda yazacak söz (en çok 24 harf)", "Text to show on the face (up to 24 letters)",
            "Kuzey ışığı", "Northern lights",
            "Obsidyen", "Obsidian",
            "Neon", "Neon",
            "Saat rakamları", "Hours",
            "Dakika", "Minutes",
            "Gün ve tarih", "Weekday and date",
            "Çizgi", "Line",
            "Tasarladığın kadran saate yüklenip seçilecek. Saat kabul etmezse hata verir, saatte bir şey değişmez.",
            "Your design will be installed and selected on the watch. If the watch doesn't accept it, it shows an error and nothing changes.",
            "Deneme bildirimi", "Test notification",
            "Saate elle bildirim gönder", "Send a notification to the watch by hand",
            "Başlık", "Title",
            "Telefon", "Phone",
            "Mesaj", "Message",
            "Merhaba!", "Hello!",
            "Gönder", "Send",
            "Gönderildi", "Sent",
            // watch settings
            "Saat ayarları", "Watch settings",
            "Genel", "General",
            "Ekran, dil, kol, birimler", "Screen, language, wrist, units",
            "Bileği kaldırınca ekranı aç", "Raise wrist to wake",
            "Bileği çevirince ekran değiştir", "Rotate wrist to switch screen",
            "24 saat biçimi", "24-hour format",
            "Dil", "Language",
            "Takıldığı kol", "Worn on",
            "Sol", "Left",
            "Sağ", "Right",
            "Metrik birimler (km, kg)", "Metric units (km, kg)",
            "Sıcaklık °C (kapalıysa °F)", "Temperature °C (off = °F)",
            "Telefon bağlantısı kopunca uyar", "Alert when the phone disconnects",
            "Bildirimler ve rahatsız etmeyin", "Notifications and do not disturb",
            "Rahatsız etmeyin ", "Do not disturb ",
            "Rahatsız etmeyin kapalı", "Do not disturb off",
            "Takılı değilken bildirim ekrana gelmesin", "No notifications while not worn",
            "Rahatsız etmeyin (zamanlı)", "Do not disturb (scheduled)",
            "Başlangıç", "Start",
            "Bitiş", "End",
            "Bu sırada bileği kaldırınca ekran açılsın", "Raise wrist to wake during this time",
            "Sağlık ölçümleri", "Health measurements",
            "Nabız, SpO2, uyku, stres", "Heart rate, SpO2, sleep, stress",
            "Otomatik nabız ölçümü", "Automatic heart rate",
            "Nabzı sürekli ölç (daha çok pil)", "Continuous heart rate (more battery)",
            "Yüksek nabız uyarısı", "High heart rate alert",
            "0 = kapalı", "0 = off",
            "Düşük nabız uyarısı", "Low heart rate alert",
            "Otomatik SpO2 ölçümü", "Automatic SpO2",
            "Düşük SpO2 uyarısı (%)", "Low SpO2 alert (%)",
            "TruSleep (gelişmiş uyku)", "TruSleep (advanced sleep)",
            "Uyku solunum farkındalığı", "Sleep breathing awareness",
            "Stres ölçümü", "Stress measurement",
            "Hareketsizlik uyarısı", "Inactivity reminder",
            "Açık · ", "On · ",
            " dk", " min",
            "Açık", "On",
            "Aralık (dakika)", "Interval (minutes)",
            "Sadece hafta içi", "Weekdays only",
            "Profil ve hedef", "Profile and goal",
            " kg · hedef ", " kg · goal ",
            "Boy (cm)", "Height (cm)",
            "Kilo (kg)", "Weight (kg)",
            "Doğum tarihi", "Date of birth",
            "Cinsiyet", "Sex",
            "Erkek", "Male",
            "Kadın", "Female",
            "Günlük adım hedefi", "Daily step goal",
            "Gelişmiş", "Advanced",
            "Yeniden eşleme, fabrika ayarı", "Re-pair, factory reset",
            "Saatteki 'Huawei Sağlık ile eşleştir' ekranı çıkarsa telefonu yeni cihaz olarak tanıt. Veriler silinmez.",
            "If the watch shows 'Pair with Huawei Health', introduce the phone as a new device. No data is deleted.",
            "Telefonu saate yeni cihaz olarak eşle", "Pair the phone as a new device",
            "Yeniden eşleştirilsin mi?", "Pair again?",
            "Telefon saate yeni bir cihaz olarak tanıtılır (saatte onay çıkarsa ✓ dokun). ", "The phone is introduced to the watch as a new device (tap ✓ if the watch asks). ",
            "Bilgisayardaki panel sonraki bağlantısında kendini yeniden eşler. Saatteki veriler silinmez.", "The PC panel re-pairs itself on its next connection. Data on the watch is kept.",
            "Eşle", "Pair",
            "Fabrika ayarı saatteki tüm verileri siler ve eşleşmeyi bozar.", "A factory reset deletes all data on the watch and removes the pairing.",
            "Fabrika ayarlarına döndür", "Factory reset",
            "Huawei saat sıfırlansın mı?", "Reset the Huawei watch?",
            "Sıfırlama komutu gönderildi", "Reset command sent",
            "Her gün", "Every day",
            "Hafta içi", "Weekdays",
            "Hafta sonu", "Weekends",
            "Bir kez", "Once",
            "Alarm ", "Alarm ",
            "Saat", "Time",
            "Ad", "Name",
            "Tekrar", "Repeat",
            "Sil", "Delete",
            "Saate uygula", "Apply to watch",
            "Bu saat bu ayarları desteklemiyor", "This watch doesn't support these settings",
            "Gönderildi: ", "Sent: ",
            // Haylou tab
            "Yazılım bilgisi bağlanınca gelir", "Firmware info appears once connected",
            "Yazılım ", "Firmware ",
            "Haylou saati eşitlendi", "Haylou time synced",
            "Haylou pil %", "Haylou battery %",
            "yürüme ", "walking ",
            "  ·  koşu ", "  ·  running ",
            "Nabız", "Heart rate",
            "Adımları yenile", "Refresh steps",
            "Nabız ölç", "Measure heart rate",
            "Saat ölçüyor…", "The watch is measuring…",
            "Haylou bağlı değil", "Haylou not connected",
            "Biçim, dil, nabız", "Format, language, heart rate",
            "Saat biçimi, birim, dil", "Time format, units, language",
            "Metrik (km)", "Metric (km)",
            "Profil ve ekran", "Profile and screen",
            "Boy, kilo, hedef, ekran, uyarılar", "Height, weight, goal, screen, alerts",
            "Yaş", "Age",
            "Ekran açık kalma (sn)", "Screen-on time (s)",
            "Telefondan uzaklaşınca uyar", "Alert when away from the phone",
            "Saat onaylamadı", "The watch didn't confirm",
            "Öğle arası sessiz", "Quiet at lunchtime",
            "Rahatsız etme", "Do not disturb",
            "Kapatma, fabrika ayarı", "Power off, factory reset",
            "Saati kapat", "Power off watch",
            "Haylou kapatılsın mı?", "Power off the Haylou?",
            "Kapatma komutu gönderildi", "Power-off command sent",
            "Fabrika ayarı", "Factory reset",
            "Haylou sıfırlansın mı?", "Reset the Haylou?",
            // Haylou face designer
            "Dosya boyutu", "File size",
            "önizlemedeki değerler örnek", "values in the preview are samples",
            "Kadran oluşturulamadı: ", "Couldn't build the watch face: ",
            "Kadran tasarla", "Design a watch face",
            " gösterge", " widgets",
            "Bir öğeye dokun, sürükleyerek taşı", "Tap an element, drag to move it",
            "Tema", "Theme",
            "Fotoğraf seç", "Choose photo",
            "Kadran arka planı", "Watch face background",
            "Galeri açılamadı", "Couldn't open the gallery",
            "Tarih sırası", "Date order",
            "Gün/Ay", "Day/Month",
            "Ay/Gün", "Month/Day",
            "Sıfırla", "Reset",
            "varsayılan yerinde", "at default position",
            "Daha fazla gidemez, ekranın kenarı", "Can't go further, edge of the screen",
            "Gösterilecekler", "Show on the face",
            "İşareti kaldırdığın öğe kadranda olmaz. Saat her zaman görünür.", "Unticked elements are left off the face. The time is always shown.",
            "Gün adı", "Day name",
            "Tarih", "Date",
            "Yükleme 1–2 dakika sürer; bu sırada saati telefonun yanında tut. Kadran saatteki özel kadranın yerine geçer.",
            "Upload takes 1–2 minutes; keep the watch next to the phone. It replaces the custom face on the watch.",
            "Varsayılana dön", "Back to default",
            "Saate yükle", "Upload to watch",
            "Kadran Haylou'ya yüklensin mi?", "Upload the face to the Haylou?",
            "Saatteki özel kadranın yerine bu tasarım yüklenecek.", "This design will replace the custom face on the watch.",
            "Yükle", "Upload",
            "Haylou kadranı yüklendi (", "Haylou face uploaded (",
            "Kadran yüklendi", "Watch face uploaded",
            "Resim okunamadı", "Couldn't read the image",
            "Resim okunamadı: ", "Couldn't read the image: ",
            // Huawei Gallery face
            "Kadran tasarla (fotoğraflı)", "Design a watch face (photo)",
            "Saatin kendi Galeri kadranını kullanır: arka planı burada hazırlarız, saati ve tarihi saat kendisi çizer.",
            "Uses the watch's own Gallery face: we prepare the background here, the watch draws the time and date itself.",
            "Saatte canlı göster", "Live preview on watch",
            "Ek bilgi", "Complication",
            "Yok", "None",
            "Adım", "Steps",
            "Kalori", "Calories",
            "Hareket", "Activity",
            "Kalpli adam", "Heart figure",
            "Kronometre", "Stopwatch",
            "Önce bir kez \"Saate yükle\" ile arka planı gönder", "First send the background once with \"Upload to watch\"",
            "canlı önizleme", "live preview",
            "Saatteki arka plan silinmiş, bir kez daha \"Saate yükle\" yap", "The background on the watch was deleted, tap \"Upload to watch\" again",
            "Saat konumu", "Clock position",
            "Saat stili", "Clock style",
            "Bu saatte 1–", "On this watch 1–",
            " arası düzgün çalışıyor", " work properly",
            "Üst", "Top",
            "Alt", "Bottom",
            "Açıkken + / − her değişikliği hemen saatte gösterir (resim tekrar gönderilmez).", "When on, + / − show each change on the watch right away (the image is not re-sent).",
            "Saatin tüm Galeri seçeneklerini oku", "Read all Gallery options from the watch",
            "Galeri seçenekleri", "Gallery options",
            "Okundu · Günlük'te \"Huawei Galeri seçenekleri\" satırına bak", "Read · see the \"Huawei Galeri seçenekleri\" line in the Log",
            "Konum, stil ve ek bilgi saatin Galeri kadranının kendi seçenekleri; saat bunları kendisi çizdiği için gerçek görünüm yalnızca saatte görülür. Canlı göster ile numaraları gezip beğendiğinde bırak.",
            "Position, style and complication are the Gallery face's own options; the watch draws them itself, so the real look is only visible on the watch. Use live preview to step through the numbers and stop when you like it.",
            "Kadran Huawei'ye yüklensin mi?", "Upload the face to the Huawei?",
            "Arka plan saatin Galeri kadranına gönderilip o kadran seçilecek.", "The background will be sent to the watch's Gallery face and that face will be selected.",
            "fotoğraflı kadran", "photo face",
            "Taslak kaydedildi: ", "Draft saved: ",
            "Kaydedilemedi: ", "Couldn't save: ",
            "\" açıldı · saate göndermek için \"Saate yükle\"", "\" opened · tap \"Upload to watch\" to send it",
            "Taslaklarım", "My drafts",
            "Şu anki tasarımı taslak olarak kaydet", "Save the current design as a draft",
            "Taslak adı (ör. Deniz, Spor)", "Draft name (e.g. Sea, Sport)",
            "Taslak kaydet", "Save draft",
            "Kaydet", "Save",
            "Taslak ", "Draft ",
            "Henüz taslak yok. Beğendiğin tasarımı kaydedersen sonra tek dokunuşla geri açarsın.", "No drafts yet. Save a design you like and reopen it later with one tap.",
            " · saat ", " · clock ",
            "üstte", "top",
            " · stil ", " · style ",
            "Aç", "Open",
            "\" silinsin mi?", "\" – delete?",
            "Taslak ve fotoğraf kopyası telefondan silinir. Saattekine dokunulmaz.", "The draft and its photo copy are deleted from the phone. The watch is not touched.",
            // .hwt install
            "Dosya çok büyük", "File too large",
            "Dosya okunamadı: ", "Couldn't read the file: ",
            "Ad: ", "Name: ",
            "\nYapan: ", "\nAuthor: ",
            "\nEkran: ", "\nScreen: ",
            " (bilinmiyor)", " (unknown)",
            "\nBoyut: ", "\nSize: ",
            "\n\nSaate yüklenip seçilecek. Saat bu kadranı kendi listesine ekler.", "\n\nIt will be installed and selected. The watch adds it to its own list.",
            "Huawei'ye kadran yüklensin mi?", "Install the face on the Huawei?",
            "Huawei kadranı yüklendi: ", "Huawei face installed: ",
            // Settings tab
            "Bağlantı", "Connection",
            "Sadece uygulama açıkken", "Only while the app is open",
            "Saat yakına gelince (Android yakınlık algılaması)", "When the watch is nearby (Android presence detection)",
            "Arkada sürekli çalışan servis yok. 'Yakına gelince' modu için saatleri aşağıda bir kez tanıt.",
            "No service runs all the time. For 'nearby' mode, introduce the watches once below.",
            "Uygulama açılınca otomatik bağlan", "Connect automatically when the app opens",
            "Saat aynı anda tek cihaza bağlanır: telefonu kullanırken bilgisayardaki paneli kapat.",
            "A watch connects to one device at a time: close the PC panel while using the phone.",
            "Saatlerim", "My watches",
            "Kullandığın saatlere dokun; yalnızca seçtiklerin görünür ve bağlanır.", "Tap the watches you use; only the selected ones are shown and connected.",
            "En az bir saat seçili kalmalı", "At least one watch must stay selected",
            "Bildirim iletimi", "Notification forwarding",
            "Bildirim erişimi açık", "Notification access on",
            "Bildirim erişimi kapalı", "Notification access off",
            "Bildirim erişimi ayarı", "Notification access setting",
            "İletilecek uygulamalar", "Apps to forward",
            " uygulama seçili", " apps selected",
            "Uygulama ara", "Search apps",
            "Uygulamalar yükleniyor…", "Loading apps…",
            "Saat ve konum", "Time and location",
            "  (elle)", "  (manual)",
            "Konum: ", "Location: ",
            "  (telefondan)", "  (from phone)",
            "  (konum izni yok)", "  (no location permission)",
            "Saati telefondan al", "Take time from the phone",
            "Konumu telefondan al", "Take location from the phone",
            "Hava durumunu saatte bir gönder", "Send weather every hour",
            "Huawei geçmişini saatte bir çek", "Fetch Huawei history every hour",
            "Elle saat ve konum", "Manual time and location",
            "Otomatik kapalıyken kullanılır", "Used when automatic is off",
            "Zaman", "Time",
            "Bu zamanı saatlere gönder", "Send this time to the watches",
            "Şehir (Huawei)", "City (Huawei)",
            "Kısa ad (Haylou)", "Short name (Haylou)",
            "4 harf", "4 letters",
            "Enlem", "Latitude",
            "Boylam", "Longitude",
            "Konumu kaydet", "Save location",
            "Önce 'Konumu telefondan al'ı kapat", "First turn off 'Take location from the phone'",
            "Kaydedildi", "Saved",
            "Saatler ve eşleştirme", "Watches and pairing",
            "Huawei eşleşmiş", "Huawei paired",
            "Huawei eşleşmemiş", "Huawei not paired",
            "Bluetooth eşleşmesi var", "Bluetooth bond exists",
            "Bluetooth eşleşmesi yok – önce eşleştir", "No Bluetooth bond – pair first",
            "Huawei'yi eşleştir", "Pair the Huawei",
            "Bluetooth ayarları", "Bluetooth settings",
            "Haylou adresi: ", "Haylou address: ",
            "ilk bağlantıda aranır", "searched on first connection",
            "Haylou'yu yeniden ara", "Search for the Haylou again",
            "Sonraki bağlantıda aranacak", "Will search on the next connection",
            "Yakınlık tanıtma", "Presence setup",
            "Tanıtılmış saat yok", "No watch introduced",
            "Tanıtılan: ", "Introduced: ",
            "Huawei'yi tanıt", "Introduce the Huawei",
            "Haylou'yu tanıt", "Introduce the Haylou",
            "Panoya kopyala", "Copy to clipboard",
            "Kopyalandı", "Copied",
            "Zaten eşleşmiş", "Already paired",
            "Eşleştirme istendi – telefonda ve saatte onaylayın", "Pairing requested – confirm on the phone and the watch",
            "Eşleştirme başlatılamadı", "Couldn't start pairing",
            "Eşleştirme: ", "Pairing: ",
            "Şimdi 'Saatler ve eşleştirme'den saatleri tanıtın", "Now introduce the watches under 'Watches and pairing'",
            "Huawei aranıyor…", "Searching for the Huawei…",
            "Haylou aranıyor… saatin ekranını açın", "Searching for the Haylou… turn on the watch screen",
            "Onay penceresi açılamadı: ", "Couldn't open the confirmation window: ",
            "Tanıtılamadı: ", "Couldn't introduce: ",
            "Saat tanıtıldı", "Watch introduced",
            "Saatler bağlı değil – bağlanınca gönderilir", "Watches not connected – sent once connected",
            "Huawei saati ayarlandı", "Huawei time set",
            "Haylou saati ayarlandı", "Haylou time set",
            "Dil / Language", "Dil / Language",
            "Uygulamanın dili", "App language",
            // contacts
            "Rehber okunamadı: ", "Couldn't read contacts: ",
            "Rehberde numaralı kişi yok", "No contacts with a number",
            "Ara", "Search",
            " seçili (saat genelde en fazla 10 kişi alır)", " selected (the watch usually takes up to 10)",
            "Saate gidecek kişiler", "Contacts for the watch",
            "Tamam", "OK",
            " kişi seçildi – Saate gönder'e dokun", " contacts selected – tap Send to watch",
            "Kişi okunamadı", "Couldn't read the contact",
            "Numara yok", "No number",
            "Zaten listede", "Already in the list",
            "Liste dolu", "List is full",
            " eklendi", " added",
            "Kişi okunamadı: ", "Couldn't read the contact: ",
            "Gelen arama ekranı (Samsung)", "Incoming call screen (Samsung)",
            "Arama servisi (Android)", "Call service (Android)",
            // confirm
            "Bu işlem geri alınamaz.", "This can't be undone.",
            "Onay için EVET yazın", "Type YES to confirm",
            "İptal edildi (EVET yazılmadı)", "Cancelled (YES was not typed)",
            // service toasts / notification
            "Servis başlatılamadı: ", "Couldn't start the service: ",
            "Saat bağlantısı", "Watch connection",
            "Telefonu bul", "Find phone",
            "Ayarlar'da iki saat de kapalı", "Both watches are turned off in Settings",
            "Huawei: yeni eşleşme başlıyor – saatte onay çıkarsa ✓ dokun", "Huawei: new pairing starting – tap ✓ if the watch asks",
            "Telefon aranıyor", "Finding phone",
            "Saatten başlatıldı. Durdurmak için dokun.", "Started from the watch. Tap to stop.",
            "Müzik yok", "No music",
            "Saat telefonu arıyor", "The watch is looking for the phone",
            "Bilinmeyen numara", "Unknown number",
            "Huawei bağlantısı koptu", "Huawei disconnected",
            "Haylou bağlantısı koptu", "Haylou disconnected",
    };

    static {
        java.util.Set<String> wholeOnly = new java.util.HashSet<>(java.util.Arrays.asList(WHOLE_ONLY));
        for (int i = 0; i + 1 < TR_EN.length; i += 2) {
            String k = TR_EN[i], v = TR_EN[i + 1];
            EXACT.put(k, v);
            if (k.trim().length() >= MIN_FRAG && !wholeOnly.contains(k.trim())) FRAG.put(k, v);
        }
    }
}
