package com.xiaoling.pro;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 全新小灵 AI 页面：
 * · 立体光球 + 流动极光 + 液态玻璃卡片/气泡；
 * · 流式回复（逐字出现）、可中途停止、会话记录、长期偏好记忆；
 * · 真能用：云端对话、动作块执行、歌单播放、打开下载/识曲。
 */
public class AiHubActivity extends AppCompatActivity {

    private static final int REQ_VOICE = 9101;
    private static final int REQ_MIC_PERM = 9102;
    public static final String EXTRA_ASK_MIC = "ask_mic";
    private boolean closeAfterMicGrant = false;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private View root, welcomePanel, welcomeScroll;
    private TextView offlineTip;
    private ScrollView chatScroll;
    private LinearLayout msgList, suggestBox, quickRow, composer;
    private EditText etInput;
    private FrameLayout btnSend;
    private TextView tvSend, tvStatus, tvStatusDot;
    private AiPetView headerOrb, heroOrb;
    private AiAuroraView aurora;

    private AiSpeaker speaker;
    private LocalAsr localAsr;
    private LocalAsr.Listener asrListener;
    private boolean listening = false;
    private boolean voiceStopping = false;
    private boolean voiceTurn = false;
    private boolean pendingStartVoice = false;
    private ImageView micBtn;
    private ImageView shotBtn;
    private TextView tvVoiceLive;
    private Runnable micPulse;
    private boolean micPulseUp = false;

    private AlertDialog sheetDialog;
    private View voiceSpeedRow;
    private boolean voiceStarted;
    private String voicePrefix = "";

