
package com.xiaoling.pro;
import android.app.AlertDialog; import android.content.Intent; import android.net.Uri; import android.os.Bundle; import android.view.LayoutInflater; import android.view.View; import android.view.ViewGroup; import android.widget.*;
import androidx.appcompat.app.AppCompatActivity; import androidx.recyclerview.widget.LinearLayoutManager; import androidx.recyclerview.widget.RecyclerView;
import com.google.android.exoplayer2.ui.PlayerView; import java.util.ArrayList; import java.util.List;

public class MainActivity extends AppCompatActivity {
    private List<String[]> data = new ArrayList<>();
    private MyAdapter adapter;
    private EditText etInput; private LinearLayout playerBar;
    private WallpaperUtil wallpaperUtil;
    private static final int REQ_PICK_IMAGE = 101, REQ_PICK_VIDEO = 102;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b); setContentView(R.layout.activity_main);
        
        PlayerView bgPlayer = findViewById(R.id.bgPlayer); ImageView bgImage = findViewById(R.id.bgImage);
        wallpaperUtil = new WallpaperUtil(this, bgPlayer, bgImage);

        etInput = findViewById(R.id.etInput); playerBar = findViewById(R.id.playerBar);
        RecyclerView rv = findViewById(R.id.recyclerView); adapter = new MyAdapter();
        rv.setLayoutManager(new LinearLayoutManager(this)); rv.setAdapter(adapter);

        findViewById(R.id.btnSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btnAuthor).setOnClickListener(v -> startActivity(new Intent(this, AuthorActivity.class)));
        findViewById(R.id.btnSetBg).setOnClickListener(v -> showBgChooser());
        findViewById(R.id.btnSearch).setOnClickListener(v -> {
            String s = etInput.getText().toString();
            if(s.isEmpty()) return;
            if(s.contains("douyin.com")) parseVideo(s); else searchMusic(s);
        });
        findViewById(R.id.btnPlayPause).setOnClickListener(v -> {
            Intent i = new Intent(this, MusicService.class); i.setAction("TOGGLE"); startService(i);
        });
        
        startService(new Intent(this, LyricService.class));
    }

    private void showBgChooser() {
        new AlertDialog.Builder(this).setTitle("设置当前屏幕背景").setItems(new String[]{"静态图片", "动态视频"}, (dialog, which) -> {
            Intent intent = new Intent(Intent.ACTION_PICK); intent.setType(which == 0 ? "image/*" : "video/*");
            startActivityForResult(intent, which == 0 ? REQ_PICK_IMAGE : REQ_PICK_VIDEO);
        }).show();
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

    private void searchMusic(String kw) {
        new Thread(() -> { try { List<String[]> res = MusicApi.search(kw); runOnUiThread(() -> { data.clear(); data.addAll(res); adapter.notifyDataSetChanged(); }); } catch(Exception e) {} }).start();
    }

    private void parseVideo(String link) {
        new Thread(() -> { try { String videoUrl = DouyinParser.parse(link); runOnUiThread(() -> { DownloadUtil.download(this, videoUrl, "视频_" + System.currentTimeMillis() + ".mp4"); Toast.makeText(this, "已开始下载", Toast.LENGTH_SHORT).show(); }); } catch(Exception e) {} }).start();
    }

    @Override protected void onDestroy() { super.onDestroy(); if(wallpaperUtil != null) wallpaperUtil.release(); }

    class MyAdapter extends RecyclerView.Adapter<MyAdapter.VH> {
        class VH extends RecyclerView.ViewHolder { TextView n, s; ImageView d; VH(View v) { super(v); n=v.findViewById(R.id.tvName); s=v.findViewById(R.id.tvSinger); d=v.findViewById(R.id.btnDownload); } }
        public VH onCreateViewHolder(ViewGroup p, int t) { return new VH(LayoutInflater.from(p.getContext()).inflate(R.layout.item_song, p, false)); }
        public void onBindViewHolder(VH h, int pos) {
            String[] item = data.get(pos); h.n.setText(item[1]); h.s.setText(item[2]);
            h.itemView.setOnClickListener(v -> { playerBar.setVisibility(View.VISIBLE); Intent i = new Intent(MainActivity.this, MusicService.class); i.setAction("PLAY"); i.putExtra("rid", item[0]); i.putExtra("name", item[1]); startService(i); });
            h.d.setOnClickListener(v -> { DownloadUtil.download(MainActivity.this, MusicApi.getUrl(item[0]), item[1] + ".mp3"); Toast.makeText(MainActivity.this, "已下载", Toast.LENGTH_SHORT).show(); });
        }
        public int getItemCount() { return data.size(); }
    }
}
