package com.xiaoling.pro;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

public class SettingsActivity extends AppCompatActivity {

    private static final int REQ_OVERLAY = 201;
    private ActivityResultLauncher<Boolean> pickVideo;
    private ActivityResultLauncher<String> pickVoiceSample;
    private BackdropVideo backdrop;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        Adaptive.indentPage(this, 18);
        backdrop = BackdropVideo.attach(this);

        pickVideo = registerForActivityResult(new GalleryContract(), uri -> {
            if (uri == null) return;
            getSharedPreferences("player_prefs", MODE_PRIVATE).edit()
                    .putString("folia_video", uri.toString()).apply();
            Toast.makeText(this, "视频底色已更新，去播放页切换 Folia 查看", Toast.LENGTH_LONG).show();
        });

        pickVoiceSample = registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (uri == null) return;
            final TextView btn = findViewById(R.id.btnVoiceSample);
            if (btn != null) btn.setText("朗读音色 · 正在分析导入的音频…");
            VoiceProfile.importSample(this, uri, new VoiceProfile.Callback() {
                @Override public void onDone(VoiceProfile p, String summary) {
                    if (isFinishing() || isDestroyed()) return;
                    refreshVoiceSampleLabel();
                    Toast.makeText(SettingsActivity.this, summary + "，现在对她说句话就能听到", Toast.LENGTH_LONG).show();
                }
                @Override public void onError(String message) {
                    if (isFinishing() || isDestroyed()) return;
                    refreshVoiceSampleLabel();
                    Toast.makeText(SettingsActivity.this, "导入失败：" + message, Toast.LENGTH_LONG).show();
                }
            });
        });

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        // 现在默认智能暂停：靠音频焦点和录音状态判断，不再“切出去就停”
        Switch swLeave = findViewById(R.id.swLeavePause);
        swLeave.setChecked(getSharedPreferences("app_prefs", MODE_PRIVATE)
                .getBoolean("smart_pause", true));
        swLeave.setOnCheckedChangeListener((b, on) -> getSharedPreferences("app_prefs", MODE_PRIVATE)
                .edit().putBoolean("smart_pause", on).apply());
        findViewById(R.id.btnAbout).setOnClickListener(v -> startActivity(new Intent(this, AuthorActivity.class)));
        findViewById(R.id.btnWeekly).setOnClickListener(v -> WeeklyReport.show(this));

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
        final TextView btnVoice = findViewById(R.id.btnVoiceSample);
        if (btnVoice != null) {
            refreshVoiceSampleLabel();
            btnVoice.setOnClickListener(v -> Sheet.show(this, "朗读音色",
                    new String[]{"music", "reload", "refresh"},
                    new String[]{"导入音频（变成音频里的声音，带情感起伏）", "恢复默认神经女声", "当前：" + VoiceProfile.describe(this)},
                    which -> {
                        if (which == 0) {
                            pickVoiceSample.launch("audio/*");
                        } else if (which == 1) {
                            VoiceProfile.reset(this);
                            refreshVoiceSampleLabel();
                            Toast.makeText(this, "已恢复默认晓晓神经女声", Toast.LENGTH_SHORT).show();
                        }
                    }));
            btnVoice.setOnLongClickListener(v -> {
                pickVoiceSample.launch("audio/*");
                return true;
            });
        }


        Switch swShake = findViewById(R.id.swShake);
        swShake.setChecked(getSharedPreferences("app_prefs", MODE_PRIVATE)
                .getBoolean("shake_on", true));
        swShake.setOnCheckedChangeListener((b, on) -> getSharedPreferences("app_prefs", MODE_PRIVATE)
                .edit().putBoolean("shake_on", on).apply());

        final TextView btnStyle = findViewById(R.id.btnLyricStyle);
        btnStyle.setText("悬浮歌词样式 · " + LyricService.styleLabel(
                getSharedPreferences("lyric_prefs", MODE_PRIVATE).getInt("style", 0)));
        btnStyle.setOnClickListener(v -> Sheet.show(this, "桌面歌词样式",
                new String[]{"dot", "layers", "album"},
                new String[]{"胶囊双行（底部进度）", "极简单行（纯逐字染色）", "卡片（带来源）"},
                which -> {
                    getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit()
                            .putInt("style", which).apply();
                    restartLyric();
                    btnStyle.setText("悬浮歌词样式 · " + LyricService.styleLabel(which));
                }));

        final TextView btnAlpha = findViewById(R.id.btnLyricAlpha);
        final String[] alphaLabels = {"轻透", "磨砂", "厚一些"};
        int alphaNow = getSharedPreferences("lyric_prefs", MODE_PRIVATE).getInt("bg_alpha", 168);
        btnAlpha.setText("悬浮歌词背景 · " + alphaLabels[alphaNow <= 130 ? 0 : (alphaNow <= 186 ? 1 : 2)]);
        btnAlpha.setOnClickListener(v -> Sheet.show(this, "悬浮歌词背景",
                new String[]{"dot", "layers", "grid"}, alphaLabels,
                which -> {
                    int a = which == 0 ? 112 : (which == 1 ? 160 : 210);
                    getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit()
                            .putInt("bg_alpha", a).apply();
                    btnAlpha.setText("悬浮歌词背景 · " + alphaLabels[which]);
                    restartLyric();
                }));

        final TextView btnDim = findViewById(R.id.btnDim);
        final int dimLevel = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                .getInt("dim_level", 1);
        btnDim.setText("壁纸压暗 · " + (dimLevel == 0 ? "跟随壁纸" : (dimLevel == 1 ? "标准" : "加强")));
        btnDim.setOnClickListener(v -> Sheet.show(this, "壁纸压暗", new String[]{"sun", "layers", "grid"},
                new String[]{"跟随壁纸亮度（推荐）", "标准压暗", "加强压暗"},
                which -> {
                    getSharedPreferences("wallpaper_prefs", MODE_PRIVATE).edit()
                            .putInt("dim_level", which).apply();
                    btnDim.setText("壁纸压暗 · " + (which == 0 ? "跟随壁纸" : (which == 1 ? "标准" : "加强")));
                    Toast.makeText(this, "返回首页生效", Toast.LENGTH_SHORT).show();
                }));

        // ---- 液态玻璃：浓淡 / 圆角 ----
        final TextView btnGlassAlpha = findViewById(R.id.btnGlassAlpha);
        final String[] gAlphaLabels = {"清淡", "标准", "浓重"};
        int gAlpha = getSharedPreferences("glass_prefs", MODE_PRIVATE).getInt("alpha", 1);
        btnGlassAlpha.setText("液态玻璃浓淡 · " + gAlphaLabels[Math.max(0, Math.min(2, gAlpha))]);
        btnGlassAlpha.setOnClickListener(v -> Sheet.show(this, "玻璃浓淡",
                new String[]{"layers", "layers", "layers"}, gAlphaLabels,
                which -> {
                    getSharedPreferences("glass_prefs", MODE_PRIVATE).edit()
                            .putInt("alpha", which).apply();
                    GlassDrawable.load(this);
                    GlassDrawable.invalidateTree(findViewById(android.R.id.content));
                    btnGlassAlpha.setText("液态玻璃浓淡 · " + gAlphaLabels[which]);
                    Toast.makeText(this, "已应用", Toast.LENGTH_SHORT).show();
                }));

        final TextView btnGlassRadius = findViewById(R.id.btnGlassRadius);
        final String[] gRadLabels = {"小圆角", "标准", "大圆角"};
        final float[] gRadValues = {0.7f, 1f, 1.3f};
        float gRad = getSharedPreferences("glass_prefs", MODE_PRIVATE).getFloat("radius", 1f);
        int gRadIdx = Math.abs(gRad - 0.7f) < 0.01f ? 0 : (Math.abs(gRad - 1.3f) < 0.01f ? 2 : 1);
        btnGlassRadius.setText("液态玻璃圆角 · " + gRadLabels[gRadIdx]);
        btnGlassRadius.setOnClickListener(v -> Sheet.show(this, "玻璃圆角",
                new String[]{"grid", "grid", "grid"}, gRadLabels,
                which -> {
                    getSharedPreferences("glass_prefs", MODE_PRIVATE).edit()
                            .putFloat("radius", gRadValues[which]).apply();
                    GlassDrawable.load(this);
                    GlassDrawable.invalidateTree(findViewById(android.R.id.content));
                    btnGlassRadius.setText("液态玻璃圆角 · " + gRadLabels[which]);
                    Toast.makeText(this, "已应用", Toast.LENGTH_SHORT).show();
                }));

        final TextView btnNotify = findViewById(R.id.btnNotify);
        boolean notifyOn = true;
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            notifyOn = nm != null && nm.areNotificationsEnabled();
        } catch (Exception ignored) {
        }
        btnNotify.setText(notifyOn ? "通知栏权限 · 已开启" : "通知栏权限 · 已关闭，点这里去开");
        btnNotify.setOnClickListener(v -> {
            try {
                android.content.Intent i = new android.content.Intent(
                        Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(i);
            } catch (Exception e) {
                try {
                    startActivity(new android.content.Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {
                }
            }
        });

        android.widget.Switch swIsland = findViewById(R.id.swIsland);
        swIsland.setChecked(getSharedPreferences("lyric_prefs", MODE_PRIVATE)
                .getBoolean("island_on", true));
        swIsland.setOnCheckedChangeListener((b, on) -> {
            if (on && !LyricService.canOverlay(this)) {
                Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
                swIsland.setChecked(false);
                startActivityForResult(
                        new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())), REQ_OVERLAY);
                return;
            }
            LyricService.setIslandEnabled(this, on);
            Toast.makeText(this, on ? "灵动岛已打开" : "灵动岛已关闭", Toast.LENGTH_SHORT).show();
        });

        android.widget.Switch swIslandLyric = findViewById(R.id.swIslandLyric);
        swIslandLyric.setChecked(getSharedPreferences("lyric_prefs", MODE_PRIVATE)
                .getBoolean("island_lyric", false));
        swIslandLyric.setOnCheckedChangeListener((b, on) -> {
            getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit()
                    .putBoolean("island_lyric", on).apply();
            if (LyricService.canOverlay(this)) {
                startService(new Intent(this, LyricService.class));
            }
            Toast.makeText(this, on ? "歌词已移入灵动岛，桌面歌词窗收起" : "歌词回到桌面浮窗",
                    Toast.LENGTH_SHORT).show();
        });

        // ---- 悬浮歌词位置：上下 / 左右 ----
        final TextView btnPos = findViewById(R.id.btnLyricPos);
        final String[] vLabels = {"靠上（避开状态栏）", "偏上", "中间", "偏下（默认）", "靠下（避让键盘）"};
        final int[] vPct = {6, 26, 44, 64, 82};
        btnPos.setText("悬浮歌词上下位置 · " + vLabels[posIndex(getSharedPreferences(
                "lyric_prefs", MODE_PRIVATE).getInt("y_pct", 64))]);
        btnPos.setOnClickListener(v -> Sheet.show(this, "悬浮歌词上下位置",
                new String[]{"layers", "layers", "layers", "layers", "layers"}, vLabels,
                which -> {
                    getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit()
                            .putInt("y_pct", vPct[which]).remove("y").apply();
                    btnPos.setText("悬浮歌词上下位置 · " + vLabels[which]);
                    restartLyric();
                }));

        final TextView btnAlign = findViewById(R.id.btnLyricAlign);
        final String[] hLabels = {"靠左（默认）", "居中", "靠右"};
        int savedAlign = getSharedPreferences("lyric_prefs", MODE_PRIVATE).getInt("align", -1);
        if (savedAlign < 0) {
            savedAlign = hIndex(getSharedPreferences("lyric_prefs", MODE_PRIVATE).getInt("x_pct", 2));
        }
        btnAlign.setText("悬浮歌词左右位置 · " + hLabels[Math.max(0, Math.min(2, savedAlign))]);
        btnAlign.setOnClickListener(v -> Sheet.show(this, "悬浮歌词左右位置",
                new String[]{"grid", "grid", "grid"}, hLabels,
                which -> {
                    // 按真实屏幕宽度精确贴左/居中/贴右，不再用写死的 2/34/66 百分比被夹回左边
                    getSharedPreferences("lyric_prefs", MODE_PRIVATE).edit()
                            .putInt("align", which).remove("x").remove("x_pct").apply();
                    btnAlign.setText("悬浮歌词左右位置 · " + hLabels[which]);
                    restartLyric();
                }));

        // ---- 检查更新 ----
        final TextView btnUpdate = findViewById(R.id.btnUpdate);
        btnUpdate.setText("检查更新 · 当前 v" + BuildConfig.VERSION_NAME);
        btnUpdate.setOnClickListener(v -> {
            btnUpdate.setText("检查更新 · 正在检查…");
            UpdateChecker.check(this, false);
            btnUpdate.postDelayed(() -> btnUpdate.setText("检查更新 · 当前 v"
                    + BuildConfig.VERSION_NAME), 2600);
        });

        findViewById(R.id.btnChangelog).setOnClickListener(v -> UpdateChecker.showChangelog(this));

        // 只有真崩过才把这一行露出来，平时不占地方
        final TextView btnCrash = findViewById(R.id.btnCrash);
        if (btnCrash != null) {
            final boolean crashed = Crash.has(this);
            btnCrash.setVisibility(crashed ? android.view.View.VISIBLE : android.view.View.GONE);
            if (crashed) {
                btnCrash.setText("上次崩溃记录 · 点开看看");
                btnCrash.setOnClickListener(v -> GlassDialog.make(SettingsActivity.this)
                        .icon("layers")
                        .title("上次崩溃记录")
                        .message(Crash.read(SettingsActivity.this))
                        .secondary("清空", d -> {
                            Crash.clear(SettingsActivity.this);
                            btnCrash.setVisibility(android.view.View.GONE);
                        })
                        .primary("我知道了", null)
                        .show());
            }
        }

        findViewById(R.id.btnBg).setOnClickListener(v -> {
            WallpaperUtil.clearCachedFiles(this);
            getSharedPreferences("wallpaper_prefs", MODE_PRIVATE).edit().clear().apply();
            stopService(new Intent(this, LyricService.class));
            Toast.makeText(this, "已重置，返回后生效", Toast.LENGTH_SHORT).show();
            // 直接关闭设置页，回到主页时 onResume 会按默认背景重铺，无需退出 App
            v.postDelayed(this::finish, 350);
        });

        final Switch sw = findViewById(R.id.swLyric);
        sw.setChecked(LyricService.isEnabled(this));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                if (LyricService.canOverlay(this)) {
                    LyricService.enable(this);
                    Toast.makeText(this, "悬浮歌词已开启", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
                    startActivityForResult(
                            new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + getPackageName())), REQ_OVERLAY);
                }
            } else {
                LyricService.disable(this);
                Toast.makeText(this, "已关闭悬浮歌词", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static int posIndex(int pct) {
        if (pct <= 12) return 0;
        if (pct <= 34) return 1;
        if (pct <= 52) return 2;
        if (pct <= 72) return 3;
        return 4;
    }

    private static int hIndex(int pct) {
        if (pct <= 12) return 0;
        if (pct <= 50) return 1;
        return 2;
    }

    /** 改完悬浮歌词外观要重启一下服务才生效；但绝不把用户已经关掉的歌词强行打开。 */
    private void restartLyric() {
        if (!LyricService.canOverlay(this)) {
            Toast.makeText(this, "先授予悬浮窗权限，再应用悬浮歌词样式", Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.SharedPreferences lp = getSharedPreferences("lyric_prefs", MODE_PRIVATE);
        boolean lyricOn = lp.getBoolean("enabled", false) && !lp.getBoolean("closed", false);
        boolean islandOn = lp.getBoolean("island_on", true);
        if (!lyricOn && !islandOn) {
            Toast.makeText(this, "样式已保存，开启悬浮歌词或灵动岛后生效", Toast.LENGTH_SHORT).show();
            return;
        }
        stopService(new Intent(this, LyricService.class));
        startService(new Intent(this, LyricService.class));
        Toast.makeText(this, "已应用，悬浮歌词马上更新", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backdrop != null) backdrop.resume();
        Switch lk = findViewById(R.id.swLyricLock);
        lk.setChecked(LyricService.isLocked(this));
        lk.setOnCheckedChangeListener((b, on) -> {
            boolean now = LyricService.isLocked(this);
            if (now != on) LyricService.toggleLock(this);
        });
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

    private void refreshVoiceSampleLabel() {
        TextView btn = findViewById(R.id.btnVoiceSample);
        if (btn == null) return;
        btn.setText("朗读音色 · " + VoiceProfile.describe(this) + "（点按导入）");
    }
}