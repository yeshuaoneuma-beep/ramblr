// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import org.json.JSONArray
import org.json.JSONObject

/**
 * One UI 9 / 9.5 theme mode identifiers stored in keyboard SharedPreferences.
 */
enum class OneUiThemeMode(val key: String) {
    DARK("dark"),
    SOLID_DARK("solid_dark"),
    LIGHT("light"),
    SOLID_LIGHT("solid_light"),
    SYSTEM("system"),
    CUSTOM("custom");

    companion object {
        fun fromKey(key: String?): OneUiThemeMode =
            entries.firstOrNull { it.key == key } ?: DARK
    }
}

/**
 * Good Lock Theme Park-inspired key cap geometry styles rendered with pure Android drawables.
 */
enum class OneUiKeyCapStyle(val key: String) {
    DEFAULT("default"),
    SOFT_DEPTH("soft_depth"),
    GLASS("glass"),
    BOTTOM_BORDER("bottom_border"),
    OUTLINE("outline"),
    PILL_FILLED("pill_filled"),
    PILL_OUTLINE("pill_outline");

    companion object {
        fun fromKey(key: String?): OneUiKeyCapStyle =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * Four One UI 9 High-Contrast keyboard color palettes.
 */
enum class HighContrastPalette(val key: String) {
    BLACK_ON_YELLOW("black_on_yellow"),
    WHITE_ON_BLACK("white_on_black"),
    YELLOW_ON_BLACK("yellow_on_black"),
    WHITE_ON_BLUE("white_on_blue");

    companion object {
        fun fromKey(key: String?): HighContrastPalette =
            entries.firstOrNull { it.key == key } ?: BLACK_ON_YELLOW
    }
}

/**
 * Three transparency presentation modes for the keyboard surface and key caps.
 */
enum class KeyboardTransparencyStyle(val key: String) {
    FROSTED("frosted"),
    OUTLINED("outlined"),
    MINIMAL("minimal");

    companion object {
        @JvmStatic
        fun fromKey(key: String?): KeyboardTransparencyStyle =
            entries.firstOrNull { it.key == key } ?: FROSTED
    }
}

/**
 * Complete resolved color & geometry specification for a One UI or High-Contrast keyboard theme.
 */
data class OneUiPaletteSpec(
    @ColorInt val canvasBackground: Int,
    @ColorInt val stripBackground: Int,
    @ColorInt val toolbarIcon: Int,
    @ColorInt val toolbarBadge: Int,
    @ColorInt val keyFill: Int,
    @ColorInt val keyPressedFill: Int,
    @ColorInt val keyBorder: Int?,
    val keyBorderWidthDp: Float,
    @ColorInt val keyText: Int,
    @ColorInt val keyHintText: Int,
    @ColorInt val spacebarFill: Int,
    @ColorInt val spacebarPressedFill: Int,
    @ColorInt val spacebarBorder: Int?,
    @ColorInt val spacebarText: Int,
    @ColorInt val functionalFill: Int,
    @ColorInt val functionalPressedFill: Int,
    @ColorInt val functionalBorder: Int?,
    val functionalBorderWidthDp: Float,
    @ColorInt val functionalText: Int,
    @ColorInt val actionFill: Int,
    @ColorInt val actionPressedFill: Int,
    @ColorInt val actionBorder: Int?,
    val actionBorderWidthDp: Float,
    @ColorInt val actionIcon: Int,
    @ColorInt val activeShiftFill: Int,
    @ColorInt val activeShiftPressedFill: Int,
    @ColorInt val activeShiftBorder: Int?,
    val activeShiftBorderWidthDp: Float,
    @ColorInt val activeShiftIcon: Int,
    @ColorInt val numberRowFill: Int? = null,
    @ColorInt val numberRowPressedFill: Int? = null,
    @ColorInt val numberRowBorder: Int? = null,
    @ColorInt val numberRowText: Int? = null,
    @ColorInt val accent: Int,
    @ColorInt val suggestionText: Int,
    @ColorInt val suggestionAutoCorrectText: Int,
    @ColorInt val keyPreviewBackground: Int,
    @ColorInt val keyPreviewText: Int,
    @ColorInt val popupBackground: Int,
    @ColorInt val popupKeyFill: Int,
    @ColorInt val popupKeyText: Int,
    val isHighContrast: Boolean = false,
    val isCustomTheme: Boolean = false,
    val forceBorders: Boolean = false,
    val punctuationUsesNormalKeyStyle: Boolean = false,
    val keyCapStyle: OneUiKeyCapStyle = OneUiKeyCapStyle.DEFAULT,
    val keyFillAlphaPercent: Int = 100,
    @ColorInt val canvasGradientEnd: Int? = null,
    @ColorInt val keyFillGradientEnd: Int? = null,
    val gradientAngleDegrees: Int = 0,
)

/**
 * Theme Park custom keyboard color + key style + transparency + gradient configuration.
 */
data class CustomThemeColors(
    @ColorInt val surface: Int,
    @ColorInt val keyFill: Int,
    @ColorInt val label: Int,
    @ColorInt val functionalKey: Int,
    @ColorInt val border: Int,
    @ColorInt val accent: Int,
    val keyCapStyle: OneUiKeyCapStyle = OneUiKeyCapStyle.DEFAULT,
    val keyFillAlphaPercent: Int = 100,
    @ColorInt val surfaceEndColor: Int = surface,
    @ColorInt val keyFillEndColor: Int = keyFill,
    val surfaceGradientEnabled: Boolean = false,
    val keyFillGradientEnabled: Boolean = false,
    val gradientAngleDegrees: Int = 0,
) {
    fun normalized(): CustomThemeColors = copy(
        keyFillAlphaPercent = keyFillAlphaPercent.coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT),
        gradientAngleDegrees = normalizeGradientAngle(gradientAngleDegrees),
    )

    fun toJson(): String {
        val norm = normalized()
        return JSONObject().apply {
            put(KEY_SURFACE, norm.surface)
            put(KEY_FILL, norm.keyFill)
            put(KEY_LABEL, norm.label)
            put(KEY_FUNCTIONAL, norm.functionalKey)
            put(KEY_BORDER, norm.border)
            put(KEY_ACCENT, norm.accent)
            put(KEY_CAP_STYLE, norm.keyCapStyle.key)
            put(KEY_FILL_ALPHA_PERCENT, norm.keyFillAlphaPercent)
            put(KEY_SURFACE_END, norm.surfaceEndColor)
            put(KEY_FILL_END, norm.keyFillEndColor)
            put(KEY_SURFACE_GRADIENT_ENABLED, norm.surfaceGradientEnabled)
            put(KEY_FILL_GRADIENT_ENABLED, norm.keyFillGradientEnabled)
            put(KEY_GRADIENT_ANGLE_DEGREES, norm.gradientAngleDegrees)
        }.toString()
    }

    fun toPaletteSpec(overrideAlphaPercent: Int? = null): OneUiPaletteSpec {
        val norm = normalized()
        val effectiveAlpha = (overrideAlphaPercent ?: norm.keyFillAlphaPercent)
            .coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT)
        val isLightSurface = ColorUtils.calculateLuminance(norm.surface) > 0.45
        val stripBg = if (isLightSurface) {
            ColorUtils.blendARGB(norm.surface, Color.WHITE, 0.35f)
        } else {
            ColorUtils.blendARGB(norm.surface, Color.WHITE, 0.05f)
        }
        val toolbarBadgeBg = if (isLightSurface) {
            ColorUtils.blendARGB(norm.surface, Color.BLACK, 0.08f)
        } else {
            ColorUtils.blendARGB(norm.surface, Color.WHITE, 0.12f)
        }
        val toolbarIconColor = contrastTextOn(stripBg, norm.label)
        val hintColor = ColorUtils.blendARGB(norm.label, norm.keyFill, 0.38f)
        val spacebarTextColor = ColorUtils.setAlphaComponent(norm.label, 0xBF)
        val pressedKey = pressShift(norm.keyFill)
        val pressedFunc = pressShift(norm.functionalKey)
        val funcTextColor = contrastTextOn(norm.functionalKey, norm.label)
        val actionIconColor = OneUiKeyboardPalettes.bestBlackOrWhiteOn(norm.accent)
        val actionBorderColor = ColorUtils.blendARGB(norm.accent, actionIconColor, 0.16f)
        val popupBg = if (isLightSurface) {
            ColorUtils.blendARGB(norm.surface, Color.WHITE, 0.55f)
        } else {
            ColorUtils.blendARGB(norm.surface, Color.WHITE, 0.10f)
        }
        return OneUiPaletteSpec(
            canvasBackground = norm.surface,
            stripBackground = stripBg,
            toolbarIcon = toolbarIconColor,
            toolbarBadge = toolbarBadgeBg,
            keyFill = norm.keyFill,
            keyPressedFill = pressedKey,
            keyBorder = norm.border,
            keyBorderWidthDp = 1f,
            keyText = norm.label,
            keyHintText = hintColor,
            spacebarFill = norm.keyFill,
            spacebarPressedFill = pressedKey,
            spacebarBorder = norm.border,
            spacebarText = spacebarTextColor,
            functionalFill = norm.functionalKey,
            functionalPressedFill = pressedFunc,
            functionalBorder = norm.border,
            functionalBorderWidthDp = 1f,
            functionalText = funcTextColor,
            actionFill = norm.accent,
            actionPressedFill = pressShift(norm.accent),
            actionBorder = actionBorderColor,
            actionBorderWidthDp = 1f,
            actionIcon = actionIconColor,
            activeShiftFill = norm.functionalKey,
            activeShiftPressedFill = pressedFunc,
            activeShiftBorder = norm.border,
            activeShiftBorderWidthDp = 1f,
            activeShiftIcon = OneUiKeyboardPalettes.liftAccentForSurface(
                accent = norm.accent,
                surface = norm.functionalKey,
                minContrast = 4.5,
            ),
            accent = norm.accent,
            suggestionText = toolbarIconColor,
            suggestionAutoCorrectText = OneUiKeyboardPalettes.liftAccentForSurface(
                accent = norm.accent,
                surface = stripBg,
                minContrast = 4.5,
            ),
            keyPreviewBackground = pressedKey,
            keyPreviewText = norm.label,
            popupBackground = popupBg,
            popupKeyFill = norm.keyFill,
            popupKeyText = norm.label,
            isHighContrast = false,
            isCustomTheme = true,
            forceBorders = false,
            punctuationUsesNormalKeyStyle = false,
            keyCapStyle = norm.keyCapStyle,
            keyFillAlphaPercent = effectiveAlpha,
            canvasGradientEnd = if (norm.surfaceGradientEnabled) norm.surfaceEndColor else null,
            keyFillGradientEnd = if (norm.keyFillGradientEnabled) norm.keyFillEndColor else null,
            gradientAngleDegrees = norm.gradientAngleDegrees,
        )
    }

