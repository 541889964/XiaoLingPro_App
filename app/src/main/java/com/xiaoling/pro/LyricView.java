package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 滚动歌词（重写版）。
 *
 * 拖动这一块以前是错的：每一帧拿“当前滚动位置”再叠手指位移，越拖越偏，
 * 松手又被广播拉回原处，看起来就是“拖不动 / 过几秒跳回去”。
 * 现在按下时记住起点，位移只相对起点算一次；松手后保持停在你选的那一行，
 * 直到播放进度真的走到那儿才交还给自动滚动。
 */
public class LyricView extends View {

    public interface OnSeek {
        void onSeek(long ms);
    }

    public interface OnOffsetChange {
        void onOffsetChange(int totalOffsetMs);
    }

    public interface OnRetry {
        void onRetry();
    }

    private final List<String[]> lines = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boldPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF accentRect = new RectF();

    private int current = -1;
    private float scroll = 0f;
    private float lineHeight = 1f;
    private float textBase = 15f;
    private float scale = 1f;

    /** Folia 3D 歌词舞台：每句按离屏幕中心的距离做 rotateX 透视，前后错落浮起来 */
    private boolean stage3d = false;
    private android.graphics.Camera cam;
    private final android.graphics.Matrix m3 = new android.graphics.Matrix();
    private final Paint fadePaint = new Paint();
    private android.graphics.LinearGradient fadeTop;
    private android.graphics.LinearGradient fadeBottom;

    /** 预测钟（带采样时刻 + 倍速），和 Folia 舞台共用同一套时间算法 */
    private final LyricClock clock = new LyricClock();
    private boolean playing = false;
    private int offsetMs = 0;
    private float pace = LyricTiming.DEFAULT_PACE;
    private int endCacheIdx = -1;
    private long endCacheAt = 0L;
    private long endCacheVal = 0L;

    /** 0 = 加载中，1 = 有歌词，2 = 取不到 */
    private int state = 0;
    private String source = "";

    private OnSeek onSeek;
    private OnOffsetChange onOffsetChange;
    private OnRetry onRetry;

    private float downY = 0;
    private float startScroll = 0;
    private boolean dragging = false;
    private boolean moved = false;
    private int holdIndex = -1;
    private long holdUntil = 0;
    private boolean longFired = false;
    private long lastTouchAt = 0;

    private final Runnable longPress = new Runnable() {
        @Override
        public void run() {
            longFired = true;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            if (onOffsetChange != null) onOffsetChange.onOffsetChange(offsetMs);
            invalidate();
        }
    };

    public LyricView(Context c) {
        this(c, null);
    }

    public LyricView(Context c, AttributeSet a) {
        super(c, a);
        paint.setTextAlign(Paint.Align.CENTER);
        boldPaint.setTextAlign(Paint.Align.CENTER);
        boldPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tagPaint.setTextAlign(Paint.Align.RIGHT);
        tagPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        accentPaint.setColor(0xFFFFB387);
        cam = new android.graphics.Camera();
        cam.setLocation(0, 0, -8f * getResources().getDisplayMetrics().density);
        fadePaint.setAntiAlias(true);
        textBase = 15f * getResources().getDisplayMetrics().scaledDensity;
        try {
            SharedPreferences sp = c.getSharedPreferences("lyric_ui", Context.MODE_PRIVATE);
            scale = sp.getFloat("scale", 1f);
        } catch (Exception ignored) {
        }
    }

    public void setOnSeekListener(OnSeek l) {
        this.onSeek = l;
    }

    public void setOnOffsetListener(OnOffsetChange l) {
        this.onOffsetChange = l;
    }

    public void setOnRetryListener(OnRetry l) {
        this.onRetry = l;
    }

    /** 切歌时先清空，再进加载态，避免残留上一首的歌词 */
    public void clear() {
        lines.clear();
        current = -1;
        scroll = 0f;
        holdIndex = -1;
        holdUntil = 0;
        dragging = false;
        source = "";
        state = 0;
        invalidate();
    }

