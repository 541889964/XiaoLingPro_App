package com.xiaoling.pro;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 专辑封面 + 歌词缓存。
 * 内存 → 本地磁盘 → 网络，三级；网络失败不会写缓存，下次播还能重试。
 * 支持 prefetch：放第一首时就把下一首的歌词先拉回来。
 */
public class MusicMeta {

    public static class Info {
        public String rid = "";
        public String cover = "";
        public List<String[]> lyric = new ArrayList<>();
        public String source = "";
    }

    public interface Cb {
        void onInfo(Info info);
    }

    private static final Map<String, Info> CACHE = new HashMap<>();
    private static final Set<String> LOADING = new HashSet<>();
    private static final Map<String, List<Cb>> WAITERS = new HashMap<>();
    // 封面单独缓存：以前把“只有封面没歌词”的结果也塞进 CACHE，导致这首歌以后永远判为“无歌词”
    private static final Map<String, String> COVERS = new HashMap<>();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static File dir;
    private static Context appCtx;

    public static void init(Context c) {
        if (dir == null && c != null) {
            appCtx = c.getApplicationContext();
            // 缓存格式/歌词质量升级：目录加版本号，旧版缓存（12.26.49 只缓存原生逐字源、
            // 以及更早未做自动对齐的歌词）直接作废，升级后第一次播放自动重拉；
            // 12.26.50 起缓存「酷我原版行时间轴 + KRC/YRC 自动移植逐字」的合成歌词。
            dir = new File(c.getApplicationContext().getFilesDir(), "meta_v5");
            if (!dir.exists()) dir.mkdirs();
        }
    }

    public static Info cached(String rid) {
        synchronized (CACHE) {
            return CACHE.get(rid);
        }
    }

    /** 无视缓存重新拉一次（歌词空了就重试） */
    public static void reload(final String rid, final Cb cb) {
        reload(rid, null, null, cb);
    }

    public static void reload(final String rid, final String name, final String artist, final Cb cb) {
        if (rid == null || rid.isEmpty()) return;
        synchronized (CACHE) {
            CACHE.remove(rid);
        }
        File f = dir == null ? null : lrcFile(rid);
        if (f != null && f.exists()) f.delete();
        load(rid, name, artist, cb);
    }

