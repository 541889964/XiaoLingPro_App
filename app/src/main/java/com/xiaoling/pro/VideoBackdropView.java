package com.xiaoling.pro;

import android.content.Context;
import android.net.Uri;
import android.widget.FrameLayout;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerView;

/**
 * 动态壁纸背景。
 *
 * 用 ExoPlayer 官方 PlayerView（texture_view + zoom 封面裁切）承载视频，
 * 缩放和裁切由 PlayerView 内部的 AspectRatioFrameLayout 完成，
 * 不再手写 TextureView 变换矩阵，避免不同机型上二次缩放、画面被放大裁切。
 */
public class VideoBackdropView extends FrameLayout {

    private final PlayerView playerView;
    private ExoPlayer player;
    private Uri uri;
    private boolean paused;

    public VideoBackdropView(Context c) {
        this(c, null);
    }

    /** XML 里用到这个 View，必须有 (Context, AttributeSet) 构造，否则启动直接 InflateException */
    public VideoBackdropView(Context c, android.util.AttributeSet attrs) {
        this(c, attrs, 0);
    }

    public VideoBackdropView(Context c, android.util.AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        playerView = (PlayerView) inflate(c, R.layout.wallpaper_player, this)
                .findViewById(R.id.playerView);
    }

    /** 同一段视频重复设置不会重启，换视频才重新准备 */
    public void setVideo(Uri u) {
        if (u == null) return;
        if (u.equals(uri) && player != null) {
            resume();
            return;
        }
        uri = u;
        ensurePlayer();
        try {
            player.setMediaItem(MediaItem.fromUri(u));
            player.prepare();
            player.setPlayWhenReady(!paused);
        } catch (Exception ignored) {
        }
    }

    private void ensurePlayer() {
        if (player != null) return;
        player = new ExoPlayer.Builder(getContext()).build();
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.setVolume(0f);
        playerView.setPlayer(player);
    }

    public void clear() {
        uri = null;
        if (player != null) {
            try {
                player.stop();
                player.clearMediaItems();
            } catch (Exception ignored) {
            }
        }
    }

    public void play() {
        resume();
    }

    public void resume() {
        paused = false;
        if (player != null) player.setPlayWhenReady(true);
    }

    public void pause() {
        paused = true;
        if (player != null) player.setPlayWhenReady(false);
    }

    /** 主背景统一走 zoom 封面裁切；该参数保留兼容调用，不做留边显示 */
    public void setContain(boolean contain) {
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (player != null && uri != null) resume();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (player != null) player.pause();
    }

    public void release() {
        if (player != null) {
            try {
                playerView.setPlayer(null);
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        uri = null;
    }
}
