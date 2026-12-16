package com.xiaoling.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 蓝奏云分享页的原生列表：软件页里「学习资料」「精品资料3」这些分类点开就是这里。
 * 界面跟小灵 Pro 其他页一致（暗色 + 液态玻璃卡），点「下载」走 App 自己的下载中心，
 * 旁边那颗是「复制下载链接」。
 */
public class CloudFolderActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_URLS = "urls";
    public static final String EXTRA_TITLE = "title";

    private static final int BG = 0xFF12100E;
    private static final int TEXT = 0xFFF2F5F8;
    private static final int SUB = 0x99E7ECF2;
    private static final int GREEN = 0xFF4CAF50;

    private final List<Lanzou.Item> data = new ArrayList<>();
    private Lanzou.Share share;
    private String url;
    private final List<String> lines = new ArrayList<>();
    private int page = 0;
    private boolean loading = false;
    private boolean ended = false;

    /** 直链缓存：同一个文件 10 分钟内再点（复制/下载）不用重新走一遍跳转 */
    private final Map<String, Object[]> links = new HashMap<>();

    private Adapter adapter;
    private TextView tip;
    private TextView sub;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        getWindow().setStatusBarColor(BG);

        url = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_URL);
        url = clean(url);
        ArrayList<String> more = getIntent() == null ? null
                : getIntent().getStringArrayListExtra(EXTRA_URLS);
        if (more != null) {
            for (String m : more) {
                String c = clean(m);
                if (!c.isEmpty() && !lines.contains(c)) lines.add(c);
            }
        }
        if ((url == null || url.isEmpty()) && !lines.isEmpty()) url = lines.get(0);
        if (url == null) url = "";
        if (!url.isEmpty() && !lines.contains(url)) lines.add(0, url);
        String title = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.isEmpty()) title = "资料";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6),
                Icons.dp(this, 14), Icons.dp(this, 4));

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView t = Icons.label(this, title, 20f, TEXT);
        Icons.bold(t);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(t);
        sub = Icons.label(this, "正在连蓝奏云…", 11.5f, SUB);
        sub.setIncludeFontPadding(false);
        sub.setSingleLine(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 4);
        titles.addView(sub, slp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        head.addView(titles, tlp);

        TextView dl = Icons.label(this, "下载中心", 12f, 0xFF9BD3A8);
        dl.setGravity(Gravity.CENTER);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(0x1F4CAF50);
        dbg.setCornerRadius(Icons.dp(this, 15));
        dl.setBackground(dbg);
        Icons.press(dl);
        dl.setOnClickListener(v -> startActivity(new Intent(this, DownloadsActivity.class)));
        head.addView(dl, new LinearLayout.LayoutParams(Icons.dp(this, 76), Icons.dp(this, 30)));
        root.addView(head);

        FrameLayout body = new FrameLayout(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = Icons.dp(this, 8);
        root.addView(body, blp);

        RecyclerView rv = new RecyclerView(this);
        rv.setClipToPadding(false);
        rv.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), Icons.dp(this, 24));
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
                if (lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 5
                        || !r.canScrollVertically(1)) {
                    loadPage();
                }
            }
        });

        setContentView(root);
        open();
    }

    private static String clean(String s) {
        if (s == null) return "";
        s = s.trim();
        // 服务端有些地址写成 https:///wwddf... 三斜杠，直接给 OkHttp 会报错
        s = s.replace(":///", "://");
        return s;
    }

    private void open() {
        loading = true;
        final List<String> tryList = new ArrayList<>(lines);
        if (tryList.isEmpty() && !url.isEmpty()) tryList.add(url);
        new Thread(() -> {
            Lanzou.Share s = null;
            String why = null;
            String hit = url;
            for (String line : tryList) {
                try {
                    s = Lanzou.openCached(line);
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
                setSub(sh);
                loading = false;
                loadPage();
                // 第一页出来后顺手把第二页也预热了，往下滑不用等
            });
        }).start();
    }

    private void setSub(Lanzou.Share sh) {
        String t = sh.title == null || sh.title.isEmpty() ? "" : " · " + sh.title;
        String n = data.isEmpty() ? "" : "  ·  已列出 " + data.size() + " 个文件";
        sub.setText("蓝奏云" + t + n);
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
                    }
                    return;
                }
                page = next;
                int start = data.size();
                data.addAll(items);
                adapter.notifyItemRangeInserted(start, items.size());
                tip.setVisibility(View.GONE);
                setSub(share);
            });
        }).start();
    }

    // ── 取直链（带缓存） ──
    private interface LinkCb {
        void ok(String link);

        void fail(String msg);
    }

    private void getLink(final Lanzou.Item it, final LinkCb cb) {
        Object[] hit = links.get(it.id);
        if (hit != null && System.currentTimeMillis() - (long) hit[1] < 600_000L) {
            cb.ok((String) hit[0]);
            return;
        }
        final String host = share == null ? Lanzou.hostOf(url) : share.host;
        new Thread(() -> {
            String link = null;
            String err = null;
            try {
                link = Lanzou.direct(host, it.id);
                if (link != null && !link.isEmpty()) {
                    links.put(it.id, new Object[]{link, System.currentTimeMillis()});
                }
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String u = link;
            final String why = err;
            Src.UI.post(() -> {
                if (isFinishing()) return;
                if (u == null || u.isEmpty()) cb.fail(why == null ? "没取到链接" : why);
                else cb.ok(u);
            });
        }).start();
    }

    private void copyLink(final Lanzou.Item it) {
        Haptics.tap(this);
        Toast.makeText(this, "正在取下载链接…", Toast.LENGTH_SHORT).show();
        getLink(it, new LinkCb() {
            @Override
            public void ok(String link) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("下载链接", link));
                    Toast.makeText(CloudFolderActivity.this,
                            "下载链接已复制", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(CloudFolderActivity.this, "复制失败：" + e.getMessage(),
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void fail(String msg) {
                Toast.makeText(CloudFolderActivity.this, "取不到下载地址：" + msg,
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void download(final Lanzou.Item it, final TextView btn) {
        Haptics.tap(this);
        final String host = share == null ? Lanzou.hostOf(url) : share.host;
        btn.setText("取直链…");
        getLink(it, new LinkCb() {
            @Override
            public void ok(String link) {
                String name = it.name == null || it.name.isEmpty() ? "xiaoling_file" : it.name;
                if (btn != null) btn.setText("看进度");
                DownloadUtil.download(CloudFolderActivity.this, link, name,
                        mimeOf(name), host + "/", new DownloadUtil.Callback() {
                            @Override
                            public void onDone(String path) {
                                Toast.makeText(CloudFolderActivity.this,
                                        "下好了：" + path, Toast.LENGTH_SHORT).show();
                            }

                            @Override
                            public void onError(String msg) {
                                if (btn != null) btn.setText("下载");
                                Toast.makeText(CloudFolderActivity.this,
                                        "下载失败：" + msg, Toast.LENGTH_SHORT).show();
                            }
                        });
                Toast.makeText(CloudFolderActivity.this,
                        "已加入下载中心，点「看进度」查看", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void fail(String msg) {
                btn.setText("下载");
                Toast.makeText(CloudFolderActivity.this, "取不到下载地址：" + msg,
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static String mimeOf(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".rar") || n.endsWith(".7z")) return "application/octet-stream";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".flac")) return "audio/flac";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    /** 子文件夹：按同一个页面结构再开一层 */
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
            VH h = new VH();
            // 关键：item 要铺满整行，不然玻璃卡只占左边一条
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            h.itemView.setLayoutParams(lp);
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            Lanzou.Item it = data.get(pos);
            String[] parsed = splitName(it.name);
            h.name.setText(parsed[0]);
            if (parsed[1].isEmpty()) {
                h.tag.setVisibility(View.GONE);
            } else {
                h.tag.setVisibility(View.VISIBLE);
                h.tag.setText(parsed[1]);
            }
            StringBuilder meta = new StringBuilder();
            if (!it.folder) {
                meta.append(TextUtils.isEmpty(it.size) ? "未知大小" : it.size);
            }
            if (!TextUtils.isEmpty(it.time)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(it.time);
            }
            if (!parsed[2].isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(parsed[2]);
            }
            h.meta.setText(meta.toString());
            h.act.setText(it.folder ? "打开" : "下载");
            h.copy.setVisibility(it.folder ? View.GONE : View.VISIBLE);
            paintIcon(h.icon, it);
            h.act.setOnClickListener(v -> {
                if (it.folder) enterFolder(it);
                else if ("看进度".contentEquals(h.act.getText())) {
                    startActivity(new Intent(CloudFolderActivity.this, DownloadsActivity.class));
                } else {
                    download(it, h.act);
                }
            });
            h.copy.setOnClickListener(v -> copyLink(it));
            h.itemView.setOnClickListener(v -> {
                if (it.folder) enterFolder(it);
                else if ("看进度".contentEquals(h.act.getText())) {
                    startActivity(new Intent(CloudFolderActivity.this, DownloadsActivity.class));
                } else {
                    download(it, h.act);
                }
            });
            h.itemView.setOnLongClickListener(v -> {
                if (it.folder) enterFolder(it);
                else copyLink(it);
                return true;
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
        final TextView tag;
        final TextView act;
        final LinearLayout copy;

        VH() {
            super(new FrameLayout(CloudFolderActivity.this));
            FrameLayout wrap = (FrameLayout) itemView;
            wrap.setPadding(0, 0, 0, Icons.dp(CloudFolderActivity.this, 10));

            LinearLayout card = new LinearLayout(CloudFolderActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(Icons.dp(CloudFolderActivity.this, 12), Icons.dp(CloudFolderActivity.this, 12),
                    Icons.dp(CloudFolderActivity.this, 10), Icons.dp(CloudFolderActivity.this, 12));
            card.setBackground(new GlassDrawable(card, Icons.dp(CloudFolderActivity.this, 18)));

            icon = new TextView(CloudFolderActivity.this);
            icon.setGravity(Gravity.CENTER);
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            icon.setTextColor(0xFFFFFFFF);
            icon.setIncludeFontPadding(false);
            Icons.bold(icon);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(CloudFolderActivity.this, 44), Icons.dp(CloudFolderActivity.this, 44));
            card.addView(icon, ilp);

            LinearLayout col = new LinearLayout(CloudFolderActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = Icons.dp(CloudFolderActivity.this, 11);
            clp.rightMargin = Icons.dp(CloudFolderActivity.this, 6);
            card.addView(col, clp);

            name = Icons.label(CloudFolderActivity.this, "", 14f, TEXT);
            Icons.bold(name);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(name);

            // 名称下面一行：红色「推荐 / 教程」小标 + 大小 · 时间 · 括号里的说明，和原版一条条对得上
            LinearLayout metaRow = new LinearLayout(CloudFolderActivity.this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams mrlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mrlp.topMargin = Icons.dp(CloudFolderActivity.this, 4);
            col.addView(metaRow, mrlp);

            tag = Icons.label(CloudFolderActivity.this, "", 8.5f, 0xFFFFFFFF);
            tag.setPadding(Icons.dp(CloudFolderActivity.this, 5), Icons.dp(CloudFolderActivity.this, 1),
                    Icons.dp(CloudFolderActivity.this, 5), Icons.dp(CloudFolderActivity.this, 1));
            tag.setIncludeFontPadding(false);
            GradientDrawable tbg = new GradientDrawable();
            tbg.setColor(0xFFE53935);
            tbg.setCornerRadius(Icons.dp(CloudFolderActivity.this, 5));
            tag.setBackground(tbg);
            metaRow.addView(tag, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            meta = Icons.label(CloudFolderActivity.this, "", 10.5f, SUB);
            meta.setSingleLine(true);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.leftMargin = Icons.dp(CloudFolderActivity.this, 6);
            metaRow.addView(meta, mlp);

            // 复制下载链接：小圆玻璃钮，里面一个链环图标
            copy = new LinearLayout(CloudFolderActivity.this);
            copy.setGravity(Gravity.CENTER);
            copy.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable cb = new GradientDrawable();
            cb.setShape(GradientDrawable.OVAL);
            cb.setColor(0x1FFFFFFF);
            cb.setStroke(Math.max(1, Icons.dp(CloudFolderActivity.this, 0.8f)), 0x33FFFFFF);
            copy.setBackground(cb);
            ImageView ci = new ImageView(CloudFolderActivity.this);
            Icons.set(ci, "link", 0xDDFFFFFF);
            ci.setPadding(Icons.dp(CloudFolderActivity.this, 6), Icons.dp(CloudFolderActivity.this, 6),
                    Icons.dp(CloudFolderActivity.this, 6), Icons.dp(CloudFolderActivity.this, 6));
            copy.addView(ci, new LinearLayout.LayoutParams(
                    Icons.dp(CloudFolderActivity.this, 30), Icons.dp(CloudFolderActivity.this, 30)));
            copy.setContentDescription("复制下载链接");
            Icons.press(copy);
            LinearLayout.LayoutParams cpl = new LinearLayout.LayoutParams(
                    Icons.dp(CloudFolderActivity.this, 30), Icons.dp(CloudFolderActivity.this, 30));
            cpl.rightMargin = Icons.dp(CloudFolderActivity.this, 7);
            card.addView(copy, cpl);
            act = Icons.label(CloudFolderActivity.this, "下载", 12f, 0xFFFFFFFF);
            act.setGravity(Gravity.CENTER);
            GradientDrawable ab = new GradientDrawable();
            ab.setColor(GREEN);
            ab.setCornerRadius(Icons.dp(CloudFolderActivity.this, 16));
            act.setBackground(ab);
            Icons.bold(act);
            Icons.press(act);
            card.addView(act, new LinearLayout.LayoutParams(
                    Icons.dp(CloudFolderActivity.this, 58), Icons.dp(CloudFolderActivity.this, 30)));

            wrap.addView(card, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    /** 「妖姬社_1.0（强烈推荐）.apk」→ 名称「妖姬社_1.0」+ 红标「推荐」+ 说明「」 */
    static String[] splitName(String raw) {
        String src = raw == null ? "" : raw.trim();
        String s = src;
        int dot = s.lastIndexOf('.');
        if (dot > 0 && s.length() - dot <= 6) s = s.substring(0, dot);
        String tag = "";
        StringBuilder note = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[（(]([^）)]*)[）)]").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String inner = m.group(1) == null ? "" : m.group(1).trim();
            if (inner.contains("推荐")) {
                if (tag.isEmpty()) tag = "推荐";
            } else if (inner.contains("教程") || inner.contains("说明")) {
                if (tag.isEmpty()) tag = "教程";
            } else if (!inner.isEmpty()) {
                if (note.length() > 0) note.append(" · ");
                note.append(inner);
            }
            m.appendReplacement(sb, "");
        }
        m.appendTail(sb);
        String title = sb.toString().trim();
        if (title.isEmpty()) title = src;
        return new String[]{title, tag, note.toString()};
    }

    private void paintIcon(TextView v, Lanzou.Item it) {
        String n = it.name == null ? "" : it.name.toLowerCase();
        String label;
        int c;
        if (it.folder) {
            label = "夹";
            c = 0xCCFFA726;
        } else if (n.endsWith(".apk")) {
            label = "APK";
            c = 0xCC4CAF50;
        } else if (n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z")) {
            label = "ZIP";
            c = 0xCCFF7043;
        } else if (n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".avi")) {
            label = "VID";
            c = 0xCC7E57C2;
        } else if (n.endsWith(".mp3") || n.endsWith(".flac") || n.endsWith(".m4a")) {
            label = "AUD";
            c = 0xCC29B6F6;
        } else if (n.endsWith(".jpg") || n.endsWith(".png") || n.endsWith(".gif")) {
            label = "IMG";
            c = 0xCCEC407A;
        } else if (n.endsWith(".txt") || n.endsWith(".pdf") || n.endsWith(".doc")
                || n.endsWith(".docx") || n.endsWith(".epub")) {
            label = "TXT";
            c = 0xCC8D6E63;
        } else {
            label = "FILE";
            c = 0xCC78909C;
        }
        v.setText(label);
        GradientDrawable g = new GradientDrawable();
        g.setColor(c);
        g.setCornerRadius(Icons.dp(this, 13));
        g.setStroke(Math.max(1, Icons.dp(this, 0.8f)), 0x33FFFFFF);
        v.setBackground(g);
    }
}