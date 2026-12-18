package com.xiaoling.pro;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.CircleCrop;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 主界面：搜索 / 收藏 / 我的，全部玻璃卡片，图标全部代码绘制。
 */
public class MainActivity extends AppCompatActivity {

    /** 官网地址：分享应用 / 复制链接都指向这里，受方打开即可下载 */
    public static final String SITE_URL = AuthorActivity.SITE_URL;

    private static final int TAB_HOME = 0;
    private static final int TAB_APPS = 1;
    private static final int TAB_TOOLS = 2;
    private static final int TAB_DOU = 3;
    private static final int TAB_ME = 4;
    private static final int TAB_COUNT = 5;
    private static final String[] TAB_ICON = {"home", "grid", "layers", "video", "user"};
    private static final String[] TAB_TEXT = {"首页", "软件", "工具", "解析", "我的"};

    private int tab = TAB_HOME;

    private final List<String[]> data = new ArrayList<>();
    private RecyclerView rv;
    private SongAdapter adapter;

    private EditText etSearch;
    private TextView tvEmpty, tvSongName, tvSongSinger, tvAvatarLetter;
    private TextView tvNavHome, tvNavFav, tvNavDou, tvNavMe;
    private ImageView ivAvatar, ivCoverIcon, btnPlayMini;
    private View emptyBox, loading, playerBar, meArea, douArea, listArea, avatarBox, searchBox;
    private View headerBox;
    private android.animation.ValueAnimator headerAnim;
    private boolean headerCollapsed = false;
    private int headerFullH = 0;
    private int searchTopOrig = -1;
    // 搜索态：点搜索框进入（顶栏收起 + 历史/热搜面板），搜索后返回键/取消回到主页每日推荐
    private boolean searchMode = false;
    private View searchPanel;
    private LinearLayout searchPanelList;
    private NavBarView navBar;
    private ImageView iconNavHome, iconNavFav, iconNavDou, iconNavMe;
    private ImageView[] navIcons = new ImageView[TAB_COUNT];
    private TextView[] navLabels = new TextView[TAB_COUNT];
    private LinearLayout meList, douList;
    private android.view.ViewGroup toolsArea, appsArea;
    private LinearLayout toolsList, appsList;
    private StorePanel storePanel;
    private boolean toolsBuilt = false;
    private boolean appsBuilt = false;

    private EditText etLink;
    private TextView tvParseInfo;
    private ImageView btnParsePlay, btnParseDl, btnParseWall;
    private ImageView btnParseQuality, btnParseCover, btnParseAudio, btnParseFav;
    private TextView btnAudioOnly;      // 解析页「只下载背景音乐」专门按钮（只存配乐，不下载视频）
    private ImageView tvParseCover;
    private TextView tvParseStatus;
    private LinearLayout galleryBox;
    private EditText etLinkFilter;
    private LinearLayout favList;
    private long parseStartMs;

    private boolean playing = false;
    private String barRid = "";
    private String parseUrl = "";
    private String parseTitle = "";
    private String lastRawLink = "";
    private DouyinParser.Result parseResult;
    private volatile boolean parsing = false;

    private WallpaperUtil wallpaper;
    private String lastWallSignature = "";
    private BroadcastReceiver rx;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 收藏页 / 解析页是否已经建过（懒加载，别在冷启动时一起建） */
    private boolean meBuilt = false;
    private boolean douBuilt = false;

    private ActivityResultLauncher<Boolean> pickAvatar, pickWallImage, pickWallVideo;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        initStyle();
        initLaunchers();
        initSearch();
        initNav();
        // 返回键：搜索中 → 退出搜索回主页；其它 Tab → 回主页；主页 → 正常退出
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (searchMode || !curKey.isEmpty() || headerCollapsed) {
                    exitSearch();
                    return;
                }
                if (tab != TAB_HOME) {
                    setTab(TAB_HOME);
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
        initPlayer();
        initReceiver();
        initWallpaper();
        askNotify();
        warnIfNotifyOff();

        // 首帧只铺主页：收藏页和解析页首次切过去时再建，冷启动能省一大截
        meBuilt = false;
        douBuilt = false;
        toolsBuilt = false;
        appsBuilt = false;
        setTab(TAB_HOME);
        bindAvatar();
        TextView st = findViewById(R.id.tvStatus);
        if (st != null) st.setText("v" + BuildConfig.VERSION_NAME + " · 音乐 · 视频 · 下载");
        render();
        handleIntent(getIntent());
        UpdateChecker.autoCheck(this);
        findViewById(android.R.id.content).post(() -> Crash.markFirstFrame(this));
    }

    /** 外部（歌手电台等）带关键词进来时直接搜 */
    private void handleIntent(Intent it) {
        if (it == null) return;
        String q = it.getStringExtra("q");
        if (q == null) return;
        it.removeExtra("q");
        etSearch.setText(q);
        doSearch(q);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    // ==================== 视图 ====================
    private void bindViews() {
        rv = findViewById(R.id.rvList);
        etSearch = findViewById(R.id.etSearch);
        tvEmpty = findViewById(R.id.tvEmpty);
        emptyBox = findViewById(R.id.emptyBox);
        loading = findViewById(R.id.loading);
        playerBar = findViewById(R.id.playerBar);
        meArea = findViewById(R.id.meArea);
        douArea = findViewById(R.id.douArea);
        listArea = findViewById(R.id.listArea);
        meList = findViewById(R.id.meList);
        douList = findViewById(R.id.douList);
        tvSongName = findViewById(R.id.tvSongName);
        tvSongSinger = findViewById(R.id.tvSongSinger);
        ivCoverIcon = findViewById(R.id.ivCoverIcon);
        btnPlayMini = findViewById(R.id.btnPlayMini);
        ivAvatar = findViewById(R.id.ivAvatar);
        tvAvatarLetter = findViewById(R.id.tvAvatarLetter);
        avatarBox = findViewById(R.id.avatarBox);
        searchBox = findViewById(R.id.searchBox);
        navBar = findViewById(R.id.navBar);
        headerBox = findViewById(R.id.header);
        iconNavHome = findViewById(R.id.iconNavHome);
        iconNavFav = findViewById(R.id.iconNavFav);
        iconNavDou = findViewById(R.id.iconNavDou);
        iconNavMe = findViewById(R.id.iconNavMe);
        tvNavHome = findViewById(R.id.tvNavHome);
        tvNavFav = findViewById(R.id.tvNavFav);
        tvNavDou = findViewById(R.id.tvNavDou);
        tvNavMe = findViewById(R.id.tvNavMe);
        ensureTabAreas();
    }

    /** 工具 / 软件两页在代码里插进内容层，XML 不用堆两大段空容器 */
    private void ensureTabAreas() {
        if (toolsArea != null) return;
        android.view.ViewGroup content = findViewById(R.id.content);
        int at = content.indexOfChild(playerBar);
        if (at < 0) at = content.getChildCount();
        toolsArea = makeArea();
        toolsList = (LinearLayout) ((android.view.ViewGroup) toolsArea).getChildAt(0);
        storePanel = StorePanel.create(this);
        appsArea = (android.view.ViewGroup) storePanel.view();
        toolsArea.setVisibility(View.GONE);
        appsArea.setVisibility(View.GONE);
        content.addView(toolsArea, at, areaLp());
        content.addView(appsArea, at + 1, areaLp());
    }

    private androidx.core.widget.NestedScrollView makeArea() {
        androidx.core.widget.NestedScrollView s = new androidx.core.widget.NestedScrollView(this);
        s.setVerticalScrollBarEnabled(false);
        s.setFillViewport(true);
        s.setOverScrollMode(View.OVER_SCROLL_NEVER);
        s.setClipToPadding(false);
        s.setPadding(0, 0, 0, Icons.dp(this, 6));
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        s.addView(inner);
        return s;
    }

    private LinearLayout.LayoutParams areaLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        return lp;
    }

    private void initStyle() {
        Glass.apply(searchBox, 27);
        Glass.apply(playerBar, 22);
        // 底栏是液态玻璃 + 环境色（见 applyNavSkin / NavBarView）
        if (navBar != null) {
            navBar.setClipToOutline(true);
            applyNavSkin(TAB_HOME);
        }

        // 搜索栏是固定悬浮的：列表滚到它下面时用渐隐收边，不要一刀切掉半张卡片
        if (emptyBox != null) {
            emptyBox.setVerticalFadingEdgeEnabled(true);
            emptyBox.setFadingEdgeLength(Icons.dp(this, 30));
        }
        if (rv != null) {
            rv.setVerticalFadingEdgeEnabled(true);
            rv.setFadingEdgeLength(Icons.dp(this, 30));
        }

        // 头像是渐变光环 + 玻璃底
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0x14000000);
        ring.setStroke(Icons.dp(this, 1.2f), 0x66FFB387);
        avatarBox.setBackground(ring);

        Icons.set(findViewById(R.id.iconSearch), "search", 0x99F0D6C6);
        Icons.set(findViewById(R.id.btnClear), "close", 0x668FA9BC);
        Icons.set(findViewById(R.id.btnGo), "bolt", Icons.CYAN);
        Icons.set(findViewById(R.id.btnScan), "video", Icons.TEXT);
        Icons.set(findViewById(R.id.btnAuthorTop), "user", Icons.TEXT);
        Icons.set(findViewById(R.id.emptyIcon), "wave", 0x66FFC1A3);
        Icons.set(ivCoverIcon, "music", Icons.CYAN);
        Icons.set(btnPlayMini, "play", Icons.TEXT);
        Icons.set(findViewById(R.id.btnNextMini), "next", Icons.TEXT);

        Icons.set(iconNavHome, "home", Icons.CYAN);
        Icons.set(iconNavFav, "heart", Icons.DIM);
        Icons.set(iconNavDou, "video", Icons.DIM);
        Icons.set(iconNavMe, "user", Icons.DIM);

        Icons.press(btnPlayMini);
        Icons.press(findViewById(R.id.btnNextMini));
        Icons.press(findViewById(R.id.btnGo));
        Icons.press(findViewById(R.id.btnScan));
        Icons.press(findViewById(R.id.btnAuthorTop));
        Icons.press(avatarBox);

        Icons.bold(tvSongName);
        Icons.space(tvSongSinger, 0.06f);

