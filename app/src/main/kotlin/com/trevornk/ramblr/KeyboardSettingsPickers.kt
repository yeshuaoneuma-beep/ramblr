package com.trevornk.ramblr

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.provider.UserDictionary
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.yeshua.rhemacadence.keyboard.AutoCorrectConfidenceTier
import com.yeshua.rhemacadence.keyboard.CustomThemeColors
import com.yeshua.rhemacadence.keyboard.CustomThemeSlot
import com.yeshua.rhemacadence.keyboard.EmojiSizeTier
import com.yeshua.rhemacadence.keyboard.HighContrastPalette
import com.yeshua.rhemacadence.keyboard.KeyVibrationLevel
import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.LandscapeKeyboardMode
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import com.yeshua.rhemacadence.keyboard.OneUiKeyCapStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardPalettes
import com.yeshua.rhemacadence.keyboard.OneUiPaletteSpec
import com.yeshua.rhemacadence.keyboard.OneUiThemeMode
import com.yeshua.rhemacadence.keyboard.PortraitKeyboardMode
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME
import com.yeshua.rhemacadence.keyboard.ScreenshotAccessState
import helium314.keyboard.latin.R as KeyboardR
import helium314.keyboard.latin.utils.ToolbarKey
import java.util.Locale

/**
 * Pure policy, label formatting, contrast balancing, and diagnostic helpers for [KeyboardSettingsActivity].
 */
object KeyboardSettingsPolicy {
    const val HIGH_CONTRAST_THEME_DISABLED_SUBTITLE =
        "Turn off High contrast keyboard to select a theme."

    enum class EngineHealthState {
        READY,
        WARNING,
        UNINITIALIZED,
    }

    data class QuickPalettePreset(
        val name: String,
        val colors: CustomThemeColors,
    )

    val QUICK_PALETTE_PRESETS: List<QuickPalettePreset> = listOf(
        QuickPalettePreset(
            name = "Midnight Cobalt",
            colors = CustomThemeColors(
                surface = 0xFF0A0F1F.toInt(),
                keyFill = 0xFF1A2540.toInt(),
                label = 0xFFF4F7FF.toInt(),
                functionalKey = 0xFF131B30.toInt(),
                border = 0xFF334770.toInt(),
                accent = 0xFF3B82F6.toInt(),
                keyCapStyle = OneUiKeyCapStyle.SOFT_DEPTH,
                keyFillAlphaPercent = 100,
                surfaceEndColor = 0xFF16213E.toInt(),
                surfaceGradientEnabled = true,
                gradientAngleDegrees = 45,
            ),
        ),
        QuickPalettePreset(
            name = "Obsidian Glass",
            colors = CustomThemeColors(
                surface = 0xFF080A10.toInt(),
                keyFill = 0xFF232734.toInt(),
                label = 0xFFF8FAFC.toInt(),
                functionalKey = 0xFF161922.toInt(),
                border = 0xFF475066.toInt(),
                accent = 0xFF60A5FA.toInt(),
                keyCapStyle = OneUiKeyCapStyle.GLASS,
                keyFillAlphaPercent = 76,
            ),
        ),
        QuickPalettePreset(
            name = "Emerald Slate",
            colors = CustomThemeColors(
                surface = 0xFF0B1614.toInt(),
                keyFill = 0xFF182C28.toInt(),
                label = 0xFFECFDF5.toInt(),
                functionalKey = 0xFF12211E.toInt(),
                border = 0xFF2B4C45.toInt(),
                accent = 0xFF10B981.toInt(),
                keyCapStyle = OneUiKeyCapStyle.DEFAULT,
                keyFillAlphaPercent = 100,
                surfaceEndColor = 0xFF102A24.toInt(),
                surfaceGradientEnabled = true,
                gradientAngleDegrees = 90,
            ),
        ),
        QuickPalettePreset(
            name = "Sunset Ember",
            colors = CustomThemeColors(
                surface = 0xFF1B1018.toInt(),
                keyFill = 0xFF331D28.toInt(),
                label = 0xFFFFF7ED.toInt(),
                functionalKey = 0xFF261520.toInt(),
                border = 0xFF5A3142.toInt(),
                accent = 0xFFF97316.toInt(),
                keyCapStyle = OneUiKeyCapStyle.SOFT_DEPTH,
                keyFillAlphaPercent = 100,
                surfaceEndColor = 0xFF3B1822.toInt(),
                surfaceGradientEnabled = true,
                gradientAngleDegrees = 45,
            ),
        ),
        QuickPalettePreset(
            name = "Pure Frost",
            colors = CustomThemeColors(
                surface = 0xFFEBF0F7.toInt(),
                keyFill = 0xFFFFFFFF.toInt(),
                label = 0xFF0F172A.toInt(),
                functionalKey = 0xFFD9E2EE.toInt(),
                border = 0xFFCBD5E1.toInt(),
                accent = 0xFF2563EB.toInt(),
                keyCapStyle = OneUiKeyCapStyle.GLASS,
                keyFillAlphaPercent = 84,
                surfaceEndColor = 0xFFF8FAFC.toInt(),
                surfaceGradientEnabled = true,
                gradientAngleDegrees = 90,
            ),
        ),
    )

    fun isThemeSelectionEnabled(highContrastEnabled: Boolean): Boolean = !highContrastEnabled

    fun themeRowSubtitle(highContrastEnabled: Boolean, themeMode: OneUiThemeMode): String =
        if (highContrastEnabled) HIGH_CONTRAST_THEME_DISABLED_SUBTITLE
        else themeModeLabel(themeMode)

    fun themeModeLabel(mode: OneUiThemeMode): String = when (mode) {
        OneUiThemeMode.DARK -> "Cadence Obsidian"
        OneUiThemeMode.SOLID_DARK -> "Stealth AMOLED"
        OneUiThemeMode.LIGHT -> "Titanium Light"
        OneUiThemeMode.SOLID_LIGHT -> "Pure Light"
        OneUiThemeMode.SYSTEM -> "Match system"
        OneUiThemeMode.CUSTOM -> "Custom Studio"
    }

    fun highContrastPaletteLabel(palette: HighContrastPalette): String = when (palette) {
        HighContrastPalette.BLACK_ON_YELLOW -> "Black on yellow"
        HighContrastPalette.WHITE_ON_BLACK -> "White on black"
        HighContrastPalette.YELLOW_ON_BLACK -> "Yellow on black"
        HighContrastPalette.WHITE_ON_BLUE -> "White on blue"
    }

    fun keyCapStyleLabel(style: OneUiKeyCapStyle): String = when (style) {
        OneUiKeyCapStyle.DEFAULT -> "Default"
        OneUiKeyCapStyle.SOFT_DEPTH -> "Soft depth"
        OneUiKeyCapStyle.GLASS -> "Glass"
        OneUiKeyCapStyle.BOTTOM_BORDER -> "Bottom border"
        OneUiKeyCapStyle.OUTLINE -> "Outline"
        OneUiKeyCapStyle.PILL_FILLED -> "Rounded pill"
        OneUiKeyCapStyle.PILL_OUTLINE -> "Outlined pill"
    }

    fun transparencyStyleLabel(style: KeyboardTransparencyStyle): String = when (style) {
        KeyboardTransparencyStyle.FROSTED -> "Frosted"
        KeyboardTransparencyStyle.OUTLINED -> "Outlined"
        KeyboardTransparencyStyle.MINIMAL -> "Minimal"
    }

    fun autoCorrectConfidenceLabel(tier: AutoCorrectConfidenceTier): String = when (tier) {
        AutoCorrectConfidenceTier.MODEST -> "Modest"
        AutoCorrectConfidenceTier.BALANCED -> "Balanced"
        AutoCorrectConfidenceTier.AGGRESSIVE -> "Aggressive"
    }

    fun autoCorrectConfidenceDescription(tier: AutoCorrectConfidenceTier): String = when (tier) {
        AutoCorrectConfidenceTier.MODEST -> "Only correct obvious typos"
        AutoCorrectConfidenceTier.BALANCED -> "Recommended balance of accuracy and speed"
        AutoCorrectConfidenceTier.AGGRESSIVE -> "Auto-replace more aggressively on Space"
    }

    fun languageLabel(tag: String): String = when {
        tag.equals("en-GB", ignoreCase = true) -> "English (UK)"
        tag.equals("en-US", ignoreCase = true) -> "English (US)"
        else -> tag
    }

    fun touchAndHoldLabel(delayMs: Int): String = when {
        delayMs <= 250 -> "Short (0.2 seconds)"
        delayMs <= 400 -> "Medium (0.3 seconds)"
        else -> "Long (0.5 seconds)"
    }

    fun vibrationLevelLabel(level: KeyVibrationLevel): String = level.label

    fun clipboardRetentionLabel(minutes: Int): String = when {
        minutes <= 0 || minutes == 121 -> "Keep until cleared"
        minutes == 60 -> "1 hour"
        minutes == 1440 -> "24 hours"
        minutes == 10080 -> "7 days"
        else -> "$minutes minutes"
    }

    fun screenshotAutoCaptureSubtitle(
        optInEnabled: Boolean,
        accessState: ScreenshotAccessState,
    ): String = when {
        optInEnabled && accessState == ScreenshotAccessState.FULL_GRANTED ->
            "On \u00b7 Offers a 1-tap Paste chip for recent screenshots"
        accessState == ScreenshotAccessState.PARTIAL_LIMITED ->
            "Limited photo access \u00b7 Allow all photos in App Settings to detect new screenshots"
        else ->
            "Off \u00b7 Detect new screenshots for 1-tap Paste (optional)"
    }

    fun shouldShowPartialScreenshotWarning(accessState: ScreenshotAccessState): Boolean =
        accessState == ScreenshotAccessState.PARTIAL_LIMITED

    fun portraitModeLabel(mode: PortraitKeyboardMode): String = when (mode) {
        PortraitKeyboardMode.STANDARD -> "Standard keyboard"
        PortraitKeyboardMode.ONE_HANDED -> "One-handed keyboard"
        PortraitKeyboardMode.FLOATING -> "Floating keyboard"
    }

    fun landscapeModeLabel(mode: LandscapeKeyboardMode): String = when (mode) {
        LandscapeKeyboardMode.STANDARD -> "Standard keyboard"
        LandscapeKeyboardMode.SPLIT -> "Split keyboard"
        LandscapeKeyboardMode.FLOATING -> "Floating keyboard"
    }

    fun engineHealthState(status: KeyboardEngineStatus): EngineHealthState = when {
        status.jniLoaded && status.mainDictStatus == MainDictStatus.LOADED -> EngineHealthState.READY
        status.updatedAtMs == 0L && !status.jniLoaded && status.mainDictStatus == MainDictStatus.UNKNOWN ->
            EngineHealthState.UNINITIALIZED
        else -> EngineHealthState.WARNING
    }

