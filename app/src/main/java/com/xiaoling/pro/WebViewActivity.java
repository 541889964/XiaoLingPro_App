package com.xiaoling.pro;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * App 内的网页壳：软件库点「下载」线路时进这里。
 *
 * 和原版一样的路子——先把分享页（蓝奏云那种）在 WebView 里打开，
 * 页面里再点一次下载，这时才真正把 APK 交给系统下载器。
 */
public class WebViewActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";

    private WebView web;
    private ProgressBar bar;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        String url = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_URL);
        String title = getIntent() == null ? "网页" : getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.isEmpty()) title = "网页";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0C0A09);
        root.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), 0);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> {
            if (web != null && web.canGoBack()) web.goBack();
            else finish();
        });
        top.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView t = Icons.label(this, title, 13f, 0xFFF7F0EB);
        Icons.bold(t);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        top.addView(t, tlp);

        ImageView reload = new ImageView(this);
        Icons.set(reload, "loop", 0xCCF7F0EB);
        reload.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(reload);
        reload.setOnClickListener(v -> {
            if (web != null) web.reload();
        });
        top.addView(reload, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        root.addView(top);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFFC9A5));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 2));
        blp.topMargin = Icons.dp(this, 8);
        root.addView(bar, blp);

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setUserAgentString(ws.getUserAgentString() + " XiaoLingPro/12.26.8");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                return false;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                if (bar == null) return;
                bar.setProgress(p);
                bar.setVisibility(p >= 100 ? android.view.View.GONE : android.view.View.VISIBLE);
            }
        });

        // 页面里点下载：走 App 自己的下载中心（OkHttp + 可停止 + 历史持久化 + 删除文件），不丢给外部浏览器
        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
                    Toast.makeText(WebViewActivity.this, "这个链接无法直接下载", Toast.LENGTH_SHORT).show();
                    return;
                }
                String safeMime = mime == null || mime.isEmpty() ? "*/*" : mime;
                String name = android.webkit.URLUtil.guessFileName(url, cd, safeMime);
                if (name == null || name.isEmpty()) name = "xiaoling_download";
                String cookie = CookieManager.getInstance().getCookie(url);
                String referer = web.getUrl();
                Toast.makeText(WebViewActivity.this, "开始下载：" + name + "，可在下载中心停止/查看", Toast.LENGTH_SHORT).show();
                DownloadUtil.download(WebViewActivity.this, url, name, safeMime, referer, cookie, ua,
                        new DownloadUtil.Callback() {
                            @Override
                            public void onDone(String path) {
                                Toast.makeText(WebViewActivity.this, "下好了：" + path, Toast.LENGTH_SHORT).show();
                            }

                            @Override
                            public void onError(String msg) {
                                Toast.makeText(WebViewActivity.this, "下载失败：" + msg, Toast.LENGTH_SHORT).show();
                            }
                        });
            }
        });

        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        if (url != null && !url.isEmpty()) web.loadUrl(url);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        try {
            if (web != null) {
                web.stopLoading();
                web.destroy();
            }
        } catch (Throwable ignore) {
        }
        super.onDestroy();
    }
}
