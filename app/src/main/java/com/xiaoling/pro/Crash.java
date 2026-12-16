package com.xiaoling.pro;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 崩溃兜底：把最后一次崩溃写进私有目录，下次打开能在设置里看到。
 *
 * 只做两件事：留证据、把异常交回系统默认处理器（吞掉会变成卡死，比崩溃更难查）。
 * 顺便记冷启动耗时，用来判断是哪一步拖慢了首屏。
 */
public final class Crash {

    private Crash() {
    }

    private static final String FILE = "last_crash.txt";
    private static final long MAX = 64 * 1024;

    public static void install(final Context c) {
        final Context app = c.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                save(app, t, e);
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private static void save(Context app, Thread t, Throwable e) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("time  " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
        pw.println("ver   " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        pw.println("dev   " + Build.MANUFACTURER + " " + Build.MODEL + " / API " + Build.VERSION.SDK_INT);
        pw.println("thread " + (t == null ? "?" : t.getName()));
        pw.println();
        e.printStackTrace(pw);
        pw.flush();
        String text = sw.toString();
        if (text.length() > MAX) text = text.substring(0, (int) MAX);

        File f = new File(app.getFilesDir(), FILE);
        try (FileOutputStream out = new FileOutputStream(f, false)) {
            out.write(text.getBytes("UTF-8"));
        } catch (Exception ignored) {
        }
    }

    /** 有没有记录过崩溃 */
    public static boolean has(Context c) {
        File f = new File(c.getApplicationContext().getFilesDir(), FILE);
        return f.exists() && f.length() > 0;
    }

    public static String read(Context c) {
        File f = new File(c.getApplicationContext().getFilesDir(), FILE);
        if (!f.exists()) return "";
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), MAX)];
            int n = in.read(b);
            return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    public static void clear(Context c) {
        try {
            new File(c.getApplicationContext().getFilesDir(), FILE).delete();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 冷启动耗时 ----------------

    private static long bootAt = 0;
    private static long firstFrameAt = 0;

    /** Application.onCreate 最开头调用 */
    public static void markBoot() {
        bootAt = SystemClock.uptimeMillis();
    }

    /** 首帧画完调用（只记第一次） */
    public static void markFirstFrame(Context c) {
        if (bootAt <= 0 || firstFrameAt > 0) return;
        firstFrameAt = SystemClock.uptimeMillis();
        long cost = firstFrameAt - bootAt;
        c.getApplicationContext()
                .getSharedPreferences("boot_prefs", Context.MODE_PRIVATE)
                .edit().putLong("last_ms", cost)
                .putLong("at", System.currentTimeMillis()).apply();
    }

    public static long lastBootMs(Context c) {
        return c.getApplicationContext()
                .getSharedPreferences("boot_prefs", Context.MODE_PRIVATE)
                .getLong("last_ms", 0);
    }
}
