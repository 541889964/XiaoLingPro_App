package com.xiaoling.pro;

import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.view.View;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 背景壁纸。选完直接把文件复制进应用私有目录，退出、杀进程、重启都不会丢。
 */
public class WallpaperUtil {

    private final SharedPreferences sp;
    private final VideoBackdropView bgPlayer;

    public WallpaperUtil(Context context, VideoBackdropView bgPlayerView, ImageView bgImage) {
        sp = context.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        bgPlayer = bgPlayerView;
        String prefix = prefix(context);
        String type = sp.getString(prefix + "type", "none");
        String path = sp.getString(prefix + "path", "");

        if (type.equals("image") && !path.isEmpty()) {
            bgPlayerView.setVisibility(View.GONE);
            bgImage.setVisibility(View.VISIBLE);
            try {
                Bitmap b = decodeImageFile(path, 0, 0);
                if (b != null) bgImage.setImageBitmap(b);
                else bgImage.setImageURI(toUri(path));
            } catch (Exception ignored) {
            }
        } else if (type.equals("video") && !path.isEmpty()) {
            bgImage.setVisibility(View.GONE);
            bgPlayerView.setVisibility(View.VISIBLE);
            // 主界面壁纸铺满，不缩原视频；Folia 里的视频单独用完整显示
            bgPlayerView.setContain(false);
            bgPlayerView.setVideo(toUri(path));
            bgPlayerView.play();
        } else {
            // 无壁纸：两层都藏起来，清掉残留图，避免重置后旧画面还留在屏上
            bgPlayerView.setVisibility(View.GONE);
            bgImage.setVisibility(View.GONE);
            bgImage.setImageDrawable(null);
        }
    }

    private static String prefix(Context c) {
        boolean tablet = c.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        return tablet ? "tablet_" : "phone_";
    }

    public static Uri toUri(String path) {
        if (path.startsWith("content://")) return Uri.parse(path);
        if (path.startsWith("file://")) return Uri.parse(path);
        return Uri.fromFile(new File(path));
    }

    public static void setWallpaper(Context context, String type, String path) {
        SharedPreferences sp = context.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        sp.edit().putString(prefix(context) + "type", type)
                .putString(prefix(context) + "path", path == null ? "" : path)
                .apply();
    }

