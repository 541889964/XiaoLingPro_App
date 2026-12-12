
package com.xiaoling.pro;
import android.app.DownloadManager; import android.content.Context; import android.net.Uri; import android.os.Environment;
public class DownloadUtil {
    public static void download(Context ctx, String url, String title) {
        DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
        req.setTitle(title); req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, title);
        req.addRequestHeader("User-Agent", "Mozilla/5.0"); req.addRequestHeader("Referer", "https://www.douyin.com/");
        ((DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(req);
    }
}
