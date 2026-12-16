package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.Headers;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 影视大全 —— 逻辑照原版 MovieActivity：
 * 豆瓣六个 tab（国产剧 / 电影 / 综艺 / 动漫 / 韩剧 / 美剧），每页 30 条，往下翻页；
 * 点一张海报拿片名进「线路搜索」，搜索页里再选集、播放。
 *
 * 版式照原版（大标题 + 搜索 + 分类条 + 三列瀑布流海报 + 角标集数/评分），
 * 颜色是小灵自己的暗色液态玻璃。
 */
public class MovieActivity extends Activity {

    private static final int BG = 0xFF12100E;
    private static final int CARD = 0x14FFFFFF;
    private static final int TEXT = 0xFFF5EFE9;
    private static final int SUB = 0x8CFFFFFF;
    private static final int GREEN = 0xFF4CAF50;

    private final List<MovieApi.Poster> data = new ArrayList<>();
    private int tab = 0;
    private int pageStart = 0;
    private boolean loading = false;
    private boolean ended = false;

    private Adapter adapter;
    private RecyclerView rv;
    private TextView empty;
    private final List<TextView> chips = new ArrayList<>();
    private int cellW;
    private int gap;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        getWindow().setStatusBarColor(BG);

        int w = getResources().getDisplayMetrics().widthPixels;
        gap = Icons.dp(this, 6);
        cellW = (w - Icons.dp(this, 16) * 2 - gap * 2) / 3;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ── 顶栏：返回 + 影视大全 + 搜索 ──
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

        TextView title = Icons.label(this, "影视大全", 24f, TEXT);
        Icons.bold(title);
        title.setLetterSpacing(0.02f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);

