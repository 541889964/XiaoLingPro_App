package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌词情绪卡：从正在播的这首歌里，挑「此刻」对应的那一句歌词，
 * 叠上天气和时间的底色，生成一张可以直接存相册 / 分享的卡片。
 */
public final class MoodCard {

    public interface Cb {
        void onDone(Uri uri, String line);

        void onFail(String msg);
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private MoodCard() {
    }

    public static void make(final Context ctx, final WeatherService.Info w, final Cb cb) {
        final String rid = MusicService.currentRid(ctx);
        final String[] snap = MusicService.snapshot(ctx);
        if (rid == null || rid.isEmpty()) {
            if (cb != null) cb.onFail("先放一首歌，再来抽这一句");
            return;
        }
        MusicMeta.Info cached = MusicMeta.cached(rid);
        if (cached != null && cached.lyric != null && !cached.lyric.isEmpty()) {
            render(ctx, w, snap, cached, cb);
            return;
        }
        MusicMeta.reload(rid, snap[0], snap[1], new MusicMeta.Cb() {
            @Override
            public void onInfo(final MusicMeta.Info info) {
                UI.post(new Runnable() {
                    @Override
                    public void run() {
                        if (info == null || info.lyric == null || info.lyric.isEmpty()) {
                            if (cb != null) cb.onFail("这首歌没有歌词，换一首试试");
                        } else {
                            render(ctx, w, snap, info, cb);
                        }
                    }
                });
            }
        });
    }

    private static void render(final Context ctx, final WeatherService.Info w, final String[] snap,
                               final MusicMeta.Info info, final Cb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                String line = pick(info.lyric);
                if (line.isEmpty()) {
                    UI.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onFail("这首歌没抓到合适的句子");
                        }
                    });
                    return;
                }
                Bitmap bmp = draw(w, snap[0], snap[1], line);
                Uri uri = Poster.save(ctx, bmp, "xling_mood_" + System.currentTimeMillis() + ".png");
                bmp.recycle();
                final Uri f = uri;
                final String fl = line;
                UI.post(new Runnable() {
                    @Override
                    public void run() {
                        if (cb == null) return;
                        if (f == null) cb.onFail("保存失败，检查一下存储权限");
                        else cb.onDone(f, fl);
                    }
                });
            }
        }).start();
    }

    /** 挑一句：优先长度合适、有情绪感的句子，其次随机 */
    private static String pick(List<String[]> lyric) {
        List<String> good = new ArrayList<>();
        for (String[] l : lyric) {
            if (l.length < 2) continue;
            String t = l[1] == null ? "" : l[1].trim();
            if (t.isEmpty()) continue;
            if (t.contains("作词") || t.contains("作曲") || t.contains("编曲")) continue;
            if (t.length() < 6 || t.length() > 26) continue;
            good.add(t);
        }
        if (good.isEmpty()) {
            for (String[] l : lyric) {
                if (l.length >= 2 && l[1] != null && !l[1].trim().isEmpty()) good.add(l[1].trim());
            }
        }
        if (good.isEmpty()) return "";
        int idx = (int) (System.currentTimeMillis() / 60000 % good.size());
        return good.get(idx);
    }

    private static Bitmap draw(WeatherService.Info w, String name, String singer, String line) {
        int W = 1080, H = 1440;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);

        int c1 = 0xFF171A24, c2 = 0xFF0A0B10, accent = 0xFFFFB387;
        String tag = "此刻";
        if (w != null) {
            tag = w.scene() + " · " + Math.round(w.temp) + "°";
            if ("雨天".equals(w.scene())) {
                c1 = 0xFF1B2A38;
                c2 = 0xFF080D13;
                accent = 0xFF8FC7F0;
            } else if ("炎热".equals(w.scene())) {
                c1 = 0xFF3A2216;
                c2 = 0xFF140B07;
                accent = 0xFFFFC46B;
            } else if ("寒冷".equals(w.scene())) {
                c1 = 0xFF1A2438;
                c2 = 0xFF080A12;
                accent = 0xFFA9C1FF;
            } else if ("晴天".equals(w.scene())) {
                c1 = 0xFF2A2316;
                c2 = 0xFF0C0A06;
                accent = 0xFFFFD58A;
            }
        }

        Paint bg = new Paint();
        bg.setShader(new LinearGradient(0, 0, W, H, c1, c2, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, H, bg);

        // 右上角一圈柔光，避免整张太平
        Paint glow = new Paint();
        glow.setAntiAlias(true);
        glow.setColor((accent & 0x00FFFFFF) | 0x33000000);
        glow.setMaskFilter(new android.graphics.BlurMaskFilter(180, android.graphics.BlurMaskFilter.Blur.NORMAL));
        cv.drawCircle(W * 0.84f, H * 0.16f, 210, glow);

        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setColor(0xCCFFFFFF);
        small.setTextSize(36);
        small.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        cv.drawText(tag + " · 小灵 Pro", 96, 132, small);

        TextPaint mid = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        mid.setColor(0x88FFFFFF);
        mid.setTextSize(40);
        cv.drawText("这一句，配现在的你", 96, 196, mid);

        TextPaint lyric = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        lyric.setColor(Color.WHITE);
        lyric.setTextSize(82);
        lyric.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        StaticLayout sl = StaticLayout.Builder
                .obtain("「" + line + "」", 0, line.length() + 2, lyric, W - 200)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(26, 1f)
                .build();
        cv.save();
        cv.translate(96, 420);
        sl.draw(cv);
        cv.restore();

        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        bar.setColor(accent);
        cv.drawRoundRect(96, 330, 196, 340, 5, 5, bar);

        int y = 420 + sl.getHeight() + 90;
        TextPaint song = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        song.setColor(0xF2FFFFFF);
        song.setTextSize(48);
        cv.drawText(name == null ? "" : name, 96, y, song);
        TextPaint who = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        who.setColor(0x99FFFFFF);
        who.setTextSize(38);
        cv.drawText(singer == null ? "" : singer, 96, y + 62, who);

        Paint foot = new Paint(Paint.ANTI_ALIAS_FLAG);
        foot.setColor(0x55FFFFFF);
        foot.setTextSize(30);
        cv.drawText("xiao ling pro · 此刻情绪卡", 96, H - 96, foot);
        return bmp;
    }
}