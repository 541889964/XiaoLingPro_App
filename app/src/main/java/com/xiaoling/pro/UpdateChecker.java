package com.xiaoling.pro;

import android.app.Activity;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 检查更新。
 *
 * 版本信息放在官网的 version.json 里，App 只读那一个文件：
 *   { "version": "11.2", "code": 35, "apk": "https://…/XiaoLingPro-11.2.apk",
 *     "size": 100663296, "notes": "…" }
 *
 * 这样不用进 GitHub，也不用比较 release tag；以后发版只改 json。
 */
public final class UpdateChecker {

    /** 官网版本清单 */
    public static final String VERSION_URL = "https://541889964.github.io/xiaolingpro-site/version.json";

    private static final long CHECK_GAP = 12L * 60 * 60 * 1000; // 12 小时

    /** 本机当前版本更新摘要：远端 version.json 取不到时的兜底 */
    private static final String CURRENT_NOTES =
            "12.19.0 · 怀旧游戏改成原版那种三列卡片墙：6 个平台 tab + 封面方卡 + 翻页，点开进游戏页\n软件列表卡片照原版 item_app_list 重排：白卡、48dp 灰底图标、标签+大小、说明、圆角 20dp 的「查看」\nFolia 歌词逻辑重写：位置预测按偏差收敛、逐字染色按真实语速/逐字时间；光环封面 + 竖向走马灯 + 换句光晕新动向\n底栏分两套皮肤：首页/解析/我的 暖黑玻璃绿胶囊，软件/工具 白底实心绿胶囊，跟页面配色一致\n"
            + "工具页照那个软件的排版重做：双列彩色渐变卡，左边标题加两行说明，右边一枚大图标\n"
            + "工具加到十个：视频解析、二维码、单位换算、随机抽签、密码生成、文本统计、节拍器、屏幕信息、头像生成、每日一句\n"
            + "头像生成是程序画出来的渐变几何图，一次摇八个，能存相册也能直接分享\n"
            + "软件页改成商店式：顶上一排分类（全部 / 用户应用 / 系统应用 / 最近更新 / 占最大），每行一张卡，左边图标、中间名称加标签、右边「管理」按钮\n"
            + "底栏选中项会整体托起 2dp，图标再弹一下，切换的落点更明确\n"
            + "Folia 去掉每帧的离屏合成：倒影改成预渲染小图，眩光/暗角/描边三个渐变按尺寸缓存，浮尘整层删掉\n"
            + "工具页改成照原包的工具页清单：头像制作、游戏中心、电视直播、资讯、酷狗 / 网易云 / QQ音乐、短视频、视频解析，一项不少\n"            + "软件页顶上多了「在线软件库」：反编译那个包，把字符串加密解出来，拿到了它的服务端 app.dfxkk.com，直接对接\n"
            + "详情页打通了：/applist/appinfo/{id} 拿到简介、标签、大小、下载量，还有 downloadUrls 里的一条条下载线路\n"
            + "点下载线路进 App 内的网页壳（和原版一个路子）：先把分享页打开，在页面里再点下载，系统下载器才接手，通知栏能看到进度\n"
            + "软件页里的「本机应用」整块撤掉了，那一块原版没有，是我自己加的\n"
            + "工具页只留原版那九项：头像制作、游戏中心、视频解析、短视频、电视直播、资讯、酷狗、网易云、QQ音乐；二维码、单位换算、抽签、密码、文本统计、节拍器、屏幕信息、渐变头像、每日一句全部删掉\n"
            + "两千两百多个应用，日榜 / 周榜 / 总榜三档，加分类（大型游戏 / 小型游戏 / 学习资料），名称、图标、体积、下载量、名次都是服务端原样数据\n"
            + "列表往下滑会自动接着加载，往下翻能一直翻到最后一页\n"
            + "搜索在已加载的列表里按名字过滤，翻几页再搜命中更多\n"
            + "资讯换成实测能通的源：IT之家、少数派、cnBeta、Solidot（36氪的 feed 现在返回网页，已撤掉）\n"
            + "酷狗 / 网易云 / QQ音乐不再甩给别的 App：进去就是能搜能放的频道页，热歌/新歌/粤语/民谣/说唱一排标签，点哪首从那首开始放\n"
            + "头像制作：选图 → 圆 / 圆角 / 方，四色边框，导出 512 存相册，所见即所得\n"
            + "游戏中心：本地 2048，滑动合并、记最高分，不依赖任何网页\n"
            + "电视直播：导入你自己的 m3u，按频道名排好，点开就播\n"
            + "资讯：直读 36氪 / IT之家 / 少数派公开 RSS，不经中间服务\n"
            + "软件页多一格 APK 库：提取过的安装包都收在里面，能装、能发、能删\n"
            + "背景两团光固定成静态柔光，不再每秒漂移，画面静下来反而更干净\n";

    private static Dialog active;

