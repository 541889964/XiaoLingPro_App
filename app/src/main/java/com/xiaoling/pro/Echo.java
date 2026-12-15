package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 声音记忆。
 * 每个人对时间段都有固定的「声纹」：早上七点你反复听的是那几首，
 * 凌晨一点又是另外几首。这个功能把这个规律挖出来，并且直接重放。
 *
 * 不是「最近播放」，也不是「猜你喜欢」——是「你在这个钟点通常会听的那批歌」。
 */
public final class Echo {

    public interface Cb {
        void onReady(int count, String line);
    }

    private Echo() {
    }

    /** 这个钟点有没有记忆：返回描述，没数据返回空串 */
    public static String hint(Context c) {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String who = PlayLog.topArtist(c, hour);
        if (who.isEmpty()) {
            // 相邻两个小时也认，人的作息不会卡在整点
            who = PlayLog.topArtist(c, (hour + 23) % 24);
            if (who.isEmpty()) who = PlayLog.topArtist(c, (hour + 1) % 24);
        }
        if (who.isEmpty()) return "";
        return PlayLog.label(hour) + "这个点，你常在听 " + who;
    }

    public static void play(final Context ctx, final Cb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<String[]> list = build(ctx);
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        if (list.isEmpty()) {
                            if (cb != null) cb.onReady(0, "这个钟点还没攒下记忆，多听几天就有了");
                            return;
                        }
                        ArrayList<String> queue = new ArrayList<>();
                        for (String[] s : list) queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
                        Intent i = new Intent(ctx, MusicService.class);
                        i.setAction("PLAY_QUEUE");
                        i.putStringArrayListExtra("queue", queue);
                        i.putExtra("index", 0);
                        ctx.startService(i);
                        if (cb != null) cb.onReady(list.size(), Echo.line(ctx));
                    }
                });
            }
        }).start();
    }

    private static String line(Context c) {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String who = PlayLog.topArtist(c, hour);
        if (who.isEmpty()) return "把这个钟点常听的歌翻出来";
        return PlayLog.label(hour) + "常听 " + who + "，按记忆排的";
    }

    private static List<String[]> build(Context ctx) {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        // 越接近当前钟点，权重越高；跨 6 小时的桶丢掉
        int[] order = {hour, (hour + 23) % 24, (hour + 1) % 24, (hour + 22) % 24, (hour + 2) % 24};

        LinkedHashSet<String> singers = new LinkedHashSet<>();
        for (int h : order) {
            String who = PlayLog.topArtist(ctx, h);
            if (!who.isEmpty()) singers.add(who);
            if (singers.size() >= 4) break;
        }

        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<String[]> out = new ArrayList<>();

        // 先放这个钟点相关歌手
        for (String who : singers) {
            try {
                for (String[] s : MusicApi.search(who)) {
                    if (out.size() >= 18) break;
                    if (seen.add(s[0])) out.add(s);
                }
            } catch (Exception ignored) {
            }
            if (out.size() >= 18) break;
        }

        // 不够就用收藏和最近播放补，保证一定有东西放
        if (out.size() < 12) {
            for (String[] s : MusicStore.favorites(ctx)) {
                if (out.size() >= 18) break;
                if (seen.add(s[0])) out.add(s);
            }
        }
        if (out.size() < 8) {
            HashSet<String> skip = new HashSet<>();
            for (String[] s : out) skip.add(s[0]);
            for (String[] s : MusicStore.history(ctx)) {
                if (out.size() >= 18) break;
                if (skip.contains(s[0])) continue;
                if (seen.add(s[0])) out.add(s);
            }
        }
        return out;
    }
}