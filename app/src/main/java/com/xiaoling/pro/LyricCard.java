package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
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
 * 桌面悬浮歌词卡片（12.26.23 全新重做）。
 * 深海冰蓝液态玻璃 + 封面唱片 + 逐字扫光；修复多行歌词提前染色、长句缩字后当前字大小不一致、
 * 只换下一句时重置计时、无歌词计时仍画满进度条等问题。
 */
public class LyricCard extends View {

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;
    public static final int DEFAULT_ACCENT = 0xFF8AD8FF;

    private int style = STYLE_CAPSULE;
    private int accent = DEFAULT_ACCENT;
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
    private final Matrix coverMat = new Matrix();

    private final LyricClock clock = new LyricClock();
    private boolean playing = false;
    private int offsetMs = 0;
    private long lineStart = 0;
    private long lineEnd = 0;
    private long[] wStart, wEnd;
    private long wordsBase = Long.MIN_VALUE;
    private long[] absStart = new long[0];
    private long[] absEnd = new long[0];
    private boolean timed = false;
    private float spinAngle = 0f;
    private long lastFrameAt = 0L;

    private static final class Layout {
        String text = "";
        int count = 0;
        boolean truncated = false;
        float[] x, w, baseline;
        int[] row;
        float rowH, blockH, textW, fontSize;
        int rows = 1;
    }

    private Layout layout;
    private String cacheText = null;
    private float cachePx = -1f;
    private int cacheMaxW = -1;
    private int cacheStyle = -1;

    private Layout prevLayout;
    private long lineAt = 0L;

    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint notePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
    private final RectF tmp = new RectF();
    private final Path path = new Path();

