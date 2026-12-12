package com.xiaoling.pro;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.activity.result.contract.ActivityResultContract;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** 选图/选视频：直接打开 App 自建的相册网格（不再交给系统文件管理器） */
public class GalleryContract extends ActivityResultContract<Boolean, Uri> {

    @NonNull
    @Override
    public Intent createIntent(@NonNull Context context, Boolean video) {
        return new Intent(context, GalleryPickerActivity.class)
                .putExtra(GalleryPickerActivity.EXTRA_VIDEO, video != null && video);
    }

    @Nullable
    @Override
    public Uri parseResult(int resultCode, @Nullable Intent intent) {
        if (resultCode != android.app.Activity.RESULT_OK || intent == null) return null;
        return intent.getData();
    }
}
