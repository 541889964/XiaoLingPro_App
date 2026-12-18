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
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * 灵动岛（12.26.19 全新重做，Canvas 单 View 绘制）。
 * 收起：黑胶胶囊 + 专辑封面 + 歌名/逐字歌词 + 跳动声波 + 播放键 + 进度。
 * 展开：液态玻璃卡片，控制键、逐字歌词、软件内音量滑块（只调播放器，不碰系统音量）。
 * 所有点击区域由 onTouchEvent 精确命中，不再依赖嵌套 TextView marquee。
 */
public class IslandBar extends View {

    public interface Listener {
        void onPrev();
        void onToggle();
        void onNext();
        void onLock();
        void onHide();
        void onOpen();
        void onVolume(int percent);
    }

    private final float sc;
    private Listener listener;
    private String songName = "";
    private String singer = "";
    private boolean playing = false;
    private boolean lyricMode = false;
    private boolean expanded = false;
    private float morph = 0f;
    private long expandAt = 0;

    private String lyric = "";
    private long lyricBase = Long.MIN_VALUE;
    private long[] lyricSt = null;
    private long[] lyricEn = null;
    private long lineStart = 0, lineEnd = 1, posAt = 0, setAt = 0;
    private boolean timing = false;
    private long totalDur = 0, totalPos = 0;

    private int accent = 0xFFFFC49B;
    private String volumeTip = "";
    private long volumeAt = 0;
    private int appVolPct = 100;
    private Bitmap cover;
    private final Matrix coverMat = new Matrix();
    private BitmapShader coverShader;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
    private final RectF tmp = new RectF();
    private final RectF playRect = new RectF();
    private final RectF sliderRect = new RectF();
    private final RectF rPrev = new RectF(), rPlay = new RectF(), rNext = new RectF();
    private final RectF rLock = new RectF(), rHide = new RectF();
    private final Path path = new Path();

    private long animStart = 0;
    private float touchX, touchY;
    private boolean draggingSlider = false;
    private boolean moved = false;
    private int activeBtn = -1;

    public IslandBar(Context c) {
        super(c);
        float swDp = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        sc = Math.max(1f, Math.min(1.45f, swDp / 380f));
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        sp.setStrokeCap(Paint.Cap.ROUND);
        sp.setStrokeJoin(Paint.Join.ROUND);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setClickable(true);
    }

    private float d(float v) {
        return v * sc * getResources().getDisplayMetrics().density;
    }

    public void setListener(Listener l) { listener = l; }

    public void setAccent(int c) {
        accent = 0xFF000000 | (c & 0x00FFFFFF);
        invalidate();
    }

    public void setCover(Bitmap b) {
        cover = (b != null && !b.isRecycled()) ? b : null;
        if (cover != null) {
            coverShader = new BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        } else {
            coverShader = null;
        }
        invalidate();
    }

    public void setSong(String name, String singer) {
        this.songName = name == null ? "" : name;
        this.singer = singer == null ? "" : singer;
        invalidate();
    }

    public void setPlaying(boolean p) {
        playing = p;
        if (p) startTick();
        invalidate();
    }

    public void setLyricMode(boolean on) {
        lyricMode = on;
        requestLayout();
        invalidate();
    }

    public boolean isLyricMode() { return lyricMode; }

    public void setLyric(String line) { setLyric(line, 0, null); }

