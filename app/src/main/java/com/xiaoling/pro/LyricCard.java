package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.View;

/**
 * 桌面悬浮歌词卡片（12.26.6 全面重做，Canvas 自绘）。
 *
 * 之前的问题：
 *  - 逐字只是 ForegroundColorSpan 整字硬切，没有「从上一个字跳到下一个字」的过渡；
 *  - 位置钟是简单 pos + elapsed，不认倍速 / 采样时刻 / 歌词校时偏移，暂停恢复和拖动后会偏；
 *  - 没有封面主色联动、没有动态光晕，观感像纯文本通知。
 *
 * 现在：
 *  - 与 Folia 共用同一套逐字时间（KRC/YRC）：每个字按起止时间做从左到右扫光；
 *  - 到字瞬间轻跳（放大 1.12 + 上浮 1.6dp，75ms 回落）+ 主色光晕；
 *  - 一颗暖色灯珠按「下一个字起唱时间」在字心之间平滑滑行，视觉上明确从这一字跳到下一字；
 *  - 底部进度光束跟随整句演唱进度推到头，末端带亮点；
 *  - 支持封面主色 accent 联动、卡片头（小封面 + 歌名/歌手 + 来源）、三种样式、换句轻托入场。
 */
public class LyricCard extends View {

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;

    // ---------------- 外观状态 ----------------
    private int style = STYLE_CAPSULE;
    private int accent = 0xFFFFC49B;
    private int bgAlpha = 150;
    private float fade = 1f;
    private float textPx = 54f;
    private int maxTextW = 800;
    private float density = 3f;

    // ---------------- 内容 ----------------
    private String current = "";
    private String next = "";
    private String tag = "";
    private String songTitle = "";
    private String songArtist = "";
    private Bitmap coverBmp;

    // ---------------- 时间 ----------------
    private final LyricClock clock = new LyricClock();
    private boolean playing = false;
    private int offsetMs = 0;
    private long lineStart = 0;
    private long lineEnd = 0;
    private long wordsBase = Long.MIN_VALUE;
    private long[] wStart;
    private long[] wEnd;
    private long[] absStart = new long[0];
    private long[] absEnd = new long[0];
    private long lineAt = 0L;                 // 换句动画起点（uptime）

    // ---------------- 排版缓存 ----------------
    private final class Layout {
        String text = "";
        int count = 0;
        boolean truncated = false;
        String[] glyph;
        float[] x;          // 每个字中心（相对文本内容左边缘）
        float[] w;          // 每个字宽度
        float[] baseline;   // 每个字基线（相对文本块顶部）
        float rowH;
        float blockH;
        float textW;
        int rows;
    }

    private Layout layout;
    private String cacheText = null;
    private float cachePx = -1f;
    private int cacheMaxW = -1;
    private int cacheStyle = -1;

    // ---------------- 画笔 ----------------
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final TextPaint smallPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();
    private final RectF barRect = new RectF();
    private final Path clipPath = new Path();
    private final Matrix covMat = new Matrix();
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private Bitmap glowBmp;
    private int glowAccent = 0;

    public LyricCard(Context c) {
        super(c);
        density = getResources().getDisplayMetrics().density;
        textPx = TypedValueSp(17f);
        maxTextW = (int) (getResources().getDisplayMetrics().widthPixels * 0.74f);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        smallPaint.setTextAlign(Paint.Align.LEFT);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        buildGlow();
    }

    private float TypedValueSp(float sp) {
        return sp * getResources().getDisplayMetrics().scaledDensity;
    }

    private float uiScale() {
        float sw = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        return Math.max(1f, Math.min(1.4f, sw / 400f));
    }

    private float dp(float v) {
        return v * density;
    }

    // ==================== 对外接口（保持与旧版一致 + 新增） ====================

    public void setMaxTextWidth(int px) {
        int w = Math.min(px, getResources().getDisplayMetrics().widthPixels
                - (int) (dp(28) + dp(24)));
        if (w == maxTextW) return;
        maxTextW = Math.max((int) dp(120), w);
        invalidateLayout();
        requestLayout();
        invalidate();
    }