    public LyricCard(Context c) {
        super(c);
        density = getResources().getDisplayMetrics().density;
        textPx = sp(17f);
        maxTextW = (int) (getResources().getDisplayMetrics().widthPixels * 0.76f);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        small.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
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
                - (int) (dp(26) + dp(16)));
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
        setScaleX(0.97f);
        setScaleY(0.97f);
        setAlpha(0.6f);
        animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(190)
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
        boolean textChanged = !c.equals(current);
        if (!textChanged && n.equals(next)) return;
        if (textChanged) {
            if (!current.isEmpty() && layout != null) {
                prevLayout = layout;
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
            timed = false;
            invalidateLayout();
            requestLayout();
        } else {
            // 只换下一句预览，不重置当前句的逐字计时
            next = n;
            requestLayout();
        }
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
        rebuildTimes();
        invalidate();
    }

    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 600);
        long now = SystemClock.uptimeMillis();
        clock.setSpeed(1f);
        clock.report(pos, isPlaying, now, now);
        playing = isPlaying;
        rebuildTimes();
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
            L.fontSize = basePx;
            L.x = new float[0]; L.w = new float[0]; L.baseline = new float[0]; L.row = new int[0];
            L.rowH = basePx * 1.30f; L.blockH = L.rowH; L.rows = 1;
            return L;
        }
        TextPaint mp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        mp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        float size = basePx;
        float[] cw = null;
        int[] rowOf = null;
        int used = n;
        boolean truncated = false;
        int rows = 1;
        for (int attempt = 0; attempt < 8; attempt++) {
            mp.setTextSize(size);
            float[] widths = new float[n];
            for (int i = 0; i < n; i++) {
                char ch = L.text.charAt(i);
                widths[i] = ch == '\n' ? 0f : mp.measureText(L.text, i, i + 1);
            }
            int[] ro = new int[n];
            int row = 0;
            float acc = 0f;
            int fit = n;
            boolean cut = false;
            for (int i = 0; i < n; i++) {
                char ch = L.text.charAt(i);
                if (ch == '\n') {
                    if (row + 1 >= rowsMax) { fit = i; cut = true; break; }
                    row++;
                    ro[i] = row;
                    acc = 0f;
                    continue;
                }
                float c = widths[i];
                if (acc + c > availW && acc > 0f) {
                    if (row + 1 >= rowsMax) { fit = i; cut = true; break; }
                    row++;
                    acc = 0f;
                }
                ro[i] = row;
                acc += c;
            }
            if (!cut) {
                cw = widths; rowOf = ro; rows = row + 1; used = n; truncated = false; break;
            }
            if (attempt < 7) { size *= 0.93f; continue; }
            cw = widths; rowOf = ro; rows = Math.max(1, row + 1); used = fit; truncated = true;
        }
        L.count = Math.max(0, used);
        L.truncated = truncated;
        L.rows = Math.max(1, rows);
        L.fontSize = size;
        L.rowH = size * 1.30f;
        L.blockH = L.rowH * L.rows;
        L.x = new float[L.count];
        L.w = new float[L.count];
        L.baseline = new float[L.count];
        L.row = new int[L.count];
        float[] rowW = new float[L.rows];
        for (int i = 0; i < L.count; i++) {
            int r = Math.max(0, Math.min(L.rows - 1, rowOf[i]));
            rowW[r] += cw[i];
        }
        float maxW = 0f;
        for (float v : rowW) if (v > maxW) maxW = v;
        if (truncated) maxW = Math.min(availW, maxW + mp.measureText("…"));
        float[] cursor = new float[L.rows];
        for (int i = 0; i < L.count; i++) {
            int r = Math.max(0, Math.min(L.rows - 1, rowOf[i]));
            L.row[i] = r;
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
        if (n == 0) { absStart = new long[0]; absEnd = new long[0]; timed = false; return; }
        long[] cs = new long[n];
        long[] ce = new long[n];
        if (wStart != null && wEnd != null && wStart.length == n && wEnd.length == n
                && wordsBase != Long.MIN_VALUE) {
            for (int i = 0; i < n; i++) {
                cs[i] = wordsBase + wStart[i];
                ce[i] = Math.max(cs[i] + 30, wordsBase + wEnd[i]);
            }
            timed = true;
        } else if (lineEnd > lineStart || lineEnd > 0) {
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
            timed = true;
        } else {
            absStart = new long[0];
            absEnd = new long[0];
            timed = false;
            return;
        }
        absStart = cs;
        absEnd = ce;
    }

    // ==================== 尺寸 ====================

    private float padL() {
        if (style == STYLE_MINIMAL) return dp(8);
        if (style == STYLE_CARD) return dp(16);
        return dp(16);
    }

    private float padV() {
        if (style == STYLE_MINIMAL) return dp(6);
        if (style == STYLE_CARD) return dp(12);
        return dp(10);
    }

    private float headerH() { return style == STYLE_CARD ? dp(32) : 0f; }
    private float barH() { return style == STYLE_MINIMAL ? 0f : dp(11); }

    private boolean hasNextRow() {
        // 胶囊默认只显示当前句，干净利落；只有卡片样式才带下一句预览
        return style == STYLE_CARD && next != null && !next.isEmpty();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        Layout L = ensureLayout();
        float contentH = Math.max(textPx * 1.30f, L.blockH);
        float nextH = hasNextRow() ? textPx * 0.68f * 1.30f + dp(4) : 0f;
        int w = (int) Math.ceil(padL() * 2 + maxTextW + dp(2));
        int h = (int) Math.ceil(padV() * 2 + headerH() + contentH + nextH + barH());
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (lastFrameAt > 0) {
            long dt = Math.max(0L, Math.min(64L, now - lastFrameAt));
            if (playing) spinAngle = (spinAngle + dt * 13f) % 360f;
        }
        lastFrameAt = now;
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

        float contentH = Math.max(textPx * 1.30f, L.blockH);
        // 换句过渡：旧句上浮淡出，新句从下方托入
        float dur = 280f;
        float k = clamp((now - lineAt) / dur, 0f, 1f);
        float ease = 1f - (float) Math.pow(1f - k, 3f);
        if (k < 1f && prevLayout != null) {
            float out = 1f - ease;
            c.save();
            c.translate(0, -dp(9f) * ease);
            drawLayout(c, prevLayout, left, top, t, now, fadeA * out, false);
            c.restore();
        }
        float enter = prevLayout != null && k < 1f ? (1f - ease) : 0f;
        int save = c.save();
        c.translate(0, dp(11f) * enter);
        drawLayout(c, L, left, top, t, now,
                fadeA * (prevLayout != null && k < 1f ? (0.3f + 0.7f * ease) : 1f), true);
        c.restoreToCount(save);

        // 下一句预览
        if (hasNextRow()) {
            float after = top + contentH;
            float ns = textPx * 0.68f;
            small.setTextSize(ns);
            small.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            small.setShader(null);
            small.setColor(0xFFFFFFFF);
            small.setAlpha((int) (142 * fadeA));
            String nt = ellipsize(small, next, maxTextW);
            c.drawText(nt, left, after + dp(4) + ns * 0.95f, small);
            small.setAlpha(255);
        }

        // 底部进度线（无计时时只画一条很淡的轨道，不伪造进度）
        if (style != STYLE_MINIMAL) {
            float by = h - padV() - dp(3.2f);
            float bh = dp(2.2f);
            tmp.set(left, by, left + maxTextW, by + bh);
            p.setShader(null);
            p.setColor(0x20FFFFFF);
            c.drawRoundRect(tmp, bh, bh, p);
            if (timed) {
                long vs = absStart.length > 0 ? absStart[0] : lineStart;
                long ve = absEnd.length > 0 ? absEnd[Math.min(absEnd.length - 1, absStart.length - 1)] : lineEnd;
                if (ve <= vs) { vs = lineStart; ve = Math.max(lineEnd, vs + 500); }
                float prog = clamp((t - vs) / (float) Math.max(1L, ve - vs), 0f, 1f);
                if (prog > 0.002f) {
                    float ex = left + maxTextW * prog;
                    p.setShader(new LinearGradient(left, 0, left + maxTextW, 0,
                            withA(accent, 175), withA(mix(accent, 0xFFFFFF, 0.7f), 255), Shader.TileMode.CLAMP));
                    tmp.set(left, by, ex, by + bh);
                    c.drawRoundRect(tmp, bh, bh, p);
                    p.setShader(null);
                    p.setColor(0xFFFFFFFF);
                    p.setAlpha((int) (240 * fadeA));
                    c.drawCircle(ex, by + bh * 0.5f, dp(2.4f), p);
                    p.setAlpha(255);
                }
            }
        }

        boolean anim = playing || (now - lineAt) < dur + 60 || hasAfterglow(t);
        if (anim) postInvalidateOnAnimation();
    }

    private void drawBackdrop(Canvas c, int w, int h, float fadeA) {
        if (style == STYLE_MINIMAL) return;
        card.set(dp(1), dp(1), w - dp(1), h - dp(1));
        float r = Math.min(dp(style == STYLE_CARD ? 24 : 26), (h - dp(2)) * 0.5f);
        int a = Math.max(82, Math.min(218, Math.round(104 + (bgAlpha - 88) * 0.66f)));

        // 冰蓝玻璃主体：更透、更亮，避免压在白色页面上像一块死黑砖
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{withA(0x2A4E78, a), withA(0x14283F, (int) (a * 0.94f)), withA(0x1E3D5F, a)},
                new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        p.setAlpha(255);
        c.drawRoundRect(card, r, r, p);
        p.setShader(null);

        int save = c.save();
        path.reset();
        path.addRoundRect(card, r, r, Path.Direction.CW);
        c.clipPath(path);

        // 封面主色氛围（左上）
        p.setShader(new RadialGradient(w * 0.10f, dp(2), Math.max(w * 0.70f, h * 2.1f),
                new int[]{withA(accent, (int) (84 * fadeA)), withA(accent, 22), 0x00000000},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);

        // 右下冷蓝反光，避免整块死黑
        p.setShader(new RadialGradient(w * 0.94f, h * 1.05f, Math.max(w * 0.55f, h * 1.8f),
                new int[]{0x283A7BFF, 0x00000000}, null, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);

        // 顶部折射高光
        p.setShader(new LinearGradient(0, 0, 0, h * 0.58f,
                new int[]{0x2EFFFFFF, 0x0BFFFFFF, 0x00000000},
                new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);

        // 左上角一小段镜面亮边
        stroke.setStrokeWidth(Math.max(1f, dp(0.8f)));
        stroke.setShader(new LinearGradient(0, 0, w * 0.55f, 0,
                new int[]{0x55FFFFFF, 0x10FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(card.left + r * 0.8f, card.top + dp(1.0f), card.left + w * 0.52f, card.top + dp(1.0f), stroke);
        stroke.setShader(null);
        c.restoreToCount(save);

        // 液态玻璃描边
        stroke.setStrokeWidth(Math.max(1f, dp(0.9f)));
        stroke.setShader(new LinearGradient(0, 0, w, h,
                new int[]{withA(accent, (int) (165 * fadeA)), 0x38FFFFFF, 0x24FFFFFF, withA(accent, (int) (64 * fadeA))},
                new float[]{0f, 0.30f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(card, r, r, stroke);
        stroke.setShader(null);
    }

    private void drawHeader(Canvas c, float left, float top, int w, float fadeA, long now) {
        float r = dp(11.5f);
        float cx = left + r, cy = top + headerH() * 0.5f;

        // 小唱片阴影/底圈
        p.setShader(null);
        p.setColor(0x22000000);
        c.drawCircle(cx, cy + dp(1.2f), r + dp(1.2f), p);
        p.setColor(withA(accent, (int) (44 * fadeA)));
        c.drawCircle(cx, cy, r + dp(2.4f), p);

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
            if (playing) coverMat.postRotate(spinAngle, cx, cy);
            c.drawBitmap(coverBmp, coverMat, coverPaint);
        } else {
            p.setShader(new RadialGradient(cx - r * 0.35f, cy - r * 0.35f, r * 1.5f,
                    new int[]{mix(accent, 0xFFFFFF, 0.45f), accent, mix(accent, 0x0B1626, 0.45f)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            spNote(c, cx, cy, r, 0xD9FFFFFF);
        }
        c.restore();

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, dp(0.8f)));
        p.setColor(withA(0xFFFFFF, (int) (78 * fadeA)));
        c.drawCircle(cx, cy, r, p);
        p.setStyle(Paint.Style.FILL);

        float tx = cx + r + dp(9);
        float waveW = dp(16);
        float right = left + maxTextW - waveW - dp(8);
        tp.setShader(null);
        tp.setShadowLayer(0, 0, 0, 0);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tp.setTextSize(dp(11.5f));
        tp.setColor(withA(0xFFFFFF, (int) (238 * fadeA)));
        String title = songTitle.isEmpty() ? "小灵 Pro" : songTitle;
        c.drawText(ellipsize(tp, title, Math.max(dp(20), right - tx)), tx, cy - dp(1.2f), tp);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tp.setTextSize(dp(9f));
        tp.setColor(withA(0xFFFFFF, (int) (142 * fadeA)));
        String sub = songArtist.isEmpty() ? (tag.isEmpty() ? "桌面歌词" : tag) : songArtist;
        c.drawText(ellipsize(tp, sub, Math.max(dp(20), right - tx)), tx, cy + dp(10.5f), tp);

        // 右侧跳动声波
        float wx = left + maxTextW - waveW;
        for (int i = 0; i < 4; i++) {
            float ph = (now % 1300) / 1300f * (float) Math.PI * 2f + i * 1.05f;
            float hh = playing ? dp(4.5f + 7.5f * Math.abs((float) Math.sin(ph))) : dp(3.2f);
            p.setColor(withA(mix(accent, 0xFFFFFF, 0.38f), (int) (215 * fadeA)));
            float bw = dp(2.4f);
            float bx = wx + i * (bw + dp(1.8f));
            c.drawRoundRect(new RectF(bx, cy - hh * 0.5f, bx + bw, cy + hh * 0.5f), bw * 0.5f, bw * 0.5f, p);
        }
    }

    /** 绘制一句歌词；activeLine=true 时叠加逐字染色 + 当前字轻跳光晕。 */
    private void drawLayout(Canvas c, Layout L, float left, float top, long t, long now,
                            float alpha, boolean activeLine) {
        if (L == null || L.count <= 0) return;
        int n = Math.min(L.count, L.x.length);
        int tn = Math.min(n, absStart.length);
        float fs = L.fontSize;

        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTextSize(fs);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tp.setShader(null);

        // 整句底字
        tp.setColor(0xFFFFFFFF);
        tp.setAlpha((int) (255 * 0.52f * alpha));
        tp.setShadowLayer(style == STYLE_MINIMAL ? dp(4f) : dp(2.6f), 0, dp(1.1f),
                style == STYLE_MINIMAL ? 0xD9000000 : 0x75000000);
        for (int i = 0; i < n; i++) {
            c.drawText(L.text, i, i + 1, left + L.x[i] - L.w[i] * 0.5f, top + L.baseline[i], tp);
        }
        tp.setShadowLayer(0, 0, 0, 0);

        if (!activeLine || tn <= 0 || !timed) {
            tp.setAlpha(255);
            return;
        }

        // 已唱部分：按字独立染色，当前字按比例裁切；每行互不影响，修复多行提前点亮
        for (int i = 0; i < tn; i++) {
            long cs = absStart[i];
            long ce = Math.max(cs + 30, absEnd[i]);
            if (t < cs) continue;
            float q = clamp((t - cs) / (float) Math.max(1L, ce - cs), 0f, 1f);
            if (q <= 0f) continue;
            float gt = clamp(L.x[i] / Math.max(1f, L.textW), 0f, 1f);
            int lit = mix(accent, 0xFFFFFF, 0.40f + 0.42f * gt);
            tp.setColor(withA(lit, (int) (255 * alpha)));
            if (q >= 1f) {
                c.drawText(L.text, i, i + 1, left + L.x[i] - L.w[i] * 0.5f, top + L.baseline[i], tp);
            } else {
                int save = c.save();
                float gl = left + L.x[i] - L.w[i] * 0.5f;
                c.clipRect(gl, top + L.baseline[i] - fs * 1.05f,
                        gl + L.w[i] * q, top + L.baseline[i] + fs * 0.35f);
                c.drawText(L.text, i, i + 1, gl, top + L.baseline[i], tp);
                c.restoreToCount(save);
            }
        }

        // 当前字：弹性轻跳 + 亮色 + 主色光晕
        int act = -1;
        for (int i = 0; i < tn; i++) {
            if (t >= absStart[i]) act = i;
            else break;
        }
        if (act >= 0 && act < n) {
            long cs = absStart[act], ce = Math.max(cs + 30, absEnd[act]);
            float q = clamp((t - cs) / (float) Math.max(1L, ce - cs), 0f, 1f);
            float pop = (float) Math.sin(Math.PI * q);
            float lift = dp(1.9f) * pop;
            float sc = 1f + 0.085f * pop;
            float cx = left + L.x[act];
            float by = top + L.baseline[act];
            float cy = by - fs * 0.34f;
            float gr = fs * (0.82f + 0.18f * pop);
            p.setShader(new RadialGradient(cx, cy, gr,
                    new int[]{withA(accent, (int) (92 * alpha * (0.28f + 0.72f * pop))), 0x00000000},
                    null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, gr, p);
            p.setShader(null);

            int save = c.save();
            c.translate(cx, cy - lift);
            c.scale(sc, sc);
            c.translate(-cx, -cy);
            tp.setShader(null);
            tp.setColor(withA(mix(accent, 0xFFFFFF, 0.78f), (int) (255 * alpha)));
            tp.setShadowLayer(dp(4f), 0, 0, withA(accent, (int) (125 * alpha)));
            c.drawText(L.text, act, act + 1, cx - L.w[act] * 0.5f, by, tp);
            tp.setShadowLayer(0, 0, 0, 0);
            c.restoreToCount(save);
        }

        // 省略号
        if (L.truncated) {
            int last = n - 1;
            tp.setShader(null);
            tp.setTextSize(fs);
            tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tp.setColor(withA(0xFFFFFF, (int) (150 * alpha)));
            c.drawText("…", left + L.x[last] + L.w[last] * 0.5f + dp(1f),
                    top + L.baseline[last], tp);
        }
        tp.setAlpha(255);
        tp.setShader(null);
    }

    private void spNote(Canvas c, float cx, float cy, float r, int color) {
        notePaint.setShader(null);
        notePaint.setStyle(Paint.Style.FILL);
        notePaint.setColor(color);
        float nr = r * 0.27f;
        c.drawOval(new RectF(cx - r * 0.42f, cy + r * 0.10f, cx - r * 0.42f + nr * 1.75f, cy + r * 0.10f + nr * 1.25f), notePaint);
        c.drawRect(cx - r * 0.08f, cy - r * 0.62f, cx + r * 0.02f, cy + r * 0.28f, notePaint);
        c.drawRect(cx - r * 0.08f, cy - r * 0.62f, cx + r * 0.34f, cy - r * 0.48f, notePaint);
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