# ---- 小灵 Pro 混淆保留规则 ----

# 保留应用自身类（避免被裁掉字段/方法）
-keep class com.xiaoling.pro.** { *; }

# ---- ExoPlayer ----
-keep class com.google.android.exoplayer2.** { *; }
-dontwarn com.google.android.exoplayer2.**

# ---- libVLC：JNI 回调与原生方法 ----
-keep class org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**

# ---- Glide ----
-keep class com.bumptech.glide.** { *; }
-dontwarn com.bumptech.glide.**

# ---- OkHttp / Okio ----
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# ---- JSON / 反射常用 ----
-keepclassmembers class * {
    @org.json.JSONObject <fields>;
}

# 保留 native 方法不被改名
-keepclasseswithmembernames class * {
    native <methods>;
}

# OkHttp / 内置语音识别走标准 Java + TLS，无需额外 keep native 模型
