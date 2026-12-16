package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * 播放页的「玻璃黑胶」：整张封面就是唱片标签，自己匀速转。
 *
 * 以前是 ImageView 方图 + ObjectAnimator 转整个 View 再叠一张黑胶，方角会戳出圆框、
 * 转起来边界还会被父容器裁。现在所有东西都在一个 View 里按圆心画：
 *  - 封面用圆形 clip 后在 canvas 里旋转，永远不可能露出方角
 *  - 转速带惯性：播放时轻轻加速到 20 秒一圈，暂停时慢慢滑停，不是急刹
 *  - 外圈黑胶 + 纹路 + 会跟着转的高光，顶部一圈玻璃弧光，停下来也有质感
 */
public class VinylView extends View {

    private static final float SPIN_DEG_PER_SEC = 18f;   // 20s / 圈

    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint groove = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gloss = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spindle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    private Bitmap cover;
    private int accent = 0xFFFFB387;
    private float angle = 0f;
    private float vel = 0f;
    private boolean spinning = false;
    private boolean attached = false;
    private long lastFrame = 0L;
    private float labelRatio = 0.78f;   // 封面圆占整个唱片半径的比例

    public VinylView(Context c) {
        super(c);
        groove.setStyle(Paint.Style.STROKE);
        gloss.setStyle(Paint.Style.STROKE);
        rim.setStyle(Paint.Style.STROKE);
        spindle.setStyle(Paint.Style.FILL);
    }

    public void setCover(Bitmap b) {
        cover = b;
        invalidate();
    }

    public void setAccent(int color) {
        accent = color | 0xFF000000;
        invalidate();
    }

    public void setLabelRatio(float r) {
        labelRatio = Math.max(0.6f, Math.min(0.9f, r));
        invalidate();
    }

    /** 播放=轻轻加速转起来，暂停=惯性滑停；不靠 ObjectAnimator，状态怎么切都不突跳 */
    public void setSpinning(boolean on) {
        if (spinning == on) return;
        spinning = on;
        if (on) postInvalidateOnAnimation();
    }

    public boolean isSpinning() {
        return spinning;
    }

    /** 换歌时调用：转一个小角度重新启程，看得出来「换了」 */
    public void kick() {
        vel = Math.max(vel, 120f);
        angle += 12f;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        lastFrame = 0L;
        if (spinning) postInvalidateOnAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        super.onDetachedFromWindow();
    }

