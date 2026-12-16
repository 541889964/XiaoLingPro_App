package com.xiaoling.pro;

import android.app.Activity;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.ui.PlayerView;

/**
 * 美女视频：照原版 activity_random_beauties——整块视频 + 底部「换一个 / 保存视频」。
 * 片源就是原版 videoApis 里那几个随机直链接口，随机抽一个，跟到真实的 mp4 再播。
 */
public class BeautyActivity extends Activity {

    /** 原版用的是服务端 appInfo.videoApis（名称/网址），这里照搬并允许页内切换 */
    private static org.json.JSONArray cacheApis;
    private int apiIdx = 0;
    private String apiName = "";
    private String realUrl = "";
    private int switchTries = 0;

    private ExoPlayer player;
    private PlayerView pv;
    private TextView tip;
    private String currentUrl;
    private int seq = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        getWindow().setStatusBarColor(0xFF000000);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        pv = new PlayerView(this);
        pv.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        root.addView(pv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Icons.dp(this, 6), Src.statusBar(this) + Icons.dp(this, 6),
                Icons.dp(this, 14), Icons.dp(this, 6));
        bar.setBackgroundColor(0x66000000);

        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFFFFFFF);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView t = Icons.label(this, "美女视频", 16f, 0xFFFFFFFF);
        Icons.bold(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Icons.dp(this, 6);
        bar.addView(t, lp);

        // 切换接口：原版右上角那颗菜单
        TextView sw = Icons.label(this, "切换接口", 12.5f, 0xFFFFFFFF);
        sw.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable swg = new android.graphics.drawable.GradientDrawable();
        swg.setColor(0x33FFFFFF);
        swg.setStroke(Icons.dp(this, 1), 0x55FFFFFF);
        swg.setCornerRadius(Icons.dp(this, 15));
        sw.setBackground(swg);
        Icons.bold(sw);
        Icons.press(sw);
        sw.setOnClickListener(v -> switchApi());
        bar.addView(sw, new LinearLayout.LayoutParams(Icons.dp(this, 78), Icons.dp(this, 30)));

        root.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP));

        tip = Icons.label(this, "正在取一个视频…", 13f, 0xB3FFFFFF);
        tip.setGravity(Gravity.CENTER);
        root.addView(tip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        // ── 底部两个按钮 ──
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(Icons.dp(this, 16), Icons.dp(this, 10),
                Icons.dp(this, 16), Icons.dp(this, 16) + Icons.dp(this, 8));
        bottom.setBackgroundColor(0x59000000);

        TextView again = Icons.label(this, "换一个", 14f, 0xFFFFFFFF);
        again.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g1 = new android.graphics.drawable.GradientDrawable();
        g1.setColor(0x33FFFFFF);
        g1.setStroke(Icons.dp(this, 1), 0x66FFFFFF);
        g1.setCornerRadius(Icons.dp(this, 22));
        again.setBackground(g1);
        Icons.press(again);
        again.setOnClickListener(v -> {
            Haptics.tap(this);
            next();
        });
        bottom.addView(again, new LinearLayout.LayoutParams(0, Icons.dp(this, 44), 1f));

        TextView save = Icons.label(this, "保存视频", 14f, 0xFFFFFFFF);
        save.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g2 = new android.graphics.drawable.GradientDrawable();
        g2.setColor(0xFF4CAF50);
        g2.setCornerRadius(Icons.dp(this, 22));
        save.setBackground(g2);
        Icons.press(save);
        save.setOnClickListener(v -> {
            Haptics.tap(this);
            saveVideo();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, Icons.dp(this, 44), 1f);
        slp.leftMargin = Icons.dp(this, 12);
        bottom.addView(save, slp);

        root.addView(bottom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        setContentView(root);

        player = new ExoPlayer.Builder(this).build();
        pv.setPlayer(player);
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.addListener(new Player.Listener() {
            private int fails = 0;

            @Override
            public void onPlayerError(com.google.android.exoplayer2.PlaybackException e) {
                if (fails < 2) {
                    fails++;
                    pv.post(() -> next());
                } else {
                    fails = 0;
                    tip.setText("这个源没播出来，自动换下一个接口");
                    tip.setVisibility(View.VISIBLE);
                    autoSwitch();
                }
            }

            @Override
            public void onPlaybackStateChanged(int st) {
                if (st == Player.STATE_READY) {
                    fails = 0;
                    switchTries = 0;
                    tip.setVisibility(View.GONE);
                }
            }
        });

        next();
    }

    /**
     * 接口是 302 跳转（http 接口 → https 的 kwimgs 直链），ExoPlayer 默认禁止跨协议重定向，
     * 所以先自己跟到真实 mp4 再播；顺带把地址定死，seek 时不会又跳到另一条视频。
     */
    private void next() {
        tip.setText("正在取一个视频…");
        tip.setVisibility(View.VISIBLE);
        player.stop();
        final String base = currentApi();
        final String api = base + (base.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
        currentUrl = api;
        new Thread(() -> {
            String real = null;
            String err = null;
            try {
                real = BeautyApi.resolve(api);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String u = real;
            final String why = err;
            Src.UI.post(() -> {
                if (isFinishing() || player == null) return;
                if (u == null || u.isEmpty()) {
                    tip.setText("这个接口没取到视频：" + (why == null ? "没响应" : why) + "，往下换一个");
                    tip.setVisibility(View.VISIBLE);
                    autoSwitch();
                    return;
                }
                realUrl = u;
                player.setMediaItem(MediaItem.fromUri(Uri.parse(u)));
                player.prepare();
                player.setPlayWhenReady(true);
                tip.setVisibility(View.GONE);
            });
        }).start();
    }

    /** 连着一个接口挂掉就自己往后挪，不用人手点 */
    private void autoSwitch() {
        if (switchTries >= 3) {
            switchTries = 0;
            return;
        }
        switchTries++;
        Src.UI.postDelayed(() -> {
            if (isFinishing() || player == null) return;
            org.json.JSONArray arr = cacheApis;
            if (arr != null && arr.length() > 0) {
                apiIdx = (apiIdx + 1) % arr.length();
                org.json.JSONObject o = arr.optJSONObject(apiIdx);
                if (o != null) apiName = o.optString("名称");
            }
            next();
        }, 600);
    }

    private String currentApi() {
        org.json.JSONArray arr = cacheApis;
        if (arr != null && apiIdx >= 0 && apiIdx < arr.length()) {
            org.json.JSONObject o = arr.optJSONObject(apiIdx);
            if (o != null) {
                String u = o.optString("网址");
                if (!u.isEmpty()) return u;
            }
        }
        return "http://api.yujn.cn/api/rewu.php";
    }

    /** 原版：右上角菜单弹出源列表（random_beauties_api），选中即切，toast「切换成功」 */
    private void switchApi() {
        Haptics.tap(this);
        new Thread(() -> {
            org.json.JSONArray arr = cacheApis;
            if (arr == null) {
                try {
                    org.json.JSONObject root = new org.json.JSONObject(
                            Src.getSync(StorePanel.BASE + "/appinfo"));
                    org.json.JSONObject data = root.optJSONObject("data");
                    org.json.JSONObject info = data == null ? null : data.optJSONObject("appInfo");
                    arr = info == null ? null : info.optJSONArray("videoApis");
                    if (arr != null && arr.length() > 0) cacheApis = arr;
                } catch (Exception ignored) {
                }
            }
            final org.json.JSONArray a = arr;
            Src.UI.post(() -> showApiList(a));
        }).start();
    }

    private void showApiList(org.json.JSONArray arr) {
        if (isFinishing()) return;
        if (arr == null || arr.length() == 0) {
            Toast.makeText(this, "没取到接口列表", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog[] holder = new Dialog[1];
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final int idx = i;
            final String name = o.optString("名称");
            final String link = o.optString("网址");
            boolean on = i == apiIdx;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Icons.dp(this, 4), Icons.dp(this, 11),
                    Icons.dp(this, 4), Icons.dp(this, 11));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(on ? 0x224CAF50 : 0x00000000);
            bg.setCornerRadius(Icons.dp(this, 10));
            row.setBackground(bg);
            Icons.press(row);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tv = Icons.label(this, name, 14f, on ? 0xFF9AE6A0 : 0xFFEDF2F7);
            Icons.bold(tv);
            col.addView(tv);
            TextView sub = Icons.label(this, link, 10.5f, 0x88FFFFFF);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            col.addView(sub);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (on) {
                ImageView tick = new ImageView(this);
                Icons.set(tick, "check", 0xFF4CAF50);
                row.addView(tick, new LinearLayout.LayoutParams(Icons.dp(this, 18), Icons.dp(this, 18)));
            }

            row.setOnClickListener(v -> {
                apiIdx = idx;
                apiName = name;
                if (holder[0] != null) holder[0].dismiss();
                Toast.makeText(this, "切换成功", Toast.LENGTH_SHORT).show();
                Haptics.tap(this);
                next();
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = Icons.dp(this, 2);
            box.addView(row, rlp);
        }
        holder[0] = GlassDialog.make(this)
                .title("切换接口")
                .content(box)
                .secondary("关闭", d -> {
                })
                .show();
    }

    private void saveVideo() {
        if (currentUrl == null) {
            Toast.makeText(this, "还没取到视频", Toast.LENGTH_SHORT).show();
            return;
        }
        final String api = realUrl == null || realUrl.isEmpty() ? currentUrl : realUrl;
        Toast.makeText(this, "正在解析视频地址…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String real = null;
            try {
                real = Src.probe(api)[0];
            } catch (Exception ignored) {
            }
            final String u = real == null ? api : real;
            Src.UI.post(() -> {
                try {
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    DownloadManager.Request r = new DownloadManager.Request(Uri.parse(u));
                    r.addRequestHeader("User-Agent", Src.UA);
                    r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    r.setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES,
                            "xiaoling_" + System.currentTimeMillis() + ".mp4");
                    r.allowScanningByMediaScanner();
                    dm.enqueue(r);
                    Toast.makeText(this, "已开始下载，存到 Movies", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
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
