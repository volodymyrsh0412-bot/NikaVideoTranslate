package ua.nika.vidtrans;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Пробний період і ключ Ніки Переклад відео: програма номер 6 («vt») бота. Перші 10 днів — пробний ключ, який бот дає
 * один раз на телефон (/lic/trial). Далі ключ розробника: запит боту (/lic/req), програма сама забирає його (/lic/st),
 * або ключ вручну. Ключ: 78 байтів у base32 — 14 байтів даних (1, програма, 10 байтів коду телефона, останній день) і
 * підпис ECDSA P-256. Тут лише відкрита частина.
 */
final class Activation {
    static final int PRODUCT = 6;
    static final String PROG = "vt";
    private static final String BASE = "https://nika-bot.nika-90404.workers.dev";
    private static final String PUB_X = "564ad6ec15aeb692f567c68bf051679fa695953ebfa1bb56761d162fa8e9dd3c";
    private static final String PUB_Y = "f934dec59824731ebd6f023951496af76aaf303e6196eafc931ba5ffad6f0d96";
    private static final String ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final long EPOCH_MS = 1767225600000L; // 2026-01-01 00:00 UTC
    private static final long DAY = 24L * 60 * 60 * 1000;

    /** Строки, які можна попросити: ті самі, що в боті (ASK_TERMS). */
    static final String[] TERM_IDS = {"m1", "m3", "m6", "y1", "f"};
    static final String[] TERM_NAMES = {"1 місяць", "3 місяці", "6 місяців", "1 рік", "Безстроково"};

    private Activation() { }

