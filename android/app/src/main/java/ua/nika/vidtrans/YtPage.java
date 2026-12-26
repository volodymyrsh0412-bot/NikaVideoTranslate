package ua.nika.vidtrans;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Відео з віковим обмеженням: справжня сторінка YouTube з акаунтом самої людини. YouTube сам перевіряє вхід і вік,
 * програма нічого не обходить, а лише керує відео на сторінці і (для перекладу) бере копію його звуку.
 * Усе, крім Pcm, — у головному потоці.
 */
final class YtPage {
    /** Стан відео на сторінці. */
    static final class State {
        boolean has, playing, ended, ad, started;
        double time, duration;
        String status = "", why = "", title = "", audio = "";
    }

    interface Cb {
        void state(State s);

        /** Сторінка перестала працювати (замало пам'яті тощо). */
        void gone(String why);
    }

    /** Звук відео: моно, 16 біт. Не в головному потоці. */
    interface Pcm {
        void pcm(short[] mono, int rate);
    }

    private static final Pattern ID = Pattern.compile(
            "(?:youtu\\.be/|[?&]v=|/shorts/|/live/|/embed/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])");

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Cb cb;
    private volatile Pcm pcm;
    private WebView web;
    private String js = "";
    private boolean tap = false, playing = false;
    private String kind = "all";
    private float level = 1f;
    private String lastErr = "";

    /** Код відео з посилання або "". */
    static String id(String url) {
        if (url == null || !(url.contains("youtube.com") || url.contains("youtu.be"))) return "";
        Matcher m = ID.matcher(url);
        return m.find() ? m.group(1) : "";
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    YtPage(Context c, Cb cb) {
        app = c.getApplicationContext();
        this.cb = cb;
        try (InputStream in = app.getAssets().open("ytpage.js")) {
            js = NpDownloader.read(in);
        } catch (Exception e) {
            Journal.add(app, "сторінка YouTube: немає ytpage.js " + e);
        }
        web = new WebView(c);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        String ua = s.getUserAgentString();
        if (ua != null) s.setUserAgentString(ua.replace("; wv", "").replaceAll("Version/\\d+(\\.\\d+)* ", ""));
        web.addJavascriptInterface(new Bridge(), "NikaPcm");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.isForMainFrame() ? false : !ours(r.getUrl());
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                inject();
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                Journal.add(app, "сторінка YouTube: процес зупинено, збій " + d.didCrash());
                close();
                YtPage.this.cb.gone("render");
                return true;
            }
        });
    }

    /** Лишаємось на сторінках YouTube і входу Google; інші сайти й програми не відкриваємо. */
    private static boolean ours(Uri u) {
        String h = u == null ? null : u.getHost();
        if (h == null || !"https".equals(u.getScheme())) return false;
        return h.equals("youtube.com") || h.endsWith(".youtube.com") || h.matches("accounts\\.google\\.(com|[a-z]{2}|com?\\.[a-z]{2})")
                || h.equals("consent.google.com");
    }

    WebView view() {
        return web;
    }

    void open(String id, long startMs) {
        if (web == null) return;
        long sec = startMs / 1000;
        Journal.add(app, "сторінка YouTube: відкриваю " + id);
        web.loadUrl("https://m.youtube.com/watch?v=" + id + (sec > 0 ? "&t=" + sec + "s" : ""));
        main.removeCallbacks(poll);
        main.postDelayed(poll, 1000);
    }

    boolean isPlaying() {
        return playing;
    }

    void play() {
        run("N.play()");
    }

    void pause() {
        run("N.pause()");
    }

    void seekBy(long ms) {
        run("N.seek(" + (ms / 1000) + ")");
    }

    /** Почати чи припинити передавати звук відео. */
    void tap(boolean on, Pcm to) {
        pcm = on ? to : null;
        tap = on;
        run("N.tap(" + on + ")");
    }

    /** kind: "voice" — притишити смугу голосу, "all" — увесь звук; level 0..1. */
    void duck(String kind, float level) {
        this.kind = "voice".equals(kind) ? "voice" : "all";
        this.level = Math.max(0f, Math.min(1f, level));
        run(duckJs());
    }

    private String duckJs() {
        return "N.duck('" + kind + "'," + level + ")";
    }

    void close() {
        main.removeCallbacks(poll);
        pcm = null;
        playing = false;
        WebView w = web;
        web = null;
        if (w == null) return;
        if (w.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) w.getParent()).removeView(w);
        w.destroy();
    }

    private void inject() {
        if (web == null) return;
        web.evaluateJavascript(js, null);
        run(duckJs());
        run("N.tap(" + tap + ")");
    }

    private void run(String code) {
        if (web != null) web.evaluateJavascript("(function(){var N=window.__nika;if(N){" + code + "}})()", null);
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            final WebView w = web;
            if (w == null) return;
            w.evaluateJavascript("window.__nika?window.__nika.st():'x'", r -> {
                if (web == null) return;
                try {
                    String s = String.valueOf(new JSONTokener(String.valueOf(r)).nextValue());
                    if ("x".equals(s) || "null".equals(s)) inject();
                    else read(new JSONObject(s));
                } catch (Exception ignored) { }
            });
            main.postDelayed(this, 700);
        }
    };

    private void read(JSONObject o) {
        State s = new State();
        s.has = o.optBoolean("has");
        s.playing = o.optBoolean("play");
        s.ended = o.optBoolean("end");
        s.ad = o.optBoolean("ad");
        s.started = o.optBoolean("started");
        s.time = o.optDouble("t", 0);
        s.duration = o.optDouble("d", 0);
        s.status = o.optString("status");
        s.why = o.optString("why");
        s.title = o.optString("title").replaceAll(" - YouTube$", "");
        s.audio = o.optString("audio");
        playing = s.playing;
        String e = s.status + (s.why.isEmpty() ? "" : ": " + s.why) + (o.optString("err").isEmpty() ? "" : ", звук: " + o.optString("err"))
                + (s.audio.isEmpty() ? "" : ", звук " + s.audio);
        if (!e.equals(lastErr)) {
            lastErr = e;
            Journal.add(app, "сторінка YouTube: " + (e.isEmpty() ? "без стану" : e));
        }
        cb.state(s);
    }

    /** Сторінка може лише передати звук; нічого іншого цей міст не вміє. */
    private final class Bridge {
        @JavascriptInterface
        public void pcm(String b64, int rate) {
            Pcm p = pcm;
            if (p == null || b64 == null || b64.length() > 100000 || rate < 8000 || rate > 192000) return;
            try {
                byte[] b = Base64.decode(b64, Base64.DEFAULT);
                short[] a = new short[b.length / 2];
                ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(a);
                p.pcm(a, rate);
            } catch (IllegalArgumentException ignored) { }
        }
    }
}
