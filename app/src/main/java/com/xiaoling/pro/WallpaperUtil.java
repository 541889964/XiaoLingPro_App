package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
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
                bgImage.setImageURI(toUri(path));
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
            // 无壁纸：两层都藏起来，避免重置后旧图/旧视频还留在屏上
            bgPlayerView.setVisibility(View.GONE);
            bgImage.setVisibility(View.GONE);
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

    /**
     * 把相册里的图/视频复制到私有目录再记下来，避免 URI 授权过期导致重启后背景丢失。
     */
    public static boolean importMedia(Context c, Uri uri, boolean video) {
        File dir = new File(c.getFilesDir(), "bg");
        if (!dir.exists() && !dir.mkdirs()) return false;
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
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("建目录失败");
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
        if (total <= 0) throw new Exception("下载内容为空");
        setWallpaper(c, video ? "video" : "image", out.getAbsolutePath());
        return out.getAbsolutePath();
    }
}