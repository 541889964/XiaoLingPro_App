package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.util.ArrayList;
import java.util.Locale;

/**
 * 视频播放页，内核用 libVLC。
 * 用 VLC 而不是 ExoPlayer 的原因：抖音直链大量是 H.265(HEVC)，没硬件解码的机器
 * 用系统 MediaCodec 会黑屏或只有声音；VLC 自带软解，任何编码都能出画面。
 * 防盗链靠 --http-referrer / --http-user-agent 两个参数解决。
 */
public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_URL = "extra_url";
    public static final String EXTRA_TITLE = "extra_title";

    private static final String USER_AGENT =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1";

    private LibVLC libVLC;
    private MediaPlayer player;
    private VLCVideoLayout videoLayout;
    private ProgressBar loading;
    private SeekBar seekBar;
    private TextView tvPos, tvDur, tvTitle, btnPlay;
    private ImageView btnBack;
    private String url, title;
    private boolean dragging, softDecodeRetried;

    // 手势：左右滑调进度、右侧上下滑调音量、双击播放/暂停
    private float downX, downY, lastTapAt;
    private long gestureSeekTo = -1;
    private boolean gestureVolume;
    private int startVolume;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (player != null && !dragging) {
                long len = player.getLength();
                long time = player.getTime();
                if (len > 0) {
                    seekBar.setMax(1000);
                    seekBar.setProgress((int) (time * 1000 / len));
                    tvDur.setText(fmt(len));
                }
                tvPos.setText(fmt(time));
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_player);

        url = getIntent().getStringExtra(EXTRA_URL);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.isEmpty()) title = "视频播放";
        String u = url == null ? "" : url.trim();
        String low = u.toLowerCase();
        if (u.isEmpty() || low.equals("null") || low.equals("nil") || low.equals("undefined")
                || (!u.startsWith("http://") && !u.startsWith("https://"))) {
            Toast.makeText(this, "播放地址无效，请重新解析", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        url = u;

        videoLayout = findViewById(R.id.vlcVideo);
        loading = findViewById(R.id.pbLoading);
        seekBar = findViewById(R.id.seekBar);
        tvPos = findViewById(R.id.tvPos);
        tvDur = findViewById(R.id.tvDur);
        tvTitle = findViewById(R.id.tvVideoTitle);
        btnPlay = findViewById(R.id.btnPlay);
        btnBack = findViewById(R.id.btnBack);

        tvTitle.setText(title);
        btnBack.setOnClickListener(v -> finish());
        btnPlay.setOnClickListener(v -> togglePlay());
        findViewById(R.id.btnDownload).setOnClickListener(v -> download());

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && player != null && player.isSeekable()) {
                    long len = player.getLength();
                    if (len > 0) tvPos.setText(fmt(len * progress / 1000));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                dragging = false;
                if (player != null && player.isSeekable()) {
                    long len = player.getLength();
                    if (len > 0) player.setTime(len * sb.getProgress() / 1000);
                }
            }
        });

        initPlayer(false);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        int h = getWindow().getDecorView().getHeight();
        int w = getWindow().getDecorView().getWidth();
        switch (e.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                gestureSeekTo = -1;
                gestureVolume = false;
                // 进度条和底部按钮区不参与手势，避免抢拖动
                if (downY > h - dp(96)) return super.dispatchTouchEvent(e);
                startVolume = volumeManager().getStreamVolume(AudioManager.STREAM_MUSIC);
                break;
            case android.view.MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;
                if (Math.abs(dx) > dp(18) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    if (player != null && player.getLength() > 0) {
                        long delta = (long) (dx / Math.max(1, w) * 90000);
                        gestureSeekTo = Math.max(0, Math.min(player.getLength(),
                                player.getTime() + delta));
                        tvPos.setText(fmt(gestureSeekTo) + "  ⟵ 松开跳到这");
                    }
                } else if (Math.abs(dy) > dp(18) && Math.abs(dy) > Math.abs(dx) * 1.6f
                        && downX > w * 0.55f) {
                    gestureVolume = true;
                    int max = volumeManager().getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int v = startVolume - (int) (dy / Math.max(1, h) * max * 1.4f);
                    v = Math.max(0, Math.min(max, v));
                    volumeManager().setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
                }
                break;
            }
            case android.view.MotionEvent.ACTION_UP: {
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;
                if (gestureSeekTo >= 0 && player != null) {
                    player.setTime(gestureSeekTo);
                    gestureSeekTo = -1;
                    return true;
                }
                if (!gestureVolume && Math.abs(dx) < dp(14) && Math.abs(dy) < dp(14)) {
                    long now = System.currentTimeMillis();
                    if (now - lastTapAt < 320) {
                        lastTapAt = 0;
                        togglePlay();
                        return true;
                    }
                    lastTapAt = now;
                }
                break;
            }
            default:
                break;
        }
        return super.dispatchTouchEvent(e);
    }

    private AudioManager audio;

    private AudioManager volumeManager() {
        if (audio == null) audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        return audio;
    }

    /** 片子自己的站点根，当 Referer 用；取不出来才退回一个通用值 */
    private static String refererOf(String u) {
        try {
            java.net.URL url = new java.net.URL(u);
            String host = url.getHost();
            if (host == null || host.isEmpty()) return "https://www.douyin.com/";
            return url.getProtocol() + "://" + host + "/";
        } catch (Exception e) {
            return "https://www.douyin.com/";
        }
    }

    private void initPlayer(boolean forceSoftDecode) {
        ArrayList<String> options = new ArrayList<>();
        // 影视站的 m3u8 基本都校验 Referer，必须用片子自己那套域名，
        // 以前写死 douyin 的，影视站一律 403 或直接不给片段
        options.add("--http-referrer=" + refererOf(url));
        options.add("--http-user-agent=" + USER_AGENT);
        options.add("--network-caching=1500");
        options.add("--no-drop-late-frames");
        options.add("--no-skip-frames");
        options.add(forceSoftDecode ? "--avcodec-hw=none" : "--avcodec-hw=any");

        libVLC = new LibVLC(this, options);
        player = new MediaPlayer(libVLC);

        Media media = new Media(libVLC, android.net.Uri.parse(url));
        if (forceSoftDecode) media.setHWDecoderEnabled(false, false);
        player.setMedia(media);
        media.release();

        player.setEventListener(event -> {
            switch (event.type) {
                case MediaPlayer.Event.Playing:
                    loading.setVisibility(View.GONE);
                    btnPlay.setText("暂停");
                    break;
                case MediaPlayer.Event.Buffering:
                case MediaPlayer.Event.Opening:
                    loading.setVisibility(View.VISIBLE);
                    break;
                case MediaPlayer.Event.Paused:
                case MediaPlayer.Event.Stopped:
                    btnPlay.setText("播放");
                    break;
                case MediaPlayer.Event.EndReached:
                    btnPlay.setText("播放");
                    break;
                case MediaPlayer.Event.EncounteredError:
                    loading.setVisibility(View.GONE);
                    onPlaybackError();
                    break;
                default:
                    break;
            }
        });

        player.attachViews(videoLayout, null, false, false);
        player.play();
        loading.setVisibility(View.VISIBLE);
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    /** 硬解失败自动切一次软解，覆盖那些 HEVC 解不动的机型 */
    private void onPlaybackError() {
        if (!softDecodeRetried) {
            softDecodeRetried = true;
            Toast.makeText(this, "硬解失败，切换软解重试", Toast.LENGTH_SHORT).show();
            releasePlayer();
            initPlayer(true);
            return;
        }
        Toast.makeText(this, "这个链接播不了，可能已过期，重新解析一次试试", Toast.LENGTH_LONG).show();
    }

    private void togglePlay() {
        if (player == null) return;
        if (player.isPlaying()) {
            player.pause();
            btnPlay.setText("播放");
        } else {
            player.play();
            btnPlay.setText("暂停");
        }
    }

    private void download() {
        String name = "视频_" + System.currentTimeMillis() + ".mp4";
        Toast.makeText(this, "开始下载…", Toast.LENGTH_SHORT).show();
        DownloadUtil.download(this, url, name, "video/mp4", new DownloadUtil.Callback() {
            @Override
            public void onDone(String path) {
                toast("已保存到 " + path);
            }

            @Override
            public void onError(String msg) {
                toast("下载失败：" + msg);
            }
        });
    }

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
    }

    private void releasePlayer() {
        handler.removeCallbacks(ticker);
        if (player != null) {
            try {
                player.stop();
                player.detachViews();
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        if (libVLC != null) {
            libVLC.release();
            libVLC = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null && player.isPlaying()) player.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releasePlayer();
    }

    private String fmt(long ms) {
        long total = ms / 1000;
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60);
    }

    public static void start(AppCompatActivity from, String url, String title) {
        Intent i = new Intent(from, PlayerActivity.class);
        i.putExtra(EXTRA_URL, url);
        i.putExtra(EXTRA_TITLE, title);
        from.startActivity(i);
    }
}