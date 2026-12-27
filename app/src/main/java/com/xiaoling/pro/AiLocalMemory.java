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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 小灵本地长期记忆：存在手机私有空间，不随智谱官方云端记忆被删。
 *
 * 每条记忆有固定编号（M1、M2…）和分类。AI 协议里会教它用：
 *   [REMEMBER]分类|内容[/REMEMBER]
 *   [MEMORY_UPDATE]M3|新的完整内容[/MEMORY_UPDATE]
 *   [MEMORY_FORGET]M3[/MEMORY_FORGET] / [FORGET]关键词[/FORGET]
 * App 每轮把摘要重新注入提示词；这些标签由 AiAgent 自动执行并从回复中隐藏。
 */
public final class AiLocalMemory {

    private static final String PREFS = "ai_local_memory";
    private static final String KEY = "items";
    private static final String KEY_PENDING = "pending";
    private static final String KEY_MIGRATED = "migrated_v1";
    private static final int MAX_ITEMS = 300;
    private static final int MAX_TEXT = 600;
    private static final int DIGEST_LIMIT = 4200;
    private static final Object LOCK = new Object();

    public static final class Entry {
        public int id;
        public String text = "";
        public String cat = "其他";
        public long time;
        public long updated;
    }

    /** 待用户确认的候选记忆：只有用户点「记住」才会真正写入。 */
    public static final class Pending {
        public String text = "";
        public String cat = "其他";
        public long time;
    }