    companion object {
        const val MIN_ALPHA_PERCENT = 30
        const val MAX_ALPHA_PERCENT = 100

        private const val KEY_SURFACE = "surface"
        private const val KEY_FILL = "keyFill"
        private const val KEY_LABEL = "label"
        private const val KEY_FUNCTIONAL = "functionalKey"
        private const val KEY_BORDER = "border"
        private const val KEY_ACCENT = "accent"
        private const val KEY_CAP_STYLE = "keyCapStyle"
        private const val KEY_FILL_ALPHA_PERCENT = "keyFillAlphaPercent"
        private const val KEY_SURFACE_END = "surfaceEndColor"
        private const val KEY_FILL_END = "keyFillEndColor"
        private const val KEY_SURFACE_GRADIENT_ENABLED = "surfaceGradientEnabled"
        private const val KEY_FILL_GRADIENT_ENABLED = "keyFillGradientEnabled"
        private const val KEY_GRADIENT_ANGLE_DEGREES = "gradientAngleDegrees"

        val DEFAULT = CustomThemeColors(
            surface = 0xFF121316.toInt(),
            keyFill = 0xFF2B2E36.toInt(),
            label = 0xFFF4F6FA.toInt(),
            functionalKey = 0xFF1E2026.toInt(),
            border = 0xFF3C414E.toInt(),
            accent = 0xFF2563EB.toInt(),
            keyCapStyle = OneUiKeyCapStyle.DEFAULT,
            keyFillAlphaPercent = 100,
        )

        fun normalizeGradientAngle(angleDegrees: Int): Int = when (((angleDegrees % 180) + 180) % 180) {
            in 23..67 -> 45
            in 68..112 -> 90
            in 113..157 -> 135
            else -> 0
        }

        fun fromJson(json: String?): CustomThemeColors {
            if (json.isNullOrBlank()) return DEFAULT
            return runCatching {
                val obj = JSONObject(json)
                val surface = readColor(obj, KEY_SURFACE, DEFAULT.surface)
                val keyFill = readColor(obj, KEY_FILL, DEFAULT.keyFill)
                CustomThemeColors(
                    surface = surface,
                    keyFill = keyFill,
                    label = readColor(obj, KEY_LABEL, DEFAULT.label),
                    functionalKey = readColor(obj, KEY_FUNCTIONAL, DEFAULT.functionalKey),
                    border = readColor(obj, KEY_BORDER, DEFAULT.border),
                    accent = readColor(obj, KEY_ACCENT, DEFAULT.accent),
                    keyCapStyle = OneUiKeyCapStyle.fromKey(obj.optString(KEY_CAP_STYLE, DEFAULT.keyCapStyle.key)),
                    keyFillAlphaPercent = obj.optInt(KEY_FILL_ALPHA_PERCENT, DEFAULT.keyFillAlphaPercent)
                        .coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT),
                    surfaceEndColor = readColor(obj, KEY_SURFACE_END, surface),
                    keyFillEndColor = readColor(obj, KEY_FILL_END, keyFill),
                    surfaceGradientEnabled = obj.optBoolean(KEY_SURFACE_GRADIENT_ENABLED, false),
                    keyFillGradientEnabled = obj.optBoolean(KEY_FILL_GRADIENT_ENABLED, false),
                    gradientAngleDegrees = normalizeGradientAngle(obj.optInt(KEY_GRADIENT_ANGLE_DEGREES, 0)),
                )
            }.getOrElse { DEFAULT }
        }

