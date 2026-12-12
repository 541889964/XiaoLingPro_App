package com.xiaoling.pro;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面悬浮歌词（第三版）。
 *
 * 四种样式各有各的排版，不是同一个壳换颜色：
 * 0 胶囊 —— 磨砂胶囊，左侧竖条随进度长高，当前句逐字染色 + 下一句预览
 * 1 极简 —— 无底色单行，只有逐字染色和柔和投影，最不挡视野
 * 2 卡片 —— 厚一点的暗卡片，带来源小字和底部进度线
 * 3 灵动岛 —— 顶部黑色药丸，左边呼吸圆点、中间单行逐字、右边播放波形
 *
 * 换句不再整体淡出淡入（那会黑一下），改成新旧两句交叉淡化；
 * 换样式也有缩放 + 淡化过渡。
 */
public class FloatLyricView extends View {

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;
    public static final int STYLE_ISLAND = 3;
    public static final int STYLE_COUNT = 4;

    private final TextPaint curPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint nextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint prevPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wavePath = new Path();
    private final RectF rect = new RectF();
    private final RectF barRect = new RectF();
    private final RectF edgeRect = new RectF();

    private String current = "";
    private String next = "";
    private String tag = "";

    /** 交叉淡化：上一句在下面慢慢退掉 */
    private String prevText = "";
    private float prevFade = 0f;

    private float textSize = 17f;
    private float radius;
    private float padH;
    private float padV;
    private float barW;

    private List<String> curLines = new ArrayList<>();
    private List<String> nextLines = new ArrayList<>();
    private List<String> prevLines = new ArrayList<>();

    private int bgAlpha = 46;
    private int style = STYLE_CAPSULE;
    private float fade = 1f;
    private int maxTextW;
    private int accent = 0xFFFFC49B;

