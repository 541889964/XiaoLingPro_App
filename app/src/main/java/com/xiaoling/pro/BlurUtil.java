package com.xiaoling.pro;

import android.graphics.Bitmap;

/**
 * 方框模糊：先把图缩到 1/6 再多次模糊，最后放大回来。
 * 比 RenderScript 稳，兼容所有机型，几十毫秒能算完一张整屏图。
 */
public class BlurUtil {

    public static Bitmap blur(Bitmap src, int radius) {
        if (src == null || src.isRecycled()) return null;
        int scale = 6;
        int w = Math.max(1, src.getWidth() / scale);
        int h = Math.max(1, src.getHeight() / scale);

        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] pix = new int[w * h];
        small.getPixels(pix, 0, w, 0, 0, w, h);

        boxBlur(pix, w, h, Math.max(1, radius / scale));
        boxBlur(pix, w, h, Math.max(1, radius / scale));

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(pix, 0, w, 0, 0, w, h);
        Bitmap big = Bitmap.createScaledBitmap(out, src.getWidth(), src.getHeight(), true);
        if (out != small) out.recycle();
        if (small != src) small.recycle();
        return big;
    }

    private static void boxBlur(int[] pix, int w, int h, int r) {
        int[] tmp = new int[pix.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = 0, rr = 0, gg = 0, bb = 0, n = 0;
                for (int dx = -r; dx <= r; dx++) {
                    int nx = x + dx;
                    if (nx < 0 || nx >= w) continue;
                    int c = pix[y * w + nx];
                    a += (c >>> 24);
                    rr += (c >> 16) & 0xFF;
                    gg += (c >> 8) & 0xFF;
                    bb += c & 0xFF;
                    n++;
                }
                tmp[y * w + x] = ((a / n) << 24) | ((rr / n) << 16) | ((gg / n) << 8) | (bb / n);
            }
        }
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int a = 0, rr = 0, gg = 0, bb = 0, n = 0;
                for (int dy = -r; dy <= r; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= h) continue;
                    int c = tmp[ny * w + x];
                    a += (c >>> 24);
                    rr += (c >> 16) & 0xFF;
                    gg += (c >> 8) & 0xFF;
                    bb += c & 0xFF;
                    n++;
                }
                pix[y * w + x] = ((a / n) << 24) | ((rr / n) << 16) | ((gg / n) << 8) | (bb / n);
            }
        }
    }
}