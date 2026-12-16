package com.xiaoling.pro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Build;

/**
 * 智能暂停的决策层。
 *
 * 只回答一个问题：现在该不该停。
 * 「怎么停」（淡出、暂停、通知刷新）交给 Host 去做，这样这里不会有半行播放器代码。
 *
 * 管四种打断：
 *   1. 别的应用要抢音频焦点（来电、导航播报、短视频）
 *   2. 耳机 / 蓝牙断开——这个必须停，不然直接从外放喷出来
 *   3. 系统里有活跃录音（语音转文字这类不抢焦点，靠焦点发现不了）
 *   4. 用户手动暂停，不要被自动恢复覆盖
 */
public final class SmartGate {

    public interface Host {
        /** 现在是不是在放 */
        boolean playing();

        /** 淡出后暂停，reason 用作提示文案 */
        void holdFor(String reason);

        /** 打断解除，淡入恢复 */
        void release();
    }

    private final Context ctx;
    private final Host host;
    private final AudioManager audio;

    private boolean registered;
    private boolean pausedByGate;
    private boolean userPaused;      // 用户自己按了暂停，就别替他恢复
    private long lastTrigger;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) return;
            if (!on()) return;
            if (!host.playing()) return;
            pausedByGate = true;
            host.holdFor("耳机断开了，已帮你暂停");
        }
    };

    public SmartGate(Context ctx, Host host) {
        this.ctx = ctx.getApplicationContext();
        this.host = host;
        this.audio = (AudioManager) this.ctx.getSystemService(Context.AUDIO_SERVICE);
    }

    private boolean on() {
        return ctx.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
                .getBoolean("smart_pause", true);
    }

    public void attach() {
        if (registered) return;
        try {
            IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                ctx.registerReceiver(noisy, f);
            }
            registered = true;
        } catch (Exception ignored) {
        }
    }

    public void detach() {
        if (!registered) return;
        try {
            ctx.unregisterReceiver(noisy);
        } catch (Exception ignored) {
        }
        registered = false;
    }

    /** 用户手动暂停时告诉门卫一声，避免打断结束后又自己唱起来 */
    public void markUserPause() {
        userPaused = true;
        pausedByGate = false;
    }

    public void markUserPlay() {
        userPaused = false;
    }

    /** 音频焦点变化 */
    public void onFocus(int change) {
        if (!on()) return;
        if (change == AudioManager.AUDIOFOCUS_LOSS
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (!host.playing()) return;
            pausedByGate = true;
            host.holdFor(change == AudioManager.AUDIOFOCUS_LOSS
                    ? "别的应用要出声，已暂停" : "被打断了，稍后自动接上");
        } else if (change == AudioManager.AUDIOFOCUS_GAIN
                || change == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) {
            if (pausedByGate && !userPaused) {
                pausedByGate = false;
                host.release();
            }
        }
    }

    /** 录音检测：每 2 秒轮询一次，由 Service 驱动 */
    public void pollRecording() {
        if (!on() || Build.VERSION.SDK_INT < Build.VERSION_CODES.N || audio == null) return;
        long now = System.currentTimeMillis();
        if (now - lastTrigger < 1500) return;
        try {
            boolean recording = !audio.getActiveRecordingConfigurations().isEmpty();
            if (recording && host.playing() && !pausedByGate) {
                lastTrigger = now;
                pausedByGate = true;
                host.holdFor("检测到录音，已暂时静音");
            } else if (!recording && pausedByGate && !userPaused) {
                lastTrigger = now;
                pausedByGate = false;
                host.release();
            }
        } catch (Exception ignored) {
        }
    }
}