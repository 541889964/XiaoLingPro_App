package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * App 内的网页壳：软件库点「下载」线路时进这里。
 * 网页里点下载后统一交给小灵自己的下载中心（OkHttp + Cookie/UA + 可停止 + 历史 + 删除），
 * 不跳外部浏览器；网页用 blob:/data: 生成的文件也能接住保存。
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
        ws.setSupportMultipleWindows(false);
        ws.setUserAgentString(ws.getUserAgentString() + " XiaoLingPro/12.26.51");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new BlobBridge(), "XLDownload");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                String s = u == null ? "" : u.trim();
                if ((s.startsWith("http://") || s.startsWith("https://")) && isDirectFileUrl(s)) {
                    String ua = v == null ? null : v.getSettings().getUserAgentString();
                    handleDownload(s, ua, null, null);
                    return true;
                }
                if (s.startsWith("blob:") || s.startsWith("data:")) {
                    String ua = v == null ? null : v.getSettings().getUserAgentString();
                    handleDownload(s, ua, null, null);
                    return true;
                }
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
        // 同时兼容网页用 blob: / data: 临时生成的文件，避免「点了没反应 / 无法直接下载」
        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                handleDownload(url, ua, cd, mime);
            }
        });

        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        if (url != null && !url.isEmpty()) web.loadUrl(url);
    }

    private static boolean isDirectFileUrl(String url) {
        try {
            String path = Uri.parse(url).getPath();
            if (path != null && looksLikeFileName(path)) return true;
            String fn = Uri.parse(url).getQueryParameter("fn");
            return fn != null && looksLikeFileName(fn);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean looksLikeFileName(String s) {
        if (s == null) return false;
        String low = s.toLowerCase(java.util.Locale.ROOT);
        String[] exts = {".apk", ".zip", ".rar", ".7z", ".mp4", ".mkv", ".mp3", ".flac",
                ".m4a", ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".epub"};
        for (String ext : exts) {
            if (low.endsWith(ext)) return true;
        }
        return false;
    }

    private void handleDownload(String url, String ua, String cd, String mime) {
        if (url == null) return;
        String u = url.trim();
        if (u.startsWith("http://") || u.startsWith("https://")) {
            String name = DownloadUtil.guessFileName(u, cd, mime);
            String safeMime = DownloadUtil.mimeForName(name, mime);
            String cookie = CookieManager.getInstance().getCookie(u);
            String referer = web != null ? web.getUrl() : null;
            toast("开始下载：" + name + "，可在下载中心停止/查看");
            DownloadUtil.download(this, u, name, safeMime, referer, cookie, ua,
                    new DownloadUtil.Callback() {
                        @Override
                        public void onDone(String path) {
                            toast("下好了：" + path);
                        }

                        @Override
                        public void onError(String msg) {
                            toast("下载失败：" + msg);
                        }
                    });
        } else if (u.startsWith("data:")) {
            String name = DownloadUtil.guessFileName(null, cd, mime);
            saveDataUrl(u, name, mime);
        } else if (u.startsWith("blob:")) {
            String name = DownloadUtil.withExtension(DownloadUtil.guessFileName(null, cd, mime), mime);
            fetchBlob(u, name, mime);
        } else {
            toast("这个链接无法直接下载");
        }
    }

    private void saveDataUrl(final String dataUrl, final String name, final String mime) {
        int comma = dataUrl.indexOf(',');
        if (comma < 0 || dataUrl.length() > 46 * 1024 * 1024) {
            toast(comma < 0 ? "文件数据无效" : "文件太大，无法直接保存");
            return;
        }
        final String head = dataUrl.substring(5, comma);
        final boolean b64 = head.toLowerCase().contains(";base64");
        final String headMime = head.split(";")[0];
        final String payload = dataUrl.substring(comma + 1);
        toast("正在保存网页文件…");
        new Thread(() -> {
            try {
                byte[] bytes;
                if (b64) bytes = Base64.decode(payload, Base64.DEFAULT);
                else bytes = Uri.decode(payload).getBytes("UTF-8");
                if (bytes == null || bytes.length == 0) throw new Exception("内容为空");
                String m = headMime.isEmpty() ? mime : headMime;
                String fn = DownloadUtil.withExtension(name, m);
                String path = DownloadUtil.saveBytes(getApplicationContext(), bytes, fn,
                        DownloadUtil.mimeForName(fn, m));
                runOnUiThread(() -> toast("已保存：" + path));
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "未知原因" : e.getMessage();
                runOnUiThread(() -> toast("保存失败：" + msg));
            }
        }, "xlp-data-download").start();
    }

    private void fetchBlob(final String blobUrl, final String name, final String mime) {
        if (web == null) return;
        toast("正在读取网页文件，稍后保存…");
        String js = "(function(){try{fetch(" + JSONObject.quote(blobUrl)
                + ").then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
                + ".then(function(b){if(b.size>32*1024*1024){XLDownload.onBlobError('文件太大（超过 32MB），网页内生成的文件暂不支持中转保存');return;}"
                + "var bt=b.type||'';var fr=new FileReader();"
                + "fr.onload=function(){XLDownload.onBlob(fr.result," + JSONObject.quote(name)
                + ",bt||" + JSONObject.quote(mime == null ? "" : mime) + ");};"
                + "fr.onerror=function(){XLDownload.onBlobError('读取失败');};"
                + "fr.readAsDataURL(b);})"
                + ".catch(function(e){XLDownload.onBlobError(String(e&&e.message?e.message:e));});}"
                + "catch(e){XLDownload.onBlobError(String(e));}})();";
        try {
            web.evaluateJavascript(js, null);
        } catch (Exception e) {
            toast("网页文件读取失败");
        }
    }

    public class BlobBridge {
        @JavascriptInterface
        public void onBlob(final String dataUrl, final String name, final String mime) {
            try {
                if (dataUrl == null || !dataUrl.startsWith("data:")) throw new Exception("数据无效");
                if (dataUrl.length() > 46 * 1024 * 1024) throw new Exception("文件太大，网页内生成的文件无法中转保存");
                int comma = dataUrl.indexOf(',');
                if (comma < 0) throw new Exception("数据无效");
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                if (bytes == null || bytes.length == 0) throw new Exception("内容为空");
                final String fn = DownloadUtil.withExtension(name, mime);
                final String path = DownloadUtil.saveBytes(getApplicationContext(), bytes, fn,
                        DownloadUtil.mimeForName(fn, mime));
                runOnUiThread(() -> toast("已保存：" + path));
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "未知原因" : e.getMessage();
                runOnUiThread(() -> toast("保存失败：" + msg));
            }
        }

        @JavascriptInterface
        public void onBlobError(final String msg) {
            runOnUiThread(() -> toast("网页文件读取失败：" + (msg == null ? "未知原因" : msg)));
        }
    }

    private void toast(String s) {
        Toast.makeText(getApplicationContext(), s, Toast.LENGTH_SHORT).show();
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
