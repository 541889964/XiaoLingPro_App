package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.DisplayMetrics;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 本机账号 / 设备标识（无服务器版）。
 *
 * 全部数据存在 App 私有 prefs，不联网、不上传：
 * · 昵称 + 密码登录（密码 SHA256 加盐，不存明文）
 * · 登录后生成 10~20 个随机标记，用于本机设备识别
 * · 采集机型 / 品牌 / 系统 / 版本 / 屏幕等设备信息，仅本机展示
 *
 * 以后若接后端，把这里的持久化换成网络请求即可，接口名保持不变。
 */
public final class LocalAccount {

    private static final String PREFS = "xlp_account";
    private static final String DEVICE_PREFS = "xlp_device";
    private static final String KEY = "json";

    private final Context ctx;

    public LocalAccount(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    private SharedPreferences sp() {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private JSONObject db() {
        try {
            String s = sp().getString(KEY, "");
            if (s.isEmpty()) return new JSONObject();
            return (JSONObject) new org.json.JSONTokener(s).nextValue();
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void save(JSONObject o) {
        sp().edit().putString(KEY, o.toString()).apply();
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }

    private static String randHex(int len) {
        return UUID.randomUUID().toString().replace("-", "").substring(0, len);
    }

    private static List<String> makeMarkers() {
        int n = 10 + (int) (Math.random() * 11); // 10~20
        List<String> list = new ArrayList<>();
        for (int i = 0; i < n; i++) list.add(randHex(12));
        return list;
    }

    /** 持久化的匿名设备 ID，卸载前不变 */
    public String deviceId() {
        SharedPreferences d = ctx.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE);
        String id = d.getString("deviceId", "");
        if (id.isEmpty()) {
            id = randHex(16);
            d.edit().putString("deviceId", id).apply();
        }
        return id;
    }

    /** 采集本机设备信息（不联网） */
    public JSONObject deviceInfo() {
        JSONObject info = new JSONObject();
        try {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            String ver = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
            info.put("brand", Build.BRAND == null ? "" : Build.BRAND);
            info.put("manufacturer", Build.MANUFACTURER == null ? "" : Build.MANUFACTURER);
            info.put("model", Build.MODEL == null ? "" : Build.MODEL);
            info.put("os", "Android " + Build.VERSION.RELEASE);
            info.put("sdk", Build.VERSION.SDK_INT);
            info.put("appVer", ver == null ? "" : ver);
            info.put("screen", dm.widthPixels + " × " + dm.heightPixels);
            info.put("locale", java.util.Locale.getDefault().toString());
            info.put("deviceId", deviceId());
        } catch (Exception ignored) {
        }
        return info;
    }

    public boolean isLoggedIn() {
        JSONObject o = db();
        return o.optBoolean("loggedIn", false);
    }

    public String name() {
        return db().optString("name", "");
    }

    public String uid() {
        return db().optString("uid", "");
    }

    public List<String> markers() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = db().optJSONArray("markers");
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    public JSONObject info() {
        JSONObject o = db();
        JSONObject d = o.optJSONObject("deviceInfo");
        return d == null ? new JSONObject() : d;
    }

    /** 注册：昵称 ≥2 位，密码 ≥6 位 */
    public String register(String name, String password) {
        if (name == null || name.trim().length() < 2) return "昵称至少 2 个字";
        if (password == null || password.length() < 6) return "密码至少 6 位";
        JSONObject o = db();
        if (o.optBoolean("loggedIn", false) && name.equals(o.optString("name", ""))) {
            return "已是这个账号";
        }
        String salt = randHex(8);
        JSONObject acc = new JSONObject();
        try {
            acc.put("loggedIn", true);
            acc.put("name", name.trim());
            acc.put("uid", randHex(16));
            acc.put("salt", salt);
            acc.put("passHash", sha256(salt + password));
            acc.put("createdAt", System.currentTimeMillis());
            JSONArray m = new JSONArray();
            for (String x : makeMarkers()) m.put(x);
            acc.put("markers", m);
            acc.put("deviceInfo", deviceInfo());
        } catch (Exception e) {
            return "写入失败：" + e.getMessage();
        }
        save(acc);
        return null;
    }

    /** 登录：校验昵称 + 密码；标记沿用注册时生成的 */
    public String login(String name, String password) {
        if (name == null || name.isEmpty()) return "请输入昵称";
        if (password == null || password.isEmpty()) return "请输入密码";
        JSONObject o = db();
        if (!name.trim().equals(o.optString("name", ""))) return "昵称不存在";
        String salt = o.optString("salt", "");
        if (!sha256(salt + password).equals(o.optString("passHash", ""))) return "密码不正确";
        try {
            o.put("loggedIn", true);
            o.put("deviceInfo", deviceInfo());
            save(o);
        } catch (Exception ignored) {
        }
        return null;
    }

    public void logout() {
        JSONObject o = db();
        try {
            o.put("loggedIn", false);
            save(o);
        } catch (Exception ignored) {
        }
    }
}
