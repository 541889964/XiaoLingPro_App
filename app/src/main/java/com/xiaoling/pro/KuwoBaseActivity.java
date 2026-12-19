package com.xiaoling.pro;

import androidx.appcompat.app.AppCompatActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 酷我官方各页面共用：动态背景 + 单线程网络队列（串行跑，避免接口并发 429）。 */
public abstract class KuwoBaseActivity extends AppCompatActivity {

    protected BackdropVideo backdrop;
    protected final ExecutorService net = Executors.newSingleThreadExecutor();
    protected volatile boolean dead = false;

    protected void attachBackdrop() {
        backdrop = BackdropVideo.attach(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backdrop != null) backdrop.resume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (backdrop != null) backdrop.pause();
    }

    @Override
    protected void onDestroy() {
        dead = true;
        net.shutdownNow();
        super.onDestroy();
        if (backdrop != null) backdrop.release();
    }

    protected void bg(Runnable r) {
        if (dead || r == null) return;
        try {
            net.execute(() -> {
                if (!dead) r.run();
            });
        } catch (Throwable ignored) {
        }
    }

    protected void ui(Runnable r) {
        if (r == null) return;
        runOnUiThread(() -> {
            if (!dead && !isFinishing()) r.run();
        });
    }
}