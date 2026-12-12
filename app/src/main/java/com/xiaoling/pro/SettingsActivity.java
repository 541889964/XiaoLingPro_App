package com.xiaoling.pro;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Switch;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

public class SettingsActivity extends AppCompatActivity {

    private static final int REQ_OVERLAY = 201;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        Backdrop.apply(this);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        Switch swLeave = findViewById(R.id.swLeavePause);
        swLeave.setChecked(getSharedPreferences("app_prefs", MODE_PRIVATE)
                .getBoolean("pause_on_leave", true));
        swLeave.setOnCheckedChangeListener((b, on) -> getSharedPreferences("app_prefs", MODE_PRIVATE)
                .edit().putBoolean("pause_on_leave", on).apply());
        findViewById(R.id.btnAbout).setOnClickListener(v -> startActivity(new Intent(this, AuthorActivity.class)));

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