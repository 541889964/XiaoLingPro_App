package com.xiaoling.pro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;

/**
 * 智能暂停的决策层（12.26.5 状态机重做）。
 *
 * 只回答一个问题：现在该不该停；「怎么停」交给 Host。
 *
 * 管四种打断，并且每一种都独立记状态、互不误伤：
 *   1. 别的应用抢音频焦点：短暂打断（LOSS_TRANSIENT）淡出暂停，焦点还回来才恢复；
 *      导航播报这类 CAN_DUCK 只压低音量（0.22），不整首停；
 *      短暂打断超过 7 秒没等到 GAIN（对方忘了还焦点）自动恢复，不再一停到底。
 *   2. 耳机 / 蓝牙断开（ACTION_AUDIO_BECOMING_NOISY）：停，必须用户自己再点播放。
 *   3. 系统里有别的应用在真实录音（语音输入等）：连续两次确认才暂停，避免系统瞬时占用误触发；
 *      录音结束才恢复；用户手动点播放后本次录音不再抢停（尊重用户）。
 *   4. 用户手动暂停：任何自动恢复都不得覆盖。
 *
 * 修掉的旧问题：
 *  - 焦点暂停与录音暂停共用一个 pausedByGate：焦点被抢刚停，录音轮询看到「没在录音」立刻把歌恢复了；
 *  - 任何录音配置都算录音：系统投屏/提示音采集也会把音乐吓停，现在只看麦克风类音源；
 *  - 系统自动暂停后耳机重连不恢复、或一直在闪避没有音量的状态。
 */
public final class SmartGate {

    public interface Host {
        /** 现在是不是在放 */
        boolean playing();

        /** 淡出后暂停，reason 用作提示文案 */
        void holdFor(String reason);

        /** 打断解除，淡入恢复 */
        void release();

        /** 短暂闪避（导航播报等）：duck=true 降到约 22%，false 恢复原音量 */
        void duck(boolean duck);
    }

    private static final long CHECK_EVERY_MS = 650;
    private static final long TRANSIENT_TIMEOUT_MS = 7000;

    private final Context ctx;
    private final Host host;
    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean registered;
    private boolean gateHeld;          // 当前是「我们」让它停的
    private boolean userPaused;        // 用户自己按了暂停，就别替他恢复
    private boolean holdFocus;         // 音频焦点打断中
    private boolean holdRecord;        // 别的应用录音中
    private boolean holdNoisy;         // 耳机断开导致停（只能用户手动恢复）
    private boolean ducking;           // 正在闪避中
    private int recSeen;               // 连续检测到录音的次数；负值 = 用户已覆盖本次录音
    private long lastCheck;

