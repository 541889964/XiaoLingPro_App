package com.xiaoling.pro;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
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
            {"video", "视频解析", "抖音 / 快手去水印"},
            {"grid", "二维码", "文字链接变二维码"},
            {"list", "单位换算", "长度重量温度存储"},
            {"spark", "随机抽签", "选择困难症救星"},
            {"lock", "密码生成", "随机强密码"},
            {"edit", "文本统计", "字数·行数·字符"},
            {"wave", "节拍器", "练琴卡点"},
            {"layers", "屏幕信息", "分辨率·DPI·内存"},
    };

    public static void build(final Activity a, final LinearLayout box, final Host host) {
        box.removeAllViews();
        if (a == null || box == null) return;

        int wDp = Adaptive.widthDp(a);
        int cols = wDp >= 900 ? 4 : (wDp >= 560 ? 3 : 2);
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
                box.addView(row);
            }
            final int idx = i;
            View card = card(a, TOOLS[i][0], TOOLS[i][1], TOOLS[i][2]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = (i % cols == cols - 1) ? 0 : gap;
            card.setLayoutParams(lp);
            Icons.press(card);
            card.setOnClickListener(v -> open(a, idx, host));
            row.addView(card);
        }
        // 最后一行没填满时补空位，别让卡片拉成一条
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

        TextView tip = Icons.label(a, "工具都在本地跑，不上传任何内容", 10.5f, 0x59F7F0EB);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Icons.dp(a, 16);
        tlp.leftMargin = Icons.dp(a, 2);
        tip.setLayoutParams(tlp);
        box.addView(tip);
    }

    private static View card(Context c, String icon, String name, String desc) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(Icons.dp(c, 12), Icons.dp(c, 16), Icons.dp(c, 12), Icons.dp(c, 15));
        v.setBackground(new GlassDrawable(v, Icons.dp(c, 20)));
        v.setClickable(true);

        ImageView iv = new ImageView(c);
        iv.setLayoutParams(new LinearLayout.LayoutParams(Icons.dp(c, 27), Icons.dp(c, 27)));
        Icons.set(iv, icon, 0xFFFFC9A5);
        v.addView(iv);

        TextView t = Icons.label(c, name, 13f, 0xFFF7F0EB);
        Icons.bold(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Icons.dp(c, 10);
        t.setLayoutParams(lp);
        v.addView(t);

        TextView d = Icons.label(c, desc, 9.5f, 0x73F7F0EB);
        d.setGravity(Gravity.CENTER);
        d.setMaxLines(2);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp.topMargin = Icons.dp(c, 4);
        d.setLayoutParams(dp);
        v.addView(d);
        return v;
    }

    private static void open(Activity a, int idx, Host host) {
        switch (idx) {
            case 0:
                host.openParse();
                break;
            case 1:
                qrDialog(a);
                break;
            case 2:
                unitDialog(a);
                break;
            case 3:
                diceDialog(a);
                break;
            case 4:
                passwordDialog(a);
                break;
            case 5:
                textDialog(a);
                break;
            case 6:
                a.startActivity(new android.content.Intent(a, MetronomeActivity.class));
                break;
            default:
                screenDialog(a);
                break;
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