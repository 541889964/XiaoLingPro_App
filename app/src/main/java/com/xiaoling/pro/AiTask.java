package com.xiaoling.pro;

import okhttp3.Call;

/** 一次 AI 生成的取消句柄：取消时把正在读的 SSE 连接一起断掉。 */
public final class AiTask {
    private volatile boolean canceled = false;
    private volatile boolean finished = false;
    private volatile Call call;

    public boolean isCanceled() {
        return canceled;
    }

    public void attach(Call c) {
        call = c;
        if (canceled && c != null) {
            try {
                c.cancel();
            } catch (Exception ignored) {
            }
        }
    }

    public boolean isFinished() {
        return finished;
    }

    public void finish() {
        finished = true;
    }

    public void cancel() {
        canceled = true;
        Call c = call;
        if (c != null) {
            try {
                c.cancel();
            } catch (Exception ignored) {
            }
        }
    }
}
