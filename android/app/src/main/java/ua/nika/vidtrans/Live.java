package ua.nika.vidtrans;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import androidx.media3.common.Player;

import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Живий переклад відео: звук → уривки → розпізнавання → переклад → голос; оригінал притишується.
 * Усе керування — у головному потоці.
 */
final class Live {
    static final String NIKA_TRANSLATE = "ua.trhelp.translator";

    interface Ui {
        /** Короткий стан для екрана (без озвучення). */
        void status(String s);

        /** Повідомлення, яке треба озвучити. */
        void message(String s);

        /** Що почуто і що сказано. */
        void said(String heard, String spoken);
    }

    private final Context c;
    private final Ui ui;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    final Segmenter seg;
    final Tap tap;
    private final Rec.Phone phone;
    private Player player;

    private boolean on = false;
    private int session = 0;

    private final ArrayDeque<short[]> recQ = new ArrayDeque<>();
    private boolean recBusy = false;
    private final ArrayDeque<String> trQ = new ArrayDeque<>();
    private boolean trBusy = false;
    private final ArrayDeque<String[]> sayQ = new ArrayDeque<>();
    private boolean speaking = false;
    private boolean pausedByUs = false;
    private int fails = 0;
    private String before = "";
    private int dropped = 0;

    private TextToSpeech tts;
    private String ttsPkg = "";
    private boolean ttsReady = false;
    private boolean ttsStarting = false;
    private int voiceGen = 0;
    private final ArrayList<Runnable> whenReady = new ArrayList<>();
    private final Map<String, Translator> translators = new HashMap<>();

    Live(Context ctx, Ui ui) {
        this.c = ctx.getApplicationContext();
        this.ui = ui;
        this.seg = new Segmenter((pcm, sf) -> main.post(() -> onSegment(pcm, sf)));
        this.tap = new Tap(c, seg);
        this.phone = new Rec.Phone(c);
    }

    void attach(Player p) {
        player = p;
    }

    /** Версія 6: відео грає на сторінці YouTube (з акаунтом), а не в нашому програвачі. null — знову наш програвач. */
    private YtPage page;
    private int pageRate = 0;

    void setPage(YtPage p) {
        page = p;
        pageRate = 0;
        if (p != null) p.tap(on, this::pagePcm);
        duck(false);
    }

    private void pagePcm(short[] mono, int rate) {
        if (rate != pageRate) {
            pageRate = rate;
            seg.format(rate, 1);
            Journal.add(c, "звук сторінки YouTube: " + rate + " Гц");
        }
        seg.feed(mono, mono.length);
    }

    private boolean playing() {
        return page != null ? page.isPlaying() : player != null && player.isPlaying();
    }

    boolean isOn() {
        return on;
    }

    // ---------------- налаштування ----------------

    static String mode(Context c) {
        String def = Gemma.nikaInstalled(c) ? "nika" : Rec.Phone.supported() ? "phone" : "gemini";
        return Cfg.s(c, "rec_mode", def);
    }

    /** Gemma і Gemini слухають звук і перекладають самі. */
    static boolean modelTranslates(String m) {
        return "gemini".equals(m) || "nika".equals(m) || "gemma".equals(m);
    }

    /** Збірка 4: мову відео визначати автоматично (стоїть сам) або вибрати вручну. */
    static boolean langManual(Context c) {
        return "manual".equals(Cfg.s(c, "lang_mode", "auto")) && !"auto".equals(Cfg.s(c, "src_lang", "en"));
    }

    /** Мова відео, визначена при відкритті: з даних YouTube або за назвою. */
    static volatile String detected = "";
    static volatile String detectedFrom = "";

    /** Мова відео для Gemma, Gemini, OpenAI: вибрана вручну або "auto" (модель чує сама). */
    static String src(Context c) {
        return langManual(c) ? Cfg.s(c, "src_lang", "en") : "auto";
    }

    /** Розпізнавачу телефону мову треба знати наперед. */
    static String phoneSrc(Context c) {
        if (langManual(c)) return Cfg.s(c, "src_lang", "en");
        return detected.isEmpty() ? "en" : detected;
    }

    static String langSay(Context c) {
        if (langManual(c)) return "Мова відео: " + Langs.name(src(c)) + ", вибрана вручну.";
        if (!"phone".equals(mode(c))) return "Мова відео визначається автоматично.";
        String d = phoneSrc(c);
        String from = detected.isEmpty() ? "не вдалося визначити, беру англійську" : detectedFrom;
        return "Мова відео: " + Langs.name(d) + " (" + from + ").";
    }

