package com.xiaoling.pro;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 美女视频那几个「随机一个」接口的解析。
 *
 * 这些接口（av.npcq.cn / api.yujn.cn / api.52vmy.cn）本身不是视频流，是 302 跳转：
 *   GET http://api.yujn.cn/api/rewu.php  → 302 → https://txmov2.a.kwimgs.com/....mp4
 *
 * 以前是把这个接口地址直接丢给 ExoPlayer，两个坑：
 *   1) 接口是 http，跳转目标是 https，ExoPlayer 的 HttpDataSource 默认禁止跨协议重定向，
 *      于是每个接口都「刷新不出来」；
 *   2) 就算跟过去了，播放器每次 seek / 重试都会重新请求接口，被换成另一条视频。
 *
 * 所以这里自己跟跳转，把真实 mp4 定下来再交给播放器。
 */
public final class BeautyApi {

    private BeautyApi() {
    }

    private static final int MAX_HOP = 6;

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    /** 接口或直链 → 真正的 mp4 地址；拿不到就抛异常，让上层换接口 */
    public static String resolve(String url) throws IOException {
        String cur = url;
        for (int hop = 0; hop < MAX_HOP; hop++) {
            Request req = new Request.Builder()
                    .url(cur)
                    .header("User-Agent", Src.UA)
                    .header("Accept", "*/*")
                    .header("Referer", hostOf(cur) + "/")
                    .get()
                    .build();
            Response resp = CLIENT.newCall(req).execute();
            int code = resp.code();
            String loc = resp.header("Location");
            String type = resp.header("Content-Type", "");
            resp.close();

            if (code >= 300 && code < 400 && loc != null && !loc.isEmpty()) {
                cur = absolutize(cur, loc);
                continue;
            }
            if (code == 200) {
                String t = type == null ? "" : type.toLowerCase();
                if (t.contains("video") || t.contains("octet-stream") || t.contains("mp4")) {
                    return cur;
                }
                // 少数接口回 200 + JSON：{"data":{"url":"..."}} 之类
                throw new IOException("这个接口回的是 " + (t.isEmpty() ? "网页" : t) + "，不是视频");
            }
            throw new IOException("接口返回 HTTP " + code);
        }
        throw new IOException("跳转次数太多");
    }

    private static String absolutize(String base, String loc) {
        if (loc.startsWith("http://") || loc.startsWith("https://")) return loc;
        if (loc.startsWith("//")) return "https:" + loc;
        try {
            java.net.URL b = new java.net.URL(base);
            if (loc.startsWith("/")) {
                return b.getProtocol() + "://" + b.getHost()
                        + (b.getPort() > 0 ? ":" + b.getPort() : "") + loc;
            }
            String path = b.getPath();
            int cut = path.lastIndexOf('/');
            String dir = cut >= 0 ? path.substring(0, cut + 1) : "/";
            return b.getProtocol() + "://" + b.getHost()
                    + (b.getPort() > 0 ? ":" + b.getPort() : "") + dir + loc;
        } catch (Exception e) {
            return loc;
        }
    }

    public static String hostOf(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            return u.getProtocol() + "://" + u.getHost();
        } catch (Exception e) {
            return "";
        }
    }
}
