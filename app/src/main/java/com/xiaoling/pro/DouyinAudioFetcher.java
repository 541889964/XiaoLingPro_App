package com.xiaoling.pro;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 抖音视频音频轨「手术式」拉取：
 * 官方分享页只给视频 mp4，没有独立配乐直链。整段视频动辄 50~80MB，但真正的音轨只有 2~3MB。
 * 这里先按字节区间拿到 MP4 的 moov（轨道索引），解析出音频 track 的 stco/stsc/stsz 采样位置，
 * 再通过 HTTP 多区间 Range 只把音频采样块拉回来写进稀疏文件（未下载的视频区留空洞），
 * 后续交给 MediaExtractor 抽音轨或解码 PCM。拉取失败会自动回退到整段下载，保证成功率。
 */
public final class DouyinAudioFetcher {

    public interface Stage {
        void onStage(String stage);
    }

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final int RANGE_BATCH = 24;
    private static final int THREADS = 6;
    private static final long MERGE_GAP = 512L;
    private static final long HEAD_BYTES = 512L * 1024L;
    private static final long MAX_FILE = 600L * 1024L * 1024L;
    private static final long MAX_AUDIO_BYTES = 48L * 1024L * 1024L;

    private DouyinAudioFetcher() {}

    private static final class Probe {
        boolean range;
        long total;
        String finalUrl;

        Probe(boolean range, long total, String finalUrl) {
            this.range = range;
            this.total = total;
            this.finalUrl = finalUrl;
        }
    }

    private static final class Box {
        String type;
        int start;
        int dataStart;
        int end;

        Box(String type, int start, int dataStart, int end) {
            this.type = type;
            this.start = start;
            this.dataStart = dataStart;
            this.end = end;
        }
    }

    private static final class Part {
        long start;
        byte[] data;

        Part(long start, byte[] data) {
            this.start = start;
            this.data = data;
        }
    }

    /**
     * 拉取视频文件里的音频轨。返回 true 表示产出的是稀疏文件（只含音频采样），
     * false 表示回退成了完整视频下载。调用方在 MediaExtractor 读取失败时可再整段下载重试。
     */
    public static boolean fetch(String rawUrl, File out, Stage cb) throws Exception {
        if (out == null) throw new IOException("输出文件为空");
        String url = normalize(rawUrl);
        // 图集/长文章的 play_addr 常直接给 mp3/m4a 音频直链：跳过 MP4 探针，直接整段下载
        if (isDirectAudio(url)) {
            stage(cb, "正在下载背景音乐音频…");
            downloadFull(url, out, cb);
            return false;
        }
        Probe p = probe(url);
        if (p.range && p.total >= 1024L * 1024L) {
            try {
                stage(cb, "正在读取音频轨道信息…");
                if (fetchSparse(url, p, out, cb)) return true;
            } catch (Exception ignored) {
                try { if (out.exists()) out.delete(); } catch (Exception ignore2) {}
            }
        }
        downloadFull(url, out, cb);
        return false;
    }

    private static boolean isDirectAudio(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        if (u.endsWith(".mp4") || u.contains("douyinvod") || u.contains("video/tos")) return false;
        return u.endsWith(".mp3") || u.endsWith(".m4a") || u.endsWith(".aac")
                || u.endsWith(".wav") || u.endsWith(".flac") || u.endsWith(".ogg")
                || u.contains("/ies-music/") || u.contains("ies-music-hj");
    }

    /** 强制整段下载（稀疏文件读取失败时的兜底）。 */
    public static void fetchFull(String rawUrl, File out, Stage cb) throws Exception {
        downloadFull(normalize(rawUrl), out, cb);
    }

    private static String normalize(String rawUrl) throws IOException {
        if (rawUrl == null) throw new IOException("视频地址为空");
        String u = rawUrl.trim();
        if (!(u.startsWith("http://") || u.startsWith("https://"))) throw new IOException("视频地址无效");
        return u.replace("/playwm/", "/play/").replace("playwm", "play");
    }

