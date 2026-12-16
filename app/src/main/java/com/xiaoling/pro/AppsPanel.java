package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 软件页：本机应用清单一览。
 *
 * 不联网、不爬别人的分发站，做的是真正用得上的事：
 * 看装了什么、占了多大、什么时候装的，一键把安装包提取出来分享，或者直接卸载。
 */
public final class AppsPanel {

    public interface Host {
        void toast(String msg);
    }

    private AppsPanel() {
    }

    private static final class Entry {
        String label;
        String pkg;
        String version;
        long size;
        long installedAt;
        long updatedAt;
        boolean system;
        Drawable icon;
        int targetSdk;
    }

    private static final class Impl {
        final Activity a;
        final Host host;
        final List<Entry> all = new ArrayList<>();
        final List<Entry> shown = new ArrayList<>();
        LinearLayout listBox;
        TextView countTv;
        TextView chipUser, chipAll, sortName, sortSize, sortTime;
        String query = "";
        boolean withSystem = false;
        int sort = 0;
        boolean loaded = false;

        Impl(Activity a, Host host) {
            this.a = a;
            this.host = host;
        }

        void build(LinearLayout box) {
            box.removeAllViews();
            int pad = Icons.dp(a, 2);

            EditText search = new EditText(a);
            search.setHint("搜应用名 / 包名");
            search.setSingleLine(true);
            search.setTextColor(0xFFF7F0EB);
            search.setHintTextColor(0x59F7F0EB);
            search.setTextSize(13f);
            search.setBackground(new GlassDrawable(search, Icons.dp(a, 24)));
            search.setPadding(Icons.dp(a, 18), Icons.dp(a, 12), Icons.dp(a, 18), Icons.dp(a, 12));
            search.setOnFocusChangeListener((v, has) -> search.setSelected(has));
            search.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int st, int c, int aft) {
                }

                @Override
                public void onTextChanged(CharSequence s, int st, int b, int c) {
                    query = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                    render();
                }

                @Override
                public void afterTextChanged(Editable s) {
                }
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            search.setLayoutParams(slp);
            box.addView(search);

            LinearLayout row1 = new LinearLayout(a);
            row1.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams r1 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            r1.topMargin = Icons.dp(a, 12);
            row1.setLayoutParams(r1);
            chipUser = chip("用户应用", true, () -> {
                withSystem = false;
                syncChips();
                render();
            });
            chipAll = chip("全部应用", false, () -> {
                withSystem = true;
                syncChips();
                render();
            });
            row1.addView(chipUser);
            row1.addView(chipAll);
            box.addView(row1);

            LinearLayout row2 = new LinearLayout(a);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            r2.topMargin = Icons.dp(a, 8);
            row2.setLayoutParams(r2);
            sortName = chip("名称", true, () -> {
                sort = 0;
                syncChips();
                render();
            });
            sortSize = chip("大小", false, () -> {
                sort = 1;
                syncChips();
                render();
            });
            sortTime = chip("最近安装", false, () -> {
                sort = 2;
                syncChips();
                render();
            });
            row2.addView(sortName);
            row2.addView(sortSize);
            row2.addView(sortTime);
            box.addView(row2);

            countTv = Icons.label(a, "正在读取应用列表…", 10.5f, 0x66F7F0EB);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = Icons.dp(a, 12);
            clp.leftMargin = pad;
            countTv.setLayoutParams(clp);
            box.addView(countTv);

            listBox = new LinearLayout(a);
            listBox.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = Icons.dp(a, 8);
            listBox.setLayoutParams(llp);
            box.addView(listBox);

            load();
        }

        private TextView chip(String text, boolean on, Runnable click) {
            TextView t = Icons.label(a, text, 11.5f, on ? 0xFFFFC9A5 : 0xFFF7F0EB);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Icons.dp(a, 15));
            bg.setColor(on ? 0x2EFFC9A5 : 0x14FFFFFF);
            bg.setStroke(Icons.dp(a, 0.8f), on ? 0x88FFC9A5 : 0x33FFC9A5);
            t.setBackground(bg);
            t.setPadding(Icons.dp(a, 12), Icons.dp(a, 6), Icons.dp(a, 12), Icons.dp(a, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Icons.dp(a, 7);
            t.setLayoutParams(lp);
            t.setClickable(true);
            Icons.press(t);
            t.setOnClickListener(v -> click.run());
            return t;
        }

        private void paint(TextView t, boolean on) {
            t.setTextColor(on ? 0xFFFFC9A5 : 0xFFF7F0EB);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Icons.dp(a, 15));
            g.setColor(on ? 0x2EFFC9A5 : 0x14FFFFFF);
            g.setStroke(Icons.dp(a, 0.8f), on ? 0x88FFC9A5 : 0x33FFC9A5);
            t.setBackground(g);
        }

        private void syncChips() {
            paint(chipUser, !withSystem);
            paint(chipAll, withSystem);
            paint(sortName, sort == 0);
            paint(sortSize, sort == 1);
            paint(sortTime, sort == 2);
        }

