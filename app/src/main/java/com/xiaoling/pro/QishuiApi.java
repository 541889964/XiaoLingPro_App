package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 汽水音乐（抖音官方音乐库）直连查询。
 * 抖音分享页的 music.mid 如果能对上汽水曲目，会直接返回官方歌名 / 歌手 / 专辑 / 封面；
 * 对不上（例如用户自制原声、翻唱）就返回 null，让上层继续走 Shazam / AHA / 网易云 / 酷狗 / 页面标注。
 * 走 H5 曲目详情接口（device_platform=web，匿名可用），不需要登录 Cookie。
 */
public final class QishuiApi {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .build();

    private QishuiApi() {}

    public static SongRecognize.Candidate lookup(String trackId) {
        if (trackId == null) return null;
        String id = trackId.trim();
        if (id.length() < 8 || id.length() > 22) return null;
        for (int i = 0; i < id.length(); i++) if (!Character.isDigit(id.charAt(i))) return null;
        try {
            String url = "https://api.qishui.com/luna/h5/track_v2?track_id=" + id + "&device_platform=web";
            Request req = new Request.Builder().url(url)
                    .header("User-Agent", UA)
                    .header("Accept", "application/json")
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return null;
                String txt = r.body().string();
                if (!txt.startsWith("{")) return null;
                JSONObject root = new JSONObject(txt);
                // 成功响应里不一定带 status_code；带且非 0 才是失败（如 1000005 资源不存在）
                int sc = root.optInt("status_code", 0);
                if (sc != 0) return null;
                JSONObject t = root.optJSONObject("track");
                if (t == null) return null;
                String title = t.optString("name", "").trim();
                if (title.isEmpty()) return null;
                SongRecognize.Candidate c = new SongRecognize.Candidate();
                c.title = title;
                c.source = "汽水音乐官方曲目";
                c.score = 100;
                c.qsId = id;
                StringBuilder artists = new StringBuilder();
                JSONArray as = t.optJSONArray("artists");
                if (as != null) {
                    for (int i = 0; i < as.length(); i++) {
                        JSONObject a = as.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "").trim();
                        if (name.isEmpty()) continue;
                        if (artists.length() > 0) artists.append(" / ");
                        artists.append(name);
                    }
                }
                c.artist = artists.toString();
                JSONObject album = t.optJSONObject("album");
                if (album != null) {
                    c.album = album.optString("name", "").trim();
                    c.cover = coverUrl(album.optJSONObject("url_cover"));
                }
                if (c.cover.isEmpty()) {
                    JSONObject bg = t.optJSONObject("url_cover");
                    if (bg != null) c.cover = coverUrl(bg);
                }
                return c;
            }
        } catch (Exception ignore) {
            return null;
        }
    }

    private static String coverUrl(JSONObject img) {
        if (img == null) return "";
        try {
            String uri = img.optString("uri", "");
            JSONArray urls = img.optJSONArray("urls");
            String base = (urls != null && urls.length() > 0) ? urls.optString(0, "") : "";
            if (uri.isEmpty() || base.isEmpty()) return base;
            String prefix = img.optString("template_prefix", "");
            if (!prefix.isEmpty()) return base + uri + "~" + prefix + "-crop-center:400:400.jpg";
            return base + uri + "~c5_400x400.jpg";
        } catch (Exception e) {
            return "";
        }
    }
}