package com.xiaoling.pro;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面悬浮歌词（12.26.42 全新重写）。
 * - 独立的液态玻璃歌词卡片，支持拖动 / 双指缩放 / 双击换字号 / 长按换样式 / 单击进播放页
 * - 轻触才会浮出锁定、换样式、关闭三个小按钮，3 秒后自动收起
 * - 逐字扫光走 LyricClock 预测钟；只在当前句演唱期间逐帧刷新，暂停/间奏不空转
 * - 位置、字号、样式、背景透明度、锁定状态全部持久化，兼容设置页与 AI 动作
 */
public class LyricService extends Service {

    public static final String ACTION_TOGGLE_LOCK = "com.xiaoling.pro.LYRIC_TOGGLE_LOCK";
    /** 播放页长按歌词校时后发出，让桌面悬浮歌词当场跟着改偏移 */
    public static final String ACTION_LYRIC_OFFSET = "com.xiaoling.pro.action.LYRIC_OFFSET";

    public static final int STYLE_CAPSULE = 0;
    public static final int STYLE_MINIMAL = 1;
    public static final int STYLE_CARD = 2;

    private static final float[] FS_VALUES = new float[]{15f, 17f, 19f};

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

    /** 悬浮歌词开关（AI 语音 / 设置可调用） */
    public static void setLyricsEnabled(Context c, boolean on) {
        try {
            c.getSharedPreferences("lyric_prefs", Context.MODE_PRIVATE).edit()
                    .putBoolean("enabled", on).putBoolean("closed", !on).apply();
            if (on && !canOverlay(c)) return;
            c.startService(new Intent(c, LyricService.class));
        } catch (Exception ignored) {
        }
    }

    // ==================== 状态 ====================

    private WindowManager wm;
    private SharedPreferences sp;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout lyricPanel;
    private LyricCard lyricCard;
    private LinearLayout lyricActions;
    private ImageView btnLock;
    private ImageView btnStyle;
    private WindowManager.LayoutParams lyricParams;
    private boolean attached = false;

    private BroadcastReceiver musicReceiver;
    private BroadcastReceiver offsetReceiver;
    private boolean locked = false;
    private String currentRid = "";
    private float pace = LyricTiming.DEFAULT_PACE;
    private final List<String[]> lines = new ArrayList<>();
    private int currentLine = -1;
    private boolean loadingLyric = false;

    private final LyricClock clock = new LyricClock();
    private int offsetMs = 0;
    private float speed = 1f;
    private boolean playing = false;
    private String accentUrl = "";
    private String sourceTag = "";
    private String songName = "";
    private String songSinger = "";
    private String lastSongTitle = "";
    private String lastSinger = "";

