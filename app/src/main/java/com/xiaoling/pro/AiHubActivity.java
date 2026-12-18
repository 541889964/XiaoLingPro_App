package com.xiaoling.pro;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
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

    private View root, welcomePanel;
    private TextView offlineTip;
    private ScrollView chatScroll;
    private LinearLayout msgList, suggestBox, quickRow, composer;
    private EditText etInput;
    private FrameLayout btnSend;
    private TextView tvSend, tvStatus, tvStatusDot;
    private AiPetView headerOrb, heroOrb;

    private AiSpeaker speaker;
    private SpeechRecognizer speechRecognizer;
    private boolean listening = false;
    private boolean suppressVoiceResult = false;
    private boolean voiceTurn = false;
    private boolean pendingStartVoice = false;
    private ImageView micBtn;
    private TextView tvVoiceLive;
    private Runnable micPulse;
    private boolean micPulseUp = false;

    private AlertDialog sheetDialog;

    private boolean busy = false;
    private AiTask currentTask;
    private TextView typingBubble;
    private Runnable typingRunnable;
    private boolean typing = false;
    private int typingTick = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_hub);
        edgeToEdge();
        Backdrop.apply(this);
        bind();
        style();
        buildSuggestions();
        buildQuickChips();
        renderMessages();
        updateStatus();
        ui.post(this::askMicIfRequested);
        speaker = new AiSpeaker(this);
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
        micBtn = findViewById(R.id.ivMic);
        tvVoiceLive = findViewById(R.id.tvVoiceLive);
    }

    private void style() {
        // 顶栏玻璃圆钮
        glassIcon(findViewById(R.id.ivBack), "back", Icons.TEXT, 20);
        glassIcon(findViewById(R.id.ivHistory), "list", Icons.TEXT, 20);
        glassIcon(findViewById(R.id.ivSettings), "settings", Icons.TEXT, 20);
        Icons.set(micBtn, "mic", 0xFFDCE6FF);
        styleMicIdle();

        headerOrb.setAnimated(false);
        heroOrb.setAnimated(true);

        // 顶部离线提示条
        offlineTip.setBackground(new GlassDrawable(offlineTip, dp(14)));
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

        composer.setBackground(new GlassDrawable(composer, dp(26)));
        updateSendButton();
        btnSend.setOnClickListener(v -> {
            Haptics.tap(this);
            if (busy) cancelGeneration();
            else sendInput();
        });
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
        Icons.set(micBtn, "mic", 0xFFDCE6FF);
        micBtn.setBackground(micBg(0x1AFFFFFF, 0x26FFFFFF));
        micBtn.setAlpha(1f);
    }

    private void styleMicListening() {
        if (micBtn == null) return;
        Icons.set(micBtn, "mic", 0xFFFFB387);
        micBtn.setBackground(micBg(0x44FFB387, 0xAAFFB387));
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
        iv.setBackground(new GlassDrawable(iv, dp(20)));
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
            int s = dp(28);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(s, s);
            olp.rightMargin = dp(7);
            olp.bottomMargin = dp(2);
            row.addView(orb, olp);
        }

        TextView bubble = new TextView(this);
        bubble.setText(text == null ? "" : text);
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        bubble.setLineSpacing(dp(4), 1f);
        bubble.setPadding(dp(14), dp(11), dp(14), dp(11));
        bubble.setTextColor(user ? 0xFF1B1210 : 0xFFF7F3FF);
        bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.78f));

        if (user) {
            GradientDrawable g = new GradientDrawable();
            g.setColors(new int[]{0xFFFFBE93, 0xFFFF8E63});
            float r = dp(20);
            float rs = dp(6);
            g.setCornerRadii(new float[]{r, r, r, r, rs, rs, r, r});
            bubble.setBackground(g);
        } else {
            bubble.setBackground(new GlassDrawable(bubble, dp(20)));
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

        String convId = AiChatStore.current(this).convId;
        String protocol = AiAgent.buildProtocol(this);
        String recent = convId == null || convId.isEmpty() ? AiAgent.recentForPrompt(this) : "";
        boolean networking = AiSettings.on(this, AiSettings.WEB);

        etInput.setText("");
        welcomePanel.setVisibility(View.GONE);
        chatScroll.setVisibility(View.VISIBLE);

        AiChatStore.append(this, "user", t);
        addBubble("user", t);
        final TextView placeholder = addBubble("assistant", "");
        typingBubble = placeholder;
        scrollBottom(true);

        if (listening) cancelListening();
        if (speaker != null) speaker.stop();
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
                        if (shouldSpeak) speak(out);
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
                        updateSendButton();
                        scrollBottom(true);
                    }
                });
    }

    private void cancelGeneration() {
        if (currentTask != null) currentTask.cancel();
        currentTask = null;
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
        if (busy) {
            g.setColors(new int[]{0xFF7B7398, 0xFF4A4868});
            tvSend.setText("■");
            tvSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            btnSend.setAlpha(1f);
        } else {
            g.setColors(new int[]{0xFF9A8CFF, 0xFF4F8CFF});
            tvSend.setText("↑");
            tvSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
            boolean has = etInput != null && etInput.getText().toString().trim().length() > 0;
            btnSend.setAlpha(has ? 1f : 0.55f);
        }
        btnSend.setBackground(g);
    }

    // ==================== 欢迎页建议卡 ====================

    private void buildSuggestions() {
        suggestBox.removeAllViews();
        String[][] items = {
                {"music", "放首歌", "说个歌名，让小灵帮你放", "fill", "#9A8CFF"},
                {"list", "生成歌单", "一句话挑 5 首直接播", "playlist", "#7AD9FF"},
                {"spark", "听歌报告", "看看你最近的听歌口味", "report", "#FFB387"},
                {"star", "今日推荐", "按口味和天气挑 30 首", "daily", "#FFD37A"}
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
        tile.setPadding(dp(14), dp(13), dp(14), dp(13));
        tile.setMinimumHeight(dp(96));
        tile.setBackground(new GlassDrawable(tile, dp(20)));
        tile.setClickable(true);
        Icons.press(tile);

        ImageView iv = new ImageView(this);
        Icons.set(iv, icon, accent);
        tile.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        t.setTextColor(0xFFFAF8FF);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        t.setLayoutParams(tlp);
        tile.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        d.setTextColor(0x99FFFFFF);
        d.setLineSpacing(dp(1.5f), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(4);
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
                {"下载管理", "open:downloads"},
                {"AI 记忆", "open:memory"}
        };
        for (String[] c : chips) {
            TextView chip = new TextView(this);
            chip.setText(c[0]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            chip.setTextColor(0xFFE8ECFF);
            chip.setPadding(dp(13), dp(8), dp(13), dp(8));
            chip.setBackground(new GlassDrawable(chip, dp(17)));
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
        tvStatusDot.setTextColor(st.connected ? 0xFF7CF7D4 : 0xFFFFB387);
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
        box.addView(settingSwitchRow("朗读回复", "用拟人女声朗读回复（在线真人女声，断网自动切本机女声）",
                AiSettings.SPEAK));
        box.addView(settingSwitchRow("可爱悬浮桌宠", "在所有应用上层显示小灵鲸鱼桌宠，点一下直接悬浮聊天，长按直接说话",
                AiSettings.BUBBLE));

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
        if (listening) return;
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
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            // 极少数机型没有内置语音识别服务：退回系统识别弹窗
            startVoiceIntentFallback();
            return;
        }
        hideKeyboard();
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            }
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    if (listening) setVoiceLive("我在听，请说…");
                }

                @Override
                public void onBeginningOfSpeech() {
                    if (listening) setVoiceLive("正在听你说…");
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                    if (!listening || micBtn == null || micPulseUp) return;
                    float amp = Math.max(0f, Math.min(0.10f, rmsdB / 55f));
                    micBtn.setScaleX(1.02f + amp);
                    micBtn.setScaleY(1.02f + amp);
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                    setVoiceLive("正在识别…");
                }

                @Override
                public void onError(int error) {
                    if (suppressVoiceResult) {
                        suppressVoiceResult = false;
                        return;
                    }
                    boolean was = listening;
                    finishVoiceUi();
                    setVoiceLive(null);
                    voiceTurn = false;
                    if (was) {
                        if (etInput != null) etInput.setText("");
                        String msg;
                        switch (error) {
                            case SpeechRecognizer.ERROR_NO_MATCH:
                            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                                msg = "没听清，再说一次";
                                break;
                            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                                msg = "没有麦克风权限，无法语音输入";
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
                                msg = "没听清，再说一次（" + error + "）";
                                break;
                        }
                        toast(msg);
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    if (suppressVoiceResult) {
                        suppressVoiceResult = false;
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
                    finishVoiceUi();
                    setVoiceLive(null);
                    if (!text.isEmpty()) {
                        etInput.setText(text);
                        voiceTurn = true;
                        sendText(text);
                    } else {
                        voiceTurn = false;
                        toast("没听清，再说一次");
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    if (suppressVoiceResult) return;
                    ArrayList<String> res = partialResults == null ? null
                            : partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (res != null && !res.isEmpty() && res.get(0) != null) {
                        String p = res.get(0).trim();
                        if (!p.isEmpty()) {
                            setVoiceLive("正在听：" + p);
                            if (etInput != null) etInput.setText(p);
                        }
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
            suppressVoiceResult = false;
            voiceTurn = false;
            listening = true;
            if (speaker != null) speaker.stop();
            styleMicListening();
            startMicPulse();
            setVoiceLive("正在听，请说…");
            if (etInput != null) etInput.setHint("正在听你说…");
            speechRecognizer.startListening(i);
        } catch (Exception e) {
            suppressVoiceResult = true;
            finishVoiceUi();
            setVoiceLive(null);
            toast("语音输入启动失败，稍后再试");
        }
    }

    /** 第二次点麦克风：停止收音，系统会立刻回传识别结果并自动发送。 */
    private void stopVoice() {
        if (!listening) return;
        listening = false;
        stopMicPulse();
        styleMicIdle();
        hideKeyboard();
        try {
            if (speechRecognizer != null) speechRecognizer.stopListening();
        } catch (Exception ignored) {
        }
        setVoiceLive("正在识别…");
    }

    private void cancelListening() {
        if (listening || speechRecognizer != null) suppressVoiceResult = true;
        stopMicPulse();
        styleMicIdle();
        listening = false;
        setVoiceLive(null);
        if (etInput != null) etInput.setHint("问小灵，或者说「放一首…」");
        try {
            if (speechRecognizer != null) speechRecognizer.cancel();
        } catch (Exception ignored) {
        }
    }

    private void startVoiceIntentFallback() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "对小灵说");
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            toast("本机没有可用的语音识别服务，请在系统设置里启用语音识别");
        }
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK && data != null) {
            ArrayList<String> res = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (res != null && !res.isEmpty()) {
                String t = res.get(0);
                if (t != null && !t.trim().isEmpty()) {
                    etInput.setText(t);
                    voiceTurn = true;
                    sendText(t);
                }
            }
        }
    }

    private void speak(String text) {
        if (speaker == null || text == null || text.trim().isEmpty()) return;
        speaker.speak(text);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (listening) cancelListening();
        if (speaker != null) speaker.stop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
        if (AiSettings.on(this, AiSettings.BUBBLE)) {
            if (!Settings.canDrawOverlays(this)) {
                AiSettings.set(this, AiSettings.BUBBLE, false);
            } else if (!AiBubbleService.isRunning()) {
                try {
                    startService(new Intent(this, AiBubbleService.class));
                } catch (Exception ignored) {
                }
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (currentTask != null) currentTask.cancel();
        stopMicPulse();
        stopTyping();
        ui.removeCallbacksAndMessages(null);
        try {
            if (speechRecognizer != null) {
                speechRecognizer.cancel();
                speechRecognizer.destroy();
            }
        } catch (Exception ignored) {
        }
        speechRecognizer = null;
        if (speaker != null) {
            speaker.shutdown();
            speaker = null;
        }
        dismissSheet();
        super.onDestroy();
    }
}
