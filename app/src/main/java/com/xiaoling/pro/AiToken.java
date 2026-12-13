package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * AI token 提供者（主 App 不内置 root / Shizuku 挖掘）。
 *
 * token 全部来自官网 config.json 的 ai.tokens 列表：
 * · 明文 token 选中后直接使用；
 * · 加密 token 需要输入访问密码解锁，明文只缓存在本机私有 prefs；
 * · 可在多个共享 token 之间切换，按名字记忆选择。
 */
public final class AiToken {

    private static final String PREFS = "ai_token";
    private static final String KEY_SEL = "sel_name";
    private static final String KEY_UNLOCKED = "unlocked";

    private AiToken() {
    }

    /** 官网共享 token 列表 */
    public static List<RemoteConfig.TokenInfo> list(Context ctx) {
        return RemoteConfig.aiTokens();
    }

    /** 当前选中的 token；没有选择时回退到第一条可用记录 */
    public static RemoteConfig.TokenInfo selected(Context ctx) {
        List<RemoteConfig.TokenInfo> all = RemoteConfig.aiTokens();
        if (all.isEmpty()) return null;
        String sel = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SEL, "");
        for (RemoteConfig.TokenInfo t : all) {
            if (t.name.equals(sel)) return t;
        }
        return all.get(0);
    }

    /** 当前生效 token：明文直取；加密取本机解锁缓存；无选中返回空串 */
    public static String activeToken(Context ctx) {
        RemoteConfig.TokenInfo t = selected(ctx);
        if (t == null) return "";
        if (!t.token.isEmpty()) return t.token;
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_UNLOCKED, "");
    }

    /** 选中某条 token；若为加密且未解锁，清空旧解锁缓存 */
    public static void select(Context ctx, RemoteConfig.TokenInfo t) {
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putString(KEY_SEL, t.name);
        if (t.token.isEmpty()) e.remove(KEY_UNLOCKED);
        e.apply();
    }

    /** 用密码解密加密 token，成功则缓存为本机解锁态并返回明文；失败返回空串 */
    public static String unlock(Context ctx, RemoteConfig.TokenInfo t, String password) {
        if (t == null) return "";
        if (!t.token.isEmpty()) {
            select(ctx, t);
            return t.token;
        }
        String plain = xorCrypt(t.tokenEnc, password);
        if (plain.isEmpty()) return "";
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SEL, t.name)
                .putString(KEY_UNLOCKED, plain).apply();
        return plain;
    }

    /** 401 / 过期：清本机解锁缓存并强制重拉官网 */
    public static void invalidateLocal(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_UNLOCKED).apply();
        RemoteConfig.refreshNow(ctx);
    }

    /**
     * 页面状态说明。
     * 返回 [0]=环境, [1]=提权方式, [2]=token来源, [3]=是否可用
     */
    public static String[] status(Context ctx) {
        List<RemoteConfig.TokenInfo> all = RemoteConfig.aiTokens();
        RemoteConfig.TokenInfo t = selected(ctx);
        String source;
        boolean ok;
        if (all.isEmpty()) {
            source = "官网未配置";
            ok = false;
        } else if (t == null) {
            source = "未选择";
            ok = false;
        } else if (t.expired()) {
            source = (t.name.isEmpty() ? "共享" : t.name) + " · 已失效";
            ok = false;
        } else if (!t.token.isEmpty()) {
            source = (t.name.isEmpty() ? "明文共享" : t.name) + " · 无密码";
            ok = true;
        } else {
            String unlocked = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_UNLOCKED, "");
            source = (t.name.isEmpty() ? "加密共享" : t.name) + (unlocked.isEmpty() ? " · 待解锁" : " · 已解锁");
            ok = !unlocked.isEmpty();
        }
        return new String[]{"云端对话", "无需 root", source, ok ? "是" : "否"};
    }

    /** XOR + SHA256 密钥流，base64；与 Token 助手加密口径一致 */
    private static String xorCrypt(String blob, String password) {
        try {
            byte[] data = Base64.decode(blob, Base64.DEFAULT);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] key = md.digest(password.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[data.length];
            for (int i = 0; i < data.length; i++) out[i] = (byte) (data[i] ^ key[i % key.length]);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
