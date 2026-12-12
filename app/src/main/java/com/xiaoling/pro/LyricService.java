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

        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String rid = intent.getStringExtra("rid");
                long pos = intent.getLongExtra("pos", 0);
                String name = intent.getStringExtra("name");
                if (rid != null && !rid.isEmpty() && !rid.equals(currentRid)) {
                    currentRid = rid;
                    loadLyric(rid, name);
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
        panel.setPadding(Icons.dp(this, 16), Icons.dp(this, 12),
                Icons.dp(this, 10), Icons.dp(this, 12));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 18));
        bg.setColor(0x66050710);
        bg.setStroke(Icons.dp(this, 0.8f), 0x33FFFFFF);
        panel.setBackground(bg);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        panel.addView(texts, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvCurrent = new TextView(this);
        tvCurrent.setText("小灵 Pro");
        tvCurrent.setTextColor(0xFFEAF2FA);
        tvCurrent.setTextSize(15);
        tvCurrent.setShadowLayer(6f, 0, 0, 0xCC000000);
        tvCurrent.setMaxWidth(Icons.dp(this, 240));
        tvCurrent.setSingleLine(true);
        tvCurrent.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(tvCurrent);

        tvNext = new TextView(this);
        tvNext.setText("拖动移动 · 点锁固定");
        tvNext.setTextColor(0x99CFE3F2);
        tvNext.setTextSize(10);
        tvNext.setShadowLayer(4f, 0, 0, 0xCC000000);
        tvNext.setMaxWidth(Icons.dp(this, 240));
        tvNext.setSingleLine(true);
        tvNext.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextLp.topMargin = Icons.dp(this, 4);
        texts.addView(tvNext, nextLp);

        btnLock = new ImageView(this);
        Icons.set(btnLock, locked ? "lock" : "unlock", locked ? Icons.CYAN : 0x88CFE3F2);
        btnLock.setPadding(Icons.dp(this, 8), Icons.dp(this, 8),
                Icons.dp(this, 8), Icons.dp(this, 8));
        LinearLayout.LayoutParams lockLp = new LinearLayout.LayoutParams(
                Icons.dp(this, 34), Icons.dp(this, 34));
        lockLp.leftMargin = Icons.dp(this, 10);
        panel.addView(btnLock, lockLp);

        btnLock.setOnClickListener(v -> {
            setLocked(!locked);
            android.widget.Toast.makeText(this,
                    locked ? "已锁定：去通知栏点「解锁歌词」可解开" : "已解锁：可以自由拖动",
                    android.widget.Toast.LENGTH_SHORT).show();
        });

        panel.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = params.x;
                        startY = params.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = startX + (int) (e.getRawX() - downX);
                        params.y = startY + (int) (e.getRawY() - downY);
                        safeUpdate();
                        return true;
                    case MotionEvent.ACTION_UP:
                        sp.edit().putInt("x", params.x).putInt("y", params.y).apply();
                        return true;
                    default:
                        return false;
                }
            }
        });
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
        if (btnLock != null) Icons.set(btnLock, v ? "lock" : "unlock", v ? Icons.CYAN : 0x88CFE3F2);
        applyFlags();
    }

    private void loadLyric(final String rid, final String name) {
        lines.clear();
        currentLine = -1;
        if (tvCurrent != null && name != null) tvCurrent.setText(name);
        MusicMeta.load(rid, info -> {
            lines.clear();
            if (info != null && info.lyric != null) lines.addAll(info.lyric);
            if (lines.isEmpty() && tvNext != null) tvNext.setText("这首歌没有歌词");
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
        tvCurrent.setText(idx >= 0 ? lines.get(idx)[1] : "小灵 Pro");
        tvNext.setText(idx + 1 < lines.size() ? lines.get(idx + 1)[1] : "");
    }

    public static boolean canOverlay(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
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