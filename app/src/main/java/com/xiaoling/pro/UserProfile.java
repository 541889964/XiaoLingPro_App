package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** 头像与音质这类轻量偏好。 */
public final class UserProfile {

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("xlp_ui", Context.MODE_PRIVATE);
    }

    public static String avatar(Context c) {
        return sp(c).getString("avatar", "");
    }

    /** 复制到私有目录，重启后依然有效 */
    public static boolean saveAvatar(Context c, Uri uri) {
        File out = new File(c.getFilesDir(), "avatar.img");
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            in = c.getContentResolver().openInputStream(uri);
            if (in == null) return false;
            fos = new FileOutputStream(out);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
            fos.flush();
        } catch (Exception e) {
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
            try { if (fos != null) fos.close(); } catch (Exception ignored) { }
        }
        setAvatar(c, out.getAbsolutePath());
        return true;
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