        private void load() {
            new Thread(() -> {
                PackageManager pm = a.getPackageManager();
                List<Entry> out = new ArrayList<>();
                List<PackageInfo> pkgs;
                try {
                    pkgs = pm.getInstalledPackages(0);
                } catch (Throwable t) {
                    pkgs = new ArrayList<>();
                }
                for (PackageInfo pi : pkgs) {
                    if (pi == null || pi.applicationInfo == null) continue;
                    ApplicationInfo ai = pi.applicationInfo;
                    if (a.getPackageName().equals(ai.packageName)) continue;
                    Entry e = new Entry();
                    e.pkg = ai.packageName;
                    try {
                        e.label = String.valueOf(pm.getApplicationLabel(ai));
                    } catch (Throwable t) {
                        e.label = ai.packageName;
                    }
                    e.version = pi.versionName == null ? "" : pi.versionName;
                    e.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    e.installedAt = pi.firstInstallTime;
                    e.updatedAt = pi.lastUpdateTime;
                    e.targetSdk = ai.targetSdkVersion;
                    try {
                        e.icon = pm.getApplicationIcon(ai);
                    } catch (Throwable ignored) {
                    }
                    if (ai.sourceDir != null) {
                        File f = new File(ai.sourceDir);
                        e.size = f.exists() ? f.length() : 0L;
                    }
                    out.add(e);
                }
                Collections.sort(out, (x, y) -> {
                    String lx = x.label == null ? "" : x.label;
                    String ly = y.label == null ? "" : y.label;
                    return java.text.Collator.getInstance(Locale.CHINA).compare(lx, ly);
                });
                a.runOnUiThread(() -> {
                    all.clear();
                    all.addAll(out);
                    loaded = true;
                    render();
                });
            }, "apps-load").start();
        }

