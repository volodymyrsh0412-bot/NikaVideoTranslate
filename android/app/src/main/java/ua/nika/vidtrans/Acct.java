package ua.nika.vidtrans;

import android.content.Context;
import android.webkit.CookieManager;

/**
 * Версія 6: акаунт YouTube (за бажанням) — лише для відео, які YouTube показує тільки після входу.
 * Вхід — на сторінці Google (LoginActivity), пароль програма не бачить і не зберігає. Запам'ятовується тільки
 * сам вхід (cookie, як у браузері), він нікуди не надсилається і не йде в журнал.
 */
final class Acct {
    static final String PREF_ON = "acct_on";
    static final String START = "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true"
            + "&continue=https%3A%2F%2Fm.youtube.com%2F";

    private Acct() { }

    static boolean on(Context c) {
        return Cfg.b(c, PREF_ON, false) && hasLogin();
    }

    static boolean hasLogin() {
        try {
            String all = CookieManager.getInstance().getCookie("https://www.youtube.com");
            if (all == null) return false;
            for (String part : all.split(";")) {
                String p = part.trim();
                if (p.startsWith("SAPISID=") || p.startsWith("__Secure-3PAPISID=")) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** Забути вхід. З головного потоку. */
    static void logout(Context c) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
            android.webkit.WebStorage.getInstance().deleteAllData();
        } catch (Throwable t) {
            Journal.add(c, "акаунт: вихід " + t);
        }
        Cfg.put(c, PREF_ON, false);
        Journal.add(c, "акаунт: вийшли");
    }
}
