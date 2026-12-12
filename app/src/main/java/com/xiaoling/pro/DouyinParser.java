package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 抖音分享链接 → 无水印直链 / 图集。
 *
 * 本机 WebView 在真机上常被验证页挡住，因此这里以「服务端解析」为主：
 * 多个第三方接口 + 官方接口同时竞速，谁先返回可用直链就用谁；本机页面解析由上层最后兜底。
 */
public class DouyinParser {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final Pattern LINK = Pattern.compile("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
    private static final Pattern VIDEO_ID = Pattern.compile("(?:/video/|/note/|modal_id=|item_ids=)(\\d{8,25})");
    private static final Pattern VIDEO_HOST = Pattern.compile("douyinvod|video/tos|aweme/v1/play|\\.mp4", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMG_EXT = Pattern.compile("\\.(jpg|jpeg|png|webp|heic|heif)", Pattern.CASE_INSENSITIVE);

    /** 第三方候选接口（base 后面拼 url=分享链接），分两波竞速取用；挂掉的接口会快速返回空，不阻塞胜出者 */
    private static final String[] PEERS = {
            // —— 第一波：较常见、历史上存活较久的 ——
            "https://api.pearktrue.cn/api/douyin/?url=",
            "https://api.oioweb.cn/api/common/douyin?url=",
            "https://api.oioweb.cn/api/dy?url=",
            "https://api.52vmy.cn/api/wl/dy?url=",
            "https://api.52vmy.cn/api/video/douyin?url=",
            "https://api.lolimi.cn/API/dy/?url=",
            "https://api.yyy001.com/api/douyin?url=",
            "https://api.zxki.cn/api/douyin?url=",
            "https://api.qqsuu.cn/api/dm-douyin?url=",
            // —— 第二波：补充候选，第一波都没命中再尝试 ——
            "https://api.nxvav.cn/api/douyin/?url=",
            "https://api.xygeng.cn/api/douyin?url=",
            "https://api.dzzui.com/api/dy?url=",
            "https://api.mir6.com/api/douyin?url=",
            "https://api.hanximeng.com/api/douyin?url=",
            "https://api.aa1.cn/api/douyin/index.php?url=",
            "https://api.junzaiz.cn/api/douyin?url=",
            "https://api.kanmi.top/api/douyin?url=",
            "https://api.gc66.cn/api/douyin?url=",
            "https://api.vvhan.com/api/douyin?url=",
            "https://api.xingzhige.com/API/douyin/?url=",
            "https://api.btstu.cn/douyin/api.php?url=",
            "https://api.jkyai.cn/api/douyin?url=",
            "https://api.mcusp.cn/api/douyin?url=",
            "https://api.hkk.ren/api/douyin?url=",
            "https://api.chenxiyi.top/api/dy?url=",
            "https://api.kfzz.xyz/api/douyin?url=",
            "https://api.cenguigui.cn/api/dy/xjz.php?url=",
            "https://api.kxjz.xyz/api/douyin?url=",
            "https://api.255000.xyz/api/douyin?url=",
            "https://api.52pan.com/api/douyin?url=",
            "https://api.9420.lol/api/douyin?url=",
            "https://api.shendezhuren.cn/api/douyin?url=",
    };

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
        public String musicTitle = "";
        public String musicUrl = "";
        public long durationMs = 0;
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

    /** 可抛异常的解析任务 */
    private interface ParserTask {
        Result run() throws Exception;
    }

    public static Result parse(String text) throws Exception {
        Matcher m = LINK.matcher(text == null ? "" : text);
        if (!m.find()) throw new Exception("没找到链接，粘贴完整的分享文案试试");
        String link = m.group().replaceAll("[,.;，。)]+$", "");

        String id = "";
        Matcher im = VIDEO_ID.matcher(link);
        if (im.find()) id = im.group(1);
        if (id.isEmpty()) id = extractId(text);

        final String shareLink = link;
        final String awemeId = id;

        // 第一波：已验证接口 + 官方接口 + 前 9 个候选
        List<ParserTask> wave1 = new ArrayList<>();
        wave1.add(() -> fromBugpk(shareLink));
        wave1.add(() -> awemeId.isEmpty() ? null : fromItemInfo(awemeId));
        wave1.add(() -> awemeId.isEmpty() ? null : fromMobileDetail(awemeId));
        wave1.add(() -> awemeId.isEmpty() ? null : fromPage(awemeId));
        for (int i = 0; i < 9 && i < PEERS.length; i++) {
            final String base = PEERS[i];
            wave1.add(() -> fromGeneric(base, shareLink));
        }
        Result r = race(wave1, 6000);
        if (r != null) return r;

        // 第二波：剩余候选接口
        List<ParserTask> wave2 = new ArrayList<>();
        for (int i = 9; i < PEERS.length; i++) {
            final String base = PEERS[i];
            wave2.add(() -> fromGeneric(base, shareLink));
        }
        r = race(wave2, 6000);
        if (r != null) return r;
        throw new Exception("解析失败：抖音没返回数据");
    }

    /** 多来源竞速：第一个拿到可用结果的胜出，整体最多等 timeoutMs */
    private static Result race(List<ParserTask> tasks, long timeoutMs) {
        final Result[] holder = new Result[1];
        final CountDownLatch latch = new CountDownLatch(1);
        for (ParserTask t : tasks) {
            Thread th = new Thread(() -> {
                try {
                    Result r = t.run();
                    if (r != null && (!r.videos.isEmpty() || !r.images.isEmpty())) {
                        synchronized (holder) {
                            if (holder[0] == null) holder[0] = r;
                        }
                        latch.countDown();
                    }
                } catch (Exception ignored) {
                }
            });
            th.setDaemon(true);
            th.start();
        }
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        synchronized (holder) {
            return holder[0];
        }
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
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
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

    /** 移动端官方详情接口（无签名场景下的补充来源） */
    private static Result fromMobileDetail(String id) throws Exception {
        String body = get("https://aweme.snssdk.com/aweme/v1/aweme/detail/?aweme_id="
                + id + "&aid=1128&device_platform=android&version_code=110800");
        JSONObject j = new JSONObject(body);
        JSONObject detail = j.optJSONObject("aweme_detail");
        if (detail == null) return null;
        return fromItem(detail);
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

    // ===================== 第三方接口 =====================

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
        if (author != null) r.author = author.optString("nickname", author.optString("name", ""));

        JSONObject music = d.optJSONObject("music");
        if (music != null) {
            r.musicTitle = music.optString("title", music.optString("author", ""));
            r.musicUrl = music.optString("url", "");
        }
        JSONObject extra = d.optJSONObject("extra");
        if (extra != null) r.durationMs = extra.optLong("duration_ms", 0);
        if (r.durationMs == 0) r.durationMs = (long) (d.optDouble("duration", 0) * 1000);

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

    /** 通用第三方接口：返回结构五花八门，递归把视频直链 / 文案 / 作者 / 封面 / 图集掏出来 */
    private static Result fromGeneric(String base, String link) {
        try {
            String body = get(base + URLEncoder.encode(link, "UTF-8"));
            return fromGenericBody(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static Result fromGenericBody(String body) {
        if (body == null || body.isEmpty()) return null;
        Result r = new Result();
        try {
            Object root = new JSONTokener(body).nextValue();
            collect(root, r, 0);
        } catch (Exception e) {
            return null;
        }
        if (r.videos.isEmpty() && r.images.isEmpty()) return null;
        if (r.title.isEmpty()) r.title = "抖音视频";
        return r;
    }

    private static void collect(Object o, Result r, int depth) {
        if (o == null || depth > 9) return;
        if (o instanceof JSONObject) {
            JSONObject jo = (JSONObject) o;
            String t = jo.optString("title", jo.optString("desc", jo.optString("description", "")));
            if (!t.isEmpty() && (r.title.equals("抖音视频"))) r.title = t.trim();
            JSONObject author = jo.optJSONObject("author");
            if (author != null) {
                String n = author.optString("nickname", author.optString("name", ""));
                if (!n.isEmpty()) r.author = n;
            }
            String cover = jo.optString("cover", jo.optString("cover_url", jo.optString("thumbnail", "")));
            if (!cover.isEmpty()) r.cover = cover;
            JSONObject music = jo.optJSONObject("music");
            if (music != null) {
                if (r.musicTitle.isEmpty()) r.musicTitle = music.optString("title", music.optString("author", ""));
                String mu = music.optString("play_url", music.optString("url", ""));
                if (!mu.isEmpty()) r.musicUrl = mu;
            }
            for (String k : new String[]{"url", "play_url", "play_addr", "video_url", "playAddr"}) {
                addVideo(r, jo.optString(k, ""));
            }
            JSONArray imgs = jo.optJSONArray("images");
            if (imgs != null) {
                for (int i = 0; i < imgs.length(); i++) {
                    String u = imgs.optString(i, "");
                    if (u.contains("douyinpic") && !r.images.contains(u)) r.images.add(u);
                }
            }
            java.util.Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                String key = it.next();
                collect(jo.opt(key), r, depth + 1);
            }
        } else if (o instanceof JSONArray) {
            JSONArray arr = (JSONArray) o;
            for (int i = 0; i < arr.length(); i++) collect(arr.opt(i), r, depth + 1);
        } else if (o instanceof String) {
            addVideo(r, (String) o);
        }
    }

    private static void addVideo(Result r, String url) {
        if (url == null) return;
        String u = clean(url);
        if (u.isEmpty() || IMG_EXT.matcher(u).find()) return;
        if (VIDEO_HOST.matcher(u).find()) {
            if (!hasUrl(r.videos, u)) {
                r.videos.add(new Quality(r.videos.isEmpty() ? "第三方解析 · 原画" : "第三方备用", u));
            }
            return;
        }
        // 配乐 mp3（ies-music / 任意 .mp3）
        if (r.musicUrl.isEmpty() && (u.contains("ies-music") || u.matches(".*\\.mp3(\\?.*)?"))) {
            r.musicUrl = u;
        }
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
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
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
