package com.xiaoling.pro;

import android.content.BroadcastReceiver;
import android.graphics.Bitmap;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

/**
 * 全屏播放页：进度、上一首/下一首、循环、倍速、定时关闭、收藏、分享。
 */
public class MusicPlayerActivity extends AppCompatActivity {

    private TextView tvTitle, tvSinger, tvPos, tvDur, tvLoop, tvSpeed, tvSleep;
    private ImageView btnPlay, btnFav, ivBigCover, ivBackdrop;
    private android.animation.ObjectAnimator vinylAnim;
    private LyricView lyricView;
    private String boundRid = "";
    private SeekBar seekBar;

    private BroadcastReceiver receiver;
    private boolean dragging;
    private String currentRid = "";
    private String currentName = "";
    private String currentSinger = "";
    private long sleepAt = 0;

    private static final float[] SPEEDS = new float[]{1f, 1.25f, 1.5f, 2f, 0.75f};
    private int speedIndex = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_music_player);
        edgeToEdge();
        Backdrop.apply(this);

        tvTitle = findViewById(R.id.tvTitle);
        tvSinger = findViewById(R.id.tvSinger);
        tvPos = findViewById(R.id.tvPos);
        tvDur = findViewById(R.id.tvDur);
        tvLoop = findViewById(R.id.btnLoop);
        tvSpeed = findViewById(R.id.btnSpeed);
        tvSleep = findViewById(R.id.btnSleep);
        btnPlay = findViewById(R.id.btnPlay);
        btnFav = findViewById(R.id.btnFav);
        seekBar = findViewById(R.id.seekBar);
        ivBigCover = findViewById(R.id.ivBigCover);
        lyricView = findViewById(R.id.lyricView);
        ivBackdrop = findViewById(R.id.ivBackdrop);
        Icons.set(ivBigCover, "album", 0x99F0D6C6);
        lyricView.setOnSeekListener(ms -> {
            long target = Math.max(0, ms - Math.max(0, lyricView.getOffset()));
            Intent si = new Intent(this, MusicService.class);
            si.setAction("SEEK");
            si.putExtra("pos", target);
            startService(si);
            // 立刻把进度条和歌词拨过去，不用等 500ms 广播，视觉上才是“跳”过去了
            seekBar.setProgress((int) target);
            tvPos.setText(fmt(target));
            lyricView.setPosition(target, true);
            Toast.makeText(this, "已跳到 " + fmt(target), Toast.LENGTH_SHORT).show();
        });
        lyricView.setOnOffsetListener(this::showOffsetDialog);
        lyricView.setOnRetryListener(this::forceReloadLyric);
        initLook();
        playEnterAnimation();

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        // 封面手势：双击暂停/播放，上滑下一首，下滑关掉播放页，左右滑切歌
        final android.view.GestureDetector gd = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(android.view.MotionEvent e) {
                        send("TOGGLE");
                        return true;
                    }

                    @Override
                    public boolean onFling(android.view.MotionEvent a, android.view.MotionEvent b,
                                           float vx, float vy) {
                        if (a == null || b == null) return false;
                        float dx = b.getX() - a.getX();
                        float dy = b.getY() - a.getY();
                        if (Math.abs(dy) > Math.abs(dx) * 1.4f && Math.abs(dy) > 180
                                && Math.abs(vy) > 900) {
                            if (dy < 0) send("NEXT");
                            else finish();
                            return true;
                        }
                        return false;
                    }
                });
        initVinyl();
        ivBigCover.setOnTouchListener((v, e) -> {
            gd.onTouchEvent(e);
            return true;
        });
        btnPlay.setOnClickListener(v -> send("TOGGLE"));
        findViewById(R.id.btnPrev).setOnClickListener(v -> send("PREV"));
        findViewById(R.id.btnNext).setOnClickListener(v -> send("NEXT"));

        tvLoop.setOnClickListener(v -> send("LOOP"));

        tvSpeed.setOnClickListener(v -> {
            speedIndex = (speedIndex + 1) % SPEEDS.length;
            float s = SPEEDS[speedIndex];
            Intent i = new Intent(this, MusicService.class);
            i.setAction("SPEED");
            i.putExtra("speed", s);
            startService(i);
            tvSpeed.setText(formatSpeed(s));
        });

        tvSleep.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle("定时关闭")
                .setItems(new String[]{"关闭定时", "15 分钟", "30 分钟", "60 分钟"}, (d, which) -> {
                    int minutes = which == 1 ? 15 : (which == 2 ? 30 : (which == 3 ? 60 : 0));
                    Intent i = new Intent(this, MusicService.class);
                    i.setAction("SLEEP");
                    i.putExtra("minutes", minutes);
                    startService(i);
                    sleepAt = minutes == 0 ? 0 : System.currentTimeMillis() + minutes * 60_000L;
                    updateSleepText();
                    Toast.makeText(this, minutes == 0 ? "已取消定时" : minutes + " 分钟后暂停",
                            Toast.LENGTH_SHORT).show();
                })
                .show());

        btnFav.setOnClickListener(v -> {
            if (currentRid.isEmpty()) return;
            boolean added = MusicStore.toggleFavorite(this, currentRid, currentName, currentSinger);
            Icons.set(btnFav, "heart", added ? 0xFFFF5C8A : 0xFF8FB6CB);
            Toast.makeText(this, added ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnShare).setOnClickListener(v -> {
            if (currentName.isEmpty()) return;
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setType("text/plain");
            sendIntent.putExtra(Intent.EXTRA_TEXT, currentName + " - " + currentSinger);
            startActivity(Intent.createChooser(sendIntent, "分享歌曲"));
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) tvPos.setText(fmt(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                dragging = false;
                Intent i = new Intent(MusicPlayerActivity.this, MusicService.class);
                i.setAction("SEEK");
                i.putExtra("pos", (long) sb.getProgress());
                startService(i);
            }
        });
    }


    /** 黑胶模式：封面匀速转；长按封面随时开关 */
    private void initVinyl() {
        if (getIntent() != null && getIntent().getBooleanExtra("vinyl", false)) {
            startVinyl();
        }
        ivBigCover.setOnLongClickListener(v -> {
            if (vinylAnim != null) {
                stopVinyl();
                android.widget.Toast.makeText(this, "黑胶模式已关闭", android.widget.Toast.LENGTH_SHORT).show();
            } else {
                startVinyl();
                android.widget.Toast.makeText(this, "黑胶模式已开启", android.widget.Toast.LENGTH_SHORT).show();
            }
            return true;
        });
    }

    private void startVinyl() {
        if (vinylAnim != null) return;
        vinylAnim = android.animation.ObjectAnimator.ofFloat(ivBigCover, "rotation", 0f, 360f);
        vinylAnim.setDuration(16000);
        vinylAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        vinylAnim.setInterpolator(new android.view.animation.LinearInterpolator());
        vinylAnim.start();
    }

    private void stopVinyl() {
        if (vinylAnim != null) {
            vinylAnim.cancel();
            vinylAnim = null;
            ivBigCover.setRotation(0f);
        }
    }

    @Override
    protected void onDestroy() {
        stopVinyl();
        super.onDestroy();
    }

    /** 进播放页的动效：封面从略小放大、歌词上浮、按钮渐次亮起 */
    private void playEnterAnimation() {
        if (ivBigCover != null) {
            ivBigCover.setAlpha(0f);
            ivBigCover.setScaleX(0.9f);
            ivBigCover.setScaleY(0.9f);
            ivBigCover.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(380).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        if (lyricView != null) {
            lyricView.setAlpha(0f);
            lyricView.setTranslationY(Icons.dp(this, 18));
            lyricView.animate().alpha(1f).translationY(0f).setStartDelay(120)
                    .setDuration(420).start();
        }
        int[] ids = {R.id.btnBack, R.id.btnFav, R.id.btnLoop, R.id.btnSpeed, R.id.btnSleep, R.id.btnShare};
        for (int i = 0; i < ids.length; i++) {
            android.view.View v = findViewById(ids[i]);
            if (v == null) continue;
            v.setAlpha(0f);
            v.animate().alpha(1f).setStartDelay(160 + i * 40L).setDuration(300).start();
        }
    }

    /** 播放页也换成代码图标 + 玻璃 */
    /** 让封面虚化铺到状态栏后面，不再在顶部露出奇怪的一条背景 */
    private void edgeToEdge() {
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            int sb = id > 0 ? getResources().getDimensionPixelSize(id) : Icons.dp(this, 24);
            android.view.View content = findViewById(R.id.playerContent);
            if (content != null) {
                content.setPadding(content.getPaddingLeft(),
                        Icons.dp(this, 44) + sb,
                        content.getPaddingRight(), content.getPaddingBottom());
            }
        } catch (Exception ignored) {
        }
    }

    private void initLook() {
        Icons.set((ImageView) findViewById(R.id.btnBack), "back", Icons.TEXT);
        Icons.set(btnFav, "heart", 0xFF8FB6CB);
        Icons.set((ImageView) findViewById(R.id.btnPrev), "prev", Icons.TEXT);
        Icons.set((ImageView) findViewById(R.id.btnNext), "next", Icons.TEXT);
        Icons.set((ImageView) findViewById(R.id.btnShare), "share", Icons.TEXT);
        Icons.set(btnPlay, "play", 0xFF5A2A34);

        Glass.apply(findViewById(R.id.btnBack), 20);
        Glass.apply(findViewById(R.id.btnFav), 20);
        Glass.apply(findViewById(R.id.btnLoop), 18);
        Glass.apply(findViewById(R.id.btnSpeed), 18);
        Glass.apply(findViewById(R.id.btnSleep), 18);
        Glass.apply(findViewById(R.id.btnShare), 18);
        Glass.apply(findViewById(R.id.btnPrev), 28);
        Glass.apply(findViewById(R.id.btnNext), 28);

        for (int id : new int[]{R.id.btnBack, R.id.btnFav, R.id.btnPrev, R.id.btnNext,
                R.id.btnLoop, R.id.btnSpeed, R.id.btnSleep, R.id.btnShare, R.id.btnPlay}) {
            Icons.press(findViewById(id));
        }
    }

    /** 拉封面和歌词。回调里先校验 rid，切歌后旧请求的结果直接丢掉 */
    private void bindMeta(final String rid) {
        final String name = currentName;
        final String singer = currentSinger;
        MusicMeta.load(rid, name, singer, info -> {
            if (!rid.equals(boundRid)) return;
            if (info == null) {
                lyricView.setEmpty();
                retryLyric(rid, name, singer, 0);
                return;
            }
            if (info.cover != null && !info.cover.isEmpty()) {
                int r = Icons.dp(MusicPlayerActivity.this, 20);
                com.bumptech.glide.Glide.with(MusicPlayerActivity.this)
                        .load(info.cover)
                        .transform(new com.bumptech.glide.load.resource.bitmap.RoundedCorners(r))
                        .into(ivBigCover);
                applyBackdrop(info.cover);
            }
            if (info.lyric != null && !info.lyric.isEmpty()) {
                lyricView.setLyric(info.lyric, info.source == null ? "" : info.source);
            } else {
                retryLyric(rid, name, singer, 0);
            }
        });
    }

    /** 没拿到歌词就自动再试 3 轮（0 / 1.2s / 3s）；三轮都空才显示“点这里重试” */
    private void retryLyric(final String rid, final String name, final String singer, final int round) {
        if (!rid.equals(boundRid)) return;
        if (round >= 3) {
            lyricView.setEmpty();
            return;
        }
        long delay = round == 0 ? 0 : (round == 1 ? 1200 : 3000);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (!rid.equals(boundRid)) return;
            MusicMeta.reload(rid, name, singer, again -> {
                if (!rid.equals(boundRid)) return;
                if (again != null && again.lyric != null && !again.lyric.isEmpty()) {
                    lyricView.setLyric(again.lyric, again.source == null ? "" : again.source);
                } else {
                    retryLyric(rid, name, singer, round + 1);
                }
            });
        }, delay);
    }

    /** 用户点“重试”：清缓存重拉一次 */
    private void forceReloadLyric() {
        if (boundRid.isEmpty()) return;
        lyricView.clear();
        retryLyric(boundRid, currentName, currentSinger, 0);
    }

    /** 长按歌词：校时 + 字号 */
    private void showOffsetDialog(int currentOffset) {
        final String rid = boundRid;
        String[] items = {"复制这句歌词", "分享这句歌词", "歌词快了，往后挪 0.5 秒",
                "歌词慢了，往前挪 0.5 秒", "恢复同步", "字号变大", "字号变小"};
        new android.app.AlertDialog.Builder(this)
                .setTitle("歌词微调")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        String line = lyricView.currentText();
                        if (line.isEmpty()) {
                            Toast.makeText(this, "还没有歌词可以复制", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("lyric", line));
                        Toast.makeText(this, "已复制：" + line, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (which == 1) {
                        String line = lyricView.currentText();
                        if (line.isEmpty()) return;
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("text/plain");
                        share.putExtra(Intent.EXTRA_TEXT, line + "\n—— " + currentName + "《" + currentName + "》");
                        startActivity(Intent.createChooser(share, "分享歌词"));
                        return;
                    }
                    int off = lyricView.getOffset();
                    if (which == 2) off += 500;
                    else if (which == 3) off -= 500;
                    else if (which == 4) off = 0;
                    else if (which == 5) {
                        lyricView.setScale(lyricView.getScale() + 0.1f);
                        return;
                    } else {
                        lyricView.setScale(lyricView.getScale() - 0.1f);
                        return;
                    }
                    lyricView.setOffset(off);
                    saveOffset(rid, off);
                    Toast.makeText(this, off == 0 ? "已恢复同步" : "歌词偏移 " + (off > 0 ? "+" : "") + off + "ms",
                            Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private int offsetOf(String rid) {
        return getSharedPreferences("lyric_off", MODE_PRIVATE).getInt(rid, 0);
    }

    private void saveOffset(String rid, int off) {
        getSharedPreferences("lyric_off", MODE_PRIVATE).edit().putInt(rid, off).apply();
    }

    /** 用专辑封面做一张虚化底图，整页跟着歌换气氛 */
    private void applyBackdrop(final String url) {
        new Thread(() -> {
            Bitmap src = null;
            try {
                src = com.bumptech.glide.Glide.with(getApplicationContext())
                        .asBitmap().load(url).override(320, 640).submit().get();
            } catch (Exception ignored) {
            }
            if (src == null) return;
            final Bitmap blur = BlurUtil.blur(src, 40);
            runOnUiThread(() -> {
                ivBackdrop.setImageBitmap(blur);
                ivBackdrop.animate().alpha(0.55f).setDuration(420).start();
                try {
                    getWindow().setBackgroundDrawable(
                            new android.graphics.drawable.BitmapDrawable(getResources(), blur));
                } catch (Exception ignored) {
                }
            });
        }).start();
    }

    private void send(String action) {
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        startService(i);
    }

    @Override
    protected void onStart() {
        super.onStart();
        boundRid = "";
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                boolean playing = intent.getBooleanExtra("playing", false);
                long pos = intent.getLongExtra("pos", 0);
                long dur = intent.getLongExtra("dur", 0);
                int loop = intent.getIntExtra("loop", 0);
                float speed = intent.getFloatExtra("speed", 1f);
                sleepAt = intent.getLongExtra("sleepAt", sleepAt);

                String name = intent.getStringExtra("name");
                String rid = intent.getStringExtra("rid");
                String singer = intent.getStringExtra("singer");
                if (name != null && !name.isEmpty()) {
                    currentName = name;
                    tvTitle.setText(name);
                }
                if (singer != null) {
                    currentSinger = singer;
                    tvSinger.setText(singer);
                }
                if (rid != null && !rid.isEmpty()) {
                    currentRid = rid;
                    Icons.set(btnFav, "heart", MusicStore.isFavorite(MusicPlayerActivity.this, rid) ? 0xFFFF5C8A : 0xFF8FB6CB);
                    if (!rid.equals(boundRid)) {
                        boundRid = rid;
                        lyricView.clear();          // 先清掉上一首，避免异步回调被覆盖
                        lyricView.setOffset(offsetOf(rid));
                        bindMeta(rid);
                    }
                }
                Icons.set(btnPlay, playing ? "pause" : "play", 0xFF5A2A34);
                tvLoop.setText(loop == 1 ? "单曲循环" : (loop == 2 ? "随机播放" : "顺序播放"));
                tvSpeed.setText(formatSpeed(speed));

                lyricView.setPosition(pos, playing);

                if (!dragging) {
                    seekBar.setMax((int) Math.max(dur, 1));
                    seekBar.setProgress((int) pos);
                    tvPos.setText(fmt(pos));
                }
                tvDur.setText(fmt(dur));
                updateSleepText();
            }
        };
        IntentFilter filter = new IntentFilter(MusicService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
        startService(new Intent(this, MusicService.class));
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
            receiver = null;
        }
    }

    private void updateSleepText() {
        if (sleepAt <= 0) {
            tvSleep.setText("定时关闭");
            return;
        }
        long left = (sleepAt - System.currentTimeMillis()) / 1000;
        if (left <= 0) {
            tvSleep.setText("定时关闭");
            return;
        }
        tvSleep.setText(String.format(Locale.US, "%d:%02d 后停", left / 60, left % 60));
    }

    private String formatSpeed(float s) {
        if (s == Math.round(s)) return (int) s + ".0x";
        return String.format(Locale.US, "%.2fx", s);
    }

    private String fmt(long ms) {
        long total = ms / 1000;
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60);
    }

}