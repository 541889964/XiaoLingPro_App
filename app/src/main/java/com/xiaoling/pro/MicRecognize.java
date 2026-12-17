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
 * 输入固定为 16k 单声道 16bit PCM（AudioRecord 录最长 15 秒），输出与链接识曲同一套 Outcome。
 *
 * 抗噪流程：
 *  1. 本地 clean（高通 + 归一化）后先跑一轮：AHA(ACRCloud /identify，最多 2 个 10 秒窗口) + Shazam + 网易云指纹 + 酷狗听歌识曲；
 *  2. 第一轮没结果 / 低分 / 引擎互相矛盾时，再做谱减降噪复听一轮，两轮取更可信的结果；
 *  3. 哼歌模式走 AHA(/humming，最多 2 个窗口)，同时尝试酷狗哼唱接口；低分时再对降噪版本复听一遍，低于 0.5 的结果直接丢弃。
 * 酷狗返回多候选（含翻唱），融合时在候选列表里找与其它引擎同名的那一条，并用酷狗曲库校正标准中文歌手名。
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
                        ? "没听出这首歌：把麦克风靠近嘴边 5~10 厘米，连续哼唱 / 吹口哨 15 秒；周围吵时尽量避开风口和说话声，不用歌词、跑调也能认。"
                        : "没认出来：让手机麦克风对准正在播放的音乐（10~20 厘米），避开风口和旁人大声说话，录满 15 秒，在人声或副歌清楚的地方再试。";
            }
            final SongRecognize.Outcome fo = out;
            MAIN.post(() -> cb.onDone(fo));
        }, "xl-mic-recognize").start();
    }

    private static void stage(final Listener cb, final String s) {
        if (cb == null) return;
        MAIN.post(() -> cb.onStage(s));
    }

    private static final class Pass {
        SongRecognize.Candidate aha;
        SongRecognize.Candidate shazam;
        SongRecognize.Candidate netTop;
        List<SongRecognize.Candidate> kgList = new ArrayList<>();
        int netGood;
        int netTotal;
    }

    private static final class Choice {
        SongRecognize.Candidate primary;
        SongRecognize.Candidate aha;
        SongRecognize.Candidate shazam;
        SongRecognize.Candidate netTop;
        SongRecognize.Candidate kgTop;
        boolean weak;
        boolean conflict;
        double strength;
        final List<String> ev = new ArrayList<>();
    }

    private static void runListen(short[] pcm16, SongRecognize.Outcome out, final Listener cb) throws Exception {
        stage(cb, "本地降噪清理 + 多引擎听音识曲：AHA/ACRCloud · Shazam · 网易云指纹 · 酷狗识曲…");
        short[] cleaned = AudioEnhance.clean(pcm16, false);
        Pass p1 = runEngines(cleaned);
        Choice c1 = evaluate(p1, false);
        Choice best = c1;

        boolean retry = c1.primary == null || c1.weak || c1.conflict
                || (p1.aha != null && p1.aha.score < 70 && p1.shazam == null)
                || (p1.aha == null && p1.shazam == null && p1.netTop != null);
        if (retry) {
            stage(cb, "嘈杂环境降噪复听中…");
            short[] den = AudioEnhance.denoise(pcm16, false);
            Pass p2 = runEngines(den);
            Choice c2 = evaluate(p2, true);
            if (c2.primary != null && (best.primary == null || c2.strength > best.strength + 2.0)) {
                if (best.primary != null && c2.primary != null && SongRecognize.agree(best.primary.title, c2.primary.title)) {
                    c2.ev.add("原始与降噪两路一致");
                }
                best = c2;
            }
        }
        if (best.primary != null) {
            out.primary = best.primary;
            out.weak = best.weak;
            finish(out, best.ev, best.shazam, best.aha, best.netTop, best.kgTop);
        }
    }

    private static Pass runEngines(short[] pcm16) {
        final float[] pcm48 = upsample16to48(pcm16);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        Future<SongRecognize.Candidate> fAha = pool.submit(() -> {
            try { return AhaRecognize.identify(pcm16, 2); } catch (Exception e) { return null; }
        });
        Future<List<SongRecognize.Candidate>> fShazam = pool.submit(() -> {
            try { return ShazamRecognize.recognize16k(pcm16, null); } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<SongRecognize.Candidate>> fNetease = pool.submit(() -> {
            try { return SongRecognize.recognizeNetease(pcm48, NOOP); } catch (Exception e) { return new ArrayList<>(); }
        });
        Future<List<SongRecognize.Candidate>> fKg = pool.submit(() -> {
            try { return KuGouApi.recognize(pcm16); } catch (Exception e) { return new ArrayList<>(); }
        });

        Pass p = new Pass();
        p.aha = safeGetOne(fAha, 17500);
        List<SongRecognize.Candidate> shazamList = safeGet(fShazam, 10500);
        List<SongRecognize.Candidate> netList = safeGet(fNetease, 9000);
        p.kgList = safeGet(fKg, 9000);
        pool.shutdownNow();

        p.shazam = firstOk(shazamList);
        for (SongRecognize.Candidate c : netList) {
            p.netTotal += c.votes;
            if (!c.weird()) p.netGood += c.votes;
            if (p.netTop == null && !c.weird()) p.netTop = c;
        }
        return p;
    }

    private static Choice evaluate(Pass p, boolean denoised) {
        Choice c = new Choice();
        c.aha = p.aha;
        c.shazam = p.shazam;
        c.netTop = p.netTop;
        SongRecognize.Candidate kgTop = firstOk(p.kgList);
        if (kgTop != null && (kgTop.weird() || kgTop.kgDist > 0.62)) kgTop = null;
        c.kgTop = kgTop;
        if (denoised) c.ev.add("已启用嘈杂环境降噪复听");

        boolean netOk = p.netTop != null;
        boolean ahaShazam = p.aha != null && p.shazam != null && SongRecognize.agree(p.aha.title, p.shazam.title);
        boolean ahaNet = p.aha != null && netOk && SongRecognize.agree(p.aha.title, p.netTop.title);
        boolean shazamNet = p.shazam != null && netOk && SongRecognize.agree(p.shazam.title, p.netTop.title);
        SongRecognize.Candidate kgAha = KuGouApi.pickAgree(p.kgList, p.aha);
        SongRecognize.Candidate kgShazam = KuGouApi.pickAgree(p.kgList, p.shazam);
        // 两票一致的组合（含酷狗）不记为冲突，只有单引擎互相矛盾才算
        c.conflict = p.aha != null && p.shazam != null && !ahaShazam
                && kgShazam == null && kgAha == null;

        if (ahaShazam) {
            boolean pickShazam = SongRecognize.hasCjk(p.shazam.title) || !SongRecognize.hasCjk(p.aha.title);
            c.primary = pickShazam ? p.shazam : p.aha;
            SongRecognize.Candidate alt = pickShazam ? p.aha : p.shazam;
            if (c.primary.rid.isEmpty()) c.primary.rid = alt.rid;
            if (c.primary.cover.isEmpty()) c.primary.cover = alt.cover;
            c.ev.add("Shazam + AHA/ACRCloud 双引擎一致（AHA " + scoreText(p.aha.score) + "）");
            if (netOk && SongRecognize.agree(c.primary.title, p.netTop.title)) {
                c.ev.add("网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
                if (c.primary.cover.isEmpty()) c.primary.cover = p.netTop.cover;
            }
            SongRecognize.Candidate kgHit = kgAha != null ? kgAha : kgShazam;
            if (kgHit != null) {
                c.ev.add("酷狗听歌识曲一致");
                if (c.primary.cover.isEmpty()) c.primary.cover = kgHit.cover;
            }
            c.strength = 100;
        } else if (p.shazam != null && shazamNet) {
            c.primary = p.shazam;
            c.ev.add("Shazam + 网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
            if (p.shazam.cover.isEmpty()) p.shazam.cover = p.netTop.cover;
            if (p.aha != null) c.ev.add("AHA 给了不同结果，已降为参考");
            if (kgShazam != null) {
                c.ev.add("酷狗听歌识曲一致");
                if (p.shazam.cover.isEmpty()) p.shazam.cover = kgShazam.cover;
            }
            c.strength = 92;
        } else if (p.shazam != null && kgShazam != null) {
            c.primary = kgShazam; // 酷狗给中文标准歌名/歌手和封面，Shazam 补 rid
            if (c.primary.cover.isEmpty() && p.shazam.cover != null) c.primary.cover = p.shazam.cover;
            if (c.primary.rid.isEmpty()) c.primary.rid = p.shazam.rid;
            c.ev.add("Shazam + 酷狗听歌识曲一致");
            if (p.aha != null) c.ev.add("AHA 给了不同结果，已降为参考");
            if (netOk && SongRecognize.agree(c.primary.title, p.netTop.title)) {
                c.ev.add("网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
                if (c.primary.cover.isEmpty()) c.primary.cover = p.netTop.cover;
            }
            c.strength = 95;
        } else if (p.aha != null && kgAha != null && p.aha.score >= 55) {
            c.primary = kgAha; // 酷狗返回中文标准名/歌手
            if (c.primary.cover.isEmpty() && p.aha.cover != null) c.primary.cover = p.aha.cover;
            if (c.primary.rid.isEmpty()) c.primary.rid = p.aha.rid;
            c.ev.add("AHA/ACRCloud + 酷狗听歌识曲一致（AHA " + scoreText(p.aha.score) + "）");
            if (p.shazam != null) c.ev.add("Shazam 给了不同结果，已降为参考");
            if (ahaNet) {
                c.ev.add("网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
                if (c.primary.cover.isEmpty()) c.primary.cover = p.netTop.cover;
            }
            c.strength = 88 + Math.min(6, Math.max(0, p.aha.score) * 0.06);
        } else if (p.aha != null && p.aha.score >= 70) {
            c.primary = p.aha;
            c.ev.add("AHA/ACRCloud 听音识曲高置信命中（" + scoreText(p.aha.score) + " 分）");
            if (p.shazam != null) c.ev.add("Shazam 给了不同结果，已降为参考");
            if (ahaNet) {
                c.ev.add("网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
                if (c.primary.cover.isEmpty()) c.primary.cover = p.netTop.cover;
            }
            c.strength = 70 + p.aha.score * 0.3;
        } else if (p.shazam != null) {
            c.primary = p.shazam;
            c.ev.add("Shazam 命中");
            if (p.aha != null) c.ev.add("AHA 给了不同结果，已降为参考");
            if (shazamNet) {
                c.ev.add("网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
                if (c.primary.cover.isEmpty()) c.primary.cover = p.netTop.cover;
            }
            c.strength = 74;
        } else if (kgTop != null) {
            c.primary = kgTop;
            c.ev.add("酷狗听歌识曲命中（指纹相似度 " + scoreText(kgTop.score) + " 分）");
            if (kgTop.kgDist > 0.52) {
                c.weak = true;
                c.ev.add("相似度偏低，建议靠近声源再试一次");
            }
            if (p.aha != null) c.ev.add("AHA 给了不同结果，已降为参考");
            if (p.shazam != null) c.ev.add("Shazam 给了不同结果，已降为参考");
            if (netOk && SongRecognize.agree(kgTop.title, p.netTop.title)) {
                c.ev.add("网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
                if (kgTop.cover.isEmpty()) kgTop.cover = p.netTop.cover;
            }
            c.strength = 72 - kgTop.kgDist * 10.0;
        } else if (p.aha != null) {
            c.primary = p.aha;
            c.ev.add("AHA/ACRCloud 听音识曲命中（" + scoreText(p.aha.score) + " 分）");
            if (p.aha.score < 55) {
                c.weak = true;
                c.ev.add("AHA 低分匹配，仅供参考");
            }
            if (ahaNet) {
                c.ev.add("网易云指纹一致（" + p.netGood + "/" + p.netTotal + " 段）");
                if (c.primary.cover.isEmpty()) c.primary.cover = p.netTop.cover;
            }
            c.strength = 40 + p.aha.score * 0.5;
        } else if (netOk) {
            c.primary = p.netTop;
            c.weak = true;
            c.ev.add("仅网易云指纹命中（" + Math.max(1, p.netGood) + "/" + Math.max(1, p.netTotal) + " 段）");
            c.ev.add("未获其它引擎确认，可能偏向翻唱/搬运版本");
            c.strength = 20 + Math.min(20, p.netGood * 5);
        }
        if (c.conflict) {
            c.strength -= 12;
            c.weak = true;
            c.ev.add("Shazam 与 AHA 结果不一致，已交叉比对");
        }
        return c;
    }

    private static void runHum(short[] pcm16, SongRecognize.Outcome out, final Listener cb) {
        stage(cb, "本地降噪 + 哼唱旋律识别：AHA/ACRCloud 旋律引擎 · 酷狗哼唱验证…");
        short[] cleaned = AudioEnhance.clean(pcm16, true);
        ExecutorService hp = Executors.newFixedThreadPool(2);
        Future<SongRecognize.Candidate> fAha = hp.submit(() -> {
            try { return AhaRecognize.humming(cleaned, 2); } catch (Exception e) { return null; }
        });
        Future<List<SongRecognize.Candidate>> fKg = hp.submit(() -> {
            try { return KuGouApi.humming(cleaned); } catch (Exception e) { return new ArrayList<>(); }
        });
        SongRecognize.Candidate c1 = safeGetOne(fAha, 12000);
        List<SongRecognize.Candidate> kgList = safeGet(fKg, 9000);
        hp.shutdownNow();
        SongRecognize.Candidate kgHum = firstOk(kgList);
        if (kgHum != null && (kgHum.weird() || kgHum.kgDist > 0.55)) kgHum = null;
        SongRecognize.Candidate best = c1;
        boolean usedDenoise = false;
        boolean bothAgree = false;

        if (best == null || best.score < 0.78) {
            stage(cb, "嘈杂环境降噪复听中…");
            SongRecognize.Candidate c2 = null;
            try {
                short[] den = AudioEnhance.denoise(pcm16, true);
                c2 = AhaRecognize.humming(den, 2);
            } catch (Exception ignore) {}
            if (c1 != null && c2 != null && SongRecognize.agree(c1.title, c2.title)) {
                bothAgree = true;
                if (c2.score >= c1.score) { best = c2; usedDenoise = true; }
            } else if (c2 != null && (best == null || c2.score > best.score + 0.03)) {
                best = c2;
                usedDenoise = true;
            }
        }

        if (best != null && best.score >= 0.5) {
            List<String> ev = new ArrayList<>();
            ev.add("AHA 旋律引擎匹配（置信度 " + Math.round(best.score * 100) + "%）");
            if (usedDenoise) ev.add("已启用嘈杂环境降噪复听");
            if (bothAgree) ev.add("原始与降噪双路一致");
            if (kgHum != null && SongRecognize.agree(best.title, kgHum.title)) {
                ev.add("酷狗哼唱识曲一致");
                if (best.cover == null || best.cover.isEmpty()) best.cover = kgHum.cover;
                if (best.album == null || best.album.isEmpty()) best.album = kgHum.album;
            } else if (kgHum != null) {
                ev.add("酷狗哼唱给了不同结果，已作为参考");
            }
            out.primary = best;
            if (best.score < 0.6) {
                out.weak = true;
                ev.add("匹配度刚好压线，再哼一遍可能更稳");
            }
            finish(out, ev, null, null, null, kgHum);
        } else if (best != null && best.score >= 0.3) {
            out.error = "旋律有点模糊（匹配度 " + Math.round(best.score * 100) + "%），加上周围噪音干扰较大。"
                    + "把麦克风靠近嘴边 5~10 厘米，避开风口和说话声，连续哼唱 15 秒再试一次。";
        }
    }

    /** 统一做酷狗标准名校正、拿酷我 rid、补封面、写证据。 */
    private static void finish(SongRecognize.Outcome out, List<String> ev,
                               SongRecognize.Candidate shazam, SongRecognize.Candidate aha,
                               SongRecognize.Candidate netTop, SongRecognize.Candidate kgTop) {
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
        others.add(kgTop, p);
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

    private static SongRecognize.Candidate safeGetOne(Future<SongRecognize.Candidate> f, long ms) {
        try {
            return f.get(ms, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            try { f.cancel(true); } catch (Exception ignore) {}
            return null;
        }
    }

    private static List<SongRecognize.Candidate> safeGet(Future<List<SongRecognize.Candidate>> f, long ms) {
        try {
            List<SongRecognize.Candidate> l = f.get(ms, TimeUnit.MILLISECONDS);
            return l == null ? new ArrayList<>() : l;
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