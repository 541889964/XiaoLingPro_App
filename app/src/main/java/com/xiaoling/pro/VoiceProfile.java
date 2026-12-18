package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 从用户导入的音频样本里学习「音色 + 情绪起伏」：
 * 解码前几秒 PCM → 估算平均基频（偏男声/温柔女声/清亮女声）、音高波动和能量起伏 → 生成 VoiceProfile。
 * 朗读时据此选择最接近的 Edge 神经声线，并把每句情绪强度映射到 SSML 的语速、音高、音量，
 * 保留原样本的表达张力和轻重变化（受限于云端神经声线，轮廓/情感接近而非逐样本克隆）。
 */
public final class VoiceProfile {
    private static final String PREF = "xl_voice_profile";
    public static final String DEFAULT_VOICE = "zh-CN-XiaoxiaoNeural";

    public boolean enabled = false;
    public String voice = DEFAULT_VOICE;
    public String label = "";
    public int pitchHz = 0;      // 相对所选声线基准音高的偏移
    public int ratePct = 0;      // 整体语速偏移
    public float energy = 1.0f;  // 情绪起伏系数（越大越有张力）
    public int volumePct = 0;    // 整体音量偏移
    public float sourcePitchHz = 0f;
    public float sourceDynamics = 0f;
    public int sourcePitchRange = 0;

    public interface Callback {
        void onDone(VoiceProfile profile, String summary);
        void onError(String message);
    }

    public static VoiceProfile get(Context c) {
        VoiceProfile p = new VoiceProfile();
        try {
            SharedPreferences sp = c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            p.enabled = sp.getBoolean("enabled", false);
            p.voice = sp.getString("voice", DEFAULT_VOICE);
            if (p.voice == null || p.voice.trim().isEmpty()) p.voice = DEFAULT_VOICE;
            p.label = sp.getString("label", "");
            p.pitchHz = sp.getInt("pitch_hz", 0);
            p.ratePct = sp.getInt("rate_pct", 0);
            p.energy = sp.getFloat("energy", 1f);
            p.volumePct = sp.getInt("volume_pct", 0);
            p.sourcePitchHz = sp.getFloat("source_pitch", 0f);
            p.sourceDynamics = sp.getFloat("source_dynamics", 0f);
            p.sourcePitchRange = sp.getInt("source_range", 0);
        } catch (Exception ignored) {
        }
        return p;
    }

    public static void save(Context c, VoiceProfile p) {
        if (p == null) return;
        p.enabled = true;
        c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", true)
                .putString("voice", p.voice)
                .putString("label", p.label)
                .putInt("pitch_hz", p.pitchHz)
                .putInt("rate_pct", p.ratePct)
                .putFloat("energy", p.energy)
                .putInt("volume_pct", p.volumePct)
                .putFloat("source_pitch", p.sourcePitchHz)
                .putFloat("source_dynamics", p.sourceDynamics)
                .putInt("source_range", p.sourcePitchRange)
                .apply();
    }

    public static void reset(Context c) {
        c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply();
    }

    public static String describe(Context c) {
        VoiceProfile p = get(c);
        if (!p.enabled) return "默认神经女声（晓晓）";
        return "导入音色 · " + (p.label.isEmpty() ? "自定义" : p.label)
                + " · 起伏 " + String.format(java.util.Locale.US, "%.1fx", p.energy);
    }

    public static void importSample(Context c, Uri uri, Callback cb) {
        final Context app = c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        if (uri == null) {
            if (cb != null) cb.onError("没选到音频文件");
            return;
        }
        new Thread(() -> {
            try {
                VoiceProfile p = analyze(app, uri);
                save(app, p);
                String summary = "已学习：基准音高 " + Math.round(p.sourcePitchHz) + "Hz，情绪起伏 "
                        + String.format(java.util.Locale.US, "%.1fx", p.energy) + "，已切到" + p.label;
                main.post(() -> { if (cb != null) cb.onDone(p, summary); });
            } catch (Throwable t) {
                String msg = t.getMessage() == null ? "音频解析失败，换一段人声更清楚的音频试试" : t.getMessage();
                main.post(() -> { if (cb != null) cb.onError(msg); });
            }
        }, "xl-voice-sample").start();
    }