    static String target(Context c) {
        return Cfg.s(c, "target_lang", "uk");
    }

    static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Голос: вибраний рушій, а якщо не вибрано — Ніка Translate (якщо є), інакше типовий у телефоні. */
    static String engine(Context c) {
        String e = Cfg.s(c, "tts_engine", "");
        if (!e.isEmpty() && (e.equals("system") || installed(c, e))) return e;
        return installed(c, NIKA_TRANSLATE) ? NIKA_TRANSLATE : "system";
    }

    static boolean viaNikaTranslate(Context c) {
        return NIKA_TRANSLATE.equals(engine(c));
    }

    static String modeName(String m) {
        switch (m) {
            case "phone": return "на телефоні";
            case "nika": return "Gemma в Ніці, без інтернету";
            case "gemma": return "Gemma в цій програмі, без інтернету";
            case "gemini": return "через інтернет, Gemini";
            case "openai": return "через інтернет, OpenAI";
            default: return m;
        }
    }

    // ---------------- голос ----------------

    /** Підготувати голос (і після зміни налаштувань). */
    void prepareVoice(Runnable ready) {
        String want = engine(c);
        if (tts != null && want.equals(ttsPkg) && ttsReady) {
            applyVoice();
            if (ready != null) ready.run();
            return;
        }
        if (tts != null && want.equals(ttsPkg) && ttsStarting) {      // ще запускається — дочекатися
            if (ready != null) whenReady.add(ready);
            return;
        }
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Exception ignored) { }
        }
        ttsReady = false;
        ttsStarting = true;
        ttsPkg = want;
        whenReady.clear();
        if (ready != null) whenReady.add(ready);
        final int[] me = {0};
        TextToSpeech.OnInitListener l = status -> main.post(() -> {
            if (me[0] != voiceGen) return;
            ttsStarting = false;
            ttsReady = status == TextToSpeech.SUCCESS;
            Journal.add(c, "голос " + want + (ttsReady ? " готовий" : " не запустився (" + status + ")"));
            if (!ttsReady) {
                ui.message("Голос не запустився. Виберіть інший голос у налаштуваннях.");
                return;
            }
            applyVoice();
            ArrayList<Runnable> rs = new ArrayList<>(whenReady);
            whenReady.clear();
            for (Runnable r : rs) r.run();
        });
        me[0] = ++voiceGen;
        tts = "system".equals(want) ? new TextToSpeech(c, l) : new TextToSpeech(c, l, want);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }

            @Override public void onDone(String id) {
                main.post(() -> spoken(id));
            }

            @Override public void onError(String id) {
                main.post(() -> spoken(id));
            }

            @Override public void onStop(String id, boolean interrupted) {
                main.post(() -> spoken(id));
            }
        });
    }

    private void applyVoice() {
        try {
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            int r = tts.setLanguage(new Locale(target(c)));
            if (!NIKA_TRANSLATE.equals(ttsPkg) && (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED)) {
                ui.message("У вибраного голосу немає мови: " + Langs.name(target(c)) + ". Виберіть інший голос.");
            }
        } catch (Exception e) {
            Journal.add(c, "голос: " + e);
        }
    }

    /** Список голосових рушіїв телефону: [пакет, назва]. */
    List<TextToSpeech.EngineInfo> engines() {
        return tts == null ? new ArrayList<>() : tts.getEngines();
    }

    // ---------------- увімкнути / вимкнути ----------------

    /** Повертає null, якщо можна вмикати, інакше пояснення. */
    String check() {
        String m = mode(c);
        if ("phone".equals(m)) {
            if (!Rec.Phone.supported()) return "Розпізнавання на телефоні працює з Android 13. Виберіть у налаштуваннях Gemini або OpenAI.";
        }
        if ("gemini".equals(m) && Cfg.s(c, "gemini_key", "").trim().isEmpty()) return "Впишіть ключ Gemini в налаштуваннях.";
        if ("gemma".equals(m)) {
            String w = Gemma.ownStatus(c);
            if (w != null) return w;
        }
        if ("openai".equals(m) && Cfg.s(c, "openai_key", "").trim().isEmpty()) return "Впишіть ключ OpenAI в налаштуваннях.";
        return null;
    }

    void start() {
        on = true;
        session++;
        fails = 0;
        dropped = 0;
        emptyLoud = 0;
        lastHeard = "";
        before = "";
        clearQueues();
        String m = mode(c);
        seg.setMaxMs(Cfg.i(c, "seg_ms", "phone".equals(m) ? 8000 : 6000));
        seg.setOn(true);
        if (page != null) page.tap(true, this::pagePcm);
        prepareVoice(null);
        duck(false);
        String how = ("phone".equals(m) ? Langs.name(phoneSrc(c)) : Langs.name(src(c))) + " → "
                + (viaNikaTranslate(c) ? "мова з налаштувань Ніка Translate" : Langs.name(target(c)));
        Journal.add(c, "переклад увімкнено: " + how + ", розпізнавання " + modeName(m) + ", голос " + engine(c));
        ui.message("Переклад увімкнено. " + langSay(c));
        ui.status("Переклад: " + how + ". Розпізнавання " + modeName(m) + ".");
        String pre = "phone".equals(m) ? phoneSrc(c) : src(c);
        if (needLocalTranslate() && !"auto".equals(pre) && !pre.equals(target(c))) {
            Translator t = translator(pre, target(c));
            if (t != null) {
                t.downloadModelIfNeeded(new DownloadConditions.Builder().build())
                        .addOnFailureListener(e -> Journal.add(c, "модель перекладу не завантажилась: " + e));
            }
        }
    }

    void stop() {
        if (!on) return;
        on = false;
        session++;
        seg.setOn(false);
        if (page != null) page.tap(false, null);
        clearQueues();
        phone.stop();
        try {
            if (tts != null) tts.stop();
        } catch (Exception ignored) { }
        speaking = false;
        duck(false);
        resumeIfPaused();
        Journal.add(c, "переклад вимкнено" + (dropped > 0 ? ", пропущено фраз через відставання: " + dropped : ""));
        ui.message("Переклад вимкнено");
        ui.status("Переклад вимкнено.");
    }

    void release() {
        stop();
        phone.stop();
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Exception ignored) { }
        }
        for (Translator t : translators.values()) t.close();
        net.shutdownNow();
    }

    /** Перемотали або відкрили інше відео: старе вже не перекладаємо. */
    void reset() {
        session++;
        clearQueues();
        phone.stop();
        try {
            if (tts != null) tts.stop();
        } catch (Exception ignored) { }
        speaking = false;
        pausedByUs = false;
        before = "";
        lastHeard = "";
        duck(false);
    }

    private void clearQueues() {
        recQ.clear();
        trQ.clear();
        sayQ.clear();
        recBusy = false;
        trBusy = false;
    }

    // ---------------- гучність оригіналу ----------------

    void duck(boolean speakingNow) {
        if (player == null && page == null) return;
        boolean active = false;
        float level = Cfg.i(c, "orig_vol", 20) / 100f;
        if (on) {
            boolean always = "always".equals(Cfg.s(c, "duck_mode", "always"));
            active = always || speakingNow;
        }
        if (page != null) {
            page.duck(Cfg.s(c, "duck_what", "voice"), active ? level : 1f);
            return;
        }
        if ("voice".equals(Cfg.s(c, "duck_what", "voice"))) {
            player.setVolume(1f);
            tap.voice.setGain(active ? level : 1f);
        } else {
            tap.voice.setGain(1f);
            player.setVolume(active ? level : 1f);
        }
    }

    private void resumeIfPaused() {
        if (pausedByUs) {
            if (page != null) page.play();
            else if (player != null) player.play();
        }
        pausedByUs = false;
        waitSince = 0;
    }

    // ---------------- уривки → розпізнавання ----------------

    private int emptyLoud = 0;
    private String lastHeard = "";

    /** Чи текст майже такий самий, як попередній (≥ 70% спільних слів). */
    private boolean repeat(String t) {
        java.util.Set<String> a = words(t), b = words(lastHeard);
        if (a.isEmpty() || b.isEmpty()) return false;
        int common = 0;
        for (String w : a) if (b.contains(w)) common++;
        return common >= 0.7 * Math.min(a.size(), b.size()) && common >= 0.6 * a.size();
    }

    private static java.util.Set<String> words(String t) {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (String w : t.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (w.length() > 1) s.add(w);
        return s;
    }

    private static int level(short[] pcm) {
        double e = 0;
        for (short v : pcm) e += (double) v * v;
        return pcm.length == 0 ? 0 : (int) Math.sqrt(e / pcm.length);
    }

    private void onSegment(short[] pcm, int speechFrames) {
        if (!on) return;
        recQ.add(pcm);
        while (recQ.size() > 3) {
            recQ.poll();
            dropped++;
            Journal.add(c, "розпізнавання відстає: пропущено уривок");
        }
        pumpRec();
    }

    private void pumpRec() {
        if (!on || recBusy || recQ.isEmpty()) return;
        recBusy = true;
        final short[] pcm = recQ.poll();
        final int my = session;
        final long t0 = System.currentTimeMillis();
        final String m = mode(c);
        final float sec = pcm.length / (float) Segmenter.RATE;
        final int lvl = level(pcm);
        Rec.Done d = new Rec.Done() {
            @Override
            public void ok(String text, boolean translated) {
                if (my != session) return;
                recBusy = false;
                fails = 0;
                Journal.add(c, String.format(Locale.US, "уривок %.1f с, гучність %d, розпізнано за %d мс: [%s]%s", sec, lvl,
                        System.currentTimeMillis() - t0, text, translated ? " (уже переклад)" : ""));
                if ("phone".equals(m) && text.isEmpty() && lvl > 800) {
                    if (++emptyLoud == 3) {
                        ui.message("Розпізнавач на телефоні не чує звуку відео. Виберіть у налаштуваннях Gemma, Gemini або інший розпізнавач.");
                    }
                } else if (!text.isEmpty()) {
                    emptyLoud = 0;
                }
                if (!text.isEmpty() && repeat(text)) {
                    Journal.add(c, "повтор попередньої фрази — не кажу");
                    text = "";
                }
                if (!text.isEmpty()) {
                    lastHeard = text;
                    if (translated) {
                        before = text;
                        say(text, text);
                    }
                    else toTranslate(text);
                }
                pumpRec();
            }

            @Override
            public void fail(String why) {
                if (my != session) return;
                fails++;
                Journal.add(c, "розпізнавання не вдалося: " + why);
                ui.status(why);
                boolean fatal = why.contains("Ключ") || why.contains("ключ") || why.contains("моделі") || why.contains("Android 13")
                        || why.contains("мікрофона") || why.contains("не знає цієї мови") || why.contains("не завантажен")
                        || why.contains("не вміє звук") || why.contains("замало пам'яті");
                if (fatal || fails >= 5) {
                    ui.message("Переклад зупинено: " + why);
                    stop();
                    return;
                }
                main.postDelayed(() -> {
                    if (my != session) return;
                    recBusy = false;
                    pumpRec();
                }, why.contains("429") ? 5000 : why.contains("зайнята") ? 2000 : 800);
            }
        };
        if ("phone".equals(m)) {
            phone.run(pcm, Langs.bcp(phoneSrc(c)), d);
            return;
        }
        final boolean translateToo = modelTranslates(m) && !viaNikaTranslate(c);
        // Збірка 4: маленька Gemma з підказкою «попередня фраза» часто просто повторює її — їй підказки не даємо.
        final String prev = "nika".equals(m) || "gemma".equals(m) ? "" : before;
        net.execute(() -> {
            String text = null, err = null;
            try {
                switch (m) {
                    case "gemini": text = Rec.gemini(c, pcm, src(c), target(c), translateToo, prev); break;
                    case "nika": text = Gemma.viaNika(c, pcm, translateToo, target(c), prev); break;
                    case "gemma": text = Gemma.own(c, pcm, translateToo, target(c), prev); break;
                    default: text = Rec.openai(c, pcm, src(c)); break;
                }
            } catch (Exception e) {
                err = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final String t = text, er = err;
            main.post(() -> {
                if (er != null) d.fail(er);
                else d.ok(t, translateToo);
            });
        });
    }

    // ---------------- переклад на телефоні ----------------

    private boolean needLocalTranslate() {
        return !viaNikaTranslate(c) && !modelTranslates(mode(c));
    }

    private void toTranslate(String text) {
        before = text;
        if (viaNikaTranslate(c)) {             // Ніка Translate перекладе сама
            say(text, text);
            return;
        }
        trQ.add(text);
        pumpTr();
    }

    private void pumpTr() {
        if (!on || trBusy || trQ.isEmpty()) return;
        trBusy = true;
        final String text = trQ.poll();
        final int my = session;
        final String to = target(c);
        String from = "phone".equals(mode(c)) ? phoneSrc(c) : src(c);
        if ("auto".equals(from)) {
            LanguageIdentification.getClient().identifyLanguage(text)
                    .addOnSuccessListener(code -> translateFrom(my, text, code == null || "und".equals(code) ? "en" : code, to))
                    .addOnFailureListener(e -> translateFrom(my, text, "en", to));
        } else {
            translateFrom(my, text, from, to);
        }
    }

    private void translateFrom(int my, String text, String from, String to) {
        if (my != session) return;
        if (from.equals(to)) {
            trDone(my, text, text);
            return;
        }
        Translator t = translator(from, to);
        if (t == null) {
            Journal.add(c, "переклад на телефоні не вміє " + from + " → " + to + ", кажу оригінал");
            trDone(my, text, text);
            return;
        }
        t.downloadModelIfNeeded(new DownloadConditions.Builder().build())
                .addOnSuccessListener(v -> t.translate(text)
                        .addOnSuccessListener(r -> trDone(my, text, r))
                        .addOnFailureListener(e -> {
                            Journal.add(c, "переклад: " + e);
                            trDone(my, text, text);
                        }))
                .addOnFailureListener(e -> {
                    Journal.add(c, "модель перекладу не завантажилась: " + e);
                    ui.status("Модель перекладу не завантажилась. Потрібен інтернет.");
                    trDone(my, text, text);
                });
    }

    private void trDone(int my, String heard, String result) {
        if (my != session) return;
        trBusy = false;
        say(heard, result);
        pumpTr();
    }

    private Translator translator(String from, String to) {
        String a = TranslateLanguage.fromLanguageTag(from), b = TranslateLanguage.fromLanguageTag(to);
        if (a == null || b == null) return null;
        String k = a + ">" + b;
        Translator t = translators.get(k);
        if (t == null) {
            t = Translation.getClient(new TranslatorOptions.Builder().setSourceLanguage(a).setTargetLanguage(b).build());
            translators.put(k, t);
        }
        return t;
    }

    // ---------------- голос перекладу ----------------

    private void say(String heard, String text) {
        if (!on) return;
        sayQ.add(new String[]{heard, text});
        while (sayQ.size() > 4) {
            sayQ.poll();
            dropped++;
            Journal.add(c, "переклад відстає: пропущено фразу");
        }
        speakNext();
    }

    private int uttN = 0;

    private void speakNext() {
        if (!on || speaking || sayQ.isEmpty()) return;
        if (!ttsReady) {
            prepareVoice(this::speakNext);
            return;
        }
        String[] p = sayQ.poll();
        speaking = true;
        float base = Cfg.i(c, "tts_rate", 100) / 100f;
        float rate = base * (sayQ.size() >= 2 ? 1.35f : sayQ.size() == 1 ? 1.15f : 1f);
        tts.setSpeechRate(rate);
        duck(true);
        if (Cfg.b(c, "wait", false) && playing()) {
            pausedByUs = true;
            if (page != null) page.pause();
            else player.pause();
        }
        ui.said(p[0], p[1]);
        Bundle b = new Bundle();
        b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f);
        tts.speak(p[1], TextToSpeech.QUEUE_FLUSH, b, "u" + (++uttN));
    }

    private void spoken(String id) {
        if (!("u" + uttN).equals(id)) return;
        speaking = false;
        if (sayQ.isEmpty()) {
            duck(false);
            if (recQ.isEmpty() && !recBusy && trQ.isEmpty() && !trBusy) resumeIfPaused();
            else if (pausedByUs) main.postDelayed(this::resumeWhenIdle, 300);
        }
        speakNext();
    }

    /** У режимі «відео чекає» — грати далі, коли переклад договорено і нового немає (не довше 4 с). */
    private long waitSince = 0;

    private void resumeWhenIdle() {
        if (!pausedByUs || speaking) return;
        if (waitSince == 0) waitSince = System.currentTimeMillis();
        boolean idle = recQ.isEmpty() && !recBusy && trQ.isEmpty() && !trBusy && sayQ.isEmpty();
        if (idle || System.currentTimeMillis() - waitSince > 4000) {
            waitSince = 0;
            resumeIfPaused();
        } else {
            main.postDelayed(this::resumeWhenIdle, 300);
        }
    }
}
