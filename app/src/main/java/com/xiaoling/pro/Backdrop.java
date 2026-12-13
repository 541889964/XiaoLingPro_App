package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.media.MediaMetadataRetriever;
import android.view.View;
import android.view.ViewGroup;

/**
 * 全局背景：把已选壁纸铺到每个页面（图片直接解码，视频取首帧），
 * 顺手给玻璃算一张模糊底片，保证任何页面的玻璃都能透出壁纸。
 */
public class Backdrop {

    public static String[] current(Context c) {
        SharedPreferences sp = c.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        boolean tablet = c.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        String prefix = tablet ? "tablet_" : "phone_";
        String type = sp.getString(prefix + "type", "none");
        String path = sp.getString(prefix + "path", "");
        return new String[]{type, path};
    }

    public static Bitmap load(Context c) {
        String[] cur = current(c);
        String type = cur[0];
        String path = cur[1];
        if (path == null || path.isEmpty() || "none".equals(type)) return null;
        try {
            if ("image".equals(type)) {
                android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
                Bitmap b = WallpaperUtil.decodeImageFile(path, dm.widthPixels, dm.heightPixels);
                if (b != null) return b;
            } else if ("video".equals(type)) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(path);
                    Bitmap b = r.getFrameAtTime(0);
                    if (b != null) return b;
                } finally {
                    try {
                        r.release();
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 给页面铺壁纸；没有壁纸就保持原来的渐变 */
    public static void apply(Activity a) {
        Bitmap b = load(a);
        if (b == null) return;
        try {
            ViewGroup content = a.findViewById(android.R.id.content);
            if (content != null && content.getChildCount() > 0) {
                View root = content.getChildAt(0);
                root.setBackgroundColor(Color.TRANSPARENT);
            }
            android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
            Bitmap cover = coverCrop(b, dm.widthPixels, dm.heightPixels);
            // 视频壁纸不要把首帧塞进窗口背景，否则视频没播起来时看到的就是一张静态帧
            if ("video".equals(current(a)[0])) {
                a.getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(0xFF0B0806));
            } else {
                a.getWindow().setBackgroundDrawable(new BitmapDrawable(a.getResources(), cover));
            }
            GlassDrawable.BACKDROP = BlurUtil.blur(cover, 30);
        } catch (Exception ignored) {
        }
    }

    /** 按屏幕尺寸居中裁切铺满，避免原图按像素贴上去显得缩小、留边 */
    public static Bitmap coverCrop(Bitmap src, int sw, int sh) {
        if (src == null || sw <= 0 || sh <= 0) return src;
        int bw = src.getWidth();
        int bh = src.getHeight();
        if (bw <= 0 || bh <= 0) return src;
        float scale = Math.max(sw / (float) bw, sh / (float) bh);
        int dw = Math.round(bw * scale);
        int dh = Math.round(bh * scale);
        Bitmap scaled = Bitmap.createScaledBitmap(src, dw, dh, true);
        if (scaled == null) return src;
        int x = Math.max(0, (dw - sw) / 2);
        int y = Math.max(0, (dh - sh) / 2);
        int cw = Math.min(sw, dw);
        int ch = Math.min(sh, dh);
        try {
            return Bitmap.createBitmap(scaled, x, y, cw, ch);
        } catch (Exception ignored) {
            return scaled;
        }
    }
}