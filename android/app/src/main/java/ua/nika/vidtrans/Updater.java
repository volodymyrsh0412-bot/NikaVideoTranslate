package ua.nika.vidtrans;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Оновлення з GitHub. Збірки лежать у відкритому репозиторії NikaVideoTranslate-updates (їх публікує push-to-github.bat):
 * випуск з тегом vN і файлом NikaVideoTranslate-N.apk. Якщо N більше за номер цієї збірки, файл завантажується і
 * встановлюється через установник Android (він просить підтвердити).
 */
final class Updater {
    static final String PREF_AUTO = "auto_update";
    private static final String PREF_LAST = "update_last_check";
    private static final long AUTO_EVERY_MS = 6L * 60 * 60 * 1000;

    interface Listener {
        void onMessage(String text);
    }

    private Updater() { }

    static boolean autoOn(Context c) {
        return c.getSharedPreferences(Cfg.PREFS, Context.MODE_PRIVATE).getBoolean(PREF_AUTO, true);
    }

    static int current() {
        return BuildConfig.VERSION_CODE;
    }

    /** Автоматична перевірка при відкритті застосунку: не частіше, ніж раз на 6 годин. */
    static void autoCheck(Context c, Listener l) {
        if (!autoOn(c) || BuildConfig.UPDATE_REPO.isEmpty()) return;
        SharedPreferences p = c.getSharedPreferences(Cfg.PREFS, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - p.getLong(PREF_LAST, 0) < AUTO_EVERY_MS) return;
        p.edit().putLong(PREF_LAST, now).apply();
        check(c, false, l);
    }

    /** Перевірити і, якщо є новіша збірка, завантажити й встановити. manual: казати і «оновлень немає». */
    static void check(Context ctx, boolean manual, Listener l) {
        final Context c = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        if (BuildConfig.UPDATE_REPO.isEmpty()) {
            if (manual) l.onMessage("У цій збірці немає адреси оновлень.");
            return;
        }
        // друга перевірка, поки йде перша, не запускається (інакше одне встановлення скасовується).
        if (busy) {
            if (manual) l.onMessage("Оновлення вже перевіряється або встановлюється, зачекайте.");
            return;
        }
        busy = true;
        if (manual) l.onMessage("Перевіряю оновлення…");
        new Thread(() -> {
            boolean installing = false;
            try {
                // Спершу без API GitHub (у нього ліміт запитів): адреса «останнього випуску» перенаправляє на тег vN.
                String tag = "";
                String apk = null;
                int n = 0;
                boolean viaWeb = false;
                try {
                    String[] w = findWeb();
                    tag = w[0];
                    apk = w[1];
                    n = Integer.parseInt(tag.replaceAll("[^0-9]", ""));
                    viaWeb = true;
                } catch (Exception we) {
                    Journal.add(c, "оновлення: без API не вийшло: " + we);
                }
                if (!viaWeb) {
                    Object[] r = findApi();
                    tag = (String) r[0];
                    apk = (String) r[1];
                    n = (Integer) r[2];
                }
                Journal.add(c, "оновлення: на GitHub " + tag + ", тут " + current() + (viaWeb ? " (без API)" : " (через API)"));
                if (n <= current() || apk == null) {
                    if (manual) post(main, l, String.format("Оновлень немає. У вас остання збірка %1$d.", current()));
                    return;
                }
                File f = new File(c.getCacheDir(), "update.apk");
                final int target = n;
                int ready = Cfg.p(c).getInt(PREF_READY, 0);
                if (ready != n || !f.exists() || f.length() == 0) {
                    if (manual) post(main, l, String.format("Знайдено збірку %1$d. Завантажую…", n));
                    Journal.add(c, "оновлення: завантажую збірку " + n);
                    try {
                        download(apk, f, pct -> {
                            if (manual && pct % 25 == 0 && pct > 0 && pct < 100) post(main, l, "Завантажено " + pct + " відсотків");
                        });
                    } catch (Exception de) {
                        if (!viaWeb) throw de;
                        // файл за відомою адресою не знайшовся: беремо точну адресу з API
                        Journal.add(c, "оновлення: завантаження без API не вийшло: " + de);
                        Object[] r = findApi();
                        download((String) r[1], f, pct -> { });
                    }
                    Cfg.put(c, PREF_READY, n);
                }
                if (!manual) {
                    // Самі не відкриваємо вікно встановлення: лише сповіщення, людина натисне, коли зручно.
                    Journal.add(c, "оновлення: збірка " + n + " готова, показую сповіщення");
                    notifyReady(c, n);
                    return;
                }
                Journal.add(c, "оновлення: встановлюю " + n);
                post(main, l, String.format("Встановлюю збірку %1$d. Підтвердіть встановлення.", n));
                installing = true;
                main.post(() -> install(c, f, l, target));
                main.postDelayed(() -> busy = false, 120000);
            } catch (Exception e) {
                Journal.add(c, "оновлення: помилка " + e);
                if (manual) post(main, l, String.format("Оновлення не вдалося: %1$s", String.valueOf(e.getMessage())));
            } finally {
                if (!installing) busy = false;
            }
        }).start();
    }

