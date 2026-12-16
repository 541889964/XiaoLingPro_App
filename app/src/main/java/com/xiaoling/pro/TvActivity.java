package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * 电视直播：原版里是内置频道的 IPTV 页。
 * 直播源涉及版权，不可能硬塞一堆来路不明的地址；
 * 这里做成「导入你自己的 m3u」——源在你自己手上，播不播得动都看得见。
 */
public class TvActivity extends Activity {

    private static final int REQ_M3U = 5101;

    private final List<String[]> channels = new ArrayList<>();
    private ExoPlayer player;
    private PlayerView playerView;
    private LinearLayout listBox;
    private TextView tvNow;
    private FrameLayout stage;
    private ScrollView listScroll;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        buildUi();
        loadBuiltin();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0C0A09);
        root.setPadding(Icons.dp(this, 16), Icons.dp(this, 14), Icons.dp(this, 16), Icons.dp(this, 10));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        tvNow = Icons.label(this, "电视直播", 14f, 0xFFF7F0EB);
        Icons.bold(tvNow);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        tvNow.setLayoutParams(tlp);
        top.addView(tvNow);

        TextView importBtn = Icons.label(this, "导入 m3u", 11.5f, 0xFFFFC9A5);
        importBtn.setPadding(Icons.dp(this, 12), Icons.dp(this, 7),
                Icons.dp(this, 12), Icons.dp(this, 7));
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(Icons.dp(this, 14));
        g.setColor(0x2EFFC9A5);
        g.setStroke(Icons.dp(this, 0.8f), 0x88FFC9A5);
        importBtn.setBackground(g);
        importBtn.setClickable(true);
        Icons.press(importBtn);
        importBtn.setOnClickListener(v -> pickM3u());
        top.addView(importBtn);
        root.addView(top);
        setContentView(root);

        stage = new FrameLayout(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        stage.setLayoutParams(slp);
        root.addView(stage);

        playerView = new PlayerView(this);
        playerView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        playerView.setUseController(true);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        stage.addView(playerView);

        TextView empty = new TextView(this);
        empty.setText("点下面的台就能播\n\n自带一批 CCTV 和卫视源，播不动就换一个\n想加自己的台，点右上角「导入 m3u」选中直播源文件");
        empty.setTextColor(0x8CF7F0EB);
        empty.setTextSize(12f);
        empty.setGravity(Gravity.CENTER);
        empty.setLineSpacing(Icons.dp(this, 4), 1f);
        empty.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stage.addView(empty);
        stage.setTag(empty);

        listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(false);
        listScroll.setBackgroundColor(0xFF0C0A09);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listBox);
        root.addView(listScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 150)));
    }

    /** 内置频道表：assets/cn_tv.m3u，打开就有台，不用用户自己找源 */
    private void loadBuiltin() {
        if (!channels.isEmpty()) return;
        try {
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getAssets().open("cn_tv.m3u"), "UTF-8"));
            String line;
            String name = null;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("#EXTINF")) {
                    int c = line.lastIndexOf(',');
                    name = c >= 0 ? line.substring(c + 1).trim() : "";
                } else if (!line.isEmpty() && !line.startsWith("#") && name != null) {
                    channels.add(new String[]{name, line});
                    name = null;
                }
            }
            br.close();
        } catch (Throwable ignore) {
        }
        if (!channels.isEmpty()) {
            tvNow.setText("电视直播 · " + channels.size() + " 个台");
            renderList();
        }
    }

    private void pickM3u() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("*/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i, REQ_M3U);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_M3U || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new IllegalStateException("no stream");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            channels.clear();
            String line;
            String pending = null;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("#EXTINF")) {
                    pending = line;
                } else if (line.startsWith("#")) {
                    // 其它指令忽略
                } else if (pending != null) {
                    String name = pending.substring(pending.lastIndexOf(',') + 1).trim();
                    if (name.isEmpty()) name = "频道 " + (channels.size() + 1);
                    channels.add(new String[]{name, line});
                    pending = null;
                }
            }
            r.close();
        } catch (Throwable t) {
            Toast.makeText(this, "读不了这个文件", Toast.LENGTH_SHORT).show();
            return;
        }
        if (channels.isEmpty()) {
            Toast.makeText(this, "没解析出频道，确认是 m3u 列表", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "读到 " + channels.size() + " 个频道", Toast.LENGTH_SHORT).show();
        Haptics.done(this);
        renderList();
    }

    private void renderList() {
        if (listBox == null) return;
        listBox.removeAllViews();
        for (int i = 0; i < channels.size(); i++) {
            final String[] ch = channels.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Icons.dp(this, 12), Icons.dp(this, 11),
                    Icons.dp(this, 12), Icons.dp(this, 11));
            row.setBackground(new GlassDrawable(row, Icons.dp(this, 14)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Icons.dp(this, 6);
            row.setLayoutParams(lp);

            ImageView ic = new ImageView(this);
            Icons.set(ic, "tv", 0x99FFC9A5);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(this, 16), Icons.dp(this, 16));
            ilp.rightMargin = Icons.dp(this, 10);
            ic.setLayoutParams(ilp);
            row.addView(ic);

            TextView t = Icons.label(this, ch[0], 12.5f, 0xFFF7F0EB);
            t.setMaxLines(1);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(t, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageView play = new ImageView(this);
            Icons.set(play, "play", 0x8CF7F0EB);
            row.addView(play, new LinearLayout.LayoutParams(
                    Icons.dp(this, 16), Icons.dp(this, 16)));

            Icons.press(row);
            row.setOnClickListener(v -> play(ch));
            listBox.addView(row);
        }
    }

    private void play(String[] ch) {
        try {
            if (player == null) {
                player = new ExoPlayer.Builder(this).build();
                playerView.setPlayer(player);
            }
            View empty = (View) stage.getTag();
            if (empty != null) empty.setVisibility(View.GONE);
            playerView.setVisibility(View.VISIBLE);
            player.setMediaItem(MediaItem.fromUri(Uri.parse(ch[1])));
            player.prepare();
            player.play();
            tvNow.setText(ch[0]);
            Haptics.click(this);
            player.addListener(new Player.Listener() {
                @Override
                public void onPlayerError(com.google.android.exoplayer2.PlaybackException error) {
                    Toast.makeText(TvActivity.this,
                            "这个源播不动：" + (error.getMessage() == null ? "未知原因"
                                    : error.getMessage().substring(0, Math.min(60, error.getMessage().length()))),
                            Toast.LENGTH_LONG).show();
                }
            });
        } catch (Throwable t) {
            Toast.makeText(this, "播放器起不来：" + t.getClass().getSimpleName(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null) player.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (player != null) {
            player.release();
            player = null;
        }
    }
}