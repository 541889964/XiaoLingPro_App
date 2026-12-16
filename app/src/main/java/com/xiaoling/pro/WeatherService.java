package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 天气 + 穿衣建议。
 * 定位走 ip-api（免 key），天气走 open-meteo（免 key），
 * 结果缓存 30 分钟，失败了就用上一次的，不让首页空着。
 */
public final class WeatherService {

    private static final String SP = "weather_cache";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    private WeatherService() {
    }

    /** 天气快照 */
    public static final class Info {
        public String city = "本地";
        public double temp;
        public double feels;
        public double tempMax;
        public double tempMin;
        public int humidity;
        public double wind;
        public int rainProb;
        public int code;
        public String text = "—";
        public double uv;
        public String sunrise = "";
        public String sunset = "";
        public long updatedAt = 0;

        /** 未来三天：label / 文本 / code / 最高 / 最低 / 降水概率 */
        public final java.util.List<Day> days = new java.util.ArrayList<>();

        public static final class Day {
            public String label = "";
            public String text = "";
            public int code;
            public double max;
            public double min;
            public int rain;
        }

        /** 一句话穿衣建议：按体感温度分档，再叠降雨和大风 */
        public String clothing() {
            double t = feels == 0 ? temp : feels;
            String base;
            if (t >= 32) base = "短袖短裤，尽量选浅色透气面料，记得防晒";
            else if (t >= 28) base = "短袖 T 恤 + 薄长裤，随身带瓶水";
            else if (t >= 24) base = "短袖或薄衬衫就够，早晚可以加件薄外套";
            else if (t >= 20) base = "长袖衬衫 / 卫衣，怕冷加一件薄外套";
            else if (t >= 16) base = "卫衣 + 长裤，或者薄毛衣配外套";
            else if (t >= 12) base = "夹克或薄大衣，里面一件针织衫";
            else if (t >= 8) base = "厚外套 + 毛衣，围巾可以安排了";
            else if (t >= 3) base = "羽绒服 / 厚棉服，帽子手套别省";
            else base = "最厚的羽绒服，能不出门就别硬扛";

            StringBuilder sb = new StringBuilder(base);
            if (rainProb >= 60) sb.append("；有雨，带伞、鞋别选帆布");
            else if (rainProb >= 30) sb.append("；可能有阵雨，包里放把折叠伞");
            if (wind >= 30) sb.append("；风大，外套选防风款");
            if (tempMax - tempMin >= 10) sb.append("；昼夜温差大，穿脱方便最重要");
            return sb.toString();
        }

        /** 给算法用的场景标签 */
        public String scene() {
            if (rainProb >= 60 || code >= 51) return "雨天";
            if (temp >= 30) return "炎热";
            if (temp <= 8) return "寒冷";
            if (code == 0 || code == 1) return "晴天";
            return "多云";
        }
    }

    public interface Callback {
        void onReady(Info info);
    }

    /** 先给缓存（可能为 null），再去拉最新 */
    public static Info cached(Context c) {
        SharedPreferences sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        String raw = sp.getString("json", "");
        if (raw.isEmpty()) return null;
        if (System.currentTimeMillis() - sp.getLong("ts", 0) > 6 * 3600_000L) return null;
        return parse(raw);
    }

