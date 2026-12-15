package com.xiaoling.pro;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 统一玻璃弹窗。
 * 全 App 只有这一种弹窗：液态玻璃卡片、圆角、顶部图标 + 标题、正文、胶囊按钮。
 * 不再用系统 AlertDialog —— 那个灰底方角跟整机的玻璃风格完全不是一回事。
 */
public final class GlassDialog {

    public interface Action {
        void run(Dialog d);
    }

    private GlassDialog() {
    }

    public static Builder make(Context ctx) {
        return new Builder(ctx);
    }

    /** 轻量确认框 */
    public static void alert(Context ctx, String title, String message) {
        make(ctx).title(title).message(message).primary("知道了", null).show();
    }

    /** 内容超过屏幕一半就滚动，不然弹窗会被顶出屏幕 */
    private static final class MaxScroll extends ScrollView {
        private final int cap;

        MaxScroll(Context c, int cap) {
            super(c);
            this.cap = cap;
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
            int measured = getMeasuredHeight();
            if (measured > cap) {
                setMeasuredDimension(getMeasuredWidth(), cap);
            }
        }
    }

    public static final class Builder {

        private final Context ctx;
        private String title = "";
        private String message = "";
        private String icon = "";
        private View content;
        private String pText, sText, tText;
        private Action pAct, sAct, tAct;
        private boolean cancelable = true;
        private int accent = 0xFFFFB387;

        Builder(Context ctx) {
            this.ctx = ctx;
        }

        public Builder title(String t) {
            title = t == null ? "" : t;
            return this;
        }

        public Builder message(String m) {
            message = m == null ? "" : m;
            return this;
        }

        /** 顶部小图标名（见 IconDrawable），留空则不出图标 */
        public Builder icon(String name) {
            icon = name == null ? "" : name;
            return this;
        }

        public Builder accent(int color) {
            accent = color;
            return this;
        }

        public Builder content(View v) {
            content = v;
            return this;
        }

        public Builder primary(String text, Action a) {
            pText = text;
            pAct = a;
            return this;
        }

        public Builder secondary(String text, Action a) {
            sText = text;
            sAct = a;
            return this;
        }

        public Builder tertiary(String text, Action a) {
            tText = text;
            tAct = a;
            return this;
        }

        public Builder cancelable(boolean c) {
            cancelable = c;
            return this;
        }

        public Dialog show() {
            final Dialog d = new Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar);
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);

            int pad = Icons.dp(ctx, 22);
            FrameLayout wrapper = new FrameLayout(ctx);
            wrapper.setPadding(pad, pad, pad, pad);

            LinearLayout panel = new LinearLayout(ctx);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(Icons.dp(ctx, 22), Icons.dp(ctx, 22), Icons.dp(ctx, 22), Icons.dp(ctx, 18));
            panel.setBackground(new GlassDrawable(panel, Icons.dp(ctx, 28)));

