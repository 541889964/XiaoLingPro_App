package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * AI 助手本地持久化：多会话聊天记录、人设（名称/角色/偏好）。
 * 存在私有 prefs 的 JSON 里，所有 JSON 异常内部吞掉，避免崩溃。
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
            db = s.isEmpty() ? new JSONObject() : (JSONObject) new JSONTokener(s).nextValue();
        } catch (Exception e) {
            db = new JSONObject();
        }
        try {
            if (db.optJSONObject("persona") == null) {
                JSONObject p = new JSONObject();
                p.put("name", "小灵");
                p.put("role", "你是一个幽默风趣、贴心高智商的 AI 助手。");
                p.put("preferences", new JSONArray());
                db.put("persona", p);
            }
            if (db.optJSONObject("sessions") == null) db.put("sessions", new JSONObject());
            if (db.optString("current_sid", "").isEmpty()) newSession();
        } catch (Exception ignored) {
        }
        save();
    }

    private void save() {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY, db.toString()).apply();
        } catch (Exception ignored) {
        }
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
        try {
            String sid = UUID.randomUUID().toString().substring(0, 8);
            JSONObject s = new JSONObject();
            s.put("title", "新会话");
            s.put("conversation_id", "");
            s.put("messages", new JSONArray());
            JSONObject all = sessions();
            all.put(sid, s);
            db.put("sessions", all);
            db.put("current_sid", sid);
            save();
            Session sess = new Session();
            sess.id = sid;
            sess.title = "新会话";
            return sess;
        } catch (Exception e) {
            return new Session();
        }
    }

    public void switchSession(String sid) {
        try {
            JSONObject s = sessions();
            if (s.has(sid)) {
                db.put("current_sid", sid);
                save();
            }
        } catch (Exception ignored) {
        }
    }

    public void deleteSession(String sid) {
        try {
            JSONObject s = sessions();
            if (s.has(sid)) s.remove(sid);
            db.put("sessions", s);
            if (sid.equals(currentSid())) {
                JSONArray keys = s.names();
                db.put("current_sid", keys != null && keys.length() > 0 ? keys.optString(0) : "");
                if (db.optString("current_sid", "").isEmpty()) newSession();
            }
            save();
        } catch (Exception ignored) {
        }
    }

    public void appendMessage(String role, String text) {
        try {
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
            if ("user".equals(role) && ("新会话".equals(s.optString("title", ""))
                    || s.optString("title", "").isEmpty())) {
                String t = text.length() > 12 ? text.substring(0, 12) + "…" : text;
                s.put("title", t);
            }
            sessions().put(cur.id, s);
            db.put("sessions", sessions());
            save();
        } catch (Exception ignored) {
        }
    }

    public void setConversationId(String convId) {
        try {
            Session cur = current();
            JSONObject s = sessions().optJSONObject(cur.id);
            if (s != null) {
                s.put("conversation_id", convId == null ? "" : convId);
                sessions().put(cur.id, s);
                db.put("sessions", sessions());
                save();
            }
        } catch (Exception ignored) {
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

    /** 人格备份：把名字/角色/偏好编码成一串可复制的分身码 */
    public String exportPersona() {
        try {
            return Base64.encodeToString(persona().toString().getBytes(StandardCharsets.UTF_8),
                    Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    /** 导入分身码，恢复名字/角色/偏好；格式不对返回 false */
    public boolean importPersona(String code) {
        try {
            String json = new String(Base64.decode(code.trim(), Base64.DEFAULT),
                    StandardCharsets.UTF_8);
            JSONObject p = new JSONObject(json);
            JSONArray arr = p.optJSONArray("preferences");
            List<String> prefs = new ArrayList<>();
            if (arr != null) for (int i = 0; i < arr.length(); i++) prefs.add(arr.optString(i, ""));
            savePersona(p.optString("name", "小灵"), p.optString("role", ""), prefs);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void savePersona(String name, String role, List<String> prefs) {
        try {
            JSONObject p = new JSONObject();
            p.put("name", name == null || name.isEmpty() ? "小灵" : name);
            p.put("role", role == null || role.isEmpty() ? "你是一个贴心高智商的 AI 助手。" : role);
            JSONArray arr = new JSONArray();
            if (prefs != null) for (String s : prefs) if (s != null && !s.isEmpty()) arr.put(s);
            p.put("preferences", arr);
            db.put("persona", p);
            save();
        } catch (Exception ignored) {
        }
    }

    /** 导出人格分身码（Base64），可粘贴到别处恢复 */
    public String exportPersonaCode() {
        try {
            return Base64.encodeToString(persona().toString().getBytes(StandardCharsets.UTF_8),
                    Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    /** 从人格分身码恢复；成功返回 true */
    public boolean importPersonaCode(String code) {
        try {
            byte[] dec = Base64.decode(code.trim(), Base64.DEFAULT);
            JSONObject p = new JSONObject(new String(dec, StandardCharsets.UTF_8));
            List<String> prefs = new ArrayList<>();
            JSONArray arr = p.optJSONArray("preferences");
            if (arr != null) for (int i = 0; i < arr.length(); i++) prefs.add(arr.optString(i, ""));
            savePersona(p.optString("name", "小灵"), p.optString("role", ""), prefs);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 系统提示词：把人设和偏好拼成首条 user 消息（对齐原模块协议） */
    public String systemPrompt() {
        try {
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
        } catch (Exception e) {
            return "你是一个贴心高智商的 AI 助手。";
        }
    }
}
