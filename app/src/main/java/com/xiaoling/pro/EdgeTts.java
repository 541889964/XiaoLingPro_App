package com.xiaoling.pro;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * 微软 Edge 神经网络语音（晓晓等）的 Java/OkHttp 实现：
 * 直接按 Edge TTS 的语音协议合成 MP3，声音自然、有情感，不像机器人。
 * 协议中的 Sec-MS-GEC v2 令牌算法移植自开源 edge-tts（LGPL-3.0）。
 */
public final class EdgeTts {
    private static final String HOST = "speech.platform.bing.com";
    private static final String TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final String CHROMIUM_VERSION = "143.0.3650.75";
    private static final String SEC_MS_GEC_VERSION = "2-" + CHROMIUM_VERSION;
    private static final long WIN_EPOCH = 11644473600L;

    private static final int[] SHA256_INITIAL = {
            0x6A09E667, 0xBB67AE85, 0x3C6EF372, 0xA54FF53A,
            0x510E527F, 0x9B05688C, 0x1F83D9AB, 0x5BE0CD19
    };
    private static final int[] SHA256_STATE = {
            0xFD9FBEA2, 0x91243CE7, 0xBE499094, 0xCD2E1E0A,
            0x6C006F49, 0x04BD35AB, 0xFEB0A7E4, 0x03EFFBD2
    };
    private static final int[] SHA256_SCHEDULE = {
            0xEB24BF9E, 0x1558691F, 0xA0C09EE2, 0x0CFA32BA,
            0xA622EE8C, 0xD1DD9491, 0xC0DD25A0, 0xF9E70AB6,
            0xF0C31573, 0x7058CE4E, 0x7188E606, 0x00E5AB33,
            0xD258B060, 0x72766564
    };
    private static final int[] K = {
            0x428A2F98, 0x71374491, 0xB5C0FBCF, 0xE9B5DBA5, 0x3956C25B, 0x59F111F1, 0x923F82A4, 0xAB1C5ED5,
            0xD807AA98, 0x12835B01, 0x243185BE, 0x550C7DC3, 0x72BE5D74, 0x80DEB1FE, 0x9BDC06A7, 0xC19BF174,
            0xE49B69C1, 0xEFBE4786, 0x0FC19DC6, 0x240CA1CC, 0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
            0x983E5152, 0xA831C66D, 0xB00327C8, 0xBF597FC7, 0xC6E00BF3, 0xD5A79147, 0x06CA6351, 0x14292967,
            0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13, 0x650A7354, 0x766A0ABB, 0x81C2C92E, 0x92722C85,
            0xA2BFE8A1, 0xA81A664B, 0xC24B8B70, 0xC76C51A3, 0xD192E819, 0xD6990624, 0xF40E3585, 0x106AA070,
            0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5, 0x391C0CB3, 0x4ED8AA4A, 0x5B9CCA4F, 0x682E6FF3,
            0x748F82EE, 0x78A5636F, 0x84C87814, 0x8CC70208, 0x90BEFFFA, 0xA4506CEB, 0xBEF9A3F7, 0xC67178F2
    };
    private static final int SHA256_ADJUSTMENT = 0xC9DC06A7;
    private static final int SIGMA0_ADJUSTMENT = 0x059C0B80;
    private static final int SIGMA1_ADJUSTMENT = 0x000B92C0;
    private static final int[] BLOCK_CONSTANTS;
    static {
        BLOCK_CONSTANTS = K.clone();
        BLOCK_CONSTANTS[14] = SHA256_ADJUSTMENT;
    }
    private static final int[][] CS64_COEFFICIENTS = {
            {0xE82E91B1, 0xB32700D0}, {0x44DE24C6, 0x88DFF51D}, {0x3BEB65BC, 0x29514038},
            {0xC89C5933, 0xB328CBDF}, {0x8D1EC211, 0xD405B4D5}, {0x314EF5D5, 0x26E55F3C},
            {0xE92491B1, 0x607801C6}, {0xF0A5B9D5, 0x82B2C1FB}, {0x06064CF3, 0xFA51A3DA},
            {0xDA79FA60, 0x207CC464}, {0xBED20560, 0x3C3C74F3}, {0x89F9C9F8, 0xD2D14B61},
            {0x35FA38C6, 0xBB04A2C1}, {0xCB49E3C6, 0xC5626167}
    };
    private static final int CS64_FACTOR = 0x82893933;
    private static final int CS64_ADJUSTMENT0 = 0xF2F90B1A;
    private static final int CS64_ADJUSTMENT1 = 0x0B1A0000;

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    private EdgeTts() {}

