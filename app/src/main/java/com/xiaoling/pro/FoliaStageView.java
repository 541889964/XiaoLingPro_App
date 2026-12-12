package com.xiaoling.pro;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Folia 的歌词舞台。
 *
 * 真正的 Folia 不是“一句一行往下滚”，它的当前句是拆成一个个字悬在空间里的：
 * 每个字有自己的字号、上下偏移、倾角和景深，唱到哪个字哪个字亮起来，
 * 上一句和下一句缩小、虚化退到后面，整屏只有这一句是主角。
 */
public class FoliaStageView extends View {

    private final List<String[]> lines = new ArrayList<>();

    private long basePos = 0;
    private long baseAt = 0;
    private boolean playing = false;
    private int offsetMs = 0;
    private float scaleMul = 1f;
    private int accent = 0xFFFFC9A5;

    /** 0 = 正在取歌词，1 = 有歌词，2 = 取不到 */
    private int state = 0;
    private String source = "";

    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint deco = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Camera cam = new Camera();
    private final Matrix mat = new Matrix();

    private Runnable onRetry;
    private Runnable onTap;

    public FoliaStageView(Context c) {
        super(c);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
    }

    public void setOnRetryListener(Runnable r) {
        onRetry = r;
    }

    public void setOnTapListener(Runnable r) {
        onTap = r;
    }

    public void setAccent(int color) {
        this.accent = color;
        invalidate();
    }

    public void setScale(float s) {
        scaleMul = Math.max(0.7f, Math.min(1.6f, s));
        invalidate();
    }

    public void clear() {
        lines.clear();
        state = 0;
        invalidate();
    }

    public void setEmpty() {
        lines.clear();
        state = 2;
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
        state = lines.isEmpty() ? 2 : 1;
        invalidate();
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        invalidate();
    }

    public void setPosition(long ms, boolean isPlaying) {
        basePos = ms;
        baseAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        invalidate();
    }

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

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        if (state != 1) {
            drawHint(c, w, h);
            return;
        }

        long now = now();
        int idx = indexAt(now);
        if (idx < 0) idx = 0;

        float cx = w / 2f;
        float cy = h / 2f;
        float base = Math.min(w * 0.108f, h * 0.072f) * scaleMul;

        drawAmbient(c, cx, cy, w, base);

        if (idx > 0) drawPast(c, lines.get(idx - 1)[1], cx, cy - base * 2.45f, base * 0.30f, 62);
        if (idx + 1 < lines.size()) {
            drawPast(c, lines.get(idx + 1)[1], cx, cy + base * 2.40f, base * 0.32f, 88);
        }

        long start = time(idx);
        long end = idx + 1 < lines.size() ? time(idx + 1) : start + 4200;
        if (end <= start) end = start + 3200;
        float prog = Math.max(0f, Math.min(1f, (now - start) / (float) (end - start)));

        drawStage(c, lines.get(idx)[1], cx, cy, base, prog, idx);