    public static void load(final Context ctx, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Info info = fetch(ctx);
            if (info == null) info = cached(ctx);
            final Info out = info;
            main.post(() -> cb.onReady(out));
        }).start();
    }

    private static Info fetch(Context ctx) {
        try {
            double lat = 28.55, lon = 112.35;
            String city = "益阳";
            try {
                String ip = get("http://ip-api.com/json/?lang=zh-CN&fields=status,city,lat,lon");
                JSONObject o = new JSONObject(ip);
                if ("success".equals(o.optString("status"))) {
                    lat = o.optDouble("lat", lat);
                    lon = o.optDouble("lon", lon);
                    String c = o.optString("city", "");
                    if (!c.isEmpty()) city = c;
                }
            } catch (Exception ignored) {
            }

            String url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat
                    + "&longitude=" + lon
                    + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m"
                    + "&daily=weather_code,temperature_2m_max,temperature_2m_min,"
                    + "precipitation_probability_max,uv_index_max,sunrise,sunset"
                    + "&timezone=auto&forecast_days=4";
            JSONObject o = new JSONObject(get(url));
            JSONObject cur = o.optJSONObject("current");
            if (cur == null) return null;

            Info info = new Info();
            info.city = city;
            info.temp = cur.optDouble("temperature_2m", 0);
            info.feels = cur.optDouble("apparent_temperature", info.temp);
            info.humidity = cur.optInt("relative_humidity_2m", 0);
            info.wind = cur.optDouble("wind_speed_10m", 0);
            info.code = cur.optInt("weather_code", 0);
            info.text = describe(info.code);

            info.updatedAt = System.currentTimeMillis();

            JSONObject daily = o.optJSONObject("daily");
            if (daily != null) {
                info.tempMax = first(daily.optJSONArray("temperature_2m_max"), info.temp);
                info.tempMin = first(daily.optJSONArray("temperature_2m_min"), info.temp);
                info.rainProb = (int) first(daily.optJSONArray("precipitation_probability_max"), 0);
                info.uv = first(daily.optJSONArray("uv_index_max"), 0);
                info.sunrise = clock(firstStr(daily.optJSONArray("sunrise")));
                info.sunset = clock(firstStr(daily.optJSONArray("sunset")));

                // 今天之后的 3 天（第 0 天就是今天，已用在主区）
                for (int i = 1; i <= 3; i++) {
                    double mx = num(daily.optJSONArray("temperature_2m_max"), i);
                    double mn = num(daily.optJSONArray("temperature_2m_min"), i);
                    if (mx == Double.MIN_VALUE) break;
                    Info.Day d = new Info.Day();
                    d.label = i == 1 ? "明天" : i == 2 ? "后天" : "第 " + (i + 1) + " 天";
                    d.code = (int) num(daily.optJSONArray("weather_code"), i);
                    d.text = describe(d.code);
                    d.max = mx;
                    d.min = mn;
                    d.rain = (int) num(daily.optJSONArray("precipitation_probability_max"), i);
                    info.days.add(d);
                }
            }

            SharedPreferences.Editor e = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit();
            e.putString("json", toJson(info));
            e.putLong("ts", System.currentTimeMillis());
            e.apply();
            return info;
        } catch (Exception e) {
            return null;
        }
    }

    private static double first(org.json.JSONArray a, double def) {
        if (a == null || a.length() == 0) return def;
        return a.optDouble(0, def);
    }

    /** 取数组第 i 个；缺失返回 MIN_VALUE 当哨兵 */
    private static double num(org.json.JSONArray a, int i) {
        if (a == null || i < 0 || i >= a.length()) return Double.MIN_VALUE;
        return a.optDouble(i, Double.MIN_VALUE);
    }

    private static String firstStr(org.json.JSONArray a) {
        if (a == null || a.length() == 0) return "";
        return a.optString(0, "");
    }

    /** "2026-12-16T06:58" → "06:58" */
    private static String clock(String iso) {
        if (iso == null) return "";
        int p = iso.indexOf('T');
        if (p < 0 || p + 6 > iso.length()) return "";
        return iso.substring(p + 1, p + 6);
    }

    private static String describe(int code) {
        if (code == 0) return "晴";
        if (code == 1) return "晴间多云";
        if (code == 2) return "多云";
        if (code == 3) return "阴";
        if (code == 45 || code == 48) return "有雾";
        if (code >= 51 && code <= 57) return "毛毛雨";
        if (code >= 61 && code <= 67) return "下雨";
        if (code >= 71 && code <= 77) return "下雪";
        if (code >= 80 && code <= 82) return "阵雨";
        if (code >= 85 && code <= 86) return "阵雪";
        if (code >= 95) return "雷雨";
        return "多云";
    }

    private static String get(String url) throws Exception {
        Request req = new Request.Builder().url(url)
                .header("User-Agent", MusicApi.UA)
                .build();
        Response r = HTTP.newCall(req).execute();
        try {
            if (!r.isSuccessful() || r.body() == null) throw new Exception("HTTP " + r.code());
            return r.body().string();
        } finally {
            r.close();
        }
    }

    private static String toJson(Info i) {
        try {
            JSONObject o = new JSONObject();
            o.put("city", i.city);
            o.put("temp", i.temp);
            o.put("feels", i.feels);
            o.put("max", i.tempMax);
            o.put("min", i.tempMin);
            o.put("hum", i.humidity);
            o.put("wind", i.wind);
            o.put("rain", i.rainProb);
            o.put("code", i.code);
            o.put("text", i.text);
            o.put("uv", i.uv);
            o.put("sunrise", i.sunrise);
            o.put("sunset", i.sunset);
            o.put("ts", i.updatedAt);
            org.json.JSONArray arr = new org.json.JSONArray();
            for (Info.Day d : i.days) {
                JSONObject x = new JSONObject();
                x.put("l", d.label);
                x.put("t", d.text);
                x.put("c", d.code);
                x.put("mx", d.max);
                x.put("mn", d.min);
                x.put("r", d.rain);
                arr.put(x);
            }
            o.put("days", arr);
            return o.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static Info parse(String raw) {
        try {
            JSONObject o = new JSONObject(raw);
            Info i = new Info();
            i.city = o.optString("city", "本地");
            i.temp = o.optDouble("temp", 0);
            i.feels = o.optDouble("feels", i.temp);
            i.tempMax = o.optDouble("max", i.temp);
            i.tempMin = o.optDouble("min", i.temp);
            i.humidity = o.optInt("hum", 0);
            i.wind = o.optDouble("wind", 0);
            i.rainProb = o.optInt("rain", 0);
            i.code = o.optInt("code", 0);
            i.text = o.optString("text", describe(i.code));
            i.uv = o.optDouble("uv", 0);
            i.sunrise = o.optString("sunrise", "");
            i.sunset = o.optString("sunset", "");
            i.updatedAt = o.optLong("ts", 0);
            org.json.JSONArray arr = o.optJSONArray("days");
            if (arr != null) {
                for (int k = 0; k < arr.length(); k++) {
                    JSONObject x = arr.optJSONObject(k);
                    if (x == null) continue;
                    Info.Day d = new Info.Day();
                    d.label = x.optString("l", "");
                    d.text = x.optString("t", "");
                    d.code = x.optInt("c", 0);
                    d.max = x.optDouble("mx", 0);
                    d.min = x.optDouble("mn", 0);
                    d.rain = x.optInt("r", 0);
                    i.days.add(d);
                }
            }
            return i;
        } catch (Exception e) {
            return null;
        }
    }
}