package com.xiaoling.pro;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;

/**
 * 全局生命周期：整个 App 退到后台（比如切去刷抖音）时，
 * 按设置在“立刻暂停”和“继续后台播放”之间切换。
 */
public class XLApp extends Application {

    /** App 是否在前台，悬浮歌词靠这个自己隐身 */
    public static final String ACTION_UI = "com.xiaoling.pro.UI_VISIBLE";
    /** 供桌宠等后台服务快速判断小灵界面是否在前台：不在前台就停掉桌宠待机动画，避免打游戏时后台占 CPU */
    public static volatile boolean uiForeground = false;

    private int started = 0;

    private void notifyUi(boolean foreground) {
        uiForeground = foreground;
        try {
            Intent i = new Intent(ACTION_UI);
            i.setPackage(getPackageName());
            i.putExtra("foreground", foreground);
            sendBroadcast(i);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Crash.markBoot();
        Crash.install(this);
        MusicMeta.init(this);
        RemoteConfig.init(this);
        DownloadCenter.init(this);
        GlassDrawable.load(this);
        // 桌宠语音助手默认内置并自动就位：已有悬浮窗权限就直接拉起，不需要用户去设置里手动开启
        PetBootstrap.ensureStarted(this);
        // 内置语音识别服务启动即就绪，第一次点桌宠/麦克风不用等加载
        try {
            if (AiSettings.on(this, AiSettings.BUBBLE)) LocalAsr.get(this).prepare();
        } catch (Throwable ignored) {
        }
        // Root 自动申请：首次启动/还没授权时自动拉起 Root 管理器弹窗；拿到权限后自动把无障碍服务也打开，
        // 这样 AI 控制手机同时拥有 Root + 无障碍两条通道。未安装 Root 时秒跳过，不会卡启动。
        RootShell.autoRequest(this, () -> new Thread(() -> {
            try {
                if (PetKeyAccessibilityService.isConnected()) return;
                boolean autoAcc = getSharedPreferences("app_prefs", MODE_PRIVATE)
                        .getBoolean("auto_enable_acc", true);
                if (!autoAcc) return;
                String r = SystemCtl.enableAccessibilityByRoot(getApplicationContext(), true);
                if (r != null && r.startsWith("已通过 Root 开启")) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                            android.widget.Toast.makeText(getApplicationContext(),
                                    "Root 已授权，已自动开启小灵的无障碍服务", android.widget.Toast.LENGTH_SHORT).show());
                }
            } catch (Throwable ignored) {
            }
        }, "root-bootstrap").start());
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, Bundle b) {
            }

            @Override
            public void onActivityStarted(Activity a) {
                started++;
                if (started == 1) notifyUi(true);
            }

            @Override
            public void onActivityResumed(Activity a) {
            }

            @Override
            public void onActivityPaused(Activity a) {
            }

            @Override
            public void onActivityStopped(Activity a) {
                started--;
                if (started <= 0) {
                    started = 0;
                    notifyUi(false);
                    if (pauseOnLeave()) pauseMusic();
                }
            }

            @Override
            public void onActivitySaveInstanceState(Activity a, Bundle b) {
            }

            @Override
            public void onActivityDestroyed(Activity a) {
            }
        });
    }

    /** 智能暂停开着的时候，切出去不停；只有关掉智能暂停、又勾了“切出就停”才停 */
    private boolean pauseOnLeave() {
        boolean smart = getSharedPreferences("app_prefs", MODE_PRIVATE)
                .getBoolean("smart_pause", true);
        if (smart) return false;
        return getSharedPreferences("app_prefs", MODE_PRIVATE)
                .getBoolean("pause_on_leave", true);
    }

    private void pauseMusic() {
        try {
            Intent i = new Intent(this, MusicService.class);
            i.setAction("PAUSE");
            startService(i);
        } catch (Exception ignored) {
        }
    }
}