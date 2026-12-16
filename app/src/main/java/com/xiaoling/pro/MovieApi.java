package com.xiaoling.pro;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 影视这条线的数据层，完全照原版蛋蛋分享库的接口来：
 *
 *  - 首页六个 tab 是豆瓣的 /j/search_subjects（原版 EnumC0412.f839），
 *    type=tv/movie + tag + page_limit=30 + page_start 翻页；
 *  - 点一张海报，拿片名去「线路」里搜（原版 f845 那几条苹果CMS站），
 *    接口 {线路}/api.php/provide/vod/?ac=detail&wd=片名&pg=页码；
 *  - 搜索结果的字段名（vod_name / vod_pic / vod_content / vod_remarks /
 *    vod_play_url / vod_play_from / vod_id）跟原版 MovieSearchFragment 一一对应；
 *  - 选集把 vod_play_url 按 # 拆、每段再按 $ 拆成「集名 / 地址」，原版也是这样。
 *
 * 原版四条线路里非凡、魔都现在常常超时，所以把实测能用的金鹰 / U酷 / 360
 * 排在前面，非凡魔都留在后面，切过去还能试。
 */
public final class MovieApi {

    private MovieApi() {
    }

    public static final String DOUBAN = "https://movie.douban.com/j/search_subjects";
    private static final String DOUBAN_REFERER = "https://movie.douban.com/";
    private static final String DOUBAN_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    public static final class Source {
        public final String name;
        public final String base;

        Source(String name, String base) {
            this.name = name;
            this.base = base;
        }
    }

    /** 原版 EnumC0412.f845：非凡 / 魔都 / 金鹰 / U酷，按可用性重排并补了一条 360 */
    public static final Source[] SOURCES = {
            new Source("金鹰", "https://jyzyapi.com/provide/vod/"),
            new Source("U酷", "https://api.ukuapi88.com/api.php/provide/vod/"),
            new Source("360", "https://www.360zy.com/api.php/provide/vod/"),
            new Source("非凡", "https://api.ffzyapi.com/api.php/provide/vod/"),
            new Source("魔都", "https://www.mdzyapi.com/api.php/provide/vod/")
    };

    /** 原版 MovieActivity 的六个 tab：第一个带 type=tv&tag=国产剧，其余只给 tag */
    public static final String[] TABS = {"国产剧", "电影", "综艺", "动漫", "韩剧", "美剧"};

    public static String doubanUrl(int tab, int start) {
        String tag = TABS[Math.max(0, Math.min(TABS.length - 1, tab))];
        String type = "电影".equals(tag) ? "movie" : "tv";
        return DOUBAN + "?type=" + type
                + "&tag=" + Uri.encode(tag)
                + "&sort=recommend&page_limit=30&page_start=" + start;
    }

    public static String searchUrl(Source s, String keyword, int page) {
        return s.base + "?ac=detail&wd=" + Uri.encode(keyword) + "&pg=" + page;
    }

    // ── 网络 ──

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(16, TimeUnit.SECONDS)
            .build();

    private static String get(String url, String referer, String ua) throws IOException {
        Request.Builder b = new Request.Builder().url(url).header("User-Agent", ua);
        if (referer != null) b.header("Referer", referer);
        Response resp = CLIENT.newCall(b.build()).execute();
        ResponseBody body = resp.body();
        String s = body == null ? "" : body.string();
        resp.close();
        return s;
    }

    public static String ua() {
        return DOUBAN_UA;
    }

    public static String referer() {
        return DOUBAN_REFERER;
    }

