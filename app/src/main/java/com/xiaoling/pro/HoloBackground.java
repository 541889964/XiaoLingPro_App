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

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        double t = ((SystemClock.uptimeMillis() - start) % 42000L) / 42000.0;
        double a = t * Math.PI * 2;

        // 暖灰底：像一张微微发光的纸，不像太空舱
        p.setShader(new LinearGradient(0, 0, w * 0.4f, h,
                new int[]{0xFF1B1517, 0xFF181215, 0xFF120E10},
                null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        // 暖光 1：杏色，左上慢漂
        float c1x = (float) (w * (0.26 + 0.07 * Math.sin(a)));
        float c1y = (float) (h * (0.16 + 0.03 * Math.cos(a)));
        p.setShader(new RadialGradient(c1x, c1y, w * 1.0f,
                new int[]{0x4DFFB387, 0x1FFFB387, 0x00FFB387}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        // 暖光 2：玫瑰粉，右中
        float c2x = (float) (w * (0.82 + 0.06 * Math.cos(a * 0.7)));
        float c2y = (float) (h * (0.58 + 0.05 * Math.sin(a * 0.7)));
        p.setShader(new RadialGradient(c2x, c2y, w * 0.95f,
                new int[]{0x40FF8FA8, 0x18FF8FA8, 0x00FF8FA8}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        // 暖光 3：淡淡的奶白，底部提亮
        p.setShader(new RadialGradient(w * 0.5f, h * 1.02f, w * 0.85f,
                new int[]{0x1FFFFAF3, 0x0BFFFAF3, 0x00FFFAF3}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        // 暗角，让内容浮起来
        p.setShader(new RadialGradient(w * 0.5f, h * 0.42f, Math.max(w, h) * 0.78f,
                new int[]{0x00000000, 0x00000000, 0x66000000}, new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);

        postInvalidateDelayed(70);
    }
}