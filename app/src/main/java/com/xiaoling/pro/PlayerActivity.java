package com.xiaoling.pro;

import android.content.Intent;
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

    private void initPlayer(boolean forceSoftDecode) {
        ArrayList<String> options = new ArrayList<>();
        options.add("--http-referrer=https://www.douyin.com/");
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