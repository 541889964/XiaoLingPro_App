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
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/**
 * 小灵桌宠悬浮服务：
 * 1. 在桌面上显示一只可爱的蓝色小鲸鱼桌宠，可拖动、吸边并记住位置；
 * 2. 点一下桌宠直接弹出悬浮聊天窗，在窗里就能和 AI 流式聊天，不再跳回主页；
 * 3. 长按桌宠或点聊天窗里的麦克风，直接语音输入并自动发送；
 * 4. 所有对话与操作统一交给云端 AI，不再走本地快捷指令。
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
    private EditText input;
    private FrameLayout btnSend;
    private TextView tvSendIcon, tvStatus, tvVoice, tvTitle;
    private ImageView btnMic, btnExpand, btnClose;
    private AiPetView avatar;
    private boolean panelOpen = false;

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
        addPet();
    }

    // ==================== 桌宠窗口 ====================

    private void addPet() {
        petSize = dp(70);
        pet = new AiPetView(this);
        pet.setAnimated(true);
        pet.setContentDescription("小灵桌宠，点一下聊天，长按直接说话");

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
                ui.postDelayed(() -> {
                    if (panelOpen && !busy && !listening) startVoice();
                }, 300);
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
            panel = root.findViewById(R.id.floatPanel);
            msgScroll = root.findViewById(R.id.floatScroll);
            msgList = root.findViewById(R.id.floatMsgList);
            input = root.findViewById(R.id.floatInput);
            btnSend = root.findViewById(R.id.floatSend);
            tvSendIcon = root.findViewById(R.id.floatSendIcon);
            tvStatus = root.findViewById(R.id.tvFloatStatus);
            tvVoice = root.findViewById(R.id.tvFloatVoice);
            tvTitle = root.findViewById(R.id.tvFloatTitle);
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
            if (Build.VERSION.SDK_INT >= 30) {
                // 自己用 WindowInsets 把面板顶到输入法上方，避免部分机型悬浮窗不跟随 IME 缩放
                panelLp.setFitInsetsTypes(0);
                panelLp.setFitInsetsSides(0);
                panelLp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN;
                root.setOnApplyWindowInsetsListener((v, insets) -> {
                    int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
                    int bars = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
                    int bottom = Math.max(ime, bars);
                    v.setPadding(0, 0, 0, Math.max(0, bottom));
                    fitPanelHeight();
                    return insets;
                });
            } else {
                panelLp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN;
            }

            panel.setBackground(new GlassDrawable(panel, dp(28)));
            avatar.setAnimated(true);
            Icons.set(btnExpand, "grid", 0xFFDCE6FF);
            Icons.set(btnClose, "close", 0xFFF3F4FF);
            Icons.set(btnMic, "mic", 0xFFE8EEFF);
            Icons.press(btnExpand);
            Icons.press(btnClose);
            Icons.press(btnMic);
            btnMic.setBackground(circleBg(0x1FFFFFFF, 0x33FFFFFF));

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
                if (listening) stopListening();
                else startVoice();
            });
            btnSend.setOnClickListener(v -> {
                Haptics.tap(this);
                if (busy) cancelGeneration();
                else sendInput();
            });
            input.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {
                }

                @Override
                public void onTextChanged(CharSequence s, int a, int b, int c) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    updateSendButton();
                }
            });
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                    if (!busy) sendInput();
                    return true;
                }
                return false;
            });
            tvVoice.setSingleLine(true);
            tvVoice.setEllipsize(TextUtils.TruncateAt.END);

            root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitPanelHeight());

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
            root.requestApplyInsets();
            root.post(() -> {
                fitPanelHeight();
                if (panelRoot == root) {
                    root.animate().alpha(1f).setDuration(200).start();
                    panel.animate().translationY(0f).setDuration(250)
                            .setInterpolator(new DecelerateInterpolator(2f)).start();
                }
            });

            loadHistory();
            updateSendButton();
            updateStatusIdle();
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
        stopListening();
        if (currentTask != null) {
            currentTask.cancel();
            currentTask = null;
        }
        busy = false;
        stopTyping();
        streamingBubble = null;

        final View closing = panelRoot;
        panelRoot = null;
        closingPanel = closing;
        panelOpen = false;
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(closing.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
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
        input = null;
        btnSend = null;
        tvSendIcon = null;
        tvStatus = null;
        tvVoice = null;
        tvTitle = null;
        btnMic = null;
        btnExpand = null;
        btnClose = null;
        avatar = null;
    }

    private void updateStatusIdle() {
        if (tvStatus == null) return;
        if (listening) {
            tvStatus.setText("正在听你说…");
        } else if (busy) {
            tvStatus.setText("小灵正在回复…");
        } else {
            tvStatus.setText("AI 助手 · 可以直接聊");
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
                addBubble(false, "嗨，我是小灵～ 点下面的麦克风，或者长按悬浮桌宠就能直接说话；也可以打字找我聊。");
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

    private void updateSendButton() {
        if (btnSend == null || tvSendIcon == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        if (busy) {
            g.setColors(new int[]{0xFF7B7398, 0xFF4A4868});
            tvSendIcon.setText("■");
            tvSendIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            btnSend.setAlpha(1f);
        } else {
            g.setColors(new int[]{0xFF9A8CFF, 0xFF4F8CFF});
            tvSendIcon.setText("↑");
            tvSendIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
            boolean has = input != null && input.getText().toString().trim().length() > 0;
            btnSend.setAlpha(has ? 1f : 0.55f);
        }
        btnSend.setBackground(g);
    }

    private void sendInput() {
        if (input == null) return;
        String t = input.getText().toString().trim();
        if (t.isEmpty()) {
            toast("先说点什么吧");
            return;
        }
        sendText(t);
    }

    private void sendText(String raw) {
        if (busy) {
            toast("小灵还在回复，先点 ■ 停止或稍等一下");
            return;
        }
        String t = raw == null ? "" : raw.trim();
        if (t.isEmpty()) return;
        if (listening) stopListening();
        if (input != null) input.setText("");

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
        updateSendButton();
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
                        updateSendButton();
                        updateStatusIdle();
                        scrollBottom(true);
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
                        updateSendButton();
                        updateStatusIdle();
                        scrollBottom(true);
                    }
                });
    }

    private void cancelGeneration() {
        if (currentTask != null) currentTask.cancel();
        currentTask = null;
        busy = false;
        stopTyping();
        if (streamingBubble != null) {
            streamingBubble.setText("已停止生成");
            streamingBubble = null;
        }
        if (avatar != null) avatar.setThinking(false);
        updateSendButton();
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

    // ==================== 悬浮窗内语音输入 ====================

    private void startVoice() {
        if (busy) {
            toast("等小灵说完再说话，或者先点 ■ 停止");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("先允许录音权限，之后就能在桌宠里直接说话");
            closePanel();
            openAiHub(true);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("本机没有可用的语音识别服务");
            return;
        }
        try {
            if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    setVoiceHint("正在听你说…");
                }

                @Override
                public void onBeginningOfSpeech() {
                    setVoiceHint("正在听你说…");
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
                            default:
                                msg = "语音识别失败（" + error + "）";
                                break;
                        }
                        toast(msg);
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    ArrayList<String> res = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = res != null && !res.isEmpty() ? res.get(0) : "";
                    gotResult = true;
                    listening = false;
                    setVoiceUi(false);
                    if (text != null && !text.trim().isEmpty()) {
                        if (input != null) input.setText(text.trim());
                        sendText(text.trim());
                    } else {
                        toast("没听清，再说一次");
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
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
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            listening = true;
            gotResult = false;
            setVoiceUi(true);
            recognizer.startListening(i);
        } catch (Exception e) {
            listening = false;
            setVoiceUi(false);
            toast("语音输入启动失败，稍后再试");
        }
    }

    private void stopListening() {
        boolean was = listening;
        listening = false;
        try {
            if (recognizer != null) recognizer.stopListening();
        } catch (Exception ignored) {
        }
        setVoiceUi(false);
        if (was && panelOpen && !gotResult) toast("已结束语音输入");
    }

    private void destroyRecognizer() {
        listening = false;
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
            if (on) tvVoice.setText("正在听你说… 再点麦克风结束");
        }
        if (avatar != null) {
            avatar.setListening(on);
            if (!on) {
                avatar.setScaleX(1f);
                avatar.setScaleY(1f);
            }
        }
        if (btnMic != null) {
            if (on) {
                Icons.set(btnMic, "mic", 0xFFFFB387);
                btnMic.setBackground(circleBg(0x44FFB387, 0x99FFB387));
            } else {
                Icons.set(btnMic, "mic", 0xFFE8EEFF);
                btnMic.setBackground(circleBg(0x1FFFFFFF, 0x33FFFFFF));
            }
        }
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