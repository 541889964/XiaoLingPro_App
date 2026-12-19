package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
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
 * Folia 歌词舞台 · 流光（Luminous）
 *
 * 照着开源 Folia 播放器的"全屏沉浸式歌词"来做：
 *  - 当前句是全屏最大的字，居中在画面中段，最多折两行；
 *  - 逐字跟拍：每个字到点由暗变亮，正在唱的字带一层主色光和轻微上浮，
 *    唱完的字回落到纯白，整句像有一道光从左扫到右；
 *  - 上下一共四句邻句以小字浮在远处，越远越淡，点一下直接跳到那句；
 *  - 换句时新句从下方轻轻托上来（位移 + 缩放 + 淡入），没有跳变；
 *  - 歌词底下不再画专辑封面 —— Folia 的原版播放页封面只做整屏模糊底图，
 *    舞台这一层只有字和光。
 *
 * 12.25.0 歌词同步 / 流畅重做：
 *  - 逐字时间（KRC / YRC）存的是「相对行首」的偏移，这里以前当绝对时间用，
 *    整句一出来就全亮。现在加上行首时间，逐字跟拍才对得上（终端仿真：行首+200ms
 *    已唱完的字从 96.8% 回到 4.1%，与 KRC 数据一致）。
 *  - 预测钟换成 {@link LyricClock}：按服务端采样时刻外推并认倍速，实测误差
 *    1x 从 26ms 降到 6~8ms，0.75x 从 263ms 降到 8ms。
 *  - 绘制热路径零分配、零 setShadowLayer：光晕/光带用预渲染的径向位图平移缩放，
 *    逐字字符串提前存好，入场缩放走画布矩阵不重排字号；暂停时不再空转重绘。
 *
 * 12.26.0 空间 3D 舞台 + 陀螺仪反向视差：
 *  - 监听姿态传感器（GAME_ROTATION_VECTOR → ROTATION_VECTOR → 重力倾角兜底），以页面打开时的
 *    姿态为基准取相对转角；不依赖磁力计，不漂移。
 *  - 「我往右转，它就往左转」：往右转的画面整体向左平移 + 绕竖轴反向透视倾斜，抬头/低头同理；
 *    底光（远）、邻句（中景）、光带（中前景）、当前句（前景）各按深度系数分层位移/旋转，
 *    形成真实视差与透视纵深感。
 *  - 跟随用帧率无关的指数平滑（时间常数 ~85ms），传感器稀疏采样也丝滑；换句入场带一点 3D 托举倾角；
 *    播放时有轻微自主漂浮，静止后停止重绘，不空转。
 *  - 只在可见、有窗口时注册传感器，不可见/分离即注销。
 *
 * 12.26.14 3D 再升级：
 *  - 新加「环绕粒子轨道」：18 颗光粒沿倾斜椭圆轨道运行，按 sin(角度) 分背面层/前景层，
 *    背面粒子画在邻句与主句之后、前景粒子画在主句之前，并在陀螺仪倾斜时按深度做不同幅度视差，
 *    形成粒子绕着歌词转、有的在字后面有的在字前面的真实空间关系；
 *  - 字面高光带随陀螺仪左右转动沿歌词扫过：每个已唱字按到高光中心的距离提亮，字后还有一片柔光；
 *  - 立体字挤出的投影方向也跟随陀螺仪/拖拽偏移，转动手机时字厚方向一起变。
 */
public class FoliaStageView extends View implements SensorEventListener {

    private static final int STATE_LOADING = 0;
    private static final int STATE_READY = 1;
    private static final int STATE_EMPTY = 2;

    private final List<String[]> lines = new ArrayList<>();
    private long[][][] wordTimes = new long[0][][];
    private long[] lineEnd = new long[0];

    /** 预测钟：播放位置逐帧连续，带倍速 */
    private final LyricClock clock = new LyricClock();
    private int offsetMs = 0;
    private float scaleMul = 1f;
    private int accent = 0xFFFFC9A5;
    private long durationMs = 0;
    private float pace = LyricTiming.DEFAULT_PACE;

    private int state = STATE_LOADING;
    private String source = "";

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF tmpRect = new RectF();
    private final Rect tmpSrc = new Rect();
    private float density = 1f;

    // 预渲染的柔光贴图（按 accent 着色）：底光 / 光带 / 逐字光晕，避免每帧 new RadialGradient
    private Bitmap stageGlowBmp;
    private Bitmap bandBmp;
    private Bitmap charGlowBmp;
    private Bitmap sheenBmp;        // 玻璃高光（倾斜时从字面上扫过的柔光）
    private int glowAccent = 0;

    // ── 陀螺仪 3D 视差（12.26.0）──
    private SensorManager sensors;
    private boolean sensorOn = false;
    private boolean rotReady = false;        // 已记录基准姿态
    private boolean accReady = false;
    private boolean useAccel = false;        // 无融合姿态传感器时退到重力倾角
    private final float[] rotMat = new float[9];
    private final float[] baseMat = new float[9];
    private final float[] angleChg = new float[3];
    private final float[] accBase = new float[3];
    private float tgtX = 0f, tgtY = 0f;      // 目标：x>0 手机往右转，y>0 抬头（屏幕上沿往后仰）
    private float curX = 0f, curY = 0f;      // 弹簧平滑后的实际视差
    private float tgtR = 0f, curR = 0f;      // 歪头（绕 Z 轴）轻微滚转
    private float rawX = 0f, rawY = 0f, rawR = 0f;
    private float velX = 0f, velY = 0f, velR = 0f;   // 弹簧速度，做带少许液态回弹的悬浮感
    private final float[] remapMat = new float[9];
    private int lastRotation = -1;
    private long frameAt = 0L;               // 上一帧时刻（算平滑 dt）
    private final Camera cam3d = new Camera();
    private final Matrix mat3d = new Matrix();

    // ── Folia 式空间层次（12.26.2 极简 3D 重做）：
    //    只留「底光 → 空气尘埃 → 向内凹的 3D 邻句墙 → 前景立体主句（5 层字厚挤出 + 真透视）」四层。
    //    12.26.1 的漂浮几何 / 轨道光环 / 镜面倒影 / 进度光条全部拿掉——太多线压着字，画面乱、反而看不出 3D。──
    private static final int DUST_N = 34;
    private final float[] dustX = new float[DUST_N], dustY = new float[DUST_N];
    private final float[] dustD = new float[DUST_N], dustR = new float[DUST_N], dustP = new float[DUST_N];
    private Bitmap dotBmp;
    private final Paint depthPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private static final int EXTRUDE_LAYERS = 4;
    private static final int ORBIT_N = 18;

    // ── 12.26.4 补齐构图：顶部悬浮玻璃专辑卡 + 歌名/歌手 + 环绕光轨 + 底部声波 ──
    private Bitmap coverCardBmp;
    private String songTitle = "";
    private String songArtist = "";
    private final Paint artPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float orbitPhase = 0f;           // 自动环绕镜头相位（播放时累积）
    private float scrollPos = -1f;           // 整列歌词滑动位置（向 curIdx 平滑逼近）
    private float dragYaw = 0f, dragPitch = 0f, dragVelYaw = 0f, dragVelPitch = 0f;
    private boolean dragActive = false;

    // ── 当前句 ──
    private int curIdx = -1;
    private long lineAt = 0L;
    private float lineIn = 1f;

    private static final class Lyr {
        String s;
        float size;
        int rows;
        float[] chX;       // 每个字中心相对画面中线 x 的偏移
        float[] chW;       // 每个字宽度（逐字扫光/跳字高亮要用）
        int[] rowOf;
        float maxRowW;
        float rowH;
        float blockH;
        float[] cs;        // 每个字起唱时间（ms，绝对时间轴）
        float[] ce;        // 每个字唱完时间
        String[] glyph;    // 每个字预先做好的单字字符串（绘制热路径里不再 String.valueOf）
        boolean[] space;   // 空白字不画
    }

    private Lyr cur;                        // 当前句（带逐字时间）
    private Lyr prev;                       // 上一句：换句时做淡出上浮 + 3D 退场
    private final Lyr[] nbr = new Lyr[4];   // 上 2、上 1、下 1、下 2
    private static final float LINE_TRANSITION_MS = 430f;

    // 布局缓存的 key
    private int cacheW = -1, cacheH = -1;
    private float cacheBase = -1f;

    private Runnable onRetry;
    private Runnable onTap;
    private Runnable onOffsetLongPress;
    private OnSeekListener onSeek;
    private OnVolumeListener onVolume;
    private boolean longPressFired = false;
    private final Runnable longPressTask = new Runnable() {
        @Override public void run() {
            if (dragActive || volDrag) return;
            longPressFired = true;
            Haptics.hold(getContext());
            if (onOffsetLongPress != null) onOffsetLongPress.run();
        }
    };
    private int volumePct = 100;
    private boolean volDrag = false;
    private float volDownY = 0f;
    private int volStartPct = 100;
    private int volShowPct = 100;
    private long volHudUntil = 0L;
    private final Paint volPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint volText = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    public interface OnVolumeListener { void onVolume(int percent); }

    public interface OnSeekListener {
        void onSeek(long ms);
    }

    public FoliaStageView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        text.setSubpixelText(true);
        text.setFakeBoldText(true);
        depthPaint.setTextAlign(Paint.Align.CENTER);
        depthPaint.setFakeBoldText(true);
        cam3d.setLocation(0f, 0f, -5.2f);      // 比默认 -8 更近：透视梯形更明显，3D 一眼可见
        initScene();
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

