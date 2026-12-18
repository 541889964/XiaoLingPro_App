package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 小灵 AI 的“主脑”：
 * 1. 本地快捷指令（暂停/继续/切歌/收藏/放歌/打开功能）不联网、没 token 也能用；
 * 2. 需要大模型时走流式对话，解析动作块并在本机执行，再把结果回填给模型收尾；
 * 3. 长期偏好、本机听歌上下文只在用户允许时注入，不写进任何日志。
 */
public final class AiAgent {

    public interface Listener {
        void onStatus(String text);

        void onDelta(String textSoFar);

        void onDone(String text, String convId);

        void onError(String msg);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int MAX_ROUNDS = 2;

    private AiAgent() {
    }

    // ==================== 入口 ====================

    public static AiTask start(final Context ctx, final String userText, final String protocol,
                               final String convId, final String recent, final boolean networking,
                               final Listener listener) {
        final AiTask task = new AiTask();
        final Context app = ctx.getApplicationContext();
        new Thread(() -> run(app, userText, protocol, convId, recent, networking, listener, task),
                "ai-agent").start();
        return task;
    }

    private static void run(Context ctx, String userText, String protocol, String convId,
                            String recent, boolean networking, Listener listener, AiTask task) {
        if (task.isCanceled()) return;
        try {
            // 1) 本地快捷指令优先：快、省流量，没有 token 也能用
            String local = localAnswer(ctx, userText, task, listener);
            if (task.isCanceled()) return;
            if (local != null) {
                emitDone(listener, task, local, convId);
                return;
            }

            // 2) 云端模型
            String token = AiAuth.activeToken(ctx);
            if (token.isEmpty()) {
                emitDone(listener, task,
                        "我现在还没连上 AI 大脑。点右上角「设置」或顶部状态，可以输入访问密码解锁共享 token，也可以粘贴自己的 token。\n"
                                + "本地快捷指令现在就能用：暂停 / 继续 / 下一首 / 收藏 / 放一首歌名 / 打开下载管理。",
                        convId);
                return;
            }

            long expire = RemoteConfig.aiExpire();
            if (expire > 0 && System.currentTimeMillis() > expire && !AiAuth.usingCustom(ctx)) {
                AiAuth.invalidate(ctx);
                RemoteConfig.refreshNow(ctx);
                sleep(900);
                token = AiAuth.activeToken(ctx);
                if (token.isEmpty()) {
                    emitDone(listener, task, "共享 token 已过期，请点右上角更换或解锁新的 token。", convId);
                    return;
                }
            }

            StringBuilder payload = new StringBuilder();
            if (protocol != null) payload.append(protocol);
            if (recent != null && !recent.isEmpty()) {
                payload.append("\n【最近对话（供衔接，不要复述）】\n").append(recent);
            }
            payload.append("\n---\n用户请求：").append(userText);

            emitStatus(listener, task, "正在思考…");
            AiClient.Result r = askWithRetry(ctx, token, convId, payload.toString(), networking,
                    listener, task);
            if (task.isCanceled()) return;
            if (!r.ok()) {
                emitError(listener, task, friendlyError(r));
                return;
            }

            String full = r.text == null ? "" : r.text;
            String cid = r.convId == null ? "" : r.convId;
            int rounds = 0;

            while (rounds < MAX_ROUNDS && !task.isCanceled()) {
                List<Action> acts = parseActions(full);
                if (acts.isEmpty()) break;
                emitStatus(listener, task, "正在执行…");
                String result = executeActions(ctx, acts, task, listener);
                if (task.isCanceled()) return;
                rounds++;

                String follow = "动作执行结果：" + result
                        + "\n请根据执行结果用自然中文回复用户（一两句就够），不要输出任何动作块。";
                String t2 = AiAuth.activeToken(ctx);
                if (t2.isEmpty()) t2 = token;
                AiClient.Result r2 = askWithRetry(ctx, t2, cid, follow, networking,
                        listener, task, true);
                if (task.isCanceled()) return;
                if (!r2.ok()) {
                    String prefix = cleanDisplay(full);
                    String fallback = prefix.isEmpty() ? result : prefix + "\n" + result;
                    emitDone(listener, task, fallback, cid);
                    return;
                }
                full = r2.text == null ? "" : r2.text;
                if (r2.convId != null && !r2.convId.isEmpty()) cid = r2.convId;
            }

            if (task.isCanceled()) return;
            String visible = cleanDisplay(full);
            if (visible.isEmpty()) visible = "好的。";
            emitDone(listener, task, visible, cid);
        } catch (Throwable t) {
            if (!task.isCanceled()) emitError(listener, task, "出了点问题：" + t.getClass().getSimpleName());
        }
    }

