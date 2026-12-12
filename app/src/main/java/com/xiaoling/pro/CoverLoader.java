package com.xiaoling.pro;

import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;

import com.bumptech.glide.Glide;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 列表 / 播放页的专辑封面加载：先拿封面地址（缓存），再用 Glide 贴图。 */
public class CoverLoader {

    private static final Map<String, String> URLS = new ConcurrentHashMap<>();
    private static final Handler UI = new Handler(Looper.getMainLooper());

    public static void into(final ImageView iv, final String rid) {
        if (iv == null || rid == null || rid.isEmpty()) return;
        iv.setTag(rid);
        String hit = URLS.get(rid);
        if (hit != null) {
            show(iv, hit);
            return;
        }
        new Thread(() -> {
            String u = null;
            try {
                u = MusicApi.cover(rid);
            } catch (Exception ignored) {
            }
            if (u != null && !u.isEmpty()) {
                URLS.put(rid, u);
                final String fu = u;
                UI.post(() -> {
                    if (rid.equals(iv.getTag())) show(iv, fu);
                });
            }
        }).start();
    }

    private static void show(ImageView iv, String url) {
        try {
            int r = (int) (14 * iv.getResources().getDisplayMetrics().density);
            Glide.with(iv.getContext())
                    .load(url)
                    .transform(new com.bumptech.glide.load.resource.bitmap.RoundedCorners(r))
                    .override(240, 240)
                    .into(iv);
        } catch (Exception ignored) {
        }
    }
}