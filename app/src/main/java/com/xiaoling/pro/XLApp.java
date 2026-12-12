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

    private int started = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        MusicMeta.init(this);
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, Bundle b) {
            }

            @Override
            public void onActivityStarted(Activity a) {
                started++;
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

    private boolean pauseOnLeave() {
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