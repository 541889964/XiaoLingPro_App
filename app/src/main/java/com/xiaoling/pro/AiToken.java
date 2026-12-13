package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI token 提供者（移植自 Magic Agent 的 root 挖 token 逻辑，剔除 QQ 对接）。
 *
 * 优先级：
 * 1. root 下读取本机智谱 App（com.zhipuai.qingyan）私有 shared_prefs，提取 atoken；
 * 2. 本地提取失败 / 无 root / 未装智谱 → 回退官网 config.json 托管的 token。
 *
 * 页面可通过 {@link #status} 展示：智谱是否安装、root 是否可用、token 来源。
 */
public final class AiToken {

    /** 智谱清言 App 包名（与原模块一致） */
    public static final String ZHIPU_PACKAGE = "com.zhipuai.qingyan";

    private static final String PREFS = "ai_token";
    private static final String KEY_LOCAL = "local_token";
    private static final String KEY_LOCAL_TS = "local_ts";

    private static final Pattern AT_TOKEN = Pattern.compile(
            "atoken[\"']?\\s*(?:name=[\"'][^\"']*[\"'])?[^>]*>(eyJ[A-Za-z0-9._-]+)");
    private static final long LOCAL_TTL = 20L * 60 * 1000;

    private AiToken() {
    }

    /** 智谱 App 是否安装（不需要 root） */
    public static boolean zhipuInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(ZHIPU_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** 设备是否可用 root：先查常见 su 路径，再跑一次 su -c id 兜底 */
    public static boolean rootAvailable() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/system/sbin/su",
                "/sbin/su", "/system/bin/.ext/.su"};
        for (String p : paths) if (new File(p).exists()) return true;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            boolean ok = p.waitFor(4, TimeUnit.SECONDS) && p.exitValue() == 0;
            p.destroy();
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    /** root 下从智谱私有目录挖 atoken；失败返回空串 */
    public static String digLocalToken() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{
                    "su", "-c",
                    "cat /data/data/" + ZHIPU_PACKAGE + "/shared_prefs/*.xml 2>/dev/null"
            });
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                p.destroy();
                return "";
            }
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            Matcher m = AT_TOKEN.matcher(sb.toString());
            if (m.find()) return m.group(1);
        } catch (Exception ignored) {
        } finally {
            if (p != null) p.destroy();
        }
        return "";
    }

    /** 当前生效 token：本地 root 提取优先，缓存未过期则复用；否则官网托管 */
    public static String activeToken(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String local = sp.getString(KEY_LOCAL, "");
        long ts = sp.getLong(KEY_LOCAL_TS, 0);
        if (!local.isEmpty() && System.currentTimeMillis() - ts < LOCAL_TTL) return local;

        String dug = digLocalToken();
        if (!dug.isEmpty()) {
            sp.edit().putString(KEY_LOCAL, dug).putLong(KEY_LOCAL_TS, System.currentTimeMillis()).apply();
            return dug;
        }
        sp.edit().remove(KEY_LOCAL).remove(KEY_LOCAL_TS).apply();
        return RemoteConfig.aiToken();
    }

    /** 401 / 过期时清掉本地缓存，下次重新挖；并由调用方刷新官网配置 */
    public static void invalidateLocal(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_LOCAL).remove(KEY_LOCAL_TS).apply();
    }

    /**
     * 页面状态说明。
     * 返回 [0]=智谱安装, [1]=root可用, [2]=token来源, [3]=可用token是否非空
     */
    public static String[] status(Context ctx) {
        boolean installed = zhipuInstalled(ctx);
        boolean root = rootAvailable();
        String local = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LOCAL, "");
        boolean hasLocal = !local.isEmpty();
        String remote = RemoteConfig.aiToken();
        String source = hasLocal ? "本机 root 提取" : (!remote.isEmpty() ? "官网托管" : "未配置");
        String token = activeToken(ctx);
        return new String[]{
                installed ? "已安装智谱" : "未装智谱",
                root ? "root 可用" : "无 root",
                source,
                token.isEmpty() ? "否" : "是"
        };
    }
}
