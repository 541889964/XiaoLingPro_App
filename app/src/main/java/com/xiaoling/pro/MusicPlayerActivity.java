package com.xiaoling.pro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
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
    private AuraView aura;
    private LyricView lyricView;
    private String boundRid = "";
    private String currentCover = "";
    private boolean playingNow = false;

    // Folia 视频模式
    private FrameLayout folia;
    private VideoBackdropView foliaVideo;
    private VinylView normalDisc;
    private FrameLayout normalCoverFrame;
    private ImageView foliaPlay;
    private FoliaStageView foliaLyric;
    private ImageView foliaToggle;
    private ImageView foliaCover;
    private ImageView foliaThumb;
    private TextView foliaTitle, foliaSinger, foliaPos, foliaDur;
    private SeekBar foliaSeek;
    private boolean foliaDragging = false;
    private android.animation.ObjectAnimator squareAnim;
    private boolean foliaOn = false;
    private BackdropVideo backdrop;
    private boolean squareOn = false;
    private SeekBar seekBar;
    private SeekBar appVolumeBar;
    private TextView tvVolPct;
    private ImageView ivAppVol;
    private boolean volDragging = false;

    private BroadcastReceiver receiver;
    private boolean dragging;
    /** 拖完进度条后的一小段保护期：服务端还没处理完 SEEK 前，别被旧进度把滑块拽回去 */
    private long seekGuardAt = 0;
    private long seekGuardPos = 0;
    private String currentRid = "";
    private String currentName = "";
    private String currentSinger = "";
    private long sleepAt = 0;
    private boolean stopAfter = false;
    private long currentPos = 0;

    private static final float[] SPEEDS = new float[]{1f, 1.25f, 1.5f, 2f, 0.75f};
    private int speedIndex = 0;

    private void initAppVolume() {
        if (appVolumeBar == null) return;
        int init = Math.round(MusicService.appVolume(this) * 100f);
        appVolumeBar.setMax(100);
        appVolumeBar.setProgress(init);
        if (tvVolPct != null) tvVolPct.setText(init + "%");
        if (ivAppVol != null) Icons.set(ivAppVol, "volume", 0xCCFFFFFF);
        appVolumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                if (tvVolPct != null) tvVolPct.setText(progress + "%");
                MusicService.setAppVolume(MusicPlayerActivity.this, progress / 100f);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                volDragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                volDragging = false;
                try {
                    Intent i = new Intent(MusicPlayerActivity.this, MusicService.class);
                    i.setAction("APP_VOLUME");
                    i.putExtra("value", sb.getProgress() / 100f);
                    startService(i);
                } catch (Exception ignored) {
                }
            }
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_music_player);
        fitScreen();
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
        appVolumeBar = findViewById(R.id.appVolumeBar);
        tvVolPct = findViewById(R.id.tvVolPct);
        ivAppVol = findViewById(R.id.ivAppVol);
        initAppVolume();
        ivBigCover = findViewById(R.id.ivBigCover);
        lyricView = findViewById(R.id.lyricView);
        ivBackdrop = findViewById(R.id.ivBackdrop);
        aura = findViewById(R.id.aura);
        if (BackdropVideo.hasWallpaper(this)) {
            ivBackdrop.setVisibility(View.GONE);
            backdrop = BackdropVideo.attach(this);
        }
        Icons.set(ivBigCover, "album", 0x99F0D6C6);
        lyricView.setOnSeekListener(ms ->
                seekTo(ms - Math.max(0, lyricView.getOffset())));
        lyricView.setOnOffsetListener(this::showOffsetDialog);
        lyricView.setOnRetryListener(this::forceReloadLyric);
        initLook();
        buildFolia();
        playEnterAnimation();

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        ImageView btnMode = findViewById(R.id.btnMode);
        ImageView btnDl = findViewById(R.id.btnDl);
        Icons.set(btnMode, "video", Icons.TEXT);
        Icons.set(btnDl, "download", Icons.TEXT);
        Glass.apply(btnMode, 20);
        Glass.apply(btnDl, 20);
        Icons.press(btnMode);
        Icons.press(btnDl);
        btnMode.setOnClickListener(v -> {
            if (foliaOn) setFolia(false);
            else showModeSheet();
        });
        btnDl.setOnClickListener(v -> showDownloadSheet());
        setFolia(prefs().getBoolean("folia_mode", false), false);

        // 封面手势统一在 attachCoverGestures() 里挂：以前这里一套、那里一套，彼此打架
        initVinyl();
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

        tvSleep.setOnClickListener(v -> Sheet.show(this, "定时关闭",
                new String[]{"timer", "timer", "clock", "music", "close"},
                new String[]{"15 分钟后暂停", "30 分钟后暂停", "60 分钟后暂停",
                        "播完这首就停", "关闭定时"},
                which -> {
                    int minutes = which == 0 ? 15 : (which == 1 ? 30 : (which == 2 ? 60 : 0));
                    boolean after = which == 3;
                    Intent i = new Intent(this, MusicService.class);
                    i.setAction("SLEEP");
                    i.putExtra("minutes", minutes);
                    i.putExtra("afterTrack", after);
                    startService(i);
                    sleepAt = minutes == 0 ? 0 : System.currentTimeMillis() + minutes * 60_000L;
                    stopAfter = after;
                    updateSleepText();
                    Toast.makeText(this, after ? "这首唱完就停"
                                    : (minutes == 0 ? "已取消定时" : minutes + " 分钟后暂停"),
                            Toast.LENGTH_SHORT).show();
                }));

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
                if (!fromUser) return;
                tvPos.setText(fmt(progress));
                // 拖着进度条就能看到那句歌词，不用先松手再猜
                lyricView.snapTo(progress, false);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                dragging = true;
                // 拖的时候让服务先别接力/切歌，松手定位完再说
                Intent dh = new Intent(MusicPlayerActivity.this, MusicService.class);
                dh.setAction("DRAG_HOLD");
                dh.putExtra("on", true);
                startService(dh);
                tvPos.setTextColor(0xFFFFE0C8);
                tvPos.animate().scaleX(1.12f).scaleY(1.12f).setDuration(140).start();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                dragging = false;
                tvPos.setTextColor(0x99FFFFFF);
                tvPos.animate().scaleX(1f).scaleY(1f).setDuration(180).start();
                seekGuardAt = SystemClock.uptimeMillis() + 900;
                seekGuardPos = sb.getProgress();
                Intent i = new Intent(MusicPlayerActivity.this, MusicService.class);
                i.setAction("SEEK");
                i.putExtra("pos", (long) sb.getProgress());
                startService(i);
            }
        });
    }



    // ==================== Folia 视频播放器 ====================

    /** 平板：内容收窄，封面按屏高放大，别在一整块屏幕中间飘个小方块 */
    private void fitScreen() {
        View content = findViewById(R.id.playerContent);
        // 封面和歌词区都按屏幕算：小屏别顶满，平板别缩成邮票
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int cover = Math.min((int) (sw * 0.68f), Icons.dp(this, 320));
        cover = Math.max(cover, Icons.dp(this, 190));
        View cf = findViewById(R.id.coverFrame);
        if (cf != null) {
            cf.getLayoutParams().width = cover;
            cf.getLayoutParams().height = cover;
            cf.requestLayout();
        }
        View lv = findViewById(R.id.lyricView);
        if (lv != null) {
            int lh = Math.max(Icons.dp(this, 140),
                    Math.min((int) (sh * 0.24f), Icons.dp(this, 280)));
            lv.getLayoutParams().height = lh;
            lv.requestLayout();
        }
        // 播放页永远是「大号手机版式」：平板上一行铺到 700dp 会散架，收到 480dp 居中最好看
        Adaptive.applyWidth(this, content, Adaptive.isLandscape(this) ? 660 : 480);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("player_prefs", MODE_PRIVATE);
    }

    private int dp(int v) {
        return Icons.dp(this, v);
    }

    // ── 摇一摇切歌：手上有空的时候比找按钮快 ──

    private android.hardware.SensorManager sm;
    private android.hardware.SensorEventListener shakeListener;
    private long lastShakeAt;

    private void startShake() {
        if (sm != null || shakeListener != null) return;
        if (!getSharedPreferences("app_prefs", MODE_PRIVATE).getBoolean("shake_on", true)) return;
        sm = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        if (sm == null) return;
        android.hardware.Sensor acc = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER);
        if (acc == null) return;
        shakeListener = new android.hardware.SensorEventListener() {
            private float lx, ly, lz;
            private long lt;

            @Override
            public void onSensorChanged(android.hardware.SensorEvent e) {
                float x = e.values[0], y = e.values[1], z = e.values[2];
                long t = System.currentTimeMillis();
                if (t - lt < 120) {
                    lt = t;
                    lx = x; ly = y; lz = z;
                    return;
                }
                float d = Math.abs(x - lx) + Math.abs(y - ly) + Math.abs(z - lz);
                lx = x; ly = y; lz = z; lt = t;
                if (d > 38 && t - lastShakeAt > 1200) {
                    lastShakeAt = t;
                    send("NEXT");
                    Haptics.step(MusicPlayerActivity.this);
                }
            }

            @Override
            public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {
            }
        };
        sm.registerListener(shakeListener, acc, android.hardware.SensorManager.SENSOR_DELAY_GAME);
    }

    private void stopShake() {
        if (sm != null && shakeListener != null) {
            try {
                sm.unregisterListener(shakeListener);
            } catch (Exception ignored) {
            }
        }
        sm = null;
        shakeListener = null;
    }

    /**
     * 封面上的一套手势（只挂一次，挂在 coverFrame 上，图或唱片都会把触摸冒泡到这里）：
     * 双击暂停/播放 · 左右滑切歌 · 上滑下一首 · 下滑收起播放页 · 长按开关黑胶
     */
    private void attachCoverGestures() {
        View cover = findViewById(R.id.coverFrame);
        if (cover == null) return;
        final GestureDetector gd = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        send("TOGGLE");
                        Haptics.tap(MusicPlayerActivity.this);
                        return true;
                    }

                    @Override
                    public void onLongPress(MotionEvent e) {
                        Haptics.hold(MusicPlayerActivity.this);
                        toggleVinyl();
                    }

                    @Override
                    public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                        if (a == null || b == null) return false;
                        float dx = b.getX() - a.getX();
                        float dy = b.getY() - a.getY();
                        if (Math.abs(dx) >= Math.abs(dy)) {
                            if (Math.abs(dx) > 70 && Math.abs(vx) > 320) {
                                send(dx < 0 ? "NEXT" : "PREV");
                                Haptics.step(MusicPlayerActivity.this);
                                return true;
                            }
                        } else if (Math.abs(dy) > 160 && Math.abs(vy) > 700) {
                            if (dy < 0) send("NEXT");
                            else finish();
                            Haptics.step(MusicPlayerActivity.this);
                            return true;
                        }
                        return false;
                    }
                });
        cover.setOnTouchListener((v, e) -> gd.onTouchEvent(e));

        if (MusicStore.getInt(this, "cover_gesture_tip", 0) == 0) {
            MusicStore.setInt(this, "cover_gesture_tip", 1);
            View mem = findViewById(R.id.tvMemory);
            if (mem == null) return;
            mem.postDelayed(() -> {
                if (isFinishing()) return;
                Toast.makeText(this, "封面：双击暂停 · 左右滑切歌 · 长按开关黑胶",
                        Toast.LENGTH_LONG).show();
            }, 900);
        }
    }

    private void setPillIcon(TextView t, String name, int color) {
        if (t == null) return;
        com.xiaoling.pro.IconDrawable d = new com.xiaoling.pro.IconDrawable(name, color)
                .stroke(1.7f);
        // 之前 13dp 配 11sp 字，在 1080p 屏上缩成一撮，用户截图反馈图标太小；
        // 放大到 18dp 并加粗一点线条，四颗胶囊整体 46dp 高、圆角 23dp，文字 13sp。
        int s = Icons.dp(this, 18);
        d.setBounds(0, 0, s, s);
        t.setCompoundDrawables(d, null, null, null);
        t.setCompoundDrawablePadding(Icons.dp(this, 5));
    }

    private ImageView iconButton(String name, int color) {
        ImageView iv = new ImageView(this);
        Icons.set(iv, name, color);
        iv.setPadding(dp(11), dp(11), dp(11), dp(11));
        Glass.apply(iv, 20);
        Icons.press(iv);
        return iv;
    }

    /** 视频模式整个界面都用代码搭，方便按屏幕尺寸摆位置 */
    private void buildFolia() {
        folia = findViewById(R.id.foliaLayer);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        float density = getResources().getDisplayMetrics().density;

        // 0) 模糊封面铺底：没有视频的时候也有 Folia 那种整屏氛围
        foliaCover = new ImageView(this);
        foliaCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        foliaCover.setAlpha(0.94f);
        folia.addView(foliaCover, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 网点纹理：Folia 的背景像印刷海报，不是纯高斯
        HalftoneView dots = new HalftoneView(this);
        folia.addView(dots, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 1) 视频铺底
        foliaVideo = new VideoBackdropView(this);
        foliaVideo.setVisibility(View.GONE);
        folia.addView(foliaVideo, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 2) 上下压暗，保证字压得住视频
        View scrim = new View(this);
        GradientDrawable sg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x99080605, 0x33080605, 0x66080605, 0xF2080605});
        scrim.setBackground(sg);
        folia.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 3) 顶部只留一个很轻的返回，Folia 的顶栏几乎不存在
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(34), dp(12), 0);
        ImageView back = iconButton("back", 0xCCFFFFFF);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(dp(38), dp(38)));
        folia.addView(top, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // 4) Folia 3D 歌词舞台：歌词悬在空间里，当前句压在最前
        foliaLyric = new FoliaStageView(this);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        llp.topMargin = dp(84);
        llp.bottomMargin = dp(140);
        folia.addView(foliaLyric, llp);
        foliaLyric.setOnRetryListener(this::forceReloadLyric);
        foliaLyric.setOnTapListener(() -> send("TOGGLE"));
        foliaLyric.setOnOffsetLongPressListener(() -> showOffsetDialog(lyricView.getOffset()));
        foliaLyric.setOnSeekListener(ms -> seekTo(ms));
        foliaLyric.setOnVolumeListener(pct -> {
            MusicService.setAppVolume(this, pct / 100f);
            if (appVolumeBar != null && !volDragging) {
                appVolumeBar.setProgress(pct);
                if (tvVolPct != null) tvVolPct.setText(pct + "%");
            }
        });
        foliaLyric.setVolumePercent(Math.round(MusicService.appVolume(this) * 100f));
        foliaLyric.setSongInfo(currentName, currentSinger);

        TextView wordmark = new TextView(this);
        wordmark.setText("F O L I A");
        wordmark.setTextSize(9);
        wordmark.setLetterSpacing(0.36f);
        wordmark.setTextColor(0x4DFFFFFF);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        wlp.topMargin = dp(42);
        folia.addView(wordmark, wlp);

        // 6) 底部：一条胶囊进度 + 两颗玻璃圆钮（官方手机端就是这个布局）
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(16), 0, dp(16), dp(26));

        // 左边这颗是播放/暂停：Folia 页面原来没有播控，只能靠点歌词切歌，这是“播放不理想”的根子
        foliaToggle = iconButton(playingNow ? "pause" : "play", 0xE6FFFFFF);
        ImageView leftDot = foliaToggle;
        leftDot.setOnClickListener(v -> send("TOGGLE"));
        LinearLayout.LayoutParams ldot = new LinearLayout.LayoutParams(dp(46), dp(46));
        ldot.bottomMargin = dp(10);
        bottom.addView(leftDot, ldot);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(6), dp(6), dp(14), dp(6));
        GradientDrawable pg = new GradientDrawable();
        pg.setColor(0x4D000000);
        pg.setCornerRadius(dp(26));
        pg.setStroke(dp(1), 0x1FFFFFFF);
        pill.setBackground(pg);

        foliaThumb = new ImageView(this);
        foliaThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable thumbBg = new GradientDrawable();
        thumbBg.setCornerRadius(dp(16));
        thumbBg.setColor(0x26FFFFFF);
        foliaThumb.setBackground(thumbBg);
        foliaThumb.setClipToOutline(true);
        pill.addView(foliaThumb, new LinearLayout.LayoutParams(dp(38), dp(38)));

        // 官方胶囊里只有封面和时间，歌名不占位置；这两个控件保留但藏起来，状态更新就不用改
        foliaTitle = new TextView(this);
        foliaSinger = new TextView(this);
        foliaPlay = new ImageView(this);
        foliaTitle.setVisibility(View.GONE);
        foliaSinger.setVisibility(View.GONE);
        foliaPlay.setVisibility(View.GONE);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(dp(10), 0, 0, 0);
        foliaPos = new TextView(this);
        foliaPos.setTextSize(9.5f);
        foliaPos.setTextColor(0xCCFFFFFF);
        foliaPos.setText("00:00");
        seekRow.addView(foliaPos);
        foliaSeek = new SeekBar(this);
        foliaSeek.setPadding(0, 0, 0, 0);
        foliaSeek.setMinimumHeight(dp(20));
        foliaSeek.setSplitTrack(false);
        GradientDrawable thumbDot = new GradientDrawable();
        thumbDot.setShape(GradientDrawable.OVAL);
        thumbDot.setColor(0xFFFFFFFF);
        thumbDot.setSize(dp(9), dp(9));
        foliaSeek.setThumb(thumbDot);
        foliaSeek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        foliaSeek.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = dp(8);
        slp.rightMargin = dp(8);
        seekRow.addView(foliaSeek, slp);
        foliaDur = new TextView(this);
        foliaDur.setTextSize(9.5f);
        foliaDur.setTextColor(0x99FFFFFF);
        foliaDur.setText("00:00");
        seekRow.addView(foliaDur);
        pill.addView(seekRow, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        line.addView(pill, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ImageView rightDot = iconButton("list", 0xE6FFFFFF);
        rightDot.setOnClickListener(v -> showFoliaMenu());
        LinearLayout.LayoutParams rdot = new LinearLayout.LayoutParams(dp(46), dp(46));
        rdot.leftMargin = dp(10);
        line.addView(rightDot, rdot);

        bottom.addView(line, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        folia.addView(bottom, blp);

        foliaSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) foliaPos.setText(fmt(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                foliaDragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                foliaDragging = false;
                Intent i = new Intent(MusicPlayerActivity.this, MusicService.class);
                i.setAction("SEEK");
                i.putExtra("pos", (long) sb.getProgress());
                startService(i);
            }
        });
    }

    /** 从封面里提一个暖一点的主色，当歌词高亮的颜色 */
    private static int accentOf(Bitmap b) {
        if (b == null) return 0xFFFFC9A5;
        int w = b.getWidth(), h = b.getHeight();
        if (w <= 0 || h <= 0) return 0xFFFFC9A5;
        long r = 0, g = 0, bl = 0, n = 0;
        int stepX = Math.max(1, w / 18), stepY = Math.max(1, h / 18);
        for (int y = h / 4; y < h * 3 / 4; y += stepY) {
            for (int x = w / 4; x < w * 3 / 4; x += stepX) {
                int px = b.getPixel(x, y);
                r += (px >> 16) & 0xFF;
                g += (px >> 8) & 0xFF;
                bl += px & 0xFF;
                n++;
            }
        }
        if (n == 0) return 0xFFFFC9A5;
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(
                android.graphics.Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n)), hsv);
        // 封面太灰/太黑的时候往暖色拉一把，保证字压得住背景
        hsv[1] = Math.min(0.80f, Math.max(0.42f, hsv[1] * 1.45f));
        hsv[2] = Math.min(0.99f, Math.max(0.70f, hsv[2]));
        return android.graphics.Color.HSVToColor(hsv);
    }

    /** 取封面位图：黑胶唱片、模糊底图都用它 */
    private void loadCoverBitmap(final String url, final java.util.function.Consumer<Bitmap> cb) {
        if (url == null || url.isEmpty() || cb == null) return;
        new Thread(() -> {
            Bitmap bmp = null;
            try {
                bmp = com.bumptech.glide.Glide.with(getApplicationContext())
                        .asBitmap().load(url).override(520, 520).submit().get();
            } catch (Exception ignored) {
            }
            final Bitmap out = bmp;
            runOnUiThread(() -> cb.accept(out));
        }).start();
    }

    private void showModeSheet() {
        Sheet.show(this, "播放器模式",
                new String[]{"album", "video", "wave", "camera", "close"},
                new String[]{"Folia 视频舞台", "普通播放器", "黑胶唱片", "换一段底色视频", "移除底色视频"},
                which -> {
                    if (which == 0) {
                        stopVinyl();
                        setFolia(true, true);
                    } else if (which == 1) {
                        setFolia(false);
                        stopVinyl();
                    } else if (which == 2) {
                        setFolia(false);
                        startVinyl();
                    } else if (which == 3) {
                        pickVideo();
                    } else {
                        prefs().edit().remove("folia_video").apply();
                        applyBgVideo();
                        Toast.makeText(this, "已移除视频底色", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    /** 右下角那颗圆钮：模式、底色、下载都在这里，顶栏就能保持干净 */
    private void showFoliaMenu() {
        Sheet.show(this, "Folia",
                new String[]{"album", "video", "layers", "camera", "download", "close"},
                new String[]{"切换普通播放器", "换一段底色视频", "黑胶唱片",
                        "移除底色视频", "下载这首", "收藏 / 取消收藏"},
                which -> {
                    if (which == 0) setFolia(false);
                    else if (which == 1) pickVideo();
                    else if (which == 2) {
                        setFolia(false);
                        startVinyl();
                    } else if (which == 3) {
                        prefs().edit().remove("folia_video").apply();
                        applyBgVideo();
                        Toast.makeText(this, "已移除底色视频", Toast.LENGTH_SHORT).show();
                    } else if (which == 4) {
                        showDownloadSheet();
                    } else {
                        if (currentRid.isEmpty()) return;
                        boolean added = MusicStore.toggleFavorite(this, currentRid, currentName, currentSinger);
                        Toast.makeText(this, added ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void setFolia(boolean on) {
        setFolia(on, true);
    }

    private void setFolia(boolean on, boolean animate) {
        if (aura != null) aura.setVisibility(on ? View.GONE : View.VISIBLE);
        if (folia == null) return;
        foliaOn = on;
        prefs().edit().putBoolean("folia_mode", on).apply();
        View normal = findViewById(R.id.normalLayer);
        normal.setVisibility(on ? View.GONE : View.VISIBLE);
        folia.setVisibility(on ? View.VISIBLE : View.GONE);
        if (normalDisc != null) normalDisc.setSpinning(!on && playingNow);
        if (on) {
            applyBgVideo();
            syncFolia();
            if (playingNow) startSquare();
            folia.setAlpha(animate ? 0f : 1f);
            if (animate) folia.animate().alpha(1f).setDuration(280).start();
        } else {
            stopBgVideo();
            stopSquare();
            normal.setAlpha(animate ? 0f : 1f);
            if (animate) normal.animate().alpha(1f).setDuration(280).start();
        }
    }

    /** 底层视频：用户导入的那段，静音循环播放 */
    private void applyBgVideo() {
        if (foliaVideo == null) return;
        String u = prefs().getString("folia_video", "");
        if (!foliaOn || u == null || u.isEmpty()) {
            foliaVideo.pause();
            if (u == null || u.isEmpty()) foliaVideo.setVisibility(View.GONE);
            return;
        }
        foliaVideo.setVisibility(View.VISIBLE);
        foliaVideo.setVideo(Uri.parse(u));
        foliaVideo.resume();
    }

    private void stopBgVideo() {
        if (foliaVideo != null) foliaVideo.pause();
    }

    /** 方形封面慢转：暂停时也停住，不是空转 */
    private void startSquare() {
        if (squareAnim == null) return;
        if (squareOn) return;
        squareOn = true;
        squareAnim.start();
    }

    private void stopSquare() {
        if (squareAnim != null && squareOn) {
            squareAnim.pause();
            squareOn = false;
        }
    }

    /** 把当前歌的信息同步到视频模式那一套控件 */
    private void syncFolia() {
        if (folia == null) return;
        foliaTitle.setText(currentName.isEmpty() ? "未在播放" : currentName);
        foliaSinger.setText(currentSinger);
        if (currentCover == null || currentCover.isEmpty()) {
            if (foliaLyric != null) foliaLyric.setCover(null);
        } else {
            loadCoverBitmap(currentCover, bmp -> {
                if (bmp == null) return;
                if (normalDisc != null) {
                    normalDisc.setCover(bmp);
                    normalDisc.setAccent(accentOf(bmp));
                }
                if (foliaThumb != null) foliaThumb.setImageBitmap(bmp);
                if (foliaLyric != null) {
                    foliaLyric.setAccent(accentOf(bmp));
                    foliaLyric.setCover(bmp);
                }
                if (foliaCover != null) {
                    new Thread(() -> {
                        final Bitmap soft = BlurUtil.blur(bmp, 34);
                        runOnUiThread(() -> {
                            if (foliaCover != null && soft != null) {
                                foliaCover.setImageBitmap(soft);
                                android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
                                cm.setSaturation(1.55f);
                                android.graphics.ColorMatrix bright = new android.graphics.ColorMatrix(
                                        new float[]{
                                                1.08f, 0, 0, 0, 8,
                                                0, 1.06f, 0, 0, 6,
                                                0, 0, 1.04f, 0, 4,
                                                0, 0, 0, 1, 0});
                                cm.postConcat(bright);
                                foliaCover.setColorFilter(
                                        new android.graphics.ColorMatrixColorFilter(cm));
                            }
                        });
                    }).start();
                }
            });
        }
        if (foliaLyric != null && boundRid.isEmpty()) foliaLyric.setEmpty();
    }

    private void pickVideo() {
        // 用自建相册选视频，不再弹系统文件管理器
        Intent i = new Intent(this, GalleryPickerActivity.class);
        i.putExtra(GalleryPickerActivity.EXTRA_VIDEO, true);
        startActivityForResult(i, REQ_VIDEO);
        Toast.makeText(this, "选一段视频当底色", Toast.LENGTH_SHORT).show();
    }

    private static final int REQ_VIDEO = 88;

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VIDEO && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            prefs().edit().putString("folia_video", uri.toString()).apply();
            applyBgVideo();
            Toast.makeText(this, "视频底色已更新", Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== 下载 ====================

    private void showDownloadSheet() {
        Sheet.show(this, "下载与底色",
                new String[]{"download", "edit", "video", "close"},
                new String[]{"下载这首歌（音频）", "下载歌词 .lrc", "换一段底色视频", "移除底色视频"},
                which -> {
                    if (which == 0) downloadSong();
                    else if (which == 1) downloadLrc();
                    else if (which == 2) pickVideo();
                    else {
                        prefs().edit().remove("folia_video").apply();
                        applyBgVideo();
                        Toast.makeText(this, "已移除视频底色", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void downloadSong() {
        if (currentRid.isEmpty()) {
            Toast.makeText(this, "还没在播放歌", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "开始下载：" + currentName, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                MusicApi.Stream st = MusicApi.resolveStream(currentRid, UserProfile.quality(MusicPlayerActivity.this));
                String file = currentName + st.ext();
                DownloadUtil.download(MusicPlayerActivity.this, st.url, file,
                        st.mime(), new DownloadUtil.Callback() {
                            @Override
                            public void onDone(String path) {
                                runOnUiThread(() -> Toast.makeText(MusicPlayerActivity.this,
                                        "已保存：" + path, Toast.LENGTH_LONG).show());
                            }

                            @Override
                            public void onError(String msg) {
                                runOnUiThread(() -> Toast.makeText(MusicPlayerActivity.this,
                                        "下载失败：" + msg, Toast.LENGTH_SHORT).show());
                            }
                        });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MusicPlayerActivity.this,
                        "这首歌没有可用音源", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void downloadLrc() {
        if (currentRid.isEmpty()) return;
        MusicMeta.Info info = MusicMeta.cached(currentRid);
        if (info == null || info.lyric == null || info.lyric.isEmpty()) {
            Toast.makeText(this, "这首歌还没拿到歌词", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[ti:").append(currentName).append("]\n");
        sb.append("[ar:").append(currentSinger).append("]\n");
        sb.append("[by:小灵 Pro]\n");
        for (String[] l : info.lyric) {
            long t = 0;
            try {
                t = Long.parseLong(l[0]);
            } catch (Exception ignored) {
            }
            sb.append(String.format(Locale.US, "[%02d:%05.2f]", t / 60000, (t % 60000) / 1000f))
                    .append(l[1]).append("\n");
        }
        DownloadUtil.saveText(this, currentName + ".lrc", sb.toString());
    }

    /** 统一跳转：进度条、歌词、播放内核一起动 */
    private void seekTo(long ms) {
        long target = Math.max(0, ms);
        seekGuardAt = SystemClock.uptimeMillis() + 900;
        seekGuardPos = target;
        Intent si = new Intent(this, MusicService.class);
        si.setAction("SEEK");
        si.putExtra("pos", target);
        startService(si);
        seekBar.setProgress((int) target);
        tvPos.setText(fmt(target));
        lyricView.jumpTo(target, true);
        if (foliaSeek != null) {
            foliaSeek.setProgress((int) target);
            foliaPos.setText(fmt(target));
        }
        if (foliaLyric != null) foliaLyric.resetPosition(target, true);
        Toast.makeText(this, "已跳到 " + fmt(target), Toast.LENGTH_SHORT).show();
    }

    /** 封面统一走玻璃黑胶盘：进页面就在，不再需要切模式 */
    private void initVinyl() {
        startVinyl();
    }

    /** 长按封面：收藏 / 取消收藏（唱片已是默认形态，长按留给更常用的收藏） */
    private void toggleVinyl() {
        if (currentRid == null || currentRid.isEmpty()) return;
        boolean added = MusicStore.toggleFavorite(this, currentRid, currentName, currentSinger);
        Icons.set(btnFav, "heart", MusicStore.isFavorite(this, currentRid) ? 0xFFFF5C8A : 0xFF8FB6CB);
        Haptics.done(this);
        Toast.makeText(this, added ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
    }

    /** 懒创建唱片盘：整张封面圆形裁切后按圆心旋转，方角永远戳不出圆框 */
    private void ensureDisc() {
        if (normalCoverFrame == null) return;
        if (normalDisc == null) {
            normalCoverFrame.setBackground(null);
            normalDisc = new VinylView(this);
            normalDisc.setLabelRatio(0.78f);
            normalCoverFrame.addView(normalDisc, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            if (currentCover != null && !currentCover.isEmpty()) {
                loadCoverBitmap(currentCover, bmp -> {
                    if (bmp != null && normalDisc != null) {
                        normalDisc.setCover(bmp);
                        normalDisc.setAccent(accentOf(bmp));
                    }
                });
            }
        }
        if (ivBigCover != null) ivBigCover.setVisibility(View.GONE);
        normalCoverFrame.setBackground(null);
        normalDisc.setVisibility(View.VISIBLE);
    }

    private void startVinyl() {
        ensureDisc();
        if (normalDisc != null) normalDisc.setSpinning(playingNow && !foliaOn);
    }

    private void stopVinyl() {
        if (normalDisc != null) normalDisc.setSpinning(false);
    }

    @Override
    protected void onDestroy() {
        stopVinyl();
        stopSquare();
        if (backdrop != null) backdrop.release();
        if (foliaVideo != null) foliaVideo.release();
        super.onDestroy();
    }

    /** 进播放页的动效：封面从略小放大、歌词上浮、按钮渐次亮起 */
    private void playEnterAnimation() {
        View discView = normalDisc != null ? normalDisc : ivBigCover;
        if (discView != null) {
            discView.setAlpha(0f);
            discView.setScaleX(0.9f);
            discView.setScaleY(0.9f);
            discView.animate().alpha(1f).scaleX(1f).scaleY(1f)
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

        normalCoverFrame = findViewById(R.id.coverFrame);
        ensureDisc();
        Glass.apply(findViewById(R.id.btnBack), 20);
        Glass.apply(findViewById(R.id.btnFav), 20);
        Glass.apply(findViewById(R.id.btnLoop), 23);
        Glass.apply(findViewById(R.id.btnSpeed), 23);
        Glass.apply(findViewById(R.id.btnSleep), 23);
        Glass.apply(findViewById(R.id.btnShare), 23);
        Glass.apply(findViewById(R.id.btnPrev), 28);
        Glass.apply(findViewById(R.id.btnNext), 28);

        for (int id : new int[]{R.id.btnBack, R.id.btnFav, R.id.btnPrev, R.id.btnNext,
                R.id.btnLoop, R.id.btnSpeed, R.id.btnSleep, R.id.btnShare, R.id.btnPlay}) {
            Icons.press(findViewById(id));
        }

        attachCoverGestures();

        // 长按歌名复制「歌名 - 歌手」，发群里点歌很顺手
        View titleRow = findViewById(R.id.tvTitle);
        if (titleRow != null) {
            titleRow.setOnLongClickListener(v -> {
                if (currentName.isEmpty()) return true;
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("song",
                            currentName + " - " + currentSinger));
                    Haptics.done(MusicPlayerActivity.this);
                    Toast.makeText(this, "已复制歌名", Toast.LENGTH_SHORT).show();
                }
                return true;
            });
        }

        // 三颗文字胶囊配上图标，纯文字排一行太像设置项
        setPillIcon(tvLoop, "loop", 0xD9FFC49B);
        setPillIcon(tvSpeed, "speed", 0xD9FFC49B);
        setPillIcon(tvSleep, "timer", 0xD9FFC49B);

        // 读屏要点得出来「这是什么按钮」，不然只能念「图片」
        String[][] desc = {
                {"btnBack", "返回"}, {"btnFav", "收藏"}, {"btnPrev", "上一首"},
                {"btnNext", "下一首"}, {"btnLoop", "播放模式"}, {"btnSpeed", "倍速"},
                {"btnSleep", "定时关闭"}, {"btnShare", "分享"}, {"btnPlay", "播放暂停"},
                {"ivBigCover", "专辑封面"}};
        int[] ids = {R.id.btnBack, R.id.btnFav, R.id.btnPrev, R.id.btnNext, R.id.btnLoop,
                R.id.btnSpeed, R.id.btnSleep, R.id.btnShare, R.id.btnPlay, R.id.ivBigCover};
        for (int i = 0; i < ids.length; i++) {
            View v = findViewById(ids[i]);
            if (v != null) v.setContentDescription(desc[i][1]);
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
                currentCover = info.cover;
                syncFolia();
                ensureDisc();
                if (normalDisc != null) {
                    loadCoverBitmap(info.cover, bmp -> {
                        if (bmp != null && rid.equals(boundRid) && normalDisc != null) {
                            normalDisc.setCover(bmp);
                            normalDisc.setAccent(accentOf(bmp));
                            normalDisc.kick();
                        }
                    });
                }
                applyBackdrop(info.cover);
            }
            if (info.lyric != null && !info.lyric.isEmpty()) {
                lyricView.setLyric(info.lyric, info.source == null ? "" : info.source);
                if (foliaLyric != null) {
                    foliaLyric.setLyric(info.lyric, info.source == null ? "" : info.source);
                }
                // 缓存命中时歌词可能在第一条进度广播前就装好，直接定位到当前位置，不滚动追帧
                // （用预测钟此刻的位置，而不是上一条广播里的旧位置，否则等于把钟拨慢半拍）
                lyricView.snapTo(lyricView.positionNow(), playingNow);
                if (foliaLyric != null) foliaLyric.resetPosition(foliaLyric.positionNow(), true);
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
                    lyricView.snapTo(lyricView.positionNow(), playingNow);
                    if (foliaLyric != null) {
                        foliaLyric.setLyric(again.lyric, again.source == null ? "" : again.source);
                        foliaLyric.resetPosition(foliaLyric.positionNow(), true);
                    }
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
        Sheet.show(this, "歌词 · " + (currentOffset == 0 ? "已同步" : (currentOffset > 0 ? "+" : "") + currentOffset + "ms"),
                new String[]{"link", "share", "next", "prev", "loop", "plus", "minus"},
                new String[]{"复制这句歌词", "分享这句歌词", "歌词快了，往后 0.5 秒",
                        "歌词慢了，往前 0.5 秒", "恢复同步", "字号变大", "字号变小"},
                which -> {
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
                        share.putExtra(Intent.EXTRA_TEXT, line + "\n—— " + currentSinger + "《" + currentName + "》");
                        startActivity(Intent.createChooser(share, "分享歌词"));
                        return;
                    }
                    int off = lyricView.getOffset();
                    if (which == 2) off += 500;
                    else if (which == 3) off -= 500;
                    else if (which == 4) off = 0;
                    else if (which == 5) {
                        float sc = Math.min(2.0f, lyricView.getScale() + 0.1f);
                        lyricView.setScale(sc);
                        if (foliaLyric != null) foliaLyric.setScale(sc);
                        return;
                    } else {
                        float sc = Math.max(0.8f, lyricView.getScale() - 0.1f);
                        lyricView.setScale(sc);
                        if (foliaLyric != null) foliaLyric.setScale(sc);
                        return;
                    }
                    lyricView.setOffset(off);
                    if (foliaLyric != null) foliaLyric.setOffset(off);
                    saveOffset(rid, off);
                    Toast.makeText(this, off == 0 ? "已恢复同步" : "歌词偏移 " + (off > 0 ? "+" : "") + off + "ms",
                            Toast.LENGTH_SHORT).show();
                });
    }

    private void saveOffset(String rid, int off) {
        if (rid == null || rid.isEmpty()) return;
        getSharedPreferences("lyric_off", MODE_PRIVATE).edit().putInt(rid, off).apply();
        // 桌面悬浮歌词在 LyricService 里跑，通知它立刻换上新偏移，不用等下一首才生效
        try {
            Intent it = new Intent(LyricService.ACTION_LYRIC_OFFSET);
            it.setPackage(getPackageName());
            it.putExtra("rid", rid);
            it.putExtra("offset", off);
            sendBroadcast(it);
        } catch (Exception ignored) {
        }
    }

    private int offsetOf(String rid) {
        if (rid == null || rid.isEmpty()) return 0;
        return getSharedPreferences("lyric_off", MODE_PRIVATE).getInt(rid, 0);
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
            final int tint = accentOf(src);
            runOnUiThread(() -> {
                ivBackdrop.setImageBitmap(blur);
                ivBackdrop.animate().alpha(0.55f).setDuration(420).start();
                if (aura != null) aura.setColor(tint);
                try {
                    getWindow().setBackgroundDrawable(
                            new android.graphics.drawable.BitmapDrawable(getResources(), blur));
                } catch (Exception ignored) {
                }
            });
        }).start();
    }

    private void send(String action) {
        if ("TOGGLE".equals(action)) AiBubbleService.noteMusicUserToggle(this);
        else if ("PAUSE".equals(action)) AiBubbleService.noteMusicUserPause();
        else AiBubbleService.noteMusicUserResume();
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        startService(i);
    }

    @Override
    protected void onStart() {
        super.onStart();
        float tk = Adaptive.typeScaleFor(this);
        if (tk > 1.001f) {
            View root = findViewById(android.R.id.content);
            if (root != null) root.post(() -> Adaptive.typeScale(root, tk));
        }
        startShake();
        boundRid = "";
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String err = intent.getStringExtra("error");
                if (err != null && !err.isEmpty()) {
                    Toast.makeText(MusicPlayerActivity.this, err, Toast.LENGTH_SHORT).show();
                }
                // 纯报错广播不带状态字段：别拿默认值把按钮图标冲成「播放」
                if (!intent.hasExtra("want")) return;
                boolean playing = intent.getBooleanExtra("playing", false);
                boolean want = intent.getBooleanExtra("want", playing);
                long pos = intent.getLongExtra("pos", 0);
                long dur = intent.getLongExtra("dur", 0);
                // 服务端采样时刻：预测钟从这里往前外推，广播晚到多少都不影响
                long at = intent.getLongExtra("at", 0);
                currentPos = pos;
                // 刚松手的那 0.9 秒里，如果广播还是拖动前的旧位置，界面先按住目标位置
                long uiPos = pos;
                if (!dragging && SystemClock.uptimeMillis() < seekGuardAt
                        && Math.abs(pos - seekGuardPos) > 1200) {
                    uiPos = seekGuardPos;
                }
                int loop = intent.getIntExtra("loop", 0);
                float speed = intent.getFloatExtra("speed", 1f);
                if (intent.hasExtra("appVol")) {
                    int vp = Math.round(intent.getFloatExtra("appVol", 1f) * 100f);
                    if (foliaLyric != null) foliaLyric.setVolumePercent(vp);
                    if (!volDragging && appVolumeBar != null) {
                        appVolumeBar.setProgress(vp);
                        if (tvVolPct != null) tvVolPct.setText(vp + "%");
                    }
                }
                sleepAt = intent.getLongExtra("sleepAt", sleepAt);
                stopAfter = intent.getBooleanExtra("stopAfter", stopAfter);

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
                    TextView mem = findViewById(R.id.tvMemory);
                    if (mem != null) {
                        String line = MusicMemory.line(MusicPlayerActivity.this, rid);
                        mem.setText(line.isEmpty() ? "" : "第一次听它 · " + line);
                        mem.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    Icons.set(btnFav, "heart", MusicStore.isFavorite(MusicPlayerActivity.this, rid) ? 0xFFFF5C8A : 0xFF8FB6CB);
                    if (!rid.equals(boundRid)) {
                        boundRid = rid;
                        lyricView.clear();          // 先清掉上一首，避免异步回调被覆盖
                        if (foliaLyric != null) {
                            foliaLyric.clear();
                            foliaLyric.setCover(null);
                        }
                        ivBigCover.setImageDrawable(null); // 封面也先清空，避免串上一首封面
                        if (normalDisc != null) normalDisc.setCover(null);
                        currentCover = "";
                        syncFolia();
                        lyricView.setOffset(offsetOf(rid));
                        if (foliaLyric != null) foliaLyric.setOffset(offsetOf(rid));
                        bindMeta(rid);
                    }
                }
                // 图标用 want：切歌解析/缓冲那零点几秒也算「想让它播」，图标不闪回播放键
                Icons.set(btnPlay, want ? "pause" : "play", 0xFF5A2A34);
                tvLoop.setText(loop == 1 ? "单曲循环" : (loop == 2 ? "随机播放" : "顺序播放"));
                setPillIcon(tvLoop, loop == 1 ? "one" : (loop == 2 ? "shuffle" : "loop"), 0xD9FFC49B);
                speedIndex = speedIndexOf(speed);
                tvSpeed.setText(formatSpeed(speed));

                long atEff = (uiPos == pos && at > 0) ? at : SystemClock.uptimeMillis();
                lyricView.setSpeed(speed);
                lyricView.setPosition(uiPos, playing, atEff);
                if (foliaLyric != null) foliaLyric.setSpeed(speed);
                playingNow = playing;
                if (normalDisc != null) normalDisc.setSpinning(playing && !foliaOn);
                if (aura != null) aura.setPlaying(want);
                if (foliaOn) {
                    if (foliaLyric != null) foliaLyric.setPosition(uiPos, playing, atEff);
                    if (foliaTitle != null) foliaTitle.setText(currentName.isEmpty() ? "未在播放" : currentName);
                    if (foliaSinger != null) foliaSinger.setText(currentSinger);
                    if (foliaLyric != null) foliaLyric.setSongInfo(currentName, currentSinger);
                    if (foliaPlay != null) Icons.set(foliaPlay, want ? "pause" : "play", 0xFF5A2A34);
                    if (foliaToggle != null) Icons.set(foliaToggle, want ? "pause" : "play", 0xE6FFFFFF);
                    if (foliaLyric != null) foliaLyric.setDuration(dur);
                    if (foliaSeek != null) {
                        foliaSeek.setMax((int) Math.max(dur, 1));
                        if (!foliaDragging) {
                            foliaSeek.setProgress((int) uiPos);
                            foliaPos.setText(fmt(uiPos));
                        }
                        foliaDur.setText(fmt(dur));
                    }
                    if (playing) startSquare();
                    else stopSquare();
                }

                if (!dragging) {
                    seekBar.setMax((int) Math.max(dur, 1));
                    seekBar.setProgress((int) uiPos);
                    tvPos.setText(fmt(uiPos));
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
        Intent req = new Intent(this, MusicService.class);
        req.setAction("REQUEST_STATE");
        startService(req);
        if (backdrop != null) backdrop.resume();
        if (foliaOn) applyBgVideo();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopShake();
        stopBgVideo();
        if (backdrop != null) backdrop.pause();
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
            receiver = null;
        }
    }

    private void updateSleepText() {
        if (stopAfter) {
            tvSleep.setText("唱完就停");
            return;
        }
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

    /** 让本地倍速档位和服务里实际生效的速度对齐，避免进页后点一下跳错档 */
    private int speedIndexOf(float s) {
        int best = 0;
        float bestDiff = Float.MAX_VALUE;
        for (int i = 0; i < SPEEDS.length; i++) {
            float d = Math.abs(SPEEDS[i] - s);
            if (d < bestDiff) {
                bestDiff = d;
                best = i;
            }
        }
        return best;
    }

    private String fmt(long ms) {
        long total = ms / 1000;
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60);
    }

}