        private fun readColor(obj: JSONObject, key: String, fallback: Int): Int {
            if (!obj.has(key) || obj.isNull(key)) return fallback
            val value = obj.opt(key) ?: return fallback
            return when (value) {
                is Number -> value.toInt()
                is String -> runCatching { Color.parseColor(value) }.getOrElse {
                    value.toIntOrNull() ?: fallback
                }
                else -> fallback
            }
        }

        private fun pressShift(@ColorInt color: Int): Int {
            val isDark = ColorUtils.calculateLuminance(color) < 0.35
            return if (isDark) {
                ColorUtils.blendARGB(color, Color.WHITE, 0.16f)
            } else {
                ColorUtils.blendARGB(color, Color.BLACK, 0.14f)
            }
        }

        private fun contrastTextOn(@ColorInt background: Int, @ColorInt preferred: Int): Int {
            if (ColorUtils.calculateContrast(preferred, background) >= 3.0) return preferred
            return OneUiKeyboardPalettes.bestBlackOrWhiteOn(background)
        }
    }
}

/**
 * User-saved Theme Park Custom Studio slot (0..3).
 */
data class CustomThemeSlot(
    val index: Int,
    val name: String,
    val colors: CustomThemeColors,
)

/**
 * Pure JSON codec for the 4 saveable Custom Studio theme slots.
 * Always produces/returns a 4-element list and tolerates blank or malformed JSON gracefully.
 */
