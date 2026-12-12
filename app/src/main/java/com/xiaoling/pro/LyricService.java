package com.xiaoling.pro;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面悬浮歌词：
 * · 显示真实歌词（当前句 + 下一句），随播放进度滚动
 * · 可任意拖动，位置自动记住
 * · 锁定后穿透点击，不会挡住任何按键
 */
public class LyricService extends Service {

    public static final String ACTION_TOGGLE_LOCK = "com.xiaoling.pro.LYRIC_TOGGLE_LOCK";

    /** 通知栏 / 设置页都能调这个来锁定、解锁悬浮歌词 */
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

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_TOGGLE_LOCK.equals(intent.getAction())) {
            setLocked(!locked);
            android.widget.Toast.makeText(this,
                    locked ? "歌词已锁定，不会挡到按键" : "歌词已解锁，可以拖动",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
        return START_STICKY;
    }


    private WindowManager wm;
    private LinearLayout panel;
    private FloatLyricView lyricText;
    private ImageView btnLock;
    private LinearLayout btns;
    private LinearLayout islandRow;
    private ImageView islandPlay;
    private boolean islandExpanded = false;
    private boolean islandHidden = false;
    private android.database.ContentObserver volumeWatcher;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private WindowManager.LayoutParams params;
    private BroadcastReceiver receiver;
    private SharedPreferences sp;

    private boolean locked = false;

    /** 小灵自己在前台时把浮窗隐掉，免得盖住搜索框、抖音解析这些界面 */
    private final BroadcastReceiver uiRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            boolean fg = intent.getBooleanExtra("foreground", false);
            if (panel != null) panel.setVisibility(fg ? View.GONE : View.VISIBLE);
        }
    };
    private String currentRid = "";
    private final List<String[]> lines = new ArrayList<>();
    private int currentLine = -1;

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
        locked = sp.getBoolean("lock", false);

        buildPanel();


        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type, 0, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = sp.getInt("x", Icons.dp(this, 12));
        int defY = (int) (getResources().getDisplayMetrics().heightPixels * 0.62f);
        params.y = sp.getInt("y", defY);
        applyFlags();

        try {
            wm.addView(panel, params);
        } catch (Exception e) {
            stopSelf();
            return;
        }
        panel.post(this::clampPosition);
        panel.postDelayed(() -> applyStyle(sp.getInt("style", FloatLyricView.STYLE_CAPSULE)), 60);
        islandHidden = sp.getBoolean("island_hidden", false);
        panel.postDelayed(this::refreshIsland, 120);
        watchVolumeKeys();

        IntentFilter uiFilter = new IntentFilter(XLApp.ACTION_UI);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(uiRx, uiFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(uiRx, uiFilter);
        }

        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String rid = intent.getStringExtra("rid");
                long pos = intent.getLongExtra("pos", 0);
                String name = intent.getStringExtra("name");
                if (rid != null && !rid.isEmpty() && !rid.equals(currentRid)) {
                    currentRid = rid;
                    loadLyric(rid, name, intent.getStringExtra("singer"));
                } else if (lines.isEmpty() && name != null && lyricText != null) {
                    lyricText.setLines(name, "歌词加载中…");
                }
                boolean playing = intent.getBooleanExtra("playing", false);
                if (islandPlay != null) {
                    Icons.set(islandPlay, playing ? "pause" : "play", 0xE6FFFFFF);
                }
                updateLine(pos, playing);
            }
        };
        IntentFilter filter = new IntentFilter(MusicService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
    }

    private void buildPanel() {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);

        // 歌词本体：自绘，按宽度折行，绝不省略；背景几乎全透明
        lyricText = new FloatLyricView(this);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int maxTextW = screenW - Icons.dp(this, 152);
        lyricText.setMaxTextWidth(Math.max(Icons.dp(this, 150), maxTextW));
        lyricText.setBgAlpha(sp.getInt("bg_alpha", 42));
        int initStyle = Math.min(sp.getInt("style", FloatLyricView.STYLE_CAPSULE),
                FloatLyricView.STYLE_COUNT - 1);
        lyricText.setStyle(initStyle);
        lyricText.setTextSizeSp(sp.getInt("fs", 1) == 0 ? 15f : (sp.getInt("fs", 1) == 1 ? 17f : 19f));
        lyricText.setLines("小灵 Pro", "拖动移动 · 双击换字号");
        panel.addView(lyricText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.VERTICAL);
        btns.setGravity(Gravity.CENTER);
        panel.addView(btns, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        btnLock = new ImageView(this);
        Icons.set(btnLock, locked ? "lock" : "unlock", locked ? 0xFFFF9DAF : 0xCCFFF1E9);
        GradientDrawable lockBg = new GradientDrawable();
        lockBg.setShape(GradientDrawable.OVAL);
        lockBg.setColor(0x33000000);
        btnLock.setBackground(lockBg);
        btnLock.setPadding(Icons.dp(this, 7), Icons.dp(this, 7),
                Icons.dp(this, 7), Icons.dp(this, 7));
        LinearLayout.LayoutParams lockLp = new LinearLayout.LayoutParams(
                Icons.dp(this, 30), Icons.dp(this, 30));
        lockLp.leftMargin = Icons.dp(this, 6);
        btns.addView(btnLock, lockLp);

        ImageView btnClose = new ImageView(this);
        Icons.set(btnClose, "close", 0xCCFFF1E9);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(0x33000000);
        btnClose.setBackground(closeBg);
        btnClose.setPadding(Icons.dp(this, 7), Icons.dp(this, 7),
                Icons.dp(this, 7), Icons.dp(this, 7));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                Icons.dp(this, 30), Icons.dp(this, 30));
        closeLp.leftMargin = Icons.dp(this, 6);
        closeLp.topMargin = Icons.dp(this, 6);
        btns.addView(btnClose, closeLp);

        // 灵动岛展开后就是通知栏那一排：上一首 / 播暂停 / 下一首 / 锁定 / 隐藏
        islandRow = new LinearLayout(this);
        islandRow.setOrientation(LinearLayout.HORIZONTAL);
        islandRow.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable irBg = new GradientDrawable();
        irBg.setColor(0xF0000000);
        irBg.setCornerRadius(Icons.dp(this, 24));
        islandRow.setBackground(irBg);
        islandRow.setPadding(Icons.dp(this, 8), Icons.dp(this, 6),
                Icons.dp(this, 8), Icons.dp(this, 6));

        islandRow.addView(islandBtn("prev", v -> sendMusic("PREV")), islandLp());
        islandPlay = islandBtn("play", v -> sendMusic("TOGGLE"));
        islandRow.addView(islandPlay, islandLp());
        islandRow.addView(islandBtn("next", v -> sendMusic("NEXT")), islandLp());
        islandRow.addView(islandBtn("lock", v -> {
            setLocked(!locked);
            android.widget.Toast.makeText(this, locked ? "歌词已锁定" : "歌词已解锁",
                    android.widget.Toast.LENGTH_SHORT).show();
            refreshIsland();
        }), islandLp());
        islandRow.addView(islandBtn("close", v -> hideIsland()), islandLp());
        islandRow.setVisibility(View.GONE);
        panel.addView(islandRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        btnLock.setOnClickListener(v -> {
            setLocked(!locked);
            android.widget.Toast.makeText(this,
                    locked ? "已锁定：不会挡住点击，去通知栏可解锁" : "已解锁：可以拖动",
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        btnClose.setOnClickListener(v -> {
            getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit().putBoolean("closed", true).apply();
            android.widget.Toast.makeText(this, "已关闭悬浮歌词（设置里可再开）",
                    android.widget.Toast.LENGTH_SHORT).show();
            stopSelf();
        });

        panel.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            long lastTap = 0;
            long downAt = 0;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downAt = System.currentTimeMillis();
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = params.x;
                        startY = params.y;
                        panel.animate().scaleX(1.03f).scaleY(1.03f).alpha(0.94f)
                                .setDuration(110).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        boolean islandNow = lyricText != null
                                && lyricText.getStyle() == FloatLyricView.STYLE_ISLAND;
                        if (locked && !islandNow) return true;
                        params.x = islandNow ? 0 : startX + (int) (e.getRawX() - downX);
                        params.y = startY + (int) (e.getRawY() - downY);
                        safeUpdate();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_UP:
                        panel.animate().scaleX(1f).scaleY(1f).alpha(1f)
                                .setDuration(160).start();
                        clampPosition();
                        sp.edit().putInt("x", params.x).putInt("y", params.y).apply();
                        if (System.currentTimeMillis() - downAt > 620
                                && Math.abs(e.getRawX() - downX) < 12
                                && Math.abs(e.getRawY() - downY) < 12) {
                            cycleStyle();
                            return true;
                        }
                        if (Math.abs(e.getRawX() - downX) < 8 && Math.abs(e.getRawY() - downY) < 8) {
                            long now = System.currentTimeMillis();
                            boolean island = lyricText != null
                                    && lyricText.getStyle() == FloatLyricView.STYLE_ISLAND;
                            if (now - lastTap < 320) {
                                lastTap = 0;
                                if (island) openPlayer();
                                else cycleFontSize();
                            } else {
                                lastTap = now;
                                if (island) toggleIslandExpanded();
                                else openPlayer();
                            }
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private LinearLayout.LayoutParams islandLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Icons.dp(this, 34), Icons.dp(this, 34));
        lp.leftMargin = Icons.dp(this, 2);
        lp.rightMargin = Icons.dp(this, 2);
        return lp;
    }

    private ImageView islandBtn(String icon, View.OnClickListener l) {
        ImageView iv = new ImageView(this);
        Icons.set(iv, icon, 0xE6FFFFFF);
        iv.setPadding(Icons.dp(this, 8), Icons.dp(this, 8),
                Icons.dp(this, 8), Icons.dp(this, 8));
        iv.setOnClickListener(v -> {
            l.onClick(v);
            scheduleCollapse();
        });
        Icons.press(iv);
        return iv;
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

    /** 岛展不展开、按钮露不露，全在这里统一算 */
    private void refreshIsland() {
        if (panel == null || lyricText == null) return;
        boolean island = lyricText.getStyle() == FloatLyricView.STYLE_ISLAND;
        panel.setVisibility(islandHidden ? View.GONE : View.VISIBLE);
        if (islandRow != null) {
            islandRow.setVisibility(island && islandExpanded ? View.VISIBLE : View.GONE);
        }
        lyricText.setVisibility(island && islandExpanded ? View.GONE : View.VISIBLE);
        if (btns != null) btns.setVisibility(island || locked ? View.GONE : View.VISIBLE);
        if (btnLock != null) btnLock.setVisibility(locked ? View.GONE : View.VISIBLE);
    }

    private void toggleIslandExpanded() {
        if (islandExpanded) {
            islandExpanded = false;
            refreshIsland();
            return;
        }
        islandExpanded = true;
        refreshIsland();
        scheduleCollapse();
    }

    private void scheduleCollapse() {
        ui.removeCallbacks(collapseTask);
        ui.postDelayed(collapseTask, 6000);
    }

    private final Runnable collapseTask = () -> {
        if (!islandExpanded) return;
        islandExpanded = false;
        refreshIsland();
    };

    /** 手动收起灵动岛；之后按音量键会自己回来 */
    private void hideIsland() {
        islandHidden = true;
        islandExpanded = false;
        sp.edit().putBoolean("island_hidden", true).apply();
        refreshIsland();
        android.widget.Toast.makeText(this, "灵动岛已隐藏 · 按音量键可唤回",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 音量键会改系统音量值，监听它就等于监听了音量键 */
    private void watchVolumeKeys() {
        try {
            volumeWatcher = new android.database.ContentObserver(ui) {
                @Override
                public void onChange(boolean selfChange) {
                    super.onChange(selfChange);
                    if (lyricText == null
                            || lyricText.getStyle() != FloatLyricView.STYLE_ISLAND) return;
                    if (!islandHidden) return;
                    islandHidden = false;
                    sp.edit().putBoolean("island_hidden", false).apply();
                    refreshIsland();
                }
            };
            getContentResolver().registerContentObserver(
                    android.provider.Settings.System.getUriFor("volume_music"),
                    false, volumeWatcher);
        } catch (Exception ignored) {
        }
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) return getResources().getDimensionPixelSize(id);
        return Icons.dp(this, 24);
    }

    /** 窗口不能跑出屏幕，否则右边被切掉——这就是“歌词显示不全”的另一个原因 */
    private void clampPosition() {
        try {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            int w = panel.getWidth() > 0 ? panel.getWidth() : sw - Icons.dp(this, 24);
            int h = panel.getHeight() > 0 ? panel.getHeight() : Icons.dp(this, 80);
            if (params.x < 0) params.x = 0;
            if (params.y < 0) params.y = Icons.dp(this, 40);
            if (params.x + w > sw) params.x = Math.max(0, sw - w);
            if (params.y + h > sh) params.y = Math.max(0, sh - h - Icons.dp(this, 24));
            safeUpdate();
        } catch (Exception ignored) {
        }
    }

    /** 长按换样式：胶囊 → 极简 → 卡片（设置里也能选） */
    private void cycleStyle() {
        int s = sp.getInt("style", FloatLyricView.STYLE_CAPSULE);
        int next = (s + 1) % FloatLyricView.STYLE_COUNT;
        applyStyle(next);
        android.widget.Toast.makeText(this, "悬浮歌词样式：" + styleLabel(next),
                android.widget.Toast.LENGTH_SHORT).show();
    }

    public static String styleLabel(int s) {
        switch (s) {
            case FloatLyricView.STYLE_MINIMAL:
                return "极简单行";
            case FloatLyricView.STYLE_CARD:
                return "卡片带进度";
            case FloatLyricView.STYLE_ISLAND:
                return "灵动岛";
            default:
                return "胶囊双行";
        }
    }

    /** 切样式：不重建窗口（重建会黑一下），只让视图自己过渡 */
    private void applyStyle(int next) {
        if (next < 0 || next >= FloatLyricView.STYLE_COUNT) next = 0;
        sp.edit().putInt("style", next).apply();
        if (lyricText == null) return;
        lyricText.setStyle(next);
        boolean island = next == FloatLyricView.STYLE_ISLAND;
        // 灵动岛贴着顶部中间，其它样式恢复可自由摆放
        params.gravity = island
                ? (Gravity.TOP | Gravity.CENTER_HORIZONTAL)
                : (Gravity.TOP | Gravity.START);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        if (island) {
            params.x = 0;
            params.y = statusBarHeight() + Icons.dp(this, 8);
            // 岛自己判断能占多宽：最多六成屏幕，避免盖住状态栏图标和刘海
            lyricText.setMaxTextWidth((int) (screenW * 0.62f));
        } else {
            lyricText.setMaxTextWidth(Math.max(Icons.dp(this, 150),
                    screenW - Icons.dp(this, 152)));
        }
        if (!island && params.x == 0 && params.y == Icons.dp(this, 10)) {
            params.x = sp.getInt("x", Icons.dp(this, 12));
            params.y = sp.getInt("y", (int) (getResources().getDisplayMetrics().heightPixels * 0.62f));
        }
        // 岛形态只留药丸本身，两个按钮收起来
        panel.post(() -> {
            for (int i = 1; i < panel.getChildCount(); i++) {
                panel.getChildAt(i).setVisibility(island || locked ? View.GONE : View.VISIBLE);
            }
            refreshIsland();
            panel.requestLayout();
            safeUpdate();
            panel.post(this::clampPosition);
        });
    }

    /** 背景浓淡 */
    private void cycleBg() {
        int a = sp.getInt("bg_alpha", 42);
        int next = a <= 42 ? 90 : (a <= 90 ? 140 : 42);
        sp.edit().putInt("bg_alpha", next).apply();
        if (lyricText != null) lyricText.setBgAlpha(next);
        String label = next <= 42 ? "更透明" : (next <= 90 ? "轻微磨砂" : "深一点");
        android.widget.Toast.makeText(this, "背景：" + label, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 双击浮窗切字号：15 / 17 / 19 */
    private void cycleFontSize() {
        int idx = sp.getInt("fs", 1);
        idx = (idx + 1) % 3;
        sp.edit().putInt("fs", idx).apply();
        float size = idx == 0 ? 15f : (idx == 1 ? 17f : 19f);
        if (lyricText != null) lyricText.setTextSizeSp(size);
        android.widget.Toast.makeText(this, "字号 " + (int) size, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void safeUpdate() {
        try {
            wm.updateViewLayout(panel, params);
        } catch (Exception ignored) {
        }
    }

    private void applyFlags() {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        // 灵动岛锁定时仍然要能点：岛上的锁按钮就是解锁入口；其它样式锁了才是完全穿透
        boolean island = lyricText != null && lyricText.getStyle() == FloatLyricView.STYLE_ISLAND;
        if (locked && !island) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        params.flags = flags;
        safeUpdate();
        if (btnLock != null) btnLock.setVisibility(locked ? View.GONE : View.VISIBLE);
        // 锁定后整组按钮都收起来：之前锁了还能看到叉，虽然点不到但很碍眼
        if (btns != null) {
            boolean islandNow = lyricText != null
                    && lyricText.getStyle() == FloatLyricView.STYLE_ISLAND;
            btns.setVisibility(locked || islandNow ? View.GONE : View.VISIBLE);
        }
    }

    private void setLocked(boolean v) {
        locked = v;
        sp.edit().putBoolean("lock", v).apply();
        if (btnLock != null) Icons.set(btnLock, v ? "lock" : "unlock", v ? Icons.CYAN : 0x88F0D6C6);
        applyFlags();
    }

    private String lyricRid = "";

    private void loadLyric(final String rid, final String name, final String singer) {
        lyricRid = rid;
        lines.clear();
        currentLine = -1;
        if (lyricText != null && name != null) lyricText.setLines(name, "歌词加载中…");
        fetch(rid, name, singer, 0);
    }

    /** 悬浮歌词也要会重试，不能一次失败就挂在那儿 */
    private void fetch(final String rid, final String name, final String singer, final int round) {
        MusicMeta.load(rid, name, singer, info -> {
            if (!rid.equals(lyricRid)) return;
            lines.clear();
            if (info != null && info.lyric != null) lines.addAll(info.lyric);
            if (!lines.isEmpty()) {
                currentLine = -1;
                if (lyricText != null) lyricText.setTag("歌词来源 " + sourceOf(info));
                return;
            }
            if (round < 2) {
                if (lyricText != null) lyricText.setLines(name == null ? "" : name, "歌词加载中…");
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                        () -> fetch(rid, name, singer, round + 1), 1500);
            } else if (lyricText != null) {
                lyricText.setLines(name == null ? "" : name, "没取到歌词 · 点浮窗进播放页重试");
            }
        });
    }

    private String sourceOf(MusicMeta.Info info) {
        try {
            return info == null || info.source == null ? "" : info.source;
        } catch (Exception e) {
            return "";
        }
    }

    private void updateLine(long pos) {
        updateLine(pos, true);
    }

    private void updateLine(long pos, boolean playing) {
        if (lines.isEmpty() || lyricText == null) return;
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            long t;
            try {
                t = Long.parseLong(lines.get(i)[0]);
            } catch (Exception e) {
                t = 0;
            }
            if (t <= pos) idx = i;
            else break;
        }
        long start = idx >= 0 ? timeOf(idx) : 0;
        long end = idx + 1 < lines.size() ? timeOf(idx + 1) : start + 6000;
        if (end <= start) end = start + 6000;
        // 每帧都推时间轴：字是逐字染色的，不能只在换句时更新
        lyricText.setTiming(start, end, pos, playing);
        if (idx == currentLine) {
            if (idx >= 0) {
                String nowText = lines.get(idx)[1];
                String nextText = idx + 1 < lines.size() ? lines.get(idx + 1)[1] : "";
                lyricText.setLines(nowText, nextText);
            }
            return;
        }
        currentLine = idx;
        String now = idx >= 0 ? lines.get(idx)[1] : "小灵 Pro";
        String nxt = idx + 1 < lines.size() ? lines.get(idx + 1)[1] : "";
        lyricText.setLines(now, nxt);
    }

    private long timeOf(int i) {
        try {
            return Long.parseLong(lines.get(i)[0]);
        } catch (Exception e) {
            return 0;
        }
    }

    public static boolean canOverlay(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            if (volumeWatcher != null) getContentResolver().unregisterContentObserver(volumeWatcher);
        } catch (Exception ignored) {
        }
        try {
            unregisterReceiver(uiRx);
        } catch (Exception ignored) {
        }
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
            receiver = null;
        }
        if (panel != null && wm != null) {
            try {
                wm.removeView(panel);
            } catch (Exception ignored) {
            }
            panel = null;
        }
    }
}