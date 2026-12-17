package com.xiaoling.pro;

import java.util.Arrays;

/**
 * 麦克风识曲的本地音频增强：应对周围杂音 / 人声 / 空调风扇底噪 / 手机没拿近导致音量过小。
 *
 * clean():   去直流 + 高通滤波（切掉低频轰鸣/手持摩擦/风声）+ 峰值归一化（小声也能被听清）。
 * denoise(): 在 clean 的基础上做分帧谱减降噪（512 点 FFT / 50% 重叠 / Hann 窗），
 *            噪声谱由整段音频里最安静的 20% 帧估计；哼唱模式额外切掉 85Hz 以下和 4.6kHz 以上，
 *            听歌模式保留到 7.2kHz，避免破坏歌曲指纹。
 * 只处理本机麦克风录到的 16k 单声道 PCM，不增加任何网络请求。
 */
public final class AudioEnhance {

    private static final int SR = 16000;
    private static final int FFT_N = 512;
    private static final int HOP = 256;
    private static final float TARGET_PEAK = 22000f / 32768f;

    private AudioEnhance() {}

    /** 轻量清理：所有音频先过一遍，保留原始频谱结构，只去低频噪声和补足音量。 */
    public static short[] clean(short[] src, boolean hum) {
        if (src == null || src.length == 0) return src;
        float[] x = toFloat(src);
        highPass(x, hum ? 90f : 70f);
        return toShort(x, TARGET_PEAK, 8f);
    }

    /** 谱减降噪：嘈杂环境识别失败时再跑一遍，能明显压低稳定底噪并突出音乐 / 人声。 */
    public static short[] denoise(short[] src, boolean hum) {
        if (src == null || src.length < FFT_N) return clean(src, hum);
        float[] x = toFloat(src);
        highPass(x, hum ? 95f : 75f);

        int len = x.length;
        int frames = (len - FFT_N) / HOP + 1;
        int bins = FFT_N / 2 + 1;
        float[] win = hann(FFT_N);

        float[][] re = new float[frames][FFT_N];
        float[][] im = new float[frames][FFT_N];
        float[][] mag = new float[frames][bins];

        for (int f = 0; f < frames; f++) {
            int off = f * HOP;
            for (int i = 0; i < FFT_N; i++) {
                re[f][i] = x[off + i] * win[i];
                im[f][i] = 0f;
            }
            fft(re[f], im[f], false);
            for (int b = 0; b < bins; b++) {
                float r = re[f][b];
                float q = im[f][b];
                mag[f][b] = (float) Math.sqrt(r * r + q * q);
            }
        }

        // 每个频点取整段最安静的 20% 帧作为噪声估计（对稳定底噪最有效，不会把主旋律当噪声）
        int quietIdx = Math.max(0, Math.min(frames - 1, (int) (frames * 0.20f)));
        float[] noise = new float[bins];
        float[] col = new float[frames];
        for (int b = 0; b < bins; b++) {
            for (int f = 0; f < frames; f++) col[f] = mag[f][b];
            Arrays.sort(col);
            noise[b] = col[quietIdx];
        }

        float floor = hum ? 0.08f : 0.12f;    // 保留一点底噪，听感自然，也不把弱泛音全抹掉
        float alpha = hum ? 1.6f : 1.3f;      // 谱减强度：哼唱可以更狠一点，听歌保护指纹
        int loBin = Math.max(1, (int) ((hum ? 85.0 : 70.0) * FFT_N / SR));
        int hiBin = Math.min(FFT_N / 2 - 1, (int) ((hum ? 4600.0 : 7200.0) * FFT_N / SR));

        float[] out = new float[len + FFT_N];
        float[] wsum = new float[len + FFT_N];
        float[] prevGain = null;

        for (int f = 0; f < frames; f++) {
            float[] g = new float[bins];
            for (int b = 0; b < bins; b++) {
                if (b < loBin || b > hiBin) {
                    g[b] = 0f;
                    continue;
                }
                float m = mag[f][b];
                float v = (m - alpha * noise[b]) / Math.max(m, 1e-9f);
                if (v < floor) v = floor;
                if (v > 1f) v = 1f;
                g[b] = v;
            }
            // 频率方向平滑，避免频谱减出「水声 / 金属声」
            float[] gs = new float[bins];
            for (int b = 0; b < bins; b++) {
                float l = g[b > 0 ? b - 1 : 0];
                float r = g[b < bins - 1 ? b + 1 : bins - 1];
                gs[b] = 0.25f * l + 0.5f * g[b] + 0.25f * r;
            }
            // 时间方向平滑
            if (prevGain != null) {
                for (int b = 0; b < bins; b++) gs[b] = 0.6f * gs[b] + 0.4f * prevGain[b];
            }
            prevGain = gs;

            for (int b = 0; b < bins; b++) {
                float gain = gs[b];
                re[f][b] *= gain;
                im[f][b] *= gain;
                if (b > 0 && b < FFT_N / 2) {
                    int k = FFT_N - b;
                    re[f][k] *= gain;
                    im[f][k] *= gain;
                }
            }
            fft(re[f], im[f], true);
            int off = f * HOP;
            for (int i = 0; i < FFT_N; i++) {
                float w = win[i];
                out[off + i] += re[f][i] * w;
                wsum[off + i] += w * w;
            }
        }

        float[] y = new float[len];
        for (int i = 0; i < len; i++) {
            y[i] = out[i] / Math.max(wsum[i], 1e-4f);
        }
        return toShort(y, TARGET_PEAK, 8f);
    }

