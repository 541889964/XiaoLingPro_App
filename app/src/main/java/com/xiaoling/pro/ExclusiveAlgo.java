package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 小灵独家推荐算法。
 *
 * 和「每日推荐」不同：每日推荐是大众口味的日更榜单，这个只看你自己——
 *   · 口味画像：收藏 + 最近播放里出现最多的歌手，权重最高
 *   · 场景：按当前时段（早/午/晚/深夜）换情绪关键词
 *   · 天气：下雨推治愈、热天推清爽、冷天推温暖
 *   · 去重与新鲜度：听过的降权，避免老是那几首
 * 打完分从候选里取前 N，并把推荐理由回传给界面。
 */
public final class ExclusiveAlgo {

    private static final String SP = "algo_rec";
    private static final int TOP = 12;

    private ExclusiveAlgo() {
    }

    public static final class Result {
        public final List<String[]> songs = new ArrayList<>();
        public String reason = "";
    }

    public interface Callback {
        void onReady(Result r);
    }

    public static Result cached(Context c) {
        SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        if (!DailyRecommend.today().equals(sp.getString("date", ""))) return null;
        Result r = new Result();
        String raw = sp.getString("list", "");
        if (raw == null || raw.isEmpty()) return null;
        for (String line : raw.split("\n")) {
            String[] f = line.split("\u0001");
            if (f.length >= 3) r.songs.add(new String[]{f[0], f[1], f[2]});
        }
        r.reason = sp.getString("reason", "");
        return r.songs.isEmpty() ? null : r;
    }

