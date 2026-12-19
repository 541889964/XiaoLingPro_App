package com.xiaoling.pro;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 酷我官方首页：把 www.kuwo.cn 首页的栏目全部搬进小灵 Pro——
 * Banner、每日推荐（全量）、排行榜（全部榜单预览）、推荐歌单、歌手推荐、MV。
 * 顶部导航可进入排行榜 / 歌手 / 歌单 / MV / 每日推荐频道。
 */
public class KuwoHomeActivity extends KuwoBaseActivity {

    private static final String[][] ARTIST_TABS = new String[][]{
            {"华语", "11"},
            {"欧美", "13"},
            {"日韩", "12"},
            {"组合", "16"}
    };

    private LinearLayout content, bannerBox, dailyBox, rankBox, playlistBox, artistBox, mvBox;
    private final List<KuwoApi.Song> dailySongs = new ArrayList<>();
    private final List<List<KuwoApi.Artist>> artistLists = new ArrayList<>();
    private int artistTab = 0;
    private boolean dailyLoading = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_home);
        attachBackdrop();

        content = findViewById(R.id.contentLinear);
        findViewById(R.id.btnBack).setOnClickListener(v -> {
            Haptics.tap(this);
            finish();
        });

        LinearLayout navRow = findViewById(R.id.navRow);
        KuwoUi.addChip(navRow, "推荐", true, () -> {
            ScrollView sv = findViewById(R.id.homeScroll);
            if (sv != null) sv.smoothScrollTo(0, 0);
        });
        KuwoUi.addChip(navRow, "排行榜", false, () ->
                startActivity(new Intent(this, KuwoRankActivity.class)));
        KuwoUi.addChip(navRow, "歌手", false, () ->
                startActivity(new Intent(this, KuwoArtistActivity.class)));
        KuwoUi.addChip(navRow, "歌单", false, () ->
                startActivity(new Intent(this, KuwoPlaylistActivity.class)));
        KuwoUi.addChip(navRow, "MV", false, () ->
                startActivity(new Intent(this, KuwoMvActivity.class)));
        KuwoUi.addChip(navRow, "每日推荐", false, () ->
                startActivity(new Intent(this, RecommendActivity.class)));

        bannerBox = new LinearLayout(this);
        bannerBox.setOrientation(LinearLayout.VERTICAL);
        dailyBox = new LinearLayout(this);
        dailyBox.setOrientation(LinearLayout.VERTICAL);
        rankBox = new LinearLayout(this);
        rankBox.setOrientation(LinearLayout.VERTICAL);
        playlistBox = new LinearLayout(this);
        playlistBox.setOrientation(LinearLayout.VERTICAL);
        artistBox = new LinearLayout(this);
        artistBox.setOrientation(LinearLayout.VERTICAL);
        mvBox = new LinearLayout(this);
        mvBox.setOrientation(LinearLayout.VERTICAL);

        buildSkeleton();
        loadBanners();
        loadDaily();
        loadRanks();
        loadPlaylists();
        loadArtists();
        loadMvs();
    }

    private void buildSkeleton() {
        content.removeAllViews();
        addBox(bannerBox);
        addBox(dailyBox);
        addBox(rankBox);
        addBox(playlistBox);
        addBox(artistBox);
        addBox(mvBox);

        bannerBox.removeAllViews();
        bannerBox.setVisibility(View.VISIBLE);
        TextView bannerLoad = loadingCard("正在加载酷我官方首页 Banner…");
        bannerBox.addView(bannerLoad);

        placeholder(dailyBox, "每日推荐 · 酷我官方", "查看全部 ›",
                () -> startActivity(new Intent(this, RecommendActivity.class)),
                "正在拉取酷我官方每日推荐全部歌曲…");
        placeholder(rankBox, "酷我排行榜", "全部排行榜 ›",
                () -> startActivity(new Intent(this, KuwoRankActivity.class)),
                "正在加载官方全部榜单…");
        placeholder(playlistBox, "推荐歌单", "全部歌单 ›",
                () -> startActivity(new Intent(this, KuwoPlaylistActivity.class)),
                "正在加载官方推荐歌单…");
        placeholder(artistBox, "歌手推荐", "全部歌手 ›",
                () -> startActivity(new Intent(this, KuwoArtistActivity.class)),
                "正在加载官方歌手推荐…");
        placeholder(mvBox, "热播 MV", "全部 MV ›",
                () -> startActivity(new Intent(this, KuwoMvActivity.class)),
                "正在加载官方 MV…");
    }

    private void addBox(View box) {
        content.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private TextView loadingCard(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(KuwoUi.DIM);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        Glass.apply(tv, 18);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, KuwoUi.dp(this, 112));
        lp.topMargin = KuwoUi.dp(this, 14);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void placeholder(LinearLayout box, String title, String action, Runnable onAction, String msg) {
        box.removeAllViews();
        box.addView(KuwoUi.sectionHeader(this, title, action, onAction));
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setTextColor(KuwoUi.DIM);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setIncludeFontPadding(false);
        tv.setPadding(KuwoUi.dp(this, 4), KuwoUi.dp(this, 8), KuwoUi.dp(this, 4), KuwoUi.dp(this, 10));
        box.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void failure(LinearLayout box, String title, String action, Runnable onAction, String msg) {
        box.removeAllViews();
        box.addView(KuwoUi.sectionHeader(this, title, action, onAction));
        TextView tv = new TextView(this);
        tv.setText(msg + "（点这里重试）");
        tv.setTextColor(KuwoUi.DIM);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setIncludeFontPadding(false);
        tv.setPadding(KuwoUi.dp(this, 4), KuwoUi.dp(this, 8), KuwoUi.dp(this, 4), KuwoUi.dp(this, 10));
        tv.setClickable(true);
        tv.setOnClickListener(v -> {
            Haptics.tap(this);
            recreate();
        });
        box.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout horizontalRow(LinearLayout parent) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(hs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    // ==================== Banner ====================

    private void loadBanners() {
        bg(() -> {
            List<KuwoApi.Banner> banners = KuwoApi.getBanners();
            List<KuwoApi.Banner> valid = new ArrayList<>();
            if (banners != null) {
                for (KuwoApi.Banner b : banners) {
                    if (b != null && b.img != null && !b.img.isEmpty()) {
                        valid.add(b);
                        if (valid.size() >= 6) break;
                    }
                }
            }
            if (valid.isEmpty()) {
                KuwoApi.Page<KuwoApi.Playlist> page = KuwoApi.getRcmPlaylists("new", 1, 5);
                if (page.items != null) {
                    for (KuwoApi.Playlist p : page.items) {
                        if (p == null || p.img == null || p.img.isEmpty()) continue;
                        KuwoApi.Banner b = new KuwoApi.Banner();
                        b.title = p.name;
                        b.img = p.img;
                        b.pid = p.id;
                        valid.add(b);
                    }
                }
            }
            if (dead) return;
            ui(() -> renderBanners(valid));
        });
    }

    private void renderBanners(List<KuwoApi.Banner> banners) {
        bannerBox.removeAllViews();
        if (banners == null || banners.isEmpty()) {
            bannerBox.setVisibility(View.GONE);
            return;
        }
        bannerBox.setVisibility(View.VISIBLE);
        LinearLayout row = horizontalRow(bannerBox);
        int sw = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(sw - KuwoUi.dp(this, 70), KuwoUi.dp(this, 312));
        int cardH = KuwoUi.dp(this, 136);
        for (final KuwoApi.Banner b : banners) {
            FrameLayout card = new FrameLayout(this);
            Glass.apply(card, 18);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cardW, cardH);
            clp.rightMargin = KuwoUi.dp(this, 10);
            clp.topMargin = KuwoUi.dp(this, 12);
            card.setLayoutParams(clp);

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            card.addView(iv, ilp);
            KuwoUi.cover(iv, b.img, 18);

            TextView title = new TextView(this);
            title.setText(b.title);
            title.setTextColor(0xFFFFFFFF);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            title.setIncludeFontPadding(false);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setPadding(KuwoUi.dp(this, 10), KuwoUi.dp(this, 7),
                    KuwoUi.dp(this, 10), KuwoUi.dp(this, 7));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(KuwoUi.dp(this, 14));
            bg.setColor(0x8A000000);
            title.setBackground(bg);
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM);
            tlp.leftMargin = KuwoUi.dp(this, 8);
            tlp.rightMargin = KuwoUi.dp(this, 8);
            tlp.bottomMargin = KuwoUi.dp(this, 8);
            card.addView(title, tlp);

            card.setClickable(true);
            card.setOnClickListener(v -> {
                Haptics.tap(this);
                if (b.pid != null && !b.pid.isEmpty()) {
                    startActivity(KuwoSongListActivity.intent(this, "playlist", b.pid, b.title));
                } else if (b.url != null && b.url.startsWith("http")) {
                    Intent wi = new Intent(this, WebViewActivity.class);
                    wi.putExtra(WebViewActivity.EXTRA_URL, b.url);
                    wi.putExtra(WebViewActivity.EXTRA_TITLE, b.title == null || b.title.isEmpty() ? "酷我官方" : b.title);
                    startActivity(wi);
                } else {
                    KuwoUi.toast(this, b.title == null || b.title.isEmpty() ? "这个活动暂时没有可打开的内容" : b.title);
                }
            });
            row.addView(card);
        }
    }

    // ==================== 每日推荐（全量） ====================

    private void loadDaily() {
        List<String[]> cached = DailyRecommend.cached(this);
        if (!cached.isEmpty()) {
            applyDaily(cached);
            return;
        }
        if (dailyLoading) return;
        dailyLoading = true;
        DailyRecommend.ensure(this, list -> ui(() -> {
            dailyLoading = false;
            applyDaily(list);
        }));
    }

    private void applyDaily(List<String[]> raw) {
        dailySongs.clear();
        if (raw != null) {
            for (String[] s : raw) {
                if (s == null || s.length < 3) continue;
                KuwoApi.Song song = new KuwoApi.Song();
                song.rid = s[0];
                song.name = s[1];
                song.artist = s[2];
                if (song.rid != null && !song.rid.isEmpty()) dailySongs.add(song);
            }
        }
        renderDaily();
    }

    private void renderDaily() {
        dailyBox.removeAllViews();
        dailyBox.addView(KuwoUi.sectionHeader(this, "每日推荐 · 酷我官方", "查看全部 ›",
                () -> startActivity(new Intent(this, RecommendActivity.class))));
        if (dailySongs.isEmpty()) {
            failure(dailyBox, "", null, null, "今天没拉到酷我官方每日推荐");
            // failure 会再加一个空标题，清掉重写
            dailyBox.removeAllViews();
            dailyBox.addView(KuwoUi.sectionHeader(this, "每日推荐 · 酷我官方", "查看全部 ›",
                    () -> startActivity(new Intent(this, RecommendActivity.class))));
            TextView retry = new TextView(this);
            retry.setText("今天没拉到酷我官方每日推荐，检查网络后点这里重试");
            retry.setTextColor(KuwoUi.DIM);
            retry.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            retry.setIncludeFontPadding(false);
            retry.setPadding(KuwoUi.dp(this, 4), KuwoUi.dp(this, 8), KuwoUi.dp(this, 4), KuwoUi.dp(this, 10));
            retry.setClickable(true);
            retry.setOnClickListener(v -> {
                Haptics.tap(this);
                loadDaily();
            });
            dailyBox.addView(retry);
            return;
        }
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.HORIZONTAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = KuwoUi.dp(this, 10);
        info.setLayoutParams(ilp);

        TextView sub = new TextView(this);
        sub.setText(DailyRecommend.todayLabel() + " · 共 " + dailySongs.size() + " 首 · 官方有多少首就加载多少首");
        sub.setTextColor(KuwoUi.DIM);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sub.setIncludeFontPadding(false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        info.addView(sub, slp);

        TextView playAll = KuwoUi.actionChip(this, "▶ 播放全部");
        playAll.setOnClickListener(v -> {
            Haptics.tap(this);
            playDailyFrom(0);
        });
        info.addView(playAll);
        dailyBox.addView(info);

        int n = Math.min(6, dailySongs.size());
        for (int i = 0; i < n; i++) {
            final int pos = i;
            dailyBox.addView(KuwoUi.songRow(this, dailySongs.get(i), i, () -> playDailyFrom(pos)));
        }
    }

    private void playDailyFrom(int pos) {
        if (dailySongs.isEmpty()) return;
        int n = dailySongs.size();
        int from = Math.max(0, Math.min(n - 1, pos));
        ArrayList<String> queue = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            KuwoApi.Song s = dailySongs.get((from + i) % n);
            queue.add(s.rid + "\u0001" + s.name + "\u0001" + s.artist);
        }
        Intent i = new Intent(this, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", 0);
        startService(i);
        startActivity(new Intent(this, MusicPlayerActivity.class));
    }

    // ==================== 排行榜 ====================

    private void loadRanks() {
        bg(() -> {
            List<KuwoApi.RankGroup> groups = KuwoApi.getBangMenu();
            if (dead) return;
            ui(() -> renderRanks(groups));
        });
    }

    private void renderRanks(List<KuwoApi.RankGroup> groups) {
        List<KuwoApi.Rank> preview = new ArrayList<>();
        int totalRanks = 0;
        if (groups != null) {
            for (KuwoApi.RankGroup g : groups) {
                if (g == null || g.items == null) continue;
                totalRanks += g.items.size();
                for (KuwoApi.Rank r : g.items) {
                    if (preview.size() < 6) preview.add(r);
                }
            }
        }
        rankBox.removeAllViews();
        rankBox.addView(KuwoUi.sectionHeader(this, "酷我排行榜", "全部排行榜 ›",
                () -> startActivity(new Intent(this, KuwoRankActivity.class))));
        if (preview.isEmpty()) {
            TextView retry = retryText("没拉到酷我排行榜");
            rankBox.addView(retry);
            return;
        }
        TextView sub = new TextView(this);
        sub.setText("官方共 " + totalRanks + " 个榜单 · 官方 / 特色 / 场景 / 语言 / 全球");
        sub.setTextColor(KuwoUi.DIM);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sub.setIncludeFontPadding(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.bottomMargin = KuwoUi.dp(this, 10);
        rankBox.addView(sub, slp);

        LinearLayout row = horizontalRow(rankBox);
        int sw = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(sw - KuwoUi.dp(this, 56), KuwoUi.dp(this, 196));
        for (final KuwoApi.Rank r : preview) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(KuwoUi.dp(this, 10), KuwoUi.dp(this, 10),
                    KuwoUi.dp(this, 10), KuwoUi.dp(this, 10));
            Glass.apply(card, 16);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cardW,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = KuwoUi.dp(this, 10);
            card.setLayoutParams(clp);

            ImageView cover = new ImageView(this);
            int side = KuwoUi.dp(this, 46);
            cover.setLayoutParams(new LinearLayout.LayoutParams(side, side));
            KuwoUi.cover(cover, r.pic, 12);
            card.addView(cover);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = KuwoUi.dp(this, 9);
            texts.setLayoutParams(tlp);
            TextView name = new TextView(this);
            name.setText(r.name);
            name.setTextColor(KuwoUi.TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setIncludeFontPadding(false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            texts.addView(name);
            TextView pub = new TextView(this);
            pub.setText(r.pub == null || r.pub.isEmpty() ? "酷我官方榜单" : r.pub);
            pub.setTextColor(KuwoUi.DIM);
            pub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            pub.setIncludeFontPadding(false);
            pub.setSingleLine(true);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.topMargin = KuwoUi.dp(this, 4);
            texts.addView(pub, plp);
            card.addView(texts);

            card.setClickable(true);
            card.setOnClickListener(v -> {
                Haptics.tap(this);
                startActivity(KuwoSongListActivity.intent(this, "rank", r.sourceid, r.name));
            });
            row.addView(card);
        }
    }

    // ==================== 推荐歌单 ====================

    private void loadPlaylists() {
        bg(() -> {
            KuwoApi.Page<KuwoApi.Playlist> page = KuwoApi.getRcmPlaylists("new", 1, 6);
            if (dead) return;
            ui(() -> renderPlaylists(page.items));
        });
    }

    private void renderPlaylists(List<KuwoApi.Playlist> list) {
        playlistBox.removeAllViews();
        playlistBox.addView(KuwoUi.sectionHeader(this, "推荐歌单", "全部歌单 ›",
                () -> startActivity(new Intent(this, KuwoPlaylistActivity.class))));
        if (list == null || list.isEmpty()) {
            playlistBox.addView(retryText("没拉到酷我官方推荐歌单"));
            return;
        }
        LinearLayout row = horizontalRow(playlistBox);
        for (final KuwoApi.Playlist p : list) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            int w = KuwoUi.dp(this, 118);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(w,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = KuwoUi.dp(this, 10);
            clp.bottomMargin = KuwoUi.dp(this, 4);
            card.setLayoutParams(clp);

            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(w, w));
            KuwoUi.cover(iv, p.img, 16);
            card.addView(iv);

            TextView name = new TextView(this);
            name.setText(p.name);
            name.setTextColor(KuwoUi.TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setIncludeFontPadding(false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = KuwoUi.dp(this, 7);
            card.addView(name, nlp);

            TextView sub = new TextView(this);
            String subText = p.uname;
            if (p.total != null && !p.total.isEmpty()) {
                subText = subText == null || subText.isEmpty() ? ("共 " + p.total + " 首")
                        : (subText + " · " + p.total + " 首");
            }
            sub.setText(subText);
            sub.setTextColor(KuwoUi.DIM);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            sub.setIncludeFontPadding(false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = KuwoUi.dp(this, 4);
            card.addView(sub, slp);

            card.setClickable(true);
            card.setOnClickListener(v -> {
                Haptics.tap(this);
                startActivity(KuwoSongListActivity.intent(this, "playlist", p.id, p.name));
            });
            row.addView(card);
        }
    }

    // ==================== 歌手推荐 ====================

    private void loadArtists() {
        bg(() -> {
            List<List<KuwoApi.Artist>> lists = new ArrayList<>();
            boolean any = false;
            for (String[] tab : ARTIST_TABS) {
                if (dead) return;
                KuwoApi.Page<KuwoApi.Artist> page = KuwoApi.getArtists(tab[1], "", 1, 6);
                List<KuwoApi.Artist> items = page.items == null ? new ArrayList<>() : page.items;
                lists.add(items);
                if (!items.isEmpty()) any = true;
            }
            if (dead) return;
            final boolean ok = any;
            ui(() -> {
                artistLists.clear();
                if (ok) artistLists.addAll(lists);
                artistTab = 0;
                renderArtists(ok);
            });
        });
    }

    private void renderArtists(boolean hasData) {
        artistBox.removeAllViews();
        artistBox.addView(KuwoUi.sectionHeader(this, "歌手推荐", "全部歌手 ›",
                () -> startActivity(new Intent(this, KuwoArtistActivity.class))));
        if (!hasData || artistLists.isEmpty()) {
            artistBox.addView(retryText("没拉到酷我官方歌手推荐"));
            return;
        }
        if (artistTab < 0 || artistTab >= ARTIST_TABS.length) artistTab = 0;
        LinearLayout tabRow = horizontalRow(artistBox);
        for (int i = 0; i < ARTIST_TABS.length; i++) {
            final int idx = i;
            KuwoUi.addChip(tabRow, ARTIST_TABS[i][0], i == artistTab, () -> {
                artistTab = idx;
                renderArtists(true);
            });
        }
        List<KuwoApi.Artist> list = artistTab < artistLists.size() ? artistLists.get(artistTab) : null;
        if (list == null || list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("这个分类暂时没拉到歌手");
            empty.setTextColor(KuwoUi.DIM);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setPadding(0, KuwoUi.dp(this, 10), 0, KuwoUi.dp(this, 6));
            artistBox.addView(empty);
            return;
        }
        LinearLayout row = horizontalRow(artistBox);
        int w = KuwoUi.dp(this, 96);
        for (final KuwoApi.Artist a : list) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(w,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = KuwoUi.dp(this, 12);
            clp.topMargin = KuwoUi.dp(this, 10);
            card.setLayoutParams(clp);

            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(w, w));
            KuwoUi.cover(iv, a.pic, 20);
            card.addView(iv);

            TextView name = new TextView(this);
            name.setText(a.name);
            name.setTextColor(KuwoUi.TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setIncludeFontPadding(false);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = KuwoUi.dp(this, 7);
            card.addView(name, nlp);

            TextView sub = new TextView(this);
            sub.setText(a.musicNum > 0 ? ("歌曲 " + a.musicNum) : "酷我官方歌手");
            sub.setTextColor(KuwoUi.DIM);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            sub.setIncludeFontPadding(false);
            sub.setGravity(Gravity.CENTER);
            sub.setSingleLine(true);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = KuwoUi.dp(this, 4);
            card.addView(sub, slp);

            card.setClickable(true);
            card.setOnClickListener(v -> {
                Haptics.tap(this);
                startActivity(KuwoSongListActivity.intent(this, "artist", a.id, a.name));
            });
            row.addView(card);
        }
    }

    // ==================== MV ====================

    private void loadMvs() {
        bg(() -> {
            KuwoApi.Page<KuwoApi.Mv> page = KuwoApi.getMvList(KuwoApi.MV_CATEGORIES[0][1], 1, 6);
            if (dead) return;
            ui(() -> renderMvs(page.items));
        });
    }

    private void renderMvs(List<KuwoApi.Mv> list) {
        mvBox.removeAllViews();
        mvBox.addView(KuwoUi.sectionHeader(this, "热播 MV", "全部 MV ›",
                () -> startActivity(new Intent(this, KuwoMvActivity.class))));
        if (list == null || list.isEmpty()) {
            mvBox.addView(retryText("没拉到酷我官方 MV"));
            return;
        }
        LinearLayout row = horizontalRow(mvBox);
        int w = KuwoUi.dp(this, 162);
        int h = KuwoUi.dp(this, 92);
        for (final KuwoApi.Mv mv : list) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(w,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = KuwoUi.dp(this, 10);
            clp.bottomMargin = KuwoUi.dp(this, 4);
            card.setLayoutParams(clp);

            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(w, h));
            KuwoUi.cover(iv, mv.pic, 16);
            card.addView(iv);

            TextView name = new TextView(this);
            name.setText(mv.name);
            name.setTextColor(KuwoUi.TEXT);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setIncludeFontPadding(false);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = KuwoUi.dp(this, 7);
            card.addView(name, nlp);

            TextView sub = new TextView(this);
            sub.setText(mv.artist + (mv.timeText != null && !mv.timeText.isEmpty() ? " · " + mv.timeText : ""));
            sub.setTextColor(KuwoUi.DIM);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            sub.setIncludeFontPadding(false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = KuwoUi.dp(this, 4);
            card.addView(sub, slp);

            card.setClickable(true);
            card.setOnClickListener(v -> {
                Haptics.tap(this);
                playMv(mv);
            });
            row.addView(card);
        }
    }

    private void playMv(final KuwoApi.Mv mv) {
        if (mv == null || mv.id == null || mv.id.isEmpty()) return;
        KuwoUi.toast(this, "正在解析 MV 播放地址…");
        final String title = mv.name + (mv.artist == null || mv.artist.isEmpty() ? "" : " - " + mv.artist);
        bg(() -> {
            String url = KuwoApi.getMvPlayUrl(mv.id);
            if (dead) return;
            ui(() -> {
                if (url == null || url.isEmpty()) {
                    KuwoUi.toast(this, "这个 MV 暂时解析不到播放地址，换一个试试");
                    return;
                }
                Intent i = new Intent(this, VideoActivity.class);
                i.putExtra(VideoActivity.EXTRA_URL, url);
                i.putExtra(VideoActivity.EXTRA_TITLE, title);
                startActivity(i);
            });
        });
    }

    private TextView retryText(String msg) {
        TextView retry = new TextView(this);
        retry.setText(msg + "，检查网络后点这里重试");
        retry.setTextColor(KuwoUi.DIM);
        retry.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        retry.setIncludeFontPadding(false);
        retry.setPadding(KuwoUi.dp(this, 4), KuwoUi.dp(this, 8), KuwoUi.dp(this, 4), KuwoUi.dp(this, 10));
        retry.setClickable(true);
        retry.setOnClickListener(v -> {
            Haptics.tap(this);
            recreate();
        });
        return retry;
    }
}