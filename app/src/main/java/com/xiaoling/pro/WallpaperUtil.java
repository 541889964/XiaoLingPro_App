
package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.ImageView;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.ui.PlayerView;

public class WallpaperUtil {
    private Context context;
    private SharedPreferences sp;
    private SimpleExoPlayer bgPlayer;

    public WallpaperUtil(Context context, PlayerView bgPlayerView, ImageView bgImage) {
        this.context = context;
        this.sp = context.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        
        // 判断当前是手机还是平板 (根据屏幕最小宽度判断)
        boolean isTablet = context.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        String prefix = isTablet ? "tablet_" : "phone_";

        String type = sp.getString(prefix + "type", "none");
        String path = sp.getString(prefix + "path", "");

        if (type.equals("image") && !path.isEmpty()) {
            bgPlayerView.setVisibility(android.view.View.GONE);
            bgImage.setVisibility(android.view.View.VISIBLE);
            bgImage.setImageURI(Uri.parse(path));
        } else if (type.equals("video") && !path.isEmpty()) {
            bgImage.setVisibility(android.view.View.GONE);
            bgPlayerView.setVisibility(android.view.View.VISIBLE);
            
            bgPlayer = new SimpleExoPlayer.Builder(context).build();
            bgPlayerView.setPlayer(bgPlayer);
            bgPlayer.setMediaItem(MediaItem.fromUri(path));
            bgPlayer.setRepeatMode(SimpleExoPlayer.REPEAT_MODE_ALL);
            bgPlayer.setVolume(0f); // 静音
            bgPlayer.prepare();
            bgPlayer.play();
        }
    }

    // 设置壁纸 (type: "image" / "video", path: 本地文件URI)
    public static void setWallpaper(Context context, String type, String path) {
        SharedPreferences sp = context.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        boolean isTablet = context.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        String prefix = isTablet ? "tablet_" : "phone_";
        
        sp.edit()
          .putString(prefix + "type", type)
          .putString(prefix + "path", path)
          .apply();
    }

    public void release() {
        if (bgPlayer != null) bgPlayer.release();
    }
}