    private final Runnable focusTimeout = () -> {
        if (!holdFocus || userPaused) return;
        holdFocus = false;
        maybeRelease();
    };

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) return;
            if (!on() || !host.playing()) return;
            holdNoisy = true;
            hold("耳机断开了，已帮你暂停");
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
        handler.removeCallbacks(focusTimeout);
        if (!registered) return;
        try {
            ctx.unregisterReceiver(noisy);
        } catch (Exception ignored) {
        }
        registered = false;
    }

    /** 用户手动暂停：清空所有打断状态，避免打断结束后又自己唱起来 */
    public void markUserPause() {
        userPaused = true;
        gateHeld = false;
        holdFocus = false;
        holdRecord = false;
        holdNoisy = false;
        recSeen = 0;
        handler.removeCallbacks(focusTimeout);
    }

    /** 用户手动播放：用户意图优先，本次录音/旧打断不再压着 */
    public void markUserPlay() {
        userPaused = false;
        gateHeld = false;
        holdFocus = false;
        holdRecord = false;
        holdNoisy = false;
        recSeen = -1;                 // 本次仍在进行的录音不再自动暂停音乐（录音停下后归零）
        handler.removeCallbacks(focusTimeout);
        if (ducking) restoreDuck();
    }

    private void restoreDuck() {
        ducking = false;
        try {
            host.duck(false);
        } catch (Exception ignored) {
        }
    }

    private void hold(String reason) {
        if (!on()) return;
        if (gateHeld) return;
        gateHeld = true;
        host.holdFor(reason);
    }

    /** 所有打断都解除，且不是用户自己暂停的，才恢复 */
    private void maybeRelease() {
        if (!gateHeld || userPaused) return;
        if (holdFocus || holdRecord || holdNoisy) return;
        gateHeld = false;
        host.release();
    }

    /** 音频焦点变化 */
    public void onFocus(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (!on()) return;
            if (host.playing() && !ducking) {
                ducking = true;
                try {
                    host.duck(true);
                } catch (Exception ignored) {
                }
            }
            return;
        }
        if (change == AudioManager.AUDIOFOCUS_LOSS
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (!on()) return;
            if (!host.playing()) return;
            if (ducking) restoreDuck();
            holdFocus = true;
            if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                handler.removeCallbacks(focusTimeout);
                handler.postDelayed(focusTimeout, TRANSIENT_TIMEOUT_MS);
                hold("被打断了，稍后自动接上");
            } else {
                handler.removeCallbacks(focusTimeout);
                hold("别的应用要出声，已暂停");
            }
        } else if (change == AudioManager.AUDIOFOCUS_GAIN
                || change == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) {
            if (ducking) restoreDuck();
            if (holdFocus) {
                holdFocus = false;
                handler.removeCallbacks(focusTimeout);
                maybeRelease();
            }
        }
    }

    /** 录音检测：由 Service 的 ticker 驱动（约每 510ms 调一次，内部再节流） */
    public void pollRecording() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || audio == null) return;
        if (!on()) {
            // 开关被关掉：如果之前是录音让它停的，把状态清掉
            if (holdRecord) {
                holdRecord = false;
                recSeen = 0;
                maybeRelease();
            }
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastCheck < CHECK_EVERY_MS) return;
        lastCheck = now;
        boolean rec;
        try {
            rec = isRealRecording(audio.getActiveRecordingConfigurations());
        } catch (Exception e) {
            return;
        }
        if (rec) {
            // recSeen<0：用户手动播放已经覆盖本次录音，保持抑制，直到录音真正结束（rec=false 归零）
            if (recSeen >= 0) recSeen++;
            if (recSeen >= 2 && !holdRecord) {
                if (host.playing()) {
                    holdRecord = true;
                    hold("检测到录音，已暂时静音");
                }
            }
        } else {
            recSeen = 0;
            if (holdRecord) {
                holdRecord = false;
                maybeRelease();
            }
        }
    }

    /** 只把「别的应用在用麦克风」当录音；排除自己、排除系统内录/投屏采集，避免误暂停 */
    private boolean isRealRecording(List<AudioRecordingConfiguration> list) {
        if (list == null || list.isEmpty()) return false;
        String self = ctx.getPackageName();
        for (AudioRecordingConfiguration cfg : list) {
            if (cfg == null) continue;
            String pkg = null;
            int source = -1;
            try {
                if (Build.VERSION.SDK_INT >= 24) {
                    pkg = cfg.getClientPackageName();
                    source = cfg.getClientAudioSource();
                }
            } catch (Exception ignored) {
            }
            if (pkg != null && pkg.equals(self)) continue;
            // 音频回放采集（录屏内录、投屏）不是麦克风录音，不打断音乐
            if (source == MediaRecorder.AudioSource.REMOTE_SUBMIX) continue;
            if (source >= 1998) continue;   // FM_TUNER / ECHO_REFERENCE 等系统源
            if (source == MediaRecorder.AudioSource.MIC
                    || source == MediaRecorder.AudioSource.DEFAULT
                    || source == MediaRecorder.AudioSource.VOICE_RECOGNITION
                    || source == MediaRecorder.AudioSource.VOICE_COMMUNICATION
                    || source == MediaRecorder.AudioSource.CAMCORDER
                    || source == MediaRecorder.AudioSource.UNPROCESSED
                    || source == MediaRecorder.AudioSource.VOICE_CALL
                    || source == 10 /* VOICE_PERFORMANCE */) {
                return true;
            }
        }
        return false;
    }
}