    public void setLyric(String line, long base, String words) {
        String s = line == null ? "" : line;
        long[] st = null, en = null;
        if (words != null && !words.isEmpty() && !s.isEmpty()) {
            long[][] w = LyricTiming.decodeWords(words, s.length());
            if (w != null) { st = w[0]; en = w[1]; }
        }
        lyric = s;
        lyricBase = st == null ? Long.MIN_VALUE : base;
        lyricSt = st;
        lyricEn = en;
        lineStart = base;
        invalidate();
    }

    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 600);
        posAt = pos;
        setAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        timing = true;
        if (isPlaying) startTick();
        invalidate();
    }

    public void setSongProgress(long pos, long dur) {
        totalPos = pos;
        totalDur = dur;
        invalidate();
    }

    public void setAppVolume(int percent) {
        appVolPct = Math.max(0, Math.min(100, percent));
        invalidate();
    }

    public void setExpanded(boolean e) {
        if (expanded == e) return;
        expanded = e;
        expandAt = SystemClock.uptimeMillis();
        requestLayout();
        startTick();
        Haptics.tick(getContext());
    }

    public boolean isExpanded() { return expanded; }

    /** 旧接口：兼容外部调用，显示音量提示（现在是软件内音量）。 */
    public void showVolume(int percent) {
        appVolPct = Math.max(0, Math.min(100, percent));
        volumeTip = "软件音量 " + appVolPct + "%";
        volumeAt = SystemClock.uptimeMillis();
        startTick();
        invalidate();
    }

    private void startTick() {
        removeCallbacks(tick);
        postDelayed(tick, 16);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            boolean should = playing || expanded || SystemClock.uptimeMillis() - expandAt < 360
                    || !volumeTip.isEmpty();
            invalidate();
            if (should) postDelayed(this, 32);
        }
    };

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int sw = getResources().getDisplayMetrics().widthPixels;
        float expW = Math.min(sw - d(20), d(340));
        float colW = Math.min(sw * 0.80f, d(230));
        int w = (int) (expanded ? expW : colW);
        int h = (int) (expanded ? d(190) : d(48));
        setMeasuredDimension(resolveSize(w, wSpec), resolveSize(h, hSpec));
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (expandAt > 0) {
            float k = Math.min(1f, (now - expandAt) / 260f);
            morph += ((expanded ? 1f : 0f) - morph) * Math.min(1f, 0.22f + k * 0.18f);
            if (Math.abs(morph - (expanded ? 1f : 0f)) < 0.002f) morph = expanded ? 1f : 0f;
        } else {
            morph = expanded ? 1f : 0f;
        }
        if (!volumeTip.isEmpty() && now - volumeAt > 1500) volumeTip = "";

        float r = h * 0.5f;
        card.set(d(2), d(2), w - d(2), h - d(2));

        // 外发光
        p.setShader(new RadialGradient(w * 0.5f, d(6), w * 0.62f,
                new int[]{withA(accent, 70), withA(accent, 22), 0x00000000},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        p.setAlpha(255);
        c.drawRoundRect(card, r, r, p);
        p.setShader(null);

        // 主体黑玻璃
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xF4141217, 0xF2080709, 0xF60D0A0E},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(card, r, r, p);
        p.setShader(null);

        // 顶部高光 + 主色描边
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, d(0.9f)));
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{withA(accent, 170), 0x30FFFFFF, withA(accent, 60)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(card, r, r, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);

        // 内部主色氛围
        c.save();
        path.reset();
        path.addRoundRect(card, r, r, Path.Direction.CW);
        c.clipPath(path);
        p.setShader(new RadialGradient(w * 0.16f, d(10), w * 0.7f,
                new int[]{withA(accent, 42), withA(accent, 10), 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);
        c.restore();

        if (morph < 0.98f) drawCollapsed(c, w, h, now, 1f - morph);
        if (morph > 0.02f) drawExpanded(c, w, h, now, morph);
    }

    private void drawCollapsed(Canvas c, int w, int h, long now, float alpha) {
        float cy = h * 0.5f;
        float discR = d(16);
        float cx = d(16) + discR;
        drawDisc(c, cx, cy, discR, now, alpha);

        // 声波
        float waveX = cx + discR + d(12);
        float waveW = d(15);
        drawWave(c, waveX, cy, waveD(), waveW, alpha);

        // 播放键（右侧圆形）
        float pr = d(15);
        playRect.set(w - d(14) - pr * 2, cy - pr, w - d(14), cy + pr);
        p.setColor(withA(accent, (int) (44 * alpha)));
        c.drawCircle(playRect.centerX(), playRect.centerY(), pr, p);
        drawPlayPause(c, playRect.centerX(), playRect.centerY(), d(6.5f), alpha);

        // 文本区
        float left = waveX + waveW + d(10);
        float right = playRect.left - d(8);
        float avail = Math.max(0, right - left);
        if (avail <= 4) return;
        if (volumeTip.isEmpty() && lyricMode && !lyric.isEmpty()) {
            drawKaraokeLine(c, lyric, left, cy + d(1), avail, d(13.5f), now, alpha, true);
        } else if (!volumeTip.isEmpty()) {
            tp.setTextSize(d(13f));
            tp.setColor(withA(0xFFFFFFFF, (int) (alpha * 240)));
            tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            c.drawText(ellipsize(tp, volumeTip, avail), left, cy + tp.getTextSize() * 0.36f, tp);
        } else {
            String title = songName.isEmpty() ? "小灵 Pro" : songName;
            tp.setTextSize(d(13.2f));
            tp.setColor(withA(0xFFFFFFFF, (int) (alpha * 245)));
            tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            c.drawText(ellipsize(tp, title, avail), left, cy + d(0.5f), tp);
            if (!singer.isEmpty()) {
                tp.setTextSize(d(9.2f));
                tp.setAlpha((int) (alpha * 150));
                c.drawText(ellipsize(tp, singer, avail), left, cy + d(13f), tp);
            }
        }

        // 底部整首/句进度线
        float f = timing ? progress() : (totalDur > 0 ? totalPos / (float) totalDur : 0f);
        f = clamp(f, 0f, 1f);
        float by = h - d(7f);
        float bl = cx - discR + d(2);
        float br = playRect.left - d(10);
        p.setColor(withA(0xFFFFFF, (int) (26 * alpha)));
        c.drawRoundRect(new RectF(bl, by, br, by + d(1.3f)), d(1f), d(1f), p);
        if (f > 0.005f) {
            p.setShader(new LinearGradient(bl, 0, br, 0,
                    withA(accent, 170), withA(mix(accent, 0xFFFFFF, 0.45f), 255), Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(bl, by, bl + (br - bl) * f, by + d(1.3f)), d(1f), d(1f), p);
            p.setShader(null);
        }
    }

    private float waveD() { return d(15f); }

    private void drawExpanded(Canvas c, int w, int h, long now, float m) {
        float a = clamp((m - 0.1f) / 0.8f, 0f, 1f);
        float pad = d(17);

        // 顶部：大唱片 + 歌名/歌手 + 声波
        float discR = d(25);
        float dcx = pad + discR, dcy = pad + discR + d(2);
        drawDisc(c, dcx, dcy, discR, now, a);

        float tx = dcx + discR + d(13);
        float right = w - pad - d(18);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setTextSize(d(15.5f));
        tp.setColor(withA(0xFFFFFFFF, (int) (245 * a)));
        c.drawText(ellipsize(tp, songName.isEmpty() ? "小灵 Pro" : songName, right - tx),
                tx, dcy - d(2), tp);
        tp.setTextSize(d(10.5f));
        tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tp.setColor(withA(0xFFFFFFFF, (int) (150 * a)));
        c.drawText(ellipsize(tp, singer.isEmpty() ? "小灵 Pro · 正在播放" : singer, right - tx),
                tx, dcy + d(15), tp);

        drawWave(c, right - d(4), dcy, d(16), d(16), a);

        // 歌词/提示行
        float ly = d(94);
        if (!volumeTip.isEmpty()) {
            tp.setTextSize(d(12.5f));
            tp.setColor(withA(0xFFFFFFFF, (int) (235 * a)));
            c.drawText(ellipsize(tp, volumeTip, w - pad * 2), pad, ly, tp);
        } else if (!lyric.isEmpty() && lyricMode) {
            drawKaraokeLine(c, lyric, pad, ly, w - pad * 2, d(16f), now, a, false);
        } else {
            tp.setTextSize(d(12.5f));
            tp.setColor(withA(0xFFFFFFFF, (int) (110 * a)));
            c.drawText(ellipsize(tp, "逐字歌词已关闭 · 点悬浮歌词可开启", w - pad * 2),
                    pad, ly, tp);
        }

        // 控制键
        float btnY = d(122);
        float bw = d(34), gap = (w - pad * 2 - bw * 5) / 4f;
        rPrev.set(pad, btnY - bw / 2, pad + bw, btnY + bw / 2);
        rPlay.set(rPrev.right + gap, btnY - bw / 2, rPrev.right + gap + bw, btnY + bw / 2);
        rNext.set(rPlay.right + gap, btnY - bw / 2, rPlay.right + gap + bw, btnY + bw / 2);
        rLock.set(rNext.right + gap, btnY - bw / 2, rNext.right + gap + bw, btnY + bw / 2);
        rHide.set(rLock.right + gap, btnY - bw / 2, rLock.right + gap + bw, btnY + bw / 2);

        drawCtlBg(c, rPrev, a);
        drawCtlBg(c, rPlay, a);
        drawCtlBg(c, rNext, a);
        drawCtlBg(c, rLock, a);
        drawCtlBg(c, rHide, a);

        drawPrev(c, rPrev.centerX(), rPrev.centerY(), d(6), a);
        p.setColor(withA(accent, (int) (44 * a)));
        c.drawCircle(rPlay.centerX(), rPlay.centerY(), d(16), p);
        drawPlayPause(c, rPlay.centerX(), rPlay.centerY(), d(7), a);
        drawNext(c, rNext.centerX(), rNext.centerY(), d(6), a);
        drawLock(c, rLock.centerX(), rLock.centerY(), d(6), a);
        drawClose(c, rHide.centerX(), rHide.centerY(), d(5.5f), a);

        // 音量滑块（只调软件内歌曲音量）
        float vy = d(163);
        float sx = pad + d(18), sr = w - pad - d(38);
        drawSpeaker(c, pad + d(5), vy, d(6.5f), a);
        sliderRect.set(sx, vy - d(12), sr, vy + d(12));
        float f = appVolPct / 100f;
        p.setColor(withA(0xFFFFFF, (int) (32 * a)));
        c.drawRoundRect(new RectF(sx, vy - d(1.6f), sr, vy + d(1.6f)), d(2), d(2), p);
        if (f > 0.01f) {
            p.setShader(new LinearGradient(sx, 0, sr, 0,
                    withA(accent, (int) (190 * a)), withA(mix(accent, 0xFFFFFF, 0.45f), (int) (255 * a)),
                    Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(sx, vy - d(1.6f), sx + (sr - sx) * f, vy + d(1.6f)),
                    d(2), d(2), p);
            p.setShader(null);
        }
        float kx = sx + (sr - sx) * f;
        p.setColor(withA(0xFFFFFF, (int) (245 * a)));
        c.drawCircle(kx, vy, d(5.2f), p);
        p.setColor(withA(accent, (int) (255 * a)));
        c.drawCircle(kx, vy, d(2.2f), p);
        tp.setTextSize(d(10.5f));
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setColor(withA(0xFFFFFFFF, (int) (170 * a)));
        c.drawText(appVolPct + "%", w - pad - d(30), vy + d(3.8f), tp);
    }

    private void drawCtlBg(Canvas c, RectF r, float a) {
        p.setColor(withA(0xFFFFFF, (int) (16 * a)));
        c.drawRoundRect(r, d(12), d(12), p);
        p.setColor(withA(0xFFFFFF, (int) (26 * a)));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(d(0.8f));
        c.drawRoundRect(r, d(12), d(12), p);
        p.setStyle(Paint.Style.FILL);
    }

    // ==================== 小图标 ====================

    private void drawDisc(Canvas c, float cx, float cy, float r, long now, float a) {
        int save = c.save();
        c.clipPath(pathResetting(cx, cy, r));
        if (coverShader != null && cover != null) {
            float scale = (r * 2f) / Math.min(cover.getWidth(), cover.getHeight());
            coverMat.reset();
            coverMat.setScale(scale, scale);
            coverMat.postTranslate(cx - cover.getWidth() * scale * 0.5f,
                    cy - cover.getHeight() * scale * 0.5f);
            // 播放时缓慢旋转
            if (playing) {
                float deg = (now % 16000L) * 360f / 16000f;
                coverMat.postRotate(deg, cx, cy);
            }
            coverShader.setLocalMatrix(coverMat);
            p.setShader(coverShader);
            p.setAlpha((int) (255 * a));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            p.setAlpha(255);
        } else {
            p.setShader(new RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.4f,
                    new int[]{mix(accent, 0xFFFFFF, 0.35f), accent, mix(accent, 0x000000, 0.55f)},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            p.setAlpha((int) (255 * a));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            p.setAlpha(255);
            // 小鲸尾/音符感：两段弧
            sp.setColor(withA(0xFFFFFF, (int) (220 * a)));
            sp.setStyle(Paint.Style.STROKE);
            sp.setStrokeWidth(Math.max(d(1.2f), r * 0.12f));
            c.drawArc(new RectF(cx - r * 0.48f, cy - r * 0.46f, cx + r * 0.24f, cy + r * 0.26f),
                    200, 150, false, sp);
            sp.setStyle(Paint.Style.FILL);
        }
        c.restoreToCount(save);
        // 外圈细环 + 高光
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(d(1f), r * 0.09f));
        p.setColor(withA(0xFFFFFF, (int) (70 * a)));
        c.drawCircle(cx, cy, r - p.getStrokeWidth() * 0.5f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(withA(0xFFFFFF, (int) (115 * a)));
        c.drawCircle(cx, cy, Math.max(d(1.8f), r * 0.13f), p);
        p.setColor(withA(0x000000, 0));
    }

    private Path pathResetting(float cx, float cy, float r) {
        path.reset();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        return path;
    }

    private void drawWave(Canvas c, float x, float cy, float h, float w, float a) {
        float barW = w * 0.18f;
        float gap = (w - barW * 4) / 3f;
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < 4; i++) {
            float ph = (t % 1200) / 1200f * (float) Math.PI * 2f + i * 1.25f;
            float amp = playing ? (0.28f + 0.72f * Math.abs((float) Math.sin(ph))) : 0.22f;
            float bh = h * amp;
            float lx = x + i * (barW + gap);
            p.setColor(withA(mix(accent, 0xFFFFFF, 0.25f), (int) (235 * a)));
            c.drawRoundRect(new RectF(lx, cy - bh * 0.5f, lx + barW, cy + bh * 0.5f),
                    barW * 0.5f, barW * 0.5f, p);
        }
    }

    private void drawPlayPause(Canvas c, float cx, float cy, float s, float a) {
        p.setColor(withA(0xFFFFFFFF, (int) (245 * a)));
        if (playing) {
            float bw = s * 0.42f;
            c.drawRoundRect(new RectF(cx - s * 0.62f, cy - s * 0.82f, cx - s * 0.62f + bw, cy + s * 0.82f),
                    bw * 0.25f, bw * 0.25f, p);
            c.drawRoundRect(new RectF(cx + s * 0.62f - bw, cy - s * 0.82f, cx + s * 0.62f, cy + s * 0.82f),
                    bw * 0.25f, bw * 0.25f, p);
        } else {
            path.reset();
            path.moveTo(cx - s * 0.55f, cy - s * 0.88f);
            path.lineTo(cx + s * 0.88f, cy);
            path.lineTo(cx - s * 0.55f, cy + s * 0.88f);
            path.close();
            c.drawPath(path, p);
        }
    }

    private void drawPrev(Canvas c, float cx, float cy, float s, float a) {
        p.setColor(withA(0xFFFFFFFF, (int) (225 * a)));
        for (int i = 0; i < 2; i++) {
            float ox = cx - s * 0.95f + i * s * 0.85f;
            path.reset();
            path.moveTo(ox + s * 0.7f, cy - s * 0.85f);
            path.lineTo(ox - s * 0.45f, cy);
            path.lineTo(ox + s * 0.7f, cy + s * 0.85f);
            path.close();
            c.drawPath(path, p);
        }
        c.drawRoundRect(new RectF(cx + s * 0.78f, cy - s * 0.85f, cx + s * 1.05f, cy + s * 0.85f),
                s * 0.1f, s * 0.1f, p);
    }

    private void drawNext(Canvas c, float cx, float cy, float s, float a) {
        p.setColor(withA(0xFFFFFFFF, (int) (225 * a)));
        for (int i = 0; i < 2; i++) {
            float ox = cx - s * 0.05f + i * s * 0.85f;
            path.reset();
            path.moveTo(ox - s * 0.7f, cy - s * 0.85f);
            path.lineTo(ox + s * 0.45f, cy);
            path.lineTo(ox - s * 0.7f, cy + s * 0.85f);
            path.close();
            c.drawPath(path, p);
        }
        c.drawRoundRect(new RectF(cx - s * 1.08f, cy - s * 0.85f, cx - s * 0.81f, cy + s * 0.85f),
                s * 0.1f, s * 0.1f, p);
    }

    private void drawLock(Canvas c, float cx, float cy, float s, float a) {
        p.setColor(withA(0xFFFFFFFF, (int) (225 * a)));
        c.drawRoundRect(new RectF(cx - s * 0.78f, cy - s * 0.05f, cx + s * 0.78f, cy + s * 0.95f),
                s * 0.22f, s * 0.22f, p);
        sp.setColor(withA(0xFFFFFFFF, (int) (225 * a)));
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(s * 0.32f);
        c.drawArc(new RectF(cx - s * 0.55f, cy - s * 0.95f, cx + s * 0.55f, cy + s * 0.25f),
                180, 180, false, sp);
        sp.setStyle(Paint.Style.FILL);
    }

    private void drawClose(Canvas c, float cx, float cy, float s, float a) {
        sp.setColor(withA(0xFFFFFFFF, (int) (225 * a)));
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(s * 0.42f);
        c.drawLine(cx - s * 0.7f, cy - s * 0.7f, cx + s * 0.7f, cy + s * 0.7f, sp);
        c.drawLine(cx + s * 0.7f, cy - s * 0.7f, cx - s * 0.7f, cy + s * 0.7f, sp);
        sp.setStyle(Paint.Style.FILL);
    }

    private void drawSpeaker(Canvas c, float cx, float cy, float s, float a) {
        p.setColor(withA(0xFFFFFFFF, (int) (200 * a)));
        path.reset();
        path.moveTo(cx - s * 0.95f, cy - s * 0.35f);
        path.lineTo(cx - s * 0.35f, cy - s * 0.35f);
        path.lineTo(cx + s * 0.35f, cy - s * 0.95f);
        path.lineTo(cx + s * 0.35f, cy + s * 0.95f);
        path.lineTo(cx - s * 0.35f, cy + s * 0.35f);
        path.lineTo(cx - s * 0.95f, cy + s * 0.35f);
        path.close();
        c.drawPath(path, p);
        sp.setColor(withA(0xFFFFFFFF, (int) (190 * a)));
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(s * 0.28f);
        c.drawArc(new RectF(cx + s * 0.15f, cy - s * 0.75f, cx + s * 1.5f, cy + s * 0.75f),
                -50, 100, false, sp);
        sp.setStyle(Paint.Style.FILL);
    }

    // ==================== 逐字歌词 ====================

    private void drawKaraokeLine(Canvas c, String text, float left, float baseline, float maxW,
                                 float sizePx, long now, float alpha, boolean compact) {
        tp.setTextSize(sizePx);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setColor(withA(0xFFFFFFFF, (int) (110 * alpha)));
        // 超长时用滚动窗口，保留当前唱到的字在可见区
        float fullW = tp.measureText(text);
        float scroll = 0f;
        if (fullW > maxW) {
            float prog = currentProgress(now);
            scroll = (fullW - maxW) * clamp(prog, 0f, 1f);
            scroll = Math.min(fullW - maxW, Math.max(0, scroll));
        }
        c.save();
        c.clipRect(left, baseline - sizePx * 1.25f, left + maxW, baseline + sizePx * 0.45f);
        float x0 = left - scroll;

        // 完整文字（暗）
        c.drawText(text, x0, baseline, tp);

        // 已唱部分：逐字累计宽度，当前字内平滑扫光
        long t = now;
        int n = text.length();
        float litW = 0f;
        int active = -1;
        if (lyricSt != null && lyricBase != Long.MIN_VALUE && lyricSt.length == n) {
            float[] widths = new float[n];
            for (int i = 0; i < n; i++) widths[i] = tp.measureText(text, i, i + 1);
            float acc = 0f;
            for (int i = 0; i < n; i++) {
                long cs = lyricBase + lyricSt[i];
                long ce = Math.max(cs + 30, lyricBase + (lyricEn != null && lyricEn.length == n ? lyricEn[i] : lyricSt[i] + 220));
                if (t >= cs) {
                    float q = clamp((t - cs) / (float) Math.max(1, ce - cs), 0f, 1f);
                    litW = acc + widths[i] * q;
                    if (q < 1f) active = i;
                    else active = i;
                } else break;
                acc += widths[i];
            }
        } else {
            float prog = currentProgress(now);
            litW = (fullW) * clamp(prog, 0f, 1f);
        }
        if (litW > 0.2f) {
            tp.setShader(new LinearGradient(x0, 0, x0 + fullW, 0,
                    mix(accent, 0xFFFFFF, 0.25f), mix(accent, 0xFFFFFF, 0.75f),
                    Shader.TileMode.CLAMP));
            tp.setColor(withA(mix(accent, 0xFFFFFF, 0.55f), (int) (255 * alpha)));
            int save = c.save();
            c.clipRect(x0, baseline - sizePx * 1.35f, x0 + litW, baseline + sizePx * 0.5f);
            c.drawText(text, x0, baseline, tp);
            c.restoreToCount(save);
            tp.setShader(null);
        }

        // 当前字轻跳 + 主色光晕，让「一个字跳到下一个字」更明确
        if (active >= 0 && active < n) {
            String ch = text.substring(active, active + 1);
            float bx = x0 + tp.measureText(text, 0, active);
            float cw = tp.measureText(ch);
            long cs = lyricBase + lyricSt[active];
            long ce = Math.max(cs + 30, lyricBase + (lyricEn != null ? lyricEn[active] : lyricSt[active] + 220));
            float q = clamp((t - cs) / (float) Math.max(1, ce - cs), 0f, 1f);
            float pop = (float) Math.sin(Math.PI * q);
            float lift = (compact ? sizePx * 0.05f : sizePx * 0.14f) * pop;
            float sc = 1f + 0.10f * pop;
            p.setShader(new RadialGradient(bx + cw / 2f, baseline - sizePx * 0.35f, sizePx * 1.1f,
                    new int[]{withA(accent, (int) (120 * alpha * (0.4f + 0.6f * pop))), 0x00000000},
                    null, Shader.TileMode.CLAMP));
            c.drawCircle(bx + cw / 2f, baseline - sizePx * 0.35f, sizePx * 1.1f, p);
            p.setShader(null);
            int save = c.save();
            c.translate(bx + cw / 2f, baseline - sizePx * 0.3f - lift);
            c.scale(sc, sc);
            c.translate(-(bx + cw / 2f), -(baseline - sizePx * 0.3f));
            tp.setShader(null);
            tp.setColor(withA(mix(accent, 0xFFFFFF, 0.65f), (int) (255 * alpha)));
            c.drawText(ch, bx, baseline, tp);
            c.restoreToCount(save);
        }
        c.restore();
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setShader(null);
    }

    private long lyricNow() {
        return posAt + (playing ? SystemClock.uptimeMillis() - setAt : 0);
    }

    private float currentProgress(long now) {
        if (timing) {
            long n = lyricNow();
            return clamp((n - lineStart) / (float) Math.max(1, lineEnd - lineStart), 0f, 1f);
        }
        if (lyricSt != null && lyricBase != Long.MIN_VALUE && lyricEn != null && lyricEn.length > 0) {
            long n = lyricNow() - lyricBase;
            long end = lyricEn[lyricEn.length - 1];
            return clamp(n / (float) Math.max(1, end), 0f, 1f);
        }
        return 0f;
    }

    private float progress() {
        if (!timing) return 0f;
        long n = posAt + (playing ? SystemClock.uptimeMillis() - setAt : 0);
        return clamp((n - lineStart) / (float) Math.max(1, lineEnd - lineStart), 0f, 1f);
    }

    // ==================== 触摸 ====================

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchX = x; touchY = y; moved = false; activeBtn = -1;
                draggingSlider = false;
                if (expanded && morph > 0.5f && sliderRect.contains(x, y)) {
                    draggingSlider = true;
                    applySlider(x);
                    return true;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (draggingSlider) {
                    applySlider(x);
                    return true;
                }
                if (Math.abs(x - touchX) > d(8) || Math.abs(y - touchY) > d(8)) moved = true;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (draggingSlider) {
                    draggingSlider = false;
                    if (listener != null) listener.onVolume(appVolPct);
                    return true;
                }
                if (!moved && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    handleTap(x, y);
                }
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void applySlider(float x) {
        float pad = d(17);
        float sx = pad + d(18), sr = getWidth() - pad - d(38);
        float f = clamp((x - sx) / Math.max(1f, sr - sx), 0f, 1f);
        int pct = Math.round(f * 100f);
        if (pct != appVolPct) {
            appVolPct = pct;
            if (listener != null) listener.onVolume(pct);
            invalidate();
        }
    }

    private void handleTap(float x, float y) {
        if (listener == null) return;
        if (!expanded) {
            if (playRect.contains(x, y)) {
                Haptics.tick(getContext());
                listener.onToggle();
            } else {
                setExpanded(true);
                listener.onOpen();
            }
            return;
        }
        if (rPrev.contains(x, y)) { Haptics.tick(getContext()); listener.onPrev(); return; }
        if (rPlay.contains(x, y)) { Haptics.tick(getContext()); listener.onToggle(); return; }
        if (rNext.contains(x, y)) { Haptics.tick(getContext()); listener.onNext(); return; }
        if (rLock.contains(x, y)) { Haptics.tick(getContext()); listener.onLock(); return; }
        if (rHide.contains(x, y)) { Haptics.tick(getContext()); listener.onHide(); return; }
        // 点顶部/空白收起
        if (y < d(90)) {
            setExpanded(false);
        } else if (listener != null) {
            listener.onOpen();
        }
    }

    private String ellipsize(Paint paint, String s, float maxW) {
        if (s == null) return "";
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

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int mix(int a, int b, float t) {
        t = clamp(t, 0f, 1f);
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }
}
