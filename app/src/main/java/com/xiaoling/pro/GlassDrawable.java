package com.xiaoling.pro;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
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
 * 液态玻璃 v2。
 * 关键点：底片是真的按屏幕坐标从模糊壁纸上切一块，跟随控件位置移动，
 * 再叠加折射放大、亮度渐变、左上高光、内高光和外描边，才有“玻璃”而不是“深色卡片”。
 */
public class GlassDrawable extends Drawable {

    /** 整屏模糊底片 */
    public static Bitmap BACKDROP;
    /** 底片对应的屏幕尺寸 */
    public static int[] SCREEN = new int[]{0, 0};

    /** 玻璃可调参数（由设置写入，全局生效） */
    public static int alphaLevel = 1;   // 0 清淡 / 1 标准 / 2 浓重
    public static float radiusScale = 1f; // 圆角倍率

    private static final float[] ALPHA_FACTOR = {0.72f, 1f, 1.12f};

    public static void load(android.content.Context c) {
        try {
            android.content.SharedPreferences sp =
                    c.getSharedPreferences("glass_prefs", android.content.Context.MODE_PRIVATE);
            alphaLevel = Math.max(0, Math.min(2, sp.getInt("alpha", 1)));
            radiusScale = Math.max(0.6f, Math.min(1.5f, sp.getFloat("radius", 1f)));
        } catch (Exception ignored) {
        }
    }

