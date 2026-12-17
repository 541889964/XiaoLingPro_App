package com.xiaoling.pro;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.MediaType;
import okhttp3.Response;

/**
 * 链接识曲：把抖音分享口令 / 短链解析成视频，抽出背景音乐，先跑音频指纹（网易云曲库），
 * 再结合抖音页面上的歌名线索去酷我曲库校验，两路结果融合后给出最终歌曲。
 *
 * 这个类只做后台工作，不碰界面；回调统一切回主线程。
 */
public class SongRecognize {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final String PROXY = "https://ncm-recognizer-proxy-0vx43g2d4hq2.foxrefire.deno.net/api";
    private static final int TARGET_RATE = 48000;
    private static final int WINDOW_SEC = 7; // 7.2s 窗口
    private static final int MAX_DECODE_SEC = 46;

    private static final Pattern URL_RE = Pattern.compile("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
    private static final Set<String> BAD_HINTS = new HashSet<>(Arrays.asList(
            "翻唱", "原创", "原唱", "神秋", "情侣日常", "日常", "音乐", "唱歌", "抖音", "热门", "推荐",
            "搞笑", "美女", "情感", "记录", "vlog", "合唱", "改编", "现场", "慢唱", "清唱", "弹唱",
            "女声", "男声", "完整版", "副歌", "高潮", "原声", "创作原声", "纯音乐", "卡点", "手势舞",
            "对口型", "萌宠", "舞蹈", "颜值", "生活", "分享", "日常vlog", "翻唱歌曲", "音乐推荐"));

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(22, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    public static class Candidate {
        public String title = "";
        public String artist = "";
        public String album = "";
        public String cover = "";
        public String rid = "";
        public String source = "";
        public String hint = "";
        public double offset = 0;

        boolean weird() {
            if (title == null || title.trim().isEmpty()) return true;
            String a = artist == null ? "" : artist;
            if (a.trim().isEmpty()) return true;
            if ("专属".equals(album)) return true;
            for (int i = 0; i < a.length(); i++) {
                char ch = a.charAt(i);
                if (ch == '\ufff4' || ch == '\ufffd' || ch == '\u200b' || ch == '\ufeff'
                        || ch == '\u115f' || ch == '\u1160' || ch == '\u3164' || ch == '\u2800'
                        || (ch < 0x20 && ch != ' ')) return true;
            }
            return false;
        }
    }

    public static class Outcome {
        public Candidate primary;
        public final List<Candidate> others = new ArrayList<>();
        public String desc = "";
        public String musicTitle = "";
        public String pageCover = "";
        public String error = "";
    }

    public interface Listener {
        void onStage(String stage);
        void onDone(Outcome out);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void recognize(Context ctx, String rawText, Listener cb) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            Outcome out = new Outcome();
            try {
                run(app, rawText == null ? "" : rawText, out, cb);
            } catch (Exception e) {
                out.error = friendly(e);
            }
            if (out.primary == null && (out.error == null || out.error.isEmpty())) {
                out.error = "没有识别出歌曲：音频指纹没命中，抖音文案里也没有可用的歌名线索。换一条音乐更完整的视频试试。";
            }
            final Outcome fo = out;
            MAIN.post(() -> cb.onDone(fo));
        }, "xl-song-recognize").start();
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) m = e.getClass().getSimpleName();
        if (m.contains("没找到链接") || m.contains("没识别到抖音")) return "没找到可用的抖音链接，把整段分享口令或短链粘贴进来";
        if (m.contains("没有音频")) return "这条视频里没有可提取的音频";
        if (m.contains("解析")) return m;
        if (m.contains("timeout") || m.contains("Failed to connect") || m.contains("Unable to resolve host"))
            return "网络不太稳，识别服务没连上，稍后再试";
        return "识别失败：" + m;
    }

    private static void stage(Listener cb, String s) {
        MAIN.post(() -> cb.onStage(s));
    }

    private static void run(Context ctx, String rawText, Outcome out, Listener cb) throws Exception {
        // 1) 找到链接并解析出抖音视频 id
        stage(cb, "正在解析抖音链接…");
        String link = firstUrl(rawText);
        if (link.isEmpty()) throw new Exception("没找到链接");
        String finalUrl = resolve(link);
        String videoId = extractVideoId(finalUrl);
        if (videoId.isEmpty()) videoId = extractVideoId(link);
        if (videoId.isEmpty()) {
            // 有些分享页本身带 HTML 跳转，把正文也扫一遍
            String body = getText(link);
            videoId = extractVideoId(body);
        }
        if (videoId.isEmpty()) throw new Exception("没识别到抖音视频，确认是抖音分享链接");

        // 2) 抓分享页并取文案 / 配乐 / 视频地址
        stage(cb, "正在获取视频与配乐信息…");
        String pageUrl = "https://www.iesdouyin.com/share/video/" + videoId + "/";
        JSONObject item = fetchItem(pageUrl);
        if (item == null) throw new Exception("抖音分享页解析失败，可能视频已删除或需要更新");
        out.desc = item.optString("desc", "");
        JSONObject music = item.optJSONObject("music");
        if (music != null) out.musicTitle = music.optString("title", "");

        JSONObject video = item.optJSONObject("video");
        String videoUrl = "";
        if (video != null) {
            JSONObject pa = video.optJSONObject("play_addr");
            if (pa != null) {
                String u = firstOf(pa.optJSONArray("url_list"));
                if (!u.isEmpty()) {
                    videoUrl = u.replace("/playwm/", "/play/");
                }
            }
            JSONObject cover = video.optJSONObject("cover");
            if (cover == null) cover = video.optJSONObject("origin_cover");
            if (cover != null) out.pageCover = firstOf(cover.optJSONArray("url_list"));
        }
        if (out.pageCover.isEmpty()) {
            JSONObject oc = item.optJSONObject("origin_cover");
            if (oc != null) out.pageCover = firstOf(oc.optJSONArray("url_list"));
        }
        String musicUrl = "";
        if (music != null) {
            JSONObject play = music.optJSONObject("play_url");
            if (play != null) musicUrl = firstOf(play.optJSONArray("url_list"));
        }
        String mediaUrl = !videoUrl.isEmpty() ? videoUrl : musicUrl;
        if (mediaUrl.isEmpty()) throw new Exception("页面里没有可提取的音频地址");

        // 3) 下载到缓存并解出 48k 单声道 PCM
        stage(cb, "正在提取背景音乐…");
        File f = new File(ctx.getCacheDir(), "xl_song_recognize.tmp");
        download(mediaUrl, f);

        // 4) 音频指纹：分段 7.2s 窗口上传，直到命中或试完
        List<Candidate> fps = new ArrayList<>();
        float[] pcm = decodePcm48k(f, MAX_DECODE_SEC);
        if (pcm == null || pcm.length < TARGET_RATE) throw new Exception("提取到的音频太短，识别不了");
        int win = (int) (TARGET_RATE * 7.2f);
        List<Integer> offsets = new ArrayList<>();
        if (pcm.length <= win) {
            offsets.add(0);
        } else {
            int span = pcm.length - win;
            offsets.add(0);
            offsets.add(span / 2);
            offsets.add(span);
            if (span >= TARGET_RATE * 12) offsets.add(span / 4);
            // 去重保持顺序
            LinkedHashSet<Integer> set = new LinkedHashSet<>(offsets);
            offsets = new ArrayList<>(set);
            if (offsets.size() > 4) offsets = new ArrayList<>(offsets.subList(0, 4));
        }
        for (int i = 0; i < offsets.size(); i++) {
            stage(cb, "正在听音识曲（" + (i + 1) + "/" + offsets.size() + " 段）…");
            float[] chunk = new float[win];
            int off = offsets.get(i);
            int copy = Math.min(win, pcm.length - off);
            System.arraycopy(pcm, off, chunk, 0, Math.max(0, copy));
            byte[] bytes = floatToLe(chunk);
            try {
                JSONArray arr = postFingerprint(bytes);
                if (arr != null && arr.length() > 0) {
                    Candidate c = fromFingerprint(arr.optJSONObject(0));
                    if (c != null && !c.title.isEmpty()
                            && !containsTitle(fps, c.title)) {
                        c.offset = off / 48000.0;
                        fps.add(c);
                    }
                    // 第一段稳定命中即可停止继续上传，省时间也省请求
                    if (!fps.isEmpty()) break;
                }
            } catch (Exception ignore) {
                // 单段失败继续下一段
            }
        }

        // 5) 抖音文案 / 配乐标题里的歌名候选，用酷我曲库校验
        stage(cb, "正在核对歌名线索…");
        Candidate meta = null;
        List<String> hints = extractHints(out.desc, out.musicTitle);
        for (String h : hints) {
            try {
                List<String[]> res = MusicApi.search(h);
                String[] hit = pickSearch(res, h, out);
                if (hit != null) {
                    Candidate c = new Candidate();
                    c.title = hit[1];
                    c.artist = hit[2];
                    c.rid = hit[0];
                    c.hint = h;
                    c.source = "抖音页面标注 + 酷我曲库";
                    meta = c;
                    break;
                }
            } catch (Exception ignore) {
            }
        }

        // 6) 融合：指纹结果若是乱码艺人 / 专辑「专属」这类搬运条目，而标注候选经曲库校验命中，就优先标注候选
        if (meta != null && (fps.isEmpty() || fps.get(0).weird())) {
            out.primary = meta;
            for (Candidate c : fps) if (!c.title.equals(meta.title)) out.others.add(c);
        } else if (!fps.isEmpty()) {
            out.primary = fps.get(0);
            if (meta != null && !meta.title.equals(fps.get(0).title)) out.others.add(meta);
            for (int i = 1; i < fps.size(); i++) {
                Candidate c = fps.get(i);
                boolean dup = c.title.equals(fps.get(0).title);
                for (Candidate o : out.others) if (o.title.equals(c.title)) dup = true;
                if (!dup) out.others.add(c);
            }
        } else if (meta != null) {
            out.primary = meta;
        }

        if (out.primary != null) {
            if (out.primary.artist == null || out.primary.artist.trim().isEmpty()
                    || out.primary.weird()) {
                // 展示层不要露出乱码；主结果尽量是正常信息，兜底显示
                if (out.primary.rid.isEmpty() && out.primary.weird()) out.primary.artist = "未知歌手";
            }
            if (out.primary.cover.isEmpty()) out.primary.cover = out.pageCover;
            // 若主结果来自指纹且没有酷我 rid，再按「歌名 歌手」搜一次，保证能直接播放
            if (out.primary.rid.isEmpty()) {
                try {
                    List<String[]> res = MusicApi.search(out.primary.title + " " + out.primary.artist);
                    String[] hit = pickSearch(res, out.primary.title, null);
                    if (hit != null) {
                        out.primary.rid = hit[0];
                        if (out.primary.artist.trim().isEmpty() || out.primary.artist.equals("未知歌手"))
                            out.primary.artist = hit[2];
                    }
                } catch (Exception ignore) {
                }
            }
        }
        try { f.delete(); } catch (Exception ignore) {}
    }

    // ── 链接 ──────────────────────────────────────────────

    public static String firstUrl(String text) {
        if (text == null) return "";
        Matcher m = URL_RE.matcher(text);
        if (!m.find()) return "";
        String u = m.group();
        while (u.endsWith(".") || u.endsWith(",") || u.endsWith("，") || u.endsWith("。")
                || u.endsWith(")") || u.endsWith("）")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private static String resolve(String url) {
        try {
            Request req = new Request.Builder().url(url).header("User-Agent", UA).build();
            try (Response r = HTTP.newCall(req).execute()) {
                return r.request().url().toString();
            }
        } catch (Exception e) {
            return url;
        }
    }

    private static String extractVideoId(String s) {
        if (s == null) return "";
        Matcher m = Pattern.compile("/(?:video|note)/(\\d{8,})").matcher(s);
        if (m.find()) return m.group(1);
        m = Pattern.compile("[?&](?:modal_id|vid|aweme_id|item_id)=(\\d{8,})").matcher(s);
        if (m.find()) return m.group(1);
        m = Pattern.compile("\"aweme_id\"\\s*:\\s*\"?(\\d{8,})").matcher(s);
        if (m.find()) return m.group(1);
        return "";
    }

    private static String getText(String url) throws Exception {
        Request req = new Request.Builder().url(url).header("User-Agent", UA).build();
        try (Response r = HTTP.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new Exception("网络请求失败 " + r.code());
            return r.body().string();
        }
    }

    private static JSONObject fetchItem(String pageUrl) throws Exception {
        String html = getText(pageUrl);
        JSONObject root = null;
        Matcher m = Pattern.compile("_ROUTER_DATA\\s*=\\s*(\\{.*?\\})\\s*</script>", Pattern.DOTALL).matcher(html);
        if (m.find()) {
            try { root = new JSONObject(m.group(1)); } catch (Exception ignore) {}
        }
        if (root == null) {
            int idx = html.indexOf("_ROUTER_DATA");
            if (idx >= 0) {
                int start = html.indexOf('{', idx);
                if (start >= 0) {
                    int end = scanBrace(html, start);
                    if (end > start) {
                        try { root = new JSONObject(html.substring(start, end + 1)); } catch (Exception ignore) {}
                    }
                }
            }
        }
        if (root == null) return null;
        JSONObject loader = root.optJSONObject("loaderData");
        if (loader == null) return null;
        JSONArray names = loader.names();
        if (names == null) return null;
        for (int i = 0; i < names.length(); i++) {
            JSONObject v = loader.optJSONObject(names.optString(i));
            if (v == null) continue;
            JSONObject info = v.optJSONObject("videoInfoRes");
            if (info == null) continue;
            JSONArray list = info.optJSONArray("item_list");
            if (list != null && list.length() > 0) {
                JSONObject it = list.optJSONObject(0);
                if (it != null) return it;
            }
        }
        return null;
    }

    private static int scanBrace(String s, int start) {
        int depth = 0;
        boolean str = false, esc = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (str) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') str = false;
            } else {
                if (c == '"') str = true;
                else if (c == '{') depth++;
                else if (c == '}') {
                    depth--;
                    if (depth == 0) return i;
                }
            }
        }
        return -1;
    }

    private static String firstOf(JSONArray a) {
        if (a == null) return "";
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "");
            if (!s.isEmpty()) return s;
        }
        return "";
    }

    // ── 下载与音频解码 ────────────────────────────────────

    private static void download(String url, File out) throws Exception {
        Request req = new Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Referer", "https://www.douyin.com/")
                .build();
        try (Response r = HTTP.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new Exception("下载音频失败 " + r.code());
            long total = 0;
            try (InputStream in = r.body().byteStream(); FileOutputStream fo = new FileOutputStream(out)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 90L * 1024 * 1024) throw new Exception("视频太大，已放弃");
                    fo.write(buf, 0, n);
                }
            }
            if (total < 4000) throw new Exception("下载到的音频为空");
        }
    }

    /** MediaExtractor + MediaCodec 解码任意音视频里的音轨，混成单声道并线性重采样到 48k */
    static float[] decodePcm48k(File file, int maxSec) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        int track = -1;
        MediaFormat fmt = null;
        try {
            ex.setDataSource(file.getAbsolutePath());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0 || fmt == null) throw new Exception("视频里没有音频");
            ex.selectTrack(track);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime == null) throw new Exception("视频里没有音频");
            int sampleRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            MediaCodec dec = MediaCodec.createDecoderByType(mime);
            dec.configure(fmt, null, null, 0);
            dec.start();

            float[] mono = new float[Math.max(sampleRate * 12, 65536)];
            int count = 0;
            int limit = Math.min(maxSec, 46) * sampleRate;
            boolean inputDone = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int idle = 0;
            while (idle < 80) {
                if (!inputDone) {
                    int inIdx = dec.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(inIdx);
                        if (ib != null) {
                            int size = ex.readSampleData(ib, 0);
                            if (size < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                dec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                                ex.advance();
                            }
                        }
                    }
                }
                int outIdx = dec.dequeueOutputBuffer(info, 8000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = Math.max(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    limit = Math.min(maxSec, 46) * sampleRate;
                    continue;
                }
                if (outIdx >= 0) {
                    idle = 0;
                    ByteBuffer ob = dec.getOutputBuffer(outIdx);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        int alloc = channels + 1;
                        int enc = AudioFormat.ENCODING_PCM_16BIT;
                        try {
                            MediaFormat of = dec.getOutputFormat();
                            if (of.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                enc = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                        } catch (Exception ignore) {}
                        if (enc == AudioFormat.ENCODING_PCM_FLOAT) {
                            FloatBuffer fb = ob.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                            int rem = fb.remaining();
                            int frames = rem / channels;
                            if (count + frames > mono.length) mono = grow(mono, count + frames);
                            for (int i = 0; i < frames; i++) {
                                float sum = 0;
                                for (int c = 0; c < channels; c++) sum += fb.get(i * channels + c);
                                mono[count++] = sum / channels;
                                if (count >= limit) break;
                            }
                        } else {
                            ShortBuffer sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                            int rem = sb.remaining();
                            int frames = rem / channels;
                            if (count + frames > mono.length) mono = grow(mono, count + frames);
                            for (int i = 0; i < frames; i++) {
                                float sum = 0;
                                for (int c = 0; c < channels; c++) sum += sb.get(i * channels + c) / 32768f;
                                mono[count++] = sum / channels;
                                if (count >= limit) break;
                            }
                        }
                    }
                    dec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                    if (count >= limit) break;
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    idle++;
                    if (inputDone) {
                        // 输入已结束，继续等最后几帧；超时也退出
                        if (idle % 10 == 0) {
                            try { Thread.sleep(10); } catch (InterruptedException ignored) {}
                        }
                    }
                }
            }
            try { dec.stop(); } catch (Exception ignore) {}
            dec.release();
            if (count < sampleRate) return new float[0];

            // 重采样到 48k
            if (sampleRate == TARGET_RATE) {
                float[] out = new float[count];
                System.arraycopy(mono, 0, out, 0, count);
                return out;
            }
            double step = sampleRate / (double) TARGET_RATE;
            int outLen = (int) (count / step);
            float[] out = new float[outLen];
            double pos = 0;
            for (int i = 0; i < outLen; i++) {
                int idx = (int) pos;
                double frac = pos - idx;
                float a = mono[Math.min(idx, count - 1)];
                float b = idx + 1 < count ? mono[idx + 1] : a;
                out[i] = (float) (a + (b - a) * frac);
                pos += step;
            }
            return out;
        } finally {
            try { ex.release(); } catch (Exception ignore) {}
        }
    }

    private static float[] grow(float[] a, int need) {
        int n = Math.max(need + 4096, a.length * 2);
        float[] b = new float[n];
        System.arraycopy(a, 0, b, 0, a.length);
        return b;
    }

    private static byte[] floatToLe(float[] f) {
        ByteBuffer bb = ByteBuffer.allocate(f.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        FloatBuffer fb = bb.asFloatBuffer();
        fb.put(f);
        return bb.array();
    }

    private static JSONArray postFingerprint(byte[] pcm) throws Exception {
        RequestBody body = RequestBody.create(pcm, MediaType.parse("application/octet-stream"));
        Request req = new Request.Builder().url(PROXY)
                .header("User-Agent", UA)
                .header("Origin", "https://music.163.com")
                .post(body).build();
        try (Response r = HTTP.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) return null;
            String txt = r.body().string().trim();
            if (!txt.startsWith("[")) return null;
            return new JSONArray(txt);
        }
    }

    private static Candidate fromFingerprint(JSONObject outer) {
        if (outer == null) return null;
        JSONObject song = outer.optJSONObject("song");
        if (song == null) return null;
        Candidate c = new Candidate();
        c.title = song.optString("name", "").trim();
        if (c.title.isEmpty()) return null;
        JSONArray arts = song.optJSONArray("artists");
        StringBuilder sb = new StringBuilder();
        if (arts != null) {
            for (int i = 0; i < arts.length(); i++) {
                JSONObject a = arts.optJSONObject(i);
                if (a == null) continue;
                String n = a.optString("name", "");
                if (sb.length() > 0) sb.append("、");
                sb.append(n);
            }
        }
        c.artist = sb.toString();
        JSONObject album = song.optJSONObject("album");
        if (album != null) {
            c.album = album.optString("name", "");
            c.cover = album.optString("picUrl", "");
        }
        if (c.cover.startsWith("http://")) c.cover = c.cover.replace("http://", "https://");
        c.source = "网易云音频指纹";
        return c;
    }

    // ── 歌名线索 + 酷我校验 ────────────────────────────────

    private static List<String> extractHints(String desc, String musicTitle) {
        List<String> out = new ArrayList<>();
        // 《歌名》优先
        if (desc != null) {
            Matcher m = Pattern.compile("《([^》]{1,18})》").matcher(desc);
            while (m.find()) addHint(out, m.group(1));
        }
        // 配乐标题不是「原声」时才当线索
        if (musicTitle != null && !musicTitle.contains("原声") && !musicTitle.startsWith("@"))
            addHint(out, musicTitle);
        // 话题标签
        if (desc != null) {
            Matcher m = Pattern.compile("#([^\\s#]+)").matcher(desc);
            while (m.find()) addHint(out, m.group(1));
            String head = desc.split("#")[0].trim();
            addHint(out, head);
        }
        return out;
    }

    private static void addHint(List<String> out, String raw) {
        if (raw == null) return;
        String s = raw.trim();
        while (s.startsWith("@") || s.startsWith("#")) s = s.substring(1);
        s = s.replaceAll("^[《「『\"'“”]+|[》」』\"'“”]+$", "").trim();
        if (s.length() < 2 || s.length() > 18) return;
        if (BAD_HINTS.contains(s)) return;
        if (s.contains("原声") || s.contains("创作")) return;
        if (s.matches("[0-9\\s:./-]+")) return;
        if (s.contains("#") || s.contains("\n")) return;
        if (!out.contains(s)) out.add(s);
    }

    private static String[] pickSearch(List<String[]> res, String hint, Outcome out) {
        if (res == null || res.isEmpty()) return null;
        String h = hint == null ? "" : hint.trim().toLowerCase(Locale.ROOT);
        // 1) 精确同名
        for (String[] x : res) {
            if (x.length < 3) continue;
            String name = x[1] == null ? "" : x[1].trim().toLowerCase(Locale.ROOT);
            if (name.equals(h)) return x;
        }
        // 2) 「歌名 - xxx」/「歌名（xxx）」
        for (String[] x : res) {
            if (x.length < 3) continue;
            String name = x[1] == null ? "" : x[1].trim().toLowerCase(Locale.ROOT);
            if (name.startsWith(h + "-") || name.startsWith(h + "（") || name.startsWith(h + "(")
                    || name.startsWith(h + " ") || name.startsWith(h + "《")) return x;
        }
        // 3) 包含且长度接近
        for (String[] x : res) {
            if (x.length < 3) continue;
            String name = x[1] == null ? "" : x[1].trim().toLowerCase(Locale.ROOT);
            if (name.contains(h) && name.length() <= h.length() + 8) return x;
        }
        return null;
    }

    private static boolean containsTitle(List<Candidate> list, String title) {
        for (Candidate c : list) if (c.title.equals(title)) return true;
        return false;
    }
}
