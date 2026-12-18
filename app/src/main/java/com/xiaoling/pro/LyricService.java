package com.xiaoling.pro;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面歌词 + 灵动岛。
 *
 * 两个独立浮窗，各管一件事：
 * · 歌词窗：可拖动的歌词卡片，唱到哪个字哪个字变色
 * · 灵动岛：贴顶居中、不能拖动，只用来控制歌曲（上一首 / 暂停 / 下一首 / 锁定 / 隐藏）
 *
 * 设置里可以打开「岛内显示歌词」：打开后歌词窗收起来，歌词改在岛里逐字显示。
 */
public class LyricService extends Service {

    public static final String ACTION_TOGGLE_LOCK = "com.xiaoling.pro.LYRIC_TOGGLE_LOCK";

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;

    public static String styleLabel(int s) {
        switch (s) {
            case STYLE_MINIMAL:
                return "极简单行";
            case STYLE_CARD:
                return "卡片带来源";
            default:
                return "胶囊双行";
        }
    }

    public static void toggleLock(Context c) {
        try {
            Intent i = new Intent(c, LyricService.class);
            i.setAction(ACTION_TOGGLE_LOCK);
            c.startService(i);
        } catch (Exception ignored) {
        }
    }

    public static boolean isLocked(Context c) {
        return c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE).getBoolean("lock", false);
    }

    public static boolean canOverlay(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    /** 开启悬浮歌词（清掉之前点 X 留下的 closed，确保一定会亮出来） */
    public static void enable(Context c) {
        try {
            c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE).edit()
                    .putBoolean("enabled", true)
                    .putBoolean("closed", false)
                    .apply();
            c.startService(new Intent(c, LyricService.class));
        } catch (Exception ignored) {
        }
    }

    public static void disable(Context c) {
        setLyricsEnabled(c, false);
    }

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE)
                .getBoolean("enabled", false) && canOverlay(c);
    }

    /** 悬浮歌词开关（AI 语音 / 设置可调用）；关闭只收起歌词，不影响灵动岛 */
    public static void setLyricsEnabled(Context c, boolean on) {
        try {
            c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE).edit()
                    .putBoolean("enabled", on).putBoolean("closed", !on).apply();
            if (on) {
                if (!canOverlay(c)) return;
                c.startService(new Intent(c, LyricService.class));
            } else {
                c.startService(new Intent(c, LyricService.class));
            }
        } catch (Exception ignored) {
        }
    }

    /** 灵动岛开关（AI 语音 / 设置可调用） */
    public static void setIslandEnabled(Context c, boolean on) {
        try {
            c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE).edit()
                    .putBoolean("island_on", on).apply();
            if (on) {
                if (!canOverlay(c)) return;
                c.startService(new Intent(c, LyricService.class));
            } else if (isEnabled(c) || c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE).getBoolean("enabled", false)) {
                c.startService(new Intent(c, LyricService.class));
            } else {
                c.startService(new Intent(c, LyricService.class));
            }
        } catch (Exception ignored) {
        }
    }

    public static boolean isIslandOn(Context c) {
        return c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE)
                .getBoolean("island_on", true);
    }

    // ---------------- 状态 ----------------

    private WindowManager wm;
    private SharedPreferences sp;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout lyricPanel;
    private LyricCard lyricCard;
    private ImageView btnLock;
    private LinearLayout lyricBtns;
    private WindowManager.LayoutParams lyricParams;

    private IslandBar island;
    private WindowManager.LayoutParams islandParams;

    private BroadcastReceiver receiver;
    private BroadcastReceiver uiReceiver;
    private boolean locked = false;
    private String currentRid = "";
    private float pace = LyricTiming.DEFAULT_PACE;
    private final List<String[]> lines = new ArrayList<>();
    private int currentLine = -1;

    /** 与 Folia 同源的预测钟：带采样时刻、倍速与歌词校时偏移 */
    private final LyricClock clock = new LyricClock();
    private int offsetMs = 0;
    private float speed = 1f;
    private boolean enabled = true;
    private String accentUrl = "";
    private String sourceTag = "";

    private boolean islandOn = true;
    private boolean islandLyric = false;
    private boolean ourAppForeground = false;

    private String songName = "";
    private String songSinger = "";
    private boolean playing = false;

    private android.database.ContentObserver volumeWatcher;
    private AudioManager audio;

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
        sp = getSharedPreferences("lyric_prefs", MODE_PRIVATE);
        enabled = sp.getBoolean("enabled", true);
        if (!sp.contains("enabled")) sp.edit().putBoolean("enabled", true).apply();
        locked = sp.getBoolean("lock", false);
        islandOn = sp.getBoolean("island_on", true);
        islandLyric = sp.getBoolean("island_lyric", false);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);

        if (enabled && !sp.getBoolean("closed", false)) buildLyricWindow();
        if (islandOn) buildIslandWindow();

        registerUiReceiver();
        registerMusicReceiver();
        watchVolumeKeys();
        applyMode();
    }

    // ---------------- 歌词窗 ----------------

    private void buildLyricWindow() {
        lyricPanel = new LinearLayout(this);
        lyricPanel.setOrientation(LinearLayout.HORIZONTAL);
        lyricPanel.setGravity(Gravity.CENTER_VERTICAL);

        lyricCard = new LyricCard(this);
        lyricCard.setBgAlpha(sp.getInt("bg_alpha", 168));
        lyricCard.setStyle(Math.min(sp.getInt("style", STYLE_CAPSULE), STYLE_CARD));
        int fsIdx = sp.getInt("fs", 1);
        lyricCard.setTextSizeSp(fsIdx == 0 ? 15f : (fsIdx == 1 ? 17f : 19f));
        lyricCard.setMaxTextWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.76f));
        lyricCard.setLines("小灵 Pro", "拖动移动 · 长按换样式 · 双击换字号");
        lyricCard.setTag("小灵歌词");
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lyricPanel.addView(lyricCard, clp);

        lyricBtns = new LinearLayout(this);
        lyricBtns.setOrientation(LinearLayout.VERTICAL);
        lyricBtns.setGravity(Gravity.CENTER);
        lyricPanel.addView(lyricBtns);

        btnLock = circleBtn(locked ? "lock" : "unlock");
        btnLock.setOnClickListener(v -> {
            setLocked(!locked);
            toast(locked ? "歌词已锁定，不会挡按键（通知栏可解锁）" : "歌词已解锁，可以拖动");
            applyMode();
        });
        lyricBtns.addView(btnLock, circleLp(0));

        ImageView btnClose = circleBtn("close");
        btnClose.setOnClickListener(v -> {
            sp.edit().putBoolean("closed", true).putBoolean("enabled", false).apply();
            enabled = false;
            removeLyricWindow();
            toast("已关闭桌面歌词（设置里可再开）");
        });
        lyricBtns.addView(btnClose, circleLp(6));

        lyricParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(), 0, PixelFormat.TRANSLUCENT);
        lyricParams.gravity = Gravity.TOP | Gravity.START;

        int sw0 = getResources().getDisplayMetrics().widthPixels;
        int sh0 = getResources().getDisplayMetrics().heightPixels;
        int xPct = sp.getInt("x_pct", -1);
        int yPct = sp.getInt("y_pct", -1);
        if (xPct >= 0) {
            lyricParams.x = (int) (sw0 * xPct / 100f);
        } else {
            lyricParams.x = sp.getInt("x", Icons.dp(this, 12));
        }
        if (yPct >= 0) {
            lyricParams.y = (int) (sh0 * yPct / 100f);
        } else {
            int defY = (int) (sh0 * 0.62f);
            lyricParams.y = sp.getInt("y", defY);
        }
        applyLyricFlags();

        try {
            wm.addView(lyricPanel, lyricParams);
        } catch (Exception e) {
            lyricPanel = null;
            return;
        }
        lyricPanel.post(this::clampLyric);
        lyricPanel.setOnTouchListener(new DragTouch());
        refreshLyricButtons();
    }

    /** 与岛一致：小屏手机 1.0，平板放大到 1.45 */
    private float uiSc() {
        float swDp = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        return Math.max(1f, Math.min(1.45f, swDp / 380f));
    }

    private ImageView circleBtn(String icon) {
        ImageView iv = new ImageView(this);
        Icons.set(iv, icon, 0xE6FFFFFF);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x66FFFFFF, 0x22FFFFFF, 0x55000000});
        g.setShape(GradientDrawable.OVAL);
        g.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        g.setStroke(Math.max(1, Icons.dp(this, 0.8f)), 0x3DFFFFFF);
        iv.setBackground(g);
        iv.setElevation(Icons.dp(this, 3));
        int pp = Math.round(Icons.dp(this, 8) * uiSc());
        iv.setPadding(pp, pp, pp, pp);
        return iv;
    }

    private LinearLayout.LayoutParams circleLp(int topMargin) {
        int sz = Math.round(Icons.dp(this, 30) * uiSc());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        lp.leftMargin = Icons.dp(this, 6);
        lp.topMargin = Icons.dp(this, topMargin);
        return lp;
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private class DragTouch implements View.OnTouchListener {
        float downX, downY;
        int startX, startY;
        long downAt, lastTap;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downAt = System.currentTimeMillis();
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lyricParams.x;
                    startY = lyricParams.y;
                    lyricPanel.animate().scaleX(1.03f).scaleY(1.03f).alpha(0.94f)
                            .setDuration(110).start();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (locked) return true;
                    lyricParams.x = startX + (int) (e.getRawX() - downX);
                    lyricParams.y = startY + (int) (e.getRawY() - downY);
                    safeUpdateLyric();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    lyricPanel.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(160).start();
                    clampLyric();
                    int sw = getResources().getDisplayMetrics().widthPixels;
                    int shh = getResources().getDisplayMetrics().heightPixels;
                    sp.edit().putInt("x", lyricParams.x).putInt("y", lyricParams.y)
                            .putInt("x_pct", (int) (lyricParams.x * 100f / Math.max(1, sw)))
                            .putInt("y_pct", (int) (lyricParams.y * 100f / Math.max(1, shh)))
                            .apply();
                    boolean still = Math.abs(e.getRawX() - downX) < 10
                            && Math.abs(e.getRawY() - downY) < 10;
                    if (!still) return true;
                    if (System.currentTimeMillis() - downAt > 620) {
                        cycleStyle();
                        return true;
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastTap < 320) {
                        lastTap = 0;
                        cycleFontSize();
                    } else {
                        lastTap = now;
                        openPlayer();
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    private void clampLyric() {
        if (lyricPanel == null || lyricParams == null) return;
        try {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            int w = lyricPanel.getWidth() > 0 ? lyricPanel.getWidth() : sw - Icons.dp(this, 24);
            int h = lyricPanel.getHeight() > 0 ? lyricPanel.getHeight() : Icons.dp(this, 80);
            lyricParams.x = Math.max(0, Math.min(lyricParams.x, Math.max(0, sw - w)));
            lyricParams.y = Math.max(0, Math.min(lyricParams.y, Math.max(0, sh - h - Icons.dp(this, 24))));
            safeUpdateLyric();
        } catch (Exception ignored) {
        }
    }

    private void safeUpdateLyric() {
        try {
            if (lyricPanel != null) wm.updateViewLayout(lyricPanel, lyricParams);
        } catch (Exception ignored) {
        }
    }

    private void applyLyricFlags() {
        if (lyricParams == null) return;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (locked) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lyricParams.flags = flags;
        safeUpdateLyric();
    }

    private void removeLyricWindow() {
        try {
            if (lyricPanel != null) wm.removeView(lyricPanel);
        } catch (Exception ignored) {
        }
        lyricPanel = null;
        lyricCard = null;
    }

    private void refreshLyricButtons() {
        if (lyricBtns != null) lyricBtns.setVisibility(locked ? View.GONE : View.VISIBLE);
        if (btnLock != null) Icons.set(btnLock, locked ? "lock" : "unlock",
                locked ? Icons.CYAN : 0xCCFFF1E9);
    }

    // ---------------- 灵动岛 ----------------

    private void buildIslandWindow() {
        island = new IslandBar(this);
        island.setAccent(0xFFFFC49B);
        island.setLyricMode(islandLyric);
        island.setListener(new IslandBar.Listener() {
            @Override
            public void onPrev() {
                sendMusic("PREV");
            }

            @Override
            public void onToggle() {
                sendMusic("TOGGLE");
            }

            @Override
            public void onNext() {
                sendMusic("NEXT");
            }

            @Override
            public void onLock() {
                setLocked(!locked);
                toast(locked ? "歌词已锁定" : "歌词已解锁");
                applyMode();
            }

            @Override
            public void onHide() {
                islandOn = false;
                sp.edit().putBoolean("island_on", false).apply();
                removeIslandWindow();
                toast("灵动岛已隐藏 · 按音量键可唤回，或在设置里重新打开");
            }

            @Override
            public void onOpen() {
                scheduleCollapse();
            }

            @Override
            public void onVolume(int percent) {
                MusicService.setAppVolume(LyricService.this, percent / 100f);
            }
        });
        island.setAppVolume(Math.round(MusicService.appVolume(this) * 100f));

        islandParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(), 0, PixelFormat.TRANSLUCENT);
        islandParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        islandParams.y = statusBarHeight() + Icons.dp(this, 6);
        islandParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        try {
            wm.addView(island, islandParams);
        } catch (Exception e) {
            island = null;
        }
    }

    private void removeIslandWindow() {
        try {
            if (island != null) wm.removeView(island);
        } catch (Exception ignored) {
        }
        island = null;
    }

    private void scheduleCollapse() {
        if (island == null) return;
        ui.postDelayed(() -> {
            if (island != null) island.setExpanded(false);
        }, 6000);
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) return getResources().getDimensionPixelSize(id);
        return Icons.dp(this, 24);
    }

    /** 岛内歌词 与 歌词窗 只留一个；两个都关时也不强留 */
    private void applyMode() {
        // 桌面歌词一旦开启就常驻（包括 App 内，方便预览；不想要可点 X 关闭）；
        // 灵动岛仍只在本 App 退到后台时出现，避免和播放页控件重复。
        boolean showLyricWin = lyricPanel != null && !islandLyric;
        if (lyricPanel != null) lyricPanel.setVisibility(showLyricWin ? View.VISIBLE : View.GONE);
        if (island != null) {
            island.setLyricMode(islandLyric);
            island.setVisibility(ourAppForeground ? View.GONE : View.VISIBLE);
        }
    }

    // ---------------- 设置动作 ----------------

    private void cycleStyle() {
        int next = (sp.getInt("style", STYLE_CAPSULE) + 1) % 3;
        sp.edit().putInt("style", next).apply();
        if (lyricCard != null) lyricCard.setStyle(next);
        toast("歌词样式：" + styleLabel(next));
    }

    private void cycleFontSize() {
        int idx = (sp.getInt("fs", 1) + 1) % 3;
        sp.edit().putInt("fs", idx).apply();
        if (lyricCard != null) lyricCard.setTextSizeSp(idx == 0 ? 15f : (idx == 1 ? 17f : 19f));
        toast("字号 " + (idx == 0 ? "15" : (idx == 1 ? "17" : "19")));
    }

    private void setLocked(boolean v) {
        locked = v;
        sp.edit().putBoolean("lock", v).apply();
        applyLyricFlags();
        refreshLyricButtons();
    }

    // ---------------- 音量键 ----------------

    /** 音量键改的是系统音量，监听这个值就知道按了；按下时把岛叫出来并显示音量 */
    private void watchVolumeKeys() {
        try {
            volumeWatcher = new android.database.ContentObserver(ui) {
                @Override
                public void onChange(boolean selfChange) {
                    super.onChange(selfChange);
                    onVolumeChanged();
                }
            };
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("volume_music"), false, volumeWatcher);
        } catch (Exception ignored) {
        }
    }

    private void onVolumeChanged() {
        // 只展示软件内歌曲音量（不跟随/不修改系统音量）
        int pct = Math.round(MusicService.appVolume(this) * 100f);
        if (!islandOn) {
            islandOn = true;
            sp.edit().putBoolean("island_on", true).apply();
        }
        if (island == null) buildIslandWindow();
        if (island == null) return;
        island.setVisibility(View.VISIBLE);
        island.showVolume(pct);
        scheduleCollapse();
    }

    // ---------------- 广播 ----------------

    private void registerUiReceiver() {
        uiReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                ourAppForeground = intent.getBooleanExtra("foreground", false);
                applyMode();
            }
        };
        IntentFilter f = new IntentFilter(XLApp.ACTION_UI);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(uiReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(uiReceiver, f);
        }
    }

    private void registerMusicReceiver() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                // 纯报错广播只带 error：不能当成「暂停、进度归零」来处理，不然桌面歌词会跳回第一句
                if (!intent.hasExtra("want")) return;
                String rid = intent.getStringExtra("rid");
                String name = intent.getStringExtra("name");
                String singer = intent.getStringExtra("singer");
                playing = intent.getBooleanExtra("playing", false);
                long pos = intent.getLongExtra("pos", 0);
                long at = intent.getLongExtra("at", 0);
                float spd = intent.getFloatExtra("speed", 1f);
                speed = spd <= 0f ? 1f : spd;
                if (name != null && !name.isEmpty()) songName = name;
                if (singer != null) songSinger = singer;
                if (island != null) {
                    island.setSong(songName, songSinger);
                    island.setPlaying(playing);
                    if (intent.hasExtra("appVol")) {
                        int vp = Math.round(intent.getFloatExtra("appVol", 1f) * 100f);
                        island.setAppVolume(vp);
                    }
                    long ppos = intent.getLongExtra("pos", 0);
                    long pdur = intent.getLongExtra("dur", 0);
                    island.setSongProgress(ppos, pdur);
                }
                if (lyricCard != null) lyricCard.setSongInfo(songName, songSinger);
                if (rid != null && !rid.isEmpty() && !rid.equals(currentRid)) {
                    currentRid = rid;
                    offsetMs = getSharedPreferences("lyric_off", MODE_PRIVATE).getInt(rid, 0);
                    if (lyricCard != null) lyricCard.setOffset(offsetMs);
                    loadLyric(rid, name, singer);
                } else if (lines.isEmpty() && lyricCard != null && name != null) {
                    lyricCard.setLines(name, "歌词加载中…");
                }
                long nowU = android.os.SystemClock.uptimeMillis();
                if (at <= 0 || at > nowU) at = nowU;
                clock.setSpeed(speed);
                clock.report(pos, playing, at, nowU);
                if (lyricCard != null) lyricCard.setPosition(pos, playing, at, speed);
                updateLine(clock.now(nowU) + offsetMs, playing, pos, at);
            }
        };
        IntentFilter f = new IntentFilter(MusicService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, f);
        }
    }

    private void loadLyric(final String rid, final String name, final String singer) {
        lines.clear();
        currentLine = -1;
        accentUrl = "";
        sourceTag = "";
        if (lyricCard != null) {
            lyricCard.setLines(name == null || name.isEmpty() ? songName : name, "歌词加载中…");
            lyricCard.setSongInfo(songName, songSinger);
            lyricCard.setTag("");
            lyricCard.setWords(0, null);
            lyricCard.setAccent(0xFFFFC49B);
            lyricCard.setCover(null);
            lyricCard.setOffset(offsetMs);
        }
        if (island != null) island.setAccent(0xFFFFC49B);
        fetch(rid, name, singer, 0);
    }

    private void fetch(final String rid, final String name, final String singer, final int round) {
        MusicMeta.Cb cb = info -> {
            if (!rid.equals(currentRid)) return;
            lines.clear();
            if (info != null && info.lyric != null) lines.addAll(info.lyric);
            pace = LyricTiming.paceOf(lines);
            if (info != null && info.cover != null && !info.cover.isEmpty()) {
                if (!info.cover.equals(accentUrl)) {
                    accentUrl = info.cover;
                    loadCoverArt(info.cover);
                }
            }
            if (!lines.isEmpty()) {
                currentLine = -1;
                if (lyricCard != null) {
                    String src = sourceOf(info);
                    sourceTag = src.isEmpty() ? "" : "歌词来源 " + src;
                    lyricCard.setTag(sourceTag);
                    lyricCard.setWords(0, null);
                }
                // 暂停中/刚打开悬浮窗时也要立刻显示当前位置这句，不用等下一条 170ms 广播
                long nowU = android.os.SystemClock.uptimeMillis();
                updateLine(clock.now(nowU) + offsetMs, playing, 0, nowU);
                return;
            }
            if (round < 2) {
                if (lyricCard != null) lyricCard.setLines(name == null ? "" : name, "歌词加载中…");
                ui.postDelayed(() -> fetch(rid, name, singer, round + 1), 1500);
            } else if (lyricCard != null) {
                lyricCard.setLines(name == null ? "" : name, "没取到歌词 · 点开播放页可重试");
            }
        };
        if (round == 0) MusicMeta.load(rid, name, singer, cb);
        else MusicMeta.reload(rid, name, singer, cb);
    }

    /** 拉专辑封面给悬浮卡片做小唱片 + 提取主色（与播放页/Folia 同一套暖色拉正逻辑） */
    private void loadCoverArt(final String url) {
        new Thread(() -> {
            android.graphics.Bitmap bmp = null;
            try {
                bmp = com.bumptech.glide.Glide.with(getApplicationContext())
                        .asBitmap().load(url).override(144, 144).submit().get();
            } catch (Exception ignored) {
            }
            if (bmp == null) return;
            final android.graphics.Bitmap out = bmp;
            final int tint = accentOf(out);
            ui.post(() -> {
                if (!url.equals(accentUrl)) return;
                if (lyricCard != null) {
                    lyricCard.setCover(out);
                    lyricCard.setAccent(tint);
                }
                if (island != null) {
                    island.setCover(out);
                    island.setAccent(tint);
                }
            });
        }).start();
    }

    private static int accentOf(android.graphics.Bitmap b) {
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
        hsv[1] = Math.min(0.80f, Math.max(0.42f, hsv[1] * 1.45f));
        hsv[2] = Math.min(0.99f, Math.max(0.70f, hsv[2]));
        return android.graphics.Color.HSVToColor(hsv);
    }

    private String sourceOf(MusicMeta.Info info) {
        try {
            return info == null || info.source == null ? "" : info.source;
        } catch (Exception e) {
            return "";
        }
    }

    private void updateLine(long nowMs, boolean isPlaying, long rawPos, long atUptime) {
        if (lines.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            long t = timeOf(i);
            if (t <= nowMs) idx = i;
            else break;
        }
        if (idx < 0) {
            if (island != null) {
                island.setTiming(0, 1000, 0, isPlaying);
            }
            return;
        }
        long start = timeOf(idx);
        long nextT = idx + 1 < lines.size() ? timeOf(idx + 1) : start + 6000;
        String curText = lines.get(idx)[1];
        String curWords = idx >= 0 && lines.get(idx).length > 2 ? lines.get(idx)[2] : null;
        long end = 0L;
        try {
            if (curWords != null && !curWords.isEmpty()) {
                long[][] w = LyricTiming.decodeWords(curWords, curText.length());
                if (w != null && w[1].length > 0) {
                    long mx = 0;
                    for (long e : w[1]) if (e > mx) mx = e;
                    if (mx > 0) end = start + mx;
                }
            }
        } catch (Exception ignored) {
        }
        if (end <= start) end = LyricTiming.vocalEnd(start, nextT, curText, pace);
        if (end <= start) end = start + 1500;

        if (lyricCard != null) {
            if (idx != currentLine) {
                currentLine = idx;
                String nxt = idx + 1 < lines.size() ? lines.get(idx + 1)[1] : "";
                lyricCard.setLines(curText, nxt);
                lyricCard.setLineSpan(start, end);
                lyricCard.setWords(start, curWords);
                lyricCard.setTag(tagWithWords());
            }
        }
        if (island != null) {
            long nowU = android.os.SystemClock.uptimeMillis();
            island.setTiming(start, end, nowMs, isPlaying);
            island.setLyric(curText, start, curWords);
        }
    }

    private String tagWithWords() {
        return sourceTag == null ? "" : sourceTag;
    }

    private long timeOf(int i) {
        try {
            return Long.parseLong(lines.get(i)[0]);
        } catch (Exception e) {
            return 0;
        }
    }

    private void sendMusic(String action) {
        try {
            Intent i = new Intent(this, MusicService.class);
            i.setAction(action);
            startService(i);
        } catch (Exception ignored) {
        }
    }

    private void openPlayer() {
        try {
            Intent open = new Intent(this, MusicPlayerActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(open);
        } catch (Exception ignored) {
        }
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_TOGGLE_LOCK.equals(intent.getAction())) {
            setLocked(!locked);
            toast(locked ? "歌词已锁定" : "歌词已解锁");
            return START_STICKY;
        }
        // 设置页改完开关会重新 startService，这里按最新偏好补齐窗口
        if (sp != null) {
            enabled = sp.getBoolean("enabled", true);
            islandLyric = sp.getBoolean("island_lyric", false);
            boolean wantIsland = sp.getBoolean("island_on", true);
            islandOn = wantIsland;
            if (wantIsland && island == null) buildIslandWindow();
            if (!wantIsland && island != null) removeIslandWindow();
            boolean wantLyric = enabled && !sp.getBoolean("closed", false);
            if (wantLyric && lyricPanel == null) buildLyricWindow();
            if (!wantLyric && lyricPanel != null) removeLyricWindow();
            if (island != null) island.setAppVolume(Math.round(MusicService.appVolume(this) * 100f));
            if (lyricCard != null) {
                lyricCard.setStyle(Math.min(sp.getInt("style", STYLE_CAPSULE), STYLE_CARD));
                int fsIdx = sp.getInt("fs", 1);
                lyricCard.setTextSizeSp(fsIdx == 0 ? 15f : (fsIdx == 1 ? 17f : 19f));
                lyricCard.setBgAlpha(sp.getInt("bg_alpha", 168));
            }
            applyMode();
            boolean anyWindow = (lyricPanel != null && lyricPanel.getVisibility() == View.VISIBLE)
                    || (island != null);
            if (!anyWindow) {
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            if (volumeWatcher != null) getContentResolver().unregisterContentObserver(volumeWatcher);
        } catch (Exception ignored) {
        }
        try {
            unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        try {
            if (uiReceiver != null) unregisterReceiver(uiReceiver);
        } catch (Exception ignored) {
        }
        removeLyricWindow();
        removeIslandWindow();
    }
}