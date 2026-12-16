package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 灵动岛（第三次重做）。
 *
 * 上一版只是个「黑色药丸 + 一行字」，在平板上小得像块补丁。
 * 这一版把它当成一个真正的小播放器来做：
 *
 * 收起：唱片环 + 歌名/歌手（或逐字歌词）+ 跳动波形 + 播放键 + 底部细进度
 * 展开：唱片 + 歌名 + 歌手 + 上一首/播放/下一首 + 锁定/收起
 * 调音量：临时整条换成「音量 70%」，带一圈进度
 *
 * 宽度跟着内容长，但封顶（手机 320dp / 平板 380dp），不会横穿整个屏幕。
 */
public class IslandBar extends LinearLayout {

    public interface Listener {
        void onPrev();

        void onToggle();

        void onNext();

        void onLock();

        void onHide();

        void onOpen();
    }

    private final TextView tvMain;
    private final TextView tvSub;
    private final TextView tvState;
    private final ImageView ivPlay;
    private final LinearLayout rowCtrl;
    private final Disc disc;
    private final Wave wave;
    private final Line line;

    /** 平板/低密度屏上 12.5sp 真的只有指甲盖那么大，这里整体放大 */
    private final float sc;

    private Listener listener;
    private String songName = "";
    private String singer = "";
    private boolean playing = false;
    private boolean lyricMode = false;
    private boolean expanded = false;

    private String lyric = "";
    private long lyricBase = Long.MIN_VALUE;
    private long[] lyricSt = null;
    private long[] lyricEn = null;
    private long lineStart, lineEnd, posAt, setAt;
    private boolean timing = false;
    private long totalDur = 0;
    private long totalPos = 0;

    private int accent = 0xFFFFC49B;
    private String volumeTip = "";
    private boolean ticking = false;
    private long volumeAt = 0;

    private final Runnable beat = new Runnable() {
        @Override
        public void run() {
            if (!playing) {
                ticking = false;
                wave.setActive(false);
                return;
            }
            wave.setActive(true);
            refresh();
            postDelayed(this, 120);
        }
    };

    private int d(float v) {
        return Math.round(Icons.dp(getContext(), v) * sc);
    }

    public IslandBar(Context c) {
        super(c);
        float swDp = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        sc = Math.max(1f, Math.min(1.45f, swDp / 380f));
        setOrientation(VERTICAL);
        int padH = d(13);
        int padV = d(7);
        setPadding(padH, padV, padH, padV);
        setBackground(pill());
        setClipToOutline(false);

        // ---- 收起态一行 ----
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        disc = new Disc(c);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                d(22), d(22));
        row.addView(disc, dlp);

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = d(9);
        row.addView(texts, tlp);

