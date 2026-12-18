package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 本地存储：收藏、播放历史、搜索历史、偏好设置。
 * 用「字段间 \u0001 分隔 / 记录间 \n 分隔」的扁平串存，简单可靠，不依赖额外库。
 */
public class MusicStore {

    private static final String PREF = "xlp_store";
    /** AI 歌单新增/删除时发出，首页监听后立即重绘，无需大退重进。 */
    public static final String ACTION_AI_PLAYLISTS = "com.xiaoling.pro.AI_PLAYLISTS_CHANGED";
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

    // ================= AI 生成歌单（App 首页可直接查看、点播） =================
    public static final class Playlist {
        public String id;
        public String name;
        public long time;
        public List<String[]> songs = new ArrayList<>();
    }

    private static void notifyPlaylistsChanged(Context c) {
        try {
            Intent i = new Intent(ACTION_AI_PLAYLISTS);
            i.setPackage(c.getPackageName());
            c.sendBroadcast(i);
        } catch (Exception ignored) {
        }
    }

    private static List<Playlist> readPlaylists(Context c) {
        List<Playlist> out = new ArrayList<>();
        try {
            String raw = sp(c).getString("ai_playlists", "");
            if (raw == null || raw.isEmpty()) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Playlist p = new Playlist();
                p.id = o.optString("id", "");
                p.name = o.optString("name", "小灵歌单");
                p.time = o.optLong("time", 0L);
                JSONArray songs = o.optJSONArray("songs");
                if (songs != null) {
                    for (int j = 0; j < songs.length(); j++) {
                        JSONArray s = songs.optJSONArray(j);
                        if (s == null || s.length() < 3) continue;
                        String rid = s.optString(0, "");
                        if (rid.isEmpty()) continue;
                        p.songs.add(new String[]{rid, s.optString(1, ""), s.optString(2, "")});
                    }
                }
                if (!p.songs.isEmpty()) out.add(p);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void writePlaylists(Context c, List<Playlist> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Playlist p : list) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                o.put("time", p.time);
                JSONArray songs = new JSONArray();
                for (String[] s : p.songs) {
                    JSONArray item = new JSONArray();
                    item.put(s.length > 0 ? s[0] : "");
                    item.put(s.length > 1 ? s[1] : "");
                    item.put(s.length > 2 ? s[2] : "");
                    songs.put(item);
                }
                o.put("songs", songs);
                arr.put(o);
            }
            sp(c).edit().putString("ai_playlists", arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static synchronized List<Playlist> aiPlaylists(Context c) {
        return readPlaylists(c);
    }

    public static synchronized Playlist saveAiPlaylist(Context c, String name, List<String[]> songs) {
        if (songs == null || songs.isEmpty()) return null;
        String nm = name == null ? "" : name.trim();
        if (nm.isEmpty()) nm = "小灵为你挑的歌单";
        if (nm.length() > 24) nm = nm.substring(0, 24);
        List<Playlist> all = readPlaylists(c);
        // 同名覆盖旧版本，避免重复堆积
        for (int i = all.size() - 1; i >= 0; i--) {
            if (nm.equals(all.get(i).name)) all.remove(i);
        }
        Playlist p = new Playlist();
        p.id = "ai_" + System.currentTimeMillis();
        p.name = nm;
        p.time = System.currentTimeMillis();
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (String[] s : songs) {
            if (s == null || s.length < 3 || s[0] == null || s[0].isEmpty()) continue;
            if (seen.add(s[0])) p.songs.add(new String[]{s[0], s[1] == null ? "" : s[1], s[2] == null ? "" : s[2]});
            if (p.songs.size() >= 20) break;
        }
        if (p.songs.isEmpty()) return null;
        all.add(0, p);
        while (all.size() > 16) all.remove(all.size() - 1);
        writePlaylists(c, all);
        notifyPlaylistsChanged(c);
        return p;
    }

    public static synchronized boolean removeAiPlaylist(Context c, String id) {
        List<Playlist> all = readPlaylists(c);
        boolean changed = false;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).id.equals(id)) {
                all.remove(i);
                changed = true;
            }
        }
        if (changed) {
            writePlaylists(c, all);
            notifyPlaylistsChanged(c);
        }
        return changed;
    }

    public static synchronized Playlist findAiPlaylist(Context c, String idOrName) {
        if (idOrName == null) return null;
        String key = idOrName.trim();
        if (key.isEmpty()) return null;
        List<Playlist> all = readPlaylists(c);
        for (Playlist p : all) if (key.equals(p.id)) return p;
        for (Playlist p : all) if (key.equals(p.name)) return p;
        String low = key.toLowerCase(java.util.Locale.ROOT);
        for (Playlist p : all) {
            String n = p.name.toLowerCase(java.util.Locale.ROOT);
            if (n.contains(low) || low.contains(n)) return p;
        }
        return null;
    }

    /** 从指定下标开始播放整张歌单。 */
    public static void playPlaylist(Context c, Playlist p, int startIndex) {
        if (p == null || p.songs == null || p.songs.isEmpty()) return;
        try {
            ArrayList<String> queue = new ArrayList<>();
            for (String[] s : p.songs) queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
            android.content.Intent i = new android.content.Intent(c, MusicService.class);
            i.setAction("PLAY_QUEUE");
            i.putStringArrayListExtra("queue", queue);
            i.putExtra("index", Math.max(0, Math.min(startIndex, p.songs.size() - 1)));
            c.startService(i);
            String[] top = p.songs.get(Math.max(0, Math.min(startIndex, p.songs.size() - 1)));
            AiMemory.recordSong(c, top[0], top[1], top[2]);
        } catch (Exception ignored) {
        }
    }
}