    /**
     * When the user edits a custom slot while still on a stock preset and hasn't customized
     * [CustomThemeColors] yet, seed all 6 color slots from the currently active preset so editing
     * a single slot (e.g. Surface) preserves the rest of the active palette instead of snapping
     * back to dark defaults.
     */
    fun seedCustomColorsFromPreset(
        activeMode: OneUiThemeMode,
        isSystemNight: Boolean,
        currentCustom: CustomThemeColors,
    ): CustomThemeColors {
        if (activeMode == OneUiThemeMode.CUSTOM) return currentCustom
        val baseUnmodified = currentCustom.surface == CustomThemeColors.DEFAULT.surface &&
            currentCustom.keyFill == CustomThemeColors.DEFAULT.keyFill &&
            currentCustom.label == CustomThemeColors.DEFAULT.label &&
            currentCustom.functionalKey == CustomThemeColors.DEFAULT.functionalKey &&
            currentCustom.border == CustomThemeColors.DEFAULT.border &&
            currentCustom.accent == CustomThemeColors.DEFAULT.accent &&
            !currentCustom.surfaceGradientEnabled &&
            !currentCustom.keyFillGradientEnabled
        if (!baseUnmodified) return currentCustom

        val presetSpec = OneUiKeyboardPalettes.oneUiSpec(
            mode = activeMode,
            isSystemNight = isSystemNight,
            customColors = currentCustom,
            keyCapStyle = currentCustom.keyCapStyle,
            keyFillAlphaPercent = currentCustom.keyFillAlphaPercent,
        )
        return currentCustom.copy(
            surface = presetSpec.canvasBackground,
            keyFill = presetSpec.keyFill,
            label = presetSpec.keyText,
            functionalKey = presetSpec.functionalFill,
            border = presetSpec.keyBorder ?: ColorUtils.blendARGB(presetSpec.keyFill, presetSpec.keyText, 0.24f),
            accent = presetSpec.accent,
            surfaceEndColor = presetSpec.canvasBackground,
            keyFillEndColor = presetSpec.keyFill,
            surfaceGradientEnabled = false,
            keyFillGradientEnabled = false,
        ).normalized()
    }

    /**
     * Computes surface and keyFill luminance and auto-tunes label, functionalKey, and border
     * for WCAG readability (>= 7.0:1 on dark/light keys, >= 4.5:1 guaranteed across all key fills).
     */
    fun autoBalanceContrast(colors: CustomThemeColors): CustomThemeColors {
        val norm = colors.normalized()
        val keyBg = norm.keyFill or 0xFF000000.toInt()
        val surfBg = norm.surface or 0xFF000000.toInt()

        val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, keyBg)
        val blackContrast = ColorUtils.calculateContrast(Color.BLACK, keyBg)
        val useLightText = whiteContrast >= blackContrast

        val softLightLabel = 0xFFF8FAFC.toInt()
        val softDarkLabel = 0xFF0B0E14.toInt()
        val tunedLabel = if (useLightText) {
            if (ColorUtils.calculateContrast(softLightLabel, keyBg) >= 7.0) softLightLabel else Color.WHITE
        } else {
            if (ColorUtils.calculateContrast(softDarkLabel, keyBg) >= 7.0) softDarkLabel else Color.BLACK
        }

        val surfaceLum = ColorUtils.calculateLuminance(surfBg)
        val rawFunctional = if (surfaceLum < 0.45) {
            ColorUtils.blendARGB(surfBg, Color.WHITE, 0.12f)
        } else {
            ColorUtils.blendARGB(surfBg, Color.BLACK, 0.12f)
        } or 0xFF000000.toInt()

        // Ensure functional key also maintains >= 4.5:1 contrast with tunedLabel
        val tunedFunctional = if (ColorUtils.calculateContrast(tunedLabel, rawFunctional) >= 4.5) {
            rawFunctional
        } else {
            val pushTarget = if (useLightText) Color.BLACK else Color.WHITE
            var candidate = rawFunctional
            for (step in 1..6) {
                candidate = ColorUtils.blendARGB(rawFunctional, pushTarget, step * 0.15f) or 0xFF000000.toInt()
                if (ColorUtils.calculateContrast(tunedLabel, candidate) >= 4.5) break
            }
            candidate
        }

        val tunedBorder = ColorUtils.blendARGB(keyBg, tunedLabel, 0.28f) or 0xFF000000.toInt()

        return norm.copy(
            label = tunedLabel,
            functionalKey = tunedFunctional,
            border = tunedBorder,
        ).normalized()
    }

    fun toolbarKeyLabel(key: ToolbarKey): String = when (key) {
        ToolbarKey.VOICE -> "Voice input"
        ToolbarKey.CLIPBOARD -> "Clipboard"
        ToolbarKey.NUMPAD -> "Number pad"
        ToolbarKey.DPAD -> "Text editing"
        ToolbarKey.UNDO -> "Undo"
        ToolbarKey.REDO -> "Redo"
        ToolbarKey.SETTINGS -> "Settings"
        ToolbarKey.SELECT_ALL -> "Select all"
        ToolbarKey.SELECT_WORD -> "Select word"
        ToolbarKey.COPY -> "Copy"
        ToolbarKey.CUT -> "Cut"
        ToolbarKey.PASTE -> "Paste"
        ToolbarKey.ONE_HANDED -> "One-handed"
        ToolbarKey.FLOATING -> "Floating"
        ToolbarKey.SPLIT -> "Split"
        ToolbarKey.INCOGNITO -> "Incognito"
        ToolbarKey.AUTOCORRECT -> "Autocorrect"
        ToolbarKey.CLEAR_CLIPBOARD -> "Clear clipboard"
        ToolbarKey.CLOSE_HISTORY -> "Close"
        ToolbarKey.EMOJI -> "Emoji"
        ToolbarKey.LEFT -> "Cursor left"
        ToolbarKey.RIGHT -> "Cursor right"
        ToolbarKey.UP -> "Cursor up"
        ToolbarKey.DOWN -> "Cursor down"
        ToolbarKey.WORD_LEFT -> "Word left"
        ToolbarKey.WORD_RIGHT -> "Word right"
        ToolbarKey.PAGE_UP -> "Page up"
        ToolbarKey.PAGE_DOWN -> "Page down"
        ToolbarKey.FULL_LEFT -> "Line start"
        ToolbarKey.FULL_RIGHT -> "Line end"
        ToolbarKey.PAGE_START -> "Document start"
        ToolbarKey.PAGE_END -> "Document end"
        ToolbarKey.BACKGROUND_GATHERING -> "Diagnostics"
        ToolbarKey.MORE_TOOLS -> "More tools"
        ToolbarKey.AI_POLISH -> "AI Polish"
        ToolbarKey.BUBBLE -> "Floating bubble"
    }

    fun formatHexColor(@ColorInt color: Int): String =
        String.format(Locale.US, "#%06X", color and 0x00FFFFFF)

    fun parseHexColor(input: String): Int? {
        val cleaned = input.trim().removePrefix("#")
        if (cleaned.length != 6) return null
        val rgb = cleaned.toIntOrNull(16) ?: return null
        return 0xFF000000.toInt() or rgb
    }

    fun formatEngineDiagnostics(status: KeyboardEngineStatus): String = buildString {
        appendLine("Summary: ${status.toFooterSummary()}")
        appendLine()
        appendLine("JNI loaded: ${if (status.jniLoaded) "Yes" else "No"}")
        if (!status.jniError.isNullOrBlank()) {
            appendLine("JNI error: ${status.jniError}")
        }
        appendLine(
            "Active subtype: ${status.activeSubtypeLabel.ifBlank { "Unknown" }} (${status.activeLocaleTag.ifBlank { "unset" }})",
        )
        val dictLabel = when (status.mainDictStatus) {
            MainDictStatus.UNKNOWN -> "Unknown"
            MainDictStatus.LOADING -> "Loading"
            MainDictStatus.LOADED -> "Loaded"
            MainDictStatus.MISSING_ASSET -> "Missing asset"
            MainDictStatus.INVALID_DICT -> "Invalid"
            MainDictStatus.ERROR -> "Error"
        }
        appendLine("Main dictionary: $dictLabel")
        if (!status.mainDictError.isNullOrBlank()) {
            appendLine("Dictionary error: ${status.mainDictError}")
        }
        if (!status.subDictError.isNullOrBlank()) {
            appendLine("Sub-dictionary warning: ${status.subDictError}")
        }
        appendLine("Suggestions (user / field): ${yesNo(status.suggestionsEnabledByUser)} / ${yesNo(status.suggestionsActiveForField)}")
        appendLine("Auto-replace (user / field): ${yesNo(status.autoCorrectEnabledByUser)} / ${yesNo(status.autoCorrectActiveForField)}")
        append("Updated timestamp: ${if (status.updatedAtMs == 0L) "Never" else status.updatedAtMs.toString()}")
    }

    private fun yesNo(value: Boolean): String = if (value) "On" else "Off"
}

/**
 * OEM-safe reader/writer for Android's [UserDictionary.Words] provider used by Text shortcuts.
 */
object PersonalDictionaryHelper {

    data class TextShortcutEntry(
        val id: Long,
        val word: String,
        val shortcut: String?,
        val locale: String?,
    )

    sealed class DictionaryResult {
        data class Loaded(val entries: List<TextShortcutEntry>) : DictionaryResult()
        data class Unavailable(val reason: String) : DictionaryResult()
    }

