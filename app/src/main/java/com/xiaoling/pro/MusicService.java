package com.xiaoling.pro;

import android.app.Notification;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.AlarmManager;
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

    // ── 切歌防抖与接力状态 ──
    /** 每次换歌自增：慢速解析回来的旧结果凭它作废，连点切歌不会播错曲 */
    private int gen = 0;
    /** 曲尾接力：armed=本次曲目已经触发过；inFlight=下一首正在解析中 */
    private boolean handoffArmed = false;
    private boolean handoffInFlight = false;
    private int handoffSerial = 0;
    /** 当前曲目是否已换线重试过一次 */
    private boolean retriedCurrent = false;
    private long retryFrom = 0;
    /** 连续出错次数：超过队列长度就停，不再无限跳 */
    private int failStreak = 0;
    /** 换歌解析途中：按钮先当作「在播」，别让图标闪回播放键 */
    private boolean pendingPlay = false;
    /** 播放页正拖着进度条：先别接力切歌，不然刚拖到结尾就把歌换掉了 */
    private boolean dragHold = false;
    private long dragHoldAt = 0;
    /** 直链缓存 rid -> [url, 取得时间]，曲尾接力靠它零等待 */
    private final java.util.LinkedHashMap<String, String[]> urlCache =
            new java.util.LinkedHashMap<String, String[]>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, String[]> e) {
                    return size() > 12;
                }
            };
    private static final long URL_TTL = 8 * 60_000L;
    /** 每个播放器当前的渐变任务：新的会顶掉旧的，不会残留半截音量 */
    private final java.util.HashMap<ExoPlayer, Runnable> fadeTasks = new java.util.HashMap<>();
    private final List<String[]> queue = new ArrayList<>();
    private int index = 0;
    private int loopMode = LOOP_SEQUENCE;
    private float speed = 1f;
    private long sleepAt = 0L;
    /** 「播完这首就停」：下一首不该再自动接上 */
    private boolean stopAfterTrack = false;
    private String currentName = "";
    private String currentRid = "";

    /** 服务是否活着（切音质时界面据此决定要不要通知它重载当前曲，避免把服务误拉起） */
    public static volatile boolean alive = false;
    /** 服务存活时的实时播放状态，避免快照读到停更的本地缓存 */
    public static volatile boolean livePlaying = false;
    /** 软件内播放音量（0-1），只作用在 ExoPlayer，不碰系统音量 */
    private static volatile float appVol = 1f;
    private static volatile MusicService inst = null;
    public static final String ACTION_APP_VOLUME = "com.xiaoling.pro.APP_VOLUME";

    public static float appVolume(Context c) {
        if (c == null) return appVol;
        float v = c.getSharedPreferences("app_prefs", MODE_PRIVATE).getFloat("app_vol", 1f);
        return Math.max(0f, Math.min(1f, v));
    }

    /** 调软件内歌曲音量：改 ExoPlayer 的音量，不动系统音量条 */
    public static void setAppVolume(Context c, float v) {
        v = Math.max(0f, Math.min(1f, v));
        if (c != null) {
            c.getSharedPreferences("app_prefs", MODE_PRIVATE).edit().putFloat("app_vol", v).apply();
        }
        appVol = v;
        final float target = v;
        MusicService s = inst;
        if (s != null) {
            // ExoPlayer 必须在创建它的主线程访问，AI 动作在后台线程调用时直接 setVolume
            // 会抛 IllegalStateException（Player is accessed on the wrong thread）。
            s.handler.post(() -> {
                if (inst == s) s.applyAppVolume(target);
            });
        }
    }

    private void applyAppVolume(float v) {
        float old = Math.max(0.01f, appVolBefore);
        appVolBefore = v;
        try {
            if (player != null && !fadeTasks.containsKey(player)) {
                float base = player.getVolume() / old;
                if (Float.isNaN(base) || Float.isInfinite(base)) base = 1f;
                player.setVolume(clamp01(base * v));
            }
        } catch (Exception ignored) {
        }
        broadcastState();
    }

    private float appVolBefore = 1f;
    private String currentSinger = "";

    private AudioManager audio;
    private AudioFocusRequest focusReq;
    private SmartGate gate;
    public static final String ACTION_SMART_PAUSE = "com.xiaoling.pro.SMART_PAUSE";
    private long lastSave = 0;
    /** 智能暂停淡出后延迟 440ms 才真正 pause：用序号+引用保证恢复/手动播放能取消它 */
    private int gateHoldSeq = 0;
    private Runnable pendingGatePause;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSessionCompat session;
    private Bitmap coverBmp;
    private String coverRid = "";

    private final Runnable ticker = new Runnable() {
        private int n = 0;

        @Override
        public void run() {
            n++;
            // 每拍都广播（170ms）：歌词换句、逐字染色、灵动岛进度都吃这个时间，500ms 一档会慢半拍
            checkHandoff();
            checkSleep();
            broadcastState();
            if (n % 3 == 0) {
                syncSession();
                checkRecording();
                if (System.currentTimeMillis() - lastSave > 5000) {
                    lastSave = System.currentTimeMillis();
                    saveLast();
                }
            }
            handler.postDelayed(this, 170);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        alive = true;
        inst = this;
        appVol = appVolume(this);
        appVolBefore = appVol;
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
        player.addListener(makeListener(player));
        spare.addListener(makeListener(spare));
        createChannel();
        initSession();
        initAudioFocus();

        gate = new SmartGate(this, new SmartGate.Host() {
            @Override
            public boolean playing() {
                // 缓冲中（isPlaying=false 但 playWhenReady=true）也算正在播放：
                // 否则别的应用抢焦点/开始录音时刚好在缓冲，会被漏掉不暂停
                if (player == null) return false;
                int st = player.getPlaybackState();
                return player.isPlaying()
                        || (player.getPlayWhenReady() && st != Player.STATE_IDLE && st != Player.STATE_ENDED);
            }

            @Override
            public void holdFor(String reason) {
                MusicService.this.holdFor(reason);
            }

            @Override
            public void release() {
                releaseGate();
            }

            @Override
            public void duck(boolean duck) {
                if (player == null) return;
                try {
                    float from = player.getVolume();
                    fadeTo(player, from, duck ? 0.22f : 1f, duck ? 180 : 260, true);
                } catch (Exception ignored) {
                }
            }
        });
        gate.attach();
    }

    private PlayerFactory playerFactory;

    private interface PlayerFactory {
        ExoPlayer create();
    }

    /**
     * 每个播放器各挂一份监听：事件带着「我是谁」。
     * 以前两台机器共用一个 listener，备用机淡出结束 / 报错也会被当成当前曲目的事件——
     * 这是「听着听着突然跳歌」「连点切歌乱套」的根源之一。
     */
    private Player.Listener makeListener(final ExoPlayer p) {
        return new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (p != player) return;
                broadcastState();
                updateNotification();
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (p != player) return;
                if (state == Player.STATE_READY) {
                    failStreak = 0;
                } else if (state == Player.STATE_ENDED) {
                    onCurrentEnded();
                }
            }

            @Override
            public void onPlayerError(com.google.android.exoplayer2.PlaybackException error) {
                if (p != player) return;
                onCurrentError(error);
            }
        };
    }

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
                    // 闪避由 SmartGate 自己控制（降到 22% 再恢复），不让系统把 CAN_DUCK 直接变成暂停
                    .setWillPauseWhenDucked(false)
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

    /** 取消还没落地的智能暂停（恢复播放/用户手动播放/切歌时调用） */
    private void cancelGateHold() {
        gateHoldSeq++;
        if (pendingGatePause != null) {
            handler.removeCallbacks(pendingGatePause);
            pendingGatePause = null;
        }
    }

    /** 打断时淡出再停，比啪一下没声了体面得多 */
    private void holdFor(final String reason) {
        if (player == null) return;
        cancelGateHold();
        final int mySeq = gateHoldSeq;
        // 记下是哪一个播放器、哪一首：淡出的这半秒里如果用户已经切歌，就别再替他按暂停了
        final ExoPlayer cur = player;
        final String rid = currentRid;
        float from = 1f;
        try {
            from = clamp01(cur.getVolume() / Math.max(0.01f, appVol));
        } catch (Exception ignored) {
        }
        fadeTo(cur, from, 0f, 420, false);
        pendingGatePause = () -> {
            pendingGatePause = null;
            if (mySeq != gateHoldSeq) return;      // 淡出期间已经恢复/用户接管，这次暂停作废
            try {
                if (cur == player) {
                    if (rid != null && rid.equals(currentRid)) cur.pause();
                    cur.setVolume(appVol);
                }
            } catch (Exception ignored) {
            }
            broadcastState();
            updateNotification();
            Intent i = new Intent(ACTION_SMART_PAUSE);
            i.putExtra("reason", reason);
            sendBroadcast(i);
        };
        handler.postDelayed(pendingGatePause, 440);
    }

    private void releaseGate() {
        cancelGateHold();
        if (player == null) return;
        try {
            // 被智能暂停卡在 idle / ended 时直接 play() 不会出声，按实际状态恢复
            int st = player.getPlaybackState();
            if (st == Player.STATE_IDLE) {
                startTrack(index, 0, WHY_AUTO);
                return;
            }
            requestFocus();
            if (st == Player.STATE_ENDED) {
                player.seekTo(0);
                rearmHandoff();
            }
            player.setVolume(0f);
            player.play();
            fadeTo(player, 0f, 1f, 600, true);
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
                    cancelGateHold();
                    if (gate != null) gate.markUserPlay();
                    if (player != null) {
                        requestFocus();
                        if (player.getPlaybackState() == Player.STATE_ENDED) {
                            stopAfterTrack = false;
                            player.seekTo(0);
                            rearmHandoff();
                        }
                        player.play();
                    }
                    updateNotification();
                    broadcastState();
                }

                @Override
                public void onPause() {
                    cancelGateHold();
                    if (gate != null) gate.markUserPause();
                    if (player != null) player.pause();
                    updateNotification();
                    broadcastState();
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

    private String metaKey = "";

    private void syncSession() {
        if (session == null) return;
        long dur = player == null ? 0 : Math.max(player.getDuration(), 1);
        long pos = player == null ? 0 : player.getCurrentPosition();
        boolean playing = player != null && player.isPlaying();
        try {
            // 元数据里带着封面位图，每 500ms 重发一次既费电又走 Binder：变了才发
            String key = currentName + "|" + currentSinger + "|" + coverRid
                    + "|" + (coverBmp != null);
            if (!key.equals(metaKey)) {
                metaKey = key;
                session.setMetadata(new MediaMetadataCompat.Builder()
                        .putString(MediaMetadataCompat.METADATA_KEY_TITLE,
                                currentName.isEmpty() ? "小灵 Pro" : currentName)
                        .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentSinger)
                        .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, dur)
                        .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, coverBmp)
                        .build());
            }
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
            // 被系统回收后回来也必须把节奏跑起来：否则接力、广播、定时全都停摆
            handler.removeCallbacks(ticker);
            handler.post(ticker);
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
                cancelGateHold();
                if (gate != null) gate.markUserPause();
                pendingPlay = false;
                if (player != null && player.isPlaying()) player.pause();
                saveLast();
                updateNotification();
                broadcastState();
                break;
            }
            case "TOGGLE":
                if (player != null) {
                    if (player.isPlaying()) {
                        if (gate != null) gate.markUserPause();
                        pendingPlay = false;
                        player.pause();
                    } else {
                        cancelGateHold();
                        if (gate != null) gate.markUserPlay();
                        requestFocus();
                        if (player.getPlaybackState() == Player.STATE_ENDED) {
                            // 停在结尾（比如「播完这首就停」）：从头再来，而不是按钮像没反应
                            stopAfterTrack = false;
                            player.seekTo(0);
                            rearmHandoff();
                        }
                        player.play();
                    }
                    saveLast();
                }
                break;
            case "RESTART":
                // 先挂上前台通知，再恢复播放，避免后台启动服务超时被系统判死
                startForegroundCompat();
                if (queue.isEmpty()) resumeLast();
                saveLast();
                break;
            case "RESUME":
                if (player != null && !player.isPlaying()) {
                    cancelGateHold();
                    if (gate != null) gate.markUserPlay();
                    requestFocus();
                    if (player.getPlaybackState() == Player.STATE_ENDED) {
                        stopAfterTrack = false;
                        player.seekTo(0);
                        rearmHandoff();
                    }
                    player.play();
                }
                saveLast();
                break;
            case "NEXT":
                next();
                break;
            case "PREV":
                prev();
                break;
            case "SEEK":
                dragHold = false;
                if (player != null) {
                    player.seekTo(intent.getLongExtra("pos", 0));
                    // 拖回中间之后，曲尾接力要重新武装一次
                    rearmHandoff();
                }
                break;
            case "DRAG_HOLD":
                dragHold = intent.getBooleanExtra("on", false);
                dragHoldAt = System.currentTimeMillis();
                break;
            case "SPEED": {
                speed = intent.getFloatExtra("speed", 1f);
                if (player != null) player.setPlaybackParameters(new PlaybackParameters(speed));
                MusicStore.setFloat(this, "speed", speed);
                broadcastState();
                break;
            }
            case "QUALITY": {
                // 音质档位切换：直链缓存按「rid@音质」分桶，当前曲要用新档位重新解析，
                // 从当前位置无缝接上（暂停状态保持暂停），在线解析期间旧曲不中断
                if (player == null || currentRid == null || currentRid.isEmpty()
                        || queue.isEmpty() || LocalMusic.isLocal(currentRid)) break;
                final String rid = currentRid;
                final int myGen = ++gen;          // 作废在途的旧档位解析
                handoffSerial++;
                handoffInFlight = false;
                final boolean wasPlaying = player.isPlaying();
                final long pos = Math.max(0, player.getCurrentPosition());
                pendingPlay = wasPlaying;
                dropUrl(rid);
                new Thread(() -> {
                    String u = null;
                    try {
                        u = MusicApi.resolve(rid, UserProfile.quality(MusicService.this));
                    } catch (Exception ignored) {
                    }
                    final String url = u;
                    handler.post(() -> {
                        if (myGen != gen) return;
                        if (url == null) {
                            pendingPlay = false;
                            broadcastError("《" + currentName + "》新音质解析失败，先保持原样播放");
                            broadcastState();
                            return;
                        }
                        putUrl(rid, url);
                        playResolved(url, myGen, pos, false);
                    });
                }).start();
                break;
            }
            case "LYRIC_LOCK": {
                LyricService.toggleLock(this);
                updateNotification();
                break;
            }
            case "LYRIC_REFRESH_NOTIFY": {
                updateNotification();
                break;
            }
            case "LOOP":
                loopMode = (loopMode + 1) % 3;
                MusicStore.setInt(this, "loop", loopMode);
                broadcastState();
                updateNotification();
                break;
            case "LOOP_SET": {
                int m = intent.getIntExtra("mode", 0);
                loopMode = ((m % 3) + 3) % 3;
                MusicStore.setInt(this, "loop", loopMode);
                broadcastState();
                updateNotification();
                break;
            }
            case "SEEK_REL": {
                long delta = intent.getLongExtra("delta", 0);
                if (player != null) {
                    long dur = 0;
                    try { dur = player.getDuration(); } catch (Exception ignored) {}
                    long target = Math.max(0, player.getCurrentPosition() + delta);
                    if (dur > 0) target = Math.min(dur - 250, target);
                    player.seekTo(Math.max(0, target));
                    rearmHandoff();
                }
                break;
            }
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
            case "APP_VOLUME": {
                float v = intent.getFloatExtra("value", appVolume(this));
                appVol = Math.max(0f, Math.min(1f, v));
                appVolBefore = appVol;
                getSharedPreferences("app_prefs", MODE_PRIVATE).edit().putFloat("app_vol", appVol).apply();
                if (player != null && !fadeTasks.containsKey(player)) {
                    try { player.setVolume(appVol); } catch (Exception ignored) {}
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
            // 起播前就定到上次的位置，不再「从头响 1.5 秒再跳」
            startTrack(index, pos, WHY_USER);
            if (!playing) {
                handler.postDelayed(() -> {
                    if (player != null) player.pause();
                }, 900);
            }
        } catch (Exception ignored) {
        }
    }

    /** 读取最近一次播放快照：[歌名, 歌手, 是否播放中]，供 AI 指令回显状态 */
    public static String[] snapshot(Context c) {
        SharedPreferences sp = c.getSharedPreferences("play_last", MODE_PRIVATE);
        String queue = sp.getString("queue", "");
        int idx = sp.getInt("index", 0);
        boolean playing = alive ? livePlaying : sp.getBoolean("playing", false);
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
        // 从最近任务划掉也别停：前台服务继续放，通知栏还能控制；
        // 同时挂一个闹钟，万一进程被系统杀掉，1.5 秒后把服务拉回来接着放
        saveLast();
        try {
            Intent i = new Intent(this, MusicService.class);
            i.setAction("RESTART");
            int flag = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flag |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi;
            if (Build.VERSION.SDK_INT >= 26) {
                pi = PendingIntent.getForegroundService(this, 0, i, flag);
            } else {
                pi = PendingIntent.getService(this, 0, i, flag);
            }
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) {
                long at = System.currentTimeMillis() + 1500;
                if (Build.VERSION.SDK_INT >= 23) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, at, pi);
                }
            }
        } catch (Exception ignored) {
        }
        super.onTaskRemoved(rootIntent);
    }

    /** 上一首进入播放的时间与时长，用于判断「跳过 / 听完」 */
    private long lastStartAt = 0;
    private String lastSettledRid = "";

    /** natural=true：曲尾接力触发的换歌——上一首算「听完」，不能记成跳过污染推荐 */
    private void settleLast(boolean natural) {
        if (lastSettledRid.isEmpty() || lastStartAt <= 0) return;
        try {
            long pos = player == null ? 0 : Math.max(player.getCurrentPosition(), 0L);
            long dur = player == null ? 0 : Math.max(player.getDuration(), 0L);
            long elapsed = System.currentTimeMillis() - lastStartAt;
            boolean completed = natural || (dur > 0 && pos >= dur - 2500);
            // 40 秒内、或播不到三分之一就换走，算跳过
            boolean skipped = !completed && (elapsed < 40000 || (dur > 0 && pos < dur / 3));
            PlayLog.settle(this, lastSettledRid, skipped, completed);
        } catch (Exception ignored) {
        }
        lastStartAt = 0;
        lastSettledRid = "";
    }

    private static final int WHY_USER = 0;   // 用户点的：下一首 / 上一首 / 直接点某首
    private static final int WHY_AUTO = 1;   // 自然播到尾部，接力接上
    private static final int WHY_RETRY = 2;  // 播放出错后的同曲换线重试

    /** 兼容旧调用：当作一次普通的新曲目开始 */
    private void playIndex(final int i) {
        startTrack(i, 0, WHY_USER);
    }

    /**
     * 换曲总入口。所有「开始播某一首」都走这里：
     * 自增 gen 让旧的慢解析结果作废，再决定是本地文件、缓存直链还是现查。
     */
    private void startTrack(final int i, final long startPos, final int why) {
        if (i < 0 || i >= queue.size()) return;
        cancelGateHold();
        if (why == WHY_USER && gate != null) gate.markUserPlay();
        final int myGen = ++gen;
        handoffSerial++;
        handoffArmed = false;
        handoffInFlight = false;
        pendingPlay = true;

        if (why != WHY_RETRY) {
            settleLast(why == WHY_AUTO);
            retriedCurrent = false;
            retryFrom = 0;
        }

        final String[] song = queue.get(i);
        index = i;
        currentName = song[1];
        currentRid = song[0];
        currentSinger = song[2];
        if (why != WHY_RETRY) {
            MusicStore.addHistory(this, song[0], song[1], song[2]);
            PlayLog.log(this, song[0], song[1], song[2]);
            MusicMemory.note(this, song[0], song[1]);
            lastSettledRid = song[0];
            lastStartAt = System.currentTimeMillis();
            loadCover(song[0]);
            MusicMeta.prefetch(song[0], song[1], song[2]);
        }
        broadcastState();
        updateNotification();

        final boolean natural = why == WHY_AUTO;
        if (LocalMusic.isLocal(song[0])) {
            final String localUri = LocalMusic.localUri(song[0]);
            handler.post(() -> playResolved(localUri, myGen, startPos, natural));
            return;
        }
        String cached = getUrl(song[0]);
        if (cached != null) {
            handler.post(() -> playResolved(cached, myGen, startPos, natural));
            return;
        }
        new Thread(() -> {
            String url = null;
            try {
                url = MusicApi.resolve(song[0], UserProfile.quality(MusicService.this));
            } catch (Exception ignored) {
            }
            final String resolved = url;
            handler.post(() -> {
                if (myGen != gen) return;   // 又切走了：这个结果直接丢掉，绝不抢播
                if (resolved == null) {
                    pendingPlay = false;
                    if (why != WHY_RETRY) {
                        // 解析失败不是用户想跳，别记成「跳过」去污染推荐
                        lastSettledRid = "";
                        lastStartAt = 0;
                    }
                    broadcastError("《" + song[1] + "》音源解析失败，已自动跳下一首");
                    if (queue.size() > 1) {
                        handler.postDelayed(() -> {
                            if (myGen == gen) skipAfterError();
                        }, 400);
                    } else {
                        broadcastState();
                    }
                    return;
                }
                putUrl(song[0], resolved);
                playResolved(resolved, myGen, startPos, natural);
            });
        }).start();
    }

    /** 解析失败跳到下一首（不算用户跳过） */
    private void skipAfterError() {
        if (queue.size() <= 1) return;
        int n = index + 1;
        if (n >= queue.size()) n = 0;
        lastSettledRid = "";
        lastStartAt = 0;
        startTrack(n, 0, WHY_USER);
    }

    /**
     * 拿到可播地址 / 本地 uri 之后真正起播。
     * natural=true 是曲尾接力：两首自然交叠；否则是用户切歌（有接力时快速交叠，没有就直切）。
     */
    private void playResolved(final String url, final int myGen, final long startPos,
                              final boolean natural) {
        if (myGen != gen || player == null) return;
        // 解析期间用户按了暂停（或关了定时）：把新歌装好但不自动出声，等他按播放
        final boolean cancelled = !pendingPlay;
        pendingPlay = false;
        final boolean relay = relayOn(this);
        final int pstate = player.getPlaybackState();
        final boolean playing = player.isPlaying();
        // 能交叠：还有一台空闲播放器，且旧曲是完整就绪的
        final boolean canCross = !cancelled && spare != null && pstate == Player.STATE_READY
                && (natural || (relay && playing));
        final MediaItem item = MediaItem.fromUri(url);

        if (!canCross) {
            // 单机直切（或首曲起播）：清掉残留渐变和备用机，别留半截声音
            stopFade(player);
            if (spare != null) {
                stopFade(spare);
                try {
                    spare.stop();
                    spare.clearMediaItems();
                    spare.setVolume(appVol);
                } catch (Exception ignored) {
                }
            }
            player.setPlaybackParameters(new PlaybackParameters(speed));
            player.setVolume(appVol);
            player.setMediaItem(item);
            player.prepare();
            if (startPos > 0) player.seekTo(startPos);
            if (cancelled) {
                // 保持暂停：新歌已经就位，按一下播放就从这里响
                updateNotification();
                broadcastState();
                return;
            }
            requestFocus();
            player.play();
            updateNotification();
            handler.postDelayed(this::prefetchNext, 900);
            return;
        }

        // ── 交叠：旧曲在 player 上从头到尾自然放着，新曲到 spare 上起，两边互换身份
        final ExoPlayer old = player;
        final ExoPlayer next = spare;
        stopFade(old);
        stopFade(next);
        try {
            next.stop();
            next.clearMediaItems();
        } catch (Exception ignored) {
        }
        player = next;
        spare = old;

        int crossMs = natural ? (relay ? relayMs(this) : 360) : 260;
        if (natural) {
            // 真正剩下的时间可能比设定短（解析慢了一点）：按剩余时长收头，别对着空白淡出
            try {
                long remain = old.getDuration() - old.getCurrentPosition();
                if (remain > 0) crossMs = (int) Math.max(300, Math.min(crossMs, remain + 120));
            } catch (Exception ignored) {
            }
        }

        float oldVol = 1f;
        try {
            oldVol = clamp01(old.getVolume() / Math.max(0.01f, appVol));
        } catch (Exception ignored) {
        }

        next.setPlaybackParameters(new PlaybackParameters(speed));
        next.setVolume(0f);
        next.setMediaItem(item);
        next.prepare();
        if (startPos > 0) next.seekTo(startPos);
        requestFocus();
        next.play();

        fadeTo(next, 0f, 1f, crossMs, true);
        fadeTo(old, oldVol, 0f, crossMs, true);
        updateNotification();

        handler.postDelayed(() -> {
            if (old != player) {
                stopFade(old);
                try {
                    old.stop();
                    old.clearMediaItems();
                    old.setVolume(appVol);
                } catch (Exception ignored) {
                }
            }
        }, crossMs + 140);
        handler.postDelayed(this::prefetchNext, crossMs + 900);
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

    /** 下一首该接哪一首（单曲循环 = 接自己，随机 = 换一首，顺序 = 下一格） */
    private int nextIndexForHandoff() {
        if (queue.isEmpty()) return 0;
        if (loopMode == LOOP_SINGLE) return index;
        if (loopMode == LOOP_SHUFFLE) {
            if (queue.size() <= 1) return index;
            int n;
            do {
                n = new Random().nextInt(queue.size());
            } while (n == index);
            return n;
        }
        return (index + 1) % queue.size();
    }

    /**
     * 曲尾接力：离结尾还有「接力时长」时，提前把下一首铺上去。
     * 以前是等播完了才去解析地址再硬切——中间空一拍，听感就是「断了一下」。
     */
    private void checkHandoff() {
        if (player == null || queue.isEmpty()) return;
        if (handoffArmed || handoffInFlight) return;
        if (dragHold) {
            // 拖拽保护最多 30 秒：万一用户在拖动中切走页面没发出松手，也不会永远卡住接力
            if (System.currentTimeMillis() - dragHoldAt < 30000) return;
            dragHold = false;
        }
        if (stopAfterTrack) return;
        // 暂停在曲尾（被智能暂停打断等）时别偷偷接力开下一首
        if (!player.isPlaying()) return;
        // 睡眠定时正在最后淡出，就别再起一段新旋律
        if (sleepAt > 0 && sleepAt - System.currentTimeMillis() <= FADE_MS) return;
        if (player.getPlaybackState() != Player.STATE_READY) return;
        long dur = player.getDuration();
        long pos = player.getCurrentPosition();
        if (dur <= 0 || pos < 0) return;
        int lead = relayOn(this) ? relayMs(this) : 420;
        // 很短的曲子别一上来就进接力：最多提前曲长的三分之一
        lead = (int) Math.min(lead, Math.max(300, dur / 3));
        if (dur - pos > lead) return;
        handoffArmed = true;
        beginHandoff();
    }

    private void beginHandoff() {
        final int ni = nextIndexForHandoff();
        final String[] song = queue.get(ni);
        final int myGen = gen;
        final int hSeq = ++handoffSerial;
        handoffInFlight = true;
        if (LocalMusic.isLocal(song[0]) || getUrl(song[0]) != null) {
            handoffInFlight = false;
            startTrack(ni, 0, WHY_AUTO);
            return;
        }
        new Thread(() -> {
            String u = null;
            try {
                u = MusicApi.resolve(song[0], UserProfile.quality(MusicService.this));
            } catch (Exception ignored) {
            }
            final String url = u;
            handler.post(() -> {
                if (myGen != gen || hSeq != handoffSerial || !handoffInFlight) return;
                handoffInFlight = false;
                if (url == null) {
                    // 解析失败：如果旧曲已经播完（ENDED 先到了），这里必须兜底切歌，不然就卡死了
                    if (player == null || player.getPlaybackState() == Player.STATE_ENDED) {
                        handoffArmed = false;
                        handleEnded();
                    }
                    return;
                }
                putUrl(song[0], url);
                startTrack(ni, 0, WHY_AUTO);
            });
        }).start();
    }

    /** 后台把下一首直链先解析好，接力时零等待 */
    private void prefetchNext() {
        if (queue.isEmpty()) return;
        final int ni = nextIndexForHandoff();
        final String rid = queue.get(ni)[0];
        if (LocalMusic.isLocal(rid)) return;
        if (getUrl(rid) != null) return;
        new Thread(() -> {
            try {
                String u = MusicApi.resolve(rid, UserProfile.quality(MusicService.this));
                if (u != null) putUrl(rid, u);
            } catch (Exception ignored) {
            }
        }).start();
    }

    /** 直链缓存 key = rid@当前音质档位：换音质绝不会命中旧档位的链接 */
    private String urlKey(String rid) {
        return rid + "@" + UserProfile.quality(this);
    }

    private String getUrl(String rid) {
        if (rid == null) return null;
        String key = urlKey(rid);
        synchronized (urlCache) {
            String[] v = urlCache.get(key);
            if (v == null) return null;
            if (System.currentTimeMillis() - Long.parseLong(v[1]) > URL_TTL) {
                urlCache.remove(key);
                return null;
            }
            return v[0];
        }
    }

    private void putUrl(String rid, String url) {
        if (rid == null || url == null || url.isEmpty()) return;
        String key = urlKey(rid);
        synchronized (urlCache) {
            urlCache.put(key, new String[]{url, String.valueOf(System.currentTimeMillis())});
        }
    }

    private void dropUrl(String rid) {
        if (rid == null) return;
        synchronized (urlCache) {
            urlCache.remove(urlKey(rid));
        }
    }

    /**
     * 可取消的音量渐变。同一播放器上再调一次会把上一轮的步骤全部作废；
     * shaped=true 用耳朵更顺的曲线（淡入正弦、淡出幂次），适合旋律交叠。
     */
    private void fadeTo(final ExoPlayer p, final float from, final float to, final int ms,
                        final boolean shaped) {
        if (p == null) return;
        stopFade(p);
        if (ms <= 0) {
            try {
                p.setVolume(clamp01(to * appVol));
            } catch (Exception ignored) {
            }
            return;
        }
        final int steps = Math.max(4, ms / 28);
        final long stepMs = Math.max(16, ms / steps);
        final Runnable[] holder = new Runnable[1];
        holder[0] = new Runnable() {
            int i = 0;

            @Override
            public void run() {
                if (fadeTasks.get(p) != holder[0]) return;
                i++;
                float k = Math.min(1f, i / (float) steps);
                float s = k;
                if (shaped) {
                    s = (to > from) ? (float) Math.sin(k * Math.PI / 2)
                            : (float) Math.pow(1f - k, 1.7);
                }
                try {
                    p.setVolume(clamp01((from + (to - from) * s) * appVol));
                } catch (Exception ignored) {
                }
                if (i < steps) handler.postDelayed(this, stepMs);
                else fadeTasks.remove(p);
            }
        };
        fadeTasks.put(p, holder[0]);
        handler.postDelayed(holder[0], stepMs);
    }

    private void stopFade(ExoPlayer p) {
        if (p == null) return;
        Runnable r = fadeTasks.remove(p);
        if (r != null) handler.removeCallbacks(r);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /** 当前曲目自然播完：有接力在途就等它落地，否则按队列兜底 */
    private void onCurrentEnded() {
        if (stopAfterTrack) {
            stopAfterTrack = false;
            sleepAt = 0;
            pendingPlay = false;
            broadcastState();
            updateNotification();
            return;
        }
        if (handoffInFlight) return;  // 解析完会直接开下一首
        handleEnded();
    }

    private void onCurrentError(com.google.android.exoplayer2.PlaybackException error) {
        String msg = error == null || error.getMessage() == null ? "" : error.getMessage();
        if (player == null) return;
        // 直链会过期：同曲换一条线重来一次，不算跳过、不记失败
        if (!retriedCurrent) {
            retriedCurrent = true;
            retryFrom = Math.max(0, player.getCurrentPosition());
            dropUrl(currentRid);
            broadcastError("《" + currentName + "》连接不稳，换一条线路重试…");
            startTrack(index, retryFrom, WHY_RETRY);
            return;
        }
        failStreak++;
        pendingPlay = false;
        broadcastError("《" + currentName + "》播放出错：" + msg);
        if (queue.size() > 1 && failStreak < queue.size()) {
            final int g = gen;
            handler.postDelayed(() -> {
                // 这 0.7 秒里用户要是自己切了歌，就别替他把新歌跳掉
                if (g == gen) skipAfterError();
            }, 700);
        } else {
            // 整队都放不出来：停下来，绝不无限循环地跳
            failStreak = 0;
            broadcastState();
            updateNotification();
        }
    }

    private void handleEnded() {
        if (loopMode == LOOP_SINGLE) {
            startTrack(index, 0, WHY_AUTO);
        } else {
            jump(1, false);
        }
    }

    private int shuffleFrom = -1;

    /** 跳一首：dir=+1 下一首，-1 上一首；manual=用户主动点的 */
    private void jump(int dir, boolean manual) {
        if (queue.isEmpty()) return;
        if (loopMode == LOOP_SHUFFLE && queue.size() > 1) {
            if (dir > 0) {
                int n;
                do {
                    n = new Random().nextInt(queue.size());
                } while (n == index);
                shuffleFrom = index;
                startTrack(n, 0, manual ? WHY_USER : WHY_AUTO);
            } else {
                int n = (shuffleFrom >= 0 && shuffleFrom != index)
                        ? shuffleFrom : new Random().nextInt(queue.size());
                shuffleFrom = index;
                startTrack(n, 0, manual ? WHY_USER : WHY_AUTO);
            }
            return;
        }
        int n = index + dir;
        if (n >= queue.size()) n = 0;
        if (n < 0) n = queue.size() - 1;
        startTrack(n, 0, manual ? WHY_USER : WHY_AUTO);
    }

    private void next() {
        jump(1, true);
    }

    private void prev() {
        if (queue.isEmpty()) return;
        // 已经播过 3 秒：「上一首」先当「重播」用，这是主流播放器的习惯
        if (player != null && player.getCurrentPosition() > 3000) {
            player.seekTo(0);
            rearmHandoff();
            broadcastState();
            return;
        }
        jump(-1, true);
    }

    /** 手动拖进度条之后：重新判定一次什么时候接力 */
    private void rearmHandoff() {
        handoffArmed = false;
        handoffInFlight = false;
        handoffSerial++;
    }

    private static final long FADE_MS = 30000;

    private void checkSleep() {
        if (sleepAt <= 0 || player == null) return;
        long left = sleepAt - System.currentTimeMillis();
        if (left <= 0) {
            sleepAt = 0;
            pendingPlay = false;
            try {
                // 先停，再把音量复位——反过来会在静音前「嘭」一下最大声
                player.pause();
                player.setVolume(appVol);
            } catch (Exception ignored) {
            }
            broadcastState();
            updateNotification();
            return;
        }
        // 最后 30 秒把音量收下去；线性听着像「突然没声」，平方曲线才像自然睡过去
        if (left <= FADE_MS && !fadeTasks.containsKey(player)) {
            float k = Math.max(0f, Math.min(1f, left / (float) FADE_MS));
            player.setVolume(clamp01(k * k * appVol));
        }
    }

    private void broadcastState() {
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());
        i.putExtra("name", currentName);
        i.putExtra("rid", currentRid);
        i.putExtra("singer", currentSinger);
        boolean playing = player != null && player.isPlaying();
        livePlaying = playing;
        boolean want = pendingPlay || playing
                || (player != null && player.getPlayWhenReady()
                && player.getPlaybackState() == Player.STATE_BUFFERING);
        i.putExtra("playing", playing);
        i.putExtra("want", want);
        // 采样时刻和位置一起发：歌词预测钟要用「采样时刻」外推，才能扣掉广播投递延迟
        i.putExtra("at", android.os.SystemClock.uptimeMillis());
        i.putExtra("pos", player == null ? 0L : player.getCurrentPosition());
        i.putExtra("dur", player == null ? 0L : Math.max(player.getDuration(), 0L));
        i.putExtra("index", index);
        i.putExtra("size", queue.size());
        i.putExtra("loop", loopMode);
        i.putExtra("speed", speed);
        i.putExtra("appVol", appVol);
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
        // 不 recycle：通知栏和媒体会话可能还捏着上一张 Bitmap，回收后再画会直接崩
        coverBmp = null;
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
        if (inst == this) inst = null;
        alive = false;
        try {
            broadcastState();
        } catch (Throwable ignored) {
        }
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
        coverBmp = null;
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