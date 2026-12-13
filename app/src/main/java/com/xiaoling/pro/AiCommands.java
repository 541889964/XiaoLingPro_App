package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;

import java.util.List;
import java.util.Locale;

/**
 * AI 指令调度：把用户话里明确的本机操作落到真实功能。
 * 支持播放控制（暂停/继续/上下首/打开播放器）与「按歌名搜索播放」。
 * 是否允许由 AiPerms 对应开关把关。
 */
public final class AiCommands {

    public static final String TOGGLE = "TOGGLE";
    public static final String PAUSE = "PAUSE";
    public static final String NEXT = "NEXT";
    public static final String PREV = "PREV";
    public static final String OPEN_PLAYER = "OPEN_PLAYER";
    public static final String PLAY_SONG = "PLAY_SONG";

    /** 最近一次从指令里提取到的歌名（PLAY_SONG 用），匹配后写入，执行后可读取做回显 */
    public static String pendingSong = null;

    private AiCommands() {
    }

    private static boolean has(String t, String... keys) {
        for (String k : keys) if (t.contains(k)) return true;
        return false;
    }

    /** 识别指令；无法识别返回 null */
    public static String match(String text) {
        if (text == null) return null;
        String t = text.trim();
        String low = t.toLowerCase(Locale.ROOT);

        if (has(low, "暂停", "停下", "停一下", "别放了", "静音一下")) return PAUSE;
        if (has(low, "下一首", "切下一首", "换一首", "跳过这首", "再来一首", "切歌")) return NEXT;
        if (has(low, "上一首", "回到上一首", "刚才那首")) return PREV;
        if (has(low, "打开播放器", "播放界面", "去播放器", "打开播放页", "播放器页面")) return OPEN_PLAYER;

        // 按歌名搜索播放：「播放晴天 / 帮我放最长的电影」
        String title = extractSongTitle(t);
        if (title != null) {
            pendingSong = title;
            return PLAY_SONG;
        }

        // 仅有明确的继续 / 接着放才落到播放开关；泛泛的「放歌 / 来点音乐」交给云端 AI 回应
        if (has(low, "继续播放", "继续放", "接着放", "接着播放", "开始播放", "继续", "接着唱")) return TOGGLE;
        return null;
    }

    /** 从「帮我播放晴天」这类话里抠出歌名；抠不出返回 null */
    private static String extractSongTitle(String t) {
        String s = t.trim();

        // 推荐 / 相似 / 比较 / 询问类句子交给云端 AI，不做搜歌
        String[] ask = {"推荐", "相似", "相近", "类似", "风格", "排行", "新歌", "歌词",
                "谁唱", "什么歌", "哪位", "歌手", "怎么唱", "下载", "像谁", "听什么", "有什么歌"};
        for (String k : ask) if (s.contains(k)) return null;

        String[] prefixes = {
                "能不能帮我", "可不可以帮我", "能不能", "可不可以", "帮我播放", "帮我放", "帮我播",
                "帮你播放", "帮你放", "我要听", "我想听", "我想唱", "我要唱", "给我放", "给我播",
                "你能帮我", "你可以帮我", "你能", "你可以", "麻烦", "播放", "播一下", "播",
                "放一下", "放一首", "放首", "放", "来一首", "来首", "点一首", "点首",
                "听听", "听一下", "听", "点", "唱一首", "唱首", "唱", "歌曲", "首歌", "音乐"
        };
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String p : prefixes) {
                if (s.startsWith(p)) {
                    s = s.substring(p.length());
                    changed = true;
                }
            }
        }

        // 去掉书名号 / 引号 / 前后标点
        s = s.replaceAll("[《》〈〉\"'“”‘’「」]", "");
        s = s.replaceAll("^[，。、~～！!？?\\s]+", "");
        s = s.replaceAll("[？?！!，。、~～\\s]+$", "");

        // 尾部动作 / 语气词
        String[] tails = {"并收藏", "收藏", "下载", "推荐", "一起听", "好吗", "吗", "呢", "啊", "呀",
                "啦", "吧", "歌曲", "音乐", "一首", "歌"};
        boolean tailChanged = true;
        while (tailChanged) {
            tailChanged = false;
            for (String w : tails) {
                if (s.endsWith(w) && s.length() > w.length()) {
                    s = s.substring(0, s.length() - w.length());
                    tailChanged = true;
                }
            }
        }
        s = s.replaceAll("^[，。、~～！!？?\\s]+", "").trim();
        if (s.isEmpty()) return null;

        String[] ctrl = {"暂停", "继续", "继续播放", "开始播放", "播放", "放歌", "放音乐",
                "播放音乐", "下一首", "上一首", "播放器", "播放界面", "随便", "随机", "收藏",
                "音乐", "歌曲", "歌"};
        for (String c : ctrl) if (s.equals(c)) return null;
        if (s.length() > 24) return null;
        return s;
    }

    /** 执行指令；返回是否已落地。PLAY_SONG 由调用方（AI 界面）异步搜索播放，这里只放行 */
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
                // 搜索与播放交给 AiActivity 分步回显，保持在对话页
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

    /** 后台搜索歌名，取首条直接进播放队列；搜不到返回 null */
    public static List<String[]> searchSong(String kw) {
        if (kw == null || kw.isEmpty()) return null;
        try {
            List<String[]> res = MusicApi.search(kw);
            return (res == null || res.isEmpty()) ? null : res;
        } catch (Exception e) {
            return null;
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
            case PLAY_SONG: return "搜索播放歌曲";
            default: return "";
        }
    }
}
