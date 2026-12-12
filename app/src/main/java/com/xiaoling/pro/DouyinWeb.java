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

import java.util.ArrayList;
import java.util.List;

/**
 * 抖音现在把分享页数据接口全上了签名（a_bogus / ttwid），服务端直抓一律拿不到。
 * 这里让隐藏的 WebView 打开桌面作品页，页面自己用官方签名把数据取回来并渲染播放器，
 * 我们再从渲染结果（<video> / <source>）里读无水印直链、文案、作者、封面。
 * 等于借抖音自己的页面完成解析。
 *
 * 实测要点（2026-12）：
 * - 移动端 iesdouyin 分享页是「打开抖音」应用墙，拿不到播放器；要开桌面 www.douyin.com/video/{id}。
 * - 直链在 <video>.currentSrc / <source>.src 里，可能是 douyinvod、video/tos 或 /aweme/v1/play/。
 * - 文案节点是 [data-e2e="detail-video-info"]，作者节点是 [data-e2e="user-info"] a。
 */
public class DouyinWeb {

    public interface Callback {
        void done(DouyinParser.Result result, String error);
    }

    /** 桌面 UA：避免被按移动端引导到应用墙 */
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private static final long TIMEOUT = 32000L;
    private static final long STEP = 800L;
    private static final long FIRST_POLL = 2600L;
    private static final long SHARE_RETRY_AT = 11000L;

    private static final String JS =
            "(function(){"
            + "try{"
            + "var urls=[];"
            + "function add(u){"
            + "if(!u)return;u=String(u);"
            + "if(u.indexOf('blob:')===0||u.indexOf('data:')===0)return;"
            + "if(!/douyinvod|video\\/tos|aweme\\/v1\\/play|\\.mp4/i.test(u))return;"
            + "if(urls.indexOf(u)<0)urls.push(u);"
            + "}"
            + "var v=document.querySelector('video');"
            + "if(v){add(v.currentSrc||v.src);try{v.muted=true;v.play();}catch(e){}}"
            + "var ss=document.querySelectorAll('source');"
            + "for(var i=0;i<ss.length;i++){add(ss[i].src||ss[i].getAttribute('src'));}"
            + "var descEl=document.querySelector('[data-e2e=\"detail-video-info\"]')||document.querySelector('h1');"
            + "var desc=descEl?descEl.innerText:'';"
            + "var auEl=document.querySelector('[data-e2e=\"user-info\"] a')||document.querySelector('a[class*=\"ALink\"]');"
            + "var author=auEl?auEl.innerText:'';"
            + "var cover=v?(v.poster||''):'';"
            + "if(!cover){var im=document.querySelector('img[src*=\"douyinpic\"]');if(im)cover=im.src;}"
            + "return JSON.stringify({urls:urls,desc:desc,author:author,cover:cover,title:document.title||''});"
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
            if (used > SHARE_RETRY_AT && !reloaded[0]) {
                // 桌面页偶尔弹验证/登录，换移动端分享页再试一次
                reloaded[0] = true;
                wv.loadUrl("https://www.iesdouyin.com/share/video/" + id + "/?from_ssr=1&app=aweme");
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

        // 优先桌面作品页
        wv.loadUrl("https://www.douyin.com/video/" + id);
        ui.postDelayed(tick[0], FIRST_POLL);
    }

    /** evaluateJavascript 回来的是「JSON 字符串的 JSON 字面量」，解两层 */
    private static DouyinParser.Result readResult(String raw) {
        if (raw == null || raw.length() < 4 || "null".equals(raw)) return null;
        try {
            Object first = new JSONTokener(raw).nextValue();
            if (!(first instanceof String)) return null;
            JSONObject o = new JSONObject((String) first);

            JSONArray arr = o.optJSONArray("urls");
            List<String> urls = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String u = arr.optString(i, "");
                    if (u.startsWith("http") && !urls.contains(u)) urls.add(u);
                }
            }
            if (urls.isEmpty()) return null;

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
            // 标题里常见的话题尾巴，去掉更干净
            r.title = r.title.replaceAll("\\s*#\\S+", "").trim();
            if (r.title.isEmpty()) r.title = "抖音视频";

            r.author = author.replaceAll("\\s*·\\s*抖音.*$", "").trim();
            r.cover = o.optString("cover", "");

            // 第一个镜像当原画，其余作备用线路
            r.videos.add(new DouyinParser.Quality("原画 · 无水印", urls.get(0)));
            for (int i = 1; i < urls.size(); i++) {
                r.videos.add(new DouyinParser.Quality("备用线路 " + i, urls.get(i)));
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
