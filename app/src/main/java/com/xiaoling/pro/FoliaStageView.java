package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Folia 歌词舞台（第二版，重写）。
 *
 * 和上一版的区别：上一版是「按比例取整 -> 整字跳变」，字是硬切亮的，位置也只在一句换一句时才变；
 * 这一版按每个字的真实时间片做插值，字可以「唱到一半」，亮的部分从左往右长出来，
 * 并且整句有轻微的透视和呼吸，暂停时也不会僵住。
 *
 * 排版规则（对齐官方浮名那一套）：
 * 每个字有自己的字号（0.80~1.25 倍）、基线偏移、倾角和景深；
 * 一句太长时在最优断点拆成两行，两行之间水平错开；上一句、下一句缩小后退。
 */
public class FoliaStageView extends View {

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

    private int state = STATE_LOADING;
    private String source = "";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint deco = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Camera camera = new Camera();
    private final Matrix matrix = new Matrix();

    private Layout cached;
    private int cachedLine = -1;
    private int cachedWidth = 0;
    private float cachedBase = 0;

    private Runnable onRetry;
    private Runnable onTap;

    public FoliaStageView(Context c) {
        super(c);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setSubpixelText(true);
        glowPaint.setTextAlign(Paint.Align.LEFT);
        glowPaint.setTypeface(paint.getTypeface());
        glowPaint.setSubpixelText(true);
    }

    // ---------------- 对外接口（保持和上一版一致） ----------------

    public void setOnRetryListener(Runnable r) {
        onRetry = r;
    }

    public void setOnTapListener(Runnable r) {
        onTap = r;
    }

    public void setAccent(int color) {
        accent = color;
        invalidate();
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
        cached = null;
        invalidate();
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        invalidate();
    }

    public void setPosition(long ms, boolean isPlaying) {
        // 服务端每 500ms 才推一次状态，直接用它会把已经插值走到的进度拽回去，
        // 表现就是歌词一顿一顿往回跳。这里做单调钳制：小幅回退不认，只接受前进或大跳。
        long predicted = now();
        if (playing && isPlaying && ms < predicted && predicted - ms < 1500) {
            ms = predicted;
        }
        basePos = ms;
        baseAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        invalidate();
    }

    /** 拖动进度条后用这个：无条件接受，不做单调钳制 */
    public void resetPosition(long ms, boolean isPlaying) {
        basePos = ms;
        baseAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        invalidate();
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

        if (state != STATE_READY) {
            drawHint(c, w, h);
            return;
        }

        long t = now();
        int idx = indexAt(t);
        if (idx < 0) idx = 0;

        // 平板屏宽翻几倍，纯按比例算字会大得离谱，所以加一个 dp 上限
        float cap = Icons.dp(getContext(), 48);
        float base = Math.min(Math.min(w * 0.118f, h * 0.078f), cap) * scaleMul;
        float cx = w / 2f;
        float cy = h * 0.47f;
        float breath = 1f + 0.006f * (float) Math.sin(t / 1400.0);

        long start = time(idx);
        long end = idx + 1 < lines.size() ? time(idx + 1) : start + 4800;
        if (end <= start) end = start + 3200;
        float prog = clamp((t - start) / (float) (end - start), 0f, 1f);

        int rise = (int) (prog * base * 0.34f);

        drawAmbient(c, cx, cy, w, base);
        drawParticles(c, cx, cy, base, t, prog, idx);

        if (idx > 0) {
            drawNeighbor(c, lines.get(idx - 1)[1], cx, cy - base * 2.30f - rise * 0.6f,
                    base * 0.30f, 58, 1f - prog * 0.25f);
        }
        if (idx + 1 < lines.size()) {
            drawNeighbor(c, lines.get(idx + 1)[1], cx, cy + base * 2.20f - rise * 0.4f,
                    base * 0.31f, 74, 0.72f + prog * 0.28f);
        }

        Layout lay = layoutFor(idx, base, w);
        if (lay != null) {
            if (t - start < 320) {
                c.save();
                c.scale(breath, breath, cx, cy);
                drawLine(c, lay, t, start, end, base, true);
                c.restore();
            } else {
                c.save();
                c.scale(breath, breath, cx, cy);
                drawLine(c, lay, t, start, end, base, false);
                c.restore();
            }
        }

        drawVoice(c, cx, cy + base * 3.12f, base, t, prog);

        if (playing || hasLiveChar(t, start, end)) {
            postInvalidateOnAnimation();
        }
    }

