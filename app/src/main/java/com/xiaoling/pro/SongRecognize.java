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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 识曲引擎（链接 / 听歌 / 哼歌共用）：
 *  0) 汽水音乐官方曲目直连：抖音分享页的 music.mid 若能对上汽水曲库，直接拿官方歌名/歌手/封面
 *  1) AHA Music（ACRCloud）：/identify 听音识曲（score 0~100）、/humming 旋律识别（score 0~1）
 *  2) Shazam 听音识曲（内置纯 Java 签名）：中文歌名/歌手命中率高
 *  3) 网易云音频指纹：多段窗口投票，只作辅助/兜底，不再单段结果直接定输赢
 *  4) 抖音页面标注 + 酷狗 / 酷我双曲库：文案/话题/《》里的歌名候选，经两家曲库交叉校验
 *  5) SongFinder 多引擎聚合：免费聚合接口，前几家都没结果时交叉参考
 * 最后按歌名归一化投票融合，再用酷狗曲库校正标准歌名/歌手，最后回酷我曲库拿可播放的 rid。
 */
public class SongRecognize {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final String PROXY = "https://ncm-recognizer-proxy-0vx43g2d4hq2.foxrefire.deno.net/api";
    private static final String SONG_FINDER = "https://songfinder.dev/api/music/recognize";
    private static final int TARGET_RATE = 48000;
    private static final int MAX_DECODE_SEC = 46;

