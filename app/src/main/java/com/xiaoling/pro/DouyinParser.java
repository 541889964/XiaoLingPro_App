
package com.xiaoling.pro;

import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

public class DouyinParser {
    public static String parse(String shareText) throws Exception {
        String link = extractUrl(shareText);
        if (link == null) throw new Exception("未找到有效链接");

        String api = "https://api.vvhan.com/api/douyin?url=" + URLEncoder.encode(link, "UTF-8");
        URL url = new URL(api);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);

        BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();

        JSONObject json = new JSONObject(sb.toString());
        if (json.optBoolean("success")) {
            return json.getJSONObject("info").getString("url");
        }
        throw new Exception("解析失败: " + json.optString("message"));
    }

    private static String extractUrl(String text) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
        java.util.regex.Matcher m = p.matcher(text);
        if (m.find()) return m.group();
        return null;
    }
}
