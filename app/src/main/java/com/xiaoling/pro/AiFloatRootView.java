package com.xiaoling.pro;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.widget.FrameLayout;

/** 悬浮聊天窗的根视图：拦截返回键先收起悬浮窗，不影响底层应用。 */
public class AiFloatRootView extends FrameLayout {

    public Runnable onBack;
    /** 悬浮窗拿到输入焦点时回调：Android 10+ 只有拿到焦点才能读取剪贴板。 */
    public Runnable onWindowFocus;

    public AiFloatRootView(Context c) {
        super(c);
    }

    public AiFloatRootView(Context c, AttributeSet attrs) {
        super(c, attrs);
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus && onWindowFocus != null) onWindowFocus.run();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null && event.getAction() == KeyEvent.ACTION_UP
                && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (onBack != null) {
                onBack.run();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
}