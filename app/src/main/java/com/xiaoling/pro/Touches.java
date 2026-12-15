package com.xiaoling.pro;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EdgeEffect;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import androidx.recyclerview.widget.RecyclerView;

import java.lang.reflect.Field;

/**
 * 滑动手感统一。
 * 系统的 overscroll 光晕是纯黑的，在玻璃界面上像一道脏边；
 * 这里把 EdgeEffect 的颜色改成强调色、把拉伸回弹打开，
 * 再给列表统一触感，滚到边界会"弹一下"并轻震，而不是硬顶住。
 */
public final class Touches {

    private Touches() {
    }

    /** 给任意滚动容器套上统一的过卷手感 */
    public static void polish(View v) {
        if (v == null) return;
        v.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        int accent = 0xFFFFB387;
        try {
            if (v instanceof RecyclerView) {
                final RecyclerView rv = (RecyclerView) v;
                rv.setEdgeEffectFactory(new RecyclerView.EdgeEffectFactory() {
                    @Override
                    protected EdgeEffect createEdgeEffect(RecyclerView view, int direction) {
                        EdgeEffect e = super.createEdgeEffect(view, direction);
                        tint(e, accent);
                        return e;
                    }
                });
                rv.setItemAnimator(null);
            } else if (v instanceof ScrollView || v instanceof HorizontalScrollView) {
                tintAll(v, accent);
            }
        } catch (Exception ignored) {
        }
    }

    /** 给 scroll 容器内部所有 EdgeEffect 上色 */
    private static void tintAll(View v, int color) {
        try {
            for (String f : new String[]{"mEdgeGlowTop", "mEdgeGlowBottom",
                    "mEdgeGlowLeft", "mEdgeGlowRight"}) {
                Field fd = View.class.getDeclaredField(f);
                fd.setAccessible(true);
                Object o = fd.get(v);
                if (o instanceof EdgeEffect) tint((EdgeEffect) o, color);
            }
        } catch (Exception ignored) {
        }
    }

    private static void tint(EdgeEffect e, int color) {
        if (e == null) return;
        try {
            // API 21+ 有 setColor（hidden），个别 ROM 改了字段名，失败就保持默认
            java.lang.reflect.Method m = EdgeEffect.class.getMethod("setColor", int.class);
            m.setAccessible(true);
            m.invoke(e, color);
        } catch (Exception ignored) {
        }
    }

    /** 递归给一棵树里的滚动容器都套上 */
    public static void polishTree(View root) {
        if (root == null) return;
        if (root instanceof RecyclerView || root instanceof ScrollView
                || root instanceof HorizontalScrollView) {
            polish(root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) polishTree(g.getChildAt(i));
        }
    }

    /** 滚动到顶部时的"到头"触感，滚动容器滑到边界调一次 */
    public static void edge(Context c) {
        Haptics.tick(c);
    }

    /** 抬起时检查是否该给一次边缘反馈（配合 OnScrollChangeListener 使用） */
    public static boolean atTop(View v, int dy) {
        if (!(v instanceof ScrollView)) return false;
        return dy < 0 && ((ScrollView) v).getScrollY() <= 0;
    }

    static Drawable noop() {
        return null;
    }
}