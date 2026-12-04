// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings.Global
import androidx.core.content.edit
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.json.Json

fun customIconNames(prefs: SharedPreferences) = runCatching {
    Json.decodeFromString<Map<String, String>>(prefs.getString(Settings.PREF_CUSTOM_ICON_NAMES, Defaults.PREF_CUSTOM_ICON_NAMES)!!)
}.getOrElse { emptyMap() }

@SuppressLint("DiscouragedApi")
fun customIconIds(context: Context, prefs: SharedPreferences) = customIconNames(prefs)
    .mapNotNull { entry ->
        val id = runCatching { context.resources.getIdentifier(entry.value, "drawable", context.packageName) }.getOrNull()
        id?.let { entry.key to it }
    }

/** Derive an index from a number of boolean [settingValues], used to access the matching default value in a defaults arraY */
fun findIndexOfDefaultSetting(vararg settingValues: Boolean): Int {
    var i = -1
    return settingValues.sumOf { i++; if (it) 1.shl(i) else 0 }
}

/** Create pref key that is derived from a [number] of boolean conditions. The [index] is as created by [findIndexOfDefaultSetting]. */
fun createPrefKeyForBooleanSettings(prefix: String, index: Int, number: Int): String =
    "${prefix}_${Array(number) { index.shr(it) % 2 == 1 }.joinToString("_")}"

fun getTransitionAnimationScale(context: Context) =
    Global.getFloat(context.contentResolver, Global.TRANSITION_ANIMATION_SCALE, 1f)

fun isFloatingKeyboardEnabled(context: Context) =
    context.prefs().getBoolean(Settings.PREF_FLOATING_ENABLED_PREFIX + context.resources.displayMetrics.widthPixels, false) ||
        isFullFloatKeyboardEnabled(context)

fun setFloatingKeyboardEnabled(context: Context, enabled: Boolean) {
    val w = context.resources.displayMetrics.widthPixels
    context.prefs().edit {
        putBoolean(Settings.PREF_FLOATING_ENABLED_PREFIX + w, enabled)
        if (!enabled) {
            putBoolean(Settings.PREF_FULL_FLOAT_ENABLED_PREFIX + w, false)
        }
    }
}

fun isFullFloatKeyboardEnabled(context: Context): Boolean =
    context.prefs().getBoolean(Settings.PREF_FULL_FLOAT_ENABLED_PREFIX + context.resources.displayMetrics.widthPixels, false)

fun setFullFloatKeyboardEnabled(context: Context, enabled: Boolean) {
    val w = context.resources.displayMetrics.widthPixels
    context.prefs().edit {
        putBoolean(Settings.PREF_FULL_FLOAT_ENABLED_PREFIX + w, enabled)
        putBoolean(Settings.PREF_FLOATING_ENABLED_PREFIX + w, enabled)
    }
}

fun readFloatingAlphaPercent(context: Context): Int =
    context.prefs().getInt(Settings.PREF_FLOATING_ALPHA_PERCENT, Defaults.PREF_FLOATING_ALPHA_PERCENT)
        .coerceIn(0, 100)

fun readTransparencyStyle(context: Context): KeyboardTransparencyStyle =
    KeyboardTransparencyStyle.fromKey(
        context.prefs().getString(Settings.PREF_TRANSPARENCY_STYLE, Defaults.PREF_TRANSPARENCY_STYLE),
    )

fun readFloatingHeight(context: Context): Int {
    val dm = context.resources.displayMetrics
    val screenWidth = dm.widthPixels
    val key = Settings.PREF_FLOATING_HEIGHT_PREFIX + screenWidth
    val showsNumberRow = context.prefs().getBoolean(Settings.PREF_SHOW_NUMBER_ROW, Defaults.PREF_SHOW_NUMBER_ROW)
    val defaultHeight = (ResourceUtils.getDefaultKeyboardHeight(context.resources, showsNumberRow) * 0.84f).toInt()
    val minHeight = (dm.density * 165f).toInt().coerceAtLeast(165)
    val maxHeight = (dm.heightPixels * 0.60f).toInt().coerceAtLeast(minHeight)
    val saved = context.prefs().getInt(key, defaultHeight)
    return saved.coerceIn(minHeight, maxHeight)
}

