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

/**
 * 酷我接口封装，链路与 9178.py 完全一致：
 * 搜索 search.kuwo.cn/r.s → 播放地址 nmobi.kuwo.cn/mobi.s（DES 签名，48k AAC）。
 * 只有在 mobi 拿不到时才退 antiserver。
 */
public class MusicApi {

    private static final okhttp3.OkHttpClient HTTP = new okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    public static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";

    /** 搜索：返回 {rid, 歌名, 歌手} */
    public static List<String[]> search(String kw) throws Exception {
        return search(kw, 0);
    }

    /** 分页搜索：pn=页码（每页 30 首），翻页就能一直往下加载 */
    public static List<String[]> search(String kw, int page) throws Exception {
        String api = "https://search.kuwo.cn/r.s?all=" + URLEncoder.encode(kw, "UTF-8")
                + "&ft=music&client=kt&mobi=1&vipver=1&pn=" + Math.max(page, 0)
                + "&rn=30&rformat=json&encoding=utf8";
        String body = get(api);

        JSONArray arr = null;
        try {
            arr = new JSONObject(body).optJSONArray("abslist");
        } catch (Exception ignore) {
            try {
                arr = new JSONObject(body.replace('\'', '"')).optJSONArray("abslist");
            } catch (Exception ignored) {
            }
        }

        List<String[]> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String rid = o.optString("MUSICRID").replace("MUSIC_", "");
            if (rid.isEmpty()) continue;
            list.add(new String[]{rid, clean(o.optString("NAME")), clean(o.optString("ARTIST"))});
        }
        return list;
    }

    public static String resolve(String rid) throws Exception {
        return resolve(rid, 48);
    }

    /**
     * 拿播放直链。br=48 走 aac（就是 9178.py 那套，能播且稳），br=128/320 走 mp3。
     */
    public static String resolve(String rid, int br) throws Exception {
        String fmt = br <= 48 ? "aac" : "mp3";
        String url = mobi(rid, br, fmt);
        if (url != null) return url;

        if (br > 48) {
            url = mobi(rid, 128, "mp3");
            if (url != null) return url;
        }
        url = mobi(rid, 48, "aac");
        if (url != null) return url;

        // 兜底：老接口（部分歌只有它会回直链）
        url = anti(rid, "mp3");
        if (url != null) return url;
        url = anti(rid, "aac");
        if (url != null) return url;

        throw new Exception("这首歌没有可用音源");
    }

    /** nmobi 加密接口：返回可播放直链 */
    private static String mobi(String rid, int br, String fmt) {
        HttpURLConnection c = null;
        try {
            String api = KuwoDes.mobiUrl(rid, br, fmt);
            c = (HttpURLConnection) new URL(api).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            String body = read(c);

            String url = null;
            String bitrate = "0";
            for (String line : body.split("\n")) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim();
                String v = line.substring(i + 1).trim();
                if ("url".equals(k)) url = v;
                else if ("bitrate".equals(k)) bitrate = v;
            }
            if (url != null && url.startsWith("http") && !"0".equals(bitrate)) return url;
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }

    private static String anti(String rid, String fmt) {
        HttpURLConnection c = null;
        try {
            String api = "http://antiserver.kuwo.cn/anti.s?type=convert_url&format=" + fmt
                    + "&response=url&rid=MUSIC_" + rid;
            c = (HttpURLConnection) new URL(api).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                if (loc != null && loc.startsWith("http")) return loc;
            }
            String body = read(c);
            body = body == null ? "" : body.trim();
            if (body.startsWith("http")) return body;
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }


    /** 专辑封面（500px） */
    public static String cover(String rid) {
        HttpURLConnection c = null;
        try {
            String api = "http://artistpicserver.kuwo.cn/pic.web?corp=kuwo&type=rid_pic"
                    + "&pictype=500&size=500&rid=" + rid;
            c = (HttpURLConnection) new URL(api).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            String body = read(c).trim();
            int i = body.indexOf("http");
            if (i >= 0) {
                body = body.substring(i).trim();
                int sp = body.indexOf(' ');
                if (sp > 0) body = body.substring(0, sp);
                return body;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }

    /** 这个接口只认特定 UA，换 UA 就报“音乐查询失败”，所以多试几个 */
    private static final String[] LYRIC_UAS = {
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36",
            "Mozilla/5.0 (Linux; Android 9; MI 8) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
    };

    public static List<String[]> lyrics(String rid) {
        for (int i = 0; i < LYRIC_UAS.length; i++) {
            List<String[]> r = lyricsWith(rid, LYRIC_UAS[i]);
            if (r != null && !r.isEmpty()) return r;
            try {
                Thread.sleep(250);
            } catch (Exception ignored) {
            }
        }
        return new ArrayList<>();
    }

    /** 歌词：返回 {毫秒, 文本} 列表 */
    private static List<String[]> lyricsWith(String rid, String ua) {
        List<String[]> out = new ArrayList<>();
        // 极重要：这一路请求不能带 Accept 头，多带一个 Accept 服务器就回「音乐查询失败」。
        // OkHttp 默认会自己处理 gzip，且不会塞 Accept，正好合适。
        String[] hosts = {
                "http://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + rid + "&httpsStatus=1",
                "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + rid,
        };
        for (String api : hosts) {
            try {
                okhttp3.Request req = new okhttp3.Request.Builder()
                        .url(api)
                        .header("User-Agent", ua)
                        .header("Referer", "http://m.kuwo.cn/")
                        .build();
                try (okhttp3.Response resp = HTTP.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) continue;
                    String body = resp.body().string();
                    JSONObject root = new JSONObject(body);
                    JSONObject data = root.optJSONObject("data");
                    if (data == null) continue;
                    JSONArray arr = data.optJSONArray("lrclist");
                    if (arr == null) continue;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String t = o.optString("time", "0");
                        String line = o.optString("lineLyric", "");
                        if (line == null || line.trim().isEmpty()) continue;
                        long ms = (long) (Double.parseDouble(t.isEmpty() ? "0" : t) * 1000);
                        out.add(new String[]{String.valueOf(ms), clean(line)});
                    }
                    if (!out.isEmpty()) return out;
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }


    private static String get(String api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", UA);
        String s = read(c);
        c.disconnect();
        return s;
    }

    private static String read(HttpURLConnection c) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        String line;
        while ((line = r.readLine()) != null) sb.append(line).append('\n');
        r.close();
        return sb.toString();
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("&nbsp;", " ").replace("&amp;", "&").replace("\\u0026", "&").trim();
    }
}