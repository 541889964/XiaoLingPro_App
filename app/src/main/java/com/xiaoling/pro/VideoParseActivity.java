package com.xiaoling.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * 影视解析：照原版 VideoParseActivity——粘贴爱奇艺 / 腾讯 / 优酷的播放页链接，
 * 选一个解析线路，页内直接把播放页打开。四条线路就是原版 f841 那四条。
 */
public class VideoParseActivity extends Activity {

    /** 名称 / 前缀 / 参数名，全按原版 EnumC0412.f841 */
    private static final String[][] LINES = {
            {"解析接口①", "https://jx.jsonplayer.com/player/", "url"},
            {"解析接口②", "http://api.quanminjiexi.com/", "v"},
            {"解析接口③", "https://jx.playerjy.com/", "url"},
            {"解析接口④", "https://jx.xmflv.com/", "url"},
    };

    private static final int BG = 0xFFF3F4F6;
    private static final int TEXT = 0xFF111111;
    private static final int SUB = 0xFF757575;
    private static final int GREEN = 0xFF4CAF50;
    private static final int LINE = 0xFFE3E3E3;

    private int which = 0;
    private final List<TextView> chips = new ArrayList<>();
    private EditText input;
    private WebView web;
    private LinearLayout emptyBox;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6), Icons.dp(this, 12), 0);

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = Icons.label(this, "影视解析", 24f, TEXT);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);
        root.addView(head);

        TextView sub = Icons.label(this, "粘贴爱奇艺 / 腾讯 / 优酷的播放页链接", 12f, SUB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Icons.dp(this, 58);
        slp.topMargin = Icons.dp(this, 2);
        root.addView(sub, slp);

        // 输入 + 解析
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Icons.dp(this, 18), Icons.dp(this, 14), Icons.dp(this, 18), Icons.dp(this, 4));

        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(0xFFFFFFFF);
        boxBg.setCornerRadius(Icons.dp(this, 20));
        boxBg.setStroke(Icons.dp(this, 1), LINE);

        input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(13.5f);
        input.setTextColor(TEXT);
        input.setHintTextColor(0xFF9E9E9E);
        input.setHint("粘贴影视播放页链接");
        input.setBackground(boxBg);
        input.setPadding(Icons.dp(this, 16), 0, Icons.dp(this, 12), 0);
        row.addView(input, new LinearLayout.LayoutParams(0, Icons.dp(this, 44), 1f));

        TextView go = Icons.label(this, "解析", 14f, 0xFFFFFFFF);
        go.setGravity(Gravity.CENTER);
        GradientDrawable goBg = new GradientDrawable();
        goBg.setColor(GREEN);
        goBg.setCornerRadius(Icons.dp(this, 20));
        go.setBackground(goBg);
        Icons.bold(go);
        Icons.press(go);
        go.setOnClickListener(v -> parse());
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(Icons.dp(this, 68), Icons.dp(this, 44));
        glp.leftMargin = Icons.dp(this, 10);
        row.addView(go, glp);
        root.addView(row);

        // 线路 chips
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(Icons.dp(this, 18), Icons.dp(this, 6), Icons.dp(this, 18), Icons.dp(this, 8));
        for (int i = 0; i < LINES.length; i++) {
            final int idx = i;
            TextView c = new TextView(this);
            c.setText(LINES[i][0]);
            c.setGravity(Gravity.CENTER);
            c.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f);
            c.setIncludeFontPadding(false);
            c.setPadding(Icons.dp(this, 11), 0, Icons.dp(this, 11), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(this, 30));
            lp.rightMargin = Icons.dp(this, 8);
            c.setLayoutParams(lp);
            Icons.press(c);
            c.setOnClickListener(v -> {
                which = idx;
                paintChips();
                Haptics.tap(this);
            });
            chips.add(c);
            chipRow.addView(c);
        }
        root.addView(chipRow);
        paintChips();

        // WebView + 空态
        FrameLayout body = new FrameLayout(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(body, blp);

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setUserAgentString(Src.UA);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient());
        web.setBackgroundColor(0xFFFFFFFF);
        web.setVisibility(View.GONE);
        body.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER);
        TextView tip = Icons.label(this, "粘贴链接后点「解析」\n播放页会直接开在这里", 13f, SUB);
        tip.setGravity(Gravity.CENTER);
        tip.setLineSpacing(Icons.dp(this, 5), 1f);
        emptyBox.addView(tip);

        TextView paste = Icons.label(this, "粘贴剪贴板", 13f, GREEN);
        paste.setGravity(Gravity.CENTER);
        GradientDrawable pBg = new GradientDrawable();
        pBg.setColor(0xFFFFFFFF);
        pBg.setStroke(Icons.dp(this, 1), 0x664CAF50);
        pBg.setCornerRadius(Icons.dp(this, 18));
        paste.setBackground(pBg);
        Icons.bold(paste);
        Icons.press(paste);
        paste.setOnClickListener(v -> pasteClip());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                Icons.dp(this, 120), Icons.dp(this, 38));
        plp.topMargin = Icons.dp(this, 16);
        emptyBox.addView(paste, plp);

        body.addView(emptyBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        setContentView(root);
    }

    private void paintChips() {
        for (int i = 0; i < chips.size(); i++) {
            TextView c = chips.get(i);
            boolean on = i == which;
            c.setTextColor(on ? 0xFFFFFFFF : SUB);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Icons.dp(this, 15));
            if (on) {
                g.setColor(GREEN);
            } else {
                g.setColor(0xFFFFFFFF);
                g.setStroke(Icons.dp(this, 1), LINE);
            }
            c.setBackground(g);
            c.getPaint().setFakeBoldText(on);
        }
    }

    private void pasteClip() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) {
            Toast.makeText(this, "剪贴板是空的", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipData.Item it = cm.getPrimaryClip().getItemAt(0);
        String s = it.getText() == null ? "" : it.getText().toString();
        if (TextUtils.isEmpty(s)) {
            Toast.makeText(this, "剪贴板里没有文字", Toast.LENGTH_SHORT).show();
            return;
        }
        input.setText(s.trim());
        parse();
    }

    private void parse() {
        String link = input.getText().toString().trim();
        if (TextUtils.isEmpty(link)) {
            Toast.makeText(this, "先粘链接", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!link.startsWith("http")) {
            // 有时候粘进来的是「标题 http://... 」这种，把链接抠出来
            int i = link.indexOf("http");
            if (i < 0) {
                Toast.makeText(this, "没找到链接", Toast.LENGTH_SHORT).show();
                return;
            }
            link = link.substring(i);
        }
        Haptics.tap(this);
        String[] line = LINES[which];
        String u = line[1] + (line[1].contains("?") ? "&" : "?")
                + line[2] + "=" + enc(link);
        emptyBox.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        web.loadUrl(u);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (web != null) {
            web.loadUrl("about:blank");
            web.destroy();
            web = null;
        }
    }
}
