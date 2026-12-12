package com.xiaoling.pro;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面悬浮歌词。
 *
 * 三种样式：
 * 0 胶囊 —— 一层很淡的磨砂胶囊 + 左侧暖色呼吸条（默认）
 * 1 极简 —— 完全无底色，只靠柔和阴影把字托起来，最不挡视野
 * 2 卡片 —— 稍厚一点的暗卡片，带来源小字，适合浅色壁纸
 *
 * 文字仍然是自绘折行，不省略任何字符。
 */
public class FloatLyricView extends View {

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;

    private final TextPaint curPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint nextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF barRect = new RectF();
    private final RectF edgeRect = new RectF();

    private String current = "";
    private String next = "";
    private String tag = "";

    private float textSize = 17f;
    private float radius;
    private float padH;
    private float padV;
    private float barW;

    private List<String> curLines = new ArrayList<>();
    private List<String> nextLines = new ArrayList<>();

    private int bgAlpha = 46;
    private int style = STYLE_CAPSULE;
    private float fade = 1f;
    private int maxTextW;

    public FloatLyricView(Context c) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        radius = 22 * d;
        padH = 15 * d;
        padV = 12 * d;
        barW = 3 * d;
        curPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        curPaint.setColor(0xFFFFFFFF);
        curPaint.setTextSize(17f * getResources().getDisplayMetrics().scaledDensity);
        nextPaint.setColor(0xC0FFE9DE);
        nextPaint.setTextSize(12f * getResources().getDisplayMetrics().scaledDensity);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        maxTextW = (int) (screenW - 2 * (padH + barW + 8 * d) - 76 * d);
    }

    public void setMaxTextWidth(int px) {
        maxTextW = px;
        relayout();
    }

    public void setBgAlpha(int a) {
        bgAlpha = Math.max(0, Math.min(255, a));
        invalidate();
    }

    public int getBgAlpha() {
        return bgAlpha;
    }

    /** 0 胶囊 / 1 极简 / 2 卡片 */
    public void setStyle(int s) {
        style = Math.max(0, Math.min(2, s));
        applyStylePadding();
    }

    public int getStyle() {
        return style;
    }

    private void applyStylePadding() {
        float d = getResources().getDisplayMetrics().density;
        if (style == STYLE_MINIMAL) {
            padH = 6 * d;
            padV = 5 * d;
            radius = 12 * d;
        } else if (style == STYLE_CARD) {
            padH = 16 * d;
            padV = 13 * d;
            radius = 18 * d;
        } else {
            padH = 15 * d;
            padV = 12 * d;
            radius = 22 * d;
        }
        relayout();
    }

    public void setFade(float f) {
        fade = f;
        invalidate();
    }

    public float getFade() {
        return fade;
    }

    public void setTextSizeSp(float sp) {
        textSize = Math.max(12f, Math.min(22f, sp));
        float sd = getResources().getDisplayMetrics().scaledDensity;
        curPaint.setTextSize(textSize * sd);
        nextPaint.setTextSize(Math.max(10f, textSize - 5f) * sd);
        relayout();
    }

    public void setTag(String t) {
        tag = t == null ? "" : t;
        invalidate();
    }

    public void setLines(String currentLine, String nextLine) {
        String c = currentLine == null ? "" : currentLine;
        String n = nextLine == null ? "" : nextLine;
        if (c.equals(current) && n.equals(next)) return;
        current = c;
        next = n;
        relayout();
        ObjectAnimator a = ObjectAnimator.ofFloat(this, "fade", 0.35f, 1f);
        a.setDuration(240);
        a.setInterpolator(new DecelerateInterpolator());
        a.start();
    }

    private void relayout() {
        curLines = wrap(current, curPaint, maxTextW);
        nextLines = wrap(next, nextPaint, maxTextW);
        requestLayout();
        invalidate();
    }

    /** 按宽度折行，保证一个字符都不丢 */
    public static List<String> wrap(String text, Paint paint, float maxWidth) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                out.add(line.toString());
                line.setLength(0);
                continue;
            }
            line.append(ch);
            if (paint.measureText(line, 0, line.length()) > maxWidth && line.length() > 1) {
                line.setLength(line.length() - 1);
                if (line.length() > 0) out.add(line.toString());
                line.setLength(0);
                line.append(ch);
            }
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        float d = getResources().getDisplayMetrics().density;
        float lineH = curPaint.getTextSize() * 1.3f;
        float nextH = nextPaint.getTextSize() * 1.3f;
        float maxLineW = 0;
        for (String l : curLines) maxLineW = Math.max(maxLineW, curPaint.measureText(l));
        for (String l : nextLines) maxLineW = Math.max(maxLineW, nextPaint.measureText(l));

        int textW = (int) Math.min(maxLineW + 1, maxTextW);
        int w = (int) (padH * 2 + barW + 8 * d + textW);
        int rows = Math.max(1, curLines.size());
        int h = (int) (padV * 2 + rows * lineH
                + (nextLines.isEmpty() ? 0 : nextLines.size() * nextH + 4 * d));
        if (style == STYLE_CARD && !tag.isEmpty()) h += (int) (12 * d);
        setMeasuredDimension(resolveSize(w, widthSpec), resolveSize(h, heightSpec));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        float d = getResources().getDisplayMetrics().density;
        rect.set(0, 0, w, h);

        drawBackground(c, w, h, d);

        float x = padH + barW + 8 * d;
        float y = padV + curPaint.getTextSize() * 0.95f;

        curPaint.setAlpha((int) (255 * fade));
        nextPaint.setAlpha((int) (192 * fade));
        for (String l : curLines) {
            c.drawText(l, x, y, curPaint);
            y += curPaint.getTextSize() * 1.3f;
        }
        if (!nextLines.isEmpty()) {
            y += 4 * d + nextPaint.getTextSize() * 0.9f;
            for (String l : nextLines) {
                c.drawText(l, x, y, nextPaint);
                y += nextPaint.getTextSize() * 1.3f;
            }
        }
        if (style == STYLE_CARD && !tag.isEmpty()) {
            tagPaint.setTextSize(9.5f * getResources().getDisplayMetrics().scaledDensity);
            tagPaint.setColor(0x66FFE9DE);
            tagPaint.setShadowLayer(0, 0, 0, 0);
            c.drawText(tag, x, h - padV * 0.6f, tagPaint);
        }
    }

    private void drawBackground(Canvas c, int w, int h, float d) {
        int topA = bgAlpha;
        int botA = (int) (bgAlpha * 0.68f);

        if (style != STYLE_MINIMAL) {
            bgPaint.setShader(new LinearGradient(0, 0, 0, h,
                    (topA << 24) | 0x1A1310, (botA << 24) | 0x140F0D, Shader.TileMode.CLAMP));
            bgPaint.setShadowLayer(10 * d, 0, 3 * d, 0x55000000);
            c.drawRoundRect(rect, radius, radius, bgPaint);
            bgPaint.clearShadowLayer();
            bgPaint.setShader(null);

            edgeRect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(0.8f * d);
            edgePaint.setShader(new LinearGradient(0, 0, w, h,
                    0x3AFFFFFF, 0x10FFFFFF, Shader.TileMode.CLAMP));
            c.drawRoundRect(edgeRect, radius, radius, edgePaint);
            edgePaint.setShader(null);
        }

        barRect.set(padH * 0.5f, padV, padH * 0.5f + barW, h - padV);
        barPaint.setShader(new LinearGradient(0, padV, 0, h - padV,
                0xFFFFC49B, 0xFFFF7C9B, Shader.TileMode.CLAMP));
        barPaint.setAlpha(230);
        c.drawRoundRect(barRect, barW / 2f, barW / 2f, barPaint);
        barPaint.setShader(null);

        if (style == STYLE_MINIMAL) {
            curPaint.setShadowLayer(8 * d, 0, 2 * d, 0xCC000000);
            nextPaint.setShadowLayer(6 * d, 0, 2 * d, 0xAA000000);
        } else {
            curPaint.setShadowLayer(5 * d, 0, 1 * d, 0x88000000);
            nextPaint.setShadowLayer(4 * d, 0, 1 * d, 0x66000000);
        }
    }
}