    public void setBgAlpha(int a) {
        bgAlpha = Math.max(0, Math.min(255, a));
        applyBackground();
        invalidate();
    }

    public int getBgAlpha() {
        return bgAlpha;
    }

    public void setAccent(int color) {
        int opaque = 0xFF000000 | (color & 0x00FFFFFF);
        if (opaque == accent) return;
        accent = opaque;
        buildGlow();
        invalidate();
    }

    public int getAccent() {
        return accent;
    }

    public void setStyle(int s) {
        int ns = Math.max(0, Math.min(STYLE_CARD, s));
        if (ns == style) return;
        style = ns;
        applyBackground();
        rebuildClip();
        invalidateLayout();
        requestLayout();
        animate().cancel();
        setPivotY(0f);
        setScaleX(0.96f);
        setScaleY(0.96f);
        setAlpha(0.55f);
        animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(190)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        invalidate();
    }

    public int getStyle() {
        return style;
    }

    public void setTextSizeSp(float sp) {
        float px = Math.max(12f, Math.min(26f, sp * uiScale())) * getResources().getDisplayMetrics().scaledDensity;
        if (Math.abs(px - textPx) < 0.1f) return;
        textPx = px;
        invalidateLayout();
        requestLayout();
        invalidate();
    }

    public void setTag(String t) {
        String s = t == null ? "" : t;
        if (s.equals(tag)) return;
        tag = s;
        invalidate();
    }

    public void setFade(float f) {
        fade = Math.max(0f, Math.min(1f, f));
        invalidate();
    }

    public float getFade() {
        return fade;
    }

    public void setSongInfo(String title, String artist) {
        String t = title == null ? "" : title;
        String a = artist == null ? "" : artist;
        if (t.equals(songTitle) && a.equals(songArtist)) return;
        songTitle = t;
        songArtist = a;
        if (style == STYLE_CARD) requestLayout();
        invalidate();
    }

    public void setCover(Bitmap b) {
        coverBmp = (b != null && !b.isRecycled()) ? b : null;
        invalidate();
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        invalidate();
    }

    public void setLines(String cur, String nxt) {
        String c = cur == null ? "" : cur;
        String n = nxt == null ? "" : nxt;
        if (c.equals(current) && n.equals(next)) return;
        current = c;
        next = n;
        wStart = null;
        wEnd = null;
        wordsBase = Long.MIN_VALUE;
        lineStart = 0;
        lineEnd = 0;
        absStart = new long[0];
        absEnd = new long[0];
        lineAt = SystemClock.uptimeMillis();
        invalidateLayout();
        requestLayout();
        invalidate();
    }

    /** 逐字时间（同 Folia：base 是行首绝对时间，words 内偏移相对行首） */
    public void setWords(long base, String words) {
        long[] st = null;
        long[] en = null;
        if (words != null && !words.isEmpty() && current != null) {
            long[][] w = LyricTiming.decodeWords(words, current.length());
            if (w != null) {
                st = w[0];
                en = w[1];
            }
        }
        wStart = st;
        wEnd = en;
        wordsBase = st == null ? Long.MIN_VALUE : base;
        rebuildTimes();
        invalidate();
    }