    private static VoiceProfile analyze(Context ctx, Uri uri) throws Exception {
        final int SR = 16000;
        final int maxSamples = SR * 6;
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        try {
            ex.setDataSource(ctx, uri, null);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0 || fmt == null) throw new Exception("这个文件里没有音频轨道");
            ex.selectTrack(track);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            int sampleRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            if (sampleRate <= 0) sampleRate = 44100;
            if (channels <= 0) channels = 1;

            dec = MediaCodec.createDecoderByType(mime);
            dec.configure(fmt, null, null, 0);
            dec.start();

            // 直接降采样存到约 16kHz 单声道，够算基频/起伏又省内存
            int step = Math.max(1, sampleRate / SR);
            int effSr = Math.max(8000, sampleRate / step);
            float[] pcm = new float[maxSamples + SR];
            int pcmN = 0;
            int totalFrames = 0;
            int frameAcc = 0;
            long deadline = SystemClock.uptimeMillis() + 9000L;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            while (!outputDone && SystemClock.uptimeMillis() < deadline && pcmN < maxSamples) {
                if (!inputDone) {
                    int inIdx = dec.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(inIdx);
                        if (ib == null) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, 0);
                        } else {
                            ib.clear();
                            int sz = ex.readSampleData(ib, 0);
                            if (sz < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                dec.queueInputBuffer(inIdx, 0, sz, ex.getSampleTime(), 0);
                                ex.advance();
                            }
                        }
                    }
                }
                int outIdx = dec.dequeueOutputBuffer(info, 8000);
                if (outIdx >= 0) {
                    ByteBuffer ob = dec.getOutputBuffer(outIdx);
                    if (ob != null && info.size >= 2) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ByteBuffer le = ob.order(ByteOrder.LITTLE_ENDIAN);
                        int shorts = info.size / 2;
                        int ch = Math.max(1, channels);
                        for (int i = 0; i + ch - 1 < shorts; i += ch) {
                            float v = 0f;
                            for (int k = 0; k < ch; k++) v += le.getShort() / 32768f;
                            v /= ch;
                            if (step > 1) {
                                frameAcc++;
                                if (frameAcc >= step) {
                                    frameAcc = 0;
                                    if (pcmN < pcm.length) pcm[pcmN++] = v;
                                }
                            } else {
                                if (pcmN < pcm.length) pcm[pcmN++] = v;
                            }
                        }
                    }
                    dec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    try {
                        MediaFormat of = dec.getOutputFormat();
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        }
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = Math.max(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            if (pcmN < effSr / 4) throw new Exception("音频太短或无法解码，换一段 2 秒以上的人声试试");

            // 分窗算 RMS 与自相关基频
            int win = 1024, hop = 512;
            List<Float> pitches = new ArrayList<>();
            List<Float> rmsList = new ArrayList<>();
            for (int off = 0; off + win <= pcmN; off += hop) {
                float energy = 0f;
                for (int i = 0; i < win; i++) energy += pcm[off + i] * pcm[off + i];
                float rms = (float) Math.sqrt(energy / win);
                rmsList.add(rms);
                if (rms < 0.010f) continue; // 跳过静音
                int minLag = effSr / 420;  // 最高约 420Hz
                int maxLag = effSr / 70;   // 最低约 70Hz
                float e0 = 0f;
                for (int i = 0; i < win - maxLag; i++) e0 += pcm[off + i] * pcm[off + i];
                if (e0 <= 1e-7f) continue;
                float bestVal = 0f;
                int bestLag = 0;
                for (int lag = minLag; lag <= maxLag; lag++) {
                    float corr = 0f, e1 = 0f;
                    int n = win - lag;
                    for (int i = 0; i < n; i++) {
                        float a = pcm[off + i];
                        float b = pcm[off + i + lag];
                        corr += a * b;
                        e1 += b * b;
                    }
                    if (e1 <= 1e-7f) continue;
                    float norm = corr / (float) Math.sqrt(e0 * e1);
                    if (norm > bestVal) {
                        bestVal = norm;
                        bestLag = lag;
                    }
                }
                if (bestVal > 0.42f && bestLag > 0) {
                    pitches.add(effSr / (float) bestLag);
                }
            }
            if (pitches.isEmpty()) throw new Exception("没识别到清晰人声，换一段清楚说话的音频");
            float[] pa = new float[pitches.size()];
            for (int i = 0; i < pa.length; i++) pa[i] = pitches.get(i);
            Arrays.sort(pa);
            float median = pa[pa.length / 2];
            if (pitches.size() >= 6) {
                float[] sorted = pa;
                float p10 = sorted[Math.max(0, (int) (sorted.length * 0.10f))];
                float p90 = sorted[Math.min(sorted.length - 1, (int) (sorted.length * 0.90f))];
                median = (p10 + p90 + median * 2f) / 4f;
            }
            float rmsMean = 0f;
            for (float r : rmsList) rmsMean += r;
            rmsMean /= Math.max(1, rmsList.size());
            // 只拿有人声的片段算能量起伏，排除停顿/静音把“情绪张力”虚抬到最大
            float activeMean = 0f;
            int activeN = 0;
            float th = Math.max(0.008f, rmsMean * 0.45f);
            for (float r : rmsList) {
                if (r >= th) { activeMean += r; activeN++; }
            }
            if (activeN < 4) {
                activeMean = rmsMean;
                activeN = rmsList.size();
            }
            activeMean /= Math.max(1, activeN);
            float rmsVar = 0f;
            for (float r : rmsList) {
                if (r < th && activeN != rmsList.size()) continue;
                float d = r - activeMean;
                rmsVar += d * d;
            }
            rmsVar = (float) Math.sqrt(rmsVar / Math.max(1, activeN));
            float dynamics = activeMean > 1e-5f ? rmsVar / activeMean : 0.32f;

            VoiceProfile p = new VoiceProfile();
            p.sourcePitchHz = median;
            p.sourceDynamics = dynamics;
            p.sourcePitchRange = Math.round(pa[Math.min(pa.length - 1, (int) (pa.length * 0.9f))]
                    - pa[Math.max(0, (int) (pa.length * 0.1f))]);
            float baseline;
            if (median < 152f) {
                p.voice = "zh-CN-YunxiNeural";
                p.label = "偏低男声";
                baseline = 120f;
            } else if (median > 232f) {
                p.voice = "zh-CN-XiaoyiNeural";
                p.label = "清亮女声";
                baseline = 240f;
            } else {
                p.voice = DEFAULT_VOICE;
                p.label = "温柔女声";
                baseline = 205f;
            }
            p.pitchHz = clampInt(Math.round((median - baseline) * 0.45f), -70, 70);
            p.ratePct = 0;
            p.energy = clampFloat(0.86f + dynamics * 1.2f, 0.88f, 1.52f);
            p.volumePct = 0;
            p.enabled = true;
            return p;
        } finally {
            if (dec != null) {
                try { dec.stop(); } catch (Exception ignored) {}
                try { dec.release(); } catch (Exception ignored) {}
            }
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float clampFloat(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
