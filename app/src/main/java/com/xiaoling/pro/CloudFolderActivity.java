package com.xiaoling.pro;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 蓝奏云分享页的原生列表：软件页里「学习资料」「小说漫画」这些分类点开就是这里，
 * 不再跳浏览器。文件名、大小、时间直接来自 filemoreajax.php，点「下载」再换直链。
 */
public class CloudFolderActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_URLS = "urls";
    public static final String EXTRA_TITLE = "title";

    private static final int BG = 0xFFF3F4F6;
    private static final int TEXT = 0xFF111111;
    private static final int SUB = 0xFF757575;
    private static final int GREEN = 0xFF4CAF50;

    private final List<Lanzou.Item> data = new ArrayList<>();
    private Lanzou.Share share;
    private String url;
    private final List<String> lines = new ArrayList<>();
    private int page = 0;
    private boolean loading = false;
    private boolean ended = false;

    private Adapter adapter;
    private TextView tip;
    private TextView sub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        url = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_URL);
        ArrayList<String> more = getIntent() == null ? null
                : getIntent().getStringArrayListExtra(EXTRA_URLS);
        if (more != null) lines.addAll(more);
        if ((url == null || url.isEmpty()) && !lines.isEmpty()) url = lines.get(0);
        if (url == null) url = "";
        if (!url.isEmpty() && !lines.contains(url)) lines.add(0, url);
        String title = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.isEmpty()) title = "资料";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6), Icons.dp(this, 16), 0);

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView t = Icons.label(this, title, 22f, TEXT);
        Icons.bold(t);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(t, tlp);
        root.addView(head);

        sub = Icons.label(this, "正在连蓝奏云…", 11.5f, SUB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Icons.dp(this, 58);
        slp.topMargin = Icons.dp(this, 3);
        root.addView(sub, slp);

        FrameLayout body = new FrameLayout(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = Icons.dp(this, 8);
        root.addView(body, blp);

        RecyclerView rv = new RecyclerView(this);
        rv.setClipToPadding(false);
        rv.setPadding(Icons.dp(this, 10), 0, Icons.dp(this, 10), Icons.dp(this, 16));
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        rv.setAdapter(adapter);
        body.addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tip = Icons.label(this, "", 13f, SUB);
        tip.setGravity(Gravity.CENTER);
        tip.setVisibility(View.GONE);
        body.addView(tip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy <= 0 || loading || ended) return;
                LinearLayoutManager lm = (LinearLayoutManager) r.getLayoutManager();
                if (lm == null) return;
                if (lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 4
                        || !r.canScrollVertically(1)) {
                    loadPage();
                }
            }
        });

        setContentView(root);
        open();
    }

    private void open() {
        loading = true;
        new Thread(() -> {
            Lanzou.Share s = null;
            String why = null;
            String hit = url;
            for (String line : lines) {
                try {
                    s = Lanzou.open(line);
                    hit = line;
                    break;
                } catch (Exception e) {
                    why = e.getMessage();
                }
            }
            final Lanzou.Share sh = s;
            final String used = hit;
            final String err = why;
            Src.UI.post(() -> {
                if (isFinishing()) return;
                if (sh == null) {
                    loading = false;
                    tip.setText("这个分享页打不开：" + (err == null ? "所有线路都没响应" : err));
                    tip.setVisibility(View.VISIBLE);
                    return;
                }
                share = sh;
                url = used;
                if (sh.title != null && !sh.title.isEmpty()) {
                    sub.setText("蓝奏云 · " + sh.title);
                } else {
                    sub.setText("蓝奏云");
                }
                loading = false;
                loadPage();
            });
        }).start();
    }

    private void loadPage() {
        if (share == null || loading || ended) return;
        loading = true;
        final int next = page + 1;
        new Thread(() -> {
            List<Lanzou.Item> got;
            String err = null;
            try {
                got = Lanzou.page(share, next);
            } catch (Exception e) {
                got = null;
                err = e.getMessage();
            }
            final List<Lanzou.Item> items = got;
            final String why = err;
            Src.UI.post(() -> {
                loading = false;
                if (items == null) {
                    if (data.isEmpty()) {
                        tip.setText("列表拉不下来：" + why);
                        tip.setVisibility(View.VISIBLE);
                    }
                    return;
                }
                if (items.isEmpty()) {
                    ended = true;
                    if (data.isEmpty()) {
                        tip.setText("这个文件夹是空的");
                        tip.setVisibility(View.VISIBLE);
                    } else {
                        Toast.makeText(this, "已经到底了", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                page = next;
                int start = data.size();
                data.addAll(items);
                adapter.notifyItemRangeInserted(start, items.size());
                tip.setVisibility(View.GONE);
            });
        }).start();
    }

    private void download(final Lanzou.Item it) {
        Haptics.tap(this);
        Toast.makeText(this, "正在取直链…", Toast.LENGTH_SHORT).show();
        final String host = share == null ? Lanzou.hostOf(url) : share.host;
        new Thread(() -> {
            String link = null;
            String err = null;
            try {
                link = Lanzou.direct(host, it.id);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String u = link;
            final String why = err;
            Src.UI.post(() -> {
                if (u == null) {
                    Toast.makeText(this, "取不到下载地址：" + why, Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    DownloadManager.Request r = new DownloadManager.Request(Uri.parse(u));
                    r.addRequestHeader("User-Agent", Src.UA);
                    r.addRequestHeader("Referer", host + "/");
                    r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    r.setTitle(it.name);
                    String safe = it.name.replaceAll("[\\\\/:*?\"<>|]", "_");
                    r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safe);
                    r.allowScanningByMediaScanner();
                    dm.enqueue(r);
                    Toast.makeText(this, "已交给系统下载", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(this, "下载失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    /** 子文件夹：按同一个页面结构再开一层，直接把本页栈顶换成新链接 */
    private void enterFolder(Lanzou.Item it) {
        Intent i = new Intent(this, CloudFolderActivity.class);
        i.putExtra(EXTRA_URL, share.host + "/" + it.id);
        i.putExtra(EXTRA_TITLE, it.name);
        startActivity(i);
    }

    // ── 列表 ──
    class Adapter extends RecyclerView.Adapter<VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
            return new VH();
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            Lanzou.Item it = data.get(pos);
            h.name.setText(it.name);
            h.meta.setText((it.folder ? "文件夹" : (TextUtils.isEmpty(it.size) ? "未知大小" : it.size))
                    + (TextUtils.isEmpty(it.time) ? "" : " · " + it.time));
            h.act.setText(it.folder ? "打开" : "下载");
            paintIcon(h.icon, it);
            h.act.setOnClickListener(v -> {
                if (it.folder) enterFolder(it);
                else download(it);
            });
            h.itemView.setOnClickListener(v -> {
                if (it.folder) enterFolder(it);
                else download(it);
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    class VH extends RecyclerView.ViewHolder {
        final TextView icon;
        final TextView name;
        final TextView meta;
        final TextView act;

        VH() {
            super(new FrameLayout(CloudFolderActivity.this));
            LinearLayout card = new LinearLayout(CloudFolderActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFFFFFFF);
            bg.setCornerRadius(Icons.dp(CloudFolderActivity.this, 16));
            card.setBackground(bg);
            card.setPadding(Icons.dp(CloudFolderActivity.this, 12), Icons.dp(CloudFolderActivity.this, 12),
                    Icons.dp(CloudFolderActivity.this, 12), Icons.dp(CloudFolderActivity.this, 12));

            icon = new TextView(CloudFolderActivity.this);
            icon.setGravity(Gravity.CENTER);
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            icon.setTextColor(0xFFFFFFFF);
            icon.setIncludeFontPadding(false);
            Icons.bold(icon);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(CloudFolderActivity.this, 46), Icons.dp(CloudFolderActivity.this, 46));
            card.addView(icon, ilp);

            LinearLayout col = new LinearLayout(CloudFolderActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = Icons.dp(CloudFolderActivity.this, 12);
            clp.rightMargin = Icons.dp(CloudFolderActivity.this, 8);
            card.addView(col, clp);

            name = Icons.label(CloudFolderActivity.this, "", 14f, TEXT);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(name);

            meta = Icons.label(CloudFolderActivity.this, "", 10f, SUB);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = Icons.dp(CloudFolderActivity.this, 4);
            col.addView(meta, mlp);

            act = Icons.label(CloudFolderActivity.this, "下载", 12f, 0xFFFFFFFF);
            act.setGravity(Gravity.CENTER);
            GradientDrawable ab = new GradientDrawable();
            ab.setColor(GREEN);
            ab.setCornerRadius(Icons.dp(CloudFolderActivity.this, 16));
            act.setBackground(ab);
            Icons.press(act);
            card.addView(act, new LinearLayout.LayoutParams(
                    Icons.dp(CloudFolderActivity.this, 62), Icons.dp(CloudFolderActivity.this, 30)));

            ((FrameLayout) itemView).addView(card, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ((FrameLayout) itemView).setPadding(0, 0, 0, Icons.dp(CloudFolderActivity.this, 8));
        }
    }

    private void paintIcon(TextView v, Lanzou.Item it) {
        String n = it.name == null ? "" : it.name.toLowerCase();
        String label;
        int c;
        if (it.folder) {
            label = "夹";
            c = 0xFFFFA726;
        } else if (n.endsWith(".apk")) {
            label = "APK";
            c = 0xFF4CAF50;
        } else if (n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z")) {
            label = "ZIP";
            c = 0xFFFF7043;
        } else if (n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi")) {
            label = "VID";
            c = 0xFF7E57C2;
        } else if (n.endsWith(".mp3") || n.endsWith(".flac") || n.endsWith(".m4a")) {
            label = "AUD";
            c = 0xFF29B6F6;
        } else if (n.endsWith(".jpg") || n.endsWith(".png") || n.endsWith(".gif")) {
            label = "IMG";
            c = 0xFFEC407A;
        } else if (n.endsWith(".txt") || n.endsWith(".pdf") || n.endsWith(".doc")
                || n.endsWith(".docx") || n.endsWith(".epub")) {
            label = "TXT";
            c = 0xFF8D6E63;
        } else {
            label = "FILE";
            c = 0xFF78909C;
        }
        v.setText(label);
        GradientDrawable g = new GradientDrawable();
        g.setColor(c);
        g.setCornerRadius(Icons.dp(this, 12));
        v.setBackground(g);
    }
}
