package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * 蓝奏云分享页的全屏壳：头部（返回 / 标题 / 下载中心）+ 一颗 {@link CloudView}。
 *
 * 列表本身全部在 CloudView 里，软件页的分类是直接把同一颗 CloudView 铺在分类下面，
 * 不用再跳一个 Activity 才看得到文件。
 */
public class CloudFolderActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_URLS = "urls";
    public static final String EXTRA_TITLE = "title";

    private static final int BG = 0xFF12100E;
    private static final int TEXT = 0xFFF2F5F8;
    private static final int SUB = 0x99E7ECF2;

    private TextView sub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        getWindow().setStatusBarColor(BG);

        String url = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_URL);
        ArrayList<String> more = getIntent() == null ? null
                : getIntent().getStringArrayListExtra(EXTRA_URLS);
        String title = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.isEmpty()) title = "资料";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6),
                Icons.dp(this, 14), Icons.dp(this, 4));

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView t = Icons.label(this, title, 20f, TEXT);
        Icons.bold(t);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(t);
        sub = Icons.label(this, "正在连蓝奏云…", 11.5f, SUB);
        sub.setIncludeFontPadding(false);
        sub.setSingleLine(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 4);
        titles.addView(sub, slp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        head.addView(titles, tlp);

        TextView dl = Icons.label(this, "下载中心", 12f, 0xFF9BD3A8);
        dl.setGravity(Gravity.CENTER);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(0x1F4CAF50);
        dbg.setCornerRadius(Icons.dp(this, 15));
        dl.setBackground(dbg);
        Icons.press(dl);
        dl.setOnClickListener(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        head.addView(dl, new LinearLayout.LayoutParams(Icons.dp(this, 76), Icons.dp(this, 30)));
        root.addView(head);

        CloudView cloud = new CloudView(this);
        cloud.setOnMeta((name, count) -> {
            String line = "蓝奏云";
            if (!TextUtils.isEmpty(name)) line += " · " + name;
            if (count > 0) line += " · 已列出 " + count + " 个文件";
            sub.setText(line);
        });
        FrameLayout body = new FrameLayout(this);
        body.addView(cloud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        cloud.open(url, more, title);
    }
}
