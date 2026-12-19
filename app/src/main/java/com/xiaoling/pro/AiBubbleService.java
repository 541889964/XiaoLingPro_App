package com.xiaoling.pro;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.pm.ServiceInfo;
import androidx.core.app.NotificationCompat;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 小灵桌宠悬浮服务：
 * 1. 桌面上是一只按 DeepSeek 官方蓝鲸「呆呆」模样重画的蓝鲸桌宠，可拖动、吸边并记住位置；
 * 2. 点一下桌宠直接进入纯语音聊天：不出现输入框、不弹输入法，直接开口说话，自动发送并朗读回复；
 * 3. 复制了抖音分享链接后点桌宠，自动读取剪贴板里的抖音链接，后台识曲（听背景音乐）并直接播放；
 * 4. 所有对话与操作统一交给云端 AI，回复用拟人女声朗读，断网自动回退本机女声。
 */
public class AiBubbleService extends Service {
    public static final String ACTION_CLIPBOARD_RESULT = "com.xiaoling.pro.action.CLIPBOARD_RESULT";
    public static final String EXTRA_CLIP_TEXT = "clip_text";


    private static final String PREFS = "ai_bubble_pos";
    private static volatile boolean running = false;
    private static volatile AiBubbleService sInstance = null;

    private WindowManager wm;
    private AiPetView pet;
    private WindowManager.LayoutParams petLp;
    private int petSize;
    private boolean petHidden = false;

    // 悬浮字幕气泡：不抢焦点、不弹输入法，直接贴在桌宠旁边显示「在听 / 识别 / 回复」
    private PetCaptionView captionView;
    private WindowManager.LayoutParams captionLp;
    private boolean captionAttached = false;
    private Runnable captionHideRunnable;
    private int captionWidth;

    // 桌宠旁的迷你音乐控制条：上一首 / 播放暂停 / 下一首（有歌时自动出现，不占屏幕）
    private LinearLayout petBar;
    private WindowManager.LayoutParams petBarLp;
    private ImageView petBarPlay;
    private TextView petBarTitle;
    private boolean petBarAttached = false;
    private boolean shotHidPetBar = false;
    private BroadcastReceiver musicBarReceiver;
    private int petBarWidth;

    // 桌宠触摸/拖动
    private boolean petHoldStarted = false;
    private boolean petStopOnRelease = false;
    private float petDownRawX, petDownRawY, petLastRawX, petLastRawY, petVelX, petVelY;
    private int petDownX, petDownY;
    private long petLastMoveTime;
    private Runnable petHoldRunnable;
    private ValueAnimator snapAnim;

    // 剪贴板聚焦探针（读取抖音链接用，不显示任何界面）
    private View clipProbeView;
    private boolean clipProbeDone = true;
    private Runnable clipProbeTimeout;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // 悬浮聊天窗
    private View panelRoot;
    private View closingPanel;
    private WindowManager.LayoutParams panelLp;
    private LinearLayout panel;
    private ScrollView msgScroll;
    private LinearLayout msgList;
    private FrameLayout btnSend;
    private TextView tvSendIcon, tvStatus, tvVoice, tvTitle, tvMicHint;
    private ImageView btnMic, btnExpand, btnClose;
    private AiPetView avatar;
    private boolean panelOpen = false;
    private boolean destroyed = false;

    // 对话状态
    private boolean busy = false;
    private boolean typing = false;
    private int typingTick = 0;
    private Runnable typingRunnable;
    private TextView streamingBubble;
    private AiTask currentTask;
    private BroadcastReceiver shotReceiver;
    private boolean shotFlowActive = false;
    private String shotPrompt = "";
    private boolean shotHidPet = false;
    private boolean shotHidCaption = false;
    private boolean shotHidPanel = false;
    // 省电/性能：屏幕是否点亮、是否省电模式、前后台监听
    private boolean screenInteractive = true;
    private boolean powerSaveMode = false;
    private BroadcastReceiver petPowerReceiver;
    private BroadcastReceiver petUiReceiver;

    // 语音识别
    private LocalAsr localAsr;
    private LocalAsr.Listener asrListener;
    private boolean listening = false;
    private boolean gotResult = false;
    private boolean suppressResult = false;
    private boolean voiceHoldMode = false;
    private boolean voiceStopping = false;
    // 仅保留用户语音输入（识别用户说话）；AI 不再朗读回复
    // 桌宠/语音暂停音乐的状态机：epoch 每次用户主动操作递增，过期的自动续播一律作废
    private static final Object MUSIC_GATE = new Object();
    private static volatile boolean musicPausedByVoice = false;
    private static volatile int musicPendingEpoch = -1;
    private static volatile int musicEpoch = 0;
    private static final java.util.concurrent.atomic.AtomicInteger musicResumeSeq =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private boolean speechCaptionShowing = false;
    private boolean clipProbeForParse = false;

    // 剪贴板抖音链接 → 后台识曲并播放
    private ClipboardManager clipManager;
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;
    private boolean panelReadyHandled = false;
    private boolean clipboardLinkHandled = false;
    private boolean linkBusy = false;
    private TextView linkBubble;
    private String lastHandledClip = "";

    // 桌宠触摸状态
    private boolean dragMoved = false;
    private boolean longFired = false;
    private boolean petDoubleTap = false;
    private long petLastTapUp = 0L;

    public static boolean isRunning() {
        return running;
    }

    /** AI 页截屏时也把桌宠/字幕/悬浮面板藏起来，不让它们出现在截给 AI 的画面里 */
    public static void hideOverlaysForShot() {
        final AiBubbleService s = sInstance;
        if (s != null) {
            s.ui.post(() -> {
                if (!s.destroyed) s.hideShotOverlays();
            });
        }
    }

