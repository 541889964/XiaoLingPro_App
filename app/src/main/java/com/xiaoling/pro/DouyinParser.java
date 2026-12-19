package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
    static {
        // 官方匿名详情接口必须带 Origin: https://open.douyin.com，JVM 的 HttpURLConnection 默认会吞掉受限头
        try { System.setProperty("sun.net.http.allowRestrictedHeaders", "true"); } catch (Exception ignored) {}
    }

    private static final String API_UA = "Mozilla/5.0 (Linux; Android 5.0; SM-G900P Build/LRX21T) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/70.0.3538.25 Mobile Safari/537.36";
    private static final OkHttpClient API_HTTP = new OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build();
    private static final Pattern LINK = Pattern.compile("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
    private static final Pattern VIDEO_ID = Pattern.compile("(?:/video/|/note/|/article/|/slides/|modal_id=|item_ids=)(\\d{8,25})");
    /** 抖音长文章 / 新分享码：口令没有 URL，令牌包在装饰字符里，如 ŠŠSt7BKMe5QNtmc9^^ */
    private static final Pattern SHARE_DECOR = Pattern.compile(
            "[\\u02C6-\\u02CF\\u0160\\u0161\\u01D9\\u01DA\\^\\u2190-\\u27FF\\uFE1D-\\uFE1F\\uFE3D-\\uFE44\\u203B]{2}"
                    + "([A-Za-z0-9_+/=%-]{6,256})"
                    + "[\\u2190-\\u27FF\\uFE1D-\\uFE1F\\uFE3D-\\uFE44\\u01D9\\u01DA\\u203B\\^]{2}");
    private static final Pattern SHARE_ARTICLE_PHRASE = Pattern.compile(
            "(?:即可阅读文章|阅读文章|长按复制打开抖音)[^A-Za-z0-9_+/=%-]{0,20}([A-Za-z0-9_+/=%-]{6,256})");
    private static final Pattern SCHEMA_ID = Pattern.compile("(?:item_id|aweme_id|itemId|awemeId)=(\\d{8,25})|/detail/(\\d{8,25})");
    private static final Pattern VIDEO_HOST = Pattern.compile("douyinvod|video/tos|aweme/v1/play|\\.mp4", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMG_EXT = Pattern.compile("\\.(jpg|jpeg|png|webp|heic|heif)", Pattern.CASE_INSENSITIVE);
    private static final Pattern GIF_EXT = Pattern.compile("\\.gif(\\?.*)?$", Pattern.CASE_INSENSITIVE);

    public static boolean isGif(String url) {
        return url != null && GIF_EXT.matcher(url).find();
    }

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
        /** 长文章 / 图文文章（没有视频，通常只取配乐） */
        public boolean article = false;
        public final List<Quality> videos = new ArrayList<>();
        public final List<String> images = new ArrayList<>();
        public final List<String> gifs = new ArrayList<>();

        public boolean isImageSet() {
            return !images.isEmpty() || !gifs.isEmpty();
        }

        public boolean hasUsable() {
            return !videos.isEmpty() || !images.isEmpty() || !gifs.isEmpty()
                    || article || (musicUrl != null && !musicUrl.trim().isEmpty());
        }

        /** 默认用第一个视频；视频为空时退回第一张图集/动图，纯文章/音频回退配乐直链 */
        public String best() {
            if (!videos.isEmpty()) return videos.get(0).url;
            if (!images.isEmpty()) return images.get(0);
            if (!gifs.isEmpty()) return gifs.get(0);
            if (musicUrl != null && !musicUrl.trim().isEmpty()) return musicUrl.trim();
            return "";
        }
    }

    /** 可抛异常的解析任务 */
    private interface ParserTask {
        Result run() throws Exception;
    }

    /**
     * 校验直链是否真实可用：GET 只取前 2KB，限时；返回 2xx/3xx 且能读到内容才算可用。
     * 下载 / 设壁纸前先过这一关，避免把失效链接落到本机。
     */
    public static boolean reachable(String url, int timeoutMs) {
        if (!validUrl(url)) return false;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", "https://www.douyin.com/");
            c.setRequestMethod("GET");
            c.setRequestProperty("Range", "bytes=0-2048");
            int code = c.getResponseCode();
            if (code >= 400) return false;
            long len = c.getContentLengthLong();
            if (len > 0) return true;
            InputStream in = c.getInputStream();
            if (in == null) return false;
            byte[] buf = new byte[256];
            int n = in.read(buf);
            in.close();
            return n > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 从一组直链里挑第一个真实可用的；都不可用返回空串 */
    public static String firstUsable(List<String> urls) {
        if (urls == null) return "";
        for (String u : urls) {
            if (reachable(u, 6000)) return u;
        }
        return "";
    }

    /** 视频候选里挑第一个可达的清晰度；不可用返回空串 */
    public static String firstUsableVideo(List<Quality> videos) {
        if (videos == null) return "";
        for (Quality q : videos) {
            if (reachable(q.url, 6000)) return q.url;
        }
        return "";
    }


    /** 同一条分享文案 10 分钟内再解析直接给结果，避免反复打接口 */
    private static final java.util.LinkedHashMap<String, Object[]> CACHE =
            new java.util.LinkedHashMap<String, Object[]>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, Object[]> e) {
                    return size() > 12;
                }
            };

    private static Result fromCache(String key) {
        synchronized (CACHE) {
            Object[] hit = CACHE.get(key);
            if (hit == null) return null;
            if (System.currentTimeMillis() - (Long) hit[1] > 10 * 60_000L) {
                CACHE.remove(key);
                return null;
            }
            return (Result) hit[0];
        }
    }

    private static void putCache(String key, Result r) {
        if (r == null || key == null || key.isEmpty()) return;
        synchronized (CACHE) {
            CACHE.put(key, new Object[]{r, System.currentTimeMillis()});
        }
    }

    public static Result parse(String text) throws Exception {
        String cacheKey = text == null ? "" : text.trim();
        Result cached = fromCache(cacheKey);
        if (cached != null) return cached;

        Matcher m = LINK.matcher(cacheKey);
        String link = "";
        if (m.find()) link = m.group().replaceAll("[,.;，。)]+$", "");
        String token = shareToken(cacheKey);

        String id = "";
        Matcher im = VIDEO_ID.matcher(link);
        if (im.find()) id = im.group(1);
        if (id.isEmpty() && (!link.isEmpty() || !token.isEmpty())) id = extractId(cacheKey);
        if (link.isEmpty() && token.isEmpty()) {
            throw new Exception("没找到链接，粘贴完整的分享文案试试");
        }
        if (id.isEmpty() && !token.isEmpty()) {
            throw new Exception("抖音口令没解析出来，可能已经过期，重新复制一次分享内容试试");
        }

        final String shareLink = link;
        final String awemeId = id;

        // 1) 官方分享页优先：普通视频/图集一次请求拿到标题/作者/直链（图集直接音轨也在这里修好）
        if (!awemeId.isEmpty()) {
            try {
                Result r = fromPage(awemeId);
                if (r != null && r.hasUsable()) {
                    putCache(cacheKey, r);
                    return r;
                }
            } catch (Exception ignored) {
            }
        }

        // 2) 官方匿名详情接口：普通视频、图集、长文章都能拿到，长文章只有这个入口有完整 article_info + 配乐
        if (!awemeId.isEmpty()) {
            try {
                Result r = fromDetailApi(awemeId);
                if (r != null && r.hasUsable()) {
                    putCache(cacheKey, r);
                    return r;
                }
            } catch (Exception ignored) {
            }
        }

        // 3) 官方其它入口 + 保底接口小并发；第三方接口只在有 URL 时才值得请求
        List<ParserTask> official = new ArrayList<>();
        if (!awemeId.isEmpty()) {
            official.add(() -> fromItemInfo(awemeId));
            official.add(() -> fromMobileDetail(awemeId));
        }
        if (!shareLink.isEmpty()) {
            official.add(() -> fromBugpk(shareLink));
        }
        if (!official.isEmpty()) {
            Result r = race(official, 6000);
            if (r != null && r.hasUsable()) {
                putCache(cacheKey, r);
                return r;
            }
        }

        if (!shareLink.isEmpty()) {
            // 4) 第三方候选接口池（云端配置，云端不可用时回退本地默认）
            final List<String> peers = RemoteConfig.douyinPeers();
            int split = Math.min(9, peers.size());
            List<ParserTask> wave1 = new ArrayList<>();
            for (int i = 0; i < split; i++) {
                final String base = peers.get(i);
                wave1.add(() -> fromGeneric(base, shareLink));
            }
            if (!wave1.isEmpty()) {
                Result r = race(wave1, 8000);
                if (r != null && r.hasUsable()) {
                    putCache(cacheKey, r);
                    return r;
                }
            }
            List<ParserTask> wave2 = new ArrayList<>();
            for (int i = split; i < peers.size(); i++) {
                final String base = peers.get(i);
                wave2.add(() -> fromGeneric(base, shareLink));
            }
            if (!wave2.isEmpty()) {
                Result r = race(wave2, 8000);
                if (r != null && r.hasUsable()) {
                    putCache(cacheKey, r);
                    return r;
                }
            }
        }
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
                    if (r != null && r.hasUsable()) {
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


    // ===================== 抖音新分享码 / 长文章口令 =====================

    /** 从整段分享文案里提取口令令牌；普通链接分享或闲聊返回空串。 */
    public static String shareToken(String text) {
        if (text == null || text.isEmpty()) return "";
        String s = text.trim();
        Matcher m = SHARE_DECOR.matcher(s);
        if (m.find()) return m.group(1);
        m = SHARE_ARTICLE_PHRASE.matcher(s);
        if (m.find()) return sanitizeToken(m.group(1));
        // 兜底：只认“阅读文章”这句固定文案后面紧跟的英文数字令牌
        int at = s.indexOf("阅读文章");
        if (at >= 0) {
            Matcher t = Pattern.compile("[A-Za-z0-9_+/=%-]{8,256}").matcher(s.substring(at + 4));
            if (t.find()) return sanitizeToken(t.group());
        }
        return "";
    }

    private static String sanitizeToken(String t) {
        if (t == null) return "";
        String v = t.trim().replaceAll("[^A-Za-z0-9_+/=%\\-]+$", "");
        return v.length() >= 6 ? v : "";
    }

    /** 是否包含可解析的抖音链接或新分享口令（用于输入框/剪贴板校验，不做网络请求）。 */
    public static boolean hasDouyinContent(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String link = firstLink(text);
        if (!link.isEmpty()) {
            String low = link.toLowerCase(Locale.ROOT);
            if (low.contains("douyin.com") || low.contains("iesdouyin.com")
                    || low.contains("amemv.com") || low.contains("snssdk.com")) return true;
        }
        return !shareToken(text).isEmpty();
    }

    /** 给输入框/保存逻辑用的最佳输入：有 URL 用 URL，没有 URL 但含口令就保留整段口令 */
    public static String bestInput(String text) {
        String link = firstLink(text);
        if (!link.isEmpty()) return link;
        if (!shareToken(text).isEmpty()) return text == null ? "" : text.trim();
        return "";
    }

    /**
     * 官方 share-carrier 接口把 App 内分享口令换成作品深链，再取 item_id。
     * 实测长文章口令（即可阅读文章 ŠŠ...^^）会返回 aweme://article/detail?item_id=...
     */
    public static String resolveShareCode(String token) {
        if (token == null || token.trim().isEmpty()) return "";
        String code = token.trim();
        String enc;
        try {
            enc = URLEncoder.encode(code, "UTF-8");
        } catch (Exception e) {
            enc = code;
        }
        String[] hosts = {"https://api5-normal-c-hl.amemv.com", "https://aweme.snssdk.com"};
        String[] types = {"3", "4", "5", "6"};
        for (String ct : types) {
            boolean rejected = false;
            for (String host : hosts) {
                HttpURLConnection c = null;
                try {
                    String api = host + "/aweme/share/carrier/parse/?carrier_type=" + ct
                            + "&code_info=" + enc + "&aid=1128";
                    c = (HttpURLConnection) new URL(api).openConnection();
                    c.setConnectTimeout(4500);
                    c.setReadTimeout(5000);
                    c.setRequestProperty("User-Agent", API_UA);
                    c.setRequestProperty("Referer", "https://www.douyin.com/");
                    c.setRequestProperty("Accept", "application/json,text/plain,*/*");
                    String body = read(c);
                    JSONObject j = new JSONObject(body);
                    int status = j.optInt("status_code", -1);
                    JSONObject data = j.optJSONObject("data");
                    String schema = data == null ? "" : data.optString("schema", "");
                    if (status == 0 && !schema.isEmpty()) {
                        String id = idFromSchema(schema);
                        if (!id.isEmpty()) return id;
                    }
                    String msg = data == null ? "" : data.optString("message", "");
                    if (status == 100001 && msg != null
                            && (msg.contains("check_no_pass") || msg.contains("not pass"))) {
                        rejected = true;
                        break;
                    }
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.disconnect();
                }
            }
            if (rejected) return "";
        }
        return "";
    }

    private static String idFromSchema(String schema) {
        if (schema == null || schema.isEmpty()) return "";
        Matcher m = SCHEMA_ID.matcher(schema);
        if (m.find()) {
            String id = m.group(1) != null ? m.group(1) : m.group(2);
            if (id != null && !id.isEmpty()) return id;
        }
        Matcher v = VIDEO_ID.matcher(schema);
        return v.find() ? v.group(1) : "";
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

    /** 直接拿作品 id；短链会跟一次跳转，新分享口令会走官方 carrier 接口（网络操作，别放主线程） */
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
        if (!link.isEmpty()) {
            try {
                id = resolveId(link);
                if (!id.isEmpty()) return id;
            } catch (Exception ignored) {
            }
        }
        String token = shareToken(text);
        if (!token.isEmpty()) return resolveShareCode(token);
        return "";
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
            int code = c.getResponseCode();
            String real = c.getURL() == null ? "" : c.getURL().toString();
            Matcher m = VIDEO_ID.matcher(real);
            if (m.find()) return m.group(1);
            if (code >= 400) return "";
            String body = read(c);
            m = VIDEO_ID.matcher(real + "\n" + body);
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

    /**
     * 官方匿名详情接口（open.douyin.com Origin 公开契约，无需签名/Cookie）：
     * 实测普通视频、图集、长文章都能取到；图集会给出 21 张图 + 直接 mp3 配乐，
     * 长文章给出 article_info（标题/正文）和 music.play_url 直接 mp3。
     */
    public static JSONObject detailItem(String id) throws Exception {
        if (id == null || id.trim().isEmpty()) return null;
        String body = getDouyinApi("https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id="
                + URLEncoder.encode(id.trim(), "UTF-8") + "&aid=6383");
        if (body == null || body.trim().isEmpty()) return null;
        JSONObject j = new JSONObject(body);
        return j.optJSONObject("aweme_detail");
    }

    private static Result fromDetailApi(String id) throws Exception {
        JSONObject detail = detailItem(id);
        if (detail == null) return null;
        return fromItem(detail);
    }

    private static String getDouyinApi(String api) throws Exception {
        // 必须带 Origin: https://open.douyin.com，否则返回 403；用 OkHttp 保证受限头一定发得出去
        Request req = new Request.Builder().url(api)
                .header("User-Agent", API_UA)
                .header("Referer", "https://open.douyin.com/")
                .header("Origin", "https://open.douyin.com")
                .header("Accept-Language", "zh-CN,zh;q=0.8,zh-TW;q=0.7,zh-HK;q=0.5,en-US;q=0.3,en;q=0.2")
                .header("Accept", "application/json,text/plain,*/*")
                .build();
        try (Response r = API_HTTP.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) return "";
            return r.body().string();
        }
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
        JSONObject articleInfo = item.optJSONObject("article_info");
        if (articleInfo != null) {
            String at = articleInfo.optString("article_title", "").trim();
            if (!at.isEmpty()) r.title = at;
            String ac = articleInfo.optString("article_content", "");
            if (!ac.isEmpty() || !articleInfo.optString("article_id", "").isEmpty()) r.article = true;
        }
        if (r.title.isEmpty()) r.title = "抖音视频";
        JSONObject author = item.optJSONObject("author");
        if (author != null) r.author = author.optString("nickname", "");

        // 图集（含实况/动图）：url_list、多分辨率 images[]、动态视频字段都尽量取到
        JSONArray images = item.optJSONArray("images");
        if (images != null) {
            for (int i = 0; i < images.length(); i++) {
                JSONObject img = images.optJSONObject(i);
                collectNoteMedia(img, r);
            }
        }

        String directMusic = "";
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
                    String raw = firstUrl(pa == null ? null : pa.optJSONArray("url_list"));
                    if (isAudioLike(raw)) continue;
                    String u = clean(raw);
                    if (u == null || u.isEmpty()) continue;
                    String gear = br.optString("gear_name", "");
                    String label = gearName(gear, br.optInt("bit_rate", 0));
                    if (!hasUrl(r.videos, u)) r.videos.add(new Quality(label, u));
                }
            }
            JSONObject pa = video.optJSONObject("play_addr");
            String da = directAudioFromPlayAddr(pa);
            if (!da.isEmpty()) directMusic = da;
            String rawPlain = firstUrl(pa == null ? null : pa.optJSONArray("url_list"));
            // 图集/文章里 play_addr 常被伪装成 playwm?video_id=...mp3，绝不能当视频下载
            if (!isAudioLike(rawPlain)) {
                String plain = clean(rawPlain);
                if (plain != null && !plain.isEmpty() && !hasUrl(r.videos, plain)) {
                    r.videos.add(0, new Quality("原画 · 无水印", plain));
                }
            }
            JSONObject dl = video.optJSONObject("download_addr");
            String dlRaw = firstUrl(dl == null ? null : dl.optJSONArray("url_list"));
            String dlUrl = clean(dlRaw);
            if (!isAudioLike(dlRaw) && dlUrl != null && !dlUrl.isEmpty() && !hasUrl(r.videos, dlUrl)) {
                r.videos.add(new Quality("下载档", dlUrl));
            }
        }
        // 直链按清晰度排一下，最前面给最高档
        if (r.videos.size() > 1) {
            java.util.Collections.sort(r.videos, (a, b) -> score(b.label) - score(a.label));
        }

        // 配乐：官方结构 item.music（play_url.url_list / url_list / title）；有些接口拼成 muisic
        JSONObject music = item.optJSONObject("music");
        if (music == null) music = item.optJSONObject("muisic");
        readMusic(music, r);
        if (r.musicUrl.isEmpty() && !directMusic.isEmpty()) r.musicUrl = directMusic;
        if (r.musicUrl.isEmpty()) {
            for (String k : new String[]{"music_url", "musicUrl", "muisic", "bgm", "bgm_url"}) {
                String mu = clean(item.optString(k, ""));
                if (!mu.isEmpty() && isMusicUrl(mu)) {
                    r.musicUrl = mu;
                    break;
                }
            }
        }
        return r;
    }

    /** play_addr 是否是音频：直接 mp3/m4a，或 playwm 包装里套着音频直链 */
    private static boolean isAudioLike(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        if (s.isEmpty()) return false;
        if (isMusicUrl(s)) return true;
        return !unwrapAudioUrl(s).isEmpty();
    }

    /** 把 aweme/v1/play?video_id=https%3A%2F%2F...mp3 这类包装还原成音频直链 */
    public static String unwrapAudioUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        int idx = s.indexOf("video_id=");
        if (idx < 0) return "";
        String inner = s.substring(idx + 9);
        int amp = inner.indexOf('&');
        if (amp >= 0) inner = inner.substring(0, amp);
        try {
            inner = java.net.URLDecoder.decode(inner, "UTF-8");
        } catch (Exception ignored) {
        }
        if (isMusicUrl(inner)) return clean(inner);
        return "";
    }

    /** 从 play_addr 里取背景音乐直链（优先 uri，其次 url_list / 包装解出）；没有返回空串 */
    public static String directAudioFromPlayAddr(JSONObject pa) {
        if (pa == null) return "";
        String uri = clean(pa.optString("uri", ""));
        if (isMusicUrl(uri)) return uri;
        JSONArray arr = pa.optJSONArray("url_list");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String raw = arr.optString(i, "");
                if (isMusicUrl(clean(raw))) return clean(raw);
                String inner = unwrapAudioUrl(raw);
                if (!inner.isEmpty()) return inner;
            }
        }
        String inner = unwrapAudioUrl(pa.optString("uri", ""));
        return inner;
    }

    /** 从 play_addr 里取真正的视频直链；如果它其实是配乐 mp3 则返回空串 */
    public static String videoFromPlayAddr(JSONObject pa) {
        if (pa == null) return "";
        JSONArray arr = pa.optJSONArray("url_list");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String raw = arr.optString(i, "");
                if (isAudioLike(raw)) continue;
                String u = clean(raw);
                if (!u.isEmpty()) return u;
            }
        }
        String rawUri = pa.optString("uri", "");
        if (isAudioLike(rawUri)) return "";
        String u = clean(rawUri);
        return isAudioUrlPath(u) ? "" : u;
    }

    private static boolean isAudioUrlPath(String u) {
        return isMusicUrl(u);
    }

    // ===================== 配乐（背景音乐）解析：只下载 BGM 用 =====================

    /** 配乐音频直链判定：ies-music 路径 / 常见音频后缀，且不是视频 */
    public static boolean isMusicUrl(String u) {
        if (u == null) return false;
        String s = u.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || !(s.startsWith("http://") || s.startsWith("https://"))) return false;
        if (s.contains("ies-music") || s.contains("/music/")) return !s.matches(".*\\.mp4(\\?.*)?");
        return s.matches(".*\\.(mp3|m4a|aac|wav|flac|ogg)(\\?.*)?");
    }

    /**
     * 把 music 对象里的配乐掏出来：兼容
     *  - 官方：music.play_url.url_list[]、music.play_url.uri、music.url_list[]、music.title
     *  - 第三方：music.url / play_url(字符串) / music_url / musicUrl / muisic(拼错的键) / ringtone
     */
    private static void readMusic(JSONObject music, Result r) {
        if (music == null || r == null) return;
        String title = music.optString("title", "");
        if (title.isEmpty()) title = music.optString("name", "");
        if (title.isEmpty()) title = music.optString("author", "");
        if (!title.isEmpty() && r.musicTitle.isEmpty()) r.musicTitle = title.trim();

        String u = "";
        JSONObject pu = music.optJSONObject("play_url");
        if (pu != null) {
            u = clean(firstUrl(pu.optJSONArray("url_list")));
            if (u.isEmpty()) u = clean(pu.optString("uri", ""));
        }
        if (u.isEmpty()) u = clean(firstUrl(music.optJSONArray("url_list")));
        if (u.isEmpty()) u = clean(music.optString("play_url", ""));
        if (u.isEmpty()) u = clean(music.optString("url", ""));
        for (String k : new String[]{"music_url", "musicUrl", "muisic", "bgm", "ringtone", "h5_url"}) {
            if (!u.isEmpty()) break;
            u = clean(music.optString(k, ""));
        }
        if (!u.isEmpty() && isMusicUrl(u)) {
            r.musicUrl = u;
        }
    }

    private static Result musicOnly(String url, String title) {
        String u = clean(url);
        if (u.isEmpty() || !isMusicUrl(u)) return null;
        Result r = new Result();
        r.musicUrl = u;
        if (title != null) r.musicTitle = title;
        return r;
    }

    /** api.xingzhige.com：返回 data.item.muisic（键名就是这么拼的）+ 标题等 */
    private static Result musicFromXingzhige(String link) throws Exception {
        JSONObject j = new JSONObject(get("https://api.xingzhige.com/API/douyin/?url="
                + URLEncoder.encode(link, "UTF-8")));
        JSONObject data = j.optJSONObject("data");
        if (data == null) return null;
        JSONObject item = data.optJSONObject("item");
        if (item == null) item = data;
        String mu = item.optString("muisic", "");
        if (mu.isEmpty()) mu = item.optString("music", "");
        if (mu.isEmpty()) mu = item.optString("music_url", "");
        if (mu.isEmpty()) mu = item.optString("musicUrl", "");
        String title = "";
        JSONObject m = item.optJSONObject("music");
        if (m != null) title = m.optString("title", "");
        if (title.isEmpty()) title = data.optString("music_title", "");
        return musicOnly(mu, title);
    }

    private static Result musicFromItemInfo(String id) throws Exception {
        JSONObject j = new JSONObject(get("https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/?item_ids=" + id));
        JSONArray items = j.optJSONArray("item_list");
        if (items == null || items.length() == 0) return null;
        Result r = new Result();
        JSONObject item = items.optJSONObject(0);
        readMusic(item == null ? null : item.optJSONObject("music"), r);
        return r.musicUrl.isEmpty() ? null : r;
    }

    private static Result musicFromBugpk(String link) throws Exception {
        JSONObject j = new JSONObject(get("https://api.bugpk.com/api/douyin?url="
                + URLEncoder.encode(link, "UTF-8")));
        if (j.optInt("code") != 200) return null;
        JSONObject d = j.optJSONObject("data");
        if (d == null) return null;
        Result r = new Result();
        readMusic(d.optJSONObject("music"), r);
        if (r.musicUrl.isEmpty()) {
            for (String k : new String[]{"muisic", "music_url", "musicUrl"}) {
                String mu = clean(d.optString(k, ""));
                if (!mu.isEmpty() && isMusicUrl(mu)) {
                    r.musicUrl = mu;
                    break;
                }
            }
        }
        return r.musicUrl.isEmpty() ? null : r;
    }

    private static Result musicFromGeneric(String base, String link) {
        try {
            Result g = fromGenericBody(get(base + URLEncoder.encode(link, "UTF-8")));
            return (g != null && g.musicUrl != null && !g.musicUrl.isEmpty()) ? g : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 只认配乐的竞速：第一个拿到 musicUrl 的胜出 */
    private static Result raceMusic(List<ParserTask> tasks, long timeoutMs) {
        final Result[] holder = new Result[1];
        final CountDownLatch latch = new CountDownLatch(1);
        for (ParserTask t : tasks) {
            Thread th = new Thread(() -> {
                try {
                    Result r = t.run();
                    if (r != null && r.musicUrl != null && !r.musicUrl.isEmpty()) {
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

    /**
     * 单独找配乐：解析结果里没带 musicUrl 时（第三方抢先返回的结果常常没有）按 xingzhige /
     * 官方 iteminfo / 分享页 / bugpk / 通用接口一起竞速，最多等 7 秒；找到即返回带 musicUrl 的 Result。
     */
    public static Result findMusic(final String shareLink, final String awemeId) {
        if (shareLink == null || shareLink.isEmpty()) return null;
        List<ParserTask> tasks = new ArrayList<>();
        tasks.add(() -> musicFromXingzhige(shareLink));
        if (awemeId != null && !awemeId.isEmpty()) {
            tasks.add(() -> musicFromItemInfo(awemeId));
            tasks.add(() -> {
                Result p = fromPage(awemeId);
                return (p != null && p.musicUrl != null && !p.musicUrl.isEmpty()) ? p : null;
            });
        }
        tasks.add(() -> musicFromBugpk(shareLink));
        final List<String> peers = RemoteConfig.douyinPeers();
        int lim = Math.min(8, peers.size());
        for (int i = 0; i < lim; i++) {
            final String base = peers.get(i);
            tasks.add(() -> musicFromGeneric(base, shareLink));
        }
        Result m = raceMusic(tasks, 7000);
        if (m == null || m.musicUrl == null || m.musicUrl.isEmpty()) return null;
        // 直链可能 403/过期：不可达就再竞速一轮换一个
        if (!reachable(m.musicUrl, 4500)) {
            Result again = raceMusic(tasks, 5000);
            if (again != null && !again.musicUrl.isEmpty() && reachable(again.musicUrl, 4500)) {
                return again;
            }
            return null;
        }
        return m;
    }

    /** 解析出结果后后台补全配乐（不阻塞主解析返回；结果对象和缓存是同一个，补到即生效） */
    private static void enrichMusicAsync(final Result r, final String shareLink, final String awemeId) {
        if (r == null || (r.musicUrl != null && !r.musicUrl.isEmpty())) return;
        Thread th = new Thread(() -> {
            try {
                Result m = findMusic(shareLink, awemeId);
                if (m == null || m.musicUrl == null || m.musicUrl.isEmpty()) return;
                synchronized (r) {
                    if (r.musicUrl == null || r.musicUrl.isEmpty()) {
                        r.musicUrl = m.musicUrl;
                        if (r.musicTitle == null || r.musicTitle.isEmpty()) r.musicTitle = m.musicTitle;
                    }
                }
            } catch (Exception ignored) {
            }
        });
        th.setDaemon(true);
        th.start();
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

    /** 图集/实况条目里的多分辨率、动态视频字段统一归置到 videos / gifs / images */
    private static void collectNoteMedia(JSONObject img, Result r) {
        if (img == null) return;
        for (String k : new String[]{"dynamic_url", "animated_url", "url", "webp_url"}) {
            addNoteUrl(r, clean(img.optString(k, "")));
        }
        for (String k : new String[]{"url_list", "images", "images_url_list", "thumbs", "thumbnails"}) {
            JSONArray arr = img.optJSONArray(k);
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                Object o = arr.opt(i);
                if (o instanceof JSONObject) {
                    JSONObject jo = (JSONObject) o;
                    String u = firstUrl(jo.optJSONArray("url_list"));
                    if (u.isEmpty()) u = clean(jo.optString("url", ""));
                    addNoteUrl(r, u);
                } else {
                    addNoteUrl(r, clean(arr.optString(i, "")));
                }
            }
        }
        JSONObject video = img.optJSONObject("video");
        if (video != null) {
            JSONObject pa = video.optJSONObject("play_addr");
            String raw = firstUrl(pa == null ? null : pa.optJSONArray("url_list"));
            if (isAudioLike(raw)) {
                String da = directAudioFromPlayAddr(pa);
                if (!da.isEmpty() && (r.musicUrl == null || r.musicUrl.isEmpty())) r.musicUrl = da;
                return;
            }
            String u = clean(raw);
            if (!u.isEmpty() && !hasUrl(r.videos, u)) r.videos.add(new Quality("实况动图", u));
        }
    }

    private static void addNoteUrl(Result r, String u) {
        if (u == null || u.isEmpty()) return;
        if (u.matches("(?i).*\\.mp4(\\?.*)?")) {
            if (!hasUrl(r.videos, u)) r.videos.add(new Quality("实况动图", u));
        } else if (isGif(u)) {
            if (!r.gifs.contains(u)) r.gifs.add(u);
        } else if (!r.images.contains(u)) {
            r.images.add(u);
        }
    }

    private static String firstUrl(JSONArray arr) {
        if (arr == null) return "";
        for (int i = 0; i < arr.length(); i++) {
            String u = arr.optString(i, "");
            if (validUrl(u)) return u;
        }
        return "";
    }

    /** 去水印：playwm → play，并尽量要求 watermark=0；同时堵掉 JSON null 被解析成字符串 "null" 的情况 */
    public static String clean(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (!validUrl(u)) return "";
        u = u.replace("/playwm/", "/play/").replace("playwm", "play");
        u = u.replace("watermark=1", "watermark=0");
        return u;
    }

    /** 仅保留合法 http(s) 直链；"null"/"nil"/"undefined"/相对路径一律视为空 */
    private static boolean validUrl(String u) {
        if (u == null) return false;
        String s = u.trim();
        if (s.isEmpty()) return false;
        String low = s.toLowerCase(Locale.ROOT);
        if (low.equals("null") || low.equals("nil") || low.equals("undefined")) return false;
        return s.startsWith("http://") || s.startsWith("https://");
    }

    // ===================== 第三方接口 =====================

    private static Result fromBugpk(String link) throws Exception {
        JSONObject j = new JSONObject(get("https://api.bugpk.com/api/douyin?url="
                + URLEncoder.encode(link, "UTF-8")));
        if (j.optInt("code") != 200) return null;
        JSONObject d = j.optJSONObject("data");
        if (d == null) {
            // 个别返回把 data 包成数组：取第一个对象
            JSONArray arr = j.optJSONArray("data");
            if (arr != null && arr.length() > 0) d = arr.optJSONObject(0);
        }
        if (d == null) return null;
        Result r = new Result();
        r.title = d.optString("title", "抖音视频").trim();
        if (r.title.isEmpty()) r.title = d.optString("desc", "");
        if (r.title.isEmpty()) r.title = "抖音视频";
        r.cover = d.optString("cover", "");

        JSONObject author = d.optJSONObject("author");
        if (author != null) r.author = author.optString("nickname", author.optString("name", ""));

        readMusic(d.optJSONObject("music"), r);
        JSONObject extra = d.optJSONObject("extra");
        if (extra != null) r.durationMs = extra.optLong("duration_ms", 0);
        if (r.durationMs == 0) r.durationMs = (long) (d.optDouble("duration", 0) * 1000);

        // 图集
        JSONArray images = d.optJSONArray("images");
        if (images != null) {
            for (int i = 0; i < images.length(); i++) {
                JSONObject img = images.optJSONObject(i);
                String u = firstUrl(img == null ? null : img.optJSONArray("url_list"));
                if (u.isEmpty()) u = clean(img == null ? "" : img.optString("url", ""));
                if (!u.isEmpty()) addNoteUrl(r, u);
            }
        }

        // 原画地址（兼容几种常见字段名）
        String url = clean(d.optString("url", ""));
        if (url.isEmpty()) url = clean(d.optString("video_url", ""));
        if (url.isEmpty()) url = clean(d.optString("play_url", ""));
        if (url.isEmpty()) url = clean(d.optString("play_addr", ""));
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
        if (r.videos.isEmpty() && r.images.isEmpty() && r.gifs.isEmpty()) return null;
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
        if (r.videos.isEmpty() && r.images.isEmpty() && r.gifs.isEmpty()) return null;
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
            if (music != null) readMusic(music, r);
            JSONObject muisic = jo.optJSONObject("muisic");
            if (muisic != null) readMusic(muisic, r);
            if (r.musicUrl == null || r.musicUrl.isEmpty()) {
                for (String mk : new String[]{"muisic", "music_url", "musicUrl", "bgm", "bgm_url"}) {
                    Object mv = jo.opt(mk);
                    if (mv instanceof String) {
                        String mu = clean((String) mv);
                        if (!mu.isEmpty() && isMusicUrl(mu)) {
                            r.musicUrl = mu;
                            break;
                        }
                    }
                }
            }
            for (String k : new String[]{"url", "play_url", "play_addr", "video_url", "playAddr"}) {
                addVideo(r, jo.optString(k, ""));
            }
            JSONArray imgs = jo.optJSONArray("images");
            if (imgs != null) {
                for (int i = 0; i < imgs.length(); i++) {
                    Object io = imgs.opt(i);
                    if (io instanceof JSONObject) {
                        JSONObject ijo = (JSONObject) io;
                        String u = firstUrl(ijo.optJSONArray("url_list"));
                        if (u.isEmpty()) u = clean(ijo.optString("url", ""));
                        addNoteUrl(r, u);
                    } else {
                        addNoteUrl(r, clean(imgs.optString(i, "")));
                    }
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
        // 配乐直链（ies-music / .mp3 / .m4a / .aac ...）
        if ((r.musicUrl == null || r.musicUrl.isEmpty()) && isMusicUrl(u)) {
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
