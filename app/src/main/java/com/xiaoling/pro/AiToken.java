package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * AI token 提供者（主 App 不内置任何 root / Shizuku 本地挖掘能力）。
 *
 * token 只来自官网 config.json；本机挖掘由独立的「小灵 Token」辅助 App 在 root / Shizuku
 * 环境下完成，校验通过后再回传云端。主 App 即使没有 root、没有 Shizuku，只要官网配置了
 * 有效 token 就能正常对话。
 *
 * 共享 token 可设密码：官网 ai.token_enc 为加密 blob 时，需要先输入访问密码解锁，
 * 解锁后的明文只存在本机私有 prefs，退出/失效时清掉。
 */
public final class AiToken {

    private static final String PREFS = "ai_token";
    private static final String KEY_UNLOCKED = "unlocked_token";

    private AiToken() {
    }

    /** 官网 token 是否加密锁定（设了访问密码） */
    public static boolean locked() {
        return RemoteConfig.aiTokenLocked();
    }

    /** 当前已解锁 token；未解锁或未配置返回空串 */
    public static String activeToken(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String unlocked = sp.getString(KEY_UNLOCKED, "");
        if (!unlocked.isEmpty()) return unlocked;
        return RemoteConfig.aiToken();
    }

    /** 用访问密码解密官网加密 blob；成功则落本机缓存并返回明文，失败返回空串 */
    public static String unlock(Context ctx, String password) {
        String enc = RemoteConfig.aiTokenEnc();
        if (enc.isEmpty()) return RemoteConfig.aiToken();
        String plain = xorCrypt(enc, password);
        if (plain.isEmpty()) return "";
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_UNLOCKED, plain).apply();
        return plain;
    }

    /** 401 / 过期：清掉本机解锁缓存并强制重拉官网配置，不在本机留明文 */
    public static void invalidateLocal(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_UNLOCKED).apply();
        RemoteConfig.refreshNow(ctx);
    }

    /**
     * 页面状态说明。
     * 返回 [0]=运行环境, [1]=提权方式, [2]=token来源, [3]=可用token是否非空
     */
    public static String[] status(Context ctx) {
        String plain = RemoteConfig.aiToken();
        String enc = RemoteConfig.aiTokenEnc();
        String source;
        if (!plain.isEmpty()) source = "官网托管";
        else if (!enc.isEmpty()) source = "官网加密·待解锁";
        else source = "官网未配置";
        String token = activeToken(ctx);
        return new String[]{
                "云端对话",
                "无需 root",
                source,
                token.isEmpty() ? "否" : "是"
        };
    }

    /** 简单 XOR + SHA256 密钥流：加解密同函数，blob 为 base64 */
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
