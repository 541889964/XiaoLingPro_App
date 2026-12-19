package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 酷我音乐官方网页接口封装（www.kuwo.cn）：
 * 首页 Banner / 榜单菜单与完整榜单 / 推荐歌单与标签歌单 / 官方歌单全量歌曲 /
 * 歌手分类与全量歌曲 / MV 分类、列表与播放地址。
 *
 * 官方接口需要首页 cookie + 网页同款 Secret 签名；这里统一做 cookie 复用和串行限速，
 * 遇到 429 自动退避重试，避免把接口打爆。
 */
public final class KuwoApi {

    /** 酷我官方 PC 网页 UA：移动 UA 请求首页会被 302 到 m.kuwo.cn，导致 Set-Cookie 丢失。 */
    private static final String KW_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(16, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    /** 取 cookie 用的客户端：不跟随 302，确保能拿到第一跳响应头里的 Hm_Iuvt_*。 */
    private static final OkHttpClient NO_REDIRECT = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private static final Object LOCK = new Object();
    private static String cookieName = null;
    private static String cookieVal = null;
    private static long cookieAt = 0L;
    private static long lastCallAt = 0L;
    private static final long MIN_GAP_MS = 170L;

    private KuwoApi() {
    }

    // ==================== 数据模型 ====================

    public static class Song {
        public String rid = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public String pic = "";

        public String[] triple() {
            return new String[]{rid, name, artist == null || artist.isEmpty() ? "未知歌手" : artist};
        }
    }

    public static class Playlist {
        public String id = "";
        public String name = "";
        public String img = "";
        public String uname = "";
        public String total = "";
        public String desc = "";
    }

    public static class Artist {
        public String id = "";
        public String name = "";
        public String pic = "";
        public int musicNum = 0;
        public int mvNum = 0;
        public int fans = 0;
    }

    public static class Mv {
        public String id = "";
        public String name = "";
        public String artist = "";
        public String pic = "";
        public int duration = 0;
        public String timeText = "";
        public String playCount = "";
    }

    public static class Rank {
        public String id = "";
        public String sourceid = "";
        public String name = "";
        public String pic = "";
        public String intro = "";
        public String pub = "";
    }

    public static class RankGroup {
        public String name = "";
        public List<Rank> items = new ArrayList<>();
    }

    public static class Tag {
        public String id = "";
        public String name = "";
    }

    public static class TagGroup {
        public String name = "";
        public List<Tag> tags = new ArrayList<>();
    }

    public static class Page<T> {
        public int total = 0;
        public List<T> items = new ArrayList<>();
        public String name = "";
        public String img = "";
        public String uname = "";
    }

    public static class Banner {
        public String title = "";
        public String img = "";
        public String url = "";
        public String pid = "";
    }

    // ==================== 网络底层 ====================

    private static void sleepQuiet(long ms) {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void pace() {
        long now = System.currentTimeMillis();
        long wait = MIN_GAP_MS - (now - lastCallAt);
        if (wait > 0) sleepQuiet(wait);
        lastCallAt = System.currentTimeMillis();
    }

    private static boolean ensureCookie() {
        long now = System.currentTimeMillis();
        if (cookieName != null && cookieVal != null && now - cookieAt < 8 * 60_000L) return true;
        for (int attempt = 0; attempt < 3; attempt++) {
            Response resp = null;
            try {
                pace();
                Request req = new Request.Builder()
                        .url("https://www.kuwo.cn/")
                        .header("User-Agent", KW_UA)
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .build();
                resp = NO_REDIRECT.newCall(req).execute();
                lastCallAt = System.currentTimeMillis();
                for (String sc : resp.headers("Set-Cookie")) {
                    if (sc == null || !sc.startsWith("Hm_Iuvt_")) continue;
                    int semi = sc.indexOf(';');
                    String pair = semi > 0 ? sc.substring(0, semi) : sc;
                    int eq = pair.indexOf('=');
                    if (eq <= 0 || eq >= pair.length() - 1) continue;
                    cookieName = pair.substring(0, eq);
                    cookieVal = pair.substring(eq + 1);
                    cookieAt = System.currentTimeMillis();
                    return true;
                }
                if (resp.isSuccessful()) {
                    // 有些地区/版本首页 200 也会带 Set-Cookie；没带就退避重试
                    sleepQuiet(250L * (attempt + 1));
                } else {
                    sleepQuiet(400L * (attempt + 1));
                }
            } catch (Throwable ignored) {
                sleepQuiet(400L * (attempt + 1));
            } finally {
                if (resp != null) resp.close();
            }
        }
        return false;
    }

    private static void invalidateCookie() {
        cookieName = null;
        cookieVal = null;
        cookieAt = 0L;
    }

    /** 带 cookie + Secret 的官方 JSON 接口。kv 按 key, value 成对传入。 */
    public static JSONObject getJson(String path, String... kv) {
        synchronized (LOCK) {
            for (int attempt = 0; attempt < 4; attempt++) {
                Response resp = null;
                try {
                    if (!ensureCookie() || cookieName == null || cookieVal == null) {
                        sleepQuiet(500);
                        continue;
                    }
                    String secret = kuwoSecret(cookieVal, cookieName);
                    if (secret == null || secret.isEmpty()) {
                        invalidateCookie();
                        continue;
                    }
                    HttpUrl base = HttpUrl.parse("https://www.kuwo.cn" + path);
                    if (base == null) return null;
                    HttpUrl.Builder b = base.newBuilder()
                            .addQueryParameter("httpsStatus", "1")
                            .addQueryParameter("reqId", UUID.randomUUID().toString())
                            .addQueryParameter("plat", "web_www")
                            .addQueryParameter("from", "");
                    if (kv != null) {
                        for (int i = 0; i + 1 < kv.length; i += 2) {
                            if (kv[i] != null) b.addQueryParameter(kv[i], kv[i + 1] == null ? "" : kv[i + 1]);
                        }
                    }
                    pace();
                    Request req = new Request.Builder()
                            .url(b.build())
                            .header("User-Agent", KW_UA)
                            .header("Secret", secret)
                            .header("Cookie", cookieName + "=" + cookieVal)
                            .header("Referer", "https://www.kuwo.cn/")
                            .header("Accept", "application/json, text/plain, */*")
                            .build();
                    resp = HTTP.newCall(req).execute();
                    lastCallAt = System.currentTimeMillis();
                    int status = resp.code();
                    if (status == 429 || status == 503) {
                        sleepQuiet(1200L * (attempt + 1));
                        continue;
                    }
                    if (!resp.isSuccessful()) {
                        sleepQuiet(350);
                        continue;
                    }
                    ResponseBody body = resp.body();
                    String text = body == null ? "" : body.string();
                    if (text.isEmpty()) continue;
                    JSONObject j = new JSONObject(text);
                    int code = j.optInt("code", 0);
                    if (code == 200 || code == 2001) return j;
                    String msg = j.optString("msg", "");
                    if (msg.toLowerCase(Locale.ROOT).contains("illegal")) {
                        invalidateCookie();
                        sleepQuiet(280);
                    } else {
                        sleepQuiet(200);
                    }
                } catch (Throwable ignored) {
                    invalidateCookie();
                    sleepQuiet(300);
                } finally {
                    if (resp != null) resp.close();
                }
            }
            return null;
        }
    }

    /** 不需要 cookie 的普通 GET（旧版榜单接口）。 */
    private static String rawGet(String url) {
        synchronized (LOCK) {
            for (int attempt = 0; attempt < 3; attempt++) {
                Response resp = null;
                try {
                    pace();
                    Request req = new Request.Builder()
                            .url(url)
                            .header("User-Agent", KW_UA)
                            .header("Referer", "https://www.kuwo.cn/")
                            .header("Accept", "application/json, text/plain, */*")
                            .build();
                    resp = HTTP.newCall(req).execute();
                    lastCallAt = System.currentTimeMillis();
                    if (resp.code() == 429 || resp.code() == 503) {
                        sleepQuiet(1100L * (attempt + 1));
                        continue;
                    }
                    if (!resp.isSuccessful()) continue;
                    ResponseBody body = resp.body();
                    return body == null ? "" : body.string();
                } catch (Throwable ignored) {
                    sleepQuiet(300);
                } finally {
                    if (resp != null) resp.close();
                }
            }
        }
        return "";
    }

    // ==================== Secret 签名（与网页 JS 一致） ====================

    private static String kuwoSecret(String t, String e) {
        try {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < e.length(); i++) sb.append((int) e.charAt(i));
            String n = sb.toString();
            int o = n.length() / 5;
            StringBuilder rr = new StringBuilder();
            for (int k = 1; k <= 5; k++) {
                int idx = o * k;
                if (idx < n.length()) rr.append(n.charAt(idx));
            }
            long r = Long.parseLong(rr.toString());
            long c = (long) Math.ceil(e.length() / 2.0);
            long l = 2147483647L;
            if (r < 2) return null;

            long d = Math.round(1_000_000_000d * Math.random()) % 100_000_000L;
            n = n + d;
            while (n.length() > 10) {
                double a = jsParseInt(n.substring(0, 10));
                double b = jsParseInt(n.substring(10));
                n = jsNumStr(a + b);
            }
            long nn = (r * Long.parseLong(n) + c) % l;
            StringBuilder h = new StringBuilder();
            for (int i = 0; i < t.length(); i++) {
                int f = ((int) t.charAt(i)) ^ (int) Math.floor((double) nn / (double) l * 255.0);
                if (f < 16) h.append('0');
                h.append(Integer.toHexString(f));
                nn = (r * nn + c) % l;
            }
            String hx = Long.toHexString(d);
            while (hx.length() < 8) hx = "0" + hx;
            h.append(hx);
            return h.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static double jsParseInt(String s) {
        int i = 0;
        int len = s.length();
        while (i < len && s.charAt(i) <= ' ') i++;
        int start = i;
        if (i < len && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
        int digits = i;
        while (i < len && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        if (i == digits) return Double.NaN;
        String num = s.substring(start, i);
        if (num.length() > 15) return Double.parseDouble(num);
        return Long.parseLong(num);
    }

    private static String jsNumStr(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return String.valueOf(v);
        if (v == 0) return "0";
        String s = Double.toString(v);
        int ei = s.indexOf('E');
        if (ei >= 0) {
            int exp = Integer.parseInt(s.substring(ei + 1));
            if (exp >= -6 && exp < 21) {
                String plain = new java.math.BigDecimal(s).toPlainString();
                if (plain.endsWith(".0")) plain = plain.substring(0, plain.length() - 2);
                return plain;
            }
            String m = s.substring(0, ei);
            if (m.endsWith(".0")) m = m.substring(0, m.length() - 2);
            return m + "e" + (exp >= 0 ? "+" : "") + exp;
        }
        if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
        return s;
    }

    // ==================== 解析工具 ====================

    public static String clean(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'").replace("&#x27;", "'")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ").trim();
    }

    private static int optIntX(JSONObject o, String key, int def) {
        if (o == null) return def;
        try {
            Object v = o.opt(key);
            if (v == null || v == JSONObject.NULL) return def;
            if (v instanceof Number) return ((Number) v).intValue();
            String s = String.valueOf(v).trim();
            if (s.isEmpty()) return def;
            double d = Double.parseDouble(s);
            return (int) d;
        } catch (Throwable t) {
            return def;
        }
    }

    private static int totalOf(JSONObject data) {
        if (data == null) return 0;
        return Math.max(0, optIntX(data, "total", optIntX(data, "num", 0)));
    }

    private static String str(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            if (k == null) continue;
            String v = o.optString(k, "");
            if (v != null && !v.isEmpty() && !"null".equals(v)) return clean(v);
        }
        return "";
    }

    private static Song parseSong(JSONObject m) {
        if (m == null) return null;
        Song s = new Song();
        s.rid = str(m, "rid", "id", "musicrid");
        if (s.rid.startsWith("MUSIC_")) s.rid = s.rid.substring(6);
        s.name = str(m, "name", "songname");
        s.artist = str(m, "artist", "singer", "author");
        s.album = str(m, "album");
        s.pic = str(m, "albumpic", "pic", "pic120");
        if (s.rid.isEmpty() || s.name.isEmpty()) return null;
        if (s.artist.isEmpty()) s.artist = "未知歌手";
        return s;
    }

    private static List<Song> parseSongArray(JSONArray arr, int cap) {
        List<Song> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            if (cap > 0 && out.size() >= cap) break;
            Song s = parseSong(arr.optJSONObject(i));
            if (s != null) out.add(s);
        }
        return out;
    }

    private static Playlist parsePlaylist(JSONObject m) {
        if (m == null) return null;
        Playlist p = new Playlist();
        p.id = str(m, "id", "pid", "playlistid");
        p.name = str(m, "name", "title");
        p.img = str(m, "img", "pic", "img500", "img300");
        p.uname = str(m, "uname", "userName", "username");
        p.total = str(m, "total", "songnum");
        p.desc = str(m, "desc", "info");
        if (p.id.isEmpty() || p.name.isEmpty()) return null;
        return p;
    }

    private static Artist parseArtist(JSONObject a) {
        if (a == null) return null;
        Artist ar = new Artist();
        ar.id = str(a, "id", "artistid");
        ar.name = str(a, "name", "artist");
        ar.pic = str(a, "pic300", "pic", "pic120", "pic70");
        ar.musicNum = optIntX(a, "musicNum", 0);
        ar.mvNum = optIntX(a, "mvNum", 0);
        ar.fans = optIntX(a, "artistFans", 0);
        if (ar.id.isEmpty() || ar.name.isEmpty()) return null;
        return ar;
    }

    private static Mv parseMv(JSONObject m) {
        if (m == null) return null;
        Mv mv = new Mv();
        mv.id = str(m, "id", "mvId");
        mv.name = str(m, "name", "title");
        mv.artist = str(m, "artist", "singer");
        mv.pic = str(m, "pic", "img");
        mv.duration = optIntX(m, "duration", 0);
        mv.timeText = str(m, "songTimeMinutes");
        mv.playCount = str(m, "mvPlayCnt");
        if (mv.id.isEmpty() || mv.name.isEmpty()) return null;
        return mv;
    }

    // ==================== 官方首页 ====================

    public static List<Banner> getBanners() {
        List<Banner> out = new ArrayList<>();
        try {
            JSONObject j = getJson("/api/www/banner/index/bannerList");
            if (j == null) return out;
            JSONArray arr = j.optJSONArray("data");
            if (arr == null) return out;
            for (int i = 0; i < arr.length() && out.size() < 8; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Banner b = new Banner();
                b.title = str(o, "newPicText", "title");
                b.img = str(o, "newPic", "pic");
                b.url = str(o, "url");
                if (b.img.isEmpty()) continue;
                if (b.url.contains(".exe") || b.url.contains("down.kuwo.cn")) continue;
                b.pid = extractPlaylistId(b.url);
                out.add(b);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static String extractPlaylistId(String url) {
        if (url == null) return "";
        String p = "playlist_detail/";
        int i = url.indexOf(p);
        if (i < 0) return "";
        int start = i + p.length();
        int end = start;
        while (end < url.length() && Character.isDigit(url.charAt(end))) end++;
        return end > start ? url.substring(start, end) : "";
    }

    public static List<RankGroup> getBangMenu() {
        List<RankGroup> out = new ArrayList<>();
        try {
            JSONObject j = getJson("/api/www/bang/bang/bangMenu");
            if (j == null) return out;
            JSONArray groups = j.optJSONArray("data");
            if (groups == null) return out;
            for (int i = 0; i < groups.length(); i++) {
                JSONObject g = groups.optJSONObject(i);
                if (g == null) continue;
                RankGroup rg = new RankGroup();
                rg.name = str(g, "name");
                JSONArray arr = g.optJSONArray("list");
                if (arr != null) {
                    for (int k = 0; k < arr.length(); k++) {
                        JSONObject o = arr.optJSONObject(k);
                        if (o == null) continue;
                        Rank r = new Rank();
                        r.sourceid = str(o, "sourceid", "id");
                        r.id = str(o, "id", "sourceid");
                        r.name = str(o, "name");
                        r.pic = str(o, "pic");
                        r.intro = str(o, "intro");
                        r.pub = str(o, "pub");
                        if (!r.name.isEmpty() && !r.sourceid.isEmpty()) rg.items.add(r);
                    }
                }
                if (!rg.items.isEmpty()) out.add(rg);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 官方榜单全量歌曲：优先旧版 kbangserver（一次返回整榜），失败再走新版分页。 */
    public static List<Song> getBangSongs(String sourceid) {
        List<Song> out = new ArrayList<>();
        try {
            String url = "https://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=0&rn=500"
                    + "&type=bang&data=content&id=" + sourceid + "&pcmp4=1&isbang=1";
            String text = rawGet(url);
            if (!text.isEmpty()) {
                JSONObject j = new JSONObject(text);
                JSONArray arr = j.optJSONArray("musiclist");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject m = arr.optJSONObject(i);
                        if (m == null) continue;
                        Song s = new Song();
                        s.rid = str(m, "id", "rid");
                        s.name = str(m, "name");
                        s.artist = str(m, "artist");
                        s.pic = str(m, "pic", "albumpic");
                        if (s.rid.isEmpty() || s.name.isEmpty()) continue;
                        if (s.artist.isEmpty()) s.artist = "未知歌手";
                        out.add(s);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (!out.isEmpty()) return out;

        // 新版接口兜底：每页最多 20
        for (int pn = 1; pn <= 60; pn++) {
            JSONObject j = getJson("/api/www/bang/bang/musicList",
                    "bangId", sourceid, "pn", String.valueOf(pn), "rn", "20");
            if (j == null) break;
            JSONObject data = j.optJSONObject("data");
            if (data == null) break;
            JSONArray arr = data.optJSONArray("musicList");
            if (arr == null) arr = data.optJSONArray("musiclist");
            if (arr == null || arr.length() == 0) break;
            List<Song> page = parseSongArray(arr, 0);
            if (page.isEmpty()) break;
            out.addAll(page);
            int total = totalOf(data);
            if (total > 0 && out.size() >= total) break;
            if (arr.length() < 20) break;
        }
        return out;
    }

    // ==================== 歌单 ====================

    /** 官方歌单详情（一页最多 100 首）。返回 total 用于循环拉全量。 */
    public static Page<Song> getPlaylistInfo(String pid, int pn, int rn) {
        Page<Song> page = new Page<>();
        JSONObject j = getJson("/api/www/playlist/playListInfo",
                "pid", pid, "pn", String.valueOf(pn), "rn", String.valueOf(Math.min(100, Math.max(1, rn))));
        if (j == null) return page;
        JSONObject data = j.optJSONObject("data");
        if (data == null) return page;
        page.total = totalOf(data);
        page.name = str(data, "name");
        page.img = str(data, "img", "img300", "img500");
        page.uname = str(data, "uname", "userName");
        page.items = parseSongArray(data.optJSONArray("musicList"), 0);
        return page;
    }

    public static Page<Playlist> getRcmPlaylists(String order, int pn, int rn) {
        Page<Playlist> page = new Page<>();
        JSONObject j = getJson("/api/www/classify/playlist/getRcmPlayList",
                "pn", String.valueOf(pn), "rn", String.valueOf(rn),
                "order", "hot".equals(order) ? "hot" : "new");
        if (j == null) return page;
        JSONObject data = j.optJSONObject("data");
        if (data == null) return page;
        page.total = totalOf(data);
        page.items = parsePlaylistArray(data.optJSONArray("data"));
        return page;
    }

    public static List<TagGroup> getTagList() {
        List<TagGroup> out = new ArrayList<>();
        try {
            JSONObject j = getJson("/api/www/playlist/getTagList");
            if (j == null) return out;
            JSONArray groups = j.optJSONArray("data");
            if (groups == null) return out;
            for (int i = 0; i < groups.length(); i++) {
                JSONObject g = groups.optJSONObject(i);
                if (g == null) continue;
                TagGroup tg = new TagGroup();
                tg.name = str(g, "name");
                JSONArray arr = g.optJSONArray("data");
                if (arr != null) {
                    for (int k = 0; k < arr.length(); k++) {
                        JSONObject o = arr.optJSONObject(k);
                        if (o == null) continue;
                        Tag t = new Tag();
                        t.id = str(o, "id");
                        t.name = str(o, "name");
                        if (!t.id.isEmpty() && !t.name.isEmpty()) tg.tags.add(t);
                    }
                }
                if (!tg.tags.isEmpty()) out.add(tg);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static Page<Playlist> getTagPlaylists(String tagId, int pn, int rn) {
        Page<Playlist> page = new Page<>();
        JSONObject j = getJson("/api/www/classify/playlist/getTagPlayList",
                "id", tagId, "pn", String.valueOf(pn), "rn", String.valueOf(rn));
        if (j == null) return page;
        JSONObject data = j.optJSONObject("data");
        if (data == null) return page;
        page.total = totalOf(data);
        page.items = parsePlaylistArray(data.optJSONArray("data"));
        return page;
    }

    private static List<Playlist> parsePlaylistArray(JSONArray arr) {
        List<Playlist> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            Playlist p = parsePlaylist(arr.optJSONObject(i));
            if (p != null) out.add(p);
        }
        return out;
    }

    // ==================== 歌手 ====================

    /** category 0=全部，11=华语，13=欧美，12=日韩，16=组合；prefix 可为空或 A-Z / #。 */
    public static Page<Artist> getArtists(String category, String prefix, int pn, int rn) {
        Page<Artist> page = new Page<>();
        List<String> kv = new ArrayList<>();
        kv.add("category");
        kv.add(category == null || category.isEmpty() ? "0" : category);
        kv.add("pn");
        kv.add(String.valueOf(pn));
        kv.add("rn");
        kv.add(String.valueOf(rn));
        if (prefix != null && !prefix.isEmpty()) {
            kv.add("prefix");
            kv.add("#".equals(prefix) ? "%23" : prefix);
        }
        String[] arr = kv.toArray(new String[0]);
        JSONObject j = getJson("/api/www/artist/artistInfo", arr);
        if (j == null) return page;
        JSONObject data = j.optJSONObject("data");
        if (data == null) return page;
        page.total = totalOf(data);
        JSONArray list = data.optJSONArray("artistList");
        if (list == null) list = data.optJSONArray("data");
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                Artist a = parseArtist(list.optJSONObject(i));
                if (a != null) page.items.add(a);
            }
        }
        return page;
    }

    /** 歌手详情（只取基础资料）。 */
    public static Artist getArtistInfo(String artistid) {
        try {
            JSONObject j = getJson("/api/www/artist/artist", "artistid", artistid);
            if (j == null) return null;
            return parseArtist(j.optJSONObject("data"));
        } catch (Throwable t) {
            return null;
        }
    }

    /** 歌手歌曲：官方每页固定最多 20 首，total 是全部歌曲数。 */
    public static Page<Song> getArtistSongs(String artistid, int pn) {
        Page<Song> page = new Page<>();
        JSONObject j = getJson("/api/www/artist/artistMusic",
                "artistid", artistid, "pn", String.valueOf(pn), "rn", "20");
        if (j == null) return page;
        JSONObject data = j.optJSONObject("data");
        if (data == null) return page;
        page.total = totalOf(data);
        page.items = parseSongArray(data.optJSONArray("list"), 0);
        return page;
    }

    // ==================== MV ====================

    public static final String[][] MV_CATEGORIES = new String[][]{
            {"首播", "236682871"},
            {"华语", "236682731"},
            {"日韩", "236742444"},
            {"网络", "236682773"},
            {"欧美", "236682735"},
            {"现场", "236742576"},
            {"热舞", "236682777"},
            {"伤感", "236742508"},
            {"剧情", "236742578"}
    };

    public static Page<Mv> getMvList(String pid, int pn, int rn) {
        Page<Mv> page = new Page<>();
        JSONObject j = getJson("/api/www/music/mvList",
                "pid", pid, "pn", String.valueOf(pn), "rn", String.valueOf(rn));
        if (j == null) return page;
        JSONObject data = j.optJSONObject("data");
        if (data == null) return page;
        page.total = totalOf(data);
        JSONArray arr = data.optJSONArray("mvlist");
        if (arr == null) arr = data.optJSONArray("mvList");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                Mv mv = parseMv(arr.optJSONObject(i));
                if (mv != null) page.items.add(mv);
            }
        }
        return page;
    }

    public static String getMvPlayUrl(String mid) {
        try {
            JSONObject j = getJson("/api/v1/www/music/playUrl", "mid", mid, "type", "mv");
            if (j == null) return "";
            JSONObject data = j.optJSONObject("data");
            return data == null ? "" : data.optString("url", "");
        } catch (Throwable t) {
            return "";
        }
    }

    // ==================== 播放队列 ====================

    public static void play(Context ctx, List<Song> songs, int start, boolean openPlayer) {
        if (ctx == null || songs == null || songs.isEmpty()) return;
        int n = songs.size();
        int from = Math.max(0, Math.min(n - 1, start));
        ArrayList<String> queue = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Song s = songs.get((from + i) % n);
            if (s == null || s.rid == null || s.rid.isEmpty()) continue;
            queue.add(s.rid + "\u0001" + s.name + "\u0001"
                    + (s.artist == null || s.artist.isEmpty() ? "未知歌手" : s.artist));
        }
        if (queue.isEmpty()) return;
        Intent i = new Intent(ctx, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", 0);
        ctx.startService(i);
        if (openPlayer) {
            Intent p = new Intent(ctx, MusicPlayerActivity.class);
            p.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(p);
        }
    }
}