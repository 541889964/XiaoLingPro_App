package com.xiaoling.pro;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 每日推荐页：展示当天 30 首，点单首从该首开始播，右上角一键播放全部。
 */
public class RecommendActivity extends AppCompatActivity {

    private RecyclerView rv;
    private TextView emptyBox, tvSub;
    private final List<String[]> list = new ArrayList<>();
    private Adapter adapter;
    private BackdropVideo backdrop;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_recommend);
        backdrop = BackdropVideo.attach(this);

        rv = findViewById(R.id.rvList);
        emptyBox = findViewById(R.id.emptyBox);
        tvSub = findViewById(R.id.tvSub);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnPlayAll).setOnClickListener(v -> playAll());

        rv.setLayoutManager(new androidx.recyclerview.widget.GridLayoutManager(
                this, Adaptive.listColumns(this)));
        Adaptive.indentPage(this, 18);
        Touches.polish(rv);
        adapter = new Adapter();
        rv.setAdapter(adapter);

        tvSub.setText(DailyRecommend.todayLabel() + " · " + ratioLine());
        load();
    }

    private String ratioLine() {
        int p = Math.round(ExclusiveAlgo.getRatio(this) * 100);
        return "个人 " + p + "% / 大众 " + (100 - p) + "%";
    }

    private void load() {
        List<String[]> cached = DailyRecommend.cached(this);
        if (!cached.isEmpty()) {
            fill(cached);
            return;
        }
        emptyBox.setText("正在为你挑选今天的歌…");
        DailyRecommend.ensure(this, songs -> fill(songs));
    }

    private void fill(List<String[]> songs) {
        list.clear();
        if (songs != null) list.addAll(songs);
        adapter.notifyDataSetChanged();
        boolean empty = list.isEmpty();
        emptyBox.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) emptyBox.setText("今天没挑到歌，检查一下网络再进来看");
        tvSub.setText(DailyRecommend.todayLabel() + " · " + list.size() + " 首 · " + ratioLine());
    }

    private void playAll() {
        if (list.isEmpty()) {
            Toast.makeText(this, "还没挑到歌，稍等一下", Toast.LENGTH_SHORT).show();
            return;
        }
        DailyRecommend.play(this, list);
        startActivity(new Intent(this, MusicPlayerActivity.class));
    }

    private void playFrom(int pos) {
        if (pos < 0 || pos >= list.size()) return;
        ArrayList<String> queue = new ArrayList<>();
        // 从选中这首开始：把队列旋转一下，播完自动接回前面的歌
        for (int i = pos; i < list.size(); i++) {
            String[] s = list.get(i);
            queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
        }
        for (int i = 0; i < pos; i++) {
            String[] s = list.get(i);
            queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
        }
        Intent i = new Intent(this, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", 0);
        startService(i);
        startActivity(new Intent(this, MusicPlayerActivity.class));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (backdrop != null) backdrop.resume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (backdrop != null) backdrop.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (backdrop != null) backdrop.release();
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

        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            return new VH(getLayoutInflater().inflate(R.layout.item_song, parent, false));
        }

        @Override
        public void onBindViewHolder(VH h, int position) {
            final int pos = h.getAdapterPosition();
            if (pos < 0 || pos >= list.size()) return;
            final String[] song = list.get(pos);

            Glass.apply(h.itemView, 18);
            Icons.set(h.cover, "music", 0xCCFFB387);
            CoverLoader.into(h.cover, song[0]);
            Icons.set(h.more, "more", 0x77AFC4D4);
            h.name.setText(song[1]);
            h.singer.setText(song[2]);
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
            return list.size();
        }
    }

    private void openSheet(int pos) {
        if (pos < 0 || pos >= list.size()) return;
        String[] s = list.get(pos);
        boolean fav = MusicStore.isFavorite(this, s[0]);
        Sheet.show(this, s[1],
                new String[]{"heart", "list"},
                new String[]{fav ? "取消收藏" : "收藏", "立即播放"},
                which -> {
                    if (which == 0) {
                        boolean added = MusicStore.toggleFavorite(this, s[0], s[1], s[2]);
                        Toast.makeText(this, added ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
                    } else {
                        playFrom(pos);
                    }
                });
    }
}