    private AiLocalMemory() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 第一次使用时把旧版 ai_hub_chat_v2 里的偏好记忆迁移过来（直接读旧 prefs，不反向依赖 ChatStore）。 */
    private static void ensureMigratedLocked(Context c) {
        try {
            SharedPreferences p = sp(c);
            if (p.getBoolean(KEY_MIGRATED, false)) return;
            SharedPreferences legacy = c.getApplicationContext()
                    .getSharedPreferences("ai_hub_chat_v2", Context.MODE_PRIVATE);
            String db = legacy.getString("db", "");
            if (!db.isEmpty()) {
                Object o = new JSONTokener(db).nextValue();
                if (o instanceof JSONObject) {
                    JSONArray arr = ((JSONObject) o).optJSONArray("memories");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            String s = arr.optString(i, "").trim();
                            if (!s.isEmpty()) addLocked(c, "偏好", s, true);
                        }
                    }
                }
            }
            p.edit().putBoolean(KEY_MIGRATED, true).apply();
        } catch (Exception ignored) {
        }
    }

    private static JSONArray loadLocked(Context c) {
        JSONArray out = new JSONArray();
        try {
            String s = sp(c).getString(KEY, "");
            if (s.isEmpty()) return out;
            Object o = new JSONTokener(s).nextValue();
            if (o instanceof JSONArray) {
                JSONArray raw = (JSONArray) o;
                for (int i = 0; i < raw.length(); i++) {
                    JSONObject x = raw.optJSONObject(i);
                    if (x == null) continue;
                    String text = x.optString("text", "").trim();
                    if (text.isEmpty()) continue;
                    JSONObject e = new JSONObject();
                    e.put("id", x.optInt("id", i + 1));
                    e.put("cat", x.optString("cat", "其他"));
                    e.put("text", text);
                    e.put("time", x.optLong("time", 0));
                    e.put("upd", x.optLong("upd", x.optLong("time", 0)));
                    out.put(e);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveLocked(Context c, JSONArray arr) {
        try {
            sp(c).edit().putString(KEY, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static String normalizeText(String raw) {
        String s = raw == null ? "" : raw;
        s = s.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
        s = s.replaceAll("\\s+", " ").trim();
        while (s.startsWith("- ") || s.startsWith("• ")) s = s.substring(2).trim();
        if (s.length() > MAX_TEXT) s = s.substring(0, MAX_TEXT).trim();
        return s;
    }

    private static String normalizeCat(String cat, String text) {
        String c = cat == null ? "" : cat.trim();
        c = c.replace("[", "").replace("]", "").replace("【", "").replace("】", "").trim();
        if (c.length() > 10) c = c.substring(0, 10);
        if (c.isEmpty()) c = guessCat(text);
        return c;
    }

    private static String guessCat(String text) {
        String t = text == null ? "" : text;
        if (t.matches("(?s).*(喜欢|讨厌|爱吃|爱吃|不吃|忌口|口味|偏爱|最爱|害怕|怕).*")) return "偏好";
        if (t.matches("(?s).*(小说|角色|主角|剧情|设定|故事|人设|世界观|章节).*")) return "小说设定";
        if (t.matches("(?s).*(叫我|喊我|名字|生日|年龄|岁|住|城市|老家|职业|工作|学校|专业|微信|手机号|电话|地址).*")) return "资料";
        if (t.matches("(?s).*(老婆|老公|女朋友|男朋友|对象|朋友|家人|妈妈|爸爸|孩子|同事).*")) return "关系";
        if (t.matches("(?s).*(敏感|秘密|约定|暗号|隐私|别告诉|不能忘|删掉).*")) return "敏感约定";
        return "其他";
    }

    private static Entry parse(JSONObject x) {
        Entry e = new Entry();
        e.id = x.optInt("id", 0);
        e.cat = x.optString("cat", "其他");
        e.text = x.optString("text", "");
        e.time = x.optLong("time", 0);
        e.updated = x.optLong("upd", e.time);
        return e;
    }

    private static String stripPunct(String s) {
        return s == null ? "" : s.replaceAll("[\\s，。,.、；;：:！!？?“”\"'（）()]", "");
    }

    /** 二元组 Dice 相似度（0~100）。 */
    private static int textSimilarity(String a, String b) {
        String x = stripPunct(a);
        String y = stripPunct(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equalsIgnoreCase(y)) return 100;
        if (x.length() < 2 || y.length() < 2) return 0;
        java.util.HashSet<String> gx = new java.util.HashSet<>();
        java.util.HashSet<String> gy = new java.util.HashSet<>();
        for (int i = 0; i + 1 < x.length(); i++) gx.add(x.substring(i, i + 2));
        for (int i = 0; i + 1 < y.length(); i++) gy.add(y.substring(i, i + 2));
        if (gx.isEmpty() || gy.isEmpty()) return 0;
        int inter = 0;
        for (String g : gx) if (gy.contains(g)) inter++;
        return inter * 200 / (gx.size() + gy.size());
    }

    /** 候选新记忆是否已被已有的旧记忆覆盖：旧包含新算重复；新比旧更完整不算重复。 */
    private static boolean isRedundant(String existing, String candidate) {
        String x = stripPunct(existing);
        String y = stripPunct(candidate);
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.contains(y)) return true;
        if (y.contains(x)) return false;
        return textSimilarity(x, y) >= 58;
    }

    /** 判断两条记忆是不是同一件事（改写/换说法也算）：包含关系或字符二元组重合度足够高。 */
    private static boolean similarText(String a, String b) {
        String x = a == null ? "" : a.replaceAll("[\\s，。,.、；;：:！!？?“”\"'（）()]", "");
        String y = b == null ? "" : b.replaceAll("[\\s，。,.、；;：:！!？?“”\"'（）()]", "");
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equalsIgnoreCase(y)) return true;
        int min = Math.min(x.length(), y.length());
        int max = Math.max(x.length(), y.length());
        if (min >= 6 && (x.contains(y) || y.contains(x)) && min * 10 >= max * 8) return true;
        if (min < 6) return false;
        java.util.HashSet<String> gx = new java.util.HashSet<>();
        java.util.HashSet<String> gy = new java.util.HashSet<>();
        for (int i = 0; i + 1 < x.length(); i++) gx.add(x.substring(i, i + 2));
        for (int i = 0; i + 1 < y.length(); i++) gy.add(y.substring(i, i + 2));
        if (gx.isEmpty() || gy.isEmpty()) return false;
        int inter = 0;
        for (String g : gx) if (gy.contains(g)) inter++;
        return inter * 2 >= (gx.size() + gy.size()) * 58 / 100;
    }

    private static int maxId(JSONArray arr) {
        int max = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject x = arr.optJSONObject(i);
            if (x != null && x.optInt("id", 0) > max) max = x.optInt("id", 0);
        }
        return max;
    }

    private static String addLocked(Context c, String cat, String raw, boolean dedupe) {
        String text = normalizeText(raw);
        if (text.isEmpty()) return "";
        String category = normalizeCat(cat, text);
        long now = System.currentTimeMillis();
        JSONArray arr = loadLocked(c);
        if (dedupe) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                if (similarText(text, x.optString("text", ""))) {
                    try {
                        if (text.length() >= x.optString("text", "").length()) {
                            x.put("text", text);
                            x.put("cat", category);
                            x.put("upd", now);
                        }
                    } catch (Exception ignored) {
                    }
                    saveLocked(c, arr);
                    return "M" + x.optInt("id", i + 1);
                }
            }
        }
        int id = maxId(arr) + 1;
        try {
            JSONObject e = new JSONObject();
            e.put("id", id);
            e.put("cat", category);
            e.put("text", text);
            e.put("time", now);
            e.put("upd", now);
            arr.put(e);
            while (arr.length() > MAX_ITEMS) arr.remove(0);
            saveLocked(c, arr);
            return "M" + id;
        } catch (Exception e) {
            return "";
        }
    }

    /** 新增一条；支持 "分类|内容" / "分类：内容" 这种带分类的写法。返回编号 Mx。 */
    public static String add(Context c, String raw, String defaultCat) {
        if (raw == null) return "";
        String s = raw.trim();
        String cat = defaultCat;
        int cut = -1;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '|' || ch == '｜') {
                cut = i;
                break;
            }
        }
        String text = s;
        if (cut > 0 && cut <= 10) {
            String left = s.substring(0, cut).trim();
            String right = s.substring(cut + 1).trim();
            if (!left.isEmpty() && !right.isEmpty() && left.length() <= 8 && !left.matches(".*[，,。.!！?？].*")) {
                cat = left;
                text = right;
            }
        }
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            return addLocked(c, cat, text, true);
        }
    }

    /** 按编号或原文更新内容。 */
    public static boolean update(Context c, String idToken, String raw) {
        String newText = normalizeText(raw);
        if (newText.isEmpty()) return false;
        int id = parseId(idToken);
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            JSONArray arr = loadLocked(c);
            long now = System.currentTimeMillis();
            if (id <= 0) {
                // 没给有效编号：能匹配旧原文就改，否则直接新增
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject x = arr.optJSONObject(i);
                    if (x != null && normalizeText(idToken).equalsIgnoreCase(x.optString("text", ""))) {
                        id = x.optInt("id", 0);
                        break;
                    }
                }
            }
            if (id > 0) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject x = arr.optJSONObject(i);
                    if (x == null || x.optInt("id", 0) != id) continue;
                    try {
                        x.put("text", newText);
                        x.put("cat", normalizeCat("", newText));
                        x.put("upd", now);
                    } catch (Exception ignored) {
                    }
                    saveLocked(c, arr);
                    return true;
                }
            }
            addLocked(c, "", newText, true);
            return true;
        }
    }

    private static int parseId(String token) {
        if (token == null) return -1;
        String s = token.trim().toUpperCase(Locale.ROOT);
        if (s.startsWith("M")) s = s.substring(1);
        if (s.startsWith("#")) s = s.substring(1);
        if (!s.matches("\\d{1,9}")) return -1;
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return -1;
        }
    }

    public static int forgetById(Context c, int id) {
        if (id <= 0) return 0;
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            JSONArray arr = loadLocked(c);
            JSONArray kept = new JSONArray();
            int removed = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x != null && x.optInt("id", 0) == id) {
                    removed++;
                    continue;
                }
                if (x != null) kept.put(x);
            }
            if (removed > 0) saveLocked(c, kept);
            return removed;
        }
    }

    /** 按编号（M3 / 3）或关键词删除；关键词命中内容/分类即删。 */
    public static int forget(Context c, String token) {
        String s = token == null ? "" : token.trim();
        if (s.isEmpty()) return 0;
        int id = parseId(s);
        if (id > 0) return forgetById(c, id);
        String key = s.toLowerCase(Locale.ROOT);
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            JSONArray arr = loadLocked(c);
            JSONArray kept = new JSONArray();
            int removed = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                String text = x.optString("text", "").toLowerCase(Locale.ROOT);
                String cat = x.optString("cat", "").toLowerCase(Locale.ROOT);
                if (text.contains(key) || cat.contains(key)) {
                    removed++;
                    continue;
                }
                kept.put(x);
            }
            if (removed > 0) saveLocked(c, kept);
            return removed;
        }
    }

    public static void clear(Context c) {
        synchronized (LOCK) {
            saveLocked(c, new JSONArray());
            savePendingLocked(c, new JSONArray());
            sp(c).edit().putBoolean(KEY_MIGRATED, true).apply();
            try {
                // 旧的偏好记忆和聊天记录存在同一个 db 里：走 ChatStore 自己的锁清空，避免并发覆盖聊天记录。
                AiChatStore.clearMemories(c);
            } catch (Exception ignored) {
            }
        }
    }

    // ==================== 待确认记忆（用户选择是否加入） ====================

    private static JSONArray loadPendingLocked(Context c) {
        JSONArray out = new JSONArray();
        try {
            String s = sp(c).getString(KEY_PENDING, "");
            if (s.isEmpty()) return out;
            Object o = new JSONTokener(s).nextValue();
            if (o instanceof JSONArray) {
                JSONArray raw = (JSONArray) o;
                for (int i = 0; i < raw.length(); i++) {
                    JSONObject x = raw.optJSONObject(i);
                    if (x == null) continue;
                    String text = x.optString("text", "").trim();
                    if (text.isEmpty()) continue;
                    JSONObject e = new JSONObject();
                    e.put("text", text);
                    e.put("cat", x.optString("cat", "其他"));
                    e.put("time", x.optLong("time", 0));
                    out.put(e);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void savePendingLocked(Context c, JSONArray arr) {
        try {
            sp(c).edit().putString(KEY_PENDING, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static boolean existsLocked(Context c, String text) {
        JSONArray arr = loadLocked(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject x = arr.optJSONObject(i);
            if (x != null && isRedundant(x.optString("text", ""), text)) return true;
        }
        return false;
    }

    /** 把候选记忆放进待确认列表；已存在或已待确认的不会重复加。返回是否新增了候选。 */
    public static boolean addPending(Context c, String raw, String cat) {
        if (!AiSettings.on(c, AiSettings.MEMORY)) return false;
        String text = normalizeText(raw);
        if (text.isEmpty()) return false;
        String category = normalizeCat(cat, text);
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            if (existsLocked(c, text)) return false;
            JSONArray arr = loadPendingLocked(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                String old = x.optString("text", "");
                if (isRedundant(old, text)) return false;
                if (stripPunct(text).contains(stripPunct(old))) {
                    try {
                        x.put("text", text);
                        x.put("cat", category);
                        x.put("time", System.currentTimeMillis());
                        savePendingLocked(c, arr);
                    } catch (Exception ignored) {
                    }
                    return true;
                }
            }
            try {
                JSONObject e = new JSONObject();
                e.put("text", text);
                e.put("cat", category);
                e.put("time", System.currentTimeMillis());
                arr.put(e);
                while (arr.length() > 8) arr.remove(0);
                savePendingLocked(c, arr);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    public static List<Pending> pending(Context c) {
        synchronized (LOCK) {
            List<Pending> out = new ArrayList<>();
            JSONArray arr = loadPendingLocked(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                Pending p = new Pending();
                p.text = x.optString("text", "");
                p.cat = x.optString("cat", "其他");
                p.time = x.optLong("time", 0);
                out.add(p);
            }
            return out;
        }
    }

    public static int pendingCount(Context c) {
        return pending(c).size();
    }

    /** 用户确认：把待确认的候选全部写入本地长期记忆，返回写入条数。 */
    public static int approvePending(Context c) {
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            JSONArray arr = loadPendingLocked(c);
            int n = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x == null) continue;
                String text = x.optString("text", "").trim();
                if (text.isEmpty()) continue;
                if (!addLocked(c, x.optString("cat", "其他"), text, true).isEmpty()) n++;
            }
            savePendingLocked(c, new JSONArray());
            return n;
        }
    }

    /** 用户拒绝：丢弃待确认候选。 */
    public static void discardPending(Context c) {
        synchronized (LOCK) {
            savePendingLocked(c, new JSONArray());
        }
    }

    /** 写入或排队（由设置决定先问还是直接记）；explicit=true 表示用户自己明确说「记住…」，直接保存。 */
    public static String remember(Context c, String raw, String cat, boolean explicit) {
        if (!AiSettings.on(c, AiSettings.MEMORY)) return "";
        if (explicit || !AiSettings.on(c, AiSettings.MEMORY_CONFIRM)) {
            return add(c, raw, cat);
        }
        addPending(c, raw, cat);
        return "";
    }

    public static List<Entry> all(Context c) {
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            List<Entry> out = new ArrayList<>();
            JSONArray arr = loadLocked(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject x = arr.optJSONObject(i);
                if (x != null) out.add(parse(x));
            }
            return out;
        }
    }

    public static int count(Context c) {
        synchronized (LOCK) {
            ensureMigratedLocked(c);
            return loadLocked(c).length();
        }
    }

    /** 每轮注入提示词的本地记忆摘要：新的在前，限制总字数避免拖慢首字。 */
    public static String digest(Context c) {
        if (!AiSettings.on(c, AiSettings.MEMORY)) return "";
        List<Entry> list = all(c);
        if (list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int included = 0;
        for (int i = list.size() - 1; i >= 0; i--) {
            Entry e = list.get(i);
            String line = "- [M" + e.id + "][" + e.cat + "] " + e.text + "\n";
            if (sb.length() + line.length() > DIGEST_LIMIT) break;
            sb.append(line);
            included++;
        }
        int omitted = list.size() - included;
        if (omitted > 0) sb.append("- （另有 ").append(omitted)
                .append(" 条更早的本地记忆未注入；需要时直接输出 [MEMORY_READ]关键词[/MEMORY_READ] 读取，不要问用户）\n");
        return sb.toString();
    }

    /**
     * 按编号（M3 / 3）或关键词搜索本地长期记忆；关键词多个用空格/逗号隔开（命中任一即可，命中越多排越前）。
     * 空 / 全部 / 所有 / * 返回最近 30 条。
     */
    public static List<Entry> search(Context c, String query) {
        List<Entry> all = all(c);
        List<Entry> out = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty() || q.matches("(?is)^(全部|所有|全|all|\\*)$")) {
            for (int i = all.size() - 1; i >= 0 && out.size() < 30; i--) out.add(all.get(i));
            return out;
        }
        final java.util.Map<Entry, Integer> scoreMap = new java.util.HashMap<>();
        String[] terms = q.toLowerCase(Locale.ROOT).split("[\\s,，、;；/|]+");
        int limit = Math.min(16, Math.max(1, terms.length));
        for (int i = all.size() - 1; i >= 0; i--) {
            Entry e = all.get(i);
            String text = e.text == null ? "" : e.text.toLowerCase(Locale.ROOT);
            String cat = e.cat == null ? "" : e.cat.toLowerCase(Locale.ROOT);
            int score = 0;
            int used = 0;
            for (String term : terms) {
                if (term == null || term.isEmpty()) continue;
                if (used >= limit) break;
                used++;
                String idTok = term.startsWith("m") ? term.substring(1) : term;
                if (idTok.matches("\\d{1,9}") && e.id == Integer.parseInt(idTok)) {
                    score += 5;
                } else if (text.contains(term)) {
                    score += 3;
                } else if (cat.contains(term)) {
                    score += 1;
                }
            }
            if (score > 0) {
                scoreMap.put(e, score);
                out.add(e);
            }
        }
        if (out.size() > 1) {
            final java.util.Map<Entry, Integer> sm = scoreMap;
            java.util.Collections.sort(out, (a, b) -> {
                int sa = sm.getOrDefault(a, 0);
                int sb = sm.getOrDefault(b, 0);
                if (sa != sb) return sb - sa;
                return b.id - a.id;
            });
        }
        if (out.size() > 12) out = new ArrayList<>(out.subList(0, 12));
        return out;
    }

    /** 给 AI 的本地记忆检索结果文本；找不到时提示换关键词或读全部。 */
    public static String searchText(Context c, String query) {
        if (!AiSettings.on(c, AiSettings.MEMORY)) return "本地长期记忆已关闭，无法读取。";
        int total = count(c);
        if (total == 0) return "本地长期记忆还是空的，没有存过任何内容。";
        String q = query == null ? "" : query.trim();
        boolean allMode = q.isEmpty() || q.matches("(?is)^(全部|所有|全|all|\\*)$");
        List<Entry> hits = search(c, q);
        if (hits.isEmpty()) {
            return "本地长期记忆里没有找到与「" + q + "」匹配的内容（总共存了 " + total + " 条）。"
                    + "可以换更短的关键词再读，或输出 [MEMORY_READ]全部[/MEMORY_READ] 读取全部记忆。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("本地长期记忆读取结果");
        if (!allMode) sb.append("（关键词：").append(q).append("）");
        sb.append("：列出 ").append(hits.size()).append(" 条 / 总共 ").append(total).append(" 条\n");
        int chars = 0;
        int shown = 0;
        for (Entry e : hits) {
            String line = "- [M" + e.id + "][" + e.cat + "] " + e.text + "\n";
            if (chars > 0 && chars + line.length() > 7000) break;
            sb.append(line);
            chars += line.length();
            shown++;
        }
        if (total > shown) {
            if (allMode) {
                sb.append("（以上是最近的 ").append(shown).append(" 条，共 ").append(total)
                        .append(" 条；可以缩小关键词再查，或按编号 M# 精确读取）\n");
            } else {
                sb.append("（还有 ").append(total - shown).append(" 条未列出；可以换更短的关键词再查，或用 [MEMORY_READ]全部[/MEMORY_READ] 查看最近的记忆）\n");
            }
        }
        return sb.toString();
    }

    /** 给界面展示用：带编号和分类。 */
    public static String format(Entry e) {
        if (e == null) return "";
        return "M" + e.id + " · " + e.cat + "：" + e.text;
    }

    public static String formatTime(long t) {
        if (t <= 0) return "";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(t));
    }

    // ==================== 本地自动捕获（不依赖模型也能记住） ====================

    private static final Pattern P_REMEMBER_ASK = Pattern.compile(
            "^.{0,8}?(?:请|你|帮我)?(?:一定要|千万)?(?:记住|记一下|记下|别忘了|别忘记|要记得)[：:，,、\\s]*(.+)$");
    private static final Pattern P_CALL_ME = Pattern.compile(
            "^(?:以后|今后|从今天起|之后)(?:都|就|请|你要)?(?:叫我|喊我|称呼我)(.{1,24})$");
    private static final Pattern P_NAME = Pattern.compile(
            "^(?:我叫|我的名字是|我名字叫|本人叫)(.{1,20})$");
    private static final Pattern P_LIKE = Pattern.compile(
            "^我(?:很|特别|最|超|比较)?(?:喜欢|爱|讨厌|不喜欢|不吃|忌口|偏爱|害怕)(.{1,50})$");
    private static final Pattern P_PROFILE = Pattern.compile(
            "^我的(?:生日|年龄|职业|工作|城市|住址|老家|学校|专业|手机号|微信号|电话|地址)(?:是|在|为)?(.{1,50})$");
    private static final Pattern P_QUESTION = Pattern.compile(
            "(?s).*(什么|啥|怎么|为什么|为啥|哪|谁|多少|几岁|吗|呢|？|\\?).*");

    /**
     * 从用户这句话里自动抓“记住 / 叫我 / 我叫 / 我喜欢 / 我的资料”这类明确自述。
     * 即使云端模型没输出 [REMEMBER] 标签、或者官方把云端记忆删了，本地也能先记住。
     */
    public static int autoCapture(Context c, String userText) {
        if (!AiSettings.on(c, AiSettings.MEMORY)) return 0;
        if (userText == null || userText.trim().isEmpty()) return 0;
        String[] clauses = userText.split("[\\n。！!？?；;]");
        int saved = 0;
        for (String rawClause : clauses) {
            if (saved >= 3) break;
            String s = rawClause.trim();
            if (s.length() < 2 || s.length() > 90) continue;
            String hit = null;
            boolean explicit = false;
            Matcher m = P_REMEMBER_ASK.matcher(s);
            if (m.matches()) {
                hit = m.group(1).trim();
                explicit = true;
            }
            if (hit == null || hit.length() < 2 || hit.matches("^(这个|那个|一下|它|这)$")) {
                hit = null;
                m = P_CALL_ME.matcher(s);
                if (m.matches()) hit = s;
            }
            if (hit == null) {
                m = P_NAME.matcher(s);
                if (m.matches()) hit = s;
            }
            if (hit == null) {
                m = P_PROFILE.matcher(s);
                if (m.matches()) hit = s;
            }
            if (hit == null) {
                m = P_LIKE.matcher(s);
                if (m.matches() && !P_QUESTION.matcher(s).matches()
                        && !s.matches(".*(这首|那首|这个|那个|今天|现在|刚才|刚刚).*")) hit = s;
            }
            if (hit == null) continue;
            if (P_QUESTION.matcher(hit).matches() && !P_REMEMBER_ASK.matcher(s).matches()) continue;
            if (hit.length() > 100) hit = hit.substring(0, 100);
            if (explicit || !AiSettings.on(c, AiSettings.MEMORY_CONFIRM)) {
                String id = add(c, hit, null);
                if (!id.isEmpty()) saved++;
            } else if (addPending(c, hit, null)) {
                saved++;
            }
        }
        return saved;
    }
}