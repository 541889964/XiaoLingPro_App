package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

/**
 * 底部导航条：不是一块独立贴片，而是跟页面同一套「液态玻璃」环境。
 *
 * 12.25.0 重做：
 *  - 底色不再是写死的暖黑渐变，直接换成 GlassDrawable——和搜索框、播放条同一块
 *    模糊底片，按底栏在屏幕上的位置取样，壁纸/背景是什么色它就是什么色；
 *  - 选中胶囊去掉了原来那套硬编码绿色（原版蛋蛋的绿），改成「环境色」：
 *    从底栏身后的底片里取平均色 → 提饱和提亮 → 跟小灵暖桃主色收一下，
 *    壁纸换了、背景亮暗变了，胶囊颜色跟着环境走；
 *  - 胶囊本身是半透明玻璃：上亮下透 + 细描边 + 柔光垫底，滑行时颜色也一起过渡。
 */
public class NavBarView extends LinearLayout {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF r = new RectF();
    private final RectF h = new RectF();
    private final PathInterpolator ease = new PathInterpolator(0.22f, 1.06f, 0.30f, 1f);

    private int selected = 0;
    /** 仍保留接口：浅色页（如有）用实心一些的胶囊，深色页用半透明玻璃胶囊 */
    private boolean light = false;
    private float pos = 0f;
    private float from = 0f;
    private float to = 0f;
    private long animStart = 0L;
    private boolean animating = false;

    // ── 环境色 ──
    private int accent = Icons.CYAN;        // 当前显示的环境色
    private int accFrom = Icons.CYAN;
    private int accTo = Icons.CYAN;
    private long accStart = 0L;
    private boolean accAnim = false;
    private Bitmap envBmp;
    private int envAccent = 0;
    private final int[] loc = new int[2];
    private int envX = Integer.MIN_VALUE, envY = Integer.MIN_VALUE, envW = -1, envH = -1;

    public NavBarView(Context c) {
        this(c, null);
    }

    public NavBarView(Context c, AttributeSet a) {
        super(c, a);
        init();
    }

