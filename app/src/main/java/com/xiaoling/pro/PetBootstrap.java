package com.xiaoling.pro;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;

/**
 * 桌宠语音助手的「无感就绪」引导：
 * - 默认自动开启，不需要去设置里拨任何开关；
 * - App 一打开/回到前台就自动拉起桌宠服务；
 * - 缺少「显示在其他应用上层」时只自动引导一次，授权回来立即自动启动；
 * - 麦克风权限随后自动申请一次，之后点桌宠直接开口说话。
 */
public final class PetBootstrap {

    private static final String PREFS = "ai_bubble_pos";
    private static final String ASKED_OVERLAY = "overlay_asked_v2";
    private static final String ASKED_MIC = "mic_asked_v2";
    private static final int REQ_MIC_BOOT = 9301;

    private PetBootstrap() {
    }

    /** 仅当桌宠开关开着且已有悬浮窗权限时拉起服务。 */
    public static void ensureStarted(Context c) {
        if (c == null) return;
        try {
            if (!AiSettings.on(c, AiSettings.BUBBLE)) return;
            if (!Settings.canDrawOverlays(c)) return;
            if (AiBubbleService.isRunning()) return;
            c.startService(new Intent(c, AiBubbleService.class));
        } catch (Exception ignored) {
        }
    }

    /** 在 Activity 前台调用：自动启动桌宠，首次自动引导系统权限，不再需要手动拨开关。 */
    public static void onForeground(final Activity a) {
        if (a == null || a.isFinishing()) return;
        if (!AiSettings.on(a, AiSettings.BUBBLE)) return;
        if (Settings.canDrawOverlays(a)) {
            ensureStarted(a);
            requestMicOnce(a);
            return;
        }
        final SharedPreferences sp = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(ASKED_OVERLAY, false)) return;
        sp.edit().putBoolean(ASKED_OVERLAY, true).apply();
        try {
            new AlertDialog.Builder(a, R.style.GlassDialog)
                    .setTitle("让小灵桌宠自动就位")
                    .setMessage("点一下桌宠就能直接说话，说完再点一下或按住松开就发送；拖动它会撒娇、歪头、落地 Q 弹，全程不会打开聊天窗或输入法。\n\n首次使用只需要在系统里允许「显示在其他应用上层」，回来后桌宠和语音会自动开启。")
                    .setPositiveButton("去开启", (d, w) -> launchOverlaySettings(a))
                    .setNegativeButton("稍后", null)
                    .show();
        } catch (Exception e) {
            launchOverlaySettings(a);
        }
    }

    public static void launchOverlaySettings(Activity a) {
        try {
            SharedPreferences sp = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit().putBoolean(ASKED_OVERLAY, true).apply();
            a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + a.getPackageName())));
        } catch (Exception ignored) {
        }
    }

    private static void requestMicOnce(Activity a) {
        try {
            if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return;
            SharedPreferences sp = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (sp.getBoolean(ASKED_MIC, false)) return;
            sp.edit().putBoolean(ASKED_MIC, true).apply();
            a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_BOOT);
        } catch (Exception ignored) {
        }
    }
}