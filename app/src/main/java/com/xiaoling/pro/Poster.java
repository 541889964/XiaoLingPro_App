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


    // ==================== 封面墙 ====================
    public static Bitmap coverWall(java.util.List<Bitmap> covers) {
        int H = 1440;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, W, H, 0xFF241C19, 0xFF0C0908, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        p.setColor(0xFFF7F0EB);
        p.setTextSize(52);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        c.drawText("我的封面墙", 80, 150, p);
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(26);
        p.setColor(0x88F7F0EB);
        c.drawText("收藏里的专辑，拼成一面墙", 82, 196, p);

        int gap = 16;
        int cell = (W - 80 * 2 - gap * 2) / 3;
        float top = 260;
        for (int i = 0; i < 9; i++) {
            int row = i / 3, col = i % 3;
            float left = 80 + col * (cell + gap);
            float t = top + row * (cell + gap);
            p.setColor(0x1AFFFFFF);
            c.drawRoundRect(left, t, left + cell, t + cell, 18, 18, p);
            if (i < covers.size() && covers.get(i) != null) {
                Bitmap src = covers.get(i);
                android.graphics.Rect srcRect = new android.graphics.Rect(
                        0, 0, src.getWidth(), src.getHeight());
                android.graphics.RectF dstF = new android.graphics.RectF(
                        left, t, left + cell, t + cell);
                c.save();
                android.graphics.Path path = new android.graphics.Path();
                path.addRoundRect(dstF, 18, 18, android.graphics.Path.Direction.CW);
                c.clipPath(path);
                c.drawBitmap(src, srcRect, dstF, null);
                c.restore();
            }
        }

        p.setTextSize(24);
        p.setColor(0x55F7F0EB);
        c.drawText("小灵 Pro · 封面墙", 80, H - 60, p);
        return bmp;
    }

    // ==================== 歌手画像 ====================
    public static Bitmap singerChart(String[][] rows) {
        int H = 1320;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, W, H, 0xFF2A1F1B, 0xFF0D0A09, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        p.setColor(0xFFF7F0EB);
        p.setTextSize(56);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        c.drawText("我的歌手画像", 80, 160, p);
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(26);
        p.setColor(0x88F7F0EB);
        c.drawText("按最近播放统计", 82, 206, p);

        int n = rows == null ? 0 : Math.min(rows.length, 8);
        int max = 1;
        for (int i = 0; i < n; i++) {
            try {
                max = Math.max(max, Integer.parseInt(rows[i][1]));
            } catch (Exception ignored) {
            }
        }
        float y = 300;
        for (int i = 0; i < n; i++) {
            int count = 1;
            try {
                count = Integer.parseInt(rows[i][1]);
            } catch (Exception ignored) {
            }
            p.setColor(0xFFF3EBE5);
            p.setTextSize(34);
            c.drawText(clip(rows[i][0], 520, p), 80, y, p);

            p.setColor(0x14FFFFFF);
            c.drawRoundRect(80, y + 18, 80 + 920, y + 40, 11, 11, p);
            p.setColor(ACCENT);
            float wBar = 920f * count / max;
            c.drawRoundRect(80, y + 18, 80 + Math.max(24, wBar), y + 40, 11, 11, p);

            p.setColor(0x99F7F0EB);
            p.setTextSize(24);
            c.drawText(count + " 次", 940 - p.measureText(count + " 次"), y - 4, p);
            y += 118;
        }
        if (n == 0) {
            p.setColor(0x66F7F0EB);
            p.setTextSize(32);
            c.drawText("还没有播放记录", 80, y, p);
        }

        p.setTextSize(24);
        p.setColor(0x55F7F0EB);
        c.drawText("小灵 Pro · 数据只存在本机", 80, H - 56, p);
        return bmp;
    }

    // ==================== 歌词长图 ====================
    public static Bitmap lyricLong(String title, String singer, java.util.List<String> lines) {
        int H = 1800;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, H, 0xFF33251F, 0xFF0B0908, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(new RadialGradient(880, 180, 620, 0x33FFB387, 0x00FFB387, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        p.setColor(0xFFF7F0EB);
        p.setTextSize(58);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        c.drawText(clip(title, 860, p), 90, 180, p);
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(30);
        p.setColor(0x99F7F0EB);
        c.drawText(singer == null ? "" : singer, 92, 230, p);
        p.setColor(ACCENT);
        c.drawRoundRect(90, 270, 240, 276, 3, 3, p);

        p.setColor(0xFFEDE4DE);
        p.setTextSize(40);
        float y = 390;
        int rows = 0;
        for (String line : lines) {
            if (line == null || line.trim().isEmpty()) continue;
            y = drawWrap(c, line.trim(), 90, y, 900, p, 66);
            y += 18;
            rows++;
            if (rows >= 18 || y > H - 140) break;
        }

        p.setTextSize(24);
        p.setColor(0x55F7F0EB);
        c.drawText("小灵 Pro · 歌词长图", 90, H - 70, p);
        return bmp;
    }

    // ==================== 听歌成就 ====================
    public static Bitmap achievement(int listened, int favs, int keywords) {
        int H = 1320;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, W, H, 0xFF2B201B, 0xFF0C0908, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        p.setColor(0xFFF7F0EB);
        p.setTextSize(56);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        c.drawText("听歌成就", 80, 160, p);
        p.setTypeface(Typeface.DEFAULT);

        String[][] badges = {
                {listened >= 1 ? "初听者" : "待启程", "听过 " + listened + " 首"},
                {listened >= 20 ? "常客" : "路过的人", "听过 20 首解锁"},
                {favs >= 10 ? "收藏家" : "收集中", "收藏 " + favs + " 首"},
                {keywords >= 10 ? "探索者" : "寻找中", "搜过 " + keywords + " 个词"},
        };
        float y = 260;
        for (String[] b : badges) {
            p.setColor(0x14FFFFFF);
            c.drawRoundRect(80, y, 1000, y + 150, 26, 26, p);
            p.setColor(0xFFF3EBE5);
            p.setTextSize(40);
            c.drawText(b[0], 120, y + 70, p);
            p.setColor(0x88F7F0EB);
            p.setTextSize(26);
            c.drawText(b[1], 122, y + 112, p);
            p.setColor(ACCENT);
            c.drawCircle(930, y + 75, 22, p);
            y += 180;
        }

        p.setTextSize(24);
        p.setColor(0x55F7F0EB);
        c.drawText("小灵 Pro · 慢慢听，不着急", 80, H - 60, p);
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