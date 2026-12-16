package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

/**
 * 大屏（平板 / 折叠屏展开）适配。
 * 手机上一行信息铺满屏宽看着刚好，平板上一拉就散；
 * 所以这里做两件事：内容居中限宽、列表按屏宽分列。
 */
public final class Adaptive {

    /** 各页面原始左右内边距，避免转屏后反复叠加 */
    private static final java.util.WeakHashMap<View, int[]> ORIGINAL = new java.util.WeakHashMap<>();

    /** 平板判定线：600dp 是 Material 的 sw600dp 起点 */
    public static final int TABLET_DP = 600;

    private Adaptive() {
    }

    public static int widthDp(Context c) {
        Configuration cf = c.getResources().getConfiguration();
        return cf.screenWidthDp;
    }

    public static int heightDp(Context c) {
        Configuration cf = c.getResources().getConfiguration();
        return cf.screenHeightDp;
    }

    public static boolean isTablet(Context c) {
        return widthDp(c) >= TABLET_DP;
    }

    public static boolean isWide(Context c) {
        return widthDp(c) >= 720;
    }

    public static boolean isLandscape(Context c) {
        return c.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    /** 正文最大宽度：手机铺满，平板收到 760dp 左右，一行别超 40 个字 */
    public static int contentMaxDp(Context c) {
        int w = widthDp(c);
        if (w >= 1280) return 1120;
        if (w >= 1100) return 1000;
        if (w >= 840) return 900;
        // 600~840 这一档以前收到 660，800dp 的平板上两侧各空 70dp，像走廊。
        // 改成贴着屏宽留一点点边，卡片才不会孤零零漂在中间。
        if (w >= 600) return Math.min(760, w - 36);
        return w;
    }

    /** 给容器算出居中所需的左右留白（dp） */
    public static int gutterDp(Context c, int baseDp) {
        int w = widthDp(c);
        int max = contentMaxDp(c);
        if (w <= max) return baseDp;
        return baseDp + (w - max) / 2;
    }

    /**
     * 主入口：把整页内容收窄居中。
     * 只动 padding，不动任何布局层级，所以不会影响已有的显示/隐藏逻辑。
     */
    public static void apply(Activity a, View content, int baseDp) {
        if (content == null) return;
        // 原始左右内边距只记一次，转屏复算时不能层层叠加
        int[] orig = ORIGINAL.get(content);
        if (orig == null) {
            orig = new int[]{content.getPaddingStart(), content.getPaddingEnd()};
            ORIGINAL.put(content, orig);
        }
        int origStart = orig[0];
        int origEnd = orig[1];

        int w = widthDp(a);
        int max = contentMaxDp(a);
        int extra = w <= max ? 0 : Icons.dp(a, (w - max) / 2);

        content.setPadding(origStart + extra, content.getPaddingTop(),
                origEnd + extra, content.getPaddingBottom());
    }

    /** 指定最大宽度的收窄：播放页这类「大号手机版式」用得到 */
    public static void applyWidth(Activity a, View content, int maxDp) {
        if (content == null) return;
        int[] orig = ORIGINAL.get(content);
        if (orig == null) {
            orig = new int[]{content.getPaddingStart(), content.getPaddingEnd()};
            ORIGINAL.put(content, orig);
        }
        int w = widthDp(a);
        int extra = w <= maxDp ? 0 : Icons.dp(a, (w - maxDp) / 2);
        content.setPadding(orig[0] + extra, content.getPaddingTop(),
                orig[1] + extra, content.getPaddingBottom());
    }

    /** 找不到具体容器时，退一步用整页根视图收窄 */
    public static void indentPage(Activity a, int baseDp) {
        ViewGroup root = a.findViewById(android.R.id.content);
        if (root == null || root.getChildCount() == 0) return;
        apply(a, root.getChildAt(0), baseDp);
    }

    /** 大屏时把底部导航也收窄，避免四个图标隔着半个屏幕 */
    public static void applyBar(Activity a, View bar, int barWidthDp) {
        if (bar == null) return;
        ViewGroup.LayoutParams lp = bar.getLayoutParams();
        if (!isTablet(a)) {
            if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                bar.setLayoutParams(lp);
            }
            return;
        }
        lp.width = Icons.dp(a, Math.min(barWidthDp, contentMaxDp(a)));
        // 收窄之后要居中，不然平板上底栏会孤零零挂在左边
        if (lp instanceof android.widget.LinearLayout.LayoutParams) {
            ((android.widget.LinearLayout.LayoutParams) lp).gravity =
                    android.view.Gravity.CENTER_HORIZONTAL;
        }
        bar.setLayoutParams(lp);
    }

    /** 弹窗宽度：手机 90% 屏宽 / 上限 400dp；平板按内容宽度上限放大，但不超 92% */
    public static int dialogWidth(Context c) {
        int screen = c.getResources().getDisplayMetrics().widthPixels;
        int cap = Icons.dp(c, isTablet(c) ? 560 : 400);
        int maxByScreen = (int) (screen * (isTablet(c) ? 0.62f : 0.92f));
        return Math.min(cap, maxByScreen);
    }

    /** 列表列数：手机 1 列，平板 2 列，超宽横屏 2 列（歌曲条再切就挤了） */
    public static int listColumns(Context c) {
        int w = widthDp(c);
        if (w >= 1080) return 3;
        if (w >= 600) return 2;
        return 1;
    }

    /** 沉浸式：把状态栏 / 导航栏色透下去，平板横屏时左右刘海也要让开 */
    public static void edgeToEdge(Activity a) {
        Window w = a.getWindow();
        if (w == null) return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
            }
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(lp);
            }
        } catch (Exception ignored) {
        }
    }

    // ── 平板字号：内容限宽之后，字还是按手机尺寸写死的，远看一片糊 ──

    private static final java.util.WeakHashMap<View, Float> TYPE_BASE = new java.util.WeakHashMap<>();

    /** 平板字号系数：手机上 1.0，平板按宽度温和放大，最多 1.22 */
    public static float typeScaleFor(Context c) {
        int w = widthDp(c);
        if (w <= 400) return 1f;
        float k = 1f + (w - 400) / 900f;
        return Math.max(1f, Math.min(1.22f, k));
    }

    /** 遍历整棵树，把 TextView 的字号按系数放大；重复调用不会越放越大 */
    public static void typeScale(View root, float k) {
        if (root == null || k <= 1.001f) return;
        if (root instanceof android.widget.TextView) {
            android.widget.TextView t = (android.widget.TextView) root;
            Float base = TYPE_BASE.get(t);
            if (base == null) {
                base = t.getTextSize();
                TYPE_BASE.put(t, base);
            }
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, base * k);
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) typeScale(g.getChildAt(i), k);
        }
    }
}
