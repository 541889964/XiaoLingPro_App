package com.xiaoling.pro;

import android.Manifest;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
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
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private final List<String[]> data = new ArrayList<>();
    private MyAdapter adapter;
    private EditText etInput;
    private LinearLayout playerBar;
    private TextView tvSongName, tvTime, btnPlayPause;
    private SeekBar seekBar;
    private WallpaperUtil wallpaperUtil;
    private BroadcastReceiver musicReceiver;
    private boolean dragging;

    private static final int REQ_PICK_IMAGE = 101, REQ_PICK_VIDEO = 102, REQ_NOTIFY = 103;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        PlayerView bgPlayer = findViewById(R.id.bgPlayer);
        ImageView bgImage = findViewById(R.id.bgImage);
        wallpaperUtil = new WallpaperUtil(this, bgPlayer, bgImage);

        etInput = findViewById(R.id.etInput);
        playerBar = findViewById(R.id.playerBar);
        tvSongName = findViewById(R.id.tvSongName);
        tvTime = findViewById(R.id.tvTime);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        seekBar = findViewById(R.id.seekBar);

        RecyclerView rv = findViewById(R.id.recyclerView);
        adapter = new MyAdapter();
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);

        findViewById(R.id.btnSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btnAuthor).setOnClickListener(v -> startActivity(new Intent(this, AuthorActivity.class)));
        findViewById(R.id.btnSetBg).setOnClickListener(v -> showBgChooser());
        findViewById(R.id.btnSearch).setOnClickListener(v -> doAction());

        btnPlayPause.setOnClickListener(v -> {
            Intent i = new Intent(this, MusicService.class);
            i.setAction("TOGGLE");
            startService(i);
        });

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

        // 悬浮歌词只在拿到权限后才起，否则 Android 8+ 会直接崩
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

    private void doAction() {
        String text = etInput.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, "输入歌名或粘贴抖音链接", Toast.LENGTH_SHORT).show();
            return;
        }
        if (text.contains("douyin.com") || text.contains("iesdouyin.com") || text.startsWith("http")) {
            parseVideo(text);
        } else {
            searchMusic(text);
        }
    }

    private void searchMusic(final String keyword) {
        Toast.makeText(this, "搜索中…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                final List<String[]> res = MusicApi.search(keyword);
                runOnUiThread(() -> {
                    data.clear();
                    data.addAll(res);
                    adapter.notifyDataSetChanged();
                    if (res.isEmpty()) {
                        Toast.makeText(this, "没搜到，换个关键词", Toast.LENGTH_SHORT).show();
                    }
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

    private void showBgChooser() {
        new AlertDialog.Builder(this)
                .setTitle("设置当前屏幕背景")
                .setItems(new String[]{"静态图片", "动态视频"},
                        (dialog, which) -> {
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

                if (name != null && !name.isEmpty()) {
                    playerBar.setVisibility(View.VISIBLE);
                    tvSongName.setText(name);
                    btnPlayPause.setText(playing ? "暂停" : "播放");
                }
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

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    class MyAdapter extends RecyclerView.Adapter<MyAdapter.VH> {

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
            h.s.setText(item[2]);

            h.itemView.setOnClickListener(v -> {
                playerBar.setVisibility(View.VISIBLE);
                tvSongName.setText(item[1]);
                Intent i = new Intent(MainActivity.this, MusicService.class);
                i.setAction("PLAY");
                i.putExtra("rid", item[0]);
                i.putExtra("name", item[1]);
                startService(i);
            });

            h.d.setOnClickListener(v -> {
                Toast.makeText(MainActivity.this, "开始下载 " + item[1], Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    try {
                        final String url = MusicApi.resolve(item[0]);
                        runOnUiThread(() -> DownloadUtil.download(MainActivity.this,
                                url, item[1] + ".mp3", "audio/mpeg", new DownloadUtil.Callback() {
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
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }
}