    // 时间轴：整句起点 / 终点 / 最近一次拿到的播放位置
    private long lineStart = 0;
    private long lineEnd = 0;
    private long posAt = 0;
    private long setAt = 0;
    private boolean playing = false;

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
        prevPaint.setColor(0xFFFFFFFF);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        maxTextW = (int) (screenW - 2 * (padH + barW + 8 * d) - 76 * d);
    }

    // ---------------- 对外接口 ----------------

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

    public void setAccent(int color) {
        accent = color;
        invalidate();
    }

    public void setStyle(int s) {
        int ns = Math.max(0, Math.min(STYLE_ISLAND, s));
        if (ns == style) return;
        style = ns;
        applyStylePadding();
        // 换样式给个轻过渡：缩一下再摊开，不闪黑
        animate().cancel();
        setScaleX(0.94f);
        setScaleY(0.94f);
        setAlpha(0.4f);
        animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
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
            barW = 0;
        } else if (style == STYLE_CARD) {
            padH = 16 * d;
            padV = 13 * d;
            radius = 18 * d;
            barW = 0;
        } else if (style == STYLE_ISLAND) {
            padH = 14 * d;
            padV = 9 * d;
            radius = 24 * d;
            barW = 0;
        } else {
            padH = 15 * d;
            padV = 12 * d;
            radius = 22 * d;
            barW = 3 * d;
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
        // 旧句留一层做交叉淡化，避免整块淡出时的“黑一下”
        if (!current.isEmpty()) {
            prevText = current;
            prevFade = 1f;
        }
        current = c;
        next = n;
        relayout();
        ObjectAnimator a = ObjectAnimator.ofFloat(this, "fade", 0.55f, 1f);
        a.setDuration(220);
        a.setInterpolator(new DecelerateInterpolator());
        a.start();
        // 灵动岛：换句时轻轻扩一下，像岛屿呼吸，不是硬切
        if (style == STYLE_ISLAND) {
            animate().cancel();
            setScaleX(0.92f);
            animate().scaleX(1f).setDuration(240)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    /** 服务端每 500ms 推一次位置，这里自己往前外推，逐字染色才连得上 */
    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 800);
        posAt = pos;
        setAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        invalidate();
    }

    private long now() {
        long p = posAt;
        if (playing) p += SystemClock.uptimeMillis() - setAt;
        return p;
    }

    private float progress() {
        long n = now();
        if (n <= lineStart) return 0f;
        if (n >= lineEnd) return 1f;
        return (n - lineStart) / (float) Math.max(1, lineEnd - lineStart);
    }

    private void relayout() {
        prevLines = wrap(prevText, curPaint, maxTextW);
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

    // ---------------- 测量 ----------------

    private List<String> visibleCurLines() {
        if (style == STYLE_MINIMAL || style == STYLE_ISLAND) {
            return curLines.isEmpty() ? curLines : curLines.subList(0, 1);
        }
        return curLines;
    }

    private List<String> visibleNextLines() {
        if (style == STYLE_MINIMAL || style == STYLE_ISLAND) return new ArrayList<>();
        return nextLines;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        float d = getResources().getDisplayMetrics().density;
        List<String> cur = visibleCurLines();
        List<String> nxt = visibleNextLines();
        float lineH = curPaint.getTextSize() * 1.3f;
        float nextH = nextPaint.getTextSize() * 1.3f;
        float maxLineW = 0;
        for (String l : cur) maxLineW = Math.max(maxLineW, curPaint.measureText(l));
        for (String l : nxt) maxLineW = Math.max(maxLineW, nextPaint.measureText(l));

        int textW = (int) Math.min(maxLineW + 1, maxTextW);
        int extra = 0;
        if (style == STYLE_ISLAND) extra = (int) (18 * d);      // 左边圆点
        if (style == STYLE_CAPSULE) extra = (int) (barW + 8 * d);
        int w = (int) (padH * 2 + extra + textW);
        if (style == STYLE_ISLAND) w += (int) (26 * d);         // 右边波形

        int rows = Math.max(1, cur.size());
        int h = (int) (padV * 2 + rows * lineH
                + (nxt.isEmpty() ? 0 : nxt.size() * nextH + 4 * d));
        if (style == STYLE_CARD && !tag.isEmpty()) h += (int) (13 * d);
        if (style == STYLE_CARD) h += (int) (3 * d);
        if (style == STYLE_ISLAND) h = Math.max(h, (int) (40 * d));
        setMeasuredDimension(resolveSize(w, widthSpec), resolveSize(h, heightSpec));
    }

    // ---------------- 绘制 ----------------

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        float d = getResources().getDisplayMetrics().density;
        rect.set(0, 0, w, h);

        float p = progress();
        drawBackground(c, w, h, d, p);

        float x = padH + barW + (style == STYLE_CAPSULE ? 8 * d : 0);
        if (style == STYLE_ISLAND) x = padH + 19 * d;

        // 旧句垫在下面退场
        if (prevFade > 0 && !prevLines.isEmpty()) {
            float py = padV + curPaint.getTextSize() * 0.95f;
            prevPaint.setTextSize(curPaint.getTextSize());
            prevPaint.setTypeface(curPaint.getTypeface());
            prevPaint.setAlpha((int) (255 * prevFade * fade));
            for (String l : prevLines) {
                c.drawText(l, x, py, prevPaint);
                py += curPaint.getTextSize() * 1.3f;
            }
            prevFade -= 0.08f;
            if (prevFade < 0) prevFade = 0;
            postInvalidateOnAnimation();
        }

        float y = padV + curPaint.getTextSize() * 0.95f;
        int totalChars = 0;
        for (String l : visibleCurLines()) totalChars += l.length();
        float lit = p * totalChars;

        for (String l : visibleCurLines()) {
            drawKaraokeLine(c, l, x, y, lit);
            lit -= l.length();
            y += curPaint.getTextSize() * 1.3f;
        }

        if (!visibleNextLines().isEmpty()) {
            y += 4 * d + nextPaint.getTextSize() * 0.9f;
            nextPaint.setAlpha((int) (192 * fade));
            nextPaint.setShadowLayer(4 * d, 0, 1 * d, 0x66000000);
            for (String l : visibleNextLines()) {
                c.drawText(l, x, y, nextPaint);
                y += nextPaint.getTextSize() * 1.3f;
            }
        }

        if (style == STYLE_CARD && !tag.isEmpty()) {
            tagPaint.setTextSize(9.5f * getResources().getDisplayMetrics().scaledDensity);
            tagPaint.setColor(0x66FFE9DE);
            tagPaint.setShadowLayer(0, 0, 0, 0);
            c.drawText(tag, x, h - padV * 0.75f, tagPaint);
        }

        if (playing) postInvalidateOnAnimation();
    }

    /** 逐字染色：已经唱到的字用强调色，正在唱的那个字做一半一半的裁切 */
    private void drawKaraokeLine(Canvas c, String line, float x, float baseline, float charsToFill) {
        curPaint.setTextSize(textSize * getResources().getDisplayMetrics().scaledDensity);
        curPaint.setShadowLayer(5 * getResources().getDisplayMetrics().density, 0,
                getResources().getDisplayMetrics().density, 0x88000000);
        curPaint.setColor(0xFFFFFFFF);
        curPaint.setAlpha((int) (255 * 0.72f * fade));
        c.drawText(line, x, baseline, curPaint);

        if (charsToFill <= 0) return;
        int full = (int) Math.floor(charsToFill);
        float part = charsToFill - full;
        full = Math.min(full, line.length());

        float litW = full >= line.length() ? curPaint.measureText(line)
                : curPaint.measureText(line, 0, full);
        if (part > 0 && full < line.length()) {
            litW += curPaint.measureText(line, full, full + 1) * part;
        }
        if (litW <= 0) return;

        int save = c.save();
        c.clipRect(x - 1, baseline - curPaint.getTextSize() * 1.25f,
                x + litW + 1, baseline + curPaint.getTextSize() * 0.4f);
        curPaint.setColor(accent);
        curPaint.setAlpha((int) (255 * fade));
        c.drawText(line, x, baseline, curPaint);
        c.restoreToCount(save);
    }

    private void drawBackground(Canvas c, int w, int h, float d, float p) {
        int topA = bgAlpha;
        int botA = (int) (bgAlpha * 0.68f);

        if (style == STYLE_ISLAND) {
            bgPaint.setShader(null);
            bgPaint.setColor(0xF0000000);
            bgPaint.setShadowLayer(12 * d, 0, 4 * d, 0x66000000);
            c.drawRoundRect(rect, h / 2f, h / 2f, bgPaint);
            bgPaint.clearShadowLayer();

            // 左侧圆点：跟着节拍呼吸
            float pulse = playing
                    ? 1f + 0.18f * (float) Math.sin(SystemClock.uptimeMillis() / 260.0)
                    : 1f;
            dotPaint.setColor(accent);
            dotPaint.setAlpha(235);
            c.drawCircle(padH + 6 * d, h / 2f, 4.2f * d * pulse, dotPaint);

            // 右侧三根波形
            float bx = w - padH - 14 * d;
            float baseY = h / 2f;
            wavePath.reset();
            for (int i = 0; i < 3; i++) {
                float amp = playing
                        ? (0.35f + 0.65f * Math.abs((float) Math.sin(
                        SystemClock.uptimeMillis() / (240.0 + i * 90) + i)))
                        : 0.28f;
                float hh = 9 * d * amp;
                float xx = bx + i * 4.2f * d;
                wavePath.moveTo(xx, baseY - hh);
                wavePath.lineTo(xx, baseY + hh);
            }
            Paint wv = edgePaint;
            wv.setStyle(Paint.Style.STROKE);
            wv.setStrokeWidth(1.6f * d);
            wv.setStrokeCap(Paint.Cap.ROUND);
            wv.setShader(null);
            wv.setColor(accent);
            wv.setAlpha(220);
            c.drawPath(wavePath, wv);
            return;
        }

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

        if (style == STYLE_CAPSULE) {
            // 左侧竖条：底槽 + 进度
            barRect.set(padH * 0.5f, padV, padH * 0.5f + barW, h - padV);
            barPaint.setShader(null);
            barPaint.setColor(0x33FFFFFF);
            c.drawRoundRect(barRect, barW / 2f, barW / 2f, barPaint);

            float full = barRect.height();
            barRect.top = barRect.bottom - full * Math.max(0.02f, p);
            barPaint.setShader(new LinearGradient(0, barRect.top, 0, barRect.bottom,
                    0xFFFFD3AE, accent, Shader.TileMode.CLAMP));
            barPaint.setAlpha(235);
            c.drawRoundRect(barRect, barW / 2f, barW / 2f, barPaint);
            barPaint.setShader(null);
        }

        if (style == STYLE_CARD) {
            // 底部细进度线
            float lh = 2.2f * d;
            float bw = w - padH * 2;
            barRect.set(padH, h - padV * 0.55f - lh, padH + bw * p, h - padV * 0.55f);
            barPaint.setShader(null);
            barPaint.setColor(accent);
            barPaint.setAlpha(210);
            c.drawRoundRect(barRect, lh / 2f, lh / 2f, barPaint);
        }

        if (style == STYLE_MINIMAL) {
            curPaint.setShadowLayer(8 * d, 0, 2 * d, 0xCC000000);
            nextPaint.setShadowLayer(6 * d, 0, 2 * d, 0xAA000000);
        } else {
            curPaint.setShadowLayer(5 * d, 0, 1 * d, 0x88000000);
            nextPaint.setShadowLayer(4 * d, 0, 2 * d, 0x66000000);
        }
    }
}