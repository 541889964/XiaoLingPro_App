package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 酷狗音乐公开搜索接口：用于补全 / 校正歌名歌手，也是「音源」里的酷狗选项。
 * 酷狗只负责曲库校验和找标准歌名，实际播放仍回酷我拿可播 rid。
 */
public final class KuGouApi {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build();

    private KuGouApi() {}

    public static class Song {
        public String title = "";
        public String artist = "";
        public String album = "";
        public String hash = "";
        public int duration = 0;
    }

    /** 搜索酷狗曲库，返回前 10 首候选；网络失败返回空列表，不影响主业。 */
    public static List<Song> search(String kw) {
        List<Song> out = new ArrayList<>();
        if (kw == null) return out;
        String key = kw.trim();
        if (key.isEmpty()) return out;
        try {
            String url = "http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword="
                    + URLEncoder.encode(key, "UTF-8") + "&page=1&pagesize=10&showtype=1";
            Request req = new Request.Builder().url(url)
                    .header("User-Agent", UA)
                    .header("Referer", "https://www.kugou.com/")
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return out;
                String body = r.body().string();
                if (!body.startsWith("{")) return out;
                JSONObject root = new JSONObject(body);
                JSONObject data = root.optJSONObject("data");
                JSONArray info = data == null ? null : data.optJSONArray("info");
                if (info == null) return out;
                for (int i = 0; i < info.length(); i++) {
                    JSONObject o = info.optJSONObject(i);
                    if (o == null) continue;
                    Song s = new Song();
                    s.title = clean(o.optString("songname", ""));
                    s.artist = clean(o.optString("singername", ""));
                    s.album = clean(o.optString("album_name", ""));
                    s.hash = o.optString("hash", "");
                    s.duration = o.optInt("duration", 0);
                    if (!s.title.isEmpty()) out.add(s);
                }
            }
        } catch (Exception ignore) {
        }
        return out;
    }

    /** 从酷狗结果里挑最贴合的一首；标题归一化相等才认，优先歌手一致、非 Live/DJ 版本。 */
    public static Song pickBest(List<Song> list, String title, String artist) {
        if (list == null || list.isEmpty() || title == null || title.trim().isEmpty()) return null;
        String wantTitle = SongRecognize.baseTitle(SongRecognize.cleanDisplayTitle(title));
        if (wantTitle.isEmpty()) return null;
        String wantArtist = norm(artist);
        Song best = null;
        double bestScore = 0;
        for (int i = 0; i < Math.min(list.size(), 8); i++) {
            Song s = list.get(i);
            if (s == null || s.title.isEmpty()) continue;
            String st = SongRecognize.baseTitle(s.title);
            if (st.isEmpty() || !st.equals(wantTitle)) continue;
            double sc = 3.0;
            // 完全同名的录音室版本优先
            if (SongRecognize.baseTitle(s.title).equals(SongRecognize.baseTitle(title))) sc += 0.5;
            String rawLower = s.title.toLowerCase(Locale.ROOT);
            if (rawLower.contains("live") || rawLower.contains("现场") || rawLower.contains("dj")
                    || rawLower.contains("remix") || rawLower.contains("伴奏") || rawLower.contains("翻唱")) sc -= 1.2;
            if (s.artist.contains("网友改编")) sc -= 1.5;
            String sa = norm(s.artist);
            if (!wantArtist.isEmpty() && !sa.isEmpty()) {
                if (wantArtist.equals(sa) || sa.contains(wantArtist) || wantArtist.contains(sa)) sc += 4.0;
                else if (shareChar(wantArtist, sa)) sc += 2.0;
                else sc -= 0.4;
            }
            sc -= i * 0.05; // 同分时信酷狗默认排序
            if (sc > bestScore) {
                bestScore = sc;
                best = s;
            }
        }
        return best;
    }

    /**
     * 拿酷狗标准曲库给识曲结果做一次校正：
     * 例如 AHA 给「晴天 (Sunny Day) - Jay Chou」，酷狗能对回「晴天 - 周杰伦」。
     * 返回 true 表示酷狗曲库已核验并写入了标准歌名/歌手。
     */
    public static boolean canonicalize(SongRecognize.Candidate c) {
        if (c == null || c.title == null || c.title.trim().isEmpty()) return false;
        String title = SongRecognize.cleanDisplayTitle(c.title);
        String artist = c.artist == null ? "" : c.artist.trim();
        String base = SongRecognize.baseTitle(title);
        List<String> queries = new ArrayList<>();
        if (!artist.isEmpty()) queries.add((title + " " + artist).trim());
        if (!base.isEmpty() && !artist.isEmpty() && !base.equalsIgnoreCase(title)) queries.add((base + " " + artist).trim());
        if (!base.isEmpty()) queries.add(base);
        Song hit = null;
        for (int i = 0; i < queries.size() && hit == null; i++) {
            hit = pickBest(search(queries.get(i)), title, artist);
        }
        if (hit == null) return false;
        if (!hit.title.isEmpty()) c.title = hit.title;
        if (!hit.artist.isEmpty()) c.artist = hit.artist;
        if (!hit.album.isEmpty() && (c.album == null || c.album.trim().isEmpty())) c.album = hit.album;
        c.kgVerified = true;
        return true;
    }

    public static List<String[]> searchPairs(String kw) {
        List<String[]> out = new ArrayList<>();
        for (Song s : search(kw)) out.add(new String[]{s.hash, s.title, s.artist});
        return out;
    }

    private static String norm(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.ROOT);
        t = t.replaceAll("[\\(（\\[【].*?[\\)）\\]】]", "");
        t = t.replaceAll("[\\s·・、，,。.!！?？'\"“”‘’/\\\\&—-]", "");
        return t.trim();
    }

    private static boolean shareChar(String a, String b) {
        for (int i = 0; i < a.length(); i++) {
            char ch = a.charAt(i);
            if (ch > 0x2E80 && b.indexOf(ch) >= 0) return true;
        }
        return false;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("&nbsp;", " ").replace("&amp;", "&").trim();
    }
}