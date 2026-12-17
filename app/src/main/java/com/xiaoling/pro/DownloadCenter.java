package com.xiaoling.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 下载中心：所有下载任务集中记录进度、持久化历史、支持停止与删除文件。
 * 本次排错重点：
 *  1. Task 字段全部 volatile，避免 UI 线程读到旧进度/旧状态；
 *  2. 状态变更全部在 LOCK 内完成，取消/完成/删除不再互相覆盖；
 *  3. 删文件失败时保留记录，不让用户丢掉唯一的文件线索，方便排查和重试；
 *  4. 支持多个页面同时监听，不再出现一个页面退出把别的页面监听也清掉；
 *  5. 启动即加载历史（XLApp 初始化），不打开下载页也能看到完成的任务；
 *  6. 本地保存的图片/动图/歌词也统一进下载中心台账，可查历史、可删文件。
 */
public class DownloadCenter {

    public static final int RUNNING = 0;
    public static final int DONE = 1;
    public static final int ERROR = 2;
    public static final int CANCELLED = 3;

    private static final String CHANNEL = "xlp_download";
    private static final int NOTIFY_ID = 2001;
    private static final String PREFS = "xlp_download_history";
    private static final String KEY = "tasks";
    private static final int MAX_TASKS = 60;

    public static class Task {
        public volatile long id = 0;
        public volatile String name = "";
        public volatile String path = "";
        public volatile String uri = "";
        public volatile String mime = "";
        public volatile String error = "";
        public volatile long done = 0;
        public volatile long total = 0;
        public volatile long created = 0;
        public volatile int state = RUNNING;
        /** 当前 OkHttp 请求，用于真正中断网络读写 */
        public transient volatile okhttp3.Call call;
        public transient volatile boolean stopRequested = false;
        /** 已被用户从列表移除，后台线程不要再回调/写状态 */
        public transient volatile boolean removed = false;
        /** 并发队列满时排队中 */
        public transient volatile boolean queued = false;

        public boolean isCancelled() {
            return stopRequested || state == CANCELLED || removed;
        }

        public boolean isRemoved() {
            return removed;
        }

        public int percent() {
            if (state == DONE) return 100;
            if (total <= 0) return 0;
            return (int) Math.max(0, Math.min(100, done * 100 / total));
        }
    }

    public interface Listener {
        void onChanged();
    }

    private static final Object LOCK = new Object();
    private static final List<Task> TASKS = new ArrayList<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static Context APP;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static long nextId = 1;
    private static boolean loaded = false;
    private static long lastNotify = 0;
    private static long lastSave = 0;

    public static void init(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (app != null) APP = app;
        synchronized (LOCK) {
            if (loaded || APP == null) return;
            loaded = true;
            boolean dirty = loadLocked();
            if (dirty) saveLocked(true);
        }
    }

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    /** 返回快照列表；Task 字段均为 volatile，页面读取不会跟后台线程打架 */
    public static List<Task> all() {
        synchronized (LOCK) {
            return new ArrayList<>(TASKS);
        }
    }

    public static int runningCount() {
        synchronized (LOCK) {
            int n = 0;
            for (Task t : TASKS) if (t.state == RUNNING) n++;
            return n;
        }
    }

    static Task begin(Context ctx, String name) {
        init(ctx);
        String clean = DownloadUtil.sanitizeName(name, "xiaoling_download");
        Task t = new Task();
        synchronized (LOCK) {
            t.id = nextId++;
            t.created = System.currentTimeMillis();
            t.name = clean;
            t.state = RUNNING;
            TASKS.add(0, t);
            pruneLocked();
            saveLocked(false);
        }
        UI.post(DownloadCenter::fire);
        return t;
    }

