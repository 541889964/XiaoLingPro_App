package com.xiaoling.pro;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 工具页：一格一格的玻璃工具卡。
 * 全部本地实现，不依赖任何第三方服务；点开就能用，不用跳浏览器。
 */
public final class ToolsPanel {

    public interface Host {
        void openParse();

        void toast(String msg);
    }

    private ToolsPanel() {
    }

    private static final String[][] TOOLS = {
            // ===== 原版工具页的格子，一项不少地搬过来 =====
            {"user", "头像制作", "选图 · 圆角边框", "存成 512 的头像"},
            {"play", "游戏中心", "2048", "滑动合并，最高分记着"},
            {"video", "视频解析", "抖音 / 快手 / B站", "贴链接，去水印存本地"},
            {"camera", "短视频", "复制链接就能解析", "和解析页共用一套内核"},
            {"tv", "电视直播", "导入 m3u 直播源", "源在你自己手上"},
            {"layers", "资讯", "36氪 · IT之家 · 少数派", "公开 RSS，不经中间"},
            {"music", "酷狗音乐", "跳到 App 找歌", "不在别人曲库里硬抠"},
            {"wave", "网易云音乐", "跳到 App 找歌", "不在别人曲库里硬抠"},
            {"album", "QQ音乐", "跳到 App 找歌", "不在别人曲库里硬抠"},
            // ===== 原版没有，但确实顺手的小工具 =====
            {"grid", "二维码", "文字 · 链接 · 名片", "离线生成，能存能分享"},
            {"list", "单位换算", "长度 重量 温度 存储", "边打边算，不用切 App"},
            {"spark", "随机抽签", "吃什么 · 谁去 · 选哪个", "转一圈停在哪就是哪"},
            {"lock", "密码生成", "12 位随机强密码", "大小写数字符号各一颗"},
            {"edit", "文本统计", "字数 · 汉字 · 行数", "粘贴就出数，不上传"},
            {"clock", "节拍器", "30 - 240 BPM", "四拍指示灯，练琴卡点"},
            {"layers", "屏幕信息", "分辨率 · DPI · 内存", "装机参数一眼看全"},
            {"user", "渐变头像", "渐变几何头像", "八个候选，能存相册"},
            {"clock", "每日一句", "一句 + 历史上的今天", "每天换一条，离线可用"},
    };

    /** 和 TOOLS 一一对应的动作名，避免新增格子后 switch 错位 */
    private static final String[] KEY = {
            "avatar", "game", "parse", "parse", "tv", "news", "kugou", "netease", "qq",
            "qr", "unit", "dice", "key", "text", "metronome", "screen", "avatarGen", "daily",
    };

    /** 每张卡一套渐变：从左上到右下，压一点亮度，白字才立得住 */
    private static final int[][] TINT = {
            {0xFF7A5AA8, 0xFF4A3568},
            {0xFF2F7D74, 0xFF1D4F49},
            {0xFF3F6296, 0xFF263D60},
            {0xFF9A5640, 0xFF66362A},
            {0xFF3D7357, 0xFF254B39},
            {0xFF55607A, 0xFF353D50},
            {0xFF96456A, 0xFF662C47},
            {0xFF53448C, 0xFF352B5C},
            {0xFF8C6B3B, 0xFF5C4626},
            {0xFF2E6E7E, 0xFF1C4954},
    };