object CustomThemeSlotsCodec {
    const val MAX_SLOTS = 4

    private const val KEY_INDEX = "index"
    private const val KEY_NAME = "name"
    private const val KEY_COLORS = "colors"

    fun toJson(slots: List<CustomThemeSlot?>): String {
        val array = JSONArray()
        for (i in 0 until MAX_SLOTS) {
            val slot = slots.getOrNull(i)
            if (slot == null) {
                array.put(JSONObject.NULL)
            } else {
                val obj = JSONObject().apply {
                    put(KEY_INDEX, i)
                    put(KEY_NAME, slot.name.trim().ifEmpty { "Slot ${i + 1}" })
                    put(KEY_COLORS, JSONObject(slot.colors.normalized().toJson()))
                }
                array.put(obj)
            }
        }
        return array.toString()
    }

    fun fromJson(json: String?): List<CustomThemeSlot?> {
        val result = MutableList<CustomThemeSlot?>(MAX_SLOTS) { null }
        if (json.isNullOrBlank()) return result
        runCatching {
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                if (array.isNull(i)) continue
                val obj = array.optJSONObject(i) ?: continue
                val idx = obj.optInt(KEY_INDEX, i)
                if (idx !in 0 until MAX_SLOTS) continue
                val colorsRaw = obj.optJSONObject(KEY_COLORS)?.toString()
                    ?: obj.optString(KEY_COLORS, "")
                if (colorsRaw.isBlank()) continue
                val name = obj.optString(KEY_NAME, "Slot ${idx + 1}")
                    .trim()
                    .ifEmpty { "Slot ${idx + 1}" }
                val colors = CustomThemeColors.fromJson(colorsRaw).normalized()
                result[idx] = CustomThemeSlot(index = idx, name = name, colors = colors)
            }
        }
        return result
    }
}

/**
 * Exact High-Contrast specs and calibrated One UI 9 / 9.5 stock theme approximations.
 */
object OneUiKeyboardPalettes {

    val BlackOnYellowSpec = OneUiPaletteSpec(
        canvasBackground = 0xFF000000.toInt(),
        stripBackground = 0xFF000000.toInt(),
        toolbarIcon = 0xFFF7E34D.toInt(),
        toolbarBadge = 0xFF1C1C1E.toInt(),
        keyFill = 0xFFF7E34D.toInt(),
        keyPressedFill = 0xFFDEC935.toInt(),
        keyBorder = null,
        keyBorderWidthDp = 0f,
        keyText = 0xFF000000.toInt(),
        keyHintText = 0xFF262626.toInt(),
        spacebarFill = 0xFFF7E34D.toInt(),
        spacebarPressedFill = 0xFFDEC935.toInt(),
        spacebarBorder = null,
        spacebarText = 0xFF000000.toInt(),
        functionalFill = 0xFFFFFFFF.toInt(),
        functionalPressedFill = 0xFFD9D9D9.toInt(),
        functionalBorder = null,
        functionalBorderWidthDp = 0f,
        functionalText = 0xFF000000.toInt(),
        actionFill = 0xFFFFFFFF.toInt(),
        actionPressedFill = 0xFFD9D9D9.toInt(),
        actionBorder = null,
        actionBorderWidthDp = 0f,
        actionIcon = 0xFF000000.toInt(),
        activeShiftFill = 0xFFFFFFFF.toInt(),
        activeShiftPressedFill = 0xFFD9D9D9.toInt(),
        activeShiftBorder = null,
        activeShiftBorderWidthDp = 0f,
        activeShiftIcon = 0xFF000000.toInt(),
        numberRowFill = 0xFFE6A832.toInt(),
        numberRowPressedFill = 0xFFC98F22.toInt(),
        numberRowBorder = null,
        numberRowText = 0xFF000000.toInt(),
        accent = 0xFFF7E34D.toInt(),
        suggestionText = 0xFFF7E34D.toInt(),
        suggestionAutoCorrectText = 0xFFFFFFFF.toInt(),
        keyPreviewBackground = 0xFFE6A832.toInt(),
        keyPreviewText = 0xFF000000.toInt(),
        popupBackground = 0xFF1C1C1E.toInt(),
        popupKeyFill = 0xFFF7E34D.toInt(),
        popupKeyText = 0xFF000000.toInt(),
        isHighContrast = true,
        forceBorders = false,
        punctuationUsesNormalKeyStyle = false,
        keyCapStyle = OneUiKeyCapStyle.DEFAULT,
        keyFillAlphaPercent = 100,
    )

