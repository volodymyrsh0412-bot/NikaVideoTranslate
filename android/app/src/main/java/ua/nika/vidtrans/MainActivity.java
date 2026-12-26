package ua.nika.vidtrans;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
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
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.PlayerView;

import com.google.mlkit.nl.languageid.LanguageIdentification;

import org.schabi.newpipe.extractor.stream.StreamInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ніка Переклад відео (тест). Збірка 4: вгорі ярлики (Відкрити, Файл, Переклад, Налаштування), посередині відео,
 * внизу керування і повзунок гучності оригіналу. Налаштування — групи, що розгортаються.
 * Збірка 5: пробний період 10 днів, далі переклад — з ключем розробника (див. Activation).
 */
public class MainActivity extends Activity implements Live.Ui {
    private static final int REQ_FILE = 11;
    private static final int REQ_MIC = 12;
    private static final int REQ_MODEL = 13;
    private static final int REQ_LOGIN = 14;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private ExoPlayer player;
    private PlayerView pv;
    private android.widget.FrameLayout stage;
    /** Версія 6: відео, яке грає на сторінці YouTube з акаунтом (null — грає наш програвач). */
    private YtPage page;
    private String wantPage = "";       // посилання, яке відкрити після входу
    private Live live;
    private Button btnTr, btnPlay;
    private TextView status, heard, volLabel;
    private SeekBar vol;
    private String title = "";
    private int loadToken = 0;
    private StreamInfo info;            // відкритий ролик (для звукових доріжок)
    private String track = "";          // вибрана доріжка ("" — оригінал)
    private String lastLink = "";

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
        live.duck(false);
        Journal.add(this, "запуск, збірка " + BuildConfig.VERSION_CODE + ", Android " + Build.VERSION.RELEASE
                + ", пам'ять " + Gemma.ramGb(this) + " ГБ");
        Updater.autoCheck(this, this::say);
        startTrial();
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
        main.removeCallbacks(keyPoll);
        main.post(keyPoll);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(keyPoll);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        net.shutdownNow();
        closePage();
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

        // Ярлики вгорі.
        LinearLayout top = row(root);
        btn(top, "Відкрити", v -> openDialog());
        btn(top, "Файл", v -> pickFile());
        btnTr = btn(top, "Переклад: вимкнено", v -> toggleTranslate());
        btnTr.setTypeface(Typeface.DEFAULT_BOLD);
        btn(top, "Налаштування", v -> settings());

        status = new TextView(this);
        status.setPadding(0, dp(4), 0, dp(4));
        status.setText("Відкрийте відео: «Відкрити» (посилання) або «Поділитися» з YouTube чи Плейстріму.");
        root.addView(status);

        pv = new PlayerView(this);
        pv.setContentDescription("Відео");
        stage = new android.widget.FrameLayout(this);
        stage.addView(pv, new android.widget.FrameLayout.LayoutParams(-1, -1));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout ctl = row(root);
        btn(ctl, "Назад 10 секунд", v -> seekBy(-10000));
        btnPlay = btn(ctl, "Грати", v -> togglePlay());
        btn(ctl, "Вперед 10 секунд", v -> seekBy(10000));

