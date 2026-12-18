package com.xiaoling.pro;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * 小灵内置语音识别（搜狗 SRSS 流式引擎，酷狗输入法同源语音能力）。
 *
 * 和系统 SpeechRecognizer / 离线小模型不同：
 * · 不需要用户去系统设置开启语音服务，也不依赖系统语音包；
 * · App 启动即就绪，麦克风 PCM 直接流式上传，边说边出字幕，最后带标点定稿；
 * · 配置首帧用 RSA-OAEP(SHA-256/MGF1-SHA-256) + AES-256-CBC 数字信封加密；
 * · 对外接口与原 Vosk 版保持一致，桌宠和 AI 页不需要改动调用方式。
 */
public final class LocalAsr {
    private static final String TAG = "XlSogouAsr";
    private static final String WS_URL =
            "wss://srss.speech.sogou.com/srss/v1/speech/streaming_recognize";
    /** 搜狗输入法 SRSS SDK 内置的服务端公钥（Constants.ENCRYPT_KEY）。 */
    private static final String RSA_PUB_B64 =
            "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEA042we0tp1Qf9oJ5HPTtD"
            + "bevvl883q/e3FXXwnQbE7b4p6OqtVjQxprCusNKCiPPctzWUzOmLCnozWp/7j3sR"
            + "OdTDPK7ZtElf6fLL+l2bbdHijfSr0Z98yLwQOumOOPWtcxT34Ssrq5G3Sqaw8/RC"
            + "9ZluoONqouzEl2ausPo21W+yctmIzQ8otMKOkTunNSg+f5bM7phhsYoNy4nkCiIS"
            + "uXjlVpEnvb9V0t4ih2sAAvqCmGim4PQODJqDDz68Iz0a32kMUIR1ydMqjoHokRdO"
            + "k/VXgjE7OmJsVVe7Fn4ezdg7hYfnKVCPJxvzh0cgdbCMUUSXOP8foKnJEEoGIQcV"
            + "+lYgKqNUSJJRrfzG33i58aRwJ29UOVHuhGJ/SqFXqNmTvYQR5/Y8kvMCoTdxQG6c"
            + "5bWy9jTesrc/OliezEMS9GlepeiNdlHh3couDyn2zyYwE6aBpqp7k3uVQr/7PiAJ"
            + "6ZDBQkzVX2PGyqFeAoPFE4xg6LLTYH4EydbpZXIDg4zzAgMBAAE=";

    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_BYTES = 640; // 20ms，16k / 16bit / mono
    /** 说完停顿多久算说完：放宽到 6.5 秒，避免「查看屏幕」这种短句被提前掐断 */
    private static final long AUTO_SILENCE_MS = 6500;
    /** 完全没听到人声的兜底时长 */
    private static final long MAX_SILENCE_MS = 20000;
    /** 单次最长录音：不设硬性输入时间限制，只在 5 分钟后强制收尾防跑飞 */
    private static final long MAX_TALK_MS = 300000;
    private static final long FINAL_WAIT_MS = 12000;

    public interface Listener {
        void onLoading(boolean loading);
        void onReady();
        void onPartial(String text);
        void onFinal(String text);
        void onError(String message);
        void onLevel(float level);
    }

    private static volatile LocalAsr instance;
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private volatile boolean prepared = false;
    private volatile String lastPartial = "";
    private volatile int generation = 0;
    private volatile Session current = null;

    private LocalAsr(Context c) {
        app = c.getApplicationContext();
    }

    public static LocalAsr get(Context context) {
        if (instance == null) {
            synchronized (LocalAsr.class) {
                if (instance == null) instance = new LocalAsr(context);
            }
        }
        return instance;
    }

    /** 内置服务随 App 启动就绪，不需要下载模型或去系统设置开开关。 */
    public void prepare() {
        prepared = true;
    }

    public boolean isReady() {
        return true;
    }

    public boolean isLoading() {
        Session s = current;
        return s != null && !s.ready;
    }

    public String loadError() {
        return null;
    }

    public boolean isListening() {
        Session s = current;
        return s != null && s.active;
    }

    public String lastPartial() {
        return lastPartial == null ? "" : lastPartial;
    }

