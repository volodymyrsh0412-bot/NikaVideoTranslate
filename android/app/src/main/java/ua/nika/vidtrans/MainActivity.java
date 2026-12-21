package ua.nika.vidtrans;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.PlayerView;

import org.schabi.newpipe.extractor.stream.StreamInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ніка Переклад відео (тест): відкрити посилання YouTube (або поділитися з YouTube чи Плейстріму), натиснути
 * «Переклад» — оригінал притихає, голос перекладає сказане з невеликою затримкою.
 */
public class MainActivity extends Activity implements Live.Ui {
    private static final int REQ_FILE = 11;
    private static final int REQ_MIC = 12;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private ExoPlayer player;
    private PlayerView pv;
    private Live live;
    private EditText link;
    private Button btnTr, btnPlay;
    private TextView status, heard;
    private String title = "";
    private int loadToken = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        live = new Live(this, this);
        buildUi();
        player = new ExoPlayer.Builder(this, live.tap.renderers(this)).build();
        player.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        pv.setPlayer(player);
        live.attach(player);
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean playing) {
                btnPlay.setText(playing ? "Пауза" : "Грати");
                pv.setKeepScreenOn(playing);
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                // Пауза людиною — перекласти те, що вже почуто.
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) live.seg.flushNow();
            }

            @Override
            public void onPositionDiscontinuity(Player.PositionInfo o, Player.PositionInfo n, int reason) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) live.reset();
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    live.seg.flushNow();
                    say("Відео закінчилось");
                }
            }

            @Override
            public void onPlayerError(PlaybackException e) {
                Journal.add(MainActivity.this, "програвач: " + e.getErrorCodeName() + " " + e.getMessage());
                say("Відео не грає: " + e.getErrorCodeName());
            }
        });
        live.prepareVoice(null);
        Journal.add(this, "запуск, збірка " + BuildConfig.VERSION_CODE + ", Android " + Build.VERSION.RELEASE);
        Updater.autoCheck(this, this::say);
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handle(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Updater.resumeIfAllowed(this, this::say);
    }

    @Override
    protected void onDestroy() {
        live.release();
        player.release();
        bg.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ екран

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(8);
        root.setPadding(pad, pad, pad, pad);

        link = new EditText(this);
        link.setHint("Посилання на відео (YouTube, Плейстрім)");
        link.setContentDescription("Посилання на відео");
        link.setSingleLine(true);
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        link.setImeOptions(EditorInfo.IME_ACTION_GO);
        link.setOnEditorActionListener((v, a, e) -> {
            openLink(link.getText().toString());
            return true;
        });
        root.addView(link, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout r1 = row(root);
        btn(r1, "Відкрити", v -> openLink(link.getText().toString()));
        btn(r1, "Вставити і відкрити", v -> pasteAndOpen());
        btn(r1, "Файл", v -> pickFile());

        pv = new PlayerView(this);
        pv.setContentDescription("Відео");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1f);
        root.addView(pv, lp);

        LinearLayout r2 = row(root);
        btn(r2, "Назад 10 секунд", v -> seekBy(-10000));
        btnPlay = btn(r2, "Грати", v -> togglePlay());
        btn(r2, "Вперед 10 секунд", v -> seekBy(10000));

        LinearLayout r3 = row(root);
        btnTr = btn(r3, "Переклад: вимкнено", v -> toggleTranslate());
        btnTr.setTypeface(Typeface.DEFAULT_BOLD);
        btnTr.setMinHeight(dp(64));
        btn(r3, "Налаштування", v -> settings());

        status = new TextView(this);
        status.setPadding(0, dp(6), 0, 0);
        status.setText("Відкрийте відео: вставте посилання або поділіться ним з YouTube чи Плейстріму.");
        root.addView(status);

        heard = new TextView(this);
        heard.setPadding(0, dp(4), 0, 0);
        heard.setMaxLines(4);
        heard.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        root.addView(heard);

        setContentView(root);
    }

    private LinearLayout row(LinearLayout root) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private Button btn(LinearLayout row, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void say(String text) {
        if (text == null || text.isEmpty()) return;
        status.setText(text);
        status.announceForAccessibility(text);
    }

    // Live.Ui
    @Override
    public void status(String s) {
        status.setText(s);
    }

    @Override
    public void message(String s) {
        say(s);
        btnTr.setText(live.isOn() ? "Переклад: увімкнено" : "Переклад: вимкнено");
    }

    @Override
    public void said(String h, String spoken) {
        heard.setText(h.equals(spoken) ? spoken : spoken + "\n(" + h + ")");
    }

    // ------------------------------------------------------------------ відкриття

    private void handle(Intent i) {
        if (i == null) return;
        String a = i.getAction();
        if ("ua.nika.vidtrans.INSTALL_UPDATE".equals(a)) {
            Updater.check(this, true, this::say);
            return;
        }
        if (Intent.ACTION_SEND.equals(a)) {
            Uri s = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (s != null) {
                openFile(s);
                return;
            }
            String t = i.getStringExtra(Intent.EXTRA_TEXT);
            String sub = i.getStringExtra(Intent.EXTRA_SUBJECT);
            if (sub != null && !sub.isEmpty()) title = sub;
            String u = Yt.urlIn(t);
            if (!u.isEmpty()) {
                link.setText(u);
                openLink(u);
            } else {
                say("У тому, чим поділились, немає посилання.");
            }
            return;
        }
        if (Intent.ACTION_VIEW.equals(a) && i.getData() != null) {
            Uri d = i.getData();
            String sc = d.getScheme();
            if ("http".equals(sc) || "https".equals(sc)) {
                link.setText(d.toString());
                openLink(d.toString());
            } else {
                openFile(d);
            }
        }
    }

    private void pasteAndOpen() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData cd = cm == null ? null : cm.getPrimaryClip();
        CharSequence t = cd != null && cd.getItemCount() > 0 ? cd.getItemAt(0).coerceToText(this) : null;
        String u = Yt.urlIn(t == null ? "" : t.toString());
        if (u.isEmpty()) {
            say("У буфері обміну немає посилання.");
            return;
        }
        link.setText(u);
        openLink(u);
    }

    private void openLink(String text) {
        String u = Yt.urlIn(text);
        if (u.isEmpty()) {
            say("Впишіть або вставте посилання на відео.");
            return;
        }
        final int my = ++loadToken;
        live.reset();
        say("Відкриваю відео…");
        bg.execute(() -> {
            try {
                Yt.init(this);
                StreamInfo s = Yt.stream(u);
                MediaSource src = Media.build(s);
                Journal.add(this, "відкрито: " + s.getName() + " — " + Media.lastChoice);
                main.post(() -> {
                    if (my != loadToken) return;
                    title = s.getName();
                    player.setMediaSource(src);
                    player.prepare();
                    player.play();
                    say("Грає: " + title);
                });
            } catch (Throwable e) {
                Journal.add(this, "не відкрилось " + u + ": " + e);
                main.post(() -> {
                    if (my == loadToken) say(Yt.why(e));
                });
            }
        });
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*"});
        try {
            startActivityForResult(i, REQ_FILE);
        } catch (Exception e) {
            say("Не вдалося відкрити вибір файлу.");
        }
    }

    private void openFile(Uri u) {
        ++loadToken;
        live.reset();
        title = u.getLastPathSegment() == null ? "файл" : u.getLastPathSegment();
        player.setMediaSource(Media.local(this, u, title));
        player.prepare();
        player.play();
        Journal.add(this, "відкрито файл");
        say("Грає файл");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE && res == RESULT_OK && data != null && data.getData() != null) openFile(data.getData());
    }

    private void togglePlay() {
        if (player.getMediaItemCount() == 0) {
            say("Спершу відкрийте відео.");
            return;
        }
        if (player.isPlaying()) player.pause();
        else player.play();
    }

    private void seekBy(long ms) {
        if (player.getMediaItemCount() == 0) return;
        long p = Math.max(0, player.getCurrentPosition() + ms);
        player.seekTo(p);
        say((ms < 0 ? "Назад, " : "Вперед, ") + (p / 60000) + " хвилин " + (p / 1000 % 60) + " секунд");
    }

    // ------------------------------------------------------------------ переклад

    private void toggleTranslate() {
        if (live.isOn()) {
            live.stop();
            return;
        }
        String why = live.check();
        if (why != null) {
            say(why);
            return;
        }
        if ("nika".equals(Live.mode(this))) {
            say("Перевіряю Gemma в Ніці…");
            bg.execute(() -> {
                String w = Gemma.nikaStatus(this);
                main.post(() -> {
                    if (w != null) say(w);
                    else live.start();
                });
            });
            return;
        }
        if ("phone".equals(Live.mode(this)) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this).setTitle("Дозвіл для розпізнавання")
                    .setMessage("Розпізнавач мови Android вимагає дозвіл «Мікрофон». Мікрофон не вмикається: програма "
                            + "передає розпізнавачу тільки звук відео.")
                    .setPositiveButton("Дати дозвіл", (d, w) -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC))
                    .setNegativeButton("Скасувати", null).show();
            return;
        }
        live.start();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == REQ_MIC) {
            if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) live.start();
            else say("Без дозволу розпізнавання на телефоні не працює. Можна вибрати Gemini або OpenAI в налаштуваннях.");
        }
    }

    // ------------------------------------------------------------------ налаштування

    private interface Pick {
        void on(int which);
    }

    private void choose(String t, String[] items, int cur, Pick p) {
        new AlertDialog.Builder(this).setTitle(t)
                .setSingleChoiceItems(items, cur, (d, w) -> {
                    d.dismiss();
                    p.on(w);
                })
                .setNegativeButton("Назад", (d, w) -> settings())
                .setOnCancelListener(d -> settings())
                .show();
    }

    private void askText(String t, String hint, String cur, boolean secret, java.util.function.Consumer<String> done) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(cur);
        e.setContentDescription(hint);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        new AlertDialog.Builder(this).setTitle(t).setView(e)
                .setPositiveButton("Зберегти", (d, w) -> {
                    done.accept(e.getText().toString().trim());
                    settings();
                })
                .setNegativeButton("Назад", (d, w) -> settings())
                .show();
    }

    private static final int[] VOLS = {0, 10, 20, 30, 50};
    private static final int[] SEGS = {4000, 6000, 8000};
    private static final int[] RATES = {80, 100, 120, 140, 160};

    private void settings() {
        boolean nt = Live.viaNikaTranslate(this);
        String mode = Live.mode(this);
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("Мова відео: " + Langs.name(Live.src(this)));
        acts.add(this::pickSrc);
        labels.add("Мова перекладу: " + (nt ? "задається в Ніка Translate" : Langs.name(Live.target(this))));
        acts.add(this::pickTarget);
        labels.add("Розпізнавання: " + Live.modeName(mode));
        acts.add(this::pickMode);
        labels.add("Модель Gemma в цій програмі: " + ownGemmaState());
        acts.add(this::gemmaDialog);
        labels.add("Голос перекладу: " + engineName(Live.engine(this)));
        acts.add(this::voiceDialog);
        labels.add("Швидкість голосу: " + Cfg.i(this, "tts_rate", 100) + "%");
        acts.add(() -> choose("Швидкість голосу", pct(RATES), idxInt(RATES, Cfg.i(this, "tts_rate", 100)), k -> {
            Cfg.put(this, "tts_rate", RATES[k]);
            settings();
        }));
        labels.add("Звук оригіналу під час перекладу: " + Cfg.i(this, "orig_vol", 20) + "%");
        acts.add(() -> choose("Звук оригіналу", pct(VOLS), idxInt(VOLS, Cfg.i(this, "orig_vol", 20)), k -> {
            Cfg.put(this, "orig_vol", VOLS[k]);
            live.duck(false);
            settings();
        }));
        labels.add("Коли притишувати: " + ("always".equals(Cfg.s(this, "duck_mode", "always")) ? "весь час, поки увімкнено переклад" : "тільки коли звучить переклад"));
        acts.add(() -> {
            String[] v = {"always", "speech"};
            choose("Коли притишувати", new String[]{"Весь час, поки увімкнено переклад", "Тільки коли звучить переклад"},
                    idx(v, Cfg.s(this, "duck_mode", "always")), k -> {
                        Cfg.put(this, "duck_mode", v[k]);
                        live.duck(false);
                        settings();
                    });
        });
        labels.add("Відео чекає, поки звучить переклад: " + (Cfg.b(this, "wait", false) ? "так" : "ні"));
        acts.add(() -> {
            Cfg.put(this, "wait", !Cfg.b(this, "wait", false));
            say(Cfg.b(this, "wait", false) ? "Відео чекатиме, поки звучить переклад" : "Відео не чекає на переклад");
            settings();
        });
        int segDef = "phone".equals(mode) ? 8000 : 6000;
        labels.add("Довжина уривка: " + Cfg.i(this, "seg_ms", segDef) / 1000 + " с");
        acts.add(() -> {
            String[] n = {"4 секунди (швидше, але частіше рве фрази)", "6 секунд", "8 секунд (повніші фрази, більша затримка)"};
            choose("Довжина уривка", n, idxInt(SEGS, Cfg.i(this, "seg_ms", segDef)), k -> {
                Cfg.put(this, "seg_ms", SEGS[k]);
                settingsChanged();
            });
        });
        labels.add("Розпізнавач на телефоні: " + phoneRecName());
        acts.add(this::phoneRecDialog);
        labels.add("Ключ Gemini: " + (Cfg.s(this, "gemini_key", "").isEmpty() ? "не вписано" : "вписано"));
        acts.add(() -> askText("Ключ Gemini", "Ключ з aistudio.google.com", Cfg.s(this, "gemini_key", ""), true, v -> Cfg.put(this, "gemini_key", v)));
        labels.add("Модель Gemini: " + nz(Cfg.s(this, "gemini_model", ""), "gemini-flash-latest"));
        acts.add(() -> askText("Модель Gemini", "Порожньо — gemini-flash-latest", Cfg.s(this, "gemini_model", ""), false, v -> Cfg.put(this, "gemini_model", v)));
        labels.add("Ключ OpenAI: " + (Cfg.s(this, "openai_key", "").isEmpty() ? "не вписано" : "вписано"));
        acts.add(() -> askText("Ключ OpenAI", "Ключ з platform.openai.com", Cfg.s(this, "openai_key", ""), true, v -> Cfg.put(this, "openai_key", v)));
        labels.add("Модель OpenAI: " + nz(Cfg.s(this, "openai_model", ""), "whisper-1"));
        acts.add(() -> askText("Модель OpenAI", "Порожньо — whisper-1", Cfg.s(this, "openai_model", ""), false, v -> Cfg.put(this, "openai_model", v)));
        labels.add("Журнал роботи");
        acts.add(this::journalDialog);
        labels.add("Перевірити оновлення");
        acts.add(() -> Updater.check(this, true, this::say));
        labels.add("Про програму");
        acts.add(this::about);
        new AlertDialog.Builder(this).setTitle("Налаштування")
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton("Закрити", null)
                .show();
    }

    private static String nz(String s, String def) {
        return s == null || s.trim().isEmpty() ? def : s.trim();
    }

    private void pickSrc() {
        String[] codes = new String[Langs.CODES.length + 1];
        String[] names = new String[codes.length];
        codes[0] = "auto";
        names[0] = Langs.name("auto");
        for (int i = 0; i < Langs.CODES.length; i++) {
            codes[i + 1] = Langs.CODES[i];
            names[i + 1] = Langs.NAMES[i];
        }
        choose("Мова відео", names, idx(codes, Live.src(this)), k -> {
            Cfg.put(this, "src_lang", codes[k]);
            settingsChanged();
        });
    }

    private void pickTarget() {
        if (Live.viaNikaTranslate(this)) {
            info("Мова перекладу", "Голос перекладу зараз — Ніка Translate. Вона перекладає сама, на ту мову, "
                    + "яку вибрано в самій Ніка Translate. Щоб вибрати мову тут, виберіть інший голос перекладу.");
            return;
        }
        choose("Мова перекладу", Langs.NAMES, idx(Langs.CODES, Live.target(this)), k -> {
            Cfg.put(this, "target_lang", Langs.CODES[k]);
            settingsChanged();
        });
    }

    private void pickMode() {
        String[] m = {"nika", "gemma", "phone", "gemini", "openai"};
        String[] n = {"Gemma в Ніці (без інтернету, модель з Ніки)",
                "Gemma в цій програмі (без інтернету, своя модель)",
                "Розпізнавач на телефоні (Android 13 і новіші)",
                "Через інтернет: Gemini (ваш ключ)",
                "Через інтернет: OpenAI (ваш ключ)"};
        choose("Розпізнавання", n, idx(m, Live.mode(this)), k -> {
            Cfg.put(this, "rec_mode", m[k]);
            if ("gemma".equals(m[k]) && Gemma.ownStatus(this) != null) {
                gemmaDialog();
                return;
            }
            settingsChanged();
        });
    }

    private String ownGemmaState() {
        Gemma.Model m = Gemma.selected(this);
        int p = Gemma.downloading(this, m);
        if (p >= 0) return m.name + ", завантажується " + p + "%";
        return m.name + (Gemma.ready(this, m) ? ", завантажена" : ", не завантажена");
    }

    /** Своя модель Gemma: для тих, у кого немає Ніки. */
    private void gemmaDialog() {
        Gemma.Model m = Gemma.selected(this);
        int p = Gemma.downloading(this, m);
        boolean ready = Gemma.ready(this, m);
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("Модель: " + m.name + " (" + m.gb + " ГБ, потрібно " + m.minRamGb + " ГБ пам'яті)");
        acts.add(() -> {
            String[] names = new String[Gemma.MODELS.length];
            int cur = 0;
            for (int i = 0; i < names.length; i++) {
                Gemma.Model x = Gemma.MODELS[i];
                names[i] = x.name + ", " + x.gb + " ГБ, пам'яті від " + x.minRamGb + " ГБ" + (Gemma.ready(this, x) ? ", завантажена" : "");
                if (x.id.equals(m.id)) cur = i;
            }
            new AlertDialog.Builder(this).setTitle("Яку модель")
                    .setSingleChoiceItems(names, cur, (d, w) -> {
                        d.dismiss();
                        Cfg.put(this, "gemma_model", Gemma.MODELS[w].id);
                        GemmaAudio.release();
                        gemmaDialog();
                    })
                    .setNegativeButton("Назад", (d, w) -> gemmaDialog()).show();
        });
        if (p >= 0) {
            labels.add("Завантажується: " + p + "%. Оновити");
            acts.add(this::gemmaDialog);
            labels.add("Скасувати завантаження");
            acts.add(() -> {
                Gemma.delete(this, m);
                say("Завантаження скасовано");
                gemmaDialog();
            });
        } else if (ready) {
            labels.add("Готова. Видалити модель з телефону");
            acts.add(() -> new AlertDialog.Builder(this).setTitle("Видалити " + m.name + "?")
                    .setMessage("Файл " + m.gb + " ГБ буде видалено. Потім його можна завантажити знову.")
                    .setPositiveButton("Видалити", (d, w) -> {
                        Gemma.delete(this, m);
                        say("Модель видалено");
                        gemmaDialog();
                    })
                    .setNegativeButton("Скасувати", (d, w) -> gemmaDialog()).show());
        } else {
            labels.add("Завантажити " + m.name + " (" + m.gb + " ГБ)");
            acts.add(() -> {
                long ram = Gemma.ramGb(this);
                String warn = Gemma.enoughMemory(this, m) ? "" : "\n\nУВАГА: у телефоні " + ram + " ГБ пам'яті, а моделі потрібно "
                        + m.minRamGb + " ГБ. Вона може не запуститися. Краще Gemma в Ніці на іншому телефоні або Gemini.";
                new AlertDialog.Builder(this).setTitle("Завантажити " + m.name + "?")
                        .setMessage("Файл " + m.gb + " ГБ. Краще через Wi-Fi. Завантаження йде у фоні, видно в сповіщеннях."
                                + "\n\nЯкщо у вас є Ніка з моделлю Gemma, завантажувати не треба: виберіть «Gemma в Ніці»." + warn)
                        .setPositiveButton("Завантажити", (d, w) -> {
                            Gemma.download(this, m);
                            Cfg.put(this, "rec_mode", "gemma");
                            say("Завантаження почалося. Розпізнавання: Gemma в цій програмі.");
                            gemmaDialog();
                        })
                        .setNegativeButton("Скасувати", (d, w) -> gemmaDialog()).show();
            });
        }
        labels.add("Використовувати її для перекладу" + ("gemma".equals(Live.mode(this)) ? " (уже вибрано)" : ""));
        acts.add(() -> {
            Cfg.put(this, "rec_mode", "gemma");
            say("Розпізнавання: Gemma в цій програмі");
            settingsChanged();
        });
        new AlertDialog.Builder(this).setTitle("Модель Gemma в цій програмі")
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton("Назад", (d, w) -> settings())
                .show();
    }

    private String phoneRecName() {
        String v = Cfg.s(this, "phone_rec", "auto");
        if ("auto".equals(v)) return "сам вибирає";
        if ("google".equals(v)) return "Google";
        for (String[] s : Rec.Phone.list(this)) if (s[0].equals(v)) return s[1];
        return v;
    }

    private void phoneRecDialog() {
        List<String[]> l = Rec.Phone.list(this);
        String[] keys = new String[l.size() + 1];
        String[] names = new String[keys.length];
        keys[0] = "auto";
        names[0] = "Сам вибирає (вбудований, потім Google)";
        for (int i = 0; i < l.size(); i++) {
            keys[i + 1] = l.get(i)[0];
            names[i + 1] = l.get(i)[1];
        }
        choose("Розпізнавач на телефоні", names, idx(keys, Cfg.s(this, "phone_rec", "auto")), k -> {
            Cfg.put(this, "phone_rec", keys[k]);
            settingsChanged();
        });
    }

    private void about() {
        info("Про програму", "Ніка Переклад відео, збірка " + BuildConfig.VERSION_CODE + ". Тестова програма: "
                + "живий голосовий переклад відео. Коли все запрацює, це перейде в Ніку Плейстрім.\n\n"
                + "Як користуватись: відкрийте відео (посилання, «Поділитися» з YouTube чи Плейстріму або файл), "
                + "натисніть «Переклад». Оригінал притихне, голос перекладатиме сказане із затримкою кілька секунд.\n\n"
                + "Без інтернету: «Gemma в Ніці» (потрібна Ніка 819+ із завантаженою моделлю Gemma 4) "
                + "або «Gemma в цій програмі» (модель завантажується сюди).\n\n"
                + "Зв'язок з розробником: t.me/Volodymyr0412sh");
    }

    /** Змінили спосіб перекладу — якщо переклад іде, перезапустити його з новими налаштуваннями. */
    private void settingsChanged() {
        live.prepareVoice(null);
        if (live.isOn()) {
            live.stop();
            String why = live.check();
            if (why == null) live.start();
            else say(why);
            if ("nika".equals(Live.mode(this))) bg.execute(() -> {
                String w = Gemma.nikaStatus(this);
                if (w != null) main.post(() -> say(w));
            });
        }
        settings();
    }

    private void voiceDialog() {
        List<TextToSpeech.EngineInfo> list = live.engines();
        List<String> pk = new ArrayList<>();
        List<String> nm = new ArrayList<>();
        pk.add("system");
        nm.add("Типовий голос телефону");
        for (TextToSpeech.EngineInfo e : list) {
            pk.add(e.name);
            nm.add(Live.NIKA_TRANSLATE.equals(e.name) ? e.label + " (перекладає сама)" : e.label);
        }
        String[] names = nm.toArray(new String[0]);
        choose("Голос перекладу", names, pk.indexOf(Live.engine(this)), k -> {
            Cfg.put(this, "tts_engine", pk.get(k));
            say("Голос: " + names[k]);
            settingsChanged();
        });
    }

    private String engineName(String pkg) {
        if ("system".equals(pkg)) return "типовий голос телефону";
        for (TextToSpeech.EngineInfo e : live.engines()) if (e.name.equals(pkg)) return e.label;
        return Live.NIKA_TRANSLATE.equals(pkg) ? "Ніка Translate" : pkg;
    }

    private static int idx(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(v)) return i;
        return -1;
    }

    private static int idxInt(int[] a, int v) {
        for (int i = 0; i < a.length; i++) if (a[i] == v) return i;
        return -1;
    }

    private static String[] pct(int[] a) {
        String[] s = new String[a.length];
        for (int i = 0; i < a.length; i++) s[i] = a[i] + "%";
        return s;
    }

    private void info(String t, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextIsSelectable(true);
        int p = dp(16);
        tv.setPadding(p, p, p, p);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this).setTitle(t).setView(sv)
                .setPositiveButton("Назад", (d, w) -> settings()).show();
    }

    private void journalDialog() {
        new AlertDialog.Builder(this).setTitle("Журнал роботи")
                .setItems(new String[]{"Надіслати журнал розробнику", "Показати журнал", "Очистити журнал",
                        "Вести журнал: " + (Journal.isOn(this) ? "так" : "ні")}, (d, w) -> {
                    if (w == 0) {
                        EditText e = new EditText(this);
                        e.setHint("Коротко опишіть, що не так");
                        e.setContentDescription("Що сталося");
                        new AlertDialog.Builder(this).setTitle("Що сталося?").setView(e)
                                .setPositiveButton("Надіслати", (d2, w2) -> {
                                    String note = e.getText().toString();
                                    say("Надсилаю…");
                                    bg.execute(() -> {
                                        String err = LogSend.send(this, note);
                                        main.post(() -> say(err == null ? "Журнал надіслано розробнику" : "Не вдалося: " + err));
                                    });
                                })
                                .setNegativeButton("Скасувати", null).show();
                    } else if (w == 1) {
                        String j = Journal.read(this);
                        info("Журнал", j.isEmpty() ? "Журнал порожній" : j.substring(Math.max(0, j.length() - 6000)));
                    } else if (w == 2) {
                        Journal.clear(this);
                        say("Журнал очищено");
                    } else {
                        Cfg.put(this, "journal", !Journal.isOn(this));
                        say(Journal.isOn(this) ? "Журнал увімкнено" : "Журнал вимкнено");
                    }
                })
                .setNegativeButton("Назад", (d, w) -> settings())
                .show();
    }
}