    /** 长按舞台主句：打开歌词校时 / 字号菜单（和普通歌词页长按一致） */
    public void setOnOffsetLongPressListener(Runnable r) {
        onOffsetLongPress = r;
    }

    public void setOnVolumeListener(OnVolumeListener l) {
        onVolume = l;
    }

    public void setVolumePercent(int pct) {
        volumePct = Math.max(0, Math.min(100, pct));
        if (!volDrag) invalidate();
    }

    public void setAccent(int color) {
        accent = color;
        buildGlows();
        invalidate();
    }

    /** 封面做成圆角玻璃卡（顶部悬浮展示，不再是整屏唯一元素） */
    public void setCover(Bitmap b) {
        coverCardBmp = null;
        if (b != null && !b.isRecycled()) {
            try {
                int size = 256;
                Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(out);
                BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                float sc = Math.max(size / (float) b.getWidth(), size / (float) b.getHeight());
                Matrix m = new Matrix();
                m.setScale(sc, sc);
                m.postTranslate((size - b.getWidth() * sc) / 2f, (size - b.getHeight() * sc) / 2f);
                sh.setLocalMatrix(m);
                artPaint.setShader(sh);
                Path clip = new Path();
                RectF rr = new RectF(0.5f, 0.5f, size - 0.5f, size - 0.5f);
                clip.addRoundRect(rr, size * 0.21f, size * 0.21f, Path.Direction.CW);
                cv.save();
                cv.clipPath(clip);
                cv.drawRect(0, 0, size, size, artPaint);
                cv.restore();
                artPaint.setShader(null);
                coverCardBmp = out;
            } catch (Throwable ignore) {
            }
        }
        invalidate();
    }

    /** 顶部专辑卡下方显示歌名/歌手，补足画面信息量 */
    public void setSongInfo(String title, String artist) {
        String t = title == null ? "" : title;
        String a = artist == null ? "" : artist;
        if (!t.equals(songTitle) || !a.equals(songArtist)) {
            songTitle = t;
            songArtist = a;
            invalidate();
        }
    }

    public void setDuration(long d) {
        if (d > 0) durationMs = d;
    }

    public void setScale(float s) {
        scaleMul = Math.max(0.7f, Math.min(1.6f, s));
        cacheBase = -1f;
        cur = null;
        invalidate();
    }

    /** 倍速变化：预测钟要按倍速外推，否则 0.75x/1.5x 下歌词越跑越偏 */
    public void setSpeed(float s) {
        clock.setSpeed(s);
        invalidate();
    }

    public void clear() {
        lines.clear();
        wordTimes = new long[0][][];
        lineEnd = new long[0];
        state = STATE_LOADING;
        resetLayout();
        invalidate();
    }

    public void setEmpty() {
        lines.clear();
        wordTimes = new long[0][][];
        lineEnd = new long[0];
        state = STATE_EMPTY;
        resetLayout();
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
        resetLayout();
        invalidate();
    }

    private void resetLayout() {
        curIdx = -1;
        cur = null;
        prev = null;
        for (int i = 0; i < nbr.length; i++) nbr[i] = null;
        cacheBase = -1f;
        scrollPos = -1f;
        lineAt = SystemClock.uptimeMillis();
    }

    /** 预计算：每句的逐字时间、以及唱完时间（有逐字时间就按最后一个字结束） */
    private void buildTimings() {
        int n = lines.size();
        wordTimes = new long[n][][];
        lineEnd = new long[n];
        for (int i = 0; i < n; i++) {
            String[] l = lines.get(i);
            long start = time(i);
            long next = i + 1 < n ? time(i + 1) : start + 6000;
            if (next <= start) next = start + 6000;
            long[][] wt = null;
            if (l.length > 2 && l[2] != null && !l[2].isEmpty()) {
                wt = LyricTiming.decodeWords(l[2], l[1].length());
            }
            wordTimes[i] = wt;
            if (wt != null) {
                // 逐字时间是相对行首的：唱完时间 = 行首 + 最后一个字结束 + 220ms 余韵
                lineEnd[i] = LyricTiming.wordsEnd(start, next, wt, 220);
            } else {
                long end = LyricTiming.vocalEnd(start, next, l[1], pace);
                if (next - start > 900) end = Math.min(end, next - 300);
                lineEnd[i] = Math.max(start + 500, end);
            }
        }
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        invalidate();
    }

    /** 兼容旧调用：没有采样时刻就按「现在」算 */
    public void setPosition(long ms, boolean isPlaying) {
        setPosition(ms, isPlaying, SystemClock.uptimeMillis());
    }

    /**
     * 播放器上报同步。atUptime 是服务端采到 ms 那一刻的 SystemClock.uptimeMillis()，
     * 预测钟会把广播投递延迟扣掉再外推（见 {@link LyricClock}）。
     */
    public void setPosition(long ms, boolean isPlaying, long atUptime) {
        long nowAt = SystemClock.uptimeMillis();
        if (atUptime <= 0 || atUptime > nowAt) atUptime = nowAt;
        clock.report(ms, isPlaying, atUptime, nowAt);
        invalidate();
    }

    public void resetPosition(long ms, boolean isPlaying) {
        clock.hard(ms, isPlaying, SystemClock.uptimeMillis());
        curIdx = -1;
        invalidate();
    }

    /** 当前预测到的播放位置（ms，不含歌词偏移），歌词晚到时用它对齐而不是用上一条广播的旧位置 */
    public long positionNow() {
        return clock.now(SystemClock.uptimeMillis());
    }

    // ==================== 时间 ====================

