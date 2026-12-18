package com.xiaoling.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.Random;

/**
 * 小灵桌宠「大肥鱼」。
 *
 * 形象直接使用社区开源桌宠「大肥鱼桌宠」官方安装包里的原版高清立绘与官方姿态图（hcxy.party，
 * 原型「溟月」@上善无形，DeepSeek 版设计 @ZipZipPipe，CC BY-NC-SA 4.0 非官方二创）。
 * 不再把低清图放大糊化，原图 501×524 裁掉透明留白后按原分辨率解码，叠加官方姿态与动作：
 * - 待机：呼吸、浮动、轻摇摆，偶尔自己蹦一下、冒爱心/音符；
 * - 被拖动：整只被拎起来，按甩动速度倾斜、拉长，拖出速度残影，还会说话「飞咯～ / 放我下来嘛」；
 * - 放下：先压扁再Q弹回弹，落地扬起小灰尘；甩得太猛会转圈圈冒金星；
 * - 聆听：外扩声波、身体前倾、底下跟着麦克风音量跳动的音柱；
 * - 思考：头顶吐泡泡；朗读：两侧声波张开、身体跟着语气轻轻弹跳。
 */
public class AiPetView extends View {

    private Bitmap art;
    private Bitmap poseDrag, poseListen, poseThink, poseWave, poseHappy, poseHeart, poseSulk, poseBlink;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path fxPath = new Path();
    private final RectF dst = new RectF();
    private final RectF shadow = new RectF();
    private final RectF oval = new RectF();