            if (!icon.isEmpty()) {
                FrameLayout halo = new FrameLayout(ctx);
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                ring.setColors(new int[]{(accent & 0x00FFFFFF) | 0x33000000,
                        (accent & 0x00FFFFFF) | 0x08000000});
                ring.setGradientType(GradientDrawable.RADIAL_GRADIENT);
                ring.setGradientRadius(Icons.dp(ctx, 26));
                halo.setBackground(ring);
                ImageView iv = new ImageView(ctx);
                Icons.set(iv, icon, accent);
                FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                        Icons.dp(ctx, 24), Icons.dp(ctx, 24), Gravity.CENTER);
                halo.addView(iv, ilp);
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                        Icons.dp(ctx, 52), Icons.dp(ctx, 52));
                hlp.bottomMargin = Icons.dp(ctx, 14);
                panel.addView(halo, hlp);
            }

            if (!title.isEmpty()) {
                TextView t = new TextView(ctx);
                t.setText(title);
                t.setTextSize(17);
                t.setTextColor(0xFFF2F7FC);
                t.setLetterSpacing(0.06f);
                t.setIncludeFontPadding(false);
                Icons.bold(t);
                panel.addView(t, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            if (!message.isEmpty()) {
                TextView m = new TextView(ctx);
                m.setText(message);
                m.setTextSize(13);
                m.setTextColor(0xB3E4EEF8);
                m.setLineSpacing(Icons.dp(ctx, 5), 1.02f);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = Icons.dp(ctx, 10);
                panel.addView(m, mlp);
            }

            if (content != null) {
                int cap = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.52f);
                MaxScroll sc = new MaxScroll(ctx, cap);
                sc.setVerticalScrollBarEnabled(false);
                sc.addView(content, new ScrollView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.topMargin = Icons.dp(ctx, 14);
                panel.addView(sc, clp);
            }

            // 按钮：主按钮实心胶囊，次按钮描边胶囊，三等按钮纯文字
            LinearLayout btns = new LinearLayout(ctx);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            btns.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Icons.dp(ctx, 20);

            if (tText != null) btns.addView(textBtn(tText, tAct, d), pillLp(false));
            if (sText != null) btns.addView(strokeBtn(sText, sAct, d), pillLp(true));
            if (pText != null) btns.addView(fillBtn(pText, pAct, d), pillLp(true));

            panel.addView(btns, blp);

            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER);
            wrapper.addView(panel, plp);

            d.setContentView(wrapper);
            d.setCanceledOnTouchOutside(cancelable);
            d.setCancelable(cancelable);
            d.show();

            Window w = d.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                int width = Math.min((int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.9f),
                        Icons.dp(ctx, 400));
                w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
                w.setGravity(Gravity.CENTER);
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.dimAmount = 0.62f;
                w.setAttributes(lp);
            }

            // 进场：从 0.86 倍弹到 1，带一点回弹，玻璃才有"浮起来"的重量感
            panel.setScaleX(0.86f);
            panel.setScaleY(0.86f);
            panel.setAlpha(0f);
            panel.animate().scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(280)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f))
                    .start();

            return d;
        }

        private LinearLayout.LayoutParams pillLp(boolean withStart) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(ctx, 42));
            if (withStart) lp.setMarginStart(Icons.dp(ctx, 10));
            return lp;
        }

        private TextView textBtn(String text, final Action a, final Dialog d) {
            TextView t = new TextView(ctx);
            t.setText(text);
            t.setTextSize(13);
            t.setTextColor(0xCCE4EEF8);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Icons.dp(ctx, 14), 0, Icons.dp(ctx, 14), 0);
            t.setOnClickListener(v -> {
                d.dismiss();
                if (a != null) a.run(d);
            });
            Icons.press(t);
            return t;
        }

        private TextView strokeBtn(String text, final Action a, final Dialog d) {
            TextView t = new TextView(ctx);
            t.setText(text);
            t.setTextSize(13);
            t.setTextColor(0xFFEAF2FA);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Icons.dp(ctx, 20), 0, Icons.dp(ctx, 20), 0);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.RECTANGLE);
            g.setCornerRadius(Icons.dp(ctx, 21));
            g.setColor(0x14FFFFFF);
            g.setStroke(1, 0x3DFFFFFF);
            t.setBackground(g);
            t.setOnClickListener(v -> {
                d.dismiss();
                if (a != null) a.run(d);
            });
            Icons.press(t);
            return t;
        }

        private TextView fillBtn(String text, final Action a, final Dialog d) {
            TextView t = new TextView(ctx);
            t.setText(text);
            t.setTextSize(13);
            t.setTextColor(0xFF10131A);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Icons.dp(ctx, 22), 0, Icons.dp(ctx, 22), 0);
            Icons.bold(t);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{accent, (accent & 0x00FFFFFF) | 0xFF8FE3FF});
            g.setShape(GradientDrawable.RECTANGLE);
            g.setCornerRadius(Icons.dp(ctx, 21));
            t.setBackground(g);
            t.setOnClickListener(v -> {
                d.dismiss();
                if (a != null) a.run(d);
            });
            Icons.press(t);
            return t;
        }
    }
}
