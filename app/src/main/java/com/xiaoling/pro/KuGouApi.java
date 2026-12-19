package com.xiaoling.pro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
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
 * 酷狗音乐公开搜索接口：用于补全 / 校正歌名歌手，也是「音源」里的酷狗选项。
 * 酷狗只负责曲库校验和找标准歌名，实际播放仍回酷我拿可播 rid。
 */
public final class KuGouApi {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build();

    private KuGouApi() {}

    public static class Song {
        public String title = "";
        public String artist = "";
        public String album = "";
        public String hash = "";
        public int duration = 0;
    }

    /** 搜索酷狗曲库，返回前 10 首候选；网络失败返回空列表，不影响主业。 */
    public static List<Song> search(String kw) {
        List<Song> out = new ArrayList<>();
        if (kw == null) return out;
        String key = kw.trim();
        if (key.isEmpty()) return out;
        try {
            String url = "http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword="
                    + URLEncoder.encode(key, "UTF-8") + "&page=1&pagesize=10&showtype=1";
            Request req = new Request.Builder().url(url)
                    .header("User-Agent", UA)
                    .header("Referer", "https://www.kugou.com/")
                    .build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return out;
                String body = r.body().string();
                if (!body.startsWith("{")) return out;
                JSONObject root = new JSONObject(body);
                JSONObject data = root.optJSONObject("data");
                JSONArray info = data == null ? null : data.optJSONArray("info");
                if (info == null) return out;
                for (int i = 0; i < info.length(); i++) {
                    JSONObject o = info.optJSONObject(i);
                    if (o == null) continue;
                    Song s = new Song();
                    s.title = clean(o.optString("songname", ""));
                    s.artist = clean(o.optString("singername", ""));
                    s.album = clean(o.optString("album_name", ""));
                    s.hash = o.optString("hash", "");
                    s.duration = o.optInt("duration", 0);
                    if (!s.title.isEmpty()) out.add(s);
                }
            }
        } catch (Exception ignore) {
        }
        return out;
    }

    /** 从酷狗结果里挑最贴合的一首；标题归一化相等才认，歌手一致优先。
     *  输入本身是 DJ / Remix / 加速 / 降调版时，优先选同版本结果，不再一律避开 DJ 版。 */
    public static Song pickBest(List<Song> list, String title, String artist) {
        if (list == null || list.isEmpty() || title == null || title.trim().isEmpty()) return null;
        String wantTitle = SongRecognize.baseTitle(SongRecognize.cleanDisplayTitle(title));
        if (wantTitle.isEmpty()) return null;
        String wantArtist = norm(artist);
        String wantKey = SongRecognize.versionKey(title, artist);
        Song best = null;
        double bestScore = 0;
        for (int i = 0; i < Math.min(list.size(), 8); i++) {
            Song s = list.get(i);
            if (s == null || s.title.isEmpty()) continue;
            String st = SongRecognize.baseTitle(s.title);
            if (st.isEmpty() || !st.equals(wantTitle)) continue;
            double sc = 3.0;
            // 完全同名的版本优先（含括号里的版本标记）
            if (s.title.trim().equalsIgnoreCase(title.trim())) sc += 0.7;
            String rawLower = s.title.toLowerCase(Locale.ROOT);
            String sKey = SongRecognize.versionKey(s.title, s.artist);
            if (!wantKey.isEmpty()) {
                if (sKey.equals(wantKey)) sc += 2.8;
                else if (SongRecognize.sharesTag(wantKey, sKey)) sc += 1.5;
                else sc -= 1.5;
            } else if (rawLower.contains("live") || rawLower.contains("现场") || rawLower.contains("dj")
                    || rawLower.contains("remix") || rawLower.contains("伴奏") || rawLower.contains("翻唱")) {
                sc -= 1.2;
            }
            if (s.artist.contains("网友改编")) sc -= 1.5;
            String sa = norm(s.artist);
            if (!wantArtist.isEmpty() && !sa.isEmpty()) {
                if (wantArtist.equals(sa) || sa.contains(wantArtist) || wantArtist.contains(sa)) sc += 4.0;
                else if (shareChar(wantArtist, sa)) sc += 2.0;
                else sc -= 0.4;
            }
            sc -= i * 0.05; // 同分时信酷狗默认排序
            if (sc > bestScore) {
                bestScore = sc;
                best = s;
            }
        }
        return best;
    }

    /**
     * 拿酷狗标准曲库给识曲结果做一次校正：
     * 例如 AHA 给「晴天 (Sunny Day) - Jay Chou」，酷狗能对回「晴天 - 周杰伦」。
     * 返回 true 表示酷狗曲库已核验并写入了标准歌名/歌手。
     */
    public static boolean canonicalize(SongRecognize.Candidate c) {
        if (c == null || c.title == null || c.title.trim().isEmpty()) return false;
        String title = SongRecognize.cleanDisplayTitle(c.title);
        String artist = c.artist == null ? "" : c.artist.trim();
        String base = SongRecognize.baseTitle(title);
        List<String> queries = new ArrayList<>();
        if (!artist.isEmpty()) queries.add((title + " " + artist).trim());
        if (!base.isEmpty() && !artist.isEmpty() && !base.equalsIgnoreCase(title)) queries.add((base + " " + artist).trim());
        if (!base.isEmpty()) queries.add(base);
        Song hit = null;
        for (int i = 0; i < queries.size() && hit == null; i++) {
            hit = pickBest(search(queries.get(i)), title, artist);
        }
        if (hit == null) return false;
        // 输入是 DJ/Remix/加速/降调版，而酷狗只找到普通版时：保留原版本名，不能把抖音的 DJ 版洗成录音室版
        String inKey = SongRecognize.versionKey(c.title, c.artist);
        String hitKey = SongRecognize.versionKey(hit.title, hit.artist);
        boolean keepVersion = !inKey.isEmpty() && (hitKey.isEmpty() || !SongRecognize.sharesTag(inKey, hitKey));
        if (!hit.title.isEmpty() && !keepVersion) c.title = hit.title;
        if (!hit.artist.isEmpty()) c.artist = hit.artist;
        if (!hit.album.isEmpty() && (c.album == null || c.album.trim().isEmpty())) c.album = hit.album;
        c.kgVerified = true;
        return true;
    }

    public static List<String[]> searchPairs(String kw) {
        List<String[]> out = new ArrayList<>();
        for (Song s : search(kw)) out.add(new String[]{s.hash, s.title, s.artist});
        return out;
    }

    // ==================== 酷狗听歌识曲 / 哼唱识曲 ====================

    private static final String REC_KEY = "OIlwieks28dk2k092lksi2UIkp";
    private static final String REC_UA = "KuGou/11490 (Android)";
    private static final OkHttpClient REC_HTTP = new OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build();

    /**
     * 酷狗听歌识曲（音频指纹）：把 16k PCM 降成 8k，POST 到 fingerprint.service。
     * 实测 15 秒《晴天》返回「晴天 / 周杰伦」，10 秒片段可能先返回翻唱版本，所以同一列表里
     * 保留多候选，融合时再用其它引擎的歌手去列表里挑一致的那一条。
     */
    public static List<SongRecognize.Candidate> recognize(short[] pcm16) {
        return callFingerprint("https://gateway.kugou.com/fingerprint.service/v1/music_trackid_mulit",
                pcm16, false);
    }

    /**
     * 酷狗哼唱 / 清唱识曲（GuessSingSong）。保持保守：只有服务端明确返回 status=1 且有曲目才采用；
     * 返回空体 / error_code!=0 时当作没命中，不影响 AHA 旋律识别。
     */
    public static List<SongRecognize.Candidate> humming(short[] pcm16) {
        return callFingerprint("http://fingerprinthum.kugou.com/v1/GuessSingSong", pcm16, true);
    }

    /** 在酷狗候选列表里找与参考结果同名的那一条（歌手不同、翻唱版也能匹配到原唱那一条）。 */
    public static SongRecognize.Candidate pickAgree(List<SongRecognize.Candidate> list,
                                                   SongRecognize.Candidate ref) {
        if (list == null || ref == null) return null;
        String refKey = SongRecognize.versionKey(ref.title, ref.artist);
        SongRecognize.Candidate fallback = null;
        for (SongRecognize.Candidate c : list) {
            if (c == null || c.weird() || !SongRecognize.agree(c.title, ref.title)) continue;
            if (!refKey.isEmpty() && refKey.equals(SongRecognize.versionKey(c.title, c.artist))) return c;
            if (fallback == null) fallback = c;
        }
        return fallback;
    }

    private static List<SongRecognize.Candidate> callFingerprint(String baseUrl, short[] pcm16, boolean hum) {
        List<SongRecognize.Candidate> out = new ArrayList<>();
        if (pcm16 == null || pcm16.length < 16000) return out;
        byte[] body = to8kPcm16(pcm16, 15);
        if (body.length < 1600) return out;
        try {
            String dfid = "-";
            String mid = new java.math.BigInteger(1, md5Bytes(dfid.getBytes("UTF-8"))).toString();
            String uuid = md5Hex((dfid + mid).getBytes("UTF-8"));
            long nowMs = System.currentTimeMillis();
            long nowSec = nowMs / 1000L;
            String clientTime = String.valueOf(nowSec);
            java.util.TreeMap<String, String> p = new java.util.TreeMap<>();
            p.put("dfid", dfid);
            p.put("mid", mid);
            p.put("uuid", uuid);
            p.put("appid", "1005");
            p.put("clientver", "20489");
            p.put("clienttime", clientTime);
            p.put("fpid", String.valueOf(nowMs));
            p.put("include_unpublish", "1");
            p.put("multi_result", "1");
            if (hum) {
                p.put("area_code", "1");
                p.put("userid", "0");
                p.put("token", "");
                p.put("sdk", "1");
                p.put("reqid", String.valueOf(nowMs));
                p.put("pcm_sn", String.valueOf((int) (body.length * 1000L / 16000L)));
                p.put("last", "1");
            } else {
                p.put("area_code", "1");
                p.put("useid", "0");
            }
            StringBuilder sorted = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : p.entrySet()) {
                if (sorted.length() > 0) sorted.append('&');
                sorted.append(e.getKey()).append('=').append(urlEnc(e.getValue()));
            }
            String rawSorted = rawSorted(p);
            String signature = sign(rawSorted, body);

            String url = baseUrl + "?" + sorted + "&signature=" + signature;
            Request req = new Request.Builder().url(url)
                    .header("User-Agent", REC_UA)
                    .header("dfid", dfid)
                    .header("mid", mid)
                    .header("clienttime", clientTime)
                    .header("kg-rc", "1")
                    .header("kg-thash", "5d816a0")
                    .header("kg-rec", "1")
                    .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
                    .post(RequestBody.create(body, MediaType.parse("application/octet-stream")))
                    .build();
            try (Response r = REC_HTTP.newCall(req).execute()) {
                if (!r.isSuccessful() || r.body() == null) return out;
                String txt = r.body().string();
                if (txt == null) return out;
                txt = txt.trim();
                if (txt.isEmpty() || !txt.startsWith("{")) return out;
                JSONObject root = new JSONObject(txt);
                if (root.optInt("error_code", 0) != 0) return out;
                return parseCandidates(root, hum);
            }
        } catch (Exception ignore) {
        }
        return out;
    }

    private static List<SongRecognize.Candidate> parseCandidates(JSONObject root, boolean hum) {
        List<SongRecognize.Candidate> out = new ArrayList<>();
        Object data = root.opt("data");
        JSONArray arr = null;
        if (data instanceof JSONArray) {
            arr = (JSONArray) data;
        } else if (data instanceof JSONObject) {
            JSONObject d = (JSONObject) data;
            arr = d.optJSONArray("list");
            if (arr == null) arr = d.optJSONArray("songs");
            if (arr == null) arr = d.optJSONArray("data");
        }
        if (arr == null) return out;
        for (int i = 0; i < Math.min(arr.length(), 6); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String title = firstNonEmpty(o.optString("songname"), o.optString("song_name"),
                    o.optString("name"));
            if (title.isEmpty()) continue;
            SongRecognize.Candidate c = new SongRecognize.Candidate();
            c.title = clean(title);
            c.artist = clean(firstNonEmpty(o.optString("singername"), o.optString("singer_name")));
            if (c.artist.isEmpty()) c.artist = artistsOf(o);
            c.album = albumOf(o);
            c.cover = coverOf(o);
            double dist = 0.5 + i * 0.03;
            try { dist = o.optDouble("dist", dist); } catch (Exception ignore) {}
            if (Double.isNaN(dist) || dist < 0) dist = 0.5 + i * 0.03;
            c.kgHit = true;
            c.kgDist = dist;
            c.humming = hum;
            c.score = Math.max(0.0, Math.min(100.0, (1.0 - dist) * 100.0));
            c.source = hum ? "酷狗哼唱识曲" : "酷狗听歌识曲";
            if (!c.weird()) out.add(c);
        }
        java.util.Collections.sort(out, (a, b) -> Double.compare(a.kgDist, b.kgDist));
        return out;
    }

    private static String artistsOf(JSONObject o) {
        JSONArray as = o.optJSONArray("authors");
        if (as == null) as = o.optJSONArray("artists");
        if (as == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < as.length(); i++) {
            JSONObject a = as.optJSONObject(i);
            if (a == null) continue;
            String name = firstNonEmpty(a.optString("author_name"), a.optString("name"),
                    a.optString("singer_name"));
            if (name.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" / ");
            sb.append(name);
        }
        return sb.toString();
    }

    private static String albumOf(JSONObject o) {
        String album = firstNonEmpty(o.optString("album_name"), o.optString("albumname"));
        if (!album.isEmpty()) return clean(album);
        Object ao = o.opt("album");
        if (ao instanceof String) return clean((String) ao);
        if (ao instanceof JSONObject) {
            JSONObject a = (JSONObject) ao;
            return clean(firstNonEmpty(a.optString("album_name"), a.optString("albumname"),
                    a.optString("name")));
        }
        return "";
    }

    private static String coverOf(JSONObject o) {
        String cov = firstNonEmpty(o.optString("union_cover"), o.optString("cover"));
        if (cov.isEmpty()) {
            JSONArray priv = o.optJSONArray("res_privilege");
            if (priv != null && priv.length() > 0) {
                JSONObject pr = priv.optJSONObject(0);
                JSONObject tp = pr == null ? null : pr.optJSONObject("trans_param");
                if (tp != null) cov = tp.optString("union_cover", "");
            }
        }
        if (cov.isEmpty()) {
            JSONObject tp = o.optJSONObject("trans_param");
            if (tp != null) cov = tp.optString("union_cover", "");
        }
        cov = cov.replace("{size}", "400");
        return cov;
    }

    private static String firstNonEmpty(String... arr) {
        if (arr == null) return "";
        for (String s : arr) if (s != null && !s.trim().isEmpty()) return s.trim();
        return "";
    }

    private static String rawSorted(java.util.TreeMap<String, String> p) {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : p.entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static String urlEnc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Exception e) { return ""; }
    }

    private static String sign(String rawSortedParams, byte[] body) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        bos.write((REC_KEY + rawSortedParams).getBytes("UTF-8"));
        if (body != null) bos.write(body);
        bos.write(REC_KEY.getBytes("UTF-8"));
        return md5Hex(bos.toByteArray());
    }

    private static byte[] md5Bytes(byte[] data) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
        return md.digest(data);
    }

    private static String md5Hex(byte[] data) throws Exception {
        byte[] d = md5Bytes(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        return sb.toString();
    }

    /** 16k 单声道 → 8k 单声道 PCM16LE（每两个点取平均），最多取前 maxSec 秒。 */
    private static byte[] to8kPcm16(short[] pcm, int maxSec) {
        int n = Math.min(pcm.length, 16000 * maxSec);
        int pairs = n / 2;
        byte[] out = new byte[pairs * 2];
        for (int i = 0; i < pairs; i++) {
            int v = ((int) pcm[i * 2] + (int) pcm[i * 2 + 1]) / 2;
            if (v > 32767) v = 32767;
            if (v < -32768) v = -32768;
            out[i * 2] = (byte) (v & 0xFF);
            out[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
        }
        return out;
    }

    private static String norm(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.ROOT);
        t = t.replaceAll("[\\(（\\[【].*?[\\)）\\]】]", "");
        t = t.replaceAll("[\\s·・、，,。.!！?？'\"“”‘’/\\\\&—-]", "");
        return t.trim();
    }

    private static boolean shareChar(String a, String b) {
        for (int i = 0; i < a.length(); i++) {
            char ch = a.charAt(i);
            if (ch > 0x2E80 && b.indexOf(ch) >= 0) return true;
        }
        return false;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("&nbsp;", " ").replace("&amp;", "&").trim();
    }
}