    public NavBarView(Context c, AttributeSet a, int defStyle) {
        super(c, a, defStyle);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        setClipToOutline(true);
        fill.setColor(accent);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, Icons.dp(getContext(), 1f)));
        halo.setColor(accent);
    }

    public void setLight(boolean l) {
        if (light == l) return;
        light = l;
        invalidate();
    }

    public int getSelectedIndex() {
        return selected;
    }

    /** 环境色变化通知（底片取样后才知道具体颜色，MainActivity 用它给选中图标上色） */
    public interface OnAccentListener {
        void onAccent(int color);
    }

    private OnAccentListener accentListener;
    private int accNotified = 0;

    public void setOnAccentListener(OnAccentListener l) {
        accentListener = l;
    }

    /** 当前环境色（选中图标等用它上色） */
    public int accentColor() {
        return accent;
    }

    public void setSelectedIndex(int idx, boolean animate) {
        idx = Math.max(0, Math.min(Math.max(1, getChildCount()) - 1, idx));
        if (idx == selected && !animating) {
            pos = idx;
            invalidate();
            return;
        }
        selected = idx;
        if (!animate || !isLaidOut()) {
            pos = idx;
            animating = false;
            invalidate();
            return;
        }
        from = pos;
        to = idx;
        animStart = SystemClock.uptimeMillis();
        animating = true;
        invalidate();
    }

    private float dp(float v) {
        return Icons.dp(getContext(), v);
    }

    private float progress(long sys) {
        float t = (sys - animStart) / 420f;
        if (t < 0f) t = 0f;
        if (t >= 1f) {
            animating = false;
            pos = to;
            return 1f;
        }
        pos = from + (to - from) * ease.getInterpolation(t);
        return t;
    }

    /**
     * 从底栏身后的模糊底片里取环境色：均值 → 提饱和提亮 → 往小灵暖桃收一点，
     * 这样默认背景是暖杏色，换了壁纸也会跟着壁纸走，但不会跑出脏色。
     */
    private int sampleEnvironment() {
        Bitmap bd = GlassDrawable.BACKDROP;
        int[] scr = GlassDrawable.SCREEN;
        if (bd == null || bd.isRecycled() || scr == null || scr[0] <= 0 || scr[1] <= 0) {
            return Icons.CYAN;
        }
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return Icons.CYAN;
        getLocationOnScreen(loc);
        if (bd == envBmp && envAccent != 0 && loc[0] == envX && loc[1] == envY
                && w == envW && h == envH) {
            return envAccent;
        }
        float sx = (float) bd.getWidth() / scr[0];
        float sy = (float) bd.getHeight() / scr[1];
        double sr = 0, sg = 0, sb = 0;
        int n = 0;
        int bw = bd.getWidth(), bh = bd.getHeight();
        try {
            for (int iy = 0; iy < 4; iy++) {
                int py = (int) ((loc[1] + h * (iy + 0.5f) / 4f) * sy);
                py = Math.max(0, Math.min(bh - 1, py));
                for (int ix = 0; ix < 16; ix++) {
                    int px = (int) ((loc[0] + w * (ix + 0.5f) / 16f) * sx);
                    px = Math.max(0, Math.min(bw - 1, px));
                    int c = bd.getPixel(px, py);
                    sr += (c >> 16) & 0xFF;
                    sg += (c >> 8) & 0xFF;
                    sb += c & 0xFF;
                    n++;
                }
            }
        } catch (Exception e) {
            return Icons.CYAN;
        }
        if (n == 0) return Icons.CYAN;
        float rr = (float) (sr / n), gg = (float) (sg / n), bb = (float) (sb / n);
        float[] hsv = new float[3];
        Color.RGBToHSV(Math.round(rr), Math.round(gg), Math.round(bb), hsv);
        // 底片被压得比较暗，提饱和提亮才有「光」的感觉
        hsv[1] = Math.max(hsv[1], 0.58f);
        hsv[2] = Math.max(hsv[2], 0.96f);
        int amb = Color.HSVToColor(hsv);
        int out = mix(amb, Icons.CYAN, 0.40f);   // 收一点到小灵暖桃主色，不跑脏
        envBmp = bd;
        envAccent = out;
        envX = loc[0];
        envY = loc[1];
        envW = w;
        envH = h;
        return out;
    }

    private void syncAccent(long sys, int fresh) {
        if (fresh != accTo) {
            accFrom = accent;
            accTo = fresh;
            accStart = sys;
            accAnim = true;
        }
        if (accAnim) {
            float t = (sys - accStart) / 520f;
            if (t >= 1f) {
                t = 1f;
                accAnim = false;
            } else {
                postInvalidateOnAnimation();
            }
            float e = 1f - (1f - t) * (1f - t) * (1f - t);
            accent = mix(accFrom, accTo, e);
        } else {
            accent = accTo;
        }
        if (accTo != accNotified) {
            accNotified = accTo;
            if (accentListener != null) accentListener.onAccent(accTo);
        }
    }

    private static int mix(int a, int b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000
                | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8)
                | Math.round(ab + (bb - ab) * t);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int n = getChildCount();
        if (n == 0 || getWidth() == 0) return;
        long sys = SystemClock.uptimeMillis();
        syncAccent(sys, sampleEnvironment());

        float t = 1f;
        if (animating) {
            t = progress(sys);
            if (animating) postInvalidateOnAnimation();
        }
        float cw = getWidth() / (float) n;
        float insetX = dp(5), insetY = dp(5);
        // 滑行途中轻微拉长，落位回正——手感有弹性
        float stretch = animating ? dp(7) * (float) Math.sin(Math.PI * Math.min(1f, t / 0.82f)) : 0f;
        float left = pos * cw + insetX - stretch * 0.5f;
        float right = (pos + 1f) * cw - insetX + stretch * 0.5f;
        left = Math.max(insetX * 0.4f, left);
        right = Math.min(getWidth() - insetX * 0.4f, right);
        r.set(left, insetY, right, getHeight() - insetY);
        float rad = r.height() / 2f;

        int rgb = accent & 0x00FFFFFF;
        int bright = mix(accent, 0xFFFFFFFF, 0.42f);
        int deep = mix(accent, 0xFF000000, 0.18f);

        // 柔光垫底：胶囊外面晕一圈同色光，像环境光打在玻璃上
        halo.setColor((rgb & 0x00FFFFFF) | 0x40000000);
        h.set(r.left - dp(2.5f), r.top - dp(2f), r.right + dp(2.5f), r.bottom + dp(3f));
        canvas.drawRoundRect(h, rad + dp(2.5f), rad + dp(2.5f), halo);

        // 玻璃胶囊本体：上亮下透
        if (light) {
            fill.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom,
                    (rgb | 0xE6000000), (deep | 0xE6000000), Shader.TileMode.CLAMP));
            canvas.drawRoundRect(r, rad, rad, fill);
            fill.setShader(null);
            stroke.setColor(0x66FFFFFF);
        } else {
            fill.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom,
                    (bright & 0x00FFFFFF) | 0xA6000000,
                    (rgb & 0x00FFFFFF) | 0x52000000, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(r, rad, rad, fill);
            // 顶部一层很淡的高光，玻璃才有厚度
            fill.setShader(new LinearGradient(r.left, r.top, r.left, r.top + r.height() * 0.5f,
                    0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(r, rad, rad, fill);
            fill.setShader(null);
            stroke.setColor((rgb & 0x00FFFFFF) | 0x99FFFFFF);
        }
        canvas.drawRoundRect(r, rad, rad, stroke);
        super.dispatchDraw(canvas);
    }
}