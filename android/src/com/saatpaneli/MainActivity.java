package com.saatpaneli;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.companion.AssociationRequest;
import android.companion.BluetoothDeviceFilter;
import android.companion.BluetoothLeDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

@SuppressLint({"SetTextI18n", "MissingPermission"})
public class MainActivity extends Activity {
    // palette
    static final int BG = 0xFF0B0F14, CARD = 0xFF141A21, CARD2 = 0xFF1B232C, FIELD = 0xFF222B36, LINE = 0xFF27313C,
            TXT = 0xFFE8EEF4, SUB = 0xFF8A97A6, HW = 0xFFE5484D, HL = 0xFF2BB3A3, SET = 0xFF7C83F7,
            OK_C = 0xFF3FB950, WARN = 0xFFD29922, DANGER = 0xFFF85149;
    static final int REQ_PERM = 1, REQ_CDM_HW = 11, REQ_CDM_HL = 12, REQ_CONTACT = 13, REQ_CONTACTS_PERM = 14, REQ_LOC_PERM = 15, REQ_CALL_PERM = 18;
    boolean askingCalls;
    static final int PRIMARY = 0, SECONDARY = 1, DANGER_BTN = 2;

    LinearLayout content, tabs;
    ScrollView scroll;
    String tab;
    final List<Runnable> binders = new ArrayList<>();
    int headBinders = 0;
    int accent = HW;

    // ---------------- lifecycle ----------------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        L.init(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        LinearLayout root = vbox();
        root.setBackgroundColor(BG);

