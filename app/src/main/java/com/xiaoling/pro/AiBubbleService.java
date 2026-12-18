package com.xiaoling.pro;

import android.Manifest;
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
    }

    // ==================== 桌宠窗口 ====================

    private void addPet() {
        petSize = dp(70);
        pet = new AiPetView(this);
        pet.setAnimated(true);
        pet.setContentDescription("小灵蓝鲸桌宠，点一下直接语音聊天；复制抖音链接后点一下自动播放背景音乐");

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
        petLp.x = clamp(sp.getInt("x", defX), 0, Math.max(0, sw - petSize));
        petLp.y = clamp(sp.getInt("y", defY), dp(32), Math.max(dp(32), sh - petSize - dp(40)));

        final Runnable longPress = new Runnable() {
            @Override
            public void run() {
                if (dragMoved || longFired) return;
                longFired = true;
                Haptics.hold(AiBubbleService.this);
                openPanel();
            }
        };

        pet.setOnTouchListener(new View.OnTouchListener() {
            int startX, startY;
            float downRawX, downRawY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = petLp.x;
                        startY = petLp.y;
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        dragMoved = false;
                        longFired = false;
                        ui.removeCallbacks(longPress);
                        ui.postDelayed(longPress, 430);
                        v.animate().cancel();
                        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = (int) (e.getRawX() - downRawX);
                        int dy = (int) (e.getRawY() - downRawY);
                        if (!dragMoved && Math.abs(dx) + Math.abs(dy) > dp(8)) {
                            dragMoved = true;
                            ui.removeCallbacks(longPress);
                            Haptics.tap(AiBubbleService.this);
                        }
                        if (dragMoved && !longFired) {
                            int sw = getResources().getDisplayMetrics().widthPixels;
                            int sh = getResources().getDisplayMetrics().heightPixels;
                            petLp.x = clamp(startX + dx, 0, Math.max(0, sw - petSize));
                            petLp.y = clamp(startY + dy, dp(24), Math.max(dp(24), sh - petSize - dp(24)));
                            try {
                                wm.updateViewLayout(pet, petLp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        ui.removeCallbacks(longPress);
                        v.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                        if (longFired) return true;
                        if (dragMoved) {
                            snapToEdge();
                        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                            Haptics.click(AiBubbleService.this);
                            openPanel();
                        }
                        return true;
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

    private void snapToEdge() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int targetX = (petLp.x + petSize / 2 < sw / 2) ? dp(6) : Math.max(0, sw - petSize - dp(6));
        petLp.x = targetX;
        try {
            wm.updateViewLayout(pet, petLp);
        } catch (Exception ignored) {
        }
        savePetPos();
    }

    private void savePetPos() {
        if (petLp == null) return;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt("x", petLp.x).putInt("y", petLp.y).apply();
    }

    // ==================== 悬浮聊天窗 ====================

    private void openPanel() {
        if (panelOpen || wm == null) return;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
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
        busy = false;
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
            tvStatus.setText("正在听你说…");
        } else if (linkBusy) {
            tvStatus.setText("抖音链接解析中…");
        } else if (busy) {
            tvStatus.setText("小灵正在回复…");
        } else {
            tvStatus.setText("点桌宠直接语音聊 · 已开声");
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
                addBubble(false, "嗨，我是小灵～ 点一下桌宠就能直接说话，不弹键盘；复制抖音链接后再点我，会自动解析并播放背景音乐。");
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
            if (listening) s = "正在听你说 · 说完再点一下发送";
            else if (busy) s = "小灵正在回复… 点 ■ 可以打断";
            else if (linkBusy) s = "正在解析抖音链接的背景音乐…";
            else s = "点一下直接说话 · 不弹键盘";
            tvMicHint.setText(s);
        }
        if (btnSend != null) {
            btnSend.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
        if (avatar != null && !busy && !listening && !linkBusy) {
            avatar.setThinking(false);
        }
    }

    private void sendText(String raw) {
        if (busy) {
            toast("小灵还在回复，先点 ■ 停止或稍等一下");
            return;
        }
        String t = raw == null ? "" : raw.trim();
        if (t.isEmpty()) return;
        if (listening) cancelListening();
        if (speaker != null) speaker.stop();

        String convId = AiChatStore.current(this).convId;
        String protocol = AiAgent.buildProtocol(this);
        String recent = convId == null || convId.isEmpty() ? AiAgent.recentForPrompt(this) : "";
        boolean networking = AiSettings.on(this, AiSettings.WEB);

        AiChatStore.append(this, "user", t);
        addBubble(true, t);
        final TextView placeholder = addBubble(false, "");
        streamingBubble = placeholder;
        scrollBottom(true);

        busy = true;
        updateMicUi();
        updateStatusIdle();
        if (avatar != null) avatar.setThinking(true);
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
                        if (streamingBubble == null) return;
                        if (typing) stopTyping();
                        streamingBubble.setText(textSoFar);
                        scrollBottom(true);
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
                        if (avatar != null) avatar.setThinking(false);
                        updateMicUi();
                        updateStatusIdle();
                        scrollBottom(true);
                        // 悬浮桌宠就是语音助手：回复一定用拟人女声读出来
                        if (speaker != null) speaker.speak(out);
                    }

                    @Override
                    public void onError(String msg) {
                        if (currentTask == null) return;
                        stopTyping();
                        if (streamingBubble != null) streamingBubble.setText("⚠ " + msg);
                        streamingBubble = null;
                        busy = false;
                        currentTask = null;
                        if (avatar != null) avatar.setThinking(false);
                        updateMicUi();
                        updateStatusIdle();
                        scrollBottom(true);
                    }
                });
    }

    private void cancelGeneration() {
        if (currentTask != null) currentTask.cancel();
        currentTask = null;
        if (speaker != null) speaker.stop();
        busy = false;
        stopTyping();
        if (streamingBubble != null) {
            streamingBubble.setText("已停止生成");
            streamingBubble = null;
        }
        if (avatar != null) avatar.setThinking(false);
        updateMicUi();
        updateStatusIdle();
    }

    private void startTyping() {
        stopTyping();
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

    /** 悬浮窗拿到焦点时立刻读剪贴板：有抖音链接就直接解析播放，否则直接开口说话。 */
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
                return;
            }
        }
        if (linkBusy) {
            clipboardLinkHandled = true;
            panelReadyHandled = true;
            return;
        }
        if (!panelReadyHandled) {
            panelReadyHandled = true;
            startVoice();
        }
    }

    private void onPanelReady() {
        if (!panelOpen || destroyed) return;
        if (linkBusy) {
            clipboardLinkHandled = true;
            panelReadyHandled = true;
            return;
        }
        if (!clipboardLinkHandled) {
            String txt = readClipboardText();
            if (douyinLinkFrom(txt) != null) {
                clipboardLinkHandled = true;
                panelReadyHandled = true;
                if (listening) cancelListening();
                if (busy) cancelGeneration();
                handleDouyinLink(txt);
                return;
            }
        }
        if (!panelReadyHandled) {
            panelReadyHandled = true;
            startVoice();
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
        if (msgList != null) {
            addBubble(true, "帮我播放这个抖音链接的背景音乐");
            linkBubble = addBubble(false, "正在读取抖音链接，解析并识别背景音乐…");
            scrollBottom(true);
        } else {
            linkBubble = null;
        }
        if (avatar != null) avatar.setThinking(true);
        updateMicUi();
        updateStatusIdle();
        try {
            SongRecognize.recognize(this, rawText, new SongRecognize.Listener() {
                @Override
                public void onStage(final String stageText) {
                    ui.post(() -> {
                        if (destroyed || !panelOpen || linkBubble == null) return;
                        String stage = stageText == null || stageText.isEmpty()
                                ? "正在解析抖音链接…" : stageText;
                        linkBubble.setText("🐳 " + stage);
                        scrollBottom(true);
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
        if (linkBubble != null) {
            linkBubble.setText("🐳 认出来了：《" + title + "》" + artist + "，正在曲库找可播放版本…");
            scrollBottom(true);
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
        if (avatar != null) {
            avatar.setThinking(false);
            avatar.setListening(true);
        }
        String who = artist == null || artist.trim().isEmpty() ? "" : " - " + artist.trim();
        String via = source == null || source.trim().isEmpty() ? "" : "（" + source.trim() + "）";
        if (linkBubble != null) {
            linkBubble.setText("🐳 已为你播放抖音背景音乐：《" + title + "》" + who + via);
        }
        scrollBottom(true);
        toast("正在播放：" + title + who);
        updateMicUi();
        updateStatusIdle();
        // 两秒后让桌宠头像收掉“聆听”波纹，回到普通状态
        ui.postDelayed(() -> {
            if (!destroyed && !listening && avatar != null) avatar.setListening(false);
        }, 2200);
    }

    private void failDouyinLink(String msg) {
        linkBusy = false;
        if (avatar != null) avatar.setThinking(false);
        String out = "🐳 " + (msg == null || msg.isEmpty() ? "没有认出背景音乐" : msg);
        if (linkBubble != null) {
            linkBubble.setText(out);
            scrollBottom(true);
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
        if (busy) {
            toast("等小灵说完再说话，或者先点 ■ 停止");
            return;
        }
        if (listening) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("先允许录音权限，之后就能在桌宠里直接说话");
            closePanel();
            openAiHub(true);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("本机没有可用的语音识别服务，请在系统里启用语音识别");
            return;
        }
        try {
            if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    if (listening) setVoiceHint("我在听，请说…");
                }

                @Override
                public void onBeginningOfSpeech() {
                    if (listening) setVoiceHint("正在听你说…");
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                    if (avatar != null && listening) {
                        float amp = Math.max(0f, Math.min(0.14f, rmsdB / 42f));
                        avatar.setScaleX(1f + amp);
                        avatar.setScaleY(1f + amp);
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
                        return;
                    }
                    boolean wasListening = listening;
                    listening = false;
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
                        toast(msg);
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    if (suppressResult) {
                        suppressResult = false;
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
                    setVoiceUi(false);
                    if (!text.isEmpty()) {
                        sendText(text);
                    } else {
                        toast("没听清，再说一次");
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
            listening = true;
            if (speaker != null) speaker.stop();
            setVoiceUi(true);
            setVoiceHint("我在听，请说…");
            recognizer.startListening(i);
        } catch (Exception e) {
            listening = false;
            setVoiceUi(false);
            toast("语音输入启动失败，稍后再试");
        }
    }

    private void stopListening() {
        if (!listening) return;
        listening = false;
        try {
            if (recognizer != null) recognizer.stopListening();
        } catch (Exception ignored) {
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
        if (had) suppressResult = true;
        try {
            if (recognizer != null) recognizer.cancel();
        } catch (Exception ignored) {
        }
        setVoiceUi(false);
        updateMicUi();
    }

    private void destroyRecognizer() {
        listening = false;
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
        if (tvVoice == null) return;
        tvVoice.setVisibility(View.VISIBLE);
        tvVoice.setText(text == null ? "正在听你说…" : text);
    }

    private void setVoiceUi(boolean on) {
        if (tvVoice != null) {
            tvVoice.setVisibility(on ? View.VISIBLE : View.GONE);
            if (on) tvVoice.setText("我在听，请说…");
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
        }
        if (panelOpen) fitPanelHeight();
    }

    @Override
    public void onDestroy() {
        running = false;
        destroyed = true;
        unregisterClipListener();
        ui.removeCallbacksAndMessages(null);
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