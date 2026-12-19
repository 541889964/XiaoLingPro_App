package com.xiaoling.pro;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Root 执行通道：通过 su 调用系统权限命令；没有 root 时安静返回不可用，
 * 由 SystemCtl 自动回退到无障碍 / 普通 API。
 */
public final class RootShell {

    public static final class Result {
        public boolean ran = false;   // su 进程是否成功启动
        public int code = -1;
        public String out = "";
        public String err = "";
        public boolean timeout = false;

        public boolean ok() {
            return ran && !timeout && code == 0;
        }

        public String text() {
            String s = out == null ? "" : out.trim();
            String e = err == null ? "" : err.trim();
            if (s.isEmpty()) s = e;
            else if (!e.isEmpty()) s = s + "\n" + e;
            return s;
        }
    }

    private static volatile boolean checked = false;
    private static volatile boolean available = false;
    private static volatile long checkedAt = 0L;
    private static final long OK_TTL = 5 * 60_000L;
    private static final long NO_TTL = 45_000L;

    private RootShell() {
    }

    public static synchronized boolean isAvailable(Context ctx) {
        long now = System.currentTimeMillis();
        if (checked && now - checkedAt < (available ? OK_TTL : NO_TTL)) return available;
        Result r = runRaw("id", 1600);
        available = r.ran && r.code == 0 && r.out != null && r.out.contains("uid=0");
        checked = true;
        checkedAt = System.currentTimeMillis();
        return available;
    }

    public static void reset() {
        checked = false;
        checkedAt = 0L;
        available = false;
    }

    /** 执行一条 root 命令，超时 10 秒。 */
    public static Result exec(String cmd) {
        return runRaw(cmd, 10_000L);
    }

    public static Result exec(String cmd, long timeoutMs) {
        return runRaw(cmd, timeoutMs);
    }

    public static String status(Context ctx) {
        boolean ok = isAvailable(ctx);
        if (ok) {
            Result r = runRaw("id", 2500L);
            String id = r.text();
            if (id.length() > 80) id = id.substring(0, 80);
            return "Root 已就绪" + (id.isEmpty() ? "" : "（" + id + "）");
        }
        return "这台设备没有检测到可用的 Root；需要高权限的动作会自动回退到无障碍/普通 API，做不到的会明确告诉你";
    }

    private static Result runRaw(String cmd, long timeoutMs) {
        Result res = new Result();
        String c = cmd == null ? "" : cmd.trim();
        if (c.isEmpty()) {
            res.err = "空命令";
            return res;
        }
        Process p = null;
        try {
            ProcessBuilder pb;
            try {
                pb = new ProcessBuilder("su", "-c", c);
            } catch (Throwable t) {
                pb = new ProcessBuilder("sh", "-c", "su -c " + shellQuote(c));
            }
            pb.redirectErrorStream(false);
            p = pb.start();
            res.ran = true;
            final InputStream in = p.getInputStream();
            final InputStream er = p.getErrorStream();
            final StringBuilder so = new StringBuilder();
            final StringBuilder se = new StringBuilder();
            Thread t1 = new Thread(() -> readAll(in, so), "root-out");
            Thread t2 = new Thread(() -> readAll(er, se), "root-err");
            t1.setDaemon(true);
            t2.setDaemon(true);
            t1.start();
            t2.start();
            boolean done = p.waitFor(Math.max(500L, timeoutMs), TimeUnit.MILLISECONDS);
            if (!done) {
                res.timeout = true;
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            try {
                t1.join(500);
                t2.join(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            res.code = done ? p.exitValue() : -1;
            res.out = so.toString().trim();
            res.err = se.toString().trim();
        } catch (Throwable t) {
            res.ran = false;
            res.err = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ":" + t.getMessage());
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
        return res;
    }

    private static void readAll(InputStream in, StringBuilder out) {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (out.length() > 12000) continue;
                if (out.length() > 0) out.append('\n');
                out.append(line);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}