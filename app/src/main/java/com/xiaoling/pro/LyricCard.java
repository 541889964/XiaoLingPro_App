package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 悬浮歌词卡片（重做版）。
 *
 * 上一版是自己用 Canvas 画字，长句一折行就压出背景、下一句和来源叠在一起。
 * 这一版改用真的 TextView：折行、行距、裁剪全交给系统，背景跟着内容长，不会再露字。
 *
 * 三种排版：
 * 0 胶囊 —— 圆角磨砂卡片 + 当前句逐字染色 + 下一句预览 + 底部细进度
 * 1 极简 —— 无底色，只有字和投影，一行当前句
 * 2 卡片 —— 卡片 + 来源小字 + 底部进度
 */
public class LyricCard extends LinearLayout {

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;

    private final TextView tvCur;
    private final TextView tvNext;
    private final TextView tvTag;
    private final Bar bar;

    private int style = STYLE_CAPSULE;
    private int accent = 0xFFFFC49B;
    private int bgAlpha = 150;
    private float fade = 1f;

    private String current = "";
    private String next = "";
    private String tag = "";

    private long lineStart = 0;
    private long lineEnd = 0;
    private long posAt = 0;
    private long setAt = 0;
    private boolean playing = false;
    /** 逐字时间（KRC/YRC 解出来的）：base + start[i] 时第 i 个字亮起来 */
    private long wordsBase = Long.MIN_VALUE;
    private long[] wStart;
    private long[] wEnd;

    private String lastKaraoke = "";
    private boolean ticking = false;
    private int maxTextW = 0;
    private final Runnable beat = new Runnable() {
        @Override
        public void run() {
            if (!playing) {
                ticking = false;
                return;
            }
            tick();
            postDelayed(this, 80);
        }
    };