    private boolean animated = true;
    /** 是否允许待机呼吸/摇摆等常驻动画：切到游戏等别的 App 时会关掉，桌宠保持静态，进程几乎不占 CPU。 */
    private boolean idleAllowed = true;
    private boolean framePosted = false;
    /** 交互动画保持 60fps 顺滑；待机呼吸/摇摆 30fps 足够，原先后台 60fps 不停重绘是大头，切去别的 App 直接 0fps。 */
    private static final int ACTIVE_FPS = 60;
    private static final int IDLE_FPS = 24;
    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            framePosted = false;
            if (isShown()) invalidate();
        }
    };
    private RadialGradient shadowGrad;
    private float shadowGradR = -1f;
    private RadialGradient amberGlowGrad;
    private float amberGlowR = -1f;
    private RadialGradient blueGlowGrad;
    private float blueGlowR = -1f;
    private int blueGlowCol = 0;
    private boolean listening = false;
    private boolean thinking = false;
    private boolean speaking = false;
    private boolean dragging = false;

    private float pressTarget = 0f;
    private float press = 0f;
    private float voiceLevel = 0f;
    private float dragTilt = 0f;
    private float dragScale = 0f;
    private float velX = 0f;
    private float velY = 0f;
    private float phase = 0f;
    private long lastFrame = 0L;
    private long born = SystemClock.uptimeMillis();

    private float landT = 10f;
    private float happyT = 10f;
    private float dizzyT = 0f;
    private float hopT = 10f;
    private float wiggleT = 10f;
    private float spinT = 10f;
    private float waveT = 10f;
    private float heartT = 10f;
    private float stretchT = 10f;
    private float peekT = 10f;
    private float singT = 10f;
    private float sleepyT = 0f;
    private float danceT = 10f;
    private float rollT = 10f;
    private float shyT = 10f;
    private float angryT = 10f;
    private float surpriseT = 10f;
    private float lookT = 10f;
    private float bowT = 10f;
    private float eatT = 10f;
    private float kissT = 10f;
    private float patT = 10f;
    private float peekDir = 1f;
    private float cachedDensity = 0f;
    private float idleTimer = 4.2f;
    private float lastImpact = 0f;
    private float blinkTimer = 2.8f;
    private float blinkHold = 0f;

    private static final int P_DUST = 0;
    private static final int P_STAR = 1;
    private static final int P_HEART = 2;
    private static final int P_SPARK = 3;
    private static final int P_NOTE = 4;
    private static final int P_SWEAT = 5;

    private static final class Particle {
        float x, y, vx, vy, life, max, size, rot, rotV;
        int type, color;
    }

    private final ArrayList<Particle> parts = new ArrayList<>();
    private final Random rnd = new Random();

    public AiPetView(Context c) {
        super(c);
        init();
    }

    public AiPetView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
        cachedDensity = getResources().getDisplayMetrics().density;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inScaled = false;          // nodpi 素材按原分辨率解码，不让系统再按屏幕密度重采样
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        art = loadBitmap(opts, R.drawable.pet_char);
        poseDrag = loadBitmap(opts, R.drawable.pet_pose_drag);
        poseListen = loadBitmap(opts, R.drawable.pet_pose_listen);
        poseThink = loadBitmap(opts, R.drawable.pet_pose_think);
        poseWave = loadBitmap(opts, R.drawable.pet_pose_wave);
        poseHappy = loadBitmap(opts, R.drawable.pet_face_happy);
        poseHeart = loadBitmap(opts, R.drawable.pet_pose_heart);
        poseSulk = loadBitmap(opts, R.drawable.pet_pose_sulk);
        poseBlink = loadBitmap(opts, R.drawable.pet_face_blink);
        if (art == null) {
            try {
                art = BitmapFactory.decodeResource(getResources(), R.drawable.dafeiyu_pet, opts);
            } catch (Exception ignored) {
            }
        }
    }

    private static final android.util.SparseArray<Bitmap> ART_CACHE = new android.util.SparseArray<>();

    private Bitmap loadBitmap(BitmapFactory.Options opts, int resId) {
        synchronized (ART_CACHE) {
            Bitmap cached = ART_CACHE.get(resId);
            if (cached != null && !cached.isRecycled()) return cached;
            try {
                Bitmap b = BitmapFactory.decodeResource(getResources(), resId, opts);
                if (b != null) ART_CACHE.put(resId, b);
                return b;
            } catch (Throwable t) {
                return null;
            }
        }
    }

    private Bitmap pickPose() {
        if (dragging && poseDrag != null) return poseDrag;
        if (dizzyT > 0.02f && poseSulk != null) return poseSulk;
        if (listening && poseListen != null) return poseListen;
        if (thinking && poseThink != null) return poseThink;
        if (speaking && poseHeart != null) return poseHeart;
        if (angryT < 1.2f && poseSulk != null) return poseSulk;
        if ((shyT < 1.3f || patT < 1.3f || kissT < 1.2f || eatT < 1.8f) && poseHeart != null) return poseHeart;
        if ((danceT < 2.0f || rollT < 1.05f || surpriseT < 0.75f) && poseHappy != null) return poseHappy;
        if (waveT < 0.95f && poseWave != null) return poseWave;
        if (heartT < 1.0f && poseHeart != null) return poseHeart;
        if (sleepyT > 0.2f || stretchT < 0.9f || singT < 1.1f) {
            if (poseBlink != null) return poseBlink;
        }
        if (spinT < 0.8f) {
            if (poseHappy != null) return poseHappy;
            if (poseWave != null) return poseWave;
        }
        if (happyT < 0.55f) {
            if (poseWave != null) return poseWave;
            if (poseHappy != null) return poseHappy;
        }
        if (hopT < 0.52f && poseHappy != null) return poseHappy;
        if (blinkHold > 0f && poseBlink != null) return poseBlink;
        return art;
    }

    // ==================== 对外状态接口 ====================

    public void setAnimated(boolean a) {
        if (animated != a) {
            animated = a;
            if (a) {
                wakeAnimation();
            } else {
                framePosted = false;
                removeCallbacks(frameTick);
                invalidate();
            }
        }
    }

    /** 由桌宠服务根据“小灵是否在前台 / 屏幕是否点亮 / 是否省电模式”控制待机动画开关。 */
    public void setIdleAnimationAllowed(boolean allow) {
        if (idleAllowed == allow) return;
        idleAllowed = allow;
        if (allow) {
            wakeAnimation();
        } else {
            // 切去游戏/锁屏时如果刚好在播待机小动作，直接收尾成静态，不在后台继续烧帧
            if (!listening && !thinking && !speaking && !dragging) {
                landT = 10f; happyT = 10f; dizzyT = 0f; hopT = 10f; wiggleT = 10f;
                spinT = 10f; waveT = 10f; heartT = 10f; stretchT = 10f; peekT = 10f;
                singT = 10f; sleepyT = 0f; blinkHold = 0f;
                danceT = 10f; rollT = 10f; shyT = 10f; angryT = 10f; surpriseT = 10f;
                lookT = 10f; bowT = 10f; eatT = 10f; kissT = 10f; patT = 10f;
                parts.clear();
                framePosted = false;
                removeCallbacks(frameTick);
            }
            invalidate();
        }
    }

    public boolean isIdleAnimationAllowed() {
        return idleAllowed;
    }

    private void wakeAnimation() {
        if (!isShown()) return;
        lastFrame = 0L;
        if (!framePosted) invalidate();
    }

    private void scheduleNextFrame(int fps) {
        if (framePosted || !isShown()) return;
        framePosted = true;
        long delay = Math.max(16L, 1000L / Math.max(1, fps));
        postDelayed(frameTick, delay);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        lastFrame = 0L;
    }

    @Override
    protected void onDetachedFromWindow() {
        framePosted = false;
        removeCallbacks(frameTick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            wakeAnimation();
        } else {
            framePosted = false;
            removeCallbacks(frameTick);
        }
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (isShown()) {
            wakeAnimation();
        } else {
            framePosted = false;
            removeCallbacks(frameTick);
        }
    }

    public void setListening(boolean v) {
        if (listening != v) {
            listening = v;
            if (!v) voiceLevel = 0f;
            invalidate();
        }
    }

    public void setThinking(boolean v) {
        if (thinking != v) {
            thinking = v;
            if (v) idleTimer = Math.max(idleTimer, 2.5f);
            invalidate();
        }
    }

    public void setSpeaking(boolean v) {
        if (speaking != v) {
            speaking = v;
            invalidate();
        }
    }

    /** 麦克风实时音量（0~1），让身体的回应跟说话声大小同步。 */
    public void setVoiceLevel(float level) {
        float v = Math.max(0f, Math.min(1f, level));
        if (Math.abs(v - voiceLevel) > 0.015f) {
            voiceLevel = v;
            if (listening) invalidate();
        }
    }

    /** 手指按住时的 Q 弹压缩。 */
    public void setPressedState(boolean pressed) {
        pressTarget = pressed ? 1f : 0f;
        invalidate();
    }

    /** 开始拖动：整只被「拎起来」。 */
    public void startDrag() {
        dragging = true;
        landT = 10f;
        happyT = 10f;
        dizzyT = 0f;
        velX = 0f;
        velY = 0f;
        invalidate();
    }

    /** 拖动过程中由手指速度驱动倾角、拉伸和残影（单位 px/s）。 */
    public void setDragVelocity(float vxPerSec, float vyPerSec) {
        velX = vxPerSec;
        velY = vyPerSec;
        if (dragging) invalidate();
    }

    /** 松手落地：根据甩动力度决定回弹和转圈圈。 */
    public void endDrag(float vxPerSec, float vyPerSec) {
        dragging = false;
        velX = vxPerSec;
        velY = vyPerSec;
        float speed = (float) Math.hypot(vxPerSec, vyPerSec);
        lastImpact = Math.min(1f, speed / 2600f);
        landT = 0f;
        happyT = 10f;
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            float baseY = h * 0.82f;
            int dust = 4 + (int) (lastImpact * 4f);
            for (int i = 0; i < dust; i++) {
                Particle p = newParticle(P_DUST, w * 0.5f + rnd.nextFloat() * w * 0.25f - w * 0.125f,
                        baseY + rnd.nextFloat() * h * 0.04f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * (0.9f + lastImpact);
                p.vy = -rnd.nextFloat() * h * 0.35f - h * 0.05f;
                p.max = 0.34f + rnd.nextFloat() * 0.22f;
                p.life = p.max;
                p.size = w * (0.026f + rnd.nextFloat() * 0.022f);
                p.color = 0xE8FFFFFF;
            }
            if (speed > 1500f) {
                dizzyT = Math.min(1.6f, 0.85f + speed / 5200f);
                for (int i = 0; i < 5; i++) {
                    Particle p = newParticle(P_STAR, w * 0.5f, h * 0.30f);
                    float a = (float) (rnd.nextFloat() * Math.PI * 2);
                    p.vx = (float) Math.cos(a) * w * 0.85f;
                    p.vy = (float) Math.sin(a) * h * 0.5f - h * 0.15f;
                    p.max = 0.55f + rnd.nextFloat() * 0.35f;
                    p.life = p.max;
                    p.size = w * (0.034f + rnd.nextFloat() * 0.022f);
                    p.color = 0xFFFFD36E;
                    p.rotV = (rnd.nextFloat() - 0.5f) * 9f;
                }
            } else {
                Particle heart = newParticle(P_HEART, w * 0.5f, h * 0.30f);
                heart.vy = -h * 0.16f;
                heart.max = 0.75f;
                heart.life = heart.max;
                heart.size = w * 0.055f;
                heart.color = 0xFFFF8FA8;
            }
        }
        invalidate();
    }

    /** 点一下/开始聆听时的小开心反馈。 */
    public void playTapBounce() {
        happyT = 0f;
        hopT = 0f;
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 4; i++) {
                Particle p = newParticle(i % 2 == 0 ? P_SPARK : P_HEART,
                        w * (0.30f + rnd.nextFloat() * 0.40f),
                        h * (0.20f + rnd.nextFloat() * 0.25f));
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.55f;
                p.vy = -h * (0.10f + rnd.nextFloat() * 0.16f);
                p.max = 0.45f + rnd.nextFloat() * 0.25f;
                p.life = p.max;
                p.size = w * (0.030f + rnd.nextFloat() * 0.022f);
                p.color = i % 2 == 0 ? 0xFFFFE08A : 0xFFFF9BB2;
            }
        }
        invalidate();
    }

    // ==================== 扩展动作：朗读、爱心、转圈、挥手、探头、伸懒腰、哼歌、打瞌睡 ====================
    public void reactTalk() {
        singT = 0f;
        heartT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 3; i++) {
                Particle p = newParticle(P_NOTE, w * (0.34f + rnd.nextFloat() * 0.32f), h * 0.34f);
                p.vy = -h * (0.10f + rnd.nextFloat() * 0.08f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.16f;
                p.max = 0.9f + rnd.nextFloat() * 0.3f;
                p.life = p.max;
                p.size = w * 0.042f;
                p.color = i % 2 == 0 ? 0xFF9BD8FF : 0xFFFFC46B;
                p.rotV = (rnd.nextFloat() - 0.5f) * 3f;
            }
        }
        invalidate();
    }

    public void reactHeart() {
        heartT = 0f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 4; i++) {
                Particle p = newParticle(i == 0 ? P_SPARK : P_HEART,
                        w * (0.32f + rnd.nextFloat() * 0.36f), h * 0.32f);
                p.vy = -h * (0.10f + rnd.nextFloat() * 0.10f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.34f;
                p.max = 0.8f + rnd.nextFloat() * 0.3f;
                p.life = p.max;
                p.size = w * (0.040f + rnd.nextFloat() * 0.014f);
                p.color = i == 0 ? 0xFFFFE08A : 0xFFFF9BB2;
                p.rotV = (rnd.nextFloat() - 0.5f) * 2.4f;
            }
        }
        invalidate();
    }

    public void reactSpin() {
        spinT = 0f;
        happyT = 10f;
        waveT = 10f;
        heartT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 6; i++) {
                Particle p = newParticle(i % 2 == 0 ? P_SPARK : P_STAR,
                        w * 0.5f, h * 0.42f);
                double a = i * Math.PI / 3.0;
                p.vx = (float) Math.cos(a) * w * 0.9f;
                p.vy = (float) Math.sin(a) * h * 0.45f;
                p.max = 0.6f + rnd.nextFloat() * 0.2f;
                p.life = p.max;
                p.size = w * 0.038f;
                p.color = i % 2 == 0 ? 0xFF8AD8FF : 0xFFFFD36E;
                p.rotV = (rnd.nextFloat() - 0.5f) * 8f;
            }
        }
        invalidate();
    }

    public void reactWave() { waveT = 0f; invalidate(); }
    public void reactStretch() { stretchT = 0f; invalidate(); }
    public void reactPeek(boolean fromLeft) { peekT = 0f; peekDir = fromLeft ? 1f : -1f; invalidate(); }
    public void reactDizzy() { dizzyT = Math.max(dizzyT, 1.5f); invalidate(); }
    public void reactSleepy() { sleepyT = 2.4f; invalidate(); }

    /** 跳舞：左右摇摆 + 弹跳 + 音符星星。 */
    public void reactDance() {
        danceT = 0f; happyT = 10f; waveT = 10f; singT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 5; i++) {
                Particle p = newParticle(i % 2 == 0 ? P_NOTE : P_STAR,
                        w * (0.28f + rnd.nextFloat() * 0.44f), h * 0.34f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.45f;
                p.vy = -h * (0.10f + rnd.nextFloat() * 0.12f);
                p.max = 0.8f + rnd.nextFloat() * 0.4f;
                p.life = p.max;
                p.size = w * 0.044f;
                p.color = i % 2 == 0 ? 0xFF9BD8FF : 0xFFFFC46B;
                p.rotV = (rnd.nextFloat() - 0.5f) * 4f;
            }
        }
        invalidate();
    }

    /** 翻滚：原地侧滚一圈再 Q 弹落稳。 */
    public void reactRoll() {
        rollT = 0f; happyT = 10f; spinT = 10f; peekDir = peekDir >= 0f ? 1f : -1f;
        if (rnd.nextBoolean()) peekDir = -peekDir;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 5; i++) {
                Particle p = newParticle(P_DUST, w * (0.28f + rnd.nextFloat() * 0.44f), h * 0.80f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.8f;
                p.vy = -h * (0.06f + rnd.nextFloat() * 0.10f);
                p.max = 0.38f + rnd.nextFloat() * 0.22f;
                p.life = p.max;
                p.size = w * (0.026f + rnd.nextFloat() * 0.016f);
                p.color = 0xE8FFFFFF;
            }
        }
        invalidate();
    }

    /** 害羞捂脸：缩一下身子、脸红、冒小爱心。 */
    public void reactShy() {
        shyT = 0f; happyT = 10f; heartT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 3; i++) {
                Particle p = newParticle(P_HEART, w * (0.38f + rnd.nextFloat() * 0.24f), h * 0.36f);
                p.vy = -h * (0.08f + rnd.nextFloat() * 0.08f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.22f;
                p.max = 0.8f + rnd.nextFloat() * 0.25f;
                p.life = p.max;
                p.size = w * 0.040f;
                p.color = 0xFFFF9BB2;
            }
        }
        invalidate();
    }

    /** 生气：鼓起来左右抖，冒蒸汽。 */
    public void reactAngry() {
        angryT = 0f; happyT = 10f; dizzyT = 0f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 4; i++) {
                Particle p = newParticle(P_DUST, w * (0.38f + rnd.nextFloat() * 0.24f), h * 0.30f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.5f;
                p.vy = -h * (0.08f + rnd.nextFloat() * 0.10f);
                p.max = 0.45f + rnd.nextFloat() * 0.2f;
                p.life = p.max;
                p.size = w * 0.036f;
                p.color = 0xFFFFB08A;
            }
        }
        invalidate();
    }

    /** 吓一跳：猛地拉长蹦起，冒感叹号和星星。 */
    public void reactSurprise() {
        surpriseT = 0f; happyT = 10f; hopT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 4; i++) {
                Particle p = newParticle(P_STAR, w * 0.5f, h * 0.34f);
                double a = -Math.PI / 2 + (i - 1.5f) * 0.55f;
                p.vx = (float) Math.cos(a) * w * 0.55f;
                p.vy = (float) Math.sin(a) * h * 0.45f;
                p.max = 0.5f + rnd.nextFloat() * 0.2f;
                p.life = p.max;
                p.size = w * 0.036f;
                p.color = 0xFFFFE08A;
                p.rotV = (rnd.nextFloat() - 0.5f) * 7f;
            }
        }
        invalidate();
    }

    /** 左右张望：歪头看两边，好奇。 */
    public void reactLook() { lookT = 0f; invalidate(); }

    /** 点头鞠躬道谢。 */
    public void reactBow() {
        bowT = 0f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            Particle p = newParticle(P_SPARK, w * 0.5f, h * 0.30f);
            p.vy = -h * 0.10f;
            p.max = 0.6f;
            p.life = p.max;
            p.size = w * 0.04f;
            p.color = 0xFFFFE08A;
        }
        invalidate();
    }

    /** 吃东西：一口一口嚼，掉小碎屑。 */
    public void reactEat() {
        eatT = 0f; happyT = 10f; singT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 4; i++) {
                Particle p = newParticle(P_DUST, w * (0.42f + rnd.nextFloat() * 0.16f), h * 0.42f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.35f;
                p.vy = -h * (0.06f + rnd.nextFloat() * 0.09f);
                p.max = 0.5f + rnd.nextFloat() * 0.2f;
                p.life = p.max;
                p.size = w * 0.022f;
                p.color = 0xFFFFD08A;
            }
        }
        invalidate();
    }

    /** 飞吻：抛出一串爱心。 */
    public void reactKiss() {
        kissT = 0f; heartT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 5; i++) {
                Particle p = newParticle(i == 0 ? P_SPARK : P_HEART,
                        w * 0.52f, h * (0.36f + rnd.nextFloat() * 0.08f));
                p.vx = w * (0.22f + rnd.nextFloat() * 0.26f);
                p.vy = -h * (0.14f + rnd.nextFloat() * 0.18f);
                p.max = 0.75f + rnd.nextFloat() * 0.35f;
                p.life = p.max;
                p.size = w * (0.036f + rnd.nextFloat() * 0.016f);
                p.color = i == 0 ? 0xFFFFE08A : 0xFFFF8FA8;
                p.rotV = (rnd.nextFloat() - 0.5f) * 2.2f;
            }
        }
        invalidate();
    }

    /** 摸摸头：舒服地眯眼抖一抖，冒爱心。 */
    public void reactPat() {
        patT = 0f; happyT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            for (int i = 0; i < 4; i++) {
                Particle p = newParticle(i == 0 ? P_SPARK : P_HEART,
                        w * (0.34f + rnd.nextFloat() * 0.32f), h * 0.30f);
                p.vy = -h * (0.09f + rnd.nextFloat() * 0.08f);
                p.vx = (rnd.nextFloat() - 0.5f) * w * 0.25f;
                p.max = 0.8f;
                p.life = p.max;
                p.size = w * 0.038f;
                p.color = i == 0 ? 0xFFFFE08A : 0xFFFF9BB2;
            }
        }
        invalidate();
    }

    /** 原地开心跳一下。 */
    public void reactHop() {
        hopT = 0f; happyT = 10f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            Particle p = newParticle(P_SPARK, w * 0.5f, h * 0.32f);
            p.vy = -h * 0.10f;
            p.max = 0.5f;
            p.life = p.max;
            p.size = w * 0.036f;
            p.color = 0xFFFFE08A;
        }
        invalidate();
    }

    // ==================== 绘制 ====================

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0L ? 0.016f : Math.max(0.001f, Math.min(0.10f, (now - lastFrame) / 1000f));
        lastFrame = now;
        phase += dt;
        boolean idleMotion = animated && idleAllowed;

        float size = Math.min(w, h);
        float density = cachedDensity > 0f ? cachedDensity : getResources().getDisplayMetrics().density;
        boolean big = size >= density * 58f;
        float cx = w * 0.5f;
        float cy = h * 0.52f;

        // 动画进度
        press = approach(press, pressTarget, dt * 9f);
        float speed = (float) Math.hypot(velX, velY);
        float targetTilt = dragging ? clamp(velX / 95f, -24f, 24f) : 0f;
        float targetStretch = dragging ? clamp(speed / 6200f, 0f, 0.13f) : 0f;
        dragTilt = approach(dragTilt, targetTilt, dt * 9f);
        dragScale = approach(dragScale, targetStretch, dt * 10f);
        if (!dragging) {
            velX *= Math.max(0f, 1f - dt * 5.5f);
            velY *= Math.max(0f, 1f - dt * 5.5f);
        }
        if (landT < 10f) landT += dt;
        if (happyT < 10f) happyT += dt;
        if (dizzyT > 0f) dizzyT = Math.max(0f, dizzyT - dt);
        if (hopT < 10f) hopT += dt;
        if (wiggleT < 10f) wiggleT += dt;
        if (spinT < 10f) spinT += dt;
        if (waveT < 10f) waveT += dt;
        if (heartT < 10f) heartT += dt;
        if (stretchT < 10f) stretchT += dt;
        if (peekT < 10f) peekT += dt;
        if (singT < 10f) singT += dt;
        if (danceT < 10f) danceT += dt;
        if (rollT < 10f) rollT += dt;
        if (shyT < 10f) shyT += dt;
        if (angryT < 10f) angryT += dt;
        if (surpriseT < 10f) surpriseT += dt;
        if (lookT < 10f) lookT += dt;
        if (bowT < 10f) bowT += dt;
        if (eatT < 10f) eatT += dt;
        if (kissT < 10f) kissT += dt;
        if (patT < 10f) patT += dt;
        if (sleepyT > 0f) sleepyT = Math.max(0f, sleepyT - dt);
        if (blinkHold > 0f) {
            blinkHold -= dt;
        } else if (idleMotion && !dragging && !listening && !thinking && !speaking) {
            blinkTimer -= dt;
            if (blinkTimer <= 0f) {
                blinkTimer = 2.6f + rnd.nextFloat() * 2.8f;
                blinkHold = 0.13f;
            }
        }

        // 待机时偶尔自己做个小动作：蹦一下、歪头、冒音符/爱心
        if (idleMotion && !dragging && !listening && !thinking && !speaking && landT > 1f) {
            idleTimer -= dt;
            if (idleTimer <= 0f) {
                idleTimer = 2.8f + rnd.nextFloat() * 2.8f;
                int pick = rnd.nextInt(16);
                if (pick == 0) {
                    hopT = 0f;
                } else if (pick == 1) {
                    wiggleT = 0f;
                } else if (pick == 2) {
                    waveT = 0f;
                } else if (pick == 3) {
                    stretchT = 0f;
                } else if (pick == 4) {
                    peekT = 0f;
                    peekDir = rnd.nextBoolean() ? 1f : -1f;
                } else if (pick == 5) {
                    spinT = 0f;
                } else if (pick == 6) {
                    reactHeart();
                } else if (pick == 7) {
                    reactTalk();
                } else if (pick == 8) {
                    sleepyT = 2.4f;
                } else if (pick == 9) {
                    reactDance();
                } else if (pick == 10) {
                    reactRoll();
                } else if (pick == 11) {
                    reactLook();
                } else if (pick == 12) {
                    reactShy();
                } else if (pick == 13) {
                    reactBow();
                } else if (pick == 14) {
                    reactEat();
                } else {
                    Particle p = newParticle(rnd.nextBoolean() ? P_NOTE : P_HEART,
                            cx + (rnd.nextFloat() - 0.5f) * size * 0.28f,
                            cy - size * 0.26f);
                    p.vy = -size * 0.17f;
                    p.vx = (rnd.nextFloat() - 0.5f) * size * 0.10f;
                    p.max = 1.0f + rnd.nextFloat() * 0.35f;
                    p.life = p.max;
                    p.size = size * 0.055f;
                    p.color = p.type == P_NOTE ? 0xFF9BC8FF : 0xFFFF9BB2;
                }
            }
        }

        // 基础待机曲线
        float t = (now - born) / 1000f;
        float bob = idleMotion ? (float) Math.sin(t * 1.9f) * size * 0.020f : 0f;
        float sway = idleMotion ? (float) Math.sin(t * 1.25f) * 2.1f : 0f;
        float breathe = idleMotion ? 1f + (float) Math.sin(t * 1.9f + 0.6f) * 0.013f : 1f;
        float liftY = 0f;
        float scaleX = breathe;
        float scaleY = breathe;
        float rot = sway;

        // 被按住：轻轻压扁
        float sq = press * 0.07f;
        scaleX *= 1f + sq * 0.55f;
        scaleY *= 1f - sq;

        // 开心小跳
        if (happyT < 0.55f) {
            float k = happyT / 0.55f;
            liftY -= (float) Math.sin(k * Math.PI) * size * 0.075f;
            float s = (float) Math.sin(k * Math.PI) * 0.055f;
            scaleX *= 1f + s;
            scaleY *= 1f + s;
            rot += (float) Math.sin(k * Math.PI * 2f) * 5f;
        } else if (hopT < 0.52f) {
            float k = hopT / 0.52f;
            liftY -= (float) Math.sin(k * Math.PI) * size * 0.075f;
            float s = (float) Math.sin(k * Math.PI) * 0.05f;
            scaleX *= 1f + s;
            scaleY *= 1f + s;
        }
        if (wiggleT < 0.7f) {
            float k = wiggleT / 0.7f;
            rot += (float) Math.sin(k * Math.PI * 3f) * (1f - k) * 7f;
        }
        float peekShift = 0f;
        if (spinT < 0.82f) {
            // 原地转一圈 + 起跳，带一点Q弹压扁
            float k = spinT / 0.82f;
            float e = k * k * (3f - 2f * k);
            rot += e * 360f * peekDir;
            liftY -= (float) Math.sin(k * Math.PI) * size * 0.085f;
            float spinSq = (float) Math.sin(k * Math.PI) * 0.06f;
            scaleX *= 1f - spinSq * 0.55f;
            scaleY *= 1f + spinSq;
        }
        if (waveT < 0.95f) {
            float k = waveT / 0.95f;
            rot += (float) Math.sin(k * Math.PI * 4f) * 7f * (1f - k * 0.4f);
            liftY -= (float) Math.sin(k * Math.PI) * size * 0.035f;
        }
        if (heartT < 1.0f) {
            float k = heartT / 1.0f;
            float s = (float) Math.sin(k * Math.PI) * 0.055f;
            scaleX *= 1f + s;
            scaleY *= 1f + s;
            rot += (float) Math.sin(k * Math.PI * 3f) * 4f * (1f - k);
        }
        if (stretchT < 0.95f) {
            // 伸懒腰打哈欠：先拉长再缩回，身体轻轻前倾
            float k = stretchT / 0.95f;
            float b = (float) Math.sin(k * Math.PI);
            scaleY *= 1f + b * 0.11f;
            scaleX *= 1f - b * 0.055f;
            rot += (float) Math.sin(k * Math.PI * 2f) * 3.5f;
            liftY -= b * size * 0.02f;
        }
        if (peekT < 1.0f) {
            // 从边缘探头：滑进来、歪头看主人，再缩回去
            float k = peekT / 1.0f;
            float b = (float) Math.sin(k * Math.PI);
            peekShift = peekDir * size * 0.17f * b;
            rot += -peekDir * b * 10f;
        }
        if (singT < 1.35f && speaking) {
            float k = singT / 1.35f;
            rot += (float) Math.sin(k * Math.PI * 6f) * 5.5f * (1f - k * 0.5f);
            liftY -= (float) Math.abs(Math.sin(k * Math.PI * 3f)) * size * 0.035f;
        } else if (singT < 1.35f) {
            float k = singT / 1.35f;
            rot += (float) Math.sin(k * Math.PI * 4f) * 5f;
            liftY -= (float) Math.abs(Math.sin(k * Math.PI * 2f)) * size * 0.03f;
        }
        if (danceT < 2.0f) {
            // 跳舞：左右摇摆 + 上下弹跳 + 轻微扭身
            float k = danceT / 2.0f;
            float fade = (float) Math.sin(Math.min(1f, k * 1.15f) * Math.PI);
            rot += (float) Math.sin(k * Math.PI * 8f) * 11f * fade;
            liftY -= (float) Math.abs(Math.sin(k * Math.PI * 6f)) * size * 0.075f * fade;
            float beat = (float) Math.abs(Math.sin(k * Math.PI * 6f));
            scaleX *= 1f + beat * 0.05f * fade;
            scaleY *= 1f - beat * 0.035f * fade + (float) Math.sin(k * Math.PI * 12f) * 0.02f * fade;
        }
        if (rollT < 1.05f) {
            // 翻滚：侧向滚一圈，落稳时压扁
            float k = rollT / 1.05f;
            float e = k * k * (3f - 2f * k);
            rot += e * 360f * peekDir;
            float b = (float) Math.sin(k * Math.PI);
            liftY -= b * size * 0.055f;
            peekShift += peekDir * b * size * 0.10f;
            scaleX *= 1f - b * 0.05f;
            scaleY *= 1f + b * 0.03f;
        }
        if (shyT < 1.3f) {
            // 害羞：缩身子、偷偷扭两下
            float k = shyT / 1.3f;
            float b = (float) Math.sin(k * Math.PI);
            scaleX *= 1f - b * 0.05f;
            scaleY *= 1f - b * 0.07f;
            rot += (float) Math.sin(k * Math.PI * 5f) * 5f * b;
            liftY += b * size * 0.012f;
        }
        if (angryT < 1.2f) {
            // 生气：鼓起来高频发抖
            float k = angryT / 1.2f;
            float b = (float) Math.sin(k * Math.PI);
            scaleX *= 1f + b * 0.07f;
            scaleY *= 1f + b * 0.045f;
            rot += (float) Math.sin(phase * 42f) * 3.2f * b;
            peekShift += (float) Math.sin(phase * 38f) * size * 0.018f * b;
        }
        if (surpriseT < 0.75f) {
            // 吓一跳：先猛地拉长，再快速弹回
            float k = surpriseT / 0.75f;
            float b = (float) Math.sin(k * Math.PI);
            scaleY *= 1f + b * 0.15f;
            scaleX *= 1f - b * 0.07f;
            liftY -= b * size * 0.11f;
            rot += (float) Math.sin(k * Math.PI * 2f) * 3f;
        }
        if (lookT < 1.5f) {
            // 左右张望：歪头看两边
            float k = lookT / 1.5f;
            float fade = (float) Math.sin(k * Math.PI);
            rot += (float) Math.sin(k * Math.PI * 3f) * 9f * fade;
            peekShift += (float) Math.sin(k * Math.PI * 3f) * size * 0.03f * fade;
        }
        if (bowT < 0.95f) {
            // 鞠躬：身体前倾压低再起来
            float k = bowT / 0.95f;
            float b = (float) Math.sin(k * Math.PI);
            liftY += b * size * 0.045f;
            scaleY *= 1f - b * 0.10f;
            scaleX *= 1f + b * 0.03f;
            rot += b * 5f;
        }
        if (eatT < 1.8f) {
            // 吃东西：一口一口嚼，开心地小跳
            float k = eatT / 1.8f;
            float fade = (float) Math.sin(k * Math.PI);
            float chew = (float) Math.abs(Math.sin(k * Math.PI * 12f));
            scaleY *= 1f + chew * 0.045f * fade;
            scaleX *= 1f - chew * 0.025f * fade;
            liftY -= (float) Math.abs(Math.sin(k * Math.PI * 6f)) * size * 0.028f * fade;
            rot += (float) Math.sin(k * Math.PI * 6f) * 3f * fade;
        }
        if (kissT < 1.2f) {
            // 飞吻：身体朝右前方凑一下
            float k = kissT / 1.2f;
            float b = (float) Math.sin(k * Math.PI);
            rot += b * 9f;
            peekShift += b * size * 0.04f;
            scaleX *= 1f + b * 0.03f;
            scaleY *= 1f - b * 0.02f;
        }
        if (patT < 1.3f) {
            // 摸摸头：舒服地眯眼，轻轻晃
            float k = patT / 1.3f;
            float b = (float) Math.sin(k * Math.PI);
            scaleX *= 1f + b * 0.04f;
            scaleY *= 1f - b * 0.05f;
            rot += (float) Math.sin(k * Math.PI * 4f) * 4f * b;
            liftY += b * size * 0.018f;
        }
        if (sleepyT > 0f) {
            // 打瞌睡：慢慢点头，脑袋一点一点
            float k = 1f - sleepyT / 2.4f;
            rot += (float) Math.sin(k * Math.PI * 4f) * 3f * Math.sin(sleepyT * 2f);
            liftY += (float) Math.abs(Math.sin(phase * 1.2f)) * size * 0.008f;
        }
        cx += peekShift;

        // 拖动：拎起来 + 拉伸 + 抖抖 + 惯性歪头
        if (dragging) {
            liftY -= size * 0.045f;
            float wob = (float) Math.sin(phase * 15f) * 2.2f * clamp(speed / 1400f, 0.25f, 1f);
            rot += dragTilt + wob;
            float grow = 1.075f + dragScale;
            scaleX *= grow * (1f - dragScale * 0.35f);
            scaleY *= grow * (1f + dragScale * 0.75f);
        }

        // 落地：先压扁，再 Q 弹回弹
        if (landT < 0.72f) {
            float k = landT / 0.72f;
            float damp = (float) Math.exp(-k * 4.2f);
            float bounce = (float) Math.sin(k * Math.PI * 3f) * damp;
            float amount = 0.15f + lastImpact * 0.10f;
            scaleX *= 1f + amount * 0.55f - bounce * amount * 0.45f;
            scaleY *= 1f - amount * bounce;
            liftY -= Math.max(0f, bounce) * size * 0.045f;
            rot += bounce * 4f * (0.4f + lastImpact);
        }

        // 聆听：身体前倾 + 随音量鼓一下
        if (listening) {
            rot += (float) Math.sin(phase * 2.4f) * 2.2f - 2.0f;
            float amp = 0.025f + voiceLevel * 0.055f;
            float pulse = (float) Math.sin(phase * 7.5f);
            scaleX *= 1f + amp * pulse * 0.45f;
            scaleY *= 1f + amp * pulse;
            liftY -= voiceLevel * size * 0.02f;
        }

        // 思考：慢慢歪头
        if (thinking) {
            rot += (float) Math.sin(phase * 1.7f) * 4.5f;
            scaleX *= 1f + (float) Math.sin(phase * 2.6f) * 0.012f;
            scaleY *= 1f + (float) Math.sin(phase * 2.6f + 0.8f) * 0.012f;
        }

        // 朗读：跟着语气轻弹
        if (speaking) {
            float s = (float) Math.abs(Math.sin(phase * 8.5f)) * 0.032f;
            scaleX *= 1f + s * 0.55f;
            scaleY *= 1f + s;
            rot += (float) Math.sin(phase * 4.2f) * 1.8f;
            liftY -= s * size * 0.22f;
        }

        // 聆听光晕
        if (listening) {
            float pulse = (phase * 0.95f) % 1f;
            for (int i = 0; i < 3; i++) {
                float p = (pulse + i / 3f) % 1f;
                float r = size * (0.29f + 0.20f * p);
                ringPaint.setStrokeWidth(Math.max(1.4f, size * 0.011f));
                ringPaint.setColor(withAlpha(0xFFFFD36E, (int) ((1f - p) * (155f + voiceLevel * 70f))));
                c.drawCircle(cx, cy - size * 0.015f, r, ringPaint);
            }
            float gr = Math.max(1f, size * 0.44f);
            if (amberGlowGrad == null || Math.abs(amberGlowR - gr) > Math.max(0.5f, gr * 0.02f)) {
                amberGlowR = gr;
                amberGlowGrad = new RadialGradient(0, 0, gr,
                        new int[]{withAlpha(0xFFFFC45C, 150), 0x00000000},
                        null, Shader.TileMode.CLAMP);
            }
            glowPaint.setShader(amberGlowGrad);
            glowPaint.setAlpha((int) (255f * Math.min(1f, (80f + voiceLevel * 70f) / 150f)));
            c.save();
            c.translate(cx, cy - size * 0.02f);
            c.drawCircle(0, 0, gr, glowPaint);
            c.restore();
            glowPaint.setShader(null);
            glowPaint.setAlpha(255);
        } else if (dragging || speaking) {
            int col = dragging ? 0xFF9BD8FF : 0xFF9BC8FF;
            float gr = Math.max(1f, size * 0.42f);
            if (blueGlowGrad == null || blueGlowCol != col
                    || Math.abs(blueGlowR - gr) > Math.max(0.5f, gr * 0.02f)) {
                blueGlowR = gr;
                blueGlowCol = col;
                blueGlowGrad = new RadialGradient(0, 0, gr,
                        new int[]{withAlpha(col, 46), 0x00000000},
                        null, Shader.TileMode.CLAMP);
            }
            glowPaint.setShader(blueGlowGrad);
            glowPaint.setAlpha(255);
            c.save();
            c.translate(cx, cy);
            c.drawCircle(0, 0, gr, glowPaint);
            c.restore();
            glowPaint.setShader(null);
        }

        // 底部柔和投影：被拎起来/跳起来时变小变淡
        float liftRatio = clamp(-liftY / (size * 0.35f), 0f, 1f);
        float shadowW = size * 0.245f * (1f - liftRatio * 0.30f) * (1f - dragScale * 0.2f);
        float shadowY = cy + size * 0.402f;
        float shadowX = cx - velX * 0.006f * (dragging ? 1f : 0.2f);
        shadowX = clamp(shadowX, cx - size * 0.08f, cx + size * 0.08f);
        float sr = Math.max(1f, shadowW);
        if (shadowGrad == null || Math.abs(shadowGradR - sr) > Math.max(0.5f, sr * 0.02f)) {
            shadowGradR = sr;
            shadowGrad = new RadialGradient(0, 0, sr,
                    new int[]{withAlpha(0x000000, 92), 0x00000000},
                    null, Shader.TileMode.CLAMP);
        }
        float shadowHalfH = size * 0.048f;
        glowPaint.setShader(shadowGrad);
        glowPaint.setAlpha((int) (255f * (1f - liftRatio * 0.5f)));
        c.save();
        c.translate(shadowX, shadowY);
        c.drawOval(-sr, -shadowHalfH, sr, shadowHalfH, glowPaint);
        c.restore();
        glowPaint.setShader(null);
        glowPaint.setAlpha(255);

        // 拖动时的速度残影线
        if (dragging && speed > 380f) {
            float sf = clamp(speed / 2200f, 0.2f, 1f);
            float dir = velX >= 0f ? 1f : -1f;
            fxPaint.setStyle(Paint.Style.STROKE);
            fxPaint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 4; i++) {
                float ly = cy - size * 0.20f + i * size * 0.13f + (float) Math.sin(phase * 16f + i) * 2f;
                float len = size * (0.17f + 0.14f * sf) * (1f - i * 0.12f);
                float startX = cx - dir * (size * 0.29f + len * 0.35f);
                fxPaint.setStrokeWidth(Math.max(1.2f, size * 0.012f));
                fxPaint.setColor(withAlpha(0xFFBFE6FF, (int) (125 * sf * (1f - i * 0.16f))));
                c.drawLine(startX, ly, startX - dir * len, ly, fxPaint);
            }
            fxPaint.setStyle(Paint.Style.FILL);
        }

        // 角色本体：官方原版高清立绘 + 官方姿态（拖拽/聆听/思考/朗读/挥手/眨眼/委屈）
        Bitmap cur = pickPose();
        if (cur != null && !cur.isRecycled()) {
            float ratio = big ? 0.86f : 0.96f;
            float avail = size * ratio;
            float bw = cur.getWidth(), bh = cur.getHeight();
            float sc = Math.min(avail / bw, avail / bh);
            float dw = bw * sc, dh = bh * sc;
            float left = cx - dw * 0.5f;
            float top = cy - dh * 0.5f + bob + liftY;
            dst.set(left, top, left + dw, top + dh);

            int save = c.save();
            c.rotate(rot, cx, cy + liftY);
            c.scale(scaleX, scaleY, cx, cy + liftY);
            c.drawBitmap(cur, null, dst, bmpPaint);
            c.restoreToCount(save);
        }

        // 拖动时头上的小台词气泡
        if (dragging) {
            String say = speed > 900f ? "飞咯～" : "放我下来嘛…";
            drawSfxBubble(c, say, cx, cy - size * 0.41f + (float) Math.sin(phase * 13f) * 1.2f, size);
            // 出汗的小水珠
            if (speed > 600f && parts.size() < 22) {
                Particle p = newParticle(P_SWEAT, cx + size * 0.26f, cy - size * 0.20f);
                p.vx = -velX * 0.10f + (rnd.nextFloat() - 0.5f) * size * 0.2f;
                p.vy = -size * (0.12f + rnd.nextFloat() * 0.12f);
                p.max = 0.38f;
                p.life = p.max;
                p.size = size * 0.026f;
                p.color = 0xFF8FD3FF;
            }
        }

        // 动作小台词气泡：哼歌 / 伸懒腰 / 打瞌睡
        if (!dragging && !listening && !thinking && !speaking) {
            String say = null;
            if (danceT < 0.95f) say = "跳舞时间～♪";
            else if (rollT < 0.85f) say = "翻滚吧～";
            else if (shyT < 0.9f) say = "别看我啦…";
            else if (angryT < 0.8f) say = "哼！";
            else if (surpriseT < 0.7f) say = "哇！";
            else if (lookT < 0.8f) say = "嗯？";
            else if (bowT < 0.75f) say = "谢谢主人～";
            else if (eatT < 0.95f) say = "啊呜啊呜～";
            else if (kissT < 0.8f) say = "么么哒～";
            else if (patT < 0.85f) say = "好舒服～";
            else if (singT < 1.0f) say = singT < 0.5f ? "啦啦啦～♪" : "好好听～";
            else if (stretchT < 0.75f) say = "伸个懒腰～";
            else if (sleepyT > 0.6f) say = "呼…呼…";
            if (say != null) drawSfxBubble(c, say, cx, cy - size * 0.41f, size);
        }
        // 害羞 / 摸头的腮红
        if (shyT < 1.3f || patT < 1.3f) {
            float k = shyT < 1.3f ? shyT / 1.3f : patT / 1.3f;
            float a = (float) Math.sin(k * Math.PI);
            int blush = withAlpha(0xFFFF7E9C, (int) (150 * a));
            bubblePaint.setColor(blush);
            float brx = size * 0.052f, bry = size * 0.026f;
            float by = cy + size * 0.015f;
            c.drawOval(cx - size * 0.135f - brx, by - bry, cx - size * 0.135f + brx, by + bry, bubblePaint);
            c.drawOval(cx + size * 0.135f - brx, by - bry, cx + size * 0.135f + brx, by + bry, bubblePaint);
        }
        if (sleepyT > 0.4f && parts.size() < 18) {
            Particle p = newParticle(P_SPARK, cx + size * 0.18f, cy - size * 0.26f);
            p.vx = size * 0.06f;
            p.vy = -size * 0.10f;
            p.max = 1.1f;
            p.life = p.max;
            p.size = size * 0.030f;
            p.color = 0xFFB8D4FF;
        }

        // 聆听时底部跳动的音柱
        if (listening) {
            int bars = 5;
            float baseY = cy + size * 0.405f;
            float bw = size * 0.032f;
            float gap = size * 0.020f;
            float startX = cx - (bars * bw + (bars - 1) * gap) * 0.5f;
            for (int i = 0; i < bars; i++) {
                float ph = phase * (8.5f + i * 0.7f) + i * 1.31f;
                float a = 0.35f + 0.65f * (float) Math.abs(Math.sin(ph));
                float v = (0.35f + voiceLevel * 1.5f) * a;
                float bh = size * (0.026f + 0.085f * Math.min(1f, v));
                fxPaint.setColor(withAlpha(i % 2 == 0 ? 0xFFFFD36E : 0xFFFFA66A, 230));
                c.drawRoundRect(startX + i * (bw + gap), baseY - bh, startX + i * (bw + gap) + bw,
                        baseY, bw * 0.5f, bw * 0.5f, fxPaint);
            }
        }

        // 思考气泡
        if (thinking) {
            for (int i = 0; i < 3; i++) {
                float ph = (phase * 1.45f + i * 0.24f) % 1f;
                float r = size * (0.024f + 0.021f * ph);
                float bx = cx + size * (0.22f + i * 0.068f);
                float by = cy - size * (0.29f + i * 0.068f + 0.032f * ph);
                bubblePaint.setColor(withAlpha(0xFFFFFFFF, (int) (218 * (1f - ph * 0.62f))));
                c.drawCircle(bx, by, r, bubblePaint);
                bubbleDot.setColor(withAlpha(i == 1 ? 0xFFFFA66A : 0xFFFFC45C, (int) (190 * (1f - ph * 0.62f))));
                c.drawCircle(bx, by, r * 0.38f, bubbleDot);
            }
        }

        // 朗读声波弧线
        if (speaking) {
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < 3; i++) {
                    float ph = (phase * 1.8f + i * 0.28f) % 1f;
                    float r = size * (0.31f + i * 0.055f + ph * 0.015f);
                    ringPaint.setStrokeWidth(Math.max(1.3f, size * 0.0105f));
                    ringPaint.setColor(withAlpha(0xFF8FCCFF, (int) (150 * (1f - ph * 0.7f))));
                    oval.set(cx - r, cy - r, cx + r, cy + r);
                    if (side == 0) c.drawArc(oval, 148f, 64f, false, ringPaint);
                    else c.drawArc(oval, -32f, 64f, false, ringPaint);
                }
            }
        }

        // 转圈圈冒金星
        if (dizzyT > 0f) {
            float a = Math.min(1f, dizzyT / 0.35f);
            for (int i = 0; i < 3; i++) {
                float ang = phase * 5.2f + i * 2.094f;
                float rx = cx + (float) Math.cos(ang) * size * 0.19f;
                float ry = cy - size * 0.31f + (float) Math.sin(ang) * size * 0.055f;
                drawStar(c, rx, ry, size * 0.045f, ang * 1.3f, withAlpha(0xFFFFD36E, (int) (245 * a)));
            }
        }

        // 粒子（灰尘、星星、爱心、音符、汗珠、闪光）
        drawParticles(c, dt, size);

        // 是否需要下一帧：交互/动作期间 40fps，待机 20fps；切到后台（玩游戏）时待机关联的绘制完全停止
        boolean fxActive = listening || thinking || speaking || dragging
                || press > 0.01f || pressTarget > 0.01f
                || landT < 0.85f || happyT < 0.7f || dizzyT > 0.01f || hopT < 0.58f
                || wiggleT < 0.75f || spinT < 0.86f || waveT < 0.98f || heartT < 1.03f
                || stretchT < 0.98f || peekT < 1.02f || singT < 1.38f || sleepyT > 0.02f
                || danceT < 2.05f || rollT < 1.10f || shyT < 1.35f || angryT < 1.25f
                || surpriseT < 0.80f || lookT < 1.55f || bowT < 1.0f || eatT < 1.85f
                || kissT < 1.25f || patT < 1.35f
                || !parts.isEmpty();
        boolean idleActive = idleMotion && !dragging && !listening && !thinking && !speaking;
        if (fxActive) scheduleNextFrame(ACTIVE_FPS);
        else if (idleActive) scheduleNextFrame(IDLE_FPS);
    }

    private void drawParticles(Canvas c, float dt, float size) {
        if (parts.isEmpty()) return;
        for (int i = parts.size() - 1; i >= 0; i--) {
            Particle p = parts.get(i);
            p.life -= dt;
            if (p.life <= 0f) {
                parts.remove(i);
                continue;
            }
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.vy += size * 0.52f * dt;
            p.vx *= Math.max(0f, 1f - dt * 1.6f);
            p.rot += p.rotV * dt;
            float k = Math.max(0f, Math.min(1f, p.life / p.max));
            int alpha = (int) (255 * Math.min(1f, k * 2.2f));
            int col = withAlpha(p.color, alpha);
            fxPaint.setColor(col);
            switch (p.type) {
                case P_DUST:
                    c.drawCircle(p.x, p.y, p.size * (1.15f - k * 0.55f), fxPaint);
                    break;
                case P_STAR:
                    drawStar(c, p.x, p.y, p.size * (0.65f + k * 0.35f), p.rot, col);
                    break;
                case P_HEART:
                    drawHeart(c, p.x, p.y, p.size * (0.7f + k * 0.3f), p.rot, col);
                    break;
                case P_SPARK:
                    drawSparkle(c, p.x, p.y, p.size * (0.7f + k * 0.3f), p.rot, col);
                    break;
                case P_NOTE:
                    drawNote(c, p.x, p.y, p.size, p.rot, col);
                    break;
                default:
                    // 汗珠：上尖下圆的水滴
                    fxPaint.setColor(col);
                    c.drawCircle(p.x, p.y + p.size * 0.35f, p.size * 0.72f, fxPaint);
                    fxPath.reset();
                    fxPath.moveTo(p.x, p.y - p.size * 0.95f);
                    fxPath.lineTo(p.x - p.size * 0.62f, p.y + p.size * 0.35f);
                    fxPath.lineTo(p.x + p.size * 0.62f, p.y + p.size * 0.35f);
                    fxPath.close();
                    c.drawPath(fxPath, fxPaint);
                    break;
            }
        }
    }

    private Particle newParticle(int type, float x, float y) {
        Particle p = new Particle();
        p.type = type;
        p.x = x;
        p.y = y;
        p.life = 1f;
        p.max = 1f;
        p.size = 4f;
        parts.add(p);
        if (parts.size() > 42) parts.remove(0);
        return p;
    }

    private void drawSfxBubble(Canvas c, String text, float cx, float top, float size) {
        float ts = size * 0.128f;
        textPaint.setTextSize(ts);
        float tw = textPaint.measureText(text);
        float padH = size * 0.075f;
        float padV = size * 0.042f;
        float bw = Math.min(getWidth() - size * 0.04f, tw + padH * 2f);
        float bh = ts + padV * 2f;
        float left = clamp(cx - bw * 0.5f, size * 0.02f, getWidth() - bw - size * 0.02f);
        float right = left + bw;
        float btm = top + bh;
        bubblePaint.setColor(0xF4FFFFFF);
        c.drawRoundRect(left, top, right, btm, bh * 0.5f, bh * 0.5f, bubblePaint);
        // 小尾巴
        fxPath.reset();
        float tx = clamp(cx, left + bh * 0.5f, right - bh * 0.5f);
        fxPath.moveTo(tx - bh * 0.18f, btm - 1f);
        fxPath.lineTo(tx + bh * 0.16f, btm - 1f);
        fxPath.lineTo(tx + bh * 0.02f, btm + bh * 0.26f);
        fxPath.close();
        c.drawPath(fxPath, bubblePaint);
        textPaint.setColor(0xFF1A2338);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = top + (bh - (fm.descent - fm.ascent)) * 0.5f - fm.ascent;
        c.drawText(text, (left + right) * 0.5f, baseline, textPaint);
    }

    private void drawStar(Canvas c, float x, float y, float r, float rot, int color) {
        fxPath.reset();
        for (int i = 0; i < 10; i++) {
            float rad = (i % 2 == 0) ? r : r * 0.44f;
            double a = Math.toRadians(rot - 90f + i * 36f);
            float px = x + (float) Math.cos(a) * rad;
            float py = y + (float) Math.sin(a) * rad;
            if (i == 0) fxPath.moveTo(px, py);
            else fxPath.lineTo(px, py);
        }
        fxPath.close();
        fxPaint.setColor(color);
        c.drawPath(fxPath, fxPaint);
    }

    private void drawSparkle(Canvas c, float x, float y, float r, float rot, int color) {
        fxPaint.setColor(color);
        fxPaint.setStyle(Paint.Style.STROKE);
        fxPaint.setStrokeCap(Paint.Cap.ROUND);
        fxPaint.setStrokeWidth(Math.max(1.3f, r * 0.28f));
        c.save();
        c.rotate(rot * 0.4f, x, y);
        c.drawLine(x - r, y, x + r, y, fxPaint);
        c.drawLine(x, y - r, x, y + r, fxPaint);
        c.drawLine(x - r * 0.48f, y - r * 0.48f, x + r * 0.48f, y + r * 0.48f, fxPaint);
        c.drawLine(x - r * 0.48f, y + r * 0.48f, x + r * 0.48f, y - r * 0.48f, fxPaint);
        c.restore();
        fxPaint.setStyle(Paint.Style.FILL);
    }

    private void drawHeart(Canvas c, float x, float y, float r, float rot, int color) {
        c.save();
        c.rotate(rot * 0.5f, x, y);
        fxPaint.setColor(color);
        c.drawCircle(x - r * 0.42f, y - r * 0.22f, r * 0.52f, fxPaint);
        c.drawCircle(x + r * 0.42f, y - r * 0.22f, r * 0.52f, fxPaint);
        fxPath.reset();
        fxPath.moveTo(x - r * 0.92f, y + r * 0.02f);
        fxPath.lineTo(x, y + r * 1.02f);
        fxPath.lineTo(x + r * 0.92f, y + r * 0.02f);
        fxPath.lineTo(x, y - r * 0.16f);
        fxPath.close();
        c.drawPath(fxPath, fxPaint);
        c.restore();
    }

    private void drawNote(Canvas c, float x, float y, float r, float rot, int color) {
        c.save();
        c.rotate(rot * 0.4f, x, y);
        fxPaint.setColor(color);
        fxPaint.setStyle(Paint.Style.STROKE);
        fxPaint.setStrokeCap(Paint.Cap.ROUND);
        fxPaint.setStrokeWidth(Math.max(1.4f, r * 0.18f));
        float stemX = x + r * 0.42f;
        float topY = y - r * 1.05f;
        c.drawLine(stemX, y, stemX, topY, fxPaint);
        fxPaint.setStyle(Paint.Style.FILL);
        c.save();
        c.rotate(-22f, x, y);
        c.drawOval(x - r * 0.62f, y - r * 0.24f, x + r * 0.22f, y + r * 0.34f, fxPaint);
        c.restore();
        fxPath.reset();
        fxPath.moveTo(stemX, topY);
        fxPath.cubicTo(stemX + r * 0.55f, topY + r * 0.05f, stemX + r * 0.75f, topY + r * 0.35f,
                stemX + r * 0.50f, topY + r * 0.62f);
        fxPath.cubicTo(stemX + r * 0.55f, topY + r * 0.35f, stemX + r * 0.32f, topY + r * 0.24f,
                stemX, topY + r * 0.22f);
        fxPath.close();
        c.drawPath(fxPath, fxPaint);
        c.restore();
    }

    private static float approach(float cur, float target, float k) {
        float d = target - cur;
        if (Math.abs(d) <= 0.0005f) return target;
        return cur + d * Math.max(0f, Math.min(1f, k));
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }
}