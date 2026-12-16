package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

/**
 * 底部导航条：选中的那颗暖色胶囊会「滑」过去，而不是瞬间换背景。
 *
 * 以前是给选中格子 setBackground，切换时高亮是闪现的，而且贴着玻璃边框像套了两层壳。
 * 现在整条只画一颗内嵌胶囊：外层玻璃圆角 27dp，胶囊四边内缩 5dp、两端半圆，
 * 切换时带一点回弹滑到新位置、途中轻微拉长，手感跟手。
 */
public class NavBarView extends LinearLayout {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final RectF h = new RectF();
    private final PathInterpolator ease = new PathInterpolator(0.22f, 1.06f, 0.30f, 1f);

    private int selected = 0;
    private float pos = 0f;
    private float from = 0f;
    private float to = 0f;
    private long animStart = 0L;
    private boolean animating = false;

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
        fill.setColor(0x474CAF50);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, Icons.dp(getContext(), 0.9f)));
        stroke.setColor(0x8A4CAF50);
        halo.setColor(0x2B4CAF50);
    }

    public int getSelectedIndex() {
        return selected;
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

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int n = getChildCount();
        if (n == 0 || getWidth() == 0) return;
        float t = 1f;
        if (animating) {
            t = progress(SystemClock.uptimeMillis());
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

        // 柔光垫底
        h.set(r.left - dp(1.5f), r.top - dp(1.5f), r.right + dp(1.5f), r.bottom + dp(1.5f));
        canvas.drawRoundRect(h, rad + dp(1.5f), rad + dp(1.5f), halo);

        fill.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom,
                0x5A4CAF50, 0x1A4CAF50, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(r, rad, rad, fill);
        fill.setShader(null);
        canvas.drawRoundRect(r, rad, rad, stroke);
        super.dispatchDraw(canvas);
    }
}