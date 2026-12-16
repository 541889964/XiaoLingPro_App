package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 下载中心：专门看任务的页面。
 * 每个任务都有实时进度条、已下/总量、当前速度（MB/s）和剩余秒数，每秒刷一次。
 */
public class DownloadsActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private TextView headSub;
    /** path|name -> {上次已下字节, 上次采样时间}，用来算速度 */
    private final Map<String, long[]> lastSample = new HashMap<>();
    /** 平滑后的速度，避免数字乱跳 */
    private final Map<String, Float> speed = new HashMap<>();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        getWindow().setStatusBarColor(0xFF12100E);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF12100E);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6),
                Icons.dp(this, 14), Icons.dp(this, 4));

        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFEDF2F7);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = Icons.label(this, "下载中心", 21f, 0xFFF2F5F8);
        Icons.bold(title);
        title.setIncludeFontPadding(false);
        titles.addView(title);
        headSub = Icons.label(this, "", 11.5f, 0x99E7ECF2);
        headSub.setIncludeFontPadding(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 4);
        titles.addView(headSub, slp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        head.addView(titles, tlp);

        TextView clear = Icons.label(this, "清空已完成", 12f, 0xFF9BD3A8);
        clear.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable cbg =
                new android.graphics.drawable.GradientDrawable();
        cbg.setColor(0x1F4CAF50);
        cbg.setCornerRadius(Icons.dp(this, 15));
        clear.setBackground(cbg);
        Icons.press(clear);
        clear.setOnClickListener(v -> {
            DownloadCenter.clearFinished(this);
            lastSample.clear();
            speed.clear();
            render();
        });
        head.addView(clear, new LinearLayout.LayoutParams(Icons.dp(this, 84), Icons.dp(this, 30)));
        root.addView(head);

        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(Icons.dp(this, 14), Icons.dp(this, 8), Icons.dp(this, 14),
                Icons.dp(this, 28));
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(tick);
        super.onPause();
    }

    private void render() {
        List<DownloadCenter.Task> tasks = DownloadCenter.all();
        int running = DownloadCenter.runningCount();
        headSub.setText(tasks.isEmpty() ? "还没有下载任务"
                : (running > 0 ? running + " 个正在下 · 共 " + tasks.size() + " 个"
                : "共 " + tasks.size() + " 个，全部结束"));

        list.removeAllViews();
        if (tasks.isEmpty()) {
            TextView empty = Icons.label(this, "还没有下载任务", 13f, 0x80FFFFFF);
            empty.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Icons.dp(this, 90);
            list.addView(empty, lp);
            return;
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < tasks.size(); i++) {
            DownloadCenter.Task t = tasks.get(i);
            list.addView(card(t, now), lp());
        }
    }

    private LinearLayout.LayoutParams lp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = Icons.dp(this, 10);
        return p;
    }

    private View card(DownloadCenter.Task t, long now) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Icons.dp(this, 14), Icons.dp(this, 12),
                Icons.dp(this, 14), Icons.dp(this, 13));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(0x1FFFFFFF);
        bg.setCornerRadius(Icons.dp(this, 16));
        bg.setStroke(Math.max(1, Icons.dp(this, 0.8f)), 0x1AFFFFFF);
        card.setBackground(bg);

        TextView name = Icons.label(this, t.name == null || t.name.isEmpty() ? "未命名文件" : t.name,
                13.5f, 0xFFF2F5F8);
        Icons.bold(name);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        card.addView(name);

        // 状态 / 速度 / 剩余
        String key = (t.path == null ? "" : t.path) + "|" + (t.name == null ? "" : t.name);
        float sp = 0f;
        if (t.state == DownloadCenter.RUNNING) {
            long[] prev = lastSample.get(key);
            if (prev != null && now > prev[1] && t.done >= prev[0]) {
                float inst = (t.done - prev[0]) * 1000f / (now - prev[1]);
                Float old = speed.get(key);
                sp = old == null ? inst : old * 0.55f + inst * 0.45f;
            }
            lastSample.put(key, new long[]{t.done, now});
            speed.put(key, sp);
        } else {
            speed.remove(key);
        }

        TextView meta = Icons.label(this, metaText(t, sp), 11f, 0x99E7ECF2);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Icons.dp(this, 5);
        card.addView(meta, mlp);

        Bar bar = new Bar(this);
        bar.setProgress(t.total > 0 ? t.percent() / 100f : (t.state == DownloadCenter.DONE ? 1f : 0f));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 5));
        blp.topMargin = Icons.dp(this, 9);
        card.addView(bar, blp);

        if (t.state == DownloadCenter.DONE) {
            Icons.press(card);
            card.setOnClickListener(v -> openFile(t));
        }
        return card;
    }

    private String metaText(DownloadCenter.Task t, float sp) {
        String done = size(t.done);
        String total = t.total > 0 ? size(t.total) : "未知大小";
        if (t.state == DownloadCenter.DONE) {
            return "已完成 · " + (t.total > 0 ? total : done) + " · 点一下打开";
        }
        if (t.state == DownloadCenter.ERROR) {
            return "失败：" + (t.error == null ? "未知原因" : t.error);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(done).append(" / ").append(total);
        if (t.total > 0) sb.append("（").append(t.percent()).append("%）");
        if (sp > 0.01f) {
            sb.append("  ·  ").append(speedText(sp));
            if (t.total > t.done && sp > 1f) {
                long left = (long) ((t.total - t.done) / sp);
                sb.append("  ·  还剩 ").append(eta(left));
            }
        } else {
            sb.append("  ·  正在连…");
        }
        return sb.toString();
    }

    private static String size(long bytes) {
        if (bytes <= 0) return "0 B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.CHINA, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.CHINA, "%.1f MB", mb);
        return String.format(Locale.CHINA, "%.2f GB", mb / 1024.0);
    }

    private static String speedText(float bytesPerSec) {
        double kb = bytesPerSec / 1024.0;
        if (kb < 1024) return String.format(Locale.CHINA, "%.0f KB/s", kb);
        return String.format(Locale.CHINA, "%.1f MB/s", kb / 1024.0);
    }

    private static String eta(long sec) {
        if (sec < 1) return "1 秒";
        if (sec < 60) return sec + " 秒";
        long m = sec / 60, s = sec % 60;
        if (m < 60) return m + " 分" + (s > 0 ? s + " 秒" : "");
        return (m / 60) + " 小时" + (m % 60 > 0 ? (m % 60) + " 分" : "");
    }

    private void openFile(DownloadCenter.Task t) {
        try {
            String mime = t.mime == null || t.mime.isEmpty() ? "*/*" : t.mime;
            Intent i = new Intent(Intent.ACTION_VIEW);
            Uri u = t.uri == null || t.uri.isEmpty()
                    ? Uri.parse("content://media/external/file") : Uri.parse(t.uri);
            i.setDataAndType(u, mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "文件在 下载/XiaoLingPro 目录里", Toast.LENGTH_SHORT).show();
        }
    }

    /** 细进度条：暗底 + 绿色渐变，跑起来是顺滑的 */
    static class Bar extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float p = 0f;

        Bar(android.content.Context c) {
            super(c);
            bg.setColor(0x24FFFFFF);
            fg.setColor(0xFF5FD07A);
        }

        void setProgress(float v) {
            p = Math.max(0f, Math.min(1f, v));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight();
            float rad = h / 2f;
            r.set(0, 0, getWidth(), h);
            c.drawRoundRect(r, rad, rad, bg);
            if (p > 0.001f) {
                r.set(0, 0, Math.max(h, getWidth() * p), h);
                c.drawRoundRect(r, rad, rad, fg);
            }
        }
    }
}
