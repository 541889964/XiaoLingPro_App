package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 酷我官方全量歌曲列表，三种来源共用：
 * mode=playlist —— 官方歌单，每页 100 首，按 total 循环拉完全部；
 * mode=rank     —— 官方榜单，一次拿整榜（通常 300 首）；
 * mode=artist   —— 歌手全部歌曲，每页 20 首，按 total 循环拉完全部。
 */
public class KuwoSongListActivity extends KuwoBaseActivity {

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_ID = "id";
    public static final String EXTRA_NAME = "name";

    private final List<KuwoApi.Song> songs = new ArrayList<>();
    private Adapter adapter;
    private TextView tvTitle, tvSub, tvEmpty, btnPlayAll;
    private ProgressBar progress;
    private String mode, id, title;
    private boolean loading = true;

    public static Intent intent(Context c, String mode, String id, String name) {
        Intent i = new Intent(c, KuwoSongListActivity.class);
        i.putExtra(EXTRA_MODE, mode);
        i.putExtra(EXTRA_ID, id == null ? "" : id);
        i.putExtra(EXTRA_NAME, name == null ? "" : name);
        return i;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_list);
        attachBackdrop();

        mode = getIntent().getStringExtra(EXTRA_MODE);
        id = getIntent().getStringExtra(EXTRA_ID);
        title = getIntent().getStringExtra(EXTRA_NAME);
        if (mode == null) mode = "playlist";
        if (id == null) id = "";
        if (title == null) title = "";
        if (title.isEmpty()) {
            if ("rank".equals(mode)) title = "酷我排行榜";
            else if ("artist".equals(mode)) title = "歌手歌曲";
            else title = "酷我官方歌单";
        }

        tvTitle = findViewById(R.id.tvTitle);
        tvSub = findViewById(R.id.tvSub);
        tvEmpty = findViewById(R.id.tvEmpty);
        btnPlayAll = findViewById(R.id.btnPlayAll);
        progress = findViewById(R.id.progress);
        View chipScroll = findViewById(R.id.chipScroll);
        View chipScroll2 = findViewById(R.id.chipScroll2);
        if (chipScroll != null) chipScroll.setVisibility(View.GONE);
        if (chipScroll2 != null) chipScroll2.setVisibility(View.GONE);

