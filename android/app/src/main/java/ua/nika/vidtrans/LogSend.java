package ua.nika.vidtrans;

import android.content.Context;
import android.os.Build;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Журнал роботи — розробнику особисто в Telegram (через бота підтримки Ніки). */
final class LogSend {
    private static final String URL_LOG = "https://nika-bot.nika-90404.workers.dev/log";
    private static final String KEY = "nika-log-5Rk2pQ8w";

    private LogSend() { }

    /** Надіслати; повертає null, якщо все гаразд, інакше текст помилки. Викликати не з головного потоку. */
    static String send(Context c, String note) {
        String journal = Journal.read(c);
        if (journal.isEmpty()) return "журнал порожній";
        return sendText(c, journal, note);
    }

    /** Будь-який текст розробнику (наприклад, код телефона для активації). */
    static String sendText(Context c, String text, String note) {
        try {
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            String info = "Ніка Переклад відео " + BuildConfig.VERSION_CODE + ", " + Build.MANUFACTURER + " " + Build.MODEL
                    + ", Android " + Build.VERSION.RELEASE;
            HttpURLConnection conn = (HttpURLConnection) new URL(URL_LOG).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            conn.setRequestProperty("X-Nika-Key", KEY);
            conn.setRequestProperty("X-Nika-Info", URLEncoder.encode(info, "UTF-8"));
            conn.setRequestProperty("X-Nika-App", "vidtrans");
            conn.setRequestProperty("X-Nika-Note", URLEncoder.encode(note == null ? "" : note.trim(), "UTF-8"));
            try (java.io.OutputStream o = conn.getOutputStream()) {
                o.write(body);
            }
            int code = conn.getResponseCode();
            conn.disconnect();
            return code == 200 ? null : "HTTP " + code;
        } catch (Exception e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }
}
