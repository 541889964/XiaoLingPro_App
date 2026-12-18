package com.xiaoling.pro;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * 音量键显隐桌宠（可选增强）：
 * 用户在小灵设置里点「音量键显隐桌宠」去系统无障碍里开启后，任意界面按音量上 / 下键都能切换桌宠显隐。
 * 只过滤硬件按键，不读取屏幕、不采集任何数据；没开启也不影响任何其他功能。
 */
public class PetKeyAccessibilityService extends AccessibilityService {

    private static volatile boolean connected = false;

    public static boolean isConnected() {
        return connected;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
        connected = false;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 只监听按键，不处理窗口事件
    }

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                boolean hidden = AiBubbleService.isPetHidden(this);
                AiBubbleService.requestPetHidden(this, !hidden);
                Haptics.click(this);
            }
            return true; // 拦截，避免同时把系统音量也调了
        }
        return super.onKeyEvent(event);
    }
}