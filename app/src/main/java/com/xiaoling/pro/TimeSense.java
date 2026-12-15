package com.xiaoling.pro;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.Calendar;

/**
 * 时间感应。
 * App 不该是一条道走到黑的同一个界面——清晨、正午、黄昏、深夜要不一样。
 * 这里统一算「现在属于哪一段」，交给主页换问候、换主色、换推荐情绪，
 * 并且每跨过一个时段自动重算一次，不用重进 App。
 */
public final class TimeSense {

    public static final int DAWN = 0;      // 5-8   清晨
    public static final int MORNING = 1;   // 8-12  上午
    public static final int NOON = 2;      // 12-14 正午
    public static final int AFTERNOON = 3; // 14-18 下午
    public static final int DUSK = 4;      // 18-21 黄昏
    public static final int NIGHT = 5;     // 21-5  深夜

    private static Handler handler;
    private static Runnable tick;
    private static int lastPhase = -1;

    private TimeSense() {
    }

    public static int phase() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 5 && h < 8) return DAWN;
        if (h >= 8 && h < 12) return MORNING;
        if (h >= 12 && h < 14) return NOON;
        if (h >= 14 && h < 18) return AFTERNOON;
        if (h >= 18 && h < 21) return DUSK;
        return NIGHT;
    }

    /** 打招呼用的称呼，跟着时间走 */
    public static String greet(String who) {
        String n = who == null || who.trim().isEmpty() ? "" : "，" + who.trim();
        switch (phase()) {
            case DAWN:
                return "早" + n;
            case MORNING:
                return "上午好" + n;
            case NOON:
                return "中午好" + n;
            case AFTERNOON:
                return "下午好" + n;
            case DUSK:
                return "晚上好" + n;
            default:
                return "夜深了" + n;
        }
    }

    /** 副标题：一句当下的话，不是占位文案 */
    public static String line() {
        switch (phase()) {
            case DAWN:
                return "天刚亮，先来一首慢的醒醒神";
            case MORNING:
                return "上班路上，来点轻快的推着走";
            case NOON:
                return "午后犯困，别放太吵的";
            case AFTERNOON:
                return "下午最容易闷，来点有劲的";
            case DUSK:
                return "天在暗下来，适合抒情的";
            default:
                return "这个点还醒着，放点安静的陪你";
        }
    }

    /** 主色：清晨暖金、正午亮青、黄昏橘、深夜蓝紫 */
    public static int accent() {
        switch (phase()) {
            case DAWN:
                return 0xFFFFC08A;
            case MORNING:
                return 0xFF8FE3FF;
            case NOON:
                return 0xFFFFD98A;
            case AFTERNOON:
                return 0xFFFFB387;
            case DUSK:
                return 0xFFFF9A76;
            default:
                return 0xFF9AA8FF;
        }
    }

    public static String name() {
        switch (phase()) {
            case DAWN:
                return "清晨";
            case MORNING:
                return "上午";
            case NOON:
                return "正午";
            case AFTERNOON:
                return "下午";
            case DUSK:
                return "黄昏";
            default:
                return "深夜";
        }
    }

    /** 深夜自动把屏幕压暗一点，眼睛舒服 */
    public static float dimLevel() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 0 && h < 5) return 0.78f;
        if (h >= 21) return 0.86f;
        return 1f;
    }

    /**
     * 每 30 秒对一次表，跨时段就回调一次。
     * 只回调一次，不会反复刷界面。
     */
    public static void watch(final Runnable onPhaseChange) {
        if (onPhaseChange == null) return;
        stop();
        handler = new Handler(Looper.getMainLooper());
        lastPhase = phase();
        tick = new Runnable() {
            @Override
            public void run() {
                int now = phase();
                if (now != lastPhase) {
                    lastPhase = now;
                    onPhaseChange.run();
                }
                if (handler != null) handler.postDelayed(this, 30000);
            }
        };
        handler.postDelayed(tick, 30000);
    }

    public static void stop() {
        if (handler != null && tick != null) handler.removeCallbacks(tick);
        handler = null;
        tick = null;
    }
}