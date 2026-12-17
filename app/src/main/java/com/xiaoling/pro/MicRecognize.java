package com.xiaoling.pro;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 麦克风识曲：听歌识曲（环境音乐）与哼歌识曲（哼唱 / 吹口哨 / 清唱）。
 * 输入固定为 16k 单声道 16bit PCM（AudioRecord 录 10 秒），输出与链接识曲同一套 Outcome。
 *
 * 听歌识曲：AHA(ACRCloud /identify) + Shazam + 网易云指纹 三路并行融合，酷狗曲库校正中文歌名/歌手。
 * 哼歌识曲：AHA(/humming) 旋律匹配，低于 0.5 的结果直接丢弃，避免把乱匹配当答案。
 */
public final class MicRecognize {

    public static final int MODE_LISTEN = 0;
    public static final int MODE_HUM = 1;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final SongRecognize.Listener NOOP = new SongRecognize.Listener() {
        @Override public void onStage(String stage) {}
        @Override public void onDone(SongRecognize.Outcome out) {}
    };

    private MicRecognize() {}

    public interface Listener {
        void onStage(String stage);
        void onDone(SongRecognize.Outcome out);
    }

    public static void recognize(final short[] pcm16, final int mode, final Listener cb) {
        new Thread(() -> {
            final SongRecognize.Outcome out = new SongRecognize.Outcome();
            try {
                if (pcm16 == null || pcm16.length < 16000 * 2) {
                    out.error = "录音太短了，至少录 3 秒再识别";
                } else if (mode == MODE_HUM) {
                    runHum(pcm16, out, cb);
                } else {
                    runListen(pcm16, out, cb);
                }
            } catch (Exception e) {
                out.error = "识别服务开小差了，稍后再试";
            }
            if (out.primary == null && (out.error == null || out.error.isEmpty())) {
                out.error = mode == MODE_HUM
                        ? "没听出这首歌：在安静的地方连续哼唱 / 吹口哨 10 秒，不用歌词，跑调也能认。"
                        : "没认出来：让手机靠近正在播放的音乐，在人声或副歌清楚的地方再录 10 秒。";
            }
            final SongRecognize.Outcome fo = out;
            MAIN.post(() -> cb.onDone(fo));
        }, "xl-mic-recognize").start();
    }

    private static void stage(final Listener cb, final String s) {
        if (cb == null) return;
        MAIN.post(() -> cb.onStage(s));
    }

    private static void runListen(short[] pcm16, SongRecognize.Outcome out, final Listener cb) throws Exception {
        stage(cb, "多引擎听音识曲：AHA/ACRCloud · Shazam · 网易云指纹…");
        final float[] pcm48 = upsample16to48(pcm16);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        Future<List<SongRecognize.Candidate>> fAha = pool.submit(() -> {
            List<SongRecognize.Candidate> l = new ArrayList<>();
            try {
                SongRecognize.Candidate c = AhaRecognize.identify(pcm16, 1);
                if (c != null) l.add(c);
            } catch (Exception ignore) {}
            return l;
        });
        Future<List<SongRecognize.Candidate>> fShazam = pool.submit(() -> {
            try { return ShazamRecognize.recognize16k(pcm16, null); } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<SongRecognize.Candidate>> fNetease = pool.submit(() -> {
            try { return SongRecognize.recognizeNetease(pcm48, NOOP); } catch (Exception e) { return new ArrayList<>(); }
        });

        List<SongRecognize.Candidate> ahaList = safeGet(fAha, 10500);
        List<SongRecognize.Candidate> shazamList = safeGet(fShazam, 7500);
        List<SongRecognize.Candidate> netList = safeGet(fNetease, 8500);
        pool.shutdownNow();

        SongRecognize.Candidate aha = firstOk(ahaList);
        SongRecognize.Candidate shazam = firstOk(shazamList);
        SongRecognize.Candidate netTop = null;
        int netGood = 0, netTotal = 0;
        for (SongRecognize.Candidate c : netList) {
            netTotal += c.votes;
            if (!c.weird()) netGood += c.votes;
            if (netTop == null && !c.weird()) netTop = c;
        }
        boolean netOk = netTop != null;
        boolean ahaShazam = aha != null && shazam != null && SongRecognize.agree(aha.title, shazam.title);
        boolean ahaNet = aha != null && netOk && SongRecognize.agree(aha.title, netTop.title);
        boolean shazamNet = shazam != null && netOk && SongRecognize.agree(shazam.title, netTop.title);

        List<String> ev = new ArrayList<>();
        if (ahaShazam) {
            boolean pickShazam = SongRecognize.hasCjk(shazam.title) || !SongRecognize.hasCjk(aha.title);
            out.primary = pickShazam ? shazam : aha;
            SongRecognize.Candidate alt = pickShazam ? aha : shazam;
            if (out.primary.rid.isEmpty()) out.primary.rid = alt.rid;
            if (out.primary.cover.isEmpty()) out.primary.cover = alt.cover;
            ev.add("Shazam + AHA/ACRCloud 双引擎一致（AHA " + scoreText(aha.score) + "）");
            if (netOk && SongRecognize.agree(out.primary.title, netTop.title)) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (out.primary.cover.isEmpty()) out.primary.cover = netTop.cover;
            }
        } else if (shazam != null && shazamNet) {
            out.primary = shazam;
            ev.add("Shazam + 网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
            if (netOk && shazam.cover.isEmpty()) shazam.cover = netTop.cover;
            if (aha != null) ev.add("AHA 给了不同结果，已降为参考");
        } else if (aha != null && aha.score >= 70) {
            out.primary = aha;
            ev.add("AHA/ACRCloud 听音识曲高置信命中（" + scoreText(aha.score) + " 分）");
            if (shazam != null) ev.add("Shazam 给了不同结果，已降为参考");
            if (ahaNet) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (aha.cover.isEmpty()) aha.cover = netTop.cover;
            }
        } else if (shazam != null) {
            out.primary = shazam;
            ev.add("Shazam 命中");
            if (aha != null) ev.add("AHA 给了不同结果，已降为参考");
            if (shazamNet) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (shazam.cover.isEmpty()) shazam.cover = netTop.cover;
            }
        } else if (aha != null) {
            out.primary = aha;
            ev.add("AHA/ACRCloud 听音识曲命中（" + scoreText(aha.score) + " 分）");
            if (ahaNet) {
                ev.add("网易云指纹一致（" + netGood + "/" + netTotal + " 段）");
                if (aha.cover.isEmpty()) aha.cover = netTop.cover;
            }
        } else if (netOk) {
            out.primary = netTop;
            out.weak = true;
            ev.add("仅网易云指纹命中（" + Math.max(1, netGood) + "/" + Math.max(1, netTotal) + " 段）");
            ev.add("未获其它引擎确认，可能偏向翻唱/搬运版本");
        }

        if (out.primary != null) finish(out, ev, shazam, aha, netTop);
    }

