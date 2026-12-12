package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 抖音分享链接 → 无水印直链 / 图集。
 *
 * 顺序：先自己抓分享页（最准，能拿到全部清晰度和图集）→ 官方 iteminfo 接口
 * → 两个第三方接口兜底。第三方接口只给一个地址，所以放在最后。
 */
public class DouyinParser {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final Pattern LINK = Pattern.compile("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
    private static final Pattern VIDEO_ID = Pattern.compile("(?:/video/|/note/|modal_id=|item_ids=)(\\d{8,25})");

    /** 一个清晰度 */
    public static class Quality {
        public final String label;
        public final String url;

        Quality(String label, String url) {
            this.label = label;
            this.url = url;
        }
    }

    public static class Result {
        public String title = "抖音视频";
        public String author = "";
        public String cover = "";
        public final List<Quality> videos = new ArrayList<>();
        public final List<String> images = new ArrayList<>();

        public boolean isImageSet() {
            return !images.isEmpty();
        }

        /** 默认用第一个（通常是无水印原画） */
        public String best() {
            return videos.isEmpty() ? "" : videos.get(0).url;
        }
    }

    public static Result parse(String text) throws Exception {
        Matcher m = LINK.matcher(text == null ? "" : text);
        if (!m.find()) throw new Exception("没找到链接，粘贴完整的分享文案试试");
        String link = m.group().replaceAll("[,.;，。)]+$", "");

        String id = "";
        Matcher im = VIDEO_ID.matcher(link);
        if (im.find()) id = im.group(1);

        Exception last = null;

        // 1) 自己抓分享页：直链、封面、图集、多清晰度都在里面
        try {
            if (id.isEmpty()) id = resolveId(link);
            if (!id.isEmpty()) {
                Result r = fromPage(id);
                if (r != null && (!r.videos.isEmpty() || !r.images.isEmpty())) return r;
            }
        } catch (Exception e) {
            last = e;
        }

        // 2) 官方 iteminfo
        try {
            if (!id.isEmpty()) {
                Result r = fromItemInfo(id);
                if (r != null && (!r.videos.isEmpty() || !r.images.isEmpty())) return r;
            }
        } catch (Exception e) {
            last = e;
        }

        // 3) 第三方兜底
        try {
            Result r = fromBugpk(link);
            if (r != null && !r.videos.isEmpty()) return r;
        } catch (Exception e) {
            last = e;
        }
        throw new Exception("解析失败：抖音没返回数据" + (last == null ? "" : "（" + last.getMessage() + "）"));
    }


    /** 从分享文案里取第一条链接（允许没有 http 前缀那种） */
    public static String firstLink(String text) {
        if (text == null) return "";
        Matcher m = LINK.matcher(text);
        if (m.find()) return m.group().replaceAll("[,.;，。)]+$", "");
        Matcher loose = Pattern.compile("(?:v\\.douyin\\.com/[\\w\\-]+|www\\.douyin\\.com/video/\\d+|www\\.iesdouyin\\.com/share/video/\\d+)").matcher(text);
        if (loose.find()) return "https://" + loose.group();
        return "";
    }

    /** 直接拿作品 id；短链会跟一次跳转（网络操作，别放主线程） */
    public static String extractId(String text) {
        String link = firstLink(text);
        String id = "";
        if (!link.isEmpty()) {
            Matcher im = VIDEO_ID.matcher(link);
            if (im.find()) id = im.group(1);
        }
        if (id.isEmpty()) {
            Matcher im = VIDEO_ID.matcher(text == null ? "" : text);
            if (im.find()) id = im.group(1);
        }
        if (!id.isEmpty()) return id;
        if (link.isEmpty()) return "";
        try {
            return resolveId(link);
        } catch (Exception e) {
            return "";
        }
    }

    /** 短链先跟一次跳转，把作品 id 掏出来 */
    private static String resolveId(String shortLink) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(shortLink).openConnection();
        try {
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "*/*");
            String real = c.getURL().toString();
            Matcher m = VIDEO_ID.matcher(real);
            if (m.find()) return m.group(1);
            String body = read(c);
            m = VIDEO_ID.matcher(body);
            if (m.find()) return m.group(1);
        } finally {
            c.disconnect();
        }
        return "";
    }

    /** 分享页里的 window._ROUTER_DATA 是完整作品结构 */
    private static Result fromPage(String id) throws Exception {
        String page = get("https://www.iesdouyin.com/share/video/" + id + "/");
        int at = page.indexOf("window._ROUTER_DATA");
        if (at < 0) return null;
        int start = page.indexOf('{', at);
        if (start < 0) return null;
        String json = sliceJson(page, start);
        if (json == null) return null;
        JSONObject root = new JSONObject(json);
        JSONObject loader = root.optJSONObject("loaderData");
        if (loader == null) return null;

        JSONObject res = null;
        java.util.Iterator<String> keys = loader.keys();
        while (keys.hasNext()) {
            JSONObject v = loader.optJSONObject(keys.next());
            if (v != null && v.optJSONObject("videoInfoRes") != null) {
                res = v.optJSONObject("videoInfoRes");
                break;
            }
        }
        if (res == null) return null;
        JSONArray items = res.optJSONArray("item_list");
        if (items == null || items.length() == 0) return null;
        return fromItem(items.getJSONObject(0));
    }

    private static Result fromItemInfo(String id) throws Exception {
        String body = get("https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/?item_ids=" + id);
        JSONObject j = new JSONObject(body);
        JSONArray items = j.optJSONArray("item_list");
        if (items == null || items.length() == 0) return null;
        return fromItem(items.getJSONObject(0));
    }

    private static Result fromItem(JSONObject item) {
        Result r = new Result();
        r.title = item.optString("desc", "抖音视频").trim();
        if (r.title.isEmpty()) r.title = "抖音视频";
        JSONObject author = item.optJSONObject("author");
        if (author != null) r.author = author.optString("nickname", "");

        // 图集
        JSONArray images = item.optJSONArray("images");
        if (images != null) {
            for (int i = 0; i < images.length(); i++) {
                JSONObject img = images.optJSONObject(i);
                String u = firstUrl(img == null ? null : img.optJSONArray("url_list"));
                if (u != null && !u.isEmpty()) r.images.add(u);
            }
        }

        JSONObject video = item.optJSONObject("video");
        if (video != null) {
            JSONObject cov = video.optJSONObject("cover");
            if (cov != null) {
                String c = firstUrl(cov.optJSONArray("url_list"));
                if (c != null) r.cover = c;
            }
            // 多清晰度：bit_rate 里每个档位都有独立地址
            JSONArray brs = video.optJSONArray("bit_rate");
            if (brs != null) {
                for (int i = 0; i < brs.length(); i++) {
                    JSONObject br = brs.optJSONObject(i);
                    if (br == null) continue;
                    JSONObject pa = br.optJSONObject("play_addr");
                    String u = clean(firstUrl(pa == null ? null : pa.optJSONArray("url_list")));
                    if (u == null || u.isEmpty()) continue;
                    String gear = br.optString("gear_name", "");
                    String label = gearName(gear, br.optInt("bit_rate", 0));
                    if (!hasUrl(r.videos, u)) r.videos.add(new Quality(label, u));
                }
            }
            JSONObject pa = video.optJSONObject("play_addr");
            String plain = clean(firstUrl(pa == null ? null : pa.optJSONArray("url_list")));
            if (plain != null && !plain.isEmpty() && !hasUrl(r.videos, plain)) {
                r.videos.add(0, new Quality("原画 · 无水印", plain));
            }
            JSONObject dl = video.optJSONObject("download_addr");
            String dlUrl = clean(firstUrl(dl == null ? null : dl.optJSONArray("url_list")));
            if (dlUrl != null && !dlUrl.isEmpty() && !hasUrl(r.videos, dlUrl)) {
                r.videos.add(new Quality("下载档", dlUrl));
            }
        }
        // 直链按清晰度排一下，最前面给最高档
        if (r.videos.size() > 1) {
            java.util.Collections.sort(r.videos, (a, b) -> score(b.label) - score(a.label));
        }
        return r;
    }

    private static int score(String label) {
        if (label.contains("原画")) return 100;
        if (label.contains("2K")) return 90;
        if (label.contains("1080")) return 80;
        if (label.contains("720")) return 60;
        if (label.contains("540")) return 40;
        if (label.contains("下载")) return 10;
        return 30;
    }

    private static String gearName(String gear, int bitrate) {
        if (gear != null && !gear.isEmpty()) {
            if (gear.contains("1080")) return "1080P 高清";
            if (gear.contains("720")) return "720P";
            if (gear.contains("540")) return "540P";
            if (gear.contains("480")) return "480P";
            if (gear.contains("2k") || gear.contains("2K")) return "2K 超清";
            return gear;
        }
        if (bitrate >= 4000000) return "高码率";
        if (bitrate >= 1500000) return "中码率";
        return "标准";
    }

    private static boolean hasUrl(List<Quality> list, String url) {
        for (Quality q : list) if (q.url.equals(url)) return true;
        return false;
    }

    private static String firstUrl(JSONArray arr) {
        if (arr == null) return "";
        for (int i = 0; i < arr.length(); i++) {
            String u = arr.optString(i, "");
            if (u.startsWith("http")) return u;
        }
        return "";
    }

    /** 去水印：playwm → play，并尽量要求 watermark=0 */
    private static String clean(String url) {
        if (url == null || url.isEmpty()) return "";
        String u = url.replace("/playwm/", "/play/").replace("playwm", "play");
        u = u.replace("watermark=1", "watermark=0");
        return u;
    }

    private static Result fromBugpk(String link) throws Exception {
        JSONObject j = new JSONObject(get("https://api.bugpk.com/api/douyin?url="
                + URLEncoder.encode(link, "UTF-8")));
        if (j.optInt("code") != 200) return null;
        JSONObject d = j.optJSONObject("data");
        if (d == null) return null;
        Result r = new Result();
        r.title = d.optString("title", "抖音视频").trim();
        if (r.title.isEmpty()) r.title = "抖音视频";
        r.cover = d.optString("cover", "");

        JSONObject author = d.optJSONObject("author");
        if (author != null) r.author = author.optString("nickname", "");

        // 图集
        JSONArray images = d.optJSONArray("images");
        if (images != null) {
            for (int i = 0; i < images.length(); i++) {
                JSONObject img = images.optJSONObject(i);
                String u = firstUrl(img == null ? null : img.optJSONArray("url_list"));
                if (u.isEmpty()) u = img == null ? "" : img.optString("url", "");
                if (!u.isEmpty()) r.images.add(u);
            }
        }

        // 原画地址
        String url = clean(d.optString("url"));
        if (!url.isEmpty() && !hasUrl(r.videos, url)) {
            r.videos.add(new Quality("第三方解析 · 原画", url));
        }
        // 备用清晰度
        JSONArray backup = d.optJSONArray("video_backup");
        if (backup != null) {
            for (int i = 0; i < backup.length(); i++) {
                JSONObject b = backup.optJSONObject(i);
                if (b == null) continue;
                String bu = clean(b.optString("url", ""));
                if (bu.isEmpty() || hasUrl(r.videos, bu)) continue;
                String q = b.optString("quality", "");
                String label = q.isEmpty() ? ("第三方备用 " + (i + 1)) : ("第三方 · " + q);
                r.videos.add(new Quality(label, bu));
            }
        }
        if (r.videos.isEmpty() && r.images.isEmpty()) return null;
        return r;
    }


    /** 从 start 位置的 { 开始截一段配平的 JSON */
    private static String sliceJson(String s, int start) {
        int depth = 0;
        boolean inStr = false, esc = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') inStr = true;
            else if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return s.substring(start, i + 1);
            }
        }
        return null;
    }

    private static String get(String api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", "https://www.douyin.com/");
            return read(c);
        } finally {
            c.disconnect();
        }
    }

    private static String read(HttpURLConnection c) throws Exception {
        InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), "UTF-8");
    }
}