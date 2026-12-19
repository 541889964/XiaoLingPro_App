package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.View;

/**
 * 桌面悬浮歌词卡片（12.26.42 全新重做）。
 * 深海液态玻璃 + 专辑唱片 + 逐字扫光，三种样式共用一套清晰的排版：
 *  0 胶囊双行：封面唱片 + 当前句 / 下一句 + 底部进度
 *  1 极简单行：只保留当前句，纯逐字染色
 *  2 卡片带来源：标题行（歌名 / 歌手 / 来源）+ 双行歌词 + 底部进度
 * 只在真正唱这一句时逐帧刷新，暂停或间奏不空转，降低 CPU 占用。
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
    private float textSp = 17f;
    private int maxTextW = 800;
    private float density = 3f;
    private float scaledDensity = 3f;

    private String current = "小灵 Pro";
    private String next = "播放音乐后在这里逐字显示";
    private String tag = "";
    private String songTitle = "";
    private String songArtist = "";
    private Bitmap cover;

    private final LyricClock clock = new LyricClock();
    private int offsetMs = 0;
    private boolean playing = false;
    private long lineStart = 0L;
    private long lineEnd = 0L;
    private long wordsBase = Long.MIN_VALUE;
    private long[] wStart, wEnd;
    private long lineShownAt = SystemClock.uptimeMillis();
    private float spin = 0f;
    private long lastFrameAt = 0L;
    private boolean needsFrame = false;

    // 缓存排版，onDraw 不分配对象
    private static final class LineLayout {
        String text = "";
        String[] chars = new String[0];
        float[] xs = new float[0];
        float[] ws = new float[0];
        float totalW = 0f;
        float fontPx = 42f;
        boolean truncated = false;
    }

    private LineLayout curLay = new LineLayout();
    private LineLayout nxtLay = new LineLayout();
    private boolean layoutDirty = true;

    private int viewW, viewH;
    private float padH, padV, coverSize, gap, lineGap, progressH, titleH;
    private float curBaseline, nxtBaseline, textLeft, titleX, titleBaseline, singerBaseline, progressY;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint fillPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint nextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint singerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint tagPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint notePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF tmp = new RectF();

    private LinearGradient bgGrad, specGrad;
    private RadialGradient tintGrad;
    private int gradKey = 0;

    public LyricCard(Context c) {
        super(c);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        textSp = 17f;
        maxTextW = (int) (getResources().getDisplayMetrics().widthPixels * 0.74f);
        curPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        fillPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        nextPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        singerPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tagPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        notePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        notePaint.setTextAlign(Paint.Align.CENTER);
        ringPaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStyle(Paint.Style.STROKE);
        specPaint.setStyle(Paint.Style.STROKE);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setWillNotDraw(false);
        applyTheme();
    }

    private float dp(float v) { return v * density; }

    private void applyTheme() {
        curPaint.setColor(0xB8FFFFFF);
        nextPaint.setColor(0x8CFFFFFF);
        titlePaint.setColor(0xF2FFFFFF);
        singerPaint.setColor(0xA8FFFFFF);
        tagPaint.setColor(0xD8FFFFFF);
        fillPaint.setColor(lighten(accent, 0.42f));
        edgePaint.setColor(withAlpha(accent, 96));
        edgePaint.setStrokeWidth(Math.max(1f, dp(1.1f)));
        specPaint.setColor(0x66FFFFFF);
        specPaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
        ringPaint.setColor(withAlpha(lighten(accent, 0.25f), 170));
        ringPaint.setStrokeWidth(Math.max(1f, dp(1.6f)));
        progBg.setColor(0x30FFFFFF);
        progFill.setColor(lighten(accent, 0.2f));
        tagBg.setColor(withAlpha(accent, 46));
        notePaint.setColor(withAlpha(lighten(accent, 0.5f), 235));
        gradKey = 0;
        invalidate();
    }

    private static int withAlpha(int color, int a) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, a))) << 24);
    }

    private static int lighten(int color, float amount) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        r = Math.min(255, (int) (r + (255 - r) * amount));
        g = Math.min(255, (int) (g + (255 - g) * amount));
        b = Math.min(255, (int) (b + (255 - b) * amount));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8)
                | (int) (ab + (bb - ab) * t);
    }

    // ==================== 对外接口 ====================

    public void setMaxTextWidth(int px) {
        int limit = Math.max((int) dp(120), Math.min(px,
                getResources().getDisplayMetrics().widthPixels - (int) dp(30)));
        if (limit == maxTextW) return;
        maxTextW = limit;
        layoutDirty = true;
        requestLayout();
        invalidate();
    }

    public void setBgAlpha(int a) {
        a = Math.max(0, Math.min(255, a));
        if (a == bgAlpha) return;
        bgAlpha = a;
        gradKey = 0;
        invalidate();
    }

    public int getBgAlpha() { return bgAlpha; }

    public void setAccent(int color) {
        int c = 0xFF000000 | (color & 0x00FFFFFF);
        if (c == accent) return;
        accent = c;
        applyTheme();
        gradKey = 0;
        invalidate();
    }

    public int getAccent() { return accent; }

    public void setStyle(int s) {
        s = Math.max(STYLE_CAPSULE, Math.min(STYLE_CARD, s));
        if (s == style) return;
        style = s;
        layoutDirty = true;
        gradKey = 0;
        requestLayout();
        invalidate();
    }

    public int getStyle() { return style; }

    public void setTextSizeSp(float sp) {
        sp = Math.max(12f, Math.min(30f, sp));
        if (Math.abs(sp - textSp) < 0.01f) return;
        textSp = sp;
        layoutDirty = true;
        requestLayout();
        invalidate();
    }

    public float getTextSizeSp() { return textSp; }

    public void setTag(String t) {
        String v = t == null ? "" : t.trim();
        if (v.equals(tag)) return;
        tag = v;
        layoutDirty = true;
        requestLayout();
        invalidate();
    }

    public void setFade(float f) {
        float v = Math.max(0f, Math.min(1f, f));
        if (Math.abs(v - fade) < 0.01f) return;
        fade = v;
        invalidate();
    }

    public float getFade() { return fade; }

    public void setSongInfo(String title, String artist) {
        String t = title == null ? "" : title.trim();
        String a = artist == null ? "" : artist.trim();
        if (t.equals(songTitle) && a.equals(songArtist)) return;
        songTitle = t;
        songArtist = a;
        if (style == STYLE_CARD) {
            layoutDirty = true;
            requestLayout();
        }
        invalidate();
    }

    public void setCover(Bitmap b) {
        cover = b;
        invalidate();
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        butNotFrequentInvalidate();
    }

    public void setLines(String cur, String nxt) {
        String c = cur == null ? "" : cur;
        String n = nxt == null ? "" : nxt;
        if (c.equals(current) && n.equals(next)) return;
        current = c;
        next = n;
        lineShownAt = SystemClock.uptimeMillis();
        layoutDirty = true;
        requestLayout();
        invalidate();
    }

    public void setWords(long base, String words) {
        wordsBase = base;
        long[][] d = null;
        try {
            if (words != null && !words.isEmpty()) d = LyricTiming.decodeWords(words, current.length());
        } catch (Throwable ignored) {
        }
        if (d != null) {
            wStart = d[0];
            wEnd = d[1];
        } else {
            wStart = null;
            wEnd = null;
        }
        invalidate();
    }

    public void setLineSpan(long start, long end) {
        lineStart = start;
        lineEnd = Math.max(end, start + 300L);
        lineShownAt = SystemClock.uptimeMillis();
        invalidate();
    }

    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 300L);
        playing = isPlaying;
        clock.hard(pos, isPlaying, SystemClock.uptimeMillis());
        invalidate();
    }

    public void setPosition(long pos, boolean isPlaying, long atUptime, float speed) {
        long nowU = SystemClock.uptimeMillis();
        if (atUptime <= 0 || atUptime > nowU) atUptime = nowU;
        clock.setSpeed(speed);
        clock.report(pos, isPlaying, atUptime, nowU);
        boolean was = playing;
        playing = isPlaying;
        if (playing || was) invalidate();
    }

    private void butNotFrequentInvalidate() {
        invalidate();
    }

    // ==================== 测量与排版 ====================

    private float desiredFontPx() {
        float px = textSp * scaledDensity;
        if (style == STYLE_MINIMAL) px *= 1.14f;
        else if (style == STYLE_CARD) px *= 1.06f;
        return px;
    }

    private LineLayout buildLine(String text, float fontPx, float limitW, boolean allowTruncate, boolean bold) {
        LineLayout lay = new LineLayout();
        lay.text = text == null ? "" : text;
        lay.fontPx = fontPx;
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        p.setTextSize(fontPx);
        if (!allowTruncate) {
            float w = p.measureText(lay.text);
            if (w > limitW && w > 0) {
                float scaled = Math.max(fontPx * 0.68f, fontPx * limitW / w);
                lay.fontPx = scaled;
                p.setTextSize(scaled);
            }
        }
        String src = lay.text;
        String[] chars = new String[src.length()];
        float[] xs = new float[src.length()];
        float[] ws = new float[src.length()];
        float x = 0f;
        float ellW = p.measureText("…");
        int keep = src.length();
        if (allowTruncate) {
            keep = 0;
            for (int i = 0; i < src.length(); i++) {
                float cw = p.measureText(src.substring(i, i + 1));
                if (x + cw + ellW > limitW) break;
                x += cw;
                keep = i + 1;
            }
            if (keep < src.length()) {
                src = src.substring(0, keep) + "…";
                chars = new String[keep + 1];
                xs = new float[keep + 1];
                ws = new float[keep + 1];
                float xx = 0f;
                for (int i = 0; i < keep; i++) {
                    String ch = src.substring(i, i + 1);
                    float cw = p.measureText(ch);
                    chars[i] = ch; xs[i] = xx; ws[i] = cw; xx += cw;
                }
                chars[keep] = "…"; xs[keep] = xx; ws[keep] = ellW; xx += ellW;
                lay.chars = chars; lay.xs = xs; lay.ws = ws;
                lay.totalW = xx; lay.truncated = true; lay.text = src;
                return lay;
            }
        }
        x = 0f;
        for (int i = 0; i < src.length(); i++) {
            String ch = src.substring(i, i + 1);
            float cw = p.measureText(ch);
            chars[i] = ch; xs[i] = x; ws[i] = cw; x += cw;
        }
        lay.chars = chars; lay.xs = xs; lay.ws = ws; lay.totalW = x; lay.text = src;
        return lay;
    }

    private void ensureLayout() {
        if (!layoutDirty) return;
        layoutDirty = false;
        int sw = getResources().getDisplayMetrics().widthPixels;
        float limitText = Math.max(dp(110), Math.min(maxTextW, sw - dp(52)));
        padH = dp(style == STYLE_MINIMAL ? 18 : 14);
        padV = dp(style == STYLE_MINIMAL ? 9 : 11);
        coverSize = dp(style == STYLE_CARD ? 44 : 38);
        gap = dp(10);
        lineGap = dp(5);
        progressH = dp(2.5f);

        float chrome = 0f;
        if (style == STYLE_CAPSULE || style == STYLE_CARD) chrome = coverSize + gap + padH * 2;
        float textBudget = Math.max(dp(100), Math.min(limitText, sw - chrome - dp(16)));
        if (style == STYLE_CARD) {
            // 卡片标题行也参与宽度约束（不能比歌词区更宽太多）
            // 文字预算不变，标题自动省略
        }
        float font = desiredFontPx();
        curLay = buildLine(current, font, textBudget, false, true);
        float nextFont = Math.max(dp(11), curLay.fontPx * 0.78f);
        nxtLay = buildLine(next, nextFont, textBudget, true, false);

        float curH = curLay.fontPx * 1.18f;
        float nxtH = (style == STYLE_MINIMAL || next.isEmpty()) ? 0f : nxtLay.fontPx * 1.30f;
        float bodyH = curH + (nxtH > 0 ? lineGap + nxtH : 0f);
        float blockW = curLay.totalW;
        if (nxtH > 0) blockW = Math.max(blockW, nxtLay.totalW);

        if (style == STYLE_MINIMAL) {
            viewW = (int) Math.ceil(blockW + padH * 2);
            viewH = (int) Math.ceil(bodyH + padV * 2);
            textLeft = padH;
            curBaseline = padV - curLay.fontPx * 0.13f + curLay.fontPx * 0.86f;
            nxtBaseline = curBaseline + nxtH;
            progressY = 0;
            titleX = 0;
            titleH = 0;
        } else if (style == STYLE_CAPSULE) {
            float contentW = Math.max(blockW, dp(128));
            viewW = (int) Math.ceil(padH * 2 + coverSize + gap + contentW);
            float progressBlock = progressH + dp(6);
            viewH = (int) Math.ceil(padV * 2 + Math.max(coverSize, bodyH + progressBlock));
            textLeft = padH + coverSize + gap;
            float bodyTop = padV;
            curBaseline = bodyTop + curLay.fontPx * 0.88f;
            nxtBaseline = curBaseline + lineGap + nxtLay.fontPx * 0.86f;
            progressY = viewH - padV - progressH;
            titleH = 0;
        } else {
            // CARD：标题行高度 = max(封面, 两行小字)
            float titleFont = dp(13);
            titlePaint.setTextSize(titleFont);
            singerPaint.setTextSize(dp(11.5f));
            tagPaint.setTextSize(dp(10f));
            titleH = Math.max(coverSize, titleFont * 1.28f + singerPaint.getTextSize() * 1.25f);
            float textW = Math.max(blockW, dp(156));
            viewW = (int) Math.ceil(padH * 2 + coverSize + gap + textW);
            float progressBlock = progressH + dp(6);
            viewH = (int) Math.ceil(padV * 2 + titleH + dp(9) + bodyH + dp(9) + progressBlock);
            textLeft = padH + coverSize + gap;
            titleX = textLeft;
            titleBaseline = padV + titlePaint.getTextSize() * 1.02f;
            singerBaseline = titleBaseline + singerPaint.getTextSize() * 1.22f;
            curBaseline = padV + titleH + dp(9) + curLay.fontPx * 0.88f;
            nxtBaseline = curBaseline + lineGap + nxtLay.fontPx * 0.86f;
            progressY = viewH - padV - progressH;
        }
        int maxVw = getResources().getDisplayMetrics().widthPixels - (int) dp(12);
        if (viewW > maxVw) viewW = maxVw;
        viewW = Math.max(viewW, (int) dp(96));
        viewH = Math.max(viewH, (int) dp(40));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        ensureLayout();
        setMeasuredDimension(viewW, viewH);
    }

    @Override
    public void requestLayout() {
        layoutDirty = true;
        super.requestLayout();
    }

    // ==================== 绘制 ====================

    private void ensureGradient(int w, int h) {
        int key = (w * 131) ^ (h * 17) ^ (accent * 31) ^ (bgAlpha * 7) ^ (style * 3) ^ (int) (fade * 10);
        if (key == gradKey && bgGrad != null) return;
        gradKey = key;
        int baseA = Math.max(0, Math.min(255, bgAlpha));
        int top = (int) (baseA * 0.96f);
        int bot = (int) (baseA * 1.05f);
        int cTop = withAlpha(mix(0xFF162742, accent, 0.10f), Math.min(250, top));
        int cBot = withAlpha(mix(0xFF070E1A, accent, 0.05f), Math.min(255, bot));
        bgGrad = new LinearGradient(0, 0, w * 0.25f, h, cTop, cBot, Shader.TileMode.CLAMP);
        tintGrad = new RadialGradient(w * 0.17f, h * 0.05f, Math.max(w * 0.85f, h * 2.1f),
                withAlpha(lighten(accent, 0.1f), 62), withAlpha(accent, 0), Shader.TileMode.CLAMP);
        specGrad = new LinearGradient(0, 0, w, 0,
                new int[]{0x00FFFFFF, 0x55FFFFFF, 0x22FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.22f, 0.55f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        ensureLayout();
        if (viewW <= 0 || viewH <= 0) return;
        long nowU = SystemClock.uptimeMillis();
        if (playing && lastFrameAt > 0) {
            spin = (spin + (nowU - lastFrameAt) * 0.022f) % 360f;
        }
        lastFrameAt = nowU;
        ensureGradient(viewW, viewH);

        float corner = style == STYLE_MINIMAL ? viewH / 2f : dp(style == STYLE_CARD ? 20 : 24);
        rect.set(0, 0, viewW, viewH);
        int save = canvas.save();
        if (fade < 0.999f) canvas.saveLayerAlpha(0, 0, viewW, viewH, (int) (255 * fade));

        // 玻璃底
        int baseA = bgAlpha;
        if (style == STYLE_MINIMAL) {
            bgPaint.setShader(null);
            bgPaint.setColor(withAlpha(mix(0xFF0E1A2C, accent, 0.08f), Math.min(220, Math.max(72, (int) (baseA * 0.66f)))));
        } else {
            bgPaint.setShader(bgGrad);
        }
        canvas.drawRoundRect(rect, corner, corner, bgPaint);
        // 顶部冰蓝高光
        int tintA = style == STYLE_MINIMAL ? 26 : 42;
        tintPaint.setShader(tintGrad);
        tintPaint.setAlpha(tintA);
        canvas.drawRoundRect(rect, corner, corner, tintPaint);
        tintPaint.setShader(null);
        // 边框 + 顶部反光
        edgePaint.setAlpha(style == STYLE_MINIMAL ? 110 : 150);
        tmp.set(0.5f, 0.5f, viewW - 0.5f, viewH - 0.5f);
        canvas.drawRoundRect(tmp, corner, corner, edgePaint);
        specPaint.setShader(specGrad);
        canvas.save();
        canvas.clipRect(0, 0, viewW, Math.max(dp(10), viewH * 0.46f));
        tmp.set(1f, 1f, viewW - 1f, viewH - 1f);
        canvas.drawRoundRect(tmp, corner, corner, specPaint);
        canvas.restore();
        specPaint.setShader(null);

        // 封面 / 唱片
        if (style != STYLE_MINIMAL) {
            drawDisc(canvas, padH, (viewH - coverSize) / 2f - (style == STYLE_CAPSULE ? dp(2) : 0));
        }

        // 卡片标题行
        if (style == STYLE_CARD) {
            drawCardTitle(canvas);
        }

        // 当前句（逐字扫光）
        long pos = clock.now(nowU) + offsetMs;
        float sungFraction = sungFraction(pos);
        drawKaraokeLine(canvas, curLay, textLeft, curBaseline, sungFraction, nowU, true);
        // 下一句
        if (style != STYLE_MINIMAL && nxtLay != null && nxtLay.text != null && !nxtLay.text.isEmpty()) {
            float ny = nxtBaseline + dp(1);
            canvas.save();
            canvas.translate(textLeft, ny);
            nextPaint.setTextSize(nxtLay.fontPx);
            canvas.drawText(nxtLay.text, 0, 0, nextPaint);
            canvas.restore();
        }

        // 底部进度
        if (style != STYLE_MINIMAL) {
            float barLeft = padH + (style == STYLE_CAPSULE || style == STYLE_CARD ? coverSize + gap : 0);
            float barW = Math.max(dp(40), viewW - barLeft - padH);
            progBg.setAlpha(style == STYLE_MINIMAL ? 30 : 46);
            canvas.drawRoundRect(barLeft, progressY, barLeft + barW, progressY + progressH,
                    progressH / 2f, progressH / 2f, progBg);
            float pf = progressFraction(pos);
            if (pf > 0f) {
                float fw = Math.max(progressH, barW * pf);
                progFill.setAlpha(230);
                canvas.drawRoundRect(barLeft, progressY, barLeft + fw, progressY + progressH,
                        progressH / 2f, progressH / 2f, progFill);
            }
        }

        if (fade < 0.999f) canvas.restore();
        canvas.restoreToCount(save);

        // 只在当前句演唱期间逐帧刷新；其余时候静止，不空转 CPU
        needsFrame = playing && lineEnd > lineStart && pos >= lineStart - 120 && pos <= lineEnd + 120;
        if (needsFrame) postInvalidateOnAnimation();
    }

    private void drawDisc(Canvas canvas, float left, float top) {
        float cx = left + coverSize / 2f;
        float cy = top + coverSize / 2f;
        float r = coverSize / 2f;
        ringPaint.setAlpha(150);
        canvas.drawCircle(cx, cy, r - ringPaint.getStrokeWidth() / 2f, ringPaint);
        if (cover != null && !cover.isRecycled()) {
            // 唱片缓慢旋转 + 圆形裁切
            int sv = canvas.save();
            canvas.clipPath(circlePath(cx, cy, r - dp(2.2f)));
            canvas.rotate(playing ? spin : 0f, cx, cy);
            float side = Math.max(cover.getWidth(), cover.getHeight());
            float scale = (r * 2f) / Math.max(1, side);
            float dw = cover.getWidth() * scale * 1.12f;
            float dh = cover.getHeight() * scale * 1.12f;
            coverPaint.setFilterBitmap(true);
            canvas.drawBitmap(cover, cx - dw / 2f, cy - dh / 2f, coverPaint);
            canvas.restoreToCount(sv);
            // 唱片中心小孔
            Paint hole = progBg;
            int old = hole.getColor();
            hole.setColor(0xCC08111E);
            canvas.drawCircle(cx, cy, Math.max(dp(2.2f), r * 0.14f), hole);
            hole.setColor(old);
        } else {
            coverPaint.setShader(new RadialGradient(cx, cy, r,
                    new int[]{withAlpha(lighten(accent, 0.35f), 230), withAlpha(mix(0xFF13243E, accent, 0.35f), 220)},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r - dp(2.2f), coverPaint);
            coverPaint.setShader(null);
            notePaint.setTextSize(r * 1.18f);
            Paint.FontMetrics fm = notePaint.getFontMetrics();
            canvas.drawText("♪", cx, cy - (fm.ascent + fm.descent) / 2f, notePaint);
        }
    }

    private android.graphics.Path circlePath(float cx, float cy, float r) {
        android.graphics.Path p = new android.graphics.Path();
        p.addCircle(cx, cy, Math.max(1f, r), android.graphics.Path.Direction.CW);
        return p;
    }

    private void drawCardTitle(Canvas canvas) {
        String title = songTitle.isEmpty() ? "小灵 Pro" : songTitle;
        String singer = songArtist == null ? "" : songArtist;
        Paint titleP = titlePaint;
        float titleMax = Math.max(dp(80), viewW - titleX - padH - (tag.isEmpty() ? 0 : dp(8)));
        titleP.setTextSize(dp(13.2f));
        String shown = ellipsize(title, titleP, titleMax);
        canvas.drawText(shown, titleX, titleBaseline, titleP);
        if (!singer.isEmpty()) {
            singerPaint.setTextSize(dp(11.4f));
            String sshow = ellipsize(singer, singerPaint, titleMax);
            canvas.drawText(sshow, titleX, singerBaseline + dp(1), singerPaint);
        }
        if (tag != null && !tag.isEmpty()) {
            tagPaint.setTextSize(dp(9.6f));
            float tw = tagPaint.measureText(tag);
            float pillW = tw + dp(12);
            float pillH = dp(17);
            float px = viewW - padH - pillW;
            float py = padV + dp(2);
            if (px > titleX + dp(40)) {
                canvas.drawRoundRect(px, py, px + pillW, py + pillH, pillH / 2f, pillH / 2f, tagBg);
                Paint.FontMetrics fm = tagPaint.getFontMetrics();
                canvas.drawText(tag, px + dp(6), py + pillH / 2f - (fm.ascent + fm.descent) / 2f, tagPaint);
            }
        }
    }

    private static String ellipsize(String s, Paint p, float maxW) {
        if (s == null || s.isEmpty()) return "";
        if (p.measureText(s) <= maxW) return s;
        float ell = p.measureText("…");
        int keep = 0;
        float w = 0f;
        for (int i = 0; i < s.length(); i++) {
            float cw = p.measureText(s.substring(i, i + 1));
            if (w + cw + ell > maxW) break;
            w += cw;
            keep = i + 1;
        }
        return s.substring(0, Math.max(0, keep)) + "…";
    }

    private float sungFraction(long pos) {
        if (lineEnd <= lineStart) return 0f;
        if (pos <= lineStart) return 0f;
        if (pos >= lineEnd) return 1f;
        if (wStart != null && wEnd != null && wStart.length == current.length()
                && wordsBase != Long.MIN_VALUE) {
            float total = Math.max(1e-3f, curLay.totalW);
            float sung = 0f;
            for (int i = 0; i < curLay.chars.length && i < wStart.length; i++) {
                long st = wordsBase + wStart[i];
                long en = wordsBase + wEnd[i];
                if (en <= st) en = st + 80L;
                float cw = curLay.ws[i];
                if (pos >= en) {
                    sung += cw;
                } else if (pos > st) {
                    sung += cw * (pos - st) / (float) (en - st);
                    break;
                } else {
                    break;
                }
            }
            return Math.max(0f, Math.min(1f, sung / total));
        }
        return Math.max(0f, Math.min(1f, (pos - lineStart) / (float) (lineEnd - lineStart)));
    }

    private float progressFraction(long pos) {
        if (lineEnd <= lineStart) return 0f;
        return Math.max(0f, Math.min(1f, (pos - lineStart) / (float) (lineEnd - lineStart)));
    }

    private void drawKaraokeLine(Canvas canvas, LineLayout lay, float left, float baseline,
                                 float fraction, long nowU, boolean isCurrent) {
        if (lay == null || lay.text == null || lay.text.isEmpty()) return;
        float enter = Math.max(0f, Math.min(1f, (nowU - lineShownAt) / 230f));
        float ease = 1f - (1f - enter) * (1f - enter);
        float dy = (1f - ease) * dp(7);
        curPaint.setTextSize(lay.fontPx);
        fillPaint.setTextSize(lay.fontPx);
        curPaint.setAlpha((int) (184 + 40 * ease));
        canvas.save();
        canvas.translate(left, baseline + dy);
        canvas.drawText(lay.text, 0, 0, curPaint);
        float clipW = lay.totalW * fraction;
        if (clipW > 0.5f) {
            canvas.save();
            canvas.clipRect(-dp(1), -lay.fontPx * 1.25f, clipW, lay.fontPx * 0.45f);
            canvas.drawText(lay.text, 0, 0, fillPaint);
            canvas.restore();
        }
        canvas.restore();
    }
}