        adapter = new SongAdapter();
        applyColumns();
        rv.setAdapter(adapter);
        rv.setItemAnimator(null);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView v, int dx, int dy) {
                if (dy <= 0) return;
                LinearLayoutManager lm = (LinearLayoutManager) v.getLayoutManager();
                if (lm != null && lm.findLastVisibleItemPosition() >= data.size() - 4) loadMore();
            }
        });

        findViewById(R.id.btnScan).setOnClickListener(v -> {
            setTab(TAB_DOU);
            if (etLink != null) etLink.requestFocus();
        });
        findViewById(R.id.btnAuthorTop).setOnClickListener(v ->
                startActivity(new Intent(this, AuthorActivity.class)));

        bindHomeHero();
        fitScreen();
    }

    /** 平板：内容居中限宽；列表按屏宽分列；两张推荐卡并排 */
    private void fitScreen() {
        Adaptive.apply(this, findViewById(R.id.content), 16);
        Adaptive.applyBar(this, navBar, 440);
        layoutHeroRow();
    }

    private LinearLayout heroRow, heroLeft, heroRight;

    /**
     * 宽屏时主页改成两栏栅格：左边天气 + 每日推荐，右边独家算法 + 音乐记忆。
     * 一列铺满 700dp 的话，每张卡只有一行字配一行图，屏幕下半截全是空的。
     * 全部在代码里搬，不动 XML 层级，手机上原样返回单列。
     */
    private void layoutHeroRow() {
        LinearLayout hero = findViewById(R.id.homeHero);
        View weather = findViewById(R.id.weatherCard);
        View daily = findViewById(R.id.dailyCard);
        View algo = findViewById(R.id.algoCard);
        View memory = findViewById(R.id.memoryCard);
        if (hero == null || weather == null || daily == null || algo == null) return;

        int match = LinearLayout.LayoutParams.MATCH_PARENT;
        int wrap = LinearLayout.LayoutParams.WRAP_CONTENT;
        try {
            if (Adaptive.isWide(this)) {
                if (heroRow == null) {
                    heroRow = new LinearLayout(this);
                    heroRow.setOrientation(LinearLayout.HORIZONTAL);
                    heroLeft = new LinearLayout(this);
                    heroLeft.setOrientation(LinearLayout.VERTICAL);
                    heroRight = new LinearLayout(this);
                    heroRight.setOrientation(LinearLayout.VERTICAL);

                    LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, wrap, 1f);
                    l.rightMargin = Icons.dp(this, 7);
                    heroRow.addView(heroLeft, l);
                    LinearLayout.LayoutParams r = new LinearLayout.LayoutParams(0, wrap, 1f);
                    r.leftMargin = Icons.dp(this, 7);
                    heroRow.addView(heroRight, r);
                }
                if (heroRow.getParent() == null) {
                    hero.addView(heroRow);
                }
                hero.removeView(weather);
                hero.removeView(daily);
                hero.removeView(algo);
                if (memory != null) hero.removeView(memory);
                heroLeft.removeAllViews();
                heroRight.removeAllViews();

                heroLeft.addView(weather, colLp(match, 0));
                heroLeft.addView(daily, colLp(match, 14));
                heroRight.addView(algo, colLp(match, 0));
                if (memory != null) heroRight.addView(memory, colLp(match, 14));
            } else if (heroRow != null && heroRow.getParent() == hero) {
                hero.removeView(heroRow);
                heroLeft.removeAllViews();
                heroRight.removeAllViews();
                // 天气卡放在每日推荐之前（问候语始终在最上面）
                int at = Math.max(0, hero.indexOfChild(daily));
                hero.addView(weather, at, colLp(match, 0));
                hero.addView(daily, colLp(match, 20));
                hero.addView(algo, colLp(match, 14));
                if (memory != null) hero.addView(memory, colLp(match, 14));
            }
        } catch (Exception ignored) {
        }
    }

    private LinearLayout.LayoutParams colLp(int width, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                width, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(this, topDp);
        return lp;
    }

    /** 列表列数随屏宽变化，手机 1 列、平板 2 列 */
    private void applyColumns() {
        int cols = Adaptive.listColumns(this);
        if (cols <= 1) {
            rv.setLayoutManager(new LinearLayoutManager(this));
            while (rv.getItemDecorationCount() > 0) {
                rv.removeItemDecorationAt(0);
            }
            return;
        }
        androidx.recyclerview.widget.GridLayoutManager gm =
                new androidx.recyclerview.widget.GridLayoutManager(this, cols);
        rv.setLayoutManager(gm);
        // 两列之间留 8dp 缝，贴着排会糊成一片
        final int gap = Icons.dp(this, 8);
        rv.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(android.graphics.Rect out, View view,
                                       RecyclerView parent, RecyclerView.State state) {
                int pos = parent.getChildAdapterPosition(view);
                if (pos < 0) return;
                out.left = (pos % cols == 0) ? 0 : gap / 2;
                out.right = (pos % cols == 0) ? gap / 2 : 0;
            }
        });
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        fitScreen();
        applyColumns();
        refreshDailyCard();
        refreshAlgoCard();
    }

    // ==================== 音乐主页 ====================
    /** 天气卡 + 每日推荐 + 独家算法 + 歌单 + 榜单 + 快捷入口 */
    private void bindHomeHero() {
        // AI 助手入口：首页首屏显眼位置，点开即对话
        View aiCard = findViewById(R.id.aiCard);
        if (aiCard != null) {
            aiCard.setOnClickListener(v -> {
                Haptics.tap(this);
                startActivity(new Intent(this, AiHubActivity.class));
            });
        }
        // 时间感应：问候、副标题、强调色都跟着当前时段走
        bindTimeSense();
        TimeSense.watch(() -> {
            if (isFinishing()) return;
            bindTimeSense();
            ExclusiveAlgo.clearCache(this);
            refreshAlgoCard();
        });

        View dailyCard = findViewById(R.id.dailyCard);
        View btnDailyPlay = findViewById(R.id.btnDailyPlay);
        dailyCard.setOnClickListener(v -> startActivity(new Intent(this, RecommendActivity.class)));
        btnDailyPlay.setOnClickListener(v -> DailyRecommend.playAll(this,
                () -> toast("今天的歌还没挑好，检查网络后再试")));

        View algoCard = findViewById(R.id.algoCard);
        View btnAlgoPlay = findViewById(R.id.btnAlgoPlay);
        algoCard.setOnClickListener(v -> {
            List<String[]> a = lastAlgoSongs;
            if (a == null || a.isEmpty()) {
                toast("算法还在算，等一下");
                return;
            }
            DailyRecommend.play(this, a);
            startActivity(new Intent(this, MusicPlayerActivity.class));
        });
        btnAlgoPlay.setOnClickListener(v -> algoCard.performClick());
        btnAlgoPlay.setOnLongClickListener(v -> algoCard.performLongClick());
        // 长按算法卡 = 换一批。缓存只清结果，曝光与跳过记录留着，负反馈不会被洗掉
        algoCard.setOnLongClickListener(v -> {
            Haptics.hold(this);
            ExclusiveAlgo.clearCache(this);
            ((TextView) findViewById(R.id.tvAlgoWhy)).setText("正在重新挑…");
            refreshAlgoCard();
            toast("换一批，按最新口味重算");
            return true;
        });

        Touches.polishTree(findViewById(android.R.id.content));
        View wcard = findViewById(R.id.weatherCard);
        if (wcard != null) {
            wcard.setOnClickListener(v -> {
                Haptics.tap(this);
                refreshWeather();
                toast("正在更新天气");
            });
        }
        refreshWeather();
        refreshDailyCard();
        refreshAlgoCard();
        bindRecognizeBox();
        bindSceneRow();
        bindSourceRow();
        bindMemoryCard();
        bindAiPlaylistCard();
    }

    // ==================== AI 歌单（小灵生成后可直接看、直接点播） ====================
    private void bindAiPlaylistCard() {
        LinearLayout hero = findViewById(R.id.homeHero);
        if (hero == null) return;
        View old = hero.findViewWithTag("aiPlaylistSection");
        if (old != null) hero.removeView(old);
        List<MusicStore.Playlist> lists = MusicStore.aiPlaylists(this);
        LinearLayout sec = new LinearLayout(this);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setTag("aiPlaylistSection");

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ht = Icons.label(this, "AI 歌单", 15f, 0xFFF7F0EB);
        Icons.bold(ht);
        head.addView(ht, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hs = Icons.label(this, "小灵生成 · 点开即可听", 10.5f, 0x99FFB387);
        head.addView(hs);
        sec.addView(head);

        if (lists.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.HORIZONTAL);
            empty.setGravity(Gravity.CENTER_VERTICAL);
            empty.setPadding(Icons.dp(this, 14), Icons.dp(this, 13), Icons.dp(this, 14), Icons.dp(this, 13));
            Glass.apply(empty, 20);
            ImageView ic = new ImageView(this);
            Icons.set(ic, "music", 0xFFFFB387);
            int ip = Icons.dp(this, 8);
            ic.setPadding(ip, ip, ip, ip);
            empty.addView(ic, new LinearLayout.LayoutParams(Icons.dp(this, 36), Icons.dp(this, 36)));
            TextView tip = Icons.label(this, "还没有专属歌单\n对小灵说「给我生成一个适合夜跑的歌单」就会出现在这里，直接点开就能听", 11.5f, 0xB3F7F0EB);
            tip.setLineSpacing(Icons.dp(this, 3), 1f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Icons.dp(this, 10);
            empty.addView(tip, tlp);
            Icons.press(empty);
            empty.setOnClickListener(v -> {
                Haptics.tap(this);
                startActivity(new Intent(this, AiHubActivity.class));
            });
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = Icons.dp(this, 9);
            sec.addView(empty, elp);
        } else {
            int show = Math.min(lists.size(), 6);
            for (int i = 0; i < show; i++) {
                final MusicStore.Playlist pl = lists.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Icons.dp(this, 12), Icons.dp(this, 11), Icons.dp(this, 10), Icons.dp(this, 11));
                GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[]{0x18FFFFFF, 0x08FFFFFF});
                bg.setCornerRadius(Icons.dp(this, 18));
                bg.setStroke(Icons.dp(this, 0.8f), 0x1FFFFFFF);
                row.setBackground(bg);

                FrameLayout cover = new FrameLayout(this);
                GradientDrawable cb = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[]{0x66FFB387, 0x559BD8FF});
                cb.setCornerRadius(Icons.dp(this, 13));
                cover.setBackground(cb);
                ImageView ci = new ImageView(this);
                Icons.set(ci, "music", 0xFFFFFFFF);
                int cp = Icons.dp(this, 8);
                ci.setPadding(cp, cp, cp, cp);
                cover.addView(ci, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                row.addView(cover, new LinearLayout.LayoutParams(Icons.dp(this, 42), Icons.dp(this, 42)));

                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                tlp.leftMargin = Icons.dp(this, 10);
                tlp.rightMargin = Icons.dp(this, 6);
                TextView title = Icons.label(this, pl.name, 13.5f, 0xFFF7F0EB);
                Icons.bold(title);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(title);
                StringBuilder sub = new StringBuilder(pl.songs.size() + " 首 · ");
                for (int j = 0; j < Math.min(3, pl.songs.size()); j++) {
                    if (j > 0) sub.append("、");
                    sub.append(pl.songs.get(j)[1]);
                }
                if (pl.songs.size() > 3) sub.append("…");
                TextView st = Icons.label(this, sub.toString(), 10.5f, 0x99F7F0EB);
                st.setSingleLine(true);
                st.setEllipsize(TextUtils.TruncateAt.END);
                st.setPadding(0, Icons.dp(this, 3), 0, 0);
                texts.addView(st);
                row.addView(texts, tlp);

                TextView play = Icons.label(this, "播放", 11.5f, 0xFF1B1210);
                Icons.bold(play);
                play.setGravity(Gravity.CENTER);
                GradientDrawable pb = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        new int[]{0xFFFFD0A8, 0xFFFFA57E});
                pb.setCornerRadius(Icons.dp(this, 15));
                play.setBackground(pb);
                play.setPadding(Icons.dp(this, 13), Icons.dp(this, 7), Icons.dp(this, 13), Icons.dp(this, 7));
                play.setOnClickListener(v -> {
                    Haptics.click(this);
                    MusicStore.playPlaylist(this, pl, 0);
                    toast("正在播放 AI 歌单《" + pl.name + "》");
                    startActivity(new Intent(this, MusicPlayerActivity.class));
                });
                row.addView(play);

                Icons.press(row);
                row.setOnClickListener(v -> {
                    Haptics.tap(this);
                    showAiPlaylistSheet(pl);
                });
                row.setOnLongClickListener(v -> {
                    Haptics.hold(this);
                    GlassDialog.make(this)
                            .icon("music")
                            .title("删除歌单")
                            .message("要删除《" + pl.name + "》吗？不会删除本地歌曲。")
                            .secondary("取消", null)
                            .primary("删除", d -> {
                                MusicStore.removeAiPlaylist(this, pl.id);
                                bindAiPlaylistCard();
                                toast("已删除歌单");
                            }).show();
                    return true;
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = Icons.dp(this, 9);
                sec.addView(row, rlp);
            }
        }
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 18);
        int aiIndex = hero.indexOfChild(findViewById(R.id.aiCard));
        if (aiIndex >= 0) hero.addView(sec, aiIndex + 1, slp);
        else hero.addView(sec, slp);
    }

    /** 点开 AI 歌单：完整歌单列表，每首歌都能直接点播。 */
    private void showAiPlaylistSheet(final MusicStore.Playlist pl) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Icons.dp(this, 4), Icons.dp(this, 2), Icons.dp(this, 4), Icons.dp(this, 6));
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        for (int i = 0; i < pl.songs.size(); i++) {
            final int pos = i;
            String[] song = pl.songs.get(i);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(Icons.dp(this, 4), Icons.dp(this, 11), Icons.dp(this, 4), Icons.dp(this, 11));
            TextView num = Icons.label(this, String.valueOf(i + 1), 11f, 0x88FFB387);
            num.setWidth(Icons.dp(this, 24));
            item.addView(num);
            LinearLayout names = new LinearLayout(this);
            names.setOrientation(LinearLayout.VERTICAL);
            TextView nt = Icons.label(this, song[1] == null ? "" : song[1], 13f, 0xFFF7F0EB);
            nt.setSingleLine(true);
            nt.setEllipsize(TextUtils.TruncateAt.END);
            names.addView(nt);
            if (song.length > 2 && song[2] != null && !song[2].isEmpty()) {
                TextView sa = Icons.label(this, song[2], 10.5f, 0x88F7F0EB);
                names.addView(sa);
            }
            item.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            ImageView go = new ImageView(this);
            Icons.set(go, "play", 0xFFFFB387);
            int gp = Icons.dp(this, 7);
            go.setPadding(gp, gp, gp, gp);
            item.addView(go, new LinearLayout.LayoutParams(Icons.dp(this, 30), Icons.dp(this, 30)));
            Icons.press(item);
            item.setOnClickListener(v -> {
                Haptics.click(this);
                // 直接按点中的那首开始播整张歌单
                MusicStore.playPlaylist(this, pl, pos);
                toast("正在播放《" + song[1] + "》");
            });
            box.addView(item, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        sv.addView(box);
        GlassDialog.make(this)
                .icon("music")
                .accent(0xFFFFB387)
                .title(pl.name + " · " + pl.songs.size() + " 首")
                .content(sv)
                .secondary("删除歌单", d -> {
                    MusicStore.removeAiPlaylist(this, pl.id);
                    bindAiPlaylistCard();
                    toast("已删除歌单");
                })
                .primary("播放全部", d -> {
                    MusicStore.playPlaylist(this, pl, 0);
                    toast("正在播放 AI 歌单《" + pl.name + "》");
                    startActivity(new Intent(this, MusicPlayerActivity.class));
                }).show();
    }

    // ==================== 识曲中心 ====================
    /** 首页首屏显眼的识曲入口：听歌识曲 / 哼歌识曲 / 链接识曲，并把怎么用直接写在卡片里 */
    private void bindRecognizeBox() {
        LinearLayout box = findViewById(R.id.recognizeBox);
        if (box == null) return;
        box.removeAllViews();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ht = Icons.label(this, "快速识曲", 15f, 0xFFF7F0EB);
        Icons.bold(ht);
        head.addView(ht, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hs = Icons.label(this, "听歌 · 哼唱 · 抖音口令", 10.5f, 0x99FFB387);
        head.addView(hs);
        box.addView(head);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Icons.dp(this, 10), Icons.dp(this, 10), Icons.dp(this, 10), Icons.dp(this, 10));
        Glass.apply(card, 22f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Icons.dp(this, 9);
        box.addView(card, clp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.addView(recognizeTile("mic", "听歌识曲", "靠近音乐\n录 10 秒", 0xFFFFB387, v -> {
            Intent i = new Intent(this, MicRecognizeActivity.class);
            i.putExtra(MicRecognizeActivity.EXTRA_MODE, MicRecognize.MODE_LISTEN);
            startActivity(i);
        }), weightedTile(0));

        row.addView(recognizeTile("wave", "哼歌识曲", "哼唱 / 吹口哨\n10 秒", 0xFFFF8FA8, v -> {
            Intent i = new Intent(this, MicRecognizeActivity.class);
            i.putExtra(MicRecognizeActivity.EXTRA_MODE, MicRecognize.MODE_HUM);
            startActivity(i);
        }), weightedTile(1));

        row.addView(recognizeTile("link", "链接识曲", "复制抖音口令\n自动识别", 0xFFFFCFA8, v ->
                startActivity(new Intent(this, LinkRecognizeActivity.class))), weightedTile(2));

        TextView howTitle = Icons.label(this, "怎么用", 10.5f, 0xCCFFB387);
        Icons.bold(howTitle);
        LinearLayout.LayoutParams htlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htlp.topMargin = Icons.dp(this, 11);
        htlp.leftMargin = Icons.dp(this, 3);
        card.addView(howTitle, htlp);

        TextView how = Icons.label(this,
                "① 点上面按钮 → ② 按页面提示录音 / 粘贴 → ③ 识别后点「播放这首歌」\n"
                + "听歌：靠近正在播放的音乐 · 哼歌：对着麦克风哼/唱/吹口哨 · 链接：复制抖音分享口令",
                10.5f, 0x8CF7F0EB);
        how.setLineSpacing(Icons.dp(this, 3), 1f);
        LinearLayout.LayoutParams hlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp2.topMargin = Icons.dp(this, 4);
        hlp2.leftMargin = Icons.dp(this, 3);
        hlp2.rightMargin = Icons.dp(this, 3);
        card.addView(how, hlp2);
    }

    private LinearLayout.LayoutParams weightedTile(int index) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (index > 0) lp.leftMargin = Icons.dp(this, 8);
        return lp;
    }

    private LinearLayout recognizeTile(String icon, String title, String sub, int accent,
                                       View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(Icons.dp(this, 6), Icons.dp(this, 12), Icons.dp(this, 6), Icons.dp(this, 10));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x16FFFFFF, 0x08FFFFFF});
        bg.setCornerRadius(Icons.dp(this, 16));
        bg.setStroke(Icons.dp(this, 0.8f), 0x22FFFFFF);
        tile.setBackground(bg);

        FrameLayout iconBox = new FrameLayout(this);
        GradientDrawable ib = new GradientDrawable();
        ib.setShape(GradientDrawable.OVAL);
        ib.setColor((accent & 0x00FFFFFF) | 0x26000000);
        ib.setStroke(Icons.dp(this, 0.9f), (accent & 0x00FFFFFF) | 0x66000000);
        iconBox.setBackground(ib);
        ImageView iv = new ImageView(this);
        Icons.set(iv, icon, accent);
        iv.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        iconBox.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tile.addView(iconBox, new LinearLayout.LayoutParams(Icons.dp(this, 36), Icons.dp(this, 36)));

        TextView tv = Icons.label(this, title, 13f, 0xFFF7F0EB);
        Icons.bold(tv);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Icons.dp(this, 7);
        tile.addView(tv, tlp);

        TextView sv = Icons.label(this, sub, 9.5f, 0x99F7F0EB);
        sv.setGravity(Gravity.CENTER);
        sv.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 3);
        tile.addView(sv, slp);

        Icons.press(tile);
        tile.setOnClickListener(v -> {
            Haptics.tap(this);
            click.onClick(v);
        });
        return tile;
    }

    // ==================== 音源 ====================

    private void bindSourceRow() {
        LinearLayout row = findViewById(R.id.sourceRow);
        if (row == null) return;
        row.removeAllViews();
        String cur = MusicSource.pref(this);

        TextView tag = Icons.label(this, "音源", 10f, 0x8CFFFFFF);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tagLp.rightMargin = Icons.dp(this, 8);
        row.addView(tag, tagLp);

        for (String s : MusicSource.ALL) {
            TextView pill = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Icons.dp(this, 30));
            lp.rightMargin = Icons.dp(this, 8);
            pill.setLayoutParams(lp);
            pill.setGravity(android.view.Gravity.CENTER);
            pill.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), 0);
            pill.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f);
            pill.setIncludeFontPadding(false);
            boolean on = s.equals(cur);
            pill.setText(s);
            pill.setTextColor(on ? 0xFF0A0E18 : 0xB3FFFFFF);
            pill.setBackgroundResource(on ? R.drawable.bg_pill_warm : R.drawable.bg_glass_pill);
            Icons.press(pill);
            pill.setOnClickListener(v -> {
                if (s.equals(MusicSource.pref(this))) return;
                Haptics.tap(this);
                MusicSource.setPref(this, s);
                bindSourceRow();
                toast("音源换成" + s);
                // 输入框里已经有词：直接按新源重搜一次，立刻能看到区别
                String kw = etSearch == null ? "" : etSearch.getText().toString().trim();
                if (!kw.isEmpty()) doSearch(kw);
            });
            row.addView(pill);
        }
    }

    // ==================== 场景电台 ====================

    private void bindSceneRow() {
        LinearLayout row = findViewById(R.id.sceneRow);
        if (row == null) return;
        row.removeAllViews();
        String cur = SceneRadio.current(this) == null ? "" : SceneRadio.current(this).key;
        for (SceneRadio.Scene sc : SceneRadio.ALL) {
            TextView pill = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Icons.dp(this, 36));
            lp.rightMargin = Icons.dp(this, 8);
            pill.setLayoutParams(lp);
            pill.setGravity(android.view.Gravity.CENTER);
            pill.setPadding(Icons.dp(this, 16), 0, Icons.dp(this, 16), 0);
            pill.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
            pill.setIncludeFontPadding(false);
            boolean on = sc.key.equals(cur);
            pill.setText(sc.name);
            pill.setTextColor(on ? 0xFF0A0E18 : 0xD9FFFFFF);
            pill.setBackgroundResource(on ? R.drawable.bg_pill_warm : R.drawable.bg_glass_pill);
            Icons.press(pill);
            pill.setOnClickListener(v -> onScene(sc));
            row.addView(pill);
        }
    }

    private void onScene(final SceneRadio.Scene sc) {
        Haptics.tap(this);
        if (sc.accent == 0) {   // 「同频」不是场景，是另一种玩法
            showSameWave();
            return;
        }
        SceneRadio.set(this, sc.key);
        bindSceneRow();
        bindTimeSense();
        toast(sc.name + "电台 · 正在挑歌");

        new Thread(() -> {
            final List<String[]> list = SceneRadio.songs(sc, sc.focus ? 5 : 7);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (list.isEmpty()) {
                    toast("没挑到歌，检查网络");
                    return;
                }
                DailyRecommend.play(this, list);
                startActivity(new Intent(this, MusicPlayerActivity.class));
                if (sc.focus) startFocusTimer();
            });
        }).start();
    }

    /** 专注模式：25 分钟后提醒，不强制停歌 */
    private void startFocusTimer() {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(() -> {
            if (isFinishing()) return;
            Haptics.done(this);
            toast("25 分钟到了，抬头看远一点");
        }, 25 * 60 * 1000L);
        toast("专注 25 分钟，到点提醒你");
    }

    // ==================== 同频共听 ====================

    private void showSameWave() {
        final String mine = SameWave.mine(this);
        String body = "和朋友听同一批歌、同一个顺序。把码发给他，他在这输进去就行，不用连网配对。";
        if (!mine.isEmpty()) body += "\n\n你的码：" + mine + "（已复制）";
        if (!mine.isEmpty()) copyText(mine);

        GlassDialog.make(this)
                .icon("wave")
                .accent(0xFFFFB387)
                .title("同频")
                .message(body)
                .primary("生成一个码", d -> {
                    String code = SameWave.make(this);
                    copyText(code);
                    Haptics.tap(this);
                    toast("码 " + code + " 已复制，发给他");
                    bindSceneRow();
                })
                .secondary("输入他的码", d -> askWaveCode())
                .tertiary("取消", null)
                .show();
    }

    private void askWaveCode() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("四位码");
        et.setTextColor(0xFFFFFFFF);
        et.setHintTextColor(0x66FFFFFF);
        et.setBackgroundColor(0x00000000);
        et.setPadding(Icons.dp(this, 4), Icons.dp(this, 10), Icons.dp(this, 4), Icons.dp(this, 10));
        et.setTextSize(20);
        et.setLetterSpacing(0.3f);
        et.setGravity(android.view.Gravity.CENTER);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);

        GlassDialog.make(this)
                .icon("link")
                .accent(0xFF8FA8FF)
                .title("输入对方的码")
                .message("两边会得到完全一样的队列。")
                .content(et)
                .primary("开始同频", d -> {
                    String code = et.getText() == null ? "" : et.getText().toString();
                    if (!SameWave.valid(code)) {
                        Haptics.reject(this);
                        toast("码是四位字母或数字，再对一眼");
                        return;
                    }
                    List<String[]> q = SameWave.queue(this, code, 12);
                    if (q.isEmpty()) {
                        toast("还没攒够歌，先听几首或用每日推荐");
                        return;
                    }
                    DailyRecommend.play(this, q);
                    startActivity(new Intent(this, MusicPlayerActivity.class));
                    toast("同频 " + code.toUpperCase() + " · 从现在开始同步");
                    bindSceneRow();
                })
                .secondary("取消", null)
                .show();
    }

    // ==================== 音乐记忆 ====================

    private void bindMemoryCard() {
        TextView line = findViewById(R.id.tvMemoryLine);
        TextView song = findViewById(R.id.tvMemorySong);
        TextView count = findViewById(R.id.tvMemoryCount);
        View card = findViewById(R.id.memoryCard);
        if (line == null || song == null || card == null) return;

        int n = MusicMemory.count(this);
        if (count != null) count.setText(n == 0 ? "" : n + " 首记着");

        String[] latest = MusicMemory.latest(this);
        if (latest == null) {
            line.setText("听一首歌，它就会记住你当时在哪儿、什么天气");
            song.setText("");
            return;
        }
        line.setText("你第一次听它，是在 " + latest[2]);
        song.setText(latest[1]);
        card.setOnClickListener(v -> {
            if (latest[1] == null || latest[1].isEmpty()) return;
            DailyRecommend.play(this, java.util.Collections.singletonList(
                    new String[]{latest[0], latest[1], ""}));
            startActivity(new Intent(this, MusicPlayerActivity.class));
        });
    }

    /** 天气 + 穿衣建议 */
    private void refreshWeather() {
        TextView temp = findViewById(R.id.tvWeatherTemp);
        TextView desc = findViewById(R.id.tvWeatherDesc);
        TextView city = findViewById(R.id.tvWeatherCity);
        TextView advice = findViewById(R.id.tvWeatherAdvice);

        WeatherService.Info c = WeatherService.cached(this);
        if (c != null) bindWeather(temp, desc, city, advice, c);

        WeatherService.load(this, info -> {
            if (isFinishing() || info == null) {
                if (info == null && c == null) {
                    desc.setText("天气获取失败");
                    advice.setText("穿什么：按体感增减就行，出门前再看一眼窗外");
                }
                return;
            }
            bindWeather(temp, desc, city, advice, info);
            lastWeather = info;
            // 天气一变，算法推荐的理由也该跟着变
            refreshAlgoCard();
        });
    }

    private void bindWeather(TextView temp, TextView desc, TextView city, TextView advice,
                             WeatherService.Info w) {
        temp.setText(Math.round(w.temp) + "°");
        desc.setText(w.text + " · 体感 " + Math.round(w.feels) + "°");

        StringBuilder sub = new StringBuilder(w.city);
        if (w.tempMax > w.tempMin) {
            sub.append(" · ").append(Math.round(w.tempMin)).append("°~")
                    .append(Math.round(w.tempMax)).append("°");
        }
        city.setText(sub.toString());

        advice.setText("穿什么 · " + w.clothing());

        TextView tag = findViewById(R.id.tvWeatherTag);
        if (tag != null) {
            StringBuilder t = new StringBuilder();
            if (w.humidity > 0) t.append("湿度 ").append(w.humidity).append("%");
            if (w.rainProb > 0) {
                if (t.length() > 0) t.append("　·　");
                t.append("降水 ").append(w.rainProb).append("%");
            }
            if (w.wind > 0) {
                if (t.length() > 0) t.append("　·　");
                t.append("风速 ").append(Math.round(w.wind)).append(" km/h");
            }
            if (t.length() > 0) {
                t.append("　·　").append(w.scene());
                t.append("　·　").append(TimeSense.name());
            }
            tag.setText(t.toString());
            tag.setVisibility(t.length() == 0 ? View.GONE : View.VISIBLE);
        }

        WxIconView icon = findViewById(R.id.wxIcon);
        if (icon != null) icon.setCode(w.code);

        bindForecast(w);
    }

    /** 未来三天：一格一天，图标 + 最高最低 + 降水 */
    private void bindForecast(WeatherService.Info w) {
        LinearLayout row = findViewById(R.id.forecastRow);
        TextView sun = findViewById(R.id.tvSunInfo);

        if (row != null) {
            row.removeAllViews();
            row.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            if (w.days.isEmpty()) {
                row.setVisibility(View.GONE);
            } else {
                row.setVisibility(View.VISIBLE);
                int n = w.days.size();
                for (int i = 0; i < n; i++) {
                    WeatherService.Info.Day d = w.days.get(i);
                    LinearLayout col = new LinearLayout(this);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                    // 每格均分 + 淡底，三格拼成一条预报带；固定宽度会在平板右侧留一截空白
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    if (i > 0) lp.leftMargin = Icons.dp(this, 6);
                    col.setLayoutParams(lp);
                    android.graphics.drawable.GradientDrawable cg =
                            new android.graphics.drawable.GradientDrawable();
                    cg.setCornerRadius(Icons.dp(this, 12));
                    cg.setColor(0x0FFFFFFF);
                    col.setBackground(cg);
                    col.setPadding(0, Icons.dp(this, 8), 0, Icons.dp(this, 8));

                    TextView lab = new TextView(this);
                    lab.setText(d.label);
                    lab.setTextSize(10);
                    lab.setTextColor(0x8CD9BFAE);
                    lab.setLetterSpacing(0.08f);
                    lab.setIncludeFontPadding(false);
                    lab.setGravity(android.view.Gravity.CENTER);
                    col.addView(lab);

                    WxIconView ic = new WxIconView(this);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                            Icons.dp(this, 26), Icons.dp(this, 26));
                    ilp.topMargin = Icons.dp(this, 5);
                    ic.setLayoutParams(ilp);
                    ic.setCode(d.code);
                    col.addView(ic);

                    TextView tmp = new TextView(this);
                    tmp.setText(Math.round(d.max) + "° / " + Math.round(d.min) + "°");
                    tmp.setTextSize(12);
                    tmp.setTextColor(0xF2FFFFFF);
                    tmp.setTypeface(null, android.graphics.Typeface.BOLD);
                    tmp.setIncludeFontPadding(false);
                    tmp.setGravity(android.view.Gravity.CENTER);
                    tmp.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
                    ((LinearLayout.LayoutParams) tmp.getLayoutParams()).topMargin = Icons.dp(this, 4);
                    col.addView(tmp);

                    if (d.rain > 0) {
                        TextView r = new TextView(this);
                        r.setText("降水 " + d.rain + "%");
                        r.setTextSize(9);
                        r.setTextColor(d.rain >= 60 ? 0xCC8FD3FF : 0x668FD3FF);
                        r.setIncludeFontPadding(false);
                        r.setGravity(android.view.Gravity.CENTER);
                        r.setLayoutParams(new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT));
                        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = Icons.dp(this, 2);
                        col.addView(r);
                    }

                    if (i < n - 1) {
                        col.setBackgroundColor(0x00000000);
                    }
                    row.addView(col);
                }
            }
        }

        if (sun != null) {
            StringBuilder sb = new StringBuilder();
            if (!w.sunrise.isEmpty()) sb.append("日出 ").append(w.sunrise);
            if (!w.sunset.isEmpty()) {
                if (sb.length() > 0) sb.append("　·　");
                sb.append("日落 ").append(w.sunset);
            }
            if (w.uv > 0) {
                if (sb.length() > 0) sb.append("　·　");
                sb.append("紫外线 ").append(Math.round(w.uv)).append(uvWord(w.uv));
            }
            if (w.updatedAt > 0) {
                if (sb.length() > 0) sb.append("　·　");
                sb.append("更新 ").append(ago(w.updatedAt));
            }
            sun.setText(sb.toString());
            sun.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
        }
    }

    private static String uvWord(double uv) {
        if (uv >= 8) return " 很强，防晒别省";
        if (uv >= 6) return " 强，涂防晒";
        if (uv >= 3) return " 中等";
        return " 弱";
    }

    private static String ago(long ts) {
        long m = (System.currentTimeMillis() - ts) / 60000L;
        if (m < 1) return "刚刚";
        if (m < 60) return m + " 分钟前";
        return (m / 60) + " 小时前";
    }

    /** 独家算法推荐卡 */
    private List<String[]> lastAlgoSongs;

    private void refreshAlgoCard() {
        TextView why = findViewById(R.id.tvAlgoWhy);
        LinearLayout covers = findViewById(R.id.algoCovers);
        ExclusiveAlgo.Result c = ExclusiveAlgo.cached(this);
        if (c != null) {
            lastAlgoSongs = c.songs;
            why.setText(c.reason + "  ·  长按换一批");
            bindDailyCovers(covers, c.songs);
            return;
        }
        why.setText(feelLine() + "，正在按你的口味算…");
        ExclusiveAlgo.ensure(this, lastWeather, r -> {
            if (isFinishing()) return;
            lastAlgoSongs = r.songs;
            why.setText(r.songs.isEmpty() ? "还没攒够口味数据，多听几首再来看"
                    : r.reason + "  ·  长按换一批");
            bindDailyCovers(covers, r.songs);
        });
    }

    private WeatherService.Info lastWeather;

    private String feelLine() {
        if (lastWeather == null) return "按你的口味";
        return "按你的口味 + " + lastWeather.scene();
    }

    /** 主题歌单：两列网格，点进去就是搜这个词 */
    private View playlistCard(final String name, String sub) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginEnd(Icons.dp(this, 10));
        box.setLayoutParams(lp);
        box.setPadding(Icons.dp(this, 14), Icons.dp(this, 14),
                Icons.dp(this, 14), Icons.dp(this, 14));
        Glass.apply(box, 18);

        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(13);
        t.setTextColor(0xFFEAF2FA);
        box.addView(t);

        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(9);
        s.setTextColor(0x8C8FD9BF);
        s.setPadding(0, Icons.dp(this, 4), 0, 0);
        box.addView(s);

        box.setOnClickListener(v -> {
            etSearch.setText(name);
            doSearch(name);
        });
        Icons.press(box);
        return box;
    }

    /** 榜单速听：飙升 / 热歌 / 新歌 */
    /** 听歌画像：把本机收藏 + 播放历史算成一张口味卡片 */
    private void showTaste() {
        List<String[]> favs = MusicStore.favorites(this);
        List<String[]> hist = MusicStore.history(this);

        java.util.Map<String, Integer> artists = new java.util.HashMap<>();
        for (String[] s : favs) {
            if (s[2] != null && !s[2].isEmpty()) artists.merge(s[2], 3, Integer::sum);
        }
        for (String[] s : hist) {
            if (s[2] != null && !s[2].isEmpty()) artists.merge(s[2], 1, Integer::sum);
        }
        List<java.util.Map.Entry<String, Integer>> top = new ArrayList<>(artists.entrySet());
        top.sort((a, b) -> b.getValue() - a.getValue());

        StringBuilder sb = new StringBuilder();
        sb.append("收藏 ").append(favs.size()).append(" 首，最近播放 ").append(hist.size()).append(" 首\n\n");
        if (top.isEmpty()) {
            sb.append("还没攒够数据，多听几首就有画像了。");
        } else {
            sb.append("最常听：\n");
            for (int i = 0; i < Math.min(5, top.size()); i++) {
                sb.append(i + 1).append(". ").append(top.get(i).getKey())
                        .append("（").append(top.get(i).getValue()).append(" 次）\n");
            }
            sb.append("\n独家算法会按这张画像挑歌；收藏会加权更多。");
        }

        GlassDialog.make(this)
                .icon("user")
                .title("听歌画像")
                .message(sb.toString().trim())
                .tertiary("看推荐", d -> startActivity(new Intent(this, RecommendActivity.class)))
                .primary("知道了", null)
                .show();
    }

    /** 时间感应：问候 / 副标题 / 强调色随时段切换 */
    private void bindTimeSense() {
        TextView greet = findViewById(R.id.tvGreet);
        TextView greetSub = findViewById(R.id.tvGreetSub);
        if (greet != null) {
            String who = new LocalAccount(this).name();
            greet.setText(TimeSense.greet(who.isEmpty() ? null : who));
            greet.setTextColor(0xFFF4F9FF);
            greet.setTypeface(android.graphics.Typeface.create("sans-serif-light",
                    android.graphics.Typeface.NORMAL));
            greet.setLetterSpacing(0.02f);
            // 每次回到首页轻轻浮上来，别硬邦邦地出现
            greet.setAlpha(0f);
            greet.setTranslationY(Icons.dp(this, 10));
            greet.animate().alpha(1f).translationY(0f)
                    .setDuration(420)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        }
        if (greetSub != null) {
            String echo = Echo.hint(this);
            greetSub.setText(echo.isEmpty()
                    ? TimeSense.line() + " · " + DailyRecommend.todayLabel()
                    : echo + " · " + DailyRecommend.todayLabel());
        }
        View badge = findViewById(R.id.timeBadge);
        if (badge != null) {
            // 选了场景电台就整站换成场景色，没选才跟时段走
            SceneRadio.Scene scene = SceneRadio.current(this);
            int c = scene == null ? TimeSense.accent() : scene.accent;
            android.graphics.drawable.GradientDrawable g =
                    new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            g.setCornerRadius(Icons.dp(this, 20));
            g.setColor((c & 0x00FFFFFF) | 0x2E000000);
            g.setStroke(1, (c & 0x00FFFFFF) | 0x66000000);
            badge.setBackground(g);
            Icons.press(badge);
            if (badge instanceof TextView) {
                ((TextView) badge).setText(scene == null ? TimeSense.name() : scene.name);
                ((TextView) badge).setTextColor(c);
                badge.setOnClickListener(scene == null ? null : v -> {
                    SceneRadio.clear(this);
                    bindSceneRow();
                    bindTimeSense();
                    toast("已退出" + scene.name + "电台");
                });
            }
        }
    }

    /** 心情推荐：先问心情，再出歌 */
    private void showMoodPick() {
        final android.app.Dialog[] holder = new android.app.Dialog[1];
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < MoodPick.MOODS.length; i++) {
            final String mood = MoodPick.MOODS[i];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), 0);

            ImageView ic = new ImageView(this);
            Icons.set(ic, MoodPick.ICONS[i], TimeSense.accent());
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(this, 20), Icons.dp(this, 20));
            ilp.rightMargin = Icons.dp(this, 12);
            row.addView(ic, ilp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setText(mood);
            t.setTextSize(14);
            t.setTextColor(0xFFEAF2FA);
            col.addView(t);
            TextView sub = new TextView(this);
            sub.setText(MoodPick.SUBS[i]);
            sub.setTextSize(10);
            sub.setTextColor(0x8C8FD9BF);
            col.addView(sub);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Icons.dp(this, 16));
            g.setColor(0x0FFFFFFF);
            row.setBackground(g);

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Icons.dp(this, 54));
            rlp.bottomMargin = Icons.dp(this, 8);
            box.addView(row, rlp);

            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                toast("正在按「" + mood + "」挑歌…");
                MoodPick.pick(this, mood, (n, m) -> {
                    if (isFinishing()) return;
                    if (n <= 0) {
                        toast("没挑到合适的，换个心情试试");
                        return;
                    }
                    toast(m + " · 排了 " + n + " 首");
                    startActivity(new Intent(this, MusicPlayerActivity.class));
                });
            });
            Icons.press(row);
        }

        holder[0] = GlassDialog.make(this)
                .icon("heart")
                .title("现在什么心情")
                .message("选一个，直接给你排一条流")
                .content(box)
                .primary("算了", null)
                .show();
    }

    /** 声音记忆：这个钟点你通常听什么 */
    private void playEcho() {
        String hint = Echo.hint(this);
        toast(hint.isEmpty() ? "正在翻这个钟点的记忆…" : hint);
        Echo.play(this, (n, line) -> {
            if (isFinishing()) return;
            if (n <= 0) {
                toast(line);
                return;
            }
            toast(line);
            startActivity(new Intent(this, MusicPlayerActivity.class));
        });
    }

    // ================= 5 个概念功能 =================

    /** ③ 此刻电台：这个小时 + 这份天气，临时排一条电台流 */
    private void startNowRadio() {
        toast("此刻电台 · 正在按这个点钟 + 天气排歌…");
        NowRadio.start(this, lastWeather, (n, why) -> {
            if (isFinishing()) return;
            if (n <= 0) {
                toast(why);
                return;
            }
            toast(why);
            startActivity(new Intent(this, MusicPlayerActivity.class));
        });
    }

    /** ⑤ 情绪卡：把此刻这一句歌词，配天气做成一张卡 */
    private void makeMoodCard() {
        toast("正在从这首歌里抽一句…");
        MoodCard.make(this, lastWeather, new MoodCard.Cb() {
            @Override
            public void onDone(final Uri uri, String line) {
                if (isFinishing()) return;
                GlassDialog.make(MainActivity.this)
                        .icon("star")
                        .title("情绪卡已经好了")
                        .message("「" + line + "」\n\n已存到相册 · 图片/XiaoLingPro")
                        .tertiary("分享这张卡", d -> {
                            Intent i = new Intent(Intent.ACTION_SEND);
                            i.setType("image/png");
                            i.putExtra(Intent.EXTRA_STREAM, uri);
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            try {
                                startActivity(Intent.createChooser(i, "分享情绪卡"));
                            } catch (Exception e) {
                                toast("这台机器没有可分享的应用");
                            }
                        })
                        .primary("知道了", null)
                        .show();
            }

            @Override
            public void onFail(String msg) {
                toast(msg);
            }
        });
    }

    /** ④ 听歌时间轴：24 小时柱状分布 + 最活跃时段 + 那个点的歌手 */
    private void showTimeline() {
        final int[] hours = PlayLog.hours(this);
        int total = PlayLog.total(this);
        if (total <= 0) {
            toast("还没有记录，先听几首再来看");
            return;
        }
        int peak = PlayLog.peakHour(this);
        String who = peak >= 0 ? PlayLog.topArtist(this, peak) : "";
        String head = "一共记下 " + total + " 次播放";
        if (peak >= 0) {
            head += "\n最活跃：" + peak + ":00 · " + PlayLog.label(peak);
            if (!who.isEmpty()) head += " · 常听 " + who;
        }
        head += "\n\n颜色越亮，那个小时听得越多。";

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Icons.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);

        TextView tv = new TextView(this);
        tv.setText(head);
        tv.setTextSize(13);
        tv.setTextColor(0xFFEAF2FA);
        tv.setLineSpacing(Icons.dp(this, 4), 1f);
        box.addView(tv);

        View chart = new View(this) {
            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                int w = getWidth();
                int h = getHeight();
                int bw = w / 28;
                int gap = (w - bw * 24) / 25;
                int max = 1;
                for (int v : hours) max = Math.max(max, v);
                android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                android.graphics.Paint label = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                label.setColor(0x66EAF2FA);
                label.setTextSize(Icons.dp(MainActivity.this, 8));
                for (int i = 0; i < 24; i++) {
                    int bh = (int) ((h - Icons.dp(MainActivity.this, 26)) * (hours[i] / (float) max));
                    bh = Math.max(bh, hours[i] > 0 ? Icons.dp(MainActivity.this, 3) : Icons.dp(MainActivity.this, 1));
                    int left = gap + i * (bw + gap);
                    p.setColor(hours[i] == 0 ? 0x1FFFFFFF : (i == peak ? 0xFFFFB387 : 0x8C8FD9BF));
                    canvas.drawRoundRect(left, h - Icons.dp(MainActivity.this, 18) - bh,
                            left + bw, h - Icons.dp(MainActivity.this, 18), bw / 2f, bw / 2f, p);
                }
                for (int i = 0; i < 24; i += 6) {
                    int left = gap + i * (bw + gap);
                    canvas.drawText(i + "点", left, h - Icons.dp(MainActivity.this, 3), label);
                }
            }
        };
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Icons.dp(this, 180));
        clp.topMargin = Icons.dp(this, 14);
        chart.setLayoutParams(clp);
        box.addView(chart);

        GlassDialog.make(this)
                .icon("clock")
                .title("听歌时间轴")
                .content(box)
                .primary("知道了", null)
                .show();
    }

    // ② 双螺旋比例：个人 vs 大众
    private void showRatioDialog() {
        int cur = Math.round(ExclusiveAlgo.getRatio(this) * 100);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Icons.dp(this, 20);
        box.setPadding(pad, pad, pad, pad);

        final TextView tip = new TextView(this);
        tip.setText("个人 " + cur + "% · 大众 " + (100 - cur) + "%");
        tip.setTextColor(0xFFEAF2FA);
        tip.setTextSize(14);
        box.addView(tip);

        final android.widget.SeekBar sb = new android.widget.SeekBar(this);
        sb.setMax(70);
        sb.setProgress(Math.max(0, cur - 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(this, 12);
        sb.setLayoutParams(lp);
        box.addView(sb);

        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar s, int p, boolean fromUser) {
                int v = p + 20;
                tip.setText("个人 " + v + "% · 大众 " + (100 - v) + "%");
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar s) {
            }
        });

        GlassDialog.make(this)
                .icon("shuffle")
                .title("双螺旋比例")
                .message("个人通道看收藏、常听歌手、跳过记录和天气；大众通道看热歌 / 飙升 / 新歌榜。偏个人更懂你，偏大众更多新歌。")
                .content(box)
                .secondary("取消", null)
                .primary("应用", d -> {
                    ExclusiveAlgo.setRatio(this, (sb.getProgress() + 20) / 100f);
                    refreshAlgoCard();
                    toast("已按新比例重算");
                })
                .show();
    }

    private void applyRelay(int ms, String label) {
        MusicService.setRelayMs(this, ms);
        MusicService.setRelayOn(this, true);
        toast("交叠已设为 " + label);
    }

    // ① 旋律接力开关
    private void showRelayDialog() {
        final boolean on = MusicService.relayOn(this);
        final int ms = MusicService.relayMs(this);
        String[] secs = {"3 秒", "4 秒", "6 秒", "8 秒"};
        int sel = ms <= 3000 ? 0 : ms <= 4000 ? 1 : ms <= 6000 ? 2 : 3;
        GlassDialog.make(this)
                .icon("wave")
                .title("旋律接力")
                .message("自然播完或切歌时上一首不硬断：结尾前 " + (ms / 1000)
                        + " 秒开始交叠，上一首渐弱、新歌从 0 淡入，两段旋律托在一起。"
                        + "关掉就跑 0.4 秒的极短过渡（几乎无缝，但没有交叠感）。")
                .tertiary("调时长", d -> {
                    final int[] v = {3000, 4000, 6000, 8000};
                    GlassDialog.make(this)
                            .icon("timer")
                            .title("交叠多久")
                            .message("越长过渡越绵，越短越利落")
                            .secondary(secs[0], dd -> applyRelay(v[0], secs[0]))
                            .secondary(secs[1], dd -> applyRelay(v[1], secs[1]))
                            .primary(secs[2], dd -> applyRelay(v[2], secs[2]))
                            .show();
                })
                .secondary("关闭", d -> {
                    MusicService.setRelayOn(this, false);
                    toast("旋律接力已关闭");
                })
                .primary(on ? "保持开启" : "开启", d -> {
                    MusicService.setRelayOn(this, true);
                    toast("旋律接力已开启");
                })
                .show();
    }

    private void addQuick(LinearLayout row, String icon, String title, String sub,
                          View.OnClickListener click) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginEnd(Icons.dp(this, 10));
        box.setLayoutParams(lp);
        box.setPadding(0, Icons.dp(this, 14), 0, Icons.dp(this, 14));
        Glass.apply(box, 20);

        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(Icons.dp(this, 22), Icons.dp(this, 22)));
        Icons.set(iv, icon, Icons.CYAN);
        box.addView(iv);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(12);
        t.setTextColor(0xFFEAF2FA);
        t.setPadding(0, Icons.dp(this, 8), 0, 0);
        box.addView(t);

        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(9);
        s.setTextColor(0x8C8FD9BF);
        s.setPadding(0, Icons.dp(this, 3), 0, 0);
        box.addView(s);

        box.setOnClickListener(click);
        Icons.press(box);
        row.addView(box);
    }

    /** 刷新每日推荐卡：数量 + 前三张封面 */
    private void refreshDailyCard() {
        TextView sub = findViewById(R.id.tvDailySub);
        LinearLayout covers = findViewById(R.id.dailyCovers);
        List<String[]> cached = DailyRecommend.cached(this);
        if (!cached.isEmpty()) {
            sub.setText("今天为你挑了 " + cached.size() + " 首");
            bindDailyCovers(covers, cached);
        } else {
            sub.setText("正在挑歌…");
            DailyRecommend.ensure(this, list -> {
                if (isFinishing()) return;
                sub.setText(list.isEmpty() ? "今天没挑到歌，检查网络后再进来看"
                        : "今天为你挑了 " + list.size() + " 首");
                bindDailyCovers(covers, list);
            });
        }
    }

    private void bindDailyCovers(LinearLayout row, List<String[]> songs) {
        row.removeAllViews();
        if (songs == null || songs.isEmpty()) return;
        // 封面固定尺寸。之前用 weight 平分，平板上每张会被拉成 200×84 的宽条，图全变形
        int side = Icons.dp(this, 82);
        int heroW = Math.round(side * 1.58f);   // 第一张做主角，横向宽一点
        int gap = Icons.dp(this, 8);
        int avail = row.getWidth() > 0
                ? row.getWidth()
                : Icons.dp(this, Math.min(Adaptive.contentMaxDp(this) - 56, 700));
        int rest = Math.max(0, avail - heroW - gap);
        int fit = Math.max(1, 1 + (rest + gap) / (side + gap));
        int n = Math.min(fit, songs.size());
        for (int i = 0; i < n; i++) {
            final String rid = songs.get(i)[0];
            ImageView iv = new ImageView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    i == 0 ? heroW : side, side);
            lp.setMarginEnd(gap);
            iv.setOnClickListener(v -> {
                DailyRecommend.play(MainActivity.this, songs);
                startActivity(new Intent(MainActivity.this, MusicPlayerActivity.class));
            });
            iv.setLayoutParams(lp);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Glass.apply(iv, 16);
            Icons.set(iv, "music", 0x66FFB387);
            CoverLoader.into(iv, rid);
            row.addView(iv);
        }
    }

    private void initLaunchers() {
        pickAvatar = registerForActivityResult(new GalleryContract(), uri -> {
            if (uri == null) return;
            UserProfile.saveAvatar(this, uri);
            bindAvatar();
            toast("头像已更新");
        });
        pickWallImage = registerForActivityResult(new GalleryContract(), uri -> {
            if (uri == null) return;
            if (WallpaperUtil.importMedia(this, uri, false)) {
                applyWallpaper(true);
                toast("背景已更换（已保存）");
            } else {
                toast("这张图导入失败了，换一张试试");
            }
        });
        pickWallVideo = registerForActivityResult(new GalleryContract(), uri -> {
            if (uri == null) return;
            if (WallpaperUtil.importMedia(this, uri, true)) {
                applyWallpaper(true);
                toast("动态背景已更换（已保存）");
            } else {
                toast("这个视频导入失败了，换一个小一点的");
            }
        });

        avatarBox.setOnClickListener(v -> pickAvatar.launch(false));
        avatarBox.setOnLongClickListener(v -> {
            UserProfile.setAvatar(this, "");
            bindAvatar();
            toast("已恢复默认头像");
            return true;
        });
    }

    private void keepPermission(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
    }

    private void bindAvatar() {
        String saved = UserProfile.avatar(this);
        int fallback = getResources().getIdentifier("author_avatar", "drawable", getPackageName());
        Object src = null;
        if (!saved.isEmpty()) src = WallpaperUtil.toUri(saved);
        else if (fallback != 0) src = fallback;

        if (src == null) {
            ivAvatar.setVisibility(View.GONE);
            tvAvatarLetter.setVisibility(View.VISIBLE);
        } else {
            ivAvatar.setVisibility(View.VISIBLE);
            tvAvatarLetter.setVisibility(View.GONE);
            Glide.with(this).load(src).transform(new CircleCrop()).into(ivAvatar);
        }
    }

    // ==================== 搜索 ====================
    /**
     * 搜索时把顶栏（头像 / 品牌 / 两个入口）平滑收到 0 高，搜索框直接顶到状态栏下；
     * 以前这里要么顶栏被键盘顶走、要么留下一条空的 header 带，怎么看都缺一块。
     */
    private void setHeaderCollapsed(boolean collapse) {
        if (headerBox == null || headerCollapsed == collapse) return;
        headerCollapsed = collapse;
        if (headerFullH <= 0) {
            int h = headerBox.getHeight();
            headerFullH = h > 0 ? h : Icons.dp(this, 48);
        }
        if (searchTopOrig < 0 && searchBox != null && searchBox.getLayoutParams() instanceof android.widget.LinearLayout.LayoutParams) {
            searchTopOrig = ((android.widget.LinearLayout.LayoutParams) searchBox.getLayoutParams()).topMargin;
        }
        if (headerAnim != null) headerAnim.cancel();
        android.view.ViewGroup.LayoutParams hlp = headerBox.getLayoutParams();
        int from = hlp.height >= 0 ? hlp.height : (collapse ? headerFullH : 0);
        final int to = collapse ? 0 : headerFullH;
        final int topTo = collapse ? Icons.dp(this, 4) : Math.max(0, searchTopOrig);
        headerAnim = android.animation.ValueAnimator.ofInt(from, to);
        headerAnim.setDuration(230);
        headerAnim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0.85f, 0.25f, 1f));
        headerAnim.addUpdateListener(a -> {
            int v = (Integer) a.getAnimatedValue();
            android.view.ViewGroup.LayoutParams lp = headerBox.getLayoutParams();
            if (lp.height != v) {
                lp.height = v;
                headerBox.setLayoutParams(lp);
            }
            headerBox.setAlpha(headerFullH > 0 ? v / (float) headerFullH : 0f);
            if (searchBox != null && searchBox.getLayoutParams() instanceof android.widget.LinearLayout.LayoutParams) {
                android.widget.LinearLayout.LayoutParams slp =
                        (android.widget.LinearLayout.LayoutParams) searchBox.getLayoutParams();
                if (slp.topMargin != topTo) {
                    slp.topMargin = topTo;
                    searchBox.setLayoutParams(slp);
                }
            }
        });
        headerAnim.start();
    }

    private void initSearch() {
        if (etSearch != null) {
            etSearch.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int st, int c, int a) {
                }

                @Override
                public void onTextChanged(CharSequence s, int st, int b, int c) {
                    boolean has = s != null && s.toString().trim().length() > 0;
                    setHeaderCollapsed(searchMode || has);
                    if (searchMode && !has && searchPanel != null
                            && searchPanel.getVisibility() != View.VISIBLE) {
                        refreshSearchPanel();
                        switchArea(searchPanel);
                    }
                }

                @Override
                public void afterTextChanged(android.text.Editable s) {
                }
            });
        }
        // 聚焦时描一圈暖边，让人知道现在能打字
        etSearch.setOnFocusChangeListener((v, has) -> {
            if (searchBox == null) return;
            searchBox.animate().scaleX(has ? 1.01f : 1f).scaleY(has ? 1.01f : 1f)
                    .setDuration(180).start();
            searchBox.setSelected(has);
            searchBox.invalidate();
        });
        // 手指一碰搜索框就进入搜索态：顶栏收起、下面换成搜索历史 + 大家都在搜
        etSearch.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == android.view.MotionEvent.ACTION_UP && !searchMode) enterSearchMode();
            return false;
        });
        etSearch.setOnClickListener(v -> enterSearchMode());
        View cancel = findViewById(R.id.tvSearchCancel);
        if (cancel != null) {
            cancel.setOnClickListener(v -> {
                Haptics.tap(this);
                exitSearch();
            });
            Icons.press(cancel);
        }
        etSearch.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                doSearch(etSearch.getText().toString());
                return true;
            }
            return false;
        });
        findViewById(R.id.btnGo).setOnClickListener(v -> doSearch(etSearch.getText().toString()));
        // 长按搜索框直接翻出最近搜过的东西，不用再一个字一个字敲
        etSearch.setOnLongClickListener(v -> {
            java.util.List<String> ks = MusicStore.keywords(this);
            if (ks.isEmpty()) {
                toast("还没有搜索记录");
                return true;
            }
            int n = Math.min(ks.size(), 10);
            final String[] labels = new String[n];
            String[] icons = new String[n];
            for (int i = 0; i < n; i++) {
                labels[i] = ks.get(i);
                icons[i] = "search";
            }
            Haptics.tap(this);
            Sheet.show(this, "最近搜过", icons, labels, which -> {
                etSearch.setText(labels[which]);
                doSearch(labels[which]);
            });
            return true;
        });
        findViewById(R.id.btnClear).setOnClickListener(v -> {
            etSearch.setText("");
            if (searchMode) {
                curKey = "";
                data.clear();
                if (loading != null) loading.setVisibility(View.GONE);
                ensureSearchPanel();
                refreshSearchPanel();
                switchArea(searchPanel);
                setHeaderCollapsed(true);
                showKeyboard();
            } else {
                data.clear();
                render();
            }
        });
    }

    // ==================== 搜索态：历史 / 热搜 / 退出回主页 ====================
    private void ensureSearchPanel() {
        if (searchPanel != null) return;
        android.view.ViewGroup content = findViewById(R.id.content);
        int at = content.indexOfChild(playerBar);
        if (at < 0) at = content.getChildCount();
        searchPanel = makeArea();
        searchPanelList = (LinearLayout) ((android.view.ViewGroup) searchPanel).getChildAt(0);
        ((androidx.core.widget.NestedScrollView) searchPanel).setPadding(
                Icons.dp(this, 2), Icons.dp(this, 10), Icons.dp(this, 2), Icons.dp(this, 10));
        searchPanel.setVisibility(View.GONE);
        content.addView(searchPanel, at, areaLp());
    }

    private void enterSearchMode() {
        if (searchMode) return;
        searchMode = true;
        View cancel = findViewById(R.id.tvSearchCancel);
        if (cancel != null) cancel.setVisibility(View.VISIBLE);
        ensureSearchPanel();
        refreshSearchPanel();
        switchArea(searchPanel);
        setHeaderCollapsed(true);
        if (loading != null) loading.setVisibility(View.GONE);
        etSearch.postDelayed(this::showKeyboard, 60);
    }

    /** 退出搜索态：清掉关键词与结果，回到主页（每日推荐首屏） */
    private void exitSearch() {
        searchMode = false;
        if (etSearch != null) {
            etSearch.setText("");
            etSearch.clearFocus();
        }
        hideKeyboard();
        curKey = "";
        page = 0;
        loadingMore = false;
        hasMore = false;
        data.clear();
        searchCache.clear();
        if (loading != null) loading.setVisibility(View.GONE);
        if (emptyBox instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) emptyBox).scrollTo(0, 0);
        }
        View cancel = findViewById(R.id.tvSearchCancel);
        if (cancel != null) cancel.setVisibility(View.GONE);
        if (searchPanel != null) searchPanel.setVisibility(View.GONE);
        setTab(TAB_HOME);
        setHeaderCollapsed(false);
        render();
    }

    private void showKeyboard() {
        try {
            if (etSearch == null) return;
            if (!etSearch.hasFocus()) etSearch.requestFocus();
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(etSearch,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        } catch (Exception ignored) {
        }
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm == null) return;
            View f = getCurrentFocus();
            if (f != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
            else if (etSearch != null) imm.hideSoftInputFromWindow(etSearch.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private void refreshSearchPanel() {
        if (searchPanelList == null) return;
        searchPanelList.removeAllViews();
        java.util.List<String> ks = MusicStore.keywords(this);

        // 链接识曲入口：复制抖音分享口令，直接识别背景音乐
        LinearLayout recCard = new LinearLayout(this);
        recCard.setOrientation(LinearLayout.HORIZONTAL);
        recCard.setGravity(Gravity.CENTER_VERTICAL);
        recCard.setPadding(Icons.dp(this, 14), Icons.dp(this, 12), Icons.dp(this, 12), Icons.dp(this, 12));
        Glass.apply(recCard, 20f);
        LinearLayout.LayoutParams rclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rclp.bottomMargin = Icons.dp(this, 14);
        recCard.setLayoutParams(rclp);

        FrameLayout recIconBox = new FrameLayout(this);
        GradientDrawable recIconBg = new GradientDrawable();
        recIconBg.setShape(GradientDrawable.OVAL);
        recIconBg.setColor(0x26FFB387);
        recIconBg.setStroke(Icons.dp(this, 0.8f), 0x66FFB387);
        recIconBox.setBackground(recIconBg);
        ImageView recIcon = new ImageView(this);
        Icons.set(recIcon, "music", 0xFFFFB387);
        recIcon.setPadding(Icons.dp(this, 10), Icons.dp(this, 10), Icons.dp(this, 10), Icons.dp(this, 10));
        recIconBox.addView(recIcon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        recCard.addView(recIconBox, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        LinearLayout recCol = new LinearLayout(this);
        recCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rcl = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rcl.leftMargin = Icons.dp(this, 12);
        TextView recTitle = Icons.label(this, "链接识曲 · 抖音背景音乐", 14f, 0xFFF7F0EB);
        Icons.bold(recTitle);
        recCol.addView(recTitle);
        TextView recSub = Icons.label(this, "先查汽水音乐 → AHA · Shazam · 酷狗/酷我 · 页面标注，多引擎交叉识别", 11f, 0x99F7F0EB);
        LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rslp.topMargin = Icons.dp(this, 3);
        recCol.addView(recSub, rslp);
        recCard.addView(recCol, rcl);

        TextView recGo = Icons.label(this, "去识曲", 12f, 0xE6FFB387);
        Icons.bold(recGo);
        recGo.setPadding(Icons.dp(this, 10), Icons.dp(this, 8), Icons.dp(this, 2), Icons.dp(this, 8));
        recCard.addView(recGo);
        Icons.press(recCard);
        recCard.setOnClickListener(v -> {
            Haptics.tap(this);
            startActivity(new Intent(this, LinkRecognizeActivity.class));
        });
        searchPanelList.addView(recCard);

        // 搜索历史
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Icons.dp(this, 4);
        hlp.bottomMargin = Icons.dp(this, 10);
        head.setLayoutParams(hlp);

        TextView title = Icons.label(this, "搜索历史", 15f, 0xFFF7F0EB);
        Icons.bold(title);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!ks.isEmpty()) {
            TextView clear = Icons.label(this, "清空", 12f, 0xB3FFB387);
            clear.setPadding(Icons.dp(this, 12), Icons.dp(this, 6),
                    Icons.dp(this, 4), Icons.dp(this, 6));
            clear.setOnClickListener(v -> {
                Haptics.tap(this);
                MusicStore.clearKeywords(this);
                refreshSearchPanel();
            });
            Icons.press(clear);
            head.addView(clear);
        }
        searchPanelList.addView(head);

        if (ks.isEmpty()) {
            TextView none = Icons.label(this, "还没有搜索记录 · 搜过的歌会留在这里", 12f, 0x73F7F0EB);
            none.setPadding(Icons.dp(this, 2), Icons.dp(this, 2), 0, Icons.dp(this, 14));
            searchPanelList.addView(none);
        } else {
            searchPanelList.addView(makeChipFlow(ks));
        }

        // 大家都在搜
        TextView hotTitle = Icons.label(this, "大家都在搜", 15f, 0xFFF7F0EB);
        Icons.bold(hotTitle);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Icons.dp(this, 14);
        tlp.bottomMargin = Icons.dp(this, 10);
        hotTitle.setLayoutParams(tlp);
        searchPanelList.addView(hotTitle);

        String[] hot = {"周杰伦", "晴天", "林俊杰", "邓紫棋", "陈奕迅",
                "薛之谦", "孤勇者", "起风了", "稻香", "告白气球"};
        searchPanelList.addView(makeHotList(hot));
    }

    /** 搜索历史标签：按宽度自动换行的小胶囊 */
    private View makeChipFlow(java.util.List<String> words) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        float dpD = getResources().getDisplayMetrics().density;
        int maxW = screenW - Math.round(dpD * (16 * 2 + 8));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int used = 0;
        android.graphics.Paint pm = new android.graphics.Paint();
        pm.setTextSize(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f, getResources().getDisplayMetrics()));
        for (int i = 0; i < words.size(); i++) {
            final String w = words.get(i);
            int chipW = Math.round(pm.measureText(w)) + Icons.dp(this, 28);
            int chipW2 = chipW + Icons.dp(this, 8);
            if (used > 0 && used + chipW2 > maxW) {
                col.addView(row);
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                used = 0;
            }
            TextView chip = new TextView(this);
            chip.setText(w);
            chip.setSingleLine(true);
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setTextColor(0xE6F7F0EB);
            chip.setIncludeFontPadding(false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Icons.dp(this, 18));
            bg.setColor(0x14FFFFFF);
            bg.setStroke(Icons.dp(this, 0.8f), 0x2EFFFFFF);
            chip.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(this, 36));
            lp.rightMargin = Icons.dp(this, 8);
            lp.bottomMargin = Icons.dp(this, 8);
            chip.setLayoutParams(lp);
            Icons.press(chip);
            chip.setOnClickListener(v -> {
                Haptics.tap(this);
                searchMode = true;
                if (!w.equals(etSearch.getText().toString())) etSearch.setText(w);
                if (etSearch.getText() != null) etSearch.setSelection(etSearch.getText().length());
                doSearch(w);
            });
            row.addView(chip);
            used += chipW2;
        }
        if (row.getChildCount() > 0) col.addView(row);
        return col;
    }

    /** 热门搜索榜：编号 + 关键词 + 箭头，整行可点直接搜 */
    private View makeHotList(String[] hot) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(new GlassDrawable(col, Icons.dp(this, 20)));
        col.setPadding(Icons.dp(this, 14), Icons.dp(this, 6), Icons.dp(this, 14), Icons.dp(this, 6));
        for (int i = 0; i < hot.length; i++) {
            final int rank = i + 1;
            final String kw = hot[i];
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, Icons.dp(this, 10), 0, Icons.dp(this, 10));
            TextView num = Icons.label(this, String.valueOf(rank), 14f,
                    rank <= 3 ? 0xFFFFB387 : 0x66F7F0EB);
            Icons.bold(num);
            num.setGravity(Gravity.CENTER);
            r.addView(num, new LinearLayout.LayoutParams(Icons.dp(this, 26),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView t = Icons.label(this, kw, 14f, 0xE6F7F0EB);
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            ImageView arrow = new ImageView(this);
            Icons.set(arrow, "play", 0x4DF7F0EB);
            r.addView(arrow, new LinearLayout.LayoutParams(Icons.dp(this, 11), Icons.dp(this, 11)));
            Icons.press(r);
            r.setOnClickListener(v -> {
                Haptics.tap(this);
                searchMode = true;
                if (!kw.equals(etSearch.getText().toString())) etSearch.setText(kw);
                doSearch(kw);
            });
            col.addView(r);
            if (i < hot.length - 1) {
                View line = new View(this);
                line.setBackgroundColor(0x14FFFFFF);
                col.addView(line, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 0.7f)));
            }
        }
        return col;
    }

    private void doSearch(String kw) {
        final String key = kw == null ? "" : kw.trim();
        if (key.isEmpty()) {
            toast("输入歌名或歌手");
            return;
        }
        MusicStore.addKeyword(this, key);
        searchMode = true;
        View cancelBtn = findViewById(R.id.tvSearchCancel);
        if (cancelBtn != null) cancelBtn.setVisibility(View.VISIBLE);
        if (searchPanel != null) searchPanel.setVisibility(View.GONE);
        searchCache.clear();
        hideKeyboard();
        if (etSearch != null && !key.equals(etSearch.getText().toString())) {
            etSearch.setText(key);
            etSearch.setSelection(etSearch.getText().length());
        }
        setTab(TAB_HOME);
        curKey = key;
        page = 0;
        hasMore = MusicSource.KUWO.equals(MusicSource.pref(this));
        loadingMore = false;

        loading.setVisibility(View.VISIBLE);
        emptyBox.setVisibility(View.GONE);

        new Thread(() -> {
            List<String[]> r = null;
            String err = null;
            try {
                String src = MusicSource.pref(MainActivity.this);
                r = MusicSource.KUWO.equals(src)
                        ? MusicApi.search(key, 0)
                        : MusicSource.search(src, key);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final List<String[]> result = r;
            final String error = err;
            ui.post(() -> {
                loading.setVisibility(View.GONE);
                if (result == null) {
                    data.clear();
                    render();
                    tvEmpty.setText("这次没搜到 · 点这里重试\n" + (error == null ? "网络好像不太顺" : error));
                    tvEmpty.setOnClickListener(v -> doSearch(key));
                    tvEmpty.setVisibility(View.VISIBLE);
                    return;
                }
                tvEmpty.setOnClickListener(null);
                data.clear();
                data.addAll(result);
                hasMore = result.size() >= 30;
                render();
                MusicMeta.prefetchList(result, 8);
            });
        }).start();
    }

    /** 打开本地音乐独立窗口 */
    private void openLocalMusic() {
        startActivity(new Intent(this, LocalMusicActivity.class));
    }

    /** 滚到底自动翻页，30 首一页，可以一直翻 */
    private void loadMore() {
        if (loadingMore || !hasMore || curKey.isEmpty() || tab != TAB_HOME) return;
        // QQ / 网易云只用来找歌，翻页要回酷我按名匹配，成本太高，一页就够
        if (!MusicSource.KUWO.equals(MusicSource.pref(this))) {
            hasMore = false;
            return;
        }
        loadingMore = true;
        final int nextPage = page + 1;
        new Thread(() -> {
            List<String[]> r = null;
            try {
                r = MusicApi.search(curKey, nextPage);
            } catch (Exception ignored) {
            }
            final List<String[]> res = r;
            ui.post(() -> {
                loadingMore = false;
                if (res == null || res.isEmpty()) {
                    hasMore = false;
                    toast("已经到底了");
                    return;
                }
                page = nextPage;
                hasMore = res.size() >= 30;
                int start = data.size();
                data.addAll(res);
                adapter.notifyItemRangeInserted(start, res.size());
                // 搜完立刻在后台把前几首歌词拉好，播放时直接命中
                MusicMeta.prefetchList(res, 6);
            });
        }).start();
    }

    private TextView makeChip(String text, int color, Runnable click) {
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(11);
        chip.setTextColor(color);
        chip.setPadding(Icons.dp(this, 14), Icons.dp(this, 8),
                Icons.dp(this, 14), Icons.dp(this, 8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 14));
        bg.setColor(0x14FFFFFF);
        bg.setStroke(Icons.dp(this, 0.8f), 0x66FFB387);
        chip.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Icons.dp(this, 8);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> click.run());
        Icons.press(chip);
        return chip;
    }

    // ==================== 导航 ====================
    /**
     * 底栏皮肤：跟搜索框/播放条同一套液态玻璃（GlassDrawable），按底栏在屏幕上的位置
     * 从当前背景底片取样，壁纸/背景是什么环境色它就是什么环境色；选中胶囊用环境色。
     * 原来那套白底/暖黑 + 硬编码绿的蛋蛋皮肤彻底删掉。
     */
    private void applyNavSkin(int t) {
        if (navBar == null) return;
        navBar.setLight(false);
        if (!(navBar.getBackground() instanceof GlassDrawable)) {
            navBar.setBackground(new GlassDrawable(navBar, Icons.dp(this, 28)));
        }
        navBar.setElevation(Icons.dp(this, 10));
    }

    /** 环境色取样完成后，把选中那格的图标也染成同一环境色 */
    private void tintNavIcons(int accent) {
        if (navIcons == null) return;
        int onCol = Icons.mix(accent, 0xFFFFFFFF, 0.42f);
        for (int i = 0; i < TAB_COUNT && i < navIcons.length; i++) {
            if (navIcons[i] == null) continue;
            boolean on = i == tab;
            Icons.set(navIcons[i], TAB_ICON[i], on ? onCol : 0xB3FFFFFF);
            navLabels[i].setTextColor(on ? 0xFFFFFFFF : 0xB3FFFFFF);
        }
    }

    private void initNav() {
        if (navBar == null) return;
        navBar.removeAllViews();
        navIcons = new ImageView[TAB_COUNT];
        navLabels = new TextView[TAB_COUNT];
        for (int i = 0; i < TAB_COUNT; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setContentDescription(TAB_TEXT[i]);

            ImageView ic = new ImageView(this);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(this, 22), Icons.dp(this, 22));
            ilp.gravity = Gravity.CENTER_HORIZONTAL;
            ic.setLayoutParams(ilp);
            Icons.set(ic, TAB_ICON[i], i == 0 ? 0xFFFFFFFF : 0xB3FFFFFF);
            item.addView(ic);

            TextView tv = Icons.label(this, TAB_TEXT[i], 11.5f,
                    i == 0 ? 0xFFFFFFFF : 0xB3FFFFFF);
            tv.setLetterSpacing(0.01f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Icons.dp(this, 2);
            tlp.gravity = Gravity.CENTER_HORIZONTAL;
            tv.setLayoutParams(tlp);
            item.addView(tv);

            navBar.addView(item, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            item.setOnClickListener(v -> onNavClick(idx));
            navIcons[i] = ic;
            navLabels[i] = tv;
        }
        navBar.setOnAccentListener(this::tintNavIcons);
    }

    /** 底栏点击：点别的页正常切；再点一次当前页 → 把它平滑滚回顶部（并给一下轻震） */
    private void onNavClick(int t) {
        if (t == TAB_HOME && searchMode) {
            Haptics.tap(this);
            exitSearch();
            return;
        }
        if (t == tab) {
            scrollTabTop(t);
            Haptics.tap(this);
            return;
        }
        Haptics.tap(this);
        setTab(t);
    }

    private void scrollTabTop(int t) {
        if (t == TAB_APPS) {
            if (storePanel != null) storePanel.scrollTop();
            return;
        }
        if (t == TAB_TOOLS) {
            if (toolsArea instanceof androidx.core.widget.NestedScrollView) {
                ((androidx.core.widget.NestedScrollView) toolsArea).smoothScrollTo(0, 0);
            }
            return;
        }
        if (t == TAB_DOU) {
            if (douArea instanceof androidx.core.widget.NestedScrollView) {
                ((androidx.core.widget.NestedScrollView) douArea).smoothScrollTo(0, 0);
            }
            return;
        }
        if (t == TAB_ME) {
            if (meArea instanceof androidx.core.widget.NestedScrollView) {
                ((androidx.core.widget.NestedScrollView) meArea).smoothScrollTo(0, 0);
            }
            return;
        }
        if (rv != null && rv.getVisibility() == View.VISIBLE) {
            rv.smoothScrollToPosition(0);
        }
        if (emptyBox instanceof android.widget.ScrollView
                && emptyBox.getVisibility() == View.VISIBLE) {
            ((android.widget.ScrollView) emptyBox).smoothScrollTo(0, 0);
        }
    }

    /** 平板上把字号整体放大一点，手机上原样不动 */
    private void adaptTypes() {
        float k = Adaptive.typeScaleFor(this);
        if (k <= 1.001f) return;
        View root = findViewById(android.R.id.content);
        if (root != null) root.post(() -> Adaptive.typeScale(root, k));
    }

    private void setTab(int t) {
        if (t != TAB_HOME && searchMode) {
            // 切去别的 Tab：搜索态静默收起，下次回主页是干净的首屏
            searchMode = false;
            curKey = "";
            data.clear();
            searchCache.clear();
            if (etSearch != null) etSearch.setText("");
            if (searchPanel != null) searchPanel.setVisibility(View.GONE);
            View cb = findViewById(R.id.tvSearchCancel);
            if (cb != null) cb.setVisibility(View.GONE);
            hideKeyboard();
        }
        tab = t;
        applyNavSkin(t);
        int navAcc = navBar != null ? navBar.accentColor() : Icons.CYAN;
        int onNavCol = Icons.mix(navAcc, 0xFFFFFFFF, 0.42f);
        for (int i = 0; i < TAB_COUNT; i++) {
            if (navIcons[i] == null) continue;
            boolean on = i == t;
            int offColor = 0xB3FFFFFF;
            Icons.set(navIcons[i], TAB_ICON[i], on ? onNavCol : offColor);
            navLabels[i].setTextColor(on ? 0xFFFFFFFF : offColor);
        }
        // 选中的那格整体托起来一点，图标再弹一下，比只换颜色有"按下去"的手感
        for (int i = 0; i < TAB_COUNT; i++) {
            if (navIcons[i] == null) continue;
            View item = (View) navIcons[i].getParent();
            if (item != null) {
                item.animate().translationY(i == t ? -Icons.dp(this, 2) : 0f)
                        .setDuration(260)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .start();
            }
        }
        if (t >= 0 && t < TAB_COUNT && navIcons[t] != null) {
            View iconSel = navIcons[t];
            iconSel.setScaleX(0.72f);
            iconSel.setScaleY(0.72f);
            iconSel.animate().scaleX(1f).scaleY(1f).setDuration(320)
                    .setInterpolator(new OvershootInterpolator(2.2f)).start();
        }
        // 选中胶囊由 NavBarView 统一画，切换时会滑过去
        if (navBar != null) navBar.setSelectedIndex(t, true);

        final View in;
        if (t == TAB_TOOLS) in = toolsArea;
        else if (t == TAB_APPS) in = appsArea;
        else if (t == TAB_DOU) in = douArea;
        else if (t == TAB_ME) in = meArea;
        else in = listArea;
        switchArea(in);

        // 搜索框和品牌头只属于「主页」；其它页整块让位给页面自己的标题，顶上也就不空了
        boolean home = t == TAB_HOME;
        if (searchBox != null) searchBox.setVisibility(home ? View.VISIBLE : View.GONE);
        if (headerBox != null) {
            if (home) {
                headerBox.setVisibility(View.VISIBLE);
                boolean hasQ = etSearch != null && etSearch.getText().toString().trim().length() > 0;
                setHeaderCollapsed(searchMode || hasQ);
            } else {
                headerBox.setVisibility(View.GONE);
            }
        }

        if (t == TAB_TOOLS) {
            if (!toolsBuilt) {
                buildTools();
                toolsBuilt = true;
            }
            return;
        }
        if (t == TAB_APPS) {
            return;
        }
        if (t == TAB_DOU) {
            if (!douBuilt) {
                buildDouyin();
                douBuilt = true;
            }
            fillFromClipboard();
            return;
        }
        if (t == TAB_ME) {
            if (!meBuilt) {
                buildMe();
                meBuilt = true;
            }
            return;
        }

        data.clear();
        if (!searchCache.isEmpty()) data.addAll(searchCache);
        render();
        animateList();
    }

    private void buildTools() {
        if (toolsList == null) return;
        toolsList.removeAllViews();
        ToolsPanel.build(this, toolsList, new ToolsPanel.Host() {
            @Override
            public void openParse() {
                setTab(TAB_DOU);
            }

            @Override
            public void toast(String msg) {
                MainActivity.this.toast(msg);
            }
        });
    }

    private void buildApps() {
        if (appsList == null) return;
        appsList.removeAllViews();
        appsList.addView(pageHead("软件", "在线软件库 · 本机应用", "layers"));

        // 在线软件库入口：数据来自服务端，两千多个应用，日/周/总榜
        android.widget.LinearLayout store = new android.widget.LinearLayout(this);
        store.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        store.setGravity(Gravity.CENTER_VERTICAL);
        store.setPadding(Icons.dp(this, 14), Icons.dp(this, 15),
                Icons.dp(this, 14), Icons.dp(this, 15));
        store.setBackground(new GlassDrawable(store, Icons.dp(this, 22)));
        android.widget.LinearLayout.LayoutParams storeLp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        storeLp.bottomMargin = Icons.dp(this, 12);
        store.setLayoutParams(storeLp);

        android.widget.ImageView storeIc = new android.widget.ImageView(this);
        Icons.set(storeIc, "layers", 0xFFFFC9A5);
        android.widget.LinearLayout.LayoutParams sIlp = new android.widget.LinearLayout.LayoutParams(
                Icons.dp(this, 26), Icons.dp(this, 26));
        sIlp.rightMargin = Icons.dp(this, 12);
        store.addView(storeIc, sIlp);

        android.widget.LinearLayout storeCol = new android.widget.LinearLayout(this);
        storeCol.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.TextView storeTitle = Icons.label(this, "在线软件库", 14f, 0xFFF7F0EB);
        Icons.bold(storeTitle);
        storeCol.addView(storeTitle);
        storeCol.addView(Icons.label(this, "两千多个应用 · 日榜 / 周榜 / 总榜 · 分类", 10.5f, 0x8CF7F0EB));
        store.addView(storeCol, new android.widget.LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        android.widget.ImageView storeArrow = new android.widget.ImageView(this);
        Icons.set(storeArrow, "play", 0x8CF7F0EB);
        store.addView(storeArrow, new android.widget.LinearLayout.LayoutParams(
                Icons.dp(this, 16), Icons.dp(this, 16)));
        Icons.press(store);
        store.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, AppStoreActivity.class)));
        appsList.addView(store);

        // 本机应用列表不是原版的东西，撤掉：软件页只留在线软件库
    }

    /** 工具 / 软件页顶部的标题块，跟主页的问候语同一套字重节奏 */
    private View pageHead(String title, String sub, String icon) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(Icons.dp(this, 2), Icons.dp(this, 2), Icons.dp(this, 2), Icons.dp(this, 12));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = Icons.label(this, title, 26f, 0xFFF7F0EB);
        Icons.bold(t);
        t.setLetterSpacing(0.03f);
        col.addView(t);
        TextView st = Icons.label(this, sub, 11f, 0x73F7F0EB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 5);
        st.setLayoutParams(slp);
        col.addView(st);
        h.addView(col);

        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(Icons.dp(this, 26), Icons.dp(this, 26)));
        Icons.set(iv, icon, 0x66FFC9A5);
        h.addView(iv);
        return h;
    }

    /** 三选一切换内容区：先收起其余，再淡入目标 */
    private void switchArea(View in) {
        View[] all = {listArea, douArea, meArea, toolsArea, appsArea, searchPanel};
        for (View v : all) {
            if (v == null || v == in) continue;
            if (v.getVisibility() == View.VISIBLE) {
                v.animate().cancel();
                v.setVisibility(View.GONE);
                v.setAlpha(1f);
                v.setTranslationY(0);
            }
        }
        if (in.getVisibility() != View.VISIBLE) {
            in.setVisibility(View.VISIBLE);
            in.setAlpha(0f);
            in.setTranslationY(Icons.dp(this, 18));
            in.animate().alpha(1f).translationY(0f).setDuration(300)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        }
    }

    private final List<String[]> searchCache = new ArrayList<>();
    private int page = 0;
    private boolean hasMore = true;
    private boolean loadingMore = false;
    private String curKey = "";

    /** 空态下面那颗按钮：没有合适的动作就整颗收起来，别留个摆设 */
    private void setEmptyAction(View btn, String text, Runnable action) {
        if (btn == null) return;
        if (text == null || action == null) {
            btn.setVisibility(View.GONE);
            btn.setOnClickListener(null);
            return;
        }
        btn.setVisibility(View.VISIBLE);
        ((TextView) btn).setText(text);
        btn.setOnClickListener(v -> {
            Haptics.tap(MainActivity.this);
            action.run();
        });
        Icons.press(btn);
    }

    private void animateList() {
        rv.setAlpha(0f);
        rv.setTranslationY(Icons.dp(this, 12));
        rv.animate().alpha(1f).translationY(0f).setDuration(220).start();
    }

    private void render() {
        if (searchPanel != null && searchPanel.getVisibility() == View.VISIBLE
                && (tab != TAB_HOME || !data.isEmpty())) {
            switchArea(listArea);
        }
        if (tab == TAB_HOME && !data.isEmpty()) {
            searchCache.clear();
            searchCache.addAll(data);
        }
        adapter.notifyDataSetChanged();

        boolean empty = data.isEmpty();
        emptyBox.setVisibility(empty ? View.VISIBLE : View.GONE);
        rv.setVisibility(empty ? View.GONE : View.VISIBLE);

        // 主页那套卡片只在「主页 + 没有搜索结果」时出现；
        // 收藏 / 解析页空的时候只留一句提示，不能把主页内容搬过去。
        boolean showHero = empty && tab == TAB_HOME && curKey.isEmpty();
        View hero = findViewById(R.id.homeHero);
        if (hero != null) {
            hero.setVisibility(showHero ? View.VISIBLE : View.GONE);
        }
        if (tvEmpty != null) tvEmpty.setVisibility(showHero ? View.GONE : View.VISIBLE);
        View emptyAction = findViewById(R.id.btnEmptyAction);
        if (empty) {
            if (!curKey.isEmpty()) {
                Icons.set(findViewById(R.id.emptyIcon), "search", 0x99FFC1A3);
                tvEmpty.setText("没有找到「" + curKey + "」\n换个关键词，或者只打歌手名");
                setEmptyAction(emptyAction, "重新搜索", () -> {
                    etSearch.setText("");
                    curKey = "";
                    data.clear();
                    searchMode = true;
                    View cb2 = findViewById(R.id.tvSearchCancel);
                    if (cb2 != null) cb2.setVisibility(View.VISIBLE);
                    ensureSearchPanel();
                    refreshSearchPanel();
                    switchArea(searchPanel);
                    setHeaderCollapsed(true);
                    showKeyboard();
                });
            } else {
                setEmptyAction(emptyAction, null, null);
            }
        } else {
            setEmptyAction(emptyAction, null, null);
        }
    }

    // ==================== 播放 ====================
    /** 打开播放页带淡入，别硬切 */
    private void openPlayer() {
        startActivity(new Intent(this, MusicPlayerActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void initPlayer() {
        btnPlayMini.setOnClickListener(v -> sendAction("TOGGLE"));
        findViewById(R.id.btnNextMini).setOnClickListener(v -> sendAction("NEXT"));
        playerBar.setOnClickListener(v -> openPlayer());
        Icons.press(playerBar);
    }

    private void playFrom(List<String[]> list, int position) {
        if (list == null || list.isEmpty() || position < 0 || position >= list.size()) return;
        ArrayList<String> queue = new ArrayList<>();
        for (String[] s : list) queue.add(s[0] + "\u0001" + s[1] + "\u0001" + s[2]);
        Intent i = new Intent(this, MusicService.class);
        i.setAction("PLAY_QUEUE");
        i.putStringArrayListExtra("queue", queue);
        i.putExtra("index", position);
        startService(i);

        playerBar.setVisibility(View.VISIBLE);
        tvSongName.setText(list.get(position)[1]);
        tvSongSinger.setText(list.get(position)[2]);
        MusicStore.addHistory(this, list.get(position)[0], list.get(position)[1], list.get(position)[2]);
        AiMemory.recordSong(this, list.get(position)[0], list.get(position)[1], list.get(position)[2]);
        String[] cur = list.get(position);
        MusicMeta.prefetch(cur[0], cur[1], cur[2]);
        if (position + 1 < list.size()) {
            String[] nx = list.get(position + 1);
            MusicMeta.prefetch(nx[0], nx[1], nx[2]);
        }
        toast("正在解析音源…");
    }

    private void sendAction(String action) {
        if ("TOGGLE".equals(action)) AiBubbleService.noteMusicUserToggle(this);
        else if ("PAUSE".equals(action)) AiBubbleService.noteMusicUserPause();
        else AiBubbleService.noteMusicUserResume();
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        startService(i);
    }

    private void initReceiver() {
        rx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent != null && MusicStore.ACTION_AI_PLAYLISTS.equals(intent.getAction())) {
                    bindAiPlaylistCard();
                    return;
                }
                String name = intent.getStringExtra("name");
                String singer = intent.getStringExtra("singer");
                boolean isPlaying = intent.getBooleanExtra("playing", false);
                boolean want = intent.getBooleanExtra("want", isPlaying);
                String error = intent.getStringExtra("error");

                if (error != null && !error.isEmpty()) toast(error);

                String pauseWhy = intent.getStringExtra("reason");
                if (pauseWhy != null && !pauseWhy.isEmpty()) {
                    toast(pauseWhy);
                    Haptics.tick(MainActivity.this);
                }
                // 只有纯报错（或打断提示）的广播不带状态：别把播放条图标冲成播放键
                if (!intent.hasExtra("want")) return;

                playing = isPlaying;
                Icons.set(btnPlayMini, want ? "pause" : "play", Icons.TEXT);

                if (name != null && !name.isEmpty()) {
                    playerBar.setVisibility(View.VISIBLE);
                    tvSongName.setText(name);
                    tvSongSinger.setText(singer == null ? "—" : singer);
                }

                long pos = intent.getLongExtra("pos", 0);
                long dur = intent.getLongExtra("dur", 0);
                com.xiaoling.pro.MiniProgress bp = findViewById(R.id.barProgress);
                if (bp != null) {
                    bp.setVisibility(playerBar.getVisibility());
                    bp.setFraction(dur <= 0 ? 0 : pos / (float) dur);
                }

                String rid = intent.getStringExtra("rid");
                if (rid != null && !rid.isEmpty() && !rid.equals(barRid)) {
                    barRid = rid;
                    bindBarCover(rid);
                    if (adapter != null) adapter.notifyDataSetChanged();
                }
            }
        };
        IntentFilter rf = new IntentFilter(MusicService.ACTION_STATE);
        rf.addAction(MusicService.ACTION_SMART_PAUSE);
        rf.addAction(MusicStore.ACTION_AI_PLAYLISTS);
        ContextCompat.registerReceiver(this, rx, rf, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    // ==================== 歌曲菜单 ====================
    /** 播放条显示专辑封面 */
    private void bindBarCover(String rid) {
        Icons.set(ivCoverIcon, "music", Icons.CYAN);
        ivCoverIcon.setPadding(Icons.dp(this, 11), Icons.dp(this, 11),
                Icons.dp(this, 11), Icons.dp(this, 11));
        MusicMeta.load(rid, info -> {
            if (info == null || info.cover == null || info.cover.isEmpty()) return;
            ivCoverIcon.setPadding(0, 0, 0, 0);
            ivCoverIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Glide.with(MainActivity.this)
                    .load(info.cover)
                    .transform(new com.bumptech.glide.load.resource.bitmap.RoundedCorners(Icons.dp(MainActivity.this, 12)))
                    .into(ivCoverIcon);
        });
    }

    private void showSongSheet(final int position) {
        if (position < 0 || position >= data.size()) return;
        final String[] song = data.get(position);
        final boolean fav = MusicStore.isFavorite(this, song[0]);
        Sheet.show(this, song[1] + " · " + song[2],
                new String[]{"play", "heart", "download", "edit", "link", "share"},
                new String[]{"播放", fav ? "取消收藏" : "收藏", "下载音频", "下载歌词", "复制歌名", "分享"},
                index -> {
                    switch (index) {
                        case 0:
                            playFrom(data, position);
                            break;
                        case 1:
                            boolean added = MusicStore.toggleFavorite(MainActivity.this,
                                    song[0], song[1], song[2]);
                            toast(added ? "已收藏" : "已取消收藏");
                            if (added) AiMemory.recordFavorite(MainActivity.this, song[1], song[2]);
                            if (tab == TAB_ME && meBuilt) buildMe();
                            break;
                        case 2:
                            download(song);
                            break;
                        case 3:
                            downloadLyric(song);
                            break;
                        case 4:
                            copyText(song[1] + " - " + song[2]);
                            break;
                        case 5:
                            shareText(song[1] + " - " + song[2] + "\n来自 小灵 Pro");
                            break;
                        default:
                            break;
                    }
                });
    }

    private void download(final String[] song) {
        toast("开始下载：" + song[1]);
        new Thread(() -> {
            try {
                MusicApi.Stream st = MusicApi.resolveStream(song[0], UserProfile.quality(MainActivity.this));
                final String file = song[1] + st.ext();
                DownloadUtil.download(MainActivity.this, st.url, file,
                        st.mime(), new DownloadUtil.Callback() {
                            @Override
                            public void onDone(String path) {
                                ui.post(() -> toast("已保存到相册：" + path));
                            }

                            @Override
                            public void onError(String msg) {
                                ui.post(() -> toast("下载失败：" + msg));
                            }
                        });
            } catch (Exception e) {
                ui.post(() -> toast("这首歌没有可用音源"));
            }
        }).start();
    }

    /** 歌词下载成 .lrc，电脑上也能用 */
    private void downloadLyric(final String[] song) {
        MusicMeta.load(song[0], song[1], song[2], info -> {
            if (info == null || info.lyric == null || info.lyric.isEmpty()) {
                toast("这首歌还没拿到歌词");
                return;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("[ti:").append(song[1]).append("]\n");
            sb.append("[ar:").append(song[2]).append("]\n");
            sb.append("[by:小灵 Pro]\n");
            for (String[] l : info.lyric) {
                long t = 0;
                try {
                    t = Long.parseLong(l[0]);
                } catch (Exception ignored) {
                }
                sb.append(String.format(java.util.Locale.US, "[%02d:%05.2f]",
                        t / 60000, (t % 60000) / 1000f)).append(l[1]).append("\n");
            }
            DownloadUtil.saveText(MainActivity.this, song[1] + ".lrc", sb.toString());
        });
    }

    private void copyText(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("song", text));
            toast("已复制");
        }
    }

    private void shareText(String text) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(i, "分享到"));
    }

    /** 分享官网链接：受方打开网页就能下载，不再只发一句文案 */
    private void shareWebsite() {
        shareText("小灵 Pro：抖音去水印下载 + 酷我音乐播放器，都在一个 App 里\n官网下载：" + SITE_URL);
    }

    private void copyWebsite() {
        copyText(SITE_URL);
        toast("官网链接已复制");
    }

    // ==================== 抖音解析（独立页 · 重做 UI） ====================
    private void buildDouyin() {
        if (douList.getChildCount() > 0) return;

        douList.addView(sectionTitle("视频解析 · 无水印下载", "video"));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Icons.dp(this, 14), Icons.dp(this, 14),
                Icons.dp(this, 14), Icons.dp(this, 14));
        Glass.apply(card, 20);

        etLink = new EditText(this);
        etLink.setHint("粘贴抖音链接 / 口令，多条可批量");
        etLink.setTextSize(13);
        etLink.setMinLines(2);
        etLink.setMaxLines(4);
        etLink.setTextColor(Icons.TEXT);
        etLink.setHintTextColor(0x668FA9BC);
        etLink.setBackground(null);
        etLink.setPadding(0, Icons.dp(this, 6), 0, Icons.dp(this, 6));
        etLink.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE
                    || action == EditorInfo.IME_ACTION_SEARCH) {
                doParse();
                return true;
            }
            return false;
        });
        card.addView(etLink, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout mainRow = new LinearLayout(this);
        mainRow.setOrientation(LinearLayout.HORIZONTAL);
        mainRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnPaste = textAction("粘贴口令", false);
        btnPaste.setOnClickListener(v -> pasteFromClipboard());
        mainRow.addView(btnPaste, new LinearLayout.LayoutParams(
                Icons.dp(this, 86), Icons.dp(this, 42)));

        TextView btnParse = textAction("开始解析", true);
        btnParse.setOnClickListener(v -> doParse());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, Icons.dp(this, 42), 1f);
        bp.leftMargin = Icons.dp(this, 8);
        mainRow.addView(btnParse, bp);

        TextView btnBatch = textAction("批量", false);
        btnBatch.setOnClickListener(v -> doBatch());
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(
                Icons.dp(this, 70), Icons.dp(this, 42));
        bb.leftMargin = Icons.dp(this, 8);
        mainRow.addView(btnBatch, bb);

        card.addView(mainRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvParseCover = new ImageView(this);
        tvParseCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tvParseCover.setVisibility(View.GONE);
        GradientDrawable coverBg = new GradientDrawable();
        coverBg.setCornerRadius(Icons.dp(this, 14));
        coverBg.setColor(0x1AFFFFFF);
        tvParseCover.setBackground(coverBg);
        card.addView(tvParseCover, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 148)));

        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setGravity(Gravity.CENTER_VERTICAL);
        actRow.setPadding(0, Icons.dp(this, 10), 0, 0);

        btnParsePlay = iconAction("play", "播放", v -> openVideo());
        btnParseDl = iconAction("download", "下载", v -> downloadVideo());
        btnParseWall = iconAction("album", "壁纸", v -> setResultWallpaper());
        btnParseQuality = iconAction("grid", "画质", v -> {
            if (parseResult != null) showQualitySheet(parseResult);
        });
        btnParseCover = iconAction("camera", "封面", v -> saveCover());
        btnParseAudio = iconAction("music", "只下载背景音乐", v -> saveAudioOnly());
        btnParseFav = iconAction("heart", "收藏", v -> favToggle());
        boolean first = true;
        for (ImageView iv : new ImageView[]{btnParsePlay, btnParseDl, btnParseWall,
                btnParseQuality, btnParseCover, btnParseAudio, btnParseFav}) {
            // 七个键均分一行：小屏上至少还点得准，不会挤成一条
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    0, Icons.dp(this, 46), 1f);
            if (!first) alp.leftMargin = Icons.dp(this, 4);
            first = false;
            actRow.addView(iv, alp);
        }
        card.addView(actRow);

        // 只下载背景音乐：解析出结果就常显，点一下只存配乐 MP3，不下载视频
        btnAudioOnly = textAction("只下载背景音乐 · 不下载视频", false);
        btnAudioOnly.setTextSize(12.5f);
        btnAudioOnly.setVisibility(View.VISIBLE);
        btnAudioOnly.setOnClickListener(v -> saveAudioOnly());
        LinearLayout.LayoutParams aolp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 40));
        aolp.topMargin = Icons.dp(this, 8);
        card.addView(btnAudioOnly, aolp);

        galleryBox = new LinearLayout(this);
        galleryBox.setOrientation(LinearLayout.VERTICAL);
        galleryBox.setVisibility(View.GONE);
        card.addView(galleryBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvParseInfo = new TextView(this);
        tvParseInfo.setTextSize(11);
        tvParseInfo.setTextColor(0x99F0D6C6);
        tvParseInfo.setPadding(0, Icons.dp(this, 10), 0, 0);
        tvParseInfo.setLineSpacing(Icons.dp(this, 3), 1f);
        card.addView(tvParseInfo);

        tvParseStatus = new TextView(this);
        tvParseStatus.setTextSize(10);
        tvParseStatus.setTextColor(0x7A9BB0C4);
        tvParseStatus.setPadding(0, Icons.dp(this, 6), 0, 0);
        card.addView(tvParseStatus);

        douList.addView(card, blockLp(8));

        douList.addView(sectionTitle("解析工具箱", "layers"));
        LinearLayout toolCard = new LinearLayout(this);
        toolCard.setOrientation(LinearLayout.VERTICAL);
        Glass.apply(toolCard, 18);
        toolCard.addView(featureRow("music", "链接识曲", "复制抖音分享口令，识别视频背景音乐并播放", v -> startActivity(new Intent(this, LinkRecognizeActivity.class))));
        toolCard.addView(featureRow("link", "剪贴板一键导入", "自动识别口令 / 短链", v -> pasteFromClipboard()));
        toolCard.addView(featureRow("bolt", "多线路竞速", "多接口同时竞速，先返回者胜出并显示耗时", v -> doParse()));
        toolCard.addView(featureRow("heart", "解析收藏夹", "收藏常用作品，下次一键再解析", v -> renderFavorites()));
        toolCard.addView(featureRow("list", "批量解析", "多行粘贴，逐条入队解析", v -> doBatch()));
        toolCard.addView(featureRow("spark", "线路健康度", "记录成功 / 失败与平均耗时，择优推荐", v -> showLineStat()));
        douList.addView(toolCard, blockLp(8));

        LinearLayout histCard = new LinearLayout(this);
        histCard.setOrientation(LinearLayout.VERTICAL);
        Glass.apply(histCard, 18);
        etLinkFilter = new EditText(this);
        etLinkFilter.setHint("搜索最近解析记录…");
        etLinkFilter.setTextSize(12);
        etLinkFilter.setBackground(null);
        etLinkFilter.setTextColor(Icons.TEXT);
        etLinkFilter.setHintTextColor(0x668FA9BC);
        etLinkFilter.setPadding(Icons.dp(this, 12), Icons.dp(this, 10), Icons.dp(this, 12), Icons.dp(this, 4));
        etLinkFilter.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { renderParseHistory(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        histCard.addView(etLinkFilter);

        favList = new LinearLayout(this);
        favList.setOrientation(LinearLayout.VERTICAL);
        histCard.addView(favList);
        douList.addView(histCard, blockLp(8));

        renderParseHistory();
    }

    private TextView textAction(String text, boolean primary) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg;
        if (primary) {
            bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFFFFB387, 0xFFFF9268});
            t.setTextColor(0xFF051016);
        } else {
            bg = new GradientDrawable();
            bg.setColor(0x1AFFFFFF);
            t.setTextColor(Icons.TEXT);
        }
        bg.setCornerRadius(Icons.dp(this, 14));
        t.setBackground(bg);
        Icons.press(t);
        return t;
    }

    private ImageView iconAction(String icon, String desc, View.OnClickListener click) {
        ImageView iv = new ImageView(this);
        Icons.set(iv, icon, Icons.TEXT);
        iv.setPadding(Icons.dp(this, 10), Icons.dp(this, 10),
                Icons.dp(this, 10), Icons.dp(this, 10));
        iv.setVisibility(View.GONE);
        iv.setContentDescription(desc);
        iv.setOnClickListener(click);
        Icons.press(iv);
        return iv;
    }

    private void pasteFromClipboard() {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                toast("剪贴板为空");
                return;
            }
            CharSequence t = cm.getPrimaryClip().getItemAt(0).getText();
            if (t == null) return;
            String link = DouyinParser.firstLink(t.toString());
            etLink.setText(link.isEmpty() ? t.toString() : link);
            toast("已读取剪贴板");
        } catch (Exception e) {
            toast("读取剪贴板失败");
        }
    }

    // ---------------- 最近解析记录 ----------------

    private void saveParseHistory(String title, String link, String cover,
                                  String author, long durMs) {
        if (link == null || link.isEmpty()) return;
        try {
            org.json.JSONArray arr = readParseHistory();
            org.json.JSONObject entry = new org.json.JSONObject();
            entry.put("title", title == null || title.isEmpty() ? "未命名作品" : title);
            entry.put("link", link);
            if (cover != null && !cover.isEmpty()) entry.put("cover", cover);
            if (author != null && !author.isEmpty()) entry.put("author", author);
            if (durMs > 0) entry.put("dur", durMs);
            // 去重：同链接置顶
            org.json.JSONArray kept = new org.json.JSONArray();
            kept.put(entry);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                if (!link.equals(o.optString("link"))) kept.put(o);
            }
            getSharedPreferences("parse_history", MODE_PRIVATE)
                    .edit().putString("items", kept.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** 只删一条，不用为了去掉一条把整本记录清空 */
    private void dropParseHistory(String link) {
        try {
            org.json.JSONArray arr = readParseHistory();
            org.json.JSONArray kept = new org.json.JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                if (!link.equals(o.optString("link"))) kept.put(o);
            }
            getSharedPreferences("parse_history", MODE_PRIVATE)
                    .edit().putString("items", kept.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private org.json.JSONArray readParseHistory() {
        try {
            String s = getSharedPreferences("parse_history", MODE_PRIVATE).getString("items", "");
            if (s.isEmpty()) return new org.json.JSONArray();
            return new org.json.JSONArray(s);
        } catch (Exception e) {
            return new org.json.JSONArray();
        }
    }

    private void renderParseHistory() {
        String kw = etLinkFilter == null ? ""
                : etLinkFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
        org.json.JSONArray arr = readParseHistory();
        int removeFrom = -1;
        for (int i = 0; i < douList.getChildCount(); i++) {
            if ("parse_hist".equals(douList.getChildAt(i).getTag())) removeFrom = i;
        }
        if (removeFrom >= 0) {
            while (douList.getChildCount() > removeFrom) douList.removeViewAt(removeFrom);
        }

        java.util.List<org.json.JSONObject> filtered = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o;
            try { o = arr.getJSONObject(i); } catch (Exception e) { continue; }
            String t = o.optString("title", "");
            String l = o.optString("link", "");
            if (kw.isEmpty() || t.toLowerCase(Locale.ROOT).contains(kw)
                    || l.toLowerCase(Locale.ROOT).contains(kw)) filtered.add(o);
        }

        if (!filtered.isEmpty()) {
            douList.addView(sectionTitle("最近解析", "clock"), blockLp(4));
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            Glass.apply(card, 20);
            card.setPadding(Icons.dp(this, 6), Icons.dp(this, 4),
                    Icons.dp(this, 6), Icons.dp(this, 4));
            card.setTag("parse_hist");
            for (org.json.JSONObject o : filtered) {
                final String t = o.optString("title", "未命名作品");
                final String l = o.optString("link", "");
                View row = parseHistRow(o);
                row.setOnClickListener(v -> {
                    etLink.setText(l);
                    doParse();
                });
                row.setOnLongClickListener(v -> {
                    Haptics.hold(MainActivity.this);
                    dropParseHistory(l);
                    renderParseHistory();
                    toast("已删掉这条记录");
                    return true;
                });
                card.addView(row);
            }
            TextView clear = new TextView(this);
            clear.setText("清空记录");
            clear.setTextSize(11);
            clear.setTextColor(0x80FFB387);
            clear.setPadding(Icons.dp(this, 12), Icons.dp(this, 10),
                    Icons.dp(this, 12), Icons.dp(this, 10));
            clear.setOnClickListener(v -> {
                getSharedPreferences("parse_history", MODE_PRIVATE).edit().remove("items").apply();
                renderParseHistory();
                toast("已清空解析记录");
            });
            card.addView(clear);
            douList.addView(card, blockLp(8));
        }
        renderFavorites();
    }

    // ---------------- 解析收藏夹 ----------------

    private org.json.JSONArray readFav() {
        try {
            String s = getSharedPreferences("parse_fav", MODE_PRIVATE).getString("items", "");
            if (s.isEmpty()) return new org.json.JSONArray();
            return new org.json.JSONArray(s);
        } catch (Exception e) {
            return new org.json.JSONArray();
        }
    }

    private void saveFav(org.json.JSONArray fav) {
        getSharedPreferences("parse_fav", MODE_PRIVATE).edit()
                .putString("items", fav.toString()).apply();
    }

    /** 解析历史行：有封面就出封面，比一行裸链接好认 */
    private View parseHistRow(final org.json.JSONObject o) {
        final String link = o.optString("link", "");
        String cover = o.optString("cover", "");
        String title = o.optString("title", "未命名作品");
        String author = o.optString("author", "");

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Icons.dp(this, 10), Icons.dp(this, 9),
                Icons.dp(this, 12), Icons.dp(this, 9));

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setClipToOutline(true);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 12));
        bg.setColor(0x22FFFFFF);
        thumb.setBackground(bg);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                Icons.dp(this, 46), Icons.dp(this, 46));
        row.addView(thumb, tlp);
        if (!cover.isEmpty()) {
            com.bumptech.glide.Glide.with(this).load(cover)
                    .transform(new com.bumptech.glide.load.resource.bitmap.RoundedCorners(
                            Icons.dp(this, 12)))
                    .into(thumb);
        } else {
            Icons.set(thumb, "video", 0x66FFB387);
            thumb.setPadding(Icons.dp(this, 13), Icons.dp(this, 13),
                    Icons.dp(this, 13), Icons.dp(this, 13));
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Icons.dp(this, 12);
        row.addView(col, clp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13.5f);
        t.setTextColor(0xFFEDF4FA);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(t);

        long durMs = o.optLong("dur", 0);
        String durTxt = "";
        if (durMs > 0) {
            long sec = durMs / 1000;
            durTxt = String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
        }
        TextView sub = new TextView(this);
        String meta = author.isEmpty() ? "" : author;
        if (!durTxt.isEmpty()) meta = meta.isEmpty() ? durTxt : meta + " · " + durTxt;
        sub.setText(meta.isEmpty() ? "点一下重新解析" : meta + " · 点一下重新解析");
        sub.setTextSize(10.5f);
        sub.setTextColor(0x8C9BB0C4);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0, Icons.dp(this, 3), 0, 0);
        col.addView(sub);

        ImageView go = new ImageView(this);
        Icons.set(go, "play", 0x8CFFB387);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                Icons.dp(this, 18), Icons.dp(this, 18));
        glp.leftMargin = Icons.dp(this, 8);
        row.addView(go, glp);

        row.setTag("hist_" + link);
        Icons.press(row);
        return row;
    }

    private void favToggle() {
        if (parseResult == null) {
            toast("先解析一条内容");
            return;
        }
        org.json.JSONArray fav = readFav();
        boolean exists = false;
        for (int i = 0; i < fav.length(); i++) {
            org.json.JSONObject o = fav.optJSONObject(i);
            if (o != null && lastRawLink.equals(o.optString("link", ""))) {
                fav.remove(i);
                exists = true;
                break;
            }
        }
        if (!exists) {
            org.json.JSONObject entry = new org.json.JSONObject();
            try {
                entry.put("title", parseTitle);
                entry.put("link", lastRawLink);
                entry.put("cover", parseResult.cover);
                entry.put("url", parseUrl);
            } catch (Exception ignored) {
            }
            fav.put(entry);
            toast("已加入收藏夹");
        } else {
            toast("已移出收藏夹");
        }
        saveFav(fav);
        renderFavorites();
    }

    private void renderFavorites() {
        if (favList == null) return;
        favList.removeAllViews();
        org.json.JSONArray fav = readFav();
        if (fav.length() == 0) {
            TextView empty = new TextView(this);
            empty.setText("收藏的解析结果会放在这里");
            empty.setTextSize(11);
            empty.setTextColor(0x7A9BB0C4);
            empty.setPadding(Icons.dp(this, 12), Icons.dp(this, 12),
                    Icons.dp(this, 12), Icons.dp(this, 12));
            favList.addView(empty);
            return;
        }
        for (int i = 0; i < fav.length(); i++) {
            final int idx = i;
            final org.json.JSONObject o = fav.optJSONObject(idx);
            if (o == null) continue;
            final String t = o.optString("title", "未命名作品");
            final String l = o.optString("link", "");
            View row = parseHistRow(o);
            row.setOnClickListener(v -> {
                etLink.setText(l);
                doParse();
            });
            row.setOnLongClickListener(v -> {
                org.json.JSONArray cur = readFav();
                cur.remove(idx);
                saveFav(cur);
                renderFavorites();
                toast("已删除收藏");
                return true;
            });
            favList.addView(row);
        }
    }

    // ---------------- 封面 / 音频 / 批量 / 测速 ----------------

    private void saveCover() {
        if (parseResult == null || parseResult.cover == null || parseResult.cover.isEmpty()) {
            toast("这条作品没有封面");
            return;
        }
        toast("开始保存封面");
        DownloadUtil.download(this, parseResult.cover, safeName(parseTitle) + "_cover.jpg",
                "image/jpeg", new DownloadUtil.Callback() {
                    @Override public void onDone(String path) {
                        ui.post(() -> toast("封面已保存：" + path));
                    }
                    @Override public void onError(String msg) {
                        ui.post(() -> toast("封面保存失败：" + msg));
                    }
                });
    }

    /** 刷新「只下载背景音乐」按钮文案：配乐就绪显示歌名，未就绪提示点击会自动找 */
    private void updateAudioOnlyLabel(DouyinParser.Result r) {
        if (btnAudioOnly == null) return;
        if (r == null) {
            btnAudioOnly.setText("只下载背景音乐 · 不下载视频");
        } else if (r.musicUrl != null && !r.musicUrl.isEmpty()) {
            String name = r.musicTitle == null || r.musicTitle.isEmpty() ? "背景音乐" : r.musicTitle;
            btnAudioOnly.setText("只下载背景音乐（" + name + "）");
        } else {
            btnAudioOnly.setText("只下载背景音乐 · 智能提取音频");
        }
    }

    /** 解析是竞速的：先胜出的结果可能没带配乐，后台补到后把按钮/摘要刷新一下 */
    private void pollMusicRefresh(final DouyinParser.Result r, final int left) {
        if (r == null || parseResult != r) return;
        if (r.musicUrl != null && !r.musicUrl.isEmpty()) {
            updateAudioOnlyLabel(r);
            tvParseInfo.setText(summaryOf(r));
            return;
        }
        if (left <= 0) return;
        ui.postDelayed(() -> pollMusicRefresh(r, left - 1), 1500);
    }

    /** 只下载背景音乐（只存配乐 MP3/M4A，不下载视频）：解析结果没带配乐时当场单独去找 */
    private void saveAudioOnly() {
        final DouyinParser.Result r = parseResult;
        if (r == null) {
            toast("先粘贴抖音链接并点「开始解析」，解析完成后再点「只下载背景音乐」");
            return;
        }
        if (r.musicUrl != null && !r.musicUrl.isEmpty()) {
            downloadMusic(r, r.musicUrl);
            return;
        }
        if (r.videos == null || r.videos.isEmpty()) {
            toast("这条是图集/图片，没有可提取的背景音乐音频");
            return;
        }
        final String title = r.musicTitle == null || r.musicTitle.trim().isEmpty()
                ? (parseTitle == null || parseTitle.trim().isEmpty() ? "抖音背景音乐" : parseTitle.trim())
                : r.musicTitle.trim();
        final String videoUrl = r.videos.get(0).url;
        toast("正在提取背景音乐音频…");
        if (btnAudioOnly != null) {
            btnAudioOnly.setEnabled(false);
            btnAudioOnly.setText("正在提取背景音乐…");
        }
        DouyinAudioExtractor.saveFromVideo(this, videoUrl, title, new DouyinAudioExtractor.Callback() {
            @Override public void onStage(String stage) {
                ui.post(() -> {
                    if (btnAudioOnly != null && stage != null) btnAudioOnly.setText(stage);
                });
            }
            @Override public void onDone(String path) {
                ui.post(() -> {
                    if (btnAudioOnly != null) {
                        btnAudioOnly.setEnabled(true);
                        updateAudioOnlyLabel(r);
                    }
                    toast("背景音乐已保存：" + path);
                });
            }
            @Override public void onError(String msg) {
                ui.post(() -> {
                    if (btnAudioOnly != null) {
                        btnAudioOnly.setEnabled(true);
                        updateAudioOnlyLabel(r);
                    }
                    toast("提取背景音乐失败：" + (msg == null ? "音轨读取失败" : msg));
                });
            }
        });
    }

    /** 保存配乐：按真实后缀定扩展名/mime */
    private void downloadMusic(DouyinParser.Result r, String url) {
        boolean aac = url.contains(".m4a") || url.contains(".aac");
        String baseName = r.musicTitle == null || r.musicTitle.isEmpty() ? parseTitle : r.musicTitle;
        final String name = baseName;
        String file = safeName(baseName) + (aac ? ".m4a" : ".mp3");
        toast("开始保存背景音乐：" + baseName);
        DownloadUtil.download(this, url, file,
                aac ? "audio/mp4" : "audio/mpeg", new DownloadUtil.Callback() {
                    @Override public void onDone(String path) {
                        ui.post(() -> toast("背景音乐已保存：" + path));
                    }
                    @Override public void onError(String msg) {
                        ui.post(() -> toast("背景音乐保存失败：" + msg));
                    }
                });
    }

    private void saveAudio() {
        saveAudioOnly();
    }

    private void doBatch() {
        String raw = etLink == null ? "" : etLink.getText().toString();
        List<String> links = new ArrayList<>();
        for (String piece : raw.split("[\\n,，;；]")) {
            String l = DouyinParser.firstLink(piece.trim());
            if (!l.isEmpty() && !links.contains(l)) links.add(l);
        }
        if (links.isEmpty()) {
            toast("没识别到链接，可逐行粘贴多条分享口令");
            return;
        }
        if (links.size() == 1) {
            beginParse(links.get(0));
            return;
        }
        toast("批量解析 " + links.size() + " 条，逐条进行中…");
        // 单工作线程串行：一条解析完（UI 回填落定）再下一条，避免多线程一起刷视图闪退
        new Thread(() -> {
            for (String l : links) {
                CountDownLatch done = new CountDownLatch(1);
                ui.post(() -> beginParse(l, done));
                try {
                    done.await(16, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ignored) {
                }
            }
        }).start();
    }

    private void releaseLatch(CountDownLatch latch) {
        if (latch != null) latch.countDown();
    }

    private void recordStat(boolean ok, long costMs) {
        try {
            org.json.JSONObject st = new org.json.JSONObject(
                    getSharedPreferences("parse_stat", MODE_PRIVATE).getString("json", "{}"));
            st.put("ok", st.optInt("ok", 0) + (ok ? 1 : 0));
            st.put("fail", st.optInt("fail", 0) + (ok ? 0 : 1));
            st.put("totalMs", st.optLong("totalMs", 0) + costMs);
            getSharedPreferences("parse_stat", MODE_PRIVATE).edit()
                    .putString("json", st.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void showLineStat() {
        try {
            org.json.JSONObject st = new org.json.JSONObject(
                    getSharedPreferences("parse_stat", MODE_PRIVATE).getString("json", "{}"));
            int ok = st.optInt("ok", 0);
            int fail = st.optInt("fail", 0);
            long total = st.optLong("totalMs", 0);
            int n = ok + fail;
            double avg = n == 0 ? 0 : total / 1000.0 / n;
            String health = n == 0 ? "暂无记录" : (ok * 100 / n >= 70 ? "线路健康"
                    : ok * 100 / n >= 40 ? "一般，可换网络" : "偏弱，建议换线路");
            toast("成功 " + ok + " · 失败 " + fail + " · 平均 " + String.format(Locale.US, "%.1f", avg)
                    + " 秒 · " + health);
        } catch (Exception e) {
            toast("暂无线路记录");
        }
    }

    // ==================== 我的 ====================
    /** 收藏全部：玻璃弹窗里滚，不另开一个页面 */
    private void showFavorites() {
        final List<String[]> favs = MusicStore.favorites(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int max = Math.min(favs.size(), 200);
        for (int i = 0; i < max; i++) {
            final int pos = i;
            final String[] f = favs.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Icons.dp(this, 9), 0, Icons.dp(this, 9));
            ImageView ic = new ImageView(this);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(this, 16), Icons.dp(this, 16));
            ilp.rightMargin = Icons.dp(this, 10);
            ic.setLayoutParams(ilp);
            Icons.set(ic, "music", 0x8CFFC9A5);
            row.addView(ic);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView n = Icons.label(this, f[1], 13f, 0xFFF7F0EB);
            n.setMaxLines(1);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(n);
            TextView sg = Icons.label(this, f[2], 10f, 0x73F7F0EB);
            sg.setMaxLines(1);
            col.addView(sg);
            row.addView(col);
            Icons.press(row);
            row.setOnClickListener(v -> {
                // 从这首开始，后面的顺序播
                List<String[]> queue = new ArrayList<>();
                for (int j = pos; j < favs.size(); j++) queue.add(favs.get(j));
                for (int j = 0; j < pos; j++) queue.add(favs.get(j));
                playFrom(queue, 0);
            });
            box.addView(row);
        }
        GlassDialog.make(this).title("我的收藏 · " + favs.size() + " 首")
                .icon("heart").content(box).primary("关闭", null).show();
    }

    private void buildMe() {
        meList.removeAllViews();

        // 下载任务：所有下载的进度和结果都在这，失败也能看到原因
        meList.addView(sectionTitle("下载任务", "download"));
        LinearLayout dlCard = new LinearLayout(this);
        dlCard.setOrientation(LinearLayout.VERTICAL);
        Glass.apply(dlCard, 20);
        dlCard.setPadding(Icons.dp(this, 6), Icons.dp(this, 4),
                Icons.dp(this, 6), Icons.dp(this, 4));
        int running = DownloadCenter.runningCount();
        dlCard.addView(miniRow("下载任务", running > 0 ? running + " 个进行中" : "查看全部记录",
                "download", v -> startActivity(new Intent(this, DownloadsActivity.class))));
        meList.addView(dlCard, blockLp(8));

        meList.addView(sectionTitle("这一周", "spark"));
        LinearLayout wr = new LinearLayout(this);
        wr.setOrientation(LinearLayout.VERTICAL);
        Glass.apply(wr, 20);
        wr.setPadding(Icons.dp(this, 6), Icons.dp(this, 4),
                Icons.dp(this, 6), Icons.dp(this, 4));
        wr.addView(miniRow("听歌周报", WeeklyReport.summary(this), "spark",
                v -> WeeklyReport.show(this)));
        meList.addView(wr, blockLp(8));

        // 我的收藏：原来单独占一个 tab，现在收进「我的」，第一屏就能点开听
        List<String[]> favsAll = MusicStore.favorites(this);
        meList.addView(sectionTitle("我的收藏", "heart"));
        LinearLayout favCard = new LinearLayout(this);
        favCard.setOrientation(LinearLayout.VERTICAL);
        Glass.apply(favCard, 20);
        favCard.setPadding(Icons.dp(this, 6), Icons.dp(this, 6),
                Icons.dp(this, 6), Icons.dp(this, 6));
        if (favsAll.isEmpty()) {
            favCard.addView(miniRow("还没有收藏", "在歌曲上长按就能收藏", "heart", null));
        } else {
            final int show = Math.min(favsAll.size(), 4);
            for (int i = 0; i < show; i++) {
                final String[] f = favsAll.get(i);
                favCard.addView(miniRow(f[1], f[2], "music", v -> {
                    List<String[]> one = new ArrayList<>();
                    one.add(f);
                    playFrom(one, 0);
                }));
            }
            if (favsAll.size() > show) {
                TextView more = new TextView(this);
                more.setText("查看全部 " + favsAll.size() + " 首");
                more.setTextSize(12);
                more.setTextColor(0x88FFB387);
                more.setPadding(Icons.dp(this, 12), Icons.dp(this, 10),
                        Icons.dp(this, 12), Icons.dp(this, 10));
                more.setOnClickListener(v -> showFavorites());
                favCard.addView(more);
            }
        }
        meList.addView(favCard, blockLp(8));

        meList.addView(sectionTitle("最近播放", "clock"));
        LinearLayout hist = new LinearLayout(this);
        hist.setOrientation(LinearLayout.VERTICAL);
        Glass.apply(hist, 20);
        hist.setPadding(Icons.dp(this, 6), Icons.dp(this, 6),
                Icons.dp(this, 6), Icons.dp(this, 6));

        List<String[]> history = MusicStore.history(this);
        if (history.isEmpty()) {
            hist.addView(miniRow("还没有播放记录", "", "clock", null));
        } else {
            int max = Math.min(history.size(), 6);
            for (int i = 0; i < max; i++) {
                final String[] h = history.get(i);
                View row = miniRow(h[1], h[2], "music", v -> {
                    List<String[]> one = new ArrayList<>();
                    one.add(h);
                    playFrom(one, 0);
                });
                row.setOnLongClickListener(v -> {
                    Sheet.show(MainActivity.this, h[1] + " · " + h[2],
                            new String[]{"heart", "trash"},
                            new String[]{"收藏这首歌", "从最近播放移除"},
                            which -> {
                                if (which == 0) {
                                    boolean added = MusicStore.toggleFavorite(
                                            MainActivity.this, h[0], h[1], h[2]);
                                    toast(added ? "已收藏" : "已取消收藏");
                                } else {
                                    MusicStore.removeHistory(MainActivity.this, h[0]);
                                    toast("已移除");
                                }
                                buildMe();
                            });
                    return true;
                });
                hist.addView(row);
            }
            TextView clear = new TextView(this);
            clear.setText("清空最近播放");
            clear.setTextSize(12);
            clear.setTextColor(0x88FFB387);
            clear.setPadding(Icons.dp(this, 12), Icons.dp(this, 10),
                    Icons.dp(this, 12), Icons.dp(this, 10));
            clear.setOnClickListener(v -> {
                MusicStore.clearHistory(this);
                toast("已清空播放记录");
                buildMe();
            });
            hist.addView(clear);
        }
        meList.addView(hist, blockLp(8));

        meList.addView(sectionTitle("听歌数据", "spark"));
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        Glass.apply(stats, 20);
        stats.setPadding(Icons.dp(this, 8), Icons.dp(this, 14),
                Icons.dp(this, 8), Icons.dp(this, 14));
        List<String[]> favList = MusicStore.favorites(this);
        List<String[]> hisList = MusicStore.history(this);
        stats.addView(statCell(String.valueOf(hisList.size()), "听过"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stats.addView(statCell(String.valueOf(favList.size()), "收藏"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stats.addView(statCell(topSinger(hisList), "最常听"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        meList.addView(stats, blockLp(8));

        meList.addView(sectionTitle("设置", "settings"));

        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        Glass.apply(rows, 20);
        rows.setPadding(Icons.dp(this, 6), Icons.dp(this, 4),
                Icons.dp(this, 6), Icons.dp(this, 4));

        rows.addView(featureRow("user", "账号 · 设备标识", "本机登录 · 设备标记 · 机型信息", v ->
                startActivity(new Intent(this, AccountActivity.class))));
        rows.addView(featureRow("shuffle", "随机来一首", "从收藏和最近播放里抽", v -> playRandom()));
        rows.addView(featureRow("camera", "背景壁纸", "图片 / 视频 / 恢复默认", v -> pickWallpaper()));
        rows.addView(featureRow("speed", "音质", qualityName(), v -> pickQuality()));
        rows.addView(featureRow("wave", "旋律接力", MusicService.relayOn(this)
                ? "开 · 上一首尾巴 " + (MusicService.relayMs(this) / 1000) + " 秒垫进下一首" : "关 · 硬切",
                v -> showRelayDialog()));
        rows.addView(featureRow("shuffle", "双螺旋比例", "个人 " + Math.round(ExclusiveAlgo.getRatio(this) * 100)
                + "% · 大众 " + (100 - Math.round(ExclusiveAlgo.getRatio(this) * 100)) + "%", v -> showRatioDialog()));
        rows.addView(featureRow("spark", "听歌画像", "常听歌手 · 口味统计", v -> showTaste()));
        rows.addView(featureRow("album", "播放页", "大封面 · 进度 · 倍速", v -> openPlayer()));
        rows.addView(featureRow("mic", "桌面歌词", "悬浮歌词开关", v -> toggleLyric()));
        rows.addView(featureRow("settings", "更多设置", "缓存 / 关于 / 清理", v ->
                startActivity(new Intent(this, SettingsActivity.class))));
        rows.addView(featureRow("user", "作者主页", "玄意 · 抖音号 · 邮箱", v ->
                startActivity(new Intent(this, AuthorActivity.class))));
        rows.addView(featureRow("share", "分享官网", "把官网链接发给朋友，打开即可下载", v -> shareWebsite()));
        rows.addView(featureRow("link", "复制官网链接", "复制到剪贴板，可粘贴到任何地方", v -> copyWebsite()));
        rows.addView(featureRow("trash", "清空搜索记录", "只清历史关键词", v -> {
            MusicStore.clearKeywords(this);
            toast("已清空搜索记录");
        }));

        meList.addView(rows, blockLp(8));
    }

    /** 统计格子：大数字 + 小标签 */
    private View statCell(String value, String label) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(21);
        v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        v.setTextColor(Icons.CYAN);
        v.setGravity(Gravity.CENTER);
        box.addView(v);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11);
        l.setTextColor(0x99F0D6C6);
        l.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(this, 4);
        box.addView(l, lp);
        return box;
    }

    private String topSinger(List<String[]> history) {
        java.util.HashMap<String, Integer> map = new java.util.HashMap<>();
        for (String[] h : history) {
            String key = h.length > 2 ? h[2] : "";
            if (key == null || key.isEmpty()) continue;
            Integer c = map.get(key);
            map.put(key, c == null ? 1 : c + 1);
        }
        String best = "—";
        int max = 0;
        for (java.util.Map.Entry<String, Integer> e : map.entrySet()) {
            if (e.getValue() > max) {
                max = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    /** 随机来一首：优先收藏，其次最近播放 */
    private void playRandom() {
        List<String[]> pool = new ArrayList<>(MusicStore.favorites(this));
        if (pool.isEmpty()) pool = new ArrayList<>(MusicStore.history(this));
        if (pool.isEmpty()) {
            toast("先去搜几首歌吧");
            return;
        }
        int i = (int) (Math.random() * pool.size());
        playFrom(pool, i);
        toast("随机播放：" + pool.get(i)[1]);
    }

    private LinearLayout.LayoutParams blockLp(int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Icons.dp(this, bottom);
        return lp;
    }

    private LinearLayout sectionTitle(String text, String icon) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Icons.dp(this, 4), Icons.dp(this, 14),
                Icons.dp(this, 4), Icons.dp(this, 8));

        ImageView ic = new ImageView(this);
        Icons.set(ic, icon, 0x80FFB387);
        row.addView(ic, new LinearLayout.LayoutParams(Icons.dp(this, 14), Icons.dp(this, 14)));

        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11);
        t.setLetterSpacing(0.22f);
        t.setTextColor(0x99F0D6C6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Icons.dp(this, 8);
        row.addView(t, lp);
        return row;
    }

    private View miniRow(String title, String sub, String icon, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Icons.dp(this, 12), Icons.dp(this, 11),
                Icons.dp(this, 12), Icons.dp(this, 11));

        ImageView ic = new ImageView(this);
        Icons.set(ic, icon, 0x99FFB387);
        row.addView(ic, new LinearLayout.LayoutParams(Icons.dp(this, 16), Icons.dp(this, 16)));

        TextView t = new TextView(this);
        t.setText(sub.isEmpty() ? title : title + "  ·  " + sub);
        t.setTextSize(13);
        t.setTextColor(0xFFD6E6F2);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Icons.dp(this, 12);
        row.addView(t, lp);

        if (click != null) {
            row.setOnClickListener(click);
            Icons.press(row);
        }
        return row;
    }

    private LinearLayout featureRow(String icon, String title, String sub,
                                    View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Icons.dp(this, 10), Icons.dp(this, 12),
                Icons.dp(this, 10), Icons.dp(this, 12));

        ImageView ic = new ImageView(this);
        Icons.set(ic, icon, 0xCCFFB387);
        row.addView(ic, new LinearLayout.LayoutParams(Icons.dp(this, 20), Icons.dp(this, 20)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 14);
        row.addView(texts, tlp);

        TextView tt = new TextView(this);
        tt.setText(title);
        tt.setTextSize(13);
        tt.setTextColor(Icons.TEXT);
        texts.addView(tt);

        TextView st = new TextView(this);
        st.setText(sub);
        st.setTextSize(10);
        st.setTextColor(0x7A9BB0C4);
        st.setPadding(0, Icons.dp(this, 3), 0, 0);
        texts.addView(st);

        ImageView chev = new ImageView(this);
        Icons.set(chev, "back", 0x55AFC4D4);
        chev.setRotation(180f);
        row.addView(chev, new LinearLayout.LayoutParams(Icons.dp(this, 14), Icons.dp(this, 14)));

        row.setOnClickListener(click);
        Icons.press(row);
        return row;
    }

    private String qualityName() {
        int br = UserProfile.quality(this);
        if (br >= 320) return "无损 FLAC";
        if (br >= 128) return "128k MP3";
        return "48k AAC · 省流";
    }

    private void pickQuality() {
        // 档位实话实说：目前 320k MP3 对未登录请求只会给 128k，真高品只能走无损 FLAC（实测 55MB fLaC）
        Sheet.show(this, "音质", new String[]{"speed", "wave", "bolt"},
                new String[]{"无损 FLAC（高品，单曲约 30~60MB）", "128k MP3（标准）", "48k AAC（省流，最稳）"},
                index -> {
                    int br = index == 0 ? 2000 : (index == 1 ? 128 : 48);
                    int old = UserProfile.quality(MainActivity.this);
                    UserProfile.setQuality(MainActivity.this, br);
                    if (old != br && MusicService.alive) {
                        // 让正在放的那首按新档位重新解析，从当前位置接上（缓存按音质分桶，不会串旧链接）
                        startService(new Intent(MainActivity.this, MusicService.class).setAction("QUALITY"));
                    }
                    buildMe();
                    toast(old == br ? "当前已是这个音质" : "音质已切换：" + qualityName());
                });
    }

    private void pickWallpaper() {
        Sheet.show(this, "背景", new String[]{"camera", "video", "grid", "album", "back"},
                new String[]{"从相册选图片", "从相册选视频（动态）", "推荐壁纸（云端更新）",
                        "设为手机桌面壁纸（当前背景）", "恢复默认背景"},
                index -> {
                    if (index == 0) pickWallImage.launch(false);
                    else if (index == 1) pickWallVideo.launch(true);
                    else if (index == 2) showRecommendWallpaper();
                    else if (index == 3) applySystemWallpaper();
                    else {
                        WallpaperUtil.clearCachedFiles(this);
                        WallpaperUtil.setWallpaper(this, "none", "");
                        applyWallpaper(true);
                        toast("已恢复默认背景");
                    }
                });
    }

    /** 把当前背景写进系统桌面：静态图直接设壁纸，动态视频打开系统动态壁纸预览 */
    private void applySystemWallpaper() {
        String[] cur = Backdrop.current(this);
        if (cur[1] == null || cur[1].isEmpty()) {
            toast("当前没有背景可设");
            return;
        }
        final boolean video = "video".equals(cur[0]);
        toast(video ? "正在打开系统动态壁纸预览…" : "正在设为手机桌面壁纸…");
        new Thread(() -> {
            try {
                WallpaperUtil.applyToSystemWallpaper(this, video);
                ui.post(() -> toast(video ? "已打开系统动态壁纸预览，点「设置壁纸」生效"
                        : "已设为手机桌面壁纸"));
            } catch (Exception e) {
                ui.post(() -> toast("设置失败：" + (e.getMessage() == null ? "" : e.getMessage())));
            }
        }).start();
    }

    /** 云端推荐壁纸列表；点选直接下载并设为背景；douyin 条目先解析再取片 */
    private void showRecommendWallpaper() {
        final List<RemoteConfig.Wallpaper> ws = RemoteConfig.wallpapers();
        if (ws.isEmpty()) {
            toast("暂无推荐壁纸，稍后随云端更新");
            return;
        }
        String[] labels = new String[ws.size()];
        String[] icons = new String[ws.size()];
        for (int i = 0; i < ws.size(); i++) {
            labels[i] = ws.get(i).title;
            icons[i] = ws.get(i).type.equals("image") ? "album" : "video";
        }
        Sheet.show(this, "推荐壁纸", icons, labels, index -> {
            if (index < 0 || index >= ws.size()) return;
            final RemoteConfig.Wallpaper w = ws.get(index);
            toast("正在解析「" + w.title + "」…");
            new Thread(() -> {
                try {
                    String target;
                    boolean video;
                    if (w.type.equals("douyin")) {
                        DouyinParser.Result pr = DouyinParser.parse(w.url);
                        if (pr == null || !pr.hasUsable()) {
                            throw new Exception("这条壁纸解析失败，换一条试试");
                        }
                        // 先挑可达的动态视频；不可用再退回图集 / 动图，直链都要过可达性校验
                        String v = DouyinParser.firstUsableVideo(pr.videos);
                        if (!v.isEmpty()) {
                            target = v;
                            video = true;
                        } else {
                            String img = DouyinParser.firstUsable(pr.images);
                            if (img.isEmpty()) img = DouyinParser.firstUsable(pr.gifs);
                            if (img.isEmpty()) throw new Exception("候选链接都不可用，换一条试试");
                            target = img;
                            video = false;
                        }
                    } else {
                        if (!DouyinParser.reachable(w.url, 8000)) {
                            throw new Exception("链接已失效，换一条试试");
                        }
                        target = w.url;
                        video = !w.type.equals("image");
                    }
                    final String fTarget = target;
                    final boolean fVideo = video;
                    ui.post(() -> {
                        Intent i = new Intent(this, WallpaperPreviewActivity.class);
                        i.putExtra(WallpaperPreviewActivity.EXTRA_URL, fTarget);
                        i.putExtra(WallpaperPreviewActivity.EXTRA_TYPE, fVideo ? "video" : "image");
                        i.putExtra(WallpaperPreviewActivity.EXTRA_TITLE, w.title);
                        startActivity(i);
                    });
                } catch (Exception e) {
                    ui.post(() -> toast("加载失败：" + (e.getMessage() == null ? "" : e.getMessage())));
                }
            }).start();
        });
    }

    // ==================== 抖音 ====================
    /** 进解析页时自动读剪贴板，整段分享文案里只把短链填进输入框 */
    private void fillFromClipboard() {
        if (etLink == null) return;
        if (!etLink.getText().toString().trim().isEmpty()) return;
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            CharSequence t = cm.getPrimaryClip().getItemAt(0).getText();
            if (t == null) return;
            String link = DouyinParser.firstLink(t.toString());
            if (!link.isEmpty()) etLink.setText(link);
        } catch (Exception ignored) {
        }
    }

    /** 解析失败别只丢一句话：写清楚原因，并把这一行变成重试按钮 */
    private void showParseFail(String msg) {
        if (tvParseInfo == null) return;
        tvParseInfo.setText(msg + "\n点这里重试");
        tvParseInfo.setTextColor(0xFFFFB387);
        tvParseInfo.setOnClickListener(v -> {
            tvParseInfo.setOnClickListener(null);
            tvParseInfo.setTextColor(0x99F0D6C6);
            if (etLink != null && lastRawLink != null) etLink.setText(lastRawLink);
            beginParse(lastRawLink == null ? "" : lastRawLink);
        });
    }

    private void doParse() {
        String raw = etLink == null ? "" : etLink.getText().toString().trim();
        beginParse(raw);
    }

    private void beginParse(String raw) {
        beginParse(raw, null);
    }

    /** 串行解析入口：UI 重置在主线程，网络在子线程；latch 供批量逐条等待 */
    private void beginParse(final String raw, CountDownLatch latch) {
        if (raw == null || raw.trim().isEmpty()) {
            releaseLatch(latch);
            return;
        }
        if (parsing) {
            releaseLatch(latch);
            return;
        }
        parsing = true;
        parseStartMs = System.currentTimeMillis();
        tvParseInfo.setText("解析中…（服务端多线路竞速，约 5–10 秒）");
        tvParseStatus.setText("");
        parseResult = null;
        parseUrl = "";
        for (ImageView iv : new ImageView[]{btnParsePlay, btnParseDl, btnParseWall,
                btnParseQuality, btnParseCover, btnParseAudio, btnParseFav}) {
            if (iv != null) iv.setVisibility(View.GONE);
        }
        if (btnAudioOnly != null) {
            btnAudioOnly.setVisibility(View.VISIBLE);
            btnAudioOnly.setEnabled(false);
            btnAudioOnly.setText("解析完成后可「只下载背景音乐」");
        }
        new Thread(() -> {
            final String id = DouyinParser.extractId(raw);
            final String link = DouyinParser.firstLink(raw);
            lastRawLink = link;
            if (link.isEmpty()) {
                parsing = false;
                ui.post(() -> showParseFail(
                        "没找到作品链接 · 在抖音里「分享 → 复制链接」，整段贴过来就行"));
                releaseLatch(latch);
                return;
            }
            if (etLink != null && !raw.equals(link)) {
                ui.post(() -> etLink.setText(link));
            }
            try {
                DouyinParser.Result pr = DouyinParser.parse(raw);
                ui.post(() -> applyResult(pr));
            } catch (Exception e) {
                recordStat(false, System.currentTimeMillis() - parseStartMs);
                ui.post(() -> {
                    tvParseInfo.setText("服务端没取到，正在本机打开页面…");
                    DouyinWeb.resolve(this, id, (r, err) -> {
                        if (r != null && r.hasUsable()) {
                            applyResult(r);
                        } else {
                            showParseFail(err == null ? "没拿到播放地址，可能是私密作品或链接已过期" : err);
                        }
                    });
                });
            } finally {
                parsing = false;
                ui.postDelayed(() -> releaseLatch(latch), 600);
            }
        }).start();
    }

    /** 解析成功后统一回填结果、刷新按钮与弹层 */
    private void applyResult(DouyinParser.Result r) {
        if (r == null) return;
        parseResult = r;
        parseTitle = r.title;
        parseUrl = r.best();
        long cost = System.currentTimeMillis() - parseStartMs;
        recordStat(true, cost);
        tvParseInfo.setText(summaryOf(r));
        tvParseInfo.setTextColor(0x99F0D6C6);
        tvParseInfo.setOnClickListener(null);
        tvParseStatus.setText("多线路竞速胜出 · 耗时 " + (cost / 1000.0) + " 秒");
        saveParseHistory(r.title, lastRawLink, r.cover, r.author, r.durationMs);
        AiMemory.recordParsed(this, r.title);

        boolean usable = r.hasUsable();
        btnParseDl.setVisibility(usable ? View.VISIBLE : View.GONE);
        btnParseWall.setVisibility(usable ? View.VISIBLE : View.GONE);
        btnParseFav.setVisibility(View.VISIBLE);
        btnParseCover.setVisibility(r.cover != null && !r.cover.isEmpty() ? View.VISIBLE : View.GONE);
        btnParseAudio.setVisibility(usable ? View.VISIBLE : View.GONE);
        if (btnAudioOnly != null) {
            btnAudioOnly.setVisibility(View.VISIBLE);
            btnAudioOnly.setEnabled(usable || !r.images.isEmpty() || !r.gifs.isEmpty());
            updateAudioOnlyLabel(r);
            if (usable) pollMusicRefresh(r, 7);   // 后台配乐补到后自动刷新按钮文案
        }
        if (!usable) {
            btnParsePlay.setVisibility(View.GONE);
            btnParseQuality.setVisibility(View.GONE);
            showParseFail("解析到作品，但没拿到下载地址 · 多半是链接过期了");
            return;
        }
        if (r.isImageSet()) {
            btnParsePlay.setVisibility(View.GONE);
            btnParseQuality.setVisibility(View.GONE);
            renderGallery(r);
        } else {
            btnParsePlay.setVisibility(View.VISIBLE);
            btnParseQuality.setVisibility(r.videos.size() > 1 ? View.VISIBLE : View.GONE);
            hideGallery();
            if (r.videos.size() > 1) showQualitySheet(r);
        }
        if (r.cover != null && !r.cover.isEmpty()) {
            tvParseCover.setVisibility(View.VISIBLE);
            Glide.with(this).load(r.cover).centerCrop().into(tvParseCover);
        }
    }

    /** 图集直接铺在结果页：几张图就排几个封面，点封面单张操作 */
    private void renderGallery(final DouyinParser.Result r) {
        if (galleryBox == null) return;
        galleryBox.removeAllViews();
        final List<String> items = new ArrayList<>();
        final List<Boolean> flags = new ArrayList<>();
        for (String u : r.images) { items.add(u); flags.add(false); }
        for (String u : r.gifs) { items.add(u); flags.add(true); }
        if (items.isEmpty()) { hideGallery(); return; }

        galleryBox.setVisibility(View.VISIBLE);

        // 顶部：数量 + 保存全部
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView count = new TextView(this);
        count.setText("图集 " + items.size() + " 张");
        count.setTextSize(12);
        count.setTextColor(Icons.TEXT);
        top.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView saveAll = textAction("保存全部", false);
        saveAll.setOnClickListener(v -> {
            int no = 1;
            for (int k = 0; k < items.size(); k++) downloadImg(r.title, items.get(k), no++, flags.get(k));
        });
        LinearLayout.LayoutParams saLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(this, 36));
        top.addView(saveAll, saLp);
        galleryBox.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 封面网格：每行 3 个
        int gap = Icons.dp(this, 8);
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, gap, 0, 0);
                galleryBox.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            final int index = i;
            final String url = items.get(i);
            final boolean gif = flags.get(i);
            ImageView cell = new ImageView(this);
            cell.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable cellBg = new GradientDrawable();
            cellBg.setCornerRadius(Icons.dp(this, 12));
            cellBg.setColor(0x1AFFFFFF);
            cell.setBackground(cellBg);
            Glide.with(this).load(url).centerCrop().into(cell);
            Icons.press(cell);
            cell.setOnClickListener(v -> openGalleryItem(r, index, url, gif));
            LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                    0, Icons.dp(this, 118), 1f);
            if (index % 3 != 0) cellLp.leftMargin = gap;
            row.addView(cell, cellLp);
        }
    }

    /** 单个图集封面的操作菜单 */
    private void openGalleryItem(final DouyinParser.Result r, final int index,
                                 final String url, final boolean gif) {
        Sheet.show(this, "第 " + (index + 1) + " 张",
                new String[]{"download", "album", "video"},
                new String[]{gif ? "转视频保存" : "保存这张", "设为背景", "复制直链"},
                which -> {
                    if (which == 0) downloadImg(r.title, url, index + 1, gif);
                    else if (which == 1) setRemoteWallpaper(url, false);
                    else copyText(url);
                });
    }

    private void hideGallery() {
        if (galleryBox != null) {
            galleryBox.removeAllViews();
            galleryBox.setVisibility(View.GONE);
        }
    }

    private String summaryOf(DouyinParser.Result r) {
        StringBuilder sb = new StringBuilder("已解析：");
        sb.append(r.title);
        if (!r.author.isEmpty()) sb.append(" · @").append(r.author);
        if (r.isImageSet()) sb.append(" · 图集 ").append(r.images.size()).append(" 张");
        else if (r.videos.size() > 1) sb.append(" · ").append(r.videos.size()).append(" 个清晰度");
        else sb.append(" · 已去水印");
        if (!r.musicTitle.isEmpty()) sb.append(" · 配乐 ").append(r.musicTitle);
        else if (r.musicUrl != null && !r.musicUrl.isEmpty()) sb.append(" · 配乐已就绪");
        if (r.durationMs > 0) {
            long total = r.durationMs / 1000;
            sb.append(" · ").append(String.format(Locale.US, "%02d:%02d", total / 60, total % 60));
        }
        return sb.toString();
    }

    /** 多个清晰度时先让人挑，选完再播 / 下载 */
    private void showQualitySheet(final DouyinParser.Result r) {
        if (r == null || r.videos.isEmpty()) return;
        int n = Math.min(r.videos.size(), 6);
        String[] labels = new String[n];
        String[] icons = new String[n];
        for (int i = 0; i < n; i++) {
            labels[i] = r.videos.get(i).label;
            icons[i] = i == 0 ? "video" : "play";
        }
        Sheet.show(this, "选择清晰度", icons, labels, index -> {
            if (index >= 0 && index < r.videos.size()) {
                parseUrl = r.videos.get(index).url;
                toast("已选：" + r.videos.get(index).label);
            }
        });
    }

    /** 保存图集图片；动图下载后转成视频保存，不存成静态图。下载前先校验直链可用 */
    private void downloadImg(String title, String url, int no, boolean gif) {
        if (url == null || !validMediaUrl(url)) {
            ui.post(() -> toast("第 " + no + " 张链接无效，已跳过"));
            return;
        }
        final String base = safeName(title) + "_" + no;
        new Thread(() -> {
            if (!DouyinParser.reachable(url, 8000)) {
                ui.post(() -> toast("第 " + no + " 张链接已失效，已跳过"));
                return;
            }
            try {
                byte[] data = DownloadUtil.downloadBytes(url);
                if (data == null || data.length == 0) {
                    ui.post(() -> toast("第 " + no + " 张下载内容为空，已跳过"));
                    return;
                }
                boolean bodyIsVideo = GifToVideo.looksLikeVideo(data);
                boolean bodyIsGif = GifToVideo.looksLikeGif(data);

                // 源内容本身就是视频（mp4/webm），直接按视频保存，不再降级成图
                if (bodyIsVideo) {
                    String path = DownloadUtil.saveBytes(this, data, base + ".mp4", "video/mp4");
                    ui.post(() -> toast("第 " + no + " 张已按视频保存：" + path));
                    return;
                }
                // 真正的 GIF：尝试编码成 mp4；失败兜底存回原 GIF
                if (gif && bodyIsGif) {
                    File tmpGif = new File(getCacheDir(), base + ".gif");
                    File tmpMp4 = new File(getCacheDir(), base + ".mp4");
                    FileOutputStream fos = new FileOutputStream(tmpGif);
                    try { fos.write(data); fos.flush(); } finally { try { fos.close(); } catch (Exception ignored) {} }
                    try {
                        GifToVideo.convert(tmpGif, tmpMp4);
                        String path = DownloadUtil.saveFile(this, tmpMp4, base + ".mp4", "video/mp4");
                        ui.post(() -> toast("动图已转视频保存：" + path));
                    } catch (Exception e) {
                        String path = DownloadUtil.saveBytes(this, data, base + ".gif", "image/gif");
                        ui.post(() -> toast("动图转视频未成功，已兜底保存：" + path));
                    }
                    return;
                }
                // 普通静态图
                String path = DownloadUtil.saveBytes(this, data, base + ".jpg", "image/jpeg");
                ui.post(() -> toast("第 " + no + " 张已保存：" + path));
            } catch (Exception e) {
                ui.post(() -> toast("第 " + no + " 张失败：" + (e.getMessage() == null ? "" : e.getMessage())));
            }
        }).start();
    }

    private static boolean validMediaUrl(String s) {
        if (s == null) return false;
        String u = s.trim();
        if (u.isEmpty()) return false;
        String low = u.toLowerCase(Locale.ROOT);
        if (low.equals("null") || low.equals("nil") || low.equals("undefined")) return false;
        return u.startsWith("http://") || u.startsWith("https://");
    }

    private static String safeName(String s) {
        if (s == null || s.isEmpty()) return "douyin";
        String t = s.replaceAll("[\\\\/:*?\"<>|\n\r\t]", "").trim();
        if (t.length() > 24) t = t.substring(0, 24);
        return t.isEmpty() ? "douyin" : t;
    }

    private void openVideo() {
        if (!validMediaUrl(parseUrl)) { toast("播放链接无效，重新解析一次试试"); return; }
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra(PlayerActivity.EXTRA_URL, parseUrl);
        i.putExtra(PlayerActivity.EXTRA_TITLE, parseTitle);
        startActivity(i);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void downloadVideo() {
        if (parseResult != null && parseResult.isImageSet()) {
            renderGallery(parseResult);
            toast("图集封面已展开，点封面可单张保存");
            return;
        }
        if (!validMediaUrl(parseUrl)) {
            toast("下载链接无效，先解析一条可下载的内容");
            return;
        }
        toast("已加入下载任务，通知栏可看进度");
        DownloadUtil.download(this, parseUrl, safeName(parseTitle) + ".mp4",
                "video/mp4", new DownloadUtil.Callback() {
                    @Override
                    public void onDone(String path) {
                        ui.post(() -> toast("已保存：" + path));
                    }

                    @Override
                    public void onError(String msg) {
                        ui.post(() -> toast("下载失败：" + msg));
                    }
                });
    }

    /** 远程直链设为背景：先探活，再下载到私有目录并即时刷新 */
    private void setRemoteWallpaper(final String url, final boolean video) {
        if (url == null || url.isEmpty()) { toast("链接无效"); return; }
        toast("正在设置背景…");
        new Thread(() -> {
            try {
                if (!DouyinParser.reachable(url, 8000)) {
                    throw new Exception("链接已失效，重新解析一次试试");
                }
                WallpaperUtil.importRemote(this, url, video);
                ui.post(() -> {
                    applyWallpaper(true);
                    toast("已设为背景");
                });
            } catch (Exception e) {
                ui.post(() -> toast("设置失败：" + (e.getMessage() == null ? "" : e.getMessage())));
            }
        }).start();
    }

    /** 解析结果一键设为背景壁纸：有动态视频优先设动态，否则取图集 / 动图 */
    private void setResultWallpaper() {
        if (parseResult == null) {
            toast("先解析一条内容");
            return;
        }
        final boolean video = !parseResult.videos.isEmpty();
        final String url;
        if (video) {
            url = parseResult.videos.get(0).url;
        } else if (!parseResult.images.isEmpty()) {
            url = parseResult.images.get(0);
        } else if (!parseResult.gifs.isEmpty()) {
            url = parseResult.gifs.get(0);
        } else {
            url = parseUrl;
        }
        if (url == null || url.isEmpty()) {
            toast("还没有可设壁纸的内容");
            return;
        }
        setRemoteWallpaper(url, video);
    }

    /** 下载入口统一进下载中心页（旧的半成品弹窗已废弃，避免两套列表状态不一致） */
    private void showDownloads() {
        startActivity(new Intent(this, DownloadsActivity.class));
    }

    private void toggleLyric() {
        if (LyricService.isEnabled(this)) {
            LyricService.disable(this);
            toast("桌面歌词已关闭");
        } else if (LyricService.canOverlay(this)) {
            LyricService.enable(this);
            toast("桌面歌词已开启");
        } else {
            toast("请先授予悬浮窗权限");
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
        }
    }

    // ==================== 壁纸 ====================
    /** Android 13+ 通知要授权，不给就看不到播放控制通知 */
    private void askNotify() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 71);
            }
        } catch (Exception ignored) {
        }
    }

    /** 通知被系统关掉时，播放控制就永远不出现，这里直接说清楚并给入口 */
    private void warnIfNotifyOff() {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && !nm.areNotificationsEnabled()) {
                Toast.makeText(this, "通知栏被系统关掉了，播放控制看不到：我的 → 设置 → 通知栏权限",
                        Toast.LENGTH_LONG).show();
            }
        } catch (Exception ignored) {
        }
    }

    private void initWallpaper() {
        wallpaper = new WallpaperUtil(this, findViewById(R.id.bgPlayer), findViewById(R.id.bgImage));
        findViewById(R.id.root).post(this::buildBackdrop);
        findViewById(R.id.root).postDelayed(this::buildBackdrop, 600);
    }

    private void applyWallpaper() {
        applyWallpaper(false);
    }

    /**
     * 重铺背景。force=true（刚选完自定义/云端/解析壁纸）时强制重建背景层，
     * 不依赖回前台；force=false（回前台/切页）时签名没变就只重算玻璃底片。
     */
    private void applyWallpaper(boolean force) {
        String sig = WallpaperUtil.signature(this);
        if (!force && sig.equals(lastWallSignature) && wallpaper != null) {
            // 配置没变：只重算玻璃底片，不重建播放器，避免每次回前台视频重播
            findViewById(R.id.root).post(this::buildBackdrop);
            return;
        }
        if (wallpaper != null) wallpaper.release();
        wallpaper = new WallpaperUtil(this, findViewById(R.id.bgPlayer), findViewById(R.id.bgImage));
        lastWallSignature = sig;
        findViewById(R.id.root).post(this::buildBackdrop);
        findViewById(R.id.root).postDelayed(this::buildBackdrop, 600);
    }

    /** 取背景层渲染成图再模糊，玻璃卡片才有真实的“透”感 */
    private void buildBackdrop() {
        View holo = findViewById(R.id.holo);
        View img = findViewById(R.id.bgImage);
        try {
            int w = getResources().getDisplayMetrics().widthPixels;
            int h = getResources().getDisplayMetrics().heightPixels;
            Bitmap b = Bitmap.createBitmap(Math.max(w / 3, 1), Math.max(h / 3, 1), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.scale(b.getWidth() / (float) w, b.getHeight() / (float) h);
            if (img != null && img.getVisibility() == View.VISIBLE) img.draw(c);
            else if (holo != null) holo.draw(c);
            GlassDrawable.BACKDROP = BlurUtil.blur(b, 26);
            refreshGlass(findViewById(R.id.root));
            boolean hasWall = (img != null && img.getVisibility() == View.VISIBLE);
            applyDim(b, hasWall);
        } catch (Exception ignored) {
        }
    }

    /** 壁纸亮的时候把整屏压暗一点，白字才看得清 */
    private void applyDim(Bitmap b, boolean hasWall) {
        View dim = findViewById(R.id.dimLayer);
        if (dim == null) return;
        if (!hasWall) {
            dim.setAlpha(0f);
            return;
        }
        float lum = 0.5f;
        try {
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            long sum = 0;
            int n = 0;
            int step = Math.max(1, (w * h) / 6000);
            for (int i = 0; i < px.length; i += step) {
                int p = px[i];
                sum += (((p >> 16) & 0xFF) * 30 + ((p >> 8) & 0xFF) * 59 + (p & 0xFF) * 11) / 100;
                n++;
            }
            if (n > 0) lum = sum / (float) n / 255f;
        } catch (Exception ignored) {
        }
        int level = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE).getInt("dim_level", 1);
        float a;
        if (level == 1) {
            a = 0.38f;
        } else if (level == 2) {
            a = 0.54f;
        } else {
            a = Math.max(0.16f, Math.min(0.52f, 0.16f + lum * 0.56f));
        }
        dim.setAlpha(a);
    }

    private void refreshGlass(View v) {
        if (v == null) return;
        v.invalidate();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) refreshGlass(g.getChildAt(i));
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        PetBootstrap.onForeground(this);
        adaptTypes();
        bindAvatar();
        if (tab == TAB_ME && meBuilt) buildMe();
        if (tab == TAB_DOU) {
            if (!douBuilt) {
                buildDouyin();
                douBuilt = true;
            }
            fillFromClipboard();
        }
        // 回到前台按最新壁纸/玻璃配置重铺；从设置页返回时即时生效
        applyWallpaper();
        // 跨天后每日推荐要换一批，回到前台就对一次日期
        if (findViewById(R.id.dailyCard) != null) refreshDailyCard();
        // 回到首页时按最新本地存储重绘 AI 歌单，避免后台生成后必须大退才看到
        bindAiPlaylistCard();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        TimeSense.stop();
        ui.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(rx);
        } catch (Exception ignored) {
        }
        if (wallpaper != null) wallpaper.release();
    }

    // ==================== 列表 ====================
    private class SongAdapter extends RecyclerView.Adapter<SongAdapter.VH> {

        class VH extends RecyclerView.ViewHolder {
            ImageView cover, more;
            TextView name, singer, index;

            VH(View v) {
                super(v);
                cover = v.findViewById(R.id.ivCover);
                more = v.findViewById(R.id.btnMore);
                name = v.findViewById(R.id.tvName);
                singer = v.findViewById(R.id.tvSinger);
                index = v.findViewById(R.id.tvIndex);
            }
        }

        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            View v = getLayoutInflater().inflate(R.layout.item_song, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(VH h, int position) {
            final int pos = h.getAdapterPosition();
            if (pos < 0 || pos >= data.size()) return;
            final String[] song = data.get(pos);

            Glass.apply(h.itemView, 18);
            Icons.set(h.cover, "music", 0xCCFFB387);
            CoverLoader.into(h.cover, song[0]);
            Icons.set(h.more, "more", 0x77AFC4D4);
            boolean nowPlaying = !barRid.isEmpty() && barRid.equals(song[0]);
            h.name.setText(song[1]);
            h.singer.setText(song[2]);
            h.index.setText(String.format(Locale.US, "%02d", pos + 1));
            h.name.setTextColor(nowPlaying ? 0xFFFFC49B : 0xFFF2F6FA);
            h.singer.setTextColor(nowPlaying ? 0xB3FFC49B : 0x8CAFC4D4);
            h.index.setTextColor(nowPlaying ? 0xFFFFC49B : 0x667F97A8);
            h.itemView.setAlpha(nowPlaying ? 1f : 0.96f);
            h.name.setTypeface(null, nowPlaying
                    ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);

            h.itemView.setOnClickListener(v -> playFrom(data, h.getAdapterPosition()));
            View.OnLongClickListener menu = v -> {
                showSongSheet(h.getAdapterPosition());
                return true;
            };
            h.itemView.setOnLongClickListener(menu);
            h.more.setOnClickListener(v -> showSongSheet(h.getAdapterPosition()));
            Icons.press(h.itemView);
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }
}