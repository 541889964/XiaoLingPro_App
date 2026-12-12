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

public class MusicApi {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36";

    /** 搜索：返回 [rid, 歌名, 歌手] */
    public static List<String[]> search(String kw) throws Exception {
        String api = "https://search.kuwo.cn/r.s?all=" + URLEncoder.encode(kw, "UTF-8")
                + "&ft=music&client=kt&mobi=1&vipver=1&pn=0&rn=30&rformat=json&encoding=utf8";
        String body = get(api);

        JSONArray arr = null;
        try {
            arr = new JSONObject(body).optJSONArray("abslist");
        } catch (Exception ignore) {
            // 酷我偶尔返回单引号伪 JSON，退化处理一次
            try {
                arr = new JSONObject(body.replace('\'', '"')).optJSONArray("abslist");
            } catch (Exception ignored) {
            }
        }

        List<String[]> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String rid = o.optString("MUSICRID").replace("MUSIC_", "");
            if (rid.isEmpty()) continue;
            list.add(new String[]{rid, clean(o.optString("NAME")), clean(o.optString("ARTIST"))});
        }
        return list;
    }

    /** 把酷我的转换接口解析成真正的音频直链（跟着 302 走），mp3 拿不到就退 aac */
    public static String resolve(String rid) throws Exception {
        String[] formats = new String[]{"mp3", "aac"};
        Exception last = null;
        for (String fmt : formats) {
            try {
                String got = resolveOne(rid, fmt);
                if (got != null && got.startsWith("http")) return got;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last == null ? new Exception("无播放地址") : last;
    }

    private static String resolveOne(String rid, String fmt) throws Exception {
        String api = "http://antiserver.kuwo.cn/anti.s?type=convert_url&format=" + fmt
                + "&response=url&rid=MUSIC_" + rid;
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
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
        return null;
    }

    public static String getUrl(String rid) {
        return "http://antiserver.kuwo.cn/anti.s?type=convert_url&format=mp3&response=url&rid=MUSIC_" + rid;
    }

    private static String get(String api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", UA);
        return read(c);
    }

    private static String read(HttpURLConnection c) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        return sb.toString();
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("&nbsp;", " ").replace("&amp;", "&").replace("\\u0026", "&").trim();
    }
}