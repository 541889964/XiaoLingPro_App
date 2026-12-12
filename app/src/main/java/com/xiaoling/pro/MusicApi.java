
package com.xiaoling.pro;
import org.json.JSONArray; import org.json.JSONObject;
import java.io.BufferedReader; import java.io.InputStreamReader; import java.net.URL; import java.net.URLEncoder; import java.util.ArrayList; import java.util.List;
public class MusicApi {
    public static List<String[]> search(String kw) throws Exception {
        String url = "https://search.kuwo.cn/r.s?all=" + URLEncoder.encode(kw, "UTF-8") + "&ft=music&client=kt&mobi=1&vipver=1&pn=0&rn=30&rformat=json&encoding=utf8";
        BufferedReader r = new BufferedReader(new InputStreamReader(new URL(url).openConnection().getInputStream()));
        StringBuilder sb = new StringBuilder(); String l; while((l=r.readLine())!=null) sb.append(l);
        JSONArray arr = new JSONObject(sb.toString()).optJSONArray("abslist"); List<String[]> list = new ArrayList<>();
        if(arr != null) for(int i=0;i<arr.length();i++){ JSONObject o = arr.getJSONObject(i); list.add(new String[]{o.optString("MUSICRID").replace("MUSIC_", ""), o.optString("NAME"), o.optString("ARTIST")}); }
        return list;
    }
    public static String getUrl(String rid) { return "http://antiserver.kuwo.cn/anti.s?type=convert_url&format=mp3&response=url&rid=MUSIC_" + rid; }
}
