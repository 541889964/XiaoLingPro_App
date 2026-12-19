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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 小灵的无障碍能力（12.26.43 强化）：
 * - 长按音量上/下约 0.65 秒切换桌宠显隐；短按完全放行，只调系统音量，绝不抢键；
 * - 给 AI 提供精准节点点击（精确/前缀/包含打分，优先可点击祖先）、输入框填字、
 *   坐标点击/长按/滑动/双击、按文字长按、屏幕文字与可点控件坐标读取；
 * - 事件只记录当前前台包名，不做任何轮询/重绘，后台 CPU 占用极低。
 */
public class PetKeyAccessibilityService extends AccessibilityService {

    private static volatile boolean connected = false;
    private static volatile PetKeyAccessibilityService instance = null;
    private static volatile String currentPkg = "";
    private static volatile String currentCls = "";
    private static volatile long lastEventAt = 0L;
    private static final long LONG_PRESS_MS = 650L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean fired = false;
    private Runnable pending;

    public static boolean isConnected() {
        return connected && instance != null;
    }

    public static String currentPackage() {
        return currentPkg == null ? "" : currentPkg;
    }

    public static String currentClass() {
        return currentCls == null ? "" : currentCls;
    }

    // ==================== 系统全局动作 ====================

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

    // ==================== 手势 / 节点操作（无 Root 或回退通道） ====================