    /** 清除私有目录里缓存的壁纸图/视频，重置背景时调用，避免旧文件占空间 */
    public static void clearCachedFiles(Context c) {
        File dir = new File(c.getFilesDir(), "bg");
        if (!dir.exists()) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            try { f.delete(); } catch (Exception ignored) { }
        }
    }

    /**
     * 把相册里的图/视频复制到私有目录再记下来，避免 URI 授权过期导致重启后背景丢失。
     */
    public static boolean importMedia(Context c, Uri uri, boolean video) {
        File dir = new File(c.getFilesDir(), "bg");
        if (!dir.mkdirs() && !dir.exists()) return false;
        File out = new File(dir, video ? "wallpaper.mp4" : "wallpaper.img");
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            in = c.getContentResolver().openInputStream(uri);
            if (in == null) return false;
            fos = new FileOutputStream(out);
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
            fos.flush();
        } catch (Exception e) {
            if (out.exists()) out.delete();
            return false;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            try {
                if (fos != null) fos.close();
            } catch (Exception ignored) {
            }
        }
        setWallpaper(c, video ? "video" : "image", out.getAbsolutePath());
        return true;
    }

    public void release() {
        if (bgPlayer != null) bgPlayer.release();
    }

    private static final OkHttpClient BG_CLIENT = new OkHttpClient();

    /**
     * 把远端图/视频下载到私有目录并设为壁纸。返回保存路径，失败抛异常。
     * 用于解析结果一键设壁纸、云端推荐壁纸。
     */
    public static String importRemote(Context c, String url, boolean video) throws Exception {
        if (url == null || url.isEmpty()) throw new Exception("地址为空");
        File dir = new File(c.getFilesDir(), "bg");
        if (!dir.mkdirs() && !dir.exists()) throw new Exception("建目录失败");
        File out = new File(dir, video ? "wallpaper.mp4" : "wallpaper.img");

        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
                .header("Referer", "https://www.douyin.com/")
                .build();
        Response resp = BG_CLIENT.newCall(req).execute();
        if (!resp.isSuccessful()) {
            resp.close();
            throw new Exception("服务器返回 " + resp.code());
        }
        ResponseBody body = resp.body();
        if (body == null) {
            resp.close();
            throw new Exception("响应为空");
        }
        InputStream is = body.byteStream();
        OutputStream os = new FileOutputStream(out);
        byte[] buf = new byte[256 * 1024];
        int len;
        long total = 0;
        try {
            while ((len = is.read(buf)) != -1) {
                os.write(buf, 0, len);
                total += len;
            }
            os.flush();
        } finally {
            try { os.close(); } catch (Exception ignored) {}
            try { is.close(); } catch (Exception ignored) {}
            resp.close();
        }
        if (total <= 0) {
            if (out.exists()) out.delete();
            throw new Exception("下载内容为空");
        }
        setWallpaper(c, video ? "video" : "image", out.getAbsolutePath());
        return out.getAbsolutePath();
    }

    // ---------------- 系统壁纸 ----------------

    /** 当前 App 背景里的静态图（已校正方向、按屏幕裁切），没有则返回 null */
    public static Bitmap currentSystemBitmap(Context c) {
        String[] cur = Backdrop.current(c);
        if (!"image".equals(cur[0]) || cur[1].isEmpty()) return null;
        WallpaperManager wm = WallpaperManager.getInstance(c);
        return decodeAndCrop(cur[1], wm.getDesiredMinimumWidth(), wm.getDesiredMinimumHeight());
    }

    /**
     * 把当前背景设为系统手机壁纸。
     * 静态图：直接写入桌面壁纸；动态视频：打开系统动态壁纸预览（小灵动态壁纸服务）。
     * @return 是否发起了设置
     */
    public static boolean applyToSystemWallpaper(Context c, boolean video) throws Exception {
        WallpaperManager wm = WallpaperManager.getInstance(c);
        if (video) {
            Intent i = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(c, VideoWallpaperService.class));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        }
        Bitmap b = currentSystemBitmap(c);
        if (b == null) throw new Exception("当前没有静态背景可设");
        Bitmap cover = Backdrop.coverCrop(b, wm.getDesiredMinimumWidth(), wm.getDesiredMinimumHeight());
        wm.setBitmap(cover);
        return true;
    }

    // ---------------- 图片解码 ----------------

    /** 解码图片并按 EXIF 方向校正；reqW/reqH 给 0 表示按原图解码 */
    public static Bitmap decodeImageFile(String path, int reqW, int reqH) {
        if (path == null || path.isEmpty()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int scale = 1;
        if (reqW > 0 && reqH > 0) {
            while (o.outWidth / scale > reqW * 2 || o.outHeight / scale > reqH * 2) scale *= 2;
        }
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = scale;
        Bitmap b = BitmapFactory.decodeFile(path, d);
        if (b == null) return null;
        int rotate = readExifRotation(path);
        if (rotate != 0) {
            Matrix m = new Matrix();
            m.postRotate(rotate);
            try {
                Bitmap fixed = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
                if (fixed != null && fixed != b) b.recycle();
                b = fixed;
            } catch (Exception ignored) {
            }
        }
        return b;
    }

    /** 解码后按目标尺寸居中裁切铺满（用于系统壁纸） */
    public static Bitmap decodeAndCrop(String path, int reqW, int reqH) {
        Bitmap b = decodeImageFile(path, reqW, reqH);
        if (b == null) return null;
        if (reqW > 0 && reqH > 0) {
            Bitmap cover = Backdrop.coverCrop(b, reqW, reqH);
            if (cover != null && cover != b) b.recycle();
            b = cover;
        }
        return b;
    }

    private static int readExifRotation(String path) {
        try {
            ExifInterface ex = new ExifInterface(path);
            int ori = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (ori) {
                case ExifInterface.ORIENTATION_ROTATE_90: return 90;
                case ExifInterface.ORIENTATION_ROTATE_180: return 180;
                case ExifInterface.ORIENTATION_ROTATE_270: return 270;
                default: return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }
}
