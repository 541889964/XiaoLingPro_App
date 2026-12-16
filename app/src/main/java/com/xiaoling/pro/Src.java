package com.xiaoling.pro;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** 影视 / 图片 / 视频这几页共用的网络小工具，全部回主线程。 */
public final class Src {

    public interface Cb {
        void ok(String s);

        void fail(String m);
    }

    public static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build();

    static final Handler UI = new Handler(Looper.getMainLooper());

    private Src() {
    }

    public static void get(final String url, final Cb cb) {
        new Thread(() -> {
            try {
                final String s = getSync(url);
                UI.post(() -> cb.ok(s));
            } catch (final Exception e) {
                UI.post(() -> cb.fail(e.getMessage() == null ? "网络错误" : e.getMessage()));
            }
        }).start();
    }

    public static String getSync(String url) throws IOException {
        return getSync(url, UA);
    }

    public static String getSync(String url, String ua) throws IOException {
        Request r = new Request.Builder().url(url).header("User-Agent", ua).build();
        Response resp = HTTP.newCall(r).execute();
        ResponseBody body = resp.body();
        String s = body == null ? "" : body.string();
        resp.close();
        return s;
    }

    /** 跟着 302 走到最终地址，用来把随机视频接口换成真实的 mp4。 */
    public static String finalUrl(String url) throws IOException {
        return probe(url)[0];
    }

    /** 返回 {最终地址, Content-Type}，不读 body，只看头。 */
    public static String[] probe(String url) throws IOException {
        Request r = new Request.Builder().url(url).header("User-Agent", UA).build();
        Response resp = HTTP.newCall(r).execute();
        String u = resp.request().url().toString();
        String ct = resp.header("Content-Type");
        resp.close();
        return new String[]{u, ct == null ? "" : ct};
    }

    public static int statusBar(Context c) {
        int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? c.getResources().getDimensionPixelSize(id) : (int) (24 * c.getResources().getDisplayMetrics().density);
    }

    /** 白底页统一用：浅色状态栏 + 深色图标。 */
    public static void lightBar(android.app.Activity a) {
        try {
            a.getWindow().setStatusBarColor(0xFFF3F4F6);
            a.getWindow().setNavigationBarColor(0xFFF3F4F6);
            a.getWindow().getDecorView().setSystemUiVisibility(
                    android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        } catch (Exception ignored) {
        }
    }
}