    /** 本地直接保存完成的文件（图集图片、动图转视频、歌词等）也记入下载中心 */
    static void recordLocal(Context ctx, String name, String uri, String path,
                            String mime, long size) {
        if (ctx == null) return;
        init(ctx);
        String clean = DownloadUtil.sanitizeName(name, "xiaoling_download");
        Task t = new Task();
        synchronized (LOCK) {
            t.id = nextId++;
            t.created = System.currentTimeMillis();
            t.name = clean;
            t.uri = uri == null ? "" : uri;
            t.path = path == null ? "" : path;
            t.mime = mime == null ? "" : mime;
            t.done = Math.max(0, size);
            t.total = Math.max(0, size);
            t.state = DONE;
            t.error = "";
            TASKS.add(0, t);
            pruneLocked();
            saveLocked(true);
        }
        UI.post(DownloadCenter::fire);
    }

    /** 只移除最旧的已结束任务，绝不把正在下载的任务挤掉 */
    private static void pruneLocked() {
        for (int i = TASKS.size() - 1; i >= 0 && TASKS.size() > MAX_TASKS; i--) {
            Task old = TASKS.get(i);
            if (old.state != RUNNING) {
                old.removed = true;
                TASKS.remove(i);
            }
        }
    }

    static void attachCall(Task t, okhttp3.Call call) {
        if (t == null || call == null) return;
        t.call = call;
        if (t.stopRequested || t.state == CANCELLED || t.removed) {
            try { call.cancel(); } catch (Exception ignored) {}
        }
    }

    /** 排队/开始等非进度状态变化时，通知界面刷新一下 */
    static void touch(Task t) {
        if (t == null || t.removed) return;
        UI.post(DownloadCenter::fire);
    }

    static void progress(Task t, long done, long total) {
        if (t == null) return;
        t.done = done;
        t.total = total;
        UI.post(() -> {
            if (t.removed || t.state != RUNNING) return;
            fire();
            long now = System.currentTimeMillis();
            if (now - lastNotify > 400) {
                lastNotify = now;
                notifyBar(t);
            }
            if (now - lastSave > 1800) {
                lastSave = now;
                synchronized (LOCK) {
                    if (!t.removed && t.state == RUNNING) saveLocked(false);
                }
            }
        });
    }

    static boolean finish(Task t, String path) {
        if (t == null) return false;
        synchronized (LOCK) {
            if (t.removed || t.state != RUNNING) return false;
            t.state = DONE;
            t.error = "";
            t.path = path == null ? "" : path;
            if (t.done <= 0) t.done = t.total;
            if (t.total < t.done) t.total = t.done;
            t.call = null;
            saveLocked(true);
        }
        UI.post(() -> {
            fire();
            notifyBar(t);
        });
        return true;
    }

    static void fail(Task t, String msg) {
        if (t == null) return;
        synchronized (LOCK) {
            if (t.removed || t.state != RUNNING) return;
            t.state = ERROR;
            t.error = msg == null || msg.isEmpty() ? "失败" : msg;
            t.call = null;
            saveLocked(true);
        }
        UI.post(() -> {
            fire();
            notifyBar(t);
        });
    }

    /** 用户点「停止下载」：已结束的任务不会被误改成已停止；返回是否真的取消了 */
    public static boolean cancel(Context ctx, Task t) {
        if (t == null) return false;
        if (ctx != null) init(ctx);
        okhttp3.Call c;
        synchronized (LOCK) {
            if (t.removed || t.state != RUNNING) return false;
            t.stopRequested = true;
            t.state = CANCELLED;
            t.error = "已停止";
            c = t.call;
            t.call = null;
            saveLocked(true);
        }
        if (c != null) {
            try { c.cancel(); } catch (Exception ignored) {}
        }
        UI.post(() -> {
            fire();
            notifyBar(null);
        });
        return true;
    }

    public static boolean cancel(Task t) {
        return cancel(APP, t);
    }

