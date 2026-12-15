package com.xiaoling.pro;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * AI 助手引擎（移植自 Magic Agent 模块，已剔除 QQ 对接）。
 *
 * 链路：token / secret / assistant_id / api 都由官网 config.json 托管；
 * token 有时效，401 或到期时先强制重拉官网配置再重试，避免过期失效。
 * 请求签名头与 SSE 解析照搬原模块：X-Timestamp 扰动位、X-Nonce、
 * X-Sign = md5(ts + "-" + nonce + "-" + secret)，device_id 从 JWT payload 解出。
 */
public final class AiEngine {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AiEngine() {
    }

    /** 一条对话消息 */
    public static final class Msg {
        public String role;
        public String text;

        public Msg(String role, String text) {
            this.role = role;
            this.text = text == null ? "" : text;
        }
    }

    public interface Callback {
        void onStream(String delta);

        void onDone(String full, String conversationId);

        void onError(String msg);
    }

    /**
     * 与参考模块完全一致的发送方式：协议不是 system 角色，而是拼进 user 正文，
     * 形如「协议 + --- + 用户请求：xxx」。每轮都重发协议，保证模型一定收到；
     * 带 conversation_id 时只发这一条，避免与云端历史重复。
     *
     * @param userText 用户原话；isResult=true 时是「结果：…」回填，不带协议
     */
    public static void ask(Context ctx, String protocol, String userText, boolean isResult,
                           String convId, boolean networking, Callback cb) {
        new Thread(() -> doAsk(ctx.getApplicationContext(), protocol, userText, isResult,
                convId, networking, cb), "ai-engine").start();
    }

    private static void doAsk(Context ctx, String protocol, String userText, boolean isResult,
                              String convId, boolean networking, Callback cb) {
        try {
            String token = AiToken.activeToken(ctx);
            long expire = RemoteConfig.aiExpire();
            if (token.isEmpty()) {
                postError(cb, "未取到 AI token：请在官网 config.json 的 ai.token 配置有效 token");
                return;
            }
            if (expire > 0 && System.currentTimeMillis() > expire) {
                AiToken.invalidateLocal(ctx);
                RemoteConfig.refreshNow(ctx);
                token = AiToken.activeToken(ctx);
                if (token.isEmpty()) {
                    postError(cb, "AI token 已过期，请等待官网更新配置");
                    return;
                }
            }

            // 参考模块的做法：协议拼进 user 正文，单条发送；结果回填时只发结果本身
            String text = isResult ? userText
                    : (protocol == null ? "" : protocol) + "\n---\n用户请求：" + userText;
            List<Msg> send = new ArrayList<>();
            send.add(new Msg("user", text));

            String[] result = requestOnce(token, send, convId, networking);
            int status = Integer.parseInt(result[0]);
            if (status == 401) {
                // token 失效：清本地缓存，强制重拉官网，换最新 token 重试一次
                AiToken.invalidateLocal(ctx);
                RemoteConfig.refreshNow(ctx);
                token = AiToken.activeToken(ctx);
                if (!token.isEmpty()) {
                    result = requestOnce(token, send, convId, networking);
                    status = Integer.parseInt(result[0]);
                }
            }
            if (status != 200) {
                postError(cb, "AI 请求失败（HTTP " + status + "），稍后再试");
                return;
            }
            final String full = result[1];
            final String newConv = result[2];
            MAIN.post(() -> cb.onDone(full == null ? "" : full, newConv == null ? "" : newConv));
        } catch (Exception e) {
            postError(cb, "网络异常：" + e.getClass().getSimpleName());
        }
    }

