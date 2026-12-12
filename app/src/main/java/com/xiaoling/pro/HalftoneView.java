package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;

/**
 * 半调网点。
 *
 * Folia 的背景不是简单高斯模糊，它保留了印刷网点质感，所以整屏看起来像一张海报。
 * 这里铺一层极淡的白色网点，压在模糊封面上，质感立刻就不一样了。
 */
public class HalftoneView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap tile;

    public HalftoneView(Context c) {
        super(c);
        paint.setAlpha(28);
    }

    private void ensureTile() {
        if (tile != null) return;
        int step = Math.max(6, Icons.dp(getContext(), 9));
        Bitmap b = Bitmap.createBitmap(step, step, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(step / 2f, step / 2f, Math.max(1f, step * 0.13f), p);
        tile = b;
        paint.setShader(new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
    }

    @Override
    protected void onDraw(Canvas c) {
        ensureTile();
        c.drawRect(0, 0, getWidth(), getHeight(), paint);
    }
}