    private long now() {
        return clock.now(SystemClock.uptimeMillis()) + offsetMs;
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

    // ==================== 排版 ====================

    private float baseSize(int w, int h) {
        // 全屏歌词的大字：短屏/窄屏自动收，平板/宽屏封顶在 40dp 左右
        float s = Math.min(w * 0.082f, h * 0.056f);
        return Math.min(s, Icons.dp(getContext(), 40f)) * scaleMul;
    }

    private float maxTextW(int w) {
        return w - Icons.dp(getContext(), 64f);
    }

    /** 量一句话，按 maxW 折行（最多两行，超长自动缩字号），确保任何一句都不会横向冲出屏幕 */
    private Lyr measure(String s, float base, float maxW) {
        Lyr L = new Lyr();
        L.s = s;
        int n = s.length();
        float size = base;
        final int attempts = 12;
        for (int attempt = 0; attempt < attempts; attempt++) {
            text.setTextSize(size);
            text.setFakeBoldText(true);
            float[] charsW = new float[n];
            for (int k = 0; k < n; k++) charsW[k] = text.measureText(s, k, k + 1);
            int[] rowOf = new int[n];
            int row = 0;
            float acc = 0f;
            for (int k = 0; k < n; k++) {
                float cw = charsW[k];
                // 第一行也必须参与折行：原来写成 row > 0 导致首行永远不断行，长歌词直接冲出屏幕
                if (acc > 0f && acc + cw > maxW) {
                    row++;
                    acc = 0f;
                }
                rowOf[k] = row;
                acc += cw;
            }
            int rows = row + 1;
            if (rows <= 2 || attempt == attempts - 1) {
                float[] rowTotal = new float[rows];
                int rr = 0;
                float rw = 0f;
                for (int k = 0; k < n; k++) {
                    if (rowOf[k] != rr) {
                        rowTotal[rr] = rw;
                        rr = rowOf[k];
                        rw = 0f;
                    }
                    rw += charsW[k];
                }
                rowTotal[rr] = rw;
                float maxRw = 0f;
                for (float v : rowTotal) maxRw = Math.max(maxRw, v);
                float[] xs = new float[n];
                rr = 0;
                float curX = -rowTotal[0] / 2f;
                for (int k = 0; k < n; k++) {
                    if (rowOf[k] != rr) {
                        rr = rowOf[k];
                        curX = -rowTotal[rr] / 2f;
                    }
                    xs[k] = curX + charsW[k] / 2f;
                    curX += charsW[k];
                }
                String[] glyph = new String[n];
                boolean[] space = new boolean[n];
                for (int k = 0; k < n; k++) {
                    char ch = s.charAt(k);
                    space[k] = Character.isWhitespace(ch);
                    glyph[k] = space[k] ? "" : String.valueOf(ch);
                }
                L.size = size;
                L.rows = rows;
                L.rowOf = rowOf;
                L.chX = xs;
                L.chW = charsW;
                L.maxRowW = maxRw;
                L.rowH = size * 1.34f;
                L.blockH = L.rowH * rows;
                L.glyph = glyph;
                L.space = space;
                return L;
            }
            size *= 0.90f;
        }
        return L;
    }

    /** 给一句算逐字起止时间：有逐字时间直接用，没有就按字数权重铺满整句的演唱时长 */
    private void attachTimes(Lyr L, int idx) {
        String s = L.s;
        int n = s.length();
        float[] cs = new float[n];
        float[] ce = new float[n];
        long start = time(idx);
        long[][] wt = idx < wordTimes.length ? wordTimes[idx] : null;
        if (wt != null && wt[0] != null && wt[0].length == n) {
            // KRC / YRC 解出来的逐字偏移都是「相对本行行首」的（见 MusicApi.parseWordLyric），
            // 必须加回行首时间才是绝对时间轴上的起唱时刻（换算在 LyricTiming.absoluteWords）。
            float[][] abs = LyricTiming.absoluteWords(start, wt);
            if (abs != null) {
                L.cs = abs[0];
                L.ce = abs[1];
                return;
            }
        }
        long end = idx < lineEnd.length ? lineEnd[idx] : start + 3000;
        if (end <= start) end = start + 1500;
        float totalW = 0f;
        float[] w = new float[n];
        for (int k = 0; k < n; k++) {
            char ch = s.charAt(k);
            if (Character.isWhitespace(ch)) w[k] = 0.45f;
            else if (ch >= 0x2E80) w[k] = 1f;
            else if (Character.isLetterOrDigit(ch)) w[k] = 0.62f;
            else w[k] = 0.4f;
            totalW += w[k];
        }
        if (totalW <= 0) totalW = 1f;
        float acc = 0f;
        for (int k = 0; k < n; k++) {
            float st = (float) start + (end - start) * (acc / totalW);
            acc += w[k];
            float en = (float) start + (end - start) * (acc / totalW);
            cs[k] = st;
            ce[k] = Math.max(st + 40f, en);
        }
        L.cs = cs;
        L.ce = ce;
    }

    private void buildAround(int idx, float base, int w) {
        curIdx = idx;
        cur = measure(lines.get(idx)[1], base, maxTextW(w));
        attachTimes(cur, idx);
        for (int d = 0; d < 4; d++) {
            int off = d == 0 ? -2 : d == 1 ? -1 : d == 2 ? 1 : 2;
            int ni = idx + off;
            if (ni >= 0 && ni < lines.size()) {
                float nSize = base * (Math.abs(off) == 1 ? 0.42f : 0.32f);
                nbr[d] = measure(lines.get(ni)[1], nSize, maxTextW(w) * 0.84f);
            } else {
                nbr[d] = null;
            }
        }
        cacheW = w;
        cacheH = getHeight();
        cacheBase = base;
    }

    // ==================== 预渲染柔光贴图 ====================

    private void buildGlows() {
        if (glowAccent == accent && stageGlowBmp != null) return;
        glowAccent = accent;
        int rgb = accent & 0x00FFFFFF;
        // 舞台底光：中心很淡的一团暖光
        stageGlowBmp = radial(160, new int[]{rgb | 0x1E000000, rgb | 0x0A000000, 0x00000000},
                new float[]{0f, 0.55f, 1f});
        // 横扫光带：更聚拢的一条光
        bandBmp = radial(128, new int[]{rgb | 0x2E000000, 0x00000000}, null);
        // 正在唱的那个字的光晕
        charGlowBmp = radial(96, new int[]{rgb | 0xFF000000, rgb | 0x80000000, rgb | 0x28000000, 0x00000000},
                new float[]{0f, 0.32f, 0.62f, 1f});
        // 玻璃高光：纯白柔光团，倾斜时扫过字面
        if (sheenBmp == null) {
            sheenBmp = radial(160, new int[]{0x30FFFFFF, 0x14FFFFFF, 0x00000000},
                    new float[]{0f, 0.5f, 1f});
        }
        if (dotBmp == null) {
            dotBmp = radial(64, new int[]{0xCCFFFFFF, 0x55FFFFFF, 0x00000000},
                    new float[]{0f, 0.35f, 1f});
        }
    }

    // ==================== 3D 空间场景元素 ====================

    /** 初始化空气尘埃粒子（固定种子，每次打开同一套构图，不随机闪） */
    private void initScene() {
        java.util.Random rnd = new java.util.Random(20261226L);
        for (int i = 0; i < DUST_N; i++) {
            dustX[i] = rnd.nextFloat();
            dustY[i] = rnd.nextFloat();
            dustD[i] = 0.35f + rnd.nextFloat() * 1.05f;
            dustR[i] = 0.0045f + rnd.nextFloat() * 0.013f;
            dustP[i] = rnd.nextFloat();
        }
    }

    /** 空气尘埃：近大远小、近快远慢，轻微上浮与闪烁——深度视差最直观的一层 */
    private void drawDust(Canvas c, int w, int h, long sys, float shiftX, float shiftY) {
        if (dotBmp == null) return;
        float tsec = sys / 1000f;
        float mn = Math.min(w, h);
        tmpSrc.set(0, 0, dotBmp.getWidth(), dotBmp.getHeight());
        for (int i = 0; i < DUST_N; i++) {
            float d = dustD[i];
            float fy = dustY[i] - tsec * 0.004f * (0.4f + d * 0.6f);
            fy = fy - (float) Math.floor(fy);
            float px = dustX[i] * w + (float) Math.sin(tsec * 0.13f + dustP[i] * 6.3f) * w * 0.018f
                    + shiftX * d * 1.1f;
            float py = fy * h + shiftY * d * 1.1f;
            float r = dustR[i] * mn * (0.7f + 0.5f * d);
            int a = (int) (255 * (0.10f + 0.20f * (0.5f + 0.5f * (float) Math.sin(
                    tsec * (0.45f + dustP[i] * 0.9f) + dustP[i] * 20f))));
            bmpPaint.setAlpha(a);
            tmpRect.set(px - r, py - r, px + r, py + r);
            c.drawBitmap(dotBmp, tmpSrc, tmpRect, bmpPaint);
        }
        bmpPaint.setAlpha(255);
    }

    /**
     * 顶部悬浮玻璃专辑卡 + 歌名/歌手 + 环绕光轨。
     * 解决「太空」：把上方原本空着的一大块做成有纵深的悬浮主体，跟着 yaw/pitch 一起做反向视差，
     * 与下方歌词共用同一套镜头，3D 感更完整；同时不压到歌词。
     */
    private void drawAmbientScene(Canvas c, float w, float h, long sys, boolean playing,
                                  float yawDeg, float pitchDeg, float shiftX, float shiftY) {
        if (w <= 0 || h <= 0) return;
        float coverSize = Math.min(w * 0.27f, h * 0.215f);
        if (coverSize < 10f) return;
        float ccx = w / 2f;
        float ccy = h * 0.165f;

        // 专辑卡背后的柔和光晕（跟舞台底光同一张预渲染贴图，零分配）
        if (stageGlowBmp != null) {
            float gr = coverSize * 1.65f;
            tmpSrc.set(0, 0, stageGlowBmp.getWidth(), stageGlowBmp.getHeight());
            float gx = ccx + shiftX * 0.30f, gy = ccy + shiftY * 0.30f;
            tmpRect.set(gx - gr, gy - gr, gx + gr, gy + gr);
            bmpPaint.setAlpha(255);
            c.drawBitmap(stageGlowBmp, tmpSrc, tmpRect, bmpPaint);
        }

        // 整张专辑卡与光轨放进 3D 摄像机：与歌词同向透视 + 陀螺仪反向视差
        c.save();
        apply3d(c, w / 2f, ccy, yawDeg * 0.86f, pitchDeg * 0.86f, shiftX * 0.58f, shiftY * 0.58f);

        float half = coverSize / 2f;
        tmpRect.set(ccx - half, ccy - half, ccx + half, ccy + half);
        float rr = coverSize * 0.21f;
        if (coverCardBmp != null && !coverCardBmp.isRecycled()) {
            artPaint.setShader(null);
            artPaint.setAlpha(255);
            c.drawBitmap(coverCardBmp, null, tmpRect, artPaint);
        } else {
            strokePaint.setStyle(Paint.Style.FILL);
            strokePaint.setColor(0x26FFFFFF);
            c.drawRoundRect(tmpRect, rr, rr, strokePaint);
            text.setShader(null);
            text.setFakeBoldText(true);
            text.setTextSize(coverSize * 0.42f);
            text.setColor(0xCCFFF1E6);
            text.setAlpha(210);
            c.drawText("♪", ccx, ccy + coverSize * 0.15f, text);
            text.setAlpha(255);
        }

        // 玻璃描边
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1.1f * density);
        strokePaint.setColor(0x73FFFFFF);
        c.drawRoundRect(tmpRect, rr, rr, strokePaint);

        // 环绕光轨：一圈极细玻璃环 + 两段反向旋转的暖色弧，视觉上像悬浮唱片
        strokePaint.setStyle(Paint.Style.STROKE);
        float ringR = coverSize * 0.80f;
        strokePaint.setStrokeWidth(0.9f * density);
        strokePaint.setColor(0x24FFFFFF);
        c.drawCircle(ccx, ccy, ringR, strokePaint);
        float outerR = coverSize * 0.96f;
        strokePaint.setStrokeWidth(0.8f * density);
        strokePaint.setColor(0x14FFFFFF);
        c.drawCircle(ccx, ccy, outerR, strokePaint);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeWidth(1.7f * density);
        int arcCol = (accent & 0x00FFFFFF) | 0x99000000;
        strokePaint.setColor(arcCol);
        float sweep = (orbitPhase * 0.050f) % 360f;
        tmpRect.set(ccx - ringR, ccy - ringR, ccx + ringR, ccy + ringR);
        c.drawArc(tmpRect, sweep, 62f, false, strokePaint);
        tmpRect.set(ccx - outerR, ccy - outerR, ccx + outerR, ccy + outerR);
        strokePaint.setColor((accent & 0x00FFFFFF) | 0x55000000);
        c.drawArc(tmpRect, -sweep * 0.7f + 130f, 34f, false, strokePaint);
        strokePaint.setStrokeCap(Paint.Cap.BUTT);
        c.restore();

        // 歌名 / 歌手：轻微视差，别跟着卡一起大幅倾斜，保证好读
        float tx = ccx + shiftX * 0.40f;
        float titleBase = ccy + half + 20f * density + shiftY * 0.40f;
        text.setTextAlign(Paint.Align.CENTER);
        text.setShader(null);
        String title = songTitle == null ? "" : songTitle.trim();
        if (title.isEmpty()) title = "未在播放";
        if (title.length() > 16) title = title.substring(0, 15) + "…";
        text.setFakeBoldText(true);
        text.setTextSize(Math.max(13f * density, Math.min(16.5f * density, w * 0.044f)));
        text.setColor(0xF2FFFFFF);
        text.setAlpha(238);
        c.drawText(title, tx, titleBase, text);
        String artist = songArtist == null ? "" : songArtist.trim();
        if (!artist.isEmpty() && !"本地".equals(artist)) {
            if (artist.length() > 20) artist = artist.substring(0, 19) + "…";
            text.setFakeBoldText(false);
            text.setTextSize(Math.max(10.5f * density, Math.min(12.5f * density, w * 0.033f)));
            text.setColor((accent & 0x00FFFFFF) | 0xCC000000);
            text.setAlpha(205);
            c.drawText(artist, tx, titleBase + 17.5f * density, text);
        }
        text.setAlpha(255);
    }

