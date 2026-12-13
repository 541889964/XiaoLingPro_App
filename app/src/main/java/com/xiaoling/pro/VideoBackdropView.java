package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.view.TextureView;
import android.widget.FrameLayout;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.video.VideoSize;

/**
 * 视频底色。
 *
 * 之前用 PlayerView（内部是 SurfaceView），SurfaceView 是单独一层，
 * 和窗口背景、透明布局叠在一起时经常被“挖洞”盖住，表现就是只看到一帧静态画面。
 * 这里改用 TextureView，视频就是普通视图，铺在谁下面就是谁下面，画面实时动。
 *
 * 表面（SurfaceTexture）没就绪时先不装载，等 surfaceAvailable 再 prepare，
 * 避免播放器在空表面上起播、最后冻结成第一帧。
 */
public class VideoBackdropView extends FrameLayout {

    private final TextureView texture;
    private ExoPlayer player;
    private Uri uri;
    private boolean paused;
    private boolean surfaceReady;
    private int videoW = 0, videoH = 0;
    /** true = 完整显示（留边，不裁切）；false = 铺满裁切 */
    private boolean contain = true;

    public VideoBackdropView(Context c) {
        this(c, null);
    }

    /** XML 里用到这个 View，必须有 (Context, AttributeSet) 构造，否则启动直接 InflateException */
    public VideoBackdropView(Context c, android.util.AttributeSet attrs) {
        this(c, attrs, 0);
    }

    public VideoBackdropView(Context c, android.util.AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        setClipChildren(true);
        texture = new TextureView(c);
        texture.setOpaque(false);
        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                surfaceReady = true;
                applyPendingVideo();
                applyCrop();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                applyCrop();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                surfaceReady = false;
                if (player != null) player.pause();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
            }
        });
        addView(texture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    /** 同一段视频重复设置不会重启，换视频才重新准备 */
    public void setVideo(Uri u) {
        if (u == null) return;
        if (u.equals(uri) && player != null) {
            resume();
            return;
        }
        uri = u;
        if (surfaceReady) {
            ensurePlayer();
            try {
                player.setMediaItem(MediaItem.fromUri(u));
                player.prepare();
                player.setPlayWhenReady(!paused);
            } catch (Exception ignored) {
            }
        }
        // 表面没就绪：等 onSurfaceTextureAvailable 里 applyPendingVideo 再装载
    }

    private void applyPendingVideo() {
        if (uri == null) return;
        ensurePlayer();
        try {
            player.setMediaItem(MediaItem.fromUri(uri));
            player.prepare();
            player.setPlayWhenReady(!paused);
        } catch (Exception ignored) {
        }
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

    private void ensurePlayer() {
        if (player != null) return;
        player = new ExoPlayer.Builder(getContext()).build();
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.setVolume(0f);
        player.setVideoTextureView(texture);
        player.addListener(new Player.Listener() {
            @Override
            public void onVideoSizeChanged(VideoSize size) {
                videoW = size.width;
                videoH = size.height;
                applyCrop();
            }
        });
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

    /** 设为 false 才会铺满裁切；默认完整显示，避免用户视频被切掉两边 */
    public void setContain(boolean contain) {
        this.contain = contain;
        applyCrop();
    }

    /**
     * contain：整段视频完整放进区域，比例不同时上下/左右留边；
     * 铺满（cover）：取较大缩放比，裁掉两边，保证不缩小、不留边。
     */
    private void applyCrop() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        int vw = videoW;
        int vh = videoH;
        if (vw <= 0 || vh <= 0) {
            // 尺寸还没回来：远端竖屏壁纸先按 9:16 铺满兜底，避免画面按原生尺寸偏小留边
            vw = 9;
            vh = 16;
        }
        float scale = contain
                ? Math.min(w / (float) vw, h / (float) vh)
                : Math.max(w / (float) vw, h / (float) vh);
        Matrix m = new Matrix();
        m.setScale(scale, scale, w / 2f, h / 2f);
        texture.setTransform(m);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        applyCrop();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (surfaceReady && uri != null) resume();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (player != null) player.pause();
    }

    public void release() {
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        uri = null;
        surfaceReady = false;
    }
}
