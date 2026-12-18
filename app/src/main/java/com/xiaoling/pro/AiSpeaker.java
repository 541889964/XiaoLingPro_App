package com.xiaoling.pro;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 小灵专用的拟人女声朗读器：
 * 1. 首选微软 Edge 神经女声「晓晓」（zh-CN-XiaoxiaoNeural，24kHz/48kbps MP3），自然度接近真人；
 *    语速/音高在服务端 SSML 里轻微调整，绝不在本机二次变调，避免机器味；
 * 2. Edge 不可达时自动回退百度「度小美」在线女声，再不行才用系统中文女声兜底；
 * 3. 合成结果按句缓存到本机，同一句话再次朗读零延迟；播放当前句时后台预取下一句，几乎没有句间空白；
 * 4. 支持随时打断、连续多句顺序朗读。
 */
public final class AiSpeaker {

    private static final String BAIDU_ENDPOINT = "https://fanyi.baidu.com/gettts?lan=zh&spd=%d&text=%s&source=web";
    private static final String EDGE_VOICE = "zh-CN-XiaoxiaoNeural";
    private static final long EDGE_COOLDOWN_MS = 120_000L;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xl-voice");
        t.setDaemon(true);
        return t;
    });
    private final File cacheDir;
    private final Object prefetchLock = new Object();
    private final Map<Integer, File> prefetched = new HashMap<>();
    private final Set<Integer> fetching = new HashSet<>();

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private String pendingLocal = null;

    private MediaPlayer player;
    private File playingFile;
    private volatile int generation = 0;
    private volatile String voiceName = "晓晓·神经女声";
    private volatile long edgeDownUntil = 0L;
    private boolean destroyed = false;

    public AiSpeaker(Context ctx) {
        app = ctx.getApplicationContext();
        cacheDir = new File(app.getCacheDir(), "xl_voice");
        try {
            if (!cacheDir.exists()) cacheDir.mkdirs();
        } catch (Exception ignored) {
        }
        try {
            tts = new TextToSpeech(app, status -> {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    ttsReady = true;
                    applyFemaleVoice(tts);
                    if (pendingLocal != null && !destroyed) {
                        String p = pendingLocal;
                        pendingLocal = null;
                        speakLocalNow(p);
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    public String voiceName() {
        return voiceName == null ? "" : voiceName;
    }

    /** 朗读一段文字（会先打断上一段）。 */
    public void speak(String text) {
        if (destroyed) return;
        final String out = clean(text);
        if (out.isEmpty()) return;
        final int myGen = ++generation;
        stopPlayback();
        stopLocal();
        clearPrefetch();
        final List<String> chunks = split(out);
        if (chunks.isEmpty()) return;
        final Style st = styleOf(out);
        playChunk(myGen, chunks, 0, st);
    }

    private void clearPrefetch() {
        synchronized (prefetchLock) {
            prefetched.clear();
            fetching.clear();
        }
    }

    private void playChunk(final int myGen, final List<String> chunks, final int idx, final Style st) {
        if (myGen != generation || destroyed) return;
        if (idx >= chunks.size()) return;
        File pre = null;
        boolean stillFetching = false;
        synchronized (prefetchLock) {
            pre = prefetched.remove(idx);
            stillFetching = fetching.contains(idx);
        }
        if (pre != null && pre.exists() && pre.length() > 1200) {
            if (startPlayback(myGen, pre, st, chunks, idx)) return;
        }
        if (stillFetching) {
            // 上一句还在播时后台正在预取这句，稍等预取完成再无缝播
            main.postDelayed(() -> {
                if (myGen != generation || destroyed) return;
                File f;
                boolean fetchingNow;
                synchronized (prefetchLock) {
                    f = prefetched.remove(idx);
                    fetchingNow = fetching.contains(idx);
                }
                if (f != null && f.exists() && f.length() > 1200) {
                    if (startPlayback(myGen, f, st, chunks, idx)) return;
                }
                if (fetchingNow) {
                    main.postDelayed(() -> playChunk(myGen, chunks, idx, st), 90);
                } else {
                    startFetchChunk(myGen, chunks, idx, st);
                }
            }, 90);
            return;
        }
        startFetchChunk(myGen, chunks, idx, st);
    }

    private void startFetchChunk(final int myGen, final List<String> chunks, final int idx, final Style st) {
        if (myGen != generation || destroyed) return;
        final String chunk = chunks.get(idx);
        pool.execute(() -> {
            if (myGen != generation || destroyed) return;
            File f = fetchVoice(chunk, st, myGen);
            final File got = f;
            main.post(() -> {
                if (myGen != generation || destroyed) return;
                if (got != null && got.exists() && got.length() > 1200) {
                    if (startPlayback(myGen, got, st, chunks, idx)) return;
                }
                // 在线女声都不可用：剩余内容全部交给本机女声兜底
                voiceName = "本机女声";
                StringBuilder rest = new StringBuilder();
                for (int i = idx; i < chunks.size(); i++) {
                    if (i > idx) rest.append('，');
                    rest.append(chunks.get(i));
                }
                speakLocal(rest.toString());
            });
        });
    }

    private boolean startPlayback(final int myGen, File file, Style st, List<String> chunks, int idx) {
        if (!playFile(myGen, file, st)) return false;
        if (player != null) {
            player.setOnCompletionListener(mp -> {
                if (myGen != generation || destroyed) return;
                playChunk(myGen, chunks, idx + 1, st);
            });
        }
        prefetchNext(myGen, chunks, idx + 1, st);
        return true;
    }

    private void prefetchNext(final int myGen, final List<String> chunks, final int nextIdx, final Style st) {
        if (myGen != generation || destroyed) return;
        if (nextIdx >= chunks.size()) return;
        synchronized (prefetchLock) {
            if (prefetched.containsKey(nextIdx) || fetching.contains(nextIdx)) return;
            fetching.add(nextIdx);
        }
        final String chunk = chunks.get(nextIdx);
        pool.execute(() -> {
            File f = null;
            try {
                if (myGen == generation && !destroyed) f = fetchVoice(chunk, st, myGen);
            } catch (Throwable ignored) {
            } finally {
                synchronized (prefetchLock) {
                    fetching.remove(nextIdx);
                    if (f != null && f.exists() && f.length() > 1200 && myGen == generation) {
                        prefetched.put(nextIdx, f);
                    }
                }
            }
        });
    }

    /** 依次尝试 Edge 晓晓神经女声 → 百度度小美，成功返回可播放的缓存文件。 */
    private File fetchVoice(String chunk, Style st, int myGen) {
        long now = System.currentTimeMillis();
        if (now >= edgeDownUntil) {
            File edgeCache = edgeCacheFile(chunk, st);
            if (edgeCache != null && edgeCache.exists() && edgeCache.length() > 1200) return edgeCache;
            if (myGen == generation && !destroyed) {
                File tmp = new File(cacheDir, "tmp_edge_" + System.nanoTime() + ".mp3");
                boolean ok = EdgeTts.synthesize(chunk, EDGE_VOICE, null, st.edgeRate, st.pitchHz, tmp);
                if (ok && tmp.exists() && tmp.length() > 1200) {
                    edgeDownUntil = 0L;
                    if (edgeCache != null) {
                        try {
                            if (edgeCache.exists()) edgeCache.delete();
                            if (tmp.renameTo(edgeCache)) return edgeCache;
                        } catch (Exception ignored) {
                        }
                    }
                    return tmp;
                }
                try {
                    tmp.delete();
                } catch (Exception ignored) {
                }
                // Edge 不可达：2 分钟内直接走备选，避免每句都白等连接超时
                edgeDownUntil = System.currentTimeMillis() + EDGE_COOLDOWN_MS;
            }
        }
        if (myGen != generation || destroyed) return null;
        File bdCache = baiduCacheFile(chunk, st);
        if (bdCache != null && bdCache.exists() && bdCache.length() > 1200) return bdCache;
        if (myGen != generation || destroyed) return null;
        return fetchBaiduToFile(chunk, st.spd, bdCache);
    }

    private File edgeCacheFile(String chunk, Style st) {
        try {
            String key = "edge_xiaoxiao_v1_" + st.edgeRate + "_" + st.pitchHz + "_"
                    + chunk.hashCode() + "_" + chunk.length();
            return new File(cacheDir, key + ".mp3");
        } catch (Exception e) {
            return null;
        }
    }

    private File baiduCacheFile(String chunk, Style st) {
        try {
            String key = "bd_v3_" + st.spd + "_" + chunk.hashCode() + "_" + chunk.length();
            return new File(cacheDir, key + ".mp3");
        } catch (Exception e) {
            return null;
        }
    }

    private File fetchBaiduToFile(String chunk, int spd, File cache) {
        HttpURLConnection c = null;
        InputStream in = null;
        FileOutputStream fo = null;
        try {
            String url = String.format(Locale.US, BAIDU_ENDPOINT, spd, URLEncoder.encode(chunk, "UTF-8"));
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(6000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36");
            c.setRequestProperty("Accept", "audio/mpeg,audio/*;q=0.9,*/*;q=0.5");
            int code = c.getResponseCode();
            if (code != 200) return null;
            String type = c.getContentType() == null ? "" : c.getContentType().toLowerCase(Locale.ROOT);
            if (type.contains("json") || type.contains("html") || type.contains("text")) return null;
            in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 3 * 1024 * 1024) break;
                bos.write(buf, 0, n);
            }
            byte[] data = bos.toByteArray();
            if (data.length < 1200) return null;
            if (data[0] == '{' || data[0] == '<') return null;
            File tmp = new File(cacheDir, "tmp_bd_" + System.nanoTime() + ".mp3");
            fo = new FileOutputStream(tmp);
            fo.write(data);
            fo.flush();
            fo.close();
            fo = null;
            if (cache != null) {
                try {
                    if (cache.exists()) cache.delete();
                    if (tmp.renameTo(cache)) return cache;
                    return tmp;
                } catch (Exception ignore) {
                    return tmp;
                }
            }
            return tmp;
        } catch (Exception ignored) {
            return null;
        } finally {
            try { if (fo != null) fo.close(); } catch (Exception ignored) {}
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            if (c != null) c.disconnect();
        }
    }

    private boolean playFile(final int myGen, File file, Style st) {
        if (myGen != generation || destroyed) return false;
        try {
            releasePlayer();
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            // 不在本机二次改音高/语速：神经声线的自然感来自服务端合成，
            // 本机再 setPitch/setSpeed 会带出明显机械味。
            mp.start();
            player = mp;
            playingFile = file;
            String fn = file.getName();
            if (fn.startsWith("edge_")) {
                voiceName = "晓晓·神经女声";
            } else if (fn.startsWith("bd_")) {
                voiceName = "在线女声·度小美";
            } else {
                voiceName = "在线女声·度小美";
            }
            return true;
        } catch (Exception e) {
            releasePlayer();
            return false;
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.setOnCompletionListener(null);
                player.setOnErrorListener(null);
                if (player.isPlaying()) player.stop();
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        playingFile = null;
    }

    private void stopPlayback() {
        releasePlayer();
    }

    private void stopLocal() {
        pendingLocal = null;
        if (tts != null && ttsReady) {
            try {
                tts.stop();
            } catch (Exception ignored) {
            }
        }
    }

    private void speakLocal(String text) {
        if (destroyed) return;
        if (tts == null || !ttsReady) {
            pendingLocal = text;
            return;
        }
        speakLocalNow(text);
    }

    private void speakLocalNow(String text) {
        voiceName = "本机女声";
        try {
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f);
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "xl_ai_voice");
        } catch (Exception ignored) {
        }
    }

    /** 立刻停止朗读（新消息 / 关闭面板 / 用户开始说话时调用）。 */
    public void stop() {
        generation++;
        clearPrefetch();
        stopPlayback();
        stopLocal();
    }

    public void shutdown() {
        destroyed = true;
        generation++;
        clearPrefetch();
        stopPlayback();
        stopLocal();
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
        try {
            pool.shutdownNow();
        } catch (Exception ignored) {
        }
    }

    // ==================== 文本清理 / 分句 / 情绪 ====================

    private static String clean(String text) {
        String out = text == null ? "" : text.trim();
        if (out.isEmpty()) return "";
        // 去掉协议动作块、Markdown、链接、表情符号
        out = out.replaceAll("\\[(?:PLAY|PLAYLIST|PAUSE|RESUME|NEXT|PREV|FAVORITE|OPEN_PLAYER|OPEN|REMEMBER|PLAY_QUERY|LYRIC|ISLAND|VOLUME|PIP|FULLSCREEN|SEEK|LOOP|MODE)[^\\]]*\\]", "");
        out = out.replaceAll("https?://\\S+", "");
        out = out.replace("**", "").replace("__", "").replace("`", "")
                .replace("#", "").replace("*", "");
        out = out.replaceAll("[\\uD800-\\uDFFF]", "");
        out = out.replaceAll("[\\u0000-\\u0008\\u000B-\\u001F]", "");
        out = out.replaceAll("\\s*\\n+\\s*", "，");
        out = out.replaceAll("\\s{2,}", " ");
        out = out.replaceAll("[，,]{2,}", "，");
        out = out.replaceAll("^[，。；、\\s]+", "");
        if (out.length() > 600) out = out.substring(0, 600) + "…";
        return out.trim();
    }

    private static List<String> split(String text) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isEmpty()) return chunks;
        final int MAX = 150;
        int start = 0;
        int len = text.length();
        while (start < len) {
            int end = Math.min(len, start + MAX);
            if (end < len) {
                int cut = -1;
                // 优先在句号/问号/感叹号处断开，保持整句语气自然；实在没有再退到逗号
                for (int i = end; i > start + 30; i--) {
                    char ch = text.charAt(i - 1);
                    if (ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == ';' || ch == '；') {
                        cut = i;
                        break;
                    }
                }
                if (cut < 0) {
                    for (int i = end; i > start + 40; i--) {
                        char ch = text.charAt(i - 1);
                        if (ch == '，' || ch == ',' || ch == '.' || ch == '、') {
                            cut = i;
                            break;
                        }
                    }
                }
                if (cut > start) end = cut;
            }
            String part = text.substring(start, end).trim();
            if (!part.isEmpty()) chunks.add(part);
            start = end;
            while (start < len && Character.isWhitespace(text.charAt(start))) start++;
        }
        return chunks;
    }

    private static final class Style {
        int spd;       // 百度回退源语速档位
        int edgeRate;  // Edge 晓晓 SSML 语速百分比
        int pitchHz;   // Edge 晓晓 SSML 音高 Hz

        Style(int spd, int edgeRate, int pitchHz) {
            this.spd = spd;
            this.edgeRate = edgeRate;
            this.pitchHz = pitchHz;
        }
    }

    private static Style styleOf(String text) {
        String t = text == null ? "" : text;
        // 温柔/难过语境：放慢一点、音高更柔
        if (t.matches("(?s).*(难过|伤心|抱歉|对不起|心疼|别哭|晚安|累了|辛苦|抱抱|想你|舍不得).*")) {
            return new Style(3, -4, -2);
        }
        // 开心/兴奋语境：语速微快、音高更亮
        if (t.matches("(?s).*(哈哈|开心|太棒|好耶|恭喜|厉害|喜欢|爱死|耶[！!]|真棒|太好了).*")
                || t.indexOf('！') >= 0 || t.indexOf('!') >= 0) {
            return new Style(5, 7, 8);
        }
        // 疑问句：句尾轻扬
        if (t.indexOf('？') >= 0 || t.indexOf('?') >= 0) {
            return new Style(4, 3, 5);
        }
        return new Style(4, 2, 0);
    }

    // ==================== 本机女声兜底（保留原有择优逻辑） ====================

    /**
     * 给任意 TextToSpeech 配置中文女声。返回选中的 voice 名称（未命中则为空串）。
     */
    public static String applyFemaleVoice(TextToSpeech tts) {
        if (tts == null) return "";
        try {
            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            Set<Voice> voiceSet = tts.getVoices();
            List<Voice> voices = new ArrayList<>();
            if (voiceSet != null) voices.addAll(voiceSet);

            Voice best = null;
            int bestScore = Integer.MIN_VALUE;
            for (Voice v : voices) {
                if (v == null || v.getLocale() == null) continue;
                Locale loc = v.getLocale();
                String lang = loc.getLanguage() == null ? "" : loc.getLanguage().toLowerCase(Locale.ROOT);
                String country = loc.getCountry() == null ? "" : loc.getCountry().toUpperCase(Locale.ROOT);
                String name = v.getName() == null ? "" : v.getName().toLowerCase(Locale.ROOT);

                boolean mandarin = lang.equals("zh") || lang.equals("cmn") || lang.equals("zho");
                if (!mandarin) continue;
                int score = 30;
                if (country.equals("CN") || name.contains("cn") || name.contains("china")
                        || name.contains("cmn") || name.contains("zh-cn") || name.contains("zh_cn")) {
                    score += 20;
                } else if (country.equals("TW") || country.equals("HK")) {
                    score -= 35;
                }

                int quality = v.getQuality();
                if (quality >= Voice.QUALITY_VERY_HIGH) score += 24;
                else if (quality >= Voice.QUALITY_HIGH) score += 16;
                else if (quality >= Voice.QUALITY_NORMAL) score += 6;

                if (v.getLatency() == Voice.LATENCY_LOW) score += 5;
                else if (v.getLatency() == Voice.LATENCY_HIGH) score -= 5;

                if (v.isNetworkConnectionRequired()) score += 6;

                boolean female = isFemaleName(name);
                boolean male = isMaleName(name);
                if (female) score += 70;
                if (male) score -= 130;

                if (name.contains("ccc")) score += 55;
                if (name.contains("dda")) score -= 110;
                if (name.contains("xiaoyan") || name.contains("xiaoxiao")
                        || name.contains("huihui") || name.contains("yaoyao")
                        || name.contains("tingting") || name.contains("meijia")
                        || name.contains("xiaoyi")) {
                    score += 65;
                }
                if (name.contains("yunxi") || name.contains("yunjian")
                        || name.contains("yunyang") || name.contains("kangkang")
                        || name.contains("zhiwei")) {
                    score -= 110;
                }

                if (score > bestScore) {
                    bestScore = score;
                    best = v;
                }
            }

            if (best != null) {
                int r = tts.setVoice(best);
                if (r == TextToSpeech.SUCCESS) {
                    tts.setPitch(1.03f);
                    tts.setSpeechRate(1.0f);
                    return best.getName() == null ? "" : best.getName();
                }
            }
            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            tts.setPitch(1.14f);
            tts.setSpeechRate(1.0f);
        } catch (Exception ignored) {
        }
        return "";
    }

    private static boolean isFemaleName(String name) {
        if (name == null) return false;
        return name.contains("female") || name.contains("woman") || name.contains("girl")
                || name.contains("nv") || name.contains("女")
                || name.contains("xiaoyan") || name.contains("xiaoxiao")
                || name.contains("xiaoyi") || name.contains("huihui")
                || name.contains("yaoyao") || name.contains("tingting")
                || name.contains("meijia") || name.contains("ccc")
                || name.contains("lili") || name.contains("mei");
    }

    private static boolean isMaleName(String name) {
        if (name == null) return false;
        if (name.contains("female")) return false;
        return name.contains("male") || name.contains("boy") || name.contains("man")
                || name.contains("男") || name.contains("yunxi")
                || name.contains("yunjian") || name.contains("yunyang")
                || name.contains("kangkang") || name.contains("zhiwei")
                || name.contains("dda");
    }
}