package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Shazam 听歌识曲（内置签名算法，不依赖苹果开发者 Key）。
 * 用 zh-CN/CN 节点请求，返回中文歌名 / 歌手，识别率比单一网易云指纹稳定得多。
 */
public final class ShazamRecognize {

    private static final String TAG_URL = "https://amp.shazam.com/discovery/v5/zh-CN/CN/iphone/-/tag/";
    private static final String UA = "Shazam/3709 CFNetwork/1220.1 Darwin/20.3.0";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build();
    private static final SecureRandom RND = new SecureRandom();

    private ShazamRecognize() {}

    /** 从 48k 单声道 float PCM 里挑几个 10 秒窗口依次尝试，命中即返回。 */
    public static List<SongRecognize.Candidate> recognize(float[] pcm48k, String[] stageOut) {
        if (pcm48k == null || pcm48k.length < 48000 * 3) return new ArrayList<>();
        return recognize16k(resample16k(pcm48k), stageOut);
    }

    /** 直接吃 16k 单声道 PCM（麦克风录音 / 已重采样音频），免去先转 48k 的往返。 */
    public static List<SongRecognize.Candidate> recognize16k(short[] pcm16, String[] stageOut) {
        List<SongRecognize.Candidate> out = new ArrayList<>();
        if (pcm16 == null || pcm16.length < 16000 * 3) return out;
        int win = 16000 * 10;
        if (pcm16.length < win) win = pcm16.length;
        int total = pcm16.length;
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        if (total > win) {
            starts.add(Math.max(0, (total - win) / 2));
            starts.add(Math.max(0, total - win));
            int q = Math.max(0, (total - win) / 4);
            if (!starts.contains(q)) starts.add(q);
        }
        int tried = 0;
        for (int st : starts) {
            if (tried >= 4) break;
            tried++;
            if (stageOut != null) stageOut[0] = "Shazam 听音识曲（" + tried + "/" + Math.min(4, starts.size()) + " 段）…";
            short[] slice = new short[win];
            int copy = Math.min(win, total - st);
            if (copy <= 0) continue;
            System.arraycopy(pcm16, st, slice, 0, copy);
            String uri;
            try {
                uri = ShazamFingerprint.makeUri(slice, slice.length);
            } catch (Exception e) {
                continue;
            }
            SongRecognize.Candidate c = query(uri, slice.length * 1000 / 16000);
            if (c != null && c.title != null && !c.title.trim().isEmpty()) {
                out.add(c);
                break;
            }
        }
        return out;
    }

    private static SongRecognize.Candidate query(String uri, int sampleMs) {
        try {
            String u1 = uuidUpper(), u2 = uuidUpper();
            String url = TAG_URL + u1 + "/" + u2
                    + "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3"
                    + "&sharehub=true&hubv5minorversion=v5.1&hidelb=true&video=v3";
            JSONObject sig = new JSONObject();
            sig.put("uri", uri);
            sig.put("samplems", sampleMs);
            JSONObject body = new JSONObject();
            body.put("timezone", "Asia/Shanghai");
            body.put("signature", sig);
            body.put("timestamp", System.currentTimeMillis() / 1000);
            body.put("context", new JSONObject());
            body.put("geolocation", new JSONObject());
            Request req = new Request.Builder().url(url)
                    .header("User-Agent", UA)
                    .header("Content-Language", "zh-CN")
                    .header("Accept-Language", "zh-CN")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json; charset=utf-8")))
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return null;
                String txt = r.body().string();
                if (!txt.startsWith("{")) return null;
                JSONObject root = new JSONObject(txt);
                JSONObject track = root.optJSONObject("track");
                if (track == null) return null;
                String title = track.optString("title", "").trim();
                String artist = track.optString("subtitle", "").trim();
                if (title.isEmpty()) return null;
                SongRecognize.Candidate c = new SongRecognize.Candidate();
                c.title = title;
                c.artist = artist;
                c.source = "Shazam 听音识曲";
                JSONObject images = track.optJSONObject("images");
                if (images != null) {
                    c.cover = firstNonEmpty(images.optString("coverart"), images.optString("coverarthq"), images.optString("background"));
                    if (c.cover.startsWith("http://")) c.cover = c.cover.replace("http://", "https://");
                }
                JSONArray sections = track.optJSONArray("sections");
                if (sections != null) {
                    for (int i = 0; i < sections.length(); i++) {
                        JSONObject sec = sections.optJSONObject(i);
                        if (sec == null) continue;
                        JSONArray meta = sec.optJSONArray("metadata");
                        if (meta == null) continue;
                        for (int j = 0; j < meta.length(); j++) {
                            JSONObject m = meta.optJSONObject(j);
                            if (m == null) continue;
                            String k = m.optString("title", "");
                            String v = m.optString("text", "");
                            if (v.isEmpty()) continue;
                            if (k.contains("专辑") || k.toLowerCase(Locale.ROOT).contains("album")) {
                                c.album = v;
                                break;
                            }
                        }
                    }
                }
                return c;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstNonEmpty(String... arr) {
        for (String s : arr) if (s != null && !s.isEmpty()) return s;
        return "";
    }

    private static String uuidUpper() {
        return java.util.UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
    }

    /** 48k float → 16k short（取平均避免混叠，够签名算法用） */
    static short[] resample16k(float[] pcm48k) {
        int outLen = pcm48k.length / 3;
        short[] out = new short[outLen];
        for (int i = 0; i < outLen; i++) {
            int p = i * 3;
            float v = (pcm48k[p] + pcm48k[p + 1] + pcm48k[p + 2]) / 3f;
            if (v > 1f) v = 1f;
            if (v < -1f) v = -1f;
            out[i] = (short) Math.round(v * 32767f);
        }
        return out;
    }
}
