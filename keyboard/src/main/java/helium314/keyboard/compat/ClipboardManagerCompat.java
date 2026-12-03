// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.compat;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.PersistableBundle;

public class ClipboardManagerCompat {
    private static final String EXTRA_IS_SENSITIVE_LEGACY = "android.content.extra.IS_SENSITIVE";

    public static void clearPrimaryClip(ClipboardManager cm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                cm.clearPrimaryClip();
            } catch (Exception e) {
                // workaround for system-caused crash in https://github.com/HeliBorg/HeliBoard/issues/203
                cm.setPrimaryClip(ClipData.newPlainText("", ""));
            }
        } else {
            cm.setPrimaryClip(ClipData.newPlainText("", ""));
        }
    }

    public static long getClipTimestampOrZero(ClipData cd) {
        if (cd != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && cd.getDescription() != null) {
            return Math.max(0L, cd.getDescription().getTimestamp());
        }
        return 0L;
    }

    public static Long getClipTimestamp(ClipData cd) {
        final long timestamp = getClipTimestampOrZero(cd);
        if (timestamp > 0L) {
            return timestamp;
        }
        return System.currentTimeMillis();
    }

    private static boolean isSensitiveExtra(final PersistableBundle extras, final String key) {
        return extras.getBoolean(key, false) || extras.getInt(key, 0) == 1;
    }

    public static Boolean getClipSensitivity(final ClipDescription cd) {
        if (cd == null) {
            return false;
        }
        final PersistableBundle extras = cd.getExtras();
        if (extras == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && isSensitiveExtra(extras, ClipDescription.EXTRA_IS_SENSITIVE)) {
            return true;
        }
        return isSensitiveExtra(extras, EXTRA_IS_SENSITIVE_LEGACY);
    }
}
