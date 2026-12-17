package com.xiaoling.pro;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 下载中心：专门看任务的页面。
 * 每个任务都有实时进度条、已下/总量、当前速度（MB/s）和剩余秒数。
 * 本次排错：
 *  - 只有任务增删/状态变化才重建列表，进度刷新只改文字和进度条，滚动时不会再被每秒整页重建弹回顶部；
 *  - 速度采样改用任务 id 做 key，同名不同任务不再串速度/串剩余时间；
 *  - 文件被清理/移走后列表直接标出「文件已不在」，打开前也会再检查一次；
 *  - 删文件失败保留记录并提示原因，不再“记录删了文件还在”；
 *  - 订阅下载中心变化，完成/失败/停止后列表立即更新，不用等下一轮 tick。
 */
public class DownloadsActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private ScrollView sc;
    private TextView headSub;
    /** task.id -> {上次已下字节, 上次采样时间}，用来算速度 */
    private final Map<Long, long[]> lastSample = new HashMap<>();
    /** 平滑后的速度，避免数字乱跳 */
    private final Map<Long, Float> speed = new HashMap<>();
    private final List<Row> rowList = new ArrayList<>();
    private boolean active = false;
    private String lastSig = "";

    private static class Row {
        LinearLayout root;
        TextView meta;
        Bar bar;
        DownloadCenter.Task task;
        boolean missing;
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh(false);
            ui.postDelayed(this, 1000);
        }
    };

    private final Runnable obsRefresh = () -> refresh(false);

    private final DownloadCenter.Listener listener = () -> {
        if (!active) return;
        ui.removeCallbacks(obsRefresh);
        ui.postDelayed(obsRefresh, 120);
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        DownloadCenter.init(this);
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

        TextView clear = Icons.label(this, "清空记录", 12f, 0xFF9BD3A8);
        clear.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable cbg =
                new android.graphics.drawable.GradientDrawable();
        cbg.setColor(0x1F4CAF50);
        cbg.setCornerRadius(Icons.dp(this, 15));
        clear.setBackground(cbg);
        Icons.press(clear);
        clear.setOnClickListener(v -> {
            int n = DownloadCenter.clearFinished(this);
            lastSample.clear();
            speed.clear();
            refresh(false);
            Toast.makeText(this, n > 0 ? "已清空 " + n + " 条记录，已下载文件仍保留在手机里" : "没有可清空的记录",
                    Toast.LENGTH_SHORT).show();
        });
        head.addView(clear, new LinearLayout.LayoutParams(Icons.dp(this, 78), Icons.dp(this, 30)));
        root.addView(head);

        sc = new ScrollView(this);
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
        active = true;
        DownloadCenter.addListener(listener);
        ui.removeCallbacks(tick);
        ui.removeCallbacks(obsRefresh);
        refresh(false);
        ui.postDelayed(tick, 1000);
    }

    @Override
    protected void onPause() {
        active = false;
        DownloadCenter.removeListener(listener);
        ui.removeCallbacks(tick);
        ui.removeCallbacks(obsRefresh);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        DownloadCenter.removeListener(listener);
        super.onDestroy();
    }

    private String signature(List<DownloadCenter.Task> tasks) {
        StringBuilder sb = new StringBuilder();
        for (DownloadCenter.Task t : tasks) {
            sb.append(t.id).append('|').append(t.state).append('|')
                    .append(t.name == null ? "" : t.name).append('|')
                    .append(t.path == null ? "" : t.path).append('|')
                    .append(t.mime == null ? "" : t.mime).append('|')
                    .append(t.error == null ? "" : t.error).append('\n');
        }
        return sb.toString();
    }

    private void refresh(boolean forceRebuild) {
        if (!active || isFinishing() || isDestroyed()) return;
        List<DownloadCenter.Task> tasks = DownloadCenter.all();
        String sig = signature(tasks);
        if (forceRebuild || !sig.equals(lastSig)) {
            lastSig = sig;
            rebuild(tasks);
        }
        updateRows(tasks, System.currentTimeMillis());
    }

    private void rebuild(List<DownloadCenter.Task> tasks) {
        int sy = sc == null ? 0 : sc.getScrollY();
        list.removeAllViews();
        rowList.clear();
        if (tasks.isEmpty()) return;
        for (DownloadCenter.Task t : tasks) {
            Row r = buildCard(t);
            rowList.add(r);
            list.addView(r.root, lp());
        }
        // 重建时把滚动位置放回原处，不突然跳回顶部
        if (sy > 0 && sc != null) {
            sc.post(() -> {
                if (sc != null) sc.scrollTo(0, sy);
            });
        }
    }

    private LinearLayout.LayoutParams lp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = Icons.dp(this, 10);
        return p;
    }

    private Row buildCard(final DownloadCenter.Task t) {
        Row row = new Row();
        row.task = t;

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
        row.root = card;

        TextView name = Icons.label(this, t.name == null || t.name.isEmpty() ? "未命名文件" : t.name,
                13.5f, 0xFFF2F5F8);
        Icons.bold(name);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        card.addView(name);

        row.missing = t.state == DownloadCenter.DONE && !DownloadCenter.fileExists(this, t);
        row.meta = Icons.label(this, "", 11f, 0x99E7ECF2);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Icons.dp(this, 5);
        card.addView(row.meta, mlp);

        row.bar = new Bar(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 5));
        blp.topMargin = Icons.dp(this, 9);
        card.addView(row.bar, blp);

        if (t.state == DownloadCenter.DONE) {
            Icons.press(card);
            card.setOnClickListener(v -> openFile(t));
        }

        // 操作按钮：运行中可停止；已完成可打开/删除文件；失败/已停止可删记录
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Icons.dp(this, 11);
        if (t.state == DownloadCenter.RUNNING) {
            actions.addView(actionBtn("停止下载", 0xFFFFB387, 0x26FFB387, v -> {
                boolean stopped = DownloadCenter.cancel(this, t);
                lastSample.remove(t.id);
                speed.remove(t.id);
                Toast.makeText(this, stopped ? "已停止：" + t.name : "任务已经结束",
                        Toast.LENGTH_SHORT).show();
                refresh(false);
            }));
        } else if (t.state == DownloadCenter.DONE) {
            actions.addView(actionBtn("打开文件", 0xFFEDF2F7, 0x1FFFFFFF, v -> openFile(t)));
            actions.addView(actionBtn("删除文件", 0xFFFF8FA8, 0x26FF8FA8, v -> confirmDelete(t)));
        } else {
            actions.addView(actionBtn("删除记录", 0xFFFFB387, 0x1FFFFFFF, v -> {
                boolean removed = DownloadCenter.remove(this, t, true);
                lastSample.remove(t.id);
                speed.remove(t.id);
                refresh(false);
                Toast.makeText(this, removed ? "已删除记录" : "删除失败，请稍后再试",
                        Toast.LENGTH_SHORT).show();
            }));
        }
        card.addView(actions, alp);
        return row;
    }

    private void updateRows(List<DownloadCenter.Task> tasks, long now) {
        int running = 0;
        Set<Long> alive = new HashSet<>();
        for (Row r : rowList) {
            DownloadCenter.Task t = r.task;
            alive.add(t.id);
            if (t.state == DownloadCenter.RUNNING) running++;
            float sp = 0f;
            if (t.state == DownloadCenter.RUNNING) {
                if (t.queued) {
                    lastSample.remove(t.id);
                    speed.remove(t.id);
                } else {
                    long[] prev = lastSample.get(t.id);
                    if (prev != null && now > prev[1] && t.done >= prev[0]) {
                        float inst = (t.done - prev[0]) * 1000f / (now - prev[1]);
                        Float old = speed.get(t.id);
                        sp = old == null ? inst : old * 0.55f + inst * 0.45f;
                    } else if (prev != null && t.done < prev[0]) {
                        speed.remove(t.id);
                    }
                    lastSample.put(t.id, new long[]{t.done, now});
                    speed.put(t.id, sp);
                }
            } else {
                lastSample.remove(t.id);
                speed.remove(t.id);
            }
            r.meta.setText(metaText(t, sp, r.missing));
            float progress;
            if (t.state == DownloadCenter.DONE) progress = 1f;
            else if (t.queued) progress = 0f;
            else progress = t.total > 0 ? t.percent() / 100f : 0f;
            r.bar.setProgress(progress);
        }
        // 已经不在列表里的任务，清掉速度采样，防止 Map 越积越多
        if (!alive.isEmpty()) {
            lastSample.keySet().retainAll(alive);
            speed.keySet().retainAll(alive);
        } else {
            lastSample.clear();
            speed.clear();
        }
        headSub.setText(tasks.isEmpty() ? "还没有下载任务"
                : (running > 0 ? running + " 个正在下 · 共 " + tasks.size() + " 个"
                : "共 " + tasks.size() + " 个，全部结束"));
        // 空列表提示（只建一次，避免每秒重建）
        if (tasks.isEmpty() && list.getChildCount() == 0) {
            TextView empty = Icons.label(this, "还没有下载任务", 13f, 0x80FFFFFF);
            empty.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Icons.dp(this, 90);
            list.addView(empty, lp);
        } else if (tasks.isEmpty() && list.getChildCount() > 1) {
            list.removeAllViews();
        }
    }

    private TextView actionBtn(String text, int color, int bgColor, View.OnClickListener click) {
        TextView tv = Icons.label(this, text, 12f, color);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), 0);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(Icons.dp(this, 16));
        bg.setStroke(Math.max(1, Icons.dp(this, 0.7f)), 0x26FFFFFF);
        tv.setBackground(bg);
        Icons.press(tv);
        tv.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(this, 32));
        lp.rightMargin = Icons.dp(this, 8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void confirmDelete(final DownloadCenter.Task t) {
        new AlertDialog.Builder(this)
                .setTitle("删除已下载文件？")
                .setMessage((t.name == null ? "文件" : t.name) + "\n会从手机里删掉这个文件，同时移除这条记录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    boolean removed = DownloadCenter.remove(this, t, true);
                    lastSample.remove(t.id);
                    speed.remove(t.id);
                    refresh(false);
                    Toast.makeText(this, removed
                                    ? "已删除：" + t.name
                                    : "删除失败：文件没能删掉（可能没有存储权限），记录已保留",
                            Toast.LENGTH_LONG).show();
                })
                .show();
    }

    private String metaText(DownloadCenter.Task t, float sp, boolean missing) {
        String done = size(t.done);
        String total = t.total > 0 ? size(t.total) : "未知大小";
        if (t.state == DownloadCenter.DONE) {
            if (missing) return "已完成 · 文件已不在（可能被清理或移走了）";
            return "已完成 · " + (t.total > 0 ? total : done) + " · 点一下打开";
        }
        if (t.state == DownloadCenter.ERROR) {
            return "失败：" + (t.error == null || t.error.isEmpty() ? "未知原因" : t.error);
        }
        if (t.state == DownloadCenter.CANCELLED) {
            return "已停止 · 未完成的文件已清理";
        }
        if (t.queued) return "排队中…（最多同时下 3 个）";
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
        DownloadUtil.openTask(this, t);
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