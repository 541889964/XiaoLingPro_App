package com.xiaoling.pro;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 抖音分享链接 → 无水印直链。
 * 同时保留两个解析源，一个挂了自动换下一个。
 */
public class DouyinParser {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final Pattern LINK = Pattern.compile("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");

    /** 返回 [视频直链, 标题] */
    public static String[] parse(String text) throws Exception {
        Matcher m = LINK.matcher(text);
        if (!m.find()) throw new Exception("没找到链接，粘贴完整的分享文案试试");
        String link = m.group().replaceAll("[,.;，。)]+$", "");

        Exception last = null;
        try {
            String[] r = fromBugpk(link);
            if (r != null && r[0] != null) return r;
        } catch (Exception e) {
            last = e;
        }
        try {
            String[] r = fromVvhan(link);
            if (r != null && r[0] != null) return r;
        } catch (Exception e) {
            last = e;
        }
        throw new Exception("解析失败：" + (last == null ? "接口无返回" : last.getMessage()));
    }

    private static String[] fromBugpk(String link) throws Exception {
        JSONObject j = new JSONObject(get("https://api.bugpk.com/api/douyin?url=" + URLEncoder.encode(link, "UTF-8")));
        if (j.optInt("code") != 200) return null;
        JSONObject d = j.optJSONObject("data");
        if (d == null) return null;
        String url = d.optString("url");
        if (url.isEmpty()) return null;
        return new String[]{url, d.optString("title", "抖音视频")};
    }

    private static String[] fromVvhan(String link) throws Exception {
        JSONObject j = new JSONObject(get("https://api.vvhan.com/api/douyin?url=" + URLEncoder.encode(link, "UTF-8")));
        if (!j.optBoolean("success")) return null;
        JSONObject info = j.optJSONObject("info");
        if (info == null) return null;
        String url = info.optString("url");
        if (url.isEmpty()) return null;
        return new String[]{url, info.optString("title", "抖音视频")};
    }

    private static String get(String api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", UA);
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        return sb.toString();
    }
}