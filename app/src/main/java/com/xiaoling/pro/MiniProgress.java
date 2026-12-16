package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * 播放条底下那条 2dp 的进度。
 *
 * 主页的播放条本来只有名字和两个按钮，看不出放到哪了；
 * 加一条极细的线，不占高度，但心里有数。
 */
public class MiniProgress extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float f = 0f;
    private int accent = 0xFFFFC49B;

    public MiniProgress(Context c) {
        this(c, null);
    }

    public MiniProgress(Context c, AttributeSet a) {
        super(c, a);
    }

    public void setAccent(int c) {
        accent = c;
        invalidate();
    }

    public void setFraction(float v) {
        float nv = Math.max(0f, Math.min(1f, v));
        if (Math.abs(nv - f) < 0.002f) return;
        f = nv;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        r.set(0, 0, w, h);
        p.setShader(null);
        p.setColor(0x1FFFFFFF);
        c.drawRoundRect(r, h / 2, h / 2, p);
        if (f <= 0) return;
        r.right = w * f;
        p.setShader(new LinearGradient(0, 0, w, 0,
                (accent & 0x00FFFFFF) | 0x77000000,
                (accent & 0x00FFFFFF) | 0xFF000000, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, h / 2, h / 2, p);
        p.setShader(null);
    }
}
