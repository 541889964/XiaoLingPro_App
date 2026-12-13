package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * AI 助手本地持久化：多会话聊天记录、人设（名称/角色/偏好）。
 * 存在私有 prefs 的 JSON 里，结构对齐原 Magic Agent 的 state/persona。
 */
public final class AiStore {

    private static final String PREFS = "ai_store";
    private static final String KEY = "json";

    private final Context ctx;
    private JSONObject db;

    public AiStore(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        load();
    }

    private void load() {
        try {
            String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "");
            if (!s.isEmpty()) db = (JSONObject) new JSONTokener(s).nextValue();
            else db = new JSONObject();
        } catch (Exception e) {
            db = new JSONObject();
        }
        if (db.optJSONObject("persona") == null) {
            JSONObject p = new JSONObject();
            p.put("name", "小灵");
            p.put("role", "你是一个幽默风趣、贴心高智商的 AI 助手。");
            p.put("preferences", new JSONArray());
            db.put("persona", p);
        }
        if (db.optJSONObject("sessions") == null) db.put("sessions", new JSONObject());
        if (db.optString("current_sid", "").isEmpty()) {
            newSession();
        }
        save();
    }

    private void save() {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, db.toString()).apply();
    }

    // ==================== 会话 ====================

    public static final class Session {
        public String id;
        public String title;
        public String conversationId;
        public final List<AiEngine.Msg> messages = new ArrayList<>();
    }

    private JSONObject sessions() {
        JSONObject s = db.optJSONObject("sessions");
        return s == null ? new JSONObject() : s;
    }

    public List<Session> listSessions() {
        List<Session> out = new ArrayList<>();
        JSONObject s = sessions();
        JSONArray keys = s.names();
        if (keys == null) return out;
        for (int i = 0; i < keys.length(); i++) {
            String sid = keys.optString(i);
            JSONObject so = s.optJSONObject(sid);
            if (so == null) continue;
            Session sess = new Session();
            sess.id = sid;
            sess.title = so.optString("title", "新会话");
            sess.conversationId = so.optString("conversation_id", "");
            JSONArray msgs = so.optJSONArray("messages");
            if (msgs != null) {
                for (int k = 0; k < msgs.length(); k++) {
                    JSONObject mo = msgs.optJSONObject(k);
                    if (mo == null) continue;
                    sess.messages.add(new AiEngine.Msg(mo.optString("role", "user"),
                            mo.optString("text", "")));
                }
            }
            out.add(sess);
        }
        return out;
    }

    public String currentSid() {
        return db.optString("current_sid", "");
    }

    public Session current() {
        String sid = currentSid();
        for (Session s : listSessions()) {
            if (s.id.equals(sid)) return s;
        }
        return newSession();
    }

    public Session newSession() {
        String sid = UUID.randomUUID().toString().substring(0, 8);
        JSONObject s = new JSONObject();
        s.put("title", "新会话");
        s.put("conversation_id", "");
        s.put("messages", new JSONArray());
        sessions().put(sid, s);
        db.put("sessions", sessions());
        db.put("current_sid", sid);
        save();
        Session sess = new Session();
        sess.id = sid;
        sess.title = "新会话";
        return sess;
    }

    public void switchSession(String sid) {
        JSONObject s = sessions();
        if (s.has(sid)) {
            db.put("current_sid", sid);
            save();
        }
    }

    public void deleteSession(String sid) {
        JSONObject s = sessions();
        if (s.has(sid)) s.remove(sid);
        db.put("sessions", s);
        if (sid.equals(currentSid())) {
            JSONArray keys = s.names();
            db.put("current_sid", keys != null && keys.length() > 0 ? keys.optString(0) : "");
            if (db.optString("current_sid", "").isEmpty()) newSession();
        }
        save();
    }

    public void appendMessage(String role, String text) {
        Session cur = current();
        JSONObject s = sessions().optJSONObject(cur.id);
        if (s == null) return;
        JSONArray msgs = s.optJSONArray("messages");
        if (msgs == null) msgs = new JSONArray();
        JSONObject mo = new JSONObject();
        mo.put("role", role);
        mo.put("text", text);
        msgs.put(mo);
        s.put("messages", msgs);
        if ("user".equals(role) && ("新会话".equals(s.optString("title", "")) || s.optString("title", "").isEmpty())) {
            String t = text.length() > 12 ? text.substring(0, 12) + "…" : text;
            s.put("title", t);
        }
        sessions().put(cur.id, s);
        db.put("sessions", sessions());
        save();
    }

    public void setConversationId(String convId) {
        Session cur = current();
        JSONObject s = sessions().optJSONObject(cur.id);
        if (s != null) {
            s.put("conversation_id", convId == null ? "" : convId);
            sessions().put(cur.id, s);
            db.put("sessions", sessions());
            save();
        }
    }

    // ==================== 人设 ====================

    public JSONObject persona() {
        JSONObject p = db.optJSONObject("persona");
        return p == null ? new JSONObject() : p;
    }

    public String personaName() {
        return persona().optString("name", "小灵");
    }

    public String personaRole() {
        return persona().optString("role", "你是一个贴心高智商的 AI 助手。");
    }

    public List<String> personaPreferences() {
        List<String> out = new ArrayList<>();
        JSONArray arr = persona().optJSONArray("preferences");
        if (arr != null) for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i, ""));
        return out;
    }

    public void savePersona(String name, String role, List<String> prefs) {
        JSONObject p = new JSONObject();
        p.put("name", name == null || name.isEmpty() ? "小灵" : name);
        p.put("role", role == null || role.isEmpty() ? "你是一个贴心高智商的 AI 助手。" : role);
        JSONArray arr = new JSONArray();
        if (prefs != null) for (String s : prefs) if (s != null && !s.isEmpty()) arr.put(s);
        p.put("preferences", arr);
        db.put("persona", p);
        save();
    }

    /** 系统提示词：把人设和偏好拼成首条 user 消息（对齐原模块协议） */
    public String systemPrompt() {
        JSONObject p = persona();
        StringBuilder prefs = new StringBuilder();
        JSONArray arr = p.optJSONArray("preferences");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                prefs.append("- ").append(arr.optString(i, "")).append("\n");
            }
        }
        String prefText = prefs.length() == 0 ? "无" : prefs.toString();
        return "你的名字是 " + p.optString("name", "小灵") + "。" + p.optString("role", "")
                + "\n【关于主人的偏好，你要牢记】：\n" + prefText
                + "\n遇到天气、新闻等实时信息，用联网能力给出真实结论；回复像日常聊天，尽量不用 Markdown 符号。";
    }
}
