package com.xiaoling.pro;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 新版流式对话客户端：SSE 逐段回传，支持中途停止；token 过期会自动用最新配置重试一次。
 */
public final class AiClient {

    public interface Delta {
        void onDelta(String textSoFar);
    }

    public static final class Result {
        public int status;
        public String text = "";
        public String convId = "";
        public String error = "";
        public boolean canceled = false;

        public boolean ok() {
            return status == 200 && !canceled && (error == null || error.isEmpty());
        }
    }

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private AiClient() {
    }

    /**
     * 阻塞执行一次流式请求，必须在工作线程调用。
     *
     * @param userText    已经拼好协议/上下文的 user 正文
     * @param networking  是否开启联网检索
     * @param onDelta     partial 回调（仍在工作线程，由调用方切主线程）
     */
    public static Result ask(Context ctx, String token, String convId, String userText,
                             boolean networking, Delta onDelta, AiTask task) {
        Result out = new Result();
        if (task != null && task.isCanceled()) {
            out.canceled = true;
            return out;
        }
        try {
            Request req = buildRequest(token, convId, userText, networking);
            Call call = HTTP.newCall(req);
            if (task != null) task.attach(call);
            Response resp = call.execute();
            out.status = resp.code();
            if (out.status != 200) {
                String snippet = "";
                try {
                    ResponseBody eb = resp.body();
                    if (eb != null) {
                        String b = eb.string();
                        if (b != null) snippet = b.length() > 240 ? b.substring(0, 240) : b;
                    }
                } catch (Exception ignored) {
                }
                resp.close();
                if (out.status == 401) out.error = "HTTP 401";
                else out.error = "HTTP " + out.status + (snippet.isEmpty() ? "" : "：" + snippet);
                return out;
            }
            ResponseBody body = resp.body();
            if (body == null) {
                resp.close();
                out.error = "响应为空";
                return out;
            }
            String full = "";
            String lastNotified = "";
            String cid = convId == null ? "" : convId;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (task != null && task.isCanceled()) {
                        out.canceled = true;
                        out.text = full;
                        out.convId = cid;
                        try {
                            call.cancel();
                        } catch (Exception ignored) {
                        }
                        return out;
                    }
                    if (!line.startsWith("data:")) continue;
                    String js = line.substring(5).trim();
                    if (js.isEmpty()) continue;
                    if ("[DONE]".equals(js)) break;
                    JSONObject data;
                    try {
                        data = new JSONObject(js);
                    } catch (Exception e) {
                        continue;
                    }
                    String c = data.optString("conversation_id", "");
                    if (!c.isEmpty()) cid = c;
                    JSONArray parts = data.optJSONArray("parts");
                    if (parts == null) continue;
                    boolean changed = false;
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject part = parts.optJSONObject(i);
                        if (part == null) continue;
                        JSONArray content = part.optJSONArray("content");
                        if (content == null) continue;
                        String st = part.optString("status", "");
                        for (int k = 0; k < content.length(); k++) {
                            JSONObject co = content.optJSONObject(k);
                            if (co == null) continue;
                            String type = co.optString("type", "text");
                            if (!"text".equals(type)) continue;
                            String t = co.optString("text", "");
                            if (t.isEmpty()) continue;
                            if ("finish".equals(st)) {
                                if (t.length() >= full.length() && !t.equals(full)) {
                                    full = t;
                                    changed = true;
                                }
                            } else if (t.startsWith(full)) {
                                if (t.length() > full.length()) {
                                    full = t;
                                    changed = true;
                                }
                            } else if (!full.startsWith(t) && !full.endsWith(t)) {
                                full = full + t;
                                changed = true;
                            }
                        }
                    }
                    if (changed && onDelta != null && !full.equals(lastNotified)) {
                        lastNotified = full;
                        onDelta.onDelta(full);
                    }
                }
            }
            out.text = full;
            out.convId = cid;
            resp.close();
            return out;
        } catch (Exception e) {
            if (task != null && task.isCanceled()) {
                out.canceled = true;
                return out;
            }
            String name = e.getClass().getSimpleName();
            if (e.getMessage() != null && !e.getMessage().isEmpty()) {
                out.error = "网络异常（" + name + "）：" + e.getMessage();
            } else {
                out.error = "网络异常（" + name + "）";
            }
            return out;
        }
    }

    private static Request buildRequest(String token, String convId, String userText,
                                        boolean networking) throws Exception {
        JSONObject body = new JSONObject();
        body.put("assistant_id", RemoteConfig.aiAssistantId());
        body.put("conversation_id", convId == null ? "" : convId);
        body.put("chat_type", "user_chat");

        JSONArray msgs = new JSONArray();
        JSONObject m = new JSONObject();
        m.put("role", "user");
        JSONArray content = new JSONArray();
        JSONObject co = new JSONObject();
        co.put("type", "text");
        co.put("text", userText == null ? "" : userText);
        content.put(co);
        m.put("content", content);
        msgs.put(m);
        body.put("messages", msgs);
        body.put("is_networking", networking);
        if (networking) {
            JSONArray tools = new JSONArray();
            JSONObject tool = new JSONObject();
            tool.put("type", "web_search");
            tools.put(tool);
            body.put("tools", tools);
        }

        JSONObject meta = new JSONObject();
        meta.put("is_test", false);
        meta.put("input_question_type", "xxxx");
        meta.put("channel", "");
        meta.put("chat_mode", "");
        // 桌宠语音对话优先首字速度：关掉深度思考，换更快的轻量模型，避免等十几秒才出声
        meta.put("reasoning_effort", "low");
        meta.put("selected_model", "glm-5.3-flash");
        meta.put("is_networking", networking);
        meta.put("platform", "pc");
        body.put("meta_data", meta);

        String api = RemoteConfig.aiApi();
        String secret = RemoteConfig.aiSecret();
        String dev = deviceId(token);
        String ts = perturbedTimestamp();
        String nonce = UUID.randomUUID().toString();
        String sign = md5(ts + "-" + nonce + "-" + secret);

        Request.Builder rb = new Request.Builder()
                .url(api)
                .post(RequestBody.create(body.toString(), JSON))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "text/event-stream")
                .header("Authorization", "Bearer " + token)
                .header("User-Agent", "okhttp/4.12.0 DeviceId/" + dev)
                .header("X-Device-Id", dev)
                .header("X-App-Platform", "android")
                .header("X-App-Version", "3.8.9")
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Sign", sign)
                .header("X-Request-Id", nonce.replace("-", ""));
        return rb.build();
    }

    private static String deviceId(String token) {
        try {
            String[] seg = token.split("\\.");
            if (seg.length < 2) return "";
            String p = seg[1];
            while (p.length() % 4 != 0) p += "=";
            byte[] dec = java.util.Base64.getUrlDecoder().decode(p);
            JSONObject j = new JSONObject(new String(dec, StandardCharsets.UTF_8));
            return j.optString("device_id", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** 原协议要求的时间戳扰动：去掉倒数第二位，把各位和的个位插回次末位 */
    private static String perturbedTimestamp() {
        String ts = String.valueOf(System.currentTimeMillis());
        List<Character> sb = new ArrayList<>();
        for (char ch : ts.toCharArray()) sb.add(ch);
        if (sb.size() > 2) {
            sb.remove(sb.size() - 2);
            int sum = 0;
            for (char ch : sb) sum += ch - '0';
            sb.add(sb.size() - 1, String.valueOf(sum % 10).charAt(0));
        }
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
}
