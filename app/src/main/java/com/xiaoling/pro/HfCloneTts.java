package com.xiaoling.pro;

import android.content.Context;
import android.content.res.AssetManager;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 公共音色克隆链路（无需密钥）。
 *
 * 走 Hugging Face 上公开的 MegaTTS3 音色克隆空间：上传内置的夏茉参考样本，模型按样本音色逐句合成中文回复。
 * 空间是第三方 CPU 演示环境，可能休眠 / 限流 / 失效，所以这里只做“优先尝试 + 失败即返回 null”，
 * 上层会回退到密钥克隆、Edge 神经女声、百度女声、系统女声，不会哑火。
 *
 * 链路：上传参考样本（一次）→ 提交生成任务 → 轮询结果 → 下载 WAV 缓存到本地。
 */
public final class HfCloneTts {

    private static final String BASE = "https://mrfakename-megatts3-voice-cloning.hf.space";
    private static final String REF_ASSET = "voice/xiamoi_ref.mp3";
    private static final String REF_NAME = "xiamoi_ref.mp3";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private static volatile String refServerPath;
    private static volatile byte[] refBytes;

    private HfCloneTts() {
    }

    private static File cacheDir(Context c) {
        File d = new File(c.getApplicationContext().getCacheDir(), "hf_clone_tts");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static byte[] referenceBytes(Context c) throws Exception {
        if (refBytes != null) return refBytes;
        AssetManager am = c.getApplicationContext().getAssets();
        InputStream in = am.open(REF_ASSET);
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] tmp = new byte[16 * 1024];
        int n;
        while ((n = in.read(tmp)) > 0) bos.write(tmp, 0, n);
        in.close();
        refBytes = bos.toByteArray();
        return refBytes;
    }

    /** 把参考样本上传到空间，缓存服务端路径；后续合成直接引用，不重复上传。 */
    private static String ensureReference(Context c) throws Exception {
        String cached = refServerPath;
        if (cached != null && !cached.isEmpty()) return cached;
        synchronized (HfCloneTts.class) {
            if (refServerPath != null) return refServerPath;
            byte[] mp3 = referenceBytes(c);
            RequestBody mp3Body = RequestBody.create(mp3, MediaType.parse("audio/mpeg"));
            RequestBody body = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("files", REF_NAME, mp3Body)
                    .build();
            Request req = new Request.Builder()
                    .url(BASE + "/gradio_api/upload")
                    .post(body)
                    .build();
            Response resp = HTTP.newCall(req).execute();
            try {
                String raw = resp.body() == null ? "" : resp.body().string();
                if (!resp.isSuccessful()) return null;
                JSONArray arr = new JSONArray(raw);
                if (arr.length() == 0) return null;
                refServerPath = arr.optString(0, null);
                return refServerPath;
            } finally {
                resp.close();
            }
        }
    }

    /**
     * 合成一句。成功返回本地 WAV；任何环节失败返回 null，由上层回退。
     */
    public static File synthesize(Context c, String text) {
        if (c == null || text == null) return null;
        final String clean = text.replaceAll("[\\x00-\\x08\\x0b-\\x1f]", " ").trim();
        if (clean.isEmpty()) return null;
        try {
            File cache = new File(cacheDir(c), md5(clean + "|32|1.4|3.0") + ".wav");
            if (cache.exists() && cache.length() > 1024) return cache;

            String ref = ensureReference(c);
            if (ref == null) return null;

            JSONObject fileData = new JSONObject();
            fileData.put("path", ref);
            fileData.put("meta", new JSONObject().put("_type", "gradio.FileData"));
            fileData.put("orig_name", REF_NAME);
            fileData.put("mime_type", "audio/mpeg");

            JSONArray data = new JSONArray();
            data.put(fileData);
            data.put(clean);
            data.put(32);
            data.put(1.4);
            data.put(3.0);
            JSONObject payload = new JSONObject();
            payload.put("data", data);

            Request call = new Request.Builder()
                    .url(BASE + "/gradio_api/call/generate")
                    .post(RequestBody.create(payload.toString(),
                            MediaType.parse("application/json; charset=utf-8")))
                    .build();
            Response resp = HTTP.newCall(call).execute();
            String eventId;
            try {
                String raw = resp.body() == null ? "" : resp.body().string();
                if (!resp.isSuccessful()) return null;
                JSONObject root = new JSONObject(raw);
                eventId = root.optString("event_id", "");
                if (eventId.isEmpty()) {
                    int a = raw.indexOf("\"event_id\"");
                    if (a < 0) return null;
                    int q1 = raw.indexOf("\"", a + 12) + 1;
                    int q2 = raw.indexOf("\"", q1);
                    eventId = raw.substring(q1, q2);
                }
            } finally {
                resp.close();
            }
            if (eventId.isEmpty()) return null;

            String audioUrl = pollResult(eventId);
            if (audioUrl == null || audioUrl.isEmpty()) return null;

            Request dl = new Request.Builder().url(audioUrl).get().build();
            Response dr = HTTP.newCall(dl).execute();
            try {
                if (!dr.isSuccessful()) return null;
                InputStream in = dr.body().byteStream();
                File tmp = new File(cache.getAbsolutePath() + ".part");
                FileOutputStream fos = new FileOutputStream(tmp);
                byte[] t = new byte[16 * 1024];
                int n;
                while ((n = in.read(t)) > 0) fos.write(t, 0, n);
                fos.flush();
                fos.close();
                if (tmp.length() < 1024) {
                    tmp.delete();
                    return null;
                }
                if (!tmp.renameTo(cache)) {
                    FileInputStream fis = new FileInputStream(tmp);
                    FileOutputStream f2 = new FileOutputStream(cache);
                    byte[] t2 = new byte[16 * 1024];
                    int m;
                    while ((m = fis.read(t2)) > 0) f2.write(t2, 0, m);
                    f2.flush();
                    f2.close();
                    fis.close();
                    tmp.delete();
                }
                return cache.length() > 1024 ? cache : null;
            } finally {
                dr.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static String pollResult(String eventId) {
        // 公共 CPU 演示空间较慢，最多等约 24 秒；超时就回退 Edge，不让整段朗读卡住
        for (int i = 0; i < 12; i++) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException ie) {
                return null;
            }
            Request req = new Request.Builder()
                    .url(BASE + "/gradio_api/call/generate/" + eventId)
                    .get()
                    .build();
            Response resp;
            try {
                resp = HTTP.newCall(req).execute();
            } catch (Exception e) {
                continue;
            }
            try {
                String body = resp.body() == null ? "" : resp.body().string();
                if (body.contains("error") && !body.contains("complete")) return null;
                if (!body.contains("complete")) continue;
                // SSE 里最后一段 data: 是结果 JSON
                String last = "";
                for (String line : body.split("\n")) {
                    if (line.startsWith("data:")) last = line.substring(5).trim();
                }
                if (last.isEmpty()) continue;
                JSONArray arr = new JSONArray(last);
                if (arr.length() == 0) continue;
                JSONObject a = arr.optJSONObject(0);
                if (a == null) continue;
                String url = a.optString("url", "");
                String path = a.optString("path", "");
                if (url != null && !url.isEmpty()) return url;
                if (path != null && !path.isEmpty()) return BASE + "/gradio_api/file=" + path;
            } catch (Throwable t) {
                return null;
            } finally {
                resp.close();
            }
        }
        return null;
    }
}
