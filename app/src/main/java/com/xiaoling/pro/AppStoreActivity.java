package com.xiaoling.pro;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 在线软件库：直接对接「蛋蛋分享库」的服务端（app.dfxkk.com）。
 *
 * 排行接口 /download-ranking/page 支持 period（day 日榜 / week 周榜 / all 总榜）
 * 和 categoryId（/download-ranking/categories 拿分类），一页 20 个，总共 2200 多个应用。
 * 列表里的名称、图标、体积、下载量、名次全部是服务端原样数据，不是本地编的。
 */
public class AppStoreActivity extends Activity {

    private static final String BASE = "http://app.dfxkk.com";
    private static final String PATH_RANK = "/download-ranking/page";
    private static final String PATH_CATS = "/download-ranking/categories";
    private static final int PAGE = 20;

    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build();
    private final List<JSONObject> all = new ArrayList<>();
    private final List<JSONObject> shown = new ArrayList<>();
    private final List<String[]> cats = new ArrayList<>();

    private LinearLayout listBox;
    private ScrollView scroll;
    private TextView hint;
    private EditText search;
    private LinearLayout periodRow;
    private LinearLayout catRow;
    private String period = "all";
    private int catId = 0;
    private int page = 1;
    private int pages = 1;
    private int total = 0;
    private boolean loading = false;
    private String query = "";
    private int seq = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        buildUi();
        loadCats();
        reload();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0C0A09);
        root.setPadding(Icons.dp(this, 16), Icons.dp(this, 14), Icons.dp(this, 16), 0);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = Icons.label(this, "软件库", 14f, 0xFFF7F0EB);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        title.setLayoutParams(tlp);
        top.addView(title);

        TextView web = Icons.label(this, "原站", 11.5f, 0xFFFFC9A5);
        web.setPadding(Icons.dp(this, 12), Icons.dp(this, 7), Icons.dp(this, 12), Icons.dp(this, 7));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Icons.dp(this, 14));
        g.setColor(0x2EFFC9A5);
        g.setStroke(Icons.dp(this, 0.8f), 0x88FFC9A5);
        web.setBackground(g);
        web.setClickable(true);
        Icons.press(web);
        web.setOnClickListener(v -> ToolsPanel.openUrl(this, "https://ddfxk.app"));
        top.addView(web);
        root.addView(top);

        search = new EditText(this);
        search.setHint("搜名字（在当前列表里找）");
        search.setSingleLine(true);
        search.setTextColor(0xFFF7F0EB);
        search.setHintTextColor(0x59F7F0EB);
        search.setTextSize(13f);
        search.setBackground(new GlassDrawable(search, Icons.dp(this, 24)));
        search.setPadding(Icons.dp(this, 18), Icons.dp(this, 12),
                Icons.dp(this, 18), Icons.dp(this, 12));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 12);
        search.setLayoutParams(slp);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int aft) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString().trim();
                filter();
            }
        });
        root.addView(search);

        // 榜单：日 / 周 / 总
        periodRow = new LinearLayout(this);
        periodRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Icons.dp(this, 10);
        periodRow.setLayoutParams(plp);
        String[][] periods = {{"总榜", "all"}, {"日榜", "day"}, {"周榜", "week"}};
        for (String[] p : periods) {
            TextView c = chip(p[0], p[1].equals(period));
            c.setOnClickListener(v -> {
                if (p[1].equals(period)) return;
                period = p[1];
                catId = 0;
                refreshChipStyles();
                reload();
            });
            periodRow.addView(c);
        }
        root.addView(periodRow);

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Icons.dp(this, 8);
        hs.setLayoutParams(hlp);
        catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(catRow);
        root.addView(hs);

        hint = Icons.label(this, "正在取榜单…", 11.5f, 0x73F7F0EB);
        hint.setPadding(Icons.dp(this, 4), Icons.dp(this, 12), 0, Icons.dp(this, 6));
        root.addView(hint);

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            View child = scroll.getChildAt(0);
            if (child == null || loading) return;
            if (y + scroll.getHeight() >= child.getHeight() - Icons.dp(this, 220)) {
                if (page < pages) loadPage(page + 1, false);
            }
        });
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, 0, 0, Icons.dp(this, 24));
        scroll.addView(listBox);
        root.addView(scroll);

        setContentView(root);
    }

    private TextView chip(String text, boolean on) {
        TextView c = Icons.label(this, text, 11f, on ? 0xFF1A1412 : 0xCCF7F0EB);
        c.setPadding(Icons.dp(this, 14), Icons.dp(this, 7),
                Icons.dp(this, 14), Icons.dp(this, 7));
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(Icons.dp(this, 15));
        if (on) {
            d.setColor(0xFFFFC9A5);
        } else {
            d.setColor(0x1FFFFFFF);
            d.setStroke(Icons.dp(this, 0.7f), 0x33FFFFFF);
        }
        c.setBackground(d);
        c.setClickable(true);
        Icons.press(c);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Icons.dp(this, 8);
        c.setLayoutParams(lp);
        return c;
    }

    private void refreshChipStyles() {
        if (periodRow != null) {
            String[] keys = {"all", "day", "week"};
            for (int i = 0; i < periodRow.getChildCount() && i < keys.length; i++) {
                TextView c = (TextView) periodRow.getChildAt(i);
                styleChip(c, keys[i].equals(period));
            }
        }
        if (catRow != null) {
            for (int i = 0; i < catRow.getChildCount(); i++) {
                Object tag = catRow.getChildAt(i).getTag();
                int id = tag instanceof Integer ? (Integer) tag : 0;
                styleChip((TextView) catRow.getChildAt(i), id == catId);
            }
        }
    }

    private void styleChip(TextView c, boolean on) {
        c.setTextColor(on ? 0xFF1A1412 : 0xCCF7F0EB);
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(Icons.dp(this, 15));
        if (on) {
            d.setColor(0xFFFFC9A5);
        } else {
            d.setColor(0x1FFFFFFF);
            d.setStroke(Icons.dp(this, 0.7f), 0x33FFFFFF);
        }
        c.setBackground(d);
    }

    private void loadCats() {
        new Thread(() -> {
            List<String[]> got = new ArrayList<>();
            try {
                JSONObject o = new JSONObject(get(BASE + PATH_CATS));
                JSONArray a = o.optJSONArray("data");
                if (a != null) {
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject c = a.optJSONObject(i);
                        if (c == null) continue;
                        got.add(new String[]{String.valueOf(c.optInt("id")), c.optString("title")});
                    }
                }
            } catch (Throwable ignore) {
            }
            runOnUiThread(() -> {
                if (isFinishing() || catRow == null) return;
                cats.clear();
                cats.addAll(got);
                catRow.removeAllViews();
                TextView allChip = chip("全部", catId == 0);
                allChip.setTag(0);
                allChip.setOnClickListener(v -> {
                    if (catId == 0) return;
                    catId = 0;
                    refreshChipStyles();
                    reload();
                });
                catRow.addView(allChip);
                for (String[] c : cats) {
                    final int id = Integer.parseInt(c[0]);
                    TextView t = chip(c[1], false);
                    t.setTag(id);
                    t.setOnClickListener(v -> {
                        if (catId == id) return;
                        catId = id;
                        refreshChipStyles();
                        reload();
                    });
                    catRow.addView(t);
                }
            });
        }).start();
    }

    private void reload() {
        page = 1;
        pages = 1;
        total = 0;
        all.clear();
        shown.clear();
        if (listBox != null) listBox.removeAllViews();
        loadPage(1, true);
    }

    private void loadPage(int p, boolean first) {
        if (loading) return;
        loading = true;
        final int my = ++seq;
        if (first && hint != null) {
            hint.setVisibility(View.VISIBLE);
            hint.setText("正在取榜单…");
        }
        new Thread(() -> {
            List<JSONObject> got = new ArrayList<>();
            int pg = pages;
            int tt = total;
            String err = "";
            try {
                String u = BASE + PATH_RANK + "?pageNum=" + p + "&pageSize=" + PAGE
                        + "&period=" + period + (catId > 0 ? "&categoryId=" + catId : "");
                JSONObject root = new JSONObject(get(u));
                JSONObject data = root.optJSONObject("data");
                if (data != null) {
                    JSONArray rec = data.optJSONArray("records");
                    if (rec != null) {
                        for (int i = 0; i < rec.length(); i++) {
                            JSONObject o = rec.optJSONObject(i);
                            if (o != null) got.add(o);
                        }
                    }
                    pg = data.optInt("pages", 1);
                    tt = data.optInt("total", got.size());
                }
            } catch (Throwable t) {
                err = t.getClass().getSimpleName();
            }
            final List<JSONObject> res = got;
            final int fpg = pg, ftt = tt;
            final String fe = err;
            runOnUiThread(() -> {
                loading = false;
                if (my != seq || isFinishing()) return;
                if (res.isEmpty() && fe.isEmpty() && p == 1) {
                    hint.setVisibility(View.VISIBLE);
                    hint.setText("这个榜单暂时是空的，换个分类看看");
                    return;
                }
                if (!fe.isEmpty() && p == 1) {
                    hint.setVisibility(View.VISIBLE);
                    hint.setText("取不到数据（" + fe + "），点这里重试");
                    hint.setOnClickListener(v -> reload());
                    return;
                }
                if (!fe.isEmpty()) {
                    hint.setVisibility(View.VISIBLE);
                    hint.setText("下一页没拿到，往下滑再试");
                    return;
                }
                page = p;
                pages = fpg;
                total = ftt;
                all.addAll(res);
                hint.setVisibility(View.GONE);
                filter();
            });
        }).start();
    }

    private void filter() {
        shown.clear();
        if (query.isEmpty()) {
            shown.addAll(all);
        } else {
            String q = query.toLowerCase(Locale.ROOT);
            for (JSONObject o : all) {
                if (o.optString("name").toLowerCase(Locale.ROOT).contains(q)) shown.add(o);
            }
        }
        render();
    }

    private void render() {
        if (listBox == null) return;
        listBox.removeAllViews();
        for (int i = 0; i < shown.size(); i++) {
            final JSONObject o = shown.get(i);
            listBox.addView(card(o, i));
        }
        if (shown.isEmpty() && !query.isEmpty()) {
            TextView t = Icons.label(this, "这个列表里没找到「" + query + "」\n往下滑多加载几页再搜", 11.5f, 0x66F7F0EB);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Icons.dp(this, 30), 0, Icons.dp(this, 30));
            listBox.addView(t);
        }
        if (!shown.isEmpty() && page < pages) {
            TextView more = Icons.label(this, "往下滑，还有 " + (total - all.size()) + " 个", 10.5f, 0x59F7F0EB);
            more.setGravity(Gravity.CENTER);
            more.setPadding(0, Icons.dp(this, 8), 0, Icons.dp(this, 8));
            listBox.addView(more);
        }
    }

    private View card(final JSONObject o, int idx) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Icons.dp(this, 10), Icons.dp(this, 10),
                Icons.dp(this, 12), Icons.dp(this, 10));
        r.setBackground(new GlassDrawable(r, Icons.dp(this, 18)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Icons.dp(this, 8);
        r.setLayoutParams(lp);

        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Icons.dp(this, 46), Icons.dp(this, 46));
        ilp.rightMargin = Icons.dp(this, 11);
        icon.setLayoutParams(ilp);
        try {
            com.bumptech.glide.Glide.with(this)
                    .load(o.optString("icon"))
                    .placeholder(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                            new int[]{0x33FFC9A5, 0x22FFFFFF}))
                    .into(icon);
        } catch (Throwable ignore) {
            Icons.set(icon, "layers", 0x66F7F0EB);
        }
        if (icon.getDrawable() == null) Icons.set(icon, "layers", 0x66F7F0EB);
        r.addView(icon);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView n = Icons.label(this, o.optString("name"), 12.5f, 0xFFF7F0EB);
        n.setMaxLines(1);
        n.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(n);
        String meta = o.optString("size") + "　·　" + down(o.optLong("down"))
                + (o.optString("categoryTitle").isEmpty() ? "" : "　·　" + o.optString("categoryTitle"));
        TextView m = Icons.label(this, meta, 9.5f, 0x73F7F0EB);
        m.setMaxLines(1);
        m.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(m);
        r.addView(col);

        int rank = o.optInt("rank", 0);
        if (rank >= 1 && rank <= 30) {
            TextView badge = Icons.label(this, "#" + rank, 10f,
                    rank <= 3 ? 0xFFFFC9A5 : 0x66F7F0EB);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = Icons.dp(this, 8);
            badge.setLayoutParams(blp);
            r.addView(badge);
        }

        Icons.press(r);
        r.setOnClickListener(v -> detail(o));
        return r;
    }

    private String down(long d) {
        if (d >= 100000000L) return String.format(Locale.CHINA, "%.1f亿次下载", d / 100000000.0);
        if (d >= 10000L) return String.format(Locale.CHINA, "%.1f万次下载", d / 10000.0);
        return d + "次下载";
    }

    private void detail(final JSONObject o) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Icons.dp(this, 6), 0, 0);

        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Icons.dp(this, 64), Icons.dp(this, 64));
        ilp.bottomMargin = Icons.dp(this, 12);
        icon.setLayoutParams(ilp);
        try {
            com.bumptech.glide.Glide.with(this).load(o.optString("icon")).into(icon);
        } catch (Throwable ignore) {
            Icons.set(icon, "layers", 0x66F7F0EB);
        }
        box.addView(icon);

        box.addView(Icons.label(this, o.optString("name"), 15f, 0xFFF7F0EB));
        TextView meta = Icons.label(this,
                o.optString("size") + "　·　" + down(o.optLong("down")),
                11f, 0x99F7F0EB);
        meta.setPadding(0, Icons.dp(this, 5), 0, 0);
        box.addView(meta);
        TextView cat = Icons.label(this,
                "分类 " + o.optString("categoryTitle") + "　·　更新 " + o.optString("createTime"),
                10.5f, 0x66F7F0EB);
        cat.setPadding(0, Icons.dp(this, 4), 0, Icons.dp(this, 10));
        box.addView(cat);

        TextView tip = Icons.label(this,
                "下载地址在服务端详情接口里，目前那个接口（/applist/detail）返回空\n"
                        + "可以先照着名字去原站下，或者告诉我它的下载接口，我直接接进来",
                10f, 0x59F7F0EB);
        tip.setLineSpacing(Icons.dp(this, 3), 1f);
        box.addView(tip);

        GlassDialog.make(this)
                .title("软件详情")
                .content(box)
                .primary("打开原站", () -> ToolsPanel.openUrl(this, "https://ddfxk.app"))
                .secondary("复制名字", () -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(
                            android.content.ClipData.newPlainText("name", o.optString("name")));
                })
                .show();
    }

    private String get(String url) throws Exception {
        Request req = new Request.Builder().url(url)
                .header("User-Agent", "okhttp/4.9.0")
                .header("Accept", "application/json")
                .build();
        try (Response resp = http.newCall(req).execute()) {
            if (resp.body() == null) throw new java.io.IOException("empty");
            return resp.body().string();
        }
    }
}