    private boolean busy = false;
    private AiTask currentTask;
    private TextView typingBubble;
    private Runnable typingRunnable;
    private boolean typing = false;
    private int typingTick = 0;
    private BroadcastReceiver shotReceiver;
    private boolean shotFlowActive = false;
    private TextView shotBubble;
    private String shotPrompt = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_hub);
        edgeToEdge();
        GlassDrawable.BACKDROP = null;
        bind();
        style();
        buildSuggestions();
        buildQuickChips();
        renderMessages();
        updateStatus();
        ui.post(this::askMicIfRequested);
        speaker = new AiSpeaker(this);
        localAsr = LocalAsr.get(this);
        localAsr.prepare();
        registerShotReceiver();
    }

    private void registerShotReceiver() {
        if (shotReceiver != null) return;
        shotReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || isFinishing() || isDestroyed()) return;
                String src = intent.getStringExtra(ScreenShot.EXTRA_SOURCE);
                if (src != null && !ScreenShot.SOURCE_HUB.equals(src)) return;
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

    private void edgeToEdge() {
        try {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } catch (Exception ignored) {
        }
        root = findViewById(R.id.aiRoot);
        final View content = findViewById(R.id.aiContent);
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        final int sb = id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
        content.setPadding(0, sb + dp(2), 0, 0);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            int top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
            int bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            content.setPadding(0, Math.max(top, sb) + dp(2), 0, Math.max(bottom, ime));
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    private void bind() {
        chatScroll = findViewById(R.id.chatScroll);
        msgList = findViewById(R.id.msgList);
        welcomePanel = findViewById(R.id.welcomePanel);
        welcomeScroll = findViewById(R.id.welcomeScroll);
        suggestBox = findViewById(R.id.suggestBox);
        quickRow = findViewById(R.id.quickRow);
        composer = findViewById(R.id.composer);
        etInput = findViewById(R.id.etInput);
        btnSend = findViewById(R.id.btnSend);
        tvSend = findViewById(R.id.tvSend);
        tvStatus = findViewById(R.id.tvStatus);
        tvStatusDot = findViewById(R.id.tvStatusDot);
        offlineTip = (TextView) findViewById(R.id.offlineTip);
        headerOrb = findViewById(R.id.headerOrb);
        heroOrb = findViewById(R.id.heroOrb);
        aurora = findViewById(R.id.aurora);
        micBtn = findViewById(R.id.ivMic);
        shotBtn = findViewById(R.id.ivShot);
        tvVoiceLive = findViewById(R.id.tvVoiceLive);
    }

    private void style() {
        // 顶栏：一整块悬浮深海玻璃，取代原来散落的圆钮
        View header = findViewById(R.id.aiHeader);
        GradientDrawable hb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xD1192D4C, 0xA6102038});
        hb.setCornerRadius(dp(25));
        hb.setStroke(Math.max(1, dp(1)), 0x338FC4FF);
        header.setBackground(hb);
        header.setElevation(dp(4));
        header.setClipToOutline(false);

        glassIcon(findViewById(R.id.ivBack), "back", 0xFFF2F8FF, 19);
        glassIcon(findViewById(R.id.ivHistory), "list", 0xFFF2F8FF, 19);
        glassIcon(findViewById(R.id.ivSettings), "settings", 0xFFF2F8FF, 19);
        Icons.set(micBtn, "mic", 0xFF9FE8FF);
        if (shotBtn != null) Icons.set(shotBtn, "camera", 0xFF9FE8FF);
        styleMicIdle();
        btnSend.setElevation(dp(4));

        View statusRow = findViewById(R.id.statusRow);
        statusRow.setBackground(rounded(0x1C22D3EE, 0x335EEBFF, 11));

        // 欢迎页：大肥鱼身后的冰青色光晕缓慢呼吸
        View halo = findViewById(R.id.heroHalo);
        GradientDrawable haloBg = new GradientDrawable();
        haloBg.setShape(GradientDrawable.OVAL);
        haloBg.setColors(new int[]{0x5522D3EE, 0x1F3B82F6, 0x00000000});
        haloBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        haloBg.setGradientRadius(dp(64));
        halo.setBackground(haloBg);
        halo.setScaleX(0.96f);
        halo.setScaleY(0.96f);
        halo.animate().scaleX(1.04f).scaleY(1.04f)
                .setDuration(1400)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .start();

        headerOrb.setAnimated(false);
        heroOrb.setAnimated(true);

        // 顶部未连接提示条
        offlineTip.setBackground(rounded(0x26FFB86B, 0x66FFB86B, 16));
        offlineTip.setPadding(dp(14), dp(11), dp(14), dp(11));
        offlineTip.setOnClickListener(v -> {
            Haptics.tap(this);
            showAuthDialog();
        });
        offlineTip.setVisibility(View.GONE);

        findViewById(R.id.statusRow).setOnClickListener(v -> showAuthDialog());
        findViewById(R.id.ivBack).setOnClickListener(v -> finish());
        findViewById(R.id.ivHistory).setOnClickListener(v -> {
            Haptics.tap(this);
            showSessions();
        });
        findViewById(R.id.ivSettings).setOnClickListener(v -> {
            Haptics.tap(this);
            showSettings();
        });

        // 输入坞：大圆角深蓝玻璃 + 冰青描边
        GradientDrawable cb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF7162B49, 0xEE0D1C33});
        cb.setCornerRadius(dp(30));
        cb.setStroke(Math.max(1, dp(1)), 0x3D86B8FF);
        composer.setBackground(cb);
        composer.setElevation(dp(8));
        composer.setClipToOutline(false);

        // 语音实时字幕胶囊
        GradientDrawable vb = new GradientDrawable();
        vb.setCornerRadius(dp(19));
        vb.setColors(new int[]{0x3322D3EE, 0x221D4ED8});
        vb.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
        vb.setStroke(Math.max(1, dp(1)), 0x665EEBFF);
        tvVoiceLive.setBackground(vb);
        tvVoiceLive.setPadding(dp(14), dp(9), dp(14), dp(9));
        tvVoiceLive.setElevation(dp(3));

        updateSendButton();
        btnSend.setOnClickListener(v -> {
            Haptics.tap(this);
            if (busy) cancelGeneration();
            else sendInput();
        });
        if (shotBtn != null) {
            shotBtn.setOnClickListener(v -> {
                Haptics.tap(this);
                if (busy) {
                    toast("小灵还在忙，先等这一轮说完或点 ■ 停止");
                    return;
                }
                String typed = etInput.getText().toString().trim();
                if (typed.isEmpty()) typed = "看看我现在的屏幕里是什么";
                beginScreenshotFlow(typed);
            });
        }
        etInput.addTextChangedListener(new TextWatcher() {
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
        etInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN && !event.isShiftPressed();
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                if (!busy) sendInput();
                return true;
            }
            return false;
        });
        micBtn.setOnClickListener(v -> {
            Haptics.tap(this);
            if (listening) {
                // 再点一次麦克风：结束收音并自动发送识别结果
                stopVoice();
                return;
            }
            if (voiceStopping) return;
            if (busy) {
                toast("等小灵说完再说话，或者先点 ■ 停止");
                return;
            }
            startVoice();
        });
    }

    private GradientDrawable micBg(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private void styleMicIdle() {
        if (micBtn == null) return;
        Icons.set(micBtn, "mic", 0xFF9FE8FF);
        if (shotBtn != null) Icons.set(shotBtn, "camera", 0xFF9FE8FF);
        micBtn.setBackground(micBg(0x1C22D3EE, 0x4D5EEBFF));
        micBtn.setAlpha(1f);
    }

    private void styleMicListening() {
        if (micBtn == null) return;
        Icons.set(micBtn, "mic", 0xFF041B2B);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF7CF0FF, 0xFF38BDF8});
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(Math.max(1, dp(1)), 0xFFC7FAFF);
        micBtn.setBackground(g);
        micBtn.setAlpha(1f);
    }

    private void startMicPulse() {
        stopMicPulse();
        micPulseUp = false;
        if (micBtn == null) return;
        micPulse = new Runnable() {
            @Override
            public void run() {
                if (!listening || micBtn == null) return;
                micPulseUp = !micPulseUp;
                float to = micPulseUp ? 1.14f : 1.0f;
                micBtn.animate().scaleX(to).scaleY(to).setDuration(320).start();
                ui.postDelayed(this, 360);
            }
        };
        ui.postDelayed(micPulse, 360);
    }

    private void stopMicPulse() {
        if (micPulse != null) {
            ui.removeCallbacks(micPulse);
            micPulse = null;
        }
        if (micBtn != null) {
            micBtn.animate().cancel();
            micBtn.setScaleX(1f);
            micBtn.setScaleY(1f);
        }
    }

    private void setVoiceLive(String text) {
        if (tvVoiceLive == null) return;
        if (text == null || text.isEmpty()) {
            tvVoiceLive.setVisibility(View.GONE);
        } else {
            tvVoiceLive.setVisibility(View.VISIBLE);
            tvVoiceLive.setText(text);
        }
    }

    private void glassIcon(ImageView iv, String icon, int color, int padDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x1CFFFFFF);
        g.setStroke(Math.max(1, dp(1)), 0x2BFFFFFF);
        iv.setBackground(g);
        iv.setPadding(dp(padDp - 10), dp(padDp - 10), dp(padDp - 10), dp(padDp - 10));
        Icons.set(iv, icon, color);
        Icons.press(iv);
    }

    private int dp(float v) {
        return Icons.dp(this, v);
    }

    // ==================== 会话渲染 ====================

    private void renderMessages() {
        if (busy) return;
        stopTyping();
        typingBubble = null;
        msgList.removeAllViews();
        AiChatStore.Session cur = AiChatStore.current(this);
        for (AiChatStore.Msg m : cur.messages) {
            addBubble(m.role, m.text);
        }
        boolean empty = cur.messages.isEmpty();
        welcomePanel.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (heroOrb != null) heroOrb.setAnimated(empty);
        if (welcomeScroll != null) welcomeScroll.setVisibility(empty ? View.VISIBLE : View.GONE);
        chatScroll.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (!empty) scrollBottom(false);
    }

    /** 添加一个对话气泡；返回气泡 TextView 方便流式更新 */
    private TextView addBubble(String role, String text) {
        boolean user = "user".equals(role);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity((user ? Gravity.END : Gravity.START) | Gravity.BOTTOM);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);
        row.setLayoutParams(rlp);

        if (!user) {
            AiPetView orb = new AiPetView(this);
            orb.setAnimated(false);
            int s = dp(30);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(s, s);
            olp.rightMargin = dp(8);
            olp.bottomMargin = dp(2);
            orb.setBackground(rounded(0x1F5EEBFF, 0x3D7DD3FC, 15));
            orb.setPadding(dp(1), dp(1), dp(1), dp(1));
            row.addView(orb, olp);
        }

        TextView bubble = new TextView(this);
        bubble.setText(text == null ? "" : text);
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        bubble.setLineSpacing(dp(4.5f), 1f);
        bubble.setPadding(dp(15), dp(11), dp(15), dp(12));
        bubble.setTextColor(user ? 0xFFFFFFFF : 0xFFF1F7FF);
        bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.80f));
        bubble.setMinWidth(dp(54));

        float r = dp(21);
        float rs = dp(7);
        if (user) {
            // 自己：冰蓝→宝石蓝渐变，和整个深海界面同一套色系
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF4F8CFF, 0xFF20B8E8});
            g.setCornerRadii(new float[]{r, r, r, r, rs, rs, r, r});
            g.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
            bubble.setBackground(g);
            bubble.setElevation(dp(2));
        } else {
            // 小灵：半透明蓝黑玻璃，带一圈很淡的冰蓝高光
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xF21B3050, 0xEB132541});
            g.setCornerRadii(new float[]{rs, rs, r, r, r, r, r, r});
            g.setStroke(Math.max(1, dp(1)), 0x337CA8FF);
            bubble.setBackground(g);
            bubble.setElevation(dp(1));
        }
        final String copyText = text == null ? "" : text;
        bubble.setOnLongClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("ai", copyText));
                Haptics.click(this);
                toast("已复制");
            } catch (Exception ignored) {
            }
            return true;
        });

        row.addView(bubble);
        msgList.addView(row);
        return bubble;
    }

    private void scrollBottom(boolean smooth) {
        chatScroll.post(() -> {
            if (smooth) chatScroll.smoothScrollTo(0, msgList.getHeight() + dp(400));
            else chatScroll.scrollTo(0, msgList.getHeight() + dp(400));
        });
    }

    // ==================== 发送 / 流式 / 停止 ====================

    private String readClipboardForParse() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return "";
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            String raw = cs == null ? "" : cs.toString();
            if (raw.contains("douyin.com") || raw.contains("iesdouyin.com")) return raw;
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    private void sendInput() {
        String t = etInput.getText().toString().trim();
        if (t.isEmpty()) {
            toast("先说点什么吧");
            return;
        }
        sendText(t);
    }

    private void sendText(String text) {
        if (busy) {
            toast("小灵还在回复，先点 ■ 停止或稍等一下");
            return;
        }
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return;
        Haptics.tap(this);

        // 截图问小灵：说“截图 / 看看我现在屏幕”时，先截当前屏幕再发给 AI 看图回答
        if (ScreenShot.isRequest(t)) {
            beginScreenshotFlow(t);
            return;
        }

        // 抖音解析：明确说“解析抖音链接”时只提取并保存背景音乐，不交给 AI 去识曲/找歌
        if (DouyinBgmSaver.isParseRequest(t)) {
            String link = DouyinParser.firstLink(t);
            if (link == null || link.isEmpty()) link = readClipboardForParse();
            etInput.setText("");
            welcomePanel.setVisibility(View.GONE);
            if (welcomeScroll != null) welcomeScroll.setVisibility(View.GONE);
            chatScroll.setVisibility(View.VISIBLE);
            AiChatStore.append(this, "user", t);
            addBubble("user", t);
            final TextView linkBubble = addBubble("assistant", "");
            scrollBottom(true);
            if (link == null || link.isEmpty()) {
                String tip = "剪贴板里没有找到抖音链接，先复制抖音分享链接再叫我解析";
                linkBubble.setText(tip);
                AiChatStore.append(this, "assistant", tip);
                scrollBottom(true);
                return;
            }
            if (listening) cancelListening();
            if (speaker != null) speaker.stop();
            busy = true;
            updateSendButton();
            final boolean speakResult = voiceTurn || AiSettings.on(this, AiSettings.SPEAK);
            voiceTurn = false;
            DouyinBgmSaver.save(this, t + "\n" + link, new DouyinBgmSaver.Callback() {
                @Override public void onStage(String stage) {
                    if (isFinishing() || isDestroyed()) return;
                    linkBubble.setText("🐳 " + (stage == null ? "" : stage));
                    scrollBottom(true);
                }
                @Override public void onDone(String title, String path) {
                    if (isFinishing() || isDestroyed()) return;
                    String where = path == null || path.trim().isEmpty() ? "在软件下载管理里就能找到" : "位置：" + path;
                    String line = "🐳 背景音乐已保存：《" + title + "》\n" + where;
                    linkBubble.setText(line);
                    AiChatStore.append(AiHubActivity.this, "assistant", line);
                    busy = false;
                    updateSendButton();
                    scrollBottom(true);
                    toast("背景音乐已保存");
                    if (speakResult) speak("背景音乐《" + title + "》已经保存好了");
                }
                @Override public void onError(String msg) {
                    if (isFinishing() || isDestroyed()) return;
                    String line = "⚠ " + (msg == null || msg.isEmpty() ? "没找到背景音乐" : msg);
                    linkBubble.setText(line);
                    AiChatStore.append(AiHubActivity.this, "assistant", line);
                    busy = false;
                    updateSendButton();
                    scrollBottom(true);
                }
            });
            return;
        }

        String convId = AiChatStore.current(this).convId;
        String protocol = AiAgent.buildProtocol(this);
        String recent = convId == null || convId.isEmpty() ? AiAgent.recentForPrompt(this) : "";
        boolean networking = AiSettings.on(this, AiSettings.WEB);

        etInput.setText("");
        welcomePanel.setVisibility(View.GONE);
        if (welcomeScroll != null) welcomeScroll.setVisibility(View.GONE);
        chatScroll.setVisibility(View.VISIBLE);

        AiChatStore.append(this, "user", t);
        addBubble("user", t);
        final TextView placeholder = addBubble("assistant", "");
        typingBubble = placeholder;
        scrollBottom(true);

        if (listening) cancelListening();
        if (speaker != null) speaker.stop();
        voiceStarted = false;
        voicePrefix = "";
        busy = true;
        updateSendButton();
        startTyping();

        currentTask = AiAgent.start(this, t, protocol, convId, recent, networking,
                new AiAgent.Listener() {
                    @Override
                    public void onStatus(String status) {
                        if (!typing || typingBubble == null) return;
                        typingBubble.setText(status);
                        scrollBottom(true);
                    }

                    @Override
                    public void onDelta(String textSoFar) {
                        if (typingBubble == null) return;
                        if (typing) stopTyping();
                        typingBubble.setText(textSoFar);
                        scrollBottom(true);
                        if (shouldSpeakNow() && !voiceStarted) {
                            String first = firstSpokenSentence(textSoFar);
                            if (!first.isEmpty()) {
                                voiceStarted = true;
                                voicePrefix = first;
                                speak(first);
                            }
                        }
                    }

                    @Override
                    public void onDone(String reply, String newConvId) {
                        if (currentTask == null) return;
                        stopTyping();
                        if (newConvId != null && !newConvId.isEmpty()) {
                            AiChatStore.setConvId(AiHubActivity.this, newConvId);
                        }
                        String out = reply == null ? "" : reply.trim();
                        if (out.isEmpty()) out = "好的。";
                        AiChatStore.append(AiHubActivity.this, "assistant", out);
                        if (typingBubble != null) typingBubble.setText(out);
                        typingBubble = null;
                        busy = false;
                        currentTask = null;
                        updateSendButton();
                        scrollBottom(true);
                        boolean shouldSpeak = voiceTurn || AiSettings.on(AiHubActivity.this, AiSettings.SPEAK);
                        voiceTurn = false;
                        if (shouldSpeak) {
                            String cleanedOut = AiSpeaker.displayText(out);
                            if (voiceStarted && cleanedOut.startsWith(voicePrefix)) {
                                String rest = cleanedOut.substring(voicePrefix.length()).trim();
                                if (!rest.isEmpty()) speakQueued(rest);
                            } else {
                                speakQueued(cleanedOut);
                            }
                        }
                        voiceStarted = false;
                        voicePrefix = "";
                    }

                    @Override
                    public void onError(String msg) {
                        if (currentTask == null) return;
                        stopTyping();
                        if (typingBubble != null) typingBubble.setText("⚠ " + msg);
                        typingBubble = null;
                        busy = false;
                        currentTask = null;
                        voiceTurn = false;
                        voiceStarted = false;
                        voicePrefix = "";
                        updateSendButton();
                        scrollBottom(true);
                    }
                });
    }

    // ==================== 截图问小灵 ====================

    private void beginScreenshotFlow(String t) {
        if (busy) {
            toast("小灵还在回复，先点 ■ 停止或稍等一下");
            return;
        }
        String prompt = t == null ? "" : t.trim();
        if (prompt.isEmpty()) prompt = "看看我现在的屏幕里是什么";
        etInput.setText("");
        welcomePanel.setVisibility(View.GONE);
        if (welcomeScroll != null) welcomeScroll.setVisibility(View.GONE);
        chatScroll.setVisibility(View.VISIBLE);
        if (listening) cancelListening();
        if (speaker != null) speaker.stop();
        voiceStarted = false;
        voicePrefix = "";
        AiChatStore.append(this, "user", prompt);
        addBubble("user", prompt);
        final TextView placeholder = addBubble("assistant", "📷 正在截取当前屏幕，系统弹窗点「允许 / 开始录制」就行…");
        shotBubble = placeholder;
        typingBubble = placeholder;
        shotPrompt = prompt;
        shotFlowActive = true;
        busy = true;
        voiceTurn = false;
        updateSendButton();
        scrollBottom(true);
        AiBubbleService.hideOverlaysForShot();
        ScreenShot.launch(this, prompt, ScreenShot.SOURCE_HUB);
    }

    private void onShotReady(String path, String prompt) {
        if (!shotFlowActive) return;
        if (path == null || path.trim().isEmpty()) {
            onShotFailed("截图文件没有生成，请再试一次");
            return;
        }
        AiBubbleService.restoreOverlaysAfterShot();
        shotFlowActive = false;
        final String ask = (prompt == null || prompt.trim().isEmpty()) ? shotPrompt : prompt.trim();
        if (shotBubble != null) shotBubble.setText("🖼 已截好，正在看清楚屏幕内容…");
        scrollBottom(true);
        String convId = AiChatStore.current(this).convId;
        String protocol = AiAgent.buildProtocol(this);
        String recent = convId == null || convId.isEmpty() ? AiAgent.recentForPrompt(this) : "";
        boolean networking = AiSettings.on(this, AiSettings.WEB);
        currentTask = AiAgent.startWithImage(this, ask, path, protocol, convId, recent, networking,
                new AiAgent.Listener() {
                    @Override
                    public void onStatus(String status) {
                        if (shotBubble == null) return;
                        if (typing) stopTyping();
                        shotBubble.setText(status == null ? "正在看图…" : status);
                        scrollBottom(true);
                    }

                    @Override
                    public void onDelta(String textSoFar) {
                        if (shotBubble == null) return;
                        if (typing) stopTyping();
                        shotBubble.setText(textSoFar);
                        scrollBottom(true);
                    }

                    @Override
                    public void onDone(String reply, String newConvId) {
                        if (currentTask == null) return;
                        stopTyping();
                        if (newConvId != null && !newConvId.isEmpty()) {
                            AiChatStore.setConvId(AiHubActivity.this, newConvId);
                        }
                        String out = reply == null ? "" : reply.trim();
                        if (out.isEmpty()) out = "我看过截图啦。";
                        AiChatStore.append(AiHubActivity.this, "assistant", out);
                        if (shotBubble != null) shotBubble.setText(out);
                        shotBubble = null;
                        typingBubble = null;
                        currentTask = null;
                        busy = false;
                        updateSendButton();
                        scrollBottom(true);
                        boolean shouldSpeak = voiceTurn || AiSettings.on(AiHubActivity.this, AiSettings.SPEAK);
                        voiceTurn = false;
                        voiceStarted = false;
                        voicePrefix = "";
                        if (shouldSpeak) speakQueued(out);
                    }

                    @Override
                    public void onError(String msg) {
                        if (currentTask == null) return;
                        stopTyping();
                        if (shotBubble != null) shotBubble.setText("⚠ " + msg);
                        shotBubble = null;
                        typingBubble = null;
                        currentTask = null;
                        busy = false;
                        voiceTurn = false;
                        voiceStarted = false;
                        voicePrefix = "";
                        updateSendButton();
                        scrollBottom(true);
                    }
                });
    }

    private void onShotFailed(String error) {
        if (!shotFlowActive && shotBubble == null) return;
        AiBubbleService.restoreOverlaysAfterShot();
        shotFlowActive = false;
        String msg = error == null || error.trim().isEmpty() ? "截屏没有成功，请再试一次" : error.trim();
        if (shotBubble != null) {
            shotBubble.setText("⚠ " + msg);
            AiChatStore.append(this, "assistant", "⚠ " + msg);
        } else {
            toast(msg);
        }
        shotBubble = null;
        typingBubble = null;
        busy = false;
        voiceTurn = false;
        updateSendButton();
        scrollBottom(true);
    }

    private void cancelGeneration() {
        if (currentTask != null) currentTask.cancel();
        currentTask = null;
        if (shotFlowActive) AiBubbleService.restoreOverlaysAfterShot();
        shotFlowActive = false;
        shotBubble = null;
        if (speaker != null) speaker.stop();
        voiceTurn = false;
        busy = false;
        stopTyping();
        if (typingBubble != null) {
            typingBubble.setText("已停止生成");
            typingBubble = null;
        }
        updateSendButton();
    }

    private void startTyping() {
        stopTyping();
        typing = true;
        typingTick = 0;
        typingRunnable = new Runnable() {
            @Override
            public void run() {
                if (!typing || typingBubble == null) return;
                StringBuilder dots = new StringBuilder();
                int n = (typingTick % 3) + 1;
                for (int i = 0; i < n; i++) dots.append("·");
                typingBubble.setText("正在思考 " + dots);
                typingTick++;
                ui.postDelayed(this, 360);
            }
        };
        if (typingBubble != null) typingBubble.setText("正在思考 ·");
        ui.postDelayed(typingRunnable, 360);
    }

    private void stopTyping() {
        typing = false;
        if (typingRunnable != null) {
            ui.removeCallbacks(typingRunnable);
            typingRunnable = null;
        }
    }

    private void updateSendButton() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setOrientation(GradientDrawable.Orientation.TL_BR);
        if (busy) {
            g.setColors(new int[]{0xFF4A5D7C, 0xFF2B3B55});
            g.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
            tvSend.setText("■");
            tvSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            btnSend.setAlpha(1f);
        } else {
            g.setColors(new int[]{0xFF42D4FF, 0xFF3B82F6});
            g.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
            tvSend.setText("↑");
            tvSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
            boolean has = etInput != null && etInput.getText().toString().trim().length() > 0;
            btnSend.setAlpha(has ? 1f : 0.42f);
        }
        btnSend.setBackground(g);
    }

    // ==================== 欢迎页建议卡 ====================

    private void buildSuggestions() {
        suggestBox.removeAllViews();
        String[][] items = {
                {"music", "放首歌", "说个歌名，让小灵帮你放", "fill", "#5EEBFF"},
                {"list", "生成歌单", "一句话挑 5 首直接播", "playlist", "#7C9EFF"},
                {"spark", "听歌报告", "看看你最近的听歌口味", "report", "#B69CFF"},
                {"star", "今日推荐", "按口味和天气挑 30 首", "daily", "#6EE7B7"}
        };
        LinearLayout row = null;
        for (int i = 0; i < items.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dp(10);
                row.setLayoutParams(rlp);
                suggestBox.addView(row);
            }
            final String key = items[i][3];
            View tile = suggestionTile(items[i][0], items[i][1], items[i][2],
                    Color.parseColor(items[i][4]));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 2 == 0) tlp.rightMargin = dp(5);
            else tlp.leftMargin = dp(5);
            tile.setLayoutParams(tlp);
            tile.setOnClickListener(v -> {
                Haptics.tap(this);
                handleSuggestion(key);
            });
            row.addView(tile);
        }
    }

    private View suggestionTile(String icon, String title, String desc, int accent) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(12), dp(12), dp(12), dp(12));
        tile.setMinimumHeight(dp(96));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xEB1A3050, 0xDC12243F});
        bg.setCornerRadius(dp(22));
        bg.setStroke(Math.max(1, dp(1)), 0x2E7CA8FF);
        tile.setBackground(bg);
        tile.setElevation(dp(2));
        tile.setClickable(true);
        Icons.press(tile);

        // 图标放进带同色柔光的小圆角方块里，不再是孤零零一个线稿
        ImageView iv = new ImageView(this);
        Icons.set(iv, icon, accent);
        int rgb = accent & 0x00FFFFFF;
        GradientDrawable ibg = new GradientDrawable();
        ibg.setCornerRadius(dp(11));
        ibg.setColor(0x26000000 | rgb);
        ibg.setStroke(Math.max(1, dp(1)), 0x4D000000 | rgb);
        iv.setBackground(ibg);
        iv.setPadding(dp(6), dp(6), dp(6), dp(6));
        tile.addView(iv, new LinearLayout.LayoutParams(dp(32), dp(32)));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        t.setTextColor(0xFFF7FAFF);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        t.setLayoutParams(tlp);
        tile.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        d.setTextColor(0xA6BDD2EC);
        d.setLineSpacing(dp(1.5f), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(3);
        d.setLayoutParams(dlp);
        tile.addView(d);
        return tile;
    }

    private void handleSuggestion(String key) {
        switch (key) {
            case "fill":
                etInput.setText("放一首 ");
                etInput.setSelection(etInput.getText().length());
                etInput.requestFocus();
                showKeyboard();
                break;
            case "playlist":
                sendText("给我生成一个适合现在听的歌单，5首左右，直接播放");
                break;
            case "report":
                sendText("根据我的最近听歌记录，说说我的听歌口味，并推荐3首歌");
                break;
            case "daily":
                sendText("按我的听歌口味和现在的天气，给我推荐 5 首歌并直接播放");
                break;
            default:
                break;
        }
    }

    private void buildQuickChips() {
        quickRow.removeAllViews();
        String[][] chips = {
                {"暂停 / 继续", "暂停或继续"},
                {"下一首", "下一首"},
                {"生成歌单", "给我生成一个适合现在听的歌单，5首左右，直接播放"},
                {"听歌报告", "根据我的最近听歌记录，说说我的听歌口味，并推荐3首歌"},
                {"截图问小灵", "看看我现在的屏幕里是什么"},
                {"下载管理", "open:downloads"},
                {"AI 记忆", "open:memory"}
        };
        for (String[] c : chips) {
            TextView chip = new TextView(this);
            chip.setText(c[0]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
            chip.setTextColor(0xFFD8E8FF);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setCornerRadius(dp(18));
            chipBg.setColor(0x1AFFFFFF);
            chipBg.setStroke(Math.max(1, dp(1)), 0x2EFFFFFF);
            chip.setBackground(chipBg);
            chip.setElevation(dp(1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                Haptics.tap(this);
                if ("open:downloads".equals(c[1])) {
                    startActivity(new Intent(this, DownloadsActivity.class));
                } else if ("open:memory".equals(c[1])) {
                    showMemoryDialog();
                } else {
                    sendText(c[1]);
                }
            });
            Icons.press(chip);
            quickRow.addView(chip);
        }
    }

    // ==================== 通用小组件 ====================

    private GradientDrawable rounded(int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(radiusDp));
        g.setColor(fill);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private TextView actionPill(String label) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        t.setTextColor(0xFFFFE2C8);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setBackground(rounded(0x1FFFFFFF, 0x55FFB387, 16));
        t.setClickable(true);
        Icons.press(t);
        return t;
    }

    private TextView sectionTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        t.setTextColor(0x80FFFFFF);
        t.setLetterSpacing(0.08f);
        t.setPadding(0, dp(14), 0, dp(8));
        return t;
    }

    private void showKeyboard() {
        try {
            etInput.postDelayed(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(etInput, InputMethodManager.SHOW_IMPLICIT);
            }, 120);
        } catch (Exception ignored) {
        }
    }

    private void dismissSheet() {
        if (sheetDialog != null) {
            try {
                if (sheetDialog.isShowing()) sheetDialog.dismiss();
            } catch (Exception ignored) {
            }
            sheetDialog = null;
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ==================== Token / 连接 ====================

    private void updateStatus() {
        AiAuth.State st = AiAuth.state(this);
        tvStatus.setText(st.label);
        tvStatusDot.setTextColor(st.connected ? 0xFF5EEBFF : 0xFFFFC16B);
        if (st.connected) {
            offlineTip.setVisibility(View.GONE);
        } else {
            offlineTip.setVisibility(View.VISIBLE);
            String d = st.detail == null || st.detail.isEmpty() ? "" : st.detail + " · ";
            offlineTip.setText("未连接 AI 大脑 · 点这里" + d + "连接 token");
        }
    }

    private void resetConvForAuthChange() {
        AiChatStore.setConvId(this, "");
    }

    private void showAuthDialog() {
        AiAuth.State st = AiAuth.state(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));

        TextView cur = new TextView(this);
        cur.setText(st.label);
        cur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        cur.setTextColor(st.connected ? 0xFF7CF7D4 : 0xFFFFB387);
        cur.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(cur);

        TextView detail = new TextView(this);
        String dt = st.detail == null ? "" : st.detail;
        detail.setText(dt + "\n共享 token 由官网配置下发；也可以粘贴自己的 token，只保存在本机，不会上传到别处。");
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        detail.setTextColor(0x99F3F4FF);
        detail.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(5);
        detail.setLayoutParams(dlp);
        box.addView(detail);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(12);
        btnRow.setLayoutParams(blp);

        boolean hasCustom = !AiAuth.customToken(this).isEmpty();
        TextView custom = actionPill(AiAuth.usingCustom(this) ? "更换 / 清除自己的 token"
                : (hasCustom ? "使用自己的 token" : "粘贴自己的 token"));
        LinearLayout.LayoutParams cpl = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cpl.rightMargin = dp(6);
        custom.setLayoutParams(cpl);
        custom.setOnClickListener(v -> {
            Haptics.tap(this);
            dismissSheet();
            promptCustomToken();
        });
        btnRow.addView(custom);

        TextView refresh = actionPill("刷新共享配置");
        LinearLayout.LayoutParams rpl = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rpl.leftMargin = dp(6);
        refresh.setLayoutParams(rpl);
        refresh.setOnClickListener(v -> {
            Haptics.tap(this);
            RemoteConfig.refreshNow(this);
            toast("正在从官网刷新…");
            ui.postDelayed(() -> {
                updateStatus();
                if (isFinishing() || isDestroyed()) return;
                dismissSheet();
                showAuthDialog();
            }, 1300);
        });
        btnRow.addView(refresh);
        box.addView(btnRow);

        box.addView(sectionTitle("共享 token"));
        List<RemoteConfig.TokenInfo> all = AiAuth.tokens(this);
        if (all.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("暂时没拿到共享 token。可以点「刷新共享配置」，或粘贴自己的 token。");
            none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            none.setTextColor(0x99FFFFFF);
            none.setLineSpacing(dp(3), 1f);
            box.addView(none);
        } else {
            RemoteConfig.TokenInfo sel = AiAuth.selected(this);
            for (RemoteConfig.TokenInfo t : all) {
                final RemoteConfig.TokenInfo tk = t;
                boolean active = !AiAuth.usingCustom(this) && sel != null && t.name.equals(sel.name);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(13), dp(11), dp(13), dp(11));
                row.setBackground(rounded(active ? 0x26FFFFFF : 0x12FFFFFF,
                        active ? 0x77FFB387 : 0, 16));
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = dp(8);
                row.setLayoutParams(rowLp);

                TextView name = new TextView(this);
                name.setText((t.name == null || t.name.isEmpty() ? "未命名" : t.name)
                        + (active ? " · 当前" : ""));
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                name.setTextColor(active ? 0xFFFFD9B8 : 0xFFF7F3FF);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(name);

                TextView meta = new TextView(this);
                String lock = t.pwd && t.token.isEmpty()
                        ? "有密码 · 点击输入访问密码解锁"
                        : "无密码 · 点击直接连接";
                meta.setText(lock);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                meta.setTextColor(0x99FFFFFF);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = dp(4);
                meta.setLayoutParams(mlp);
                row.addView(meta);

                row.setClickable(true);
                row.setOnClickListener(v -> {
                    Haptics.tap(this);
                    if (tk.pwd && tk.token.isEmpty()) {
                        promptUnlock(tk);
                    } else {
                        AiAuth.select(this, tk);
                        resetConvForAuthChange();
                        dismissSheet();
                        updateStatus();
                        toast("已连接：" + (tk.name == null || tk.name.isEmpty() ? "共享 token" : tk.name));
                    }
                });
                box.addView(row);
            }
        }

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle("连接 AI")
                .setView(sv)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        sheetDialog = dlg;
    }

    private void promptUnlock(final RemoteConfig.TokenInfo t) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        TextView tip = new TextView(this);
        tip.setText("输入这条共享 token 的访问密码。解锁后的 token 只保存在本机私有空间。");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tip.setTextColor(0x99F3F4FF);
        tip.setLineSpacing(dp(3), 1f);
        box.addView(tip);
        final EditText pwd = new EditText(this);
        pwd.setHint("访问密码");
        pwd.setSingleLine(true);
        pwd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        pwd.setTextColor(0xFFF7F5FF);
        pwd.setHintTextColor(0x66FFFFFF);
        pwd.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(8);
        pwd.setLayoutParams(plp);
        box.addView(pwd);

        final AlertDialog dlg = new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle(t.name == null || t.name.isEmpty() ? "解锁共享 token" : t.name)
                .setView(box)
                .setPositiveButton("解锁并连接", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String p = pwd.getText().toString();
                    if (p.trim().isEmpty()) {
                        pwd.setError("先输入访问密码");
                        return;
                    }
                    String token = AiAuth.unlock(AiHubActivity.this, t, p);
                    if (token.isEmpty()) {
                        pwd.setError("密码不对，或解密结果不是有效 token");
                        toast("密码错误，解密失败");
                    } else {
                        resetConvForAuthChange();
                        dlg.dismiss();
                        dismissSheet();
                        updateStatus();
                        toast("已解锁并连接");
                    }
                }));
        dlg.show();
    }

    private void promptCustomToken() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        TextView tip = new TextView(this);
        tip.setText("粘贴你自己的 ChatGLM 对话 token，只保存在本机，不需要访问密码。");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tip.setTextColor(0x99F3F4FF);
        tip.setLineSpacing(dp(3), 1f);
        box.addView(tip);
        final EditText input = new EditText(this);
        input.setHint("粘贴 token");
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        input.setTextColor(0xFFF7F5FF);
        input.setHintTextColor(0x66FFFFFF);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(3);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(8);
        input.setLayoutParams(ilp);
        box.addView(input);

        AlertDialog.Builder b = new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle(AiAuth.usingCustom(this) ? "更换自己的 token" : "使用自己的 token")
                .setView(box)
                .setPositiveButton("保存并连接", null)
                .setNegativeButton("取消", null);
        if (!AiAuth.customToken(this).isEmpty()) {
            b.setNeutralButton("清除自己的 token", (d, w) -> {
                AiAuth.clearCustom(this);
                resetConvForAuthChange();
                updateStatus();
                toast("已清除自己的 token");
            });
        }
        final AlertDialog dlg = b.create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String raw = input.getText().toString().trim();
                    if (raw.isEmpty()) {
                        input.setError("先粘贴 token");
                        return;
                    }
                    if (!AiAuth.useCustom(AiHubActivity.this, raw)) {
                        input.setError("格式不对：至少 20 位可见字符，不能有空格或中文");
                        toast("token 格式不对");
                        return;
                    }
                    resetConvForAuthChange();
                    dlg.dismiss();
                    updateStatus();
                    toast("已连接自定义 token");
                }));
        dlg.show();
    }

    // ==================== 设置 ====================

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(4), dp(18), dp(8));

        box.addView(settingSwitchRow("联网搜索", "回答天气、新闻等实时问题时联网检索",
                AiSettings.WEB));
        box.addView(settingSwitchRow("读取播放上下文", "让 AI 知道你正在听什么、最近喜欢什么",
                AiSettings.CONTEXT));
        box.addView(settingSwitchRow("朗读回复", "用夏茉参考神经女声朗读回复（自然真人感；不通时自动切备用女声，不哑火）",
                AiSettings.SPEAK));
        voiceSpeedRow = settingLinkRow("朗读语速", voiceSpeedDesc(), this::cycleVoiceSpeed);
        box.addView(voiceSpeedRow);
        box.addView(settingLinkRow("原声音色克隆", voiceCloneDesc(), this::showCloneKeyDialog));
        box.addView(settingSwitchRow("可爱大肥鱼桌宠", "默认自动开启，内置高准确度语音识别：点一下直接说话、停顿自动发送，再点一下/按住松开发送；官方高清立绘，拖动会做出被拎起、撒娇、Q弹落地动作，不打开聊天窗、不打开输入法",
                AiSettings.BUBBLE));
        box.addView(settingLinkRow("桌宠大小", "当前：" + AiBubbleService.sizeName(this) + "（点击循环 小 / 中 / 大）",
                () -> {
                    AiBubbleService.cycleSizeStatic(this);
                    toast("桌宠大小：" + AiBubbleService.sizeName(this));
                }));
        box.addView(settingPetHideRow());
        box.addView(settingLinkRow("音量键显隐桌宠",
                "点这里去系统无障碍开启「小灵音量键控制」后，任意界面按音量上 / 下键即可隐藏或唤回桌宠（不开启不影响其他功能）",
                () -> {
                    try {
                        Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        toast("在「已下载的应用 / 已安装的服务」里找到「小灵音量键控制」并打开");
                        startActivity(i);
                    } catch (Exception e) {
                        toast("无法打开无障碍设置，请手动到系统设置里开启");
                    }
                }));

        View div = new View(this);
        div.setBackgroundColor(0x1AFFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.6f)));
        divLp.topMargin = dp(6);
        divLp.bottomMargin = dp(6);
        div.setLayoutParams(divLp);
        box.addView(div);

        int noteCount = AiChatStore.memories(this).size();
        int musicCount = AiMemory.list(this).size();
        box.addView(settingLinkRow("记忆与偏好",
                noteCount + " 条长期偏好 · " + musicCount + " 条本机听歌记忆", () -> {
                    dismissSheet();
                    showMemoryDialog();
                }));
        box.addView(settingLinkRow("AI 连接",
                AiAuth.state(this).label + " · 解锁共享 token 或粘贴自己的 token", () -> {
                    dismissSheet();
                    showAuthDialog();
                }));

        TextView foot = new TextView(this);
        foot.setText("所有对话和操作统一交给云端 AI 理解后执行，需要先连接 token。");
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        foot.setTextColor(0x66FFFFFF);
        foot.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(12);
        foot.setLayoutParams(flp);
        box.addView(foot);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle("AI 设置")
                .setView(sv)
                .setNegativeButton("完成", null)
                .create();
        dlg.show();
        sheetDialog = dlg;
    }

    private String voiceCloneDesc() {
        if (VoiceCloneTts.hasKey(this)) {
            return "已接入克隆服务 · 用你给的夏茉原声逐句复刻（点这里换密钥）";
        }
        return "公共克隆链路已开启 · 按夏茉原声逐句合成，无需密钥；失败自动回退神经女声";
    }

    /** 语音克隆密钥：填一次就永久生效，所有朗读都走克隆音色。 */
    private void showCloneKeyDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        TextView tip = new TextView(this);
        tip.setText("默认走公共克隆链路：内置夏茉参考样本，无需密钥逐句合成；公共演示空间可能休眠或限流，合成失败会自动回退神经女声。"
                + "这里可粘贴专属克隆服务（MiMo 开放平台）API Key 做备用链路。");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tip.setTextColor(0xB3FFFFFF);
        tip.setLineSpacing(dp(4), 1f);
        box.addView(tip);

        EditText input = new EditText(this);
        input.setHint("粘贴 API Key");
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0x66FFFFFF);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        input.setSingleLine(true);
        input.setText(VoiceCloneTts.usingOwnKey(this)
                ? getSharedPreferences("xl_tts", MODE_PRIVATE).getString("mimo_key", "") : "");
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(10);
        input.setLayoutParams(ilp);
        box.addView(input);

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle("原声音色克隆")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String k = input.getText() == null ? "" : input.getText().toString().trim();
                    VoiceCloneTts.setKey(this, k);
                    toast(k.isEmpty() ? "已清空克隆密钥，回到神经女声" : "已保存，下一句就用克隆音色");
                    if (speaker != null) speaker.stop();
                })
                .setNeutralButton("测试一句", (d, w) -> {
                    String k = input.getText() == null ? "" : input.getText().toString().trim();
                    VoiceCloneTts.setKey(this, k);
                    testCloneVoice();
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
    }

    /** 现场合成一句并播放，直接听克隆像不像，不用等对话。 */
    private void testCloneVoice() {
        if (!VoiceCloneTts.hasKey(this)) {
            toast("先粘贴 API Key");
            return;
        }
        toast("正在用你的原声合成，几秒后出声…");
        new Thread(() -> {
            File f = VoiceCloneTts.synthesize(this, "这句话是用你给我的原声说的，听得出来吗？",
                    "像朋友聊天一样自然，带一点笑意，句尾轻轻收住。", AiSettings.voiceSpeed(this));
            runOnUiThread(() -> {
                if (f == null) {
                    toast("克隆没成功：检查密钥、网络，或额度是否用完");
                    return;
                }
                try {
                    MediaPlayer mp = new MediaPlayer();
                    mp.setDataSource(f.getAbsolutePath());
                    mp.prepare();
                    mp.start();
                } catch (Exception e) {
                    toast("音频播放失败，再试一次");
                }
            });
        }, "clone-test").start();
    }

    private View settingPetHideRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.rightMargin = dp(10);
        col.setLayoutParams(clp);

        TextView t = new TextView(this);
        t.setText("隐藏桌宠");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        t.setTextColor(0xFFF7F3FF);
        col.addView(t);

        TextView d = new TextView(this);
        d.setText(AiBubbleService.isPetHidden(this)
                ? "已隐藏：桌宠不占屏幕、后台停动画；打开开关或说「显示桌宠」即可唤回"
                : "关闭后桌宠从屏幕隐藏；唤回方式：打开这个开关，或对小灵说「显示桌宠」");
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        d.setTextColor(0x99FFFFFF);
        d.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(3);
        d.setLayoutParams(dlp);
        col.addView(d);
        row.addView(col);

        final Switch sw = new Switch(this);
        sw.setChecked(AiBubbleService.isPetHidden(this));
        try {
            sw.setThumbTintList(ColorStateList.valueOf(0xFFFFB387));
            sw.setTrackTintList(ColorStateList.valueOf(0x55FFFFFF));
        } catch (Exception ignored) {
        }
        sw.setOnCheckedChangeListener((b, checked) -> {
            Haptics.tap(this);
            AiBubbleService.requestPetHidden(this, checked);
            toast(checked ? "桌宠已隐藏" : "桌宠重新出现");
        });
        row.addView(sw);
        row.setClickable(true);
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private String voiceSpeedDesc() {
        int v = AiSettings.voiceSpeed(this);
        String name = v < 0 ? "慢" : (v > 0 ? "快" : "标准");
        return "当前：" + name + "（点击切换 慢 / 标准 / 快）";
    }

    private void cycleVoiceSpeed() {
        int v = AiSettings.voiceSpeed(this);
        int n = v == 0 ? -15 : (v == -15 ? 15 : 0);
        AiSettings.setVoiceSpeed(this, n);
        toast("朗读语速：" + (n < 0 ? "慢" : (n > 0 ? "快" : "标准")));
        if (voiceSpeedRow != null) {
            try {
                ViewGroup row = (ViewGroup) voiceSpeedRow;
                LinearLayout col = (LinearLayout) row.getChildAt(0);
                TextView d = col == null ? null : (TextView) col.getChildAt(1);
                if (d != null) d.setText(voiceSpeedDesc());
            } catch (Exception ignored) {
            }
        }
    }

    private View settingSwitchRow(String title, String desc, String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.rightMargin = dp(10);
        col.setLayoutParams(clp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        t.setTextColor(0xFFF7F3FF);
        col.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        d.setTextColor(0x99FFFFFF);
        d.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(3);
        d.setLayoutParams(dlp);
        col.addView(d);
        row.addView(col);

        final Switch sw = new Switch(this);
        sw.setChecked(AiSettings.on(this, key));
        try {
            sw.setThumbTintList(ColorStateList.valueOf(0xFFFFB387));
            sw.setTrackTintList(ColorStateList.valueOf(0x55FFFFFF));
        } catch (Exception ignored) {
        }
        sw.setOnCheckedChangeListener((b, checked) -> {
            Haptics.tap(this);
            if (AiSettings.BUBBLE.equals(key)) {
                if (checked) {
                    if (!Settings.canDrawOverlays(this)) {
                        AiSettings.set(this, key, true);
                        toast("请先授予悬浮窗权限，回来会自动开启");
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) {
                            AiSettings.set(this, key, false);
                            sw.setChecked(false);
                        }
                        return;
                    }
                    try {
                        startService(new Intent(this, AiBubbleService.class));
                    } catch (Exception ignored) {
                    }
                    AiSettings.set(this, key, true);
                    toast("全息悬浮球已开启");
                } else {
                    try {
                        stopService(new Intent(this, AiBubbleService.class));
                    } catch (Exception ignored) {
                    }
                    AiSettings.set(this, key, false);
                    toast("全息悬浮球已关闭");
                }
            } else {
                AiSettings.set(this, key, checked);
                if (AiSettings.SPEAK.equals(key) && checked) toast("回复会自动朗读");
            }
        });
        row.addView(sw);
        row.setClickable(true);
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private View settingLinkRow(String title, String desc, Runnable click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        col.setLayoutParams(clp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        t.setTextColor(0xFFF7F3FF);
        col.addView(t);
        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        d.setTextColor(0x99FFFFFF);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(3);
        d.setLayoutParams(dlp);
        col.addView(d);
        row.addView(col);
        TextView go = new TextView(this);
        go.setText("›");
        go.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        go.setTextColor(0x99FFFFFF);
        row.addView(go);
        row.setClickable(true);
        Icons.press(row);
        row.setOnClickListener(v -> {
            Haptics.tap(this);
            click.run();
        });
        return row;
    }

    // ==================== 记忆 ====================

    private void showMemoryDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(4), dp(18), dp(8));

        box.addView(sectionTitle("它记住的长期偏好"));
        List<String> notes = AiChatStore.memories(this);
        if (notes.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("还没有偏好记忆。聊天时明确说「记住我喜欢…」或「以后别推荐…」，小灵就会记住。");
            none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            none.setTextColor(0x99FFFFFF);
            none.setLineSpacing(dp(3), 1f);
            box.addView(none);
        } else {
            for (final String note : notes) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(7), 0, dp(7));
                TextView t = new TextView(this);
                t.setText("• " + note);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                t.setTextColor(0xFFF3F1FF);
                t.setLineSpacing(dp(2), 1f);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                t.setLayoutParams(tlp);
                row.addView(t);
                TextView del = new TextView(this);
                del.setText("删除");
                del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                del.setTextColor(0xFFFFA693);
                del.setPadding(dp(10), dp(4), 0, dp(4));
                del.setOnClickListener(v -> {
                    Haptics.tap(this);
                    AiChatStore.removeMemory(this, note);
                    dismissSheet();
                    showMemoryDialog();
                });
                row.addView(del);
                box.addView(row);
            }
            TextView clear = actionPill("清空长期偏好");
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(8);
            clear.setLayoutParams(clp);
            clear.setOnClickListener(v -> {
                Haptics.tap(this);
                AiChatStore.clearMemories(this);
                toast("已清空长期偏好");
                dismissSheet();
                showMemoryDialog();
            });
            box.addView(clear);
        }

        box.addView(sectionTitle("本机听歌记忆"));
        List<String[]> mems = AiMemory.list(this);
        if (mems.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("还没有听歌记录。放几首歌、收藏几首，小灵就能更懂你的口味。");
            none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            none.setTextColor(0x99FFFFFF);
            none.setLineSpacing(dp(3), 1f);
            box.addView(none);
        } else {
            int n = Math.min(12, mems.size());
            for (int i = 0; i < n; i++) {
                String[] m = mems.get(i);
                TextView t = new TextView(this);
                t.setText("· [" + m[0] + "] " + m[1] + (m[2] == null || m[2].isEmpty() ? "" : " - " + m[2]));
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                t.setTextColor(0xCCF3F1FF);
                t.setPadding(0, dp(5), 0, dp(5));
                t.setSingleLine(true);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                box.addView(t);
            }
            if (mems.size() > n) {
                TextView more = new TextView(this);
                more.setText("还有 " + (mems.size() - n) + " 条…");
                more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                more.setTextColor(0x66FFFFFF);
                box.addView(more);
            }
            TextView clear = actionPill("清空本机听歌记忆");
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(8);
            clear.setLayoutParams(clp);
            clear.setOnClickListener(v -> {
                Haptics.tap(this);
                new AlertDialog.Builder(AiHubActivity.this, R.style.GlassDialog)
                        .setTitle("清空听歌记忆")
                        .setMessage("会清空小灵的听歌记忆列表，不影响你的收藏和播放记录。")
                        .setPositiveButton("清空", (d, w) -> {
                            AiMemory.clear(AiHubActivity.this);
                            toast("已清空听歌记忆");
                            dismissSheet();
                            showMemoryDialog();
                        })
                        .setNegativeButton("取消", null)
                        .show();
            });
            box.addView(clear);
        }

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle("AI 记忆")
                .setView(sv)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        sheetDialog = dlg;
    }

    // ==================== 会话记录 ====================

    private void showSessions() {
        if (busy) {
            toast("等小灵说完这一句再切换会话");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(4), dp(18), dp(8));

        TextView newBtn = actionPill("＋ 新建会话");
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.bottomMargin = dp(10);
        newBtn.setLayoutParams(nlp);
        newBtn.setOnClickListener(v -> {
            Haptics.tap(this);
            AiChatStore.newSession(this);
            dismissSheet();
            renderMessages();
            toast("已新建会话");
        });
        box.addView(newBtn);

        List<AiChatStore.Session> list = AiChatStore.list(this);
        String curId = AiChatStore.currentId(this);
        if (list.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("还没有会话");
            none.setTextColor(0x99FFFFFF);
            none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            box.addView(none);
        } else {
            for (final AiChatStore.Session s : list) {
                boolean active = s.id.equals(curId);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(13), dp(11), dp(8), dp(11));
                row.setBackground(rounded(active ? 0x26FFFFFF : 0x10FFFFFF,
                        active ? 0x77FFB387 : 0, 16));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                row.setLayoutParams(rlp);

                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                col.setLayoutParams(clp);

                TextView title = new TextView(this);
                title.setText((s.title == null || s.title.isEmpty() ? "新会话" : s.title)
                        + (active ? " · 当前" : ""));
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                title.setTextColor(active ? 0xFFFFD9B8 : 0xFFF7F3FF);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(title);

                TextView meta = new TextView(this);
                String when = s.updated > 0 ? " · " + AiChatStore.formatTime(s.updated) : "";
                meta.setText(s.count + " 条消息" + when);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                meta.setTextColor(0x80FFFFFF);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = dp(3);
                meta.setLayoutParams(mlp);
                col.addView(meta);

                if (s.preview != null && !s.preview.isEmpty()) {
                    TextView pv = new TextView(this);
                    pv.setText(s.preview);
                    pv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    pv.setTextColor(0x99E8ECFF);
                    pv.setSingleLine(true);
                    pv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    plp.topMargin = dp(3);
                    pv.setLayoutParams(plp);
                    col.addView(pv);
                }
                row.addView(col);

                ImageView del = new ImageView(this);
                del.setPadding(dp(8), dp(8), dp(8), dp(8));
                Icons.set(del, "trash", 0x99FFA693);
                del.setOnClickListener(v -> confirmDeleteSession(s));
                Icons.press(del);
                row.addView(del, new LinearLayout.LayoutParams(dp(36), dp(36)));

                row.setClickable(true);
                row.setOnClickListener(v -> {
                    Haptics.tap(this);
                    AiChatStore.switchTo(this, s.id);
                    dismissSheet();
                    renderMessages();
                });
                box.addView(row);
            }
        }

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(box);
        AlertDialog dlg = new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle("会话记录")
                .setView(sv)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        sheetDialog = dlg;
    }

    private void confirmDeleteSession(final AiChatStore.Session s) {
        new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle("删除会话")
                .setMessage("删除「" + (s.title == null || s.title.isEmpty() ? "新会话" : s.title) + "」的本机记录？")
                .setPositiveButton("删除", (d, w) -> {
                    AiChatStore.delete(this, s.id);
                    dismissSheet();
                    renderMessages();
                    showSessions();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== 语音 / 朗读 / 生命周期 ====================

    private void askMicIfRequested() {
        Intent it = getIntent();
        if (it == null || !it.getBooleanExtra(EXTRA_ASK_MIC, false)) return;
        closeAfterMicGrant = true;
        it.removeExtra(EXTRA_ASK_MIC);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM);
        } else {
            finish();
        }
    }

    private void hideKeyboard() {
        try {
            if (etInput != null) etInput.clearFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            View cur = getCurrentFocus();
            if (imm != null && cur != null) {
                imm.hideSoftInputFromWindow(cur.getWindowToken(), 0);
            } else if (imm != null && etInput != null && etInput.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(etInput.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    private void finishVoiceUi() {
        listening = false;
        stopMicPulse();
        styleMicIdle();
        if (etInput != null) etInput.setHint("问小灵，或者说「放一首…」");
    }

    private void startVoice() {
        if (listening || voiceStopping) return;
        if (busy) {
            toast("等小灵说完再说话，或者先点 ■ 停止");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStartVoice = true;
            closeAfterMicGrant = false;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM);
            return;
        }
        hideKeyboard();
        localAsr = LocalAsr.get(this);
        asrListener = new LocalAsr.Listener() {
            @Override
            public void onLoading(boolean loading) {
                if (listening && loading) setVoiceLive("正在准备语音…");
            }

            @Override
            public void onReady() {
                if (listening || voiceStopping) setVoiceLive("我在听，请说…");
            }

            @Override
            public void onPartial(String text) {
                if (!(listening || voiceStopping)) return;
                if (text == null || text.trim().isEmpty()) return;
                String p = text.trim();
                setVoiceLive("正在听：" + p);
                if (etInput != null) {
                    etInput.setText(p);
                    etInput.setSelection(p.length());
                }
            }

            @Override
            public void onFinal(String text) {
                String t = text == null ? "" : text.trim();
                finishVoiceUi();
                setVoiceLive(null);
                voiceStopping = false;
                if (!t.isEmpty()) {
                    if (etInput != null) etInput.setText(t);
                    voiceTurn = true;
                    sendText(t);
                } else {
                    voiceTurn = false;
                    toast("没听清，再说一次");
                }
            }

            @Override
            public void onError(String message) {
                boolean was = listening || voiceStopping;
                finishVoiceUi();
                setVoiceLive(null);
                voiceStopping = false;
                voiceTurn = false;
                if (was) {
                    if (etInput != null) etInput.setText("");
                    String msg = message == null || message.trim().isEmpty() ? "没听清，再说一次" : message.trim();
                    toast(msg);
                }
            }

            @Override
            public void onLevel(float lvl) {
                if (!(listening || voiceStopping) || micBtn == null) return;
                if (micPulseUp) return;
                float amp = Math.max(0f, Math.min(0.10f, lvl * 0.10f));
                micBtn.setScaleX(1.02f + amp);
                micBtn.setScaleY(1.02f + amp);
            }
        };
        try {
            voiceTurn = false;
            voiceStopping = false;
            listening = true;
            if (speaker != null) speaker.stop();
            styleMicListening();
            startMicPulse();
            setVoiceLive("正在准备语音…");
            if (etInput != null) etInput.setHint("正在听你说…");
            localAsr.start(asrListener, true);
        } catch (Exception e) {
            finishVoiceUi();
            setVoiceLive(null);
            voiceStopping = false;
            toast("语音输入启动失败，稍后再试");
        }
    }

    /** 第二次点麦克风：提前停止收音，语音服务会立刻出最终结果并自动发送。 */
    private void stopVoice() {
        if (!listening) return;
        listening = false;
        voiceStopping = true;
        stopMicPulse();
        styleMicIdle();
        hideKeyboard();
        try {
            if (localAsr != null) localAsr.stop();
        } catch (Exception ignored) {
        }
        setVoiceLive("正在识别…");
    }

    private void cancelListening() {
        boolean had = listening || voiceStopping || (localAsr != null && localAsr.isListening());
        listening = false;
        voiceStopping = false;
        if (had) {
            try {
                if (localAsr != null) localAsr.cancel();
            } catch (Exception ignored) {
            }
        }
        stopMicPulse();
        styleMicIdle();
        setVoiceLive(null);
        if (etInput != null) etInput.setHint("问小灵，或者说「放一首…」");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC_PERM) return;
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            closeAfterMicGrant = false;
            pendingStartVoice = false;
            toast("没有麦克风权限，无法语音输入");
            return;
        }
        if (closeAfterMicGrant) {
            closeAfterMicGrant = false;
            pendingStartVoice = false;
            toast("麦克风已授权，回到桌宠点一下就能直接说话");
            finish();
            return;
        }
        if (pendingStartVoice) {
            pendingStartVoice = false;
            startVoice();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_ASK_MIC, false)) {
            ui.post(this::askMicIfRequested);
        }
    }

    private boolean shouldSpeakNow() {
        return voiceTurn || AiSettings.on(this, AiSettings.SPEAK);
    }

    private String firstSpokenSentence(String raw) {
        String text = AiSpeaker.displayText(raw);
        if (text.length() < 10) return "";
        int end = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (i >= 9 && (c == '。' || c == '！' || c == '？' || c == '!' || c == '?' || c == '；' || c == ';')) {
                end = i;
                break;
            }
        }
        return end < 0 ? "" : text.substring(0, end + 1).trim();
    }

    private void speak(String text) {
        if (speaker == null || text == null || text.trim().isEmpty()) return;
        speaker.speak(text);
    }

    private void speakQueued(String text) {
        if (speaker == null || text == null || text.trim().isEmpty()) return;
        speaker.speakQueued(text);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 退到后台就停掉欢迎页桌宠动画，切去玩游戏时不在后台喂帧
        if (heroOrb != null) heroOrb.setAnimated(false);
        if (aurora != null) aurora.setPaused(true);
        // 生成中的“正在思考…”三点动画也停掉，避免切到游戏后还在后台每 360ms 改 UI
        stopTyping();
        if (listening) cancelListening();
        if (speaker != null) speaker.stop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (aurora != null) aurora.setPaused(false);
        if (heroOrb != null) {
            heroOrb.setAnimated(welcomePanel != null && welcomePanel.getVisibility() == View.VISIBLE);
        }
        if (busy && typingBubble != null && !typing
                && typingBubble.getText() != null && typingBubble.getText().toString().startsWith("正在思考")) {
            startTyping();
        }
        updateStatus();
        // 默认自动开启桌宠和语音：缺少权限时只做一次自动引导，不会再把开关偷偷关掉
        PetBootstrap.onForeground(this);
    }

    @Override
    protected void onDestroy() {
        if (currentTask != null) currentTask.cancel();
        stopMicPulse();
        stopTyping();
        ui.removeCallbacksAndMessages(null);
        try {
            if (localAsr != null) localAsr.cancel();
        } catch (Exception ignored) {
        }
        asrListener = null;
        if (speaker != null) {
            speaker.shutdown();
            speaker = null;
        }
        dismissSheet();
        if (shotReceiver != null) {
            try {
                unregisterReceiver(shotReceiver);
            } catch (Throwable ignored) {
            }
            shotReceiver = null;
        }
        super.onDestroy();
    }
}
