package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * AI 私有记忆档案：把本机听过的歌、收藏、解析过的作品编成可追问的记忆。
 * 全部存在本机私有 prefs，不上传；AI 对话时取最近若干条作为上下文，也可在「记忆」面板查看。
 */
public final class AiMemory {

    private static final String PREFS = "ai_memory";
    private static final String KEY = "json";
    private static final int MAX = 40;

    public static final String SONG = "听过";
    public static final String FAV = "收藏";
    public static final String PARSED = "解析";

    private AiMemory() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONArray load(Context c) {
        try {
            String s = sp(c).getString(KEY, "");
            if (s.isEmpty()) return new JSONArray();
            return (JSONArray) new JSONTokener(s).nextValue();
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void save(Context c, JSONArray arr) {
        sp(c).edit().putString(KEY, arr.toString()).apply();
    }

    /** 记录一条记忆；同 kind+title+sub 去重，最新排最前 */
    public static synchronized void add(Context c, String kind, String title, String sub) {
        if (title == null || title.isEmpty()) return;
        try {
            JSONArray arr = load(c);
            JSONArray kept = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                boolean same = kind.equals(o.optString("kind", ""))
                        && title.equals(o.optString("title", ""))
                        && (sub == null ? "" : sub).equals(o.optString("sub", ""));
                if (!same) kept.put(o);
            }
            JSONObject item = new JSONObject();
            item.put("kind", kind);
            item.put("title", title);
            item.put("sub", sub == null ? "" : sub);
            item.put("time", System.currentTimeMillis());
            JSONArray out = new JSONArray();
            out.put(item);
            for (int i = 0; i < kept.length() && out.length() < MAX; i++) out.put(kept.optJSONObject(i));
            save(c, out);
        } catch (Exception ignored) {
        }
    }

    public static void recordSong(Context c, String rid, String title, String singer) {
        add(c, SONG, title, singer == null ? "" : singer);
    }

    public static void recordFavorite(Context c, String title, String singer) {
        add(c, FAV, title, singer == null ? "" : singer);
    }

    public static void recordParsed(Context c, String title) {
        add(c, PARSED, title, "");
    }

    /** 列表项：kind / title / sub / 展示时间 */
    public static List<String[]> list(Context c) {
        List<String[]> out = new ArrayList<>();
        JSONArray arr = load(c);
        SimpleDateFormat df = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            long t = o.optLong("time", 0);
            String when = t > 0 ? df.format(new Date(t)) : "";
            out.add(new String[]{o.optString("kind", ""), o.optString("title", ""),
                    o.optString("sub", ""), when});
        }
        return out;
    }

    /** 拼进系统提示词的记忆摘要（最近 8 条） */
    public static String digest(Context c) {
        List<String[]> all = list(c);
        if (all.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int n = Math.min(8, all.size());
        for (int i = 0; i < n; i++) {
            String[] x = all.get(i);
            sb.append("- [").append(x[0]).append("] ").append(x[1]);
            if (!x[2].isEmpty()) sb.append("（").append(x[2]).append("）");
            sb.append('\n');
        }
        return sb.toString();
    }

    public static void clear(Context c) {
        save(c, new JSONArray());
    }
}