    public static void ensure(final Context ctx, final WeatherService.Info weather, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        Result c = cached(ctx);
        if (c != null) {
            main.post(() -> cb.onReady(c));
            return;
        }
        new Thread(() -> {
            Result r = build(ctx, weather);
            if (!r.songs.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (String[] s : r.songs) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(s[0]).append('\u0001').append(s[1]).append('\u0001').append(s[2]);
                }
                ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                        .putString("date", DailyRecommend.today())
                        .putString("list", sb.toString())
                        .putString("reason", r.reason)
                        .apply();
            }
            main.post(() -> cb.onReady(r));
        }).start();
    }

    private static Result build(Context ctx, WeatherService.Info w) {
        Result out = new Result();

        // ---- 1. 口味画像：歌手权重 ----
        Map<String, Integer> artistWeight = new HashMap<>();
        List<String[]> favs = MusicStore.favorites(ctx);
        List<String[]> hist = MusicStore.history(ctx);
        for (String[] s : favs) bump(artistWeight, s[2], 4);
        int rank = 0;
        for (String[] s : hist) {
            bump(artistWeight, s[2], Math.max(1, 4 - rank / 6));
            rank++;
        }

        // ---- 2. 场景关键词 ----
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String timeKey;
        String timeWhy;
        if (hour < 6) {
            timeKey = "安静 钢琴";
            timeWhy = "这个点适合安静一点的";
        } else if (hour < 11) {
            timeKey = "轻快 通勤";
            timeWhy = "早上来点轻快的";
        } else if (hour < 14) {
            timeKey = "午休 轻音乐";
            timeWhy = "中午适合松弛一点";
        } else if (hour < 19) {
            timeKey = "流行 热歌";
            timeWhy = "下午提提神";
        } else if (hour < 23) {
            timeKey = "华语 抒情";
            timeWhy = "晚上适合抒情的";
        } else {
            timeKey = "深夜 助眠";
            timeWhy = "深夜放点安静的";
        }

        String weatherKey = "";
        if (w != null) {
            if ("雨天".equals(w.scene())) {
                weatherKey = "治愈 雨";
                timeWhy += "，外面有雨";
            } else if ("炎热".equals(w.scene())) {
                weatherKey = "清爽 夏日";
                timeWhy += "，天热来点清爽的";
            } else if ("寒冷".equals(w.scene())) {
                weatherKey = "温暖 民谣";
                timeWhy += "，天冷听点暖的";
            }
        }

        // ---- 3. 双通道候选：个人池 + 大众池 ----
        float ratio = getRatio(ctx);              // 个人占比
        HashSet<String> heard = new HashSet<>();
        for (String[] s : hist) heard.add(s[1]);
        HashSet<String> favRids = new HashSet<>();
        for (String[] s : favs) favRids.add(s[0]);

        List<String> topArtists = new ArrayList<>();
        artistWeight.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(3)
                .forEach(e -> topArtists.add(e.getKey()));

        java.util.LinkedHashMap<String, Candidate> merged = new java.util.LinkedHashMap<>();

        // 个人通道：常听歌手 + 时段/天气情绪
        addChannel(merged, topArtists.isEmpty() ? new String[]{"华语"} : topArtists.toArray(new String[0]), 12, true);
        addChannel(merged, new String[]{timeKey}, 18, true);
        if (!weatherKey.isEmpty()) addChannel(merged, new String[]{weatherKey}, 14, true);

        // 大众通道：三大榜 + 大众热词
        addChannel(merged, new String[]{"热歌榜", "飙升榜", "新歌榜"}, 18, false);
        addChannel(merged, new String[]{"抖音热歌", "流行"}, 14, false);

        long seed = Long.parseLong(DailyRecommend.today());
        Random rnd = new Random(seed);

        List<Candidate> all = new ArrayList<>(merged.values());
        for (Candidate c : all) {
            double personal = c.personal;
            if (favRids.contains(c.song[0])) personal += 35;
            if (aw(c.song, artistWeight) > 0) personal += Math.min(30, aw(c.song, artistWeight) * 6);
            if (heard.contains(c.song[1])) personal -= 25;      // 听过的降权，保证新鲜
            if (personal < 0) personal = 0;
            if (personal > 100) personal = 100;

            double pub = c.publicScore;
            if (pub < 0) pub = 0;
            if (pub > 100) pub = 100;

            // 双螺旋：个人与大众按比例交织，各自归一后相加
            c.finalScore = personal * ratio + pub * (1 - ratio) + rnd.nextDouble() * 4.5;
        }
        all.sort((a, b) -> Double.compare(b.finalScore, a.finalScore));

        for (Candidate c : all) {
            if (out.songs.size() >= TOP) break;
            out.songs.add(c.song);
        }

        StringBuilder why = new StringBuilder();
        why.append("双螺旋：个人口味 ").append(Math.round(ratio * 100)).append("% + 大众热度 ")
                .append(100 - Math.round(ratio * 100)).append("%");
        if (!topArtists.isEmpty()) why.append(" · 常听 ").append(join(topArtists));
        why.append(" · ").append(timeWhy);
        why.append(" · 候选 ").append(merged.size()).append(" 首");
        out.reason = why.toString();
        return out;
    }

    private static int aw(String[] song, Map<String, Integer> artistWeight) {
        Integer v = artistWeight.get(song[2]);
        return v == null ? 0 : v;
    }

    /** 往合并池里加一批歌：personal=true 计入个人通道，否则计入大众通道 */
    private static void addChannel(java.util.LinkedHashMap<String, Candidate> out,
                                   String[] keywords, int limitEach, boolean personal) {
        int rank = 0;
        for (String kw : keywords) {
            try {
                List<String[]> r = MusicApi.search(kw);
                int n = 0;
                for (String[] s : r) {
                    if (n >= limitEach) break;
                    n++;
                    rank++;
                    Candidate c = out.get(s[0]);
                    if (c == null) {
                        c = new Candidate(s);
                        out.put(s[0], c);
                    }
                    double score = Math.max(10, 100 - rank * 1.6);
                    if (personal) {
                        c.personal = Math.max(c.personal, score);
                    } else {
                        c.publicScore = Math.max(c.publicScore, score);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static final class Candidate {
        final String[] song;
        double personal = 0;
        double publicScore = 0;
        double finalScore = 0;

        Candidate(String[] song) {
            this.song = song;
        }
    }

    // ---- 比例配置 ----
    private static final String CFG = "algo_cfg";

    public static float getRatio(Context c) {
        float v = c.getSharedPreferences(CFG, Context.MODE_PRIVATE).getFloat("ratio", 0.6f);
        return Math.max(0.2f, Math.min(0.9f, v));
    }

    public static void setRatio(Context c, float v) {
        c.getSharedPreferences(CFG, Context.MODE_PRIVATE).edit()
                .putFloat("ratio", Math.max(0.2f, Math.min(0.9f, v))).apply();
        clearCache(c);
    }

    public static void clearCache(Context c) {
        c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().clear().apply();
    }

    private static void bump(Map<String, Integer> m, String k, int add) {
        if (k == null || k.trim().isEmpty() || "本地".equals(k)) return;
        Integer v = m.get(k);
        m.put(k, v == null ? add : v + add);
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    /** 给界面用的简短统计：收藏数 / 听过的歌手数 */
    public static String profileLine(Context c) {
        int f = MusicStore.favorites(c).size();
        int h = MusicStore.history(c).size();
        return String.format(Locale.CHINA, "收藏 %d · 最近听了 %d 首", f, h);
    }
}