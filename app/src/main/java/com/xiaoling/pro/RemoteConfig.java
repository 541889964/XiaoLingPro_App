package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 云端配置：抖音解析接口池、音乐搜索/音源基址等都放在官网 config.json 里，
 * 发版后可以不改 App 就更新线路。拉不到或解析失败时，一律回退到本地内置默认值。
 *
 * 配置结构：
 * {
 *   "douyin_peers": [ "https://...?url=", ... ],
 *   "music": { "search": "...", "anti": "...", "cover": "...", "lrclib": "..." }
 * }
 */
public final class RemoteConfig {

    public static final String CONFIG_URL =
            "https://541889964.github.io/xiaolingpro-site/config.json";

    private static final String PREFS = "remote_config";
    private static final String KEY_JSON = "json";
    private static final String KEY_TS = "ts";

    /** 内置兜底：云端不可用时用这套 */
    private static final String[] DEFAULT_PEERS = {
            "https://api.pearktrue.cn/api/douyin/?url=",
            "https://api.oioweb.cn/api/common/douyin?url=",
            "https://api.oioweb.cn/api/dy?url=",
            "https://api.52vmy.cn/api/wl/dy?url=",
            "https://api.52vmy.cn/api/video/douyin?url=",
            "https://api.lolimi.cn/API/dy/?url=",
            "https://api.yyy001.com/api/douyin?url=",
            "https://api.zxki.cn/api/douyin?url=",
            "https://api.qqsuu.cn/api/dm-douyin?url=",
            "https://api.nxvav.cn/api/douyin/?url=",
            "https://api.xygeng.cn/api/douyin?url=",
            "https://api.dzzui.com/api/dy?url=",
            "https://api.mir6.com/api/douyin?url=",
            "https://api.hanximeng.com/api/douyin?url=",
            "https://api.aa1.cn/api/douyin/index.php?url=",
            "https://api.junzaiz.cn/api/douyin?url=",
            "https://api.kanmi.top/api/douyin?url=",
            "https://api.gc66.cn/api/douyin?url=",
            "https://api.vvhan.com/api/douyin?url=",
            "https://api.xingzhige.com/API/douyin/?url=",
            "https://api.btstu.cn/douyin/api.php?url=",
            "https://api.jkyai.cn/api/douyin?url=",
            "https://api.mcusp.cn/api/douyin?url=",
            "https://api.hkk.ren/api/douyin?url=",
            "https://api.chenxiyi.top/api/dy?url=",
            "https://api.kfzz.xyz/api/douyin?url=",
            "https://api.cenguigui.cn/api/dy/xjz.php?url=",
            "https://api.kxjz.xyz/api/douyin?url=",
            "https://api.255000.xyz/api/douyin?url=",
            "https://api.52pan.com/api/douyin?url=",
            "https://api.9420.lol/api/douyin?url=",
            "https://api.shendezhuren.cn/api/douyin?url=",
    };

    private static volatile JSONObject cached;
    private static final AtomicBoolean refreshing = new AtomicBoolean(false);

    private RemoteConfig() {
    }

