package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 本机数据备份 / 恢复（无服务器版）。
 * 把收藏、历史、解析记录、AI 记忆、权限、播放队列等 prefs 打包成一个 JSON 文件存到下载目录；
 * 换手机 / 重装后从备份文件还原。账号与设备标记一并备份。
 */
public final class BackupUtil {

    /** 需要备份的 prefs 文件 */
    private static final String[] PREFS = {
            "xlp_store", "parse_fav", "parse_history", "parse_stat", "play_last",
            "ai_store", "ai_memory", "ai_perms", "ai_token",
            "wallpaper_prefs", "glass_prefs", "xlp_ui", "app_prefs", "player_prefs",
            "lyric_prefs", "lyric_ui", "lyric_off", "xlp_account", "xlp_device"
    };

    private BackupUtil() {
    }

    /** 汇总各库条数，用于备份说明 */
    public static String summary(Context c) {
        int fav = count(c, "xlp_store", "fav");
        int hist = count(c, "xlp_store", "history");
        int parsed = count(c, "parse_history", "history");
        StringBuilder sb = new StringBuilder();
        sb.append("收藏 ").append(fav).append(" · 历史 ").append(hist)
                .append(" · 解析记录 ").append(parsed);
        return sb.toString();
    }

    private static int count(Context c, String pref, String key) {
        try {
            String s = c.getSharedPreferences(pref, Context.MODE_PRIVATE).getString(key, "");
            if (s.isEmpty()) return 0;
            return s.split("\n").length;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 导出备份；返回下载目录里的文件名，失败抛异常 */
    public static String export(Context c) throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", "XiaoLingPro");
        root.put("version", 1);
        root.put("time", System.currentTimeMillis());
        JSONObject prefs = new JSONObject();

        for (String name : PREFS) {
            SharedPreferences sp = c.getSharedPreferences(name, Context.MODE_PRIVATE);
            JSONObject o = new JSONObject();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                if (v instanceof Set) {
                    JSONArray arr = new JSONArray();
                    for (String x : (Set<String>) v) arr.put(x);
                    o.put(e.getKey(), arr);
                } else if (v != null) {
                    o.put(e.getKey(), v);
                }
            }
            prefs.put(name, o);
        }
        root.put("prefs", prefs);

        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        String fileName = "XiaoLingPro_备份_" + stamp + ".json";
        String body = root.toString();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/XiaoLingPro");
            Uri target = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (target == null) throw new Exception("创建备份文件失败");
            OutputStream os = c.getContentResolver().openOutputStream(target);
            if (os == null) throw new Exception("无法写入备份文件");
            os.write(body.getBytes("UTF-8"));
            os.flush();
            os.close();
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("创建备份目录失败");
            File out = new File(dir, fileName);
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(body.getBytes("UTF-8"));
            fos.flush();
            fos.close();
        }
        return fileName;
    }

    /** 从备份 Uri 还原；返回还原条数，失败抛异常 */
    public static int restore(Context c, Uri uri) throws Exception {
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("读不到备份文件");
        byte[] buf = new byte[8192];
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        JSONObject root = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
        JSONObject prefs = root.optJSONObject("prefs");
        if (prefs == null) throw new Exception("备份文件格式不对");

        int restored = 0;
        for (String name : PREFS) {
            JSONObject o = prefs.optJSONObject(name);
            if (o == null) continue;
            SharedPreferences.Editor e = c.getSharedPreferences(name, Context.MODE_PRIVATE).edit();
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String key = it.next();
                Object v = o.get(key);
                if (v instanceof JSONArray) {
                    Set<String> set = new HashSet<>();
                    for (int i = 0; i < ((JSONArray) v).length(); i++) set.add(((JSONArray) v).getString(i));
                    e.putStringSet(key, set);
                } else if (v instanceof Boolean) {
                    e.putBoolean(key, (Boolean) v);
                } else if (v instanceof Integer) {
                    e.putInt(key, (Integer) v);
                } else if (v instanceof Long) {
                    e.putLong(key, (Long) v);
                } else if (v instanceof Float) {
                    e.putFloat(key, (Float) v);
                } else {
                    e.putString(key, String.valueOf(v));
                }
                restored++;
            }
            e.apply();
        }
        return restored;
    }

    /** 下载目录里最新的一份备份文件名；没有返回空串 */
    public static String latestBackupName(Context c) {
        try {
            File dir;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
            } else {
                dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "XiaoLingPro");
            }
            if (!dir.exists()) return "";
            File[] files = dir.listFiles((d, f) -> f.endsWith(".json"));
            if (files == null || files.length == 0) return "";
            File latest = files[0];
            for (File f : files) if (f.lastModified() > latest.lastModified()) latest = f;
            return latest.getName();
        } catch (Exception e) {
            return "";
        }
    }
}
