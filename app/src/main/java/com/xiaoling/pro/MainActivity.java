package com.xiaoling.pro;

import android.Manifest;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.exoplayer2.ui.PlayerView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int MODE_HOME = 0, MODE_FAV = 1, MODE_HISTORY = 2, MODE_ME = 3;
    private static final int REQ_PICK_IMAGE = 101, REQ_PICK_VIDEO = 102, REQ_NOTIFY = 103;

    private final List<String[]> homeList = new ArrayList<>();
    private SongAdapter homeAdapter, favAdapter, historyAdapter;

    private EditText etInput;
    private LinearLayout playerBar, searchArea;
    private LinearLayout chipRow;
    private RecyclerView rvHome, rvFav, rvHistory;
    private View emptyView, scrollMe;
    private TextView tvEmpty, tvSongName, tvTime, tvLoop, btnPlayPause;
    private SeekBar seekBar;
    private TextView navHome, navFav, navMe;

    private WallpaperUtil wallpaperUtil;
    private BroadcastReceiver musicReceiver;
    private boolean dragging;
    private int mode = MODE_HOME;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        PlayerView bgPlayer = findViewById(R.id.bgPlayer);
        ImageView bgImage = findViewById(R.id.bgImage);
        wallpaperUtil = new WallpaperUtil(this, bgPlayer, bgImage);

        etInput = findViewById(R.id.etInput);
        searchArea = findViewById(R.id.searchArea);
        chipRow = findViewById(R.id.chipRow);
        playerBar = findViewById(R.id.playerBar);
        tvSongName = findViewById(R.id.tvSongName);
        tvTime = findViewById(R.id.tvTime);
        tvLoop = findViewById(R.id.tvLoop);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        seekBar = findViewById(R.id.seekBar);
        emptyView = findViewById(R.id.emptyView);
        tvEmpty = findViewById(R.id.tvEmpty);
        scrollMe = findViewById(R.id.scrollMe);
        navHome = findViewById(R.id.navHome);
        navFav = findViewById(R.id.navFav);
        navMe = findViewById(R.id.navMe);

        rvHome = findViewById(R.id.rvHome);
        rvFav = findViewById(R.id.rvFav);
        rvHistory = findViewById(R.id.rvHistory);

        homeAdapter = new SongAdapter(homeList, MODE_HOME);
        favAdapter = new SongAdapter(MusicStore.favorites(this), MODE_FAV);
        historyAdapter = new SongAdapter(MusicStore.history(this), MODE_HISTORY);

        rvHome.setLayoutManager(new LinearLayoutManager(this));
        rvHome.setAdapter(homeAdapter);
        rvFav.setLayoutManager(new LinearLayoutManager(this));
        rvFav.setAdapter(favAdapter);
        rvHistory.setLayoutManager(new LinearLayoutManager(this));
        rvHistory.setAdapter(historyAdapter);

        findViewById(R.id.btnAuthor).setOnClickListener(v -> startActivity(new Intent(this, AuthorActivity.class)));
        findViewById(R.id.btnSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btnSetBg).setOnClickListener(v -> showBgChooser());
        findViewById(R.id.btnSearch).setOnClickListener(v -> doAction());

        navHome.setOnClickListener(v -> setMode(MODE_HOME));
        navFav.setOnClickListener(v -> setMode(MODE_FAV));
        navMe.setOnClickListener(v -> setMode(MODE_ME));

        findViewById(R.id.meFav).setOnClickListener(v -> setMode(MODE_FAV));
        findViewById(R.id.meHistory).setOnClickListener(v -> setMode(MODE_HISTORY));
        findViewById(R.id.meAuthor).setOnClickListener(v -> startActivity(new Intent(this, AuthorActivity.class)));
        findViewById(R.id.meSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.meClear).setOnClickListener(v -> {
            MusicStore.clearKeywords(this);
            buildChips();
            Toast.makeText(this, "搜索缓存已清空", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.meLyric).setOnClickListener(v -> {
            if (LyricService.canOverlay(this)) {
                startService(new Intent(this, LyricService.class));
                Toast.makeText(this, "悬浮歌词已开启", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "去设置里打开悬浮窗权限", Toast.LENGTH_SHORT).show();
                startActivity(new Intent(this, SettingsActivity.class));
            }
        });

        btnPlayPause.setOnClickListener(v -> sendAction("TOGGLE"));
        findViewById(R.id.btnPrev).setOnClickListener(v -> sendAction("PREV"));
        findViewById(R.id.btnNext).setOnClickListener(v -> sendAction("NEXT"));
        tvLoop.setOnClickListener(v -> sendAction("LOOP"));
        tvSongName.setOnClickListener(v -> startActivity(new Intent(this, MusicPlayerActivity.class)));

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                dragging = false;
                Intent i = new Intent(MainActivity.this, MusicService.class);
                i.setAction("SEEK");
                i.putExtra("pos", (long) sb.getProgress());
                startService(i);
            }
        });

        buildChips();
        setMode(MODE_HOME);

        if (LyricService.canOverlay(this)) {
            startService(new Intent(this, LyricService.class));
        }
        requestNotifyPermission();
    }

    private void requestNotifyPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
    }

    // ==================== 模式切换 ====================
    private void setMode(int newMode) {
        mode = newMode;
        searchArea.setVisibility(newMode == MODE_HOME || newMode == MODE_FAV || newMode == MODE_HISTORY ? View.VISIBLE : View.GONE);
        rvHome.setVisibility(newMode == MODE_HOME ? View.VISIBLE : View.GONE);
        rvFav.setVisibility(newMode == MODE_FAV ? View.VISIBLE : View.GONE);
        rvHistory.setVisibility(newMode == MODE_HISTORY ? View.VISIBLE : View.GONE);
        scrollMe.setVisibility(newMode == MODE_ME ? View.VISIBLE : View.GONE);

        navHome.setTextColor(newMode == MODE_HOME ? 0xFF0A84FF : 0x8AFFFFFF);
        navFav.setTextColor(newMode == MODE_FAV ? 0xFF0A84FF : 0x8AFFFFFF);
        navMe.setTextColor(newMode == MODE_ME ? 0xFF0A84FF : 0x8AFFFFFF);
        navHome.setBackgroundResource(newMode == MODE_HOME ? R.drawable.bg_glass_pill : 0);
        navFav.setBackgroundResource(newMode == MODE_FAV ? R.drawable.bg_glass_pill : 0);
        navMe.setBackgroundResource(newMode == MODE_ME ? R.drawable.bg_glass_pill : 0);

        if (newMode == MODE_FAV) {
            favAdapter.replaceAll(MusicStore.favorites(this));
        } else if (newMode == MODE_HISTORY) {
            historyAdapter.replaceAll(MusicStore.history(this));
        }
        updateEmpty();
    }

    private RecyclerView currentRecycler() {
        if (mode == MODE_FAV) return rvFav;
        if (mode == MODE_HISTORY) return rvHistory;
        return rvHome;
    }

    private void updateEmpty() {
        boolean showEmpty;
        if (mode == MODE_ME) {
            emptyView.setVisibility(View.GONE);
            return;
        }
        if (mode == MODE_FAV) {
            showEmpty = favAdapter.getItemCount() == 0;
            tvEmpty.setText("还没有收藏，长按歌曲收藏");
        } else if (mode == MODE_HISTORY) {
            showEmpty = historyAdapter.getItemCount() == 0;
            tvEmpty.setText("还没有播放记录");
        } else {
            showEmpty = homeAdapter.getItemCount() == 0;
            tvEmpty.setText("搜首歌听听吧");
        }
        emptyView.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        currentRecycler().setVisibility(showEmpty ? View.GONE : View.VISIBLE);
    }

    // ==================== 搜索 / 解析 ====================
    private void doAction() {
        String text = etInput.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, "输入歌名或粘贴抖音链接", Toast.LENGTH_SHORT).show();
            return;
        }
        if (text.contains("douyin.com") || text.contains("iesdouyin.com") || text.startsWith("http")) {
            parseVideo(text);
        } else {
            MusicStore.addKeyword(this, text);
            buildChips();
            searchMusic(text);
        }
    }

    private void searchMusic(final String keyword) {
        Toast.makeText(this, "搜索中…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                final List<String[]> res = MusicApi.search(keyword);
                runOnUiThread(() -> {
                    homeList.clear();
                    homeList.addAll(res);
                    homeAdapter.notifyDataSetChanged();
                    setMode(MODE_HOME);
                    if (res.isEmpty()) {
                        tvEmpty.setText("没搜到，换个关键词试试");
                    }
                    updateEmpty();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "搜索失败，检查网络", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void parseVideo(final String text) {
        Toast.makeText(this, "解析中…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                final String[] r = DouyinParser.parse(text);
                runOnUiThread(() -> PlayerActivity.start(MainActivity.this, r[0], r[1]));
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "解析失败" : e.getMessage();
                runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void buildChips() {
        chipRow.removeAllViews();
        List<String> chips = new ArrayList<>();
        List<String> recent = MusicStore.keywords(this);
        chips.addAll(recent);
        for (String hot : Arrays.asList("周杰伦", "薛之谦", "林俊杰", "抖音热歌", "纯音乐")) {
            if (chips.size() >= 10) break;
            if (!chips.contains(hot)) chips.add(hot);
        }
        for (final String kw : chips) {
            TextView tv = new TextView(this);
            tv.setText(kw);
            tv.setTextSize(11);
            tv.setTextColor(0xCCFFFFFF);
            tv.setBackgroundResource(R.drawable.bg_glass_pill);
            int p = (int) (12 * getResources().getDisplayMetrics().density);
            tv.setPadding(p, p / 2, p, p / 2);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(p / 2);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> {
                etInput.setText(kw);
                etInput.setSelection(kw.length());
                searchMusic(kw);
            });
            chipRow.addView(tv);
        }
        if (chips.isEmpty()) {
            chipRow.setVisibility(View.GONE);
        } else {
            chipRow.setVisibility(View.VISIBLE);
        }
    }

    // ==================== 播放 ====================
    private void playFrom(List<String[]> list, int position) {
        if (list.isEmpty()) return;
        ArrayList<String> queue = new ArrayList<>();
        for (String[] s : list) {
            queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
        }
        Intent i = new Intent(this, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", position);
        startService(i);

        playerBar.setVisibility(View.VISIBLE);
        tvSongName.setText(list.get(position)[1]);
        MusicStore.addHistory(this, list.get(position)[0], list.get(position)[1], list.get(position)[2]);
    }

    private void sendAction(String action) {
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        startService(i);
    }

    private void showSongMenu(final List<String[]> list, final int position) {
        final String[] song = list.get(position);
        final boolean fav = MusicStore.isFavorite(this, song[0]);
        String[] items = new String[]{
                "播放", fav ? "取消收藏" : "收藏", "下载 MP3", "复制歌名", "分享"
        };
        new AlertDialog.Builder(this)
                .setTitle(song[1] + " - " + song[2])
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            playFrom(list, position);
                            break;
                        case 1: {
                            boolean added = MusicStore.toggleFavorite(this, song[0], song[1], song[2]);
                            Toast.makeText(this, added ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
                            favAdapter.replaceAll(MusicStore.favorites(this));
                            break;
                        }
                        case 2:
                            download(song);
                            break;
                        case 3:
                            copyText(song[1] + " - " + song[2]);
                            break;
                        case 4:
                            share(song);
                            break;
                        default:
                            break;
                    }
                })
                .show();
    }

    private void download(final String[] song) {
        Toast.makeText(this, "开始下载 " + song[1], Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                final String url = MusicApi.resolve(song[0]);
                runOnUiThread(() -> DownloadUtil.download(this, url,
                        song[1] + ".mp3", "audio/mpeg", new DownloadUtil.Callback() {
                            @Override
                            public void onDone(String path) {
                                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                                        "已保存到 " + path, Toast.LENGTH_LONG).show());
                            }

                            @Override
                            public void onError(String msg) {
                                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                                        "下载失败：" + msg, Toast.LENGTH_LONG).show());
                            }
                        }));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "拿不到播放地址，可能是 VIP 或已下架", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void copyText(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("song", text));
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
        }
    }

    private void share(String[] song) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, song[1] + " - " + song[2]);
        startActivity(Intent.createChooser(send, "分享歌曲"));
    }

    // ==================== 背景 ====================
    private void showBgChooser() {
        new AlertDialog.Builder(this)
                .setTitle("设置当前屏幕背景")
                .setItems(new String[]{"静态图片", "动态视频", "恢复默认"},
                        (dialog, which) -> {
                            if (which == 2) {
                                getSharedPreferences("wallpaper_prefs", MODE_PRIVATE).edit().clear().apply();
                                recreate();
                                return;
                            }
                            Intent intent = new Intent(Intent.ACTION_PICK);
                            intent.setType(which == 0 ? "image/*" : "video/*");
                            startActivityForResult(intent, which == 0 ? REQ_PICK_IMAGE : REQ_PICK_VIDEO);
                        })
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (requestCode == REQ_PICK_IMAGE) WallpaperUtil.setWallpaper(this, "image", uri.toString());
            else if (requestCode == REQ_PICK_VIDEO) WallpaperUtil.setWallpaper(this, "video", uri.toString());
            recreate();
        }
    }

    // ==================== 播放状态 ====================
    @Override
    protected void onStart() {
        super.onStart();
        musicReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String err = intent.getStringExtra("error");
                if (err != null) {
                    Toast.makeText(MainActivity.this, err, Toast.LENGTH_SHORT).show();
                    return;
                }
                String name = intent.getStringExtra("name");
                boolean playing = intent.getBooleanExtra("playing", false);
                long pos = intent.getLongExtra("pos", 0);
                long dur = intent.getLongExtra("dur", 0);
                int loop = intent.getIntExtra("loop", 0);

                if (name != null && !name.isEmpty()) {
                    playerBar.setVisibility(View.VISIBLE);
                    tvSongName.setText(name);
                    btnPlayPause.setText(playing ? "暂停" : "播放");
                }
                tvLoop.setText(loop == 1 ? "单曲" : (loop == 2 ? "随机" : "顺序"));
                if (!dragging) {
                    seekBar.setMax((int) Math.max(dur, 1));
                    seekBar.setProgress((int) pos);
                }
                tvTime.setText(fmt(pos) + " / " + fmt(dur));
            }
        };
        IntentFilter filter = new IntentFilter(MusicService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(musicReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(musicReceiver, filter);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (musicReceiver != null) {
            try {
                unregisterReceiver(musicReceiver);
            } catch (Exception ignored) {
            }
            musicReceiver = null;
        }
    }

    private String fmt(long ms) {
        long total = ms / 1000;
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (wallpaperUtil != null) wallpaperUtil.release();
    }

    // ==================== 列表 ====================
    class SongAdapter extends RecyclerView.Adapter<SongAdapter.VH> {

        private final List<String[]> data;
        private final int from;

        SongAdapter(List<String[]> data, int from) {
            this.data = data;
            this.from = from;
        }

        void replaceAll(List<String[]> list) {
            data.clear();
            data.addAll(list);
            notifyDataSetChanged();
            updateEmpty();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_song, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            final String[] item = data.get(position);
            h.n.setText(item[1]);
            h.s.setText(MusicStore.isFavorite(MainActivity.this, item[0]) ? "★ " + item[2] : item[2]);
            h.itemView.setOnClickListener(v -> playFrom(data, h.getAdapterPosition()));
            h.itemView.setOnLongClickListener(v -> {
                showSongMenu(data, h.getAdapterPosition());
                return true;
            });
            h.d.setOnClickListener(v -> download(item));
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class VH extends RecyclerView.ViewHolder {
            TextView n, s;
            ImageView d;

            VH(View v) {
                super(v);
                n = v.findViewById(R.id.tvName);
                s = v.findViewById(R.id.tvSinger);
                d = v.findViewById(R.id.btnDownload);
            }
        }
    }
}