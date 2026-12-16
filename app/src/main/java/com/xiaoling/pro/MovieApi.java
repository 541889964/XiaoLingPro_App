package com.xiaoling.pro;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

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