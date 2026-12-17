package com.xiaoling.pro;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.zip.CRC32;

/** 纯 Java 版 Shazam 音频签名（移植自 SongRec / shazamio 的公开算法，不依赖 NDK）。 */
public final class ShazamFingerprint {

    public static final int SAMPLE_RATE = 16000;
    private static final int FFT_SIZE = 2048;
    private static final int BINS = 1025;
    private static final int CHUNK = 128;
    private static final float[] HANNING = new float[FFT_SIZE];
    private static final int[] BIT_REV = new int[FFT_SIZE];
    private static final float[][] TW_COS = new float[11][];
    private static final float[][] TW_SIN = new float[11][];

    static {
        for (int i = 0; i < FFT_SIZE; i++) {
            HANNING[i] = (float) (0.5 * (1.0 - Math.cos(2.0 * Math.PI * (i + 1) / FFT_SIZE)));
        }
        int bits = 11;
        for (int i = 0; i < FFT_SIZE; i++) {
            int x = i, r = 0;
            for (int b = 0; b < bits; b++) { r = (r << 1) | (x & 1); x >>= 1; }
            BIT_REV[i] = r;
        }
        for (int pass = 0; pass < bits; pass++) {
            int len = 1 << (pass + 1);
            int half = len >> 1;
            TW_COS[pass] = new float[half];
            TW_SIN[pass] = new float[half];
            for (int j = 0; j < half; j++) {
                double ang = -2.0 * Math.PI * j / len;
                TW_COS[pass][j] = (float) Math.cos(ang);
                TW_SIN[pass][j] = (float) Math.sin(ang);
            }
        }
    }

    private final short[] ring = new short[FFT_SIZE];
    private int ringIndex = 0;
    private final float[] re = new float[FFT_SIZE];
    private final float[] im = new float[FFT_SIZE];
    private final float[][] fftOutputs = new float[256][BINS];
    private int fftIndex = 0;
    private final float[][] spreadFft = new float[256][BINS];
    private int spreadIndex = 0;
    private int numSpread = 0;
    private final float[] spreadCur = new float[BINS];
    private final float[] spreadCopy = new float[BINS];
    private final ArrayList<int[]>[] bands;

    @SuppressWarnings("unchecked")
    private ShazamFingerprint() {
        bands = new ArrayList[4];
        for (int i = 0; i < 4; i++) bands[i] = new ArrayList<>();
    }

    /** samples 为 16kHz 单声道 PCM16；返回 data:audio/vnd.shazam.sig;base64,... */
    public static String makeUri(short[] samples, int length) {
        ShazamFingerprint g = new ShazamFingerprint();
        int n = Math.min(length, samples.length);
        int chunks = n / CHUNK;
        for (int c = 0; c < chunks; c++) {
            g.doFft(samples, c * CHUNK);
            g.doPeakSpreading();
            g.numSpread++;
            if (g.numSpread >= 46) g.doPeakRecognition();
        }
        return g.encode(n);
    }

    private void doFft(short[] samples, int offset) {
        System.arraycopy(samples, offset, ring, ringIndex, CHUNK);
        ringIndex = (ringIndex + CHUNK) & 2047;
        for (int i = 0; i < FFT_SIZE; i++) {
            float s = (ring[(i + ringIndex) & 2047]) * HANNING[i];
            int j = BIT_REV[i];
            re[j] = s;
            im[j] = 0f;
        }
        for (int pass = 0; pass < 11; pass++) {
            int len = 1 << (pass + 1);
            int half = len >> 1;
            float[] tc = TW_COS[pass];
            float[] ts = TW_SIN[pass];
            for (int base = 0; base < FFT_SIZE; base += len) {
                for (int j = 0; j < half; j++) {
                    int u = base + j;
                    int v = u + half;
                    float wr = tc[j], wi = ts[j];
                    float xr = re[v], xi = im[v];
                    float tr = xr * wr - xi * wi;
                    float ti = xr * wi + xi * wr;
                    re[v] = re[u] - tr;
                    im[v] = im[u] - ti;
                    re[u] += tr;
                    im[u] += ti;
                }
            }
        }
        float[] out = fftOutputs[fftIndex];
        for (int k = 0; k < BINS; k++) {
            float r = re[k], i = im[k];
            float v = (r * r + i * i) / 131072f;
            if (v < 1e-10f) v = 1e-10f;
            out[k] = v;
        }
        fftIndex = (fftIndex + 1) & 255;
    }

    private void doPeakSpreading() {
        float[] real = fftOutputs[(fftIndex - 1) & 255];
        System.arraycopy(real, 0, spreadCur, 0, BINS);
        for (int p = 0; p <= 1022; p++) {
            float v = spreadCur[p];
            float b = spreadCur[p + 1];
            float c = spreadCur[p + 2];
            if (b > v) v = b;
            if (c > v) v = c;
            spreadCur[p] = v;
        }
        System.arraycopy(spreadCur, 0, spreadCopy, 0, BINS);
        float[] cur = spreadFft[spreadIndex];
        System.arraycopy(spreadCur, 0, cur, 0, BINS);
        int[] formers = {1, 3, 6};
        for (int p = 0; p < BINS; p++) {
            float v = spreadCopy[p];
            for (int former : formers) {
                float[] arr = spreadFft[(spreadIndex - former) & 255];
                if (arr[p] < v) arr[p] = v;
            }
        }
        spreadIndex = (spreadIndex + 1) & 255;
    }

