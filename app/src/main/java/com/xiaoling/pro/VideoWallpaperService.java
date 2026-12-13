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
            String[] cur = Backdrop.current(VideoWallpaperService.this);
            videoPath = "video".equals(cur[0]) ? cur[1] : "";
            holder.addCallback(new SurfaceHolder.Callback() {
                @Override
                public void surfaceCreated(SurfaceHolder h) {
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

        private void ensurePlayer(SurfaceHolder h) {
            if (player != null) return;
            if (videoPath == null || videoPath.isEmpty()) return;
            try {
                player = new ExoPlayer.Builder(VideoWallpaperService.this).build();
                player.setRepeatMode(Player.REPEAT_MODE_ONE);
                player.setVolume(0f);
                player.setVideoSurface(h.getSurface());
                player.setMediaItem(MediaItem.fromUri(WallpaperUtil.toUri(videoPath)));
                player.prepare();
                player.setPlayWhenReady(true);
            } catch (Exception ignored) {
                player = null;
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