    private static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences("activation", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ код телефона

    static byte[] device(Context c) {
        try {
            String id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (id == null || id.isEmpty()) id = p(c).getString("rnd_id", "");
            if (id.isEmpty()) {
                id = Long.toHexString(new java.security.SecureRandom().nextLong());
                p(c).edit().putString("rnd_id", id).apply();
            }
            byte[] h = MessageDigest.getInstance("SHA-256").digest(("nika-vidtrans|" + id).getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[10];
            System.arraycopy(h, 0, out, 0, 10);
            return out;
        } catch (Exception e) {
            return new byte[10];
        }
    }

    /** Код телефона: 16 знаків, по 4 через дефіс. */
    static String code(Context c) {
        String s = toBase32(device(c));
        return s.substring(0, 4) + "-" + s.substring(4, 8) + "-" + s.substring(8, 12) + "-" + s.substring(12, 16);
    }

    // ------------------------------------------------------------------ стан

    private static long now(Context c) {
        long t = System.currentTimeMillis();
        long seen = p(c).getLong("seen", 0);
        if (t > seen) p(c).edit().putLong("seen", t).apply();
        return Math.max(t, seen); // годинник назад не продовжує ключ
    }

    /** Останній день ключа (65535 — назавжди); -1 немає ключа або він поганий; -4 строк закінчився. */
    private static int state(Context c, String pref) {
        String key = p(c).getString(pref, "");
        if (key.isEmpty()) return -1;
        int last = check(device(c), key);
        if (last < 0) return -1;
        if (last == 65535) return last;
        return today(now(c)) <= last ? last : -4;
    }

    /** Чи є чинний ключ розробника. */
    static boolean hasKey(Context c) {
        return state(c, "key") >= 0;
    }

    /** Чи можна перекладати: ключ розробника або пробний період. */
    static boolean active(Context c) {
        return hasKey(c) || state(c, "trial") >= 0;
    }

    /** Чи пробний період уже був на цьому телефоні (триває або закінчився). */
    static boolean trialKnown(Context c) {
        return state(c, "trial") != -1;
    }

    /** Скільки днів ще працюватиме, разом із сьогоднішнім; 0 — не працює, -1 — безстроково. */
    static int daysLeft(Context c) {
        int s = Math.max(state(c, "key"), state(c, "trial"));
        if (s == 65535) return -1;
        return s < 0 ? 0 : s - today(now(c)) + 1;
    }

    /** Короткий опис для налаштувань. */
    static String status(Context c) {
        int s = state(c, "key");
        if (s == 65535) return "ключ є, безстроково";
        if (s >= 0) return "ключ є, до " + dayText(s) + " включно";
        int t = state(c, "trial");
        if (t >= 0) return "пробний період до " + dayText(t) + " включно";
        if (s == -4) return "строк ключа закінчився, потрібен новий";
        if (t == -4) return "пробний період закінчився, потрібен ключ";
        return "пробний період ще не почався, потрібен інтернет";
    }

    /**
     * Попросити в бота пробний період (один раз на телефон). Не з головного потоку.
     * "ok" — період є; "ended" — він уже закінчився; "net" — немає зв'язку; "srv" — бот відповів помилкою.
     */
    static String trial(Context c) {
        if (trialKnown(c)) return state(c, "trial") >= 0 ? "ok" : "ended";
        HttpURLConnection conn = null;
        try {
            JSONObject o = new JSONObject();
            o.put("prog", PROG);
            o.put("code", code(c).replace("-", ""));
            o.put("info", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + ", Android "
                    + android.os.Build.VERSION.RELEASE);
            byte[] body = o.toString().getBytes(StandardCharsets.UTF_8);
            conn = (HttpURLConnection) new URL(BASE + "/lic/trial").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (java.io.OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
            int rc = conn.getResponseCode();
            if (rc != 200) {
                Journal.add(c, "пробний період: HTTP " + rc);
                return "srv";
            }
            JSONObject r = new JSONObject(readAll(conn));
            String key = r.optString("key").toUpperCase(Locale.ROOT).replaceAll("[^A-Z2-7]", "");
            if (!r.optBoolean("ok") || check(device(c), key) < 0) {
                Journal.add(c, "пробний період: ключ не підійшов");
                return "srv";
            }
            p(c).edit().putString("trial", key).apply();
            Journal.add(c, status(c));
            return state(c, "trial") >= 0 ? "ok" : "ended";
        } catch (Exception e) {
            Journal.add(c, "пробний період: " + e);
            return "net";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ------------------------------------------------------------------ ключ

    /** Перевірити і зберегти ключ. null — усе гаразд, інакше пояснення. */
    static String enter(Context c, String text) {
        String clean = text == null ? "" : text.toUpperCase(Locale.ROOT).replaceAll("[^A-Z2-7]", "");
        if (clean.length() < 120) return "Ключ неповний. Скопіюйте його повністю, з дефісами чи без.";
        int last = check(device(c), clean);
        if (last == -2) return "Цей ключ для іншої програми.";
        if (last == -3) return "Цей ключ для іншого телефона. Потрібен ключ саме для коду цього телефона.";
        if (last < 0) return "Ключ неправильний. Перевірте, що скопійовано весь ключ.";
        if (last != 65535 && today(now(c)) > last) return "Строк цього ключа вже закінчився: " + dayText(last);
        p(c).edit().putString("key", clean).apply();
        Journal.add(c, "ключ прийнято, " + (last == 65535 ? "безстроково" : "до " + dayText(last)));
        return null;
    }

    static int check(byte[] dev, String clean) {
        try {
            byte[] all = fromBase32(clean);
            if (all.length != 78) return -1;
            byte[] payload = new byte[14], sig = new byte[64];
            System.arraycopy(all, 0, payload, 0, 14);
            System.arraycopy(all, 14, sig, 0, 64);
            Signature v = Signature.getInstance("SHA256withECDSA");
            v.initVerify(publicKey());
            v.update(payload);
            if (!v.verify(der(sig))) return -1;
            if (payload[0] != 1) return -1;
            if (payload[1] != PRODUCT) return -2;
            for (int i = 0; i < 10; i++) if (payload[2 + i] != dev[i]) return -3;
            return ((payload[12] & 255) << 8) | (payload[13] & 255);
        } catch (Exception e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ запит ключа через інтернет

    /** Чи є надісланий запит, на який ще не прийшла відповідь. */
    static boolean pending(Context c) {
        return !p(c).getString("ask_id", "").isEmpty();
    }

    /** Надіслати запит розробнику. Не з головного потоку. null — гаразд, інакше текст помилки. */
    static String ask(Context c, String name, String phone, String termId) {
        try {
            JSONObject o = new JSONObject();
            o.put("prog", PROG);
            o.put("code", code(c).replace("-", ""));
            o.put("name", name == null ? "" : name.trim());
            o.put("phone", phone == null ? "" : phone.trim());
            o.put("term", termId);
            byte[] body = o.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection conn = (HttpURLConnection) new URL(BASE + "/lic/req").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (java.io.OutputStream os = conn.getOutputStream()) {
                os.write(body);
            }
            int rc = conn.getResponseCode();
            if (rc == 429) return "Забагато запитів за добу. Спробуйте завтра.";
            if (rc != 200) return "HTTP " + rc;
            JSONObject r = new JSONObject(readAll(conn));
            conn.disconnect();
            if (!r.optBoolean("ok")) return r.optString("error", "?");
            p(c).edit().putString("ask_id", r.optString("id")).apply();
            Journal.add(c, "запит ключа надіслано");
            return null;
        } catch (Exception e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /**
     * Спитати бота, чи є відповідь. Не з головного потоку. Повертає: "" — нічого нового, "ok" — ключ прийнято,
     * "no" — розробник не підтвердив, "err:..." — не вдалося прийняти ключ.
     */
    static String poll(Context c) {
        String id = p(c).getString("ask_id", "");
        if (id.isEmpty()) return "";
        try {
            String url = BASE + "/lic/st?id=" + URLEncoder.encode(id, "UTF-8") + "&code="
                    + URLEncoder.encode(code(c).replace("-", ""), "UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            if (conn.getResponseCode() != 200) return "";
            JSONObject r = new JSONObject(readAll(conn));
            conn.disconnect();
            String st = r.optString("status");
            if ("ok".equals(st)) {
                String err = enter(c, r.optString("key"));
                if (err != null) return "err:" + err;
                p(c).edit().remove("ask_id").apply();
                return "ok";
            }
            if ("no".equals(st) || "none".equals(st)) {
                p(c).edit().remove("ask_id").apply();
                return "no";
            }
        } catch (Exception e) {
            Journal.add(c, "запит ключа: " + e);
        }
        return "";
    }

    private static String readAll(HttpURLConnection conn) throws Exception {
        try (java.io.InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toString("UTF-8");
        }
    }

    // ------------------------------------------------------------------ підпис і base32

    private static PublicKey publicKey() throws Exception {
        AlgorithmParameters ap = AlgorithmParameters.getInstance("EC");
        ap.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = ap.getParameterSpec(ECParameterSpec.class);
        ECPoint pt = new ECPoint(new BigInteger(PUB_X, 16), new BigInteger(PUB_Y, 16));
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(pt, spec));
    }

    /** Підпис r||s (64 байти) -> DER, як чекає Java. */
    static byte[] der(byte[] rs) {
        byte[] r = intBytes(rs, 0), s = intBytes(rs, 32);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0x30);
        o.write(4 + r.length + s.length);
        o.write(2);
        o.write(r.length);
        o.write(r, 0, r.length);
        o.write(2);
        o.write(s.length);
        o.write(s, 0, s.length);
        return o.toByteArray();
    }

    private static byte[] intBytes(byte[] b, int off) {
        int i = off, end = off + 32;
        while (i < end - 1 && b[i] == 0) i++;
        boolean pad = (b[i] & 0x80) != 0;
        byte[] out = new byte[end - i + (pad ? 1 : 0)];
        System.arraycopy(b, i, out, pad ? 1 : 0, end - i);
        return out;
    }

    private static int today(long t) {
        return (int) Math.floorDiv(t - EPOCH_MS, DAY);
    }

    private static String dayText(int day) {
        SimpleDateFormat f = new SimpleDateFormat("dd.MM.yyyy", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(EPOCH_MS + day * DAY));
    }

    static String toBase32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 255);
            bits += 8;
            while (bits >= 5) {
                sb.append(ALPHA.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
            buffer &= (1 << bits) - 1;
        }
        if (bits > 0) sb.append(ALPHA.charAt((buffer << (5 - bits)) & 31));
        return sb.toString();
    }

    static byte[] fromBase32(String clean) {
        int n = clean.length() * 5 / 8;
        byte[] out = new byte[n];
        int buffer = 0, bits = 0, pos = 0;
        for (char ch : clean.toCharArray()) {
            buffer = (buffer << 5) | ALPHA.indexOf(ch);
            bits += 5;
            if (bits >= 8 && pos < n) {
                out[pos++] = (byte) ((buffer >> (bits - 8)) & 255);
                bits -= 8;
                buffer &= (1 << bits) - 1;
            }
        }
        return out;
    }
}
