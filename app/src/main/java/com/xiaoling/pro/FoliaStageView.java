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
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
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
 * Folia 3D 歌词舞台（第三版：真 3D 空间）。
 *
 * 上一版还是「屏幕平面上排字，再加一点 rotateX 摇摆」，说不上是 3D。
 * 这一版把舞台当成一个有纵深的空间来画：
 *
 *  1) 封面是一块悬在空中的玻璃唱片板：带透视的 rotateX/rotateY、随重力摇，
 *     底下有会跟着歪的落影，身后还有一条按进度走的 3D 光环（前半圈在板前、后半圈被板挡住）；
 *  2) 歌词是一列绕在圆柱上的平面：当前句在最前，上下句向后倒、往后缩、变模糊，
 *     换句时整列在 3D 里滚过去，而不是平面平移；
 *  3) 近处和远处各有一层浮尘，倾斜手机 / 拖动时近层走得快、远层走得慢（视差）；
 *  4) 用手指拖可以把这个空间转起来，松手带惯性回弹；手机倾斜也会带一点偏航。
 *
 * 逐字染色改按「真实演唱时长」算（LyricTiming），间奏再长字也不会慢慢爬。
 */
public class FoliaStageView extends View implements SensorEventListener {

    private static final int STATE_LOADING = 0;
    private static final int STATE_READY = 1;
    private static final int STATE_EMPTY = 2;

    private final List<String[]> lines = new ArrayList<>();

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

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint deco = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Camera camera = new Camera();
    private final Matrix matrix = new Matrix();
    private final Matrix m3 = new Matrix();
    private final RectF tmpRect = new RectF();
    private final RectF oval = new RectF();
    private final Path clipPath = new Path();

    private Bitmap cover;

    /** 3D 姿态：drag 是手指拖出来的角度，tilt 是重力给的角度，都做低通 */
    private float yawDrag = 0f, pitchDrag = 0f;
    private float yawVel = 0f, pitchVel = 0f;
    private float tiltYaw = 0f, tiltPitch = 0f;
    private float downX = 0f, downY = 0f;
    private float lastX = 0f, lastY = 0f;
    private long lastMoveAt = 0;
    private boolean dragging = false;
    private boolean moved = false;
    private SensorManager sm;
    private boolean sensorOn = false;
    /** 陀螺仪甩动：角速度积分成一个短时偏移，松手/静止后自己回中 */
    private float gyroYaw = 0f, gyroPitch = 0f;
    private long lastGyroAt = 0L;

    /** 滚动位置（连续值），换句时用弹簧在 3D 里滚过去 */
    private float scrollF = -1f;
    private float scrollVel = 0f;
    private int lastIdx = -1;
    /** 换句时的一圈 3D 涟漪 */
    private int rippleIdx = -1;
    private long rippleAt = 0L;
    /** 动画钟：暂停时走得慢，呼吸/浮尘不会僵死也不会乱窜 */
    private long lastFrameAt = 0L;
    private float animClock = 0f;
    private final Matrix glowMat = new Matrix();
    private RadialGradient accentHalo;
    private static final float HALO_R = 100f;
    /** 切歌时唱片板翻进来的一次性动画 */
    private long kickAt = 0;

    private Layout cached;
    private int cachedLine = -1;
    private int cachedWidth = 0;
    private int cachedHeight = 0;
    private float cachedBase = 0;

    private Runnable onRetry;
    private Runnable onTap;
    private OnSeekListener onSeek;
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PorterDuffXfermode dstOut = new PorterDuffXfermode(PorterDuff.Mode.DST_OUT);
    private LinearGradient reflGrad;
    private float reflTop = -1f, reflBottom = -1f;
    /** 倒影预渲染缓存：只有尺寸变了才重做 */
    private Bitmap reflBmp;
    private float reflKey = -1f;
    /** 板面三个渐变按尺寸/位置缓存，避免每帧 new */
    private LinearGradient shineGrad, shadeGrad, edgeGrad;
    private float gradKey = -1f, gradCx = -1f, gradCy = -1f;
    private int gradAccent = 0;
    /** 背景柔光缓存 */
    private RadialGradient auraGrad1, auraGrad2;
    private int auraW = -1, auraH = -1, auraAccent = 0;
    private final Rect srcRect = new Rect();

    public interface OnSeekListener {
        void onSeek(long ms);
    }

    public FoliaStageView(Context c) {
        super(c);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setSubpixelText(true);
        glowPaint.setTextAlign(Paint.Align.LEFT);
        glowPaint.setTypeface(paint.getTypeface());
        glowPaint.setSubpixelText(true);
        // 相机拉近一点，透视（近大远小）才明显，3D 感就是从这里来的
        camera.setLocation(0, 0, -6.5f);
    }

    // ---------------- 对外接口 ----------------

    public void setOnRetryListener(Runnable r) {
        onRetry = r;
    }

    public void setOnTapListener(Runnable r) {
        onTap = r;
    }

    /** 点非当前句的歌词 → 直接跳到那一句的时间 */
    public void setOnSeekListener(OnSeekListener l) {
        onSeek = l;
    }

    public void setAccent(int color) {
        accent = color;
        accentHalo = null;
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
        cached = null;
        invalidate();
    }

    public void clear() {
        lines.clear();
        state = STATE_LOADING;
        cached = null;
        scrollF = -1f;
        lastIdx = -1;
        invalidate();
    }

    public void setEmpty() {
        lines.clear();
        state = STATE_EMPTY;
        cached = null;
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
        cached = null;
        scrollF = -1f;
        scrollVel = 0f;
        lastIdx = -1;
        rippleIdx = -1;
        kickAt = SystemClock.uptimeMillis();
        invalidate();
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        invalidate();
    }

