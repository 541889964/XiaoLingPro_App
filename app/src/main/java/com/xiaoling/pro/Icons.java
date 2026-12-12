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

    public static void set(ImageView v, String name, int color) {
        if (v == null) return;
        v.setImageDrawable(new IconDrawable(name, color));
    }

    public static void set(ImageView v, String name, int color, float stroke) {
        if (v == null) return;
        v.setImageDrawable(new IconDrawable(name, color).stroke(stroke));
    }

    /** 统一按压缩放 + 震动触感 */
    public static void press(final View v) {
        if (v == null) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.94f).scaleY(0.94f)
                                .setDuration(90).setInterpolator(new DecelerateInterpolator()).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f)
                                .setDuration(160).setInterpolator(new DecelerateInterpolator()).start();
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
        v.setOnLongClickListener(vv -> {
            vv.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            return false;
        });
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