    /** 底部细声波：随播放位置起伏，填补歌词与播控之间的大片空白，不抢字 */
    private void drawSpectrum(Canvas c, float w, float h, float cy, long sys, boolean playing, long t) {
        int n = 27;
        float barW = 2.0f * density;
        float gap = 4.2f * density;
        float totalW = n * barW + (n - 1) * gap;
        if (totalW > w * 0.72f) {
            float k = (w * 0.72f) / totalW;
            barW *= k; gap *= k; totalW = n * barW + (n - 1) * gap;
        }
        float x0 = (w - totalW) / 2f + barW / 2f;
        float baseY = cy + h * 0.205f;
        if (baseY > h - 12f * density) baseY = h - 12f * density;
        float mid = (n - 1) / 2f;
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeWidth(barW);
        int rgb = accent & 0x00FFFFFF;
        for (int i = 0; i < n; i++) {
            float ph = i * 0.56f;
            float a1 = (float) Math.sin(t * 0.0042f + ph * 1.7f);
            float a2 = (float) Math.sin(t * 0.0071f - ph * 0.9f + 1.3f);
            float wv = 0.38f + 0.62f * Math.abs(a1 * 0.55f + a2 * 0.45f);
            if (!playing) wv = 0.20f + 0.10f * (float) Math.sin(i * 0.95f + sys * 0f);
            float fade = 1f - Math.abs(i - mid) / Math.max(1f, mid) * 0.72f;
            float hgt = (2.4f + 10.5f * wv) * density * (0.55f + 0.45f * fade);
            float x = x0 + i * (barW + gap);
            int col = mix(rgb | 0xFF000000, 0xFFFFFFFF, 0.20f);
            wavePaint.setColor(col);
            wavePaint.setAlpha((int) (255 * (0.14f + 0.34f * wv) * (0.45f + 0.55f * fade)));
            c.drawLine(x, baseY - hgt / 2f, x, baseY + hgt / 2f, wavePaint);
        }
    }

