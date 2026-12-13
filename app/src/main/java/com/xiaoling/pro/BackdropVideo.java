package com.xiaoling.pro;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * 全局动态壁纸：静态图铺窗口背景，视频取首帧铺一层图片垫在内容下面。
 * 之前在各页面挂 ExoPlayer 纹理层，不同机型矩阵容易二次缩放、放大裁切；
 * 这里统一用首帧封面图，取景与系统壁纸保持一致，动态播放交给系统桌面动态壁纸服务。
 */
public final class BackdropVideo {

    private ImageView view;

    public static boolean hasWallpaper(Activity a) {
        String[] cur = Backdrop.current(a);
        return cur[1] != null && !cur[1].isEmpty() && !"none".equals(cur[0]);
    }

    /** 给页面接上壁纸；没有壁纸返回 null */
    public static BackdropVideo attach(Activity a) {
        String[] cur = Backdrop.current(a);
        String type = cur[0];
        String path = cur[1];
        if (path == null || path.isEmpty() || "none".equals(type)) return null;

        BackdropVideo h = new BackdropVideo();
        try {
            // 先把静态那套铺上（顺带算玻璃底片）
            Backdrop.apply(a);
            if ("video".equals(type)) h.attachFrame(a, path);
        } catch (Exception ignored) {
        }
        return h;
    }

    private void attachFrame(Activity a, String path) {
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return;
        try {
            ViewGroup content0 = a.findViewById(android.R.id.content);
            if (content0 != null && content0.getChildCount() > 0) {
                content0.getChildAt(0).setBackgroundColor(Color.TRANSPARENT);
            }
        } catch (Exception ignored) {
        }

        Bitmap frame = WallpaperUtil.decodeVideoFrame(path, 0, 0);
        if (frame == null) return;
        ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageBitmap(frame);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(iv, 0, lp);
        view = iv;
    }

    public void pause() {
    }

    public void resume() {
    }

    public void release() {
        if (view != null) {
            try {
                ((ViewGroup) view.getParent()).removeView(view);
            } catch (Exception ignored) {
            }
            view = null;
        }
    }
}
