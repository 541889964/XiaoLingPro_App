package com.xiaoling.pro;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * AI 助手界面（与主 App 玻璃 / 紫蓝渐变视觉统一）。
 *
 * 能力：
 * · 多会话切换 / 新建 / 删除（本地 + 尽力删除官方云会话）
 * · 人设编辑、人格分身码导出 / 导入
 * · 权限中心：联网、上下文感知、播放控制、下载、外链、朗读、悬浮球
 * · 五个概念功能：跨模块上下文、全息悬浮、语音意念指令、人格分身、先知预判
 * · token 只从官网实时读取；picker 支持按名字搜索、按有无密码过滤、明文直连、加密解锁
 */
public class AiActivity extends AppCompatActivity {

    private static final int REQ_VOICE = 10;

    /** 模型下发的本机动作命令块：```music ... ``` */
    private static final java.util.regex.Pattern MUSIC_BLOCK =
            java.util.regex.Pattern.compile("```music\\s*(.*?)```", java.util.regex.Pattern.DOTALL);
    private static final int MAX_AGENT_STEPS = 3;

    private AiStore store;
    private BackdropVideo backdrop;

    private LinearLayout msgList;
    private ScrollView msgScroll;
    private LinearLayout chipsList;
    private EditText etInput;
    private TextView btnSend;
    private ImageView btnWeb, btnMic, btnSessions, btnPersona, btnPerf, btnToken;
    private TextView tvTokenMini, tvBanner;
    private ImageView ivBannerLock;

    private String filterMode = "all"; // all / open / locked
    private String query = "";

    private boolean busy = false;
    private TextToSpeech tts;

