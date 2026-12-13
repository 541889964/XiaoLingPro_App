package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * AI 权限中心：哪些能力允许助手调用，全部在本地开关。
 * 动作派发 / 上下文注入 / 朗读之前先在这里校验，默认只放开最保守的几项。
 */
public final class AiPerms {

    private static final String PREFS = "ai_perms";

    /** 联网检索（web_search） */
    public static final String WEB = "web";
    /** 读取本机上下文（当前歌曲、最近解析结果）注入对话 */
    public static final String CONTEXT = "context";
    /** 允许助手控制播放（播放 / 暂停 / 切歌） */
    public static final String PLAY = "play";
    /** 允许助手下载 / 保存内容（封面、音频、壁纸） */
    public static final String DOWNLOAD = "download";
    /** 允许助手打开外部链接 */
    public static final String LINK = "link";
    /** 回复语音朗读（TTS） */
    public static final String SPEAK = "speak";
    /** 全息悬浮助手（悬浮球） */
    public static final String OVERLAY = "overlay";

    private static final boolean[] DEF = {true, true, false, false, false, false, false};

    private AiPerms() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean on(Context c, String key) {
        switch (key) {
            case WEB: return sp(c).getBoolean(WEB, DEF[0]);
            case CONTEXT: return sp(c).getBoolean(CONTEXT, DEF[1]);
            case PLAY: return sp(c).getBoolean(PLAY, DEF[2]);
            case DOWNLOAD: return sp(c).getBoolean(DOWNLOAD, DEF[3]);
            case LINK: return sp(c).getBoolean(LINK, DEF[4]);
            case SPEAK: return sp(c).getBoolean(SPEAK, DEF[5]);
            case OVERLAY: return sp(c).getBoolean(OVERLAY, DEF[6]);
            default: return false;
        }
    }

    public static void set(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    public static String label(String key) {
        switch (key) {
            case WEB: return "联网检索";
            case CONTEXT: return "读取本机上下文";
            case PLAY: return "控制音乐播放";
            case DOWNLOAD: return "下载与保存";
            case LINK: return "打开外部链接";
            case SPEAK: return "回复语音朗读";
            case OVERLAY: return "全息悬浮助手";
            default: return key;
        }
    }

    public static String desc(String key) {
        switch (key) {
            case WEB: return "回答天气、新闻等实时问题时联网搜索";
            case CONTEXT: return "把当前歌曲、最近解析结果作为上下文告诉助手";
            case PLAY: return "助手可执行播放 / 暂停 / 切歌";
            case DOWNLOAD: return "助手可保存封面、音频、壁纸到本机";
            case LINK: return "助手给出的链接可直接跳转浏览器";
            case SPEAK: return "回复内容用系统语音朗读出来";
            case OVERLAY: return "在其他应用上层显示助手悬浮球";
            default: return "";
        }
    }

    /** 权限项顺序，供设置面板遍历 */
    public static String[] all() {
        return new String[]{WEB, CONTEXT, PLAY, DOWNLOAD, LINK, SPEAK, OVERLAY};
    }
}