        tvTitle.setText(title);
        tvSub.setText("正在拉取酷我官方数据…");
        tvEmpty.setText("正在加载酷我官方全量歌曲…");
        tvEmpty.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);

        findViewById(R.id.btnBack).setOnClickListener(v -> {
            Haptics.tap(this);
            finish();
        });

        RecyclerView rv = findViewById(R.id.rvList);
        rv.setLayoutManager(new GridLayoutManager(this, Adaptive.listColumns(this)));
        Touches.polish(rv);
        adapter = new Adapter();
        rv.setAdapter(adapter);

        btnPlayAll.setOnClickListener(v -> {
            if (songs.isEmpty()) {
                KuwoUi.toast(this, "还没拉到歌曲，稍等一下");
                return;
            }
            Haptics.tap(this);
            KuwoApi.play(this, songs, 0, true);
        });

        tvEmpty.setOnClickListener(v -> {
            if (!loading && songs.isEmpty()) recreate();
        });

        load();
    }

    private void load() {
        final String m = mode;
        final String theId = id;
        bg(() -> {
            if ("rank".equals(m)) {
                List<KuwoApi.Song> all = KuwoApi.getBangSongs(theId);
                if (dead) return;
                ui(() -> {
                    if (all.isEmpty()) {
                        loading = false;
                        progress.setVisibility(View.GONE);
                        tvEmpty.setText("这个榜单没拉到歌曲，检查网络后点这里重试");
                        tvEmpty.setVisibility(View.VISIBLE);
                        return;
                    }
                    appendPage(all, all.size());
                    loading = false;
                    progress.setVisibility(View.GONE);
                    updateSub(songs.size(), songs.size());
                });
                return;
            }

            int total = -1;
            int loaded = 0;
            int maxPage = "artist".equals(m) ? 300 : 200;
            for (int pn = 1; pn <= maxPage; pn++) {
                if (dead) return;
                if ("playlist".equals(m)) {
                    KuwoApi.Page<KuwoApi.Song> page = KuwoApi.getPlaylistInfo(theId, pn, 100);
                    if (pn == 1) total = page.total;
                    if (page.items.isEmpty()) break;
                    final List<KuwoApi.Song> pageItems = page.items;
                    final int t = total;
                    final int finalLoaded = loaded + pageItems.size();
                    loaded = finalLoaded;
                    ui(() -> {
                        if (loading && t > 0) {
                            // 第一页马上给个总数，用户能看到官方到底有多少首
                        }
                        appendPage(pageItems, t);
                    });
                    if (total > 0 && loaded >= total) break;
                } else {
                    KuwoApi.Page<KuwoApi.Song> page = KuwoApi.getArtistSongs(theId, pn);
                    if (pn == 1) total = page.total;
                    if (page.items.isEmpty()) break;
                    final List<KuwoApi.Song> pageItems = page.items;
                    final int t = total;
                    loaded += pageItems.size();
                    ui(() -> appendPage(pageItems, t));
                    if (total > 0 && loaded >= total) break;
                    if (page.items.size() < 20 && total <= 0) break;
                }
            }
            final int finalLoaded = loaded;
            final int finalTotal = total;
            ui(() -> {
                loading = false;
                progress.setVisibility(View.GONE);
                if (songs.isEmpty()) {
                    tvEmpty.setText("没拉到酷我官方歌曲，检查网络后点这里重试");
                    tvEmpty.setVisibility(View.VISIBLE);
                } else {
                    updateSub(finalLoaded, finalTotal);
                }
            });
        });
    }

    private void appendPage(List<KuwoApi.Song> page, int total) {
        if (page == null || page.isEmpty()) return;
        int start = songs.size();
        songs.addAll(page);
        if (adapter != null) adapter.notifyItemRangeInserted(start, page.size());
        loading = true;
        tvEmpty.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        btnPlayAll.setVisibility(View.VISIBLE);
        btnPlayAll.setText("播放全部 (" + songs.size() + ")");
        updateSub(songs.size(), total);
    }

    private void updateSub(int loaded, int total) {
        String head;
        if ("rank".equals(mode)) head = "酷我官方榜单";
        else if ("artist".equals(mode)) head = "酷我官方歌手";
        else head = "酷我官方歌单";
        if (total > 0) {
            String tail = loading ? "，继续加载中…" : (loaded >= total ? "（全部）" : "");
            tvSub.setText(head + " · 已加载 " + loaded + " / " + total + " 首" + tail);
        } else {
            tvSub.setText(head + " · 已加载 " + loaded + " 首"
                    + (loading ? "，继续加载中…" : ""));
        }
    }

    private void playFrom(int pos) {
        if (pos < 0 || pos >= songs.size()) return;
        KuwoApi.play(this, songs, pos, true);
    }

    private void openSheet(int pos) {
        if (pos < 0 || pos >= songs.size()) return;
        KuwoApi.Song s = songs.get(pos);
        boolean fav = MusicStore.isFavorite(this, s.rid);
        Sheet.show(this, s.name,
                new String[]{"heart", "list"},
                new String[]{fav ? "取消收藏" : "收藏", "立即播放"},
                which -> {
                    if (which == 0) {
                        boolean added = MusicStore.toggleFavorite(this, s.rid, s.name, s.artist);
                        KuwoUi.toast(this, added ? "已收藏" : "已取消收藏");
                    } else {
                        playFrom(pos);
                    }
                });
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            ImageView cover, more;
            TextView name, singer, index;

            VH(View v) {
                super(v);
                cover = v.findViewById(R.id.ivCover);
                more = v.findViewById(R.id.btnMore);
                name = v.findViewById(R.id.tvName);
                singer = v.findViewById(R.id.tvSinger);
                index = v.findViewById(R.id.tvIndex);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_song, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            final int pos = h.getAdapterPosition();
            if (pos < 0 || pos >= songs.size()) return;
            KuwoApi.Song song = songs.get(pos);
            Glass.apply(h.itemView, 18);
            Icons.set(h.cover, "music", 0xCCFFB387);
            CoverLoader.into(h.cover, song.rid);
            Icons.set(h.more, "more", 0x77AFC4D4);
            h.name.setText(song.name);
            h.singer.setText(song.artist);
            h.index.setText(String.format(Locale.US, "%02d", pos + 1));
            h.itemView.setOnClickListener(v -> playFrom(h.getAdapterPosition()));
            h.itemView.setOnLongClickListener(v -> {
                openSheet(h.getAdapterPosition());
                return true;
            });
            h.more.setOnClickListener(v -> openSheet(h.getAdapterPosition()));
            Icons.press(h.itemView);
        }

        @Override
        public int getItemCount() {
            return songs.size();
        }
    }
}