package com.xiaoling.pro;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.os.SystemClock;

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
 * 1. 首选微软 Edge 神经女声「夏茉参考声线」（24kHz/48kbps MP3），自然度接近真人；
 *    语速/音高在服务端 SSML 里轻微调整，绝不在本机二次变调，避免机器味；
 * 2. Edge 不可达时自动回退百度「度小美」在线女声，再不行才用系统中文女声兜底；
 * 3. 合成结果按句缓存到本机，同一句话再次朗读零延迟；播放当前句时后台预取下一句，几乎没有句间空白；
 * 4. 支持随时打断、连续多句顺序朗读。
 */
public final class AiSpeaker {

    private static final String BAIDU_ENDPOINT = "https://fanyi.baidu.com/gettts?lan=zh&spd=%d&text=%s&source=web";
    // 晓晓更自然温柔，作为默认主声线；晓伊更年轻灵动，作为备选
    private static final String[] EDGE_VOICES = {"zh-CN-XiaoxiaoNeural", "zh-CN-XiaoyiNeural"};
    private static final long EDGE_COOLDOWN_MS = 12_000L;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xl-voice");
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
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
    private String pendingLocalText = null;
    private int pendingLocalBase = 0;
    private int pendingLocalChars = 0;

    private MediaPlayer player;
    private File playingFile;
    private volatile int generation = 0;
    private volatile String voiceName = "夏茉参考女声";
    private volatile long edgeDownUntil = 0L;
    private volatile VoiceProfile profile;
    private int userSpeed = 0;
    private MediaPlayer nextPlayer;
    private File nextFile;
    private int nextIdx = -1;
    private boolean nextPrepared = false;
    private String pendingOnline = null;
    private boolean destroyed = false;

    /** 供桌宠悬浮字幕同步滚动 / 说完再收起。 */
    public interface Listener {
        void onSpeakStart(String text, String voice);
        void onSpeakProgress(String text, int spokenChars, int totalChars);
        void onSpeakEnd(String text, boolean interrupted);
    }

