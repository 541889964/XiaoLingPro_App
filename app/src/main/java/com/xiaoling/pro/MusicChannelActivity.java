package com.xiaoling.pro;

import android.app.Activity;
import android.content.Intent;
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

import java.util.ArrayList;
import java.util.List;

/**
 * 音乐频道页：从工具页的「酷狗 / 网易云 / QQ音乐」进来。
 *
 * 不是拿 Intent 跳去别的 App —— 这里自己就是一个能搜、能挑、能放的页面：
 * 顶上搜索，下面一排快捷标签（热歌 / 新歌 / 粤语 …），点任一首直接把这一批设成播放队列，
 * 从你点的那首开始，接着进播放页。
 */
public class MusicChannelActivity extends Activity {

    public static final String EXTRA_PLATFORM = "platform";

    private static final String[][] QUICK = {
            {"热歌", "热歌榜"},
            {"新歌", "新歌"},
            {"华语", "华语流行"},
            {"粤语", "粤语经典"},
            {"民谣", "民谣"},
            {"电子", "电子"},
            {"说唱", "说唱"},
            {"古风", "古风"},
    };

    private String platform = "音乐";
    private String source = MusicSource.KUWO;
    private final java.util.List<TextView> sourceViews = new java.util.ArrayList<>();
    private LinearLayout listBox;
    private ScrollView scroll;
    private TextView hint;
    private EditText search;
    private final List<String[]> shown = new ArrayList<>();
    private String query = "热歌榜";
    private int seq = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        platform = getIntent() == null ? "音乐"
                : getIntent().getStringExtra(EXTRA_PLATFORM);
        if (platform == null || platform.isEmpty()) platform = "音乐";
        if (platform.startsWith("QQ")) source = MusicSource.QQ;
        else if (platform.startsWith("网易")) source = MusicSource.NETEASE;
        else if ("音乐".equals(platform)) source = MusicSource.pref(this);   // 从首页进来：跟着首页选的音源
        else source = MusicSource.KUWO;
        MusicSource.setPref(this, source);
        buildUi();
        load("热歌榜");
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

        TextView title = Icons.label(this, "音乐", 14f, 0xFFF7F0EB);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        title.setLayoutParams(tlp);
        top.addView(title);