        // Повзунок гучності оригіналу: 0–100, крок 1.
        volLabel = new TextView(this);
        volLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(volLabel);
        vol = new SeekBar(this);
        vol.setMax(100);
        vol.setKeyProgressIncrement(1);
        vol.setContentDescription("Гучність оригіналу під час перекладу");
        vol.setProgress(Cfg.i(this, "orig_vol", 20));
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                Cfg.put(MainActivity.this, "orig_vol", p);
                showVol();
                live.duck(false);
            }

            @Override public void onStartTrackingTouch(SeekBar s) { }

            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        // Ніка гортає повзунок по 1%, а не по 5%.
        vol.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                    vol.setProgress(Math.min(100, vol.getProgress() + 1));
                    host.announceForAccessibility(vol.getProgress() + "%");
                    return true;
                }
                if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
                    vol.setProgress(Math.max(0, vol.getProgress() - 1));
                    host.announceForAccessibility(vol.getProgress() + "%");
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
        root.addView(vol, new LinearLayout.LayoutParams(-1, dp(48)));
        showVol();

        heard = new TextView(this);
        heard.setPadding(0, dp(4), 0, 0);
        heard.setMaxLines(4);
        root.addView(heard);

        setContentView(root);
    }

    private void showVol() {
        int p = Cfg.i(this, "orig_vol", 20);
        String what = "voice".equals(Cfg.s(this, "duck_what", "voice")) ? "голос" : "весь звук";
        volLabel.setText("Гучність оригіналу під час перекладу: " + p + "% (притишується " + what + ")");
        if (Build.VERSION.SDK_INT >= 30) vol.setStateDescription(p + "%");
        if (vol.getProgress() != p) vol.setProgress(p);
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

    private void openDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, p, p, 0);
        EditText e = new EditText(this);
        e.setHint("Посилання на відео (YouTube, Плейстрім)");
        e.setContentDescription("Посилання на відео");
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setImeOptions(EditorInfo.IME_ACTION_GO);
        e.setText(lastLink);
        box.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Відкрити відео").setView(box)
                .setPositiveButton("Відкрити", (x, w) -> openLink(e.getText().toString()))
                .setNeutralButton("Вставити з буфера і відкрити", (x, w) -> pasteAndOpen())
                .setNegativeButton("Назад", null)
                .create();
        e.setOnEditorActionListener((v, a, ev) -> {
            d.dismiss();
            openLink(e.getText().toString());
            return true;
        });
        d.show();
    }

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
            String u = Yt.urlIn(i.getStringExtra(Intent.EXTRA_TEXT));
            if (!u.isEmpty()) openLink(u);
            else say("У тому, чим поділились, немає посилання.");
            return;
        }
        if (Intent.ACTION_VIEW.equals(a) && i.getData() != null) {
            Uri d = i.getData();
            String sc = d.getScheme();
            if ("http".equals(sc) || "https".equals(sc)) openLink(d.toString());
            else openFile(d);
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
        openLink(u);
    }

    private void openLink(String text) {
        String u = Yt.urlIn(text);
        if (u.isEmpty()) {
            say("Впишіть або вставте посилання на відео.");
            return;
        }
        lastLink = u;
        wantPage = "";
        final int my = ++loadToken;
        closePage();
        live.reset();
        info = null;
        track = "";
        Live.detected = "";
        Live.detectedFrom = "";
        say("Відкриваю відео…");
        bg.execute(() -> {
            try {
                Yt.init(this);
                StreamInfo s = Yt.stream(u);
                MediaSource src = Media.build(s, "");
                List<Yt.Track> tracks = Yt.tracks(s);
                Journal.add(this, "відкрито: " + s.getName() + " — " + Media.lastChoice + ", доріжок " + tracks.size());
                main.post(() -> {
                    if (my != loadToken) return;
                    info = s;
                    title = s.getName();
                    player.setMediaSource(src);
                    player.prepare();
                    player.play();
                    say("Грає: " + title);
                    detectLang(s);
                    offerDub(tracks);
                });
            } catch (Throwable e) {
                Journal.add(this, "не відкрилось " + u + ": " + e);
                main.post(() -> {
                    if (my != loadToken) return;
                    if (Yt.needLogin(e) && !YtPage.id(u).isEmpty()) needAccount(u, Yt.why(e));
                    else say(Yt.why(e));
                });
            }
        });
    }

    /** Мова відео: з даних YouTube, а якщо їх немає — за назвою. */
    private void detectLang(StreamInfo s) {
        String ol = Yt.originalLang(s);
        if (!ol.isEmpty()) {
            Live.detected = ol;
            Live.detectedFrom = "з даних YouTube";
            Journal.add(this, "мова відео: " + ol + " (з даних YouTube)");
            return;
        }
        detectByName(s.getName());
    }

    private void detectByName(String name) {
        if (name == null || name.isEmpty()) return;
        LanguageIdentification.getClient().identifyLanguage(name)
                .addOnSuccessListener(code -> {
                    if (code != null && !"und".equals(code)) {
                        Live.detected = code;
                        Live.detectedFrom = "за назвою відео";
                        Journal.add(this, "мова відео: " + code + " (за назвою)");
                    }
                });
    }

    /** Є доріжка мовою перекладу (дубляж YouTube) — запропонувати її замість перекладу. */
    private void offerDub(List<Yt.Track> tracks) {
        String want = Live.target(this);
        for (Yt.Track t : tracks) {
            if (!t.original && want.equals(t.lang)) {
                new AlertDialog.Builder(this).setTitle("Є доріжка: " + t.label())
                        .setMessage("У цьому відео є звукова доріжка мовою " + Langs.name(t.lang)
                                + ". Увімкнути її? Тоді переклад не потрібен, і музика лишається.")
                        .setPositiveButton("Увімкнути доріжку", (d, w) -> setTrack(t))
                        .setNegativeButton("Ні, перекладати", null).show();
                return;
            }
        }
    }

    private void setTrack(Yt.Track t) {
        if (info == null) return;
        final StreamInfo s = info;
        final long pos = player.getCurrentPosition();
        final String id = t.original ? "" : t.id;
        bg.execute(() -> {
            try {
                MediaSource src = Media.build(s, id);
                main.post(() -> {
                    track = id;
                    player.setMediaSource(src, pos);
                    player.prepare();
                    player.play();
                    if (!t.original && live.isOn()) live.stop();
                    say("Доріжка: " + t.label() + (t.original ? "" : ". Переклад вимкнено, він не потрібен."));
                    Journal.add(this, "доріжка: " + t.label() + " " + Media.lastChoice);
                });
            } catch (Throwable e) {
                main.post(() -> say("Доріжку не вдалося увімкнути: " + Yt.why(e)));
            }
        });
    }

    private void trackDialog() {
        if (info == null) {
            info("Звукова доріжка", "Спершу відкрийте відео з YouTube.");
            return;
        }
        List<Yt.Track> tracks = Yt.tracks(info);
        if (tracks.size() <= 1) {
            info("Звукова доріжка", "У цього відео одна звукова доріжка.");
            return;
        }
        String[] names = new String[tracks.size()];
        int cur = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = tracks.get(i).label();
            String id = tracks.get(i).original ? "" : tracks.get(i).id;
            if (id.equals(track)) cur = i;
        }
        choose("Звукова доріжка", names, cur, k -> {
            setTrack(tracks.get(k));
            refreshSettings();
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
        wantPage = "";
        closePage();
        live.reset();
        info = null;
        track = "";
        Live.detected = "";
        Live.detectedFrom = "";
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
        if (req == REQ_LOGIN) {
            refreshSettings();
            String u = wantPage;
            wantPage = "";
            if (res != RESULT_OK) {
                say("Вхід скасовано");
                return;
            }
            say("Ви ввійшли в YouTube.");
            if (!u.isEmpty()) {
                if (setDlg != null) setDlg.dismiss();
                openPage(u);
            }
            return;
        }
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_FILE) openFile(data.getData());
        if (req == REQ_MODEL) importModel(data.getData());
    }

    // ------------------------------------------------------------------ відео після входу в YouTube

    /** Відео не віддали без входу: є вхід — відкрити сторінку YouTube, немає — запропонувати ввійти. */
    private void needAccount(String u, String why) {
        if (isFinishing() || isDestroyed()) return;
        if (Acct.on(this)) {
            openPage(u);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Потрібен вхід у YouTube")
                .setMessage(why + "\n\n" + LOGIN_ABOUT)
                .setPositiveButton("Увійти в YouTube", (d, w) -> login(u))
                .setNegativeButton("Назад", null).show();
    }

    private static final String LOGIN_ABOUT = "Увійдіть у свій акаунт, і відео відкриється на сторінці YouTube в цій програмі. "
            + "Для відео 18+ в акаунті має бути вік від 18 років. Пароль ви вводите на сторінці Google, програма його не бачить. "
            + "Google може обмежити акаунт за вхід у сторонній програмі, тому краще взяти не основний акаунт.";

    private void login(String thenOpen) {
        wantPage = thenOpen;
        startActivityForResult(new Intent(this, LoginActivity.class), REQ_LOGIN);
    }

    private List<Item> acctItems() {
        List<Item> l = new ArrayList<>();
        if (Acct.on(this)) {
            l.add(new Item("Вийти з акаунта YouTube", () -> new AlertDialog.Builder(this).setTitle("Вийти з акаунта YouTube?")
                    .setPositiveButton("Вийти", (d, w) -> {
                        if (page != null) closePage();
                        Acct.logout(this);
                        say("Ви вийшли з акаунта");
                        refreshSettings();
                    }).setNegativeButton("Скасувати", null).show()));
        } else {
            l.add(new Item("Увійти в YouTube", () -> new AlertDialog.Builder(this).setTitle("Вхід у YouTube")
                    .setMessage(LOGIN_ABOUT).setPositiveButton("Увійти в YouTube", (d, w) -> login(""))
                    .setNegativeButton("Назад", null).show()));
        }
        l.add(new Item("Для чого цей вхід", () -> info("Для чого вхід у YouTube",
                "Лише для відео, які YouTube не показує без входу, наприклад 18+. Інші відео працюють без акаунта.\n\n" + LOGIN_ABOUT)));
        return l;
    }

    private void openPage(String u) {
        final String id = YtPage.id(u);
        if (id.isEmpty()) {
            say("Не вдалося впізнати посилання на відео YouTube.");
            return;
        }
        ++loadToken;
        closePage();
        live.reset();
        player.stop();
        player.clearMediaItems();
        say("Відкриваю на сторінці YouTube…");
        final long began = System.currentTimeMillis();
        final boolean[] told = {false, false, false, false};     // грає, підказка, кінець, реклама
        final YtPage[] me = {null};
        try {
            me[0] = new YtPage(this, new YtPage.Cb() {
                @Override
                public void state(YtPage.State s) {
                    if (page != me[0] || page == null) return;
                    btnPlay.setText(s.playing ? "Пауза" : "Грати");
                    stage.setKeepScreenOn(s.playing);
                    if (s.ad && !told[3]) say("Спершу йде реклама YouTube");
                    told[3] = s.ad;
                    if (s.started && !s.ad && !told[0]) {
                        told[0] = true;
                        title = s.title;
                        say("Грає: " + title);
                        detectByName(title);
                    }
                    if (!s.started && !told[1] && System.currentTimeMillis() - began > 9000) {
                        told[1] = true;
                        if ("LOGIN_REQUIRED".equals(s.status)) {
                            say("YouTube не пускає до цього відео" + (s.why.isEmpty() ? "." : ": " + s.why)
                                    + ". Перевірте вік в акаунті або ввійдіть ще раз: Налаштування, Акаунт YouTube.");
                        } else if ("UNPLAYABLE".equals(s.status) || "ERROR".equals(s.status)) {
                            say("YouTube не дає цього відео" + (s.why.isEmpty() ? "." : ": " + s.why));
                        } else {
                            say("Відео ще не почалося. Посередині екрана сторінка YouTube: якщо вона просить згоди на перегляд, "
                                    + "натисніть кнопку згоди, потім «Грати».");
                        }
                    }
                    if (s.ended && !s.ad && !told[2]) {
                        live.seg.flushNow();
                        say("Відео закінчилось");
                    }
                    told[2] = s.ended && !s.ad;
                }

                @Override
                public void gone(String why) {
                    if (page != me[0]) return;
                    closePage();
                    say("Сторінка YouTube закрилася, можливо, замало пам'яті. Відкрийте відео ще раз.");
                }
            });
        } catch (Throwable e) {
            Journal.add(this, "сторінка YouTube не створилася: " + e);
            say("На цьому телефоні сторінка YouTube не відкривається. Оновіть Android System WebView.");
            return;
        }
        page = me[0];
        pv.setVisibility(View.GONE);
        stage.addView(page.view(), new android.widget.FrameLayout.LayoutParams(-1, -1));
        live.setPage(page);
        page.open(id, 0);
    }

    private void closePage() {
        YtPage p = page;
        if (p == null) return;
        page = null;
        live.setPage(null);
        p.close();
        stage.setKeepScreenOn(false);
        pv.setVisibility(View.VISIBLE);
        btnPlay.setText("Грати");
    }

    private void togglePlay() {
        if (page != null) {
            if (page.isPlaying()) {
                page.pause();
                live.seg.flushNow();
            } else {
                page.play();
            }
            return;
        }
        if (player.getMediaItemCount() == 0) {
            say("Спершу відкрийте відео.");
            return;
        }
        if (player.isPlaying()) player.pause();
        else player.play();
    }

    private void seekBy(long ms) {
        if (page != null) {
            page.seekBy(ms);
            live.reset();
            say(ms < 0 ? "Назад 10 секунд" : "Вперед 10 секунд");
            return;
        }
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
        if (!allowed()) return;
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
            else say("Без дозволу розпізнавання на телефоні не працює. Можна вибрати Gemma або Gemini в налаштуваннях.");
        }
    }

    // ------------------------------------------------------------------ пробний період і ключ

    private final ExecutorService net = Executors.newSingleThreadExecutor();
    /** Бот не відповів як слід (не через людину): цього разу переклад працює без перевірки. */
    private boolean pass = false;
    private boolean asking = false;

    /** Поки програма відкрита і запит чекає на розробника — питати бота раз на хвилину. */
    private final Runnable keyPoll = new Runnable() {
        @Override
        public void run() {
            if (!Activation.pending(MainActivity.this)) return;
            net.execute(() -> {
                String r = Activation.poll(MainActivity.this);
                main.post(() -> keyAnswer(r, false));
            });
            main.postDelayed(this, 60000);
        }
    };

    private void keyAnswer(String r, boolean asked) {
        if (isFinishing() || isDestroyed()) return;
        if ("ok".equals(r)) info("Ключ прийшов", "Дякуємо! Переклад працює: " + Activation.status(this) + ".");
        else if ("no".equals(r)) info("Запит ключа", "Розробник не підтвердив запит. Якщо є питання, напишіть йому: t.me/Volodymyr0412sh");
        else if (r.startsWith("err:")) info("Запит ключа", r.substring(4));
        else if (asked) say("Ключа ще немає. Коли розробник підтвердить, ключ прийде сам.");
    }

    /** Під час запуску: почати пробний період або нагадати, що він закінчується. */
    private void startTrial() {
        if (Activation.hasKey(this) || Activation.trialKnown(this)) {
            remind();
            return;
        }
        askTrial(false);
    }

    private void remind() {
        int n = Activation.daysLeft(this);
        if (n < 1 || n > 3) return;
        String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date());
        if (day.equals(Cfg.s(this, "remind_day", ""))) return;
        Cfg.put(this, "remind_day", day);
        String left = n == 1 ? "Сьогодні останній день" : "Ще " + n + " дні";
        main.postDelayed(() -> say(left + (Activation.hasKey(this) ? " дії ключа. " : " пробного періоду. ")
                + "Ключ можна попросити: Налаштування, Активація."), 2500);
    }

    /** Попросити пробний період у бота; turnOn — після цього одразу ввімкнути переклад. */
    private void askTrial(boolean turnOn) {
        if (asking) {
            if (turnOn) say("Перевіряю пробний період, зачекайте кілька секунд і натисніть ще раз.");
            return;
        }
        asking = true;
        if (turnOn) say("Вмикаю пробний період…");
        net.execute(() -> {
            String r = Activation.trial(this);
            main.post(() -> {
                asking = false;
                if (isFinishing() || isDestroyed()) return;
                if ("srv".equals(r)) pass = true;
                if (!turnOn) {
                    if ("ok".equals(r)) remind();
                    return;
                }
                if ("ok".equals(r) || pass) toggleTranslate();
                else if ("ended".equals(r)) needKey();
                else say("Щоб почати безкоштовні 10 днів, увімкніть інтернет і натисніть «Переклад» ще раз.");
            });
        });
    }

    private boolean allowed() {
        if (Activation.active(this) || pass) return true;
        if (Activation.trialKnown(this)) needKey();
        else askTrial(true);
        return false;
    }

    private void needKey() {
        new AlertDialog.Builder(this).setTitle("Потрібен ключ")
                .setMessage("10 пробних днів минули. Відео відкриваються і грають, як раніше, а для перекладу потрібен ключ.\n\n"
                        + "Підтримайте розробку донатом і натисніть «Попросити ключ». Коли розробник підтвердить, ключ "
                        + "прийде в програму сам."
                        + (Activation.pending(this) ? "\n\nВаш запит уже надіслано, чекаємо на відповідь розробника." : ""))
                .setPositiveButton("Попросити ключ", (d, w) -> askKey())
                .setNeutralButton("Підтримати донатом", (d, w) -> payInfo())
                .setNegativeButton("Пізніше", null).show();
    }

    private List<Item> keyItems() {
        List<Item> l = new ArrayList<>();
        l.add(new Item("Стан: " + Activation.status(this), () -> {
            if (Activation.active(this) || Activation.trialKnown(this)) say("Стан: " + Activation.status(this));
            else {
                net.execute(() -> {
                    String r = Activation.trial(this);
                    main.post(() -> {
                        say("net".equals(r) ? "Немає зв'язку. Увімкніть інтернет." : "Стан: " + Activation.status(this));
                        refreshSettings();
                    });
                });
            }
        }));
        l.add(new Item("Попросити ключ через інтернет", this::askKey));
        l.add(new Item("Підтримати донатом", this::payInfo));
        l.add(new Item("Ввести ключ", this::enterKey));
        l.add(new Item("Код пристрою: " + Activation.code(this) + ". Скопіювати", () -> copy(Activation.code(this), "Код скопійовано")));
        if (Activation.pending(this)) l.add(new Item("Перевірити, чи прийшов ключ", () -> net.execute(() -> {
            String r = Activation.poll(this);
            main.post(() -> keyAnswer(r, true));
        })));
        return l;
    }

    private void copy(String text, String done) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("nika", text));
        say(done);
    }

    private void payInfo() {
        new AlertDialog.Builder(this).setTitle("Підтримати донатом")
                .setMessage("Якщо вам подобається ця програма, допоможіть, будь ласка, донатом для подальшого розвитку "
                        + "проєкту.\n\nКартка для донату: 5355 2800 3680 8622, Володимир Шубинець.\n\n"
                        + "Після цього натисніть «Попросити ключ» і вкажіть своє ім'я, щоб розробник знав, від кого запит.")
                .setPositiveButton("Попросити ключ", (d, w) -> askKey())
                .setNeutralButton("Скопіювати номер картки", (d, w) -> copy("5355280036808622", "Номер картки скопійовано"))
                .setNegativeButton("Назад", (d, w) -> refreshSettings()).show();
    }

    private void enterKey() {
        askText("Ввести ключ", "Ключ активації", "", true, v -> {
            if (v.isEmpty()) return;
            String err = Activation.enter(this, v);
            info("Ключ", err == null ? "Ключ прийнято. " + Activation.status(this) + ". Дякуємо!" : err);
        });
    }

    private void askKey() {
        if (Activation.pending(this)) {
            say("Запит уже надіслано. Перевіряю відповідь…");
            net.execute(() -> {
                String r = Activation.poll(this);
                main.post(() -> keyAnswer(r, true));
            });
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, p, p, 0);
        EditText name = field(box, "Ваше ім'я", Cfg.s(this, "ask_name", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText phone = field(box, "Номер телефону, необов'язково", Cfg.s(this, "ask_phone", ""), InputType.TYPE_CLASS_PHONE);
        new AlertDialog.Builder(this).setTitle("Попросити ключ").setView(box)
                .setPositiveButton("Далі: строк", (d, w) -> {
                    String n = name.getText().toString().trim(), ph = phone.getText().toString().trim();
                    Cfg.put(this, "ask_name", n);
                    Cfg.put(this, "ask_phone", ph);
                    if (n.isEmpty() && ph.isEmpty()) {
                        info("Попросити ключ", "Вкажіть ім'я, щоб розробник знав, від кого запит.");
                        return;
                    }
                    new AlertDialog.Builder(this).setTitle("На який строк потрібен ключ?")
                            .setItems(Activation.TERM_NAMES, (d2, k) -> sendAsk(n, ph, Activation.TERM_IDS[k]))
                            .setNegativeButton("Скасувати", null).show();
                })
                .setNegativeButton("Скасувати", null).show();
    }

    private EditText field(LinearLayout box, String label, String value, int type) {
        TextView t = new TextView(this);
        t.setText(label);
        EditText e = new EditText(this);
        e.setId(View.generateViewId());
        t.setLabelFor(e.getId());
        e.setHint(label);
        e.setInputType(type);
        e.setText(value);
        box.addView(t);
        box.addView(e);
        return e;
    }

    private void sendAsk(String n, String ph, String term) {
        say("Надсилаю запит…");
        net.execute(() -> {
            String err = Activation.ask(this, n, ph, term);
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                info("Запит ключа", err == null
                        ? "Запит надіслано розробнику. Коли він підтвердить, ключ прийде в програму сам, щойно вона буде відкрита і буде інтернет."
                        : "Не вдалося надіслати: " + err);
                main.removeCallbacks(keyPoll);
                main.postDelayed(keyPoll, 60000);
            });
        });
    }

    // ------------------------------------------------------------------ налаштування: групи, що розгортаються

    private interface Pick {
        void on(int which);
    }

    private Dialog setDlg;
    private LinearLayout setBox;
    private final Set<String> opened = new HashSet<>();
    private String focusKey = null;

    private void settings() {
        if (setDlg == null) {
            setDlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
            ScrollView sv = new ScrollView(this);
            setBox = new LinearLayout(this);
            setBox.setOrientation(LinearLayout.VERTICAL);
            int p = dp(12);
            setBox.setPadding(p, p, p, p);
            sv.addView(setBox);
            setDlg.setContentView(sv);
            setDlg.setOnDismissListener(x -> showVol());
        }
        refreshSettings();
        setDlg.show();
    }

    private static final class Item {
        final String label;
        final Runnable act;

        Item(String label, Runnable act) {
            this.label = label;
            this.act = act;
        }
    }

    /** Перемалювати налаштування (після будь-якої зміни), фокус лишається на тому ж пункті. */
    private void refreshSettings() {
        if (setBox == null) return;
        setBox.removeAllViews();
        TextView t = new TextView(this);
        t.setText("Налаштування");
        t.setTextSize(22);
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        setBox.addView(t);
        group("lang", "Мови", langItems());
        group("rec", "Розпізнавання", recItems());
        group("voice", "Голос перекладу", voiceItems());
        group("sound", "Звук оригіналу", soundItems());
        group("acct", "Акаунт YouTube: " + (Acct.on(this) ? "ви ввійшли" : "входу немає"), acctItems());
        group("key", "Активація: " + Activation.status(this), keyItems());
        group("more", "Журнал і оновлення", moreItems());
        Button close = new Button(this);
        close.setText("Закрити налаштування");
        close.setAllCaps(false);
        close.setOnClickListener(v -> setDlg.dismiss());
        setBox.addView(close);
        if (focusKey != null) {
            final String k = focusKey;
            main.postDelayed(() -> {
                View v = setBox.findViewWithTag(k);
                if (v != null) {
                    v.requestFocus();
                    v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                }
            }, 150);
        }
    }

    private void group(String key, String name, List<Item> items) {
        boolean open = opened.contains(key);
        Button h = new Button(this);
        h.setAllCaps(false);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setText(name + (open ? ", розгорнуто" : ", згорнуто"));
        h.setTag("g:" + key);
        if (Build.VERSION.SDK_INT >= 30) h.setStateDescription(open ? "розгорнуто" : "згорнуто");
        h.setOnClickListener(v -> {
            if (opened.contains(key)) opened.remove(key);
            else opened.add(key);
            focusKey = "g:" + key;
            refreshSettings();
        });
        setBox.addView(h);
        if (!open) return;
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText(it.label);
            b.setTag("i:" + key + ":" + i);
            final String tag = "i:" + key + ":" + i;
            b.setOnClickListener(v -> {
                focusKey = tag;
                it.act.run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMarginStart(dp(16));
            setBox.addView(b, lp);
        }
    }

    private List<Item> langItems() {
        List<Item> l = new ArrayList<>();
        boolean manual = "manual".equals(Cfg.s(this, "lang_mode", "auto"));
        l.add(new Item("Як визначати мову відео: " + (manual ? "вручну" : "автоматично"), () -> {
            String[] v = {"auto", "manual"};
            choose("Як визначати мову відео", new String[]{"Автоматично", "Вручну"}, manual ? 1 : 0, k -> {
                Cfg.put(this, "lang_mode", v[k]);
                if ("manual".equals(v[k]) && "auto".equals(Cfg.s(this, "src_lang", "en"))) Cfg.put(this, "src_lang", "en");
                settingsChanged();
            });
        }));
        if (manual) l.add(new Item("Мова відео: " + Langs.name(Cfg.s(this, "src_lang", "en")), () ->
                choose("Мова відео", Langs.NAMES, idx(Langs.CODES, Cfg.s(this, "src_lang", "en")), k -> {
                    Cfg.put(this, "src_lang", Langs.CODES[k]);
                    settingsChanged();
                })));
        else if (!Live.detected.isEmpty()) l.add(new Item("Визначено для цього відео: " + Langs.name(Live.detected)
                + " (" + Live.detectedFrom + ")", () -> say(Live.langSay(this))));
        boolean nt = Live.viaNikaTranslate(this);
        l.add(new Item("Мова перекладу: " + (nt ? "задається в Ніка Translate" : Langs.name(Live.target(this))), () -> {
            if (nt) {
                info("Мова перекладу", "Голос перекладу зараз — Ніка Translate. Вона перекладає сама, на ту мову, "
                        + "яку вибрано в самій Ніка Translate. Щоб вибрати мову тут, виберіть інший голос перекладу.");
                return;
            }
            choose("Мова перекладу", Langs.NAMES, idx(Langs.CODES, Live.target(this)), k -> {
                Cfg.put(this, "target_lang", Langs.CODES[k]);
                settingsChanged();
            });
        }));
        return l;
    }

    private List<Item> recItems() {
        List<Item> l = new ArrayList<>();
        l.add(new Item("Спосіб: " + Live.modeName(Live.mode(this)), () -> {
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
        }));
        l.add(new Item("Модель Gemma в цій програмі: " + ownGemmaState(), this::gemmaDialog));
        l.add(new Item("Розпізнавач на телефоні: " + phoneRecName(), this::phoneRecDialog));
        l.add(new Item("Ключ Gemini: " + (Cfg.s(this, "gemini_key", "").isEmpty() ? "не вписано" : "вписано"), () ->
                askText("Ключ Gemini", "Ключ з aistudio.google.com", Cfg.s(this, "gemini_key", ""), true, v -> Cfg.put(this, "gemini_key", v))));
        l.add(new Item("Модель Gemini: " + nz(Cfg.s(this, "gemini_model", ""), "gemini-flash-latest"), () ->
                askText("Модель Gemini", "Порожньо — gemini-flash-latest", Cfg.s(this, "gemini_model", ""), false, v -> Cfg.put(this, "gemini_model", v))));
        l.add(new Item("Ключ OpenAI: " + (Cfg.s(this, "openai_key", "").isEmpty() ? "не вписано" : "вписано"), () ->
                askText("Ключ OpenAI", "Ключ з platform.openai.com", Cfg.s(this, "openai_key", ""), true, v -> Cfg.put(this, "openai_key", v))));
        l.add(new Item("Модель OpenAI: " + nz(Cfg.s(this, "openai_model", ""), "whisper-1"), () ->
                askText("Модель OpenAI", "Порожньо — whisper-1", Cfg.s(this, "openai_model", ""), false, v -> Cfg.put(this, "openai_model", v))));
        int segDef = "phone".equals(Live.mode(this)) ? 8000 : 6000;
        l.add(new Item("Довжина уривка: " + Cfg.i(this, "seg_ms", segDef) / 1000 + " с", () -> {
            String[] n = {"4 секунди (швидше, але частіше рве фрази)", "6 секунд", "8 секунд (повніші фрази, більша затримка)"};
            choose("Довжина уривка", n, idxInt(SEGS, Cfg.i(this, "seg_ms", segDef)), k -> {
                Cfg.put(this, "seg_ms", SEGS[k]);
                settingsChanged();
            });
        }));
        return l;
    }

    private List<Item> voiceItems() {
        List<Item> l = new ArrayList<>();
        l.add(new Item("Голос: " + engineName(Live.engine(this)), this::voiceDialog));
        l.add(new Item("Швидкість голосу: " + Cfg.i(this, "tts_rate", 100) + "%", () ->
                choose("Швидкість голосу", pct(RATES), idxInt(RATES, Cfg.i(this, "tts_rate", 100)), k -> {
                    Cfg.put(this, "tts_rate", RATES[k]);
                    refreshSettings();
                })));
        return l;
    }

    private List<Item> soundItems() {
        List<Item> l = new ArrayList<>();
        l.add(new Item("Гучність оригіналу під час перекладу: " + Cfg.i(this, "orig_vol", 20) + "%. Вписати число", () ->
                askNumber("Гучність оригіналу, від 0 до 100", Cfg.i(this, "orig_vol", 20), v -> {
                    Cfg.put(this, "orig_vol", v);
                    showVol();
                    live.duck(false);
                })));
        boolean voice = "voice".equals(Cfg.s(this, "duck_what", "voice"));
        l.add(new Item("Що притишувати: " + (voice ? "тільки голос, музика лишається" : "весь звук"), () -> {
            String[] v = {"voice", "all"};
            choose("Що притишувати", new String[]{"Тільки голос (музика й фон лишаються)", "Весь звук"}, voice ? 0 : 1, k -> {
                Cfg.put(this, "duck_what", v[k]);
                live.duck(false);
                showVol();
                refreshSettings();
            });
        }));
        boolean always = "always".equals(Cfg.s(this, "duck_mode", "always"));
        l.add(new Item("Коли притишувати: " + (always ? "весь час, поки увімкнено переклад" : "тільки коли звучить переклад"), () -> {
            String[] v = {"always", "speech"};
            choose("Коли притишувати", new String[]{"Весь час, поки увімкнено переклад", "Тільки коли звучить переклад"},
                    always ? 0 : 1, k -> {
                        Cfg.put(this, "duck_mode", v[k]);
                        live.duck(false);
                        refreshSettings();
                    });
        }));
        l.add(new Item("Відео чекає, поки звучить переклад: " + (Cfg.b(this, "wait", false) ? "так" : "ні"), () -> {
            Cfg.put(this, "wait", !Cfg.b(this, "wait", false));
            say(Cfg.b(this, "wait", false) ? "Відео чекатиме, поки звучить переклад" : "Відео не чекає на переклад");
            refreshSettings();
        }));
        l.add(new Item("Звукова доріжка цього відео", this::trackDialog));
        return l;
    }

    private List<Item> moreItems() {
        List<Item> l = new ArrayList<>();
        l.add(new Item("Журнал роботи", this::journalDialog));
        l.add(new Item("Перевірити оновлення", () -> Updater.check(this, true, this::say)));
        l.add(new Item("Про програму", this::about));
        return l;
    }

    private static String nz(String s, String def) {
        return s == null || s.trim().isEmpty() ? def : s.trim();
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
        refreshSettings();
    }

    private void choose(String t, String[] items, int cur, Pick p) {
        new AlertDialog.Builder(this).setTitle(t)
                .setSingleChoiceItems(items, cur, (d, w) -> {
                    d.dismiss();
                    p.on(w);
                })
                .setNegativeButton("Назад", (d, w) -> refreshSettings())
                .setOnCancelListener(d -> refreshSettings())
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
                    refreshSettings();
                })
                .setNegativeButton("Назад", (d, w) -> refreshSettings())
                .show();
    }

    private void askNumber(String t, int cur, java.util.function.IntConsumer done) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(cur));
        e.setContentDescription(t);
        new AlertDialog.Builder(this).setTitle(t).setView(e)
                .setPositiveButton("Зберегти", (d, w) -> {
                    try {
                        done.accept(Math.max(0, Math.min(100, Integer.parseInt(e.getText().toString().trim()))));
                    } catch (NumberFormatException ex) {
                        say("Впишіть число від 0 до 100");
                    }
                    refreshSettings();
                })
                .setNegativeButton("Назад", (d, w) -> refreshSettings())
                .show();
    }

    private static final int[] SEGS = {4000, 6000, 8000};
    private static final int[] RATES = {80, 100, 120, 140, 160};

    private String ownGemmaState() {
        Gemma.Model m = Gemma.selected(this);
        int p = Gemma.downloading(this, m);
        if (p >= 0) return m.name + ", завантажується " + p + "%";
        return modelName(m) + (Gemma.ready(this, m) ? ", готова" : ", не завантажена");
    }

    private String modelName(Gemma.Model m) {
        if (!Gemma.isCustom(m)) return m.name;
        String n = Cfg.s(this, "gemma_custom_name", "");
        return n.isEmpty() ? m.name : m.name + " (" + n + ")";
    }

    /** Модель Gemma в цій програмі: список моделей з пам'яттю, завантажити, свій файл. */
    private void gemmaDialog() {
        Gemma.Model m = Gemma.selected(this);
        int p = Gemma.downloading(this, m);
        boolean ready = Gemma.ready(this, m);
        long ram = Gemma.ramGb(this);
        List<Item> items = new ArrayList<>();
        items.add(new Item("Модель: " + modelName(m) + ". Вибрати іншу", () -> {
            String[] names = new String[Gemma.MODELS.length];
            int cur = 0;
            for (int i = 0; i < names.length; i++) {
                Gemma.Model x = Gemma.MODELS[i];
                if (Gemma.isCustom(x)) {
                    names[i] = modelName(x) + ": будь-який файл .litertlm з телефону" + (Gemma.ready(this, x) ? ", готова" : "");
                } else {
                    String fit = Gemma.enoughMemory(this, x) ? "вашому телефону вистачає" : "вашому телефону може не вистачити";
                    names[i] = x.name + ", " + x.gb + " ГБ, потрібно від " + x.minRamGb + " ГБ пам'яті, " + fit
                            + (Gemma.ready(this, x) ? ", готова" : "");
                }
                if (x.id.equals(m.id)) cur = i;
            }
            new AlertDialog.Builder(this).setTitle("Яку модель (у телефоні " + ram + " ГБ пам'яті)")
                    .setSingleChoiceItems(names, cur, (d, w) -> {
                        d.dismiss();
                        Cfg.put(this, "gemma_model", Gemma.MODELS[w].id);
                        GemmaAudio.release();
                        gemmaDialog();
                    })
                    .setNegativeButton("Назад", (d, w) -> gemmaDialog()).show();
        }));
        if (Gemma.isCustom(m)) {
            items.add(new Item(ready ? "Вибрати інший файл моделі" : "Вибрати файл моделі (.litertlm) з телефону", this::pickModel));
        } else if (p >= 0) {
            items.add(new Item("Завантажується: " + p + "%. Оновити", this::gemmaDialog));
            items.add(new Item("Скасувати завантаження", () -> {
                Gemma.delete(this, m);
                say("Завантаження скасовано");
                gemmaDialog();
            }));
        } else if (!ready) {
            items.add(new Item("Завантажити " + m.name + " (" + m.gb + " ГБ)", () -> {
                String warn = Gemma.enoughMemory(this, m) ? "" : "\n\nУВАГА: у телефоні " + ram + " ГБ пам'яті, а моделі потрібно "
                        + m.minRamGb + " ГБ. Вона може не запуститися.";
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
            }));
        }
        if (ready) {
            items.add(new Item("Видалити модель з телефону", () -> new AlertDialog.Builder(this).setTitle("Видалити " + modelName(m) + "?")
                    .setMessage("Файл моделі буде видалено з цієї програми.")
                    .setPositiveButton("Видалити", (d, w) -> {
                        Gemma.delete(this, m);
                        say("Модель видалено");
                        gemmaDialog();
                    })
                    .setNegativeButton("Скасувати", (d, w) -> gemmaDialog()).show()));
        }
        items.add(new Item("Використовувати її для перекладу" + ("gemma".equals(Live.mode(this)) ? " (уже вибрано)" : ""), () -> {
            Cfg.put(this, "rec_mode", "gemma");
            say("Розпізнавання: Gemma в цій програмі");
            settingsChanged();
        }));
        String[] labels = new String[items.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = items.get(i).label;
        new AlertDialog.Builder(this).setTitle("Модель Gemma в цій програмі")
                .setItems(labels, (d, w) -> items.get(w).act.run())
                .setNegativeButton("Назад", (d, w) -> refreshSettings())
                .setOnCancelListener(d -> refreshSettings())
                .show();
    }

    private void pickModel() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(i, REQ_MODEL);
        } catch (Exception e) {
            say("Не вдалося відкрити вибір файлу.");
        }
    }

    private void importModel(Uri u) {
        say("Копіюю файл моделі в програму…");
        bg.execute(() -> {
            try {
                Gemma.importFile(this, u, p -> {
                    if (p >= 0) main.post(() -> status.setText("Копіюю файл моделі: " + p + "%"));
                });
                Cfg.put(this, "rec_mode", "gemma");
                main.post(() -> {
                    say("Файл моделі готовий: " + Cfg.s(this, "gemma_custom_name", "") + ". Розпізнавання: Gemma в цій програмі.");
                    refreshSettings();
                });
            } catch (Exception e) {
                Journal.add(this, "свій файл моделі: " + e);
                main.post(() -> say("Файл моделі не скопійовано: " + e.getMessage()));
            }
        });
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
                .setPositiveButton("Назад", (d, w) -> refreshSettings()).show();
    }

    private void about() {
        info("Про програму", "Ніка Переклад відео, збірка " + BuildConfig.VERSION_CODE + ". Тестова програма: "
                + "живий голосовий переклад відео.\n\n"
                + "Як користуватись: «Відкрити» (посилання) або «Поділитися» з YouTube чи Плейстріму, потім «Переклад». "
                + "Оригінал притихне (повзунок унизу), голос перекладатиме сказане із затримкою кілька секунд.\n\n"
                + "Без інтернету: «Gemma в Ніці» (Ніка 819+ із завантаженою моделлю Gemma 4) "
                + "або «Gemma в цій програмі» (модель завантажується сюди).\n\n"
                + "Перші 10 днів працює все, далі для перекладу потрібен ключ: Налаштування, «Активація».\n\n"
                + "Відкритий код, ліцензія GNU GPL 3 (через бібліотеку NewPipeExtractor від TeamNewPipe).\n\n"
                + "Зв'язок з розробником: t.me/Volodymyr0412sh");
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
                .setNegativeButton("Назад", (d, w) -> refreshSettings())
                .show();
    }
}
