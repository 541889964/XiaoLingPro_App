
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
    public static List<Song> search(String keyword) throws Exception {
        String urlStr = "https://search.kuwo.cn/r.s?all=" + URLEncoder.encode(keyword, "UTF-8") +
                "&ft=music&client=kt&mobi=1&vipver=1&pn=0&rn=30&rformat=json&encoding=utf8";
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();

        JSONObject json = new JSONObject(sb.toString());
        JSONArray arr = json.optJSONArray("abslist");
        List<Song> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String rid = o.optString("MUSICRID").replace("MUSIC_", "");
                list.add(new Song(rid, o.optString("NAME"), o.optString("ARTIST")));
            }
        }
        return list;
    }

    public static String getPlayUrl(String rid) {
        return "http://antiserver.kuwo.cn/anti.s?type=convert_url&format=mp3&response=url&rid=MUSIC_" + rid;
    }
}
