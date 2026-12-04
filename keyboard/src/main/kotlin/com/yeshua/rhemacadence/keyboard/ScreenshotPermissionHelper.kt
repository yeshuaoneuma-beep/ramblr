// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Runtime media permission classification for optional on-device screenshot auto-detection.
 *
 * On Android 14+ (API 34+), users may select "Select photos and videos" which grants
 * [Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED] without [Manifest.permission.READ_MEDIA_IMAGES].
 * That limited grant only exposes previously selected photos and cannot auto-detect newly taken
 * screenshots, so it is surfaced explicitly as [PARTIAL_LIMITED].
 */
enum class ScreenshotAccessState {
    FULL_GRANTED,
    PARTIAL_LIMITED,
    DENIED,
}

object ScreenshotPermissionHelper {

    fun classifyAccessState(
        sdkInt: Int,
        hasReadMediaImages: Boolean,
        hasVisualUserSelected: Boolean,
        hasReadExternalStorage: Boolean,
    ): ScreenshotAccessState = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> when {
            hasReadMediaImages -> ScreenshotAccessState.FULL_GRANTED
            hasVisualUserSelected -> ScreenshotAccessState.PARTIAL_LIMITED
            else -> ScreenshotAccessState.DENIED
        }
        sdkInt == Build.VERSION_CODES.TIRAMISU -> {
            if (hasReadMediaImages) ScreenshotAccessState.FULL_GRANTED else ScreenshotAccessState.DENIED
        }
        else -> {
            if (hasReadExternalStorage) ScreenshotAccessState.FULL_GRANTED else ScreenshotAccessState.DENIED
        }
    }

    fun getAccessState(
        context: Context,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): ScreenshotAccessState {
        val hasImages = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        val hasVisualSelected = if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        val hasLegacyStorage = if (sdkInt <= Build.VERSION_CODES.S_V2) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        return classifyAccessState(
            sdkInt = sdkInt,
            hasReadMediaImages = hasImages,
            hasVisualUserSelected = hasVisualSelected,
            hasReadExternalStorage = hasLegacyStorage,
        )
    }

    fun hasFullAccess(context: Context): Boolean =
        getAccessState(context) == ScreenshotAccessState.FULL_GRANTED

    fun requiredRuntimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        sdkInt == Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
        )
        else -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
        )
    }
}
