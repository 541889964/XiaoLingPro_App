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

    /** 详情：走它自己的 /applist/appinfo/{id}，下载线路来自 downloadUrls */
    private void detail(final JSONObject row) {
        final int id = row.optInt("id");
        new Thread(() -> {
            JSONObject det = null;
            String err = "";
            try {
                JSONObject root = new JSONObject(get(BASE + "/applist/appinfo/" + id));
                det = root.optJSONObject("data");
            } catch (Throwable t) {
                err = t.getClass().getSimpleName();
            }
            final JSONObject d = det;
            final String e = err;
            runOnUiThread(() -> showDetail(row, d, e));
        }).start();
    }

    private void showDetail(JSONObject row, JSONObject dIn, String err) {
        final JSONObject d = dIn == null ? row : dIn;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Icons.dp(this, 4), 0, 0);

        if (dIn == null) {
            box.addView(Icons.label(this, "拿不到详情（" + err + "）\n先用列表里的信息：", 11f, 0x99F7F0EB));
        }

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Icons.dp(this, 58), Icons.dp(this, 58));
        ilp.rightMargin = Icons.dp(this, 11);
        icon.setLayoutParams(ilp);
        try {
            com.bumptech.glide.Glide.with(this).load(d.optString("icon")).into(icon);
        } catch (Throwable ignore) {
            Icons.set(icon, "layers", 0x66F7F0EB);
        }
        head.addView(icon);

        LinearLayout hc = new LinearLayout(this);
        hc.setOrientation(LinearLayout.VERTICAL);
        hc.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView nm = Icons.label(this, d.optString("name"), 14.5f, 0xFFF7F0EB);
        Icons.bold(nm);
        nm.setMaxLines(2);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        hc.addView(nm);
        hc.addView(Icons.label(this,
                d.optString("size") + "　·　" + down(d.optLong("down")), 10.5f, 0x8CF7F0EB));
        String tags = d.optString("fileType");
        if (!tags.isEmpty()) {
            TextView tg = Icons.label(this, tags, 9.5f, 0x99FFC9A5);
            tg.setMaxLines(1);
            tg.setEllipsize(TextUtils.TruncateAt.END);
            hc.addView(tg);
        }
        head.addView(hc);
        box.addView(head);

        String desc = d.optString("description");
        if (!desc.isEmpty()) {
            android.widget.ScrollView sv = new android.widget.ScrollView(this);
            LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 132));
            svlp.topMargin = Icons.dp(this, 10);
            sv.setLayoutParams(svlp);
            TextView tx = Icons.label(this, desc, 11f, 0xCCF7F0EB);
            tx.setLineSpacing(Icons.dp(this, 3), 1f);
            sv.addView(tx);
            box.addView(sv);
        }

        // 下载线路：downloadUrls 里各有 label 和 url，点一条进网页壳，页面里再点下载
        List<String[]> links = new ArrayList<>();
        Object raw = d.opt("downloadUrls");
        JSONArray arr = null;
        if (raw instanceof JSONArray) {
            arr = (JSONArray) raw;
        } else if (raw instanceof String) {
            String t = (String) raw;
            try {
                arr = new JSONArray(t);
            } catch (Throwable ignore) {
                try {
                    arr = new JSONArray(t.replace('\'', '"'));
                } catch (Throwable ignored) {
                }
            }
        }
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject l = arr.optJSONObject(i);
                if (l == null) continue;
                String u = l.optString("url");
                if (u.isEmpty()) continue;
                String lb = l.optString("label");
                links.add(new String[]{lb.isEmpty() ? "下载线路 " + (i + 1) : lb, u});
            }
        }

        if (links.isEmpty()) {
            TextView t = Icons.label(this, "这个应用暂无下载线路", 10.5f, 0x66F7F0EB);
            t.setPadding(0, Icons.dp(this, 10), 0, 0);
            box.addView(t);
        } else {
            for (final String[] l : links) {
                TextView btn = Icons.label(this, l[0], 12f, 0xFF1A1412);
                Icons.bold(btn);
                btn.setGravity(Gravity.CENTER);
                btn.setPadding(0, Icons.dp(this, 12), 0, Icons.dp(this, 12));
                GradientDrawable gd = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{0xFFFFC9A5, 0xFFF0A882});
                gd.setCornerRadius(Icons.dp(this, 18));
                btn.setBackground(gd);
                btn.setClickable(true);
                Icons.press(btn);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = Icons.dp(this, 10);
                btn.setLayoutParams(blp);
                btn.setOnClickListener(v -> {
                    android.content.Intent i2 = new android.content.Intent(
                            this, WebViewActivity.class);
                    i2.putExtra(WebViewActivity.EXTRA_URL, l[1]);
                    i2.putExtra(WebViewActivity.EXTRA_TITLE, d.optString("name"));
                    startActivity(i2);
                });
                box.addView(btn);
            }
            TextView hint2 = Icons.label(this, "进去后点页面里的「下载」，系统下载器才会接手",
                    9.5f, 0x59F7F0EB);
            hint2.setPadding(0, Icons.dp(this, 8), 0, 0);
            box.addView(hint2);
        }

        GlassDialog.make(this)
                .title("软件详情")
                .content(box)
                .secondary("关闭", dd -> {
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
