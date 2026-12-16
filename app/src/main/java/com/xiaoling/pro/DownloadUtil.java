package com.xiaoling.pro;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 下载器：OkHttp 流式下载 + 带防盗链头。
 * 不用 DownloadManager —— 抖音直链会被它丢掉 Referer，下下来的文件经常是 0 字节或者打不开。
 */
public class DownloadUtil {

    public interface Callback {
        void onDone(String path);

        void onError(String msg);
    }

    private static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36";
    private static final OkHttpClient CLIENT = new OkHttpClient();

    /** 后台线程下载到「下载/XiaoLingPro」目录，回调已切回主线程 */
    public static void download(final Context ctx, final String url, final String fileName,
                                final String mime, final Callback cb) {
        download(ctx, url, fileName, mime, null, cb);
    }

    /** 带 Referer 的重载：蓝奏这类防盗链的站要带上它 */
    public static void download(final Context ctx, final String url, final String fileName,
                                final String mime, final String referer, final Callback cb) {
        final DownloadCenter.Task task = DownloadCenter.begin(ctx, fileName);
        new Thread(() -> {
            try {
                String savedPath = doDownload(ctx, url, fileName, mime, task, referer);
                DownloadCenter.finish(task, savedPath);
                if (cb != null) cb.onDone(savedPath);
            } catch (Exception e) {
                String msg = e.getMessage() == null ? "下载失败" : e.getMessage();
                DownloadCenter.fail(task, msg);
                if (cb != null) cb.onError(msg);
            }
        }).start();
    }

    /** 把一段文本（歌词 .lrc / 歌单 .m3u8）写进「下载/XiaoLingPro」，不联网 */
    public static void saveText(final Context ctx, final String fileName, final String text) {
        saveText(ctx, fileName, text, null, null);
    }

    public static void saveText(final Context ctx, final String fileName, final String text,
                                final java.util.function.Consumer<String> onDone) {
        saveText(ctx, fileName, text, onDone, null);
    }

    public static void saveText(final Context ctx, final String fileName, final String text,
                                final java.util.function.Consumer<String> onDone,
                                final java.util.function.Consumer<String> onError) {
        final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            try {
                byte[] data = text.getBytes("UTF-8");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/XiaoLingPro");
                    Uri target = ctx.getContentResolver()
                            .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (target == null) throw new Exception("创建文件失败");
                    OutputStream os = ctx.getContentResolver().openOutputStream(target);
                    if (os == null) throw new Exception("无法写入文件");
                    os.write(data);
                    os.flush();
                    os.close();
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
                    if (!dir.exists() && !dir.mkdirs()) throw new Exception("建文件夹失败");
                    FileOutputStream fos = new FileOutputStream(new File(dir, fileName));
                    fos.write(data);
                    fos.flush();
                    fos.close();
                }
                ui.post(() -> {
                    if (onDone != null) {
                        onDone.accept(fileName);
                    } else {
                        Toast.makeText(ctx, "已保存：下载/XiaoLingPro/" + fileName,
                                Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "写入失败" : e.getMessage();
                ui.post(() -> {
                    if (onError != null) {
                        onError.accept(msg);
                    } else {
                        Toast.makeText(ctx, "保存失败：" + msg, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }

    /** 下载成字节数组（不落 Downloads），供转码前先拿到原始内容判断类型 */
    public static byte[] downloadBytes(String url) throws Exception {
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Referer", "https://www.douyin.com/")
                .build();
        Response resp = CLIENT.newCall(req).execute();
        try {
            if (!resp.isSuccessful()) throw new Exception("服务器返回 " + resp.code());
            ResponseBody body = resp.body();
            if (body == null) throw new Exception("响应为空");
            return body.bytes();
        } finally {
            resp.close();
        }
    }

    /** 把已有本地文件写入「下载/XiaoLingPro」，返回展示路径 */
    public static String saveFile(Context ctx, File src, String displayName, String mime) throws Exception {
        byte[] data = readAll(src);
        return saveBytes(ctx, data, displayName, mime);
    }

    /** 把字节写入「下载/XiaoLingPro」，返回展示路径 */
    public static String saveBytes(Context ctx, byte[] data, String displayName, String mime) throws Exception {
        if (data == null || data.length == 0) throw new Exception("内容为空");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/XiaoLingPro");
            Uri target = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (target == null) throw new Exception("创建文件失败");
            OutputStream os = ctx.getContentResolver().openOutputStream(target);
            if (os == null) throw new Exception("无法写入文件");
            try {
                os.write(data);
                os.flush();
            } finally {
                try { os.close(); } catch (Exception ignored) {}
            }
            return "下载/XiaoLingPro/" + displayName;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("创建目录失败");
            File out = new File(dir, displayName);
            FileOutputStream fos = new FileOutputStream(out);
            try {
                fos.write(data);
                fos.flush();
            } finally {
                try { fos.close(); } catch (Exception ignored) {}
            }
            return out.getAbsolutePath();
        }
    }

    private static byte[] readAll(File f) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        FileInputStream fis = new FileInputStream(f);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
        } finally {
            try { fis.close(); } catch (Exception ignored) {}
        }
        return bos.toByteArray();
    }

    private static String doDownload(Context ctx, String url, String fileName, String mime) throws Exception {
        return doDownload(ctx, url, fileName, mime, (DownloadCenter.Task) null, null);
    }

    private static String doDownload(Context ctx, String url, String fileName, String mime,
                                     DownloadCenter.Task task) throws Exception {
        return doDownload(ctx, url, fileName, mime, task, null);
    }

    private static String doDownload(Context ctx, String url, String fileName, String mime,
                                     DownloadCenter.Task task, String referer) throws Exception {
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", referer == null ? UA : Src.UA)
                .header("Referer", referer == null ? "https://www.douyin.com/" : referer)
                .build();

        Response resp = CLIENT.newCall(req).execute();
        if (!resp.isSuccessful()) {
            resp.close();
            throw new Exception("服务器返回 " + resp.code());
        }
        ResponseBody body = resp.body();
        if (body == null) {
            resp.close();
            throw new Exception("响应为空");
        }

        OutputStream os;
        String displayPath;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/XiaoLingPro");
            Uri target = ctx.getContentResolver()
                    .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (target == null) throw new Exception("创建文件失败");
            os = ctx.getContentResolver().openOutputStream(target);
            displayPath = "下载/XiaoLingPro/" + fileName;
            if (task != null) {
                task.uri = target.toString();
                task.mime = mime;
            }
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("创建目录失败");
            File out = new File(dir, fileName);
            os = new FileOutputStream(out);
            displayPath = out.getAbsolutePath();
            if (task != null) {
                task.uri = Uri.fromFile(out).toString();
                task.mime = mime;
            }
        }

        InputStream is = body.byteStream();
        byte[] buffer = new byte[256 * 1024];
        int len;
        long total = 0;
        // 服务端偶尔不给 Content-Length，这时显示不确定进度
        long expect = body.contentLength();
        long lastPost = 0;
        try {
            while ((len = is.read(buffer)) != -1) {
                os.write(buffer, 0, len);
                total += len;
                long now = System.currentTimeMillis();
                if (task != null && now - lastPost > 200) {
                    lastPost = now;
                    DownloadCenter.progress(task, total, expect > 0 ? expect : 0);
                }
            }
            os.flush();
        } finally {
            try {
                os.close();
            } catch (Exception ignored) {
            }
            is.close();
            resp.close();
        }

        if (total <= 0) throw new Exception("下载内容为空，链接可能已过期");
        return displayPath;
    }
}