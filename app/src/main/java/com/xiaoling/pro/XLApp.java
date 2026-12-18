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

    private int started = 0;

    private void notifyUi(boolean foreground) {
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
        // 启动就在后台解压并加载内置离线中文语音包，第一次点桌宠/麦克风不用等下载或加载
        try {
            if (AiSettings.on(this, AiSettings.BUBBLE)) LocalAsr.get(this).prepare();
        } catch (Throwable ignored) {
        }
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