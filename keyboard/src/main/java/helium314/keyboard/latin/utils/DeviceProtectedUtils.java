/*
 * Copyright (C) 2012 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.latin.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.File;

public final class DeviceProtectedUtils {

    static final String TAG = DeviceProtectedUtils.class.getSimpleName();
    private static final String KEYBOARD_PREFS_NAME = "rhema_keyboard_prefs";
    private static SharedPreferences prefs;

    public static synchronized SharedPreferences getSharedPreferences(final Context context) {
        if (prefs != null)
            return prefs;
        final Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        try {
            prefs = appContext.getSharedPreferences(KEYBOARD_PREFS_NAME, Context.MODE_PRIVATE);
            return prefs;
        } catch (IllegalStateException e) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Log.i(TAG, "Credential encrypted storage unavailable, falling back to device protected storage");
                final Context dpContext = getDeviceProtectedContext(appContext);
                prefs = dpContext.getSharedPreferences(KEYBOARD_PREFS_NAME, Context.MODE_PRIVATE);
                return prefs;
            }
            throw e;
        }
    }

    // keep this private to avoid accidental use of device protected context anywhere in the app
    private static Context getDeviceProtectedContext(final Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return context;
        final Context ctx = context.isDeviceProtectedStorage() ? context : context.createDeviceProtectedStorageContext();
        return ctx != null ? ctx : context;
    }

    public static File getFilesDir(final Context context) {
        final Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        try {
            final File dir = appContext.getFilesDir();
            if (dir != null) return dir;
        } catch (IllegalStateException ignored) { }
        return getDeviceProtectedContext(appContext).getFilesDir();
    }

    private DeviceProtectedUtils() {
        // This utility class is not publicly instantiable.
    }
}
