package com.xiaoling.pro;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 专辑封面 + 歌词的取数缓存，避免每次切歌都重新请求。 */
public class MusicMeta {

    public static class Info {
        public String rid = "";
        public String cover = "";
        public List<String[]> lyric = new ArrayList<>();
    }

    public interface Cb {
        void onInfo(Info info);
    }

    private static final Map<String, Info> CACHE = new HashMap<>();
    private static final Handler UI = new Handler(Looper.getMainLooper());

    public static Info cached(String rid) {
        synchronized (CACHE) {
            return CACHE.get(rid);
        }
    }

    public static void load(final String rid, final Cb cb) {
        if (rid == null || rid.isEmpty()) return;
        Info hit = cached(rid);
        if (hit != null) {
            if (cb != null) cb.onInfo(hit);
            return;
        }
        new Thread(() -> {
            final Info info = new Info();
            info.rid = rid;
            try {
                info.cover = MusicApi.cover(rid);
            } catch (Exception ignored) {
            }
            try {
                info.lyric = MusicApi.lyrics(rid);
            } catch (Exception ignored) {
            }
            synchronized (CACHE) {
                CACHE.put(rid, info);
            }
            if (cb != null) {
                UI.post(() -> cb.onInfo(info));
            }
        }).start();
    }
}