package com.xiaoling.pro;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.ArrayList;
import java.util.List;

/**
 * 自建相册选择器。
 * 系统 ACTION_PICK/ACTION_GET_CONTENT 在国产 ROM 上经常被“文件管理器”抢走，
 * 所以这里直接读 MediaStore，自己做三列缩略图网格——这就是用户要的“相册”。
 * 选图片 / 选视频走同一个页面，靠 video=true 区分。
 */
public class GalleryPickerActivity extends AppCompatActivity {

    public static final String EXTRA_VIDEO = "video";

    private boolean video;
    private RecyclerView grid;
    private TextView hint;
    private final List<Uri> items = new ArrayList<>();
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        video = getIntent().getBooleanExtra(EXTRA_VIDEO, false);
        buildUi();
        if (hasPermission()) load();
        else requestPermissions(new String[]{needPermission()}, 7);
    }

    private String needPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return video ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_MEDIA_IMAGES;
        }
        return Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private boolean hasPermission() {
        return checkSelfPermission(needPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] perms, @NonNull int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == 7) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) load();
            else {
                // 不给权限也能用：退回系统选择器，至少能选到
                Toast.makeText(this, "没有相册权限，改用系统选择器", Toast.LENGTH_SHORT).show();
                Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                open.addCategory(Intent.CATEGORY_OPENABLE);
                open.setType(video ? "video/*" : "image/*");
                try {
                    startActivityForResult(open, 9);
                } catch (Exception e) {
                    finish();
                }
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 9) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                setResult(RESULT_OK, new Intent().setData(data.getData()));
            }
            finish();
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF17110F);
        root.setPadding(0, 0, 0, 0);

        // 顶栏
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Icons.dp(this, 12), Icons.dp(this, 16),
                Icons.dp(this, 16), Icons.dp(this, 8));

        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8),
                Icons.dp(this, 8), Icons.dp(this, 8));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = new TextView(this);
        title.setText(video ? "选择动态壁纸（视频）" : "选择图片");
        title.setTextColor(0xFFF7F0EB);
        title.setTextSize(17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = Icons.dp(this, 8);
        bar.addView(title, tlp);
        root.addView(bar);

        hint = new TextView(this);
        hint.setTextColor(0x88F0D6C6);
        hint.setTextSize(12);
        hint.setPadding(Icons.dp(this, 20), 0, Icons.dp(this, 20), Icons.dp(this, 10));
        hint.setText("点一张图直接设为壁纸");
        root.addView(hint);

        grid = new RecyclerView(this);
        grid.setLayoutManager(new GridLayoutManager(this, 3));
        grid.setClipToPadding(false);
        grid.setPadding(Icons.dp(this, 8), 0, Icons.dp(this, 8), Icons.dp(this, 20));
        adapter = new Adapter();
        grid.setAdapter(adapter);
        root.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void load() {
        items.clear();
        new Thread(() -> {
            Uri base = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED};
            Cursor c = null;
            try {
                c = getContentResolver().query(base, cols, null, null,
                        MediaStore.MediaColumns.DATE_ADDED + " DESC");
                if (c != null) {
                    int idCol = c.getColumnIndex(MediaStore.MediaColumns._ID);
                    while (c.moveToNext() && items.size() < 300) {
                        long id = c.getLong(idCol);
                        items.add(ContentUris.withAppendedId(base, id));
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) {
                    try {
                        c.close();
                    } catch (Exception ignored) {
                    }
                }
            }
            runOnUiThread(() -> {
                if (items.isEmpty()) {
                    hint.setText("相册里没找到" + (video ? "视频" : "图片") + "，点这里用系统选择器");
                    hint.setOnClickListener(v -> {
                        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        open.addCategory(Intent.CATEGORY_OPENABLE);
                        open.setType(video ? "video/*" : "image/*");
                        startActivityForResult(open, 9);
                    });
                } else {
                    hint.setText("共 " + items.size() + " 项 · 点一下直接使用");
                }
                adapter.notifyDataSetChanged();
            });
        }).start();
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            ImageView img;

            VH(View v) {
                super(v);
                img = (ImageView) v;
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ImageView iv = new ImageView(GalleryPickerActivity.this);
            int size = (getResources().getDisplayMetrics().widthPixels - Icons.dp(GalleryPickerActivity.this, 32)) / 3;
            iv.setLayoutParams(new ViewGroup.LayoutParams(size, size));
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(0x22FFFFFF);
            int m = Icons.dp(GalleryPickerActivity.this, 3);
            iv.setPadding(m, m, m, m);
            return new VH(iv);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            final Uri uri = items.get(position);
            Glide.with(GalleryPickerActivity.this)
                    .load(uri)
                    .transform(new RoundedCorners(Icons.dp(GalleryPickerActivity.this, 14)))
                    .override(400, 400)
                    .into(h.img);
            h.img.setOnClickListener(v -> {
                setResult(RESULT_OK, new Intent().setData(uri));
                finish();
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}