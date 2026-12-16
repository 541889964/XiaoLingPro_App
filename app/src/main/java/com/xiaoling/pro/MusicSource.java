package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 音源切换：酷我 / QQ音乐 / 网易云。
 *
 * 酷我的曲库搜索和播放是最稳的，所以另外两家只用来「找歌」——
 * 拿它们的榜单和前几首结果，再回酷我按「歌名 + 歌手」匹配一条能放的 rid。
 * 换源以后曲目、排序确实不一样，点下去也真能出声。
 */
public final class MusicSource {

    public static final String KUWO = "酷我";
    public static final String QQ = "QQ音乐";
    public static final String NETEASE = "网易云";
    public static final String[] ALL = {KUWO, QQ, NETEASE};

    private MusicSource() {
    }

    /** 当前音源，首页和播放页共用一个偏好 */
    public static String pref(android.content.Context c) {
        String s = c.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
                .getString("music_source", KUWO);
        return QQ.equals(s) || NETEASE.equals(s) ? s : KUWO;
    }

    public static void setPref(android.content.Context c, String s) {
        c.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
                .edit().putString("music_source", s).apply();
    }

    /** 按源搜索，返回 [rid, name, artist]（rid 一律是酷我 rid，能直接播） */
    public static List<String[]> search(String source, String kw) {
        if (kw == null || kw.isEmpty()) kw = "热歌榜";
        if (KUWO.equals(source)) {
            try {
                return MusicApi.search(kw);
            } catch (Throwable t) {
                return new ArrayList<>();
            }
        }
        List<String[]> raw = QQ.equals(source) ? qq(kw) : netease(kw);
        return matchKuwo(raw);
    }

    // ==================== 网易云 ====================
    private static List<String[]> netease(String kw) {
        List<String[]> out = new ArrayList<>();
        try {
            String u = "https://music.163.com/api/search/get/web?s="
                    + URLEncoder.encode(kw, "UTF-8") + "&type=1&limit=14&offset=0";
            JSONObject root = new JSONObject(get(u, "https://music.163.com/"));
            JSONObject result = root.optJSONObject("result");
            if (result == null) return out;
            JSONArray songs = result.optJSONArray("songs");
            if (songs == null) return out;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject s = songs.optJSONObject(i);
                if (s == null) continue;
                String name = s.optString("name");
                StringBuilder artist = new StringBuilder();
                JSONArray as = s.optJSONArray("artists");
                if (as != null) {
                    for (int j = 0; j < as.length(); j++) {
                        JSONObject a = as.optJSONObject(j);
                        if (a == null) continue;
                        if (artist.length() > 0) artist.append("/");
                        artist.append(a.optString("name"));
                    }
                }
                if (!name.isEmpty()) out.add(new String[]{"", name, artist.toString()});
            }
        } catch (Throwable ignore) {
        }
        return out;
    }

    // ==================== QQ ====================
    private static List<String[]> qq(String kw) {
        List<String[]> out = new ArrayList<>();
        try {
            // 只留必需参数：ct/qqmusic_ver/remoteplace 那一串会被接口判成空结果（返回 0 首）
            String u = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?new_json=1"
                    + "&p=1&n=14&w=" + URLEncoder.encode(kw, "UTF-8") + "&format=json";
            JSONObject root = new JSONObject(get(u, "https://y.qq.com/"));
            JSONObject data = root.optJSONObject("data");
            JSONObject song = data == null ? null : data.optJSONObject("song");
            JSONArray list = song == null ? null : song.optJSONArray("list");
            if (list == null) return out;
            for (int i = 0; i < list.length(); i++) {
                JSONObject s = list.optJSONObject(i);
                if (s == null) continue;
                String name = s.optString("name");
                StringBuilder artist = new StringBuilder();
                JSONArray as = s.optJSONArray("singer");
                if (as != null) {
                    for (int j = 0; j < as.length(); j++) {
                        JSONObject a = as.optJSONObject(j);
                        if (a == null) continue;
                        if (artist.length() > 0) artist.append("/");
                        artist.append(a.optString("name"));
                    }
                }
                if (!name.isEmpty()) out.add(new String[]{"", name, artist.toString()});
            }
        } catch (Throwable ignore) {
        }
        return out;
    }

    /** 把 [_, 歌名, 歌手] 逐首回酷我匹配 rid，最多 14 首，四路并发 */
    private static List<String[]> matchKuwo(List<String[]> raw) {
        List<String[]> out = new ArrayList<>();
        if (raw.isEmpty()) return out;
        int n = Math.min(raw.size(), 14);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<String[]>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            final String[] s = raw.get(i);
            futures.add(pool.submit(new Callable<String[]>() {
                @Override
                public String[] call() {
                    try {
                        List<String[]> hit = MusicApi.search(s[1] + " " + s[2]);
                        if (hit == null || hit.isEmpty()) {
                            // 带歌手搜不到就退回纯歌名，命中率高很多
                            hit = MusicApi.search(s[1]);
                        }
                        if (hit != null && !hit.isEmpty()) {
                            String[] f = hit.get(0);
                            return new String[]{f[0], s[1], s[2]};
                        }
                    } catch (Throwable ignore) {
                    }
                    return null;
                }
            }));
        }
        pool.shutdown();
        try {
            pool.awaitTermination(12, TimeUnit.SECONDS);
        } catch (Throwable ignore) {
        }
        for (Future<String[]> f : futures) {
            try {
                String[] r = f.get(2, TimeUnit.SECONDS);
                if (r != null && r[0] != null && !r[0].isEmpty()) out.add(r);
            } catch (Throwable ignore) {
            }
        }
        return out;
    }

    private static String get(String u, String referer) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(9000);
        c.setReadTimeout(9000);
        c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
        c.setRequestProperty("Referer", referer);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        } finally {
            c.disconnect();
        }
        return sb.toString();
    }
}