        // header: title, connect / close, one status chip per watch
        LinearLayout head = vbox();
        head.setPadding(dp(18), dp(16), dp(18), dp(6));
        LinearLayout top = hbox();
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("Wristfree", 24, TXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        smallBtn(top, "Bağlan", SET, true, v -> startConn());
        smallBtn(top, "Kapat", SET, false, v -> {
            WatchService.send(this, "stop", null);
            finishAndRemoveTask();
        });
        head.addView(top);
        LinearLayout chips = hbox();
        chips.setPadding(0, dp(12), 0, 0);
        head.addView(chips);
        hwChip = chip(chips, "Huawei", () -> St.hwState, () -> St.hwBattery);
        hlChip = chip(chips, "Haylou", () -> St.hlState, () -> St.hlBattery);
        TextView mode = tv("", 12, SUB);
        mode.setPadding(dp(2), dp(8), 0, 0);
        head.addView(mode);
        binders.add(() -> mode.setText((St.serviceOn ? "Servis açık" : "Servis kapalı") + "  ·  "
                + (St.presence(this) ? "saat yakına gelince bağlanır" : "uygulama açıkken bağlanır")));
        root.addView(head);

        // tabs: segmented control
        tabs = hbox();
        tabs.setBackground(round(CARD, 14));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(dp(14), dp(8), dp(14), dp(6));
        root.addView(tabs, tlp);
        String[][] t = {{"hw", "Huawei"}, {"hl", "Haylou"}, {"set", "Ayarlar"}, {"log", "Günlük"}};
        for (String[] x : t) {
            TextView bt = tv(x[1], 14, SUB);
            bt.setGravity(Gravity.CENTER);
            bt.setTypeface(Typeface.DEFAULT_BOLD);
            bt.setPadding(0, dp(10), 0, dp(10));
            bt.setTag(x[0]);
            bt.setOnClickListener(v -> show((String) v.getTag()));
            tabs.addView(bt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        headBinders = binders.size();

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        content = vbox();
        content.setPadding(dp(14), dp(2), dp(14), dp(32));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        L.attach(getWindow().getDecorView());

        applyWatchChoice(false);
        show(firstTab(St.s(this, "tab", "hw")));
        if (!St.on(this, "watch_chosen", false)) chooseWatches();
        else if (askPermissions() && St.on(this, "auto_open", false)) startConn();
    }

    // ---------------- which watches are used ----------------
    TextView hwChip, hlChip;

    boolean useHw() { return St.on(this, "en_hw", true); }
    boolean useHl() { return St.on(this, "en_hl", true); }

    /** A watch tab that is turned off falls back to the other watch (or Settings). */
    String firstTab(String t) {
        if ("hw".equals(t) && !useHw()) return useHl() ? "hl" : "set";
        if ("hl".equals(t) && !useHl()) return useHw() ? "hw" : "set";
        return t;
    }

    /** Shows only the chosen watches' chips and tabs; optionally disconnects a watch that was turned off. */
    void applyWatchChoice(boolean disconnect) {
        hwChip.setVisibility(useHw() ? View.VISIBLE : View.GONE);
        hlChip.setVisibility(useHl() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabs.getChildCount(); i++) {
            View v = tabs.getChildAt(i);
            if ("hw".equals(v.getTag())) v.setVisibility(useHw() ? View.VISIBLE : View.GONE);
            if ("hl".equals(v.getTag())) v.setVisibility(useHl() ? View.VISIBLE : View.GONE);
        }
        if (disconnect && St.serviceOn) {
            if (!useHw()) WatchService.send(this, "disconnect_hw", null);
            if (!useHl()) WatchService.send(this, "disconnect_hl", null);
        }
    }

    /** Small drawing of a watch: rectangular (Huawei Fit 2) or round (Haylou Solar). */
    static final class WatchGlyph extends View {
        final int color;
        final boolean round;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        WatchGlyph(Context c, int color, boolean round) { super(c); this.color = color; this.round = round; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            float bw = round ? w * 0.62f : w * 0.5f, bh = round ? w * 0.62f : h * 0.66f;
            // straps
            p.setStyle(Paint.Style.FILL);
            p.setColor((color & 0x00FFFFFF) | 0x66000000);
            float sw = round ? bw * 0.45f : bw * 0.78f;
            c.drawRoundRect(new RectF(cx - sw / 2, h * 0.04f, cx + sw / 2, cy), sw * 0.2f, sw * 0.2f, p);
            c.drawRoundRect(new RectF(cx - sw / 2, cy, cx + sw / 2, h * 0.96f), sw * 0.2f, sw * 0.2f, p);
            // case
            p.setColor(color);
            RectF body = new RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2);
            if (round) c.drawOval(body, p); else c.drawRoundRect(body, bw * 0.28f, bw * 0.28f, p);
            // screen
            p.setColor(0xFF10151C);
            float in = bw * 0.1f;
            RectF scr = new RectF(body.left + in, body.top + in, body.right - in, body.bottom - in);
            if (round) c.drawOval(scr, p); else c.drawRoundRect(scr, bw * 0.2f, bw * 0.2f, p);
            // time bars on the screen
            p.setColor(color);
            float lw = scr.width() * 0.5f, lh = Math.max(2, scr.height() * 0.07f);
            c.drawRoundRect(new RectF(cx - lw / 2, cy - lh * 1.6f, cx + lw / 2, cy - lh * 0.6f), lh, lh, p);
            p.setColor((color & 0x00FFFFFF) | 0x88000000);
            c.drawRoundRect(new RectF(cx - lw * 0.35f, cy + lh * 0.6f, cx + lw * 0.35f, cy + lh * 1.6f), lh, lh, p);
        }
    }

    /** Selectable card for one watch. Returns a Runnable that redraws its selected state from sel[0]. */
    Runnable watchCard(LinearLayout parent, String name, String desc, int color, boolean round, boolean[] sel, Runnable onTap) {
        LinearLayout card = hbox();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(14), dp(16), dp(14));
        WatchGlyph g = new WatchGlyph(this, color, round);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(48), dp(56));
        glp.setMargins(0, 0, dp(14), 0);
        card.addView(g, glp);
        LinearLayout txt = vbox();
        TextView n = tv(name, 16, TXT);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        txt.addView(n);
        txt.addView(tv(desc, 12, SUB));
        card.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView tick = new TextView(this);
        tick.setGravity(Gravity.CENTER);
        tick.setTextSize(15);
        tick.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tick, new LinearLayout.LayoutParams(dp(28), dp(28)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, dp(5));
        parent.addView(card, lp);
        Runnable paint = () -> {
            boolean on = sel[0];
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(16));
            bg.setColor(on ? (color & 0x00FFFFFF) | 0x1F000000 : CARD2);
            bg.setStroke(dp(on ? 2 : 1), on ? color : LINE);
            card.setBackground(bg);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(on ? color : 0x00000000);
            dot.setStroke(dp(2), on ? color : SUB);
            tick.setBackground(dot);
            tick.setText(on ? "✓" : "");
            tick.setTextColor(0xFFFFFFFF);
            g.setAlpha(on ? 1f : 0.45f);
        };
        card.setOnClickListener(v -> {
            sel[0] = !sel[0];
            onTap.run();
            paint.run();
            v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(70).withEndAction(() -> v.animate().scaleX(1).scaleY(1).setDuration(90).start()).start();
        });
        paint.run();
        return paint;
    }

    boolean bgAllowed() {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    /** Settings: "keep running in the background" = battery-optimization exemption; on and off both possible. */
    void buildBackgroundCard() {
        LinearLayout c = card("Arka planda çalışma");
        LinearLayout st = hbox();
        st.setGravity(Gravity.CENTER_VERTICAL);
        st.setPadding(dp(12), dp(12), dp(12), dp(12));
        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(12), dp(12));
        dlp.setMargins(0, 0, dp(12), 0);
        st.addView(dot, dlp);
        LinearLayout tx = vbox();
        TextView h = tv("", 15, TXT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        TextView d = tv("", 12, SUB);
        tx.addView(h);
        tx.addView(d);
        st.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Switch sw = new Switch(this);
        st.addView(sw);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(4), 0, dp(4));
        c.addView(st, slp);
        boolean[] busy = {false};
        Runnable paint = () -> {
            boolean on = bgAllowed();
            int col = on ? HL : 0xFFF5A524;
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(col);
            dot.setBackground(g);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor((col & 0x00FFFFFF) | 0x1A000000);
            bg.setStroke(dp(1), (col & 0x00FFFFFF) | 0x66000000);
            st.setBackground(bg);
            h.setText(on ? "Açık · arka planda kapanmaz" : "Kapalı · pil tasarrufu uygulanıyor");
            d.setText(on ? "Telefon uygulamayı uyutmaz; bildirim ve aramalar saate gecikmeden gider. Biraz daha pil harcayabilir."
                         : "Telefon uzun süre sonra uygulamayı uyutabilir; bildirimler gecikebilir veya gelmeyebilir.");
            busy[0] = true;
            sw.setChecked(on);
            busy[0] = false;
        };
        binders.add(paint);
        paint.run();
        sw.setOnCheckedChangeListener((v, want) -> {
            if (busy[0]) return;
            busy[0] = true;
            v.setChecked(!want);   // the real state comes back from the system on return (onResume)
            busy[0] = false;
            if (want) {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            } else {
                // Android does not let an app give the exemption back by itself; the user picks it in the system list
                new L.Dlg(this).setTitle("Arka plan iznini kapat")
                        .setMessage("Android bunu uygulamanın kendisinin kapatmasına izin vermiyor.\n\nAçılacak listede üstten \"Tümü\"nü seç, \"Wristfree\"ye dokun ve \"Optimize et\"i seç. Geri döndüğünde burası kendiliğinden güncellenir.")
                        .setPositiveButton("Ayarları aç", (x, y) -> {
                            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
                            catch (Exception e) { toast("Ayar açılamadı"); }
                        })
                        .setNegativeButton("Vazgeç", null).show();
            }
        });
        hint(c, "Samsung ayrıca Ayarlar › Pil › Arka plan kullanım sınırları'nda uygulamayı \"Hiç uyumayan uygulamalar\"a ekleyebilir.");
    }

    static final String HW_DESC ="Huawei · dikdörtgen ekran", HL_DESC = "Haylou · yuvarlak ekran";

    /** First start (or from Settings): pick the watches; the app shows only those. */
    void chooseWatches() {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root = vbox();
        root.setBackground(round(CARD, 24));
        root.setPadding(dp(22), dp(24), dp(22), dp(18));
        TextView t = tv("Hangi saatleri kullanıyorsun?", 20, TXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(t);
        TextView s = tv("Uygulama yalnızca seçtiğin saatleri gösterir. İstediğin zaman Ayarlar'dan değiştirebilirsin.", 13, SUB);
        s.setPadding(0, dp(6), 0, dp(12));
        root.addView(s);
        boolean[] a = {useHw()}, b = {useHl()};
        Button ok = new Button(this);
        Runnable upd = () -> {
            boolean any = a[0] || b[0];
            ok.setEnabled(any);
            ok.setAlpha(any ? 1f : 0.4f);
            ok.setText(a[0] && b[0] ? "İkisiyle devam et" : a[0] ? "Huawei ile devam et" : b[0] ? "Haylou ile devam et" : "Bir saat seç");
        };
        watchCard(root, "Huawei Watch Fit 2", HW_DESC, HW, false, a, upd);
        watchCard(root, "Haylou Solar", HL_DESC, HL, true, b, upd);
        ok.setAllCaps(false);
        ok.setTextSize(15);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        ok.setTextColor(0xFFFFFFFF);
        ok.setStateListAnimator(null);
        ok.setBackground(round(SET, 14));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        blp.setMargins(0, dp(16), 0, 0);
        root.addView(ok, blp);
        upd.run();
        ok.setOnClickListener(v -> {
            St.set(this, "en_hw", a[0]);
            St.set(this, "en_hl", b[0]);
            St.set(this, "watch_chosen", true);
            d.dismiss();
            applyWatchChoice(true);
            show(firstTab(tab));
            if (askPermissions() && St.on(this, "auto_open", false)) startConn();
        });
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(this);
        wrap.setPadding(dp(18), 0, dp(18), 0);
        wrap.addView(root);
        d.setContentView(wrap);
        d.setCancelable(false);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
        if (d.getWindow() != null) L.attach(d.getWindow().getDecorView());
    }

    @Override protected void onResume() {
        super.onResume();
        St.setListener(this::refresh);
        refresh();
        if (Loc.auto(this)) {
            if (Loc.allowed(this)) updateLocation();
            else if (!St.on(this, "asked_loc", false)) { St.set(this, "asked_loc", true); askLocation(); }
        }
        // answering / rejecting calls from the Huawei watch
        // calls: phone state (ringing / answered), number (call log), answer / reject from the watch
        List<String> callPerms = new ArrayList<>();
        for (String p : new String[]{Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG,
                Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS})
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) callPerms.add(p);
        if (!callPerms.isEmpty() && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && !St.on(this, "asked_calls3", false) && !askingCalls) {
            askingCalls = true;
            requestPermissions(callPerms.toArray(new String[0]), REQ_CALL_PERM);
        }
    }

    @Override protected void onPause() {
        St.setListener(null);
        super.onPause();
    }

    boolean askPermissions() {
        List<String> need = new ArrayList<>();
        for (String p : new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.POST_NOTIFICATIONS})
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        if (need.isEmpty()) return true;
        requestPermissions(need.toArray(new String[0]), REQ_PERM);
        return false;
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_CALL_PERM) {
            askingCalls = false;
            if (res.length == 0) return;   // dialog was cancelled (e.g. another one was open): ask again later
            St.set(this, "asked_calls3", true);
            boolean all = true;
            for (int r : res) all &= r == PackageManager.PERMISSION_GRANTED;
            if (!all) toast("Bazı arama izinleri verilmedi – aramalar saate tam iletilemeyebilir (Ayarlar > Uygulamalar'dan açılabilir)");
            else {
                toast("Arama izinleri tamam");
                if (St.serviceOn) WatchService.send(this, "phone_rx", null);   // start listening for calls now
            }
            return;
        }
        if (req == REQ_LOC_PERM) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) updateLocation();
            else toast("Konum izni verilmedi – konum elle girilir");
            refresh();
            return;
        }
        if (req == REQ_CONTACTS_PERM) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) pickContacts();
            else toast("Rehber izni verilmedi – tek tek seçmek için 'Tek kişi' kullan");
            return;
        }
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            if (St.on(this, "auto_open", false)) startConn();
        } else toast("Bluetooth izni olmadan saatlere bağlanılamaz");
    }

    void startConn() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            askPermissions();
            return;
        }
        WatchService.send(this, "start", null);
    }

    // ---------------- tabs ----------------
    void show(String t) {
        tab = t;
        St.set(this, "tab", t);
        binders.subList(headBinders, binders.size()).clear();   // keep the header binders
        content.removeAllViews();
        accent = "hw".equals(t) ? HW : "hl".equals(t) ? HL : SET;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            TextView v = (TextView) tabs.getChildAt(i);
            boolean on = t.equals(v.getTag());
            v.setBackground(on ? round(accent, 10) : null);
            v.setTextColor(on ? 0xFFFFFFFF : SUB);
        }
        switch (t) {
            case "hw": buildHuawei(); break;
            case "hl": buildHaylou(); break;
            case "set": buildSettings(); break;
            default: buildLog(); break;
        }
        scroll.scrollTo(0, 0);
        refresh();
    }

    void refresh() {
        for (Runnable r : binders) {
            try { r.run(); } catch (Exception ignored) { }
        }
    }

    // ---------------- Huawei ----------------
    File dataFile() { return new File(getFilesDir(), "huawei_data.json"); }

    void buildHuawei() {
        LinearLayout c = statusCard("Huawei Watch Fit 2", () -> St.hwState, () -> St.hwBattery,
                () -> St.hwModel.isEmpty() ? "Model bilgisi bağlanınca gelir" : St.hwModel + "  ·  " + St.hwSoftware);
        LinearLayout r = row(c);
        btn(r, "Bağlan", PRIMARY, v -> WatchService.send(this, "connect_hw", null));
        btn(r, "Bağlantıyı kes", SECONDARY, v -> WatchService.send(this, "disconnect_hw", null));
        r = row(c);
        btn(r, "Saati eşitle", SECONDARY, v -> WatchService.hw(this, "saat", h -> { h.setTime(); return "Huawei saati eşitlendi"; }));
        btn(r, "Pili oku", SECONDARY, v -> WatchService.hw(this, "pil", h -> "Huawei pil %" + h.battery()));

        // ---- today ----
        c = card("Bugün");
        bindBig(c, () -> St.hwTotals == null ? "— adım" : String.format(Locale.US, "%,d adım", St.hwTotals[0]).replace(',', '.'));
        bind(c, 13, SUB, () -> St.hwTotals == null ? "Bağlanınca güncellenir" :
                String.format(Locale.US, "%d kcal  ·  %.2f km  ·  hedef %d", St.hwTotals[1], St.hwTotals[2] / 1000.0,
                        St.json(this, "hw_profile").optInt("step_goal", 8000)));
        ProgressBar pb = progress(c);
        binders.add(() -> {
            int goal = Math.max(1, St.json(this, "hw_profile").optInt("step_goal", 8000));
            pb.setProgress(St.hwTotals == null ? 0 : (int) Math.min(1000, St.hwTotals[0] * 1000 / goal));
        });
        label(c, "Saatlik adımlar");
        Bars hourly = new Bars(this, accent);
        c.addView(hourly, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)));
        label(c, "Son 7 gün");
        Bars week = new Bars(this, accent);
        c.addView(week, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)));
        TextView[] st = tiles(c, "Son nabız", "Bugün en düşük / yüksek", "Dinlenme nabzı", "Son SpO2", "Uyku", "Uyku evreleri");
        TextView synced = tv("", 12, SUB);
        synced.setPadding(0, dp(8), 0, 0);
        c.addView(synced);
        binders.add(() -> {
            Health hh = Health.load(dataFile());
            String[] hl = new String[24];
            for (int i = 0; i < 24; i++) hl[i] = i % 6 == 0 ? String.valueOf(i) : "";
            hourly.set(hh.hourly, hl);
            week.set(hh.week, hh.weekLabels);
            st[0].setText(hh.lastHr > 0 ? hh.lastHr + " bpm\n" + hh.lastHrAt : "—");
            st[1].setText(hh.hrMax > 0 ? hh.hrMin + " / " + hh.hrMax : "—");
            st[2].setText(hh.rhr > 0 ? hh.rhr + " bpm" : "—");
            st[3].setText(hh.spo2 > 0 ? "%" + hh.spo2 : "—");
            int tot = hh.deep + hh.light + hh.rem + hh.other;
            st[4].setText(tot > 0 ? Health.dur(tot) + "\n" + hh.sleepRange : "—");
            st[5].setText(tot > 0 ? "derin " + Health.dur(hh.deep) + "\nhafif " + Health.dur(hh.light)
                    + (hh.rem > 0 ? "\nREM " + Health.dur(hh.rem) : "") : "—");
            synced.setText("Son senkron: " + hh.synced);
        });
        r = row(c);
        btn(r, "Yenile", SECONDARY, v -> WatchService.hw(this, "adım", h -> { h.totals(); return null; }));
        btn(r, "Geçmişi çek", SECONDARY, v -> {
            toast("Geçmiş okunuyor…");
            WatchService.hw(this, "senkron", h -> { WatchService.inst.syncHw(); return "Geçmiş güncellendi"; });
        });

        // ---- quick actions ----
        c = card("Hızlı işlemler");
        LinearLayout q = action(c, "Canlı nabız", () -> St.hwBpm > 0 ? St.hwBpm + " bpm" + (St.hwHrRunning ? "  · ölçülüyor" : "")
                : (St.hwHrRunning ? "Ölçülüyor… saati sabit tut" : "Kapalı"));
        btn(q, "Başlat", SECONDARY, v -> WatchService.hw(this, "nabız", h -> { h.hrTest(true); St.hwHrRunning = true; St.hwBpm = 0; return null; }));
        btn(q, "Durdur", SECONDARY, v -> WatchService.hw(this, "nabız", h -> { h.hrTest(false); St.hwHrRunning = false; return null; }));
        divider(c);
        q = action(c, "Saati bul", () -> "Saat titrer");
        btn(q, "Titret", SECONDARY, v -> WatchService.hw(this, "bul", h -> { h.findDevice(true); return null; }));
        btn(q, "Durdur", SECONDARY, v -> WatchService.hw(this, "bul", h -> { h.findDevice(false); return null; }));
        divider(c);
        q = action(c, "Hava durumu", () -> St.weather.isEmpty() ? "Henüz gönderilmedi" : St.weather);
        btn(q, "Şimdi gönder", SECONDARY, v -> {
            WatchService s = WatchService.inst;
            if (s == null || s.hw == null || !s.hw.ready) toast("Huawei bağlı değil"); else s.pushWeather(true, false);
        });

        // ---- things on the watch ----
        section("Saatteki içerik");
        c = fold("hw_contacts", "Rehber (favori kişiler)", () -> {
            int n = contacts().size();
            return n == 0 ? "Liste boş" : n + " kişi";
        });
        bind(c, 14, TXT, () -> {
            List<String[]> l = contacts();
            if (l.isEmpty()) return "Kişi ekle, sonra Saate gönder.";
            StringBuilder sb = new StringBuilder();
            for (String[] x : l) sb.append(sb.length() == 0 ? "" : "\n").append(x[0]).append("   ").append(x[1]);
            return sb.toString();
        });
        r = row(c);
        btn(r, "Rehberden seç", SECONDARY, v -> {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) pickContacts();
            else requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACTS_PERM);
        });
        btn(r, "Tek kişi", SECONDARY, v -> {
            try {
                startActivityForResult(new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI), REQ_CONTACT);
            } catch (Exception e) { toast("Rehber açılamadı"); }
        });
        r = row(c);
        btn(r, "Temizle", SECONDARY, v -> { St.set(this, "hw_contacts", "[]"); refresh(); });
        btn(r, "Saate gönder", PRIMARY, v -> {
            List<String[]> l = contacts();
            WatchService.hw(this, "rehber", h -> "Saate " + h.setContacts(l) + " kişi gönderildi");
        });

        c = fold("hw_alarms", "Alarmlar", () -> St.hwAlarms == null ? "Okumak için aç" : St.hwAlarms.length() + " alarm");
        hint(c, "Oku ile saattekileri getir, düzenle, Saate yaz. En fazla 5 alarm.");
        LinearLayout alarmBox = vbox();
        c.addView(alarmBox);
        final JSONArray[] alarmsShown = {null};
        binders.add(() -> {
            if (St.hwAlarms != alarmsShown[0]) { alarmsShown[0] = St.hwAlarms; alarmEdit = copy(St.hwAlarms); buildAlarms(alarmBox); }
        });
        buildAlarms(alarmBox);
        r = row(c);
        btn(r, "Oku", SECONDARY, v -> WatchService.hw(this, "alarmlar", h -> { St.hwAlarms = h.alarms(); return St.hwAlarms.length() + " alarm okundu"; }));
        btn(r, "Alarm ekle", SECONDARY, v -> {
            if (alarmEdit.length() >= 5) { toast("En fazla 5 alarm"); return; }
            try { alarmEdit.put(new JSONObject().put("enabled", true).put("time", "07:00").put("mask", 0x1F).put("name", "Alarm")); }
            catch (Exception ignored) { }
            buildAlarms(alarmBox);
        });
        btn(row(c), "Saate yaz", PRIMARY, v -> new L.Dlg(this)
                .setTitle("Alarmlar saate yazılsın mı?")
                .setMessage("Saatteki alarmların yerine bu liste (" + alarmEdit.length() + " alarm) yazılır.")
                .setPositiveButton("Yaz", (d, w) -> {
                    JSONObject o = new JSONObject();
                    try { o.put("list", alarmEdit); } catch (Exception ignored) { }
                    WatchService.hw(this, "alarmlar", h -> {
                        List<String> sent = h.applySettings("alarms", o);
                        St.hwAlarms = h.alarms();
                        return sent.isEmpty() ? "Bu saat alarm yazmayı desteklemiyor" : "Saate yazıldı: " + String.join(", ", sent);
                    });
                })
                .setNegativeButton("Vazgeç", null).show());

        c = fold("hw_faces", "Kadranlar", () -> {
            JSONArray f = St.hwFaces;
            if (f == null) return "Listelemek için aç";
            for (int i = 0; i < f.length(); i++) {
                JSONObject o = f.optJSONObject(i);
                if (o != null && o.optBoolean("current")) return "Seçili: " + o.optString("name");
            }
            return f.length() + " kadran";
        });
        // one card for everything about faces: design our own, the faces on the watch, the Gallery face, a .hwt file
        String[] segNames = {"Tasarla", "Saattekiler", "Galeri", "Dosyadan"};
        LinearLayout[] pages = new LinearLayout[segNames.length];
        LinearLayout segBar = hbox();
        segBar.setBackground(round(CARD2, 12));
        segBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams sgl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sgl.setMargins(0, 0, 0, dp(8));
        c.addView(segBar, sgl);
        TextView[] segs = new TextView[segNames.length];
        Runnable[] showSeg = new Runnable[1];
        for (int i = 0; i < segNames.length; i++) {
            int k = i;
            pages[i] = vbox();
            c.addView(pages[i]);
            segs[i] = tv(segNames[i], 13, TXT);
            segs[i].setGravity(Gravity.CENTER);
            segs[i].setPadding(0, dp(8), 0, dp(8));
            segs[i].setOnClickListener(v -> { St.set(this, "hw_face_seg", k); showSeg[0].run(); });
            segBar.addView(segs[i], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        showSeg[0] = () -> {
            int cur = Math.max(0, Math.min(segNames.length - 1, St.i(this, "hw_face_seg", 0)));
            for (int i = 0; i < segNames.length; i++) {
                boolean on = i == cur;
                pages[i].setVisibility(on ? View.VISIBLE : View.GONE);
                segs[i].setBackground(on ? round(accent, 10) : null);
                segs[i].setTextColor(on ? 0xFFFFFFFF : SUB);
                segs[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        };
        showSeg[0].run();
        buildHuaweiOwnFace(pages[0]);
        c = pages[1];
        hint(c, "Saatte yüklü kadranlar. Birine dokunup seçebilirsin.");
        LinearLayout faces = vbox();
        c.addView(faces);
        final JSONArray[] shown = {null};
        binders.add(() -> {
            JSONArray f = St.hwFaces;
            if (f == shown[0] && faces.getChildCount() > 0) return;
            shown[0] = f;
            faces.removeAllViews();
            if (f == null) { hint(faces, "Listeyi getir'e dokun."); return; }
            for (int i = 0; i < f.length(); i++) {
                JSONObject o = f.optJSONObject(i);
                LinearLayout fr = row(faces);
                fr.setPadding(0, dp(2), 0, dp(2));
                boolean cur = o.optBoolean("current");
                TextView n = tv((cur ? "●  " : "") + o.optString("name"), 15, cur ? accent : TXT);
                fr.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
                if (!cur) btn(fr, "Seç", SECONDARY, v -> WatchService.hw(this, "kadran", h -> {
                    h.setWatchface(o.optString("file"), o.optString("version"));
                    St.hwFaces = h.watchfaces();
                    return "Kadran değişti";
                }));
            }
        });
        btn(row(c), "Listeyi getir", SECONDARY, v -> WatchService.hw(this, "kadranlar", h -> { St.hwFaces = h.watchfaces(); return null; }));
        buildHuaweiPhotoFace(pages[2]);

        c = pages[3];
        hint(c,"Huawei'nin resmi Theme Studio aracıyla yaptığın ya da güvendiğin bir yerden aldığın .hwt dosyasını seç. "
                + "Dosya yalnızca okunur, içinden hiçbir şey çalıştırılmaz; ekran boyutu saate uymazsa yüklenmez.");
        hwFaceBar = progress(c);
        hwFaceBar.setVisibility(View.GONE);
        btn(row(c), "Dosya seç ve yükle", PRIMARY, v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(Intent.createChooser(i, "Huawei kadran dosyası (.hwt)"), REQ_HWT); }
            catch (Exception e) { toast("Dosya seçici açılamadı"); }
        });

        c = fold("hw_testnotify", "Deneme bildirimi", () -> "Saate elle bildirim gönder");
        EditText nt = field(c, "Başlık", L.t("Telefon"));
        EditText nx = field(c, "Mesaj", L.t("Merhaba!"));
        btn(row(c), "Gönder", PRIMARY, v -> {
            String a = nt.getText().toString(), x = nx.getText().toString();
            WatchService.hw(this, "bildirim", h -> { h.notify(a, x, 0x7F, "com.huawei.health"); return "Gönderildi"; });
        });

        // ---- watch settings ----
        section("Saat ayarları");
        c = fold("hw_general", "Genel", () -> "Ekran, dil, kol, birimler");
        JSONObject g = St.json(this, "hw_general");
        fSwitch(c, "Bileği kaldırınca ekranı aç", g, "raise_wrist");
        fSwitch(c, "Bileği çevirince ekran değiştir", g, "rotate");
        fSwitch(c, "24 saat biçimi", g, "time24");
        fChoice(c, "Dil", g, "language", new String[]{"tr-TR", "en-US", "de-DE"}, new String[]{"Türkçe", "English", "Deutsch"});
        fChoice(c, "Takıldığı kol", g, "wear", new String[]{"left", "right"}, new String[]{"Sol", "Sağ"});
        fSwitch(c, "Metrik birimler (km, kg)", g, "metric");
        fSwitch(c, "Sıcaklık °C (kapalıysa °F)", g, "celsius");
        fSwitch(c, "Telefon bağlantısı kopunca uyar", g, "bt_alert");
        applyHw(c, "hw_general", "general", g);

        c = fold("hw_notify", "Bildirimler ve rahatsız etmeyin", () -> {
            JSONObject o = St.json(this, "hw_notify");
            return o.optBoolean("dnd") ? "Rahatsız etmeyin " + o.optString("dnd_start") + "–" + o.optString("dnd_end") : "Rahatsız etmeyin kapalı";
        });
        JSONObject nf = St.json(this, "hw_notify");
        fSwitch(c, "Takılı değilken bildirim ekrana gelmesin", nf, "dnd_not_worn");
        fSwitch(c, "Rahatsız etmeyin (zamanlı)", nf, "dnd");
        fTime(c, "Başlangıç", nf, "dnd_start");
        fTime(c, "Bitiş", nf, "dnd_end");
        fSwitch(c, "Bu sırada bileği kaldırınca ekran açılsın", nf, "dnd_lift");
        applyHw(c, "hw_notify", "notify", nf);

        c = fold("hw_health", "Sağlık ölçümleri", () -> "Nabız, SpO2, uyku, stres");
        JSONObject he = St.json(this, "hw_health");
        fSwitch(c, "Otomatik nabız ölçümü", he, "auto_hr");
        fSwitch(c, "Nabzı sürekli ölç (daha çok pil)", he, "realtime_hr");
        fNum(c, "Yüksek nabız uyarısı", he, "hr_high", "0 = kapalı");
        fNum(c, "Düşük nabız uyarısı", he, "hr_low", "0 = kapalı");
        fSwitch(c, "Otomatik SpO2 ölçümü", he, "spo2_auto");
        fNum(c, "Düşük SpO2 uyarısı (%)", he, "spo2_low", "0 = kapalı");
        fSwitch(c, "TruSleep (gelişmiş uyku)", he, "trusleep");
        fSwitch(c, "Uyku solunum farkındalığı", he, "sleep_breath");
        fSwitch(c, "Stres ölçümü", he, "stress");
        applyHw(c, "hw_health", "health", he);

        c = fold("hw_reminder", "Hareketsizlik uyarısı", () -> {
            JSONObject o = St.json(this, "hw_reminder");
            return o.optBoolean("enabled") ? "Açık · " + o.optInt("interval") + " dk" : "Kapalı";
        });
        JSONObject rm = St.json(this, "hw_reminder");
        fSwitch(c, "Açık", rm, "enabled");
        fNum(c, "Aralık (dakika)", rm, "interval", null);
        fTime(c, "Başlangıç", rm, "start");
        fTime(c, "Bitiş", rm, "end");
        fSwitch(c, "Sadece hafta içi", rm, "weekdays_only");
        applyHw(c, "hw_reminder", "reminder", rm);

        c = fold("hw_profile", "Profil ve hedef", () -> {
            JSONObject o = St.json(this, "hw_profile");
            return o.optInt("height") + " cm · " + o.optInt("weight") + " kg · hedef " + o.optInt("step_goal");
        });
        JSONObject pr = St.json(this, "hw_profile");
        fNum(c, "Boy (cm)", pr, "height", null);
        fNum(c, "Kilo (kg)", pr, "weight", null);
        fDate(c, "Doğum tarihi", pr, "birthday");
        fChoice(c, "Cinsiyet", pr, "sex", new String[]{"male", "female"}, new String[]{"Erkek", "Kadın"});
        fNum(c, "Günlük adım hedefi", pr, "step_goal", null);
        applyHw(c, "hw_profile", "profile", pr);

        c = fold("hw_advanced", "Gelişmiş", () -> "Yeniden eşleme, fabrika ayarı");
        hint(c, "Saatteki 'Huawei Sağlık ile eşleştir' ekranı çıkarsa telefonu yeni cihaz olarak tanıt. Veriler silinmez.");
        btn(row(c), "Telefonu saate yeni cihaz olarak eşle", SECONDARY, v -> new L.Dlg(this)
                .setTitle("Yeniden eşleştirilsin mi?")
                .setMessage("Telefon saate yeni bir cihaz olarak tanıtılır (saatte onay çıkarsa ✓ dokun). "
                        + "Bilgisayardaki panel sonraki bağlantısında kendini yeniden eşler. Saatteki veriler silinmez.")
                .setPositiveButton("Eşle", (d, w) -> WatchService.send(this, "repair_hw", null))
                .setNegativeButton("Vazgeç", null).show());
        divider(c);
        hint(c, "Fabrika ayarı saatteki tüm verileri siler ve eşleşmeyi bozar.");
        btn(row(c), "Fabrika ayarlarına döndür", DANGER_BTN, v -> confirmEvet("Huawei saat sıfırlansın mı?",
                () -> WatchService.hw(this, "sıfırlama", h -> { h.factoryReset(); return "Sıfırlama komutu gönderildi"; })));
    }

    JSONArray alarmEdit = new JSONArray();
    static final int[] ALARM_MASKS = {0x7F, 0x1F, 0x60, 0};
    static final String[] ALARM_MASK_LABELS = {"Her gün", "Hafta içi", "Hafta sonu", "Bir kez"};

    static JSONArray copy(JSONArray a) {
        try { return a == null ? new JSONArray() : new JSONArray(a.toString()); } catch (Exception e) { return new JSONArray(); }
    }

    /** One small box per alarm: on/off, time, name, repeat, delete. */
    void buildAlarms(LinearLayout box) {
        box.removeAllViews();
        if (alarmEdit.length() == 0) { hint(box, "Liste boş"); return; }
        for (int i = 0; i < alarmEdit.length(); i++) {
            final JSONObject o = alarmEdit.optJSONObject(i);
            final int idx = i;
            LinearLayout a = vbox();
            a.setBackground(round(CARD2, 12));
            a.setPadding(dp(12), dp(4), dp(12), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(4), 0, dp(4));
            box.addView(a, lp);
            fSwitch(a, "Alarm " + (i + 1), o, "enabled");
            fTime(a, "Saat", o, "time");
            fText(a, "Ad", o, "name", null);
            LinearLayout r = labeled(a, "Tekrar");
            Spinner sp = spinner(ALARM_MASK_LABELS);
            int m = o.optInt("mask", 0x7F);
            boolean known = false;
            for (int k = 0; k < ALARM_MASKS.length; k++) if (ALARM_MASKS[k] == m) { sp.setSelection(k); known = true; }
            final boolean[] skip = {!known};   // keep a custom day mask until the user picks something
            sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> av, View v, int pos, long id) {
                    if (skip[0]) { skip[0] = false; return; }
                    try { o.put("mask", ALARM_MASKS[pos]); } catch (Exception ignored) { }
                }
                @Override public void onNothingSelected(AdapterView<?> av) { }
            });
            r.addView(sp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
            btn(row(a), "Sil", DANGER_BTN, v -> { alarmEdit.remove(idx); buildAlarms(box); });
        }
    }

    void applyHw(LinearLayout c, String key, String section, JSONObject o) {
        btn(row(c), "Saate uygula", PRIMARY, v -> {
            St.putJson(this, key, o);
            refresh();
            WatchService.hw(this, section, h -> {
                List<String> sent = h.applySettings(section, o);
                return sent.isEmpty() ? "Bu saat bu ayarları desteklemiyor" : "Gönderildi: " + String.join(", ", sent);
            });
        });
    }

    // ---------------- Haylou ----------------
    void buildHaylou() {
        LinearLayout c = statusCard("Haylou Solar", () -> St.hlState, () -> St.hlBattery,
                () -> St.hlFirmware.isEmpty() ? "Yazılım bilgisi bağlanınca gelir" : "Yazılım " + St.hlFirmware);
        LinearLayout r = row(c);
        btn(r, "Bağlan", PRIMARY, v -> WatchService.send(this, "connect_hl", null));
        btn(r, "Bağlantıyı kes", SECONDARY, v -> WatchService.send(this, "disconnect_hl", null));
        r = row(c);
        btn(r, "Saati eşitle", SECONDARY, v -> WatchService.hl(this, "saat", h -> { h.syncTime(); return "Haylou saati eşitlendi"; }));
        btn(r, "Pili oku", SECONDARY, v -> WatchService.hl(this, "pil", h -> "Haylou pil %" + h.battery()));

        c = card("Bugün");
        bindBig(c, () -> St.hlSteps == null ? "— adım" : String.format(Locale.US, "%,d adım", St.hlSteps[2]).replace(',', '.'));
        bind(c, 13, SUB, () -> St.hlSteps == null ? "Bağlanınca güncellenir" : "yürüme " + St.hlSteps[0] + "  ·  koşu " + St.hlSteps[1]);
        TextView[] st = tiles(c, "Nabız");
        binders.add(() -> st[0].setText(St.hlBpm > 0 ? St.hlBpm + " bpm" : "—"));
        r = row(c);
        btn(r, "Adımları yenile", SECONDARY, v -> WatchService.hl(this, "adım", h -> { h.steps(); return null; }));
        btn(r, "Nabız ölç", SECONDARY, v -> WatchService.hl(this, "nabız", h -> { h.startHr(); return "Saat ölçüyor…"; }));

        c = card("Hızlı işlemler");
        LinearLayout q = action(c, "Saati bul", () -> "Saat titrer");
        btn(q, "Titret", SECONDARY, v -> WatchService.hl(this, "bul", h -> { h.findWatch(true); return null; }));
        btn(q, "Durdur", SECONDARY, v -> WatchService.hl(this, "bul", h -> { h.findWatch(false); return null; }));
        divider(c);
        q = action(c, "Hava durumu", () -> St.weather.isEmpty() ? "Henüz gönderilmedi" : St.weather);
        btn(q, "Şimdi gönder", SECONDARY, v -> {
            WatchService s = WatchService.inst;
            if (s == null || s.hl == null || !s.hl.ready) toast("Haylou bağlı değil"); else s.pushWeather(false, true);
        });

        buildHaylouFace();

        c = fold("hl_testnotify", "Deneme bildirimi", () -> "Saate elle bildirim gönder");
        EditText nx = field(c, "Mesaj", L.t("Merhaba!"));
        btn(row(c), "Gönder", PRIMARY, v -> {
            String x = nx.getText().toString();
            WatchService.hl(this, "bildirim", h -> { h.notify(x, 4); return "Gönderildi"; });
        });

        section("Saat ayarları");
        c = fold("hl_formats", "Biçim, dil, nabız", () -> "Saat biçimi, birim, dil");
        JSONObject f = St.json(this, "hl_formats");
        fSwitch(c, "24 saat biçimi", f, "hour24");
        fSwitch(c, "Metrik (km)", f, "metric");
        fChoice(c, "Dil", f, "language", new String[]{"tr", "en", "de"}, new String[]{"Türkçe", "English", "Deutsch"});
        fSwitch(c, "Otomatik nabız ölçümü", f, "hr_auto");
        btn(row(c), "Saate uygula", PRIMARY, v -> {
            St.putJson(this, "hl_formats", f);
            WatchService.hl(this, "biçim", h -> {
                h.setFormats(f.optBoolean("hour24", true), f.optBoolean("metric", true));
                h.setLanguage(f.optString("language", "tr"));
                h.setHrAuto(f.optBoolean("hr_auto"));
                return "Gönderildi";
            });
        });

        c = fold("hl_profile", "Profil ve ekran", () -> "Boy, kilo, hedef, ekran, uyarılar");
        JSONObject p = St.json(this, "hl_profile");
        fNum(c, "Boy (cm)", p, "height", null);
        fNum(c, "Kilo (kg)", p, "weight", null);
        fNum(c, "Yaş", p, "age", null);
        fChoice(c, "Cinsiyet", p, "sex", new String[]{"male", "female"}, new String[]{"Erkek", "Kadın"});
        fNum(c, "Günlük adım hedefi", p, "step_goal", null);
        fNum(c, "Ekran açık kalma (sn)", p, "screen_on", null);
        fSwitch(c, "Bileği kaldırınca ekranı aç", p, "raise_wrist");
        fSwitch(c, "Telefondan uzaklaşınca uyar", p, "lost_warning");
        fNum(c, "Yüksek nabız uyarısı", p, "hr_high", "0 = kapalı");
        fNum(c, "Düşük nabız uyarısı", p, "hr_low", "0 = kapalı");
        btn(row(c), "Saate uygula", PRIMARY, v -> {
            St.putJson(this, "hl_profile", p);
            JSONObject ff = St.json(this, "hl_formats");
            WatchService.hl(this, "profil", h -> h.setProfile(p, ff.optString("language", "tr"), ff.optBoolean("metric", true))
                    ? "Gönderildi" : "Saat onaylamadı");
        });

        c = fold("hl_sedentary", "Hareketsizlik uyarısı", () -> {
            JSONObject o = St.json(this, "hl_sedentary");
            return o.optBoolean("enabled") ? "Açık · " + o.optInt("interval") + " dk" : "Kapalı";
        });
        JSONObject s = St.json(this, "hl_sedentary");
        fSwitch(c, "Açık", s, "enabled");
        fNum(c, "Aralık (dakika)", s, "interval", null);
        fTime(c, "Başlangıç", s, "start");
        fTime(c, "Bitiş", s, "end");
        fSwitch(c, "Öğle arası sessiz", s, "noon_dnd");
        btn(row(c), "Saate uygula", PRIMARY, v -> {
            St.putJson(this, "hl_sedentary", s);
            WatchService.hl(this, "hareketsizlik", h -> h.setSedentary(s) ? "Gönderildi" : "Saat onaylamadı");
        });

        c = fold("hl_dnd", "Rahatsız etme", () -> {
            JSONObject o = St.json(this, "hl_dnd");
            return o.optBoolean("enabled") ? "Açık · " + o.optString("start") + "–" + o.optString("end") : "Kapalı";
        });
        JSONObject d = St.json(this, "hl_dnd");
        fSwitch(c, "Açık", d, "enabled");
        fTime(c, "Başlangıç", d, "start");
        fTime(c, "Bitiş", d, "end");
        btn(row(c), "Saate uygula", PRIMARY, v -> {
            St.putJson(this, "hl_dnd", d);
            WatchService.hl(this, "rahatsız etme", h -> h.setDnd(d) ? "Gönderildi" : "Saat onaylamadı");
        });

        c = fold("hl_advanced", "Gelişmiş", () -> "Kapatma, fabrika ayarı");
        r = row(c);
        btn(r, "Saati kapat", SECONDARY, v -> new L.Dlg(this).setTitle("Haylou kapatılsın mı?")
                .setPositiveButton("Kapat", (dd, w) -> WatchService.hl(this, "kapat", h -> { h.powerOff(); return "Kapatma komutu gönderildi"; }))
                .setNegativeButton("Vazgeç", null).show());
        btn(r, "Fabrika ayarı", DANGER_BTN, v -> confirmEvet("Haylou sıfırlansın mı?",
                () -> WatchService.hl(this, "sıfırlama", h -> { h.factoryReset(); return "Sıfırlama komutu gönderildi"; })));
    }

    // ---------------- Haylou watch face designer (port of the PC panel's face builder) ----------------
    static final int REQ_FACE_PHOTO = 16;
    FaceEditor faceEd;
    TextView faceNote;

    /** Moves group g to offset (x, y); if that pushes something off the screen the old place is kept. */
    boolean setFaceOffset(String g, int x, int y) {
        try {
            JSONObject off = faceCfg.optJSONObject("offsets");
            if (off == null) { off = new JSONObject(); faceCfg.put("offsets", off); }
            JSONArray old = off.optJSONArray(g);
            off.put(g, new JSONArray(new int[]{Face.clampShift(x), Face.clampShift(y)}));
            if (renderFace() != null) {
                if (old != null) off.put(g, old); else off.remove(g);
                renderFace();
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    int[] faceOffset(String g) {
        int[] o = faceOffsets(faceCfg).get(g);
        return o != null ? o : new int[]{0, 0};
    }

    /** Haylou face preview you can edit: tap an element to pick it, drag it to move it. */
    final class FaceEditor extends View {
        android.graphics.Bitmap bmp;
        Map<String, android.graphics.Rect> boxes = new java.util.HashMap<>();
        String sel = "time";
        java.util.function.Consumer<String> onSelect, onMoved;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final android.graphics.Path clip = new android.graphics.Path();
        float downX, downY;
        int[] base;
        boolean dragging;
        long lastRender;

        FaceEditor(Context c) { super(c); }

        void set(android.graphics.Bitmap b, Map<String, android.graphics.Rect> bx) {
            bmp = b;
            if (bx != null) boxes = bx;
            invalidate();
        }

        void select(String g) { sel = g; invalidate(); }

        float scale() { return getWidth() / (float) Face.W; }

        @Override protected void onDraw(Canvas c) {
            float s = scale(), w = getWidth();
            clip.reset();
            clip.addCircle(w / 2, w / 2, w / 2, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            c.drawColor(0xFF000000);
            if (bmp != null) c.drawBitmap(bmp, null, new RectF(0, 0, w, w), p);
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1));
            p.setColor(LINE);
            c.drawCircle(w / 2, w / 2, w / 2 - dp(1), p);
            android.graphics.Rect r = boxes.get(sel);
            if (r != null) {
                float pad = dp(3);
                RectF rf = new RectF(r.left * s - pad, r.top * s - pad, r.right * s + pad, r.bottom * s + pad);
                p.setColor(dragging ? 0xFFFFFFFF : HL);
                p.setStrokeWidth(dp(2));
                p.setPathEffect(dragging ? null : new android.graphics.DashPathEffect(new float[]{dp(5), dp(4)}, 0));
                c.drawRoundRect(rf, dp(6), dp(6), p);
                p.setPathEffect(null);
            }
            p.setStyle(Paint.Style.FILL);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            float s = scale();
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN: {
                    float fx = e.getX() / s, fy = e.getY() / s;
                    String hit = null;
                    int best = Integer.MAX_VALUE, slop = 8;
                    for (Map.Entry<String, android.graphics.Rect> en : boxes.entrySet()) {
                        android.graphics.Rect r = en.getValue();
                        if (fx >= r.left - slop && fx <= r.right + slop && fy >= r.top - slop && fy <= r.bottom + slop) {
                            int area = r.width() * r.height();   // smallest wins (an icon inside a bigger area)
                            if (area < best) { best = area; hit = en.getKey(); }
                        }
                    }
                    if (hit == null) return false;
                    getParent().requestDisallowInterceptTouchEvent(true);   // don't scroll the page while dragging
                    sel = hit;
                    if (onSelect != null) onSelect.accept(hit);
                    downX = e.getX();
                    downY = e.getY();
                    base = faceOffset(hit);
                    dragging = true;
                    invalidate();
                    return true;
                }
                case android.view.MotionEvent.ACTION_MOVE: {
                    if (!dragging) return false;
                    long now = System.currentTimeMillis();
                    if (now - lastRender < 45) return true;   // building the face takes a moment
                    lastRender = now;
                    moveTo(e);
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        moveTo(e);
                        dragging = false;
                        saveFace();
                        if (onMoved != null) onMoved.accept(sel);
                        invalidate();
                    }
                    return true;
            }
            return false;
        }

        private void moveTo(android.view.MotionEvent e) {
            float s = scale();
            int nx = base[0] + Math.round((e.getX() - downX) / s), ny = base[1] + Math.round((e.getY() - downY) / s);
            int[] cur = faceOffset(sel);
            if (cur[0] == Face.clampShift(nx) && cur[1] == Face.clampShift(ny)) return;
            // off screen: try moving on one axis only, so the element slides along the edge
            if (!setFaceOffset(sel, nx, ny) && !setFaceOffset(sel, nx, cur[1])) setFaceOffset(sel, cur[0], ny);
        }
    }
    JSONObject faceCfg;
    android.graphics.Bitmap facePhoto;
    byte[] faceBin;

    File facePhotoFile() { return new File(getFilesDir(), "face_photo.png"); }

    static JSONObject faceDefaults() {
        JSONObject o = new JSONObject();
        try {
            o.put("theme", "gece");
            o.put("date_order", "dm");
            o.put("widgets", new JSONArray(java.util.Arrays.asList(Face.WIDGETS)));
            JSONObject off = new JSONObject();
            off.put("steps", new JSONArray(new int[]{-6, 0}));
            off.put("hr", new JSONArray(new int[]{-9, 0}));
            o.put("offsets", off);
        } catch (Exception ignored) { }
        return o;
    }

    JSONObject faceConfig() {
        String s = St.s(this, "hl_face", null);
        if (s == null) return faceDefaults();
        try { return new JSONObject(s); } catch (Exception e) { return faceDefaults(); }
    }

    java.util.Set<String> faceWidgets(JSONObject o) {
        java.util.Set<String> w = new java.util.HashSet<>();
        JSONArray a = o.optJSONArray("widgets");
        if (a != null) for (int i = 0; i < a.length(); i++) w.add(a.optString(i));
        return w;
    }

    Map<String, int[]> faceOffsets(JSONObject o) {
        Map<String, int[]> m = new java.util.HashMap<>();
        JSONObject off = o.optJSONObject("offsets");
        if (off != null) for (java.util.Iterator<String> it = off.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONArray a = off.optJSONArray(k);
            if (a != null && a.length() == 2) m.put(k, new int[]{a.optInt(0), a.optInt(1)});
        }
        return m;
    }

    /** Rebuilds the face from faceCfg; on error (element off screen) returns the message. */
    String renderFace() {
        try {
            int[] sample = {St.hlSteps != null ? St.hlSteps[2] : 6420, St.hlBpm > 0 ? St.hlBpm : 72,
                    St.hlBattery >= 0 ? Math.min(4, St.hlBattery / 20) : 4, 2, 12};
            Face.Result r = Face.build(faceCfg.optString("theme", "gece"), faceCfg.optString("date_order", "dm"),
                    faceWidgets(faceCfg), faceOffsets(faceCfg), facePhoto, null, sample);
            faceBin = r.bin;
            if (faceEd != null) faceEd.set(r.preview, r.boxes);
            if (faceNote != null) faceNote.setText(String.format(Locale.US, "Dosya boyutu %.0f KB · önizlemedeki değerler örnek", r.bin.length / 1024f));
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        } catch (Exception e) {
            return "Kadran oluşturulamadı: " + e.getMessage();
        }
    }

    void saveFace() { St.set(this, "hl_face", faceCfg.toString()); }

    void buildHaylouFace() {
        faceCfg = faceConfig();
        if (facePhoto == null && facePhotoFile().exists())
            facePhoto = android.graphics.BitmapFactory.decodeFile(facePhotoFile().getPath());
        LinearLayout c = fold("hl_face", "Kadran tasarla", () -> {
            JSONObject o = faceConfig();
            String t = o.optString("theme", "gece");
            for (int i = 0; i < Face.THEME_KEYS.length; i++) if (Face.THEME_KEYS[i].equals(t)) t = Face.THEME_NAMES[i];
            return t + " · " + faceWidgets(o).size() + " gösterge";
        });

        faceEd = new FaceEditor(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(240), dp(240));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, dp(4), 0, dp(4));
        c.addView(faceEd, lp);
        TextView how = tv("Bir öğeye dokun, sürükleyerek taşı", 12, HL);
        how.setGravity(Gravity.CENTER);
        c.addView(how);
        faceNote = tv("", 12, SUB);
        faceNote.setGravity(Gravity.CENTER);
        c.addView(faceNote);

        // theme
        LinearLayout r = labeled(c, "Tema");
        Spinner th = spinner(Face.THEME_NAMES);
        String cur = faceCfg.optString("theme", "gece");
        for (int i = 0; i < Face.THEME_KEYS.length; i++) if (Face.THEME_KEYS[i].equals(cur)) th.setSelection(i);
        r.addView(th, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        LinearLayout photoRow = row(c);
        btn(photoRow, "Fotoğraf seç", SECONDARY, v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(Intent.createChooser(i, "Kadran arka planı"), REQ_FACE_PHOTO); }
            catch (Exception e) { toast("Galeri açılamadı"); }
        });
        photoRow.setVisibility("foto".equals(cur) ? View.VISIBLE : View.GONE);
        th.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                try { faceCfg.put("theme", Face.THEME_KEYS[pos]); } catch (Exception ignored) { }
                photoRow.setVisibility(pos == Face.THEME_KEYS.length - 1 ? View.VISIBLE : View.GONE);
                saveFace();
                renderFace();
            }
            @Override public void onNothingSelected(AdapterView<?> a) { }
        });

        // date order
        r = labeled(c, "Tarih sırası");
        Spinner dsp = spinner(new String[]{"Gün/Ay", "Ay/Gün"});
        dsp.setSelection("md".equals(faceCfg.optString("date_order")) ? 1 : 0);
        dsp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                try { faceCfg.put("date_order", pos == 1 ? "md" : "dm"); } catch (Exception ignored) { }
                saveFace();
                renderFace();
            }
            @Override public void onNothingSelected(AdapterView<?> a) { }
        });
        r.addView(dsp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));

        // selected element: name, show / hide, fine moves
        LinearLayout selBox = vbox();
        selBox.setBackground(round(CARD2, 14));
        selBox.setPadding(dp(14), dp(10), dp(14), dp(12));
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbl.setMargins(0, dp(10), 0, dp(4));
        c.addView(selBox, sbl);
        LinearLayout sh = hbox();
        sh.setGravity(Gravity.CENTER_VERTICAL);
        TextView selName = tv("", 16, TXT);
        selName.setTypeface(Typeface.DEFAULT_BOLD);
        sh.addView(selName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView offTxt = tv("", 12, SUB);
        sh.addView(offTxt);
        selBox.addView(sh);
        LinearLayout ar = row(selBox);
        String[] arrows = {"←", "↑", "↓", "→", "Sıfırla"};
        int[][] moves = {{-1, 0}, {0, -1}, {0, 1}, {1, 0}, null};
        Runnable showSel = () -> {
            String g = faceEd.sel;
            for (int i = 0; i < Face.GROUP_KEYS.length; i++) if (Face.GROUP_KEYS[i].equals(g)) selName.setText(Face.GROUP_NAMES[i]);
            int[] o = faceOffset(g);
            offTxt.setText(o[0] == 0 && o[1] == 0 ? "varsayılan yerinde" : "x " + o[0] + " · y " + o[1]);
        };
        for (int i = 0; i < arrows.length; i++) {
            int[] mv = moves[i];
            btn(ar, arrows[i], SECONDARY, v -> {
                String g = faceEd.sel;
                int[] o = faceOffset(g);
                if (!setFaceOffset(g, mv == null ? 0 : o[0] + mv[0], mv == null ? 0 : o[1] + mv[1])) toast("Daha fazla gidemez, ekranın kenarı");
                saveFace();
                showSel.run();
            });
        }
        faceEd.onSelect = g -> showSel.run();
        faceEd.onMoved = g -> showSel.run();

        // show / hide: every element except the clock; tapping a name also selects it
        label(c, "Gösterilecekler");
        hint(c, "İşareti kaldırdığın öğe kadranda olmaz. Saat her zaman görünür.");
        java.util.List<String[]> items = new ArrayList<>();
        items.add(new String[]{"week", "Gün adı", "no_week"});
        items.add(new String[]{"date", "Tarih", "no_date"});
        for (int i = 0; i < Face.WIDGETS.length; i++) items.add(new String[]{Face.WIDGETS[i], Face.WIDGET_NAMES[i], null});
        java.util.Set<String> on = faceWidgets(faceCfg);
        LinearLayout wr = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % 2 == 0) wr = row(c);
            String[] it = items.get(i);
            String key = it[0], neg = it[2];
            CheckBox cb = check(it[1]);
            cb.setChecked(neg != null ? !on.contains(neg) : on.contains(key));
            cb.setOnCheckedChangeListener((b, checked) -> {
                java.util.Set<String> w = faceWidgets(faceCfg);
                if (neg != null) { if (checked) w.remove(neg); else w.add(neg); }
                else if (checked) w.add(key); else w.remove(key);
                JSONArray a = new JSONArray();
                for (String k : w) a.put(k);
                try { faceCfg.put("widgets", a); } catch (Exception ignored) { }
                saveFace();
                String err = renderFace();
                if (err != null) toast(err);
                if (checked) { faceEd.select(key); showSel.run(); }
                else if (key.equals(faceEd.sel)) { faceEd.select("time"); showSel.run(); }
            });
            wr.addView(cb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        if (items.size() % 2 == 1) wr.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        Runnable showOff = showSel;

        hint(c, "Yükleme 1–2 dakika sürer; bu sırada saati telefonun yanında tut. Kadran saatteki özel kadranın yerine geçer.");
        ProgressBar pb = progress(c);
        pb.setVisibility(View.GONE);
        LinearLayout br = row(c);
        btn(br, "Varsayılana dön", SECONDARY, v -> {
            St.set(this, "hl_face", null);
            int y = scroll.getScrollY();
            show(tab);
            scroll.post(() -> scroll.scrollTo(0, y));
        });
        btn(br, "Saate yükle", PRIMARY, v -> {
            String err = renderFace();
            if (err != null) { toast(err); return; }
            byte[] bin = faceBin;
            confirmEvet("Kadran Haylou'ya yüklensin mi?", "Saatteki özel kadranın yerine bu tasarım yüklenecek.", "Yükle", () -> {
                pb.setProgress(0);
                pb.setVisibility(View.VISIBLE);
                WatchService.hl(this, "kadran", h -> {
                    h.uploadFace(bin, pct -> St.MAIN.post(() -> pb.setProgress(pct * 10)));
                    St.log("Haylou kadranı yüklendi (" + bin.length + " B)");
                    return "Kadran yüklendi";
                });
            });
        });
        String err = renderFace();
        if (err != null) faceNote.setText(err);
        showOff.run();
    }

    void onFacePhoto(Uri uri) {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = 1;
            byte[] data = readAll(in);
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int s = 1;
            while (Math.min(o.outWidth, o.outHeight) / (s * 2) >= 480) s *= 2;
            o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = s;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (b == null) { toast("Resim okunamadı"); return; }
            if (!"hl".equals(tab)) {   // Huawei: its own photo, tall 7:10 like the watch's screen (Haylou keeps its square one)
                int cw = b.getWidth(), ch = b.getHeight();
                if (cw * 10 > ch * 7) cw = ch * 7 / 10; else ch = cw * 10 / 7;
                android.graphics.Bitmap cut = android.graphics.Bitmap.createBitmap(b, (b.getWidth() - cw) / 2, (b.getHeight() - ch) / 2, cw, ch);
                hwPhoto = android.graphics.Bitmap.createScaledBitmap(cut, 504, 720, true);
                try (java.io.FileOutputStream f = new java.io.FileOutputStream(hwPhotoFile())) {
                    hwPhoto.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, f);
                }
                hwRenderPreview();
                hwOwnRender();
                return;
            }
            int side = Math.min(b.getWidth(), b.getHeight());
            android.graphics.Bitmap sq = android.graphics.Bitmap.createBitmap(b, (b.getWidth() - side) / 2, (b.getHeight() - side) / 2, side, side);
            facePhoto = android.graphics.Bitmap.createScaledBitmap(sq, 480, 480, true);
            try (java.io.FileOutputStream f = new java.io.FileOutputStream(facePhotoFile())) {
                facePhoto.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, f);
            }
            renderFace();
        } catch (Exception e) {
            toast("Resim okunamadı: " + e.getMessage());
        }
    }

    // ---------------- Huawei photo face designer ----------------
    ImageView hwPreview;
    ProgressBar hwPhotoBar;

    android.graphics.Bitmap hwPhoto;

    File hwPhotoFile() { return new File(getFilesDir(), "hw_face_photo.png"); }

    android.graphics.Bitmap hwRender(int w, int h) {
        String key = St.s(this, "hw_face_theme", "gece");
        if (hwPhoto == null && hwPhotoFile().exists())
            hwPhoto = android.graphics.BitmapFactory.decodeFile(hwPhotoFile().getPath());
        return Face.huaweiBackground(key, hwPhoto, w, h);
    }

    void hwRenderPreview() {
        if (hwPreview == null) return;
        int w = St.i(this, "hw_face_w", 336), h = St.i(this, "hw_face_h", 480);
        android.graphics.Bitmap b = hwRender(w, h);
        // sample time just to show roughly how it looks; the watch draws the real one in its own style
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        p.setTextSize(w * 0.3f);
        p.setAlpha(150);
        c.drawText("10:08", w / 2f, h * 0.5f, p);
        hwPreview.setImageBitmap(b);
    }

    void buildHuaweiPhotoFace(LinearLayout c) {
        hint(c,"Saatin kendi Galeri kadranını kullanır: arka planı burada hazırlarız, saati ve tarihi saat kendisi çizer.");
        hwPreview = new ImageView(this);
        hwPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        hwPreview.setBackground(round(0xFF000000, 18));
        hwPreview.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(170), dp(243));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, dp(6), 0, dp(6));
        c.addView(hwPreview, lp);

        LinearLayout r = labeled(c, "Tema");
        Spinner th = spinner(Face.HW_THEME_NAMES);
        String cur = St.s(this, "hw_face_theme", "gece");
        for (int i = 0; i < Face.HW_THEME_KEYS.length; i++) if (Face.HW_THEME_KEYS[i].equals(cur)) th.setSelection(i);
        r.addView(th, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        LinearLayout photoRow = row(c);
        btn(photoRow, "Fotoğraf seç", SECONDARY, v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(Intent.createChooser(i, "Kadran arka planı"), REQ_FACE_PHOTO); }
            catch (Exception e) { toast("Galeri açılamadı"); }
        });
        photoRow.setVisibility("foto".equals(cur) ? View.VISIBLE : View.GONE);
        th.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                St.set(MainActivity.this, "hw_face_theme", Face.HW_THEME_KEYS[pos]);
                photoRow.setVisibility("foto".equals(Face.HW_THEME_KEYS[pos]) ? View.VISIBLE : View.GONE);
                hwRenderPreview();
            }
            @Override public void onNothingSelected(AdapterView<?> a) { }
        });

        // clock position / style: the watch draws the clock itself, so the real look is only visible on the watch.
        // "Saatte canlı göster" ("show live on the watch") applies each change there at once (only the setting goes, not the picture).
        // tested on the Fit 2: position 1–2 and style 1–5 work, higher numbers draw broken. "Ek bilgi" is the watch's
        // third Gallery option (sent raw, 0 = the watch's default); what each number shows is found by trying.
        // extra info: the watch's value → what the user saw on the Fit 2 (0 and 1 were both steps, 8 = nothing)
        int[] exVals = {8, 1, 4, 6, 2, 5, 3, 7};
        String[] exNames = {"Yok", "Adım", "Nabız", "Kalori", "Hareket", "Kalpli adam", "Kronometre", "Pil"};
        int[] max = {1, 4, exVals.length - 1};
        int[] pv = {Math.min(max[0], Math.max(0, St.i(this, "hw_face_pos", 0))), Math.min(max[1], Math.max(0, St.i(this, "hw_face_style", 0))),
                Math.min(max[2], Math.max(0, St.i(this, "hw_face_ex", 1)))};
        Switch live = new Switch(this);
        Runnable[] liveSend = new Runnable[1];
        Runnable liveJob = () -> {
            String bg = St.s(this, "hw_face_bg", null);
            if (bg == null) { toast("Önce bir kez \"Saate yükle\" ile arka planı gönder"); live.setChecked(false); return; }
            int p0 = pv[0], s0 = pv[1], v0 = exVals[pv[2]];
            WatchService.hw(this, "canlı önizleme", hw -> {
                if (!hw.photoFaceStyle(bg, p0, s0, v0)) {
                    St.MAIN.post(() -> { St.set(this, "hw_face_bg", null); live.setChecked(false); });
                    return "Saatteki arka plan silinmiş, bir kez daha \"Saate yükle\" yap";
                }
                return null;
            });
        };
        liveSend[0] = () -> {
            if (!live.isChecked()) return;
            St.MAIN.removeCallbacks(liveJob);
            St.MAIN.postDelayed(liveJob, 500);   // quick taps = one change on the watch
        };
        TextView[] val = new TextView[3];
        String[] names = {"Saat konumu", "Saat stili", "Ek bilgi"};
        String[] keys = {"hw_face_pos", "hw_face_style", "hw_face_ex"};
        java.util.function.IntFunction<String> shownOf3 = i -> exNames[i];
        for (int i = 0; i < 3; i++) {
            int k = i;
            LinearLayout sr = hbox();
            sr.setGravity(Gravity.CENTER_VERTICAL);
            sr.setBackground(round(CARD2, 14));
            sr.setPadding(dp(14), dp(6), dp(6), dp(6));
            LinearLayout.LayoutParams srl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            srl.setMargins(0, dp(4), 0, dp(4));
            c.addView(sr, srl);
            sr.addView(tv(names[i], 14, TXT), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button minus = new Button(this), plus = new Button(this);
            val[i] = tv("", 18, TXT);
            val[i].setTypeface(Typeface.DEFAULT_BOLD);
            val[i].setGravity(Gravity.CENTER);
            for (Button b : new Button[]{minus, plus}) {
                b.setTextSize(18);
                b.setTextColor(TXT);
                b.setStateListAnimator(null);
                b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
                b.setPadding(0, 0, 0, 0);
                b.setBackground(round(CARD, 12));
            }
            minus.setText("−");
            plus.setText("+");
            sr.addView(minus, new LinearLayout.LayoutParams(dp(44), dp(40)));
            if (i == 2) val[i].setTextSize(14);
            sr.addView(val[i], new LinearLayout.LayoutParams(dp(i == 2 ? 104 : 44), ViewGroup.LayoutParams.WRAP_CONTENT));
            sr.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(40)));
            View.OnClickListener ch = v -> {
                int nv = k == 2 ? (pv[k] + (v == plus ? 1 : -1) + exVals.length) % exVals.length   // the list wraps around
                        : Math.max(0, Math.min(max[k], pv[k] + (v == plus ? 1 : -1)));
                if (nv == pv[k]) { toast("Bu saatte 1–" + (max[k] + 1) + " arası düzgün çalışıyor"); return; }
                pv[k] = nv;
                St.set(this, keys[k], pv[k]);
                val[k].setText(k == 2 ? shownOf3.apply(pv[k]) : k == 0 ? (pv[k] == 0 ? "Üst" : "Alt") : String.valueOf(pv[k] + 1));
                liveSend[0].run();
            };
            minus.setOnClickListener(ch);
            plus.setOnClickListener(ch);
            val[i].setText(i == 2 ? shownOf3.apply(pv[i]) : i == 0 ? (pv[i] == 0 ? "Üst" : "Alt") : String.valueOf(pv[i] + 1));
        }
        LinearLayout lr = hbox();
        lr.setGravity(Gravity.CENTER_VERTICAL);
        lr.setPadding(0, dp(8), 0, 0);
        LinearLayout lt = vbox();
        TextView ltt = tv("Saatte canlı göster", 15, TXT);
        ltt.setTypeface(Typeface.DEFAULT_BOLD);
        lt.addView(ltt);
        lt.addView(tv("Açıkken + / − her değişikliği hemen saatte gösterir (resim tekrar gönderilmez).", 12, SUB));
        lr.addView(lt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        lr.addView(live);
        c.addView(lr);
        live.setOnCheckedChangeListener((b, on) -> { if (on) liveSend[0].run(); });
        btn(row(c), "Saatin tüm Galeri seçeneklerini oku", SECONDARY, v -> WatchService.hw(this, "Galeri seçenekleri", hw -> {
            hw.galleryProbe();
            return "Okundu · Günlük'te \"Huawei Galeri seçenekleri\" satırına bak";
        }));
        hint(c, "Konum, stil ve ek bilgi saatin Galeri kadranının kendi seçenekleri; saat bunları kendisi çizdiği için gerçek görünüm yalnızca saatte görülür. Canlı göster ile numaraları gezip beğendiğinde bırak.");

        hwPhotoBar = progress(c);
        hwPhotoBar.setVisibility(View.GONE);
        btn(row(c), "Saate yükle", PRIMARY, v -> {
            int pos = pv[0], st = pv[1], ex = exVals[pv[2]];
            confirmEvet("Kadran Huawei'ye yüklensin mi?", "Arka plan saatin Galeri kadranına gönderilip o kadran seçilecek.", "Yükle", () -> {
                hwPhotoBar.setProgress(0);
                hwPhotoBar.setVisibility(View.VISIBLE);
                WatchService.hw(this, "fotoğraflı kadran", hw -> {
                    int[] sz = hw.faceSize();
                    St.set(this, "hw_face_w", sz[0]);
                    St.set(this, "hw_face_h", sz[1]);
                    android.graphics.Bitmap img = hwRender(sz[0], sz[1]);
                    String bgName = hw.uploadPhotoFace(img, pos, st, ex, pct -> St.MAIN.post(() -> { if (hwPhotoBar != null) hwPhotoBar.setProgress(pct * 10); }));
                    St.MAIN.post(() -> St.set(this, "hw_face_bg", bgName));
                    try { St.hwFaces = hw.watchfaces(); } catch (Huawei.Err ignored) { }
                    St.MAIN.post(this::hwRenderPreview);
                    return "Kadran yüklendi";
                });
            });
        });
        buildHwDrafts(c);
        hwRenderPreview();
    }

    // ---------------- Huawei Gallery face drafts (theme + photo + position / style / extra info) ----------------
    File hwDraftDir() {
        File d = new File(getFilesDir(), "hw_drafts");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    List<JSONObject> hwDrafts() {
        List<JSONObject> out = new ArrayList<>();
        File[] fs = hwDraftDir().listFiles((dir, n) -> n.endsWith(".json"));
        if (fs == null) return out;
        for (File f : fs) {
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                JSONObject o = new JSONObject(new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8));
                o.put("id", f.getName().replace(".json", ""));
                out.add(o);
            } catch (Exception ignored) { }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.optLong("time"), a.optLong("time")));   // newest first
        return out;
    }

    android.graphics.Bitmap hwDraftThumb(JSONObject d, int w, int h) {
        android.graphics.Bitmap photo = null;
        File pf = new File(hwDraftDir(), d.optString("id") + ".png");
        if (pf.exists()) photo = android.graphics.BitmapFactory.decodeFile(pf.getPath());
        return Face.huaweiBackground(d.optString("theme", "gece"), photo, w, h);
    }

    void saveHwDraft(String name) {
        try {
            String id = "d" + System.currentTimeMillis();
            String theme = St.s(this, "hw_face_theme", "gece");
            JSONObject o = new JSONObject().put("name", name).put("time", System.currentTimeMillis()).put("theme", theme)
                    .put("pos", St.i(this, "hw_face_pos", 0)).put("style", St.i(this, "hw_face_style", 0))
                    .put("ex", St.i(this, "hw_face_ex", 1));
            if ("foto".equals(theme) && hwPhotoFile().exists()) {   // keep its own copy of the photo
                try (java.io.InputStream in = new java.io.FileInputStream(hwPhotoFile());
                     java.io.FileOutputStream out = new java.io.FileOutputStream(new File(hwDraftDir(), id + ".png"))) {
                    out.write(readAll(in));
                }
            }
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(new File(hwDraftDir(), id + ".json"))) {
                out.write(o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            toast("Taslak kaydedildi: " + name);
        } catch (Exception e) {
            toast("Kaydedilemedi: " + e.getMessage());
        }
    }

    /** Puts a draft's settings (and photo) back into the designer. */
    void loadHwDraft(JSONObject d) {
        St.set(this, "hw_face_theme", d.optString("theme", "gece"));
        St.set(this, "hw_face_pos", d.optInt("pos", 0));
        St.set(this, "hw_face_style", d.optInt("style", 0));
        St.set(this, "hw_face_ex", d.optInt("ex", 1));
        File pf = new File(hwDraftDir(), d.optString("id") + ".png");
        if (pf.exists()) {
            try (java.io.InputStream in = new java.io.FileInputStream(pf);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(hwPhotoFile())) {
                out.write(readAll(in));
            } catch (Exception ignored) { }
            hwPhoto = android.graphics.BitmapFactory.decodeFile(hwPhotoFile().getPath());
        }
        toast("\"" + d.optString("name") + "\" açıldı · saate göndermek için \"Saate yükle\"");
        int y = scroll.getScrollY();
        show(tab);
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    void buildHwDrafts(LinearLayout c) {
        label(c, "Taslaklarım");
        btn(row(c), "Şu anki tasarımı taslak olarak kaydet", SECONDARY, v -> {
            EditText e = new EditText(this);
            e.setHint("Taslak adı (ör. Deniz, Spor)");
            e.setSingleLine(true);
            new L.Dlg(this).setTitle("Taslak kaydet").setView(e)
                    .setPositiveButton("Kaydet", (d, w) -> {
                        String n = e.getText().toString().trim();
                        saveHwDraft(n.isEmpty() ? "Taslak " + (hwDrafts().size() + 1) : n);
                        int y = scroll.getScrollY();
                        show(tab);
                        scroll.post(() -> scroll.scrollTo(0, y));
                    })
                    .setNegativeButton("Vazgeç", null).show();
        });
        List<JSONObject> ds = hwDrafts();
        if (ds.isEmpty()) { hint(c, "Henüz taslak yok. Beğendiğin tasarımı kaydedersen sonra tek dokunuşla geri açarsın."); return; }
        String[] exNames = {"Yok", "Adım", "Nabız", "Kalori", "Hareket", "Kalpli adam", "Kronometre", "Pil"};
        for (JSONObject d : ds) {
            LinearLayout r = hbox();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setBackground(round(CARD2, 14));
            r.setPadding(dp(8), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.setMargins(0, dp(4), 0, dp(4));
            c.addView(r, rl);
            ImageView th = new ImageView(this);
            th.setScaleType(ImageView.ScaleType.CENTER_CROP);
            th.setBackground(round(0xFF000000, 8));
            th.setClipToOutline(true);
            try { th.setImageBitmap(hwDraftThumb(d, 70, 100)); } catch (Exception ignored) { }
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(dp(35), dp(50));
            tl.setMargins(0, 0, dp(12), 0);
            r.addView(th, tl);
            LinearLayout tx = vbox();
            TextView n = tv(d.optString("name"), 15, TXT);
            n.setTypeface(Typeface.DEFAULT_BOLD);
            tx.addView(n);
            int ex = d.optInt("ex", 1);
            String theme = d.optString("theme");
            for (int i = 0; i < Face.HW_THEME_KEYS.length; i++) if (Face.HW_THEME_KEYS[i].equals(theme)) theme = Face.HW_THEME_NAMES[i];
            tx.addView(tv(theme + " · saat " + (d.optInt("pos") == 0 ? "üstte" : "altta") + " · stil " + (d.optInt("style") + 1)
                    + " · " + (ex >= 0 && ex < exNames.length ? exNames[ex] : "?"), 12, SUB));
            r.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView open = tv("Aç", 14, HW);
            open.setTypeface(Typeface.DEFAULT_BOLD);
            open.setPadding(dp(10), dp(8), dp(10), dp(8));
            open.setOnClickListener(v -> loadHwDraft(d));
            r.addView(open);
            TextView del = tv("Sil", 14, SUB);
            del.setPadding(dp(10), dp(8), dp(4), dp(8));
            del.setOnClickListener(v -> new L.Dlg(this).setTitle("\"" + d.optString("name") + "\" silinsin mi?")
                    .setMessage("Taslak ve fotoğraf kopyası telefondan silinir. Saattekine dokunulmaz.")
                    .setPositiveButton("Sil", (x, y) -> {
                        new File(hwDraftDir(), d.optString("id") + ".json").delete();
                        new File(hwDraftDir(), d.optString("id") + ".png").delete();
                        int sy = scroll.getScrollY();
                        show(tab);
                        scroll.post(() -> scroll.scrollTo(0, sy));
                    })
                    .setNegativeButton("Vazgeç", null).show());
            r.addView(del);
            r.setOnClickListener(v -> loadHwDraft(d));
        }
    }

    // ---------------- Huawei .hwt install ----------------
    static final int REQ_HWT = 17;
    ProgressBar hwFaceBar;

    void onHwtFile(Uri uri) {
        Huawei.Hwt h;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            byte[] data = readAll(in);
            if (data.length > 32 << 20) { toast("Dosya çok büyük"); return; }
            h = Huawei.parseHwt(data);
        } catch (Huawei.Err e) {
            toast(e.getMessage());
            return;
        } catch (Exception e) {
            toast("Dosya okunamadı: " + e.getMessage());
            return;
        }
        String size = Huawei.screenSize(h.screen);
        String msg = "Ad: " + (h.title.isEmpty() ? "?" : h.title)
                + (h.author.isEmpty() ? "" : "\nYapan: " + h.author)
                + "\nEkran: " + h.screen + (size != null ? " (" + size + ")" : " (bilinmiyor)")
                + "\nBoyut: " + (h.payload.length / 1024) + " KB"
                + "\n\nSaate yüklenip seçilecek. Saat bu kadranı kendi listesine ekler.";
        confirmEvet("Huawei'ye kadran yüklensin mi?", msg, "Yükle", () -> {
            ProgressBar pb = hwFaceBar;
            if (pb != null) { pb.setProgress(0); pb.setVisibility(View.VISIBLE); }
            WatchService.hw(this, "kadran yükleme", hw -> {
                hw.installWatchface(h, pct -> St.MAIN.post(() -> { if (hwFaceBar != null) hwFaceBar.setProgress(pct * 10); }));
                St.log("Huawei kadranı yüklendi: " + h.title);
                try { St.hwFaces = hw.watchfaces(); } catch (Huawei.Err ignored) { }
                return "Kadran yüklendi";
            });
        });
    }

    // ---------------- Huawei: our own face designer (HwFace builds the .hwt itself) ----------------
    JSONObject hwOwnCfg;
    HwEditor hwEd;

    String[] hwDays() {
        return L.en ? new String[]{"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"}
                : new String[]{"PZT", "SAL", "ÇAR", "PER", "CUM", "CMT", "PAZ"};
    }

    String[] hwMonths() {
        return L.en ? new String[]{"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"}
                : new String[]{"OCA", "ŞUB", "MAR", "NİS", "MAY", "HAZ", "TEM", "AĞU", "EYL", "EKİ", "KAS", "ARA"};
    }

    /** A row of colour dots; tap one to pick it. With {@code auto}, a colour of 0 is drawn as "A" (automatic). */
    final class Swatches extends View {
        final int[] colors;
        final boolean auto;
        int sel;
        java.util.function.IntConsumer onPick;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Swatches(Context c, int[] colors, boolean auto) {
            super(c);
            this.colors = colors;
            this.auto = auto;
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), dp(36));
        }

        float cell() { return getWidth() / (float) colors.length; }

        @Override protected void onDraw(Canvas c) {
            float cell = cell(), cy = getHeight() / 2f, r = Math.min(cell, getHeight()) / 2f - dp(4);
            for (int i = 0; i < colors.length; i++) {
                float cx = cell * i + cell / 2f;
                if (auto && colors[i] == 0) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(1.5f));
                    p.setColor(SUB);
                    c.drawCircle(cx, cy, r, p);
                    p.setStyle(Paint.Style.FILL);
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(r * 1.1f);
                    c.drawText("A", cx, cy + r * 0.4f, p);
                } else {
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(colors[i]);
                    c.drawCircle(cx, cy, r, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(1));
                    p.setColor(LINE);
                    c.drawCircle(cx, cy, r, p);
                }
                if (i == sel) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2));
                    p.setColor(TXT);
                    c.drawCircle(cx, cy, r + dp(3), p);
                }
            }
            p.setStyle(Paint.Style.FILL);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) return true;
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                int i = Math.max(0, Math.min(colors.length - 1, (int) (e.getX() / cell())));
                sel = i;
                invalidate();
                if (onPick != null) onPick.accept(i);
            }
            return true;
        }
    }

    static int indexOf(int[] a, int v) {
        for (int i = 0; i < a.length; i++) if (a[i] == v) return i;
        return 0;
    }

    JSONObject hwOwnConfig() {
        String s = St.s(this, "hw_own_face", null);
        if (s == null) return HwFace.defaults();
        try { return new JSONObject(s); } catch (Exception e) { return HwFace.defaults(); }
    }

    void hwOwnSave() { St.set(this, "hw_own_face", hwOwnCfg.toString()); }

    android.graphics.Bitmap hwOwnPhoto() {
        if (hwPhoto == null && hwPhotoFile().exists()) hwPhoto = android.graphics.BitmapFactory.decodeFile(hwPhotoFile().getPath());
        return hwPhoto;
    }

    void hwOwnRender() {
        if (hwEd == null || hwOwnCfg == null) return;
        HwFace.Result r = HwFace.preview(hwOwnCfg, hwOwnPhoto(), hwDays(), hwMonths());
        hwEd.set(r.preview, r.boxes);
    }

    static String hwGroupName(String g) {
        for (int i = 0; i < HwFace.GROUP_KEYS.length; i++) if (HwFace.GROUP_KEYS[i].equals(g)) return HwFace.GROUP_NAMES[i];
        return g;
    }

    /** Huawei face preview (tall screen) you can edit: tap a part to pick it, drag it to move it. */
    final class HwEditor extends View {
        android.graphics.Bitmap bmp;
        Map<String, android.graphics.Rect> boxes = new java.util.HashMap<>();
        String sel = "hours";
        Runnable onChange;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final android.graphics.Path clip = new android.graphics.Path();
        float downX, downY;
        int[] base;
        boolean dragging;
        long lastRender;

        HwEditor(Context c) { super(c); }

        void set(android.graphics.Bitmap b, Map<String, android.graphics.Rect> bx) {
            bmp = b;
            if (bx != null) boxes = bx;
            if (!boxes.containsKey(sel)) sel = "hours";
            invalidate();
        }

        float scale() { return getWidth() / (float) HwFace.W; }

        @Override protected void onDraw(Canvas c) {
            float s = scale(), w = getWidth(), h = getHeight();
            clip.reset();
            clip.addRoundRect(new RectF(0, 0, w, h), dp(22), dp(22), android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            c.drawColor(0xFF000000);
            if (bmp != null) c.drawBitmap(bmp, null, new RectF(0, 0, w, h), p);
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1));
            p.setColor(LINE);
            c.drawRoundRect(new RectF(dp(1), dp(1), w - dp(1), h - dp(1)), dp(22), dp(22), p);
            android.graphics.Rect r = boxes.get(sel);
            if (r != null) {
                float pad = dp(3);
                RectF rf = new RectF(r.left * s - pad, r.top * s - pad, r.right * s + pad, r.bottom * s + pad);
                p.setColor(dragging ? 0xFFFFFFFF : HL);
                p.setStrokeWidth(dp(2));
                p.setPathEffect(dragging ? null : new android.graphics.DashPathEffect(new float[]{dp(5), dp(4)}, 0));
                c.drawRoundRect(rf, dp(6), dp(6), p);
                p.setPathEffect(null);
            }
            p.setStyle(Paint.Style.FILL);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            float s = scale();
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN: {
                    float fx = e.getX() / s, fy = e.getY() / s;
                    String hit = null;
                    int best = Integer.MAX_VALUE, slop = 10;
                    for (Map.Entry<String, android.graphics.Rect> en : boxes.entrySet()) {
                        android.graphics.Rect r = en.getValue();
                        if (fx >= r.left - slop && fx <= r.right + slop && fy >= r.top - slop && fy <= r.bottom + slop) {
                            int area = r.width() * r.height();   // smallest wins
                            if (area < best) { best = area; hit = en.getKey(); }
                        }
                    }
                    if (hit == null) return false;
                    getParent().requestDisallowInterceptTouchEvent(true);   // don't scroll the page while dragging
                    sel = hit;
                    downX = e.getX();
                    downY = e.getY();
                    base = HwFace.pos(hwOwnCfg, hit);
                    dragging = true;
                    if (onChange != null) onChange.run();
                    invalidate();
                    return true;
                }
                case android.view.MotionEvent.ACTION_MOVE: {
                    if (!dragging) return false;
                    long now = System.currentTimeMillis();
                    if (now - lastRender < 40) return true;
                    lastRender = now;
                    moveTo(e);
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        moveTo(e);
                        dragging = false;
                        hwOwnSave();
                        if (onChange != null) onChange.run();
                        invalidate();
                    }
                    return true;
            }
            return false;
        }

        private void moveTo(android.view.MotionEvent e) {
            float s = scale();
            HwFace.setPos(hwOwnCfg, sel, base[0] + Math.round((e.getX() - downX) / s), base[1] + Math.round((e.getY() - downY) / s));
            hwOwnRender();
        }
    }

    /** A spinner row that stores its choice in hwOwnCfg and redraws. */
    Spinner hwOwnSpinner(LinearLayout c, String label, String[] names, int selected, java.util.function.IntConsumer onPick) {
        LinearLayout r = labeled(c, label);
        Spinner sp = spinner(names);
        sp.setSelection(Math.max(0, selected));
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            boolean first = true;
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                if (first) { first = false; return; }   // the initial selection is not a change
                onPick.accept(pos);
                hwOwnSave();
                hwOwnRender();
            }
            @Override public void onNothingSelected(AdapterView<?> a) { }
        });
        r.addView(sp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        return sp;
    }

    static int indexOf(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(v)) return i;
        return 0;
    }

    /** Rebuilds the screen with the current design, keeping the scroll position. */
    void hwOwnReload() {
        hwOwnSave();
        int y = scroll.getScrollY();
        show(tab);
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    void buildHuaweiOwnFace(LinearLayout c) {
        hwOwnCfg = hwOwnConfig();
        hint(c, "Kadranı uygulama kendisi üretir: saat, dakika, gün ve tarih senin seçtiğin yerde ve renkte olur. "
                + "Saatin kadran listesine ayrı bir kadran olarak eklenir.");

        // ready-made designs: tap one to start from it
        label(c, "Hazır tasarımlar");
        LinearLayout pr = hbox();
        pr.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(pr);
        for (int i = 0; i < HwFace.PRESET_KEYS.length; i++) {
            String key = HwFace.PRESET_KEYS[i];
            LinearLayout card = vbox();
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackground(round(0xFF000000, 12));
            iv.setClipToOutline(true);
            iv.setImageBitmap(HwFace.preview(HwFace.preset(key), null, hwDays(), hwMonths()).preview);
            card.addView(iv, new LinearLayout.LayoutParams(dp(84), dp(120)));
            TextView n = tv(HwFace.PRESET_NAMES[i], 12, TXT);
            n.setGravity(Gravity.CENTER);
            card.addView(n);
            card.setOnClickListener(v -> {
                hwOwnCfg = HwFace.preset(key);
                hwOwnReload();
            });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            pr.addView(card, cl);
        }

        label(c, "Tasarım");
        hwEd = new HwEditor(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(196), dp(280));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, dp(6), 0, dp(4));
        c.addView(hwEd, lp);
        TextView how = tv("Bir öğeye dokun, sürükleyerek taşı", 12, HL);
        how.setGravity(Gravity.CENTER);
        c.addView(how);

        LinearLayout lr = row(c);
        for (int i = 0; i < HwFace.LAYOUT_KEYS.length; i++) {
            String key = HwFace.LAYOUT_KEYS[i];
            btn(lr, HwFace.LAYOUT_NAMES[i], SECONDARY, v -> {
                HwFace.applyLayout(hwOwnCfg, key);
                hwOwnReload();
            });
        }

        hwOwnSpinner(c, "Tema", HwFace.THEME_NAMES, indexOf(HwFace.THEME_KEYS, hwOwnCfg.optString("theme", "gece")), pos -> {
            try { hwOwnCfg.put("theme", HwFace.THEME_KEYS[pos]); } catch (Exception ignored) { }
            if (hwOwnPhotoVis != null) hwOwnPhotoVis.run();
        });
        // plain colour / gradient backgrounds
        LinearLayout bgBox = vbox();
        c.addView(bgBox);
        TextView bg1Label = tv("Arka plan rengi", 14, SUB);
        bgBox.addView(bg1Label);
        Swatches bg1 = new Swatches(this, HwFace.BG_COLORS, false);
        bg1.sel = indexOf(HwFace.BG_COLORS, hwOwnCfg.optInt("bg1", HwFace.BG_COLORS[2]));
        bg1.onPick = i -> { try { hwOwnCfg.put("bg1", HwFace.BG_COLORS[i]); } catch (Exception ignored) { } hwOwnSave(); hwOwnRender(); };
        bgBox.addView(bg1);
        TextView bg2Label = tv("Alttaki renk", 14, SUB);
        bgBox.addView(bg2Label);
        Swatches bg2 = new Swatches(this, HwFace.BG_COLORS, false);
        bg2.sel = indexOf(HwFace.BG_COLORS, hwOwnCfg.optInt("bg2", HwFace.BG_COLORS[0]));
        bg2.onPick = i -> { try { hwOwnCfg.put("bg2", HwFace.BG_COLORS[i]); } catch (Exception ignored) { } hwOwnSave(); hwOwnRender(); };
        bgBox.addView(bg2);
        LinearLayout photoBox = vbox();
        c.addView(photoBox);
        btn(row(photoBox), "Fotoğraf seç", SECONDARY, v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(Intent.createChooser(i, "Kadran arka planı"), REQ_FACE_PHOTO); }
            catch (Exception e) { toast("Galeri açılamadı"); }
        });
        hint(photoBox, "Fotoğraflı kadran daha büyük olur, yüklemesi daha uzun sürer.");
        Runnable photoVis = () -> {
            String th = hwOwnCfg.optString("theme");
            photoBox.setVisibility("foto".equals(th) ? View.VISIBLE : View.GONE);
            boolean plain = "renk".equals(th), grad = "gecis".equals(th);
            bgBox.setVisibility(plain || grad ? View.VISIBLE : View.GONE);
            bg1Label.setText(L.t(grad ? "Üstteki renk" : "Arka plan rengi"));
            bg2Label.setVisibility(grad ? View.VISIBLE : View.GONE);
            bg2.setVisibility(grad ? View.VISIBLE : View.GONE);
        };
        photoVis.run();
        hwOwnPhotoVis = photoVis;
        hwOwnSpinner(c, "Yazı tipi", HwFace.FONT_NAMES, indexOf(HwFace.FONT_KEYS, hwOwnCfg.optString("font", "condensed")), pos -> {
            try { hwOwnCfg.put("font", HwFace.FONT_KEYS[pos]); } catch (Exception ignored) { }
        });
        hwOwnSpinner(c, "Rakam efekti", HwFace.FX_NAMES, indexOf(HwFace.FX_KEYS, hwOwnCfg.optString("fx", "none")), pos -> {
            try { hwOwnCfg.put("fx", HwFace.FX_KEYS[pos]); } catch (Exception ignored) { }
        });
        hwOwnSpinner(c, "Süs", HwFace.DECO_NAMES, indexOf(HwFace.DECO_KEYS, hwOwnCfg.optString("deco", "none")), pos -> {
            try { hwOwnCfg.put("deco", HwFace.DECO_KEYS[pos]); } catch (Exception ignored) { }
        });

        // selected part: name, position, fine moves
        LinearLayout selBox = vbox();
        selBox.setBackground(round(CARD2, 14));
        selBox.setPadding(dp(14), dp(10), dp(14), dp(12));
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbl.setMargins(0, dp(10), 0, dp(4));
        c.addView(selBox, sbl);
        LinearLayout sh = hbox();
        sh.setGravity(Gravity.CENTER_VERTICAL);
        TextView selName = tv("", 16, TXT);
        selName.setTypeface(Typeface.DEFAULT_BOLD);
        sh.addView(selName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView posTxt = tv("", 12, SUB);
        sh.addView(posTxt);
        selBox.addView(sh);

        TextView colLabel = tv("Renk", 14, SUB);
        colLabel.setPadding(0, dp(8), 0, 0);
        selBox.addView(colLabel);
        Swatches col = new Swatches(this, HwFace.COLORS, true);
        selBox.addView(col);
        TextView col2Label = tv("Geçiş rengi (aşağı doğru)", 14, SUB);
        col2Label.setPadding(0, dp(8), 0, 0);
        selBox.addView(col2Label);
        Swatches col2 = new Swatches(this, HwFace.COLORS, true);   // "A" here = no fade
        selBox.addView(col2);
        col2.onPick = i -> {
            HwFace.setColor2(hwOwnCfg, hwEd.sel, HwFace.COLORS[i]);
            hwOwnSave();
            hwOwnRender();
        };

        LinearLayout szRow = hbox();
        szRow.setGravity(Gravity.CENTER_VERTICAL);
        szRow.setPadding(0, dp(8), 0, 0);
        TextView szLabel = tv("Boyut", 14, SUB);
        szRow.addView(szLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView szVal = tv("", 12, SUB);
        szRow.addView(szVal);
        selBox.addView(szRow);
        android.widget.SeekBar sz = new android.widget.SeekBar(this);
        sz.setProgressTintList(ColorStateList.valueOf(accent));
        sz.setThumbTintList(ColorStateList.valueOf(accent));
        selBox.addView(sz);

        boolean[] quiet = {false};   // true while the controls are being set from the selection
        Runnable showSel = () -> {
            String g = hwEd.sel;
            selName.setText(L.t(hwGroupName(g)));
            int[] p = HwFace.pos(hwOwnCfg, g);
            posTxt.setText("x " + p[0] + " · y " + p[1]);
            col.sel = indexOf(HwFace.COLORS, HwFace.storedColor(hwOwnCfg, g));
            col.invalidate();
            boolean fade = HwFace.canFade(g);
            col2Label.setVisibility(fade ? View.VISIBLE : View.GONE);
            col2.setVisibility(fade ? View.VISIBLE : View.GONE);
            col2.sel = indexOf(HwFace.COLORS, HwFace.storedColor2(hwOwnCfg, g));
            col2.invalidate();
            int[] range = HwFace.sizeRange(g);
            int v = HwFace.sizeOf(hwOwnCfg, g);
            quiet[0] = true;
            sz.setMax(range[1] - range[0]);
            sz.setProgress(v - range[0]);
            quiet[0] = false;
            szLabel.setText(L.t("line".equals(g) ? "Uzunluk" : "Boyut"));
            szVal.setText(v + " px");
        };
        hwEd.onChange = showSel;
        col.onPick = i -> {
            HwFace.setColor(hwOwnCfg, hwEd.sel, HwFace.COLORS[i]);
            hwOwnSave();
            hwOwnRender();
        };
        long[] lastSize = {0};
        sz.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int prog, boolean fromUser) {
                if (quiet[0] || !fromUser) return;
                String g = hwEd.sel;
                int v = HwFace.sizeRange(g)[0] + prog;
                HwFace.setSize(hwOwnCfg, g, v);
                szVal.setText(v + " px");
                long now = System.currentTimeMillis();
                if (now - lastSize[0] < 60) return;
                lastSize[0] = now;
                hwOwnRender();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {
                int[] p = HwFace.pos(hwOwnCfg, hwEd.sel);   // keep it on the screen at the new size
                HwFace.setPos(hwOwnCfg, hwEd.sel, p[0], p[1]);
                hwOwnSave();
                hwOwnRender();
                showSel.run();
            }
        });

        LinearLayout ar = row(selBox);
        String[] arrows = {"←", "↑", "↓", "→", "Sıfırla"};
        int[][] moves = {{-4, 0}, {0, -4}, {0, 4}, {4, 0}, null};
        for (int i = 0; i < arrows.length; i++) {
            int[] mv = moves[i];
            btn(ar, arrows[i], SECONDARY, v -> {
                String g = hwEd.sel;
                if (mv == null) HwFace.resetPart(hwOwnCfg, g);
                else { int[] p = HwFace.pos(hwOwnCfg, g); HwFace.setPos(hwOwnCfg, g, p[0] + mv[0], p[1] + mv[1]); }
                hwOwnSave();
                hwOwnRender();
                showSel.run();
            });
        }

        label(c, "Gösterilecekler");
        // part on / off; the last one is a setting, not a part
        String[][] opts = {{"show_date", "Gün ve tarih", "date"}, {"show_line", "Çizgi", "line"},
                {"show_colon", "İki nokta", "colon"}, {"show_text", "Kendi yazım", "text"},
                {"show_month", "Ay (deneysel)", "month"}, {"hide_zero", "Baştaki 0'ı gizle", null}};
        EditText textField = new EditText(this);
        LinearLayout wr = null;
        for (int k = 0; k < opts.length; k++) {
            String[] o = opts[k];
            if (k % 2 == 0) wr = row(c);   // two per row
            CheckBox cb = check(o[1]);
            cb.setChecked(o[2] == null ? hwOwnCfg.optBoolean(o[0], false) : hwOwnCfg.optBoolean(o[0], HwFace.shown(hwOwnCfg, o[2])));
            cb.setOnCheckedChangeListener((b, checked) -> {
                try { hwOwnCfg.put(o[0], checked); } catch (Exception ignored) { }
                hwOwnSave();
                if (checked && o[2] != null) hwEd.sel = o[2];
                if ("text".equals(o[2])) {
                    textField.setVisibility(checked ? View.VISIBLE : View.GONE);
                    if (checked && HwFace.text(hwOwnCfg).isEmpty()) textField.requestFocus();
                }
                hwOwnRender();
                showSel.run();
            });
            wr.addView(cb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        styleField(textField);
        textField.setHint(L.t("Kadranda yazacak söz (en çok 24 harf)"));
        textField.setSingleLine(true);
        textField.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24)});
        textField.setText(hwOwnCfg.optString("text", ""));
        textField.setVisibility(hwOwnCfg.optBoolean("show_text", false) ? View.VISIBLE : View.GONE);
        textField.addTextChangedListener(new Watcher(s -> {
            if (s.equals(hwOwnCfg.optString("text", ""))) return;
            try { hwOwnCfg.put("text", s); } catch (Exception ignored) { }
            hwOwnSave();
            if (!s.isEmpty()) hwEd.sel = "text";
            hwOwnRender();
            showSel.run();
        }));
        LinearLayout.LayoutParams tfl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tfl.setMargins(0, dp(4), 0, dp(4));
        c.addView(textField, tfl);

        ProgressBar pb = progress(c);
        pb.setVisibility(View.GONE);
        LinearLayout br = row(c);
        btn(br, "Varsayılana dön", SECONDARY, v -> {
            hwOwnCfg = HwFace.defaults();
            hwOwnReload();
        });
        btn(br, "Saate yükle", PRIMARY, v -> {
            HwFace.Result r;
            try { r = HwFace.build(hwOwnCfg, hwOwnPhoto(), hwDays(), hwMonths(), "Wristfree"); }
            catch (Exception e) { toast("Kadran oluşturulamadı: " + e.getMessage()); return; }
            try {   // also kept as a file, so it can be checked on a computer
                File dir = getExternalFilesDir(null);
                if (dir != null) try (java.io.FileOutputStream o = new java.io.FileOutputStream(new File(dir, "wristfree_face.hwt"))) {
                    o.write(HwFace.hwtFile(r));
                }
            } catch (Exception e) { St.log("Kadran dosyası kaydedilemedi: " + e.getMessage()); }
            confirmEvet("Huawei'ye kadran yüklensin mi?",
                    "Tasarladığın kadran saate yüklenip seçilecek. Saat kabul etmezse hata verir, saatte bir şey değişmez.",
                    "Yükle", () -> {
                        pb.setProgress(0);
                        pb.setVisibility(View.VISIBLE);
                        WatchService.hw(this, "kadran yükleme", hw -> {
                            hw.installWatchface(r.hwt, pct -> St.MAIN.post(() -> pb.setProgress(pct * 10)));
                            St.log("Huawei: kendi kadranımız yüklendi (" + r.hwt.payload.length / 1024 + " KB)");
                            try { St.hwFaces = hw.watchfaces(); } catch (Huawei.Err ignored) { }
                            return "Kadran yüklendi";
                        });
                    });
        });

        hwOwnRender();
        showSel.run();
    }

    Runnable hwOwnPhotoVis;

    static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        return o.toByteArray();
    }

    // ---------------- Settings ----------------
    void buildSettings() {
        LinearLayout c = card("Dil / Language");
        LinearLayout lr = row(c);
        btn(lr, "Türkçe", L.en ? SECONDARY : PRIMARY, v -> { if (L.en) { L.set(this, false); recreate(); } });
        btn(lr, "English", L.en ? PRIMARY : SECONDARY, v -> { if (!L.en) { L.set(this, true); recreate(); } });

        c = card("Bağlantı");
        RadioGroup rg = new RadioGroup(this);
        RadioButton a = radio("Sadece uygulama açıkken"), b = radio("Saat yakına gelince (Android yakınlık algılaması)");
        rg.addView(a);
        rg.addView(b);
        (St.presence(this) ? b : a).setChecked(true);
        rg.setOnCheckedChangeListener((g, id) -> {
            boolean pres = id == b.getId();
            St.set(this, "mode", pres ? "presence" : "app");
            observe(pres);
            refresh();
        });
        c.addView(rg);
        hint(c, "Arkada sürekli çalışan servis yok. 'Yakına gelince' modu için saatleri aşağıda bir kez tanıt.");
        divider(c);
        JSONObject en = new JSONObject();
        try {
            en.put("en_hw", St.on(this, "en_hw", true)).put("en_hl", St.on(this, "en_hl", true))
                    .put("auto_open", St.on(this, "auto_open", false));
        } catch (Exception ignored) { }
        Switch s0 = fSwitch(c, "Uygulama açılınca otomatik bağlan", en, "auto_open");
        s0.setOnCheckedChangeListener((v, on) -> St.set(this, "auto_open", on));
        hint(c, "Saat aynı anda tek cihaza bağlanır: telefonu kullanırken bilgisayardaki paneli kapat.");

        c = card("Saatlerim");
        hint(c, "Kullandığın saatlere dokun; yalnızca seçtiklerin görünür ve bağlanır.");
        boolean[] ua = {useHw()}, ub = {useHl()};
        Runnable[] pa = new Runnable[2];
        pa[0] = watchCard(c, "Huawei Watch Fit 2", HW_DESC, HW, false, ua, () -> {
            if (!ua[0] && !ub[0]) { ua[0] = true; toast("En az bir saat seçili kalmalı"); return; }
            St.set(this, "en_hw", ua[0]);
            applyWatchChoice(true);
        });
        pa[1] = watchCard(c, "Haylou Solar", HL_DESC, HL, true, ub, () -> {
            if (!ua[0] && !ub[0]) { ub[0] = true; toast("En az bir saat seçili kalmalı"); return; }
            St.set(this, "en_hl", ub[0]);
            applyWatchChoice(true);
        });

        buildBackgroundCard();

        c = card("Bildirim iletimi");
        bindStatus(c, () -> listenerEnabled(), "Bildirim erişimi açık", "Bildirim erişimi kapalı");
        btn(row(c), "Bildirim erişimi ayarı", SECONDARY, v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        c = fold("set_apps", "İletilecek uygulamalar", () -> St.fwd(this).size() + " uygulama seçili");
        EditText search = new EditText(this);
        styleField(search);
        search.setHint("Uygulama ara");
        search.setSingleLine(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(4), 0, dp(6));
        c.addView(search, slp);
        LinearLayout apps = vbox();
        hint(apps, "Uygulamalar yükleniyor…");
        c.addView(apps);
        loadApps(apps, search);

        c = card("Saat ve konum");
        bind(c, 15, TXT, () -> new java.text.SimpleDateFormat("dd.MM.yyyy  HH:mm", new Locale("tr", "TR"))
                .format(new java.util.Date(St.now(this))) + (St.on(this, "auto_time", true) ? "" : "  (elle)"));
        bind(c, 13, SUB, () -> "Konum: " + St.city(this)
                + (Loc.auto(this) ? (Loc.allowed(this) ? "  (telefondan)" : "  (konum izni yok)") : "  (elle)"));
        Switch autoTime = plainSwitch(c, "Saati telefondan al", St.on(this, "auto_time", true));
        autoTime.setOnCheckedChangeListener((v, on) -> { St.set(this, "auto_time", on); if (on) sendTimeToWatches(); refresh(); });
        Switch autoLoc = plainSwitch(c, "Konumu telefondan al", Loc.auto(this));
        autoLoc.setOnCheckedChangeListener((v, on) -> {
            St.set(this, "auto_loc", on);
            if (on) askLocation();
            refresh();
        });
        Switch aw = plainSwitch(c, "Hava durumunu saatte bir gönder", St.on(this, "auto_weather", true));
        aw.setOnCheckedChangeListener((v, on) -> St.set(this, "auto_weather", on));
        Switch as = plainSwitch(c, "Huawei geçmişini saatte bir çek", St.on(this, "auto_sync", true));
        as.setOnCheckedChangeListener((v, on) -> St.set(this, "auto_sync", on));

        c = fold("set_manual", "Elle saat ve konum", () -> "Otomatik kapalıyken kullanılır");
        // date picker, then time picker
        final java.util.Calendar want = java.util.Calendar.getInstance();
        want.setTimeInMillis(St.now(this));
        want.set(java.util.Calendar.SECOND, 0);
        TextView dtf = pickField(c, "Zaman");
        Runnable showDt = () -> dtf.setText(new java.text.SimpleDateFormat("dd.MM.yyyy  HH:mm", Locale.US).format(want.getTime()));
        showDt.run();
        dtf.setOnClickListener(v -> new android.app.DatePickerDialog(this, (pk, yy, mm, dd) -> {
            want.set(yy, mm, dd);
            showDt.run();
            new android.app.TimePickerDialog(this, (tp, h, m) -> {
                want.set(java.util.Calendar.HOUR_OF_DAY, h);
                want.set(java.util.Calendar.MINUTE, m);
                showDt.run();
            }, want.get(java.util.Calendar.HOUR_OF_DAY), want.get(java.util.Calendar.MINUTE), true).show();
        }, want.get(java.util.Calendar.YEAR), want.get(java.util.Calendar.MONTH), want.get(java.util.Calendar.DAY_OF_MONTH)).show());
        btn(row(c), "Bu zamanı saatlere gönder", SECONDARY, v -> {
            St.p(this).edit().putLong("time_offset", want.getTimeInMillis() - System.currentTimeMillis()).putBoolean("auto_time", false).apply();
            autoTime.setChecked(false);
            sendTimeToWatches();
        });
        divider(c);
        JSONObject w = new JSONObject();
        try {
            w.put("city", St.city(this)).put("label", St.label(this)).put("lat", St.lat(this)).put("lon", St.lon(this));
        } catch (Exception ignored) { }
        fText(c, "Şehir (Huawei)", w, "city", null);
        fText(c, "Kısa ad (Haylou)", w, "label", "4 harf").setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
        fText(c, "Enlem", w, "lat", "39.925").setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        fText(c, "Boylam", w, "lon", "32.837").setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        btn(row(c), "Konumu kaydet", PRIMARY, v -> {
            if (Loc.auto(this)) { toast("Önce 'Konumu telefondan al'ı kapat"); return; }
            St.p(this).edit().putString("city", w.optString("city")).putString("label", w.optString("label"))
                    .putString("lat", w.optString("lat")).putString("lon", w.optString("lon")).apply();
            Weather.cache = null;
            refresh();
            toast("Kaydedildi");
        });

        c = fold("set_watches", "Saatler ve eşleştirme", () -> bonded() ? "Huawei eşleşmiş" : "Huawei eşleşmemiş");
        fMac(c, "Huawei MAC", St.hwMac(this), x -> { St.set(this, "hw_mac", x); refresh(); });
        bindStatus(c, this::bonded, "Bluetooth eşleşmesi var", "Bluetooth eşleşmesi yok – önce eşleştir");
        LinearLayout r = row(c);
        btn(r, "Huawei'yi eşleştir", SECONDARY, v -> bond());
        btn(r, "Bluetooth ayarları", SECONDARY, v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        divider(c);
        bind(c, 13, SUB, () -> "Haylou adresi: " + St.s(this, "hl_addr", "ilk bağlantıda aranır"));
        btn(row(c), "Haylou'yu yeniden ara", SECONDARY, v -> { St.p(this).edit().remove("hl_addr").apply(); refresh(); toast("Sonraki bağlantıda aranacak"); });
        divider(c);
        label(c, "Yakınlık tanıtma");
        bind(c, 13, SUB, () -> {
            List<String> l = associations();
            return l.isEmpty() ? "Tanıtılmış saat yok" : "Tanıtılan: " + String.join(", ", l);
        });
        r = row(c);
        btn(r, "Huawei'yi tanıt", SECONDARY, v -> associate(true));
        btn(r, "Haylou'yu tanıt", SECONDARY, v -> associate(false));
    }

    void buildLog() {
        LinearLayout c = card("Günlük");
        btn(row(c), "Panoya kopyala", SECONDARY, v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Wristfree log", St.logText()));
            toast("Kopyalandı");
        });
        TextView t = tv("", 11, TXT);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setLineSpacing(dp(2), 1f);
        t.setPadding(0, dp(8), 0, 0);
        L.skip(t);   // developer output, stays as written
        c.addView(t);
        binders.add(() -> t.setText(St.logText()));
    }

    // ---------------- Bluetooth / Companion ----------------
    boolean bonded() {
        try {
            BluetoothAdapter ad = getSystemService(BluetoothManager.class).getAdapter();
            return ad != null && ad.getRemoteDevice(St.hwMac(this)).getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (Exception e) { return false; }
    }

    void bond() {
        try {
            BluetoothAdapter ad = getSystemService(BluetoothManager.class).getAdapter();
            BluetoothDevice d = ad.getRemoteDevice(St.hwMac(this));
            if (d.getBondState() == BluetoothDevice.BOND_BONDED) { toast("Zaten eşleşmiş"); return; }
            ad.cancelDiscovery();
            toast(d.createBond() ? "Eşleştirme istendi – telefonda ve saatte onaylayın" : "Eşleştirme başlatılamadı");
        } catch (Exception e) {
            toast("Eşleştirme: " + e.getMessage());
        }
    }

    @SuppressWarnings("deprecation")
    List<String> associations() {
        try {
            return getSystemService(CompanionDeviceManager.class).getAssociations();
        } catch (Exception e) { return new ArrayList<>(); }
    }

    void observe(boolean on) {
        CompanionDeviceManager cdm = getSystemService(CompanionDeviceManager.class);
        for (String a : associations()) {
            try {
                if (on) cdm.startObservingDevicePresence(a); else cdm.stopObservingDevicePresence(a);
            } catch (Exception e) {
                St.log("Yakınlık izleme (" + a + "): " + e.getMessage());
            }
        }
        if (on && associations().isEmpty()) toast("Şimdi 'Saatler ve eşleştirme'den saatleri tanıtın");
    }

    void associate(boolean huawei) {
        CompanionDeviceManager cdm = getSystemService(CompanionDeviceManager.class);
        AssociationRequest.Builder rb = new AssociationRequest.Builder().setSingleDevice(true);
        if (huawei) {
            rb.addDeviceFilter(new BluetoothDeviceFilter.Builder().setAddress(St.hwMac(this)).build());
        } else {
            BluetoothLeDeviceFilter.Builder f = new BluetoothLeDeviceFilter.Builder().setNamePattern(Pattern.compile("Haylou.*"));
            String addr = St.s(this, "hl_addr", null);
            if (addr != null) f.setScanFilter(new ScanFilter.Builder().setDeviceAddress(addr).build());
            rb.addDeviceFilter(f.build());
        }
        toast(huawei ? "Huawei aranıyor…" : "Haylou aranıyor… saatin ekranını açın");
        try {
            cdm.associate(rb.build(), new CompanionDeviceManager.Callback() {
                @Override @SuppressWarnings("deprecation")
                public void onDeviceFound(IntentSender sender) {
                    try {
                        startIntentSenderForResult(sender, huawei ? REQ_CDM_HW : REQ_CDM_HL, null, 0, 0, 0);
                    } catch (Exception e) {
                        toast("Onay penceresi açılamadı: " + e.getMessage());
                    }
                }

                @Override public void onFailure(CharSequence error) {
                    toast("Tanıtılamadı: " + error);
                }
            }, null);
        } catch (Exception e) {
            toast("Tanıtılamadı: " + e.getMessage());
        }
    }

    @Override @SuppressWarnings("deprecation")
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CONTACT) {
            if (res == RESULT_OK && data != null && data.getData() != null) addContact(data.getData());
            return;
        }
        if (req == REQ_FACE_PHOTO) {
            if (res == RESULT_OK && data != null && data.getData() != null) onFacePhoto(data.getData());
            return;
        }
        if (req == REQ_HWT) {
            if (res == RESULT_OK && data != null && data.getData() != null) onHwtFile(data.getData());
            return;
        }
        if ((req != REQ_CDM_HW && req != REQ_CDM_HL) || res != RESULT_OK || data == null) return;
        Parcelable p = data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE);
        String addr = null;
        if (p instanceof ScanResult) addr = ((ScanResult) p).getDevice().getAddress();
        else if (p instanceof BluetoothDevice) addr = ((BluetoothDevice) p).getAddress();
        if (req == REQ_CDM_HL && addr != null) St.set(this, "hl_addr", addr);
        toast("Saat tanıtıldı" + (addr != null ? " (" + addr + ")" : ""));
        if (St.presence(this)) observe(true);
        refresh();
    }

    List<String[]> contacts() {
        List<String[]> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(St.s(this, "hw_contacts", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONArray x = a.getJSONArray(i);
                l.add(new String[]{x.getString(0), x.getString(1)});
            }
        } catch (Exception ignored) { }
        return l;
    }

    /** Sends the current (automatic or manual) time to whichever watches are connected. */
    void sendTimeToWatches() {
        WatchService s = WatchService.inst;
        if (s == null) { toast("Saatler bağlı değil – bağlanınca gönderilir"); return; }
        if (s.hw != null && s.hw.ready) WatchService.hw(this, "saat", h -> { h.setTime(); return "Huawei saati ayarlandı"; });
        if (s.hl != null && s.hl.ready) WatchService.hl(this, "saat", h -> { h.syncTime(); return "Haylou saati ayarlandı"; });
        refresh();
    }

    void askLocation() {
        if (Loc.allowed(this)) { updateLocation(); return; }
        requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC_PERM);
    }

    void updateLocation() {
        new Thread(() -> {
            if (Loc.update(this)) runOnUiThread(() -> { toast("Konum: " + St.s(this, "city", "")); refresh(); });
        }).start();
    }

    void saveContacts(List<String[]> l) {
        JSONArray a = new JSONArray();
        for (String[] x : l) a.put(new JSONArray().put(x[0]).put(x[1]));
        St.set(this, "hw_contacts", a.toString());
    }

    /** Checkbox list of all contacts with a phone number, with a search box; the current list is pre-ticked. */
    void pickContacts() {
        new Thread(() -> {
            List<String[]> all = new ArrayList<>();
            Set<String> seen = new java.util.HashSet<>();
            try (Cursor cur = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC")) {
                while (cur != null && cur.moveToNext()) {
                    String name = cur.getString(0), num = cur.getString(1);
                    if (num == null) continue;
                    num = num.replaceAll("[^0-9+]", "");
                    if (num.isEmpty() || !seen.add(num)) continue;
                    all.add(new String[]{name == null || name.isEmpty() ? num : name, num});
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast("Rehber okunamadı: " + e.getMessage()));
                return;
            }
            runOnUiThread(() -> showContactPicker(all));
        }).start();
    }

    void showContactPicker(List<String[]> all) {
        if (all.isEmpty()) { toast("Rehberde numaralı kişi yok"); return; }
        Set<String> chosen = new java.util.LinkedHashSet<>();
        for (String[] x : contacts()) chosen.add(x[1]);
        LinearLayout root = vbox();
        root.setPadding(dp(16), dp(8), dp(16), 0);
        EditText search = new EditText(this);
        styleField(search);
        search.setHint("Ara");
        search.setSingleLine(true);
        root.addView(search);
        TextView count = tv("", 12, SUB);
        root.addView(count);
        LinearLayout list = vbox();
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)));
        Runnable updateCount = () -> count.setText(chosen.size() + " seçili (saat genelde en fazla 10 kişi alır)");
        List<CheckBox> boxes = new ArrayList<>();
        for (String[] x : all) {
            CheckBox cb = check(x[0] + "\n" + x[1]);
            cb.setChecked(chosen.contains(x[1]));
            cb.setTag(x);
            cb.setOnCheckedChangeListener((bb, on) -> {
                if (on) chosen.add(x[1]); else chosen.remove(x[1]);
                updateCount.run();
            });
            boxes.add(cb);
            list.addView(cb);
        }
        updateCount.run();
        search.addTextChangedListener(new Watcher(q -> {
            String s = q.toLowerCase(new Locale("tr", "TR"));
            for (CheckBox cb : boxes) {
                String[] x = (String[]) cb.getTag();
                boolean show = s.isEmpty() || x[0].toLowerCase(new Locale("tr", "TR")).contains(s) || x[1].contains(s);
                cb.setVisibility(show ? View.VISIBLE : View.GONE);
            }
        }));
        new L.Dlg(this).setTitle("Saate gidecek kişiler").setView(root)
                .setPositiveButton("Tamam", (d, w) -> {
                    // keep the existing order, then add new picks in alphabetical order
                    List<String[]> out = new ArrayList<>();
                    for (String[] x : contacts()) if (chosen.contains(x[1])) out.add(x);
                    Set<String> have = new java.util.HashSet<>();
                    for (String[] x : out) have.add(x[1]);
                    for (String[] x : all) if (chosen.contains(x[1]) && have.add(x[1])) out.add(x);
                    saveContacts(out);
                    toast(out.size() + " kişi seçildi – Saate gönder'e dokun");
                    refresh();
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    /** The picked contact is readable without the contacts permission (the picker grants access to that one row). */
    void addContact(Uri uri) {
        try (Cursor cur = getContentResolver().query(uri, new String[]{
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
            if (cur == null || !cur.moveToFirst()) { toast("Kişi okunamadı"); return; }
            String name = cur.getString(0), num = cur.getString(1);
            if (num == null || num.trim().isEmpty()) { toast("Numara yok"); return; }
            num = num.replaceAll("[^0-9+]", "");
            List<String[]> l = contacts();
            for (String[] x : l) if (x[1].equals(num)) { toast("Zaten listede"); return; }
            if (l.size() >= 20) { toast("Liste dolu"); return; }
            l.add(new String[]{name == null || name.isEmpty() ? num : name, num});
            JSONArray a = new JSONArray();
            for (String[] x : l) a.put(new JSONArray().put(x[0]).put(x[1]));
            St.set(this, "hw_contacts", a.toString());
            toast(name + " eklendi");
            refresh();
        } catch (Exception e) {
            toast("Kişi okunamadı: " + e.getMessage());
        }
    }

    boolean listenerEnabled() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(getPackageName());
    }

    /** App list for notification forwarding: selected apps first, filtered by the search box. */
    void loadApps(LinearLayout box, EditText search) {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Map<String, String> m = new LinkedHashMap<>();
            m.put("com.samsung.android.incallui", "Gelen arama ekranı (Samsung)");
            m.put("com.android.server.telecom", "Arama servisi (Android)");
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<String[]> list = new ArrayList<>();
            for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || m.containsKey(pkg)) continue;
                boolean dup = false;
                for (String[] x : list) if (x[0].equals(pkg)) { dup = true; break; }
                if (!dup) list.add(new String[]{pkg, ri.loadLabel(pm).toString()});
            }
            Set<String> sel = St.fwd(this);
            Collections.sort(list, (x, y) -> {
                boolean a = sel.contains(x[0]), b = sel.contains(y[0]);
                if (a != b) return a ? -1 : 1;
                return x[1].compareToIgnoreCase(y[1]);
            });
            for (String[] x : list) m.put(x[0], x[1]);
            runOnUiThread(() -> {
                box.removeAllViews();
                List<CheckBox> boxes = new ArrayList<>();
                for (Map.Entry<String, String> e : m.entrySet()) {
                    CheckBox cb = check(e.getValue());
                    cb.setTag(e.getValue());
                    cb.setChecked(sel.contains(e.getKey()));
                    cb.setOnCheckedChangeListener((v, on) -> {
                        Set<String> s = St.fwd(this);
                        if (on) s.add(e.getKey()); else s.remove(e.getKey());
                        St.setFwd(this, s);
                        refresh();
                    });
                    boxes.add(cb);
                    box.addView(cb);
                }
                search.addTextChangedListener(new Watcher(q -> {
                    String s = q.toLowerCase(new Locale("tr", "TR"));
                    for (CheckBox cb : boxes)
                        cb.setVisibility(s.isEmpty() || ((String) cb.getTag()).toLowerCase(new Locale("tr", "TR")).contains(s)
                                ? View.VISIBLE : View.GONE);
                }));
            });
        }).start();
    }

    // ---------------- dialogs ----------------
    void confirmEvet(String title, Runnable action) { confirmEvet(title, "Bu işlem geri alınamaz.", "Sıfırla", action); }

    void confirmEvet(String title, String message, String okText, Runnable action) {
        EditText e = new EditText(this);
        e.setHint("Onay için EVET yazın");
        new L.Dlg(this).setTitle(title).setMessage(message).setView(e)
                .setPositiveButton(okText, (d, w) -> {
                    String typed = e.getText().toString().trim();
                    if ("EVET".equals(typed) || (L.en && "YES".equals(typed))) action.run(); else toast("İptal edildi (EVET yazılmadı)");
                })
                .setNegativeButton("Vazgeç", null).show();
    }

    void toast(String s) { Toast.makeText(this, L.t(s), Toast.LENGTH_SHORT).show(); }

    // ---------------- UI helpers ----------------
    int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    GradientDrawable outline(int stroke, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x00000000);
        g.setStroke(dp(1), stroke);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    LinearLayout vbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout hbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    TextView tv(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0, dp(2), 0, dp(2));
        return t;
    }

    void bind(LinearLayout p, float size, int color, Supplier<String> s) {
        TextView t = tv("", size, color);
        p.addView(t);
        binders.add(() -> t.setText(s.get()));
    }

    void bindBig(LinearLayout p, Supplier<String> s) {
        TextView t = tv("", 28, TXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        p.addView(t);
        binders.add(() -> t.setText(s.get()));
    }

    /** A line with a green or red dot. */
    void bindStatus(LinearLayout p, Supplier<Boolean> ok, String yes, String no) {
        TextView t = tv("", 14, TXT);
        t.setPadding(0, dp(4), 0, dp(4));
        p.addView(t);
        binders.add(() -> {
            boolean y = ok.get();
            t.setText(dotted(y ? OK_C : DANGER, y ? yes : no));
        });
    }

    CharSequence dotted(int color, String text) {
        SpannableStringBuilder sb = new SpannableStringBuilder("●  " + text);
        sb.setSpan(new ForegroundColorSpan(color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    static int stateColor(String s) {
        if ("bağlı".equals(s)) return OK_C;
        if ("bağlanıyor".equals(s)) return WARN;
        if ("bağlanamadı".equals(s) || "koptu".equals(s)) return DANGER;
        return SUB;
    }

    static String cap(String s) { return s == null || s.isEmpty() ? "" : s.substring(0, 1).toUpperCase(new Locale("tr", "TR")) + s.substring(1); }

    /** Header chip: dot, name, state, battery. */
    TextView chip(LinearLayout p, String name, Supplier<String> state, Supplier<Integer> batt) {
        TextView t = tv("", 13, TXT);
        t.setBackground(round(CARD, 20));
        t.setPadding(dp(12), dp(7), dp(14), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(8), 0);
        p.addView(t, lp);
        binders.add(() -> {
            String s = state.get();
            int b = batt.get();
            SpannableStringBuilder sb = new SpannableStringBuilder("●  " + name + "  ");
            sb.setSpan(new ForegroundColorSpan(stateColor(s)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int st = sb.length();
            sb.append(s).append("bağlı".equals(s) && b >= 0 ? "  %" + b : "");
            sb.setSpan(new ForegroundColorSpan(SUB), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            t.setText(sb);
        });
        return t;
    }

    LinearLayout cardShell() {
        LinearLayout c = vbox();
        c.setBackground(round(CARD, 16));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, dp(5));
        content.addView(c, lp);
        return c;
    }

    LinearLayout card(String title) {
        LinearLayout c = cardShell();
        TextView t = tv(title, 16, TXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 0, 0, dp(6));
        c.addView(t);
        return c;
    }

    /** Card for a watch: name, coloured state, battery, one detail line. */
    LinearLayout statusCard(String name, Supplier<String> state, Supplier<Integer> batt, Supplier<String> detail) {
        LinearLayout c = cardShell();
        c.setBackground(round(CARD, 16));
        TextView n = tv(name, 13, accent);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setLetterSpacing(0.04f);
        c.addView(n);
        LinearLayout line = hbox();
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView st = tv("", 22, TXT);
        st.setTypeface(Typeface.DEFAULT_BOLD);
        line.addView(st, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView bt = tv("", 14, TXT);
        bt.setPadding(dp(10), dp(4), dp(10), dp(4));
        line.addView(bt);
        c.addView(line);
        bind(c, 12, SUB, detail);
        binders.add(() -> {
            String s = state.get();
            st.setText(dotted(stateColor(s), cap(s)));
            int b = batt.get();
            bt.setText(b >= 0 ? "Pil %" + b : "");
            bt.setBackground(b >= 0 ? round(CARD2, 10) : null);
            bt.setTextColor(b >= 0 && b <= 15 ? DANGER : TXT);
        });
        return c;
    }

    /** Collapsible card; remembers whether it was open. Returns the body. */
    LinearLayout fold(String key, String title, Supplier<String> summary) {
        LinearLayout c = cardShell();
        c.setPadding(dp(16), dp(12), dp(12), dp(12));
        LinearLayout head = hbox();
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tb = vbox();
        TextView t = tv(title, 16, TXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        tb.addView(t);
        TextView sm = tv("", 12, SUB);
        tb.addView(sm);
        if (summary != null) binders.add(() -> sm.setText(summary.get())); else sm.setVisibility(View.GONE);
        head.addView(tb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView chev = tv("›", 26, SUB);
        chev.setGravity(Gravity.CENTER);
        head.addView(chev, new LinearLayout.LayoutParams(dp(32), dp(32)));
        c.addView(head);
        LinearLayout body = vbox();
        body.setPadding(0, dp(8), dp(4), 0);
        c.addView(body);
        boolean open = St.on(this, "fold_" + key, false);
        body.setVisibility(open ? View.VISIBLE : View.GONE);
        chev.setRotation(open ? 90 : 0);
        head.setOnClickListener(v -> {
            boolean o = body.getVisibility() != View.VISIBLE;
            body.setVisibility(o ? View.VISIBLE : View.GONE);
            chev.animate().rotation(o ? 90 : 0).setDuration(150).start();
            St.set(this, "fold_" + key, o);
        });
        return body;
    }

    void section(String text) {
        TextView t = tv(L.en ? L.t(text).toUpperCase(Locale.US) : text.toUpperCase(new Locale("tr", "TR")), 12, SUB);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(4), dp(18), 0, dp(4));
        content.addView(t);
    }

    void label(LinearLayout p, String text) {
        TextView t = tv(text, 12, SUB);
        t.setPadding(0, dp(12), 0, dp(4));
        p.addView(t);
    }

    void hint(LinearLayout p, String text) {
        TextView t = tv(text, 12, SUB);
        t.setPadding(0, dp(4), 0, dp(4));
        p.addView(t);
    }

    void divider(LinearLayout p) {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(10), 0, dp(8));
        p.addView(v, lp);
    }

    ProgressBar progress(LinearLayout p) {
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(1000);
        pb.setProgressTintList(ColorStateList.valueOf(accent));
        pb.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        lp.setMargins(0, dp(8), 0, dp(4));
        p.addView(pb, lp);
        return pb;
    }

    /** Small stat boxes, two per row. Returns the value views in order. */
    TextView[] tiles(LinearLayout p, String... labels) {
        TextView[] out = new TextView[labels.length];
        LinearLayout r = null;
        for (int i = 0; i < labels.length; i++) {
            if (i % 2 == 0) {
                r = hbox();
                r.setPadding(0, dp(4), 0, 0);
                p.addView(r);
            }
            LinearLayout t = vbox();
            t.setBackground(round(CARD2, 12));
            t.setPadding(dp(12), dp(10), dp(12), dp(10));
            t.addView(tv(labels[i], 11, SUB));
            TextView v = tv("—", 16, TXT);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            t.addView(v);
            out[i] = v;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(i % 2 == 0 ? 0 : dp(4), 0, i % 2 == 0 ? dp(4) : 0, 0);
            r.addView(t, lp);
        }
        if (labels.length % 2 == 1) r.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        return out;
    }

    /** A quick action: title and live status on the left, returns a row for buttons below. */
    LinearLayout action(LinearLayout p, String title, Supplier<String> status) {
        TextView t = tv(title, 15, TXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        p.addView(t);
        bind(p, 13, SUB, status);
        return row(p);
    }

    LinearLayout row(LinearLayout p) {
        LinearLayout r = hbox();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, 0);
        p.addView(r);
        return r;
    }

    Button btn(LinearLayout r, String text, int style, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(8), 0, dp(8), 0);
        if (style == PRIMARY) {
            b.setTextColor(0xFFFFFFFF);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(round(accent, 12));
        } else if (style == DANGER_BTN) {
            b.setTextColor(DANGER);
            b.setBackground(outline(0x66F85149, 12));
        } else {
            b.setTextColor(TXT);
            b.setBackground(round(CARD2, 12));
        }
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1);
        lp.setMargins(dp(3), dp(4), dp(3), dp(2));
        r.addView(b, lp);
        return b;
    }

    /** Old name kept for brevity: a secondary button. */
    Button addBtn(LinearLayout r, String text, View.OnClickListener l) { return btn(r, text, SECONDARY, l); }

    void smallBtn(LinearLayout p, String text, int color, boolean filled, View.OnClickListener l) {
        TextView b = tv(text, 14, filled ? 0xFFFFFFFF : TXT);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setBackground(filled ? round(color, 18) : round(CARD, 18));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), 0, 0, 0);
        p.addView(b, lp);
    }

    void styleField(EditText e) {
        e.setTextColor(TXT);
        e.setHintTextColor(0xFF5D6B7A);
        e.setTextSize(15);
        e.setBackground(round(FIELD, 10));
        e.setPadding(dp(12), dp(9), dp(12), dp(9));
    }

    /** Free text field with a label above (for messages). */
    EditText field(LinearLayout p, String label, String value) {
        label(p, label);
        EditText e = new EditText(this);
        styleField(e);
        e.setText(value);
        p.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    static final class Watcher implements TextWatcher {
        interface F { void on(String s); }
        final F f;
        Watcher(F f) { this.f = f; }
        public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
        public void onTextChanged(CharSequence s, int a, int b, int c) { }
        public void afterTextChanged(Editable s) { f.on(s.toString().trim()); }
    }

    void tint(Switch s) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(states, new int[]{accent, 0xFFB7C1CC}));
        s.setTrackTintList(new ColorStateList(states, new int[]{(accent & 0x00FFFFFF) | 0x88000000, 0x55FFFFFF}));
    }

    Switch plainSwitch(LinearLayout p, String label, boolean on) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(15);
        s.setTextColor(TXT);
        s.setChecked(on);
        s.setSwitchPadding(dp(12));
        s.setPadding(0, dp(9), 0, dp(9));
        tint(s);
        p.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return s;
    }

    Switch fSwitch(LinearLayout p, String label, JSONObject o, String key) {
        Switch s = plainSwitch(p, label, o.optBoolean(key));
        s.setOnCheckedChangeListener((v, on) -> { try { o.put(key, on); } catch (Exception ignored) { } });
        return s;
    }

    RadioButton radio(String text) {
        RadioButton r = new RadioButton(this);
        r.setText(text);
        r.setTextSize(15);
        r.setTextColor(TXT);
        r.setId(View.generateViewId());
        r.setPadding(dp(6), dp(8), 0, dp(8));
        r.setButtonTintList(ColorStateList.valueOf(accent));
        return r;
    }

    CheckBox check(String text) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextSize(14);
        cb.setTextColor(TXT);
        cb.setPadding(dp(6), dp(6), 0, dp(6));
        cb.setButtonTintList(ColorStateList.valueOf(accent));
        return cb;
    }

    LinearLayout labeled(LinearLayout p, String label) {
        LinearLayout r = row(p);
        r.setPadding(0, dp(5), 0, dp(5));
        TextView t = tv(label, 15, TXT);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3));
        return r;
    }

    void fNum(LinearLayout p, String label, JSONObject o, String key, String hintText) {
        LinearLayout r = labeled(p, label);
        EditText e = new EditText(this);
        styleField(e);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(o.optInt(key)));
        e.setGravity(Gravity.END);
        if (hintText != null) addSmall(r, hintText);
        e.addTextChangedListener(new Watcher(s -> { try { o.put(key, s.isEmpty() ? 0 : Integer.parseInt(s)); } catch (Exception ignored) { } }));
        r.addView(e, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
    }

    EditText fText(LinearLayout p, String label, JSONObject o, String key, String hintText) {
        LinearLayout r = labeled(p, label);
        EditText e = new EditText(this);
        styleField(e);
        e.setSingleLine(true);
        e.setText(o.optString(key));
        if (hintText != null) e.setHint(hintText);
        e.setGravity(Gravity.END);
        e.addTextChangedListener(new Watcher(s -> { try { o.put(key, s); } catch (Exception ignored) { } }));
        r.addView(e, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        return e;
    }

    /** A tappable value box that looks like a field (opens a picker). */
    TextView pickField(LinearLayout p, String label) {
        LinearLayout r = labeled(p, label);
        TextView f = tv("", 15, TXT);
        f.setBackground(round(FIELD, 10));
        f.setPadding(dp(12), dp(10), dp(12), dp(10));
        f.setGravity(Gravity.END);
        r.addView(f, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        return f;
    }

    static int[] hm(String s, int dh, int dm) {
        try {
            String[] x = s.trim().split(":");
            return new int[]{Math.max(0, Math.min(23, Integer.parseInt(x[0].trim()))), Math.max(0, Math.min(59, Integer.parseInt(x[1].trim())))};
        } catch (Exception e) { return new int[]{dh, dm}; }
    }

    /** Time of day (SS:DD) chosen with the 24-hour clock picker. */
    void fTime(LinearLayout p, String label, JSONObject o, String key) {
        TextView f = pickField(p, label);
        int[] cur = hm(o.optString(key), 8, 0);
        f.setText(String.format(Locale.US, "%02d:%02d", cur[0], cur[1]));
        f.setOnClickListener(v -> {
            int[] t = hm(o.optString(key), 8, 0);
            new android.app.TimePickerDialog(this, (tp, h, m) -> {
                String s = String.format(Locale.US, "%02d:%02d", h, m);
                try { o.put(key, s); } catch (Exception ignored) { }
                f.setText(s);
            }, t[0], t[1], true).show();
        });
    }

    /** Date (stored YYYY-MM-DD, shown DD.MM.YYYY) chosen with the calendar picker. */
    void fDate(LinearLayout p, String label, JSONObject o, String key) {
        TextView f = pickField(p, label);
        Runnable show = () -> {
            String s = o.optString(key);
            f.setText(s.matches("\\d{4}-\\d{2}-\\d{2}") ? s.substring(8) + "." + s.substring(5, 7) + "." + s.substring(0, 4) : "Seç");
        };
        show.run();
        f.setOnClickListener(v -> {
            String s = o.optString(key);
            int y = 1995, mo = 0, d = 1;
            if (s.matches("\\d{4}-\\d{2}-\\d{2}")) {
                y = Integer.parseInt(s.substring(0, 4));
                mo = Integer.parseInt(s.substring(5, 7)) - 1;
                d = Integer.parseInt(s.substring(8));
            }
            android.app.DatePickerDialog dlg = new android.app.DatePickerDialog(this, (dp, yy, mm, dd) -> {
                try { o.put(key, String.format(Locale.US, "%04d-%02d-%02d", yy, mm + 1, dd)); } catch (Exception ignored) { }
                show.run();
            }, y, mo, d);
            dlg.getDatePicker().setMaxDate(System.currentTimeMillis());
            dlg.show();
        });
    }

    /** MAC address field: keeps hex digits only, adds the colons and capitals by itself. */
    EditText fMac(LinearLayout p, String label, String value, Watcher.F onValid) {
        LinearLayout r = labeled(p, label);
        EditText e = new EditText(this);
        styleField(e);
        e.setSingleLine(true);
        e.setTypeface(Typeface.MONOSPACE);
        e.setTextSize(14);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setText(value);
        e.setGravity(Gravity.END);
        final boolean[] busy = {false};
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                if (busy[0]) return;
                String hex = s.toString().replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.US);
                if (hex.length() > 12) hex = hex.substring(0, 12);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < hex.length(); i++) {
                    if (i > 0 && i % 2 == 0) sb.append(':');
                    sb.append(hex.charAt(i));
                }
                String out = sb.toString();
                if (!out.equals(s.toString())) {
                    busy[0] = true;
                    s.replace(0, s.length(), out);
                    busy[0] = false;
                }
                if (hex.length() == 12) onValid.on(out);
            }
        });
        r.addView(e, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        return e;
    }

    /** Puts a small grey note under the label of a labeled row. */
    void addSmall(LinearLayout r, String text) {
        TextView label = (TextView) r.getChildAt(0);
        r.removeView(label);
        LinearLayout box = vbox();
        box.addView(label);
        TextView h = tv(text, 11, SUB);
        h.setPadding(0, 0, 0, 0);
        box.addView(h);
        r.addView(box, 0, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3));
    }

    Spinner spinner(String[] labels) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, L.all(labels));
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        sp.setBackground(round(FIELD, 10));
        sp.setPopupBackgroundDrawable(round(CARD2, 12));
        sp.setPadding(dp(8), dp(2), dp(8), dp(2));
        return sp;
    }

    void fChoice(LinearLayout p, String label, JSONObject o, String key, String[] values, String[] labels) {
        LinearLayout r = labeled(p, label);
        Spinner sp = spinner(labels);
        String cur = o.optString(key);
        for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) sp.setSelection(i);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                try { o.put(key, values[pos]); } catch (Exception ignored) { }
            }
            @Override public void onNothingSelected(AdapterView<?> a) { }
        });
        r.addView(sp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
    }

    /** Simple bar chart with rounded bars. */
    static final class Bars extends View {
        float[] v = new float[0];
        String[] labels = new String[0];
        final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color;
        final RectF rect = new RectF();

        Bars(Context c, int color) {
            super(c);
            this.color = color;
            bar.setColor(color);
            txt.setColor(SUB);
            txt.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10, c.getResources().getDisplayMetrics()));
            txt.setTextAlign(Paint.Align.CENTER);
        }

        void set(float[] v, String[] labels) {
            this.v = v;
            this.labels = labels;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (v.length == 0) return;
            float max = 1;
            for (float x : v) max = Math.max(max, x);
            float w = getWidth(), h = getHeight(), lab = txt.getTextSize() * 1.7f, top = txt.getTextSize() * 1.4f;
            float slot = w / v.length, bw = slot * (v.length > 10 ? 0.62f : 0.5f), r = Math.min(bw / 2, 8);
            for (int i = 0; i < v.length; i++) {
                float bh = Math.max((h - lab - top) * v[i] / max, 3);
                float x0 = i * slot + (slot - bw) / 2;
                bar.setColor(v[i] > 0 ? color : LINE);
                rect.set(x0, h - lab - bh, x0 + bw, h - lab);
                c.drawRoundRect(rect, r, r, bar);
                if (i < labels.length && labels[i] != null && !labels[i].isEmpty())
                    c.drawText(labels[i], i * slot + slot / 2, h - txt.getTextSize() * 0.3f, txt);
                if (v.length <= 7 && v[i] > 0)
                    c.drawText(String.valueOf((int) v[i]), i * slot + slot / 2, h - lab - bh - 5, txt);
            }
        }
    }
}