    private Listener listener;
    private String currentText = "";
    private int currentTotal = 0;
    private boolean active = false;
    private int chunkBase = 0;
    private int chunkChars = 0;
    private long chunkStart = 0L;
    private long chunkDuration = 0L;
    private boolean progressPosted = false;
    private String localPendingText = null;
    private int localPendingBase = 0;
    private int localPendingChars = 0;
    private int localToken = 0;
    private boolean localActive = false;

    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            progressPosted = false;
            if (!active || destroyed) return;
            long now = SystemClock.uptimeMillis();
            long pos = 0L;
            int dur = 0;
            try {
                if (player != null) {
                    pos = player.getCurrentPosition();
                    dur = player.getDuration();
                }
            } catch (Exception ignored) {
            }
            if (dur <= 0) dur = (int) chunkDuration;
            if (dur > 0 && chunkChars > 0) {
                float frac;
                if (pos >= 0) {
                    frac = Math.min(1f, Math.max(0f, pos / (float) dur));
                } else {
                    frac = Math.min(1f, Math.max(0f, (now - chunkStart) / (float) chunkDuration));
                }
                int spoken = chunkBase + Math.round(frac * chunkChars);
                notifyProgress(spoken);
                if (localActive && pendingLocal == null && now - chunkStart >= chunkDuration) {
                    // 本机 TTS 兜底：即使个别 ROM 不回调 onDone，也按预估时长自然收尾，不无限挂着字幕
                    finishLocal(localToken);
                    return;
                }
                if (player != null || localActive) postProgress(70);
            }
        }
    };

    private void postProgress(long delay) {
        if (progressPosted) return;
        progressPosted = true;
        main.postDelayed(progressTick, delay);
    }

    private void notifyProgress(int spoken) {
        if (listener == null) return;
        try { listener.onSpeakProgress(currentText, Math.max(0, Math.min(currentTotal, spoken)), currentTotal); } catch (Exception ignored) {}
    }

    private void notifyStart() {
        if (listener == null) return;
        try { listener.onSpeakStart(currentText, voiceName); } catch (Exception ignored) {}
    }

    private void notifyEnd(boolean interrupted) {
        if (listener == null) return;
        try { listener.onSpeakEnd(currentText, interrupted); } catch (Exception ignored) {}
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public AiSpeaker(Context ctx) {
        app = ctx.getApplicationContext();
        VoiceProfile.ensureBuiltIn(app);
        profile = VoiceProfile.get(app);
        userSpeed = AiSettings.voiceSpeed(app);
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
                    if (pendingLocal != null && active && !destroyed) {
                        String p = pendingLocal;
                        String full = pendingLocalText;
                        chunkBase = pendingLocalBase;
                        chunkChars = pendingLocalChars;
                        chunkStart = SystemClock.uptimeMillis();
                        localToken = generation;
                        localActive = true;
                        pendingLocal = null;
                        pendingLocalText = null;
                        speakLocalNow(p, full);
                    }
                }
            });
        } catch (Exception ignored) {
        }
        try {
            if (tts != null) {
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) {
                        if (utteranceId != null && utteranceId.startsWith("xl_ai_voice_")) {
                            int tok;
                            try { tok = Integer.parseInt(utteranceId.substring("xl_ai_voice_".length())); } catch (Exception e) { return; }
                            main.post(() -> finishLocal(tok));
                        }
                    }
                    @Override public void onError(String utteranceId) {
                        onDone(utteranceId);
                    }
                });
            }
        } catch (Exception ignored) {
        }
    }

    public String voiceName() {
        return voiceName == null ? "" : voiceName;
    }

    /** 去掉协议动作块后的可显示/可朗读全文（不截断）。 */
    public static String displayText(String text) {
        try { return clean(text); } catch (Exception e) { return text == null ? "" : text; }
    }

    /** 朗读一段文字（会先打断上一段）。 */
    public void speak(String text) {
        if (destroyed) return;
        VoiceProfile.ensureBuiltIn(app);
        profile = VoiceProfile.get(app);
        userSpeed = AiSettings.voiceSpeed(app);
        releaseNextPlayer();
        final String out = clean(text);
        if (out.isEmpty()) return;
        // 打断旧朗读但不把旧文本的结束回调误报成新文本结束
        final boolean wasActive = active;
        final String oldText = currentText;
        active = false;
        generation++;
        stopPlayback();
        stopLocal();
        clearPrefetch();
        pendingOnline = null;
        if (wasActive && listener != null) {
            try { listener.onSpeakEnd(oldText, true); } catch (Exception ignored) {}
        }
        final int myGen = generation;
        currentText = out;
        currentTotal = out.length();
        localActive = false;
        chunkDuration = 0L;
        chunkBase = 0;
        final List<String> chunks = split(out);
        if (chunks.isEmpty()) return;
        active = true;
        notifyStart();
        final Style st = styleOf(out);
        playChunk(myGen, chunks, 0, st);
    }

    /** 已在朗读时排队下一段：首句提前开口，后续内容等当前句读完再无缝接上。 */
    public void speakQueued(String text) {
        if (destroyed) return;
        final String out = clean(text);
        if (out.isEmpty()) return;
        if (active) {
            pendingOnline = out;
            return;
        }
        speak(out);
    }

    private int baseOf(List<String> chunks, int idx) {
        int n = 0;
        for (int i = 0; i < idx && i < chunks.size(); i++) n += chunks.get(i).length();
        return n;
    }

    private void clearPrefetch() {
        synchronized (prefetchLock) {
            prefetched.clear();
            fetching.clear();
        }
    }

    private void playChunk(final int myGen, final List<String> chunks, final int idx, final Style ignoredStyle) {
        if (myGen != generation || destroyed) return;
        if (idx >= chunks.size()) return;
        // 每句单独判情绪：陈述句平稳、开心句更亮更快、疑问句句尾上扬、难过句更轻更慢
        final Style st = styleOf(chunks.get(idx));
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
                chunkBase = baseOf(chunks, idx);
                chunkChars = rest.length();
                chunkDuration = Math.max(900L, (long) (rest.length() * 205f));
                chunkStart = SystemClock.uptimeMillis();
                localToken = myGen;
                localActive = true;
                speakLocal(rest.toString());
                postProgress(50);
            });
        });
    }

    private boolean startPlayback(final int myGen, File file, Style st, List<String> chunks, int idx) {
        if (myGen != generation || destroyed) return false;
        releasePlayer();
        releaseNextPlayer();
        MediaPlayer mp = createPlayer(file);
        if (mp == null) return false;
        player = mp;
        playingFile = file;
        chunkBase = baseOf(chunks, idx);
        chunkChars = chunks.get(idx).length();
        chunkDuration = 0L;
        chunkStart = SystemClock.uptimeMillis();
        localActive = false;
        mp.setOnPreparedListener(m -> {
            if (myGen != generation || destroyed) return;
            int dur = 0;
            try { dur = m.getDuration(); } catch (Exception ignored) {}
            if (dur < 260) dur = Math.max(900, Math.round(chunkChars * 205f));
            chunkDuration = dur;
            chunkStart = SystemClock.uptimeMillis();
            postProgress(36);
            try { m.start(); } catch (Exception ignored) { releasePlayer(); finishOnline(myGen); }
        });
        mp.setOnCompletionListener(m -> {
            if (myGen != generation || destroyed) return;
            if (nextPlayer != null && nextPrepared && nextIdx == idx + 1) {
                swapNextPlayer(myGen, chunks, st);
            } else if (idx + 1 >= chunks.size()) {
                finishOnline(myGen);
            } else {
                playChunk(myGen, chunks, idx + 1, st);
            }
        });
        mp.setOnErrorListener((m, what, extra) -> {
            if (myGen == generation && !destroyed) {
                releasePlayer();
                finishOnline(myGen);
            }
            return true;
        });
        prefetchNext(myGen, chunks, idx + 1, st);
        return true;
    }

    private MediaPlayer createPlayer(File file) {
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.prepareAsync();
            return mp;
        } catch (Exception e) {
            return null;
        }
    }

    private void prepareNextPlayer(final int myGen, final int idx, File file) {
        if (myGen != generation || destroyed || file == null || !file.exists()) return;
        releaseNextPlayer();
        MediaPlayer mp = createPlayer(file);
        if (mp == null) return;
        nextPlayer = mp;
        nextFile = file;
        nextIdx = idx;
        nextPrepared = false;
        mp.setOnPreparedListener(m -> {
            if (myGen != generation || destroyed) return;
            nextPrepared = true;
        });
        mp.setOnErrorListener((m, what, extra) -> {
            releaseNextPlayer();
            return true;
        });
    }

    private void swapNextPlayer(final int myGen, List<String> chunks, Style st) {
        if (nextPlayer == null) return;
        releasePlayer();
        player = nextPlayer;
        playingFile = nextFile;
        int idx = nextIdx;
        nextPlayer = null;
        nextFile = null;
        nextIdx = -1;
        nextPrepared = false;
        chunkBase = baseOf(chunks, idx);
        chunkChars = chunks.get(idx).length();
        int dur = 0;
        try { dur = player != null ? player.getDuration() : 0; } catch (Exception ignored) {}
        if (dur < 260) dur = Math.max(900, Math.round(chunkChars * 205f));
        chunkDuration = dur;
        chunkStart = SystemClock.uptimeMillis();
        localActive = false;
        postProgress(36);
        player.setOnCompletionListener(mp -> {
            if (myGen != generation || destroyed) return;
            if (idx + 1 >= chunks.size()) finishOnline(myGen);
            else playChunk(myGen, chunks, idx + 1, st);
        });
        player.setOnErrorListener((mp, what, extra) -> {
            if (myGen == generation && !destroyed) {
                releasePlayer();
                finishOnline(myGen);
            }
            return true;
        });
        prefetchNext(myGen, chunks, idx + 1, st);
    }

    private void releaseNextPlayer() {
        if (nextPlayer != null) {
            try {
                nextPlayer.setOnCompletionListener(null);
                nextPlayer.setOnErrorListener(null);
                if (nextPlayer.isPlaying()) nextPlayer.stop();
            } catch (Exception ignored) {
            }
            try { nextPlayer.release(); } catch (Exception ignored) {
            }
            nextPlayer = null;
        }
        nextFile = null;
        nextIdx = -1;
        nextPrepared = false;
    }

    /** 在线音色整段读完：把进度补齐到全文末尾并通知结束（字幕据此延迟收起）。 */
    private void finishOnline(int myGen) {
        if (destroyed || myGen != generation || !active) return;
        main.removeCallbacks(progressTick);
        progressPosted = false;
        chunkDuration = 0L;
        notifyProgress(currentTotal);
        active = false;
        notifyEnd(false);
        String queued = pendingOnline;
        pendingOnline = null;
        if (queued != null && !queued.isEmpty()) speak(queued);
    }

    /** 本机兜底 TTS 读完（或预估时长到点）：同样以全文进度收尾。 */
    private void finishLocal(int tok) {
        if (destroyed || !active || !localActive || tok != localToken) return;
        localActive = false;
        main.removeCallbacks(progressTick);
        progressPosted = false;
        chunkDuration = 0L;
        notifyProgress(currentTotal);
        active = false;
        notifyEnd(false);
        String queued = pendingOnline;
        pendingOnline = null;
        if (queued != null && !queued.isEmpty()) speak(queued);
    }

    private void prefetchNext(final int myGen, final List<String> chunks, final int nextIdx, final Style st) {
        if (myGen != generation || destroyed) return;
        if (nextIdx >= chunks.size()) return;
        synchronized (prefetchLock) {
            if (prefetched.containsKey(nextIdx) || fetching.contains(nextIdx)) return;
            fetching.add(nextIdx);
        }
        final String chunk = chunks.get(nextIdx);
        final Style nst = styleOf(chunk);
        pool.execute(() -> {
            File f = null;
            try {
                if (myGen == generation && !destroyed) f = fetchVoice(chunk, nst, myGen);
            } catch (Throwable ignored) {
            } finally {
                synchronized (prefetchLock) {
                    fetching.remove(nextIdx);
                    if (f != null && f.exists() && f.length() > 1200 && myGen == generation) {
                        prefetched.put(nextIdx, f);
                    }
                }
                if (f != null && f.exists() && f.length() > 1200 && myGen == generation) {
                    final File ready = f;
                    main.post(() -> prepareNextPlayer(myGen, nextIdx, ready));
                }
            }
        });
    }

    /** 依次尝试最匹配的 Edge 神经声线（快速失败优先，不把首字延迟拖到几十秒）→ 百度度小美兜底。 */
    private File fetchVoice(String chunk, Style st, int myGen) {
        long now = System.currentTimeMillis();
        String[] voices = voiceChain();
        if (now >= edgeDownUntil) {
            for (String voice : voices) {
                if (myGen != generation || destroyed) return null;
                File edgeCache = edgeCacheFile(chunk, st, voice);
                if (edgeCache != null && edgeCache.exists() && edgeCache.length() > 1200) {
                    voiceName = voiceLabel(voice);
                    return edgeCache;
                }
            }
            long t0 = SystemClock.elapsedRealtime();
            for (int vi = 0; vi < voices.length; vi++) {
                String voice = voices[vi];
                if (myGen != generation || destroyed) return null;
                File tmp = new File(cacheDir, "tmp_edge_" + System.nanoTime() + ".mp3");
                boolean ok = EdgeTts.synthesize(chunk, voice, null, st.edgeRate, st.pitchHz, st.volumePct, tmp);
                if (ok && tmp.exists() && tmp.length() > 1200) {
                    edgeDownUntil = 0L;
                    voiceName = voiceLabel(voice);
                    File edgeCache = edgeCacheFile(chunk, st, voice);
                    if (edgeCache != null) {
                        try {
                            if (edgeCache.exists()) edgeCache.delete();
                            if (tmp.renameTo(edgeCache)) return edgeCache;
                        } catch (Exception ignored) {
                        }
                    }
                    return tmp;
                }
                try { tmp.delete(); } catch (Exception ignored) {}
                // 主声线若已耗时超过 2.5 秒，直接走快速兜底，不再叠加第二轮等待
                if (SystemClock.elapsedRealtime() - t0 > 2500L) break;
            }
            // 仅短暂降级 12 秒，网络恢复后立刻回到自然神经声线
            edgeDownUntil = System.currentTimeMillis() + EDGE_COOLDOWN_MS;
        }
        if (myGen != generation || destroyed) return null;
        File bdCache = baiduCacheFile(chunk, st);
        if (bdCache != null && bdCache.exists() && bdCache.length() > 1200) return bdCache;
        if (myGen != generation || destroyed) return null;
        return fetchBaiduToFile(chunk, st.spd, bdCache);
    }

    /** 当前生效的声线顺序：内置参考声线 → 晓晓 → 晓伊（去重）。 */
    private String[] voiceChain() {
        VoiceProfile p = profile;
        if (p == null || !p.enabled || p.voice == null || p.voice.trim().isEmpty()) return EDGE_VOICES;
        String v = p.voice.trim();
        List<String> out = new ArrayList<>();
        out.add(v);
        for (String x : EDGE_VOICES) if (!x.equals(v)) out.add(x);
        return out.toArray(new String[0]);
    }

    private String voiceLabel(String voice) {
        VoiceProfile p = profile;
        if (p != null && p.enabled) {
            return p.label == null || p.label.isEmpty() ? "夏茉参考女声" : p.label;
        }
        if (voice != null && voice.contains("Xiaoyi")) return "晓伊·神经女声";
        if (voice != null && voice.contains("Yunxi")) return "云希·神经男声";
        if (voice != null && voice.contains("Yunyang")) return "云扬·神经男声";
        return "晓晓·神经女声";
    }

    private File edgeCacheFile(String chunk, Style st, String voice) {
        try {
            String key = "edge_v4_" + voice + "_" + st.edgeRate + "_" + st.pitchHz + "_" + st.volumePct + "_"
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
            c.setConnectTimeout(2500);
            c.setReadTimeout(4000);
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
        pendingLocalText = null;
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
            pendingLocalText = currentText;
            pendingLocalBase = chunkBase;
            pendingLocalChars = chunkChars;
            return;
        }
        speakLocalNow(text, currentText);
    }

    private void speakLocalNow(String text, String fullText) {
        voiceName = "本机女声";
        try {
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f);
            tts.setSpeechRate(userSpeed < 0 ? 0.86f : (userSpeed > 0 ? 1.14f : 1.0f));
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "xl_ai_voice_" + generation);
        } catch (Exception ignored) {
            finishLocal(generation);
        }
    }

    /** 立刻停止朗读（新消息 / 关闭面板 / 用户开始说话时调用）。 */
    public void stop() {
        boolean wasActive = active;
        String oldText = currentText;
        active = false;
        localActive = false;
        generation++;
        main.removeCallbacks(progressTick);
        progressPosted = false;
        chunkDuration = 0L;
        clearPrefetch();
        pendingOnline = null;
        releaseNextPlayer();
        stopPlayback();
        stopLocal();
        if (wasActive) {
            try { listener.onSpeakProgress(oldText, currentTotal, currentTotal); } catch (Exception ignored) {}
            try { listener.onSpeakEnd(oldText, true); } catch (Exception ignored) {}
        }
    }

    public void shutdown() {
        destroyed = true;
        generation++;
        clearPrefetch();
        pendingOnline = null;
        releaseNextPlayer();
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
        out = out.replaceAll("\\[(?:PLAY|PLAYLIST|PAUSE|RESUME|NEXT|PREV|FAVORITE|OPEN_PLAYER|OPEN|REMEMBER|PLAY_QUERY|LYRIC|ISLAND|VOLUME|PIP|FULLSCREEN|SEEK|LOOP|MODE|SEARCH|PLAY_INDEX|RECOGNIZE|SOURCE|LYRIC_POS)[^\\]]*\\]", "");
        out = out.replaceAll("https?://\\S+", "");
        out = out.replace("**", "").replace("__", "").replace("`", "")
                .replace("#", "").replace("*", "");
        out = out.replaceAll("[\\uD800-\\uDFFF]", "");
        out = out.replaceAll("[\\u0000-\\u0008\\u000B-\\u001F]", "");
        out = out.replaceAll("\\s*\\n+\\s*", "，");
        out = out.replaceAll("\\s{2,}", " ");
        out = out.replaceAll("[，,]{2,}", "，");
        out = out.replaceAll("^[，。；、\\s]+", "");
        if (out.length() > 1200) out = out.substring(0, 1200) + "…";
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
        int edgeRate;  // Edge SSML 语速百分比
        int pitchHz;   // Edge SSML 音高 Hz
        int volumePct; // Edge SSML 音量起伏百分比

        Style(int spd, int edgeRate, int pitchHz, int volumePct) {
            this.spd = spd;
            this.edgeRate = edgeRate;
            this.pitchHz = pitchHz;
            this.volumePct = volumePct;
        }
    }

    private Style styleOf(String text) {
        String t = text == null ? "" : text;
        Style raw;
        // 温柔/难过语境：放慢一点、音高更柔、音量更收
        if (t.matches("(?s).*(难过|伤心|抱歉|对不起|心疼|别哭|晚安|累了|辛苦|抱抱|想你|舍不得).*")) {
            raw = new Style(3, -6, -4, -6);
        } else if (t.matches("(?s).*(哈哈|开心|太棒|好耶|恭喜|厉害|喜欢|爱死|耶[！!]|真棒|太好了).*")
                || t.indexOf('！') >= 0 || t.indexOf('!') >= 0) {
            // 开心/兴奋语境：语速更轻快、音高更亮、音量抬起
            raw = new Style(5, 9, 12, 8);
        } else if (t.indexOf('？') >= 0 || t.indexOf('?') >= 0) {
            // 疑问句：句尾轻扬
            raw = new Style(4, 4, 7, 2);
        } else {
            raw = new Style(4, 2, 0, 0);
        }
        // 内置参考音频：按样本能量起伏放大情绪动态，并叠上样本音高与用户语速档位
        VoiceProfile p = profile;
        if (p != null && p.enabled) {
            float e = Math.max(0.70f, Math.min(1.70f, p.energy));
            raw.edgeRate = Math.max(-35, Math.min(45, Math.round(raw.edgeRate * e) + p.ratePct + userSpeed));
            raw.pitchHz = Math.max(-90, Math.min(90, Math.round(raw.pitchHz * e) + p.pitchHz));
            raw.volumePct = Math.max(-18, Math.min(18, Math.round(raw.volumePct * e) + p.volumePct));
        } else {
            raw.edgeRate = Math.max(-35, Math.min(45, raw.edgeRate + userSpeed));
        }
        raw.spd = userSpeed < 0 ? 3 : (userSpeed > 0 ? 5 : raw.spd);
        return raw;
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