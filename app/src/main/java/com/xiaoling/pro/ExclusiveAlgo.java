package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 小灵独家推荐算法 · 双螺旋 v3。
 *
 * 结构分四层：
 *
 *  1) 多路召回（recall）
 *     个人路：常听歌手 / 这个钟点常听的歌手 / 时段情绪词 / 天气情绪词
 *     大众路：热歌榜 / 飙升榜 / 新歌榜 / 抖音热歌 / 流行
 *     探索路：按天轮换一个你平时不会搜的领域
 *
 *  2) RRF 融合（Reciprocal Rank Fusion）
 *     每一路召回各自按名次折算成 (K+1)/(K+1+rank)，再乘该路权重累加。
 *     一首歌被两路同时命中就会叠两次分——多路一致才是真的对。
 *     个人侧总分归一到 0-100，大众侧归一到 0-100。
 *
 *  3) 特征精排
 *     收藏 +32、常听歌手最多 +22、这个钟点的歌手 +12、
 *     跳过一次 -18、听完一次 +7、听过 -16、刚听过的歌手冷却 -10、
 *     推过没点（曝光未点击）-8、反复跳过 3 次直接出池。
 *     最后按「个人 ratio / 大众 1-ratio」混合，叠一个 Gumbel 抖动避免每天都一样。
 *
 *  4) 多样性重排
 *     同一歌手最多 2 首、同歌名只留一版、相邻不同歌手、
 *     纯大众来源有上限、至少 2 首没听过的新歌手。
 */
public final class ExclusiveAlgo {

    private static final String SP = "algo_rec";
    private static final int TOP = 12;

    /** RRF 平滑常数：越小，靠前名次越值钱 */
    private static final int RRF_K = 12;

    /** 个人 / 大众各路的权重和，用来把累加分归一到 0-100 */
    // 归一化已改为按本次池内最高分动态计算，这两个常量只留作日志参考

    private ExclusiveAlgo() {
    }

    public static final class Result {
        public final List<String[]> songs = new ArrayList<>();
        public String reason = "";
    }

    public interface Callback {
        void onReady(Result r);
    }

    // ==================== 缓存读写 ====================

    /** 算法版本：打分逻辑一变就 +1，当天的旧缓存直接作废重算 */
    private static final int ALGO_VER = 4;

