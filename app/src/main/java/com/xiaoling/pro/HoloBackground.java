package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * 主背景：暖色雾光。三团很慢漂移的暖光 + 暗角，没有网格、没有扫描线、没有科幻感。
 * 全部 canvas 现画，不占图片资源。
 */
public class HoloBackground extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long start = SystemClock.uptimeMillis();
    private float w, h;
    private LinearGradient baseGrad;
    private RadialGradient g1, g2, g3, vignetteGrad;
    private static final long FRAME_MS = 70L;
    private boolean framePosted = false;
    private boolean windowVisible = true;
    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            framePosted = false;
            if (canAnimate()) invalidate();
        }
    };

    public HoloBackground(Context c) {
        super(c);
        init();
    }

    public HoloBackground(Context c, AttributeSet a) {
        super(c, a);
        init();
    }

    private void init() {
        setLayerType(LAYER_TYPE_HARDWARE, null);
        p.setStyle(Paint.Style.FILL);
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
    protected void onSizeChanged(int width, int height, int oldw, int oldh) {
        super.onSizeChanged(width, height, oldw, oldh);
        w = Math.max(1, width);
        h = Math.max(1, height);
        // 渐变只按尺寸创建一次；每次重绘只平移画布，避免旧版每 70ms new 五个 Shader 造成 GC/CPU 抖动
        baseGrad = new LinearGradient(0, 0, w * 0.4f, h,
                new int[]{0xFF1B1517, 0xFF181215, 0xFF120E10}, null, Shader.TileMode.CLAMP);
        g1 = new RadialGradient(0, 0, w * 1.0f,
                new int[]{0x4DFFB387, 0x1FFFB387, 0x00FFB387}, null, Shader.TileMode.CLAMP);
        g2 = new RadialGradient(0, 0, w * 0.95f,
                new int[]{0x40FF8FA8, 0x18FF8FA8, 0x00FF8FA8}, null, Shader.TileMode.CLAMP);
        g3 = new RadialGradient(0, 0, w * 0.85f,
                new int[]{0x1FFFFAF3, 0x0BFFFAF3, 0x00FFFAF3}, null, Shader.TileMode.CLAMP);
        vignetteGrad = new RadialGradient(0, 0, Math.max(w, h) * 0.78f,
                new int[]{0x00000000, 0x00000000, 0x66000000}, new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP);
    }

    private void drawBlob(Canvas c, RadialGradient g, float cx, float cy) {
        p.setShader(g);
        c.save();
        c.translate(cx, cy);
        c.drawRect(-cx, -cy, w - cx, h - cy, p);
        c.restore();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (w <= 0 || h <= 0 || baseGrad == null) return;

        double t = ((SystemClock.uptimeMillis() - start) % 42000L) / 42000.0;
        double a = t * Math.PI * 2;

        // 暖灰底：像一张微微发光的纸，不像太空舱
        p.setShader(baseGrad);
        c.drawRect(0, 0, w, h, p);

        // 暖光 1：杏色，左上慢漂
        float c1x = (float) (w * (0.26 + 0.07 * Math.sin(a)));
        float c1y = (float) (h * (0.16 + 0.03 * Math.cos(a)));
        drawBlob(c, g1, c1x, c1y);

        // 暖光 2：玫瑰粉，右中
        float c2x = (float) (w * (0.82 + 0.06 * Math.cos(a * 0.7)));
        float c2y = (float) (h * (0.58 + 0.05 * Math.sin(a * 0.7)));
        drawBlob(c, g2, c2x, c2y);

        // 暖光 3：淡淡的奶白，底部提亮
        drawBlob(c, g3, w * 0.5f, h * 1.02f);

        // 暗角，让内容浮起来
        p.setShader(vignetteGrad);
        c.save();
        c.translate(w * 0.5f, h * 0.42f);
        c.drawRect(-w * 0.5f, -h * 0.42f, w * 0.5f, h * 0.58f, p);
        c.restore();
        p.setShader(null);

        scheduleNextFrame();
    }

    private void scheduleNextFrame() {
        if (framePosted || !canAnimate()) return;
        framePosted = true;
        postDelayed(frameTick, FRAME_MS);
    }
}