package com.xiaoling.pro;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 内置参考声线：按用户上传的夏茉参考音频提取的基频、情绪起伏轮廓选择神经女声。
 * 受云端免费神经 TTS 限制，这里做的是“轮廓/情感接近”，不是逐样本声音克隆。
 */
public final class VoiceProfile {
    private static final String PREF = "xl_voice_profile";
    public static final String DEFAULT_VOICE = "zh-CN-XiaoxiaoNeural";

    public boolean enabled = false;
    public String voice = DEFAULT_VOICE;
    public String label = "";
    public int pitchHz = 0;
    public int ratePct = 0;
    public float energy = 1.0f;
    public int volumePct = 0;
    public float sourcePitchHz = 0f;
    public float sourceDynamics = 0f;
    public int sourcePitchRange = 0;
    public boolean builtIn = false;

    public static VoiceProfile get(Context c) {
        VoiceProfile p = new VoiceProfile();
        try {
            SharedPreferences sp = c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            p.enabled = sp.getBoolean("enabled", false);
            p.voice = sp.getString("voice", DEFAULT_VOICE);
            if (p.voice == null || p.voice.trim().isEmpty()) p.voice = DEFAULT_VOICE;
            p.label = sp.getString("label", "");
            p.pitchHz = sp.getInt("pitch_hz", 0);
            p.ratePct = sp.getInt("rate_pct", 0);
            p.energy = sp.getFloat("energy", 1f);
            p.volumePct = sp.getInt("volume_pct", 0);
            p.sourcePitchHz = sp.getFloat("source_pitch", 0f);
            p.sourceDynamics = sp.getFloat("source_dynamics", 0f);
            p.sourcePitchRange = sp.getInt("source_range", 0);
            p.builtIn = sp.getBoolean("built_in", false);
        } catch (Exception ignored) {
        }
        return p;
    }

    public static void save(Context c, VoiceProfile p) {
        if (p == null) return;
        p.enabled = true;
        c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", true)
                .putString("voice", p.voice)
                .putString("label", p.label)
                .putInt("pitch_hz", p.pitchHz)
                .putInt("rate_pct", p.ratePct)
                .putFloat("energy", p.energy)
                .putInt("volume_pct", p.volumePct)
                .putFloat("source_pitch", p.sourcePitchHz)
                .putFloat("source_dynamics", p.sourceDynamics)
                .putInt("source_range", p.sourcePitchRange)
                .putBoolean("built_in", p.builtIn)
                .apply();
    }

    public static void reset(Context c) {
        c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply();
    }

    /** 参考音频分析结果：中位基频约 314Hz，情绪动态约 0.494，选偏柔亮的小伊神经女声。 */
    public static VoiceProfile builtIn() {
        VoiceProfile p = new VoiceProfile();
        p.enabled = true;
        p.voice = "zh-CN-XiaoyiNeural";
        p.label = "夏茉参考女声";
        p.pitchHz = 33;
        p.ratePct = 0;
        p.energy = 1.35f;
        p.volumePct = 0;
        p.sourcePitchHz = 314f;
        p.sourceDynamics = 0.494f;
        p.sourcePitchRange = 91;
        p.builtIn = true;
        return p;
    }

    public static void ensureBuiltIn(Context c) {
        VoiceProfile p = get(c);
        if (!p.builtIn) save(c, builtIn());
    }

    public static String describe(Context c) {
        VoiceProfile p = get(c);
        if (!p.enabled) return "夏茉参考女声";
        return p.label.isEmpty() ? "夏茉参考女声" : p.label
                + " · 起伏 " + String.format(java.util.Locale.US, "%.1fx", p.energy);
    }
}