    val WhiteOnBlackSpec = OneUiPaletteSpec(
        canvasBackground = 0xFF000000.toInt(),
        stripBackground = 0xFF121212.toInt(),
        toolbarIcon = 0xFFFFFFFF.toInt(),
        toolbarBadge = 0xFF2A2A2A.toInt(),
        keyFill = 0xFF000000.toInt(),
        keyPressedFill = 0xFF262626.toInt(),
        keyBorder = 0xFFFFFFFF.toInt(),
        keyBorderWidthDp = 1.5f,
        keyText = 0xFFFFFFFF.toInt(),
        keyHintText = 0xFFCCCCCC.toInt(),
        spacebarFill = 0xFF000000.toInt(),
        spacebarPressedFill = 0xFF262626.toInt(),
        spacebarBorder = 0xFFFFFFFF.toInt(),
        spacebarText = 0xFFFFFFFF.toInt(),
        functionalFill = 0xFF000000.toInt(),
        functionalPressedFill = 0xFF262626.toInt(),
        functionalBorder = 0xFFF7E34D.toInt(),
        functionalBorderWidthDp = 1.5f,
        functionalText = 0xFFF7E34D.toInt(),
        actionFill = 0xFF000000.toInt(),
        actionPressedFill = 0xFF262626.toInt(),
        actionBorder = 0xFFF7E34D.toInt(),
        actionBorderWidthDp = 1.5f,
        actionIcon = 0xFFF7E34D.toInt(),
        activeShiftFill = 0xFFF7E34D.toInt(),
        activeShiftPressedFill = 0xFFDEC935.toInt(),
        activeShiftBorder = 0xFFF7E34D.toInt(),
        activeShiftBorderWidthDp = 1.5f,
        activeShiftIcon = 0xFF000000.toInt(),
        numberRowFill = 0xFF000000.toInt(),
        numberRowPressedFill = 0xFF262626.toInt(),
        numberRowBorder = 0xFFFFFFFF.toInt(),
        numberRowText = 0xFFFFFFFF.toInt(),
        accent = 0xFFF7E34D.toInt(),
        suggestionText = 0xFFFFFFFF.toInt(),
        suggestionAutoCorrectText = 0xFFF7E34D.toInt(),
        keyPreviewBackground = 0xFF1F1F1F.toInt(),
        keyPreviewText = 0xFFFFFFFF.toInt(),
        popupBackground = 0xFF121212.toInt(),
        popupKeyFill = 0xFF000000.toInt(),
        popupKeyText = 0xFFFFFFFF.toInt(),
        isHighContrast = true,
        forceBorders = true,
        punctuationUsesNormalKeyStyle = true,
        keyCapStyle = OneUiKeyCapStyle.DEFAULT,
        keyFillAlphaPercent = 100,
    )

    val YellowOnBlackSpec = OneUiPaletteSpec(
        canvasBackground = 0xFFE6E8EC.toInt(),
        stripBackground = 0xFFF1F3F6.toInt(),
        toolbarIcon = 0xFF202124.toInt(),
        toolbarBadge = 0xFFDCE0E6.toInt(),
        keyFill = 0xFF000000.toInt(),
        keyPressedFill = 0xFF262626.toInt(),
        keyBorder = null,
        keyBorderWidthDp = 0f,
        keyText = 0xFFF7E34D.toInt(),
        keyHintText = 0xFFD9C53B.toInt(),
        spacebarFill = 0xFF000000.toInt(),
        spacebarPressedFill = 0xFF262626.toInt(),
        spacebarBorder = null,
        spacebarText = 0xFFF7E34D.toInt(),
        functionalFill = 0xFF000000.toInt(),
        functionalPressedFill = 0xFF262626.toInt(),
        functionalBorder = null,
        functionalBorderWidthDp = 0f,
        functionalText = 0xFFFFFFFF.toInt(),
        actionFill = 0xFF000000.toInt(),
        actionPressedFill = 0xFF262626.toInt(),
        actionBorder = null,
        actionBorderWidthDp = 0f,
        actionIcon = 0xFFFFFFFF.toInt(),
        activeShiftFill = 0xFF000000.toInt(),
        activeShiftPressedFill = 0xFF262626.toInt(),
        activeShiftBorder = null,
        activeShiftBorderWidthDp = 0f,
        activeShiftIcon = 0xFFF7E34D.toInt(),
        numberRowFill = 0xFF000000.toInt(),
        numberRowPressedFill = 0xFF262626.toInt(),
        numberRowBorder = null,
        numberRowText = 0xFFF7E34D.toInt(),
        accent = 0xFF202124.toInt(),
        suggestionText = 0xFF202124.toInt(),
        suggestionAutoCorrectText = 0xFF000000.toInt(),
        keyPreviewBackground = 0xFF1F1F1F.toInt(),
        keyPreviewText = 0xFFF7E34D.toInt(),
        popupBackground = 0xFFF1F3F6.toInt(),
        popupKeyFill = 0xFF000000.toInt(),
        popupKeyText = 0xFFF7E34D.toInt(),
        isHighContrast = true,
        forceBorders = false,
        punctuationUsesNormalKeyStyle = false,
        keyCapStyle = OneUiKeyCapStyle.DEFAULT,
        keyFillAlphaPercent = 100,
    )

