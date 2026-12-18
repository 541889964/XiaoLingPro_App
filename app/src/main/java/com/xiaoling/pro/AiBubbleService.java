package com.xiaoling.pro;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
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
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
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

    private static final String PREFS = "ai_bubble_pos";
    private static volatile boolean running = false;

    private WindowManager wm;
    private AiPetView pet;
    private WindowManager.LayoutParams petLp;
    private int petSize;

    // 悬浮字幕气泡：不抢焦点、不弹输入法，直接贴在桌宠旁边显示「在听 / 识别 / 回复」
    private TextView captionView;
    private WindowManager.LayoutParams captionLp;
    private boolean captionAttached = false;
    private Runnable captionHideRunnable;
    private int captionWidth;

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

    // 语音识别
    private SpeechRecognizer recognizer;
    private boolean listening = false;
    private boolean gotResult = false;
    private boolean suppressResult = false;
    private boolean voiceHoldMode = false;
    private boolean voiceStopping = false;
    private final Runnable speakingOffRunnable = () -> {
        if (pet != null) pet.setSpeaking(false);
        if (avatar != null) avatar.setSpeaking(false);
    };

    // 拟人女声朗读
    private AiSpeaker speaker;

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

    public static boolean isRunning() {
        return running;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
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
        speaker = new AiSpeaker(this);
        addPet();
        prewarmRecognizer();
    }

    /** 提前把系统语音识别服务绑好，第一次点桌宠就不用等冷启动，也不需要手动去开任何开关。 */
    private void prewarmRecognizer() {
        try {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
            if (recognizer == null && SpeechRecognizer.isRecognitionAvailable(this)) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            }
        } catch (Exception ignored) {
        }
    }

    // ==================== 桌宠窗口 ====================

    private void addPet() {
        petSize = dp(92);
        pet = new AiPetView(this);
        pet.setAnimated(true);
        pet.setContentDescription("小灵大肥鱼桌宠：点一下直接说话，说完再点一下或按住松开就发送；拖动会撒娇摇摆");

        petLp = new WindowManager.LayoutParams(petSize, petSize,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        petLp.gravity = Gravity.TOP | Gravity.START;

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int defX = Math.max(0, sw - petSize - dp(6));
        int defY = Math.min(sh - petSize - dp(96), Math.max(dp(96), (int) (sh * 0.32f)));
        restorePetPos(sp, sw, sh, defX, defY);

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
                        petStopOnRelease = listening;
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
                        probeClipboardThenVoice();
                        return true;
                    }
                }
                return false;
            }
        });

        try {
            wm.addView(pet, petLp);
        } catch (Exception e) {
            running = false;
            stopSelf();
        }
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

    // ==================== 桌宠悬浮字幕气泡 ====================

    private void ensureCaption() {
        if (captionView != null) return;
        captionWidth = Math.min(getResources().getDisplayMetrics().widthPixels - dp(20), dp(292));
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTextColor(0xFFF8F5FF);
        tv.setLineSpacing(dp(2), 1.04f);
        tv.setPadding(dp(14), dp(9), dp(14), dp(10));
        tv.setMaxLines(5);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xF21C2742, 0xEE10162A});
        bg.setCornerRadius(dp(18));
        bg.setStroke(Math.max(1, dp(1)), 0x55FFFFFF);
        tv.setBackground(bg);
        tv.setElevation(dp(8));
        tv.setOnClickListener(v -> {
            Haptics.tap(this);
            hideCaption();
            openPanel();
        });
        tv.setContentDescription("小灵语音字幕，点一下展开完整聊天");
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

    /** 不开聊天窗、不抢焦点、不弹输入法，只在桌宠旁边冒一条液态玻璃字幕。 */
    private void showCaption(String text, long autoHideMs) {
        if (destroyed || wm == null || panelOpen) return;
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return;
        if (t.length() > 200) t = t.substring(0, 197) + "…";
        ensureCaption();
        if (captionHideRunnable != null) {
            ui.removeCallbacks(captionHideRunnable);
            captionHideRunnable = null;
        }
        boolean fresh = !captionAttached;
        captionView.setText(t);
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
        if (fresh) {
            captionView.animate().alpha(1f).setDuration(160).start();
        }
        captionView.post(this::updateCaptionPosition);
        if (autoHideMs > 0) {
            captionHideRunnable = () -> {
                captionHideRunnable = null;
                hideCaption();
            };
            ui.postDelayed(captionHideRunnable, autoHideMs);
        }
    }

    private void hideCaption() {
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
    }

    private void updateCaptionPosition() {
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

    // ==================== 轻点桌宠：无界面读取剪贴板抖音链接 ====================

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
        if (destroyed) return;
        if (clipProbeView != null) return;
        String direct = readClipboardText();
        if (douyinLinkFrom(direct) != null) {
            lastHandledClip = direct;
            handleDouyinLink(direct);
            return;
        }
        if (Build.VERSION.SDK_INT < 29) {
            startVoiceFromPet(false);
            return;
        }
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
            startVoiceFromPet(false);
            return;
        }
        clipProbeTimeout = () -> finishClipProbe();
        ui.postDelayed(clipProbeTimeout, 260);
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
            try {
                wm.removeView(probe);
            } catch (Exception ignored) {
            }
        }
        if (destroyed) return;
        if (douyinLinkFrom(txt) != null) {
            lastHandledClip = txt;
            handleDouyinLink(txt);
        } else {
            startVoiceFromPet(false);
        }
    }

    private void cleanupClipProbe() {
        clipProbeDone = true;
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
        if (speaker != null) speaker.stop();
        pet.setSpeaking(false);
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
        if (speaker != null) speaker.stop();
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

    private void closePanel() {
        if (!panelOpen || panelRoot == null) return;
        cancelListening();
        if (currentTask != null) {
            currentTask.cancel();
            currentTask = null;
        }
        if (speaker != null) speaker.stop();
        ui.removeCallbacks(speakingOffRunnable);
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
        clearPanelRefs();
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
                addBubble(false, "嗨，我是小灵～ 点一下桌宠就直接说话，说完再点一下或按住松开发送；复制抖音链接后再点我，会自动解析并播放背景音乐。");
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

        TextView bubble = new TextView(ctx);
        bubble.setText(text == null ? "" : text);
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        bubble.setLineSpacing(dp(3), 1f);
        bubble.setPadding(dp(13), dp(9), dp(13), dp(10));
        bubble.setTextColor(user ? 0xFF1B1210 : 0xFFF7F3FF);
        bubble.setMaxWidth((int) Math.min(dp(360), getResources().getDisplayMetrics().widthPixels * 0.66f));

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
        if (on) {
            ui.removeCallbacks(speakingOffRunnable);
        }
        if (pet != null) pet.setSpeaking(on);
        if (avatar != null) avatar.setSpeaking(on);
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
        if (listening) cancelListening();
        if (speaker != null) speaker.stop();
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
                        if (!panelOpen && !destroyed) {
                            showCaption("🐳 " + previewText(out, 170), 12000);
                        }
                        // 桌宠就是语音助手：回复一定用拟人女声读出来，同时桌宠跟着做朗读动画
                        if (speaker != null) speaker.speak(out);
                        setPetSpeaking(true);
                        ui.removeCallbacks(speakingOffRunnable);
                        ui.postDelayed(speakingOffRunnable,
                                Math.min(60000L, Math.max(2600L, out.length() * 190L)));
                    }

                    @Override
                    public void onError(String msg) {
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
                    }
                });
    }

    private void cancelGeneration() {
        if (currentTask != null) currentTask.cancel();
        currentTask = null;
        if (speaker != null) speaker.stop();
        ui.removeCallbacks(speakingOffRunnable);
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
        try {
            if (clipManager == null) {
                clipManager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            }
            if (clipManager == null) return;
            if (clipListener == null) {
                clipListener = () -> {
                    if (!panelOpen || destroyed) return;
                    String txt = readClipboardText();
                    if (txt.isEmpty() || txt.equals(lastHandledClip)) return;
                    if (douyinLinkFrom(txt) == null) return;
                    clipboardLinkHandled = true;
                    panelReadyHandled = true;
                    if (listening) cancelListening();
                    if (busy) cancelGeneration();
                    handleDouyinLink(txt);
                };
            }
            clipManager.addPrimaryClipChangedListener(clipListener);
        } catch (Exception ignored) {
        }
    }

    private void unregisterClipListener() {
        try {
            if (clipManager != null && clipListener != null) {
                clipManager.removePrimaryClipChangedListener(clipListener);
            }
        } catch (Exception ignored) {
        }
    }

    /** 悬浮窗拿到焦点时读剪贴板：有抖音链接就直接解析播放；没有就安静看历史，不自动开麦。 */
    private void onPanelFocus() {
        if (!panelOpen || destroyed) return;
        if (!clipboardLinkHandled && !linkBusy) {
            String txt = readClipboardText();
            if (douyinLinkFrom(txt) != null) {
                clipboardLinkHandled = true;
                panelReadyHandled = true;
                if (listening) cancelListening();
                if (busy) cancelGeneration();
                handleDouyinLink(txt);
            }
        }
    }

    private void onPanelReady() {
        if (!panelOpen || destroyed) return;
        if (!clipboardLinkHandled && !linkBusy) {
            String txt = readClipboardText();
            if (douyinLinkFrom(txt) != null) {
                clipboardLinkHandled = true;
                panelReadyHandled = true;
                if (listening) cancelListening();
                if (busy) cancelGeneration();
                handleDouyinLink(txt);
            }
        }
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
        if (speaker != null) speaker.stop();
        if (panelOpen && msgList != null) {
            addBubble(true, "帮我播放这个抖音链接的背景音乐");
            linkBubble = addBubble(false, "正在读取抖音链接，解析并识别背景音乐…");
            scrollBottom(true);
        } else {
            linkBubble = null;
            showCaption("🐳 正在读取抖音链接，识别背景音乐…", 0);
        }
        if (pet != null) pet.setThinking(true);
        if (avatar != null) avatar.setThinking(true);
        updateMicUi();
        updateStatusIdle();
        try {
            SongRecognize.recognize(this, rawText, new SongRecognize.Listener() {
                @Override
                public void onStage(final String stageText) {
                    ui.post(() -> {
                        if (destroyed) return;
                        String stage = stageText == null || stageText.isEmpty()
                                ? "正在解析抖音链接…" : stageText;
                        if (panelOpen && linkBubble != null) {
                            linkBubble.setText("🐳 " + stage);
                            scrollBottom(true);
                        } else if (!panelOpen) {
                            showCaption("🐳 " + stage, 0);
                        }
                    });
                }

                @Override
                public void onDone(final SongRecognize.Outcome out) {
                    ui.post(() -> finishDouyinLink(out));
                }
            });
        } catch (Exception e) {
            failDouyinLink("解析抖音链接失败：" + safeMsg(e.getMessage()));
        }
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
        if (listening) return;
        if (busy) cancelGeneration();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceHoldMode = false;
            toast("首次使用只需允许一次麦克风权限，之后点桌宠就能直接说话");
            closePanel();
            openAiHub(true);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            String msg = "本机没有可用的语音识别服务，请在系统设置里启用语音识别";
            toast(msg);
            if (!panelOpen) showCaption("⚠ " + msg, 5000);
            return;
        }
        hideCaptionIfNeededBeforeVoice();
        try {
            if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    if (listening) setVoiceHint(voiceHoldMode ? "我在听，请说…松开就发送" : "我在听，请说…说完再点一下");
                }

                @Override
                public void onBeginningOfSpeech() {
                    if (listening) setVoiceHint("正在听你说…");
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                    if (!listening) return;
                    float lvl = Math.max(0f, Math.min(1f, (rmsdB + 2f) / 12f));
                    if (pet != null) pet.setVoiceLevel(lvl);
                    if (avatar != null) {
                        avatar.setScaleX(1f + lvl * 0.06f);
                        avatar.setScaleY(1f + lvl * 0.06f);
                    }
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                    setVoiceHint("正在识别…");
                }

                @Override
                public void onError(int error) {
                    if (suppressResult) {
                        suppressResult = false;
                        voiceStopping = false;
                        return;
                    }
                    boolean wasListening = listening || voiceStopping;
                    listening = false;
                    voiceStopping = false;
                    setVoiceUi(false);
                    if (wasListening) {
                        String msg;
                        switch (error) {
                            case SpeechRecognizer.ERROR_NO_MATCH:
                            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                                msg = "没听清，再说一次";
                                break;
                            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                                msg = "没有录音权限，无法语音输入";
                                break;
                            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                                msg = "语音识别正忙，等会儿再试";
                                break;
                            case SpeechRecognizer.ERROR_NETWORK:
                            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                            case SpeechRecognizer.ERROR_SERVER:
                                msg = "语音识别网络不好，再试一次";
                                break;
                            case SpeechRecognizer.ERROR_AUDIO:
                                msg = "麦克风没收到声音，检查一下麦克风";
                                break;
                            default:
                                msg = "语音识别失败（" + error + "）";
                                break;
                        }
                        voiceHoldMode = false;
                        toast(msg);
                        if (!panelOpen) showCaption("⚠ " + msg, 2800);
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    if (suppressResult) {
                        suppressResult = false;
                        voiceStopping = false;
                        return;
                    }
                    ArrayList<String> res = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = "";
                    if (res != null) {
                        for (String r : res) {
                            if (r != null && !r.trim().isEmpty()) {
                                text = r.trim();
                                break;
                            }
                        }
                    }
                    gotResult = true;
                    listening = false;
                    voiceStopping = false;
                    setVoiceUi(false);
                    voiceHoldMode = false;
                    if (!text.isEmpty()) {
                        sendText(text);
                    } else {
                        voiceHoldMode = false;
                        toast("没听清，再说一次");
                        if (!panelOpen) showCaption("⚠ 没听清，再说一次", 2600);
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    if (suppressResult) return;
                    ArrayList<String> res = partialResults == null ? null
                            : partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (res != null && !res.isEmpty() && res.get(0) != null) {
                        String p = res.get(0).trim();
                        if (!p.isEmpty()) setVoiceHint("正在听：" + p);
                    }
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });

            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN");
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900);
            suppressResult = false;
            gotResult = false;
            voiceStopping = false;
            listening = true;
            if (speaker != null) speaker.stop();
            ui.removeCallbacks(speakingOffRunnable);
            if (pet != null) pet.setSpeaking(false);
            if (avatar != null) avatar.setSpeaking(false);
            setVoiceUi(true);
            setVoiceHint(voiceHoldMode ? "我在听，请说…松开就发送" : "我在听，请说…说完再点一下");
            recognizer.startListening(i);
        } catch (Exception e) {
            listening = false;
            voiceStopping = false;
            voiceHoldMode = false;
            setVoiceUi(false);
            toast("语音输入启动失败，稍后再试");
            if (!panelOpen) showCaption("⚠ 语音输入启动失败，再点桌宠试一次", 3000);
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
            if (recognizer != null) recognizer.stopListening();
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
        boolean had = listening || recognizer != null;
        listening = false;
        voiceStopping = false;
        voiceHoldMode = false;
        if (had) suppressResult = true;
        try {
            if (recognizer != null) recognizer.cancel();
        } catch (Exception ignored) {
        }
        if (pet != null) pet.setVoiceLevel(0f);
        setVoiceUi(false);
        if (!panelOpen) hideCaption();
        updateMicUi();
    }

    private void destroyRecognizer() {
        listening = false;
        voiceStopping = false;
        voiceHoldMode = false;
        suppressResult = true;
        if (recognizer != null) {
            try {
                recognizer.cancel();
                recognizer.destroy();
            } catch (Exception ignored) {
            }
            recognizer = null;
        }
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
        running = false;
        destroyed = true;
        unregisterClipListener();
        cleanupClipProbe();
        hideCaption();
        if (snapAnim != null) {
            snapAnim.cancel();
            snapAnim = null;
        }
        ui.removeCallbacksAndMessages(null);
        ui.removeCallbacks(speakingOffRunnable);
        if (currentTask != null) {
            currentTask.cancel();
            currentTask = null;
        }
        if (speaker != null) {
            speaker.shutdown();
            speaker = null;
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