    /** 返回 [httpStatus, 全量文本, conversationId] */
    private static String[] requestOnce(String token, List<Msg> messages,
                                         String convId, boolean networking) throws Exception {
        String secret = RemoteConfig.aiSecret();
        String assistantId = RemoteConfig.aiAssistantId();
        String api = RemoteConfig.aiApi();

        JSONObject body = new JSONObject();
        body.put("assistant_id", assistantId);
        body.put("conversation_id", convId == null ? "" : convId);
        body.put("chat_type", "user_chat");
        JSONArray msgs = new JSONArray();
        for (Msg m : messages) {
            JSONObject mo = new JSONObject();
            mo.put("role", m.role);
            JSONArray content = new JSONArray();
            JSONObject co = new JSONObject();
            co.put("type", "text");
            co.put("text", m.text);
            content.put(co);
            mo.put("content", content);
            msgs.put(mo);
        }
        body.put("messages", msgs);
        body.put("is_networking", networking);
        if (networking) {
            JSONArray tools = new JSONArray();
            JSONObject t = new JSONObject();
            t.put("type", "web_search");
            tools.put(t);
            body.put("tools", tools);
        }
        JSONObject meta = new JSONObject();
        meta.put("is_test", false);
        meta.put("input_question_type", "xxxx");
        meta.put("channel", "");
        meta.put("chat_mode", "");
        meta.put("reasoning_effort", "max");
        meta.put("selected_model", "glm-5.4");
        meta.put("is_networking", networking);
        meta.put("platform", "pc");
        body.put("meta_data", meta);

        HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(60000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("Accept", "text/event-stream");

        String dev = deviceId(token);
        String ts = perturbedTimestamp();
        String nonce = UUID.randomUUID().toString();
        String sign = md5(ts + "-" + nonce + "-" + secret);

        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("User-Agent", "okhttp/4.9.1 DeviceId/" + dev);
        c.setRequestProperty("X-Device-Id", dev);
        c.setRequestProperty("X-App-Platform", "android");
        c.setRequestProperty("X-App-Version", "3.8.9");
        c.setRequestProperty("X-Timestamp", ts);
        c.setRequestProperty("X-Nonce", nonce);
        c.setRequestProperty("X-Sign", sign);
        c.setRequestProperty("X-Request-Id", nonce.replace("-", ""));

        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        try (java.io.OutputStream os = c.getOutputStream()) {
            os.write(payload);
        }

        int status = c.getResponseCode();
        if (status != 200) {
            c.disconnect();
            return new String[]{String.valueOf(status), "", ""};
        }

        String full = "";
        String conversationId = "";
        InputStream in = c.getInputStream();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.startsWith("data:")) continue;
            String js = line.substring(5).trim();
            if (js.equals("[DONE]")) break;
            JSONObject data;
            try {
                data = new JSONObject(js);
            } catch (Exception e) {
                continue;
            }
            if (conversationId.isEmpty()) conversationId = data.optString("conversation_id", "");
            JSONArray parts = data.optJSONArray("parts");
            if (parts == null) continue;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                JSONArray content = part.optJSONArray("content");
                if (content == null) continue;
                for (int k = 0; k < content.length(); k++) {
                    JSONObject co = content.optJSONObject(k);
                    if (co == null || !"text".equals(co.optString("type", "text"))) continue;
                    String t = co.optString("text", "");
                    if ("finish".equals(part.optString("status", ""))) {
                        full = t;
                    } else if (t.startsWith(full)) {
                        full += t.substring(full.length());
                    } else {
                        full += t;
                    }
                }
            }
        }
        c.disconnect();
        return new String[]{String.valueOf(status), full, conversationId};
    }

    /**
     * 尽力删除官方云会话。本地会话由 AiStore 删除；这里按官方可能的会话删除端点
     * 带签名发起请求，返回云端是否成功（2xx）。原参考模块未提供云会话删除接口，
     * 若官方后续改地址，可在 RemoteConfig 的 ai 配置里覆盖 ai.delete_api。
     */
    public static boolean deleteCloudConversation(Context ctx, String convId) {
        if (convId == null || convId.isEmpty()) return true; // 没有云会话，视为无需处理
        String token = AiToken.activeToken(ctx);
        if (token.isEmpty()) return false;
        String[] candidates = {
                RemoteConfig.aiDeleteApi(),
                "https://chatglm.cn/chatglm/backend-api/assistant/conversation/delete",
                "https://chatglm.cn/chatglm/backend-api/conversation/delete"
        };
        for (String api : candidates) {
            if (api == null || api.isEmpty()) continue;
            try {
                JSONObject body = new JSONObject();
                body.put("conversation_id", convId);
                HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                applySign(c, token);
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                try (java.io.OutputStream os = c.getOutputStream()) {
                    os.write(payload);
                }
                int status = c.getResponseCode();
                c.disconnect();
                if (status >= 200 && status < 300) return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private static void applySign(HttpURLConnection c, String token) {
        String secret = RemoteConfig.aiSecret();
        String dev = deviceId(token);
        String ts = perturbedTimestamp();
        String nonce = UUID.randomUUID().toString();
        String sign = md5(ts + "-" + nonce + "-" + secret);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("User-Agent", "okhttp/4.9.1 DeviceId/" + dev);
        c.setRequestProperty("X-Device-Id", dev);
        c.setRequestProperty("X-App-Platform", "android");
        c.setRequestProperty("X-App-Version", "3.8.9");
        c.setRequestProperty("X-Timestamp", ts);
        c.setRequestProperty("X-Nonce", nonce);
        c.setRequestProperty("X-Sign", sign);
        c.setRequestProperty("X-Request-Id", nonce.replace("-", ""));
    }

    /** 从 JWT payload 取 device_id；失败返回空串 */
    private static String deviceId(String token) {
        try {
            String[] seg = token.split("\\.");
            if (seg.length < 2) return "";
            String p = seg[1];
            while (p.length() % 4 != 0) p += "=";
            byte[] dec = Base64.getUrlDecoder().decode(p);
            JSONObject j = new JSONObject(new String(dec, StandardCharsets.UTF_8));
            return j.optString("device_id", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** 复刻原模块的时间戳扰动：去掉倒数第二位，再把各位数字之和的个位插回次末位 */
    private static String perturbedTimestamp() {
        String ts = String.valueOf(System.currentTimeMillis());
        List<Character> sb = new ArrayList<>();
        for (char ch : ts.toCharArray()) sb.add(ch);
        sb.remove(sb.size() - 2);
        int sum = 0;
        for (char ch : sb) sum += ch - '0';
        sb.add(ts.length() - 2, String.valueOf(sum % 10).charAt(0));
        StringBuilder out = new StringBuilder();
        for (char ch : sb) out.append(ch);
        return out.toString();
    }

    private static String md5(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static void postError(Callback cb, String msg) {
        MAIN.post(() -> cb.onError(msg));
    }
}
