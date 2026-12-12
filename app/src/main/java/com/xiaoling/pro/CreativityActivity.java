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
        Backdrop.apply(this);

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

        root.addView(row("share", "歌词海报", "把当前几句歌词做成卡片", v -> makeLyricPoster()));
        root.addView(row("layers", "听歌报告", "听过 / 收藏 / 最常听，一张图", v -> makeReport()));
        root.addView(row("album", "黑胶唱片", "播放页封面转起来", v -> openVinyl()));
        root.addView(row("timer", "专注 25 分钟", "到点自动暂停，不打扰", v -> focus()));
        root.addView(row("wave", "歌手电台", "一键听这个歌手更多歌", v -> radio()));

        TextView tip = new TextView(this);
        tip.setTextSize(12);
        tip.setTextColor(0x66F7F0EB);
        tip.setPadding(Icons.dp(this, 6), Icons.dp(this, 16), Icons.dp(this, 6), 0);
        tip.setText("海报与报告保存在相册的 XiaoLingPro 文件夹里，数据只在本机。");
        root.addView(tip);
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
        box.addView(texts);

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
    }

    // ==================== 1. 歌词海报 ====================
    private void makeLyricPoster() {
        if (rid == null || rid.isEmpty()) {
            toast("先去首页播放一首歌，再回来做海报");
            return;
        }
        toast("正在生成…");
        MusicMeta.load(rid, name, singer, info -> {
            List<String> lines = new ArrayList<>();
            if (info != null && info.lyric != null) {
                for (String[] l : info.lyric) {
                    if (l != null && l.length > 1 && l[1] != null && !l[1].trim().isEmpty()) {
                        lines.add(l[1].trim());
                    }
                }
            }
            if (lines.isEmpty()) {
                toast("这首歌还没拿到歌词，换一首试试");
                return;
            }
            int from = Math.max(0, lines.size() / 2 - 2);
            List<String> pick = new ArrayList<>();
            for (int i = from; i < Math.min(lines.size(), from + 4); i++) pick.add(lines.get(i));

            Bitmap bmp = Poster.lyricCard(name, singer, pick);
            if (bmp == null) {
                toast("生成失败");
                return;
            }
            if (Poster.save(this, bmp, "lyric_" + System.currentTimeMillis() + ".png") != null) {
                toast("已存到相册 · XiaoLingPro");
            } else {
                toast("保存失败，检查相册权限");
            }
        });
    }

    // ==================== 2. 听歌报告 ====================
    private void makeReport() {
        List<String[]> his = MusicStore.history(this);
        List<String[]> fav = MusicStore.favorites(this);
        String date = new SimpleDateFormat("yyyy.MM.dd", Locale.CHINA).format(new Date());
        String top = his.isEmpty() ? "" : (his.get(0).length > 2 ? his.get(0)[2] : "");
        Bitmap bmp = Poster.reportCard(date, his.size(), fav.size(), top, his);
        if (bmp == null) {
            toast("生成失败");
            return;
        }
        if (Poster.save(this, bmp, "report_" + System.currentTimeMillis() + ".png") != null) {
            toast("已存到相册 · XiaoLingPro");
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
        ContextCompat.registerReceiver(this, rx,
                new IntentFilter(MusicService.ACTION_STATE), ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(rx);
        } catch (Exception ignored) {
        }
    }
}