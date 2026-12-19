package com.xiaoling.pro;

import android.content.Intent;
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
 * 酷我官方 MV 频道：首播 / 华语 / 日韩 / 网络 / 欧美 / 现场 / 热舞 / 伤感 / 剧情，
 * 滑动到底自动翻页加载全量；点开时解析官方 mp4 地址，用内置播放器播放。
 */
public class KuwoMvActivity extends KuwoBaseActivity {

    private final List<KuwoApi.Mv> items = new ArrayList<>();
    private RecyclerView rv;
    private Adapter adapter;
    private TextView tvSub, tvEmpty;
    private ProgressBar progress;
    private LinearLayout chipRow;

    private String categoryId = KuwoApi.MV_CATEGORIES[0][1];
    private String categoryName = KuwoApi.MV_CATEGORIES[0][0];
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

        ((TextView) findViewById(R.id.tvTitle)).setText("酷我 MV");
        tvSub = findViewById(R.id.tvSub);
        tvEmpty = findViewById(R.id.tvEmpty);
        progress = findViewById(R.id.progress);
        View chipScroll = findViewById(R.id.chipScroll);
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

        tvEmpty.setText("正在加载酷我官方 MV…");
        tvEmpty.setVisibility(View.VISIBLE);
        tvEmpty.setOnClickListener(v -> {
            if (!loading) resetAndLoad();
        });
        progress.setVisibility(View.VISIBLE);
        tvSub.setText("酷我官方 MV · 正在加载…");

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
        if (chipRow == null) return;
        chipRow.removeAllViews();
        for (String[] cat : KuwoApi.MV_CATEGORIES) {
            final String name = cat[0];
            final String id = cat[1];
            KuwoUi.addChip(chipRow, name, id.equals(categoryId), () -> {
                if (id.equals(categoryId) && !items.isEmpty()) return;
                categoryId = id;
                categoryName = name;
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
        tvEmpty.setText("正在加载酷我官方 MV…");
        tvEmpty.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        tvSub.setText("酷我官方 MV · 正在加载…");
        buildChips();
        loadMore(true);
    }

    private void loadMore(boolean reset) {
        if (dead || loading) return;
        if (!reset && !hasMore) return;
        loading = true;
        final int myGen = gen;
        final int nextPn = reset ? 1 : pn;
        final String pid = categoryId;
        bg(() -> {
            KuwoApi.Page<KuwoApi.Mv> page = KuwoApi.getMvList(pid, nextPn, 20);
            if (dead) return;
            final KuwoApi.Page<KuwoApi.Mv> result = page;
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
                        tvEmpty.setText("没拉到酷我官方 MV，检查网络后点这里重试");
                        tvEmpty.setVisibility(View.VISIBLE);
                    }
                }
            });
        });
    }

    private void updateSub() {
        String head = "酷我官方 MV · " + categoryName;
        if (total > 0) {
            tvSub.setText(head + " · 已加载 " + items.size() + " / " + total + " 支");
        } else {
            tvSub.setText(head + " · 已加载 " + items.size() + " 支");
        }
    }

    private void playMv(KuwoApi.Mv mv) {
        if (mv == null || mv.id == null || mv.id.isEmpty()) return;
        KuwoUi.toast(this, "正在解析 MV 播放地址…");
        final String id = mv.id;
        final String title = mv.name + (mv.artist == null || mv.artist.isEmpty() ? "" : " - " + mv.artist);
        bg(() -> {
            String url = KuwoApi.getMvPlayUrl(id);
            if (dead) return;
            ui(() -> {
                if (url == null || url.isEmpty()) {
                    KuwoUi.toast(this, "这个 MV 暂时解析不到播放地址，换一个试试");
                    return;
                }
                Intent i = new Intent(this, VideoActivity.class);
                i.putExtra(VideoActivity.EXTRA_URL, url);
                i.putExtra(VideoActivity.EXTRA_TITLE, title);
                startActivity(i);
            });
        });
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
            KuwoApi.Mv mv = items.get(pos);
            KuwoUi.cover(h.cover, mv.pic, 16);
            h.name.setText(mv.name);
            StringBuilder sb = new StringBuilder();
            if (mv.artist != null && !mv.artist.isEmpty()) sb.append(mv.artist);
            String dur = KuwoUi.fmtDuration(mv.duration, mv.timeText);
            if (!dur.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(dur);
            }
            h.sub.setText(sb.toString());
            h.itemView.setOnClickListener(v -> {
                Haptics.tap(KuwoMvActivity.this);
                playMv(mv);
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
