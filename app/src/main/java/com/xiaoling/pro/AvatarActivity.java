package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;

/**
 * 头像制作：原版工具页的第一格。
 * 选一张图 → 圆 / 圆角 / 方，加一圈边框，直接存成 512 的头像。
 */
public class AvatarActivity extends Activity {

    private static final int REQ_PICK = 4101;
    private static final int[] BORDER = {0xFFFFC9A5, 0xFFFFFFFF, 0xFF241A15, 0x00000000};
    private static final String[] BORDER_NAME = {"暖金", "纯白", "深墨", "无"};

    private Bitmap src;
    private Preview preview;
    private int shape = 1;   // 0 圆 1 圆角 2 方
    private int borderIdx = 0;
    private TextView tvNone;
    private LinearLayout borderRow;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        buildUi();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF14100E);
        root.setPadding(Icons.dp(this, 20), Icons.dp(this, 18), Icons.dp(this, 20), Icons.dp(this, 18));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        TextView title = Icons.label(this, "头像制作", 15f, 0xFFF7F0EB);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        title.setLayoutParams(tlp);
        top.addView(title);
        root.addView(top);
        setContentView(root);

        FrameLayout stage = new FrameLayout(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        stage.setLayoutParams(slp);
        preview = new Preview(this);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                Icons.dp(this, 260), Icons.dp(this, 260), Gravity.CENTER);
        preview.setLayoutParams(plp);
        stage.addView(preview);
        root.addView(stage);

        root.addView(label("形状"));
        LinearLayout shapes = new LinearLayout(this);
        shapes.setOrientation(LinearLayout.HORIZONTAL);
        String[] sn = {"圆形", "圆角", "方形"};
        for (int i = 0; i < sn.length; i++) {
            final int k = i;
            TextView c = pill(sn[i], i == shape);
            c.setOnClickListener(v -> {
                shape = k;
                preview.invalidate();
                paintRow(shapes, k);
                Haptics.tick(this);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = Icons.dp(this, 8);
            c.setLayoutParams(lp);
            shapes.addView(c);
        }
        root.addView(shapes);

        root.addView(label("边框"));
        borderRow = new LinearLayout(this);
        borderRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < BORDER.length; i++) {
            final int k = i;
            TextView c = pill(BORDER_NAME[i], i == borderIdx);
            c.setOnClickListener(v -> {
                borderIdx = k;
                preview.invalidate();
                paintRow(borderRow, k);
                if (tvNone != null) tvNone.setVisibility(View.GONE);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = Icons.dp(this, 8);
            c.setLayoutParams(lp);
            borderRow.addView(c);
        }
        root.addView(borderRow);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Icons.dp(this, 20);
        actions.setLayoutParams(alp);

        TextView pick = pill("换一张图", false);
        pick.setGravity(Gravity.CENTER);
        Icons.press(pick);
        pick.setOnClickListener(v -> pickImage());
        actions.addView(pick, new LinearLayout.LayoutParams(0,
                Icons.dp(this, 48), 1f));

        TextView save = new TextView(this);
        save.setText("保存头像");
        save.setTextSize(13);
        save.setTextColor(0xFF241A15);
        save.setGravity(Gravity.CENTER);
        Icons.bold(save);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 16));
        bg.setColor(0xFFFFC9A5);
        save.setBackground(bg);
        save.setClickable(true);
        Icons.press(save);
        save.setOnClickListener(v -> save());
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0,
                Icons.dp(this, 48), 1f);
        slp2.leftMargin = Icons.dp(this, 10);
        actions.addView(save, slp2);
        root.addView(actions);

        tvNone = Icons.label(this, "", 10f, 0x66F7F0EB);
        root.addView(tvNone);

        stage.post(this::pickImage);
    }

    private TextView label(String s) {
        TextView t = Icons.label(this, s, 10f, 0x73F7F0EB);
        t.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(this, 18);
        lp.bottomMargin = Icons.dp(this, 8);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView pill(String text, boolean on) {
        TextView t = Icons.label(this, text, 12f, on ? 0xFFFFC9A5 : 0xFFF7F0EB);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Icons.dp(this, 10), 0, Icons.dp(this, 10));
        t.setBackground(roundBg(on));
        t.setClickable(true);
        Icons.press(t);
        return t;
    }

    private android.graphics.drawable.GradientDrawable roundBg(boolean on) {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(Icons.dp(this, 15));
        g.setColor(on ? 0x2EFFC9A5 : 0x14FFFFFF);
        g.setStroke(Icons.dp(this, 0.8f), on ? 0x88FFC9A5 : 0x22FFFFFF);
        return g;
    }

    private void paintRow(LinearLayout row, int sel) {
        for (int i = 0; i < row.getChildCount(); i++) {
            TextView t = (TextView) row.getChildAt(i);
            boolean on = i == sel;
            t.setTextColor(on ? 0xFFFFC9A5 : 0xFFF7F0EB);
            t.setBackground(roundBg(on));
        }
    }

    private void pickImage() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开相册", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, o);
            if (in != null) in.close();
            int scale = 1;
            int max = Math.max(o.outWidth, o.outHeight);
            while (max / scale > 1600) scale *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = scale;
            InputStream in2 = getContentResolver().openInputStream(uri);
            Bitmap bmp = BitmapFactory.decodeStream(in2, null, o2);
            if (in2 != null) in2.close();
            if (bmp == null) {
                Toast.makeText(this, "这张图读不出来", Toast.LENGTH_SHORT).show();
                return;
            }
            src = bmp;
            preview.invalidate();
        } catch (Throwable t) {
            Toast.makeText(this, "读取失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void save() {
        if (src == null) {
            Toast.makeText(this, "先选一张图", Toast.LENGTH_SHORT).show();
            return;
        }
        int size = 512;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        drawInto(c, size, 0f, 0f, size, shape, borderIdx, src);
        String p = SaveUtil.saveImage(this, out, "avatar_" + System.currentTimeMillis());
        if (p == null) {
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
            return;
        }
        Haptics.done(this);
        GlassDialog.make(this).title("头像已保存").icon("check")
                .message("在相册的「小灵」文件夹里")
                .primary("分享", d -> SaveUtil.shareImage(this, out, "我的头像"))
                .secondary("知道了", null).show();
    }

    /** 预览和导出共用一套绘制，保证所见即所得 */
    static void drawInto(Canvas c, int size, float left, float top, float side,
                         int shape, int borderIdx, Bitmap src) {
        float radius;
        if (shape == 0) radius = side / 2f;
        else if (shape == 1) radius = side * 0.22f;
        else radius = side * 0.06f;

        // 先按短边裁一张正方形，再居中
        int sw = src.getWidth();
        int sh = src.getHeight();
        int cut = Math.min(sw, sh);
        RectF dst = new RectF(left, top, left + side, top + side);
        android.graphics.Rect srcRect = new android.graphics.Rect(
                (sw - cut) / 2, (sh - cut) / 2,
                (sw - cut) / 2 + cut, (sh - cut) / 2 + cut);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Path clip = new Path();
        clip.addRoundRect(dst, radius, radius, Path.Direction.CW);
        int save = c.save();
        c.clipPath(clip);
        c.drawBitmap(src, srcRect, dst, p);
        c.restoreToCount(save);

        int bc = BORDER[borderIdx % BORDER.length];
        if ((bc >>> 24) != 0) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(side * 0.028f);
            p.setColor(bc);
            RectF ring = new RectF(dst);
            ring.inset(p.getStrokeWidth() / 2f, p.getStrokeWidth() / 2f);
            c.drawRoundRect(ring, Math.max(0, radius - p.getStrokeWidth() / 2f),
                    Math.max(0, radius - p.getStrokeWidth() / 2f), p);
        }
    }

    private static final class Preview extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Preview(android.content.Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            Activity a = (Activity) getContext();
            float side = Math.min(getWidth(), getHeight());
            float left = (getWidth() - side) / 2f;
            float top = (getHeight() - side) / 2f;
            r.set(left - 12, top - 12, left + side + 12, top + side + 12);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1);
            p.setColor(0x1FFFFFFF);
            c.drawRoundRect(r, 28, 28, p);
            Bitmap b = ((AvatarActivity) a).src;
            if (b == null) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x14FFFFFF);
                c.drawRoundRect(new RectF(left, top, left + side, top + side), 24, 24, p);
                p.setColor(0x66F7F0EB);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(side * 0.09f);
                c.drawText("点这里选图", left + side / 2f, top + side / 2f, p);
                return;
            }
            drawInto(c, (int) side, left, top, side,
                    ((AvatarActivity) a).shape, ((AvatarActivity) a).borderIdx, b);
        }
    }
}