package com.xiaoling.pro;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.HapticFeedbackConstants;
import android.view.View;

/**
 * 触感分级。
 * 系统的 performHapticFeedback 只有几档，而且不同厂商实现差别大；
 * 这里直接给振动器发波形，短、脆、有回弹感，按在玻璃上才不像按在塑料上。
 */
public final class Haptics {

    private static Vibrator vib(Context c) {
        if (c == null) return null;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                return vm == null ? null : vm.getDefaultVibrator();
            }
            return (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        } catch (Exception e) {
            return null;
        }
    }

    private static void one(Context c, long ms, int amp) {
        if (c == null) return;
        Vibrator v = vib(c);
        if (v == null || !v.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(ms, Math.max(1, Math.min(255, amp))));
            } else {
                v.vibrate(ms);
            }
        } catch (Exception ignored) {
        }
    }

    private static void wave(Context c, long[] pattern, int[] amps) {
        if (c == null) return;
        Vibrator v = vib(c);
        if (v == null || !v.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && v.hasAmplitudeControl()) {
                v.vibrate(VibrationEffect.createWaveform(pattern, amps, -1));
            } else {
                v.vibrate(pattern, -1);
            }
        } catch (Exception ignored) {
        }
    }

    /** 轻点：按下的一瞬间，最短最脆 */
    public static void tap(Context c) {
        one(c, 8, 90);
    }

    /** 选择 / 开关：两个极短的脉冲，有"咔哒"的机械感 */
    public static void click(Context c) {
        wave(c, new long[]{0, 6, 22, 10}, new int[]{0, 120, 0, 70});
    }

    /** 切歌 / 换页：一次中等的推动 */
    public static void step(Context c) {
        one(c, 14, 150);
    }

    /** 长按进入选择态：先沉一下再松开 */
    public static void hold(Context c) {
        wave(c, new long[]{0, 16, 30, 8}, new int[]{0, 190, 0, 90});
    }

    /** 滚到边界 / 操作无效：拒绝感，两下短的 */
    public static void reject(Context c) {
        wave(c, new long[]{0, 10, 50, 10}, new int[]{0, 170, 0, 120});
    }

    /** 成功 / 完成 */
    public static void done(Context c) {
        wave(c, new long[]{0, 8, 26, 8, 26, 14}, new int[]{0, 110, 0, 150, 0, 200});
    }

    /** 拖动进度条 / 滑动的细密反馈 */
    public static void tick(Context c) {
        one(c, 4, 60);
    }

    /** 老接口兼容：View 上直接给一次点击触感 */
    public static void tap(View v) {
        if (v == null) return;
        tap(v.getContext());
        try {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        } catch (Exception ignored) {
        }
    }
}