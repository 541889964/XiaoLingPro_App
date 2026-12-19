package com.xiaoling.pro;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.Locale;

/**
 * 抖音链接解析：只把作品自带的背景音乐音频直接保存到本地下载目录，
 * 不做听歌识曲、不去曲库找同名歌曲、也不自动播放。
 */
public final class DouyinBgmSaver {

    public interface Callback {
        void onStage(String stage);
        void onDone(String title, String path);
        void onError(String msg);
    }

    private DouyinBgmSaver() {}

    /** 只有用户明确说“解析链接/解析抖音”等才算请求，普通聊天里提到链接不触发。 */
    public static boolean isParseRequest(String text) {
        if (text == null || text.isEmpty()) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        boolean verb = t.contains("解析") || (t.contains("识别") && t.contains("背景音乐"))
                || (t.contains("提取") && (t.contains("链接") || t.contains("音乐") || t.contains("背景")))
                || (t.contains("保存") && t.contains("背景音乐"));
        boolean target = t.contains("链接") || t.contains("连接") || t.contains("剪贴板")
                || t.contains("抖音") || t.contains("分享码") || t.contains("口令")
                || t.contains("文章") || t.contains("这个视频")
                || t.contains("http") || t.contains("v.douyin") || t.contains("douyin.com");
        if (verb && target) return true;
        // 直接把抖音链接 / 整段新分享口令发过来，也算明确要解析
        String link = DouyinParser.firstLink(text);
        if (!link.isEmpty() && link.toLowerCase(Locale.ROOT).contains("douyin.com")) return true;
        return !DouyinParser.shareToken(text).isEmpty();
    }

    public static void save(final Context ctx, final String rawText, final Callback cb) {
        if (ctx == null || rawText == null || rawText.trim().isEmpty()) {
            if (cb != null) cb.onError("没有收到抖音链接或分享口令");
            return;
        }
        final Context app = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final String raw = rawText.trim();
        if (cb != null) main.post(() -> cb.onStage("正在解析抖音链接，提取背景音乐…"));
        new Thread(() -> {
            try {
                DouyinParser.Result r = null;
                String share = DouyinParser.firstLink(raw);
                if (share == null || share.isEmpty()) share = raw;
                try {
                    r = DouyinParser.parse(raw);
                } catch (Exception ignored) {
                }
                if (r == null) {
                    main.post(() -> { if (cb != null) cb.onError("没解析到这条抖音的内容"); });
                    return;
                }
                final DouyinParser.Result res = r;
                final String title = safeText(res.musicTitle, "抖音背景音乐");
                final String videoUrl = res.videos != null && !res.videos.isEmpty()
                        ? res.videos.get(0).url : "";
                if (res.musicUrl != null && !res.musicUrl.trim().isEmpty()) {
                    final String url = res.musicUrl.trim();
                    final boolean m4a = url.contains(".m4a") || url.contains(".aac");
                    final String file = safeBgmName(title) + (m4a ? ".m4a" : ".mp3");
                    main.post(() -> { if (cb != null) cb.onStage("已提取到背景音乐《" + title + "》，正在保存到本地…"); });
                    DownloadUtil.download(app, url, file, m4a ? "audio/mp4" : "audio/mpeg",
                            new DownloadUtil.Callback() {
                                @Override public void onDone(String path) {
                                    main.post(() -> { if (cb != null) cb.onDone(title, path); });
                                }
                                @Override public void onError(String msg) {
                                    if (DouyinAudioExtractor.canUse(videoUrl)) {
                                        DouyinAudioExtractor.saveFromVideo(app, videoUrl, title, new DouyinAudioExtractor.Callback() {
                                            @Override public void onStage(String stage) {
                                                main.post(() -> { if (cb != null) cb.onStage(stage); });
                                            }
                                            @Override public void onDone(String path) {
                                                main.post(() -> { if (cb != null) cb.onDone(title, path); });
                                            }
                                            @Override public void onError(String e2) {
                                                main.post(() -> { if (cb != null) cb.onError("保存背景音乐失败：" + safeText(e2, safeText(msg, "网络异常"))); });
                                            }
                                        });
                                    } else {
                                        main.post(() -> {
                                            if (cb != null) cb.onError("保存背景音乐失败：" + safeText(msg, "网络异常"));
                                        });
                                    }
                                }
                            });
                    return;
                }
                if (!DouyinAudioExtractor.canUse(videoUrl)) {
                    main.post(() -> { if (cb != null) cb.onError("这条内容没有可提取的背景音乐音频（如果口令过期，重新复制一次再试）"); });
                    return;
                }
                main.post(() -> { if (cb != null) cb.onStage("正在把作品里的背景音乐提取成音频文件…"); });
                DouyinAudioExtractor.saveFromVideo(app, videoUrl, title, new DouyinAudioExtractor.Callback() {
                    @Override public void onStage(String stage) {
                        main.post(() -> { if (cb != null) cb.onStage(stage); });
                    }
                    @Override public void onDone(String path) {
                        main.post(() -> { if (cb != null) cb.onDone(title, path); });
                    }
                    @Override public void onError(String e2) {
                        main.post(() -> { if (cb != null) cb.onError("提取背景音乐失败：" + safeText(e2, "音轨读取失败")); });
                    }
                });
            } catch (Throwable e) {
                final String msg = safeText(e.getMessage(), "网络或解析服务异常");
                main.post(() -> { if (cb != null) cb.onError(msg); });
            }
        }, "xl-douyin-bgm").start();
    }

    public static String safeText(String v, String fallback) {
        String t = v == null ? "" : v.trim();
        return t.isEmpty() ? fallback : t;
    }

    private static String safeBgmName(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.length() > 60) s = s.substring(0, 60).trim();
        return s.isEmpty() ? "抖音背景音乐" : s;
    }
}
