package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.FormBody;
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
        public String icon;
        public boolean folder;   // t=1 是子文件夹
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

    private Lanzou() {
    }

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
        if (s.fid == null) throw new IOException("这个分享页没给出文件列表参数");
        return s;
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
                it.folder = f.optInt("t", 0) == 1;
                if (!it.id.isEmpty()) out.add(it);
            }
        }
        return out;
    }

    /** 单文件直链：先拿文件页里的 ajaxdata，再换成下载地址 */
    public static String direct(String host, String fileId) throws IOException {
        String page = host + "/" + fileId;
        String html = get(page, host + "/");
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
                .header("Referer", page)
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
        Response resp = Src.HTTP.newCall(req).execute();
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