    fun loadEntries(context: Context): DictionaryResult {
        val resolver = context.contentResolver
        val withShortcut = arrayOf(
            UserDictionary.Words._ID,
            UserDictionary.Words.WORD,
            UserDictionary.Words.SHORTCUT,
            UserDictionary.Words.LOCALE,
        )
        val withoutShortcut = arrayOf(
            UserDictionary.Words._ID,
            UserDictionary.Words.WORD,
            UserDictionary.Words.LOCALE,
        )
        return try {
            val cursor = try {
                resolver.query(
                    UserDictionary.Words.CONTENT_URI,
                    withShortcut,
                    null,
                    null,
                    "${UserDictionary.Words.WORD} ASC",
                )
            } catch (_: IllegalArgumentException) {
                resolver.query(
                    UserDictionary.Words.CONTENT_URI,
                    withoutShortcut,
                    null,
                    null,
                    "${UserDictionary.Words.WORD} ASC",
                )
            } ?: return DictionaryResult.Unavailable(
                "Personal dictionary provider is unavailable on this device.",
            )

            cursor.use { c ->
                val idIdx = c.getColumnIndex(UserDictionary.Words._ID)
                val wordIdx = c.getColumnIndex(UserDictionary.Words.WORD)
                val shortcutIdx = c.getColumnIndex(UserDictionary.Words.SHORTCUT)
                val localeIdx = c.getColumnIndex(UserDictionary.Words.LOCALE)
                val items = ArrayList<TextShortcutEntry>()
                while (c.moveToNext()) {
                    val word = if (wordIdx >= 0) c.getString(wordIdx).orEmpty() else ""
                    if (word.isBlank()) continue
                    val id = if (idIdx >= 0) c.getLong(idIdx) else 0L
                    val shortcut = if (shortcutIdx >= 0) c.getString(shortcutIdx)?.takeIf { it.isNotBlank() } else null
                    val locale = if (localeIdx >= 0) c.getString(localeIdx)?.takeIf { it.isNotBlank() } else null
                    items += TextShortcutEntry(id = id, word = word, shortcut = shortcut, locale = locale)
                }
                DictionaryResult.Loaded(items)
            }
        } catch (_: SecurityException) {
            DictionaryResult.Unavailable("System denied access to the personal dictionary provider.")
        } catch (_: Exception) {
            DictionaryResult.Unavailable("Personal dictionary could not be loaded on this device.")
        }
    }