    val WhiteOnBlueSpec = OneUiPaletteSpec(
        canvasBackground = 0xFFE6E8EC.toInt(),
        stripBackground = 0xFFF2F3F5.toInt(),
        toolbarIcon = 0xFF5F6368.toInt(),
        toolbarBadge = 0xFFE2E4E8.toInt(),
        keyFill = 0xFF0A24F4.toInt(),
        keyPressedFill = 0xFF061AC0.toInt(),
        keyBorder = null,
        keyBorderWidthDp = 0f,
        keyText = 0xFFFFFFFF.toInt(),
        keyHintText = 0xFFDCE4FF.toInt(),
        spacebarFill = 0xFF0A24F4.toInt(),
        spacebarPressedFill = 0xFF061AC0.toInt(),
        spacebarBorder = null,
        spacebarText = 0xFFFFFFFF.toInt(),
        functionalFill = 0xFF000000.toInt(),
        functionalPressedFill = 0xFF262626.toInt(),
        functionalBorder = null,
        functionalBorderWidthDp = 0f,
        functionalText = 0xFFFFFFFF.toInt(),
        actionFill = 0xFF000000.toInt(),
        actionPressedFill = 0xFF262626.toInt(),
        actionBorder = null,
        actionBorderWidthDp = 0f,
        actionIcon = 0xFFFFFFFF.toInt(),
        activeShiftFill = 0xFF000000.toInt(),
        activeShiftPressedFill = 0xFF262626.toInt(),
        activeShiftBorder = null,
        activeShiftBorderWidthDp = 0f,
        activeShiftIcon = 0xFFFFFFFF.toInt(),
        numberRowFill = 0xFF0A24F4.toInt(),
        numberRowPressedFill = 0xFF061AC0.toInt(),
        numberRowBorder = null,
        numberRowText = 0xFFFFFFFF.toInt(),
        accent = 0xFF0A24F4.toInt(),
        suggestionText = 0xFF202124.toInt(),
        suggestionAutoCorrectText = 0xFF0A24F4.toInt(),
        keyPreviewBackground = 0xFF061AC0.toInt(),
        keyPreviewText = 0xFFFFFFFF.toInt(),
        popupBackground = 0xFFF2F3F5.toInt(),
        popupKeyFill = 0xFF0A24F4.toInt(),
        popupKeyText = 0xFFFFFFFF.toInt(),
        isHighContrast = true,
        forceBorders = false,
        punctuationUsesNormalKeyStyle = true,
        keyCapStyle = OneUiKeyCapStyle.DEFAULT,
        keyFillAlphaPercent = 100,
    )

    // Calibrated approximation of One UI 9 / 9.5 stock Dark keyboard palette.
    val OneUiDarkSpec = OneUiPaletteSpec(
        canvasBackground = 0xFF121316.toInt(),
        stripBackground = 0xFF181A1F.toInt(),
        toolbarIcon = 0xFFD8DCE4.toInt(),
        toolbarBadge = 0xFF252830.toInt(),
        keyFill = 0xFF2B2E36.toInt(),
        keyPressedFill = 0xFF3B404C.toInt(),
        keyBorder = 0xFF3C414E.toInt(),
        keyBorderWidthDp = 1f,
        keyText = 0xFFF4F6FA.toInt(),
        keyHintText = 0xFF9CA3AF.toInt(),
        spacebarFill = 0xFF2B2E36.toInt(),
        spacebarPressedFill = 0xFF3B404C.toInt(),
        spacebarBorder = 0xFF3C414E.toInt(),
        spacebarText = 0xBFF4F6FA.toInt(),
        functionalFill = 0xFF1E2026.toInt(),
        functionalPressedFill = 0xFF2E323C.toInt(),
        functionalBorder = 0xFF303440.toInt(),
        functionalBorderWidthDp = 1f,
        functionalText = 0xFFD1D5DB.toInt(),
        actionFill = 0xFF2563EB.toInt(),
        actionPressedFill = 0xFF1D4ED8.toInt(),
        actionBorder = 0xFF3B82F6.toInt(),
        actionBorderWidthDp = 1f,
        actionIcon = 0xFFFFFFFF.toInt(),
        activeShiftFill = 0xFF1E2026.toInt(),
        activeShiftPressedFill = 0xFF2E323C.toInt(),
        activeShiftBorder = 0xFF303440.toInt(),
        activeShiftBorderWidthDp = 1f,
        activeShiftIcon = 0xFF2563EB.toInt(),
        accent = 0xFF2563EB.toInt(),
        suggestionText = 0xFFD8DCE4.toInt(),
        suggestionAutoCorrectText = 0xFFFFFFFF.toInt(),
        keyPreviewBackground = 0xFF3B404C.toInt(),
        keyPreviewText = 0xFFF4F6FA.toInt(),
        popupBackground = 0xFF1E2026.toInt(),
        popupKeyFill = 0xFF2B2E36.toInt(),
        popupKeyText = 0xFFF4F6FA.toInt(),
    )