    // ==================== 传感器：陀螺仪 / 姿态 / 重力倾角 ====================

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startSensors();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(longPressTask);
        stopSensors();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            if (getWindowToken() != null) startSensors();
        } else {
            stopSensors();
        }
    }

    private void startSensors() {
        if (sensorOn) return;
        try {
            if (sensors == null) {
                sensors = (SensorManager) getContext().getSystemService(Context.SENSOR_SERVICE);
            }
            if (sensors == null) return;
            // 优先 GAME_ROTATION_VECTOR（不带磁力计，不漂移、不依赖地磁环境），没有再用 ROTATION_VECTOR
            Sensor s = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
            if (s == null) s = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (s != null) {
                useAccel = false;
                rotReady = false;
                rawX = rawY = rawR = tgtX = tgtY = tgtR = 0f;
                if (sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)) {
                    sensorOn = true;
                    return;
                }
            }
            Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (a != null && sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME)) {
                useAccel = true;
                accReady = false;
                sensorOn = true;
            }
        } catch (Exception ignored) {
        }
    }

    private void stopSensors() {
        if (sensors != null && sensorOn) {
            try {
                sensors.unregisterListener(this);
            } catch (Exception ignored) {
            }
        }
        sensorOn = false;
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (e == null || e.values == null || e.sensor == null) return;
        int type = e.sensor.getType();
        if (type == Sensor.TYPE_GAME_ROTATION_VECTOR || type == Sensor.TYPE_ROTATION_VECTOR) {
            if (e.values.length < 3) return;
            SensorManager.getRotationMatrixFromVector(rotMat, e.values);
            // 跟随屏幕旋转重映射显示坐标轴，横屏/倒屏时左右上下不会反、也不会失灵
            int rotation = 0;
            try {
                android.view.Display d = getDisplay();
                if (d != null) rotation = d.getRotation();
            } catch (Exception ignored) {
            }
            if (rotation != lastRotation) {
                lastRotation = rotation;
                rotReady = false;
                rawX = rawY = rawR = 0f;
            }
            if (rotation != android.view.Surface.ROTATION_0) {
                int axisX = android.view.Surface.ROTATION_90 == rotation ? SensorManager.AXIS_Y
                        : (android.view.Surface.ROTATION_270 == rotation ? SensorManager.AXIS_MINUS_Y : SensorManager.AXIS_MINUS_X);
                int axisY = android.view.Surface.ROTATION_90 == rotation ? SensorManager.AXIS_MINUS_X
                        : (android.view.Surface.ROTATION_270 == rotation ? SensorManager.AXIS_X : SensorManager.AXIS_MINUS_Y);
                if (SensorManager.remapCoordinateSystem(rotMat, axisX, axisY, remapMat)) {
                    System.arraycopy(remapMat, 0, rotMat, 0, 9);
                }
            }
            if (!rotReady) {
                System.arraycopy(rotMat, 0, baseMat, 0, 9);
                rotReady = true;
                return;
            }
            SensorManager.getAngleChange(angleChg, rotMat, baseMat);
            // 0.44rad(约25°)打满：小幅倾斜就能看出立体视差，大幅也不会翻出画面
            float nx = shapeGyro(-angleChg[2] / 0.44f);
            float ny = shapeGyro(-angleChg[1] / 0.44f);
            float nr = shapeGyro(-angleChg[0] / 0.55f);
            // 只做极轻的传感器去噪；主要顺滑交给 onDraw 里的帧率无关弹簧（事件快慢都不抖）
            float k = type == Sensor.TYPE_GAME_ROTATION_VECTOR ? 0.48f : 0.30f;
            rawX += (nx - rawX) * k;
            rawY += (ny - rawY) * k;
            rawR += (nr - rawR) * k;
            tgtX = clamp(rawX, -1f, 1f);
            tgtY = clamp(rawY, -1f, 1f);
            tgtR = clamp(rawR, -1f, 1f);
            if (Math.abs(tgtX - curX) > 0.0015f || Math.abs(tgtY - curY) > 0.0015f
                    || Math.abs(tgtR - curR) > 0.0015f) {
                invalidate();
            }
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            if (e.values.length < 3) return;
            float g = SensorManager.GRAVITY_EARTH;
            if (!accReady) {
                accBase[0] = e.values[0] / g;
                accBase[1] = e.values[1] / g;
                accBase[2] = e.values[2] / g;
                accReady = true;
                return;
            }
            float ax = e.values[0] / g - accBase[0];
            float az = e.values[2] / g - accBase[2];
            float nx = shapeGyro(-ax * 2.5f);     // 往右倾 → 舞台往左
            float ny = shapeGyro(az * 2.5f);      // 上沿后仰 → 像抬头
            rawX += (nx - rawX) * 0.22f;
            rawY += (ny - rawY) * 0.22f;
            tgtX = clamp(rawX, -1f, 1f);
            tgtY = clamp(rawY, -1f, 1f);
            if (Math.abs(tgtX - curX) > 0.002f || Math.abs(tgtY - curY) > 0.002f) invalidate();
        }
    }

    /** 死区（3.5% 忽略手持微颤）+ 柔化响应曲线：小幅好操控，大幅有张力。 */
    private static float shapeGyro(float v) {
        float x = clamp(v, -1.2f, 1.2f);
        float a = Math.abs(x);
        float dz = 0.035f;
        if (a <= dz) return 0f;
        float u = Math.min(1.2f, (a - dz) / (1f - dz));
        float shaped = (float) Math.pow(u, 1.12f);
        return x < 0f ? -shaped : shaped;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    /** 给一层画布套 3D 透视：绕 (px,py) 做 yaw/pitch 旋转，并平移 (dx,dy) */
    private void apply3d(Canvas c, float px, float py, float yawDeg, float pitchDeg, float dx, float dy) {
        if (Math.abs(yawDeg) < 0.02f && Math.abs(pitchDeg) < 0.02f
                && Math.abs(dx) < 0.05f && Math.abs(dy) < 0.05f) {
            return;
        }
        mat3d.reset();
        cam3d.save();
        cam3d.rotateX(pitchDeg);
        cam3d.rotateY(yawDeg);
        cam3d.getMatrix(mat3d);
        cam3d.restore();
        mat3d.preTranslate(-px, -py);
        mat3d.postTranslate(px + dx, py + dy);
        c.concat(mat3d);
    }

    private static Bitmap radial(int size, int[] colors, float[] stops) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = size / 2f;
        p.setShader(new RadialGradient(r, r, r, colors, stops, Shader.TileMode.CLAMP));
        c.drawCircle(r, r, r, p);
        return b;
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long sys = SystemClock.uptimeMillis();
        long t = clock.now(sys) + offsetMs;

        if (state != STATE_READY) {
            drawHint(c, w, h);
            if (isShown() && state == STATE_LOADING) postInvalidateOnAnimation();
            return;
        }
        if (stageGlowBmp == null || glowAccent != accent) buildGlows();

        float base = baseSize(w, h);
        if (cur != null && (w != cacheW || h != cacheH || Math.abs(base - cacheBase) > 0.5f)) {
            cur = null;   // 尺寸或缩放变了，重排
            prev = null;
        }
        int idx = indexAt(t);
        if (idx < 0) idx = 0;
        idx = Math.min(idx, lines.size() - 1);

        if (cur == null) {
            prev = null;
            buildAround(idx, base, w);
            // 首帧/重排/歌词晚到：直接把当前句放到正中并完全亮起，不再从半透明慢慢淡入
            lineAt = sys - 1000L;
            scrollPos = idx;
        } else if (idx != curIdx) {
            Lyr leaving = cur;              // 保留上一句用于退场动画（淡出 + 上浮 + 缩小进深）
            buildAround(idx, base, w);
            prev = leaving;
            // 换句：新句从下方托入 + 3D 聚焦淡入，旧句向上淡出，430ms 完成
            lineAt = sys;
            scrollPos = idx;
        }

        long fdt = frameAt == 0 ? 16 : Math.max(4, Math.min(56, sys - frameAt));
        frameAt = sys;

        float cx = w / 2f;
        float cy = h * 0.585f;               // 歌词舞台中线（下移给顶部专辑卡留位置）

        float blockH = cur.blockH;
        float scrollDy = 0f;

        // 换句过渡：旧句 0~65% 向上飘走淡出，新句从 15% 起从下方 16dp 托入并聚焦（缩放 0.955→1，倾角 -4.5°→0）,
        // 全程 430ms；新句落位后逐字扫光/灯珠继续按真实时间走，不会为了动画拖慢同步。
        lineIn = clamp((sys - lineAt) / LINE_TRANSITION_MS, 0f, 1f);
        float ease = 1f - (float) Math.pow(1f - lineIn, 3f);
        float inAlpha = 0.28f + 0.72f * ease;
        float inScale = 0.955f + 0.045f * ease;
        float inTilt = -(1f - ease) * 4.5f;
        float inLift = (1f - ease) * 16f * density;
        if (lineIn >= 1f) prev = null;

        // 整句进度只用于底部柔和底光的跟随，不再拿一块模糊光带横着盖在字面上（会发糊、显乱）
        float lineStart = time(idx);
        float lineEndV = idx < lineEnd.length ? lineEnd[idx] : lineStart + 3000;
        float sungFrac = clamp((t - lineStart) / Math.max(1f, lineEndV - lineStart), 0f, 1f);

        // ── 陀螺仪悬浮：帧率无关的液态弹簧（有跟手、有轻微惯性回弹、不抖）──
        float remain = Math.min(0.048f, fdt / 1000f);
        final float springK = 430f, springDamp = 37f;
        while (remain > 0.0001f) {
            float step = Math.min(0.012f, remain);
            remain -= step;
            float axx = (tgtX - curX) * springK - velX * springDamp;
            float ayy = (tgtY - curY) * springK - velY * springDamp;
            float arr = (tgtR - curR) * 320f - velR * 34f;
            velX += axx * step;
            velY += ayy * step;
            velR += arr * step;
            curX += velX * step;
            curY += velY * step;
            curR += velR * step;
        }
        if (Math.abs(tgtX - curX) < 0.0012f && Math.abs(velX) < 0.012f) { curX = tgtX; velX = 0f; }
        if (Math.abs(tgtY - curY) < 0.0012f && Math.abs(velY) < 0.012f) { curY = tgtY; velY = 0f; }
        if (Math.abs(tgtR - curR) < 0.0012f && Math.abs(velR) < 0.012f) { curR = tgtR; velR = 0f; }
        curX = clamp(curX, -1.08f, 1.08f);
        curY = clamp(curY, -1.08f, 1.08f);
        curR = clamp(curR, -1.05f, 1.05f);

        // ── 触摸拖拽惯性 + 回弹：没有陀螺仪也能转着看 3D ──
        if (!dragActive) {
            dragYaw += dragVelYaw;
            dragPitch += dragVelPitch;
            dragVelYaw *= 0.90f;
            dragVelPitch *= 0.90f;
            float ret = 1f - (float) Math.exp(-fdt / 560f);
            dragYaw += (0f - dragYaw) * ret;
            dragPitch += (0f - dragPitch) * ret;
            if (Math.abs(dragYaw) < 0.05f && Math.abs(dragVelYaw) < 0.02f) {
                dragYaw = 0f;
                dragVelYaw = 0f;
            }
            if (Math.abs(dragPitch) < 0.05f && Math.abs(dragVelPitch) < 0.02f) {
                dragPitch = 0f;
                dragVelPitch = 0f;
            }
        }

        // ── 镜头姿态：静止时只有极慢的呼吸（±4°），主要立体感交给陀螺仪反向视差和拖拽，
        // 不再让整个舞台持续大幅摇晃（字一直在歪，观感廉价、还容易晕）。
        boolean playing = clock.isPlaying();
        if (playing) orbitPhase += fdt;
        float o1 = (float) Math.sin(orbitPhase / 9500f);
        float o2 = (float) Math.sin(orbitPhase / 17300f + 0.9f);
        float baseYaw = playing ? (o1 * 4.2f + o2 * 1.6f) : -4.0f;
        float basePitch = playing ? ((float) Math.cos(orbitPhase / 13700f) * 2.0f) : 2.0f;
        float kick = 0f;
        float yawDeg = clamp(baseYaw + curX * 18f + dragYaw, -28f, 28f);
        float pitchDeg = clamp(basePitch - curY * 10.5f + dragPitch, -16f, 16f);
        float nyaw = yawDeg / 16f;
        float npitch = pitchDeg / 10f;
        float shiftX = -nyaw * w * 0.050f + curR * w * 0.010f;    // 往右转 → 画面往左（反向视差）+ 轻微歪头横移
        float shiftY = npitch * h * 0.022f;
        float stageX = cx + sungFrac * w * 0.012f + shiftX * 0.18f;  // 底光跟随整句进度轻移
        float breathe = 0f;   // 主句文字不做持续上下浮动：稳住基线，读起来才精致

        // ── 1. 最远层：舞台底光 ──
        float glowR = Math.max(w * 0.60f, base * 4.0f);
        tmpSrc.set(0, 0, stageGlowBmp.getWidth(), stageGlowBmp.getHeight());
        float gx = stageX, gy = cy + scrollDy + shiftY * 0.18f;
        tmpRect.set(gx - glowR, gy - glowR, gx + glowR, gy + glowR);
        bmpPaint.setAlpha(255);
        c.drawBitmap(stageGlowBmp, tmpSrc, tmpRect, bmpPaint);

        // ── 2. 远景：空气尘埃（只留细小光点，近大远小、近快远慢）──
        drawDust(c, w, h, sys, shiftX, shiftY);

        // ── 2.2 环绕粒子轨道·背面层（在邻句和主句后面）──
        drawOrbit(c, w, h, cx, cy, base, yawDeg, shiftX, shiftY, false);

        // ── 2.5 顶部悬浮专辑卡 + 歌名/歌手 + 环绕光轨（同镜头反向视差，补足上方构图）──
        drawAmbientScene(c, w, h, sys, playing, yawDeg, pitchDeg, shiftX, shiftY);

        // ── 3. 中景：邻句按句距向后退，整列像贴在一个向内凹的 3D 歌词弧面上 ──
        float gap1 = base * 0.42f;
        float gap2 = base * 0.34f;
        float yUp1 = 0f, yUp2 = 0f, yDn1 = 0f, yDn2 = 0f;
        if (nbr[1] != null) yUp1 = cy + scrollDy - blockH * 0.5f - gap1 - nbr[1].blockH * 0.5f;
        if (nbr[0] != null && nbr[1] != null)
            yUp2 = yUp1 - nbr[1].blockH * 0.5f - gap2 - nbr[0].blockH * 0.5f;
        if (nbr[2] != null) yDn1 = cy + scrollDy + blockH * 0.5f + gap1 + nbr[2].blockH * 0.5f;
        if (nbr[3] != null && nbr[2] != null)
            yDn2 = yDn1 + nbr[2].blockH * 0.5f + gap2 + nbr[3].blockH * 0.5f;
        float nbrIn = 0.28f + 0.72f * ease;
        drawNeighbor(c, nbr[0], cx, cy, yUp2, -2, yawDeg, pitchDeg, shiftX, shiftY, nbrIn);
        drawNeighbor(c, nbr[1], cx, cy, yUp1, -1, yawDeg, pitchDeg, shiftX, shiftY, nbrIn);
        drawNeighbor(c, nbr[2], cx, cy, yDn1, 1, yawDeg, pitchDeg, shiftX, shiftY, nbrIn);
        drawNeighbor(c, nbr[3], cx, cy, yDn2, 2, yawDeg, pitchDeg, shiftX, shiftY, nbrIn);

        // ── 3.5 上一句退场：向上飘走 + 缩小进深 + 淡出（在前景主句后面，形成连续换句过渡）──
        if (prev != null && lineIn < 1f) {
            drawLeaving(c, cx, cy, yawDeg, pitchDeg, shiftX, shiftY, lineIn);
        }

        // ── 4. 前景主句：稳定清晰的 3D 立体字（4 层暗部挤出）+ 逐字扫光/跳字灯珠 ──
        float stageCy = cy + scrollDy + breathe + inLift;
        c.save();
        apply3d(c, cx, stageCy, yawDeg, pitchDeg + inTilt, shiftX, shiftY);

        float step = 0.95f * density;
        // 投影方向跟着陀螺仪/拖拽走：转动手机时字厚挤出方向一起偏，3D 更真
        float exK = clamp(0.80f + curX * 0.86f + curR * 0.26f + dragYaw * 0.015f, 0.32f, 1.50f);
        float eyK = clamp(1.12f - curY * 0.72f, 0.60f, 1.60f);
        for (int k = EXTRUDE_LAYERS; k >= 1; k--) {
            drawDepth(c, cx + step * k * exK, stageCy + step * k * eyK,
                    inAlpha * (0.42f - 0.065f * k), inScale);
        }
        float peakGlow = drawCurrent(c, cx, stageCy, t, inAlpha, inScale);
        c.restore();

        // ── 4.2 环绕粒子轨道·前景层（画在主句前面，和背面粒子形成前后遮挡）──
        drawOrbit(c, w, h, cx, cy, base, yawDeg, shiftX, shiftY, true);

        // ── 底部细声波：补足歌词与播控之间的空白，随播放位置轻微起伏 ──
        drawSpectrum(c, w, h, cy, sys, playing, t);

        // 右侧音量 HUD（只显示软件内音量）
        if (sys < volHudUntil) {
            float hudW = 42f * density, hudH = 138f * density;
            float hx = w - hudW - 10f * density, hy = cy - hudH * 0.5f;
            float ha = clamp((volHudUntil - sys) / 260f, 0f, 1f);
            volPaint.setShader(null);
            volPaint.setStyle(Paint.Style.FILL);
            volPaint.setColor(0xE6140F12);
            volPaint.setAlpha((int) (225 * ha));
            c.drawRoundRect(hx, hy, hx + hudW, hy + hudH, hudW * 0.5f, hudW * 0.5f, volPaint);
            volPaint.setStyle(Paint.Style.STROKE);
            volPaint.setStrokeWidth(1f * density);
            volPaint.setColor((accent & 0x00FFFFFF) | ((int) (150 * ha) << 24));
            c.drawRoundRect(hx, hy, hx + hudW, hy + hudH, hudW * 0.5f, hudW * 0.5f, volPaint);
            float trX = hx + hudW * 0.5f, trTop = hy + 22f * density, trBot = hy + hudH - 24f * density;
            volPaint.setStyle(Paint.Style.STROKE);
            volPaint.setStrokeCap(Paint.Cap.ROUND);
            volPaint.setStrokeWidth(3.2f * density);
            volPaint.setColor(0x33FFFFFF);
            c.drawLine(trX, trTop, trX, trBot, volPaint);
            float f = clamp(volShowPct / 100f, 0f, 1f);
            volPaint.setColor((accent & 0x00FFFFFF) | ((int) (235 * ha) << 24));
            c.drawLine(trX, trBot, trX, trBot - (trBot - trTop) * f, volPaint);
            volPaint.setStyle(Paint.Style.FILL);
            volPaint.setColor(0xFFFFFFFF);
            volPaint.setAlpha((int) (240 * ha));
            c.drawCircle(trX, trBot - (trBot - trTop) * f, 4.2f * density, volPaint);
            volText.setTextSize(10.5f * density);
            volText.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            volText.setTextAlign(Paint.Align.CENTER);
            volText.setColor(0xFFFFFFFF);
            volText.setAlpha((int) (220 * ha));
            c.drawText(volShowPct + "%", hx + hudW * 0.5f, hy + 15f * density, volText);
            if (sys < volHudUntil - 60) postInvalidateOnAnimation();
        }
        // 播放中 / 入场 / 余光 / 滑动未停 / 视差或拖拽回弹未停 → 继续逐帧；静止后不空转
        boolean settling = scrollPos != idx || curX != tgtX || curY != tgtY || curR != tgtR
                || velX != 0f || velY != 0f || velR != 0f
                || dragYaw != 0f || dragPitch != 0f;
        if (isShown() && (clock.isPlaying() || lineIn < 1f || peakGlow > 0.02f || settling)) {
            postInvalidateOnAnimation();
        }
    }

    /**
     * 12.26.14 环绕光粒轨道：18 颗粒子在倾斜椭圆轨道上运行，sin(a) 决定它在字前还是字后；
     * 陀螺仪反向视差按深度分级（越靠前移得越多），背面层先画、前景层最后画，形成真正的前后空间。
     */
    private void drawOrbit(Canvas c, float w, float h, float cx, float cy, float base,
                           float yawDeg, float shiftX, float shiftY, boolean front) {
        if (dotBmp == null || w <= 0) return;
        float rx = Math.min(w * 0.43f, base * 6.2f);
        float ry = Math.min(h * 0.17f, base * 2.35f);
        float ocx = cx + shiftX * 0.12f;
        float ocy = cy + shiftY * 0.12f;
        float tiltDeg = -9f + yawDeg * 0.55f + (float) Math.sin(orbitPhase / 5200f) * 3f;

        if (!front) {
            c.save();
            c.rotate(tiltDeg, ocx, ocy);
            tmpRect.set(ocx - rx, ocy - ry, ocx + rx, ocy + ry);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeWidth(0.8f * density);
            strokePaint.setColor(0x12FFFFFF);
            c.drawOval(tmpRect, strokePaint);
            strokePaint.setStrokeWidth(1.1f * density);
            strokePaint.setColor((accent & 0x00FFFFFF) | 0x2A000000);
            float a0 = (orbitPhase * 0.020f) % 360f;
            c.drawArc(tmpRect, a0, 58f, false, strokePaint);
            c.drawArc(tmpRect, a0 + 180f, 34f, false, strokePaint);
            strokePaint.setStrokeCap(Paint.Cap.BUTT);
            c.restore();
        }

        float phase = orbitPhase * 0.00015f;
        float tilt = (float) Math.toRadians(tiltDeg);
        float ct = (float) Math.cos(tilt), st = (float) Math.sin(tilt);
        for (int i = 0; i < ORBIT_N; i++) {
            double a = i * Math.PI * 2 / ORBIT_N + phase * (i % 3 == 0 ? 1.25 : 0.85) + i * 0.37;
            float ex = (float) Math.cos(a) * rx;
            float ey = (float) Math.sin(a) * ry;
            float rxp = ex * ct - ey * st;
            float ryp = ex * st + ey * ct;
            float depth = (float) Math.sin(a);            // -1 最后 .. +1 最前
            boolean isFront = depth > 0.05f;
            if (isFront != front) continue;
            float norm = depth * 0.5f + 0.5f;
            float par = 0.28f + 0.62f * norm;
            float px = ocx + rxp + shiftX * par;
            float py = ocy + ryp + shiftY * par;
            float rad = (i % 3 == 0 ? 2.9f : 1.9f) * density * (0.65f + 0.75f * norm);
            int alpha = (int) ((front ? 120f : 52f) * (0.35f + 0.65f * norm));
            tmpSrc.set(0, 0, dotBmp.getWidth(), dotBmp.getHeight());
            tmpRect.set(px - rad, py - rad, px + rad, py + rad);
            bmpPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
            c.drawBitmap(dotBmp, tmpSrc, tmpRect, bmpPaint);
            // 粒子中心再点一粒主色亮芯，比纯白星点更精致
            strokePaint.setStyle(Paint.Style.FILL);
            strokePaint.setColor(mix(accent, 0xFFFFFFFF, 0.42f));
            strokePaint.setAlpha(Math.max(0, Math.min(255, alpha + 30)));
            c.drawCircle(px, py, rad * 0.40f, strokePaint);
        }
        strokePaint.setStyle(Paint.Style.STROKE);
        bmpPaint.setAlpha(255);
    }

    /**
     * 邻句：绕着舞台中心（不是各自句心）做俯仰旋转，整句被推到纵深里——
     * 越远离中心越远 → 退得越深、缩得越小；上面两句向后仰、下面两句向后俯，形成向内凹的 3D 歌词弧面。
     */
    private void drawNeighbor(Canvas c, Lyr N, float cx, float pivotCy, float y, int off,
                              float yawDeg, float pitchDeg, float shiftX, float shiftY,
                              float alphaMul) {
        if (N == null) return;
        int dist = Math.abs(off);
        // rotateX 正值 = 顶部近、底部远：上面的句子要往远处仰 → 负角；下面的句子要往远处俯 → 正角
        float tilt = (dist == 1 ? 15f : 27f) * (off < 0 ? -1f : 1f);
        float par = dist == 1 ? 0.50f : 0.36f;
        c.save();
        apply3d(c, cx, pivotCy, yawDeg * par, pitchDeg * par + tilt, shiftX * par, shiftY * par);
        drawSmall(c, N, cx, y - (1f - alphaMul) * 8f * density, dist == 1 ? 0.36f * alphaMul : 0.15f * alphaMul);
        c.restore();
    }

    /** 换句退场：旧句在 0~65% 过渡时间内向上飘走、缩小、淡出，避免整句硬切 */
    private void drawLeaving(Canvas c, float cx, float cy, float yawDeg, float pitchDeg,
                             float shiftX, float shiftY, float p) {
        Lyr L = prev;
        if (L == null) return;
        float outP = clamp(p / 0.65f, 0f, 1f);
        float outEase = 1f - (float) Math.pow(1f - outP, 2.2f);
        float outAlpha = (float) Math.pow(1f - outP, 1.5f);
        if (outAlpha <= 0.01f) return;
        float dy = -18f * density * outEase;
        float sc = 1f - 0.07f * outEase;
        c.save();
        c.translate(cx, cy + dy);
        c.scale(sc, sc);
        c.translate(-cx, -(cy + dy));
        apply3d(c, cx, cy + dy, yawDeg * 0.70f, pitchDeg * 0.70f + outEase * 4f,
                shiftX * 0.70f, shiftY * 0.70f);
        float rowH = L.rowH;
        float y0 = (cy + dy) - (L.rows - 1) * rowH / 2f + L.size * 0.34f;
        text.setShader(null);
        text.setFakeBoldText(true);
        text.setTextSize(L.size);
        text.setColor(0xFFFFFFFF);
        text.setAlpha((int) (255 * 0.70f * outAlpha));
        String[] glyph = L.glyph;
        boolean[] space = L.space;
        for (int k = 0; k < glyph.length; k++) {
            if (space[k]) continue;
            c.drawText(glyph[k], cx + L.chX[k], y0 + L.rowOf[k] * rowH, text);
        }
        c.restore();
        text.setAlpha(255);
    }

    /** 立体字厚：把整句用主色暗部描在右下偏移处（调用方按层偏移多次），像从字面往后挤出实体厚度 */
    private void drawDepth(Canvas c, float cx, float cy, float alpha, float inScale) {
        Lyr L = cur;
        if (L == null || alpha <= 0.004f) return;
        float size = L.size;
        float rowH = L.rowH;
        float y0 = cy - (L.rows - 1) * rowH / 2f + size * 0.34f;
        boolean scaled = Math.abs(inScale - 1f) > 0.0005f;
        if (scaled) {
            c.save();
            c.translate(cx, cy);
            c.scale(inScale, inScale);
            c.translate(-cx, -cy);
        }
        depthPaint.setTextSize(size);
        depthPaint.setShader(null);
        depthPaint.setColor(mix(accent, 0xFF1E1512, 0.30f));
        depthPaint.setAlpha((int) (255 * clamp(alpha, 0f, 1f)));
        String[] glyph = L.glyph;
        boolean[] space = L.space;
        for (int k = 0; k < glyph.length; k++) {
            if (space[k]) continue;
            c.drawText(glyph[k], cx + L.chX[k], y0 + L.rowOf[k] * rowH, depthPaint);
        }
        if (scaled) c.restore();
        depthPaint.setAlpha(255);
    }

    private void drawSmall(Canvas c, Lyr L, float cx, float y, float alpha) {
        text.setShader(null);
        text.setFakeBoldText(false);
        text.setTextSize(L.size);
        text.setColor(0xFFFFFFFF);
        int a = (int) (255 * alpha);
        text.setAlpha(a);
        float rowH = L.size * 1.30f;
        float y0 = y - (L.rows - 1) * rowH / 2f + L.size * 0.34f;
        String[] glyph = L.glyph;
        boolean[] space = L.space;
        for (int k = 0; k < glyph.length; k++) {
            if (space[k]) continue;
            c.drawText(glyph[k], cx + L.chX[k], y0 + L.rowOf[k] * rowH, text);
        }
    }

    /**
     * 画当前句：12.26.6 动态逐字高亮。
     *  - 每个字按自己的起止时间做从左到右的扫光填充（clip 当前字宽度 * 进度）；
     *  - 到字瞬间该字轻跳一下（放大 1.13 + 上浮 2.4dp，75ms 内回落）并亮起主色光晕；
     *  - 一颗发光灯珠沿着字心平滑滑到下一个字（按下一个字的起唱时间插值），
     *    能在视觉上明确看到高亮「从这一个字跳到下一个字」；
     *  - 句底一条细光束跟着整句演唱进度推进，末端带亮点。
     */
    private float drawCurrent(Canvas c, float cx, float cy, long t, float alpha,
                              float inScale) {
        Lyr L = cur;
        int n = L.s.length();
        float size = L.size;
        float rowH = L.rowH;
        float y0 = cy - (L.rows - 1) * rowH / 2f + size * 0.34f;

        if (Math.abs(inScale - 1f) > 0.0005f) {
            c.save();
            c.translate(cx, cy);
            c.scale(inScale, inScale);
            c.translate(-cx, -cy);
        }

        text.setShader(null);
        text.setFakeBoldText(true);
        text.setTextSize(size);
        String[] glyph = L.glyph;
        boolean[] space = L.space;
        int accentBright = mix(accent, 0xFFFFFFFF, 0.52f);
        int accentSoft = mix(accent, 0xFFF7EFEA, 0.38f);
        float fadeA = clamp(alpha, 0f, 1f);
        float peak = 0f;

        // 12.26.14 字面高光带：随陀螺仪左右转动 + 播放呼吸在整句上扫过，给字面一层玻璃反光
        float sheenPhase = 0.5f + 0.5f * (float) Math.sin(orbitPhase / 2300.0 + curX * 2.0f + curY * 0.8f);
        float hiX = cx + (sheenPhase - 0.5f) * 1.25f * L.maxRowW;
        float sheenW = Math.max(size * 1.5f, L.maxRowW * 0.16f);
        if (sheenBmp != null) {
            float sr = size * 2.1f;
            tmpSrc.set(0, 0, sheenBmp.getWidth(), sheenBmp.getHeight());
            tmpRect.set(hiX - sr, cy - size * 0.40f - sr * 0.52f,
                    hiX + sr, cy - size * 0.40f + sr * 0.52f);
            bmpPaint.setAlpha((int) (30 * fadeA));
            c.drawBitmap(sheenBmp, tmpSrc, tmpRect, bmpPaint);
            bmpPaint.setAlpha(255);
        }

        // 1) 所有字先画一层未唱底色（白 46%），保证未唱字也清晰可读
        text.setColor(0xFFFFFFFF);
        text.setAlpha((int) (255 * 0.44f * fadeA));
        for (int k = 0; k < n; k++) {
            if (space[k]) continue;
            c.drawText(glyph[k], cx + L.chX[k], y0 + L.rowOf[k] * rowH, text);
        }

        // 2) 发光灯珠：在当前字与下一个字之间按起唱时间平滑滑行
        int first = -1, last = -1;
        for (int k = 0; k < n; k++) {
            if (space[k]) continue;
            if (first < 0) first = k;
            last = k;
        }
        if (first >= 0) {
            int active = -1, next = -1;
            for (int k = 0; k < n; k++) {
                if (space[k]) continue;
                if (t >= L.cs[k]) active = k;
            }
            if (active >= 0) {
                for (int k = active + 1; k < n; k++) {
                    if (space[k]) continue;
                    next = k;
                    break;
                }
                float ox = cx + L.chX[active];
                float baseActive = y0 + L.rowOf[active] * rowH;
                float oy = baseActive - size * 0.34f;
                if (next >= 0) {
                    long span = Math.max(1L, (long) (L.cs[next] - L.cs[active]));
                    float g = clamp((t - L.cs[active]) / (float) span, 0f, 1f);
                    g = g * g * (3f - 2f * g);       // easeInOut：到字时稳稳停住再滑走
                    float nx = cx + L.chX[next];
                    float ny = y0 + L.rowOf[next] * rowH - size * 0.34f;
                    ox += (nx - ox) * g;
                    oy += (ny - oy) * g;
                }
                float env = 1f;
                float sinceStart = t - L.cs[first];
                if (sinceStart < 120f) env = clamp(sinceStart / 120f, 0f, 1f);
                float afterLast = t - L.ce[last];
                if (afterLast > 0f) env *= clamp(1f - afterLast / 320f, 0f, 1f);
                if (env > 0.01f) {
                    // 柔和光团（用预渲染径向图，零分配）
                    float orbR = size * 1.18f;
                    tmpSrc.set(0, 0, charGlowBmp.getWidth(), charGlowBmp.getHeight());
                    tmpRect.set(ox - orbR, oy - orbR, ox + orbR, oy + orbR);
                    bmpPaint.setAlpha((int) (58 * env * fadeA));
                    c.drawBitmap(charGlowBmp, tmpSrc, tmpRect, bmpPaint);

                    // 灯珠上沿的一粒小亮点（跟着滑行）
                    if (dotBmp != null) {
                        float dr = Math.max(2.0f * density, size * 0.075f);
                        tmpSrc.set(0, 0, dotBmp.getWidth(), dotBmp.getHeight());
                        float sx = ox, sy = oy - size * 0.60f;
                        tmpRect.set(sx - dr, sy - dr, sx + dr, sy + dr);
                        bmpPaint.setAlpha((int) (185 * env * fadeA));
                        c.drawBitmap(dotBmp, tmpSrc, tmpRect, bmpPaint);
                    }
                }
                peak = Math.max(peak, env);
            }
        }
        tmpSrc.set(0, 0, charGlowBmp.getWidth(), charGlowBmp.getHeight());

        // 3) 逐字：到字时轻跳 + 主色光晕 + 从左到右扫光（clip 到当前字的填充宽度）
        float glowDstSize = size * 1.16f;
        for (int k = 0; k < n; k++) {
            if (space[k]) continue;
            float cs = L.cs[k], ce = L.ce[k];
            if (t < cs) continue;
            float dur = Math.max(1f, ce - cs);
            float q = ce <= cs ? 1f : clamp((t - cs) / dur, 0f, 1f);
            float age = t - cs;
            float pulse = (float) Math.exp(-age / 78f);        // 到字瞬态：约 160ms 内消失
            float after = t - ce;
            float glow;
            if (after <= 0f) glow = 0.72f + 0.28f * pulse;
            else if (after < 420f) glow = 0.72f * (1f - after / 420f);
            else glow = 0f;
            if (glow > peak) peak = glow;

            float x = cx + L.chX[k];
            float baseY = y0 + L.rowOf[k] * rowH;
            float pivotY = baseY - size * 0.34f;

            // 字底柔光
            if (glow > 0.015f) {
                float gr = glowDstSize * (0.50f + 0.08f * pulse);
                tmpRect.set(x - gr, pivotY - gr, x + gr, pivotY + gr);
                bmpPaint.setAlpha((int) (122 * glow * fadeA));
                c.drawBitmap(charGlowBmp, tmpSrc, tmpRect, bmpPaint);
            }

            // 跳字：绕字心轻放大 + 轻微上浮，75ms 回落，干净利落
            float sc = 1f + 0.13f * pulse;
            float rise = 2.4f * density * pulse;
            c.save();
            c.translate(x, pivotY);
            c.scale(sc, sc);
            c.translate(-x, -pivotY - rise);

            // 已唱部分：渐变主色（用纯主色亮部，文字更锐利）；靠近高光带的字提亮，形成转动时扫过字面的反光
            float shn = (x - hiX) / sheenW;
            float shine = (float) Math.exp(-shn * shn * 2.4f);
            text.setShader(null);
            text.setColor(mix(accentBright, 0xFFFFFFFF, 0.52f * shine));
            text.setAlpha((int) (255 * fadeA));
            float w = k < L.chW.length ? L.chW[k] : size * 0.9f;
            if (q > 0.001f) {
                c.save();
                c.clipRect(x - w * 0.5f - 1f, baseY - size * 1.08f,
                        x - w * 0.5f + w * q + 1f, baseY + size * 0.38f);
                c.drawText(glyph[k], x, baseY, text);
                c.restore();
            }
            // 正在唱的最后一个字：未扫到的右半截保持一个暖白过渡，避免硬边
            if (q < 0.999f) {
                text.setColor(mix(accentSoft, 0xFFFFFFFF, 0.34f * shine));
                text.setAlpha((int) (255 * 0.85f * fadeA));
                c.save();
                c.clipRect(x - w * 0.5f + w * q, baseY - size * 1.08f,
                        x + w * 0.5f + 1f, baseY + size * 0.38f);
                c.drawText(glyph[k], x, baseY, text);
                c.restore();
            }
            c.restore();
        }
        text.setAlpha(255);

        // 4) 句底细光束：整句演唱进度（从第一个字到最后一个字），末端带小亮点
        if (first >= 0) {
            float totalStart = L.cs[first];
            float totalEnd = L.ce[last];
            if (totalEnd > totalStart) {
                float prog = clamp((t - totalStart) / (totalEnd - totalStart), 0f, 1f);
                if (prog > 0.001f) {
                    float bw = Math.min(L.maxRowW * 0.78f, size * 8.2f);
                    float bx0 = cx - bw * 0.5f;
                    float by = y0 + (L.rows - 1) * rowH + size * 0.44f;
                    float bh = 1.8f * density;
                    text.setShader(null);
                    // 轨道
                    strokePaint.setStyle(Paint.Style.STROKE);
                    strokePaint.setStrokeCap(Paint.Cap.ROUND);
                    strokePaint.setStrokeWidth(bh);
                    strokePaint.setColor(0x22FFFFFF);
                    c.drawLine(bx0, by, bx0 + bw, by, strokePaint);
                    // 填充
                    strokePaint.setColor((accent & 0x00FFFFFF) | 0xCC000000);
                    c.drawLine(bx0, by, bx0 + bw * prog, by, strokePaint);
                    // 末端亮点
                    if (dotBmp != null) {
                        float dr = 3.4f * density;
                        float hx = bx0 + bw * prog;
                        tmpSrc.set(0, 0, dotBmp.getWidth(), dotBmp.getHeight());
                        tmpRect.set(hx - dr, by - dr, hx + dr, by + dr);
                        bmpPaint.setAlpha((int) (210 * fadeA));
                        c.drawBitmap(dotBmp, tmpSrc, tmpRect, bmpPaint);
                    }
                    strokePaint.setStrokeCap(Paint.Cap.BUTT);
                }
            }
        }
        if (Math.abs(inScale - 1f) > 0.0005f) c.restore();
        return peak;
    }

    private void drawHint(Canvas c, int w, int h) {
        float cx = w / 2f;
        float cy = h * 0.50f;
        text.setShader(null);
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

    // ==================== 触摸：点中间暂停，点上/下邻句跳到那一句 ====================

    private float downX = 0f, downY = 0f;
    private float lastTouchX = 0f, lastTouchY = 0f;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                lastTouchX = downX;
                lastTouchY = downY;
                dragActive = false;
                dragVelYaw = 0f;
                dragVelPitch = 0f;
                volDrag = getWidth() > 0 && downX > getWidth() * 0.84f;
                longPressFired = false;
                removeCallbacks(longPressTask);
                if (volDrag) {
                    volDownY = downY;
                    volStartPct = volumePct;
                    volShowPct = volumePct;
                    volHudUntil = SystemClock.uptimeMillis() + 900;
                    invalidate();
                } else if (state == STATE_READY) {
                    postDelayed(longPressTask, 520);
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = e.getX(), y = e.getY();
                if (volDrag) {
                    float h = Math.max(1f, getHeight());
                    int pct = Math.round(volStartPct + (volDownY - y) / (h * 0.55f) * 100f);
                    pct = Math.max(0, Math.min(100, pct));
                    if (pct != volumePct) {
                        volumePct = pct;
                        volShowPct = pct;
                        if (onVolume != null) onVolume.onVolume(pct);
                    }
                    volHudUntil = SystemClock.uptimeMillis() + 1100;
                    invalidate();
                    return true;
                }
                if (!dragActive) {
                    float tx = x - downX, ty = y - downY;
                    if (tx * tx + ty * ty > Icons.dp(getContext(), 10f) * Icons.dp(getContext(), 10f)) {
                        dragActive = true;          // 超过阈值：改成 3D 拖拽旋转舞台
                        removeCallbacks(longPressTask);
                    }
                }
                if (dragActive) {
                    float dx = x - lastTouchX, dy = y - lastTouchY;
                    float addYaw = clamp(dx * 0.11f, -4f, 4f);
                    float addPitch = clamp(dy * 0.08f, -3f, 3f);
                    dragYaw = clamp(dragYaw + addYaw, -24f, 24f);
                    dragPitch = clamp(dragPitch + addPitch, -12f, 12f);
                    dragVelYaw = dragVelYaw * 0.5f + addYaw * 0.5f;
                    dragVelPitch = dragVelPitch * 0.5f + addPitch * 0.5f;
                    lastTouchX = x;
                    lastTouchY = y;
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPressTask);
                longPressFired = false;
                dragActive = false;
                volDrag = false;
                return true;
            case MotionEvent.ACTION_UP: {
                removeCallbacks(longPressTask);
                if (longPressFired) {
                    longPressFired = false;
                    dragActive = false;
                    volDrag = false;
                    return true;
                }
                if (volDrag) {
                    volDrag = false;
                    if (onVolume != null) onVolume.onVolume(volumePct);
                    volHudUntil = SystemClock.uptimeMillis() + 900;
                    invalidate();
                    return true;
                }
                if (dragActive) {
                    dragActive = false;         // 松手：惯性滑一下再弹回（onDraw 里衰减 + 回正）
                    postInvalidateOnAnimation();
                    return true;
                }
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (Math.abs(dx) > Icons.dp(getContext(), 8) || Math.abs(dy) > Icons.dp(getContext(), 8)) {
                    return true;
                }
                if (state == STATE_EMPTY) {
                    if (onRetry != null) onRetry.run();
                } else if (state == STATE_READY && cur != null) {
                    int w = getWidth();
                    int h = getHeight();
                    float cy = h * 0.585f;
                    float base = baseSize(w, h);
                    float halfBlock = cur.blockH * 0.5f + base * 0.25f;
                    if (Math.abs(e.getY() - cy) <= halfBlock) {
                        if (onTap != null) onTap.run();
                    } else if (onSeek != null) {
                        int curI = Math.max(0, indexAt(now()));
                        int target = e.getY() < cy ? curI - 1 : curI + 1;
                        if (target >= 0 && target < lines.size()) {
                            Haptics.tap(FoliaStageView.this);
                            onSeek.onSeek(time(target));
                        }
                    }
                } else if (onTap != null) {
                    onTap.run();
                }
                performClick();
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