package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 真实音色克隆（小米 MiMo V2.5 voiceclone，OpenAI 兼容接口）。
 *
 * 工作方式：把内置的参考音频（用户上传的夏茉原声，assets/voice/xiamoi_ref.mp3）以 data URL
 * 形式随请求上传，模型按样本复刻音色并在同一请求里合成目标文字，返回 WAV。
 * 合成结果按「文字 + 情绪 + 语速」做磁盘缓存，同一句只请求一次。
 *
 * 密钥来源：设置页手动粘贴（优先）→ 官网 config.json 的 tts.mimo_key 共享密钥。
 */
public final class VoiceCloneTts {

    private static final String PREFS = "xl_tts";
    private static final String KEY_API = "mimo_key";
    private static final String ENDPOINT = "https://api.xiaomimimo.com/v1/chat/completions";
    private static final String MODEL = "mimo-v2.5-tts-voiceclone";
    private static final String SAMPLE_ASSET = "voice/xiamoi_ref.mp3";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private static volatile String sampleDataUrl;

    private VoiceCloneTts() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String apiKey(Context c) {
        if (c == null) return "";
        String k = sp(c).getString(KEY_API, "");
        if (k == null) k = "";
        k = k.trim();
        if (!k.isEmpty()) return k;
        return RemoteConfig.ttsKey();
    }

    public static boolean hasKey(Context c) {
        return !apiKey(c).isEmpty();
    }

    public static void setKey(Context c, String key) {
        sp(c).edit().putString(KEY_API, key == null ? "" : key.trim()).apply();
    }

    public static boolean usingOwnKey(Context c) {
        String k = sp(c).getString(KEY_API, "");
        return k != null && !k.trim().isEmpty();
    }

    /** 参考音频 data URL（只读一次 assets，之后常驻内存） */
    private static String sampleDataUrl(Context c) {
        String cached = sampleDataUrl;
        if (cached != null) return cached;
        synchronized (VoiceCloneTts.class) {
            if (sampleDataUrl != null) return sampleDataUrl;
            try {
                InputStream in = c.getApplicationContext().getAssets().open(SAMPLE_ASSET);
                byte[] buf = new byte[(int) Math.max(1024, in.available())];
                int len = 0;
                int n;
                byte[] tmp = new byte[64 * 1024];
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                while ((n = in.read(tmp)) > 0) {
                    bos.write(tmp, 0, n);
                    len += n;
                    if (len > 9 * 1024 * 1024) break;
                }
                in.close();
                buf = bos.toByteArray();
                String s = "data:audio/mpeg;base64," + Base64.encodeToString(buf, Base64.NO_WRAP);
                sampleDataUrl = s;
                return s;
            } catch (Exception e) {
                return "";
            }
        }
    }

    public static File cacheDir(Context c) {
        File d = new File(c.getApplicationContext().getCacheDir(), "clone_tts");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    /**
     * 合成一句。成功返回本地 WAV 文件，失败返回 null（调用方回退 Edge / 系统 TTS）。
     *
     * @param style 自然语言风格指令（情绪、语气、轻重、停顿），为空则用默认真人语气
     * @param ratePercent 语速偏移百分比（-15..15）
     */
    public static File synthesize(Context c, String text, String style, int ratePercent) {
        if (c == null || text == null || text.trim().isEmpty()) return null;
        final String key = apiKey(c);
        if (key.isEmpty()) return null;
        final String clean = text.replaceAll("[\\x00-\\x08\\x0b-\\x1f]", " ").trim();
        if (clean.isEmpty()) return null;
        final String instruction = buildInstruction(style, ratePercent);
        final String cacheKey = md5(clean + "|" + instruction + "|" + MODEL);
        final File out = new File(cacheDir(c), cacheKey + ".wav");
        if (out.exists() && out.length() > 2048) return out;

        String sample = sampleDataUrl(c);
        if (sample.isEmpty()) return null;

        try {
            JSONArray messages = new JSONArray();
            JSONObject u = new JSONObject();
            u.put("role", "user");
            u.put("content", instruction);
            messages.put(u);
            JSONObject a = new JSONObject();
            a.put("role", "assistant");
            a.put("content", clean);
            messages.put(a);

            JSONObject audio = new JSONObject();
            audio.put("format", "wav");
            audio.put("voice", sample);

            JSONObject body = new JSONObject();
            body.put("model", MODEL);
            body.put("messages", messages);
            body.put("audio", audio);
            body.put("stream", false);

            Request req = new Request.Builder()
                    .url(ENDPOINT)
                    .addHeader("Authorization", "Bearer " + key)
                    .addHeader("Content-Type", "application/json")
                    .post(RequestBody.create(body.toString(),
                            MediaType.parse("application/json; charset=utf-8")))
                    .build();

            Response resp = HTTP.newCall(req).execute();
            try {
                String raw = resp.body() == null ? "" : resp.body().string();
                if (!resp.isSuccessful()) return null;
                JSONObject root = new JSONObject(raw);
                JSONArray choices = root.optJSONArray("choices");
                if (choices == null || choices.length() == 0) return null;
                JSONObject msg = choices.optJSONObject(0) == null ? null
                        : choices.optJSONObject(0).optJSONObject("message");
                if (msg == null) return null;
                JSONObject aud = msg.optJSONObject("audio");
                if (aud == null) return null;
                String b64 = aud.optString("data", "");
                if (b64 == null || b64.isEmpty()) return null;
                byte[] wav = Base64.decode(b64, Base64.DEFAULT);
                if (wav == null || wav.length < 1024) return null;
                File tmp = new File(out.getAbsolutePath() + ".part");
                FileOutputStream fos = new FileOutputStream(tmp);
                fos.write(wav);
                fos.flush();
                fos.close();
                if (!tmp.renameTo(out)) {
                    // 覆盖旧文件失败时直接写正式文件
                    FileOutputStream f2 = new FileOutputStream(out);
                    f2.write(wav);
                    f2.flush();
                    f2.close();
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
                return out.length() > 1024 ? out : null;
            } finally {
                resp.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把情绪 + 语速翻译成模型能听懂的自然语言表演指令 */
    private static String buildInstruction(String style, int ratePercent) {
        StringBuilder sb = new StringBuilder();
        sb.append("用样本里同一个人的音色说话，保留她的音高、口型和共鸣，像真人在耳边聊天，不要播音腔、不要朗读腔。");
        if (ratePercent <= -10) sb.append("整体语速明显放慢，句子之间留一点呼吸。");
        else if (ratePercent < 0) sb.append("语速略慢一点，松弛自然。");
        else if (ratePercent >= 10) sb.append("语速偏快但不赶，字字清楚。");
        else if (ratePercent > 0) sb.append("语速稍快一点，轻快利落。");
        if (style != null && !style.trim().isEmpty()) sb.append(style.trim());
        sb.append("情绪和音量要有真实的强弱起伏，句尾自然收住，不要每句一样平。");
        return sb.toString();
    }
}