    /** 应用启动时调用：先读本地缓存，再后台拉一次最新配置 */
    public static void init(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String json = sp.getString(KEY_JSON, "");
            if (!json.isEmpty()) {
                cached = (JSONObject) new JSONTokener(json).nextValue();
            }
        } catch (Exception ignored) {
        }
        refresh(ctx.getApplicationContext());
    }

    private static void refresh(final Context app) {
        if (!refreshing.compareAndSet(false, true)) return;
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(CONFIG_URL).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "XiaoLingPro/12.26.48");
                c.setRequestProperty("Cache-Control", "no-cache");
                if (c.getResponseCode() != 200) return;
                BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
                r.close();
                JSONObject o = (JSONObject) new JSONTokener(sb.toString()).nextValue();
                cached = o;
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_JSON, sb.toString())
                        .putLong(KEY_TS, System.currentTimeMillis())
                        .apply();
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
                refreshing.set(false);
            }
        }, "remote-config").start();
    }

    /** 云端抖音接口池；为空时回退本地默认 */
    public static List<String> douyinPeers() {
        List<String> out = new ArrayList<>();
        JSONObject o = cached;
        if (o != null) {
            JSONArray arr = o.optJSONArray("douyin_peers");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "");
                    if (s.startsWith("http") && !out.contains(s)) out.add(s);
                }
            }
        }
        if (out.isEmpty()) {
            for (String s : DEFAULT_PEERS) out.add(s);
        }
        return out;
    }

    /** 音乐相关基址覆盖；缺省返回本地默认 */
    public static String music(String key, String fallback) {
        JSONObject o = cached;
        if (o != null) {
            JSONObject m = o.optJSONObject("music");
            if (m != null) {
                String v = m.optString(key, "");
                if (!v.isEmpty()) return v;
            }
        }
        return fallback;
    }

    /** 语音克隆共享密钥（官网 config.json 的 tts.mimo_key）；没配就返回空串 */
    public static String ttsKey() {
        JSONObject o = cached;
        if (o == null) return "";
        JSONObject t = o.optJSONObject("tts");
        if (t == null) return "";
        String k = t.optString("mimo_key", "");
        return k == null ? "" : k.trim();
    }

    // ==================== AI 助手（token 官网托管，定时更新避免失效） ====================

    private static final String DEF_AI_API =
            "https://chatglm.cn/chatglm/backend-api/assistant/stream";
    private static final String DEF_AI_ASSISTANT = "65940acff94777010aa6b796";
    private static final String DEF_AI_SECRET = "8a1317a7468aa3ad86e997d08f3f31cb";

    private static JSONObject aiBlock() {
        JSONObject o = cached;
        return o == null ? null : o.optJSONObject("ai");
    }

    /** 一条共享 token 记录 */
    public static final class TokenInfo {
        public String name = "";
        public String token = "";
        public String tokenEnc = "";
        public boolean pwd = false;
        public long time = 0;
        /** 失效时间戳（毫秒），0 表示长期有效 */
        public long expire = 0;

        public boolean expired() {
            return expire > 0 && System.currentTimeMillis() > expire;
        }
    }

    /**
     * 官网共享 token 列表。优先读 ai.tokens 数组；兼容旧版 ai.token / token_enc / token_name 单条。
     */
    public static List<TokenInfo> aiTokens() {
        List<TokenInfo> out = new ArrayList<>();
        JSONObject a = aiBlock();
        if (a == null) return out;
        JSONArray arr = a.optJSONArray("tokens");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                TokenInfo t = new TokenInfo();
                t.name = o.optString("name", "");
                t.token = o.optString("token", "");
                t.tokenEnc = o.optString("token_enc", "");
                t.pwd = o.optBoolean("token_pwd", false);
                t.time = o.optLong("time", 0);
                t.expire = o.optLong("expire", 0);
                if (!t.expired() && (!t.token.isEmpty() || !t.tokenEnc.isEmpty())) out.add(t);
            }
        }
        // 旧版单条兜底
        if (out.isEmpty()) {
            String plain = a.optString("token", "");
            String enc = a.optString("token_enc", "");
            if (!plain.isEmpty() || !enc.isEmpty()) {
                TokenInfo t = new TokenInfo();
                t.name = a.optString("token_name", "");
                t.token = plain;
                t.tokenEnc = enc;
                t.pwd = !enc.isEmpty();
                t.time = a.optLong("token_time", 0);
                out.add(t);
            }
        }
        return out;
    }

    /** 官网托管的登录 token（定时更新）；空表示尚未配置 */
    public static String aiToken() {
        JSONObject a = aiBlock();
        return a == null ? "" : a.optString("token", "");
    }

    public static String aiSecret() {
        JSONObject a = aiBlock();
        String v = a == null ? "" : a.optString("secret", "");
        return v.isEmpty() ? DEF_AI_SECRET : v;
    }

    /** 加密后的 token blob（base64）；非空表示共享 token 设了密码 */
    public static String aiTokenEnc() {
        JSONObject a = aiBlock();
        return a == null ? "" : a.optString("token_enc", "");
    }

    /** 是否加密锁定（共享 token 设了访问密码） */
    public static boolean aiTokenLocked() {
        return aiTokenEnc().isEmpty() ? false : aiToken().isEmpty();
    }

    /** 共享 token 的名字（挖掘 App 上传时起的） */
    public static String aiTokenName() {
        JSONObject a = aiBlock();
        return a == null ? "" : a.optString("token_name", "");
    }

    /** token 上传时间戳（毫秒），0 表示未知 */
    public static long aiTokenTime() {
        JSONObject a = aiBlock();
        return a == null ? 0 : a.optLong("token_time", 0);
    }

    /** 配置缓存距今毫秒数；用于判断是否需要实时重拉 */
    public static long aiConfigAge(Context ctx) {
        long ts = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_TS, 0);
        return ts == 0 ? Long.MAX_VALUE : System.currentTimeMillis() - ts;
    }

    public static String aiAssistantId() {
        JSONObject a = aiBlock();
        String v = a == null ? "" : a.optString("assistant_id", "");
        return v.isEmpty() ? DEF_AI_ASSISTANT : v;
    }

    public static String aiApi() {
        JSONObject a = aiBlock();
        String v = a == null ? "" : a.optString("api", "");
        return v.isEmpty() ? DEF_AI_API : v;
    }

    /** 官方云会话删除端点（可被云端配置覆盖）；空串表示用引擎内候选地址 */
    public static String aiDeleteApi() {
        JSONObject a = aiBlock();
        return a == null ? "" : a.optString("delete_api", "");
    }

    /** token 到期时间戳（毫秒）；0 表示未配置过期判定 */
    public static long aiExpire() {
        JSONObject a = aiBlock();
        return a == null ? 0 : a.optLong("expire", 0);
    }

    /** 401 / 过期时强制重新拉取官网配置（绕过去重闸） */
    public static void refreshNow(Context ctx) {
        if (ctx == null) return;
        refreshing.set(false);
        refresh(ctx.getApplicationContext());
    }

    /** 推荐壁纸：云端下发，可后台更新；type = image / video / douyin(分享链接，选中先解析) */
    public static class Wallpaper {
        public final String type;
        public final String url;
        public final String title;

        Wallpaper(String type, String url, String title) {
            this.type = type;
            this.url = url;
            this.title = title;
        }
    }

    public static List<Wallpaper> wallpapers() {
        List<Wallpaper> out = new ArrayList<>();
        JSONObject o = cached;
        if (o != null) {
            JSONArray arr = o.optJSONArray("wallpapers");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject w = arr.optJSONObject(i);
                    if (w == null) continue;
                    String url = w.optString("url", "");
                    if (!url.startsWith("http")) continue;
                    String type = w.optString("type", "image");
                    if (!type.equals("video") && !type.equals("image") && !type.equals("douyin")) {
                        type = "image";
                    }
                    out.add(new Wallpaper(type, url, w.optString("title", "推荐壁纸")));
                }
            }
        }
        return out;
    }
}
