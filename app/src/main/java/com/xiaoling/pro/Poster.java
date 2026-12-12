package com.xiaoling.pro;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.List;

/** 纯 Canvas 生成分享卡片（不依赖任何图片资源），存进系统相册。 */
public final class Poster {

    private static final int W = 1080;
    private static final int ACCENT = 0xFFFFB387;

    private Poster() {
    }

    // ==================== 歌词海报 ====================
    public static Bitmap lyricCard(String title, String singer, List<String> lines) {
        int H = 1440;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        p.setShader(new LinearGradient(0, 0, W, H, 0xFF3A2721, 0xFF100C0B, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(new RadialGradient(860, 240, 640, 0x3AFFB387, 0x00FFB387, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        // 引号
        p.setColor(0x22FFB387);
        p.setTextSize(330);
        p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        c.drawText("“", 56, 400, p);

        // 左侧强调竖线
        p.setColor(ACCENT);
        c.drawRoundRect(80, 470, 88, 620, 4, 4, p);

        p.setColor(0xFFF7F0EB);
        p.setTextSize(64);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        c.drawText(clip(title == null ? "" : title, 900, p), 120, 552, p);

        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(34);
        p.setColor(0x99F7F0EB);
        c.drawText(singer == null ? "" : singer, 122, 606, p);

        p.setTextSize(46);
        p.setColor(0xFFEDE4DE);
        float y = 790;
        int rows = 0;
        for (String line : lines) {
            if (line == null || line.trim().isEmpty()) continue;
            y = drawWrap(c, line.trim(), 120, y, 840, p, 74);
            rows++;
            if (rows >= 5) break;
        }

        p.setTextSize(26);
        p.setColor(0x66F7F0EB);
        c.drawText("小灵 Pro · 歌词海报", 120, 1352, p);
        p.setColor(0x33F7F0EB);
        c.drawLine(120, 1372, 960, 1372, p);
        return bmp;
    }

    // ==================== 听歌报告 ====================
    public static Bitmap reportCard(String date, int listened, int favs, String top,
                                    List<String[]> topSongs) {
        int H = 1560;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        p.setShader(new LinearGradient(0, 0, W, H, 0xFF241A17, 0xFF0D0A09, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(new RadialGradient(200, 1500, 700, 0x30FFB387, 0x00FFB387, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        p.setColor(0xFFF7F0EB);
        p.setTextSize(70);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        c.drawText("我的听歌报告", 100, 200, p);

        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(30);
        p.setColor(0x88F7F0EB);
        c.drawText(date == null ? "" : date, 104, 258, p);

        p.setColor(ACCENT);
        c.drawRoundRect(100, 300, 240, 306, 3, 3, p);

        // 三块数据
        String[][] stats = {
                {String.valueOf(listened), "听过"},
                {String.valueOf(favs), "收藏"},
                {top == null || top.isEmpty() ? "—" : top, "最常听"}
        };
        for (int i = 0; i < 3; i++) {
            float x = 100 + i * 300;
            p.setColor(0xFFF7F0EB);
            p.setTextSize(i == 2 ? 46 : 88);
            p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            c.drawText(clip(stats[i][0], 280, p), x, 470, p);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(26);
            p.setColor(0x77F7F0EB);
            c.drawText(stats[i][1], x + 4, 512, p);
        }

        p.setColor(0x33F7F0EB);
        c.drawLine(100, 590, 980, 590, p);

        p.setColor(0xFFF7F0EB);
        p.setTextSize(38);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        c.drawText("最近常听", 100, 680, p);
        p.setTypeface(Typeface.DEFAULT);

        float y = 770;
        int idx = 0;
        if (topSongs != null) {
            for (String[] s : topSongs) {
                if (s == null || s.length < 3) continue;
                p.setColor(0x55FFB387);
                p.setTextSize(54);
                p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                c.drawText(String.valueOf(idx + 1), 100, y, p);
                p.setTypeface(Typeface.DEFAULT);

                p.setColor(0xFFF3EBE5);
                p.setTextSize(40);
                c.drawText(clip(s[1], 620, p), 170, y - 6, p);
                p.setColor(0x77F7F0EB);
                p.setTextSize(26);
                c.drawText(clip(s[2], 620, p), 172, y + 34, p);

                y += 118;
                idx++;
                if (idx >= 5) break;
            }
        }
        if (idx == 0) {
            p.setColor(0x66F7F0EB);
            p.setTextSize(34);
            c.drawText("还没听过歌，去搜一首吧", 100, y, p);
        }

        p.setTextSize(26);
        p.setColor(0x55F7F0EB);
        c.drawText("小灵 Pro · 听歌数据只存在手机本地", 100, 1460, p);
        return bmp;
    }

    // ==================== 画字工具 ====================
    private static String clip(String s, float maxW, Paint p) {
        if (s == null) return "";
        if (p.measureText(s) <= maxW) return s;
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (p.measureText(sb.toString() + ch) > maxW - p.measureText("…")) break;
            sb.append(ch);
        }
        return sb + "…";
    }

    private static float drawWrap(Canvas c, String text, float x, float y, float maxW,
                                  Paint p, float step) {
        StringBuilder line = new StringBuilder();
        for (char ch : text.toCharArray()) {
            if (p.measureText(line.toString() + ch) > maxW && line.length() > 0) {
                c.drawText(line.toString(), x, y, p);
                line.setLength(0);
                y += step;
            }
            line.append(ch);
        }
        if (line.length() > 0) {
            c.drawText(line.toString(), x, y, p);
            y += step;
        }
        return y;
    }

    // ==================== 存入相册 ====================
    public static Uri save(Context c, Bitmap bmp, String name) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                v.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/XiaoLingPro");
                Uri uri = c.getContentResolver()
                        .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) return null;
                OutputStream os = c.getContentResolver().openOutputStream(uri);
                if (os == null) return null;
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.close();
                return uri;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_PICTURES), "XiaoLingPro");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.close();
            android.media.MediaScannerConnection.scanFile(c,
                    new String[]{f.getAbsolutePath()}, null, null);
            return Uri.fromFile(f);
        } catch (Exception e) {
            return null;
        }
    }
}