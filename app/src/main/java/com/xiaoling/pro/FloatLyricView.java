package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面悬浮歌词的绘制。
 * 不用 TextView —— TextView 一旦被父容器量窄就会自作主张省略成“…”，
 * 这里自己按宽度折行，折出来的每一行都完整画出来，永远不会出现省略号，
 * 高度也跟着行数自己长，所以不可能再“显示不全”。
 * 背景默认很淡（几乎透明），只留一层很薄的暖色雾和细边，不挡视野。
 */
public class FloatLyricView extends View {

    private final TextPaint curPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint nextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private String current = "";
    private String next = "";
    private String tag = "";

    private float textSize = 17f;
    private float radius;
    private final float padH;
    private final float padV;
    private final float barW;

    private List<String> curLines = new ArrayList<>();
    private List<String> nextLines = new ArrayList<>();

    /** 玻璃透明度：0 = 全透明，255 = 全黑 */
    private int bgAlpha = 46;

    private int maxTextW;

    public FloatLyricView(Context c) {
        super(c);
        float d = getResources().getDisplayMetrics().density;
        radius = 20 * d;
        padH = 14 * d;
        padV = 11 * d;
        barW = 3 * d;
        curPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        curPaint.setColor(0xFFFFFFFF);
        curPaint.setTextSize(17f * getResources().getDisplayMetrics().scaledDensity);
        nextPaint.setColor(0xC0FFE9DE);
        nextPaint.setTextSize(12f * getResources().getDisplayMetrics().scaledDensity);
        curPaint.setShadowLayer(6f, 0, 1, 0xCC000000);
        nextPaint.setShadowLayer(5f, 0, 1, 0xAA000000);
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
        current = currentLine == null ? "" : currentLine;
        next = nextLine == null ? "" : nextLine;
        relayout();
    }

    private void relayout() {
        curLines = wrap(current, curPaint, maxTextW);
        nextLines = wrap(next, nextPaint, maxTextW);
        requestLayout();
        invalidate();
    }

    /**
     * 按宽度折行，保证一个字符都不丢（不做省略）。
     * 这个方法同时被单元测试调用，验证“任何长度都不丢字”。
     */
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
                // 这一个字放不下，挪到下一行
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
        float lineH = curPaint.getTextSize() * 1.28f;
        float nextH = nextPaint.getTextSize() * 1.26f;
        float maxLineW = 0;
        for (String l : curLines) maxLineW = Math.max(maxLineW, curPaint.measureText(l));
        for (String l : nextLines) maxLineW = Math.max(maxLineW, nextPaint.measureText(l));

        int textW = (int) Math.min(maxLineW + 1, maxTextW);
        int w = (int) (padH * 2 + barW + 8 * getResources().getDisplayMetrics().density + textW);
        int h = (int) (padV * 2 + Math.max(1, curLines.size()) * lineH
                + (nextLines.isEmpty() ? 0 : nextLines.size() * nextH + 3 * getResources().getDisplayMetrics().density));
        setMeasuredDimension(resolveSize(w, widthSpec), resolveSize(h, heightSpec));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        float d = getResources().getDisplayMetrics().density;
        rect.set(0, 0, w, h);

        // 极淡的底：几乎透明，只保证白字在黑壁纸/亮壁纸上都看得清
        bgPaint.setShader(new LinearGradient(0, 0, 0, h,
                0x00000000 | (bgAlpha << 24), 0x00000000 | ((int) (bgAlpha * 0.72f) << 24),
                Shader.TileMode.CLAMP));
        c.drawRoundRect(rect, radius, radius, bgPaint);

        // 左侧暖色呼吸条
        barPaint.setShader(new LinearGradient(0, padV, 0, h - padV,
                0xFFFFB38A, 0xFFFF7C9B, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(padH * 0.55f, padV, padH * 0.55f + barW, h - padV),
                barW / 2f, barW / 2f, barPaint);

        float x = padH + barW + 8 * d;
        float y = padV + curPaint.getTextSize();

        for (String l : curLines) {
            c.drawText(l, x, y, curPaint);
            y += curPaint.getTextSize() * 1.28f;
        }
        if (!nextLines.isEmpty()) {
            y += 3 * d;
            y += nextPaint.getTextSize() - nextPaint.getTextSize() * 0.1f;
            for (String l : nextLines) {
                c.drawText(l, x, y, nextPaint);
                y += nextPaint.getTextSize() * 1.26f;
            }
        }

        if (!tag.isEmpty()) {
            edgePaint.setTextSize(9f * getResources().getDisplayMetrics().scaledDensity);
            edgePaint.setColor(0x66FFE9DE);
            c.drawText(tag, w - padH * 0.9f - edgePaint.measureText(tag), padV + 8 * d, edgePaint);
        }

        // 一圈极细的边，让它在任何背景上都有轮廓，但不厚重
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(0.8f * d);
        edgePaint.setShader(new LinearGradient(0, 0, w, h,
                0x55FFFFFF, 0x18FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(0.4f, 0.4f, w - 0.4f, h - 0.4f), radius, radius, edgePaint);
        edgePaint.setShader(null);
    }
}