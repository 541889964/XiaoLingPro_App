package com.xiaoling.pro;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 「软件」页：照蛋蛋分享库那一页做的浅色版。
 *
 * 数据全来自它自己的服务端：
 *   /appinfo                appSort（分类）+ 副标题
 *   /download-ranking/page  列表，两千多条，滚到底就一直往下接
 *   /applist/appinfo/{id}   详情 + 下载线路
 *
 * 分类两种：isCloudDisk 的是蓝奏云文件夹，点开走网页；rankingEnabled 的走接口列表。
 */
public final class StorePanel {

    static final String BASE = "http://app.dfxkk.com";

    private static final int GREEN = 0xFF4CAF50;
    /** 页面本身透明，露主页的暖黑底；卡片是半透明玻璃，不再用原版的浅灰白 */
    private static final int BG = 0x00000000;
    private static final int SURFACE = 0x1FFFFFFF;
    private static final int TEXT1 = 0xFFF2F5F8;
    private static final int TEXT2 = 0xB3E7ECF2;
    private static final int TEXT3 = 0x80FFFFFF;
    private static final int RED = 0xFFF44336;

    private static JSONArray cacheSort;

    private final Activity act;
    private LinearLayout root;
    private LinearLayout chipRow;
    private RecyclerView rv;
    private Adapter adapter;
    private TextView subtitle;
    private FrameLayout body;
    private CloudView cloud;

    private final List<JSONObject> rows = new ArrayList<>();
    private final List<Chip> chips = new ArrayList<>();
    private int catId = 0;
    private int page = 1;
    private boolean loading;
    private boolean hasMore = true;
    private String keyword = "";

    private static class Chip {
        TextView view;
        int id;
    }

    private StorePanel(Activity a) {
        this.act = a;
    }

    public static StorePanel create(Activity a) {
        StorePanel p = new StorePanel(a);
        p.mount();
        return p;
    }

    public View view() {
        return root;
    }

    public void scrollTop() {
        if (rv != null) rv.scrollToPosition(0);
    }

    // ==================== 骨架 ====================
    private void mount() {
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        root.addView(head());

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setBackgroundColor(0x00000000);
        chipRow = new LinearLayout(act);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(dp(14), dp(6), dp(14), dp(6));
        hs.addView(chipRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(hs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rv = new RecyclerView(act);
        rv.setLayoutManager(new LinearLayoutManager(act));
        rv.setHasFixedSize(true);
        rv.setItemAnimator(null);
        rv.setClipToPadding(false);
        rv.setPadding(dp(10), dp(8), dp(10), dp(10));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rv.setBackgroundColor(BG);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView r, int dx, int dy) {
                if (dy <= 0) return;
                if (!r.canScrollVertically(1)) {
                    loadMore();
                    return;
                }
                LinearLayoutManager lm = (LinearLayoutManager) r.getLayoutManager();
                if (lm != null && lm.findLastVisibleItemPosition() >= adapter.getItemCount() - 6) {
                    loadMore();
                }
            }
        });
        adapter = new Adapter();
        rv.setAdapter(adapter);

