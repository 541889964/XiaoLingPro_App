package com.xiaoling.pro;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 助手界面：聊天气泡、流式回填、多会话切换、人设编辑、联网开关，
 * 并展示 token 来源（本机 root 提取 / 官网托管）、智谱安装与 root 状态。
 */
public class AiActivity extends AppCompatActivity {

    private AiStore store;
    private BackdropVideo backdrop;

    private LinearLayout msgList;
    private ScrollView msgScroll;
    private EditText etInput;
    private TextView btnSend;
    private ImageView btnWeb, btnSessions, btnPersona;

    private boolean networking;
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai);
        backdrop = BackdropVideo.attach(this);

        store = new AiStore(this);
        networking = getSharedPreferences("app_prefs", MODE_PRIVATE).getBoolean("ai_web", true);

        msgList = findViewById(R.id.msgList);
        msgScroll = findViewById(R.id.msgScroll);
        etInput = findViewById(R.id.etInput);
        btnSend = findViewById(R.id.btnSend);
        btnWeb = findViewById(R.id.btnWeb);
        btnSessions = findViewById(R.id.btnSessions);
        btnPersona = findViewById(R.id.btnPersona);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnSend.setOnClickListener(v -> send());
        Icons.press(btnSend);

        Icons.set(btnWeb, "link", networking ? Icons.CYAN : Icons.DIM);
        Icons.set(btnSessions, "list", Icons.TEXT);
        Icons.set(btnPersona, "user", Icons.TEXT);
        Icons.press(btnWeb);
        Icons.press(btnSessions);
        Icons.press(btnPersona);

        btnWeb.setOnClickListener(v -> {
            networking = !networking;
            getSharedPreferences("app_prefs", MODE_PRIVATE).edit()
                    .putBoolean("ai_web", networking).apply();
            Icons.set(btnWeb, "link", networking ? Icons.CYAN : Icons.DIM);
            toast(networking ? "联网搜索已开启" : "联网搜索已关闭");
        });
        btnWeb.setOnLongClickListener(v -> {
            String[] st = AiToken.status(this);
            toast("智谱：" + st[0] + " · " + st[1] + "\ntoken：" + st[2] + "（可用：" + st[3] + "）");
            return true;
        });

        btnSessions.setOnClickListener(v -> showSessions());
        btnPersona.setOnClickListener(v -> showPersona());

        renderMessages();
    }

    // ==================== 渲染 ====================

    private void renderMessages() {
        msgList.removeAllViews();
        AiStore.Session cur = store.current();
        for (AiEngine.Msg m : cur.messages) addBubble(m.role, m.text);
        scrollBottom();
    }

    private void addBubble(String role, String text) {
        boolean isUser = "user".equals(role);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(isUser ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Icons.dp(this, 10);
        row.setLayoutParams(rlp);

        TextView bubble = new TextView(this);
        bubble.setText(text == null ? "" : text);
        bubble.setTextSize(13);
        bubble.setLineSpacing(Icons.dp(this, 3), 1f);
        bubble.setPadding(Icons.dp(this, 13), Icons.dp(this, 10),
                Icons.dp(this, 13), Icons.dp(this, 10));
        int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.72f);
        bubble.setMaxWidth(maxW);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 16));
        if (isUser) {
            bg.setColor(0xFFFFB387);
            bubble.setTextColor(0xFF051016);
            row.setGravity(Gravity.END);
        } else {
            bg.setColor(0x26FFFFFF);
            bubble.setTextColor(Icons.TEXT);
            row.setGravity(Gravity.START);
        }
        bubble.setBackground(bg);

        row.addView(bubble);
        msgList.addView(row);
        scrollBottom();
    }

    private void scrollBottom() {
        msgScroll.postDelayed(() -> msgScroll.fullScroll(ScrollView.FOCUS_DOWN), 60);
    }

    // ==================== 发送 ====================

    private void send() {
        if (busy) return;
        String q = etInput.getText().toString().trim();
        if (q.isEmpty()) {
            toast("先输入内容");
            return;
        }
        etInput.setText("");
        store.appendMessage("user", q);
        addBubble("user", q);

        busy = true;
        AiStore.Session cur = store.current();
        List<AiEngine.Msg> history = new ArrayList<>(cur.messages);
        String convId = cur.conversationId;
        String systemPrompt = store.systemPrompt();

        // 占位气泡，等回填
        final int placeholder = msgList.getChildCount();
        addBubble("assistant", "思考中…");

        AiEngine.chat(this, systemPrompt, history, convId, networking, new AiEngine.Callback() {
            @Override
            public void onStream(String delta) {
            }

            @Override
            public void onDone(String full, String conversationId) {
                busy = false;
                store.appendMessage("assistant", full);
                if (conversationId != null && !conversationId.isEmpty()) {
                    store.setConversationId(conversationId);
                }
                replaceBubble(placeholder, full);
            }

            @Override
            public void onError(String msg) {
                busy = false;
                replaceBubble(placeholder, "⚠ " + msg);
            }
        });
    }

    /** 替换第 index 条气泡的文案 */
    private void replaceBubble(int index, String text) {
        if (index < 0 || index >= msgList.getChildCount()) return;
        LinearLayout row = (LinearLayout) msgList.getChildAt(index);
        if (row.getChildCount() == 0) return;
        TextView b = (TextView) row.getChildAt(0);
        b.setText(text);
        scrollBottom();
    }

    // ==================== 会话管理 ====================

    private void showSessions() {
        List<AiStore.Session> sessions = store.listSessions();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), Icons.dp(this, 8));

        String[] st = AiToken.status(this);
        TextView status = new TextView(this);
        status.setText("智谱：" + st[0] + " · " + st[1] + "\ntoken：" + st[2] + "（可用：" + st[3] + "）");
        status.setTextSize(11);
        status.setTextColor(0x99F0D6C6);
        status.setPadding(0, 0, 0, Icons.dp(this, 12));
        box.addView(status);

        // 新建会话
        TextView newRow = sessionRow("＋ 新建会话", false);
        newRow.setOnClickListener(v -> {
            store.newSession();
            renderMessages();
            toast("已新建会话");
            dismissDialog();
        });
        box.addView(newRow);

        for (AiStore.Session s : sessions) {
            boolean active = s.id.equals(store.currentSid());
            TextView row = sessionRow(s.title + (active ? " · 当前" : ""), active);
            row.setOnClickListener(v -> {
                store.switchSession(s.id);
                renderMessages();
                dismissDialog();
            });
            row.setOnLongClickListener(v -> {
                store.deleteSession(s.id);
                renderMessages();
                showSessions();
                return true;
            });
            box.addView(row);
        }

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("会话列表（长按删除）")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        currentDialog = dlg;
    }

    private AlertDialog currentDialog;

    private void dismissDialog() {
        if (currentDialog != null && currentDialog.isShowing()) currentDialog.dismiss();
    }

    private TextView sessionRow(String text, boolean active) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(active ? Icons.CYAN : Icons.TEXT);
        t.setPadding(Icons.dp(this, 4), Icons.dp(this, 14), Icons.dp(this, 4), Icons.dp(this, 14));
        return t;
    }

    // ==================== 人设编辑 ====================

    private void showPersona() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), Icons.dp(this, 8));

        EditText name = new EditText(this);
        name.setHint("助手名字");
        name.setText(store.personaName());
        box.addView(name);

        EditText role = new EditText(this);
        role.setHint("角色设定");
        role.setText(store.personaRole());
        role.setMinLines(2);
        box.addView(role);

        EditText pref = new EditText(this);
        pref.setHint("主人偏好，用逗号分隔");
        pref.setText(android.text.TextUtils.join("，", store.personaPreferences()));
        box.addView(pref);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("人设与记忆")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String nameStr = name.getText().toString().trim();
                    String roleStr = role.getText().toString().trim();
                    List<String> prefs = new ArrayList<>();
                    for (String p : pref.getText().toString().split("[，,、]")) {
                        if (!p.trim().isEmpty()) prefs.add(p.trim());
                    }
                    store.savePersona(nameStr, roleStr, prefs);
                    toast("人设已保存");
                })
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backdrop != null) backdrop.resume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (backdrop != null) backdrop.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (backdrop != null) backdrop.release();
    }
}
