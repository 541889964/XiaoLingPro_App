package com.xiaoling.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.Iterator;

/**
 * Q绑查询：照原版 activity_qq_binding——大标题 + 副标题 + 「请输入QQ号」+ 查询按钮 + 结果区。
 * 查询走公开的号码信息接口，接口自己停了就把它返回的原因原样显示出来。
 */
public class QqBindActivity extends Activity {

    private static final String API = "https://cn.apihz.cn/api/other/qq.php?id=88888888&key=88888888&qq=";

    private static final int BG = 0xFFF3F4F6;
    private static final int TEXT = 0xFF111111;
    private static final int GREEN = 0xFF4CAF50;
    private static final int SUB = 0xFF757575;

    private EditText input;
    private TextView result;
    private TextView copy;
    private LinearLayout card;
    private TextView go;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        Src.lightBar(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Icons.dp(this, 12), Src.statusBar(this) + Icons.dp(this, 6), Icons.dp(this, 12), 0);

        ImageView back = new ImageView(this);
        Icons.set(back, "back", TEXT);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = Icons.label(this, "Q绑查询", 24f, TEXT);
        Icons.bold(title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 6);
        head.addView(title, tlp);
        root.addView(head);

        TextView sub = Icons.label(this, "查询 QQ 绑定的手机号", 12f, SUB);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = Icons.dp(this, 58);
        slp.topMargin = Icons.dp(this, 2);
        root.addView(sub, slp);

        // ── 输入 + 查询 ──
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Icons.dp(this, 20), Icons.dp(this, 18), Icons.dp(this, 20), Icons.dp(this, 6));

        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(0xFFFFFFFF);
        boxBg.setCornerRadius(Icons.dp(this, 20));
        boxBg.setStroke(Icons.dp(this, 1), 0xFFE3E3E3);

        input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(14f);
        input.setTextColor(TEXT);
        input.setHintTextColor(0xFF9E9E9E);
        input.setHint("请输入QQ号");
        input.setBackground(boxBg);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setPadding(Icons.dp(this, 16), 0, Icons.dp(this, 14), 0);
        row.addView(input, new LinearLayout.LayoutParams(0, Icons.dp(this, 44), 1f));

        go = Icons.label(this, "查询", 14f, 0xFFFFFFFF);
        go.setGravity(Gravity.CENTER);
        GradientDrawable goBg = new GradientDrawable();
        goBg.setColor(GREEN);
        goBg.setCornerRadius(Icons.dp(this, 20));
        go.setBackground(goBg);
        Icons.bold(go);
        Icons.press(go);
        go.setOnClickListener(v -> query());
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(Icons.dp(this, 72), Icons.dp(this, 44));
        glp.leftMargin = Icons.dp(this, 10);
        row.addView(go, glp);
        root.addView(row);

        // ── 结果 ──
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.setMargins(Icons.dp(this, 20), Icons.dp(this, 10), Icons.dp(this, 20), Icons.dp(this, 20));
        root.addView(sc, scLp);

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFFFFFFFF);
        cardBg.setCornerRadius(Icons.dp(this, 16));
        card.setBackground(cardBg);
        card.setPadding(Icons.dp(this, 18), Icons.dp(this, 18), Icons.dp(this, 18), Icons.dp(this, 18));
        sc.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        result = Icons.label(this, "输入 QQ 号，点查询。", 14f, SUB);
        result.setLineSpacing(Icons.dp(this, 6), 1f);
        card.addView(result);

        copy = Icons.label(this, "复制结果", 13f, GREEN);
        copy.setGravity(Gravity.CENTER);
        GradientDrawable cBg = new GradientDrawable();
        cBg.setColor(0xFFFFFFFF);
        cBg.setStroke(Icons.dp(this, 1), 0x664CAF50);
        cBg.setCornerRadius(Icons.dp(this, 18));
        copy.setBackground(cBg);
        Icons.bold(copy);
        Icons.press(copy);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("结果", result.getText().toString()));
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                Icons.dp(this, 108), Icons.dp(this, 36));
        clp.topMargin = Icons.dp(this, 16);
        copy.setVisibility(View.GONE);
        card.addView(copy, clp);

        setContentView(root);
    }

    private void query() {
        final String qq = input.getText().toString().trim();
        if (TextUtils.isEmpty(qq)) {
            Toast.makeText(this, "先输 QQ 号", Toast.LENGTH_SHORT).show();
            return;
        }
        if (qq.length() < 5 || qq.length() > 12) {
            Toast.makeText(this, "QQ 号是 5 到 12 位数字", Toast.LENGTH_SHORT).show();
            return;
        }
        Haptics.tap(this);
        input.clearFocus();
        go.setText("查…");
        result.setTextColor(SUB);
        result.setText("正在查…");
        copy.setVisibility(View.GONE);

        Src.get(API + qq, new Src.Cb() {
            @Override
            public void ok(String s) {
                go.setText("查询");
                try {
                    JSONObject o = new JSONObject(s);
                    int code = o.optInt("code", 0);
                    if (code != 200) {
                        String msg = o.optString("text", o.optString("msg", "接口没给数据"));
                        result.setTextColor(0xFFC62828);
                        result.setText("接口回：" + msg);
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    Iterator<String> it = o.keys();
                    int n = 0;
                    while (it.hasNext()) {
                        String k = it.next();
                        if ("code".equals(k) || "msg".equals(k) || "s".equals(k)
                                || "max".equals(k) || "now".equals(k)) continue;
                        String v = o.optString(k);
                        if (TextUtils.isEmpty(v) || "null".equals(v)) continue;
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(label(k)).append("：").append(v);
                        n++;
                    }
                    if (n == 0) {
                        result.setTextColor(SUB);
                        result.setText("接口没返回可读的字段。");
                    } else {
                        result.setTextColor(TEXT);
                        result.setText(sb.toString());
                        copy.setVisibility(View.VISIBLE);
                    }
                } catch (Exception e) {
                    result.setTextColor(0xFFC62828);
                    result.setText("回的不是 JSON：" + s);
                }
            }

            @Override
            public void fail(String m) {
                go.setText("查询");
                result.setTextColor(0xFFC62828);
                result.setText("请求失败：" + m);
            }
        });
    }

    private static String label(String k) {
        switch (k) {
            case "qq":
                return "QQ";
            case "phone":
            case "mobile":
                return "绑定手机";
            case "name":
            case "nickname":
                return "昵称";
            case "province":
                return "省份";
            case "city":
                return "城市";
            case "area":
                return "地区";
            case "headimg":
            case "img":
                return "头像";
            default:
                return k;
        }
    }
}
