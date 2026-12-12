package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * 黑胶唱片：整张唱片（外圈黑胶 + 纹路 + 中间封面 + 中心孔）在一个 View 里画完，
 * 旋转是整个 View 一起转，所以不会再出现“封面在转、外框不转”的割裂感。
 */
public class VinylView extends View {

    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint groove = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF dst = new RectF();

    private Bitmap cover;
    private float labelRatio = 0.60f;

    public VinylView(Context c) {
        super(c);
        groove.setStyle(Paint.Style.STROKE);
        groove.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density * 0.8f));
        groove.setColor(0x1AFFFFFF);
        sheen.setStyle(Paint.Style.STROKE);
        sheen.setStrokeWidth(getResources().getDisplayMetrics().density * 2f);
    }

    public void setCover(Bitmap b) {
        cover = b;
        invalidate();
    }

    public void setLabelRatio(float r) {
        labelRatio = Math.max(0.45f, Math.min(0.78f, r));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - getResources().getDisplayMetrics().density;

        // 唱片本体
        disc.setShader(new RadialGradient(cx, cy, r,
                new int[]{0xFF3A3029, 0xFF221C18, 0xFF0C0A09}, new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, disc);
        disc.setShader(null);

        // 纹路
        for (int i = 1; i <= 7; i++) {
            float rr = r * (labelRatio + 0.045f * i);
            if (rr >= r - 2) break;
            groove.setAlpha(18 + i * 2);
            c.drawCircle(cx, cy, rr, groove);
        }

        // 中间封面
        float lr = r * labelRatio;
        if (cover != null && !cover.isRecycled()) {
            clip.reset();
            clip.addCircle(cx, cy, lr, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            float scale = Math.max(lr * 2 / cover.getWidth(), lr * 2 / cover.getHeight());
            float dw = cover.getWidth() * scale;
            float dh = cover.getHeight() * scale;
            dst.set(cx - dw / 2, cy - dh / 2, cx + dw / 2, cy + dh / 2);
            c.drawBitmap(cover, null, dst, null);
            c.restore();

            // 封面外一圈细环
            label.setStyle(Paint.Style.STROKE);
            label.setStrokeWidth(getResources().getDisplayMetrics().density * 1.2f);
            label.setColor(0x33FFFFFF);
            c.drawCircle(cx, cy, lr, label);
        }

        // 斜面高光：一条很细的弧形反光
        sheen.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                0x00FFFFFF, 0x24FFFFFF, Shader.TileMode.CLAMP));
        c.drawArc(new RectF(cx - r + 2, cy - r + 2, cx + r - 2, cy + r - 2), 200, 60, false, sheen);
        c.drawArc(new RectF(cx - r + 2, cy - r + 2, cx + r - 2, cy + r - 2), 20, 40, false, sheen);
        sheen.setShader(null);

        // 中心孔
        hole.setColor(0xFF0A0807);
        c.drawCircle(cx, cy, r * 0.035f, hole);
        hole.setColor(0x33FFFFFF);
        hole.setStyle(Paint.Style.STROKE);
        hole.setStrokeWidth(getResources().getDisplayMetrics().density);
        c.drawCircle(cx, cy, r * 0.055f, hole);
    }
}