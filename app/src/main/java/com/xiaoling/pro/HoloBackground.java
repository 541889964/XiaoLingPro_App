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
 * 科幻背景：深空底色 + 两团缓慢漂移的极光 + 透视网格 + 暗角。
 * 全部 canvas 现画，不占图片资源。
 */
public class HoloBackground extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint g = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long start = SystemClock.uptimeMillis();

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
        g.setStyle(Paint.Style.STROKE);
        g.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density * 0.7f));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        double t = ((SystemClock.uptimeMillis() - start) % 30000L) / 30000.0;
        double a = t * Math.PI * 2;

        p.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF05070E, 0xFF080C17, 0xFF04060B},
                null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        // 极光 1：青
        float c1x = (float) (w * (0.28 + 0.10 * Math.sin(a)));
        float c1y = (float) (h * (0.14 + 0.04 * Math.cos(a)));
        p.setShader(new RadialGradient(c1x, c1y, w * 0.85f,
                new int[]{0x553FE3F2, 0x223FE3F2, 0x003FE3F2}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        // 极光 2：紫
        float c2x = (float) (w * (0.78 + 0.09 * Math.cos(a * 0.8)));
        float c2y = (float) (h * (0.62 + 0.06 * Math.sin(a * 0.8)));
        p.setShader(new RadialGradient(c2x, c2y, w * 0.95f,
                new int[]{0x4C8A6BFF, 0x1F8A6BFF, 0x008A6BFF}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        // 地平线光
        p.setShader(new LinearGradient(0, h * 0.55f, 0, h,
                new int[]{0x00000000, 0x1A3FE3F2, 0x00000000}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, h * 0.55f, w, h, p);

        // 透视网格
        g.setShader(null);
        g.setColor(0x14A8E9FF);
        float step = Math.max(28f, w / 11f);
        for (float x = 0; x <= w; x += step) c.drawLine(x, 0, x, h, g);
        for (float y = 0; y <= h; y += step) c.drawLine(0, y, w, y, g);

        // 中心扫描线
        g.setColor(0x22B9F4FF);
        float sy = (float) (((SystemClock.uptimeMillis() - start) % 6000L) / 6000.0) * h;
        c.drawLine(0, sy, w, sy, g);

        // 暗角
        p.setShader(new RadialGradient(w * 0.5f, h * 0.42f, Math.max(w, h) * 0.78f,
                new int[]{0x00000000, 0x4D000000, 0x99000000}, new float[]{0.55f, 0.85f, 1f},
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        if (isShown()) postInvalidateDelayed(48);
    }

    public static void attachTo(View v) {
        if (v instanceof HoloBackground) ((HoloBackground) v).startTicking();
    }

    private void startTicking() {
        postInvalidateOnAnimation();
    }
}