fun readFloatingWidth(context: Context): Int {
    val dm = context.resources.displayMetrics
    val screenWidth = dm.widthPixels
    val portraitWidth = minOf(dm.widthPixels, dm.heightPixels)
    val isFullFloat = isFullFloatKeyboardEnabled(context)
    if (isFullFloat) {
        val key = Settings.PREF_FULL_FLOAT_WIDTH_PREFIX + screenWidth
        val minWidth = (portraitWidth * 0.88f).toInt().coerceAtLeast((dm.density * 230f).toInt())
        val maxWidth = (screenWidth * 0.98f).toInt().coerceAtLeast(minWidth)
        val defaultWidth = (portraitWidth * 0.97f).toInt().coerceIn(minWidth, maxWidth)
        val saved = context.prefs().getInt(key, defaultWidth)
        return saved.coerceIn(minWidth, maxWidth)
    }
    val key = Settings.PREF_FLOATING_WIDTH_PREFIX + screenWidth
    // K2.4C: Sleek Samsung ~73% portrait width proportions.
    val defaultWidth = (portraitWidth * 0.73f).toInt()
    val minWidth = (portraitWidth * 0.62f).toInt().coerceAtLeast((dm.density * 230f).toInt())
    val maxWidth = (screenWidth * 0.88f).toInt().coerceAtLeast(minWidth)
    val saved = context.prefs().getInt(key, defaultWidth)
    return saved.coerceIn(minWidth, maxWidth)
}

fun setFloatingSize(context: Context, width: Int, height: Int) {
    val dm = context.resources.displayMetrics
    val screenWidth = dm.widthPixels
    val portraitWidth = minOf(dm.widthPixels, dm.heightPixels)
    val isFullFloat = isFullFloatKeyboardEnabled(context)
    val minWidth = if (isFullFloat) {
        (portraitWidth * 0.88f).toInt().coerceAtLeast((dm.density * 230f).toInt())
    } else {
        (portraitWidth * 0.62f).toInt().coerceAtLeast((dm.density * 230f).toInt())
    }
    val maxWidth = if (isFullFloat) {
        (screenWidth * 0.98f).toInt().coerceAtLeast(minWidth)
    } else {
        (screenWidth * 0.88f).toInt().coerceAtLeast(minWidth)
    }
    val widthKey = (if (isFullFloat) Settings.PREF_FULL_FLOAT_WIDTH_PREFIX else Settings.PREF_FLOATING_WIDTH_PREFIX) + screenWidth
    val minHeight = (dm.density * 165f).toInt().coerceAtLeast(165)
    val maxHeight = (dm.heightPixels * 0.60f).toInt().coerceAtLeast(minHeight)
    context.prefs().edit {
        putInt(widthKey, width.coerceIn(minWidth, maxWidth))
        putInt(Settings.PREF_FLOATING_HEIGHT_PREFIX + screenWidth, height.coerceIn(minHeight, maxHeight))
    }
}

fun resetFloatingGeometry(context: Context) {
    val prefs = context.prefs()
    val keysToRemove = prefs.all.keys.filter {
        it.startsWith(Settings.PREF_FLOATING_WIDTH_PREFIX) ||
            it.startsWith(Settings.PREF_FULL_FLOAT_WIDTH_PREFIX) ||
            it.startsWith(Settings.PREF_FLOATING_HEIGHT_PREFIX) ||
            it.startsWith(Settings.PREF_FULL_FLOAT_POS_X_PREFIX) ||
            it.startsWith(Settings.PREF_FULL_FLOAT_POS_Y_PREFIX)
    }
    val hcEnabled = prefs.getBoolean(Settings.PREF_HIGH_CONTRAST_ENABLED, Defaults.PREF_HIGH_CONTRAST_ENABLED)
    prefs.edit {
        keysToRemove.forEach { remove(it) }
        putString(Settings.PREF_TRANSPARENCY_STYLE, Defaults.PREF_TRANSPARENCY_STYLE)
        if (!hcEnabled) {
            putInt(Settings.PREF_FLOATING_ALPHA_PERCENT, Defaults.PREF_FLOATING_ALPHA_PERCENT)
        }
    }
}

fun readDockedBottomOffsetDp(context: Context, isLandscape: Boolean): Int {
    val key = "${Settings.PREF_DOCKED_BOTTOM_OFFSET_DP_PREFIX}_${if (isLandscape) "land" else "port"}"
    return context.prefs().getInt(key, 0).coerceIn(0, 80)
}

