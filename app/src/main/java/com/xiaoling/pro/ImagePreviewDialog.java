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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 图集 / 动图逐张预览：左右切换查看；可勾选若干张，单独保存、批量保存，或把某张设为背景。
 */
public class ImagePreviewDialog extends Dialog {

    public interface Saver {
        /** 保存指定一张；gif 表示是否动图 */
        void saveOne(int index, String url, boolean gif);

        /** 全部保存 */
        void saveAll();

        /** 把指定一张设为背景 */
        void applyBackground(String url, boolean gif);

        /** 保存勾选的若干张 */
        void saveSelected(List<Integer> indexes);

        /** 把勾选的若干张做成轮播背景（按所选顺序循环） */
        void applySlideShow(List<Integer> indexes);
    }

    private final List<String> items;
    private final List<Boolean> gifFlags;
    private final Saver saver;
    private final Set<Integer> selected = new HashSet<>();
    private int index = 0;

    private ImageView iv;
    private TextView counter;
    private TextView btnToggle;
    private TextView btnSave;
    private TextView btnBg;

    public ImagePreviewDialog(Context ctx, List<String> items, List<Boolean> gifFlags, Saver saver) {
        super(ctx, android.R.style.Theme_Translucent_NoTitleBar);
        this.items = items;
        this.gifFlags = gifFlags;
        this.saver = saver;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(getContext());
        root.setBackgroundColor(0xE60B0908);
        int pad = Icons.dp(getContext(), 16);

        iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final float[] down = {0f, 0f};
        iv.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getX();
                    down[1] = e.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                    float dx = e.getX() - down[0];
                    float dy = e.getY() - down[1];
                    if (Math.abs(dx) > Icons.dp(getContext(), 24) && Math.abs(dx) > Math.abs(dy)) {
                        if (dx < 0) move(1); else move(-1);
                    }
                    return true;
            }
            return false;
        });

        LinearLayout top = new LinearLayout(getContext());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(pad, pad, pad, 0);

        counter = new TextView(getContext());
        counter.setTextColor(Color.WHITE);
        counter.setTextSize(14);
        top.addView(counter, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(getContext());
        close.setText("✕");
        close.setTextColor(Color.WHITE);
        close.setTextSize(18);
        close.setGravity(Gravity.CENTER);
        close.setWidth(Icons.dp(getContext(), 34));
        close.setHeight(Icons.dp(getContext(), 34));
        close.setOnClickListener(v -> dismiss());
        top.addView(close);
        root.addView(top, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(getContext());
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(pad, 0, pad, pad + Icons.dp(getContext(), 10));

        LinearLayout row1 = new LinearLayout(getContext());
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnPrev = arrow("‹");
        btnPrev.setOnClickListener(v -> move(-1));
        TextView btnNext = arrow("›");
        btnNext.setOnClickListener(v -> move(1));

        btnToggle = pill("选入", false);
        btnToggle.setOnClickListener(v -> {
            if (selected.contains(index)) selected.remove(index);
            else selected.add(index);
            render();
        });

        btnBg = pill("设为背景", false);
        btnBg.setOnClickListener(v -> {
            if (saver != null) saver.applyBackground(items.get(index), gif());
        });

        btnSave = new TextView(getContext());
        btnSave.setText("保存这一张");
        btnSave.setGravity(Gravity.CENTER);
        btnSave.setTextSize(14);
        btnSave.setTextColor(0xFF1D130C);
        btnSave.setHeight(Icons.dp(getContext(), 46));
        btnSave.setBackgroundResource(R.drawable.bg_btn_primary);
        Icons.press(btnSave);
        btnSave.setOnClickListener(v -> {
            if (saver != null) saver.saveOne(index, items.get(index), gif());
        });

        row1.addView(btnPrev, lp(Icons.dp(getContext(), 40), 0));
        row1.addView(btnNext, lp(Icons.dp(getContext(), 40), Icons.dp(getContext(), 10)));
        row1.addView(btnToggle, lp(0, Icons.dp(getContext(), 10)));
        row1.addView(btnBg, lp(0, 0));
        bottom.addView(row1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row2 = new LinearLayout(getContext());
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Icons.dp(getContext(), 10), 0, 0);
        TextView btnSlide = pill("轮播这组", false);
        btnSlide.setOnClickListener(v -> {
            List<Integer> ids = new ArrayList<>(selected);
            if (ids.isEmpty()) ids.add(index);
            if (saver != null) saver.applySlideShow(ids);
        });
        TextView btnSel = pill("保存所选", false);
        btnSel.setOnClickListener(v -> {
            List<Integer> ids = new ArrayList<>(selected);
            if (ids.isEmpty()) ids.add(index);
            if (saver != null) saver.saveSelected(ids);
        });
        TextView btnAll = pill("全部保存", false);
        btnAll.setOnClickListener(v -> { if (saver != null) saver.saveAll(); });
        row2.addView(btnSlide, lp(0, Icons.dp(getContext(), 10)));
        row2.addView(btnSel, lp(0, Icons.dp(getContext(), 10)));
        row2.addView(btnAll, lp(0, 0));
        bottom.addView(row2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(bottom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        setContentView(root);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        render();
    }

    private boolean gif() {
        return gifFlags != null && index < gifFlags.size() && gifFlags.get(index);
    }

    private TextView arrow(String s) {
        TextView a = new TextView(getContext());
        a.setText(s);
        a.setTextColor(Color.WHITE);
        a.setTextSize(22);
        a.setGravity(Gravity.CENTER);
        Glass.apply(a, 18);
        Icons.press(a);
        return a;
    }

    private TextView pill(String s, boolean primary) {
        TextView p = new TextView(getContext());
        p.setText(s);
        p.setGravity(Gravity.CENTER);
        p.setTextSize(13);
        p.setTextColor(primary ? 0xFF1D130C : Icons.TEXT);
        p.setHeight(Icons.dp(getContext(), 46));
        Glass.apply(p, 18);
        Icons.press(p);
        return p;
    }

    private LinearLayout.LayoutParams lp(int w, int m) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                w, Icons.dp(getContext(), 46), w == 0 ? 1f : 0f);
        p.rightMargin = m;
        return p;
    }

    private void move(int delta) {
        int n = items.size();
        if (n == 0) return;
        index = (index + delta + n) % n;
        render();
    }

    private void render() {
        if (items.isEmpty()) return;
        Glide.with(getContext()).load(items.get(index)).into(iv);
        String tail = selected.isEmpty() ? "" : " · 已选 " + selected.size();
        if (counter != null) counter.setText((index + 1) + " / " + items.size() + tail);
        if (btnToggle != null) btnToggle.setText(
                selected.contains(index) ? "移出" : "选入");
        if (btnSave != null) btnSave.setText("保存这一张");
    }
}
