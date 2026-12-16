package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Folia 歌词舞台（第四版：重写时间逻辑 + 整套新的动向）。
 *
 * 这一版和上一版（3D 圆柱）的区别：
 *  - 时间：不再用「预测值和含偏移量比较」那一套坑；上报位置先跟「不含 offset 的预测值」比偏差，
 *    大偏差（拖动/卡顿/切歌）直接硬对齐，小偏差按比例平滑收敛（负偏差也收敛，不会一直超前），
 *    暂停/恢复无条件认上报值。当前句的染色不再按「下一句时间」硬铺，而是按 LyricTiming 的
 *    语速估算 / 逐字时长（歌词第 3 列）逐字推进，间奏里不会慢慢爬，字也不会提前跑完。
 *  - 画面：唱片封面浮在一条随进度旋转的光环上，重力倾斜会让它轻微摆；
 *    歌词是一条带弹簧的竖向走马灯：当前句最大最亮、逐字被主色「刷」过去，下方有一条跟着唱的
 *    细进度线，换句时新句会有一次淡淡的光晕扩散 + 回弹放大，上下句按距离缩小变淡；
 *    背景是两团跟着歌的主色缓慢游走的光雾。
 */
public class FoliaStageView extends View implements SensorEventListener {

    private static final int STATE_LOADING = 0;
    private static final int STATE_READY = 1;
    private static final int STATE_EMPTY = 2;

    private final List<String[]> lines = new ArrayList<>();
    /** 每句的逐字时间（没有就是 null），和 lines 下标对齐 */
    private long[][][] wordTimes = new long[0][][];
    /** 每句估出来的「唱完」时间（ms，含行首），和 lines 下标对齐 */
    private long[] lineEnd = new long[0];

    private long basePos = 0;
    private long baseAt = 0;
    private boolean playing = false;
    private int offsetMs = 0;
    private float scaleMul = 1f;
    private int accent = 0xFFFFC9A5;
    private long durationMs = 0;
    private float pace = LyricTiming.DEFAULT_PACE;

    private int state = STATE_LOADING;
    private String source = "";

    // ---------- 画笔 ----------
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix mtx = new Matrix();
    private final Camera cam = new Camera();
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();

    // ---------- 缓存 ----------
    private LinearGradient bgGrad;
    private int bgW = -1, bgH = -1, bgAccent = 0;
    private RadialGradient glowA, glowB;
    private int glowAccent = 0, glowR = -1;
    private SweepGradient ringSweep;
    private int ringAccent = 0;

    // ---------- 滚动（走马灯） ----------
    private float scrollF = -1f;
    private float scrollVel = 0f;
    private int lastIdx = -1;
    private long lineAt = 0L;
    private float[] fit = new float[0];       // 每句的宽度适配系数
    private float fitBase = -1f, fitW = -1f;

    // ---------- 封面 ----------
    private Bitmap cover;
    private long kickAt = 0L;

    // ---------- 重力 / 拖动 ----------
    private SensorManager sm;
    private boolean sensorOn = false;
    private float tiltYaw = 0f, tiltPitch = 0f;
    private float dragYaw = 0f, dragPitch = 0f, yawVel = 0f, pitchVel = 0f;
    private float downX = 0f, downY = 0f, lastX = 0f, lastY = 0f;
    private long lastMoveAt = 0L;
    private boolean dragging = false, moved = false;

    // ---------- 动画钟 ----------
    private long lastFrameAt = 0L;
    private float animClock = 0f;
    private float spin = 0f;                  // 光环累计转角（度）

    private Runnable onRetry;
    private Runnable onTap;
    private OnSeekListener onSeek;

    public interface OnSeekListener {
        void onSeek(long ms);
    }

