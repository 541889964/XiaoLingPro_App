package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

/**
 * 听歌轨迹：24 小时分布、最近 24 小时去重用的曲目、每小时最常听的歌手。
 * 数据很轻，只存计数和最近 300 条，不碰音频。
 */
public final class PlayLog {

    private static final String SP = "play_log";

    private PlayLog() {
    }

    /** 每次真正开播时埋一个点 */
    public static void log(Context c, String rid, String name, String singer) {
        if (c == null || rid == null || rid.isEmpty()) return;
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);

            int[] hours = hours(c);
            if (hour >= 0 && hour < 24) hours[hour]++;
            StringBuilder hs = new StringBuilder();
            for (int i = 0; i < 24; i++) {
                if (i > 0) hs.append(',');
                hs.append(hours[i]);
            }

            long now = System.currentTimeMillis();
            String old = sp.getString("recent", "");
            String line = rid + "|" + now;
            String merged = line + "\n" + old;
            String[] arr = merged.split("\n");
            StringBuilder keep = new StringBuilder();
            int n = 0;
            for (String l : arr) {
                if (l == null || l.trim().isEmpty()) continue;
                if (n >= 300) break;
                keep.append(l).append('\n');
                n++;
            }

            JSONObject ha;
            try {
                ha = new JSONObject(sp.getString("ha", "{}"));
            } catch (Exception e) {
                ha = new JSONObject();
            }
            JSONObject h = ha.optJSONObject(String.valueOf(hour));
            if (h == null) h = new JSONObject();
            String who = singer == null || singer.trim().isEmpty() ? "未知" : singer.trim();
            try {
                h.put(who, h.optInt(who) + 1);
                ha.put(String.valueOf(hour), h);
            } catch (Exception ignored) {
            }

            sp.edit().putString("hours", hs.toString())
                    .putString("recent", keep.toString())
                    .putString("ha", ha.toString())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * 结算上一首：播到哪儿、是被跳过还是听完。
     * 这是推荐算法最值钱的信号——跳过说明这首不合胃口，听完说明对了。
     */
    public static void settle(Context c, String rid, boolean skipped, boolean completed) {
        if (c == null || rid == null || rid.isEmpty()) return;
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            String old = sp.getString("verdict", "");
            StringBuilder sb = new StringBuilder();
            sb.append(rid).append('|').append(skipped ? 1 : 0).append('|')
                    .append(completed ? 1 : 0).append('\n');
            String[] arr = (sb.toString() + old).split("\n");
            StringBuilder keep = new StringBuilder();
            int n = 0;
            for (String l : arr) {
                if (l == null || l.trim().isEmpty()) continue;
                if (n >= 400) break;
                keep.append(l).append('\n');
                n++;
            }
            sp.edit().putString("verdict", keep.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** rid -> 跳过次数 */
    public static java.util.Map<String, Integer> skips(Context c) {
        java.util.HashMap<String, Integer> out = new java.util.HashMap<>();
        String s = c.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("verdict", "");
        for (String l : s.split("\n")) {
            String[] f = l.split("\\|");
            if (f.length < 3) continue;
            if (!"1".equals(f[1])) continue;
            out.merge(f[0], 1, Integer::sum);
        }
        return out;
    }

    /** rid -> 完整听完次数 */
    public static java.util.Map<String, Integer> finishes(Context c) {
        java.util.HashMap<String, Integer> out = new java.util.HashMap<>();
        String s = c.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("verdict", "");
        for (String l : s.split("\n")) {
            String[] f = l.split("\\|");
            if (f.length < 3) continue;
            if (!"1".equals(f[2])) continue;
            out.merge(f[0], 1, Integer::sum);
        }
        return out;
    }

    /** 24 个桶的播放计数 */
    public static int[] hours(Context c) {
        int[] out = new int[24];
        String s = c.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("hours", "");
        if (s.isEmpty()) return out;
        String[] parts = s.split(",");
        for (int i = 0; i < 24 && i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public static int total(Context c) {
        int sum = 0;
        for (int v : hours(c)) sum += v;
        return sum;
    }

    /** 最近 N 小时听过的曲目 rid，用于“此刻电台”去重 */
    public static Set<String> recentRids(Context c, int hoursBack) {
        HashSet<String> out = new HashSet<>();
        long since = System.currentTimeMillis() - hoursBack * 3600_000L;
        String s = c.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("recent", "");
        for (String l : s.split("\n")) {
            int p = l.lastIndexOf('|');
            if (p <= 0) continue;
            try {
                long ts = Long.parseLong(l.substring(p + 1).trim());
                if (ts >= since) out.add(l.substring(0, p));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** 某个小时听得最多的歌手 */
    public static String topArtist(Context c, int hour) {
        try {
            JSONObject ha = new JSONObject(c.getSharedPreferences(SP, Context.MODE_PRIVATE)
                    .getString("ha", "{}"));
            JSONObject h = ha.optJSONObject(String.valueOf(hour));
            if (h == null) return "";
            String best = "";
            int bestN = 0;
            java.util.Iterator<String> it = h.keys();
            while (it.hasNext()) {
                String k = it.next();
                int v = h.optInt(k);
                if (v > bestN) {
                    bestN = v;
                    best = k;
                }
            }
            return best;
        } catch (Exception e) {
            return "";
        }
    }

    /** 最活跃的小时（-1 表示还没数据） */
    public static int peakHour(Context c) {
        int[] h = hours(c);
        int best = -1;
        int n = 0;
        for (int i = 0; i < 24; i++) {
            if (h[i] > n) {
                n = h[i];
                best = i;
            }
        }
        return best;
    }

    public static String label(int hour) {
        if (hour < 5) return "凌晨";
        if (hour < 8) return "清晨";
        if (hour < 11) return "上午";
        if (hour < 14) return "中午";
        if (hour < 18) return "下午";
        if (hour < 21) return "傍晚";
        if (hour < 24) return "夜里";
        return "";
    }
}