    /** 只更新这一句的起止范围（不碰预测钟：钟由每次广播的 setPosition 驱动） */
    public void setLineSpan(long start, long end) {
        lineStart = start;
        lineEnd = Math.max(end, start + 600);
        if (wStart == null) rebuildTimes();
        invalidate();
    }

    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 600);
        long now = SystemClock.uptimeMillis();
        clock.setSpeed(1f);
        clock.report(pos, isPlaying, now, now);
        playing = isPlaying;
        if (wStart == null) rebuildTimes();
        invalidate();
    }

    /** 每次播放进度广播调用：带采样时刻与倍速的预测钟，跨 170ms 广播仍逐帧平滑 */
    public void setPosition(long pos, boolean isPlaying, long atUptime, float speed) {
        long now = SystemClock.uptimeMillis();
        if (atUptime <= 0 || atUptime > now) atUptime = now;
        clock.setSpeed(speed <= 0f ? 1f : speed);
        clock.report(pos, isPlaying, atUptime, now);
        playing = isPlaying;
        invalidate();
    }

    // ==================== 排版 ====================

    private void invalidateLayout() {
        cacheText = null;
        layout = null;
    }

    private int maxRows() {
        if (style == STYLE_MINIMAL) return 1;
        if (style == STYLE_CARD) return 3;
        return 2;
    }

    private Layout ensureLayout() {
        if (cacheText != null && cacheText.equals(current)
                && Math.abs(cachePx - textPx) < 0.05f
                && cacheMaxW == maxTextW && cacheStyle == style && layout != null) {
            return layout;
        }
        cacheText = current;
        cachePx = textPx;
        cacheMaxW = maxTextW;
        cacheStyle = style;
        layout = buildLayout(current, textPx, maxTextW, maxRows());
        rebuildTimes();
        return layout;
    }

    private Layout buildLayout(String src, float basePx, float availW, int rowsMax) {
        Layout L = new Layout();
        L.text = src == null ? "" : src;
        int n = L.text.length();
        if (n == 0) {
            L.glyph = new String[0];
            L.x = new float[0];
            L.w = new float[0];
            L.baseline = new float[0];
            L.rowH = basePx * 1.30f;
            L.rows = 1;
            return L;
        }
        TextPaint p = new TextPaint(textPaint);
        float size = basePx;
        float[] cw = null;
        int[] rowOf = null;
        int used = n;
        boolean truncated = false;
        int rows = 0;
        for (int attempt = 0; attempt < 6; attempt++) {
            p.setTextSize(size);
            float[] widths = new float[n];
            for (int i = 0; i < n; i++) widths[i] = p.measureText(L.text, i, i + 1);
            int[] ro = new int[n];
            int row = 0;
            float acc = 0f;
            int fitCount = n;
            boolean cut = false;
            for (int i = 0; i < n; i++) {
                float c = widths[i];
                if (row > 0 && acc + c > availW) {
                    row++;
                    acc = 0f;
                }
                if (row >= rowsMax) {
                    fitCount = i;
                    cut = true;
                    break;
                }
                ro[i] = row;
                acc += c;
            }
            if (!cut) {
                cw = widths;
                rowOf = ro;
                rows = row + 1;
                used = n;
                truncated = false;
                break;
            }
            // 还能靠缩字号塞进 maxRows 就继续缩，否则用当前字号截断 + 省略号
            if (attempt < 5) {
                size *= 0.91f;
                continue;
            }
            cw = widths;
            rowOf = ro;
            rows = Math.max(1, row);
            used = fitCount;
            truncated = true;
            break;
        }
        if (cw == null) {
            p.setTextSize(size);
            cw = new float[n];
            for (int i = 0; i < n; i++) cw[i] = p.measureText(L.text, i, i + 1);
            rowOf = new int[n];
            rows = 1;
            used = n;
        }
        L.count = used;
        L.truncated = truncated;
        L.rows = rows;
        L.rowH = size * 1.30f;
        L.blockH = L.rowH * rows;
        L.glyph = new String[used];
        L.x = new float[used];
        L.w = new float[used];
        L.baseline = new float[used];
        // 计算每一行总宽与中心（左对齐：起点 0）
        float[] rowW = new float[rows];
        for (int i = 0; i < used; i++) rowW[rowOf[i]] += cw[i];
        float maxW = 0f;
        for (float v : rowW) if (v > maxW) maxW = v;
        if (truncated) maxW = Math.min(availW, maxW + p.measureText("…"));
        float[] cursor = new float[rows];
        for (int i = 0; i < used; i++) {
            int r = rowOf[i];
            L.glyph[i] = L.text.substring(i, i + 1);
            L.w[i] = cw[i];
            L.x[i] = cursor[r] + cw[i] * 0.5f;
            L.baseline[i] = r * L.rowH + size * 0.34f;
            cursor[r] += cw[i];
        }
        L.textW = maxW;
        L.rowH = L.rowH;
        return L;
    }

    private void rebuildTimes() {
        int n = current == null ? 0 : current.length();
        if (n == 0) {
            absStart = new long[0];
            absEnd = new long[0];
            return;
        }
        long[] cs = new long[n];
        long[] ce = new long[n];
        if (wStart != null && wEnd != null && wStart.length == n && wEnd.length == n
                && wordsBase != Long.MIN_VALUE) {
            for (int i = 0; i < n; i++) {
                cs[i] = wordsBase + wStart[i];
                ce[i] = Math.max(cs[i], wordsBase + wEnd[i]);
            }
        } else {
            long start = lineStart;
            long end = Math.max(lineEnd, start + 500);
            float total = 0f;
            float[] w = new float[n];
            for (int i = 0; i < n; i++) {
                char ch = current.charAt(i);
                if (Character.isWhitespace(ch)) w[i] = 0.40f;
                else if (ch >= 0x2E80) w[i] = 1f;
                else if (Character.isLetterOrDigit(ch)) w[i] = 0.58f;
                else w[i] = 0.25f;
                total += w[i];
            }
            if (total <= 0) total = 1f;
            float acc = 0f;
            for (int i = 0; i < n; i++) {
                cs[i] = start + (long) ((end - start) * (acc / total));
                acc += w[i];
                ce[i] = start + (long) ((end - start) * (acc / total));
                if (ce[i] <= cs[i]) ce[i] = cs[i] + 40;
            }
        }
        absStart = cs;
        absEnd = ce;
    }

    // ==================== 背景与光晕 ====================

    private void applyBackground() {
        setBackground(null);
        setElevation(0f);
        if (style == STYLE_MINIMAL) {
            invalidate();
            return;
        }
        int a1 = clampAlpha(bgAlpha);
        int a2 = clampAlpha((int) (bgAlpha * 0.70f));
        int top = (a1 << 24) | 0x17120F;
        int bottom = (a2 << 24) | 0x0B0908;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        g.setCornerRadius(dp(style == STYLE_CARD ? 23 : 27));
        g.setStroke(Math.max(1, (int) dp(0.8f)), 0x2BFFFFFF);
        setBackground(g);
        setElevation(dp(7));
        invalidate();
    }

    private void buildGlow() {
        if (glowAccent == accent && glowBmp != null) return;
        glowAccent = accent;
        int rgb = accent & 0x00FFFFFF;
        int size = 96;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = size / 2f;
        p.setShader(new RadialGradient(r, r, r,
                new int[]{rgb | 0xCC000000, rgb | 0x66000000, rgb | 0x1F000000, 0x00000000},
                new float[]{0f, 0.30f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(r, r, r, p);
        glowBmp = b;
    }

    private static int clampAlpha(int a) {
        return Math.max(96, Math.min(255, a));
    }

    // ==================== 尺寸 ====================

    private void metricsForStyle(float[] out) {
        // out: padL, padR, padV, barExtra, headerH
        if (style == STYLE_MINIMAL) {
            out[0] = dp(8); out[1] = dp(8); out[2] = dp(6); out[3] = 0; out[4] = 0;
        } else if (style == STYLE_CARD) {
            out[0] = dp(17); out[1] = dp(17); out[2] = dp(13); out[3] = dp(8); out[4] = dp(23);
        } else {
            out[0] = dp(16); out[1] = dp(16); out[2] = dp(12); out[3] = dp(8); out[4] = 0;
        }
    }

    private boolean hasNextRow() {
        return style != STYLE_MINIMAL && next != null && !next.isEmpty();
    }

    private boolean showBar() {
        return style != STYLE_MINIMAL;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float[] m = new float[5];
        metricsForStyle(m);
        Layout L = ensureLayout();
        int headerH = (int) m[4];
        float curH = L.blockH;
        float nextH = 0f;
        if (hasNextRow()) {
            float ns = textPx * 0.66f;
            nextH = ns * 1.35f + dp(6);
        }
        float barH = showBar() ? dp(15) : 0f;
        int padV = (int) m[2];
        float contentH = Math.max(textPx * 1.30f, curH);
        int h = (int) Math.ceil(padV * 2 + headerH + contentH + nextH + barH);
        int w = (int) Math.ceil(m[0] + m[1] + m[3] + maxTextW);
        setMeasuredDimension(resolveSize(w, widthMeasureSpec),
                resolveSize(h, heightMeasureSpec));
    }

    private void rebuildClip() {
        clipPath.reset();
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            float r = dp(style == STYLE_CARD ? 23 : 27);
            clipPath.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        rebuildClip();
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float[] m = new float[5];
        metricsForStyle(m);
        float padL = m[0], padV = m[2], barExtra = m[3], headerH = m[4];
        Layout L = ensureLayout();
        long now = SystemClock.uptimeMillis();
        long t = clock.now(now) + offsetMs;
        float fadeA = clampFloat(fade, 0f, 1f);

        float contentX = padL + barExtra;
        float contentTop = padV + headerH;
        float blockTop = contentTop;

        // 卡片内部淡主色氛围光（不越界）
        if (style != STYLE_MINIMAL && glowBmp != null) {
            c.save();
            c.clipPath(clipPath);
            float gr = Math.max(w * 0.55f, dp(110));
            float gx = contentX + dp(10), gy = blockTop + dp(8);
            c.drawBitmap(glowBmp, null, new RectF(gx - gr, gy - gr, gx + gr, gy + gr), dimPaint(34 * fadeA));
            c.restore();
        }

        // 左侧竖向主色光条（胶囊/卡片）
        if (style != STYLE_MINIMAL) {
            float bx = padL + dp(2);
            float by0 = contentTop + dp(2);
            float by1 = h - padV - (showBar() ? dp(12) : 0);
            if (by1 > by0 + dp(10)) {
                barPaint.setShader(null);
                barPaint.setColor((accent & 0x00FFFFFF) | 0xE6000000);
                barPaint.setAlpha((int) (230 * fadeA));
                barRect.set(bx, by0, bx + dp(2.6f), by1);
                c.drawRoundRect(barRect, dp(2), dp(2), barPaint);
                // 光条头部亮点
                if (glowBmp != null) {
                    float dr = dp(7);
                    c.drawBitmap(glowBmp, null,
                            new RectF(bx + dp(1.3f) - dr, by0 - dr, bx + dp(1.3f) + dr, by0 + dr),
                            dimPaint(110 * fadeA));
                }
            }
        }

        // 头部：小封面 + 歌名/歌手 + 来源（仅卡片样式）
        if (style == STYLE_CARD) {
            drawHeader(c, contentX, padV, w, fadeA);
        }

        // 换句轻托入场
        float la = clampFloat((now - lineAt) / 170f, 0f, 1f);
        float le = 1f - (float) Math.pow(1f - la, 3f);
        float lineAlpha = 0.62f + 0.38f * le;
        float lift = (1f - le) * dp(4.5f);

        if (L.count > 0) {
            float baseLeft = contentX;
            float top = blockTop + lift;
            drawLyrics(c, L, baseLeft, top, t, now, fadeA * lineAlpha, baseLeft + maxTextW);
            drawEllipsis(c, L, baseLeft, top, fadeA * lineAlpha);
        }

        // 下一句预览
        float afterCur = blockTop + Math.max(textPx * 1.30f, L.blockH) + lift * 0f;
        if (hasNextRow()) {
            float ns = textPx * 0.66f;
            smallPaint.setTextSize(ns);
            smallPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            smallPaint.setShadowLayer(0, 0, 0, 0);
            smallPaint.setColor(0xFFD9CBC2);
            smallPaint.setAlpha((int) (165 * fadeA));
            String nt = ellipsize(smallPaint, next, maxTextW);
            c.drawText(nt, contentX, afterCur + dp(6) + ns * 0.92f, smallPaint);
        }

        // 底部进度光束（整句演唱进度，带流动头部亮点）
        if (showBar()) {
            float barY = h - padV - dp(4.2f);
            float trackW = maxTextW;
            long vs = 0, ve = 0;
            if (absStart.length > 0 && absEnd.length > 0) {
                vs = absStart[0];
                ve = absEnd[Math.min(absEnd.length - 1, absStart.length - 1)];
            }
            if (ve <= vs) {
                vs = lineStart;
                ve = Math.max(lineEnd, vs + 500);
            }
            float prog = clampFloat((t - vs) / (float) Math.max(1L, ve - vs), 0f, 1f);
            float bh = dp(2.6f);
            barRect.set(contentX, barY, contentX + trackW, barY + bh);
            barPaint.setShader(null);
            barPaint.setColor(0x24FFFFFF);
            c.drawRoundRect(barRect, bh, bh, barPaint);
            if (prog > 0.002f) {
                float endX = contentX + trackW * prog;
                barPaint.setShader(new LinearGradient(contentX, 0, contentX + trackW, 0,
                        (accent & 0x00FFFFFF) | 0x99000000,
                        mixColor(accent, 0xFFFFFFFF, 0.45f) | 0xFF000000,
                        Shader.TileMode.CLAMP));
                barRect.set(contentX, barY, endX, barY + bh);
                c.drawRoundRect(barRect, bh, bh, barPaint);
                barPaint.setShader(null);
                if (glowBmp != null) {
                    float dr = dp(8);
                    c.drawBitmap(glowBmp, null,
                            new RectF(endX - dr, barY + bh / 2f - dr, endX + dr, barY + bh / 2f + dr),
                            dimPaint(130 * fadeA));
                }
                barPaint.setColor(0xFFFFF4EA);
                barPaint.setAlpha((int) (235 * fadeA));
                c.drawCircle(endX, barY + bh / 2f, dp(1.9f), barPaint);
            }
        }

        // 继续逐帧驱动：播放中 / 换句入场 / 字光余韵未散
        boolean anim = playing || (now - lineAt) < 300 || hasActiveAfterglow(t, L);
        if (anim) postInvalidateOnAnimation();
    }

    private Paint dimPaint(float alpha) {
        glowPaint.setAlpha((int) clampFloat(alpha, 0f, 255f));
        return glowPaint;
    }

    private boolean hasActiveAfterglow(long t, Layout L) {
        if (absStart.length == 0 || L.count == 0) return false;
        int last = Math.min(L.count - 1, absStart.length - 1);
        long endLast = absEnd[last];
        if (t < absStart[0]) return false;
        return t < endLast + 470;
    }

    private void drawHeader(Canvas c, float x, float top, int w, float fadeA) {
        float cy = top + dp(9);
        if (glowBmp != null) {
            float dr = dp(8);
            c.drawBitmap(glowBmp, null, new RectF(x + dp(8) - dr, cy - dr, x + dp(8) + dr, cy + dr),
                    dimPaint(120 * fadeA));
        }
        float textX = x;
        if (coverBmp != null && !coverBmp.isRecycled()) {
            float sz = dp(18);
            tmpRect.set(x, cy - sz / 2f, x + sz, cy + sz / 2f);
            drawRoundBitmap(c, coverBmp, tmpRect, dp(5));
            // 细描边
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(0.8f));
            strokePaint.setColor(0x40FFFFFF);
            c.drawRoundRect(tmpRect, dp(5), dp(5), strokePaint);
            textX = x + sz + dp(7);
        } else {
            // 小唱片点
            barPaint.setShader(null);
            barPaint.setColor((accent & 0x00FFFFFF) | 0xE6000000);
            c.drawCircle(x + dp(6), cy, dp(3.2f), barPaint);
            barPaint.setColor(0xFFFFFFFF);
            c.drawCircle(x + dp(6), cy, dp(1.0f), barPaint);
            textX = x + dp(15);
        }
        // 右侧来源
        String tg = tag == null ? "" : tag.trim();
        float tagW = 0f;
        if (!tg.isEmpty()) {
            smallPaint.setTextSize(dp(9.2f));
            smallPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            smallPaint.setShadowLayer(0, 0, 0, 0);
            tagW = smallPaint.measureText(tg);
            smallPaint.setColor(0xFFE9DDD4);
            smallPaint.setAlpha((int) (110 * fadeA));
            c.drawText(tg, w - (x - dp(2)) - tagW, cy + dp(3.2f), smallPaint);
            tagW += dp(9);
        }
        String title = songTitle == null ? "" : songTitle.trim();
        if (title.isEmpty()) title = "小灵歌词";
        String artist = songArtist == null ? "" : songArtist.trim();
        String head = artist.isEmpty() || "本地".equals(artist) ? title : (title + " · " + artist);
        smallPaint.setTextSize(dp(10.4f));
        smallPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        smallPaint.setColor(0xFFF7EEE7);
        smallPaint.setAlpha((int) (210 * fadeA));
        float maxHeadW = Math.max(dp(30), (w - (x - dp(2))) - textX - tagW);
        c.drawText(ellipsize(smallPaint, head, maxHeadW), textX, cy + dp(3.6f), smallPaint);
        smallPaint.setAlpha(255);
    }

    private void drawRoundBitmap(Canvas c, Bitmap bmp, RectF dst, float radius) {
        try {
            BitmapShader sh = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float sc = Math.max(dst.width() / bmp.getWidth(), dst.height() / bmp.getHeight());
            covMat.reset();
            covMat.setScale(sc, sc);
            covMat.postTranslate(dst.left + (dst.width() - bmp.getWidth() * sc) / 2f,
                    dst.top + (dst.height() - bmp.getHeight() * sc) / 2f);
            sh.setLocalMatrix(covMat);
            coverPaint.setShader(sh);
            c.drawRoundRect(dst, radius, radius, coverPaint);
            coverPaint.setShader(null);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 逐字绘制核心：滑行灯珠 + 未唱底色 + 到字轻跳 + 从左到右扫光。
     */
    private void drawLyrics(Canvas c, Layout L, float left, float top, long t, long now,
                            float alpha, float clipRight) {
        int n = Math.min(L.count, absStart.length);
        if (n <= 0) return;
        float size = textPx;
        int accentBright = mixColor(accent, 0xFFFFFFFF, 0.52f);
        int accentSoft = mixColor(accent, 0xFFF8F0EA, 0.42f);

        // 找当前字与下一个字（跳过截断范围外的）
        int first = 0, last = n - 1;
        int active = -1, next = -1;
        for (int i = 0; i < n; i++) {
            if (t >= absStart[i]) active = i;
        }
        if (active >= 0) {
            for (int i = active + 1; i < n; i++) {
                next = i;
                break;
            }
        }
        // 灯珠（在文字下层）：在字心之间按下一个字起唱时间平滑滑行
        if (active >= 0 && glowBmp != null) {
            float ox = left + L.x[active];
            float oy = top + L.baseline[active] - size * 0.34f;
            if (next >= 0) {
                long span = Math.max(1L, absStart[next] - absStart[active]);
                float g = clampFloat((t - absStart[active]) / (float) span, 0f, 1f);
                g = g * g * (3f - 2f * g);
                float nx = left + L.x[next];
                float ny = top + L.baseline[next] - size * 0.34f;
                ox += (nx - ox) * g;
                oy += (ny - oy) * g;
            }
            float env = 1f;
            float since = t - absStart[first];
            if (since < 110f) env = clampFloat(since / 110f, 0f, 1f);
            float afterLast = t - absEnd[last];
            if (afterLast > 0f) env *= clampFloat(1f - afterLast / 300f, 0f, 1f);
            if (env > 0.01f) {
                float gr = size * 1.16f;
                c.drawBitmap(glowBmp, null, new RectF(ox - gr, oy - gr, ox + gr, oy + gr),
                        dimPaint(54 * env * alpha));
            }
        }

        // 未唱底色
        textPaint.setShader(null);
        textPaint.setShadowLayer(0, 0, 0, 0);
        textPaint.setTextSize(size);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        if (style == STYLE_MINIMAL) {
            textPaint.setShadowLayer(dp(4.5f), 0, dp(1.2f), 0xE6000000);
        }
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setAlpha((int) (255 * 0.52f * alpha));
        for (int i = 0; i < n; i++) {
            if (Character.isWhitespace(L.glyph[i].charAt(0))) continue;
            c.drawText(L.glyph[i], left + L.x[i], top + L.baseline[i], textPaint);
        }
        if (style == STYLE_MINIMAL) textPaint.setShadowLayer(0, 0, 0, 0);

        // 已唱 / 正在唱：逐字扫光 + 到字轻跳 + 柔光
        for (int i = 0; i < n; i++) {
            char ch = L.glyph[i].charAt(0);
            if (Character.isWhitespace(ch)) continue;
            long cs = absStart[i], ce = absEnd[i];
            if (t < cs) continue;
            float dur = Math.max(1f, (float) (ce - cs));
            float q = ce <= cs ? 1f : clampFloat((t - cs) / dur, 0f, 1f);
            float age = (float) (t - cs);
            float pulse = (float) Math.exp(-age / 78f);
            float after = (float) (t - ce);
            float glow;
            if (after <= 0f) glow = 0.72f + 0.28f * pulse;
            else if (after < 420f) glow = 0.72f * (1f - after / 420f);
            else glow = 0f;

            float x = left + L.x[i];
            float baseline = top + L.baseline[i];
            float pivotY = baseline - size * 0.34f;
            float cw = L.w[i];

            if (glow > 0.015f && glowBmp != null) {
                float gr = size * (0.62f + 0.10f * pulse);
                c.drawBitmap(glowBmp, null,
                        new RectF(x - gr, pivotY - gr, x + gr, pivotY + gr),
                        dimPaint(105 * glow * alpha));
            }

            float sc = 1f + 0.12f * pulse;
            float rise = dp(1.6f) * pulse;
            int save = c.save();
            c.translate(x, pivotY);
            c.scale(sc, sc);
            c.translate(-x, -pivotY - rise);

            textPaint.setShader(null);
            textPaint.setColor(accentBright);
            textPaint.setAlpha((int) (255 * alpha));
            textPaint.setTextSize(size);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            if (q > 0.001f) {
                int s2 = c.save();
                c.clipRect(x - cw * 0.5f - 1f, baseline - size * 1.10f,
                        x - cw * 0.5f + cw * q + 1f, baseline + size * 0.36f);
                c.drawText(L.glyph[i], x, baseline, textPaint);
                c.restoreToCount(s2);
            }
            if (q < 0.999f) {
                textPaint.setColor(accentSoft);
                textPaint.setAlpha((int) (255 * 0.82f * alpha));
                int s2 = c.save();
                c.clipRect(x - cw * 0.5f + cw * q, baseline - size * 1.10f,
                        x + cw * 0.5f + 1f, baseline + size * 0.36f);
                c.drawText(L.glyph[i], x, baseline, textPaint);
                c.restoreToCount(s2);
            }
            c.restoreToCount(save);
        }
        textPaint.setAlpha(255);
        textPaint.setShader(null);
        textPaint.setShadowLayer(0, 0, 0, 0);
    }

    private void drawEllipsis(Canvas c, Layout L, float left, float top, float alpha) {
        if (L == null || !L.truncated || L.count <= 0) return;
        smallPaint.setTextSize(textPx);
        smallPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        smallPaint.setColor(0xFFFFFFFF);
        smallPaint.setAlpha((int) (255 * 0.55f * alpha));
        smallPaint.setTextAlign(Paint.Align.LEFT);
        int last = L.count - 1;
        float x = left + L.x[last] + L.w[last] * 0.5f + dp(1);
        c.drawText("…", x, top + L.baseline[last], smallPaint);
        smallPaint.setTextAlign(Paint.Align.LEFT);
    }

    private String ellipsize(Paint p, String text, float maxW) {
        if (text == null) return "";
        if (p.measureText(text) <= maxW) return text;
        String s = text;
        while (s.length() > 1 && p.measureText(s + "…") > maxW) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "…";
    }

    private static int mixColor(int a, int b, float t) {
        t = clampFloat(t, 0f, 1f);
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return Color.rgb((int) (ar + (br - ar) * t), (int) (ag + (bg - ag) * t),
                (int) (ab + (bb - ab) * t));
    }

    private static float clampFloat(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}