    private static void runHum(short[] pcm16, SongRecognize.Outcome out, final Listener cb) {
        stage(cb, "哼唱旋律识别：AHA/ACRCloud 旋律引擎…");
        SongRecognize.Candidate c = AhaRecognize.humming(pcm16, 1);
        if (c != null && c.score >= 0.5) {
            List<String> ev = new ArrayList<>();
            ev.add("AHA 旋律引擎匹配（置信度 " + Math.round(c.score * 100) + "%）");
            out.primary = c;
            if (c.score < 0.6) {
                out.weak = true;
                ev.add("匹配度刚好压线，再哼一遍可能更稳");
            }
            finish(out, ev, null, null, null);
        } else if (c != null && c.score >= 0.3) {
            out.error = "旋律有点模糊（匹配度 " + Math.round(c.score * 100) + "%），为了不给你错误答案先不展示。靠近麦克风连续哼 10 秒再试一次。";
        }
    }

    /** 统一做酷狗标准名校正、拿酷我 rid、补封面、写证据。 */
    private static void finish(SongRecognize.Outcome out, List<String> ev,
                               SongRecognize.Candidate shazam, SongRecognize.Candidate aha,
                               SongRecognize.Candidate netTop) {
        SongRecognize.Candidate p = out.primary;
        p.title = SongRecognize.cleanDisplayTitle(p.title);
        if (KuGouApi.canonicalize(p)) ev.add("酷狗曲库已核验");
        p.title = SongRecognize.cleanDisplayTitle(p.title);
        if (p.rid.isEmpty() || p.weird()) SongRecognize.resolveRid(p);
        if (p.artist == null || p.artist.trim().isEmpty() || p.weird()) p.artist = "未知歌手";
        LinkedHashMapHolder others = new LinkedHashMapHolder();
        others.add(shazam, p);
        others.add(aha, p);
        others.add(netTop, p);
        for (SongRecognize.Candidate o : others.values()) {
            if (out.others.size() >= 3) break;
            out.others.add(o);
        }
        out.evidence = join(ev, " · ");
        if (p.cover == null) p.cover = "";
    }

    private static final class LinkedHashMapHolder {
        private final java.util.LinkedHashMap<String, SongRecognize.Candidate> map = new java.util.LinkedHashMap<>();
        void add(SongRecognize.Candidate c, SongRecognize.Candidate primary) {
            if (c == null || c.title == null || c.title.trim().isEmpty()) return;
            if (primary != null && SongRecognize.agree(c.title, primary.title)) return;
            String k = SongRecognize.baseTitle(c.title) + "|" + (c.source == null ? "" : c.source);
            if (!map.containsKey(k)) map.put(k, c);
        }
        java.util.Collection<SongRecognize.Candidate> values() { return map.values(); }
    }

    private static SongRecognize.Candidate firstOk(List<SongRecognize.Candidate> list) {
        if (list == null) return null;
        for (SongRecognize.Candidate c : list) if (c != null && !c.weird()) return c;
        return null;
    }

    private static List<SongRecognize.Candidate> safeGet(Future<List<SongRecognize.Candidate>> f, long ms) {
        try {
            return f.get(ms, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            try { f.cancel(true); } catch (Exception ignore) {}
            return new ArrayList<>();
        }
    }

    /** 16k → 48k：网易云代理只收 48k Float32LE，直接复制每个采样点 3 份。 */
    private static float[] upsample16to48(short[] pcm16) {
        float[] out = new float[pcm16.length * 3];
        for (int i = 0; i < pcm16.length; i++) {
            float v = pcm16[i] / 32768f;
            out[i * 3] = v;
            out[i * 3 + 1] = v;
            out[i * 3 + 2] = v;
        }
        return out;
    }

    private static String scoreText(double s) {
        if (s >= 10) return String.valueOf(Math.round(s));
        return Math.round(s * 100) + "%";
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
}