        // 蓝奏分类的列表不用再跳新页面：同一颗 CloudView 叠在列表位置，
        // 选到云盘分类就把 rv 藏起来、把它亮出来 —— 跟原版一样，列表就在这个页面里
        body = new FrameLayout(act);
        body.addView(rv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cloud = new CloudView(act);
        cloud.setVisibility(View.GONE);
        cloud.setOnMeta((name, count) -> {
            if (subtitle == null) return;
            String line = TextUtils.isEmpty(name) ? "蓝奏云" : "蓝奏云 · " + name;
            if (count > 0) line += " · " + count + " 个文件";
            subtitle.setText(line);
        });
        body.addView(cloud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        loadSort();
    }

    private View head() {
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundColor(0x00000000);
        head.setPadding(dp(20), dp(14), dp(16), dp(10));

        LinearLayout r1 = new LinearLayout(act);
        r1.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(act);
        title.setText("软件");
        title.setTextSize(24f);
        title.setTextColor(TEXT1);
        title.getPaint().setFakeBoldText(true);
        r1.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout rank = new LinearLayout(act);
        rank.setGravity(Gravity.CENTER);
        rank.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable rbg = new GradientDrawable();
        rbg.setColor(0x1F4CAF50);
        rbg.setCornerRadius(dp(10));
        rank.setBackground(rbg);
        rank.setPadding(dp(9), dp(4), dp(9), dp(4));
        ImageView rankIc = new ImageView(act);
        rankIc.setImageResource(R.drawable.ic_game_ranking);
        rank.addView(rankIc, new LinearLayout.LayoutParams(dp(17), dp(17)));
        TextView rankTv = new TextView(act);
        rankTv.setText("游戏榜");
        rankTv.setTextSize(9f);
        rankTv.setTextColor(0xFF9BE3A2);
        rank.addView(rankTv);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.rightMargin = dp(12);
        rank.setLayoutParams(rlp);
        rank.setOnClickListener(v -> act.startActivity(
                new Intent(act, AppStoreActivity.class)));
        r1.addView(rank);

        LinearLayout search = new LinearLayout(act);
        search.setGravity(Gravity.CENTER);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(0x1FFFFFFF);
        sbg.setCornerRadius(dp(18));
        search.setBackground(sbg);
        ImageView si = new ImageView(act);
        si.setImageResource(R.drawable.ic_twotone_search_24);
        si.setImageTintList(ColorStateList.valueOf(0xCCFFFFFF));
        search.addView(si, new LinearLayout.LayoutParams(dp(18), dp(18)));
        search.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        search.setOnClickListener(v -> askKeyword());
        r1.addView(search);

        head.addView(r1);

        subtitle = new TextView(act);
        subtitle.setText("汇聚全网最多免费破解软件");
        subtitle.setTextSize(12f);
        subtitle.setTextColor(TEXT2);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(2);
        subtitle.setLayoutParams(slp);
        head.addView(subtitle);
        return head;
    }

    // ==================== 分类 ====================
    private void loadSort() {
        if (cacheSort != null) {
            fillChips(cacheSort);
            reload();
            return;
        }
        new Thread(() -> {
            JSONArray arr = null;
            String sub = null;
            try {
                JSONObject rootJ = new JSONObject(get(BASE + "/appinfo"));
                JSONObject data = rootJ.optJSONObject("data");
                if (data != null) {
                    arr = data.optJSONArray("appSort");
                    JSONObject info = data.optJSONObject("appInfo");
                    if (info != null) sub = info.optString("titleSubTwo");
                }
            } catch (Throwable ignore) {
            }
            final JSONArray a = arr;
            final String s = sub;
            act.runOnUiThread(() -> {
                if (a != null) cacheSort = a;
                if (s != null && !s.isEmpty() && !"null".equals(s) && subtitle != null) {
                    subtitle.setText(s);
                }
                fillChips(a);
                // 原版进软件页默认落在第一个分类上，不是「全部」；第一次自动选一次
                if (catId == 0 && chips.size() > 1) {
                    onChip(chips.get(1).id);
                } else {
                    reload();
                }
            });
        }).start();
    }

    private void fillChips(JSONArray arr) {
        if (chipRow == null) return;
        chipRow.removeAllViews();
        chips.clear();
        addChip("全部", 0);
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (!o.optBoolean("isShow", true)) continue;
                addChip(o.optString("title"), o.optInt("id"));
            }
        }
    }

    private void addChip(String text, int id) {
        TextView c = new TextView(act);
        c.setText(text);
        c.setTextSize(14f);
        c.setPadding(dp(3), dp(7), dp(17), dp(7));
        c.setTextColor(TEXT2);
        Chip ch = new Chip();
        ch.view = c;
        ch.id = id;
        c.setOnClickListener(v -> onChip(ch.id));
        chips.add(ch);
        chipRow.addView(c);
        paintChips();
    }

    private void paintChips() {
        for (Chip c : chips) {
            boolean on = c.id == catId;
            c.view.setTextColor(on ? GREEN : TEXT2);
            c.view.getPaint().setFakeBoldText(on);
            c.view.setTextSize(on ? 15f : 14f);
        }
    }

    private void onChip(int cid) {
        JSONObject cat = findCat(cid);
        boolean isCloud = cat != null && cat.optBoolean("isCloudDisk");
        boolean ranking = cat != null && cat.optBoolean("rankingEnabled");
        if (isCloud && !ranking) {
            java.util.ArrayList<String> lines = new java.util.ArrayList<>();
            JSONArray urls = cat.optJSONArray("urls");
            if (urls != null) {
                for (int i = 0; i < urls.length(); i++) {
                    String u = cleanUrl(urls.optString(i));
                    if (!u.isEmpty() && !lines.contains(u)) lines.add(u);
                }
            }
            String u = cleanUrl(cat.optString("url"));
            if (!u.isEmpty() && !lines.contains(u)) lines.add(u);
            if (!lines.isEmpty()) {
                catId = cid;
                paintChips();
                showCloud(lines, cat.optString("title"));
                return;
            }
        }
        hideCloud();
        catId = cid;
        paintChips();
        reload();
    }

    /** 把云盘分类铺在当前页；多条线路一起给，第一条挂了 CloudView 会自己换 */
    private void showCloud(java.util.ArrayList<String> lines, String title) {
        if (cloud == null || lines == null || lines.isEmpty()) return;
        rv.setVisibility(View.GONE);
        cloud.setVisibility(View.VISIBLE);
        if (subtitle != null) subtitle.setText("蓝奏云 · " + (title == null ? "" : title));
        cloud.open(lines.get(0), lines, title);
    }

    private void hideCloud() {
        if (cloud != null) cloud.setVisibility(View.GONE);
        rv.setVisibility(View.VISIBLE);
    }

    static boolean isCloudUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        return u.contains("lanzou") || u.contains("lanzn.com") || u.contains("lanpv.com");
    }

    static String nameOf(String url) {
        try {
            String path = url.split("\\?")[0];
            int at = path.lastIndexOf('/');
            String n = at >= 0 ? path.substring(at + 1) : path;
            if (n.isEmpty()) n = "xiaoling_" + System.currentTimeMillis() + ".apk";
            if (!n.contains(".")) n = n + ".apk";
            return n;
        } catch (Exception e) {
            return "xiaoling_" + System.currentTimeMillis() + ".apk";
        }
    }

    private JSONObject findCat(int id) {
        if (cacheSort == null) return null;
        for (int i = 0; i < cacheSort.length(); i++) {
            JSONObject o = cacheSort.optJSONObject(i);
            if (o != null && o.optInt("id") == id) return o;
        }
        return null;
    }

    private String firstUrl(JSONObject cat) {
        JSONArray urls = cat.optJSONArray("urls");
        if (urls != null) {
            for (int i = 0; i < urls.length(); i++) {
                String u = cleanUrl(urls.optString(i));
                if (!u.isEmpty()) return u;
            }
        }
        return cleanUrl(cat.optString("url"));
    }

    /** 服务端有几条线路写成 https:///xxx（多了个斜杠），直接丢给 WebView 就是白屏 */
    static String cleanUrl(String u) {
        if (u == null) return "";
        u = u.trim();
        while (u.startsWith("https:///")) u = "https://" + u.substring(8);
        while (u.startsWith("http:///")) u = "http://" + u.substring(7);
        return u.startsWith("http") && u.contains(".") ? u : "";
    }

    // ==================== 列表 ====================
    private void reload() {
        rows.clear();
        adapter.notifyDataSetChanged();
        page = 1;
        hasMore = true;
        loading = false;
        if (rv != null) rv.scrollToPosition(0);
        loadMore();
    }

    private void loadMore() {
        if (loading || !hasMore) return;
        loading = true;
        final int p = page;
        final int cid = catId;
        final String kw = keyword;
        new Thread(() -> {
            List<JSONObject> add = new ArrayList<>();
            boolean more = false;
            try {
                String url = BASE + "/download-ranking/page?pageNum=" + p
                        + "&pageSize=30&period=all" + (cid > 0 ? "&categoryId=" + cid : "");
                JSONObject rootJ = new JSONObject(get(url));
                JSONObject data = rootJ.optJSONObject("data");
                if (data != null) {
                    JSONArray rec = data.optJSONArray("records");
                    if (rec != null) {
                        for (int i = 0; i < rec.length(); i++) {
                            JSONObject o = rec.optJSONObject(i);
                            if (o == null) continue;
                            if (!kw.isEmpty()
                                    && !o.optString("name").toLowerCase().contains(kw.toLowerCase()))
                                continue;
                            add.add(o);
                        }
                    }
                    int pages = data.optInt("pages");
                    more = p < pages;
                }
            } catch (Throwable ignore) {
            }
            final List<JSONObject> a = add;
            final boolean m = more;
            act.runOnUiThread(() -> {
                loading = false;
                hasMore = m;
                int old = rows.size();
                rows.addAll(a);
                adapter.notifyItemRangeInserted(old, a.size());
                page = p + 1;
                if (!a.isEmpty() && rows.size() < 8) loadMore();
            });
        }).start();
    }

    // ==================== 行 ====================
    private class Adapter extends RecyclerView.Adapter<VH> {
        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            return new VH(card());
        }

        @Override
        public void onBindViewHolder(VH h, int position) {
            bind(h, rows.get(position));
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }

    private class VH extends RecyclerView.ViewHolder {
        ImageView ic;
        TextView name;
        TextView label;
        TextView size;
        TextView content;
        TextView btn;

        VH(View v) {
            super(v);
            LinearLayout row = (LinearLayout) v;
            ic = (ImageView) row.getChildAt(0);
            LinearLayout col = (LinearLayout) row.getChildAt(1);
            name = (TextView) col.getChildAt(0);
            LinearLayout meta = (LinearLayout) col.getChildAt(1);
            label = (TextView) meta.getChildAt(0);
            size = (TextView) meta.getChildAt(1);
            content = (TextView) col.getChildAt(2);
            btn = (TextView) row.getChildAt(2);
        }
    }

    /** 严格照原版 item_app_list.xml：白卡 margin 5dp、48dp 灰底图标卡片、14sp 名称、
     *  「标签 + 大小」一行、10sp 单行说明、56x28 圆角 20dp 绿色「查看」按钮 */
    private View card() {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SURFACE);
        bg.setCornerRadius(dp(14));
        bg.setStroke(Math.max(1, dp(0.8f)), 0x1AFFFFFF);
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1AFFFFFF), bg, null));
        card.setElevation(0f);
        RecyclerView.LayoutParams clp = new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int m = dp(5);
        clp.setMargins(m, m, m, m);
        card.setLayoutParams(clp);

        ImageView ic = new ImageView(act);
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        GradientDrawable ibg = new GradientDrawable();
        ibg.setColor(0x1FFFFFFF);
        ibg.setCornerRadius(dp(10));
        ic.setBackground(ibg);
        ic.setClipToOutline(true);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(48), dp(48));
        ilp.leftMargin = dp(12);
        ilp.rightMargin = dp(12);
        ilp.topMargin = dp(12);
        ilp.bottomMargin = dp(12);
        card.addView(ic, ilp);

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(10), dp(12), dp(10));
        card.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(act);
        name.setTextSize(14f);
        name.setTextColor(TEXT1);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(name);

        LinearLayout meta = new LinearLayout(act);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(3);
        meta.setLayoutParams(mlp);

        TextView lb = new TextView(act);
        lb.setTextSize(10f);
        lb.setTextColor(Color.WHITE);
        lb.setGravity(Gravity.CENTER);
        lb.setSingleLine(true);
        lb.setIncludeFontPadding(false);
        lb.setPadding(dp(5), dp(2), dp(5), dp(2));
        GradientDrawable lbg = new GradientDrawable();
        lbg.setCornerRadius(dp(4));
        lbg.setColor(RED);
        lb.setBackground(lbg);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.rightMargin = dp(5);
        meta.addView(lb, llp);

        TextView sz = new TextView(act);
        sz.setTextSize(10f);
        sz.setTextColor(TEXT2);
        meta.addView(sz);
        col.addView(meta);

        TextView content = new TextView(act);
        content.setTextSize(10f);
        content.setTextColor(TEXT2);
        content.setSingleLine(true);
        content.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ctp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctp.topMargin = dp(3);
        content.setLayoutParams(ctp);
        col.addView(content);

        TextView btn = new TextView(act);
        btn.setText("查看");
        btn.setTextSize(10f);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setIncludeFontPadding(false);
        GradientDrawable bbg = new GradientDrawable();
        bbg.setColor(GREEN);
        bbg.setCornerRadius(dp(20));
        btn.setBackground(bbg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(56), dp(28));
        blp.rightMargin = dp(12);
        card.addView(btn, blp);
        return card;
    }

    private void bind(VH h, final JSONObject o) {
        h.name.setText(o.optString("name"));
        boolean vip = o.optBoolean("isVip");
        h.label.setText(vip ? "推荐" : "免费");
        GradientDrawable lbg = new GradientDrawable();
        lbg.setCornerRadius(dp(4));
        lbg.setColor(vip ? RED : GREEN);
        h.label.setBackground(lbg);

        String size = o.optString("size");
        boolean hasSize = !size.isEmpty() && !"null".equals(size);
        h.size.setVisibility(hasSize ? View.VISIBLE : View.GONE);
        if (hasSize) h.size.setText(size);

        String cat = o.optString("categoryTitle");
        h.content.setText("null".equals(cat) ? "" : cat);

        String icon = o.optString("icon");
        if (!icon.isEmpty()) {
            com.bumptech.glide.Glide.with(act).load(icon)
                    .override(160, 160).into(h.ic);
        } else {
            h.ic.setImageDrawable(null);
        }

        View.OnClickListener open = v -> openDetail(o);
        h.itemView.setOnClickListener(open);
        h.btn.setOnClickListener(open);
    }

    // ==================== 详情 ====================
    private void openDetail(final JSONObject row) {
        final int id = row.optInt("id");
        new Thread(() -> {
            JSONObject det = null;
            try {
                JSONObject rootJ = new JSONObject(get(BASE + "/applist/appinfo/" + id));
                det = rootJ.optJSONObject("data");
            } catch (Throwable ignore) {
            }
            final JSONObject d = det;
            act.runOnUiThread(() -> showDetail(row, d));
        }).start();
    }

    private void showDetail(JSONObject row, JSONObject det) {
        final JSONObject d = det == null ? row : det;

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));

        TextView title = new TextView(act);
        title.setText("软件详情");
        title.setTextSize(16f);
        title.setTextColor(TEXT1);
        title.getPaint().setFakeBoldText(true);
        box.addView(title);

        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(14);
        head.setLayoutParams(hlp);

        ImageView ic = new ImageView(act);
        ic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ibg = new GradientDrawable();
        ibg.setColor(0x22FFFFFF);
        ibg.setCornerRadius(dp(12));
        ic.setBackground(ibg);
        ic.setClipToOutline(true);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(56), dp(56));
        ilp.rightMargin = dp(12);
        head.addView(ic, ilp);
        String icon = d.optString("icon");
        if (!icon.isEmpty()) {
            com.bumptech.glide.Glide.with(act).load(icon).override(220, 220).into(ic);
        }

        LinearLayout hc = new LinearLayout(act);
        hc.setOrientation(LinearLayout.VERTICAL);
        head.addView(hc, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView nm = new TextView(act);
        nm.setText(d.optString("name"));
        nm.setTextSize(15f);
        nm.setTextColor(TEXT1);
        nm.getPaint().setFakeBoldText(true);
        nm.setMaxLines(2);
        hc.addView(nm);

        TextView sub = new TextView(act);
        sub.setText(d.optString("size") + "   ·   下载 " + d.optLong("down"));
        sub.setTextSize(10.5f);
        sub.setTextColor(TEXT2);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(3);
        sub.setLayoutParams(slp);
        hc.addView(sub);

        String tags = d.optString("fileType");
        if (!tags.isEmpty() && !"null".equals(tags)) {
            TextView tg = new TextView(act);
            tg.setText(tags);
            tg.setTextSize(10f);
            tg.setTextColor(GREEN);
            tg.setMaxLines(1);
            tg.setEllipsize(TextUtils.TruncateAt.END);
            hc.addView(tg);
        }
        box.addView(head);

        String desc = d.optString("description");
        if (!desc.isEmpty() && !"null".equals(desc)) {
            ScrollView sv = new ScrollView(act);
            LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
            svlp.topMargin = dp(12);
            sv.setLayoutParams(svlp);
            TextView dc = new TextView(act);
            dc.setText(desc);
            dc.setTextSize(11.5f);
            dc.setTextColor(TEXT2);
            dc.setLineSpacing(dp(3), 1f);
            sv.addView(dc);
            box.addView(sv);
        }

        List<String[]> links = new ArrayList<>();
        JSONArray arr = d.optJSONArray("downloadUrls");
        if (arr == null) {
            Object raw = d.opt("downloadUrls");
            if (raw instanceof String) {
                try {
                    arr = new JSONArray((String) raw);
                } catch (Throwable ignore) {
                }
            }
        }
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject l = arr.optJSONObject(i);
                if (l == null) continue;
                String u = l.optString("url");
                if (u.isEmpty()) continue;
                String tt = l.optString("label");
                links.add(new String[]{tt.isEmpty() ? "下载线路 " + (i + 1) : tt, u});
            }
        }

        if (links.isEmpty()) {
            TextView no = new TextView(act);
            no.setText("这个应用暂无下载线路");
            no.setTextSize(11f);
            no.setTextColor(TEXT3);
            no.setPadding(0, dp(12), 0, 0);
            box.addView(no);
        } else {
            for (final String[] l : links) {
                TextView btn = new TextView(act);
                btn.setText(l[0]);
                btn.setTextSize(13f);
                btn.setTextColor(Color.WHITE);
                btn.setGravity(Gravity.CENTER);
                btn.getPaint().setFakeBoldText(true);
                GradientDrawable bbg = new GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0xFF66BB6A, GREEN});
                bbg.setCornerRadius(dp(20));
                btn.setBackground(bbg);
                btn.setPadding(0, dp(11), 0, dp(11));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = dp(10);
                btn.setLayoutParams(blp);
                btn.setOnClickListener(v -> {
                    dlg.dismiss();
                    String url = cleanUrl(l[1]);
                    // 蓝奏分享页直接进原生的资料列表（能复制链接、能看下载进度），不再套网页
                    if (isCloudUrl(url)) {
                        Intent i = new Intent(act, CloudFolderActivity.class);
                        i.putExtra(CloudFolderActivity.EXTRA_URL, url);
                        i.putExtra(CloudFolderActivity.EXTRA_TITLE, d.optString("name"));
                        act.startActivity(i);
                    } else if (url.matches("https?://.+(\\.apk|\\.zip|\\.mp4|\\.mp3)(\\?.*)?$")) {
                        // 已经是直链的，走 App 自己的下载中心，进度看得见
                        DownloadUtil.download(act, url, nameOf(url),
                                "application/vnd.android.package-archive", null);
                        act.startActivity(new Intent(act, DownloadsActivity.class));
                    } else {
                        Intent i = new Intent(act, WebViewActivity.class);
                        i.putExtra(WebViewActivity.EXTRA_URL, url);
                        i.putExtra(WebViewActivity.EXTRA_TITLE, d.optString("name"));
                        act.startActivity(i);
                    }
                });
                box.addView(btn);
            }
            TextView hint = new TextView(act);
            hint.setText("蓝奏线路会开成原生列表，能复制下载链接、能看实时进度");
            hint.setTextSize(9.5f);
            hint.setTextColor(TEXT3);
            hint.setPadding(0, dp(8), 0, 0);
            box.addView(hint);
        }

        TextView close = new TextView(act);
        close.setText("关闭");
        close.setTextSize(13f);
        close.setTextColor(TEXT2);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, dp(12), 0, dp(2));
        close.setOnClickListener(v -> dlg.dismiss());
        box.addView(close);

        ScrollView outer = new ScrollView(act);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(0xF21C1916);
        dbg.setCornerRadius(dp(16));
        outer.setBackground(dbg);
        outer.addView(box);
        dlg.setContentView(outer);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (act.getResources().getDisplayMetrics().widthPixels * 0.9f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    // ==================== 搜索 ====================
    private void askKeyword() {
        final android.widget.EditText et = new android.widget.EditText(act);
        et.setHint("搜应用名");
        et.setTextSize(14f);
        et.setTextColor(TEXT1);
        et.setSingleLine(true);
        et.setText(keyword);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1FFFFFFF);
        bg.setCornerRadius(dp(12));
        et.setBackground(bg);
        et.setPadding(dp(14), dp(10), dp(14), dp(10));

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(0xF21C1916);
        dbg.setCornerRadius(dp(16));
        box.setBackground(dbg);
        box.addView(et);

        LinearLayout btns = new LinearLayout(act);
        btns.setGravity(Gravity.END);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(12);
        btns.setLayoutParams(blp);

        TextView clear = new TextView(act);
        clear.setText("清空");
        clear.setTextSize(13f);
        clear.setTextColor(TEXT2);
        clear.setPadding(dp(12), dp(8), dp(16), dp(8));
        clear.setOnClickListener(v -> {
            keyword = "";
            dlg.dismiss();
            reload();
        });
        btns.addView(clear);

        TextView ok = new TextView(act);
        ok.setText("搜索");
        ok.setTextSize(13f);
        ok.setTextColor(Color.WHITE);
        ok.setPadding(dp(20), dp(8), dp(20), dp(8));
        GradientDrawable obg = new GradientDrawable();
        obg.setColor(GREEN);
        obg.setCornerRadius(dp(16));
        ok.setBackground(obg);
        ok.setOnClickListener(v -> {
            keyword = et.getText().toString().trim();
            dlg.dismiss();
            reload();
        });
        btns.addView(ok);
        box.addView(btns);

        dlg.setContentView(box);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (act.getResources().getDisplayMetrics().widthPixels * 0.88f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    // ==================== 工具 ====================
    static String get(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(12000);
        c.setReadTimeout(18000);
        c.setRequestProperty("User-Agent", "okhttp/4.9.0");
        c.setRequestProperty("Accept", "application/json");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(c.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        } finally {
            c.disconnect();
        }
        return sb.toString();
    }

    private int dp(float v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }

    static String fmt(String raw) {
        if (raw == null || raw.isEmpty() || "null".equals(raw)) return "";
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
            Date d = in.parse(raw);
            if (d == null) return raw;
            long day = 86400000L;
            SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.CHINA);
            long diff = (startOfDay(System.currentTimeMillis()) - startOfDay(d.getTime())) / day;
            if (diff == 0) return "今天 " + hm.format(d);
            if (diff == 1) return "昨天 " + hm.format(d);
            return new SimpleDateFormat("MM-dd", Locale.CHINA).format(d);
        } catch (Throwable t) {
            return raw;
        }
    }

    private static long startOfDay(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
