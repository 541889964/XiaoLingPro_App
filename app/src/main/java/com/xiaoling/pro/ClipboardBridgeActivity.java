package com.xiaoling.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

/**
 * 安卓 10+ 禁止后台悬浮窗服务读取剪贴板，所以用户明确说“解析抖音链接”且服务直读为空时，
 * 由这个 1×1 全透明 Activity 短暂取得窗口焦点，替服务再读一次剪贴板，读完立刻把文本交回服务并消失。
 */
public class ClipboardBridgeActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean done;
    private int tries = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            // 需要焦点才能读剪贴板，上面 NOT_FOCUSABLE 不行；改为 1×1 透明小窗
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            getWindow().setLayout(1, 1);
        } catch (Exception ignored) {
        }
        View v = new View(this);
        setContentView(v);
        h.postDelayed(this::attempt, 50);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) h.postDelayed(this::attempt, 30);
    }

    private String readClip() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return "";
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            return cs == null ? "" : cs.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void attempt() {
        if (done) return;
        String text = readClip();
        String lower = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        if (!text.isEmpty() && (lower.contains("douyin.com") || lower.contains("iesdouyin.com"))) {
            finishWith(text);
            return;
        }
        if (tries++ < 10) {
            h.postDelayed(this::attempt, 90);
            return;
        }
        finishWith("");
    }

    private void finishWith(String text) {
        if (done) return;
        done = true;
        try {
            h.removeCallbacksAndMessages(null);
        } catch (Exception ignored) {
        }
        try {
            Intent s = new Intent(this, AiBubbleService.class);
            s.setAction(AiBubbleService.ACTION_CLIPBOARD_RESULT);
            if (text != null && !text.isEmpty()) {
                s.putExtra(AiBubbleService.EXTRA_CLIP_TEXT, text);
            }
            startService(s);
        } catch (Exception ignored) {
        }
        finish();
        try { overridePendingTransition(0, 0); } catch (Exception ignored) {}
    }
}