    private static final Pattern URL_RE = Pattern.compile("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
    private static final Set<String> BAD_HINTS = new HashSet<>(Arrays.asList(
            "翻唱", "原创", "原唱", "神秋", "情侣日常", "日常", "音乐", "唱歌", "抖音", "热门", "推荐",
            "搞笑", "美女", "情感", "记录", "vlog", "合唱", "改编", "现场", "慢唱", "清唱", "弹唱",
            "女声", "男声", "完整版", "副歌", "高潮", "原声", "创作原声", "纯音乐", "卡点", "手势舞",
            "对口型", "萌宠", "舞蹈", "颜值", "生活", "分享", "日常vlog", "翻唱歌曲", "音乐推荐", "歌词"));

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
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
        public int votes = 1;
        /** AHA /identify 为 0~100，/humming 为 0~1；其它引擎默认 0 */
        public double score = 0;
        /** 是否来自哼唱 / 旋律识别 */
        public boolean humming = false;
        /** 酷狗曲库已核验并回填标准歌名/歌手 */
        public boolean kgVerified = false;
        /** 是否来自酷狗听歌识曲 / 哼唱识曲接口 */
        public boolean kgHit = false;
        /** 酷狗识曲返回的 dist，越小越可信；普通候选为 9 */
        public double kgDist = 9;
        /** 汽水音乐 track id（如果由汽水直连命中） */
        public String qsId = "";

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
        /** 多引擎比对说明，展示在结果卡里 */
        public String evidence = "";
        /** 仅单一弱引擎命中时置 true，界面会提示仅供参考 */
        public boolean weak = false;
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
            } catch (Throwable t) {
                out.error = "识别失败：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            }
            if (out.primary == null && (out.error == null || out.error.isEmpty())) {
                out.error = "几家引擎都没认出来：视频可能是纯说话/环境音，或音乐太短。换一段音乐更完整的视频试试。";
            }
            final Outcome fo = out;
            MAIN.post(() -> cb.onDone(fo));
        }, "xl-song-recognize").start();
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isEmpty()) m = e.getClass().getSimpleName();
        if (m.contains("没找到链接") || m.contains("没识别到抖音")) return "没找到可用的抖音链接，把整段分享口令、短链或文章口令粘贴进来";
        if (m.contains("没有音频")) return "这条内容里没有可提取的音频";
        if (m.contains("解析")) return m;
        if (m.contains("口令")) return m;
        if (m.contains("timeout") || m.contains("Failed to connect") || m.contains("Unable to resolve host"))
            return "网络不太稳，识别服务没连上，稍后再试";
        return "识别失败：" + m;
    }

    private static void stage(Listener cb, String s) {
        MAIN.post(() -> cb.onStage(s));
    }

    private static void run(Context ctx, String rawText, Outcome out, Listener cb) throws Exception {
        // 1) 找到链接/新分享口令并解析出作品 id（视频、图集、长文章都支持）
        stage(cb, "正在解析抖音链接…");
        String link = firstUrl(rawText);
        String videoId = "";
        if (!link.isEmpty()) {
            String finalUrl = resolve(link);
            videoId = extractVideoId(finalUrl);
            if (videoId.isEmpty()) videoId = extractVideoId(link);
            if (videoId.isEmpty()) {
                String body = getText(link);
                videoId = extractVideoId(body);
            }
        }
        if (videoId.isEmpty()) {
            String token = DouyinParser.shareToken(rawText);
            if (!token.isEmpty()) {
                stage(cb, "正在解析抖音分享口令…");
                videoId = DouyinParser.resolveShareCode(token);
                if (videoId.isEmpty()) throw new Exception("抖音口令无效或已过期，重新复制一次分享内容");
            }
        }
        if (videoId.isEmpty()) throw new Exception("没识别到抖音视频，确认是抖音分享链接或口令");

        // 2) 先走官方匿名详情接口（图集/长文章直接给配乐直链与正确视频地址），失败再兜底分享页
        stage(cb, "正在获取视频与配乐信息…");
        JSONObject item = null;
        try { item = DouyinParser.detailItem(videoId); } catch (Exception ignore) {}
        if (item == null) item = fetchItem("https://www.iesdouyin.com/share/video/" + videoId + "/");
        if (item == null) item = fetchItem("https://www.iesdouyin.com/share/note/" + videoId + "/");
        if (item == null) throw new Exception("抖音分享页解析失败，可能视频已删除或需要更新");
        out.desc = item.optString("desc", "");
        JSONObject articleInfo = item.optJSONObject("article_info");
        if (articleInfo != null) {
            String at = articleInfo.optString("article_title", "").trim();
            if (!at.isEmpty()) out.desc = at + (out.desc.isEmpty() ? "" : "\n" + out.desc);
        }
        JSONObject music = item.optJSONObject("music");
        if (music != null) out.musicTitle = music.optString("title", "");

        // 2.5) 先对接汽水音乐：抖音分享页 music.mid 能对上官方曲目就直接用，搞不到再走其它接口
        if (music != null) {
            stage(cb, "先查汽水音乐官方曲目…");
            Candidate qs = null;
            try { qs = QishuiApi.lookup(music.optString("mid", "")); } catch (Exception ignore) {}
            if (qs != null) {
                List<String> qev = new ArrayList<>();
                qev.add("汽水音乐官方曲目直连命中");
                if (KuGouApi.canonicalize(qs)) qev.add("酷狗曲库已核验");
                qs.title = cleanDisplayTitle(qs.title);
                if (qs.cover.isEmpty()) {
                    JSONObject mc = music.optJSONObject("cover_hd");
                    if (mc == null) mc = music.optJSONObject("cover_large");
                    if (mc != null) qs.cover = firstOf(mc.optJSONArray("url_list"));
                }
                resolveRid(qs);
                if (qs.artist == null || qs.artist.trim().isEmpty()) qs.artist = "未知歌手";
                out.primary = qs;
                out.evidence = join(qev, " · ");
                return;
            }
        }

        JSONObject video = item.optJSONObject("video");
        String videoUrl = "";
        String directMusic = "";
        if (video != null) {
            JSONObject pa = video.optJSONObject("play_addr");
            if (pa != null) {
                videoUrl = DouyinParser.videoFromPlayAddr(pa);
                directMusic = DouyinParser.directAudioFromPlayAddr(pa);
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
            if (play != null) {
                String mu = DouyinParser.clean(firstOf(play.optJSONArray("url_list")));
                if (!mu.isEmpty()) musicUrl = mu;
                if (musicUrl.isEmpty()) {
                    String pu = DouyinParser.clean(play.optString("uri", ""));
                    if (DouyinParser.isMusicUrl(pu)) musicUrl = pu;
                }
                if (musicUrl.isEmpty()) {
                    String inner = DouyinParser.unwrapAudioUrl(play.optString("uri", ""));
                    if (!inner.isEmpty()) musicUrl = inner;
                }
            }
        }
        if (musicUrl.isEmpty()) musicUrl = directMusic;
        String mediaUrl = !videoUrl.isEmpty() ? videoUrl : musicUrl;
        if (mediaUrl.isEmpty()) throw new Exception("页面里没有可提取的音频地址");

        // 3) 只拉音频轨（稀疏文件）并解出 48k 单声道 PCM；个别机型读稀疏文件失败再整段下载兜底
        stage(cb, "正在提取背景音乐…");
        File f = new File(ctx.getCacheDir(), "xl_song_recognize.tmp");
        boolean sparse = false;
        float[] pcm = null;
        try {
            sparse = DouyinAudioFetcher.fetch(mediaUrl, f, new DouyinAudioFetcher.Stage() {
                @Override public void onStage(String stage) {
                    if (stage != null) SongRecognize.stage(cb, stage);
                }
            });
            pcm = decodePcm48k(f, MAX_DECODE_SEC);
        } catch (Exception first) {
            if (!sparse) throw first;
            try { f.delete(); } catch (Exception ignore) {}
            SongRecognize.stage(cb, "正在下载完整视频后重新提取…");
            DouyinAudioFetcher.fetchFull(mediaUrl, f, new DouyinAudioFetcher.Stage() {
                @Override public void onStage(String stage) {
                    if (stage != null) SongRecognize.stage(cb, stage);
                }
            });
            pcm = decodePcm48k(f, MAX_DECODE_SEC);
        } finally {
            try { f.delete(); } catch (Exception ignore) {}
        }
        if (pcm == null || pcm.length < TARGET_RATE * 3) throw new Exception("提取到的音频太短，识别不了");

        analyzePcm(pcm, out, cb);
    }

    /** 多引擎并行 + 融合：链接识曲与本地测试共用（pcm 为 48k 单声道 float）。 */
    static void analyzePcm(final float[] pcm, final Outcome out, final Listener cb) {

        // 4) 多引擎并行：AHA(ACRCloud) / Shazam / 网易云指纹 / 页面标注(酷狗+酷我) / SongFinder
        stage(cb, "多引擎听歌识曲：AHA/ACRCloud · Shazam · 网易云指纹 · 酷狗识曲 · 页面标注…");
        final short[] pcm16 = ShazamRecognize.resample16k(pcm);
        ExecutorService pool = Executors.newFixedThreadPool(7);
        Future<List<Candidate>> fAha = pool.submit(() -> {
            try {
                Candidate c = AhaRecognize.identify(pcm16, 2);
                List<Candidate> l = new ArrayList<>();
                if (c != null) l.add(c);
                return l;
            } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<Candidate>> fShazam = pool.submit(() -> {
            try { return ShazamRecognize.recognize(pcm, null); } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<Candidate>> fNetease = pool.submit(() -> {
            try { return recognizeNetease(pcm, cb); } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<Candidate>> fMeta = pool.submit(() -> {
            try { return recognizeMetadata(out, cb); } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<Candidate>> fSf = pool.submit(() -> {
            try { return recognizeSongFinder(pcm, cb); } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<Candidate>> fHum = pool.submit(() -> {
            try {
                Candidate c = AhaRecognize.humming(pcm16, 2);
                List<Candidate> l = new ArrayList<>();
                if (c != null) l.add(c);
                return l;
            } catch (Exception e) { return new ArrayList<>(); }
        });

        Future<List<Candidate>> fKm = pool.submit(() -> {
            try { return KuGouApi.recognize(pcm16); } catch (Exception e) { return new ArrayList<>(); }
        });

        List<Candidate> ahaList = safeGet(fAha, 11500);
        List<Candidate> shazamList = safeGet(fShazam, 10500);
        List<Candidate> netList = safeGet(fNetease, 9000);
        List<Candidate> metaList = safeGet(fMeta, 9000);
        List<Candidate> sfList = safeGet(fSf, 3500);
        List<Candidate> humList = safeGet(fHum, 11500);
        List<Candidate> kgList = safeGet(fKm, 9000);
        pool.shutdownNow();

        Candidate aha = firstUsable(ahaList);
        if (aha != null && aha.weird()) aha = null;
        Candidate hum = humList.isEmpty() ? null : humList.get(0);
        if (hum != null && (hum.score < 0.5 || hum.weird())) hum = null; // 低分旋律匹配不能当答案
        Candidate shazam = firstUsable(shazamList);
        Candidate sf = firstUsable(sfList);
        Candidate kgTop = firstUsable(kgList);
        if (kgTop != null && (kgTop.weird() || kgTop.kgDist > 0.62)) kgTop = null;
        Candidate meta = metaList.isEmpty() ? null : metaList.get(0);
        Candidate netTop = null;
        int netGood = 0, netTotal = 0;
        for (Candidate c : netList) {
            netTotal += c.votes;
            if (!c.weird()) netGood += c.votes;
            if (netTop == null && !c.weird()) netTop = c;
        }
        if (netTop == null && !netList.isEmpty()) netTop = netList.get(0);
        if (netGood == 0 && netTop != null) netGood = netTop.votes;

        // 5) 融合：先看高置信引擎是否互相印证，再看单引擎置信度，最后才用页面标注 / 弱兜底
        List<String> ev = new ArrayList<>();
        boolean netOk = netTop != null && !netTop.weird();
        boolean ahaShazam = aha != null && shazam != null && agree(aha.title, shazam.title);
        boolean ahaNet = aha != null && netOk && agree(aha.title, netTop.title);
        boolean shazamNet = shazam != null && netOk && agree(shazam.title, netTop.title);
        boolean metaShazam = meta != null && shazam != null && agree(meta.title, shazam.title);
        boolean metaAha = meta != null && aha != null && agree(meta.title, aha.title);
        boolean metaNet = meta != null && netOk && agree(meta.title, netTop.title);
        boolean sfShazam = sf != null && shazam != null && agree(sf.title, shazam.title);
        Candidate kgAha = KuGouApi.pickAgree(kgList, aha);
        Candidate kgShazam = KuGouApi.pickAgree(kgList, shazam);
        Candidate kgNet = KuGouApi.pickAgree(kgList, netTop);
        Candidate kgMeta = KuGouApi.pickAgree(kgList, meta);
        Candidate kgHum = KuGouApi.pickAgree(kgList, hum);
        Candidate kgSf = KuGouApi.pickAgree(kgList, sf);

        if (ahaShazam) {
            // 两家高置信引擎一致：尽量留中文歌名，图片/rid 互相补
            boolean pickShazam = hasCjk(shazam.title) || !hasCjk(aha.title);
            out.primary = pickShazam ? shazam : aha;
            Candidate alt = pickShazam ? aha : shazam;
            if (out.primary.rid.isEmpty()) out.primary.rid = alt.rid;
            if (out.primary.cover.isEmpty()) out.primary.cover = alt.cover;
            ev.add("Shazam + AHA/ACRCloud 双引擎一致" + (aha.score > 0 ? "（AHA " + fmtScore(aha.score) + "）" : ""));
            if (netOk && agree(out.primary.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (out.primary.cover.isEmpty()) out.primary.cover = netTop.cover;
            }
            if (meta != null && agree(out.primary.title, meta.title)) {
                ev.add("页面标注一致");
                if (out.primary.rid.isEmpty()) out.primary.rid = meta.rid;
            }
            if (sf != null && agree(out.primary.title, sf.title)) {
                ev.add("SongFinder 一致");
                if (out.primary.cover.isEmpty()) out.primary.cover = sf.cover;
            }
            Candidate kgHit = kgAha != null ? kgAha : kgShazam;
            if (kgHit != null) {
                ev.add("酷狗听歌识曲一致");
                if (out.primary.cover.isEmpty()) out.primary.cover = kgHit.cover;
                if (out.primary.album.isEmpty()) out.primary.album = kgHit.album;
            }
        } else if (shazam != null && shazamNet && !ahaShazam) {
            // Shazam + 网易云两票，比单 AHA 更稳
            out.primary = shazam;
            ev.add("Shazam + 网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
            if (aha != null) ev.add("AHA 给了不同结果，已降为参考");
            if (netOk && out.primary.cover.isEmpty()) out.primary.cover = netTop.cover;
            if (meta != null && agree(out.primary.title, meta.title)) ev.add("页面标注一致");
            if (kgShazam != null) {
                ev.add("酷狗听歌识曲一致");
                if (out.primary.cover.isEmpty()) out.primary.cover = kgShazam.cover;
            }
        } else if (shazam != null && kgShazam != null) {
            // Shazam + 酷狗听歌识曲两票：酷狗给中文标准名/歌手和封面，Shazam 补 rid
            out.primary = kgShazam;
            if (out.primary.cover.isEmpty() && shazam.cover != null) out.primary.cover = shazam.cover;
            if (out.primary.rid.isEmpty()) out.primary.rid = shazam.rid;
            ev.add("Shazam + 酷狗听歌识曲一致");
            if (aha != null) ev.add("AHA 给了不同结果，已降为参考");
            if (netOk && agree(out.primary.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (out.primary.cover.isEmpty()) out.primary.cover = netTop.cover;
            }
            if (meta != null && agree(out.primary.title, meta.title)) {
                ev.add("页面标注一致");
                if (out.primary.rid.isEmpty()) out.primary.rid = meta.rid;
            }
        } else if (aha != null && kgAha != null && aha.score >= 55) {
            // AHA + 酷狗双票：采用酷狗返回的中文标准歌名/歌手
            out.primary = kgAha;
            if (out.primary.cover.isEmpty() && aha.cover != null) out.primary.cover = aha.cover;
            if (out.primary.rid.isEmpty()) out.primary.rid = aha.rid;
            ev.add("AHA/ACRCloud + 酷狗听歌识曲一致（AHA " + fmtScore(aha.score) + "）");
            if (shazam != null) ev.add("Shazam 给了不同结果，已降为参考");
            if (meta != null && agree(out.primary.title, meta.title)) ev.add("页面标注一致");
            if (netOk && agree(out.primary.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (out.primary.cover.isEmpty()) out.primary.cover = netTop.cover;
            }
        } else if (aha != null && aha.score >= 70) {
            out.primary = aha;
            ev.add("AHA/ACRCloud 听音识曲命中（" + fmtScore(aha.score) + " 分）");
            if (shazam != null) ev.add("Shazam 给了不同结果，已降为参考");
            if (meta != null && agree(aha.title, meta.title)) ev.add("页面标注一致");
            if (netOk && agree(aha.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (aha.cover.isEmpty()) aha.cover = netTop.cover;
            }
            if (metaAha && aha.rid.isEmpty()) aha.rid = meta.rid;
        } else if (shazam != null) {
            out.primary = shazam;
            ev.add("Shazam 命中");
            if (aha != null) ev.add("AHA 给了不同结果，已降为参考");
            if (meta != null && agree(shazam.title, meta.title)) {
                ev.add("页面标注一致");
                if (shazam.rid.isEmpty()) shazam.rid = meta.rid;
            }
            if (netOk && agree(shazam.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (shazam.cover.isEmpty()) shazam.cover = netTop.cover;
            }
            if (sfShazam) {
                ev.add("SongFinder 一致");
                if (shazam.cover.isEmpty()) shazam.cover = sf.cover;
            }
        } else if (aha != null) {
            out.primary = aha;
            ev.add("AHA/ACRCloud 听音识曲命中（" + fmtScore(aha.score) + " 分）");
            if (meta != null && agree(aha.title, meta.title)) {
                ev.add("页面标注一致");
                if (aha.rid.isEmpty()) aha.rid = meta.rid;
            }
            if (netOk && agree(aha.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (aha.cover.isEmpty()) aha.cover = netTop.cover;
            }
        } else if (kgTop != null && kgTop.kgDist <= 0.62) {
            out.primary = kgTop;
            ev.add("酷狗听歌识曲命中（指纹相似度 " + fmtScore(kgTop.score) + " 分）");
            if (kgTop.kgDist > 0.52) out.weak = true;
            if (aha != null) ev.add("AHA 给了不同结果，已降为参考");
            if (shazam != null) ev.add("Shazam 给了不同结果，已降为参考");
            if (meta != null && agree(kgTop.title, meta.title)) {
                ev.add("页面标注一致");
                if (kgTop.rid.isEmpty()) kgTop.rid = meta.rid;
            }
            if (netOk && agree(kgTop.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (kgTop.cover.isEmpty()) kgTop.cover = netTop.cover;
            }
        } else if (hum != null && hum.score >= 0.6) {
            out.primary = hum;
            ev.add("AHA 旋律识别命中（置信度 " + Math.round(hum.score * 100) + "%）");
            if (meta != null && agree(hum.title, meta.title)) ev.add("页面标注一致");
            if (netOk && agree(hum.title, netTop.title)) ev.add("网易云指纹一致");
        } else if (sf != null) {
            out.primary = sf;
            ev.add("SongFinder 聚合命中");
            if (meta != null && agree(sf.title, meta.title)) ev.add("页面标注一致");
            if (netOk && agree(sf.title, netTop.title)) ev.add("网易云指纹一致");
            if (meta != null && agree(sf.title, meta.title) && sf.rid.isEmpty()) sf.rid = meta.rid;
        } else if (meta != null) {
            out.primary = meta;
            if (metaNet) {
                ev.add("页面标注 + 网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (meta.cover.isEmpty()) meta.cover = netTop.cover;
            } else {
                ev.add(meta.kgVerified ? "抖音页面标注命中，酷狗曲库已校验" : "抖音页面标注命中，酷我曲库已校验");
                if (netOk) ev.add("网易云指纹给了不同结果，已降为参考");
            }
        } else if (netTop != null) {
            out.primary = netTop;
            out.weak = true;
            ev.add("仅网易云指纹命中（" + Math.max(1, netGood) + "/" + Math.max(1, netTotal) + " 段）");
            ev.add("未获其它引擎确认，可能偏向翻唱/搬运版本");
        }

        if (out.primary != null) {
            Candidate p = out.primary;
            // 抖音音频大量是 DJ / Remix / 加速 / 降调版：只要有一路引擎明确标出了版本，就保留下来，
            // 后续酷狗标准名校验和酷我找 rid 都按这个版本优先，不再一律改回录音室原版。
            inheritRemix(p, aha);
            inheritRemix(p, shazam);
            inheritRemix(p, netTop);
            inheritRemix(p, kgTop);
            inheritRemix(p, kgAha);
            inheritRemix(p, kgShazam);
            inheritRemix(p, kgNet);
            inheritRemix(p, kgMeta);
            inheritRemix(p, hum);
            inheritRemix(p, sf);
            inheritRemix(p, meta);
            for (Candidate k : kgList) inheritRemix(p, k);
            for (Candidate n : netList) inheritRemix(p, n);
            p.title = cleanDisplayTitle(p.title);
            if (p.artist == null || p.artist.trim().isEmpty() || p.weird())
                p.artist = p.weird() ? "未知歌手" : p.artist;
            // 酷狗曲库校正标准歌名/歌手（例如把 AHA 的英文 Jay Chou 对回中文 周杰伦）
            if (KuGouApi.canonicalize(p)) {
                boolean has = false;
                for (String e : ev) if (e != null && e.contains("酷狗")) has = true;
                if (!has) ev.add("酷狗曲库已核验");
            }
            p.title = cleanDisplayTitle(p.title);
            if (p.rid.isEmpty() || p.weird()) resolveRid(p);
            if (p.artist == null || p.artist.trim().isEmpty() || p.weird())
                p.artist = p.weird() ? "未知歌手" : p.artist;
            if (p.cover.isEmpty() && meta != null && agree(p.title, meta.title)) p.cover = meta.cover;
            if (p.cover.isEmpty()) p.cover = out.pageCover;

            // 其它线索：来自各家、去重、不包含主结果
            LinkedHashMap<String, Candidate> otherMap = new LinkedHashMap<>();
            addOther(otherMap, shazam, p);
            addOther(otherMap, aha, p);
            addOther(otherMap, hum, p);
            addOther(otherMap, sf, p);
            addOther(otherMap, netTop, p);
            for (Candidate m : metaList) addOther(otherMap, m, p);
            for (Candidate n : netList) addOther(otherMap, n, p);
            for (Candidate k : kgList) addOther(otherMap, k, p);
            for (Candidate o : otherMap.values()) {
                if (out.others.size() >= 4) break;
                out.others.add(o);
            }
            if (!ev.isEmpty()) out.evidence = join(ev, " · ");
            else out.evidence = p.source == null ? "" : p.source;
        }
    }

    static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) return true;
        }
        return false;
    }

    private static String fmtScore(double score) {
        if (score >= 10) return String.valueOf(Math.round(score));
        return String.valueOf(Math.round(score * 100)) + "%";
    }

    private static void addOther(Map<String, Candidate> map, Candidate c, Candidate primary) {
        if (c == null || c.title == null || c.title.trim().isEmpty()) return;
        if (primary != null && (agree(c.title, primary.title))) return;
        String k = baseTitle(c.title) + "|" + c.source;
        if (!map.containsKey(k)) map.put(k, c);
    }

    private static Candidate firstUsable(List<Candidate> list) {
        if (list == null || list.isEmpty()) return null;
        for (Candidate c : list) if (c != null && !c.weird()) return c;
        return list.get(0);
    }

    private static List<Candidate> safeGet(Future<List<Candidate>> f, long ms) {
        try {
            return f.get(ms, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            try { f.cancel(true); } catch (Exception ignore) {}
            return new ArrayList<>();
        }
    }

    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }

    // ── 各识别引擎 ─────────────────────────────────────────

    /** 网易云音频指纹：多段窗口都问一遍，按「歌名+歌手」聚合投票，不再第一段命中就停 */
    static List<Candidate> recognizeNetease(float[] pcm, Listener cb) {
        List<Candidate> raw = new ArrayList<>();
        int win = (int) (TARGET_RATE * 7.2f);
        List<Integer> offsets = new ArrayList<>();
        if (pcm.length <= win) {
            offsets.add(0);
        } else {
            int span = pcm.length - win;
            offsets.add(0);
            offsets.add(span / 2);
            offsets.add(span);
            offsets.add(span / 4);
            LinkedHashSet<Integer> set = new LinkedHashSet<>(offsets);
            offsets = new ArrayList<>(set);
            if (offsets.size() > 4) offsets = new ArrayList<>(offsets.subList(0, 4));
        }
        for (int i = 0; i < offsets.size(); i++) {
            stage(cb, "网易云音频指纹比对（" + (i + 1) + "/" + offsets.size() + " 段）…");
            float[] chunk = new float[win];
            int off = offsets.get(i);
            int copy = Math.min(win, pcm.length - off);
            System.arraycopy(pcm, off, chunk, 0, Math.max(0, copy));
            try {
                JSONArray arr = postFingerprint(floatToLe(chunk));
                if (arr != null && arr.length() > 0) {
                    Candidate c = fromFingerprint(arr.optJSONObject(0));
                    if (c != null && !c.title.isEmpty()) {
                        c.offset = off / 48000.0;
                        raw.add(c);
                    }
                }
            } catch (Exception ignore) {}
        }
        // 聚合投票
        LinkedHashMap<String, Candidate> grouped = new LinkedHashMap<>();
        for (Candidate c : raw) {
            String key = baseTitle(c.title) + "|" + (c.artist == null ? "" : c.artist.trim().toLowerCase(Locale.ROOT));
            Candidate ex = grouped.get(key);
            if (ex == null) {
                c.votes = 1;
                grouped.put(key, c);
            } else {
                ex.votes++;
                if (ex.cover.isEmpty()) ex.cover = c.cover;
            }
        }
        List<Candidate> list = new ArrayList<>(grouped.values());
        Collections.sort(list, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                if (a.weird() != b.weird()) return a.weird() ? 1 : -1;
                if (a.votes != b.votes) return b.votes - a.votes;
                return 0;
            }
        });
        return list;
    }

    /** 抖音页面标注：从《》、配乐标题、话题标签、文案分段里提歌名，再去酷狗 + 酷我曲库交叉校验 */
    private static List<Candidate> recognizeMetadata(Outcome out, Listener cb) {
        List<Candidate> list = new ArrayList<>();
        stage(cb, "正在核对抖音页面歌名线索（酷狗 + 酷我曲库）…");
        List<String> hints = extractHints(out.desc, out.musicTitle);
        int tried = 0;
        for (String h : hints) {
            if (tried >= 7) break;
            tried++;
            try {
                Candidate c = resolveHint(h);
                if (c != null) {
                    boolean dup = false;
                    for (Candidate x : list) if (agree(x.title, c.title)) dup = true;
                    if (!dup) list.add(c);
                    if (list.size() >= 2) break;
                }
            } catch (Exception ignore) {}
        }
        return list;
    }

    /** 一条线索同时问酷我 + 酷狗：两家都命中算交叉校验，酷狗能补标准中文歌名。 */
    static Candidate resolveHint(String h) {
        String[] hit = null;
        KuGouApi.Song kg = null;
        try { hit = pickSearch(MusicApi.search(h), h, null); } catch (Exception ignore) {}
        try { kg = KuGouApi.pickBest(KuGouApi.search(h), h, ""); } catch (Exception ignore) {}
        Candidate c = null;
        if (hit != null) {
            c = new Candidate();
            c.title = hit[1];
            c.artist = hit[2];
            c.rid = hit[0];
            c.hint = h;
            if (kg != null && agree(kg.title, c.title)) {
                c.kgVerified = true;
                c.source = "抖音页面标注 · 酷狗+酷我曲库校验";
                if (!kg.title.isEmpty() && hasCjk(kg.title)) c.title = kg.title;
                if (!kg.artist.isEmpty() && hasCjk(kg.artist)) c.artist = kg.artist;
                if (!kg.album.isEmpty()) c.album = kg.album;
            } else {
                c.source = "抖音页面标注 · 酷我曲库校验";
            }
        } else if (kg != null) {
            c = new Candidate();
            c.title = kg.title;
            c.artist = kg.artist;
            c.album = kg.album;
            c.hint = h;
            c.kgVerified = true;
            c.source = "抖音页面标注 · 酷狗曲库校验";
            resolveRid(c);
        }
        return c;
    }

    /** SongFinder 免费聚合接口：上传 12s 16k WAV，返回 title/artist/album/cover */
    private static List<Candidate> recognizeSongFinder(float[] pcm, Listener cb) {
        List<Candidate> list = new ArrayList<>();
        stage(cb, "SongFinder 聚合比对…");
        try {
            short[] pcm16 = ShazamRecognize.resample16k(pcm);
            int want = Math.min(pcm16.length, 16000 * 12);
            int start = Math.max(0, (pcm16.length - want) / 2);
            byte[] wav = makeWav16k(pcm16, start, want);
            RequestBody fileBody = RequestBody.create(wav, MediaType.parse("audio/wav"));
            MultipartBody body = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("source", "cli")
                    .addFormDataPart("file", "clip.wav", fileBody)
                    .build();
            Request req = new Request.Builder().url(SONG_FINDER)
                    .header("X-SongFinder-Client", "cli")
                    .header("Origin", "https://songfinder.dev")
                    .header("Referer", "https://songfinder.dev/")
                    .header("User-Agent", UA)
                    .post(body).build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return list;
                String txt = r.body().string();
                if (!txt.startsWith("{")) return list;
                JSONObject root = new JSONObject(txt);
                if (root.optInt("code", -1) != 0) return list;
                JSONObject data = root.optJSONObject("data");
                if (data == null || !data.optBoolean("matched")) return list;
                String title = data.optString("title", "").trim();
                if (title.isEmpty()) return list;
                Candidate c = new Candidate();
                c.title = title;
                c.artist = data.optString("artist", "").trim();
                c.album = data.optString("album", "");
                c.cover = data.optString("artworkUrl", "");
                if (c.cover.startsWith("http://")) c.cover = c.cover.replace("http://", "https://");
                c.source = "SongFinder 多引擎聚合";
                list.add(c);
            }
        } catch (Exception ignore) {}
        return list;
    }

    static byte[] makeWav16k(short[] pcm, int start, int count) {
        int dataLen = count * 2;
        ByteBuffer bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        bb.put("RIFF".getBytes());
        bb.putInt(36 + dataLen);
        bb.put("WAVE".getBytes());
        bb.put("fmt ".getBytes());
        bb.putInt(16);
        bb.putShort((short) 1);
        bb.putShort((short) 1);
        bb.putInt(16000);
        bb.putInt(32000);
        bb.putShort((short) 2);
        bb.putShort((short) 16);
        bb.put("data".getBytes());
        bb.putInt(dataLen);
        for (int i = 0; i < count; i++) bb.putShort(pcm[start + i]);
        return bb.array();
    }

    // ── 歌名校验 / 归一化 ─────────────────────────────────

    static void resolveRid(Candidate c) {
        if (c == null) return;
        String display = cleanDisplayTitle(c.title);
        String artist = c.artist == null || c.weird() ? "" : c.artist.trim();
        String wantKey = versionKey(display, artist);
        String base = baseTitle(display);
        try {
            String[] hit = null;
            // 1) 完整版本名 + 歌手：例如「奢香夫人 (DJ版) 凤凰传奇」；酷我若有该 DJ 版直接命中
            List<String[]> res = MusicApi.search((display + " " + artist).trim());
            hit = pickSearchVersion(res, display, artist, wantKey);
            // 2) 完整版本名不带歌手
            if (hit == null) {
                res = MusicApi.search(display);
                hit = pickSearchVersion(res, display, artist, wantKey);
            }
            // 3) 回到基础歌名（去掉 DJ/Remix/括号后）+ 歌手：搜索词太具体搜不到时兜底，但打分仍按版本优先，能选到 DJ 版就不选原版
            if (hit == null && !base.isEmpty() && !base.equalsIgnoreCase(display)) {
                res = MusicApi.search((base + " " + artist).trim());
                hit = pickSearchVersion(res, base, artist, wantKey);
            }
            if (hit == null && !base.isEmpty()) {
                res = MusicApi.search(base);
                hit = pickSearchVersion(res, base, artist, wantKey);
            }
            // 4) 酷我搜不到时，用酷狗找标准名，再回酷我按标准名找可播 rid
            if (hit == null) {
                String q = display.isEmpty() ? base : display;
                KuGouApi.Song kg = KuGouApi.pickBest(KuGouApi.search((q + " " + artist).trim()), q, artist);
                if (kg == null) kg = KuGouApi.pickBest(KuGouApi.search(q), q, artist);
                if (kg != null) {
                    res = MusicApi.search((kg.title + " " + kg.artist).trim());
                    hit = pickSearchVersion(res, kg.title, kg.artist, wantKey);
                    if (hit != null) {
                        boolean keepVersion = !wantKey.isEmpty() && versionKey(kg.title, kg.artist).isEmpty();
                        if (!kg.title.isEmpty() && !keepVersion) c.title = kg.title;
                        if (!kg.artist.isEmpty()) c.artist = kg.artist;
                        if (!kg.album.isEmpty() && (c.album == null || c.album.isEmpty())) c.album = kg.album;
                        c.kgVerified = true;
                    }
                }
            }
            if (hit != null) {
                c.rid = hit[0];
                if (c.artist == null || c.artist.trim().isEmpty() || c.weird() || c.artist.equals("未知歌手"))
                    c.artist = hit[2];
            }
        } catch (Exception ignore) {}
    }

    static String cleanDisplayTitle(String title) {
        if (title == null) return "";
        String t = title.trim();
        // 去掉 Shazam 常见的长括号说明，如「孤勇者 (《英雄联盟:双城之战》动画剧集中文主题曲)」
        t = t.replaceAll("\\s*[\\(（]《[^》]*》[^\\)）]*[\\)）]\\s*$", "").trim();
        return t;
    }

    /** 归一化歌名：去括号后缀/版本词/标点，用于判断两家唱的是不是同一首歌 */
    static String baseTitle(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.ROOT).trim();
        t = t.replaceAll("[\\(（\\[【].*?[\\)）\\]】]", "");
        int cut = t.indexOf(" - ");
        if (cut > 0) t = t.substring(0, cut);
        t = t.replaceAll("(?i)(remix|dj|mix|cover|live|伴奏|翻唱|现场|完整版|纯音乐|铃声|版|feat.*|ft\\..*|加速|倍速|降调|慢放|\\d+(?:\\.\\d+)?x)", "");
        t = t.replaceAll("[\\p{Punct}\\s·・、，,。.!！?？'\"“”‘’]", "");
        return t;
    }

    static boolean agree(String a, String b) {
        String na = baseTitle(a), nb = baseTitle(b);
        return !na.isEmpty() && !nb.isEmpty() && na.equals(nb);
    }

    // ── DJ / Remix / 加速 / 降调 版本识别 ─────────────────────
    // 抖音上的音频很多不是录音室原版，而是 DJ 版、Remix、1.1X 加速、降调版等。
    // 版本标记既不能把歌名弄乱（比较投票时仍用 baseTitle），也不能在校验/找歌时被洗掉。

    private static final Pattern DJ_TAG = Pattern.compile("(^|[^a-z])dj");
    private static final Pattern SPEED_TAG = Pattern.compile("(加速|倍速|加快|speed\\s*up|sped\\s*up|[1-9](?:\\.\\d+)?\\s*x)");
    private static final Pattern SLOW_TAG = Pattern.compile("(降调|慢放|慢速|slowed|0\\.\\d+\\s*x)");

    /** 标题里的版本标记，按固定顺序用 + 连接：dj / remix / speedup / slowed / live / cover / inst / female / male */
    static String versionKey(String title) {
        return versionKey(title, null);
    }

    /** 标题没有写版本时，再看歌手名是不是「DJ某某（中文）」这种抖音热歌改编号 */
    static String versionKey(String title, String artist) {
        String s = title == null ? "" : title.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        if (DJ_TAG.matcher(s).find()) addTag(b, "dj");
        if (s.contains("remix") || s.contains("混音") || s.contains("串烧") || s.contains("mashup") || s.contains("改编"))
            addTag(b, "remix");
        if (SPEED_TAG.matcher(s).find()) addTag(b, "speedup");
        if (SLOW_TAG.matcher(s).find()) addTag(b, "slowed");
        if (s.contains("live") || s.contains("现场")) addTag(b, "live");
        if (s.contains("翻唱") || s.contains("cover")) addTag(b, "cover");
        if (s.contains("伴奏") || s.contains("纯音乐") || s.contains("instrumental") || s.contains("karaoke"))
            addTag(b, "inst");
        if (s.contains("女声版") || s.contains("女版")) addTag(b, "female");
        if (s.contains("男声版") || s.contains("男版")) addTag(b, "male");
        if (b.length() == 0 && artist != null) {
            String a = artist.toLowerCase(Locale.ROOT);
            if (hasCjk(a) && DJ_TAG.matcher(a).find()) addTag(b, "dj");
        }
        return b.toString();
    }

    /** 只保留 DJ/Remix/加速/降调 这类「改编版本」标记（Live/伴奏/翻唱不算，不能随便改主结果） */
    static String remixKey(String title, String artist) {
        String k = versionKey(title, artist);
        if (k.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        for (String t : k.split("\\+")) {
            if ("dj".equals(t) || "remix".equals(t) || "speedup".equals(t) || "slowed".equals(t)) addTag(b, t);
        }
        return b.toString();
    }

    /** 两个版本 key 是否有共同标签（例如 dj 与 dj+remix 算匹配） */
    static boolean sharesTag(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        for (String x : a.split("\\+")) {
            if (x.isEmpty()) continue;
            for (String y : b.split("\\+")) if (x.equals(y)) return true;
        }
        return false;
    }

    private static void addTag(StringBuilder b, String tag) {
        for (String x : b.toString().split("\\+")) if (tag.equals(x)) return;
        if (b.length() > 0) b.append('+');
        b.append(tag);
    }

    private static String normName(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[\\s·・、，,。/&]+", "").trim();
    }

    private static boolean shareChar(String a, String b) {
        if (a == null || b == null) return false;
        for (int i = 0; i < a.length(); i++) {
            char ch = a.charAt(i);
            if (ch > 0x2E80 && b.indexOf(ch) >= 0) return true;
        }
        return false;
    }

    /** 多引擎结论一致时，从别家候选里继承标题中明确写出的 DJ/Remix/加速/降调 版本标记 */
    private static void inheritRemix(Candidate p, Candidate r) {
        if (p == null || r == null || r == p || r.weird()) return;
        if (agree(p.title, r.title)) {
            if (!remixKey(p.title, p.artist).isEmpty()) return;
            if (remixKey(r.title, null).isEmpty()) return;
            p.title = cleanDisplayTitle(r.title);
            if ((p.artist == null || p.artist.trim().isEmpty() || "未知歌手".equals(p.artist))
                    && r.artist != null && !r.artist.trim().isEmpty()) p.artist = r.artist;
        }
    }

    /** 版本优先的搜索命中：标题匹配是前提，带 DJ/Remix 要求时优先挑同版本结果 */
    private static String[] pickSearchVersion(List<String[]> res, String hint, String artist, String wantKey) {
        if (res == null || res.isEmpty()) return null;
        String rawHint = hint == null ? "" : hint.trim();
        String h = cleanDisplayTitle(rawHint).toLowerCase(Locale.ROOT);
        String hb = baseTitle(rawHint);
        if (h.isEmpty() && hb.isEmpty()) return null;
        String wantArtist = normName(artist);
        String[] best = null;
        double bestScore = -1e9;
        int lim = Math.min(res.size(), 30);
        for (int i = 0; i < lim; i++) {
            String[] x = res.get(i);
            if (x == null || x.length < 3 || x[1] == null || x[1].trim().isEmpty()) continue;
            String name = x[1].trim();
            String nl = name.toLowerCase(Locale.ROOT);
            String nb = baseTitle(name);
            double sc = 0;
            boolean titleOk = false;
            if (!h.isEmpty() && nl.equals(h)) { sc += 10; titleOk = true; }
            else if (!hb.isEmpty() && nb.equals(hb)) { sc += 5; titleOk = true; }
            else if (!h.isEmpty() && (nl.startsWith(h + "-") || nl.startsWith(h + "（") || nl.startsWith(h + "(")
                    || nl.startsWith(h + " ") || nl.startsWith(h + "《"))) { sc += 6; titleOk = true; }
            if (!titleOk) continue;
            String ck = versionKey(name, x[2]);
            if (wantKey != null && !wantKey.isEmpty()) {
                if (ck.equals(wantKey)) sc += 9;
                else if (sharesTag(wantKey, ck)) sc += 5;
                else sc -= 6.5;
            } else if (!ck.isEmpty()) {
                sc -= 1.2;
            }
            if (!wantArtist.isEmpty()) {
                String ca = normName(x[2]);
                if (!ca.isEmpty() && (ca.equals(wantArtist) || ca.contains(wantArtist) || wantArtist.contains(ca))) sc += 4.0;
                else if (shareChar(wantArtist, ca)) sc += 1.0;
            }
            sc -= i * 0.02;
            if (sc > bestScore) { bestScore = sc; best = x; }
        }
        return best;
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

    /** 链接识曲输入校验：普通分享链接/整段口令/无 URL 的新文章分享码都算有效输入 */
    public static boolean hasDouyinInput(String text) {
        if (text == null) return false;
        String u = firstUrl(text);
        if (!u.isEmpty()) {
            String low = u.toLowerCase(Locale.ROOT);
            if (low.contains("douyin.com") || low.contains("iesdouyin.com")
                    || low.contains("amemv.com") || low.contains("snssdk.com")) return true;
        }
        return !DouyinParser.shareToken(text).isEmpty();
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
        Matcher m = Pattern.compile("/(?:video|note|article|slides)/(\\d{8,})").matcher(s);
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
                        if (idle % 10 == 0) {
                            try { Thread.sleep(10); } catch (InterruptedException ignored) {}
                        }
                    }
                }
            }
            try { dec.stop(); } catch (Exception ignore) {}
            dec.release();
            if (count < sampleRate) return new float[0];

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
        if (desc != null) {
            Matcher m = Pattern.compile("《([^》]{1,20})》").matcher(desc);
            while (m.find()) addHint(out, m.group(1));
        }
        if (musicTitle != null && !musicTitle.contains("原声") && !musicTitle.startsWith("@"))
            addHint(out, musicTitle);
        if (desc != null) {
            Matcher m = Pattern.compile("#([^\\s#]+)").matcher(desc);
            while (m.find()) addHint(out, m.group(1));
            String head = desc.split("#")[0].trim();
            for (String seg : head.split("[\\n，,。！!？?；;|｜]")) addHint(out, seg.trim());
            addHint(out, head);
        }
        return out;
    }

    private static void addHint(List<String> out, String raw) {
        if (raw == null) return;
        String s = raw.trim();
        while (s.startsWith("@") || s.startsWith("#")) s = s.substring(1);
        s = s.replaceAll("^[《「『\"'“”]+|[》」』\"'“”]+$", "").trim();
        if (s.length() < 2 || s.length() > 22) return;
        if (BAD_HINTS.contains(s)) return;
        if (s.contains("原声") || s.contains("创作")) return;
        if (s.matches("[0-9\\s:./-]+")) return;
        if (s.contains("#") || s.contains("\n")) return;
        if (out.contains(s)) return;
        // 已经是别的线索的一部分就不再拆（防止把整句歌词拆出奇怪词）
        for (String e : out) if (e.contains(s)) return;
        out.add(s);
    }

    private static String[] pickSearch(List<String[]> res, String hint, Outcome out) {
        if (res == null || res.isEmpty()) return null;
        String rawHint = hint == null ? "" : hint.trim();
        String h = cleanDisplayTitle(rawHint).toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return null;
        // 1) 精确同名
        for (String[] x : res) {
            if (x.length < 3) continue;
            String name = x[1] == null ? "" : x[1].trim().toLowerCase(Locale.ROOT);
            if (name.equals(h)) return x;
        }
        // 2) 「歌名 - xxx」/「歌名（xxx）」/「歌名《xxx》」
        for (String[] x : res) {
            if (x.length < 3) continue;
            String name = x[1] == null ? "" : x[1].trim().toLowerCase(Locale.ROOT);
            if (name.startsWith(h + "-") || name.startsWith(h + "（") || name.startsWith(h + "(")
                    || name.startsWith(h + " ") || name.startsWith(h + "《")) return x;
        }
        // 3) 归一化后精确同名（处理空格/标点差异）
        for (String[] x : res) {
            if (x.length < 3) continue;
            if (baseTitle(x[1]).equals(baseTitle(h))) return x;
        }
        return null;
    }
}
