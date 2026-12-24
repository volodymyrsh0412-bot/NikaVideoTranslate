package ua.nika.vidtrans;

import android.content.Context;
import android.content.SharedPreferences;

/** Налаштування програми. */
final class Cfg {
    static final String PREFS = "vidtrans";

    private Cfg() { }

    static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String s(Context c, String k, String def) {
        return p(c).getString(k, def);
    }

    static boolean b(Context c, String k, boolean def) {
        return p(c).getBoolean(k, def);
    }

    static int i(Context c, String k, int def) {
        return p(c).getInt(k, def);
    }

    static void put(Context c, String k, String v) {
        p(c).edit().putString(k, v).apply();
    }

    static void put(Context c, String k, boolean v) {
        p(c).edit().putBoolean(k, v).apply();
    }

    static void put(Context c, String k, int v) {
        p(c).edit().putInt(k, v).apply();
    }
}
