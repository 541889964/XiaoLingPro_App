package com.xiaoling.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;

/**
 * 截屏前台服务（Android 10+ 必须用 mediaProjection 类型的前台服务才能取到屏幕帧）。
 * 只截一帧，压缩成 JPEG 缓存文件后立刻释放 MediaProjection 并停止自身。
 */
public class ScreenCaptureService extends Service {
    public static final String ACTION_CAPTURE = "com.xiaoling.pro.action.CAPTURE";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_DATA = "result_data";

    private static final String TAG = "XLShot";
    private static final String CHANNEL = "xl_screenshot";
    private static final int NOTIF_ID = 4217;

    private String prompt = "";
    private String source = ScreenShot.SOURCE_HUB;
    private HandlerThread worker;
    private Handler handler;
    private MediaProjection projection;
    private ImageReader reader;
    private VirtualDisplay virtualDisplay;
    private boolean done = false;

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            if (!done) fail("截屏被系统中断了，请再试一次");
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !ACTION_CAPTURE.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        prompt = intent.getStringExtra(ScreenShot.EXTRA_PROMPT);
        source = intent.getStringExtra(ScreenShot.EXTRA_SOURCE);
        if (prompt == null) prompt = "";
        if (source == null) source = ScreenShot.SOURCE_HUB;
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent data = intent.getParcelableExtra(EXTRA_DATA);
        if (data == null) {
            fail("没有拿到截屏授权，请再试一次");
            return START_NOT_STICKY;
        }
        try {
            enterForeground();
        } catch (Throwable e) {
            fail("截屏服务启动失败：" + shortMsg(e));
            return START_NOT_STICKY;
        }
        try {
            worker = new HandlerThread("xl-screen-shot");
            worker.start();
            handler = new Handler(worker.getLooper());
            MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mgr == null) {
                fail("当前设备没有可用的截屏服务");
                return START_NOT_STICKY;
            }
            projection = mgr.getMediaProjection(resultCode, data);
            if (projection == null) {
                fail("系统没有授予截屏画面，请再试一次");
                return START_NOT_STICKY;
            }
            projection.registerCallback(projectionCallback, handler);
            // 等系统授权弹窗收起、底下页面稳定 350ms 再开始镜像截帧
            handler.postDelayed(this::startMirror, 350);
            handler.postDelayed(() -> {
                if (!done) fail("截图超时了，请再试一次");
            }, 9000);
        } catch (Throwable e) {
            fail("准备截屏失败：" + shortMsg(e));
        }
        return START_NOT_STICKY;
    }

    private void enterForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "截屏给 AI 看", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("小灵")
                .setContentText("正在截取当前屏幕…")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void startMirror() {
        if (done || projection == null) return;
        try {
            WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            if (wm != null && wm.getDefaultDisplay() != null) {
                wm.getDefaultDisplay().getRealMetrics(dm);
            } else {
                dm = getResources().getDisplayMetrics();
            }
            int srcW = Math.max(1, dm.widthPixels);
            int srcH = Math.max(1, dm.heightPixels);
            int maxSide = 1280;
            int w = srcW;
            int h = srcH;
            if (Math.max(w, h) > maxSide) {
                float scale = maxSide / (float) Math.max(w, h);
                w = Math.max(1, Math.round(w * scale));
                h = Math.max(1, Math.round(h * scale));
            }
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            final int fw = w;
            final int fh = h;
            reader.setOnImageAvailableListener(ir -> {
                if (done) return;
                Image image = null;
                try {
                    image = ir.acquireLatestImage();
                    if (image == null) return;
                    Bitmap bmp;
                    try {
                        bmp = imageToBitmap(image, fw, fh);
                    } finally {
                        try {
                            image.close();
                        } catch (Exception ignored) {
                        }
                        image = null;
                    }
                    if (bmp == null) {
                        fail("截图画面读取失败，请再试一次");
                        return;
                    }
                    File dir = new File(getCacheDir(), "shots");
                    if (!dir.exists()) dir.mkdirs();
                    File out = new File(dir, "shot_" + System.currentTimeMillis() + ".jpg");
                    FileOutputStream fos = new FileOutputStream(out);
                    try {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos);
                        fos.flush();
                    } finally {
                        try {
                            fos.close();
                        } catch (Exception ignored) {
                        }
                    }
                    if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                    cleanupOldShots(dir);
                    done = true;
                    ScreenShot.notifyReady(ScreenCaptureService.this, out.getAbsolutePath(), prompt, source);
                    finish();
                } catch (Throwable e) {
                    Log.w(TAG, "capture failed", e);
                    if (!done) fail("截图失败：" + shortMsg(e));
                } finally {
                    if (image != null) {
                        try {
                            image.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }, handler);
            virtualDisplay = projection.createVirtualDisplay("xl-shot",
                    w, h, Math.max(1, dm.densityDpi),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, handler);
        } catch (Throwable e) {
            fail("开始截屏失败：" + shortMsg(e));
        }
    }

    private Bitmap imageToBitmap(Image image, int w, int h) {
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) return null;
        Image.Plane plane = planes[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int rowPadding = rowStride - pixelStride * w;
        int fullW = w + Math.max(0, rowPadding) / Math.max(1, pixelStride);
        Bitmap full = Bitmap.createBitmap(fullW, h, Bitmap.Config.ARGB_8888);
        try {
            buffer.rewind();
        } catch (Throwable ignored) {
        }
        full.copyPixelsFromBuffer(buffer);
        if (fullW == w) return full;
        Bitmap cropped = Bitmap.createBitmap(full, 0, 0, w, h);
        full.recycle();
        return cropped;
    }

    private void cleanupOldShots(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            long wall = System.currentTimeMillis();
            for (File f : files) {
                if (f == null || !f.isFile()) continue;
                if (wall - f.lastModified() > 24L * 3600L * 1000L) f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private synchronized void fail(String msg) {
        if (done) return;
        done = true;
        ScreenShot.notifyFailed(this, msg, prompt, source);
        finish();
    }

    private void finish() {
        try {
            if (virtualDisplay != null) {
                virtualDisplay.release();
                virtualDisplay = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (projection != null) {
                projection.unregisterCallback(projectionCallback);
                projection.stop();
                projection = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (reader != null) {
                reader.close();
                reader = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (worker != null) {
                worker.quitSafely();
                worker = null;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (!done) done = true;
        try {
            if (worker != null) worker.quitSafely();
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private static String shortMsg(Throwable e) {
        String m = e == null ? "" : e.getMessage();
        if (m == null || m.isEmpty()) return "未知错误";
        return m.length() > 80 ? m.substring(0, 80) : m;
    }
}
