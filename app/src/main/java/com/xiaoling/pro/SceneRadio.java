package com.xiaoling.pro;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * 场景电台：一键把整个 App 切到另一种气质。
 *
 * 不只是换搜索词——每个场景有自己的关键词组、播放条数、专注时长，
 * 主页的强调色也会跟着换（MainActivity 读 accent）。
 */
public final class SceneRadio {

    public static final class Scene {
        public final String key;
        public final String name;
        public final String[] words;
        public final int accent;
        public final boolean focus;

        Scene(String key, String name, int accent, boolean focus, String... words) {
            this.key = key;
            this.name = name;
            this.accent = accent;
            this.focus = focus;
            this.words = words;
        }
    }

    public static final Scene[] ALL = {
            new Scene("commute", "通勤", 0xFFFFB387, false, "华语 轻快", "流行 节奏", "上班 路上"),
            new Scene("latenight", "深夜", 0xFF8FA8FF, false, "深夜 安静", "钢琴 舒缓", "华语 慢歌"),
            new Scene("rainy", "雨天", 0xFF8FD3FF, false, "雨天 治愈", "钢琴 雨", "民谣 安静"),
            new Scene("workout", "运动", 0xFFFF7A6B, false, "运动 燃", "电子 节奏", "嘻哈 高能"),
            new Scene("focus", "专注", 0xFF7BE0B0, true, "纯音乐 专注", "lo-fi 学习", "轻音乐 工作"),
            // accent 为 0 表示这不是场景，而是「同频」这个入口，点了走另一套逻辑
            new Scene("samewave", "同频", 0, false),
    };

    private SceneRadio() {
    }

    public static Scene find(String key) {
        for (Scene s : ALL) if (s.key.equals(key)) return s;
        return null;
    }

    public static Scene current(Context c) {
        String k = c.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .getString("scene", "");
        return k == null || k.isEmpty() ? null : find(k);
    }

    public static void set(Context c, String key) {
        c.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .edit().putString("scene", key).apply();
    }

    public static void clear(Context c) {
        c.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .edit().remove("scene").apply();
    }

    /** 场景的强调色；没选场景就用时间感应的颜色 */
    public static int accent(Context c, int fallback) {
        Scene s = current(c);
        return s == null || s.accent == 0 ? fallback : s.accent;
    }

    /** 拼一批歌：每个关键词取若干，去重后打散 */
    public static List<String[]> songs(Scene s, int perWord) {
        List<String[]> out = new ArrayList<>();
        if (s == null || s.words.length == 0) return out;
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (String w : s.words) {
            try {
                List<String[]> r = MusicApi.search(w);
                int n = 0;
                for (String[] song : r) {
                    if (n >= perWord) break;
                    if (song[0] == null || seen.contains(song[0])) continue;
                    seen.add(song[0]);
                    out.add(song);
                    n++;
                }
            } catch (Exception ignored) {
            }
        }
        // 打散：同一首歌不要总是同一个位置
        java.util.Collections.shuffle(out, new java.util.Random(System.currentTimeMillis()));
        return out;
    }
}