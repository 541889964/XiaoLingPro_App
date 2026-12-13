package com.xiaoling.pro;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 统一风格的底部弹出层：玻璃面板 + 代码图标 + 上滑动画。 */
public final class Sheet {

    public interface OnPick {
        void onPick(int index);
    }

    private Sheet() {
    }

    public static void show(final Context ctx, String title, String[] icons, String[] labels,
                            final OnPick pick) {
        final Dialog d = new Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int pad = Icons.dp(ctx, 14);
        FrameLayout wrapper = new FrameLayout(ctx);
        wrapper.setPadding(pad, pad, pad, pad + Icons.dp(ctx, 6));

        final LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Icons.dp(ctx, 18), Icons.dp(ctx, 16), Icons.dp(ctx, 18), Icons.dp(ctx, 10));
        panel.setBackground(new GlassDrawable(panel, Icons.dp(ctx, 26)));

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(Icons.TEXT);
        t.setLetterSpacing(0.12f);
        Icons.bold(t);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView close = new ImageView(ctx);
        Icons.set(close, "close", Icons.DIM);
        close.setPadding(Icons.dp(ctx, 6), Icons.dp(ctx, 6), Icons.dp(ctx, 6), Icons.dp(ctx, 6));
        close.setOnClickListener(v -> d.dismiss());
        head.addView(close, new LinearLayout.LayoutParams(Icons.dp(ctx, 30), Icons.dp(ctx, 30)));

        panel.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View line = new View(ctx);
        line.setBackgroundColor(0x1AFFFFFF);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(ctx, 1));
        lineLp.topMargin = Icons.dp(ctx, 10);
        lineLp.bottomMargin = Icons.dp(ctx, 4);
        panel.addView(line, lineLp);

        // 长列表放进 ScrollView，滑动才不会被当成按钮点击；面板高度封顶，不铺满整屏
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        int cap = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.55f);
        LinearLayout rows = new LinearLayout(ctx);
        rows.setOrientation(LinearLayout.VERTICAL);

        float slop = Icons.dp(ctx, 10);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Icons.dp(ctx, 6), 0, Icons.dp(ctx, 6), 0);

            ImageView ic = new ImageView(ctx);
            Icons.set(ic, icons[i], i == 0 ? Icons.CYAN : Icons.TEXT);
            LinearLayout.LayoutParams icLp =
                    new LinearLayout.LayoutParams(Icons.dp(ctx, 21), Icons.dp(ctx, 21));
            icLp.rightMargin = Icons.dp(ctx, 14);
            row.addView(ic, icLp);

            TextView label = new TextView(ctx);
            label.setText(labels[i]);
            label.setTextSize(14);
            label.setTextColor(Icons.TEXT);
            row.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // 滑动超过阈值就不触发点击，避免滚动手势误触按钮
            final boolean[] moved = {false};
            final float[] down = {0f, 0f};
            row.setOnTouchListener((v, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        down[0] = e.getX();
                        down[1] = e.getY();
                        moved[0] = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getX() - down[0]) > slop || Math.abs(e.getY() - down[1]) > slop) {
                            moved[0] = true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        break;
                }
                return false;
            });
            row.setOnClickListener(v -> {
                if (moved[0]) return;
                d.dismiss();
                if (pick != null) pick.onPick(index);
            });
            Icons.press(row);
            rows.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(ctx, 56)));
        }

        scroll.addView(rows, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, cap));
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        wrapper.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        d.setContentView(wrapper);
        d.setCanceledOnTouchOutside(true);
        d.show();

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.dimAmount = 0.55f;
            w.setAttributes(lp);
        }

        panel.setTranslationY(Icons.dp(ctx, 48));
        panel.setAlpha(0f);
        panel.animate().translationY(0f).alpha(1f).setDuration(260).start();
    }
}
