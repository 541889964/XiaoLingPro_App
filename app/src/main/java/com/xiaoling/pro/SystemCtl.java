package com.xiaoling.pro;

import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 小灵的系统级操作能力：系统媒体键、系统音量、屏幕亮度、手电筒、系统设置面板、
 * 系统应用和无障碍全局动作。
 *
 * 能直接做的直接做（媒体键 / 媒体音量 / 手电筒 / 亮度），系统禁止普通 App 直接改的
 * （Wi-Fi、蓝牙开关、免打扰等）就明确打开对应的系统设置页，不吹牛说已经改了。
 */
public final class SystemCtl {

    private static final String SP = "sys_ctl";
    private static final String K_VOL_BEFORE_MUTE = "vol_before_mute";
    private static final String K_TORCH = "torch_on";

    private SystemCtl() {
    }

    // ==================== [SYSTEM] 动作入口 ====================

    /** 执行 [SYSTEM]xxx[/SYSTEM] 动作，返回到模型/用户看得懂的结果。 */
    public static String handle(Context ctx, String arg) {
        if (ctx == null) return "系统操作不可用";
        String raw = arg == null ? "" : arg.trim();
        String k = raw.toLowerCase(Locale.ROOT).replace("：", ":").trim();
        if (k.isEmpty()) return "没听清要做什么系统操作";

        if (k.startsWith("media:") || k.startsWith("media ")) {
            return mediaKey(ctx, k.substring(k.indexOf(':') > 0 ? k.indexOf(':') + 1 : 6).trim());
        }
        if (k.startsWith("volume:") || k.startsWith("volume ")) {
            return systemVolume(ctx, afterColon(k));
        }
        if (k.startsWith("brightness:") || k.startsWith("brightness ")) {
            return brightness(ctx, afterColon(k));
        }
        if (k.startsWith("torch:") || k.startsWith("torch ")) {
            return torch(ctx, afterColon(k));
        }
        if (k.startsWith("panel:") || k.startsWith("panel ")) {
            return openPanel(ctx, afterColon(k));
        }
        if (k.startsWith("app:") || k.startsWith("app ")) {
            return openSystemApp(ctx, afterColon(k));
        }
        if (k.startsWith("global:") || k.startsWith("global ")) {
            return globalAction(ctx, afterColon(k));
        }
        if (k.startsWith("root:") || k.startsWith("root ") || k.startsWith("shell:")) {
            return rootCommand(ctx, afterColon(raw));
        }
        if (k.startsWith("freeze:") || k.startsWith("freeze ") || k.startsWith("disable_app:") || k.startsWith("冻结")) {
            return setAppFrozen(ctx, stripPrefix(raw, new String[]{"freeze:", "freeze ", "disable_app:", "冻结"}), true);
        }
        if (k.startsWith("unfreeze:") || k.startsWith("unfreeze ") || k.startsWith("enable_app:") || k.startsWith("解冻") || k.startsWith("恢复应用")) {
            return setAppFrozen(ctx, stripPrefix(raw, new String[]{"unfreeze:", "unfreeze ", "enable_app:", "解冻", "恢复应用"}), false);
        }
        if (k.startsWith("clear_data:") || k.startsWith("clear_data ") || k.startsWith("清空应用数据")) {
            return clearAppData(ctx, stripPrefix(raw, new String[]{"clear_data:", "clear_data ", "清空应用数据"}));
        }
        if (k.startsWith("grant:") || k.startsWith("grant ") || k.startsWith("revoke:") || k.startsWith("revoke ")) {
            boolean grant = k.startsWith("grant");
            // 权限名区分大小写（如 android.permission.RECORD_AUDIO），这里必须保留原始大小写
            String rest = raw.replaceFirst("(?i)^(grant|revoke)[:： ]\\s*", "").trim();
            return permissionGrant(ctx, rest, grant);
        }
        if (k.startsWith("anim:") || k.startsWith("anim ") || k.startsWith("动画")) {
            return animationScale(ctx, afterColon(k).isEmpty() ? raw.replace("动画", "").trim() : afterColon(k));
        }
        if (k.startsWith("dark:") || k.startsWith("dark ") || k.startsWith("night:") || k.startsWith("night ") || k.startsWith("深色模式") || k.startsWith("夜间模式")) {
            String a = afterColon(k);
            if (a.isEmpty()) a = raw.replaceFirst("^(深色模式|夜间模式)[:： ]?", "").trim();
            return nightMode(ctx, a);
        }
        if (k.equals("sysinfo") || k.equals("system_info") || k.equals("device_info") || k.contains("系统信息") || k.contains("手机状态") || k.contains("设备信息")) {
            return systemInfo(ctx);
        }
        if (k.startsWith("reboot") || k.contains("重启手机") || k.contains("重启系统")) {
            return rebootDevice(ctx, k.contains("recovery") || k.contains("recovery模式") || k.contains("恢复模式"));
        }
        if (k.equals("perf") || k.equals("boost") || k.equals("performance") || k.startsWith("perf:") || k.startsWith("boost:") || k.contains("性能加速") || k.contains("游戏加速") || k.contains("流畅加速")) {
            return performanceBoost(ctx);
        }
        if (k.startsWith("trim_cache") || k.contains("清理缓存") || k.contains("清一下缓存")) {
            return trimCaches(ctx);
        }
        if (k.equals("root_request") || k.equals("request_root") || k.equals("root_apply")
                || k.contains("申请root") || k.contains("授权root") || k.contains("获取root")) {
            return rootRequestAction(ctx);
        }
        if (k.equals("screen") || k.equals("screen_info") || k.equals("ui") || k.equals("ui_info")
                || k.startsWith("screen:") || k.startsWith("screen ") || k.contains("读取屏幕")
                || k.contains("读取当前界面") || k.contains("界面结构")) {
            return screenSummary(ctx);
        }
        if (k.startsWith("wait:") || k.startsWith("wait ")) {
            return waitAction(afterColon(k));
        }
        if (k.startsWith("acc:") || k.startsWith("acc ") || k.startsWith("accessibility:")
                || k.startsWith("accessibility ") || k.equals("enable_acc") || k.equals("disable_acc")) {
            String a = k.equals("enable_acc") ? "on" : (k.equals("disable_acc") ? "off" : afterColon(k));
            if (k.startsWith("accessibility")) {
                int ci = k.indexOf(':'); int sp = k.indexOf(' ');
                a = (ci >= 0) ? k.substring(ci + 1).trim() : (sp >= 0 ? k.substring(sp + 1).trim() : "");
            }
            return accessibilityAction(ctx, a);
        }
        if (k.startsWith("wifi:") || k.startsWith("wifi ") || k.startsWith("wlan:")) {
            return radioToggle(ctx, "wifi", afterColon(k));
        }
        if (k.startsWith("data:") || k.startsWith("data ") || k.startsWith("mobile_data")) {
            return radioToggle(ctx, "data", afterColon(k));
        }
        if (k.startsWith("bluetooth:") || k.startsWith("bluetooth ") || k.startsWith("bt:")) {
            return radioToggle(ctx, "bluetooth", afterColon(k));
        }
        if (k.startsWith("airplane:") || k.startsWith("airplane ") || k.startsWith("飞行")) {
            return radioToggle(ctx, "airplane", afterColon(k));
        }
        if (k.startsWith("dnd:") || k.startsWith("dnd ") || k.startsWith("zen:")) {
            return radioToggle(ctx, "dnd", afterColon(k));
        }
        if (k.startsWith("location:") || k.startsWith("location ") || k.startsWith("gps:")) {
            return radioToggle(ctx, "location", afterColon(k));
        }
        if (k.startsWith("nfc:") || k.startsWith("nfc ")) {
            return radioToggle(ctx, "nfc", afterColon(k));
        }
        if (k.startsWith("input:") || k.startsWith("input ")) {
            // 保留原始大小写：input:text Hello / input:click 确认 不能被转成小写
            return inputAction(ctx, afterColon(raw).trim());
        }
        if (k.startsWith("kill:") || k.startsWith("kill ") || k.startsWith("force_stop:")) {
            return killApp(ctx, afterColon(k));
        }
        if (k.startsWith("launch:") || k.startsWith("open_pkg:") || k.startsWith("start:") || k.startsWith("open:") || k.startsWith("open_app:")) {
            return launchPackage(ctx, afterColon(raw));
        }
        if (k.startsWith("url:") || k.startsWith("openurl:")) {
            return openUrl(ctx, afterColon(raw));
        }
        if (k.startsWith("root_status") || k.startsWith("rootstatus") || k.contains("root状态")) {
            return RootShell.status(ctx);
        }
        // 容错：模型直接写了指令本身
        if (k.equals("lock") || k.equals("lock_screen") || k.contains("锁屏")) return globalAction(ctx, "lock");
        if (k.equals("home") || k.contains("回桌面") || k.contains("主屏")) return globalAction(ctx, "home");
        if (k.equals("back") || k.contains("返回")) return globalAction(ctx, "back");
        if (k.equals("recents") || k.contains("最近任务")) return globalAction(ctx, "recents");
        if (k.equals("screenshot") || k.contains("截屏")) return globalAction(ctx, "screenshot");
        if (k.startsWith("wifi") || k.startsWith("wlan")) return openPanel(ctx, "wifi");
        if (k.startsWith("bluetooth")) return openPanel(ctx, "bluetooth");
        if (k.startsWith("sound")) return openPanel(ctx, "sound");
        if (k.startsWith("display")) return openPanel(ctx, "display");
        if (k.startsWith("battery")) return openPanel(ctx, "battery");
        if (k.startsWith("location")) return openPanel(ctx, "location");
        if (k.startsWith("accessibility")) return openPanel(ctx, "accessibility");
        if (k.startsWith("settings")) return openPanel(ctx, "settings");
        if (k.startsWith("camera")) return openSystemApp(ctx, "camera");
        if (k.startsWith("gallery")) return openSystemApp(ctx, "gallery");
        if (k.startsWith("alarm") || k.startsWith("clock")) return openSystemApp(ctx, "clock");
        if (k.startsWith("calendar")) return openSystemApp(ctx, "calendar");
        if (k.startsWith("calculator")) return openSystemApp(ctx, "calculator");
        if (k.startsWith("contacts")) return openSystemApp(ctx, "contacts");
        if (k.startsWith("dialer") || k.startsWith("dial")) return openSystemApp(ctx, "dialer");
        if (k.startsWith("browser")) return openSystemApp(ctx, "browser");
        if (k.startsWith("maps")) return openSystemApp(ctx, "maps");
        if (k.startsWith("messages")) return openSystemApp(ctx, "messages");
        if (k.startsWith("email")) return openSystemApp(ctx, "email");
        return "不认识的系统操作：" + raw;
    }

    private static String afterColon(String k) {
        int i = k.indexOf(':');
        if (i >= 0) return k.substring(i + 1).trim();
        int sp = k.indexOf(' ');
        return sp >= 0 ? k.substring(sp + 1).trim() : "";
    }

    // ==================== 系统媒体键（其它播放器 / 系统当前媒体） ====================