        tvMain = new TextView(c);
        tvMain.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * sc);
        tvMain.setTextColor(0xF2FFFFFF);
        tvMain.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvMain.setSingleLine(true);
        tvMain.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        tvMain.setMarqueeRepeatLimit(-1);
        tvMain.setSelected(true);
        tvMain.setIncludeFontPadding(false);
        texts.addView(tvMain);

        tvSub = new TextView(c);
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f * sc);
        tvSub.setTextColor(0x8CFFFFFF);
        tvSub.setSingleLine(true);
        tvSub.setIncludeFontPadding(false);
        tvSub.setVisibility(GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = d(1);
        texts.addView(tvSub, slp);

        wave = new Wave(c);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                d(15), d(15));
        wlp.leftMargin = d(6);
        row.addView(wave, wlp);

        ivPlay = new ImageView(c);
        Icons.set(ivPlay, "pause", 0xF2FFFFFF);
        ivPlay.setPadding(d(4), d(4), d(4), d(4));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(d(24), d(24));
        plp.leftMargin = d(4);
        row.addView(ivPlay, plp);

        addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- 底部细进度 ----
        line = new Line(c);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, d(1.6f));
        llp.topMargin = d(6);
        addView(line, llp);

        // ---- 展开态控制 ----
        rowCtrl = new LinearLayout(c);
        rowCtrl.setOrientation(HORIZONTAL);
        rowCtrl.setGravity(Gravity.CENTER);
        rowCtrl.setVisibility(GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = d(8);
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        addView(rowCtrl, clp);

        rowCtrl.addView(btn(c, "prev"));
        rowCtrl.addView(btn(c, "play"));
        rowCtrl.addView(btn(c, "next"));
        rowCtrl.addView(btn(c, "lock"));
        rowCtrl.addView(btn(c, "close"));

        tvState = new TextView(c);
        tvState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f * sc);
        tvState.setTextColor(0x99FFFFFF);
        tvState.setSingleLine(true);
        tvState.setVisibility(GONE);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stlp.gravity = Gravity.CENTER_HORIZONTAL;
        stlp.topMargin = d(4);
        addView(tvState, stlp);

        row.setOnClickListener(v -> {
            if (expanded) {
                setExpanded(false);
            } else {
                setExpanded(true);
                if (listener != null) listener.onOpen();
            }
        });
        ivPlay.setOnClickListener(v -> {
            if (listener != null) listener.onToggle();
        });
        tvMain.setOnClickListener(v -> row.performClick());
        tvSub.setOnClickListener(v -> row.performClick());

        fitWidth();
        refresh();
        wave.setActive(false);
    }

    /** 平板上一屏能放下，岛不该横穿整个桌面 */
    private void fitWidth() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int capDp = Adaptive.isTablet(getContext()) ? 380 : 320;
        int cap = Math.min(Icons.dp(getContext(), capDp), (int) (sw * 0.72f));
        tvMain.setMaxWidth((int) (cap * 0.62f));
        setMinimumWidth(Icons.dp(getContext(), 168));
    }

    private GradientDrawable pill() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF50C0C0E, 0xF2070708});
        g.setCornerRadius(Icons.dp(getContext(), 24));
        g.setStroke(Icons.dp(getContext(), 0.8f), 0x26FFFFFF);
        return g;
    }

    private LinearLayout.LayoutParams lp(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Icons.dp(c, 34), Icons.dp(c, 34));
        lp.leftMargin = Icons.dp(c, 3);
        lp.rightMargin = Icons.dp(c, 3);
        return lp;
    }

    private ImageView btn(Context c, String icon) {
        ImageView iv = new ImageView(c);
        Icons.set(iv, icon, 0xE6FFFFFF);
        iv.setPadding(Icons.dp(c, 8), Icons.dp(c, 8), Icons.dp(c, 8), Icons.dp(c, 8));
        iv.setOnClickListener(v -> {
            if (listener == null) return;
            switch (icon) {
                case "prev":
                    listener.onPrev();
                    break;
                case "play":
                    listener.onToggle();
                    break;
                case "next":
                    listener.onNext();
                    break;
                case "lock":
                    listener.onLock();
                    break;
                default:
                    listener.onHide();
                    break;
            }
        });
        Icons.press(iv);
        return iv;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setAccent(int c) {
        accent = c;
        disc.setAccent(c);
        wave.setAccent(c);
        line.setAccent(c);
        refresh();
    }

    public void setSong(String name, String singer) {
        this.songName = name == null ? "" : name;
        this.singer = singer == null ? "" : singer;
        refresh();
    }

    public void setPlaying(boolean p) {
        playing = p;
        wave.setActive(p);
        if (p && !ticking) {
            ticking = true;
            postDelayed(beat, 120);
        }
        refresh();
    }

    public void setLyricMode(boolean on) {
        lyricMode = on;
        refresh();
    }

    public boolean isLyricMode() {
        return lyricMode;
    }

    public void setLyric(String line) {
        setLyric(line, 0, null);
    }

    /** 与 Folia / 悬浮歌词卡片同源：用真实逐字时间点亮，而不是按整句均分冒估 */
    public void setLyric(String line, long base, String words) {
        String s = line == null ? "" : line;
        long[] st = null;
        long[] en = null;
        if (words != null && !words.isEmpty() && !s.isEmpty()) {
            long[][] w = LyricTiming.decodeWords(words, s.length());
            if (w != null) {
                st = w[0];
                en = w[1];
            }
        }
        boolean changed = !s.equals(lyric);
        lyric = s;
        lyricBase = st == null ? Long.MIN_VALUE : base;
        lyricSt = st;
        lyricEn = en;
        refresh();
        if (changed) {
            // 换句轻推一下
            tvMain.setAlpha(0.45f);
            tvMain.setTranslationY(Icons.dp(getContext(), 3));
            tvMain.animate().alpha(1f).translationY(0).setDuration(160)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 800);
        posAt = pos;
        setAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        timing = true;
        refresh();
        if (playing && !ticking) {
            ticking = true;
            postDelayed(beat, 120);
        }
    }

    /** 整首进度：展开态用来画那条长条 */
    public void setSongProgress(long pos, long dur) {
        totalPos = pos;
        totalDur = dur;
        line.setSong(pos, dur);
    }

    public void setExpanded(boolean e) {
        if (expanded == e) return;
        expanded = e;
        rowCtrl.setVisibility(e ? VISIBLE : GONE);
        tvSub.setVisibility(e && !singer.isEmpty() ? VISIBLE : GONE);
        animate().cancel();
        setPivotY(0f);
        setScaleX(0.96f);
        setScaleY(0.96f);
        animate().scaleX(1f).scaleY(1f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator()).start();
        Haptics.tick(getContext());
    }

    public boolean isExpanded() {
        return expanded;
    }

    public void showVolume(int percent) {
        volumeTip = "音量 " + percent + "%";
        volumeAt = SystemClock.uptimeMillis();
        tvState.setVisibility(VISIBLE);
        tvState.setText(volumeTip);
        line.setFraction(Math.max(0f, Math.min(1f, percent / 100f)));
        postDelayed(() -> {
            if (SystemClock.uptimeMillis() - volumeAt >= 1600) {
                volumeTip = "";
                tvState.setVisibility(GONE);
                refresh();
            }
        }, 1700);
    }

    private static int mixAccent(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    private float progress() {
        if (!timing) return 0f;
        long n = posAt + (playing ? SystemClock.uptimeMillis() - setAt : 0);
        if (n <= lineStart) return 0f;
        if (n >= lineEnd) return 1f;
        return (n - lineStart) / (float) Math.max(1, lineEnd - lineStart);
    }

    private void refresh() {
        Icons.set(ivPlay, playing ? "pause" : "play", 0xF2FFFFFF);
        if (!volumeTip.isEmpty()) return;

        if (lyricMode && !lyric.isEmpty()) {
            long n = posAt + (playing ? SystemClock.uptimeMillis() - setAt : 0);
            int lit;
            if (lyricSt != null && lyricBase != Long.MIN_VALUE) {
                lit = 0;
                int lim = Math.min(lyricSt.length, lyric.length());
                for (int i = 0; i < lim; i++) {
                    if (n >= lyricBase + lyricSt[i]) lit = i + 1;
                    else break;
                }
            } else {
                lit = (int) Math.floor(progress() * lyric.length());
            }
            SpannableStringBuilder sb = new SpannableStringBuilder(lyric);
            int bright = mixAccent(accent, 0xFFFFFFFF, 0.35f);
            for (int i = 0; i < lyric.length(); i++) {
                int col = i < lit ? bright : 0x99FFFFFF;
                sb.setSpan(new ForegroundColorSpan(col), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            tvMain.setText(sb);
            tvSub.setVisibility(expanded && !singer.isEmpty() ? VISIBLE : GONE);
        } else {
            tvMain.setText(songName.isEmpty() ? "小灵 Pro" : songName);
            boolean showSinger = expanded || songName.isEmpty();
            tvSub.setVisibility(showSinger && !singer.isEmpty() ? VISIBLE : GONE);
        }
        if (!singer.isEmpty()) tvSub.setText(singer);
        line.setFraction(timing ? progress() : 0f);
        disc.setPlaying(playing);
    }

    // ==================== 小部件 ====================

    /** 唱片：两圈细环 + 中心点，播放时慢转 */
    private static class Disc extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int accent = 0xFFFFC49B;
        private float turn = 0;
        private boolean playing = false;
        private long last;

        Disc(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
        }

        void setAccent(int c) {
            accent = c;
            invalidate();
        }

        void setPlaying(boolean on) {
            if (on == playing) return;
            playing = on;
            if (on) {
                last = SystemClock.uptimeMillis();
                postInvalidateOnAnimation();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float r = Math.min(w, h) / 2f;
            float cx = w / 2f, cy = h / 2f;

            p.setShader(new android.graphics.RadialGradient(cx, cy, r,
                    (accent & 0x00FFFFFF) | 0x33000000, 0x00000000, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, r * 0.12f));
            p.setColor((accent & 0x00FFFFFF) | 0xBB000000);
            c.drawCircle(cx, cy, r * 0.72f, p);

            // 转起来的那一小段弧
            p.setColor((accent & 0x00FFFFFF) | 0xFF000000);
            p.setStrokeCap(Paint.Cap.ROUND);
            RectF box = new RectF(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f);
            c.drawArc(box, turn, playing ? 84 : 40, false, p);

            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(cx, cy, r * 0.16f, p);

            if (playing) {
                long now = SystemClock.uptimeMillis();
                turn += (now - last) * 0.08f;
                last = now;
                postInvalidateOnAnimation();
            }
        }
    }

    /** 三根跳动柱：只有真在播才动 */
    private static class Wave extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int accent = 0xFFFFC49B;
        private boolean active;
        private float phase;

        Wave(Context c) {
            super(c);
        }

        void setAccent(int c) {
            accent = c;
            invalidate();
        }

        void setActive(boolean a) {
            active = a;
            if (a) postInvalidateOnAnimation();
            else invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float barW = Math.max(2f, w * 0.16f);
            float gap = (w - barW * 3) / 2f;
            p.setColor((accent & 0x00FFFFFF) | 0xEE000000);
            for (int i = 0; i < 3; i++) {
                float ph = phase + i * 1.7f;
                float amp = active ? (0.35f + 0.65f * Math.abs((float) Math.sin(ph))) : 0.22f;
                float bh = h * amp;
                float left = i * (barW + gap);
                float top = (h - bh) / 2f;
                c.drawRoundRect(left, top, left + barW, top + bh, barW / 2, barW / 2, p);
            }
            if (active) {
                phase += 0.16f;
                postInvalidateOnAnimation();
            }
        }
    }

    /** 底部细线：句内进度；展开时按整首进度铺满 */
    private static class Line extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int accent = 0xFFFFC49B;
        private float f = 0;

        Line(Context c) {
            super(c);
        }

        void setAccent(int c) {
            accent = c;
            invalidate();
        }

        void setFraction(float v) {
            f = Math.max(0f, Math.min(1f, v));
            invalidate();
        }

        void setSong(long pos, long dur) {
            setFraction(dur <= 0 ? 0 : pos / (float) dur);
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight();
            float fill = f;
            r.set(0, 0, getWidth(), h);
            p.setShader(null);
            p.setColor(0x1FFFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            if (fill <= 0) return;
            r.right = getWidth() * fill;
            p.setShader(new LinearGradient(0, 0, getWidth(), 0,
                    (accent & 0x00FFFFFF) | 0x88000000,
                    (accent & 0x00FFFFFF) | 0xFF000000, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, h / 2, h / 2, p);
            p.setShader(null);
        }
    }
}