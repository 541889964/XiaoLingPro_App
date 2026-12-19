package com.xiaoling.pro;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 音量键显隐桌宠（可选增强）：
 * 长按音量上 / 下约 0.6 秒切换桌宠显隐；短按完全放行，只调系统音量，绝不抢键。
 * 所有音量按键事件都原样交还系统（return false），不会拦截也不会影响系统音量调节。
 * 只监听硬件按键，不读取屏幕、不采集任何数据；没开启也不影响任何其他功能。
 */
public class PetKeyAccessibilityService extends AccessibilityService {

    private static volatile boolean connected = false;
    private static volatile PetKeyAccessibilityService instance = null;
    private static final long LONG_PRESS_MS = 650L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean fired = false;
    private Runnable pending;

    public static boolean isConnected() {
        return connected && instance != null;
    }

    // ==================== 给桌宠 / AI 用的系统全局动作 ====================

    private static boolean global(int action) {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected) return false;
        try {
            return s.performGlobalAction(action);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean performLockScreen() {
        if (android.os.Build.VERSION.SDK_INT < 28) return false;
        return global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
    }

    public static boolean performScreenshot() {
        if (android.os.Build.VERSION.SDK_INT < 28) return false;
        return global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
    }

    public static boolean performHome() {
        return global(AccessibilityService.GLOBAL_ACTION_HOME);
    }

    public static boolean performBack() {
        return global(AccessibilityService.GLOBAL_ACTION_BACK);
    }

    public static boolean performRecents() {
        return global(AccessibilityService.GLOBAL_ACTION_RECENTS);
    }

    public static boolean performNotifications() {
        return global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
    }

    // ==================== 手势 / 节点操作（无 Root 时由 AI 调用） ====================

    private static boolean onMain(Handler h, Runnable r, long timeoutMs) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try { r.run(); } catch (Throwable t) { return false; }
            return true;
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        boolean posted = h.post(() -> {
            try {
                r.run();
                ok.set(true);
            } catch (Throwable ignored) {
            } finally {
                latch.countDown();
            }
        });
        if (!posted) return false;
        try {
            latch.await(Math.max(200L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return ok.get();
    }

    private static boolean gesture(GestureDescription gd) {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected || gd == null) return false;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean done = new AtomicBoolean(false);
        s.main.post(() -> {
            try {
                boolean submitted = s.dispatchGesture(gd, new AccessibilityService.GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gestureDescription) {
                        done.set(true);
                        latch.countDown();
                    }
                    @Override public void onCancelled(GestureDescription gestureDescription) {
                        done.set(false);
                        latch.countDown();
                    }
                }, s.main);
                if (!submitted) latch.countDown();
            } catch (Throwable t) {
                latch.countDown();
            }
        });
        try {
            latch.await(3000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return done.get();
    }

    public static boolean tap(float x, float y) {
        try {
            Path p = new Path();
            p.moveTo(Math.max(0f, x), Math.max(0f, y));
            GestureDescription.StrokeDescription st =
                    new GestureDescription.StrokeDescription(p, 0L, 45L);
            return gesture(new GestureDescription.Builder().addStroke(st).build());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean longPress(float x, float y) {
        try {
            Path p = new Path();
            p.moveTo(Math.max(0f, x), Math.max(0f, y));
            GestureDescription.StrokeDescription st =
                    new GestureDescription.StrokeDescription(p, 0L, 620L);
            return gesture(new GestureDescription.Builder().addStroke(st).build());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean swipe(float x1, float y1, float x2, float y2, long durationMs) {
        try {
            Path p = new Path();
            p.moveTo(Math.max(0f, x1), Math.max(0f, y1));
            p.lineTo(Math.max(0f, x2), Math.max(0f, y2));
            long dur = Math.max(80L, Math.min(2500L, durationMs));
            GestureDescription.StrokeDescription st =
                    new GestureDescription.StrokeDescription(p, 0L, dur);
            return gesture(new GestureDescription.Builder().addStroke(st).build());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 在当前窗口找包含 text 的节点并点击（节点不可点就点它可点击的父节点，再不行就点中心坐标）。 */
    public static boolean clickText(final String text) {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected || text == null || text.trim().isEmpty()) return false;
        final String q = text.trim().toLowerCase();
        final AtomicBoolean ok = new AtomicBoolean(false);
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                if (root == null) return;
                AccessibilityNodeInfo found = findText(root, q, 0);
                if (found == null) return;
                AccessibilityNodeInfo n = found;
                for (int d = 0; d < 5 && n != null; d++) {
                    if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        ok.set(true);
                        return;
                    }
                    n = n.getParent();
                }
                Rect r = new Rect();
                found.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0) {
                    float cx = r.exactCenterX(), cy = r.exactCenterY();
                    s.main.post(() -> {
                        Path p = new Path();
                        p.moveTo(cx, cy);
                        GestureDescription.StrokeDescription st =
                                new GestureDescription.StrokeDescription(p, 0L, 45L);
                        s.dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
                    });
                    ok.set(true);
                }
            } catch (Throwable ignored) {
            }
        }, 1500L);
        return ok.get();
    }

    private static AccessibilityNodeInfo findText(AccessibilityNodeInfo n, String q, int depth) {
        if (n == null || depth > 24) return null;
        try {
            CharSequence t = n.getText();
            CharSequence d = n.getContentDescription();
            if ((t != null && t.toString().toLowerCase().contains(q))
                    || (d != null && d.toString().toLowerCase().contains(q))) return n;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                AccessibilityNodeInfo r = findText(c, q, depth + 1);
                if (r != null) return r;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 给当前输入框填字：优先找焦点输入框，找不到就找第一个可编辑节点。 */
    public static boolean inputText(final String text) {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected || text == null) return false;
        final AtomicBoolean ok = new AtomicBoolean(false);
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                if (root == null) return;
                AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (target == null || !target.isEditable()) {
                    target = findEditable(root, 0);
                }
                if (target == null) return;
                Bundle b = new Bundle();
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
                    ok.set(true);
                    return;
                }
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
                ok.set(true);
            } catch (Throwable ignored) {
            }
        }, 1500L);
        return ok.get();
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 24) return null;
        try {
            if (n.isEditable() && n.isVisibleToUser()) return n;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo r = findEditable(n.getChild(i), depth + 1);
                if (r != null) return r;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 读取当前窗口所有可见文字，供 AI 操作前判断页面状态。 */
    public static String screenText() {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected) return "";
        final StringBuilder sb = new StringBuilder();
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                collectText(root, sb, 0);
            } catch (Throwable ignored) {
            }
        }, 1500L);
        String out = sb.toString().replaceAll("\\s+", " ").trim();
        return out.length() > 1200 ? out.substring(0, 1200) + "…" : out;
    }

    private static void collectText(AccessibilityNodeInfo n, StringBuilder out, int depth) {
        if (n == null || depth > 24 || out.length() > 1400) return;
        try {
            CharSequence t = n.getText();
            if (t != null && t.length() > 0) {
                if (out.length() > 0) out.append(' ');
                out.append(t);
            }
            for (int i = 0; i < n.getChildCount(); i++) collectText(n.getChild(i), out, depth + 1);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        connected = true;
    }

    @Override
    public void onDestroy() {
        connected = false;
        if (instance == this) instance = null;
        cancelPending();
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
        // onInterrupt 只是系统要求打断当前反馈，不代表无障碍服务断开，不能把 connected 置 false
        cancelPending();
    }

    private void cancelPending() {
        if (pending != null) {
            main.removeCallbacks(pending);
            pending = null;
        }
        fired = false;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 只监听按键，不处理窗口事件
    }

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            int action = event.getAction();
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                cancelPending();
                pending = () -> {
                    pending = null;
                    if (!fired) {
                        fired = true;
                        boolean hidden = AiBubbleService.isPetHidden(this);
                        AiBubbleService.requestPetHidden(this, !hidden);
                        Haptics.hold(this);
                    }
                };
                main.postDelayed(pending, LONG_PRESS_MS);
            } else if (action == KeyEvent.ACTION_UP) {
                cancelPending();
            }
            // 始终放行给系统：短按只调音量，长按调音量的同时切换桌宠显隐，不抢键
            return false;
        }
        return super.onKeyEvent(event);
    }
}