    /** 设置页「本次更新了什么」：先弹本机摘要，再尝试用官网 notes 覆盖（替换而不是叠两层） */
    public static void showChangelog(final Activity a) {
        showInfo(a, "小灵 Pro " + BuildConfig.VERSION_NAME, CURRENT_NOTES);
        new Thread(() -> {
            String notes = null;
            try {
                JSONObject o = new JSONObject(get(VERSION_URL));
                notes = o.optString("notes", "");
            } catch (Exception ignored) {
            }
            final String n = notes;
            if (n != null && !n.isEmpty()) {
                a.runOnUiThread(() -> showInfo(a, "小灵 Pro " + BuildConfig.VERSION_NAME, n));
            }
        }, "changelog").start();
    }

    private static void showInfo(Activity a, String title, String body) {
        if (a == null || a.isFinishing()) return;
        // 关掉上一张，防止本机摘要和远端笔记两个弹窗叠在一起、文字互相压着
        if (active != null && active.isShowing()) {
            active.dismiss();
        }
        final Dialog d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar);
        active = d;
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        int pad = Icons.dp(a, 22);
        FrameLayout wrap = new FrameLayout(a);
        wrap.setPadding(pad, pad, pad, pad);
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Icons.dp(a, 20), Icons.dp(a, 18), Icons.dp(a, 20), Icons.dp(a, 14));
        panel.setBackground(new GlassDrawable(panel, Icons.dp(a, 26)));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(17);
        t.setTextColor(Icons.TEXT);
        Icons.bold(t);
        panel.addView(t, box());
        TextView b = new TextView(a);
        b.setText(body);
        b.setTextSize(12.5f);
        b.setTextColor(0xCFF7F0EB);
        b.setLineSpacing(Icons.dp(a, 4), 1f);
        LinearLayout.LayoutParams blp = box();
        blp.topMargin = Icons.dp(a, 16);
        panel.addView(b, blp);
        TextView ok = pill(a, "知道了", Icons.CYAN, 0xFF20160F);
        ok.setOnClickListener(v -> d.dismiss());
        LinearLayout.LayoutParams rlp = box();
        rlp.topMargin = Icons.dp(a, 20);
        panel.addView(ok, rlp);
        wrap.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setContentView(wrap);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            d.getWindow().setDimAmount(0.55f);
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    private UpdateChecker() {
    }

    /** 启动时静默检查：有新版才弹，没网就闭嘴 */
    public static void autoCheck(final Activity a) {
        try {
            SharedPreferences p = a.getSharedPreferences("app_prefs", Context.MODE_PRIVATE);
            long last = p.getLong("last_update_check", 0);
            if (System.currentTimeMillis() - last < CHECK_GAP) return;
            check(a, true);
        } catch (Exception ignored) {
        }
    }

    public static void check(final Activity a, final boolean silent) {
        new Thread(() -> {
            String json = null;
            try {
                json = get(VERSION_URL);
            } catch (Exception ignored) {
            }
            final String body = json;
            a.runOnUiThread(() -> {
                try {
                    a.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).edit()
                            .putLong("last_update_check", System.currentTimeMillis()).apply();
                } catch (Exception ignored) {
                }
                if (body == null) {
                    if (!silent) toast(a, "检查失败，看看网络连接");
                    return;
                }
                try {
                    JSONObject o = new JSONObject(body);
                    int code = o.optInt("code", 0);
                    String ver = o.optString("version", "");
                    String apk = o.optString("apk", "");
                    String fallback = o.optString("fallback", "");
                    String notes = o.optString("notes", "");
                    long size = o.optLong("size", 0);
                    if (code > BuildConfig.VERSION_CODE && apk.length() > 0) {
                        show(a, ver, apk, fallback, notes, size);
                    } else if (!silent) {
                        toast(a, "已经是最新版本 " + BuildConfig.VERSION_NAME);
                    }
                } catch (Exception e) {
                    if (!silent) toast(a, "版本信息解析失败");
                }
            });
        }, "update-check").start();
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "XiaoLingPro/" + BuildConfig.VERSION_NAME);
        c.setRequestProperty("Cache-Control", "no-cache");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("http " + code);
            InputStream in = c.getInputStream();
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    // ---------------- 弹窗 ----------------

    private static void show(final Activity a, final String ver, final String apk,
                             final String fallback, final String notes, final long size) {
        if (a == null || a.isFinishing()) return;

        final Dialog d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int pad = Icons.dp(a, 22);
        FrameLayout wrap = new FrameLayout(a);
        wrap.setPadding(pad, pad, pad, pad);

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Icons.dp(a, 20), Icons.dp(a, 18), Icons.dp(a, 20), Icons.dp(a, 14));
        panel.setBackground(new GlassDrawable(panel, Icons.dp(a, 26)));

        TextView title = new TextView(a);
        title.setText("发现新版本 " + ver);
        title.setTextSize(17);
        title.setTextColor(Icons.TEXT);
        Icons.bold(title);
        panel.addView(title, box());

        TextView sub = new TextView(a);
        String s = "当前 " + BuildConfig.VERSION_NAME;
        if (size > 0) s += " · 安装包 " + (size / 1024 / 1024) + " MB";
        sub.setText(s);
        sub.setTextSize(11.5f);
        sub.setTextColor(Icons.DIM);
        LinearLayout.LayoutParams slp = box();
        slp.topMargin = Icons.dp(a, 6);
        panel.addView(sub, slp);

        TextView body = new TextView(a);
        body.setText(notes == null || notes.length() == 0
                ? "修复了一些问题，建议更新到最新版本。" : notes);
        body.setTextSize(12.5f);
        body.setTextColor(0xCFF7F0EB);
        body.setLineSpacing(Icons.dp(a, 4), 1f);
        LinearLayout.LayoutParams blp = box();
        blp.topMargin = Icons.dp(a, 16);
        panel.addView(body, blp);

        LinearLayout btns = new LinearLayout(a);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);
        LinearLayout.LayoutParams rlp = box();
        rlp.topMargin = Icons.dp(a, 20);
        panel.addView(btns, rlp);

        TextView later = pill(a, "以后再说", 0x14FFFFFF, 0xB3F7F0EB);
        later.setOnClickListener(v -> d.dismiss());
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(a, 38));
        llp.rightMargin = Icons.dp(a, 10);
        btns.addView(later, llp);

        TextView now = pill(a, "立即更新", Icons.CYAN, 0xFF20160F);
        now.setOnClickListener(v -> {
            d.dismiss();
            download(a, apk, fallback, ver);
        });
        btns.addView(now, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(a, 38)));

        wrap.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setContentView(wrap);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            d.getWindow().setDimAmount(0.55f);
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    private static LinearLayout.LayoutParams box() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static TextView pill(Context c, String text, int bg, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Icons.dp(c, 18), 0, Icons.dp(c, 18), 0);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Icons.dp(c, 19));
        g.setColor(bg);
        t.setBackground(g);
        return t;
    }

    // ---------------- 下载与安装 ----------------

    private static void download(final Activity a, final String primary, final String fallback,
                                 final String ver) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !a.getPackageManager().canRequestPackageInstalls()) {
                toast(a, "先允许安装未知应用，再回来点更新");
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
                return;
            }
        } catch (Exception ignored) {
        }

        final DownloadManager dm = (DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) {
            toast(a, "系统下载服务不可用");
            return;
        }
        // 先探活两个源：主源不通就切备用 GitHub 线路，避免卡在慢节点上
        final String url = pickMirror(primary, fallback);
        if (url == null || url.isEmpty()) {
            toast(a, "下载源暂不可用，去官网手动下载");
            return;
        }
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            r.setTitle("小灵 Pro " + ver);
            r.setDescription("正在下载安装包");
            r.setMimeType("application/vnd.android.package-archive");
            r.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                    "XiaoLingPro-" + ver + ".apk");
            final long id = dm.enqueue(r);
            toast(a, "开始下载，完成后自动弹出安装");
            poll(a, dm, id, 0);
        } catch (Exception e) {
            toast(a, "下载没开始：" + e.getMessage());
        }
    }

    /** 探活：返回第一个能连上的源；主源不通自动切备用源 */
    private static String pickMirror(String primary, String fallback) {
        if (reachable(primary)) return primary;
        if (fallback != null && !fallback.isEmpty() && reachable(fallback)) return fallback;
        return primary == null || primary.isEmpty() ? fallback : primary;
    }

    private static boolean reachable(String url) {
        if (url == null || url.isEmpty()) return false;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            c.setRequestMethod("HEAD");
            c.setInstanceFollowRedirects(true);
            c.connect();
            int code = c.getResponseCode();
            return code > 0 && code < 500;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void poll(final Activity a, final DownloadManager dm, final long id,
                             final int n) {
        if (n > 900 || a == null || a.isFinishing()) return;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                android.database.Cursor c = dm.query(
                        new DownloadManager.Query().setFilterById(id));
                if (c != null && c.moveToFirst()) {
                    int st = c.getInt(c.getColumnIndex(DownloadManager.COLUMN_STATUS));
                    c.close();
                    if (st == DownloadManager.STATUS_SUCCESSFUL) {
                        install(a, dm, id);
                        return;
                    }
                    if (st == DownloadManager.STATUS_FAILED) {
                        toast(a, "下载失败，稍后再试或去官网手动下载");
                        return;
                    }
                }
                poll(a, dm, id, n + 1);
            } catch (Exception ignored) {
            }
        }, 1000);
    }

    private static void install(Activity a, DownloadManager dm, long id) {
        try {
            Uri uri = dm.getUriForDownloadedFile(id);
            if (uri == null) {
                toast(a, "已下载到「下载」文件夹，手动点一下安装");
                return;
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            toast(a, "安装包已下载，请到「下载」文件夹安装");
        }
    }

    private static void toast(Context c, String s) {
        try {
            Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }
}