    fun addEntry(
        context: Context,
        word: String,
        shortcut: String?,
        localeTag: String,
    ): Boolean {
        val trimmedWord = word.trim()
        if (trimmedWord.isEmpty()) return false
        val trimmedShortcut = shortcut?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedLocale = localeTag.replace('-', '_')
        val values = ContentValues().apply {
            put(UserDictionary.Words.WORD, trimmedWord)
            put(UserDictionary.Words.FREQUENCY, 250)
            put(UserDictionary.Words.LOCALE, normalizedLocale)
            if (trimmedShortcut != null) {
                put(UserDictionary.Words.SHORTCUT, trimmedShortcut)
            }
        }
        return try {
            val inserted = try {
                context.contentResolver.insert(UserDictionary.Words.CONTENT_URI, values)
            } catch (_: IllegalArgumentException) {
                values.remove(UserDictionary.Words.SHORTCUT)
                context.contentResolver.insert(UserDictionary.Words.CONTENT_URI, values)
            }
            if (inserted != null) {
                RhemaLatinIME.requestLiveReload()
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun deleteEntry(context: Context, entry: TextShortcutEntry): Boolean {
        return try {
            val deleted = if (entry.id > 0L) {
                context.contentResolver.delete(
                    UserDictionary.Words.CONTENT_URI,
                    "${UserDictionary.Words._ID} = ?",
                    arrayOf(entry.id.toString()),
                )
            } else {
                context.contentResolver.delete(
                    UserDictionary.Words.CONTENT_URI,
                    "${UserDictionary.Words.WORD} = ?",
                    arrayOf(entry.word),
                )
            }
            if (deleted > 0) {
                RhemaLatinIME.requestLiveReload()
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Modular programmatic flat-hairline view builders, visual theme tiles, ambient previews,
 * sticky IME test bar, and dialogs for [KeyboardSettingsActivity].
 */
object KeyboardSettingsPickers {

    private const val LP_MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private const val LP_WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    data class SelectableRowHandle(
        val row: LinearLayout,
        val titleView: TextView,
        val dotView: FrameLayout,
    ) {
        fun setSelectedState(selected: Boolean) {
            val context = row.context
            OneUiComponents.setSelectionDotChecked(dotView, selected)
            titleView.setTextColor(
                if (selected) OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
                else OneUiComponents.attrColor(context, android.R.attr.textColorPrimary),
            )
            titleView.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    data class ThemeModeTileHandle(
        val tile: FrameLayout,
        val updateSelected: (Boolean) -> Unit,
    )

    data class HighContrastTileHandle(
        val tile: FrameLayout,
        val updateSelected: (Boolean) -> Unit,
    )

    data class SliderControlHandle(
        val container: LinearLayout,
        val seekBar: SeekBar,
        val valueView: TextView,
        val setValueSilently: (Int) -> Unit,
    )

    data class FloatingPreviewHandle(
        val container: FrameLayout,
        val updateAlpha: (Int) -> Unit,
    )

    data class StyleSelectorHandle(
        val container: LinearLayout,
        val setSelectedSilently: (KeyboardTransparencyStyle) -> Unit,
    )

    data class EmojiSizeSelectorHandle(
        val container: LinearLayout,
        val setSelectedSilently: (EmojiSizeTier) -> Unit,
    )

    private fun leadingIconView(context: Context, @DrawableRes iconRes: Int): ImageView =
        ImageView(context).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(
                OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary),
            )
            layoutParams = LinearLayout.LayoutParams(
                dp(context, BaseSettingsActivity.ICON_DP),
                dp(context, BaseSettingsActivity.ICON_DP),
            ).apply {
                marginEnd = dp(context, BaseSettingsActivity.ICON_GAP_DP)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    fun switchRow(
        context: Context,
        title: String,
        subtitle: String,
        checked: Boolean,
        @DrawableRes icon: Int? = null,
        switchTag: String? = null,
        @androidx.annotation.ColorRes activeColorRes: Int = R.color.oneui_accent_cobalt,
        onToggle: (Boolean) -> Unit,
    ): Pair<LinearLayout, OneUiComponents.CobaltRingToggleView> {
        val toggle = OneUiComponents.cobaltRingToggle(
            context,
            checked = checked,
            clickable = false,
            activeColorRes = activeColorRes,
        ).apply {
            if (switchTag != null) tag = switchTag
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), dp(context, 14), dp(context, 18), dp(context, 14))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
        }
        if (icon != null) {
            row.addView(leadingIconView(context, icon))
        }
        val textCol = buildTextColumn(context, title, subtitle).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 12)
            }
        }
        row.addView(textCol)
        row.addView(toggle)
        row.setOnClickListener {
            UiTapHaptics.tick(row)
            val next = !toggle.isChecked
            toggle.isChecked = next
            onToggle(next)
        }
        return row to toggle
    }

    fun splitSwitchRow(
        context: Context,
        title: String,
        subtitle: String,
        checked: Boolean,
        @DrawableRes icon: Int? = null,
        rowTag: String? = null,
        switchTag: String? = null,
        onRowClick: () -> Unit,
        onToggle: (Boolean) -> Unit,
    ): Pair<LinearLayout, OneUiComponents.CobaltRingToggleView> {
        val row = LinearLayout(context).apply {
            if (rowTag != null) tag = rowTag
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(context, 12), 0)
        }

        val leftTapZone = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), dp(context, 14), dp(context, 16), dp(context, 14))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
            setOnClickListener {
                UiTapHaptics.tick(this)
                onRowClick()
            }
        }
        if (icon != null) {
            leftTapZone.addView(leadingIconView(context, icon))
        }
        leftTapZone.addView(
            buildTextColumn(context, title, subtitle).apply {
                layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
            },
        )

        val verticalDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(context, 28)).apply {
                marginEnd = dp(context, 8)
            }
            setBackgroundColor(OneUiComponents.hairlineColor(context))
        }

        val toggle = OneUiComponents.cobaltRingToggle(context, checked = checked, clickable = true).apply {
            if (switchTag != null) tag = switchTag
            setOnClickListener {
                UiTapHaptics.tick(this)
                val next = !isChecked
                isChecked = next
                onToggle(next)
            }
        }

        row.addView(leftTapZone)
        row.addView(verticalDivider)
        row.addView(toggle)
        return row to toggle
    }

    fun selectableRowWithHandle(
        context: Context,
        title: String,
        subtitle: String? = null,
        selected: Boolean,
        @DrawableRes icon: Int? = null,
        onClick: () -> Unit,
    ): SelectableRowHandle {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), dp(context, 14), dp(context, 16), dp(context, 14))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
        }
        if (icon != null) {
            row.addView(leadingIconView(context, icon))
        }
        val textCol = buildTextColumn(context, title, subtitle).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 12)
            }
        }
        val titleView = textCol.findViewWithTag<TextView>("title")
        val dot = OneUiComponents.selectionDot(context, selected)
        row.addView(textCol)
        row.addView(dot)
        return SelectableRowHandle(row, titleView, dot).also { it.setSelectedState(selected) }
    }

    fun selectableRow(
        context: Context,
        title: String,
        subtitle: String? = null,
        selected: Boolean,
        @DrawableRes icon: Int? = null,
        onClick: () -> Unit,
    ): LinearLayout = selectableRowWithHandle(context, title, subtitle, selected, icon, onClick).row

    /**
     * Elevated flat-hairline Engine status row with cobalt leading icon, compact 2-line summary
     * tagged [KeyboardSettingsActivity.TAG_ENGINE_STATUS_FOOTER], and non-interactive status pill
     * badge (Ready / Loading / Attention / Idle).
     */
    fun buildEngineStatusRow(
        context: Context,
        status: KeyboardEngineStatus,
        onClick: () -> Unit,
    ): LinearLayout {
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), dp(context, 16), dp(context, 16), dp(context, 16))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
        }

        row.addView(leadingIconView(context, R.drawable.ic_kb_settings_engine))

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 12)
            }
        }
        textCol.addView(TextView(context).apply {
            tag = "title"
            text = "Keyboard engine"
            textSize = 17f
            typeface = Typeface.DEFAULT
            setTextColor(primaryText)
        })
        textCol.addView(TextView(context).apply {
            tag = KeyboardSettingsActivity.TAG_ENGINE_STATUS_FOOTER
            text = status.toCompactSummary()
            textSize = 13f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(secondaryText)
            setPadding(0, dp(context, 3), 0, 0)
            isClickable = true
            setOnClickListener {
                UiTapHaptics.tick(row)
                onClick()
            }
        })
        row.addView(textCol)

        val health = KeyboardSettingsPolicy.engineHealthState(status)
        val badge = buildEngineStatusPillBadge(context, status, health)
        row.addView(badge)

        return row
    }

    private fun buildEngineStatusPillBadge(
        context: Context,
        status: KeyboardEngineStatus,
        health: KeyboardSettingsPolicy.EngineHealthState,
    ): TextView {
        val accentColor = when (health) {
            KeyboardSettingsPolicy.EngineHealthState.READY ->
                ContextCompat.getColor(context, R.color.oneui_locked_green)
            KeyboardSettingsPolicy.EngineHealthState.WARNING ->
                ContextCompat.getColor(context, R.color.oneui_warning_amber)
            KeyboardSettingsPolicy.EngineHealthState.UNINITIALIZED ->
                OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        }
        val fillColor = when (health) {
            KeyboardSettingsPolicy.EngineHealthState.UNINITIALIZED ->
                ContextCompat.getColor(context, R.color.oneui_pill_surface)
            else -> ColorUtils.setAlphaComponent(accentColor, 0x26)
        }
        val strokeColor = when (health) {
            KeyboardSettingsPolicy.EngineHealthState.UNINITIALIZED ->
                OneUiComponents.hairlineColor(context)
            else -> ColorUtils.setAlphaComponent(accentColor, 0x66)
        }
        val label = status.toStatusBadgeLabel()
        return TextView(context).apply {
            tag = "engine_status_indicator"
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            gravity = Gravity.CENTER
            isClickable = false
            isFocusable = false
            setTextColor(accentColor)
            setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4))
            background = OneUiComponents.roundedBg(
                fillColor = fillColor,
                radiusPx = dp(context, 12).toFloat(),
                strokeWidthPx = 1,
                strokeColor = strokeColor,
            )
            contentDescription = "Engine $label"
            layoutParams = LinearLayout.LayoutParams(LP_WRAP, LP_WRAP)
        }
    }

    /**
     * Miniature concentric ring-with-core badge for visual theme/contrast tiles.
     */
    private fun buildCompactActiveBadge(context: Context, selected: Boolean): FrameLayout {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val neutral = ContextCompat.getColor(context, R.color.oneui_indicator_ring)
        val container = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(context, 20), dp(context, 20), Gravity.TOP or Gravity.END)
        }
        val ring = View(context).apply {
            tag = OneUiComponents.TAG_DOT_RING
            layoutParams = FrameLayout.LayoutParams(dp(context, 18), dp(context, 18), Gravity.CENTER)
        }
        val core = View(context).apply {
            tag = OneUiComponents.TAG_DOT_CORE
            layoutParams = FrameLayout.LayoutParams(dp(context, 8), dp(context, 8), Gravity.CENTER)
        }
        container.addView(ring)
        container.addView(core)
        paintCompactActiveBadge(container, selected, accent, neutral)
        return container
    }

    private fun paintCompactActiveBadge(
        badge: FrameLayout,
        selected: Boolean,
        @ColorInt accent: Int,
        @ColorInt neutral: Int,
    ) {
        val ctx = badge.context
        badge.findViewWithTag<View>(OneUiComponents.TAG_DOT_RING)?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(dpFloat(ctx, 1.6f), if (selected) accent else neutral)
        }
        val core = badge.findViewWithTag<View>(OneUiComponents.TAG_DOT_CORE)
        core?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accent)
        }
        core?.visibility = if (selected) View.VISIBLE else View.GONE
    }

    /**
     * Visual 2-column theme mode tile with miniature keyboard key grid, cobalt selection border,
     * and crisp concentric active badge. Returns a direct [ThemeModeTileHandle] for mutation-safe updates.
     */
    fun buildThemeModeTile(
        context: Context,
        mode: OneUiThemeMode,
        spec: OneUiPaletteSpec,
        selected: Boolean,
        onClick: () -> Unit,
    ): ThemeModeTileHandle {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val neutralRing = ContextCompat.getColor(context, R.color.oneui_indicator_ring)
        val tileBg = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val hairline = OneUiComponents.hairlineColor(context)

        val tile = FrameLayout(context).apply {
            tag = "theme_tile_${mode.key}"
            setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
        }

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_WRAP)
        }

        // Miniature themed keyboard preview inside the tile
        val miniBoard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            background = createCanvasDrawable(
                context = context,
                spec = spec,
                cornerDp = 10f,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 8)
            }
        }

        // Row 1: 4 miniature letter keys
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 4)
            }
        }
        listOf("Q", "W", "E", "R").forEachIndexed { idx, letter ->
            topRow.addView(TextView(context).apply {
                text = letter
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(spec.keyText)
                background = createMiniTileKeyDrawable(context, spec.keyFill, spec.keyFillGradientEnd, spec.gradientAngleDegrees, spec.keyBorder)
                layoutParams = LinearLayout.LayoutParams(0, dp(context, 19), 1f).apply {
                    if (idx < 3) marginEnd = dp(context, 3)
                }
            })
        }
        miniBoard.addView(topRow)

        // Row 2: Shift + spacebar + Enter
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        bottomRow.addView(TextView(context).apply {
            text = "\u21E7"
            textSize = 9f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(spec.activeShiftIcon)
            background = createMiniTileKeyDrawable(context, spec.functionalFill, null, 0, spec.functionalBorder)
            layoutParams = LinearLayout.LayoutParams(0, dp(context, 18), 1f).apply {
                marginEnd = dp(context, 3)
            }
        })
        bottomRow.addView(View(context).apply {
            background = createMiniTileKeyDrawable(context, spec.spacebarFill, spec.keyFillGradientEnd, spec.gradientAngleDegrees, spec.spacebarBorder)
            layoutParams = LinearLayout.LayoutParams(0, dp(context, 18), 2.4f).apply {
                marginEnd = dp(context, 3)
            }
        })
        bottomRow.addView(TextView(context).apply {
            text = "\u21B5"
            textSize = 9f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(spec.actionIcon)
            background = createMiniTileKeyDrawable(context, spec.actionFill, null, 0, spec.actionBorder)
            layoutParams = LinearLayout.LayoutParams(0, dp(context, 18), 1f)
        })
        miniBoard.addView(bottomRow)
        column.addView(miniBoard)

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val label = TextView(context).apply {
            text = KeyboardSettingsPolicy.themeModeLabel(mode)
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 6)
            }
        }
        val badge = buildCompactActiveBadge(context, selected).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 20), dp(context, 20))
        }
        footerRow.addView(label)
        footerRow.addView(badge)
        column.addView(footerRow)
        tile.addView(column)

        fun applySelection(isSelected: Boolean) {
            tile.isSelected = isSelected
            tile.background = OneUiComponents.roundedBg(
                fillColor = tileBg,
                radiusPx = dp(context, 16).toFloat(),
                strokeWidthPx = dp(context, if (isSelected) 2 else 1).coerceAtLeast(1),
                strokeColor = if (isSelected) accent else hairline,
            )
            label.setTextColor(if (isSelected) accent else primaryText)
            label.typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paintCompactActiveBadge(badge, isSelected, accent, neutralRing)
        }
        applySelection(selected)

        return ThemeModeTileHandle(tile = tile, updateSelected = ::applySelection)
    }

    private fun createMiniTileKeyDrawable(
        context: Context,
        @ColorInt fill: Int,
        @ColorInt gradientEnd: Int?,
        angleDegrees: Int,
        @ColorInt border: Int?,
    ): GradientDrawable {
        val drawable = if (gradientEnd != null && gradientEnd != fill) {
            GradientDrawable(OneUiKeyboardColors.gradientOrientation(angleDegrees), intArrayOf(fill, gradientEnd))
        } else {
            GradientDrawable().apply { setColor(fill) }
        }
        drawable.shape = GradientDrawable.RECTANGLE
        drawable.cornerRadius = dpFloat(context, 4.5f).toFloat()
        if (border != null) {
            drawable.setStroke(1, ColorUtils.setAlphaComponent(border, 0x80))
        }
        return drawable
    }

    /**
     * Quick-starter palette chip rendered in a horizontal strip inside Custom Studio.
     */
    fun buildQuickPaletteChip(
        context: Context,
        preset: KeyboardSettingsPolicy.QuickPalettePreset,
        onClick: () -> Unit,
    ): LinearLayout {
        val pillSurface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = OneUiComponents.roundedBg(
                fillColor = pillSurface,
                radiusPx = dp(context, 18).toFloat(),
                strokeWidthPx = 1,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            setPadding(dp(context, 10), dp(context, 8), dp(context, 12), dp(context, 8))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
        }

        val dot = View(context).apply {
            background = if (preset.colors.surfaceGradientEnabled) {
                GradientDrawable(
                    OneUiKeyboardColors.gradientOrientation(preset.colors.gradientAngleDegrees),
                    intArrayOf(preset.colors.surface, preset.colors.accent),
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(1, OneUiComponents.hairlineColor(context))
                }
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(preset.colors.accent)
                    setStroke(dp(context, 2), preset.colors.surface)
                }
            }
            layoutParams = LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply {
                marginEnd = dp(context, 8)
            }
        }
        chip.addView(dot)
        chip.addView(TextView(context).apply {
            text = preset.name
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primaryText)
        })
        return chip
    }

    /**
     * Flat-hairline saveable Custom Studio slot pill (1..4) with dual-tone dot when saved,
     * subtle empty outline when blank, and cobalt selection ring when active.
     */
    fun buildCustomThemeSlotChip(
        context: Context,
        slotIndex: Int,
        slot: CustomThemeSlot?,
        active: Boolean,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)? = null,
    ): LinearLayout {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val pillSurface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        val hairline = OneUiComponents.hairlineColor(context)
        val isSaved = slot != null

        val chip = LinearLayout(context).apply {
            tag = KeyboardSettingsActivity.TAG_CUSTOM_SLOT_PREFIX + slotIndex
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isSelected = active
            isClickable = true
            isFocusable = true
            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
            background = OneUiComponents.roundedBg(
                fillColor = pillSurface,
                radiusPx = dp(context, 16).toFloat(),
                strokeWidthPx = dp(context, if (active) 2 else 1).coerceAtLeast(1),
                strokeColor = if (active) accent else hairline,
            )
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
            if (onLongClick != null) {
                setOnLongClickListener {
                    UiTapHaptics.tick(this)
                    onLongClick()
                    true
                }
            }
        }

        val dot = View(context).apply {
            background = if (isSaved) {
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(slot.colors.surface, slot.colors.accent),
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(1, hairline)
                }
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dpFloat(context, 1.2f), ContextCompat.getColor(context, R.color.oneui_indicator_ring))
                }
            }
            layoutParams = LinearLayout.LayoutParams(dp(context, 14), dp(context, 14)).apply {
                marginEnd = dp(context, 6)
            }
        }
        chip.addView(dot)
        chip.addView(TextView(context).apply {
            text = slot?.name ?: "Slot ${slotIndex + 1}"
            textSize = 12f
            typeface = if (active || isSaved) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(
                when {
                    active -> accent
                    isSaved -> primaryText
                    else -> secondaryText
                },
            )
        })
        return chip
    }

    fun buildHighContrastTileWithHandle(
        context: Context,
        palette: HighContrastPalette,
        spec: OneUiPaletteSpec,
        selected: Boolean,
        onClick: () -> Unit,
    ): HighContrastTileHandle {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val neutralRing = ContextCompat.getColor(context, R.color.oneui_indicator_ring)
        val surface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val hairline = OneUiComponents.hairlineColor(context)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)

        val card = FrameLayout(context).apply {
            setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
        }

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_WRAP)
        }

        val miniCanvas = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 8), dp(context, 14), dp(context, 8), dp(context, 14))
            background = OneUiComponents.roundedBg(
                fillColor = spec.canvasBackground,
                radiusPx = dp(context, 12).toFloat(),
                strokeWidthPx = 1,
                strokeColor = hairline,
            )
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 10)
            }
        }

        val numFill = spec.numberRowFill ?: spec.keyFill
        val numText = spec.numberRowText ?: spec.keyText
        val numBorder = spec.numberRowBorder ?: spec.keyBorder
        val miniGap = dp(context, 6)

        miniCanvas.addView(buildMiniSampleKey(context, "1", numFill, numText, numBorder, spec.keyBorderWidthDp, miniGap))
        miniCanvas.addView(buildMiniSampleKey(context, "A", spec.keyFill, spec.keyText, spec.keyBorder, spec.keyBorderWidthDp, miniGap))
        miniCanvas.addView(buildMiniSampleKey(context, "#", spec.functionalFill, spec.functionalText, spec.functionalBorder, spec.functionalBorderWidthDp, 0))

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
        }
        val label = TextView(context).apply {
            text = KeyboardSettingsPolicy.highContrastPaletteLabel(palette)
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 6)
            }
        }
        val badge = buildCompactActiveBadge(context, selected).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 20), dp(context, 20))
        }
        footerRow.addView(label)
        footerRow.addView(badge)

        column.addView(miniCanvas)
        column.addView(footerRow)
        card.addView(column)

        fun applySelection(isSelected: Boolean) {
            card.isSelected = isSelected
            card.background = OneUiComponents.roundedBg(
                fillColor = surface,
                radiusPx = dp(context, 16).toFloat(),
                strokeWidthPx = dp(context, if (isSelected) 2 else 1).coerceAtLeast(1),
                strokeColor = if (isSelected) accent else hairline,
            )
            label.setTextColor(if (isSelected) accent else primaryText)
            label.typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paintCompactActiveBadge(badge, isSelected, accent, neutralRing)
        }
        applySelection(selected)

        return HighContrastTileHandle(tile = card, updateSelected = ::applySelection)
    }

    private fun buildMiniSampleKey(
        context: Context,
        symbol: String,
        @ColorInt fill: Int,
        @ColorInt textColor: Int,
        @ColorInt border: Int?,
        borderWidthDp: Float,
        endMarginPx: Int,
    ): TextView = TextView(context).apply {
        text = symbol
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(textColor)
        background = OneUiComponents.roundedBg(
            fillColor = fill,
            radiusPx = dpFloat(context, 6.5f).toFloat(),
            strokeWidthPx = if (border != null && borderWidthDp > 0f) dpFloat(context, borderWidthDp) else 0,
            strokeColor = border ?: Color.TRANSPARENT,
        )
        layoutParams = LinearLayout.LayoutParams(0, dp(context, 38), 1f).apply {
            marginEnd = endMarginPx
        }
    }

    /**
     * Subtle ambient geometric backdrop so glass/key translucency, floating opacity, and 2-color
     * gradient strands visibly shine in Settings previews.
     */
    internal class AmbientBackdropView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x333B82F6
            style = Paint.Style.FILL
        }
        private val orbPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x3A2563EB
            style = Paint.Style.FILL
        }
        private val orbPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x2E10B981
            style = Paint.Style.FILL
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            bgPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                0xFF0B1120.toInt(), 0xFF172554.toInt(),
                Shader.TileMode.CLAMP,
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            canvas.drawCircle(w * 0.22f, h * 0.30f, h * 0.42f, orbPaint1)
            canvas.drawCircle(w * 0.80f, h * 0.72f, h * 0.48f, orbPaint2)

            val step = (context.resources.displayMetrics.density * 14f).coerceAtLeast(10f)
            val r = (context.resources.displayMetrics.density * 1.4f).coerceAtLeast(1.5f)
            var y = step * 0.5f
            while (y < h) {
                var x = step * 0.5f
                while (x < w) {
                    canvas.drawCircle(x, y, r, dotPaint)
                    x += step
                }
                y += step
            }
        }
    }

    private fun createCanvasDrawable(
        context: Context,
        spec: OneUiPaletteSpec,
        cornerDp: Float,
        @ColorInt strokeColor: Int,
        alphaOverride: Int = 255,
    ): GradientDrawable {
        val start = if (alphaOverride < 255) ColorUtils.setAlphaComponent(spec.canvasBackground, alphaOverride) else spec.canvasBackground
        val end = spec.canvasGradientEnd?.let {
            if (alphaOverride < 255) ColorUtils.setAlphaComponent(it, alphaOverride) else it
        }
        val drawable = if (!spec.isHighContrast && end != null && end != start) {
            GradientDrawable(OneUiKeyboardColors.gradientOrientation(spec.gradientAngleDegrees), intArrayOf(start, end))
        } else {
            GradientDrawable().apply { setColor(start) }
        }
        drawable.shape = GradientDrawable.RECTANGLE
        drawable.cornerRadius = dpFloat(context, cornerDp).toFloat()
        drawable.setStroke(1, strokeColor)
        return drawable
    }

    /**
     * Upgraded Theme Park miniature keyboard preview rendered over an ambient patterned backdrop,
     * with real thin-stroke toolbar icons, realistic K2.4A proportions (`!#1`, neutral Shift with
     * cobalt arrow, `EN (UK)` spacebar, neutral Enter, 6.5dp corners), and real 2-color gradients.
     */
    fun buildThemePreviewCard(
        context: Context,
        spec: OneUiPaletteSpec,
        hasBorders: Boolean,
    ): FrameLayout {
        val outer = FrameLayout(context).apply {
            background = OneUiComponents.roundedBg(
                fillColor = Color.TRANSPARENT,
                radiusPx = dp(context, 18).toFloat(),
                strokeWidthPx = 1,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(context, 20)
                marginEnd = dp(context, 20)
                bottomMargin = dp(context, 12)
            }
        }

        // Ambient patterned backdrop so frosted key translucency visibly shines
        outer.addView(AmbientBackdropView(context).apply {
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_MATCH)
        })

        // Keep keyboard canvas slightly translucent in preview when keyFillAlphaPercent < 100
        // so the ambient pattern subtly shines through the glass keyboard look.
        val canvasAlpha = if (!spec.isHighContrast && (spec.keyFillAlphaPercent < 100 || spec.keyCapStyle == OneUiKeyCapStyle.GLASS)) {
            ((spec.keyFillAlphaPercent.coerceIn(30, 100) / 100f) * 235f).toInt().coerceIn(130, 240)
        } else {
            255
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = createCanvasDrawable(
                context = context,
                spec = spec,
                cornerDp = 16f,
                strokeColor = Color.TRANSPARENT,
                alphaOverride = canvasAlpha,
            )
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                setMargins(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
            }
        }

        // Toolbar strip with real K2.4A thin-stroke icons (left Tools pill + Emoji + Clipboard + Mic)
        val strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 10), dp(context, 7), dp(context, 10), dp(context, 7))
            background = OneUiComponents.roundedBg(
                fillColor = ColorUtils.setAlphaComponent(spec.stripBackground, canvasAlpha),
                radiusPx = dp(context, 14).toFloat(),
            )
        }

        val toolsPill = FrameLayout(context).apply {
            background = OneUiComponents.roundedBg(
                fillColor = spec.toolbarBadge,
                radiusPx = dp(context, 12).toFloat(),
            )
            layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 24)).apply {
                marginEnd = dp(context, 10)
            }
        }
        toolsPill.addView(ImageView(context).apply {
            setImageResource(KeyboardR.drawable.kb_ic_tools_grid)
            setColorFilter(spec.toolbarIcon, PorterDuff.Mode.SRC_IN)
            layoutParams = FrameLayout.LayoutParams(dp(context, 15), dp(context, 15), Gravity.CENTER)
        })
        strip.addView(toolsPill)

        strip.addView(View(context).apply {
            tag = KeyboardSettingsActivity.TAG_PREVIEW_TOOLBAR_SPACER
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        listOf(
            KeyboardR.drawable.kb_ic_emoji,
            KeyboardR.drawable.kb_ic_clipboard,
            KeyboardR.drawable.kb_ic_mic,
        ).forEachIndexed { idx, iconRes ->
            strip.addView(ImageView(context).apply {
                setImageResource(iconRes)
                setColorFilter(spec.toolbarIcon, PorterDuff.Mode.SRC_IN)
                layoutParams = LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)).apply {
                    if (idx < 2) marginEnd = dp(context, 14)
                }
            })
        }
        card.addView(strip)

        val keysBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
        }

        // Row 1: Number row
        val numRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { bottomMargin = dp(context, 5) }
        }
        listOf("1", "2", "3", "4", "5").forEachIndexed { idx, label ->
            numRow.addView(
                buildStyledPreviewKey(
                    context = context,
                    label = label,
                    fill = spec.numberRowFill ?: spec.keyFill,
                    textColor = spec.numberRowText ?: spec.keyText,
                    border = spec.numberRowBorder ?: spec.keyBorder,
                    borderWidthDp = spec.keyBorderWidthDp,
                    spec = spec,
                    hasBorders = hasBorders,
                    weight = 1f,
                    endMarginPx = if (idx < 4) dp(context, 4) else 0,
                    isPrimaryKey = true,
                ),
            )
        }
        keysBody.addView(numRow)

        // Row 2: Letters
        val alphaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { bottomMargin = dp(context, 5) }
        }
        listOf("Q", "W", "E", "R", "T").forEachIndexed { idx, label ->
            alphaRow.addView(
                buildStyledPreviewKey(
                    context = context,
                    label = label,
                    fill = spec.keyFill,
                    textColor = spec.keyText,
                    border = spec.keyBorder,
                    borderWidthDp = spec.keyBorderWidthDp,
                    spec = spec,
                    hasBorders = hasBorders,
                    weight = 1f,
                    endMarginPx = if (idx < 4) dp(context, 4) else 0,
                    isPrimaryKey = true,
                ),
            )
        }
        keysBody.addView(alphaRow)

        // Row 3: !#1 | neutral Shift (cobalt arrow) | EN (UK) spacebar | neutral Enter
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        bottomRow.addView(
            buildStyledPreviewKey(
                context = context,
                label = "!#1",
                fill = spec.functionalFill,
                textColor = spec.functionalText,
                border = spec.functionalBorder,
                borderWidthDp = spec.functionalBorderWidthDp,
                spec = spec,
                hasBorders = hasBorders,
                weight = 1.05f,
                endMarginPx = dp(context, 4),
                isAlwaysVisibleCard = true,
                textSizeSp = 11f,
            ),
        )
        bottomRow.addView(
            buildStyledPreviewKey(
                context = context,
                label = "\u21E7",
                fill = spec.activeShiftFill,
                textColor = spec.activeShiftIcon,
                border = spec.activeShiftBorder,
                borderWidthDp = spec.activeShiftBorderWidthDp,
                spec = spec,
                hasBorders = hasBorders,
                weight = 0.9f,
                endMarginPx = dp(context, 4),
                isAlwaysVisibleCard = true,
            ),
        )
        bottomRow.addView(
            buildStyledPreviewKey(
                context = context,
                label = "EN (UK)",
                fill = spec.spacebarFill,
                textColor = spec.spacebarText,
                border = spec.spacebarBorder,
                borderWidthDp = spec.keyBorderWidthDp,
                spec = spec,
                hasBorders = hasBorders,
                weight = 2.25f,
                endMarginPx = dp(context, 4),
                isAlwaysVisibleCard = true,
                isPrimaryKey = true,
                textSizeSp = 11f,
            ),
        )
        bottomRow.addView(
            buildStyledPreviewKey(
                context = context,
                label = "\u21B5",
                fill = spec.actionFill,
                textColor = spec.actionIcon,
                border = spec.actionBorder,
                borderWidthDp = spec.actionBorderWidthDp,
                spec = spec,
                hasBorders = hasBorders,
                weight = 1.0f,
                endMarginPx = 0,
                isAlwaysVisibleCard = true,
            ),
        )
        keysBody.addView(bottomRow)
        card.addView(keysBody)
        outer.addView(card)
        return outer
    }

    /**
     * Miniature floating keyboard over an ambient patterned app-like backdrop so users immediately
     * see floating transparency (35%..100%) update in real time as they slide.
     */
    fun buildFloatingTransparencyPreview(
        context: Context,
        initialAlphaPercent: Int,
        spec: OneUiPaletteSpec,
    ): FloatingPreviewHandle {
        val outer = FrameLayout(context).apply {
            background = OneUiComponents.roundedBg(
                fillColor = Color.TRANSPARENT,
                radiusPx = dp(context, 16).toFloat(),
                strokeWidthPx = 1,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 124)).apply {
                marginStart = dp(context, 24)
                marginEnd = dp(context, 24)
                topMargin = dp(context, 4)
                bottomMargin = dp(context, 12)
            }
        }

        outer.addView(AmbientBackdropView(context).apply {
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_MATCH)
        })

        // Subtle mock app text lines behind the floating keyboard to make translucency unmistakable
        val bgLines = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14))
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_MATCH)
        }
        listOf("Rhema Cadence Notes", "The quick brown fox jumps over", "the lazy dog in real time...").forEach { line ->
            bgLines.addView(TextView(context).apply {
                text = line
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0x99E2E8F0.toInt())
                setPadding(0, 0, 0, dp(context, 6))
            })
        }
        outer.addView(bgLines)

        val floatingMini = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
            background = createCanvasDrawable(
                context = context,
                spec = spec,
                cornerDp = 12f,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            layoutParams = FrameLayout.LayoutParams(dp(context, 224), LP_WRAP, Gravity.CENTER)
        }

        val keyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 5)
            }
        }
        listOf("Q", "W", "E", "R", "T").forEachIndexed { idx, letter ->
            keyRow.addView(TextView(context).apply {
                text = letter
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(spec.keyText)
                background = OneUiComponents.roundedBg(
                    fillColor = spec.keyFill,
                    radiusPx = dpFloat(context, 6f).toFloat(),
                )
                layoutParams = LinearLayout.LayoutParams(0, dp(context, 24), 1f).apply {
                    if (idx < 4) marginEnd = dp(context, 4)
                }
            })
        }
        floatingMini.addView(keyRow)

        val spaceRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        spaceRow.addView(TextView(context).apply {
            text = "EN (UK)"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(spec.spacebarText)
            background = OneUiComponents.roundedBg(
                fillColor = spec.spacebarFill,
                radiusPx = dpFloat(context, 6f).toFloat(),
            )
            layoutParams = LinearLayout.LayoutParams(dp(context, 118), dp(context, 22))
        })
        floatingMini.addView(spaceRow)
        outer.addView(floatingMini)

        fun applyAlpha(percent: Int) {
            floatingMini.alpha = (percent.coerceIn(35, 100) / 100f)
        }
        applyAlpha(initialAlphaPercent)

        return FloatingPreviewHandle(container = outer, updateAlpha = ::applyAlpha)
    }

    private fun buildStyledPreviewKey(
        context: Context,
        label: String,
        @ColorInt fill: Int,
        @ColorInt textColor: Int,
        @ColorInt border: Int?,
        borderWidthDp: Float,
        spec: OneUiPaletteSpec,
        hasBorders: Boolean,
        weight: Float,
        endMarginPx: Int,
        isAlwaysVisibleCard: Boolean = false,
        isPrimaryKey: Boolean = false,
        textSizeSp: Float = 13f,
    ): TextView = TextView(context).apply {
        text = label
        textSize = textSizeSp
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(textColor)
        background = createStyledKeyDrawable(
            context = context,
            fill = fill,
            border = border,
            borderWidthDp = borderWidthDp,
            spec = spec,
            hasBorders = hasBorders,
            isAlwaysVisibleCard = isAlwaysVisibleCard,
            isPrimaryKey = isPrimaryKey,
        )
        layoutParams = LinearLayout.LayoutParams(0, dp(context, 34), weight).apply {
            marginEnd = endMarginPx
        }
    }

    private fun createStyledKeyDrawable(
        context: Context,
        @ColorInt fill: Int,
        @ColorInt border: Int?,
        borderWidthDp: Float,
        spec: OneUiPaletteSpec,
        hasBorders: Boolean,
        isAlwaysVisibleCard: Boolean,
        isPrimaryKey: Boolean = false,
    ): Drawable {
        val style = if (spec.isHighContrast) OneUiKeyCapStyle.DEFAULT else spec.keyCapStyle
        val radius = dpFloat(
            context,
            when (style) {
                OneUiKeyCapStyle.PILL_FILLED, OneUiKeyCapStyle.PILL_OUTLINE -> 18f
                else -> 6.5f
            },
        ).toFloat()
        val alphaPercent = if (spec.isHighContrast) 100 else spec.keyFillAlphaPercent.coerceIn(
            CustomThemeColors.MIN_ALPHA_PERCENT,
            CustomThemeColors.MAX_ALPHA_PERCENT,
        )
        val effectivePercent = if (style == OneUiKeyCapStyle.GLASS) minOf(alphaPercent, 82) else alphaPercent
        fun applyAlpha(@ColorInt c: Int): Int = if (effectivePercent >= 100) c else {
            ColorUtils.setAlphaComponent(c, ((Color.alpha(c) * effectivePercent) / 100f).toInt().coerceIn(0, 255))
        }

        val alphaFill = applyAlpha(fill)
        val gradientEnd = if (!spec.isHighContrast && isPrimaryKey && spec.keyFillGradientEnd != null && spec.keyFillGradientEnd != fill) {
            applyAlpha(spec.keyFillGradientEnd!!)
        } else {
            null
        }

        fun makeFaceShape(solidOrStart: Int, end: Int?): GradientDrawable = if (end != null) {
            GradientDrawable(
                OneUiKeyboardColors.gradientOrientation(spec.gradientAngleDegrees),
                intArrayOf(solidOrStart, end),
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
            }
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(solidOrStart)
            }
        }

        val showBorder = when {
            spec.isHighContrast -> border != null && borderWidthDp > 0f
            style == OneUiKeyCapStyle.OUTLINE || style == OneUiKeyCapStyle.PILL_OUTLINE -> true
            else -> hasBorders && border != null && borderWidthDp > 0f
        }
        val effectiveBorder = if (!showBorder) null else (border ?: spec.keyText)

        return when (style) {
            OneUiKeyCapStyle.SOFT_DEPTH -> {
                val lip = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(ColorUtils.blendARGB(fill, Color.BLACK, 0.32f))
                }
                val top = makeFaceShape(alphaFill, gradientEnd).apply {
                    if (effectiveBorder != null && borderWidthDp > 0f) {
                        setStroke(dpFloat(context, borderWidthDp), effectiveBorder)
                    }
                }
                LayerDrawable(arrayOf(lip, top)).apply {
                    setLayerInset(1, 0, 0, 0, dpFloat(context, 1.5f))
                }
            }
            OneUiKeyCapStyle.GLASS -> makeFaceShape(alphaFill, gradientEnd).apply {
                setStroke(dp(context, 1).coerceAtLeast(1), ColorUtils.setAlphaComponent(effectiveBorder ?: Color.WHITE, 72))
            }
            OneUiKeyCapStyle.BOTTOM_BORDER -> {
                val bar = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(effectiveBorder ?: spec.accent)
                }
                val face = makeFaceShape(alphaFill, gradientEnd)
                LayerDrawable(arrayOf(bar, face)).apply {
                    setLayerInset(1, 0, 0, 0, dp(context, 2).coerceAtLeast(2))
                }
            }
            OneUiKeyCapStyle.OUTLINE, OneUiKeyCapStyle.PILL_OUTLINE -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(ColorUtils.setAlphaComponent(fill, 36))
                setStroke(dpFloat(context, borderWidthDp.coerceAtLeast(1.5f)), effectiveBorder ?: spec.keyText)
            }
            OneUiKeyCapStyle.DEFAULT, OneUiKeyCapStyle.PILL_FILLED -> {
                val borderlessDefault =
                    !spec.isHighContrast && !hasBorders && style == OneUiKeyCapStyle.DEFAULT && !isAlwaysVisibleCard && gradientEnd == null
                if (borderlessDefault) {
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radius
                        setColor(Color.TRANSPARENT)
                    }
                } else {
                    makeFaceShape(alphaFill, gradientEnd).apply {
                        if (effectiveBorder != null && borderWidthDp > 0f) {
                            setStroke(dpFloat(context, borderWidthDp), effectiveBorder)
                        }
                    }
                }
            }
        }
    }

    fun buildTwoPillTabToggle(
        context: Context,
        leftLabel: String,
        rightLabel: String,
        selectedIndex: Int,
        onSelect: (Int) -> Unit,
    ): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = OneUiComponents.roundedBg(
                fillColor = ContextCompat.getColor(context, R.color.oneui_pill_surface),
                radiusPx = dp(context, 22).toFloat(),
                strokeWidthPx = 1,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(context, 24)
                marginEnd = dp(context, 24)
                bottomMargin = dp(context, 12)
            }
        }
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)

        listOf(leftLabel, rightLabel).forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            container.addView(TextView(context).apply {
                text = label
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (selected) Color.WHITE else primaryText)
                setPadding(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9))
                if (selected) {
                    background = OneUiComponents.roundedBg(accent, dp(context, 18).toFloat())
                }
                layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    UiTapHaptics.tick(this)
                    onSelect(idx)
                }
            })
        }
        return container
    }

    fun buildThreePillStyleSelectorWithHandle(
        context: Context,
        selected: KeyboardTransparencyStyle,
        onSelect: (KeyboardTransparencyStyle) -> Unit,
    ): StyleSelectorHandle {
        val container = LinearLayout(context).apply {
            tag = KeyboardSettingsActivity.TAG_SIZE_TRANSPARENCY_STYLE_SELECTOR
            orientation = LinearLayout.HORIZONTAL
            background = OneUiComponents.roundedBg(
                fillColor = ContextCompat.getColor(context, R.color.oneui_pill_surface),
                radiusPx = dp(context, 22).toFloat(),
                strokeWidthPx = 1,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(context, 24)
                marginEnd = dp(context, 24)
                topMargin = dp(context, 4)
                bottomMargin = dp(context, 12)
            }
        }
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val options = listOf(
            Triple(KeyboardTransparencyStyle.FROSTED, "Frosted", KeyboardSettingsActivity.TAG_SIZE_STYLE_FROSTED),
            Triple(KeyboardTransparencyStyle.OUTLINED, "Outlined", KeyboardSettingsActivity.TAG_SIZE_STYLE_OUTLINED),
            Triple(KeyboardTransparencyStyle.MINIMAL, "Minimal", KeyboardSettingsActivity.TAG_SIZE_STYLE_MINIMAL),
        )
        val pillViews = linkedMapOf<KeyboardTransparencyStyle, TextView>()

        fun applySelection(activeStyle: KeyboardTransparencyStyle) {
            pillViews.forEach { (style, tv) ->
                val isSelected = style == activeStyle
                tv.isSelected = isSelected
                tv.typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                tv.setTextColor(if (isSelected) Color.WHITE else primaryText)
                tv.background = if (isSelected) {
                    OneUiComponents.roundedBg(accent, dp(context, 18).toFloat())
                } else {
                    null
                }
            }
        }

        options.forEach { (style, label, viewTag) ->
            val tv = TextView(context).apply {
                tag = viewTag
                text = label
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9))
                layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    UiTapHaptics.tick(this)
                    applySelection(style)
                    onSelect(style)
                }
            }
            pillViews[style] = tv
            container.addView(tv)
        }
        applySelection(selected)
        return StyleSelectorHandle(
            container = container,
            setSelectedSilently = ::applySelection,
        )
    }

    fun buildThreePillStyleSelector(
        context: Context,
        selected: KeyboardTransparencyStyle,
        onSelect: (KeyboardTransparencyStyle) -> Unit,
    ): LinearLayout = buildThreePillStyleSelectorWithHandle(
        context = context,
        selected = selected,
        onSelect = onSelect,
    ).container

    fun buildFourPillEmojiSizeSelectorWithHandle(
        context: Context,
        selected: EmojiSizeTier,
        onSelect: (EmojiSizeTier) -> Unit,
    ): EmojiSizeSelectorHandle {
        val container = LinearLayout(context).apply {
            tag = KeyboardSettingsActivity.TAG_EMOJI_SIZE_SELECTOR
            orientation = LinearLayout.HORIZONTAL
            background = OneUiComponents.roundedBg(
                fillColor = ContextCompat.getColor(context, R.color.oneui_pill_surface),
                radiusPx = dp(context, 22).toFloat(),
                strokeWidthPx = 1,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(context, 24)
                marginEnd = dp(context, 24)
                topMargin = dp(context, 6)
                bottomMargin = dp(context, 12)
            }
        }
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val options = listOf(
            Triple(EmojiSizeTier.SMALL, EmojiSizeTier.SMALL.label, KeyboardSettingsActivity.TAG_EMOJI_SIZE_SMALL),
            Triple(EmojiSizeTier.DEFAULT, EmojiSizeTier.DEFAULT.label, KeyboardSettingsActivity.TAG_EMOJI_SIZE_DEFAULT),
            Triple(EmojiSizeTier.LARGE, EmojiSizeTier.LARGE.label, KeyboardSettingsActivity.TAG_EMOJI_SIZE_LARGE),
            Triple(EmojiSizeTier.XL, EmojiSizeTier.XL.label, KeyboardSettingsActivity.TAG_EMOJI_SIZE_XL),
        )
        val pillViews = linkedMapOf<EmojiSizeTier, TextView>()

        fun applySelection(activeTier: EmojiSizeTier) {
            pillViews.forEach { (tier, tv) ->
                val isSelected = tier == activeTier
                tv.isSelected = isSelected
                tv.typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                tv.setTextColor(if (isSelected) Color.WHITE else primaryText)
                tv.background = if (isSelected) {
                    OneUiComponents.roundedBg(accent, dp(context, 18).toFloat())
                } else {
                    null
                }
            }
        }

        options.forEach { (tier, label, viewTag) ->
            val tv = TextView(context).apply {
                tag = viewTag
                text = label
                textSize = 13.5f
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(context, 6), dp(context, 9), dp(context, 6), dp(context, 9))
                layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    UiTapHaptics.tick(this)
                    applySelection(tier)
                    onSelect(tier)
                }
            }
            pillViews[tier] = tv
            container.addView(tv)
        }
        applySelection(selected)
        return EmojiSizeSelectorHandle(
            container = container,
            setSelectedSilently = ::applySelection,
        )
    }

    fun buildKeyCapStyleChip(
        context: Context,
        style: OneUiKeyCapStyle,
        spec: OneUiPaletteSpec,
        selected: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val neutralRing = ContextCompat.getColor(context, R.color.oneui_indicator_ring)
        val surface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val hairline = OneUiComponents.hairlineColor(context)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)

        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = OneUiComponents.roundedBg(
                fillColor = surface,
                radiusPx = dp(context, 14).toFloat(),
                strokeWidthPx = dp(context, if (selected) 2 else 1).coerceAtLeast(1),
                strokeColor = if (selected) accent else hairline,
            )
            setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
        }

        val sampleSpec = spec.copy(keyCapStyle = style)
        val sampleKey = TextView(context).apply {
            text = "A"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(sampleSpec.keyText)
            background = createStyledKeyDrawable(
                context = context,
                fill = sampleSpec.keyFill,
                border = sampleSpec.keyBorder,
                borderWidthDp = sampleSpec.keyBorderWidthDp,
                spec = sampleSpec,
                hasBorders = true,
                isAlwaysVisibleCard = true,
                isPrimaryKey = true,
            )
            layoutParams = LinearLayout.LayoutParams(dp(context, 34), dp(context, 30)).apply {
                marginEnd = dp(context, 10)
            }
        }

        val title = TextView(context).apply {
            text = KeyboardSettingsPolicy.keyCapStyleLabel(style)
            textSize = 14f
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (selected) accent else primaryText)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        }

        chip.addView(sampleKey)
        chip.addView(title)
        val badge = buildCompactActiveBadge(context, selected).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 20), dp(context, 20))
        }
        paintCompactActiveBadge(badge, selected, accent, neutralRing)
        chip.addView(badge)
        return chip
    }

    fun buildColorSwatchRow(
        context: Context,
        label: String,
        @ColorInt colorInt: Int,
        @ColorInt gradientEndColor: Int? = null,
        gradientAngleDegrees: Int = 0,
        onClick: () -> Unit,
    ): LinearLayout {
        val endColor = if (gradientEndColor != null && gradientEndColor != colorInt) gradientEndColor else null
        val hexCaption = if (endColor != null) {
            "${KeyboardSettingsPolicy.formatHexColor(colorInt)} \u2192 ${KeyboardSettingsPolicy.formatHexColor(endColor)}"
        } else {
            KeyboardSettingsPolicy.formatHexColor(colorInt)
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), dp(context, 14), dp(context, 24), dp(context, 14))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
            setOnClickListener {
                UiTapHaptics.tick(this)
                onClick()
            }
        }

        val textCol = buildTextColumn(context, label, hexCaption).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 16)
            }
        }
        val swatch = View(context).apply {
            background = if (endColor != null) {
                GradientDrawable(
                    OneUiKeyboardColors.gradientOrientation(gradientAngleDegrees),
                    intArrayOf(colorInt, endColor),
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(context, 14).toFloat()
                    setStroke(dp(context, 1).coerceAtLeast(1), OneUiComponents.hairlineColor(context))
                }
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorInt)
                    setStroke(dp(context, 1).coerceAtLeast(1), OneUiComponents.hairlineColor(context))
                }
            }
            layoutParams = LinearLayout.LayoutParams(
                dp(context, if (endColor != null) 46 else 28),
                dp(context, 28),
            )
        }
        row.addView(textCol)
        row.addView(swatch)
        return row
    }

    fun buildSliderControlWithHandle(
        context: Context,
        label: String,
        valueText: String,
        min: Int,
        max: Int,
        current: Int,
        enabled: Boolean = true,
        description: String? = null,
        disabledNote: String? = null,
        stepDelta: Int = 5,
        formatValue: (Int) -> String = { "$it%" },
        onValueChanged: (Int) -> Unit,
    ): SliderControlHandle {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        val pillSurface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val clamped = current.coerceIn(min, max)
        var updatingSilently = false

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 24), dp(context, 14), dp(context, 24), dp(context, 14))
            alpha = if (enabled) 1f else 0.45f
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 4)
            }
        }
        headerRow.addView(TextView(context).apply {
            tag = "title"
            text = label
            textSize = 16f
            typeface = Typeface.DEFAULT
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        })
        val valueView = TextView(context).apply {
            text = valueText
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
        }
        headerRow.addView(valueView)
        container.addView(headerRow)

        if (!description.isNullOrBlank()) {
            container.addView(TextView(context).apply {
                text = description
                textSize = 13f
                setLineSpacing(dp(context, 2).toFloat(), 1f)
                setTextColor(secondaryText)
                setPadding(0, 0, 0, dp(context, 8))
            })
        }

        val sliderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val seekBar = SeekBar(context).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = clamped - min
            isEnabled = enabled
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginStart = dp(context, 8)
                marginEnd = dp(context, 8)
            }
        }

        fun stepButton(symbol: String, delta: Int): TextView = TextView(context).apply {
            text = symbol
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(primaryText)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(pillSurface)
                setStroke(1, OneUiComponents.hairlineColor(context))
            }
            isEnabled = enabled
            isClickable = enabled
            isFocusable = enabled
            layoutParams = LinearLayout.LayoutParams(dp(context, 34), dp(context, 34))
            if (enabled) {
                setOnClickListener {
                    UiTapHaptics.tick(this)
                    val next = (min + seekBar.progress + delta).coerceIn(min, max)
                    seekBar.progress = next - min
                    valueView.text = formatValue(next)
                    onValueChanged(next)
                }
            }
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (updatingSilently) return
                val value = (min + progress).coerceIn(min, max)
                valueView.text = formatValue(value)
                if (fromUser && enabled) {
                    onValueChanged(value)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        sliderRow.addView(stepButton("\u2212", -stepDelta))
        sliderRow.addView(seekBar)
        sliderRow.addView(stepButton("+", stepDelta))
        container.addView(sliderRow)

        if (!enabled && !disabledNote.isNullOrBlank()) {
            container.addView(TextView(context).apply {
                text = disabledNote
                textSize = 13f
                setTextColor(secondaryText)
                setPadding(0, dp(context, 8), 0, 0)
            })
        }

        return SliderControlHandle(
            container = container,
            seekBar = seekBar,
            valueView = valueView,
            setValueSilently = { target ->
                val bounded = target.coerceIn(min, max)
                updatingSilently = true
                seekBar.progress = bounded - min
                valueView.text = formatValue(bounded)
                updatingSilently = false
            },
        )
    }

    fun buildSliderControl(
        context: Context,
        label: String,
        valueText: String,
        min: Int,
        max: Int,
        current: Int,
        enabled: Boolean = true,
        description: String? = null,
        disabledNote: String? = null,
        stepDelta: Int = 5,
        formatValue: (Int) -> String = { "$it%" },
        onValueChanged: (Int) -> Unit,
    ): LinearLayout = buildSliderControlWithHandle(
        context = context,
        label = label,
        valueText = valueText,
        min = min,
        max = max,
        current = current,
        enabled = enabled,
        description = description,
        disabledNote = disabledNote,
        stepDelta = stepDelta,
        formatValue = formatValue,
        onValueChanged = onValueChanged,
    ).container

    /**
     * Full-width high-contrast TEST calibration bar for verifying frosted-glass bleed-through
     * and label legibility over dark, light, and vibrant saturated backgrounds.
     */
    fun buildSizeTestStrip(context: Context): LinearLayout {
        val container = LinearLayout(context).apply {
            tag = KeyboardSettingsActivity.TAG_SIZE_TEST_STRIP
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                topMargin = dp(context, 12)
                bottomMargin = dp(context, 12)
            }
        }

        // Top band: 8-step grayscale ramp (pure black to mid-light grey)
        val grayscaleColors = intArrayOf(
            0xFF000000.toInt(),
            0xFF1A1C20.toInt(),
            0xFF33373E.toInt(),
            0xFF4D535D.toInt(),
            0xFF666E7A.toInt(),
            0xFF808996.toInt(),
            0xFF9AA3B0.toInt(),
            0xFFB4BDC9.toInt(),
        )
        val grayBand = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 34))
        }
        grayscaleColors.forEach { color ->
            grayBand.addView(View(context).apply {
                setBackgroundColor(color)
                layoutParams = LinearLayout.LayoutParams(0, LP_MATCH, 1f)
            })
        }
        container.addView(grayBand)

        // Middle band: 7 full-saturation vibrant color bars edge-to-edge across 100% width
        val vibrantColors = intArrayOf(
            0xFFFFFFFF.toInt(), // White
            0xFFFFEA00.toInt(), // Yellow
            0xFF00E5FF.toInt(), // Cyan
            0xFF00E676.toInt(), // Green
            0xFFFF00FF.toInt(), // Magenta
            0xFFFF1744.toInt(), // Red
            0xFF2979FF.toInt(), // Blue
        )
        val colorBand = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 62))
        }
        vibrantColors.forEach { color ->
            colorBand.addView(View(context).apply {
                setBackgroundColor(color)
                layoutParams = LinearLayout.LayoutParams(0, LP_MATCH, 1f)
            })
        }
        container.addView(colorBand)

        // Bottom band: bold TEST label + crisp high-contrast sample lines in bright white & secondary grey
        val textBand = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0E1015.toInt())
            setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 14))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
        }
        textBand.addView(TextView(context).apply {
            text = "TEST"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
            setTextColor(Color.WHITE)
        })
        textBand.addView(TextView(context).apply {
            text = "The quick brown fox jumps over 1234567890"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, dp(context, 4), 0, 0)
        })
        textBand.addView(TextView(context).apply {
            text = "Preview key labels, frosted glass bleed-through, and edge contrast."
            textSize = 13f
            setTextColor(0xFFAEB6C4.toInt())
            setPadding(0, dp(context, 2), 0, 0)
        })
        container.addView(textBand)

        return container
    }

    fun buildPillButton(
        context: Context,
        label: String,
        primary: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): TextView {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val pillSurface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        return TextView(context).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (primary) Color.WHITE else primaryText)
            background = OneUiComponents.roundedBg(
                fillColor = if (primary) accent else pillSurface,
                radiusPx = dp(context, 20).toFloat(),
                strokeWidthPx = if (primary) 0 else 1,
                strokeColor = OneUiComponents.hairlineColor(context),
            )
            setPadding(dp(context, 18), dp(context, 10), dp(context, 18), dp(context, 10))
            alpha = if (enabled) 1f else 0.45f
            isEnabled = enabled
            isClickable = enabled
            isFocusable = enabled
            if (enabled) {
                setOnClickListener {
                    UiTapHaptics.tick(this)
                    onClick()
                }
            }
        }
    }

    /**
     * Compact sticky bottom Test Keyboard bar pinned directly above the IME inset via
     * [BaseSettingsActivity.setOneUiScreenContent]'s `bottomBar` parameter.
     */
    fun buildStickyTestKeyboardBar(context: Context): LinearLayout {
        val canvasColor = ContextCompat.getColor(context, R.color.oneui_canvas)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)

        val bar = LinearLayout(context).apply {
            tag = KeyboardSettingsActivity.TAG_STICKY_TEST_BAR
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasColor)
        }
        bar.addView(OneUiComponents.hairlineDivider(context, insetStartDp = 0, insetEndDp = 0))

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 20), dp(context, 10), dp(context, 16), dp(context, 10))
        }

        val input = EditText(context).apply {
            tag = KeyboardSettingsActivity.TAG_STICKY_TEST_INPUT
            hint = "Tap here to test keyboard\u2026"
            textSize = 15f
            isSingleLine = true
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = OneUiComponents.flatUnderlineBg(context)
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 12)
            }
        }

        var imeVisible = false
        lateinit var togglePill: TextView
        togglePill = buildPillButton(context, "Show", primary = false) {
            val imm = context.getSystemService(InputMethodManager::class.java)
            if (imeVisible) {
                runCatching { imm?.hideSoftInputFromWindow(input.windowToken, 0) }
                input.clearFocus()
                imeVisible = false
                togglePill.text = "Show"
            } else {
                input.requestFocus()
                runCatching { imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
                imeVisible = true
                togglePill.text = "Hide"
            }
        }.apply {
            minWidth = dp(context, 72)
        }

        input.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                imeVisible = true
                togglePill.text = "Hide"
            }
        }

        // Keep Show/Hide pill label synchronized with real IME inset visibility
        ViewCompat.setOnApplyWindowInsetsListener(row) { _, insets ->
            val visible = insets.isVisible(WindowInsetsCompat.Type.ime())
            imeVisible = visible
            togglePill.text = if (visible) "Hide" else "Show"
            insets
        }

        row.addView(input)
        row.addView(togglePill)
        bar.addView(row)
        return bar
    }

    fun showAddTextShortcutDialog(
        context: Context,
        onAdd: (word: String, shortcut: String?) -> Unit,
    ): AlertDialog {
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        val dangerColor = ContextCompat.getColor(context, R.color.oneui_danger_red)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 24), dp(context, 12), dp(context, 24), dp(context, 8))
        }

        val wordInput = EditText(context).apply {
            hint = "Word or phrase"
            textSize = 15f
            isSingleLine = true
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = OneUiComponents.flatUnderlineBg(context)
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 12)
            }
        }

        val shortcutInput = EditText(context).apply {
            hint = "Shortcut (optional, e.g. omw)"
            textSize = 15f
            isSingleLine = true
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = OneUiComponents.flatUnderlineBg(context)
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 10))
        }

        val errorText = TextView(context).apply {
            text = "Enter a word or phrase."
            textSize = 12f
            setTextColor(dangerColor)
            visibility = View.GONE
            setPadding(0, dp(context, 8), 0, 0)
        }

        container.addView(wordInput)
        container.addView(shortcutInput)
        container.addView(errorText)

        val dialog = AlertDialog.Builder(context)
            .setTitle("Add text shortcut")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { btn ->
                val word = wordInput.text?.toString()?.trim().orEmpty()
                if (word.isEmpty()) {
                    errorText.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val shortcut = shortcutInput.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                UiTapHaptics.tick(btn)
                dialog.dismiss()
                onAdd(word, shortcut)
            }
        }
        dialog.show()
        dialog.window?.setDimAmount(0.6f)
        return dialog
    }

    fun showEngineStatusDialog(
        context: Context,
        status: KeyboardEngineStatus,
    ): AlertDialog {
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        val body = TextView(context).apply {
            text = KeyboardSettingsPolicy.formatEngineDiagnostics(status)
            textSize = 13f
            setLineSpacing(dp(context, 3).toFloat(), 1f)
            setTextColor(secondaryText)
            setPadding(dp(context, 24), dp(context, 12), dp(context, 24), dp(context, 12))
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle("Keyboard engine status")
            .setView(ScrollView(context).apply { addView(body) })
            .setPositiveButton("Close", null)
            .create()
        dialog.show()
        dialog.window?.setDimAmount(0.6f)
        return dialog
    }

    private fun buildTextColumn(
        context: Context,
        title: String,
        subtitle: String?,
    ): LinearLayout {
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                tag = "title"
                text = title
                textSize = 17f
                typeface = Typeface.DEFAULT
                setTextColor(primaryText)
            })
            if (!subtitle.isNullOrBlank()) {
                addView(TextView(context).apply {
                    tag = "subtitle"
                    text = subtitle
                    textSize = 14f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(dp(context, 2).toFloat(), 1f)
                    setTextColor(secondaryText)
                    setPadding(0, dp(context, 3), 0, 0)
                })
            }
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun dpFloat(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
}
