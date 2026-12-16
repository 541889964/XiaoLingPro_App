package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 怀旧游戏：照原版 GameActivity + GameFragment 的版式与逻辑——
 * 顶栏「怀旧游戏」+ 6 个平台 tab（街机 / FC / GBA / SFC / NDS / MD，对应原版写死的 6 条 yikm.net 地址），
 * 每个 tab 一个三列瀑布流卡片（方图 + 底部半透明标题条，item_game.xml），
 * 数据就是原版那套：抓 yikm.net 列表页，取「所有游戏」区块里的 div.col-md-3.col-xs-6，
 * 解析 img src / h4 a 的标题与链接；page 从 0 开始翻页；点卡片进游戏播放页。
 */
public class GameActivity extends Activity {

    private static final String BASE = "https://www.yikm.net";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0";

    private static final String[] TITLES = {"街机游戏", "FC游戏", "GBA游戏", "SFC游戏", "NDS游戏", "MD游戏"};
    private static final String[] TAILS = {"tag=9&e=", "tag=0&e=0", "tag=&e=2", "tag=&e=5", "tag=&e=7", "tag=&e=3"};

    private static final int BG = 0xFFF3F4F6;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int TEXT1 = 0xFF111111;
    private static final int TEXT2 = 0xFF757575;
    private static final int GREEN = 0xFF4CAF50;
    private static final int LINE = 0xFFE8E8E8;

    private static final Pattern ITEM_SPLIT = Pattern.compile("col-md-3\\s+col-xs-6");
    private static final Pattern IMG = Pattern.compile("<img[^>]+src=\"([^\"]+)\"");
    private static final Pattern LINK = Pattern.compile("card-caption[^>]*>\\s*<a[^>]+href=\"([^\"]+)\"[^>]*>([^<]*)</a>");

    private static final class Game {
        String img;
        String title;
        String href;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<TextView> tabs = new ArrayList<>();
    private final List<Page> pages = new ArrayList<>();
    private RecyclerView rv;
    private GridAdapter adapter;
    private LinearLayout emptyBox;
    private TextView emptyText;
    private ProgressBar emptyBar;

    private int which = 0;

    /** 每个 tab 一份分页状态：page 从 0 开始，hasMore 到底停，busy 防并发 */
    private static final class Page {
        final List<Game> list = new ArrayList<>();
        int next = 0;
        boolean busy = false;
        boolean ended = false;
        boolean firstLoaded = false;
        String error;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ---------- 顶栏（原版 MaterialToolbar，白底绿字标题） ----------
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setBackgroundColor(WHITE);
        head.setElevation(Icons.dp(this, 2));
        head.setPadding(Icons.dp(this, 4), Src.statusBar(this) + Icons.dp(this, 4), Icons.dp(this, 12), Icons.dp(this, 4));