fun writeDockedBottomOffsetDp(context: Context, offsetDp: Int, isLandscape: Boolean) {
    val key = "${Settings.PREF_DOCKED_BOTTOM_OFFSET_DP_PREFIX}_${if (isLandscape) "land" else "port"}"
    context.prefs().edit {
        putInt(key, offsetDp.coerceIn(0, 80))
    }
}

fun readOneHandHeightScale(context: Context, isLandscape: Boolean): Float {
    val key = "${Settings.PREF_ONE_HAND_HEIGHT_SCALE_PREFIX}_${if (isLandscape) "land" else "port"}"
    return context.prefs().getFloat(key, Defaults.PREF_ONE_HAND_HEIGHT_SCALE).coerceIn(0.80f, 1.30f)
}

fun writeOneHandHeightScale(context: Context, scale: Float, isLandscape: Boolean) {
    val key = "${Settings.PREF_ONE_HAND_HEIGHT_SCALE_PREFIX}_${if (isLandscape) "land" else "port"}"
    context.prefs().edit {
        putFloat(key, scale.coerceIn(0.80f, 1.30f))
    }
}

fun readOneHandWidthScale(context: Context, isLandscape: Boolean): Float {
    val key = "${Settings.PREF_ONE_HAND_WIDTH_SCALE_PREFIX}_${if (isLandscape) "land" else "port"}"
    return context.prefs().getFloat(key, Defaults.PREF_ONE_HAND_WIDTH_SCALE).coerceIn(0.65f, 0.90f)
}

fun writeOneHandWidthScale(context: Context, scale: Float, isLandscape: Boolean) {
    val key = "${Settings.PREF_ONE_HAND_WIDTH_SCALE_PREFIX}_${if (isLandscape) "land" else "port"}"
    context.prefs().edit {
        putFloat(key, scale.coerceIn(0.65f, 0.90f))
    }
}

fun readOneHandBottomOffsetDp(context: Context, isLandscape: Boolean): Int {
    val key = "${Settings.PREF_ONE_HAND_BOTTOM_OFFSET_DP_PREFIX}_${if (isLandscape) "land" else "port"}"
    return context.prefs().getInt(key, Defaults.PREF_ONE_HAND_BOTTOM_OFFSET_DP).coerceIn(0, 80)
}

fun writeOneHandBottomOffsetDp(context: Context, offsetDp: Int, isLandscape: Boolean) {
    val key = "${Settings.PREF_ONE_HAND_BOTTOM_OFFSET_DP_PREFIX}_${if (isLandscape) "land" else "port"}"
    context.prefs().edit {
        putInt(key, offsetDp.coerceIn(0, 80))
    }
}

fun readThumbHeightScale(context: Context, isLandscape: Boolean): Float {
    val key = "${Settings.PREF_THUMB_HEIGHT_SCALE_PREFIX}_${if (isLandscape) "land" else "port"}"
    return context.prefs().getFloat(key, Defaults.PREF_THUMB_HEIGHT_SCALE).coerceIn(0.80f, 1.30f)
}

fun writeThumbHeightScale(context: Context, scale: Float, isLandscape: Boolean) {
    val key = "${Settings.PREF_THUMB_HEIGHT_SCALE_PREFIX}_${if (isLandscape) "land" else "port"}"
    context.prefs().edit {
        putFloat(key, scale.coerceIn(0.80f, 1.30f))
    }
}

fun readThumbBottomOffsetDp(context: Context, isLandscape: Boolean): Int {
    val key = "${Settings.PREF_THUMB_BOTTOM_OFFSET_DP_PREFIX}_${if (isLandscape) "land" else "port"}"
    return context.prefs().getInt(key, Defaults.PREF_THUMB_BOTTOM_OFFSET_DP).coerceIn(0, 80)
}

fun writeThumbBottomOffsetDp(context: Context, offsetDp: Int, isLandscape: Boolean) {
    val key = "${Settings.PREF_THUMB_BOTTOM_OFFSET_DP_PREFIX}_${if (isLandscape) "land" else "port"}"
    context.prefs().edit {
        putInt(key, offsetDp.coerceIn(0, 80))
    }
}

fun writeSplitSpacerScale(context: Context, scale: Float, isLandscape: Boolean, isFolded: Boolean) {
    val index = findIndexOfDefaultSetting(isLandscape, isFolded)
    val key = createPrefKeyForBooleanSettings(Settings.PREF_SPLIT_SPACER_SCALE_PREFIX, index, 2)
    context.prefs().edit {
        putFloat(key, scale.coerceIn(0.40f, 2.00f))
    }
}