    /**
     * 浮尘：从字下往上飘的细小光点。
     * 全部由 (i, 当前行) 确定性地算出来，不建对象、不进 List，
     * 换句时自然整体换一批，播完一句就自己沉下去。
     */
    private void drawParticles(Canvas c, float cx, float cy, float base, long t, float prog, int idx) {
        deco.setShader(null);
        deco.setStyle(Paint.Style.FILL);
        int n = 26;
        float sec = t / 1000f;
        for (int i = 0; i < n; i++) {
            float sx = rnd(i, idx, 11);
            float sp = 0.35f + rnd(i, idx, 23) * 0.95f;
            float life = 2.6f + rnd(i, idx, 37) * 2.4f;
            float age = sec * sp / life + rnd(i, idx, 53);
            age = age - (float) Math.floor(age);
            float px = cx + (sx - 0.5f) * base * 7.4f * (0.55f + age * 0.55f);
            float py = cy + base * 1.55f - age * base * 3.2f;
            float a = (1f - age) * 0.6f * (0.3f + prog * 0.7f);
            float r = base * (0.02f + rnd(i, idx, 71) * 0.045f) * (0.6f + age);
            deco.setColor((accent & 0x00FFFFFF) | (((int) (clamp(a, 0f, 1f) * 255)) << 24));
            c.drawCircle(px, py, r, deco);
        }
    }

    /** 声纹：句子里 21 根细柱，中间高两边低，跟着唱到哪根就往上顶 */
    private void drawVoice(Canvas c, float cx, float y, float base, long t, float prog) {
        deco.setShader(null);
        deco.setStyle(Paint.Style.FILL);
        int n = 21;
        float mid = (n - 1) / 2f;
        float step = base * 0.30f;
        float bw = Math.max(1.6f, base * 0.072f);
        float env = 0.22f + 0.78f * (float) Math.sin(Math.PI * clamp(prog, 0f, 1f));
        for (int i = 0; i < n; i++) {
            float d = Math.abs(i - mid) / mid;
            float edge = 1f - d * 0.74f;
            float wob = 0.22f + 0.78f * Math.abs((float) Math.sin(t / 300.0 + i * 0.63f));
            float hh = base * 0.86f * wob * env * edge;
            float x = cx + (i - mid) * step;
            int a = (int) (165 * edge * env);
            deco.setColor((accent & 0x00FFFFFF) | (a << 24));
            c.drawRoundRect(x - bw / 2f, y - hh / 2f, x + bw / 2f, y + hh / 2f,
                    bw / 2f, bw / 2f, deco);
        }
    }

