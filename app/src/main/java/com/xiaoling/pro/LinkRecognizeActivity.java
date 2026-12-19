package com.xiaoling.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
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
import java.util.List;

/**
 * 链接识曲页：粘贴抖音分享口令 / 短链 → 自动解析并识别背景音乐。
 * 视觉沿用暗色暖黑 + 液态玻璃，和播放页 / 音乐主页是一套语言。
 */
public class LinkRecognizeActivity extends Activity {

    private static final int BG_TOP = 0xFF1A1310;
    private static final int BG_BOTTOM = 0xFF100D0B;
    private static final int TEXT = 0xFFF7F0EB;
    private static final int SUB = 0xB3F7F0EB;
    private static final int WARM = 0xFFFFB387;
    private static final int ROSE = 0xFFFF8FA8;

    private EditText input;
    private TextView btnStart, btnRead, btnClear;
    private View statusCard, resultCard;
    private ProgressBar progress;
    private TextView tvStatus, tvStage;
    private ImageView ivCover;
    private TextView tvBadge, tvTitle, tvArtist, tvAlbum, tvDesc, tvOther, tvEngine;
    private TextView btnPlay, btnAgain;

    private SongRecognize.Outcome current;
    private boolean running = false;
    private boolean autoTried = false;
    private boolean clipChecked = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BG_TOP, 0xFF15100E, BG_BOTTOM});
        scroll.setBackground(bg);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Icons.dp(this, 18), 0, Icons.dp(this, 18), Icons.dp(this, 30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ── 顶部标题 ──
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, Src.statusBar(this) + Icons.dp(this, 6), 0, 0);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = Icons.label(this, "链接识曲", 24f, TEXT);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);

        TextView tag = new TextView(this);
        tag.setText("多引擎识曲");
        tag.setTextSize(10.5f);
        tag.setTextColor(0xCCFFB387);
        tag.setIncludeFontPadding(false);
        tag.setGravity(Gravity.CENTER);
        tag.setPadding(Icons.dp(this, 10), Icons.dp(this, 5), Icons.dp(this, 10), Icons.dp(this, 5));
        GradientDrawable tagBg = new GradientDrawable();
        tagBg.setCornerRadius(Icons.dp(this, 20));
        tagBg.setColor(0x1FFFB387);
        tagBg.setStroke(Icons.dp(this, 0.8f), 0x4DFFB387);
        tag.setBackground(tagBg);
        head.addView(tag);
        root.addView(head);

        TextView sub = Icons.label(this, "复制抖音分享口令/文章口令 → 先查汽水音乐，再多引擎识别背景音乐", 12f, 0x99F7F0EB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Icons.dp(this, 52);
        slp.topMargin = Icons.dp(this, 2);
        slp.bottomMargin = Icons.dp(this, 14);
        root.addView(sub, slp);

        // ── 输入卡 ──
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Icons.dp(this, 16), Icons.dp(this, 14), Icons.dp(this, 16), Icons.dp(this, 12));
        Glass.apply(card, 22f);

        LinearLayout guideCard = new LinearLayout(this);
        guideCard.setOrientation(LinearLayout.VERTICAL);
        guideCard.setPadding(Icons.dp(this, 14), Icons.dp(this, 11), Icons.dp(this, 14), Icons.dp(this, 11));
        GradientDrawable gbg = new GradientDrawable();
        gbg.setCornerRadius(Icons.dp(this, 16));
        gbg.setColor(0x12FFB387);
        gbg.setStroke(Icons.dp(this, 0.8f), 0x33FFB387);
        guideCard.setBackground(gbg);
        TextView gTitle = Icons.label(this, "链接识曲 · 怎么用", 11.5f, 0xE6FFB387);
        Icons.bold(gTitle);
        guideCard.addView(gTitle);
        TextView gBody = Icons.label(this,
                "① 抖音里点「分享」→「复制链接」，整段口令或文章口令也可以\n"
                + "② 回到这里会自动读取剪贴板；也可以手动粘贴到下面\n"
                + "③ 点「开始识曲」，认出后点「播放这首歌」",
                11.5f, 0xCCF7F0EB);
        gBody.setLineSpacing(Icons.dp(this, 3), 1f);
        LinearLayout.LayoutParams gblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gblp.topMargin = Icons.dp(this, 5);
        guideCard.addView(gBody, gblp);
        LinearLayout.LayoutParams gclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gclp.bottomMargin = Icons.dp(this, 12);
        root.addView(guideCard, gclp);

        TextView label = Icons.label(this, "分享口令 / 短链", 12f, 0x99FFB387);
        Icons.bold(label);
        card.addView(label);

        input = new EditText(this);
        input.setBackground(null);
        input.setTextColor(TEXT);
        input.setHintTextColor(0x59F7F0EB);
        input.setHint("把抖音复制的整段口令粘在这里，例如：\n0.05 复制打开抖音… https://v.douyin.com/…");
        input.setTextSize(13.5f);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(3);
        input.setMaxLines(5);
        input.setPadding(0, Icons.dp(this, 8), 0, Icons.dp(this, 4));
        input.setLineSpacing(Icons.dp(this, 3), 1f);
        input.setSelectAllOnFocus(false);
        card.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        TextView tip = Icons.label(this, "自动读取剪贴板", 11f, 0x66F7F0EB);
        tools.addView(tip, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnClear = chip("清空", false);
        btnClear.setOnClickListener(v -> {
            Haptics.tap(this);
            input.setText("");
            hideResult();
            statusCard.setVisibility(View.GONE);
            current = null;
        });
        tools.addView(btnClear);
        btnRead = chip("读剪贴板", false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = Icons.dp(this, 8);
        btnRead.setOnClickListener(v -> {
            Haptics.tap(this);
            String t = readClipboard();
            if (t == null || t.trim().isEmpty()) {
                toast("剪贴板里没有文字，先去抖音复制分享口令");
                return;
            }
            input.setText(t);
            if (SongRecognize.hasDouyinInput(t)) startRecognize();
            else toast("剪贴板里没有找到抖音链接或口令");
        });
        tools.addView(btnRead, rlp);
        card.addView(tools);
        root.addView(card);

        // ── 开始按钮 ──
        btnStart = new TextView(this);
        btnStart.setText("开始识曲");
        btnStart.setTextSize(15.5f);
        btnStart.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btnStart.setTextColor(0xFF1A0F0A);
        btnStart.setIncludeFontPadding(false);
        btnStart.setGravity(Gravity.CENTER);
        GradientDrawable startBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFFFFC39A, 0xFFFF9C8E});
        startBg.setCornerRadius(Icons.dp(this, 18));
        startBg.setStroke(Icons.dp(this, 0.8f), 0x66FFFFFF);
        btnStart.setBackground(startBg);
        Icons.press(btnStart);
        btnStart.setOnClickListener(v -> startRecognize());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 52));
        blp.topMargin = Icons.dp(this, 14);
        root.addView(btnStart, blp);

        TextView btnSaveBgm = chip("只保存背景音乐（不找歌、不播放）", false);
        btnSaveBgm.setTextSize(12.5f);
        btnSaveBgm.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), 0);
        btnSaveBgm.setOnClickListener(v -> saveBgmOnly());
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(this, 42));
        sblp.topMargin = Icons.dp(this, 9);
        root.addView(btnSaveBgm, sblp);

        // ── 状态卡 ──
        LinearLayout sc = new LinearLayout(this);
        sc.setOrientation(LinearLayout.HORIZONTAL);
        sc.setGravity(Gravity.CENTER_VERTICAL);
        sc.setPadding(Icons.dp(this, 16), Icons.dp(this, 14), Icons.dp(this, 16), Icons.dp(this, 14));
        Glass.apply(sc, 20f);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        progress.setIndeterminateTintList(ColorStateList.valueOf(WARM));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                Icons.dp(this, 20), Icons.dp(this, 20));
        plp.rightMargin = Icons.dp(this, 12);
        sc.addView(progress, plp);

        LinearLayout stCol = new LinearLayout(this);
        stCol.setOrientation(LinearLayout.VERTICAL);
        tvStatus = Icons.label(this, "正在准备…", 14f, TEXT);
        Icons.bold(tvStatus);
        stCol.addView(tvStatus);
        tvStage = Icons.label(this, "", 11f, 0x8CF7F0EB);
        tvStage.setVisibility(View.GONE);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = Icons.dp(this, 3);
        stCol.addView(tvStage, stlp);
        sc.addView(stCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusCard = sc;
        statusCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sclp.topMargin = Icons.dp(this, 14);
        root.addView(statusCard, sclp);

        // ── 结果卡 ──
        LinearLayout rc = new LinearLayout(this);
        rc.setOrientation(LinearLayout.VERTICAL);
        rc.setPadding(Icons.dp(this, 16), Icons.dp(this, 16), Icons.dp(this, 16), Icons.dp(this, 14));
        Glass.apply(rc, 24f);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout coverBox = new FrameLayout(this);
        GradientDrawable cbBg = new GradientDrawable();
        cbBg.setCornerRadius(Icons.dp(this, 18));
        cbBg.setColor(0x1AFFFFFF);
        cbBg.setStroke(Icons.dp(this, 0.8f), 0x33FFFFFF);
        coverBox.setBackground(cbBg);
        ivCover = new ImageView(this);
        ivCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Icons.set(ivCover, "music", 0x99FFB387);
        ivCover.setPadding(Icons.dp(this, 20), Icons.dp(this, 20), Icons.dp(this, 20), Icons.dp(this, 20));
        coverBox.addView(ivCover, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        top.addView(coverBox, new LinearLayout.LayoutParams(Icons.dp(this, 78), Icons.dp(this, 78)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = Icons.dp(this, 14);
        top.addView(info, ilp);

        tvBadge = new TextView(this);
        tvBadge.setTextSize(10.5f);
        tvBadge.setTextColor(0xE6FFC7A6);
        tvBadge.setIncludeFontPadding(false);
        tvBadge.setGravity(Gravity.CENTER);
        tvBadge.setPadding(Icons.dp(this, 8), Icons.dp(this, 3), Icons.dp(this, 8), Icons.dp(this, 3));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(Icons.dp(this, 8));
        badgeBg.setColor(0x26FFB387);
        tvBadge.setBackground(badgeBg);
        TVWrap(info, tvBadge, 0);

        tvTitle = Icons.label(this, "", 21f, TEXT);
        Icons.bold(tvTitle);
        tvTitle.setMaxLines(2);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        TVWrap(info, tvTitle, 7);

        tvArtist = Icons.label(this, "", 13.5f, 0xFFE6D3C6);
        tvArtist.setMaxLines(1);
        tvArtist.setEllipsize(TextUtils.TruncateAt.END);
        TVWrap(info, tvArtist, 3);

        tvAlbum = Icons.label(this, "", 11.5f, 0x80F7F0EB);
        tvAlbum.setMaxLines(1);
        tvAlbum.setEllipsize(TextUtils.TruncateAt.END);
        TVWrap(info, tvAlbum, 2);
        rc.addView(top);

        tvDesc = Icons.label(this, "", 11.5f, 0x80F7F0EB);
        tvDesc.setMaxLines(2);
        tvDesc.setEllipsize(TextUtils.TruncateAt.END);
        tvDesc.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Icons.dp(this, 12);
        rc.addView(tvDesc, dlp);

        tvOther = Icons.label(this, "", 11f, 0x73F7F0EB);
        tvOther.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.topMargin = Icons.dp(this, 6);
        rc.addView(tvOther, olp);

        tvEngine = Icons.label(this, "", 11.5f, 0xB3FFB387);
        tvEngine.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Icons.dp(this, 9);
        rc.addView(tvEngine, elp);

        // 操作按钮
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Icons.dp(this, 14);

        btnPlay = new TextView(this);
        btnPlay.setTextSize(14.5f);
        btnPlay.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btnPlay.setIncludeFontPadding(false);
        btnPlay.setGravity(Gravity.CENTER);
        btnPlay.setTextColor(0xFF1A0F0A);
        GradientDrawable playBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFFFFC39A, 0xFFFF9C8E});
        playBg.setCornerRadius(Icons.dp(this, 15));
        btnPlay.setBackground(playBg);
        Icons.press(btnPlay);
        btnPlay.setOnClickListener(v -> playOrSearch());
        actions.addView(btnPlay, new LinearLayout.LayoutParams(0, Icons.dp(this, 46), 1f));

        btnAgain = chip("再识一首", false);
        btnAgain.setTextSize(12.5f);
        LinearLayout.LayoutParams aglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(this, 46));
        aglp.leftMargin = Icons.dp(this, 10);
        btnAgain.setPadding(Icons.dp(this, 16), 0, Icons.dp(this, 16), 0);
        btnAgain.setOnClickListener(v -> {
            Haptics.tap(this);
            current = null;
            input.setText("");
            hideResult();
            statusCard.setVisibility(View.GONE);
            input.requestFocus();
            showKeyboard();
        });
        actions.addView(btnAgain, aglp);
        rc.addView(actions, alp);

        resultCard = rc;
        resultCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams rclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rclp.topMargin = Icons.dp(this, 14);
        root.addView(resultCard, rclp);

        // 底部说明
        TextView foot = Icons.label(this,
                "支持抖音短链 / 分享口令 / 完整分享文案\n识别顺序：先查汽水音乐官方曲目（有 mid 时直连）→ 提取音频 → AHA/ACRCloud · Shazam · 网易云指纹 · 酷狗听歌识曲 · 酷我曲库 · 页面标注 · SongFinder 交叉比对\n抖音常见 DJ / Remix / 加速 / 降调版：会保留版本标记并优先匹配同版本",
                11f, 0x59F7F0EB);
        foot.setGravity(Gravity.CENTER);
        foot.setLineSpacing(Icons.dp(this, 2), 1f);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Icons.dp(this, 16);
        root.addView(foot, flp);

        setContentView(scroll);

    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || clipChecked || isFinishing()) return;
        clipChecked = true;
        // Android 10+ 只有页面真正拿到焦点后才能读剪贴板，放在这里才不会读到空
        String clip = readClipboard();
        if (clip == null || clip.trim().isEmpty()) return;
        if (!SongRecognize.hasDouyinInput(clip)) return;
        if (input.getText() == null || input.getText().toString().trim().isEmpty()) input.setText(clip);
        String lower = clip.toLowerCase();
        if (!running && !autoTried && (lower.contains("douyin") || lower.contains("iesdouyin") || clip.contains("抖音"))) {
            autoTried = true;
            input.postDelayed(() -> {
                if (isFinishing() || isDestroyed() || running) return;
                startRecognize();
            }, 260);
        }
    }

    private void saveBgmOnly() {
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        if (!SongRecognize.hasDouyinInput(text)) {
            String clip = readClipboard();
            if (clip != null && SongRecognize.hasDouyinInput(clip)) {
                text = clip;
                input.setText(clip);
            } else {
                toast("先粘贴抖音链接 / 分享口令，或先复制抖音分享内容");
                return;
            }
        }
        Haptics.tap(this);
        hideKeyboard();
        hideResult();
        statusCard.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        tvStatus.setTextColor(TEXT);
        tvStatus.setText("正在解析抖音链接，提取背景音乐…");
        tvStage.setVisibility(View.GONE);
        final String raw = text;
        DouyinBgmSaver.save(this, raw, new DouyinBgmSaver.Callback() {
            @Override public void onStage(String stage) {
                if (isFinishing() || isDestroyed()) return;
                statusCard.setVisibility(View.VISIBLE);
                tvStatus.setTextColor(TEXT);
                tvStatus.setText(stage == null ? "正在提取背景音乐…" : stage);
            }
            @Override public void onDone(String title, String path) {
                if (isFinishing() || isDestroyed()) return;
                progress.setVisibility(View.GONE);
                tvStatus.setTextColor(TEXT);
                tvStatus.setText("背景音乐已保存：《" + title + "》" + (path == null ? "" : "\n" + path));
                toast("背景音乐已保存");
            }
            @Override public void onError(String msg) {
                if (isFinishing() || isDestroyed()) return;
                progress.setVisibility(View.GONE);
                tvStatus.setTextColor(ROSE);
                tvStatus.setText(msg == null || msg.isEmpty() ? "提取背景音乐失败" : msg);
            }
        });
    }

    private void TVWrap(LinearLayout parent, View v, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(this, topDp);
        parent.addView(v, lp);
    }

    private TextView chip(String text, boolean primary) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11.5f);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Icons.dp(this, 11), Icons.dp(this, 6), Icons.dp(this, 11), Icons.dp(this, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Icons.dp(this, 14));
        bg.setColor(0x1AFFFFFF);
        bg.setStroke(Icons.dp(this, 0.8f), 0x2EFFFFFF);
        t.setTextColor(primary ? 0xFF1A0F0A : 0xE6F7F0EB);
        if (primary) {
            bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFFFFB387, 0xFFFF9268});
            bg.setCornerRadius(Icons.dp(this, 14));
        }
        t.setBackground(bg);
        Icons.press(t);
        return t;
    }

    private String readClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return "";
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            return cs == null ? "" : cs.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void showKeyboard() {
        try {
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        } catch (Exception ignore) {}
    }

    private void hideKeyboard() {
        try {
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(input.getWindowToken(), 0);
            input.clearFocus();
        } catch (Exception ignore) {}
    }

    private void hideResult() {
        resultCard.setVisibility(View.GONE);
    }

    private void startRecognize() {
        if (running) return;
        String text = input.getText() == null ? "" : input.getText().toString().trim();
        if (!SongRecognize.hasDouyinInput(text)) {
            showStatus("没找到链接或口令，请先粘贴抖音分享文案", true);
            return;
        }
        Haptics.tap(this);
        hideKeyboard();
        running = true;
        btnStart.setEnabled(true);
        btnStart.setAlpha(0.55f);
        btnStart.setText("识曲中…");
        hideResult();
        showStatus("正在准备…", false);
        tvStage.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);

        SongRecognize.recognize(this, text, new SongRecognize.Listener() {
            @Override
            public void onStage(String stageText) {
                if (isFinishing() || isDestroyed()) return;
                tvStatus.setText(stageText);
                tvStatus.setTextColor(TEXT);
                progress.setVisibility(View.VISIBLE);
            }

            @Override
            public void onDone(SongRecognize.Outcome out) {
                if (isFinishing() || isDestroyed()) return;
                running = false;
                btnStart.setText("开始识曲");
                btnStart.setAlpha(1f);
                if (out == null || out.primary == null) {
                    String msg = out == null || out.error == null || out.error.isEmpty()
                            ? "没有识别出歌曲，换一条音乐更完整的视频试试" : out.error;
                    showStatus(msg, true);
                    return;
                }
                current = out;
                statusCard.setVisibility(View.GONE);
                renderResult(out);
            }
        });
    }

    private void showStatus(String text, boolean error) {
        statusCard.setVisibility(View.VISIBLE);
        tvStatus.setText(text);
        tvStatus.setTextColor(error ? ROSE : TEXT);
        progress.setVisibility(error ? View.GONE : View.VISIBLE);
        tvStage.setVisibility(View.GONE);
    }

    private void renderResult(SongRecognize.Outcome out) {
        SongRecognize.Candidate p = out.primary;
        String source = p.source == null ? "" : p.source;
        if (source.contains("汽水")) {
            tvBadge.setText("汽水音乐官方曲目");
        } else if (source.contains("AHA")) {
            tvBadge.setText("AHA/ACRCloud 听音识曲");
        } else if (source.contains("Shazam")) {
            tvBadge.setText("Shazam 听音识曲");
        } else if (source.contains("SongFinder")) {
            tvBadge.setText("SongFinder 多引擎聚合");
        } else if (source.contains("酷狗") && source.contains("抖音")) {
            tvBadge.setText("抖音标注 · 酷狗/酷我曲库已校验");
        } else if (source.contains("酷我") && source.contains("抖音")) {
            tvBadge.setText("抖音标注 · 酷我曲库已校验");
        } else if (source.contains("网易云")) {
            tvBadge.setText("网易云音频指纹");
        } else if (!source.isEmpty()) {
            tvBadge.setText(source);
        } else {
            tvBadge.setText("已识别");
        }
        tvTitle.setText(p.title == null ? "" : p.title);
        tvArtist.setText("歌手：" + (p.artist == null || p.artist.trim().isEmpty() ? "未知" : p.artist));
        if (p.album != null && !p.album.trim().isEmpty()) {
            tvAlbum.setText("专辑：" + p.album);
            tvAlbum.setVisibility(View.VISIBLE);
        } else {
            tvAlbum.setVisibility(View.GONE);
        }

        // 封面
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

        if (out.desc != null && !out.desc.trim().isEmpty()) {
            tvDesc.setText("视频文案：" + out.desc.trim());
            tvDesc.setVisibility(View.VISIBLE);
        } else {
            tvDesc.setVisibility(View.GONE);
        }

        if (!out.others.isEmpty()) {
            StringBuilder sb = new StringBuilder("其他线索：");
            for (int i = 0; i < out.others.size(); i++) {
                SongRecognize.Candidate c = out.others.get(i);
                if (i > 0) sb.append("；");
                if (c.weird()) {
                    sb.append(c.title).append("（音频指纹条目，歌手信息异常，仅供参考）");
                } else {
                    sb.append(c.title);
                    if (c.artist != null && !c.artist.trim().isEmpty()) sb.append(" - ").append(c.artist);
                    if (c.source != null && !c.source.isEmpty()) sb.append(" · ").append(c.source);
                }
            }
            tvOther.setText(sb.toString());
            tvOther.setVisibility(View.VISIBLE);
        } else {
            tvOther.setVisibility(View.GONE);
        }

        if (out.evidence != null && !out.evidence.isEmpty()) {
            tvEngine.setText((out.weak ? "仅供参考：" : "多引擎比对：") + out.evidence);
            tvEngine.setTextColor(out.weak ? 0xFFFF9C9C : 0xCCFFB387);
            tvEngine.setVisibility(View.VISIBLE);
        } else {
            tvEngine.setVisibility(View.GONE);
        }

        if (p.rid != null && !p.rid.isEmpty()) {
            btnPlay.setText("播放这首歌");
        } else {
            btnPlay.setText("搜索这首歌");
        }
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
            String[] row = new String[]{p.rid, p.title, artist};
            one.add(row);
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
}
