package com.xiaoling.pro;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.NoiseSuppressor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 听歌识曲 / 哼歌识曲页。
 * 听歌识曲：麦克风录周围正在播放的音乐 15 秒 → AHA(ACRCloud) + Shazam + 网易云指纹 + 酷狗听歌识曲融合；
 * 哼歌识曲：麦克风录自己哼唱 / 吹口哨 / 清唱 15 秒 → AHA 旋律识别 + 酷狗哼唱验证（低于 0.5 不展示，避免乱给答案）。
 * 嘈杂环境会自动做本地降噪并复听一轮；全程 App 内本地录音，识别结果可直接播放。
 */
public class MicRecognizeActivity extends Activity {

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_AUTO_START = "auto_start";
    private static final int MODE_LISTEN = MicRecognize.MODE_LISTEN;
    private static final int MODE_HUM = MicRecognize.MODE_HUM;
    private static final int REQ_AUDIO = 9001;
    private static final int SAMPLE_RATE = 16000;
    private static final int MAX_SEC = 15;
    private static final int MIN_SEC = 3;

    private static final int BG_TOP = 0xFF1A1310;
    private static final int BG_BOTTOM = 0xFF100D0B;
    private static final int TEXT = 0xFFF7F0EB;
    private static final int WARM = 0xFFFFB387;
    private static final int ROSE = 0xFFFF8FA8;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private int mode = MODE_LISTEN;
    private PulseDiscView disc;
    private TextView tvTitle, tvTag, tvSub, tvSegListen, tvSegHum, tvDiscLabel, tvDiscSub;
    private TextView tvGuideTitle, tvGuide;
    private View statusCard, resultCard;
    private ProgressBar progress;
    private TextView tvStatus, btnPerm;
    private ImageView ivCover;
    private TextView tvBadge, tvResultTitle, tvResultArtist, tvResultAlbum, tvResultOther, tvResultEngine;
    private TextView btnPlay, btnAgain;

