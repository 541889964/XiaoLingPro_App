package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 灵动岛（重做版）。
 *
 * 定位：贴顶居中的控制条，不是歌词展示器。
 * 收起时：小圆点 + 歌名/歌手（开了「岛内歌词」才显示歌词）+ 播放键
 * 点开时：上一首 / 播放暂停 / 下一首 / 锁定 / 隐藏
 * 调音量时：临时显示「音量 70%」，两秒后回到歌名
 */
public class IslandBar extends LinearLayout {

    public interface Listener {
        void onPrev();

        void onToggle();

        void onNext();

        void onLock();

        void onHide();

        void onOpen();
    }

    private final TextView tvMain;
    private final TextView tvState;
    private final ImageView ivPlay;
    private final LinearLayout rowCtrl;
    private final ImageView ivDot;

    private Listener listener;
    private String songName = "";
    private String singer = "";
    private boolean playing = false;
    private boolean lyricMode = false;
    private boolean expanded = false;

    private String lyric = "";
    private long lineStart, lineEnd, posAt, setAt;
    private boolean timing = false;

    private int accent = 0xFFFFC49B;
    private String volumeTip = "";
    private boolean ticking = false;
    private final Runnable beat = new Runnable() {
        @Override
        public void run() {
            if (!playing || !lyricMode) {
                ticking = false;
                return;
            }
            refresh();
            postDelayed(this, 80);
        }
    };
    private long volumeAt = 0;

