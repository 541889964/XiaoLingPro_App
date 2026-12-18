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
}
