package com.xiaoling.pro;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

import java.lang.ref.WeakReference;

/**
 * 液态玻璃：真模糊底片 + 半透明填充 + 顶部高光 + 渐变描边 + 内阴影。
 * 底片（BACKDROP）由 MainActivity 用当前壁纸实时算出来，玻璃才能真的“透”。
 */
public class GlassDrawable extends Drawable {

    public static Bitmap BACKDROP;

    private final WeakReference<View> host;
    private final float radius;
    private float tintTop = 0x1FFFFFFF;
    private float tintBottomAlpha;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private final RectF tmp = new RectF();
    private final Rect srcRect = new Rect();
    private final Rect dstRect = new Rect();
    private final int[] loc = new int[2];

    public GlassDrawable(View host, float radius) {
        this.host = new WeakReference<>(host);
        this.radius = radius;
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        rect.set(b);

        clip.reset();
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW);

        int save = c.save();
        c.clipPath(clip);

        boolean drew = false;
        if (BACKDROP != null && !BACKDROP.isRecycled() && host != null) {
            View v = host.get();
            if (v != null && v.isAttachedToWindow()) {
                v.getLocationInWindow(loc);
                float sx = (float) BACKDROP.getWidth() / Math.max(v.getRootView().getWidth(), 1);
                float sy = (float) BACKDROP.getHeight() / Math.max(v.getRootView().getHeight(), 1);
                srcRect.set(Math.round(loc[0] * sx), Math.round(loc[1] * sy),
                        Math.round((loc[0] + b.width()) * sx),
                        Math.round((loc[1] + b.height()) * sy));
                dstRect.set(b);
                try {
                    c.drawBitmap(BACKDROP, srcRect, dstRect, null);
                    drew = true;
                } catch (Exception ignored) {
                }
            }
        }

        // 玻璃本体：上面亮、下面暗一点，压缩底片对比度
        fill.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                0x33FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);

        if (drew) {
            fill.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                    0x66040710, 0x33040710, Shader.TileMode.CLAMP));
            c.drawRect(rect, fill);
        }

        // 左上高光
        sheen.setShader(new RadialGradient(b.left + b.width() * 0.22f, b.top - b.height() * 0.15f,
                Math.max(b.width(), b.height()) * 0.9f,
                new int[]{0x40FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        c.drawRect(rect, sheen);

        // 底部内阴影，制造厚度
        shadow.setShader(new LinearGradient(b.left, b.bottom - b.height() * 0.55f, b.left, b.bottom,
                0x00000000, 0x33000000, Shader.TileMode.CLAMP));
        c.drawRect(rect, shadow);

        c.restoreToCount(save);

        // 渐变描边（左上亮、右下几乎不可见）
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, b.width() > 0 ? 1.1f : 1f));
        edge.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                0x66FFFFFF, 0x12FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, radius, radius, edge);

        // 顶部一道高光弧
        edge.setShader(new LinearGradient(b.left, b.top, b.left, b.top + b.height() * 0.5f,
                0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawLine(b.left + radius * 0.6f, b.top + 1.1f,
                b.right - radius * 0.6f, b.top + 1.1f, edge);
    }

    public GlassDrawable tint(float topAlpha) {
        tintTop = topAlpha;
        return this;
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}