    public static void build(final Activity a, final LinearLayout box, final Host host) {
        box.removeAllViews();
        if (a == null || box == null) return;

        // 两列：手机上再窄也看得清三行字，平板才铺三列
        int wDp = Adaptive.widthDp(a);
        int cols = wDp >= 760 ? 3 : 2;
        int gap = Icons.dp(a, 10);

        LinearLayout row = null;
        for (int i = 0; i < TOOLS.length; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = i == 0 ? 0 : gap;
                row.setLayoutParams(rlp);
                row.setBaselineAligned(false);
                box.addView(row);
            }
            final int idx = i;
            View card = card(a, idx);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.rightMargin = (i % cols == cols - 1) ? 0 : gap;
            card.setLayoutParams(lp);
            Icons.press(card);
            card.setOnClickListener(v -> open(a, KEY[idx], host));
            row.addView(card);
        }
        if (row != null) {
            int filled = TOOLS.length % cols;
            if (filled != 0) {
                for (int k = filled; k < cols; k++) {
                    View ghost = new View(a);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                            Icons.dp(a, 1), 1f);
                    lp.rightMargin = (k == cols - 1) ? 0 : gap;
                    ghost.setLayoutParams(lp);
                    row.addView(ghost);
                }
            }
        }

        TextView tip = Icons.label(a, "工具全部在本地跑，不上传任何内容", 10.5f, 0x59F7F0EB);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Icons.dp(a, 16);
        tlp.leftMargin = Icons.dp(a, 2);
        tip.setLayoutParams(tlp);
        box.addView(tip);
    }

    /** 一张彩色渐变工具卡：左边标题 + 两行说明，右边一枚大图标 */
    private static View card(Context c, int idx) {
        int[] tint = TINT[idx % TINT.length];
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMinimumHeight(Icons.dp(c, 88));
        v.setPadding(Icons.dp(c, 15), Icons.dp(c, 15), Icons.dp(c, 12), Icons.dp(c, 15));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{tint[0], tint[1]});
        bg.setCornerRadius(Icons.dp(c, 18));
        bg.setStroke(Math.max(1, Icons.dp(c, 0.8f)), 0x22FFFFFF);
        v.setBackground(bg);
        v.setClickable(true);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = Icons.label(c, TOOLS[idx][1], 14.5f, 0xFFFFFFFF);
        Icons.bold(t);
        col.addView(t);

        TextView d1 = Icons.label(c, TOOLS[idx][2], 9.8f, 0xCCFFFFFF);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l1.topMargin = Icons.dp(c, 7);
        d1.setLayoutParams(l1);
        d1.setMaxLines(1);
        col.addView(d1);

        TextView d2 = Icons.label(c, TOOLS[idx][3], 9.8f, 0x8AFFFFFF);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l2.topMargin = Icons.dp(c, 3);
        d2.setLayoutParams(l2);
        d2.setMaxLines(1);
        col.addView(d2);
        v.addView(col);

        ImageView iv = new ImageView(c);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                Icons.dp(c, 36), Icons.dp(c, 36));
        ilp.leftMargin = Icons.dp(c, 8);
        iv.setLayoutParams(ilp);
        Icons.set(iv, TOOLS[idx][0], 0xE6FFFFFF, 1.7f);
        v.addView(iv);
        return v;
    }

    private static void open(Activity a, String key, Host host) {
        switch (key) {
            case "parse":
                host.openParse();
                break;
            case "avatar":
                a.startActivity(new android.content.Intent(a, AvatarActivity.class));
                break;
            case "game":
                a.startActivity(new android.content.Intent(a, GameActivity.class));
                break;
            case "tv":
                a.startActivity(new android.content.Intent(a, TvActivity.class));
                break;
            case "news":
                a.startActivity(new android.content.Intent(a, NewsActivity.class));
                break;
            case "kugou":
                openChannel(a, "酷狗音乐");
                break;
            case "netease":
                openChannel(a, "网易云音乐");
                break;
            case "qq":
                openChannel(a, "QQ音乐");
                break;
            case "qr":
                qrDialog(a);
                break;
            case "unit":
                unitDialog(a);
                break;
            case "dice":
                diceDialog(a);
                break;
            case "key":
                passwordDialog(a);
                break;
            case "text":
                textDialog(a);
                break;
            case "metronome":
                a.startActivity(new android.content.Intent(a, MetronomeActivity.class));
                break;
            case "screen":
                screenDialog(a);
                break;
            case "daily":
                dailyDialog(a);
                break;
            default:
                avatarDialog(a);
                break;
        }
    }

    /** 三个音乐平台都不碰别人的曲库接口，只把你送进 App */
    /** 进内置音乐频道页：自己能搜能放，不是拿 Intent 甩给别的 App */
    public static void openChannel(Activity a, String name) {
        android.content.Intent i = new android.content.Intent(a, MusicChannelActivity.class);
        i.putExtra(MusicChannelActivity.EXTRA_PLATFORM, name);
        a.startActivity(i);
    }

    public static boolean openMusicApp(Activity a, String pkg, String name) {
        try {
            android.content.Intent i = a.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) {
                GlassDialog.alert(a, name + " 没装",
                        "这台机器上没找到 " + name + "，装好之后再点这里，会直接跳进去。\n\n"
                                + "不做盗链接口是有意的：曲库是人家花钱买的，抠过来只能撑一阵，"
                                + "出了事也是你的包先下架。");
                return false;
            }
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用系统浏览器打开一个链接 */
    public static void openUrl(android.content.Context c, String url) {
        if (c == null || url == null || url.isEmpty()) return;
        try {
            android.content.Intent i = new android.content.Intent(
                    android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            android.widget.Toast.makeText(c, "没有可用的浏览器",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 通用小控件 ----------------

    private static EditText input(Context c, String hint, int lines) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextColor(0xFFF7F0EB);
        e.setHintTextColor(0x59F7F0EB);
        e.setTextSize(13.5f);
        e.setBackground(null);
        e.setPadding(0, Icons.dp(c, 8), 0, Icons.dp(c, 8));
        e.setInputType(InputType.TYPE_CLASS_TEXT | (lines > 1
                ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (lines > 1) {
            e.setMinLines(lines);
            e.setGravity(Gravity.TOP | Gravity.START);
            e.setImeOptions(EditorInfo.IME_FLAG_NO_ENTER_ACTION);
        } else {
            e.setMaxLines(1);
        }
        return e;
    }

    private static void addDivider(LinearLayout box, Context c) {
        View v = new View(c);
        v.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Icons.dp(c, 0.6f)));
        lp.topMargin = Icons.dp(c, 8);
        lp.bottomMargin = Icons.dp(c, 8);
        v.setLayoutParams(lp);
        box.addView(v);
    }

    private static void copy(Context c, String s) {
        try {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("xiaoling", s));
            Haptics.done(c);
            Toast.makeText(c, "已复制", Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 二维码 ----------------

    private static void qrDialog(final Activity a) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        final EditText et = input(a, "输入文字或链接", 2);
        box.addView(et);
        addDivider(box, a);
        final ImageView preview = new ImageView(a);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(a, 190));
        preview.setLayoutParams(plp);
        box.addView(preview);
        final TextView hint = Icons.label(a, "输入内容后这里会出现二维码", 10.5f, 0x66F7F0EB);
        hint.setGravity(Gravity.CENTER);
        box.addView(hint);

        final Bitmap[] cur = new Bitmap[1];
        final Runnable refresh = () -> {
            String s = et.getText().toString().trim();
            if (s.isEmpty()) {
                preview.setImageDrawable(null);
                hint.setText("输入内容后这里会出现二维码");
                hint.setVisibility(View.VISIBLE);
                cur[0] = null;
                return;
            }
            Bitmap b = QrCode.makeCard(s, Icons.dp(a, 176), 0xFF15100E, 0xFFFFFFFF, Icons.dp(a, 10));
            cur[0] = b;
            preview.setImageBitmap(b);
            hint.setVisibility(b == null ? View.VISIBLE : View.GONE);
            if (b == null) hint.setText("内容太长，换个短链接试试");
        };
        et.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int aft) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                refresh.run();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        GlassDialog.make(a)
                .title("二维码")
                .icon("grid")
                .content(box)
                .primary("保存图片", d -> {
                    if (cur[0] == null) {
                        Toast.makeText(a, "先输入内容", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String p = SaveUtil.saveImage(a, cur[0], "qr_" + System.currentTimeMillis());
                    Toast.makeText(a, p == null ? "保存失败" : "已保存到相册", Toast.LENGTH_SHORT).show();
                    if (p != null) Haptics.done(a);
                })
                .secondary("分享", d -> {
                    if (cur[0] != null) SaveUtil.shareImage(a, cur[0], "二维码");
                })
                .tertiary("关闭", null)
                .show();
    }

    // ---------------- 单位换算 ----------------

    private static final String[][] UNITS = {
            {"长度", "米", "厘米", "千米", "英寸", "英尺"},
            {"重量", "千克", "克", "斤", "磅"},
            {"温度", "摄氏度", "华氏度", "开尔文"},
            {"存储", "MB", "GB", "KB", "TB"},
    };

    private static void unitDialog(final Activity a) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);

        final LinearLayout chips = new LinearLayout(a);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(chips);

        final EditText et = input(a, "输入数值", 1);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Icons.dp(a, 12);
        et.setLayoutParams(elp);
        box.addView(et);
        addDivider(box, a);

        final TextView out = Icons.label(a, "—", 15f, 0xFFFFC9A5);
        Icons.bold(out);
        out.setLineSpacing(Icons.dp(a, 4), 1f);
        box.addView(out);

        final int[] type = {0};
        final Runnable[] calcRef = new Runnable[1];
        final TextView[] cs = new TextView[UNITS.length];
        for (int i = 0; i < UNITS.length; i++) {
            final int k = i;
            TextView c = Icons.label(a, UNITS[i][0], 11.5f,
                    0xFFF7F0EB);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Icons.dp(a, 15));
            bg.setColor(0x14FFFFFF);
            bg.setStroke(Icons.dp(a, 0.8f), 0x33FFC9A5);
            c.setBackground(bg);
            c.setPadding(Icons.dp(a, 12), Icons.dp(a, 6), Icons.dp(a, 12), Icons.dp(a, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Icons.dp(a, 7);
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> {
                type[0] = k;
                for (int j = 0; j < cs.length; j++) {
                    boolean on = j == k;
                    cs[j].setTextColor(on ? 0xFFFFC9A5 : 0xFFF7F0EB);
                    GradientDrawable g = new GradientDrawable();
                    g.setCornerRadius(Icons.dp(a, 15));
                    g.setColor(on ? 0x2EFFC9A5 : 0x14FFFFFF);
                    g.setStroke(Icons.dp(a, 0.8f), on ? 0x88FFC9A5 : 0x33FFC9A5);
                    cs[j].setBackground(g);
                }
                if (calcRef[0] != null) calcRef[0].run();
            });
            cs[i] = c;
            chips.addView(c);
        }

        final Runnable calc = () -> {
            String s = et.getText().toString().trim();
            out.setText("—");
            if (s.isEmpty()) return;
            double v;
            try {
                v = Double.parseDouble(s);
            } catch (Exception e) {
                return;
            }
            out.setText(convert(type[0], v));
        };
        et.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int aft) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                calc.run();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        calcRef[0] = calc;
        cs[0].performClick();

        GlassDialog.make(a).title("单位换算").icon("list").content(box)
                .primary("关闭", null).show();
    }

    private static String convert(int type, double v) {
        StringBuilder b = new StringBuilder();
        switch (type) {
            case 0: {
                // 全部换成米再展开
                double m = v;
                b.append(fmt(v, "米")).append('\n');
                b.append(fmt(m * 100, "厘米")).append('\n');
                b.append(fmt(m / 1000, "千米")).append('\n');
                b.append(fmt(m / 0.0254, "英寸")).append('\n');
                b.append(fmt(m / 0.3048, "英尺"));
                break;
            }
            case 1: {
                double kg = v;
                b.append(fmt(v, "千克")).append('\n');
                b.append(fmt(kg * 1000, "克")).append('\n');
                b.append(fmt(kg * 2, "斤")).append('\n');
                b.append(fmt(kg / 0.45359237, "磅"));
                break;
            }
            case 2: {
                b.append(fmt(v, "摄氏度")).append('\n');
                b.append(fmt(v * 9 / 5 + 32, "华氏度")).append('\n');
                b.append(fmt(v + 273.15, "开尔文"));
                break;
            }
            default: {
                double mb = v;
                b.append(fmt(v, "MB")).append('\n');
                b.append(fmt(mb / 1024, "GB")).append('\n');
                b.append(fmt(mb * 1024, "KB")).append('\n');
                b.append(fmt(mb / 1024 / 1024, "TB"));
                break;
            }
        }
        return b.toString();
    }

    private static String fmt(double v, String unit) {
        String s;
        double av = Math.abs(v);
        if (av >= 1e9 || (av > 0 && av < 0.001)) {
            s = String.format(java.util.Locale.US, "%.3e", v);
        } else if (av >= 100) {
            s = String.format(java.util.Locale.US, "%.1f", v);
        } else {
            s = String.format(java.util.Locale.US, "%.3f", v);
            while (s.contains(".") && (s.endsWith("0"))) s = s.substring(0, s.length() - 1);
            if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        }
        return s + " " + unit;
    }

    // ---------------- 随机抽签 ----------------

    private static void diceDialog(final Activity a) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        final EditText et = input(a, "每行一个选项，或用逗号分隔", 4);
        et.setText("吃火锅\n吃烧烤\n点外卖");
        box.addView(et);
        addDivider(box, a);
        final TextView big = Icons.label(a, "准备好了就抽", 22f, 0xFFFFC9A5);
        Icons.bold(big);
        big.setGravity(Gravity.CENTER);
        big.setPadding(0, Icons.dp(a, 10), 0, Icons.dp(a, 10));
        box.addView(big);

        GlassDialog.make(a).title("随机抽签").icon("spark").content(box)
                .primary("抽一个", d -> {
                    List<String> items = splitItems(et.getText().toString());
                    if (items.size() < 2) {
                        big.setText("至少写两个选项");
                        return;
                    }
                    final Random r = new Random();
                    final int[] tick = {0};
                    final int total = 12;
                    final Runnable[] step = new Runnable[1];
                    step[0] = () -> {
                        if (tick[0] >= total) {
                            String win = items.get(r.nextInt(items.size()));
                            big.setText(win);
                            Haptics.done(a);
                            return;
                        }
                        big.setText(items.get(r.nextInt(items.size())));
                        tick[0]++;
                        big.postDelayed(step[0], 40L + tick[0] * 18L);
                    };
                    step[0].run();
                })
                .secondary("关闭", null).show();
    }

    private static List<String> splitItems(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String p : s.split("[\\n,，、;；]")) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    // ---------------- 密码生成 ----------------

    private static final String PW_LOWER = "abcdefghijkmnpqrstuvwxyz";
    private static final String PW_UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String PW_DIGIT = "23456789";
    private static final String PW_SYM = "!@#$%^&*-_=+?";

    private static void passwordDialog(final Activity a) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);

        final TextView pw = Icons.label(a, "", 17f, 0xFFFFC9A5);
        Icons.bold(pw);
        pw.setTextIsSelectable(true);
        pw.setLineSpacing(Icons.dp(a, 3), 1f);
        pw.setPadding(0, Icons.dp(a, 6), 0, Icons.dp(a, 10));
        box.addView(pw);

        final TextView lenLabel = Icons.label(a, "长度 16", 11f, 0x99F7F0EB);
        box.addView(lenLabel);
        final SeekBar len = new SeekBar(a);
        len.setMax(16);
        len.setProgress(12);
        box.addView(len);

        final int[] length = {16};
        final Runnable gen = () -> pw.setText(makePassword(length[0]));
        len.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                length[0] = 4 + p;
                lenLabel.setText("长度 " + length[0]);
                gen.run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        gen.run();

        GlassDialog.make(a).title("密码生成").icon("lock").content(box)
                .primary("换一个", d -> {
                    gen.run();
                    Haptics.tick(a);
                })
                .secondary("复制", d -> copy(a, pw.getText().toString()))
                .tertiary("关闭", null).show();
    }

    private static String makePassword(int len) {
        String all = PW_LOWER + PW_UPPER + PW_DIGIT + PW_SYM;
        Random r = new Random();
        StringBuilder b = new StringBuilder();
        // 先各取一颗，保证四类都有
        b.append(PW_LOWER.charAt(r.nextInt(PW_LOWER.length())));
        b.append(PW_UPPER.charAt(r.nextInt(PW_UPPER.length())));
        b.append(PW_DIGIT.charAt(r.nextInt(PW_DIGIT.length())));
        b.append(PW_SYM.charAt(r.nextInt(PW_SYM.length())));
        for (int i = 4; i < len; i++) b.append(all.charAt(r.nextInt(all.length())));
        char[] arr = b.toString().toCharArray();
        for (int i = arr.length - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            char t = arr[i];
            arr[i] = arr[j];
            arr[j] = t;
        }
        return new String(arr);
    }

    // ---------------- 文本统计 ----------------

    private static void textDialog(final Activity a) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        final EditText et = input(a, "粘贴或输入文字，实时统计", 5);
        box.addView(et);
        addDivider(box, a);
        final TextView out = Icons.label(a, "0 字", 13f, 0xFFFFC9A5);
        out.setLineSpacing(Icons.dp(a, 4), 1f);
        box.addView(out);
        et.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int aft) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                String t = s == null ? "" : s.toString();
                int chars = t.length();
                int charsNoSpace = t.replaceAll("\\s", "").length();
                int cjk = 0;
                for (int i = 0; i < t.length(); i++) {
                    char ch = t.charAt(i);
                    if (ch >= 0x4E00 && ch <= 0x9FFF) cjk++;
                }
                int words = t.trim().isEmpty() ? 0 : t.trim().split("\\s+").length;
                int lines = t.isEmpty() ? 0 : t.split("\n", -1).length;
                out.setText("字符 " + chars + "　·　不含空格 " + charsNoSpace
                        + "\n汉字 " + cjk + "　·　词 " + words + "　·　行 " + lines);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        GlassDialog.make(a).title("文本统计").icon("edit").content(box)
                .primary("复制文本", d -> copy(a, et.getText().toString()))
                .secondary("关闭", null).show();
    }

    // ---------------- 头像生成 ----------------

    private static void avatarDialog(final Activity a) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);

        final ImageView big = new ImageView(a);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Icons.dp(a, 168));
        big.setLayoutParams(blp);
        big.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(big);

        final Bitmap[] picked = new Bitmap[1];
        final int[] seed = {new Random().nextInt(9999) + 1};

        final LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = Icons.dp(a, 14);
        grid.setLayoutParams(glp);
        box.addView(grid);

        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            Bitmap b = avatarArt(seed[0], 512);
            picked[0] = b;
            big.setImageBitmap(b);
            grid.removeAllViews();
            for (int r = 0; r < 2; r++) {
                LinearLayout line = new LinearLayout(a);
                line.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                llp.topMargin = r == 0 ? 0 : Icons.dp(a, 10);
                line.setLayoutParams(llp);
                for (int k = 0; k < 4; k++) {
                    final int sd = seed[0] + r * 4 + k + 1;
                    ImageView iv = new ImageView(a);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                            Icons.dp(a, 60), 1f);
                    ilp.rightMargin = k == 3 ? 0 : Icons.dp(a, 8);
                    iv.setLayoutParams(ilp);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setImageBitmap(avatarArt(sd, 180));
                    Icons.press(iv);
                    iv.setOnClickListener(v -> {
                        seed[0] = sd;
                        picked[0] = avatarArt(sd, 512);
                        big.setImageBitmap(picked[0]);
                        Haptics.tick(a);
                    });
                    line.addView(iv);
                }
                grid.addView(line);
            }
        };
        refresh[0].run();

        GlassDialog.make(a).title("头像生成").icon("user").content(box)
                .primary("再摇一批", d -> {
                    seed[0] = new Random().nextInt(9999) + 1;
                    refresh[0].run();
                    Haptics.tick(a);
                })
                .secondary("保存到相册", d -> {
                    if (picked[0] == null) return;
                    String path = SaveUtil.saveImage(a, picked[0], "avatar_" + System.currentTimeMillis());
                    Toast.makeText(a, path == null ? "保存失败" : "已保存到相册", Toast.LENGTH_SHORT).show();
                    if (path != null) Haptics.done(a);
                })
                .tertiary("分享", d -> {
                    if (picked[0] != null) SaveUtil.shareImage(a, picked[0], "头像");
                })
                .show();
    }

    /** 程序化头像：渐变底 + 三块对称几何，同一个种子永远同一张 */
    static Bitmap avatarArt(int seed, int px) {
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Random r = new Random(seed * 7919L + 17L);

        float h1 = r.nextFloat() * 360f;
        float h2 = (h1 + 35f + r.nextFloat() * 90f) % 360f;
        int c1 = Color.HSVToColor(new float[]{h1, 0.42f, 0.96f});
        int c2 = Color.HSVToColor(new float[]{h2, 0.58f, 0.80f});
        p.setShader(new LinearGradient(0, 0, px, px, c1, c2, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, px, px, p);
        p.setShader(null);

        for (int i = 0; i < 3; i++) {
            p.setColor(i == 0 ? 0x30FFFFFF : (i == 1 ? 0x22FFFFFF : 0x16FFFFFF));
            float sz = px * (0.22f + r.nextFloat() * 0.26f);
            float x = px * (0.16f + r.nextFloat() * 0.68f);
            float y = px * (0.16f + r.nextFloat() * 0.68f);
            int type = r.nextInt(4);
            if (type == 0) {
                cv.drawCircle(x, y, sz, p);
            } else if (type == 1) {
                cv.drawRect(x - sz * 0.72f, y - sz * 0.72f, x + sz * 0.72f, y + sz * 0.72f, p);
            } else if (type == 2) {
                Path path = new Path();
                path.moveTo(x, y - sz);
                path.lineTo(x + sz, y + sz * 0.8f);
                path.lineTo(x - sz, y + sz * 0.8f);
                path.close();
                cv.drawPath(path, p);
            } else {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2f, px * 0.028f));
                cv.drawCircle(x, y, sz, p);
                p.setStyle(Paint.Style.FILL);
            }
        }

        // 中心留一枚环，缩成小图时也有辨识度
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2f, px * 0.022f));
        p.setColor(0x66FFFFFF);
        cv.drawCircle(px * 0.5f, px * 0.5f, px * 0.20f, p);
        p.setStyle(Paint.Style.FILL);
        return b;
    }

    // ---------------- 每日一句 ----------------

    private static final String[] DAILY = {
            "把事情做完，比把事情做完美更接近结果。",
            "你不需要每天都厉害，你只需要每天都来。",
            "慢一点没关系，方向对了就不算绕路。",
            "大部分焦虑，来自想得太远、做得太少。",
            "真正的自由，是能对不重要的事说不。",
            "今天能做完的事，别留给明天的自己。",
            "好听的话记不住，好听的声音能记一辈子。",
            "把喜欢的事做久一点，它就会变成你的样子。",
            "情绪来了先别做决定，等它走。",
            "别急着证明自己，先把手上这件事做好。",
            "有些答案要走着走着才出现。",
            "休息不是偷懒，是为了下一段更稳。",
            "别人跑多快跟你的终点没关系。",
            "能被替代的东西，不值得你熬夜。",
            "认真听完一首歌，也是一种休息。",
            "清醒地选择，比努力地随波逐流重要。",
            "允许自己偶尔没有状态。",
            "今天少刷十分钟，多做一件小事。",
            "所有熟练，都是重复堆出来的。",
            "不用把每段关系都留住。",
    };

    private static final String[] TODAY_IN_HISTORY = {
            "1949 年的今天，中华人民共和国中央人民政府成立。",
            "1903 年的今天，莱特兄弟完成人类首次动力飞行。",
            "1969 年的今天，人类第一次踏上月球表面。",
            "1991 年的今天，万维网向公众开放。",
            "2008 年的今天，北京奥运会开幕。",
            "1879 年的今天，爱迪生点亮第一盏实用白炽灯。",
            "1984 年的今天，第一台 Macintosh 电脑发布。",
            "1953 年的今天，DNA 双螺旋结构论文发表。",
            "1997 年的今天，深蓝战胜国际象棋世界冠军。",
            "2007 年的今天，第一代 iPhone 开始销售。",
    };

    private static void dailyDialog(final Activity a) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);

        final java.util.Calendar cal = java.util.Calendar.getInstance();
        int doy = cal.get(java.util.Calendar.DAY_OF_YEAR);
        final int[] step = {0};

        final TextView quote = Icons.label(a, "", 17f, 0xFFF7F0EB);
        Icons.bold(quote);
        quote.setLineSpacing(Icons.dp(a, 6), 1f);
        quote.setPadding(0, Icons.dp(a, 8), 0, Icons.dp(a, 8));
        box.addView(quote);

        final TextView meta = Icons.label(a, "", 10f, 0x66F7F0EB);
        box.addView(meta);

        addDivider(box, a);

        final TextView hist = Icons.label(a, "", 12f, 0xCCF7F0EB);
        hist.setLineSpacing(Icons.dp(a, 4), 1f);
        box.addView(hist);

        final Runnable show = () -> {
            int idx = (doy + step[0]) % DAILY.length;
            quote.setText(DAILY[idx]);
            meta.setText(cal.get(java.util.Calendar.MONTH) + 1 + " 月 "
                    + cal.get(java.util.Calendar.DAY_OF_MONTH) + " 日 · 第 " + (idx + 1) + " 句");
            hist.setText(TODAY_IN_HISTORY[(doy + step[0]) % TODAY_IN_HISTORY.length]);
        };
        show.run();

        GlassDialog.make(a).title("每日一句").icon("clock").content(box)
                .primary("换一句", d -> {
                    step[0]++;
                    show.run();
                    Haptics.tick(a);
                })
                .secondary("复制", d -> copy(a, quote.getText().toString()))
                .tertiary("关闭", null).show();
    }

    // ---------------- 屏幕信息 ----------------

    private static void screenDialog(Activity a) {
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        StringBuilder b = new StringBuilder();
        b.append("分辨率　").append(dm.widthPixels).append(" × ").append(dm.heightPixels).append('\n');
        b.append("可用宽高　").append(dm.widthPixels / dm.density).append(" × ")
                .append(dm.heightPixels / dm.density).append(" dp").append('\n');
        b.append("密度　").append(dm.density).append("x　·　").append(dm.densityDpi).append(" dpi\n");
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                b.append("可用内存　").append(mi.availMem / 1024 / 1024).append(" MB\n");
                b.append("总内存　").append(mi.totalMem / 1024 / 1024).append(" MB\n");
            }
        } catch (Exception ignored) {
        }
        try {
            java.io.File f = android.os.Environment.getDataDirectory();
            b.append("内部存储剩余　").append(f.getFreeSpace() / 1024 / 1024 / 1024).append(" GB");
        } catch (Exception ignored) {
        }
        GlassDialog.make(a).title("屏幕信息").icon("layers").message(b.toString())
                .primary("关闭", null).show();
    }
}