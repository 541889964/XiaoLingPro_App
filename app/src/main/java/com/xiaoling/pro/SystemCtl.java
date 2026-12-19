package com.xiaoling.pro;

import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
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

import java.util.Locale;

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
            return rootCommand(ctx, afterColon(k));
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
            return inputAction(ctx, afterColon(k));
        }
        if (k.startsWith("kill:") || k.startsWith("kill ") || k.startsWith("force_stop:")) {
            return killApp(ctx, afterColon(k));
        }
        if (k.startsWith("launch:") || k.startsWith("open_pkg:") || k.startsWith("start:")) {
            return launchPackage(ctx, afterColon(k));
        }
        if (k.startsWith("url:") || k.startsWith("openurl:")) {
            return openUrl(ctx, afterColon(k));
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
            return "不认识的系统应用：" + arg;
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

    /** 给提示词用的当前通道状态。 */
    public static String capabilityLine(Context ctx) {
        boolean root = RootShell.isAvailable(ctx);
        boolean acc = PetKeyAccessibilityService.isConnected();
        StringBuilder sb = new StringBuilder();
        sb.append("当前执行通道：");
        if (root) sb.append("Root 已就绪（su 可用，优先走 root 执行高权限操作）");
        else sb.append("没有检测到可用 Root（高权限操作自动回退到无障碍/普通 API）");
        sb.append("；无障碍服务").append(acc ? "已开启（可点击文字、点按坐标、滑动、输入文字、全局动作）" : "未开启（需要无障碍的动作会失败并提示去开启）");
        sb.append("。");
        return sb.toString();
    }

    public static String rootCommand(Context ctx, String arg) {
        String cmd = arg == null ? "" : arg.trim();
        if (cmd.isEmpty()) return "要执行什么 root 命令？";
        if (!RootShell.isAvailable(ctx)) {
            return "这台设备没有可用的 Root，命令没有执行；能用无障碍或普通 API 做的动作我会自动走那条路";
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
        boolean hasOn = v.contains("on") || v.contains("开") || v.equals("1") || v.equals("true") || v.contains("enable");
        boolean hasOff = v.contains("off") || v.contains("关") || v.equals("0") || v.equals("false") || v.contains("disable");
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
                cmd = on ? "cmd bluetooth_manager enable" : "cmd bluetooth_manager disable";
                break;
            case "airplane":
                label = "飞行模式"; panelKey = "airplane";
                cmd = on
                        ? "cmd connectivity airplane-mode enable || (settings put global airplane_mode_on 1; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true)"
                        : "cmd connectivity airplane-mode disable || (settings put global airplane_mode_on 0; am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false)";
                break;
            case "dnd":
                label = "免打扰"; panelKey = "dnd";
                cmd = on ? "cmd notification set_dnd on" : "cmd notification set_dnd off";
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
        if (!explicit) {
            openPanel(ctx, panelKey);
            return "请到已打开的" + label + "设置页里切换开关（没有说明开还是关时，我不会乱动）";
        }
        if (RootShell.isAvailable(ctx) && !cmd.isEmpty()) {
            RootShell.Result r = RootShell.exec(cmd);
            if (r.ok()) return label + (on ? " 已打开" : " 已关闭") + "（root）";
            openPanel(ctx, panelKey);
            return "用 root 切换" + label + "没有成功（" + clip(r.text(), 80) + "），已打开系统设置页，请手动点一下";
        }
        openPanel(ctx, panelKey);
        return label + "开关需要 Root 才能直接切换；当前没有 Root，已打开系统设置页，请手动点一下";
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

    private static String inputAction(Context ctx, String arg) {
        String raw = arg == null ? "" : arg.trim();
        String k = raw.toLowerCase(Locale.ROOT);
        int[] nums = numbersOf(raw);
        boolean root = RootShell.isAvailable(ctx);
        if (k.startsWith("tap") || k.startsWith("点击") || k.startsWith("点按")) {
            if (nums.length < 2) return "点击需要坐标，例如 input:tap 540 1200";
            float x = nums[0], y = nums[1];
            if (root) {
                RootShell.Result r = RootShell.exec("input tap " + (int) x + " " + (int) y);
                if (r.ok()) return "已点击屏幕 (" + (int) x + ", " + (int) y + ")（root）";
            }
            if (PetKeyAccessibilityService.tap(x, y)) return "已点击屏幕 (" + (int) x + ", " + (int) y + ")（无障碍）";
            return "点击失败：没有 Root 且无障碍服务没开启，请先开启无障碍服务";
        }
        if (k.startsWith("longpress") || k.startsWith("长按")) {
            if (nums.length < 2) return "长按需要坐标，例如 input:longpress 540 1200";
            if (root) {
                RootShell.Result r = RootShell.exec("input swipe " + nums[0] + " " + nums[1] + " " + nums[0] + " " + nums[1] + " 650");
                if (r.ok()) return "已长按 (" + nums[0] + ", " + nums[1] + ")（root）";
            }
            if (PetKeyAccessibilityService.longPress(nums[0], nums[1])) return "已长按 (" + nums[0] + ", " + nums[1] + ")（无障碍）";
            return "长按失败：无障碍服务未开启且没有可用 Root";
        }
        if (k.startsWith("swipe") || k.startsWith("滑动")) {
            if (nums.length < 4) return "滑动需要四个坐标，例如 input:swipe 540 1800 540 600 300";
            long dur = nums.length >= 5 ? nums[4] : 300;
            if (root) {
                RootShell.Result r = RootShell.exec("input swipe " + nums[0] + " " + nums[1] + " " + nums[2] + " " + nums[3] + " " + dur);
                if (r.ok()) return "已滑动屏幕（root）";
            }
            if (PetKeyAccessibilityService.swipe(nums[0], nums[1], nums[2], nums[3], dur)) return "已滑动屏幕（无障碍）";
            return "滑动失败：没有 Root 且无障碍服务未开启";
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
            return "滚动失败：没有 Root 且无障碍服务未开启";
        }
        if (k.startsWith("clicktext") || k.startsWith("click:") || k.startsWith("click ") || k.startsWith("点击文字") || k.startsWith("点击")) {
            String target = stripPrefix(raw, new String[]{"clicktext", "click:", "click ", "点击文字", "点击"});
            if (target.isEmpty()) return "要点击哪段文字？";
            if (root) {
                if (rootClickText(target)) return "已点击页面上的「" + target + "」（root）";
            }
            if (PetKeyAccessibilityService.clickText(target)) return "已点击页面上的「" + target + "」（无障碍）";
            return "没点到「" + target + "」：页面里没找到这段文字，或无障碍服务未开启且没有 Root";
        }
        if (k.startsWith("text:") || k.startsWith("text ") || k.startsWith("type:") || k.startsWith("type ") || k.startsWith("输入文字")) {
            String text = stripPrefix(raw, new String[]{"text:", "text ", "type:", "type ", "输入文字"});
            if (text.isEmpty()) return "要输入什么文字？";
            if (PetKeyAccessibilityService.inputText(text)) return "已把文字填进当前输入框（无障碍）";
            if (root) {
                String escaped = text.replace(" ", "%s").replace("'", "'\\''");
                RootShell.Result r = RootShell.exec("input text '" + escaped + "'");
                if (r.ok()) {
                    boolean ascii = text.matches("[\\x20-\\x7E]+");
                    return ascii ? "已输入文字（root）" : "已通过 root 尝试输入；中文在部分机型上 root input 可能填不进去，建议开启无障碍服务";
                }
                return "输入文字失败：" + clip(r.text(), 80);
            }
            return "输入文字失败：没有可用的输入框让无障碍填字，且没有 Root";
        }
        if (k.startsWith("key:") || k.startsWith("key ") || k.startsWith("按键")) {
            String key = stripPrefix(raw, new String[]{"key:", "key ", "按键"}).toLowerCase(Locale.ROOT);
            if (key.contains("home") || key.contains("主页") || key.contains("桌面")) return globalAction(ctx, "home");
            if (key.contains("back") || key.contains("返回")) return globalAction(ctx, "back");
            if (key.contains("recents") || key.contains("任务")) return globalAction(ctx, "recents");
            if (key.contains("notification") || key.contains("通知")) return globalAction(ctx, "notifications");
            if (key.contains("enter") || key.contains("回车") || key.contains("搜索") || key.contains("delete") || key.contains("删除")) {
                if (!root) return "这个按键需要 Root 才能发送；没有 Root 时可以让我点击页面上的按钮文字";
                String code = key.contains("delete") || key.contains("删除") ? "67" : "66";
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

    // ==================== Root 读取界面（uiautomator dump） ====================

    private static String rootDumpUi() {
        RootShell.Result r = RootShell.exec("uiautomator dump /sdcard/xl_ui.xml >/dev/null 2>&1; cat /sdcard/xl_ui.xml", 5000L);
        String out = r.out == null ? "" : r.out;
        if (out.contains("<hierarchy")) return out;
        RootShell.Result r2 = RootShell.exec("uiautomator dump /data/local/tmp/xl_ui.xml >/dev/null 2>&1; cat /data/local/tmp/xl_ui.xml", 5000L);
        String out2 = r2.out == null ? "" : r2.out;
        return out2.contains("<hierarchy") ? out2 : "";
    }

    private static String xmlUnescape(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'");
    }

    /** 用 root 的 uiautomator dump 找到包含文字/描述的控件，点它的中心坐标。 */
    private static boolean rootClickText(String target) {
        try {
            String xml = rootDumpUi();
            if (xml.isEmpty()) return false;
            String q = target == null ? "" : target.trim().toLowerCase(Locale.ROOT);
            java.util.regex.Pattern nodeP = java.util.regex.Pattern.compile("<node\\b[^>]*>");
            java.util.regex.Matcher nm = nodeP.matcher(xml);
            java.util.regex.Pattern textP = java.util.regex.Pattern.compile("text=\"([^\"]*)\"");
            java.util.regex.Pattern descP = java.util.regex.Pattern.compile("content-desc=\"([^\"]*)\"");
            java.util.regex.Pattern boundsP = java.util.regex.Pattern.compile("bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"");
            while (nm.find()) {
                String tag = nm.group();
                String t = "", d = "";
                java.util.regex.Matcher tm = textP.matcher(tag);
                if (tm.find()) t = xmlUnescape(tm.group(1)).toLowerCase(Locale.ROOT);
                java.util.regex.Matcher dm = descP.matcher(tag);
                if (dm.find()) d = xmlUnescape(dm.group(1)).toLowerCase(Locale.ROOT);
                if (!t.contains(q) && !d.contains(q)) continue;
                java.util.regex.Matcher bm = boundsP.matcher(tag);
                if (!bm.find()) continue;
                int l = Integer.parseInt(bm.group(1));
                int top = Integer.parseInt(bm.group(2));
                int r = Integer.parseInt(bm.group(3));
                int b = Integer.parseInt(bm.group(4));
                if (r <= l || b <= top) continue;
                int cx = (l + r) / 2, cy = (top + b) / 2;
                RootShell.Result tap = RootShell.exec("input tap " + cx + " " + cy);
                return tap.ok();
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 读取当前屏幕文字：无障碍优先，没有就 root uiautomator dump。 */
    public static String screenText(Context ctx) {
        String t = "";
        try {
            t = PetKeyAccessibilityService.screenText();
        } catch (Throwable ignored) {
        }
        if (t != null && !t.trim().isEmpty()) return t.trim();
        if (ctx == null || !RootShell.isAvailable(ctx)) return "";
        try {
            String xml = rootDumpUi();
            if (xml.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            java.util.regex.Pattern nodeP = java.util.regex.Pattern.compile("<node\\b[^>]*>");
            java.util.regex.Matcher nm = nodeP.matcher(xml);
            java.util.regex.Pattern textP = java.util.regex.Pattern.compile("text=\"([^\"]*)\"");
            java.util.regex.Pattern descP = java.util.regex.Pattern.compile("content-desc=\"([^\"]*)\"");
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            while (nm.find() && sb.length() < 1200) {
                String tag = nm.group();
                String t1 = "", d1 = "";
                java.util.regex.Matcher tm = textP.matcher(tag);
                if (tm.find()) t1 = xmlUnescape(tm.group(1)).trim();
                java.util.regex.Matcher dm = descP.matcher(tag);
                if (dm.find()) d1 = xmlUnescape(dm.group(1)).trim();
                String add = !t1.isEmpty() ? t1 : d1;
                if (add.isEmpty() || !seen.add(add)) continue;
                if (sb.length() > 0) sb.append(" | ");
                sb.append(add);
            }
            String out = sb.toString().trim();
            return out.length() > 900 ? out.substring(0, 900) + "…" : out;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String killApp(Context ctx, String arg) {
        String pkg = arg == null ? "" : arg.trim();
        if (pkg.isEmpty()) return "要结束哪个应用的包名？";
        if (!pkg.matches("[a-zA-Z0-9._]+")) return "包名不合法：" + clip(pkg, 40);
        if (!RootShell.isAvailable(ctx)) return "结束其它应用需要 Root，当前没有可用的 Root";
        RootShell.Result r = RootShell.exec("am force-stop " + pkg);
        return r.ok() ? "已结束后台应用 " + pkg + "（root）" : "结束应用失败：" + clip(r.text(), 100);
    }

    private static String launchPackage(Context ctx, String arg) {
        String pkg = arg == null ? "" : arg.trim();
        if (pkg.isEmpty()) return "要打开哪个应用的包名？";
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return "已打开应用 " + pkg;
            }
        } catch (Throwable ignored) {
        }
        if (pkg.matches("[a-zA-Z0-9._]+") && RootShell.isAvailable(ctx)) {
            RootShell.Result r = RootShell.exec("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1");
            if (r.ok()) return "已通过 root 启动应用 " + pkg;
            return "启动应用失败：" + clip(r.text(), 100);
        }
        return "手机里没找到包名为 " + pkg + " 的应用";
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
        if (low.matches("^(有没有root|有root吗|检查root|查看root|root状态|root可用吗|能不能root|获取root|root权限)$")) {
            return RootShell.status(ctx);
        }
        if (low.startsWith("root执行") || low.startsWith("用root") || low.startsWith("root命令")) {
            String cmd = s.replaceFirst("^(root执行|用root|root命令)[:：]?", "").trim();
            if (cmd.isEmpty()) return "要 root 执行什么命令？";
            return rootCommand(ctx, cmd);
        }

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