    public LyricCard(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setGravity(Gravity.START);
        int padH = Icons.dp(c, 16);
        int padV = Icons.dp(c, 12);
        setPadding(padH, padV, padH, padV);

        tvCur = new TextView(c);
        tvCur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvCur.setTextColor(0xCCFFFFFF);
        tvCur.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvCur.setLineSpacing(Icons.dp(c, 3), 1f);
        tvCur.setMaxLines(3);
        tvCur.setIncludeFontPadding(false);
        addView(tvCur, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        tvNext = new TextView(c);
        tvNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvNext.setTextColor(0x99FFE9DE);
        tvNext.setMaxLines(1);
        tvNext.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvNext.setIncludeFontPadding(false);
        LayoutParams nlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        nlp.topMargin = Icons.dp(c, 5);
        addView(tvNext, nlp);

        bar = new Bar(c);
        LayoutParams blp = new LayoutParams(LayoutParams.MATCH_PARENT, Icons.dp(c, 2.4f));
        blp.topMargin = Icons.dp(c, 9);
        addView(bar, blp);

        tvTag = new TextView(c);
        tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tvTag.setTextColor(0x66FFE9DE);
        tvTag.setVisibility(GONE);
        LayoutParams tlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Icons.dp(c, 5);
        addView(tvTag, tlp);

        maxTextW = (int) (getResources().getDisplayMetrics().widthPixels * 0.76f);
        tvCur.setMaxWidth(maxTextW);
        tvNext.setMaxWidth(maxTextW);
        applyStyle();
    }

    // ---------------- 兼容旧接口 ----------------

    public void setMaxTextWidth(int px) {
        int w = Math.min(px, getResources().getDisplayMetrics().widthPixels
                - Icons.dp(getContext(), 32));
        maxTextW = w;
        if (tvCur != null) tvCur.setMaxWidth(w);
        if (tvNext != null) tvNext.setMaxWidth(w);
        requestLayout();
    }

    public void setBgAlpha(int a) {
        bgAlpha = Math.max(0, Math.min(255, a));
        applyStyle();
    }

    public int getBgAlpha() {
        return bgAlpha;
    }

    public void setAccent(int color) {
        accent = color;
        lastKaraoke = "";
        updateText();
    }

    public void setStyle(int s) {
        int ns = Math.max(0, Math.min(STYLE_CARD, s));
        if (ns == style) return;
        style = ns;
        applyStyle();
        animate().cancel();
        setScaleX(0.96f);
        setScaleY(0.96f);
        setAlpha(0.5f);
        animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    public int getStyle() {
        return style;
    }

    /** 屏宽系数：400dp 手机 = 1.0，平板按比例放大到 1.4 上限 */
    private float uiScale() {
        float sw = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        return Math.max(1f, Math.min(1.4f, sw / 400f));
    }

    public void setTextSizeSp(float sp) {
        float s = Math.max(12f, Math.min(26f, sp * uiScale()));
        tvCur.setTextSize(TypedValue.COMPLEX_UNIT_SP, s);
        tvNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(10f, s - 4.5f));
        lastKaraoke = "";
        updateText();
    }

    public void setTag(String t) {
        tag = t == null ? "" : t;
        tvTag.setText(tag);
        tvTag.setVisibility(style == STYLE_CARD && !tag.isEmpty() ? VISIBLE : GONE);
    }

    public void setFade(float f) {
        fade = f;
        tvCur.setAlpha(fade);
        tvNext.setAlpha(fade * 0.9f);
    }

    public float getFade() {
        return fade;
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
        lastKaraoke = "";
        updateText();
        // 换句轻推一下，不做整块淡出（那会黑一下）
        tvCur.setAlpha(0.4f);
        tvCur.setTranslationY(Icons.dp(getContext(), 6));
        tvCur.animate().alpha(1f).translationY(0).setDuration(190)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** 有逐字时间就用逐字时间染色（和 Folia 舞台同源）；传 null 回退到按进度估 */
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
        lastKaraoke = "";
        tick();
    }

    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 800);
        posAt = pos;
        setAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        tick();
        if (playing && !ticking) {
            ticking = true;
            postDelayed(beat, 80);
        }
    }

    private long now() {
        long p = posAt;
        if (playing) p += SystemClock.uptimeMillis() - setAt;
        return p;
    }

    private float progress() {
        long n = now();
        if (wStart != null && wEnd != null && wEnd.length > 0) {
            long total = wEnd[wEnd.length - 1];
            if (total <= 0) total = 1500;
            if (n <= wordsBase) return 0f;
            if (n >= wordsBase + total) return 1f;
            return (n - wordsBase) / (float) total;
        }
        if (n <= lineStart) return 0f;
        if (n >= lineEnd) return 1f;
        return (n - lineStart) / (float) Math.max(1, lineEnd - lineStart);
    }

    private void tick() {
        float p = progress();
        bar.setFraction(p);
        updateText();
        if (playing) postInvalidateOnAnimation();
    }

    private void updateText() {
        if (current.isEmpty()) return;
        int lit;
        String key;
        if (wStart != null && wordsBase != Long.MIN_VALUE) {
            long n = now();
            lit = 0;
            int lim = Math.min(wStart.length, current.length());
            for (int i = 0; i < lim; i++) {
                if (n >= wordsBase + wStart[i]) lit = i + 1;
                else break;
            }
            key = current + "#w" + lit + "#" + wordsBase;
        } else {
            float p = progress();
            key = current + "#" + ((int) (p * current.length() * 4));
            lit = (int) Math.floor(p * current.length());
        }
        if (key.equals(lastKaraoke)) return;
        lastKaraoke = key;
        SpannableStringBuilder sb = new SpannableStringBuilder(current);
        int dim = 0xCCFFFFFF;
        for (int i = 0; i < current.length(); i++) {
            int color = i < lit ? accent : dim;
            sb.setSpan(new ForegroundColorSpan(color), i, i + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        tvCur.setText(sb);
        tvNext.setText(next);
        tvNext.setVisibility(next.isEmpty() || style == STYLE_MINIMAL ? GONE : VISIBLE);
        bar.setVisibility(style == STYLE_MINIMAL ? GONE : VISIBLE);
    }

    private void applyStyle() {
        setBackground(null);
        if (style == STYLE_MINIMAL) {
            setPadding(Icons.dp(getContext(), 6), Icons.dp(getContext(), 5),
                    Icons.dp(getContext(), 6), Icons.dp(getContext(), 5));
            tvCur.setShadowLayer(Icons.dp(getContext(), 4), 0, Icons.dp(getContext(), 1),
                    0xCC000000);
            tvNext.setVisibility(GONE);
            bar.setVisibility(GONE);
            tvTag.setVisibility(GONE);
            return;
        }
        // 中性墨黑玻璃：不跟任何色相跑，压在任何壁纸上都干净
        int a1 = clampA(bgAlpha);
        int a2 = clampA((int) (bgAlpha * 0.72f));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{(a1 << 24) | 0x101114, (a2 << 24) | 0x07080A});
        g.setCornerRadius(Icons.dp(getContext(), style == STYLE_CARD ? 20 : 24));
        g.setStroke(Icons.dp(getContext(), 0.8f), 0x1FFFFFFF);
        setBackground(g);
        setElevation(Icons.dp(getContext(), 6));
        int padH = Icons.dp(getContext(), style == STYLE_CARD ? 17 : 16);
        int padV = Icons.dp(getContext(), style == STYLE_CARD ? 14 : 12);
        setPadding(padH, padV, padH, padV);
        tvCur.setShadowLayer(0, 0, 0, 0);
        tvTag.setVisibility(style == STYLE_CARD && !tag.isEmpty() ? VISIBLE : GONE);
        bar.setVisibility(VISIBLE);
        tvNext.setVisibility(next.isEmpty() ? GONE : VISIBLE);
    }

    private static int clampA(int a) {
        // 下限 96：再透下去，浅色壁纸会把字吃掉，歌词就白写了
        return Math.max(96, Math.min(255, a));
    }

    /** 底部细进度条 */
    private static class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float f = 0;

        Bar(Context c) {
            super(c);
            p.setColor(0x33FFFFFF);
        }

        void setFraction(float v) {
            f = Math.max(0, Math.min(1, v));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight();
            r.set(0, 0, getWidth(), h);
            p.setShader(null);
            p.setColor(0x2EFFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            if (f <= 0) return;
            r.right = getWidth() * f;
            p.setShader(new LinearGradient(0, 0, getWidth(), 0, 0xFFFFD3AE, 0xFFFF9C7A,
                    Shader.TileMode.CLAMP));
            c.drawRoundRect(r, h / 2, h / 2, p);
            p.setShader(null);
        }
    }
}