    private static boolean onMain(Handler h, Runnable r, long timeoutMs) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                r.run();
                return true;
            } catch (Throwable t) {
                return false;
            }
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

    /** 双击（两次 45ms 点按，间隔 80ms）。 */
    public static boolean doubleTap(float x, float y) {
        try {
            float sx = Math.max(0f, x), sy = Math.max(0f, y);
            Path p1 = new Path();
            p1.moveTo(sx, sy);
            Path p2 = new Path();
            p2.moveTo(sx, sy);
            GestureDescription.Builder b = new GestureDescription.Builder();
            b.addStroke(new GestureDescription.StrokeDescription(p1, 0L, 45L));
            b.addStroke(new GestureDescription.StrokeDescription(p2, 135L, 45L));
            return gesture(b.build());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean longPress(float x, float y) {
        return longPress(x, y, 620L);
    }

    public static boolean longPress(float x, float y, long ms) {
        try {
            Path p = new Path();
            p.moveTo(Math.max(0f, x), Math.max(0f, y));
            GestureDescription.StrokeDescription st =
                    new GestureDescription.StrokeDescription(p, 0L, Math.max(200L, Math.min(3000L, ms)));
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

    // ==================== 节点搜索 / 打分 ====================

    private static final class Found {
        AccessibilityNodeInfo node;
        int score = -1;
        String label = "";
    }

    private static String norm(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c)) sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    private static String labelOf(AccessibilityNodeInfo n) {
        if (n == null) return "";
        try {
            CharSequence t = n.getText();
            if (t != null && t.length() > 0 && t.toString().trim().length() > 0) return t.toString().trim();
            CharSequence d = n.getContentDescription();
            if (d != null && d.length() > 0 && d.toString().trim().length() > 0) return d.toString().trim();
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                CharSequence h = n.getHintText();
                if (h != null && h.length() > 0 && h.toString().trim().length() > 0) return h.toString().trim();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static int scoreLabel(String raw, String q) {
        String label = norm(raw);
        if (label.isEmpty() || q.isEmpty()) return -1;
        if (label.equals(q)) return 100;
        if (label.startsWith(q)) return 88 - Math.min(10, label.length() - q.length());
        if (label.endsWith(q)) return 80 - Math.min(10, label.length() - q.length());
        int idx = label.indexOf(q);
        if (idx >= 0) return 70 - Math.min(15, label.length() - q.length());
        return -1;
    }

    private static boolean isClickableEffective(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int d = 0; d < 7 && cur != null; d++) {
            try {
                if (cur.isClickable() || cur.isCheckable() || cur.isLongClickable()) return true;
            } catch (Throwable ignored) {
                return false;
            }
            try {
                cur = cur.getParent();
            } catch (Throwable t) {
                return false;
            }
        }
        return false;
    }

    private static void searchNode(AccessibilityNodeInfo n, String q, int depth, int[] count, Found best) {
        if (n == null || depth > 26 || count[0] > 1200) return;
        count[0]++;
        try {
            if (!n.isVisibleToUser()) return;
        } catch (Throwable ignored) {
        }
        try {
            String label = labelOf(n);
            int sc = scoreLabel(label, q);
            if (sc >= 0) {
                if (isClickableEffective(n)) sc += 9;
                try {
                    if (n.isEnabled()) sc += 2;
                } catch (Throwable ignored) {
                }
                if (sc > best.score) {
                    best.score = sc;
                    best.node = n;
                    best.label = label;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            int cnt = n.getChildCount();
            for (int i = 0; i < cnt && count[0] <= 1200; i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) searchNode(c, q, depth + 1, count, best);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Found findBest(AccessibilityNodeInfo root, String target) {
        Found best = new Found();
        if (root == null || target == null) return best;
        String q = norm(target);
        if (q.isEmpty()) return best;
        searchNode(root, q, 0, new int[]{0}, best);
        return best;
    }

    private static boolean performClickOnNode(AccessibilityNodeInfo found) {
        AccessibilityNodeInfo n = found;
        for (int d = 0; d < 7 && n != null; d++) {
            try {
                if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            } catch (Throwable ignored) {
                break;
            }
            try {
                n = n.getParent();
            } catch (Throwable t) {
                break;
            }
        }
        return false;
    }

    /** 在当前窗口找包含/等于 text 的最佳节点并点击；不可点就点可点击祖先，再不行点中心坐标。 */
    public static boolean clickText(final String text) {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected || text == null || text.trim().isEmpty()) return false;
        final AtomicBoolean ok = new AtomicBoolean(false);
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                Found f = findBest(root, text);
                if (f.node == null) return;
                if (performClickOnNode(f.node)) {
                    ok.set(true);
                    return;
                }
                Rect r = new Rect();
                f.node.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0) {
                    float cx = r.exactCenterX(), cy = r.exactCenterY();
                    s.main.post(() -> {
                        try {
                            Path p = new Path();
                            p.moveTo(cx, cy);
                            GestureDescription.StrokeDescription st =
                                    new GestureDescription.StrokeDescription(p, 0L, 50L);
                            s.dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
                        } catch (Throwable ignored) {
                        }
                    });
                    ok.set(true);
                }
            } catch (Throwable ignored) {
            }
        }, 1800L);
        return ok.get();
    }

    /** 按文字长按：找节点中心坐标发长按手势。 */
    public static boolean longPressText(final String text) {
        float[] c = findTextCenter(text);
        if (c == null) return false;
        return longPress(c[0], c[1], 650L);
    }

    /** 返回包含该文字的节点中心坐标 {x,y}，找不到返回 null。 */
    public static float[] findTextCenter(final String text) {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected || text == null || text.trim().isEmpty()) return null;
        final float[][] out = new float[1][];
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                Found f = findBest(root, text);
                if (f.node == null) return;
                Rect r = new Rect();
                f.node.getBoundsInScreen(r);
                if (r.width() <= 0 || r.height() <= 0) return;
                out[0] = new float[]{r.exactCenterX(), r.exactCenterY()};
            } catch (Throwable ignored) {
            }
        }, 1800L);
        return out[0];
    }

    public static boolean hasText(String text) {
        return findTextCenter(text) != null;
    }

    /** 给当前焦点输入框填字：找不到焦点就找第一个可编辑节点；返回是否真的写进去了。 */
    public static boolean inputText(final String text) {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected || text == null) return false;
        final AtomicBoolean ok = new AtomicBoolean(false);
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                if (root == null) return;
                AccessibilityNodeInfo target = null;
                try {
                    target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                } catch (Throwable ignored) {
                }
                if (target == null || !target.isEditable()) target = findEditable(root, 0);
                if (target == null) return;
                Bundle b = new Bundle();
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
                    ok.set(true);
                    return;
                }
                try {
                    target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                    target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                } catch (Throwable ignored) {
                }
                if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) ok.set(true);
            } catch (Throwable ignored) {
            }
        }, 1800L);
        return ok.get();
    }

    /** 清空当前焦点输入框。 */
    public static boolean clearInputText() {
        return inputText("");
    }

    /** 找到当前页面第一个可见可编辑输入框并点一下让它聚焦（评论框/搜索框/聊天框通用）。 */
    public static boolean focusEditable() {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected) return false;
        final AtomicBoolean ok = new AtomicBoolean(false);
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                AccessibilityNodeInfo target = findEditable(root, 0);
                if (target == null) return;
                Rect r = new Rect();
                target.getBoundsInScreen(r);
                try { target.performAction(AccessibilityNodeInfo.ACTION_FOCUS); } catch (Throwable ignored) {}
                boolean clicked = false;
                try { clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK); } catch (Throwable ignored) {}
                if (!clicked && r.width() > 0 && r.height() > 0) {
                    final float cx = r.exactCenterX(), cy = r.exactCenterY();
                    s.main.post(() -> {
                        try {
                            Path p = new Path();
                            p.moveTo(cx, cy);
                            GestureDescription.StrokeDescription st =
                                    new GestureDescription.StrokeDescription(p, 0L, 55L);
                            s.dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
                        } catch (Throwable ignored) {
                        }
                    });
                }
                ok.set(true);
            } catch (Throwable ignored) {
            }
        }, 1800L);
        return ok.get();
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 24) return null;
        try {
            if (n.isEditable() && n.isVisibleToUser() && n.isEnabled()) return n;
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo r = findEditable(n.getChild(i), depth + 1);
                if (r != null) return r;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 读取当前窗口所有可见文字（去重、限量，供 AI 操作前判断页面状态）。 */
    public static String screenText() {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected) return "";
        final StringBuilder sb = new StringBuilder();
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                collectText(root, sb, 0, new HashSet<>());
            } catch (Throwable ignored) {
            }
        }, 1800L);
        String out = sb.toString().replaceAll("\\s+", " ").trim();
        return out.length() > 1200 ? out.substring(0, 1200) + "…" : out;
    }

    private static void collectText(AccessibilityNodeInfo n, StringBuilder out, int depth, HashSet<String> seen) {
        if (n == null || depth > 26 || out.length() > 1300 || seen.size() > 400) return;
        try {
            if (!n.isVisibleToUser()) return;
            CharSequence t = n.getText();
            String v = t == null ? "" : t.toString().trim();
            if (v.isEmpty()) {
                CharSequence d = n.getContentDescription();
                if (d != null) v = d.toString().trim();
            }
            if (v.isEmpty() && android.os.Build.VERSION.SDK_INT >= 26) {
                try {
                    CharSequence h = n.getHintText();
                    if (h != null) v = h.toString().trim();
                } catch (Throwable ignored) {
                }
            }
            if (!v.isEmpty() && seen.add(v)) {
                if (out.length() > 0) out.append(" | ");
                out.append(v);
            }
            int cnt = n.getChildCount();
            for (int i = 0; i < cnt && out.length() < 1300; i++) collectText(n.getChild(i), out, depth + 1, seen);
        } catch (Throwable ignored) {
        }
    }

    /** 读取当前界面摘要：当前包名 + 可点控件（文字与坐标）+ 可见文字，给 AI 精准定位用。 */
    public static String screenInfo() {
        PetKeyAccessibilityService s = instance;
        if (s == null || !connected) return "";
        final StringBuilder click = new StringBuilder();
        final StringBuilder texts = new StringBuilder();
        onMain(s.main, () -> {
            try {
                AccessibilityNodeInfo root = s.getRootInActiveWindow();
                HashSet<String> seenClick = new HashSet<>();
                HashSet<String> seenText = new HashSet<>();
                collectScreenInfo(root, 0, click, texts, seenClick, seenText, new int[]{0});
            } catch (Throwable ignored) {
            }
        }, 2000L);
        StringBuilder out = new StringBuilder();
        String pkg = currentPackage();
        if (!pkg.isEmpty()) out.append("当前应用：").append(pkg).append('\n');
        if (click.length() > 0) out.append("可点控件：").append(click).append('\n');
        if (texts.length() > 0) out.append("界面文字：").append(texts);
        return out.toString().trim();
    }

    private static void collectScreenInfo(AccessibilityNodeInfo n, int depth, StringBuilder click,
                                          StringBuilder texts, HashSet<String> seenClick,
                                          HashSet<String> seenText, int[] clickCount) {
        if (n == null || depth > 26 || seenText.size() > 220 || clickCount[0] > 30) return;
        try {
            if (!n.isVisibleToUser()) return;
            boolean editable = false;
            try { editable = n.isEditable(); } catch (Throwable ignored) {}
            String label = labelOf(n);
            if (label.isEmpty() && editable) label = "输入框";
            if (!label.isEmpty()) {
                if (seenText.add(label)) {
                    if (texts.length() > 0) texts.append(" | ");
                    texts.append(label);
                }
                boolean clickable = isClickableEffective(n);
                if ((clickable || editable) && clickCount[0] < 30) {
                    Rect r = new Rect();
                    n.getBoundsInScreen(r);
                    long cx = Math.round(r.exactCenterX()), cy = Math.round(r.exactCenterY());
                    String key = label + "@" + cx + "," + cy;
                    if (r.width() > 0 && r.height() > 0 && seenClick.add(key)) {
                        if (click.length() > 0) click.append("；");
                        click.append(label);
                        if (editable) click.append("（输入框）");
                        click.append(" @(").append(cx).append(',').append(cy).append(')');
                        clickCount[0]++;
                    }
                }
            }
            int cnt = n.getChildCount();
            for (int i = 0; i < cnt && clickCount[0] <= 30; i++) {
                collectScreenInfo(n.getChild(i), depth + 1, click, texts, seenClick, seenText, clickCount);
            }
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
        // 系统要求打断当前反馈，不代表服务断开，不能把 connected 置 false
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
        try {
            if (event == null) return;
            CharSequence p = event.getPackageName();
            CharSequence c = event.getClassName();
            String pkg = p == null ? "" : p.toString();
            String cls = c == null ? "" : c.toString();
            if (pkg.isEmpty()) return;
            // 输入法弹窗、小灵自己的悬浮窗/气泡事件不算前台应用，避免把当前应用误判成键盘或小灵
            if (cls.contains("InputMethod") || pkg.toLowerCase(java.util.Locale.ROOT).contains("inputmethod")) return;
            if (pkg.equals(getPackageName()) && !cls.endsWith("Activity")) return;
            currentPkg = pkg;
            currentCls = cls;
            lastEventAt = System.currentTimeMillis();
        } catch (Throwable ignored) {
        }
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
