package com.xiaoling.pro;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * 全息悬浮球：在其他应用上层显示一颗会呼吸的小灵光球。
 * 拖动可移动并自动吸附屏幕边缘，位置会记住；点一下直接回到小灵 AI 对话。
 */
public class AiBubbleService extends Service {

    private static final String PREFS = "ai_bubble_pos";
    private static volatile boolean running = false;

    private WindowManager wm;
    private AiOrbView orb;
    private WindowManager.LayoutParams lp;
    private int size;

    public static boolean isRunning() {
        return running;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            stopSelf();
            return;
        }
        size = dp(58);
        orb = new AiOrbView(this);
        orb.setAnimated(true);
        orb.setContentDescription("打开小灵 AI");

        lp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int defX = Math.max(0, sw - size - dp(8));
        int defY = Math.min(sh - size - dp(96), Math.max(dp(96), (int) (sh * 0.32f)));
        lp.x = clamp(sp.getInt("x", defX), 0, Math.max(0, sw - size));
        lp.y = clamp(sp.getInt("y", defY), dp(32), Math.max(dp(32), sh - size - dp(40)));

        orb.setOnTouchListener(new View.OnTouchListener() {
            int startX, startY;
            float downRawX, downRawY;
            boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = lp.x;
                        startY = lp.y;
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        dragging = false;
                        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = (int) (e.getRawX() - downRawX);
                        int dy = (int) (e.getRawY() - downRawY);
                        if (!dragging && Math.abs(dx) + Math.abs(dy) > dp(7)) {
                            dragging = true;
                            Haptics.tap(AiBubbleService.this);
                        }
                        if (dragging) {
                            int sw = getResources().getDisplayMetrics().widthPixels;
                            int sh = getResources().getDisplayMetrics().heightPixels;
                            lp.x = clamp(startX + dx, 0, Math.max(0, sw - size));
                            lp.y = clamp(startY + dy, dp(24), Math.max(dp(24), sh - size - dp(24)));
                            try {
                                wm.updateViewLayout(orb, lp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                        if (dragging) {
                            snapToEdge();
                        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                            Haptics.click(AiBubbleService.this);
                            openAi();
                        }
                        return true;
                }
                return false;
            }
        });

        try {
            wm.addView(orb, lp);
        } catch (Exception e) {
            running = false;
            stopSelf();
        }
    }

    private void snapToEdge() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int targetX = (lp.x + size / 2 < sw / 2) ? dp(8) : Math.max(0, sw - size - dp(8));
        lp.x = targetX;
        try {
            wm.updateViewLayout(orb, lp);
        } catch (Exception ignored) {
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt("x", lp.x).putInt("y", lp.y).apply();
    }

    private void openAi() {
        try {
            Intent i = new Intent(this, AiHubActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putInt("x", lp.x).putInt("y", lp.y).apply();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (orb == null || lp == null || wm == null) return;
        int sw = newConfig.screenWidthDp > 0
                ? getResources().getDisplayMetrics().widthPixels
                : getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        lp.x = clamp(lp.x, 0, Math.max(0, sw - size));
        lp.y = clamp(lp.y, dp(24), Math.max(dp(24), sh - size - dp(24)));
        try {
            wm.updateViewLayout(orb, lp);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (orb != null && wm != null) {
            try {
                wm.removeView(orb);
            } catch (Exception ignored) {
            }
        }
        orb = null;
        super.onDestroy();
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