    private final Runnable hideActionsRunnable = new Runnable() {
        @Override public void run() {
            hideActions();
        }
    };
    private Runnable openPlayerRunnable;
    private Runnable longPressRunnable;
    private boolean longPressFired = false;
    private long lastTapAt = 0L;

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
        if (!sp.contains("enabled")) sp.edit().putBoolean("enabled", true).apply();
        locked = sp.getBoolean("lock", false);
        boolean on = sp.getBoolean("enabled", true) && !sp.getBoolean("closed", false);
        if (on) buildWindow();
        registerMusicReceiver();
    }

    // ==================== 歌词窗口 ====================

    private void buildWindow() {
        if (lyricPanel != null) return;
        lyricPanel = new FrameLayout(this);
        lyricPanel.setClipChildren(false);
        lyricPanel.setClipToPadding(false);

        lyricCard = new LyricCard(this);
        lyricCard.setTag("桌面歌词");
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lyricPanel.addView(lyricCard, clp);

        buildActions();

        lyricParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lyricParams.gravity = Gravity.TOP | Gravity.START;
        initPositionFromPrefs();

        // 先把存档里的样子套上去，避免出现一帧旧样式
        applyPrefs();
        lyricCard.setLines("小灵 Pro", "播放音乐后在这里逐字显示");
        lyricCard.setSongInfo("小灵 Pro", "");
        lyricCard.setCover(null);
        lyricCard.setTag("");

        try {
            wm.addView(lyricPanel, lyricParams);
            attached = true;
        } catch (Throwable t) {
            lyricPanel = null;
            lyricCard = null;
            lyricActions = null;
            attached = false;
            return;
        }
        lyricCard.setOnTouchListener(new LyricTouch());
        applyLyricFlags();
        lyricPanel.post(() -> {
            clampLyric();
            hideActions();
        });
    }

    private void buildActions() {
        lyricActions = new LinearLayout(this);
        lyricActions.setOrientation(LinearLayout.HORIZONTAL);
        lyricActions.setGravity(Gravity.CENTER_VERTICAL);
        lyricActions.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(0xA6101C2E);
        bg.setStroke(Math.max(1, Math.round(dp(0.8f))), 0x55FFFFFF);
        lyricActions.setBackground(bg);
        lyricActions.setElevation(dp(6));

        btnLock = actionButton("unlock", "锁定或解锁歌词", v -> {
            setLocked(!locked);
            toast(locked ? "歌词已锁定，可在通知栏解锁" : "歌词已解锁，可以拖动、双指缩放");
            hideActions();
        });
        btnStyle = actionButton("layers", "切换歌词样式", v -> {
            cycleStyle();
            revealActions();
        });
        ImageView btnClose = actionButton("close", "关闭桌面歌词", v -> {
            sp.edit().putBoolean("enabled", false).putBoolean("closed", true).apply();
            removeWindow();
            stopSelf();
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(dp(28), dp(28));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(dp(28), dp(28));
        lp2.leftMargin = dp(2);
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(dp(28), dp(28));
        lp3.leftMargin = dp(2);
        lyricActions.addView(btnLock, lp1);
        lyricActions.addView(btnStyle, lp2);
        lyricActions.addView(btnClose, lp3);

        lyricActions.setVisibility(View.GONE);
        lyricActions.setAlpha(0f);
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        alp.topMargin = dp(5);
        alp.rightMargin = dp(6);
        lyricPanel.addView(lyricActions, alp);
    }

    private ImageView actionButton(String icon, String desc, View.OnClickListener click) {
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(5), dp(5), dp(5), dp(5));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x00FFFFFF);
        iv.setBackground(g);
        Icons.set(iv, icon, 0xF2FFFFFF);
        iv.setContentDescription(desc);
        iv.setOnClickListener(v -> {
            Haptics.tap(this);
            click.onClick(v);
        });
        return iv;
    }

    private void revealActions() {
        if (lyricActions == null || locked) return;
        ui.removeCallbacks(hideActionsRunnable);
        lyricActions.animate().cancel();
        if (lyricActions.getVisibility() != View.VISIBLE) {
            lyricActions.setAlpha(0f);
            lyricActions.setVisibility(View.VISIBLE);
        }
        lyricActions.animate().alpha(1f).setDuration(130).start();
        ui.postDelayed(hideActionsRunnable, 3000);
    }

    private void hideActions() {
        if (lyricActions == null) return;
        lyricActions.animate().cancel();
        if (lyricActions.getVisibility() != View.VISIBLE) return;
        lyricActions.animate().alpha(0f).setDuration(150).withEndAction(() -> {
            if (lyricActions != null && lyricActions.getAlpha() < 0.2f) {
                lyricActions.setVisibility(View.GONE);
            }
        }).start();
    }

    private void hideActionsNow() {
        ui.removeCallbacks(hideActionsRunnable);
        if (lyricActions == null) return;
        lyricActions.animate().cancel();
        lyricActions.setVisibility(View.GONE);
        lyricActions.setAlpha(0f);
    }

    private void initPositionFromPrefs() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        float[] wh = estimateSize();
        int align = sp.getInt("align", -1);
        int xPct = sp.getInt("x_pct", -1);
        int yPct = sp.getInt("y_pct", -1);
        int w = (int) wh[0], h = (int) wh[1];
        int margin = dp(8);
        if (align == 1) lyricParams.x = Math.max(margin, (sw - w) / 2);
        else if (align == 2) lyricParams.x = Math.max(margin, sw - w - margin);
        else if (align == 0) lyricParams.x = margin;
        else if (xPct >= 0) lyricParams.x = (int) (sw * xPct / 100f);
        else lyricParams.x = sp.getInt("x", margin);
        if (yPct >= 0) lyricParams.y = (int) (sh * yPct / 100f);
        else lyricParams.y = sp.getInt("y", (int) (sh * 0.62f));
        lyricParams.x = clampInt(lyricParams.x, 0, Math.max(0, sw - w));
        lyricParams.y = clampInt(lyricParams.y, dp(24), Math.max(dp(24), sh - h - dp(40)));
    }

    private float[] estimateSize() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int style = sp == null ? STYLE_CAPSULE : sp.getInt("style", STYLE_CAPSULE);
        float w = Math.min(sw - dp(16), style == STYLE_MINIMAL ? sw * 0.62f : sw * 0.78f);
        float h = style == STYLE_CARD ? dp(118) : (style == STYLE_CAPSULE ? dp(78) : dp(48));
        return new float[]{w, h};
    }

    private void applyPrefs() {
        if (lyricCard == null || sp == null) return;
        int style = Math.max(0, Math.min(STYLE_CARD, sp.getInt("style", STYLE_CAPSULE)));
        float fs = sp.getFloat("fs_sp", -1f);
        if (fs <= 0f) {
            int idx = Math.max(0, Math.min(2, sp.getInt("fs", 1)));
            fs = FS_VALUES[idx];
        }
        int sw = getResources().getDisplayMetrics().widthPixels;
        lyricCard.setStyle(style);
        lyricCard.setTextSizeSp(fs);
        lyricCard.setBgAlpha(sp.getInt("bg_alpha", 168));
        lyricCard.setMaxTextWidth((int) (sw * 0.78f));
        refreshLockButton();
    }

    private void refreshLockButton() {
        if (btnLock != null) {
            Icons.set(btnLock, locked ? "lock" : "unlock", locked ? 0xFF8AD8FF : 0xF2FFFFFF);
        }
        if (btnStyle != null) Icons.set(btnStyle, "layers", 0xF2FFFFFF);
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void applyLyricFlags() {
        if (lyricParams == null) return;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (locked) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lyricParams.flags = flags;
        safeUpdate();
    }

    private void setLocked(boolean v) {
        locked = v;
        if (sp != null) sp.edit().putBoolean("lock", v).apply();
        applyLyricFlags();
        refreshLockButton();
        if (v) hideActionsNow();
        // 让通知栏的「解锁歌词 / 锁定歌词」文案跟着刷新
        try {
            Intent i = new Intent(this, MusicService.class);
            i.setAction("LYRIC_REFRESH_NOTIFY");
            startService(i);
        } catch (Throwable ignored) {
        }
    }

    // ==================== 手势 ====================

    private final class LyricTouch implements View.OnTouchListener {
        float downRawX, downRawY;
        int startX, startY;
        float downCardX, downCardY;
        boolean moved = false;
        boolean pinching = false;
        float startDist = 1f;
        float startSp = 17f;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            if (lyricCard == null || lyricParams == null || lyricPanel == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    startX = lyricParams.x;
                    startY = lyricParams.y;
                    moved = false;
                    pinching = false;
                    longPressFired = false;
                    startSp = lyricCard.getTextSizeSp();
                    cancelOpenPlayer();
                    cancelLongPress();
                    longPressRunnable = () -> {
                        if (!moved && !pinching) {
                            longPressFired = true;
                            cycleStyle();
                            Haptics.hold(LyricService.this);
                        }
                    };
                    ui.postDelayed(longPressRunnable, 560L);
                    revealActions();
                    lyricCard.animate().scaleX(1.015f).scaleY(1.015f).setDuration(90).start();
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() >= 2) {
                        pinching = true;
                        moved = true;
                        cancelLongPress();
                        startDist = Math.max(1f, dist(e));
                        startSp = lyricCard.getTextSizeSp();
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (pinching && e.getPointerCount() >= 2) {
                        float ratio = dist(e) / startDist;
                        float sp = clampF(startSp * ratio, 12f, 28f);
                        if (Math.abs(sp - lyricCard.getTextSizeSp()) > 0.12f) {
                            lyricCard.setTextSizeSp(sp);
                            ui.removeCallbacks(hideActionsRunnable);
                        }
                        return true;
                    }
                    float dx = e.getRawX() - downRawX;
                    float dy = e.getRawY() - downRawY;
                    if (!moved && Math.hypot(dx, dy) > dp(6)) {
                        moved = true;
                        cancelLongPress();
                    }
                    if (moved && !locked) {
                        lyricParams.x = startX + (int) dx;
                        lyricParams.y = startY + (int) dy;
                        safeUpdate();
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    if (e.getPointerCount() <= 2) {
                        pinching = false;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    cancelLongPress();
                    lyricCard.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                    boolean wasPinch = pinching;
                    pinching = false;
                    if (wasPinch) {
                        saveFontSize(lyricCard.getTextSizeSp());
                        toast("字号 " + Math.round(lyricCard.getTextSizeSp()) + "sp");
                        return true;
                    }
                    if (moved || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        if (!locked) {
                            snapAndSave();
                            ui.removeCallbacks(hideActionsRunnable);
                            ui.postDelayed(hideActionsRunnable, 2200);
                        }
                        return true;
                    }
                    if (longPressFired) return true;
                    long now = System.currentTimeMillis();
                    if (now - lastTapAt < 280L) {
                        lastTapAt = 0L;
                        cancelOpenPlayer();
                        cycleFontSize();
                        return true;
                    }
                    lastTapAt = now;
                    cancelOpenPlayer();
                    openPlayerRunnable = () -> {
                        openPlayerRunnable = null;
                        openPlayer();
                    };
                    ui.postDelayed(openPlayerRunnable, 300L);
                    ui.removeCallbacks(hideActionsRunnable);
                    ui.postDelayed(hideActionsRunnable, 2200);
                    return true;
                default:
                    return false;
            }
        }
    }

    private static float dist(MotionEvent e) {
        if (e.getPointerCount() < 2) return 1f;
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.hypot(dx, dy);
    }

    private void cancelLongPress() {
        if (longPressRunnable != null) {
            ui.removeCallbacks(longPressRunnable);
            longPressRunnable = null;
        }
    }

    private void cancelOpenPlayer() {
        if (openPlayerRunnable != null) {
            ui.removeCallbacks(openPlayerRunnable);
            openPlayerRunnable = null;
        }
    }

    private void snapAndSave() {
        if (lyricPanel == null || lyricParams == null) return;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int w = lyricPanel.getWidth() > 0 ? lyricPanel.getWidth() : (int) estimateSize()[0];
        int h = lyricPanel.getHeight() > 0 ? lyricPanel.getHeight() : (int) estimateSize()[1];
        int margin = dp(8);
        int left = margin;
        int center = Math.max(margin, (sw - w) / 2);
        int right = Math.max(margin, sw - w - margin);
        int align = -1;
        if (Math.abs(lyricParams.x - left) <= dp(16)) { lyricParams.x = left; align = 0; }
        else if (Math.abs(lyricParams.x - center) <= dp(18)) { lyricParams.x = center; align = 1; }
        else if (Math.abs(lyricParams.x - right) <= dp(16)) { lyricParams.x = right; align = 2; }
        lyricParams.y = clampInt(lyricParams.y, dp(24), Math.max(dp(24), sh - h - dp(40)));
        if (lyricParams.x < 0) lyricParams.x = left;
        if (lyricParams.x > sw - w) lyricParams.x = right;
        safeUpdate();
        SharedPreferences.Editor ed = sp.edit();
        if (align >= 0) {
            ed.putInt("align", align).remove("x");
        } else {
            ed.remove("align").putInt("x", lyricParams.x)
                    .putInt("x_pct", (int) (lyricParams.x * 100f / Math.max(1, sw)));
        }
        ed.putInt("y", lyricParams.y)
                .putInt("y_pct", (int) (lyricParams.y * 100f / Math.max(1, sh)));
        ed.apply();
    }

    private void clampLyric() {
        if (lyricPanel == null || lyricParams == null) return;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int w = lyricPanel.getWidth() > 0 ? lyricPanel.getWidth() : (int) estimateSize()[0];
        int h = lyricPanel.getHeight() > 0 ? lyricPanel.getHeight() : (int) estimateSize()[1];
        int align = sp == null ? -1 : sp.getInt("align", -1);
        if (align == 0) lyricParams.x = dp(8);
        else if (align == 1) lyricParams.x = Math.max(dp(8), (sw - w) / 2);
        else if (align == 2) lyricParams.x = Math.max(dp(8), sw - w - dp(8));
        lyricParams.x = clampInt(lyricParams.x, 0, Math.max(0, sw - w));
        lyricParams.y = clampInt(lyricParams.y, dp(24), Math.max(dp(24), sh - h - dp(40)));
        safeUpdate();
    }

    private void safeUpdate() {
        try {
            if (attached && lyricPanel != null && lyricParams != null) {
                wm.updateViewLayout(lyricPanel, lyricParams);
            }
        } catch (Throwable ignored) {
        }
    }

    private void removeWindow() {
        hideActionsNow();
        cancelOpenPlayer();
        cancelLongPress();
        try {
            if (attached && lyricPanel != null) wm.removeView(lyricPanel);
        } catch (Throwable ignored) {
        }
        attached = false;
        lyricPanel = null;
        lyricCard = null;
        lyricActions = null;
        btnLock = null;
        btnStyle = null;
    }

    private void cycleStyle() {
        int next = (sp.getInt("style", STYLE_CAPSULE) + 1) % 3;
        sp.edit().putInt("style", next).apply();
        if (lyricCard != null) {
            lyricCard.setStyle(next);
            lyricCard.post(this::clampAfterResize);
        }
        toast("歌词样式：" + styleLabel(next));
    }

    private void cycleFontSize() {
        float cur = lyricCard == null ? 17f : lyricCard.getTextSizeSp();
        int idx;
        if (cur < 16f) idx = 1;       // 15 -> 17
        else if (cur < 18f) idx = 2;  // 17 -> 19
        else idx = 0;                 // 19/自定义 -> 15
        float fs = FS_VALUES[idx];
        saveFontSize(fs);
        toast("歌词字号：" + Math.round(fs) + "sp");
    }

    private void saveFontSize(float spVal) {
        if (sp == null) return;
        float v = clampF(spVal, 12f, 28f);
        int idx = Math.abs(v - 15f) < 0.8f ? 0 : (Math.abs(v - 17f) < 0.8f ? 1 : (Math.abs(v - 19f) < 0.8f ? 2 : 1));
        sp.edit().putFloat("fs_sp", v).putInt("fs", idx).apply();
        if (lyricCard != null) lyricCard.setTextSizeSp(v);
        if (lyricCard != null) lyricCard.post(this::clampAfterResize);
    }

    private void clampAfterResize() {
        clampLyric();
    }

    // ==================== 音乐广播与歌词 ====================

    private void registerMusicReceiver() {
        if (musicReceiver != null) return;
        musicReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !intent.hasExtra("want")) return;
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
                if (lyricCard != null) {
                    lyricCard.setSongInfo(songName, songSinger);
                }
                boolean newRid = rid != null && !rid.isEmpty() && !rid.equals(currentRid);
                if (newRid) {
                    currentRid = rid;
                    offsetMs = getSharedPreferences("lyric_off", MODE_PRIVATE).getInt(rid, 0);
                    if (lyricCard != null) lyricCard.setOffset(offsetMs);
                    loadLyric(rid, name, singer);
                } else if (lines.isEmpty() && lyricCard != null && name != null && !name.isEmpty()) {
                    // 正在加载时不要每 170ms 重设一次，避免打断入场动画
                    if (!loadingLyric) lyricCard.setLines(name, "歌词加载中…");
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
            registerReceiver(musicReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(musicReceiver, f);
        }
        if (offsetReceiver == null) {
            offsetReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null) return;
                    String rid = intent.getStringExtra("rid");
                    if (rid != null && !rid.isEmpty() && currentRid != null && !currentRid.isEmpty()
                            && !rid.equals(currentRid)) return;
                    offsetMs = intent.getIntExtra("offset", 0);
                    if (lyricCard != null) lyricCard.setOffset(offsetMs);
                }
            };
            IntentFilter of = new IntentFilter(ACTION_LYRIC_OFFSET);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(offsetReceiver, of, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(offsetReceiver, of);
            }
        }
    }

    private void loadLyric(final String rid, final String name, final String singer) {
        lines.clear();
        currentLine = -1;
        loadingLyric = true;
        accentUrl = "";
        sourceTag = "";
        if (lyricCard != null) {
            lyricCard.setLines(name == null || name.isEmpty() ? songName : name, "歌词加载中…");
            lyricCard.setSongInfo(songName, songSinger);
            lyricCard.setTag("");
            lyricCard.setWords(0, null);
            lyricCard.setAccent(LyricCard.DEFAULT_ACCENT);
            lyricCard.setCover(null);
            lyricCard.setOffset(offsetMs);
        }
        fetch(rid, name, singer, 0);
    }

    private void fetch(final String rid, final String name, final String singer, final int round) {
        MusicMeta.Cb cb = info -> {
            if (!rid.equals(currentRid)) return;
            lines.clear();
            if (info != null && info.lyric != null) lines.addAll(info.lyric);
            pace = LyricTiming.paceOf(lines);
            if (info != null && info.cover != null && !info.cover.isEmpty()
                    && !info.cover.equals(accentUrl)) {
                accentUrl = info.cover;
                loadCoverArt(info.cover);
            }
            if (!lines.isEmpty()) {
                loadingLyric = false;
                currentLine = -1;
                if (lyricCard != null) {
                    String src = info == null || info.source == null ? "" : info.source;
                    sourceTag = src.isEmpty() ? "" : "歌词来源 " + src;
                    lyricCard.setTag(sourceTag);
                    lyricCard.setWords(0, null);
                }
                long nowU = android.os.SystemClock.uptimeMillis();
                updateLine(clock.now(nowU) + offsetMs, playing, 0, nowU);
                return;
            }
            if (round < 2) {
                if (lyricCard != null) lyricCard.setLines(name == null ? songName : name, "歌词加载中…");
                ui.postDelayed(() -> {
                    if (rid.equals(currentRid)) fetch(rid, name, singer, round + 1);
                }, 1500);
            } else {
                loadingLyric = false;
                if (lyricCard != null) {
                    lyricCard.setLines(name == null || name.isEmpty() ? songName : name,
                            "没取到歌词 · 点开播放页可重试");
                }
            }
        };
        if (round == 0) MusicMeta.load(rid, name, singer, cb);
        else MusicMeta.reload(rid, name, singer, cb);
    }

    private void loadCoverArt(final String url) {
        new Thread(() -> {
            android.graphics.Bitmap bmp = null;
            try {
                bmp = com.bumptech.glide.Glide.with(getApplicationContext())
                        .asBitmap().load(url).override(256, 256).submit().get();
            } catch (Throwable ignored) {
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
            });
        }, "lyric-cover").start();
    }

    private static int accentOf(android.graphics.Bitmap b) {
        if (b == null) return LyricCard.DEFAULT_ACCENT;
        int w = b.getWidth(), h = b.getHeight();
        if (w <= 0 || h <= 0) return LyricCard.DEFAULT_ACCENT;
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
        if (n == 0) return LyricCard.DEFAULT_ACCENT;
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(
                android.graphics.Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n)), hsv);
        hsv[1] = Math.min(0.58f, Math.max(0.32f, hsv[1] * 1.12f));
        hsv[2] = Math.min(0.98f, Math.max(0.84f, hsv[2]));
        int tint = android.graphics.Color.HSVToColor(hsv);
        int ar = (tint >> 16) & 255, ag = (tint >> 8) & 255, ab = tint & 255;
        int br = (LyricCard.DEFAULT_ACCENT >> 16) & 255, bg = (LyricCard.DEFAULT_ACCENT >> 8) & 255, bb = LyricCard.DEFAULT_ACCENT & 255;
        return 0xFF000000 | ((int) (ar * 0.65f + br * 0.35f) << 16)
                | ((int) (ag * 0.65f + bg * 0.35f) << 8)
                | (int) (ab * 0.65f + bb * 0.35f);
    }

    private void updateLine(long nowMs, boolean isPlaying, long rawPos, long atUptime) {
        if (lines.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < lines.size(); i++) {
            long t = timeOf(i);
            if (t <= nowMs) idx = i;
            else break;
        }
        if (idx < 0) idx = 0; // 前奏也先展示第一句作为预览
        long start = timeOf(idx);
        long nextT = idx + 1 < lines.size() ? timeOf(idx + 1) : start + 6000;
        String curText = lines.get(idx)[1];
        String curWords = lines.get(idx).length > 2 ? lines.get(idx)[2] : null;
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
        } catch (Throwable ignored) {
        }
        if (end <= start) end = LyricTiming.vocalEnd(start, nextT, curText, pace);
        if (end <= start) end = start + 1500;

        if (lyricCard != null && idx != currentLine) {
            currentLine = idx;
            String nxt = idx + 1 < lines.size() ? lines.get(idx + 1)[1] : "";
            lyricCard.setLines(curText, nxt);
            lyricCard.setLineSpan(start, end);
            lyricCard.setWords(start, curWords);
            lyricCard.setTag(sourceTag);
            lyricCard.post(this::clampAfterResize);
        }
    }

    private long timeOf(int i) {
        try {
            return Long.parseLong(lines.get(i)[0]);
        } catch (Exception e) {
            return 0;
        }
    }

    // ==================== 小工具 ====================

    private void openPlayer() {
        try {
            Intent open = new Intent(this, MusicPlayerActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(open);
        } catch (Throwable ignored) {
        }
    }

    private void toast(String s) {
        try {
            android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private static int clampInt(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static float clampF(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    // ==================== 生命周期 ====================

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_TOGGLE_LOCK.equals(intent.getAction())) {
            setLocked(!locked);
            toast(locked ? "歌词已锁定，可在通知栏解锁" : "歌词已解锁");
            return START_STICKY;
        }
        if (sp == null) return START_NOT_STICKY;
        boolean on = sp.getBoolean("enabled", true) && !sp.getBoolean("closed", false);
        if (!canOverlay(this)) on = false;
        if (on) {
            if (lyricPanel == null) buildWindow();
            else {
                applyPrefs();
                if (lyricCard != null) {
                    lyricCard.setStyle(sp.getInt("style", STYLE_CAPSULE));
                    applyPrefs();
                }
                clampAfterResize();
            }
            return START_STICKY;
        }
        removeWindow();
        stopSelf();
        return START_NOT_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (lyricCard != null) {
            int sw = getResources().getDisplayMetrics().widthPixels;
            lyricCard.setMaxTextWidth((int) (sw * 0.78f));
        }
        if (lyricPanel != null) lyricPanel.post(this::clampLyric);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        hideActionsNow();
        cancelOpenPlayer();
        cancelLongPress();
        try {
            if (musicReceiver != null) unregisterReceiver(musicReceiver);
        } catch (Throwable ignored) {
        }
        musicReceiver = null;
        try {
            if (offsetReceiver != null) unregisterReceiver(offsetReceiver);
        } catch (Throwable ignored) {
        }
        offsetReceiver = null;
        removeWindow();
    }
}
