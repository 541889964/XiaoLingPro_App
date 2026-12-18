package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * 小灵 AI 的「深海微光」背景：
 * 不透明深海军蓝渐变打底（不再让桌面壁纸透上来把颜色搅浑），
 * 右上冰青、左侧星蓝、底部靛紫三团柔光缓慢呼吸，再叠两条极淡的水波和上浮微粒，
 * 和桌宠大肥鱼的鲸鱼蓝保持同一套色系。
 */
public class AiAuroraView extends View {

    private final Paint bgPaint = new Paint();
    private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vignettePaint = new Paint();

    private LinearGradient baseGradient;
    private LinearGradient vignette;
    private RadialGradient gCyan, gBlue, gViolet, gIndigo;
    private float w, h;
    private final float[] bubbles = new float[36];
    private final Path wavePath0 = new Path();
    private final Path wavePath1 = new Path();
    // 极光是很慢的环境动效，15fps 足够顺滑；后台/不可见时彻底停帧，避免在游戏后面持续烧 CPU
    private static final long FRAME_MS = 66L;
    private boolean framePosted = false;
    private boolean windowVisible = true;
    private boolean paused = false;
    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            framePosted = false;
            if (canAnimate()) invalidate();
        }
    };

    public AiAuroraView(Context c) {
        super(c);
        init();
    }

    public AiAuroraView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init();
    }

    private void init() {
        bgPaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldw, int oldh) {
        super.onSizeChanged(width, height, oldw, oldh);
        w = Math.max(1, width);
        h = Math.max(1, height);
        baseGradient = new LinearGradient(0, 0, 0, h,
                new int[]{0xFF040814, 0xFF061024, 0xFF08162C, 0xFF050C1D},
                new float[]{0f, 0.38f, 0.74f, 1f}, Shader.TileMode.CLAMP);
        gCyan = new RadialGradient(0, 0, w * 0.66f,
                new int[]{0x4D22D3EE, 0x1F22D3EE, 0x0022D3EE},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        gBlue = new RadialGradient(0, 0, w * 0.78f,
                new int[]{0x443B82F6, 0x1C3B82F6, 0x003B82F6},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        gViolet = new RadialGradient(0, 0, w * 0.7f,
                new int[]{0x338B5CF6, 0x168B5CF6, 0x008B5CF6},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        gIndigo = new RadialGradient(0, 0, w * 0.62f,
                new int[]{0x306366F1, 0x146366F1, 0x006366F1},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
        vignette = new LinearGradient(0, 0, 0, h,
                new int[]{0x66030A18, 0x00030A18, 0x00030A18, 0x77030A18},
                new float[]{0f, 0.18f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        for (int i = 0; i < bubbles.length / 3; i++) {
            bubbles[i * 3] = pseudo(i * 3 + 1);
            bubbles[i * 3 + 1] = pseudo(i * 3 + 2);
            bubbles[i * 3 + 2] = 0.5f + pseudo(i * 3 + 3) * 1.5f;
        }
    }

    private boolean canAnimate() {
        return !paused && windowVisible && isAttachedToWindow() && isShown();
    }

    /** Activity onStop/onStart 直接控制，确保退后台（尤其切去游戏）时极光背景一帧都不画。 */
    public void setPaused(boolean p) {
        if (paused == p) return;
        paused = p;
        if (paused) stopFrame(); else wakeFrame();
    }

    private void wakeFrame() {
        if (!canAnimate()) return;
        if (!framePosted) invalidate();
    }

    private void stopFrame() {
        framePosted = false;
        removeCallbacks(frameTick);
    }

    private void scheduleNextFrame() {
        if (framePosted || !canAnimate()) return;
        framePosted = true;
        postDelayed(frameTick, FRAME_MS);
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

    private static float pseudo(int i) {
        double v = Math.sin(i * 12.9898 + i * i * 0.173) * 43758.5453;
        v = v - Math.floor(v);
        return (float) v;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (baseGradient == null) return;
        long now = SystemClock.uptimeMillis();
        float t = now / 1000f;

        bgPaint.setShader(baseGradient);
        canvas.drawRect(0, 0, w, h, bgPaint);

        float x1 = w * (0.86f + 0.07f * (float) Math.sin(t * 0.14f));
        float y1 = h * (0.16f + 0.05f * (float) Math.cos(t * 0.12f));
        drawBlob(canvas, gCyan, x1, y1, w * 0.66f);

        float x2 = w * (0.10f + 0.08f * (float) Math.cos(t * 0.11f + 1.1f));
        float y2 = h * (0.34f + 0.07f * (float) Math.sin(t * 0.15f));
        drawBlob(canvas, gBlue, x2, y2, w * 0.78f);

        float x3 = w * (0.82f + 0.06f * (float) Math.cos(t * 0.13f + 2.2f));
        float y3 = h * (0.78f + 0.04f * (float) Math.sin(t * 0.1f));
        drawBlob(canvas, gViolet, x3, y3, w * 0.7f);

        float x4 = w * (0.24f + 0.07f * (float) Math.sin(t * 0.12f + 0.7f));
        float y4 = h * (0.92f + 0.03f * (float) Math.cos(t * 0.11f));
        drawBlob(canvas, gIndigo, x4, y4, w * 0.62f);

        // 两条极淡的水波，给“深海里的小灵”一点流动感，不抢内容
        int save = canvas.save();
        float density = getResources().getDisplayMetrics().density;
        wavePaint.setStrokeWidth(1.1f * density);
        for (int k = 0; k < 2; k++) {
            float baseY = h * (0.52f + k * 0.13f);
            float amp = 11f * density * (1f - k * 0.25f);
            float speed = (k == 0 ? 0.35f : -0.24f);
            Path p = k == 0 ? wavePath0 : wavePath1;
            p.reset();
            int steps = 48;
            for (int i = 0; i <= steps; i++) {
                float fx = i / (float) steps;
                float y = baseY + (float) Math.sin(fx * Math.PI * 4f + t * speed) * amp
                        + (float) Math.sin(fx * Math.PI * 7f - t * speed * 0.6f) * amp * 0.35f;
                if (i == 0) p.moveTo(0, y); else p.lineTo(fx * w, y);
            }
            wavePaint.setColor(k == 0 ? 0x1A7DD3FC : 0x16818CF8);
            canvas.drawPath(p, wavePaint);
        }
        canvas.restoreToCount(save);

        // 上浮的微光气泡
        for (int i = 0; i < bubbles.length / 3; i++) {
            float fx = bubbles[i * 3];
            float phase = bubbles[i * 3 + 1];
            float sp = bubbles[i * 3 + 2];
            float fy = 1f - ((phase + t * 0.008f * sp) % 1f);
            float x = fx * w + (float) Math.sin(t * 0.4f + i) * 6f * density;
            float y = fy * h;
            int alpha = (int) (22 + 26 * (0.5f + 0.5f * (float) Math.sin(t * 0.8f + i * 1.7f)));
            dotPaint.setColor((alpha << 24) | 0x9BE8FF);
            float r = (i % 4 == 0 ? 2.0f : 1.2f) * density;
            canvas.drawCircle(x, y, r, dotPaint);
        }

        vignettePaint.setShader(vignette);
        canvas.drawRect(0, 0, w, h, vignettePaint);

        scheduleNextFrame();
    }

    private void drawBlob(Canvas c, RadialGradient g, float x, float y, float r) {
        blobPaint.setShader(g);
        int save = c.save();
        c.translate(x, y);
        c.drawCircle(0, 0, r, blobPaint);
        c.restoreToCount(save);
    }
}