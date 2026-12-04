// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.view.animation.PathInterpolator

/**
 * Calibrated motion splines and animation-scale guard for `:keyboard` surfaces.
 * Always consult [areAnimationsEnabled] so Robolectric and animator-scale-0 devices
 * snap immediately with zero pending animators.
 */
object KeyboardMotionUtil {
    val ENTER_INTERPOLATOR = PathInterpolator(0.2f, 0f, 0f, 1f)
    val EXIT_INTERPOLATOR = PathInterpolator(0.3f, 0f, 1f, 1f)

    const val DURATION_SWIPE_OUT_MS = 150L
    const val DURATION_UNDO_FADE_MS = 140L
    const val DURATION_TOOLBAR_EXPAND_MS = 180L
    const val DURATION_TOOLBAR_COLLAPSE_MS = 140L
    const val DURATION_PANEL_ENTER_MS = 200L
    const val DURATION_PANEL_EXIT_MS = 160L
    const val DURATION_ICON_MORPH_MS = 150L
    const val PANEL_GLIDE_DP = 12f

    fun areAnimationsEnabled(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        return scale != 0f && ValueAnimator.areAnimatorsEnabled()
    }
}
