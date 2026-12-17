package com.xiaoling.pro;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.AttributeSet;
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

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 蓝奏云分享页的原生列表组件。
 *
 * 原版「软件」页点「精品资料3 / 学习资料1」这些分类，列表是直接出在同一个页面里的：
 * 每条带应用图标、名字、红标（推荐/教程）、大小时间。这里就把那套搬成可嵌入组件 ——
 * StorePanel 直接把它铺在分类下面，CloudFolderActivity 只当成一个薄壳用。
 *
 * 图标来源：filemoreajax.php 每条会给 ico（形如 2026/12/16/337400671-16.png）和 p_ico=1，
 * 拼上 https://image.dmpdmp.com/image/ico/ 就是那只 app 的真实图标，跟原版显示的是同一张。
 */
public class CloudView extends FrameLayout {

    private static final int TEXT = 0xFFF2F5F8;
    private static final int SUB = 0x99E7ECF2;
    private static final int GREEN = 0xFF4CAF50;
    private static final String ICO = "https://image.dmpdmp.com/image/ico/";

    /** 同一个分享页 10 分钟内的列表结果留在内存里，切回分类不用再等一次网络 */
    private static final Map<String, Object[]> MEM = new HashMap<>();

    public interface OnMeta {
        void meta(String title, int count);
    }

    private final List<Lanzou.Item> data = new ArrayList<>();
    private Lanzou.Share share;
    private String url = "";
    private String title = "";
    private final List<String> lines = new ArrayList<>();
    private int page = 0;
    private boolean loading = false;
    private boolean ended = false;

    private final Map<String, Object[]> links = new HashMap<>();
    /** 蓝奏有些分享页不认 pg 参数，会一直回同一页；不去重就会无限插入直至卡死 */
    private final java.util.HashSet<String> seen = new java.util.HashSet<>();
    private long lastLoadAt = 0L;
    private static final int MAX_ITEMS = 800;

    private RecyclerView rv;
    private Adapter adapter;
    private TextView tip;
    private OnMeta onMeta;

    public CloudView(Context c) {
        this(c, null);
    }

    public CloudView(Context c, AttributeSet a) {
        super(c, a);
        build();
    }

