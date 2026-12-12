package com.xiaoling.pro;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;

import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContract;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 选图/选视频：优先走系统照片选择器（Android 13+ 自带 / GMS 版）。
 * 老系统或没有照片选择器的国产 ROM 上，直接打开系统「图库」(ACTION_PICK)，
 * 实在没有图库才退回文件选择——绝不再默认弹文件管理器。
 */
public class PickMediaContract extends ActivityResultContract<Boolean, Uri> {

    @NonNull
    @Override
    public Intent createIntent(@NonNull Context context, Boolean video) {
        boolean isVideo = video != null && video;
        boolean hasPhotoPicker = false;
        try {
            hasPhotoPicker = ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context);
        } catch (Throwable ignored) {
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 || hasPhotoPicker) {
            try {
                return new ActivityResultContracts.PickVisualMedia().createIntent(context,
                        new PickVisualMediaRequest.Builder()
                                .setMediaType(isVideo
                                        ? ActivityResultContracts.PickVisualMedia.VideoOnly.INSTANCE
                                        : ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                                .build());
            } catch (Throwable ignored) {
            }
        }
        // 老系统：直接叫系统图库出来，体验和图片选择器一致
        Intent pick = new Intent(Intent.ACTION_PICK,
                isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        pick.setType(isVideo ? "video/*" : "image/*");
        if (pick.resolveActivity(context.getPackageManager()) != null) return pick;

        Intent get = new Intent(Intent.ACTION_GET_CONTENT);
        get.addCategory(Intent.CATEGORY_OPENABLE);
        get.setType(isVideo ? "video/*" : "image/*");
        return get;
    }

    @Nullable
    @Override
    public Uri parseResult(int resultCode, @Nullable Intent intent) {
        if (resultCode != Activity.RESULT_OK || intent == null) return null;
        return intent.getData();
    }
}