    /**
     * 删除任务：deleteFile=true 时把已下载到手机里的文件也删掉。
     * 已完成任务如果文件删除失败，会保留记录并返回 false，避免文件和记录双丢没法重试；
     * 失败/已停止任务没有完整文件，清掉残留后直接移除记录。
     */
    public static boolean remove(Context ctx, Task t, boolean deleteFile) {
        if (t == null) return false;
        if (ctx != null) init(ctx);
        Context app = ctx != null ? ctx : APP;
        if (app == null) return false;
        boolean wasDone;
        boolean wasRunning;
        okhttp3.Call c = null;
        synchronized (LOCK) {
            if (t.removed) return false;
            wasDone = t.state == DONE;
            wasRunning = t.state == RUNNING;
            if (wasRunning) {
                t.stopRequested = true;
                t.state = CANCELLED;
                t.error = "已停止";
                c = t.call;
                t.call = null;
            }
        }
        if (c != null) {
            try { c.cancel(); } catch (Exception ignored) {}
        }
        boolean ok = true;
        if (deleteFile && !wasRunning) ok = deleteStoredFile(app, t);
        // 已完成任务删文件失败：保留记录，用户可以重试
        if (wasDone && deleteFile && !ok) {
            UI.post(DownloadCenter::fire);
            return false;
        }
        t.removed = true;
        synchronized (LOCK) {
            TASKS.remove(t);
            saveLocked(true);
        }
        UI.post(() -> {
            fire();
            notifyBar(null);
        });
        return true;
    }

    /** 清理下到一半的文件（MediaStore 条目 / 旧版本地文件） */
    static void deletePartial(Context ctx, Task t) {
        if (t == null || ctx == null) return;
        try {
            deleteStoredFile(ctx, t);
        } catch (Exception ignored) {
        }
        t.uri = "";
        t.path = "";
    }

