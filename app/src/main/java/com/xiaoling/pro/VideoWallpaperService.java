package com.xiaoling.pro;

import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;

import java.io.File;

/**
 * 系统动态壁纸服务：把 App 里选中的视频循环静音播放到桌面壁纸 Surface 上。
 * 没有选视频时服务仍可被系统选中，但画面保持纯色。
 */
public class VideoWallpaperService extends WallpaperService {

    @Override
    public Engine onCreateEngine() {
        return new VideoEngine();
    }

    private class VideoEngine extends Engine {
        private final Handler ui = new Handler(Looper.getMainLooper());
        private ExoPlayer player;
        private String videoPath = "";
        private SurfaceHolder holder;
        private boolean surfaceReady;

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            this.holder = holder;
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            this.holder = holder;
            surfaceReady = true;
            reloadCurrent();
            ensurePlayer();
            // 配置/文件可能在表面就绪后才落盘，延迟再兜底一次
            ui.postDelayed(() -> {
                reloadCurrent();
                ensurePlayer();
            }, 500);
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            super.onSurfaceDestroyed(holder);
            surfaceReady = false;
            stopPlayer();
        }

        /** 重新读取 App 当前背景；路径变了就清空旧内容准备重载 */
        private void reloadCurrent() {
            String[] cur = Backdrop.current(VideoWallpaperService.this);
            String p = "video".equals(cur[0]) ? cur[1] : "";
            File f = p == null || p.isEmpty() ? null : new File(p);
            if (f == null || !f.exists()) p = "";
            boolean changed = p == null || p.isEmpty()
                    ? (videoPath != null && !videoPath.isEmpty())
                    : !p.equals(videoPath);
            videoPath = p == null ? "" : p;
            if (changed && player != null) {
                try {
                    player.stop();
                    player.clearMediaItems();
                } catch (Exception ignored) {
                }
            }
        }

        private void ensurePlayer() {
            if (!surfaceReady || holder == null || holder.getSurface() == null) return;
            if (videoPath.isEmpty()) return;
            if (player == null) {
                try {
                    player = new ExoPlayer.Builder(VideoWallpaperService.this).build();
                    player.setRepeatMode(Player.REPEAT_MODE_ONE);
                    player.setVolume(0f);
                    player.setVideoSurface(holder.getSurface());
                } catch (Exception ignored) {
                    player = null;
                    return;
                }
            }
            try {
                if (player.getCurrentMediaItem() == null) {
                    player.setMediaItem(MediaItem.fromUri(WallpaperUtil.toUri(videoPath)));
                    player.prepare();
                    player.setPlayWhenReady(isVisible());
                }
            } catch (Exception ignored) {
            }
        }

        private void stopPlayer() {
            if (player != null) {
                try {
                    player.release();
                } catch (Exception ignored) {
                }
                player = null;
            }
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            if (player != null) player.setPlayWhenReady(visible);
        }

        @Override
        public void onDestroy() {
            ui.removeCallbacksAndMessages(null);
            stopPlayer();
            super.onDestroy();
        }
    }
}