        if (playing) postInvalidateOnAnimation();
    }

    /** 舞台底的氛围光：颜色跟着封面走，不是死黑 */
    private void drawAmbient(Canvas c, float cx, float cy, int w, float base) {
        int glow = (accent & 0x00FFFFFF) | 0x26000000;
        deco.setShader(new RadialGradient(cx, cy - base * 0.2f, w * 0.72f,
                glow, 0x00000000, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy - base * 0.2f, w * 0.72f, deco);
        deco.setShader(null);

        // 当前句脚下一小片阴影，让字真的“浮”起来
        deco.setShader(new RadialGradient(cx, cy + base * 0.95f, w * 0.55f,
                0x33000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawOval(cx - w * 0.55f, cy + base * 0.5f, cx + w * 0.55f, cy + base * 1.6f, deco);
        deco.setShader(null);
    }

    /** 已唱过 / 还没唱的句子：小、淡、虚化 */
    private void drawPast(Canvas c, String text, float cx, float y, float size, int alpha) {
        if (text == null) return;
        tp.setShadowLayer(0, 0, 0, 0);
        tp.setMaskFilter(null);
        tp.setTextSize(size);
        tp.setColor(0xFFFFFFFF);
        tp.setAlpha(alpha);
        float tw = tp.measureText(text);
        float maxW = getWidth() - Icons.dp(getContext(), 56);
        if (tw > maxW && tw > 0) tp.setTextSize(size * maxW / tw);
        c.drawText(text, cx, y, tp);
        tp.setMaskFilter(null);
    }

    private void drawStage(Canvas c, String text, float cx, float cy, float base,
                           float prog, int idx) {
        if (text == null) return;
        text = text.trim();
        if (text.isEmpty()) return;

        tp.setMaskFilter(null);
        int n = text.length();
        float[] size = new float[n];
        float[] rotX = new float[n];
        float[] rotY = new float[n];
        float[] dy = new float[n];
        float[] dz = new float[n];
        float gap = base * 0.05f;
        for (int i = 0; i < n; i++) {
            size[i] = base * (0.66f + 0.76f * rnd(idx, i, 1));
            rotX[i] = (rnd(idx, i, 2) - 0.5f) * 12f;
            rotY[i] = (rnd(idx, i, 3) - 0.5f) * 18f;
            dy[i] = (rnd(idx, i, 4) - 0.5f) * base * 0.86f;
            dz[i] = (rnd(idx, i, 5) - 0.5f) * 18f;
        }

        float maxW = getWidth() - Icons.dp(getContext(), 38);
        int split = -1;
        if (rowWidth(size, 0, n, gap) > maxW && n >= 4) {
            float best = Float.MAX_VALUE;
            for (int k = 2; k <= n - 2; k++) {
                float w = Math.max(rowWidth(size, 0, k, gap), rowWidth(size, k, n, gap));
                if (w < best) {
                    best = w;
                    split = k;
                }
            }
        }

        float fit;
        if (split > 0) {
            fit = Math.min(1f, maxW / Math.max(rowWidth(size, 0, split, gap),
                    rowWidth(size, split, n, gap)));
        } else {
            fit = Math.min(1f, maxW / rowWidth(size, 0, n, gap));
        }

        int singing = (int) Math.floor(prog * n);
        if (split > 0) {
            float shift = (rnd(idx, 0, 9) - 0.5f) * base * 0.22f;
            drawRow(c, text, size, rotX, rotY, dy, dz, gap, fit,
                    0, split, cx + shift * 0.5f, cy - base * 0.46f, singing);
            drawRow(c, text, size, rotX, rotY, dy, dz, gap, fit,
                    split, n, cx - shift, cy + base * 0.62f, singing);
        } else {
            drawRow(c, text, size, rotX, rotY, dy, dz, gap, fit,
                    0, n, cx, cy, singing);
        }
    }

    private float rowWidth(float[] size, int from, int to, float gap) {
        if (to <= from) return 0;
        float w = gap * (to - from - 1);
        for (int i = from; i < to; i++) w += size[i];
        return w;
    }

    private void drawRow(Canvas c, String text, float[] size, float[] rotX, float[] rotY,
                         float[] dy, float[] dz, float gap, float fit,
                         int from, int to, float cx, float baseY, int singing) {
        float total = rowWidth(size, from, to, gap) * fit;
        float x = cx - total / 2f;
        float density = getResources().getDisplayMetrics().density;
        cam.setLocation(0, 0, -6f * density);

        for (int i = from; i < to; i++) {
            String ch = String.valueOf(text.charAt(i));
            float s = size[i] * fit;
            tp.setTextSize(s);
            float cw = tp.measureText(ch);
            float px = x + cw / 2f;
            float py = baseY + dy[i] * fit;

            boolean done = i < singing;
            boolean active = i == singing;
            tp.setColor(active ? mix(accent, 0xFFFFFFFF, 0.18f) : 0xFFFFFFFF);
            tp.setAlpha(active ? 255 : (done ? 240 : 78));
            tp.setShadowLayer(s * (active ? 0.62f : 0.34f), 0, s * 0.05f,
                    (accent & 0x00FFFFFF) | ((active ? 0x92 : (done ? 0x38 : 0x10)) << 24));

            cam.save();
            cam.translate(0, 0, dz[i] * fit);
            cam.rotateX(rotX[i]);
            cam.rotateY(rotY[i]);
            cam.getMatrix(mat);
            cam.restore();
            mat.preTranslate(-px, -py);
            mat.postTranslate(px, py);

            if (active) {
                deco.setShader(new RadialGradient(px, py - s * 0.05f, s * 1.5f,
                        (accent & 0x00FFFFFF) | 0x66000000, 0x00000000, Shader.TileMode.CLAMP));
                c.drawCircle(px, py - s * 0.05f, s * 1.5f, deco);
                deco.setShader(null);
            }

            float bump = active ? 1.18f : 1f;
            int save = c.save();
            c.concat(mat);
            if (bump != 1f) c.scale(bump, bump, px, py);
            c.drawText(ch, px, py + s * 0.33f, tp);
            c.restoreToCount(save);

            x += cw + gap * fit;
        }
    }

    private void drawHint(Canvas c, int w, int h) {
        float cx = w / 2f;
        float cy = h / 2f;
        tp.setMaskFilter(null);
        tp.setShadowLayer(0, 0, 0, 0);
        tp.setTextSize(Icons.dp(getContext(), 13));
        tp.setColor(0xFFFFE9DB);
        if (state == 0) {
            int dots = (int) ((SystemClock.uptimeMillis() / 400) % 4);
            StringBuilder sb = new StringBuilder("正在找歌词");
            for (int i = 0; i < dots; i++) sb.append("·");
            tp.setAlpha(150);
            c.drawText(sb.toString(), cx, cy, tp);
            postInvalidateOnAnimation();
        } else {
            tp.setAlpha(170);
            c.drawText("这首歌还没有歌词 · 点一下重试", cx, cy, tp);
        }
    }

    /** 稳定的伪随机：同一句每次都长一个样，不会闪 */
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
            if (state == 2) {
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