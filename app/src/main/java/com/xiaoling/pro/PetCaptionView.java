package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.View;

/**
 * 桌宠悬浮字幕：支持全文显示、按朗读进度逐字提亮，并让读到的那一行平滑滚到视野中。
 * 不再截断长回复，也不再固定 12 秒就消失；朗读说完整段后由服务收起。
 */
public final class PetCaptionView extends View {

    private final TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint lit = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private final float d;
    private float scale = 1f;
    private float padL, padT, padR, padB;
    private float corner;
    private float maxH;
    private float lineH;

    private String text = "";
    private String layoutText = "";
    private int layoutWidth = -1;
    private StaticLayout layout;
    private StaticLayout litLayout;
    private int spoken = 0;
    private int total = 0;
    private float scroll = 0f;
    private float scrollTarget = 0f;
    private int bgW = -1, bgH = -1;

    public PetCaptionView(Context ctx) {
        super(ctx);
        d = ctx.getResources().getDisplayMetrics().density;
        ink.setColor(0xFFC9D6F4);
        android.graphics.Typeface tf = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL);
        ink.setTypeface(tf);
        lit.setColor(0xFFFFFFFF);
        // 与普通层使用同一字型/字号，保证高亮裁切位置和排版完全重合；立体感交给柔光和阴影
        lit.setTypeface(tf);
        bg.setStyle(Paint.Style.FILL);
        edge.setStyle(Paint.Style.STROKE);
        edge.setColor(0x5CFFFFFF);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        applyScale();
        setElevation(8f * d);
        setClickable(true);
    }

    /** 气泡与文字整体缩放（0.82 小 / 1.0 标准 / 1.25 大 / 1.55 特大），外部设置里可实时切换。 */
    public void setBubbleScale(float sc) {
        float v = Math.max(0.6f, Math.min(2.0f, sc));
        if (Math.abs(v - scale) < 0.01f) return;
        scale = v;
        applyScale();
        layoutWidth = -1;
        layoutText = "";
        requestLayout();
        invalidate();
    }

    private void applyScale() {
        padL = 14f * d * scale;
        padT = 9f * d * scale;
        padR = 14f * d * scale;
        padB = 10f * d * scale;
        corner = 18f * d * scale;
        maxH = 126f * d * scale;
        lineH = 20f * d * scale;
        float sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13.5f * scale,
                getResources().getDisplayMetrics());
        ink.setTextSize(sp);
        lit.setTextSize(sp);
        lit.setShadowLayer(2.2f * d * scale, 0f, 0.6f * d * scale, 0x778AD8FF);
        edge.setStrokeWidth(Math.max(1f, d * Math.max(1f, scale)));
    }

    public void setCaption(String full, int spokenChars, int totalChars) {
        String t = full == null ? "" : full.trim();
        boolean changed = !t.equals(text);
        if (changed) {
            text = t;
            layoutWidth = -1;
            scroll = 0f;
            scrollTarget = 0f;
        }
        spoken = Math.max(0, spokenChars);
        total = Math.max(0, totalChars);
        // 同一段文字只更新朗读进度时不用重新 measure/layout，减少朗读期间每几十毫秒一次的布局和对象分配
        if (changed) requestLayout();
        invalidate();
    }

    /** 纯状态文字（在听 / 正在想 / 出错提示）按普通未高亮样式显示。 */
    public void setStatus(String status) {
        setCaption(status, 0, 0);
    }

    public void setProgressByRatio(int spokenChars, int totalChars) {
        if (totalChars <= 0) return;
        spoken = Math.max(0, Math.min(totalChars, spokenChars));
        total = totalChars;
        invalidate();
    }

    private void ensureLayout(int width) {
        int inner = Math.max(40, width - Math.round(padL + padR));
        if (layout != null && inner == layoutWidth && text.equals(layoutText)) return;
        layoutWidth = inner;
        layoutText = text;
        if (text.isEmpty()) {
            layout = null;
            litLayout = null;
            return;
        }
        float extra = 2f * d * scale;
        layout = StaticLayout.Builder.obtain(text, 0, text.length(), ink, inner)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(extra, 1.06f)
                .build();
        litLayout = StaticLayout.Builder.obtain(text, 0, text.length(), lit, inner)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(extra, 1.06f)
                .build();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        if (w <= 0) w = Math.round(280 * getResources().getDisplayMetrics().density);
        ensureLayout(w);
        int contentH = layout == null ? Math.round(lineH) : layout.getHeight();
        int natural = Math.round(contentH + padT + padB);
        int max = Math.round(maxH + padT + padB);
        int min = Math.round(lineH + padT + padB);
        setMeasuredDimension(w, Math.max(min, Math.min(max, natural)));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float radius = Math.min(corner, h * 0.45f);
        rect.set(1f, 1f, w - 1f, h - 1f);
        if (bgW != w || bgH != h) {
            bgW = w;
            bgH = h;
            bg.setShader(new LinearGradient(0f, 0f, w, h,
                    new int[]{0xF21C2B48, 0xF010182C, 0xF20A1020},
                    new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        }
        c.drawRoundRect(rect, radius, radius, bg);
        c.drawRoundRect(rect, radius, radius, edge);
        ensureLayout(w);
        if (layout == null) return;

        float viewH = h - padT - padB;
        int len = text.length();
        int cursor = total > 0 && len > 0
                ? Math.max(0, Math.min(len, Math.round(spoken / (float) Math.max(1, total) * len)))
                : 0;
        // 目标滚动：让正在读的那一行稳定停在视窗 68% 处，后面的新字会随着语速一行行往下滚
        int activeLine = layout.getLineForOffset(Math.min(cursor, len));
        float lineTop = layout.getLineTop(activeLine);
        float lineBottom = layout.getLineBottom(activeLine);
        if (layout.getHeight() <= viewH + 0.5f) {
            scrollTarget = 0f;
        } else {
            float keep = viewH * 0.68f;
            float want = lineTop - (keep - (lineBottom - lineTop));
            scrollTarget = Math.max(0f, Math.min(layout.getHeight() - viewH, want));
        }
        if (Math.abs(scrollTarget - scroll) > 0.25f) {
            scroll += (scrollTarget - scroll) * 0.20f;
            postInvalidateOnAnimation();
        } else {
            scroll = scrollTarget;
        }

        int save = c.save();
        c.clipRect(padL, padT, w - padR, h - padB);
        c.translate(padL, padT - scroll);
        layout.draw(c);
        if (cursor > 0 && litLayout != null) {
            for (int i = 0; i < layout.getLineCount(); i++) {
                int ls = layout.getLineStart(i);
                int le = layout.getLineEnd(i);
                if (cursor <= ls) break;
                int end = Math.min(cursor, le);
                if (end <= ls) continue;
                float xEnd = layout.getPrimaryHorizontal(end) + 1.5f;
                int s2 = c.save();
                c.clipRect(0f, layout.getLineTop(i) - 2f, Math.max(0f, xEnd), layout.getLineBottom(i) + 2f);
                litLayout.draw(c);
                c.restoreToCount(s2);
            }
        }
        c.restoreToCount(save);
    }
}