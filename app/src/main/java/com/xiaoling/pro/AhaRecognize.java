package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * AHA Music（ACRCloud 引擎）公开识别接口：
 *  - /identify：听周围正在播放的音乐（音频指纹，返回 score 0~100）
 *  - /humming：哼唱 / 吹口哨 / 清唱（旋律匹配，返回 score 0~1）
 * 实测：/identify 对《晴天》返回 100 分「晴天 (Sunny Day) - Jay Chou」；/humming 对同一段旋律返回 0.92；
 * 翻唱素材（非原唱）在 /humming 只有 0.17 且匹配到无关曲目，所以哼唱模式必须过阈值，不能见结果就信。
 * 不依赖登录 Cookie，但必须带 8 个空格的 marker 字段，否则被网关 403。
 */
public final class AhaRecognize {

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String MARKER = "        "; // 8 spaces，AHA web 端固定值
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(13, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build();

    private AhaRecognize() {}

    /** 听音识曲：返回最佳命中（score 0~100，>=25 才收），没有命中返回 null。 */
    public static SongRecognize.Candidate identify(short[] pcm16, int maxWindows) {
        return run("/identify", pcm16, maxWindows, 25.0, 100.0);
    }

    /**
     * 哼唱识曲：返回 raw 命中（包括低分），调用方按 score 阈值过滤：
     * >=0.5 可展示，>=0.6 可作为主结果；0.3~0.5 属于模糊匹配，不应直接当答案。
     */
    public static SongRecognize.Candidate humming(short[] pcm16, int maxWindows) {
        return run("/humming", pcm16, maxWindows, 0.0, 1.0);
    }

    private static SongRecognize.Candidate run(String path, short[] pcm16, int maxWindows,
                                               double minScore, double maxScore) {
        if (pcm16 == null || pcm16.length < 16000) return null;
        int win = Math.min(pcm16.length, 16000 * 10); // AHA 端识别 10 秒一窗
        List<Integer> starts = pickWindows(pcm16, win, Math.max(1, maxWindows));
        SongRecognize.Candidate best = null;
        for (int st : starts) {
            byte[] wav = makeWav(pcm16, st, win);
            SongRecognize.Candidate c = call(path, wav);
            if (c == null) continue;
            if (c.score < minScore) continue;
            if (best == null || c.score > best.score) best = c;
            // /identify 的 85+ 分、/humming 的 0.75+ 已经是强命中，立刻返回
            if (c.score >= maxScore * 0.85) break;
            if (maxScore <= 1.0 && c.score >= 0.75) break;
        }
        return best;
    }

    /**
     * 在整段音频里挑最「像音乐」的 10 秒窗口：除了音量，还看高频细节（预加重差分能量），
     * 这样旁边轰轰响的低频噪声 / 风声不会把窗口排名带偏；多个窗口尽量错开取不同片段。
     */
    private static List<Integer> pickWindows(short[] pcm, int win, int max) {
        List<Integer> out = new ArrayList<>();
        int total = pcm.length;
        if (total <= win) {
            out.add(0);
            return out;
        }
        double[] energy = blockScores(pcm, 8000); // 0.5 秒一格，比 1 秒更细
        int winBlocks = Math.max(1, win / 8000);
        int totalBlocks = energy.length;
        List<double[]> ranked = new ArrayList<>();
        for (int b = 0; b + winBlocks <= totalBlocks; b++) {
            double sum = 0;
            for (int k = 0; k < winBlocks; k++) sum += energy[b + k];
            ranked.add(new double[]{b * 8000, sum});
        }
        ranked.sort((a, b) -> Double.compare(b[1], a[1]));
        int gap = Math.min(win / 2, Math.max(8000, (total - win) / 2));
        for (double[] cand : ranked) {
            if (out.size() >= max) break;
            boolean tooClose = false;
            for (int s : out) if (Math.abs(s - (int) cand[0]) < gap) tooClose = true;
            if (!tooClose) out.add((int) cand[0]);
        }
        if (out.isEmpty()) out.add(0);
        return out;
    }

    /** 500ms 块打分：RMS 能量 + 预加重差分能量，压低低频噪声权重，并做邻域平滑避免突发响声。 */
    private static double[] blockScores(short[] pcm, int block) {
        int blocks = (pcm.length + block - 1) / block;
        double[] raw = new double[blocks];
        for (int b = 0; b < blocks; b++) {
            int s = b * block;
            int e = Math.min(pcm.length, s + block);
            double sum = 0, diff = 0;
            double prev = 0;
            for (int i = s; i < e; i++) {
                double v = pcm[i] / 32768.0;
                sum += v * v;
                double d = v - 0.95 * prev;
                diff += d * d;
                prev = v;
            }
            int n = Math.max(1, e - s);
            raw[b] = (sum + 6.0 * diff) / n;
        }
        double[] out = new double[blocks];
        for (int b = 0; b < blocks; b++) {
            double l = raw[b > 0 ? b - 1 : 0];
            double r = raw[b < blocks - 1 ? b + 1 : blocks - 1];
            out[b] = 0.25 * l + 0.5 * raw[b] + 0.25 * r;
        }
        return out;
    }

    private static SongRecognize.Candidate call(String path, byte[] wav) {
        try {
            RequestBody file = RequestBody.create(wav, MediaType.parse("audio/wav"));
            MultipartBody body = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("sample", "recording.wav", file)
                    .addFormDataPart("marker", MARKER)
                    .addFormDataPart("client_ref", "site:" + UUID.randomUUID().toString().toLowerCase(Locale.ROOT))
                    .build();
            Request req = new Request.Builder()
                    .url("https://aha-music.com" + path)
                    .header("User-Agent", UA)
                    .header("Accept-Language", "zh-CN,zh;q=0.9")
                    .header("Origin", "https://aha-music.com")
                    .header("Referer", "https://aha-music.com/zh/humming-song-finder")
                    .post(body)
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return null;
                String txt = r.body().string().trim();
                if (!txt.startsWith("{")) return null;
                JSONObject root = new JSONObject(txt);
                JSONObject d = root.optJSONObject("data");
                if (d == null) return null;
                String title = d.optString("title", "").trim();
                if (title.isEmpty()) return null;
                SongRecognize.Candidate c = new SongRecognize.Candidate();
                c.title = title;
                StringBuilder artists = new StringBuilder();
                JSONArray as = d.optJSONArray("artists");
                if (as != null) {
                    for (int i = 0; i < as.length(); i++) {
                        JSONObject a = as.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "").trim();
                        if (name.isEmpty()) continue;
                        if (artists.length() > 0) artists.append(" / ");
                        artists.append(name);
                    }
                }
                c.artist = artists.toString();
                JSONObject album = d.optJSONObject("album");
                if (album != null) c.album = album.optString("name", "").trim();
                if (album != null) {
                    String cov = album.optString("cover_art_url", "");
                    if (!cov.isEmpty()) c.cover = cov;
                }
                c.score = d.optDouble("score", 0);
                c.source = "/humming".equals(path) ? "AHA Music · 旋律识别" : "AHA Music · ACRCloud 听音识曲";
                if ("/humming".equals(path)) c.humming = true;
                upgradeWithExternalMetadata(d, c);
                // 哼唱接口常把中文歌名翻成英文（晴天 → Sunny Day）且 external_metadata 为空，
                // 但会带 ISRC；用 ISRC 去 MusicBrainz / 网易云反查中文标准名与歌手
                try {
                    JSONObject eids = d.optJSONObject("external_ids");
                    String isrc = eids == null ? "" : eids.optString("isrc", "").trim();
                    if (!isrc.isEmpty() && (!hasCjk(c.title) || !hasCjk(c.artist))) {
                        localizeByIsrc(isrc, c);
                    }
                } catch (Exception ignore) {}
                return c;
            }
        } catch (Exception ignore) {
            return null;
        }
    }

    /** ACRCloud 的 external_metadata.spotify 常带中文标准歌名，可把英文标题换回中文。 */
    private static void upgradeWithExternalMetadata(JSONObject d, SongRecognize.Candidate c) {
        try {
            JSONObject ext = d.optJSONObject("external_metadata");
            if (ext == null) return;
            JSONObject sp = ext.optJSONObject("spotify");
            if (sp != null) {
                JSONObject tr = sp.optJSONObject("track");
                if (tr != null) {
                    String name = tr.optString("name", "").trim();
                    if (!name.isEmpty() && hasCjk(name) && (!hasCjk(c.title) || c.title.contains("(") || c.title.contains("（"))) {
                        c.title = name;
                    }
                }
                JSONArray ars = sp.optJSONArray("artists");
                if (ars != null && ars.length() > 0) {
                    JSONObject a = ars.optJSONObject(0);
                    if (a != null) {
                        String name = a.optString("name", "").trim();
                        if (!name.isEmpty() && hasCjk(name) && !hasCjk(c.artist)) c.artist = name;
                    }
                }
            }
        } catch (Exception ignore) {
        }
    }

    /** 用 ISRC 反查中文曲目：MusicBrainz 优先（实测 TWK970300503 → 晴天 / 周杰倫），网易云兜底。 */
    private static void localizeByIsrc(String isrc, SongRecognize.Candidate c) {
        try {
            Request req = new Request.Builder()
                    .url("https://musicbrainz.org/ws/2/recording/?query=isrc:" + isrc + "&fmt=json")
                    .header("User-Agent", "XiaoLingPro/12.26.11 (https://github.com/541889964/XiaoLingPro_App)")
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (r.isSuccessful() && r.body() != null) {
                    String txt = r.body().string();
                    if (txt.startsWith("{")) {
                        JSONObject root = new JSONObject(txt);
                        JSONArray recs = root.optJSONArray("recordings");
                        if (recs != null) {
                            for (int i = 0; i < Math.min(recs.length(), 5); i++) {
                                JSONObject rec = recs.optJSONObject(i);
                                if (rec == null) continue;
                                String title = rec.optString("title", "").trim();
                                if (title.isEmpty() || !hasCjk(title)) continue;
                                String artist = joinArtistCredit(rec.optJSONArray("artist-credit"));
                                c.title = title;
                                if (!artist.isEmpty() && (!hasCjk(c.artist) || hasCjk(artist))) c.artist = artist;
                                JSONArray rels = rec.optJSONArray("releases");
                                if (rels != null && rels.length() > 0) {
                                    JSONObject rel = rels.optJSONObject(0);
                                    if (rel != null) {
                                        String album = rel.optString("title", "").trim();
                                        if (!album.isEmpty()) c.album = album;
                                    }
                                }
                                return;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignore) {}
        try {
            String u = "https://music.163.com/api/search/get/web?s=" + isrc + "&type=1&limit=5&offset=0";
            Request req = new Request.Builder().url(u)
                    .header("User-Agent", UA)
                    .header("Referer", "https://music.163.com/")
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return;
                String txt = r.body().string();
                if (!txt.startsWith("{")) return;
                JSONObject root = new JSONObject(txt);
                JSONObject result = root.optJSONObject("result");
                JSONArray songs = result == null ? null : result.optJSONArray("songs");
                if (songs == null) return;
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject s = songs.optJSONObject(i);
                    if (s == null) continue;
                    String name = s.optString("name", "").trim();
                    if (name.isEmpty() || !hasCjk(name)) continue;
                    c.title = name;
                    JSONArray as = s.optJSONArray("artists");
                    if (as != null && as.length() > 0) {
                        StringBuilder sb = new StringBuilder();
                        for (int j = 0; j < as.length(); j++) {
                            JSONObject a = as.optJSONObject(j);
                            if (a == null) continue;
                            String n = a.optString("name", "").trim();
                            if (n.isEmpty()) continue;
                            if (sb.length() > 0) sb.append(" / ");
                            sb.append(n);
                        }
                        if (sb.length() > 0) c.artist = sb.toString();
                    }
                    return;
                }
            }
        } catch (Exception ignore) {}
    }

    private static String joinArtistCredit(JSONArray credits) {
        if (credits == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < credits.length(); i++) {
            JSONObject o = credits.optJSONObject(i);
            if (o == null) continue;
            JSONObject a = o.optJSONObject("artist");
            String name = a == null ? o.optString("name", "") : a.optString("name", "");
            if (name == null || name.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(" / ");
            sb.append(name.trim());
        }
        return sb.toString();
    }

    private static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) return true;
        }
        return false;
    }

    /** 16k / 单声道 / 16bit WAV，给 AHA 上传用。 */
    public static byte[] makeWav(short[] pcm, int start, int len) {
        int n = Math.max(0, Math.min(len, pcm.length - start));
        int dataBytes = n * 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + dataBytes);
        writeAscii(out, "RIFF");
        writeIntLE(out, 36 + dataBytes);
        writeAscii(out, "WAVE");
        writeAscii(out, "fmt ");
        writeIntLE(out, 16);
        writeShortLE(out, 1);      // PCM
        writeShortLE(out, 1);      // mono
        writeIntLE(out, 16000);    // sample rate
        writeIntLE(out, 32000);    // byte rate
        writeShortLE(out, 2);      // block align
        writeShortLE(out, 16);     // bits
        writeAscii(out, "data");
        writeIntLE(out, dataBytes);
        for (int i = 0; i < n; i++) writeShortLE(out, pcm[start + i]);
        return out.toByteArray();
    }

    private static void writeAscii(ByteArrayOutputStream o, String s) {
        for (int i = 0; i < s.length(); i++) o.write(s.charAt(i));
    }

    private static void writeIntLE(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF); o.write((v >> 16) & 0xFF); o.write((v >> 24) & 0xFF);
    }

    private static void writeShortLE(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF);
    }
}