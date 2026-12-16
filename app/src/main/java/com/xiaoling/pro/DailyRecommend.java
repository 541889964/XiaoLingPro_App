package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 每日推荐：按日期种子选一批歌，当天缓存、次日自动换。
 * 选源优先级：收藏 → 最近常听 → 热词池轮换；联网失败时退回本地下载目录，保证每天都有东西可放。
 */
public final class DailyRecommend {

    private static final String SP = "daily_rec";
    private static final String K_DATE = "date";
    private static final String K_LIST = "list";
    private static final String K_SALT = "salt";
    private static final int TARGET = 30;

    /** 原版酷我榜单（EnumC0412 f835 / kbangserver.kuwo.cn）：热歌榜 / 新歌榜 / 百度新歌 / 百度热歌 */
    private static final int[] BANGS = {16, 17, 20, 21};

    /** 热词池：榜单拉不到时兜底，按天轮换 */
    private static final String[] POOL = {
            "热歌榜", "华语流行", "轻音乐", "国风", "经典老歌",
            "民谣", "日语", "纯音乐", "粤语", "治愈系", "摇滚", "R&B"
    };

    private DailyRecommend() {
    }

    public static String today() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }

    public static String todayLabel() {
        return new SimpleDateFormat("M 月 d 日", Locale.CHINA).format(new Date());
    }

    /** 同步取当天列表（只读缓存，不联网；没有就返回空） */
    public static List<String[]> cached(Context c) {
        SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        if (!today().equals(sp.getString(K_DATE, ""))) return new ArrayList<>();
        // 冷启动时排的列表不能一直用到晚上：一旦有了听歌记录就作废重排
        boolean wasCold = sp.getBoolean("cold", true);
        boolean nowCold = MusicStore.history(c).isEmpty() && MusicStore.favorites(c).isEmpty();
        if (wasCold && !nowCold) return new ArrayList<>();
        return decode(sp.getString(K_LIST, ""));
    }

    /** 清掉今天的缓存，「换一批」用 */
    public static void clearToday(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        sp.edit().remove(K_DATE).remove(K_LIST)
                .putInt(K_SALT, sp.getInt(K_SALT, 0) + 1).apply();
    }

    /** 异步确保当天列表已生成，回调在主线程 */
    public static void ensure(final Context ctx, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        List<String[]> c = cached(ctx);
        if (!c.isEmpty()) {
            main.post(() -> cb.onReady(c));
            return;
        }
        new Thread(() -> {
            List<String[]> list = build(ctx);
            if (!list.isEmpty()) {
                SharedPreferences.Editor e = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit();
                e.putBoolean("cold", MusicStore.history(ctx).isEmpty()
                        && MusicStore.favorites(ctx).isEmpty());
                e.putString(K_DATE, today());
                e.putString(K_LIST, encode(list));
                e.apply();
            }
            main.post(() -> cb.onReady(list));
        }).start();
    }

    /** 直接播放当天全部（缓存优先，缓存空就现场拉） */
    public static void playAll(final Context ctx, final Runnable onEmpty) {
        List<String[]> c = cached(ctx);
        if (!c.isEmpty()) {
            play(ctx, c);
            return;
        }
        ensure(ctx, list -> {
            if (list.isEmpty()) {
                if (onEmpty != null) onEmpty.run();
            } else {
                play(ctx, list);
            }
        });
    }

    public static void play(Context ctx, List<String[]> list) {
        if (list == null || list.isEmpty()) return;
        ArrayList<String> queue = new ArrayList<>();
        for (String[] s : list) queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
        Intent i = new Intent(ctx, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", 0);
        ctx.startService(i);
    }

    private static List<String[]> build(Context ctx) {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<String[]> out = new ArrayList<>();

        // 1) 收藏的歌直接进推荐（最多 8 首），主人喜欢的先上
        for (String[] s : MusicStore.favorites(ctx)) {
            if (out.size() >= 8) break;
            if (seen.add(s[0])) out.add(s);
        }

        // 2) 最近常听（最多 6 首）
        int added = 0;
        for (String[] s : MusicStore.history(ctx)) {
            if (added >= 6) break;
            if (seen.add(s[0])) {
                out.add(s);
                added++;
            }
        }

        // 3) 酷我官方榜单：接口每天给的就是当天的真实榜单，推荐 30 首随它变
        int day = Integer.parseInt(today());
        android.content.SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
        int salt = sp.getInt(K_SALT, 0);
        Random rnd = new Random(day * 131L + salt * 17L);
        if (out.size() < TARGET) {
            for (String[] b : fromBang(day, salt, seen, TARGET - out.size())) out.add(b);
        }

        // 3b) 榜单也拉不到：退回热词池搜索
        List<String> pool = new ArrayList<>();
        for (String p : POOL) pool.add(p);
        java.util.Collections.shuffle(pool, rnd);
        for (int i = 0; i < 4 && out.size() < TARGET; i++) {
            try {
                List<String[]> res = MusicApi.search(pool.get(i));
                java.util.Collections.shuffle(res, rnd);
                for (String[] s : res) {
                    if (out.size() >= TARGET) break;
                    if (seen.add(s[0])) out.add(s);
                }
            } catch (Exception ignored) {
            }
        }

        // 4) 联网全挂：退回本地下载目录，至少能听
        if (out.isEmpty()) {
            for (String[] s : LocalMusic.scan(ctx)) {
                if (seen.add(s[0])) out.add(s);
                if (out.size() >= TARGET) break;
            }
        }
        return out;
    }

    /** 从酷我榜单取歌：一条就是 rid/名/歌手，跟搜索出来的结构一致，直接能播 */
    private static List<String[]> fromBang(int day, int salt, java.util.Set<String> seen, int need) {
        List<String[]> out = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        for (int b : BANGS) ids.add(b);
        Random r = new Random(day * 977L + salt * 53L);
        java.util.Collections.shuffle(ids, r);
        int per = Math.max(6, need / Math.max(1, ids.size()) + 1);
        for (int id : ids) {
            if (out.size() >= need) break;
            try {
                String u = "http://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=0&rn=100"
                        + "&type=bang&data=content&id=" + id + "&pcmp4=1&isbang=1";
                org.json.JSONObject j = new org.json.JSONObject(Src.getSync(u));
                org.json.JSONArray arr = j.optJSONArray("musiclist");
                if (arr == null || arr.length() == 0) continue;
                int start = arr.length() > per ? r.nextInt(arr.length() - per) : 0;
                int got = 0;
                for (int i = start; i < arr.length() && got < per && out.size() < need; i++) {
                    org.json.JSONObject m = arr.optJSONObject(i);
                    if (m == null) continue;
                    String rid = m.optString("id");
                    String nm = m.optString("name");
                    String ar = m.optString("artist");
                    if (rid.isEmpty() || nm.isEmpty()) continue;
                    if (!seen.add(rid)) continue;
                    out.add(new String[]{rid, nm, ar.isEmpty() ? "未知歌手" : ar});
                    got++;
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static String encode(List<String[]> list) {
        StringBuilder sb = new StringBuilder();
        for (String[] s : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s[0]).append('\u0001').append(s[1]).append('\u0001').append(s[2]);
        }
        return sb.toString();
    }

    private static List<String[]> decode(String raw) {
        List<String[]> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String[] f = line.split("\u0001");
            if (f.length >= 3) out.add(new String[]{f[0], f[1], f[2]});
        }
        return out;
    }

    public interface Callback {
        void onReady(List<String[]> list);
    }
}