    /** 设置改完后，把可见整棵树重绘一遍，让新参数立刻生效 */
    public static void invalidateTree(View root) {
        if (root == null) return;
        root.invalidate();
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) invalidateTree(g.getChildAt(i));
        }
    }

    /** 浓淡倍率：底片透明度 */
    private static float alphaFactor() {
        return ALPHA_FACTOR[Math.max(0, Math.min(2, alphaLevel))];
    }

    private final WeakReference<View> host;
    private final float radius;

    private final Paint backdropPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grain = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** 玻璃颗粒：一层极淡的噪点，避免大面积渐变看起来像塑料 */
    private static Bitmap NOISE;

    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private final RectF innerRect = new RectF();
    private final int[] loc = new int[2];
    private final Matrix matrix = new Matrix();

    public GlassDrawable(View host, float radius) {
        this.host = new WeakReference<>(host);
        this.radius = radius;
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(1.42f);
        cm.postConcat(new ColorMatrix(new float[]{
                1.06f, 0, 0, 0, 6,
                0, 1.03f, 0, 0, 4,
                0, 0, 1.02f, 0, 2,
                0, 0, 0, 1, 0}));
        backdropPaint.setColorFilter(new ColorMatrixColorFilter(cm));
        if (NOISE == null) NOISE = makeNoise();
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        rect.set(b);
        float r = radius * radiusScale;

        clip.reset();
        clip.addRoundRect(rect, r, r, Path.Direction.CW);

        int save = c.save();
        c.clipPath(clip);

        boolean hasBackdrop = drawBackdrop(c, b);

        // 深色基底：无论有没有壁纸底片，先压一层足够深的底色，保证白字不被背景花纹淹没
        float f = alphaFactor();
        int top = (int) (138 * f);
        int bot = (int) (100 * f);
        fill.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                (top << 24) | 0x0A0E16, (bot << 24) | 0x0A0E16, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);

        // 一层中性暗色压底，进一步压住底片杂色（浓淡档位越高压得越实）
        int scrim = (int) (58 * f);
        fill.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                (scrim << 24), (Math.max(0, scrim - 22) << 24), Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);

        // 磨砂白雾，上浓下淡；比之前压淡，避免盖住文字
        fill.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                0x18FFFFFF, 0x07FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);

        // 左上镜面高光：半径收小、亮度压低。
        // 原来半径是长边的 0.85 倍，横长的搜索框整个左半截都被照亮，看着像缺了一块发白的空。
        sheen.setShader(new RadialGradient(b.left + b.width() * 0.14f, b.top - b.height() * 0.18f,
                Math.min(Math.max(b.width(), b.height()) * 0.52f, b.height() * 2.6f),
                new int[]{0x1AFFFFFF, 0x07FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, sheen);

        // 斜向流光：一条很淡的宽带扫过表面，才有液态的湿润感
        sheen.setShader(new LinearGradient(b.left - b.height() * 0.2f, b.top,
                b.left + b.width() * 0.55f, b.bottom,
                new int[]{0x00FFFFFF, 0x0EFFFFFF, 0x05FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.32f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, sheen);

        // 底部内阴影，做出厚度
        fill.setShader(new LinearGradient(b.left, b.bottom - b.height() * 0.5f, b.left, b.bottom,
                0x00000000, 0x38000000, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);

        // 左右边缘的柱面压暗：玻璃是立体的，不是一张纸
        fill.setShader(new LinearGradient(b.left, b.top, b.left + b.width() * 0.09f, b.top,
                0x1C000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(b.left, b.top, b.left + b.width() * 0.09f, b.bottom, fill);
        fill.setShader(new LinearGradient(b.right - b.width() * 0.09f, b.top, b.right, b.top,
                0x00000000, 0x1C000000, Shader.TileMode.CLAMP));
        c.drawRect(b.right - b.width() * 0.09f, b.top, b.right, b.bottom, fill);

        // 颗粒
        if (NOISE != null) {
            grain.setShader(new android.graphics.BitmapShader(
                    NOISE, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            grain.setAlpha(16);
            c.drawRect(rect, grain);
            grain.setShader(null);
        }

        c.restoreToCount(save);

        // 外描边：左上亮 → 右下几乎透明
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(1.6f);
        edge.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                0xDDFFFFFF, 0x40FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, r, r, edge);

        // 内高光：贴边再画一圈更细的白线，玻璃边缘会更“脆”
        inner.setStyle(Paint.Style.STROKE);
        inner.setStrokeWidth(1f);
        innerRect.set(b.left + 1.2f, b.top + 1.2f, b.right - 1.2f, b.bottom - 1.2f);
        inner.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                0x70FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(innerRect, Math.max(0, r - 1.2f), Math.max(0, r - 1.2f), inner);

        // 顶边一道亮弧（光源在上方）
        inner.setShader(new LinearGradient(b.left, b.top, b.left, b.top + b.height() * 0.35f,
                0x99FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawLine(b.left + r * 0.75f, b.top + 1.1f,
                b.right - r * 0.75f, b.top + 1.1f, inner);
    }

    /** 从整屏模糊底片里，按控件在屏幕上的位置取样，并轻微放大模拟折射 */
    private boolean drawBackdrop(Canvas c, Rect b) {
        if (BACKDROP == null || BACKDROP.isRecycled()) return false;
        if (SCREEN[0] <= 0 || SCREEN[1] <= 0) return false;
        View v = host.get();
        if (v == null || !v.isAttachedToWindow()) return false;

        v.getLocationOnScreen(loc);
        float sx = (float) BACKDROP.getWidth() / SCREEN[0];
        float sy = (float) BACKDROP.getHeight() / SCREEN[1];
        backdropPaint.setAlpha((int) (196 * alphaFactor()));

        // 折射：以控件中心为原点放大 1.06 倍
        float cx = b.centerX();
        float cy = b.centerY();
        matrix.reset();
        matrix.setScale(sx * 1.11f, sy * 1.11f);
        matrix.postTranslate(-loc[0] * sx * 1.11f - cx * 0.11f * sx,
                -loc[1] * sy * 1.11f - cy * 0.11f * sy);

        c.drawBitmap(BACKDROP, matrix, backdropPaint);
        return true;
    }

    private static Bitmap makeNoise() {
        int n = 96;
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        java.util.Random r = new java.util.Random(7);
        int[] pix = new int[n * n];
        for (int i = 0; i < pix.length; i++) {
            int v = 128 + r.nextInt(96) - 48;
            pix[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        b.setPixels(pix, 0, n, 0, 0, n, n);
        return b;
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