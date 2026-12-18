package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * 小灵 AI 的立体光球：流动的极光球面 + 球体明暗 + 玻璃高光弧 + 环绕光点，
 * 用纯 Canvas 画出有体积感的 3D 观感，不依赖第三方库。
 */
public class AiOrbView extends View {

    private final Paint spherePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final Path star = new Path();
    private final Path clipPath = new Path();
    private final RectF arcRect = new RectF();
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private SweepGradient sweep;
    private RadialGradient glowGrad;
    private RadialGradient shadeGrad;
    private RadialGradient dotGrad;

    private float cx, cy, radius;
    private boolean animated = true;
    private long lastFrame = 0;

    public AiOrbView(Context c) {
        super(c);
        init();
    }

    public AiOrbView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        spherePaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
        shadePaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(0x66FFFFFF);
        specPaint.setStyle(Paint.Style.STROKE);
        specPaint.setColor(0xB3FFFFFF);
        specPaint.setStrokeCap(Paint.Cap.ROUND);
        starPaint.setStyle(Paint.Style.FILL);
        starPaint.setColor(0xF2FFFFFF);
        dotPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setColor(0xCCFFFFFF);
        corePaint.setColor(0xFFFFFFFF);
    }

    public void setAnimated(boolean a) {
        animated = a;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        cx = w / 2f;
        cy = h / 2f;
        radius = Math.min(w, h) * 0.335f;
        float r = Math.max(1f, radius);
        sweep = new SweepGradient(cx, cy, new int[]{
                0xFF9A8CFF, 0xFF5B5CF0, 0xFF22D3EE, 0xFFA855F7, 0xFFFF8A5C, 0xFF9A8CFF},
                null);
        glowGrad = new RadialGradient(cx, cy, r * 1.68f,
                new int[]{0x705B5CF0, 0x385B5CF0, 0x00000000},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        shadeGrad = new RadialGradient(cx - r * 0.34f, cy - r * 0.38f, r * 1.72f,
                new int[]{0x99FFFFFF, 0x40FFFFFF, 0x00FFFFFF, 0x5A000000, 0xAA04020D},
                new float[]{0f, 0.2f, 0.48f, 0.82f, 1f}, Shader.TileMode.CLAMP);
        dotGrad = new RadialGradient(0, 0, r * 0.5f,
                new int[]{0xB3FFFFFF, 0x66D9CCFF, 0x00000000},
                new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
        strokePaint.setStrokeWidth(Math.max(1f, r * 0.034f));
        specPaint.setStrokeWidth(Math.max(1.4f, r * 0.072f));
    }

    private void buildStar(float outer) {
        star.reset();
        float inner = outer * 0.31f;
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(-90 + i * 45);
            float rr = (i % 2 == 0) ? outer : inner;
            float x = cx + (float) Math.cos(a) * rr;
            float y = cy + (float) Math.sin(a) * rr;
            if (i == 0) star.moveTo(x, y);
            else star.lineTo(x, y);
        }
        star.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (radius <= 0 || sweep == null) return;
        long now = SystemClock.uptimeMillis();
        float deg = (now % 26000L) / 26000f * 360f;
        float pulse = 1f + 0.025f * (float) Math.sin(now / 900f);

        // 外层极光晕
        glowPaint.setShader(glowGrad);
        canvas.drawCircle(cx, cy, radius * 1.64f, glowPaint);

        // 球面：旋转的极光色带 + 左上高光/右下暗部
        matrix.setRotate(deg, cx, cy);
        sweep.setLocalMatrix(matrix);
        spherePaint.setShader(sweep);
        canvas.save();
        clipPath.reset();
        clipPath.addCircle(cx, cy, radius, Path.Direction.CW);
        canvas.clipPath(clipPath);
        canvas.drawCircle(cx, cy, radius, spherePaint);
        shadePaint.setShader(shadeGrad);
        canvas.drawCircle(cx, cy, radius, shadePaint);
        canvas.restore();

        // 玻璃边缘反射
        canvas.drawCircle(cx, cy, radius - strokePaint.getStrokeWidth() * 0.5f, strokePaint);

        // 上方镜面高光弧
        arcRect.set(cx - radius * 0.78f, cy - radius * 0.78f,
                cx + radius * 0.78f, cy + radius * 0.78f);
        canvas.drawArc(arcRect, 202, 56, false, specPaint);
        specPaint.setAlpha(90);
        canvas.drawArc(arcRect, 28, 30, false, specPaint);
        specPaint.setAlpha(255);

        // 小高光点
        canvas.drawCircle(cx - radius * 0.4f, cy - radius * 0.42f, radius * 0.105f, highlightPaint);

        // 中心四角星
        buildStar(radius * 0.36f * pulse);
        canvas.drawPath(star, starPaint);

        // 环绕光点
        double orbA = Math.toRadians(deg * 1.25 + 40);
        float ox = cx + (float) Math.cos(orbA) * radius * 1.2f;
        float oy = cy + (float) Math.sin(orbA) * radius * 1.2f;
        dotPaint.setShader(dotGrad);
        canvas.save();
        canvas.translate(ox, oy);
        canvas.drawCircle(0, 0, radius * 0.5f, dotPaint);
        canvas.restore();
        canvas.drawCircle(ox, oy, Math.max(1.5f, radius * 0.055f), corePaint);

        if (animated) {
            long wait = 30 - (now - lastFrame);
            if (wait <= 0) {
                lastFrame = now;
                postInvalidateOnAnimation();
            } else {
                postInvalidateDelayed(wait);
            }
        }
    }
}