    /**
     * 向系统发送媒体键。会优先送到系统当前活跃的 MediaSession：
     * 小灵自己的播放器正在前台播放时也会被系统分发回来；否则就控制别的音乐 App。
     */
    public static String mediaKey(Context ctx, String cmd) {
        String k = cmd == null ? "" : cmd.trim().toLowerCase(Locale.ROOT);
        int code;
        String name;
        if (k.contains("next") || k.contains("下一")) {
            code = KeyEvent.KEYCODE_MEDIA_NEXT;
            name = "下一首";
        } else if (k.contains("prev") || k.contains("上一")) {
            code = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            name = "上一首";
        } else if (k.contains("stop") || k.contains("停止")) {
            code = KeyEvent.KEYCODE_MEDIA_STOP;
            name = "停止";
        } else if (k.equals("play") || k.contains("播放") || k.contains("继续")) {
            code = KeyEvent.KEYCODE_MEDIA_PLAY;
            name = "播放";
        } else if (k.equals("pause") || k.contains("暂停")) {
            code = KeyEvent.KEYCODE_MEDIA_PAUSE;
            name = "暂停";
        } else {
            code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            name = "播放/暂停";
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return "系统音频服务不可用";
            long now = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now,
                    KeyEvent.ACTION_DOWN, code, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now + 1,
                    KeyEvent.ACTION_UP, code, 0));
            return "已向系统发送「" + name + "」媒体键，正在控制系统当前播放器";
        } catch (Throwable t) {
            return "系统媒体键发送失败：" + t.getClass().getSimpleName();
        }
    }

    /** 播放/暂停小灵自己的播放器；没在播/没队列时再走系统媒体键。 */
    public static String smartPlayPause(Context ctx, boolean wantPlay) {
        try {
            if (MusicService.alive) {
                String[] snap = MusicService.snapshot(ctx);
                boolean hasSong = snap != null && snap.length >= 2 && snap[0] != null && !snap[0].isEmpty();
                if (hasSong) {
                    boolean playing = snap.length >= 3 && "1".equals(snap[2]);
                    if (wantPlay) {
                        AiBubbleService.noteMusicUserResume();
                        if (playing) return "小灵音乐已经在播放了";
                        sendMusic(ctx, "RESUME");
                        return "已继续播放小灵音乐";
                    } else {
                        // 无论当前是不是已经停着，都要清掉“语音结束自动续播”的挂起标记：
                        // 用户明确说了暂停，回复完之后就绝不能自己又播起来
                        AiBubbleService.noteMusicUserPause();
                        if (!playing) return "小灵音乐已经暂停了";
                        sendMusic(ctx, "PAUSE");
                        return "已暂停小灵音乐";
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (!wantPlay) AiBubbleService.noteMusicUserPause();
        if (wantPlay) {
            // 小灵没歌但本地保存过播放队列：直接接上，不误发系统媒体键
            String[] snap;
            try {
                snap = MusicService.snapshot(ctx);
            } catch (Throwable t) {
                snap = null;
            }
            if (snap != null && snap.length >= 1 && snap[0] != null && !snap[0].isEmpty()) {
                AiBubbleService.noteMusicUserResume();
                Intent i = new Intent(ctx, MusicService.class);
                i.setAction("RESTART");
                try {
                    ctx.startService(i);
                    return "已继续播放小灵音乐";
                } catch (Throwable ignored) {
                }
            }
        }
        return mediaKey(ctx, wantPlay ? "play" : "pause");
    }

    public static String smartNext(Context ctx) {
        try {
            if (MusicService.alive) {
                String[] snap = MusicService.snapshot(ctx);
                if (snap != null && snap.length >= 1 && snap[0] != null && !snap[0].isEmpty()) {
                    AiBubbleService.noteMusicUserResume();
                    sendMusic(ctx, "NEXT");
                    return "已切到下一首";
                }
            }
        } catch (Throwable ignored) {
        }
        return mediaKey(ctx, "next");
    }

    public static String smartPrev(Context ctx) {
        try {
            if (MusicService.alive) {
                String[] snap = MusicService.snapshot(ctx);
                if (snap != null && snap.length >= 1 && snap[0] != null && !snap[0].isEmpty()) {
                    AiBubbleService.noteMusicUserResume();
                    sendMusic(ctx, "PREV");
                    return "已回到上一首";
                }
            }
        } catch (Throwable ignored) {
        }
        return mediaKey(ctx, "prev");
    }

    private static void sendMusic(Context ctx, String action) {
        try {
            Intent i = new Intent(ctx, MusicService.class);
            i.setAction(action);
            ctx.startService(i);
        } catch (Throwable ignored) {
        }
    }

    // ==================== 系统媒体音量 ====================

    public static String systemVolume(Context ctx, String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return "系统音频服务不可用";
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (max <= 0) return "这个设备不支持调节媒体音量";
            int target = cur;
            int step = Math.max(1, Math.round(max / 10f));
            if (k.contains("unmute") || k.contains("取消静音") || k.contains("恢复声音")) {
                int old = getVolumeBeforeMute(ctx);
                target = old > 0 ? old : Math.max(1, Math.round(max * 0.35f));
            } else if (k.contains("mute") || k.contains("静音")) {
                if (cur > 0) saveVolumeBeforeMute(ctx, cur);
                target = 0;
            } else if (k.contains("max") || k.contains("最大")) {
                target = max;
            } else if (k.contains("up") || k.contains("大") || k.contains("高") || k.contains("加")) {
                target = Math.min(max, cur + step);
            } else if (k.contains("down") || k.contains("小") || k.contains("低") || k.contains("减")) {
                target = Math.max(0, cur - step);
            } else {
                int pct = extractPercent(k);
                if (pct < 0) return "没听清系统音量要调到多少，可以说「系统音量调到 50%」";
                target = Math.round(max * (pct / 100f));
            }
            target = Math.max(0, Math.min(max, target));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            int pct = Math.round(target * 100f / max);
            if (pct == 0) return "系统媒体音量已静音（0%）";
            return "系统媒体音量已调到 " + pct + "%" + (pct == (int) Math.round(cur * 100f / max) ? "（原来就是这个音量）" : "");
        } catch (SecurityException e) {
            return "系统不允许修改媒体音量（可能被系统固定音量策略限制）";
        } catch (Throwable t) {
            return "调节系统音量失败：" + t.getClass().getSimpleName();
        }
    }

    private static int extractPercent(String k) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,3})").matcher(k);
        if (!m.find()) return -1;
        try {
            int v = Integer.parseInt(m.group(1));
            if (v < 0) return 0;
            if (v > 100) return 100;
            return v;
        } catch (Exception e) {
            return -1;
        }
    }

    private static void saveVolumeBeforeMute(Context ctx, int cur) {
        try {
            ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                    .putInt(K_VOL_BEFORE_MUTE, cur).apply();
        } catch (Throwable ignored) {
        }
    }

    private static int getVolumeBeforeMute(Context ctx) {
        try {
            return ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt(K_VOL_BEFORE_MUTE, -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ==================== 屏幕亮度 ====================

    public static String brightness(Context ctx, String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        try {
            if (!Settings.System.canWrite(ctx)) {
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                    i.setData(Uri.parse("package:" + ctx.getPackageName()));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "调系统亮度需要「修改系统设置」权限，已帮你打开授权页面，允许后再说一次「亮度调到 50%」";
                } catch (Throwable t) {
                    return "调系统亮度需要「修改系统设置」权限，请到系统设置 → 应用 → 小灵Pro → 特殊权限里打开";
                }
            }
            int cur = Settings.System.getInt(ctx.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, 128);
            cur = Math.max(0, Math.min(255, cur));
            int target = cur;
            if (k.contains("max") || k.contains("最亮") || k.contains("最大")) target = 255;
            else if (k.contains("min") || k.contains("最暗") || k.contains("最小")) target = 12;
            else if (k.contains("up") || k.contains("亮") || k.contains("大") || k.contains("高") || k.contains("加")) {
                if (k.contains("暗")) target = Math.max(12, cur - 42);
                else target = Math.min(255, cur + 42);
            } else if (k.contains("down") || k.contains("暗") || k.contains("小") || k.contains("低") || k.contains("减")) {
                target = Math.max(12, cur - 42);
            } else {
                int pct = extractPercent(k);
                if (pct < 0) return "没听清亮度要调到多少，可以说「亮度调到 50%」";
                target = Math.round(255 * (pct / 100f));
            }
            target = Math.max(2, Math.min(255, target));
            // 关掉自动亮度，否则刚调完立刻被传感器拉回去
            try {
                Settings.System.putInt(ctx.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            } catch (Throwable ignored) {
            }
            Settings.System.putInt(ctx.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, target);
            int pct = Math.round(target * 100f / 255f);
            return "屏幕亮度已调到 " + pct + "%（已切到手动亮度）";
        } catch (SecurityException e) {
            return "没有修改系统设置的权限，无法直接改亮度";
        } catch (Throwable t) {
            return "调节亮度失败：" + t.getClass().getSimpleName();
        }
    }

    // ==================== 手电筒 ====================

    public static String torch(Context ctx, String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        boolean on;
        boolean cur = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getBoolean(K_TORCH, false);
        if (k.contains("toggle") || k.contains("切换")) on = !cur;
        else if (k.contains("off") || k.contains("关") || k.equals("0") || k.equals("false")) on = false;
        else on = true;
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return "系统相机服务不可用";
            String torchId = null;
            for (String id : cm.getCameraIdList()) {
                Boolean has = cm.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (has != null && has) {
                    torchId = id;
                    break;
                }
            }
            if (torchId == null) return "这台手机没有可用的闪光灯";
            cm.setTorchMode(torchId, on);
            ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                    .putBoolean(K_TORCH, on).apply();
            return on ? "手电筒已打开" : "手电筒已关闭";
        } catch (SecurityException e) {
            return "系统限制了手电筒权限，无法直接打开";
        } catch (Throwable t) {
            return "手电筒操作失败（可能正被相机占用）：" + t.getClass().getSimpleName();
        }
    }

    // ==================== 系统设置面板 ====================

    public static String openPanel(Context ctx, String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        String label;
        Intent i;
        if (k.contains("wifi") || k.contains("wlan") || k.contains("无线") || k.contains("网络")) {
            label = "Wi-Fi 设置";
            i = new Intent(Settings.ACTION_WIFI_SETTINGS);
        } else if (k.contains("bluetooth") || k.contains("蓝牙")) {
            label = "蓝牙设置";
            i = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
        } else if (k.contains("volume") || k.contains("音量")) {
            label = "音量面板";
            if (Build.VERSION.SDK_INT >= 29) {
                i = new Intent(Settings.Panel.ACTION_VOLUME);
            } else {
                i = new Intent(Settings.ACTION_SOUND_SETTINGS);
            }
        } else if (k.contains("sound") || k.contains("声音") || k.contains("铃声")) {
            label = "声音设置";
            i = new Intent(Settings.ACTION_SOUND_SETTINGS);
        } else if (k.contains("display") || k.contains("显示") || k.contains("亮度") || k.contains("屏幕")) {
            label = "显示设置";
            i = new Intent(Settings.ACTION_DISPLAY_SETTINGS);
        } else if (k.contains("battery") || k.contains("电池") || k.contains("省电")) {
            label = "电池设置";
            i = new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS);
        } else if (k.contains("apps") || k.contains("应用")) {
            label = "应用管理";
            i = new Intent(Settings.ACTION_APPLICATION_SETTINGS);
        } else if (k.contains("storage") || k.contains("存储")) {
            label = "存储设置";
            i = new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
        } else if (k.contains("location") || k.contains("定位") || k.contains("位置")) {
            label = "位置信息设置";
            i = new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS);
        } else if (k.contains("accessibility") || k.contains("无障碍") || k.contains("辅助")) {
            label = "无障碍设置";
            i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        } else if (k.contains("security") || k.contains("安全") || k.contains("隐私")) {
            label = "安全设置";
            i = new Intent(Settings.ACTION_SECURITY_SETTINGS);
        } else if (k.contains("date") || k.contains("time") || k.contains("日期") || k.contains("时间")) {
            label = "日期和时间设置";
            i = new Intent(Settings.ACTION_DATE_SETTINGS);
        } else if (k.contains("language") || k.contains("语言") || k.contains("输入法")) {
            label = "语言设置";
            i = new Intent(Settings.ACTION_LOCALE_SETTINGS);
        } else if (k.contains("notification") || k.contains("通知")) {
            label = "通知设置";
            i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
        } else if (k.contains("dnd") || k.contains("免打扰") || k.contains("勿扰")) {
            label = "免打扰设置";
            i = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
        } else if (k.contains("airplane") || k.contains("飞行")) {
            label = "飞行模式设置";
            i = new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS);
        } else if (k.contains("nfc")) {
            label = "NFC 设置";
            i = new Intent(Settings.ACTION_NFC_SETTINGS);
        } else {
            label = "系统设置";
            i = new Intent(Settings.ACTION_SETTINGS);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
            return "已打开系统「" + label + "」";
        } catch (Throwable t) {
            return "打开系统设置失败：" + t.getClass().getSimpleName();
        }
    }

    // ==================== 系统应用 ====================

    public static String openSystemApp(Context ctx, String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        String label;
        Intent i = null;
        if (k.contains("camera") || k.contains("相机") || k.contains("拍照")) {
            label = "相机";
            i = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
            if (!canStart(ctx, i)) i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        } else if (k.contains("gallery") || k.contains("相册") || k.contains("图库") || k.contains("照片")) {
            label = "相册";
            i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
            if (!canStart(ctx, i)) {
                i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY);
            }
        } else if (k.contains("clock") || k.contains("alarm") || k.contains("闹钟") || k.contains("时钟")) {
            label = "时钟";
            i = new Intent(AlarmClock.ACTION_SHOW_ALARMS);
            if (!canStart(ctx, i)) {
                i = new Intent(Settings.ACTION_SETTINGS);
            }
        } else if (k.contains("calendar") || k.contains("日历") || k.contains("日程")) {
            label = "日历";
            i = new Intent(Intent.ACTION_VIEW);
            i.setData(CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build());
            if (!canStart(ctx, i)) {
                i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR);
            }
        } else if (k.contains("calculator") || k.contains("计算器")) {
            label = "计算器";
            i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR);
        } else if (k.contains("contacts") || k.contains("联系人") || k.contains("通讯录")) {
            label = "联系人";
            i = new Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI);
            if (!canStart(ctx, i)) {
                i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS);
            }
        } else if (k.contains("dialer") || k.contains("dial") || k.contains("电话") || k.contains("拨号")) {
            label = "拨号";
            i = new Intent(Intent.ACTION_DIAL);
            i.setData(Uri.parse("tel:"));
        } else if (k.contains("browser") || k.contains("浏览器")) {
            label = "浏览器";
            i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.baidu.com"));
            if (!canStart(ctx, i)) {
                i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER);
            }
        } else if (k.contains("maps") || k.contains("地图")) {
            label = "地图";
            i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=附近"));
            if (!canStart(ctx, i)) {
                i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS);
            }
        } else if (k.contains("messages") || k.contains("短信") || k.contains("信息")) {
            label = "短信";
            i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING);
        } else if (k.contains("email") || k.contains("邮件") || k.contains("邮箱")) {
            label = "邮件";
            i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL);
        } else if (k.contains("settings") || k.contains("设置")) {
            return openPanel(ctx, "settings");
        } else {
            String opened = openAppByName(ctx, arg);
            return opened != null ? opened : "不认识的系统应用：" + arg;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
            return "已打开系统「" + label + "」";
        } catch (ActivityNotFoundException e) {
            return "手机里没有找到可用的「" + label + "」应用";
        } catch (Throwable t) {
            return "打开「" + label + "」失败：" + t.getClass().getSimpleName();
        }
    }

    private static boolean canStart(Context ctx, Intent i) {
        try {
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return i.resolveActivity(ctx.getPackageManager()) != null
                    || (ctx.getPackageManager().queryIntentActivities(i, 0) != null
                    && !ctx.getPackageManager().queryIntentActivities(i, 0).isEmpty());
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================== 无障碍全局动作 ====================

    public static String globalAction(Context ctx, String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        boolean acc = PetKeyAccessibilityService.isConnected();
        boolean root = RootShell.isAvailable(ctx);
        String done = "";
        boolean ok = false;
        boolean usedRoot = false;
        boolean isShot = false;
        if (k.contains("lock") || k.contains("锁屏")) {
            done = "已帮你锁屏";
            if (acc) ok = PetKeyAccessibilityService.performLockScreen();
            if (!ok && root) {
                ok = RootShell.exec("input keyevent 26").ok();
                usedRoot = ok;
            }
        } else if (k.contains("screen") || k.contains("截屏") || k.contains("截图")) {
            isShot = true;
            done = "已截图";
            if (acc && Build.VERSION.SDK_INT >= 28) ok = PetKeyAccessibilityService.performScreenshot();
            if (!ok && root) {
                String path = "/sdcard/DCIM/Screenshots/xl_" + System.currentTimeMillis() + ".png";
                RootShell.Result r = RootShell.exec("mkdir -p /sdcard/DCIM/Screenshots; screencap -p " + path + " && am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://" + path);
                ok = r.ok();
                usedRoot = ok;
                if (ok) done = "已截图并保存到相册（" + path + "）";
            }
        } else if (k.contains("home") || k.contains("桌面") || k.contains("主屏")) {
            done = "已回到桌面";
            if (acc) ok = PetKeyAccessibilityService.performHome();
            if (!ok && root) { ok = RootShell.exec("input keyevent 3").ok(); usedRoot = ok; }
        } else if (k.contains("back") || k.contains("返回") || k.contains("后退")) {
            done = "已返回上一页";
            if (acc) ok = PetKeyAccessibilityService.performBack();
            if (!ok && root) { ok = RootShell.exec("input keyevent 4").ok(); usedRoot = ok; }
        } else if (k.contains("recents") || k.contains("最近") || k.contains("多任务")) {
            done = "已打开最近任务";
            if (acc) ok = PetKeyAccessibilityService.performRecents();
            if (!ok && root) { ok = RootShell.exec("input keyevent 187").ok(); usedRoot = ok; }
        } else if (k.contains("notification") || k.contains("通知栏") || k.contains("下拉")) {
            done = "已下拉通知栏";
            if (acc) ok = PetKeyAccessibilityService.performNotifications();
            if (!ok && root) { ok = RootShell.exec("cmd statusbar expand-notifications").ok(); usedRoot = ok; }
        } else {
            return "不认识的系统全局动作：" + arg;
        }
        if (ok) {
            if (usedRoot) return done + "（root）";
            if (isShot && acc) return done + "并保存到相册";
            return done;
        }
        if (!acc && !root) {
            return "这个动作需要无障碍或 Root：请先开启「小灵音量键控制」无障碍服务（设置 → 无障碍 → 已下载的服务），或给手机授权 Root";
        }
        return "系统没有执行成功，可以检查无障碍服务或 Root 授权有没有被系统关掉";
    }

    // ==================== Root 优先：执行、开关、输入 ====================

    public static boolean rootReady(Context ctx) {
        return RootShell.isAvailable(ctx);
    }

    /** 给提示词用的当前通道状态（只读轻量状态，不阻塞 UI 线程）。 */
    public static String capabilityLine(Context ctx) {
        boolean acc = PetKeyAccessibilityService.isConnected();
        StringBuilder sb = new StringBuilder();
        sb.append("当前执行通道：").append(RootShell.permissionLine(ctx));
        sb.append("；无障碍服务").append(acc ? "已开启（可精准按文字点击/长按、读取界面文字与可点坐标、填字、手势、全局动作）" : "未开启（没有 Root 时可以让我执行 acc:on 打开系统设置页）");
        sb.append("。需要 Root 但没有授权时，系统会自动拉起 Root 管理器弹窗，用户点「允许」后动作会继续，不要说做不了。");
        String pkg = PetKeyAccessibilityService.currentPackage();
        if (acc && pkg != null && !pkg.isEmpty()) sb.append("当前前台应用：").append(pkg).append("。");
        return sb.toString();
    }

    public static String rootCommand(Context ctx, String arg) {
        String cmd = arg == null ? "" : arg.trim();
        if (cmd.isEmpty()) return "要执行什么 root 命令？";
        if (!RootShell.isAvailable(ctx)) {
            if (!RootShell.request(ctx)) {
                return RootShell.status(ctx) + "；命令没有执行，能用无障碍或普通 API 做的动作会自动走那条路";
            }
        }
        RootShell.Result r = RootShell.exec(cmd);
        if (r.timeout) return "root 命令执行超时，已终止：" + clip(cmd, 60);
        if (!r.ran) return "Root 调用失败：" + clip(r.err, 120);
        String out = clip(r.text(), 500);
        if (out.isEmpty()) return r.code == 0 ? "root 命令已执行（退出码 0）" : "root 命令执行了，但退出码是 " + r.code;
        return "root 命令已执行（退出码 " + r.code + "）：" + out;
    }

    private static String radioToggle(Context ctx, String kind, String arg) {
        String v = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        boolean hasOn = v.contains("on") || v.contains("开") || v.equals("1") || v.equals("true") || v.contains("enable") || v.contains("打开");
        boolean hasOff = v.contains("off") || v.contains("关") || v.equals("0") || v.equals("false") || v.contains("disable") || v.contains("关闭");
        if (v.contains("打开") || v.contains("开启")) { hasOn = true; hasOff = false; }
        if (v.contains("关闭") || v.contains("关掉") || v.contains("关了")) { hasOff = true; hasOn = false; }
        boolean explicit = hasOn != hasOff;
        boolean on = hasOn && !hasOff;
        String label;
        String panelKey;
        String cmd = "";
        switch (kind) {
            case "wifi":
                label = "Wi-Fi"; panelKey = "wifi";
                cmd = on ? "svc wifi enable" : "svc wifi disable";
                break;
            case "data":
                label = "移动数据"; panelKey = "settings";
                cmd = on ? "svc data enable" : "svc data disable";
                break;
            case "bluetooth":
                label = "蓝牙"; panelKey = "bluetooth";
                cmd = on ? "cmd bluetooth_manager enable || service call bluetooth_manager 6"
                        : "cmd bluetooth_manager disable || service call bluetooth_manager 5";
                break;
            case "airplane":
                label = "飞行模式"; panelKey = "airplane";
                cmd = on
                        ? "cmd connectivity airplane-mode enable || (settings put global airplane_mode_on 1; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true)"
                        : "cmd connectivity airplane-mode disable || (settings put global airplane_mode_on 0; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false)";
                break;
            case "dnd":
                label = "免打扰"; panelKey = "dnd";
                cmd = on ? "cmd notification set_dnd on || settings put global zen_mode 1"
                        : "cmd notification set_dnd off || settings put global zen_mode 0";
                break;
            case "location":
                label = "定位"; panelKey = "location";
                cmd = on ? "cmd location set-location-enabled true; settings put secure location_mode 3"
                        : "cmd location set-location-enabled false; settings put secure location_mode 0";
                break;
            default:
                label = "NFC"; panelKey = "settings";
                openPanel(ctx, panelKey);
                return "NFC 开关因机型差异较大，需要到系统设置里操作：已为你打开系统设置页";
        }
        if (!RootShell.isAvailable(ctx)) {
            openPanel(ctx, panelKey);
            int st = RootShell.state(ctx);
            if (st == RootShell.ST_PENDING) return "Root 授权弹窗正在等你点「允许」；点完再让我切" + label + "，也可以先在弹出的设置页手动切换";
            return label + "开关需要 Root 才能直接切换；当前未授权，已打开系统设置页，请手动点一下（也可以先让我申请 Root）";
        }
        if (!explicit) {
            int cur = readSwitchState(kind);
            if (cur < 0) {
                openPanel(ctx, panelKey);
                return "读取不到" + label + "当前状态，已打开设置页，请在页面里手动切换";
            }
            on = cur == 0;
            switch (kind) {
                case "wifi": cmd = on ? "svc wifi enable" : "svc wifi disable"; break;
                case "data": cmd = on ? "svc data enable" : "svc data disable"; break;
                case "bluetooth": cmd = on ? "cmd bluetooth_manager enable || service call bluetooth_manager 6" : "cmd bluetooth_manager disable || service call bluetooth_manager 5"; break;
                case "airplane": cmd = on ? "cmd connectivity airplane-mode enable || (settings put global airplane_mode_on 1; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true)" : "cmd connectivity airplane-mode disable || (settings put global airplane_mode_on 0; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false)"; break;
                case "dnd": cmd = on ? "cmd notification set_dnd on || settings put global zen_mode 1" : "cmd notification set_dnd off || settings put global zen_mode 0"; break;
                default: cmd = on ? "cmd location set-location-enabled true; settings put secure location_mode 3" : "cmd location set-location-enabled false; settings put secure location_mode 0"; break;
            }
        }
        RootShell.Result r = RootShell.exec(cmd, 6000L);
        if (r.ok()) return label + (on ? " 已打开" : " 已关闭") + "（root）";
        openPanel(ctx, panelKey);
        return "用 root 切换" + label + "没有成功（" + clip(r.text(), 80) + "），已打开系统设置页，请手动点一下";
    }

    private static int readSwitchState(String kind) {
        String cmd;
        switch (kind) {
            case "wifi": cmd = "settings get global wifi_on"; break;
            case "data": cmd = "settings get global mobile_data"; break;
            case "bluetooth": cmd = "settings get global bluetooth_on"; break;
            case "airplane": cmd = "settings get global airplane_mode_on"; break;
            case "dnd": cmd = "settings get global zen_mode"; break;
            case "location": cmd = "settings get secure location_mode"; break;
            default: return -1;
        }
        try {
            RootShell.Result r = RootShell.exec(cmd, 3000L);
            if (!r.ok()) return -1;
            String out = r.out == null ? "" : r.out.trim();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("-?\\d+").matcher(out);
            if (!m.find()) return -1;
            int n = Integer.parseInt(m.group());
            if ("dnd".equals(kind)) return n == 0 ? 0 : 1;
            if ("location".equals(kind)) return n > 0 ? 1 : 0;
            return n > 0 ? 1 : 0;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static String stripPrefix(String raw, String[] prefixes) {
        String low = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        for (String p : prefixes) {
            if (low.startsWith(p)) {
                return raw.trim().substring(p.length()).trim();
            }
        }
        return raw == null ? "" : raw.trim();
    }

    private static boolean coordOk(Context ctx, float x, float y) {
        if (ctx == null) return true;
        int sw = ctx.getResources().getDisplayMetrics().widthPixels;
        int sh = ctx.getResources().getDisplayMetrics().heightPixels;
        return x >= 0 && y >= 0 && x <= sw && y <= sh;
    }

    private static String coordErr(Context ctx, float x, float y) {
        int sw = ctx.getResources().getDisplayMetrics().widthPixels;
        int sh = ctx.getResources().getDisplayMetrics().heightPixels;
        return "坐标 (" + (int) x + ", " + (int) y + ") 超出屏幕范围（当前 " + sw + "×" + sh + "），先用 [SYSTEM]screen[/SYSTEM] 看可点坐标或用截图坐标";
    }

    private static String inputAction(Context ctx, String arg) {
        String raw = arg == null ? "" : arg.trim();
        String k = raw.toLowerCase(Locale.ROOT);
        int[] nums = numbersOf(raw);
        boolean root = RootShell.state(ctx) == RootShell.ST_GRANTED;

        if (k.startsWith("tap") || k.startsWith("点击") || k.startsWith("点按")) {
            // 支持 input:click 文字（无坐标时）
            if (nums.length < 2) {
                String target = stripPrefix(raw, new String[]{"tap:", "tap ", "点击文字", "点击", "点按"});
                if (!target.isEmpty() && !target.matches("(屏幕|一下|坐标)?")) {
                    return clickTextSmart(ctx, target);
                }
                return "点击需要坐标，例如 input:tap 540 1200；也可以 input:click 确认 按文字点击";
            }
            float x = nums[0], y = nums[1];
            if (!coordOk(ctx, x, y)) return coordErr(ctx, x, y);
            if (root) {
                RootShell.Result r = RootShell.exec("input tap " + (int) x + " " + (int) y);
                if (r.ok()) return "已点击屏幕 (" + (int) x + ", " + (int) y + ")（root）";
            }
            if (PetKeyAccessibilityService.tap(x, y)) return "已点击屏幕 (" + (int) x + ", " + (int) y + ")（无障碍）";
            return "点击失败：Root 执行失败且无障碍服务没开启，请先开启无障碍或允许 Root";
        }

        if (k.startsWith("doubletap") || k.startsWith("doubleclick") || k.startsWith("双击")) {
            float x, y;
            if (nums.length >= 2) {
                x = nums[0]; y = nums[1];
                if (!coordOk(ctx, x, y)) return coordErr(ctx, x, y);
            } else {
                String target = stripPrefix(raw, new String[]{"doubletap:", "doubletap ", "doubleclick:", "doubleclick ", "双击"});
                if (target.isEmpty()) return "双击需要坐标或文字，例如 input:doubletap 540 1200 或 input:doubletap 消息";
                float[] c = findCenterAny(ctx, target);
                if (c == null) return "当前界面没找到「" + target + "」";
                x = c[0]; y = c[1];
            }
            if (root) {
                RootShell.Result r = RootShell.exec("input tap " + (int) x + " " + (int) y + "; sleep 0.09; input tap " + (int) x + " " + (int) y, 5000L);
                if (r.ok()) return "已双击 (" + (int) x + ", " + (int) y + ")（root）";
            }
            if (PetKeyAccessibilityService.doubleTap(x, y)) return "已双击 (" + (int) x + ", " + (int) y + ")（无障碍）";
            return "双击失败：Root 执行失败且无障碍服务没开启";
        }

        if (k.startsWith("longpress") || k.startsWith("longclick") || k.startsWith("长按")) {
            float x, y;
            if (nums.length >= 2) {
                x = nums[0]; y = nums[1];
                if (!coordOk(ctx, x, y)) return coordErr(ctx, x, y);
            } else {
                String target = stripPrefix(raw, new String[]{"longpress:", "longpress ", "longclick:", "longclick ", "长按"});
                if (target.isEmpty()) return "长按需要坐标或文字，例如 input:longpress 540 1200 或 input:longpress 复制";
                float[] c = findCenterAny(ctx, target);
                if (c == null) return "当前界面没找到「" + target + "」";
                x = c[0]; y = c[1];
            }
            if (PetKeyAccessibilityService.longPress(x, y, 650L)) return "已长按 (" + (int) x + ", " + (int) y + ")（无障碍）";
            if (root) {
                RootShell.Result r = RootShell.exec("input swipe " + (int) x + " " + (int) y + " " + (int) x + " " + (int) y + " 650");
                if (r.ok()) return "已长按 (" + (int) x + ", " + (int) y + ")（root）";
            }
            return "长按失败：无障碍服务未开启且 Root 没有成功";
        }

        if (k.startsWith("scrollto") || k.startsWith("scroll_to") || k.startsWith("滚动找") || k.startsWith("滑到")) {
            boolean back = k.startsWith("scrollto:up") || k.startsWith("scrollto up") || k.startsWith("scroll_up")
                    || k.endsWith(" up") || k.endsWith(" 向上") || k.endsWith(" 上滑");
            String target = stripPrefix(raw, new String[]{"scrollto:up", "scrollto:down", "scrollto:up:", "scrollto:down:",
                    "scrollto:", "scrollto ", "scroll_to ", "滚动找", "滑到"});
            if (back) {
                target = target.replaceAll("(?i)\\s+up$", "").replaceAll("\\s*向上$", "").replaceAll("\\s*上滑$", "").trim();
            } else {
                target = target.replaceAll("(?i)\\s+down$", "").replaceAll("\\s*向下$", "").replaceAll("\\s*下滑$", "").trim();
            }
            if (target.isEmpty()) return "要滚动找什么文字？例如 input:scrollto 设置";
            return scrollToText(ctx, target, back);
        }

        if (k.startsWith("find:") || k.startsWith("find ") || k.startsWith("找:") || k.startsWith("查找")) {
            String target = stripPrefix(raw, new String[]{"find:", "find ", "找:", "查找"});
            if (target.isEmpty()) return "要找什么文字？例如 input:find 设置";
            float[] c = findCenterAny(ctx, target);
            if (c == null) return "当前界面没找到「" + target + "」，可以先用 [SYSTEM]screen[/SYSTEM] 看可点控件";
            return "「" + target + "」在屏幕 (" + Math.round(c[0]) + ", " + Math.round(c[1]) + ")";
        }

        if (k.startsWith("swipe") || k.startsWith("drag") || k.startsWith("滑动") || k.startsWith("拖动")) {
            if (nums.length < 4) return "滑动需要四个坐标，例如 input:swipe 540 1800 540 600 300";
            if (!coordOk(ctx, nums[0], nums[1]) || !coordOk(ctx, nums[2], nums[3])) {
                return coordErr(ctx, nums[0], nums[1]);
            }
            long dur = nums.length >= 5 ? nums[4] : 300;
            if (root) {
                RootShell.Result r = RootShell.exec("input swipe " + nums[0] + " " + nums[1] + " " + nums[2] + " " + nums[3] + " " + dur);
                if (r.ok()) return "已滑动屏幕（root）";
            }
            if (PetKeyAccessibilityService.swipe(nums[0], nums[1], nums[2], nums[3], dur)) return "已滑动屏幕（无障碍）";
            return "滑动失败：Root 执行失败且无障碍服务未开启";
        }

        if (k.startsWith("scroll") || k.startsWith("滚动") || k.startsWith("上滑") || k.startsWith("下滑")) {
            boolean down = k.contains("down") || k.contains("下滑") || k.contains("翻页") || k.contains("next");
            int sw = ctx.getResources().getDisplayMetrics().widthPixels;
            int sh = ctx.getResources().getDisplayMetrics().heightPixels;
            int x = sw / 2;
            int y1 = down ? (int) (sh * 0.72f) : (int) (sh * 0.28f);
            int y2 = down ? (int) (sh * 0.28f) : (int) (sh * 0.72f);
            if (root) {
                RootShell.Result r = RootShell.exec("input swipe " + x + " " + y1 + " " + x + " " + y2 + " 320");
                if (r.ok()) return down ? "已向下翻页（root）" : "已向上翻页（root）";
            }
            if (PetKeyAccessibilityService.swipe(x, y1, x, y2, 320)) return down ? "已向下翻页（无障碍）" : "已向上翻页（无障碍）";
            return "滚动失败：Root 执行失败且无障碍服务未开启";
        }

        if (k.startsWith("click") || k.startsWith("点击文字") || k.startsWith("点击")) {
            String target = stripPrefix(raw, new String[]{"clicktext", "click:", "click ", "点击文字", "点击"});
            if (target.isEmpty()) return "要点击哪段文字？";
            return clickTextSmart(ctx, target);
        }

        if (k.startsWith("focus") || k.equals("editable") || k.equals("输入框") || k.equals("输入框聚焦")
                || k.equals("聚焦输入框") || k.equals("点输入框") || k.startsWith("点输入框")) {
            boolean ok = PetKeyAccessibilityService.isConnected() && PetKeyAccessibilityService.focusEditable();
            if (!ok && root) ok = rootFocusEditable();
            if (ok) {
                sleepQuiet(280);
                return "已点击输入框并让它获得焦点" + (PetKeyAccessibilityService.isConnected() ? "（无障碍）" : "（root）");
            }
            return "当前界面没找到可编辑的输入框：先用 [SYSTEM]screen[/SYSTEM] 看界面有没有输入框，或者先点开评论/搜索入口";
        }

        if (k.startsWith("text:") || k.startsWith("text ") || k.startsWith("type:") || k.startsWith("type ") || k.startsWith("输入文字")) {
            String text = stripPrefix(raw, new String[]{"text:", "text ", "type:", "type ", "输入文字"});
            if (text.isEmpty()) return "要输入什么文字？";
            if (PetKeyAccessibilityService.inputText(text)) return "已把文字填进当前输入框（无障碍）";
            boolean ascii = text.matches("[\\x20-\\x7E]+");
            if (!ascii) {
                return "输入文字失败：当前没有找到可编辑的输入框（中文也不能靠 root input 输入）。先发 [SYSTEM]input:focus[/SYSTEM] 点一下输入框，再重新输入";
            }
            if (root) {
                String escaped = text.replace(" ", "%s").replace("'", "'\\''");
                RootShell.Result r = RootShell.exec("input text '" + escaped + "'");
                return r.ok() ? "已输入文字（root）" : "输入文字失败：" + clip(r.text(), 80);
            }
            return "输入文字失败：当前没有可用的输入框，且无障碍未开启/没找到；先 input:focus 点输入框再输入";
        }

        if (k.equals("clear") || k.equals("clearinput") || k.equals("清空输入框") || k.equals("清空文字")) {
            if (PetKeyAccessibilityService.clearInputText()) return "已清空当前输入框（无障碍）";
            return "清空失败：请先确保无障碍已开启并且输入框已聚焦";
        }

        if (k.startsWith("key:") || k.startsWith("key ") || k.startsWith("按键")) {
            String key = stripPrefix(raw, new String[]{"key:", "key ", "按键"}).toLowerCase(Locale.ROOT);
            if (key.contains("home") || key.contains("主页") || key.contains("桌面")) return globalAction(ctx, "home");
            if (key.contains("back") || key.contains("返回")) return globalAction(ctx, "back");
            if (key.contains("recents") || key.contains("任务")) return globalAction(ctx, "recents");
            if (key.contains("notification") || key.contains("通知")) return globalAction(ctx, "notifications");
            if (key.contains("enter") || key.contains("回车") || key.contains("搜索") || key.contains("delete") || key.contains("删除") || key.contains("del")) {
                if (!root) return "这个按键需要 Root 才能发送；没有 Root 时可以让我点击页面上的按钮文字";
                String code = key.contains("delete") || key.contains("删除") || key.contains("del") ? "67" : "66";
                RootShell.Result r = RootShell.exec("input keyevent " + code);
                return r.ok() ? "已发送按键（root）" : "按键失败：" + clip(r.text(), 80);
            }
            if (root) {
                RootShell.Result r = RootShell.exec("input keyevent " + key);
                return r.ok() ? "已发送按键 " + key + "（root）" : "按键失败：" + clip(r.text(), 80);
            }
            return "没有 Root，只有返回/桌面/最近任务/通知栏这些全局按键可以直接执行";
        }
        return "不认识的输入操作：" + raw;
    }

    private static String clickTextSmart(Context ctx, String target) {
        String t = target == null ? "" : target.trim();
        if (t.isEmpty()) return "要点击哪段文字？";
        // 无障碍节点点击最准且快；没有无障碍或没找到再用 Root 的 uiautomator dump
        if (PetKeyAccessibilityService.isConnected()) {
            for (int i = 0; i < 2; i++) {
                if (PetKeyAccessibilityService.clickText(t)) return "已点击页面上的「" + t + "」（无障碍）";
                if (i == 0) sleepQuiet(140);
            }
        }
        if (RootShell.state(ctx) == RootShell.ST_GRANTED && rootClickText(t)) return "已点击页面上的「" + t + "」（root）";
        if (PetKeyAccessibilityService.clickText(t)) return "已点击页面上的「" + t + "」（无障碍）";
        return "没点到「" + t + "」：页面里没找到这段文字，或无障碍未开启且 Root 未授权；可以先用 [SYSTEM]screen[/SYSTEM] 看看当前可点控件";
    }

    private static float[] findCenterAny(Context ctx, String target) {
        if (target == null || target.trim().isEmpty()) return null;
        if (PetKeyAccessibilityService.isConnected()) {
            float[] c = PetKeyAccessibilityService.findTextCenter(target);
            if (c != null) return c;
        }
        if (RootShell.state(ctx) == RootShell.ST_GRANTED) {
            int[] c = rootFindTextCenter(target);
            if (c != null) return new float[]{c[0], c[1]};
        }
        return null;
    }

    private static String scrollToText(Context ctx, String target, boolean backward) {
        int sw = ctx.getResources().getDisplayMetrics().widthPixels;
        int sh = ctx.getResources().getDisplayMetrics().heightPixels;
        boolean root = RootShell.state(ctx) == RootShell.ST_GRANTED;
        for (int step = 0; step <= 5; step++) {
            float[] c = findCenterAny(ctx, target);
            if (c != null) return clickTextSmart(ctx, target) + (step > 0 ? "（找了 " + step + " 屏）" : "");
            if (step == 5) break;
            int x = sw / 2;
            int y1 = backward ? (int) (sh * 0.28f) : (int) (sh * 0.72f);
            int y2 = backward ? (int) (sh * 0.72f) : (int) (sh * 0.28f);
            boolean swiped = false;
            if (root) {
                RootShell.Result r = RootShell.exec("input swipe " + x + " " + y1 + " " + x + " " + y2 + " 320", 4000L);
                swiped = r.ok();
            }
            if (!swiped) swiped = PetKeyAccessibilityService.swipe(x, y1, x, y2, 320);
            if (!swiped) return "滚动失败：没有可用的 Root 或无障碍手势";
            sleepQuiet(420);
        }
        return "翻了 5 屏也没找到「" + target + "」";
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(Math.max(0, ms));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int[] numbersOf(String s) {
        java.util.ArrayList<Integer> list = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("-?\\d+").matcher(s == null ? "" : s);
        while (m.find()) {
            try {
                list.add(Integer.parseInt(m.group()));
            } catch (Exception ignored) {
            }
        }
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = list.get(i);
        return out;
    }

    // ==================== Root 界面读取（uiautomator dump） ====================

    private static String rootDumpUi() {
        RootShell.Result r = RootShell.exec("uiautomator dump /sdcard/xl_ui.xml >/dev/null 2>&1; cat /sdcard/xl_ui.xml", 5500L);
        String out = r.out == null ? "" : r.out;
        if (out.contains("<hierarchy")) return out;
        RootShell.Result r2 = RootShell.exec("uiautomator dump /data/local/tmp/xl_ui.xml >/dev/null 2>&1; cat /data/local/tmp/xl_ui.xml", 5500L);
        String out2 = r2.out == null ? "" : r2.out;
        return out2.contains("<hierarchy") ? out2 : "";
    }

    private static String xmlUnescape(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'");
    }

    private static String tagAttr(String tag, String name) {
        if (tag == null) return "";
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(name + "=\"([^\"]*)\"").matcher(tag);
            if (m.find()) return xmlUnescape(m.group(1));
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static int[] tagBounds(String tag) {
        if (tag == null) return null;
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"").matcher(tag);
            if (!m.find()) return null;
            int l = Integer.parseInt(m.group(1));
            int t = Integer.parseInt(m.group(2));
            int r = Integer.parseInt(m.group(3));
            int b = Integer.parseInt(m.group(4));
            if (r <= l || b <= t) return null;
            return new int[]{l, t, r, b};
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<String> rootNodeTags(String xml) {
        List<String> tags = new ArrayList<>();
        if (xml == null || xml.isEmpty()) return tags;
        try {
            java.util.regex.Matcher nm = java.util.regex.Pattern.compile("<node\\b[^>]*>").matcher(xml);
            while (nm.find() && tags.size() < 800) tags.add(nm.group());
        } catch (Throwable ignored) {
        }
        return tags;
    }

    private static int[] rootFindTextCenter(String target) {
        try {
            String xml = rootDumpUi();
            if (xml.isEmpty()) return null;
            String q = normText(target);
            if (q.isEmpty()) return null;
            int bestScore = -1;
            int[] bestCenter = null;
            for (String tag : rootNodeTags(xml)) {
                String t = tagAttr(tag, "text");
                String d = tagAttr(tag, "content-desc");
                String h = tagAttr(tag, "hint");
                int sc = Math.max(scoreText(t, q), Math.max(scoreText(d, q), scoreText(h, q)));
                if (sc < 0) continue;
                int[] b = tagBounds(tag);
                if (b == null) continue;
                if (sc > bestScore) {
                    bestScore = sc;
                    bestCenter = new int[]{(b[0] + b[2]) / 2, (b[1] + b[3]) / 2};
                    if (sc >= 100) break;
                }
            }
            return bestCenter;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String normText(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c)) sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    private static int scoreText(String raw, String q) {
        String label = normText(raw);
        if (label.isEmpty() || q.isEmpty()) return -1;
        if (label.equals(q)) return 100;
        if (label.startsWith(q)) return 86 - Math.min(12, label.length() - q.length());
        if (label.endsWith(q)) return 76 - Math.min(12, label.length() - q.length());
        if (label.contains(q)) return 68 - Math.min(16, label.length() - q.length());
        return -1;
    }

    private static boolean rootFocusEditable() {
        try {
            String xml = rootDumpUi();
            if (xml.isEmpty()) return false;
            for (String tag : rootNodeTags(xml)) {
                String cls = tagAttr(tag, "class");
                boolean ed = cls.contains("EditText") || "true".equalsIgnoreCase(tagAttr(tag, "editable"));
                if (!ed) continue;
                int[] b = tagBounds(tag);
                if (b == null) continue;
                int cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2;
                RootShell.Result r = RootShell.exec("input tap " + cx + " " + cy, 4000L);
                return r.ok();
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 给界面状态栏用的简短动作描述，让用户知道小灵现在在干什么。 */
    public static String describeAction(String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        if (k.startsWith("screen") || k.equals("ui") || k.contains("读屏")) return "正在读取当前屏幕…";
        if (k.startsWith("wait")) return "正在等界面加载…";
        if (k.startsWith("launch:") || k.startsWith("open:") || k.startsWith("open_pkg:") || k.startsWith("start:")) return "正在打开应用…";
        if (k.startsWith("input:focus") || k.equals("focus")) return "正在点击输入框…";
        if (k.startsWith("input:text") || k.startsWith("input:type") || k.startsWith("input:输入")) return "正在输入文字…";
        if (k.startsWith("input:click") || k.startsWith("input:tap") || k.startsWith("input:点击")) return "正在点击屏幕…";
        if (k.startsWith("input:scroll") || k.startsWith("input:swipe")) return "正在滑动屏幕…";
        if (k.startsWith("input:find") || k.startsWith("input:scrollto")) return "正在查找界面元素…";
        if (k.startsWith("input:key")) return "正在发送按键…";
        if (k.startsWith("root:")) return "正在执行 Root 命令…";
        if (k.startsWith("kill:") || k.startsWith("freeze:") || k.startsWith("unfreeze:")
                || k.startsWith("clear_data:") || k.startsWith("grant:") || k.startsWith("revoke:")) return "正在执行系统操作…";
        if (k.startsWith("back") || k.startsWith("global:back")) return "正在返回上一页…";
        if (k.startsWith("home") || k.startsWith("global:home")) return "正在回到桌面…";
        return "正在执行系统操作…";
    }

    private static boolean rootClickText(String target) {
        int[] c = rootFindTextCenter(target);
        if (c == null) return false;
        RootShell.Result tap = RootShell.exec("input tap " + c[0] + " " + c[1]);
        return tap.ok();
    }

    private static String rootScreenSummary(String ctxHint) {
        try {
            String xml = rootDumpUi();
            if (xml.isEmpty()) return "Root 也读不到界面结构（可能是视频/游戏画面），可以让用户发截图或直接描述页面";
            StringBuilder click = new StringBuilder();
            StringBuilder texts = new StringBuilder();
            HashSet<String> seenText = new HashSet<>();
            HashSet<String> seenClick = new HashSet<>();
            int clicks = 0;
            for (String tag : rootNodeTags(xml)) {
                String t = tagAttr(tag, "text").trim();
                String d = tagAttr(tag, "content-desc").trim();
                String h = tagAttr(tag, "hint").trim();
                String cls = tagAttr(tag, "class");
                boolean editable = cls.contains("EditText") || "true".equalsIgnoreCase(tagAttr(tag, "editable"));
                String label = !t.isEmpty() ? t : (!d.isEmpty() ? d : h);
                if (label.isEmpty() && editable) label = "输入框";
                if (label.isEmpty()) continue;
                if (seenText.add(label)) {
                    if (texts.length() > 0) texts.append(" | ");
                    texts.append(label);
                }
                boolean clickable = "true".equalsIgnoreCase(tagAttr(tag, "clickable"));
                if (clicks < 26 && (clickable || editable)) {
                    int[] b = tagBounds(tag);
                    if (b != null) {
                        int cx = (b[0] + b[2]) / 2, cy = (b[1] + b[3]) / 2;
                        String key = label + "@" + cx + "," + cy;
                        if (seenClick.add(key)) {
                            if (click.length() > 0) click.append("；");
                            click.append(label);
                            if (editable) click.append("（输入框）");
                            click.append(" @(").append(cx).append(',').append(cy).append(')');
                            clicks++;
                        }
                    }
                }
            }
            StringBuilder out = new StringBuilder();
            out.append("当前界面（root 读取）\n");
            if (click.length() > 0) out.append("可点控件：").append(click).append('\n');
            if (texts.length() > 0) out.append("界面文字：").append(texts);
            return out.toString().trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 读取当前屏幕文字：无障碍优先，没有就 root uiautomator dump。 */
    public static String screenText(Context ctx) {
        String t = "";
        try {
            t = PetKeyAccessibilityService.screenText();
        } catch (Throwable ignored) {
        }
        if (t != null && !t.trim().isEmpty()) return t.trim();
        if (ctx == null || RootShell.state(ctx) != RootShell.ST_GRANTED) return "";
        try {
            String xml = rootDumpUi();
            if (xml.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            HashSet<String> seen = new HashSet<>();
            for (String tag : rootNodeTags(xml)) {
                String t1 = tagAttr(tag, "text").trim();
                String d1 = tagAttr(tag, "content-desc").trim();
                String h1 = tagAttr(tag, "hint").trim();
                String add = !t1.isEmpty() ? t1 : (!d1.isEmpty() ? d1 : h1);
                if (add.isEmpty() || !seen.add(add)) continue;
                if (sb.length() > 0) sb.append(" | ");
                sb.append(add);
                if (sb.length() > 1200) break;
            }
            String out = sb.toString().trim();
            return out.length() > 1100 ? out.substring(0, 1100) + "…" : out;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 读取当前界面摘要（可点控件 + 坐标），供 AI 精准操作。 */
    public static String screenSummary(Context ctx) {
        if (PetKeyAccessibilityService.isConnected()) {
            String info = PetKeyAccessibilityService.screenInfo();
            if (info != null && !info.trim().isEmpty()) return clip(info, 2400);
        }
        if (ctx != null && RootShell.isAvailable(ctx)) {
            String info = rootScreenSummary("");
            if (info != null && !info.trim().isEmpty()) return clip(info, 2400);
        }
        boolean pending = RootShell.state(ctx) == RootShell.ST_PENDING;
        if (pending) return "Root 授权弹窗正在等你点「允许」；或者开启无障碍服务后我就能读取界面";
        return "现在读不到界面：无障碍服务未开启，也没有 Root 权限。请先开启「小灵音量键控制」无障碍服务，或让我申请 Root";
    }

    // ==================== Root / 无障碍权限操作 ====================

    private static final String ACC_COMPONENT = "com.xiaoling.pro/com.xiaoling.pro.PetKeyAccessibilityService";

    private static String shellQuote(String s) {
        return "'" + (s == null ? "" : s.replace("'", "'\\''")) + "'";
    }

    public static boolean accessibilityEnabledInSettings(Context ctx) {
        if (ctx == null) return false;
        try {
            String s = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s != null && s.toLowerCase(Locale.ROOT).contains("petkeyaccessibilityservice");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String accessibilityStatus(Context ctx) {
        if (PetKeyAccessibilityService.isConnected()) return "无障碍服务已开启并已连接";
        if (accessibilityEnabledInSettings(ctx)) return "无障碍服务已启用，系统正在连接（等 2~3 秒；不行就关掉再开一次）";
        return "无障碍服务未开启";
    }

    /** 有 Root 时直接改系统无障碍开关：开启/关闭小灵自己的无障碍服务；没有 Root 就打开设置页。 */
    public static String enableAccessibilityByRoot(Context ctx, boolean enable) {
        if (ctx == null) return "不可用";
        if (!RootShell.isAvailable(ctx)) {
            openPanel(ctx, "accessibility");
            return "没有 Root，已打开无障碍设置页：请在「已下载的服务 / 已安装的应用」里开启「小灵音量键控制」";
        }
        try {
            RootShell.Result curR = RootShell.exec("settings get secure enabled_accessibility_services", 3500L);
            String cur = curR.out == null ? "" : curR.out.trim();
            if (cur.equalsIgnoreCase("null")) cur = "";
            List<String> list = new ArrayList<>();
            if (!cur.isEmpty()) {
                for (String part : cur.split(":")) {
                    String p = part.trim();
                    if (p.isEmpty()) continue;
                    if (p.toLowerCase(Locale.ROOT).contains("petkeyaccessibilityservice")) continue;
                    if (!list.contains(p)) list.add(p);
                }
            }
            if (enable) list.add(ACC_COMPONENT);
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) joined.append(':');
                joined.append(list.get(i));
            }
            String cmd = "settings put secure enabled_accessibility_services " + shellQuote(joined.toString())
                    + "; settings put secure accessibility_enabled " + (list.isEmpty() ? "0" : "1");
            RootShell.Result r = RootShell.exec(cmd, 6000L);
            if (r.ok()) {
                if (enable) {
                    try { Haptics.tap(ctx); } catch (Throwable ignored) {}
                    return "已通过 Root 开启无障碍服务「小灵音量键控制」，几秒内自动连上";
                }
                return list.isEmpty() ? "已关闭无障碍服务" : "已关闭小灵的无障碍服务";
            }
            openPanel(ctx, "accessibility");
            return "用 Root 修改无障碍失败（" + clip(r.text(), 80) + "），已打开无障碍设置页，请手动打开";
        } catch (Throwable t) {
            openPanel(ctx, "accessibility");
            return "用 Root 修改无障碍失败，已打开无障碍设置页，请手动打开";
        }
    }

    private static String accessibilityAction(Context ctx, String arg) {
        String a = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        if (a.isEmpty() || a.contains("status") || a.contains("状态") || a.contains("check")) {
            return accessibilityStatus(ctx);
        }
        boolean on = a.contains("on") || a.contains("开") || a.contains("enable") || a.equals("1");
        boolean off = a.contains("off") || a.contains("关") || a.contains("disable");
        if (on == off) return "要说开还是关无障碍，例如 acc:on 或 acc:off";
        return enableAccessibilityByRoot(ctx, on);
    }

    private static String rootRequestAction(Context ctx) {
        int st = RootShell.state(ctx);
        if (st == RootShell.ST_GRANTED) return RootShell.status(ctx);
        if (st == RootShell.ST_NO_ROOT) return RootShell.status(ctx);
        boolean ok = RootShell.request(ctx);
        if (ok) return RootShell.status(ctx);
        if (RootShell.state(ctx) == RootShell.ST_PENDING) {
            return "已弹出 Root 管理器授权窗口，请点「允许」；点完再让我操作就行";
        }
        return RootShell.status(ctx);
    }

    private static String waitAction(String arg) {
        String a = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(a);
        int ms = 500;
        if (m.find()) {
            try { ms = Integer.parseInt(m.group()); } catch (Exception ignored) {}
        }
        ms = Math.max(50, Math.min(8000, ms));
        sleepQuiet(ms);
        return "已等待 " + ms + " 毫秒";
    }

    /** 手机控制自检：一次看清 Root、无障碍、当前应用、可读文字。 */
    public static String selfCheck(Context ctx) {
        boolean acc = PetKeyAccessibilityService.isConnected();
        String root = RootShell.permissionLine(ctx);
        String pkg = PetKeyAccessibilityService.currentPackage();
        StringBuilder sb = new StringBuilder();
        sb.append("手机控制自检\n");
        sb.append("Root：").append(root).append('\n');
        sb.append("无障碍：").append(accessibilityStatus(ctx)).append('\n');
        if (acc) {
            sb.append("当前应用：").append(pkg.isEmpty() ? "未知" : pkg).append('\n');
            String txt = PetKeyAccessibilityService.screenText();
            sb.append("可读界面文字：").append(txt == null ? 0 : txt.length()).append(" 字");
        } else {
            sb.append("提示：有 Root 可让我说「开启无障碍」自动打开；没 Root 可在设置→无障碍开启「小灵音量键控制」");
        }
        return sb.toString();
    }

    // ==================== Root 深层能力：应用冻结/权限/动画/深色/性能/系统信息 ====================

    private static String resolvePackage(Context ctx, String input) {
        String q = input == null ? "" : input.trim();
        if (q.isEmpty()) return "";
        if (q.matches("[a-zA-Z0-9._]+") && q.contains(".")) {
            try {
                ctx.getPackageManager().getApplicationInfo(q, 0);
                return q;
            } catch (Throwable ignored) {
            }
        }
        String nq = normText(q);
        if (nq.isEmpty()) return "";
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            List<android.content.pm.ApplicationInfo> apps = pm.getInstalledApplications(0);
            String best = "";
            int bestScore = -1;
            for (android.content.pm.ApplicationInfo ai : apps) {
                if (ai == null) continue;
                CharSequence cs = pm.getApplicationLabel(ai);
                String label = cs == null ? "" : cs.toString();
                int sc = scoreText(label, nq);
                String pn = ai.packageName == null ? "" : ai.packageName.toLowerCase(Locale.ROOT);
                int sc2 = scoreText(pn, nq);
                if (sc2 > sc) sc = sc2;
                if (sc > bestScore) {
                    bestScore = sc;
                    best = ai.packageName;
                }
            }
            return bestScore >= 0 ? best : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean requireRoot(Context ctx, String why) {
        // request() 内部先查已授权缓存，没有再拉起授权弹窗并等待，避免重复 su 探测
        return RootShell.request(ctx);
    }

    private static String setAppFrozen(Context ctx, String name, boolean freeze) {
        String app = name == null ? "" : name.trim();
        if (app.isEmpty()) return freeze ? "要冻结哪个应用？" : "要解冻哪个应用？";
        String pkg = resolvePackage(ctx, app);
        if (pkg.isEmpty()) return "手机里没找到叫「" + app + "」的应用";
        if (pkg.equals(ctx.getPackageName())) return "不能冻结小灵 Pro 自己";
        if (!requireRoot(ctx, "冻结/解冻应用")) {
            return "冻结/解冻应用需要 Root：" + RootShell.status(ctx);
        }
        RootShell.Result r;
        if (freeze) {
            r = RootShell.exec("pm disable-user --user 0 " + pkg, 7000L);
        } else {
            r = RootShell.exec("pm enable " + pkg, 7000L);
        }
        if (r.ok()) {
            return freeze
                    ? "已冻结「" + app + "」（" + pkg + "）：桌面图标暂时消失、后台不再自启，说「解冻" + app + "」就能恢复（root）"
                    : "已解冻「" + app + "」（" + pkg + "），桌面图标和后台已恢复（root）";
        }
        return (freeze ? "冻结" : "解冻") + "「" + app + "」失败：" + clip(r.text(), 100);
    }

    private static String clearAppData(Context ctx, String name) {
        String app = name == null ? "" : name.trim();
        if (app.isEmpty()) return "要清空哪个应用的数据？";
        String pkg = resolvePackage(ctx, app);
        if (pkg.isEmpty()) return "手机里没找到叫「" + app + "」的应用";
        if (pkg.equals(ctx.getPackageName())) return "不能清空小灵 Pro 自己的数据，不然会把设置和歌单都清掉";
        if (!requireRoot(ctx, "清空应用数据")) return "清空应用数据需要 Root：" + RootShell.status(ctx);
        RootShell.Result r = RootShell.exec("pm clear " + pkg, 8000L);
        if (r.ok()) return "已清空「" + app + "」的全部数据（包括登录状态和本地缓存，root）";
        return "清空「" + app + "」数据失败：" + clip(r.text(), 100);
    }

    private static String permissionGrant(Context ctx, String rest, boolean grant) {
        String[] parts = rest == null ? new String[0] : rest.trim().split("\\s+", 2);
        if (parts.length < 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            return "格式：grant:应用 权限（例如 grant:微信 CAMERA 或 grant:com.tencent.mm android.permission.RECORD_AUDIO）";
        }
        String pkg = resolvePackage(ctx, parts[0]);
        if (pkg.isEmpty()) return "手机里没找到叫「" + parts[0] + "」的应用";
        if (!requireRoot(ctx, "授予/收回权限")) return "修改应用权限需要 Root：" + RootShell.status(ctx);
        String p = parts[1].trim();
        String alias = p.toLowerCase(Locale.ROOT);
        String perm = p;
        String appOp = "";
        if (!alias.startsWith("android.permission.") && !alias.contains(".")) {
            if (alias.contains("相机") || alias.contains("相机") || alias.contains("camera")) perm = "android.permission.CAMERA";
            else if (alias.contains("麦克风") || alias.contains("录音") || alias.contains("mic") || alias.contains("audio")) perm = "android.permission.RECORD_AUDIO";
            else if (alias.contains("后台定位")) perm = "android.permission.ACCESS_BACKGROUND_LOCATION";
            else if (alias.contains("精确定位") || alias.contains("位置") || alias.contains("定位") || alias.contains("location")) perm = "android.permission.ACCESS_FINE_LOCATION";
            else if (alias.contains("通讯录") || alias.contains("联系人") || alias.contains("contact")) perm = "android.permission.READ_CONTACTS";
            else if (alias.contains("短信") || alias.contains("sms")) perm = "android.permission.READ_SMS";
            else if (alias.contains("电话") || alias.contains("拨号") || alias.contains("call")) perm = "android.permission.CALL_PHONE";
            else if (alias.contains("手机状态") || alias.contains("phone")) perm = "android.permission.READ_PHONE_STATE";
            else if (alias.contains("相册") || alias.contains("存储") || alias.contains("storage") || alias.contains("photo")) perm = "android.permission.READ_EXTERNAL_STORAGE";
            else if (alias.contains("悬浮窗") || alias.contains("overlay")) { perm = ""; appOp = "SYSTEM_ALERT_WINDOW"; }
            else if (alias.contains("修改设置") || alias.contains("write_settings")) { perm = ""; appOp = "WRITE_SETTINGS"; }
            else if (alias.contains("后台弹窗")) { perm = ""; appOp = "SYSTEM_ALERT_WINDOW"; }
            else return "不认识的权限「" + p + "」，可直接写完整权限名 android.permission.XXX";
        }
        RootShell.Result r;
        if (!appOp.isEmpty()) {
            r = RootShell.exec("appops set " + pkg + " " + appOp + " " + (grant ? "allow" : "deny"), 6000L);
        } else {
            r = RootShell.exec("pm " + (grant ? "grant " : "revoke ") + pkg + " " + perm, 7000L);
        }
        if (r.ok()) return "已" + (grant ? "授予" : "收回") + "「" + parts[0] + "」的权限 " + (appOp.isEmpty() ? perm : appOp) + "（root）";
        return (grant ? "授予" : "收回") + "权限失败：" + clip(r.text(), 100);
    }

    private static String animationScale(Context ctx, String arg) {
        String a = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        float scale = -1f;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(a);
        if (m.find()) {
            try { scale = Float.parseFloat(m.group(1)); } catch (Exception ignored) {}
        }
        if (scale < 0f) {
            if (a.contains("关") || a.contains("off") || a.contains("无")) scale = 0f;
            else if (a.contains("半") || a.contains("0.5")) scale = 0.5f;
            else if (a.contains("默认") || a.contains("恢复") || a.contains("reset") || a.contains("1")) scale = 1f;
        }
        if (scale < 0f || scale > 2f) {
            return "动画速度要一个 0~2 的数字，例如 anim:0.5、anim:0（关闭）、anim:1（默认）";
        }
        if (!requireRoot(ctx, "调整系统动画")) return "调整系统动画需要 Root：" + RootShell.status(ctx);
        String v = String.valueOf(scale);
        RootShell.Result r = RootShell.exec("settings put global window_animation_scale " + v
                + "; settings put global transition_animation_scale " + v
                + "; settings put global animator_duration_scale " + v, 6000L);
        if (r.ok()) return "系统动画缩放已调为 " + scale + "x（窗口 / 过渡 / 时长），回到桌面和切应用会立刻变快（root）";
        return "调系统动画失败：" + clip(r.text(), 100);
    }

    private static String nightMode(Context ctx, String arg) {
        String a = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        String mode;
        if (a.contains("自动") || a.contains("auto")) mode = "auto";
        else if (a.contains("关") || a.contains("off") || a.contains("no") || a.contains("日间") || a.contains("浅色")) mode = "no";
        else if (a.contains("开") || a.contains("on") || a.contains("yes") || a.contains("深色") || a.contains("夜间") || a.contains("dark") || a.isEmpty()) mode = "yes";
        else return "深色模式要说开、关或自动，例如 dark:on / dark:off / dark:auto";
        if (!requireRoot(ctx, "切换深色模式")) return "切换系统深色模式需要 Root：" + RootShell.status(ctx);
        RootShell.Result r = RootShell.exec("cmd uimode night " + mode, 6000L);
        if (r.ok()) return "系统深色模式已设为：" + ("yes".equals(mode) ? "开启" : ("no".equals(mode) ? "关闭" : "跟随系统自动"));
        return "切换深色模式失败：" + clip(r.text(), 100);
    }

    private static String performanceBoost(Context ctx) {
        if (!requireRoot(ctx, "性能加速")) return "性能加速需要 Root：" + RootShell.status(ctx);
        RootShell.Result r = RootShell.exec("settings put global window_animation_scale 0.5; "
                + "settings put global transition_animation_scale 0.5; "
                + "settings put global animator_duration_scale 0.5; "
                + "am kill-all; pm trim-caches 999G; echo ok", 12000L);
        if (r.ok()) return "已开启性能加速（root）：系统动画 0.5x、结束空闲后台进程并清理应用缓存；打游戏更稳。说「恢复默认动画」可还原 1x";
        return "性能加速执行失败：" + clip(r.text(), 100);
    }

    private static String trimCaches(Context ctx) {
        if (!requireRoot(ctx, "清理系统缓存")) return "清理系统缓存需要 Root：" + RootShell.status(ctx);
        RootShell.Result r = RootShell.exec("pm trim-caches 999G", 10000L);
        if (r.ok()) return "已让系统清理各应用缓存（不删账号和数据，root）" + (r.out == null || r.out.trim().isEmpty() ? "" : "：" + clip(r.out, 80));
        return "清理缓存失败：" + clip(r.text(), 100);
    }

    private static String systemInfo(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("设备 ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL);
        sb.append("｜Android ").append(android.os.Build.VERSION.RELEASE).append("（API ").append(android.os.Build.VERSION.SDK_INT).append("）");
        try {
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            sb.append("｜屏幕 ").append(dm.widthPixels).append('×').append(dm.heightPixels);
        } catch (Throwable ignored) {}
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                sb.append("｜内存可用 ").append(Math.round(mi.availMem / 1048576f)).append("MB / 共 ").append(Math.round(mi.totalMem / 1048576f)).append("MB");
            }
        } catch (Throwable ignored) {}
        try {
            android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            android.content.Intent b = androidx.core.content.ContextCompat.registerReceiver(
                    ctx, null, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
            if (b != null) {
                int level = b.getIntExtra("level", -1), scale = b.getIntExtra("scale", 100);
                int temp = b.getIntExtra("temperature", 0);
                int st = b.getIntExtra("status", 0);
                boolean charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                        || st == android.os.BatteryManager.BATTERY_STATUS_FULL;
                if (level >= 0 && scale > 0) sb.append("｜电量 ").append(level * 100 / scale).append('%');
                if (temp > 0) sb.append(" ").append(temp / 10f).append("℃");
                sb.append(charging ? " 充电中" : " 未充电");
            }
        } catch (Throwable ignored) {}
        try {
            java.io.File data = ctx.getFilesDir();
            if (data != null) {
                android.os.StatFs sf = new android.os.StatFs(data.getPath());
                long free = sf.getAvailableBytes(), total = sf.getTotalBytes();
                sb.append("｜存储可用 ").append(Math.round(free / 1073741824f * 10) / 10f).append("GB / 共 ").append(Math.round(total / 1073741824f * 10) / 10f).append("GB");
            }
        } catch (Throwable ignored) {}
        sb.append('\n').append(RootShell.permissionLine(ctx));
        sb.append("；").append(accessibilityStatus(ctx));
        String pkg = PetKeyAccessibilityService.currentPackage();
        if (PetKeyAccessibilityService.isConnected() && pkg != null && !pkg.isEmpty()) sb.append("；当前前台应用 ").append(pkg);
        return sb.toString();
    }

    private static String rebootDevice(Context ctx, boolean recovery) {
        if (!requireRoot(ctx, "重启设备")) return "重启手机需要 Root：" + RootShell.status(ctx);
        RootShell.exec(recovery ? "reboot recovery" : "reboot", 1500L);
        return recovery ? "正在通过 Root 重启到 Recovery 模式…" : "正在通过 Root 重启手机…";
    }

    private static String killApp(Context ctx, String arg) {
        String input = arg == null ? "" : arg.trim();
        if (input.isEmpty()) return "要结束哪个应用？可以写应用名或包名";
        String pkg = resolvePackage(ctx, input);
        if (pkg.isEmpty() && input.matches("[a-zA-Z0-9._]+")) pkg = input;
        if (pkg.isEmpty() || !pkg.matches("[a-zA-Z0-9._]+")) return "没找到应用「" + clip(input, 30) + "」";
        if (pkg.equals(ctx.getPackageName())) return "不能结束小灵 Pro 自己";
        if (!RootShell.isAvailable(ctx) && !RootShell.request(ctx)) {
            return "结束其它应用需要 Root：" + RootShell.status(ctx);
        }
        RootShell.Result r = RootShell.exec("am force-stop " + pkg);
        return r.ok() ? "已结束「" + input + "」（" + pkg + "）的后台进程（root）" : "结束应用失败：" + clip(r.text(), 100);
    }

    /** 给 AI 的 [OPEN] / [SYSTEM]app: 兜底：按应用名打开任意已安装应用，找不到返回 null。 */
    public static String openAppByName(Context ctx, String text) {
        String n = text == null ? "" : text.trim();
        if (n.isEmpty()) return null;
        n = n.replaceFirst("^(打开|启动|运行|开一下|帮我打开|给我打开)[:： ]*", "").trim();
        if (n.isEmpty()) return null;
        String pkg = resolvePackage(ctx, n);
        if (pkg.isEmpty()) return null;
        return launchPackage(ctx, pkg);
    }

    private static String launchPackage(Context ctx, String arg) {
        String input = arg == null ? "" : arg.trim();
        if (input.isEmpty()) return "要打开哪个应用？可以写应用名或包名";
        String pkg = resolvePackage(ctx, input);
        if (pkg.isEmpty() && input.matches("[a-zA-Z0-9._]+")) {
            try {
                ctx.getPackageManager().getApplicationInfo(input, 0);
                pkg = input;
            } catch (Throwable ignored) {
            }
        }
        if (pkg.isEmpty()) return "手机里没找到叫「" + clip(input, 30) + "」的应用";
        String shown = input;
        try {
            CharSequence lbl = ctx.getPackageManager().getApplicationLabel(ctx.getPackageManager().getApplicationInfo(pkg, 0));
            if (lbl != null && lbl.length() > 0 && input.matches("[a-zA-Z0-9._]+")) shown = lbl.toString();
        } catch (Throwable ignored) {
        }
        Intent launch = null;
        try {
            launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch == null) launch = ctx.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        } catch (Throwable ignored) {
        }
        if (launch == null) return "找到了「" + shown + "」（" + pkg + "），但它没有可启动的界面";
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return launchAppVerified(ctx, pkg, launch, shown);
    }

    /**
     * 12.26.44：真正把应用切到前台，并且校验结果。
     * 之前直接 startActivity 在 Android 10+ 后台会被系统静默拦截，调用不抛异常却根本没打开，
     * 结果还回复「已打开」——现在按 直接启动→前台校验→Root am start/monkey→PendingIntent 的顺序兜底，
     * 每一步都尽量确认应用真的到了前台，确认不了就如实说，不再假成功。
     */
    private static String launchAppVerified(Context ctx, String pkg, Intent launch, String shown) {
        // 1) 普通 startActivity（放在主线程，部分 ROM 只在主线程放行）
        directStartActivity(ctx, launch);
        sleepQuiet(280);
        boolean accConnected = PetKeyAccessibilityService.isConnected();
        if (accConnected) {
            if (verifyForeground(ctx, pkg, 1100L, false)) {
                return "已打开「" + shown + "」";
            }
        } else if (RootShell.state(ctx) == RootShell.ST_GRANTED) {
            if (verifyForeground(ctx, pkg, 900L, true)) {
                return "已打开「" + shown + "」";
            }
        }

        // 2) Root 直接启动（am start，失败再用 monkey），并校验真正到了前台
        if (RootShell.request(ctx)) {
            RootShell.Result r = RootShell.exec("am start --user 0 " + buildAmStartArgs(launch), 6500L);
            boolean amOk = amOutputOk(r);
            if (amOk && verifyForeground(ctx, pkg, 1500L, true)) {
                return "已打开「" + shown + "」（root 启动并已确认在前台）";
            }
            // am start 没报错但没检测到前台，或者报错了：再用 monkey 兜底一次
            RootShell.Result m = RootShell.exec("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1", 6000L);
            boolean monkeyOk = m.ok() && m.text() != null && m.text().toLowerCase(Locale.ROOT).contains("events injected");
            if (monkeyOk && verifyForeground(ctx, pkg, 1500L, true)) {
                return "已打开「" + shown + "」（root 启动并已确认在前台）";
            }
            if (amOk && !accConnected && !hasRootTop()) {
                // 有些 ROM 的 dumpsys 格式读不到前台，但 am start 明确返回 Starting 且无报错，先如实标为已发出
                String at = r.text() == null ? "" : r.text().toLowerCase(Locale.ROOT);
                if (at.contains("starting:") || at.contains("status: ok")) {
                    return "已用 root 启动「" + shown + "」，但没读到前台状态；如果画面没切过去就再让我打开一次";
                }
            }
            String err = !amOk ? clip(r.text(), 100) : (!monkeyOk ? clip(m.text(), 100) : "前台没有检测到 " + pkg);
            return "打开「" + shown + "」失败：" + err;
        }

        // 3) 没 Root：PendingIntent 再试一次（部分系统对 PendingIntent 启动更宽松）
        try {
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(ctx, 0, launch,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            pi.send();
            sleepQuiet(350);
            if (accConnected && verifyForeground(ctx, pkg, 1000L, false)) {
                return "已打开「" + shown + "」";
            }
        } catch (Throwable ignored) {
        }

        if (accConnected) {
            return "没能把「" + shown + "」切到前台：系统拦截了后台启动（小灵现在不在前台）。把小灵的无障碍服务打开，或者授权 Root 后我就能直接拉起它";
        }
        return "已向系统发出打开「" + shown + "」的请求，但小灵没连无障碍、也没有 Root，确认不了它有没有弹到前台；如果没打开，把无障碍或 Root 打开后我再试一次就能直接拉起";
    }

    private static void directStartActivity(Context ctx, final Intent intent) {
        if (ctx == null || intent == null) return;
        Runnable run = () -> {
            try {
                ctx.startActivity(intent);
            } catch (Throwable ignored) {
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            run.run();
            return;
        }
        try {
            final CountDownLatch latch = new CountDownLatch(1);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                run.run();
                latch.countDown();
            });
            latch.await(900L, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
    }

    private static String buildAmStartArgs(Intent intent) {
        StringBuilder a = new StringBuilder();
        ComponentName cn = intent.getComponent();
        if (cn != null) {
            a.append("-n ").append(shellQuote(cn.flattenToShortString()));
        } else if (intent.getPackage() != null) {
            a.append("-p ").append(shellQuote(intent.getPackage()));
        } else if (intent.getSelector() != null) {
            // 少见，不处理 selector
        }
        if (intent.getAction() != null) a.append(" -a ").append(shellQuote(intent.getAction()));
        if (intent.getData() != null) a.append(" -d ").append(shellQuote(intent.getDataString()));
        if (intent.getType() != null) a.append(" -t ").append(shellQuote(intent.getType()));
        if (intent.getCategories() != null) {
            for (String c : intent.getCategories()) {
                if (c != null) a.append(" -c ").append(shellQuote(c));
            }
        }
        a.append(" -f ").append(intent.getFlags() | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            Bundle ex = intent.getExtras();
            if (ex != null) {
                for (String key : ex.keySet()) {
                    if (key == null) continue;
                    Object v = ex.get(key);
                    if (v instanceof String) a.append(" --es ").append(shellQuote(key)).append(' ').append(shellQuote((String) v));
                    else if (v instanceof Integer) a.append(" --ei ").append(shellQuote(key)).append(' ').append(((Integer) v).intValue());
                    else if (v instanceof Boolean) a.append(" --ez ").append(shellQuote(key)).append(' ').append(((Boolean) v).booleanValue());
                    else if (v instanceof Long) a.append(" --el ").append(shellQuote(key)).append(' ').append(((Long) v).longValue());
                }
            }
        } catch (Throwable ignored) {
        }
        return a.toString();
    }

    private static boolean amOutputOk(RootShell.Result r) {
        if (r == null || !r.ok()) return false;
        String t = r.text();
        t = t == null ? "" : t.toLowerCase(Locale.ROOT);
        return !t.contains("error") && !t.contains("does not exist") && !t.contains("permission denial")
                && !t.contains("exception") && !t.contains("unable to") && !t.contains("no activities found");
    }

    private static boolean hasRootTop() {
        return !rootTopDump().isEmpty();
    }

    private static String rootTopDump() {
        try {
            RootShell.Result r = RootShell.exec("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|ResumedActivity|mFocusedApp' | head -6; "
                    + "dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp' | head -4", 2500L);
            return r.ok() && r.out != null ? r.out : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean verifyForeground(Context ctx, String pkg, long timeoutMs, boolean allowRoot) {
        if (pkg == null || pkg.isEmpty()) return false;
        long end = android.os.SystemClock.uptimeMillis() + Math.max(200L, timeoutMs);
        int rootChecks = 0;
        while (true) {
            try {
                if (PetKeyAccessibilityService.isConnected()) {
                    String cp = PetKeyAccessibilityService.currentPackage();
                    if (pkg.equals(cp)) return true;
                }
            } catch (Throwable ignored) {
            }
            if (allowRoot && rootChecks < 3) {
                String top = rootTopDump();
                if (!top.isEmpty() && top.contains(pkg)) return true;
                rootChecks++;
            }
            if (android.os.SystemClock.uptimeMillis() >= end) break;
            sleepQuiet(180);
        }
        if (allowRoot) {
            String top = rootTopDump();
            if (top.contains(pkg)) return true;
        }
        return false;
    }

    private static String openUrl(Context ctx, String arg) {
        String url = arg == null ? "" : arg.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://" + url;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return "已打开链接：" + clip(url, 80);
        } catch (Throwable t) {
            return "打开链接失败：" + t.getClass().getSimpleName();
        }
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.replace("\r", "").trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    // ==================== 本地快捷指令（不依赖云端 AI，秒回） ====================

    /**
     * 高置信度的本地系统指令：命中返回结果，否则返回 null 继续走云端 AI。
     * 只匹配整句，不抢“播放周杰伦”这类需要搜索的请求。
     */
    public static String tryLocal(Context ctx, String raw) {
        if (ctx == null || raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 40) return null;
        s = s.replaceAll("[\\s，。！!？?、~～]+", "");
        s = s.replaceFirst("^(小灵|小灵同学|你好小灵|嗨小灵)[，, ]*", "");
        s = s.replaceFirst("^(请|麻烦|帮我|帮忙|给我|你帮我|能不能|可不可以)+", "");
        s = s.replaceFirst("^(一下|下|把|将)", "");
        if (s.isEmpty()) return null;
        String low = s.toLowerCase(Locale.ROOT);

        // 手电筒
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "^(打开|开|开启|关掉|关闭|关|关了|切换)?(一下)?(手电筒|闪光灯)$").matcher(low);
        if (m.matches()) {
            String act = m.group(1) == null ? "toggle" : m.group(1);
            return torch(ctx, act);
        }
        m = java.util.regex.Pattern.compile("^(手电筒|闪光灯)(打开|开一下|开|开启|关闭|关掉|关|关了|切换)$").matcher(low);
        if (m.matches()) return torch(ctx, m.group(2));

        // 系统音量（必须明确说系统/手机/媒体/外放，避免抢软件内音量）
        m = java.util.regex.Pattern.compile(
                "^(系统|手机|媒体|外放)音量(调到|调成|设为|设置到|设置成)?(\\d{1,3})(%|百分之)?$").matcher(low);
        if (m.matches()) return systemVolume(ctx, m.group(3) + "%");
        m = java.util.regex.Pattern.compile(
                "^(系统|手机|媒体|外放)音量(调大|调高|大一点|加点|调小|调低|小一点|减点|静音|取消静音|恢复声音|最大|开大)(一点|一下|点)?$").matcher(low);
        if (m.matches()) return systemVolume(ctx, m.group(2));
        m = java.util.regex.Pattern.compile(
                "^(调大|调高|调小|调低|静音|取消静音|最大|开大)(一点|一下|点)?(系统|手机|媒体|外放)音量$").matcher(low);
        if (m.matches()) return systemVolume(ctx, m.group(1));

        // 亮度（明确说亮度/屏幕亮度；单独“亮度调高”直接改系统亮度）
        m = java.util.regex.Pattern.compile(
                "^(屏幕)?亮度(调到|调成|设为|设置为)?(\\d{1,3})(%|百分之)?$").matcher(low);
        if (m.matches()) return brightness(ctx, m.group(3) + "%");
        m = java.util.regex.Pattern.compile(
                "^(屏幕)?亮度(调亮|调暗|亮一点|暗一点|调高|调低|高一点|低一点|最大|最亮|最小|最暗|增加|减少|加一点|减一点)(一点|一下|点)?$").matcher(low);
        if (m.matches()) return brightness(ctx, m.group(2));
        m = java.util.regex.Pattern.compile(
                "^(调亮|调暗|调高|调低)(一点|一下|点)?(屏幕|屏幕亮度)$").matcher(low);
        if (m.matches()) return brightness(ctx, m.group(1));
        if (low.equals("屏幕太暗了") || low.equals("太暗了")) return brightness(ctx, "up");
        if (low.equals("屏幕太亮了") || low.equals("太亮了")) return brightness(ctx, "down");

        // 明确控制系统/后台/其它播放器
        m = java.util.regex.Pattern.compile(
                "^(系统音乐|系统声音|后台音乐|别的播放器|其它播放器|其他播放器|外部音乐)(播放|暂停|继续|下一首|上一首|切歌|停止)$").matcher(low);
        if (m.matches()) {
            String cmd = m.group(2);
            if (cmd.contains("暂停")) return mediaKey(ctx, "pause");
            if (cmd.contains("下一") || cmd.contains("切歌")) return mediaKey(ctx, "next");
            if (cmd.contains("上一")) return mediaKey(ctx, "prev");
            if (cmd.contains("停止")) return mediaKey(ctx, "stop");
            return mediaKey(ctx, "play");
        }

        // 普通播放控制：小灵播放器优先，没有就发给系统当前播放器
        if (low.matches("^(暂停|暂停播放|暂停音乐|暂停歌曲|停止播放|别放了|停一下)$")) {
            return smartPlayPause(ctx, false);
        }
        if (low.matches("^(播放|播放音乐|播放歌曲|继续播放|继续|恢复播放|接着放)$")) {
            return smartPlayPause(ctx, true);
        }
        if (low.matches("^(下一首|下一曲|下一首歌|切歌|换一首|下首)$")) {
            return smartNext(ctx);
        }
        if (low.matches("^(上一首|上一曲|上一首歌|上一曲歌|上首)$")) {
            return smartPrev(ctx);
        }

        // Root 状态 / 开 Root 命令
        if (low.matches("^(有没有root|有root吗|检查root|查看root|root状态|root可用吗|能不能root)$")) {
            return RootShell.status(ctx);
        }
        if (low.startsWith("root执行") || low.startsWith("用root") || low.startsWith("root命令")) {
            String cmd = s.replaceFirst("^(root执行|用root|root命令)[:：]?", "").trim();
            if (cmd.isEmpty()) return "要 root 执行什么命令？";
            return rootCommand(ctx, cmd);
        }
        if (low.matches("^(申请|获取|授权|打开|给我|要)?(root|root权限|超级用户权限)$")
                || low.contains("申请root") || low.contains("授权root") || low.matches("^(给root|root授权)$")) {
            return rootRequestAction(ctx);
        }
        if (low.matches("^(开启|打开|自动开启|开启自动)?无障碍(服务)?$") || low.contains("自动开启无障碍")) {
            return accessibilityAction(ctx, "on");
        }
        if (low.matches("^(关闭|关掉|关闭自动|关)无障碍(服务)?$")) {
            return accessibilityAction(ctx, "off");
        }
        if (low.matches("^(无障碍状态|查看无障碍|检查无障碍)$")) return accessibilityStatus(ctx);
        if (low.matches("^(手机控制自检|权限自检|控制自检|手机自检|自检)$")) return selfCheck(ctx);
        if (low.matches("^(系统信息|手机状态|设备信息|查看设备信息|手机信息|查看系统信息)$")) return systemInfo(ctx);
        if (low.matches("^(开启|打开)?(性能加速|游戏加速|系统加速|流畅加速|手机加速)$")) return performanceBoost(ctx);
        if (low.matches("^(清理缓存|清一下缓存|清缓存|清理应用缓存)$")) return trimCaches(ctx);

        m = java.util.regex.Pattern.compile("^(冻结|禁用|停用)(应用)?(.{1,30})$").matcher(low);
        if (m.matches() && !low.contains("冻结小灵")) return setAppFrozen(ctx, m.group(3), true);
        m = java.util.regex.Pattern.compile("^(解冻|恢复应用|解除冻结)(.{1,30})$").matcher(low);
        if (m.matches()) return setAppFrozen(ctx, m.group(2), false);
        m = java.util.regex.Pattern.compile("^(清空|清除)(应用)?(.{1,24})的数据$").matcher(low);
        if (m.matches()) return clearAppData(ctx, m.group(3));
        m = java.util.regex.Pattern.compile("^(打开|开启|开|关闭|关掉|关)(深色模式|夜间模式|暗色模式)$").matcher(low);
        if (m.matches()) return nightMode(ctx, m.group(1));
        if (low.matches("^(深色模式|夜间模式|暗色模式)$")) return nightMode(ctx, "on");
        if (low.matches("^(系统)?动画(调成|调到|设为|设置成)?(0(\\.\\d+)?|1(\\.0+)?|关闭|关|默认|恢复默认|半)$")
                || low.contains("恢复默认动画") || low.contains("动画恢复默认") || low.contains("动画调回默认")) {
            return animationScale(ctx, "1");
        }
        if (low.matches("^(重启手机|重启系统|重启设备)$")) return rebootDevice(ctx, false);

        // 系统开关：有 Root 直接切，没有 Root 打开对应设置页
        m = java.util.regex.Pattern.compile("^(打开|开启|关闭|关掉|关|开)(wifi|wlan|wi-fi|无线网|无线网络|移动数据|流量|蓝牙|飞行模式|免打扰|勿扰|定位|位置信息|nfc)$").matcher(low);
        if (m.matches()) {
            String act = m.group(1) + m.group(2);
            if (act.contains("wifi") || act.contains("wlan") || act.contains("wi-fi") || act.contains("无线")) return radioToggle(ctx, "wifi", m.group(1));
            if (act.contains("数据") || act.contains("流量")) return radioToggle(ctx, "data", m.group(1));
            if (act.contains("蓝牙")) return radioToggle(ctx, "bluetooth", m.group(1));
            if (act.contains("飞行")) return radioToggle(ctx, "airplane", m.group(1));
            if (act.contains("打扰") || act.contains("勿扰")) return radioToggle(ctx, "dnd", m.group(1));
            if (act.contains("nfc")) return radioToggle(ctx, "nfc", m.group(1));
            return radioToggle(ctx, "location", m.group(1));
        }

        // 任意已安装应用：「打开抖音 / 启动微信 / 打开 QQ」——本地直接走可靠启动，不等云端
        m = java.util.regex.Pattern.compile("^(打开|启动|运行|开一下|打开一下|帮我打开|给我打开)(.{2,30})$").matcher(low);
        if (m.matches()) {
            String appName = m.group(2).replaceAll("(这个|那个)?(应用|软件|app)$", "").trim();
            if (appName.length() >= 2) {
                String pkg = resolvePackage(ctx, appName);
                if (!pkg.isEmpty()) return launchPackage(ctx, pkg);
            }
        }

        // 系统设置面板
        if (low.matches("^(打开|进入|去|回到)?(wifi|wlan|wi-fi|无线网|无线网络|网络)(设置|页面|开关)?$")) {
            return openPanel(ctx, "wifi");
        }
        if (low.matches("^(打开|进入|去)?(蓝牙)(设置|页面|开关)?$")) {
            return openPanel(ctx, "bluetooth");
        }
        if (low.matches("^(打开|进入|去)?(系统设置|手机设置|安卓设置)$")) {
            return openPanel(ctx, "settings");
        }
        if (low.matches("^(打开|进入|去)?(声音设置|音量设置|铃声设置)$")) {
            return openPanel(ctx, "sound");
        }
        if (low.matches("^(打开|进入|去)?(显示设置|屏幕设置|亮度设置)$")) {
            return openPanel(ctx, "display");
        }
        if (low.matches("^(打开|进入|去)?(电池设置|省电设置|电量设置|省电模式)$")) {
            return openPanel(ctx, "battery");
        }
        if (low.matches("^(打开|进入|去)?(应用设置|应用管理|应用程序|管理应用)$")) {
            return openPanel(ctx, "apps");
        }
        if (low.matches("^(打开|进入|去)?(存储设置|存储空间|内存管理)$")) {
            return openPanel(ctx, "storage");
        }
        if (low.matches("^(打开|进入|去)?(定位设置|位置信息|位置服务|定位服务)$")) {
            return openPanel(ctx, "location");
        }
        if (low.matches("^(打开|进入|去)?(无障碍设置|无障碍服务|辅助功能)$")) {
            return openPanel(ctx, "accessibility");
        }
        if (low.matches("^(打开|进入|去)?(安全设置|隐私设置|权限管理)$")) {
            return openPanel(ctx, "security");
        }
        if (low.matches("^(打开|进入|去)?(日期时间|时间设置|日期设置|系统时间)$")) {
            return openPanel(ctx, "datetime");
        }
        if (low.matches("^(打开|进入|去)?(语言设置|系统语言|语言和输入法)$")) {
            return openPanel(ctx, "language");
        }
        if (low.matches("^(打开|进入|去)?(通知设置|通知管理)$")) {
            return openPanel(ctx, "notifications");
        }
        if (low.matches("^(打开|进入|去)?(免打扰设置|勿扰模式|免打扰)$")) {
            return openPanel(ctx, "dnd");
        }
        if (low.matches("^(打开|进入|去)?(飞行模式设置|飞行模式)$")) {
            return openPanel(ctx, "airplane");
        }

        // 系统应用
        if (low.matches("^(打开|进入|去|启动)?(相机|照相机|拍照)$")) return openSystemApp(ctx, "camera");
        if (low.matches("^(打开|进入|去|启动)?(相册|图库|照片)$")) return openSystemApp(ctx, "gallery");
        if (low.matches("^(打开|进入|去|启动)?(闹钟|时钟|闹铃)$")) return openSystemApp(ctx, "clock");
        if (low.matches("^(打开|进入|去|启动)?(日历|日程)$")) return openSystemApp(ctx, "calendar");
        if (low.matches("^(打开|进入|去|启动)?(计算器)$")) return openSystemApp(ctx, "calculator");
        if (low.matches("^(打开|进入|去|启动)?(联系人|通讯录)$")) return openSystemApp(ctx, "contacts");
        if (low.matches("^(打开|进入|去|启动)?(电话|拨号盘|拨号)$")) return openSystemApp(ctx, "dialer");
        if (low.matches("^(打开|进入|去|启动)?(浏览器)$")) return openSystemApp(ctx, "browser");
        if (low.matches("^(打开|进入|去|启动)?(地图)$")) return openSystemApp(ctx, "maps");
        if (low.matches("^(打开|进入|去|启动)?(短信|信息)$")) return openSystemApp(ctx, "messages");
        if (low.matches("^(打开|进入|去|启动)?(邮件|邮箱)$")) return openSystemApp(ctx, "email");

        // 全局动作（无障碍优先，没有无障碍时有 Root 也能做）
        if (low.matches("^(锁屏|锁定屏幕|锁一下屏幕|关闭屏幕)$")) return globalAction(ctx, "lock");
        if (low.matches("^(回桌面|回到桌面|回到主屏|回主屏|主屏幕)$")) return globalAction(ctx, "home");
        if (low.matches("^(返回上一页|后退|返回)$")) return globalAction(ctx, "back");
        if (low.matches("^(最近任务|多任务|任务列表)$")) return globalAction(ctx, "recents");
        if (low.matches("^(截屏|截图|截个屏|截个图|帮我截屏|帮我截个图)$")) return globalAction(ctx, "screenshot");
        if (low.matches("^(下拉通知栏|通知栏|打开通知栏|拉下通知栏)$")) return globalAction(ctx, "notifications");

        return null;
    }
}