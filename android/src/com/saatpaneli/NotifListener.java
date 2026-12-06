package com.saatpaneli;

import android.app.Notification;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;

/**
 * Forwards chosen apps' notifications to the watches, only while WatchService is running.
 * When the service stops it asks the system to unbind this listener, so nothing stays running.
 */
public class NotifListener extends NotificationListenerService {
    static volatile NotifListener inst;
    private final Map<String, Long> recent = new HashMap<>();
    private final java.util.Set<String> ringingKeys = new java.util.HashSet<>();
    /** Buttons of the ringing call's notification (Answer / Decline), used for the watch's call buttons. */
    static volatile Notification.Action[] callActions;

    @Override public void onListenerConnected() {
        inst = this;
        St.log("Bildirim dinleyici çalışıyor ✓");
    }

    @Override public void onListenerDisconnected() {
        if (inst == this) inst = null;
        St.log("Bildirim dinleyici koptu, yeniden bağlanıyor");
        try { requestRebind(new android.content.ComponentName(this, NotifListener.class)); } catch (Exception ignored) { }
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        WatchService s = WatchService.inst;
        if (s == null) return;
        String pkg = sbn.getPackageName();
        if (pkg.equals(getPackageName())) return;
        Notification n = sbn.getNotification();
        Bundle ex = n.extras;
        if (ex != null && ex.containsKey(Notification.EXTRA_MEDIA_SESSION)) {
            s.watchMedia();   // follows the (possibly new) player and sends the now-playing info
            return;
        }
        boolean call = Notification.CATEGORY_CALL.equals(n.category);
        if (call) {
            // the first call notification of a key is the ringing one; later updates of the same key tell
            // whether it was answered (then the watch's ringing screen is closed)
            String k = sbn.getKey();
            boolean first;
            synchronized (recent) { first = ringingKeys.add(k); }
            int ct = ex != null ? ex.getInt("android.callType", 0) : 0;
            St.log("Arama bildirimi (" + label(pkg) + "): tür " + ct + ", tam ekran " + (n.fullScreenIntent != null)
                    + ", süre " + (ex != null && ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) + (first ? ", yeni" : ", güncelleme"));
            if (first) callActions = n.actions;   // the watch's answer / reject buttons press these
            // phone calls: ringing / answered / ended come only from the phone state (reliable); the dialer's
            // notification is used just for its buttons
            if (PHONE_PKGS.contains(pkg) && s.phoneCallsHandled()) { if (n.actions != null) callActions = n.actions; return; }
            if (ct == 2 || (!first && !ringing(n))) { s.callEnded(); return; }
            if (!first) return;
            if (!PHONE_PKGS.contains(pkg)) {   // WhatsApp / Telegram ... call: the name is only here
                if (!St.fwd(this).contains(pkg)) { St.log("Arama bildirimi atlandı (listede değil): " + label(pkg)); return; }
                CharSequence ti = ex != null ? ex.getCharSequence(Notification.EXTRA_TITLE) : null;
                s.voipCall(pkg, label(pkg), ti == null ? "" : ti.toString());
                return;
            }
        }
        if (!St.fwd(this).contains(pkg)) {
            // log apps that are not on the list (once a minute each), so a missing app is easy to spot
            long now = System.currentTimeMillis();
            synchronized (recent) {
                Long last = recent.get("skip:" + pkg);
                if (last == null || now - last > 60_000) {
                    recent.put("skip:" + pkg, now);
                    St.log("Bildirim atlandı (listede değil): " + label(pkg) + " [" + pkg + "]");
                }
            }
            return;
        }
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) { St.log("Bildirim grup özeti, atlandı: " + label(pkg)); return; }
        if (sbn.isOngoing() && !call) { St.log("Süren bildirim, atlandı: " + label(pkg)); return; }
        String cat = n.category == null ? "" : n.category;
        if (!call && (cat.equals(Notification.CATEGORY_SERVICE) || cat.equals(Notification.CATEGORY_PROGRESS)
                || cat.equals(Notification.CATEGORY_TRANSPORT) || cat.equals(Notification.CATEGORY_SYSTEM)
                || (n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0)) {
            St.log("Arka plan bildirimi, atlandı: " + label(pkg) + " (" + (cat.isEmpty() ? "servis" : cat) + ")");
            return;
        }
        if (!call && background(ex)) { St.log("Arka plan bildirimi, atlandı: " + label(pkg)); return; }
        boolean missed = "missed_call".equals(cat);
        CharSequence title = ex != null ? ex.getCharSequence(Notification.EXTRA_TITLE) : null;
        CharSequence text = ex != null ? ex.getCharSequence(Notification.EXTRA_BIG_TEXT) : null;
        if (text == null && ex != null) text = ex.getCharSequence(Notification.EXTRA_TEXT);
        String t = title == null ? "" : title.toString(), x = text == null ? "" : text.toString();
        // de-duplicate: calls once per minute per notification, others when content repeats within 5 s
        long now = System.currentTimeMillis();
        String key = call ? "call:" + sbn.getKey() : sbn.getKey() + "|" + t + "|" + x;
        synchronized (recent) {
            Long last = recent.get(key);
            if (last != null && now - last < (call ? 60_000 : 5_000)) return;
            recent.put(key, now);
            if (recent.size() > 200) recent.clear();
        }
        String replyKey = null;
        Notification.Action ra = replyAction(n);
        if (ra != null) {
            replyKey = sbn.getKey();
            synchronized (replies) {
                replies.put(replyKey, new Object[]{ra, label(pkg), t, pkg});
                lastReplyKey = replyKey;
            }
        }
        s.forward(pkg, label(pkg), t, x, call, missed, replyKey);
    }