    // Calibrated approximation of One UI 9 / 9.5 Solid Dark (AMOLED) keyboard palette.
    val OneUiSolidDarkSpec = OneUiPaletteSpec(
        canvasBackground = 0xFF000000.toInt(),
        stripBackground = 0xFF0B0C0E.toInt(),
        toolbarIcon = 0xFFE2E6EE.toInt(),
        toolbarBadge = 0xFF1C1E24.toInt(),
        keyFill = 0xFF1C1E24.toInt(),
        keyPressedFill = 0xFF2C303A.toInt(),
        keyBorder = 0xFF2F3440.toInt(),
        keyBorderWidthDp = 1f,
        keyText = 0xFFFFFFFF.toInt(),
        keyHintText = 0xFF9CA3AF.toInt(),
        spacebarFill = 0xFF1C1E24.toInt(),
        spacebarPressedFill = 0xFF2C303A.toInt(),
        spacebarBorder = 0xFF2F3440.toInt(),
        spacebarText = 0xBFFFFFFF.toInt(),
        functionalFill = 0xFF14161A.toInt(),
        functionalPressedFill = 0xFF242832.toInt(),
        functionalBorder = 0xFF262A34.toInt(),
        functionalBorderWidthDp = 1f,
        functionalText = 0xFFD1D5DB.toInt(),
        actionFill = 0xFF2563EB.toInt(),
        actionPressedFill = 0xFF1D4ED8.toInt(),
        actionBorder = 0xFF3B82F6.toInt(),
        actionBorderWidthDp = 1f,
        actionIcon = 0xFFFFFFFF.toInt(),
        activeShiftFill = 0xFF14161A.toInt(),
        activeShiftPressedFill = 0xFF242832.toInt(),
        activeShiftBorder = 0xFF262A34.toInt(),
        activeShiftBorderWidthDp = 1f,
        activeShiftIcon = 0xFF2563EB.toInt(),
        accent = 0xFF2563EB.toInt(),
        suggestionText = 0xFFE2E6EE.toInt(),
        suggestionAutoCorrectText = 0xFFFFFFFF.toInt(),
        keyPreviewBackground = 0xFF2C303A.toInt(),
        keyPreviewText = 0xFFFFFFFF.toInt(),
        popupBackground = 0xFF14161A.toInt(),
        popupKeyFill = 0xFF1C1E24.toInt(),
        popupKeyText = 0xFFFFFFFF.toInt(),
    )

    // Calibrated approximation of One UI 9 / 9.5 stock Light keyboard palette.
    val OneUiLightSpec = OneUiPaletteSpec(
        canvasBackground = 0xFFECEEF2.toInt(),
        stripBackground = 0xFFF6F7F9.toInt(),
        toolbarIcon = 0xFF374151.toInt(),
        toolbarBadge = 0xFFE5E7EB.toInt(),
        keyFill = 0xFFFFFFFF.toInt(),
        keyPressedFill = 0xFFE5E7EB.toInt(),
        keyBorder = 0xFFD5D9E0.toInt(),
        keyBorderWidthDp = 1f,
        keyText = 0xFF111318.toInt(),
        keyHintText = 0xFF6B7280.toInt(),
        spacebarFill = 0xFFFFFFFF.toInt(),
        spacebarPressedFill = 0xFFE5E7EB.toInt(),
        spacebarBorder = 0xFFD5D9E0.toInt(),
        spacebarText = 0xBF111318.toInt(),
        functionalFill = 0xFFD8DCE4.toInt(),
        functionalPressedFill = 0xFFC5CAD4.toInt(),
        functionalBorder = 0xFFC8CDD6.toInt(),
        functionalBorderWidthDp = 1f,
        functionalText = 0xFF1F2937.toInt(),
        actionFill = 0xFF2563EB.toInt(),
        actionPressedFill = 0xFF1D4ED8.toInt(),
        actionBorder = 0xFF2563EB.toInt(),
        actionBorderWidthDp = 1f,
        actionIcon = 0xFFFFFFFF.toInt(),
        activeShiftFill = 0xFFD8DCE4.toInt(),
        activeShiftPressedFill = 0xFFC5CAD4.toInt(),
        activeShiftBorder = 0xFFC8CDD6.toInt(),
        activeShiftBorderWidthDp = 1f,
        activeShiftIcon = 0xFF2563EB.toInt(),
        accent = 0xFF2563EB.toInt(),
        suggestionText = 0xFF374151.toInt(),
        suggestionAutoCorrectText = 0xFF111318.toInt(),
        keyPreviewBackground = 0xFFE5E7EB.toInt(),
        keyPreviewText = 0xFF111318.toInt(),
        popupBackground = 0xFFF6F7F9.toInt(),
        popupKeyFill = 0xFFFFFFFF.toInt(),
        popupKeyText = 0xFF111318.toInt(),
    )

    // Calibrated approximation of One UI 9 / 9.5 Solid Light keyboard palette.
    val OneUiSolidLightSpec = OneUiPaletteSpec(
        canvasBackground = 0xFFF5F6F8.toInt(),
        stripBackground = 0xFFFFFFFF.toInt(),
        toolbarIcon = 0xFF374151.toInt(),
        toolbarBadge = 0xFFEAECEF.toInt(),
        keyFill = 0xFFFFFFFF.toInt(),
        keyPressedFill = 0xFFE8EBF0.toInt(),
        keyBorder = 0xFFDCE0E6.toInt(),
        keyBorderWidthDp = 1f,
        keyText = 0xFF111318.toInt(),
        keyHintText = 0xFF6B7280.toInt(),
        spacebarFill = 0xFFFFFFFF.toInt(),
        spacebarPressedFill = 0xFFE8EBF0.toInt(),
        spacebarBorder = 0xFFDCE0E6.toInt(),
        spacebarText = 0xBF111318.toInt(),
        functionalFill = 0xFFE4E7EE.toInt(),
        functionalPressedFill = 0xFFD2D6E0.toInt(),
        functionalBorder = 0xFFD0D5DF.toInt(),
        functionalBorderWidthDp = 1f,
        functionalText = 0xFF1F2937.toInt(),
        actionFill = 0xFF2563EB.toInt(),
        actionPressedFill = 0xFF1D4ED8.toInt(),
        actionBorder = 0xFF2563EB.toInt(),
        actionBorderWidthDp = 1f,
        actionIcon = 0xFFFFFFFF.toInt(),
        activeShiftFill = 0xFFE4E7EE.toInt(),
        activeShiftPressedFill = 0xFFD2D6E0.toInt(),
        activeShiftBorder = 0xFFD0D5DF.toInt(),
        activeShiftBorderWidthDp = 1f,
        activeShiftIcon = 0xFF2563EB.toInt(),
        accent = 0xFF2563EB.toInt(),
        suggestionText = 0xFF374151.toInt(),
        suggestionAutoCorrectText = 0xFF111318.toInt(),
        keyPreviewBackground = 0xFFE8EBF0.toInt(),
        keyPreviewText = 0xFF111318.toInt(),
        popupBackground = 0xFFFFFFFF.toInt(),
        popupKeyFill = 0xFFFFFFFF.toInt(),
        popupKeyText = 0xFF111318.toInt(),
    )

