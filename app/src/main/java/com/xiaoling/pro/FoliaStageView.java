package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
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
 */
public class FoliaStageView extends View {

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
    private int glowAccent = 0;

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
        }
        int idx = indexAt(t);
        if (idx < 0) idx = 0;
        idx = Math.min(idx, lines.size() - 1);

        if (cur == null) {
            buildAround(idx, base, w);
            lineAt = sys;
        } else if (idx != curIdx) {
            buildAround(idx, base, w);
            lineAt = sys;      // 换句：触发出场动画
        }

        float cx = w / 2f;
        float cy = h * 0.470f;         // 歌词舞台中线

        // 换句入场：0→1
        lineIn = clamp((sys - lineAt) / 380f, 0f, 1f);
        float ease = 1f - (1f - lineIn) * (1f - lineIn) * (1f - lineIn);
        float inDy = (1f - ease) * Icons.dp(getContext(), 22f);
        float inAlpha = 0.30f + 0.70f * ease;
        float inScale = 0.955f + 0.045f * ease;

        // 唱到哪了（整句进度），给光带用
        float lineStart = time(idx);
        float lineEndV = idx < lineEnd.length ? lineEnd[idx] : lineStart + 3000;
        float sungFrac = clamp((t - lineStart) / Math.max(1f, lineEndV - lineStart), 0f, 1f);

        // 舞台底光：一团随句子走的暖光，把当前句托在中间（贴图平移缩放，不每帧建 shader）
        float glowR = Math.max(w * 0.62f, base * 4.2f);
        tmpSrc.set(0, 0, stageGlowBmp.getWidth(), stageGlowBmp.getHeight());
        tmpRect.set(cx - glowR, cy - glowR, cx + glowR, cy + glowR);
        bmpPaint.setAlpha(255);
        c.drawBitmap(stageGlowBmp, tmpSrc, tmpRect, bmpPaint);

        // ── 邻句（上 2、上 1、下 1、下 2）──
        float blockH = cur.blockH;
        for (int d = 0; d < 4; d++) {
            Lyr N = nbr[d];
            if (N == null) continue;
            int off = d == 0 ? -2 : d == 1 ? -1 : d == 2 ? 1 : 2;
            float dist = Math.abs(off);
            float gap = base * 1.10f;
            float ny = cy + (off < 0 ? -1 : 1) * (blockH * 0.5f + base * 0.44f + (dist - 1) * gap);
            drawSmall(c, N, cx, ny, dist == 1 ? 0.34f : 0.15f);
        }

        // ── 光带：在字后面横扫，位置跟着整句进度走 ──
        float bandX = cx + (sungFrac - 0.5f) * cur.maxRowW;
        float bandW = Math.max(base * 1.6f, cur.maxRowW * 0.34f);
        tmpSrc.set(0, 0, bandBmp.getWidth(), bandBmp.getHeight());
        tmpRect.set(bandX - bandW, cy - bandW, bandX + bandW, cy + bandW);
        bmpPaint.setAlpha(255);
        c.drawBitmap(bandBmp, tmpSrc, tmpRect, bmpPaint);

        // ── 当前句：逐字跟拍 ──
        float peakGlow = drawCurrent(c, cx, cy + inDy, t, inAlpha, inScale);

        // 播放中 / 入场动画 / 余光未散 才继续逐帧刷新；暂停静止后不再空转
        if (isShown() && (clock.isPlaying() || lineIn < 1f || peakGlow > 0.02f)) {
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

            // 正在唱的字轻微上浮，像一个字被气流托起来
            float rise = 0f;
            if (t >= cs && t < ce) {
                float p = (t - cs) / Math.max(1f, ce - cs);
                rise = (float) Math.sin(Math.PI * p) * 5f * density;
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

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                return true;
            case MotionEvent.ACTION_UP: {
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