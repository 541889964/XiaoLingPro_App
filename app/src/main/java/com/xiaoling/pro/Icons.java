package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

/** 图标 / 触感 / 动画的小工具集合。 */
public final class Icons {

    public static final int CYAN = 0xFFFFB387;
    public static final int TEXT = 0xFFF7F0EB;
    public static final int DIM = 0x8CF7F0EB;
    public static final int VIOLET = 0xFF8A6BFF;

    private Icons() {
    }

    /** 两色线性混合，t=0 取 a，t=1 取 b */
    public static int mix(int a, int b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000
                | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8)
                | Math.round(ab + (bb - ab) * t);
    }

    public static void set(ImageView v, String name, int color) {
        if (v == null) return;
        v.setImageDrawable(new IconDrawable(name, color));
    }

    public static void set(ImageView v, String name, int color, float stroke) {
        if (v == null) return;
        v.setImageDrawable(new IconDrawable(name, color).stroke(stroke));
    }

    /**
     * 统一按压反馈：按下缩到 0.945 并给一次脆触感，抬起用带过冲的弹簧回位。
     * 手指滑出控件范围就松开回弹，避免"按着不放拖出去"还保持按下态。
     */
    public static void press(final View v) {
        if (v == null) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            private boolean down = false;
            private float downX, downY;

            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        down = true;
                        downX = e.getX();
                        downY = e.getY();
                        Haptics.tap(view.getContext());
                        view.animate().cancel();
                        view.animate().scaleX(0.945f).scaleY(0.945f)
                                .setDuration(80)
                                .setInterpolator(new DecelerateInterpolator(2f))
                                .start();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (down) {
                            // 手指移出边界 12dp 就当作松手，回弹但不算点击
                            float slop = dp(view.getContext(), 12);
                            boolean out = e.getX() < -slop || e.getY() < -slop
                                    || e.getX() > view.getWidth() + slop
                                    || e.getY() > view.getHeight() + slop;
                            if (out) {
                                down = false;
                                spring(view);
                            }
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (down) down = false;
                        spring(view);
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
        v.setOnLongClickListener(vv -> {
            Haptics.hold(vv.getContext());
            return false;
        });
    }

    /** 回弹：1.02 过一点再落回 1，玻璃才有弹性 */
    private static void spring(final View view) {
        view.animate().cancel();
        view.animate().scaleX(1.015f).scaleY(1.015f)
                .setDuration(90)
                .setInterpolator(new DecelerateInterpolator(1.4f))
                .withEndAction(() -> view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(120)
                        .setInterpolator(new DecelerateInterpolator())
                        .start())
                .start();
    }

    public static void tap(View v) {
        if (v == null) return;
        v.setOnClickListener(view -> view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP));
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static TextView label(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static void bold(TextView t) {
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    public static void space(TextView t, float v) {
        t.setLetterSpacing(v);
    }

    public static void margins(View v, int l, int t, int r, int b) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
        if (lp == null) return;
        lp.setMargins(l, t, r, b);
        v.setLayoutParams(lp);
    }
}