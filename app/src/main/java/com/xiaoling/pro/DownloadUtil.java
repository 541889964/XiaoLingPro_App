package com.xiaoling.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 下载器：OkHttp 流式下载 + 带防盗链头。
 * 不用 DownloadManager —— 抖音直链会被它丢掉 Referer，下下来的文件经常是 0 字节或者打不开。
 * 本次排错：
 *  - 最多同时下 3 个，其余排队（列表可见「排队中」），排队时也能立即停止；
 *  - 网络异常/5xx/下不完整自动重试 1 次；接收到长度少于 Content-Length 视为失败，不再把半截文件标成完成；
 *  - 文件名统一清洗（去路径/非法字符/控制字符），重名自动加 (1)，MediaStore 回读真实文件名；
 *  - MIME 按后缀兜底，不再把 "* / *" 写进 MediaStore 导致打不开/不能安装；
 *  - 失败或停止时先关流再删半成品，失败后清空 task.uri/path，避免残留指向已删文件；
 *  - 本地保存（图集/动图/歌词）也进下载中心，可查历史、可删文件；
 *  - 打开文件统一走 FileProvider/MediaStore 授权（带 ClipData），Android 8/9 也不会再抛 FileUriExposed。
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
            .retryOnConnectionFailure(true)
            .build();
    /** 同时最多 3 个真实下载，图集连点也不会一次开几十个线程把网络打崩 */
    private static final Semaphore QUEUE = new Semaphore(3, true);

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
        if (ctx == null) return;
        final Context app = appCtx(ctx);
        final String cleanUrl = url == null ? "" : url.trim();
        if (!(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://"))) {
            UI.post(() -> {
                if (cb == null) return;
                try { cb.onError("下载链接无效"); } catch (Exception ignored) {}
            });
            return;
        }
        String rawName = fileName == null || fileName.trim().isEmpty()
                ? guessFileName(cleanUrl, null, mime) : fileName;
        final String safeName = withExtension(rawName, mime);
        final String safeMime = mimeForName(safeName, mime);
        final DownloadCenter.Task task = DownloadCenter.begin(app, safeName);
        task.name = safeName;
        task.mime = safeMime;
        new Thread(() -> {
            boolean ok = false;
            String savedPath = null;
            Exception lastErr = null;
            boolean acquired = false;
            try {
                if (!task.isCancelled()) {
                    task.queued = true;
                    DownloadCenter.touch(task);
                    while (!task.isCancelled()) {
                        if (QUEUE.tryAcquire(120, TimeUnit.MILLISECONDS)) {
                            acquired = true;
                            break;
                        }
                    }
                    task.queued = false;
                    if (!task.isCancelled()) DownloadCenter.touch(task);
                }
                if (task.isCancelled()) throw new IOException("已停止");
                for (int attempt = 0; attempt < 2; attempt++) {
                    try {
                        savedPath = doDownload(app, cleanUrl, safeName, safeMime, task,
                                referer, cookie, ua);
                        ok = true;
                        break;
                    } catch (Exception e) {
                        lastErr = e;
                        if (task.isCancelled() || task.isRemoved()) throw e;
                        if (attempt == 0 && retryableError(e)) {
                            DownloadCenter.deletePartial(app, task);
                            DownloadCenter.progress(task, 0, 0);
                            if (!waitBeforeRetry(task, 500)) throw new IOException("已停止");
                            continue;
                        }
                        throw e;
                    }
                }
            } catch (Exception e) {
                lastErr = e;
            } finally {
                task.queued = false;
                if (acquired) QUEUE.release();
            }
            boolean cancelled = task.isCancelled() || task.isRemoved();
            String err = lastErr == null || lastErr.getMessage() == null
                    ? "" : lastErr.getMessage();
            if (err.isEmpty()) err = cancelled ? "已停止" : "下载失败";
            boolean finished = false;
            if (ok && !cancelled) {
                finished = DownloadCenter.finish(task, savedPath);
                if (!finished) {
                    // 完成瞬间刚好被取消/移除：finish 没落成 DONE，清掉刚下好的文件
                    cancelled = task.isCancelled() || task.isRemoved();
                    ok = false;
                }
            }
            if (!finished && task.isCancelled()) {
                DownloadCenter.deletePartial(app, task);
                if (!task.isRemoved()) DownloadCenter.cancel(app, task);
                ok = false;
            } else if (!finished) {
                DownloadCenter.deletePartial(app, task);
                DownloadCenter.fail(task, err);
                ok = false;
            }
            final boolean okFinal = ok && !task.isCancelled() && !task.isRemoved();
            final String pathFinal = savedPath;
            final String errFinal = err;
            UI.post(() -> {
                if (cb == null) return;
                try {
                    if (okFinal) cb.onDone(pathFinal);
                    else if (!task.isCancelled() && !task.isRemoved()) cb.onError(errFinal);
                } catch (Exception ignored) {
                }
            });
        }, "xlp-download").start();
    }

    private static boolean waitBeforeRetry(DownloadCenter.Task task, long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (task.isCancelled() || task.isRemoved()) return false;
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return !task.isCancelled() && !task.isRemoved();
    }

    private static boolean retryableError(Throwable e) {
        if (e == null) return false;
        String m = e.getMessage();
        if (m != null && m.contains("已停止")) return false;
        if (e instanceof IOException) return true;
        return m != null && (m.startsWith("服务器返回 5") || m.contains("服务器返回 408")
                || m.contains("服务器返回 429"));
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
        final Handler ui = new Handler(Looper.getMainLooper());
        final Context app = ctx == null ? null : appCtx(ctx);
        new Thread(() -> {
            try {
                if (app == null) throw new Exception("上下文为空");
                byte[] data = (text == null ? "" : text).getBytes("UTF-8");
                final String path = saveBytes(app, data, fileName, "text/plain");
                final String savedName = path == null ? fileName : nameFromPath(path);
                ui.post(() -> {
                    if (onDone != null) {
                        onDone.accept(savedName);
                    } else if (app != null) {
                        Toast.makeText(app, "已保存：" + path, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "写入失败" : e.getMessage();
                ui.post(() -> {
                    if (onError != null) {
                        onError.accept(msg);
                    } else if (app != null) {
                        Toast.makeText(app, "保存失败：" + msg, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "xlp-save-text").start();
    }

    /** 下载成字节数组（不落 Downloads），供转码前先拿到原始内容判断类型 */
    public static byte[] downloadBytes(String url) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", UA)
                    .header("Referer", "https://www.douyin.com/")
                    .header("Accept-Encoding", "identity")
                    .build();
            try (Response resp = CLIENT.newCall(req).execute()) {
                int code = resp.code();
                if (!resp.isSuccessful()) {
                    if (code == 408 || code == 429 || code >= 500) {
                        throw new IOException("服务器返回 " + code);
                    }
                    throw new Exception("服务器返回 " + code);
                }
                ResponseBody body = resp.body();
                if (body == null) throw new IOException("响应为空");
                return body.bytes();
            } catch (Exception e) {
                last = e;
                if (attempt == 0 && retryableError(e)) {
                    try { Thread.sleep(400); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    continue;
                }
                throw e;
            }
        }
        throw last == null ? new Exception("下载失败") : last;
    }

    /** 把已有本地文件写入「下载/XiaoLingPro」，返回展示路径（流式写入，不整包读进内存） */
    public static String saveFile(Context ctx, File src, String displayName, String mime) throws Exception {
        if (ctx == null) throw new Exception("上下文为空");
        if (src == null || !src.exists()) throw new Exception("源文件不存在");
        Context app = appCtx(ctx);
        String baseName = displayName == null || displayName.trim().isEmpty() ? src.getName() : displayName;
        String safeName = withExtension(baseName, mime);
        String safeMime = mimeForName(safeName, mime);
        Target target = null;
        boolean done = false;
        long written = 0;
        try (InputStream in = new FileInputStream(src)) {
            target = createTarget(app, safeName, safeMime);
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                target.os.write(buf, 0, n);
                written += n;
            }
            target.os.flush();
            closeQuietly(target.os);
            target.os = null;
            if (written <= 0) throw new Exception("内容为空");
            String path = target.displayPath();
            DownloadCenter.recordLocal(app, target.name, target.uriString(), path, safeMime, written);
            done = true;
            return path;
        } finally {
            if (!done && target != null) deleteTarget(app, target);
        }
    }

    /** 把字节写入「下载/XiaoLingPro」，返回展示路径，并进下载中心台账 */
    public static String saveBytes(Context ctx, byte[] data, String displayName, String mime) throws Exception {
        if (ctx == null) throw new Exception("上下文为空");
        if (data == null || data.length == 0) throw new Exception("内容为空");
        Context app = appCtx(ctx);
        String safeName = withExtension(displayName, mime);
        String safeMime = mimeForName(safeName, mime);
        Target target = null;
        boolean done = false;
        try {
            target = createTarget(app, safeName, safeMime);
            try {
                target.os.write(data);
                target.os.flush();
            } finally {
                closeQuietly(target.os);
                target.os = null;
            }
            String path = target.displayPath();
            DownloadCenter.recordLocal(app, target.name, target.uriString(), path, safeMime, data.length);
            done = true;
            return path;
        } finally {
            if (!done && target != null) deleteTarget(app, target);
        }
    }

    /** 打开下载好的文件：MediaStore / FileProvider + ClipData 授权，APK 可直接拉起安装 */
    public static boolean openTask(Context ctx, DownloadCenter.Task t) {
        if (ctx == null || t == null) return false;
        if (!DownloadCenter.fileExists(ctx, t)) {
            Toast.makeText(ctx, "文件已不存在（可能被清理或移走了）", Toast.LENGTH_SHORT).show();
            return false;
        }
        String name = t.name == null ? "" : t.name;
        String mime = mimeForName(name, t.mime);
        Uri uri = null;
        String u = t.uri == null ? "" : t.uri.trim();
        if (u.startsWith("content://")) {
            uri = Uri.parse(u);
            try {
                String providerType = ctx.getContentResolver().getType(uri);
                if ((t.mime == null || t.mime.isEmpty() || "*/*".equals(t.mime))
                        && providerType != null && !providerType.isEmpty()) {
                    mime = providerType;
                }
            } catch (Exception ignored) {
            }
        } else {
            File f = null;
            if (u.startsWith("file://")) {
                try { f = new File(Uri.parse(u).getPath()); } catch (Exception ignored) {}
            }
            if (f == null && t.path != null && t.path.startsWith("/")) {
                f = new File(t.path);
            }
            if (f == null && t.path != null && !t.path.isEmpty()) {
                try {
                    String rel = t.path.startsWith("下载/") ? t.path.substring(3) : t.path;
                    f = new File(Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS), rel);
                } catch (Exception ignored) {
                }
            }
            if (f == null || !f.exists()) {
                Toast.makeText(ctx, "文件已不存在（可能被清理或移走了）", Toast.LENGTH_SHORT).show();
                return false;
            }
            try {
                uri = FileProvider.getUriForFile(ctx,
                        ctx.getPackageName() + ".fileprovider", f);
            } catch (Exception e) {
                Toast.makeText(ctx, "无法授权打开这个文件：" + (e.getMessage() == null ? "" : e.getMessage()),
                        Toast.LENGTH_SHORT).show();
                return false;
            }
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                i.setClipData(ClipData.newRawUri("file", uri));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            Toast.makeText(ctx, "没有能打开这个文件的应用；文件在 "
                    + (t.path == null || t.path.isEmpty() ? "下载/XiaoLingPro" : t.path),
                    Toast.LENGTH_LONG).show();
            return false;
        }
    }

    /** 推断网页下载文件名：优先 Content-Disposition / ?fn= / URL 路径，并自动补后缀、清洗非法字符 */
    public static String guessFileName(String url, String contentDisposition, String mime) {
        String name = parseDisposition(contentDisposition);
        if (name.isEmpty() && url != null && !url.isEmpty()) {
            try {
                String fn = Uri.parse(url).getQueryParameter("fn");
                if (fn != null && !fn.trim().isEmpty()) name = fn.trim();
            } catch (Exception ignored) {
            }
        }
        if (name.isEmpty() && url != null && !url.isEmpty()) {
            try {
                String seg = Uri.parse(url).getLastPathSegment();
                if (seg != null && !seg.trim().isEmpty()) name = seg.trim();
            } catch (Exception ignored) {
            }
        }
        String safeMime = mimeForName(name, mime);
        String n = sanitizeName(name, "xiaoling_download");
        if (n.isEmpty()) n = "xiaoling_download";
        if (!hasExtension(n)) {
            String ext = extForMime(safeMime);
            if (!ext.isEmpty()) n = n + "." + ext;
        }
        return n;
    }

    private static String parseDisposition(String cd) {
        if (cd == null || cd.trim().isEmpty()) return "";
        try {
            Matcher m = Pattern.compile("filename\\*\\s*=\\s*([^;]+)", Pattern.CASE_INSENSITIVE).matcher(cd);
            if (m.find()) {
                String v = decodeHeader(m.group(1));
                String s = sanitizeName(v, "");
                if (!s.isEmpty()) return s;
            }
            m = Pattern.compile("filename\\s*=\\s*(?:\"([^\"]+)\"|([^;]+))", Pattern.CASE_INSENSITIVE).matcher(cd);
            if (m.find()) {
                String v = m.group(1) != null ? m.group(1) : m.group(2);
                String s = sanitizeName(decodeHeader(v), "");
                if (!s.isEmpty()) return s;
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String decodeHeader(String v) {
        if (v == null) return "";
        String s = v.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        s = s.replace("\"", "").trim();
        int q = s.indexOf("''");
        if (q >= 0) s = s.substring(q + 2);
        if (s.indexOf('%') >= 0) {
            try {
                s = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
            } catch (Exception e) {
                try { s = Uri.decode(s); } catch (Exception ignored) {}
            }
        }
        return s;
    }

    /** 清洗文件名：去路径、非法字符、控制字符、首尾点，限制长度且保留后缀 */
    public static String sanitizeName(String raw, String fallback) {
        String s = raw == null ? "" : raw.trim();
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        s = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        s = s.replaceAll("\\s+", " ").trim();
        while (s.startsWith(".")) s = s.substring(1);
        while (s.endsWith(".") || s.endsWith(" ")) {
            if (s.isEmpty()) break;
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty() || s.equals(".") || s.equals("..")) {
            s = fallback == null ? "" : fallback;
        }
        if (s.isEmpty()) return "";
        if (s.length() > 100) {
            int dot = s.lastIndexOf('.');
            String ext = (dot > 0 && s.length() - dot <= 12) ? s.substring(dot) : "";
            String base = ext.isEmpty() ? s : s.substring(0, dot);
            int maxBase = Math.max(1, 100 - ext.length());
            s = base.substring(0, Math.min(base.length(), maxBase)) + ext;
        }
        return s;
    }

    /** 没后缀时按 MIME 补一个；有后缀就只清洗 */
    public static String withExtension(String raw, String mime) {
        String s = sanitizeName(raw, "xiaoling_download");
        if (s.isEmpty()) s = "xiaoling_download";
        if (!hasExtension(s)) {
            String ext = extForMime(mimeForName(s, mime));
            if (!ext.isEmpty()) s = s + "." + ext;
        }
        return s;
    }

    private static boolean hasExtension(String name) {
        if (name == null) return false;
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1;
    }

    /** 按后缀优先推 MIME，其次用调用方给的，再兜底 octet-stream；绝不返回 "" 或 "* / *" */
    public static String mimeForName(String name, String fallback) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).trim();
        String m = "";
        if (n.endsWith(".apk")) m = "application/vnd.android.package-archive";
        else if (n.endsWith(".zip")) m = "application/zip";
        else if (n.endsWith(".rar")) m = "application/x-rar-compressed";
        else if (n.endsWith(".7z")) m = "application/x-7z-compressed";
        else if (n.endsWith(".mp4")) m = "video/mp4";
        else if (n.endsWith(".mkv")) m = "video/x-matroska";
        else if (n.endsWith(".webm")) m = "video/webm";
        else if (n.endsWith(".mov")) m = "video/quicktime";
        else if (n.endsWith(".mp3")) m = "audio/mpeg";
        else if (n.endsWith(".flac")) m = "audio/flac";
        else if (n.endsWith(".wav")) m = "audio/wav";
        else if (n.endsWith(".m4a")) m = "audio/mp4";
        else if (n.endsWith(".aac")) m = "audio/aac";
        else if (n.endsWith(".ogg")) m = "audio/ogg";
        else if (n.endsWith(".jpg") || n.endsWith(".jpeg")) m = "image/jpeg";
        else if (n.endsWith(".png")) m = "image/png";
        else if (n.endsWith(".gif")) m = "image/gif";
        else if (n.endsWith(".webp")) m = "image/webp";
        else if (n.endsWith(".bmp")) m = "image/bmp";
        else if (n.endsWith(".heic")) m = "image/heic";
        else if (n.endsWith(".pdf")) m = "application/pdf";
        else if (n.endsWith(".txt")) m = "text/plain";
        else if (n.endsWith(".lrc")) m = "text/plain";
        else if (n.endsWith(".m3u8")) m = "audio/x-mpegurl";
        else if (n.endsWith(".json")) m = "application/json";
        else if (n.endsWith(".xml")) m = "application/xml";
        else if (n.endsWith(".html") || n.endsWith(".htm")) m = "text/html";
        else if (n.endsWith(".doc")) m = "application/msword";
        else if (n.endsWith(".docx")) m = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        else if (n.endsWith(".xls")) m = "application/vnd.ms-excel";
        else if (n.endsWith(".xlsx")) m = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        else if (n.endsWith(".ppt")) m = "application/vnd.ms-powerpoint";
        else if (n.endsWith(".pptx")) m = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
        else if (n.endsWith(".epub")) m = "application/epub+zip";
        if (!m.isEmpty()) return m;
        if (fallback != null) {
            String f = fallback.trim().toLowerCase(Locale.ROOT);
            int semi = f.indexOf(';');
            if (semi >= 0) f = f.substring(0, semi).trim();
            if (!f.isEmpty() && !f.equals("*/*") && f.contains("/")) return f;
        }
        return "application/octet-stream";
    }

    public static String extForMime(String mime) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (m.contains("android.package-archive")) return "apk";
        if (m.contains("application/zip")) return "zip";
        if (m.equals("video/mp4")) return "mp4";
        if (m.contains("matroska")) return "mkv";
        if (m.equals("video/webm")) return "webm";
        if (m.equals("video/quicktime")) return "mov";
        if (m.contains("mpeg") && m.startsWith("audio")) return "mp3";
        if (m.contains("flac")) return "flac";
        if (m.contains("audio/wav")) return "wav";
        if (m.equals("audio/mp4")) return "m4a";
        if (m.contains("aac")) return "aac";
        if (m.contains("ogg")) return "ogg";
        if (m.contains("jpeg")) return "jpg";
        if (m.equals("image/png")) return "png";
        if (m.equals("image/gif")) return "gif";
        if (m.equals("image/webp")) return "webp";
        if (m.equals("application/pdf")) return "pdf";
        if (m.startsWith("text/plain")) return "txt";
        if (m.equals("application/json")) return "json";
        if (m.startsWith("text/html")) return "html";
        return "";
    }

    private static class Target {
        Uri uri;
        File file;
        OutputStream os;
        String name = "";
        boolean legacy = false;

        String uriString() {
            return uri == null ? "" : uri.toString();
        }

        String displayPath() {
            return legacy ? (file == null ? "" : file.getAbsolutePath()) : "下载/XiaoLingPro/" + name;
        }
    }

    private static Target createTarget(Context ctx, String rawName, String mime) throws Exception {
        String name = sanitizeName(rawName, "xiaoling_download");
        if (name.isEmpty()) name = "xiaoling_download";
        String safeMime = mimeForName(name, mime);
        Target out = new Target();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, safeMime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/XiaoLingPro/");
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("创建文件失败（存储不可用）");
            out.uri = uri;
            // 同名文件 MediaStore 会自动改名，回读真实文件名，列表/路径才显示得准
            String actual = null;
            Cursor c = null;
            try {
                c = ctx.getContentResolver().query(uri,
                        new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && c.moveToFirst()) actual = c.getString(0);
            } catch (Exception ignored) {
            } finally {
                if (c != null) {
                    try { c.close(); } catch (Exception ignored) {}
                }
            }
            if (actual != null && !actual.trim().isEmpty()) {
                String s = sanitizeName(actual, name);
                if (!s.isEmpty()) name = s;
            }
            out.name = name;
            OutputStream os = ctx.getContentResolver().openOutputStream(uri);
            if (os == null) {
                try { ctx.getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                throw new Exception("无法写入文件");
            }
            out.os = os;
            return out;
        }
        File dir = legacyDownloadDir(ctx);
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("创建下载目录失败");
        File f = uniqueFile(dir, name);
        out.name = f.getName();
        out.file = f;
        out.legacy = true;
        out.uri = Uri.fromFile(f);
        try {
            out.os = new FileOutputStream(f);
        } catch (Exception e) {
            try { if (f.exists()) f.delete(); } catch (Exception ignored) {}
            throw new Exception("无法写入文件：" + (e.getMessage() == null ? "没有存储权限" : e.getMessage()));
        }
        return out;
    }

    private static File legacyDownloadDir(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED) {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
            if (!dir.exists()) dir.mkdirs();
            if (dir.isDirectory() && dir.canWrite()) return dir;
        }
        // 没存储权限（Android 8/9 未授权时）落到应用自己的下载目录，不需要权限也不会写失败
        File base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (base == null) base = ctx.getFilesDir();
        File dir = new File(base, "XiaoLingPro");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 10000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }

    private static void deleteTarget(Context ctx, Target target) {
        if (target == null) return;
        if (target.os != null) {
            closeQuietly(target.os);
            target.os = null;
        }
        if (!target.legacy && target.uri != null && ctx != null) {
            try { ctx.getContentResolver().delete(target.uri, null, null); } catch (Exception ignored) {}
        }
        if (target.file != null) {
            try { if (target.file.exists()) target.file.delete(); } catch (Exception ignored) {}
        }
    }

    private static String doDownload(Context ctx, String url, String fileName, String mime,
                                     DownloadCenter.Task task, String referer,
                                     String cookie, String uaOverride) throws Exception {
        if (task != null && task.isCancelled()) throw new IOException("已停止");
        Request.Builder rb = new Request.Builder()
                .url(url)
                .header("User-Agent", uaOverride != null && !uaOverride.isEmpty()
                        ? uaOverride : (referer == null ? UA : Src.UA))
                .header("Referer", referer == null ? "https://www.douyin.com/" : referer)
                .header("Accept-Encoding", "identity");
        if (cookie != null && !cookie.isEmpty()) rb.header("Cookie", cookie);
        Request req = rb.build();

        Call call = CLIENT.newCall(req);
        DownloadCenter.attachCall(task, call);
        Response resp = null;
        Target target = null;
        boolean success = false;
        try {
            resp = call.execute();
            if (task != null && task.isCancelled()) throw new IOException("已停止");
            int code = resp.code();
            if (!resp.isSuccessful()) {
                if (code == 408 || code == 429 || code >= 500) {
                    throw new IOException("服务器返回 " + code);
                }
                throw new Exception("服务器返回 " + code
                        + ((code == 403 || code == 404) ? "（链接可能已失效）" : ""));
            }
            ResponseBody body = resp.body();
            if (body == null) throw new IOException("响应为空");

            target = createTarget(ctx, fileName, mime);
            if (task != null) {
                task.uri = target.uriString();
                task.mime = mime;
                if (!target.name.equals(task.name)) task.name = target.name;
            }
            InputStream is = body.byteStream();
            OutputStream os = target.os;
            long total = 0;
            long expect = body.contentLength();
            byte[] buffer = new byte[128 * 1024];
            int len;
            long lastPost = 0;
            try {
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
            } finally {
                closeQuietly(os);
                target.os = null;
                closeQuietly(is);
            }
            if (task != null && task.isCancelled()) throw new IOException("已停止");
            if (total <= 0) throw new Exception("下载内容为空，链接可能已过期");
            if (expect > 0 && total < expect) {
                throw new IOException("下载不完整（" + total + "/" + expect + "）");
            }
            String displayPath = target.displayPath();
            if (task != null) {
                task.done = total;
                task.total = expect > 0 ? Math.max(expect, total) : total;
                task.path = displayPath;
                task.mime = mime;
            }
            success = true;
            return displayPath;
        } finally {
            if (resp != null) {
                try { resp.close(); } catch (Exception ignored) {}
            }
            if (!success && target != null) {
                deleteTarget(ctx, target);
                if (task != null) {
                    task.uri = "";
                    task.path = "";
                }
            }
        }
    }

    private static void closeQuietly(OutputStream os) {
        if (os == null) return;
        try { os.close(); } catch (Exception ignored) {}
    }

    private static void closeQuietly(InputStream is) {
        if (is == null) return;
        try { is.close(); } catch (Exception ignored) {}
    }

    private static Context appCtx(Context ctx) {
        Context app = ctx.getApplicationContext();
        return app != null ? app : ctx;
    }

    private static String nameFromPath(String path) {
        if (path == null) return "";
        String p = path.trim();
        int i = p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }
}