    fun highContrastSpec(palette: HighContrastPalette): OneUiPaletteSpec = when (palette) {
        HighContrastPalette.BLACK_ON_YELLOW -> BlackOnYellowSpec
        HighContrastPalette.WHITE_ON_BLACK -> WhiteOnBlackSpec
        HighContrastPalette.YELLOW_ON_BLACK -> YellowOnBlackSpec
        HighContrastPalette.WHITE_ON_BLUE -> WhiteOnBlueSpec
    }

    @JvmStatic
    @ColorInt
    fun bestBlackOrWhiteOn(@ColorInt background: Int): Int {
        val opaqueBg = ColorUtils.setAlphaComponent(background, 0xFF)
        val blackContrast = ColorUtils.calculateContrast(Color.BLACK, opaqueBg)
        val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, opaqueBg)
        return if (blackContrast >= whiteContrast) Color.BLACK else Color.WHITE
    }

    /**
     * Lifts or deepens [accent] along HSL lightness (preserving hue) so it achieves at least
     * [minContrast] WCAG contrast ratio against [surface].
     */
    @JvmStatic
    @ColorInt
    fun liftAccentForSurface(
        @ColorInt accent: Int,
        @ColorInt surface: Int,
        minContrast: Double = 4.5,
    ): Int {
        val opaqueAccent = ColorUtils.setAlphaComponent(accent, 0xFF)
        val opaqueSurface = ColorUtils.setAlphaComponent(surface, 0xFF)
        if (ColorUtils.calculateContrast(opaqueAccent, opaqueSurface) >= minContrast) {
            return opaqueAccent
        }
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(opaqueAccent, hsl)
        val surfaceIsDark = ColorUtils.calculateLuminance(opaqueSurface) < 0.45
        val step = if (surfaceIsDark) 0.02f else -0.02f
        var lightness = hsl[2]
        for (i in 0 until 60) {
            lightness = (lightness + step).coerceIn(0f, 1f)
            hsl[2] = lightness
            val candidate = ColorUtils.HSLToColor(hsl)
            if (ColorUtils.calculateContrast(candidate, opaqueSurface) >= minContrast) {
                return candidate
            }
            if ((surfaceIsDark && lightness >= 1f) || (!surfaceIsDark && lightness <= 0f)) {
                break
            }
        }
        val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, opaqueSurface)
        val blackContrast = ColorUtils.calculateContrast(Color.BLACK, opaqueSurface)
        return if (whiteContrast >= blackContrast) Color.WHITE else Color.BLACK
    }

    fun oneUiSpec(
        mode: OneUiThemeMode,
        isSystemNight: Boolean,
        customColors: CustomThemeColors = CustomThemeColors.DEFAULT,
        keyCapStyle: OneUiKeyCapStyle = customColors.keyCapStyle,
        keyFillAlphaPercent: Int = 100,
    ): OneUiPaletteSpec {
        val alpha = keyFillAlphaPercent.coerceIn(CustomThemeColors.MIN_ALPHA_PERCENT, CustomThemeColors.MAX_ALPHA_PERCENT)
        return when (mode) {
            OneUiThemeMode.DARK -> OneUiDarkSpec.copy(keyCapStyle = keyCapStyle, keyFillAlphaPercent = alpha)
            OneUiThemeMode.SOLID_DARK -> OneUiSolidDarkSpec.copy(keyCapStyle = keyCapStyle, keyFillAlphaPercent = alpha)
            OneUiThemeMode.LIGHT -> OneUiLightSpec.copy(keyCapStyle = keyCapStyle, keyFillAlphaPercent = alpha)
            OneUiThemeMode.SOLID_LIGHT -> OneUiSolidLightSpec.copy(keyCapStyle = keyCapStyle, keyFillAlphaPercent = alpha)
            OneUiThemeMode.SYSTEM -> {
                val base = if (isSystemNight) OneUiDarkSpec else OneUiLightSpec
                base.copy(keyCapStyle = keyCapStyle, keyFillAlphaPercent = alpha)
            }
            OneUiThemeMode.CUSTOM -> customColors.toPaletteSpec(overrideAlphaPercent = alpha).copy(keyCapStyle = keyCapStyle)
        }
    }
}