    public IslandBar(Context c) {
        super(c);
        setOrientation(VERTICAL);
        int padH = Icons.dp(c, 14);
        int padV = Icons.dp(c, 8);
        setPadding(padH, padV, padH, padV);
        setBackground(pill());

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ivDot = new ImageView(c);
        Icons.set(ivDot, "dot", accent);
        row.addView(ivDot, new LinearLayout.LayoutParams(Icons.dp(c, 8), Icons.dp(c, 8)));

        tvMain = new TextView(c);
        tvMain.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvMain.setTextColor(0xF2FFFFFF);
        tvMain.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvMain.setSingleLine(true);
        tvMain.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        tvMain.setMarqueeRepeatLimit(-1);
        tvMain.setSelected(true);
        tvMain.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.52f));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.leftMargin = Icons.dp(c, 8);
        row.addView(tvMain, mlp);

        tvState = new TextView(c);
        tvState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tvState.setTextColor(0x99FFFFFF);
        tvState.setSingleLine(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Icons.dp(c, 6);
        row.addView(tvState, slp);

        ivPlay = new ImageView(c);
        Icons.set(ivPlay, "play", 0xF2FFFFFF);
        ivPlay.setPadding(Icons.dp(c, 5), Icons.dp(c, 5), Icons.dp(c, 5), Icons.dp(c, 5));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Icons.dp(c, 26), Icons.dp(c, 26));
        plp.leftMargin = Icons.dp(c, 4);
        row.addView(ivPlay, plp);

        addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        rowCtrl = new LinearLayout(c);
        rowCtrl.setOrientation(HORIZONTAL);
        rowCtrl.setGravity(Gravity.CENTER_VERTICAL);
        rowCtrl.setVisibility(GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Icons.dp(c, 7);
        addView(rowCtrl, clp);

        rowCtrl.addView(btn(c, "prev"), lp(c));
        rowCtrl.addView(btn(c, "play"), lp(c));
        rowCtrl.addView(btn(c, "next"), lp(c));
        rowCtrl.addView(btn(c, "lock"), lp(c));
        rowCtrl.addView(btn(c, "close"), lp(c));

        row.setOnClickListener(v -> {
            if (expanded) {
                setExpanded(false);
            } else {
                setExpanded(true);
                if (listener != null) listener.onOpen();
            }
        });
        ivPlay.setOnClickListener(v -> {
            if (listener != null) listener.onToggle();
        });
        tvMain.setOnClickListener(v -> row.performClick());

        refresh();
    }

    private GradientDrawable pill() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF20B0A0A, 0xF00A0909});
        g.setCornerRadius(Icons.dp(getContext(), 26));
        g.setStroke(Icons.dp(getContext(), 0.8f), 0x1FFFFFFF);
        return g;
    }

    private LinearLayout.LayoutParams lp(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Icons.dp(c, 34), Icons.dp(c, 34));
        lp.leftMargin = Icons.dp(c, 2);
        lp.rightMargin = Icons.dp(c, 2);
        return lp;
    }

    private ImageView btn(Context c, String icon) {
        ImageView iv = new ImageView(c);
        Icons.set(iv, icon, 0xE6FFFFFF);
        iv.setPadding(Icons.dp(c, 8), Icons.dp(c, 8), Icons.dp(c, 8), Icons.dp(c, 8));
        iv.setOnClickListener(v -> {
            if (listener == null) return;
            switch (icon) {
                case "prev":
                    listener.onPrev();
                    break;
                case "play":
                    listener.onToggle();
                    break;
                case "next":
                    listener.onNext();
                    break;
                case "lock":
                    listener.onLock();
                    break;
                default:
                    listener.onHide();
                    break;
            }
        });
        Icons.press(iv);
        return iv;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setAccent(int c) {
        accent = c;
        Icons.set(ivDot, "dot", accent);
        refresh();
    }

    public void setSong(String name, String singer) {
        this.songName = name == null ? "" : name;
        this.singer = singer == null ? "" : singer;
        refresh();
    }

    public void setPlaying(boolean p) {
        playing = p;
        refresh();
    }

    public void setLyricMode(boolean on) {
        lyricMode = on;
        refresh();
    }

    public boolean isLyricMode() {
        return lyricMode;
    }

    public void setLyric(String line) {
        lyric = line == null ? "" : line;
        refresh();
    }

    public void setTiming(long start, long end, long pos, boolean isPlaying) {
        lineStart = start;
        lineEnd = Math.max(end, start + 800);
        posAt = pos;
        setAt = SystemClock.uptimeMillis();
        playing = isPlaying;
        timing = true;
        refresh();
        if (playing && lyricMode && !ticking) {
            ticking = true;
            postDelayed(beat, 80);
        }
    }

    public void setExpanded(boolean e) {
        if (expanded == e) return;
        expanded = e;
        rowCtrl.setVisibility(e ? VISIBLE : GONE);
        animate().cancel();
        setScaleX(0.97f);
        animate().scaleX(1f).setDuration(170)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    public boolean isExpanded() {
        return expanded;
    }

    /** 音量键：岛里给个明确反馈，而不是静悄悄什么都不动 */
    public void showVolume(int percent) {
        volumeTip = "音量 " + percent + "%";
        volumeAt = SystemClock.uptimeMillis();
        setExpanded(true);
        refresh();
        postDelayed(() -> {
            if (SystemClock.uptimeMillis() - volumeAt >= 1800) {
                volumeTip = "";
                refresh();
            }
        }, 1900);
    }

    private float progress() {
        if (!timing) return 0f;
        long n = posAt + (playing ? SystemClock.uptimeMillis() - setAt : 0);
        if (n <= lineStart) return 0f;
        if (n >= lineEnd) return 1f;
        return (n - lineStart) / (float) Math.max(1, lineEnd - lineStart);
    }

    private void refresh() {
        Icons.set(ivPlay, playing ? "pause" : "play", 0xF2FFFFFF);
        if (!volumeTip.isEmpty()) {
            tvState.setText(volumeTip);
            tvState.setVisibility(VISIBLE);
            return;
        }
        tvState.setVisibility(GONE);
        if (lyricMode && !lyric.isEmpty()) {
            float p = progress();
            int lit = (int) Math.floor(p * lyric.length());
            SpannableStringBuilder sb = new SpannableStringBuilder(lyric);
            for (int i = 0; i < lyric.length(); i++) {
                sb.setSpan(new ForegroundColorSpan(i < lit ? accent : 0xCCFFFFFF),
                        i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            tvMain.setText(sb);
        } else {
            String t = songName.isEmpty() ? "小灵 Pro" : songName;
            tvMain.setText(singer.isEmpty() ? t : t + " · " + singer);
        }
    }

}