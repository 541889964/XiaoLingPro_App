package com.xiaoling.pro;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.xmlpull.v1.XmlPullParser;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 资讯：原版工具页里的「资讯」。
 * 原版是自家后端下发的列表，那个域名现在解析不出来；改成直接读公开 RSS，
 * 不经过任何中间服务，源也可以自己加。
 */
public class NewsActivity extends Activity {

    private static final String[][] FEEDS = {
            {"cnBeta", "https://www.cnbeta.com.tw/backend.php"},
            {"IT之家", "https://www.ithome.com/rss/"},
            {"少数派", "https://sspai.com/feed"},
            {"Solidot", "https://www.solidot.org/index.rss"},
    };

    private final List<String[]> items = new ArrayList<>();
    private LinearLayout listBox;
    private FrameLayout body;
    private TextView tvState;
    private int feed = 0;
    private int loadingToken = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        buildUi();
        load(0);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF14100E);
        root.setPadding(Icons.dp(this, 16), Icons.dp(this, 14), Icons.dp(this, 16), Icons.dp(this, 10));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        TextView title = Icons.label(this, "资讯", 15f, 0xFFF7F0EB);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        title.setLayoutParams(tlp);
        top.addView(title);
        root.addView(top);
        setContentView(root);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Icons.dp(this, 12);
        chips.setLayoutParams(clp);
        for (int i = 0; i < FEEDS.length; i++) {
            final int k = i;
            TextView c = chip(FEEDS[i][0], i == feed);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Icons.dp(this, 7);
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> {
                feed = k;
                paintChips(chips);
                load(k);
            });
            chips.addView(c);
        }
        root.addView(chips);

        tvState = Icons.label(this, "", 10.5f, 0x66F7F0EB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Icons.dp(this, 10);
        tvState.setLayoutParams(slp);
        root.addView(tvState);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        glp.topMargin = Icons.dp(this, 8);
        scroll.setLayoutParams(glp);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);
        root.addView(scroll);
    }

    private TextView chip(String s, boolean on) {
        TextView t = Icons.label(this, s, 11.5f, on ? 0xFFFFC9A5 : 0xFFF7F0EB);
        t.setPadding(Icons.dp(this, 13), Icons.dp(this, 7),
                Icons.dp(this, 13), Icons.dp(this, 7));
        t.setBackground(bg(on));
        t.setClickable(true);
        Icons.press(t);
        return t;
    }

    private android.graphics.drawable.GradientDrawable bg(boolean on) {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(Icons.dp(this, 14));
        g.setColor(on ? 0x2EFFC9A5 : 0x14FFFFFF);
        g.setStroke(Icons.dp(this, 0.8f), on ? 0x88FFC9A5 : 0x22FFFFFF);
        return g;
    }

    private void paintChips(LinearLayout row) {
        for (int i = 0; i < row.getChildCount(); i++) {
            TextView t = (TextView) row.getChildAt(i);
            boolean on = i == feed;
            t.setTextColor(on ? 0xFFFFC9A5 : 0xFFF7F0EB);
            t.setBackground(bg(on));
        }
    }

    private void load(final int which) {
        final int token = ++loadingToken;
        tvState.setText("正在读取 " + FEEDS[which][0] + " …");
        listBox.removeAllViews();
        new Thread(() -> {
            final List<String[]> got = fetch(FEEDS[which][1]);
            runOnUiThread(() -> {
                if (token != loadingToken) return;
                items.clear();
                items.addAll(got);
                if (got.isEmpty()) {
                    tvState.setText("没读到内容，可能是网络或这个源暂时不可用");
                    return;
                }
                tvState.setText(FEEDS[which][0] + " · " + got.size() + " 条");
                render();
            });
        }, "news").start();
    }

    private void render() {
        listBox.removeAllViews();
        for (int i = 0; i < items.size(); i++) {
            final String[] it = items.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(Icons.dp(this, 14), Icons.dp(this, 13),
                    Icons.dp(this, 14), Icons.dp(this, 13));
            card.setBackground(new GlassDrawable(card, Icons.dp(this, 16)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Icons.dp(this, 8);
            card.setLayoutParams(lp);

            TextView t = Icons.label(this, it[0], 13f, 0xFFF7F0EB);
            Icons.bold(t);
            t.setLineSpacing(Icons.dp(this, 2), 1f);
            card.addView(t);

            if (it[2] != null && !it[2].isEmpty()) {
                TextView d = Icons.label(this, it[2], 9.5f, 0x66F7F0EB);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.topMargin = Icons.dp(this, 6);
                d.setLayoutParams(dlp);
                card.addView(d);
            }
            Icons.press(card);
            card.setOnClickListener(v -> ToolsPanel.openUrl(this, it[1]));
            listBox.addView(card);
        }
    }

    /** 极简 RSS/Atom 解析：title / link / pubDate */
    private List<String[]> fetch(String url) {
        List<String[]> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) XiaoLingPro");
            conn.setInstanceFollowRedirects(true);
            InputStream in = conn.getInputStream();
            XmlPullParser p = android.util.Xml.newPullParser();
            p.setInput(in, "UTF-8");
            String title = null, link = null, date = null;
            int event = p.getEventType();
            boolean inItem = false;
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String n = p.getName();
                    if ("item".equalsIgnoreCase(n) || "entry".equalsIgnoreCase(n)) {
                        inItem = true;
                        title = null;
                        link = null;
                        date = null;
                    } else if (inItem) {
                        if ("title".equalsIgnoreCase(n)) {
                            title = readText(p);
                        } else if ("link".equalsIgnoreCase(n)) {
                            String href = p.getAttributeValue(null, "href");
                            link = href != null ? href : readText(p);
                        } else if ("pubDate".equalsIgnoreCase(n) || "updated".equalsIgnoreCase(n)
                                || "published".equalsIgnoreCase(n)) {
                            date = readText(p);
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    if ("item".equalsIgnoreCase(p.getName()) || "entry".equalsIgnoreCase(p.getName())) {
                        inItem = false;
                        if (title != null && link != null) {
                            out.add(new String[]{clean(title), clean(link), shortDate(date)});
                        }
                        if (out.size() >= 60) break;
                    }
                }
                event = p.next();
            }
            in.close();
        } catch (Throwable t) {
            // 保持为空，交给上层提示
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    private String readText(XmlPullParser p) {
        try {
            return p.nextText();
        } catch (Throwable t) {
            return null;
        }
    }

    private String clean(String s) {
        if (s == null) return "";
        return s.replace("<![CDATA[", "").replace("]]>", "")
                .replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replaceAll("<[^>]+>", "").trim();
    }

    private String shortDate(String s) {
        if (s == null) return "";
        String t = clean(s);
        // 只留到分钟，别把整个 GMT 串怼上去
        int plus = t.indexOf('+');
        if (plus > 12) t = t.substring(0, plus).trim();
        if (t.length() > 28) t = t.substring(0, 28);
        return t;
    }
}