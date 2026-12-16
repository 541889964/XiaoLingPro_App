package com.xiaoling.pro;

/**
 * 歌词预测钟（纯 Java，不依赖 Android，可在终端直接仿真验证）。
 *
 * 播放服务每 ~170ms 上报一次「位置 + 播放状态 + 采样时刻(uptime)」。
 * 两次上报之间，用「采样时刻 → 现在」按倍速外推，得到逐帧连续的播放位置；
 * 每次上报再按比例收敛，避免广播抖动（5~40ms 的投递延迟）带来可见的字位跳动。
 *
 * 两个以前踩过的坑，这里都堵上了：
 *  1) 直接把「收到广播的时刻」当成采样时刻 → 时钟天生慢一个广播延迟（主线程忙时能到上百 ms）；
 *     现在用服务端采样时的 uptime 外推，延迟被精确扣掉。
 *  2) 外推不认倍速 → 0.75x/1.25x/1.5x 时每次上报之间歌词越跑越偏（实测最大 120~260ms）。
 */
public final class LyricClock {

    /** 小偏差按比例收敛的系数：越大跟得越紧，越小越稳 */
    private static final float GAIN_AHEAD = 0.55f;   // 预测比上报晚（要往前追）
    private static final float GAIN_BEHIND = 0.55f;  // 预测比上报早（要往回收）
    /** 偏差超过这个值（ms）就不平滑了，直接认上报值：切歌、拖动、卡顿后重新对齐 */
    private static final long SNAP_AHEAD = 600;
    private static final long SNAP_BEHIND = 900;

    private long basePos = 0;      // baseAt 时刻的播放位置（ms）
    private long baseAt = 0;       // basePos 对应的 uptime（ms）
    private boolean playing = false;
    private float speed = 1f;

    public void setSpeed(float s) {
        if (s < 0.25f) s = 0.25f;
        if (s > 3f) s = 3f;
        speed = s;
    }

    public float speed() {
        return speed;
    }

    /** 立即对齐：暂停 / 切歌 / 拖动进度之后用，不带平滑 */
    public void hard(long posMs, boolean isPlaying, long atUptime) {
        basePos = posMs;
        baseAt = atUptime;
        playing = isPlaying;
    }

    /**
     * 播放器上报同步。
     *
     * @param posMs      服务端在 atUptime 时刻采到的播放位置
     * @param isPlaying  采样时是否正在播放
     * @param atUptime   服务端采样时刻（SystemClock.uptimeMillis）
     * @param nowUptime  当前时刻（SystemClock.uptimeMillis）
     */
    public void report(long posMs, boolean isPlaying, long atUptime, long nowUptime) {
        if (atUptime > nowUptime) atUptime = nowUptime;
        if (atUptime <= 0) atUptime = nowUptime;
        if (!isPlaying) {
            hard(posMs, false, nowUptime);
            return;
        }
        if (!playing) {
            // 暂停 → 播放：把采样值推到当前时刻后直接对齐
            basePos = posMs + advance(nowUptime - atUptime);
            baseAt = nowUptime;
            playing = true;
            return;
        }
        // 把采样值从「采样时刻」推进到「现在」，再和我们的预测值对齐
        long est = posMs + advance(nowUptime - atUptime);
        long predicted = basePos + advance(nowUptime - baseAt);
        long diff = est - predicted;
        if (diff > SNAP_AHEAD || diff < -SNAP_BEHIND) {
            basePos = est;
        } else if (diff > 0) {
            basePos = predicted + (long) (diff * GAIN_AHEAD);
        } else {
            basePos = predicted + (long) (diff * GAIN_BEHIND);
        }
        baseAt = nowUptime;
        playing = true;
    }

    /** uptime 时刻的播放位置（ms） */
    public long now(long uptime) {
        return basePos + (playing ? advance(uptime - baseAt) : 0);
    }

    public boolean isPlaying() {
        return playing;
    }

    private long advance(long elapsedUptime) {
        if (elapsedUptime <= 0) return 0;
        if (speed == 1f) return elapsedUptime;
        return Math.round(elapsedUptime * (double) speed);
    }
}