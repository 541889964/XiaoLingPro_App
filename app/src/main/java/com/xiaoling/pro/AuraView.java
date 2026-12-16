package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * 播放页的"呼吸光"：用封面主色在屏幕上方铺一层极淡的径向光。
 *
 * 铺底封面本身是糊的、灰的，看久了像蒙了一层雾；
 * 这层光把封面里最鲜的那个色拎出来，慢速呼吸，坐着不动也有生气。
 * 暂停时降到很低的频率，不抢注意力。
 */
public class AuraView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color = 0xFFFFC49B;
    private float strength = 0.5f;
    private boolean playing = true;
    private long base = SystemClock.uptimeMillis();

    public AuraView(Context c) {
        this(c, null);
    }

    public AuraView(Context c, android.util.AttributeSet a) {
        super(c, a);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void setColor(int c) {
        if (c == color) return;
        color = c;
        strength = 0.62f;
        base = SystemClock.uptimeMillis();
        invalidate();
    }

    public void setPlaying(boolean on) {
        if (playing == on) return;
        playing = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long t = SystemClock.uptimeMillis() - base;
        float w1 = playing ? 2600f : 9000f;
        float breath = 0.5f + 0.5f * (float) Math.sin(t / w1);
        float cx = w * (0.5f + 0.06f * (float) Math.sin(t / 7000f));
        float cy = h * 0.30f;
        float r = Math.max(w, h) * (0.62f + 0.06f * breath);

        int a = (int) (255 * strength * (0.45f + 0.55f * breath) * 0.34f);
        p.setShader(new RadialGradient(cx, cy, r,
                ((a & 0xFF) << 24) | (color & 0x00FFFFFF),
                (color & 0x00FFFFFF), Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);

        // 慢，但一直动：静止的界面看起来像卡住了
        postInvalidateOnAnimation();
    }
}
