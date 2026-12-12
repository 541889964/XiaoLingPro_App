package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 滚动歌词：当前行高亮，上下行渐隐，点击某行可跳转播放位置。
 */
public class LyricView extends View {

    public interface OnSeek {
        void onSeek(long ms);
    }

    private final List<String[]> lines = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boldPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int current = -1;
    private float scroll = 0f;
    private float lineHeight = 1f;
    private float textBase = 15f;
    private OnSeek onSeek;
    private boolean emptyHint = true;

    public LyricView(Context c) {
        this(c, null);
    }

    public LyricView(Context c, AttributeSet a) {
        super(c, a);
        paint.setTextAlign(Paint.Align.CENTER);
        boldPaint.setTextAlign(Paint.Align.CENTER);
        boldPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textBase = 15f * getResources().getDisplayMetrics().scaledDensity;
    }

    public void setOnSeekListener(OnSeek l) {
        this.onSeek = l;
    }

    public void setLyric(List<String[]> data) {
        lines.clear();
        if (data != null) lines.addAll(data);
        emptyHint = lines.isEmpty();
        current = -1;
        scroll = 0f;
        invalidate();
    }

    public void setPosition(long ms) {
        if (lines.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            long t = parse(lines.get(i)[0]);
            if (t <= ms) idx = i;
            else break;
        }
        if (idx != current) {
            current = idx;
            invalidate();
        }
    }

    private long parse(String s) {
        try {
            return Long.parseLong(s);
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

        if (emptyHint) {
            paint.setColor(0x66CFE3F2);
            paint.setTextSize(textBase * 0.85f);
            canvas.drawText("暂无歌词", cx, cy + textBase * 0.3f, paint);
            return;
        }

        float target = Math.max(0, current);
        if (Math.abs(scroll - target) > 0.01f) {
            scroll += (target - scroll) * 0.22f;
            if (Math.abs(scroll - target) < 0.01f) scroll = target;
            postInvalidateOnAnimation();
        }

        for (int i = 0; i < lines.size(); i++) {
            float d = i - scroll;
            if (Math.abs(d) > 2.6f) continue;
            float y = cy + d * lineHeight;
            float t = Math.max(0f, 1f - Math.abs(d) / 2.2f);

            boolean isCurrent = Math.abs(d) < 0.5f;
            Paint p = isCurrent ? boldPaint : paint;
            p.setTextSize(textBase * (0.74f + 0.34f * t));
            p.setColor(isCurrent ? 0xFF3FE3F2 : 0xFFEAF2FA);
            p.setAlpha(isCurrent ? 255 : (int) (60 + 170 * t));

            String text = lines.get(i)[1];
            if (p.measureText(text) > w - 24) {
                text = ellipsize(p, text, w - 24);
            }
            canvas.drawText(text, cx, y + p.getTextSize() * 0.34f, p);
        }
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
        if (e.getActionMasked() == MotionEvent.ACTION_UP && !lines.isEmpty() && onSeek != null) {
            int idx = Math.round(scroll + (e.getY() - getHeight() / 2f) / lineHeight);
            if (idx >= 0 && idx < lines.size()) {
                onSeek.onSeek(parse(lines.get(idx)[0]));
                performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            }
        }
        return true;
    }
}