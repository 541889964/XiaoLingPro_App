package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 新版小灵 AI 的会话与长期偏好存储。
 * 只保存干净的展示消息（动作块/执行结果由引擎处理，不混进历史）。
 */
public final class AiChatStore {

    private static final String PREFS = "ai_hub_chat_v2";
    private static final String KEY = "db";
    private static final int MAX_MESSAGES = 160;
    private static final int MAX_SESSIONS = 30;
    private static final int MAX_MEMORIES = 24;

    private static final Object LOCK = new Object();

    private AiChatStore() {
    }

    public static final class Msg {
        public String role;
        public String text;
        public long time;

        public Msg(String role, String text, long time) {
            this.role = role == null ? "assistant" : role;
            this.text = text == null ? "" : text;
            this.time = time;
        }
    }

    public static final class Session {
        public String id;
        public String title;
        public String convId;
        public long updated;
        public int count;
        public String preview;
        public final List<Msg> messages = new ArrayList<>();
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONObject load(Context c) {
        try {
            String s = sp(c).getString(KEY, "");
            if (!s.isEmpty()) {
                Object o = new JSONTokener(s).nextValue();
                if (o instanceof JSONObject) {
                    JSONObject db = (JSONObject) o;
                    if (db.optJSONObject("sessions") == null) db.put("sessions", new JSONObject());
                    if (db.optJSONArray("memories") == null) db.put("memories", new JSONArray());
                    return db;
                }
            }
        } catch (Exception ignored) {
        }
        JSONObject db = new JSONObject();
        try {
            db.put("sessions", new JSONObject());
            db.put("memories", new JSONArray());
            db.put("current", "");
        } catch (Exception ignored) {
        }
        return db;
    }

    private static void save(Context c, JSONObject db) {
        try {
            sp(c).edit().putString(KEY, db.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static JSONObject sessions(JSONObject db) {
        JSONObject s = db.optJSONObject("sessions");
        return s == null ? new JSONObject() : s;
    }

    private static Session parseSession(String id, JSONObject so) {
        Session s = new Session();
        s.id = id;
        s.title = so.optString("title", "新会话");
        s.convId = so.optString("conv", "");
        s.updated = so.optLong("updated", 0);
        JSONArray arr = so.optJSONArray("messages");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject mo = arr.optJSONObject(i);
                if (mo == null) continue;
                String txt = mo.optString("text", "");
                if (txt.isEmpty()) continue;
                s.messages.add(new Msg(mo.optString("role", "assistant"), txt, mo.optLong("time", 0)));
            }
        }
        s.count = s.messages.size();
        if (!s.messages.isEmpty()) {
            String last = s.messages.get(s.messages.size() - 1).text.replace('\n', ' ');
            s.preview = last.length() > 26 ? last.substring(0, 26) + "…" : last;
        } else {
            s.preview = "";
        }
        return s;
    }

    private static Session findSession(JSONObject db, String sid) {
        JSONObject so = sessions(db).optJSONObject(sid);
        return so == null ? null : parseSession(sid, so);
    }

    /** 保证至少有一个会话；空会话直接复用，不无限堆积“新会话” */
    private static String ensureCurrent(Context c, JSONObject db) throws Exception {
        JSONObject all = sessions(db);
        String cur = db.optString("current", "");
        if (!cur.isEmpty() && all.optJSONObject(cur) != null) return cur;
        JSONArray keys = all.names();
        if (keys != null && keys.length() > 0) {
            String pick = keys.optString(0);
            // 找更新时间最新的
            long best = -1;
            for (int i = 0; i < keys.length(); i++) {
                String id = keys.optString(i);
                JSONObject so = all.optJSONObject(id);
                if (so == null) continue;
                long u = so.optLong("updated", 0);
                if (u > best) {
                    best = u;
                    pick = id;
                }
            }
            db.put("current", pick);
            save(c, db);
            return pick;
        }
        String sid = newId();
        JSONObject so = new JSONObject();
        so.put("title", "新会话");
        so.put("conv", "");
        so.put("updated", System.currentTimeMillis());
        so.put("messages", new JSONArray());
        all.put(sid, so);
        db.put("sessions", all);
        db.put("current", sid);
        save(c, db);
        return sid;
    }

    private static String newId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    public static String currentId(Context c) {
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                return ensureCurrent(c, db);
            } catch (Exception e) {
                return "";
            }
        }
    }

