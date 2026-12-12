package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 滚动歌词。这一版是重写的：
 * 1) 自己按系统时钟推算播放位置（每帧插值），不再靠 500ms 一条广播，高亮不会一顿一顿；
 * 2) 上下拖动可以浏览歌词，松手直接跳播；点某行跳到该行；
 * 3) 长按弹出歌词校时（-1s ~ +1s），按歌曲记忆；
 * 4) 加载中 / 失败可直接点重试，不再骗人说“暂无歌词”；
 * 5) 右上角小字显示歌词来源（酷我/酷狗/网易云/lrclib），一眼知道从哪来的。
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

    private int current = -1;
    private float scroll = 0f;
    private float lineHeight = 1f;
    private float textBase = 15f;
    private float scale = 1f;

    private long basePos = 0;
    private long baseAt = 0;
    private boolean playing = false;
    private int offsetMs = 0;

    /** 0 = 加载中，1 = 有歌词，2 = 取不到 */
    private int state = 0;
    private String source = "";

    private OnSeek onSeek;
    private OnOffsetChange onOffsetChange;
    private OnRetry onRetry;

    private float downY = 0;
    private float acc = 0;
    private boolean dragging = false;
    private int dragIndex = -1;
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
        dragIndex = -1;
        dragging = false;
        source = "";
        state = 0;
        invalidate();
    }

    public void setLyric(List<String[]> data, String from) {
        lines.clear();
        if (data != null) lines.addAll(data);
        source = from == null ? "" : from;
        state = lines.isEmpty() ? 2 : 1;
        // 立刻对齐到当前位置，进页面不会从第一行慢慢滚上去
        int idx = indexAt(pos());
        current = idx;
        scroll = Math.max(0, idx);
        dragIndex = -1;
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

    /** 当前高亮那句歌词，长按菜单里用来复制/分享 */
    public String currentText() {
        if (lines.isEmpty()) return "";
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
        scale = Math.max(0.8f, Math.min(1.4f, s));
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

    /** 每 500ms 收到的播放位置；播放中由本控件自己插值，看起来是连续滚动的 */
    public void setPosition(long ms, boolean isPlaying) {
        basePos = ms;
        baseAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        invalidate();
    }

    public void setPosition(long ms) {
        setPosition(ms, playing);
    }

    private long pos() {
        long p = basePos;
        if (playing) p += SystemClock.uptimeMillis() - baseAt;
        return p + offsetMs;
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

    /** 让外层的 ScrollView 别抢走竖直方向的手势，否则拖不动歌词 */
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

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        lineHeight = h / 5f;
        float cx = w / 2f;
        float cy = h / 2f;

        if (state != 1) {
            drawHint(canvas, cx, cy);
            return;
        }

        long now = pos();
        int idx = indexAt(now);
        if (idx != current) current = idx;

        // 拖动浏览时，画面跟着手指走；松手 2.2s 后才回到实时位置
        boolean browsing = dragging || (SystemClock.uptimeMillis() - lastTouchAt < 4200 && dragIndex >= 0);
        float target = browsing ? Math.max(0, dragIndex) : Math.max(0, current);

        float delta = target - scroll;
        if (Math.abs(delta) > 6f) {
            scroll = target;
        } else if (Math.abs(delta) > 0.01f) {
            scroll += delta * 0.3f;
        }
        if (Math.abs(target - scroll) < 0.01f) scroll = target;

        drawSourceTag(canvas, w, browsing ? "浏览 · 松手跳转" : source);

        for (int i = 0; i < lines.size(); i++) {
            float d = i - scroll;
            if (Math.abs(d) > 2.7f) continue;
            float y = cy + d * lineHeight;
            float t = Math.max(0f, 1f - Math.abs(d) / 2.3f);
            boolean isCurrent = Math.abs(d) < 0.5f && !browsing;

            Paint p = isCurrent ? boldPaint : paint;
            p.setTextSize(textBase * scale * (isCurrent ? 1.08f : (0.78f + 0.24f * t)));
            if (isCurrent) {
                p.setColor(0xFFFFB387);
                p.setAlpha(255);
            } else if (browsing) {
                p.setColor(0xFFFFE7D8);
                p.setAlpha((int) (90 + 165 * t));
            } else {
                p.setColor(0xFFF7F0EB);
                p.setAlpha((int) (55 + 165 * t));
            }
            drawWrapped(canvas, p, lines.get(i)[1], cx, y, w - 28);
        }

        // 播放中每帧刷新，歌词才跟得上（只靠 500ms 广播会明显跳）
        if (playing || Math.abs(target - scroll) > 0.01f) {
            postInvalidateOnAnimation();
        }
    }

    private void drawHint(Canvas c, float cx, float cy) {
        if (state == 0) {
            paint.setColor(0x88F0D6C6);
            paint.setTextSize(textBase * 0.82f);
            int dots = (int) ((SystemClock.uptimeMillis() / 420) % 4);
            StringBuilder sb = new StringBuilder("歌词加载中");
            for (int i = 0; i < dots; i++) sb.append("·");
            c.drawText(sb.toString(), cx, cy + textBase * 0.3f, paint);
            postInvalidateOnAnimation();
        } else {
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

    /** 太长就折成两行，比直接砍掉半句强 */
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
                acc = 0;
                dragging = false;
                longFired = false;
                dragIndex = current < 0 ? 0 : current;
                postDelayed(longPress, 480);
                return true;
            case MotionEvent.ACTION_MOVE:
                lockParent(true);
                acc += e.getY() - downY;
                downY = e.getY();
                if (Math.abs(acc) > 16) {
                    dragging = true;
                    removeCallbacks(longPress);
                    int idx = Math.round(scroll + (e.getY() - getHeight() / 2f) / lineHeight);
                    dragIndex = Math.max(0, Math.min(lines.size() - 1, idx));
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                lockParent(false);
                lastTouchAt = SystemClock.uptimeMillis();
                if (dragging) {
                    dragging = false;
                    if (dragIndex >= 0 && dragIndex < lines.size() && onSeek != null) {
                        onSeek.onSeek(time(dragIndex));
                        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                    dragIndex = -1;
                    postInvalidateOnAnimation();
                    return true;
                }
                if (!longFired) {
                    int idx = Math.round(scroll + (e.getY() - getHeight() / 2f) / lineHeight);
                    if (idx >= 0 && idx < lines.size() && onSeek != null) {
                        onSeek.onSeek(time(idx));
                        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                lockParent(false);
                dragging = false;
                dragIndex = -1;
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}