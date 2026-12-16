package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * 影视搜索 —— 逻辑照原版 MovieSearchActivity / MovieSearchFragment：
 * 顶上一条线路（原版是非凡 / 魔都 / 金鹰 / U酷，这里把实测能用的排前面），
 * 关键词交给各线路的苹果CMS接口（ac=detail&wd=片名&pg=页码），结果点进去是详情。
 *
 * 版式照原版（搜索框 + 线路按钮条 + 竖列表），配色是小灵的暗色玻璃。
 */
public class MovieSearchActivity extends Activity {

    public static final String EXTRA_KEYWORD = "keyword";

    private static final int BG = 0xFF12100E;
    private static final int TEXT = 0xFFF5EFE9;
    private static final int SUB = 0x8CFFFFFF;
    private static final int GREEN = 0xFF4CAF50;
    private static final int CARD = 0x14FFFFFF;

    private final List<MovieApi.Vod> data = new ArrayList<>();
    private int sourceIdx = 0;
    private int page = 0;
    private int pages = 1;
    private boolean loading = false;
    private String keyword = "";

    private EditText input;
    private RecyclerView rv;
    private TextView status;
    private final List<TextView> chips = new ArrayList<>();
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        getWindow().setStatusBarColor(BG);
        keyword = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_KEYWORD);
        if (keyword == null) keyword = "";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ── 顶栏：返回 + 输入框 + 搜索 ──
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 10), Src.statusBar(this) + Icons.dp(this, 6),
                Icons.dp(this, 12), Icons.dp(this, 4));

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        FrameLayout box = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x14FFFFFF);
        bg.setCornerRadius(Icons.dp(this, 20));
        bg.setStroke(Math.max(1, Icons.dp(this, 0.8f)), 0x1FFFFFFF);
        box.setBackground(bg);
        input = new EditText(this);
        input.setBackgroundColor(0x00000000);
        input.setHint("搜电影 / 电视剧");
        input.setHintTextColor(0x59FFFFFF);
        input.setTextColor(TEXT);
        input.setTextSize(13f);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), 0);
        input.setText(keyword);
        input.setOnEditorActionListener((v, actionId, e) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                search();
                return true;
            }
            return false;
        });
        box.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 40)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                Icons.dp(this, 40), 1f);
        blp.leftMargin = Icons.dp(this, 4);
        head.addView(box, blp);

        TextView go = Icons.label(this, "搜索", 12.5f, 0xFFFFFFFF);
        go.setGravity(Gravity.CENTER);
        GradientDrawable gb = new GradientDrawable();
        gb.setColor(GREEN);
        gb.setCornerRadius(Icons.dp(this, 20));
        go.setBackground(gb);
        Icons.bold(go);
        Icons.press(go);
        go.setOnClickListener(v -> search());
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                Icons.dp(this, 62), Icons.dp(this, 36));
        glp.leftMargin = Icons.dp(this, 8);
        head.addView(go, glp);
        root.addView(head);

        // ── 线路条 ──
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding(Icons.dp(this, 16), Icons.dp(this, 8), Icons.dp(this, 16), Icons.dp(this, 6));
        TextView label = Icons.label(this, "线路", 11.5f, 0x59FFFFFF);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.rightMargin = Icons.dp(this, 8);
        line.addView(label, llp);
        for (int i = 0; i < MovieApi.SOURCES.length; i++) {
            final int idx = i;
            TextView t = Icons.label(this, MovieApi.SOURCES[i].name, 12f, SUB);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Icons.dp(this, 13), Icons.dp(this, 6),
                    Icons.dp(this, 13), Icons.dp(this, 6));
            Icons.press(t);
            t.setOnClickListener(v -> {
                if (sourceIdx == idx) return;
                Haptics.tap(this);
                sourceIdx = idx;
                paintChips();
                if (!keyword.trim().isEmpty()) search();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Icons.dp(this, 7);
            line.addView(t, clp);
            chips.add(t);
        }
        hs.addView(line);
        root.addView(hs);

        // ── 结果列表 ──
        FrameLayout body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rv = new RecyclerView(this);
        rv.setClipToPadding(false);
        rv.setPadding(Icons.dp(this, 14), Icons.dp(this, 4), Icons.dp(this, 14), Icons.dp(this, 24));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new Adapter();
        rv.setAdapter(adapter);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy <= 0 || loading || page >= pages) return;
                LinearLayoutManager lm = (LinearLayoutManager) r.getLayoutManager();
                if (lm == null) return;
                if (lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 4) {
                    load(page + 1);
                }
            }
        });
        body.addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        status = Icons.label(this, "输入片名，挑一条线路开搜", 13f, SUB);
        status.setGravity(Gravity.CENTER);
        body.addView(status, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        setContentView(root);
        paintChips();
        if (!keyword.trim().isEmpty()) {
            search();
        }
    }

    private void paintChips() {
        for (int i = 0; i < chips.size(); i++) {
            TextView t = chips.get(i);
            boolean on = i == sourceIdx;
            t.setTextColor(on ? 0xFF10240F : SUB);
            t.getPaint().setFakeBoldText(on);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Icons.dp(this, 16));
            if (on) {
                g.setColor(GREEN);
            } else {
                g.setColor(CARD);
                g.setStroke(Math.max(1, Icons.dp(this, 0.8f)), 0x1FFFFFFF);
            }
            t.setBackground(g);
        }
    }

    private void search() {
        String k = input.getText() == null ? "" : input.getText().toString().trim();
        if (k.isEmpty()) {
            status.setText("先输入片名");
            status.setVisibility(View.VISIBLE);
            return;
        }
        keyword = k;
        input.clearFocus();
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null && im.isActive()) im.hideSoftInputFromWindow(input.getWindowToken(), 0);
        data.clear();
        adapter.notifyDataSetChanged();
        pages = 1;
        page = 0;
        loading = false;
        status.setText("正在搜索…");
        status.setVisibility(View.VISIBLE);
        load(1);
    }

    /** 照原版 MovieSearchFragment.load：ac=detail&wd=关键词&pg=页码 */
    private void load(final int p) {
        if (loading) return;
        loading = true;
        final MovieApi.Source src = MovieApi.SOURCES[sourceIdx];
        final String kw = keyword;
        new Thread(() -> {
            Object[] got = null;
            String err = null;
            try {
                got = MovieApi.search(src, kw, p);
            } catch (Exception e) {
                err = e.getMessage() == null ? "网络错误" : e.getMessage();
            }
            final Object[] res = got;
            final String why = err;
            Src.UI.post(() -> {
                if (isFinishing()) return;
                loading = false;
                if (!src.name.equals(MovieApi.SOURCES[sourceIdx].name)) return;
                if (res == null) {
                    status.setText("「" + src.name + "」这条线路没响应，换一条再试\n" + why);
                    status.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
                    return;
                }
                @SuppressWarnings("unchecked")
                List<MovieApi.Vod> list = (List<MovieApi.Vod>) res[0];
                pages = (Integer) res[1];
                page = p;
                if (list.isEmpty()) {
                    if (data.isEmpty()) {
                        status.setText("「" + src.name + "」没搜到《" + kw + "》\n换一条线路看看");
                        status.setVisibility(View.VISIBLE);
                    }
                    return;
                }
                int from = data.size();
                data.addAll(list);
                adapter.notifyItemRangeInserted(from, list.size());
                status.setVisibility(View.GONE);
            });
        }).start();
    }

    class Adapter extends RecyclerView.Adapter<VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
            VH h = new VH();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Icons.dp(MovieSearchActivity.this, 8);
            h.itemView.setLayoutParams(lp);
            return h;
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            MovieApi.Vod v = data.get(pos);
            h.name.setText(v.name);
            StringBuilder meta = new StringBuilder();
            if (!TextUtils.isEmpty(v.remarks)) meta.append(v.remarks);
            if (!TextUtils.isEmpty(v.typeName)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(v.typeName);
            }
            if (!TextUtils.isEmpty(v.year)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(v.year);
            }
            h.meta.setText(meta.length() == 0 ? "暂无信息" : meta.toString());

            String desc = v.content == null ? "" : v.content.replaceAll("<[^>]+>", "").trim();
            if (desc.isEmpty()) {
                h.desc.setVisibility(View.GONE);
            } else {
                h.desc.setVisibility(View.VISIBLE);
                h.desc.setText(desc);
            }

            h.cover.setImageDrawable(null);
            if (!TextUtils.isEmpty(v.pic)) {
                Glide.with(MovieSearchActivity.this)
                        .load(v.pic)
                        .apply(new RequestOptions().centerCrop())
                        .into(h.cover);
            }

            h.itemView.setOnClickListener(x -> {
                Haptics.tap(MovieSearchActivity.this);
                Intent i = new Intent(MovieSearchActivity.this, MovieDetailsActivity.class);
                i.putExtra("name", v.name);
                i.putExtra("content", v.content);
                i.putExtra("image", v.pic);
                i.putExtra("remarks", v.remarks);
                i.putExtra("pubdate", v.typeName);
                i.putExtra("playurl", v.playUrl);
                i.putExtra("playfrom", v.playFrom);
                i.putExtra("vodId", v.id);
                i.putExtra("sourceUrl", MovieApi.SOURCES[sourceIdx].base);
                startActivity(i);
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    class VH extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView name;
        final TextView meta;
        final TextView desc;

        VH() {
            super(new LinearLayout(MovieSearchActivity.this));
            LinearLayout card = (LinearLayout) itemView;
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setPadding(Icons.dp(MovieSearchActivity.this, 10), Icons.dp(MovieSearchActivity.this, 10),
                    Icons.dp(MovieSearchActivity.this, 10), Icons.dp(MovieSearchActivity.this, 10));
            card.setBackground(new GlassDrawable(card, Icons.dp(MovieSearchActivity.this, 18)));

            cover = new ImageView(MovieSearchActivity.this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable cg = new GradientDrawable();
            cg.setColor(0x1AFFFFFF);
            cg.setCornerRadius(Icons.dp(MovieSearchActivity.this, 10));
            cover.setBackground(cg);
            card.addView(cover, new LinearLayout.LayoutParams(
                    Icons.dp(MovieSearchActivity.this, 66), Icons.dp(MovieSearchActivity.this, 94)));

            LinearLayout col = new LinearLayout(MovieSearchActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = Icons.dp(MovieSearchActivity.this, 11);
            card.addView(col, clp);

            name = Icons.label(MovieSearchActivity.this, "", 14f, TEXT);
            Icons.bold(name);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(name);

            meta = Icons.label(MovieSearchActivity.this, "", 10.5f, 0xFF9BD3A8);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = Icons.dp(MovieSearchActivity.this, 3);
            col.addView(meta, mlp);

            desc = Icons.label(MovieSearchActivity.this, "", 10.5f, SUB);
            desc.setMaxLines(2);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            desc.setLineSpacing(Icons.dp(MovieSearchActivity.this, 2f), 1f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Icons.dp(MovieSearchActivity.this, 5);
            col.addView(desc, dlp);
        }
    }
}