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
 * 酷我官方歌单频道：最新 / 最热 / 官方全部标签歌单（主题、心情、场景、年代、曲风流派、语言），
 * 滑动到底自动翻页，一直加载到官方 total 为止。
 */
public class KuwoPlaylistActivity extends KuwoBaseActivity {

    private final List<KuwoApi.Playlist> items = new ArrayList<>();
    private final List<KuwoApi.TagGroup> tagGroups = new ArrayList<>();
    private RecyclerView rv;
    private Adapter adapter;
    private TextView tvSub, tvEmpty;
    private ProgressBar progress;
    private LinearLayout chipRow;
    private View chipScroll;

    private String mode = "new";
    private int pn = 1;
    private int total = 0;
    private boolean loading = false;
    private boolean hasMore = true;
    private int gen = 0;
    private boolean showEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_list);
        attachBackdrop();

        ((TextView) findViewById(R.id.tvTitle)).setText("酷我歌单");
        tvSub = findViewById(R.id.tvSub);
        tvEmpty = findViewById(R.id.tvEmpty);
        progress = findViewById(R.id.progress);
        chipScroll = findViewById(R.id.chipScroll);
        chipRow = findViewById(R.id.chipRow);
        View chipScroll2 = findViewById(R.id.chipScroll2);
        if (chipScroll2 != null) chipScroll2.setVisibility(View.GONE);
        View playAll = findViewById(R.id.btnPlayAll);
        if (playAll != null) playAll.setVisibility(View.GONE);
        if (chipScroll != null) chipScroll.setVisibility(View.VISIBLE);

        findViewById(R.id.btnBack).setOnClickListener(v -> {
            Haptics.tap(this);
            finish();
        });

        tvEmpty.setText("正在加载酷我官方歌单…");
        tvEmpty.setVisibility(View.VISIBLE);
        tvEmpty.setOnClickListener(v -> {
            if (!loading) reload();
        });
        progress.setVisibility(View.VISIBLE);
        tvSub.setText("酷我官方歌单 · 正在加载…");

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
        loadTags();
        loadMore(true);
    }

    private void loadTags() {
        bg(() -> {
            List<KuwoApi.TagGroup> groups = KuwoApi.getTagList();
            if (dead) return;
            ui(() -> {
                if (groups == null || groups.isEmpty()) return;
                tagGroups.clear();
                tagGroups.addAll(groups);
                buildChips();
            });
        });
    }

    private void buildChips() {
        if (chipRow == null) return;
        chipRow.removeAllViews();
        KuwoUi.addChip(chipRow, "最新", "new".equals(mode), () -> select("new"));
        KuwoUi.addChip(chipRow, "最热", "hot".equals(mode), () -> select("hot"));
        for (KuwoApi.TagGroup g : tagGroups) {
            if (g == null || g.tags == null) continue;
            for (KuwoApi.Tag t : g.tags) {
                String key = "tag:" + t.id;
                KuwoUi.addChip(chipRow, t.name, key.equals(mode), () -> select(key));
            }
        }
    }

    private void select(String key) {
        if (key == null) key = "new";
        if (key.equals(mode) && !items.isEmpty()) return;
        mode = key;
        gen++;
        items.clear();
        if (adapter != null) adapter.notifyDataSetChanged();
        pn = 1;
        total = 0;
        hasMore = true;
        loading = false;
        showEmpty = false;
        tvEmpty.setText("正在加载官方歌单…");
        tvEmpty.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        tvSub.setText("酷我官方歌单 · 正在加载…");
        buildChips();
        loadMore(true);
    }

    private void reload() {
        gen++;
        items.clear();
        if (adapter != null) adapter.notifyDataSetChanged();
        pn = 1;
        total = 0;
        hasMore = true;
        loading = false;
        showEmpty = false;
        tvEmpty.setText("正在加载官方歌单…");
        tvEmpty.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        loadMore(true);
    }

    private void loadMore(boolean reset) {
        if (dead || loading) return;
        if (!reset && !hasMore) return;
        loading = true;
        final int myGen = gen;
        final int nextPn = reset ? 1 : pn;
        final String myMode = mode;
        bg(() -> {
            KuwoApi.Page<KuwoApi.Playlist> page;
            if ("new".equals(myMode)) {
                page = KuwoApi.getRcmPlaylists("new", nextPn, 20);
            } else if ("hot".equals(myMode)) {
                page = KuwoApi.getRcmPlaylists("hot", nextPn, 20);
            } else if (myMode.startsWith("tag:")) {
                page = KuwoApi.getTagPlaylists(myMode.substring(4), nextPn, 20);
            } else {
                page = new KuwoApi.Page<>();
            }
            if (dead) return;
            final KuwoApi.Page<KuwoApi.Playlist> result = page;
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
                    hasMore = items.size() < total && result.items.size() >= 20;
                    if (total <= 0) hasMore = result.items.size() >= 20;
                    tvEmpty.setVisibility(View.GONE);
                    updateSub();
                } else {
                    hasMore = false;
                    if (items.isEmpty()) {
                        showEmpty = true;
                        tvEmpty.setText("没拉到酷我官方歌单，检查网络后点这里重试");
                        tvEmpty.setVisibility(View.VISIBLE);
                    }
                }
                if (items.isEmpty() && !showEmpty) {
                    tvEmpty.setText("这个分类暂时没有歌单，换一个标签试试");
                    tvEmpty.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    private void updateSub() {
        if (total > 0) {
            tvSub.setText("酷我官方歌单 · 已加载 " + items.size() + " / " + total + " 个歌单");
        } else {
            tvSub.setText("酷我官方歌单 · 已加载 " + items.size() + " 个歌单");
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
            KuwoApi.Playlist p = items.get(pos);
            KuwoUi.cover(h.cover, p.img, 16);
            h.name.setText(p.name);
            String sub = p.uname;
            if (p.total != null && !p.total.isEmpty()) {
                sub = sub.isEmpty() ? ("共 " + p.total + " 首") : (sub + " · " + p.total + " 首");
            }
            h.sub.setText(sub);
            h.itemView.setOnClickListener(v -> {
                Haptics.tap(KuwoPlaylistActivity.this);
                startActivity(KuwoSongListActivity.intent(KuwoPlaylistActivity.this, "playlist", p.id, p.name));
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