    /** 豆瓣一页 30 条 */
    public static List<Poster> douban(int tab, int start) throws Exception {
        String json = get(doubanUrl(tab, start), DOUBAN_REFERER, DOUBAN_UA);
        JSONObject root = new JSONObject(json);
        JSONArray arr = root.optJSONArray("subjects");
        List<Poster> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Poster p = new Poster();
            p.title = o.optString("title");
            p.cover = o.optString("cover");
            p.rate = o.optString("rate");
            p.episodes = o.optString("episodes_info");
            p.coverW = o.optInt("cover_x", 0);
            p.coverH = o.optInt("cover_y", 0);
            if (!p.title.isEmpty()) out.add(p);
        }
        return out;
    }

    public static final class Poster {
        public String title = "";
        public String cover = "";
        public String rate = "";
        public String episodes = "";
        public int coverW;
        public int coverH;
    }

    /** 一条资源站结果，字段跟原版 MovieSearchFragment 取的那几个完全一致 */
    public static final class Vod {
        public String id = "";
        public String name = "";
        public String pic = "";
        public String content = "";
        public String remarks = "";
        public String typeName = "";
        public String playUrl = "";
        public String playFrom = "";
        public String year = "";
        public String area = "";
    }

    /** 搜索：返回 {list, pagecount} */
    public static Object[] search(Source s, String keyword, int page) throws Exception {
        String json = get(searchUrl(s, keyword, page), null, Src.UA);
        JSONObject root = new JSONObject(json);
        JSONArray arr = root.optJSONArray("list");
        List<Vod> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Vod v = new Vod();
                v.id = String.valueOf(o.opt("vod_id"));
                v.name = o.optString("vod_name");
                v.pic = o.optString("vod_pic");
                v.content = o.optString("vod_content");
                v.remarks = o.optString("vod_remarks");
                v.typeName = o.optString("type_name");
                v.playUrl = o.optString("vod_play_url");
                v.playFrom = o.optString("vod_play_from");
                v.year = o.optString("vod_year");
                v.area = o.optString("vod_area");
                if (!v.name.isEmpty()) out.add(v);
            }
        }
        int pages = root.optInt("pagecount", 1);
        return new Object[]{out, pages};
    }

    // ── 播放地址解析 ──

    /** 原版 EnumC0412.f841 那四条解析接口，网页播放页拿不到 m3u8 时兜底 */
    private static final String[] JX = {
            "https://jx.jsonplayer.com/player/?url=",
            "http://api.quanminjiexi.com/?v=",
            "https://jx.playerjy.com/?url=",
            "https://jx.xmflv.com/?url="
    };

    private static final Pattern P_M3U8 = Pattern.compile(
            "https?://[^\"'\\s<>]+\\.m3u8[^\"'\\s<>]*");

    /**
     * 苹果CMS 给的 vod_play_url 十有八九是「网页播放页」而不是媒体流：
     * 金鹰给的是 https://hd.kuktxu.com/play/6dBlmVNa，真地址是它后面加 /index.m3u8；
     * 直接把播放页塞给 VLC / ExoPlayer 必然黑屏。原版也是先解析再播，这里照做。
     *
     * @return 能直接喂给播放器的地址；解析不出来返回 null
     */
    public static String resolvePlay(String playUrl) {
        if (playUrl == null) return null;
        String u = playUrl.trim();
        if (u.isEmpty()) return null;
        String low = u.toLowerCase();
        if (low.contains(".m3u8") || low.contains(".mp4") || low.contains(".flv")) return u;

        // 1) 播放页源码里直接写着 m3u8
        String hit = m3u8OfPage(u);
        if (hit != null) return hit;

        // 2) 绝大多数站就是「播放页 + /index.m3u8」
        String guess = (u.endsWith("/") ? u : u + "/") + "index.m3u8";
        if (looksLikeM3u8(guess)) return guess;

        // 3) 原版那几条解析接口
        for (String jx : JX) {
            try {
                String html = get(jx + Uri.encode(u), null, DOUBAN_UA);
                String m = firstM3u8(html);
                if (m != null) return m;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String m3u8OfPage(String page) {
        try {
            String html = get(page, originOf(page), DOUBAN_UA);
            return firstM3u8(html);
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstM3u8(String html) {
        if (html == null || html.isEmpty()) return null;
        Matcher m = P_M3U8.matcher(html);
        if (m.find()) {
            String u = m.group();
            // 有些站把地址写在 JS 里带转义
            u = u.replace("\\/", "/");
            return u;
        }
        return null;
    }

    /** 用小段请求确认这个地址真是 m3u8，别把 404 页当视频 */
    private static boolean looksLikeM3u8(String url) {
        try {
            Request req = new Request.Builder().url(url)
                    .header("User-Agent", DOUBAN_UA).build();
            Response resp = CLIENT.newCall(req).execute();
            int code = resp.code();
            String type = resp.header("Content-Type", "");
            String head = resp.peekBody(256).string();
            resp.close();
            if (code != 200) return false;
            if (type != null && type.toLowerCase().contains("mpegurl")) return true;
            return head != null && head.startsWith("#EXTM3U");
        } catch (Exception e) {
            return false;
        }
    }

    private static String originOf(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            return u.getProtocol() + "://" + u.getHost() + "/";
        } catch (Exception e) {
            return null;
        }
    }

    /** 原版 AbstractC0495.m2949：把 vod_play_url 拆成 [{name,url}] */
    public static List<String[]> episodes(String playUrl) {
        List<String[]> out = new ArrayList<>();
        if (playUrl == null || playUrl.trim().isEmpty()) return out;
        String[] parts = playUrl.split("#");
        for (int i = 0; i < parts.length; i++) {
            String seg = parts[i];
            if (seg == null || seg.trim().isEmpty()) continue;
            int at = seg.indexOf('$');
            String name;
            String url;
            if (at >= 0) {
                name = seg.substring(0, at);
                url = seg.substring(at + 1);
            } else {
                name = "第" + (i + 1) + "集";
                url = seg;
            }
            name = name.trim();
            url = url.trim();
            if (url.isEmpty()) continue;
            if (name.isEmpty()) name = "第" + (i + 1) + "集";
            out.add(new String[]{name, url});
        }
        return out;
    }
}