package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 音乐记忆：给每首歌钉一个「第一次听它的时候」。
 *
 * 别的播放器只记播放次数，这里记的是当时的时间、天气、城市——
 * 「你第一次听它是在 12 月 16 日的雨天，益阳」。
 * 播放页和主页都会用到，数据只记第一次，之后不覆盖。
 */
public final class MusicMemory {

    private static final String SP = "music_mem";
    private static final int MAX = 400;

    private MusicMemory() {
    }

    /** 播放时调用；只有第一次会真正写入 */
    public static void note(Context c, String rid, String name) {
        if (rid == null || rid.isEmpty()) return;
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            if (sp.contains(rid)) return;

            WeatherService.Info w = WeatherService.cached(c);
            String scene = w == null ? "" : w.scene();
            String city = w == null ? "" : w.city;

            String val = System.currentTimeMillis() + "|" + scene + "|" + city + "|"
                    + (name == null ? "" : name.replace("|", " "));
            SharedPreferences.Editor e = sp.edit().putString(rid, val);

            // 顺手清掉最老的几条，别让它无限长
            if (sp.getAll().size() > MAX) {
                String oldestKey = null;
                long oldest = Long.MAX_VALUE;
                for (Map.Entry<String, ?> en : sp.getAll().entrySet()) {
                    long ts = parseTs(String.valueOf(en.getValue()));
                    if (ts < oldest) {
                        oldest = ts;
                        oldestKey = en.getKey();
                    }
                }
                if (oldestKey != null) e.remove(oldestKey);
            }
            e.apply();
        } catch (Exception ignored) {
        }
    }

    private static long parseTs(String v) {
        int p = v.indexOf('|');
        if (p <= 0) return 0;
        try {
            return Long.parseLong(v.substring(0, p));
        } catch (Exception e) {
            return 0;
        }
    }

    /** 「12 月 16 日 · 雨天 · 益阳」这种一句话 */
    public static String line(Context c, String rid) {
        try {
            String v = c.getSharedPreferences(SP, Context.MODE_PRIVATE).getString(rid, "");
            if (v == null || v.isEmpty()) return "";
            String[] f = v.split("\\|", -1);
            if (f.length < 4) return "";
            long ts = Long.parseLong(f[0]);
            String scene = f[1];
            String city = f[2];

            Calendar now = Calendar.getInstance();
            Calendar then = Calendar.getInstance();
            then.setTime(new Date(ts));

            String when;
            if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                    && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) {
                when = "今天 " + new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(ts));
            } else {
                when = new SimpleDateFormat("M 月 d 日", Locale.CHINA).format(new Date(ts));
            }

            StringBuilder sb = new StringBuilder(when);
            if (!scene.isEmpty()) sb.append(" 的").append(scene);
            if (!city.isEmpty()) sb.append(" · ").append(city);
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 最近记住的一首，给主页卡片用：{rid, name, line} */
    public static String[] latest(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            String bestKey = null;
            long best = -1;
            for (Map.Entry<String, ?> en : sp.getAll().entrySet()) {
                long ts = parseTs(String.valueOf(en.getValue()));
                if (ts > best) {
                    best = ts;
                    bestKey = en.getKey();
                }
            }
            if (bestKey == null) return null;
            String v = sp.getString(bestKey, "");
            String[] f = v == null ? new String[0] : v.split("\\|", -1);
            String name = f.length >= 4 ? f[3] : "";
            return new String[]{bestKey, name, line(c, bestKey)};
        } catch (Exception e) {
            return null;
        }
    }

    /** 一共记住多少首，作为卡片副标题的一个数字 */
    public static int count(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE).getAll().size();
    }

    /** 最近记住的若干首，按时间倒序 */
    public static List<String[]> recent(Context c, int limit) {
        List<String[]> out = new ArrayList<>();
        try {
            SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
            List<Map.Entry<String, ?>> all = new ArrayList<>(sp.getAll().entrySet());
            all.sort((a, b) -> Long.compare(parseTs(String.valueOf(b.getValue())),
                    parseTs(String.valueOf(a.getValue()))));
            for (int i = 0; i < Math.min(limit, all.size()); i++) {
                Map.Entry<String, ?> en = all.get(i);
                String[] f = String.valueOf(en.getValue()).split("\\|", -1);
                String name = f.length >= 4 ? f[3] : "";
                out.add(new String[]{en.getKey(), name, line(c, en.getKey())});
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}