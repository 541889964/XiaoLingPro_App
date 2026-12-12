package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

/** 头像与音质这类轻量偏好。 */
public final class UserProfile {

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("xlp_ui", Context.MODE_PRIVATE);
    }

    public static String avatar(Context c) {
        return sp(c).getString("avatar", "");
    }

    public static void setAvatar(Context c, String uri) {
        sp(c).edit().putString("avatar", uri == null ? "" : uri).apply();
    }

    /** 48 / 128 / 320 */
    public static int quality(Context c) {
        return sp(c).getInt("br", 48);
    }

    public static void setQuality(Context c, int br) {
        sp(c).edit().putInt("br", br).apply();
    }
}