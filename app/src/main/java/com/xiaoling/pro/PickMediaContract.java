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
        // 老系统：只走系统「文件/图片」选择器（DocumentsUI，唯一响应者，不会弹“选择要使用的应用”），
        // 里面就是带缩略图的图片网格。ACTION_PICK 在没装系统图库的机器上会弹出
        // “MT管理器 / 文件”那种应用选择框，所以彻底不用它。
        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        open.addCategory(Intent.CATEGORY_OPENABLE);
        open.setType(isVideo ? "video/*" : "image/*");
        open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return open;
    }

    @Nullable
    @Override
    public Uri parseResult(int resultCode, @Nullable Intent intent) {
        if (resultCode != Activity.RESULT_OK || intent == null) return null;
        return intent.getData();
    }
}