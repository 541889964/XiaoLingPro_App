package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Random;

/**
 * 游戏中心里的第一个：2048。
 * 原版的游戏页是一个网页游戏集合，聚合站不掌握在自己手里就没法保证能打开；
 * 这里做成本地真能玩的，滑动手感和配色都按小灵那套暖金走。
 */
public class GameActivity extends Activity {

    private Board board;
    private TextView tvScore, tvBest;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        buildUi();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF14100E);
        root.setPadding(Icons.dp(this, 18), Icons.dp(this, 18), Icons.dp(this, 18), Icons.dp(this, 18));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = Icons.label(this, "2048", 17f, 0xFFF7F0EB);
        Icons.bold(title);
        title.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        title.setLayoutParams(tlp);
        top.addView(title);

        ImageView restart = new ImageView(this);
        Icons.set(restart, "loop", 0xFFF7F0EB);
        restart.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(restart);
        restart.setOnClickListener(v -> board.reset());
        top.addView(restart, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));
        root.addView(top);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Icons.dp(this, 14);
        bar.setLayoutParams(blp);
        tvScore = scoreBox(bar, "得分", "0");
        tvBest = scoreBox(bar, "最高", String.valueOf(best()));
        root.addView(bar);

        board = new Board(this);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        glp.topMargin = Icons.dp(this, 14);
        board.setLayoutParams(glp);
        board.onScore = s -> {
            tvScore.setText(String.valueOf(s));
            if (s > best()) {
                saveBest(s);
                tvBest.setText(String.valueOf(s));
            }
        };
        root.addView(board);

        TextView tip = Icons.label(this, "上下左右滑动，一样的数字碰在一起就合",
                10.5f, 0x59F7F0EB);
        tip.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        t2.topMargin = Icons.dp(this, 12);
        tip.setLayoutParams(t2);
        root.addView(tip);

        setContentView(root);
    }

    private TextView scoreBox(LinearLayout parent, String label, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Icons.dp(this, 14), Icons.dp(this, 10),
                Icons.dp(this, 14), Icons.dp(this, 10));
        box.setBackground(new GlassDrawable(box, Icons.dp(this, 16)));
        TextView l = Icons.label(this, label, 9.5f, 0x73F7F0EB);
        l.setGravity(Gravity.CENTER);
        box.addView(l);
        TextView v = Icons.label(this, value, 18f, 0xFFFFC9A5);
        Icons.bold(v);
        v.setGravity(Gravity.CENTER);
        box.addView(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = Icons.dp(this, 10);
        parent.addView(box, lp);
        return v;
    }

    private int best() {
        SharedPreferences sp = getSharedPreferences("game2048", MODE_PRIVATE);
        return sp.getInt("best", 0);
    }

    private void saveBest(int v) {
        getSharedPreferences("game2048", MODE_PRIVATE).edit().putInt("best", v).apply();
    }

    /** 4×4 棋盘，纯自绘 */
    private static final class Board extends View {

        interface OnScore {
            void score(int v);
        }

        private static final int N = 4;
        private final int[][] cell = new int[N][N];
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Random rnd = new Random();
        private final float[] down = new float[2];
        private boolean moved = false;
        private int score = 0;
        private float appear = 0f;
        private final Handler h = new Handler(Looper.getMainLooper());
        OnScore onScore;

        Board(Context c) {
            super(c);
            tp.setTextAlign(Paint.Align.CENTER);
            setBackgroundColor(0x00000000);
            reset();
        }

        void reset() {
            for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) cell[y][x] = 0;
            score = 0;
            if (onScore != null) onScore.score(0);
            add();
            add();
            appear = 0f;
            animateIn();
            invalidate();
        }

        private void animateIn() {
            appear = 0f;
            final long t0 = System.currentTimeMillis();
            h.removeCallbacksAndMessages(null);
            h.post(new Runnable() {
                @Override
                public void run() {
                    float t = (System.currentTimeMillis() - t0) / 160f;
                    appear = Math.min(1f, t);
                    invalidate();
                    if (appear < 1f) h.postDelayed(this, 16);
                }
            });
        }

        private void add() {
            int empty = 0;
            for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) if (cell[y][x] == 0) empty++;
            if (empty == 0) return;
            int at = rnd.nextInt(empty);
            for (int y = 0; y < N; y++) {
                for (int x = 0; x < N; x++) {
                    if (cell[y][x] != 0) continue;
                    if (at-- == 0) {
                        cell[y][x] = rnd.nextInt(10) == 0 ? 4 : 2;
                        return;
                    }
                }
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth();
            int hh = getHeight();
            int side = Math.min(w, hh);
            float pad = side * 0.025f;
            float gap = side * 0.022f;
            float cs = (side - pad * 2 - gap * 3) / 4f;
            float ox = (w - side) / 2f + pad;

            // 底板
            r.set(ox - pad, pad + (hh - side) / 2f, ox + side - pad, pad + (hh - side) / 2f + side);
            p.setColor(0x1FFFFFFF);
            c.drawRoundRect(r, side * 0.05f, side * 0.05f, p);

            for (int y = 0; y < N; y++) {
                for (int x = 0; x < N; x++) {
                    float left = ox + x * (cs + gap);
                    float top = pad + (hh - side) / 2f + y * (cs + gap);
                    r.set(left, top, left + cs, top + cs);
                    p.setColor(0x14FFFFFF);
                    c.drawRoundRect(r, cs * 0.16f, cs * 0.16f, p);
                    int v = cell[y][x];
                    if (v == 0) continue;
                    p.setColor(bgOf(v));
                    c.drawRoundRect(r, cs * 0.16f, cs * 0.16f, p);
                    tp.setColor(v <= 4 ? 0xFF3A2A22 : 0xFFFFFFFF);
                    tp.setTextSize(cs * (v >= 1000 ? 0.30f : v >= 100 ? 0.36f : 0.42f));
                    tp.setFakeBoldText(true);
                    tp.setShader(null);
                    float cy = r.centerY() - (tp.descent() + tp.ascent()) / 2f;
                    c.drawText(String.valueOf(v), r.centerX(), cy, tp);
                }
            }
        }

        private int bgOf(int v) {
            switch (v) {
                case 2: return 0xFFEFE3D8;
                case 4: return 0xFFEBD7BD;
                case 8: return 0xFFF2B179;
                case 16: return 0xFFF59A5C;
                case 32: return 0xFFF57C5F;
                case 64: return 0xFFF45E3C;
                case 128: return 0xFFEDCF72;
                case 256: return 0xFFEDCC61;
                case 512: return 0xFFEDC850;
                case 1024: return 0xFFEDC53F;
                case 2048: return 0xFFEDC22E;
                default: return 0xFFEF6C4D;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getX();
                    down[1] = e.getY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (moved) return true;
                    float dx = e.getX() - down[0];
                    float dy = e.getY() - down[1];
                    if (Math.abs(dx) < Icons.dp(getContext(), 24)
                            && Math.abs(dy) < Icons.dp(getContext(), 24)) return true;
                    boolean ok;
                    if (Math.abs(dx) > Math.abs(dy)) ok = slide(dx > 0 ? 3 : 2);
                    else ok = slide(dy > 0 ? 1 : 0);
                    if (ok) {
                        add();
                        animateIn();
                        Haptics.tick(getContext());
                        if (onScore != null) onScore.score(score);
                    }
                    invalidate();
                    return true;
            }
            return super.onTouchEvent(e);
        }

        /** dir: 0 上 1 下 2 左 3 右 */
        private boolean slide(int dir) {
            boolean changed = false;
            int[] line = new int[N];
            int[] out = new int[N];
            for (int i = 0; i < N; i++) {
                for (int j = 0; j < N; j++) {
                    int x, y;
                    if (dir == 2 || dir == 3) {
                        y = i;
                        x = dir == 2 ? j : N - 1 - j;
                    } else {
                        x = i;
                        y = dir == 0 ? j : N - 1 - j;
                    }
                    line[j] = cell[y][x];
                }
                int n = 0;
                for (int j = 0; j < N; j++) {
                    if (line[j] == 0) continue;
                    if (n > 0 && out[n - 1] == line[j]) {
                        out[n - 1] *= 2;
                        score += out[n - 1];
                        n--;
                    } else {
                        out[n++] = line[j];
                    }
                }
                for (int j = n; j < N; j++) out[j] = 0;
                for (int j = 0; j < N; j++) {
                    int x, y;
                    if (dir == 2 || dir == 3) {
                        y = i;
                        x = dir == 2 ? j : N - 1 - j;
                    } else {
                        x = i;
                        y = dir == 0 ? j : N - 1 - j;
                    }
                    if (cell[y][x] != out[j]) {
                        cell[y][x] = out[j];
                        changed = true;
                    }
                }
            }
            return changed;
        }
    }
}