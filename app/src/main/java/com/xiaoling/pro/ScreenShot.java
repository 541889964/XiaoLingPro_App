package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;

/**
 * 截图问小灵：识别用户的截屏/看屏幕意图，拉起系统截屏授权与前台截图服务，
 * 并把截好的图片路径通过应用内广播交给 AI 对话页 / 桌宠服务，再上传给 AI 看图回答。
 */
public final class ScreenShot {
    public static final String ACTION_SHOT_READY = "com.xiaoling.pro.action.SHOT_READY";
    public static final String ACTION_SHOT_FAILED = "com.xiaoling.pro.action.SHOT_FAILED";
    public static final String EXTRA_PATH = "shot_path";
    public static final String EXTRA_PROMPT = "shot_prompt";
    public static final String EXTRA_SOURCE = "shot_source";
    public static final String EXTRA_ERROR = "shot_error";

    public static final String SOURCE_HUB = "hub";
    public static final String SOURCE_BUBBLE = "bubble";

    private ScreenShot() {
    }

    /** 用户是否在让“看当前屏幕 / 截图”。平时正常聊天不会误触发。 */
    public static boolean isRequest(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase();
        if (t.isEmpty()) return false;
        boolean meta = t.contains("不要截图") || t.contains("别截图") || t.contains("不要截屏") || t.contains("别截屏")
                || t.contains("怎么截图") || t.contains("怎么截屏") || t.contains("截图功能") || t.contains("截屏功能")
                || t.contains("你会截图") || t.contains("能截图吗") || t.contains("可以截图吗");
        if (meta && !(t.contains("帮我") || t.contains("给我") || t.contains("现在") || t.contains("试一下"))) return false;
        if (t.contains("截图") || t.contains("截屏") || t.contains("截个图") || t.contains("截张图")
                || t.contains("截下来") || t.contains("截一下") || t.contains("截个屏")
                || t.contains("screenshot") || t.contains("screen shot")) return true;
        boolean look = t.contains("看") || t.contains("瞧") || t.contains("识别") || t.contains("读一下") || t.contains("读取")
                || t.contains("这是什么") || t.contains("是什么") || t.contains("是啥") || t.contains("有什么");
        boolean screen = t.contains("屏幕") || t.contains("当前界面") || t.contains("当前页面")
                || t.contains("这个界面") || t.contains("这个页面") || t.contains("我现在在") || t.contains("我这边显示");
        if (look && screen) return true;
        // “我现在在哪个页面 / 我屏幕里在放什么”这类说法也能认出是在让我看屏幕
        if (t.contains("我现在") && (t.contains("页面") || t.contains("界面") || t.contains("屏幕"))
                && (t.contains("什么") || t.contains("哪") || t.contains("啥"))) return true;
        return false;
    }

    /** 打开透明截屏授权页。截屏结果通过 ACTION_SHOT_READY / ACTION_SHOT_FAILED 广播返回。 */
    public static void launch(Context ctx, String prompt, String source) {
        try {
            Intent i = new Intent(ctx.getApplicationContext(), ScreenCaptureActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                    | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            i.putExtra(EXTRA_PROMPT, prompt == null ? "" : prompt);
            i.putExtra(EXTRA_SOURCE, source == null ? SOURCE_HUB : source);
            ctx.getApplicationContext().startActivity(i);
        } catch (Throwable e) {
            notifyFailed(ctx, "没能打开截屏授权页，请再试一次", prompt, source);
        }
    }

    public static void notifyReady(Context ctx, String path, String prompt, String source) {
        try {
            Intent i = new Intent(ACTION_SHOT_READY);
            i.setPackage(ctx.getPackageName());
            i.putExtra(EXTRA_PATH, path == null ? "" : path);
            i.putExtra(EXTRA_PROMPT, prompt == null ? "" : prompt);
            i.putExtra(EXTRA_SOURCE, source == null ? SOURCE_HUB : source);
            ctx.getApplicationContext().sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    public static void notifyFailed(Context ctx, String error, String prompt, String source) {
        try {
            Intent i = new Intent(ACTION_SHOT_FAILED);
            i.setPackage(ctx.getPackageName());
            i.putExtra(EXTRA_ERROR, error == null ? "截屏没有成功，请再试一次" : error);
            i.putExtra(EXTRA_PROMPT, prompt == null ? "" : prompt);
            i.putExtra(EXTRA_SOURCE, source == null ? SOURCE_HUB : source);
            ctx.getApplicationContext().sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }
}
