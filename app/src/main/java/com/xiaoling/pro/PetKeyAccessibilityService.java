package com.xiaoling.pro;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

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
