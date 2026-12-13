package com.xiaoling.pro;

import android.app.Activity;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;



/**
 * 全局动态壁纸：静态图铺窗口背景，视频用一层静音循环的播放器垫在所有内容下面。
 * 之前只有首页支持视频壁纸，其他页面只截了首帧，所以进实验室就“变静态”了。
 */
public final class BackdropVideo {

    private VideoBackdropView view;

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
            // 先把静态那套铺上（顺带算玻璃底片），视频再盖一层
            Backdrop.apply(a);
            if ("video".equals(type)) h.attachVideo(a, path);
        } catch (Exception ignored) {
        }
        return h;
    }

    private void attachVideo(Activity a, String path) {
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return;

        // 有些机型取不到视频首帧，Backdrop.apply 会提前返回，根布局还是不透明，
        // 这里再兜一次：不管怎样都让内容透出来，视频才有地方显示
        try {
            ViewGroup content0 = a.findViewById(android.R.id.content);
            if (content0 != null && content0.getChildCount() > 0) {
                content0.getChildAt(0).setBackgroundColor(android.graphics.Color.TRANSPARENT);
            }
        } catch (Exception ignored) {
        }

        view = new VideoBackdropView(a);
        view.setFocusable(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(view, 0, lp);
        // 全局动态壁纸按铺满裁切，不要留边缩小
        view.setContain(false);
        view.setVideo(WallpaperUtil.toUri(path));
    }

    public void pause() {
        if (view != null) view.pause();
    }

    public void resume() {
        if (view != null) view.resume();
    }

    public void release() {
        if (view != null) {
            view.release();
            try {
                ((ViewGroup) view.getParent()).removeView(view);
            } catch (Exception ignored) {
            }
            view = null;
        }
    }
}