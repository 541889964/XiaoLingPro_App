package com.xiaoling.pro;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 扫描本机音频——只收录本 App 下载目录「下载/XiaoLingPro」里的音频，不扫整机 MediaStore。
 * 队列条目：rid = "local://" + 可播放 Uri（content:// 或 file://），name = 标题，singer = 艺术家。
 */
public final class LocalMusic {

    public static final String PREFIX = "local://";
    private static final String DIR_NAME = "XiaoLingPro";

    private static final String[] AUDIO_EXT = {
            "mp3", "m4a", "aac", "flac", "ogg", "oga", "wav", "opus", "amr", "ape", "aiff"
    };

    private LocalMusic() {
    }

    public static boolean isLocal(String rid) {
        return rid != null && rid.startsWith(PREFIX);
    }

    /** 取本地条目的可播放 Uri（去掉 local:// 前缀） */
    public static String localUri(String rid) {
        return rid == null ? "" : rid.substring(PREFIX.length());
    }

    /** 删除本地曲目对应的文件；成功返回 true */
    public static boolean delete(Context ctx, String rid) {
        if (!isLocal(rid) || ctx == null) return false;
        try {
            String u = localUri(rid);
            if (u.startsWith("file://")) {
                File f = new File(Uri.parse(u).getPath());
                return f.exists() && f.delete();
            }
            if (u.startsWith("content://")) {
                int n = ctx.getContentResolver().delete(Uri.parse(u), null, null);
                return n > 0;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static List<String[]> scan(Context ctx) {
        List<String[]> out = new ArrayList<>();
        if (ctx == null) return out;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // 主路径：按音频库查（有 READ_MEDIA_AUDIO 就能读到下载目录里的音频，
            // 比直接查 Downloads 稳，重装后也还在）
            queryAudio(ctx, out);
            // 兜底：音频库里没索引到的（部分容器格式），再按下载目录查一遍
            if (out.isEmpty()) queryDownloads(ctx, out);
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), DIR_NAME);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile() || !isAudio(f.getName())) continue;
                    out.add(parseEntry(PREFIX + Uri.fromFile(f).toString(), f.getName(), null, null));
                }
            }
        }
        return dedupe(out);
    }

    private static void queryAudio(Context ctx, List<String[]> out) {
        String[] proj = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.RELATIVE_PATH
        };
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
                    MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ?",
                    new String[]{"%" + DIR_NAME + "%"},
                    MediaStore.Audio.Media.DISPLAY_NAME + " ASC");
            if (c == null) return;
            int idIdx = c.getColumnIndex(MediaStore.Audio.Media._ID);
            int nameIdx = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME);
            int titleIdx = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int artistIdx = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            while (c.moveToNext()) {
                String id = idIdx >= 0 ? c.getString(idIdx) : "";
                String name = nameIdx >= 0 ? c.getString(nameIdx) : "";
                if (name == null || name.isEmpty() || !isAudio(name)) continue;
                long n;
                try { n = Long.parseLong(id); } catch (Exception e) { continue; }
                Uri content = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, n);
                out.add(parseEntry(PREFIX + content.toString(), name,
                        titleIdx >= 0 ? c.getString(titleIdx) : null,
                        artistIdx >= 0 ? c.getString(artistIdx) : null));
            }
        } catch (Exception ignored) {
        } finally {
            try { if (c != null) c.close(); } catch (Exception ignored) {}
        }
    }

    private static void queryDownloads(Context ctx, List<String[]> out) {
        Uri dl = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String[] proj = {MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME};
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(dl, proj,
                    MediaStore.Downloads.RELATIVE_PATH + " LIKE ?",
                    new String[]{"%" + DIR_NAME + "%"},
                    MediaStore.Downloads.DISPLAY_NAME + " ASC");
            if (c == null) return;
            int idIdx = c.getColumnIndex(MediaStore.Downloads._ID);
            int nameIdx = c.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME);
            while (c.moveToNext()) {
                String id = idIdx >= 0 ? c.getString(idIdx) : "";
                String name = nameIdx >= 0 ? c.getString(nameIdx) : "";
                if (!isAudio(name)) continue;
                long n;
                try { n = Long.parseLong(id); } catch (Exception e) { continue; }
                Uri content = ContentUris.withAppendedId(dl, n);
                out.add(parseEntry(PREFIX + content.toString(), name, null, null));
            }
        } catch (Exception ignored) {
        } finally {
            try { if (c != null) c.close(); } catch (Exception ignored) {}
        }
    }

    private static List<String[]> dedupe(List<String[]> in) {
        List<String[]> out = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (String[] s : in) {
            String key = (s[1] + "|" + s[2]).toLowerCase(Locale.ROOT);
            if (seen.add(key)) out.add(s);
        }
        return out;
    }

    /** 组装列表条目：元数据里的标题/歌手优先，缺了再从文件名拆 */
    private static String[] parseEntry(String rid, String name, String metaTitle, String metaArtist) {
        String base = name == null ? "" : name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        String title = base.trim();
        String singer = "本地";
        int dash = base.indexOf(" - ");
        if (dash > 0) {
            title = base.substring(0, dash).trim();
            singer = base.substring(dash + 3).trim();
        }
        if (metaTitle != null && !metaTitle.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(metaTitle)) {
            title = metaTitle.trim();
        }
        if (metaArtist != null && !metaArtist.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(metaArtist)) {
            singer = metaArtist.trim();
        }
        return new String[]{rid, title, singer};
    }

    private static boolean isAudio(String name) {
        if (name == null) return false;
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        for (String e : AUDIO_EXT) if (e.equals(ext)) return true;
        return false;
    }
}
