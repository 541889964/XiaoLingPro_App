package com.xiaoling.pro;

import android.text.SpannableStringBuilder;
import android.widget.TextView;

import java.util.WeakHashMap;

/**
 * 流式文字增量刷新：用同一个 SpannableStringBuilder 只追加新尾巴，
 * 避免每个 delta 都 setText(全文) 触发整段重新布局 → 长文流式也能跟手。
 */
public final class StreamText {

    private static final WeakHashMap<TextView, SpannableStringBuilder> BUFS = new WeakHashMap<>();

    private StreamText() {
    }

    public static void update(TextView tv, String full) {
        if (tv == null) return;
        String s = full == null ? "" : full;
        SpannableStringBuilder sb = BUFS.get(tv);
        if (sb == null) {
            sb = new SpannableStringBuilder();
            tv.setText(sb, TextView.BufferType.SPANNABLE);
            BUFS.put(tv, sb);
        }
        String prev = sb.toString();
        if (s.startsWith(prev)) {
            if (s.length() > prev.length()) sb.append(s, prev.length(), s.length());
        } else {
            sb.replace(0, sb.length(), s);
        }
    }

    /** 流式结束后释放缓冲，后续可以直接 setText(最终文本)。 */
    public static void release(TextView tv) {
        if (tv != null) BUFS.remove(tv);
    }
}