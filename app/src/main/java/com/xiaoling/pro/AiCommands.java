package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;

import java.util.List;

/**
 * 本机动作执行器（只做落地执行，不在本地预判用户意图）。
 *
 * 动作由云端模型理解用户意图后、以动作标记的形式下发；客户端收到标记后
 * 在这里执行对应的播放器 / 页面动作。不再做本地关键词匹配：说什么算指令，
 * 由模型决定。
 */
public final class AiCommands {

    public static final String TOGGLE = "TOGGLE";
    public static final String PAUSE = "PAUSE";
    public static final String NEXT = "NEXT";
    public static final String PREV = "PREV";
    public static final String OPEN_PLAYER = "OPEN_PLAYER";
    public static final String PLAY_SONG = "PLAY_SONG";

    private AiCommands() {
    }

    /** 执行非搜歌动作；PLAY_SONG 由 AI 界面按歌名异步搜索播放。返回是否落地 */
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
            case PLAY_SONG:
                return AiPerms.on(ctx, AiPerms.PLAY);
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

    /** 后台搜索歌名，取首条进播放队列；搜不到返回 null */
    public static List<String[]> searchSong(String kw) {
        if (kw == null || kw.isEmpty()) return null;
        try {
            List<String[]> res = MusicApi.search(kw);
            return (res == null || res.isEmpty()) ? null : res;
        } catch (Exception e) {
            return null;
        }
    }

    /** 动作对应的可读结果 */
    public static String label(String action) {
        switch (action) {
            case TOGGLE: return "播放 / 暂停";
            case PAUSE: return "已暂停";
            case NEXT: return "切到下一首";
            case PREV: return "回到上一首";
            case OPEN_PLAYER: return "打开播放器";
            case PLAY_SONG: return "搜索播放歌曲";
            default: return "";
        }
    }
}