    private float dp(float v) {
        return Icons.dp(getContext(), v);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long sys = SystemClock.uptimeMillis();
        if (lastFrame == 0L) lastFrame = sys;
        float dt = Math.max(0f, Math.min(0.05f, (sys - lastFrame) / 1000f));
        lastFrame = sys;

        float target = spinning ? SPIN_DEG_PER_SEC : 0f;
        // 时间常数约 0.35s，起步/停都顺滑，不拖沓
        vel += (target - vel) * Math.min(1f, dt * 2.8f);
        if (Math.abs(vel) < 0.05f && !spinning) vel = 0f;
        angle += vel * dt;
        if (angle >= 360f) angle -= 360f;

        float cx = w / 2f;
        float cy = h / 2f;
        float R = Math.min(w, h) / 2f - dp(2f);
        float outerR = R;
        float coverR = outerR * labelRatio;

        // 1) 身后一圈跟着封面主色的柔光
        haloPaint.setShader(new RadialGradient(cx, cy, outerR * 1.12f,
                (accent & 0x00FFFFFF) | 0x40000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, outerR * 1.12f, haloPaint);
        haloPaint.setShader(null);

        // 2) 黑胶外盘
        disc.setShader(new RadialGradient(cx - outerR * 0.30f, cy - outerR * 0.34f, outerR * 1.55f,
                new int[]{0xFF3A322C, 0xFF231D19, 0xFF0D0B0A, 0xFF050505},
                new float[]{0f, 0.42f, 0.82f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, outerR, disc);
        disc.setShader(null);

        // 3) 纹路 + 随唱片一起转的两道反光（转起来才看得出来外圈在动）
        groove.setStrokeWidth(Math.max(1f, dp(0.9f)));
        for (int i = 0; i < 5; i++) {
            float rr = outerR * (labelRatio + 0.032f + 0.030f * i);
            if (rr >= outerR - dp(1.5f)) break;
            groove.setColor(0x16FFFFFF);
            c.drawCircle(cx, cy, rr, groove);
        }
        int save = c.save();
        c.rotate(angle, cx, cy);
        gloss.setStrokeWidth(outerR * 0.10f);
        gloss.setStrokeCap(Paint.Cap.BUTT);
        gloss.setShader(new LinearGradient(cx - outerR, cy - outerR, cx + outerR, cy + outerR,
                0x00FFFFFF, 0x40FFFFFF, Shader.TileMode.CLAMP));
        for (int a = 0; a < 360; a += 180) {
            rect.set(cx - outerR * 0.925f, cy - outerR * 0.925f,
                    cx + outerR * 0.925f, cy + outerR * 0.925f);
            c.drawArc(rect, a + 18f, 34f, false, gloss);
        }
        gloss.setShader(null);
        c.restoreToCount(save);

        // 4) 封面：圆 clip 里整张图旋转，怎么转都不会露方角
        save = c.save();
        clip.reset();
        clip.addCircle(cx, cy, coverR, Path.Direction.CW);
        c.clipPath(clip);
        if (cover != null && !cover.isRecycled() && cover.getWidth() > 0) {
            int vw = cover.getWidth();
            int vh = cover.getHeight();
            int side = Math.min(vw, vh);
            src.set((vw - side) / 2, (vh - side) / 2, (vw - side) / 2 + side, (vh - side) / 2 + side);
            dst.set(cx - coverR, cy - coverR, cx + coverR, cy + coverR);
            c.save();
            c.rotate(angle, cx, cy);
            c.drawBitmap(cover, src, dst, bmpPaint);
            c.restore();
        } else {
            disc.setShader(new RadialGradient(cx - coverR * 0.3f, cy - coverR * 0.35f, coverR * 1.5f,
                    mix(accent, 0xFFFFFFFF, 0.42f), mix(accent, 0xFF1A1412, 0.66f),
                    Shader.TileMode.CLAMP));
            disc.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, coverR, disc);
            disc.setShader(null);
            // 没封面时的唱片纹
            groove.setColor(0x1FFFFFFF);
            for (int i = 1; i <= 4; i++) {
                c.drawCircle(cx, cy, coverR * (0.18f + i * 0.17f), groove);
            }
        }
        // 封面内缘阴影：把封面「嵌」进黑胶里
        groove.setStrokeWidth(coverR * 0.09f);
        groove.setColor(0x33000000);
        rect.set(cx - coverR, cy - coverR, cx + coverR, cy + coverR);
        c.drawArc(rect, -80f, 170f, false, groove);
        groove.setStrokeWidth(Math.max(1f, dp(1.2f)));
        groove.setColor(0x2EFFFFFF);
        c.drawCircle(cx, cy, coverR - dp(0.7f), groove);
        c.restoreToCount(save);

        // 5) 固定不转的玻璃弧光（左上亮、右下弱），像一块盖在唱片上的弧形玻璃
        rim.setStrokeWidth(Math.max(1f, dp(1.3f)));
        rim.setShader(new LinearGradient(cx - outerR, cy - outerR, cx + outerR, cy + outerR,
                0x99FFFFFF, 0x22FFFFFF, Shader.TileMode.CLAMP));
        rect.set(cx - outerR + dp(1.2f), cy - outerR + dp(1.2f),
                cx + outerR - dp(1.2f), cy + outerR - dp(1.2f));
        c.drawArc(rect, 186f, 78f, false, rim);
        rim.setShader(new LinearGradient(cx + outerR, cy + outerR, cx - outerR, cy - outerR,
                0x66FFFFFF, 0x0AFFFFFF, Shader.TileMode.CLAMP));
        c.drawArc(rect, 12f, 54f, false, rim);
        rim.setShader(null);

        // 6) 中心轴孔：小到刚好有黑胶味，不挡封面
        float hub = outerR * 0.030f;
        spindle.setColor(0xE60A0808);
        c.drawCircle(cx, cy, hub, spindle);
        spindle.setStyle(Paint.Style.STROKE);
        spindle.setStrokeWidth(Math.max(1f, dp(0.8f)));
        spindle.setColor(0x55FFFFFF);
        c.drawCircle(cx, cy, hub * 1.9f, spindle);
        spindle.setStyle(Paint.Style.FILL);

        boolean moving = spinning || Math.abs(vel) > 0.05f;
        if (attached && moving && isShown()) postInvalidateOnAnimation();
    }

    private static int mix(int a, int b, float t) {
        float u = 1f - t;
        return 0xFF000000 | ((int) (((a >> 16) & 0xFF) * u + ((b >> 16) & 0xFF) * t) << 16)
                | ((int) (((a >> 8) & 0xFF) * u + ((b >> 8) & 0xFF) * t) << 8)
                | (int) (((a & 0xFF) * u + (b & 0xFF) * t));
    }
}