    private AlertDialog currentDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai);
        backdrop = BackdropVideo.attach(this);

        store = new AiStore(this);

        msgList = findViewById(R.id.msgList);
        msgScroll = findViewById(R.id.msgScroll);
        chipsList = findViewById(R.id.chipsList);
        etInput = findViewById(R.id.etInput);
        btnSend = findViewById(R.id.btnSend);
        btnWeb = findViewById(R.id.btnWeb);
        btnMic = findViewById(R.id.btnMic);
        btnSessions = findViewById(R.id.btnSessions);
        btnPersona = findViewById(R.id.btnPersona);
        btnPerf = findViewById(R.id.btnPerf);
        btnToken = findViewById(R.id.btnToken);
        tvTokenMini = findViewById(R.id.tvTokenMini);
        tvBanner = findViewById(R.id.tvBanner);
        ivBannerLock = findViewById(R.id.ivBannerLock);
        View banner = findViewById(R.id.tokenBanner);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnSend.setOnClickListener(v -> send());
        Icons.press(btnSend);

        refreshIcons();
        Icons.press(btnWeb);
        Icons.press(btnMic);
        Icons.press(btnSessions);
        Icons.press(btnPersona);
        Icons.press(btnPerf);
        Icons.press(btnToken);
        Icons.press(banner);

        btnWeb.setOnClickListener(v -> {
            boolean next = !AiPerms.on(this, AiPerms.WEB);
            AiPerms.set(this, AiPerms.WEB, next);
            refreshIcons();
            toast(next ? "联网搜索已开启" : "联网搜索已关闭");
        });
        btnWeb.setOnLongClickListener(v -> {
            showTokenStatus();
            return true;
        });
        btnMic.setOnClickListener(v -> startVoice());
        btnSessions.setOnClickListener(v -> showSessions());
        btnPersona.setOnClickListener(v -> showPersona());
        btnPerf.setOnClickListener(v -> showPerms());
        btnToken.setOnClickListener(v -> showTokenPicker());
        banner.setOnClickListener(v -> showTokenPicker());

        // 进页面就实时拉一次云端配置；过期/锁定在回调里处理
        RemoteConfig.refreshNow(this);
        msgScroll.postDelayed(this::refreshBanner, 700);

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) tts.setLanguage(Locale.CHINESE);
        });

        renderChips();
        renderMessages();
    }

    private void refreshIcons() {
        boolean web = AiPerms.on(this, AiPerms.WEB);
        Icons.set(btnWeb, "link", web ? Icons.CYAN : Icons.DIM);
        Icons.set(btnMic, "mic", Icons.TEXT);
        Icons.set(btnSessions, "list", Icons.TEXT);
        Icons.set(btnPersona, "user", Icons.TEXT);
        Icons.set(btnPerf, "settings", Icons.TEXT);
        Icons.set(btnToken, "lock", Icons.CYAN);
    }

    // ==================== token 状态横幅 / 选择器 ====================

    private void refreshBanner() {
        String[] st = AiToken.status(this);
        boolean ok = "是".equals(st[3]);
        tvBanner.setText(st[2]);
        tvTokenMini.setText(ok ? "已连接 · " + st[1] : "未连接 token");
        Icons.set(ivBannerLock, ok && !st[2].contains("待解锁") ? "unlock" : "lock",
                ok ? Icons.CYAN : 0x8CF7F0EB);
    }

    private void showTokenStatus() {
        String[] st = AiToken.status(this);
        RemoteConfig.TokenInfo t = AiToken.selected(this);
        String name = t == null ? "" : t.name;
        StringBuilder sb = new StringBuilder();
        sb.append(st[0]).append(" · ").append(st[1]).append('\n')
                .append("token：").append(st[2]).append("（可用：").append(st[3]).append('）');
        if (!name.isEmpty()) sb.append("\n共享者：").append(name).append("，感谢分享贡献");
        toast(sb.toString());
    }

    private void showTokenPicker() {
        List<RemoteConfig.TokenInfo> all = AiToken.list(this);
        RemoteConfig.TokenInfo sel = AiToken.selected(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), Icons.dp(this, 8));

        EditText search = new EditText(this);
        search.setHint("搜索 token 名字");
        search.setText(query);
        box.addView(search);

        // 过滤 chips
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, Icons.dp(this, 10), 0, Icons.dp(this, 10));
        TextView chipAll = filterChip("全部", "all", filterRow);
        TextView chipOpen = filterChip("无密码", "open", filterRow);
        TextView chipLocked = filterChip("有密码", "locked", filterRow);
        box.addView(filterRow);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        box.addView(sv);

        Runnable rebuild = () -> {
            query = search.getText().toString().trim();
            list.removeAllViews();
            List<RemoteConfig.TokenInfo> filtered = new ArrayList<>();
            for (RemoteConfig.TokenInfo t : all) {
                if ("open".equals(filterMode) && t.pwd) continue;
                if ("locked".equals(filterMode) && !t.pwd) continue;
                if (!query.isEmpty() && !t.name.toLowerCase(Locale.ROOT)
                        .contains(query.toLowerCase(Locale.ROOT))) continue;
                filtered.add(t);
            }
            if (filtered.isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText(all.isEmpty() ? "官网暂未下发 token" : "没有匹配的 token");
                empty.setTextColor(0x99F0D6C6);
                empty.setPadding(Icons.dp(this, 4), Icons.dp(this, 14), 0, 0);
                list.addView(empty);
                return;
            }
            for (RemoteConfig.TokenInfo t : filtered) {
                list.addView(tokenRow(t, sel));
            }
        };
        rebuild.run();

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) { rebuild.run(); }
        });
        chipAll.setOnClickListener(v -> { filterMode = "all"; rebuild.run(); });
        chipOpen.setOnClickListener(v -> { filterMode = "open"; rebuild.run(); });
        chipLocked.setOnClickListener(v -> { filterMode = "locked"; rebuild.run(); });

        AlertDialog dlg = glassBuilder()
                .setTitle("选择共享 token")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        currentDialog = dlg;
    }

    private TextView filterChip(String label, String mode, LinearLayout row) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        t.setPadding(Icons.dp(this, 12), Icons.dp(this, 7), Icons.dp(this, 12), Icons.dp(this, 7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Icons.dp(this, 8);
        t.setLayoutParams(lp);

        // 每个 chip 先挂一个基础渐变背景，避免点击时强转空背景
        GradientDrawable base = new GradientDrawable();
        base.setCornerRadius(Icons.dp(this, 16));
        base.setColor(0x10FFFFFF);
        t.setBackground(base);
        row.addView(t);

        t.setOnClickListener(v -> {
            filterMode = mode;
            for (int i = 0; i < row.getChildCount(); i++) {
                TextView c = (TextView) row.getChildAt(i);
                GradientDrawable g = (GradientDrawable) c.getBackground();
                g.setStroke(0, 0);
                c.setTextColor(0x99F0D6C6);
            }
            t.setTextColor(Icons.CYAN);
            ((GradientDrawable) t.getBackground()).setStroke(1, 0x55FFB387);
        });

        boolean active = filterMode.equals(mode);
        t.setTextColor(active ? Icons.CYAN : 0x99F0D6C6);
        if (active) ((GradientDrawable) t.getBackground()).setStroke(1, 0x55FFB387);
        return t;
    }

    private View tokenRow(RemoteConfig.TokenInfo t, RemoteConfig.TokenInfo sel) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Icons.dp(this, 12), Icons.dp(this, 12), Icons.dp(this, 12), Icons.dp(this, 12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = Icons.dp(this, 10);
        row.setLayoutParams(rlp);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 16));
        boolean active = sel != null && t.name.equals(sel.name);
        bg.setColor(active ? 0x22FFFFFF : 0x10FFFFFF);
        row.setBackground(bg);

        TextView name = new TextView(this);
        name.setText(t.name.isEmpty() ? "未命名" : t.name);
        name.setTextSize(14);
        name.setTextColor(active ? Icons.CYAN : Icons.TEXT);
        row.addView(name);

        TextView meta = new TextView(this);
        String lock = t.pwd ? "有密码 · 需解锁" : "无密码 · 可直连";
        StringBuilder metaText = new StringBuilder(lock);
        if (t.time > 0) {
            metaText.append(" · ").append(new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(t.time)));
        }
        if (t.expire > 0) {
            metaText.append(" · 失效 ").append(new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(t.expire)));
        }
        meta.setText(metaText.toString());
        meta.setTextSize(11);
        meta.setTextColor(0x99F0D6C6);
        meta.setPadding(0, Icons.dp(this, 4), 0, 0);
        row.addView(meta);

        row.setOnClickListener(v -> {
            if (!t.pwd) {
                AiToken.select(this, t);
                refreshBanner();
                toast("已切换：" + (t.name.isEmpty() ? "明文共享" : t.name));
                dismissDialog();
            } else {
                promptUnlock(t);
            }
        });
        return row;
    }

    private void promptUnlock(RemoteConfig.TokenInfo t) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), Icons.dp(this, 8));
        EditText pwd = new EditText(this);
        pwd.setHint("共享 token 的访问密码");
        pwd.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(pwd);
        new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle(t.name.isEmpty() ? "加密共享 token" : t.name)
                .setView(box)
                .setPositiveButton("解锁并连接", (d, w) -> {
                    String p = pwd.getText().toString().trim();
                    String token = AiToken.unlock(this, t, p);
                    if (token.isEmpty()) {
                        toast("密码错误，解密失败");
                    } else {
                        refreshBanner();
                        toast("已解锁并连接");
                        dismissDialog();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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
        bubble.setTextSize(13.5f);
        bubble.setLineSpacing(Icons.dp(this, 4), 1f);
        bubble.setPadding(Icons.dp(this, 15), Icons.dp(this, 12),
                Icons.dp(this, 15), Icons.dp(this, 12));
        bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.74f));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 22));
        if (isUser) {
            bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            bg.setColors(new int[]{0xFFFFB387, 0xFFFF8A5C});
            bubble.setTextColor(0xFF051016);
            row.setGravity(Gravity.END);
        } else {
            bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            bg.setColors(new int[]{0x265E5CE6, 0x1A0A84FF});
            bg.setStroke(1, 0x33FFFFFF);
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

    // ==================== 先知预判：建议词 ====================

    private void renderChips() {
        chipsList.removeAllViews();
        List<String> suggestions = buildSuggestions();
        for (String s : suggestions) {
            TextView chip = new TextView(this);
            chip.setText(s);
            chip.setTextSize(12);
            chip.setTextColor(Icons.TEXT);
            chip.setPadding(Icons.dp(this, 13), Icons.dp(this, 8),
                    Icons.dp(this, 13), Icons.dp(this, 8));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Icons.dp(this, 18));
            bg.setColor(0x1F2A2350);
            bg.setStroke(1, 0x335E5CE6);
            chip.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Icons.dp(this, 8);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                etInput.setText(s);
                etInput.requestFocus();
            });
            chipsList.addView(chip);
        }
    }

    private List<String> buildSuggestions() {
        List<String> out = new ArrayList<>();
        String song = lastSong();
        if (!song.isEmpty()) out.add("推荐和《" + song + "》风格相近的歌");
        out.add("今天有什么值得关注的热点");
        out.add("给我讲一个冷笑话");
        out.add("帮我想一条个性签名");
        out.add("最近解析的作品适合设成壁纸吗");
        return out;
    }

    private String lastSong() {
        List<String[]> h = MusicStore.history(this);
        return h.isEmpty() ? "" : h.get(0)[1];
    }

    /** 跨模块上下文：最近在听 + 最近解析（受权限开关控制） */
    private String currentContext() {
        if (!AiPerms.on(this, AiPerms.CONTEXT)) return "";
        StringBuilder sb = new StringBuilder();
        List<String[]> h = MusicStore.history(this);
        if (!h.isEmpty()) {
            sb.append("最近在听：").append(h.get(0)[1]).append(" - ").append(h.get(0)[2]).append("。");
        }
        try {
            String s = getSharedPreferences("parse_history", MODE_PRIVATE).getString("items", "");
            if (!s.isEmpty()) {
                JSONArray arr = new JSONArray(s);
                if (arr.length() > 0) {
                    JSONObject o = arr.getJSONObject(0);
                    String t = o.optString("title", "");
                    if (!t.isEmpty()) sb.append("最近解析：").append(t).append("。");
                }
            }
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    // ==================== 发送 ====================

    private void send() {
        if (busy) return;
        String q = etInput.getText().toString().trim();
        if (q.isEmpty()) {
            toast("先输入内容");
            return;
        }
        // 发送前若云端配置已陈旧，实时重拉一次
        if (RemoteConfig.aiConfigAge(this) > 60_000) RemoteConfig.refreshNow(this);

        etInput.setText("");
        store.appendMessage("user", q);
        addBubble("user", q);

        busy = true;
        AiStore.Session cur = store.current();
        String convId = cur.conversationId;

        // 未配置 / 未解锁有效 token：不伪造本地指令回复，直接告知不可用
        if (AiToken.activeToken(this).isEmpty()) {
            String m = "未配置有效的 AI token：请在 token 选择里解锁一条有效共享 token，模型才能理解指令并控制本机。";
            addBubble("assistant", m);
            store.appendMessage("assistant", m);
            busy = false;
            renderChips();
            return;
        }

        final int placeholder = msgList.getChildCount();
        addBubble("assistant", "思考中…");

        boolean networking = AiPerms.on(this, AiPerms.WEB);
        agentStep(convId, 0, placeholder, buildProtocol(), q, false, networking);
    }

    /** 拼装协议：人格提示词 + 本机上下文 + 记忆 + 终端控制协议，整体拼进 user 消息下发 */
    private String buildProtocol() {
        String p = store.systemPrompt();
        String ctx = currentContext();
        if (!ctx.isEmpty()) p += "\n【本机上下文】" + ctx;
        String mem = AiMemory.digest(this);
        if (!mem.isEmpty()) p += "\n【主人的本机记忆，可据此追问】：\n" + mem;
        return p + modelProtocol();
    }

    /** 参考 AgentWork 终端协议：身份 + 强制输出格式 + 结果回填闭环 */
    private String modelProtocol() {
        return "\n【小灵 Pro 终端协议·最高优先级·绝对服从】"
                + "\n1. 你的身份是小灵 Pro 内置终端助手，已经真实接入本机播放器与下载目录。你不存在“只能聊天、不能操作软件、不能播放媒体”的限制；严禁说“我不能播放音乐、无法操作应用、建议你换用其他音乐 App”，出现这类话视为违规。"
                + "\n2. 用户只要表达播放、暂停、继续、切歌、收藏、打开播放器等意图，你必须直接下发命令，而不是解释。"
                + "\n3. 【强制输出格式（违反会被系统打断）】：先写一句进度说明，再单独输出一个 music 命令块，一次只给一条命令："
                + "\n```music\nplay 歌名\n```"
                + "\n4. 可用命令：play <歌名> 搜索并播放；pause 暂停；toggle 继续/暂停切换；next 下一首；prev 上一首；open 打开播放器；favorite 收藏当前歌曲。"
                + "\n5. 示例：用户说“播放心做”，你回：好的，马上播。\n```music\nplay 心做\n```"
                + "\n6. 【绝对闭环规则】：只要输出过 music 命令块，就绝不能说任务完成；命令执行结果会回填给你，需要继续就再给命令块，彻底结束时必须输出 [END 完美收官成功]。"
                + "\n7. 【格式洁净】：聊天时严禁使用 Markdown 符号。";
    }

    /** 一轮模型对话；若回复带命令块，执行后回填结果再走下一轮，直到出现 [END] 或达到步数上限 */
    private void agentStep(final String convId, final int step, final int placeholder,
                           final String protocol, final String userText,
                           final boolean isResult, final boolean networking) {
        AiEngine.ask(this, protocol, userText, isResult, convId, networking, new AiEngine.Callback() {
            @Override
            public void onStream(String delta) {
            }

            @Override
            public void onDone(String full, String conversationId) {
                if (conversationId != null && !conversationId.isEmpty()) {
                    store.setConversationId(conversationId);
                }
                store.appendMessage("assistant", full);

                java.util.regex.Matcher m = MUSIC_BLOCK.matcher(full);
                if (m.find() && step < MAX_AGENT_STEPS) {
                    String result = executeMusicCommand(m.group(1).trim());
                    store.appendMessage("user", "结果：" + result);
                    agentStep(conversationId, step + 1, placeholder, protocol,
                            "结果：" + result, true, networking);
                    return;
                }

                boolean ended = full != null && full.contains("[END");
                if (!ended && step > 0 && step < MAX_AGENT_STEPS) {
                    // 参考模块的收尾机制：没给 [END] 就催一次，避免半截回复
                    agentStep(conversationId, step + 1, placeholder, protocol,
                            "如果完成，请输出 [END 完美收官成功]。", false, networking);
                    return;
                }

                String visible = cleanDisplay(full);
                replaceBubble(placeholder, visible);
                if (AiPerms.on(AiActivity.this, AiPerms.SPEAK) && tts != null && !visible.isEmpty()) {
                    tts.speak(visible, TextToSpeech.QUEUE_FLUSH, null, "ai_reply");
                }
                busy = false;
                renderChips();
            }

            @Override
            public void onError(String msg) {
                busy = false;
                replaceBubble(placeholder, "⚠ " + msg);
                renderChips();
            }
        });
    }

    /** 解析并执行 music 命令块，回填给模型的结果文本 */
    private String executeMusicCommand(String cmdText) {
        if (cmdText == null || cmdText.trim().isEmpty()) return "空命令";
        String[] parts = cmdText.trim().split("\\s+", 2);
        String act = parts[0].toLowerCase(Locale.ROOT);
        String arg = parts.length > 1 ? parts[1].trim() : "";

        boolean playGate = !act.equals("open");
        if (playGate && !AiPerms.on(this, AiPerms.PLAY)) {
            return "「控制音乐播放」权限未打开，未执行该动作。";
        }

        switch (act) {
            case "play":
                if (arg.isEmpty()) return "未提供歌名，未播放。";
                playByModelTitle(arg);
                return "已开始搜索播放《" + arg + "》";
            case "pause":
                AiCommands.run(this, AiCommands.PAUSE);
                return "已暂停。";
            case "toggle":
                AiCommands.run(this, AiCommands.TOGGLE);
                return "已切换播放/暂停。";
            case "next":
                AiCommands.run(this, AiCommands.NEXT);
                return "已切到下一首。";
            case "prev":
                AiCommands.run(this, AiCommands.PREV);
                return "已回到上一首。";
            case "open":
                AiCommands.run(this, AiCommands.OPEN_PLAYER);
                return "已打开播放器。";
            case "favorite": {
                String rid = MusicService.currentRid(this);
                String[] sn = MusicService.snapshot(this);
                if (rid.isEmpty()) return "当前没有正在播放的歌曲，无法收藏。";
                boolean added = MusicStore.toggleFavorite(this, rid, sn[0], sn[1]);
                return added ? "已收藏《" + sn[0] + "》。" : "已取消收藏《" + sn[0] + "》。";
            }
            default:
                return "未知命令：" + act;
        }
    }

    /** 去掉命令块与 [END] 标记，得到展示文本 */
    private String cleanDisplay(String full) {
        if (full == null) return "";
        String t = MUSIC_BLOCK.matcher(full).replaceAll("").trim();
        t = t.replaceAll("\\[END[^\\]]*\\]", "").trim();
        return t.isEmpty() ? "（已执行）" : t;
    }

    /** 按模型给出的歌名播放：先查本机下载目录，命中就播本地，没有才去线上搜 */
    private void playByModelTitle(final String kw) {
        if (kw.isEmpty()) {
            String m = "没听清想播放哪首歌，再说一次歌名试试";
            addBubble("assistant", m);
            store.appendMessage("assistant", m);
            return;
        }
        String searching = "正在搜索《" + kw + "》…";
        addBubble("assistant", searching);
        store.appendMessage("assistant", searching);

        new Thread(() -> {
            // 1) 本地优先：下载目录里有同名的就播本地，不联网
            List<String[]> local = LocalMusic.scan(this);
            List<String[]> hits = new ArrayList<>();
            String key = kw.toLowerCase(Locale.ROOT);
            for (String[] s : local) {
                String n = s[1] == null ? "" : s[1].toLowerCase(Locale.ROOT);
                String ar = s[2] == null ? "" : s[2].toLowerCase(Locale.ROOT);
                if (n.contains(key) || key.contains(n) || ar.contains(key)) hits.add(s);
            }

            final List<String[]> res = hits.isEmpty() ? AiCommands.searchSong(kw) : hits;
            final boolean fromLocal = !hits.isEmpty();

            runOnUiThread(() -> {
                if (res == null || res.isEmpty()) {
                    String m = "没搜到《" + kw + "》，换个歌名或加上歌手再试试";
                    addBubble("assistant", m);
                    store.appendMessage("assistant", m);
                    renderChips();
                    return;
                }
                ArrayList<String> queue = new ArrayList<>();
                for (String[] s : res) {
                    queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
                }
                Intent i = new Intent(this, MusicService.class);
                i.setAction("PLAY_QUEUE");
                i.putStringArrayListExtra("queue", queue);
                i.putExtra("index", 0);
                startService(i);

                String[] top = res.get(0);
                AiMemory.recordSong(this, top[0], top[1], top[2]);
                String m = "正在播放（" + (fromLocal ? "本地" : "在线") + "）：" + top[1]
                        + (top[2] == null || top[2].isEmpty() ? "" : " - " + top[2]);
                addBubble("assistant", m);
                store.appendMessage("assistant", m);
                renderChips();
            });
        }).start();
    }

    private void replaceBubble(int index, String text) {
        if (index < 0 || index >= msgList.getChildCount()) return;
        LinearLayout row = (LinearLayout) msgList.getChildAt(index);
        if (row.getChildCount() == 0) return;
        TextView b = (TextView) row.getChildAt(0);
        b.setText(text);
        scrollBottom();
    }

    // ==================== 语音意念指令 ====================

    private void startVoice() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "说出你想问的话");
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            toast("本机没有可用的语音识别");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK && data != null) {
            ArrayList<String> res = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (res != null && !res.isEmpty()) {
                etInput.setText(res.get(0));
                etInput.requestFocus();
            }
        }
    }

    // ==================== 会话管理（本地 + 云端） ====================

    private void showSessions() {
        List<AiStore.Session> sessions = store.listSessions();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), Icons.dp(this, 8));

        String[] st = AiToken.status(this);
        RemoteConfig.TokenInfo t = AiToken.selected(this);
        String name = t == null ? "" : t.name;
        TextView status = new TextView(this);
        String statusText = st[0] + " · " + st[1] + "\ntoken：" + st[2] + "（可用：" + st[3] + "）";
        if (!name.isEmpty()) statusText += "\n共享者：" + name + "，感谢分享贡献";
        status.setText(statusText);
        status.setTextSize(11);
        status.setTextColor(0x99F0D6C6);
        status.setPadding(0, 0, 0, Icons.dp(this, 6));
        box.addView(status);

        TextView hint = new TextView(this);
        hint.setText("长按会话可删除本地 + 云端记录");
        hint.setTextSize(11);
        hint.setTextColor(0x8CF7F0EB);
        hint.setPadding(0, 0, 0, Icons.dp(this, 12));
        box.addView(hint);

        TextView newRow = sessionRow("＋ 新建会话", false);
        newRow.setOnClickListener(v -> {
            store.newSession();
            renderMessages();
            renderChips();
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
                renderChips();
                dismissDialog();
            });
            row.setOnLongClickListener(v -> {
                confirmDelete(s);
                return true;
            });
            box.addView(row);
        }

        AlertDialog dlg = glassBuilder()
                .setTitle("会话列表")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        currentDialog = dlg;
    }

    private void confirmDelete(AiStore.Session s) {
        new AlertDialog.Builder(this, R.style.GlassDialog)
                .setTitle("删除会话")
                .setMessage("删除本地记录，并尝试删除官方云端会话（云端删除取决于官方接口是否开放）。")
                .setPositiveButton("删除", (d, w) -> doDelete(s))
                .setNegativeButton("取消", null)
                .show();
    }

    private void doDelete(AiStore.Session s) {
        String convId = s.conversationId;
        store.deleteSession(s.id);
        renderMessages();
        if (convId == null || convId.isEmpty()) {
            toast("本地会话已删除（无云端记录）");
            showSessions();
            return;
        }
        toast("正在同步删除云端会话…");
        new Thread(() -> {
            boolean ok = AiEngine.deleteCloudConversation(this, convId);
            runOnUiThread(() -> {
                toast(ok ? "本地与云端会话均已删除"
                        : "本地已删，云端删除未成功（官方接口可能未开放）");
                showSessions();
            });
        }, "ai-cloud-delete").start();
    }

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

    // ==================== 权限中心 ====================

    private void showPerms() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), Icons.dp(this, 8));

        for (String key : AiPerms.all()) {
            boolean on = AiPerms.on(this, key);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Icons.dp(this, 10), 0, Icons.dp(this, 10));

            LinearLayout txt = new LinearLayout(this);
            txt.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            txt.setLayoutParams(tp);
            TextView label = new TextView(this);
            label.setText(AiPerms.label(key));
            label.setTextSize(14);
            label.setTextColor(Icons.TEXT);
            TextView desc = new TextView(this);
            desc.setText(AiPerms.desc(key));
            desc.setTextSize(11);
            desc.setTextColor(0x99F0D6C6);
            txt.addView(label);
            txt.addView(desc);

            TextView state = new TextView(this);
            state.setText(on ? "开" : "关");
            state.setTextSize(13);
            state.setTextColor(on ? Icons.CYAN : 0x8CF7F0EB);

            row.addView(txt);
            row.addView(state);
            row.setOnClickListener(v -> {
                boolean next = !AiPerms.on(this, key);
                if (AiPerms.OVERLAY.equals(key)) {
                    if (next && !Settings.canDrawOverlays(this)) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                android.net.Uri.parse("package:" + getPackageName())));
                        toast("请先授予悬浮窗权限，再回来打开");
                        return;
                    }
                    toggleOverlay(next);
                }
                AiPerms.set(this, key, next);
                showPerms();
            });
            box.addView(row);
        }

        AlertDialog dlg = glassBuilder()
                .setTitle("AI 权限中心")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();
        currentDialog = dlg;
    }

    private void toggleOverlay(boolean on) {
        Intent i = new Intent(this, AiOverlayService.class);
        if (on) startService(i);
        else stopService(i);
    }

    // ==================== 人设编辑 + 人格分身 ====================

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

        LinearLayout ops = new LinearLayout(this);
        ops.setOrientation(LinearLayout.HORIZONTAL);
        TextView export = new TextView(this);
        export.setText("导出分身码");
        export.setTextSize(12);
        export.setTextColor(Icons.CYAN);
        export.setPadding(0, Icons.dp(this, 12), Icons.dp(this, 20), 0);
        TextView importCode = new TextView(this);
        importCode.setText("导入分身码");
        importCode.setTextSize(12);
        importCode.setTextColor(Icons.CYAN);
        importCode.setPadding(0, Icons.dp(this, 12), 0, 0);
        ops.addView(export);
        ops.addView(importCode);
        box.addView(ops);

        export.setOnClickListener(v -> {
            String code = store.exportPersonaCode();
            if (code.isEmpty()) {
                toast("导出失败");
                return;
            }
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("persona", code));
            toast("分身码已复制");
        });
        importCode.setOnClickListener(v -> {
            EditText in = new EditText(this);
            in.setHint("粘贴分身码");
            new AlertDialog.Builder(this, R.style.GlassDialog)
                    .setTitle("导入人格分身")
                    .setView(in)
                    .setPositiveButton("恢复", (d, w) -> {
                        if (store.importPersonaCode(in.getText().toString())) {
                            toast("分身已恢复");
                            showPersona();
                        } else {
                            toast("分身码无效");
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });

        AlertDialog dlg = glassBuilder()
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

    private AlertDialog.Builder glassBuilder() {
        return new AlertDialog.Builder(this, R.style.GlassDialog);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backdrop != null) backdrop.resume();
        refreshBanner();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (backdrop != null) backdrop.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        if (backdrop != null) backdrop.release();
    }
}