    public FoliaStageView(Context c) {
        super(c);
        text.setTextAlign(Paint.Align.CENTER);
        text.setSubpixelText(true);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    // ==================== 对外接口 ====================

    public void setOnRetryListener(Runnable r) {
        onRetry = r;
    }

    public void setOnTapListener(Runnable r) {
        onTap = r;
    }

    public void setOnSeekListener(OnSeekListener l) {
        onSeek = l;
    }

    public void setAccent(int color) {
        accent = color;
        glowAccent = 0;
        ringAccent = 0;
        bgAccent = 0;
        invalidate();
    }

    public void setCover(Bitmap b) {
        cover = b;
        kickAt = SystemClock.uptimeMillis();
        invalidate();
    }

    public void setDuration(long d) {
        if (d > 0) durationMs = d;
    }

    public void setScale(float s) {
        scaleMul = Math.max(0.7f, Math.min(1.6f, s));
        fitBase = -1f;
        invalidate();
    }

    public void clear() {
        lines.clear();
        wordTimes = new long[0][][];
        lineEnd = new long[0];
        state = STATE_LOADING;
        scrollF = -1f;
        scrollVel = 0f;
        lastIdx = -1;
        fit = new float[0];
        invalidate();
    }

    public void setEmpty() {
        lines.clear();
        wordTimes = new long[0][][];
        lineEnd = new long[0];
        state = STATE_EMPTY;
        scrollF = -1f;
        lastIdx = -1;
        invalidate();
    }

    public void setLyric(List<String[]> data, String from) {
        lines.clear();
        if (data != null) {
            for (String[] l : data) {
                if (l != null && l.length > 1 && l[1] != null && !l[1].trim().isEmpty()) {
                    lines.add(l);
                }
            }
        }
        source = from == null ? "" : from;
        state = lines.isEmpty() ? STATE_EMPTY : STATE_READY;
        pace = LyricTiming.paceOf(lines);
        buildTimings();
        fit = new float[lines.size()];
        fitBase = -1f;
        scrollF = -1f;
        scrollVel = 0f;
        lastIdx = -1;
        kickAt = SystemClock.uptimeMillis();
        invalidate();
    }

    /** 预计算：每句的逐字时间、以及按语速估的唱完时间 */
    private void buildTimings() {
        int n = lines.size();
        wordTimes = new long[n][][];
        lineEnd = new long[n];
        for (int i = 0; i < n; i++) {
            String[] l = lines.get(i);
            long start = time(i);
            long next = i + 1 < n ? time(i + 1) : start + 6000;
            if (next <= start) next = start + 6000;
            if (l.length > 2 && l[2] != null && !l[2].isEmpty()) {
                wordTimes[i] = LyricTiming.decodeWords(l[2], l[1].length());
            }
            lineEnd[i] = LyricTiming.vocalEnd(start, next, l[1], pace);
        }
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        invalidate();
    }

    /**
     * 播放器每 ~170ms 上报一次位置。
     * 这里和「不含 offset 的预测值」比偏差：大偏差硬对齐；小偏差按比例收敛（正负都收敛，
     * 不会因为一次偏后就永远超前）；暂停/恢复直接认上报值。
     */
    public void setPosition(long ms, boolean isPlaying) {
        long nowAt = SystemClock.uptimeMillis();
        long elapsed = playing ? nowAt - baseAt : 0;
        long predicted = basePos + elapsed;
        if (!isPlaying || !playing) {
            basePos = ms;
            baseAt = nowAt;
            playing = isPlaying;
            invalidate();
            return;
        }
        long diff = ms - predicted;
        if (diff > 500 || diff < -800) {
            basePos = ms;                                   // 拖动 / 卡顿 / 切歌：硬对齐
        } else if (diff > 0) {
            basePos = predicted + (long) (diff * 0.55);      // 落后了：较快追上
        } else {
            basePos = predicted + (long) (diff * 0.16);      // 超前了：慢慢收回来，不跳
        }
        baseAt = nowAt;
        invalidate();
    }

    /** 拖动进度条 / 点歌词跳转：无条件接受 */
    public void resetPosition(long ms, boolean isPlaying) {
        basePos = ms;
        baseAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        scrollF = -1f;
        scrollVel = 0f;
        invalidate();
    }

    // ==================== 生命周期 & 重力 ====================

    private boolean attached = false;

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        syncSensor();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        syncSensor();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncSensor();
    }

