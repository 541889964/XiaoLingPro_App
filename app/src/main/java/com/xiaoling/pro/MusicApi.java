package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * 酷我接口封装，链路与 9178.py 完全一致：
 * 搜索 search.kuwo.cn/r.s → 播放地址 nmobi.kuwo.cn/mobi.s（DES 签名，48k AAC）。
 * 只有在 mobi 拿不到时才退 antiserver。
 */
public class MusicApi {

    /** 最近一次成功取词的来源，界面上会显示出来 */
    public static volatile String lastSource = "";

    private static final okhttp3.OkHttpClient HTTP = new okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    public static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";

    /** 搜索：返回 {rid, 歌名, 歌手} */
    public static List<String[]> search(String kw) throws Exception {
        return search(kw, 0);
    }

    /** 分页搜索：pn=页码（每页 30 首），翻页就能一直往下加载 */
    public static List<String[]> search(String kw, int page) throws Exception {
        String base = RemoteConfig.music("search", "https://search.kuwo.cn/r.s");
        String api = base + "?all=" + URLEncoder.encode(kw, "UTF-8")
                + "&ft=music&client=kt&mobi=1&vipver=1&pn=" + Math.max(page, 0)
                + "&rn=30&rformat=json&encoding=utf8";
        String body = get(api);

        JSONArray arr = null;
        try {
            arr = new JSONObject(body).optJSONArray("abslist");
        } catch (Exception ignore) {
            try {
                arr = new JSONObject(body.replace('\'', '"')).optJSONArray("abslist");
            } catch (Exception ignored) {
            }
        }

        List<String[]> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String rid = o.optString("MUSICRID").replace("MUSIC_", "");
            if (rid.isEmpty()) continue;
            list.add(new String[]{rid, clean(o.optString("NAME")), clean(o.optString("ARTIST"))});
        }
        return list;
    }

    public static String resolve(String rid) throws Exception {
        return resolve(rid, 48);
    }

    /** 一条解析出来的音源（带着实际格式与码率，下载时按它定扩展名） */
    public static final class Stream {
        public final String url;
        public final String format;   // flac / mp3 / aac
        public final int kbps;        // 实际拿到的码率（不是请求的档位）

        Stream(String url, String format, int kbps) {
            this.url = url;
            this.format = format == null ? "" : format.toLowerCase();
            this.kbps = kbps;
        }

        public String ext() {
            if ("flac".equals(format)) return ".flac";
            if ("aac".equals(format) || "m4a".equals(format)) return ".m4a";
            return ".mp3";
        }

        public String mime() {
            if ("flac".equals(format)) return "audio/flac";
            if ("aac".equals(format) || "m4a".equals(format)) return "audio/mp4";
            return "audio/mpeg";
        }
    }

    /** 按音质偏好拿播放直链（只要链接时用这个） */
    public static String resolve(String rid, int br) throws Exception {
        return resolveStream(rid, br).url;
    }

    /**
     * 按音质偏好拿一个「保真」的音源。
     *
     * 「音质不协调」的根子就在 nmobi 的返回值里（终端逐档实测过）：
     *  - 拿不到的档位它不报错，而是回 bitrate=1 的一个 ~77KB 残片（mp3），实测请求 320/128/flac
     *    都有相当概率中招；以前只要 bitrate != "0" 就当成功，播放器把残片当歌放，音质当然不对；
     *  - 未登录请求 320k mp3，它实际给 128k（真文件）；而 br=2000&format=flac 能拿到真无损 fLaC
     *    （55MB，文件头 fLaC，Content-Type audio/x-flac），以前根本没试过这一档；
     *  - 有的歌 128 档中招、但用 320 档去请求反而回真 128k。
     * 现在按候选表逐个试：每次校验返回的 bitrate/format，残片直接丢弃并重试同一档，再不行换下一档。
     */
    public static Stream resolveStream(String rid, int br) throws Exception {
        // {请求 br, format, 最低可接受 kbps}
        List<String[]> plan = new ArrayList<>();
        if (br >= 320) plan.add(new String[]{"2000", "flac", "600"});
        if (br >= 96) {
            plan.add(new String[]{"128", "mp3", "96"});
            plan.add(new String[]{"320", "mp3", "96"});   // 未登录时 320 档回真 128
        }
        plan.add(new String[]{"48", "aac", "32"});
        if (br < 96) plan.add(new String[]{"128", "mp3", "96"});

        int tries = 0;
        for (String[] step : plan) {
            int wantBr = Integer.parseInt(step[0]);
            int minKbps = Integer.parseInt(step[2]);
            for (int attempt = 0; attempt < 2 && tries < 7; attempt++) {
                tries++;
                Stream s = mobi(rid, wantBr, step[1], minKbps);
                if (s != null) return s;
            }
        }

        // 兜底：老接口（部分歌只有它会回直链）
        String u = anti(rid, "mp3");
        if (u != null) return new Stream(u, urlFormat(u, "mp3"), 0);
        u = anti(rid, "aac");
        if (u != null) return new Stream(u, "aac", 0);
        throw new Exception("这首歌没有可用音源");
    }

    private static String urlFormat(String u, String fallback) {
        String l = u == null ? "" : u.toLowerCase();
        if (l.contains("flac")) return "flac";
        if (l.contains("format$aac") || l.contains("format=aac") || l.endsWith(".m4a") || l.endsWith(".aac")) return "aac";
        if (l.contains("format$mp3") || l.contains(".mp3")) return "mp3";
        return fallback;
    }

    /** nmobi 加密接口：只返回过了码率校验的直链，残片 / 降级档一律返回 null */
    private static Stream mobi(String rid, int br, String fmt, int minKbps) {
        HttpURLConnection c = null;
        try {
            String api = KuwoDes.mobiUrl(rid, br, fmt);
            c = (HttpURLConnection) new URL(api).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            String body = read(c);

            String url = null;
            String bitrate = "0";
            String rfmt = "";
            for (String line : body.split("\n")) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim();
                String v = line.substring(i + 1).trim();
                if ("url".equals(k)) url = v;
                else if ("bitrate".equals(k)) bitrate = v;
                else if ("format".equals(k)) rfmt = v;
            }
            if (url == null || !url.startsWith("http")) return null;
            int kbps;
            try {
                kbps = Integer.parseInt(bitrate.trim());
            } catch (Exception e) {
                return null;
            }
            // bitrate=1 是残片（实测 77KB），0 是失败，低于该档下限的是降级
            if (kbps < Math.max(32, minKbps)) return null;
            String f = rfmt.isEmpty() ? fmt : rfmt.toLowerCase();
            if ("flac".equalsIgnoreCase(fmt) && !"flac".equals(f)) return null;
            return new Stream(url, f, kbps);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }

    private static String anti(String rid, String fmt) {
        HttpURLConnection c = null;
        try {
            String base = RemoteConfig.music("anti", "http://antiserver.kuwo.cn/anti.s");
            String api = base + "?type=convert_url&format=" + fmt
                    + "&response=url&rid=MUSIC_" + rid;
            c = (HttpURLConnection) new URL(api).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                if (loc != null && loc.startsWith("http")) return loc;
            }
            String body = read(c);
            body = body == null ? "" : body.trim();
            if (body.startsWith("http")) return body;
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }


    /** 专辑封面（500px） */
    public static String cover(String rid) {
        HttpURLConnection c = null;
        try {
            String base = RemoteConfig.music("cover", "http://artistpicserver.kuwo.cn/pic.web");
            String api = base + "?corp=kuwo&type=rid_pic"
                    + "&pictype=500&size=500&rid=" + rid;
            c = (HttpURLConnection) new URL(api).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            String body = read(c).trim();
            int i = body.indexOf("http");
            if (i >= 0) {
                body = body.substring(i).trim();
                int sp = body.indexOf(' ');
                if (sp > 0) body = body.substring(0, sp);
                return body;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }

    /** 这个接口只认特定 UA，换 UA 就报“音乐查询失败”，所以多试几个 */
    private static final String[] LYRIC_UAS = {
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36",
            "Mozilla/5.0 (Linux; Android 9; MI 8) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
    };

    private static final class WordCand {
        final String src;
        final List<String[]> lines;
        WordCand(String s, List<String[]> l) { src = s; lines = l; }
    }

    /**
     * 歌词取数：多源同时起跑，最后自动合成：
     * 1) 酷我 songinfoandlrc：播放器放的就是酷我这条音源，它的行级时间轴最贴音频（命中 ~50~150ms）；
     * 2) 酷狗 KRC：逐字时间最全最稳（实测 5/5 首都有逐字，~0.8s）；
     * 3) 网易云 YRC：有则作为第二份逐字底稿；4) 酷我同名其他版本 / lrclib 兜底。
     *
     * 自动对齐（不靠用户手动校时）：
     *  - 以「酷我原版行级 LRC」为底稿（拿不到才退到别的行级源，再没有才用原生逐字源）；
     *  - 把 KRC/YRC 的逐字时间按文本逐行移植到底稿上：时间轴用酷我自己的行首时间，
     *    每个字的相对起止时间来自 KRC/YRC，所以既跟当前音源对齐，又有逐字染色；
     *  - 多份逐字源都拿到时，选「能对齐移植的行数最多」的那一份；移植覆盖太少就直接用完整原生逐字源，
     *    不把整首歌词带偏。用户手动校时仍保留，但只是最后兜底，不再是必需步骤。
     */
    public static List<String[]> lyrics(final String rid, final String name, String artist) {
        final List<String[]> empty = new ArrayList<>();
        // 本地曲的 rid 是 local:///content/file，不是线上歌曲 ID，不能拿去走 rid 直连
        final boolean hasRid = rid != null && !rid.isEmpty() && !LocalMusic.isLocal(rid);
        final boolean hasName = name != null && !name.trim().isEmpty();
        // “本地”只是占位艺术家，不能参与歌词检索，避免错配
        final String ar = (artist == null || artist.trim().isEmpty() || "本地".equals(artist.trim()))
                ? "" : artist.trim();
        if (!hasRid && !hasName) return empty;

        final java.util.concurrent.ArrayBlockingQueue<List<String[]>> box =
                new java.util.concurrent.ArrayBlockingQueue<>(4);
        // 酷我原版歌词单独留一份：我们放的就是酷我直链，同一版本的歌词时间轴才严丝合缝
        final java.util.concurrent.ArrayBlockingQueue<List<String[]>> kwBox =
                new java.util.concurrent.ArrayBlockingQueue<>(4);
        final java.util.concurrent.atomic.AtomicReference<String> winSrc =
                new java.util.concurrent.atomic.AtomicReference<>("");
        final java.util.concurrent.atomic.AtomicBoolean won =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        // 酷狗 KRC / 网易云 YRC 两份逐字候选都收集起来，最后挑对齐覆盖最好的移植到底稿上
        final List<WordCand> wordCands = java.util.Collections.synchronizedList(new ArrayList<WordCand>());
        final java.util.concurrent.CountDownLatch wordDone = new java.util.concurrent.CountDownLatch(2);

        if (hasRid) {
            Thread t = new Thread(() -> {
                // 不因别家先赢就停：酷我原版 LRC 是自动对齐的底稿，即使别家先到了也继续抢到为止
                for (int round = 0; round < 3; round++) {
                    List<String[]> r = race(rid, 5, 1100);
                    if (r != null && !r.isEmpty()) {
                        kwBox.offer(r);
                        if (won.compareAndSet(false, true)) {
                            winSrc.set("酷我");
                            box.offer(r);
                        }
                        return;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        if (hasName) {
            Thread t = new Thread(() -> {
                try {
                    List<String[]> r = kugou(name, ar);
                    if (r != null && hasWords(r)) wordCands.add(new WordCand("酷狗", r));
                    if (r != null && !r.isEmpty()) {
                        if (won.compareAndSet(false, true)) {
                            winSrc.set("酷狗");
                            box.offer(r);
                        }
                    }
                } finally {
                    wordDone.countDown();
                }
            });
            t.setDaemon(true);
            t.start();

            Thread t2 = new Thread(() -> {
                try {
                    List<String[]> r = netease(name, ar);
                    if (r != null && hasWords(r)) wordCands.add(new WordCand("网易云", r));
                    if (r != null && !r.isEmpty()) {
                        if (won.compareAndSet(false, true)) {
                            winSrc.set("网易云");
                            box.offer(r);
                        }
                    }
                } finally {
                    wordDone.countDown();
                }
            });
            t2.setDaemon(true);
            t2.start();

            Thread tv = new Thread(() -> {
                List<String[]> r = kuwoVariants(name, ar, rid);
                if (r != null && !r.isEmpty()) {
                    if (won.compareAndSet(false, true)) {
                        winSrc.set("酷我(其他版本)");
                        box.offer(r);
                    }
                }
            });
            tv.setDaemon(true);
            tv.start();

            Thread t3 = new Thread(() -> {
                List<String[]> r = lrclib(name, ar);
                if (r != null && !r.isEmpty()) {
                    if (won.compareAndSet(false, true)) {
                        winSrc.set("lrclib");
                        box.offer(r);
                    }
                }
            });
            t3.setDaemon(true);
            t3.start();
        }

        try {
            List<String[]> r = box.poll(12, java.util.concurrent.TimeUnit.SECONDS);
            if (r == null) return empty;
            String src = winSrc.get();
            // 酷我原版是当前音源本身：不管先赢的是不是 KRC/YRC，都给它最多 650ms 作为底稿。
            // 拿到后把逐字时间移植到酷我的行时间轴上，避免不同版本之间差半秒到几秒。
            if (hasRid && !"酷我".equals(src)) {
                try {
                    List<String[]> k = kwBox.poll(650, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (k != null && !k.isEmpty()) {
                        r = k;
                        src = "酷我";
                        winSrc.set("酷我");
                    }
                } catch (Exception ignored) {
                }
            }
            // 底稿没有逐字时间：等 KRC / YRC 两份逐字源（最多 1.5s；有结果后给另一份 220ms 收尾）。
            if (!hasWords(r) && hasName) {
                awaitWordCands(wordCands, wordDone, 1500);
                List<WordCand> snapshot;
                synchronized (wordCands) {
                    snapshot = new ArrayList<>(wordCands);
                }
                List<String[]> bestMerged = null;
                String bestMergeSrc = null;
                int bestCovered = -1;
                WordCand bestNative = null;
                int bestNativeWords = -1;
                for (WordCand wc : snapshot) {
                    if (wc == null || wc.lines == null || !hasWords(wc.lines)) continue;
                    int nw = countWordLines(wc.lines);
                    if (nw > bestNativeWords) {
                        bestNativeWords = nw;
                        bestNative = wc;
                    }
                    List<String[]> merged = transplantWords(r, wc.lines);
                    int cov = countWordLines(merged);
                    if (merged != null && cov > bestCovered) {
                        bestCovered = cov;
                        bestMerged = merged;
                        bestMergeSrc = wc.src;
                    }
                }
                // 移植覆盖至少一半的逐字行才用「底稿行时间 + 移植逐字」；否则用完整原生逐字源（也带逐字）
                if (bestMerged != null && bestCovered >= 2
                        && (bestNativeWords < 0 || bestCovered * 2 >= bestNativeWords)) {
                    r = bestMerged;
                    src = (src == null || src.isEmpty() ? "" : src + "·")
                            + (bestMergeSrc == null ? "逐字" : bestMergeSrc + "逐字");
                } else if (bestNative != null) {
                    r = bestNative.lines;
                    src = bestNative.src;
                }
            } else if (hasWords(r)) {
                // 底稿本身就是原生逐字源（例如没有酷我 LRC 时酷狗 KRC 先命中）：已经带完整逐字，直接用
            }
            if (src != null && !src.isEmpty()) lastSource = src;
            return r;
        } catch (Exception ignored) {
        }
        return empty;
    }

    /** 等逐字候选：全部结束立即返回；有一份结果后最多再等 220ms 看另一份，总上限 maxMs */
    private static void awaitWordCands(List<WordCand> cands, java.util.concurrent.CountDownLatch done, long maxMs) {
        long end = System.currentTimeMillis() + maxMs;
        long graceEnd = 0L;
        while (System.currentTimeMillis() < end) {
            int n;
            synchronized (cands) {
                n = cands.size();
            }
            if (n > 0) {
                if (done.getCount() == 0) return;
                if (graceEnd == 0L) graceEnd = System.currentTimeMillis() + 220;
                if (System.currentTimeMillis() >= graceEnd) return;
            } else if (done.getCount() == 0) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (Exception ignored) {
            }
        }
    }

    private static int countWordLines(List<String[]> r) {
        if (r == null) return 0;
        int n = 0;
        for (String[] l : r) {
            if (l != null && l.length > 2 && l[2] != null && !l[2].isEmpty()) n++;
        }
        return n;
    }

    private static boolean hasWords(List<String[]> r) {
        return countWordLines(r) >= 2;
    }

    private static long numAt(String[] l) {
        try {
            return Long.parseLong(l[0]);
        } catch (Exception e) {
            return 0L;
        }
    }

    /** 对齐用 key：只留字母/数字/汉字，忽略空白、标点、全半角符号和大小写差异 */
    private static String alignKey(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(Character.toLowerCase(c));
        }
        return b.toString();
    }

    private static boolean alignChar(char c) {
        return Character.isLetterOrDigit(c);
    }

    /**
     * 把逐字时间按「可对齐字符」重新铺到 base 行上：
     * 两份歌词可能空格/标点不同（逐字数组长度=原文本长度），直接搬会因字数不等解码失败；
     * 这里逐字对齐后重建一份长度恰好等于 baseLine.length() 的逐字串，空格/标点沿用前一个字的时间。
     * 时间保持「相对本行行首」的偏移（KRC/YRC 解析后都是这个口径）。
     */
    private static String retimeWords(String wordText, String wordLine, String baseLine) {
        if (wordText == null || wordText.isEmpty() || wordLine == null || baseLine == null) return null;
        String[] parts = wordText.split(";");
        if (parts.length != wordLine.length()) return null;
        long[] st = new long[parts.length];
        long[] du = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            int c = parts[i].indexOf(',');
            if (c <= 0) return null;
            try {
                st[i] = Long.parseLong(parts[i].substring(0, c).trim());
                du[i] = Long.parseLong(parts[i].substring(c + 1).trim());
            } catch (Exception e) {
                return null;
            }
            if (st[i] < 0) st[i] = 0;
            if (du[i] < 0) du[i] = 0;
        }
        StringBuilder out = new StringBuilder(baseLine.length() * 9);
        int wi = 0;
        int outCount = 0;
        long lastS = 0, lastD = 0;
        boolean hasPrev = false;
        for (int i = 0; i < baseLine.length(); i++) {
            char bc = baseLine.charAt(i);
            long s0, d0;
            if (alignChar(bc)) {
                while (wi < wordLine.length() && !alignChar(wordLine.charAt(wi))) wi++;
                if (wi >= wordLine.length()
                        || Character.toLowerCase(wordLine.charAt(wi)) != Character.toLowerCase(bc)) {
                    return null;   // 可唱字符对不上，宁可不用这行逐字
                }
                s0 = st[wi];
                d0 = du[wi];
                lastS = s0;
                lastD = d0;
                hasPrev = true;
                wi++;
            } else {
                // 标点/空格：跟着前一个字一起亮，时长为 0（不改变演唱节奏）
                s0 = hasPrev ? lastS : 0;
                d0 = 0;
            }
            if (outCount > 0) out.append(';');
            out.append(s0).append(',').append(d0);
            outCount++;
        }
        // wordLine 里还剩可唱字符 → 多出来的字没法映射，整行放弃
        while (wi < wordLine.length() && !alignChar(wordLine.charAt(wi))) wi++;
        if (wi < wordLine.length()) return null;
        return out.toString();
    }

    /**
     * 把 withWords 里的逐字时间搬到 base 上：
     *  - 按顺序 + 去标点空白后的文本对齐，允许两边各有缺失行（窗口 16 行）；
     *  - 单行内按可唱字符逐字对齐，重新生成与 base 文本等长的逐字时间；
     *  - 行首时间轴始终用 base 自己的（酷我原版），所以不会把整首歌词带偏；
     *  - 至少成功移植 2 行才采用，否则返回 null 让调用方退回原生逐字源/行级估算。
     */
    private static List<String[]> transplantWords(List<String[]> base, List<String[]> withWords) {
        if (base == null || withWords == null) return null;
        int n = base.size(), m = withWords.size();
        if (n < 2 || m < 2) return null;
        String[] bk = new String[n];
        String[] wk = new String[m];
        for (int i = 0; i < n; i++) bk[i] = base.get(i) == null ? "" : alignKey(base.get(i)[1]);
        for (int i = 0; i < m; i++) wk[i] = withWords.get(i) == null ? "" : alignKey(withWords.get(i)[1]);
        int[] match = new int[n];
        java.util.Arrays.fill(match, -1);
        int bi = 0, wi = 0;
        while (bi < n && wi < m) {
            if (bk[bi].isEmpty()) { bi++; continue; }
            if (wk[wi].isEmpty()) { wi++; continue; }
            if (bk[bi].equals(wk[wi])) {
                match[bi] = wi;
                bi++;
                wi++;
                continue;
            }
            int wf = -1;
            for (int k = wi + 1; k < Math.min(m, wi + 16); k++) {
                if (bk[bi].equals(wk[k])) { wf = k; break; }
            }
            if (wf >= 0) { wi = wf; continue; }
            // 可能在 base 里多了一行（比如重复句/署名行），跳过 base 继续找
            int bf = -1;
            for (int k = bi + 1; k < Math.min(n, bi + 16); k++) {
                if (bk[k].equals(wk[wi])) { bf = k; break; }
            }
            if (bf >= 0) { bi = bf; continue; }
            bi++;
        }
        int moved = 0;
        List<String[]> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            String[] a = base.get(i);
            if (a == null) continue;
            String words = null;
            int j = match[i];
            if (j >= 0) {
                String[] b = withWords.get(j);
                if (b != null && b.length > 2 && b[2] != null && !b[2].isEmpty()) {
                    words = retimeWords(b[2], b[1], a[1]);
                    if (words != null) moved++;
                }
            }
            if (words == null && a.length > 2 && a[2] != null && !a[2].isEmpty()) words = a[2];
            if (words != null) out.add(new String[]{a[0], a[1], words});
            else out.add(new String[]{a[0], a[1]});
        }
        if (moved < 2) return null;
        return out;
    }

    /**
     * 酷我同名其他版本：同一首歌在酷我常有好几个 rid，
     * 当前这个没歌词不代表别的版本没有（“花海”“发如雪”都是这种）。
     * 拿搜索前 4 个同名版本挨个试，单次 50ms 左右，很便宜。
     */
    private static List<String[]> kuwoVariants(String name, String artist, String excludeRid) {
        List<String[]> out = new ArrayList<>();
        if (name == null || name.trim().isEmpty()) return out;
        try {
            String kw = name.trim() + (artist == null || artist.trim().isEmpty() ? "" : " " + artist.trim());
            String sbase = RemoteConfig.music("search", "https://search.kuwo.cn/r.s");
            String body = okhttp3Get(sbase + "?all=" + URLEncoder.encode(kw, "UTF-8")
                    + "&ft=music&client=kt&mobi=1&vipver=1&pn=0&rn=6&rformat=json&encoding=utf8");
            if (body == null) return out;
            JSONArray arr = null;
            try {
                arr = new JSONObject(body).optJSONArray("abslist");
            } catch (Exception e) {
                arr = new JSONObject(body.replace('\'', '"')).optJSONArray("abslist");
            }
            if (arr == null) return out;
            int tried = 0;
            for (int i = 0; i < arr.length() && tried < 4; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String rid = o.optString("MUSICRID", "").replace("MUSIC_", "");
                if (rid.isEmpty() || rid.equals(excludeRid)) continue;
                tried++;
                List<String[]> r = lyricsWith(rid, "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
                if (r != null && !r.isEmpty()) return r;
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 网易云：搜索拿 id（带 os=pc cookie 才不被风控）→ 取官方歌词（有 YRC 就用逐字，没有就用 LRC）。 */
    private static List<String[]> netease(String name, String artist) {
        List<String[]> out = new ArrayList<>();
        if (name == null || name.trim().isEmpty()) return out;
        try {
            String q = name.trim() + (artist == null || artist.trim().isEmpty() ? "" : " " + artist.trim());
            String body = okhttp3Get("https://music.163.com/api/search/get/web?s="
                    + URLEncoder.encode(q, "UTF-8") + "&type=1&limit=15&offset=0",
                    "https://music.163.com/", "os=pc; appver=2.0.2");
            if (body == null) return out;
            JSONObject res = new JSONObject(body).optJSONObject("result");
            JSONArray songs = res == null ? null : res.optJSONArray("songs");
            if (songs == null || songs.length() == 0) return out;
            // 以前只盲取前 2 个：搜索常把翻唱/钢琴版排前面（晴天、Shape of You 都踩过），
            // 真正带 YRC 的原版排在后面反而拿不到。现在先按歌名+歌手筛，再按匹配度排序取前 4 个。
            String nameKey = alignKey(name);
            String artistKey = alignKey(artist);
            List<Object[]> ranked = new ArrayList<>();
            for (int i = 0; i < songs.length(); i++) {
                JSONObject sg = songs.optJSONObject(i);
                if (sg == null) continue;
                long id = sg.optLong("id", 0);
                if (id == 0) continue;
                String sn = sg.optString("name", "");
                String sk = alignKey(sn);
                StringBuilder asb = new StringBuilder();
                JSONArray ars = sg.optJSONArray("artists");
                if (ars == null) ars = sg.optJSONArray("ar");
                if (ars != null) {
                    for (int j = 0; j < ars.length(); j++) {
                        JSONObject a = ars.optJSONObject(j);
                        if (a != null) asb.append(a.optString("name", ""));
                    }
                }
                String ak = alignKey(asb.toString());
                double sc = 0;
                if (!nameKey.isEmpty() && sk.equals(nameKey)) sc += 6;
                else if (!nameKey.isEmpty() && (sk.contains(nameKey) || nameKey.contains(sk))) sc += 2.5;
                else sc -= 5; // 歌名都对不上，不优先
                if (!artistKey.isEmpty() && !ak.isEmpty()) {
                    if (ak.equals(artistKey) || ak.contains(artistKey) || artistKey.contains(ak)) sc += 5;
                    else sc -= 2;
                }
                sc -= i * 0.05;
                ranked.add(new Object[]{id, sc, sg});
            }
            ranked.sort((a, b) -> Double.compare((Double) b[1], (Double) a[1]));
            int tries = Math.min(4, ranked.size());
            for (int r = 0; r < tries; r++) {
                // 歌名明显对不上的候选（得分很低）不浪费请求
                if ((Double) ranked.get(r)[1] < 2.0 && r > 0) break;
                long id = (Long) ranked.get(r)[0];
                JSONObject sg = (JSONObject) ranked.get(r)[2];
                String lyr = okhttp3Get("https://music.163.com/api/song/lyric?id=" + id
                        + "&lv=-1&kv=-1&tv=-1&yv=1", "https://music.163.com/", "os=pc; appver=2.0.2");
                if (lyr == null) continue;
                JSONObject j = new JSONObject(lyr);
                // 逐字歌词 yrc：每个字自带起止时间，最准
                JSONObject yrc = j.optJSONObject("yrc");
                if (yrc != null) {
                    List<String[]> yp = parseWordLyric(yrc.optString("lyric", ""), false);
                    if (yp.size() >= 2) return yp;
                }
                String txt = "";
                JSONObject lrc = j.optJSONObject("lrc");
                if (lrc != null) txt = lrc.optString("lyric", "");
                if (txt.trim().isEmpty()) {
                    JSONObject tl = j.optJSONObject("tlyric");
                    if (tl != null) txt = tl.optString("lyric", "");
                }
                if (txt.trim().isEmpty()) continue;
                List<String[]> parsed = new ArrayList<>();
                parseLrc(txt, parsed);
                if (!parsed.isEmpty()) return parsed;
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 酷狗 krc：搜歌拿 hash → 换 krc 候选 → 下载 base64 歌词文本。实测 20/20、均 0.55s */
    private static List<String[]> kugou(String name, String artist) {
        List<String[]> out = new ArrayList<>();
        String kw = name == null ? "" : name.trim();
        if (kw.isEmpty()) return out;
        if (artist != null && !artist.trim().isEmpty()) kw = kw + " " + artist.trim();
        try {
            String body = okhttp3Get("http://mobilecdn.kugou.com/api/v3/search/song?keyword="
                    + URLEncoder.encode(kw, "UTF-8") + "&page=1&pagesize=5&format=json");
            if (body == null) return out;
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            JSONArray infos = data == null ? null : data.optJSONArray("info");
            if (infos == null) return out;
            int tries = Math.min(3, infos.length());
            for (int i = 0; i < tries; i++) {
                JSONObject song = infos.optJSONObject(i);
                if (song == null) continue;
                String hash = song.optString("hash", "");
                int dur = song.optInt("duration", 0);
                if (hash.isEmpty()) continue;
                String body2 = okhttp3Get("http://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=&duration="
                        + dur + "&hash=" + hash);
                if (body2 == null) continue;
                JSONArray cands = new JSONObject(body2).optJSONArray("candidates");
                if (cands == null || cands.length() == 0) continue;
                int ct = Math.min(2, cands.length());
                for (int j = 0; j < ct; j++) {
                    JSONObject c = cands.optJSONObject(j);
                    if (c == null) continue;
                    String dlBase = "http://lyrics.kugou.com/download?ver=1&client=pc&id="
                            + c.optString("id") + "&accesskey=" + c.optString("accesskey");
                    // 先要逐字 krc（加密 + zlib 压缩）：解出来每个字都有起止时间
                    String krcBody = okhttp3Get(dlBase + "&fmt=krc&charset=utf8");
                    if (krcBody != null) {
                        try {
                            String b64k = new JSONObject(krcBody).optString("content", "");
                            if (!b64k.isEmpty()) {
                                String krcText = decodeKrc(b64k);
                                if (krcText != null && !krcText.isEmpty()) {
                                    List<String[]> kp = parseWordLyric(krcText, true);
                                    if (kp.size() >= 2) return kp;
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    String body3 = okhttp3Get(dlBase + "&fmt=lrc&charset=utf8");
                    if (body3 == null) continue;
                    String b64 = new JSONObject(body3).optString("content", "");
                    if (b64.isEmpty()) continue;
                    String txt;
                    try {
                        txt = new String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), "UTF-8");
                    } catch (Exception e) {
                        continue;
                    }
                    if (txt.trim().isEmpty()) continue;
                    List<String[]> parsed = new ArrayList<>();
                    parseLrc(txt, parsed);
                    if (!parsed.isEmpty()) return parsed;
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 并发竞速：n 个线程同时打同一个接口，先拿到有效歌词的赢 */
    private static List<String[]> race(final String rid, int n, long budgetMs) {
        final java.util.concurrent.atomic.AtomicReference<List<String[]>> win =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(n);
        for (int i = 0; i < n; i++) {
            final int idx = i;
            new Thread(() -> {
                try {
                    List<String[]> r = lyricsWith(rid, LYRIC_UAS[idx % LYRIC_UAS.length]);
                    if (r != null && !r.isEmpty()) win.compareAndSet(null, r);
                } catch (Exception ignored) {
                } finally {
                    latch.countDown();
                }
            }).start();
        }
        long end = System.currentTimeMillis() + budgetMs;
        while (win.get() == null && latch.getCount() > 0 && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(10);
            } catch (Exception ignored) {
            }
        }
        return win.get();
    }

    /** lrclib 公共歌词库兜底 */
    private static List<String[]> lrclib(String name, String artist) {
        for (int attempt = 0; attempt < 2; attempt++) {
            List<String[]> r = lrclibOnce(name, artist);
            if (r != null && !r.isEmpty()) return r;
            try {
                Thread.sleep(150);
            } catch (Exception ignored) {
            }
        }
        return new ArrayList<>();
    }

    private static List<String[]> lrclibOnce(String name, String artist) {
        List<String[]> out = new ArrayList<>();
        if (name == null || name.trim().isEmpty()) return out;
        try {
            String q = "https://lrclib.net/api/get?artist_name=" + URLEncoder.encode(
                    artist == null ? "" : artist.trim(), "UTF-8")
                    + "&track_name=" + URLEncoder.encode(name.trim(), "UTF-8");
            String body = okhttp3Get(q);
            if (body == null) return out;
            String sync = new JSONObject(body).optString("syncedLyrics", "");
            if (sync.isEmpty()) {
                // 换个宽松搜索再来一次
                String q2 = "https://lrclib.net/api/search?q=" + URLEncoder.encode(
                        name.trim() + " " + (artist == null ? "" : artist.trim()), "UTF-8");
                String b2 = okhttp3Get(q2);
                if (b2 != null) {
                    org.json.JSONArray arr = new org.json.JSONArray(b2);
                    for (int i = 0; i < arr.length(); i++) {
                        String c = arr.optJSONObject(i) == null ? "" :
                                arr.optJSONObject(i).optString("syncedLyrics", "");
                        if (!c.isEmpty()) {
                            sync = c;
                            break;
                        }
                    }
                }
            }
            if (!sync.isEmpty()) parseLrc(sync, out);
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String okhttp3Get(String url, String referer, String cookie) {
        try {
            okhttp3.Request.Builder b = new okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            if (referer != null) b.header("Referer", referer);
            if (cookie != null) b.header("Cookie", cookie);
            try (okhttp3.Response resp = HTTP.newCall(b.build()).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return null;
                return resp.body().string();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String okhttp3Get(String url) {
        try {
            okhttp3.Request req = new okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "XiaoLingPro/9.1 (Android)")
                    .build();
            try (okhttp3.Response resp = HTTP.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return null;
                return resp.body().string();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析标准 LRC 文本为 {毫秒, 文本} */
    /** 作词/作曲/编曲/制作人 这类头信息不是歌词，别让它占着一行 */
    private static final String META_WORDS = "作词|作曲|编曲|制作人|制作|发行|混音|母带|录音|监制|和声|"
            + "吉他|贝斯|鼓|弦乐|键盘|配唱|统筹|企划|出品|OP|SP|Lyrics|Composer|Arranger|Producer|"
            + "Mixed|Mastered|Written|Guitar|Bass|Drums|Strings|Keyboard|Recorded";

    private static boolean isMeta(String text) {
        return MusicMeta.isMetaLine(text);
    }

    /**
     * 解酷狗 KRC：base64 → 跳过 krc1 魔数 → 16 字节密钥 XOR → zlib 解压 → UTF-8 文本。
     *
     * 之前这里写成了「只异或魔数 4 字节 + 4 字节旧密钥」，实际线上 KRC 用的是 16 字节密钥
     * （40 47 61 77 5e 32 74 47 51 36 31 2d ce d2 6e 69），导致 zlib 解压必失败 → 静默退回
     * 无逐字时间的普通 LRC → 歌词只能按字数均速估算，逐字跟拍永远对不齐。
     */
    private static String decodeKrc(String b64) {
        try {
            byte[] data = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            if (data == null || data.length < 8) return null;
            if (data[0] == 'k' && data[1] == 'r' && data[2] == 'c' && data[3] == '1') {
                String s = inflateKrc(data, 4, true);
                if (s != null && !s.isEmpty()) return s;
                // 少数老歌的 krc 内容就是裸 zlib，不带 XOR，兜底再试一次
                return inflateKrc(data, 4, false);
            }
            String s = inflateKrc(data, 0, false);
            if (s != null && !s.isEmpty()) return s;
            return inflateKrc(data, 0, true);
        } catch (Exception e) {
            return null;
        }
    }

    private static String inflateKrc(byte[] src, int off, boolean xor) {
        if (src == null || src.length <= off) return null;
        try {
            byte[] key = {0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47,
                    0x51, 0x36, 0x31, 0x2d, (byte) 0xce, (byte) 0xd2, 0x6e, 0x69};
            byte[] body = new byte[src.length - off];
            for (int i = 0; i < body.length; i++) {
                byte b = src[off + i];
                body[i] = xor ? (byte) (b ^ key[i % key.length]) : b;
            }
            java.util.zip.Inflater inf = new java.util.zip.Inflater();
            inf.setInput(body);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int guard = 0;
            while (!inf.finished() && guard++ < 8192) {
                int n = inf.inflate(buf);
                if (n > 0) bos.write(buf, 0, n);
                else if (inf.needsInput() || inf.needsDictionary()) break;
            }
            inf.end();
            String out = new String(bos.toByteArray(), "UTF-8");
            return out.isEmpty() ? null : out;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 逐字歌词解析（KRC / YRC 同一套结构）：
     *   [行开始,行时长]<字偏移,字时长,0>字<(字偏移,字时长,0)字 ...
     * relative=true 表示字偏移相对行首（KRC）；false 表示绝对时间（YRC）。
     * 产出 {行开始ms, 文本, 逐字时间 "s,d;s,d;..."}，逐字时间给歌词染色用。
     */
    private static List<String[]> parseWordLyric(String text, boolean relative) {
        List<String[]> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        java.util.regex.Pattern headPat = java.util.regex.Pattern.compile("^\\[(\\d+),(\\d+)\\]");
        java.util.regex.Pattern kPat = java.util.regex.Pattern.compile("<(\\d+),(\\d+),(\\d+)>");
        java.util.regex.Pattern yPat = java.util.regex.Pattern.compile("\\((\\d+),(\\d+),(\\d+)\\)");
        java.util.regex.Pattern wp = relative ? kPat : yPat;
        String[] rows = text.split("\\r?\\n");
        for (String raw : rows) {
            String row = raw.trim();
            if (row.startsWith("\ufeff")) row = row.substring(1).trim();
            if (row.isEmpty()) continue;
            java.util.regex.Matcher hm = headPat.matcher(row);
            if (!hm.find()) continue;
            long lineStart;
            try {
                lineStart = Long.parseLong(hm.group(1));
            } catch (Exception e) {
                continue;
            }
            String rest = row.substring(hm.end());
            if (rest.isEmpty()) continue;
            java.util.regex.Matcher wm = wp.matcher(rest);
            java.util.List<int[]> spans = new ArrayList<>();
            java.util.List<long[]> times = new ArrayList<>();
            while (wm.find()) {
                spans.add(new int[]{wm.start(), wm.end()});
                try {
                    times.add(new long[]{Long.parseLong(wm.group(1)), Long.parseLong(wm.group(2))});
                } catch (Exception e) {
                    times.add(new long[]{0, 0});
                }
            }
            if (spans.isEmpty()) continue;
            StringBuilder sb = new StringBuilder();
            java.util.List<Long> st = new ArrayList<>();
            java.util.List<Long> du = new ArrayList<>();
            for (int k = 0; k < spans.size(); k++) {
                int segStart = spans.get(k)[1];
                int segEnd = k + 1 < spans.size() ? spans.get(k + 1)[0] : rest.length();
                if (segEnd < segStart) segEnd = segStart;
                String chunk = rest.substring(segStart, segEnd);
                if (chunk.isEmpty()) continue;
                long wStart = times.get(k)[0];
                long wDur = times.get(k)[1];
                if (!relative) wStart = wStart - lineStart;
                if (wStart < 0) wStart = 0;
                if (wDur < 0) wDur = 0;
                int chars = chunk.length();
                // 网易云 YRC 经常把空格粘在词的末尾（如「都 」），空格不能分走一半时长，
                // 否则「都」只亮一半就被下一字接上，看起来慢半拍；只把时长分给真正可见的字。
                int units = 0;
                for (int ci = 0; ci < chars; ci++) {
                    if (!Character.isWhitespace(chunk.charAt(ci))) units++;
                }
                if (units == 0) units = chars;
                int used = 0;
                for (int ci = 0; ci < chars; ci++) {
                    char ch = chunk.charAt(ci);
                    long cs, ce;
                    if (Character.isWhitespace(ch)) {
                        cs = wStart + (long) (wDur * (double) used / units);
                        ce = cs;
                    } else {
                        cs = wStart + (long) (wDur * (double) used / units);
                        ce = wStart + (long) (wDur * (double) (used + 1) / units);
                        used++;
                    }
                    sb.append(ch);
                    st.add(cs);
                    du.add(Math.max(0, ce - cs));
                }
            }
            String lineText = sb.toString();
            int lead = 0;
            while (lead < lineText.length() && Character.isWhitespace(lineText.charAt(lead))) lead++;
            int tail = lineText.length();
            while (tail > lead && Character.isWhitespace(lineText.charAt(tail - 1))) tail--;
            int len = tail - lead;
            if (len <= 0) continue;
            String trimmed = lineText.substring(lead, tail);
            if (isMeta(trimmed)) continue;
            long[] sa = new long[len];
            long[] da = new long[len];
            for (int i = 0; i < len; i++) {
                sa[i] = st.get(lead + i);
                da[i] = du.get(lead + i);
            }
            out.add(new String[]{String.valueOf(lineStart), trimmed, LyricTiming.encodeWords(sa, da)});
        }
        if (out.size() > 1) {
            out.sort((a, b) -> Long.compare(LyricTiming.timeOf(a), LyricTiming.timeOf(b)));
        }
        return out;
    }

    private static void parseLrc(String lrc, List<String[]> out) {
        if (lrc == null || lrc.isEmpty()) return;
        // [offset:+500] 表示时间戳整体偏移（单位毫秒），以前直接无视 → 整首歌词差一截
        long offset = 0;
        try {
            java.util.regex.Matcher om = java.util.regex.Pattern
                    .compile("\\[offset\\s*[:=]\\s*([+-]?\\d+)\\]", java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(lrc);
            if (om.find()) offset = Long.parseLong(om.group(1));
        } catch (Exception ignored) {
        }
        java.util.regex.Pattern tp = java.util.regex.Pattern
                .compile("\\[(\\d{1,3}):(\\d{1,2})(?:[\\.:](\\d{1,3}))?\\]");
        String[] rows = lrc.split("\r?\n");
        List<String[]> tmp = new ArrayList<>();
        for (String row : rows) {
            String line = row.trim();
            if (line.isEmpty()) continue;
            java.util.regex.Matcher tm = tp.matcher(line);
            List<Long> times = new ArrayList<>();
            int lastEnd = 0;
            while (tm.find()) {
                lastEnd = tm.end();
                try {
                    long min = Long.parseLong(tm.group(1));
                    long sec = Long.parseLong(tm.group(2));
                    long frac = 0;
                    String f = tm.group(3);
                    if (f != null) {
                        frac = Long.parseLong(f);
                        if (f.length() == 1) frac *= 100;
                        else if (f.length() == 2) frac *= 10;
                    }
                    long ms = min * 60000 + sec * 1000 + frac - offset;
                    if (ms >= 0) times.add(ms);
                } catch (Exception ignored) {
                }
            }
            if (times.isEmpty()) continue;
            String text = line.substring(lastEnd).trim();
            if (text.isEmpty()) continue;
            if (isMeta(text)) continue;
            for (long ms : times) tmp.add(new String[]{String.valueOf(ms), text});
        }
        // 多时间戳行（副歌复用）会把时间打乱，排一下序；顺便把同一时间的重复行去掉
        if (tmp.size() > 1) {
            tmp.sort((a, b) -> Long.compare(parseTimeSafe(a[0]), parseTimeSafe(b[0])));
        }
        String lastKey = "";
        for (String[] l : tmp) {
            String k = l[0] + "\t" + l[1];
            if (k.equals(lastKey)) continue;
            lastKey = k;
            out.add(l);
        }
    }

    private static long parseTimeSafe(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0;
        }
    }

    private static List<String[]> lyricsWith(String rid, String ua) {
        List<String[]> out = new ArrayList<>();
        // 极重要：这一路请求不能带 Accept 头，多带一个 Accept 服务器就回「音乐查询失败」。
        // OkHttp 默认会自己处理 gzip，且不会塞 Accept，正好合适。
        String[] hosts = {
                "http://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + rid
                        + "&httpsStatus=1&reqId=" + java.util.UUID.randomUUID(),
                "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + rid
                        + "&httpsStatus=1&reqId=" + java.util.UUID.randomUUID(),
        };
        for (String api : hosts) {
            try {
                okhttp3.Request req = new okhttp3.Request.Builder()
                        .url(api)
                        .header("User-Agent", ua)
                        // 实测 http://m.kuwo.cn/ 这个 Referer 会让部分歌（起风了/孤勇者）回 301 空歌词；
                        // https://www.kuwo.cn/ 搭配 http/https 两个 host 都能拿到完整 LRC。
                        .header("Referer", "https://www.kuwo.cn/")
                        .build();
                try (okhttp3.Response resp = HTTP.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) continue;
                    String body = resp.body().string();
                    JSONObject root = new JSONObject(body);
                    JSONObject data = root.optJSONObject("data");
                    if (data == null) continue;
                    JSONArray arr = data.optJSONArray("lrclist");
                    if (arr == null) continue;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String t = o.optString("time", "0");
                        String line = o.optString("lineLyric", "");
                        if (line == null || line.trim().isEmpty()) continue;
                        long ms = (long) (Double.parseDouble(t.isEmpty() ? "0" : t) * 1000);
                        out.add(new String[]{String.valueOf(ms), clean(line)});
                    }
                    if (!out.isEmpty()) return out;
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }


    private static String get(String api) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", UA);
        String s = read(c);
        c.disconnect();
        return s;
    }

    private static String read(HttpURLConnection c) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        String line;
        while ((line = r.readLine()) != null) sb.append(line).append('\n');
        r.close();
        return sb.toString();
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("&nbsp;", " ").replace("&amp;", "&").replace("\\u0026", "&").trim();
    }
}