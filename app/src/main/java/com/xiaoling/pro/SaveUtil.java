package com.xiaoling.pro;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/** 把生成的图存进相册 / 通过 FileProvider 分享出去。 */
public final class SaveUtil {

    private SaveUtil() {
    }

    public static final String AUTHORITY_SUFFIX = ".fileprovider";

    /** 保存 PNG 到相册，返回可读路径；失败返回 null */
    public static String saveImage(Context c, Bitmap bmp, String baseName) {
        if (c == null || bmp == null) return null;
        String name = (baseName == null ? "xiaoling" : baseName) + ".png";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/小灵");
                Uri uri = c.getContentResolver()
                        .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) return null;
                OutputStream os = c.getContentResolver().openOutputStream(uri);
                if (os == null) return null;
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.close();
                return uri.toString();
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_PICTURES), "小灵");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.close();
            android.media.MediaScannerConnection.scanFile(c,
                    new String[]{f.getAbsolutePath()}, new String[]{"image/png"}, null);
            return f.getAbsolutePath();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 分享位图：先落到缓存目录，再走 FileProvider */
    public static void shareImage(Context c, Bitmap bmp, String title) {
        if (c == null || bmp == null) return;
        try {
            File dir = new File(c.getCacheDir(), "share");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "img_" + System.currentTimeMillis() + ".png");
            FileOutputStream fos = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.close();
            Uri uri = androidx.core.content.FileProvider.getUriForFile(c,
                    c.getPackageName() + AUTHORITY_SUFFIX, f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(i, title == null ? "分享图片" : title);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(chooser);
        } catch (Throwable t) {
            android.widget.Toast.makeText(c, "分享失败：" + t.getClass().getSimpleName(),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** 分享任意文件（比如提取出来的 APK） */
    public static void shareFile(Context c, File f, String mime, String title) {
        if (c == null || f == null || !f.exists()) return;
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(c,
                    c.getPackageName() + AUTHORITY_SUFFIX, f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime == null ? "*/*" : mime);
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(i, title == null ? "分享" : title);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(chooser);
        } catch (Throwable t) {
            android.widget.Toast.makeText(c, "分享失败", android.widget.Toast.LENGTH_SHORT).show();
        }
    }
}