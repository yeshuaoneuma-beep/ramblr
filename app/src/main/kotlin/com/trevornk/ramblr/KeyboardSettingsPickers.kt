package com.trevornk.ramblr

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.provider.UserDictionary
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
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
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.yeshua.rhemacadence.keyboard.CustomThemeColors
import com.yeshua.rhemacadence.keyboard.HighContrastPalette
import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.KeyboardSettingsController
import com.yeshua.rhemacadence.keyboard.LandscapeKeyboardMode
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import com.yeshua.rhemacadence.keyboard.OneUiKeyCapStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardPalettes
import com.yeshua.rhemacadence.keyboard.OneUiPaletteSpec
import com.yeshua.rhemacadence.keyboard.OneUiThemeMode
import com.yeshua.rhemacadence.keyboard.PortraitKeyboardMode
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME
import helium314.keyboard.latin.utils.ToolbarKey
import java.util.Locale

/**
 * Pure policy, label formatting, and diagnostic helpers for [KeyboardSettingsActivity].
 */
object KeyboardSettingsPolicy {
    const val HIGH_CONTRAST_THEME_DISABLED_SUBTITLE =
        "Turn off High contrast keyboard to select a theme."

    fun isThemeSelectionEnabled(highContrastEnabled: Boolean): Boolean = !highContrastEnabled

    fun themeRowSubtitle(highContrastEnabled: Boolean, themeMode: OneUiThemeMode): String =
        if (highContrastEnabled) HIGH_CONTRAST_THEME_DISABLED_SUBTITLE
        else themeModeLabel(themeMode)

    fun themeModeLabel(mode: OneUiThemeMode): String = when (mode) {
        OneUiThemeMode.DARK -> "One UI Dark"
        OneUiThemeMode.SOLID_DARK -> "Solid dark (AMOLED)"
        OneUiThemeMode.LIGHT -> "One UI Light"
        OneUiThemeMode.SOLID_LIGHT -> "Solid light"
        OneUiThemeMode.SYSTEM -> "Match system"
        OneUiThemeMode.CUSTOM -> "Custom (Theme Park)"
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
 * Modular programmatic One UI 9 view builders, preview cards, and dialogs for [KeyboardSettingsActivity].
 */
object KeyboardSettingsPickers {

    private const val LP_MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private const val LP_WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    private val PRESET_COLORS = intArrayOf(
        0xFF000000.toInt(), 0xFF121316.toInt(), 0xFF1E2026.toInt(), 0xFF2B2E36.toInt(), 0xFF4B5563.toInt(), 0xFF9CA3AF.toInt(),
        0xFFFFFFFF.toInt(), 0xFFF5F6F8.toInt(), 0xFFE6E8EC.toInt(), 0xFFD8DCE4.toInt(), 0xFF2563EB.toInt(), 0xFF0A24F4.toInt(),
        0xFF0284C7.toInt(), 0xFF059669.toInt(), 0xFFF7E34D.toInt(), 0xFFE6A832.toInt(), 0xFFDC2626.toInt(), 0xFF7C3AED.toInt(),
    )

    fun createSwitchCompat(
        context: Context,
        checked: Boolean,
        clickable: Boolean = false,
    ): SwitchCompat {
        val accent = ContextCompat.getColor(context, R.color.oneui_accent_cobalt)
        val uncheckedThumb = ContextCompat.getColor(context, R.color.oneui_card_surface)
        val uncheckedTrack = ContextCompat.getColor(context, R.color.oneui_indicator_ring)
        val checkedTrack = ColorUtils.setAlphaComponent(accent, 0x66)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked),
        )
        return SwitchCompat(context).apply {
            isChecked = checked
            isClickable = clickable
            isFocusable = clickable
            thumbTintList = ColorStateList(states, intArrayOf(accent, uncheckedThumb))
            trackTintList = ColorStateList(states, intArrayOf(checkedTrack, uncheckedTrack))
        }
    }

