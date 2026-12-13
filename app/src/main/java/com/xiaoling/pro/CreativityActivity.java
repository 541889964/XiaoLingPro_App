package com.xiaoling.pro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 创意实验室：歌词海报、听歌报告、黑胶唱片、25 分钟专注、歌手电台。
 * 全部本地生成，不上传任何东西。
 */
public class CreativityActivity extends AppCompatActivity {

    private String name = "";
    private String singer = "";
    private String rid = "";
    private boolean playing = false;

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent i) {
            String n = i.getStringExtra("name");
            if (n != null && !n.isEmpty()) {
                name = n;
                singer = i.getStringExtra("singer");
                rid = i.getStringExtra("rid");
                playing = i.getBooleanExtra("playing", playing);
                updateNow();
            }
        }
    };

    private TextView nowLine;
    private BackdropVideo backdrop;
    private boolean busy = false;
    private final java.util.Map<String, TextView> subs = new java.util.HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Icons.dp(this, 16), Icons.dp(this, 44),
                Icons.dp(this, 16), Icons.dp(this, 32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        backdrop = BackdropVideo.attach(this);

        // 顶部返回
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", Icons.TEXT);
        back.setPadding(Icons.dp(this, 6), Icons.dp(this, 6),
                Icons.dp(this, 6), Icons.dp(this, 6));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 42), Icons.dp(this, 42)));

        TextView title = new TextView(this);
        title.setText("创意实验室");
        title.setTextSize(22);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        title.setTextColor(Icons.TEXT);
        title.setPadding(Icons.dp(this, 10), 0, 0, 0);
        head.addView(title);
        root.addView(head);

        nowLine = new TextView(this);
        nowLine.setTextSize(12.5f);
        nowLine.setTextColor(Icons.DIM);
        nowLine.setPadding(Icons.dp(this, 4), Icons.dp(this, 8),
                Icons.dp(this, 4), Icons.dp(this, 12));
        nowLine.setText("正在播放：—");
        root.addView(nowLine);

        root.addView(hero());
        root.addView(row("share", "歌词海报", "把当前几句歌词做成卡片", v -> makeLyricPoster()));
        root.addView(row("layers", "听歌报告", "听过 / 收藏 / 最常听，一张图", v -> makeReport()));
        root.addView(row("edit", "歌词长图", "整段歌词铺成一张竖图", v -> makeLyricLong()));
        root.addView(row("grid", "封面墙", "收藏专辑拼成九宫格", v -> makeCoverWall()));
        root.addView(row("wave", "歌手画像", "你常听谁，一眼看出来", v -> makeSingerChart()));
        root.addView(row("star", "听歌成就", "徽章和进度，做成卡片", v -> makeAchievement()));
        root.addView(row("download", "导出歌单", "收藏导出成 .m3u8", v -> exportPlaylist()));
        root.addView(row("album", "黑胶唱片", "播放页封面整盘旋转", v -> openVinyl()));
        root.addView(row("timer", "专注 25 分钟", "到点自动暂停，不打扰", v -> focus()));
        root.addView(row("music", "歌手电台", "一键听这个歌手更多歌", v -> radio()));

        TextView tip = new TextView(this);
        tip.setTextSize(12);
        tip.setTextColor(0x66F7F0EB);
        tip.setPadding(Icons.dp(this, 6), Icons.dp(this, 16), Icons.dp(this, 6), 0);
        tip.setText("海报与报告保存在相册的 XiaoLingPro 文件夹里，数据只在本机。");
        root.addView(tip);
    }

    /** 顶部数据卡：一行大字，让实验室一眼有内容 */
    private View hero() {
        List<String[]> his = MusicStore.history(this);
        List<String[]> fav = MusicStore.favorites(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        Glass.apply(card, 24);
        card.setPadding(Icons.dp(this, 16), Icons.dp(this, 18),
                Icons.dp(this, 16), Icons.dp(this, 18));

        String[][] data = {{String.valueOf(his.size()), "听过"},
                {String.valueOf(fav.size()), "收藏"},
                {his.isEmpty() ? "—" : (his.get(0).length > 2 ? his.get(0)[2] : "—"), "最近"}};
        for (int i = 0; i < 3; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView v = new TextView(this);
            v.setText(data[i][0]);
            v.setTextSize(i == 2 ? 15 : 24);
            v.setTextColor(Icons.TEXT);
            v.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            v.setSingleLine(true);
            v.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView k = new TextView(this);
            k.setText(data[i][1]);
            k.setTextSize(10.5f);
            k.setTextColor(Icons.DIM);
            col.addView(v);
            col.addView(k);
            card.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(this, 6);
        card.setLayoutParams(lp);
        return card;
    }

    private View row(String icon, String t, String sub, View.OnClickListener click) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        Glass.apply(box, 20);
        box.setPadding(Icons.dp(this, 14), Icons.dp(this, 14),
                Icons.dp(this, 14), Icons.dp(this, 14));

        ImageView iv = new ImageView(this);
        Icons.set(iv, icon, Icons.CYAN);
        box.addView(iv, new LinearLayout.LayoutParams(Icons.dp(this, 26), Icons.dp(this, 26)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(Icons.dp(this, 14), 0, 0, 0);
        TextView tt = new TextView(this);
        tt.setText(t);
        tt.setTextSize(15.5f);
        tt.setTextColor(Icons.TEXT);
        TextView ss = new TextView(this);
        ss.setText(sub);
        ss.setTextSize(11.5f);
        ss.setTextColor(Icons.DIM);
        texts.addView(tt);
        texts.addView(ss);
        box.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        subs.put(t, ss);

        ImageView arrow = new ImageView(this);
        Icons.set(arrow, "next", 0x55F7F0EB);
        box.addView(arrow, new LinearLayout.LayoutParams(Icons.dp(this, 18), Icons.dp(this, 18)));

        Icons.press(box);
        box.setOnClickListener(click);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(this, 10);
        box.setLayoutParams(lp);
        return box;
    }

    private void updateNow() {
        if (nowLine == null) return;
        String s = "正在播放：" + (name.isEmpty() ? "—" : name
                + (singer == null || singer.isEmpty() ? "" : " · " + singer));
        nowLine.setText(s);
        TextView p1 = subs.get("歌词海报");
        if (p1 != null) p1.setText(name.isEmpty() ? "把当前几句歌词做成卡片" : "用《" + name + "》做一张");
        TextView p2 = subs.get("歌词长图");
        if (p2 != null) p2.setText(name.isEmpty() ? "整段歌词铺成一张竖图" : "把《" + name + "》整首铺成竖图");
        TextView p3 = subs.get("歌手电台");
        if (p3 != null && singer != null && !singer.trim().isEmpty() && !"未知".equals(singer)) {
            p3.setText("一键听 " + singer + " 更多歌");
        }
    }

    // ==================== 1. 歌词海报 ====================
    private List<String> lyricLines(MusicMeta.Info info) {
        List<String> out = new ArrayList<>();
        if (info != null && info.lyric != null) {
            for (String[] l : info.lyric) {
                if (l != null && l.length > 1 && l[1] != null && !l[1].trim().isEmpty()) {
                    out.add(l[1].trim());
                }
            }
        }
        return out;
    }

    private void makeLyricPoster() {
        if (rid == null || rid.isEmpty()) {
            toast("先去首页播放一首歌，再回来做海报");
            return;
        }
        if (!takeBusy()) return;
        toast("正在取歌词…");
        MusicMeta.load(rid, name, singer, info -> {
            final List<String> lines = lyricLines(info);
            if (lines.isEmpty()) {
                busy = false;
                toast("这首歌还没拿到歌词，换一首试试");
                return;
            }
            new Thread(() -> {
                int from = Math.max(0, lines.size() / 2 - 2);
                List<String> pick = new ArrayList<>();
                for (int i = from; i < Math.min(lines.size(), from + 4); i++) pick.add(lines.get(i));
                Bitmap bmp = Poster.lyricCard(name, singer, pick);
                runOnUiThread(() -> {
                    busy = false;
                    saveBitmap(bmp, "歌词海报");
                });
            }).start();
        });
    }

    // ==================== 2. 听歌报告 ====================
    private void makeReport() {
        if (!takeBusy()) return;
        final List<String[]> his = MusicStore.history(this);
        final List<String[]> fav = MusicStore.favorites(this);
        final String date = new SimpleDateFormat("yyyy.MM.dd", Locale.CHINA).format(new Date());
        final String top = his.isEmpty() ? "" : (his.get(0).length > 2 ? his.get(0)[2] : "");
        toast("正在整理听歌报告…");
        new Thread(() -> {
            Bitmap bmp = Poster.reportCard(date, his.size(), fav.size(), top, his);
            runOnUiThread(() -> {
                busy = false;
                saveBitmap(bmp, "听歌报告");
            });
        }).start();
    }

    // ==================== 歌词长图 ====================
    private void makeLyricLong() {
        if (rid == null || rid.isEmpty()) {
            toast("先去首页播放一首歌");
            return;
        }
        if (!takeBusy()) return;
        toast("正在取歌词…");
        MusicMeta.load(rid, name, singer, info -> {
            final List<String> lines = lyricLines(info);
            if (lines.isEmpty()) {
                busy = false;
                toast("这首歌还没歌词");
                return;
            }
            new Thread(() -> {
                Bitmap bmp = Poster.lyricLong(name, singer, lines);
                runOnUiThread(() -> {
                    busy = false;
                    saveBitmap(bmp, "歌词长图");
                });
            }).start();
        });
    }

    // ==================== 封面墙 ====================
    private void makeCoverWall() {
        final List<String[]> fav = MusicStore.favorites(this);
        if (fav.isEmpty()) {
            toast("先收藏几首歌再来拼墙");
            return;
        }
        if (!takeBusy()) return;
        toast("正在拼封面墙…");
        new Thread(() -> {
            final List<Bitmap> covers = new ArrayList<>();
            int limit = Math.min(9, fav.size());
            for (int i = 0; i < limit; i++) {
                String[] song = fav.get(i);
                Bitmap bmp = null;
                try {
                    MusicMeta.Info info = MusicMeta.cached(song[0]);
                    String url = info != null && info.cover != null && !info.cover.isEmpty()
                            ? info.cover : MusicApi.cover(song[0]);
                    if (url != null && !url.isEmpty()) {
                        bmp = com.bumptech.glide.Glide.with(getApplicationContext())
                                .asBitmap().load(url).override(360, 360).submit().get();
                    }
                } catch (Exception ignored) {
                }
                covers.add(bmp);
            }
            final Bitmap card = Poster.coverWall(covers);
            runOnUiThread(() -> {
                busy = false;
                saveBitmap(card, "封面墙");
            });
        }).start();
    }

    // ==================== 歌手画像 ====================
    private void makeSingerChart() {
        final List<String[]> his = MusicStore.history(this);
        if (his.isEmpty()) {
            toast("还没有播放记录");
            return;
        }
        if (!takeBusy()) return;
        java.util.LinkedHashMap<String, Integer> map = new java.util.LinkedHashMap<>();
        for (String[] s : his) {
            String who = s.length > 2 ? s[2] : "";
            if (who == null || who.trim().isEmpty()) who = "未知";
            Integer c = map.get(who);
            map.put(who, c == null ? 1 : c + 1);
        }
        List<java.util.Map.Entry<String, Integer>> list = new ArrayList<>(map.entrySet());
        list.sort((x, y) -> y.getValue() - x.getValue());
        final String[][] rows = new String[list.size()][2];
        for (int i = 0; i < list.size(); i++) {
            rows[i][0] = list.get(i).getKey();
            rows[i][1] = String.valueOf(list.get(i).getValue());
        }
        toast("正在画歌手画像…");
        new Thread(() -> {
            Bitmap bmp = Poster.singerChart(rows);
            runOnUiThread(() -> {
                busy = false;
                saveBitmap(bmp, "歌手画像");
            });
        }).start();
    }

    // ==================== 听歌成就 ====================
    private void makeAchievement() {
        if (!takeBusy()) return;
        final int h = MusicStore.history(this).size();
        final int f = MusicStore.favorites(this).size();
        final int k = MusicStore.keywords(this).size();
        toast("正在生成成就卡…");
        new Thread(() -> {
            Bitmap bmp = Poster.achievement(h, f, k);
            runOnUiThread(() -> {
                busy = false;
                saveBitmap(bmp, "听歌成就");
            });
        }).start();
    }

    // ==================== 导出歌单 ====================
    private void exportPlaylist() {
        List<String[]> fav = MusicStore.favorites(this);
        if (fav.isEmpty()) {
            toast("收藏是空的，先收藏几首");
            return;
        }
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        int n = 0;
        for (String[] s : fav) {
            String who = s.length > 2 && s[2] != null ? s[2] : "";
            String song = s.length > 1 && s[1] != null ? s[1] : "";
            sb.append("#EXTINF:-1,").append(who).append(" - ").append(song).append("\n");
            sb.append("xiaoling://song/").append(s[0]).append("\n");
            n++;
        }
        final int total = n;
        DownloadUtil.saveText(this, "收藏歌单.m3u8", sb.toString(),
                file -> toast("已导出 " + total + " 首 · 下载/XiaoLingPro"),
                err -> toast("导出失败：" + err));
    }

    private boolean takeBusy() {
        if (busy) {
            toast("上一个还在生成，稍等一下");
            return false;
        }
        busy = true;
        return true;
    }

    private void saveBitmap(Bitmap bmp, String label) {
        if (bmp == null) {
            toast(label + "生成失败，换一首试试");
            return;
        }
        if (Poster.save(this, bmp, label + "_" + System.currentTimeMillis() + ".png") != null) {
            toast(label + "已存到相册 · XiaoLingPro");
        } else {
            toast("保存失败，检查相册权限");
        }
    }

    // ==================== 3. 黑胶唱片 ====================
    private void openVinyl() {
        Intent i = new Intent(this, MusicPlayerActivity.class);
        i.putExtra("vinyl", true);
        startActivity(i);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        toast("封面转起来了，长按封面可停下");
    }

    // ==================== 4. 专注 25 分钟 ====================
    private void focus() {
        Intent i = new Intent(this, MusicService.class);
        i.setAction("SLEEP");
        i.putExtra("minutes", 25);
        startService(i);
        toast("专注开始：25 分钟后自动暂停");
    }

    // ==================== 5. 歌手电台 ====================
    private void radio() {
        String who = singer;
        if (who == null || who.trim().isEmpty() || "未知".equals(who)) {
            List<String[]> his = MusicStore.history(this);
            if (!his.isEmpty() && his.get(0).length > 2) who = his.get(0)[2];
        }
        if (who == null || who.trim().isEmpty()) {
            toast("还没有播放记录，先听一首吧");
            return;
        }
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra("q", who);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backdrop != null) backdrop.resume();
        ContextCompat.registerReceiver(this, rx,
                new IntentFilter(MusicService.ACTION_STATE), ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (backdrop != null) backdrop.pause();
        try {
            unregisterReceiver(rx);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (backdrop != null) backdrop.release();
        super.onDestroy();
    }
}