    public static String currentToken() {
        return generateSecMsGecV2(System.currentTimeMillis() / 1000.0);
    }

    public static String generateSecMsGecV2(double unixTimestamp) {
        long ticks = (long) Math.floor(unixTimestamp + WIN_EPOCH);
        ticks = (ticks / 300L) * 300L;
        long scaled = ticks * 10_000_000L;
        byte[] data = (scaled + TRUSTED_CLIENT_TOKEN).getBytes(StandardCharsets.US_ASCII);
        int[] sha = sha256Digest(data);
        byte[] digestBytes = new byte[32];
        for (int i = 0; i < 8; i++) {
            digestBytes[i * 4] = (byte) (sha[i] >>> 24);
            digestBytes[i * 4 + 1] = (byte) (sha[i] >>> 16);
            digestBytes[i * 4 + 2] = (byte) (sha[i] >>> 8);
            digestBytes[i * 4 + 3] = (byte) sha[i];
        }
        int[] cs = cs64Digest(data, digestBytes);
        byte[] csBytes = new byte[8];
        for (int i = 0; i < 2; i++) {
            csBytes[i * 4] = (byte) cs[i];
            csBytes[i * 4 + 1] = (byte) (cs[i] >>> 8);
            csBytes[i * 4 + 2] = (byte) (cs[i] >>> 16);
            csBytes[i * 4 + 3] = (byte) (cs[i] >>> 24);
        }
        return hexUpper(csBytes) + "-" + hexUpper(digestBytes);
    }

    private static int rol16(int v) {
        return (v << 16) | (v >>> 16);
    }

    private static int sigma0(int v) {
        return (v >>> 7) ^ (v << 25) ^ (v >>> 18) ^ (v << 14) ^ (v >>> 3);
    }

    private static int sigma1(int v) {
        return (v >>> 17) ^ (v << 15) ^ (v >>> 19) ^ (v << 13) ^ (v >>> 10);
    }

    private static int rotr(int v, int n) {
        return (v >>> n) | (v << (32 - n));
    }

    private static int[] sha256Rounds(int[] state, int[] words, int firstRound) {
        int a = state[0], b = state[1], c = state[2], d = state[3];
        int e = state[4], f = state[5], g = state[6], h = state[7];
        int[] constants = firstRound == 14 ? BLOCK_CONSTANTS : K;
        for (int i = firstRound; i < 64; i++) {
            int s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
            int ch = (e & f) ^ (~e & g);
            int t1 = h + s1 + ch + constants[i] + words[i];
            int s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
            int maj = (a & b) ^ (a & c) ^ (b & c);
            int t2 = s0 + maj;
            h = g; g = f; f = e; e = d + t1;
            d = c; c = b; b = a; a = t1 + t2;
        }
        return new int[]{a, b, c, d, e, f, g, h};
    }

    private static void expandSchedule(int[] words, int firstWord) {
        for (int i = firstWord; i < 64; i++) {
            int x = words[i - 2];
            int y = words[i - 15];
            words[i] = sigma1(x) + words[i - 7] + sigma0(y) + words[i - 16];
        }
    }