    private void syncSensor() {
        boolean need = attached && getVisibility() == View.VISIBLE && isShown();
        if (need == sensorOn) return;
        try {
            if (need) {
                sm = (SensorManager) getContext().getSystemService(Context.SENSOR_SERVICE);
                if (sm != null) {
                    Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                    if (acc != null) {
                        sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME);
                        sensorOn = true;
                    }
                }
            } else if (sm != null) {
                sm.unregisterListener(this);
                sensorOn = false;
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() != Sensor.TYPE_ACCELEROMETER) return;
        // 竖屏：x 左右倾斜，y 前后倾斜
        float nx = Math.max(-1f, Math.min(1f, -e.values[0] / 6.5f));
        float ny = Math.max(-1f, Math.min(1f, (e.values[1] - 9.0f) / 6.5f));
        tiltYaw += (nx - tiltYaw) * 0.08f;
        tiltPitch += (ny - tiltPitch) * 0.08f;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ==================== 时间 ====================

    private long now() {
        long p = basePos;
        if (playing) p += SystemClock.uptimeMillis() - baseAt;
        return p + offsetMs;
    }

    private long time(int i) {
        try {
            return Long.parseLong(lines.get(i)[0]);
        } catch (Exception e) {
            return 0;
        }
    }

    private int indexAt(long ms) {
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (time(mid) <= ms) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    /** 当前句唱到哪了：0..1。有逐字时间按字走，没有就按语速估的整句时长线性走 */
    private float progressOf(int i, long t) {
        if (i < 0 || i >= lines.size()) return 0f;
        String[] l = lines.get(i);
        long start = time(i);
        long end = i < lineEnd.length ? lineEnd[i] : start + 3000;
        long[][] wt = i < wordTimes.length ? wordTimes[i] : null;
        if (wt != null) {
            int n = Math.min(wt[0].length, l[1].length());
            if (n > 0) {
                long el = t - start;
                float sung = 0f;
                for (int k = 0; k < n; k++) {
                    long s = wt[0][k], e = wt[1][k];
                    if (el >= e) {
                        sung += 1f;
                    } else if (el > s && e > s) {
                        sung += (float) (el - s) / (float) (e - s);
                        break;
                    } else {
                        break;
                    }
                }
                return Math.max(0f, Math.min(1f, sung / n));
            }
        }
        if (end <= start) return 1f;
        return Math.max(0f, Math.min(1f, (t - start) / (float) (end - start)));
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long sys = SystemClock.uptimeMillis();
        long dt = lastFrameAt == 0 ? 16 : Math.max(0, Math.min(48, sys - lastFrameAt));
        lastFrameAt = sys;
        animClock += dt * (playing ? 1f : 0.32f);
        spin += dt * 0.010f * (playing ? 1f : 0.25f);     // 光环慢转
        long t = now();

        // 拖动惯性回弹
        if (!dragging) {
            yawVel += (0f - dragYaw) * 0.06f;
            pitchVel += (0f - dragPitch) * 0.06f;
            yawVel *= 0.90f;
            pitchVel *= 0.90f;
            dragYaw += yawVel;
            dragPitch += pitchVel;
            if (Math.abs(dragYaw) < 0.03f && Math.abs(yawVel) < 0.03f) {
                dragYaw = 0f;
                yawVel = 0f;
            }
            if (Math.abs(dragPitch) < 0.03f && Math.abs(pitchVel) < 0.03f) {
                dragPitch = 0f;
                pitchVel = 0f;
            }
        }

        // 走马灯目标句
        int idx = -1;
        int target = 0;
        if (state == STATE_READY) {
            idx = indexAt(t);
            target = Math.max(0, idx);
            if (idx != lastIdx) {
                if (lastIdx >= 0 && idx >= 0) {
                    lineAt = sys;
                    kickAt = sys;
                }
                lastIdx = idx;
            }
            if (scrollF < -0.5f) {
                scrollF = target;
                scrollVel = 0f;
            }
            // 弹簧：约 300ms 到位，带一点回弹
            scrollVel = (scrollVel + (target - scrollF) * 0.30f) * 0.55f;
            scrollF += scrollVel;
            if (Math.abs(target - scrollF) < 0.002f && Math.abs(scrollVel) < 0.002f) {
                scrollF = target;
                scrollVel = 0f;
            }
        }

        drawBackdrop(c, w, h, idx, t, sys);

        float cx = w / 2f;
        float coverCy = h * 0.255f;
        float coverS = Math.min(Math.min(w * 0.50f, h * 0.28f), Icons.dp(getContext(), 220));
        float yaw = tiltYaw * 10f + dragYaw;
        float pitch = tiltPitch * 6f + dragPitch;

        drawDissc(c, cx, coverCy, coverS, yaw, pitch, sys, t);

        if (state != STATE_READY) {
            drawHint(c, w, h, idx);
            if (isShown()) postInvalidateOnAnimation();
            return;
        }

        // ---------- 歌词走马灯 ----------
        float base = Math.min(Math.min(w * 0.070f, h * 0.050f), Icons.dp(getContext(), 30)) * scaleMul;
        float gap = base * 2.05f;
        float cy = h * 0.665f;
        float maxW = w * 0.86f;
        ensureFit(base, maxW);

        int from = (int) Math.floor(scrollF - 2.4f);
        int to = (int) Math.ceil(scrollF + 2.4f);
        from = Math.max(0, from);
        to = Math.min(lines.size() - 1, to);

        for (int i = from; i <= to; i++) {
            if (i == idx) continue;          // 当前句最后画，压在最上层
            drawSideLine(c, i, cx, cy, gap, base, maxW, sys);
        }
        if (idx >= 0 && idx < lines.size()) {
            drawCurrentLine(c, idx, cx, cy, gap, base, maxW, t, sys);
        }

        if (isShown()) postInvalidateOnAnimation();
    }

    // ---------- 背景：深色渐变 + 两团游走的光雾 ----------
    private void drawBackdrop(Canvas c, int w, int h, int idx, long t, long sys) {
        if (bgGrad == null || bgW != w || bgH != h || bgAccent != accent) {
            bgW = w;
            bgH = h;
            bgAccent = accent;
            int top = mix(0xFF15141C, accent, 0.14f);
            top = mix(top, 0xFF0B0C11, 0.35f);
            bgGrad = new LinearGradient(0, 0, 0, h, new int[]{top, 0xFF0A0A0F, 0xFF060609},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        }
        fill.setShader(bgGrad);
        c.drawRect(0, 0, w, h, fill);
        fill.setShader(null);

        int gr = (int) (Math.max(w, h) * 0.62f);
        if (glowA == null || glowR != gr || glowAccent != accent) {
            glowR = gr;
            glowAccent = accent;
            int a = (accent & 0x00FFFFFF);
            glowA = new RadialGradient(0, 0, gr, new int[]{(a | 0x3A000000), (a | 0x12000000), 0x00000000},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            glowB = new RadialGradient(0, 0, gr, new int[]{(a | 0x2A000000),
                    (mix(a, 0xFF4C6FFF, 0.5f) | 0x12000000), 0x00000000},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        }
        float clk = animClock;
        float ax = (float) (w * 0.28f + Math.sin(clk * 0.00022) * w * 0.20f + tiltYaw * w * 0.05f);
        float ay = (float) (h * 0.12f + Math.cos(clk * 0.00018) * h * 0.10f + tiltPitch * h * 0.03f);
        int save = c.save();
        c.translate(ax, ay);
        fill.setShader(glowA);
        c.drawCircle(0, 0, gr, fill);
        c.restoreToCount(save);

        save = c.save();
        c.translate((float) (w * 0.80f - Math.sin(clk * 0.00016) * w * 0.16f - tiltYaw * w * 0.04f),
                (float) (h * 0.78f + Math.cos(clk * 0.00020) * h * 0.08f));
        fill.setShader(glowB);
        c.drawCircle(0, 0, gr, fill);
        c.restoreToCount(save);
        fill.setShader(null);
    }

    // ---------- 封面：光环 + 浮动的唱片卡 ----------
    private void drawDissc(Canvas c, float cx, float cy, float s, float yaw, float pitch, long sys, long t) {
        float kick = Math.max(0f, 1f - (sys - kickAt) / 420f);
        float bump = kick * kick;                                // 换句时轻轻放大一下
        float breathe = 1f + 0.010f * (float) Math.sin(animClock * 0.0013);
        float floatY = (float) Math.sin(animClock * 0.0011) * Icons.dp(getContext(), 4);
        float scale = breathe + bump * 0.05f;
        float cyc = cy + floatY;
        float half = s * scale * 0.5f;
        float rad = half * 1.62f;                                // 光环半径

        // 底部落影
        fill.setShader(new RadialGradient(cx, cyc + half * 1.05f, half * 1.05f,
                new int[]{0x66000000, 0x22000000, 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        int sv = c.save();
        c.translate(0, cyc + half * 0.55f);
        c.scale(1f, 0.34f);
        c.drawCircle(cx, 0, half * 1.15f, fill);
        c.restoreToCount(sv);
        fill.setShader(null);

        // 光环（随进度转 + 当前进度点）
        if (ringSweep == null || ringAccent != accent) {
            ringAccent = accent;
            int a = accent & 0x00FFFFFF;
            ringSweep = new SweepGradient(0, 0, new int[]{
                    (a | 0x00000000), (a | 0xCC000000), (mix(a, 0xFFFFFFFF, 0.45f) | 0xF0000000),
                    (a | 0x99000000), (a | 0x00000000)},
                    new float[]{0f, 0.35f, 0.62f, 0.85f, 1f});
        }
        sv = c.save();
        c.translate(cx, cyc);
        c.rotate(spin);
        stroke.setShader(ringSweep);
        stroke.setStrokeWidth(Math.max(Icons.dp(getContext(), 2.2f), s * 0.016f));
        stroke.setColor(0xFFFFFFFF);
        c.drawCircle(0, 0, rad, stroke);
        stroke.setShader(null);
        c.restoreToCount(sv);

        // 进度点沿光环走（从 12 点顺时针）
        float prog = 0f;
        if (durationMs > 0) prog = Math.max(0f, Math.min(1f, t / (float) durationMs));
        double ang = Math.toRadians(-90f + prog * 360f);
        float px = cx + (float) Math.cos(ang) * rad;
        float py = cyc + (float) Math.sin(ang) * rad;
        fill.setColor(0x33FFFFFF);
        c.drawCircle(px, py, Icons.dp(getContext(), 6.5f), fill);
        fill.setColor(mix(accent, 0xFFFFFFFF, 0.55f));
        c.drawCircle(px, py, Icons.dp(getContext(), 3.2f), fill);

        // 唱片卡（带 3D 倾斜）
        sv = c.save();
        cam.save();
        cam.rotateX(-pitch);
        cam.rotateY(yaw);
        cam.getMatrix(mtx);
        cam.restore();
        mtx.preTranslate(-cx, -cyc);
        mtx.postTranslate(cx, cyc);
        c.concat(mtx);

        rect.set(cx - half, cyc - half, cx + half, cyc + half);
        float cr = half * 0.30f;                                 // 大圆角「唱片封套」
        path.reset();
        path.addRoundRect(rect, cr, cr, Path.Direction.CW);
        c.save();
        c.clipPath(path);

        if (cover != null && !cover.isRecycled()) {
            // centerCrop
            int bw = cover.getWidth(), bh = cover.getHeight();
            float sc = Math.max(s * scale / bw, s * scale / bh);
            int cw = (int) Math.min(bw, (s * scale) / sc);
            int ch2 = (int) Math.min(bh, (s * scale) / sc);
            int sx = (bw - cw) / 2, sy = (bh - ch2) / 2;
            srcRect.set(sx, sy, sx + cw, sy + ch2);
            dstRect.set(rect);
            c.drawBitmap(cover, srcRect, dstRect, bmpPaint);
        } else {
            fill.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    new int[]{mix(0xFF2A2A36, accent, 0.45f), 0xFF16161E}, null, Shader.TileMode.CLAMP));
            c.drawRect(rect, fill);
            fill.setShader(null);
        }
        // 顶部高光 + 底部压暗，让封面有点玻璃质感
        fill.setShader(new LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
                new int[]{0x26FFFFFF, 0x00FFFFFF, 0x00000000, 0x3D000000},
                new float[]{0f, 0.32f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, fill);
        fill.setShader(null);
        c.restore();

        stroke.setColor(0x33FFFFFF);
        stroke.setStrokeWidth(Math.max(1f, Icons.dp(getContext(), 1f)));
        c.drawRoundRect(rect, cr, cr, stroke);

        // 换句瞬间：一圈从封面扩散出去的光
        if (kick > 0f) {
            float u = 1f - kick;
            stroke.setColor((accent & 0x00FFFFFF) | (((int) (110 * kick * kick)) << 24));
            stroke.setStrokeWidth(Math.max(1f, Icons.dp(getContext(), 1.6f)));
            float rr = half * (1.12f + u * 0.42f);
            c.drawRoundRect(cx - rr, cyc - rr, cx + rr, cyc + rr, rr * 0.30f, rr * 0.30f, stroke);
        }
        c.restoreToCount(sv);
    }

    // ---------- 每行文本的宽度适配（太长就缩字号，保证单行不裁） ----------
    private void ensureFit(float base, float maxW) {
        if (fit.length != lines.size()) fit = new float[lines.size()];
        if (Math.abs(fitBase - base) < 0.01f && Math.abs(fitW - maxW) < 0.5f) return;
        fitBase = base;
        fitW = maxW;
        text.setTextSize(base);
        text.setFakeBoldText(true);
        for (int i = 0; i < lines.size(); i++) {
            float w = text.measureText(lines.get(i)[1]);
            fit[i] = w > maxW && w > 0 ? maxW / w : 1f;
        }
    }

    private void drawSideLine(Canvas c, int i, float cx, float cy, float gap, float base,
                              float maxW, long sys) {
        float d = i - scrollF;
        float ad = Math.abs(d);
        if (ad > 2.45f) return;
        float y = cy + d * gap;
        float sc = 1f / (1f + 0.24f * ad);
        float a = ad <= 0.30f ? 1f : Math.max(0.08f, 1f - (ad - 0.30f) * 0.36f);

        float size = base * sc * fit[i];
        text.setTextSize(size);
        text.setFakeBoldText(ad < 0.8f);
        text.setShader(null);
        text.setShadowLayer(0, 0, 0, 0);
        text.setColor(0xFFF1F3F7);
        text.setAlpha((int) (a * 150));
        float tw = text.measureText(lines.get(i)[1]);
        if (tw > maxW * 1.02f) {
            // 极端情况：字号已经缩过，仍略超就靠 clip 收边
            int sv = c.save();
            c.clipRect(cx - maxW / 2f, y - gap, cx + maxW / 2f, y + gap);
            c.drawText(lines.get(i)[1], cx, y, text);
            c.restoreToCount(sv);
        } else {
            c.drawText(lines.get(i)[1], cx, y, text);
        }
    }

    private void drawCurrentLine(Canvas c, int i, float cx, float cy, float gap, float base,
                                 float maxW, long t, long sys) {
        String str = lines.get(i)[1];
        float d = i - scrollF;
        float ad = Math.abs(d);
        float sc = 1f / (1f + 0.24f * ad);
        // 换句回弹：从 1.06 落回 1，带一点过冲
        float since = (sys - lineAt) / 1000f;
        float pop = 0f;
        if (since < 0.6f) {
            float k = since / 0.6f;
            pop = 0.055f * (float) Math.exp(-4.2 * k) * (float) Math.cos(k * 9.5f);
        }
        sc *= (1f + pop);
        float y = cy + d * gap;
        float size = base * sc * fit[i];

        // 换句时的柔光扩散（在字后面）
        if (since >= 0f && since < 0.55f) {
            float u = since / 0.55f;
            float rx = maxW * (0.22f + u * 0.30f);
            float ry = size * (1.30f + u * 0.85f);
            fill.setShader(new RadialGradient(cx, y - size * 0.32f, Math.max(rx, ry),
                    new int[]{(accent & 0x00FFFFFF) | (((int) (56 * (1f - u) * (1f - u))) << 24), 0x00000000},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            int sv = c.save();
            c.translate(cx, y - size * 0.32f);
            c.scale(1f, ry / Math.max(rx, ry));
            c.translate(-cx, -(y - size * 0.32f));
            c.drawCircle(cx, y - size * 0.32f, Math.max(rx, ry), fill);
            c.restoreToCount(sv);
            fill.setShader(null);
        }

        text.setTextSize(size);
        text.setFakeBoldText(true);
        text.setShader(null);

        float tw = text.measureText(str);
        boolean clip = tw > maxW * 1.02f;
        int lock = -1;
        if (clip) {
            lock = c.save();
            c.clipRect(cx - maxW / 2f, y - gap * 1.5f, cx + maxW / 2f, y + gap * 0.9f);
        }

        // 1) 未唱部分：半透明白
        text.setColor(0xFFFFFFFF);
        text.setAlpha(150);
        text.setShadowLayer(Icons.dp(getContext(), 6), 0, Icons.dp(getContext(), 1.5f), 0x80000000);
        c.drawText(str, cx, y, text);

        // 2) 已唱部分：主色提亮，从左到右裁着画过去
        float prog = progressOf(i, t);
        if (prog > 0.001f) {
            float left = cx - tw / 2f;
            int sv = c.save();
            c.clipRect(left - 2f, y - size * 2.2f, left + tw * prog + 1f, y + size * 1.2f);
            text.setAlpha(255);
            text.setColor(mix(accent, 0xFFFFFFFF, 0.42f));
            text.setShadowLayer(Icons.dp(getContext(), 10), 0, 0, (accent & 0x00FFFFFF) | 0x66000000);
            c.drawText(str, cx, y, text);
            c.restoreToCount(sv);
        }
        text.setShadowLayer(0, 0, 0, 0);

        // 3) 唱到哪：句下一条跟着走的细线
        if (tw > 1f) {
            float lineW = Math.min(tw, maxW) * 0.72f;
            float lx = cx - lineW / 2f;
            float ly = y + size * 0.62f;
            float th = Math.max(Icons.dp(getContext(), 2f), size * 0.045f);
            stroke.setStrokeWidth(th);
            stroke.setColor(0x26FFFFFF);
            c.drawLine(lx, ly, lx + lineW, ly, stroke);
            stroke.setColor(mix(accent, 0xFFFFFFFF, 0.30f));
            stroke.setAlpha(230);
            c.drawLine(lx, ly, lx + lineW * prog, ly, stroke);
            stroke.setAlpha(255);
        }

        if (clip && lock >= 0) c.restoreToCount(lock);
    }

    private void drawHint(Canvas c, int w, int h, int idx) {
        float cx = w / 2f;
        float cy = h * 0.66f;
        text.setShader(null);
        text.setShadowLayer(0, 0, 0, 0);
        text.setFakeBoldText(false);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(Icons.dp(getContext(), 13.5f));
        text.setColor(0xFFFFE9DB);
        if (state == STATE_LOADING) {
            int dots = 1 + (int) ((SystemClock.uptimeMillis() / 380) % 3);
            StringBuilder sb = new StringBuilder("正在找歌词");
            for (int i = 0; i < dots; i++) sb.append("·");
            text.setAlpha(150);
            c.drawText(sb.toString(), cx, cy, text);
        } else {
            text.setAlpha(180);
            c.drawText("这首歌还没有歌词 · 点一下重试", cx, cy, text);
            if (source != null && !source.isEmpty()) {
                text.setTextSize(Icons.dp(getContext(), 11f));
                text.setAlpha(90);
                c.drawText("歌词来源 · " + source, cx, cy + Icons.dp(getContext(), 22), text);
            }
        }
        text.setTextAlign(Paint.Align.CENTER);
    }

    // ==================== 工具 ====================

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int mix(int a, int b, float t) {
        t = clamp(t, 0f, 1f);
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.rgb((int) (ar + (br - ar) * t), (int) (ag + (bg - ag) * t),
                (int) (ab + (bb - ab) * t));
    }

    // ==================== 触摸：拖一下封面会晃；点其它句直接跳过去 ====================

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                lastX = downX;
                lastY = downY;
                lastMoveAt = SystemClock.uptimeMillis();
                dragging = true;
                moved = false;
                yawVel = 0f;
                pitchVel = 0f;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = e.getX(), y = e.getY();
                float dx = x - downX, dy = y - downY;
                if (!moved && (Math.abs(dx) > Icons.dp(getContext(), 6) || Math.abs(dy) > Icons.dp(getContext(), 6))) {
                    moved = true;
                }
                if (moved) {
                    float stepX = x - lastX;
                    float stepY = y - lastY;
                    long dt = Math.max(8, SystemClock.uptimeMillis() - lastMoveAt);
                    dragYaw = clamp(dragYaw + stepX * 0.22f, -34f, 34f);
                    dragPitch = clamp(dragPitch + stepY * 0.12f, -16f, 16f);
                    yawVel = clamp(stepX * 0.22f * 16f / dt, -3.0f, 3.0f);
                    pitchVel = clamp(stepY * 0.12f * 16f / dt, -1.8f, 1.8f);
                    lastX = x;
                    lastY = y;
                    lastMoveAt = SystemClock.uptimeMillis();
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                dragging = false;
                if (!moved && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    yawVel = 0f;
                    pitchVel = 0f;
                    if (state == STATE_EMPTY) {
                        if (onRetry != null) onRetry.run();
                    } else if (state == STATE_READY) {
                        boolean hit = false;
                        if (onSeek != null && !lines.isEmpty()) {
                            int w = getWidth();
                            int h = getHeight();
                            float base = Math.min(Math.min(w * 0.070f, h * 0.050f), Icons.dp(getContext(), 30)) * scaleMul;
                            float gap = base * 2.05f;
                            float cy = h * 0.665f;
                            int cur = Math.max(0, indexAt(now()));
                            cur = Math.min(cur, lines.size() - 1);
                            int slot = cur + Math.round((e.getY() - cy) / gap);
                            if (slot >= 0 && slot < lines.size() && slot != cur) {
                                float slotY = cy + (slot - cur) * gap;
                                if (Math.abs(e.getY() - slotY) < gap * 0.46f) {
                                    Haptics.tap(FoliaStageView.this);
                                    onSeek.onSeek(time(slot));
                                    hit = true;
                                }
                            }
                        }
                        if (!hit && onTap != null) onTap.run();
                    } else if (onTap != null) {
                        onTap.run();
                    }
                    performClick();
                }
                return true;
            }
            default:
                return super.onTouchEvent(e);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}