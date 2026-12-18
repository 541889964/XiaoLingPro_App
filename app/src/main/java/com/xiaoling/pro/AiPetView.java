package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * 小灵桌宠「大肥鱼」。
 *
 * 形象直接使用社区开源桌宠「大肥鱼桌宠」官方站的透明底角色图（hcxy.party/icon.png，
 * 原型「溟月」@上善无形，DeepSeek 版设计 @ZipZipPipe，CC BY-NC-SA 4.0 非官方二创）。
 * 这里不做任何重画/换脸，只叠加呼吸浮动、轻摇摆、聆听声波、思考气泡这些动效。
 */
public class AiPetView extends View {

    private Bitmap art;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final RectF shadow = new RectF();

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
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        try {
            art = BitmapFactory.decodeResource(getResources(), R.drawable.dafeiyu_pet);
        } catch (Exception ignored) {
        }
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

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.uptimeMillis();
        float t = (now - born) / 1000f;

        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float size = Math.min(w, h);
        float bob = animated ? (float) Math.sin(t * 1.9f) * size * 0.022f : 0f;
        float sway = animated ? (float) Math.sin(t * 1.25f) * 2.2f : 0f;
        float breathe = animated ? 1f + (float) Math.sin(t * 1.9f + 0.6f) * 0.014f : 1f;

        // 底部柔和投影
        shadow.set(cx - size * 0.25f, cy + size * 0.35f, cx + size * 0.25f, cy + size * 0.47f);
        glowPaint.setShader(new RadialGradient(cx, shadow.centerY(), size * 0.28f,
                new int[]{0x33000000, 0x00000000}, null, Shader.TileMode.CLAMP));
        c.drawOval(shadow, glowPaint);
        glowPaint.setShader(null);

        // 聆听声波：外扩圆环 + 光晕
        if (listening) {
            float pulse = (t * 0.9f) % 1f;
            for (int i = 0; i < 2; i++) {
                float p = (pulse + i * 0.5f) % 1f;
                float r = size * (0.30f + 0.20f * p);
                ringPaint.setStrokeWidth(Math.max(1.5f, size * 0.012f));
                ringPaint.setColor(withAlpha(0xFFFFD36E, (int) (150 * (1f - p))));
                c.drawCircle(cx, cy - size * 0.02f, r, ringPaint);
            }
            glowPaint.setShader(new RadialGradient(cx, cy - size * 0.02f, size * 0.42f,
                    new int[]{0x55FFC45C, 0x00000000}, null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy - size * 0.02f, size * 0.42f, glowPaint);
            glowPaint.setShader(null);
        }

        if (art != null && !art.isRecycled()) {
            float avail = size * 0.94f;
            float bw = art.getWidth(), bh = art.getHeight();
            float scale = Math.min(avail / bw, avail / bh);
            float dw = bw * scale, dh = bh * scale;
            float left = cx - dw * 0.5f;
            float top = cy - dh * 0.5f + bob;
            dst.set(left, top, left + dw, top + dh);

            int save = c.save();
            c.rotate(sway, cx, cy + bob);
            c.scale(breathe, breathe, cx, cy + bob);
            // 角色自带透明底，直接绘制；加一点暖白外发光让深色背景也有层次
            bmpPaint.setShadowLayer(0, 0, 0, 0);
            c.drawBitmap(art, null, dst, bmpPaint);
            c.restoreToCount(save);
        }

        // 思考气泡
        if (thinking) {
            for (int i = 0; i < 3; i++) {
                float ph = (t * 1.6f + i * 0.22f) % 1f;
                float r = size * (0.026f + 0.02f * ph);
                float bx = cx + size * (0.23f + i * 0.065f);
                float by = cy - size * (0.30f + i * 0.065f + 0.03f * ph);
                bubblePaint.setColor(withAlpha(0xFFFFFFFF, (int) (215 * (1f - ph * 0.65f))));
                c.drawCircle(bx, by, r, bubblePaint);
                bubbleDot.setColor(withAlpha(0xFFFFC45C, (int) (180 * (1f - ph * 0.65f))));
                c.drawCircle(bx, by, r * 0.36f, bubbleDot);
            }
        }

        if (animated || listening || thinking) {
            lastFrame = now;
            postInvalidateOnAnimation();
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }
}
