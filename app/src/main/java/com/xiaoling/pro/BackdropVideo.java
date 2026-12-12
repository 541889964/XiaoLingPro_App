package com.xiaoling.pro;

import android.app.Activity;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.PlayerView;

/**
 * 全局动态壁纸：静态图铺窗口背景，视频用一层静音循环的播放器垫在所有内容下面。
 * 之前只有首页支持视频壁纸，其他页面只截了首帧，所以进实验室就“变静态”了。
 */
public final class BackdropVideo {

    private ExoPlayer player;
    private PlayerView view;
    private boolean paused;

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

        view = new PlayerView(a);
        view.setUseController(false);
        view.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
        view.setShutterBackgroundColor(Color.TRANSPARENT);
        view.setFocusable(false);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (content instanceof FrameLayout) {
            content.addView(view, 0, lp);
        } else {
            content.addView(view, 0, lp);
        }
        view.setAlpha(0.92f);

        player = new ExoPlayer.Builder(a).build();
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.setVolume(0f);
        view.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException error) {
                if (view != null) view.setVisibility(View.GONE);
            }
        });
        player.setMediaItem(MediaItem.fromUri(WallpaperUtil.toUri(path)));
        player.prepare();
        player.setPlayWhenReady(true);
    }

    public void pause() {
        if (player != null) {
            paused = true;
            player.setPlayWhenReady(false);
        }
    }

    public void resume() {
        if (player != null && paused) {
            paused = false;
            player.setPlayWhenReady(true);
        }
    }

    public void release() {
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        if (view != null) {
            try {
                ((ViewGroup) view.getParent()).removeView(view);
            } catch (Exception ignored) {
            }
            view = null;
        }
    }
}