package com.xiaoling.pro;

import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;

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
        private ExoPlayer player;
        private String videoPath;

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            reloadCurrent();
            holder.addCallback(new SurfaceHolder.Callback() {
                @Override
                public void surfaceCreated(SurfaceHolder h) {
                    // 表面就绪后再装载；若壁纸在服务存活期间被换过，这里一并刷新
                    reloadCurrent();
                    ensurePlayer(h);
                }

                @Override
                public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
                }

                @Override
                public void surfaceDestroyed(SurfaceHolder h) {
                    stopPlayer();
                }
            });
        }

        /** 重新读取 App 当前背景；路径变了就重建播放内容 */
        private void reloadCurrent() {
            String[] cur = Backdrop.current(VideoWallpaperService.this);
            String p = "video".equals(cur[0]) ? cur[1] : "";
            boolean changed = p == null || p.isEmpty() ? videoPath != null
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

        private void ensurePlayer(SurfaceHolder h) {
            if (player == null) {
                if (videoPath == null || videoPath.isEmpty()) return;
                try {
                    player = new ExoPlayer.Builder(VideoWallpaperService.this).build();
                    player.setRepeatMode(Player.REPEAT_MODE_ONE);
                    player.setVolume(0f);
                    player.setVideoSurface(h.getSurface());
                } catch (Exception ignored) {
                    player = null;
                    return;
                }
            }
            if (videoPath == null || videoPath.isEmpty()) return;
            try {
                MediaItem item = MediaItem.fromUri(WallpaperUtil.toUri(videoPath));
                if (player.getCurrentMediaItem() == null) {
                    player.setMediaItem(item);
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
            if (player != null) player.setPlayWhenReady(visible);
        }

        @Override
        public void onDestroy() {
            stopPlayer();
            super.onDestroy();
        }
    }
}