    private static final int[] NEIGHBOR_OFFSETS = {-10, -7, -4, -3, 1, 2, 5, 8};
    private static final int[] OTHER_OFFSETS = {-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249};

    private void doPeakRecognition() {
        float[] fftMinus46 = fftOutputs[(fftIndex - 46) & 255];
        float[] spreadMinus49 = spreadFft[(spreadIndex - 49) & 255];
        float threshold = 1f / 64f;
        for (int bin = 10; bin <= 1014; bin++) {
            float val = fftMinus46[bin];
            if (val >= threshold && val >= spreadMinus49[bin - 1]) {
                float maxNeighbor = 0f;
                for (int off : NEIGHBOR_OFFSETS) {
                    float x = spreadMinus49[bin + off];
                    if (x > maxNeighbor) maxNeighbor = x;
                }
                if (val > maxNeighbor) {
                    float maxOther = maxNeighbor;
                    for (int off : OTHER_OFFSETS) {
                        float x = spreadFft[(spreadIndex + off) & 255][bin - 1];
                        if (x > maxOther) maxOther = x;
                    }
                    if (val > maxOther) {
                        int fftPass = numSpread - 46;
                        float mag = pm(val), magBefore = pm(fftMinus46[bin - 1]), magAfter = pm(fftMinus46[bin + 1]);
                        float pv1 = mag * 2f - magBefore - magAfter;
                        if (pv1 <= 1e-9f) continue;
                        float pv2 = (magAfter - magBefore) * 32f / pv1;
                        int corrected = ((bin * 64) + (int) pv2) & 0xffff;
                        float freqHz = corrected * (16000f / 2f / 1024f / 64f);
                        int fi = (int) freqHz;
                        int band;
                        if (fi >= 250 && fi <= 519) band = 0;
                        else if (fi >= 520 && fi <= 1449) band = 1;
                        else if (fi >= 1450 && fi <= 3499) band = 2;
                        else if (fi >= 3500 && fi <= 5500) band = 3;
                        else continue;
                        bands[band].add(new int[]{fftPass, ((int) mag) & 0xffff, corrected});
                    }
                }
            }
        }
    }

    private static float pm(float v) {
        float ln = (float) Math.log(v);
        if (ln < 1f / 64f) ln = 1f / 64f;
        return ln * 1477.3f + 6144f;
    }

    private String encode(int numSamples) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
        wInt(out, 0xcafe2580);
        wInt(out, 0); // crc placeholder
        wInt(out, 0); // size placeholder
        wInt(out, 0x94119c00);
        wInt(out, 0); wInt(out, 0); wInt(out, 0);
        wInt(out, 3 << 27); // 16000Hz id = 3
        wInt(out, 0); wInt(out, 0);
        wInt(out, numSamples + (int) (SAMPLE_RATE * 0.24f));
        wInt(out, (15 << 19) + 0x40000);
        wInt(out, 0x40000000);
        wInt(out, 0);
        for (int b = 0; b < 4; b++) {
            ArrayList<int[]> peaks = bands[b];
            if (peaks.isEmpty()) continue;
            ByteArrayOutputStream pc = new ByteArrayOutputStream(peaks.size() * 5);
            int lastPass = 0;
            for (int[] pk : peaks) {
                int fp = pk[0];
                if (fp - lastPass >= 255) {
                    pc.write(0xff);
                    wInt(pc, fp);
                    lastPass = fp;
                }
                pc.write((fp - lastPass) & 0xff);
                wShort(pc, pk[1]);
                wShort(pc, pk[2]);
                lastPass = fp;
            }
            byte[] pb = pc.toByteArray();
            wInt(out, 0x60030040 + b);
            wInt(out, pb.length);
            out.write(pb, 0, pb.length);
            int pad = (4 - pb.length % 4) % 4;
            for (int i = 0; i < pad; i++) out.write(0);
        }
        byte[] buf = out.toByteArray();
        int size = buf.length;
        putInt(buf, 8, size - 48);
        putInt(buf, 52, size - 48);
        CRC32 crc = new CRC32();
        crc.update(buf, 8, buf.length - 8);
        putInt(buf, 4, (int) crc.getValue());
        return "data:audio/vnd.shazam.sig;base64," + Base64.getEncoder().encodeToString(buf);
    }

    private static void wInt(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff); o.write((v >>> 8) & 0xff); o.write((v >>> 16) & 0xff); o.write((v >>> 24) & 0xff);
    }

    private static void wShort(ByteArrayOutputStream o, int v) {
        o.write(v & 0xff); o.write((v >>> 8) & 0xff);
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff); b[off + 1] = (byte) ((v >>> 8) & 0xff);
        b[off + 2] = (byte) ((v >>> 16) & 0xff); b[off + 3] = (byte) ((v >>> 24) & 0xff);
    }
}
