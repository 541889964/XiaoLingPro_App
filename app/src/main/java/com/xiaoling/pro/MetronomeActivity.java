package com.xiaoling.pro;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 节拍器：练琴、卡点、跳绳都能用。
 * 声音用 AudioTrack 现场合成，不带任何音频资源，包体零增长。
 */
public class MetronomeActivity extends Activity {

    private static final int SR = 44100;

    private int bpm = 90;
    private boolean running = false;
    private int beatCount = 0;
    private long lastTickAt = 0L;

    private AudioTrack accent;
    private AudioTrack normal;

    private TextView tvBpm;
    private TextView tvState;
    private BeatsView beats;
    private ImageView playBtn;

    private final Handler h = new Handler(Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long now = System.currentTimeMillis();
            if (lastTickAt > 0) {
                long gap = now - lastTickAt;
                // 帧调度抖动补偿：本次提前了就把下次推后一点，别越跑越快
                if (gap < interval() - 6) {
                    h.postDelayed(this, interval() - gap);
                    lastTickAt = now;
                    play(beatCount % 4 == 0);
                    beatCount++;
                    beats.setBeat(beatCount % 4);
                    return;
                }
            }
            lastTickAt = now;
            play(beatCount % 4 == 0);
            beatCount++;
            beats.setBeat(beatCount % 4);
            h.postDelayed(this, Math.max(60L, interval()));
        }
    };

    private long interval() {
        return Math.round(60000.0 / Math.max(30, bpm));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Adaptive.edgeToEdge(this);
        buildUi();
        prepareSound();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF14100E);
        root.setPadding(Icons.dp(this, 20), Icons.dp(this, 18), Icons.dp(this, 20), Icons.dp(this, 18));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = new ImageView(this);
        Icons.set(back, "back", 0xFFF7F0EB);
        back.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(back);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Icons.dp(this, 40), Icons.dp(this, 40)));

        TextView title = Icons.label(this, "节拍器", 15f, 0xFFF7F0EB);
        Icons.bold(title);
        title.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Icons.dp(this, 8);
        title.setLayoutParams(tlp);
        top.addView(title);

        ImageView minus = new ImageView(this);
        Icons.set(minus, "minus", 0xFFF7F0EB);
        minus.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(minus);
        minus.setOnClickListener(v -> setBpm(bpm - 5));
        top.addView(minus, new LinearLayout.LayoutParams(Icons.dp(this, 38), Icons.dp(this, 38)));
        ImageView plus = new ImageView(this);
        Icons.set(plus, "plus", 0xFFF7F0EB);
        plus.setPadding(Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8), Icons.dp(this, 8));
        Icons.press(plus);
        plus.setOnClickListener(v -> setBpm(bpm + 5));
        top.addView(plus, new LinearLayout.LayoutParams(Icons.dp(this, 38), Icons.dp(this, 38)));

        root.addView(top);
        setContentView(root);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        body.setLayoutParams(blp);
        root.addView(body);

        tvBpm = Icons.label(this, String.valueOf(bpm), 74f, 0xFFFFC9A5);
        Icons.bold(tvBpm);
        tvBpm.setGravity(Gravity.CENTER);
        body.addView(tvBpm);

        tvState = Icons.label(this, "BPM · 每拍 667ms", 11.5f, 0x73F7F0EB);
        tvState.setGravity(Gravity.CENTER);
        body.addView(tvState);

        beats = new BeatsView(this);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Icons.dp(this, 26));
        elp.topMargin = Icons.dp(this, 26);
        elp.gravity = Gravity.CENTER_HORIZONTAL;
        beats.setLayoutParams(elp);
        body.addView(beats);

        playBtn = new ImageView(this);
        Icons.set(playBtn, "play", 0xFF15100E);
        playBtn.setScaleType(ImageView.ScaleType.CENTER);
        GradientCircle bg = new GradientCircle();
        playBtn.setBackground(bg);
        playBtn.setPadding(Icons.dp(this, 22), Icons.dp(this, 22), Icons.dp(this, 22), Icons.dp(this, 22));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                Icons.dp(this, 92), Icons.dp(this, 92));
        plp.topMargin = Icons.dp(this, 30);
        plp.gravity = Gravity.CENTER_HORIZONTAL;
        playBtn.setLayoutParams(plp);
        Icons.press(playBtn);
        playBtn.setOnClickListener(v -> toggle());
        body.addView(playBtn);

        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prlp.topMargin = Icons.dp(this, 26);
        presets.setLayoutParams(prlp);
        int[] preset = {60, 80, 90, 120, 140};
        for (int p : preset) {
            TextView c = Icons.label(this, String.valueOf(p), 12f, 0xFFF7F0EB);
            GradientDrawableRound g = new GradientDrawableRound(Icons.dp(this, 16), 0x14FFFFFF, 0x33FFC9A5);
            c.setBackground(g);
            c.setPadding(Icons.dp(this, 14), Icons.dp(this, 7), Icons.dp(this, 14), Icons.dp(this, 7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Icons.dp(this, 7);
            c.setLayoutParams(lp);
            c.setClickable(true);
            Icons.press(c);
            final int vv = p;
            c.setOnClickListener(v -> {
                setBpm(vv);
                Haptics.tick(this);
            });
            presets.addView(c);
        }
        body.addView(presets);
    }

    private void setBpm(int v) {
        bpm = Math.max(30, Math.min(240, v));
        tvBpm.setText(String.valueOf(bpm));
        tvState.setText("BPM · 每拍 " + interval() + "ms");
        if (running) {
            h.removeCallbacks(tick);
            lastTickAt = 0;
            h.post(tick);
        }
    }

    private void toggle() {
        running = !running;
        Haptics.click(this);
        Icons.set(playBtn, running ? "pause" : "play", 0xFF15100E);
        beats.setBeat(-1);
        if (running) {
            beatCount = 0;
            lastTickAt = 0;
            h.post(tick);
        } else {
            h.removeCallbacks(tick);
            tvState.setText("BPM · 每拍 " + interval() + "ms");
        }
    }

    private void prepareSound() {
        accent = make(1180);
        normal = make(760);
    }

    private AudioTrack make(int freq) {
        try {
            int n = (int) (SR * 0.032);
            short[] buf = new short[n];
            for (int i = 0; i < n; i++) {
                double t = i / (double) SR;
                double env = Math.exp(-t * 110);
                buf[i] = (short) (Math.sin(2 * Math.PI * freq * t) * env * 12000);
            }
            AudioTrack at = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SR)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(buf.length * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            at.write(buf, 0, buf.length);
            return at;
        } catch (Throwable t) {
            return null;
        }
    }

    private void play(boolean strong) {
        AudioTrack at = strong ? accent : normal;
        if (at == null) return;
        try {
            at.stop();
            at.reloadStaticData();
            at.play();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        running = false;
        h.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacksAndMessages(null);
        release(accent);
        release(normal);
    }

    private void release(AudioTrack at) {
        if (at == null) return;
        try {
            at.stop();
            at.release();
        } catch (Throwable ignored) {
        }
    }

    // ---------- 小绘制件 ----------

    private static final class GradientCircle extends android.graphics.drawable.Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        GradientCircle() {
            p.setShader(new android.graphics.LinearGradient(0, 0, 0, 200,
                    0xFFFFD8B8, 0xFFFF9C74, android.graphics.Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas c) {
            r.set(getBounds());
            p.setShader(new android.graphics.LinearGradient(r.left, r.top, r.right, r.bottom,
                    0xFFFFE0C6, 0xFFF58F63, android.graphics.Shader.TileMode.CLAMP));
            c.drawOval(r, p);
        }

        @Override
        public void setAlpha(int a) {
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    private static final class GradientDrawableRound extends android.graphics.drawable.Drawable {
        private final float radius;
        private final int fill;
        private final int stroke;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        GradientDrawableRound(float radius, int fill, int stroke) {
            this.radius = radius;
            this.fill = fill;
            this.stroke = stroke;
        }

        @Override
        public void draw(Canvas c) {
            RectF r = new RectF(getBounds());
            r.inset(1, 1);
            p.setStyle(Paint.Style.FILL);
            p.setColor(fill);
            c.drawRoundRect(r, radius, radius, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, radius * 0.05f));
            p.setColor(stroke);
            c.drawRoundRect(r, radius, radius, p);
        }

        @Override
        public void setAlpha(int a) {
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    /** 四拍指示灯 */
    private static final class BeatsView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int beat = -1;

        BeatsView(android.content.Context c) {
            super(c);
        }

        void setBeat(int b) {
            beat = b;
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(Icons.dp(getContext(), 4 * 18 + 3 * 10),
                    Icons.dp(getContext(), 26));
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = Icons.dp(getContext(), 5.5f);
            float gap = Icons.dp(getContext(), 18);
            float cy = getHeight() / 2f;
            float x = r + Icons.dp(getContext(), 4);
            for (int i = 0; i < 4; i++) {
                boolean on = i == beat;
                p.setColor(on ? 0xFFFFC9A5 : 0x2EFFFFFF);
                c.drawCircle(x + i * gap, cy, on ? r * 1.35f : r, p);
                if (on) {
                    p.setColor(0x33FFC9A5);
                    c.drawCircle(x + i * gap, cy, r * 2.6f, p);
                }
            }
        }
    }
}