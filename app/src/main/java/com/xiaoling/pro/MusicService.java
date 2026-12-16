package com.xiaoling.pro;

import android.app.Notification;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.core.app.NotificationCompat;
import androidx.media.app.NotificationCompat.MediaStyle;

import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.DefaultMediaSourceFactory;
import com.google.android.exoplayer2.upstream.DefaultDataSource;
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
    /** 备用播放器：旋律接力时新曲从它起播，旧曲在 player 上淡出 */
    private ExoPlayer spare;
    private final List<String[]> queue = new ArrayList<>();
    private int index = 0;
    private int loopMode = LOOP_SEQUENCE;
    private float speed = 1f;
    private long sleepAt = 0L;
    /** 「播完这首就停」：下一首不该再自动接上 */
    private boolean stopAfterTrack = false;
    private String currentName = "";
    private String currentRid = "";
    private String currentSinger = "";

    private AudioManager audio;
    private AudioFocusRequest focusReq;
    private SmartGate gate;
    public static final String ACTION_SMART_PAUSE = "com.xiaoling.pro.SMART_PAUSE";
    private long lastSave = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSessionCompat session;
    private Bitmap coverBmp;
    private String coverRid = "";

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            broadcastState();
            syncSession();
            checkSleep();
            checkRecording();
            if (System.currentTimeMillis() - lastSave > 5000) {
                lastSave = System.currentTimeMillis();
                saveLast();
            }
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
        // 用 DefaultDataSource 包裹：http(s) 走上面的请求头，content:// / file:// 走默认本地通道
        DefaultDataSource.Factory dataSource = new DefaultDataSource.Factory(this, http);
        playerFactory = new PlayerFactory() {
            @Override
            public ExoPlayer create() {
                return new ExoPlayer.Builder(MusicService.this)
                        .setMediaSourceFactory(new DefaultMediaSourceFactory(dataSource))
                        .build();
            }
        };
        player = playerFactory.create();
        spare = playerFactory.create();
        player.addListener(listener);
        spare.addListener(listener);
        createChannel();
        initSession();
        initAudioFocus();

        gate = new SmartGate(this, new SmartGate.Host() {
            @Override
            public boolean playing() {
                return player != null && player.isPlaying();
            }

            @Override
            public void holdFor(String reason) {
                MusicService.this.holdFor(reason);
            }

            @Override
            public void release() {
                releaseGate();
            }
        });
        gate.attach();
    }

    private PlayerFactory playerFactory;

    private interface PlayerFactory {
        ExoPlayer create();
    }

    /** 两个播放器共用一套监听：非当前播放器的事件一律忽略，避免淡出时 UI 抖 */
    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            broadcastState();
            updateNotification();
        }

        @Override
        public void onPlaybackStateChanged(int state) {
            // 只认当前播放器播完：接力时旧曲淡出结束也会发 ENDED，不能当成切歌信号
            if (state == Player.STATE_ENDED && player != null
                    && player.getPlaybackState() == Player.STATE_ENDED) {
                if (stopAfterTrack) {
                    // 正好唱完：停在这里，不接下一首
                    stopAfterTrack = false;
                    sleepAt = 0;
                    player.setVolume(1f);
                    player.pause();
                    broadcastState();
                    updateNotification();
                    return;
                }
                handleEnded();
            }
        }

        @Override
        public void onPlayerError(com.google.android.exoplayer2.PlaybackException error) {
            String msg = error == null || error.getMessage() == null ? "" : error.getMessage();
            broadcastError("《" + currentName + "》播放出错：" + msg);
            if (queue.size() > 1) handler.postDelayed(MusicService.this::next, 800);
        }
    };

    private boolean smartPause() {
        return getSharedPreferences("app_prefs", MODE_PRIVATE).getBoolean("smart_pause", true);
    }

    /** 音频焦点 + 录音状态：别的应用真在放声音 / 在录音时才停，单纯切出去不停 */
    private void initAudioFocus() {
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setWillPauseWhenDucked(true)
                    .setOnAudioFocusChangeListener(this::onFocusChange)
                    .build();
        }
    }

    private void requestFocus() {
        if (audio == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusReq != null) {
                audio.requestAudioFocus(focusReq);
            } else {
                audio.requestAudioFocus(this::onFocusChange, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Exception ignored) {
        }
    }

    private void onFocusChange(int change) {
        if (gate != null) gate.onFocus(change);
    }

    /** 语音转文字、录音这类不抢焦点，交给 SmartGate 轮询判断 */
    private void checkRecording() {
        if (gate != null) gate.pollRecording();
    }

    /** 打断时淡出再停，比啪一下没声了体面得多 */
    private void holdFor(final String reason) {
        if (player == null) return;
        // 记下当前这首：淡出的这半秒里如果用户已经切歌，就别再替他按暂停了
        final String rid = currentRid;
        float from = player.getVolume();
        fadeVolume(player, from, 0f, 420);
        handler.postDelayed(() -> {
            try {
                if (player != null && rid != null && rid.equals(currentRid)) {
                    player.pause();
                }
                if (player != null) player.setVolume(1f);
            } catch (Exception ignored) {
            }
            broadcastState();
            updateNotification();
            Intent i = new Intent(ACTION_SMART_PAUSE);
            i.putExtra("reason", reason);
            sendBroadcast(i);
        }, 440);
    }

    private void releaseGate() {
        if (player == null) return;
        try {
            player.setVolume(0f);
            player.play();
            fadeVolume(player, 0f, 1f, 600);
        } catch (Exception ignored) {
        }
        broadcastState();
        updateNotification();
    }

    /** 系统级媒体会话：锁屏、通知、耳机线控、蓝牙全部走这里 */
    private void initSession() {
        try {
            session = new MediaSessionCompat(this, "XiaoLingPro");
            session.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
                    | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
            session.setCallback(new MediaSessionCompat.Callback() {
                @Override
                public void onPlay() {
                    if (player != null) { requestFocus(); player.play(); }
                    updateNotification();
                }

                @Override
                public void onPause() {
                    if (player != null) player.pause();
                    updateNotification();
                }

                @Override
                public void onSkipToNext() {
                    next();
                }

                @Override
                public void onSkipToPrevious() {
                    prev();
                }

                @Override
                public void onSeekTo(long pos) {
                    if (player != null) player.seekTo(pos);
                    updateNotification();
                }
            });
            session.setActive(true);
        } catch (Exception ignored) {
        }
    }

    private void syncSession() {
        if (session == null) return;
        long dur = player == null ? 0 : Math.max(player.getDuration(), 1);
        long pos = player == null ? 0 : player.getCurrentPosition();
        boolean playing = player != null && player.isPlaying();
        try {
            session.setMetadata(new MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE,
                            currentName.isEmpty() ? "小灵 Pro" : currentName)
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentSinger)
                    .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, dur)
                    .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, coverBmp)
                    .build());
            session.setPlaybackState(new PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE
                            | PlaybackStateCompat.ACTION_PLAY_PAUSE
                            | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                            | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackStateCompat.ACTION_SEEK_TO)
                    .setState(playing ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED,
                            pos, speed)
                    .build());
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 被系统回收后 START_STICKY 会带 null intent 回来：把上次的歌接上
        if (intent == null || intent.getAction() == null) {
            if (queue.isEmpty()) resumeLast();
            return START_STICKY;
        }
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
            case "PAUSE": {
                if (gate != null) gate.markUserPause();
                if (player != null && player.isPlaying()) player.pause();
                updateNotification();
                broadcastState();
                break;
            }
            case "TOGGLE":
                if (player != null) {
                    if (player.isPlaying()) {
                        if (gate != null) gate.markUserPause();
                        player.pause();
                    } else {
                        if (gate != null) gate.markUserPlay();
                        requestFocus();
                        player.play();
                    }
                }
                break;
            case "NEXT":
                next();
                break;
            case "PREV":
                prev();
                break;
            case "SEEK":
                if (player != null) player.seekTo(intent.getLongExtra("pos", 0));
                break;
            case "SPEED": {
                speed = intent.getFloatExtra("speed", 1f);
                if (player != null) player.setPlaybackParameters(new PlaybackParameters(speed));
                MusicStore.setFloat(this, "speed", speed);
                broadcastState();
                break;
            }
            case "LYRIC_LOCK": {
                LyricService.toggleLock(this);
                updateNotification();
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
                boolean after = intent.getBooleanExtra("afterTrack", false);
                if (after && minutes <= 0) {
                    stopAfterTrack = true;
                    sleepAt = 0;
                } else {
                    stopAfterTrack = false;
                    sleepAt = minutes <= 0 ? 0L : System.currentTimeMillis() + minutes * 60_000L;
                }
                broadcastState();
                break;
            }
            case "REQUEST_STATE":
                // 播放页进来时只回一次当前状态，不重新解析、不从头放
                broadcastState();
                break;
            case "STOP":
                if (player != null) player.stop();
                stopForeground(true);
                stopSelf();
                return START_NOT_STICKY;
            default:
                break;
        }

        handler.removeCallbacks(ticker);
        handler.post(ticker);
        return START_STICKY;
    }

    /** 任务被划掉、进程被回收后，接着上次那首放 */
    private void resumeLast() {
        try {
            android.content.SharedPreferences sp =
                    getSharedPreferences("play_last", MODE_PRIVATE);
            String raw = sp.getString("queue", "");
            if (raw.isEmpty()) return;
            if (!sp.getBoolean("resume", true)) return;
            queue.clear();
            for (String line : raw.split("\n")) {
                String[] p = line.split("\u0001", -1);
                if (p.length >= 3) queue.add(new String[]{p[0], p[1], p[2]});
            }
            if (queue.isEmpty()) return;
            index = Math.max(0, Math.min(sp.getInt("index", 0), queue.size() - 1));
            final long pos = sp.getLong("pos", 0);
            final boolean playing = sp.getBoolean("playing", true);
            startForegroundCompat();
            playIndex(index);
            if (pos > 1500) {
                handler.postDelayed(() -> {
                    if (player != null) player.seekTo(pos);
                    if (!playing) player.pause();
                }, 1500);
            } else if (!playing) {
                handler.postDelayed(() -> {
                    if (player != null) player.pause();
                }, 800);
            }
        } catch (Exception ignored) {
        }
    }

    /** 读取最近一次播放快照：[歌名, 歌手, 是否播放中]，供 AI 指令回显状态 */
    public static String[] snapshot(Context c) {
        SharedPreferences sp = c.getSharedPreferences("play_last", MODE_PRIVATE);
        String queue = sp.getString("queue", "");
        int idx = sp.getInt("index", 0);
        boolean playing = sp.getBoolean("playing", false);
        String name = "", singer = "";
        if (!queue.isEmpty()) {
            String[] lines = queue.split("\n");
            if (idx >= 0 && idx < lines.length) {
                String[] f = lines[idx].split("\u0001");
                if (f.length >= 2) {
                    name = f[1];
                    if (f.length >= 3) singer = f[2];
                }
            }
        }
        return new String[]{name, singer, playing ? "1" : "0"};
    }

    /** 当前曲目 rid（供 AI 收藏等动作）；无则返回空串 */
    public static String currentRid(Context c) {
        SharedPreferences sp = c.getSharedPreferences("play_last", MODE_PRIVATE);
        String queue = sp.getString("queue", "");
        int idx = sp.getInt("index", 0);
        if (queue.isEmpty()) return "";
        String[] lines = queue.split("\n");
        if (idx < 0 || idx >= lines.length) return "";
        String[] f = lines[idx].split("\u0001");
        return f.length >= 1 ? f[0] : "";
    }

    private void saveLast() {        try {
            StringBuilder sb = new StringBuilder();
            for (String[] q : queue) {
                sb.append(q[0]).append('\u0001').append(q[1]).append('\u0001')
                        .append(q[2]).append('\n');
            }
            getSharedPreferences("play_last", MODE_PRIVATE).edit()
                    .putString("queue", sb.toString())
                    .putInt("index", index)
                    .putLong("pos", player == null ? 0 : player.getCurrentPosition())
                    .putBoolean("playing", player != null && player.isPlaying())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 从最近任务划掉也别停：前台服务继续放，通知栏还能控制
        saveLast();
        super.onTaskRemoved(rootIntent);
    }

    /** 上一首进入播放的时间与时长，用于判断「跳过 / 听完」 */
    private long lastStartAt = 0;
    private String lastSettledRid = "";

    private void settleLast() {
        if (lastSettledRid.isEmpty() || lastStartAt <= 0) return;
        try {
            long pos = player == null ? 0 : Math.max(player.getCurrentPosition(), 0L);
            long dur = player == null ? 0 : Math.max(player.getDuration(), 0L);
            long elapsed = System.currentTimeMillis() - lastStartAt;
            boolean completed = dur > 0 && pos >= dur - 2500;
            // 40 秒内、或播不到三分之一就换走，算跳过
            boolean skipped = !completed && (elapsed < 40000 || (dur > 0 && pos < dur / 3));
            PlayLog.settle(this, lastSettledRid, skipped, completed);
        } catch (Exception ignored) {
        }
        lastStartAt = 0;
        lastSettledRid = "";
    }

    private void playIndex(final int i) {
        if (i < 0 || i >= queue.size()) return;
        settleLast();
        final String[] song = queue.get(i);
        currentName = song[1];
        currentRid = song[0];
        currentSinger = song[2];
        MusicStore.addHistory(this, song[0], song[1], song[2]);
        PlayLog.log(this, song[0], song[1], song[2]);
        MusicMemory.note(this, song[0], song[1]);
        lastSettledRid = song[0];
        lastStartAt = System.currentTimeMillis();
        loadCover(song[0]);
        // 当前这首和下一首的封面/歌词都先拉回来，切歌就不用等
        MusicMeta.prefetch(song[0], song[1], song[2]);
        if (queue.size() > 1) {
            int ni = i + 1;
            if (ni >= queue.size()) ni = 0;
            final String[] nextSong = queue.get(ni);
            handler.postDelayed(() -> MusicMeta.prefetch(nextSong[0], nextSong[1], nextSong[2]), 1200);
        }
        broadcastState();

        if (LocalMusic.isLocal(song[0])) {
            final String localUri = LocalMusic.localUri(song[0]);
            handler.post(() -> {
                if (player == null) return;
                playMedia(MediaItem.fromUri(localUri));
                updateNotification();
                broadcastState();
            });
            return;
        }

        new Thread(() -> {
            try {
                final String url = MusicApi.resolve(song[0], UserProfile.quality(MusicService.this));
                handler.post(() -> {
                    if (player == null) return;
                    playMedia(MediaItem.fromUri(url));
                    updateNotification();
                    broadcastState();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    // 解析失败不是用户想跳，别记成「跳过」去污染推荐算法
                    lastSettledRid = "";
                    lastStartAt = 0;
                    broadcastError("《" + song[1] + "》音源解析失败，已自动跳下一首");
                    if (queue.size() > 1) next();
                });
            }
        }).start();
    }

    // ==================== 旋律接力 ====================

    public static boolean relayOn(Context c) {
        return c.getSharedPreferences("app_prefs", MODE_PRIVATE).getBoolean("relay_on", true);
    }

    public static int relayMs(Context c) {
        return c.getSharedPreferences("app_prefs", MODE_PRIVATE).getInt("relay_ms", 4000);
    }

    public static void setRelayOn(Context c, boolean on) {
        c.getSharedPreferences("app_prefs", MODE_PRIVATE).edit().putBoolean("relay_on", on).apply();
    }

    public static void setRelayMs(Context c, int ms) {
        c.getSharedPreferences("app_prefs", MODE_PRIVATE).edit()
                .putInt("relay_ms", Math.max(2000, Math.min(10000, ms))).apply();
    }

    /**
     * 旋律接力：换歌不硬切。
     * 旧曲跳到尾部最后几秒继续放，音量逐渐压低；新曲在备用播放器上从 0 淡入。
     * 听感上就是上一首的尾句旋律托着下一首进来，而不是「啪」一下切断。
     */
    private void playMedia(MediaItem item) {
        boolean relay = relayOn(this) && spare != null && player.isPlaying()
                && player.getPlaybackState() == Player.STATE_READY
                && queue.size() > 1;

        if (!relay) {
            player.setPlaybackParameters(new PlaybackParameters(speed));
            player.setMediaItem(item);
            player.prepare();
            requestFocus();
            player.play();
            restoreVolume();
            return;
        }

        final ExoPlayer old = player;
        final ExoPlayer next = spare;
        spare = old;
        player = next;

        // 旧曲留最后一段做垫音：有进度就跳到最后 6 秒，没有就继续放着
        try {
            long dur = old.getDuration();
            if (dur > 80_000) old.seekTo(dur - 6000);
        } catch (Exception ignored) {
        }
        old.setVolume(0.5f);
        if (!old.isPlaying()) old.play();

        // 新曲淡入
        player.setVolume(0f);
        player.setPlaybackParameters(new PlaybackParameters(speed));
        player.setMediaItem(item);
        player.prepare();
        requestFocus();
        player.play();

        final int ms = Math.max(1500, relayMs(this));
        fadeVolume(next, 0f, 1f, Math.min(1200, ms));
        fadeVolume(old, 0.5f, 0f, ms);
        handler.postDelayed(() -> {
            if (old != player) {
                try {
                    old.stop();
                    old.clearMediaItems();
                    old.setVolume(1f);
                } catch (Exception ignored) {
                }
            }
        }, ms + 120);
    }

    private void fadeVolume(final ExoPlayer p, float from, float to, int ms) {
        if (p == null) return;
        final int steps = 20;
        final long stepMs = Math.max(16, ms / steps);
        for (int i = 0; i <= steps; i++) {
            final float v = from + (to - from) * i / (float) steps;
            handler.postDelayed(() -> {
                try {
                    p.setVolume(Math.max(0f, Math.min(1f, v)));
                } catch (Exception ignored) {
                }
            }, stepMs * i);
        }
    }

    private void restoreVolume() {
        if (player != null) player.setVolume(1f);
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
            if (queue.size() == 1) {
                playIndex(index);
                return;
            }
            int n;
            do {
                n = new Random().nextInt(queue.size());
            } while (n == index);
            index = n;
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

    private static final long FADE_MS = 30000;

    private void checkSleep() {
        if (sleepAt <= 0 || player == null) return;
        long left = sleepAt - System.currentTimeMillis();
        if (left <= 0) {
            sleepAt = 0;
            player.setVolume(1f);
            player.pause();
            broadcastState();
            updateNotification();
            return;
        }
        // 最后 30 秒把音量线性收下去，别一刀切断
        if (left <= FADE_MS) {
            // 线性听着像"突然没声"，平方曲线才像自然睡过去
            float k = Math.max(0f, Math.min(1f, left / (float) FADE_MS));
            player.setVolume(k * k);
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
        i.putExtra("stopAfter", stopAfterTrack);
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
                CHANNEL_ID, "音乐播放", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    private PendingIntent serviceIntent(String action, int code) {
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 抓专辑封面给通知和大图用 */
    private void loadCover(final String rid) {
        if (rid == null || rid.equals(coverRid)) return;
        coverRid = rid;
        if (coverBmp != null) {
            coverBmp.recycle();
            coverBmp = null;
        }
        new Thread(() -> {
            Bitmap b = null;
            java.net.HttpURLConnection c = null;
            try {
                String u = MusicApi.cover(rid);
                if (u != null && !u.isEmpty()) {
                    c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    c.setRequestProperty("User-Agent", MusicApi.UA);
                    if (c.getResponseCode() == 200) {
                        b = BitmapFactory.decodeStream(c.getInputStream());
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
            final Bitmap fb = b;
            handler.post(() -> {
                if (rid.equals(coverRid)) {
                    coverBmp = fb;
                    updateNotification();
                    syncSession();
                }
            });
        }).start();
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MusicPlayerActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean playing = player != null && player.isPlaying();
        boolean lyricLocked = LyricService.isLocked(this);
        long dur = player == null ? 0 : Math.max(player.getDuration(), 0L);
        long pos = player == null ? 0 : Math.max(player.getCurrentPosition(), 0L);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(currentName.isEmpty() ? "小灵 Pro" : currentName)
                .setContentText(currentSinger.isEmpty() ? "小灵 Pro 音乐" : currentSinger)
                .setSubText((index + 1) + " / " + Math.max(queue.size(), 1)
                        + (speed != 1f ? " · " + speed + "x" : "")
                        + (sleepAt > 0 ? " · 定时 " + Math.max(0, (sleepAt - System.currentTimeMillis()) / 60000) + " 分" : ""))
                .setContentIntent(pi)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setShowWhen(false)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setColor(0xFFFFB387)
                .addAction(0, "上一首", serviceIntent("PREV", 11))
                .addAction(0, playing ? "暂停" : "播放", serviceIntent("TOGGLE", 12))
                .addAction(0, "下一首", serviceIntent("NEXT", 13));

        if (coverBmp != null) b.setLargeIcon(coverBmp);
        if (dur > 0) b.setProgress(1000, (int) (pos * 1000 / dur), false);

        // 歌词锁定时给一个解锁入口，不然锁定后点不到悬浮窗
        b.addAction(0, lyricLocked ? "解锁歌词" : "锁定歌词", serviceIntent("LYRIC_LOCK", 14));

        if (session != null) {
            b.setStyle(new MediaStyle()
                    .setMediaSession(session.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2));
        } else {
            b.setStyle(new MediaStyle().setShowActionsInCompactView(0, 1, 2));
        }
        return b.build();
    }

    private boolean foreground = false;

    private void updateNotification() {
        try {
            Notification n = buildNotification();
            // 只要是我们在放歌，就确保是前台服务通知，否则系统会把后台服务掐掉、通知也跟着没了
            if (!foreground && player != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(NOTIFY_ID, n);
                }
                foreground = true;
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFY_ID, n);
        } catch (Exception ignored) {
        }
    }

    private void startForegroundCompat() {
        Notification n = buildNotification();
        foreground = true;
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
        if (gate != null) {
            gate.detach();
            gate = null;
        }
        // 释放音频焦点，避免后台还占着媒体通道
        try {
            if (audio != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusReq != null) {
                    audio.abandonAudioFocusRequest(focusReq);
                } else {
                    audio.abandonAudioFocus(this::onFocusChange);
                }
            }
        } catch (Exception ignored) {
        }
        if (session != null) {
            try {
                session.setActive(false);
                session.release();
            } catch (Exception ignored) {
            }
            session = null;
        }
        if (coverBmp != null) {
            coverBmp.recycle();
            coverBmp = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        if (spare != null) {
            spare.release();
            spare = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}