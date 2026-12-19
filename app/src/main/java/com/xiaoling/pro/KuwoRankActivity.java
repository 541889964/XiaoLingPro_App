package com.xiaoling.pro;

import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** 酷我排行榜频道：官方全部分类（官方 / 特色 / 场景 / 语言 / 全球）与全部榜单。 */
public class KuwoRankActivity extends KuwoBaseActivity {

    private LinearLayout content;
    private TextView tvEmpty, tvSub;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_rank);
        attachBackdrop();

        content = findViewById(R.id.rankContent);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvSub = findViewById(R.id.tvSub);
        findViewById(R.id.btnBack).setOnClickListener(v -> {
            Haptics.tap(this);
            finish();
        });
        tvEmpty.setOnClickListener(v -> {
            if (!dead) recreate();
        });
        load();
    }

    private void load() {
        bg(() -> {
            List<KuwoApi.RankGroup> groups = KuwoApi.getBangMenu();
            if (dead) return;
            int count = 0;
            if (groups != null) {
                for (KuwoApi.RankGroup g : groups) {
                    if (g != null && g.items != null) count += g.items.size();
                }
            }
            final int totalRanks = count;
            ui(() -> render(groups, totalRanks));
        });
    }

    private void render(List<KuwoApi.RankGroup> groups, int totalRanks) {
        content.removeAllViews();
        if (groups == null || groups.isEmpty() || totalRanks == 0) {
            tvEmpty.setText("没拉到酷我排行榜，检查网络后点这里重试");
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        tvSub.setText("酷我官方 · 全部 " + totalRanks + " 个榜单");
        for (KuwoApi.RankGroup g : groups) {
            if (g == null || g.items == null || g.items.isEmpty()) continue;
            TextView head = new TextView(this);
            head.setText(g.name + " · " + g.items.size() + " 个榜");
            head.setTextColor(KuwoUi.CYAN);
            head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            head.setIncludeFontPadding(false);
            head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = KuwoUi.dp(this, 16);
            hlp.bottomMargin = KuwoUi.dp(this, 8);
            content.addView(head, hlp);

            for (int i = 0; i < g.items.size(); i++) {
                final KuwoApi.Rank r = g.items.get(i);
                content.addView(rankRow(r, i));
            }
        }
    }

    private View rankRow(final KuwoApi.Rank r, int index) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(KuwoUi.dp(this, 10), KuwoUi.dp(this, 9), KuwoUi.dp(this, 10), KuwoUi.dp(this, 9));
        Glass.apply(row, 16);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = KuwoUi.dp(this, 8);
        row.setLayoutParams(rlp);

        ImageView cover = new ImageView(this);
        int side = KuwoUi.dp(this, 52);
        cover.setLayoutParams(new LinearLayout.LayoutParams(side, side));
        KuwoUi.cover(cover, r.pic, 12);
        row.addView(cover);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = KuwoUi.dp(this, 11);
        texts.setLayoutParams(tlp);

        TextView name = new TextView(this);
        name.setText(r.name);
        name.setTextColor(KuwoUi.TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setIncludeFontPadding(false);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        texts.addView(name);

        TextView sub = new TextView(this);
        String desc = r.pub != null && !r.pub.isEmpty() ? r.pub : r.intro;
        sub.setText(desc == null ? "" : desc);
        sub.setTextColor(KuwoUi.DIM);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sub.setIncludeFontPadding(false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = KuwoUi.dp(this, 5);
        texts.addView(sub, slp);
        row.addView(texts);

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextColor(KuwoUi.DIM);
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        arrow.setIncludeFontPadding(false);
        arrow.setPadding(KuwoUi.dp(this, 6), 0, 0, 0);
        row.addView(arrow);

        row.setClickable(true);
        row.setOnClickListener(v -> {
            Haptics.tap(this);
            startActivity(KuwoSongListActivity.intent(KuwoRankActivity.this, "rank", r.sourceid, r.name));
        });
        return row;
    }
}