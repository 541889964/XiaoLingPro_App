package com.xiaoling.pro;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.List;

/**
 * 扫描本机音频（MediaStore），纳入播放队列。
 * 队列条目：rid = "local://" + 内容 Uri，name = 标题，singer = 艺术家。
 */
public final class LocalMusic {

    public static final String PREFIX = "local://";

    private LocalMusic() {
    }

    public static boolean isLocal(String rid) {
        return rid != null && rid.startsWith(PREFIX);
    }

    /** 取本地条目的可播放 Uri（去掉 local:// 前缀） */
    public static String localUri(String rid) {
        return rid == null ? "" : rid.substring(PREFIX.length());
    }

    public static List<String[]> scan(Context ctx) {
        List<String[]> out = new ArrayList<>();
        if (ctx == null) return out;
        ContentResolver cr = ctx.getContentResolver();
        Uri uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] proj = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION
        };
        Cursor c = null;
        try {
            c = cr.query(uri, proj,
                    MediaStore.Audio.Media.IS_MUSIC + "!=0", null,
                    MediaStore.Audio.Media.TITLE + " ASC");
            if (c == null) return out;
            int idIdx = c.getColumnIndex(MediaStore.Audio.Media._ID);
            int titleIdx = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int artistIdx = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            while (c.moveToNext()) {
                String id = idIdx >= 0 ? c.getString(idIdx) : "";
                String title = titleIdx >= 0 ? c.getString(titleIdx) : "";
                String artist = artistIdx >= 0 ? c.getString(artistIdx) : "";
                if (title == null || title.trim().isEmpty()) title = "未知曲目";
                if (artist == null || artist.trim().isEmpty() || artist.equals("<unknown>")) artist = "本地";
                if (id == null || id.isEmpty()) continue;
                long rid;
                try { rid = Long.parseLong(id); } catch (Exception ignored) { continue; }
                Uri content = ContentUris.withAppendedId(uri, rid);
                out.add(new String[]{PREFIX + content.toString(), title.trim(), artist.trim()});
            }
        } catch (Exception ignored) {
        } finally {
            try { if (c != null) c.close(); } catch (Exception ignored) {}
        }
        return out;
    }
}
