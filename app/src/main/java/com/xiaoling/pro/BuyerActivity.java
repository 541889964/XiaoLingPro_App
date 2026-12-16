package com.xiaoling.pro;

import android.app.Activity;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 买家福利秀：照原版 activity_buyer_weifare——一张大图 + 底部「换一张 / 保存图片」。
 */
public class BuyerActivity extends Activity {

    /** 原版 EnumC0412.f844：suyanw 的买家秀接口，回 {"code":"200","imgurl":"..."} */
    private static final String API = "https://api.suyanw.cn/api/tbmjx.php?return=json";

    private static final int BG = 0xFFF3F4F6;
    private static final int TEXT = 0xFF111111;
    private static final int GREEN = 0xFF4CAF50;
    private static final int SUB = 0xFF757575;

    private ImageView img;
    private TextView tip;
    private String current;
    private int seq = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ── 标题 ──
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

        TextView title = Icons.label(this, "买家福利秀", 24f, TEXT);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);
        root.addView(head);

        TextView sub = Icons.label(this, "随机一张，喜欢就存下来", 12f, SUB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Icons.dp(this, 58);
        slp.topMargin = Icons.dp(this, 2);
        root.addView(sub, slp);

        // ── 图片卡 ──
        FrameLayout stage = new FrameLayout(this);
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        stageLp.setMargins(Icons.dp(this, 18), Icons.dp(this, 14), Icons.dp(this, 18), Icons.dp(this, 6));
        root.addView(stage, stageLp);

        FrameLayout card = new FrameLayout(this);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFFFFFFFF);
        cardBg.setCornerRadius(Icons.dp(this, 16));
        card.setBackground(cardBg);
        card.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        stage.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tip = Icons.label(this, "正在取一张图…", 13f, SUB);
        tip.setGravity(Gravity.CENTER);
        stage.addView(tip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        // ── 底部两个按钮 ──
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(Icons.dp(this, 18), Icons.dp(this, 6), Icons.dp(this, 18), Icons.dp(this, 18));

        TextView again = Icons.label(this, "换一张", 14f, GREEN);
        again.setGravity(Gravity.CENTER);
        GradientDrawable g1 = new GradientDrawable();
        g1.setColor(0xFFFFFFFF);
        g1.setStroke(Icons.dp(this, 1), 0x664CAF50);
        g1.setCornerRadius(Icons.dp(this, 22));
        again.setBackground(g1);
        Icons.bold(again);
        Icons.press(again);
        again.setOnClickListener(v -> {
            Haptics.tap(this);
            next();
        });
        bottom.addView(again, new LinearLayout.LayoutParams(0, Icons.dp(this, 44), 1f));

        TextView save = Icons.label(this, "保存图片", 14f, 0xFFFFFFFF);
        save.setGravity(Gravity.CENTER);
        GradientDrawable g2 = new GradientDrawable();
        g2.setColor(GREEN);
        g2.setCornerRadius(Icons.dp(this, 22));
        save.setBackground(g2);
        Icons.bold(save);
        Icons.press(save);
        save.setOnClickListener(v -> {
            Haptics.tap(this);
            saveImage();
        });
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0, Icons.dp(this, 44), 1f);
        slp2.leftMargin = Icons.dp(this, 12);
        bottom.addView(save, slp2);

        root.addView(bottom);
        setContentView(root);

        next();
    }

    private void next() {
        final int n = seq++;
        tip.setText("正在取一张图…");
        tip.setVisibility(View.VISIBLE);
        new Thread(() -> {
            String pic = null;
            String why = null;
            try {
                String json = Src.getSync(API + "&_=" + System.currentTimeMillis() + "&n=" + n);
                org.json.JSONObject o = new org.json.JSONObject(json);
                pic = o.optString("imgurl");
                if (pic == null || pic.isEmpty()) why = o.optString("msg", "接口没给图片地址");
            } catch (Exception e) {
                why = e.getMessage();
            }
            final String u = pic;
            final String err = why;
            Src.UI.post(() -> {
                if (isFinishing()) return;
                if (u == null || u.isEmpty()) {
                    tip.setText("这张没拉下来：" + err + "\n点「换一张」重试");
                    tip.setVisibility(View.VISIBLE);
                    return;
                }
                current = u;
                Glide.with(this)
                        .load(u)
                        .apply(new RequestOptions().transform(new CenterCrop(),
                                new RoundedCorners(Icons.dp(this, 10))))
                        .into(new com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>() {
                            @Override
                            public void onResourceReady(@androidx.annotation.NonNull android.graphics.drawable.Drawable d,
                                                        com.bumptech.glide.request.transition.Transition<? super android.graphics.drawable.Drawable> o) {
                                img.setImageDrawable(d);
                                tip.setVisibility(View.GONE);
                            }

                            @Override
                            public void onLoadCleared(android.graphics.drawable.Drawable d) {
                            }

                            @Override
                            public void onLoadFailed(android.graphics.drawable.Drawable d) {
                                tip.setText("图加载失败，点「换一张」");
                                tip.setVisibility(View.VISIBLE);
                            }
                        });
            });
        }).start();
    }

    private void saveImage() {
        if (current == null) {
            Toast.makeText(this, "还没取到图", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "正在保存…", Toast.LENGTH_SHORT).show();
        final String url = current;
        new Thread(() -> {
            try {
                File tmp = File.createTempFile("bq", ".img", getCacheDir());
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestProperty("User-Agent", Src.UA);
                c.setConnectTimeout(12000);
                c.setReadTimeout(20000);
                c.setInstanceFollowRedirects(true);
                c.connect();
                InputStream in = c.getInputStream();
                FileOutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[16384];
                int read;
                while ((read = in.read(buf)) > 0) out.write(buf, 0, read);
                out.close();
                in.close();

                String name = "xiaoling_" + System.currentTimeMillis() + ".jpg";
                String where;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/XiaoLing");
                    Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) throw new Exception("建不了图库条目");
                    InputStream ti = new java.io.FileInputStream(tmp);
                    OutputStream os = getContentResolver().openOutputStream(uri);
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
}
