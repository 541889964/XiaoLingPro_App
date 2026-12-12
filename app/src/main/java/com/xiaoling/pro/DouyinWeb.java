package com.xiaoling.pro;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * 抖音现在把分享页的数据接口全上了签名（a_bogus / ttwid），服务端直抓一律拿不到。
 * 这里的做法是让隐藏的 WebView 自己打开分享页，页面会用官方签名把数据取回来并渲染出
 * 播放器，我们再从渲染结果里读播放地址、文案、作者、封面。等于借抖音自己的页面完成解析。
 */
public class DouyinWeb {

    public interface Callback {
        void done(DouyinParser.Result result, String error);
    }

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    private static final long TIMEOUT = 26000L;
    private static final long STEP = 900L;

    private static final String JS =
            "(function(){try{"
            + "var vs=document.querySelectorAll('video'),src='',poster='';"
            + "for(var i=0;i<vs.length;i++){var s=vs[i].currentSrc||vs[i].src||'';"
            + "if(s.indexOf('douyinvod')>=0||s.indexOf('/video/tos/')>=0){src=s;poster=vs[i].poster||'';break;}}"
            + "var d=document.querySelector('[data-e2e=\"video-desc\"]');"
            + "var a=document.querySelector('[data-e2e=\"video-author-name\"]')"
            + "||document.querySelector('[data-e2e=\"user-name\"]');"
            + "if(!src&&vs.length){try{vs[0].muted=true;vs[0].play();}catch(e){}}"
            + "var imgs=[],is=document.querySelectorAll('img');"
            + "for(var j=0;j<is.length&&imgs.length<12;j++){var u=is[j].src||'';"
            + "if(u.indexOf('douyinpic')>=0&&is[j].naturalWidth>=360)imgs.push(u);}"
            + "return JSON.stringify({src:src,poster:poster,desc:d?d.innerText:'',"
            + "author:a?a.innerText:'',title:document.title||'',imgs:imgs});"
            + "}catch(e){return JSON.stringify({err:''+e});}})()";

    private DouyinWeb() {
    }

    /** 必须在主线程调用；回调也在主线程 */
    public static void resolve(final Activity act, final String id, final Callback cb) {
        act.runOnUiThread(() -> start(act, id, cb));
    }

    private static void start(final Activity act, final String id, final Callback cb) {
        final Handler ui = new Handler(Looper.getMainLooper());
        final WebView wv = new WebView(act);
        final long begun = System.currentTimeMillis();
        final boolean[] finished = new boolean[]{false};
        final boolean[] reloaded = new boolean[]{false};

        try {
            WebSettings s = wv.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setDatabaseEnabled(true);
            s.setLoadsImagesAutomatically(true);
            s.setMediaPlaybackRequiresUserGesture(false);
            s.setUserAgentString(UA);
            s.setCacheMode(WebSettings.LOAD_DEFAULT);
            s.setBlockNetworkImage(false);
        } catch (Throwable ignored) {
        }

        wv.setBackgroundColor(0x00000000);
        wv.setAlpha(0.02f);
        wv.setWebChromeClient(new WebChromeClient());
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return false;
            }
        });

        final ViewGroup root = act.findViewById(android.R.id.content);
        if (root != null) {
            ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                    Icons.dp(act, 48), Icons.dp(act, 48));
            root.addView(wv, lp);
            // 挪到屏幕外，避免挡住触摸
            wv.setTranslationY(-Icons.dp(act, 4000));
        }

        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (finished[0]) return;
            long used = System.currentTimeMillis() - begun;
            if (used > 11000 && !reloaded[0]) {
                // 分享页偶尔只给「打开抖音」，换电脑版作品页再试一次
                reloaded[0] = true;
                wv.loadUrl("https://www.douyin.com/video/" + id);
            }
            if (used > TIMEOUT) {
                finish(wv, root, finished, cb, null,
                        "解析超时：抖音页面没有返回播放地址，可能触发了验证。请在浏览器里确认这条链接能播放，稍后重试。");
                return;
            }
            wv.evaluateJavascript(JS, value -> {
                if (finished[0]) return;
                DouyinParser.Result r = readResult(value);
                if (r != null) {
                    finish(wv, root, finished, cb, r, null);
                } else {
                    ui.postDelayed(tick[0], STEP);
                }
            });
        };

        wv.loadUrl("https://www.iesdouyin.com/share/video/" + id + "/?from_ssr=1&app=aweme");
        ui.postDelayed(tick[0], 2200);
    }

    /** evaluateJavascript 回来的是「JSON 字符串的 JSON 字面量」，解两层 */
    private static DouyinParser.Result readResult(String raw) {
        if (raw == null || raw.length() < 4 || "null".equals(raw)) return null;
        try {
            Object first = new JSONTokener(raw).nextValue();
            if (!(first instanceof String)) return null;
            JSONObject o = new JSONObject((String) first);
            String src = o.optString("src", "");
            if (src.isEmpty()) return null;

            DouyinParser.Result r = new DouyinParser.Result();
            String desc = o.optString("desc", "").trim();
            String author = o.optString("author", "").trim();
            String title = o.optString("title", "").trim();

            if (!desc.isEmpty()) {
                r.title = desc;
            } else if (!title.isEmpty()) {
                r.title = title.replace(" - 抖音", "").trim();
            } else {
                r.title = "抖音视频";
            }
            // 标题里常见的尾巴，去掉更干净
            r.title = r.title.replaceAll("\\s*#\\S+", "").trim();
            if (r.title.isEmpty()) r.title = "抖音视频";

            r.author = author.replaceAll("\\s*·\\s*抖音.*$", "").trim();
            r.cover = o.optString("poster", "");
            r.videos.add(new DouyinParser.Quality("网页原画 · 无水印", src));

            JSONArray imgs = o.optJSONArray("imgs");
            if (imgs != null && imgs.length() > 0) {
                for (int i = 0; i < imgs.length() && i < 9; i++) {
                    String u = imgs.optString(i, "");
                    if (u.startsWith("http") && !r.images.contains(u)) r.images.add(u);
                }
            }
            return r;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void finish(WebView wv, ViewGroup root, boolean[] flag, Callback cb,
                               DouyinParser.Result r, String error) {
        if (flag[0]) return;
        flag[0] = true;
        try {
            if (root != null) root.removeView((View) wv);
            wv.stopLoading();
            wv.loadUrl("about:blank");
            wv.destroy();
        } catch (Throwable ignored) {
        }
        cb.done(r, error);
    }
}