    private volatile boolean recording = false;
    private volatile boolean stopRequested = false;
    private volatile boolean discarded = false;
    private volatile AudioRecord activeRecorder;
    private boolean analyzing = false;
    private boolean destroyed = false;
    private long recordStartAt = 0;
    private SongRecognize.Outcome current;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);
        try {
            mode = getIntent().getIntExtra(EXTRA_MODE, MODE_LISTEN);
        } catch (Exception ignore) {}
        if (mode != MODE_HUM) mode = MODE_LISTEN;
        buildUi();
        setMode(mode, false);
        // AI 语音说“听歌识曲/哼歌识曲”时直接开始录音，不用再点一次中间按钮
        if (getIntent().getBooleanExtra(EXTRA_AUTO_START, false)) {
            disc.postDelayed(() -> {
                if (destroyed || isFinishing()) return;
                if (!recording && !analyzing) toggleRecord();
            }, 480);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (disc != null) disc.setAnimating(true);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (disc != null) disc.setAnimating(false);
        if (recording) cancelRecording();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        cancelRecording();
        super.onDestroy();
    }

    // ── 界面 ─────────────────────────────────────────────

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BG_TOP, 0xFF15100E, BG_BOTTOM});
        scroll.setBackground(bg);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Icons.dp(this, 18), 0, Icons.dp(this, 18), Icons.dp(this, 34));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶部标题
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, Src.statusBar(this) + Icons.dp(this, 6), 0, 0);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        tvTitle = Icons.label(this, "听歌识曲", 24f, TEXT);
        Icons.bold(tvTitle);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(tvTitle, tlp);

        tvTag = new TextView(this);
        tvTag.setText("环境音乐");
        tvTag.setTextSize(10.5f);
        tvTag.setTextColor(0xCCFFB387);
        tvTag.setIncludeFontPadding(false);
        tvTag.setGravity(Gravity.CENTER);
        tvTag.setPadding(Icons.dp(this, 10), Icons.dp(this, 5), Icons.dp(this, 10), Icons.dp(this, 5));
        GradientDrawable tagBg = new GradientDrawable();
        tagBg.setCornerRadius(Icons.dp(this, 20));
        tagBg.setColor(0x1FFFB387);
        tagBg.setStroke(Icons.dp(this, 0.8f), 0x4DFFB387);
        tvTag.setBackground(tagBg);
        head.addView(tvTag);
        root.addView(head);

        tvSub = Icons.label(this, "靠近正在播放的音乐，点中间按钮录 15 秒（嘈杂环境自动降噪）", 12f, 0x99F7F0EB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Icons.dp(this, 52);
        slp.topMargin = Icons.dp(this, 2);
        slp.bottomMargin = Icons.dp(this, 12);
        root.addView(tvSub, slp);

        // 模式切换
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(Icons.dp(this, 4), Icons.dp(this, 4), Icons.dp(this, 4), Icons.dp(this, 4));
        GradientDrawable segBg = new GradientDrawable();
        segBg.setCornerRadius(Icons.dp(this, 22));
        segBg.setColor(0x12FFFFFF);
        segBg.setStroke(Icons.dp(this, 0.8f), 0x1FFFFFFF);
        seg.setBackground(segBg);
        tvSegListen = segmentLabel("听歌识曲");
        tvSegHum = segmentLabel("哼歌识曲");
        tvSegListen.setOnClickListener(v -> {
            if (mode == MODE_LISTEN) return;
            Haptics.tap(this);
            setMode(MODE_LISTEN, true);
        });
        tvSegHum.setOnClickListener(v -> {
            if (mode == MODE_HUM) return;
            Haptics.tap(this);
            setMode(MODE_HUM, true);
        });
        seg.addView(tvSegListen, new LinearLayout.LayoutParams(0, Icons.dp(this, 38), 1f));
        seg.addView(tvSegHum, new LinearLayout.LayoutParams(0, Icons.dp(this, 38), 1f));
        root.addView(seg, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 录音主卡
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(Icons.dp(this, 12), Icons.dp(this, 6), Icons.dp(this, 12), Icons.dp(this, 14));
        Glass.apply(hero, 26f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Icons.dp(this, 14);
        root.addView(hero, hlp);

        disc = new PulseDiscView(this);
        disc.setContentDescription("开始录音");
        disc.setOnClickListener(v -> {
            Haptics.tap(this);
            toggleRecord();
        });
        hero.addView(disc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 238)));

        tvDiscLabel = Icons.label(this, "点击开始录音", 17f, TEXT);
        Icons.bold(tvDiscLabel);
        tvDiscLabel.setGravity(Gravity.CENTER);
        hero.addView(tvDiscLabel);

        tvDiscSub = Icons.label(this, "录制 15 秒 · 至少 3 秒 · 再点一下可提前结束", 11f, 0x80F7F0EB);
        tvDiscSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dslp.topMargin = Icons.dp(this, 5);
        hero.addView(tvDiscSub, dslp);

        // 使用步骤卡
        LinearLayout guide = new LinearLayout(this);
        guide.setOrientation(LinearLayout.VERTICAL);
        guide.setPadding(Icons.dp(this, 16), Icons.dp(this, 13), Icons.dp(this, 16), Icons.dp(this, 14));
        Glass.apply(guide, 20f);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = Icons.dp(this, 12);
        root.addView(guide, glp);

        tvGuideTitle = Icons.label(this, "怎么用", 11.5f, 0xCCFFB387);
        Icons.bold(tvGuideTitle);
        guide.addView(tvGuideTitle);
        tvGuide = Icons.label(this, "", 12.5f, 0xD9F7F0EB);
        tvGuide.setLineSpacing(Icons.dp(this, 5), 1f);
        LinearLayout.LayoutParams guilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        guilp.topMargin = Icons.dp(this, 7);
        guide.addView(tvGuide, guilp);

        // 状态 / 错误
        statusCard = buildStatusCard();
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = Icons.dp(this, 12);
        root.addView(statusCard, stlp);

        btnPerm = chip("去系统设置开启麦克风权限", true);
        btnPerm.setOnClickListener(v -> openAppSettings());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 42));
        plp.topMargin = Icons.dp(this, 10);
        btnPerm.setVisibility(View.GONE);
        root.addView(btnPerm, plp);

        // 结果卡
        resultCard = buildResultCard();
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Icons.dp(this, 12);
        root.addView(resultCard, rlp);

        // 底部说明
        TextView foot = TV("听歌识曲：AHA/ACRCloud + Shazam + 网易云指纹 + 酷狗听歌识曲 → 酷狗曲库校正标准名 → 酷我播放\n"
                + "哼歌识曲：AHA/ACRCloud 旋律引擎 + 酷狗哼唱验证（哼唱 / 吹口哨 / 清唱）· 低于 50% 的模糊匹配不会展示\n"
                + "录音只在本机临时处理，不会保存到相册或文件", 10.5f, 0x59F7F0EB);
        foot.setGravity(Gravity.CENTER);
        foot.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Icons.dp(this, 16);
        root.addView(foot, flp);

        setContentView(scroll);
        scroll.setOnTouchListener((v, e) -> {
            // 仅用于确保 ScrollView 可滑动；不拦截子控件点击
            return false;
        });
    }

    private TextView segmentLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13f);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        Icons.press(t);
        return t;
    }

    private View buildStatusCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Icons.dp(this, 16), Icons.dp(this, 13), Icons.dp(this, 16), Icons.dp(this, 13));
        Glass.apply(card, 20f);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        progress.setIndeterminate(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Icons.dp(this, 18), Icons.dp(this, 18));
        plp.rightMargin = Icons.dp(this, 10);
        card.addView(progress, plp);
        tvStatus = TV("", 12.5f, TEXT);
        tvStatus.setLineSpacing(Icons.dp(this, 2), 1f);
        card.addView(tvStatus, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.setVisibility(View.GONE);
        return card;
    }

    private View buildResultCard() {
        LinearLayout rc = new LinearLayout(this);
        rc.setOrientation(LinearLayout.VERTICAL);
        rc.setPadding(Icons.dp(this, 16), Icons.dp(this, 15), Icons.dp(this, 16), Icons.dp(this, 14));
        Glass.apply(rc, 24f);

        tvBadge = new TextView(this);
        tvBadge.setTextSize(10.5f);
        tvBadge.setTextColor(0xFFFFB387);
        tvBadge.setIncludeFontPadding(false);
        tvBadge.setGravity(Gravity.CENTER);
        tvBadge.setPadding(Icons.dp(this, 10), Icons.dp(this, 5), Icons.dp(this, 10), Icons.dp(this, 5));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(Icons.dp(this, 20));
        badgeBg.setColor(0x1FFFB387);
        badgeBg.setStroke(Icons.dp(this, 0.8f), 0x4DFFB387);
        tvBadge.setBackground(badgeBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = Icons.dp(this, 11);
        rc.addView(tvBadge, blp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout coverWrap = new FrameLayout(this);
        GradientDrawable cbg = new GradientDrawable();
        cbg.setCornerRadius(Icons.dp(this, 18));
        cbg.setColor(0x14FFFFFF);
        cbg.setStroke(Icons.dp(this, 0.8f), 0x24FFFFFF);
        coverWrap.setBackground(cbg);
        ivCover = new ImageView(this);
        ivCover.setScaleType(ImageView.ScaleType.CENTER);
        Icons.set(ivCover, "music", 0x99FFB387);
        ivCover.setPadding(Icons.dp(this, 20), Icons.dp(this, 20), Icons.dp(this, 20), Icons.dp(this, 20));
        coverWrap.addView(ivCover, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams cwlp = new LinearLayout.LayoutParams(Icons.dp(this, 78), Icons.dp(this, 78));
        cwlp.rightMargin = Icons.dp(this, 13);
        top.addView(coverWrap, cwlp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        tvResultTitle = TV("", 20f, TEXT);
        tvResultTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tvResultTitle.setMaxLines(2);
        tvResultTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(tvResultTitle);

        tvResultArtist = TV("", 13f, 0xD9F7F0EB);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        al.topMargin = Icons.dp(this, 5);
        info.addView(tvResultArtist, al);

        tvResultAlbum = TV("", 11.5f, 0x80F7F0EB);
        LinearLayout.LayoutParams allp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        allp.topMargin = Icons.dp(this, 4);
        info.addView(tvResultAlbum, allp);

        top.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rc.addView(top);

        tvResultEngine = TV("", 11.5f, 0xCCFFB387);
        tvResultEngine.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Icons.dp(this, 11);
        rc.addView(tvResultEngine, elp);

        tvResultOther = TV("", 11f, 0x80F7F0EB);
        tvResultOther.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.topMargin = Icons.dp(this, 7);
        rc.addView(tvResultOther, olp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actlp.topMargin = Icons.dp(this, 13);
        rc.addView(actions, actlp);

        btnPlay = TV("播放这首歌", 14.5f, 0xFF1A0F0A);
        btnPlay.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btnPlay.setIncludeFontPadding(false);
        btnPlay.setGravity(Gravity.CENTER);
        GradientDrawable playBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{WARM, 0xFFFF9268});
        playBg.setCornerRadius(Icons.dp(this, 23));
        btnPlay.setBackground(playBg);
        Icons.press(btnPlay);
        btnPlay.setOnClickListener(v -> playOrSearch());
        actions.addView(btnPlay, new LinearLayout.LayoutParams(0, Icons.dp(this, 46), 1f));

        btnAgain = chip("再识一次", false);
        btnAgain.setOnClickListener(v -> {
            Haptics.tap(this);
            startNew();
        });
        LinearLayout.LayoutParams aglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(this, 46));
        aglp.leftMargin = Icons.dp(this, 9);
        actions.addView(btnAgain, aglp);

        rc.setVisibility(View.GONE);
        return rc;
    }

    private TextView chip(String text, boolean primary) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12f);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Icons.dp(this, 14), Icons.dp(this, 6), Icons.dp(this, 14), Icons.dp(this, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 20));
        bg.setColor(0x1AFFFFFF);
        bg.setStroke(Icons.dp(this, 0.8f), 0x2EFFFFFF);
        t.setTextColor(0xE6F7F0EB);
        if (primary) {
            bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFFFFB387, 0xFFFF9268});
            bg.setCornerRadius(Icons.dp(this, 20));
            t.setTextColor(0xFF1A0F0A);
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        t.setBackground(bg);
        Icons.press(t);
        return t;
    }

    private TextView TV(String text, float sp, int color) {
        TextView t = Icons.label(this, text, sp, color);
        t.setIncludeFontPadding(false);
        return t;
    }

    private void setMode(int m, boolean animate) {
        if (recording || analyzing) {
            toast("正在识别，等这次完成后再切换");
            return;
        }
        mode = m;
        boolean hum = m == MODE_HUM;
        tvTitle.setText(hum ? "哼歌识曲" : "听歌识曲");
        tvTag.setText(hum ? "哼唱旋律" : "环境音乐");
        tvSub.setText(hum ? "对着麦克风哼唱 / 吹口哨 / 清唱 15 秒，不用歌词也能认"
                : "靠近正在播放的音乐，点中间按钮录 15 秒（嘈杂环境自动降噪）");
        tvGuideTitle.setText(hum ? "哼歌识曲 · 怎么用" : "听歌识曲 · 怎么用");
        tvGuide.setText(hum
                ? "1. 找个安静的地方，手机麦克风对着自己（距离 10~20 厘米）\n"
                + "2. 点中间圆形按钮，连续哼唱 / 吹口哨 / 清唱 15 秒（副歌最准，跑调也能认；避开风口和说话声）\n"
                + "3. 录完自动匹配旋律，命中后直接点「播放这首歌」"
                : "1. 把手机靠近正在播放的音乐（音箱 / 电脑 / 电视 / 手机外放）\n"
                + "2. 点中间圆形按钮，在副歌或人声清楚的位置录 15 秒（至少 3 秒；靠近声源、避开风口和旁人大声说话）\n"
                + "3. 录完自动三路识别，命中后直接点「播放这首歌」");
        styleSegment(tvSegListen, !hum);
        styleSegment(tvSegHum, hum);
        disc.setHumMode(hum);
        resetDisc(hum ? "点击开始哼唱" : "点击开始录音", "录制 15 秒 · 至少 3 秒 · 再点一下可提前结束");
        hideResult();
        statusCard.setVisibility(View.GONE);
        btnPerm.setVisibility(View.GONE);
        if (animate) {
            heroPulse();
        }
    }

    private void styleSegment(TextView v, boolean on) {
        if (on) {
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{WARM, 0xFFFF9E7A});
            bg.setCornerRadius(Icons.dp(this, 18));
            v.setBackground(bg);
            v.setTextColor(0xFF1A0F0A);
        } else {
            v.setBackground(null);
            v.setTextColor(0x99F7F0EB);
        }
    }

    private void heroPulse() {
        if (disc != null) {
            disc.setAlpha(0.82f);
            disc.animate().alpha(1f).setDuration(220).start();
        }
    }

    private void resetDisc(String label, String sub) {
        recording = false;
        stopRequested = false;
        disc.setRecording(false);
        disc.setBusy(false);
        disc.setLevel(0);
        disc.setContentDescription(label);
        tvDiscLabel.setText(label);
        tvDiscSub.setText(sub);
        tvDiscLabel.animate().cancel();
        tvDiscLabel.setAlpha(1f);
    }

    private void startNew() {
        if (analyzing) return;
        hideResult();
        statusCard.setVisibility(View.GONE);
        btnPerm.setVisibility(View.GONE);
        resetDisc(mode == MODE_HUM ? "点击开始哼唱" : "点击开始录音",
                "录制 " + MAX_SEC + " 秒 · 至少 " + MIN_SEC + " 秒 · 再点一下可提前结束");
    }

    // ── 录音 ─────────────────────────────────────────────

    private void toggleRecord() {
        if (analyzing) return;
        if (recording) {
            long sec = (SystemClock.elapsedRealtime() - recordStartAt) / 1000L;
            if (sec < MIN_SEC) {
                toast("至少录 " + MIN_SEC + " 秒，再等一下下");
                return;
            }
            stopRequested = true;
            tvDiscLabel.setText("正在结束录音…");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        startRecording();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_AUDIO) return;
        boolean ok = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (ok) {
            btnPerm.setVisibility(View.GONE);
            startRecording();
        } else {
            resetDisc(mode == MODE_HUM ? "点击开始哼唱" : "点击开始录音",
                    "录制 " + MAX_SEC + " 秒 · 至少 " + MIN_SEC + " 秒 · 再点一下可提前结束");
            showStatus("没有麦克风权限，没法听歌识曲。点下面按钮去系统设置里开启「麦克风」权限。", true);
            btnPerm.setVisibility(View.VISIBLE);
        }
    }

    private void startRecording() {
        if (recording || analyzing) return;
        hideResult();
        statusCard.setVisibility(View.GONE);
        btnPerm.setVisibility(View.GONE);

        recording = true;
        stopRequested = false;
        discarded = false;
        recordStartAt = SystemClock.elapsedRealtime();
        disc.setRecording(true);
        disc.setBusy(false);
        disc.setLevel(0);
        tvDiscLabel.setText(mode == MODE_HUM ? "正在聆听你的哼唱…" : "正在聆听音乐…");
        tvDiscSub.setText("0.0 / " + MAX_SEC + " 秒 · 再点一下可提前结束");
        disc.setContentDescription("停止录音");
        try { getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } catch (Exception ignore) {}
        Haptics.tap(this);

        Thread t = new Thread(() -> {
            AudioRecord rec = null;
            NoiseSuppressor ns = null;
            List<short[]> chunks = new ArrayList<>();
            int total = 0;
            int peak = 0;
            String err = null;
            try {
                int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT);
                if (minBuf <= 0) minBuf = SAMPLE_RATE;
                int bufSize = Math.max(minBuf * 2, SAMPLE_RATE);
                int source = mode == MODE_HUM ? MediaRecorder.AudioSource.VOICE_RECOGNITION
                        : MediaRecorder.AudioSource.MIC;
                rec = new AudioRecord(source, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                if (rec.getState() != AudioRecord.STATE_INITIALIZED && source != MediaRecorder.AudioSource.MIC) {
                    try { rec.release(); } catch (Exception ignore) {}
                    rec = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                }
                activeRecorder = rec;
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    err = "麦克风初始化失败，可能被其它应用占用，关闭录音/通话应用后再试";
                } else {
                    // 哼唱模式用 VOICE_RECOGNITION 声源，再尝试开系统降噪；设备不支持时静默跳过
                    if (mode == MODE_HUM) {
                        try {
                            if (NoiseSuppressor.isAvailable()) {
                                ns = NoiseSuppressor.create(rec.getAudioSessionId());
                                if (ns != null) ns.setEnabled(true);
                            }
                        } catch (Throwable ignore) { ns = null; }
                    }
                    rec.startRecording();
                    if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                        err = "麦克风没有开始工作，检查是否被其它应用占用";
                    }
                }
                short[] buf = new short[1600]; // 100ms
                final int maxSamples = SAMPLE_RATE * MAX_SEC;
                while (err == null && !stopRequested && total < maxSamples) {
                    int n = rec.read(buf, 0, Math.min(buf.length, maxSamples - total));
                    if (n > 0) {
                        short[] chunk = Arrays.copyOf(buf, n);
                        chunks.add(chunk);
                        long sum = 0;
                        for (int i = 0; i < n; i++) {
                            int v = chunk[i];
                            if (Math.abs(v) > peak) peak = Math.abs(v);
                            sum += (long) v * v;
                        }
                        total += n;
                        float rms = (float) Math.sqrt(sum / (double) Math.max(1, n));
                        float level = Math.min(1f, rms / 4200f);
                        final int elapsedMs = total * 1000 / SAMPLE_RATE;
                        final float fl = level;
                        ui.post(() -> {
                            if (!recording || discarded || destroyed) return;
                            disc.setLevel(fl);
                            tvDiscSub.setText(String.format(java.util.Locale.ROOT, "%.1f / %d 秒 · 再点一下可提前结束",
                                    elapsedMs / 1000f, MAX_SEC));
                        });
                    } else if (n < 0) {
                        err = "读取麦克风失败，换个安静环境再试";
                        break;
                    }
                }
            } catch (Throwable e) {
                err = "录音失败：" + (e.getMessage() == null ? "麦克风不可用" : e.getMessage());
            } finally {
                try { if (ns != null) { ns.setEnabled(false); ns.release(); } } catch (Exception ignore) {}
                try { if (rec != null && rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) rec.stop(); } catch (Exception ignore) {}
                try { if (rec != null) rec.release(); } catch (Exception ignore) {}
                activeRecorder = null;
            }

            short[] pcm = new short[total];
            int pos = 0;
            for (short[] c : chunks) {
                System.arraycopy(c, 0, pcm, pos, c.length);
                pos += c.length;
            }
            final String ferr = err;
            final short[] fpcm = pcm;
            final int fpeak = peak;
            ui.post(() -> onRecordingFinished(fpcm, fpeak, ferr));
        }, "xl-mic-record");
        t.start();
    }

    private void cancelRecording() {
        if (!recording) return;
        discarded = true;
        recording = false;
        stopRequested = true;
        try {
            AudioRecord rec = activeRecorder;
            if (rec != null) rec.stop();
        } catch (Exception ignore) {}
        try { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } catch (Exception ignore) {}
    }

    private void onRecordingFinished(short[] pcm, int peak, String err) {
        if (discarded || destroyed) return;
        recording = false;
        try { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } catch (Exception ignore) {}
        if (err != null) {
            resetDisc(mode == MODE_HUM ? "点击开始哼唱" : "点击开始录音",
                    "录制 " + MAX_SEC + " 秒 · 至少 " + MIN_SEC + " 秒 · 再点一下可提前结束");
            showStatus(err, true);
            return;
        }
        if (pcm.length < SAMPLE_RATE * 2 || peak < 120) {
            resetDisc(mode == MODE_HUM ? "点击开始哼唱" : "点击开始录音",
                    "录制 " + MAX_SEC + " 秒 · 至少 " + MIN_SEC + " 秒 · 再点一下可提前结束");
            showStatus("几乎没录到声音：检查麦克风有没有被挡住/静音，然后靠近一点再试。", true);
            return;
        }

        analyzing = true;
        disc.setRecording(false);
        disc.setBusy(true);
        tvDiscLabel.setText("正在识别…");
        tvDiscSub.setText(mode == MODE_HUM ? "正在匹配哼唱旋律，请稍等" : "多引擎比对中，通常 2~6 秒");
        disc.setContentDescription("正在识别");
        showStatus(mode == MODE_HUM ? "哼唱旋律识别：AHA/ACRCloud 旋律引擎 · 酷狗哼唱验证…" : "多引擎听音识曲：AHA/ACRCloud · Shazam · 网易云指纹 · 酷狗识曲…", false);

        MicRecognize.recognize(pcm, mode, new MicRecognize.Listener() {
            @Override
            public void onStage(String stage) {
                if (destroyed || isFinishing()) return;
                tvStatus.setText(stage);
                tvStatus.setTextColor(TEXT);
                progress.setVisibility(View.VISIBLE);
            }

            @Override
            public void onDone(SongRecognize.Outcome out) {
                if (destroyed || isFinishing()) return;
                analyzing = false;
                disc.setBusy(false);
                disc.setLevel(0);
                if (out == null || out.primary == null) {
                    resetDisc(mode == MODE_HUM ? "点击开始哼唱" : "点击开始录音",
                            "录制 " + MAX_SEC + " 秒 · 至少 " + MIN_SEC + " 秒 · 再点一下可提前结束");
                    String msg = out == null || out.error == null || out.error.isEmpty()
                            ? "没认出来，再试一次" : out.error;
                    showStatus(msg, true);
                    return;
                }
                current = out;
                statusCard.setVisibility(View.GONE);
                resetDisc("再识一次", "点击圆形按钮重新录制，或点下面「再识一次」");
                renderResult(out);
            }
        });
    }

    private void showStatus(String text, boolean error) {
        statusCard.setVisibility(View.VISIBLE);
        tvStatus.setText(text);
        tvStatus.setTextColor(error ? ROSE : TEXT);
        progress.setVisibility(error ? View.GONE : View.VISIBLE);
    }

    private void hideResult() {
        if (resultCard != null) resultCard.setVisibility(View.GONE);
    }

    private void openAppSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            toast("请到系统设置 → 应用 → 小灵 Pro → 权限里开启麦克风");
        }
    }

    // ── 结果 ─────────────────────────────────────────────

    private void renderResult(SongRecognize.Outcome out) {
        SongRecognize.Candidate p = out.primary;
        String source = p.source == null ? "" : p.source;
        if (p.humming || source.contains("旋律")) {
            tvBadge.setText("AHA 旋律识别 · 哼唱");
        } else if (p.source != null && p.source.contains("汽水")) {
            tvBadge.setText("汽水音乐官方曲目");
        } else if (source.contains("AHA")) {
            tvBadge.setText("AHA/ACRCloud 听音识曲");
        } else if (source.contains("Shazam")) {
            tvBadge.setText("Shazam 听音识曲");
        } else if (source.contains("网易云")) {
            tvBadge.setText("网易云音频指纹");
        } else if (!source.isEmpty()) {
            tvBadge.setText(source);
        } else {
            tvBadge.setText("已识别");
        }
        tvResultTitle.setText(p.title == null ? "" : p.title);
        tvResultArtist.setText("歌手：" + (p.artist == null || p.artist.trim().isEmpty() ? "未知" : p.artist));
        if (p.album != null && !p.album.trim().isEmpty()) {
            tvResultAlbum.setText("专辑：" + p.album);
            tvResultAlbum.setVisibility(View.VISIBLE);
        } else {
            tvResultAlbum.setVisibility(View.GONE);
        }

        String cover = p.cover == null ? "" : p.cover;
        if (!cover.isEmpty()) {
            ivCover.setPadding(0, 0, 0, 0);
            ivCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Glide.with(this).load(cover)
                    .apply(new RequestOptions().transform(new RoundedCorners(Icons.dp(this, 18))))
                    .into(ivCover);
        } else {
            ivCover.setPadding(Icons.dp(this, 20), Icons.dp(this, 20), Icons.dp(this, 20), Icons.dp(this, 20));
            ivCover.setScaleType(ImageView.ScaleType.CENTER);
            Icons.set(ivCover, "music", 0x99FFB387);
        }

        if (out.evidence != null && !out.evidence.isEmpty()) {
            tvResultEngine.setText((out.weak ? "仅供参考：" : "多引擎比对：") + out.evidence);
            tvResultEngine.setTextColor(out.weak ? 0xFFFF9C9C : 0xCCFFB387);
            tvResultEngine.setVisibility(View.VISIBLE);
        } else {
            tvResultEngine.setVisibility(View.GONE);
        }

        if (!out.others.isEmpty()) {
            StringBuilder sb = new StringBuilder("其他候选：");
            for (int i = 0; i < out.others.size(); i++) {
                SongRecognize.Candidate c = out.others.get(i);
                if (i > 0) sb.append("；");
                sb.append(c.title);
                if (c.artist != null && !c.artist.trim().isEmpty() && !c.weird()) sb.append(" - ").append(c.artist);
                if (c.source != null && !c.source.isEmpty()) sb.append(" · ").append(c.source);
            }
            tvResultOther.setText(sb.toString());
            tvResultOther.setVisibility(View.VISIBLE);
        } else {
            tvResultOther.setVisibility(View.GONE);
        }

        btnPlay.setText(p.rid != null && !p.rid.isEmpty() ? "播放这首歌" : "搜索这首歌");
        resultCard.setVisibility(View.VISIBLE);
        resultCard.setAlpha(0f);
        resultCard.setTranslationY(Icons.dp(this, 10));
        resultCard.animate().alpha(1f).translationY(0).setDuration(280).start();
    }

    private void playOrSearch() {
        if (current == null || current.primary == null) return;
        SongRecognize.Candidate p = current.primary;
        Haptics.tap(this);
        if (p.rid != null && !p.rid.isEmpty()) {
            String artist = p.artist == null ? "" : p.artist;
            List<String[]> one = new ArrayList<>();
            one.add(new String[]{p.rid, p.title, artist});
            try { MusicStore.addKeyword(this, p.title); } catch (Exception ignore) {}
            DailyRecommend.play(this, one);
            startActivity(new Intent(this, MusicPlayerActivity.class));
        } else {
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra("q", p.title + (p.artist == null || p.artist.isEmpty() ? "" : " " + p.artist));
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            finish();
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ── 主录音视觉：会随麦克风音量呼吸的圆盘 + 声波环 ─────────

    private class PulseDiscView extends View {
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean rec = false;
        private boolean busy = false;
        private boolean hum = false;
        private boolean animating = false;
        private float targetLevel = 0f;
        private float level = 0f;

        PulseDiscView(Context c) {
            super(c);
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeCap(Paint.Cap.ROUND);
            barPaint.setStyle(Paint.Style.STROKE);
            barPaint.setStrokeCap(Paint.Cap.ROUND);
            discPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
            glowPaint.setStyle(Paint.Style.FILL);
            setClickable(true);
            setFocusable(true);
        }

        void setAnimating(boolean b) {
            animating = b;
            invalidate();
        }

        void setHumMode(boolean b) {
            hum = b;
            invalidate();
        }

        void setRecording(boolean b) {
            rec = b;
            if (!b) targetLevel = 0f;
            invalidate();
        }

        void setBusy(boolean b) {
            busy = b;
            invalidate();
        }

        void setLevel(float v) {
            targetLevel = Math.max(0f, Math.min(1f, v));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float dp = Icons.dp(getContext(), 1);
            float base = Math.min(w, h) * 0.255f;
            level += (targetLevel - level) * 0.18f;
            long t = SystemClock.uptimeMillis();
            float phase = (t % 2200L) / 2200f;

            // 外圈呼吸环
            for (int i = 0; i < 3; i++) {
                float p = (phase + i / 3f) % 1f;
                float rad = base + 9f * dp + p * (rec ? 40f : 22f) * dp;
                ringPaint.setStrokeWidth((rec ? 1.6f : 1.0f) * dp);
                int a = (int) ((1f - p) * (rec ? 115 : 46));
                ringPaint.setColor(Color.argb(Math.max(0, a), 255, 179, 135));
                canvas.drawCircle(cx, cy, rad, ringPaint);
            }

            // 声波辐射条
            int bars = 44;
            float r0 = base + 12f * dp;
            for (int i = 0; i < bars; i++) {
                double ang = i * Math.PI * 2 / bars;
                float wave = (float) Math.sin(t / 160.0 + i * 0.62) * 0.5f + 0.5f;
                float len;
                int alpha;
                if (rec) {
                    len = (2.5f + (3f + level * 20f) * (0.35f + 0.65f * wave)) * dp;
                    alpha = (int) (115 + 120 * wave);
                } else if (busy) {
                    len = (3f + 4f * wave) * dp;
                    alpha = (int) (70 + 70 * wave);
                } else {
                    len = (2.5f + 2.2f * wave) * dp;
                    alpha = (int) (40 + 38 * wave);
                }
                barPaint.setStrokeWidth((i % 2 == 0 ? 1.7f : 1.2f) * dp);
                barPaint.setColor(Color.argb(Math.min(255, alpha), 255, 179, 135));
                float c = (float) Math.cos(ang), s = (float) Math.sin(ang);
                canvas.drawLine(cx + c * r0, cy + s * r0, cx + c * (r0 + len), cy + s * (r0 + len), barPaint);
            }

            // 忙碌时旋转识别弧
            if (busy) {
                float start = (t % 1100L) / 1100f * 360f;
                ringPaint.setStrokeWidth(2.6f * dp);
                ringPaint.setColor(0xE6FFB387);
                RectF rf = new RectF(cx - base - 5f * dp, cy - base - 5f * dp,
                        cx + base + 5f * dp, cy + base + 5f * dp);
                canvas.drawArc(rf, start, 88f, false, ringPaint);
            }

            // 中心光晕
            float glowR = base * (1.0f + (rec ? 0.04f + level * 0.10f : 0.02f + 0.02f * (float) Math.sin(t / 520.0)));
            glowPaint.setShader(new RadialGradient(cx, cy, glowR * 1.5f,
                    new int[]{rec ? 0x40FFB387 : 0x24FFB387, 0x00FFB387}, null, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, glowR * 1.5f, glowPaint);

            // 中心圆盘
            float R = base * (1f + (rec ? 0.02f * level : 0f));
            discPaint.setShader(new RadialGradient(cx, cy - R * 0.35f, R * 1.7f,
                    new int[]{0xFFFFE8D4, 0xFFFFBB90, 0xFFF09066}, null, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, R, discPaint);

            rimPaint.setStrokeWidth(1.4f * dp);
            rimPaint.setColor(0x66FFFFFF);
            canvas.drawCircle(cx, cy, R - 1.2f * dp, rimPaint);
            rimPaint.setStrokeWidth(1f * dp);
            rimPaint.setColor(0x33000000);
            canvas.drawCircle(cx, cy, R + 0.8f * dp, rimPaint);

            // 麦克风 / 声波图标
            IconDrawable icon = new IconDrawable(hum ? "wave" : "mic", 0xFF2A160D).stroke(1.7f);
            float ir = R * 0.34f;
            icon.setBounds((int) (cx - ir), (int) (cy - ir), (int) (cx + ir), (int) (cy + ir));
            icon.draw(canvas);

            if (animating) postInvalidateOnAnimation();
        }
    }
}