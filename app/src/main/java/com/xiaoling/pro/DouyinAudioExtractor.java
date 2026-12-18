package com.xiaoling.pro;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;

/**
 * 抖音「只保存背景音乐」兜底：分享页没有独立配乐直链时，
 * 下载视频后把其中的音频轨无损抽出来封装成 .m4a 保存到下载目录。
 */
public final class DouyinAudioExtractor {

    public interface Callback {
        void onStage(String stage);
        void onDone(String path);
        void onError(String msg);
    }

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private DouyinAudioExtractor() {}

    public static boolean canUse(String videoUrl) {
        return videoUrl != null && (videoUrl.startsWith("http://") || videoUrl.startsWith("https://"));
    }

    public static void saveFromVideo(final Context ctx, final String rawVideoUrl,
                                     final String title, final Callback cb) {
        if (ctx == null || !canUse(rawVideoUrl)) {
            if (cb != null) MAIN.post(() -> cb.onError("这条内容没有可提取的背景音乐"));
            return;
        }
        final Context app = ctx.getApplicationContext();
        final String videoUrl = rawVideoUrl.trim().replace("/playwm/", "/play/").replace("playwm", "play");
        final String safeTitle = safeName(title);
        new Thread(() -> {
            File src = new File(app.getCacheDir(), "xl_bgm_src_" + System.currentTimeMillis() + ".mp4");
            File dst = new File(app.getCacheDir(), "xl_bgm_out_" + System.currentTimeMillis() + ".m4a");
            try {
                if (cb != null) MAIN.post(() -> cb.onStage("正在提取背景音乐音频…"));
                download(videoUrl, src);
                extractAudio(src, dst);
                String path = DownloadUtil.saveFile(app, dst, safeTitle + ".m4a", "audio/mp4");
                if (cb != null) MAIN.post(() -> cb.onDone(path));
            } catch (Exception e) {
                String msg = e.getMessage() == null ? "音频提取失败" : e.getMessage();
                if (cb != null) MAIN.post(() -> cb.onError(msg));
            } finally {
                try { if (src.exists()) src.delete(); } catch (Exception ignored) {}
                try { if (dst.exists()) dst.delete(); } catch (Exception ignored) {}
            }
        }, "xl-bgm-extract").start();
    }

    private static void download(String url, File out) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", "https://www.douyin.com/");
            int code = c.getResponseCode();
            if (code >= 400) throw new Exception("视频下载失败 " + code);
            long total = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out)) {
                byte[] buf = new byte[128 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 120L * 1024 * 1024) throw new Exception("视频太大，已放弃");
                    fo.write(buf, 0, n);
                }
            }
            if (total < 4096) throw new Exception("视频内容为空");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void extractAudio(File src, File dst) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(src.getAbsolutePath());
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
            if (track < 0 || fmt == null) throw new Exception("这条内容没有音轨");
            ex.selectTrack(track);
            int maxSize = 256 * 1024;
            try {
                int m = fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE);
                if (m > maxSize) maxSize = m;
            } catch (Exception ignored) {}
            mux = new MediaMuxer(dst.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int outTrack = mux.addTrack(fmt);
            mux.start();
            ByteBuffer buf = ByteBuffer.allocate(maxSize);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = ex.getSampleTime();
                info.flags = ex.getSampleFlags();
                mux.writeSampleData(outTrack, buf, info);
                ex.advance();
            }
            mux.stop();
        } finally {
            try { if (mux != null) mux.release(); } catch (Exception ignored) {}
            try { ex.release(); } catch (Exception ignored) {}
        }
        if (!dst.exists() || dst.length() < 1024) throw new Exception("提取到的音频为空");
    }

    private static String safeName(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.length() > 60) s = s.substring(0, 60).trim();
        return s.isEmpty() ? "抖音背景音乐" : s;
    }
}
