/*
 * Copyright (C) 2012 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.latin.utils;

import androidx.annotation.Nullable;

public final class JniUtils {
    private static final String TAG = JniUtils.class.getSimpleName();
    public static final String JNI_LIB_NAME = "jni_latinime";

    public static final boolean sHaveGestureLib = false;
    private static volatile boolean sIsNativeLibraryLoaded = false;
    @Nullable
    private static volatile String sLoadError = null;

    static {
        try {
            System.loadLibrary(JNI_LIB_NAME);
            sIsNativeLibraryLoaded = true;
            sLoadError = null;
        } catch (UnsatisfiedLinkError | SecurityException e) {
            sIsNativeLibraryLoaded = false;
            final String message = e.getMessage();
            sLoadError = (message == null || message.trim().isEmpty())
                    ? e.getClass().getSimpleName()
                    : e.getClass().getSimpleName() + ": " + message.trim();
            Log.w(TAG, "Could not load native library " + JNI_LIB_NAME, e);
        }
    }

    private JniUtils() {
        // This utility class is not publicly instantiable.
    }

    public static void loadNativeLibrary() {
        // Ensures the static initializer is called
    }

    public static boolean isNativeLibraryLoaded() {
        return sIsNativeLibraryLoaded;
    }

    @Nullable
    public static String getLoadError() {
        return sLoadError;
    }
}
