package com.xiaoling.pro;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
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
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    /** 停止某个下载任务：取消网络请求，后台线程会清理半成品并标记已停止 */
    public static void cancel(DownloadCenter.Task task) {
        DownloadCenter.cancel(task);
    }

    /** 后台线程下载到「下载/XiaoLingPro」目录，回调已切回主线程 */
    public static void download(final Context ctx, final String url, final String fileName,
                                final String mime, final Callback cb) {
        download(ctx, url, fileName, mime, null, cb);
    }

    /** 带 Referer 的重载：蓝奏这类防盗链的站要带上它 */
    public static void download(final Context ctx, final String url, final String fileName,
                                final String mime, final String referer, final Callback cb) {
        download(ctx, url, fileName, mime, referer, null, null, cb);
    }

    /** 网页内点下载时用：带上 WebView 的 Cookie / UA，文件同样进下载中心，可停止、可看历史、可删除 */
    public static void download(final Context ctx, final String url, final String fileName,
                                final String mime, final String referer, final String cookie,
                                final String ua, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        final DownloadCenter.Task task = DownloadCenter.begin(app, fileName);
        new Thread(() -> {
            boolean success = false;
            String savedPath = null;
            String msg = null;
            try {
                savedPath = doDownload(app, url, fileName, mime, task, referer, cookie, ua);
                success = true;
            } catch (Exception e) {
                if (task.isCancelled() || task.state == DownloadCenter.CANCELLED) {
                    msg = "已停止";
                } else {
                    msg = e.getMessage() == null || e.getMessage().isEmpty() ? "下载失败" : e.getMessage();
                }
            }
            if (success && !task.isCancelled()) {
                task.uri = task.uri == null ? "" : task.uri;
                DownloadCenter.finish(task, savedPath);
            } else if (task.isCancelled() || task.state == DownloadCenter.CANCELLED) {
                DownloadCenter.deletePartial(app, task);
                if (msg == null) msg = "已停止";
                DownloadCenter.cancel(app, task);
            } else {
                DownloadCenter.deletePartial(app, task);
                DownloadCenter.fail(task, msg);
            }
            final boolean ok = success && !task.isCancelled();
            final String path = savedPath;
            final String err = msg;
            UI.post(() -> {
                if (cb == null) return;
                try {
                    if (ok) cb.onDone(path);
                    else cb.onError(err == null ? "下载失败" : err);
                } catch (Exception ignored) {
                }
            });
        }, "xlp-download").start();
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

    private static String doDownload(Context ctx, String url, String fileName, String mime,
                                     DownloadCenter.Task task, String referer,
                                     String cookie, String uaOverride) throws Exception {
        if (task != null && task.isCancelled()) throw new IOException("已停止");
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", uaOverride != null && !uaOverride.isEmpty()
                        ? uaOverride : (referer == null ? UA : Src.UA))
                .header("Referer", referer == null ? "https://www.douyin.com/" : referer);
        if (cookie != null && !cookie.isEmpty()) rb.header("Cookie", cookie);
        Request req = rb.build();

        Call call = CLIENT.newCall(req);
        DownloadCenter.attachCall(task, call);
        Response resp = null;
        OutputStream os = null;
        InputStream is = null;
        Uri targetUri = null;
        File targetFile = null;
        try {
            resp = call.execute();
            if (task != null && task.isCancelled()) throw new IOException("已停止");
            if (!resp.isSuccessful()) {
                throw new Exception("服务器返回 " + resp.code());
            }
            ResponseBody body = resp.body();
            if (body == null) throw new Exception("响应为空");

            String displayPath;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/XiaoLingPro");
                targetUri = ctx.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (targetUri == null) throw new Exception("创建文件失败");
                if (task != null) {
                    task.uri = targetUri.toString();
                    task.mime = mime;
                }
                os = ctx.getContentResolver().openOutputStream(targetUri);
                if (os == null) throw new Exception("无法写入文件");
                displayPath = "下载/XiaoLingPro/" + fileName;
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
                if (!dir.exists() && !dir.mkdirs()) throw new Exception("创建目录失败");
                targetFile = new File(dir, fileName);
                os = new FileOutputStream(targetFile);
                displayPath = targetFile.getAbsolutePath();
                if (task != null) {
                    task.uri = Uri.fromFile(targetFile).toString();
                    task.mime = mime;
                }
            }

            is = body.byteStream();
            byte[] buffer = new byte[128 * 1024];
            int len;
            long total = 0;
            // 服务端偶尔不给 Content-Length，这时显示不确定进度
            long expect = body.contentLength();
            long lastPost = 0;
            while ((len = is.read(buffer)) != -1) {
                if (task != null && task.isCancelled()) throw new IOException("已停止");
                os.write(buffer, 0, len);
                total += len;
                long now = System.currentTimeMillis();
                if (task != null && now - lastPost > 200) {
                    lastPost = now;
                    DownloadCenter.progress(task, total, expect > 0 ? expect : 0);
                }
            }
            os.flush();
            if (task != null && task.isCancelled()) throw new IOException("已停止");
            if (total <= 0) throw new Exception("下载内容为空，链接可能已过期");
            if (task != null) {
                task.done = total;
                task.total = expect > 0 ? Math.max(expect, total) : total;
                task.path = displayPath;
                task.mime = mime;
            }
            return displayPath;
        } catch (Exception e) {
            // 失败/停止：立刻删掉刚建出来的半成品，下载列表里不留垃圾文件
            if (targetUri != null) {
                try { ctx.getContentResolver().delete(targetUri, null, null); } catch (Exception ignored) {}
                targetUri = null;
            }
            if (targetFile != null) {
                try { if (targetFile.exists()) targetFile.delete(); } catch (Exception ignored) {}
            }
            throw e;
        } finally {
            if (os != null) {
                try { os.close(); } catch (Exception ignored) {}
            }
            if (is != null) {
                try { is.close(); } catch (Exception ignored) {}
            }
            if (resp != null) {
                try { resp.close(); } catch (Exception ignored) {}
            }
        }
    }
}