    /** 列表级预热：搜索结果出来后先把前几首的歌词全拉下来，点到就是秒出 */
    public static void prefetchList(final java.util.List<String[]> songs, final int limit) {
        if (songs == null || songs.isEmpty()) return;
        final int n = Math.min(limit, songs.size());
        new Thread(() -> {
            for (int i = 0; i < n; i++) {
                final String[] s = songs.get(i);
                if (s == null || s.length < 2) continue;
                Info hit = cached(s[0]);
                if (hit != null && hit.lyric != null && !hit.lyric.isEmpty()) continue;
                load(s[0], s[1], s.length > 2 ? s[2] : null, null);
                try {
                    Thread.sleep(120);
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    /** 只预热，不要回调 */
    public static void prefetch(String rid) {
        load(rid, null, null, null);
    }

    public static void prefetch(String rid, String name, String artist) {
        load(rid, name, artist, null);
    }

    public static void load(final String rid, final Cb cb) {
        load(rid, null, null, cb);
    }

    public static void load(final String rid, final String name, final String artist, final Cb cb) {
        if (rid == null || rid.isEmpty()) return;
        Info hit = cached(rid);
        if (hit != null) {
            if (cb != null) cb.onInfo(hit);
            return;
        }
        synchronized (LOADING) {
            if (LOADING.contains(rid)) {
                // 已经在拉：把回调挂上去，等结果回来一起通知，避免重复请求也不丢回调
                if (cb != null) {
                    List<Cb> list = WAITERS.get(rid);
                    if (list == null) {
                        list = new ArrayList<>();
                        WAITERS.put(rid, list);
                    }
                    list.add(cb);
                }
                return;
            }
            LOADING.add(rid);
        }
        new Thread(() -> {
            Info info = readDisk(rid);
            if (info == null && LocalMusic.isLocal(rid)) info = localSidecar(rid);
            if (info == null) {
                info = new Info();
                info.rid = rid;
                synchronized (COVERS) {
                    info.cover = COVERS.get(rid);
                }
                if (info.cover == null || info.cover.isEmpty()) {
                    try {
                        info.cover = MusicApi.cover(rid);
                    } catch (Exception ignored) {
                    }
                    if (info.cover != null && !info.cover.isEmpty()) {
                        synchronized (COVERS) {
                            COVERS.put(rid, info.cover);
                        }
                    }
                }
                try {
                    info.lyric = MusicApi.lyrics(rid, name, artist);
                    if (info.lyric != null && !info.lyric.isEmpty()) {
                        info.source = MusicApi.lastSource;
                        // 接口给的原文常带署名行；落盘前先洗一遍，
                        // 不然内存缓存和 .lrc 都是脏的，歌词区会滚一串制作名单
                        java.util.List<String[]> clean = new java.util.ArrayList<>();
                        for (String[] l : info.lyric) {
                            if (l != null && l.length >= 2 && !isMetaLine(l[1])) clean.add(l);
                        }
                        if (clean.size() >= 2) info.lyric = clean;
                    }
                } catch (Exception ignored) {
                }
                // 只有拿到东西才落盘，失败的下次还能重试
                if (info.lyric != null && !info.lyric.isEmpty()) writeDisk(info);
            }
            final Info out = info;
            synchronized(LOADING) {
                LOADING.remove(rid);
            }
            // 只有真的拿到歌词才算“完整”，否则不写内存缓存，下次还能重拉
            if (out.lyric != null && !out.lyric.isEmpty()) {
                synchronized (CACHE) {
                    CACHE.put(rid, out);
                }
            }
            final List<Cb> waiting;
            synchronized (LOADING) {
                waiting = WAITERS.remove(rid);
            }
            if (waiting != null) {
                for (Cb w : waiting) UI.post(() -> w.onInfo(out));
            }
            if (cb != null) UI.post(() -> cb.onInfo(out));
        }).start();
    }

    private static File lrcFile(String rid) {
        String safe = rid == null ? "x" : rid.replaceAll("[^a-zA-Z0-9]", "_");
        if (safe.length() > 64) safe = safe.substring(0, 64);
        return new File(dir, safe + ".lrc");
    }

    private static Info readDisk(String rid) {
        if (dir == null) return null;
        try {
            File f = lrcFile(rid);
            if (!f.exists() || f.length() == 0) return null;
            Info info = new Info();
            info.rid = rid;
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String ver = r.readLine();
            if (!"VER\t3".equals(ver)) { r.close(); return null; }
            String cover = r.readLine();
            if (cover != null && cover.startsWith("COVER\t")) info.cover = cover.substring(6);
            String line;
            boolean firstData = true;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("SRC\t")) {
                    info.source = line.substring(4);
                    continue;
                }
                int p = line.indexOf('\t');
                if (p <= 0) continue;
                String rest = line.substring(p + 1);
                String body = rest;
                String words = null;
                int q = rest.indexOf('\t');
                if (q >= 0) {
                    body = rest.substring(0, q);
                    words = rest.substring(q + 1);
                }
                if (isMetaLine(body)) continue;
                if (words != null && !words.isEmpty()) {
                    info.lyric.add(new String[]{line.substring(0, p), body, words});
                } else {
                    info.lyric.add(new String[]{line.substring(0, p), body});
                }
            }
            r.close();
            if (info.lyric.isEmpty()) return null;
            return info;
        } catch (Exception e) {
            return null;
        }
    }

    /** 本地曲目：读取同目录同名 .lrc 侧car歌词（下载的歌词文件即可被识别） */
    private static Info localSidecar(String rid) {
        if (appCtx == null) return null;
        try {
            String uriStr = LocalMusic.localUri(rid);
            File lrc = null;
            if (uriStr.startsWith("file://")) {
                File f = new File(Uri.parse(uriStr).getPath());
                lrc = siblingLrc(f);
            } else {
                ContentResolver cr = appCtx.getContentResolver();
                String path = "";
                Cursor c = cr.query(Uri.parse(uriStr),
                        new String[]{MediaStore.MediaColumns.DATA}, null, null, null);
                if (c != null) {
                    if (c.moveToFirst()) {
                        int pi = c.getColumnIndex(MediaStore.MediaColumns.DATA);
                        if (pi >= 0) path = c.getString(pi);
                    }
                    c.close();
                }
                if (path != null && !path.isEmpty()) lrc = siblingLrc(new File(path));
            }
            if (lrc == null || !lrc.exists()) return null;

            Info info = new Info();
            info.rid = rid;
            info.source = "本地歌词";
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(lrc), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) parseLrc(line, info.lyric);
            r.close();
            return info.lyric.isEmpty() ? null : info;
        } catch (Exception e) {
            return null;
        }
    }

    private static File siblingLrc(File audio) {
        if (audio == null) return null;
        int dot = audio.getName().lastIndexOf('.');
        String base = dot > 0 ? audio.getName().substring(0, dot) : audio.getName();
        return new File(audio.getParentFile(), base + ".lrc");
    }

    private static void parseLrc(String line, List<String[]> out) {
        try {
            java.util.regex.Matcher tm = java.util.regex.Pattern
                    .compile("\\[(\\d{1,2}):(\\d{1,2})(?:\\.(\\d{1,2}))?\\]")
                    .matcher(line);
            List<Long> times = new ArrayList<>();
            int lastEnd = 0;
            while (tm.find()) {
                lastEnd = tm.end();
                long min = Long.parseLong(tm.group(1));
                long sec = Long.parseLong(tm.group(2));
                long frac = tm.group(3) == null ? 0 : Long.parseLong(tm.group(3));
                times.add(min * 60000 + sec * 1000 + frac * 100);
            }
            if (times.isEmpty()) return;
            String text = line.substring(lastEnd).trim();
            if (text.isEmpty() || text.startsWith("ti:") || text.startsWith("ar:")
                    || text.startsWith("al:") || text.startsWith("by:")) return;
            if (isMetaLine(text)) return;
            for (long ms : times) out.add(new String[]{String.valueOf(ms), text});
        } catch (Exception ignored) {
        }
    }

    /**
     * 歌词里的制作人员 / 版权声明行。
     * 平台给的 LRC 常把「作词 : xxx」「Vocal edited: 汝文博@SBMS Beijing」「SP: 百纳娱乐」
     * 全塞在 [00:00] 后面，不滤掉的话歌词舞台会先滚一串名单，特别出戏。
     */
    private static final String[] META_KEYS = {
            "作词", "作曲", "编曲", "编配", "制谱", "词曲", "词", "曲", "制作", "制作人",
            "监制", "出品", "出品人", "录音", "录音师", "混音", "混音师", "母带", "母带工程师",
            "和声", "和声编写", "和音", "吉他", "贝斯", "鼓", "弦乐", "键盘", "编程", "program",
            "企划", "统筹", "发行", "音乐总监", "艺术总监", "封面", "设计", "插画", "摄影",
            "导演", "剪辑", "配唱", "人声编辑", "人声", "伴唱", "演唱", "演奏", "钢琴",
            "大提琴", "小提琴", "中提琴", "二胡", "古筝", "笛子", "笛", "箫", "萨克斯",
            "op", "sp", "isrc", "upc", "厂牌", "版权", "声明", "特别鸣谢", "鸣谢", "感谢",
            "赞助", "技术支持", "宣传", "经纪", "词作者", "曲作者",
            "合声", "合声编写", "和音编写", "录音助理", "录音工程", "录音棚", "录音室",
            "录音制作", "录音师助理", "人声录音", "人声录音师", "人声录音棚", "人声录音室",
            "人声编辑", "人声制作", "特别支持", "词版权", "词版权管理方", "曲版权",
            "曲版权管理方", "版权管理方", "出品监制", "联合出品", "制作统筹", "音乐制作",
            "营销推广", "艺人统筹", "制作助理", "混音工程", "混音助理", "母带处理", "母带助理",
            "发行公司", "推广", "协力", "协助", "致谢", "配唱制作人", "音乐编辑", "后期"
    };

    private static final String[] SHORT_KEYS = {"词", "曲", "鼓", "笛", "箫", "琴"};

    private static final String[] META_PHRASES = {
            "未经许可", "请勿翻唱", "版权所有", "酷我音乐", "网易云音乐", "QQ音乐",
            "千千音乐", "歌词制作", "歌词编辑", "lrc by", "by:", "vocal edited",
            "mixed by", "mastered by", "produced by", "arranged by", "written by",
            "composed by", "lyrics by", "recorded by", "℗", "©", "all rights reserved",
            "未经著作人许可", "不得翻唱", "翻唱翻录", "翻录或使用", "未经允许", "禁止翻唱", "未经授权"
    };

    static boolean isMetaLine(String raw) {
        if (raw == null) return true;
        String t = raw.trim();
        if (t.isEmpty()) return true;

        String low = t.toLowerCase(java.util.Locale.ROOT);

        // 版权与制作声明，命中即丢
        for (String ph : META_PHRASES) {
            if (low.contains(ph)) return true;
        }
        // 带邮箱/工号的行基本是署名
        if (low.contains("@")) return true;
        // 酷狗 KRC 首行常是「歌名 (xxx) - 歌手」信息行（没冒号，以前会当第一句歌词唱）
        if (t.length() <= 50 && !t.contains("，") && !t.contains(",") && !t.contains("。")
                && !t.contains("？") && !t.contains("！") && !t.contains("?") && !t.contains("!")
                && t.matches("^.{1,42}\\s+-\\s+.{1,30}$")) return true;

        int cut = t.indexOf(':');
        int cut2 = t.indexOf('：');
        int p = cut < 0 ? cut2 : (cut2 < 0 ? cut : Math.min(cut, cut2));
        if (p <= 0) return false;

        String left = t.substring(0, p).trim();
        // 左边太长就不是字段名，是歌词里带冒号的句子
        if (left.length() > 12) return false;
        String norm = left.toLowerCase(java.util.Locale.ROOT)
                .replace(" ", "").replace("/", "").replace("、", "").replace("&", "");

        // 单字字段名只认精确匹配，否则「副歌：…」这种正常句子会被吃掉
        for (String k : SHORT_KEYS) {
            if (norm.equals(k)) return true;
        }
        if (norm.length() < 2) return false;
        for (String k : META_KEYS) {
            if (k.length() >= 2 && (norm.equals(k) || norm.endsWith(k))) return true;
        }
        // 「词版权管理方」「联合出品」「录音工程」等组合字段名
        if (norm.contains("版权") || norm.contains("出品") || norm.startsWith("录音")
                || norm.startsWith("人声") || norm.contains("统筹") || norm.contains("鸣谢")
                || norm.contains("监制") || norm.contains("制作")) return true;
        return false;
    }

    private static void writeDisk(Info info) {
        if (dir == null || info == null) return;
        try {
            File f = lrcFile(info.rid);
            FileOutputStream o = new FileOutputStream(f);
            o.write("VER\t3\n".getBytes("UTF-8"));
            o.write(("COVER\t" + (info.cover == null ? "" : info.cover) + "\n").getBytes("UTF-8"));
            o.write(("SRC\t" + (info.source == null ? "" : info.source) + "\n").getBytes("UTF-8"));
            for (String[] l : info.lyric) {
                String extra = (l.length > 2 && l[2] != null && !l[2].isEmpty()) ? ("\t" + l[2]) : "";
                o.write((l[0] + "\t" + l[1] + extra + "\n").getBytes("UTF-8"));
            }
            o.flush();
            o.close();
        } catch (Exception ignored) {
        }
    }
}