    /** Тег і адреса файлу без API: https://github.com/РЕПО/releases/latest -> .../releases/tag/vN. */
    private static String[] findWeb() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL("https://github.com/" + BuildConfig.UPDATE_REPO + "/releases/latest").openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "Nika-Updater");
            int code = conn.getResponseCode();
            String loc = conn.getHeaderField("Location");
            if (code < 300 || code >= 400 || loc == null) throw new IllegalStateException("GitHub web " + code);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("/releases/tag/(v?\\d+)").matcher(loc);
            if (!m.find()) throw new IllegalStateException("no tag in " + loc);
            String tag = m.group(1);
            String num = tag.replaceAll("[^0-9]", "");
            return new String[]{tag, "https://github.com/" + BuildConfig.UPDATE_REPO + "/releases/download/" + tag + "/" + ASSET + "-" + num + ".apk"};
        } finally {
            conn.disconnect();
        }
    }

    private static final String ASSET = "NikaVideoTranslate";

    /** Через API GitHub (запасний шлях): {тег, адреса файлу, номер}. */
    private static Object[] findApi() throws Exception {
        JSONObject rel = getJson("https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases/latest");
        String tag = rel.optString("tag_name", "");
        int n = 0;
        try {
            n = Integer.parseInt(tag.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException ignored) { }
        String apk = null;
        JSONArray assets = rel.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (a.optString("name", "").toLowerCase().endsWith(".apk")) {
                    apk = a.optString("browser_download_url", null);
                    break;
                }
            }
        }
        return new Object[]{tag, apk, n};
    }

    private static void post(Handler h, Listener l, String text) {
        h.post(() -> l.onMessage(text));
    }

    private static JSONObject getJson(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            int code = conn.getResponseCode();
            if (code == 404) throw new IllegalStateException("GitHub 404: " + url);
            if (code < 200 || code > 299) throw new IllegalStateException("GitHub " + code);
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0) b.write(buf, 0, r);
                return new JSONObject(b.toString("UTF-8"));
            }
        } finally {
            conn.disconnect();
        }
    }

    static volatile boolean busy = false;
    private static final String PREF_READY = "update_ready";
    static final String CH = "updates";
    private static final int NOTIF = 4200;

    /** Сповіщення «Готове оновлення»; натискання відкриває програму і встановлення. */
    private static void notifyReady(Context c, int n) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
                if (nm != null && nm.getNotificationChannel(CH) == null) {
                    nm.createNotificationChannel(new android.app.NotificationChannel(CH, "Оновлення",
                            android.app.NotificationManager.IMPORTANCE_DEFAULT));
                }
            }
            Intent open = new Intent(c, MainActivity.class).setAction("ua.nika.vidtrans.INSTALL_UPDATE")
                    .putExtra("install_update", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, NOTIF, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            String text = String.format("Готове оновлення до збірки %1$d. Натисніть, щоб встановити.", n);
            androidx.core.app.NotificationCompat.Builder b = new androidx.core.app.NotificationCompat.Builder(c, CH)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("Ніка Переклад відео")
                    .setContentText(text)
                    .setTicker(text)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            ((android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIF, b.build());
        } catch (Exception e) {
            Journal.add(c, "оновлення: сповіщення не показано " + e);
        }
    }
    /** Чекаємо, поки людина дозволить встановлення; після повернення в програму — перевірити ще раз. */
    static volatile boolean waitingPerm = false;

    static void resumeIfAllowed(Context c, Listener l) {
        if (!waitingPerm) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !c.getPackageManager().canRequestPackageInstalls()) return;
        waitingPerm = false;
        Journal.add(c, "оновлення: дозвіл є, перевіряю ще раз");
        check(c, true, l);
    }

    interface Pct {
        void pct(int p);
    }

    private static void download(String url, File to, Pct pct) throws Exception {
        String u = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                u = conn.getHeaderField("Location");
                conn.disconnect();
                if (u == null) throw new IllegalStateException("redirect without address");
                continue;
            }
            if (code < 200 || code > 299) throw new IllegalStateException("download " + code);
            long total = conn.getContentLengthLong(), done = 0;
            int last = -1;
            try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(to)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                    done += r;
                    int p = total > 0 ? (int) (done * 100 / total) : -1;
                    if (p != last && p >= 0) { last = p; pct.pct(p); }
                }
            } finally {
                conn.disconnect();
            }
            return;
        }
        throw new IllegalStateException("too many redirects");
    }

    private static void install(Context c, File apk, Listener l, int target) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !c.getPackageManager().canRequestPackageInstalls()) {
            Journal.add(c, "оновлення: немає дозволу встановлювати програми, відкриваю налаштування Android");
            waitingPerm = true;
            busy = false;
            l.onMessage("Дозвольте Ніці Переклад відео встановлювати застосунки, потім ще раз перевірте оновлення.");
            try {
                c.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) { }
            return;
        }
        try {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(c.getPackageName());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            }
            int id = pi.createSession(params);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("update.apk", 0, apk.length())) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                    s.fsync(out);
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pend = PendingIntent.getBroadcast(c, id,
                        new Intent(c, UpdateReceiver.class).setAction(UpdateReceiver.ACTION).putExtra("target", target), flags);
                s.commit(pend.getIntentSender());
            }
        } catch (Exception e) {
            Journal.add(c, "оновлення: не встановлено " + e);
            l.onMessage(String.format("Оновлення не вдалося: %1$s", String.valueOf(e.getMessage())));
        }
    }
}
