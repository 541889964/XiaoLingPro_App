package com.xiaoling.pro;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 小灵内置离线语音识别：Vosk 中文小模型随 APK 打包，直接用 AudioRecord 采集 16k PCM，
 * 不依赖系统 SpeechRecognizer、不需要联网、不需要去系统设置里开任何开关。
 */
public final class LocalAsr {
    private static final String TAG = "XlLocalAsr";
    private static final String ASSET_MODEL = "model-cn";
    private static final String MODEL_DIR_NAME = "vosk-cn-0.22";
    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK_BYTES = 3200; // 100ms 16bit mono
    private static final long MAX_WAIT_MS = 9000;
    private static final long AUTO_SILENCE_MS = 2300;

    public interface Listener {
        void onLoading(boolean loading);
        void onReady();
        void onPartial(String text);
        void onFinal(String text);
        void onError(String message);
        void onLevel(float level);
    }

    private static volatile LocalAsr instance;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService initExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xl-asr-init");
        t.setDaemon(true);
        return t;
    });
    private final Object lock = new Object();

    private volatile Model model;
    private volatile boolean ready = false;
    private volatile boolean loading = false;
    private volatile String loadError = null;
    private Thread worker;
    private Listener pendingListener;
    private volatile int gen = 0;
    private volatile boolean stopRequested = false;
    private volatile boolean cancelled = false;
    private volatile String lastPartial = "";
    private volatile boolean autoSilence = true;

    private LocalAsr(Context context) {
        app = context.getApplicationContext();
    }

    public static LocalAsr get(Context context) {
        if (instance == null) {
            synchronized (LocalAsr.class) {
                if (instance == null) instance = new LocalAsr(context);
            }
        }
        return instance;
    }

    public boolean isReady() {
        return ready && model != null;
    }

    public boolean isLoading() {
        return loading;
    }

    public String loadError() {
        return loadError;
    }

    public boolean isListening() {
        synchronized (lock) {
            return pendingListener != null || (worker != null && worker.isAlive() && !stopRequested);
        }
    }

    public String lastPartial() {
        return lastPartial == null ? "" : lastPartial;
    }

    /** 提前解压模型并加载到内存，第一次点桌宠就不用等。 */
    public void prepare() {
        if (ready || loading) return;
        synchronized (lock) {
            if (ready || loading) return;
            loading = true;
        }
        initExec.execute(() -> {
            try {
                File dir = ensureModelDir();
                Model m = new Model(dir.getAbsolutePath());
                model = m;
                ready = true;
                loadError = null;
            } catch (Throwable t) {
                Log.w(TAG, "load model failed", t);
                loadError = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                // 模型目录损坏时清掉，下次启动重新解压
                try {
                    File dir = modelDir();
                    deleteRecursive(new File(dir, ".ready"));
                } catch (Throwable ignored) {
                }
            } finally {
                loading = false;
            }
            main.post(() -> {
                Listener l;
                boolean auto;
                boolean ok = ready;
                synchronized (lock) {
                    l = pendingListener;
                    auto = autoSilence;
                    if (l != null) {
                        pendingListener = null;
                        if (!ok) gen++;
                    }
                }
                if (l == null) return;
                if (ok) {
                    begin(l, auto);
                } else {
                    l.onLoading(false);
                    l.onError("内置语音包加载失败，重启小灵再试试");
                }
            });
        });
    }

    /**
     * 开始收音。autoSilence=true 时，说完停顿约 2.3 秒会自动发送；按住说话模式传 false。
     */
    public void start(Listener listener, boolean autoSilence) {
        if (listener == null) return;
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            listener.onError("还没有麦克风权限，回小灵允许一次就能语音");
            return;
        }
        boolean needInit = false;
        synchronized (lock) {
            if (worker != null && worker.isAlive()) {
                gen++;
                stopRequested = true;
                cancelled = true;
            }
            this.autoSilence = autoSilence;
            gen++;
            stopRequested = false;
            cancelled = false;
            lastPartial = "";
            if (ready && model != null) {
                pendingListener = null;
            } else {
                pendingListener = listener;
                needInit = true;
            }
        }
        if (ready && model != null) {
            begin(listener, autoSilence);
        } else {
            listener.onLoading(true);
            if (needInit) prepare();
        }
    }

    /** 结束录音并出最终识别结果（会回调 onFinal / onError）。 */
    public void stop() {
        Listener pend = null;
        synchronized (lock) {
            if (pendingListener != null) {
                // 还在加载模型 / 还没开始录音：结束等待并让界面复位，避免卡在「正在识别」
                pend = pendingListener;
                pendingListener = null;
                gen++;
                stopRequested = true;
            } else {
                stopRequested = true;
            }
        }
        if (pend != null) {
            pend.onLoading(false);
            pend.onError("内置语音还在准备，稍等一下再点一次");
        }
    }

    /** 取消本次录音，不发送任何内容。 */
    public void cancel() {
        Listener pend = null;
        synchronized (lock) {
            gen++;
            cancelled = true;
            stopRequested = true;
            if (pendingListener != null) {
                pend = pendingListener;
                pendingListener = null;
            }
        }
        if (pend != null) pend.onLoading(false);
    }

    private void begin(Listener listener, boolean autoSilence) {
        final int myGen;
        synchronized (lock) {
            if (worker != null && worker.isAlive()) {
                // 上一个会话还在收尾：稍等它释放麦克风再开始，避免这次点桌宠被吞掉
                final int waitGen = gen;
                main.postDelayed(() -> {
                    synchronized (lock) {
                        if (waitGen != gen || cancelled || stopRequested) return;
                    }
                    begin(listener, autoSilence);
                }, 90);
                return;
            }
            myGen = gen;
            lastPartial = "";
        }
        listener.onLoading(false);
        listener.onReady();
        Thread t = new Thread(() -> recognitionLoop(listener, autoSilence, myGen), "xl-asr-rec");
        t.setDaemon(true);
        synchronized (lock) {
            worker = t;
        }
        t.start();
    }

    private void recognitionLoop(Listener listener, boolean autoSilenceMode, int myGen) {
        AudioRecord recorder = null;
        Recognizer recognizer = null;
        StringBuilder committed = new StringBuilder();
        String lastCombined = "";
        boolean deliveredError = false;
        try {
            recorder = createRecorder();
            if (recorder == null || recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IOException("麦克风初始化失败");
            }
            Model m = model;
            if (m == null) throw new IOException("模型未就绪");
            recognizer = new Recognizer(m, (float) SAMPLE_RATE);
            recorder.startRecording();
            byte[] pcm = new byte[CHUNK_BYTES];
            long startAt = System.currentTimeMillis();
            long lastVoiceAt = startAt;
            long lastLevelAt = 0;
            long lastPartialPostAt = 0;
            boolean hasText = false;
            boolean anyVoiceBlip = false;
            while (true) {
                if (myGen != gen || cancelled) break;
                if (stopRequested) break;
                int n = recorder.read(pcm, 0, pcm.length);
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE) {
                        throw new IOException("麦克风读取失败");
                    }
                    continue;
                }
                long now = System.currentTimeMillis();
                int samples = n / 2;
                double sum = 0;
                for (int i = 0; i + 1 < n; i += 2) {
                    int v = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
                    sum += (double) v * v;
                }
                double rms = samples > 0 ? Math.sqrt(sum / samples) : 0;
                boolean voice = rms > 520;
                if (voice) {
                    anyVoiceBlip = true;
                    lastVoiceAt = now;
                }
                if (now - lastLevelAt >= 70) {
                    lastLevelAt = now;
                    float lvl = (float) Math.max(0, Math.min(1, rms / 6500.0));
                    if (myGen == gen && !cancelled) {
                        main.post(() -> {
                            if (myGen == gen && !cancelled) listener.onLevel(lvl);
                        });
                    }
                }
                boolean endOfUtterance = recognizer.acceptWaveForm(pcm, n);
                if (endOfUtterance) {
                    String part = normalizeText(extractText(recognizer.getResult(), "text"));
                    if (!part.isEmpty()) {
                        if (committed.length() > 0) committed.append(' ');
                        committed.append(part);
                        hasText = true;
                        lastCombined = committed.toString();
                        postPartial(listener, myGen, lastCombined);
                    }
                } else {
                    String partial = normalizeText(extractText(recognizer.getPartialResult(), "partial"));
                    if (!partial.isEmpty()) {
                        hasText = true;
                        String combined = committed.length() > 0 ? committed + " " + partial : partial;
                        lastCombined = combined;
                        if (now - lastPartialPostAt >= 120) {
                            lastPartialPostAt = now;
                            postPartial(listener, myGen, combined);
                        }
                    }
                }
                if (!hasText && anyVoiceBlip && now - startAt > MAX_WAIT_MS) {
                    deliveredError = true;
                    int fgen = myGen;
                    main.post(() -> {
                        if (fgen == gen && !cancelled) {
                            listener.onLoading(false);
                            listener.onError("没听清，再说一次");
                        }
                    });
                    break;
                }
                if (!hasText && now - startAt > MAX_WAIT_MS + 2000) {
                    deliveredError = true;
                    int fgen = myGen;
                    main.post(() -> {
                        if (fgen == gen && !cancelled) {
                            listener.onLoading(false);
                            listener.onError("没听到声音，检查一下麦克风");
                        }
                    });
                    break;
                }
                if (autoSilenceMode && hasText && now - lastVoiceAt >= AUTO_SILENCE_MS) {
                    break;
                }
            }
            if (myGen != gen || cancelled) return;
            if (!deliveredError) {
                try {
                    String tail = normalizeText(extractText(recognizer.getFinalResult(), "text"));
                    if (!tail.isEmpty()) {
                        if (committed.length() > 0) committed.append(' ');
                        committed.append(tail);
                    }
                } catch (Throwable ignored) {
                }
                String finalText = normalizeText(committed.length() > 0 ? committed.toString() : lastCombined);
                final int fgen = myGen;
                if (!finalText.isEmpty()) {
                    main.post(() -> {
                        if (fgen == gen && !cancelled) {
                            listener.onLoading(false);
                            listener.onFinal(finalText);
                        }
                    });
                } else {
                    main.post(() -> {
                        if (fgen == gen && !cancelled) {
                            listener.onLoading(false);
                            listener.onError("没听清，再说一次");
                        }
                    });
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "recognition failed", t);
            if (myGen == gen && !cancelled && !deliveredError) {
                String msg = "语音识别出了点问题：" + (t.getMessage() == null ? "未知错误" : t.getMessage());
                main.post(() -> {
                    if (myGen == gen && !cancelled) {
                        listener.onLoading(false);
                        listener.onError(msg);
                    }
                });
            }
        } finally {
            if (recognizer != null) {
                try {
                    recognizer.close();
                } catch (Throwable ignored) {
                }
            }
            if (recorder != null) {
                try {
                    if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop();
                    }
                } catch (Throwable ignored) {
                }
                try {
                    recorder.release();
                } catch (Throwable ignored) {
                }
            }
            synchronized (lock) {
                if (worker == Thread.currentThread()) worker = null;
            }
        }
    }

    private void postPartial(Listener listener, int myGen, String text) {
        if (text == null || text.isEmpty()) return;
        lastPartial = text;
        main.post(() -> {
            if (myGen == gen && !cancelled) listener.onPartial(text);
        });
    }

    private AudioRecord createRecorder() {
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(min > 0 ? min * 2 : 0, CHUNK_BYTES * 4);
        int[] sources = new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        for (int src : sources) {
            try {
                AudioRecord rec = new AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufSize);
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) return rec;
                try {
                    rec.release();
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String extractText(String json, String key) {
        if (json == null) return "";
        try {
            return new JSONObject(json).optString(key, "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    // ==================== 模型文件 ====================

    private File modelDir() {
        return new File(app.getFilesDir(), MODEL_DIR_NAME);
    }

    private File ensureModelDir() throws IOException {
        File dir = modelDir();
        if (new File(dir, ".ready").exists() && new File(dir, "am/final.mdl").exists()) {
            return dir;
        }
        File tmp = new File(app.getFilesDir(), MODEL_DIR_NAME + ".tmp");
        deleteRecursive(tmp);
        if (!tmp.mkdirs()) throw new IOException("无法创建模型目录");
        copyAssetDir(ASSET_MODEL, tmp);
        if (!new File(tmp, "am/final.mdl").exists()) throw new IOException("内置语音包不完整");
        deleteRecursive(dir);
        if (!tmp.renameTo(dir)) {
            copyDir(tmp, dir);
            deleteRecursive(tmp);
        }
        File mark = new File(dir, ".ready");
        //noinspection ResultOfMethodCallIgnored
        mark.createNewFile();
        return dir;
    }

    private void copyAssetDir(String assetPath, File outDir) throws IOException {
        AssetManager am = app.getAssets();
        String[] list = am.list(assetPath);
        if (list == null || list.length == 0) {
            // 也可能是文件
            copyAssetFile(am, assetPath, new File(outDir, new File(assetPath).getName()));
            return;
        }
        if (!outDir.exists() && !outDir.mkdirs()) throw new IOException("无法创建目录 " + outDir);
        for (String name : list) {
            String child = assetPath + "/" + name;
            String[] sub = am.list(child);
            if (sub != null && sub.length > 0) {
                copyAssetDir(child, new File(outDir, name));
            } else {
                copyAssetFile(am, child, new File(outDir, name));
            }
        }
    }

    private void copyAssetFile(AssetManager am, String assetPath, File dest) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (InputStream in = am.open(assetPath); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        }
    }

    private void copyDir(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) throw new IOException("mkdirs failed");
            File[] fs = src.listFiles();
            if (fs != null) {
                for (File f : fs) copyDir(f, new File(dst, f.getName()));
            }
        } else {
            try (InputStream in = new java.io.FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File c : fs) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // ==================== 文字后处理 ====================

    /**
     * Vosk 输出汉字之间带空格，这里把中文空格并起来，英文/数字相邻的空格保留；
     * 同时纠正桌宠名字与常见应用名同音误识别，并根据疑问词补问号。
     */
    public static String normalizeText(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) return "";
        // 先处理常见的同音误识别（只在整词/明确场景下替换）
        s = s.replace("小林", "小灵").replace("小玲", "小灵").replace("小铃", "小灵")
                .replace("小琳", "小灵").replace("小菱", "小灵")
                .replace("斗音", "抖音").replace("抖因", "抖音").replace("豆音", "抖音")
                .replace("汽水因乐", "汽水音乐").replace("汽水音月", "汽水音乐")
                .replace("酷够", "酷狗").replace("苦狗", "酷狗")
                .replace("网易云因乐", "网易云音乐").replace("网艺云音乐", "网易云音乐")
                .replace("福利亚", "Folia").replace("佛利亚", "Folia").replace("弗里亚", "Folia");
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ') {
                char prev = i > 0 ? s.charAt(i - 1) : 0;
                char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
                if (isCjk(prev) && isCjk(next)) continue; // 汉字间空格去掉
                if (prev == 0 || next == 0) continue;
                out.append(' ');
            } else {
                out.append(c);
            }
        }
        String r = out.toString().trim();
        // Vosk 中文模型偶尔给出单个字之间的英文空格残留（非中英文边界），再压一次
        r = r.replaceAll("(?<=[\\u4e00-\\u9fff]) (?=[\\u4e00-\\u9fff])", "");
        r = r.replace("小林", "小灵").replace("小玲", "小灵").replace("小铃", "小灵")
                .replace("小琳", "小灵").replace("斗音", "抖音").replace("豆音", "抖音")
                .replace("福利亚", "Folia").replace("佛利亚", "Folia");
        if (r.length() > 0) {
            char last = r.charAt(r.length() - 1);
            boolean punct = "。！？!?，,.…~～".indexOf(last) >= 0;
            if (!punct) {
                if (r.matches(".*(吗|呢|什么|怎么|为什么|哪里|哪个|哪儿|谁|多少|几点|几天|几个|能不能|可不可以|是不是|有没有|要不要|好不好|行不行|对吗|好吗).*$")) {
                    r = r + "？";
                } else if (r.startsWith("请") || r.contains("帮我") || r.startsWith("我想")) {
                    // 指令类不强加句号，保持自然
                }
            }
        }
        return r;
    }

    private static boolean isCjk(char c) {
        return (c >= 0x4e00 && c <= 0x9fff) || (c >= 0x3400 && c <= 0x4dbf);
    }
}