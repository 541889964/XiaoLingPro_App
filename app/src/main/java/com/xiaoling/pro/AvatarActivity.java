package com.xiaoling.pro;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentValues;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 头像大全：严格照原版 tools.AvatarActivity——
 * 大标题「头像大全」+ 副标题「多种分类优质头像」+ 一排分类 tab + 三列方形头像墙。
 * 分类与列表都是原版那套 adesk 接口，滑到底继续加载，点开能看大图、能存。
 */
public class AvatarActivity extends Activity {

    private static final String CAT = "http://m.adesk.com/v1/avatar/category";
    private static final String LIST = "http://service.picasso.adesk.com/v1/avatar/avatar"
            + "?limit=30&adult=false&first=0&order=new";

    private static final int BG = 0xFFF3F4F6;
    private static final int TEXT = 0xFF111111;
    private static final int SUB = 0xFF757575;
    private static final int GREEN = 0xFF4CAF50;

    private final List<String[]> cats = new ArrayList<>();   // [_id, name]
    private final List<JSONObject> data = new ArrayList<>();
    private String cid = "";
    private int skip = 0;
    private boolean loading = false;
    private boolean ended = false;

    private Adapter adapter;
    private LinearLayout tabRow;
    private TextView empty;
    private RecyclerView rv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6), Icons.dp(this, 12), 0);

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = Icons.label(this, "头像大全", 21f, TEXT);
        Icons.bold(title);
        title.setIncludeFontPadding(false);
        titles.addView(title);
        TextView sub = Icons.label(this, "多种分类优质头像", 11.5f, SUB);
        sub.setIncludeFontPadding(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 4);
        titles.addView(sub, slp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        head.addView(titles, tlp);
        root.addView(head);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(Icons.dp(this, 16), Icons.dp(this, 10), Icons.dp(this, 8), Icons.dp(this, 4));
        hs.addView(tabRow);
        root.addView(hs);

        FrameLayout body = new FrameLayout(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = Icons.dp(this, 4);
        root.addView(body, blp);

        rv = new RecyclerView(this);
        rv.setClipToPadding(false);
        rv.setPadding(Icons.dp(this, 6), Icons.dp(this, 4), Icons.dp(this, 6), Icons.dp(this, 12));
        rv.setLayoutManager(new GridLayoutManager(this, 3));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        rv.setAdapter(adapter);
        body.addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        empty = Icons.label(this, "", 13f, SUB);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        body.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy <= 0 || loading || ended) return;
                GridLayoutManager lm = (GridLayoutManager) r.getLayoutManager();
                if (lm == null) return;
                if (lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 6
                        || !r.canScrollVertically(1)) {
                    loadMore();
                }
            }
        });

        setContentView(root);
        loadCats();
    }

    // ── 分类 ──
    private void loadCats() {
        Src.get(CAT, new Src.Cb() {
            @Override
            public void ok(String s) {
                try {
                    JSONObject o = new JSONObject(s);
                    JSONObject res = o.optJSONObject("res");
                    JSONArray arr = res == null ? null : res.optJSONArray("category");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject c = arr.getJSONObject(i);
                            cats.add(new String[]{c.optString("_id"), c.optString("name")});
                        }
                    }
                } catch (Exception ignored) {
                }
                paintTabs();
                if (!cats.isEmpty()) cid = cats.get(0)[0];
                paintTabs();
                reload();
            }

            @Override
            public void fail(String m) {
                empty.setText("分类拉不下来：" + m);
                empty.setVisibility(View.VISIBLE);
                reload();
            }
        });
    }

    private void paintTabs() {
        tabRow.removeAllViews();
        for (String[] c : cats) {
            final String id = c[0];
            boolean on = id.equals(cid);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.HORIZONTAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(Icons.dp(this, 14), Icons.dp(this, 7),
                    Icons.dp(this, 14), Icons.dp(this, 7));
            GradientDrawable cbg = new GradientDrawable();
            cbg.setCornerRadius(Icons.dp(this, 16));
            cbg.setColor(on ? GREEN : 0x14FFFFFF);
            if (!on) cbg.setStroke(Math.max(1, Icons.dp(this, 0.8f)), 0x1AFFFFFF);
            cell.setBackground(cbg);

            TextView tv = Icons.label(this, c[1], 13f, on ? 0xFFFFFFFF : 0xCCEDF2F7);
            if (on) Icons.bold(tv);
            tv.setIncludeFontPadding(false);
            cell.addView(tv);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Icons.dp(this, 8);
            cell.setLayoutParams(lp);

            Icons.press(cell);
            cell.setOnClickListener(v -> {
                if (id.equals(cid)) return;
                cid = id;
                paintTabs();
                reload();
            });
            tabRow.addView(cell);
        }
    }

    // ── 列表 ──
    private void reload() {
        skip = 0;
        ended = false;
        loading = false;
        data.clear();
        adapter.notifyDataSetChanged();
        empty.setVisibility(View.GONE);
        loadMore();
    }

    private void loadMore() {
        if (loading || ended) return;
        if (cid.isEmpty()) {
            empty.setText("没有分类可选");
            empty.setVisibility(View.VISIBLE);
            return;
        }
        loading = true;
        final int from = skip;
        Src.get(LIST + "&cid=" + cid + "&skip=" + from, new Src.Cb() {
            @Override
            public void ok(String s) {
                loading = false;
                int n = 0;
                try {
                    JSONObject o = new JSONObject(s);
                    JSONObject res = o.optJSONObject("res");
                    JSONArray arr = res == null ? null : res.optJSONArray("avatar");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            data.add(arr.getJSONObject(i));
                            n++;
                        }
                    }
                } catch (Exception ignored) {
                }
                skip = from + n;
                if (n < 30) ended = true;
                adapter.notifyDataSetChanged();
                if (data.isEmpty()) {
                    empty.setText("这个分类暂时没有图");
                    empty.setVisibility(View.VISIBLE);
                } else {
                    empty.setVisibility(View.GONE);
                }
            }

            @Override
            public void fail(String m) {
                loading = false;
                if (data.isEmpty()) {
                    empty.setText("列表连不上：" + m);
                    empty.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    /** thumb 后面挂着七牛的裁剪参数，去掉就是原图 */
    static String origin(String thumb) {
        if (thumb == null) return "";
        int i = thumb.indexOf("&imageMogr2");
        return i > 0 ? thumb.substring(0, i) : thumb;
    }

    static String pic(JSONObject o) {
        JSONArray u = o.optJSONArray("url");
        if (u != null && u.length() > 0) {
            String s = u.optString(0);
            if (!TextUtils.isEmpty(s)) return s;
        }
        return origin(o.optString("thumb"));
    }

    private void showBig(JSONObject o) {
        Haptics.tap(this);
        final String full = pic(o);
        Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(0xFF000000);

        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Glide.with(this).load(full).into(img);
        box.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Icons.dp(this, 10), Src.statusBar(this) + Icons.dp(this, 6), Icons.dp(this, 16), Icons.dp(this, 6));
        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFFFFFFF);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> d.dismiss());
        bar.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        box.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setPadding(Icons.dp(this, 20), Icons.dp(this, 10), Icons.dp(this, 20), Icons.dp(this, 26));
        TextView save = Icons.label(this, "保存到相册", 14f, 0xFFFFFFFF);
        save.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(GREEN);
        g.setCornerRadius(Icons.dp(this, 22));
        save.setBackground(g);
        Icons.bold(save);
        Icons.press(save);
        save.setOnClickListener(v -> saveImage(full));
        bottom.addView(save, new LinearLayout.LayoutParams(0, Icons.dp(this, 46), 1f));
        box.addView(bottom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setStatusBarColor(0xFF000000);
        }
        d.setOnDismissListener(x -> {
            try {
                Glide.with(getApplicationContext()).clear(img);
            } catch (Exception ignored) {
            }
        });
        d.show();
    }

    private void saveImage(final String url) {
        if (TextUtils.isEmpty(url)) {
            Toast.makeText(this, "这张没有原图地址", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "正在保存…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File tmp = File.createTempFile("av", ".img", getCacheDir());
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestProperty("User-Agent", Src.UA);
                c.setConnectTimeout(12000);
                c.setReadTimeout(20000);
                c.setInstanceFollowRedirects(true);
                InputStream in = c.getInputStream();
                FileOutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[16384];
                int read;
                while ((read = in.read(buf)) > 0) out.write(buf, 0, read);
                out.close();
                in.close();

                String name = "avatar_" + System.currentTimeMillis() + ".jpg";
                String where;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/XiaoLing");
                    Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) throw new Exception("建不了图库条目");
                    InputStream ti = new java.io.FileInputStream(tmp);
                    java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                    byte[] b2 = new byte[16384];
                    int r2;
                    while ((r2 = ti.read(b2)) > 0) os.write(b2, 0, r2);
                    os.close();
                    ti.close();
                    where = "Pictures/XiaoLing";
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_PICTURES), "XiaoLing");
                    if (!dir.exists()) dir.mkdirs();
                    File dst = new File(dir, name);
                    InputStream ti = new java.io.FileInputStream(tmp);
                    FileOutputStream os = new FileOutputStream(dst);
                    byte[] b2 = new byte[16384];
                    int r2;
                    while ((r2 = ti.read(b2)) > 0) os.write(b2, 0, r2);
                    os.close();
                    ti.close();
                    android.media.MediaScannerConnection.scanFile(this,
                            new String[]{dst.getAbsolutePath()}, null, null);
                    where = dst.getAbsolutePath();
                }
                tmp.delete();
                final String w = where;
                Src.UI.post(() -> Toast.makeText(this, "已存到 " + w, Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                Src.UI.post(() -> Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    // ── 网格 ──
    class Adapter extends RecyclerView.Adapter<Cell> {
        @NonNull
        @Override
        public Cell onCreateViewHolder(@NonNull ViewGroup p, int t) {
            return new Cell();
        }

        @Override
        public void onBindViewHolder(@NonNull Cell h, int pos) {
            JSONObject o = data.get(pos);
            Glide.with(AvatarActivity.this)
                    .load(o.optString("thumb"))
                    .apply(new RequestOptions()
                            .transform(new CenterCrop(),
                                    new RoundedCorners(Icons.dp(AvatarActivity.this, 10)))
                            .placeholder(0xFFE8E8E8))
                    .into(h.img);
            h.itemView.setOnClickListener(v -> showBig(data.get(h.getAdapterPosition())));
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    class Cell extends RecyclerView.ViewHolder {
        final ImageView img;

        Cell() {
            super(new FrameLayout(AvatarActivity.this));
            int w = getResources().getDisplayMetrics().widthPixels;
            int side = (w - Icons.dp(AvatarActivity.this, 12)) / 3;
            itemView.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, side));

            img = new ImageView(AvatarActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.setMargins(Icons.dp(AvatarActivity.this, 4), Icons.dp(AvatarActivity.this, 4),
                    Icons.dp(AvatarActivity.this, 4), Icons.dp(AvatarActivity.this, 4));
            ((FrameLayout) itemView).addView(img, lp);
        }
    }
}
