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
 * 小灵桌宠：按 DeepSeek 官方蓝鲸的「呆呆」模样重画的立体蓝鲸——
 * 圆滚滚的钴蓝身体、大白肚皮、标志性的逗号眼斑 + 小圆点瞳孔、上翘的鲸尾。
 * 全部用 Canvas 矢量绘制，带液态玻璃高光、柔和体积渐变与轻动画；
 * 聆听时会泛起一圈圈声波、尾巴加速摆动；思考时冒出小气泡。
 */
public class AiPetView extends View {

    private final Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bellyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path body = new Path();
    private final Path tail = new Path();
    private final Path belly = new Path();
    private final Path eye = new Path();
    private final Path gloss = new Path();
    private final Path rim = new Path();
    private final RectF oval = new RectF();

    private Shader bodyGrad;
    private Shader tailGrad;
    private Shader bellyGrad;
    private Shader eyeGrad;
    private Shader glossGrad;
    private Shader glowGrad;
    private Shader ringGrad;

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
        bellyPaint.setStyle(Paint.Style.FILL);
        eyePaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);
        glossPaint.setStyle(Paint.Style.STROKE);
        glossPaint.setStrokeCap(Paint.Cap.ROUND);
        glossPaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        glowPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
    }

    public void setAnimated(boolean a) {
        if (animated != a) {
            animated = a;
            invalidate();
        }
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

    private void buildPaths() {
        // 鲸尾（在身体后层，绕尾根小幅摆动）
        tail.reset();
        tail.moveTo(.640f * s, .500f * s);
        tail.cubicTo(.652f * s, .410f * s, .640f * s, .300f * s, .654f * s, .242f * s);
        tail.cubicTo(.658f * s, .202f * s, .674f * s, .190f * s, .694f * s, .198f * s);
        tail.cubicTo(.724f * s, .240f * s, .742f * s, .290f * s, .772f * s, .325f * s);
        tail.cubicTo(.795f * s, .310f * s, .818f * s, .282f * s, .845f * s, .270f * s);
        tail.cubicTo(.875f * s, .252f * s, .902f * s, .262f * s, .922f * s, .276f * s);
        tail.cubicTo(.910f * s, .335f * s, .878f * s, .380f * s, .836f * s, .402f * s);
        tail.cubicTo(.816f * s, .412f * s, .800f * s, .424f * s, .788f * s, .446f * s);
        tail.cubicTo(.770f * s, .485f * s, .740f * s, .515f * s, .700f * s, .530f * s);
        tail.close();

        // 圆滚滚的鲸身（左侧大圆头 + 背部小驼峰 + 右下小尾鳍）
        body.reset();
        body.moveTo(.112f * s, .478f * s);
        body.cubicTo(.112f * s, .352f * s, .206f * s, .262f * s, .345f * s, .238f * s);
        body.cubicTo(.398f * s, .228f * s, .445f * s, .232f * s, .474f * s, .223f * s);
        body.cubicTo(.500f * s, .212f * s, .526f * s, .202f * s, .548f * s, .207f * s);
        body.cubicTo(.548f * s, .228f * s, .540f * s, .248f * s, .556f * s, .265f * s);
        body.cubicTo(.594f * s, .305f * s, .636f * s, .342f * s, .684f * s, .389f * s);
        body.cubicTo(.736f * s, .438f * s, .784f * s, .502f * s, .796f * s, .575f * s);
        body.cubicTo(.808f * s, .630f * s, .792f * s, .680f * s, .768f * s, .716f * s);
        body.cubicTo(.756f * s, .738f * s, .736f * s, .746f * s, .712f * s, .732f * s);
        body.cubicTo(.680f * s, .718f * s, .640f * s, .716f * s, .606f * s, .736f * s);
        body.cubicTo(.555f * s, .775f * s, .470f * s, .798f * s, .376f * s, .786f * s);
        body.cubicTo(.262f * s, .772f * s, .162f * s, .706f * s, .124f * s, .606f * s);
        body.cubicTo(.104f * s, .556f * s, .106f * s, .512f * s, .112f * s, .478f * s);
        body.close();

        // 白色大肚皮：从左上沿内弧滑到右下，露出一点蓝色胸鳍的小缺口
        belly.reset();
        belly.moveTo(.166f * s, .438f * s);
        belly.cubicTo(.154f * s, .506f * s, .192f * s, .602f * s, .262f * s, .666f * s);
        belly.cubicTo(.306f * s, .706f * s, .342f * s, .722f * s, .366f * s, .710f * s);
        belly.cubicTo(.386f * s, .700f * s, .372f * s, .674f * s, .392f * s, .652f * s);
        belly.cubicTo(.410f * s, .634f * s, .436f * s, .652f * s, .462f * s, .672f * s);
        belly.cubicTo(.512f * s, .712f * s, .566f * s, .734f * s, .610f * s, .742f * s);
        belly.cubicTo(.536f * s, .670f * s, .462f * s, .586f * s, .392f * s, .516f * s);
        belly.cubicTo(.320f * s, .448f * s, .234f * s, .410f * s, .166f * s, .438f * s);
        belly.close();

        // DeepSeek 标志性「逗号眼斑」
        eye.reset();
        eye.moveTo(.548f * s, .438f * s);
        eye.cubicTo(.580f * s, .420f * s, .622f * s, .442f * s, .650f * s, .472f * s);
        eye.cubicTo(.674f * s, .498f * s, .678f * s, .530f * s, .656f * s, .550f * s);
        eye.cubicTo(.632f * s, .572f * s, .604f * s, .554f * s, .584f * s, .524f * s);
        eye.cubicTo(.566f * s, .496f * s, .554f * s, .466f * s, .548f * s, .438f * s);
        eye.close();

        // 左上玻璃高光弧
        gloss.reset();
        gloss.moveTo(.185f * s, .405f * s);
        gloss.cubicTo(.204f * s, .316f * s, .286f * s, .266f * s, .386f * s, .252f * s);

        // 右下轮廓的冰蓝轮廓光
        rim.reset();
        rim.moveTo(.752f * s, .466f * s);
        rim.cubicTo(.786f * s, .512f * s, .800f * s, .565f * s, .788f * s, .618f * s);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        s = Math.min(w, h);
        buildPaths();

        bodyGrad = new LinearGradient(.20f * s, .20f * s, .76f * s, .84f * s,
                new int[]{0xFFB4D2FF, 0xFF7C9DFF, 0xFF506FFF, 0xFF304AD2, 0xFF243AA8},
                new float[]{0f, .22f, .52f, .82f, 1f}, Shader.TileMode.CLAMP);
        tailGrad = new LinearGradient(.64f * s, .22f * s, .88f * s, .48f * s,
                new int[]{0xFF8FB0FF, 0xFF5677FF, 0xFF3550D8},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        bellyGrad = new LinearGradient(.20f * s, .42f * s, .56f * s, .76f * s,
                new int[]{0xFFFFFFFF, 0xFFF4F9FF, 0xFFD6E5FF},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        eyeGrad = new LinearGradient(.56f * s, .44f * s, .65f * s, .55f * s,
                new int[]{0xFFFFFFFF, 0xFFE6F0FF},
                null, Shader.TileMode.CLAMP);
        glossGrad = new LinearGradient(.18f * s, .40f * s, .40f * s, .24f * s,
                new int[]{0x00FFFFFF, 0x99FFFFFF, 0x33FFFFFF},
                new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP);
        glowGrad = new RadialGradient(.49f * s, .54f * s, .54f * s,
                new int[]{0x554C7BFF, 0x225B8CFF, 0x00000000},
                new float[]{0f, .58f, 1f}, Shader.TileMode.CLAMP);
        ringGrad = new RadialGradient(.49f * s, .53f * s, .52f * s,
                new int[]{0x00FFFFFF, 0x004C7BFF, 0x66A9C6FF},
                new float[]{0f, .72f, 1f}, Shader.TileMode.CLAMP);
        glossPaint.setStrokeWidth(Math.max(1.2f, s * .020f));
        strokePaint.setStrokeWidth(Math.max(1f, s * .011f));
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
        canvas.drawCircle(ox + .49f * s, oy + .54f * s, .54f * s, glowPaint);
        glowPaint.setShader(null);

        // 聆听声波：向外扩散的两圈蓝色光环
        if (listening) {
            for (int i = 0; i < 2; i++) {
                float p = animated ? (((t / 1300f) + i * 0.5f) % 1f) : (0.25f + i * 0.45f);
                float radius = (.38f + p * .20f) * s;
                int alpha = (int) (150 * (1f - p));
                ringPaint.setColor(0xFF9CC4FF);
                ringPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
                ringPaint.setStrokeWidth(Math.max(1f, s * .016f));
                canvas.drawCircle(ox + .48f * s, oy + .53f * s, radius, ringPaint);
            }
            ringPaint.setAlpha(255);
        }

        float speed = listening ? 380f : 720f;
        float bob = animated ? (float) Math.sin(t / speed) * s * (listening ? .020f : .016f) : 0f;
        float tilt = animated ? (float) Math.sin(t / 1550.0) * (listening ? 3.4f : 2.0f) : 0f;

        canvas.save();
        // 留一点边距，让声波和思考气泡不被裁掉
        canvas.translate(ox + .49f * s, oy + .52f * s + bob);
        canvas.rotate(tilt);
        float fit = .92f;
        canvas.scale(fit, fit);
        canvas.translate(-.49f * s, -.52f * s);

        // 鲸尾：聆听时摇摆更快更开心
        float wagAmp = animated ? (listening ? 8.5f : 4.2f) : 0f;
        float wag = animated ? (float) Math.sin(t / (listening ? 230.0 : 620.0)) * wagAmp : 0f;
        canvas.save();
        canvas.rotate(wag, .716f * s, .402f * s);
        tailPaint.setShader(tailGrad);
        canvas.drawPath(tail, tailPaint);
        tailPaint.setShader(null);
        strokePaint.setShader(null);
        strokePaint.setColor(0x4DD9F1FF);
        canvas.drawPath(tail, strokePaint);
        canvas.restore();

        // 身体渐变体积
        bodyPaint.setShader(bodyGrad);
        canvas.drawPath(body, bodyPaint);
        bodyPaint.setShader(null);

        // 白色大肚皮
        bellyPaint.setShader(bellyGrad);
        canvas.drawPath(belly, bellyPaint);
        bellyPaint.setShader(null);

        // 左上液态玻璃高光弧 + 小亮点
        glossPaint.setShader(glossGrad);
        canvas.drawPath(gloss, glossPaint);
        glossPaint.setShader(null);
        glossPaint.setColor(0x77FFFFFF);
        glossPaint.setStrokeWidth(Math.max(1.2f, s * .016f));
        canvas.save();
        canvas.rotate(-22f, .292f * s, .315f * s);
        oval.set(.262f * s, .292f * s, .335f * s, .322f * s);
        canvas.drawOval(oval, glossPaint);
        canvas.restore();

        // 右下冰蓝轮廓光
        strokePaint.setColor(0x55BBD6FF);
        canvas.drawPath(rim, strokePaint);
        // 身体细微描边（让鲸身在浅色壁纸上也清晰）
        strokePaint.setColor(0x383B5DFF);
        canvas.drawPath(body, strokePaint);

        // 逗号眼斑 + 圆点瞳孔（会眨眼，聆听时稍微睁大）
        float blink = 1f;
        if (animated) {
            float cyc = t % 4200f;
            if (cyc < 140f) {
                blink = 1f - .92f * (float) Math.sin(Math.PI * cyc / 140f);
                blink = Math.max(0.08f, blink);
            } else if (cyc > 520f && cyc < 630f) {
                float k = (cyc - 520f) / 110f;
                blink = 1f - .88f * (float) Math.sin(Math.PI * k);
                blink = Math.max(0.10f, blink);
            }
        }
        float eyeScale = listening ? 1.06f : 1f;
        canvas.save();
        canvas.scale(eyeScale, eyeScale * blink, .606f * s, .494f * s);
        eyePaint.setShader(eyeGrad);
        canvas.drawPath(eye, eyePaint);
        eyePaint.setShader(null);
        dotPaint.setColor(0xF2FFFFFF);
        canvas.drawCircle(.541f * s, .486f * s, .0165f * s, dotPaint);
        // 瞳孔里一点蓝灰小高光，让“呆呆”的眼神更灵动
        dotPaint.setColor(0x668DA8FF);
        canvas.drawCircle(.544f * s, .489f * s, .0052f * s, dotPaint);
        canvas.restore();

        // 头顶柔光小亮点（玻璃质感）
        glossPaint.setStyle(Paint.Style.FILL);
        glossPaint.setColor(0x40FFFFFF);
        canvas.drawCircle(.226f * s, .342f * s, .036f * s, glossPaint);
        glossPaint.setStyle(Paint.Style.STROKE);

        // 思考中的小气泡（DeepSeek 蓝白）
        if (thinking) {
            for (int i = 0; i < 3; i++) {
                float ph = animated ? (float) Math.sin(t / 300.0 - i * 0.85) : 0f;
                float cx = (.755f + i * .052f) * s;
                float cy = (.205f - i * .012f + ph * .014f) * s;
                int alpha = 150 + i * 42;
                dotPaint.setColor(0xFF7FA2FF);
                dotPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
                canvas.drawCircle(cx, cy, (.024f - i * .004f) * s, dotPaint);
                dotPaint.setColor(0xCCFFFFFF);
                dotPaint.setAlpha(Math.max(0, Math.min(255, alpha + 30)));
                canvas.drawCircle(cx - .007f * s, cy - .007f * s, (.0085f - i * .0014f) * s, dotPaint);
            }
            dotPaint.setAlpha(255);
        }

        canvas.restore();
        dotPaint.setAlpha(255);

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