package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 工具页：版式还是原版那两列十二张卡（左上标题+两行说明、右下大图标），
 * 但材质换成小灵 Pro 自己的液态玻璃，跟首页、软件页一套手感。
 *
 * 三张音乐卡进同一个播放器，进去以后在顶部切源（酷我 / QQ / 网易云）。
 */
public final class ToolsPanel {

    public interface Host {
        void openParse();

        void toast(String msg);
    }

    private ToolsPanel() {
    }

    private static final String[] NAME = {
            "酷我音乐播放器", "QQ音乐播放器", "网易云音乐播放器",
            "影视大全", "影视解析", "短视频解析",
            "每日早报", "怀旧游戏", "Q绑查询",
            "买家福利秀", "美女视频", "头像大全"
    };

    private static final String[] DESC = {
            "会员音乐 无损音质\n免费听 免费下载",
            "会员音乐 无损音质\n免费听 免费下载",
            "会员音乐 无损音质\n免费听 免费下载",
            "电视剧电影/等\n全网高清资源",
            "解析爱奇艺\n腾讯/优酷等",
            "快手/抖音等\n短视频去水印",
            "每天60秒\n读懂世界",
            "街机、FC\nGBA、NDS等",
            "查询QQ\n绑定的手机号",
            "随机买家\n福利秀投票",
            "随机美女\n视频合集",
            "多种分类\n高质量头像下载"
    };

    private static final String[] KEY = {
            "kuwo", "qq", "netease",
            "movie", "parse", "short",
            "news", "game", "qqbind",
            "buyer", "beauty", "avatar"
    };

    /** 每张卡一个主色，只用来点右下角那团光晕，不再铺整张渐变 */
    private static final int[] ACCENT = {
            0xFFE06965, 0xFF11B14F, 0xFFDA2A13,
            0xFFB65367, 0xFF604687, 0xFF0079FE,
            0xFF97746E, 0xFF2697B5, 0xFF1A5460,
            0xFF6E76BF, 0xFF516473, 0xFF4CAF50
    };

    private static final int[] ICON = {
            R.drawable.icon_kw, R.drawable.icon_qq_music, R.drawable.icon_netease_music,
            R.drawable.icon_movie, R.drawable.icon_short, R.drawable.icon_video,
            R.drawable.icon_news, R.drawable.icon_game, R.drawable.icon_qbcx,
            R.drawable.icon_flx, R.drawable.icon_mnsp, R.drawable.icon_head
    };

