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
        final java.util.List<TextView> chips = new ArrayList<>();
        String query = "";
        int cat = 0;
        boolean loaded = false;
        static final String[] CATS = {"全部", "用户应用", "系统应用", "最近更新", "占最大", "APK 库"};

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

            // 分类条：横向能滑，跟商店那种一排档位一样
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Icons.dp(a, 12);
        hs.setLayoutParams(hlp);
        LinearLayout row1 = new LinearLayout(a);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(row1);
        box.addView(hs);
        chips.clear();
        for (int i = 0; i < CATS.length; i++) {
            final int k = i;
            TextView c = chip(CATS[i], i == 0, () -> {
                cat = k;
                syncChips();
                render();
            });
            chips.add(c);
            row1.addView(c);
        }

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
            for (int i = 0; i < chips.size(); i++) paint(chips.get(i), i == cat);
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
            if (cat == 5) {
                renderLibrary();
                return;
            }
            shown.clear();
            for (Entry e : all) {
                if (cat == 1 && e.system) continue;
                if (cat == 2 && !e.system) continue;
                if (!query.isEmpty()) {
                    String l = e.label == null ? "" : e.label.toLowerCase(Locale.ROOT);
                    String p = e.pkg == null ? "" : e.pkg.toLowerCase(Locale.ROOT);
                    if (!l.contains(query) && !p.contains(query)) continue;
                }
                shown.add(e);
            }
            if (cat == 3) {
                Collections.sort(shown, (x, y) -> Long.compare(y.updatedAt, x.updatedAt));
            } else if (cat == 4) {
                Collections.sort(shown, (x, y) -> Long.compare(y.size, x.size));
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
                        ? (shown.size() + " 个 · 安装包合计 " + mb(total))
                        : "正在读取应用列表…");
            }
            listBox.removeAllViews();
            int limit = Math.min(shown.size(), 260);
            for (int i = 0; i < limit; i++) {
                listBox.addView(row(shown.get(i)));
            }
            if (shown.isEmpty() && loaded) {
                TextView empty = Icons.label(a, "这里还没有应用", 11.5f, 0x66F7F0EB);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, Icons.dp(a, 32), 0, Icons.dp(a, 32));
                listBox.addView(empty);
            }
        }

        private View row(final Entry e) {
            LinearLayout r = new LinearLayout(a);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Icons.dp(a, 12), Icons.dp(a, 12), Icons.dp(a, 12), Icons.dp(a, 12));
            r.setBackground(new GlassDrawable(r, Icons.dp(a, 18)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Icons.dp(a, 9);
            r.setLayoutParams(lp);

            ImageView icon = new ImageView(a);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Icons.dp(a, 44), Icons.dp(a, 44));
            ilp.rightMargin = Icons.dp(a, 12);
            icon.setLayoutParams(ilp);
            if (e.icon != null) icon.setImageDrawable(e.icon);
            else Icons.set(icon, "grid", 0x99FFC9A5);
            r.addView(icon);

            LinearLayout mid = new LinearLayout(a);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout titleLine = new LinearLayout(a);
            titleLine.setOrientation(LinearLayout.HORIZONTAL);
            titleLine.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = Icons.label(a, e.label == null ? e.pkg : e.label, 14f, 0xFFF7F0EB);
            Icons.bold(name);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titleLine.addView(name, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView tag = Icons.label(a, e.system ? "系统" : "已安装", 9f,
                    e.system ? 0xCCB9A6FF : 0xFF7BE3A8);
            GradientDrawable tg = new GradientDrawable();
            tg.setCornerRadius(Icons.dp(a, 4));
            tg.setColor(e.system ? 0x1FB9A6FF : 0x1F7BE3A8);
            tag.setBackground(tg);
            tag.setPadding(Icons.dp(a, 5), Icons.dp(a, 1), Icons.dp(a, 5), Icons.dp(a, 1));
            LinearLayout.LayoutParams tgl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tgl.leftMargin = Icons.dp(a, 7);
            titleLine.addView(tag, tgl);
            mid.addView(titleLine);

            TextView sub = Icons.label(a, mb(e.size) + " · " + date(e.updatedAt > 0 ? e.updatedAt : e.installedAt)
                    + (e.version.isEmpty() ? "" : " · v" + e.version), 9.8f, 0x73F7F0EB);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp2.topMargin = Icons.dp(a, 5);
            sub.setLayoutParams(slp2);
            mid.addView(sub);
            r.addView(mid);

            TextView btn = Icons.label(a, "管理", 11.5f, 0xFFFFC9A5);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Icons.dp(a, 15));
            bg.setColor(0x24FFC9A5);
            bg.setStroke(Math.max(1, Icons.dp(a, 0.8f)), 0x66FFC9A5);
            btn.setBackground(bg);
            btn.setPadding(Icons.dp(a, 14), Icons.dp(a, 6), Icons.dp(a, 14), Icons.dp(a, 6));
            Icons.press(btn);
            btn.setOnClickListener(v -> detail(e));
            r.addView(btn);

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

        /** APK 库：提取过的安装包都在这，能装、能发、能删 */
        private void renderLibrary() {
            listBox.removeAllViews();
            File dir = new File(a.getExternalFilesDir(null), "apk");
            File[] files = dir.isDirectory() ? dir.listFiles(
                    (d, n) -> n != null && n.toLowerCase(Locale.ROOT).endsWith(".apk")) : null;
            if (files == null || files.length == 0) {
                if (countTv != null) countTv.setText("还没有提取过安装包");
                TextView empty = Icons.label(a,
                        "在「全部」里点任意应用 → 提取 APK，\n文件会收进这里，随时能重装或发给别人",
                        11.5f, 0x66F7F0EB);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, Icons.dp(a, 34), 0, Icons.dp(a, 34));
                listBox.addView(empty);
                return;
            }
            java.util.Arrays.sort(files, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
            long total = 0;
            for (File f : files) total += f.length();
            if (countTv != null) countTv.setText(files.length + " 个安装包　·　合计 " + mb(total));
            for (final File f : files) {
                LinearLayout r = new LinearLayout(a);
                r.setOrientation(LinearLayout.HORIZONTAL);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(Icons.dp(a, 12), Icons.dp(a, 11), Icons.dp(a, 12), Icons.dp(a, 11));
                r.setBackground(new GlassDrawable(r, Icons.dp(a, 18)));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Icons.dp(a, 8);
                r.setLayoutParams(lp);

                ImageView ic = new ImageView(a);
                Icons.set(ic, "download", 0x99FFC9A5);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        Icons.dp(a, 20), Icons.dp(a, 20));
                ilp.rightMargin = Icons.dp(a, 12);
                ic.setLayoutParams(ilp);
                r.addView(ic);

                LinearLayout col = new LinearLayout(a);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setLayoutParams(new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView n = Icons.label(a, f.getName(), 12.5f, 0xFFF7F0EB);
                n.setMaxLines(1);
                n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                col.addView(n);
                TextView sub = Icons.label(a, mb(f.length()), 9.5f, 0x73F7F0EB);
                col.addView(sub);
                r.addView(col);

                Icons.press(r);
                r.setOnClickListener(v -> libraryActions(f));
                listBox.addView(r);
            }
        }

        private void libraryActions(final File f) {
            Sheet.show(a, f.getName(),
                    new String[]{"play", "share", "trash", "close"},
                    new String[]{"安装", "分享", "删除", "关闭"},
                    which -> {
                        if (which == 0) installApk(f);
                        else if (which == 1) SaveUtil.shareFile(a, f,
                                "application/vnd.android.package-archive", "分享安装包");
                        else if (which == 2) {
                            if (f.delete()) {
                                host.toast("已删除");
                                render();
                            }
                        }
                    });
        }

        private void installApk(File f) {
            try {
                Uri uri = androidx.core.content.FileProvider.getUriForFile(a,
                        a.getPackageName() + SaveUtil.AUTHORITY_SUFFIX, f);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
            } catch (Throwable t) {
                host.toast("打不开安装器");
            }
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