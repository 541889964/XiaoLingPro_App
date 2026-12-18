package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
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
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.View;

/**
 * 桌面悬浮歌词卡片（12.26.19 全新重做）。
 * - 液态玻璃胶囊：黑玻璃渐变 + 封面主色呼吸光晕 + 顶部折射高光 + 封面唱片头；
 * - 逐字卡拉 OK：每个字按真实逐字时间连续扫光，当前字弹性轻跳，光珠从当前字滑到下一个字；
 * - 换句不再硬切：上一句上滑淡出、新句从下方托起淡入，长句自动缩字/换行/省略；
 * - 仍支持胶囊双行 / 极简单行 / 卡片带来源三种样式。
 */
public class LyricCard extends View {

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;

    private int style = STYLE_CAPSULE;
    private int accent = 0xFFFFC49B;
    private int bgAlpha = 160;
    private float fade = 1f;
    private float textPx = 48f;
    private int maxTextW = 800;
    private float density = 3f;

    private String current = "";
    private String next = "";
    private String tag = "";
    private String songTitle = "";
    private String songArtist = "";
    private Bitmap coverBmp;
    private Matrix coverMat;

    private final LyricClock clock = new LyricClock();
    private boolean playing = false;
    private int offsetMs = 0;
    private long lineStart = 0;
    private long lineEnd = 0;
    private long[] wStart, wEnd;
    private long wordsBase = Long.MIN_VALUE;
    private long[] absStart = new long[0];
    private long[] absEnd = new long[0];

    private static final class Layout {
        String text = "";
        int count = 0;
        boolean truncated = false;
        float[] x, w, baseline;
        float rowH, blockH, textW;
        int rows = 1;
    }

    private Layout layout;
    private String cacheText = null;
    private float cachePx = -1f;
    private int cacheMaxW = -1;
    private int cacheStyle = -1;

    // 换句动画：保留上一句排版一起滑出
    private String prevText = "";
    private Layout prevLayout;
    private float prevSize = 0f;
    private long lineAt = 0L;

    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF card = new RectF();
    private final RectF tmp = new RectF();
    private final Path path = new Path();

    public LyricCard(Context c) {
        super(c);
        density = getResources().getDisplayMetrics().density;
        textPx = sp(17f);
        maxTextW = (int) (getResources().getDisplayMetrics().widthPixels * 0.74f);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        small.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        stroke.setStyle(Paint.Style.STROKE);
        coverMat = new Matrix();
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    private float uiScale() {
        float sw = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        return Math.max(1f, Math.min(1.4f, sw / 400f));
    }

    private float dp(float v) {
        return v * density;
    }

    // ==================== 对外接口 ====================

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
        invalidate();
    }

    public int getBgAlpha() { return bgAlpha; }

    public void setAccent(int color) {
        int opaque = 0xFF000000 | (color & 0x00FFFFFF);
        if (opaque == accent) return;
        accent = opaque;
        invalidate();
    }

    public int getAccent() { return accent; }

    public void setStyle(int s) {
        int ns = Math.max(0, Math.min(STYLE_CARD, s));
        if (ns == style) return;
        style = ns;
        invalidateLayout();
        requestLayout();
        animate().cancel();
        setScaleX(0.95f);
        setScaleY(0.95f);
        setAlpha(0.5f);
        animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(210)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        invalidate();
    }

    public int getStyle() { return style; }

    public void setTextSizeSp(float sp) {
        float px = Math.max(12f, Math.min(26f, sp * uiScale()))
                * getResources().getDisplayMetrics().scaledDensity;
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

    public float getFade() { return fade; }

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
        // 换句：把旧句留作滑出动画
        if (!current.isEmpty() && layout != null && !c.equals(current)) {
            prevText = current;
            prevLayout = layout;
            prevSize = textPx;
            lineAt = SystemClock.uptimeMillis();
        }
        current = c;
        next = n;
        wStart = null;
        wEnd = null;
        wordsBase = Long.MIN_VALUE;
        lineStart = 0;
        lineEnd = 0;
        absStart = new long[0];
        absEnd = new long[0];
        invalidateLayout();
        requestLayout();
        invalidate();
    }

    public void setWords(long base, String words) {
        long[] st = null, en = null;
        if (words != null && !words.isEmpty() && current != null) {
            long[][] w = LyricTiming.decodeWords(words, current.length());
            if (w != null) { st = w[0]; en = w[1]; }
        }
        wStart = st;
        wEnd = en;
        wordsBase = st == null ? Long.MIN_VALUE : base;
        rebuildTimes();
        invalidate();
    }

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

