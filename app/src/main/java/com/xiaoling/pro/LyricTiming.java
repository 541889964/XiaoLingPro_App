package com.xiaoling.pro;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌词节奏：优先用逐字时间（酷狗 KRC / 网易云 YRC 解出来的每个字起止时间），
 * 没有逐字时间才用估算。
 *
 * 估算的坑（上一版踩过两次）：
 *  - 固定 260ms/字 → 慢歌一句唱 6 秒、8 个字，2.5 秒字就染完了，干等 3.5 秒；
 *  - 直接拿「下一句时间 - 这一句」→ 一遇间奏，一句字慢慢爬十几秒。
 * 现在按整首歌的中位数语速（每字约多少毫秒）来估：正常句子差不多铺满到下一句，
 * 间奏句按字数×语速封顶，不会拖进间奏里。
 */
public final class LyricTiming {

    /** 没有任何上下文时的兜底语速：每个字约 360ms */
    public static final float DEFAULT_PACE = 360f;

    private LyricTiming() {
    }

    /** 折合多少「字」：汉字/假名/谚文算 1，拉丁字母数字算 0.55，标点不算 */
    public static double units(String text) {
        if (text == null) return 0;
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch)) continue;
            if (ch >= 0x2E80) cjk++;
            else if (Character.isLetterOrDigit(ch)) other++;
            else if (ch == '\uFF0C' || ch == '\u3002' || ch == ',' || ch == '.' || ch == '!' || ch == '?') continue;
            else other++;
        }
        return cjk + other * 0.55;
    }

    /**
     * 从整首歌词里估这首歌的语速（中位数 ms/字）。
     * 只用间距合理的句子算（1.2s ~ 20s），间奏句被自然排除。
     */
    public static float paceOf(List<String[]> lines) {
        if (lines == null || lines.size() < 3) return DEFAULT_PACE;
        List<Float> ratios = new ArrayList<>();
        for (int i = 0; i + 1 < lines.size(); i++) {
            long t0 = timeOf(lines.get(i));
            long t1 = timeOf(lines.get(i + 1));
            long gap = t1 - t0;
            if (gap < 1200 || gap > 20000) continue;
            double u = units(lines.get(i)[1]);
            if (u < 1.5 || u > 40) continue;
            float r = (float) (gap / u);
            if (r < 120f || r > 1400f) continue;
            ratios.add(r);
        }
        if (ratios.size() < 3) return DEFAULT_PACE;
        java.util.Collections.sort(ratios);
        float med = ratios.get(ratios.size() / 2);
        return Math.max(200f, Math.min(800f, med));
    }

    /** 一句大概要唱多久（毫秒），按整首语速估 */
    public static long vocalMs(String text, float pace) {
        if (pace <= 0) pace = DEFAULT_PACE;
        double u = units(text);
        if (u <= 0) return 1600;
        long ms = 260 + (long) (u * pace * 1.02);
        return Math.max(900, Math.min(18000, ms));
    }

    /** 这一句真正唱完的时间：按语速估，最多不超过下一句开口 */
    public static long vocalEnd(long start, long nextStart, String text, float pace) {
        long est = start + vocalMs(text, pace);
        if (nextStart > start) {
            // 平均字速估出来的句末常常比真实演唱短，于是「字已经跑完、人还在唱」。
            // 下一句的开始时间就是这一句唱完的时间，把句末往它身上靠，但留一口换气。
            long gap = nextStart - start;
            long tail = Math.max(160, Math.min(900, gap / 8));
            long target = nextStart - tail;
            if (est < target) est = Math.min(target, start + (long) (gap * 0.94f));
            return Math.min(est, nextStart - 60);
        }
        return est;
    }

    public static long vocalEnd(long start, long nextStart, String text) {
        return vocalEnd(start, nextStart, text, DEFAULT_PACE);
    }

    // ---------------- 逐字时间 ----------------

    /**
     * 编码为紧凑字符串："开始偏移,时长;开始偏移,时长;..."（相对本行行首，单位毫秒）
     * 每个字符一项，和歌词文本逐字对齐。
     */
    public static String encodeWords(long[] st, long[] du) {
        if (st == null || du == null || st.length == 0 || st.length != du.length) return "";
        StringBuilder sb = new StringBuilder(st.length * 9);
        for (int i = 0; i < st.length; i++) {
            if (i > 0) sb.append(';');
            sb.append(Math.max(0, st[i])).append(',').append(Math.max(0, du[i]));
        }
        return sb.toString();
    }

    /**
     * 解码逐字时间。返回 {starts[], ends[]}；不合法（数量对不上、空）返回 null。
     */
    public static long[][] decodeWords(String words, int charCount) {
        if (words == null || words.isEmpty() || charCount <= 0) return null;
        String[] parts = words.split(";");
        if (parts.length != charCount) return null;
        long[] st = new long[charCount];
        long[] en = new long[charCount];
        long prev = -1;
        for (int i = 0; i < charCount; i++) {
            String p = parts[i];
            int c = p.indexOf(',');
            if (c <= 0) return null;
            try {
                long s = Long.parseLong(p.substring(0, c).trim());
                long d = Long.parseLong(p.substring(c + 1).trim());
                if (s < 0) s = 0;
                if (d < 0) d = 0;
                if (s < prev) s = prev;
                prev = s;
                st[i] = s;
                en[i] = s + d;
            } catch (Exception e) {
                return null;
            }
        }
        return new long[][]{st, en};
    }

    /**
     * 把逐字时间从「相对行首」换算到绝对时间轴（整个歌词控件都以播放位置 ms 为时间轴）。
     *
     * KRC / YRC 经 MusicApi.parseWordLyric 解析后，store 里存的第 3 项都是相对本行行首
     * 的偏移（首字从 0 开始）。这里统一加上行首时间；同时兼容极少数直接给绝对时间的
     * 旧数据（首字偏移已经落在行首之后）。
     *
     * @param lineStart 本行行首时间（ms）
     * @param wt        decodeWords() 的结果 {starts[], ends[]}（相对行首）
     * @return {绝对起唱[], 绝对唱完[]}；数据不合法返回 null
     */
    public static float[][] absoluteWords(long lineStart, long[][] wt) {
        if (wt == null || wt[0] == null || wt[1] == null) return null;
        int n = wt[0].length;
        if (n == 0 || wt[1].length != n) return null;
        long base = (lineStart > 0 && wt[0][0] >= lineStart) ? 0 : lineStart;
        float[] cs = new float[n];
        float[] ce = new float[n];
        for (int k = 0; k < n; k++) {
            cs[k] = base + wt[0][k];
            ce[k] = Math.max(cs[k] + 30f, base + wt[1][k]);
        }
        return new float[][]{cs, ce};
    }

    /** 有逐字时间时，一句真正唱到哪（ms，绝对时间轴）：最后一个字结束 + 余韵，不越过下一句 */
    public static long wordsEnd(long lineStart, long nextStart, long[][] wt, long holdMs) {
        if (wt == null || wt[1] == null || wt[1].length == 0) return lineStart;
        long base = (lineStart > 0 && wt[0][0] >= lineStart) ? 0 : lineStart;
        long maxEnd = 0;
        for (int k = 0; k < wt[1].length; k++) maxEnd = Math.max(maxEnd, wt[1][k]);
        long end = base + maxEnd + holdMs;
        if (nextStart > lineStart) end = Math.min(end, nextStart - 60);
        return Math.max(lineStart + 300, end);
    }

    static long timeOf(String[] line) {
        try {
            return Long.parseLong(line[0]);
        } catch (Exception e) {
            return 0;
        }
    }
}