package com.xiaoling.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * 影视详情 —— 逻辑照原版 MovieDetailsActivity：
 * 上面封面 + 片名 + 备注 + 简介，下面是选集网格；
 * 点某一集弹「操作方式」：本地播放 / 外部播放 / 复制链接（原版就是这三个）。
 */
public class MovieDetailsActivity extends Activity {

    private static final int BG = 0xFF12100E;
    private static final int TEXT = 0xFFF5EFE9;
    private static final int SUB = 0x8CFFFFFF;
    private static final int GREEN = 0xFF4CAF50;

    private final List<String[]> eps = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        getWindow().setStatusBarColor(BG);

        String name = safe("name", "影视详情");
        String image = safe("image", "");
        String content = safe("content", "");
        String remarks = safe("remarks", "");
        String type = safe("pubdate", "");
        String playUrl = safe("playurl", "");
        eps.clear();
        eps.addAll(MovieApi.episodes(playUrl));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ── 顶栏 ──
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6),
                Icons.dp(this, 12), 0);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        TextView title = Icons.label(this, "影视详情", 20f, TEXT);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);
        root.addView(head);

        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sc.setClipToPadding(false);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Icons.dp(this, 16), Icons.dp(this, 10), Icons.dp(this, 16),
                Icons.dp(this, 32));
        sc.addView(col, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ── 封面 + 基本信息 ──
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);

        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(0x1AFFFFFF);
        cg.setCornerRadius(Icons.dp(this, 14));
        cover.setBackground(cg);
        top.addView(cover, new LinearLayout.LayoutParams(
                Icons.dp(this, 96), Icons.dp(this, 136)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = Icons.dp(this, 14);
        top.addView(info, ilp);

        TextView nm = Icons.label(this, name, 17f, TEXT);
        Icons.bold(nm);
        nm.setMaxLines(2);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(nm);

        if (!TextUtils.isEmpty(remarks)) {
            TextView rm = Icons.label(this, remarks, 11f, 0xFF9BD3A8);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Icons.dp(this, 6);
            info.addView(rm, rlp);
        }
        if (!TextUtils.isEmpty(type)) {
            TextView ty = Icons.label(this, type, 10.5f, SUB);
            LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ylp.topMargin = Icons.dp(this, 4);
            info.addView(ty, ylp);
        }
        TextView count = Icons.label(this,
                eps.isEmpty() ? "暂无可播放剧集" : "共 " + eps.size() + " 集", 10.5f, 0x66FFFFFF);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Icons.dp(this, 8);
        info.addView(count, clp);
        col.addView(top);

        if (!TextUtils.isEmpty(image)) {
            Glide.with(this).load(image)
                    .apply(new RequestOptions().centerCrop())
                    .into(cover);
        }

        // ── 简介 ──
        String plain = content == null ? "" : content.replaceAll("<[^>]+>", "").trim();
        if (!plain.isEmpty()) {
            TextView desc = Icons.label(this, plain, 11.5f, SUB);
            desc.setLineSpacing(Icons.dp(this, 3f), 1f);
            desc.setMaxLines(3);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Icons.dp(this, 16);
            col.addView(desc, dlp);
            final boolean[] open = {false};
            desc.setOnClickListener(v -> {
                open[0] = !open[0];
                desc.setMaxLines(open[0] ? 100 : 3);
                desc.setEllipsize(open[0] ? null : TextUtils.TruncateAt.END);
            });
        }

        // ── 选集 ──
        TextView epTitle = Icons.label(this, "选集", 13f, TEXT);
        Icons.bold(epTitle);
        LinearLayout.LayoutParams etl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etl.topMargin = Icons.dp(this, 20);
        col.addView(epTitle, etl);

        if (eps.isEmpty()) {
            TextView none = Icons.label(this,
                    "这条线路没给可播放的剧集，回上一页换一条线路", 11.5f, SUB);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Icons.dp(this, 8);
            col.addView(none, nlp);
        } else {
            RecyclerView grid = new RecyclerView(this);
            grid.setLayoutManager(new GridLayoutManager(this, 4));
            grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
            grid.setNestedScrollingEnabled(false);
            grid.setAdapter(new EpAdapter());
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.topMargin = Icons.dp(this, 10);
            col.addView(grid, glp);
        }

        setContentView(root);
    }

    private String safe(String key, String fallback) {
        String v = getIntent() == null ? null : getIntent().getStringExtra(key);
        return v == null ? fallback : v;
    }

    /** 原版：点一集弹「操作方式」——本地播放 / 外部播放 / 复制链接 */
    private void choose(final String epName, final String url) {
        Haptics.tap(this);
        final String full = safe("name", "") + " · " + epName;
        GlassDialog.make(this)
                .title("操作方式")
                .message(epName)
                .icon("play")
                .primary("本地播放", d -> playHere(epName, url, full))
                .secondary("外部播放", d -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW)
                                .setDataAndType(Uri.parse(url), "video/*"));
                    } catch (Exception e) {
                        Toast.makeText(this, "没有能播这个的应用", Toast.LENGTH_SHORT).show();
                    }
                })
                .tertiary("复制链接", d -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("播放链接", url));
                        Toast.makeText(this, "播放链接已复制", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    /**
     * 资源站给的是网页播放页（https://hd.kuktxu.com/play/xxx），不是媒体流，
     * 直接丢给播放器只会黑屏。先按原版那条链路解析成 m3u8 再播。
     */
    private void playHere(final String epName, final String page, final String full) {
        final TextView tip = Toast.makeText(this, "正在解析 " + epName + " …", Toast.LENGTH_SHORT);
        tip.show();
        new Thread(() -> {
            final String real = MovieApi.resolvePlay(page);
            Src.UI.post(() -> {
                if (isFinishing()) return;
                if (real == null || real.isEmpty()) {
                    GlassDialog.make(this)
                            .title("这条线路解析不出来")
                            .message("换一条线路再试，或者用「外部播放」丢给浏览器。")
                            .icon("spark")
                            .primary("知道了", d -> {
                            })
                            .show();
                    return;
                }
                Intent i = new Intent(this, PlayerActivity.class);
                i.putExtra(PlayerActivity.EXTRA_URL, real);
                i.putExtra(PlayerActivity.EXTRA_TITLE, full);
                startActivity(i);
            });
        }).start();
    }

    class EpAdapter extends RecyclerView.Adapter<EpVH> {
        @Override
        public EpVH onCreateViewHolder(ViewGroup p, int t) {
            EpVH h = new EpVH();
            GridLayoutManager.LayoutParams lp = new GridLayoutManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(MovieDetailsActivity.this, 38));
            lp.setMargins(Icons.dp(MovieDetailsActivity.this, 3), Icons.dp(MovieDetailsActivity.this, 3),
                    Icons.dp(MovieDetailsActivity.this, 3), Icons.dp(MovieDetailsActivity.this, 3));
            h.itemView.setLayoutParams(lp);
            return h;
        }

        @Override
        public void onBindViewHolder(EpVH h, int pos) {
            String[] e = eps.get(pos);
            h.name.setText(e[0]);
            h.itemView.setOnClickListener(v -> choose(e[0], e[1]));
        }

        @Override
        public int getItemCount() {
            return eps.size();
        }
    }

    class EpVH extends RecyclerView.ViewHolder {
        final TextView name;

        EpVH() {
            super(new FrameLayout(MovieDetailsActivity.this));
            name = Icons.label(MovieDetailsActivity.this, "", 11.5f, 0xE6FFFFFF);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(Icons.dp(MovieDetailsActivity.this, 4), 0,
                    Icons.dp(MovieDetailsActivity.this, 4), 0);
            GradientDrawable g = new GradientDrawable();
            g.setColor(0x14FFFFFF);
            g.setCornerRadius(Icons.dp(MovieDetailsActivity.this, 10));
            g.setStroke(Math.max(1, Icons.dp(MovieDetailsActivity.this, 0.8f)), 0x22FFFFFF);
            name.setBackground(g);
            Icons.press(name);
            ((FrameLayout) itemView).addView(name, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }
}