package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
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
import android.view.MotionEvent;
import android.view.View;

/**
 * 灵动岛（12.26.23 全新重做，Canvas 单 View 绘制）。
 * 收起：深海玻璃胶囊 + 旋转封面唱片 + 逐字歌词 + 播放键 + 进度线。
 * 展开：液态玻璃控制卡，封面信息 / 逐字歌词 / 可拖动歌曲进度 / 控制键 / 软件内音量滑块。
 * 修复：尺寸硬跳、收起态歌词被截得只剩 6 个字、展开态按钮命中区陈旧、滑块每移动一次就发一次 service、
 * 自动收起定时器不取消、锁定图标不随状态变化等问题。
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
        void onSeek(long posMs);
    }

    public static final int DEFAULT_ACCENT = 0xFF8AD8FF;
    private static final long MORPH_MS = 280L;

    private final float sc;
    private Listener listener;
    private String songName = "";
    private String singer = "";
    private boolean playing = false;
    private boolean lyricMode = false;
    private boolean expanded = false;
    private boolean locked = false;
    private float morph = 0f;
    private float fromMorph = 0f;
    private long expandAt = 0L;
    private boolean morphing = false;

    private String lyric = "";
    private long lyricBase = Long.MIN_VALUE;
    private long[] lyricSt = null;
    private long[] lyricEn = null;
    private long lineStart = 0, lineEnd = 1, posAt = 0, setAt = 0;
    private boolean timing = false;
    private long totalDur = 0, totalPos = 0, progressAt = 0;

    private int accent = DEFAULT_ACCENT;
    private String volumeTip = "";
    private long volumeAt = 0;
    private int appVolPct = 100;
    private Bitmap cover;
    private final Matrix coverMat = new Matrix();
    private BitmapShader coverShader;

    private float spinAngle = 0f;
    private long lastFrameAt = 0L;

    private float scrollX = 0f;
    private boolean scrollInit = false;
    private final float[] kW = new float[96];

    private float seekDraftMs = -1L;
    private boolean draggingSeek = false;
    private boolean draggingSlider = false;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint note = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
    private final RectF tmp = new RectF();
    private final RectF playRect = new RectF();
    private final RectF sliderRect = new RectF();
    private final RectF seekRect = new RectF();
    private final RectF rPrev = new RectF(), rPlay = new RectF(), rNext = new RectF();
    private final RectF rLock = new RectF(), rHide = new RectF();
    private final Path path = new Path();

    private long touchDownAt;
    private float touchX, touchY;
    private boolean moved = false;
    private int activeBtn = -1;

    public IslandBar(Context c) {
        super(c);
        float swDp = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        sc = Math.max(1f, Math.min(1.45f, swDp / 380f));
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        st.setStrokeCap(Paint.Cap.ROUND);
        st.setStrokeJoin(Paint.Join.ROUND);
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
        if (lyricMode == on) return;
        lyricMode = on;
        invalidate();
    }

    public boolean isLyricMode() { return lyricMode; }

    public void setLocked(boolean on) {
        if (locked == on) return;
        locked = on;
        invalidate();
    }

    public void setLyric(String line) { setLyric(line, 0, null); }

    public void setLyric(String line, long base, String words) {
        String s = line == null ? "" : line;
        long[] stArr = null, enArr = null;
        if (words != null && !words.isEmpty() && !s.isEmpty()) {
            long[][] w = LyricTiming.decodeWords(words, s.length());
            if (w != null) { stArr = w[0]; enArr = w[1]; }
        }
        if (!s.equals(lyric)) {
            scrollInit = false;
            scrollX = 0f;
        }
        lyric = s;
        lyricBase = stArr == null ? Long.MIN_VALUE : base;
        lyricSt = stArr;
        lyricEn = enArr;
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
        progressAt = SystemClock.uptimeMillis();
        invalidate();
    }

    public void setAppVolume(int percent) {
        appVolPct = Math.max(0, Math.min(100, percent));
        invalidate();
    }

    public void setExpanded(boolean e) {
        if (expanded == e) return;
        expanded = e;
        fromMorph = morph;
        expandAt = SystemClock.uptimeMillis();
        morphing = true;
        requestLayout();
        startTick();
        Haptics.tick(getContext());
        invalidate();
    }

    public boolean isExpanded() { return expanded; }

    /** 兼容外部调用：显示软件内音量提示。 */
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

    private void updateMorph(long now) {
        float target = expanded ? 1f : 0f;
        if (!morphing) { morph = target; return; }
        float k = clamp((now - expandAt) / (float) MORPH_MS, 0f, 1f);
        float e = 1f - (float) Math.pow(1f - k, 3f);
        morph = fromMorph + (target - fromMorph) * e;
        if (k >= 1f) { morph = target; morphing = false; }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            if (morphing) {
                updateMorph(now);
                requestLayout();
            }
            if (!volumeTip.isEmpty() && now - volumeAt > 1500) volumeTip = "";
            invalidate();
            boolean should = morphing || playing || !volumeTip.isEmpty()
                    || draggingSlider || draggingSeek;
            if (should) postDelayed(this, morphing ? 16 : 32);
        }
    };

    // ==================== 尺寸 ====================

    private float collapsedWidth() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        return Math.min(sw * 0.92f, d(356));
    }

    private float expandedWidth() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        return Math.min(sw - d(20), d(360));
    }

    private float collapsedHeight() { return d(56); }
    private float expandedHeight() { return d(226); }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        updateMorph(SystemClock.uptimeMillis());
        float cw = collapsedWidth(), ew = expandedWidth();
        float ch = collapsedHeight(), eh = expandedHeight();
        int w = Math.round(cw + (ew - cw) * morph);
        int h = Math.round(ch + (eh - ch) * morph);
        setMeasuredDimension(resolveSize(w, wSpec), resolveSize(h, hSpec));
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (morphing) updateMorph(now);
        if (lastFrameAt > 0) {
            long dt = Math.max(0L, Math.min(64L, now - lastFrameAt));
            if (playing) spinAngle = (spinAngle + dt * 12f) % 360f;
        }
        lastFrameAt = now;
        if (!volumeTip.isEmpty() && now - volumeAt > 1500) volumeTip = "";

        float m = clamp(morph, 0f, 1f);
        drawBackdrop(c, w, h, m);

        float ca = 1f - smoothstep(0.12f, 0.55f, m);
        float ea = smoothstep(0.28f, 0.78f, m);
        if (ca > 0.01f) drawCollapsed(c, w, h, now, ca);
        if (ea > 0.01f) drawExpanded(c, w, h, now, ea);
    }

    private void drawBackdrop(Canvas c, int w, int h, float m) {
        card.set(d(1), d(1), w - d(1), h - d(1));
        float r = collapsedHeight() * 0.5f + (d(30) - collapsedHeight() * 0.5f) * m;
        r = Math.min(r, (h - d(2)) * 0.5f);
        if (r < 0f) r = 0f;
        int save = c.save();
        c.drawRoundRect(card, r, r, p);

        // 深海玻璃主体
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xF60E1B2F, 0xF4070D18, 0xF60B1627},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        p.setAlpha(255);
        c.drawRoundRect(card, r, r, p);
        p.setShader(null);

        c.save();
        path.reset();
        path.addRoundRect(card, r, r, Path.Direction.CW);
        c.clipPath(path);

        // 封面主色氛围
        p.setShader(new RadialGradient(w * 0.16f, d(4), Math.max(w * 0.74f, h * 1.8f),
                new int[]{withA(accent, 64), withA(accent, 16), 0x00000000},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);

        // 右下冷蓝环境光
        p.setShader(new RadialGradient(w * 0.92f, h * 1.05f, Math.max(w * 0.60f, h * 1.7f),
                new int[]{0x2E3A7BFF, 0x00000000}, null, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);

        // 顶部高光
        p.setShader(new LinearGradient(0, 0, 0, Math.min(h * 0.62f, d(120)),
                new int[]{0x30FFFFFF, 0x0AFFFFFF, 0x00000000},
                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(card, p);
        p.setShader(null);

        // 顶部镜面亮边
        st.setShader(new LinearGradient(0, 0, w * 0.56f, 0,
                new int[]{0x60FFFFFF, 0x12FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
        st.setStrokeWidth(Math.max(1f, d(0.8f)));
        c.drawLine(card.left + r * 0.7f, card.top + d(1f), card.left + w * 0.52f, card.top + d(1f), st);
        st.setShader(null);
        c.restoreToCount(save);
        c.restoreToCount(save);

        // 液态玻璃描边
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeWidth(Math.max(1f, d(0.9f)));
        st.setShader(new LinearGradient(0, 0, w, h,
                new int[]{withA(accent, 168), 0x3CFFFFFF, 0x22FFFFFF, withA(accent, 66)},
                new float[]{0f, 0.28f, 0.66f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(card, r, r, st);
        st.setShader(null);
        st.setStyle(Paint.Style.FILL);
    }

    // ==================== 收起态 ====================

    private void drawCollapsed(Canvas c, int w, int h, long now, float alpha) {
        float cy = h * 0.5f;
        float discR = d(16);
        float cx = d(14) + discR;
        drawDisc(c, cx, cy, discR, alpha);

        // 播放键
        float pr = d(15);
        playRect.set(w - d(13) - pr * 2, cy - pr, w - d(13), cy + pr);
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (20 * alpha)));
        c.drawCircle(playRect.centerX(), playRect.centerY(), pr, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, d(0.9f)));
        p.setColor(withA(accent, (int) (125 * alpha)));
        c.drawCircle(playRect.centerX(), playRect.centerY(), pr, p);
        p.setStyle(Paint.Style.FILL);
        drawPlayPause(c, playRect.centerX(), playRect.centerY(), d(6.2f), alpha);

        // 文本区
        float left = cx + discR + d(11);
        float right = playRect.left - d(9);
        float avail = Math.max(0, right - left);
        if (avail <= 4) return;

        if (!volumeTip.isEmpty()) {
            drawKaraokeLine(c, volumeTip, left, cy + d(4.8f), avail, d(13.8f), now, alpha, true, false);
        } else if (lyricMode && !lyric.isEmpty()) {
            drawKaraokeLine(c, lyric, left, cy + d(4.8f), avail, d(14.2f), now, alpha, true, true);
        } else {
            String title = songName.isEmpty() ? "小灵 Pro" : songName;
            tp.setShader(null);
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tp.setTextSize(d(14f));
            tp.setColor(withA(0xFFFFFF, (int) (246 * alpha)));
            if (singer.isEmpty()) {
                c.drawText(ellipsize(tp, title, avail), left, cy + d(4.8f), tp);
            } else {
                c.drawText(ellipsize(tp, title, avail), left, cy - d(0.8f), tp);
                tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                tp.setTextSize(d(10f));
                tp.setColor(withA(0xFFFFFF, (int) (148 * alpha)));
                c.drawText(ellipsize(tp, singer, avail), left, cy + d(12.5f), tp);
            }
        }

        // 底部进度线
        float f = songFraction(now);
        float by = h - d(6.2f);
        float bl = cx - discR + d(3);
        float br = playRect.left - d(10);
        if (br > bl) {
            p.setShader(null);
            p.setColor(withA(0xFFFFFF, (int) (24 * alpha)));
            c.drawRoundRect(new RectF(bl, by, br, by + d(1.4f)), d(1f), d(1f), p);
            if (f > 0.005f) {
                p.setShader(new LinearGradient(bl, 0, br, 0,
                        withA(accent, (int) (185 * alpha)),
                        withA(mix(accent, 0xFFFFFF, 0.62f), (int) (255 * alpha)), Shader.TileMode.CLAMP));
                c.drawRoundRect(new RectF(bl, by, bl + (br - bl) * f, by + d(1.4f)),
                        d(1f), d(1f), p);
                p.setShader(null);
            }
        }
    }

    // ==================== 展开态 ====================

    private void drawExpanded(Canvas c, int w, int h, long now, float a) {
        float pad = d(16);
        int save = c.save();
        c.translate(0, (1f - a) * d(7));

        // 顶部：封面唱片 + 歌名/歌手 + 声波
        float discR = d(22);
        float dcx = pad + discR, dcy = pad + discR + d(2);
        drawDisc(c, dcx, dcy, discR, a);

        float tx = dcx + discR + d(12);
        float waveW = d(20);
        float right = w - pad - waveW - d(10);
        tp.setShader(null);
        tp.setShadowLayer(0, 0, 0, 0);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setTextSize(d(15.5f));
        tp.setColor(withA(0xFFFFFF, (int) (246 * a)));
        c.drawText(ellipsize(tp, songName.isEmpty() ? "小灵 Pro" : songName, Math.max(d(20), right - tx)),
                tx, dcy - d(2.0f), tp);
        tp.setTextSize(d(10.5f));
        tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tp.setColor(withA(0xFFFFFF, (int) (150 * a)));
        c.drawText(ellipsize(tp, singer.isEmpty() ? "小灵 Pro · 正在播放" : singer, Math.max(d(20), right - tx)),
                tx, dcy + d(14.5f), tp);
        drawWave(c, w - pad - waveW, dcy, d(16), waveW, a);

        // 当前歌词 / 提示
        float ly = d(93);
        float maxW = w - pad * 2;
        if (!volumeTip.isEmpty()) {
            drawKaraokeLine(c, volumeTip, pad, ly, maxW, d(14.5f), now, a, true, false);
        } else if (lyricMode && !lyric.isEmpty()) {
            drawKaraokeLine(c, lyric, pad, ly, maxW, d(15.5f), now, a, false, true);
        } else {
            tp.setTextSize(d(12.5f));
            tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            tp.setColor(withA(0xFFFFFF, (int) (120 * a)));
            c.drawText(ellipsize(tp, "岛内歌词已关闭 · 可在设置或小灵里开启", maxW), pad, ly, tp);
        }
        // 下一句预览：setLyric 当前不携带 next，预留位置保持布局稳定
        // （歌词主行与进度/按键之间保留 10dp 呼吸空间）

        // 可拖动歌曲进度
        float seekY = d(126);
        layoutControlRects(w);
        float prog;
        if (draggingSeek && seekDraftMs >= 0) {
            prog = totalDur > 0 ? clamp(seekDraftMs / (float) totalDur, 0f, 1f) : 0f;
        } else {
            prog = songFraction(now);
        }
        float sx = pad, sr = w - pad;
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (26 * a)));
        c.drawRoundRect(new RectF(sx, seekY - d(1.5f), sr, seekY + d(1.5f)), d(1.5f), d(1.5f), p);
        if (prog > 0.002f) {
            float ex = sx + (sr - sx) * prog;
            p.setShader(new LinearGradient(sx, 0, sr, 0,
                    withA(accent, (int) (190 * a)),
                    withA(mix(accent, 0xFFFFFF, 0.75f), (int) (255 * a)), Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(sx, seekY - d(1.8f), ex, seekY + d(1.8f)),
                    d(1.8f), d(1.8f), p);
            p.setShader(null);
            p.setColor(withA(0xFFFFFF, (int) (250 * a)));
            c.drawCircle(ex, seekY, draggingSeek ? d(4.8f) : d(3.8f), p);
            p.setColor(withA(accent, (int) (255 * a)));
            c.drawCircle(ex, seekY, d(1.8f), p);
        }

        // 控制键
        drawCtlBg(c, rPrev, a, false, activeBtn == 0);
        drawCtlBg(c, rPlay, a, true, activeBtn == 1);
        drawCtlBg(c, rNext, a, false, activeBtn == 2);
        drawCtlBg(c, rLock, a, false, activeBtn == 3);
        drawCtlBg(c, rHide, a, false, activeBtn == 4);

        drawPrev(c, rPrev.centerX(), rPrev.centerY(), d(6.2f), a);
        drawPlayPause(c, rPlay.centerX(), rPlay.centerY(), d(6.6f), a);
        drawNext(c, rNext.centerX(), rNext.centerY(), d(6.2f), a);
        drawLock(c, rLock.centerX(), rLock.centerY(), d(6f), a, locked);
        drawClose(c, rHide.centerX(), rHide.centerY(), d(5.4f), a);

        // 软件内音量（只调播放器，不碰系统音量）
        float vy = d(199);
        drawSpeaker(c, pad + d(7), vy, d(6.4f), a);
        float vsx = pad + d(26), vsr = w - pad - d(40);
        sliderRect.set(vsx - d(8), vy - d(14), vsr + d(8), vy + d(14));
        float f = appVolPct / 100f;
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (30 * a)));
        c.drawRoundRect(new RectF(vsx, vy - d(2f), vsr, vy + d(2f)), d(2f), d(2f), p);
        if (f > 0.01f) {
            p.setShader(new LinearGradient(vsx, 0, vsr, 0,
                    withA(accent, (int) (195 * a)),
                    withA(mix(accent, 0xFFFFFF, 0.55f), (int) (255 * a)), Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(vsx, vy - d(2f), vsx + (vsr - vsx) * f, vy + d(2f)),
                    d(2f), d(2f), p);
            p.setShader(null);
        }
        float kx = vsx + (vsr - vsx) * f;
        p.setColor(withA(0xFFFFFF, (int) (248 * a)));
        c.drawCircle(kx, vy, draggingSlider ? d(6.0f) : d(5.2f), p);
        p.setColor(withA(accent, (int) (255 * a)));
        c.drawCircle(kx, vy, d(2.2f), p);
        tp.setTextSize(d(10.5f));
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setColor(withA(0xFFFFFF, (int) (178 * a)));
        tp.setTextAlign(Paint.Align.RIGHT);
        c.drawText(appVolPct + "%", w - pad, vy + d(3.8f), tp);
        tp.setTextAlign(Paint.Align.LEFT);

        c.restoreToCount(save);
    }

    /** 展开态按钮 / 滑块 / 进度条的命中区。 */
    private void layoutControlRects(float w) {
        float pad = d(16);
        float bw = d(36), gap = (w - pad * 2 - bw * 5) / 4f;
        float y = d(160), half = bw * 0.5f;
        rPrev.set(pad, y - half, pad + bw, y + half);
        rPlay.set(rPrev.right + gap, y - half, rPrev.right + gap + bw, y + half);
        rNext.set(rPlay.right + gap, y - half, rPlay.right + gap + bw, y + half);
        rLock.set(rNext.right + gap, y - half, rNext.right + gap + bw, y + half);
        rHide.set(rLock.right + gap, y - half, rLock.right + gap + bw, y + half);
        float vy = d(199);
        float vsx = pad + d(26), vsr = w - pad - d(40);
        sliderRect.set(vsx - d(8), vy - d(14), vsr + d(8), vy + d(14));
        float seekY = d(126);
        seekRect.set(pad, seekY - d(12), w - pad, seekY + d(12));
    }

    private void drawCtlBg(Canvas c, RectF r, float a, boolean primary, boolean pressed) {
        float cx = r.centerX(), cy = r.centerY();
        float rad = Math.min(r.width(), r.height()) * 0.5f;
        p.setShader(null);
        if (primary) {
            p.setShader(new RadialGradient(cx - rad * 0.25f, cy - rad * 0.35f, rad * 1.7f,
                    new int[]{mix(accent, 0xFFFFFF, 0.36f), accent, mix(accent, 0x0B1626, 0.35f)},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
            p.setAlpha((int) (255 * a));
            c.drawCircle(cx, cy, rad, p);
            p.setShader(null);
            p.setAlpha(255);
        } else {
            p.setColor(withA(0xFFFFFF, (int) ((pressed ? 42 : 20) * a)));
            c.drawCircle(cx, cy, rad, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, d(0.8f)));
            p.setColor(withA(0xFFFFFF, (int) ((pressed ? 90 : 42) * a)));
            c.drawCircle(cx, cy, rad, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    // ==================== 唱片 / 声波 / 图标 ====================

    private void drawDisc(Canvas c, float cx, float cy, float r, float a) {
        // 外围柔光
        p.setShader(new RadialGradient(cx - r * 0.2f, cy - r * 0.25f, r * 1.7f,
                new int[]{withA(accent, (int) (70 * a)), withA(accent, 18), 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 1.16f, p);
        p.setShader(null);

        int save = c.save();
        path.reset();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        c.clipPath(path);
        if (coverShader != null && cover != null) {
            float scale = (r * 2f) / Math.min(cover.getWidth(), cover.getHeight());
            coverMat.reset();
            coverMat.setScale(scale, scale);
            coverMat.postTranslate(cx - cover.getWidth() * scale * 0.5f,
                    cy - cover.getHeight() * scale * 0.5f);
            coverMat.postRotate(spinAngle, cx, cy);
            coverShader.setLocalMatrix(coverMat);
            p.setShader(coverShader);
            p.setAlpha((int) (255 * a));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            p.setAlpha(255);
        } else {
            p.setShader(new RadialGradient(cx - r * 0.32f, cy - r * 0.38f, r * 1.55f,
                    new int[]{mix(accent, 0xFFFFFF, 0.48f), accent, mix(accent, 0x0B1626, 0.45f)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            p.setAlpha((int) (255 * a));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            p.setAlpha(255);
            drawNote(c, cx, cy, r, withA(0xFFFFFF, (int) (225 * a)));
        }
        c.restoreToCount(save);

        // 唱片外圈细环 + 中心轴
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, r * 0.075f));
        p.setColor(withA(0xFFFFFF, (int) (78 * a)));
        c.drawCircle(cx, cy, r - p.getStrokeWidth() * 0.5f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(withA(0x0B1322, (int) (150 * a)));
        c.drawCircle(cx, cy, Math.max(d(1.8f), r * 0.15f), p);
        p.setColor(withA(0xFFFFFF, (int) (210 * a)));
        c.drawCircle(cx, cy, Math.max(d(0.8f), r * 0.055f), p);
    }

    private void drawNote(Canvas c, float cx, float cy, float r, int color) {
        note.setShader(null);
        note.setStyle(Paint.Style.FILL);
        note.setColor(color);
        float nr = r * 0.27f;
        c.drawOval(new RectF(cx - r * 0.42f, cy + r * 0.08f,
                cx - r * 0.42f + nr * 1.75f, cy + r * 0.08f + nr * 1.25f), note);
        c.drawRect(cx - r * 0.08f, cy - r * 0.64f, cx + r * 0.02f, cy + r * 0.26f, note);
        c.drawRect(cx - r * 0.08f, cy - r * 0.64f, cx + r * 0.34f, cy - r * 0.50f, note);
    }

    private void drawWave(Canvas c, float x, float cy, float h, float w, float a) {
        float barW = w * 0.17f;
        float gap = (w - barW * 4) / 3f;
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < 4; i++) {
            float ph = (t % 1200) / 1200f * (float) Math.PI * 2f + i * 1.15f;
            float amp = playing ? (0.28f + 0.72f * Math.abs((float) Math.sin(ph))) : 0.22f;
            float bh = h * amp;
            float lx = x + i * (barW + gap);
            p.setShader(null);
            p.setColor(withA(mix(accent, 0xFFFFFF, 0.28f), (int) (238 * a)));
            c.drawRoundRect(new RectF(lx, cy - bh * 0.5f, lx + barW, cy + bh * 0.5f),
                    barW * 0.5f, barW * 0.5f, p);
        }
    }

    private void drawPlayPause(Canvas c, float cx, float cy, float s, float a) {
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (248 * a)));
        if (playing) {
            float bw = s * 0.44f;
            c.drawRoundRect(new RectF(cx - s * 0.58f, cy - s * 0.82f, cx - s * 0.58f + bw, cy + s * 0.82f),
                    bw * 0.28f, bw * 0.28f, p);
            c.drawRoundRect(new RectF(cx + s * 0.58f - bw, cy - s * 0.82f, cx + s * 0.58f, cy + s * 0.82f),
                    bw * 0.28f, bw * 0.28f, p);
        } else {
            path.reset();
            path.moveTo(cx - s * 0.48f, cy - s * 0.86f);
            path.lineTo(cx + s * 0.88f, cy);
            path.lineTo(cx - s * 0.48f, cy + s * 0.86f);
            path.close();
            c.drawPath(path, p);
        }
    }

    private void drawPrev(Canvas c, float cx, float cy, float s, float a) {
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (232 * a)));
        for (int i = 0; i < 2; i++) {
            float ox = cx - s * 0.92f + i * s * 0.85f;
            path.reset();
            path.moveTo(ox + s * 0.72f, cy - s * 0.84f);
            path.lineTo(ox - s * 0.42f, cy);
            path.lineTo(ox + s * 0.72f, cy + s * 0.84f);
            path.close();
            c.drawPath(path, p);
        }
        c.drawRoundRect(new RectF(cx + s * 0.78f, cy - s * 0.84f, cx + s * 1.05f, cy + s * 0.84f),
                s * 0.12f, s * 0.12f, p);
    }

    private void drawNext(Canvas c, float cx, float cy, float s, float a) {
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (232 * a)));
        for (int i = 0; i < 2; i++) {
            float ox = cx - s * 0.08f + i * s * 0.85f;
            path.reset();
            path.moveTo(ox - s * 0.72f, cy - s * 0.84f);
            path.lineTo(ox + s * 0.42f, cy);
            path.lineTo(ox - s * 0.72f, cy + s * 0.84f);
            path.close();
            c.drawPath(path, p);
        }
        c.drawRoundRect(new RectF(cx - s * 1.08f, cy - s * 0.84f, cx - s * 0.81f, cy + s * 0.84f),
                s * 0.12f, s * 0.12f, p);
    }

    private void drawLock(Canvas c, float cx, float cy, float s, float a, boolean isLocked) {
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (232 * a)));
        c.drawRoundRect(new RectF(cx - s * 0.78f, cy - s * 0.02f, cx + s * 0.78f, cy + s * 0.96f),
                s * 0.24f, s * 0.24f, p);
        st.setShader(null);
        st.setColor(withA(isLocked ? accent : 0xFFFFFF, (int) (232 * a)));
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeWidth(s * 0.32f);
        if (isLocked) {
            c.drawArc(new RectF(cx - s * 0.54f, cy - s * 0.96f, cx + s * 0.54f, cy + s * 0.22f),
                    180, 180, false, st);
        } else {
            // 解锁：锁梁向右上打开
            c.drawArc(new RectF(cx - s * 0.54f, cy - s * 0.98f, cx + s * 0.54f, cy + s * 0.20f),
                    190, 145, false, st);
        }
        st.setStyle(Paint.Style.FILL);
        p.setColor(withA(0x0B1322, (int) (210 * a)));
        c.drawCircle(cx, cy + s * 0.46f, Math.max(d(1.0f), s * 0.18f), p);
    }

    private void drawClose(Canvas c, float cx, float cy, float s, float a) {
        st.setShader(null);
        st.setColor(withA(0xFFFFFF, (int) (232 * a)));
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeWidth(s * 0.42f);
        c.drawLine(cx - s * 0.7f, cy - s * 0.7f, cx + s * 0.7f, cy + s * 0.7f, st);
        c.drawLine(cx + s * 0.7f, cy - s * 0.7f, cx - s * 0.7f, cy + s * 0.7f, st);
        st.setStyle(Paint.Style.FILL);
    }

    private void drawSpeaker(Canvas c, float cx, float cy, float s, float a) {
        p.setShader(null);
        p.setColor(withA(0xFFFFFF, (int) (205 * a)));
        path.reset();
        path.moveTo(cx - s * 0.95f, cy - s * 0.35f);
        path.lineTo(cx - s * 0.35f, cy - s * 0.35f);
        path.lineTo(cx + s * 0.35f, cy - s * 0.95f);
        path.lineTo(cx + s * 0.35f, cy + s * 0.95f);
        path.lineTo(cx - s * 0.35f, cy + s * 0.35f);
        path.lineTo(cx - s * 0.95f, cy + s * 0.35f);
        path.close();
        c.drawPath(path, p);
        st.setShader(null);
        st.setColor(withA(0xFFFFFF, (int) (195 * a)));
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeWidth(s * 0.26f);
        c.drawArc(new RectF(cx + s * 0.15f, cy - s * 0.75f, cx + s * 1.5f, cy + s * 0.75f),
                -50, 100, false, st);
        st.setStyle(Paint.Style.FILL);
    }

    // ==================== 逐字歌词 ====================

    private void drawKaraokeLine(Canvas c, String text, float left, float baseline, float maxW,
                                 float sizePx, long now, float alpha, boolean compact, boolean karaoke) {
        if (text == null || text.isEmpty() || maxW <= 0) return;
        int n = text.length();
        if (kW.length < n) { /* fallback: 歌词行不会超过 96 字；超出部分整行绘制 */ }
        tp.setShader(null);
        tp.setShadowLayer(0, 0, 0, 0);
        tp.setTextSize(sizePx);
        tp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tp.setTextAlign(Paint.Align.LEFT);

        int m = Math.min(n, kW.length);
        float fullW = 0f;
        for (int i = 0; i < m; i++) {
            kW[i] = tp.measureText(text, i, i + 1);
            fullW += kW[i];
        }
        if (n > m) {
            fullW += tp.measureText(text, m, n);
        }

        float lwText = 0f;
        long t = lyricNow();
        int active = -1;
        float activeQ = 0f;
        boolean hasWords = karaoke && lyricSt != null && lyricEn != null
                && lyricSt.length == n && lyricEn.length == n && lyricBase != Long.MIN_VALUE;
        if (hasWords) {
            float acc = 0f;
            for (int i = 0; i < n; i++) {
                long cs = lyricBase + lyricSt[i];
                long ce = Math.max(cs + 30, lyricBase + lyricEn[i]);
                if (t < cs) break;
                float q = clamp((t - cs) / (float) Math.max(1L, ce - cs), 0f, 1f);
                float wch = i < m ? kW[i] : tp.measureText(text, i, i + 1);
                lwText = acc + wch * q;
                active = i;
                activeQ = q;
                if (q < 1f) break;
                acc += wch;
            }
        } else if (karaoke) {
            lwText = fullW * clamp(currentProgress(now), 0f, 1f);
        }

        // 超长滚动窗口：让当前字（或进度）留在可视区
        float scrollTarget = 0f;
        if (fullW > maxW) {
            if (hasWords && active >= 0) {
                float cx = 0f;
                for (int i = 0; i < active; i++) cx += i < m ? kW[i] : tp.measureText(text, i, i + 1);
                if (active < m) cx += kW[active] * 0.5f;
                scrollTarget = clamp(cx - maxW * 0.42f, 0f, fullW - maxW);
            } else {
                scrollTarget = (fullW - maxW) * clamp(currentProgress(now), 0f, 1f);
            }
        }
        if (!scrollInit) {
            scrollX = scrollTarget;
            scrollInit = true;
        } else {
            scrollX += (scrollTarget - scrollX) * 0.24f;
        }
        float x0 = left - scrollX;

        int save = c.save();
        c.clipRect(left, baseline - sizePx * 1.3f, left + maxW, baseline + sizePx * 0.48f);

        // 底字（暗）
        tp.setColor(withA(0xFFFFFF, (int) (255 * 0.48f * alpha)));
        float cursor = x0;
        for (int i = 0; i < m; i++) {
            c.drawText(text, i, i + 1, cursor, baseline, tp);
            cursor += kW[i];
        }
        if (n > m) c.drawText(text, m, n, cursor, baseline, tp);

        // 已唱部分
        if (lwText > 0.2f) {
            float acc = 0f;
            float cx = x0;
            for (int i = 0; i < n; i++) {
                float wch = i < m ? kW[i] : tp.measureText(text, i, i + 1);
                if (acc >= lwText) break;
                float q = clamp((lwText - acc) / Math.max(0.01f, wch), 0f, 1f);
                float gt = clamp(acc / Math.max(1f, fullW), 0f, 1f);
                tp.setColor(withA(mix(accent, 0xFFFFFF, 0.36f + 0.45f * gt), (int) (255 * alpha)));
                if (q >= 0.999f) {
                    c.drawText(text, i, i + 1, cx, baseline, tp);
                } else {
                    int s2 = c.save();
                    c.clipRect(cx, baseline - sizePx * 1.1f, cx + wch * q, baseline + sizePx * 0.38f);
                    c.drawText(text, i, i + 1, cx, baseline, tp);
                    c.restoreToCount(s2);
                }
                acc += wch;
                cx += wch;
            }
        }

        // 当前字轻跳 + 主色光晕
        if (hasWords && active >= 0 && active < n) {
            float bx = x0;
            for (int i = 0; i < active; i++) bx += i < m ? kW[i] : tp.measureText(text, i, i + 1);
            float cw = active < m ? kW[active] : tp.measureText(text, active, active + 1);
            float pop = (float) Math.sin(Math.PI * activeQ);
            float lift = (compact ? sizePx * 0.06f : sizePx * 0.15f) * pop;
            float sc2 = 1f + 0.09f * pop;
            float centerX = bx + cw * 0.5f;
            float centerY = baseline - sizePx * 0.34f;
            p.setShader(new RadialGradient(centerX, centerY, sizePx * (0.85f + 0.15f * pop),
                    new int[]{withA(accent, (int) (105 * alpha * (0.3f + 0.7f * pop))), 0x00000000},
                    null, Shader.TileMode.CLAMP));
            c.drawCircle(centerX, centerY, sizePx * 1.0f, p);
            p.setShader(null);
            int s2 = c.save();
            c.translate(centerX, centerY - lift);
            c.scale(sc2, sc2);
            c.translate(-centerX, -centerY);
            tp.setShader(null);
            tp.setColor(withA(mix(accent, 0xFFFFFF, 0.78f), (int) (255 * alpha)));
            tp.setShadowLayer(sizePx * 0.24f, 0, 0, withA(accent, (int) (120 * alpha)));
            c.drawText(text, active, active + 1, bx, baseline, tp);
            tp.setShadowLayer(0, 0, 0, 0);
            c.restoreToCount(s2);
        }

        c.restoreToCount(save);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setShader(null);
        tp.setShadowLayer(0, 0, 0, 0);
    }

    // ==================== 时间计算 ====================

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

    /** 整首歌进度（平滑外推）。 */
    private float songFraction(long now) {
        if (totalDur <= 0) return 0f;
        long pos = totalPos;
        if (playing && progressAt > 0) pos += Math.max(0L, now - progressAt);
        return clamp(pos / (float) totalDur, 0f, 1f);
    }

    // ==================== 触摸 ====================

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDownAt = SystemClock.uptimeMillis();
                touchX = x; touchY = y; moved = false; activeBtn = -1;
                draggingSlider = false; draggingSeek = false; seekDraftMs = -1f;
                if (expanded && morph > 0.65f) {
                    layoutControlRects(expandedWidth());
                    if (sliderRect.contains(x, y)) {
                        draggingSlider = true;
                        applySlider(x);
                        return true;
                    }
                    if (seekRect.contains(x, y)) {
                        draggingSeek = true;
                        applySeek(x);
                        return true;
                    }
                    if (rPrev.contains(x, y)) activeBtn = 0;
                    else if (rPlay.contains(x, y)) activeBtn = 1;
                    else if (rNext.contains(x, y)) activeBtn = 2;
                    else if (rLock.contains(x, y)) activeBtn = 3;
                    else if (rHide.contains(x, y)) activeBtn = 4;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (draggingSlider) {
                    applySlider(x);
                    return true;
                }
                if (draggingSeek) {
                    applySeek(x);
                    return true;
                }
                if (Math.abs(x - touchX) > d(7) || Math.abs(y - touchY) > d(7)) moved = true;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (draggingSlider) {
                    draggingSlider = false;
                    int pct = appVolPct;
                    if (up && listener != null) listener.onVolume(pct);
                    invalidate();
                    return true;
                }
                if (draggingSeek) {
                    draggingSeek = false;
                    if (up && listener != null && seekDraftMs >= 0 && totalDur > 0) {
                        listener.onSeek(Math.max(0L, Math.min(totalDur, Math.round(seekDraftMs))));
                    }
                    seekDraftMs = -1f;
                    invalidate();
                    return true;
                }
                int btn = activeBtn;
                activeBtn = -1;
                invalidate();
                if (!moved && up) {
                    if (!expanded && btn < 0) handleTap(x, y);
                    else if (expanded) handleTap(x, y);
                }
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void applySlider(float x) {
        float pad = d(16);
        float sx = pad + d(26), sr = expandedWidth() - pad - d(40);
        float f = clamp((x - sx) / Math.max(1f, sr - sx), 0f, 1f);
        int pct = Math.round(f * 100f);
        if (pct != appVolPct) {
            appVolPct = pct;
            invalidate();
        }
    }

    private void applySeek(float x) {
        float pad = d(16);
        float sx = pad, sr = expandedWidth() - pad;
        float f = clamp((x - sx) / Math.max(1f, sr - sx), 0f, 1f);
        if (totalDur > 0) seekDraftMs = Math.round(f * totalDur);
        invalidate();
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
        layoutControlRects(expandedWidth());
        if (rPrev.contains(x, y)) { Haptics.tick(getContext()); listener.onPrev(); return; }
        if (rPlay.contains(x, y)) { Haptics.tick(getContext()); listener.onToggle(); return; }
        if (rNext.contains(x, y)) { Haptics.tick(getContext()); listener.onNext(); return; }
        if (rLock.contains(x, y)) { Haptics.tick(getContext()); listener.onLock(); return; }
        if (rHide.contains(x, y)) { Haptics.tick(getContext()); listener.onHide(); return; }
        // 点唱片/标题/空白处收起
        setExpanded(false);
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

    private static float smoothstep(float a, float b, float x) {
        if (b <= a) return x >= b ? 1f : 0f;
        float t = clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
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