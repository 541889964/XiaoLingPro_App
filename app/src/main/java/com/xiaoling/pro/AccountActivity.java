package com.xiaoling.pro;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

import java.util.List;

/**
 * 本机账号 / 设备标识页（无服务器版）。
 * 登录注册、10~20 个设备标记、机型信息全部存在本机，不联网。
 */
public class AccountActivity extends AppCompatActivity {

    private BackdropVideo backdrop;
    private LocalAccount account;
    private LinearLayout body;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        backdrop = BackdropVideo.attach(this);
        account = new LocalAccount(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Icons.dp(this, 20), Icons.dp(this, 46), Icons.dp(this, 20), Icons.dp(this, 24));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextColor(0xFFFFFFFF);
        back.setTextSize(20);
        back.setGravity(Gravity.CENTER);
        back.setWidth(Icons.dp(this, 40));
        back.setHeight(Icons.dp(this, 40));
        Glass.apply(back, 20);
        back.setOnClickListener(v -> finish());
        Icons.press(back);
        topBar.addView(back);

        TextView title = new TextView(this);
        title.setText("账号 · 设备标识");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(19);
        title.setPadding(Icons.dp(this, 14), 0, 0, 0);
        topBar.addView(title);

        root.addView(topBar);

        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        root.addView(body);

        scroll.addView(root);
        setContentView(scroll);

