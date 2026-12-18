package com.xiaoling.pro;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 小灵朗读器（12.26.31 全新重写）。
 *
 * 只有一个朗读状态机：一句一个音频文件，播到哪报到哪。
 * 1) 音色：真实克隆（VoiceCloneTts，参考音频＝用户给的夏茉原声）→ Edge 神经女声 → 百度 → 系统女声，逐级兜底；
 * 2) 分句播放：当前句开播时立刻预取下一句，并把下一句的 MediaPlayer 提前 prepare 好，句间不留空白；
 * 3) 字幕：进度取播放器真实位置换算成字数，永远跟着声音走，不会字幕先跑完；
 * 4) 打断：generation 计数 + 彻底释放播放器，任何时刻 stop 都不会残留上一句的声音或回调。
 */
public final class AiSpeaker {

    private static final String BAIDU_ENDPOINT =
            "https://fanyi.baidu.com/gettts?lan=zh&spd=%d&text=%s&source=web";
    private static final String[] EDGE_FALLBACK = {"zh-CN-XiaoxiaoNeural", "zh-CN-XiaoyiNeural"};

    public interface Listener {
        void onSpeakStart(String text, String voice);
        void onSpeakProgress(String text, int spokenChars, int totalChars);
        void onSpeakEnd(String text, boolean interrupted);
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(3, new java.util.concurrent.ThreadFactory() {
        private int n = 0;
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "xl-voice-" + (++n));
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            t.setDaemon(true);
            return t;
        }
    });
    private final File cacheDir;

    private Listener listener;
    private volatile int gen = 0;
    private volatile boolean destroyed = false;

    private String fullText = "";
    private int totalChars = 0;
    private List<String> parts = new ArrayList<>();
    private int partIdx = -1;
    private int partBase = 0;
    private int partLen = 0;

    private MediaPlayer player;
    private MediaPlayer standby;
    private int standbyIdx = -1;
    private File standbyFile;
    private final java.util.Map<Integer, File> readyFiles = new java.util.HashMap<>();
    private final java.util.Set<Integer> prefetching = new java.util.HashSet<>();
    private int prefetchGen = -1;
    private long partDuration = 0L;
    private long partStartAt = 0L;
    private boolean active = false;
    private boolean tickScheduled = false;
    private String queuedText;
    private volatile String voiceName = "夏茉原声克隆";

    private TextToSpeech sys;
    private boolean sysReady = false;
    private volatile boolean sysMode = false;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            tickScheduled = false;
            if (destroyed || !active) return;
            if (sysMode) {
                // 系统女声没有播放器位置，用预估时长推进字幕，读完整段才收
                long el = SystemClock.uptimeMillis() - partStartAt;
                float fr = partDuration <= 0 ? 0f : Math.min(1f, el / (float) partDuration);
                reportProgress(partBase + Math.round(fr * partLen));
                scheduleTick(110);
                return;
            }
            MediaPlayer p = player;
            if (p == null) return;
            int pos = 0, dur = 0;
            try {
                pos = p.getCurrentPosition();
                dur = p.getDuration();
            } catch (Exception ignored) {
            }
            if (dur <= 0) dur = (int) partDuration;
            long elapsed = SystemClock.uptimeMillis() - partStartAt;
            float frac;
            if (dur > 200) frac = Math.min(1f, Math.max(0f, pos / (float) dur));
            else if (partDuration > 0) frac = Math.min(1f, Math.max(0f, elapsed / (float) partDuration));
            else frac = 0f;
            reportProgress(partBase + Math.round(frac * partLen));
            scheduleTick(60);
        }
    };

    public AiSpeaker(Context ctx) {
        app = ctx.getApplicationContext();
        cacheDir = new File(app.getCacheDir(), "xl_voice");
        if (!cacheDir.exists()) cacheDir.mkdirs();
        try {
            sys = new TextToSpeech(app, status -> {
                if (status == TextToSpeech.SUCCESS && sys != null) {
                    sysReady = true;
                    applyFemaleVoice(sys);
                }
            });
            if (sys != null) {
                sys.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onDone(String id) { main.post(() -> finishSys(id)); }
                    @Override public void onError(String id) { main.post(() -> finishSys(id)); }
                });
            }
        } catch (Exception ignored) {
        }
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public String voiceName() {
        String v = voiceName;
        return v == null ? "" : v;
    }

    public static String displayText(String text) {
        try {
            return clean(text);
        } catch (Exception e) {
            return text == null ? "" : text;
        }
    }

    // ==================== 对外：说一段 / 排队续说 ====================

    public void speak(String text) {
        if (destroyed) return;
        final String out = clean(text);
        if (out.isEmpty()) return;
        final boolean wasActive = active;
        final String oldText = fullText;
        hardStop();
        gen++;
        final int myGen = gen;
        if (wasActive) notifyEnd(oldText, true);

        fullText = out;
        totalChars = out.length();
        parts = split(out);
        partIdx = -1;
        queuedText = null;
        if (parts.isEmpty()) return;
        active = true;
        voiceName = VoiceCloneTts.hasKey(app) ? "夏茉原声克隆"
                : (profileVoiceLabel());
        notifyStart();
        next(myGen, 0);
    }

    /** 朗读中追加内容：当前句读完无缝接上，不打断正在播的这句。 */
    public void speakQueued(String text) {
        if (destroyed) return;
        final String out = clean(text);
        if (out.isEmpty()) return;
        if (!active) {
            speak(out);
            return;
        }
        queuedText = queuedText == null ? out : queuedText + "\n" + out;
    }

    public void stop() {
        if (destroyed) return;
        boolean was = active;
        String t = fullText;
        hardStop();
        gen++;
        active = false;
        if (was) notifyEnd(t, true);
    }

    public void shutdown() {
        destroyed = true;
        active = false;
        gen++;
        hardStop();
        try {
            if (sys != null) {
                sys.stop();
                sys.shutdown();
            }
        } catch (Exception ignored) {
        }
        try {
            pool.shutdownNow();
        } catch (Exception ignored) {
        }
    }

    // ==================== 播放主流程 ====================

    private void next(final int myGen, final int idx) {
        if (myGen != gen || destroyed || !active) return;
        if (idx >= parts.size()) {
            finishAll(myGen);
            return;
        }
        partIdx = idx;
        partBase = baseOf(idx);
        partLen = parts.get(idx).length();
        final Style style = styleOf(parts.get(idx));

        // 已经到了下一句，说明备播播放器用不上了（同一句才可复用）
        MediaPlayer ready = null;
        if (standby != null && standbyIdx == idx) {
            ready = standby;
            standby = null;
            standbyIdx = -1;
            standbyFile = null;
        }
        if (ready != null && !sysMode) {
            readyFiles.remove(idx);
            prefetching.remove(idx);
            beginWithPlayer(myGen, ready, idx, style, true);
            return;
        }
        if (ready != null) {
            try { ready.release(); } catch (Exception ignored) {}
        }
        File cached = readyFiles.remove(idx);
        prefetching.remove(idx);
        if (cached != null && cached.exists() && cached.length() >= 800) {
            MediaPlayer mp = newPlayer(cached);
            if (mp != null) {
                beginWithPlayer(myGen, mp, idx, style, false);
                return;
            }
        }
        fetchThenPlay(myGen, idx, style);
    }

    private void fetchThenPlay(final int myGen, final int idx, final Style style) {
        final String chunk = parts.get(idx);
        pool.execute(() -> {
            File f = synth(chunk, style, myGen);
            main.post(() -> {
                if (myGen != gen || destroyed || !active) return;
                if (f == null || !f.exists() || f.length() < 800) {
                    // 在线音色全断：剩下的内容整段交给系统女声，避免逐句卡死
                    speakRemainingLocal(myGen, idx);
                    return;
                }
                MediaPlayer mp = newPlayer(f);
                if (mp == null) {
                    speakRemainingLocal(myGen, idx);
                    return;
                }
                beginWithPlayer(myGen, mp, idx, style, false);
            });
        });
    }

    private void beginWithPlayer(final int myGen, MediaPlayer mp, final int idx, Style style,
                                 boolean alreadyPrepared) {
        player = mp;
        sysMode = false;
        partDuration = Math.max(600L, Math.round(partLen * 190f));
        partStartAt = SystemClock.uptimeMillis();
        mp.setOnPreparedListener(m -> {
            if (myGen != gen || destroyed) {
                release(m);
                return;
            }
            startPrepared(myGen, m, idx);
        });
        mp.setOnCompletionListener(m -> {
            if (myGen != gen || destroyed) return;
            player = null;
            release(m);
            if (idx + 1 >= parts.size()) {
                finishAll(myGen);
            } else {
                next(myGen, idx + 1);
            }
        });
        mp.setOnErrorListener((m, what, extra) -> {
            release(m);
            if (player == m) player = null;
            if (myGen == gen && !destroyed) {
                if (idx + 1 >= parts.size()) finishAll(myGen);
                else next(myGen, idx + 1);
            }
            return true;
        });
        if (alreadyPrepared) {
            startPrepared(myGen, mp, idx);
        } else {
            try {
                mp.prepareAsync();
            } catch (Exception e) {
                release(mp);
                player = null;
                if (myGen == gen) next(myGen, idx + 1);
            }
        }
    }

    /** 音频已经准备好：立刻出声，并同时预热下一句。 */
    private void startPrepared(final int myGen, MediaPlayer m, int idx) {
        if (myGen != gen || destroyed || !active) {
            release(m);
            return;
        }
        int d = 0;
        try { d = m.getDuration(); } catch (Exception ignored) {}
        if (d > 200) partDuration = d;
        partStartAt = SystemClock.uptimeMillis();
        try {
            m.start();
        } catch (Exception e) {
            // 启动失败就跳过这句，绝不把整段朗读挂死
            release(m);
            if (player == m) player = null;
            next(myGen, idx + 1);
            return;
        }
        scheduleTick(40);
        // 克隆合成比朗读慢：同时预热后面两句，尽量把句间空档压到最小
        for (int k = 1; k <= 2; k++) {
            int ni = idx + k;
            if (ni < parts.size()) prefetch(myGen, ni, styleOf(parts.get(ni)));
        }
    }

    /** 提前把后续句子的音频取回来缓存；紧邻下一句还会预先 prepare 好播放器，当前句一结束立刻出声。 */
    private void prefetch(final int myGen, final int idx, final Style style) {
        if (myGen != gen || destroyed || idx >= parts.size()) return;
        if (standby != null && standbyIdx == idx) return;
        if (prefetchGen != myGen) {
            prefetchGen = myGen;
            prefetching.clear();
            readyFiles.clear();
        }
        if (readyFiles.containsKey(idx) || prefetching.contains(idx)) return;
        prefetching.add(idx);
        final String chunk = parts.get(idx);
        pool.execute(() -> {
            File f = synth(chunk, style, myGen);
            main.post(() -> {
                if (myGen != gen) return;
                prefetching.remove(idx);
                if (destroyed || !active) return;
                if (f == null || !f.exists() || f.length() < 800) return;
                readyFiles.put(idx, f);
                if (standby != null || standbyIdx == idx) return;
                if (idx != partIdx + 1) return;
                MediaPlayer mp = newPlayer(f);
                if (mp == null) return;
                standby = mp;
                standbyIdx = idx;
                standbyFile = f;
                mp.setOnPreparedListener(m -> {
                    // 预热的播放器只需要准备好，等当前句结束后由 next() 直接 start
                    if (myGen != gen || destroyed) release(m);
                });
                try {
                    mp.prepareAsync();
                } catch (Exception e) {
                    release(mp);
                    if (standby == mp) standby = null;
                }
            });
        });
    }

    private void finishAll(int myGen) {
        if (destroyed || myGen != gen) return;
        reportProgress(totalChars);
        active = false;
        sysMode = false;
        notifyEnd(fullText, false);
        String q = queuedText;
        queuedText = null;
        if (q != null && !q.isEmpty()) speak(q);
    }

    // ==================== 本机女声兜底 ====================

    private void speakRemainingLocal(final int myGen, int fromIdx) {
        if (myGen != gen || destroyed) return;
        StringBuilder sb = new StringBuilder();
        for (int i = fromIdx; i < parts.size(); i++) {
            if (i > fromIdx) sb.append('，');
            sb.append(parts.get(i));
        }
        if (sb.length() == 0) {
            finishAll(myGen);
            return;
        }
        if (!sysReady || sys == null) {
            finishAll(myGen);
            return;
        }
        sysMode = true;
        voiceName = "本机女声";
        partBase = baseOf(fromIdx);
        partLen = sb.length();
        partDuration = Math.max(900L, Math.round(partLen * 200f));
        partStartAt = SystemClock.uptimeMillis();
        final String id = "xlai_" + myGen + "_" + SystemClock.uptimeMillis();
        try {
            sys.setSpeechRate(rateValue());
            sys.speak(sb.toString(), TextToSpeech.QUEUE_FLUSH, null, id);
        } catch (Exception e) {
            finishAll(myGen);
        }
    }

    private void finishSys(String id) {
        if (destroyed || !sysMode || !active) return;
        if (id == null || !id.startsWith("xlai_" + gen + "_")) return;
        sysMode = false;
        finishAll(gen);
    }

    private float rateValue() {
        int sp = AiSettings.voiceSpeed(app);
        return Math.max(0.7f, Math.min(1.35f, 1f + sp / 60f));
    }

    // ==================== 合成：克隆 → Edge → 百度 ====================

    private File synth(String chunk, Style style, int myGen) {
        if (myGen != gen || destroyed) return null;

        // 1) 公共音色克隆（无需密钥，按内置夏茉参考样本合成；失败自动回退）
        File hf = HfCloneTts.synthesize(app, chunk);
        if (hf != null && hf.exists() && hf.length() > 800) {
            voiceName = "夏茉原声克隆";
            return hf;
        }
        if (myGen != gen || destroyed) return null;

        // 2) 密钥克隆（有密钥才会走）
        if (VoiceCloneTts.hasKey(app)) {
            File f = VoiceCloneTts.synthesize(app, chunk, style.cloneStyle, AiSettings.voiceSpeed(app));
            if (f != null && f.exists() && f.length() > 800) {
                voiceName = "夏茉原声克隆";
                return f;
            }
        }
        if (myGen != gen || destroyed) return null;

        // 3) Edge 神经女声
        String voice = profileVoice();
        File edge = new File(cacheDir, "e_" + md5(chunk + "|" + voice + "|" + style.edgeRate + "|" + style.pitchHz + "|" + style.volumePct) + ".mp3");
        if (edge.exists() && edge.length() > 1200) {
            voiceName = profileVoiceLabel();
            return edge;
        }
        File tmp = new File(cacheDir, "t_" + System.nanoTime() + ".mp3");
        if (EdgeTts.synthesize(chunk, voice, null, style.edgeRate, style.pitchHz, style.volumePct, tmp)
                && tmp.exists() && tmp.length() > 1200) {
            voiceName = profileVoiceLabel();
            try {
                if (edge.exists()) edge.delete();
                if (tmp.renameTo(edge)) return edge;
            } catch (Exception ignored) {
            }
            return tmp;
        }
        try { tmp.delete(); } catch (Exception ignored) {}
        if (myGen != gen || destroyed) return null;

        // 3) 百度在线女声
        File bd = new File(cacheDir, "b_" + md5(chunk + "|" + style.spd) + ".mp3");
        if (bd.exists() && bd.length() > 1200) {
            voiceName = "在线女声";
            return bd;
        }
        File got = fetchBaidu(chunk, style.spd, bd);
        if (got != null) voiceName = "在线女声";
        return got;
    }

    private File fetchBaidu(String chunk, int spd, File cache) {
        HttpURLConnection c = null;
        try {
            String url = String.format(Locale.ROOT, BAIDU_ENDPOINT, spd, URLEncoder.encode(chunk, "UTF-8"));
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            File tmp = new File(cache.getAbsolutePath() + ".p");
            FileOutputStream fos = new FileOutputStream(tmp);
            byte[] buf = new byte[16 * 1024];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
                total += n;
                if (total > 6 * 1024 * 1024) break;
            }
            fos.flush();
            fos.close();
            in.close();
            if (total < 1200) {
                tmp.delete();
                return null;
            }
            if (cache.exists()) cache.delete();
            return tmp.renameTo(cache) ? cache : tmp;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ==================== 工具 ====================

    private MediaPlayer newPlayer(File f) {
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(f.getAbsolutePath());
            return mp;
        } catch (Exception e) {
            return null;
        }
    }

    private static void release(MediaPlayer mp) {
        if (mp == null) return;
        try {
            mp.setOnPreparedListener(null);
            mp.setOnCompletionListener(null);
            mp.setOnErrorListener(null);
            if (mp.isPlaying()) mp.stop();
        } catch (Exception ignored) {
        }
        try { mp.release(); } catch (Exception ignored) {}
    }

    private void hardStop() {
        main.removeCallbacks(tick);
        tickScheduled = false;
        MediaPlayer p = player;
        player = null;
        release(p);
        MediaPlayer s = standby;
        standby = null;
        standbyIdx = -1;
        standbyFile = null;
        release(s);
        readyFiles.clear();
        prefetching.clear();
        if (sysMode) {
            try { if (sys != null) sys.stop(); } catch (Exception ignored) {}
        }
        sysMode = false;
    }

    private void scheduleTick(long delay) {
        if (tickScheduled || destroyed) return;
        tickScheduled = true;
        main.postDelayed(tick, delay);
    }

    private void reportProgress(int spoken) {
        if (listener == null) return;
        int v = Math.max(0, Math.min(totalChars, spoken));
        try { listener.onSpeakProgress(fullText, v, totalChars); } catch (Exception ignored) {}
    }

    private void notifyStart() {
        if (listener == null) return;
        try { listener.onSpeakStart(fullText, voiceName()); } catch (Exception ignored) {}
    }

    private void notifyEnd(String text, boolean interrupted) {
        if (listener == null) return;
        try { listener.onSpeakEnd(text, interrupted); } catch (Exception ignored) {}
    }

    private int baseOf(int idx) {
        int n = 0;
        for (int i = 0; i < idx && i < parts.size(); i++) n += parts.get(i).length();
        return n;
    }

    private String profileVoice() {
        try {
            VoiceProfile p = VoiceProfile.get(app);
            if (p != null && p.enabled && p.voice != null && !p.voice.trim().isEmpty()) {
                return p.voice.trim();
            }
        } catch (Exception ignored) {
        }
        return EDGE_FALLBACK[0];
    }

    private String profileVoiceLabel() {
        try {
            VoiceProfile p = VoiceProfile.get(app);
            if (p != null && p.enabled && p.label != null && !p.label.isEmpty()) return p.label;
        } catch (Exception ignored) {
        }
        return "神经女声";
    }

    private static String md5(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    // ==================== 分句与情绪 ====================

    /** 按句号/问号/感叹号/分号/换行断句，过长的再按逗号切，保证每句都能立刻出声。 */
    static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String t = text.replace("\r", "\n").trim();
        if (t.isEmpty()) return out;
        int start = 0;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            boolean end = ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?'
                    || ch == '；' || ch == ';' || ch == '\n' || ch == '…';
            if (end) {
                addPart(out, t.substring(start, i + 1));
                start = i + 1;
            } else if (i - start >= 14 && (ch == '，' || ch == ',' || ch == '、')) {
                addPart(out, t.substring(start, i + 1));
                start = i + 1;
            } else if (i - start >= 26) {
                addPart(out, t.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < t.length()) addPart(out, t.substring(start));
        return out;
    }

    private static void addPart(List<String> out, String s) {
        String p = s == null ? "" : s.trim();
        if (!p.isEmpty()) out.add(p);
    }

    /** 去掉动作块和 markdown，只留能念的字。 */
    static String clean(String text) {
        if (text == null) return "";
        String t = text;
        t = t.replaceAll("\\[[A-Z_]+\\][\\s\\S]*?\\[/[A-Z_]+\\]", " ");
        t = t.replaceAll("\\[[A-Z_]+\\]", " ");
        t = t.replaceAll("[`*_#>~]", "");
        t = t.replaceAll("\\s+", " ");
        return t.trim();
    }

    private static final class Style {
        String cloneStyle;
        int edgeRate;
        int pitchHz;
        int volumePct;
        int spd;
    }

    private Style styleOf(String text) {
        String t = text == null ? "" : text;
        Style s = new Style();
        int speed = AiSettings.voiceSpeed(app);
        if (t.matches("(?s).*(难过|伤心|抱歉|对不起|心疼|别哭|晚安|累了|辛苦|抱抱|想你|舍不得).*")) {
            s.cloneStyle = "语气放软、放慢，带一点心疼和克制，音量轻一点，句尾轻轻落下。";
            s.edgeRate = -6;
            s.pitchHz = -4;
            s.volumePct = -6;
            s.spd = 3;
        } else if (t.indexOf('！') >= 0 || t.indexOf('!') >= 0
                || t.matches("(?s).*(哈哈|太棒|好耶|恭喜|厉害|真棒|太好了).*")) {
            s.cloneStyle = "情绪明显上扬，带笑，语速轻快，句尾有点蹦。";
            s.edgeRate = 9;
            s.pitchHz = 10;
            s.volumePct = 8;
            s.spd = 5;
        } else if (t.indexOf('？') >= 0 || t.indexOf('?') >= 0) {
            s.cloneStyle = "带着好奇和疑问，句尾轻轻上扬，像真的在等对方回答。";
            s.edgeRate = 4;
            s.pitchHz = 6;
            s.volumePct = 2;
            s.spd = 4;
        } else {
            s.cloneStyle = "像朋友聊天一样自然，松弛、有轻重变化。";
            s.edgeRate = 2;
            s.pitchHz = 0;
            s.volumePct = 0;
            s.spd = 4;
        }
        s.edgeRate = Math.max(-35, Math.min(45, s.edgeRate + speed));
        return s;
    }

    // ==================== 系统女声择优（兜底用） ====================

    public static String applyFemaleVoice(TextToSpeech tts) {
        if (tts == null) return "";
        try {
            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            java.util.Set<android.speech.tts.Voice> voices = tts.getVoices();
            if (voices == null) return "";
            for (android.speech.tts.Voice v : voices) {
                if (v == null || v.getLocale() == null) continue;
                String n = v.getName() == null ? "" : v.getName().toLowerCase(Locale.ROOT);
                if (n.contains("female") || n.contains("xiaoxiao") || n.contains("ting-ting")
                        || n.contains("yu-shu") || n.contains("female")) {
                    if (tts.setVoice(v) == TextToSpeech.SUCCESS) return v.getName();
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}
