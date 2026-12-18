package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * 播放页的"呼吸光"：用封面主色在屏幕上方铺一层极淡的径向光。
 *
 * 铺底封面本身是糊的、灰的，看久了像蒙了一层雾；
 * 这层光把封面里最鲜的那个色拎出来，慢速呼吸，坐着不动也有生气。
 * 暂停时降到很低的频率，不抢注意力。
 */
public class AuraView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color = 0xFFFFC49B;
    private float strength = 0.5f;
    private boolean playing = true;
    private long base = SystemClock.uptimeMillis();
    private Shader shader;
    private int shaderW = 0, shaderH = 0, shaderColor = 0;
    private boolean framePosted = false;
    private boolean windowVisible = true;
    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            framePosted = false;
            if (canAnimate()) invalidate();
        }
    };

    public AuraView(Context c) {
        this(c, null);
    }

    public AuraView(Context c, android.util.AttributeSet a) {
        super(c, a);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void setColor(int c) {
        if (c == color) return;
        color = c;
        strength = 0.62f;
        base = SystemClock.uptimeMillis();
        invalidate();
    }

    public void setPlaying(boolean on) {
        if (playing == on) return;
        playing = on;
        invalidate();
    }

    private boolean canAnimate() {
        return windowVisible && isAttachedToWindow() && isShown();
    }

    private void wakeFrame() {
        if (!canAnimate()) return;
        if (!framePosted) invalidate();
    }

    private void stopFrame() {
        framePosted = false;
        removeCallbacks(frameTick);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        framePosted = false;
        windowVisible = true;
        wakeFrame();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopFrame();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        windowVisible = visibility == VISIBLE;
        if (windowVisible) wakeFrame(); else stopFrame();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (isShown()) wakeFrame(); else stopFrame();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long t = SystemClock.uptimeMillis() - base;
        float w1 = playing ? 2600f : 9000f;
        float breath = 0.5f + 0.5f * (float) Math.sin(t / w1);
        float cx = w * 0.5f;
        float cy = h * 0.30f;
        float r = Math.max(w, h) * 0.66f;

        // 半径不动、只呼吸透明度：Shader 只建一次，别每帧 new 一个渐变
        if (shader == null || shaderW != w || shaderH != h || shaderColor != color) {
            shader = new RadialGradient(cx, cy, r,
                    (0xFF000000 & 0xFF000000) | (color & 0x00FFFFFF),
                    (color & 0x00FFFFFF), Shader.TileMode.CLAMP);
            shaderW = w;
            shaderH = h;
            shaderColor = color;
        }
        p.setShader(shader);
        p.setAlpha((int) (255 * strength * (0.45f + 0.55f * breath) * 0.34f));
        c.drawCircle(cx, cy, r, p);
        p.setAlpha(255);
        p.setShader(null);

        // 慢速呼吸不需要 30fps：播放时 20fps、暂停 6fps，后台/不可见直接停帧
        if (!framePosted && canAnimate()) {
            framePosted = true;
            postDelayed(frameTick, playing ? 50L : 160L);
        }
    }
}
