package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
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
 * 工具页：和蛋蛋分享库一模一样的十二张卡，配色、字号、图标全按它的来。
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

    private static final int[] C1 = {
            0xFFE06965, 0xFF11B14F, 0xFFDA2A13,
            0xFFB65367, 0xFF604687, 0xFF0079FE,
            0xFF97746E, 0xFF2697B5, 0xFF1A5460,
            0xFF6E76BF, 0xFF516473, 0xFF4CAF50
    };

    private static final int[] C2 = {
            0xFFFCB189, 0xFFF7C913, 0xFFFEF6F4,
            0xFF531852, 0xFF535F93, 0xFF01B9FF,
            0xFFB1928D, 0xFF61CBE3, 0xFF61A27A,
            0xFF3D87C6, 0xFF30384F, 0xFF4CAF50
    };

    private static final int[] ICON = {
            R.drawable.icon_kw, R.drawable.icon_qq_music, R.drawable.icon_netease_music,
            R.drawable.icon_movie, R.drawable.icon_short, R.drawable.icon_video,
            R.drawable.icon_news, R.drawable.icon_game, R.drawable.icon_qbcx,
            R.drawable.icon_flx, R.drawable.icon_mnsp, R.drawable.icon_head
    };

    public static void build(final Activity a, final LinearLayout box, final Host host) {
        box.removeAllViews();
        box.setBackgroundColor(0xFFF3F4F6);

        box.addView(header(a));

        int pad = Icons.dp(a, 10);
        LinearLayout row = null;
        for (int i = 0; i < NAME.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.leftMargin = pad;
                rlp.rightMargin = pad;
                if (i == 0) rlp.topMargin = Icons.dp(a, 12);
                row.setLayoutParams(rlp);
                box.addView(row);
            }
            final int idx = i;
            View card = card(a, idx);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = Icons.dp(a, 5);
            clp.rightMargin = Icons.dp(a, 5);
            clp.topMargin = Icons.dp(a, 5);
            clp.bottomMargin = Icons.dp(a, 5);
            card.setLayoutParams(clp);
            card.setOnClickListener(v -> {
                Haptics.tap(a);
                open(a, KEY[idx], host);
            });
            row.addView(card);
        }

        View gap = new View(a);
        gap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(a, 96)));
        box.addView(gap);
    }

    /** 绿色顶栏：工具 + 副标题 + 分享 */
    private static View header(final Activity a) {
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundColor(0xFF4CAF50);
        head.setPadding(Icons.dp(a, 20), Icons.dp(a, 22), Icons.dp(a, 16), Icons.dp(a, 12));

        LinearLayout r1 = new LinearLayout(a);
        r1.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(a);
        title.setText("工具");
        title.setTextSize(24f);
        title.setTextColor(Color.WHITE);
        title.getPaint().setFakeBoldText(true);
        r1.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView share = new ImageView(a);
        share.setImageResource(R.drawable.ic_share);
        share.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        share.setPadding(Icons.dp(a, 10), Icons.dp(a, 10), Icons.dp(a, 10), Icons.dp(a, 10));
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
        r1.addView(share, new LinearLayout.LayoutParams(Icons.dp(a, 42), Icons.dp(a, 42)));
        head.addView(r1);

        TextView sub = new TextView(a);
        sub.setText("你想要的工具应有尽有");
        sub.setTextSize(12f);
        sub.setTextColor(0xE6FFFFFF);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(a, 1);
        sub.setLayoutParams(slp);
        head.addView(sub);
        return head;
    }

    private static View card(Activity a, int i) {
        FrameLayout card = new FrameLayout(a);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{C1[i], C2[i]});
        bg.setCornerRadius(Icons.dp(a, 12));
        card.setBackground(bg);
        card.setClipToOutline(true);
        card.setClickable(true);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Icons.dp(a, 12), Icons.dp(a, 12), Icons.dp(a, 12), Icons.dp(a, 12));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        col.setLayoutParams(clp);

        TextView name = new TextView(a);
        name.setText(NAME[i]);
        name.setTextSize(16f);
        name.setTextColor(Color.WHITE);
        name.getPaint().setFakeBoldText(true);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(name);

        TextView desc = new TextView(a);
        desc.setText(DESC[i]);
        desc.setTextSize(10f);
        desc.setTextColor(Color.WHITE);
        desc.getPaint().setFakeBoldText(true);
        desc.setLineSpacing(Icons.dp(a, 1), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Icons.dp(a, 4);
        desc.setLayoutParams(dlp);
        col.addView(desc);

        card.addView(col);

        ImageView ic = new ImageView(a);
        ic.setImageResource(ICON[i]);
        ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ic.setAdjustViewBounds(true);
        ic.setTranslationY(Icons.dp(a, 8));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                Icons.dp(a, 58), Icons.dp(a, 56));
        ilp.gravity = Gravity.END | Gravity.BOTTOM;
        ilp.rightMargin = Icons.dp(a, 6);
        card.addView(ic, ilp);

        card.setMinimumHeight(Icons.dp(a, 96));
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
