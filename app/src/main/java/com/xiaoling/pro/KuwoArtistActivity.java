package com.xiaoling.pro;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 酷我官方歌手频道：全部 / 华语 / 欧美 / 日韩 / 组合 + A-Z/# 首字母筛选，
 * 滑动到底自动翻页，直到官方 total。点进歌手加载他的全部歌曲。
 */
public class KuwoArtistActivity extends KuwoBaseActivity {

    private static final String[][] CATS = new String[][]{
            {"全部", "0"},
            {"华语", "11"},
            {"欧美", "13"},
            {"日韩", "12"},
            {"组合", "16"}
    };

    private final List<KuwoApi.Artist> items = new ArrayList<>();
    private RecyclerView rv;
    private Adapter adapter;
    private TextView tvSub, tvEmpty;
    private ProgressBar progress;
    private LinearLayout chipRow, chipRow2;
    private View chipScroll, chipScroll2;

    private String category = "0";
    private String prefix = "";
    private int pn = 1;
    private int total = 0;
    private boolean loading = false;
    private boolean hasMore = true;
    private int gen = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_list);
        attachBackdrop();

        ((TextView) findViewById(R.id.tvTitle)).setText("酷我歌手");
        tvSub = findViewById(R.id.tvSub);
        tvEmpty = findViewById(R.id.tvEmpty);
        progress = findViewById(R.id.progress);
        chipScroll = findViewById(R.id.chipScroll);
        chipScroll2 = findViewById(R.id.chipScroll2);
        chipRow = findViewById(R.id.chipRow);
        chipRow2 = findViewById(R.id.chipRow2);
        View playAll = findViewById(R.id.btnPlayAll);
        if (playAll != null) playAll.setVisibility(View.GONE);
        if (chipScroll != null) chipScroll.setVisibility(View.VISIBLE);
        if (chipScroll2 != null) chipScroll2.setVisibility(View.VISIBLE);

        findViewById(R.id.btnBack).setOnClickListener(v -> {
            Haptics.tap(this);
            finish();
        });

        tvEmpty.setText("正在加载酷我官方歌手…");
        tvEmpty.setVisibility(View.VISIBLE);
        tvEmpty.setOnClickListener(v -> {
            if (!loading) reload();
        });
        progress.setVisibility(View.VISIBLE);
        tvSub.setText("酷我官方歌手 · 正在加载…");

        rv = findViewById(R.id.rvList);
        int cols = Math.max(2, Adaptive.listColumns(this));
        rv.setLayoutManager(new GridLayoutManager(this, cols));
        Touches.polish(rv);
        adapter = new Adapter();
        rv.setAdapter(adapter);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy <= 0) return;
                if (recyclerView.canScrollVertically(1)) return;
                if (!loading && hasMore) loadMore(false);
            }
        });

        buildChips();
        loadMore(true);
    }

    private void buildChips() {
        if (chipRow != null) {
            chipRow.removeAllViews();
            for (String[] c : CATS) {
                final String id = c[1];
                KuwoUi.addChip(chipRow, c[0], id.equals(category), () -> {
                    if (id.equals(category) && prefix.isEmpty() && !items.isEmpty()) return;
                    category = id;
                    prefix = "";
                    resetAndLoad();
                });
            }
        }
        if (chipRow2 != null) {
            chipRow2.removeAllViews();
            KuwoUi.addChip(chipRow2, "全部", prefix.isEmpty(), () -> {
                if (prefix.isEmpty()) return;
                prefix = "";
                buildChips();
                resetAndLoad();
            });
            for (char ch = 'A'; ch <= 'Z'; ch++) {
                final String p = String.valueOf(ch);
                KuwoUi.addChip(chipRow2, p, p.equals(prefix), () -> {
                    if (p.equals(prefix)) return;
                    prefix = p;
                    buildChips();
                    resetAndLoad();
                });
            }
            KuwoUi.addChip(chipRow2, "#", "#".equals(prefix), () -> {
                if ("#".equals(prefix)) return;
                prefix = "#";
                buildChips();
                resetAndLoad();
            });
        }
    }

    private void resetAndLoad() {
        gen++;
        items.clear();
        if (adapter != null) adapter.notifyDataSetChanged();
        pn = 1;
        total = 0;
        hasMore = true;
        loading = false;
        tvEmpty.setText("正在加载酷我官方歌手…");
        tvEmpty.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        tvSub.setText("酷我官方歌手 · 正在加载…");
        buildChips();
        loadMore(true);
    }

    private void reload() {
        resetAndLoad();
    }

    private void loadMore(boolean reset) {
        if (dead || loading) return;
        if (!reset && !hasMore) return;
        loading = true;
        final int myGen = gen;
        final int nextPn = reset ? 1 : pn;
        final String cat = category;
        final String pre = prefix;
        bg(() -> {
            KuwoApi.Page<KuwoApi.Artist> page = KuwoApi.getArtists(cat, pre, nextPn, 20);
            if (dead) return;
            final KuwoApi.Page<KuwoApi.Artist> result = page;
            ui(() -> {
                if (myGen != gen) return;
                loading = false;
                progress.setVisibility(View.GONE);
                if (result.total > 0) total = result.total;
                if (result.items != null && !result.items.isEmpty()) {
                    int start = items.size();
                    items.addAll(result.items);
                    adapter.notifyItemRangeInserted(start, result.items.size());
                    pn = nextPn + 1;
                    hasMore = total <= 0 ? (result.items.size() >= 20) : (items.size() < total && result.items.size() >= 20);
                    tvEmpty.setVisibility(View.GONE);
                    updateSub();
                } else {
                    hasMore = false;
                    if (items.isEmpty()) {
                        tvEmpty.setText("没拉到酷我官方歌手，检查网络后点这里重试");
                        tvEmpty.setVisibility(View.VISIBLE);
                    }
                }
            });
        });
    }

    private void updateSub() {
        if (total > 0) {
            tvSub.setText("酷我官方歌手 · 已加载 " + items.size() + " / " + total + " 位");
        } else {
            tvSub.setText("酷我官方歌手 · 已加载 " + items.size() + " 位");
        }
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            ImageView cover;
            TextView name, sub;

            VH(View v) {
                super(v);
                cover = v.findViewById(R.id.ivCover);
                name = v.findViewById(R.id.tvName);
                sub = v.findViewById(R.id.tvSub);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_kuwo_card, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            final int pos = h.getAdapterPosition();
            if (pos < 0 || pos >= items.size()) return;
            KuwoApi.Artist a = items.get(pos);
            KuwoUi.cover(h.cover, a.pic, 16);
            h.name.setText(a.name);
            StringBuilder sb = new StringBuilder();
            if (a.musicNum > 0) sb.append("歌曲 ").append(a.musicNum);
            if (a.mvNum > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("MV ").append(a.mvNum);
            }
            if (sb.length() == 0) sb.append("酷我官方歌手");
            h.sub.setText(sb.toString());
            h.itemView.setOnClickListener(v -> {
                Haptics.tap(KuwoArtistActivity.this);
                startActivity(KuwoSongListActivity.intent(KuwoArtistActivity.this, "artist", a.id, a.name));
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
