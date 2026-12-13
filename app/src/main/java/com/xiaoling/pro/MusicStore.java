package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 本地存储：收藏、播放历史、搜索历史、偏好设置。
 * 用「字段间 \u0001 分隔 / 记录间 \n 分隔」的扁平串存，简单可靠，不依赖额外库。
 */
public class MusicStore {

    private static final String PREF = "xlp_store";
    private static final String SEP = "\u0001";

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static List<String[]> read(Context c, String key) {
        List<String[]> out = new ArrayList<>();
        String raw = sp(c).getString(key, "");
        if (raw == null || raw.isEmpty()) return out;
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (String line : raw.split("\n")) {
            if (line.isEmpty()) continue;
            String[] p = line.split(SEP, -1);
            if (p.length < 3 || p[0].isEmpty()) continue;
            if (!seen.add(p[0])) continue;   // 旧版本可能写进重复项，读的时候顺手去重
            out.add(new String[]{p[0], p[1], p[2]});
        }
        return out;
    }

    private static void write(Context c, String key, List<String[]> list) {
        StringBuilder sb = new StringBuilder();
        for (String[] item : list) {
            sb.append(sanitize(item[0])).append(SEP)
                    .append(sanitize(item[1])).append(SEP)
                    .append(sanitize(item[2])).append("\n");
        }
        sp(c).edit().putString(key, sb.toString()).apply();
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        return s.replace("\n", " ").replace(SEP, " ");
    }

    // ================= 收藏 =================
    public static List<String[]> favorites(Context c) {
        return read(c, "fav");
    }

    public static boolean isFavorite(Context c, String rid) {
        if (rid == null) return false;
        for (String[] s : favorites(c)) if (rid.equals(s[0])) return true;
        return false;
    }

    public static boolean toggleFavorite(Context c, String rid, String name, String singer) {
        if (rid == null || rid.isEmpty()) return false;
        List<String[]> list = favorites(c);
        // 边遍历边 remove 会踩迭代器，这里改成按下标删
        for (int i = 0; i < list.size(); i++) {
            if (rid.equals(list.get(i)[0])) {
                list.remove(i);
                write(c, "fav", list);
                return false;
            }
        }
        list.add(0, new String[]{rid, name == null ? "" : name, singer == null ? "" : singer});
        write(c, "fav", list);
        return true;
    }

    public static void removeFavorite(Context c, String rid) {
        if (rid == null || rid.isEmpty()) return;
        List<String[]> list = favorites(c);
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            if (rid.equals(list.get(i)[0])) {
                list.remove(i);
                changed = true;
                i--;
            }
        }
        if (changed) write(c, "fav", list);
    }

    // ================= 最近播放 =================
    public static List<String[]> history(Context c) {
        return read(c, "history");
    }

    public static void addHistory(Context c, String rid, String name, String singer) {
        if (rid == null || rid.isEmpty()) return;
        List<String[]> list = history(c);
        for (int i = 0; i < list.size(); i++) {
            if (rid.equals(list.get(i)[0])) {
                list.remove(i);
                break;
            }
        }
        list.add(0, new String[]{rid, name == null ? "" : name, singer == null ? "" : singer});
        while (list.size() > 50) list.remove(list.size() - 1);
        write(c, "history", list);
    }

    public static void removeHistory(Context c, String rid) {
        List<String[]> list = history(c);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i)[0].equals(rid)) {
                list.remove(i);
                break;
            }
        }
        write(c, "history", list);
    }

    public static void clearHistory(Context c) {
        sp(c).edit().remove("history").apply();
    }

    // ================= 搜索历史 =================
    public static List<String> keywords(Context c) {
        List<String> out = new ArrayList<>();
        String raw = sp(c).getString("kw", "");
        if (raw == null || raw.isEmpty()) return out;
        for (String s : raw.split("\n")) {
            String v = cleanKeyword(s);
            if (!v.isEmpty() && !out.contains(v)) out.add(v);
        }
        return out;
    }

    /** 去零宽字符、去空白，避免标签又空又占位 */
    private static String cleanKeyword(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\u200B' || ch == '\u200C' || ch == '\u200D' || ch == '\uFEFF') continue;
            sb.append(ch);
        }
        return sb.toString().trim();
    }

    public static void addKeyword(Context c, String kw) {
        if (kw == null) return;
        kw = cleanKeyword(kw);
        if (kw.isEmpty() || kw.length() > 30) return;
        List<String> list = keywords(c);
        list.remove(kw);
        list.add(0, kw);
        while (list.size() > 12) list.remove(list.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String s : list) sb.append(s.replace("\n", " ")).append("\n");
        sp(c).edit().putString("kw", sb.toString()).apply();
    }

    public static void clearKeywords(Context c) {
        sp(c).edit().remove("kw").apply();
    }

    // ================= 偏好 =================
    public static int getInt(Context c, String key, int def) {
        return sp(c).getInt(key, def);
    }

    public static void setInt(Context c, String key, int value) {
        sp(c).edit().putInt(key, value).apply();
    }

    public static float getFloat(Context c, String key, float def) {
        return sp(c).getFloat(key, def);
    }

    public static void setFloat(Context c, String key, float value) {
        sp(c).edit().putFloat(key, value).apply();
    }
}