    private void drawAmbient(Canvas c, float cx, float cy, int w, float base) {
        int glow = (accent & 0x00FFFFFF) | 0x1E000000;
        deco.setShader(new RadialGradient(cx, cy - base * 0.1f, w * 0.78f,
                glow, 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy - base * 0.1f, w * 0.78f, deco);
        deco.setShader(null);

        // 字脚下的落影，让字真的浮在画面上
        deco.setShader(new RadialGradient(cx, cy + base * 1.55f, w * 0.62f,
                0x3A000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawOval(cx - w * 0.6f, cy + base * 0.95f, cx + w * 0.6f, cy + base * 2.15f, deco);
        deco.setShader(null);
    }

    /**
     * 远景行：越远越虚。
     * 原版的上下句是带景深的——上一句虚到只剩轮廓，下一句半清晰，
     * 所以这里按 alpha 反推模糊半径，而不是简单地改透明度。
     */
    private void drawNeighbor(Canvas c, String text, float cx, float y, float size, int alpha, float scale) {
        if (text == null || text.trim().isEmpty()) return;
        paint.setShader(null);
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setFakeBoldText(false);
        float s = size * Math.max(0.7f, scale);
        paint.setTextSize(s);
        float tw = paint.measureText(text);
        float maxW = getWidth() - Icons.dp(getContext(), 64);
        if (tw > maxW && tw > 0) {
            s *= maxW / tw;
            paint.setTextSize(s);
        }

        paint.setColor(0xFFFFFFFF);
        // 模糊跟着"远"走：alpha 越低越糊，最远约 2.6dp
        float blur = (1f - alpha / 255f) * Icons.dp(getContext(), 4.0f) + Icons.dp(getContext(), 0.6f);
        paint.setMaskFilter(new android.graphics.BlurMaskFilter(
                blur, android.graphics.BlurMaskFilter.Blur.NORMAL));
        paint.setAlpha(alpha);
        c.drawText(text, cx - paint.measureText(text) / 2f, y, paint);

        // 再补一遍不糊的芯，远处也还有点形
        paint.setMaskFilter(null);
        paint.setAlpha((int) (alpha * 0.45f));
        c.drawText(text, cx - paint.measureText(text) / 2f, y, paint);
        paint.setAlpha(255);
    }

    // ---------------- 单句 ----------------

    private void drawLine(Canvas c, Layout lay, long t, long start, long end, float base, boolean enter) {
        int n = lay.glyphs.size();
        long span = Math.max(600, end - start);
        long d = Math.max(84, Math.min(560, span / Math.max(1, n)));

        for (int row = 0; row < lay.rows.size(); row++) {
            Row r = lay.rows.get(row);
            // 整行极轻的摆动，像被气托着，不是机械平移
            float tilt = r.tilt * (float) Math.sin(t / 2900.0 + row * 1.7);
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
                long cs = start + (long) (d * g.index);
                long ce = cs + d;
                float f = clamp((t - cs) / (float) Math.max(1, ce - cs), 0f, 1f);

                // 入场：每字往后错 26ms，从下方 10dp 浮上来并淡入
                float in = 1f;
                if (enter) {
                    long delay = (long) (g.index * 26);
                    in = clamp((t - start - delay) / 380f, 0f, 1f);
                    if (in <= 0f) continue;
                }
                drawGlyph(c, g, f, in, t, base);
            }
            c.restoreToCount(save);
        }
    }

    /**
     * 单字绘制，对齐浮名的三层质感：
     *   1) 未唱层：压暗的白字，仍在呼吸
     *   2) 外发光层：模糊半径随唱到进度收窄，唱满后变锐
     *   3) 芯层：暖金实心 + 一线白芯，字才"亮得起来"而不是"糊一片"
     */
    private void drawGlyph(Canvas c, Glyph g, float f, float in, long t, float base) {
        float s = g.size;
        float x = g.x;
        float y = g.y;

        // 每个字有自己的呼吸相位，浮名之所以"浮"就是靠这个
        float phase = rnd(g.index, 3, 11) * 6.283f;
        float bob = (float) Math.sin(t / 1150.0 + phase) * s * (f > 0f ? 0.032f : 0.018f);
        // 唱到的那一下往上顶一点，再落回去
        float lift = f > 0f && f < 1f ? -s * 0.06f * (float) Math.sin(Math.PI * f) : 0f;
        y += bob + lift;

        float alphaIn = in;

        // --- 未唱层 ---
        paint.setShader(null);
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setTextSize(s);
        paint.setFakeBoldText(true);
        paint.setColor(0xFFFFFFFF);
        paint.setAlpha((int) (255 * 0.24f * alphaIn));
        c.drawText(g.text, x, y, paint);

        if (f <= 0f) return;

        float width = g.width;
        boolean live = f < 1f;

        // --- 外发光：先糊一片暖光，宽度跟着进度长 ---
        int save = c.save();
        c.clipRect(x - s * 0.35f, y - s * 1.4f, x + width * f + s * 0.25f, y + s * 0.8f);
        glowPaint.setShader(null);
        glowPaint.setTextSize(s);
        glowPaint.setFakeBoldText(true);
        glowPaint.setColor(live ? mix(accent, 0xFFFFFFFF, 0.10f) : accent);
        glowPaint.setAlpha((int) (255 * (0.55f + 0.45f * f) * alphaIn));
        float blur = s * (live ? 0.62f : 0.40f);
        glowPaint.setMaskFilter(new android.graphics.BlurMaskFilter(
                blur, android.graphics.BlurMaskFilter.Blur.NORMAL));
        c.drawText(g.text, x, y, glowPaint);
        glowPaint.setMaskFilter(null);

        // --- 实心暖金 ---
        glowPaint.setColor(live ? mix(accent, 0xFFFFFFFF, 0.18f) : accent);
        glowPaint.setAlpha((int) (255 * alphaIn));
        c.drawText(g.text, x, y, glowPaint);

        // --- 白芯：只占字的上半截，做出金属高光 ---
        int core = c.save();
        c.clipRect(x, y - s * 1.15f, x + width * f, y - s * 0.22f);
        glowPaint.setColor(0xFFFFFFFF);
        glowPaint.setAlpha((int) (255 * 0.42f * alphaIn));
        c.drawText(g.text, x, y, glowPaint);
        c.restoreToCount(core);

        c.restoreToCount(save);

        // 唱到那一瞬有一圈柔光扩散
        if (live && f < 0.55f) {
            float k = f / 0.55f;
            float gx = x + width / 2f;
            float gy = y - s * 0.32f;
            float rad = s * (1.05f + 0.55f * k);
            deco.setShader(new RadialGradient(gx, gy, rad,
                    (accent & 0x00FFFFFF) | (int) (0x52000000 * (1f - k)), 0x00000000,
                    Shader.TileMode.CLAMP));
            c.drawCircle(gx, gy, rad, deco);
            deco.setShader(null);
        }

        // 完全唱过：字下留一层很淡的余温
        if (!live) {
            float gx = x + width / 2f;
            float gy = y - s * 0.30f;
            deco.setShader(new RadialGradient(gx, gy, s * 1.6f,
                    (accent & 0x00FFFFFF) | 0x1C000000, 0x00000000, Shader.TileMode.CLAMP));
            c.drawCircle(gx, gy, s * 1.6f, deco);
            deco.setShader(null);
        }
    }

    private boolean hasLiveChar(long t, long start, long end) {
        if (cached == null) return false;
        int n = cached.glyphs.size();
        long span = Math.max(600, end - start);
        long d = Math.max(90, Math.min(620, span / Math.max(1, n)));
        return t >= start && t <= start + d * (n + 1);
    }

    // ---------------- 排版 ----------------

    private Layout layoutFor(int idx, float base, int w) {
        if (cached != null && cachedLine == idx && cachedWidth == w && Math.abs(cachedBase - base) < 0.5f) {
            return cached;
        }
        String text = lines.get(idx)[1].trim();
        if (text.isEmpty()) return null;

        int n = text.length();
        float[] size = new float[n];
        float[] width = new float[n];
        float gap = base * 0.048f;

        for (int i = 0; i < n; i++) {
            size[i] = base * (0.80f + 0.45f * rnd(idx, i, 1));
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
        float cx = w / 2f;
        float cy = getHeight() * 0.47f;

        if (split > 0) {
            lay.rows.add(buildRow(text, size, width, gap, fit, 0, split, cx, cy - base * 0.54f, idx, 0));
            lay.rows.add(buildRow(text, size, width, gap, fit, split, n, cx, cy + base * 0.66f, idx, 1));
        } else {
            lay.rows.add(buildRow(text, size, width, gap, fit, 0, n, cx, cy, idx, 0));
        }

        for (Row r : lay.rows) lay.glyphs.addAll(r.glyphs);

        cached = lay;
        cachedLine = idx;
        cachedWidth = w;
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

        // 行整体向右轻微漂移，跟着唱到哪走，不要死板居中
        row.y = baselineY;
        row.centerX = cx;
        row.tilt = (rnd(lineIdx, rowIdx, 7) - 0.5f) * 5.2f;

        for (int i = from; i < to; i++) {
            Glyph g = new Glyph();
            g.text = String.valueOf(text.charAt(i));
            g.index = i;
            g.size = size[i] * fit;
            g.width = width[i] * fit;
            g.x = x;
            g.y = baselineY + (rnd(lineIdx, i, 4) - 0.5f) * size[i] * fit * 0.42f;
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
        float cy = h / 2f;
        paint.setShader(null);
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Icons.dp(getContext(), 13));
        paint.setColor(0xFFFFE9DB);
        if (state == STATE_LOADING) {
            int dots = (int) ((SystemClock.uptimeMillis() / 400) % 4);
            StringBuilder sb = new StringBuilder("正在找歌词");
            for (int i = 0; i < dots; i++) sb.append("·");
            paint.setAlpha(150);
            c.drawText(sb.toString(), cx, cy, paint);
            postInvalidateOnAnimation();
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
    }

    private static class Row {
        final List<Glyph> glyphs = new ArrayList<>();
        float y;
        float centerX;
        float tilt;
    }

    private static class Layout {
        final List<Row> rows = new ArrayList<>();
        final List<Glyph> glyphs = new ArrayList<>();
    }

    // ---------------- 工具 ----------------

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** 稳定伪随机：同一句每帧长得一样，不会闪 */
    private static float rnd(int a, int b, int c) {
        int x = a * 374761393 + b * 668265263 + c * 1274126177;
        x = (x ^ (x >> 13)) * 1103515245;
        x = x ^ (x >> 16);
        return (x & 0x7FFFFFFF) / (float) 0x7FFFFFFF;
    }

    private static int mix(int a, int b, float t) {
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.rgb((int) (ar + (br - ar) * t), (int) (ag + (bg - ag) * t),
                (int) (ab + (bb - ab) * t));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            if (state == STATE_EMPTY) {
                if (onRetry != null) onRetry.run();
            } else if (onTap != null) {
                onTap.run();
            }
            performClick();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}