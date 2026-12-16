package com.xiaoling.pro;

/**
 * 歌词节奏估算。
 *
 * 之前逐字染色 / 进度条都拿「下一句的时间 - 这一句的时间」当唱词时长：
 * 一遇到间奏（10 秒空白），这一句的字要慢慢染十秒，看起来就是“歌词对不上”。
 * 现在按字数估一个真实演唱时长：中文约 260ms/字，英文按 0.55 折算，最少 0.9s。
 * 下一句来得早，就用下一句的时间封顶，保证不拖到下一句身上。
 */
public final class LyricTiming {

    private LyricTiming() {
    }

    /** 一句大概要唱多久（毫秒） */
    public static long vocalMs(String text) {
        if (text == null) return 1600;
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch)) continue;
            // 假名 / 谚文 / 汉字都算一个音节
            if (ch >= 0x2E80) cjk++;
            else if (Character.isLetterOrDigit(ch)) other++;
            else if (ch == '，' || ch == '。' || ch == ',' || ch == '.') continue;
            else other++;
        }
        double units = cjk + other * 0.55;
        if (units <= 0) return 1600;
        long ms = 380 + (long) (units * 262);
        return Math.max(900, Math.min(16000, ms));
    }

    /** 这一句真正唱完的时间：按字数估，最多不超过下一句开口的时间 */
    public static long vocalEnd(long start, long nextStart, String text) {
        long est = start + vocalMs(text);
        if (nextStart > start) return Math.min(nextStart, est);
        return est;
    }

    /** 现在是间奏吗：当前句早唱完了，离下一句还有一大截 */
    public static boolean inBreak(long pos, long start, long nextStart, String text) {
        if (nextStart <= start) return false;
        return pos > start + vocalMs(text) + 900 && nextStart - pos > 2200;
    }
}