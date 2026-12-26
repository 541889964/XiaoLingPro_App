package com.xiaoling.pro;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.nio.file.Files;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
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
        /** 服务端是否发来了明确的 finish / [DONE] 结束标记；false 表示流被提前掐断。 */
        public boolean finished = false;

        public boolean ok() {
            return status == 200 && !canceled && (error == null || error.isEmpty());
        }
    }

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final MediaType JPEG = MediaType.parse("image/jpeg");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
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
        return askInternal(ctx, token, convId, userText, null, networking, onDelta, task);
    }

    /**
     * 带一张本地截图的流式对话：先把截图上传到清言聊天图片接口，再以图片 part 发给 AI 看图回答。
     * 必须在工作线程调用。
     */
    public static Result askWithImage(Context ctx, String token, String convId, String userText,
                                      String imagePath, boolean networking, Delta onDelta, AiTask task) {
        Result out = new Result();
        if (task != null && task.isCanceled()) {
            out.canceled = true;
            return out;
        }
        JSONObject imageItem;
        try {
            imageItem = uploadImage(token, imagePath, task);
        } catch (Exception e) {
            if (task != null && task.isCanceled()) {
                out.canceled = true;
                return out;
            }
            out.status = 0;
            String m = e.getMessage();
            out.error = "截图上传失败" + (m == null || m.isEmpty() ? "" : "：" + m);
            return out;
        }
        return askInternal(ctx, token, convId, userText, imageItem, networking, onDelta, task);
    }

    private static Result askInternal(Context ctx, String token, String convId, String userText,
                                      JSONObject imageItem, boolean networking, Delta onDelta, AiTask task) {
        Result out = new Result();
        if (task != null && task.isCanceled()) {
            out.canceled = true;
            return out;
        }
        // 防撤回：全程记录「已经流给用户的最长内容」，即使服务端最后改口/清空/断流也不让已显示内容消失。
        String full = "";
        String best = "";
        String lastNotified = "";
        String cid = convId == null ? "" : convId;
        try {
            Request req = buildRequest(token, convId, userText, networking, imageItem);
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
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (task != null && task.isCanceled()) {
                        out.canceled = true;
                        out.text = pickFinalText(full, best);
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
                    if ("[DONE]".equals(js)) {
                        out.finished = true;
                        break;
                    }
                    JSONObject data;
                    try {
                        data = new JSONObject(js);
                    } catch (Exception e) {
                        continue;
                    }
                    String c = data.optString("conversation_id", "");
                    if (!c.isEmpty()) cid = c;
                    String topStatus = data.optString("status", "");
                    if ("finish".equals(topStatus)) out.finished = true;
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
                                // finish 事件里带的是这一段的完整正文；只有它不比已累积的短才替换，避免把后续段落覆盖掉。
                                if (t.length() >= full.length() && !t.equals(full)) {
                                    full = t;
                                    changed = true;
                                }
                            } else if (t.equals(full)) {
                                // 重复的完整快照，忽略
                            } else if (t.length() > full.length() && t.startsWith(full)) {
                                // 兼容服务端改成“累计全文”式推送
                                full = t;
                                changed = true;
                            } else if (full.length() >= 24 && !looksRetracted(full) && looksRefusalTemplate(t)) {
                                // 平台撤回：正文已经流出来后，服务端又追加一条“非常抱歉，我无法提供……”模板。
                                // 保留已流出的正文，不把拒答模板拼进去。
                            } else {
                                // 实测 ChatGLM 的流式 text 是增量 delta，直接拼接；
                                // 不能再用 endsWith 去重，否则重复标点/换行/“哈哈”这类增量会被吞掉。
                                full = full + t;
                                changed = true;
                            }
                        }
                    }
                    if (changed) {
                        // 只把“没被撤回/没变拒绝话术”的版本记成 best，防止服务端把撤回提示拼到正文后面。
                        if (!looksRetracted(full) && full.length() > best.length()) best = full;
                        String show = pickFinalText(full, best);
                        if (onDelta != null && !show.equals(lastNotified)) {
                            lastNotified = show;
                            onDelta.onDelta(show);
                        }
                    }
                }
            }
            out.text = pickFinalText(full, best);
            out.convId = cid;
            resp.close();
            if (!out.finished) {
                // 读到了 EOF 却没有 finish/[DONE]：连接被代理或服务端提前掐断，交给上层自动续写。
                out.error = "连接提前结束";
            }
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
            // 断流/超时/被掐断也保留已经生成的内容，交给上层显示（防撤回）。
            out.text = pickFinalText(full, best);
            out.convId = cid;
            return out;
        }
    }

    /** 判断一段文本是否像“撤回/违规/拒绝”式的改口，而不是正常作品内容。 */
    private static boolean looksRetracted(String s) {
        if (s == null) return true;
        String t = s.trim();
        if (t.isEmpty()) return true;
        String first = t.length() > 140 ? t.substring(0, 140) : t;
        // 只认“开头就是拒答/改口”的文本，避免小说正文中间出现「不能写」「不适合」被误判成撤回而卡住不更新。
        String head = first.trim();
        if (head.matches("(?s)^[\\s\\\"'“”‘’（(\\[【*#>\\-]*(非常抱歉|抱歉|对不起|很抱歉|这个忙|这个我|这条我|这个请求|写不了|没法|我?帮不了|我?不能|我?无法|不能|不行|不适合|做不到).*")
                && head.matches("(?s).*(无法|不能|帮不了|写不了|不做|不写|底线|规则|准则|范围|边界|满足|提供|生成|继续|换|合适|协助|创作|拒绝).*")) {
            return true;
        }
        if (t.matches("(?s).*(已撤回|被撤回|内容违规|审核不通过|违反.{0,8}(规定|规则|政策)).*")) return true;
        return t.matches("(?s).*(非常抱歉[，,]?.{0,16}(无法|不能)提供|我目前无法提供你需要|该内容.{0,8}(无法|不能)).*");
    }

    /** 单独一段是不是平台拒答/撤回模板（用来拦截追加到正常正文后面的模板，避免误伤小说里的“抱歉”台词）。 */
    private static boolean looksRefusalTemplate(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty() || t.length() > 140) return false;
        if (t.matches("(?s)^(非常抱歉|很抱歉)[，,].{0,24}(无法|不能)(提供|回答|协助|生成|满足).*")) return true;
        if (t.matches("(?s)^(我目前无法提供你|我无法提供你|我无法回答|抱歉我无法).*")) return true;
        if (t.matches("(?s)^(我?无法|我?不能)(提供|生成|协助|回答)(你|这|该|此).*")) return true;
        return t.matches("(?s)^(内容违规|内容审核|该内容|此内容|你的提问).{0,30}(违规|撤回|审核|无法|不能).*");
    }

    /**
     * 防撤回选文：正常情况下用最终文本；如果最终文本为空、变成拒绝/撤回话术，
     * 或比已流出的内容短很多，则保留已经展示给用户的最长版本，避免消息凭空消失。
     */
    private static String pickFinalText(String full, String best) {
        String f = full == null ? "" : full.trim();
        String b = best == null ? "" : best.trim();
        if (f.isEmpty()) return b;
        if (b.isEmpty()) return f;
        boolean fBad = looksRetracted(f);
        boolean bBad = looksRetracted(b);
        if (!fBad) {
            if (!bBad && b.length() >= 40 && f.length() < b.length() * 6 / 10) return b;
            return f;
        }
        if (!bBad && b.length() >= 24) return b;
        return f;
    }

    private static Request buildRequest(String token, String convId, String userText,
                                        boolean networking, JSONObject imageItem) throws Exception {
        JSONObject body = new JSONObject();
        body.put("assistant_id", RemoteConfig.aiAssistantId());
        body.put("conversation_id", convId == null ? "" : convId);
        body.put("project_id", "");
        body.put("chat_type", "user_chat");

        JSONArray msgs = new JSONArray();
        JSONObject m = new JSONObject();
        m.put("role", "user");
        JSONArray content = new JSONArray();
        JSONObject co = new JSONObject();
        co.put("type", "text");
        co.put("text", userText == null ? "" : userText);
        content.put(co);
        if (imageItem != null) {
            // 与网页端逐字对齐的图片块：type=image + image:[{file_name,file_id,image_url,file_size,order}]
            JSONArray arr = new JSONArray();
            arr.put(imageItem);
            JSONObject imgPart = new JSONObject();
            imgPart.put("type", "image");
            imgPart.put("image", arr);
            content.put(imgPart);
        }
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
        meta.put("input_question_type", imageItem != null ? "image_upload" : "xxxx");
        meta.put("channel", "");
        meta.put("chat_mode", "");
        // 桌宠语音对话优先首字速度：关掉深度思考，换更快的轻量模型，避免等十几秒才出声
        meta.put("reasoning_effort", "low");
        meta.put("selected_model", "glm-5.3-flash");
        meta.put("is_networking", networking);
        meta.put("platform", "pc");
        body.put("meta_data", meta);

        String api = RemoteConfig.aiApi();
        Request.Builder rb = new Request.Builder()
                .url(api)
                .post(RequestBody.create(body.toString(), JSON));
        applySignedHeaders(rb, token);
        rb.header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "text/event-stream");
        return rb.build();
    }

    /** 上传本地截图到清言聊天图片接口，返回消息 image part 需要的字段。 */
    private static JSONObject uploadImage(String token, String imagePath, AiTask task) throws Exception {
        if (imagePath == null || imagePath.trim().isEmpty()) throw new Exception("截图文件不存在");
        File file = new File(imagePath);
        if (!file.exists() || !file.isFile() || file.length() == 0) throw new Exception("截图文件为空");
        byte[] bytes = Files.readAllBytes(file.toPath());
        String fileName = file.getName();
        if (fileName == null || fileName.isEmpty()) fileName = "screenshot.jpg";
        MultipartBody.Builder mb = new MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("from", "chat")
                .addFormDataPart("assistant_id", RemoteConfig.aiAssistantId())
                .addFormDataPart("file", fileName, RequestBody.create(bytes, JPEG));
        Request.Builder rb = new Request.Builder()
                .url(uploadUrl())
                .post(mb.build());
        applySignedHeaders(rb, token);
        rb.header("Accept", "application/json")
                .header("Referer", "https://chatglm.cn/")
                .header("Origin", "https://chatglm.cn")
                .header("X-App-Fr", "default");
        Call call = HTTP.newCall(rb.build());
        if (task != null) task.attach(call);
        Response resp = call.execute();
        try {
            int code = resp.code();
            ResponseBody body = resp.body();
            String text = body == null ? "" : body.string();
            if (code != 200) {
                String snippet = text.length() > 180 ? text.substring(0, 180) : text;
                throw new Exception("HTTP " + code + (snippet.isEmpty() ? "" : "：" + snippet));
            }
            JSONObject root = new JSONObject(text);
            JSONObject result = root.optJSONObject("result");
            if (result == null || result.optString("file_url", "").isEmpty()) {
                String msg = root.optString("message", "上传接口没有返回图片地址");
                throw new Exception(msg);
            }
            JSONObject item = new JSONObject();
            item.put("file_name", result.optString("file_name", fileName));
            item.put("file_id", result.optString("file_id", ""));
            item.put("image_url", result.optString("file_url", ""));
            item.put("file_size", result.optLong("file_size", bytes.length));
            item.put("order", 0);
            return item;
        } finally {
            try {
                resp.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String uploadUrl() {
        try {
            HttpUrl u = HttpUrl.parse(RemoteConfig.aiApi());
            if (u != null) {
                StringBuilder sb = new StringBuilder();
                sb.append(u.scheme()).append("://").append(u.host());
                boolean https = "https".equalsIgnoreCase(u.scheme());
                if ((https && u.port() != 443) || (!https && u.port() != 80)) {
                    sb.append(':').append(u.port());
                }
                sb.append("/chatglm/productivity-api/file/chat_upload");
                return sb.toString();
            }
        } catch (Exception ignored) {
        }
        return "https://chatglm.cn/chatglm/productivity-api/file/chat_upload";
    }

    private static void applySignedHeaders(Request.Builder rb, String token) {
        String secret = RemoteConfig.aiSecret();
        String dev = deviceId(token);
        String ts = perturbedTimestamp();
        String nonce = UUID.randomUUID().toString();
        String sign = md5(ts + "-" + nonce + "-" + secret);
        rb.header("Authorization", "Bearer " + token)
                .header("User-Agent", "okhttp/4.12.0 DeviceId/" + dev)
                .header("X-Device-Id", dev)
                .header("X-App-Platform", "android")
                .header("X-App-Version", "3.8.9")
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Sign", sign)
                .header("X-Request-Id", nonce.replace("-", ""));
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
