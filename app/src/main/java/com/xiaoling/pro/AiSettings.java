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
}
