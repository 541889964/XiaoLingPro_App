package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 听歌周报：把最近七天真正听过的歌，算成一张能读懂的小卡。
 *
 * 数据全部来自本机的 PlayLog 与播放历史，不联网、不上传。
 * 这里只做统计和呈现，改不了任何推荐结果——它是照镜子，不是方向盘。
 */
public final class WeeklyReport {

    private WeeklyReport() {
    }

    public static class Data {
        public int plays;        // 播放次数（含重复）
        public int songs;        // 去重曲目
        public int artists;      // 去重歌手
        public String topArtist = "";
        public String topSong = "";
        public String topSinger = "";
        public int peakHour = 21;
        public int[] hours = new int[24];
        public String line = "";
    }

    private static final String[] HOUR_WORD = {
            "凌晨", "后半夜", "清晨", "早上", "上午", "中午", "下午", "傍晚", "晚上", "深夜"
    };

    public static Data build(Context c) {
        Data d = new Data();
        Set<String> recent = PlayLog.recentRids(c, 24 * 7);
        List<String[]> hist = MusicStore.history(c);

        Map<String, String[]> meta = new HashMap<>();
        for (String[] s : hist) {
            if (s.length >= 3) meta.put(s[0], s);
        }

        Map<String, Integer> byArtist = new HashMap<>();
        Map<String, Integer> bySong = new HashMap<>();
        for (String rid : recent) {
            String[] m = meta.get(rid);
            d.songs++;
            d.plays++;
            if (m == null) continue;
            bySong.merge(rid, 1, Integer::sum);
            if (m[2] != null && !m[2].isEmpty() && !"本地".equals(m[2])) {
                byArtist.merge(m[2], 1, Integer::sum);
            }
        }
        d.artists = byArtist.size();

        int best = 0;
        for (Map.Entry<String, Integer> e : byArtist.entrySet()) {
            if (e.getValue() > best) {
                best = e.getValue();
                d.topArtist = e.getKey();
            }
        }
        int bestSong = 0;
        for (Map.Entry<String, Integer> e : bySong.entrySet()) {
            if (e.getValue() > bestSong) {
                bestSong = e.getValue();
                String[] m = meta.get(e.getKey());
                if (m != null) {
                    d.topSong = m[1];
                    d.topSinger = m[2];
                }
            }
        }

        d.hours = PlayLog.hours(c);
        int peak = 0;
        for (int i = 0; i < 24; i++) {
            if (d.hours[i] > peak) {
                peak = d.hours[i];
                d.peakHour = i;
            }
        }

        if (d.songs == 0) {
            d.line = "这一周还没怎么听歌，随便点一首开始吧";
        } else if (d.artists <= 2) {
            d.line = "这周很专一，几乎只听一个人";
        } else if (d.artists >= 10) {
            d.line = "这周口味很杂，像在到处逛唱片店";
        } else {
            d.line = "这周口味稳中有变，听得挺自在";
        }
        return d;
    }

    public static String summary(Context c) {
        Data d = build(c);
        if (d.songs == 0) return "本周还没有记录";
        return d.songs + " 首 · " + d.artists + " 位歌手";
    }

    /** 打开周报卡片 */
    public static void show(final Activity a) {
        if (a == null || a.isFinishing()) return;
        final Data d = build(a);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Icons.dp(a, 4), Icons.dp(a, 6), Icons.dp(a, 4), Icons.dp(a, 2));

        TextView big = new TextView(a);
        big.setText(String.valueOf(d.songs));
        big.setTextSize(52);
        big.setTextColor(0xFFFFC49B);
        big.setIncludeFontPadding(false);
        big.setTypeface(android.graphics.Typeface.create("sans-serif-light",
                android.graphics.Typeface.NORMAL));
        box.addView(big);

        TextView unit = new TextView(a);
        unit.setText("首不同的歌 · " + d.artists + " 位歌手");
        unit.setTextSize(12);
        unit.setTextColor(0x99FFFFFF);
        unit.setLetterSpacing(0.08f);
        unit.setPadding(0, Icons.dp(a, 2), 0, Icons.dp(a, 14));
        box.addView(unit);