        private void render() {
            if (listBox == null) return;
            shown.clear();
            for (Entry e : all) {
                if (!withSystem && e.system) continue;
                if (!query.isEmpty()) {
                    String l = e.label == null ? "" : e.label.toLowerCase(Locale.ROOT);
                    String p = e.pkg == null ? "" : e.pkg.toLowerCase(Locale.ROOT);
                    if (!l.contains(query) && !p.contains(query)) continue;
                }
                shown.add(e);
            }
            if (sort == 1) {
                Collections.sort(shown, (x, y) -> Long.compare(y.size, x.size));
            } else if (sort == 2) {
                Collections.sort(shown, (x, y) -> Long.compare(y.installedAt, x.installedAt));
            } else {
                Collections.sort(shown, (x, y) -> {
                    String lx = x.label == null ? "" : x.label;
                    String ly = y.label == null ? "" : y.label;
                    return java.text.Collator.getInstance(Locale.CHINA).compare(lx, ly);
                });
            }
            if (countTv != null) {
                long total = 0;
                for (Entry e : shown) total += e.size;
                countTv.setText(loaded
                        ? (shown.size() + " 个应用　·　安装包合计 " + mb(total))
                        : "正在读取应用列表…");
            }
            listBox.removeAllViews();
            int limit = Math.min(shown.size(), 300);
            for (int i = 0; i < limit; i++) {
                listBox.addView(row(shown.get(i)));
            }
            if (shown.isEmpty() && loaded) {
                TextView empty = Icons.label(a, "没有匹配的应用", 11.5f, 0x66F7F0EB);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, Icons.dp(a, 30), 0, Icons.dp(a, 30));
                listBox.addView(empty);
            }
        }

        private View row(final Entry e) {
            LinearLayout r = new LinearLayout(a);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Icons.dp(a, 12), Icons.dp(a, 10), Icons.dp(a, 12), Icons.dp(a, 10));
            r.setBackground(new GlassDrawable(r, Icons.dp(a, 18)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Icons.dp(a, 8);
            r.setLayoutParams(lp);

            ImageView icon = new ImageView(a);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(a, 38), Icons.dp(a, 38));
            ilp.rightMargin = Icons.dp(a, 12);
            icon.setLayoutParams(ilp);
            if (e.icon != null) icon.setImageDrawable(e.icon);
            else Icons.set(icon, "grid", 0x99FFC9A5);
            r.addView(icon);

            LinearLayout mid = new LinearLayout(a);
            mid.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mid.setLayoutParams(mlp);
            TextView name = Icons.label(a, e.label == null ? e.pkg : e.label, 13.5f, 0xFFF7F0EB);
            Icons.bold(name);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(name);
            TextView sub = Icons.label(a, e.pkg + (e.version.isEmpty() ? "" : "  ·  " + e.version),
                    9.5f, 0x73F7F0EB);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp2.topMargin = Icons.dp(a, 4);
            sub.setLayoutParams(slp2);
            mid.addView(sub);
            r.addView(mid);

            TextView size = Icons.label(a, mb(e.size), 10.5f, 0x99F7F0EB);
            LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            zlp.rightMargin = Icons.dp(a, 10);
            size.setLayoutParams(zlp);
            r.addView(size);

            ImageView more = new ImageView(a);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    Icons.dp(a, 22), Icons.dp(a, 22));
            more.setLayoutParams(olp);
            Icons.set(more, "more", 0x8CF7F0EB);
            r.addView(more);

            Icons.press(r);
            r.setOnClickListener(v -> detail(e));
            return r;
        }

        private void detail(final Entry e) {
            StringBuilder b = new StringBuilder();
            b.append("包名　").append(e.pkg).append('\n');
            b.append("版本　").append(e.version.isEmpty() ? "—" : e.version).append('\n');
            b.append("安装包　").append(mb(e.size)).append('\n');
            b.append("targetSdk　").append(e.targetSdk).append('\n');
            b.append("安装于　").append(date(e.installedAt)).append('\n');
            if (e.updatedAt > 0) b.append("更新于　").append(date(e.updatedAt));
            GlassDialog.make(a)
                    .title(e.label == null ? e.pkg : e.label)
                    .icon("grid")
                    .message(b.toString())
                    .primary("打开", d -> open(e))
                    .secondary("提取 APK", d -> extract(e))
                    .tertiary("更多", d -> more(e))
                    .show();
        }

        private void more(final Entry e) {
            Sheet.show(a, e.label == null ? e.pkg : e.label,
                    new String[]{"share", "trash", "settings", "close"},
                    new String[]{"分享安装包", "卸载", "系统应用信息", "关闭"},
                    which -> {
                        if (which == 0) extractShare(e);
                        else if (which == 1) uninstall(e);
                        else if (which == 2) sysInfo(e);
                    });
        }

        private void open(Entry e) {
            try {
                Intent i = a.getPackageManager().getLaunchIntentForPackage(e.pkg);
                if (i == null) {
                    host.toast("这个应用没有可打开的界面");
                    return;
                }
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
            } catch (Throwable t) {
                host.toast("打开失败");
            }
        }

        private void uninstall(Entry e) {
            try {
                Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + e.pkg));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
            } catch (Throwable t) {
                host.toast("无法卸载");
            }
        }

        private void sysInfo(Entry e) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + e.pkg));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
            } catch (Throwable t) {
                host.toast("打不开系统页面");
            }
        }

        /** 把 APK 从系统目录复制到应用私有目录，返回文件 */
        private File copyApk(Entry e) {
            try {
                PackageManager pm = a.getPackageManager();
                ApplicationInfo ai = pm.getApplicationInfo(e.pkg, 0);
                if (ai.sourceDir == null) return null;
                File src = new File(ai.sourceDir);
                if (!src.exists()) return null;
                String base = (e.label == null ? e.pkg : e.label).replaceAll("[\\\\/:*?\"<>|]", "_");
                File dir = new File(a.getExternalFilesDir(null), "apk");
                if (!dir.exists() && !dir.mkdirs()) return null;
                File out = new File(dir, base + "_" + (e.version.isEmpty() ? "" : e.version) + ".apk");
                if (out.exists() && out.length() == src.length()) return out;
                FileInputStream in = new FileInputStream(src);
                FileOutputStream os = new FileOutputStream(out);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                in.close();
                os.close();
                return out;
            } catch (Throwable t) {
                return null;
            }
        }

        private void extract(Entry e) {
            host.toast("正在提取…");
            new Thread(() -> {
                final File f = copyApk(e);
                a.runOnUiThread(() -> {
                    if (f == null) {
                        host.toast("提取失败");
                        return;
                    }
                    Haptics.done(a);
                    GlassDialog.make(a).title("已提取").icon("check")
                            .message(f.getAbsolutePath())
                            .primary("分享", d -> SaveUtil.shareFile(a, f,
                                    "application/vnd.android.package-archive", "分享安装包"))
                            .secondary("知道了", null)
                            .show();
                });
            }, "apk-copy").start();
        }

        private void extractShare(final Entry e) {
            new Thread(() -> {
                final File f = copyApk(e);
                a.runOnUiThread(() -> {
                    if (f == null) {
                        host.toast("提取失败");
                        return;
                    }
                    SaveUtil.shareFile(a, f, "application/vnd.android.package-archive", "分享安装包");
                });
            }, "apk-copy2").start();
        }

        private String mb(long bytes) {
            if (bytes <= 0) return "—";
            double m = bytes / 1024.0 / 1024.0;
            if (m >= 1024) return String.format(Locale.US, "%.2f GB", m / 1024);
            if (m >= 100) return String.format(Locale.US, "%.0f MB", m);
            return String.format(Locale.US, "%.1f MB", m);
        }

        private String date(long t) {
            if (t <= 0) return "—";
            return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(t));
        }
    }

    public static void build(Activity a, LinearLayout box, Host host) {
        if (a == null || box == null) return;
        new Impl(a, host).build(box);
    }
}