    public static Session current(Context c) {
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                String sid = ensureCurrent(c, db);
                Session s = findSession(db, sid);
                if (s != null) return s;
            } catch (Exception ignored) {
            }
            Session s = new Session();
            s.id = "";
            s.title = "新会话";
            s.convId = "";
            return s;
        }
    }

    public static List<Session> list(Context c) {
        synchronized (LOCK) {
            List<Session> out = new ArrayList<>();
            try {
                JSONObject db = load(c);
                JSONObject all = sessions(db);
                JSONArray keys = all.names();
                if (keys != null) {
                    for (int i = 0; i < keys.length(); i++) {
                        String id = keys.optString(i);
                        JSONObject so = all.optJSONObject(id);
                        if (so != null) out.add(parseSession(id, so));
                    }
                }
            } catch (Exception ignored) {
            }
            Collections.sort(out, new Comparator<Session>() {
                @Override
                public int compare(Session a, Session b) {
                    return Long.compare(b.updated, a.updated);
                }
            });
            return out;
        }
    }

    /** 新建会话；如果当前会话本来就是空的，直接清空复用 */
    public static String newSession(Context c) {
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                JSONObject all = sessions(db);
                String cur = db.optString("current", "");
                JSONObject curObj = all.optJSONObject(cur);
                if (curObj != null) {
                    JSONArray m = curObj.optJSONArray("messages");
                    if (m == null || m.length() == 0) {
                        curObj.put("conv", "");
                        curObj.put("title", "新会话");
                        curObj.put("updated", System.currentTimeMillis());
                        all.put(cur, curObj);
                        db.put("sessions", all);
                        save(c, db);
                        return cur;
                    }
                }
                String sid = newId();
                JSONObject so = new JSONObject();
                so.put("title", "新会话");
                so.put("conv", "");
                so.put("updated", System.currentTimeMillis());
                so.put("messages", new JSONArray());
                all.put(sid, so);
                // 超量时删最旧的
                if (all.length() > MAX_SESSIONS) {
                    JSONArray keys = all.names();
                    String oldest = null;
                    long oldestT = Long.MAX_VALUE;
                    for (int i = 0; i < keys.length(); i++) {
                        String id = keys.optString(i);
                        if (id.equals(sid)) continue;
                        JSONObject so2 = all.optJSONObject(id);
                        long u = so2 == null ? 0 : so2.optLong("updated", 0);
                        if (u < oldestT) {
                            oldestT = u;
                            oldest = id;
                        }
                    }
                    if (oldest != null) all.remove(oldest);
                }
                db.put("sessions", all);
                db.put("current", sid);
                save(c, db);
                return sid;
            } catch (Exception e) {
                return "";
            }
        }
    }

    public static void switchTo(Context c, String sid) {
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                if (sessions(db).optJSONObject(sid) == null) return;
                db.put("current", sid);
                save(c, db);
            } catch (Exception ignored) {
            }
        }
    }

    public static void delete(Context c, String sid) {
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                JSONObject all = sessions(db);
                all.remove(sid);
                if (sid.equals(db.optString("current", ""))) {
                    db.put("current", "");
                }
                db.put("sessions", all);
                save(c, db);
                ensureCurrent(c, db);
            } catch (Exception ignored) {
            }
        }
    }

    /** 追加一条消息到当前会话；返回会话 id */
    public static String append(Context c, String role, String text) {
        if (text == null) text = "";
        text = text.trim();
        if (text.isEmpty()) return currentId(c);
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                String sid = ensureCurrent(c, db);
                JSONObject all = sessions(db);
                JSONObject so = all.optJSONObject(sid);
                if (so == null) return "";
                JSONArray msgs = so.optJSONArray("messages");
                if (msgs == null) msgs = new JSONArray();
                JSONObject m = new JSONObject();
                m.put("role", role);
                m.put("text", text);
                m.put("time", System.currentTimeMillis());
                msgs.put(m);
                // 只保留最近 MAX_MESSAGES 条
                if (msgs.length() > MAX_MESSAGES) {
                    JSONArray kept = new JSONArray();
                    int from = msgs.length() - MAX_MESSAGES;
                    for (int i = from; i < msgs.length(); i++) kept.put(msgs.optJSONObject(i));
                    msgs = kept;
                }
                so.put("messages", msgs);
                so.put("updated", System.currentTimeMillis());
                if ("user".equals(role)
                        && ("新会话".equals(so.optString("title", "")) || so.optString("title", "").isEmpty())) {
                    String oneLine = text.replace('\n', ' ');
                    so.put("title", oneLine.length() > 16 ? oneLine.substring(0, 16) + "…" : oneLine);
                }
                all.put(sid, so);
                db.put("sessions", all);
                save(c, db);
                return sid;
            } catch (Exception e) {
                return "";
            }
        }
    }

    public static void setConvId(Context c, String convId) {
        if (convId == null) return;
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                String sid = ensureCurrent(c, db);
                JSONObject all = sessions(db);
                JSONObject so = all.optJSONObject(sid);
                if (so == null) return;
                so.put("conv", convId);
                all.put(sid, so);
                db.put("sessions", all);
                save(c, db);
            } catch (Exception ignored) {
            }
        }
    }

    /** 最近 n 条消息（用于新对话还没拿到 conversation_id 时补上下文） */
    public static List<Msg> recent(Context c, int n) {
        synchronized (LOCK) {
            List<Msg> out = new ArrayList<>();
            try {
                Session cur = current(c);
                int from = Math.max(0, cur.messages.size() - Math.max(0, n));
                for (int i = from; i < cur.messages.size(); i++) out.add(cur.messages.get(i));
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    public static String formatTime(long t) {
        if (t <= 0) return "";
        long now = System.currentTimeMillis();
        SimpleDateFormat df = new SimpleDateFormat(
                Math.abs(now - t) < 24L * 3600 * 1000 ? "HH:mm" : "MM-dd HH:mm", Locale.ROOT);
        return df.format(new Date(t));
    }

    // ==================== 长期偏好记忆 ====================

    public static List<String> memories(Context c) {
        synchronized (LOCK) {
            List<String> out = new ArrayList<>();
            try {
                JSONArray arr = load(c).optJSONArray("memories");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String s = arr.optString(i, "").trim();
                        if (!s.isEmpty()) out.add(s);
                    }
                }
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    public static void addMemory(Context c, String raw) {
        String s = raw == null ? "" : raw.replace('\n', ' ').trim();
        if (s.isEmpty()) return;
        if (s.length() > 120) s = s.substring(0, 120);
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                JSONArray arr = db.optJSONArray("memories");
                if (arr == null) arr = new JSONArray();
                for (int i = arr.length() - 1; i >= 0; i--) {
                    if (s.equals(arr.optString(i, ""))) arr.remove(i);
                }
                arr.put(s);
                while (arr.length() > MAX_MEMORIES) arr.remove(0);
                db.put("memories", arr);
                save(c, db);
            } catch (Exception ignored) {
            }
        }
    }

    public static void removeMemory(Context c, String text) {
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                JSONArray arr = db.optJSONArray("memories");
                if (arr == null) return;
                JSONArray kept = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "");
                    if (!s.equals(text)) kept.put(s);
                }
                db.put("memories", kept);
                save(c, db);
            } catch (Exception ignored) {
            }
        }
    }

    public static void clearMemories(Context c) {
        synchronized (LOCK) {
            try {
                JSONObject db = load(c);
                db.put("memories", new JSONArray());
                save(c, db);
            } catch (Exception ignored) {
            }
        }
    }

    public static String memoryDigest(Context c) {
        List<String> list = memories(c);
        if (list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String s : list) sb.append("- ").append(s).append('\n');
        return sb.toString();
    }
}
