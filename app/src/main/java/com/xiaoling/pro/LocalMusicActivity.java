package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 本地音乐独立窗口：只扫描本 App 下载目录「下载/XiaoLingPro」里的音频，单独列表展示，点按直接播放。
 * 与在线搜索列表分离，不再混进首页结果。
 */
public class LocalMusicActivity extends AppCompatActivity {

    private static final int REQ_AUDIO = 72;

    private RecyclerView rv;
    private TextView emptyBox, loadingBox, tvCount;
    private final List<String[]> list = new ArrayList<>();
    private Adapter adapter;
    private BackdropVideo backdrop;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_local_music);
        backdrop = BackdropVideo.attach(this);

        rv = findViewById(R.id.rvLocal);
        emptyBox = findViewById(R.id.emptyBox);
        loadingBox = findViewById(R.id.loadingBox);
        tvCount = findViewById(R.id.tvCount);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        rv.setLayoutManager(new androidx.recyclerview.widget.GridLayoutManager(
                this, Adaptive.listColumns(this)));
        Adaptive.indentPage(this, 18);
        Touches.polish(rv);
        adapter = new Adapter();
        rv.setAdapter(adapter);

        ensurePermission();
    }

    private String audioPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            return android.Manifest.permission.READ_MEDIA_AUDIO;
        }
        return android.Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private void ensurePermission() {
        if (ContextCompat.checkSelfPermission(this, audioPermission())
                == PackageManager.PERMISSION_GRANTED) {
            scan();
        } else {
            requestPermissions(new String[]{audioPermission()}, REQ_AUDIO);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_AUDIO) return;
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) scan();
        else {
            loadingBox.setVisibility(View.GONE);
            emptyBox.setVisibility(View.VISIBLE);
            emptyBox.setText("没有音频读取权限，无法扫描下载目录。\n请到系统设置里允许后再打开本页。");
        }
    }

    private void scan() {
        loadingBox.setVisibility(View.VISIBLE);
        emptyBox.setVisibility(View.GONE);
        new Thread(() -> {
            List<String[]> scanned = LocalMusic.scan(this);
            runOnUiThread(() -> {
                list.clear();
                list.addAll(scanned);
                adapter.notifyDataSetChanged();
                loadingBox.setVisibility(View.GONE);
                tvCount.setText(list.size() + " 首");
                emptyBox.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
                if (list.isEmpty()) emptyBox.setText("下载目录还没有音频，先在解析页下载歌曲后回到这里。");
                MusicMeta.prefetchList(list, 8);
            });
        }).start();
    }

    private void playFrom(int position) {
        if (position < 0 || position >= list.size()) return;
        ArrayList<String> queue = new ArrayList<>();
        for (String[] s : list) queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
        Intent i = new Intent(this, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", position);
        startService(i);

        String[] cur = list.get(position);
        MusicStore.addHistory(this, cur[0], cur[1], cur[2]);
        AiMemory.recordSong(this, cur[0], cur[1], cur[2]);
        MusicMeta.prefetch(cur[0], cur[1], cur[2]);
        Toast.makeText(this, "正在播放：" + cur[1], Toast.LENGTH_SHORT).show();
    }

    private void openSheet(int position) {
        if (position < 0 || position >= list.size()) return;
        String[] s = list.get(position);
        boolean fav = MusicStore.isFavorite(this, s[0]);
        Sheet.show(this, s[1],
                new String[]{"heart", "list", "trash"},
                new String[]{fav ? "取消收藏" : "收藏", "打开播放器", "删除歌曲"},
                which -> {
                    if (which == 0) {
                        boolean added = MusicStore.toggleFavorite(this, s[0], s[1], s[2]);
                        Toast.makeText(this, added ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
                    } else if (which == 1) {
                        startActivity(new Intent(this, MusicPlayerActivity.class));
                    } else if (which == 2) {
                        confirmDelete(position);
                    }
                });
    }

    private void confirmDelete(int position) {
        String[] s = list.get(position);
        GlassDialog.make(this)
                .icon("trash")
                .accent(0xFFFF8A8A)
                .title("删除《" + s[1] + "》")
                .message("文件会一并从本机删除，收藏和播放记录也会清掉，删了找不回。")
                .secondary("取消", null)
                .primary("删除", d -> deleteSong(position))
                .show();
    }

    private void deleteSong(int position) {
        String[] s = list.get(position);
        boolean ok = LocalMusic.delete(this, s[0]);
        MusicStore.removeHistory(this, s[0]);
        MusicStore.removeFavorite(this, s[0]);
        if (ok) {
            list.remove(position);
            adapter.notifyDataSetChanged();
            tvCount.setText(list.size() + " 首");
            emptyBox.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
            if (list.isEmpty()) emptyBox.setText("下载目录还没有音频，先在解析页下载歌曲后回到这里。");
            Toast.makeText(this, "已删除《" + s[1] + "》", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "删除失败，文件可能已被移动或占用", Toast.LENGTH_SHORT).show();
        }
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
            View v = getLayoutInflater().inflate(R.layout.item_song, parent, false);
            return new VH(v);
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
}