        HourBars bars = new HourBars(a);
        bars.setData(d.hours, d.peakHour);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Icons.dp(a, 58));
        blp.topMargin = Icons.dp(a, 2);
        blp.bottomMargin = Icons.dp(a, 6);
        box.addView(bars, blp);

        TextView peak = new TextView(a);
        peak.setText("最常在 " + String.format(java.util.Locale.US, "%02d:00", d.peakHour)
                + " 前后听歌 · " + HOUR_WORD[wordOf(d.peakHour)]);
        peak.setTextSize(11);
        peak.setTextColor(0x8CFFFFFF);
        peak.setGravity(Gravity.CENTER);
        box.addView(peak);

        if (!d.topArtist.isEmpty() || !d.topSong.isEmpty()) {
            TextView top = new TextView(a);
            String s = "";
            if (!d.topArtist.isEmpty()) s = "最常听 · " + d.topArtist;
            if (!d.topSong.isEmpty()) s += (s.isEmpty() ? "" : "\n") + "单曲 · " + d.topSong;
            top.setText(s);
            top.setTextSize(13);
            top.setTextColor(0xF2FFF6EE);
            top.setGravity(Gravity.CENTER);
            top.setLineSpacing(Icons.dp(a, 4), 1f);
            top.setPadding(0, Icons.dp(a, 16), 0, 0);
            box.addView(top);
        }

        TextView line = new TextView(a);
        line.setText(d.line);
        line.setTextSize(11);
        line.setTextColor(0x80FFD9C2);
        line.setGravity(Gravity.CENTER);
        line.setPadding(0, Icons.dp(a, 14), 0, Icons.dp(a, 2));
        box.addView(line);

        GlassDialog.make(a)
                .icon("spark")
                .title("这一周")
                .content(box)
                .secondary("关闭", null)
                .primary("分享这张周报", dlg -> share(a, d))
                .show();
    }

    private static int wordOf(int hour) {
        if (hour < 4) return 0;
        if (hour < 6) return 1;
        if (hour < 8) return 2;
        if (hour < 10) return 3;
        if (hour < 12) return 4;
        if (hour < 14) return 5;
        if (hour < 17) return 6;
        if (hour < 19) return 7;
        if (hour < 22) return 8;
        return 9;
    }

    private static void share(Activity a, Data d) {
        String text = "这一周我在小灵 Pro 听了 " + d.songs + " 首歌，来自 " + d.artists + " 位歌手。"
                + (d.topArtist.isEmpty() ? "" : "最常听 " + d.topArtist + "。")
                + "最常在 " + String.format(java.util.Locale.US, "%02d:00", d.peakHour) + " 听歌。";
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(android.content.Intent.EXTRA_TEXT, text);
        try {
            a.startActivity(android.content.Intent.createChooser(i, "分享周报"));
        } catch (Exception ignored) {
        }
    }

    /** 24 根柱子的时段分布，峰值那根亮起来 */
    public static class HourBars extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int[] data = new int[24];
        private int peak = 0;

        public HourBars(Context c) {
            super(c);
        }

        public HourBars(Context c, android.util.AttributeSet a) {
            super(c, a);
        }

        public void setData(int[] d, int peakHour) {
            if (d != null && d.length >= 24) data = d;
            peak = peakHour;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int max = 1;
            for (int v : data) max = Math.max(max, v);
            float gap = Math.max(1.5f, w * 0.012f);
            float bw = (w - gap * 23) / 24f;
            for (int i = 0; i < 24; i++) {
                float bh = Math.max(h * 0.06f, h * 0.94f * data[i] / (float) max);
                float left = i * (bw + gap);
                r.set(left, h - bh, left + bw, h);
                boolean hot = i == peak;
                p.setColor(hot ? 0xFFFFC49B : 0x33FFFFFF);
                c.drawRoundRect(r, bw / 2, bw / 2, p);
            }
        }
    }
}
