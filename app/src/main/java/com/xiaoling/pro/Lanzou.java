package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 蓝奏云分享页解析：把 /s/xxx 这种聚合分享页翻成原生列表。
 * 页面本身是空壳，文件由 filemoreajax.php 分页吐 JSON，这里把那套参数原样复刻。
 */
public final class Lanzou {

    public static class Item {
        public String id;
        public String name;
        public String size;
        public String time;
        public String icon;      // 文件类型（apk / zip / …），蓝奏自己的分类字段
        public String ico;       // 真实图标路径，形如 2026/12/16/337400671-16.png
        public boolean folder;   // t=1 是子文件夹

        /** 拼出真图标地址；没有图标就返回空，交给上层退回文字块 */
        public String iconUrl() {
            if (ico == null) return "";
            String s = ico.trim();
            if (s.isEmpty()) return "";
            if (s.startsWith("http")) return s;
            if (s.indexOf('.') < 0) return "";
            if (s.startsWith("/")) s = s.substring(1);
            return "https://image.dmpdmp.com/image/ico/" + s;
        }
    }

    /** 一个分享页的固定参数 */
    public static class Share {
        public String host;      // https://wwddf.lanzoux.com
        public String fid;
        public String uid = "";
        public String puid = "";
        public String t = "";
        public String k = "";
        public String title = "";
        public int pages = 1;
        /** 单文件分享页（/iQoa13q7s7da 这类，没有 fid / filemoreajax 列表） */
        public boolean single = false;
        public String fileId = "";
        public String fileName = "";
        public String fileSize = "";
    }

    private static final Pattern P_AJAX = Pattern.compile("filemoreajax\\.php\\?file=(\\d+)");
    private static final Pattern P_FID = Pattern.compile("'fid'\\s*:\\s*'?(\\d+)'?");
    private static final Pattern P_UID = Pattern.compile("'uid'\\s*:\\s*'([^']*)'");
    private static final Pattern P_PUID = Pattern.compile("'puid'\\s*:\\s*'([^']*)'");
    // 蓝奏每张分享页的变量名都是随机生成的（var ib09tx / var _gylvq），写死名字必然抓不到，
    // 抓不到 t/k 服务端就回 {"zt":4,"info":"请刷新，重试"}，列表永远空 —— 只能按值的形态认。
    private static final Pattern P_T = Pattern.compile("var\\s+[A-Za-z0-9_]{4,14}\\s*=\\s*'(\\d{9,11})'");
    private static final Pattern P_K = Pattern.compile("var\\s+_[A-Za-z0-9_]{4,14}\\s*=\\s*'([0-9a-fA-F]{16,64})'");
    private static final Pattern P_PGS = Pattern.compile("pgs\\s*=\\s*(\\d+)");
    private static final Pattern P_TITLE = Pattern.compile("<div class=\"user-title\">([^<]*)<");
    private static final Pattern P_APPNAME = Pattern.compile("class=[\"'][^\"']*\\bappname\\b[^\"']*[\"'][^>]*>([^<]+)<");
    private static final Pattern P_PAGETITLE = Pattern.compile("<title[^>]*>([^<]+)</title>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_FILESIZE = Pattern.compile("\\(\\s*([0-9.]+\\s*[KMG]B?)\\s*\\)");

    /** 蓝奏专用：超时短一点，失败能快点换线路；带 cookie，新版的 tp 跳转要它 */
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .cookieJar(new CookieJar() {
                // 旧实现 loadForRequest 永远返回空、saveFromResponse 什么都不存，
                // 等于每次请求都裸连；新版蓝奏的 tp → 中转页 → ajax 验证需要同一会话的 cookie
                private final Map<String, Cookie> jar = new HashMap<>();

                @Override
                public List<Cookie> loadForRequest(HttpUrl url) {
                    List<Cookie> out = new ArrayList<>();
                    synchronized (jar) {
                        for (Cookie c : jar.values()) {
                            if (c.matches(url)) out.add(c);
                        }
                    }
                    return out;
                }

                @Override
                public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
                    synchronized (jar) {
                        for (Cookie c : cookies) {
                            if (c.expiresAt() > System.currentTimeMillis() || c.expiresAt() < 0) {
                                jar.put(c.domain() + "|" + c.name() + "|" + c.path(), c);
                            }
                        }
                        if (jar.size() > 300) jar.clear();
                    }
                }
            })
            .build();

