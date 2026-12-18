package com.xiaoling.pro;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * 透明的系统截屏授权页：不显示任何界面内容，只拉起 MediaProjection 授权，
 * 用户允许后交给 ScreenCaptureService 截一帧并返回；取消也会广播失败原因。
 * 放在独立 taskAffinity + 透明主题里，保证底下正在看的 App 画面不被挡住。
 */
public class ScreenCaptureActivity extends Activity {
    private static final int REQ_CONSENT = 4101;
    private static final long TIMEOUT_MS = 30000L;

    private String prompt = "";
    private String source = "hub";
    private boolean launchedService = false;
    private boolean finishedFlow = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private BroadcastReceiver receiver;

    private final Runnable timeout = new Runnable() {
        @Override
        public void run() {
            if (finishedFlow) return;
            finishWithFailure("截图超时了，请再试一次");
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        if (in != null) {
            prompt = in.getStringExtra(ScreenShot.EXTRA_PROMPT);
            source = in.getStringExtra(ScreenShot.EXTRA_SOURCE);
            if (prompt == null) prompt = "";
            if (source == null) source = ScreenShot.SOURCE_HUB;
        }
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                String act = intent.getAction();
                if (ScreenShot.ACTION_SHOT_READY.equals(act) || ScreenShot.ACTION_SHOT_FAILED.equals(act)) {
                    if (finishedFlow) return;
                    finishedFlow = true;
                    ui.removeCallbacks(timeout);
                    finishNow();
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(ScreenShot.ACTION_SHOT_READY);
        f.addAction(ScreenShot.ACTION_SHOT_FAILED);
        registerShotReceiver(this, receiver, f);
        ui.postDelayed(timeout, TIMEOUT_MS);
        try {
            MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mgr == null) {
                finishWithFailure("当前设备没有可用的截屏服务");
                return;
            }
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ_CONSENT);
        } catch (Throwable e) {
            finishWithFailure("没能打开截屏授权：" + shortMsg(e));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CONSENT || finishedFlow) return;
        if (resultCode != RESULT_OK || data == null) {
            finishWithFailure("你取消了截屏授权，想让我看屏幕的话再叫我一次");
            return;
        }
        if (launchedService) return;
        launchedService = true;
        try {
            Intent svc = new Intent(this, ScreenCaptureService.class);
            svc.setAction(ScreenCaptureService.ACTION_CAPTURE);
            svc.putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode);
            svc.putExtra(ScreenCaptureService.EXTRA_DATA, data);
            svc.putExtra(ScreenShot.EXTRA_PROMPT, prompt);
            svc.putExtra(ScreenShot.EXTRA_SOURCE, source);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
        } catch (Throwable e) {
            finishWithFailure("启动截屏服务失败：" + shortMsg(e));
            return;
        }
        ui.removeCallbacks(timeout);
        ui.postDelayed(timeout, TIMEOUT_MS);
    }

    private void finishWithFailure(String error) {
        if (finishedFlow) return;
        finishedFlow = true;
        ScreenShot.notifyFailed(this, error, prompt, source);
        finishNow();
    }

    private void finishNow() {
        try {
            finish();
            overridePendingTransition(0, 0);
        } catch (Throwable ignored) {
        }
    }

    private static String shortMsg(Throwable e) {
        String m = e == null ? "" : e.getMessage();
        if (m == null || m.isEmpty()) return "未知错误";
        return m.length() > 60 ? m.substring(0, 60) : m;
    }

    public static void registerShotReceiver(Context ctx, BroadcastReceiver r, IntentFilter f) {
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else ctx.registerReceiver(r, f);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(timeout);
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (Throwable ignored) {
            }
            receiver = null;
        }
        super.onDestroy();
    }
}
