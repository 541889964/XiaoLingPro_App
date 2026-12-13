package com.xiaoling.pro;

import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;

import com.bumptech.glide.Glide;

import org.json.JSONArray;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 背景壁纸。选完直接把文件复制进应用私有目录，退出、杀进程、重启都不会丢。
 */
public class WallpaperUtil {

    private final SharedPreferences sp;
    private final VideoBackdropView bgPlayer;
    private final ImageView bgImage;
    private Handler slideHandler;
    private int slidePos;
    private List<String> slideUrls;

    public WallpaperUtil(Context context, VideoBackdropView bgPlayerView, ImageView bgImage) {
        sp = context.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        bgPlayer = bgPlayerView;
        this.bgImage = bgImage;
        String prefix = prefix(context);
        String type = sp.getString(prefix + "type", "none");
        String path = sp.getString(prefix + "path", "");

        // 先把上一层的残留画面清掉，避免换片后旧图/旧帧还留在屏上
        bgImage.setImageDrawable(null);

        if (isSlideOn(context)) {
            setupSlide(context);
            return;
        }

        if (type.equals("image") && !path.isEmpty()) {
            bgPlayerView.setVisibility(View.GONE);
            bgImage.setVisibility(View.VISIBLE);
            try {
                android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
                bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
                Bitmap b = decodeImageFile(path, dm.widthPixels, dm.heightPixels);
                if (b != null) {
                    Bitmap cover = Backdrop.coverCrop(b, dm.widthPixels, dm.heightPixels);
                    if (cover != null && cover != b) b.recycle();
                    bgImage.setImageBitmap(cover != null ? cover : b);
                } else {
                    bgImage.setImageURI(toUri(path));
                }
            } catch (Exception ignored) {
            }
        } else if (type.equals("video") && !path.isEmpty()) {
            bgImage.setVisibility(View.GONE);
            bgPlayerView.setVisibility(View.VISIBLE);
            // 主界面壁纸走 zoom 封面裁切铺满，不缩原视频；Folia 里的视频单独用完整显示
            bgPlayerView.setContain(false);
            bgPlayerView.setVideo(toUri(path));
            bgPlayerView.play();
        } else {
            // 无壁纸：两层都藏起来，清掉残留图，避免重置后旧画面还留在屏上
            bgPlayerView.setVisibility(View.GONE);
            bgImage.setVisibility(View.GONE);
            bgImage.setImageDrawable(null);
        }
    }

    private static String prefix(Context c) {
        boolean tablet = c.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        return tablet ? "tablet_" : "phone_";
    }

    /** 文件变化戳：同一路径被新内容覆盖时，靠长度/修改时间识别成“新壁纸”，避免旧播放器不刷新 */
    public static String fileStamp(String path) {
        if (path == null || path.isEmpty()) return "";
        File f = new File(path);
        if (!f.exists()) return "missing";
        return f.length() + "_" + f.lastModified();
    }

    /** 壁纸配置签名：类型 + 路径 + 文件戳，重复换片也能被判定为新配置 */
    public static String signature(Context c) {
        SharedPreferences sp = c.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        String prefix = prefix(c);
        String type = sp.getString(prefix + "type", "none");
        String path = sp.getString(prefix + "path", "");
        if (isSlideOn(c)) return "slide|" + sp.getString("slide_urls", "");
        return type + "|" + path + "|" + fileStamp(path);
    }

    /** 保存勾选的图集为轮播背景；urls/gifs 一一对应 */
    public static void saveSlideList(Context c, List<String> urls, List<Boolean> gifs) {
        JSONArray u = new JSONArray();
        JSONArray g = new JSONArray();
        for (int i = 0; i < urls.size(); i++) {
            u.put(urls.get(i));
            g.put(i < gifs.size() && gifs.get(i));
        }
        c.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("slide_on", true)
                .putString("slide_urls", u.toString())
                .putString("slide_gifs", g.toString())
                .putInt("slide_interval", 8)
                .apply();
    }

    /** 关闭轮播，回到单张壁纸 */
    public static void clearSlide(Context c) {
        c.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("slide_on", false).apply();
    }