    private static void stage(Stage cb, String s) {
        if (cb == null) return;
        try { cb.onStage(s); } catch (Exception ignored) {}
    }

    // ===================== 探测与整段下载 =====================

    private static Probe probe(String url) throws Exception {
        HttpURLConnection c = null;
        try {
            c = open(url, "bytes=0-1");
            int code = c.getResponseCode();
            String finalUrl = c.getURL() == null ? url : c.getURL().toString();
            String cr = c.getHeaderField("Content-Range");
            if (code == 206) {
                long total = parseTotalFromRange(cr);
                if (total > 0) return new Probe(true, total, finalUrl);
            }
            if (code == 200) {
                long len = parseLongSafe(c.getHeaderField("Content-Length"));
                return new Probe(false, len, finalUrl);
            }
            if (code == 416 && cr != null) {
                long total = parseTotalFromRange(cr);
                if (total > 0) return new Probe(true, total, finalUrl);
            }
            throw new IOException("视频地址返回 " + code);
        } finally {
            disconnect(c);
        }
    }

    private static void downloadFull(String url, File out, Stage cb) throws Exception {
        if (out.exists()) out.delete();
        HttpURLConnection c = null;
        InputStream in = null;
        FileOutputStream fo = null;
        boolean ok = false;
        try {
            c = open(url, null);
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("视频下载失败 " + code);
            long total = parseLongSafe(c.getHeaderField("Content-Length"));
            if (total <= 0) total = parseTotalFromRange(c.getHeaderField("Content-Range"));
            if (total > MAX_FILE) throw new IOException("视频太大，已放弃");
            in = c.getInputStream();
            fo = new FileOutputStream(out);
            byte[] buf = new byte[128 * 1024];
            long got = 0;
            long last = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                got += n;
                if (got > MAX_FILE) throw new IOException("视频太大，已放弃");
                fo.write(buf, 0, n);
                long now = System.currentTimeMillis();
                if (now - last >= 300L) {
                    last = now;
                    if (total > 0) {
                        int pct = (int) Math.min(99L, got * 100L / total);
                        stage(cb, "正在下载音视频数据 " + pct + "%");
                    } else {
                        stage(cb, "正在下载音视频数据 " + (got / 1024L / 1024L) + "MB");
                    }
                }
            }
            fo.flush();
            if (got < 4096) throw new IOException("下载到的文件为空");
            if (total > 0 && got < total) throw new IOException("下载不完整（" + got + "/" + total + "）");
            ok = true;
        } finally {
            try { if (fo != null) fo.close(); } catch (Exception ignored) {}
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            disconnect(c);
            if (!ok) {
                try { if (out.exists()) out.delete(); } catch (Exception ignored) {}
            }
        }
    }

    // ===================== 稀疏文件：只拉音频采样 =====================

    private static boolean fetchSparse(String original, Probe p, File out, Stage cb) throws Exception {
        final long total = p.total;
        if (total <= 0 || total > MAX_FILE) return false;
        final AtomicReference<String> baseUrl = new AtomicReference<>(p.finalUrl);
        RandomAccessFile raf = null;
        ExecutorService pool = null;
        boolean ok = false;
        try {
            if (out.exists()) out.delete();
            raf = new RandomAccessFile(out, "rw");
            raf.setLength(total);
            final RandomAccessFile rf = raf;

            int headLen = (int) Math.min(total, HEAD_BYTES);
            byte[] head = getSingle(baseUrl, 0, headLen - 1L, original);
            if (head == null || head.length < 16) throw new IOException("文件头读取失败");
            writeAt(rf, 0, head);

            byte[] moov = null;
            int moovSkip = 8;
            long pos = 0;
            while (pos + 8L <= total) {
                byte[] hdr;
                boolean fromHead = pos + 16L <= headLen;
                if (fromHead) {
                    hdr = Arrays.copyOfRange(head, (int) pos, (int) pos + 16);
                } else {
                    long wantEnd = Math.min(total - 1L, pos + 15L);
                    hdr = getSingle(baseUrl, pos, wantEnd, original);
                    if (hdr == null || hdr.length < 8) break;
                    writeAt(rf, pos, hdr);
                }
                long size = readU32(hdr, 0) & 0xFFFFFFFFL;
                int hsize = 8;
                if (size == 1L) {
                    if (hdr.length < 16) throw new IOException("box 头不完整");
                    size = readU64(hdr, 8);
                    hsize = 16;
                } else if (size == 0L) {
                    size = total - pos;
                }
                String type = fourcc(hdr, 4);
                if (size < hsize || pos + size > total) throw new IOException("MP4 box 结构异常");
                if ("moov".equals(type)) {
                    if (size > 32L * 1024L * 1024L) throw new IOException("moov 过大");
                    byte[] data;
                    if (pos + size <= headLen) {
                        data = Arrays.copyOfRange(head, (int) pos, (int) (pos + size));
                    } else {
                        data = getSingle(baseUrl, pos, pos + size - 1L, original);
                        if (data == null || data.length < size) throw new IOException("moov 读取不完整");
                        writeAt(rf, pos, data);
                    }
                    moov = data;
                    moovSkip = hsize;
                } else if (!"mdat".equals(type)) {
                    if (size <= 4L * 1024L * 1024L && pos + size > headLen) {
                        byte[] data = getSingle(baseUrl, pos, pos + size - 1L, original);
                        if (data != null && data.length > 0) writeAt(rf, pos, data);
                    }
                }
                pos += size;
            }
            if (moov == null) throw new IOException("MP4 里没找到 moov");

            List<long[]> ranges = parseAudioChunks(moov, moovSkip, total);
            if (ranges == null || ranges.isEmpty()) throw new IOException("没解析到音频采样");
            Collections.sort(ranges, new Comparator<long[]>() {
                @Override public int compare(long[] a, long[] b) {
                    return a[0] < b[0] ? -1 : (a[0] > b[0] ? 1 : 0);
                }
            });
            List<long[]> merged = new ArrayList<>();
            long[] cur = null;
            for (long[] r : ranges) {
                if (r == null || r[1] <= r[0]) continue;
                if (cur == null) {
                    cur = new long[]{r[0], r[1]};
                } else if (r[0] - cur[1] <= MERGE_GAP && r[0] >= cur[0]) {
                    if (r[1] > cur[1]) cur[1] = r[1];
                } else {
                    merged.add(cur);
                    cur = new long[]{r[0], r[1]};
                }
            }
            if (cur != null) merged.add(cur);
            if (merged.isEmpty()) throw new IOException("音频采样为空");

            long audioBytes = 0;
            for (long[] r : merged) audioBytes += (r[1] - r[0]);
            if (audioBytes <= 0 || audioBytes > MAX_AUDIO_BYTES || merged.size() > 40000) {
                throw new IOException("音频轨道过大，改用整段下载");
            }

            int batchCount = (merged.size() + RANGE_BATCH - 1) / RANGE_BATCH;
            pool = Executors.newFixedThreadPool(THREADS, new java.util.concurrent.ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "xl-audio-range");
                    t.setDaemon(true);
                    return t;
                }
            });
            CompletionService<List<Part>> cs = new ExecutorCompletionService<>(pool);
            for (int i = 0; i < merged.size(); i += RANGE_BATCH) {
                final List<long[]> batch = new ArrayList<>();
                for (int j = i; j < Math.min(merged.size(), i + RANGE_BATCH); j++) {
                    batch.add(merged.get(j));
                }
                cs.submit(() -> fetchBatch(baseUrl, batch, original));
            }

            final long totalAudio = audioBytes;
            long done = 0;
            long lastStage = 0;
            int finished = 0;
            for (int i = 0; i < batchCount; i++) {
                Future<List<Part>> f = cs.take();
                List<Part> parts = f.get();
                synchronized (rf) {
                    for (Part part : parts) {
                        writeAt(rf, part.start, part.data);
                        done += part.data.length;
                    }
                }
                finished++;
                long now = System.currentTimeMillis();
                if (now - lastStage >= 280L || finished == batchCount) {
                    lastStage = now;
                    int pct = (int) Math.min(99L, done * 100L / Math.max(1L, totalAudio));
                    stage(cb, "正在提取背景音乐 " + pct + "%");
                }
            }
            if (done <= 0) throw new IOException("音频数据为空");
            raf.close();
            raf = null;
            if (!out.exists() || out.length() < 4096) throw new IOException("音频临时文件为空");
            ok = true;
            return true;
        } finally {
            if (pool != null) {
                try { pool.shutdownNow(); } catch (Exception ignored) {}
            }
            try { if (raf != null) raf.close(); } catch (Exception ignored) {}
            if (!ok) {
                try { if (out.exists()) out.delete(); } catch (Exception ignored) {}
            }
        }
    }

    private static List<Part> fetchBatch(AtomicReference<String> baseUrl, List<long[]> batch,
                                         String original) throws Exception {
        if (batch.size() == 1) {
            long[] r = batch.get(0);
            byte[] data = getSingle(baseUrl, r[0], r[1] - 1L, original);
            List<Part> one = new ArrayList<>();
            one.add(new Part(r[0], data));
            return one;
        }
        StringBuilder spec = new StringBuilder();
        for (int i = 0; i < batch.size(); i++) {
            if (i > 0) spec.append(',');
            long[] r = batch.get(i);
            spec.append(r[0]).append('-').append(r[1] - 1L);
        }
        Exception last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            HttpURLConnection c = null;
            try {
                c = open(baseUrl.get(), "bytes=" + spec);
                int code = c.getResponseCode();
                if (code == 206) {
                    byte[] body = readAll(c.getInputStream(), 8 * 1024 * 1024);
                    List<Part> parts = parseMultipart(body);
                    Map<Long, byte[]> map = new HashMap<>();
                    for (Part part : parts) map.put(part.start, part.data);
                    List<Part> ordered = new ArrayList<>();
                    for (long[] r : batch) {
                        byte[] d = map.get(r[0]);
                        if (d == null || d.length != (int) (r[1] - r[0])) {
                            throw new IOException("分段响应缺块 " + r[0]);
                        }
                        ordered.add(new Part(r[0], d));
                    }
                    return ordered;
                }
                if (code == 401 || code == 403 || code == 416) {
                    refreshBase(original, baseUrl);
                    throw new IOException("直链已刷新（" + code + "）");
                }
                throw new IOException("分段下载返回 " + code);
            } catch (Exception e) {
                last = e;
                if (attempt < 3) {
                    try { Thread.sleep(220L); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("已中断");
                    }
                }
            } finally {
                disconnect(c);
            }
        }
        throw new IOException(last == null ? "分段下载失败" : last.getMessage());
    }

    private static byte[] getSingle(AtomicReference<String> baseUrl, long start, long end,
                                    String original) throws Exception {
        if (end < start) throw new IOException("字节区间无效");
        Exception last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            HttpURLConnection c = null;
            try {
                c = open(baseUrl.get(), "bytes=" + start + "-" + end);
                int code = c.getResponseCode();
                if (code == 200) throw new IOException("服务器不支持分段拉取");
                if (code == 206) {
                    long expect = end - start + 1L;
                    if (expect > 12L * 1024L * 1024L) throw new IOException("单段过大");
                    byte[] data = readAll(c.getInputStream(), (int) Math.max(expect + 64L, 1024L));
                    if (data.length != expect) {
                        throw new IOException("分段长度不对（" + data.length + "/" + expect + "）");
                    }
                    return data;
                }
                if (code == 401 || code == 403 || code == 416) {
                    refreshBase(original, baseUrl);
                    throw new IOException("直链已刷新（" + code + "）");
                }
                throw new IOException("分段请求返回 " + code);
            } catch (Exception e) {
                last = e;
                if (attempt < 3) {
                    try { Thread.sleep(200L); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("已中断");
                    }
                }
            } finally {
                disconnect(c);
            }
        }
        throw new IOException(last == null ? "分段读取失败" : last.getMessage());
    }

    private static void refreshBase(String original, AtomicReference<String> baseUrl) {
        try {
            Probe p = probe(original);
            if (p.finalUrl != null && !p.finalUrl.isEmpty()) baseUrl.set(p.finalUrl);
        } catch (Exception ignored) {}
    }

    // ===================== MP4 moov 解析 =====================

    private static List<long[]> parseAudioChunks(byte[] moov, int skip, long total) throws Exception {
        List<Box> top = children(moov, skip, moov.length);
        for (Box trak : top) {
            if (!"trak".equals(trak.type)) continue;
            Box mdia = child(moov, trak, "mdia");
            if (mdia == null) continue;
            Box hdlr = child(moov, mdia, "hdlr");
            if (hdlr == null || hdlr.dataStart + 12 > hdlr.end) continue;
            if (moov[hdlr.dataStart + 8] != 's' || moov[hdlr.dataStart + 9] != 'o'
                    || moov[hdlr.dataStart + 10] != 'u' || moov[hdlr.dataStart + 11] != 'n') continue;
            Box minf = child(moov, mdia, "minf");
            if (minf == null) continue;
            Box stbl = child(moov, minf, "stbl");
            if (stbl == null) continue;
            Box stsc = child(moov, stbl, "stsc");
            Box stsz = child(moov, stbl, "stsz");
            Box stco = child(moov, stbl, "stco");
            Box co64 = child(moov, stbl, "co64");
            if (stsc == null || stsz == null || (stco == null && co64 == null)) continue;

            int p = stsc.dataStart;
            if (p + 8 > stsc.end) continue;
            int scCount = (int) (readU32(moov, p + 4) & 0xFFFFFFFFL);
            p += 8;
            if (scCount <= 0 || p + scCount * 12 > stsc.end) continue;
            int[][] sc = new int[scCount][3];
            for (int i = 0; i < scCount; i++) {
                sc[i][0] = (int) (readU32(moov, p) & 0xFFFFFFFFL);
                sc[i][1] = (int) (readU32(moov, p + 4) & 0xFFFFFFFFL);
                sc[i][2] = (int) (readU32(moov, p + 8) & 0xFFFFFFFFL);
                p += 12;
            }

            p = stsz.dataStart;
            if (p + 12 > stsz.end) continue;
            long fixedSize = readU32(moov, p + 4) & 0xFFFFFFFFL;
            long sampleCountL = readU32(moov, p + 8) & 0xFFFFFFFFL;
            if (sampleCountL <= 0 || sampleCountL > 50_000_000L) continue;
            int sampleCount = (int) sampleCountL;
            p += 12;
            int[] sizes = new int[sampleCount];
            if (fixedSize > 0) {
                for (int i = 0; i < sampleCount; i++) sizes[i] = (int) fixedSize;
            } else {
                if ((long) p + (long) sampleCount * 4L > stsz.end) continue;
                for (int i = 0; i < sampleCount; i++) {
                    sizes[i] = (int) (readU32(moov, p) & 0xFFFFFFFFL);
                    p += 4;
                }
            }

            long[] offsets;
            if (stco != null) {
                p = stco.dataStart;
                if (p + 8 > stco.end) continue;
                int n = (int) (readU32(moov, p + 4) & 0xFFFFFFFFL);
                p += 8;
                if (n <= 0 || (long) p + (long) n * 4L > stco.end) continue;
                offsets = new long[n];
                for (int i = 0; i < n; i++) {
                    offsets[i] = readU32(moov, p) & 0xFFFFFFFFL;
                    p += 4;
                }
            } else {
                p = co64.dataStart;
                if (p + 8 > co64.end) continue;
                int n = (int) (readU32(moov, p + 4) & 0xFFFFFFFFL);
                p += 8;
                if (n <= 0 || (long) p + (long) n * 8L > co64.end) continue;
                offsets = new long[n];
                for (int i = 0; i < n; i++) {
                    offsets[i] = readU64(moov, p);
                    p += 8;
                }
            }

            List<long[]> ranges = new ArrayList<>();
            int sampleIdx = 0;
            int scIdx = 0;
            for (int ci = 1; ci <= offsets.length; ci++) {
                while (scIdx + 1 < sc.length && sc[scIdx + 1][0] <= ci) scIdx++;
                int spc = Math.max(0, sc[scIdx][1]);
                long chunkSize = 0;
                for (int k = 0; k < spc && sampleIdx < sampleCount; k++) {
                    chunkSize += sizes[sampleIdx++];
                }
                if (chunkSize <= 0) continue;
                long start = offsets[ci - 1];
                long end = start + chunkSize;
                if (start < 0 || end > total || end <= start) throw new IOException("音频采样位置超出文件");
                ranges.add(new long[]{start, end});
            }
            return ranges;
        }
        return null;
    }

    private static List<Box> children(byte[] b, int start, int end) {
        List<Box> out = new ArrayList<>();
        int p = start;
        while (p + 8 <= end) {
            long size = readU32(b, p) & 0xFFFFFFFFL;
            int hsize = 8;
            if (size == 1L) {
                if (p + 16 > end) break;
                size = readU64(b, p + 8);
                hsize = 16;
            } else if (size == 0L) {
                size = end - p;
            }
            if (size < hsize || p + size > end) break;
            String type = fourcc(b, p + 4);
            out.add(new Box(type, p, p + hsize, (int) (p + size)));
            p += (int) size;
        }
        return out;
    }

    private static Box child(byte[] b, Box parent, String type) {
        for (Box x : children(b, parent.dataStart, parent.end)) {
            if (type.equals(x.type)) return x;
        }
        return null;
    }

    // ===================== 多区间 multipart 解析 =====================

    private static List<Part> parseMultipart(byte[] body) throws Exception {
        int len = body.length;
        int pos = 0;
        while (pos < len && (body[pos] == '\r' || body[pos] == '\n')) pos++;
        if (pos + 2 >= len) throw new IOException("分段响应为空");
        int lineEnd = indexOfCrLf(body, pos);
        if (lineEnd < 0) throw new IOException("分段响应格式异常");
        if (body[pos] != '-' || body[pos + 1] != '-') throw new IOException("不是 multipart 分段响应");
        byte[] boundary = Arrays.copyOfRange(body, pos, lineEnd);
        pos = lineEnd + 2;

        List<Part> parts = new ArrayList<>();
        byte[] sep = new byte[]{'\r', '\n', '\r', '\n'};
        while (pos < len) {
            int hEnd = indexOf(body, sep, pos);
            if (hEnd < 0) break;
            long[] cr = parseContentRange(body, pos, hEnd);
            if (cr == null) throw new IOException("分段响应缺少 Content-Range");
            long start = cr[0];
            long end = cr[1];
            long dataLen = end - start + 1L;
            int dataStart = hEnd + 4;
            if (dataLen < 0 || dataLen > 20L * 1024L * 1024L || dataStart + dataLen > len) {
                throw new IOException("分段响应长度异常");
            }
            parts.add(new Part(start, Arrays.copyOfRange(body, dataStart, dataStart + (int) dataLen)));
            pos = dataStart + (int) dataLen;
            if (pos + 2 <= len && body[pos] == '\r' && body[pos + 1] == '\n') pos += 2;
            if (pos + boundary.length <= len && regionMatches(body, pos, boundary)) {
                pos += boundary.length;
                if (pos + 2 <= len && body[pos] == '-' && body[pos + 1] == '-') break;
                while (pos < len && (body[pos] == '\r' || body[pos] == '\n')) pos++;
            } else {
                int nb = indexOf(body, boundary, pos);
                if (nb < 0) break;
                pos = nb + boundary.length;
                if (pos + 2 <= len && body[pos] == '-' && body[pos + 1] == '-') break;
                while (pos < len && (body[pos] == '\r' || body[pos] == '\n')) pos++;
            }
        }
        return parts;
    }

    private static long[] parseContentRange(byte[] b, int start, int end) {
        String h = new String(b, start, end - start, java.nio.charset.StandardCharsets.ISO_8859_1);
        int idx = h.toLowerCase(Locale.ROOT).indexOf("content-range:");
        if (idx < 0) return null;
        int bytesAt = h.toLowerCase(Locale.ROOT).indexOf("bytes", idx);
        if (bytesAt < 0) return null;
        int i = bytesAt + 5;
        while (i < h.length() && (h.charAt(i) == ' ' || h.charAt(i) == '\t')) i++;
        int dash = h.indexOf('-', i);
        if (dash < 0) return null;
        int slash = h.indexOf('/', dash);
        if (slash < 0) return null;
        try {
            long a = Long.parseLong(h.substring(i, dash).trim());
            long z = Long.parseLong(h.substring(dash + 1, slash).trim());
            return new long[]{a, z};
        } catch (Exception e) {
            return null;
        }
    }

    private static int indexOfCrLf(byte[] b, int from) {
        for (int i = from; i + 1 < b.length; i++) {
            if (b[i] == '\r' && b[i + 1] == '\n') return i;
        }
        return -1;
    }

    private static int indexOf(byte[] b, byte[] pat, int from) {
        if (pat.length == 0) return from;
        outer:
        for (int i = Math.max(0, from); i + pat.length <= b.length; i++) {
            for (int j = 0; j < pat.length; j++) {
                if (b[i + j] != pat[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static boolean regionMatches(byte[] b, int pos, byte[] pat) {
        if (pos < 0 || pos + pat.length > b.length) return false;
        for (int i = 0; i < pat.length; i++) {
            if (b[pos + i] != pat[i]) return false;
        }
        return true;
    }

    // ===================== 小工具 =====================

    private static HttpURLConnection open(String url, String range) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(12000);
        c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Referer", "https://www.douyin.com/");
        c.setRequestProperty("Accept-Encoding", "identity");
        if (range != null) c.setRequestProperty("Range", range);
        return c;
    }

    private static void disconnect(HttpURLConnection c) {
        if (c == null) return;
        try { c.disconnect(); } catch (Exception ignored) {}
    }

    private static byte[] readAll(InputStream in, int limit) throws Exception {
        if (in == null) throw new IOException("响应内容为空");
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (bo.size() + n > limit) throw new IOException("响应数据过大");
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }

    private static synchronized void writeAt(RandomAccessFile raf, long pos, byte[] data) throws Exception {
        if (data == null || data.length == 0) return;
        raf.seek(pos);
        raf.write(data);
    }

    private static String fourcc(byte[] b, int off) {
        if (off < 0 || off + 4 > b.length) return "";
        char[] c = new char[4];
        for (int i = 0; i < 4; i++) c[i] = (char) (b[off + i] & 0xFF);
        return new String(c);
    }

    private static long readU32(byte[] b, int off) {
        if (off < 0 || off + 4 > b.length) return 0;
        return ((long) (b[off] & 0xFF) << 24)
                | ((long) (b[off + 1] & 0xFF) << 16)
                | ((long) (b[off + 2] & 0xFF) << 8)
                | (long) (b[off + 3] & 0xFF);
    }

    private static long readU64(byte[] b, int off) {
        if (off < 0 || off + 8 > b.length) return 0;
        return (readU32(b, off) << 32) | (readU32(b, off + 4) & 0xFFFFFFFFL);
    }

    private static long parseLongSafe(String s) {
        if (s == null) return 0;
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0; }
    }

    private static long parseTotalFromRange(String cr) {
        if (cr == null) return 0;
        int slash = cr.lastIndexOf('/');
        if (slash < 0) return 0;
        String t = cr.substring(slash + 1).trim();
        if ("*".equals(t)) return 0;
        return parseLongSafe(t);
    }
}