        ImageView back = new ImageView(this);
        Icons.set(back, "back", GREEN);
        back.setPadding(Icons.dp(this, 10), Icons.dp(this, 10), Icons.dp(this, 10), Icons.dp(this, 10));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 44), Icons.dp(this, 44)));

        TextView title = Icons.label(this, "怀旧游戏", 20f, TEXT1);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);
        root.addView(head);

        // ---------- TabLayout：6 个平台，选中绿字 + 绿色下划线 ----------
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setBackgroundColor(WHITE);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(Icons.dp(this, 8), 0, Icons.dp(this, 8), 0);
        for (int i = 0; i < TITLES.length; i++) {
            final int idx = i;
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setClickable(true);
            col.setPadding(Icons.dp(this, 12), 0, Icons.dp(this, 12), 0);

            TextView t = new TextView(this);
            t.setText(TITLES[i]);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
            t.setIncludeFontPadding(false);
            t.setPadding(0, Icons.dp(this, 12), 0, Icons.dp(this, 10));
            col.addView(t);

            View ind = new View(this);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Icons.dp(this, 24), Icons.dp(this, 3));
            ilp.gravity = Gravity.CENTER_HORIZONTAL;
            ind.setLayoutParams(ilp);
            GradientDrawable ig = new GradientDrawable();
            ig.setColor(GREEN);
            ig.setCornerRadius(Icons.dp(this, 1.5f));
            ind.setBackground(ig);
            col.addView(ind);

            col.setTag(new Object[]{t, ind});
            Icons.press(col);
            col.setOnClickListener(v -> pick(idx));
            tabs.add(t);
            tabRow.addView(col, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        hs.addView(tabRow);
        root.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(LINE);
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Icons.dp(this, 0.5f))));

        // ---------- 三列瀑布流（原版 StaggeredGridLayoutManager(3)） ----------
        FrameLayout body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rv = new RecyclerView(this);
        rv.setBackgroundColor(BG);
        rv.setClipToPadding(false);
        rv.setPadding(Icons.dp(this, 4), Icons.dp(this, 4), Icons.dp(this, 4), Icons.dp(this, 16));
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        StaggeredGridLayoutManager lm = new StaggeredGridLayoutManager(3, StaggeredGridLayoutManager.VERTICAL);
        lm.setGapStrategy(StaggeredGridLayoutManager.GAP_HANDLING_NONE);
        rv.setLayoutManager(lm);
        adapter = new GridAdapter();
        rv.setAdapter(adapter);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy <= 0) return;
                StaggeredGridLayoutManager m = (StaggeredGridLayoutManager) r.getLayoutManager();
                if (m == null) return;
                int[] last = m.findLastVisibleItemPositions(null);
                int max = 0;
                for (int p : last) max = Math.max(max, p);
                if (max >= adapter.getItemCount() - 6) loadMore(false);
            }
        });
        body.addView(rv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER);
        emptyBar = new ProgressBar(this);
        emptyBox.addView(emptyBar, new LinearLayout.LayoutParams(Icons.dp(this, 30), Icons.dp(this, 30)));
        emptyText = Icons.label(this, "正在加载…", 13f, TEXT2);
        LinearLayout.LayoutParams etp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etp.topMargin = Icons.dp(this, 10);
        emptyBox.addView(emptyText, etp);
        emptyBox.setOnClickListener(v -> {
            Page p = page(which);
            if (!p.busy && (p.error != null || (!p.firstLoaded && p.list.isEmpty()))) {
                if (p.next > 0) p.next = 0;
                p.ended = false;
                p.error = null;
                loadMore(false);
            }
        });
        body.addView(emptyBox, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        pick(0);
    }

    private Page page(int i) {
        while (pages.size() <= i) pages.add(new Page());
        return pages.get(i);
    }

    private void pick(int idx) {
        which = idx;
        for (int i = 0; i < tabs.size(); i++) {
            TextView t = tabs.get(i);
            boolean on = i == idx;
            t.setTextColor(on ? GREEN : TEXT2);
            t.getPaint().setFakeBoldText(on);
            View ind = (View) ((View[]) ((View) t.getParent()).getTag())[1];
            ind.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        }
        Page p = page(idx);
        adapter.reload(p.list);
        if (!p.firstLoaded && !p.busy) {
            loadMore(false);
        }
        updateEmpty();
    }

    private void updateEmpty() {
        Page p = page(which);
        boolean empty = p.list.isEmpty();
        emptyBox.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (!empty) return;
        if (p.busy) {
            emptyBar.setVisibility(View.VISIBLE);
            emptyText.setText("正在加载…");
        } else if (p.error != null) {
            emptyBar.setVisibility(View.GONE);
            emptyText.setText("加载失败：" + p.error + "\n点这里重试");
            emptyText.setGravity(Gravity.CENTER);
        } else if (p.ended) {
            emptyBar.setVisibility(View.GONE);
            emptyText.setText("这个平台暂时没有游戏");
            emptyText.setGravity(Gravity.CENTER);
        } else {
            emptyBar.setVisibility(View.VISIBLE);
            emptyText.setText("正在加载…");
        }
    }

    private void loadMore(boolean fromBottom) {
        final int idx = which;
        final Page p = page(idx);
        if (p.busy || p.ended) return;
        p.busy = true;
        p.error = null;
        final int pageNo = p.next;
        final String url = BASE + "/nes?page=" + pageNo + "&" + TAILS[idx];
        updateEmpty();
        new Thread(() -> {
            List<Game> parsed = null;
            String err = null;
            try {
                String html = Src.getSync(url, UA);
                parsed = parse(html);
            } catch (Exception e) {
                err = e.getMessage() == null ? "网络异常" : e.getMessage();
            }
            final List<Game> got = parsed;
            final String e2 = err;
            ui.post(() -> {
                if (isFinishing()) return;
                p.busy = false;
                if (got == null) {
                    p.error = e2;
                    if (p.list.isEmpty()) updateEmpty();
                    else if (idx == which) {
                        android.widget.Toast.makeText(this, "加载失败：" + e2, android.widget.Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                p.firstLoaded = true;
                p.next = pageNo + 1;
                if (got.isEmpty()) p.ended = true;
                if (idx == which) {
                    int before = p.list.size();
                    p.list.addAll(got);
                    adapter.notifyItemRangeInserted(before, got.size());
                    if (p.list.isEmpty()) updateEmpty();
                } else {
                    p.list.addAll(got);
                }
            });
        }).start();
    }

    /** 原版 C0352：先定位「所有游戏」h2，再取 div.col-md-3.col-xs-6 下的 img / h4 a */
    private static List<Game> parse(String html) {
        List<Game> out = new ArrayList<>();
        if (html == null) return out;
        int start = html.indexOf("所有游戏");
        if (start < 0) return out;
        String sec = html.substring(start);
        int h2 = sec.indexOf("</h2>");
        if (h2 > 0) sec = sec.substring(h2);
        String[] parts = ITEM_SPLIT.split(sec);
        for (int i = 1; i < parts.length; i++) {
            String chunk = parts[i];
            // 截断到下一块卡片的边界，最多取 1200 字符避免跨到页脚
            if (chunk.length() > 1500) chunk = chunk.substring(0, 1500);
            Matcher lm = LINK.matcher(chunk);
            if (!lm.find()) continue;
            Game g = new Game();
            g.href = lm.group(1);
            g.title = lm.group(2).replace("&nbsp;", " ").trim();
            Matcher im = IMG.matcher(chunk);
            g.img = im.find() ? im.group(1) : "";
            if (TextUtils.isEmpty(g.title) && TextUtils.isEmpty(g.href)) continue;
            out.add(g);
        }
        return out;
    }

    // ==================== 三列卡片（item_game.xml） ====================
    private class GridAdapter extends RecyclerView.Adapter<GridAdapter.VH> {
        private final List<Game> data = new ArrayList<>();
        private final int side;

        GridAdapter() {
            int w = getResources().getDisplayMetrics().widthPixels;
            int margins = Icons.dp(GameActivity.this, 4) * 2;   // rv padding
            side = (w - margins) / 3;
        }

        void reload(List<Game> list) {
            data.clear();
            data.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            FrameLayout wrap = new FrameLayout(GameActivity.this);
            RecyclerView.LayoutParams wlp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wrap.setLayoutParams(wlp);
            wrap.setPadding(Icons.dp(GameActivity.this, 5), Icons.dp(GameActivity.this, 5),
                    Icons.dp(GameActivity.this, 5), Icons.dp(GameActivity.this, 5));

            FrameLayout card = new FrameLayout(GameActivity.this);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(WHITE);
            bg.setCornerRadius(Icons.dp(GameActivity.this, 6));
            card.setBackground(bg);
            card.setClipToOutline(true);
            card.setElevation(Icons.dp(GameActivity.this, 1.5f));
            wrap.addView(card, new FrameLayout.LayoutParams(side - Icons.dp(GameActivity.this, 10),
                    side - Icons.dp(GameActivity.this, 10)));

            ImageView img = new ImageView(GameActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackgroundColor(0xFFE6E6E6);
            card.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            TextView tv = new TextView(GameActivity.this);
            tv.setTextSize(10f);
            tv.setTextColor(WHITE);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setBackgroundColor(0x40000000);
            tv.setPadding(Icons.dp(GameActivity.this, 12), Icons.dp(GameActivity.this, 4),
                    Icons.dp(GameActivity.this, 12), Icons.dp(GameActivity.this, 4));
            card.addView(tv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

            return new VH(wrap, img, tv);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            Game g = data.get(pos);
            h.title.setText(g.title);
            if (!TextUtils.isEmpty(g.img)) {
                Glide.with(GameActivity.this).load(g.img)
                        .placeholder(new android.graphics.drawable.ColorDrawable(0xFFE6E6E6))
                        .error(new android.graphics.drawable.ColorDrawable(0xFFE0E0E0))
                        .into(h.img);
            } else {
                Glide.with(GameActivity.this).clear(h.img);
                h.img.setImageDrawable(new android.graphics.drawable.ColorDrawable(0xFFE6E6E6));
            }
            h.itemView.setOnClickListener(v -> {
                Haptics.tap(GameActivity.this);
                String link = g.href != null && g.href.startsWith("http") ? g.href : BASE + g.href;
                Intent i = new Intent(GameActivity.this, WebViewActivity.class);
                i.putExtra(WebViewActivity.EXTRA_URL, link);
                i.putExtra(WebViewActivity.EXTRA_TITLE, g.title);
                startActivity(i);
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class VH extends RecyclerView.ViewHolder {
            final ImageView img;
            final TextView title;

            VH(View v, ImageView img, TextView title) {
                super(v);
                this.img = img;
                this.title = title;
            }
        }
    }
}