    public void setLyric(List<String[]> data, String from) {
        lines.clear();
        if (data != null) lines.addAll(data);
        pace = LyricTiming.paceOf(lines);
        endCacheIdx = -1;
        endCacheVal = 0L;
        source = from == null ? "" : from;
        state = lines.isEmpty() ? 2 : 1;
        int idx = indexAt(pos());
        current = idx;
        scroll = Math.max(0, idx);
        holdIndex = -1;
        holdUntil = 0;
        dragging = false;
        lastTouchAt = 0;
        invalidate();
    }

    public void setLyric(List<String[]> data) {
        setLyric(data, "");
    }

    public void setEmpty() {
        lines.clear();
        state = 2;
        invalidate();
    }

    public String currentText() {
        if (lines.isEmpty()) return "";
        if (holdIndex >= 0 && holdIndex < lines.size()) return lines.get(holdIndex)[1];
        int i = current < 0 ? 0 : Math.min(current, lines.size() - 1);
        return lines.get(i)[1];
    }

    public void setOffset(int ms) {
        offsetMs = ms;
        invalidate();
    }

    public int getOffset() {
        return offsetMs;
    }

    public void setScale(float s) {
        scale = Math.max(0.75f, Math.min(2.2f, s));
        try {
            getContext().getSharedPreferences("lyric_ui", Context.MODE_PRIVATE)
                    .edit().putFloat("scale", scale).apply();
        } catch (Exception ignored) {
        }
        invalidate();
    }

    public float getScale() {
        return scale;
    }

    /** 只改当前这个控件的显示字号，不写进设置（Folia 舞台专用） */
    public void setDisplayScale(float s) {
        scale = Math.max(0.75f, Math.min(2.2f, s));
        invalidate();
    }

    /** 打开 Folia 3D 舞台渲染 */
    public void setStage3d(boolean on) {
        stage3d = on;
        invalidate();
    }

    public boolean isStage3d() {
        return stage3d;
    }

    public void setPosition(long ms, boolean isPlaying) {
        setPosition(ms, isPlaying, SystemClock.uptimeMillis());
    }

    /** 带采样时刻的上报同步：服务端在 atUptime 采到的位置是 ms */
    public void setPosition(long ms, boolean isPlaying, long atUptime) {
        long nowAt = SystemClock.uptimeMillis();
        if (atUptime <= 0 || atUptime > nowAt) atUptime = nowAt;
        clock.report(ms, isPlaying, atUptime, nowAt);
        playing = isPlaying;
        // 播放进度已经走到你手动停的那一行附近，就把控制权还给自动滚动
        if (holdIndex >= 0 && holdUntil > 0) {
            int at = indexAt(ms + offsetMs);
            if (at >= holdIndex - 1) {
                holdIndex = -1;
                holdUntil = 0;
            }
        }
        invalidate();
    }

    public void setPosition(long ms) {
        setPosition(ms, playing);
    }

    public void setSpeed(float s) {
        clock.setSpeed(s);
    }

    /** 拖动/点歌词跳转：直接把钟钉到目标位置，不等下一帧广播 */
    public void jumpTo(long ms, boolean isPlaying) {
        clock.hard(ms, isPlaying, SystemClock.uptimeMillis());
        playing = isPlaying;
        invalidate();
    }

    /** 直接定位到某句，不做从第一行滚动追上去的动画（重进页面/切歌时用） */
    public void snapTo(long ms, boolean isPlaying) {
        clock.hard(ms, isPlaying, SystemClock.uptimeMillis());
        playing = isPlaying;
        int idx = indexAt(ms + offsetMs);
        current = idx;
        scroll = Math.max(0, idx);
        invalidate();
    }

    private long pos() {
        return clock.now(SystemClock.uptimeMillis()) + offsetMs;
    }

    /** 当前预测到的播放位置（ms，不含歌词偏移；snapTo / 校时都用原始播放位置） */
    public long positionNow() {
        return clock.now(SystemClock.uptimeMillis());
    }

