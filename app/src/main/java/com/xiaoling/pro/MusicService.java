package com.xiaoling.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;

/**
 * 后台音乐播放：ExoPlayer + 前台通知 + 进度广播。
 * 音频只走 AAC/MP3，不涉及 H.265，ExoPlayer 足够稳。
 */
public class MusicService extends Service {

    public static final String ACTION_STATE = "com.xiaoling.pro.MUSIC_STATE";
    public static final String CHANNEL_ID = "xlp_music";
    public static final int NOTIFY_ID = 1001;

    private ExoPlayer player;
    private String currentName = "";
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            broadcastState();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        player = new ExoPlayer.Builder(this).build();
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                broadcastState();
                updateNotification();
            }
        });
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (action == null) return START_NOT_STICKY;

        switch (action) {
            case "PLAY":
                String rid = intent.getStringExtra("rid");
                String name = intent.getStringExtra("name");
                if (name != null) currentName = name;
                startForegroundCompat();
                resolveAndPlay(rid);
                break;
            case "TOGGLE":
                if (player.isPlaying()) player.pause();
                else player.play();
                break;
            case "SEEK":
                player.seekTo(intent.getLongExtra("pos", 0));
                break;
            case "STOP":
                player.stop();
                stopForegroundCompat();
                stopSelf();
                return START_NOT_STICKY;
            default:
                break;
        }
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        return START_NOT_STICKY;
    }

    private void resolveAndPlay(final String rid) {
        new Thread(() -> {
            try {
                final String url = MusicApi.resolve(rid);
                handler.post(() -> {
                    player.setMediaItem(MediaItem.fromUri(url));
                    player.prepare();
                    player.play();
                    updateNotification();
                    broadcastState();
                });
            } catch (Exception e) {
                handler.post(() -> broadcastError("这首歌暂时拿不到播放地址"));
            }
        }).start();
    }

    private void broadcastState() {
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());
        i.putExtra("name", currentName);
        i.putExtra("playing", player != null && player.isPlaying());
        i.putExtra("pos", player == null ? 0L : player.getCurrentPosition());
        i.putExtra("dur", player == null ? 0L : Math.max(player.getDuration(), 0L));
        sendBroadcast(i);
    }

    private void broadcastError(String msg) {
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());
        i.putExtra("error", msg);
        sendBroadcast(i);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "音乐播放", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean playing = player != null && player.isPlaying();
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(currentName.isEmpty() ? "小灵 Pro" : currentName)
                .setContentText(playing ? "正在播放" : "已暂停")
                .setContentIntent(pi)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFY_ID, buildNotification());
        } catch (Exception ignored) {
        }
    }

    private void startForegroundCompat() {
        Notification n = buildNotification();
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK : 0;
        try {
            ServiceCompat.startForeground(this, NOTIFY_ID, n, type);
        } catch (Exception ignored) {
        }
    }

    private void stopForegroundCompat() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            player.release();
            player = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}