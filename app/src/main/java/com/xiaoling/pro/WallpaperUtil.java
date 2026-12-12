package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.view.View;
import android.widget.ImageView;

import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.ui.PlayerView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 背景壁纸。选完直接把文件复制进应用私有目录，退出、杀进程、重启都不会丢。
 */
public class WallpaperUtil {

    private final SharedPreferences sp;
    private SimpleExoPlayer bgPlayer;

    public WallpaperUtil(Context context, PlayerView bgPlayerView, ImageView bgImage) {
        sp = context.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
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
            bgPlayer = new SimpleExoPlayer.Builder(context).build();
            bgPlayerView.setPlayer(bgPlayer);
            bgPlayer.setMediaItem(MediaItem.fromUri(toUri(path)));
            bgPlayer.setRepeatMode(SimpleExoPlayer.REPEAT_MODE_ALL);
            bgPlayer.setVolume(0f);
            bgPlayer.prepare();
            bgPlayer.play();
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
        if (bgPlayer != null) {
            bgPlayer.release();
            bgPlayer = null;
        }
    }
}