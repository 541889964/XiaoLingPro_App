package com.xiaoling.pro;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.HashMap;
import java.util.Map;

/** 二维码生成：ZXing 纯 Java 编码，离线也能用。 */
public final class QrCode {

    private QrCode() {
    }

    public static Bitmap make(String text, int sizePx, int fg, int bg) {
        if (text == null || text.trim().isEmpty() || sizePx <= 0) return null;
        try {
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 1);
            com.google.zxing.common.BitMatrix m =
                    new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            int w = m.getWidth();
            int h = m.getHeight();
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    px[row + x] = m.get(x, y) ? fg : bg;
                }
            }
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.setPixels(px, 0, w, 0, 0, w, h);
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 带留白的圆角卡片版本，直接能发出去 */
    public static Bitmap makeCard(String text, int sizePx, int fg, int bg, int padPx) {
        Bitmap core = make(text, sizePx, fg, bg);
        if (core == null) return null;
        Bitmap out = Bitmap.createBitmap(core.getWidth() + padPx * 2,
                core.getHeight() + padPx * 2, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        c.drawColor(bg);
        c.drawBitmap(core, padPx, padPx, null);
        return out;
    }
}