    private static float[] toFloat(short[] s) {
        float[] x = new float[s.length];
        double mean = 0;
        for (short v : s) mean += v;
        mean /= Math.max(1, s.length);
        for (int i = 0; i < s.length; i++) x[i] = (float) ((s[i] - mean) / 32768.0);
        return x;
    }

    /** 一阶高通：去掉直流、风声、手持摩擦和空调低频轰鸣。 */
    private static void highPass(float[] x, float fc) {
        float a = 1f / (1f + (float) (2.0 * Math.PI * fc / SR));
        float prevX = 0f, prevY = 0f;
        for (int i = 0; i < x.length; i++) {
            float v = x[i];
            float y = a * (prevY + v - prevX);
            prevX = v;
            prevY = y;
            x[i] = y;
        }
    }

    private static short[] toShort(float[] x, float targetPeak, float maxGain) {
        float peak = 0f;
        for (float v : x) {
            float a = Math.abs(v);
            if (a > peak) peak = a;
        }
        float gain = 1f;
        if (peak > 1e-6f) {
            if (peak > 0.99f) gain = 0.99f / peak;
            else if (peak < targetPeak) gain = Math.min(maxGain, targetPeak / peak);
        }
        short[] out = new short[x.length];
        for (int i = 0; i < x.length; i++) {
            float v = x[i] * gain;
            if (v > 1f) v = 1f;
            if (v < -1f) v = -1f;
            out[i] = (short) Math.round(v * 32767f);
        }
        return out;
    }

    private static float[] hann(int n) {
        float[] w = new float[n];
        for (int i = 0; i < n; i++) {
            w[i] = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / (n - 1)));
        }
        return w;
    }

    /** 原地基 2 FFT，N 必须是 2 的幂。 */
    private static void fft(float[] re, float[] im, boolean inverse) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float tr = re[i]; re[i] = re[j]; re[j] = tr;
                float ti = im[i]; im[i] = im[j]; im[j] = ti;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = 2.0 * Math.PI / len * (inverse ? 1.0 : -1.0);
            float wLenRe = (float) Math.cos(ang);
            float wLenIm = (float) Math.sin(ang);
            int half = len >> 1;
            for (int i = 0; i < n; i += len) {
                float wRe = 1f, wIm = 0f;
                for (int j = 0; j < half; j++) {
                    int u = i + j;
                    int v = u + half;
                    float vRe = re[v] * wRe - im[v] * wIm;
                    float vIm = re[v] * wIm + im[v] * wRe;
                    re[v] = re[u] - vRe;
                    im[v] = im[u] - vIm;
                    re[u] += vRe;
                    im[u] += vIm;
                    float nextRe = wRe * wLenRe - wIm * wLenIm;
                    wIm = wRe * wLenIm + wIm * wLenRe;
                    wRe = nextRe;
                }
            }
        }
        if (inverse) {
            for (int i = 0; i < n; i++) {
                re[i] /= n;
                im[i] /= n;
            }
        }
    }
}