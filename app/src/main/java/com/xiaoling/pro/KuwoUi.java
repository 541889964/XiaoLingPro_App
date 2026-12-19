package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;

import java.util.Locale;

/** 酷我官方页面共用的小组件：胶囊标签、封面加载、分区标题、歌曲行。 */
public final class KuwoUi {

    public static final int CYAN = 0xFF3FE3F2;
    public static final int TEXT = 0xFFF5F8FC;
    public static final int DIM = 0x99B8CAD8;
    public static final int DIM2 = 0x668FA3B5;

    private KuwoUi() {
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static void toast(Context c, String s) {
        if (c == null || s == null) return;
        try {
            Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    public static void cover(ImageView iv, String url, float radiusDp) {
        if (iv == null) return;
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Glass.apply(iv, radiusDp);
        Icons.set(iv, "music", 0x66FFB387);
        if (url == null || url.trim().isEmpty()) return;
        try {
            Glide.with(iv.getContext()).load(url).centerCrop().into(iv);
        } catch (Throwable ignored) {
        }
    }

    /** 在横向标签容器里加一个胶囊标签；选中态为青色描边 + 青字。 */
    public static void addChip(LinearLayout row, String label, boolean selected, final Runnable onClick) {
        if (row == null) return;
        Context c = row.getContext();
        TextView tv = new TextView(c);
        tv.setText(label == null ? "" : label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int padH = dp(c, 14);
        int padV = dp(c, 8);
        tv.setPadding(padH, padV, padH, padV);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(c, 20));
        if (selected) {
            gd.setColor(0x333FE3F2);
            gd.setStroke(dp(c, 1), 0xAA3FE3F2);
            tv.setTextColor(CYAN);
        } else {
            gd.setColor(0x1FFFFFFF);
            gd.setStroke(dp(c, 1), 0x24FFFFFF);
            tv.setTextColor(0xDDF5F8FC);
        }
        tv.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(c, 8);
        tv.setLayoutParams(lp);
        tv.setClickable(true);
        tv.setOnClickListener(v -> {
            Haptics.tap(v.getContext());
            if (onClick != null) onClick.run();
        });
        row.addView(tv);
    }

    public static TextView actionChip(Context c, String label) {
        TextView tv = new TextView(c);
        tv.setText(label == null ? "" : label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(c, 20));
        gd.setColor(0x333FE3F2);
        gd.setStroke(dp(c, 1), 0x993FE3F2);
        tv.setBackground(gd);
        tv.setTextColor(CYAN);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setClickable(true);
        return tv;
    }

    /** 分区标题行：左边标题，右边「查看全部 ›」或其它动作。 */
    public static LinearLayout sectionHeader(Context c, String title, String action, final Runnable onAction) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(c, 20);
        rlp.bottomMargin = dp(c, 10);
        row.setLayoutParams(rlp);

        View bar = new View(c);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setCornerRadius(dp(c, 3));
        barBg.setColor(CYAN);
        bar.setBackground(barBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(c, 4), dp(c, 17));
        blp.rightMargin = dp(c, 8);
        row.addView(bar, blp);

        TextView tv = new TextView(c);
        tv.setText(title == null ? "" : title);
        tv.setTextColor(TEXT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tv.setIncludeFontPadding(false);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setSingleLine(true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(tv, tlp);

        if (action != null && onAction != null) {
            TextView more = new TextView(c);
            more.setText(action);
            more.setTextColor(CYAN);
            more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            more.setIncludeFontPadding(false);
            more.setPadding(dp(c, 10), dp(c, 5), dp(c, 2), dp(c, 5));
            more.setClickable(true);
            more.setOnClickListener(v -> {
                Haptics.tap(v.getContext());
                onAction.run();
            });
            row.addView(more);
        }
        return row;
    }

    public static LinearLayout.LayoutParams sectionHeaderLp(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 18);
        lp.bottomMargin = dp(c, 10);
        return lp;
    }

    public static LinearLayout horizontalScroll(Context c) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 0, dp(c, 12), 0);
        hs.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout wrapper = new LinearLayout(c);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.addView(hs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // 把 row 存在 tag 上方便往里面加卡片
        hs.setTag(row);
        wrapper.setTag(hs);
        return wrapper;
    }

    public static LinearLayout hRow(View wrapper) {
        if (wrapper == null) return null;
        Object hs = wrapper.getTag();
        if (hs instanceof View) {
            Object row = ((View) hs).getTag();
            if (row instanceof LinearLayout) return (LinearLayout) row;
        }
        return null;
    }

    public static View hScroll(View wrapper) {
        if (wrapper == null) return null;
        Object hs = wrapper.getTag();
        return hs instanceof View ? (View) hs : null;
    }

    public static String fmtDuration(int durationSec, String timeText) {
        if (timeText != null && !timeText.isEmpty()) return timeText;
        if (durationSec <= 0) return "";
        int m = durationSec / 60;
        int s = durationSec % 60;
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static String fmtCount(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /** 首页每日推荐预览用的一行歌曲。 */
    public static View songRow(Context c, KuwoApi.Song song, int index, final Runnable onClick) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
        Glass.apply(row, 16);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(c, 7);
        row.setLayoutParams(rlp);

        ImageView cover = new ImageView(c);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44));
        cover.setLayoutParams(clp);
        Glass.apply(cover, 12);
        Icons.set(cover, "music", 0x99FFB387);
        if (song != null && song.rid != null && !song.rid.isEmpty()) {
            CoverLoader.into(cover, song.rid);
        }
        row.addView(cover);

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(c, 10);
        texts.setLayoutParams(tlp);
        TextView name = new TextView(c);
        name.setText(song == null ? "" : song.name);
        name.setTextColor(TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setIncludeFontPadding(false);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        texts.addView(name);
        TextView artist = new TextView(c);
        artist.setText(song == null ? "" : song.artist);
        artist.setTextColor(DIM);
        artist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        artist.setSingleLine(true);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        artist.setIncludeFontPadding(false);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(c, 4);
        texts.addView(artist, alp);
        row.addView(texts);

        TextView idx = new TextView(c);
        idx.setText(String.format(Locale.US, "%02d", index + 1));
        idx.setTextColor(DIM2);
        idx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        idx.setIncludeFontPadding(false);
        row.addView(idx);

        if (onClick != null) {
            row.setClickable(true);
            row.setOnClickListener(v -> {
                Haptics.tap(v.getContext());
                onClick.run();
            });
        }
        return row;
    }

    public static LinearLayout.LayoutParams marginLp(Context c, int w, int h, int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.topMargin = dp(c, top);
        lp.bottomMargin = dp(c, bottom);
        return lp;
    }
}