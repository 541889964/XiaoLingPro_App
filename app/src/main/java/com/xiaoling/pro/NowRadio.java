package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 此刻电台：把「此刻」（小时 + 天气）和「你」叠在一起临时生成一条电台流。
 * 和每日推荐的区别是——它是一次性的，播完即散，24 小时内听过的不会再出现。
 */
public final class NowRadio {

    public interface Cb {
        void onReady(int count, String why);
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static List<String[]> last = new ArrayList<>();
    private static String lastWhy = "";

    private NowRadio() {
    }

    public static List<String[]> lastList() {
        return last;
    }

    public static String lastWhy() {
        return lastWhy;
    }

    public static void start(final Context ctx, final WeatherService.Info w, final Cb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<String[]> list = build(ctx, w);
                UI.post(new Runnable() {
                    @Override
                    public void run() {
                        if (list.isEmpty()) {
                            if (cb != null) cb.onReady(0, "没凑出歌，检查一下网络");
                            return;
                        }
                        play(ctx, list);
                        if (cb != null) cb.onReady(list.size(), lastWhy);
                    }
                });
            }
        }).start();
    }

    private static List<String[]> build(Context ctx, WeatherService.Info w) {
        Set<String> heard = PlayLog.recentRids(ctx, 24);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<String[]> out = new ArrayList<>();

        List<String[]> pool = new ArrayList<>();
        ExclusiveAlgo.Result algo = ExclusiveAlgo.cached(ctx);
        if (algo != null) pool.addAll(algo.songs);
        pool.addAll(DailyRecommend.cached(ctx));

        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        String mood;
        if (hour < 6) mood = "深夜 助眠";
        else if (hour < 11) mood = "清晨 轻快";
        else if (hour < 14) mood = "午后 轻音乐";
        else if (hour < 19) mood = "下午 流行";
        else if (hour < 23) mood = "夜晚 抒情";
        else mood = "深夜 安静";

        if (w != null && "雨天".equals(w.scene())) mood = "雨 治愈";
        if (w != null && "炎热".equals(w.scene())) mood = "夏日 清爽";
        if (w != null && "寒冷".equals(w.scene())) mood = "温暖 民谣";

        try {
            pool.addAll(MusicApi.search(mood));
        } catch (Exception ignored) {
        }
        if (pool.size() < 18) {
            try {
                pool.addAll(MusicApi.search("热歌榜"));
            } catch (Exception ignored) {
            }
        }

        Collections.shuffle(pool, new Random(System.currentTimeMillis() / 60000));

        for (String[] s : pool) {
            if (out.size() >= 30) break;
            if (heard.contains(s[0])) continue;
            if (!seen.add(s[0])) continue;
            out.add(s);
        }
        // 全都听过（重度用户）就退回不去重，至少别空
        if (out.isEmpty()) {
            for (String[] s : pool) {
                if (out.size() >= 30) break;
                if (seen.add(s[0])) out.add(s);
            }
        }

        int skip = heard.size();
        last = out;
        lastWhy = "此刻电台 · " + mood.replace(" ", " ") + " · 避开 24 小时内听过的 " + skip + " 首";
        return out;
    }

    private static void play(Context ctx, List<String[]> list) {
        ArrayList<String> queue = new ArrayList<>();
        for (String[] s : list) queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
        Intent i = new Intent(ctx, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", 0);
        ctx.startService(i);
    }
}