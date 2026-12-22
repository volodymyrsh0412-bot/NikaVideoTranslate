package ua.nika.vidtrans;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Журнал роботи Ніки Переклад відео (налаштування — «Журнал»). */
final class Journal {
    private static final int MAX = 200000;
    private static final int KEEP = 120000;

    private Journal() { }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "journal.txt");
    }

    static boolean isOn(Context c) {
        try {
            return c.getSharedPreferences(Cfg.PREFS, Context.MODE_PRIVATE).getBoolean("journal", true);
        } catch (Exception e) {
            return true;
        }
    }

    static synchronized void add(Context c, String line) {
        if (!isOn(c)) return;
        try {
            String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            byte[] add = (stamp + " " + line + "\n").getBytes(StandardCharsets.UTF_8);
            File f = file(c);
            if (f.length() > MAX) {
                String all = read(c);
                int from = Math.max(0, all.length() - KEEP);
                try (FileOutputStream o = new FileOutputStream(f, false)) {
                    o.write(all.substring(from).getBytes(StandardCharsets.UTF_8));
                }
            }
            try (FileOutputStream o = new FileOutputStream(f, true)) {
                o.write(add);
            }
        } catch (Exception ignored) { }
    }

    static synchronized String read(Context c) {
        File f = file(c);
        if (!f.exists()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    static synchronized void clear(Context c) {
        file(c).delete();
    }
}
