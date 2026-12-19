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
        if (!PetKeyAccessibilityService.isConnected()) {
            return "这个系统动作需要先开启「小灵音量键控制」无障碍服务：设置 → 无障碍 → 已下载的服务 → 小灵音量键控制，打开后再叫我一次";
        }
        boolean ok;
        String done;
        if (k.contains("lock") || k.contains("锁屏")) {
            ok = PetKeyAccessibilityService.performLockScreen();
            done = "已帮你锁屏";
        } else if (k.contains("screen") || k.contains("截屏") || k.contains("截图")) {
            if (Build.VERSION.SDK_INT < 28) {
                return "系统截屏全局动作需要 Android 9 及以上；可以跟我说「截图问小灵」或「看看我现在屏幕」来截屏";
            }
            ok = PetKeyAccessibilityService.performScreenshot();
            done = "已触发系统截屏";
        } else if (k.contains("home") || k.contains("桌面") || k.contains("主屏")) {
            ok = PetKeyAccessibilityService.performHome();
            done = "已回到桌面";
        } else if (k.contains("back") || k.contains("返回") || k.contains("后退")) {
            ok = PetKeyAccessibilityService.performBack();
            done = "已返回上一页";
        } else if (k.contains("recents") || k.contains("最近") || k.contains("多任务")) {
            ok = PetKeyAccessibilityService.performRecents();
            done = "已打开最近任务";
        } else if (k.contains("notification") || k.contains("通知栏") || k.contains("下拉")) {
            ok = PetKeyAccessibilityService.performNotifications();
            done = "已下拉通知栏";
        } else {
            return "不认识的系统全局动作：" + arg;
        }
        return ok ? done : "系统没有执行成功，可以检查无障碍服务有没有被系统关掉";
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

        // 无障碍全局动作（没开无障碍时返回明确提示，不静默失败）
        if (low.matches("^(锁屏|锁定屏幕|锁一下屏幕|关闭屏幕)$")) return globalAction(ctx, "lock");
        if (low.matches("^(回桌面|回到桌面|回到主屏|回主屏|主屏幕)$")) return globalAction(ctx, "home");
        if (low.matches("^(返回上一页|后退)$")) return globalAction(ctx, "back");
        if (low.matches("^(最近任务|多任务|任务列表)$")) return globalAction(ctx, "recents");

        return null;
    }
}