    public static Result cached(Context c) {
        SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        if (sp.getInt("ver", 0) != ALGO_VER) return null;
        if (!DailyRecommend.today().equals(sp.getString("date", ""))) return null;
        // 早上一点数据都没有时算的那批，等你听了几首就该作废——否则一天都停在大众榜上
        boolean wasCold = sp.getBoolean("cold", true);
        boolean nowCold = MusicStore.history(c).isEmpty() && MusicStore.favorites(c).isEmpty();
        if (wasCold && !nowCold) return null;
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
                SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
                sp.edit()
                        .putInt("ver", ALGO_VER)
                        .putBoolean("cold", MusicStore.history(ctx).isEmpty()
                                && MusicStore.favorites(ctx).isEmpty())
                        .putString("date", DailyRecommend.today())
                        .putString("list", sb.toString())
                        .putString("reason", r.reason)
                        .apply();
                rememberExposed(ctx, r.songs);
            }
            main.post(() -> cb.onReady(r));
        }).start();
    }

    /** 记下今天推了哪些歌，明天还看到就说明「曝光未点击」，下次降权 */
    private static void rememberExposed(Context ctx, List<String[]> songs) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            LinkedHashSet<String> rids = new LinkedHashSet<>();
            for (String[] s : songs) if (s[0] != null && !s[0].isEmpty()) rids.add(s[0]);

            StringBuilder sb = new StringBuilder();
            for (String line : sp.getString("exposed", "").split("\n")) {
                int p = line.lastIndexOf('|');
                if (p <= 0) continue;
                String rid = line.substring(0, p);
                long ts;
                try {
                    ts = Long.parseLong(line.substring(p + 1).trim());
                } catch (Exception e) {
                    continue;
                }
                if (now - ts > 3 * 86400_000L) continue;
                if (rids.contains(rid)) continue;   // 这次再推，用新时间覆盖
                sb.append(rid).append('|').append(ts).append('\n');
            }
            for (String r : rids) sb.append(r).append('|').append(now).append('\n');
            sp.edit().putString("exposed", sb.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** 最近 3 天推过的 rid */
    private static HashSet<String> readExposed(Context ctx) {
        HashSet<String> out = new HashSet<>();
        try {
            String old = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("exposed", "");
            long now = System.currentTimeMillis();
            for (String line : old.split("\n")) {
                int p = line.lastIndexOf('|');
                if (p <= 0) continue;
                try {
                    long ts = Long.parseLong(line.substring(p + 1).trim());
                    if (now - ts <= 3 * 86400_000L) out.add(line.substring(0, p));
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ==================== 主流程 ====================

    private static Result build(Context ctx, WeatherService.Info w) {
        Result out = new Result();

        // ---- 1. 口味画像：歌手权重（收藏 4、最近播放按 freshness 递减） ----
        Map<String, Integer> artistWeight = new HashMap<>();
        List<String[]> favs = MusicStore.favorites(ctx);
        List<String[]> hist = MusicStore.history(ctx);
        for (String[] s : favs) bump(artistWeight, s[2], 4);
        int rank = 0;
        for (String[] s : hist) {
            bump(artistWeight, s[2], Math.max(1, 4 - rank / 6));
            rank++;
        }

        // ---- 2. 场景：时段词 / 天气词 ----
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

        // ---- 3. 正负反馈 ----
        HashSet<String> heardRids = new HashSet<>();
        HashSet<String> heardNames = new HashSet<>();
        for (String[] s : hist) {
            heardRids.add(s[0]);
            if (s[1] != null) heardNames.add(s[1]);
        }
        HashSet<String> favRids = new HashSet<>();
        for (String[] s : favs) favRids.add(s[0]);

        Map<String, Integer> skips = PlayLog.skips(ctx);
        Map<String, Integer> fin = PlayLog.finishes(ctx);
        HashSet<String> exposed = readExposed(ctx);

        // 冷启动：一点数据都没有，先给个大众底子，但不至于全变热榜
        float ratio = getRatio(ctx);
        boolean coldStart = favs.isEmpty() && hist.isEmpty();
        if (coldStart) ratio = Math.min(ratio, 0.45f);

        // 最近 8 首听过的歌手冷却，避免刚听完又推同一批
        HashSet<String> coolDown = new HashSet<>();
        for (int i = 0; i < Math.min(8, hist.size()); i++) {
            String who = hist.get(i)[2];
            if (who != null && !who.isEmpty()) coolDown.add(who);
        }

        // 这个钟点常听的歌手：作息本身就是最准的口味
        String hourArtist = PlayLog.topArtist(ctx, hour);

        // 反复跳过 3 次以上：直接不进池
        HashSet<String> banned = new HashSet<>();
        for (Map.Entry<String, Integer> e : skips.entrySet()) {
            if (e.getValue() >= 3) banned.add(e.getKey());
        }

        // 单曲循环过的歌手：听完两次以上的歌，说明是真喜欢，权重再抬一次
        Map<String, String> ridSinger = new HashMap<>();
        for (String[] s : hist) if (s[2] != null && !s[2].isEmpty()) ridSinger.put(s[0], s[2]);
        for (String[] s : favs) if (s[2] != null && !s[2].isEmpty()) ridSinger.put(s[0], s[2]);
        for (Map.Entry<String, Integer> e : fin.entrySet()) {
            if (e.getValue() < 2) continue;
            String who = ridSinger.get(e.getKey());
            if (who != null) bump(artistWeight, who, Math.min(3, e.getValue()));
        }

        List<String> topArtists = new ArrayList<>();
        artistWeight.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(5)
                .forEach(e -> topArtists.add(e.getKey()));

        // 收藏里的歌手是最硬的信号，单独给一条召回
        HashSet<String> favArtists = new HashSet<>();
        for (String[] s : favs) if (s[2] != null && !s[2].isEmpty()) favArtists.add(s[2]);

        // ---- 4. 多路召回 + RRF ----
        LinkedHashMap<String, Candidate> pool = new LinkedHashMap<>();

        // 个人路：真正的口味来源，权重给足
        addRoute(pool, topArtists.isEmpty() ? new String[]{"华语 金曲"} : topArtists.toArray(new String[0]),
                14, 1.6, true);
        if (!favArtists.isEmpty()) {
            addRoute(pool, favArtists.toArray(new String[0]), 10, 1.8, true);
        }
        if (hourArtist != null && !hourArtist.isEmpty()
                && !topArtists.contains(hourArtist)) {
            addRoute(pool, new String[]{hourArtist}, 10, 1.25, true);
        }
        addRoute(pool, new String[]{timeKey}, 16, 1.0, true);
        if (!weatherKey.isEmpty()) {
            addRoute(pool, new String[]{weatherKey}, 10, 0.8, true);
        }

        // 大众路：留作参照系，不是主角。抖音热歌只在有数据时才掺一点
        addRoute(pool, new String[]{"热歌榜"}, 16, 0.85, false);
        addRoute(pool, new String[]{"飙升榜"}, 16, 0.75, false);
        addRoute(pool, new String[]{"新歌榜"}, 14, 0.55, false);
        addRoute(pool, new String[]{"流行 金曲"}, 14, 0.60, false);
        if (!coldStart) {
            addRoute(pool, new String[]{"抖音热歌"}, 10, 0.45, false);
        }

        // 探索路：按天轮换，独立加分
        String[] explore = {"爵士 女声", "城市 民谣", "电影 原声", "独立 摇滚", "粤语 老歌", "古典 轻音乐"};
        String exploreKey = explore[(int) (Long.parseLong(DailyRecommend.today()) % explore.length)];
        addExplore(pool, exploreKey, 10);

        // ---- 5. 精排 ----
        // 归一化按「本次池子里的最高分」算，而不是拍一个固定常数。
        // 之前固定除以 4.2 / 4.0，单路命中的歌只能拿到三十分，永远被多路命中的热榜压死，
        // 等于 ratio 形同虚设。改成动态归一后，两路都真的是 0-100，才有得比。
        double maxP = 1, maxU = 1;
        for (Candidate c : pool.values()) {
            if (banned.contains(c.song[0])) continue;
            if (c.personalRaw > maxP) maxP = c.personalRaw;
            if (c.publicRaw > maxU) maxU = c.publicRaw;
        }

        // 听过的歌：不是收藏就尽量别推。候选够多时直接出池，不够才留几个垫底
        int unheard = 0;
        for (Candidate c : pool.values()) {
            if (banned.contains(c.song[0])) continue;
            if (!heardRids.contains(c.song[0]) || favRids.contains(c.song[0])) unheard++;
        }
        boolean dropHeard = unheard >= TOP * 2;

        long seed = Long.parseLong(DailyRecommend.today());
        Random rnd = new Random(seed);
        List<Candidate> all = new ArrayList<>();
        for (Candidate c : pool.values()) {
            if (banned.contains(c.song[0])) continue;

            String rid = c.song[0];
            boolean isFav = favRids.contains(rid);

            if (dropHeard && !isFav && heardRids.contains(rid)) continue;

            double personal = 100.0 * c.personalRaw / maxP;
            if (isFav) personal += 32;
            int awv = aw(c.song, artistWeight);
            if (awv > 0) personal += Math.min(22, awv * 5);
            if (hourArtist != null && !hourArtist.isEmpty() && hourArtist.equals(c.song[2])) {
                personal += 12;
            }

            Integer sk = skips.get(rid);
            if (sk != null) personal -= sk * 18;
            Integer fi = fin.get(rid);
            if (fi != null) personal += Math.min(18, fi * 7);

            if (heardRids.contains(rid)) personal -= 16;
            else if (heardNames.contains(c.song[1])) personal -= 6;
            else personal += 4;   // 没听过的同歌手歌，比听过的高一线

            if (!isFav && coolDown.contains(c.song[2])) personal -= 10;
            if (!isFav && exposed.contains(rid) && !fin.containsKey(rid)) personal -= 8;

            if (personal < 0) personal = 0;
            if (personal > 100) personal = 100;

            double pub = 100.0 * c.publicRaw / maxU;
            if (pub < 0) pub = 0;
            if (pub > 100) pub = 100;

            // Gumbel 抖动：比均匀随机更「会探索」，又不至于把好歌压没
            double g = -Math.log(-Math.log(0.001 + 0.998 * rnd.nextDouble())) * 2.0;
            c.finalScore = personal * ratio + pub * (1 - ratio) + c.explore * 6.0 + g;
            all.add(c);
        }
        all.sort((a, b) -> Double.compare(b.finalScore, a.finalScore));

        // ---- 6. 多样性重排 ----
        List<String[]> picked = new ArrayList<>();
        HashMap<String, Integer> perSinger = new HashMap<>();
        HashSet<String> taken = new HashSet<>();
        HashSet<String> usedName = new HashSet<>();
        String prevSinger = "";
        int purePublicCount = 0;
        int maxPurePublic = Math.max(3, Math.round(TOP * (1 - ratio)));

        for (int pass = 0; pass < 2 && picked.size() < TOP; pass++) {
            boolean strict = pass == 0;
            for (Candidate c : all) {
                if (picked.size() >= TOP) break;
                String rid = c.song[0];
                if (taken.contains(rid)) continue;

                String nm = c.song[1] == null ? "" : c.song[1].trim();
                if (!nm.isEmpty() && usedName.contains(nm)) continue;   // 同名翻唱只留一版

                String who = c.song[2] == null ? "" : c.song[2];
                if (!who.isEmpty() && perSinger.getOrDefault(who, 0) >= 2) continue;
                if (strict && !who.isEmpty() && who.equals(prevSinger)) continue;

                // 纯靠大众榜进来的，先限个量，把位置让给带个人理由的歌
                boolean purePublic = c.personalHits == 0 && c.publicHits > 0;
                if (strict && purePublic && purePublicCount >= maxPurePublic) continue;

                taken.add(rid);
                if (!nm.isEmpty()) usedName.add(nm);
                perSinger.merge(who, 1, Integer::sum);
                picked.add(c.song);
                prevSinger = who;
                if (purePublic) purePublicCount++;
            }
        }

        // ---- 7. 探索槽：至少 2 首你没听过的歌手 ----
        HashSet<String> knownSingers = new HashSet<>();
        for (String[] s : favs) if (s[2] != null) knownSingers.add(s[2]);
        for (String[] s : hist) if (s[2] != null) knownSingers.add(s[2]);
        int fresh = 0;
        for (String[] s : picked) if (!knownSingers.contains(s[2])) fresh++;
        boolean canTellFresh = !knownSingers.isEmpty();
        if (canTellFresh && fresh < 2) {
            for (Candidate c : all) {
                if (fresh >= 2 || picked.size() >= TOP + 2) break;
                if (taken.contains(c.song[0])) continue;
                if (knownSingers.contains(c.song[2])) continue;
                taken.add(c.song[0]);
                picked.add(c.song);
                fresh++;
            }
        }

        out.songs.addAll(picked);

        // ---- 8. 把理由写清楚 ----
        StringBuilder why = new StringBuilder();
        if (!topArtists.isEmpty()) {
            why.append(join(topArtists.subList(0, Math.min(3, topArtists.size()))))
                    .append(" 这一路的歌为主");
        } else if (coldStart) {
            why.append("先按大众口味打底，听几首就会越来越像你");
        } else {
            why.append("按你最近听的推");
        }
        why.append(" · ").append(timeWhy);
        if (!topArtists.isEmpty()) {
            why.append(" · 口味 ").append(Math.round(ratio * 100)).append("% 榜单 ")
                    .append(100 - Math.round(ratio * 100)).append("%");
        }
        if (canTellFresh && fresh > 0) why.append(" · 其中 ").append(fresh).append(" 位是新面孔");
        if (!banned.isEmpty()) why.append(" · 已避开你跳过的 ").append(banned.size()).append(" 首");
        out.reason = why.toString();
        return out;
    }

    // ==================== 召回 ====================

    /**
     * 加一条召回路径。同一路里每个关键词各自按名次算 RRF 分：
     *   rank 0 → 1.0，rank 1 → 0.93，rank 9 → 0.55，rank 17 → 0.42
     * 分数乘权重累加到候选上。
     */
    private static void addRoute(LinkedHashMap<String, Candidate> pool, String[] keywords,
                                 int limitEach, double weight, boolean personal) {
        for (String kw : keywords) {
            try {
                List<String[]> r = MusicApi.search(kw);
                int idx = 0;
                for (String[] s : r) {
                    if (idx >= limitEach) break;
                    double norm = (RRF_K + 1.0) / (RRF_K + 1.0 + idx);
                    idx++;
                    Candidate c = pool.get(s[0]);
                    if (c == null) {
                        c = new Candidate(s);
                        pool.put(s[0], c);
                    }
                    if (personal) {
                        c.personalRaw += weight * norm;
                        c.personalHits++;
                    } else {
                        c.publicRaw += weight * norm;
                        c.publicHits++;
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** 探索路：只记为 0-1 的探索分，最后单独加一点 */
    private static void addExplore(LinkedHashMap<String, Candidate> pool, String keyword, int limit) {
        try {
            List<String[]> r = MusicApi.search(keyword);
            int idx = 0;
            for (String[] s : r) {
                if (idx >= limit) break;
                double norm = (RRF_K + 1.0) / (RRF_K + 1.0 + idx);
                idx++;
                Candidate c = pool.get(s[0]);
                if (c == null) {
                    c = new Candidate(s);
                    pool.put(s[0], c);
                }
                if (norm > c.explore) c.explore = norm;
            }
        } catch (Exception ignored) {
        }
    }

    private static final class Candidate {
        final String[] song;
        double personalRaw = 0;   // 个人路 RRF 累加
        double publicRaw = 0;     // 大众路 RRF 累加
        double explore = 0;       // 探索路 0..1
        int personalHits = 0;
        int publicHits = 0;
        double finalScore = 0;

        Candidate(String[] song) {
            this.song = song;
        }
    }

    // ==================== 配置 ====================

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

    /** 只清今天的推荐结果，保留 exposed（曝光记录），否则「换一批」会把负反馈一起抹掉 */
    public static void clearCache(Context c) {
        c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .remove("date").remove("list").remove("reason").apply();
    }

    // ==================== 小工具 ====================

    private static int aw(String[] song, Map<String, Integer> artistWeight) {
        Integer v = artistWeight.get(song[2]);
        return v == null ? 0 : v;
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