    private int indexAt(long ms) {
        if (lines.isEmpty()) return -1;
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (time(i) <= ms) idx = i;
            else break;
        }
        return idx;
    }

    private void lockParent(boolean lock) {
        android.view.ViewParent p = getParent();
        int guard = 0;
        while (p != null && guard++ < 8) {
            p.requestDisallowInterceptTouchEvent(lock);
            p = p.getParent();
        }
    }

    private long time(int i) {
        try {
            return Long.parseLong(lines.get(i)[0]);
        } catch (Exception e) {
            return 0;
        }
    }

    private int clampIndex(int i) {
        if (lines.isEmpty()) return 0;
        return Math.max(0, Math.min(lines.size() - 1, i));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (h > 0) {
            fadeTop = new android.graphics.LinearGradient(0, 0, 0, h * 0.20f,
                    0xB3050404, 0x00050404, android.graphics.Shader.TileMode.CLAMP);
            fadeBottom = new android.graphics.LinearGradient(0, h * 0.80f, 0, h,
                    0x00050404, 0xB3050404, android.graphics.Shader.TileMode.CLAMP);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        lineHeight = h / (stage3d ? 4.2f : 5f);
        float cx = w / 2f;
        float cy = h / 2f;

        if (state != 1) {
            drawHint(canvas, cx, cy);
            return;
        }

        long now = pos();
        int idx = indexAt(now);
        boolean browsing = dragging || SystemClock.uptimeMillis() < holdUntil;
        // 之前手指一按就把 current 冻住，歌词会整段停在原地不动，现在只在浏览时才停
        float target = Math.max(0, browsing ? (holdIndex < 0 ? idx : holdIndex) : idx);
        if (!browsing) current = idx;

        float delta = target - scroll;
        float k = stage3d ? 0.30f : 0.34f;
        if (Math.abs(delta) > 0.004f) scroll += delta * k;
        else scroll = target;

        if (stage3d) drawStage3d(canvas, w, h, now, browsing);
        else drawFlat(canvas, w, h, now, browsing);

        drawSourceTag(canvas, w, browsing ? "松手跳到这一行" : source);

        if (playing || Math.abs(target - scroll) > 0.004f) postInvalidateOnAnimation();
    }

    /** 普通滚动歌词 */
    /** 这一句真唱到什么时候：有逐字时间用最后一字结束时间，没有就按语速估 */
    private long lineEnd(int i, long start, long nextT) {
        if (i == endCacheIdx && endCacheVal > start) return endCacheVal;
        long out = 0L;
        try {
            String[] l = lines.get(i);
            if (l.length > 2 && l[2] != null && !l[2].isEmpty()) {
                long[][] w = LyricTiming.decodeWords(l[2], l[1].trim().length());
                if (w != null && w[1].length > 0) {
                    long mx = 0;
                    for (long e : w[1]) if (e > mx) mx = e;
                    if (mx > 0) out = start + mx;
                }
            }
            if (out <= start) {
                out = LyricTiming.vocalEnd(start, nextT, l[1], pace);
            }
        } catch (Exception ignored) {
        }
        if (out <= start) out = start + 1500;
        endCacheIdx = i;
        endCacheVal = out;
        return out;
    }

    private void drawFlat(Canvas canvas, int w, int h, long now, boolean browsing) {
        float cx = w / 2f;
        float cy = h / 2f;
        for (int i = 0; i < lines.size(); i++) {
            float d = i - scroll;
            if (Math.abs(d) > 2.7f) continue;
            float y = cy + d * lineHeight;
            float t = Math.max(0f, 1f - Math.abs(d) / 2.3f);
            boolean isCurrent = Math.abs(d) < 0.5f;

            Paint p = isCurrent ? boldPaint : paint;
            p.setTextSize(textBase * scale * (isCurrent ? 1.1f : (0.78f + 0.24f * t)));
            if (isCurrent) {
                p.setColor(0xFFFFB387);
                p.setAlpha(255);
                p.setShadowLayer(textBase * 0.7f, 0, 0, 0x55FFB387);
            } else {
                p.clearShadowLayer();
                if (browsing) {
                    p.setColor(0xFFFFE7D8);
                    p.setAlpha((int) (90 + 165 * t));
                } else {
                    p.setColor(0xFFF7F0EB);
                    p.setAlpha((int) (50 + 170 * t));
                }
            }
            float baseY = y + p.getTextSize() * 0.34f;
            drawWrapped(canvas, p, lines.get(i)[1], cx, y, w - 30);

            // 当前句下面一条细进度线，一句话唱到哪儿一眼看得出来
            if (isCurrent) {
                long start = time(i);
                long nextT = i + 1 < lines.size() ? time(i + 1) : start + 4000;
                // 按真唱时长走：有逐字时间就精确到最后一个字，没有就按语速估
                long end = lineEnd(i, start, nextT);
                float prog = end > start ? (now - start) / (float) (end - start) : 1f;
                prog = Math.max(0f, Math.min(1f, prog));
                float barW = Math.min(w * 0.42f, p.measureText(lines.get(i)[1]));
                float left = cx - barW / 2f;
                float barY = baseY + textBase * 0.62f;
                accentRect.set(left, barY, left + barW, barY + Icons.dp(getContext(), 2));
                accentPaint.setAlpha(38);
                canvas.drawRoundRect(accentRect, 2, 2, accentPaint);
                accentRect.set(left, barY, left + barW * prog, barY + Icons.dp(getContext(), 2));
                accentPaint.setAlpha(200);
                canvas.drawRoundRect(accentRect, 2, 2, accentPaint);
            }
        }
    }

    /**
     * Folia 3D 舞台：当前句贴在镜头前，上下相邻句绕着自身那一行做 rotateX，
     * 越远倾角越大、字号越小、越淡，整列歌词像悬在空间里。
     */
    private void drawStage3d(Canvas canvas, int w, int h, long now, boolean browsing) {
        float cx = w / 2f;
        float cy = h / 2f;
        float density = getResources().getDisplayMetrics().density;
        float maxW = w - Icons.dp(getContext(), 54);
        float base = textBase * scale;

        for (int i = 0; i < lines.size(); i++) {
            float d = i - scroll;
            float ad = Math.abs(d);
            if (ad > 3.1f) continue;
            String text = lines.get(i)[1];
            if (text == null || text.trim().isEmpty()) continue;

            boolean isCur = ad < 0.5f;
            float depth = Math.min(1f, ad / 3f);
            float size = base * (isCur ? 1f : (0.90f - 0.13f * depth));
            if (isCur) size *= 1f + 0.012f * (float) Math.sin(now / 900.0);

            Paint p = isCur ? boldPaint : paint;
            p.setTextSize(size);
            if (isCur) {
                p.setColor(0xFFFFC9A5);
                p.setAlpha(255);
                p.setShadowLayer(size * 0.52f, 0, size * 0.05f, 0x88FF8B4D);
            } else {
                p.clearShadowLayer();
                p.setColor(browsing ? 0xFFFFE9DB : 0xFFF7F0EB);
                p.setAlpha((int) (browsing ? (170 - 90 * depth) : (132 - 84 * depth)));
            }
            // 太长就缩到一行放得下，3D 里换行会把相邻两句挤在一起
            float tw = p.measureText(text);
            if (tw > maxW && tw > 0) {
                p.setTextSize(size * maxW / tw);
            }

            float y = cy + d * lineHeight;
            float angle = Math.max(-64f, Math.min(64f, -d * 21f));

            m3.reset();
            cam.save();
            cam.rotateX(angle);
            cam.getMatrix(m3);
            cam.restore();
            m3.preTranslate(-cx, -y);
            m3.postTranslate(cx, y);

            int save = canvas.save();
            canvas.concat(m3);
            canvas.drawText(text, cx, y + p.getTextSize() * 0.34f, p);
            canvas.restoreToCount(save);

            if (isCur) {
                long start = time(i);
                long nextT = i + 1 < lines.size() ? time(i + 1) : start + 4000;
                long end = lineEnd(i, start, nextT);
                float prog = end > start ? (now - start) / (float) (end - start) : 1f;
                prog = Math.max(0f, Math.min(1f, prog));
                float barW = Math.min(w * 0.34f, p.getTextSize() * 7.2f);
                float left = cx - barW / 2f;
                float barY = y + p.getTextSize() * 0.34f + p.getTextSize() * 0.52f;
                accentRect.set(left, barY, left + barW, barY + density * 2f);
                accentPaint.setAlpha(34);
                canvas.drawRoundRect(accentRect, density, density, accentPaint);
                accentRect.set(left, barY, left + barW * prog, barY + density * 2f);
                accentPaint.setAlpha(210);
                canvas.drawRoundRect(accentRect, density, density, accentPaint);
            }
        }

        // 上下渐隐，让歌词像从暗处浮上来，不会有硬边
        if (fadeTop != null) {
            fadePaint.setShader(fadeTop);
            canvas.drawRect(0, 0, w, h * 0.20f, fadePaint);
            fadePaint.setShader(fadeBottom);
            canvas.drawRect(0, h * 0.80f, w, h, fadePaint);
            fadePaint.setShader(null);
        }
    }

    private void drawHint(Canvas c, float cx, float cy) {
        if (state == 0) {
            paint.clearShadowLayer();
            paint.setColor(0x88F0D6C6);
            paint.setTextSize(textBase * 0.82f);
            int dots = (int) ((SystemClock.uptimeMillis() / 420) % 4);
            StringBuilder sb = new StringBuilder("歌词加载中");
            for (int i = 0; i < dots; i++) sb.append("·");
            c.drawText(sb.toString(), cx, cy + textBase * 0.3f, paint);
            postInvalidateOnAnimation();
        } else {
            paint.clearShadowLayer();
            paint.setColor(0x99F0D6C6);
            paint.setTextSize(textBase * 0.8f);
            c.drawText("没取到歌词 · 点这里重试", cx, cy + textBase * 0.3f, paint);
            dotPaint.setColor(0x33FFB387);
            c.drawCircle(cx, cy - textBase * 1.5f, textBase * 0.22f, dotPaint);
        }
    }

    private void drawSourceTag(Canvas c, int w, String text) {
        if (text == null || text.isEmpty()) return;
        tagPaint.setTextSize(textBase * 0.56f);
        tagPaint.setColor(0x55F0D6C6);
        c.drawText(text, w - 12, textBase * 0.75f, tagPaint);
    }

    private void drawWrapped(Canvas c, Paint p, String text, float cx, float y, float maxW) {
        if (text == null) return;
        if (p.measureText(text) <= maxW) {
            c.drawText(text, cx, y + p.getTextSize() * 0.34f, p);
            return;
        }
        int cut = text.length() / 2;
        for (int i = 1; i < text.length(); i++) {
            if (p.measureText(text.substring(0, i)) > maxW) {
                cut = Math.max(1, i - 1);
                break;
            }
        }
        String a = text.substring(0, cut);
        String b = text.substring(cut);
        if (p.measureText(b) > maxW) b = ellipsize(p, b, maxW);
        float gap = p.getTextSize() * 0.62f;
        c.drawText(a, cx, y + p.getTextSize() * 0.34f - gap, p);
        c.drawText(b, cx, y + p.getTextSize() * 0.34f + gap, p);
    }

    private String ellipsize(Paint p, String text, float maxWidth) {
        String cut = text;
        while (cut.length() > 2 && p.measureText(cut + "…") > maxWidth) {
            cut = cut.substring(0, cut.length() - 2);
        }
        return cut + "…";
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (state != 1) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP && state == 2 && onRetry != null) {
                onRetry.onRetry();
            }
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lockParent(true);
                downY = e.getY();
                startScroll = scroll;
                moved = false;
                dragging = false;
                longFired = false;
                holdUntil = 0;
                holdIndex = current < 0 ? 0 : current;
                postDelayed(longPress, 480);
                return true;
            case MotionEvent.ACTION_MOVE: {
                lockParent(true);
                float dy = e.getY() - downY;
                if (!moved && Math.abs(dy) > 12) {
                    moved = true;
                    dragging = true;
                    removeCallbacks(longPress);
                }
                if (dragging) {
                    holdIndex = clampIndex(Math.round(startScroll - dy / Math.max(1f, lineHeight)));
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                lockParent(false);
                lastTouchAt = SystemClock.uptimeMillis();
                if (dragging) {
                    dragging = false;
                    // 停在你选的那一行，别马上弹回去
                    holdUntil = lastTouchAt + 3000;
                    if (holdIndex >= 0 && holdIndex < lines.size() && onSeek != null) {
                        onSeek.onSeek(time(holdIndex));
                        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                    invalidate();
                    return true;
                }
                if (!longFired) {
                    int idx = clampIndex(Math.round(scroll + (e.getY() - getHeight() / 2f) / lineHeight));
                    if (idx >= 0 && idx < lines.size() && onSeek != null) {
                        onSeek.onSeek(time(idx));
                        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                }
                holdIndex = -1;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                lockParent(false);
                dragging = false;
                holdIndex = -1;
                holdUntil = 0;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}