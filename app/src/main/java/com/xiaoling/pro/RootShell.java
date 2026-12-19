package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Root 执行通道（12.26.43 强化）：
 * - 首次调用会自动拉起 Root 管理器（Magisk / KernelSU / APatch / SuperSU）的授权弹窗，并等用户点「允许」；
 * - 单飞探测：同一时刻只跑一个 su，不会弹一串重复窗口；
 * - 记住授权状态（30 分钟内复用），被拒/未安装/等待中都有明确状态，区分「没装 su」和「用户没点允许」；
 * - 没有 Root 时安静失败，由 SystemCtl 自动回退无障碍 / 普通 API。
 */
public final class RootShell {

    public static final int ST_UNKNOWN = 0;
    public static final int ST_GRANTED = 1;
    public static final int ST_PENDING = 2;
    public static final int ST_DENIED = 3;
    public static final int ST_NO_ROOT = 4;

    private static final long OK_TTL = 30 * 60_000L;
    private static final long DENY_TTL = 15_000L;
    private static final long NO_ROOT_TTL = 10 * 60_000L;
    private static final long PROMPT_TIMEOUT = 30_000L;
    private static final long RETRY_TIMEOUT = 8_000L;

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
            if (s.isEmpty()) return e;
            if (e.isEmpty()) return s;
            return s + "\n" + e;
        }
    }

    private static final Object PROBE_LOCK = new Object();
    private static volatile boolean probed = false;
    private static volatile boolean available = false;
    private static volatile boolean noSu = false;
    private static volatile boolean probing = false;
    private static volatile long checkedAt = 0L;
    private static volatile long deniedAt = 0L;
    private static volatile String grantedId = "";
    private static volatile String lastError = "";

    private RootShell() {
    }

    // ==================== 权限探测 / 自动申请 ====================

    private static boolean isMainThread() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    private static boolean freshOk(long now) {
        return probed && available && now - checkedAt < OK_TTL;
    }

    /** 快速通道状态（不会阻塞 UI）：0 未知 1 已授权 2 正在申请 3 被拒/超时 4 没装 Root */
    public static int state(Context ctx) {
        long now = System.currentTimeMillis();
        if (freshOk(now)) return ST_GRANTED;
        if (probing) return ST_PENDING;
        if (noSu && now - checkedAt < NO_ROOT_TTL) return ST_NO_ROOT;
        if (probed && !available) {
            if (deniedAt > 0 && now - deniedAt < DENY_TTL) return ST_DENIED;
            if (deniedAt == 0 && now - checkedAt < DENY_TTL) return ST_PENDING;
        }
        return ST_UNKNOWN;
    }

    /** 轻量可用判断：主线程绝不卡住；后台线程在未授权时自动弹授权窗并等待。 */
    public static boolean isAvailable(Context ctx) {
        long now = System.currentTimeMillis();
        if (freshOk(now)) return true;
        if (noSu && now - checkedAt < NO_ROOT_TTL) return false;
        // 之前已授权但缓存过期：乐观放行并后台补检，避免正在执行时误判
        if (probed && available) {
            requestAsync(ctx);
            return true;
        }
        if (probing) return false;
        if (probed && deniedAt > 0 && now - deniedAt < DENY_TTL) return false;
        if (ctx == null) return false;
        if (isMainThread()) {
            requestAsync(ctx);
            return false;
        }
        return request(ctx);
    }

    /** 明确申请/确保 Root（后台线程会阻塞等授权弹窗；主线程会自动异步申请并返回当前结果）。 */
    public static boolean request(Context ctx) {
        if (ctx == null) return false;
        if (freshOk(System.currentTimeMillis())) return true;
        if (isMainThread()) {
            requestAsync(ctx);
            return freshOk(System.currentTimeMillis());
        }
        return requestSync(true, PROMPT_TIMEOUT);
    }

    /** 手动/显式异步申请：不受自动申请冷却时间限制。 */
    public static void requestAsync(Context ctx) {
        requestAsync(ctx, false, null);
    }

    /** 启动时自动申请：没 Root 不耗时，被拒绝后 20 分钟内不反复弹窗。 */
    public static void autoRequest(final Context ctx, final Runnable onGranted) {
        requestAsync(ctx, true, onGranted);
    }

    private static void requestAsync(final Context ctx, final boolean auto, final Runnable onGranted) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        long now = System.currentTimeMillis();
        if (freshOk(now)) {
            if (onGranted != null) {
                try { onGranted.run(); } catch (Throwable ignored) {}
            }
            return;
        }
        if (probing) return;
        if (noSu && now - checkedAt < NO_ROOT_TTL) return;
        if (auto) {
            try {
                long lastDeny = app.getSharedPreferences("root_prefs", Context.MODE_PRIVATE)
                        .getLong("auto_deny_at", 0L);
                if (lastDeny > 0 && now - lastDeny < 20 * 60_000L) return;
            } catch (Throwable ignored) {
            }
        }
        Thread t = new Thread(() -> {
            boolean ok = requestSync(true, PROMPT_TIMEOUT);
            if (ok) {
                if (onGranted != null) {
                    try { onGranted.run(); } catch (Throwable ignored) {}
                }
            } else if (auto && !noSu && deniedAt > 0) {
                try {
                    app.getSharedPreferences("root_prefs", Context.MODE_PRIVATE).edit()
                            .putLong("auto_deny_at", System.currentTimeMillis()).apply();
                } catch (Throwable ignored) {
                }
            }
        }, "root-request");
        t.setDaemon(true);
        t.start();
    }

    private static boolean requestSync(boolean showPrompt, long promptTimeout) {
        synchronized (PROBE_LOCK) {
            long now = System.currentTimeMillis();
            if (freshOk(now)) return true;
            if (noSu && now - checkedAt < NO_ROOT_TTL) return false;
            if (!showPrompt && probed && !available && now - checkedAt < DENY_TTL) return false;
            probing = true;
            probeStartedAt = now;
            try {
                long timeout = probed ? RETRY_TIMEOUT : promptTimeout;
                if (!showPrompt) timeout = 3500L;
                Result r = runRaw("id", timeout);
                checkedAt = System.currentTimeMillis();
                probed = true;
                if (r.ran && r.code == 0 && r.out != null && r.out.contains("uid=0")) {
                    available = true;
                    noSu = false;
                    deniedAt = 0L;
                    lastError = "";
                    String id = r.out.trim();
                    grantedId = id.length() > 96 ? id.substring(0, 96) : id;
                    return true;
                }
                available = false;
                grantedId = "";
                if (!r.ran) {
                    // su 进程都拉不起来：设备没装 Root，短时间别反复重试
                    noSu = true;
                    deniedAt = 0L;
                    lastError = r.err == null ? "" : r.err;
                } else {
                    noSu = false;
                    if (r.timeout) {
                        deniedAt = 0L;
                        lastError = "Root 授权弹窗还没有点「允许」（已等待 " + Math.round(timeout / 1000f) + " 秒）";
                    } else {
                        deniedAt = System.currentTimeMillis();
                        String msg = r.text();
                        lastError = msg.isEmpty() ? "Root 管理器拒绝了授权" : msg;
                    }
                }
                return false;
            } catch (Throwable t) {
                checkedAt = System.currentTimeMillis();
                probed = true;
                available = false;
                deniedAt = 0L;
                lastError = t.getClass().getSimpleName();
                return false;
            } finally {
                probing = false;
            }
        }
    }

    private static volatile long probeStartedAt = 0L;

    public static void reset() {
        synchronized (PROBE_LOCK) {
            probed = false;
            available = false;
            noSu = false;
            probing = false;
            checkedAt = 0L;
            deniedAt = 0L;
            grantedId = "";
            lastError = "";
        }
    }

    /** 执行失败时如果发现权限被收回，清掉缓存，下次操作会重新弹窗申请。 */
    public static void noteFailure(String err) {
        String e = err == null ? "" : err.toLowerCase(Locale.ROOT);
        if (e.contains("permission denied") || e.contains("not allowed") || e.contains("not permitted")
                || e.contains("unable to open") || e.contains("su:") || e.contains("root required")) {
            available = false;
            probed = false;
            checkedAt = 0L;
            deniedAt = 0L;
            grantedId = "";
        }
    }

    /** 给提示词/设置页用的一句话状态。 */
    public static String permissionLine(Context ctx) {
        int st = state(ctx);
        if (st == ST_GRANTED) return "Root 已授权（su 可用，优先走 root）";
        if (st == ST_PENDING) return "Root 正在申请中（Root 管理器弹窗请点「允许」）";
        if (st == ST_NO_ROOT) return "设备未安装 Root（su 不存在）";
        if (st == ST_DENIED) return "Root 未授权（被拒绝或超时，需要时会再次申请）";
        return "Root 未检测（需要时会自动弹窗申请）";
    }

    /** 设置页一行短标签。 */
    public static String shortLabel(Context ctx) {
        int st = state(ctx);
        if (st == ST_GRANTED) return "已授权";
        if (st == ST_PENDING) return probing ? "正在申请…请点允许" : "等待点允许";
        if (st == ST_NO_ROOT) return "设备未安装 Root";
        if (st == ST_DENIED) return "未授权 · 点此重新申请";
        return "未检测 · 点此申请";
    }

    public static String lastError() {
        return lastError == null ? "" : lastError;
    }

    public static String status(Context ctx) {
        if (ctx != null && !freshOk(System.currentTimeMillis()) && state(ctx) == ST_UNKNOWN) {
            if (!isMainThread()) requestSync(true, PROMPT_TIMEOUT);
            else requestAsync(ctx);
        }
        int st = state(ctx);
        if (st == ST_GRANTED) {
            String id = grantedId;
            return "Root 已就绪" + (id.isEmpty() ? "" : "（" + id + "）");
        }
        if (st == ST_PENDING) {
            return probing ? "正在向 Root 管理器申请权限，请在弹出的窗口里点「允许」…"
                    : "上一次授权弹窗超时了，还没有点允许；再说一次「申请 root」会重新弹窗";
        }
        if (st == ST_NO_ROOT) {
            return "这台设备没有安装 Root（找不到可用的 su）；高权限动作会自动回退到无障碍/普通 API" + (lastError.isEmpty() ? "" : "（" + clip(lastError, 70) + "）");
        }
        if (st == ST_DENIED) {
            String reason = lastError.isEmpty() ? "" : "（" + clip(lastError, 80) + "）";
            return "Root 权限还没允许" + reason + "；到 Root 管理器里把小灵 Pro 设为允许，或再让我申请一次";
        }
        return "正在检测 Root 状态…";
    }

    /** 执行一条 root 命令，超时 10 秒。 */
    public static Result exec(String cmd) {
        return exec(cmd, 10_000L);
    }

    public static Result exec(String cmd, long timeoutMs) {
        Result r = runRaw(cmd, timeoutMs);
        if (r.ran && !r.ok()) noteFailure(r.text());
        return r;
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
            if (res.code != 0 && res.out.isEmpty() && res.err.isEmpty() && !res.timeout) {
                res.err = "su 退出码 " + res.code;
            }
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

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.replace("\r", " ").replace("\n", " ").trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
