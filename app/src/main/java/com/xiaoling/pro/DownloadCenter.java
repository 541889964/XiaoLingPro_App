package com.xiaoling.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * 下载中心：所有下载任务集中记录进度，同时发一条系统下载通知。
 * 之前下载只在 Toast 里报个结果，中途看不见、失败了也找不到，这里补上台账。
 */
public class DownloadCenter {

    public static final int RUNNING = 0;
    public static final int DONE = 1;
    public static final int ERROR = 2;

    private static final String CHANNEL = "xlp_download";
    private static final int NOTIFY_ID = 2001;

    public static class Task {
        public String name = "";
        public String path = "";
        public String uri = "";
        public String mime = "";
        public String error = "";
        public long done = 0;
        public long total = 0;
        public int state = RUNNING;

        public int percent() {
            if (state == DONE) return 100;
            if (total <= 0) return 0;
            return (int) Math.max(0, Math.min(100, done * 100 / total));
        }
    }

    public interface Listener {
        void onChanged();
    }

    private static final List<Task> TASKS = new ArrayList<>();
    private static Context APP;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static Listener listener;

    public static void observe(Listener l) {
        listener = l;
    }

    public static void stopObserve() {
        listener = null;
    }

    public static List<Task> all() {
        return TASKS;
    }

    public static int runningCount() {
        int n = 0;
        for (Task t : TASKS) if (t.state == RUNNING) n++;
        return n;
    }

    static Task begin(Context ctx, String name) {
        if (ctx != null) APP = ctx.getApplicationContext();
        Task t = new Task();
        t.name = name;
        synchronized (TASKS) {
            TASKS.add(0, t);
            if (TASKS.size() > 30) TASKS.remove(TASKS.size() - 1);
        }
        fire();
        return t;
    }

    static void progress(Task t, long done, long total) {
        if (t == null) return;
        t.done = done;
        t.total = total;
        post(t, null);
    }

    static void finish(Task t, String path) {
        if (t == null) return;
        t.state = DONE;
        t.path = path;
        post(t, null);
    }

    static void fail(Task t, String msg) {
        if (t == null) return;
        t.state = ERROR;
        t.error = msg == null ? "失败" : msg;
        post(t, null);
    }

    private static void post(Task t, String ignored) {
        UI.post(() -> {
            fire();
            // 进度通知最多每 400ms 刷一次，别把通知栏刷爆
            long now = System.currentTimeMillis();
            if (t != null && (t.state != RUNNING || now - lastNotify > 400)) {
                lastNotify = now;
                notifyBar(t);
            }
        });
    }

    private static long lastNotify = 0;

    private static void fire() {
        if (listener != null) listener.onChanged();
    }

    // ---------------- 系统通知 ----------------

    public static void clearFinished(Context ctx) {
        synchronized (TASKS) {
            for (int i = TASKS.size() - 1; i >= 0; i--) {
                if (TASKS.get(i).state != RUNNING) TASKS.remove(i);
            }
        }
        fire();
    }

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

    private static void notifyBar(Task t) {
        Context ctx = APP;
        if (ctx == null) return;
        ensureChannel(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (t == null || t.state != RUNNING) {
            if (runningCount() == 0) {
                // 全部结束：成功的自动收掉，失败留一条让用户点进来
                int failed = 0;
                for (Task x : TASKS) if (x.state == ERROR) failed++;
                if (failed == 0) {
                    nm.cancel(NOTIFY_ID);
                    return;
                }
                Notification n = new NotificationCompat.Builder(ctx, CHANNEL)
                        .setSmallIcon(R.drawable.ic_note)
                        .setContentTitle(failed + " 个下载失败")
                        .setContentText("点开小灵 Pro → 我的 → 下载任务 查看")
                        .setAutoCancel(true)
                        .setOnlyAlertOnce(true)
                        .setColor(0xFFFFB387)
                        .build();
                nm.notify(NOTIFY_ID, n);
                return;
            }
        }

        if (t == null) return;
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(t.state == DONE ? "下载完成" : (t.state == ERROR ? "下载失败" : "正在下载"))
                .setContentText(t.state == ERROR ? t.error : t.name)
                .setContentIntent(pi)
                .setOnlyAlertOnce(true)
                .setSilent(true)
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