    /** 轮播是否已开启且至少有一张 */
    public static boolean isSlideOn(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
            if (!sp.getBoolean("slide_on", false)) return false;
            JSONArray u = new JSONArray(sp.getString("slide_urls", "[]"));
            return u.length() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private void setupSlide(Context ctx) {
        try {
            JSONArray u = new JSONArray(sp.getString("slide_urls", "[]"));
            slideUrls = new ArrayList<>();
            for (int i = 0; i < u.length(); i++) slideUrls.add(u.getString(i));
            bgPlayer.setVisibility(View.GONE);
            bgImage.setVisibility(View.VISIBLE);
            bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
            slidePos = 0;
            showCurrentSlide(ctx);
            slideHandler = new Handler(Looper.getMainLooper());
            final long interval = Math.max(3, sp.getInt("slide_interval", 8)) * 1000L;
            slideHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (slideUrls == null || slideUrls.isEmpty()) return;
                    slidePos = (slidePos + 1) % slideUrls.size();
                    showCurrentSlide(ctx);
                    slideHandler.postDelayed(this, interval);
                }
            }, interval);
        } catch (Exception ignored) {
        }
    }

    private void showCurrentSlide(Context ctx) {
        if (bgImage == null || slideUrls == null || slideUrls.isEmpty()) return;
        try {
            Glide.with(ctx).load(slideUrls.get(slidePos)).into(bgImage);
        } catch (Exception ignored) {
        }
    }

    public static Uri toUri(String path) {
        if (path.startsWith("content://")) return Uri.parse(path);
        if (path.startsWith("file://")) return Uri.parse(path);
        return Uri.fromFile(new File(path));
    }

    public static void setWallpaper(Context context, String type, String path) {
        SharedPreferences sp = context.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE);
        sp.edit().putString(prefix(context) + "type", type)
                .putString(prefix(context) + "path", path == null ? "" : path)
                .apply();
    }

    /** 清除私有目录里缓存的壁纸图/视频，重置背景时调用，避免旧文件占空间 */
    public static void clearCachedFiles(Context c) {
        File dir = new File(c.getFilesDir(), "bg");
        if (!dir.exists()) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            try { f.delete(); } catch (Exception ignored) { }
        }
    }

    /**
     * 把相册里的图/视频复制到私有目录再记下来，避免 URI 授权过期导致重启后背景丢失。
     */
    public static boolean importMedia(Context c, Uri uri, boolean video) {
        File dir = new File(c.getFilesDir(), "bg");
        if (!dir.mkdirs() && !dir.exists()) return false;
        File out = new File(dir, video ? "wallpaper.mp4" : "wallpaper.img");
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            in = c.getContentResolver().openInputStream(uri);
            if (in == null) return false;
            fos = new FileOutputStream(out);
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
            fos.flush();
        } catch (Exception e) {
            if (out.exists()) out.delete();
            return false;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            try {
                if (fos != null) fos.close();
            } catch (Exception ignored) {
            }
        }
        setWallpaper(c, video ? "video" : "image", out.getAbsolutePath());
        return true;
    }

    public void release() {
        if (bgPlayer != null) bgPlayer.release();
        if (slideHandler != null) slideHandler.removeCallbacksAndMessages(null);
    }

    private static final OkHttpClient BG_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();

    /**
     * 把远端图/视频下载到私有目录并设为壁纸。返回保存路径，失败抛异常。
     * 用于解析结果一键设壁纸、云端推荐壁纸。
     */
    public static String importRemote(Context c, String url, boolean video) throws Exception {
        if (url == null || url.isEmpty()) throw new Exception("地址为空");
        File dir = new File(c.getFilesDir(), "bg");
        if (!dir.mkdirs() && !dir.exists()) throw new Exception("建目录失败");

        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
                .header("Referer", "https://www.douyin.com/")
                .build();
        Response resp = BG_CLIENT.newCall(req).execute();
        if (!resp.isSuccessful()) {
            resp.close();
            throw new Exception("服务器返回 " + resp.code());
        }
        ResponseBody body = resp.body();
        if (body == null) {
            resp.close();
            throw new Exception("响应为空");
        }
        String contentType = resp.header("Content-Type", "");
        boolean urlIsImage = url.matches(".*\\.(jpg|jpeg|png|webp|heic|heif)(\\?.*)?$");
        boolean urlIsGif = url.matches(".*\\.gif(\\?.*)?$");
        boolean urlIsVideo = url.matches(".*\\.(mp4|webm|mov|m3u8)(\\?.*)?$");
        // 类型判定：调用方给的 video 是强提示；内容类型 / 扩展名 / 文件头逐级校正，
        // 避免把动态 mp4 存成静态图，也避免把动图 gif 存成 jpg 导致不播放
        boolean isImage = contentType != null && contentType.startsWith("image/");
        if (urlIsImage) isImage = true;
        if (urlIsGif) isImage = true;
        if (urlIsVideo) isImage = false;
        if (video) isImage = false;
        String ext = urlIsGif || (contentType != null && contentType.contains("gif")) ? "gif"
                : (isImage ? "img" : "mp4");
        File out = new File(dir, "wallpaper." + ext);

        InputStream is = body.byteStream();
        OutputStream os = new FileOutputStream(out);
        byte[] buf = new byte[256 * 1024];
        int len;
        long total = 0;
        try {
            while ((len = is.read(buf)) != -1) {
                os.write(buf, 0, len);
                total += len;
            }
            os.flush();
        } finally {
            try { os.close(); } catch (Exception ignored) {}
            try { is.close(); } catch (Exception ignored) {}
            resp.close();
        }
        if (total <= 0) {
            if (out.exists()) out.delete();
            throw new Exception("下载内容为空");
        }
        // 文件头校正：只有确认是 JPEG/PNG/GIF 才把视频档降成图片，否则保留动态
        boolean headIsImage = false;
        boolean headIsGif = false;
        if (total > 12) {
            try {
                java.io.FileInputStream fis = new java.io.FileInputStream(out);
                byte[] h = new byte[12];
                int n = fis.read(h);
                fis.close();
                if (n >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8) headIsImage = true; // JPEG
                else if (n >= 8 && h[0] == 'P' && h[1] == 'N' && h[2] == 'G') headIsImage = true;  // PNG
                else if (n >= 6 && h[0] == 'G' && h[1] == 'I' && h[2] == 'F') { headIsImage = true; headIsGif = true; } // GIF
            } catch (Exception ignored) {
            }
        }
        if (headIsImage) {
            String fixedName = headIsGif ? "wallpaper.gif" : "wallpaper.img";
            File fixed = new File(dir, fixedName);
            if (!out.getName().equals(fixedName) && out.renameTo(fixed)) out = fixed;
            setWallpaper(c, "image", out.getAbsolutePath());
        } else {
            setWallpaper(c, "video", out.getAbsolutePath());
        }
        // 单张新壁纸替换之前的轮播
        c.getSharedPreferences("wallpaper_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("slide_on", false).apply();
        return out.getAbsolutePath();
    }

    // ---------------- 系统壁纸 ----------------

    /** 屏幕真实宽高；系统给的 desiredMinimum 常常是 0，用它兜底 */
    private static int[] screenSize(Context c) {
        int w = 0, h = 0;
        try {
            android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
            w = dm.widthPixels;
            h = dm.heightPixels;
            android.view.WindowManager wm =
                    (android.view.WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                android.graphics.Point p = new android.graphics.Point();
                wm.getDefaultDisplay().getRealSize(p);
                if (p.x > 0 && p.y > 0) {
                    w = p.x;
                    h = p.y;
                }
            }
        } catch (Exception ignored) {
        }
        return new int[]{w, h};
    }

    /** 系统壁纸目标尺寸：优先系统建议，取不到就用屏幕真实尺寸 */
    private static int[] targetSize(Context c) {
        WallpaperManager wm = WallpaperManager.getInstance(c);
        int w = wm.getDesiredMinimumWidth();
        int h = wm.getDesiredMinimumHeight();
        if (w <= 0 || h <= 0) {
            int[] s = screenSize(c);
            w = s[0];
            h = s[1];
        }
        return new int[]{Math.max(w, 1), Math.max(h, 1)};
    }

    /** 当前 App 背景里的静态图（已校正方向、按屏幕裁切铺满），没有则返回 null */
    public static Bitmap currentSystemBitmap(Context c) {
        String[] cur = Backdrop.current(c);
        if (cur[1] == null || cur[1].isEmpty() || "none".equals(cur[0])) return null;
        int[] t = targetSize(c);
        return decodeAndCrop(cur[1], t[0], t[1]);
    }

    /**
     * 把当前背景设为系统手机壁纸。
     * 静态图：直接写入桌面壁纸；动态视频：打开系统动态壁纸预览（小灵动态壁纸服务）。
     * @return 是否发起了设置
     */
    public static boolean applyToSystemWallpaper(Context c, boolean video) throws Exception {
        WallpaperManager wm = WallpaperManager.getInstance(c);
        String[] cur = Backdrop.current(c);
        if (video) {
            // 动态壁纸先确认文件还在，不然进预览是空的
            File vf = new File(cur[1]);
            if (cur[1].isEmpty() || !vf.exists()) throw new Exception("动态壁纸文件已失效，重新选一段试试");
            Intent i = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(c, VideoWallpaperService.class));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                c.startActivity(i);
            } catch (Exception e) {
                // 个别 ROM 不支持直达预览：退回系统壁纸设置手动选
                Intent picker = new Intent("android.settings.WALLPAPER_SETTINGS");
                picker.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(picker);
            }
            return true;
        }
        if (!wm.isWallpaperSupported()) throw new Exception("当前系统不支持设置壁纸");
        if (!wm.isSetWallpaperAllowed()) throw new Exception("系统禁止第三方设置壁纸，请在系统壁纸里手动选");
        Bitmap b = currentSystemBitmap(c);
        if (b == null) throw new Exception("当前没有静态背景可设");
        int[] t = targetSize(c);
        Bitmap cover = Backdrop.coverCrop(b, t[0], t[1]);
        if (cover == null) cover = b;
        else if (cover != b) b.recycle();
        try {
            // 标准写法：整图 + 全图可见 + 允许备份
            wm.setBitmap(cover, null, true);
        } catch (Exception e) {
            // 旧机型/个别 ROM 退回单参写法
            wm.setBitmap(cover);
        }
        return true;
    }

    // ---------------- 图片解码 ----------------

    /** 解码图片并按 EXIF 方向校正；reqW/reqH 给 0 表示按原图解码 */
    public static Bitmap decodeImageFile(String path, int reqW, int reqH) {
        if (path == null || path.isEmpty()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int scale = 1;
        if (reqW > 0 && reqH > 0) {
            while (o.outWidth / scale > reqW * 2 || o.outHeight / scale > reqH * 2) scale *= 2;
        }
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = scale;
        Bitmap b = BitmapFactory.decodeFile(path, d);
        if (b == null) return null;
        int rotate = readExifRotation(path);
        if (rotate != 0) {
            Matrix m = new Matrix();
            m.postRotate(rotate);
            try {
                Bitmap fixed = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
                if (fixed != null && fixed != b) b.recycle();
                b = fixed;
            } catch (Exception ignored) {
            }
        }
        return b;
    }

    /** 解码后按目标尺寸居中裁切铺满（用于系统壁纸） */
    public static Bitmap decodeAndCrop(String path, int reqW, int reqH) {
        Bitmap b = decodeImageFile(path, reqW, reqH);
        if (b == null) b = decodeVideoFrame(path, reqW, reqH);
        if (b == null) return null;
        if (reqW > 0 && reqH > 0) {
            Bitmap cover = Backdrop.coverCrop(b, reqW, reqH);
            if (cover != null && cover != b) b.recycle();
            b = cover;
        }
        return b;
    }

    /** 取视频首帧；retriever 会按内嵌方向信息校正画面 */
    public static Bitmap decodeVideoFrame(String path, int reqW, int reqH) {
        if (path == null || path.isEmpty()) return null;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            return r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC);
        } catch (Exception ignored) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    private static int readExifRotation(String path) {
        try {
            ExifInterface ex = new ExifInterface(path);
            int ori = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (ori) {
                case ExifInterface.ORIENTATION_ROTATE_90: return 90;
                case ExifInterface.ORIENTATION_ROTATE_180: return 180;
                case ExifInterface.ORIENTATION_ROTATE_270: return 270;
                default: return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }
}
