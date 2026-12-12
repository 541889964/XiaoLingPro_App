package com.xiaoling.pro;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;

import androidx.appcompat.app.AppCompatActivity;

public class SettingsActivity extends AppCompatActivity {

    private static final int REQ_OVERLAY = 201;
    private ActivityResultLauncher<Boolean> pickVideo;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        Backdrop.apply(this);

        pickVideo = registerForActivityResult(new GalleryContract(), uri -> {
            if (uri == null) return;
            getSharedPreferences("player_prefs", MODE_PRIVATE).edit()
                    .putString("folia_video", uri.toString()).apply();
            Toast.makeText(this, "视频底色已更新，去播放页切换 Folia 查看", Toast.LENGTH_LONG).show();
        });

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        Switch swLeave = findViewById(R.id.swLeavePause);
        swLeave.setChecked(getSharedPreferences("app_prefs", MODE_PRIVATE)
                .getBoolean("pause_on_leave", true));
        swLeave.setOnCheckedChangeListener((b, on) -> getSharedPreferences("app_prefs", MODE_PRIVATE)
                .edit().putBoolean("pause_on_leave", on).apply());
        findViewById(R.id.btnAbout).setOnClickListener(v -> startActivity(new Intent(this, AuthorActivity.class)));

        Switch swFolia = findViewById(R.id.swFolia);
        swFolia.setChecked(getSharedPreferences("player_prefs", MODE_PRIVATE)
                .getBoolean("folia_mode", false));
        swFolia.setOnCheckedChangeListener((b, on) -> {
            getSharedPreferences("player_prefs", MODE_PRIVATE).edit()
                    .putBoolean("folia_mode", on).apply();
            Toast.makeText(this, on ? "已切到 Folia 视频模式" : "已切回普通播放器",
                    Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnFoliaVideo).setOnClickListener(v -> pickVideo.launch(true));

        final TextView btnStyle = findViewById(R.id.btnLyricStyle);
        btnStyle.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle("悬浮歌词样式")
                .setItems(new String[]{"胶囊（默认）", "极简无底", "卡片带来源"}, (d, which) -> {
                    getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit()
                            .putInt("style", which).apply();
                    restartLyric();
                    btnStyle.setText("悬浮歌词样式 · " + (which == 0 ? "胶囊" : (which == 1 ? "极简" : "卡片")));
                })
                .show());

        findViewById(R.id.btnLyricAlpha).setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle("悬浮歌词背景")
                .setItems(new String[]{"几乎透明", "轻微磨砂", "明显一点"}, (d, which) -> {
                    int a = which == 0 ? 42 : (which == 1 ? 90 : 150);
                    getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit()
                            .putInt("bg_alpha", a).apply();
                    restartLyric();
                })
                .show());

        findViewById(R.id.btnBg).setOnClickListener(v -> {
            getSharedPreferences("wallpaper_prefs", MODE_PRIVATE).edit().clear().apply();
            stopService(new Intent(this, LyricService.class));
            Toast.makeText(this, "已重置，返回首页生效", Toast.LENGTH_SHORT).show();
        });

        final Switch sw = findViewById(R.id.swLyric);
        sw.setChecked(LyricService.canOverlay(this));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                if (LyricService.canOverlay(this)) {
                    startService(new Intent(this, LyricService.class));
                    Toast.makeText(this, "悬浮歌词已开启", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
                    startActivityForResult(
                            new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + getPackageName())), REQ_OVERLAY);
                }
            } else {
                stopService(new Intent(this, LyricService.class));
                Toast.makeText(this, "已关闭悬浮歌词", Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 改完悬浮歌词外观要重启一下服务才生效 */
    private void restartLyric() {
        if (LyricService.canOverlay(this)) {
            stopService(new Intent(this, LyricService.class));
            startService(new Intent(this, LyricService.class));
            Toast.makeText(this, "已应用，悬浮歌词马上更新", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "先打开桌面悬浮歌词", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Switch lk = findViewById(R.id.swLyricLock);
        lk.setChecked(LyricService.isLocked(this));
        lk.setOnCheckedChangeListener((b, on) -> {
            boolean now = LyricService.isLocked(this);
            if (now != on) LyricService.toggleLock(this);
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            Switch sw = findViewById(R.id.swLyric);
            boolean ok = LyricService.canOverlay(this);
            sw.setChecked(ok);
            if (ok) startService(new Intent(this, LyricService.class));
        }
    }
}