    public static void build(final Activity a, final LinearLayout box, final Host host) {
        box.removeAllViews();
        box.setBackgroundColor(0x00000000);
        box.setClipToPadding(false);
        int side = Icons.dp(a, 16);
        box.setPadding(side, 0, side, 0);

        box.addView(header(a));
        box.addView(aiBanner(a));

        int gap = Icons.dp(a, 6);
        LinearLayout row = null;
        for (int i = 0; i < NAME.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i == 0) rlp.topMargin = Icons.dp(a, 4);
                row.setLayoutParams(rlp);
                box.addView(row);
            }
            final int idx = i;
            View card = card(a, idx);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = gap;
            clp.rightMargin = gap;
            clp.topMargin = gap;
            clp.bottomMargin = gap;
            card.setLayoutParams(clp);
            card.setOnClickListener(v -> {
                Haptics.tap(a);
                open(a, KEY[idx], host);
            });
            row.addView(card);
        }

        View tail = new View(a);
        tail.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(a, 96)));
        box.addView(tail);
    }

    /** 工具页顶部 AI 助手横幅入口，不占两列卡片的位置 */
    private static View aiBanner(final Activity a) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(new GlassDrawable(card, Icons.dp(a, 22)));
        card.setPadding(Icons.dp(a, 14), Icons.dp(a, 12), Icons.dp(a, 14), Icons.dp(a, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Icons.dp(a, 4);
        card.setLayoutParams(lp);
        card.setClickable(true);
        Icons.press(card);

        ImageView ic = new ImageView(a);
        ic.setImageResource(R.drawable.icon_ai);
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        card.addView(ic, new LinearLayout.LayoutParams(Icons.dp(a, 42), Icons.dp(a, 42)));

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Icons.dp(a, 12);
        col.setLayoutParams(clp);
        TextView title = Icons.label(a, "AI 助手", 16f, 0xFFF7F2ED);
        Icons.bold(title);
        col.addView(title);
        TextView sub = Icons.label(a, "会聊天、懂你，也能一句话帮你放歌", 11f, 0x99FFFFFF);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(a, 4);
        sub.setLayoutParams(slp);
        col.addView(sub);
        card.addView(col);

        TextView go = Icons.label(a, "进入 ›", 12f, 0xFFFFB387);
        card.addView(go);

        card.setOnClickListener(v -> {
            Haptics.tap(a);
            a.startActivity(new Intent(a, AiHubActivity.class));
        });
        return card;
    }

    /** 顶栏跟首页 pageHead 同款：大标题 + 小字 + 右边一颗玻璃分享钮 */
    private static View header(final Activity a) {
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(a, 4), Icons.dp(a, 4), Icons.dp(a, 4), Icons.dp(a, 10));

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = Icons.label(a, "工具", 26f, 0xFFF7F0EB);
        Icons.bold(title);
        title.setLetterSpacing(0.03f);
        col.addView(title);

        TextView sub = Icons.label(a, "你想要的工具应有尽有", 11f, 0x73F7F0EB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(a, 5);
        sub.setLayoutParams(slp);
        col.addView(sub);
        head.addView(col);

        LinearLayout share = new LinearLayout(a);
        share.setGravity(Gravity.CENTER);
        share.setBackground(new GlassDrawable(share, Icons.dp(a, 20)));
        Icons.press(share);
        ImageView iv = new ImageView(a);
        Icons.set(iv, "share", 0xCCFFF1E6);
        share.addView(iv, new LinearLayout.LayoutParams(Icons.dp(a, 20), Icons.dp(a, 20)));
        share.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT,
                        "小灵 Pro · 音乐 / 视频 / 软件库\nhttps://ddfxk.app");
                a.startActivity(Intent.createChooser(i, "分享"));
            } catch (Throwable t) {
                Toast.makeText(a, "没有能分享的应用", Toast.LENGTH_SHORT).show();
            }
        });
        head.addView(share, new LinearLayout.LayoutParams(Icons.dp(a, 40), Icons.dp(a, 40)));
        return head;
    }

    private static View card(Activity a, int i) {
        FrameLayout card = new FrameLayout(a);
        card.setBackground(new GlassDrawable(card, Icons.dp(a, 22)));
        card.setClickable(true);
        card.setMinimumHeight(Icons.dp(a, 112));

        // 右下角一团主色光晕，玻璃底下透出来，每张卡有各自的色而不吵
        View glow = new View(a);
        GradientDrawable gGlow = new GradientDrawable();
        gGlow.setShape(GradientDrawable.OVAL);
        gGlow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        gGlow.setGradientRadius(Icons.dp(a, 40));
        gGlow.setGradientCenter(0.5f, 0.5f);
        gGlow.setColors(new int[]{(ACCENT[i] & 0x00FFFFFF) | 0x55FFFFFF, 0x00000000});
        glow.setBackground(gGlow);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(
                Icons.dp(a, 86), Icons.dp(a, 86));
        glp.gravity = Gravity.END | Gravity.BOTTOM;
        glp.rightMargin = Icons.dp(a, -4);
        glp.bottomMargin = Icons.dp(a, -8);
        card.addView(glow, glp);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Icons.dp(a, 14), Icons.dp(a, 13), Icons.dp(a, 14), Icons.dp(a, 14));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        col.setLayoutParams(clp);

        TextView name = Icons.label(a, NAME[i], 15f, 0xFFF7F2ED);
        Icons.bold(name);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(name);

        TextView desc = Icons.label(a, DESC[i], 10.5f, 0x8CFFFFFF);
        desc.setLineSpacing(Icons.dp(a, 1.5f), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Icons.dp(a, 5);
        desc.setLayoutParams(dlp);
        col.addView(desc);

        card.addView(col);

        ImageView ic = new ImageView(a);
        ic.setImageResource(ICON[i]);
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                Icons.dp(a, 54), Icons.dp(a, 54));
        ilp.gravity = Gravity.END | Gravity.BOTTOM;
        ilp.rightMargin = Icons.dp(a, 4);
        ilp.bottomMargin = Icons.dp(a, 2);
        card.addView(ic, ilp);

        return card;
    }

    private static void open(Activity a, String key, Host host) {
        switch (key) {
            case "kuwo":
                openChannel(a, "酷我音乐");
                break;
            case "qq":
                openChannel(a, "QQ音乐");
                break;
            case "netease":
                openChannel(a, "网易云音乐");
                break;
            case "avatar":
                a.startActivity(new Intent(a, AvatarActivity.class));
                break;
            case "game":
                a.startActivity(new Intent(a, GameActivity.class));
                break;
            case "news":
                a.startActivity(new Intent(a, NewsActivity.class));
                break;
            case "parse":
                a.startActivity(new Intent(a, VideoParseActivity.class));
                break;
            case "short":
                host.openParse();
                break;
            case "movie":
                a.startActivity(new Intent(a, MovieActivity.class));
                break;
            case "qqbind":
                a.startActivity(new Intent(a, QqBindActivity.class));
                break;
            case "buyer":
                a.startActivity(new Intent(a, BuyerActivity.class));
                break;
            case "beauty":
                a.startActivity(new Intent(a, BeautyActivity.class));
                break;
            default:
                break;
        }
    }

    public static void openChannel(Activity a, String name) {
        Intent i = new Intent(a, MusicChannelActivity.class);
        i.putExtra(MusicChannelActivity.EXTRA_PLATFORM, name);
        a.startActivity(i);
    }

    public static void openUrl(Context c, String url) {
        if (c == null || url == null || url.isEmpty()) return;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(c, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }
}