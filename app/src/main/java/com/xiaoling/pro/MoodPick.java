package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 心情推荐。
 * 不问你「想听什么歌」，问「你现在什么心情」——因为人知道自己烦，但不知道要听哪首。
 * 六种心情各自对应一组情绪词 + 一组硬约束（BPM 感、语种倾向），
 * 搜完再按你的口味重排，避免六个心情点下去出来六批一样的抖音热歌。
 */
public final class MoodPick {

    public static final String[] MOODS = {"开心", "难过", "emo", "专注", "想燥", "温柔"};
    public static final String[] ICONS = {"spark", "heart", "moon", "layers", "bolt", "star"};
    public static final String[] SUBS = {
            "把好心情放大", "允许自己丧一会儿", "夜里那点想不通",
            "别有人声打断思路", "需要一点电", "轻轻的，别吵"};

    public interface Cb {
        void onReady(int count, String mood);
    }

    private MoodPick() {
    }

    /** 每种心情的搜索词组合 */
    private static String[] keys(String mood) {
        switch (mood) {
            case "开心":
                return new String[]{"快乐 阳光", "轻快 流行", "甜 恋爱"};
            case "难过":
                return new String[]{"失恋 伤感", "慢歌 治愈", "想你"};
            case "emo":
                return new String[]{"深夜 emo", "孤独 华语", "遗憾"};
            case "专注":
                return new String[]{"纯音乐 钢琴", "白噪音 专注", "轻音乐 学习"};
            case "想燥":
                return new String[]{"热血 摇滚", "节奏 电子", "动感 说唱"};
            default:
                return new String[]{"温柔 民谣", "安静的 女声", "轻 治愈"};
        }
    }

    public static void pick(final Context ctx, final String mood, final Cb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<String[]> list = build(ctx, mood);
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        if (list.isEmpty()) {
                            if (cb != null) cb.onReady(0, mood);
                            return;
                        }
                        play(ctx, list);
                        if (cb != null) cb.onReady(list.size(), mood);
                    }
                });
            }
        }).start();
    }

    private static List<String[]> build(Context ctx, String mood) {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<String[]> pool = new ArrayList<>();
        for (String k : keys(mood)) {
            try {
                for (String[] s : MusicApi.search(k)) {
                    if (seen.add(s[0])) pool.add(s);
                }
            } catch (Exception ignored) {
            }
            if (pool.size() >= 40) break;
        }

        // 口味微调：常听歌手 / 收藏的往前提，剩下的保持搜索顺序（心情本身就是筛子）
        HashSet<String> fav = new HashSet<>();
        for (String[] s : MusicStore.favorites(ctx)) fav.add(s[0]);
        HashSet<String> singers = new HashSet<>();
        for (String[] s : MusicStore.favorites(ctx)) {
            if (s[2] != null && !s[2].isEmpty()) singers.add(s[2]);
        }
        for (String[] s : MusicStore.history(ctx)) {
            if (s[2] != null && !s[2].isEmpty()) singers.add(s[2]);
        }

        List<String[]> head = new ArrayList<>();
        List<String[]> tail = new ArrayList<>();
        for (String[] s : pool) {
            if (fav.contains(s[0]) || singers.contains(s[2])) head.add(s);
            else tail.add(s);
        }
        List<String[]> all = new ArrayList<>(head);
        all.addAll(tail);

        // 同歌手最多两首，保持听感变化
        List<String[]> out = new ArrayList<>();
        java.util.HashMap<String, Integer> per = new java.util.HashMap<>();
        for (String[] s : all) {
            if (out.size() >= 25) break;
            String who = s[2] == null ? "" : s[2];
            int n = per.getOrDefault(who, 0);
            if (!who.isEmpty() && n >= 2) continue;
            per.put(who, n + 1);
            out.add(s);
        }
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