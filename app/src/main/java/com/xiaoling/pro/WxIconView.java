package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * 天气图标：全部代码画，不引资源图。
 * 晴 / 晴间多云 / 多云 / 阴 / 雾 / 雨 / 雪 / 雷，按 WMO code 分档，
 * 每一档有自己的配色，和玻璃卡片放一起不打架。
 */
public class WxIconView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private int code = 0;

    public WxIconView(Context c) {
        super(c);
        init();
    }

    public WxIconView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init();
    }

    public WxIconView(Context c, AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        init();
    }

    private void init() {
        p.setStyle(Paint.Style.FILL);
        soft.setStyle(Paint.Style.FILL);
    }

    public void setCode(int code) {
        this.code = code;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float s = Math.min(w, h);
        float cx = w / 2f, cy = h / 2f;

        if (code == 0 || code == 1) {
            drawSun(c, cx, cy - s * 0.02f, s * 0.30f, 0xFFFFD070, code == 1);
            if (code == 1) drawCloud(c, cx + s * 0.14f, cy + s * 0.16f, s * 0.30f, 0x99FFFFFF);
            return;
        }
        if (code == 2 || code == 3) {
            drawSun(c, cx - s * 0.16f, cy - s * 0.16f, s * 0.20f, 0xFFE8C070, false);
            drawCloud(c, cx + s * 0.04f, cy + s * 0.06f, s * 0.33f,
                    code == 2 ? 0xE6FFFFFF : 0xB3C8D0DA);
            return;
        }
        if (code == 45 || code == 48) {
            drawFog(c, cx, cy, s);
            return;
        }
        if (code >= 95) {
            drawCloud(c, cx, cy - s * 0.10f, s * 0.34f, 0xC8AEB8C6);
            drawBolt(c, cx + s * 0.02f, cy + s * 0.20f, s * 0.20f);
            return;
        }
        if (code >= 71 && code <= 77 || code >= 85 && code <= 86) {
            drawCloud(c, cx, cy - s * 0.10f, s * 0.34f, 0xD8DCE6F2);
            drawSnow(c, cx, cy + s * 0.24f, s * 0.20f);
            return;
        }
        // 其余都按雨处理
        drawCloud(c, cx, cy - s * 0.10f, s * 0.34f, 0xC8B8C4D2);
        drawRain(c, cx, cy + s * 0.18f, s * 0.22f);
    }

    private void drawSun(Canvas c, float x, float y, float r, int color, boolean half) {
        // 光晕
        soft.setShader(new android.graphics.RadialGradient(x, y, r * 2.4f,
                (color & 0x00FFFFFF) | 0x44000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r * 2.4f, soft);
        soft.setShader(null);

        p.setShader(new LinearGradient(x, y - r, x, y + r,
                mix(color, 0xFFFFFFFF, 0.35f), color, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, p);
        p.setShader(null);

        // 八道短光
        p.setColor((color & 0x00FFFFFF) | 0xCC000000);
        p.setStrokeWidth(r * 0.16f);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI * 2 * i / 8 + Math.PI / 8;
            float x1 = x + (float) Math.cos(a) * r * 1.28f;
            float y1 = y + (float) Math.sin(a) * r * 1.28f;
            float x2 = x + (float) Math.cos(a) * r * 1.62f;
            float y2 = y + (float) Math.sin(a) * r * 1.62f;
            c.drawLine(x1, y1, x2, y2, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void drawCloud(Canvas c, float x, float y, float r, int color) {
        path.reset();
        // 三个圆 + 底边拼成云
        rect.set(x - r * 1.05f, y - r * 0.25f, x + r * 1.05f, y + r * 0.55f);
        path.addRoundRect(rect, r * 0.42f, r * 0.42f, Path.Direction.CW);
        path.addCircle(x - r * 0.42f, y - r * 0.18f, r * 0.46f, Path.Direction.CW);
        path.addCircle(x + r * 0.10f, y - r * 0.42f, r * 0.58f, Path.Direction.CW);
        path.addCircle(x + r * 0.58f, y - r * 0.06f, r * 0.40f, Path.Direction.CW);

        p.setShader(new LinearGradient(x, y - r, x, y + r * 0.6f,
                mix(color, 0xFFFFFFFF, 0.30f), color, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
    }

    private void drawRain(Canvas c, float x, float y, float s) {
        p.setColor(0xCC8FD3FF);
        p.setStrokeWidth(s * 0.11f);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -1; i <= 1; i++) {
            float dx = x + i * s * 0.55f;
            c.drawLine(dx + s * 0.10f, y, dx - s * 0.04f, y + s * 0.55f, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void drawSnow(Canvas c, float x, float y, float s) {
        p.setColor(0xE6FFFFFF);
        p.setStrokeWidth(s * 0.09f);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -1; i <= 1; i++) {
            float gx = x + i * s * 0.55f;
            float gy = y + s * 0.26f;
            float rr = s * 0.16f;
            c.drawCircle(gx, gy, rr * 0.34f, p);
            for (int k = 0; k < 3; k++) {
                double a = Math.PI * k / 3;
                c.drawLine(gx - (float) Math.cos(a) * rr, gy - (float) Math.sin(a) * rr,
                        gx + (float) Math.cos(a) * rr, gy + (float) Math.sin(a) * rr, p);
            }
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void drawBolt(Canvas c, float x, float y, float s) {
        path.reset();
        path.moveTo(x + s * 0.10f, y - s * 0.55f);
        path.lineTo(x - s * 0.30f, y + s * 0.05f);
        path.lineTo(x - s * 0.02f, y + s * 0.05f);
        path.lineTo(x - s * 0.14f, y + s * 0.60f);
        path.lineTo(x + s * 0.34f, y - s * 0.10f);
        path.lineTo(x + s * 0.04f, y - s * 0.10f);
        path.close();
        p.setColor(0xFFFFD46B);
        c.drawPath(path, p);
    }

    private void drawFog(Canvas c, float x, float y, float s) {
        p.setColor(0x99D8E4F0);
        p.setStrokeWidth(s * 0.09f);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = -1; i <= 1; i++) {
            float yy = y + i * s * 0.20f;
            float inset = (i == 0 ? 0f : s * 0.10f);
            c.drawLine(x - s * 0.34f + inset, yy, x + s * 0.34f - inset, yy, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    private static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.rgb((int) (ar + (br - ar) * t), (int) (ag + (bg - ag) * t),
                (int) (ab + (bb - ab) * t));
    }
}