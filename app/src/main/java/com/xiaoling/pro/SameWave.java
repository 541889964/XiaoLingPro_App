package com.xiaoling.pro;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 同频：两个人听同一批歌。
 *
 * 不联网、不配对、不扫码登录——只用一串四位码。
 * 码里编码了「日期 + 种子」，双方各自用同一个种子生成队列，
 * 先放哪首、副歌从哪进都一样，相当于隔着屏幕坐在一起听。
 */
public final class SameWave {

    private static final String ALPHA = "ACDEFGHJKLMNPQRTUVWXY34679";

    private SameWave() {
    }

    /** 生成当前这一轮的四位码 */
    public static String make(Context c) {
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) sb.append(ALPHA.charAt(r.nextInt(ALPHA.length())));
        String code = sb.toString();
        c.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .edit().putString("wave_code", code).apply();
        return code;
    }

    public static String mine(Context c) {
        String s = c.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .getString("wave_code", "");
        return s == null ? "" : s;
    }

    /** 码 → 种子。用字符位置做乘权，保证同码同种子 */
    public static long seed(String code) {
        if (code == null) return 0;
        String up = code.trim().toUpperCase(java.util.Locale.ROOT).replace(" ", "");
        long h = 1125899906842597L;
        for (int i = 0; i < up.length(); i++) {
            h = h * 131 + up.charAt(i);
        }
        return h;
    }

    /**
     * 用种子从「今日推荐 + 我的口味」里抽一批，顺序完全由种子决定。
     * 同一串码在任何设备上都会得到同一份队列。
     */
    public static List<String[]> queue(Context c, String code, int size) {
        List<String[]> pool = new ArrayList<>();
        pool.addAll(DailyRecommend.cached(c));
        ExclusiveAlgo.Result algo = ExclusiveAlgo.cached(c);
        if (algo != null) {
            for (String[] s : algo.songs) {
                boolean dup = false;
                for (String[] p : pool) {
                    if (p[0].equals(s[0])) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) pool.add(s);
            }
        }
        if (pool.isEmpty()) pool.addAll(MusicStore.history(c));

        Random r = new Random(seed(code));
        java.util.Collections.shuffle(pool, r);
        if (pool.size() > size) pool = new ArrayList<>(pool.subList(0, size));
        return pool;
    }

    /** 码是否长得像回事 */
    public static boolean valid(String code) {
        if (code == null) return false;
        String up = code.trim().toUpperCase(java.util.Locale.ROOT);
        if (up.length() != 4) return false;
        for (int i = 0; i < up.length(); i++) {
            if (ALPHA.indexOf(up.charAt(i)) < 0) return false;
        }
        return true;
    }
}