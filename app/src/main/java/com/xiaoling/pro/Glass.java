package com.xiaoling.pro;

import android.view.View;

/** 给任意 View 套一层液态玻璃背景。 */
public final class Glass {

    private Glass() {
    }

    public static void apply(View v, float radiusDp) {
        if (v == null) return;
        v.setBackground(new GlassDrawable(v, Icons.dp(v.getContext(), radiusDp)));
    }
}