    fun switchRow(
        context: Context,
        title: String,
        subtitle: String,
        checked: Boolean,
        switchTag: String? = null,
        onToggle: (Boolean) -> Unit,
    ): Pair<LinearLayout, SwitchCompat> {
        val toggle = createSwitchCompat(context, checked = checked, clickable = false).apply {
            if (switchTag != null) tag = switchTag
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), dp(context, 16), dp(context, 24), dp(context, 16))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
        }
        val textCol = buildTextColumn(context, title, subtitle).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 16)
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
        rowTag: String? = null,
        switchTag: String? = null,
        onRowClick: () -> Unit,
        onToggle: (Boolean) -> Unit,
    ): Pair<LinearLayout, SwitchCompat> {
        val row = LinearLayout(context).apply {
            if (rowTag != null) tag = rowTag
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(context, 16), 0)
        }

        val textCol = buildTextColumn(context, title, subtitle).apply {
            setPadding(dp(context, 24), dp(context, 16), dp(context, 16), dp(context, 16))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
            setOnClickListener {
                UiTapHaptics.tick(this)
                onRowClick()
            }
        }

        val verticalDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(context, 28)).apply {
                marginEnd = dp(context, 12)
            }
            setBackgroundColor(OneUiComponents.hairlineColor(context))
        }

        val toggle = createSwitchCompat(context, checked = checked, clickable = true).apply {
            if (switchTag != null) tag = switchTag
            setPadding(dp(context, 4), dp(context, 12), dp(context, 4), dp(context, 12))
            setOnClickListener {
                UiTapHaptics.tick(this)
                onToggle(isChecked)
            }
        }

        row.addView(textCol)
        row.addView(verticalDivider)
        row.addView(toggle)
        return row to toggle
    }

    fun selectableRow(
        context: Context,
        title: String,
        subtitle: String? = null,
        selected: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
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
        val textCol = buildTextColumn(context, title, subtitle).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 12)
            }
        }
        textCol.findViewWithTag<TextView>("title")?.apply {
            setTextColor(if (selected) accent else primaryText)
            typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
        val dot = OneUiComponents.selectionDot(context, selected)
        row.addView(textCol)
        row.addView(dot)
        return row
    }

    fun checkmarkBadge(context: Context, visible: Boolean): FrameLayout {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_check)
            setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            layoutParams = FrameLayout.LayoutParams(dp(context, 14), dp(context, 14), Gravity.CENTER)
        }
        return FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            }
            visibility = if (visible) View.VISIBLE else View.GONE
            addView(icon)
        }
    }

    fun buildHighContrastTile(
        context: Context,
        palette: HighContrastPalette,
        spec: OneUiPaletteSpec,
        selected: Boolean,
        onClick: () -> Unit,
    ): FrameLayout {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val surface = ContextCompat.getColor(context, R.color.oneui_card_surface)
        val neutralBorder = ContextCompat.getColor(context, R.color.oneui_card_border)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)

        val card = FrameLayout(context).apply {
            background = OneUiComponents.roundedBg(
                fillColor = surface,
                radiusPx = dp(context, 18).toFloat(),
                strokeWidthPx = dp(context, if (selected) 2 else 1).coerceAtLeast(1),
                strokeColor = if (selected) accent else neutralBorder,
            )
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
                strokeColor = OneUiComponents.hairlineColor(context),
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

        val label = TextView(context).apply {
            text = KeyboardSettingsPolicy.highContrastPaletteLabel(palette)
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (selected) accent else primaryText)
        }

        column.addView(miniCanvas)
        column.addView(label)
        card.addView(column)

        val badge = checkmarkBadge(context, visible = selected).apply {
            layoutParams = FrameLayout.LayoutParams(dp(context, 22), dp(context, 22), Gravity.TOP or Gravity.END)
        }
        card.addView(badge)
        return card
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
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        gravity = Gravity.CENTER
        setTextColor(textColor)
        background = OneUiComponents.roundedBg(
            fillColor = fill,
            radiusPx = dp(context, 7).toFloat(),
            strokeWidthPx = if (border != null && borderWidthDp > 0f) dpFloat(context, borderWidthDp) else 0,
            strokeColor = border ?: Color.TRANSPARENT,
        )
        layoutParams = LinearLayout.LayoutParams(0, dp(context, 38), 1f).apply {
            marginEnd = endMarginPx
        }
    }

    fun buildThemePreviewCard(
        context: Context,
        spec: OneUiPaletteSpec,
        hasBorders: Boolean,
    ): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = OneUiComponents.roundedBg(
                fillColor = spec.canvasBackground,
                radiusPx = dp(context, 18).toFloat(),
                strokeWidthPx = dp(context, 1).coerceAtLeast(1),
                strokeColor = ContextCompat.getColor(context, R.color.oneui_card_border),
            )
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(context, 16)
                marginEnd = dp(context, 16)
                bottomMargin = dp(context, 12)
            }
        }

        val strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            background = OneUiComponents.roundedBg(
                fillColor = spec.stripBackground,
                radiusPx = dp(context, 16).toFloat(),
            )
        }
        repeat(6) { idx ->
            val dot = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(spec.toolbarBadge)
                }
                layoutParams = LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)).apply {
                    if (idx < 5) marginEnd = dp(context, 8)
                }
            }
            val inner = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(spec.toolbarIcon)
                }
                layoutParams = FrameLayout.LayoutParams(dp(context, 8), dp(context, 8), Gravity.CENTER)
            }
            dot.addView(inner)
            strip.addView(dot)
        }
        card.addView(strip)

        val keysBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10))
        }

        val numRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { bottomMargin = dp(context, 6) }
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
                    endMarginPx = if (idx < 4) dp(context, 5) else 0,
                ),
            )
        }
        keysBody.addView(numRow)

        val alphaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { bottomMargin = dp(context, 6) }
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
                    endMarginPx = if (idx < 4) dp(context, 5) else 0,
                ),
            )
        }
        keysBody.addView(alphaRow)

        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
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
                weight = 1f,
                endMarginPx = dp(context, 5),
            ),
        )
        bottomRow.addView(
            buildStyledPreviewKey(
                context = context,
                label = "English",
                fill = spec.spacebarFill,
                textColor = spec.spacebarText,
                border = spec.spacebarBorder,
                borderWidthDp = spec.keyBorderWidthDp,
                spec = spec,
                hasBorders = hasBorders,
                weight = 2.6f,
                endMarginPx = dp(context, 5),
                isAlwaysVisibleCard = true,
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
                weight = 1.2f,
                endMarginPx = 0,
                isAlwaysVisibleCard = true,
            ),
        )
        keysBody.addView(bottomRow)
        card.addView(keysBody)
        return card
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
    ): TextView = TextView(context).apply {
        text = label
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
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
    ): Drawable {
        val style = if (spec.isHighContrast) OneUiKeyCapStyle.DEFAULT else spec.keyCapStyle
        val radius = dp(
            context,
            when (style) {
                OneUiKeyCapStyle.PILL_FILLED, OneUiKeyCapStyle.PILL_OUTLINE -> 18
                else -> 8
            },
        ).toFloat()
        val alphaPercent = if (spec.isHighContrast) 100 else spec.keyFillAlphaPercent.coerceIn(
            CustomThemeColors.MIN_ALPHA_PERCENT,
            CustomThemeColors.MAX_ALPHA_PERCENT,
        )
        val effectivePercent = if (style == OneUiKeyCapStyle.GLASS) minOf(alphaPercent, 82) else alphaPercent
        val alphaFill = if (effectivePercent >= 100) fill else {
            ColorUtils.setAlphaComponent(fill, ((Color.alpha(fill) * effectivePercent) / 100f).toInt().coerceIn(0, 255))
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
                val top = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(alphaFill)
                    if (effectiveBorder != null && borderWidthDp > 0f) {
                        setStroke(dpFloat(context, borderWidthDp), effectiveBorder)
                    }
                }
                LayerDrawable(arrayOf(lip, top)).apply {
                    setLayerInset(1, 0, 0, 0, dpFloat(context, 1.5f))
                }
            }
            OneUiKeyCapStyle.GLASS -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(alphaFill)
                setStroke(dp(context, 1).coerceAtLeast(1), ColorUtils.setAlphaComponent(effectiveBorder ?: Color.WHITE, 72))
            }
            OneUiKeyCapStyle.BOTTOM_BORDER -> {
                val bar = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(effectiveBorder ?: spec.accent)
                }
                val face = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(alphaFill)
                }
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
                    !spec.isHighContrast && !hasBorders && style == OneUiKeyCapStyle.DEFAULT && !isAlwaysVisibleCard
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(if (borderlessDefault) Color.TRANSPARENT else alphaFill)
                    if (!borderlessDefault && effectiveBorder != null && borderWidthDp > 0f) {
                        setStroke(dpFloat(context, borderWidthDp), effectiveBorder)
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
                radiusPx = dp(context, 24).toFloat(),
                strokeWidthPx = 1,
                strokeColor = ContextCompat.getColor(context, R.color.oneui_card_border),
            )
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(context, 16)
                marginEnd = dp(context, 16)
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
                typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) Color.WHITE else primaryText)
                setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
                if (selected) {
                    background = OneUiComponents.roundedBg(accent, dp(context, 20).toFloat())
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

    fun buildKeyCapStyleChip(
        context: Context,
        style: OneUiKeyCapStyle,
        spec: OneUiPaletteSpec,
        selected: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val surface = ContextCompat.getColor(context, R.color.oneui_card_surface)
        val border = ContextCompat.getColor(context, R.color.oneui_card_border)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)

        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = OneUiComponents.roundedBg(
                fillColor = surface,
                radiusPx = dp(context, 16).toFloat(),
                strokeWidthPx = dp(context, if (selected) 2 else 1).coerceAtLeast(1),
                strokeColor = if (selected) accent else border,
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
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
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
            )
            layoutParams = LinearLayout.LayoutParams(dp(context, 34), dp(context, 30)).apply {
                marginEnd = dp(context, 10)
            }
        }

        val title = TextView(context).apply {
            text = KeyboardSettingsPolicy.keyCapStyleLabel(style)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (selected) accent else primaryText)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        }

        chip.addView(sampleKey)
        chip.addView(title)
        if (selected) {
            chip.addView(checkmarkBadge(context, visible = true).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 20), dp(context, 20))
            })
        }
        return chip
    }

    fun buildColorSwatchRow(
        context: Context,
        label: String,
        @ColorInt colorInt: Int,
        onClick: () -> Unit,
    ): LinearLayout {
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

        val textCol = buildTextColumn(context, label, KeyboardSettingsPolicy.formatHexColor(colorInt)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(context, 16)
            }
        }
        val swatch = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorInt)
                setStroke(dp(context, 1).coerceAtLeast(1), OneUiComponents.hairlineColor(context))
            }
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28))
        }
        row.addView(textCol)
        row.addView(swatch)
        return row
    }

    fun showColorSwatchDialog(
        context: Context,
        title: String,
        @ColorInt initialColor: Int,
        onApply: (Int) -> Unit,
    ): AlertDialog {
        var selectedColor = initialColor or 0xFF000000.toInt()
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        val dangerColor = ContextCompat.getColor(context, R.color.oneui_danger_red)
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 8))
        }

        val previewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 12)
            }
        }
        val previewCircle = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 34), dp(context, 34)).apply {
                marginEnd = dp(context, 12)
            }
        }
        val hexInput = EditText(context).apply {
            setText(KeyboardSettingsPolicy.formatHexColor(selectedColor))
            hint = "#RRGGBB"
            textSize = 15f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = OneUiComponents.flatUnderlineBg(context)
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        }
        previewRow.addView(previewCircle)
        previewRow.addView(hexInput)
        root.addView(previewRow)

        val errorView = TextView(context).apply {
            text = "Enter a valid 6-digit hex color (e.g. #2563EB)"
            textSize = 12f
            setTextColor(dangerColor)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(context, 8))
        }
        root.addView(errorView)

        fun updatePreview(color: Int) {
            previewCircle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp(context, 1).coerceAtLeast(1), OneUiComponents.hairlineColor(context))
            }
        }
        updatePreview(selectedColor)

        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        var idx = 0
        while (idx < PRESET_COLORS.size) {
            val swatchRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                    bottomMargin = dp(context, 10)
                }
            }
            for (col in 0 until 6) {
                if (idx < PRESET_COLORS.size) {
                    val preset = PRESET_COLORS[idx]
                    val dotHolder = FrameLayout(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(context, 40), 1f)
                        isClickable = true
                        isFocusable = true
                    }
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(preset)
                            setStroke(
                                dp(context, if (preset == selectedColor) 2 else 1).coerceAtLeast(1),
                                if (preset == selectedColor) accent else OneUiComponents.hairlineColor(context),
                            )
                        }
                        layoutParams = FrameLayout.LayoutParams(dp(context, 30), dp(context, 30), Gravity.CENTER)
                    }
                    dotHolder.addView(dot)
                    dotHolder.setOnClickListener {
                        UiTapHaptics.tick(dotHolder)
                        selectedColor = preset
                        hexInput.setText(KeyboardSettingsPolicy.formatHexColor(preset))
                        hexInput.setSelection(hexInput.text.length)
                        errorView.visibility = View.GONE
                        updatePreview(preset)
                    }
                    swatchRow.addView(dotHolder)
                    idx++
                }
            }
            grid.addView(swatchRow)
        }
        root.addView(grid)

        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val parsed = KeyboardSettingsPolicy.parseHexColor(s?.toString().orEmpty())
                if (parsed != null) {
                    selectedColor = parsed
                    updatePreview(parsed)
                    errorView.visibility = View.GONE
                }
            }
        })

        val dialog = AlertDialog.Builder(context)
            .setTitle(title)
            .setView(ScrollView(context).apply { addView(root) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { btn ->
                val parsed = KeyboardSettingsPolicy.parseHexColor(hexInput.text?.toString().orEmpty())
                if (parsed == null) {
                    errorView.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                UiTapHaptics.tick(btn)
                dialog.dismiss()
                onApply(parsed)
            }
        }
        dialog.show()
        dialog.window?.setDimAmount(0.6f)
        return dialog
    }

    fun buildSliderControl(
        context: Context,
        label: String,
        valueText: String,
        min: Int,
        max: Int,
        current: Int,
        enabled: Boolean = true,
        disabledNote: String? = null,
        stepDelta: Int = 5,
        formatValue: (Int) -> String = { "$it%" },
        onValueChanged: (Int) -> Unit,
    ): LinearLayout {
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        val pillSurface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val clamped = current.coerceIn(min, max)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 24), dp(context, 16), dp(context, 24), dp(context, 16))
            alpha = if (enabled) 1f else 0.45f
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 8)
            }
        }
        headerRow.addView(TextView(context).apply {
            tag = "title"
            text = label
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        })
        val valueView = TextView(context).apply {
            text = valueText
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(accent)
        }
        headerRow.addView(valueView)
        container.addView(headerRow)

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
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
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
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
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

    fun buildLiveKeyboardPreviewCard(context: Context): LinearLayout {
        val surface = ContextCompat.getColor(context, R.color.oneui_card_surface)
        val border = ContextCompat.getColor(context, R.color.oneui_card_border)
        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = OneUiComponents.roundedBg(
                fillColor = surface,
                radiusPx = dp(context, 24).toFloat(),
                strokeWidthPx = dp(context, 1).coerceAtLeast(1),
                strokeColor = border,
            )
            setPadding(dp(context, 20), dp(context, 16), dp(context, 20), dp(context, 16))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(context, 16)
                marginEnd = dp(context, 16)
                bottomMargin = dp(context, 12)
            }
        }

        val input = EditText(context).apply {
            hint = "Tap here to test keyboard\u2026"
            textSize = 15f
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = OneUiComponents.flatUnderlineBg(context)
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                bottomMargin = dp(context, 12)
            }
        }

        val showButton = buildPillButton(context, "Show keyboard", primary = true) {
            input.requestFocus()
            runCatching {
                val imm = context.getSystemService(InputMethodManager::class.java)
                imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply {
                gravity = Gravity.END
            }
        }

        card.addView(input)
        card.addView(showButton)
        return card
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
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
