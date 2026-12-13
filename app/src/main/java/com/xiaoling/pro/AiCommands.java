package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;

import java.util.Locale;

/**
 * AI 指令调度：把用户话里明确的本机操作落到真实功能（音乐播放控制 / 打开播放器）。
 * 仅匹配明确指令；是否允许由 AiPerms 对应开关把关。
 */
public final class AiCommands {

    public static final String TOGGLE = "TOGGLE";
    public static final String PAUSE = "PAUSE";
    public static final String NEXT = "NEXT";
    public static final String PREV = "PREV";
    public static final String OPEN_PLAYER = "OPEN_PLAYER";

    private AiCommands() {
    }

    private static boolean has(String t, String... keys) {
        for (String k : keys) if (t.contains(k)) return true;
        return false;
    }

    /** 识别指令；无法识别返回 null */
    public static String match(String text) {
        if (text == null) return null;
        String t = text.toLowerCase(Locale.ROOT);
        if (has(t, "暂停", "停下", "停一下", "别放了", "静音一下")) return PAUSE;
        if (has(t, "继续播放", "开始播放", "放歌", "播放", "来一首", "放一首", "唱歌",
                "听听", "放点音乐", "来点音乐", "播一首", "帮我播", "放首歌")) return TOGGLE;
        if (has(t, "下一首", "切下一首", "换一首", "跳过这首", "再来一首", "切歌")) return NEXT;
        if (has(t, "上一首", "回到上一首", "刚才那首", "上一首")) return PREV;
        if (has(t, "打开播放器", "播放界面", "去播放器", "打开播放页", "播放器页面")) return OPEN_PLAYER;
        return null;
    }

    /** 执行指令；返回是否已落地 */
    public static boolean run(Context ctx, String action) {
        if (ctx == null || action == null) return false;
        switch (action) {
            case OPEN_PLAYER:
                try {
                    Intent i = new Intent(ctx, MusicPlayerActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return true;
                } catch (Exception e) {
                    return false;
                }
            case TOGGLE:
            case PAUSE:
            case NEXT:
            case PREV:
                if (!AiPerms.on(ctx, AiPerms.PLAY)) return false;
                Intent i = new Intent(ctx, MusicService.class);
                i.setAction(action);
                ctx.startService(i);
                return true;
            default:
                return false;
        }
    }

    /** 指令对应的可读结果 */
    public static String label(String action) {
        switch (action) {
            case TOGGLE: return "播放 / 暂停";
            case PAUSE: return "已暂停";
            case NEXT: return "切到下一首";
            case PREV: return "回到上一首";
            case OPEN_PLAYER: return "打开播放器";
            default: return "";
        }
    }
}