    // ---------- replies from the watch: fill the notification's own "Reply" box (works for WhatsApp, Telegram, SMS...) ----------
    private static final Map<String, Object[]> replies = new java.util.LinkedHashMap<String, Object[]>(16, 0.75f, false) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) { return size() > 60; }
    };
    private static String lastReplyKey;

    private static Notification.Action replyAction(Notification n) {
        if (n.actions == null) return null;
        Notification.Action best = null;
        for (Notification.Action a : n.actions) {
            if (a == null || a.getRemoteInputs() == null || a.getRemoteInputs().length == 0 || a.actionIntent == null) continue;
            if (a.getSemanticAction() == Notification.Action.SEMANTIC_ACTION_REPLY) return a;
            if (best == null) best = a;
        }
        return best;
    }

    /** Replies in app pkg to the latest message notification from the sender called title. */
    static boolean replyTo(android.content.Context c, String pkg, String title, String text) {
        String key = null;
        synchronized (replies) {
            for (Map.Entry<String, Object[]> e : replies.entrySet()) {
                Object[] r = e.getValue();
                if (pkg.equals(r[3]) && title.equals(r[2])) key = e.getKey();   // the last match is the newest
            }
        }
        if (key == null) return false;
        reply(c, key, text);
        return true;
    }

    /** Sends text through the reply action stored for key (falls back to the latest repliable message). */
    static void reply(android.content.Context c, String key, String text) {
        Object[] r;
        synchronized (replies) {
            r = replies.get(key);
            if (r == null && lastReplyKey != null) {
                St.log("Yanıt anahtarı bulunamadı, son mesaja yanıtlanıyor");
                r = replies.get(lastReplyKey);
            }
        }
        if (r == null) { St.log("Yanıt gönderilemedi: mesaj bulunamadı (bildirim silinmiş olabilir)"); return; }
        Notification.Action a = (Notification.Action) r[0];
        try {
            android.content.Intent in = new android.content.Intent();
            Bundle b = new Bundle();
            for (android.app.RemoteInput ri : a.getRemoteInputs()) b.putCharSequence(ri.getResultKey(), text);
            android.app.RemoteInput.addResultsToIntent(a.getRemoteInputs(), in, b);
            a.actionIntent.send(c, 0, in);
            St.log("Yanıt gönderildi (" + r[1] + " · " + r[2] + "): " + text);
        } catch (Exception e) {
            St.log("Yanıt gönderilemedi: " + e.getMessage());
        }
    }

    static final java.util.Set<String> PHONE_PKGS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.samsung.android.incallui", "com.samsung.android.dialer", "com.google.android.dialer",
            "com.android.dialer", "com.android.server.telecom", "com.android.phone", "com.android.incallui"));

    /** WhatsApp & co. "checking for new messages / calls" style status notifications. */
    private static boolean background(Bundle ex) {
        if (ex == null) return false;
        CharSequence a = ex.getCharSequence(Notification.EXTRA_TITLE), b = ex.getCharSequence(Notification.EXTRA_TEXT);
        String s = ((a == null ? "" : a) + " " + (b == null ? "" : b)).toLowerCase(java.util.Locale.ROOT);
        return s.contains("checking for new") || s.contains("yeni mesajlar kontrol") || s.contains("yeni aramalar kontrol")
                || s.contains("mesajlar kontrol ediliyor") || s.contains("aramalar kontrol ediliyor")
                || s.contains("yeni mesajlar denetleniyor") || s.contains("yeni aramalar denetleniyor");
    }

    /** Ringing (incoming) vs. an ongoing call. CallStyle sets android.callType (1 incoming, 2 ongoing, 3 screening);
     *  older dialers: a ringing call has a full-screen intent, an ongoing one shows a running timer. */
    private static boolean ringing(Notification n) {
        Bundle ex = n.extras;
        int ct = ex != null ? ex.getInt("android.callType", 0) : 0;
        if (ct != 0) return ct == 1 || ct == 3;
        if (n.fullScreenIntent != null) return true;
        return ex == null || !ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false);
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        WatchService s = WatchService.inst;
        if (s == null) return;
        Notification n = sbn.getNotification();
        if (n == null || !Notification.CATEGORY_CALL.equals(n.category)) return;
        synchronized (recent) {   // the next call can ring again
            recent.remove("call:" + sbn.getKey());
            ringingKeys.remove(sbn.getKey());
        }
        callActions = null;
        if (PHONE_PKGS.contains(sbn.getPackageName()) && s.phoneCallsHandled()) return;   // the phone state ends it
        s.callEnded();
    }

    private String label(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }
}
