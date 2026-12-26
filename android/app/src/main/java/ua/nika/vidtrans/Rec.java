package ua.nika.vidtrans;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Розпізнавання уривка звуку: на телефоні (Android 13+), Gemini або OpenAI. */
final class Rec {
    interface Done {
        /** translated — текст уже перекладено (Gemini). */
        void ok(String text, boolean translated);

        void fail(String why);
    }

    private Rec() { }

    // ---------------- На телефоні ----------------

    static final class Phone {
        private final Context c;
        private final Handler main = new Handler(Looper.getMainLooper());
        private SpeechRecognizer r;
        private String kind = "";
        private ParcelFileDescriptor readSide;
        private Done cur;
        private int gen = 0;
        private boolean modelAsked = false;

        Phone(Context c) {
            this.c = c.getApplicationContext();
        }

        static boolean supported() {
            return Build.VERSION.SDK_INT >= 33;
        }

        private SpeechRecognizer make() {
            if (r != null) return r;
            String want = Cfg.s(c, "phone_rec", "auto");
            ComponentName cn = null;
            if (want.contains("/")) {
                cn = ComponentName.unflattenFromString(want);
            } else if (Build.VERSION.SDK_INT >= 33 && !"google".equals(want) && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) {
                r = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
                kind = "вбудований на телефоні";
                Journal.add(c, "розпізнавач: " + kind);
                return r;
            } else {
                cn = bestService(c);
            }
            r = cn != null ? SpeechRecognizer.createSpeechRecognizer(c, cn) : SpeechRecognizer.createSpeechRecognizer(c);
            kind = cn != null ? cn.flattenToShortString() : "типовий у телефоні";
            Journal.add(c, "розпізнавач: " + kind + "; типовий у телефоні: " + defaultService(c) + "; є: " + services(c));
            return r;
        }

