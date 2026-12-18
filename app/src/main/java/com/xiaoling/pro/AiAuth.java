package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * 小灵 AI 的连接凭据：官网共享 token（明文/加密解锁）或用户自己粘贴的 token。
 * token 只保存在本机私有偏好里；任何日志、界面都不回显明文。
 */
public final class AiAuth {

    private static final String PREFS = "ai_hub_auth";
    private static final String KEY_SEL = "sel_name";
    private static final String KEY_UNLOCKED = "unlocked";
    private static final String KEY_CUSTOM = "custom";
    private static final String KEY_MODE = "mode"; // remote / custom

    private AiAuth() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<RemoteConfig.TokenInfo> tokens(Context c) {
        return RemoteConfig.aiTokens();
    }

    public static RemoteConfig.TokenInfo selected(Context c) {
        List<RemoteConfig.TokenInfo> all = RemoteConfig.aiTokens();
        if (all.isEmpty()) return null;
        String sel = sp(c).getString(KEY_SEL, "");
        for (RemoteConfig.TokenInfo t : all) {
            if (t.name.equals(sel)) return t;
        }
        return all.get(0);
    }

    public static String customToken(Context c) {
        return sp(c).getString(KEY_CUSTOM, "");
    }

    public static boolean usingCustom(Context c) {
        SharedPreferences p = sp(c);
        return "custom".equals(p.getString(KEY_MODE, "remote"))
                && !p.getString(KEY_CUSTOM, "").isEmpty();
    }

    /** 当前生效 token：自定义优先；共享明文直取；加密取本机解锁缓存 */
    public static String activeToken(Context c) {
        SharedPreferences p = sp(c);
        if ("custom".equals(p.getString(KEY_MODE, "remote"))) {
            String custom = p.getString(KEY_CUSTOM, "");
            if (!custom.isEmpty()) return custom;
        }
        RemoteConfig.TokenInfo t = selected(c);
        if (t == null || t.expired()) return "";
        if (!t.token.isEmpty()) return t.token;
        return p.getString(KEY_UNLOCKED, "");
    }

    public static void select(Context c, RemoteConfig.TokenInfo t) {
        if (t == null) return;
        SharedPreferences.Editor e = sp(c).edit();
        e.putString(KEY_MODE, "remote");
        e.putString(KEY_SEL, t.name);
        if (t.token.isEmpty()) e.remove(KEY_UNLOCKED);
        e.apply();
    }

    public static boolean useCustom(Context c, String raw) {
        String t = raw == null ? "" : raw.trim();
        if (!looksLikeToken(t)) return false;
        sp(c).edit().putString(KEY_CUSTOM, t).putString(KEY_MODE, "custom").apply();
        return true;
    }

    public static void clearCustom(Context c) {
        sp(c).edit().remove(KEY_CUSTOM).putString(KEY_MODE, "remote").apply();
    }

    /** 用访问密码解密共享 token；密码错/解密结果不像 token 都返回空串，不再假装成功 */
    public static String unlock(Context c, RemoteConfig.TokenInfo t, String password) {
        if (t == null) return "";
        if (!t.token.isEmpty()) {
            select(c, t);
            return t.token;
        }
        if (password == null || password.trim().isEmpty()) return "";
        String plain = xorCrypt(t.tokenEnc, password);
        if (!looksLikeToken(plain)) return "";
        sp(c).edit()
                .putString(KEY_MODE, "remote")
                .putString(KEY_SEL, t.name)
                .putString(KEY_UNLOCKED, plain).apply();
        return plain;
    }

    /** 共享 token 失效：清本机解锁缓存，强迫重新拉官网配置 */
    public static void invalidate(Context c) {
        sp(c).edit().remove(KEY_UNLOCKED).apply();
    }

    /** 一句话状态；connected 表示当前可直接发起请求 */
    public static final class State {
        public boolean connected;
        public String label = "未连接";
        public String detail = "";
    }

    public static State state(Context c) {
        State s = new State();
        if (usingCustom(c)) {
            s.connected = true;
            s.label = "已连接 · 自定义 token";
            s.detail = "使用本机保存的 token";
            return s;
        }
        List<RemoteConfig.TokenInfo> all = RemoteConfig.aiTokens();
        RemoteConfig.TokenInfo t = selected(c);
        if (all.isEmpty()) {
            s.label = "未连接 · 暂无共享 token";
            s.detail = "可以点这里粘贴自己的 token";
        } else if (t == null) {
            s.label = "未连接";
            s.detail = "请选择一条共享 token";
        } else if (t.expired()) {
            s.label = "未连接 · token 已失效";
            s.detail = (t.name.isEmpty() ? "共享 token" : t.name) + " 已过期";
        } else if (!t.token.isEmpty()) {
            s.connected = true;
            s.label = "已连接 · " + (t.name.isEmpty() ? "共享 token" : t.name);
            s.detail = "官网共享 · 无密码直连";
        } else {
            boolean unlocked = !sp(c).getString(KEY_UNLOCKED, "").isEmpty();
            s.connected = unlocked;
            s.label = unlocked ? "已连接 · " + (t.name.isEmpty() ? "共享 token" : t.name)
                    : "未连接 · token 待解锁";
            s.detail = unlocked ? "本机已解锁" : "点这里输入访问密码，或使用自己的 token";
        }
        return s;
    }

    /** 至少 20 位可见 ASCII，且不含空白；解密失败产生的替换字符会被挡住 */
    private static boolean looksLikeToken(String s) {
        if (s == null || s.length() < 20) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch <= 0x20 || ch >= 0x7F) return false;
        }
        return true;
    }

    /** XOR + SHA-256 密钥流，与官网共享 token 的加密口径一致 */
    private static String xorCrypt(String blob, String password) {
        try {
            byte[] data = android.util.Base64.decode(blob, android.util.Base64.DEFAULT);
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
