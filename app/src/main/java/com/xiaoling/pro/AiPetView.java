package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * 小灵的可爱鲸鱼桌宠形象：圆滚滚的蓝色小鲸鱼，带 3D 体积高光、腮红、会眨的眼睛、
 * 会摆动的尾巴和喷水小水花。所有元素纯 Canvas 绘制，不依赖图片资源。
 */
public class AiPetView extends View {

    private final Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint finPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bellyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blushPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mouthPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path tail = new Path();
    private final Path fin = new Path();
    private final Path smile = new Path();
    private final Path bodyClipPath = new Path();
    private final RectF oval = new RectF();
    private final RectF clip = new RectF();

    private Shader bodyGrad;
    private Shader tailGrad;
    private Shader bellyGrad;
    private Shader glossGrad;
    private Shader shadeGrad;
    private Shader glowGrad;

    private float s = 1f;
    private boolean animated = true;
    private boolean listening = false;
    private boolean thinking = false;
    private long born = SystemClock.uptimeMillis();
    private long lastFrame = 0;

    public AiPetView(Context c) {
        super(c);
        init();
    }

    public AiPetView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        bodyPaint.setStyle(Paint.Style.FILL);
        tailPaint.setStyle(Paint.Style.FILL);
        finPaint.setStyle(Paint.Style.FILL);
        bellyPaint.setStyle(Paint.Style.FILL);
        glossPaint.setStyle(Paint.Style.FILL);
        shadePaint.setStyle(Paint.Style.FILL);
        outlinePaint.setStyle(Paint.Style.STROKE);
        outlinePaint.setColor(0x66D9F4FF);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(0xB3FFFFFF);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        eyePaint.setStyle(Paint.Style.FILL);
        eyePaint.setColor(0xFF0B1B45);
        blushPaint.setStyle(Paint.Style.FILL);
        blushPaint.setColor(0x66FF8DB4);
        mouthPaint.setStyle(Paint.Style.STROKE);
        mouthPaint.setColor(0xFF1B356F);
        mouthPaint.setStrokeCap(Paint.Cap.ROUND);
        mouthPaint.setStrokeJoin(Paint.Join.ROUND);
        spoutPaint.setStyle(Paint.Style.FILL);
        spoutPaint.setColor(0xFFBDEBFF);
        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(0xE6FFFFFF);
        glowPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setStyle(Paint.Style.FILL);
    }

    public void setAnimated(boolean a) {
        animated = a;
        invalidate();
    }

    public void setListening(boolean v) {
        if (listening != v) {
            listening = v;
            invalidate();
        }
    }

    public void setThinking(boolean v) {
        if (thinking != v) {
            thinking = v;
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        s = Math.min(w, h);
        float x = (w - s) / 2f;
        float y = (h - s) / 2f;
        // 注意：所有 shader 坐标都相对 view 原点；绘制时用 canvas.translate 对齐居中
        float ox = x, oy = y;
        // 身体相关渐变画在 translate(ox, oy) 之后的局部坐标里，这里不要加偏移
        bodyGrad = new LinearGradient(.18f * s, .26f * s, .70f * s, .90f * s,
                new int[]{0xFFCDF2FF, 0xFF86D0FF, 0xFF3F93F8, 0xFF1D56D8},
                new float[]{0f, .26f, .66f, 1f}, Shader.TileMode.CLAMP);
        tailGrad = new LinearGradient(.72f * s, .30f * s, .96f * s, .68f * s,
                new int[]{0xFF73C4FF, 0xFF2E83F4, 0xFF1B4FCE},
                new float[]{0f, .58f, 1f}, Shader.TileMode.CLAMP);
        bellyGrad = new RadialGradient(.43f * s, .69f * s, .27f * s,
                new int[]{0xFFF7FDFF, 0xFFDDF5FF, 0xFFA9DFFF},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        glossGrad = new RadialGradient(.31f * s, .39f * s, .43f * s,
                new int[]{0x99FFFFFF, 0x33FFFFFF, 0x00FFFFFF},
                new float[]{0f, .42f, 1f}, Shader.TileMode.CLAMP);
        shadeGrad = new LinearGradient(0, .52f * s, 0, .90f * s,
                new int[]{0x00102970, 0x66102970}, null, Shader.TileMode.CLAMP);
        // 柔光画在 translate 之前，使用整张 view 的坐标系
        glowGrad = new RadialGradient(ox + .48f * s, oy + .56f * s, .56f * s,
                new int[]{0x664FA8FF, 0x1F4FA8FF, 0x00000000},
                new float[]{0f, .58f, 1f}, Shader.TileMode.CLAMP);
        outlinePaint.setStrokeWidth(Math.max(1f, s * .016f));
        strokePaint.setStrokeWidth(Math.max(1.2f, s * .022f));
        mouthPaint.setStrokeWidth(Math.max(1.2f, s * .021f));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (s <= 0 || bodyGrad == null) return;
        long now = SystemClock.uptimeMillis();
        float t = animated ? (now - born) : 0f;

        float w = getWidth(), h = getHeight();
        float ox = (w - s) / 2f, oy = (h - s) / 2f;

        // 外层柔光
        glowPaint.setShader(glowGrad);
        canvas.drawCircle(ox + .48f * s, oy + .56f * s, .56f * s, glowPaint);

        // 轻微上下漂浮 + 偶尔歪头
        float bob = animated ? (float) Math.sin(t / 620.0) * s * .024f : 0f;
        float tilt = animated ? (float) Math.sin(t / 1380.0) * 2.4f : 0f;
        canvas.save();
        canvas.translate(ox, oy);
        canvas.translate(.48f * s, .55f * s + bob);
        canvas.rotate(tilt);
        canvas.translate(-.48f * s, -.55f * s);

        // 尾巴（在身体后面，左右摆动）
        float wag = animated
                ? (float) Math.sin(t / (listening ? 160.0 : 500.0)) * (listening ? 10f : 6f)
                : 0f;
        canvas.save();
        canvas.rotate(wag, .70f * s, .56f * s);
        tail.reset();
        tail.moveTo(.67f * s, .545f * s);
        tail.cubicTo(.78f * s, .515f * s, .855f * s, .42f * s, .905f * s, .305f * s);
        tail.cubicTo(.965f * s, .325f * s, .975f * s, .42f * s, .865f * s, .535f * s);
        tail.cubicTo(.965f * s, .545f * s, .995f * s, .62f * s, .955f * s, .69f * s);
        tail.cubicTo(.88f * s, .70f * s, .80f * s, .63f * s, .70f * s, .62f * s);
        tail.close();
        tailPaint.setShader(tailGrad);
        canvas.drawPath(tail, tailPaint);
        tailPaint.setShader(null);
        tailPaint.setStyle(Paint.Style.STROKE);
        tailPaint.setStrokeWidth(Math.max(1f, s * .015f));
        tailPaint.setColor(0x55D9F4FF);
        canvas.drawPath(tail, tailPaint);
        tailPaint.setStyle(Paint.Style.FILL);
        canvas.restore();

        // 身体：圆滚滚的椭圆 + 左上高光 + 右下暗部
        clip.set(.08f * s, .295f * s, .80f * s, .865f * s);
        bodyPaint.setShader(bodyGrad);
        canvas.drawOval(clip, bodyPaint);
        bodyPaint.setShader(null);

        int save = canvas.save();
        oval.set(clip);
        canvas.clipRect(oval); // 先裁矩形，再用椭圆路径裁一次更平滑
        bodyClipPath.reset();
        bodyClipPath.addOval(clip, Path.Direction.CW);
        canvas.clipPath(bodyClipPath);

        glossPaint.setShader(glossGrad);
        canvas.drawCircle(.31f * s, .39f * s, .43f * s, glossPaint);
        glossPaint.setShader(null);

        shadePaint.setShader(shadeGrad);
        canvas.drawRect(.06f * s, .50f * s, .82f * s, .87f * s, shadePaint);
        shadePaint.setShader(null);

        // 白色肚皮
        oval.set(.21f * s, .62f * s, .67f * s, .87f * s);
        bellyPaint.setShader(bellyGrad);
        canvas.drawOval(oval, bellyPaint);
        bellyPaint.setShader(null);
        canvas.restoreToCount(save);

        // 身体描边与玻璃高光弧
        canvas.drawOval(clip, outlinePaint);
        oval.set(.15f * s, .33f * s, .56f * s, .62f * s);
        canvas.drawArc(oval, 198, 58, false, strokePaint);

        // 小胸鳍（身体前方）
        float finWave = animated ? (float) Math.sin(t / 430.0) * 4f : 0f;
        canvas.save();
        canvas.rotate(finWave, .27f * s, .68f * s);
        fin.reset();
        fin.moveTo(.25f * s, .64f * s);
        fin.cubicTo(.18f * s, .67f * s, .105f * s, .735f * s, .115f * s, .80f * s);
        fin.cubicTo(.175f * s, .82f * s, .245f * s, .77f * s, .295f * s, .72f * s);
        fin.close();
        finPaint.setColor(0xFF57A9FF);
        canvas.drawPath(fin, finPaint);
        canvas.restore();

        // 腮红
        oval.set(.245f * s, .66f * s, .325f * s, .73f * s);
        canvas.drawOval(oval, blushPaint);
        oval.set(.595f * s, .66f * s, .675f * s, .73f * s);
        canvas.drawOval(oval, blushPaint);

        // 眼睛：大眼珠 + 两点高光，周期性眨眼
        float blink = 1f;
        if (animated) {
            float cyc = t % 3600f;
            if (cyc < 135f) {
                blink = 1f - .9f * (float) Math.sin(Math.PI * cyc / 135f);
                blink = Math.max(0.12f, blink);
            }
        }
        float eyeRx = s * (listening ? .052f : .047f);
        float eyeRy = s * (listening ? .063f : .056f) * blink;
        drawEye(canvas, .338f * s, .585f * s, eyeRx, eyeRy, blink);
        drawEye(canvas, .558f * s, .585f * s, eyeRx, eyeRy, blink);

        // 嘴巴：平常微笑，听你说话时张成小圆圈
        if (listening) {
            mouthPaint.setStyle(Paint.Style.FILL);
            oval.set(.418f * s, .665f * s, .478f * s, .725f * s);
            canvas.drawOval(oval, eyePaint);
            oval.set(.435f * s, .696f * s, .465f * s, .719f * s);
            canvas.drawOval(oval, blushPaint);
        } else {
            smile.reset();
            smile.moveTo(.413f * s, .672f * s);
            smile.quadTo(.448f * s, .705f * s, .483f * s, .672f * s);
            canvas.drawPath(smile, mouthPaint);
        }

        // 头顶喷水小水花
        int drops = 3;
        for (int i = 0; i < drops; i++) {
            float p = animated ? (((t / 1900f) + i * 0.34f) % 1f) : (0.25f + i * 0.22f);
            float spread = (i - 1) * .052f * s * (.45f + p * .72f);
            float rise = p * s * (listening ? .17f : .13f);
            float cx = .435f * s + spread;
            float cy = .285f * s - rise;
            int alpha = (int) (235 * (1f - p * .72f));
            spoutPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
            canvas.drawCircle(cx, cy, s * .017f * (1f - p * .3f), spoutPaint);
        }
        spoutPaint.setAlpha(255);

        // 思考中的三个小气泡
        if (thinking) {
            for (int i = 0; i < 3; i++) {
                float ph = animated ? (float) Math.sin(t / 260.0 - i * 0.9) : 0f;
                float cx = (.635f + i * .048f) * s;
                float cy = .225f * s + ph * s * .018f;
                dotPaint.setAlpha(130 + i * 45);
                canvas.drawCircle(cx, cy, s * .017f, dotPaint);
            }
            dotPaint.setAlpha(255);
        }

        canvas.restore();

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

    private void drawEye(Canvas canvas, float cx, float cy, float rx, float ry, float blink) {
        oval.set(cx - rx, cy - ry, cx + rx, cy + ry);
        canvas.drawOval(oval, eyePaint);
        if (blink > 0.35f) {
            oval.set(cx - rx * .52f, cy - ry * .62f, cx - rx * .52f + rx * .46f,
                    cy - ry * .62f + ry * .42f);
            // 用独立白色绘制高光后恢复眼睛颜色
            highlightPaint.setColor(0xF2FFFFFF);
            canvas.drawOval(oval, highlightPaint);
            highlightPaint.setColor(0x99FFFFFF);
            canvas.drawCircle(cx + rx * .34f, cy + ry * .26f, rx * .18f, highlightPaint);
            eyePaint.setColor(0xFF0B1B45);
        }
    }
}