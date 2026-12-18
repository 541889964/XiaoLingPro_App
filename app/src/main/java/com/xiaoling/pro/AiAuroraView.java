package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/** 小灵 AI 的流动极光背景：四团深空色缓慢漂移 + 星点 + 上下暗角，给玻璃卡片和光球垫出层次。 */
public class AiAuroraView extends View {

    private final Paint bgPaint = new Paint();
    private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vignettePaint = new Paint();
    private RadialGradient g1, g2, g3, g4;
    private LinearGradient vignette;
    private float w, h;
    private final float[] stars = new float[64];
    private long last = 0;

    public AiAuroraView(Context c) {
        super(c);
        init();
    }

    public AiAuroraView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init();
    }

    private void init() {
        bgPaint.setColor(0xFF070811);
        dotPaint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldw, int oldh) {
        super.onSizeChanged(width, height, oldw, oldh);
        w = Math.max(1, width);
        h = Math.max(1, height);
        g1 = new RadialGradient(0, 0, w * 0.86f,
                new int[]{0x885B5CF0, 0x3D5B5CF0, 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        g2 = new RadialGradient(0, 0, w * 0.78f,
                new int[]{0x77A855F7, 0x30A855F7, 0x00000000},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        g3 = new RadialGradient(0, 0, w * 0.74f,
                new int[]{0x4DFF8A5C, 0x1AFF8A5C, 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        g4 = new RadialGradient(0, 0, w * 0.7f,
                new int[]{0x3D22D3EE, 0x1422D3EE, 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        vignette = new LinearGradient(0, 0, 0, h,
                new int[]{0xB3070811, 0x22070811, 0x00070811, 0x66070811, 0xCC070811},
                new float[]{0f, 0.22f, 0.45f, 0.8f, 1f}, Shader.TileMode.CLAMP);
        for (int i = 0; i < stars.length / 2; i++) {
            float fx = (float) ((Math.sin(i * 12.9898 + 1.3) * 43758.5453) % 1.0);
            if (fx < 0) fx = -fx;
            float fy = (float) ((Math.sin(i * 78.233 + 4.1) * 12543.123) % 1.0);
            if (fy < 0) fy = -fy;
            stars[i * 2] = fx;
            stars[i * 2 + 1] = fy;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawRect(0, 0, w, h, bgPaint);
        if (g1 == null) return;
        long now = SystemClock.uptimeMillis();
        float t = now / 1000f;

        // 四团极光缓慢漂移
        float x1 = w * (0.26f + 0.12f * (float) Math.sin(t * 0.17f));
        float y1 = h * (0.30f + 0.08f * (float) Math.cos(t * 0.13f));
        drawBlob(canvas, g1, x1, y1, w * 0.86f);

        float x2 = w * (0.84f + 0.09f * (float) Math.cos(t * 0.11f + 1.2f));
        float y2 = h * (0.24f + 0.08f * (float) Math.sin(t * 0.19f));
        drawBlob(canvas, g2, x2, y2, w * 0.78f);

        float x3 = w * (0.72f + 0.10f * (float) Math.sin(t * 0.15f + 2.1f));
        float y3 = h * (0.74f + 0.07f * (float) Math.cos(t * 0.12f));
        drawBlob(canvas, g3, x3, y3, w * 0.74f);

        float x4 = w * (0.18f + 0.08f * (float) Math.cos(t * 0.14f + 0.6f));
        float y4 = h * (0.80f + 0.06f * (float) Math.sin(t * 0.16f));
        drawBlob(canvas, g4, x4, y4, w * 0.7f);

        // 星点呼吸
        for (int i = 0; i < stars.length / 2; i++) {
            float tw = 0.35f + 0.35f * (float) Math.sin(t * (0.5f + (i % 5) * 0.17f) + i);
            int a = (int) (Math.max(0, tw) * 70);
            dotPaint.setColor((a << 24) | 0xCFD8FF);
            canvas.drawCircle(stars[i * 2] * w, stars[i * 2 + 1] * h,
                    (i % 3 == 0 ? 1.6f : 1.0f) * getResources().getDisplayMetrics().density, dotPaint);
        }

        vignettePaint.setShader(vignette);
        canvas.drawRect(0, 0, w, h, vignettePaint);

        long wait = 30 - (now - last);
        if (wait <= 0) {
            last = now;
            postInvalidateOnAnimation();
        } else {
            postInvalidateDelayed(wait);
        }
    }

    private void drawBlob(Canvas c, RadialGradient g, float x, float y, float r) {
        blobPaint.setShader(g);
        canvasTranslateDraw(c, x, y, r);
    }

    private void canvasTranslateDraw(Canvas c, float x, float y, float r) {
        int save = c.save();
        c.translate(x, y);
        c.drawCircle(0, 0, r, blobPaint);
        c.restoreToCount(save);
    }
}