    /**
     * 开始听写。
     * @param listener 主线程回调
     * @param autoSilence true=停顿约 2.2 秒自动出结果；false=按住说话，松开时调 stop()
     */
    public void start(final Listener listener, final boolean autoSilence) {
        if (listener == null) return;
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            main.post(() -> listener.onError("还没有麦克风权限，回小灵允许一次就能语音"));
            return;
        }
        final int gen;
        synchronized (lock) {
            Session old = current;
            if (old != null) {
                old.cancelInternal();
            }
            gen = ++generation;
            lastPartial = "";
            Session s = new Session(gen, listener, autoSilence);
            current = s;
            s.start();
        }
        main.post(() -> {
            if (!isCurrent(gen)) return;
            listener.onLoading(true);
        });
    }

    /** 结束录音并等待最终识别结果（会回调 onFinal / onError）。 */
    public void stop() {
        Session s = current;
        if (s != null) s.requestStop();
    }

    /** 放弃这次识别，不再回调。 */
    public void cancel() {
        synchronized (lock) {
            generation++;
            Session s = current;
            current = null;
            if (s != null) s.cancelInternal();
            lastPartial = "";
        }
    }

    private boolean isCurrent(int gen) {
        Session s = current;
        return s != null && s.gen == gen && !s.canceled && !s.completed;
    }

    // ==================== 单次识别会话 ====================

    private static final Object END = new Object();

    private final class Session {
        final int gen;
        final Listener listener;
        final boolean autoSilence;
        final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        volatile boolean canceled = false;
        volatile boolean completed = false;
        volatile boolean active = true;
        volatile boolean ready = false;
        volatile boolean stopRequested = false;
        volatile AudioRecord recorder;
        volatile WebSocket ws;
        volatile String partial = "";
        volatile boolean sentAnyAudio = false;
        Thread recThread;
        Thread netThread;
        Runnable finalTimeout;

        Session(int gen, Listener listener, boolean autoSilence) {
            this.gen = gen;
            this.listener = listener;
            this.autoSilence = autoSilence;
        }

        boolean live() {
            return !canceled && !completed && current == this;
        }

        void start() {
            recThread = new Thread(this::recordLoop, "xl-asr-rec");
            netThread = new Thread(this::netLoop, "xl-asr-net");
            recThread.start();
            netThread.start();
        }

        void requestStop() {
            if (!stopRequested) stopRequested = true;
        }

        void cancelInternal() {
            canceled = true;
            active = false;
            stopRequested = true;
            cleanup();
        }

        void cleanup() {
            Runnable ft = finalTimeout;
            finalTimeout = null;
            if (ft != null) main.removeCallbacks(ft);
            AudioRecord r = recorder;
            recorder = null;
            if (r != null) {
                try { r.stop(); } catch (Exception ignored) {}
                try { r.release(); } catch (Exception ignored) {}
            }
            WebSocket w = ws;
            ws = null;
            if (w != null) {
                try { w.close(1000, "bye"); } catch (Exception ignored) {}
                try { w.cancel(); } catch (Exception ignored) {}
            }
            queue.clear();
            queue.offer(END);
        }

        void post(Runnable r) {
            main.post(() -> {
                if (canceled || completed || current != this) return;
                r.run();
            });
        }

        void emitPartial(String text) {
            String t = normalizeText(text);
            if (t.isEmpty()) return;
            partial = t;
            if (gen == generation) lastPartial = t;
            post(() -> listener.onPartial(t));
        }

        void finishOnce(final String text, final String error) {
            synchronized (this) {
                if (completed || canceled) return;
                completed = true;
                active = false;
                if (gen == generation && text != null && !text.trim().isEmpty()) {
                    lastPartial = text.trim();
                }
            }
            cleanup();
            final String out = text == null ? "" : text.trim();
            main.post(() -> {
                if (gen != generation) return;
                if (current == this) current = null;
                if (listener == null) return;
                listener.onLoading(false);
                if (error != null) {
                    listener.onError(error);
                } else {
                    listener.onFinal(out);
                }
            });
        }

        // ---------- 录音线程 ----------
        void recordLoop() {
            AudioRecord rec = null;
            String localError = null;
            try {
                int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                int bufSize = Math.max(min > 0 ? min * 2 : 6400, FRAME_BYTES * 8);
                rec = createRecorder(bufSize);
                if (rec == null || rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    localError = "麦克风初始化失败，检查权限后再试";
                    return;
                }
                recorder = rec;
                try {
                    rec.startRecording();
                } catch (Exception e) {
                    localError = "麦克风被占用，稍后再试";
                    return;
                }
                if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    localError = "麦克风启动失败，检查是否被其他应用占用";
                    return;
                }
                byte[] chunk = new byte[FRAME_BYTES];
                int filled = 0;
                long started = SystemClock.elapsedRealtime();
                long lastVoice = 0L;
                boolean heardVoice = false;
                int frameNo = 0;
                while (!canceled && !completed && !stopRequested) {
                    int n = rec.read(chunk, filled, FRAME_BYTES - filled);
                    if (n < 0) {
                        if (!canceled && !stopRequested) localError = "麦克风读取失败，检查是否被其他应用占用";
                        break;
                    }
                    if (n == 0) continue;
                    filled += n;
                    if (filled < FRAME_BYTES) continue;
                    byte[] frame = Arrays.copyOf(chunk, FRAME_BYTES);
                    filled = 0;
                    long now = SystemClock.elapsedRealtime();
                    float rms = rmsOf(frame);
                    final float level = Math.max(0f, Math.min(1f, rms * 7f));
                    if ((frameNo++ & 1) == 0) {
                        post(() -> listener.onLevel(level));
                    }
                    if (rms > 0.017f) {
                        heardVoice = true;
                        lastVoice = now;
                    }
                    queue.offer(frame);
                    if (autoSilence) {
                        // 只说了几个字就停顿，说明还没说完：继续等，不抢跑
                        if (heardVoice && now - lastVoice >= AUTO_SILENCE_MS) {
                            String said = lastPartial == null ? "" : lastPartial.trim();
                            if (said.length() >= 6 || now - lastVoice >= AUTO_SILENCE_MS * 2) {
                                requestStop();
                                break;
                            }
                        }
                        if (!heardVoice && now - started >= MAX_SILENCE_MS) {
                            localError = "没听到声音，检查一下麦克风";
                            break;
                        }
                    }
                    if (now - started >= MAX_TALK_MS) {
                        requestStop();
                        break;
                    }
                }
            } catch (SecurityException se) {
                localError = "没有麦克风权限，回小灵允许一次就能语音";
            } catch (Throwable t) {
                if (!canceled && !stopRequested) {
                    localError = "麦克风启动失败，稍后再试";
                    Log.w(TAG, "record loop error", t);
                }
            } finally {
                AudioRecord r = rec;
                recorder = null;
                if (r != null) {
                    try { r.stop(); } catch (Exception ignored) {}
                    try { r.release(); } catch (Exception ignored) {}
                }
                queue.offer(END);
            }
            if (localError != null && !canceled && !completed) {
                finishOnce(null, localError);
            }
        }

        private AudioRecord createRecorder(int bufSize) {
            int[] sources = new int[]{
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.MIC
            };
            for (int src : sources) {
                AudioRecord r = null;
                try {
                    r = new AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, bufSize);
                    if (r.getState() == AudioRecord.STATE_INITIALIZED) return r;
                } catch (Throwable ignored) {
                }
                if (r != null) {
                    try { r.release(); } catch (Exception ignored) {}
                }
            }
            return null;
        }

        // ---------- 网络线程 ----------
        void netLoop() {
            boolean opened = false;
            String lastFail = null;
            for (int attempt = 0; attempt < 2 && !canceled && !completed; attempt++) {
                final CountDownLatch openLatch = new CountDownLatch(1);
                final String[] bodyHolder = new String[1];
                final Request req;
                try {
                    String[] sealed = buildRequest();
                    bodyHolder[0] = sealed[0];
                    req = new Request.Builder().url(WS_URL)
                            .addHeader("X-Srss-Cipher-Key-Type", "1")
                            .addHeader("X-Srss-Cipher-Key-Sec", sealed[1])
                            .addHeader("X-Srss-Cipher-Key-Vec", sealed[2])
                            .build();
                } catch (Throwable t) {
                    Log.w(TAG, "seal config failed", t);
                    lastFail = "语音服务初始化失败，稍后再试";
                    break;
                }
                WebSocketListener l = new WebSocketListener() {
                    @Override
                    public void onOpen(WebSocket webSocket, Response response) {
                        openLatch.countDown();
                        if (!live()) return;
                        ready = true;
                        post(() -> {
                            listener.onLoading(false);
                            listener.onReady();
                        });
                    }

                    @Override
                    public void onMessage(WebSocket webSocket, String text) {
                        onServerText(text);
                    }

                    @Override
                    public void onMessage(WebSocket webSocket, ByteString bytes) {
                        try {
                            onServerText(bytes.utf8());
                        } catch (Exception ignored) {
                        }
                    }

                    @Override
                    public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                        openLatch.countDown();
                        Log.w(TAG, "ws failure: " + (t == null ? "null" : t.getMessage()));
                        if (!live()) return;
                        if (!ready) return; // 建连阶段失败交给 netLoop 重试
                        if (stopRequested && partial != null && !partial.trim().isEmpty()) {
                            finishOnce(partial, null);
                        } else {
                            finishOnce(null, "语音服务连接失败，检查网络后再试");
                        }
                    }

                    @Override
                    public void onClosing(WebSocket webSocket, int code, String reason) {
                        try { webSocket.close(1000, null); } catch (Exception ignored) {}
                    }

                    @Override
                    public void onClosed(WebSocket webSocket, int code, String reason) {
                        if (!live()) return;
                        if (stopRequested && partial != null && !partial.trim().isEmpty()) {
                            finishOnce(partial, null);
                        } else if (ready) {
                            finishOnce(null, "没听清，再说一次");
                        }
                    }
                };
                WebSocket local = HTTP.newWebSocket(req, l);
                ws = local;
                boolean gotOpen = false;
                try {
                    gotOpen = openLatch.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                if (!gotOpen || !local.send(bodyHolder[0])) {
                    try { local.cancel(); } catch (Exception ignored) {}
                    ws = null;
                    lastFail = "语音服务连接失败，检查网络后再试";
                    // 第一次失败稍等再重试一次；音频仍在队列里不会丢
                    try { Thread.sleep(260); } catch (InterruptedException ignored) {}
                    continue;
                }
                opened = true;
                try {
                    streamAudio(local);
                } catch (Throwable t) {
                    if (!canceled && !completed) {
                        Log.w(TAG, "stream error", t);
                        if (stopRequested && partial != null && !partial.trim().isEmpty()) {
                            finishOnce(partial, null);
                        } else {
                            finishOnce(null, "语音服务异常，稍后再试");
                        }
                    }
                }
                break;
            }
            if (!opened && !canceled && !completed) {
                finishOnce(null, lastFail == null ? "语音服务连接失败，检查网络后再试" : lastFail);
            }
        }

        void streamAudio(WebSocket local) throws Exception {
            int sentFrames = 0;
            while (!canceled && !completed) {
                Object o = queue.poll(120, TimeUnit.MILLISECONDS);
                if (o == END) break;
                if (o instanceof byte[]) {
                    if (!local.send(ByteString.of((byte[]) o))) {
                        if (!canceled && !completed) finishOnce(null, "语音服务连接中断，请再试一次");
                        return;
                    }
                    sentFrames++;
                    sentAnyAudio = true;
                    continue;
                }
                if (stopRequested && recThread != null && !recThread.isAlive()) break;
            }
            if (canceled || completed) return;
            // 采集结束：发 "{}" 告诉服务端音频结束，等待 is_final 定稿
            try { local.send("{}"); } catch (Exception ignored) {}
            if (sentFrames == 0 && !sentAnyAudio) {
                finishOnce(null, "没听到声音，检查一下麦克风");
                return;
            }
            finalTimeout = () -> {
                if (canceled || completed || current != this) return;
                if (partial != null && !partial.trim().isEmpty()) finishOnce(partial, null);
                else finishOnce(null, "没听清，再说一次");
            };
            main.postDelayed(finalTimeout, FINAL_WAIT_MS);
        }

        void onServerText(String raw) {
            if (raw == null || raw.trim().isEmpty() || canceled || completed) return;
            try {
                JSONObject obj = new JSONObject(raw);
                JSONObject err = obj.optJSONObject("error");
                if (err != null) {
                    int code = err.optInt("code", -1);
                    String msg = err.optString("message", "");
                    Log.w(TAG, "server error " + code + " " + msg);
                    String friendly = "语音服务开小差了，稍后再试";
                    if (code == 3 || msg.contains("key")) friendly = "语音服务连接失败，请稍后再试";
                    finishOnce(null, friendly);
                    return;
                }
                JSONArray results = obj.optJSONArray("results");
                if (results == null) return;
                StringBuilder sb = new StringBuilder();
                boolean finalResult = false;
                for (int i = 0; i < results.length(); i++) {
                    JSONObject r = results.optJSONObject(i);
                    if (r == null) continue;
                    JSONArray alts = r.optJSONArray("alternatives");
                    if (alts != null && alts.length() > 0) {
                        JSONObject a = alts.optJSONObject(0);
                        if (a != null) {
                            String t = a.optString("transcript", "");
                            if (!t.isEmpty()) sb.append(t);
                        }
                    }
                    if (r.optBoolean("is_final", false)) finalResult = true;
                }
                String text = sb.toString().trim();
                if (!text.isEmpty() && !finalResult) {
                    emitPartial(text);
                }
                if (finalResult) {
                    String out = text.isEmpty() ? partial : text;
                    String norm = normalizeText(out);
                    finishOnce(norm.isEmpty() ? out : norm, null);
                }
            } catch (Throwable t) {
                Log.w(TAG, "parse response failed: " + raw.substring(0, Math.min(80, raw.length())));
            }
        }
    }

    // ==================== 数字信封：RSA-OAEP + AES-CBC ====================

    /** 返回 [加密首帧Base64, 加密密钥Base64, IV Base64]。 */
    private static String[] buildRequest() throws Exception {
        String plain = buildConfigJson();
        KeyGenerator kg = KeyGenerator.getInstance("AES");
        kg.init(256);
        SecretKey key = kg.generateKey();
        byte[] iv = new byte[16];
        new SecureRandom().nextBytes(iv);
        Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aes.init(Cipher.ENCRYPT_MODE, key, new IvParameterSpec(iv));
        byte[] ct = aes.doFinal(plain.getBytes("UTF-8"));

        byte[] wrapped = rsaOaepSha256(key.getEncoded());
        return new String[]{
                Base64.encodeToString(ct, Base64.NO_WRAP),
                Base64.encodeToString(wrapped, Base64.NO_WRAP),
                Base64.encodeToString(iv, Base64.NO_WRAP)
        };
    }

    /**
     * 标准 RSAES-OAEP（SHA-256 + MGF1-SHA-256）。
     * 自己按 RFC 8017 做 OAEP 填充再走 RSA/ECB/NoPadding，避免不同 Android 厂商
     * 对 OAEPWithSHA-256AndMGF1Padding 的默认 MGF 哈希实现成 SHA-1 导致服务端 invalid key。
     */
    private static byte[] rsaOaepSha256(byte[] msg) throws Exception {
        PublicKey pub = KeyFactory.getInstance("RSA").generatePublic(
                new X509EncodedKeySpec(Base64.decode(RSA_PUB_B64, Base64.DEFAULT)));
        int bits = ((RSAPublicKey) pub).getModulus().bitLength();
        int k = (bits + 7) / 8;
        int hLen = 32;
        if (msg.length > k - 2 * hLen - 2) throw new IllegalArgumentException("message too long");
        byte[] lHash = MessageDigest.getInstance("SHA-256").digest(new byte[0]);
        int dbLen = k - hLen - 1;
        byte[] db = new byte[dbLen];
        System.arraycopy(lHash, 0, db, 0, hLen);
        db[dbLen - msg.length - 1] = 0x01;
        System.arraycopy(msg, 0, db, dbLen - msg.length, msg.length);
        byte[] seed = new byte[hLen];
        new SecureRandom().nextBytes(seed);
        byte[] dbMask = mgf1Sha256(seed, dbLen);
        for (int i = 0; i < dbLen; i++) db[i] ^= dbMask[i];
        byte[] seedMask = mgf1Sha256(db, hLen);
        byte[] maskedSeed = new byte[hLen];
        for (int i = 0; i < hLen; i++) maskedSeed[i] = (byte) (seed[i] ^ seedMask[i]);
        byte[] em = new byte[k];
        em[0] = 0;
        System.arraycopy(maskedSeed, 0, em, 1, hLen);
        System.arraycopy(db, 0, em, 1 + hLen, dbLen);
        Cipher rsa = Cipher.getInstance("RSA/ECB/NoPadding");
        rsa.init(Cipher.ENCRYPT_MODE, pub);
        return rsa.doFinal(em);
    }

    private static byte[] mgf1Sha256(byte[] seed, int len) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] out = new byte[len];
        int off = 0;
        int counter = 0;
        while (off < len) {
            md.reset();
            md.update(seed);
            md.update(new byte[]{
                    (byte) (counter >>> 24), (byte) (counter >>> 16),
                    (byte) (counter >>> 8), (byte) counter
            });
            byte[] h = md.digest();
            int n = Math.min(h.length, len - off);
            System.arraycopy(h, 0, out, off, n);
            off += n;
            counter++;
        }
        return out;
    }

    private static String hex32() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String buildConfigJson() throws Exception {
        JSONObject root = new JSONObject();
        JSONObject cfg = new JSONObject();
        cfg.put("encoding", "LINEAR16");
        cfg.put("language_code", "zh-cmn-Hans-CN");
        cfg.put("model", "default");
        cfg.put("punctuation_mode", "NORMAL_PUNCTUATION");
        cfg.put("result_form", "WBEST");
        cfg.put("enable_word_time_offsets", false);
        cfg.put("enable_ambient_sound_event", false);

        JSONObject meta = new JSONObject();
        JSONObject client = new JSONObject();
        client.put("product_category", "sogou_ime");
        client.put("product_id", "android_trunk");
        client.put("product_version", "20.21.1");
        meta.put("client_info", client);

        JSONObject sdk = new JSONObject();
        sdk.put("sdk_category", "sogou_ime");
        sdk.put("sdk_id", "android_ime");
        sdk.put("sdk_version", "46.6.0");
        meta.put("sdk_info", sdk);

        JSONObject os = new JSONObject();
        String maker = Build.MANUFACTURER == null ? "unknown" : Build.MANUFACTURER;
        String model = Build.MODEL == null ? "unknown" : Build.MODEL;
        String rel = Build.VERSION.RELEASE == null ? "unknown" : Build.VERSION.RELEASE;
        os.put("os_category", "android-" + maker);
        os.put("os_id", model);
        os.put("os_version", rel);
        meta.put("host_os_info", os);

        JSONObject dev = new JSONObject();
        dev.put("device_category", "phone");
        dev.put("device_uuid", hex32());
        dev.put("device_aid", hex32());
        dev.put("device_qid", hex32());
        meta.put("host_device_info", dev);

        JSONObject user = new JSONObject();
        user.put("user_category", "anonymous");
        user.put("user_id", "anonymous");
        meta.put("user_info", user);

        JSONObject audio = new JSONObject();
        audio.put("audio_id", hex32());
        audio.put("audio_slice_id", hex32());
        meta.put("audio_info", audio);

        JSONObject net = new JSONObject();
        net.put("network_type", "WIFI");
        meta.put("network_info", net);

        JSONObject rt = new JSONObject();
        rt.put("consumer_product_id", "com.sohu.inputmethod.sogou");
        rt.put("consumer_purpose", "voice");
        rt.put("consumer_input_type", "voice");
        meta.put("runtime_info", rt);

        cfg.put("metadata", meta);
        root.put("config", cfg);
        root.put("interim_results", true);
        root.put("single_utterance", false);
        return root.toString();
    }

    private static float rmsOf(byte[] pcm) {
        int n = pcm.length / 2;
        if (n <= 0) return 0f;
        double sum = 0;
        for (int i = 0; i < n; i++) {
            int lo = pcm[i * 2] & 0xFF;
            int hi = pcm[i * 2 + 1];
            short s = (short) ((hi << 8) | lo);
            sum += (double) s * s;
        }
        return (float) (Math.sqrt(sum / n) / 32768.0);
    }

    // ==================== 文字后处理 ====================

    /**
     * 搜狗流式识别自带标点与数字转换；这里再兜底纠正桌宠名字、应用名同音误识别，
     * 去掉中文之间意外残留的空格，并根据疑问词补问号。
     */
    public static String normalizeText(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) return "";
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
                if (isCjk(prev) && isCjk(next)) continue;
                if (prev == 0 || next == 0) continue;
                out.append(' ');
            } else {
                out.append(c);
            }
        }
        String r = out.toString().trim();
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
                }
            }
        }
        return r;
    }

    private static boolean isCjk(char c) {
        return (c >= 0x4e00 && c <= 0x9fff) || (c >= 0x3400 && c <= 0x4dbf);
    }
}