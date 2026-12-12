package com.xiaoling.pro;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * 桌面悬浮歌词条。
 * 关键点：必须已经授予悬浮窗权限才能 addView，否则会抛 BadTokenException 直接崩进程。
 */
public class LyricService extends Service {

    private WindowManager wm;
    private TextView lyricView;
    private BroadcastReceiver receiver;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!canOverlay(this)) {
            stopSelf();
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) {
            stopSelf();
            return;
        }

        lyricView = new TextView(this);
        lyricView.setText("🎵 小灵 Pro");
        lyricView.setTextColor(Color.WHITE);
        lyricView.setTextSize(15);
        lyricView.setShadowLayer(6f, 0f, 0f, Color.BLACK);
        lyricView.setPadding(28, 14, 28, 14);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type, flags, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = 180;

        try {
            wm.addView(lyricView, params);
        } catch (Exception e) {
            stopSelf();
            return;
        }

        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (lyricView == null) return;
                String name = intent.getStringExtra("name");
                boolean playing = intent.getBooleanExtra("playing", false);
                if (name != null) {
                    lyricView.setText((playing ? "🎵 " : "⏸ ") + name);
                }
            }
        };
        IntentFilter filter = new IntentFilter(MusicService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
    }

    public static boolean canOverlay(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
            receiver = null;
        }
        if (lyricView != null && wm != null) {
            try {
                wm.removeView(lyricView);
            } catch (Exception ignored) {
            }
            lyricView = null;
        }
    }
}