    private static AiClient.Result askWithRetry(Context ctx, String token, String convId,
                                                String text, boolean networking,
                                                Listener listener, AiTask task) {
        return askWithRetry(ctx, token, convId, text, networking, listener, task, false);
    }

    private static AiClient.Result askWithRetry(Context ctx, String token, String convId,
                                                String text, boolean networking,
                                                Listener listener, AiTask task,
                                                boolean replaceDelta) {
        AiClient.Result r = AiClient.ask(ctx, token, convId, text, networking,
                partial -> {
                    String clean = cleanDisplay(partial);
                    if (!clean.isEmpty()) emitDelta(listener, task, clean);
                }, task);
        if (r.status == 401 && !AiAuth.usingCustom(ctx) && !task.isCanceled()) {
            AiAuth.invalidate(ctx);
            RemoteConfig.refreshNow(ctx);
            sleep(900);
            String t = AiAuth.activeToken(ctx);
            if (!t.isEmpty()) {
                r = AiClient.ask(ctx, t, convId, text, networking,
                        partial -> {
                            String clean = cleanDisplay(partial);
                            if (!clean.isEmpty()) emitDelta(listener, task, clean);
                        }, task);
            }
        }
        return r;
    }

    private static String friendlyError(AiClient.Result r) {
        if (r == null) return "没有收到回复，稍后再试";
        if (r.status == 401) return "token 已失效，请点顶部状态更换或解锁 token";
        if (r.status == 429) return "问得太快啦，歇一会儿再试";
        if (r.status >= 500) return "AI 服务暂时开小差，稍后再试";
        String e = r.error == null ? "" : r.error;
        if (e.length() > 140) e = e.substring(0, 140) + "…";
        if (e.isEmpty()) return "没有收到回复，稍后再试";
        return "连接不上 AI：" + e;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    // ==================== 主线程回调 ====================

    private static void emitStatus(Listener l, AiTask t, String s) {
        MAIN.post(() -> {
            if (!t.isCanceled()) l.onStatus(s);
        });
    }

    private static void emitDelta(Listener l, AiTask t, String s) {
        MAIN.post(() -> {
            if (!t.isCanceled()) l.onDelta(s);
        });
    }

    private static void emitDone(Listener l, AiTask t, String s, String convId) {
        MAIN.post(() -> {
            if (!t.isCanceled()) l.onDone(s, convId == null ? "" : convId);
        });
    }

    private static void emitError(Listener l, AiTask t, String s) {
        MAIN.post(() -> {
            if (!t.isCanceled()) l.onError(s);
        });
    }

    // ==================== 提示词与上下文 ====================

    public static String buildProtocol(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是小灵 Pro App 里的 AI 助手「小灵」。小灵 Pro 是音乐、视频解析、识曲和下载工具。");
        sb.append("\n现在的本地时间：")
                .append(new SimpleDateFormat("yyyy年M月d日 HH:mm EEEE", Locale.CHINESE).format(new Date()))
                .append("。\n");

        sb.append("\n【你能真实控制本机】需要执行操作时，只输出下面对应的动作块，不要输出别的文字，更不要编造已完成；系统执行后会把结果告诉你，你再回一句自然的话：\n")
                .append("[PLAY]歌名 歌手[/PLAY]  搜索并播放一首歌（本机下载目录优先）\n")
                .append("[PLAYLIST]歌名 歌手|歌名 歌手|歌名 歌手[/PLAYLIST]  生成并直接播放 4~6 首真实存在的歌，风格要贴用户要求\n")
                .append("[PAUSE] [RESUME] [NEXT] [PREV] [FAVORITE] [OPEN_PLAYER]\n")
                .append("[OPEN]downloads[/OPEN] 打开下载管理；[OPEN]recognize[/OPEN] 打开听歌识曲；[OPEN]link[/OPEN] 打开链接识曲\n")
                .append("[REMEMBER]用户明确要你长期记住的偏好[/REMEMBER]\n")
                .append("收到「动作执行结果：…」后，根据结果用一两句自然中文回复用户，绝对不要再输出动作块。\n")
                .append("普通聊天直接回答，不要输出动作块；回复简洁自然，像朋友聊天，不用 Markdown 符号（不要星号、井号、代码块）。\n");

        if (AiSettings.on(ctx, AiSettings.CONTEXT)) {
            StringBuilder cx = new StringBuilder();
            try {
                String[] snap = MusicService.snapshot(ctx);
                if (snap != null && snap.length >= 3 && snap[0] != null && !snap[0].isEmpty()) {
                    cx.append("- 播放器当前/最近：").append(snap[0]);
                    if (snap[1] != null && !snap[1].isEmpty()) cx.append(" - ").append(snap[1]);
                    cx.append("1".equals(snap[2]) ? "（正在播放）" : "（已暂停）").append('\n');
                }
                List<String[]> hist = MusicStore.history(ctx);
                if (hist != null && !hist.isEmpty()) {
                    cx.append("- 最近听过：");
                    for (int i = 0; i < Math.min(5, hist.size()); i++) {
                        if (i > 0) cx.append("、");
                        String[] h = hist.get(i);
                        cx.append(h[1]);
                        if (h.length > 2 && h[2] != null && !h[2].isEmpty()) cx.append(" - ").append(h[2]);
                    }
                    cx.append('\n');
                }
                List<String[]> favs = MusicStore.favorites(ctx);
                if (favs != null && !favs.isEmpty()) {
                    cx.append("- 收藏了 ").append(favs.size()).append(" 首，例如：");
                    for (int i = 0; i < Math.min(4, favs.size()); i++) {
                        if (i > 0) cx.append("、");
                        cx.append(favs.get(i)[1]);
                    }
                    cx.append('\n');
                }
                String mem = AiMemory.digest(ctx);
                if (mem != null && !mem.isEmpty()) {
                    cx.append("- 本机记忆：\n").append(mem);
                }
                String notes = AiChatStore.memoryDigest(ctx);
                if (notes != null && !notes.isEmpty()) {
                    cx.append("- 用户让你长期记住的偏好：\n").append(notes);
                }
            } catch (Exception ignored) {
            }
            if (cx.length() > 0) sb.append("\n【本机上下文（只供你参考，不要逐条念出来）】\n").append(cx);
        } else {
            String notes = AiChatStore.memoryDigest(ctx);
            if (!notes.isEmpty()) {
                sb.append("\n【用户让你长期记住的偏好】\n").append(notes);
            }
        }
        return sb.toString();
    }

    public static String recentForPrompt(Context ctx) {
        AiChatStore.Session cur = AiChatStore.current(ctx);
        if (cur.messages.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int from = Math.max(0, cur.messages.size() - 6);
        for (int i = from; i < cur.messages.size(); i++) {
            AiChatStore.Msg m = cur.messages.get(i);
            sb.append("user".equals(m.role) ? "用户：" : "小灵：").append(m.text).append('\n');
        }
        return sb.toString();
    }

    // ==================== 本地快捷指令 ====================

    /** 命中本地快捷指令返回结果文本；否则返回 null 交给云端模型 */
    private static String localAnswer(Context ctx, String raw, AiTask task, Listener l) {
        if (raw == null) return null;
        String q = raw.trim();
        if (q.isEmpty()) return null;
        String compact = q.replaceAll("[，。！？!?~～、\\s]+", "");
        String lower = compact.toLowerCase(Locale.ROOT);

        if (compact.length() > 44) return null;

        // 收藏 / 当前歌曲
        if (lower.equals("收藏") || lower.equals("收藏这首") || lower.equals("收藏当前")
                || lower.equals("喜欢这首") || lower.equals("我喜欢这首")) {
            return favoriteCurrent(ctx);
        }
        if (lower.contains("在放什么") || lower.contains("现在放的是") || lower.contains("当前是什么歌")
                || lower.equals("当前歌曲") || lower.equals("正在播放什么")) {
            String[] sn = MusicService.snapshot(ctx);
            if (sn[0] == null || sn[0].isEmpty()) return "现在没有正在播放的歌曲，说「放一首 歌名」就行。";
            return ("1".equals(sn[2]) ? "正在播放《" : "当前暂停在《") + sn[0] + "》"
                    + (sn[1].isEmpty() ? "" : " - " + sn[1]) + "。";
        }

        // 打开功能
        if (lower.contains("打开下载") || lower.contains("下载管理") || lower.equals("下载列表")) {
            openActivity(ctx, DownloadsActivity.class);
            return "已打开下载管理。";
        }
        if (lower.equals("打开识曲") || lower.equals("听歌识曲") || lower.equals("哼歌识曲")
                || lower.equals("打开听歌识曲")) {
            openActivity(ctx, MicRecognizeActivity.class);
            return "已打开识曲，把手机靠近音乐就行。";
        }
        if (lower.contains("链接识曲")) {
            openActivity(ctx, LinkRecognizeActivity.class);
            return "已打开链接识曲，粘贴抖音分享链接就能识别背景音乐。";
        }
        if (lower.equals("打开播放器") || lower.equals("播放器")) {
            openActivity(ctx, MusicPlayerActivity.class);
            return "已打开播放器。";
        }

        // 播放控制
        if (lower.equals("暂停") || lower.equals("暂停播放") || lower.equals("停一下") || lower.equals("别放啦")
                || lower.equals("pause") || lower.equals("停下")) {
            serviceAction(ctx, "PAUSE");
            return "已暂停播放。";
        }
        if (lower.equals("下一首") || lower.equals("切歌") || lower.equals("换一首") || lower.equals("next")) {
            serviceAction(ctx, "NEXT");
            return "已切到下一首。";
        }
        if (lower.equals("上一首") || lower.equals("回到上一首") || lower.equals("prev")) {
            serviceAction(ctx, "PREV");
            return "已回到上一首。";
        }
        if (lower.equals("继续") || lower.equals("继续播放") || lower.equals("恢复播放")
                || lower.equals("接着放") || lower.equals("resume")) {
            String[] sn = MusicService.snapshot(ctx);
            if (sn[0] == null || sn[0].isEmpty()) return "现在没有暂停的歌，说「放一首 歌名」我来放。";
            serviceAction(ctx, "TOGGLE");
            return "已继续播放。";
        }
        if (lower.contains("暂停") && lower.contains("继续") || lower.equals("切换播放")
                || lower.equals("播放暂停") || lower.equals("播放或暂停")) {
            serviceAction(ctx, "TOGGLE");
            String[] sn = MusicService.snapshot(ctx);
            return (sn[0] == null || sn[0].isEmpty()) ? "已切换播放状态。"
                    : "已切换播放状态，当前：" + sn[0] + "。";
        }

        // 放一首 xxx（不依赖 token）
        Matcher m = Pattern.compile(
                "^(?:帮我|给我|请)?\\s*(?:播放|放|放一首|放首|来一首|来首|听|我想听|播)\\s*"
                        + "(?:一下|一首|首|一首歌|首歌)?\\s*[《“]?([^》”\\n]{1,30}?)[》”]?[。！!~]*$")
                .matcher(q);
        if (m.matches()) {
            String song = m.group(1).trim();
            if (!song.isEmpty() && !song.equals("器") && !song.equals("音乐") && !song.equals("歌")
                    && !song.equals("歌曲") && !song.equals("首歌") && !song.equals("播放器")
                    && !song.contains("歌单") && !song.contains("推荐")) {
                emitStatus(l, task, "正在搜索《" + song + "》…");
                return executePlay(ctx, song, task, l);
            }
        }
        return null;
    }

    private static String favoriteCurrent(Context ctx) {
        String rid = MusicService.currentRid(ctx);
        String[] sn = MusicService.snapshot(ctx);
        if (rid == null || rid.isEmpty()) {
            return "现在没有正在播放的歌曲，先放一首再收藏吧。";
        }
        boolean added = MusicStore.toggleFavorite(ctx, rid, sn[0], sn[1]);
        if (added) AiMemory.recordFavorite(ctx, sn[0], sn[1]);
        return added ? "已收藏《" + sn[0] + "》" + (sn[1].isEmpty() ? "" : " - " + sn[1]) + "。"
                : "已取消收藏《" + sn[0] + "》。";
    }

    private static void serviceAction(Context ctx, String action) {
        try {
            Intent i = new Intent(ctx, MusicService.class);
            i.setAction(action);
            ctx.startService(i);
        } catch (Exception ignored) {
        }
    }

    private static void openActivity(Context ctx, Class<?> cls) {
        try {
            Intent i = new Intent(ctx, cls);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    // ==================== 动作解析 / 清理 ====================

    static final class Action {
        final String type;
        final String arg;

        Action(String type, String arg) {
            this.type = type;
            this.arg = arg == null ? "" : arg;
        }
    }

    private static final Pattern P_PLAYLIST = Pattern.compile(
            "\\[PLAYLIST\\]([\\s\\S]*?)\\[/PLAYLIST\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_PLAY = Pattern.compile(
            "\\[PLAY\\]([\\s\\S]*?)\\[/PLAY\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_REMEMBER = Pattern.compile(
            "\\[REMEMBER\\]([\\s\\S]*?)\\[/REMEMBER\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_OPEN = Pattern.compile(
            "\\[OPEN\\]([\\s\\S]*?)\\[/OPEN\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_SIMPLE = Pattern.compile(
            "\\[(PAUSE|RESUME|NEXT|PREV|FAVORITE|OPEN_PLAYER)\\]", Pattern.CASE_INSENSITIVE);

    static List<Action> parseActions(String full) {
        List<Action> out = new ArrayList<>();
        if (full == null || full.isEmpty()) return out;
        Matcher m = P_PLAYLIST.matcher(full);
        while (m.find()) {
            String inner = m.group(1).trim();
            if (!inner.isEmpty()) out.add(new Action("PLAYLIST", inner));
        }
        m = P_PLAY.matcher(full);
        while (m.find()) {
            String inner = cleanArg(m.group(1));
            if (!inner.isEmpty()) out.add(new Action("PLAY", inner));
        }
        m = P_REMEMBER.matcher(full);
        while (m.find()) {
            String inner = m.group(1).replace('\n', ' ').trim();
            if (!inner.isEmpty()) out.add(new Action("REMEMBER", inner));
        }
        m = P_OPEN.matcher(full);
        while (m.find()) {
            String inner = m.group(1).trim().toLowerCase(Locale.ROOT);
            if (!inner.isEmpty()) out.add(new Action("OPEN", inner));
        }
        m = P_SIMPLE.matcher(full);
        while (m.find()) {
            String inner = m.group(1).toUpperCase(Locale.ROOT);
            out.add(new Action(inner, ""));
        }
        return out;
    }

    private static String cleanArg(String s) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        t = t.replaceAll("^[《“\\\"']+|[》”\\\"']+$", "").trim();
        return t;
    }

    public static String cleanDisplay(String raw) {
        if (raw == null) return "";
        String t = raw;
        t = P_PLAYLIST.matcher(t).replaceAll("");
        t = P_PLAY.matcher(t).replaceAll("");
        t = P_REMEMBER.matcher(t).replaceAll("");
        t = P_OPEN.matcher(t).replaceAll("");
        t = P_SIMPLE.matcher(t).replaceAll("");
        t = t.replaceAll("\\[END[^\\]]*\\]", "");
        t = t.replace("**", "").replace("__", "");
        t = t.replaceAll("(?m)^\\s{0,3}#{1,6}\\s*", "");
        t = t.replace("```", "");
        // 动作块可能刚好在末尾被截断，流式阶段别把半截 [PLAY 暴露出来
        int cut = t.indexOf("[/PLAY");
        if (cut >= 0) t = t.substring(0, cut);
        int cut2 = t.lastIndexOf("[PLAY");
        if (cut2 >= 0 && t.indexOf("[PLAY]", cut2) < 0) t = t.substring(0, cut2);
        int cut3 = t.indexOf("[PLAYLIST");
        if (cut3 >= 0) t = t.substring(0, cut3);
        int cut4 = t.indexOf("[REMEMBER");
        if (cut4 >= 0) t = t.substring(0, cut4);
        int cut5 = t.indexOf("[OPEN");
        if (cut5 >= 0) t = t.substring(0, cut5);
        return t.trim();
    }

    // ==================== 动作执行 ====================

    private static String executeActions(Context ctx, List<Action> actions, AiTask task, Listener l) {
        StringBuilder results = new StringBuilder();
        for (Action a : actions) {
            if (task.isCanceled()) break;
            String r;
            switch (a.type) {
                case "PLAYLIST":
                    r = executePlaylist(ctx, a.arg, task, l);
                    break;
                case "PLAY":
                    emitStatus(l, task, "正在搜索《" + a.arg + "》…");
                    r = executePlay(ctx, a.arg, task, l);
                    break;
                case "PAUSE":
                    serviceAction(ctx, "PAUSE");
                    r = "已暂停播放";
                    break;
                case "RESUME":
                    serviceAction(ctx, "TOGGLE");
                    r = "已继续播放";
                    break;
                case "NEXT":
                    serviceAction(ctx, "NEXT");
                    r = "已切到下一首";
                    break;
                case "PREV":
                    serviceAction(ctx, "PREV");
                    r = "已回到上一首";
                    break;
                case "FAVORITE":
                    r = favoriteCurrent(ctx);
                    break;
                case "OPEN_PLAYER":
                    openActivity(ctx, MusicPlayerActivity.class);
                    r = "已打开播放器";
                    break;
                case "OPEN":
                    r = executeOpen(ctx, a.arg);
                    break;
                case "REMEMBER":
                    AiChatStore.addMemory(ctx, a.arg);
                    r = "已记住偏好：" + a.arg;
                    break;
                default:
                    r = "";
            }
            if (!r.isEmpty()) {
                if (results.length() > 0) results.append("；");
                results.append(r);
            }
        }
        return results.length() == 0 ? "没有可执行的动作" : results.toString();
    }

    private static String executeOpen(Context ctx, String arg) {
        String k = arg == null ? "" : arg.trim().toLowerCase(Locale.ROOT);
        if (k.contains("download") || k.contains("下载")) {
            openActivity(ctx, DownloadsActivity.class);
            return "已打开下载管理";
        }
        if (k.contains("recognize") || k.contains("识曲") || k.contains("听歌")) {
            openActivity(ctx, MicRecognizeActivity.class);
            return "已打开听歌识曲";
        }
        if (k.contains("link") || k.contains("链接")) {
            openActivity(ctx, LinkRecognizeActivity.class);
            return "已打开链接识曲";
        }
        if (k.contains("player") || k.contains("播放器")) {
            openActivity(ctx, MusicPlayerActivity.class);
            return "已打开播放器";
        }
        return "不认识要打开的功能：" + arg;
    }

    private static String executePlay(Context ctx, String kw, AiTask task, Listener l) {
        List<String[]> res = search(ctx, kw, task);
        if (task.isCanceled()) return "已取消";
        if (res == null || res.isEmpty()) {
            return "没搜到《" + kw + "》，换个歌名或加上歌手再试试";
        }
        List<String[]> top = res.size() > 12 ? res.subList(0, 12) : res;
        playQueue(ctx, new ArrayList<>(top));
        String[] first = res.get(0);
        return "正在播放《" + first[1] + "》" + (first[2] == null || first[2].isEmpty() ? "" : " - " + first[2]);
    }

    private static String executePlaylist(Context ctx, String raw, AiTask task, Listener l) {
        String[] names = raw.split("[|｜\\n]+");
        List<String[]> picked = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        int idx = 0;
        for (String name : names) {
            if (task.isCanceled()) return "已取消";
            String kw = cleanArg(name);
            if (kw.isEmpty()) continue;
            idx++;
            emitStatus(l, task, "正在挑第 " + idx + " 首：" + kw);
            List<String[]> res = search(ctx, kw, task);
            if (res != null && !res.isEmpty()) {
                boolean dup = false;
                for (String[] p : picked) {
                    if (p[0].equals(res.get(0)[0])) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) picked.add(res.get(0));
            } else {
                missed.add(kw);
            }
            if (picked.size() >= 8) break;
        }
        if (picked.isEmpty()) {
            return "歌单里的歌没搜到" + (missed.isEmpty() ? "" : "：" + String.join("、", missed));
        }
        playQueue(ctx, picked);
        StringBuilder sb = new StringBuilder("已开始播放歌单：");
        for (int i = 0; i < picked.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(picked.get(i)[1]);
        }
        if (!missed.isEmpty()) sb.append("；没找到：").append(String.join("、", missed));
        return sb.toString();
    }

    private static List<String[]> search(Context ctx, String kw, AiTask task) {
        List<String[]> out = new ArrayList<>();
        if (kw == null || kw.trim().isEmpty()) return out;
        try {
            List<String[]> local = LocalMusic.scan(ctx);
            String key = kw.toLowerCase(Locale.ROOT).trim();
            for (String[] s : local) {
                if (task.isCanceled()) return out;
                String n = s.length > 1 && s[1] != null ? s[1].toLowerCase(Locale.ROOT) : "";
                String ar = s.length > 2 && s[2] != null ? s[2].toLowerCase(Locale.ROOT) : "";
                if (n.contains(key) || key.contains(n) || ar.contains(key)) {
                    out.add(s);
                    if (out.size() >= 8) break;
                }
            }
            if (!out.isEmpty()) return out;

            List<String[]> online = MusicApi.search(kw);
            if (online == null || online.isEmpty()) {
                // “歌手 - 歌名”搜不到时退一步只搜歌名/歌手
                String alt = kw;
                int dash = kw.indexOf('-');
                if (dash > 0) alt = kw.substring(0, dash).trim();
                else if (kw.contains(" ")) alt = kw.trim().split("\\s+")[0];
                if (!alt.equals(kw) && !alt.isEmpty()) online = MusicApi.search(alt);
            }
            if (online != null) {
                for (String[] s : online) {
                    if (s == null || s.length < 3 || s[0] == null || s[0].isEmpty()) continue;
                    out.add(s);
                    if (out.size() >= 12) break;
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void playQueue(Context ctx, List<String[]> list) {
        if (list == null || list.isEmpty()) return;
        try {
            ArrayList<String> queue = new ArrayList<>();
            for (String[] s : list) {
                queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
            }
            Intent i = new Intent(ctx, MusicService.class);
            i.setAction("PLAY_QUEUE");
            i.putStringArrayListExtra("queue", queue);
            i.putExtra("index", 0);
            ctx.startService(i);
            String[] top = list.get(0);
            AiMemory.recordSong(ctx, top[0], top[1], top[2]);
        } catch (Exception ignored) {
        }
    }
}
