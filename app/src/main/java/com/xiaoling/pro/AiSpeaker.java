package com.xiaoling.pro;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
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
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 小灵专用的拟人女声朗读器：
 * 1. 首选在线「度小美」女声（百度翻译神经女声，语气自然、不生硬），按句子的情绪自动调语速/音高；
 * 2. 合成结果缓存到本机，同一句话再次朗读零延迟；
 * 3. 断网 / 接口异常时自动无缝回退到系统 TTS 里挑出来的中文女声，绝不哑火；
 * 4. 支持随时打断、连续多句顺序朗读。
 */
public final class AiSpeaker {

    private static final String ENDPOINT = "https://fanyi.baidu.com/gettts?lan=zh&spd=%d&text=%s&source=web";

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xl-voice");
        t.setDaemon(true);
        return t;
    });
    private final File cacheDir;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private String pendingLocal = null;

    private MediaPlayer player;
    private File playingFile;
    private int generation = 0;
    private volatile String voiceName = "在线女声·度小美";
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
                        speakLocal(p);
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
        final List<String> chunks = split(out);
        if (chunks.isEmpty()) return;
        final Style st = styleOf(out);
        playChunk(myGen, chunks, 0, st);
    }

    private void playChunk(final int myGen, final List<String> chunks, final int idx, final Style st) {
        if (myGen != generation || destroyed) return;
        if (idx >= chunks.size()) return;
        final String chunk = chunks.get(idx);
        final File cache = cacheFile(chunk, st.spd);
        if (cache != null && cache.exists() && cache.length() > 1200) {
            if (playFile(myGen, cache, st)) {
                player.setOnCompletionListener(mp -> {
                    if (myGen != generation) return;
                    playChunk(myGen, chunks, idx + 1, st);
                });
                return;
            }
        }
        pool.execute(() -> {
            if (myGen != generation) return;
            File f = null;
            try {
                f = fetchToFile(chunk, st.spd, cache);
            } catch (Exception ignored) {
            }
            final File got = f;
            main.post(() -> {
                if (myGen != generation || destroyed) return;
                if (got != null && got.exists() && got.length() > 1200 && playFile(myGen, got, st)) {
                    player.setOnCompletionListener(mp -> {
                        if (myGen != generation) return;
                        playChunk(myGen, chunks, idx + 1, st);
                    });
                } else {
                    // 在线女声不可用：剩余内容全部交给本机女声兜底
                    voiceName = "本机女声";
                    StringBuilder rest = new StringBuilder();
                    for (int i = idx; i < chunks.size(); i++) rest.append(chunks.get(i));
                    speakLocal(rest.toString());
                }
            });
        });
    }

    private File cacheFile(String chunk, int spd) {
        try {
            String key = "v2_" + spd + "_" + chunk.hashCode() + "_" + chunk.length();
            return new File(cacheDir, key + ".mp3");
        } catch (Exception e) {
            return null;
        }
    }

    private File fetchToFile(String chunk, int spd, File cache) throws Exception {
        HttpURLConnection c = null;
        InputStream in = null;
        FileOutputStream fo = null;
        try {
            String url = String.format(Locale.US, ENDPOINT, spd, URLEncoder.encode(chunk, "UTF-8"));
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(3500);
            c.setReadTimeout(6500);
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
            // JSON / HTML 错误页过滤（正常音频是 MP3：ID3 或 0xFF 帧同步）
            if (data[0] == '{' || data[0] == '<') return null;
            File tmp = new File(cacheDir, "tmp_" + System.nanoTime() + ".mp3");
            fo = new FileOutputStream(tmp);
            fo.write(data);
            fo.flush();
            fo.close();
            fo = null;
            if (cache != null) {
                try {
                    if (cache.exists()) cache.delete();
                    if (!tmp.renameTo(cache)) {
                        // rename 失败就直接用临时文件
                        return tmp;
                    }
                    return cache;
                } catch (Exception ignore) {
                    return tmp;
                }
            }
            return tmp;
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
            try {
                PlaybackParams pp = mp.getPlaybackParams();
                if (pp == null) pp = new PlaybackParams();
                pp.setSpeed(st.rate);
                pp.setPitch(st.pitch);
                mp.setPlaybackParams(pp);
            } catch (Exception ignored) {
            }
            mp.start();
            player = mp;
            playingFile = file;
            voiceName = "在线女声·度小美";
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
        stopPlayback();
        stopLocal();
    }

    public void shutdown() {
        destroyed = true;
        generation++;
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
        out = out.replaceAll("\\[(?:PLAY|PLAYLIST|PAUSE|RESUME|NEXT|PREV|FAVORITE|OPEN_PLAYER|OPEN|REMEMBER|PLAY_QUERY)[^\\]]*\\]", "");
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
        final int MAX = 110;
        int start = 0;
        int len = text.length();
        while (start < len) {
            int end = Math.min(len, start + MAX);
            if (end < len) {
                int cut = -1;
                for (int i = end; i > start + 30; i--) {
                    char ch = text.charAt(i - 1);
                    if (ch == '。' || ch == '！' || ch == '？' || ch == '；' || ch == '，'
                            || ch == '!' || ch == '?' || ch == ';' || ch == ',' || ch == '.') {
                        cut = i;
                        break;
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
        int spd;
        float rate;
        float pitch;

        Style(int spd, float rate, float pitch) {
            this.spd = spd;
            this.rate = rate;
            this.pitch = pitch;
        }
    }

    private static Style styleOf(String text) {
        String t = text == null ? "" : text;
        // 温柔/难过语境：放慢一点、音高更柔
        if (t.matches("(?s).*(难过|伤心|抱歉|对不起|心疼|别哭|晚安|累了|辛苦|抱抱|想你|舍不得).*")) {
            return new Style(3, 0.96f, 1.025f);
        }
        // 开心/兴奋语境：语速微快、音高更亮
        if (t.matches("(?s).*(哈哈|开心|太棒|好耶|恭喜|厉害|喜欢|爱死|耶[！!]|真棒|太好了).*")
                || t.indexOf('！') >= 0 || t.indexOf('!') >= 0) {
            return new Style(5, 1.06f, 1.06f);
        }
        // 疑问句：句尾轻扬
        if (t.indexOf('？') >= 0 || t.indexOf('?') >= 0) {
            return new Style(4, 1.02f, 1.045f);
        }
        return new Style(4, 1.0f, 1.03f);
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