    public void setPosition(long ms, boolean isPlaying) {
        long nowAt = SystemClock.uptimeMillis();
        long elapsed = playing ? nowAt - baseAt : 0;
        long predicted = basePos + elapsed;   // 只跟「不含 offset 的播放位置」比
        if (!isPlaying || !playing) {
            // 暂停 / 刚从暂停恢复：直接认上报值
            basePos = ms;
            baseAt = nowAt;
            playing = isPlaying;
            invalidate();
            return;
        }
        long diff = ms - predicted;
        if (diff > 420 || diff < -700) {
            // 拖动、卡过、刚切歌：硬对齐
            basePos = ms;
        } else if (diff > 0) {
            // 小偏差追 60%，两拍内收敛，又不会每 170ms 硬跳一下
            basePos = predicted + (long) (diff * 0.6);
        } else {
            // 上报位置落到预测后面：先不退，等播放器追上来，歌词不回跳
            basePos = predicted;
        }
        baseAt = nowAt;
        invalidate();
    }

    /** 拖动进度条后用这个：无条件接受，不做单调钳制 */
    public void resetPosition(long ms, boolean isPlaying) {
        basePos = ms;
        baseAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        invalidate();
    }

    // ---------------- 生命周期 & 重力 ----------------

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

    /** 只有 Folia 真显示在屏幕上时才监听重力，切回普通播放器就关掉，不白耗电 */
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
                    // 陀螺仪给的是角速度：快速转一下手机，舞台会「甩」过去再回中，
                    // 比重力倾角灵敏得多，也更像真的把一个立体舞台拿在手里。
                    Sensor g = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
                    if (g != null) sm.registerListener(this, g, SensorManager.SENSOR_DELAY_GAME);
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
        if (e == null || e.values == null || e.values.length < 2) return;
        if (e.sensor != null && e.sensor.getType() == Sensor.TYPE_GYROSCOPE && e.values.length >= 3) {
            long nowAt = SystemClock.uptimeMillis();
            float dt = lastGyroAt == 0L ? 0.016f
                    : Math.max(0.004f, Math.min(0.05f, (nowAt - lastGyroAt) / 1000f));
            lastGyroAt = nowAt;
            // 角速度积分成角度偏移，收紧一点，晃而不晕
            gyroYaw = clamp(gyroYaw - e.values[1] * 62f * dt, -20f, 20f);
            gyroPitch = clamp(gyroPitch + e.values[0] * 40f * dt, -13f, 13f);
            return;
        }
        float ax = e.values[0];
        float ay = e.values[1];
        // 侧倾 → 偏航；前后倾（相对 45° 的中间姿态）→ 俯仰，范围都收得很小，晃而不晕
        float ty = clamp(ax / 9.81f, -1f, 1f);
        float tp = clamp((ay - 4.9f) / 9.81f, -1f, 1f);
        tiltYaw += (ty - tiltYaw) * 0.16f;
        tiltPitch += (tp - tiltPitch) * 0.16f;
        if (Math.abs(ty - tiltYaw) < 0.004f) tiltYaw = ty;
        if (Math.abs(tp - tiltPitch) < 0.004f) tiltPitch = tp;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ---------------- 时间 ----------------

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
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (time(i) <= ms) idx = i;
            else break;
        }
        return idx;
    }

    // ---------------- 绘制 ----------------

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        long t = now();
        long sys = SystemClock.uptimeMillis();
        long dt = lastFrameAt == 0 ? 16 : Math.max(0, Math.min(50, sys - lastFrameAt));
        lastFrameAt = sys;
        animClock += dt * (playing ? 1f : 0.35f);
        long an = (long) animClock;

        // 姿态弹簧：手指惯性 + 慢慢回弹
        if (!dragging) {
            yawVel += (0f - yawDrag) * 0.055f;
            pitchVel += (0f - pitchDrag) * 0.06f;
            yawVel *= 0.90f;
            pitchVel *= 0.90f;
            yawDrag += yawVel;
            pitchDrag += pitchVel;
            if (Math.abs(yawDrag) < 0.02f && Math.abs(yawVel) < 0.02f) {
                yawDrag = 0f;
                yawVel = 0f;
            }
            if (Math.abs(pitchDrag) < 0.02f && Math.abs(pitchVel) < 0.02f) {
                pitchDrag = 0f;
                pitchVel = 0f;
            }
        }
        // 陀螺仪偏移自己回中：甩一下就回，不长期歪着
        if (!dragging) {
            gyroYaw *= 0.94f;
            gyroPitch *= 0.94f;
            if (Math.abs(gyroYaw) < 0.02f) gyroYaw = 0f;
            if (Math.abs(gyroPitch) < 0.02f) gyroPitch = 0f;
        }
        // 常驻摇摆会让整块画面永远在动，盯着歌词看反而晃眼，而且每帧都在重绘。
        // 现在静止就是静止，只有重力 + 陀螺仪 + 手指会带动它。
        float idleYaw = 0f;
        float idlePitch = 0f;
        float yaw = idleYaw + tiltYaw * 9.0f + yawDrag + gyroYaw;
        float pitch = idlePitch + tiltPitch * 4.5f + pitchDrag + gyroPitch;

        float cx = w / 2f;
        float base = Math.min(Math.min(w * 0.112f, h * 0.085f), Icons.dp(getContext(), 44)) * scaleMul;
        float slab = Math.min(Math.min(w * 0.40f, h * 0.30f), Icons.dp(getContext(), 250));
        float slabCy = h * 0.255f;
        float cyLine = h * 0.685f;

        drawAurora(c, cx, w, h, an, yaw, pitch);

        int idx = 0;
        if (state == STATE_READY) {
            idx = indexAt(t);
            if (idx < 0) idx = 0;
            if (idx != lastIdx) {
                if (lastIdx >= 0) {
                    rippleIdx = idx;
                    rippleAt = sys;
                }
                lastIdx = idx;
            }
            if (scrollF < -0.5f) {
                scrollF = idx;
                scrollVel = 0f;
            }
            // 二价弹簧：换句时整列在 3D 里滚到位，系数拉高到 ~260ms 内到位，不再慢半拍
            scrollVel = (scrollVel + (idx - scrollF) * 0.26f) * 0.52f;
            scrollF += scrollVel;
            if (Math.abs(idx - scrollF) < 0.003f && Math.abs(scrollVel) < 0.003f) {
                scrollF = idx;
                scrollVel = 0f;
            }
        }

        // 逐字跳动已去掉：每帧都要临时 layout 一行再遍历逐字时间，白烧 CPU，
        // 换来的那 1.8% 缩放几乎看不出来，还会抢走歌词的刷帧预算。
        drawSlabStage(c, cx, slabCy, slab, yaw, pitch, sys, an, Math.max(0, t), 0f);

        if (state != STATE_READY) {
            drawHint(c, w, h);
            if (isShown()) postInvalidateOnAnimation();
            return;
        }

        // 换句涟漪：以当前句为中心，一圈很淡的椭圆光晕在 3D 里扩开
        if (rippleIdx == idx) {
            float u = (sys - rippleAt) / 360f;
            if (u >= 0f && u < 1f) {
                float rx = base * (2.6f + u * 2.2f);
                float ry = base * (0.62f + u * 0.60f);
                deco.setShader(null);
                deco.setStyle(Paint.Style.STROKE);
                deco.setStrokeWidth(Math.max(1f, base * 0.045f));
                deco.setColor((accent & 0x00FFFFFF) | (((int) (34 * (1f - u) * (1f - u))) << 24));
                c.drawOval(cx - rx, cyLine - ry, cx + rx, cyLine + ry, deco);
                deco.setStyle(Paint.Style.FILL);
                deco.setAlpha(255);
            } else if (u >= 1f) {
                rippleIdx = -1;
            }
        }

        float gap = base * 2.12f;

        int lo = Math.max(0, idx - 3);
        int hi = Math.min(lines.size(), idx + 4);
        for (int i = lo; i < hi; i++) {
            float d = i - scrollF;
            float ad = Math.abs(d);
            if (ad > 2.7f) continue;
            String text = lines.get(i)[1];
            if (text == null || text.trim().isEmpty()) continue;

            float y = cyLine + d * gap;
            float ang = clamp(-d * 20f, -58f, 58f);
            float deepYaw = yaw * (0.40f + Math.min(1f, ad) * 0.55f)
                    + clamp(-d * 12f, -26f, 26f);
            float sc = 1f - Math.min(ad, 2.7f) * 0.085f * (1f + Math.abs(pitch) * 0.02f);

            long start = time(i);
            long nextStart = i + 1 < lines.size() ? time(i + 1) : start + 4800;
            boolean isCur = i == idx;
            // 当前句出现即满不透明：以前前 420ms 只有 35% 亮度 + 逐字延迟淡入，
            // 表现出来就是「歌词慢半拍」。现在只保留极短的 90ms 微放大，不做透明度渐入。
            float enter = 1f;
            if (isCur && t >= start && t - start < 90) {
                enter = clamp((t - start) / 90f, 0f, 1f);
            }

            matrix.reset();
            camera.save();
            camera.rotateX(ang);
            camera.rotateY(deepYaw * 0.55f);
            camera.getMatrix(m3);
            camera.restore();
            m3.preTranslate(-cx, -y);
            m3.postTranslate(cx, y);
            float pop = isCur ? (0.975f + 0.025f * enter) : 1f;
            m3.postScale(sc * pop, sc * pop, cx, y);

            int save = c.save();
            c.concat(m3);

            if (isCur) {
                Layout lay = layoutFor(idx, base, w, h);
                if (lay != null) {
                    drawLine(c, lay, t, start, nextStart, base, isCur, 1f);
                }
            } else {
                drawNeighbor3d(c, text, cx, y, base, ad, yaw);
            }
            c.restoreToCount(save);
        }

        drawDust(c, cx, w, h, an, yaw, pitch, true);

        // 左下角一行很小的来源字，不抢戏
        if (source != null && !source.isEmpty()) {
            paint.setMaskFilter(null);
            paint.setShader(null);
            paint.setShadowLayer(0, 0, 0, 0);
            paint.setFakeBoldText(false);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(Icons.dp(getContext(), 9.5f));
            paint.setColor(0x44FFFFFF);
            c.drawText(source, Icons.dp(getContext(), 16), h - Icons.dp(getContext(), 6), paint);
            paint.setAlpha(255);
        }

        if (isShown()) postInvalidateOnAnimation();
    }

    // ---------------- 唱片板 / 光环 ----------------

    /** 把封面压成一张「越往下越淡」的倒影小图，一次做好反复用 */
    private Bitmap buildReflection(Bitmap src, int w) {
        try {
            int h = Math.max(12, Math.round(w * 0.42f));
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cc = new Canvas(out);
            int vw = src.getWidth(), vh = src.getHeight();
            int side = Math.min(vw, vh);
            android.graphics.Rect s = new android.graphics.Rect(
                    (vw - side) / 2, (vh - side) / 2, (vw + side) / 2, (vh + side) / 2);
            android.graphics.RectF dst = new android.graphics.RectF(0, 0, w, w);
            bmpPaint.setAlpha(104);
            cc.drawBitmap(src, s, dst, bmpPaint);
            bmpPaint.setAlpha(255);
            Paint fade = new Paint();
            fade.setShader(new LinearGradient(0, 0, 0, h, 0x00FFFFFF, 0xFFFFFFFF,
                    Shader.TileMode.CLAMP));
            fade.setXfermode(dstOut);
            cc.drawRect(0, 0, w, h, fade);
            fade.setXfermode(null);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private void drawSlabStage(Canvas c, float cx, float cy, float size, float yaw, float pitch,
                               long sys, long an, long pos, float beat) {
        size *= 1f + 0.018f * beat;
        float half = size / 2f;

        // 身后的暖光：跟着封面主色走
        deco.setShader(new RadialGradient(cx, cy, size * (1.15f + 0.10f * beat),
                (accent & 0x00FFFFFF) | ((int) ((0x3A + 0x22 * beat)) << 24), 0x00000000,
                Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, size * 1.15f, deco);
        deco.setShader(null);

        // 地面落影：板往哪边歪，影子就往反方向偏
        float shX = cx - yaw * size * 0.012f;
        float shY = cy + half * 1.42f + pitch * size * 0.004f;
        float shW = size * (0.86f - Math.abs(pitch) * 0.006f);
        c.save();
        c.scale(1f, 0.30f, shX, shY);
        deco.setShader(new RadialGradient(shX, shY, shW * 0.5f,
                0x66000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(shX, shY, shW * 0.5f, deco);
        deco.setShader(null);
        c.restore();

        // 光环：按歌曲进度点亮的 3D 椭圆轨道，前半圈在板前、后半圈在板后
        float ringR = size * 0.78f;
        float frac = durationMs > 0 ? clamp(pos / (float) durationMs, 0f, 1f) : 0f;
        drawOrbit(c, cx, cy + half * 0.10f, ringR, frac, true);

        // 唱片板本体
        float spinIn = 0f;
        float scaleIn = 1f;
        long k = sys - kickAt;
        if (k >= 0 && k < 420) {
            float u = k / 420f;
            float e = 1f - (1f - u) * (1f - u);
            spinIn = -20f * (1f - e);
            scaleIn = 0.94f + 0.06f * e;
        }

        float ry = yaw + spinIn;
        camera.save();
        camera.rotateX(pitch);
        camera.rotateY(ry);
        camera.getMatrix(matrix);
        camera.restore();
        matrix.preTranslate(-cx, -cy);
        matrix.postTranslate(cx, cy);
        matrix.postScale(scaleIn, scaleIn, cx, cy);

        // 台面倒影：预渲染成一张小图，别再每帧 saveLayer + DST_OUT。
        // 一次离屏合成差不多等于画二十遍封面，低端机上那点「小卡」就是它。
        if (cover != null && !cover.isRecycled() && cover.getWidth() > 0) {
            int rw = Math.max(24, Math.round(size));
            if (reflBmp == null || reflKey != size) {
                reflBmp = buildReflection(cover, rw);
                reflKey = size;
            }
            if (reflBmp != null && !reflBmp.isRecycled()) {
                bmpPaint.setAlpha(255);
                c.drawBitmap(reflBmp, cx - rw / 2f, cy + half * 1.06f, bmpPaint);
            }
        }

        int save = c.save();
        c.concat(matrix);

        tmpRect.set(cx - half, cy - half, cx + half, cy + half);
        float rad = size * 0.085f;
        clipPath.reset();
        clipPath.addRoundRect(tmpRect, rad, rad, Path.Direction.CW);

        // 厚度：底下垫一层向下错开一点的暗玻璃边，板子就不是一张纸片了
        deco.setShader(null);
        deco.setStyle(Paint.Style.FILL);
        deco.setColor(0x88000000);
        c.drawRoundRect(cx - half, cy - half + size * 0.024f, cx + half, cy + half + size * 0.024f,
                rad, rad, deco);

        c.save();
        c.clipPath(clipPath);

        if (cover != null && !cover.isRecycled() && cover.getWidth() > 0) {
            float vw = cover.getWidth(), vh = cover.getHeight();
            float side = Math.min(vw, vh);
            float sx = (vw - side) / 2f, sy = (vh - side) / 2f;
            tmpRect.set(cx - half, cy - half, cx + half, cy + half);
            android.graphics.Rect src = new android.graphics.Rect(
                    (int) sx, (int) sy, (int) (sx + side), (int) (sy + side));
            c.drawBitmap(cover, src, tmpRect, bmpPaint);
        } else {
            LinearGradient g = new LinearGradient(cx - half, cy - half, cx + half, cy + half,
                    mix(accent, 0xFFFFFFFF, 0.30f), mix(accent, 0xFF14100E, 0.62f),
                    Shader.TileMode.CLAMP);
            deco.setShader(g);
            deco.setStyle(Paint.Style.FILL);
            c.drawRect(cx - half, cy - half, cx + half, cy + half, deco);
            deco.setShader(null);
            // 唱片纹
            deco.setStyle(Paint.Style.STROKE);
            deco.setStrokeWidth(Math.max(1f, size * 0.004f));
            for (int i = 1; i <= 4; i++) {
                deco.setColor(0x22FFFFFF);
                c.drawCircle(cx, cy, half * (0.24f + i * 0.15f), deco);
            }
            deco.setStyle(Paint.Style.FILL);
            deco.setColor(0x66FFFFFF);
            c.drawCircle(cx, cy, half * 0.30f, deco);
        }

        // 眩光 / 暗角 / 描边：三个渐变都按尺寸缓存，别每帧 new。
        // 每帧新建三四个 LinearGradient 会一直喂 GC，帧率就是这么掉下来的。
        if (gradKey != size || gradCx != cx || gradCy != cy || gradAccent != accent) {
            gradKey = size;
            gradCx = cx;
            gradCy = cy;
            gradAccent = accent;
            int hi = mix(accent, 0xFFFFFFFF, 0.55f);
            shineGrad = new LinearGradient(cx - half * 1.3f, cy - half,
                    cx - half * 0.3f, cy + half,
                    new int[]{0x00FFFFFF, (hi & 0x00FFFFFF) | 0x2A000000, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            shadeGrad = new LinearGradient(0, cy + half * 0.25f, 0, cy + half,
                    0x00000000, 0x5A000000, Shader.TileMode.CLAMP);
            edgeGrad = new LinearGradient(cx, cy - half, cx, cy + half,
                    0x88FFFFFF, 0x1EFFFFFF, Shader.TileMode.CLAMP);
        }
        if (shineGrad != null) {
            deco.setShader(shineGrad);
            c.drawRect(cx - half, cy - half, cx + half, cy + half, deco);
        }
        if (shadeGrad != null) {
            deco.setShader(shadeGrad);
            c.drawRect(cx - half, cy + half * 0.25f, cx + half, cy + half, deco);
        }
        deco.setShader(null);
        c.restore();

        // 玻璃描边（上亮下暗）
        deco.setStyle(Paint.Style.STROKE);
        deco.setStrokeWidth(Math.max(1f, Icons.dp(getContext(), 1.1f)));
        deco.setShader(edgeGrad);
        c.drawPath(clipPath, deco);
        deco.setShader(null);
        deco.setStyle(Paint.Style.FILL);

        c.restoreToCount(save);
        // 前半圈压在唱片板前面，立体感就出来了
        drawOrbit(c, cx, cy + half * 0.10f, ringR, frac, false);
    }

    /** 3D 光环的一段；back=true 画在板后面（上半椭圆），false 画在前面（下半椭圆） */
    private void drawOrbit(Canvas c, float cx, float cy, float r, float frac, boolean back) {
        int save = c.save();
        c.rotate(-16f, cx, cy);
        c.scale(1f, 0.36f, cx, cy);
        oval.set(cx - r, cy - r, cx + r, cy + r);
        if (back) c.clipRect(cx - r - 4, cy - r - 4, cx + r + 4, cy);
        else c.clipRect(cx - r - 4, cy, cx + r + 4, cy + r + 4);

        deco.setStyle(Paint.Style.STROKE);
        deco.setStrokeCap(Paint.Cap.ROUND);
        float sw = Math.max(1.4f, Icons.dp(getContext(), 1.6f)) * 0.55f / 0.36f;
        deco.setShader(null);
        deco.setColor(0x26FFFFFF);
        c.drawArc(oval, 0, 360, false, deco);

        if (frac > 0.0005f) {
            float sweep = Math.max(2.5f, 360f * frac);
            deco.setColor((accent & 0x00FFFFFF) | 0x4D000000);
            deco.setStrokeWidth(sw * 3.2f);
            c.drawArc(oval, -90f, sweep, false, deco);
            deco.setColor(accent);
            deco.setStrokeWidth(sw);
            c.drawArc(oval, -90f, sweep, false, deco);
            double ang = Math.toRadians(-90f + sweep);
            float hx = cx + (float) Math.cos(ang) * r;
            float hy = cy + (float) Math.sin(ang) * r;
            deco.setStyle(Paint.Style.FILL);
            deco.setColor((accent & 0x00FFFFFF) | 0x66000000);
            float hr = Math.max(3f, Icons.dp(getContext(), 3.2f)) / 0.36f;
            c.drawCircle(hx, hy, hr * 2.0f, deco);
            deco.setColor(0xFFFFFFFF);
            c.drawCircle(hx, hy, hr, deco);
        }
        deco.setStyle(Paint.Style.FILL);
        deco.setStrokeCap(Paint.Cap.BUTT);
        c.restoreToCount(save);
    }

    // ---------------- 氛围 / 浮尘 ----------------

    /** 背后缓慢游走的两团极光，给空间一个「远处」的参照 */
    private void drawAurora(Canvas c, float cx, int w, int h, long sys, float yaw, float pitch) {
        // 两团光原来跟着 sin 慢慢漂，每秒都在重写整屏渐变——帧率吃掉一截，
        // 定格看还像一层脏雾。现在固定成摄影棚那两盏背景灯，静着反而更干净。
        if (auraGrad1 == null || auraW != w || auraH != h || auraAccent != accent) {
            auraW = w;
            auraH = h;
            auraAccent = accent;
            auraGrad1 = new RadialGradient(cx, h * 0.26f, w * 0.62f,
                    (accent & 0x00FFFFFF) | 0x30000000, 0x00000000, Shader.TileMode.CLAMP);
            auraGrad2 = new RadialGradient(cx, h * 0.72f, w * 0.70f,
                    0x1E9BC8FF, 0x00000000, Shader.TileMode.CLAMP);
        }
        deco.setShader(auraGrad1);
        c.drawCircle(cx, h * 0.26f, w * 0.62f, deco);
        deco.setShader(auraGrad2);
        c.drawCircle(cx, h * 0.72f, w * 0.70f, deco);
        deco.setShader(null);
    }

    /**
     * 3D 浮尘：有深度的光点。近层大、亮、视差动得快，远层小、暗、几乎不动。
     */
    private void drawDust(Canvas c, float cx, int w, int h, long sys, float yaw, float pitch,
                          boolean nearLayer) {
        deco.setShader(null);
        deco.setStyle(Paint.Style.FILL);
        int n = nearLayer ? 12 : 22;
        float sec = sys / 1000f;
        for (int i = 0; i < n; i++) {
            int seed = i + (nearLayer ? 500 : 0);
            float bx = rnd(seed, 1, 17) * 2f - 1f;
            float by = rnd(seed, 2, 31) * 2f - 1f;
            float z = rnd(seed, 3, 53);                 // 0 近 → 1 远
            if (nearLayer) z *= 0.42f;                  // 近层都在前半
            else z = 0.45f + z * 0.55f;
            float depth = 1f - z;                        // 越大越近
            float sp = 0.20f + rnd(seed, 4, 71) * 0.45f;
            float life = 5.4f + rnd(seed, 5, 23) * 5.0f;
            float age = (sec * sp / life + rnd(seed, 6, 41)) % 1f;
            if (age < 0) age += 1f;
            float px = cx + bx * w * (0.30f + depth * 0.34f)
                    + yaw * w * 0.009f * (0.3f + depth);
            float py = (h * 0.5f) + (by * 0.52f - (age - 0.5f) * 0.55f) * h * (0.34f + depth * 0.36f)
                    + pitch * h * 0.006f * (0.3f + depth);
            float tw = 0.62f + 0.38f * (float) Math.sin(sec * (0.9f + sp * 2.2f) + seed * 1.7f);
            float a = (1f - age * 0.85f) * (0.22f + depth * 0.55f) * tw;
            float rad = (Icons.dp(getContext(), 1.1f) + Icons.dp(getContext(), 2.6f) * depth)
                    * (0.7f + 0.5f * (1f - age));
            int col = (i % 3 == 0) ? 0xFFFFFFFF : accent;
            deco.setColor((col & 0x00FFFFFF) | (((int) (clamp(a, 0f, 1f) * 255)) << 24));
            c.drawCircle(px, py, rad, deco);
            if (depth > 0.62f) {
                deco.setColor((col & 0x00FFFFFF) | (((int) (clamp(a * 0.22f, 0f, 1f) * 255)) << 24));
                c.drawCircle(px, py, rad * 3.2f, deco);
            }
        }
    }

    // ---------------- 歌词行 ----------------

    /** 远景句：向后倒、变模糊，越远越虚 */
    private void drawNeighbor3d(Canvas c, String text, float cx, float y, float base,
                                float ad, float yaw) {
        if (text == null || text.trim().isEmpty()) return;
        float depth = Math.min(1f, ad / 2.7f);
        float size = base * (0.74f - 0.16f * depth);
        paint.setShader(null);
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setFakeBoldText(false);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTextSize(size);
        float tw = paint.measureText(text);
        float maxW = getWidth() - Icons.dp(getContext(), 64);
        if (tw > maxW && tw > 0) {
            size *= maxW / tw;
            paint.setTextSize(size);
        }
        int alpha = (int) (150 * (1f - depth * 0.72f));
        paint.setColor(0xFFFFFFFF);
        float blur = Icons.dp(getContext(), 0.5f) + depth * Icons.dp(getContext(), 3.2f);
        paint.setMaskFilter(new android.graphics.BlurMaskFilter(
                blur, android.graphics.BlurMaskFilter.Blur.NORMAL));
        paint.setAlpha(Math.max(0, alpha));
        c.drawText(text, cx - paint.measureText(text) / 2f, y, paint);
        paint.setMaskFilter(null);
        paint.setAlpha((int) (alpha * 0.75f));
        paint.setColor(mix(0xFFF7F0EB, accent, 1f - ad));
        c.drawText(text, cx - paint.measureText(text) / 2f, y, paint);
        paint.setAlpha(255);
    }

    /** 当前句：逐字染色 + 三层质感；节奏用 LyricTiming，间奏时不会慢慢爬 */
    private void drawLine(Canvas c, Layout lay, long t, long start, long nextStart, float base,
                          boolean enter, float alphaMul) {
        int n = Math.max(1, lay.glyphs.size());
        boolean perChar = lay.wStart != null && lay.wStart.length == lay.text.length();
        long vEnd;
        long d = 0;
        if (perChar) {
            vEnd = start + lay.wEnd;
        } else {
            vEnd = LyricTiming.vocalEnd(start, nextStart, lay.text, pace);
            long span = Math.max(650, vEnd - start);
            d = Math.max(60, Math.min(900, span / n));
        }

        for (int row = 0; row < lay.rows.size(); row++) {
            Row r = lay.rows.get(row);
            float tilt = r.tilt * 0.55f;
            camera.save();
            camera.rotateX(tilt);
            camera.rotateY(r.tilt * 0.45f);
            camera.getMatrix(matrix);
            camera.restore();
            float pivotY = r.y - base * 0.34f;
            matrix.preTranslate(-r.centerX, -pivotY);
            matrix.postTranslate(r.centerX, pivotY);

            int save = c.save();
            c.concat(matrix);

            for (Glyph g : r.glyphs) {
                long cs;
                long ce;
                if (perChar && g.index < lay.wStart.length) {
                    // 每个字自己的起止时间：慢歌/拖长音/句中停顿都能对上
                    cs = start + lay.wStart[g.index];
                    ce = start + Math.max(lay.wEndArr[g.index], lay.wStart[g.index] + 30);
                } else {
                    cs = start + (long) (d * g.index);
                    ce = cs + d;
                }
                float f = clamp((t - cs) / (float) Math.max(1, ce - cs), 0f, 1f);
                // 间奏里：这一句早就唱完了，不再有“正在唱”的跳动
                boolean singing = t <= vEnd + 140;
                if (!singing) f = 1f;
                // 不再按字序做淡入：这是上一版「歌词跟不上」的主因
                drawGlyph(c, g, f, alphaMul, t, base, singing);
            }
            c.restoreToCount(save);
        }
    }

    private void drawGlyph(Canvas c, Glyph g, float f, float in, long t, float base, boolean singing) {
        float s = g.size;
        float x = g.x;
        float y = g.y;

        float phase = rnd(g.index, 3, 11) * 6.283f;
        // 只在真的在唱的句子里浮；间奏时轻轻停在原地
        float bobAmp = singing ? 0.032f : 0.010f;
        float bob = (float) Math.sin(t / 1150.0 + phase) * s * (f > 0f ? bobAmp : bobAmp * 0.55f);
        float lift = singing && f > 0f && f < 1f ? -s * 0.06f * (float) Math.sin(Math.PI * f) : 0f;
        y += bob + lift;

        // --- 未唱层 ---
        paint.setShader(null);
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setMaskFilter(null);
        paint.setTextSize(s);
        paint.setFakeBoldText(true);
        paint.setColor(0xFFFFFFFF);
        paint.setAlpha((int) (255 * 0.24f * in));
        c.drawText(g.text, x, y, paint);

        if (f <= 0f) return;

        float width = g.width;
        boolean live = f < 1f;

        // --- 外发光 ---
        int save = c.save();
        c.clipRect(x - s * 0.35f, y - s * 1.4f, x + width * f + s * 0.25f, y + s * 0.8f);
        glowPaint.setShader(null);
        glowPaint.setMaskFilter(null);
        glowPaint.setTextSize(s);
        glowPaint.setFakeBoldText(true);
        glowPaint.setColor(live ? mix(accent, 0xFFFFFFFF, 0.10f) : accent);
        glowPaint.setAlpha((int) (255 * (0.55f + 0.45f * f) * in));
        glowPaint.setMaskFilter(live ? softMask(g) : sharpMask(g));
        c.drawText(g.text, x, y, glowPaint);
        glowPaint.setMaskFilter(null);

        // --- 实心暖金 ---
        glowPaint.setColor(live ? mix(accent, 0xFFFFFFFF, 0.18f) : accent);
        glowPaint.setAlpha((int) (255 * in));
        c.drawText(g.text, x, y, glowPaint);

        // --- 白芯高光 ---
        int core = c.save();
        c.clipRect(x, y - s * 1.15f, x + width * f, y - s * 0.22f);
        glowPaint.setColor(0xFFFFFFFF);
        glowPaint.setAlpha((int) (255 * 0.42f * in));
        c.drawText(g.text, x, y, glowPaint);
        c.restoreToCount(core);

        c.restoreToCount(save);

        // 唱到那一瞬的扩散光 / 唱完后的余温：共用一张光晕 shader（靠局部矩阵挪位置），不再每字每帧 new 对象
        if (live && f < 0.55f) {
            float k = f / 0.55f;
            drawHalo(c, x + width / 2f, y - s * 0.32f, s * (1.05f + 0.55f * k),
                    (int) (0x5C * (1f - k) * in));
        } else if (!live) {
            drawHalo(c, x + width / 2f, y - s * 0.30f, s * 1.6f, (int) (0x22 * in));
        }
    }

    private static android.graphics.MaskFilter softMask(Glyph g) {
        if (g.mfLive == null) {
            g.mfLive = new android.graphics.BlurMaskFilter(
                    Math.max(1f, g.size * 0.62f), android.graphics.BlurMaskFilter.Blur.NORMAL);
        }
        return g.mfLive;
    }

    private static android.graphics.MaskFilter sharpMask(Glyph g) {
        if (g.mfDone == null) {
            g.mfDone = new android.graphics.BlurMaskFilter(
                    Math.max(1f, g.size * 0.40f), android.graphics.BlurMaskFilter.Blur.NORMAL);
        }
        return g.mfDone;
    }

    /** 一个字周围的圆形光晕：固定一张 RadialGradient，用局部矩阵缩放平移到位置 */
    private void drawHalo(Canvas c, float gx, float gy, float rad, int alpha) {
        if (alpha <= 0 || rad <= 0) return;
        if (accentHalo == null) {
            accentHalo = new RadialGradient(0, 0, HALO_R,
                    (accent & 0x00FFFFFF) | 0xFF000000, 0x00000000, Shader.TileMode.CLAMP);
        }
        glowMat.reset();
        float sc = rad / HALO_R;
        glowMat.setScale(sc, sc);
        glowMat.postTranslate(gx, gy);
        accentHalo.setLocalMatrix(glowMat);
        deco.setStyle(Paint.Style.FILL);
        deco.setShader(accentHalo);
        deco.setAlpha(Math.min(255, alpha));
        c.drawCircle(gx, gy, rad, deco);
        deco.setAlpha(255);
        deco.setShader(null);
    }

    // ---------------- 排版 ----------------

    private Layout layoutFor(int idx, float base, int w, int h) {
        if (cached != null && cachedLine == idx && cachedWidth == w
                && cachedHeight == h && Math.abs(cachedBase - base) < 0.5f) {
            return cached;
        }
        if (idx < 0 || idx >= lines.size()) return null;
        String text = lines.get(idx)[1].trim();
        if (text.isEmpty()) return null;

        int n = text.length();
        float[] size = new float[n];
        float[] width = new float[n];
        float gap = base * 0.048f;

        for (int i = 0; i < n; i++) {
            size[i] = base * (0.84f + 0.34f * rnd(idx, i, 1));
            paint.setTextSize(size[i]);
            width[i] = paint.measureText(String.valueOf(text.charAt(i)));
        }

        float maxW = Math.min(w - Icons.dp(getContext(), 44), Icons.dp(getContext(), 720));
        int split = -1;
        if (rowWidth(width, 0, n, gap) > maxW && n >= 4) {
            float best = Float.MAX_VALUE;
            for (int k = 2; k <= n - 2; k++) {
                float rw = Math.max(rowWidth(width, 0, k, gap), rowWidth(width, k, n, gap));
                if (rw < best) {
                    best = rw;
                    split = k;
                }
            }
        }

        float fit;
        if (split > 0) {
            fit = Math.min(1f, maxW / Math.max(rowWidth(width, 0, split, gap),
                    rowWidth(width, split, n, gap)));
        } else {
            fit = Math.min(1f, maxW / Math.max(1f, rowWidth(width, 0, n, gap)));
        }

        Layout lay = new Layout();
        lay.text = text;
        // 有逐字时间（KRC/YRC）就用逐字时间，没有就走整首语速估算
        String[] srcLine = lines.get(idx);
        if (srcLine.length > 2 && srcLine[2] != null && !srcLine[2].isEmpty()) {
            long[][] wt = LyricTiming.decodeWords(srcLine[2], n);
            if (wt != null) {
                lay.wStart = wt[0];
                lay.wEndArr = wt[1];
                long mx = 0;
                for (long e : wt[1]) if (e > mx) mx = e;
                lay.wEnd = mx;
            }
        }
        float cx = w / 2f;
        float cy = h * 0.685f;

        if (split > 0) {
            lay.rows.add(buildRow(text, size, width, gap, fit, 0, split, cx, cy - base * 0.52f, idx, 0));
            lay.rows.add(buildRow(text, size, width, gap, fit, split, n, cx, cy + base * 0.62f, idx, 1));
        } else {
            lay.rows.add(buildRow(text, size, width, gap, fit, 0, n, cx, cy, idx, 0));
        }

        for (Row r : lay.rows) lay.glyphs.addAll(r.glyphs);

        cached = lay;
        cachedLine = idx;
        cachedWidth = w;
        cachedHeight = h;
        cachedBase = base;
        return lay;
    }

    private Row buildRow(String text, float[] size, float[] width, float gap, float fit,
                         int from, int to, float cx, float baselineY, int lineIdx, int rowIdx) {
        Row row = new Row();
        float total = rowWidth(width, from, to, gap) * fit;
        float shift = rowIdx == 0 ? (rnd(lineIdx, 0, 9) - 0.5f) * 18f
                : (rnd(lineIdx, 1, 9) - 0.5f) * 34f;
        float x = cx - total / 2f + shift * fit;

        row.y = baselineY;
        row.centerX = cx;
        row.tilt = (rnd(lineIdx, rowIdx, 7) - 0.5f) * 4.6f;

        for (int i = from; i < to; i++) {
            Glyph g = new Glyph();
            g.text = String.valueOf(text.charAt(i));
            g.index = i;
            g.size = size[i] * fit;
            g.width = width[i] * fit;
            g.x = x;
            g.y = baselineY + (rnd(lineIdx, i, 4) - 0.5f) * size[i] * fit * 0.36f;
            row.glyphs.add(g);
            x += g.width + gap * fit;
        }
        return row;
    }

    private float rowWidth(float[] width, int from, int to, float gap) {
        if (to <= from) return 0;
        float w = gap * (to - from - 1);
        for (int i = from; i < to; i++) w += width[i];
        return w;
    }

    private void drawHint(Canvas c, int w, int h) {
        float cx = w / 2f;
        float cy = h * 0.70f;
        paint.setShader(null);
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setMaskFilter(null);
        paint.setFakeBoldText(false);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Icons.dp(getContext(), 13));
        paint.setColor(0xFFFFE9DB);
        if (state == STATE_LOADING) {
            int dots = (int) ((SystemClock.uptimeMillis() / 400) % 4);
            StringBuilder sb = new StringBuilder("正在找歌词");
            for (int i = 0; i < dots; i++) sb.append("·");
            paint.setAlpha(150);
            c.drawText(sb.toString(), cx, cy, paint);
        } else {
            paint.setAlpha(170);
            c.drawText("这首歌还没有歌词 · 点一下重试", cx, cy, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }

    // ---------------- 数据结构 ----------------

    private static class Glyph {
        String text;
        int index;
        float x, y, size, width;
        android.graphics.MaskFilter mfLive;
        android.graphics.MaskFilter mfDone;
    }

    private static class Row {
        final List<Glyph> glyphs = new ArrayList<>();
        float y;
        float centerX;
        float tilt;
    }

    private static class Layout {
        String text = "";
        long[] wStart;
        long[] wEndArr;
        long wEnd;
        final List<Row> rows = new ArrayList<>();
        final List<Glyph> glyphs = new ArrayList<>();
    }

    // ---------------- 工具 ----------------

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float rnd(int a, int b, int c) {
        int x = a * 374761393 + b * 668265263 + c * 1274126177;
        x = (x ^ (x >> 13)) * 1103515245;
        x = x ^ (x >> 16);
        return (x & 0x7FFFFFFF) / (float) 0x7FFFFFFF;
    }

    private static int mix(int a, int b, float t) {
        t = clamp(t, 0f, 1f);
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.rgb((int) (ar + (br - ar) * t), (int) (ag + (bg - ag) * t),
                (int) (ab + (bb - ab) * t));
    }

    // ---------------- 触摸：拖动旋转空间 + 惯性回弹 ----------------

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
                if (!moved && (Math.abs(dx) > 14f || Math.abs(dy) > 14f)) moved = true;
                if (moved) {
                    float stepX = x - lastX;
                    float stepY = y - lastY;
                    long dt = Math.max(8, SystemClock.uptimeMillis() - lastMoveAt);
                    yawDrag = clamp(yawDrag + stepX * 0.16f, -30f, 30f);
                    pitchDrag = clamp(pitchDrag + stepY * 0.09f, -14f, 14f);
                    yawVel = clamp(stepX * 0.16f * 16f / dt, -2.6f, 2.6f);
                    pitchVel = clamp(stepY * 0.09f * 16f / dt, -1.6f, 1.6f);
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
                    } else {
                        // 先看是不是点在某一句歌词上：点哪句跳哪句，不用拖进度条
                        boolean hitLine = false;
                        if (state == STATE_READY && onSeek != null && !lines.isEmpty()) {
                            int w = getWidth();
                            int h = getHeight();
                            float base = Math.min(Math.min(w * 0.112f, h * 0.085f),
                                    Icons.dp(getContext(), 44)) * scaleMul;
                            float gap = base * 2.12f;
                            float cyLine = h * 0.685f;
                            long nowT = now();
                            int idx = indexAt(nowT);
                            if (idx < 0) idx = 0;
                            idx = Math.min(idx, lines.size() - 1);
                            int slot = idx + Math.round((e.getY() - cyLine) / gap);
                            if (slot >= 0 && slot < lines.size() && slot != idx) {
                                float lineY = cyLine + (slot - idx) * gap;
                                String lt = lines.get(slot)[1];
                                if (Math.abs(e.getY() - lineY) < gap * 0.46f
                                        && lt != null && !lt.trim().isEmpty()) {
                                    onSeek.onSeek(time(slot));
                                    hitLine = true;
                                }
                            }
                        }
                        if (!hitLine && onTap != null) onTap.run();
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