        LinearLayout search = new LinearLayout(this);
        search.setGravity(Gravity.CENTER);
        search.setBackground(new GlassDrawable(search, Icons.dp(this, 20)));
        Icons.press(search);
        ImageView si = new ImageView(this);
        Icons.set(si, "search", 0xE6FFFFFF);
        search.addView(si, new LinearLayout.LayoutParams(Icons.dp(this, 20), Icons.dp(this, 20)));
        search.setOnClickListener(v -> {
            Haptics.tap(this);
            startActivity(new Intent(this, MovieSearchActivity.class));
        });
        head.addView(search, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        root.addView(head);

        // ── 六个分类胶囊 ──
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(Icons.dp(this, 16), Icons.dp(this, 12), Icons.dp(this, 16), Icons.dp(this, 6));
        for (int i = 0; i < MovieApi.TABS.length; i++) {
            final int idx = i;
            TextView t = Icons.label(this, MovieApi.TABS[i], 13f, SUB);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Icons.dp(this, 14), Icons.dp(this, 7),
                    Icons.dp(this, 14), Icons.dp(this, 7));
            Icons.press(t);
            t.setOnClickListener(v -> {
                if (tab == idx) return;
                Haptics.tap(this);
                tab = idx;
                paintChips();
                reload();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Icons.dp(this, 8);
            tabRow.addView(t, clp);
            chips.add(t);
        }
        hs.addView(tabRow);
        root.addView(hs);

        // ── 三列瀑布流 ──
        FrameLayout body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rv = new RecyclerView(this);
        rv.setClipToPadding(false);
        rv.setPadding(Icons.dp(this, 16), Icons.dp(this, 8), Icons.dp(this, 16), Icons.dp(this, 24));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        StaggeredGridLayoutManager lm =
                new StaggeredGridLayoutManager(3, StaggeredGridLayoutManager.VERTICAL);
        lm.setGapStrategy(StaggeredGridLayoutManager.GAP_HANDLING_MOVE_ITEMS_BETWEEN_SPANS);
        rv.setLayoutManager(lm);
        adapter = new Adapter();
        rv.setAdapter(adapter);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy <= 0 || loading || ended) return;
                StaggeredGridLayoutManager g = (StaggeredGridLayoutManager) r.getLayoutManager();
                if (g == null) return;
                int[] last = g.findLastVisibleItemPositions(null);
                int max = 0;
                for (int v : last) max = Math.max(max, v);
                if (max >= adapter.getItemCount() - 6 || !r.canScrollVertically(1)) loadMore();
            }
        });
        body.addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        empty = Icons.label(this, "正在取片单…", 13f, SUB);
        empty.setGravity(Gravity.CENTER);
        body.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        setContentView(root);
        paintChips();
        load();
    }

    private void paintChips() {
        for (int i = 0; i < chips.size(); i++) {
            TextView t = chips.get(i);
            boolean on = i == tab;
            t.setTextColor(on ? 0xFF10240F : SUB);
            t.getPaint().setFakeBoldText(on);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Icons.dp(this, 18));
            if (on) {
                g.setColor(GREEN);
            } else {
                g.setColor(CARD);
                g.setStroke(Math.max(1, Icons.dp(this, 0.8f)), 0x1FFFFFFF);
            }
            t.setBackground(g);
        }
    }

    private void reload() {
        data.clear();
        adapter.notifyDataSetChanged();
        pageStart = 0;
        ended = false;
        loading = false;
        rv.scrollToPosition(0);
        empty.setText("正在取片单…");
        empty.setVisibility(View.VISIBLE);
        load();
    }

    private void loadMore() {
        if (loading || ended) return;
        load();
    }

    /** 照原版 MovieFragment：page_start 每页 +30 */
    private void load() {
        if (loading) return;
        loading = true;
        final int start = pageStart;
        final int tabAt = tab;
        new Thread(() -> {
            List<MovieApi.Poster> got = null;
            String err = null;
            try {
                got = MovieApi.douban(tabAt, start);
            } catch (Exception e) {
                err = e.getMessage() == null ? "网络错误" : e.getMessage();
            }
            final List<MovieApi.Poster> list = got;
            final String why = err;
            Src.UI.post(() -> {
                if (isFinishing()) return;
                loading = false;
                if (tabAt != tab) return;          // 切了 tab，旧结果丢掉
                if (list == null) {
                    empty.setText("片单没拉下来：" + why);
                    empty.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
                    return;
                }
                if (list.isEmpty()) {
                    ended = true;
                    if (data.isEmpty()) {
                        empty.setText("这个分类暂时没有片");
                        empty.setVisibility(View.VISIBLE);
                    }
                    return;
                }
                pageStart = start + 30;
                int from = data.size();
                data.addAll(list);
                adapter.notifyItemRangeInserted(from, list.size());
                empty.setVisibility(View.GONE);
            });
        }).start();
    }

    static GlideUrl doubanImage(String url) {
        return new GlideUrl(url, new Headers() {
            @Override
            public Map<String, String> getHeaders() {
                Map<String, String> m = new HashMap<>();
                m.put("Referer", MovieApi.referer());
                m.put("User-Agent", MovieApi.ua());
                return m;
            }
        });
    }

    // ── 三列海报 ──
    class Adapter extends RecyclerView.Adapter<VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
            VH h = new VH();
            StaggeredGridLayoutManager.LayoutParams lp =
                    new StaggeredGridLayoutManager.LayoutParams(cellW,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(gap, 0, gap, Icons.dp(MovieActivity.this, 12));
            h.itemView.setLayoutParams(lp);
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            MovieApi.Poster it = data.get(pos);
            h.name.setText(it.title);

            float ratio = 1.42f;
            if (it.coverW > 0 && it.coverH > 0) {
                ratio = (float) it.coverH / (float) it.coverW;
            }
            ratio = Math.max(1.18f, Math.min(1.72f, ratio));
            int coverH = (int) (cellW * ratio);
            ViewGroup.LayoutParams ilp = h.cover.getLayoutParams();
            ilp.height = coverH;
            h.cover.setLayoutParams(ilp);
            FrameLayout.LayoutParams nlp = (FrameLayout.LayoutParams) h.name.getLayoutParams();
            nlp.topMargin = coverH + Icons.dp(MovieActivity.this, 6);
            h.name.setLayoutParams(nlp);

            String badge = "";
            if (it.episodes != null && !it.episodes.isEmpty()) badge = it.episodes;
            else if (it.rate != null && !it.rate.isEmpty()) badge = it.rate + "分";
            if (badge.isEmpty()) {
                h.badge.setVisibility(View.GONE);
            } else {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText(badge);
            }

            h.cover.setImageDrawable(null);
            if (!it.cover.isEmpty()) {
                Glide.with(MovieActivity.this)
                        .load(doubanImage(it.cover))
                        .apply(new RequestOptions().centerCrop())
                        .into(h.cover);
            }

            h.itemView.setOnClickListener(v -> {
                Haptics.tap(MovieActivity.this);
                Intent i = new Intent(MovieActivity.this, MovieSearchActivity.class);
                i.putExtra(MovieSearchActivity.EXTRA_KEYWORD, it.title);
                startActivity(i);
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    class VH extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView name;
        final TextView badge;

        VH() {
            super(new FrameLayout(MovieActivity.this));
            FrameLayout card = (FrameLayout) itemView;

            cover = new ImageView(MovieActivity.this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable cg = new GradientDrawable();
            cg.setColor(0x1AFFFFFF);
            cg.setCornerRadius(Icons.dp(MovieActivity.this, 14));
            cover.setBackground(cg);
            cover.setClipToOutline(true);
            cover.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(),
                            Icons.dp(MovieActivity.this, 14));
                }
            });
            card.addView(cover, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(MovieActivity.this, 150)));

            badge = Icons.label(MovieActivity.this, "", 9.5f, 0xFFFFFFFF);
            badge.setPadding(Icons.dp(MovieActivity.this, 6), Icons.dp(MovieActivity.this, 2),
                    Icons.dp(MovieActivity.this, 6), Icons.dp(MovieActivity.this, 2));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xB3000000);
            bg.setCornerRadius(Icons.dp(MovieActivity.this, 8));
            badge.setBackground(bg);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.START | Gravity.TOP;
            blp.topMargin = Icons.dp(MovieActivity.this, 6);
            blp.leftMargin = Icons.dp(MovieActivity.this, 6);
            card.addView(badge, blp);

            name = Icons.label(MovieActivity.this, "", 11.5f, 0xE6FFFFFF);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setLineSpacing(Icons.dp(MovieActivity.this, 1.2f), 1f);
            FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Icons.dp(MovieActivity.this, 156);
            card.addView(name, nlp);
        }
    }
}