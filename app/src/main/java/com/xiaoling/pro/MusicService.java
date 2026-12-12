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

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.DefaultMediaSourceFactory;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 音乐播放内核：队列 / 循环模式 / 倍速 / 定时关闭 / 通知栏三键控制。
 */
public class MusicService extends Service {

    public static final String ACTION_STATE = "com.xiaoling.pro.MUSIC_STATE";
    public static final String CHANNEL_ID = "xlp_music";
    public static final int NOTIFY_ID = 1001;

    public static final int LOOP_SEQUENCE = 0;
    public static final int LOOP_SINGLE = 1;
    public static final int LOOP_SHUFFLE = 2;

    private ExoPlayer player;
    private final List<String[]> queue = new ArrayList<>();
    private int index = 0;
    private int loopMode = LOOP_SEQUENCE;
    private float speed = 1f;
    private long sleepAt = 0L;
    private String currentName = "";
    private String currentRid = "";
    private String currentSinger = "";

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            broadcastState();
            checkSleep();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        loopMode = MusicStore.getInt(this, "loop", LOOP_SEQUENCE);
        speed = MusicStore.getFloat(this, "speed", 1f);

        // 酷我的直链需要移动端 UA + Referer，否则 302 或 403
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(
                        java.util.Collections.singletonMap("Referer", "https://www.kuwo.cn/"));
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(http))
                .build();
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                broadcastState();
                updateNotification();
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    handleEnded();
                }
            }
        });
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        String action = intent.getAction();

        switch (action) {
            case "PLAY_QUEUE": {
                ArrayList<String> raw = intent.getStringArrayListExtra("queue");
                int start = intent.getIntExtra("index", 0);
                queue.clear();
                if (raw != null) {
                    for (String line : raw) {
                        String[] p = line.split("\u0001", -1);
                        if (p.length >= 3) queue.add(new String[]{p[0], p[1], p[2]});
                    }
                }
                index = Math.max(0, Math.min(start, Math.max(queue.size() - 1, 0)));
                startForegroundCompat();
                if (!queue.isEmpty()) playIndex(index);
                break;
            }
            case "PLAY": {
                String rid = intent.getStringExtra("rid");
                String name = intent.getStringExtra("name");
                String singer = intent.getStringExtra("singer");
                if (rid != null) {
                    boolean found = false;
                    for (int i = 0; i < queue.size(); i++) {
                        if (queue.get(i)[0].equals(rid)) {
                            index = i;
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        queue.clear();
                        queue.add(new String[]{rid, name == null ? "" : name, singer == null ? "" : singer});
                        index = 0;
                    }
                    startForegroundCompat();
                    playIndex(index);
                }
                break;
            }
            case "TOGGLE":
                if (player.isPlaying()) player.pause();
                else player.play();
                break;
            case "NEXT":
                next();
                break;
            case "PREV":
                prev();
                break;
            case "SEEK":
                player.seekTo(intent.getLongExtra("pos", 0));
                break;
            case "SPEED": {
                speed = intent.getFloatExtra("speed", 1f);
                player.setPlaybackParameters(new PlaybackParameters(speed));
                MusicStore.setFloat(this, "speed", speed);
                broadcastState();
                break;
            }
            case "LOOP":
                loopMode = (loopMode + 1) % 3;
                MusicStore.setInt(this, "loop", loopMode);
                broadcastState();
                updateNotification();
                break;
            case "SLEEP": {
                int minutes = intent.getIntExtra("minutes", 0);
                sleepAt = minutes <= 0 ? 0L : System.currentTimeMillis() + minutes * 60_000L;
                broadcastState();
                break;
            }
            case "STOP":
                player.stop();
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            default:
                break;
        }

        handler.removeCallbacks(ticker);
        handler.post(ticker);
        return START_NOT_STICKY;
    }

    private void playIndex(final int i) {
        if (i < 0 || i >= queue.size()) return;
        final String[] song = queue.get(i);
        currentName = song[1];
        currentRid = song[0];
        currentSinger = song[2];
        MusicStore.addHistory(this, song[0], song[1], song[2]);
        broadcastState();

        new Thread(() -> {
            try {
                final String url = MusicApi.resolve(song[0], UserProfile.quality(MusicService.this));
                handler.post(() -> {
                    player.setPlaybackParameters(new PlaybackParameters(speed));
                    player.setMediaItem(MediaItem.fromUri(url));
                    player.prepare();
                    player.play();
                    updateNotification();
                    broadcastState();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    broadcastError("《" + song[1] + "》音源解析失败，已自动跳下一首");
                    if (queue.size() > 1) next();
                });
            }
        }).start();
    }

    private void handleEnded() {
        if (loopMode == LOOP_SINGLE) {
            playIndex(index);
        } else {
            next();
        }
    }

    private void next() {
        if (queue.isEmpty()) return;
        if (loopMode == LOOP_SHUFFLE) {
            index = new Random().nextInt(queue.size());
        } else {
            index = index + 1;
            if (index >= queue.size()) index = 0;
        }
        playIndex(index);
    }

    private void prev() {
        if (queue.isEmpty()) return;
        index = index - 1;
        if (index < 0) index = queue.size() - 1;
        playIndex(index);
    }

    private void checkSleep() {
        if (sleepAt > 0 && System.currentTimeMillis() >= sleepAt) {
            sleepAt = 0;
            if (player != null) player.pause();
            broadcastState();
        }
    }

    private void broadcastState() {
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());
        i.putExtra("name", currentName);
        i.putExtra("rid", currentRid);
        i.putExtra("singer", currentSinger);
        i.putExtra("playing", player != null && player.isPlaying());
        i.putExtra("pos", player == null ? 0L : player.getCurrentPosition());
        i.putExtra("dur", player == null ? 0L : Math.max(player.getDuration(), 0L));
        i.putExtra("index", index);
        i.putExtra("size", queue.size());
        i.putExtra("loop", loopMode);
        i.putExtra("speed", speed);
        i.putExtra("sleepAt", sleepAt);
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

    private PendingIntent serviceIntent(String action, int code) {
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MusicPlayerActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean playing = player != null && player.isPlaying();
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(currentName.isEmpty() ? "小灵 Pro" : currentName)
                .setContentText((playing ? "正在播放" : "已暂停")
                        + " · " + (index + 1) + "/" + Math.max(queue.size(), 1))
                .setContentIntent(pi)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, "上一首", serviceIntent("PREV", 11))
                .addAction(0, playing ? "暂停" : "播放", serviceIntent("TOGGLE", 12))
                .addAction(0, "下一首", serviceIntent("NEXT", 13))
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
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFY_ID, n);
            }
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