    /** 判断下载文件现在还在不在（用于列表提示“文件已不在”和打开前检查） */
    public static boolean fileExists(Context ctx, Task t) {
        if (ctx == null || t == null) return false;
        try {
            String uriStr = t.uri == null ? "" : t.uri.trim();
            if (uriStr.startsWith("content://")) {
                return contentExists(ctx, Uri.parse(uriStr));
            }
            if (uriStr.startsWith("file://")) {
                try {
                    File f = new File(Uri.parse(uriStr).getPath());
                    if (f.exists()) return true;
                } catch (Exception ignored) {
                }
            }
            File f = resolveLegacyFile(t);
            return f != null && f.exists();
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean contentExists(Context ctx, Uri uri) {
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri,
                    new String[]{MediaStore.MediaColumns._ID}, null, null, null);
            return c != null && c.moveToFirst();
        } catch (Exception e) {
            // 查不了就别乱说文件没了，保守返回 true
            return true;
        } finally {
            if (c != null) {
                try { c.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static File resolveLegacyFile(Task t) {
        if (t == null) return null;
        String p = t.path == null ? "" : t.path.trim();
        if (p.startsWith("/")) return new File(p);
        if (p.isEmpty()) return null;
        try {
            String rel = p.startsWith("下载/") ? p.substring(3) : p;
            return new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), rel);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean deleteStoredFile(Context ctx, Task t) {
        if (ctx == null || t == null) return false;
        boolean ok = true;
        boolean anyAttempt = false;
        String uriStr = t.uri == null ? "" : t.uri.trim();

        if (uriStr.startsWith("content://")) {
            anyAttempt = true;
            try {
                int n = ctx.getContentResolver().delete(Uri.parse(uriStr), null, null);
                // 0 表示条目已经不在了，不算失败
                if (n < 0) ok = false;
            } catch (Exception e) {
                ok = false;
            }
        } else if (uriStr.startsWith("file://")) {
            anyAttempt = true;
            try {
                Uri u = Uri.parse(uriStr);
                String fp = u.getPath();
                if (fp != null) {
                    File f = new File(fp);
                    if (f.exists() && !f.delete()) ok = false;
                }
            } catch (Exception e) {
                ok = false;
            }
        }

        String p = t.path == null ? "" : t.path.trim();
        if (p.startsWith("/")) {
            anyAttempt = true;
            try {
                File f = new File(p);
                if (f.exists() && !f.delete()) ok = false;
            } catch (Exception e) {
                ok = false;
            }
        } else if (!p.isEmpty() && !uriStr.startsWith("content://")) {
            anyAttempt = true;
            try {
                String rel = p.startsWith("下载/") ? p.substring(3) : p;
                File f = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), rel);
                if (f.exists() && !f.delete()) ok = false;
            } catch (Exception e) {
                ok = false;
            }
        }

        if (!ok) {
            String name = fileNameOf(p);
            if (name.isEmpty()) name = t.name == null ? "" : t.name.trim();
            if (!name.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                int cnt = deleteMediaStoreByName(ctx, name);
                if (cnt > 0) {
                    ok = true;
                } else if (cnt == 0) {
                    // 补删也没找到：确认原 URI 确实已经不存在，避免文件还在却把记录删掉
                    if (uriStr.startsWith("content://") && contentExists(ctx, Uri.parse(uriStr))) {
                        ok = false;
                    } else {
                        ok = true;
                    }
                } else {
                    ok = false;
                }
            }
        } else if (!anyAttempt) {
            // 记录里没有文件路径/URI，本来就没有可删的文件
            return true;
        }
        return ok;
    }

    /** 按文件名到 MediaStore 的下载目录里查同目录条目并删除；返回删除条数，-1 表示查询/删除异常 */
    private static int deleteMediaStoreByName(Context ctx, String name) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || name == null || name.isEmpty()) return -1;
        List<Long> ids = new ArrayList<>();
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.MediaColumns._ID},
                    MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                            + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    new String[]{name, Environment.DIRECTORY_DOWNLOADS + "/XiaoLingPro%"},
                    null);
            if (c == null) return -1;
            while (c.moveToNext()) ids.add(c.getLong(0));
        } catch (Exception e) {
            return -1;
        } finally {
            if (c != null) {
                try { c.close(); } catch (Exception ignored) {}
            }
        }
        int count = 0;
        for (Long id : ids) {
            try {
                Uri u = ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, id);
                int n = ctx.getContentResolver().delete(u, null, null);
                if (n > 0) count += n;
            } catch (Exception e) {
                return -1;
            }
        }
        return count;
    }

    private static String fileNameOf(String path) {
        if (path == null) return "";
        String p = path.trim();
        if (p.isEmpty()) return "";
        int i = p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }

    public static int clearFinished(Context ctx) {
        init(ctx);
        int n = 0;
        synchronized (LOCK) {
            for (int i = TASKS.size() - 1; i >= 0; i--) {
                Task t = TASKS.get(i);
                if (t.state != RUNNING) {
                    t.removed = true;
                    TASKS.remove(i);
                    n++;
                }
            }
            saveLocked(true);
        }
        UI.post(() -> {
            fire();
            notifyBar(null);
        });
        return n;
    }

    private static void fire() {
        for (Listener l : LISTENERS) {
            try { l.onChanged(); } catch (Exception ignored) {}
        }
    }

    // ---------------- 历史持久化 ----------------

    private static boolean loadLocked() {
        if (APP == null) return false;
        boolean dirty = false;
        try {
            SharedPreferences sp = APP.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY, "");
            if (raw == null || raw.isEmpty()) return false;
            JSONArray arr = new JSONArray(raw);
            long maxId = 0;
            for (int i = 0; i < arr.length() && TASKS.size() < MAX_TASKS; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Task t = new Task();
                t.id = o.optLong("id", 0);
                t.name = DownloadUtil.sanitizeName(o.optString("name", ""), "xiaoling_download");
                t.path = o.optString("path", "");
                t.uri = o.optString("uri", "");
                t.mime = o.optString("mime", "");
                t.error = o.optString("error", "");
                t.done = Math.max(0, o.optLong("done", 0));
                t.total = Math.max(0, o.optLong("total", 0));
                t.created = o.optLong("created", 0);
                t.state = o.optInt("state", DONE);
                if (t.state < RUNNING || t.state > CANCELLED) {
                    t.state = ERROR;
                    t.error = "记录状态异常";
                    dirty = true;
                }
                if (t.state == RUNNING) {
                    t.state = ERROR;
                    t.error = "上次下载被中断";
                    deletePartial(APP, t);
                    dirty = true;
                }
                if (t.id > maxId) maxId = t.id;
                TASKS.add(t);
            }
            nextId = Math.max(nextId, maxId + 1);
            for (Task t : TASKS) {
                if (t.id <= 0) {
                    t.id = nextId++;
                    dirty = true;
                }
            }
        } catch (Exception ignored) {
        }
        return dirty;
    }

    private static void saveLocked(boolean sync) {
        if (APP == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (Task t : TASKS) {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("name", t.name == null ? "" : t.name);
                o.put("path", t.path == null ? "" : t.path);
                o.put("uri", t.uri == null ? "" : t.uri);
                o.put("mime", t.mime == null ? "" : t.mime);
                o.put("error", t.error == null ? "" : t.error);
                o.put("done", t.done);
                o.put("total", t.total);
                o.put("created", t.created);
                o.put("state", t.state);
                arr.put(o);
            }
            SharedPreferences.Editor e = APP.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY, arr.toString());
            if (sync) e.commit();
            else e.apply();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 系统通知 ----------------

    private static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "下载任务",
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    private static PendingIntent openDownloads(Context ctx) {
        Intent open = new Intent(ctx, DownloadsActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(ctx, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void notifyBar(Task t) {
        Context ctx = APP;
        if (ctx == null) return;
        ensureChannel(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (t != null && (t.removed || t.state == CANCELLED)) {
            notifyBar(null);
            return;
        }
        // 一个任务结束了但还有别的任务在跑：继续显示整体进度，别被“下载完成”临时顶掉
        if (t != null && t.state != RUNNING && runningCount() > 0) {
            notifyBar(null);
            return;
        }
        if (t == null) {
            int running = runningCount();
            if (running > 0) {
                Notification n = new NotificationCompat.Builder(ctx, CHANNEL)
                        .setSmallIcon(R.drawable.ic_note)
                        .setContentTitle("正在下载 " + running + " 个任务")
                        .setContentText("点开查看进度或停止下载")
                        .setContentIntent(openDownloads(ctx))
                        .setOnlyAlertOnce(true)
                        .setSilent(true)
                        .setOngoing(true)
                        .setColor(0xFFFFB387)
                        .build();
                try { nm.notify(NOTIFY_ID, n); } catch (Exception ignored) {}
                return;
            }
            int failed = 0;
            for (Task x : all()) if (x.state == ERROR) failed++;
            if (failed > 0) {
                Notification n = new NotificationCompat.Builder(ctx, CHANNEL)
                        .setSmallIcon(R.drawable.ic_note)
                        .setContentTitle(failed + " 个下载失败")
                        .setContentText("点开下载中心查看原因")
                        .setContentIntent(openDownloads(ctx))
                        .setAutoCancel(true)
                        .setOnlyAlertOnce(true)
                        .setColor(0xFFFFB387)
                        .build();
                try { nm.notify(NOTIFY_ID, n); } catch (Exception ignored) {}
            } else {
                try { nm.cancel(NOTIFY_ID); } catch (Exception ignored) {}
            }
            return;
        }

        String title;
        if (t.state == DONE) title = "下载完成";
        else if (t.state == ERROR) title = "下载失败";
        else title = "正在下载";
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(title)
                .setContentText(t.state == ERROR ? (t.error == null ? "未知原因" : t.error) : t.name)
                .setContentIntent(openDownloads(ctx))
                .setOnlyAlertOnce(true)
                .setSilent(t.state == RUNNING)
                .setAutoCancel(t.state != RUNNING)
                .setOngoing(t.state == RUNNING)
                .setColor(0xFFFFB387);
        if (t.state == RUNNING) {
            b.setProgress(100, t.queued ? 0 : t.percent(), t.total <= 0);
            b.setSubText(t.queued ? "排队中" : (t.percent() + "%"));
        }
        try {
            nm.notify(NOTIFY_ID, b.build());
        } catch (Exception ignored) {
        }
    }
}