        render();
    }

    private void render() {
        body.removeAllViews();
        if (account.isLoggedIn()) {
            renderLoggedIn();
        } else {
            renderGuest();
        }
    }

    private void renderGuest() {
        TextView hint = new TextView(this);
        hint.setText("本机账号：注册 / 登录都只存在这台手机，不联网、不上传。");
        hint.setTextSize(12);
        hint.setTextColor(0x99F0D6C6);
        hint.setPadding(Icons.dp(this, 4), Icons.dp(this, 16), 0, Icons.dp(this, 12));
        body.addView(hint);

        EditText etName = field("昵称");
        EditText etPwd = field("密码（至少 6 位）");
        etPwd.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        body.addView(etName);
        body.addView(etPwd);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, Icons.dp(this, 14), 0, 0);

        TextView btnReg = button("注册账号", true);
        TextView btnLogin = button("登录", false);
        btns.addView(btnReg, weightLp(1f, 0));
        btns.addView(btnLogin, weightLp(1f, Icons.dp(this, 12)));

        btnReg.setOnClickListener(v -> {
            String err = account.register(etName.getText().toString(), etPwd.getText().toString());
            if (err == null) { toast("注册成功，已生成设备标记"); render(); }
            else toast(err);
        });
        btnLogin.setOnClickListener(v -> {
            String err = account.login(etName.getText().toString(), etPwd.getText().toString());
            if (err == null) { toast("登录成功"); render(); }
            else toast(err);
        });

        body.addView(btns);
    }

    private void renderLoggedIn() {
        TextView name = new TextView(this);
        name.setText(account.name());
        name.setTextSize(20);
        name.setTextColor(0xFFFFFFFF);
        body.addView(name);

        TextView uid = new TextView(this);
        uid.setText("账号 ID：" + account.uid());
        uid.setTextSize(11);
        uid.setTextColor(0x8CF7F0EB);
        uid.setPadding(0, Icons.dp(this, 4), 0, Icons.dp(this, 14));
        body.addView(uid);

        JSONObject info = account.info();
        if (info.length() > 0) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            Glass.apply(card, 20);
            card.setPadding(Icons.dp(this, 14), Icons.dp(this, 12),
                    Icons.dp(this, 14), Icons.dp(this, 12));
            addInfoRow(card, "设备", safe(info, "brand") + " · " + safe(info, "model"));
            addInfoRow(card, "系统", safe(info, "os") + "（SDK " + safe(info, "sdk") + "）");
            addInfoRow(card, "屏幕", safe(info, "screen"));
            addInfoRow(card, "App 版本", safe(info, "appVer"));
            addInfoRow(card, "设备标识", safe(info, "deviceId"));
            body.addView(card);
        }

        TextView mTitle = new TextView(this);
        List<String> markers = account.markers();
        mTitle.setText("设备标记（" + markers.size() + " 个，本机识别用）");
        mTitle.setTextSize(12);
        mTitle.setTextColor(0x99F0D6C6);
        mTitle.setPadding(Icons.dp(this, 4), Icons.dp(this, 16), 0, Icons.dp(this, 8));
        body.addView(mTitle);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, 0, 0, Icons.dp(this, 8));
        for (String m : markers) chips.addView(markerChip(m));
        body.addView(chips);

        // 本机数据备份：收藏 / 历史 / 解析记录 / AI 记忆等打包到下载目录
        TextView bTitle = new TextView(this);
        bTitle.setText("本机数据备份");
        bTitle.setTextSize(12);
        bTitle.setTextColor(0x99F0D6C6);
        bTitle.setPadding(Icons.dp(this, 4), Icons.dp(this, 16), 0, Icons.dp(this, 8));
        body.addView(bTitle);

        TextView bSummary = new TextView(this);
        bSummary.setText(BackupUtil.summary(this));
        bSummary.setTextSize(11);
        bSummary.setTextColor(0x8CF7F0EB);
        bSummary.setPadding(Icons.dp(this, 4), 0, 0, Icons.dp(this, 10));
        body.addView(bSummary);

        LinearLayout bBtns = new LinearLayout(this);
        bBtns.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnExport = button("导出备份", true);
        TextView btnRestore = button("恢复备份", false);
        btnExport.setOnClickListener(v -> new Thread(() -> {
            try {
                String f = BackupUtil.export(this);
                ui.post(() -> toast("已导出：下载/XiaoLingPro/" + f));
            } catch (Exception e) {
                ui.post(() -> toast("导出失败：" + e.getMessage()));
            }
        }).start());
        btnRestore.setOnClickListener(v -> {
            String backupName = BackupUtil.latestBackupName(this);
            if (backupName.isEmpty()) { toast("下载目录里还没有备份文件"); return; }
            new Thread(() -> {
                try {
                    java.io.File dir = new java.io.File(
                            android.os.Environment.getExternalStoragePublicDirectory(
                                    android.os.Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
                    java.io.File f = new java.io.File(dir, backupName);
                    int n = BackupUtil.restore(this, android.net.Uri.fromFile(f));
                    ui.post(() -> { toast("已恢复 " + n + " 项，部分设置重启后生效"); render(); });
                } catch (Exception e) {
                    ui.post(() -> toast("恢复失败：" + e.getMessage()));
                }
            }).start();
        });
        bBtns.addView(btnExport, weightLp(1f, Icons.dp(this, 12)));
        bBtns.addView(btnRestore, weightLp(1f, 0));
        body.addView(bBtns);

        TextView btnLogout = button("退出登录", false);
        btnLogout.setOnClickListener(v -> {
            account.logout();
            toast("已退出");
            render();
        });
        body.addView(btnLogout, weightLp(1f, 0));
    }

    private EditText field(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setBackground(null);
        et.setTextColor(0xFFF7F0EB);
        et.setHintTextColor(0x668FA9BC);
        et.setTextSize(14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Icons.dp(this, 46));
        lp.bottomMargin = Icons.dp(this, 12);
        et.setLayoutParams(lp);
        return et;
    }

    private TextView button(String text, boolean primary) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(13);
        b.setTextColor(primary ? 0xFF1D130C : 0xFFF7F0EB);
        if (primary) {
            b.setBackgroundResource(R.drawable.bg_btn_primary);
        } else {
            Glass.apply(b, 18);
        }
        b.setHeight(Icons.dp(this, 46));
        Icons.press(b);
        return b;
    }

    private LinearLayout.LayoutParams weightLp(float weight, int marginEnd) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, Icons.dp(this, 46), weight);
        lp.rightMargin = marginEnd;
        return lp;
    }

    private void addInfoRow(LinearLayout card, String k, String v) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Icons.dp(this, 5), 0, Icons.dp(this, 5));
        TextView kk = new TextView(this);
        kk.setText(k);
        kk.setTextSize(11);
        kk.setTextColor(0x8CF7F0EB);
        kk.setLayoutParams(new LinearLayout.LayoutParams(Icons.dp(this, 64),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView vv = new TextView(this);
        vv.setText(v);
        vv.setTextSize(12);
        vv.setTextColor(0xFFD6E6F2);
        row.addView(kk);
        row.addView(vv);
        card.addView(row);
    }

    private TextView markerChip(String m) {
        TextView c = new TextView(this);
        c.setText(m);
        c.setTextSize(10);
        c.setTextColor(0xFFFFB387);
        c.setPadding(Icons.dp(this, 10), Icons.dp(this, 6), Icons.dp(this, 10), Icons.dp(this, 6));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Icons.dp(this, 14));
        g.setColor(0x14FFFFFF);
        g.setStroke(1, 0x33FFB387);
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Icons.dp(this, 8);
        lp.bottomMargin = Icons.dp(this, 8);
        c.setLayoutParams(lp);
        return c;
    }

    private String safe(JSONObject o, String k) {
        try { return o.isNull(k) ? "" : String.valueOf(o.get(k)); }
        catch (Exception e) { return ""; }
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
}