    public void setPosition(long pos, boolean isPlaying, long atUptime, float speed) {
        long now = SystemClock.uptimeMillis();
        if (atUptime <= 0 || atUptime > now) atUptime = now;
        clock.setSpeed(speed <= 0f ? 1f : speed);
        clock.report(pos, isPlaying, atUptime, now);
        playing = isPlaying;
        if (isPlaying) postInvalidateOnAnimation();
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
            L.x = new float[0]; L.w = new float[0]; L.baseline = new float[0];
            L.rowH = basePx * 1.32f; L.blockH = L.rowH; L.rows = 1;
            return L;
        }
        TextPaint mp = new TextPaint(tp);
        float size = basePx;
        float[] cw = null;
        int[] rowOf = null;
        int used = n;
        boolean truncated = false;
        int rows = 1;
        for (int attempt = 0; attempt < 7; attempt++) {
            mp.setTextSize(size);
            float[] widths = new float[n];
            for (int i = 0; i < n; i++) widths[i] = mp.measureText(L.text, i, i + 1);
            int[] ro = new int[n];
            int row = 0;
            float acc = 0f;
            int fit = n;
            boolean cut = false;
            for (int i = 0; i < n; i++) {
                float c = widths[i];
                if (row > 0 && acc + c > availW) { row++; acc = 0f; }
                if (row >= rowsMax) { fit = i; cut = true; break; }
                ro[i] = row;
                acc += c;
            }
            if (!cut) {
                cw = widths; rowOf = ro; rows = row + 1; used = n; truncated = false; break;
            }
            if (attempt < 6) { size *= 0.92f; continue; }
            cw = widths; rowOf = ro; rows = Math.max(1, row); used = fit; truncated = true;
        }
        L.count = used;
        L.truncated = truncated;
        L.rows = rows;
        L.rowH = size * 1.32f;
        L.blockH = L.rowH * rows;
        L.x = new float[used];
        L.w = new float[used];
        L.baseline = new float[used];
        float[] rowW = new float[rows];
        for (int i = 0; i < used; i++) rowW[rowOf[i]] += cw[i];
        float maxW = 0f;
        for (float v : rowW) if (v > maxW) maxW = v;
        if (truncated) maxW = Math.min(availW, maxW + mp.measureText("…"));
        float[] cursor = new float[rows];
        for (int i = 0; i < used; i++) {
            int r = rowOf[i];
            L.w[i] = cw[i];
            L.x[i] = cursor[r] + cw[i] * 0.5f;
            L.baseline[i] = r * L.rowH + size * 0.34f;
            cursor[r] += cw[i];
        }
        L.textW = maxW;
        return L;
    }

    private void rebuildTimes() {
        int n = current == null ? 0 : current.length();
        if (n == 0) { absStart = new long[0]; absEnd = new long[0]; return; }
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
            long end = Math.max(lineEnd, start + 600);
            float total = 0f;
            float[] w = new float[n];
            for (int i = 0; i < n; i++) {
                char ch = current.charAt(i);
                if (Character.isWhitespace(ch)) w[i] = 0.35f;
                else if (ch >= 0x2E80) w[i] = 1f;
                else if (Character.isLetterOrDigit(ch)) w[i] = 0.55f;
                else w[i] = 0.22f;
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

    // ==================== 尺寸 ====================

    private float padL() {
        if (style == STYLE_MINIMAL) return dp(8);
        if (style == STYLE_CARD) return dp(18);
        return dp(17);
    }

    private float padV() {
        if (style == STYLE_MINIMAL) return dp(7);
        if (style == STYLE_CARD) return dp(14);
        return dp(13);
    }

    private float headerH() { return style == STYLE_CARD ? dp(29) : 0f; }
    private float barH() { return style == STYLE_MINIMAL ? 0f : dp(15); }

    private boolean hasNextRow() { return style != STYLE_MINIMAL && next != null && !next.isEmpty(); }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        Layout L = ensureLayout();
        float contentH = Math.max(textPx * 1.32f, L.blockH);
        float nextH = hasNextRow() ? textPx * 0.66f * 1.32f + dp(6) : 0f;
        int w = (int) Math.ceil(padL() * 2 + maxTextW + (style == STYLE_CARD ? dp(2) : 0));
        int h = (int) Math.ceil(padV() * 2 + headerH() + contentH + nextH + barH());
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.uptimeMillis();
        long t = clock.now(now) + offsetMs;
        float fadeA = clamp(fade, 0f, 1f);
        Layout L = ensureLayout();

        drawBackdrop(c, w, h, fadeA);
        float left = padL();
        float top = padV();

        if (style == STYLE_CARD) {
            drawHeader(c, left, top, w, fadeA, now);
            top += headerH();
        }

        float contentH = Math.max(textPx * 1.32f, L.blockH);
        // 换句过渡
        float dur = 300f;
        float k = clamp((now - lineAt) / dur, 0f, 1f);
        float ease = 1f - (float) Math.pow(1f - k, 3f);
        if (k < 1f && prevLayout != null) {
            float out = 1f - ease;
            c.save();
            c.translate(0, -dp(11f) * ease);
            drawLayout(c, prevLayout, left, top, t, now, fadeA * out, prevSize, false);
            c.restore();
        }
        float enter = prevLayout != null && k < 1f ? (1f - ease) : 0f;
        float lift = dp(13f) * enter;
        int save = c.save();
        c.translate(0, lift);
        drawLayout(c, L, left, top, t, now, fadeA * (prevLayout != null && k < 1f ? (0.25f + 0.75f * ease) : 1f),
                textPx, true);
        c.restoreToCount(save);

        // 下一句预览
        if (hasNextRow()) {
            float after = top + contentH;
            float ns = textPx * 0.66f;
            small.setTextSize(ns);
            small.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            small.setColor(0xFFFFFFFF);
            small.setAlpha((int) (150 * fadeA));
            String nt = ellipsize(small, next, maxTextW);
            c.drawText(nt, left, after + dp(6) + ns * 0.92f, small);
        }

        // 底部光束
        if (style != STYLE_MINIMAL) {
            float by = h - padV() - dp(4.2f);
            long vs = absStart.length > 0 ? absStart[0] : lineStart;
            long ve = absEnd.length > 0 ? absEnd[Math.min(absEnd.length - 1, absStart.length - 1)] : lineEnd;
            if (ve <= vs) { vs = lineStart; ve = Math.max(lineEnd, vs + 500); }
            float prog = clamp((t - vs) / (float) Math.max(1L, ve - vs), 0f, 1f);
            float bh = dp(2.6f);
            tmp.set(left, by, left + maxTextW, by + bh);
            p.setShader(null);
            p.setColor(0x24FFFFFF);
            c.drawRoundRect(tmp, bh, bh, p);
            if (prog > 0.002f) {
                float ex = left + maxTextW * prog;
                p.setShader(new LinearGradient(left, 0, left + maxTextW, 0,
                        withA(accent, 150), withA(mix(accent, 0xFFFFFF, 0.5f), 255), Shader.TileMode.CLAMP));
                tmp.set(left, by, ex, by + bh);
                c.drawRoundRect(tmp, bh, bh, p);
                p.setShader(null);
                p.setColor(0xFFFFF5EC);
                p.setAlpha((int) (240 * fadeA));
                c.drawCircle(ex, by + bh * 0.5f, dp(2f), p);
                p.setAlpha(255);
            }
        }

        boolean anim = playing || (now - lineAt) < dur + 60 || hasAfterglow(t);
        if (anim) postInvalidateOnAnimation();
    }

    private void drawBackdrop(Canvas c, int w, int h, float fadeA) {
        card.set(0, 0, w, h);
        float r = dp(style == STYLE_CARD ? 24 : 28);
        if (style == STYLE_MINIMAL) {
            return;
        }
        // 外发光
        p.setShader(new RadialGradient(w * 0.2f, h * 0.15f, Math.max(w * 0.7f, h * 1.3f),
                new int[]{withA(accent, (int) (55 * fadeA)), withA(accent, 14), 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(card, r, r, p);
        p.setShader(null);

        // 黑玻璃主体
        int a = Math.max(96, Math.min(255, bgAlpha));
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{withA(0x1B151A, a), withA(0x09080A, (int) (a * 0.92f)), withA(0x120D10, a)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(card, r, r, p);
        p.setShader(null);

        // 顶部玻璃折射高光
        c.save();
        path.reset();
        path.addRoundRect(card, r, r, Path.Direction.CW);
        c.clipPath(path);
        p.setShader(new LinearGradient(0, 0, 0, h * 0.55f,
                new int[]{0x24FFFFFF, 0x08FFFFFF, 0x00000000},
                new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);
        // 左上角主色柔光
        p.setShader(new RadialGradient(dp(30), dp(10), Math.max(w * 0.55f, dp(120)),
                new int[]{withA(accent, (int) (48 * fadeA)), 0x00000000},
                null, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);
        c.restore();

        // 玻璃描边
        stroke.setStrokeWidth(Math.max(1f, dp(0.9f)));
        stroke.setShader(new LinearGradient(0, 0, w, h,
                new int[]{withA(accent, (int) (185 * fadeA)), 0x2EFFFFFF, withA(accent, (int) (70 * fadeA))},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(card, r, r, stroke);
        stroke.setShader(null);
    }

    private void drawHeader(Canvas c, float left, float top, int w, float fadeA, long now) {
        float r = dp(13);
        float cx = left + r, cy = top + r;
        c.save();
        path.reset();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        c.clipPath(path);
        if (coverBmp != null) {
            float scale = (r * 2f) / Math.min(coverBmp.getWidth(), coverBmp.getHeight());
            coverMat.reset();
            coverMat.setScale(scale, scale);
            coverMat.postTranslate(cx - coverBmp.getWidth() * scale * 0.5f,
                    cy - coverBmp.getHeight() * scale * 0.5f);
            if (playing) {
                float deg = (now % 16000L) * 360f / 16000f;
                coverMat.postRotate(deg, cx, cy);
            }
            c.drawBitmap(coverBmp, coverMat, coverPaint);
        } else {
            p.setShader(new RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.4f,
                    new int[]{mix(accent, 0xFFFFFF, 0.35f), accent, mix(accent, 0x000000, 0.5f)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
        }
        c.restore();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1f));
        p.setColor(withA(0xFFFFFF, 70));
        c.drawCircle(cx, cy, r, p);
        p.setStyle(Paint.Style.FILL);

        float tx = cx + r + dp(9);
        float right = left + maxTextW;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setTextSize(dp(11.5f));
        tp.setColor(withA(0xFFFFFF, (int) (235 * fadeA)));
        String title = songTitle.isEmpty() ? "小灵 Pro" : songTitle;
        c.drawText(ellipsize(tp, title, right - tx), tx, cy - dp(1f), tp);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tp.setTextSize(dp(9f));
        tp.setColor(withA(0xFFFFFF, (int) (140 * fadeA)));
        String sub = songArtist.isEmpty() ? tag : songArtist;
        c.drawText(ellipsize(tp, sub, right - tx), tx, cy + dp(11f), tp);

        // 右侧跳动声波点
        float wx = right - dp(22);
        for (int i = 0; i < 3; i++) {
            float ph = (now % 1200) / 1200f * (float) Math.PI * 2f + i * 1.4f;
            float hh = playing ? dp(4f + 6f * Math.abs((float) Math.sin(ph))) : dp(3f);
            p.setColor(withA(mix(accent, 0xFFFFFF, 0.3f), (int) (210 * fadeA)));
            c.drawRoundRect(new RectF(wx + i * dp(5f), cy - hh * 0.5f,
                    wx + i * dp(5f) + dp(2.6f), cy + hh * 0.5f), dp(1.5f), dp(1.5f), p);
        }
    }

    /** 绘制一句歌词；active=true 时叠加逐字扫光、当前字弹跳、滑行光珠。 */
    private void drawLayout(Canvas c, Layout L, float left, float top, long t, long now,
                            float alpha, float size, boolean activeLine) {
        if (L == null || L.count <= 0) return;
        int n = Math.min(L.count, L.x.length);
        int tn = Math.min(n, absStart.length);

        // 灯珠：沿当前字→下一字中心滑行
        if (activeLine && tn > 0) {
            int act = -1;
            for (int i = 0; i < tn; i++) if (t >= absStart[i]) act = i;
            if (act >= 0) {
                float px = left + L.x[act];
                float py = top + L.baseline[act] - size * 0.33f;
                if (act + 1 < tn) {
                    long span = Math.max(1L, absStart[act + 1] - absStart[act]);
                    float g = clamp((t - absStart[act]) / (float) span, 0f, 1f);
                    g = g * g * (3f - 2f * g);
                    px += (left + L.x[act + 1] - px) * g;
                    py += (top + L.baseline[act + 1] - size * 0.33f - py) * g;
                }
                float gr = size * 1.25f;
                p.setShader(new RadialGradient(px, py, gr,
                        new int[]{withA(accent, (int) (75 * alpha)), 0x00000000},
                        null, Shader.TileMode.CLAMP));
                c.drawCircle(px, py, gr, p);
                p.setShader(null);
                p.setColor(withA(mix(accent, 0xFFFFFF, 0.75f), (int) (210 * alpha)));
                c.drawCircle(px, py, Math.max(dp(1.7f), size * 0.055f), p);
            }
        }

        // 整句底字
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(size);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setShader(null);
        tp.setColor(0xFFFFFFFF);
        if (style == STYLE_MINIMAL) tp.setShadowLayer(dp(4f), 0, dp(1.2f), 0xE6000000);
        tp.setAlpha((int) (255 * 0.58f * alpha));
        for (int i = 0; i < n; i++) {
            c.drawText(L.text.substring(i, i + 1), left + L.x[i], top + L.baseline[i], tp);
        }
        if (style == STYLE_MINIMAL) tp.setShadowLayer(0, 0, 0, 0);

        if (!activeLine || tn <= 0) {
            tp.setAlpha(255);
            return;
        }

        // 计算连续已唱宽度（支持跨多字平滑扫光）
        float litW = 0f;
        int act = -1;
        for (int i = 0; i < tn; i++) {
            long cs = absStart[i], ce = Math.max(cs + 30, absEnd[i]);
            if (t < cs) break;
            float q = clamp((t - cs) / (float) Math.max(1L, ce - cs), 0f, 1f);
            litW += L.w[i] * q;
            act = i;
            if (q < 1f) break;
        }
        long lineLeft = t < absStart[0] ? 0 : 1;

        if (litW > 0.3f) {
            int save = c.save();
            c.clipRect(left - dp(2), top - size * 0.4f, left + litW + dp(1), top + L.blockH + size * 0.4f);
            tp.setShader(new LinearGradient(left, 0, left + Math.max(1f, litW), 0,
                    mix(accent, 0xFFFFFF, 0.22f), mix(accent, 0xFFFFFF, 0.72f), Shader.TileMode.CLAMP));
            tp.setColor(withA(mix(accent, 0xFFFFFF, 0.62f), (int) (255 * alpha)));
            tp.setAlpha((int) (255 * alpha));
            for (int i = 0; i < n; i++) {
                c.drawText(L.text.substring(i, i + 1), left + L.x[i], top + L.baseline[i], tp);
            }
            c.restoreToCount(save);
            tp.setShader(null);
        }

        // 当前字：弹性放大 + 上浮 + 亮色 + 光晕
        if (act >= 0 && act < n) {
            long cs = absStart[act], ce = Math.max(cs + 30, absEnd[act]);
            float q = clamp((t - cs) / (float) Math.max(1L, ce - cs), 0f, 1f);
            float pop = (float) Math.sin(Math.PI * q);
            float lift = dp(2.8f) * pop;
            float sc = 1f + 0.11f * pop;
            float cx = left + L.x[act];
            float cy = top + L.baseline[act] - size * 0.33f;
            float gr = size * (0.78f + 0.22f * pop);
            p.setShader(new RadialGradient(cx, cy, gr,
                    new int[]{withA(accent, (int) (105 * alpha * (0.35f + 0.65f * pop))), 0x00000000},
                    null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, gr, p);
            p.setShader(null);

            int save = c.save();
            c.translate(cx, cy - lift);
            c.scale(sc, sc);
            c.translate(-cx, -cy);
            tp.setShader(null);
            tp.setColor(withA(mix(accent, 0xFFFFFF, 0.68f), (int) (255 * alpha)));
            tp.setTextSize(size);
            tp.setTextAlign(Paint.Align.CENTER);
            c.drawText(L.text.substring(act, act + 1), cx, top + L.baseline[act], tp);
            c.restoreToCount(save);
        }

        // 省略号
        if (L.truncated) {
            int last = n - 1;
            small.setTextSize(size);
            small.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            small.setColor(0xFFFFFFFF);
            small.setAlpha((int) (150 * alpha));
            small.setTextAlign(Paint.Align.LEFT);
            c.drawText("…", left + L.x[last] + L.w[last] * 0.5f + dp(1),
                    top + L.baseline[last], small);
        }
        tp.setAlpha(255);
        tp.setShader(null);
        tp.setTextAlign(Paint.Align.LEFT);
    }

    private boolean hasAfterglow(long t) {
        if (absEnd.length == 0) return false;
        long last = absEnd[absEnd.length - 1];
        return t >= last && t - last < 420;
    }

    private String ellipsize(Paint paint, String s, float maxW) {
        if (s == null) return "";
        if (maxW <= 0) return "";
        if (paint.measureText(s) <= maxW) return s;
        String ell = "…";
        int lo = 0, hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (paint.measureText(s.substring(0, mid)) + paint.measureText(ell) <= maxW) lo = mid;
            else hi = mid - 1;
        }
        return s.substring(0, Math.max(0, lo)) + ell;
    }

    private static int withA(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }

    private static int mix(int a, int b, float t) {
        t = clamp(t, 0f, 1f);
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
