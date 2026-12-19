package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 每日推荐：直接使用酷我音乐官方「每日最新单曲推荐」歌单（pid=1082685104）。
 * 当天缓存、次日自动换；官方歌单拉不到时退回酷我官方榜单，再退回热词搜索和本地音乐，
 * 保证任何网络状态下都尽量有歌可放。不再混入任何自研推荐算法或本地口味数据。
 */
public final class DailyRecommend {

    private static final String SP = "daily_rec";
    private static final String K_DATE = "date";
    private static final String K_LIST = "list";
    private static final String K_SALT = "salt";
    private static final String K_VER = "ver";
    /** 缓存版本：推荐源从自研混合改成酷我官方后 +1，旧版当天缓存立即作废 */
    private static final int CACHE_VER = 2;
    private static final int TARGET = 30;

    /** 酷我官方「每日最新单曲推荐」歌单（酷小编维护，每天更新） */
    private static final String OFFICIAL_PID = "1082685104";

    /** 原版酷我榜单（EnumC0412 f835 / kbangserver.kuwo.cn）：热歌榜 / 新歌榜 / 百度新歌 / 百度热歌 */
    private static final int[] BANGS = {16, 17, 20, 21};

    /** 官方榜单也拉不到时的兜底热词池，按天轮换 */
    private static final String[] POOL = {
            "热歌榜", "华语流行", "轻音乐", "国风", "经典老歌",
            "民谣", "日语", "纯音乐", "粤语", "治愈系", "摇滚", "R&B"
    };

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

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
        if (sp.getInt(K_VER, 0) != CACHE_VER) return new ArrayList<>();
        if (!today().equals(sp.getString(K_DATE, ""))) return new ArrayList<>();
        return decode(sp.getString(K_LIST, ""));
    }

    /** 清掉今天的缓存，下次进入重新拉官方每日推荐 */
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
                e.putInt(K_VER, CACHE_VER);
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

        // 1) 酷我官方「每日最新单曲推荐」：直接吃官方歌单数据
        for (String[] s : fromOfficialKuwo(seen, TARGET)) {
            if (out.size() >= TARGET) break;
            out.add(s);
        }

        // 2) 官方每日歌单挂了：退回酷我官方榜单（仍然是官方数据）
        int day = Integer.parseInt(today());
        SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
        int salt = sp.getInt(K_SALT, 0);
        Random rnd = new Random(day * 131L + salt * 17L);
        if (out.size() < TARGET) {
            for (String[] b : fromBang(day, salt, seen, TARGET - out.size())) out.add(b);
        }

        // 3) 榜单也拉不到：退回热词池搜索
        List<String> pool = new ArrayList<>();
        for (String p : POOL) pool.add(p);
        Collections.shuffle(pool, rnd);
        for (int i = 0; i < 4 && out.size() < TARGET; i++) {
            try {
                List<String[]> res = MusicApi.search(pool.get(i));
                Collections.shuffle(res, rnd);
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

    // ==================== 酷我官方每日推荐 ====================

    /**
     * 拉取酷我网页端「每日最新单曲推荐」歌单。
     * 官方接口需要两个东西：
     *  1) 先访问 www.kuwo.cn 首页拿一个 Hm_Iuvt_xxx cookie；
     *  2) Secret 请求头 = 用网页 JS 里同一套算法对 cookie 值算出的签名。
     * 这里完整复刻了那套算法（包括 JS 数字折叠时的浮点格式化），否则接口会回
     * "The request is illegal!"。
     */
    private static List<String[]> fromOfficialKuwo(Set<String> seen, int need) {
        List<String[]> out = new ArrayList<>();
        Response resp = null;
        try {
            String[] ck = kuwoCookie();
            if (ck == null) return out;
            String secret = kuwoSecret(ck[1], ck[0]);
            if (secret == null || secret.isEmpty()) return out;

            String url = "https://www.kuwo.cn/api/www/playlist/playListInfo?pid=" + OFFICIAL_PID
                    + "&pn=1&rn=" + Math.max(30, need)
                    + "&httpsStatus=1&reqId=" + UUID.randomUUID()
                    + "&plat=web_www&from=";
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", Src.UA)
                    .header("Secret", secret)
                    .header("Cookie", ck[0] + "=" + ck[1])
                    .header("Referer", "https://www.kuwo.cn/")
                    .header("Accept", "application/json, text/plain, */*")
                    .build();
            resp = HTTP.newCall(req).execute();
            if (!resp.isSuccessful()) return out;
            ResponseBody body = resp.body();
            String text = body == null ? "" : body.string();
            if (text.isEmpty()) return out;

            JSONObject j = new JSONObject(text);
            if (j.optInt("code") != 200) return out;
            JSONObject data = j.optJSONObject("data");
            JSONArray arr = data == null ? null : data.optJSONArray("musicList");
            if (arr == null) return out;
            for (int i = 0; i < arr.length() && out.size() < need; i++) {
                JSONObject m = arr.optJSONObject(i);
                if (m == null) continue;
                String rid = m.optString("rid").trim();
                String name = clean(m.optString("name"));
                String artist = clean(m.optString("artist"));
                if (rid.isEmpty() || name.isEmpty()) continue;
                if (!seen.add(rid)) continue;
                out.add(new String[]{rid, name, artist.isEmpty() ? "未知歌手" : artist});
            }
        } catch (Exception ignored) {
        } finally {
            if (resp != null) resp.close();
        }
        return out;
    }

    private static String[] kuwoCookie() {
        Response resp = null;
        try {
            Request req = new Request.Builder()
                    .url("https://www.kuwo.cn/")
                    .header("User-Agent", Src.UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .build();
            resp = HTTP.newCall(req).execute();
            if (!resp.isSuccessful()) return null;
            for (String sc : resp.headers("Set-Cookie")) {
                if (sc == null || !sc.startsWith("Hm_Iuvt_")) continue;
                int semi = sc.indexOf(';');
                String pair = semi > 0 ? sc.substring(0, semi) : sc;
                int eq = pair.indexOf('=');
                if (eq <= 0 || eq >= pair.length() - 1) continue;
                return new String[]{pair.substring(0, eq), pair.substring(eq + 1)};
            }
        } catch (Exception ignored) {
        } finally {
            if (resp != null) resp.close();
        }
        return null;
    }

    /** 与酷我网页 JS 完全一致的 Secret 签名函数（= f(cookieValue, cookieName)） */
    private static String kuwoSecret(String t, String e) {
        try {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < e.length(); i++) sb.append((int) e.charAt(i));
            String n = sb.toString();
            int o = n.length() / 5;
            StringBuilder rr = new StringBuilder();
            for (int k = 1; k <= 5; k++) {
                int idx = o * k;
                if (idx < n.length()) rr.append(n.charAt(idx));
            }
            long r = Long.parseLong(rr.toString());
            long c = (long) Math.ceil(e.length() / 2.0);
            long l = 2147483647L;
            if (r < 2) return null;

            long d = Math.round(1_000_000_000d * Math.random()) % 100_000_000L;
            n = n + d;
            while (n.length() > 10) {
                double a = jsParseInt(n.substring(0, 10));
                double b = jsParseInt(n.substring(10));
                n = jsNumStr(a + b);
            }
            long nn = (r * Long.parseLong(n) + c) % l;
            StringBuilder h = new StringBuilder();
            for (int i = 0; i < t.length(); i++) {
                int f = ((int) t.charAt(i)) ^ (int) Math.floor((double) nn / (double) l * 255.0);
                if (f < 16) h.append('0');
                h.append(Integer.toHexString(f));
                nn = (r * nn + c) % l;
            }
            String hx = Long.toHexString(d);
            while (hx.length() < 8) hx = "0" + hx;
            h.append(hx);
            return h.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** JS parseInt：只读前导数字；超过 15 位时按 double 取近似值 */
    private static double jsParseInt(String s) {
        int i = 0;
        int len = s.length();
        while (i < len && s.charAt(i) <= ' ') i++;
        int start = i;
        if (i < len && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
        int digits = i;
        while (i < len && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        if (i == digits) return Double.NaN;
        String num = s.substring(start, i);
        if (num.length() > 15) return Double.parseDouble(num);
        return Long.parseLong(num);
    }

    /** JS Number.toString：1e21 以下用普通数字，避免 Java 默认的 5.99101E7 这种写法 */
    private static String jsNumStr(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return String.valueOf(v);
        if (v == 0) return "0";
        String s = Double.toString(v);
        int ei = s.indexOf('E');
        if (ei >= 0) {
            int exp = Integer.parseInt(s.substring(ei + 1));
            if (exp >= -6 && exp < 21) {
                String plain = new BigDecimal(s).toPlainString();
                if (plain.endsWith(".0")) plain = plain.substring(0, plain.length() - 2);
                return plain;
            }
            String m = s.substring(0, ei);
            if (m.endsWith(".0")) m = m.substring(0, m.length() - 2);
            return m + "e" + (exp >= 0 ? "+" : "") + exp;
        }
        if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
        return s;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ").trim();
    }

    /** 从酷我官方榜单取歌：一条就是 rid/名/歌手，跟搜索出来的结构一致，直接能播 */
    private static List<String[]> fromBang(int day, int salt, Set<String> seen, int need) {
        List<String[]> out = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        for (int b : BANGS) ids.add(b);
        Random r = new Random(day * 977L + salt * 53L);
        Collections.shuffle(ids, r);
        int per = Math.max(6, need / Math.max(1, ids.size()) + 1);
        for (int id : ids) {
            if (out.size() >= need) break;
            try {
                String u = "http://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=0&rn=100"
                        + "&type=bang&data=content&id=" + id + "&pcmp4=1&isbang=1";
                JSONObject j = new JSONObject(Src.getSync(u));
                JSONArray arr = j.optJSONArray("musiclist");
                if (arr == null || arr.length() == 0) continue;
                int start = arr.length() > per ? r.nextInt(arr.length() - per) : 0;
                int got = 0;
                for (int i = start; i < arr.length() && got < per && out.size() < need; i++) {
                    JSONObject m = arr.optJSONObject(i);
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