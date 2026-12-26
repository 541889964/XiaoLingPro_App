package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

/** 小灵 AI 的本地开关，全部默认偏实用、可在页面右上角随时改。 */
public final class AiSettings {

    private static final String PREFS = "ai_hub_prefs";
    public static final String WEB = "web";
    public static final String CONTEXT = "context";
    public static final String SPEAK = "speak";
    public static final String BUBBLE = "bubble";
    public static final String MEMORY = "memory";
    public static final String MEMORY_CONFIRM = "memory_confirm";

    private AiSettings() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean on(Context c, String key) {
        boolean def;
        switch (key) {
            case WEB:
            case CONTEXT:
            case SPEAK:
            case BUBBLE:
            case MEMORY:
            case MEMORY_CONFIRM:
                def = true;
                break;
            default:
                def = false;
        }
        return sp(c).getBoolean(key, def);
    }

    public static void set(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    /** 朗读语速：-15 偏慢、0 标准、+15 偏快，存到 AI 本地偏好。 */
    public static int voiceSpeed(Context c) {
        return sp(c).getInt("voice_speed", 0);
    }

    public static void setVoiceSpeed(Context c, int v) {
        sp(c).edit().putInt("voice_speed", Math.max(-20, Math.min(20, v))).apply();
    }

    // ===== 文字气泡大小（桌宠悬浮气泡 + 聊天消息气泡统一按这个缩放） =====
    public static int captionSizeIndex(Context c) {
        int v = sp(c).getInt("caption_size", 1);
        return v < 0 ? 0 : (v > 3 ? 3 : v);
    }

    public static float captionScale(Context c) {
        switch (captionSizeIndex(c)) {
            case 0: return 0.82f;
            case 2: return 1.25f;
            case 3: return 1.55f;
            default: return 1.0f;
        }
    }

    public static String captionSizeName(Context c) {
        switch (captionSizeIndex(c)) {
            case 0: return "小";
            case 2: return "大";
            case 3: return "特大";
            default: return "标准";
        }
    }

    public static void cycleCaptionSize(Context c) {
        int next = (captionSizeIndex(c) + 1) % 4;
        sp(c).edit().putInt("caption_size", next).apply();
    }
}
