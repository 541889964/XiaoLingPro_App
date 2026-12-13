package com.xiaoling.pro;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Movie;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 把 GIF 动图编码成 H.264 MP4。
 * 纯系统能力（Movie 解码帧 + MediaCodec 编码 + MediaMuxer 封装），不依赖 ffmpeg。
 * 任何一步失败都抛出异常，由调用方兜底回退保存原 GIF。
 */
public final class GifToVideo {

    private static final String MIME = "video/avc";
    private static final int FPS = 12;
    private static final int MAX_DIM = 1080;
    private static final int MAX_FRAMES = 60;

    private GifToVideo() {
    }

    public static boolean looksLikeGif(byte[] b) {
        if (b == null || b.length < 6) return false;
        return (b[0] == 'G' && b[1] == 'I' && b[2] == 'F');
    }

    /** 已是 MP4 / WEBM 视频头，直接当视频保存，无需转码 */
    public static boolean looksLikeVideo(byte[] b) {
        if (b == null || b.length < 12) return false;
        // ftyp at offset 4
        return b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
    }

    /**
     * 把 GIF 字节编码成 mp4 文件，写到 cacheDir 下返回。
     * @throws Exception 解码 / 编码任一步失败
     */
    public static File convert(File gifFile, File outMp4) throws Exception {
        byte[] bytes = readAll(gifFile);
        Movie movie = Movie.decodeByteArray(bytes, 0, bytes.length);
        if (movie == null || movie.width() <= 0 || movie.height() <= 0) {
            throw new Exception("GIF 解码失败");
        }

        int srcW = movie.width();
        int srcH = movie.height();
        int[] size = fitSize(srcW, srcH, MAX_DIM);
        int w = size[0];
        int h = size[1];

        long duration = movie.duration();
        if (duration <= 0) duration = 1000;
        int frames = (int) Math.min(MAX_FRAMES, Math.max(1, duration * FPS / 1000));

        MediaCodec codec = MediaCodec.createEncoderByType(MIME);
        MediaFormat format = MediaFormat.createVideoFormat(MIME, w, h);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, w * h * 3 / 2);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();

        MediaMuxer muxer = new MediaMuxer(outMp4.getAbsolutePath(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int trackIndex = -1;

        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int[] pixels = new int[w * h];

        try {
            for (int f = 0; f < frames; f++) {
                movie.setTime((int) (f * 1000L / FPS));
                canvas.drawColor(Color.BLACK);
                movie.draw(canvas, 0, 0);
                bmp.getPixels(pixels, 0, w, 0, 0, w, h);
                long ptsUs = f * 1_000_000L / FPS;
                feedFrame(codec, pixels, w, h, ptsUs, f == frames - 1);
                trackIndex = drainEncoder(codec, muxer, trackIndex);
            }
            // 刷出编码器尾部缓存
            feedEos(codec);
            drainEncoder(codec, muxer, trackIndex);
            muxer.stop();
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            try { muxer.release(); } catch (Exception ignored) {}
            bmp.recycle();
        }
        return outMp4;
    }

    /** 喂一帧 NV12/YUV 数据到编码器 */
    private static void feedFrame(MediaCodec codec, int[] pixels, int w, int h,
                                  long ptsUs, boolean last) {
        int frameSize = w * h;
        int uvSize = frameSize / 4;
        byte[] yuv = new byte[frameSize + uvSize * 2];
        // Y
        for (int i = 0; i < frameSize; i++) {
            int p = pixels[i];
            int r = (p >> 16) & 0xFF;
            int g = (p >> 8) & 0xFF;
            int b = p & 0xFF;
            yuv[i] = (byte) (0.299 * r + 0.587 * g + 0.114 * b);
        }
        // NV12 交错 UV（每 2x2 块取一次）
        int uv = frameSize;
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int p = pixels[y * w + x];
                int r = (p >> 16) & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = p & 0xFF;
                yuv[uv++] = (byte) (128 - 0.169 * r - 0.331 * g + 0.5 * b); // U
                yuv[uv++] = (byte) (128 + 0.5 * r - 0.419 * g - 0.081 * b); // V
            }
        }

        int inIndex = codec.dequeueInputBuffer(10_000);
        if (inIndex < 0) return;
        ByteBuffer buf = codec.getInputBuffer(inIndex);
        buf.clear();
        buf.put(yuv);
        codec.queueInputBuffer(inIndex, 0, yuv.length, ptsUs,
                last ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
    }

    private static void feedEos(MediaCodec codec) {
        int inIndex = codec.dequeueInputBuffer(10_000);
        if (inIndex >= 0) {
            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        }
    }

    /** 取编码器输出，封装进 muxer；返回 trackIndex */
    private static int drainEncoder(MediaCodec codec, MediaMuxer muxer, int trackIndex) {
        boolean started = trackIndex >= 0;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int outIndex = codec.dequeueOutputBuffer(info, 10_000);
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) break;
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                trackIndex = muxer.addTrack(codec.getOutputFormat());
                muxer.start();
                started = true;
                continue;
            }
            if (outIndex < 0) continue;
            ByteBuffer out = codec.getOutputBuffer(outIndex);
            if (out == null) continue;
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                codec.releaseOutputBuffer(outIndex, false);
                continue;
            }
            if (info.size > 0 && started) {
                muxer.writeSampleData(trackIndex, out, info);
            }
            codec.releaseOutputBuffer(outIndex, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
        }
        return trackIndex;
    }

    private static int[] fitSize(int w, int h, int maxDim) {
        if (w > maxDim || h > maxDim) {
            float scale = Math.min((float) maxDim / w, (float) maxDim / h);
            w = Math.max(2, Math.round(w * scale));
            h = Math.max(2, Math.round(h * scale));
        }
        // 编码器要求偶数边长
        if (w % 2 != 0) w--;
        if (h % 2 != 0) h--;
        return new int[]{w, h};
    }

    private static byte[] readAll(File f) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        java.io.FileInputStream fis = new java.io.FileInputStream(f);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
        } finally {
            try { fis.close(); } catch (Exception ignored) {}
        }
        return bos.toByteArray();
    }
}