        /** Розпізнавачі на телефоні: [пакет/клас, назва]. Перекладач Ніки пропускаємо (він сам слухає мікрофон). */
        static java.util.List<String[]> list(Context c) {
            java.util.List<String[]> out = new java.util.ArrayList<>();
            try {
                android.content.pm.PackageManager pm = c.getPackageManager();
                for (android.content.pm.ResolveInfo ri : pm.queryIntentServices(new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), 0)) {
                    if (ri.serviceInfo == null || "ua.trhelp.translator".equals(ri.serviceInfo.packageName)) continue;
                    ComponentName cn = new ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name);
                    CharSequence label = ri.loadLabel(pm);
                    out.add(new String[]{cn.flattenToString(), (label == null ? ri.serviceInfo.packageName : label.toString())
                            + " (" + ri.serviceInfo.packageName + ")"});
                }
            } catch (Exception ignored) { }
            return out;
        }

        private static String services(Context c) {
            StringBuilder b = new StringBuilder();
            for (String[] s : list(c)) b.append(b.length() == 0 ? "" : ", ").append(s[0]);
            return b.length() == 0 ? "жодного" : b.toString();
        }

        private static String defaultService(Context c) {
            try {
                String v = android.provider.Settings.Secure.getString(c.getContentResolver(), "voice_recognition_service");
                return v == null || v.isEmpty() ? "не задано" : v;
            } catch (Exception e) {
                return "невідомо";
            }
        }

        /** Спершу «Speech Services by Google», потім застосунок Google, потім будь-який інший. */
        private static ComponentName bestService(Context c) {
            java.util.List<String[]> l = list(c);
            for (String pref : new String[]{"com.google.android.tts/", "com.google.android.googlequicksearchbox/"}) {
                for (String[] s : l) if (s[0].startsWith(pref)) return ComponentName.unflattenFromString(s[0]);
            }
            return l.isEmpty() ? null : ComponentName.unflattenFromString(l.get(0)[0]);
        }

        /** Викликати з головного потоку. */
        void run(short[] pcm, String lang, Done d) {
            if (!supported()) {
                d.fail("Розпізнавання на телефоні працює з Android 13. Виберіть у налаштуваннях розпізнавання через інтернет.");
                return;
            }
            final int my = ++gen;
            cur = d;
            ParcelFileDescriptor[] pipe;
            try {
                pipe = ParcelFileDescriptor.createPipe();
            } catch (Exception e) {
                finish(my, null, "канал звуку не створено: " + e);
                return;
            }
            readSide = pipe[0];
            final ParcelFileDescriptor writeSide = pipe[1];
            SpeechRecognizer sr;
            try {
                sr = make();
            } catch (Exception e) {
                finish(my, null, "розпізнавач не створено: " + e);
                return;
            }
            sr.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) { }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onPartialResults(Bundle partialResults) { }
                @Override public void onEvent(int eventType, Bundle params) { }

                @Override
                public void onError(int error) {
                    if (error == 7 || error == 6) {             // мови не почуто
                        finish(my, "", null);
                        return;
                    }
                    if ((error == 12 || error == 13) && Build.VERSION.SDK_INT >= 33 && !modelAsked) {
                        modelAsked = true;
                        try {
                            r.triggerModelDownload(intent(lang, null));
                            Journal.add(c, "розпізнавач: попросив завантажити мову " + lang);
                        } catch (Exception ignored) { }
                    }
                    if (error == 5 || error == 8 || error == 11) drop();
                    finish(my, null, why(error));
                }

                @Override
                public void onResults(Bundle results) {
                    ArrayList<String> l = results == null ? null : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    finish(my, l == null || l.isEmpty() ? "" : l.get(0), null);
                }
            });
            try {
                sr.startListening(intent(lang, pipe[0]));
            } catch (Exception e) {
                drop();
                finish(my, null, "розпізнавач не запустився: " + e);
                return;
            }
            new Thread(() -> {
                try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(writeSide)) {
                    o.write(Segmenter.pcmBytes(pcm));
                    o.write(new byte[Segmenter.RATE]);       // півсекунди тиші: кінець фрази
                } catch (Exception ignored) { }
            }, "rec-write").start();
            main.postDelayed(() -> {
                if (my == gen && cur != null) {
                    try {
                        r.cancel();
                    } catch (Exception ignored) { }
                    finish(my, null, "розпізнавач не відповів за 20 секунд");
                }
            }, 20000);
        }

        private Intent intent(String lang, ParcelFileDescriptor src) {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            if (src != null && Build.VERSION.SDK_INT >= 33) {
                i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, src)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Segmenter.RATE);
            }
            return i;
        }

        private void finish(int my, String text, String err) {
            if (my != gen || cur == null) return;
            Done d = cur;
            cur = null;
            if (readSide != null) {
                try {
                    readSide.close();
                } catch (Exception ignored) { }
                readSide = null;
            }
            if (err != null) d.fail(err);
            else d.ok(text == null ? "" : text.trim(), false);
        }

        private void drop() {
            try {
                if (r != null) r.destroy();
            } catch (Exception ignored) { }
            r = null;
        }

        void stop() {
            gen++;
            cur = null;
            if (readSide != null) {
                try {
                    readSide.close();
                } catch (Exception ignored) { }
                readSide = null;
            }
            drop();
        }

        private static String why(int e) {
            switch (e) {
                case 1: case 2: return "розпізнавач: немає інтернету (" + e + ")";
                case 3: return "розпізнавач не прийняв звук (3)";
                case 4: return "розпізнавач: помилка сервера (4)";
                case 5: return "розпізнавач: помилка програми (5)";
                case 8: return "розпізнавач зайнятий (8)";
                case 9: return "розпізнавачу бракує дозволу мікрофона (9)";
                case 10: return "розпізнавач: забагато запитів (10)";
                case 11: return "розпізнавач відключився (11)";
                case 12: return "розпізнавач не знає цієї мови (12)";
                case 13: return "мова для розпізнавання ще не завантажена (13)";
                default: return "розпізнавач: помилка " + e;
            }
        }
    }

    // ---------------- Gemini ----------------

    static String gemini(Context c, short[] pcm, String srcLang, String target, boolean translate, String before) throws Exception {
        String key = Cfg.s(c, "gemini_key", "").trim();
        if (key.isEmpty()) throw new Exception("Не вписано ключ Gemini (Налаштування → Ключ Gemini)");
        String model = Cfg.s(c, "gemini_model", "").trim();
        if (model.isEmpty()) model = "gemini-flash-latest";
        String src = "auto".equals(srcLang) ? "визнач сам" : Langs.name(srcLang);
        String task = translate
                ? "Переклади сказане на мову: " + Langs.name(target) + ". Поверни ТІЛЬКИ переклад одним рядком."
                : "Запиши сказане дослівно мовою оригіналу. Поверни ТІЛЬКИ текст одним рядком.";
        String system = "Ти синхронний перекладач відео для незрячої людини. Тобі дають уривок звуку з відео, кілька секунд. "
                + "Мова відео: " + src + ". " + task + " Без лапок, без пояснень, без позначок мовців. "
                + "Якщо в уривку немає мови (музика, тиша, шум) або слова нерозбірливі — поверни порожній рядок. "
                + "Якщо уривок обривається посеред слова — передай лише зрозуміле.";
        String user = before == null || before.isEmpty() ? "Уривок:" : "Попередня фраза (лише для зв'язності, її не повторюй): " + before + "\nУривок:";
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("text", user))
                .put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "audio/wav")
                        .put("data", Base64.encodeToString(Segmenter.wav(pcm), Base64.NO_WRAP))));
        JSONObject body = new JSONObject()
                .put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", new JSONObject().put("temperature", 0.2));
        JSONObject r = postJson("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent",
                new String[]{"x-goog-api-key", key}, body);
        JSONArray cands = r.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) return "";
        JSONObject content = cands.optJSONObject(0).optJSONObject("content");
        JSONArray ps = content == null ? null : content.optJSONArray("parts");
        StringBuilder b = new StringBuilder();
        if (ps != null) for (int i = 0; i < ps.length(); i++) b.append(ps.optJSONObject(i).optString("text", ""));
        return clean(b.toString());
    }

    // ---------------- OpenAI ----------------

    static String openai(Context c, short[] pcm, String srcLang) throws Exception {
        String key = Cfg.s(c, "openai_key", "").trim();
        if (key.isEmpty()) throw new Exception("Не вписано ключ OpenAI (Налаштування → Ключ OpenAI)");
        String model = Cfg.s(c, "openai_model", "").trim();
        if (model.isEmpty()) model = "whisper-1";
        String boundary = "----nika" + System.currentTimeMillis();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        field(body, boundary, "model", model);
        field(body, boundary, "response_format", "text");
        if (!"auto".equals(srcLang)) field(body, boundary, "language", srcLang);
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"part.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(Segmenter.wav(pcm));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpURLConnection conn = (HttpURLConnection) new URL("https://api.openai.com/v1/audio/transcriptions").openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            byte[] b = body.toByteArray();
            conn.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = conn.getOutputStream()) {
                o.write(b);
            }
            int rc = conn.getResponseCode();
            if (rc < 200 || rc > 299) throw new Exception(explain(rc, readAll(conn.getErrorStream())));
            return clean(readAll(conn.getInputStream()));
        } finally {
            conn.disconnect();
        }
    }

    private static void field(ByteArrayOutputStream o, String boundary, String name, String value) throws Exception {
        o.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    // ---------------- спільне ----------------

    static String clean(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1).trim();
        if (s.equals("\"\"") || s.equals("''") || s.equals("-") || s.equals("—") || s.equals("…") || s.equals("...")) return "";
        return s;
    }

    private static JSONObject postJson(String url, String[] headers, JSONObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            for (int i = 0; i + 1 < headers.length; i += 2) conn.setRequestProperty(headers[i], headers[i + 1]);
            byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = conn.getOutputStream()) {
                o.write(b);
            }
            int rc = conn.getResponseCode();
            if (rc < 200 || rc > 299) throw new Exception(explain(rc, readAll(conn.getErrorStream())));
            return new JSONObject(readAll(conn.getInputStream()));
        } finally {
            conn.disconnect();
        }
    }

    static String explain(int rc, String body) {
        String msg = body == null ? "" : body;
        try {
            JSONObject j = new JSONObject(msg);
            JSONObject e = j.optJSONObject("error");
            if (e != null) msg = e.optString("message", msg);
        } catch (Exception ignored) { }
        if (msg.length() > 200) msg = msg.substring(0, 200);
        switch (rc) {
            case 400: return "Запит не прийнято (400): " + msg;
            case 401: case 403: return "Ключ не підходить (" + rc + "): " + msg;
            case 404: return "Немає такої моделі (404): " + msg;
            case 429: return "Забагато запитів або скінчився ліміт ключа (429)";
            default: return "Помилка сервера " + rc + ": " + msg;
        }
    }

    static String readAll(InputStream in) {
        if (in == null) return "";
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0) o.write(buf, 0, n);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