    private void build() {
        rv = new RecyclerView(getContext());
        rv.setClipToPadding(false);
        rv.setPadding(dp(14), 0, dp(14), dp(24));
        rv.setLayoutManager(new LinearLayoutManager(getContext()));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        rv.setAdapter(adapter);
        addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tip = Icons.label(getContext(), "", 13f, SUB);
        tip.setGravity(Gravity.CENTER);
        tip.setVisibility(View.GONE);
        addView(tip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy <= 0 || loading || ended) return;
                if (System.currentTimeMillis() - lastLoadAt < 500L) return;
                LinearLayoutManager lm = (LinearLayoutManager) r.getLayoutManager();
                if (lm == null) return;
                if (lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 5
                        || !r.canScrollVertically(1)) {
                    loadPage();
                }
            }
        });
    }

    public void setOnMeta(OnMeta cb) {
        onMeta = cb;
    }

    /** 打开一个分享页；lines 是备用线路，第一条挂了自动换下一条 */
    public void open(String u, List<String> more, String t) {
        url = u == null ? "" : clean(u);
        title = t == null ? "" : t;
        lines.clear();
        if (more != null) {
            for (String m : more) {
                String c = clean(m);
                if (!c.isEmpty() && !lines.contains(c)) lines.add(c);
            }
        }
        if (!url.isEmpty() && !lines.contains(url)) lines.add(0, url);
        if (url.isEmpty() && !lines.isEmpty()) url = lines.get(0);

        data.clear();
        seen.clear();
        share = null;
        page = 0;
        ended = false;
        loading = false;
        lastLoadAt = 0L;
        adapter.notifyDataSetChanged();

        // 有缓存先秒显，再去后台拉一次
        Object[] hit = null;
        synchronized (MEM) {
            hit = MEM.get(url);
        }
        if (hit != null && System.currentTimeMillis() - (long) hit[1] < 600_000L) {
            @SuppressWarnings("unchecked")
            List<Lanzou.Item> cached = (List<Lanzou.Item>) hit[0];
            data.addAll(cached);
            for (Lanzou.Item ci : cached) seen.add(ci.id);
            adapter.notifyDataSetChanged();
            tip.setVisibility(View.GONE);
            fireMeta();
        } else {
            tip.setText("正在连蓝奏云…");
            tip.setVisibility(VISIBLE);
        }

        loading = true;
        final List<String> tryList = new ArrayList<>(lines);
        if (tryList.isEmpty() && !url.isEmpty()) tryList.add(url);
        new Thread(() -> {
            // 几条线路同时开，谁先回用谁。以前是一条条串着试，线路全挂时要干等 5×7 秒，
            // 用户看到的就是「点了没反应、像卡死」。
            final List<String> all = new ArrayList<>(tryList);
            final java.util.concurrent.CountDownLatch door = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicInteger left =
                    new java.util.concurrent.atomic.AtomicInteger(all.size());
            final Lanzou.Share[] box = new Lanzou.Share[1];
            final String[] usedBox = new String[]{url};
            final String[] errBox = new String[1];
            final java.util.concurrent.atomic.AtomicBoolean won =
                    new java.util.concurrent.atomic.AtomicBoolean(false);

            for (final String line : all) {
                Thread th = new Thread(() -> {
                    try {
                        Lanzou.Share sh = Lanzou.openCached(line);
                        if (won.compareAndSet(false, true)) {
                            box[0] = sh;
                            usedBox[0] = line;
                            door.countDown();
                        }
                    } catch (Exception e) {
                        errBox[0] = e.getMessage();
                        if (left.decrementAndGet() == 0) door.countDown();
                    }
                });
                th.setDaemon(true);
                th.start();
            }
            if (all.isEmpty()) door.countDown();
            try {
                door.await(14, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }

            final Lanzou.Share sh = box[0];
            final String used = usedBox[0];
            final String err = errBox[0];
            Src.UI.post(() -> {
                loading = false;
                if (sh == null) {
                    if (data.isEmpty()) {
                        tip.setText("这个分享页打不开：" + (err == null ? "所有线路都没响应" : err)
                                + "\n点这里用浏览器打开分享页");
                        tip.setOnClickListener(v -> {
                            String page = (lines == null || lines.isEmpty()) ? url : lines.get(0);
                            openDownloadPage(page, title);
                        });
                        tip.setVisibility(VISIBLE);
                    }
                    return;
                }
                tip.setOnClickListener(null);
                share = sh;
                url = used;
                if (sh.single) {
                    // 单文件分享页：直接构造一条可下载项，底部「下载」按钮走 Lanzou.direct 取直链
                    data.clear();
                    seen.clear();
                    Lanzou.Item it = new Lanzou.Item();
                    it.id = sh.fileId;
                    it.name = (sh.fileName == null || sh.fileName.isEmpty())
                            ? (title == null || title.isEmpty() ? "文件.apk" : title + ".apk")
                            : sh.fileName;
                    it.size = sh.fileSize == null ? "" : sh.fileSize;
                    it.icon = "apk";
                    it.folder = false;
                    data.add(it);
                    seen.add(it.id);
                    page = 1;
                    ended = true;
                    loading = false;
                    if (sh.title == null || sh.title.isEmpty()) sh.title = title;
                    adapter.notifyDataSetChanged();
                    tip.setVisibility(View.GONE);
                    fireMeta();
                    return;
                }
                fireMeta();
                loadPage();
            });
        }).start();
    }

    private void fireMeta() {
        if (onMeta != null) {
            String t = share == null ? title : (share.title == null || share.title.isEmpty() ? title : share.title);
            onMeta.meta(t, data.size());
        }
    }

    private void loadPage() {
        if (share == null || share.single || loading || ended) return;
        if (data.size() >= MAX_ITEMS) {
            ended = true;
            return;
        }
        loading = true;
        lastLoadAt = System.currentTimeMillis();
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
                        tip.setVisibility(VISIBLE);
                    }
                    return;
                }
                if (items.isEmpty()) {
                    ended = true;
                    if (data.isEmpty()) {
                        tip.setText("这个文件夹是空的");
                        tip.setVisibility(VISIBLE);
                    }
                    return;
                }
                page = next;
                List<Lanzou.Item> fresh = new ArrayList<>();
                for (Lanzou.Item it : items) {
                    if (it.id == null || it.id.isEmpty()) continue;
                    if (seen.add(it.id)) fresh.add(it);
                }
                // 一整页全是老面孔：说明这个分享页不认翻页，直接收尾，别再无限请求
                if (fresh.isEmpty()) {
                    ended = true;
                    return;
                }
                int start = data.size();
                data.addAll(fresh);
                adapter.notifyItemRangeInserted(start, fresh.size());
                tip.setVisibility(View.GONE);
                if (items.size() < 40) ended = true;
                if (data.size() >= MAX_ITEMS) ended = true;
                if (page == 1) {
                    synchronized (MEM) {
                        if (MEM.size() > 12) MEM.clear();
                        MEM.put(url, new Object[]{new ArrayList<>(data), System.currentTimeMillis()});
                    }
                }
                fireMeta();
            });
        }).start();
    }

    private static String clean(String s) {
        if (s == null) return "";
        s = s.trim();
        s = s.replace(":///", "://");
        return s;
    }

    // ── 直链 ──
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
                if (u == null || u.isEmpty()) cb.fail(why == null ? "没取到链接" : why);
                else cb.ok(u);
            });
        }).start();
    }

    private void copyLink(final Lanzou.Item it) {
        Haptics.tap(this);
        toast("正在取下载链接…");
        getLink(it, new LinkCb() {
            @Override
            public void ok(String link) {
                try {
                    ClipboardManager cm = (ClipboardManager) getContext()
                            .getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("下载链接", link));
                    toast("下载链接已复制");
                } catch (Exception e) {
                    toast("复制失败：" + e.getMessage());
                }
            }

            @Override
            public void fail(String msg) {
                String page = (share == null ? Lanzou.hostOf(url) : share.host) + "/" + it.id;
                try {
                    ClipboardManager cm = (ClipboardManager) getContext()
                            .getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("下载链接", page));
                    toast("该链接需要网页验证，已复制页面链接，用浏览器打开下载");
                } catch (Exception e) {
                    toast("取不到下载地址：" + msg);
                }
            }
        });
    }

    /** 系统浏览器打开下载网页；没有浏览器时才退回内置 WebView */
    private void openDownloadPage(String pageUrl, String name) {
        toast("该线路需要网页验证，已用浏览器打开下载页");
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent w = new Intent(getContext(), WebViewActivity.class);
            w.putExtra(WebViewActivity.EXTRA_URL, pageUrl);
            w.putExtra(WebViewActivity.EXTRA_TITLE, name == null ? title : name);
            w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(w);
        } catch (Exception e) {
            toast("没有可用的浏览器");
        }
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
                DownloadUtil.download(getContext(), link, name, mimeOf(name),
                        host + "/", new DownloadUtil.Callback() {
                            @Override
                            public void onDone(String path) {
                                toast("下好了：" + path);
                            }

                            @Override
                            public void onError(String msg) {
                                if (btn != null) btn.setText("下载");
                                toast("下载失败：" + msg);
                            }
                        });
            }

            @Override
            public void fail(String msg) {
                if (btn != null) btn.setText("下载");
                // 蓝奏新版/特殊分享页直链常带人机验证（SignError/没拿到文件签名），
                // 不再死磕签名：把这个文件的下载网页交给系统浏览器，让用户在页面里点下载。
                // 普通蓝奏云链接 getLink 成功时仍走 App 内原生下载，不受影响。
                String page = host + "/" + it.id;
                openDownloadPage(page, it.name);
            }
        });
    }

    private void toast(String s) {
        Toast.makeText(getContext(), s, Toast.LENGTH_SHORT).show();
    }

    private void openDownloads() {
        try {
            getContext().startActivity(new Intent(getContext(), DownloadsActivity.class));
        } catch (Exception ignored) {
        }
    }

    /** 子文件夹：同一个组件递归打开 */
    private void enterFolder(Lanzou.Item it) {
        String host = share == null ? Lanzou.hostOf(url) : share.host;
        open(host + "/" + it.id, null, it.name);
    }

    private static String mimeOf(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".zip")) return "application/zip";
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

    private int dp(float v) {
        return Icons.dp(getContext(), v);
    }

    // ── 列表 ──
    class Adapter extends RecyclerView.Adapter<VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
            VH h = new VH();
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
            if (!it.folder) meta.append(TextUtils.isEmpty(it.size) ? "未知大小" : it.size);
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
            h.copy.setVisibility(it.folder ? GONE : VISIBLE);
            paintIcon(h, it);
            View.OnClickListener go = v -> {
                if (it.folder) enterFolder(it);
                else if ("看进度".contentEquals(h.act.getText())) openDownloads();
                else download(it, h.act);
            };
            h.act.setOnClickListener(go);
            h.copy.setOnClickListener(v -> copyLink(it));
            h.itemView.setOnClickListener(go);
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
        final FrameLayout iconBox;
        final ImageView icon;
        final TextView fallback;
        final TextView name;
        final TextView meta;
        final TextView tag;
        final TextView act;
        final LinearLayout copy;

        VH() {
            super(new FrameLayout(CloudView.this.getContext()));
            FrameLayout wrap = (FrameLayout) itemView;
            wrap.setPadding(0, 0, 0, dp(10));

            LinearLayout card = new LinearLayout(getContext());
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(12), dp(10), dp(12));
            card.setBackground(new GlassDrawable(card, dp(18)));

            iconBox = new FrameLayout(getContext());
            icon = new ImageView(getContext());
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            icon.setClipToOutline(true);
            GradientDrawable ibg = new GradientDrawable();
            ibg.setColor(0x1FFFFFFF);
            ibg.setCornerRadius(dp(13));
            icon.setBackground(ibg);
            iconBox.addView(icon, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            fallback = new TextView(getContext());
            fallback.setGravity(Gravity.CENTER);
            fallback.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            fallback.setTextColor(0xFFFFFFFF);
            fallback.setIncludeFontPadding(false);
            Icons.bold(fallback);
            iconBox.addView(fallback, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            card.addView(iconBox, new LinearLayout.LayoutParams(dp(46), dp(46)));
            iconBox.setClipToOutline(true);
            iconBox.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(13));
                }
            });

            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = dp(11);
            clp.rightMargin = dp(6);
            card.addView(col, clp);

            name = Icons.label(getContext(), "", 14f, TEXT);
            Icons.bold(name);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(name);

            LinearLayout metaRow = new LinearLayout(getContext());
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams mrlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mrlp.topMargin = dp(4);
            col.addView(metaRow, mrlp);

            tag = Icons.label(getContext(), "", 8.5f, 0xFFFFFFFF);
            tag.setPadding(dp(5), dp(1), dp(5), dp(1));
            tag.setIncludeFontPadding(false);
            GradientDrawable tbg = new GradientDrawable();
            tbg.setColor(0xFFE53935);
            tbg.setCornerRadius(dp(5));
            tag.setBackground(tbg);
            metaRow.addView(tag);

            meta = Icons.label(getContext(), "", 10.5f, SUB);
            meta.setSingleLine(true);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.leftMargin = dp(6);
            metaRow.addView(meta, mlp);

            copy = new LinearLayout(getContext());
            copy.setGravity(Gravity.CENTER);
            GradientDrawable cb = new GradientDrawable();
            cb.setShape(GradientDrawable.OVAL);
            cb.setColor(0x1FFFFFFF);
            cb.setStroke(Math.max(1, dp(0.8f)), 0x33FFFFFF);
            copy.setBackground(cb);
            ImageView ci = new ImageView(getContext());
            Icons.set(ci, "link", 0xDDFFFFFF);
            ci.setPadding(dp(6), dp(6), dp(6), dp(6));
            copy.addView(ci, new LinearLayout.LayoutParams(dp(30), dp(30)));
            copy.setContentDescription("复制下载链接");
            Icons.press(copy);
            LinearLayout.LayoutParams cpl = new LinearLayout.LayoutParams(dp(30), dp(30));
            cpl.rightMargin = dp(7);
            card.addView(copy, cpl);

            act = Icons.label(getContext(), "下载", 12f, 0xFFFFFFFF);
            act.setGravity(Gravity.CENTER);
            GradientDrawable ab = new GradientDrawable();
            ab.setColor(GREEN);
            ab.setCornerRadius(dp(16));
            act.setBackground(ab);
            Icons.bold(act);
            Icons.press(act);
            card.addView(act, new LinearLayout.LayoutParams(dp(58), dp(30)));

            wrap.addView(card, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    /** 有真图标就上真图标，没有就退回「APK/ZIP/VID」文字块 */
    private void paintIcon(VH h, Lanzou.Item it) {
        if (it.folder) {
            h.icon.setVisibility(GONE);
            h.fallback.setVisibility(VISIBLE);
            h.fallback.setText("夹");
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xCCFFA726);
            g.setCornerRadius(dp(13));
            h.fallback.setBackground(g);
            return;
        }
        String u = it.iconUrl();
        if (!u.isEmpty()) {
            h.fallback.setVisibility(GONE);
            h.icon.setVisibility(View.VISIBLE);
            Glide.with(getContext()).load(u)
                    .transform(new RoundedCorners(dp(13)))
                    .into(h.icon);
            return;
        }
        h.icon.setVisibility(GONE);
        h.fallback.setVisibility(VISIBLE);
        String n = it.name == null ? "" : it.name.toLowerCase();
        String label;
        int c;
        if (n.endsWith(".apk")) {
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
        } else {
            label = "FILE";
            c = 0xCC78909C;
        }
        h.fallback.setText(label);
        GradientDrawable g = new GradientDrawable();
        g.setColor(c);
        g.setCornerRadius(dp(13));
        h.fallback.setBackground(g);
    }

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
}
