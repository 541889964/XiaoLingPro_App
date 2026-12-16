package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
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
    private float curX = 0f, curY = 0f;      // 平滑后的实际视差
    private long frameAt = 0L;               // 上一帧时刻（算平滑 dt）
    private final Camera cam3d = new Camera();
    private final Matrix mat3d = new Matrix();

    // ── Folia 式空间层次（12.26.1 3D 重做）：漂浮几何 / 轨道光环 / 尘埃 / 镜面倒影 / 自动环绕镜头 ──
    private static final int SHAPE_N = 8;
    // 归一化屏幕坐标 x/y、尺寸(占最小边比例)、深度系数、透明度、自转角速度(°/s)、相位
    private final float[] shX = {0.17f, 0.83f, 0.80f, 0.11f, 0.32f, 0.69f, 0.55f, 0.92f};
    private final float[] shY = {0.15f, 0.17f, 0.72f, 0.72f, 0.26f, 0.80f, 0.11f, 0.50f};
    private final float[] shSize = {0.095f, 0.060f, 0.080f, 0.070f, 0.050f, 0.045f, 0.040f, 0.036f};
    private final float[] shDepth = {0.55f, 0.85f, 0.72f, 0.62f, 1.08f, 1.22f, 0.96f, 0.48f};
    private final float[] shAlpha = {0.11f, 0.10f, 0.085f, 0.09f, 0.075f, 0.07f, 0.08f, 0.065f};
    private final float[] shSpin = {5f, -7f, 6f, -5f, 8f, -9f, 4f, 3f};
    private final int[] shKind = {0, 1, 2, 4, 3, 0, 1, 2};      // 0圆环 1十字 2圆角方 3三角 4菱形
    private final float[] shPhase = {0.3f, 1.7f, 2.9f, 4.1f, 5.3f, 0.9f, 3.6f, 2.2f};
    private Path pathPlus, pathSq, pathTri, pathDia, pathCircle;
    private final Paint deco = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap dotBmp;
    private static final int DUST_N = 28;
    private final float[] dustX = new float[DUST_N], dustY = new float[DUST_N];
    private final float[] dustD = new float[DUST_N], dustR = new float[DUST_N], dustP = new float[DUST_N];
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
    private final Lyr[] nbr = new Lyr[4];   // 上 2、上 1、下 1、下 2

    // 布局缓存的 key
    private int cacheW = -1, cacheH = -1;
    private float cacheBase = -1f;

    private Runnable onRetry;
    private Runnable onTap;
    private OnSeekListener onSeek;

    public interface OnSeekListener {
        void onSeek(long ms);
    }

    public FoliaStageView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        text.setSubpixelText(true);
        text.setFakeBoldText(true);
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

    public void setAccent(int color) {
        accent = color;
        buildGlows();
        invalidate();
    }

    /** 封面只做整屏底图了（播放页自己铺的模糊封面），舞台层不再画它 */
    public void setCover(Bitmap b) {
        invalidate();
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
        return w - Icons.dp(getContext(), 48f);
    }

    /** 量一句话，按 maxW 折行（最多两行），再宽就缩字号 */
    private Lyr measure(String s, float base, float maxW) {
        Lyr L = new Lyr();
        L.s = s;
        int n = s.length();
        float size = base;
        for (int attempt = 0; attempt < 8; attempt++) {
            text.setTextSize(size);
            text.setFakeBoldText(true);
            float[] charsW = new float[n];
            for (int k = 0; k < n; k++) charsW[k] = text.measureText(s, k, k + 1);
            int[] rowOf = new int[n];
            int row = 0;
            float acc = 0f;
            for (int k = 0; k < n; k++) {
                float cw = charsW[k];
                if (row > 0 && acc + cw > maxW) {
                    row++;
                    acc = 0f;
                }
                rowOf[k] = row;
                acc += cw;
            }
            int rows = row + 1;
            if (rows <= 2 || attempt == 7) {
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
                float nSize = base * (Math.abs(off) == 1 ? 0.44f : 0.34f);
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

    /** 初始化漂浮几何路径 + 尘埃粒子（固定种子，每次打开同一套构图，不随机闪） */
    private void initScene() {
        deco.setStyle(Paint.Style.FILL);
        pathPlus = new Path();
        pathPlus.addRect(-0.26f, -1f, 0.26f, 1f, Path.Direction.CW);
        pathPlus.addRect(-1f, -0.26f, 1f, 0.26f, Path.Direction.CW);
        pathSq = new Path();
        pathSq.addRoundRect(new RectF(-0.86f, -0.86f, 0.86f, 0.86f), 0.24f, 0.24f, Path.Direction.CW);
        pathTri = new Path();
        pathTri.moveTo(0f, -1f);
        pathTri.lineTo(0.95f, 0.78f);
        pathTri.lineTo(-0.95f, 0.78f);
        pathTri.close();
        pathDia = new Path();
        pathDia.moveTo(0f, -1f);
        pathDia.lineTo(1f, 0f);
        pathDia.lineTo(0f, 1f);
        pathDia.lineTo(-1f, 0f);
        pathDia.close();
        pathCircle = new Path();
        pathCircle.addCircle(0f, 0f, 1f, Path.Direction.CW);

        java.util.Random rnd = new java.util.Random(20261226L);
        for (int i = 0; i < DUST_N; i++) {
            dustX[i] = rnd.nextFloat();
            dustY[i] = rnd.nextFloat();
            dustD[i] = 0.35f + rnd.nextFloat() * 1.05f;
            dustR[i] = 0.004f + rnd.nextFloat() * 0.012f;
            dustP[i] = rnd.nextFloat();
        }
    }

    /** 漂浮几何：Folia「浮名」式的空间元素——环、十字、圆角方、三角、菱形，深度不同 → 视差与透视不同 */
    private void drawFloatingShapes(Canvas c, int w, int h, long sys, float yawDeg, float pitchDeg,
                                    float shiftX, float shiftY) {
        if (pathCircle == null) return;
        float mn = Math.min(w, h);
        float tsec = sys / 1000f;
        int rgb = mix(accent, 0xFFFFFFFF, 0.5f) & 0x00FFFFFF;
        for (int i = 0; i < SHAPE_N; i++) {
            float depth = shDepth[i];
            float px = shX[i] * w + (float) Math.sin(tsec * 0.21f + shPhase[i]) * mn * 0.026f * depth;
            float py = shY[i] * h + (float) Math.cos(tsec * 0.17f + shPhase[i] * 1.3f) * mn * 0.020f * depth;
            int kind = shKind[i];
            Path p = kind == 0 ? pathCircle : kind == 1 ? pathPlus : kind == 2 ? pathSq
                    : kind == 3 ? pathTri : pathDia;
            float size = mn * shSize[i];
            float tw = 0.72f + 0.28f * (float) Math.sin(tsec * 0.55f + shPhase[i] * 2.1f);
            deco.setShader(null);
            if (kind == 0) {
                deco.setStyle(Paint.Style.STROKE);
                deco.setStrokeWidth(0.085f);   // 单位空间里的线宽（随后 canvas.scale(size) 放大成像素）
            } else {
                deco.setStyle(Paint.Style.FILL);
            }
            deco.setColor(rgb);
            deco.setAlpha((int) (255 * shAlpha[i] * tw));
            c.save();
            apply3d(c, px, py, yawDeg * depth * 1.15f, pitchDeg * depth * 1.15f, shiftX * depth, shiftY * depth);
            c.translate(px, py);
            c.rotate(tsec * shSpin[i] + shPhase[i] * 40f);
            c.scale(size, size);
            c.drawPath(p, deco);
            c.restore();
        }
        deco.setStyle(Paint.Style.FILL);
        deco.setAlpha(255);
    }

    /** 轨道光环：两道倾斜椭圆轨道绕舞台缓慢进动，亮点沿轨运行 */
    private void drawRings(Canvas c, float cx, float cy, float base, long sys, float yawDeg, float pitchDeg,
                           float shiftX, float shiftY) {
        float mn = Math.min(getWidth(), getHeight());
        float R = mn * 0.265f;
        float tsec = sys / 1000f;
        float d = 0.62f;
        int rgb = mix(accent, 0xFFFFFFFF, 0.35f) & 0x00FFFFFF;
        drawRing(c, cx, cy + base * 0.08f, R, yawDeg * d,
                pitchDeg * d + 64f + (float) Math.sin(tsec * 0.35f) * 4f,
                tsec * 9f, shiftX * d, shiftY * d, rgb, 0x40);
        drawRing(c, cx, cy - base * 0.04f, R * 0.66f, yawDeg * d,
                pitchDeg * d - 72f + (float) Math.sin(tsec * 0.27f + 1f) * 3.5f,
                -tsec * 12f, shiftX * d, shiftY * d, rgb, 0x30);
    }

    private void drawRing(Canvas c, float px, float py, float R, float yaw, float pitch, float spinDeg,
                          float dx, float dy, int rgb, int alpha) {
        c.save();
        mat3d.reset();
        cam3d.save();
        cam3d.rotateX(pitch);
        cam3d.rotateY(yaw);
        cam3d.getMatrix(mat3d);
        cam3d.restore();
        mat3d.preTranslate(-px, -py);
        mat3d.postTranslate(px + dx, py + dy);
        c.concat(mat3d);
        c.save();
        c.rotate(spinDeg, px, py);
        ringPaint.setShader(null);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Math.max(1f, R * 0.007f));
        ringPaint.setColor((alpha << 24) | rgb);
        c.drawCircle(px, py, R, ringPaint);
        if (dotBmp != null) {
            float dr = Math.max(Icons.dp(getContext(), 4.5f), R * 0.032f);
            tmpSrc.set(0, 0, dotBmp.getWidth(), dotBmp.getHeight());
            tmpRect.set(px + R - dr, py - dr, px + R + dr, py + dr);
            bmpPaint.setAlpha(235);
            c.drawBitmap(dotBmp, tmpSrc, tmpRect, bmpPaint);
            bmpPaint.setAlpha(255);
        }
        c.restore();
        c.restore();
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
            int a = (int) (255 * (0.07f + 0.15f * (0.5f + 0.5f * (float) Math.sin(
                    tsec * (0.45f + dustP[i] * 0.9f) + dustP[i] * 20f))));
            bmpPaint.setAlpha(a);
            tmpRect.set(px - r, py - r, px + r, py + r);
            c.drawBitmap(dotBmp, tmpSrc, tmpRect, bmpPaint);
        }
        bmpPaint.setAlpha(255);
    }

    /** 当前句底下的细光进度条：随演唱从左往右点亮，像舞台边缘的灯带 */
    private void drawProgressLine(Canvas c, float cx, float y, float maxW, float frac, float alpha) {
        if (maxW <= 0f) return;
        float half = maxW * 0.5f;
        float hgt = Math.max(Icons.dp(getContext(), 1.6f), 1.2f * density);
        Paint p = deco;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        p.setAlpha((int) (26 * clamp(alpha, 0f, 1f)));
        tmpRect.set(cx - half, y - hgt * 0.5f, cx + half, y + hgt * 0.5f);
        c.drawRoundRect(tmpRect, hgt, hgt, p);
        float fx = cx - half + maxW * clamp(frac, 0f, 1f);
        if (fx > cx - half + hgt) {
            int rgb = mix(accent, 0xFFFFFFFF, 0.35f) & 0x00FFFFFF;
            p.setColor(rgb);
            p.setAlpha((int) (150 * clamp(alpha, 0f, 1f)));
            tmpRect.set(cx - half, y - hgt * 0.5f, fx, y + hgt * 0.5f);
            c.drawRoundRect(tmpRect, hgt, hgt, p);
            if (dotBmp != null) {
                float dr = hgt * 4.5f;
                tmpSrc.set(0, 0, dotBmp.getWidth(), dotBmp.getHeight());
                tmpRect.set(fx - dr, y - dr, fx + dr, y + dr);
                bmpPaint.setAlpha((int) (200 * clamp(alpha, 0f, 1f)));
                c.drawBitmap(dotBmp, tmpSrc, tmpRect, bmpPaint);
                bmpPaint.setAlpha(255);
            }
        }
        p.setAlpha(255);
    }

    // ==================== 传感器：陀螺仪 / 姿态 / 重力倾角 ====================

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startSensors();
    }

    @Override
    protected void onDetachedFromWindow() {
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
            if (!rotReady) {
                System.arraycopy(rotMat, 0, baseMat, 0, 9);
                rotReady = true;
                return;
            }
            // 相对基准姿态的转角（弧度）。注意 AOSP getAngleChange 的输出顺序是
            // 「绕 Z、绕 X、绕 Y」三轴的内在转角：angleChg[0]=绕Z(歪头)，[1]=绕X(俯仰)，[2]=绕Y(左右转)。
            // （核对过 AOSP 源码：rd = prevR^T·R，yaw 绕 +Y 正角 → [2]=+，俯仰绕 +X 正角 → [1]=−）
            SensorManager.getAngleChange(angleChg, rotMat, baseMat);
            // 往右转 = 绕 +Y 负角，取反后 tgtX>0 表示「手机往右转」→ 舞台反向往左 (见 onDraw)
            float nx = clamp(-angleChg[2] / 0.36f, -1f, 1f);
            // 上沿朝后仰（屏幕朝上 / 像抬头看远方）= 绕 +X 负角，取反后 tgtY>0
            float ny = clamp(-angleChg[1] / 0.36f, -1f, 1f);
            tgtX += (nx - tgtX) * 0.62f;
            tgtY += (ny - tgtY) * 0.62f;
            if (Math.abs(tgtX - curX) > 0.002f || Math.abs(tgtY - curY) > 0.002f) invalidate();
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
            float nx = clamp(-ax * 2.2f, -1f, 1f);     // 往右倾 → 舞台往左
            float ny = clamp(az * 2.2f, -1f, 1f);      // 上沿后仰 → 像抬头
            tgtX += (nx - tgtX) * 0.22f;
            tgtY += (ny - tgtY) * 0.22f;
            if (Math.abs(tgtX - curX) > 0.002f || Math.abs(tgtY - curY) > 0.002f) invalidate();
        }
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
        if (pathCircle == null) initScene();

        float base = baseSize(w, h);
        if (cur != null && (w != cacheW || h != cacheH || Math.abs(base - cacheBase) > 0.5f)) {
            cur = null;   // 尺寸或缩放变了，重排
        }
        int idx = indexAt(t);
        if (idx < 0) idx = 0;
        idx = Math.min(idx, lines.size() - 1);

        if (cur == null) {
            buildAround(idx, base, w);
            lineAt = sys;
            scrollPos = idx;                 // 首次/重排直接落位
        } else if (idx != curIdx) {
            buildAround(idx, base, w);
            lineAt = sys;                    // 换句：整列滑入 + 入场动效
        }

        long fdt = frameAt == 0 ? 16 : Math.max(4, Math.min(56, sys - frameAt));
        frameAt = sys;

        float cx = w / 2f;
        float cy = h * 0.470f;               // 歌词舞台中线

        // ── 换句：整列歌词像 3D 滚轮一样平滑滑到位（τ≈110ms）──
        float slideK = 1f - (float) Math.exp(-fdt / 110f);
        scrollPos += (idx - scrollPos) * slideK;
        if (Math.abs(idx - scrollPos) < 0.004f) scrollPos = idx;
        float blockH = cur.blockH;
        float slot = blockH * 0.5f + base * 0.44f;      // 当前句与邻句的中心距
        float scrollDy = (idx - scrollPos) * slot;

        // 换句入场：0→1
        lineIn = clamp((sys - lineAt) / 420f, 0f, 1f);
        float ease = 1f - (float) Math.pow(1f - lineIn, 3f);
        float inAlpha = 0.22f + 0.78f * ease;
        float inScale = 0.90f + 0.10f * ease;
        float inTilt = (1f - ease) * 14f;     // 新句带 14° 俯仰倾角由远及近托上来

        // 唱到哪了（整句进度），给光带用
        float lineStart = time(idx);
        float lineEndV = idx < lineEnd.length ? lineEnd[idx] : lineStart + 3000;
        float sungFrac = clamp((t - lineStart) / Math.max(1f, lineEndV - lineStart), 0f, 1f);

        // ── 陀螺仪跟随（帧率无关指数平滑，τ≈85ms）──
        float follow = 1f - (float) Math.exp(-fdt / 85f);
        curX += (tgtX - curX) * follow;
        curY += (tgtY - curY) * follow;
        if (Math.abs(tgtX - curX) < 0.0015f) curX = tgtX;
        if (Math.abs(tgtY - curY) < 0.0015f) curY = tgtY;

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

        // ── 摄像机姿态：播放时自动缓慢环绕（画面始终有空间感）+ 陀螺仪反向 + 拖拽 ──
        boolean playing = clock.isPlaying();
        if (playing) orbitPhase += fdt;
        float o1 = (float) Math.sin(orbitPhase / 4200f);
        float o2 = (float) Math.sin(orbitPhase / 9700f + 1.4f);
        float baseYaw = playing ? (-3.5f + o1 * 6.5f + o2 * 2.5f) : -6.0f;
        float basePitch = playing ? (0.6f + (float) Math.cos(orbitPhase / 6100f) * 2.2f) : 2.0f;
        long sinceLine = sys - lineAt;
        float kick = sinceLine < 1600 ? (float) Math.exp(-sinceLine / 300.0) * 2.2f : 0f;  // 换句镜头轻顿
        float yawDeg = clamp(baseYaw + curX * 11f + dragYaw, -16f, 16f);
        float pitchDeg = clamp(basePitch - curY * 8f + dragPitch + kick, -11f, 11f);
        float nyaw = yawDeg / 13f;
        float npitch = pitchDeg / 10f;
        float shiftX = -nyaw * w * 0.060f;         // 往右转 → 画面往左（反向视差）
        float shiftY = npitch * h * 0.024f;

        // ── 1. 最远层：舞台底光 ──
        float glowR = Math.max(w * 0.62f, base * 4.2f);
        tmpSrc.set(0, 0, stageGlowBmp.getWidth(), stageGlowBmp.getHeight());
        float gx = cx + shiftX * 0.22f, gy = cy + shiftY * 0.22f;
        tmpRect.set(gx - glowR, gy - glowR, gx + glowR, gy + glowR);
        bmpPaint.setAlpha(255);
        c.drawBitmap(stageGlowBmp, tmpSrc, tmpRect, bmpPaint);

        // ── 2. 远景空间层：漂浮几何、轨道光环、尘埃（各自按深度做视差与透视）──
        drawFloatingShapes(c, w, h, sys, yawDeg, pitchDeg, shiftX, shiftY);
        drawRings(c, cx, cy, base, sys, yawDeg, pitchDeg, shiftX, shiftY);
        drawDust(c, w, h, sys, shiftX, shiftY);

        // ── 3. 邻句（上 2、上 1、下 1、下 2）：中景 ──
        for (int d = 0; d < 4; d++) {
            Lyr N = nbr[d];
            if (N == null) continue;
            int off = d == 0 ? -2 : d == 1 ? -1 : d == 2 ? 1 : 2;
            float dist = Math.abs(off);
            float gap = base * 1.10f;
            float ny = cy + scrollDy + (off < 0 ? -1 : 1)
                    * (blockH * 0.5f + base * 0.44f + (dist - 1) * gap);
            float nd = dist == 1 ? 0.60f : 0.44f;
            c.save();
            apply3d(c, cx, ny, yawDeg * nd, pitchDeg * nd, shiftX * nd, shiftY * nd);
            drawSmall(c, N, cx, ny, dist == 1 ? 0.34f : 0.15f);
            c.restore();
        }

        // ── 4. 光带：中前景，跟着整句进度横扫 ──
        float bandX = cx + (sungFrac - 0.5f) * cur.maxRowW + shiftX * 0.78f;
        float bandY = cy + scrollDy + shiftY * 0.78f;
        float bandW = Math.max(base * 1.6f, cur.maxRowW * 0.34f);
        tmpSrc.set(0, 0, bandBmp.getWidth(), bandBmp.getHeight());
        tmpRect.set(bandX - bandW, bandY - bandW, bandX + bandW, bandY + bandW);
        bmpPaint.setAlpha(255);
        c.drawBitmap(bandBmp, tmpSrc, tmpRect, bmpPaint);

        // ── 5. 前景主舞台：当前句（真透视 + 镜面倒影 + 进度光条 + 玻璃高光）──
        c.save();
        apply3d(c, cx, cy + scrollDy, yawDeg, pitchDeg + inTilt, shiftX, shiftY);

        // 地面镜面倒影：把当前句沿地平线翻下去、压扁、衰减——一眼就有「舞台地面」的纵深
        float mirrorY = cy + scrollDy + blockH * 0.5f + Icons.dp(getContext(), 16f);
        c.save();
        c.translate(0f, 1.5f * mirrorY);
        c.scale(1f, -0.52f);
        drawCurrent(c, cx, cy + scrollDy, t, inAlpha * 0.15f, inScale);
        c.restore();

        // 进度光条：字幕底下一条随演唱点亮的细光
        drawProgressLine(c, cx, mirrorY - Icons.dp(getContext(), 7f), cur.maxRowW, sungFrac, inAlpha);

        float peakGlow = drawCurrent(c, cx, cy + scrollDy, t, inAlpha, inScale);

        // 玻璃高光：倾斜时从字面扫过的柔光
        if (sheenBmp != null) {
            float amount = Math.min(1f, Math.abs(yawDeg) * 0.055f + Math.abs(pitchDeg) * 0.03f);
            if (amount > 0.02f) {
                float sr = Math.max(cur.maxRowW * 0.52f, base * 2.2f);
                float sx = cx + (yawDeg / 13f) * cur.maxRowW * 0.46f;
                float sy = cy + scrollDy - (pitchDeg / 10f) * base * 0.5f - blockH * 0.06f;
                tmpSrc.set(0, 0, sheenBmp.getWidth(), sheenBmp.getHeight());
                tmpRect.set(sx - sr, sy - sr, sx + sr, sy + sr);
                bmpPaint.setAlpha((int) (255 * clamp(amount, 0f, 1f) * inAlpha));
                c.drawBitmap(sheenBmp, tmpSrc, tmpRect, bmpPaint);
                bmpPaint.setAlpha(255);
            }
        }
        c.restore();

        // 播放中 / 入场 / 余光 / 滑动未停 / 视差或拖拽回弹未停 → 继续逐帧；静止后不空转
        boolean settling = scrollPos != idx || curX != tgtX || curY != tgtY
                || dragYaw != 0f || dragPitch != 0f || kick > 0f;
        if (isShown() && (clock.isPlaying() || lineIn < 1f || peakGlow > 0.02f || settling)) {
            postInvalidateOnAnimation();
        }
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

    /** 画当前句，返回这一帧里最大的余光强度（用来决定暂停后还要不要继续刷新） */
    private float drawCurrent(Canvas c, float cx, float cy, long t, float alpha,
                              float inScale) {
        Lyr L = cur;
        int n = L.s.length();
        float size = L.size;
        float rowH = L.rowH;
        float y0 = cy - (L.rows - 1) * rowH / 2f + size * 0.34f;   // 第一行的基线

        // 入场缩放走画布矩阵：字号不变，字形缓存不失效，换句那 380ms 不会因重排掉帧
        boolean scaled = Math.abs(inScale - 1f) > 0.0005f;
        if (scaled) {
            c.save();
            c.translate(cx, cy);
            c.scale(inScale, inScale);
            c.translate(-cx, -cy);
        }

        text.setShader(null);
        text.setFakeBoldText(true);
        text.setTextSize(size);

        int accentBright = mix(accent, 0xFFFFFFFF, 0.55f);
        String[] glyph = L.glyph;
        boolean[] space = L.space;
        float peak = 0f;
        float glowDstSize = size * 1.24f;
        int srcW = charGlowBmp.getWidth(), srcH = charGlowBmp.getHeight();
        tmpSrc.set(0, 0, srcW, srcH);

        for (int k = 0; k < n; k++) {
            if (space[k]) continue;
            float cs = L.cs[k], ce = L.ce[k];
            float target;
            if (t <= cs) target = 0f;
            else if (t >= ce) target = 1f;
            else target = (t - cs) / Math.max(1f, ce - cs);

            float age = t - ce;
            float glow;
            if (t >= cs && t < ce) {
                glow = 1f;
            } else if (age >= 0 && age < 560f) {
                glow = 1f - age / 560f;
            } else {
                glow = 0f;
            }
            glow *= glow;
            if (glow > peak) peak = glow;

            // 正在唱的字上浮 + 放大一点，像被气流托起来、朝你靠近
            float rise = 0f;
            boolean singing = t >= cs && t < ce;
            if (singing) {
                float p = (t - cs) / Math.max(1f, ce - cs);
                float bump = (float) Math.sin(Math.PI * p);
                rise = bump * 5f * density;
                text.setTextSize(size * (1f + 0.065f * bump));
            } else {
                text.setTextSize(size);
            }

            float x = cx + L.chX[k];
            float y = y0 + L.rowOf[k] * rowH - rise;

            // 字底光晕：预渲染的径向贴图，按 glow 调透明度（替代每字 setShadowLayer）
            if (glow > 0.02f) {
                float gr = glowDstSize * 0.5f;
                float gy = y - size * 0.36f;
                tmpRect.set(x - gr, gy - gr, x + gr, gy + gr);
                bmpPaint.setAlpha((int) (150 * glow * clamp(alpha, 0f, 1f)));
                c.drawBitmap(charGlowBmp, tmpSrc, tmpRect, bmpPaint);
            }

            int col = mix(0xFFFFFFFF, accentBright, glow * 0.92f);
            float a = (0.40f + 0.60f * target) * alpha;
            text.setColor(col);
            text.setAlpha((int) (255 * clamp(a, 0f, 1f)));
            c.drawText(glyph[k], x, y, text);
        }
        if (scaled) c.restore();
        text.setAlpha(255);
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
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = e.getX(), y = e.getY();
                if (!dragActive) {
                    float tx = x - downX, ty = y - downY;
                    if (tx * tx + ty * ty > Icons.dp(getContext(), 10f) * Icons.dp(getContext(), 10f)) {
                        dragActive = true;          // 超过阈值：改成 3D 拖拽旋转舞台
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
                dragActive = false;
                return true;
            case MotionEvent.ACTION_UP: {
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
                    float cy = h * 0.470f;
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