        TextView mine = Icons.label(this, "我的歌单", 11.5f, 0xFFFFC9A5);
        mine.setPadding(Icons.dp(this, 12), Icons.dp(this, 7), Icons.dp(this, 12), Icons.dp(this, 7));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Icons.dp(this, 14));
        g.setColor(0x2EFFC9A5);
        g.setStroke(Icons.dp(this, 0.8f), 0x88FFC9A5);
        mine.setBackground(g);
        mine.setClickable(true);
        Icons.press(mine);
        mine.setOnClickListener(v -> {
            startActivity(new Intent(this, MusicPlayerActivity.class));
        });
        top.addView(mine);
        root.addView(top);

        search = new EditText(this);
        search.setHint("搜歌名 / 歌手");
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
                String q = s == null ? "" : s.toString().trim();
                if (q.length() >= 1 && !q.equals(query)) load(q);
            }
        });
        root.addView(search);

        // 音源：三个都能点，切了立刻按新源重排
        LinearLayout srcRow = new LinearLayout(this);
        srcRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srcLp.topMargin = Icons.dp(this, 10);
        srcRow.setLayoutParams(srcLp);
        TextView srcTip = Icons.label(this, "音源", 10.5f, 0x73F7F0EB);
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipLp.rightMargin = Icons.dp(this, 8);
        srcRow.addView(srcTip, tipLp);
        sourceViews.clear();
        for (final String s : MusicSource.ALL) {
            TextView c = Icons.label(this, s, 11.5f, 0x99F7F0EB);
            c.setPadding(Icons.dp(this, 13), Icons.dp(this, 6),
                    Icons.dp(this, 13), Icons.dp(this, 6));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Icons.dp(this, 7);
            c.setLayoutParams(clp);
            c.setClickable(true);
            Icons.press(c);
            c.setOnClickListener(v -> {
                if (s.equals(source)) return;
                source = s;
                paintSources();
                Haptics.tap(this);
                load(query);
            });
            sourceViews.add(c);
            srcRow.addView(c);
        }
        root.addView(srcRow);
        paintSources();

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Icons.dp(this, 10);
        hs.setLayoutParams(hlp);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] q : QUICK) {
            final String kw = q[1];
            TextView c = Icons.label(this, q[0], 11f,
                    kw.equals(query) ? 0xFF1A1412 : 0xCCF7F0EB);
            c.setPadding(Icons.dp(this, 13), Icons.dp(this, 7),
                    Icons.dp(this, 13), Icons.dp(this, 7));
            GradientDrawable cg = new GradientDrawable();
            cg.setCornerRadius(Icons.dp(this, 15));
            if (kw.equals(query)) {
                cg.setColor(0xFFFFC9A5);
            } else {
                cg.setColor(0x1FFFFFFF);
                cg.setStroke(Icons.dp(this, 0.7f), 0x33FFFFFF);
            }
            c.setBackground(cg);
            c.setClickable(true);
            Icons.press(c);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Icons.dp(this, 8);
            c.setLayoutParams(clp);
            c.setOnClickListener(v -> {
                if (search != null) search.setText("");
                load(kw);
            });
            chips.addView(c);
        }
        hs.addView(chips);
        root.addView(hs);

        hint = Icons.label(this, "正在找歌…", 11.5f, 0x73F7F0EB);
        hint.setPadding(Icons.dp(this, 4), Icons.dp(this, 14), 0, Icons.dp(this, 6));
        root.addView(hint);

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, 0, 0, Icons.dp(this, 20));
        scroll.addView(listBox);
        root.addView(scroll);

        setContentView(root);
    }

    private void paintSources() {
        for (TextView c : sourceViews) {
            boolean on = c.getText().toString().equals(source);
            c.setTextColor(on ? 0xFF1A1412 : 0x99F7F0EB);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Icons.dp(this, 14));
            if (on) {
                g.setColor(0xFFFFC9A5);
            } else {
                g.setColor(0x14FFFFFF);
                g.setStroke(Icons.dp(this, 0.8f), 0x33F7F0EB);
            }
            c.setBackground(g);
            c.getPaint().setFakeBoldText(on);
        }
    }

    private void load(String kw) {
        query = kw;
        final int my = ++seq;
        if (hint != null) {
            hint.setText("正在从「" + source + "」找「" + kw + "」…");
            hint.setVisibility(View.VISIBLE);
        }
        if (listBox != null) listBox.removeAllViews();
        new Thread(() -> {
            List<String[]> got = new ArrayList<>();
            String err = "";
            try {
                got = MusicSource.search(source, kw);
            } catch (Throwable t) {
                err = t.getClass().getSimpleName();
            }
            final List<String[]> res = got;
            final String e = err;
            runOnUiThread(() -> {
                if (my != seq || isFinishing()) return;
                shown.clear();
                shown.addAll(res);
                if (!res.isEmpty()) {
                    hint.setVisibility(View.GONE);
                } else {
                    hint.setVisibility(View.VISIBLE);
                    hint.setText(e.isEmpty() ? "没搜到，换个词试试" : "拿不到歌单（" + e + "），检查网络");
                }
                render();
            });
        }).start();
    }

    private void render() {
        if (listBox == null) return;
        listBox.removeAllViews();
        for (int i = 0; i < shown.size(); i++) {
            final String[] s = shown.get(i);
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Icons.dp(this, 12), Icons.dp(this, 9),
                    Icons.dp(this, 12), Icons.dp(this, 9));
            r.setBackground(new GlassDrawable(r, Icons.dp(this, 16)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Icons.dp(this, 7);
            r.setLayoutParams(lp);

            TextView idx = Icons.label(this, String.valueOf(i + 1), 10.5f,
                    i < 3 ? 0xFFFFC9A5 : 0x66F7F0EB);
            idx.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(this, 24), ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.rightMargin = Icons.dp(this, 8);
            idx.setLayoutParams(ilp);
            r.addView(idx);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView n = Icons.label(this, s[1], 12.5f, 0xFFF7F0EB);
            n.setMaxLines(1);
            n.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(n);
            TextView a = Icons.label(this, s[2] == null ? "" : s[2], 9.5f, 0x73F7F0EB);
            a.setMaxLines(1);
            a.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(a);
            r.addView(col);

            ImageView play = new ImageView(this);
            Icons.set(play, "play", 0x8CF7F0EB);
            r.addView(play, new LinearLayout.LayoutParams(
                    Icons.dp(this, 16), Icons.dp(this, 16)));

            final int at = i;
            Icons.press(r);
            r.setOnClickListener(v -> playFrom(at));
            listBox.addView(r);
        }
    }

    /** 从点的这首开始放：把队列转一下，让点的那首排到 0 */
    private void playFrom(int at) {
        if (shown.isEmpty() || at < 0 || at >= shown.size()) return;
        List<String[]> q = new ArrayList<>();
        for (int i = at; i < shown.size(); i++) q.add(shown.get(i));
        for (int i = 0; i < at; i++) q.add(shown.get(i));
        DailyRecommend.play(this, q);
        startActivity(new Intent(this, MusicPlayerActivity.class));
    }
}
