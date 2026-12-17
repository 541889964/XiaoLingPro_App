package com.xiaoling.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 下载中心：所有下载任务集中记录进度、持久化历史、支持停止与删除文件。
 * 之前任务只存在内存里，杀进程/重启就看不到历史，也没法停止和删文件；
 * 这里补齐台账、状态机和系统通知（点通知直接进下载列表）。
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
        public long id = 0;
        public String name = "";
        public String path = "";
        public String uri = "";
        public String mime = "";
        public String error = "";
        public long done = 0;
        public long total = 0;
        public long created = 0;
        public int state = RUNNING;
        /** 运行时才有：当前 OkHttp 请求，用于真正中断网络读写 */
        public transient okhttp3.Call call;
        public transient volatile boolean stopRequested = false;

        public boolean isCancelled() {
            return stopRequested || state == CANCELLED;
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
    private static Context APP;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static Listener listener;
    private static long nextId = 1;
    private static boolean loaded = false;
    private static long lastNotify = 0;
    private static long lastSave = 0;

    public static void init(Context ctx) {
        if (ctx == null) return;
        APP = ctx.getApplicationContext();
        synchronized (LOCK) {
            if (loaded) return;
            loaded = true;
            loadLocked();
        }
    }

    public static void observe(Listener l) {
        listener = l;
    }

    public static void stopObserve() {
        listener = null;
    }

    /** 返回快照，页面遍历时不会跟后台线程改列表打架 */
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
        Task t = new Task();
        synchronized (LOCK) {
            t.id = nextId++;
            t.created = System.currentTimeMillis();
            t.name = name == null ? "" : name;
            t.state = RUNNING;
            TASKS.add(0, t);
            while (TASKS.size() > MAX_TASKS) {
                Task old = TASKS.remove(TASKS.size() - 1);
                if (old.call != null) {
                    try { old.call.cancel(); } catch (Exception ignored) {}
                }
            }
            saveLocked();
        }
        UI.post(DownloadCenter::fire);
        return t;
    }

    static void attachCall(Task t, okhttp3.Call call) {
        if (t == null || call == null) return;
        t.call = call;
        if (t.stopRequested) {
            try { call.cancel(); } catch (Exception ignored) {}
        }
    }

    static void progress(Task t, long done, long total) {
        if (t == null) return;
        t.done = done;
        t.total = total;
        UI.post(() -> {
            fire();
            long now = System.currentTimeMillis();
            if (now - lastNotify > 400) {
                lastNotify = now;
                notifyBar(t);
            }
            if (now - lastSave > 1800) {
                lastSave = now;
                synchronized (LOCK) { saveLocked(); }
            }
        });
    }

    static void finish(Task t, String path) {
        if (t == null) return;
        synchronized (LOCK) {
            if (t.state == CANCELLED) return;
            t.state = DONE;
            t.error = "";
            t.path = path == null ? "" : path;
            if (t.done <= 0) t.done = t.total;
            if (t.total < t.done) t.total = t.done;
            t.call = null;
            saveLocked();
        }
        UI.post(() -> {
            fire();
            notifyBar(t);
        });
    }

    static void fail(Task t, String msg) {
        if (t == null) return;
        synchronized (LOCK) {
            if (t.state == CANCELLED) return;
            t.state = ERROR;
            t.error = msg == null || msg.isEmpty() ? "失败" : msg;
            t.call = null;
            saveLocked();
        }
        UI.post(() -> {
            fire();
            notifyBar(t);
        });
    }

    /** 用户点「停止下载」：立刻取消网络请求并标记停止，线程退出后清理半成品 */
    public static void cancel(Context ctx, Task t) {
        if (t == null) return;
        init(ctx);
        t.stopRequested = true;
        t.state = CANCELLED;
        t.error = "已停止";
        t.done = 0;
        okhttp3.Call c = t.call;
        if (c != null) {
            try { c.cancel(); } catch (Exception ignored) {}
        }
        synchronized (LOCK) { saveLocked(); }
        UI.post(() -> {
            fire();
            notifyBar(null);
        });
    }

    public static void cancel(Task t) {
        cancel(APP, t);
    }

    /**
     * 删除任务：deleteFile=true 时把已下载到手机里的文件也删掉。
     * 返回 false 只表示文件删除时遇到权限/IO 异常，记录仍会移除。
     */
    public static boolean remove(Context ctx, Task t, boolean deleteFile) {
        if (t == null) return false;
        init(ctx);
        if (t.state == RUNNING) {
            t.stopRequested = true;
            if (t.call != null) {
                try { t.call.cancel(); } catch (Exception ignored) {}
            }
        }
        boolean ok = true;
        if (deleteFile) ok = deleteStoredFile(ctx == null ? APP : ctx, t);
        synchronized (LOCK) {
            TASKS.remove(t);
            saveLocked();
        }
        UI.post(() -> {
            fire();
            notifyBar(null);
        });
        return ok;
    }

    /** 清理下到一半的文件（MediaStore 条目 / 旧版本地文件） */
    static void deletePartial(Context ctx, Task t) {
        if (t == null || ctx == null) return;
        String uri = t.uri;
        if (uri != null && uri.startsWith("content://")) {
            try {
                ctx.getContentResolver().delete(Uri.parse(uri), null, null);
            } catch (Exception ignored) {
            }
        } else if (uri != null && uri.startsWith("file://")) {
            try {
                File f = new File(Uri.parse(uri).getPath());
                if (f.exists()) f.delete();
            } catch (Exception ignored) {
            }
        }
        t.uri = "";
        t.path = "";
    }

    private static boolean deleteStoredFile(Context ctx, Task t) {
        if (ctx == null) return false;
        boolean ok = true;
        String uri = t.uri == null ? "" : t.uri;
        if (uri.startsWith("content://")) {
            try {
                int n = ctx.getContentResolver().delete(Uri.parse(uri), null, null);
                // 0 也可能是文件已经不在了，不当成失败
                if (n < 0) ok = false;
            } catch (Exception e) {
                ok = false;
            }
        } else if (uri.startsWith("file://")) {
            try {
                File f = new File(Uri.parse(uri).getPath());
                if (f.exists() && !f.delete()) ok = false;
            } catch (Exception e) {
                ok = false;
            }
        }
        String p = t.path == null ? "" : t.path;
        if (p.startsWith("/")) {
            try {
                File f = new File(p);
                if (f.exists() && !f.delete()) ok = false;
            } catch (Exception e) {
                ok = false;
            }
        } else if (!p.isEmpty() && !uri.startsWith("content://")) {
            try {
                String rel = p.startsWith("下载/") ? p.substring(3) : p;
                File f = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), rel);
                if (f.exists() && !f.delete()) ok = false;
            } catch (Exception e) {
                ok = false;
            }
        }
        return ok;
    }

    public static int clearFinished(Context ctx) {
        init(ctx);
        int n = 0;
        synchronized (LOCK) {
            for (int i = TASKS.size() - 1; i >= 0; i--) {
                Task t = TASKS.get(i);
                if (t.state != RUNNING) {
                    TASKS.remove(i);
                    n++;
                }
            }
            saveLocked();
        }
        UI.post(() -> {
            fire();
            notifyBar(null);
        });
        return n;
    }

    private static void fire() {
        Listener l = listener;
        if (l != null) l.onChanged();
    }

    // ---------------- 历史持久化 ----------------

    private static void loadLocked() {
        if (APP == null) return;
        try {
            SharedPreferences sp = APP.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY, "");
            if (raw == null || raw.isEmpty()) return;
            JSONArray arr = new JSONArray(raw);
            long maxId = 0;
            for (int i = 0; i < arr.length() && TASKS.size() < MAX_TASKS; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Task t = new Task();
                t.id = o.optLong("id", 0);
                t.name = o.optString("name", "");
                t.path = o.optString("path", "");
                t.uri = o.optString("uri", "");
                t.mime = o.optString("mime", "");
                t.error = o.optString("error", "");
                t.done = o.optLong("done", 0);
                t.total = o.optLong("total", 0);
                t.created = o.optLong("created", 0);
                t.state = o.optInt("state", DONE);
                if (t.state == RUNNING) {
                    t.state = ERROR;
                    t.error = "上次下载被中断";
                    deletePartial(APP, t);
                }
                if (t.id > maxId) maxId = t.id;
                TASKS.add(t);
            }
            nextId = Math.max(nextId, maxId + 1);
        } catch (Exception ignored) {
        }
    }

    private static void saveLocked() {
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
            APP.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY, arr.toString()).apply();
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
                nm.cancel(NOTIFY_ID);
            }
            return;
        }

        if (t.state == CANCELLED) {
            notifyBar(null);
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
            b.setProgress(100, t.percent(), t.total <= 0);
            b.setSubText(t.percent() + "%");
        }
        try {
            nm.notify(NOTIFY_ID, b.build());
        } catch (Exception ignored) {
        }
    }
}