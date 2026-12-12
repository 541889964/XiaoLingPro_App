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
import android.view.Gravity;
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
    private android.animation.ObjectAnimator vinylAnim;
    private LyricView lyricView;
    private String boundRid = "";
    private String currentCover = "";
    private boolean playingNow = false;

    // Folia 视频模式
    private FrameLayout folia;
    private com.google.android.exoplayer2.ui.PlayerView foliaVideo;
    private com.google.android.exoplayer2.ExoPlayer bgPlayer;
    private VinylView normalDisc;
    private FrameLayout normalCoverFrame;
    private ImageView foliaPlay, foliaMode, foliaDl;
    private FoliaStageView foliaLyric;
    private ImageView foliaCover;
    private ImageView foliaThumb;
    private TextView foliaTitle, foliaSinger, foliaPos, foliaDur;
    private SeekBar foliaSeek;
    private android.animation.ObjectAnimator squareAnim;
    private boolean foliaOn = false;
    private BackdropVideo backdrop;
    private boolean squareOn = false;
    private SeekBar seekBar;

    private BroadcastReceiver receiver;
    private boolean dragging;
    private String currentRid = "";
    private String currentName = "";
    private String currentSinger = "";
    private String bgUri = "";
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

        tvSleep.setOnClickListener(v -> Sheet.show(this, "定时关闭",
                new String[]{"timer", "timer", "clock", "close"},
                new String[]{"15 分钟后暂停", "30 分钟后暂停", "60 分钟后暂停", "关闭定时"},
                which -> {
                    int minutes = which == 0 ? 15 : (which == 1 ? 30 : (which == 2 ? 60 : 0));
                    Intent i = new Intent(this, MusicService.class);
                    i.setAction("SLEEP");
                    i.putExtra("minutes", minutes);
                    startService(i);
                    sleepAt = minutes == 0 ? 0 : System.currentTimeMillis() + minutes * 60_000L;
                    updateSleepText();
                    Toast.makeText(this, minutes == 0 ? "已取消定时" : minutes + " 分钟后暂停",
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



    // ==================== Folia 视频播放器 ====================

    private SharedPreferences prefs() {
        return getSharedPreferences("player_prefs", MODE_PRIVATE);
    }

    private int dp(int v) {
        return Icons.dp(this, v);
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
        foliaCover.setAlpha(0.92f);
        folia.addView(foliaCover, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 1) 视频铺底
        foliaVideo = new com.google.android.exoplayer2.ui.PlayerView(this);
        foliaVideo.setUseController(false);
        foliaVideo.setResizeMode(
                com.google.android.exoplayer2.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
        foliaVideo.setShutterBackgroundColor(0x00000000);
        folia.addView(foliaVideo, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 2) 上下压暗，保证字压得住视频
        View scrim = new View(this);
        GradientDrawable sg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x99080605, 0x33080605, 0x66080605, 0xF2080605});
        scrim.setBackground(sg);
        folia.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 3) 顶部：返回 / 回普通模式 / 下载
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(36), dp(14), 0);
        ImageView back = iconButton("back", Icons.TEXT);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(dp(42), dp(42)));
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        foliaMode = iconButton("list", Icons.TEXT);
        foliaMode.setOnClickListener(v -> setFolia(false));
        top.addView(foliaMode, new LinearLayout.LayoutParams(dp(42), dp(42)));
        foliaDl = iconButton("download", Icons.TEXT);
        foliaDl.setOnClickListener(v -> showDownloadSheet());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(42), dp(42));
        dlp.leftMargin = dp(8);
        top.addView(foliaDl, dlp);
        folia.addView(top, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // 4) Folia 3D 歌词舞台：歌词悬在空间里，当前句压在最前
        foliaLyric = new FoliaStageView(this);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        llp.topMargin = dp(84);
        llp.bottomMargin = dp(150);
        folia.addView(foliaLyric, llp);
        foliaLyric.setOnRetryListener(this::forceReloadLyric);
        foliaLyric.setOnTapListener(() -> send("TOGGLE"));

        TextView wordmark = new TextView(this);
        wordmark.setText("F O L I A");
        wordmark.setTextSize(10);
        wordmark.setLetterSpacing(0.32f);
        wordmark.setTextColor(0x66FFFFFF);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        wlp.topMargin = dp(48);
        folia.addView(wordmark, wlp);

        // 6) 底部胶囊控制条：Folia 只有这一条，不抢歌词的戏
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(14), 0, dp(14), dp(22));

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), dp(9), dp(12), dp(9));
        GradientDrawable pg = new GradientDrawable();
        pg.setColor(0x52000000);
        pg.setCornerRadius(dp(30));
        pg.setStroke(dp(1), 0x22FFFFFF);
        pill.setBackground(pg);

        foliaThumb = new ImageView(this);
        foliaThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable thumbBg = new GradientDrawable();
        thumbBg.setShape(GradientDrawable.OVAL);
        thumbBg.setColor(0x26FFFFFF);
        foliaThumb.setBackground(thumbBg);
        foliaThumb.setClipToOutline(true);
        pill.addView(foliaThumb, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setPadding(dp(10), 0, dp(10), 0);
        pill.addView(meta, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        foliaTitle = new TextView(this);
        foliaTitle.setTextSize(14.5f);
        foliaTitle.setTextColor(0xFFFDF8F4);
        foliaTitle.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));
        foliaTitle.setSingleLine(true);
        foliaTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        foliaTitle.setText("未在播放");
        meta.addView(foliaTitle);

        foliaSinger = new TextView(this);
        foliaSinger.setTextSize(10.5f);
        foliaSinger.setTextColor(0x99FFFFFF);
        foliaSinger.setSingleLine(true);
        meta.addView(foliaSinger);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(0, dp(3), 0, 0);
        foliaPos = new TextView(this);
        foliaPos.setTextSize(8.5f);
        foliaPos.setTextColor(0x80FFFFFF);
        foliaPos.setText("00:00");
        seekRow.addView(foliaPos);
        foliaSeek = new SeekBar(this);
        foliaSeek.setPadding(0, 0, 0, 0);
        foliaSeek.setMinimumHeight(dp(18));
        foliaSeek.setSplitTrack(false);
        GradientDrawable thumbDot = new GradientDrawable();
        thumbDot.setShape(GradientDrawable.OVAL);
        thumbDot.setColor(0xFFFFC9A5);
        thumbDot.setSize(dp(8), dp(8));
        foliaSeek.setThumb(thumbDot);
        foliaSeek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFFC9A5));
        foliaSeek.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = dp(6);
        slp.rightMargin = dp(6);
        seekRow.addView(foliaSeek, slp);
        foliaDur = new TextView(this);
        foliaDur.setTextSize(8.5f);
        foliaDur.setTextColor(0x80FFFFFF);
        foliaDur.setText("00:00");
        seekRow.addView(foliaDur);
        meta.addView(seekRow);

        foliaPlay = new ImageView(this);
        Icons.set(foliaPlay, "play", 0xFF3A1E12);
        foliaPlay.setPadding(dp(11), dp(11), dp(11), dp(11));
        GradientDrawable playBg = new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL);
        playBg.setColor(0xFFFFC9A5);
        foliaPlay.setBackground(playBg);
        Icons.press(foliaPlay);
        foliaPlay.setOnClickListener(v -> send("TOGGLE"));
        pill.addView(foliaPlay, new LinearLayout.LayoutParams(dp(44), dp(44)));

        bottom.addView(pill, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        ImageView more = iconButton("spark", Icons.TEXT);
        more.setOnClickListener(v -> showModeSheet());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(44), dp(44));
        mlp.gravity = Gravity.END;
        mlp.topMargin = dp(10);
        bottom.addView(more, mlp);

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
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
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

    private void setFolia(boolean on) {
        setFolia(on, true);
    }

    private void setFolia(boolean on, boolean animate) {
        if (folia == null) return;
        foliaOn = on;
        prefs().edit().putBoolean("folia_mode", on).apply();
        View normal = findViewById(R.id.normalLayer);
        normal.setVisibility(on ? View.GONE : View.VISIBLE);
        folia.setVisibility(on ? View.VISIBLE : View.GONE);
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
        Icons.set(foliaMode, "list", Icons.TEXT);
    }

    /** 底层视频：用户导入的那段，静音循环播放 */
    private void applyBgVideo() {
        if (foliaVideo == null) return;
        if (!foliaOn) {
            if (bgPlayer != null) {
                try {
                    bgPlayer.stop();
                } catch (Exception ignored) {
                }
            }
            return;
        }
        String u = prefs().getString("folia_video", "");
        if (u == null || u.isEmpty()) {
            if (bgPlayer != null) bgPlayer.stop();
            foliaVideo.setVisibility(View.GONE);
            return;
        }
        if (u.equals(bgUri) && bgPlayer != null) {
            foliaVideo.setVisibility(View.VISIBLE);
            bgPlayer.setPlayWhenReady(true);
            return;
        }
        bgUri = u;
        foliaVideo.setVisibility(View.VISIBLE);
        try {
            if (bgPlayer == null) {
                bgPlayer = new com.google.android.exoplayer2.ExoPlayer.Builder(this).build();
                bgPlayer.setRepeatMode(com.google.android.exoplayer2.Player.REPEAT_MODE_ONE);
                bgPlayer.setVolume(0f);
                foliaVideo.setPlayer(bgPlayer);
            }
            bgPlayer.setMediaItem(com.google.android.exoplayer2.MediaItem.fromUri(Uri.parse(u)));
            bgPlayer.prepare();
            bgPlayer.setPlayWhenReady(true);
        } catch (Exception e) {
            Toast.makeText(this, "视频打不开，换一段试试", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopBgVideo() {
        if (bgPlayer != null) {
            try {
                bgPlayer.setPlayWhenReady(false);
            } catch (Exception ignored) {
            }
        }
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
        if (currentCover != null && !currentCover.isEmpty()) {
            loadCoverBitmap(currentCover, bmp -> {
                if (bmp == null) return;
                if (normalDisc != null) normalDisc.setCover(bmp);
                if (foliaThumb != null) foliaThumb.setImageBitmap(bmp);
                if (foliaLyric != null) foliaLyric.setAccent(accentOf(bmp));
                if (foliaCover != null) {
                    new Thread(() -> {
                        final Bitmap soft = BlurUtil.blur(bmp, 34);
                        runOnUiThread(() -> {
                            if (foliaCover != null && soft != null) foliaCover.setImageBitmap(soft);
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
                        bgUri = "";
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
                String url = MusicApi.resolve(currentRid, UserProfile.quality(MusicPlayerActivity.this));
                final boolean aac = url.contains(".m4a") || url.contains("aac");
                String file = currentName + (aac ? ".m4a" : ".mp3");
                DownloadUtil.download(MusicPlayerActivity.this, url, file,
                        aac ? "audio/mp4" : "audio/mpeg", new DownloadUtil.Callback() {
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
        Intent si = new Intent(this, MusicService.class);
        si.setAction("SEEK");
        si.putExtra("pos", target);
        startService(si);
        seekBar.setProgress((int) target);
        tvPos.setText(fmt(target));
        lyricView.setPosition(target, true);
        if (foliaSeek != null) {
            foliaSeek.setProgress((int) target);
            foliaPos.setText(fmt(target));
        }
        if (foliaLyric != null) foliaLyric.setPosition(target, true);
        Toast.makeText(this, "已跳到 " + fmt(target), Toast.LENGTH_SHORT).show();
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

    /** 黑胶：整张唱片（外圈+封面）一起转，不再是“图转框不转” */
    private void startVinyl() {
        if (normalCoverFrame == null) return;
        if (normalDisc == null) {
            normalDisc = new VinylView(this);
            normalDisc.setLabelRatio(0.62f);
            normalCoverFrame.addView(normalDisc, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        normalCoverFrame.setBackground(null);
        ivBigCover.setVisibility(View.GONE);
        normalDisc.setVisibility(View.VISIBLE);
        if (normalDisc.getWidth() == 0 && currentCover != null && !currentCover.isEmpty()) {
            loadCoverBitmap(currentCover, bmp -> {
                if (bmp != null) normalDisc.setCover(bmp);
            });
        }
        if (vinylAnim != null) return;
        vinylAnim = android.animation.ObjectAnimator.ofFloat(normalDisc, "rotation", 0f, 360f);
        vinylAnim.setDuration(18000);
        vinylAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        vinylAnim.setInterpolator(new android.view.animation.LinearInterpolator());
        vinylAnim.start();
    }

    private void stopVinyl() {
        if (vinylAnim != null) {
            vinylAnim.cancel();
            vinylAnim = null;
        }
        if (normalDisc != null) {
            normalDisc.setRotation(0f);
            normalDisc.setVisibility(View.GONE);
        }
        if (ivBigCover != null) ivBigCover.setVisibility(View.VISIBLE);
        if (normalCoverFrame != null) Glass.apply(normalCoverFrame, 131);
    }

    @Override
    protected void onDestroy() {
        stopVinyl();
        stopSquare();
        if (backdrop != null) backdrop.release();
        if (bgPlayer != null) {
            try {
                bgPlayer.release();
            } catch (Exception ignored) {
            }
            bgPlayer = null;
        }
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

        normalCoverFrame = findViewById(R.id.coverFrame);
        Glass.apply(normalCoverFrame, 131);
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
                currentCover = info.cover;
                syncFolia();
                int r = Icons.dp(MusicPlayerActivity.this, 131);
                com.bumptech.glide.Glide.with(MusicPlayerActivity.this)
                        .load(info.cover)
                        .transform(new com.bumptech.glide.load.resource.bitmap.RoundedCorners(r))
                        .into(ivBigCover);
                applyBackdrop(info.cover);
            }
            if (info.lyric != null && !info.lyric.isEmpty()) {
                lyricView.setLyric(info.lyric, info.source == null ? "" : info.source);
                if (foliaLyric != null) {
                    foliaLyric.setLyric(info.lyric, info.source == null ? "" : info.source);
                }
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
        getSharedPreferences("lyric_off", MODE_PRIVATE).edit().putInt(rid, off).apply();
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
                        if (foliaLyric != null) foliaLyric.clear();
                        currentCover = "";
                        syncFolia();
                        lyricView.setOffset(offsetOf(rid));
                        bindMeta(rid);
                    }
                }
                Icons.set(btnPlay, playing ? "pause" : "play", 0xFF5A2A34);
                tvLoop.setText(loop == 1 ? "单曲循环" : (loop == 2 ? "随机播放" : "顺序播放"));
                tvSpeed.setText(formatSpeed(speed));

                lyricView.setPosition(pos, playing);
                playingNow = playing;
                if (foliaOn) {
                    if (foliaLyric != null) foliaLyric.setPosition(pos, playing);
                    if (foliaTitle != null) foliaTitle.setText(currentName.isEmpty() ? "未在播放" : currentName);
                    if (foliaSinger != null) foliaSinger.setText(currentSinger);
                    if (foliaPlay != null) Icons.set(foliaPlay, playing ? "pause" : "play", 0xFF5A2A34);
                    if (foliaSeek != null) {
                        foliaSeek.setMax((int) Math.max(dur, 1));
                        foliaSeek.setProgress((int) pos);
                        foliaPos.setText(fmt(pos));
                        foliaDur.setText(fmt(dur));
                    }
                    if (playing) startSquare();
                    else stopSquare();
                }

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
        if (backdrop != null) backdrop.resume();
        if (foliaOn) applyBgVideo();
    }

    @Override
    protected void onStop() {
        super.onStop();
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