    private static final Map<String, Object[]> CACHE = new HashMap<>();

    private Lanzou() {
    }

    /** 同一个分享页 3 分钟内再打开直接走缓存，不用重新抓一次页面 */
    public static Share openCached(String url) throws IOException {
        synchronized (CACHE) {
            Object[] hit = CACHE.get(url);
            if (hit != null && System.currentTimeMillis() - (long) hit[1] < 180_000L) {
                return (Share) hit[0];
            }
        }
        Share s = open(url);
        synchronized (CACHE) {
            if (CACHE.size() > 24) CACHE.clear();
            CACHE.put(url, new Object[]{s, System.currentTimeMillis()});
        }
        return s;
    }

    /** 每个 host 共用上面 CLIENT 里的 CookieJar 会话 */
    public static String hostOf(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            return u.getProtocol() + "://" + u.getHost();
        } catch (Exception e) {
            return url;
        }
    }

    /** 打开分享页，抓出后续请求要用的那几项 */
    public static Share open(String url) throws IOException {
        String host = hostOf(url);
        String html = get(url, host + "/");
        Share s = new Share();
        s.host = host;
        s.fid = find(P_AJAX, html);
        if (s.fid == null) s.fid = find(P_FID, html);
        s.uid = nz(find(P_UID, html));
        s.puid = nz(find(P_PUID, html));
        s.t = nz(find(P_T, html));
        s.k = nz(find(P_K, html));
        s.title = nz(find(P_TITLE, html));
        String pgs = find(P_PGS, html);
        if (pgs != null) {
            try {
                s.pages = Math.max(1, Integer.parseInt(pgs));
            } catch (Exception ignored) {
            }
        }
        if (s.fid == null) {
            // 新版蓝奏把「单文件分享」做成了 /iQoa13q7s7da 这种页面：
            // 没有 filemoreajax / fid，只有一个 link.href='/tp/…' 的下载入口。
            // 以前一律抛「没给出文件列表参数」，这些线路就永远打不开。
            String fileId = fileIdOf(url);
            String appName = find(P_APPNAME, html);
            String linkTp = find(P_TP, html);
            boolean looksSingle = (linkTp != null && linkTp.contains("/tp/"))
                    || appName != null || html.contains("appinfoapk");
            if (fileId != null && looksSingle) {
                s.single = true;
                s.fileId = fileId;
                String fn = appName == null ? "" : appName.trim();
                if (fn.isEmpty()) {
                    String pt = find(P_PAGETITLE, html);
                    if (pt != null) {
                        fn = pt.trim();
                        int dash = fn.lastIndexOf(" - ");
                        if (dash > 0) fn = fn.substring(0, dash).trim();
                    }
                }
                s.fileName = fn;
                s.title = fn;
                String sz = find(P_FILESIZE, html);
                s.fileSize = sz == null ? "" : sz.replaceAll("\\s+", " ").trim();
                return s;
            }
            throw new IOException("这个分享页没给出文件列表参数");
        }
        return s;
    }

    /** 从单文件分享链接里取末尾的 fileId（形如 https://wwaxs.lanzoub.com/iQoa13q7s7da） */
    static String fileIdOf(String url) {
        if (url == null) return null;
        try {
            java.net.URL u = new java.net.URL(url.trim());
            String path = u.getPath();
            if (path == null) return null;
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            int cut = path.lastIndexOf('/');
            String seg = cut >= 0 ? path.substring(cut + 1) : path;
            if (seg.length() < 4) return null;
            if ("s".equals(seg) || seg.startsWith("tp")) return null;
            return seg;
        } catch (Exception e) {
            return null;
        }
    }

    /** 取第 pg 页（1 开始） */
    public static List<Item> page(Share s, int pg) throws IOException {
        FormBody body = new FormBody.Builder()
                .add("lx", "2")
                .add("fid", s.fid)
                .add("uid", s.uid)
                .add("puid", s.puid)
                .add("pg", String.valueOf(pg))
                .add("rep", "0")
                .add("t", s.t)
                .add("k", s.k)
                .add("up", "1")
                .add("vip", "0")
                .add("webfoldersign", "")
                .build();
        Request req = new Request.Builder()
                .url(s.host + "/filemoreajax.php?file=" + s.fid)
                .header("User-Agent", Src.UA)
                .header("Referer", s.host + "/")
                .post(body)
                .build();
        String json = exec(req);
        List<Item> out = new ArrayList<>();
        JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (Exception e) {
            throw new IOException("列表接口回了不是 JSON 的东西");
        }
        int zt = o.optInt("zt", 0);
        if (zt != 1) {
            // 不假装「文件夹是空的」：把服务端给的原因原样抛出去
            String info = o.optString("info");
            throw new IOException(info.isEmpty() ? ("文件列表接口返回 zt=" + zt) : info);
        }
        JSONArray arr = o.optJSONArray("text");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.optJSONObject(i);
                if (f == null) continue;
                Item it = new Item();
                it.id = f.optString("id");
                it.name = f.optString("name_all");
                if (it.name.isEmpty()) it.name = f.optString("name");
                it.size = f.optString("size");
                it.time = f.optString("time");
                it.icon = f.optString("icon");
                // p_ico=1 说明蓝奏那边存过这只包的图标，ico 就是它在图床上的路径
                if (f.optInt("p_ico", 0) == 1) it.ico = f.optString("ico");
                if (it.ico == null || it.ico.isEmpty()) it.ico = f.optString("ico");
                it.folder = f.optInt("t", 0) == 1;
                if (!it.id.isEmpty()) out.add(it);
            }
        }
        return out;
    }

    private static final Pattern P_TP = Pattern.compile("link\\.href\\s*=\\s*'([^']+)'");
    private static final Pattern P_LOC = Pattern.compile("location\\.href\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern P_VK = Pattern.compile("vkjxld\\s*=\\s*'([^']+)'");
    private static final Pattern P_HY = Pattern.compile("hyggid\\s*=\\s*'([^']+)'");
    private static final Pattern P_FILE2 = Pattern.compile("'file'\\s*:\\s*'([^']+)'");
    private static final Pattern P_SIGN2 = Pattern.compile("'sign'\\s*:\\s*'([^']+)'");

    /**
     * 单文件直链。蓝奏现在这套是新版流程（2025 之后）：
     *   /id  →  /tp/id?webtp=…  →  slssd.dmpdmp.com/file/?token  →  location.href 真正的文件
     * 中间有的号会插一层「验证并下载」页（ajax.php + file/sign），一步不少都走通；
     * 老号还是 ajaxm.php，放最后兜底。
     */
    public static String direct(String host, String fileId) throws IOException {
        String pageUrl = host + "/" + fileId;
        String html = get(pageUrl, host + "/");
        String tp = find(P_TP, html);
        if (tp != null) {
            String link = followTp(host, pageUrl, tp);
            if (link != null) return link;
        }
        return directOld(host, pageUrl, html);
    }

    private static String followTp(String host, String pageUrl, String tp) throws IOException {
        String tpUrl = tp.startsWith("http") ? tp : host + tp;
        String h = get(tpUrl, pageUrl);
        // 1) 直接给了 location.href
        String loc = find(P_LOC, h);
        if (loc != null) return loc;
        // 2) 拿到中转下载地址。tp 页会先写一次 vkjxld，再用 JS 按环境覆写成最终主机，
        //    生效的是最后一次赋值（旧代码只抓第一处，结果请求了错误的主机）。
        String vk = findLast(P_VK, h);
        String hy = find(P_HY, h);
        if (vk != null && hy != null) {
            String mid = vk + hy;
            String h2 = get(mid, tpUrl);
            loc = find(P_LOC, h2);
            if (loc != null) return loc;
            // 3) 中转页是「网络异常验证」页时，'file'/'sign' 在 h2 里；
            //    旧代码错把没有 file/sign 的 tp 页 h 传进来，验证永远过不去
            String done = postVerify(mid, tpUrl, h2);
            if (done != null) return done;
        }
        // 4) 本页本身就是要验证的那页
        return postVerify(tpUrl, tpUrl, h);
    }

    /** 页面里有 'file' + 'sign' 就 POST 同目录 ajax.php，回 {zt:1,url} */
    private static String postVerify(String pageUrl, String referer, String html) throws IOException {
        String file = find(P_FILE2, html);
        String sign = find(P_SIGN2, html);
        if (file == null || sign == null) return null;
        String base = pageUrl;
        int q = base.indexOf('?');
        if (q > 0) base = base.substring(0, q);
        int cut = base.lastIndexOf('/');
        String dir = cut > 8 ? base.substring(0, cut) : base;
        FormBody body = new FormBody.Builder()
                .add("file", file)
                .add("el", "2")
                .add("sign", sign)
                .build();
        Request req = new Request.Builder()
                .url(dir + "/ajax.php")
                .header("User-Agent", Src.UA)
                .header("Referer", referer)
                .header("X-Requested-With", "XMLHttpRequest")
                .post(body)
                .build();
        String json;
        try {
            json = exec(req);
        } catch (IOException e) {
            return null;
        }
        try {
            JSONObject o = new JSONObject(json);
            if (o.optInt("zt", 0) == 1) {
                String u = o.optString("url");
                if (u.startsWith("http")) return u;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 老版：ajaxdata → ajaxm.php → dom + url */
    private static String directOld(String host, String pageUrl, String html) throws IOException {
        String sign = pick(html, "var\\s+ajaxdata\\s*=\\s*'([^']+)'");
        if (sign == null) sign = pick(html, "data\\s*:\\s*'([A-Za-z0-9]+)'");
        if (sign == null) throw new IOException("没拿到文件签名");
        FormBody body = new FormBody.Builder()
                .add("action", "downprocess")
                .add("sign", sign)
                .add("ves", "1")
                .add("websign", "")
                .add("websignkey", "")
                .add("doms", "1")
                .build();
        Request req = new Request.Builder()
                .url(host + "/ajaxm.php")
                .header("User-Agent", Src.UA)
                .header("Referer", pageUrl)
                .post(body)
                .build();
        String json = exec(req);
        try {
            JSONObject o = new JSONObject(json);
            if (o.optInt("zt", 0) != 1) throw new IOException(o.optString("inf", "解析失败"));
            String dom = o.optString("dom");
            String path = o.optString("url");
            if (path.startsWith("http")) return path;
            return dom + path;
        } catch (org.json.JSONException e) {
            throw new IOException("直链接口回的不是 JSON");
        }
    }

    // ── 小工具 ──

    static String get(String url, String referer) throws IOException {
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", Src.UA)
                .header("Referer", referer)
                .build();
        return exec(req);
    }

    static String exec(Request req) throws IOException {
        Response resp = CLIENT.newCall(req).execute();
        ResponseBody b = resp.body();
        String s = b == null ? "" : b.string();
        resp.close();
        return s;
    }

    static String find(Pattern p, String s) {
        if (s == null) return null;
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    /** 同一变量被脚本多次赋值时，生效的是最后一次 */
    static String findLast(Pattern p, String s) {
        if (s == null) return null;
        Matcher m = p.matcher(s);
        String last = null;
        while (m.find()) last = m.group(1);
        return last;
    }

    static String pick(String s, String re) {
        return find(Pattern.compile(re), s);
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }

    static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
