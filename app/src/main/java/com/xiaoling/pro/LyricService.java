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
    private TextView tvCurrent;
    private TextView tvNext;
    private ImageView btnLock;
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
        try {
            int idx = sp.getInt("fs", 1);
            float size = idx == 0 ? 14f : (idx == 1 ? 16f : 18f);
            if (tvCurrent != null) tvCurrent.setTextSize(size);
            if (tvNext != null) tvNext.setTextSize(Math.max(10f, size - 4f));
        } catch (Exception ignored) {
        }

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
                } else if (lines.isEmpty() && name != null && tvCurrent != null) {
                    tvCurrent.setText(name);
                }
                updateLine(pos);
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
        panel.setPadding(Icons.dp(this, 18), Icons.dp(this, 11),
                Icons.dp(this, 8), Icons.dp(this, 11));

        // 磨砂暖黑底 + 细高光边，比纯黑方块crisp得多
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xCC1A1418, 0xCC120E12});
        bg.setCornerRadius(Icons.dp(this, 22));
        bg.setStroke(Icons.dp(this, 0.9f), 0x40FFFFFF);
        panel.setBackground(bg);
        if (Build.VERSION.SDK_INT >= 21) panel.setElevation(Icons.dp(this, 6));

        // 左侧一条暖色呼吸条，代替生硬的图标
        View accent = new View(this);
        GradientDrawable accentBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFFFFB38A, 0xFFFF7C9B});
        accentBg.setCornerRadius(Icons.dp(this, 2));
        accent.setBackground(accentBg);
        LinearLayout.LayoutParams accentLp = new LinearLayout.LayoutParams(
                Icons.dp(this, 3), Icons.dp(this, 26));
        accentLp.rightMargin = Icons.dp(this, 12);
        panel.addView(accent, accentLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        panel.addView(texts, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvCurrent = new TextView(this);
        tvCurrent.setText("小灵 Pro");
        tvCurrent.setTextColor(0xFFFDF6F2);
        tvCurrent.setTextSize(16);
        tvCurrent.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tvCurrent.setShadowLayer(8f, 0, 1, 0xCC000000);
        int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f)
                - Icons.dp(this, 96);
        tvCurrent.setMaxWidth(Math.max(Icons.dp(this, 180), maxW));
        tvCurrent.setSingleLine(false);
        tvCurrent.setMaxLines(3);
        tvCurrent.setEllipsize(null);
        tvCurrent.setHorizontallyScrolling(false);
        texts.addView(tvCurrent);

        tvNext = new TextView(this);
        tvNext.setText("拖动移动 · 点锁固定");
        tvNext.setTextColor(0xA6FFD9CB);
        tvNext.setTextSize(11);
        tvNext.setShadowLayer(5f, 0, 1, 0xCC000000);
        tvNext.setMaxWidth(Math.max(Icons.dp(this, 180), maxW));
        tvNext.setSingleLine(false);
        tvNext.setMaxLines(2);
        tvNext.setEllipsize(null);
        tvNext.setHorizontallyScrolling(false);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextLp.topMargin = Icons.dp(this, 3);
        texts.addView(tvNext, nextLp);

        btnLock = new ImageView(this);
        Icons.set(btnLock, locked ? "lock" : "unlock", locked ? 0xFFFF9DAF : 0x99FFD9CB);
        btnLock.setPadding(Icons.dp(this, 9), Icons.dp(this, 9),
                Icons.dp(this, 9), Icons.dp(this, 9));
        LinearLayout.LayoutParams lockLp = new LinearLayout.LayoutParams(
                Icons.dp(this, 32), Icons.dp(this, 32));
        lockLp.leftMargin = Icons.dp(this, 12);
        panel.addView(btnLock, lockLp);

        ImageView btnClose = new ImageView(this);
        Icons.set(btnClose, "close", 0x88FFD9CB);
        btnClose.setPadding(Icons.dp(this, 8), Icons.dp(this, 8),
                Icons.dp(this, 8), Icons.dp(this, 8));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                Icons.dp(this, 28), Icons.dp(this, 28));
        closeLp.leftMargin = Icons.dp(this, 4);
        panel.addView(btnClose, closeLp);
        btnClose.setOnClickListener(v -> {
            getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit().putBoolean("closed", true).apply();
            android.widget.Toast.makeText(this, "已关闭悬浮歌词（可在设置里重新开启）",
                    android.widget.Toast.LENGTH_SHORT).show();
            stopSelf();
        });

        btnLock.setOnClickListener(v -> {
            setLocked(!locked);
            android.widget.Toast.makeText(this,
                    locked ? "已锁定：去通知栏点「解锁歌词」可解开" : "已解锁：可以自由拖动",
                    android.widget.Toast.LENGTH_SHORT).show();
        });

        panel.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            long lastTap = 0;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = params.x;
                        startY = params.y;
                        panel.animate().scaleX(1.03f).scaleY(1.03f).alpha(0.94f)
                                .setDuration(110).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = startX + (int) (e.getRawX() - downX);
                        params.y = startY + (int) (e.getRawY() - downY);
                        safeUpdate();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_UP:
                        panel.animate().scaleX(1f).scaleY(1f).alpha(1f)
                                .setDuration(160).start();
                        clampPosition();
                        sp.edit().putInt("x", params.x).putInt("y", params.y).apply();
                        if (Math.abs(e.getRawX() - downX) < 8 && Math.abs(e.getRawY() - downY) < 8) {
                            long now = System.currentTimeMillis();
                            if (now - lastTap < 320) {
                                cycleFontSize();
                                lastTap = 0;
                            } else {
                                lastTap = now;
                                // 单击浮窗直接进播放页
                                try {
                                    Intent open = new Intent(LyricService.this, MusicPlayerActivity.class);
                                    open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                    startActivity(open);
                                } catch (Exception ignored) {
                                }
                            }
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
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

    /** 双击浮窗切字号：14 / 16 / 18 */
    private void cycleFontSize() {
        int idx = sp.getInt("fs", 1);
        idx = (idx + 1) % 3;
        sp.edit().putInt("fs", idx).apply();
        float size = idx == 0 ? 14f : (idx == 1 ? 16f : 18f);
        tvCurrent.setTextSize(size);
        tvNext.setTextSize(Math.max(10f, size - 4f));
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
        if (locked) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        params.flags = flags;
        safeUpdate();
        if (btnLock != null) btnLock.setVisibility(locked ? View.GONE : View.VISIBLE);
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
        if (tvCurrent != null && name != null) tvCurrent.setText(name);
        if (tvNext != null) tvNext.setText("歌词加载中…");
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
                if (tvNext != null) tvNext.setText("");
                return;
            }
            if (round < 2) {
                if (tvNext != null) tvNext.setText("歌词加载中…");
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                        () -> fetch(rid, name, singer, round + 1), 1500);
            } else if (tvNext != null) {
                tvNext.setText("没取到歌词 · 点列表重播一次试试");
            }
        });
    }

    private void updateLine(long pos) {
        if (lines.isEmpty() || tvCurrent == null) return;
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
        if (idx == currentLine) return;
        currentLine = idx;
        final int cur = idx;
        tvCurrent.animate().alpha(0f).setDuration(90).withEndAction(() -> {
            tvCurrent.setText(cur >= 0 ? lines.get(cur)[1] : "小灵 Pro");
            tvCurrent.animate().alpha(1f).setDuration(160).start();
        }).start();
        tvNext.setText(cur + 1 < lines.size() ? lines.get(cur + 1)[1] : "");
    }

    public static boolean canOverlay(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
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