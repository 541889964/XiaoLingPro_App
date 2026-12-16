package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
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

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * 影视大全：照原版 activity_movie 的版式——大标题 + 搜索框 + 分类 tab + 三列封面网格。
 * 数据走苹果CMS接口，进页先拉分类，再按分类分页拉片。
 */
public class MovieActivity extends Activity {

    private static final String API = "https://jyzyapi.com/provide/vod/";
    private static final int BG = 0xFFF3F4F6;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GREEN = 0xFF4CAF50;
    private static final int TEXT = 0xFF111111;
    private static final int SUB = 0xFF757575;
    private static final int LINE = 0xFFE3E3E3;

    private final List<String[]> types = new ArrayList<>();   // [type_id, type_name]
    private final List<JSONObject> data = new ArrayList<>();
    private String typeId = "";
    private String keyword = "";
    private int page = 0;
    private boolean loading = false;
    private boolean ended = false;

    private Adapter adapter;
    private RecyclerView rv;
    private LinearLayout tabRow;
    private TextView empty;
    private EditText input;

    private int cellW;
    private int cellH;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        int w = getResources().getDisplayMetrics().widthPixels;
        cellW = (w - Icons.dp(this, 20)) / 3;
        cellH = cellW * 4 / 3;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ── 标题行 ──
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Icons.dp(this, 12);
        head.setPadding(pad, Src.statusBar(this) + Icons.dp(this, 6), pad, 0);

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = Icons.label(this, "影视大全", 24f, TEXT);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);

        ImageView refresh = new ImageView(this);
        Icons.set(refresh, "loop", SUB);
        refresh.setPadding(Icons.dp(this, 9), Icons.dp(this, 9), Icons.dp(this, 9), Icons.dp(this, 9));
        Icons.press(refresh);
        refresh.setOnClickListener(v -> {
            Haptics.tap(this);
            reload();
        });
        head.addView(refresh, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        root.addView(head);

        // ── 搜索行：圆角描边输入框 + 绿按钮 ──
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(Icons.dp(this, 20), Icons.dp(this, 10), Icons.dp(this, 20), Icons.dp(this, 6));

        FrameLayout box = new FrameLayout(this);
        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(WHITE);
        boxBg.setCornerRadius(Icons.dp(this, 20));
        boxBg.setStroke(Icons.dp(this, 1), LINE);
        box.setBackground(boxBg);

        input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(14f);
        input.setTextColor(TEXT);
        input.setHintTextColor(0xFF9E9E9E);
        input.setHint("搜索电影或电视剧");
        input.setBackground(null);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        input.setPadding(Icons.dp(this, 16), 0, Icons.dp(this, 14), 0);
        box.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 44)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, Icons.dp(this, 44), 1f);
        searchRow.addView(box, blp);

        input.setOnEditorActionListener((v, actionId, event) -> {
            doSearch();
            return true;
        });

        TextView go = Icons.label(this, "搜索", 14f, WHITE);
        go.setGravity(Gravity.CENTER);
        GradientDrawable goBg = new GradientDrawable();
        goBg.setColor(GREEN);
        goBg.setCornerRadius(Icons.dp(this, 20));
        go.setBackground(goBg);
        Icons.bold(go);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(Icons.dp(this, 72), Icons.dp(this, 44));
        glp.leftMargin = Icons.dp(this, 10);
        Icons.press(go);
        go.setOnClickListener(v -> doSearch());
        searchRow.addView(go, glp);
        root.addView(searchRow);

        // ── 分类 tab ──
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(Icons.dp(this, 10), Icons.dp(this, 4), Icons.dp(this, 10), 0);
        hs.addView(tabRow);
        root.addView(hs);

        // ── 网格 ──
        FrameLayout body = new FrameLayout(this);
        rv = new RecyclerView(this);
        rv.setClipToPadding(false);
        rv.setPadding(Icons.dp(this, 6), Icons.dp(this, 6), Icons.dp(this, 6), Icons.dp(this, 12));
        rv.setLayoutManager(new GridLayoutManager(this, 3));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        rv.setAdapter(adapter);
        body.addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(body, rlp);

        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy <= 0 || loading || ended) return;
                GridLayoutManager lm = (GridLayoutManager) r.getLayoutManager();
                if (lm == null) return;
                int last = lm.findLastVisibleItemPosition();
                if (last >= adapter.getItemCount() - 6 || !r.canScrollVertically(1)) loadPage();
            }
        });

        empty = Icons.label(this, "", 13f, SUB);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        body.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        setContentView(root);

        loadTypes();
    }

    private void doSearch() {
        keyword = input.getText().toString().trim();
        Haptics.tap(this);
        if (!keyword.isEmpty()) input.clearFocus();
        loadPageReset();
    }

    private void reload() {
        keyword = "";
        input.setText("");
        loadPageReset();
    }

    private void loadPageReset() {
        page = 0;
        ended = false;
        loading = false;
        data.clear();
        adapter.notifyDataSetChanged();
        empty.setVisibility(View.GONE);
        loadPage();
    }

    // ── 分类 ──
    private void loadTypes() {
        Src.get(API + "?ac=list", new Src.Cb() {
            @Override
            public void ok(String s) {
                try {
                    JSONObject o = new JSONObject(s);
                    JSONArray cl = o.optJSONArray("class");
                    if (cl != null) {
                        for (int i = 0; i < cl.length(); i++) {
                            JSONObject c = cl.getJSONObject(i);
                            types.add(new String[]{c.optString("type_id"), c.optString("type_name")});
                        }
                    }
                } catch (Exception ignored) {
                }
                paintTabs();
                typeId = types.isEmpty() ? "" : types.get(0)[0];
                paintTabs();
                loadPageReset();
            }

            @Override
            public void fail(String m) {
                paintTabs();
                loadPageReset();
            }
        });
    }

    private void paintTabs() {
        tabRow.removeAllViews();
        List<String[]> all = new ArrayList<>();
        all.add(new String[]{"", "全部"});
        all.addAll(types);
        for (String[] t : all) {
            final String id = t[0];
            boolean on = id.equals(typeId);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(Icons.dp(this, 10), Icons.dp(this, 8), Icons.dp(this, 10), Icons.dp(this, 6));

            TextView tv = Icons.label(this, t[1], 15f, on ? GREEN : SUB);
            if (on) Icons.bold(tv);
            cell.addView(tv);

            View line = new View(this);
            GradientDrawable lg = new GradientDrawable();
            lg.setColor(GREEN);
            lg.setCornerRadius(Icons.dp(this, 2));
            line.setBackground(lg);
            line.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    Icons.dp(this, 18), Icons.dp(this, 3));
            lp.topMargin = Icons.dp(this, 5);
            cell.addView(line, lp);

            Icons.press(cell);
            cell.setOnClickListener(v -> {
                if (id.equals(typeId) && keyword.isEmpty()) return;
                typeId = id;
                keyword = "";
                input.setText("");
                paintTabs();
                loadPageReset();
            });
            tabRow.addView(cell);
        }
    }

    // ── 列表 ──
    private void loadPage() {
        if (loading || ended) return;
        loading = true;
        int next = page + 1;
        StringBuilder u = new StringBuilder(API).append("?ac=detail&pg=").append(next);
        if (!typeId.isEmpty()) u.append("&t=").append(typeId);
        if (!keyword.isEmpty()) {
            try {
                u.append("&wd=").append(URLEncoder.encode(keyword, "UTF-8"));
            } catch (Exception ignored) {
            }
        }
        final String url = u.toString();

        Src.get(url, new Src.Cb() {
            @Override
            public void ok(String s) {
                loading = false;
                try {
                    JSONObject o = new JSONObject(s);
                    JSONArray list = o.optJSONArray("list");
                    int n = 0;
                    if (list != null) {
                        for (int i = 0; i < list.length(); i++) {
                            data.add(list.getJSONObject(i));
                            n++;
                        }
                    }
                    page = next;
                    if (n == 0) ended = true;
                    adapter.notifyDataSetChanged();
                    if (data.isEmpty()) {
                        empty.setText("没搜到，换个词或者换个分类");
                        empty.setVisibility(View.VISIBLE);
                    } else {
                        empty.setVisibility(View.GONE);
                    }
                } catch (Exception e) {
                    if (data.isEmpty()) {
                        empty.setText("接口没返回内容，点右上角刷新试试");
                        empty.setVisibility(View.VISIBLE);
                    }
                }
            }

            @Override
            public void fail(String m) {
                loading = false;
                if (data.isEmpty()) {
                    empty.setText("接口连不上：" + m);
                    empty.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    /** 苹果CMS 的播放串：来源用 $$$ 分开，集数用 # 分开，名字和地址用 $ 分开。 */
    static String firstM3u8(String play) {
        if (play == null || play.isEmpty()) return null;
        String fallback = null;
        String[] sources = play.split("\\$\\$\\$");
        for (String src : sources) {
            String[] eps = src.split("#");
            for (String ep : eps) {
                int i = ep.indexOf('$');
                if (i <= 0) continue;
                String u = ep.substring(i + 1).trim();
                if (u.startsWith("http")) {
                    if (u.contains(".m3u8")) return u;
                    if (fallback == null) fallback = u;
                }
            }
        }
        return fallback;
    }

    private void play(JSONObject item) {
        final String name = item.optString("vod_name", "播放");
        String u = firstM3u8(item.optString("vod_play_url"));
        if (u != null) {
            open(name, u);
            return;
        }
        // 列表里没带播放地址就按 id 再问一次
        String id = item.optString("vod_id");
        Toast.makeText(this, "正在取片源…", Toast.LENGTH_SHORT).show();
        Src.get(API + "?ac=detail&ids=" + id, new Src.Cb() {
            @Override
            public void ok(String s) {
                try {
                    JSONObject o = new JSONObject(s);
                    JSONArray list = o.optJSONArray("list");
                    if (list != null && list.length() > 0) {
                        String u2 = firstM3u8(list.getJSONObject(0).optString("vod_play_url"));
                        if (u2 != null) {
                            open(name, u2);
                            return;
                        }
                    }
                } catch (Exception ignored) {
                }
                Toast.makeText(MovieActivity.this, "这部暂时没有可播的源", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void fail(String m) {
                Toast.makeText(MovieActivity.this, "取片源失败：" + m, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void open(String name, String url) {
        Intent i = new Intent(this, VideoActivity.class);
        i.putExtra(VideoActivity.EXTRA_URL, url);
        i.putExtra(VideoActivity.EXTRA_TITLE, name);
        startActivity(i);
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
            h.name.setText(o.optString("vod_name"));
            String remark = o.optString("vod_remarks");
            if (TextUtils.isEmpty(remark)) remark = o.optString("type_name");
            h.badge.setText(remark);
            h.badge.setVisibility(TextUtils.isEmpty(remark) ? View.GONE : View.VISIBLE);
            Glide.with(MovieActivity.this)
                    .load(o.optString("vod_pic"))
                    .apply(new RequestOptions()
                            .transform(new CenterCrop(), new RoundedCorners(Icons.dp(MovieActivity.this, 8)))
                            .placeholder(0xFFE8E8E8))
                    .into(h.img);
            h.itemView.setOnClickListener(v -> {
                Haptics.tap(MovieActivity.this);
                play(data.get(h.getAdapterPosition()));
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    class Cell extends RecyclerView.ViewHolder {
        final ImageView img;
        final TextView badge;
        final TextView name;

        Cell() {
            super(new FrameLayout(MovieActivity.this));
            LinearLayout col = new LinearLayout(MovieActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Icons.dp(MovieActivity.this, 4), Icons.dp(MovieActivity.this, 4),
                    Icons.dp(MovieActivity.this, 4), Icons.dp(MovieActivity.this, 6));

            FrameLayout box = new FrameLayout(MovieActivity.this);
            img = new ImageView(MovieActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            box.addView(img, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            badge = Icons.label(MovieActivity.this, "", 10f, 0xFFFFFFFF);
            GradientDrawable bd = new GradientDrawable();
            bd.setColor(0xB3000000);
            bd.setCornerRadius(Icons.dp(MovieActivity.this, 4));
            badge.setBackground(bd);
            badge.setPadding(Icons.dp(MovieActivity.this, 5), Icons.dp(MovieActivity.this, 2),
                    Icons.dp(MovieActivity.this, 5), Icons.dp(MovieActivity.this, 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.TOP | Gravity.START;
            blp.leftMargin = Icons.dp(MovieActivity.this, 5);
            blp.topMargin = Icons.dp(MovieActivity.this, 5);
            box.addView(badge, blp);

            col.addView(box, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, cellH - Icons.dp(MovieActivity.this, 8)));

            name = Icons.label(MovieActivity.this, "", 12f, TEXT);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Icons.dp(MovieActivity.this, 6);
            nlp.leftMargin = Icons.dp(MovieActivity.this, 2);
            col.addView(name, nlp);

            ((FrameLayout) itemView).addView(col, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }
}