    private static int[] sha256Init(byte[] data) {
        int[] words = new int[64];
        words[14] = ((data[0] & 0xff) << 16) | ((data[1] & 0xff) << 8) | (data[2] & 0xff);
        words[15] = ((data[3] & 0xff) << 24) | ((data[4] & 0xff) << 16) | ((data[5] & 0xff) << 8) | (data[6] & 0xff);
        for (int i = 16; i < 30; i++) {
            int value = SHA256_SCHEDULE[i - 16];
            if (i - 2 >= 14) {
                int s = sigma1(words[i - 2]);
                if (i == 16) s ^= SIGMA1_ADJUSTMENT;
                value += s;
            }
            if (i - 7 >= 14) value += words[i - 7];
            if (i - 15 >= 14) {
                int s = sigma0(words[i - 15]);
                if (i == 29) s ^= SIGMA0_ADJUSTMENT;
                value += s;
            }
            words[i] = value;
        }
        words[30] = sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14]
                + SHA256_ADJUSTMENT - K[14];
        expandSchedule(words, 31);
        int[] working = sha256Rounds(SHA256_STATE, words, 14);
        int[] out = new int[8];
        for (int i = 0; i < 8; i++) out[i] = SHA256_INITIAL[i] + working[i];
        return out;
    }

    private static int[] sha256Digest(byte[] data) {
        int length = 57 + data.length;
        ByteArrayOutputStream padded = new ByteArrayOutputStream();
        padded.write(data, 7, data.length - 7);
        padded.write(0x80);
        int zeros = ((55 - length) % 64 + 64) % 64;
        for (int i = 0; i < zeros; i++) padded.write(0);
        long bits = (long) length * 8L;
        for (int i = 7; i >= 0; i--) padded.write((int) ((bits >>> (i * 8)) & 0xff));
        byte[] buf = padded.toByteArray();
        int[] state = sha256Init(data);
        for (int off = 0; off < buf.length; off += 64) {
            int[] words = new int[64];
            for (int i = 0; i < 16; i++) {
                int p = off + i * 4;
                words[i] = ((buf[p] & 0xff) << 24) | ((buf[p + 1] & 0xff) << 16)
                        | ((buf[p + 2] & 0xff) << 8) | (buf[p + 3] & 0xff);
            }
            expandSchedule(words, 16);
            int[] working = sha256Rounds(state, words, 0);
            for (int i = 0; i < 8; i++) state[i] += working[i];
        }
        return state;
    }

    private static int[] leWordsEven(byte[] raw) {
        int paddedLen = ((raw.length + 3) / 4) * 4;
        int count = paddedLen / 4;
        int[] words = new int[count + (count % 2)];
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            int b0 = p < raw.length ? raw[p] & 0xff : 0;
            int b1 = p + 1 < raw.length ? raw[p + 1] & 0xff : 0;
            int b2 = p + 2 < raw.length ? raw[p + 2] & 0xff : 0;
            int b3 = p + 3 < raw.length ? raw[p + 3] & 0xff : 0;
            words[i] = b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
        }
        return words;
    }

    private static int[] cs64Digest(byte[] data, byte[] digest) {
        int keyA = (digest[0] & 0xff) | ((digest[1] & 0xff) << 8)
                | ((digest[2] & 0xff) << 16) | ((digest[3] & 0xff) << 24);
        int keyB = (digest[4] & 0xff) | ((digest[5] & 0xff) << 8)
                | ((digest[6] & 0xff) << 16) | ((digest[7] & 0xff) << 24);
        keyA |= 1;
        keyB |= 1;
        int[] factors = {keyA * CS64_FACTOR, keyB * CS64_FACTOR};
        byte[] raw = new byte[data.length + 1];
        System.arraycopy(data, 0, raw, 1, data.length);
        int[] words = leWordsEven(raw);
        int n = CS64_COEFFICIENTS.length + words.length;
        int[] terms = new int[n];
        int[] offsets = new int[n];
        for (int i = 0; i < CS64_COEFFICIENTS.length; i++) {
            terms[i] = CS64_COEFFICIENTS[i][0] * factors[i % 2];
            offsets[i] = CS64_COEFFICIENTS[i][1];
        }
        for (int i = 0; i < words.length; i++) {
            int word = words[i];
            int term = word * ((i & 1) == 0 ? keyA : keyB);
            int offset = rol16(word) * ((i & 1) == 0 ? 0xEF0569FB : 0xC31713DB);
            if (i == 0) {
                term += CS64_ADJUSTMENT0 * factors[0];
                offset += CS64_ADJUSTMENT1;
            }
            terms[CS64_COEFFICIENTS.length + i] = term;
            offsets[CS64_COEFFICIENTS.length + i] = offset;
        }
        int swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            int x = terms[i], y = terms[i + 1];
            int t = rol16(offsets[i] + x);
            int q = t * 0x76F50F34;
            swapAcc += rol16(q) * 0xC3EFEA97 + q;
            t = rol16(offsets[i + 1] + y);
            q = t * 0x1881CE3C;
            swapLast = rol16(q) * 0x35BD1EC9 + q;
            swapAcc += swapLast;

            state = state * keyA + x;
            state = rol16(state) * 0xCF98B111;
            state = rol16(state) * 0x87085B9F;
            state = rol16(state) * 0x12CEB96D;
            state = rol16(state) * 0x257E1D83;
            acc += state;
            t = state * keyB + y;
            t = rol16(t) * 0xA27416F5;
            t = rol16(t) * 0xD38396FF;
            state = rol16(rol16(t) * 0x7C932B89) * 0xBFA49F69;
            acc += state;
        }
        return new int[]{swapLast ^ state, swapAcc ^ acc};
    }

    private static String hexUpper(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.US, "%02X", x & 0xff));
        return sb.toString();
    }

    private static String uuidNoDash() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String muid() {
        Random r = new Random();
        StringBuilder sb = new StringBuilder(32);
        String hex = "0123456789ABCDEF";
        for (int i = 0; i < 32; i++) sb.append(hex.charAt(r.nextInt(16)));
        return sb.toString();
    }

    private static String dateString() {
        SimpleDateFormat fmt = new SimpleDateFormat(
                "EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date());
    }

    private static String escapeXml(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 同步合成一段文字，成功返回 true（MP3 写入 outFile）。voice 如 zh-CN-XiaoxiaoNeural；
     * style 可为空或 chat/gentle/cheerful/affectionate；ratePercent 如 +4；pitchHz 如 +0。
     */
    public static boolean synthesize(String text, String voice, String style,
                                     int ratePercent, int pitchHz, File outFile) {
        return synthesize(text, voice, style, ratePercent, pitchHz, 0, outFile);
    }

    /** 带音量起伏的版本：volumePercent 如 +8/-6，用于情绪轻响变化。 */
    public static boolean synthesize(String text, String voice, String style,
                                     int ratePercent, int pitchHz, int volumePercent, File outFile) {
        if (text == null || text.trim().isEmpty() || outFile == null) return false;
        String v = voice == null || voice.trim().isEmpty() ? "zh-CN-XiaoxiaoNeural" : voice.trim();
        String clean = text.replaceAll("[\\x00-\\x08\\x0b-\\x1f]", " ").trim();
        final String finalText = clean;
        String rate = (ratePercent >= 0 ? "+" : "") + ratePercent + "%";
        String pitch = (pitchHz >= 0 ? "+" : "") + pitchHz + "Hz";
        int vol = Math.max(-24, Math.min(24, volumePercent));
        String volume = (vol >= 0 ? "+" : "") + vol + "%";
        String esc = escapeXml(finalText);
        String body = "<prosody pitch='" + pitch + "' rate='" + rate + "' volume='" + volume + "'>" + esc + "</prosody>";
        // Edge 免费端点不接受 mstts:express-as 情感标签（会报 SSML is invalid），
        // 自然度交给晓晓神经声线本身，再用轻微的语速/音高做情绪变化。
        String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>"
                + "<voice name='" + v + "'>" + body + "</voice></speak>";
        String url = "wss://" + HOST + "/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken="
                + TRUSTED_CLIENT_TOKEN + "&ConnectionId=" + uuidNoDash()
                + "&Sec-MS-GEC=" + currentToken()
                + "&Sec-MS-GEC-Version=" + SEC_MS_GEC_VERSION;
        Request req;
        try {
            req = new Request.Builder()
                    .url(url)
                    .header("Pragma", "no-cache")
                    .header("Cache-Control", "no-cache")
                    .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Cookie", "muid=" + muid() + ";")
                    .build();
        } catch (Throwable t) {
            return false;
        }
        File tmp = new File(outFile.getAbsolutePath() + ".part");
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicBoolean turnEnded = new AtomicBoolean(false);
        final AtomicBoolean failed = new AtomicBoolean(false);
        final Object fileLock = new Object();
        final FileOutputStream[] fosRef = new FileOutputStream[1];
        final WebSocket[] wsRef = new WebSocket[1];
        final int[] audioBytes = {0};
        final String configMsg = "X-Timestamp:" + dateString() + "\r\n"
                + "Content-Type:application/json; charset=utf-8\r\n"
                + "Path:speech.config\r\n\r\n"
                + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":"
                + "{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                + "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n";
        final String ssmlMsg = "X-RequestId:" + uuidNoDash() + "\r\n"
                + "Content-Type:application/ssml+xml\r\n"
                + "X-Timestamp:" + dateString() + "Z\r\n"
                + "Path:ssml\r\n\r\n" + ssml;

        WebSocketListener listener = new WebSocketListener() {
            @Override
            public void onOpen(WebSocket webSocket, Response response) {
                wsRef[0] = webSocket;
                webSocket.send(configMsg);
                webSocket.send(ssmlMsg);
            }

            @Override
            public void onMessage(WebSocket webSocket, String text) {
                if (text != null && text.contains("Path:turn.end")) {
                    turnEnded.set(true);
                    synchronized (fileLock) {
                        try {
                            if (fosRef[0] != null) {
                                fosRef[0].flush();
                                fosRef[0].close();
                                fosRef[0] = null;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    try {
                        webSocket.close(1000, "done");
                    } catch (Throwable ignored) {
                    }
                    done.countDown();
                }
            }

            @Override
            public void onMessage(WebSocket webSocket, ByteString bytes) {
                byte[] data = bytes.toByteArray();
                if (data.length < 2) return;
                int headerLen = ((data[0] & 0xff) << 8) | (data[1] & 0xff);
                int payloadStart = headerLen + 2;
                if (payloadStart > data.length) return;
                String header = new String(data, 0, Math.min(headerLen, data.length), StandardCharsets.UTF_8);
                if (!header.contains("Path:audio")) return;
                int len = data.length - payloadStart;
                if (len <= 0) return;
                synchronized (fileLock) {
                    try {
                        if (fosRef[0] == null) fosRef[0] = new FileOutputStream(tmp);
                        fosRef[0].write(data, payloadStart, len);
                        audioBytes[0] += len;
                    } catch (Throwable t) {
                        failed.set(true);
                        done.countDown();
                    }
                }
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                try {
                    webSocket.close(1000, null);
                } catch (Throwable ignored) {
                }
            }

            @Override
            public void onClosed(WebSocket webSocket, int code, String reason) {
                synchronized (fileLock) {
                    try {
                        if (fosRef[0] != null) {
                            fosRef[0].close();
                            fosRef[0] = null;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (!turnEnded.get()) failed.set(true);
                done.countDown();
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                synchronized (fileLock) {
                    try {
                        if (fosRef[0] != null) {
                            fosRef[0].close();
                            fosRef[0] = null;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                failed.set(true);
                done.countDown();
            }
        };
        WebSocket ws = null;
        boolean ok = false;
        try {
            ws = CLIENT.newWebSocket(req, listener);
            boolean finished = done.await(6500, TimeUnit.MILLISECONDS);
            if (finished && turnEnded.get() && !failed.get() && audioBytes[0] > 512 && tmp.exists()) {
                if (outFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    outFile.delete();
                }
                ok = tmp.renameTo(outFile);
                if (!ok) {
                    // 有些文件系统 rename 不能覆盖，退回复制
                    try (java.io.FileInputStream in = new java.io.FileInputStream(tmp);
                         FileOutputStream out = new FileOutputStream(outFile)) {
                        byte[] b = new byte[16384];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                        out.flush();
                        ok = outFile.length() > 512;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                if (ws != null) ws.cancel();
            } catch (Throwable ignored) {
            }
            synchronized (fileLock) {
                try {
                    if (fosRef[0] != null) {
                        fosRef[0].close();
                        fosRef[0] = null;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            } else {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
        return ok;
    }

    public static String tokenSelfTest() {
        return generateSecMsGecV2(1797571000.0);
    }
}