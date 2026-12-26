package ua.nika.vidtrans;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Версія 6: вхід в акаунт YouTube на сторінці Google. Пароль вводиться тільки на сторінці Google,
 * програма його не бачить. Коли вхід вдався, вікно закривається само.
 */
public class LoginActivity extends Activity {
    private WebView web;
    private boolean done = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(16, 32, 56));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Вхід у YouTube");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setPadding(24, 16, 24, 16);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = new Button(this);
        close.setText("Закрити");
        close.setOnClickListener(v -> finish());
        bar.addView(close);
        root.addView(bar);

        web = new WebView(this);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // Google не пускає у вбудовані вікна з позначкою «wv» — прибираємо її, як у звичайному Chrome.
        String ua = s.getUserAgentString();
        if (ua != null) s.setUserAgentString(ua.replace("; wv", "").replaceAll("Version/\\d+(\\.\\d+)* ", ""));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest r) {
                Uri u = r.getUrl();
                String sc = u == null ? "" : String.valueOf(u.getScheme());
                // Не відкривати інші програми (intent:, market: тощо) — лишаємось на сторінці входу.
                return !("https".equals(sc) || "http".equals(sc));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                check(url);
            }
        });
        Journal.add(this, "акаунт: відкрито вхід");
        web.loadUrl(Acct.START);
    }

    private void check(String url) {
        if (done || url == null) return;
        String host = "";
        try {
            host = String.valueOf(Uri.parse(url).getHost());
        } catch (Exception ignored) { }
        if (!host.endsWith("youtube.com")) return;
        if (!Acct.hasLogin()) return;
        done = true;
        CookieManager.getInstance().flush();
        Cfg.put(this, Acct.PREF_ON, true);
        Journal.add(this, "акаунт: вхід вдався");
        setResult(RESULT_OK);
        finish();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.setVisibility(View.GONE);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