    public static void restoreOverlaysAfterShot() {
        final AiBubbleService s = sInstance;
        if (s != null) {
            s.ui.post(() -> {
                if (!s.destroyed) s.restoreShotOverlays();
            });
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CLIPBOARD_RESULT.equals(intent.getAction())) {
            String txt = intent.getStringExtra(EXTRA_CLIP_TEXT);
            if (txt != null && douyinLinkFrom(txt) != null) {
                lastHandledClip = txt;
                handleDouyinLink(txt);
            } else {
                notifyNoLinkFound();
            }
        }
        return START_STICKY;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            stopSelf();
            return;
        }
        sInstance = this;
        registerShotReceiver();
        initPetPowerState();
        addPet();
        registerMusicBarReceiver();
        refreshPetBar();
        startPetForeground();
        prewarmRecognizer();
    }

    // ==================== 省电 / 后台 CPU 控制 ====================

    private void initPetPowerState() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                screenInteractive = pm.isInteractive();
                powerSaveMode = pm.isPowerSaveMode();
            }
        } catch (Throwable ignored) {
        }
        registerPetPowerReceivers();
        applyPetPowerMode();
    }

    private void registerPetPowerReceivers() {
        unregisterPetPowerReceivers();
        try {
            petUiReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    applyPetPowerMode();
                }
            };
            IntentFilter uiF = new IntentFilter(XLApp.ACTION_UI);
            ScreenCaptureActivity.registerShotReceiver(this, petUiReceiver, uiF);
        } catch (Throwable ignored) {
            petUiReceiver = null;
        }
        try {
            petPowerReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null || intent.getAction() == null) return;
                    String act = intent.getAction();
                    if (Intent.ACTION_SCREEN_ON.equals(act)) {
                        screenInteractive = true;
                        if (!petHidden && pet != null) {
                            ui.post(() -> {
                                if (!destroyed && pet != null && !petHidden && !draggingPet()) pet.reactWave();
                            });
                        }
                    } else if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                        screenInteractive = false;
                    } else if (android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(act)) {
                        try {
                            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                            if (pm != null) powerSaveMode = pm.isPowerSaveMode();
                        } catch (Throwable ignored) {
                        }
                    }
                    applyPetPowerMode();
                }
            };
            IntentFilter pf = new IntentFilter();
            pf.addAction(Intent.ACTION_SCREEN_ON);
            pf.addAction(Intent.ACTION_SCREEN_OFF);
            pf.addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(petPowerReceiver, pf, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(petPowerReceiver, pf);
        } catch (Throwable ignored) {
            petPowerReceiver = null;
        }
    }

    private boolean draggingPet() {
        return dragMoved || petHoldStarted || petDoubleTap;
    }

    private void unregisterPetPowerReceivers() {
        if (petUiReceiver != null) {
            try {
                unregisterReceiver(petUiReceiver);
            } catch (Throwable ignored) {
            }
            petUiReceiver = null;
        }
        if (petPowerReceiver != null) {
            try {
                unregisterReceiver(petPowerReceiver);
            } catch (Throwable ignored) {
            }
            petPowerReceiver = null;
        }
    }

    /**
     * 只有“屏幕亮着 + 没开省电模式 + 小灵界面在前台或悬浮聊天面板打开”时才播放桌宠待机呼吸。
     * 切到游戏/别的 App 后待机动画完全停帧；听写、朗读、拖动等用户主动交互期间仍正常动。
     */
    private void applyPetPowerMode() {
        boolean allowIdle = !petHidden && screenInteractive && !powerSaveMode && (XLApp.uiForeground || panelOpen);
        try {
            if (pet != null) pet.setIdleAnimationAllowed(allowIdle);
            if (avatar != null) avatar.setIdleAnimationAllowed(allowIdle);
        } catch (Throwable ignored) {
        }
    }

    /** 提前把内置离线语音模型准备好，第一次点桌宠就能直接说，不依赖系统语音服务。 */
    private void prewarmRecognizer() {
        try {
            localAsr = LocalAsr.get(this);
            localAsr.prepare();
        } catch (Exception ignored) {
        }
    }

    // ==================== 桌宠窗口 ====================

    private void addPet() {
        SharedPreferences spPref = getSharedPreferences(PREFS, MODE_PRIVATE);
        petHidden = spPref.getBoolean("pet_hidden", false);
        petSize = petSizePx();
        pet = new AiPetView(this);
        pet.setAnimated(!petHidden);
        pet.setContentDescription("小灵大肥鱼桌宠：点一下直接说话，说完再点一下或按住松开就发送；拖动会撒娇摇摆");

        petLp = new WindowManager.LayoutParams(petSize, petSize,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        petLp.gravity = Gravity.TOP | Gravity.START;

        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int defX = Math.max(0, sw - petSize - dp(6));
        int defY = Math.min(sh - petSize - dp(96), Math.max(dp(96), (int) (sh * 0.32f)));
        restorePetPos(spPref, sw, sh, defX, defY);

        petHoldRunnable = () -> {
            if (destroyed || panelOpen || dragMoved || petHoldStarted || petStopOnRelease) return;
            if (listening) return;
            petHoldStarted = true;
            voiceHoldMode = true;
            Haptics.hold(AiBubbleService.this);
            startVoiceFromPet(true);
        };

        pet.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (snapAnim != null) {
                            snapAnim.cancel();
                            snapAnim = null;
                        }
                        petDownX = petLp.x;
                        petDownY = petLp.y;
                        petDownRawX = petLastRawX = e.getRawX();
                        petDownRawY = petLastRawY = e.getRawY();
                        petVelX = 0f;
                        petVelY = 0f;
                        petLastMoveTime = SystemClock.uptimeMillis();
                        dragMoved = false;
                        petHoldStarted = false;
                        long nowDown = SystemClock.uptimeMillis();
                        petDoubleTap = listening && !voiceHoldMode && nowDown - petLastTapUp < 360L;
                        petStopOnRelease = listening && !petDoubleTap;
                        v.animate().cancel();
                        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start();
                        pet.setPressedState(true);
                        ui.removeCallbacks(petHoldRunnable);
                        if (!listening) {
                            ui.postDelayed(petHoldRunnable, 300);
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float rawX = e.getRawX();
                        float rawY = e.getRawY();
                        float dx = rawX - petDownRawX;
                        float dy = rawY - petDownRawY;
                        if (!dragMoved && !petHoldStarted) {
                            float slop = dp(9);
                            if (Math.hypot(dx, dy) > slop) {
                                dragMoved = true;
                                petDoubleTap = false;
                                petStopOnRelease = false;
                                ui.removeCallbacks(petHoldRunnable);
                                if (listening) cancelListening();
                                hideCaption();
                                v.animate().cancel();
                                v.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                                pet.setPressedState(false);
                                pet.startDrag();
                                Haptics.tap(AiBubbleService.this);
                            }
                        }
                        if (dragMoved) {
                            long nowT = SystemClock.uptimeMillis();
                            float dt = Math.max(0.008f, (nowT - petLastMoveTime) / 1000f);
                            float vx = (rawX - petLastRawX) / dt;
                            float vy = (rawY - petLastRawY) / dt;
                            petVelX = petVelX * 0.55f + vx * 0.45f;
                            petVelY = petVelY * 0.55f + vy * 0.45f;
                            petLastRawX = rawX;
                            petLastRawY = rawY;
                            petLastMoveTime = nowT;
                            pet.setDragVelocity(petVelX, petVelY);
                            int sw = getResources().getDisplayMetrics().widthPixels;
                            int sh = getResources().getDisplayMetrics().heightPixels;
                            petLp.x = clamp(petDownX + (int) dx, 0, Math.max(0, sw - petSize));
                            petLp.y = clamp(petDownY + (int) dy, dp(24), Math.max(dp(24), sh - petSize - dp(24)));
                            try {
                                wm.updateViewLayout(pet, petLp);
                            } catch (Exception ignored) {
                            }
                            updateCaptionPosition();
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        ui.removeCallbacks(petHoldRunnable);
                        pet.setPressedState(false);
                        v.animate().cancel();
                        v.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
                        boolean canceled = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
                        if (canceled) petDoubleTap = false;
                        if (petDoubleTap && !canceled) {
                            // 双击桌宠：摸摸头，取消刚开始的收音，不发出去
                            petDoubleTap = false;
                            petLastTapUp = 0L;
                            petHoldStarted = false;
                            petStopOnRelease = false;
                            if (listening) cancelListening();
                            Haptics.hold(AiBubbleService.this);
                            performPetAction("pat");
                            toast("摸摸头～");
                            return true;
                        }
                        if (dragMoved) {
                            dragMoved = false;
                            petHoldStarted = false;
                            petStopOnRelease = false;
                            float vx = petVelX, vy = petVelY;
                            petVelX = 0f;
                            petVelY = 0f;
                            snapToEdge(vx, vy);
                            return true;
                        }
                        if (canceled) {
                            petHoldStarted = false;
                            petStopOnRelease = false;
                            return true;
                        }
                        if (petHoldStarted) {
                            // 按住说话：松开立即结束并发送
                            petHoldStarted = false;
                            if (listening) stopListening();
                            return true;
                        }
                        if (petStopOnRelease) {
                            // 点一下开始听，再点一下结束并发送
                            petStopOnRelease = false;
                            if (listening) {
                                Haptics.click(AiBubbleService.this);
                                stopListening();
                            }
                            return true;
                        }
                        // 轻点：先快速看剪贴板有没有抖音链接，没有就直接开口说话
                        Haptics.click(AiBubbleService.this);
                        pet.playTapBounce();
                        petLastTapUp = SystemClock.uptimeMillis();
                        probeClipboardThenVoice();
                        return true;
                    }
                }
                return false;
            }
        });

        if (petHidden) {
            // 被隐藏：不挂窗口、停掉动画，后台不烧 CPU；从设置或 AI 说「显示桌宠」再回来
            pet.setAnimated(false);
        } else {
            try {
                wm.addView(pet, petLp);
            } catch (Exception e) {
                running = false;
                stopSelf();
                return;
            }
        }
        applyPetPowerMode();
    }

    /** 松手后带惯性滑到最近的屏幕边缘，再让桌宠落地 Q 弹 / 转圈圈。 */
    private void snapToEdge(final float vx, final float vy) {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        final int startX = petLp.x;
        final int targetX = (petLp.x + petSize / 2 < sw / 2) ? dp(4) : Math.max(0, sw - petSize - dp(4));
        final int maxY = Math.max(dp(24), sh - petSize - dp(24));
        if (petLp.y > maxY) petLp.y = maxY;
        if (petLp.y < dp(24)) petLp.y = dp(24);
        try {
            wm.updateViewLayout(pet, petLp);
        } catch (Exception ignored) {
        }
        if (startX == targetX) {
            pet.endDrag(vx, vy);
            savePetPos();
            updateCaptionPosition();
            return;
        }
        if (snapAnim != null) snapAnim.cancel();
        ValueAnimator anim = ValueAnimator.ofInt(startX, targetX);
        anim.setDuration(190);
        anim.setInterpolator(new DecelerateInterpolator(1.7f));
        anim.addUpdateListener(a -> {
            if (pet == null || petLp == null || wm == null || panelOpen) return;
            petLp.x = (int) a.getAnimatedValue();
            try {
                wm.updateViewLayout(pet, petLp);
            } catch (Exception ignored) {
            }
            updateCaptionPosition();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                if (snapAnim == a) snapAnim = null;
                if (pet != null) pet.endDrag(vx, vy);
                savePetPos();
                updateCaptionPosition();
            }

            @Override
            public void onAnimationCancel(Animator a) {
                if (snapAnim == a) snapAnim = null;
            }
        });
        snapAnim = anim;
        anim.start();
    }

    private void savePetPos() {
        if (petLp == null) return;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        // 不同手机分辨率/刘海高度不同，保存成 0~1 的相对坐标更稳
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        float rx = sw <= petSize ? 0f : Math.max(0f, Math.min(1f, petLp.x / (float) (sw - petSize)));
        float ry = sh <= petSize ? 0f : Math.max(0f, Math.min(1f, petLp.y / (float) (sh - petSize)));
        sp.edit().putInt("x", petLp.x).putInt("y", petLp.y)
                .putFloat("rx", rx).putFloat("ry", ry).apply();
    }

    /** 服务启动时用相对坐标恢复桌宠位置，换分辨率也不会跑出屏幕。 */
    private void restorePetPos(SharedPreferences sp, int sw, int sh, int defX, int defY) {
        if (sp.contains("rx") && sp.contains("ry")) {
            float rx = sp.getFloat("rx", 1f);
            float ry = sp.getFloat("ry", 0.32f);
            petLp.x = clamp(Math.round(rx * Math.max(0, sw - petSize)), 0, Math.max(0, sw - petSize));
            petLp.y = clamp(Math.round(ry * Math.max(0, sh - petSize)), dp(32), Math.max(dp(32), sh - petSize - dp(40)));
        } else {
            petLp.x = clamp(sp.getInt("x", defX), 0, Math.max(0, sw - petSize));
            petLp.y = clamp(sp.getInt("y", defY), dp(32), Math.max(dp(32), sh - petSize - dp(40)));
        }
    }

    // ==================== 桌宠大小 / 显示隐藏 ====================

    private int sizeIndex() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        int v = sp.getInt("pet_size", 1);
        return v < 0 ? 0 : (v > 3 ? 3 : v);
    }

    private float sizeFactor() {
        switch (sizeIndex()) {
            case 0: return 0.72f;
            case 2: return 1.28f;
            case 3: return 1.58f;
            default: return 1.0f;
        }
    }

    private int petSizePx() {
        return Math.round(dp(92) * sizeFactor());
    }

    /** 切换桌宠尺寸档位（0 小 / 1 中 / 2 大），保存后实时生效。 */
    public void cyclePetSize() {
        int next = (sizeIndex() + 1) % 4;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("pet_size", next).apply();
        applyPetSize();
    }

    public void applyPetSize() {
        if (pet == null || petLp == null) return;
        petSize = petSizePx();
        petLp.width = petSize;
        petLp.height = petSize;
        try {
            if (pet.isAttachedToWindow()) wm.updateViewLayout(pet, petLp);
        } catch (Exception ignored) {
        }
        savePetPos();
        updatePetBarPosition();
    }

    public void setPetHidden(boolean hide) {
        if (destroyed) return;
        petHidden = hide;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("pet_hidden", hide).apply();
        ui.post(() -> {
            if (destroyed || pet == null) return;
            if (hide) {
                pet.setAnimated(false);
                pet.setSpeaking(false);
                pet.setThinking(false);
                try {
                    if (pet.isAttachedToWindow()) wm.removeView(pet);
                } catch (Exception ignored) {
                }
                hideCaption();
                hidePetBar();
            } else {
                pet.setAnimated(true);
                applyPetSize();
                try {
                    if (!pet.isAttachedToWindow()) wm.addView(pet, petLp);
                    int sw = getResources().getDisplayMetrics().widthPixels;
                    int sh = getResources().getDisplayMetrics().heightPixels;
                    restorePetPos(getSharedPreferences(PREFS, MODE_PRIVATE), sw, sh,
                            Math.max(0, sw - petSize - dp(6)),
                            Math.min(sh - petSize - dp(96), Math.max(dp(96), (int) (sh * 0.32f))));
                    wm.updateViewLayout(pet, petLp);
                } catch (Exception ignored) {
                }
                refreshPetBar();
            }
            applyPetPowerMode();
        });
    }

    public static boolean isPetHidden(Context c) {
        if (c == null) return false;
        return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("pet_hidden", false);
    }

    /** 供设置页 / AI 指令调用：服务在跑就实时生效，服务没跑就只写偏好，下次启动按偏好来。 */
    public static void requestPetHidden(Context c, boolean hide) {
        if (c == null) return;
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("pet_hidden", hide).apply();
        AiBubbleService s = sInstance;
        if (s != null) s.ui.post(() -> s.setPetHidden(hide));
    }

    /** 设置页点尺寸档位：0→1→2→0，服务在跑就实时刷新窗口。 */
    public static void cycleSizeStatic(Context c) {
        if (c == null) return;
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        int next = (Math.max(0, Math.min(3, sp.getInt("pet_size", 1))) + 1) % 4;
        sp.edit().putInt("pet_size", next).apply();
        AiBubbleService s = sInstance;
        if (s != null) s.ui.post(() -> s.applyPetSize());
    }

    /** 桌宠当前尺寸档位名，给设置页展示。 */
    public static String sizeName(Context c) {
        int v = c.getSharedPreferences(PREFS, MODE_PRIVATE).getInt("pet_size", 1);
        switch (v) {
            case 0: return "小";
            case 2: return "大";
            case 3: return "特大";
            default: return "中";
        }
    }

    /** 指定档位设置桌宠大小（0 小 / 1 中 / 2 大 / 3 特大）。 */
    public void setPetSizeIndex(int idx) {
        int v = Math.max(0, Math.min(3, idx));
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("pet_size", v).apply();
        applyPetSize();
    }

    public static void requestPetSize(Context c, int idx) {
        if (c == null) return;
        int v = Math.max(0, Math.min(3, idx));
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("pet_size", v).apply();
        AiBubbleService s = sInstance;
        if (s != null) s.ui.post(() -> s.applyPetSize());
    }

    // ==================== 桌宠动作 / 心情 ====================

    private static final String KEY_PET_MOOD = "pet_mood";

    public static int petMood(Context c) {
        if (c == null) return 60;
        return Math.max(0, Math.min(100, c.getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_PET_MOOD, 60)));
    }

    public static String petMoodName(Context c) {
        int m = petMood(c);
        if (m >= 85) return "超开心";
        if (m >= 60) return "开心";
        if (m >= 35) return "还不错";
        return "有点闷";
    }

    private void bumpPetMood(int delta) {
        try {
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            int m = Math.max(0, Math.min(100, sp.getInt(KEY_PET_MOOD, 60) + delta));
            sp.edit().putInt(KEY_PET_MOOD, m).apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * 让桌宠立刻做指定动作：dance/roll/shy/angry/surprise/look/bow/eat/kiss/pat/heart/wave/
     * spin/stretch/sleepy/hop/random，也支持 hide/show 和 size:small|medium|large|xlarge。
     */
    public void performPetAction(final String action) {
        if (destroyed || pet == null) return;
        ui.post(() -> {
            if (destroyed || pet == null) return;
            String k = action == null ? "" : action.trim().toLowerCase(java.util.Locale.ROOT);
            if (k.startsWith("size")) {
                if (k.contains("small") || k.contains("little") || k.contains("小")) setPetSizeIndex(0);
                else if (k.contains("xlarge") || k.contains("xl") || k.contains("特大") || k.contains("超大")) setPetSizeIndex(3);
                else if (k.contains("large") || k.contains("big") || k.contains("大")) setPetSizeIndex(2);
                else setPetSizeIndex(1);
                bumpPetMood(2);
                return;
            }
            if (k.equals("hide") || k.contains("隐藏") || k.contains("藏起来")) {
                setPetHidden(true);
                return;
            }
            if (k.equals("show") || k.contains("显示") || k.contains("出来") || k.contains("回来")) {
                setPetHidden(false);
                bumpPetMood(2);
                return;
            }
            if (!k.isEmpty() && k.contains("小") && k.contains("大")) k = "random";
            if (petHidden) setPetHidden(false);
            Runnable run;
            if (k.contains("hop") || k.contains("jump") || k.contains("蹦") || k.contains("跳一下")) run = pet::reactHop;
            else if (k.contains("dance") || k.contains("舞") || k.contains("跳")) run = pet::reactDance;
            else if (k.contains("roll") || k.contains("翻滚") || k.contains("打滚")) run = pet::reactRoll;
            else if (k.contains("shy") || k.contains("害羞") || k.contains("脸红") || k.contains("卖萌") || k.contains("撒娇")) run = pet::reactShy;
            else if (k.contains("angry") || k.contains("生气") || k.contains("哼")) run = pet::reactAngry;
            else if (k.contains("surprise") || k.contains("吓") || k.contains("惊讶") || k.contains("吃惊")) run = pet::reactSurprise;
            else if (k.contains("look") || k.contains("张望") || k.contains("看看")) run = pet::reactLook;
            else if (k.contains("bow") || k.contains("鞠躬") || k.contains("点头") || k.contains("谢谢")) run = pet::reactBow;
            else if (k.contains("eat") || k.contains("吃") || k.contains("喂")) run = pet::reactEat;
            else if (k.contains("kiss") || k.contains("亲") || k.contains("么么")) run = pet::reactKiss;
            else if (k.contains("pat") || k.contains("摸")) run = pet::reactPat;
            else if (k.contains("heart") || k.contains("爱心") || k.contains("比心")) run = pet::reactHeart;
            else if (k.contains("wave") || k.contains("挥手") || k.contains("招手")) run = pet::reactWave;
            else if (k.contains("spin") || k.contains("转圈")) run = pet::reactSpin;
            else if (k.contains("stretch") || k.contains("懒腰")) run = pet::reactStretch;
            else if (k.contains("sleep") || k.contains("睡") || k.contains("瞌睡")) run = pet::reactSleepy;
            else {
                // random 或没听懂的关键词：随机抽一个动作
                int pick = new java.util.Random().nextInt(16);
                switch (pick) {
                    case 0: run = pet::reactDance; break;
                    case 1: run = pet::reactRoll; break;
                    case 2: run = pet::reactShy; break;
                    case 3: run = pet::reactAngry; break;
                    case 4: run = pet::reactSurprise; break;
                    case 5: run = pet::reactLook; break;
                    case 6: run = pet::reactBow; break;
                    case 7: run = pet::reactEat; break;
                    case 8: run = pet::reactKiss; break;
                    case 9: run = pet::reactPat; break;
                    case 10: run = pet::reactHeart; break;
                    case 11: run = pet::reactWave; break;
                    case 12: run = pet::reactSpin; break;
                    case 13: run = pet::reactStretch; break;
                    case 14: run = pet::reactHop; break;
                    default: run = pet::reactTalk; break;
                }
            }
            run.run();
            bumpPetMood(2);
        });
    }

    public static void requestPetAction(Context c, String action) {
        if (c == null) return;
        AiBubbleService s = sInstance;
        if (s != null) s.performPetAction(action);
    }

    // ==================== 桌宠悬浮字幕气泡 ====================

    private float captionScale() {
        return AiSettings.captionScale(this);
    }

    private int calcCaptionWidth() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        return Math.min(sw - dp(20), Math.round(dp(304) * captionScale()));
    }

    private void ensureCaption() {
        if (captionView != null) return;
        captionWidth = calcCaptionWidth();
        PetCaptionView tv = new PetCaptionView(this);
        tv.setBubbleScale(captionScale());
        tv.setOnClickListener(v -> {
            Haptics.tap(this);
            hideCaption();
            openPanel();
        });
        tv.setContentDescription("小灵文字气泡，点一下展开完整聊天");
        captionView = tv;
        captionLp = new WindowManager.LayoutParams(captionWidth, ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        captionLp.gravity = Gravity.TOP | Gravity.START;
        tv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (captionAttached) updateCaptionPosition();
        });
    }

    /** 不截断的语音字幕：全文显示，按朗读进度逐字提亮并随语速往下滚动。 */
    private void showSpeechCaption(String full, int spokenChars, int totalChars) {
        if (destroyed || wm == null || panelOpen) return;
        String t = full == null ? "" : full.trim();
        if (t.isEmpty()) return;
        ensureCaption();
        if (captionHideRunnable != null) {
            ui.removeCallbacks(captionHideRunnable);
            captionHideRunnable = null;
        }
        boolean fresh = !captionAttached;
        captionView.setCaption(t, spokenChars, Math.max(1, totalChars));
        attachCaption(fresh);
    }

    /** 状态提示（在听 / 正在想 / 错误提示），可带短暂自动隐藏。 */
    private void showCaption(String text, long autoHideMs) {
        if (destroyed || wm == null || panelOpen) return;
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return;
        if (t.length() > 400) t = t.substring(0, 400) + "…";
        ensureCaption();
        if (captionHideRunnable != null) {
            ui.removeCallbacks(captionHideRunnable);
            captionHideRunnable = null;
        }
        boolean fresh = !captionAttached;
        captionView.setStatus(t);
        attachCaption(fresh);
        if (autoHideMs > 0) {
            captionHideRunnable = () -> {
                captionHideRunnable = null;
                hideCaption();
            };
            ui.postDelayed(captionHideRunnable, autoHideMs);
        }
    }

    private void attachCaption(boolean fresh) {
        if (fresh) {
            try {
                wm.addView(captionView, captionLp);
                captionAttached = true;
                captionView.setAlpha(0f);
            } catch (Exception e) {
                captionAttached = false;
                return;
            }
        }
        if (fresh) captionView.animate().alpha(1f).setDuration(160).start();
        captionView.post(this::updateCaptionPosition);
        updateCaptionPosition();
    }

    private void hideCaption() {
        speechCaptionShowing = false;
        if (captionHideRunnable != null) {
            ui.removeCallbacks(captionHideRunnable);
            captionHideRunnable = null;
        }
        if (captionView != null && captionAttached && wm != null) {
            try {
                wm.removeView(captionView);
            } catch (Exception ignored) {
            }
        }
        captionAttached = false;
        updatePetBarPosition();
    }

    /** 设置里切了气泡大小：浮层气泡实时缩放、变宽，不打断当前显示。 */
    private void applyCaptionScale() {
        captionWidth = calcCaptionWidth();
        if (captionView != null) captionView.setBubbleScale(captionScale());
        if (captionLp != null) captionLp.width = captionWidth;
        if (captionAttached && captionView != null && wm != null) {
            try {
                wm.updateViewLayout(captionView, captionLp);
            } catch (Exception ignored) {
            }
        }
        updateCaptionPosition();
    }

    public static void requestCaptionScaleRefresh(Context c) {
        if (c == null) return;
        AiBubbleService s = sInstance;
        if (s != null) s.ui.post(() -> {
            if (!s.destroyed) s.applyCaptionScale();
        });
    }

    private void updateCaptionPosition() {
        updatePetBarPosition();
        if (!captionAttached || captionView == null || captionLp == null || petLp == null || petSize <= 0) return;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int w = captionWidth > 0 ? captionWidth : dp(280);
        int h = captionView.getHeight();
        if (h <= 0) h = dp(46);
        int x = petLp.x + petSize / 2 - w / 2;
        x = clamp(x, dp(8), Math.max(dp(8), sw - w - dp(8)));
        int gap = dp(2);
        int y = petLp.y - h - gap;
        if (y < dp(30)) {
            y = petLp.y + petSize + gap;
            if (y + h > sh - dp(32)) y = Math.max(dp(30), petLp.y - h - gap);
        }
        y = clamp(y, dp(30), Math.max(dp(30), sh - h - dp(36)));
        if (captionLp.x == x && captionLp.y == y) return;
        captionLp.x = x;
        captionLp.y = y;
        try {
            wm.updateViewLayout(captionView, captionLp);
        } catch (Exception ignored) {
        }
    }

    // ==================== 桌宠迷你音乐控制条 ====================

    private void registerMusicBarReceiver() {
        if (musicBarReceiver != null) return;
        musicBarReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (destroyed) return;
                ui.post(() -> {
                    if (!destroyed) refreshPetBar();
                });
            }
        };
        try {
            IntentFilter f = new IntentFilter(MusicService.ACTION_STATE);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(musicBarReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(musicBarReceiver, f);
            }
        } catch (Throwable t) {
            musicBarReceiver = null;
        }
    }

    private void unregisterMusicBarReceiver() {
        if (musicBarReceiver != null) {
            try {
                unregisterReceiver(musicBarReceiver);
            } catch (Throwable ignored) {
            }
            musicBarReceiver = null;
        }
    }

    private ImageView petBarButton(String icon, String desc, final Runnable click) {
        ImageView iv = new ImageView(this);
        int s = dp(32);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        iv.setLayoutParams(lp);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(6), dp(6), dp(6), dp(6));
        Icons.set(iv, icon, Icons.TEXT);
        iv.setContentDescription(desc);
        iv.setOnClickListener(v -> {
            Haptics.tap(this);
            click.run();
        });
        return iv;
    }

    private void ensurePetBar() {
        if (petBar != null) return;
        int sw = getResources().getDisplayMetrics().widthPixels;
        petBarWidth = Math.min(dp(228), Math.max(dp(156), sw - dp(16)));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, dp(6), 0);
        Glass.apply(bar, 24f);

        ImageView note = new ImageView(this);
        int ns = dp(16);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ns, ns);
        nlp.rightMargin = dp(5);
        note.setLayoutParams(nlp);
        Icons.set(note, "music", Icons.TEXT);
        note.setContentDescription("正在播放");
        bar.addView(note);

        TextView title = new TextView(this);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        title.setTextColor(Icons.TEXT);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setIncludeFontPadding(false);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(2);
        tlp.rightMargin = dp(4);
        title.setLayoutParams(tlp);
        title.setText("正在播放");
        bar.addView(title);
        petBarTitle = title;

        bar.addView(petBarButton("prev", "上一首", this::prevMusicFromPetBar));
        petBarPlay = petBarButton("play", "播放或暂停", this::toggleMusicFromPetBar);
        bar.addView(petBarPlay);
        bar.addView(petBarButton("next", "下一首", this::nextMusicFromPetBar));

        petBar = bar;
        petBarLp = new WindowManager.LayoutParams(petBarWidth, dp(40),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        petBarLp.gravity = Gravity.TOP | Gravity.START;
    }

    private void refreshPetBar() {
        if (destroyed || wm == null) return;
        if (petHidden) {
            hidePetBar();
            return;
        }
        String[] snap = null;
        boolean hasSong = false;
        try {
            if (MusicService.alive) {
                snap = MusicService.snapshot(this);
                hasSong = snap != null && snap.length >= 2 && snap[0] != null && !snap[0].isEmpty();
            }
        } catch (Throwable ignored) {
        }
        if (!hasSong) {
            hidePetBar();
            return;
        }
        ensurePetBar();
        if (petBar == null || petBarLp == null) return;
        String name = snap[0];
        String singer = snap.length > 1 && snap[1] != null ? snap[1] : "";
        petBarTitle.setText(singer.isEmpty() ? name : name + " · " + singer);
        boolean playing = snap.length >= 3 && "1".equals(snap[2]);
        Icons.set(petBarPlay, playing ? "pause" : "play", Icons.TEXT);
        petBarPlay.setContentDescription(playing ? "暂停" : "播放");
        if (!petBarAttached) {
            try {
                wm.addView(petBar, petBarLp);
                petBarAttached = true;
                petBar.setVisibility(View.VISIBLE);
                petBar.setAlpha(0f);
                petBar.animate().alpha(1f).setDuration(150).start();
            } catch (Throwable t) {
                petBarAttached = false;
                return;
            }
        }
        if (petBar.getVisibility() != View.VISIBLE) petBar.setVisibility(View.VISIBLE);
        updatePetBarPosition();
    }

    private void hidePetBar() {
        shotHidPetBar = false;
        if (petBar != null && petBarAttached && wm != null) {
            try {
                wm.removeView(petBar);
            } catch (Throwable ignored) {
            }
        }
        petBarAttached = false;
    }

    private void updatePetBarPosition() {
        if (!petBarAttached || petBar == null || petBarLp == null || petLp == null || petSize <= 0 || petHidden) return;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int w = petBarWidth > 0 ? petBarWidth : dp(228);
        int h = dp(40);
        int x = petLp.x + petSize / 2 - w / 2;
        x = clamp(x, dp(8), Math.max(dp(8), sw - w - dp(8)));
        int y = petLp.y + petSize + dp(4);
        if (y + h > sh - dp(36)) y = petLp.y - h - dp(4);
        if (captionAttached && captionView != null && captionLp != null) {
            int ch = captionView.getHeight();
            if (ch <= 0) ch = dp(46);
            int cy = captionLp.y;
            if (y < cy + ch && y + h > cy) {
                int alt = petLp.y - h - dp(4);
                if (alt < cy + ch && alt + h > cy) alt = cy - h - dp(4);
                if (alt < dp(30)) alt = cy + ch + dp(4);
                y = alt;
            }
        }
        y = clamp(y, dp(30), Math.max(dp(30), sh - h - dp(36)));
        if (petBarLp.x == x && petBarLp.y == y) return;
        petBarLp.x = x;
        petBarLp.y = y;
        try {
            if (petBar.isAttachedToWindow()) wm.updateViewLayout(petBar, petBarLp);
        } catch (Throwable ignored) {
        }
    }

    private void sendMusicAction(String action) {
        try {
            Intent i = new Intent(this, MusicService.class);
            i.setAction(action);
            startService(i);
        } catch (Throwable ignored) {
        }
    }

    private void toggleMusicFromPetBar() {
        if (destroyed) return;
        if (!MusicService.alive) {
            hidePetBar();
            return;
        }
        boolean playing = false;
        try {
            String[] snap = MusicService.snapshot(this);
            playing = snap != null && snap.length >= 3 && "1".equals(snap[2]);
        } catch (Throwable ignored) {
        }
        if (playing) {
            noteMusicUserPause();
            sendMusicAction("PAUSE");
            if (petBarPlay != null) {
                Icons.set(petBarPlay, "play", Icons.TEXT);
                petBarPlay.setContentDescription("播放");
            }
        } else {
            noteMusicUserResume();
            sendMusicAction("RESUME");
            if (petBarPlay != null) {
                Icons.set(petBarPlay, "pause", Icons.TEXT);
                petBarPlay.setContentDescription("暂停");
            }
        }
        if (pet != null) pet.playTapBounce();
        ui.postDelayed(() -> {
            if (!destroyed) refreshPetBar();
        }, 420);
    }

    private void prevMusicFromPetBar() {
        if (destroyed) return;
        noteMusicUserResume();
        sendMusicAction("PREV");
        if (pet != null) pet.playTapBounce();
        ui.postDelayed(() -> {
            if (!destroyed) refreshPetBar();
        }, 420);
    }

    private void nextMusicFromPetBar() {
        if (destroyed) return;
        noteMusicUserResume();
        sendMusicAction("NEXT");
        if (pet != null) pet.playTapBounce();
        ui.postDelayed(() -> {
            if (!destroyed) refreshPetBar();
        }, 420);
    }

    // ==================== 开麦/桌宠说话时自动暂停音乐，结束后续上 ====================

    private void pauseMusicForVoice() {
        synchronized (MUSIC_GATE) {
            try {
                if (!MusicService.alive) {
                    return;
                }
                String[] snap = MusicService.snapshot(this);
                boolean hasSong = snap != null && snap.length >= 2 && snap[0] != null && !snap[0].isEmpty();
                boolean playing = hasSong && snap.length >= 3 && "1".equals(snap[2]);
                if (playing) {
                    // 正在放：这是本轮语音暂停的，记下当前 epoch 和“待续播”
                    userPausedMusic = false;
                    int epoch = musicEpoch;
                    musicPausedByVoice = true;
                    musicPendingEpoch = epoch;
                    Intent i = new Intent(this, MusicService.class);
                    i.setAction("PAUSE");
                    startService(i);
                } else if (hasSong && musicPausedByVoice && musicPendingEpoch == musicEpoch) {
                    // 已经因为本轮语音暂停过（startVoiceFromPet 和 startVoice 各调一次）
                } else if (hasSong) {
                    // 本来就被用户停着：不要记成“语音暂停”，更不要之后擅自续播
                    if (musicPausedByVoice && musicPendingEpoch != musicEpoch) {
                        musicPausedByVoice = false;
                        musicPendingEpoch = -1;
                    }
                    userPausedMusic = true;
                } else {
                    musicPausedByVoice = false;
                    musicPendingEpoch = -1;
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** 本轮会话前，用户是否主动把音乐暂停了；只有用户主动暂停才置 true。 */
    private static volatile boolean userPausedMusic = false;

    public static void noteMusicUserPause() {
        synchronized (MUSIC_GATE) {
            userPausedMusic = true;
            musicPausedByVoice = false;
            musicPendingEpoch = -1;
            musicEpoch++;
            musicResumeSeq.incrementAndGet();
        }
    }

    public static void noteMusicUserResume() {
        synchronized (MUSIC_GATE) {
            userPausedMusic = false;
            musicPausedByVoice = false;
            musicPendingEpoch = -1;
            musicEpoch++;
            musicResumeSeq.incrementAndGet();
        }
    }

    /** 手动点播放/暂停前调用：按当前播放状态判断本轮是暂停还是恢复。 */
    public static void noteMusicUserToggle(Context c) {
        boolean wasPlaying = false;
        try {
            if (c != null && MusicService.alive) {
                String[] snap = MusicService.snapshot(c);
                wasPlaying = snap != null && snap.length >= 3 && "1".equals(snap[2]);
            }
        } catch (Exception ignored) {
        }
        synchronized (MUSIC_GATE) {
            userPausedMusic = wasPlaying;
            musicPausedByVoice = false;
            musicPendingEpoch = -1;
            musicEpoch++;
            musicResumeSeq.incrementAndGet();
        }
    }

    private void resumeMusicIfPaused(int expectedEpoch) {
        synchronized (MUSIC_GATE) {
            if (!musicPausedByVoice) return;
            if (expectedEpoch != musicEpoch || musicPendingEpoch != musicEpoch) {
                musicPausedByVoice = false;
                musicPendingEpoch = -1;
                return;
            }
            // 用户在 AI 说话期间或之前主动暂停/播放：尊重他的操作，绝不再动音乐
            if (userPausedMusic) {
                musicPausedByVoice = false;
                musicPendingEpoch = -1;
                return;
            }
            int epoch = musicEpoch;
            musicPausedByVoice = false;
            musicPendingEpoch = -1;
            try {
                if (!MusicService.alive) return;
                String[] snap = MusicService.snapshot(this);
                // 只续播一轮：如果音乐已经因为别的原因在播，绝不再发一次 RESUME/TOGGLE 把它按停
                if (snap != null && snap.length >= 3 && "0".equals(snap[2]) && epoch == musicEpoch) {
                    Intent i = new Intent(this, MusicService.class);
                    i.setAction("RESUME");
                    startService(i);
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** 一轮对话/看图结束后，如果音乐是因为开麦被暂停的，稍等片刻自动续上（用户说暂停则不续）。 */
    private void scheduleResumeMusic() {
        final int epoch;
        synchronized (MUSIC_GATE) {
            if (!musicPausedByVoice) return;
            epoch = musicEpoch;
        }
        final int seq = musicResumeSeq.incrementAndGet();
        ui.postDelayed(() -> {
            if (seq != musicResumeSeq.get()) return;
            if (destroyed || listening || busy || linkBusy) return;
            resumeMusicIfPaused(epoch);
        }, 520);
    }

    // ==================== 轻点桌宠：直接说话（不自动解析剪贴板） ====================

    // ==================== 前台保活：划掉任务后尽量把服务拉回来 ====================

    private static final String CHANNEL_PET = "xl_pet";
    private static final int NOTIFY_PET = 1001;

    private void startPetForeground() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_PET, "桌宠保活",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setDescription("小灵桌宠在后台保持运行，不发声、不弹通知");
            ch.setShowBadge(false);
            ch.enableVibration(false);
            ch.setSound(null, null);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        try {
            Intent pi = new Intent(this, MainActivity.class);
            pi.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flag = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flag |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent content = PendingIntent.getActivity(this, 0, pi, flag);
            NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_PET)
                    .setSmallIcon(R.drawable.ic_note)
                    .setContentTitle("小灵 Pro")
                    .setContentText("桌宠正在后台运行")
                    .setContentIntent(content)
                    .setOngoing(true)
                    .setSilent(true)
                    .setShowWhen(false)
                    .setPriority(NotificationCompat.PRIORITY_MIN)
                    .setOnlyAlertOnce(true);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFY_PET, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                // Android 10~13 用两参版本，避免旧系统不认 specialUse 位
                startForeground(NOTIFY_PET, b.build());
            }
        } catch (Exception ignored) {
        }
    }

    private void scheduleRestart() {
        try {
            Intent i = new Intent(this, AiBubbleService.class);
            i.setAction("RESTART");
            int flag = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flag |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi;
            if (Build.VERSION.SDK_INT >= 26) {
                pi = PendingIntent.getForegroundService(this, 0, i, flag);
            } else {
                pi = PendingIntent.getService(this, 0, i, flag);
            }
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) {
                long at = System.currentTimeMillis() + 1500;
                if (Build.VERSION.SDK_INT >= 23) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, at, pi);
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        scheduleRestart();
        super.onTaskRemoved(rootIntent);
    }

    private final class ClipProbeView extends View {
        ClipProbeView() {
            super(AiBubbleService.this);
        }

        @Override
        public void onWindowFocusChanged(boolean hasWindowFocus) {
            super.onWindowFocusChanged(hasWindowFocus);
            if (hasWindowFocus) finishClipProbe();
        }
    }

    private void probeClipboardThenVoice() {
        // 不在用户没开口时擅自解析剪贴板链接；只有明确说「解析链接」才解析
        startVoiceFromPet(false);
    }

    /** 用户明确说“解析链接”但服务在后台读不到剪贴板时，开透明桥 Activity 取一次焦点再读。 */
    private void probeClipboardForExplicitParse() {
        if (destroyed) return;
        String direct = readClipboardText();
        if (douyinLinkFrom(direct) != null) {
            lastHandledClip = direct;
            handleDouyinLink(direct);
            return;
        }
        try {
            Intent i = new Intent(this, ClipboardBridgeActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION
                    | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
            startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        // 极少数系统禁止后台拉起 Activity：再退到旧的无界面焦点探针
        if (Build.VERSION.SDK_INT < 29) {
            notifyNoLinkFound();
            return;
        }
        clipProbeForParse = true;
        clipProbeDone = false;
        ClipProbeView probe = new ClipProbeView();
        probe.setFocusable(true);
        probe.setFocusableInTouchMode(true);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSPARENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 0;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        clipProbeView = probe;
        try {
            wm.addView(probe, lp);
            probe.requestFocus();
        } catch (Exception e) {
            cleanupClipProbe();
            notifyNoLinkFound();
            return;
        }
        clipProbeTimeout = () -> finishClipProbe();
        ui.postDelayed(clipProbeTimeout, 360);
    }

    private void finishClipProbe() {
        if (clipProbeDone) return;
        clipProbeDone = true;
        if (clipProbeTimeout != null) {
            ui.removeCallbacks(clipProbeTimeout);
            clipProbeTimeout = null;
        }
        String txt = readClipboardText();
        View probe = clipProbeView;
        clipProbeView = null;
        if (probe != null && wm != null) {
            try { wm.removeView(probe); } catch (Exception ignored) {}
        }
        if (destroyed) return;
        boolean forParse = clipProbeForParse;
        clipProbeForParse = false;
        if (douyinLinkFrom(txt) != null) {
            lastHandledClip = txt;
            handleDouyinLink(txt);
        } else if (forParse) {
            notifyNoLinkFound();
        } else {
            startVoiceFromPet(false);
        }
    }

    private void notifyNoLinkFound() {
        if (destroyed) return;
        String tip = "剪贴板里没有找到抖音链接，先复制抖音分享链接再叫我解析";
        if (panelOpen && msgList != null) {
            addBubble(false, "🐳 " + tip);
            scrollBottom(true);
        } else {
            showCaption("⚠ " + tip, 4200);
        }
    }

    /** 只有用户明确表达“解析链接”的意图时才触发解析。 */
    private static boolean wantsParseLink(String text) {
        if (text == null || text.isEmpty()) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        boolean verb = t.contains("解析") || t.contains("识别") && t.contains("背景音乐")
                || t.contains("提取") && (t.contains("链接") || t.contains("音乐"));
        boolean target = t.contains("链接") || t.contains("连接") || t.contains("剪贴板")
                || t.contains("抖音") || t.contains("分享码") || t.contains("这个视频")
                || t.contains("http") || t.contains("v.douyin") || t.contains("douyin.com");
        return verb && target;
    }

    private void handleExplicitLinkRequest(String raw) {
        if (busy) cancelGeneration();
        if (listening) cancelListening();
        setPetSpeaking(false);
        String linkText = douyinLinkFrom(raw) != null ? raw : null;
        if (linkText != null) {
            handleDouyinLink(linkText);
            return;
        }
        String clip = readClipboardText();
        if (douyinLinkFrom(clip) != null) {
            lastHandledClip = clip;
            handleDouyinLink(clip);
            return;
        }
        probeClipboardForExplicitParse();
    }

    private void cleanupClipProbe() {
        clipProbeDone = true;
        clipProbeForParse = false;
        if (clipProbeTimeout != null) {
            ui.removeCallbacks(clipProbeTimeout);
            clipProbeTimeout = null;
        }
        View probe = clipProbeView;
        clipProbeView = null;
        if (probe != null && wm != null) {
            try {
                wm.removeView(probe);
            } catch (Exception ignored) {
            }
        }
    }

    /** 桌宠触发的语音：自动打断正在朗读/生成的回复，立刻进入聆听。 */
    private void startVoiceFromPet(boolean holdMode) {
        if (destroyed) return;
        if (linkBusy) {
            toast("正在解析抖音链接，稍等一下");
            return;
        }
        if (busy) cancelGeneration();
        if (pet != null) pet.setSpeaking(false);
        voiceHoldMode = holdMode;
        startVoice();
    }

    // ==================== 悬浮聊天窗 ====================

    private void openPanel() {
        if (panelOpen || wm == null) return;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        hideCaption();
        if (listening) cancelListening();
        try {
            View root = LayoutInflater.from(this).inflate(R.layout.overlay_ai_chat, null);
            panelRoot = root;
            AiFloatRootView fr = (AiFloatRootView) root;
            fr.onBack = this::closePanel;
            fr.onWindowFocus = this::onPanelFocus;
            panel = root.findViewById(R.id.floatPanel);
            msgScroll = root.findViewById(R.id.floatScroll);
            msgList = root.findViewById(R.id.floatMsgList);
            btnSend = root.findViewById(R.id.floatSend);
            tvSendIcon = root.findViewById(R.id.floatSendIcon);
            tvStatus = root.findViewById(R.id.tvFloatStatus);
            tvVoice = root.findViewById(R.id.tvFloatVoice);
            tvTitle = root.findViewById(R.id.tvFloatTitle);
            tvMicHint = root.findViewById(R.id.tvFloatMicHint);
            btnMic = root.findViewById(R.id.floatMic);
            btnExpand = root.findViewById(R.id.btnFloatExpand);
            btnClose = root.findViewById(R.id.btnFloatClose);
            avatar = root.findViewById(R.id.floatPetAvatar);

            int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
            panelLp = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    flags, PixelFormat.TRANSLUCENT);
            panelLp.gravity = Gravity.TOP | Gravity.START;
            // 纯语音面板：没有任何输入框，永远不主动弹输入法
            panelLp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
            if (Build.VERSION.SDK_INT >= 30) {
                panelLp.setFitInsetsTypes(0);
                panelLp.setFitInsetsSides(0);
                root.setOnApplyWindowInsetsListener((v, insets) -> {
                    int bars = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
                    v.setPadding(0, 0, 0, Math.max(0, bars));
                    fitPanelHeight();
                    return insets;
                });
            }

            root.setFocusable(true);
            root.setFocusableInTouchMode(true);
            root.requestFocus();

            panel.setBackground(new GlassDrawable(panel, dp(28)));
            avatar.setAnimated(true);
            Icons.set(btnExpand, "grid", 0xFFDCE6FF);
            Icons.set(btnClose, "close", 0xFFF3F4FF);
            Icons.press(btnExpand);
            Icons.press(btnClose);
            Icons.press(btnMic);
            Icons.press(btnSend);
            btnSend.setBackground(circleBg(0x55FF8E8E, 0x99FFB0B0));
            tvSendIcon.setText("■");
            btnSend.setVisibility(View.GONE);

            btnExpand.setOnClickListener(v -> {
                Haptics.tap(this);
                closePanel();
                openAiHub(false);
            });
            btnClose.setOnClickListener(v -> {
                Haptics.tap(this);
                closePanel();
            });
            root.findViewById(R.id.floatScrim).setOnClickListener(v -> closePanel());
            // 浮窗可以拖：按住标题栏/头像，把整张卡片拖到顺手的位置，松手停在原地（不会被屏幕边缘吞掉）
            installPanelDrag(root);

            panel.setOnClickListener(v -> {
            });

            btnMic.setOnClickListener(v -> {
                Haptics.tap(this);
                if (listening) {
                    // 说完再点一下：结束收音并自动把识别结果发给小灵
                    stopListening();
                } else if (linkBusy) {
                    toast("正在解析抖音链接的背景音乐，稍等一下");
                } else if (busy) {
                    toast("小灵正在回复，等我说完，或者点 ■ 打断");
                } else {
                    voiceHoldMode = false;
                    startVoice();
                }
            });
            btnSend.setOnClickListener(v -> {
                Haptics.tap(this);
                if (busy) cancelGeneration();
                else if (listening) stopListening();
            });

            root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitPanelHeight());

            panelReadyHandled = false;
            clipboardLinkHandled = false;
            loadHistory();
            updateMicUi();
            updateStatusIdle();
            panelOpen = true;
            applyPetPowerMode();
            pet.setVisibility(View.INVISIBLE);
            pet.setScaleX(1f);
            pet.setScaleY(1f);
            savePetPos();

            root.setAlpha(0f);
            panel.setTranslationY(dp(38));
            try {
                wm.addView(root, panelLp);
            } catch (Exception e) {
                panelOpen = false;
                pet.setVisibility(View.VISIBLE);
                clearPanelRefs();
                panelRoot = null;
                applyPetPowerMode();
                toast("悬浮窗打开失败");
                return;
            }
            registerClipListener();
            root.requestApplyInsets();
            root.post(() -> {
                fitPanelHeight();
                if (panelRoot == root) {
                    root.animate().alpha(1f).setDuration(200).start();
                    panel.animate().translationY(0f).setDuration(250)
                            .setInterpolator(new DecelerateInterpolator(2f)).start();
                }
            });
            // 焦点回调通常更快；再兜底一次，确保 Android 10+ 剪贴板能读到
            ui.postDelayed(this::onPanelReady, 420);
        } catch (Throwable t) {
            panelOpen = false;
            if (pet != null) pet.setVisibility(View.VISIBLE);
            clearPanelRefs();
            panelRoot = null;
            toast("悬浮聊天打开失败");
        }
    }

    private void fitPanelHeight() {
        if (panelRoot == null || panel == null) return;
        int avail = panelRoot.getHeight() - panelRoot.getPaddingBottom();
        if (avail <= 0) return;
        int h = Math.min(dp(540), (int) (avail * 0.86f));
        if (h > avail - dp(12)) h = Math.max(dp(160), avail - dp(12));
        if (h <= 0) return;
        ViewGroup.LayoutParams lp = panel.getLayoutParams();
        if (lp != null && lp.height != h) {
            lp.height = h;
            panel.setLayoutParams(lp);
        }
    }

    /** 新逻辑：卡片跟随手指平移，限制在可视区内；点按不触发拖动。 */
    private void installPanelDrag(View root) {
        final View card = panel;
        if (card == null) return;
        final View handle = tvTitle == null ? card : tvTitle;
        final float[] down = new float[2];
        final float[] base = new float[2];
        final boolean[] dragging = new boolean[1];
        View.OnTouchListener l = (v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawX();
                    down[1] = e.getRawY();
                    base[0] = card.getTranslationX();
                    base[1] = card.getTranslationY();
                    dragging[0] = false;
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - down[0];
                    float dy = e.getRawY() - down[1];
                    if (!dragging[0] && Math.hypot(dx, dy) > dp(6)) {
                        dragging[0] = true;
                        card.animate().cancel();
                    }
                    if (dragging[0]) {
                        int maxX = Math.max(0, root.getWidth() - card.getWidth()) / 2;
                        int maxY = Math.max(0, root.getHeight() - card.getHeight()) / 2;
                        card.setTranslationX(clampF(base[0] + dx, -maxX, maxX));
                        card.setTranslationY(clampF(base[1] + dy, -maxY, maxY));
                    }
                    return dragging[0];
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging[0] = false;
                    return false;
                default:
                    return false;
            }
        };
        if (handle != null) handle.setOnTouchListener(l);
        if (avatar != null) avatar.setOnTouchListener(l);
    }

    private static float clampF(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private void closePanel() {
        if (!panelOpen || panelRoot == null) return;
        cancelListening();
        if (currentTask != null) {
            currentTask.cancel();
            currentTask = null;
        }
        if (pet != null) pet.setSpeaking(false);
        busy = false;
        voiceHoldMode = false;
        stopTyping();
        streamingBubble = null;
        linkBubble = null;
        panelReadyHandled = false;
        clipboardLinkHandled = false;
        unregisterClipListener();

        final View closing = panelRoot;
        panelRoot = null;
        closingPanel = closing;
        panelOpen = false;
        if (avatar != null) avatar.setAnimated(false);
        clearPanelRefs();
        applyPetPowerMode();
        if (closing.getParent() == null && wm != null) {
            try {
                wm.removeView(closing);
            } catch (Exception ignored) {
            }
            closingPanel = null;
            if (pet != null) pet.setVisibility(View.VISIBLE);
            return;
        }
        closing.animate().alpha(0f).setDuration(150).withEndAction(() -> {
            try {
                if (wm != null && closing.getParent() != null) wm.removeView(closing);
            } catch (Exception ignored) {
            }
            if (closingPanel == closing) closingPanel = null;
            if (pet != null && !panelOpen) pet.setVisibility(View.VISIBLE);
        }).start();
    }

    private void clearPanelRefs() {
        panel = null;
        msgScroll = null;
        msgList = null;
        btnSend = null;
        tvSendIcon = null;
        tvStatus = null;
        tvVoice = null;
        tvTitle = null;
        tvMicHint = null;
        btnMic = null;
        btnExpand = null;
        btnClose = null;
        avatar = null;
        linkBubble = null;
    }

    private void updateStatusIdle() {
        if (tvStatus == null) return;
        if (listening) {
            tvStatus.setText(voiceHoldMode ? "正在听你说…松开就发送" : "正在听你说…再点桌宠发送");
        } else if (linkBusy) {
            tvStatus.setText("抖音链接解析中…");
        } else if (busy) {
            tvStatus.setText("小灵正在回复…");
        } else {
            tvStatus.setText("点桌宠直接说话 · 说完再点或松开发送");
        }
    }

    // ==================== 聊天消息 ====================

    private void loadHistory() {
        if (msgList == null) return;
        msgList.removeAllViews();
        try {
            AiChatStore.Session cur = AiChatStore.current(this);
            int size = cur.messages.size();
            int from = Math.max(0, size - 16);
            for (int i = from; i < size; i++) {
                AiChatStore.Msg m = cur.messages.get(i);
                addBubble("user".equals(m.role), m.text);
            }
            if (size == 0) {
                addBubble(false, "嗨，我是小灵～ 点一下桌宠就直接说话，说完再点一下或按住松开发送；想解析抖音链接时，复制链接后直接对我说「解析链接」就可以。");
            }
        } catch (Exception ignored) {
        }
        scrollBottom(false);
    }

    /** 添加一条悬浮聊天窗内的气泡 */
    private TextView addBubble(boolean user, String text) {
        if (msgList == null) return null;
        Context ctx = this;
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity((user ? Gravity.END : Gravity.START) | Gravity.BOTTOM);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        row.setLayoutParams(rlp);

        if (!user) {
            AiPetView pv = new AiPetView(ctx);
            pv.setAnimated(false);
            int s = dp(24);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(s, s);
            plp.rightMargin = dp(6);
            plp.bottomMargin = dp(2);
            row.addView(pv, plp);
        }

        float cs = captionScale();
        TextView bubble = new TextView(ctx);
        bubble.setText(text == null ? "" : text);
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * cs);
        bubble.setLineSpacing(dp(3) * cs, 1f);
        bubble.setPadding(Math.round(dp(13) * cs), Math.round(dp(9) * cs),
                Math.round(dp(13) * cs), Math.round(dp(10) * cs));
        bubble.setTextColor(user ? 0xFF1B1210 : 0xFFF7F3FF);
        bubble.setMaxWidth((int) Math.min(getResources().getDisplayMetrics().widthPixels * 0.76f, dp(360) * Math.max(1f, cs)));

        if (user) {
            GradientDrawable g = new GradientDrawable();
            g.setColors(new int[]{0xFFFFBE93, 0xFFFF8E63});
            float r = dp(18);
            float rs = dp(5);
            g.setCornerRadii(new float[]{r, r, r, r, rs, rs, r, r});
            bubble.setBackground(g);
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setColor(0x33131B30);
            g.setCornerRadius(dp(18));
            g.setStroke(Math.max(1, dp(1)), 0x24FFFFFF);
            bubble.setBackground(g);
        }
        final String copy = text == null ? "" : text;
        bubble.setOnLongClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("ai", copy));
                    Haptics.click(AiBubbleService.this);
                    toast("已复制");
                }
            } catch (Exception ignored) {
            }
            return true;
        });

        row.addView(bubble);
        msgList.addView(row);
        return bubble;
    }

    private void scrollBottom(boolean smooth) {
        if (msgScroll == null) return;
        msgScroll.post(() -> {
            if (msgScroll == null) return;
            View child = msgScroll.getChildAt(0);
            int max = child == null ? 0 : Math.max(0, child.getHeight() - msgScroll.getHeight());
            if (smooth) msgScroll.smoothScrollTo(0, max);
            else msgScroll.scrollTo(0, max);
        });
    }

    private void updateMicUi() {
        if (btnMic != null) {
            boolean active = listening;
            btnMic.setAlpha((busy || linkBusy) && !active ? 0.42f : 1f);
            if (active) {
                Icons.set(btnMic, "mic", 0xFFFFB387);
                btnMic.setBackground(circleBg(0x55FFB387, 0xCCFFB387));
            } else {
                Icons.set(btnMic, "mic", 0xFFE8EEFF);
                btnMic.setBackground(circleBg(0x26FFFFFF, 0x44FFFFFF));
            }
        }
        if (tvMicHint != null) {
            String s;
            if (listening) s = voiceHoldMode ? "正在听你说 · 松开就发送" : "正在听你说 · 说完再点一下发送";
            else if (busy) s = "小灵正在回复… 点桌宠可以打断并说话";
            else if (linkBusy) s = "正在解析抖音链接的背景音乐…";
            else s = "点桌宠直接说话 · 不用打开任何窗口";
            tvMicHint.setText(s);
        }
        if (btnSend != null) {
            btnSend.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
        if (avatar != null && !busy && !listening && !linkBusy) {
            avatar.setThinking(false);
        }
    }

    private void setPetThinking(boolean on) {
        if (pet != null) pet.setThinking(on);
        if (avatar != null) avatar.setThinking(on);
    }

    private void setPetSpeaking(boolean on) {
        if (pet != null) pet.setSpeaking(on);
        if (avatar != null) avatar.setSpeaking(on);
    }

    /** 取出第一句完整的话（遇到句末标点），用于流式抢先朗读。 */
    private String firstSentence(String text) {
        String t = text == null ? "" : text.trim();
        if (t.length() < 2) return "";
        int cut = -1;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '!' || c == '?' || c == '\n') {
                cut = i + 1;
                break;
            }
        }
        if (cut < 2) return "";
        String s = t.substring(0, cut).trim();
        return s.length() >= 2 ? s : "";
    }

    private String previewText(String s, int max) {
        String t = s == null ? "" : s.replace('\n', ' ').trim();
        if (t.length() <= max) return t;
        return t.substring(0, Math.max(0, max - 1)) + "…";
    }

    private void sendText(String raw) {
        if (busy) {
            toast("小灵还在回复，点桌宠可以直接打断并说话");
            return;
        }
        String t = raw == null ? "" : raw.trim();
        if (t.isEmpty()) return;
        // 明确说“解析链接”或直接发来抖音链接时才解析；平时不擅自动剪贴板
        if (wantsParseLink(t) || (douyinLinkFrom(t) != null && (t.contains("解析") || t.contains("播放") || t.contains("下载")))) {
            handleExplicitLinkRequest(t);
            return;
        }
        // 截图问小灵：说“截图 / 看看我现在屏幕”时，先截当前屏幕再发给 AI 看图
        if (ScreenShot.isRequest(t)) {
            handleScreenshotRequest(t);
            return;
        }
        if (listening) cancelListening();
        setPetSpeaking(false);

        String convId = AiChatStore.current(this).convId;
        String protocol = AiAgent.buildProtocol(this);
        String recent = convId == null || convId.isEmpty() ? AiAgent.recentForPrompt(this) : "";
        boolean networking = AiSettings.on(this, AiSettings.WEB);

        AiChatStore.append(this, "user", t);
        if (panelOpen) {
            addBubble(true, t);
            TextView placeholder = addBubble(false, "");
            streamingBubble = placeholder;
            scrollBottom(true);
        } else {
            streamingBubble = null;
            showCaption("你：" + previewText(t, 90) + "\n小灵正在想…", 0);
        }

        busy = true;
        updateMicUi();
        updateStatusIdle();
        setPetThinking(true);
        startTyping();

        currentTask = AiAgent.start(this, t, protocol, convId, recent, networking,
                new AiAgent.Listener() {
                    @Override
                    public void onStatus(String status) {
                        if (!typing || streamingBubble == null) return;
                        streamingBubble.setText(status);
                        scrollBottom(true);
                    }

                    @Override
                    public void onDelta(String textSoFar) {
                        if (streamingBubble != null) {
                            if (typing) stopTyping();
                            streamingBubble.setText(textSoFar);
                            scrollBottom(true);
                        }
                        if (!panelOpen && !destroyed && textSoFar != null) {
                            String live = textSoFar.trim();
                            if (!live.isEmpty()) showCaption(live, 0);
                        }
                    }

                    @Override
                    public void onDone(String reply, String newConvId) {
                        if (currentTask == null) return;
                        stopTyping();
                        if (newConvId != null && !newConvId.isEmpty()) {
                            AiChatStore.setConvId(AiBubbleService.this, newConvId);
                        }
                        String out = reply == null ? "" : reply.trim();
                        if (out.isEmpty()) out = "好的。";
                        AiChatStore.append(AiBubbleService.this, "assistant", out);
                        if (streamingBubble != null) streamingBubble.setText(out);
                        streamingBubble = null;
                        busy = false;
                        currentTask = null;
                        setPetThinking(false);
                        updateMicUi();
                        updateStatusIdle();
                        scrollBottom(true);
                        boolean silentTurn = AiAgent.consumeSilentReply();
                        setPetSpeaking(false);
                        if (pet != null) pet.reactHeart();
                        // 听歌/哼歌识曲自动开录时收起字幕，免得挡住识曲界面
                        if (silentTurn) {
                            hideCaption();
                        } else if (!panelOpen && !destroyed && !out.isEmpty()) {
                            showCaption("🐳 " + previewText(out, 300), 6000);
                        }
                        scheduleResumeMusic();
                    }

                    @Override
                    public void onError(String msg) {
                        AiAgent.clearSilentReply();
                        if (currentTask == null) return;
                        stopTyping();
                        if (streamingBubble != null) streamingBubble.setText("⚠ " + msg);
                        streamingBubble = null;
                        busy = false;
                        currentTask = null;
                        setPetThinking(false);
                        setPetSpeaking(false);
                        updateMicUi();
                        updateStatusIdle();
                        scrollBottom(true);
                        if (!panelOpen && !destroyed) {
                            showCaption("⚠ " + (msg == null || msg.isEmpty() ? "小灵开小差了，再说一次试试" : msg), 6500);
                        }
                        scheduleResumeMusic();
                    }
                });
    }

    // ==================== 截图问小灵 ====================

    private void registerShotReceiver() {
        if (shotReceiver != null) return;
        shotReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || destroyed) return;
                String src = intent.getStringExtra(ScreenShot.EXTRA_SOURCE);
                if (src != null && !ScreenShot.SOURCE_BUBBLE.equals(src)) return;
                if (ScreenShot.ACTION_SHOT_READY.equals(intent.getAction())) {
                    onShotReady(intent.getStringExtra(ScreenShot.EXTRA_PATH), intent.getStringExtra(ScreenShot.EXTRA_PROMPT));
                } else if (ScreenShot.ACTION_SHOT_FAILED.equals(intent.getAction())) {
                    onShotFailed(intent.getStringExtra(ScreenShot.EXTRA_ERROR));
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(ScreenShot.ACTION_SHOT_READY);
        f.addAction(ScreenShot.ACTION_SHOT_FAILED);
        ScreenCaptureActivity.registerShotReceiver(this, shotReceiver, f);
    }

    /** 截屏前先藏起自己的桌宠/字幕/悬浮面板，免得被拍进要发给 AI 的截图里。 */
    private void hideShotOverlays() {
        try {
            if (panelOpen && panelRoot != null) {
                panelRoot.setVisibility(View.INVISIBLE);
                shotHidPanel = true;
            }
            if (pet != null && pet.getVisibility() == View.VISIBLE) {
                pet.setVisibility(View.INVISIBLE);
                shotHidPet = true;
            }
            if (captionView != null && captionAttached) {
                captionView.setVisibility(View.INVISIBLE);
                shotHidCaption = true;
            }
            if (petBar != null && petBarAttached) {
                petBar.setVisibility(View.INVISIBLE);
                shotHidPetBar = true;
            }
        } catch (Throwable ignored) {
        }
    }

    private void restoreShotOverlays() {
        try {
            if (shotHidPanel) {
                if (panelRoot != null) panelRoot.setVisibility(View.VISIBLE);
                shotHidPanel = false;
            }
            if (shotHidCaption) {
                if (captionView != null && captionAttached) captionView.setVisibility(View.VISIBLE);
                shotHidCaption = false;
            }
            if (shotHidPetBar) {
                if (petBar != null && petBarAttached) petBar.setVisibility(View.VISIBLE);
                shotHidPetBar = false;
            }
            if (shotHidPet) {
                if (pet != null) pet.setVisibility(panelOpen ? View.INVISIBLE : View.VISIBLE);
                shotHidPet = false;
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleScreenshotRequest(String t) {
        if (listening) cancelListening();
        setPetSpeaking(false);
        AiChatStore.append(this, "user", t);
        if (panelOpen) {
            addBubble(true, t);
            TextView placeholder = addBubble(false, "📷 正在截取当前屏幕，系统弹窗点「允许 / 开始录制」就行…");
            streamingBubble = placeholder;
            scrollBottom(true);
        } else {
            streamingBubble = null;
            showCaption("📷 正在截取当前屏幕，系统弹窗点「允许 / 开始录制」就行…", 0);
        }
        shotPrompt = t;
        shotFlowActive = true;
        busy = true;
        updateMicUi();
        updateStatusIdle();
        setPetThinking(true);
        hideShotOverlays();
        ScreenShot.launch(this, t, ScreenShot.SOURCE_BUBBLE);
    }

    private void onShotReady(String path, String prompt) {
        if (!shotFlowActive) return;
        restoreShotOverlays();
        if (path == null || path.trim().isEmpty()) {
            onShotFailed("截图文件没有生成，请再试一次");
            return;
        }
        shotFlowActive = false;
        final String ask = (prompt == null || prompt.trim().isEmpty()) ? shotPrompt : prompt.trim();
        if (streamingBubble != null && panelOpen) streamingBubble.setText("🖼 已截好，正在看懂屏幕内容…");
        else if (!panelOpen && !destroyed) showCaption("🖼 已截好，小灵正在看懂屏幕…", 0);
        scrollBottom(true);
        String convId = AiChatStore.current(this).convId;
        String protocol = AiAgent.buildProtocol(this);
        String recent = convId == null || convId.isEmpty() ? AiAgent.recentForPrompt(this) : "";
        boolean networking = AiSettings.on(this, AiSettings.WEB);
        currentTask = AiAgent.startWithImage(this, ask, path, protocol, convId, recent, networking,
                new AiAgent.Listener() {
                    @Override
                    public void onStatus(String status) {
                        if (streamingBubble != null && panelOpen) {
                            streamingBubble.setText(status == null ? "正在看图…" : status);
                            scrollBottom(true);
                        } else if (!panelOpen && !destroyed) {
                            showCaption("🖼 " + (status == null ? "正在看图…" : status), 0);
                        }
                    }

                    @Override
                    public void onDelta(String textSoFar) {
                        if (streamingBubble != null && panelOpen) {
                            streamingBubble.setText(textSoFar);
                            scrollBottom(true);
                        } else if (!panelOpen && !destroyed && textSoFar != null) {
                            showCaption(textSoFar.trim(), 0);
                        }
                    }

                    @Override
                    public void onDone(String reply, String newConvId) {
                        if (currentTask == null) return;
                        stopTyping();
                        if (newConvId != null && !newConvId.isEmpty()) {
                            AiChatStore.setConvId(AiBubbleService.this, newConvId);
                        }
                        String out = reply == null ? "" : reply.trim();
                        if (out.isEmpty()) out = "我看过截图啦。";
                        AiChatStore.append(AiBubbleService.this, "assistant", out);
                        if (streamingBubble != null && panelOpen) streamingBubble.setText(out);
                        streamingBubble = null;
                        busy = false;
                        currentTask = null;
                        setPetThinking(false);
                        updateMicUi();
                        updateStatusIdle();
                        scrollBottom(true);
                        AiAgent.clearSilentReply();
                        setPetSpeaking(false);
                        if (pet != null) pet.reactHeart();
                        if (!panelOpen && !destroyed) {
                            showCaption("🐳 " + previewText(out, 300), 6000);
                        }
                        scheduleResumeMusic();
                    }

                    @Override
                    public void onError(String msg) {
                        if (currentTask == null) return;
                        AiAgent.clearSilentReply();
                        stopTyping();
                        if (streamingBubble != null && panelOpen) streamingBubble.setText("⚠ " + msg);
                        streamingBubble = null;
                        busy = false;
                        currentTask = null;
                        setPetThinking(false);
                        setPetSpeaking(false);
                        updateMicUi();
                        updateStatusIdle();
                        scrollBottom(true);
                        if (!panelOpen && !destroyed) {
                            showCaption("⚠ " + (msg == null || msg.isEmpty() ? "小灵开小差了，再说一次试试" : msg), 6500);
                        }
                    }
                });
    }

    private void onShotFailed(String error) {
        if (!shotFlowActive) return;
        shotFlowActive = false;
        restoreShotOverlays();
        String msg = error == null || error.trim().isEmpty() ? "截屏没有成功，请再试一次" : error.trim();
        AiChatStore.append(this, "assistant", "⚠ " + msg);
        if (streamingBubble != null && panelOpen) {
            streamingBubble.setText("⚠ " + msg);
        }
        streamingBubble = null;
        busy = false;
        currentTask = null;
        setPetThinking(false);
        setPetSpeaking(false);
        updateMicUi();
        updateStatusIdle();
        scrollBottom(true);
        if (!panelOpen && !destroyed) showCaption("⚠ " + msg, 6500);
        scheduleResumeMusic();
    }

    private void cancelGeneration() {
        AiAgent.clearSilentReply();
        if (currentTask != null) currentTask.cancel();
        currentTask = null;
        if (shotFlowActive) restoreShotOverlays();
        shotFlowActive = false;
        busy = false;
        stopTyping();
        if (streamingBubble != null) {
            streamingBubble.setText("已停止生成");
            streamingBubble = null;
        }
        setPetThinking(false);
        setPetSpeaking(false);
        updateMicUi();
        updateStatusIdle();
        if (!panelOpen && !destroyed) showCaption("已停下", 1200);
        scheduleResumeMusic();
    }

    private void startTyping() {
        stopTyping();
        if (streamingBubble == null) return;
        typing = true;
        typingTick = 0;
        typingRunnable = new Runnable() {
            @Override
            public void run() {
                if (!typing || streamingBubble == null) return;
                StringBuilder dots = new StringBuilder();
                int n = (typingTick % 3) + 1;
                for (int i = 0; i < n; i++) dots.append("·");
                streamingBubble.setText("正在思考 " + dots);
                typingTick++;
                ui.postDelayed(this, 360);
            }
        };
        if (streamingBubble != null) streamingBubble.setText("正在思考 ·");
        ui.postDelayed(typingRunnable, 360);
    }

    private void stopTyping() {
        typing = false;
        if (typingRunnable != null) {
            ui.removeCallbacks(typingRunnable);
            typingRunnable = null;
        }
    }

    // ==================== 剪贴板抖音链接：免开软件直接解析并播放 ====================

    private void registerClipListener() {
        // 不再监听剪贴板变化自动解析：用户没明确说“解析链接”前绝不擅自行动
    }

    private void unregisterClipListener() {
        try {
            if (clipManager != null && clipListener != null) {
                clipManager.removePrimaryClipChangedListener(clipListener);
            }
        } catch (Exception ignored) {
        }
    }

    /** 悬浮窗拿到焦点时只安静看历史，不自动读/解析剪贴板，也不自动开麦。 */
    private void onPanelFocus() {
        panelReadyHandled = true;
    }

    private void onPanelReady() {
        panelReadyHandled = true;
    }

    private String readClipboardText() {
        try {
            if (clipManager == null) {
                clipManager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            }
            if (clipManager == null || !clipManager.hasPrimaryClip()) return "";
            ClipData cd = clipManager.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return "";
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            return cs == null ? "" : cs.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 从剪贴板文本里提取抖音链接（支持整段分享口令），没有就返回 null。 */
    private static String douyinLinkFrom(String text) {
        if (text == null || text.isEmpty()) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        if (!lower.contains("douyin.com") && !lower.contains("iesdouyin.com")) return null;
        String link = DouyinParser.firstLink(text);
        if (link == null || link.isEmpty()) return null;
        String ll = link.toLowerCase(Locale.ROOT);
        if (!ll.contains("douyin.com") && !ll.contains("iesdouyin.com")) return null;
        return link;
    }

    private void handleDouyinLink(final String rawText) {
        if (destroyed || rawText == null || rawText.trim().isEmpty()) return;
        if (linkBusy) return;
        linkBusy = true;
        lastHandledClip = rawText;
        clipboardLinkHandled = true;
        if (listening) cancelListening();
        if (busy) cancelGeneration();
        if (panelOpen && msgList != null) {
            addBubble(true, "解析抖音链接，只保存背景音乐");
            linkBubble = addBubble(false, "正在解析抖音链接，提取背景音乐文件…");
            scrollBottom(true);
        } else {
            linkBubble = null;
            showCaption("🐳 正在解析抖音链接，提取背景音乐…", 0);
        }
        if (pet != null) pet.setThinking(true);
        if (avatar != null) avatar.setThinking(true);
        updateMicUi();
        updateStatusIdle();
        final String raw = rawText.trim();
        DouyinBgmSaver.save(this, raw, new DouyinBgmSaver.Callback() {
            @Override public void onStage(String stage) {
                if (destroyed) return;
                String s = stage == null ? "" : stage;
                if (linkBubble != null) {
                    linkBubble.setText("🐳 " + s);
                    scrollBottom(true);
                } else if (!panelOpen && !s.isEmpty()) {
                    showCaption("🐳 " + s, 0);
                }
            }

            @Override public void onDone(String title, String path) {
                if (destroyed) return;
                finishDouyinBgmSaved(title, path);
                scheduleResumeMusic();
            }

            @Override public void onError(String msg) {
                if (destroyed) return;
                failDouyinLink(msg == null || msg.isEmpty() ? "没找到这条抖音的背景音乐" : msg);
                scheduleResumeMusic();
            }
        });
    }

    private void finishDouyinBgmSaved(String title, String path) {
        if (destroyed) return;
        linkBusy = false;
        if (pet != null) {
            pet.setThinking(false);
            pet.reactHeart();
        }
        if (avatar != null) avatar.setThinking(false);
        String where = path == null ? "" : path.trim();
        String line = "🐳 背景音乐已保存：《" + title + "》"
                + (where.isEmpty() ? "，在软件的下载管理里就能找到" : "\n位置：" + where);
        if (linkBubble != null) {
            linkBubble.setText(line);
            scrollBottom(true);
        } else if (!panelOpen) {
            showCaption(line, 10000);
        }
        toast("背景音乐已保存");
        updateMicUi();
        updateStatusIdle();
    }

    private static String safeBgmName(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.length() > 60) s = s.substring(0, 60).trim();
        return s.isEmpty() ? "抖音背景音乐" : s;
    }

    private void finishDouyinLink(SongRecognize.Outcome out) {
        if (destroyed) return;
        if (out == null || out.primary == null) {
            String err = out == null || out.error == null || out.error.isEmpty()
                    ? "这条抖音里没认出背景音乐，换一条音乐更明显的视频试试"
                    : out.error;
            failDouyinLink(err);
            return;
        }
        final SongRecognize.Candidate p = out.primary;
        final String title = safeText(p.title, "未知歌曲");
        final String artist = safeText(p.artist, "未知歌手");
        final String source = p.source == null ? "" : p.source;
        if (p.rid != null && !p.rid.trim().isEmpty()) {
            playLinkCandidate(p.rid.trim(), title, artist, source);
            return;
        }
        String foundLine = "🐳 认出来了：《" + title + "》" + artist + "，正在曲库找可播放版本…";
        if (linkBubble != null) {
            linkBubble.setText(foundLine);
            scrollBottom(true);
        } else if (!panelOpen) {
            showCaption(foundLine, 0);
        }
        new Thread(() -> {
            List<String[]> found = null;
            try {
                found = MusicApi.search(title + " " + artist);
            } catch (Exception ignored) {
            }
            final List<String[]> ff = found;
            ui.post(() -> {
                if (destroyed) return;
                if (ff != null && !ff.isEmpty() && ff.get(0) != null && ff.get(0).length >= 3
                        && ff.get(0)[0] != null && !ff.get(0)[0].trim().isEmpty()) {
                    String[] row = ff.get(0);
                    String t2 = row.length > 1 && row[1] != null && !row[1].trim().isEmpty() ? row[1] : title;
                    String a2 = row.length > 2 && row[2] != null && !row[2].trim().isEmpty() ? row[2] : artist;
                    playLinkCandidate(row[0].trim(), t2, a2, source);
                } else {
                    failDouyinLink("认出了《" + title + "》" + (artist.isEmpty() ? "" : " - " + artist)
                            + "，但曲库暂时没找到能播放的版本");
                }
            });
        }, "xl-link-search").start();
    }

    private void playLinkCandidate(String rid, String title, String artist, String source) {
        if (destroyed) return;
        List<String[]> one = new ArrayList<>();
        one.add(new String[]{rid, title == null ? "" : title, artist == null ? "" : artist});
        try {
            MusicStore.addKeyword(this, title == null ? "" : title);
        } catch (Exception ignored) {
        }
        try {
            DailyRecommend.play(this, one);
        } catch (Exception e) {
            failDouyinLink("启动播放失败：" + safeMsg(e.getMessage()));
            return;
        }
        linkBusy = false;
        if (pet != null) {
            pet.setThinking(false);
            pet.setListening(true);
        }
        if (avatar != null) {
            avatar.setThinking(false);
            avatar.setListening(true);
        }
        String who = artist == null || artist.trim().isEmpty() ? "" : " - " + artist.trim();
        String via = source == null || source.trim().isEmpty() ? "" : "（" + source.trim() + "）";
        String doneLine = "🐳 已为你播放抖音背景音乐：《" + title + "》" + who + via;
        if (linkBubble != null) {
            linkBubble.setText(doneLine);
        } else if (!panelOpen) {
            showCaption(doneLine, 10000);
        }
        scrollBottom(true);
        toast("正在播放：" + title + who);
        updateMicUi();
        updateStatusIdle();
        // 两秒后让桌宠收掉“聆听”波纹，回到普通状态
        ui.postDelayed(() -> {
            if (destroyed || listening) return;
            if (pet != null) pet.setListening(false);
            if (avatar != null && !panelOpen) avatar.setListening(false);
            else if (avatar != null && !listening) avatar.setListening(false);
        }, 2200);
    }

    private void failDouyinLink(String msg) {
        linkBusy = false;
        if (pet != null) pet.setThinking(false);
        if (avatar != null) avatar.setThinking(false);
        String out = "🐳 " + (msg == null || msg.isEmpty() ? "没有认出背景音乐" : msg);
        if (linkBubble != null) {
            linkBubble.setText(out);
            scrollBottom(true);
        } else if (!panelOpen) {
            showCaption(out, 7000);
        }
        if (panelOpen) toast(msg == null || msg.isEmpty() ? "没有认出背景音乐" : msg);
        updateMicUi();
        updateStatusIdle();
    }

    private static String safeText(String v, String fallback) {
        String t = v == null ? "" : v.trim();
        return t.isEmpty() ? fallback : t;
    }

    private static String safeMsg(String v) {
        return v == null || v.trim().isEmpty() ? "网络或解析服务异常" : v.trim();
    }

    // ==================== 悬浮窗内纯语音输入（不弹输入法） ====================

    private void startVoice() {
        if (destroyed) return;
        if (linkBusy) {
            toast("正在解析抖音链接，稍等一下");
            return;
        }
        if (listening || voiceStopping) return;
        if (busy) cancelGeneration();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceHoldMode = false;
            toast("首次使用只需允许一次麦克风权限，之后点桌宠就能直接说话");
            closePanel();
            openAiHub(true);
            return;
        }
        hideCaptionIfNeededBeforeVoice();
        localAsr = LocalAsr.get(this);
        asrListener = new LocalAsr.Listener() {
            @Override
            public void onLoading(boolean loading) {
                if (destroyed) return;
                if (loading && listening) setVoiceHint("正在准备语音…");
            }

            @Override
            public void onReady() {
                if (destroyed) return;
                if (listening || voiceStopping) {
                    setVoiceHint(voiceHoldMode ? "我在听，请说…松开就发送" : "我在听，请说…说完再点一下或停两秒自动发送");
                }
            }

            @Override
            public void onPartial(String text) {
                if (destroyed) return;
                if ((listening || voiceStopping) && text != null && !text.trim().isEmpty()) {
                    setVoiceHint("正在听：" + text.trim());
                }
            }

            @Override
            public void onFinal(String text) {
                if (destroyed) return;
                String t = text == null ? "" : text.trim();
                gotResult = true;
                listening = false;
                voiceStopping = false;
                setVoiceUi(false);
                voiceHoldMode = false;
                if (!t.isEmpty()) {
                    sendText(t);
                } else {
                    toast("没听清，再说一次");
                    if (!panelOpen) showCaption("⚠ 没听清，再说一次", 2600);
                }
            }

            @Override
            public void onError(String message) {
                if (destroyed) return;
                boolean was = listening || voiceStopping;
                listening = false;
                voiceStopping = false;
                setVoiceUi(false);
                voiceHoldMode = false;
                if (!was) return;
                String msg = message == null || message.trim().isEmpty() ? "没听清，再说一次" : message.trim();
                toast(msg);
                if (!panelOpen) showCaption("⚠ " + msg, 3000);
            }

            @Override
            public void onLevel(float lvl) {
                if (destroyed) return;
                if (!listening && !voiceStopping) return;
                float v = Math.max(0f, Math.min(1f, lvl));
                if (pet != null) pet.setVoiceLevel(v);
                if (avatar != null) {
                    avatar.setScaleX(1f + v * 0.06f);
                    avatar.setScaleY(1f + v * 0.06f);
                }
            }
        };
        try {
            pauseMusicForVoice();
                    if (pet != null) pet.setSpeaking(false);
            if (avatar != null) avatar.setSpeaking(false);
            listening = true;
            voiceStopping = false;
            setVoiceUi(true);
            setVoiceHint("正在准备语音…");
            localAsr.start(asrListener, !voiceHoldMode);
        } catch (Exception e) {
            listening = false;
            voiceStopping = false;
            voiceHoldMode = false;
            setVoiceUi(false);
            toast("语音输入启动失败，稍后再试");
            if (!panelOpen) showCaption("⚠ 语音输入启动失败，再点桌宠试一次", 3000);
            scheduleResumeMusic();
        }
    }

    /** 开麦前把上一轮的字幕收起来，避免旧回复和新聆听叠在一起。 */
    private void hideCaptionIfNeededBeforeVoice() {
        if (!panelOpen) hideCaption();
    }

    private void stopListening() {
        if (!listening) return;
        listening = false;
        voiceStopping = true;
        try {
            if (localAsr != null) localAsr.stop();
        } catch (Exception ignored) {
        }
        if (pet != null) {
            pet.setListening(false);
            pet.setVoiceLevel(0f);
        }
        if (avatar != null) {
            avatar.setListening(false);
            avatar.setScaleX(1f);
            avatar.setScaleY(1f);
        }
        setVoiceHint("正在识别…");
        updateMicUi();
        updateStatusIdle();
    }

    private void cancelListening() {
        boolean had = listening || voiceStopping || (localAsr != null && localAsr.isListening());
        listening = false;
        voiceStopping = false;
        voiceHoldMode = false;
        if (had) {
            try {
                if (localAsr != null) localAsr.cancel();
            } catch (Exception ignored) {
            }
        }
        if (pet != null) pet.setVoiceLevel(0f);
        setVoiceUi(false);
        if (!panelOpen) hideCaption();
        updateMicUi();
        if (had && !busy) scheduleResumeMusic();
    }

    private void destroyRecognizer() {
        listening = false;
        voiceStopping = false;
        voiceHoldMode = false;
        if (localAsr != null) {
            try {
                localAsr.cancel();
            } catch (Exception ignored) {
            }
        }
        asrListener = null;
    }

    private void setVoiceHint(String text) {
        String t = text == null ? "正在听你说…" : text;
        if (tvVoice != null && panelOpen) {
            tvVoice.setVisibility(View.VISIBLE);
            tvVoice.setText(t);
        }
        if (!panelOpen) showCaption(t, 0);
    }

    private void setVoiceUi(boolean on) {
        if (tvVoice != null) {
            tvVoice.setVisibility(on ? View.VISIBLE : View.GONE);
            if (on) tvVoice.setText("我在听，请说…");
        }
        if (pet != null) {
            pet.setListening(on);
            if (!on) pet.setVoiceLevel(0f);
        }
        if (avatar != null) {
            avatar.setListening(on);
            if (!on) {
                avatar.setScaleX(1f);
                avatar.setScaleY(1f);
            }
        }
        updateMicUi();
        updateStatusIdle();
    }

    // ==================== 其他窗口 / 生命周期 ====================

    private void openAiHub(boolean askMic) {
        try {
            Intent i = new Intent(this, AiHubActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (askMic) i.putExtra(AiHubActivity.EXTRA_ASK_MIC, true);
            startActivity(i);
            savePetPos();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (pet != null && petLp != null && wm != null) {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            petLp.x = clamp(petLp.x, 0, Math.max(0, sw - petSize));
            petLp.y = clamp(petLp.y, dp(24), Math.max(dp(24), sh - petSize - dp(24)));
            try {
                wm.updateViewLayout(pet, petLp);
            } catch (Exception ignored) {
            }
            updateCaptionPosition();
        }
        if (panelOpen) fitPanelHeight();
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) sInstance = null;
        running = false;
        destroyed = true;
        shotFlowActive = false;
        unregisterPetPowerReceivers();
        unregisterMusicBarReceiver();
        hidePetBar();
        if (shotReceiver != null) {
            try {
                unregisterReceiver(shotReceiver);
            } catch (Throwable ignored) {
            }
            shotReceiver = null;
        }
        unregisterClipListener();
        cleanupClipProbe();
        stopForeground(true);
        hideCaption();
        if (snapAnim != null) {
            snapAnim.cancel();
            snapAnim = null;
        }
        ui.removeCallbacksAndMessages(null);
        if (currentTask != null) {
            currentTask.cancel();
            currentTask = null;
        }
        destroyRecognizer();
        stopTyping();
        try {
            if (panelRoot != null && wm != null) wm.removeView(panelRoot);
        } catch (Exception ignored) {
        }
        try {
            if (closingPanel != null && wm != null && closingPanel.getParent() != null) {
                wm.removeView(closingPanel);
            }
        } catch (Exception ignored) {
        }
        panelRoot = null;
        closingPanel = null;
        clearPanelRefs();
        if (pet != null && wm != null) {
            try {
                wm.removeView(pet);
            } catch (Exception ignored) {
            }
        }
        pet = null;
        super.onDestroy();
    }

    private GradientDrawable circleBg(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}