package com.xiaoling.pro;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.CircleCrop;

/**
 * 作者名片页。
 * 视觉与文案都集中在这里，改名字 / 抖音号 / 邮箱只要改下面四个常量。
 */
public class AuthorActivity extends AppCompatActivity {

    public static final String AUTHOR_NAME = "玄意";
    public static final String DOUYIN_ID = "Xuanyi521ybz1314";
    public static final String EMAIL = "18473799542@163.com";
    /** 官网地址：分享应用 / 复制链接都指向这里，受方打开即可下载 */
    public static final String SITE_URL = "https://541889964.github.io/xiaolingpro-site/";
    public static final String BIO = "把复杂的东西收进一个按钮里。喜欢做小而顺手的工具，也喜欢把细节磨到顺手为止。";
    public static final String DOUYIN_PKG = "com.ss.android.ugc.aweme";
    public static final String DOUYIN_WEB = "https://www.douyin.com/";

    private ActivityResultLauncher<Boolean> pickAvatar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_author);
        Backdrop.apply(this);

        pickAvatar = registerForActivityResult(new PickMediaContract(), uri -> {
            if (uri == null) return;
            UserProfile.saveAvatar(this, uri);
            bindAvatar();
            Toast.makeText(this, "头像已更新", Toast.LENGTH_SHORT).show();
        });
        bindAvatar();
        bindInfo();
        bindActions();
        playEnterAnimation();
    }

    /** 优先用用户选的头像，其次 author_avatar，都没有才是「玄」字 */
    private void bindAvatar() {
        final TextView fallback = findViewById(R.id.tvAvatar);
        final ImageView avatar = findViewById(R.id.ivAvatar);
        String saved = UserProfile.avatar(this);
        int resId = getResources().getIdentifier("author_avatar", "drawable", getPackageName());

        Object src = null;
        if (!saved.isEmpty()) src = WallpaperUtil.toUri(saved);
        else if (resId != 0) src = resId;

        if (src == null) {
            fallback.setVisibility(View.VISIBLE);
            avatar.setVisibility(View.GONE);
        } else {
            fallback.setVisibility(View.GONE);
            avatar.setVisibility(View.VISIBLE);
            Glide.with(this).load(src).transform(new CircleCrop()).into(avatar);
        }

        View.OnClickListener pick = v -> pickAvatar.launch(false);
        avatar.setOnClickListener(pick);
        fallback.setOnClickListener(pick);
        avatar.setOnLongClickListener(v -> {
            UserProfile.setAvatar(this, "");
            bindAvatar();
            Toast.makeText(this, "已恢复默认头像", Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    private void bindInfo() {
        TextView ver = findViewById(R.id.tvVersion);
        if (ver != null) {
            long boot = Crash.lastBootMs(this);
            ver.setText("小灵 Pro " + BuildConfig.VERSION_NAME + " · 一个人做的播放器"
                    + (boot > 0 ? "\n冷启动 " + boot + " ms" : ""));
        }
        ((TextView) findViewById(R.id.tvDouyin)).setText(DOUYIN_ID);
        ((TextView) findViewById(R.id.tvEmail)).setText(EMAIL);
        ((TextView) findViewById(R.id.tvBio)).setText(BIO);
        ((TextView) findViewById(R.id.tvQrHint)).setText("抖音搜索：" + DOUYIN_ID);

        ImageView qr = findViewById(R.id.ivQr);
        int qrId = getResources().getIdentifier("author_qr", "drawable", getPackageName());
        if (qrId != 0) {
            qr.setImageResource(qrId);
            qr.setVisibility(View.VISIBLE);
        }
    }

    private void bindActions() {
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        findViewById(R.id.btnCopyId).setOnClickListener(v -> copy("抖音号", DOUYIN_ID));
        findViewById(R.id.btnCopyMail).setOnClickListener(v -> copy("邮箱", EMAIL));

        findViewById(R.id.btnDouyin).setOnClickListener(v -> openDouyin());
        findViewById(R.id.btnMail).setOnClickListener(v -> sendMail());
        findViewById(R.id.btnShare).setOnClickListener(v -> shareCard());

        findViewById(R.id.tvEmail).setOnClickListener(v -> copy("邮箱", EMAIL));
        findViewById(R.id.tvDouyin).setOnClickListener(v -> copy("抖音号", DOUYIN_ID));

        int[] ids = {R.id.btnBack, R.id.btnCopyId, R.id.btnCopyMail, R.id.btnDouyin,
                R.id.btnMail, R.id.btnShare};
        for (int id : ids) {
            View v = findViewById(id);
            if (v != null) Icons.press(v);
        }
    }

    /** 优先拉起抖音 App，没装就开网页；同时把账号复制到剪贴板，方便直接搜索 */
    private void openDouyin() {
        copy("抖音号", DOUYIN_ID);
        PackageManager pm = getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(DOUYIN_PKG);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
            toast("抖音号已复制，粘贴即可搜索");
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(DOUYIN_WEB)));
            toast("未安装抖音，已打开网页版");
        } catch (Exception e) {
            toast("抖音号已复制：" + DOUYIN_ID);
        }
    }

    private void sendMail() {
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + EMAIL));
        intent.putExtra(Intent.EXTRA_SUBJECT, "小灵 Pro 反馈");
        try {
            startActivity(intent);
        } catch (Exception e) {
            copy("邮箱", EMAIL);
            toast("没有可用的邮件 App，邮箱已复制");
        }
    }

    private void shareCard() {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "小灵 Pro · 作者名片");
        send.putExtra(Intent.EXTRA_TEXT,
                "小灵 Pro 作者：" + AUTHOR_NAME + "\n抖音号：" + DOUYIN_ID + "\n邮箱：" + EMAIL
                        + "\n官网下载：" + SITE_URL);
        startActivity(Intent.createChooser(send, "分享作者名片"));
    }

    private void copy(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Haptics.done(this);
            toast(label + "已复制");
        }
    }

    /** 依次淡入上浮，做出名片"展开"的感觉 */
    private void playEnterAnimation() {
        int[] ids = new int[]{
                R.id.barTop, R.id.avatarBox, R.id.nameRow, R.id.tvRole,
                R.id.chipRow, R.id.tvBio, R.id.infoCard, R.id.actionRow,
                R.id.qrCard, R.id.tvFooter
        };
        for (int i = 0; i < ids.length; i++) {
            View v = findViewById(ids[i]);
            if (v == null) continue;
            v.setAlpha(0f);
            v.setTranslationY(36f);
            v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(50L * i)
                    .setDuration(420L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}