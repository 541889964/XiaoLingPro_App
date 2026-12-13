package com.xiaoling.pro;

import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;

/**
 * 推荐壁纸预览页：先解析出直链，进这里预览（视频循环播放 / 图集与动图直接显示），
 * 确认后再下载设为背景。进入即代表候选直链已经过可达性校验。
 */
public class WallpaperPreviewActivity extends AppCompatActivity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TYPE = "type";   // video / image
    public static final String EXTRA_TITLE = "title";

    private VideoBackdropView videoLayer;
    private ImageView imageLayer;
    private TextView btnApply;
    private String url;
    private boolean video;
    private boolean applying;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        url = getIntent().getStringExtra(EXTRA_URL);
        video = "video".equals(getIntent().getStringExtra(EXTRA_TYPE));
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.isEmpty()) title = "推荐壁纸";

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0E0B10);

        if (video) {
            videoLayer = new VideoBackdropView(this);
            videoLayer.setContain(false);
            videoLayer.setVideo(Uri.parse(url));
            videoLayer.play();
            root.addView(videoLayer, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            imageLayer = new ImageView(this);
            imageLayer.setScaleType(ImageView.ScaleType.CENTER_CROP);
            root.addView(imageLayer, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            Glide.with(this).load(url).into(imageLayer);
        }

        // 顶部返回栏
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Icons.dp(this, 16), Icons.dp(this, 40), Icons.dp(this, 16), Icons.dp(this, 16));
        TextView back = new TextView(this);
        back.setText("←");
        back.setTextColor(0xFFFFFFFF);
        back.setTextSize(20);
        back.setGravity(Gravity.CENTER);
        back.setWidth(Icons.dp(this, 40));
        back.setHeight(Icons.dp(this, 40));
        Glass.apply(back, 20);
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(0xFFFFFFFF);
        tvTitle.setTextSize(17);
        tvTitle.setPadding(Icons.dp(this, 14), 0, 0, 0);
        top.addView(tvTitle);
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        root.addView(top, topLp);

        // 底部操作面板
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Icons.dp(this, 20), Icons.dp(this, 18),
                Icons.dp(this, 20), Icons.dp(this, 26));
        Glass.apply(panel, 26);

        TextView desc = new TextView(this);
        desc.setText(video ? "动态壁纸 · 循环预览" : "静态图集 / 动图 · 预览");
        desc.setTextSize(12);
        desc.setTextColor(0x99F0D6C6);
        panel.addView(desc);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, Icons.dp(this, 16), 0, 0);

        TextView btnCancel = new TextView(this);
        btnCancel.setText("取消");
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setTextSize(14);
        btnCancel.setTextColor(0xFFF7F0EB);
        btnCancel.setHeight(Icons.dp(this, 48));
        Glass.apply(btnCancel, 18);
        Icons.press(btnCancel);
        btnCancel.setOnClickListener(v -> finish());

        btnApply = new TextView(this);
        btnApply.setText("设为背景");
        btnApply.setGravity(Gravity.CENTER);
        btnApply.setTextSize(14);
        btnApply.setTextColor(0xFF1D130C);
        btnApply.setHeight(Icons.dp(this, 48));
        btnApply.setBackgroundResource(R.drawable.bg_btn_primary);
        Icons.press(btnApply);
        btnApply.setOnClickListener(v -> apply());

        btns.addView(btnCancel, weightLp(1, Icons.dp(this, 12)));
        btns.addView(btnApply, weightLp(1, 0));
        panel.addView(btns);

        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        root.addView(panel, panelLp);

        setContentView(root);
    }

    private LinearLayout.LayoutParams weightLp(float weight, int marginEnd) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, Icons.dp(this, 48), weight);
        lp.rightMargin = marginEnd;
        return lp;
    }

    private void apply() {
        if (applying || url == null || url.isEmpty()) return;
        applying = true;
        btnApply.setText("正在应用…");
        btnApply.setEnabled(false);
        new Thread(() -> {
            try {
                // 落盘前再校验一次直链，失效就不写本机
                if (!DouyinParser.reachable(url, 8000)) {
                    throw new Exception("链接已失效，换一条试试");
                }
                WallpaperUtil.importRemote(this, url, video);
                runOnUiThread(() -> {
                    Toast.makeText(this, "已设为背景", Toast.LENGTH_SHORT).show();
                    finish();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    applying = false;
                    btnApply.setText("设为背景");
                    btnApply.setEnabled(true);
                    Toast.makeText(this, "设置失败：" + (e.getMessage() == null ? "" : e.getMessage()),
                            Toast.LENGTH_SHORT).show();
                });
            }
        }).start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (videoLayer != null) videoLayer.pause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (videoLayer != null) videoLayer.resume();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (videoLayer != null) videoLayer.release();
    }
}
