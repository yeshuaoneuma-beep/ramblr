// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardActionListener
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.emoji.EmojiVariantPreferences
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.personalization.PersonalizationHelper
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsSubtype.Companion.toSettingsSubtype
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.settings.findIndexOfDefaultSetting
import helium314.keyboard.latin.settings.isFloatingKeyboardEnabled
import helium314.keyboard.latin.settings.readDockedBottomOffsetDp
import helium314.keyboard.latin.settings.readOneHandBottomOffsetDp
import helium314.keyboard.latin.settings.readOneHandHeightScale
import helium314.keyboard.latin.settings.readOneHandWidthScale
import helium314.keyboard.latin.settings.readThumbBottomOffsetDp
import helium314.keyboard.latin.settings.readThumbHeightScale
import helium314.keyboard.latin.settings.resetFloatingGeometry as resetFloatingGeometryPrefs
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.settings.writeDockedBottomOffsetDp
import helium314.keyboard.latin.settings.writeOneHandBottomOffsetDp
import helium314.keyboard.latin.settings.writeOneHandHeightScale
import helium314.keyboard.latin.settings.writeOneHandWidthScale
import helium314.keyboard.latin.settings.writeSplitSpacerScale
import helium314.keyboard.latin.settings.writeThumbBottomOffsetDp
import helium314.keyboard.latin.settings.writeThumbHeightScale
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.FoldableUtils
import helium314.keyboard.latin.utils.LayoutType
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.SubtypeUtilsAdditional
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.ToolbarMode
import helium314.keyboard.latin.utils.clearCustomToolbarKeyCodes
import helium314.keyboard.latin.utils.defaultToolbarPref
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.utils.mainLayoutNameOrQwerty
import helium314.keyboard.latin.utils.MAX_MINIMAL_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import java.util.Locale

enum class PortraitKeyboardMode {
    STANDARD,
    ONE_HANDED,
    FLOATING,
}

enum class LandscapeKeyboardMode {
    STANDARD,
    SPLIT,
    FLOATING,
}

enum class AutoCorrectConfidenceTier(val prefValue: Float) {
    MODEST(0.08f),
    BALANCED(0.24f),
    AGGRESSIVE(0.50f);

    companion object {
        fun fromPrefValue(value: Float): AutoCorrectConfidenceTier = when {
            value < 0.16f -> MODEST
            value > 0.37f -> AGGRESSIVE
            else -> BALANCED
        }
    }
}

enum class EmojiSizeTier(val scale: Float, val label: String) {
    SMALL(0.85f, "Small"),
    DEFAULT(1.0f, "Default"),
    LARGE(1.20f, "Large"),
    XL(1.38f, "XL");

    companion object {
        fun fromScale(scale: Float): EmojiSizeTier = when {
            scale < 0.925f -> SMALL
            scale < 1.10f -> DEFAULT
            scale < 1.29f -> LARGE
            else -> XL
        }
    }
}

data class ClipboardClipItem(
    val id: Long,
    val timeStamp: Long,
    val isPinned: Boolean,
    val text: String?,
    val shortcut: String?,
    val hasImage: Boolean,
    val filename: String?,
    val mimeTypes: List<String>?,
)

data class BundledLayoutOption(
    val name: String,
    val displayName: String,
    val previewRows: List<String>,
)

/**
 * Clean Kotlin settings facade over HeliBoard's DeviceProtected SharedPreferences for `:app`.
 * Every mutator triggers [RhemaLatinIME.requestLiveReload].
 */
object KeyboardSettingsController {

    private const val MIN_SCALE = 0.80f
    private const val MAX_SCALE = 1.30f
    const val MIN_FLOATING_ALPHA_PERCENT = 0
    const val MAX_FLOATING_ALPHA_PERCENT = 100
    const val MIN_SIDE_PADDING_SCALE = 0.0f
    const val MAX_SIDE_PADDING_SCALE = 1.5f
    const val MIN_DOCKED_BOTTOM_OFFSET_DP = 0
    const val MAX_DOCKED_BOTTOM_OFFSET_DP = 80
    const val CLIPBOARD_RETENTION_KEEP_FOREVER = 0
    const val CLIPBOARD_RETENTION_1_HOUR = 60
    const val CLIPBOARD_RETENTION_24_HOURS = 1440
    const val CLIPBOARD_RETENTION_7_DAYS = 10080
    const val CUSTOM_THEME_SLOT_COUNT = CustomThemeSlotsCodec.MAX_SLOTS
    const val MIN_ONE_HAND_WIDTH_SCALE = 0.65f
    const val MAX_ONE_HAND_WIDTH_SCALE = 0.90f
    const val MIN_SPLIT_SPACER_SCALE = 0.40f
    const val MAX_SPLIT_SPACER_SCALE = 2.00f

    val MINIMAL_DEFAULT_TOOLBAR_KEYS: List<ToolbarKey> = listOf(
        ToolbarKey.AI_POLISH,
        ToolbarKey.CLIPBOARD,
        ToolbarKey.TRANSLATE,
        ToolbarKey.VOICE,
        ToolbarKey.MODES,
        ToolbarKey.BUBBLE,
    )

    private fun prefs(context: Context): SharedPreferences =
        DeviceProtectedUtils.getSharedPreferences(context)

    private fun ensureSubtypesInitialized(context: Context) {
        if (SubtypeSettings.getAllAvailableSubtypes().isEmpty()) {
            val appContext = context.applicationContext ?: context
            SubtypeLocaleUtils.init(appContext)
            SubtypeSettings.init(appContext)
        }
    }

    private fun isFoldedSafe(): Boolean =
        runCatching { FoldableUtils.isFolded }.getOrDefault(false)

    private fun isLandscape(context: Context): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun portraitWidthPx(context: Context): Int {
        val dm = context.resources.displayMetrics
        return minOf(dm.widthPixels, dm.heightPixels)
    }

    private fun landscapeWidthPx(context: Context): Int {
        val dm = context.resources.displayMetrics
        return maxOf(dm.widthPixels, dm.heightPixels)
    }

    // ---- Language (en-GB / en-US) ----

    fun getAvailableLanguageTags(): List<String> = listOf("en-US", "en-GB")

    fun getActiveLanguageTag(context: Context): String {
        ensureSubtypesInitialized(context)
        val tag = SubtypeSettings.getSelectedSubtype(prefs(context)).locale().toLanguageTag()
        return when {
            tag.equals("en-GB", ignoreCase = true) -> "en-GB"
            tag.equals("en-US", ignoreCase = true) -> "en-US"
            tag.isNotBlank() -> tag
            else -> "en-US"
        }
    }

    fun setActiveLanguageTag(context: Context, languageTag: String) {
        ensureSubtypesInitialized(context)
        val sharedPrefs = prefs(context)
        val targetLocale = if (
            languageTag.equals("en-GB", ignoreCase = true) ||
            languageTag.equals("en_GB", ignoreCase = true)
        ) {
            Locale.UK
        } else {
            Locale.US
        }

        val subtype = SubtypeSettings.getResourceSubtypesForLocale(targetLocale).firstOrNull()
            ?: SubtypeSettings.getAllAvailableSubtypes().firstOrNull {
                it.locale().language == targetLocale.language && it.locale().country == targetLocale.country
            }
            ?: SubtypeUtilsAdditional.createDefaultSubtype(targetLocale)

        if (!SubtypeSettings.isEnabled(subtype)) {
            SubtypeSettings.addEnabledSubtype(sharedPrefs, subtype)
        }
        SubtypeSettings.setSelectedSubtype(sharedPrefs, subtype)
        if (RichInputMethodManager.isInitialized()) {
            RichInputMethodManager.getInstance().onSubtypeChanged(subtype)
        }
        RhemaLatinIME.requestLiveReload()
    }

    // ---- Smart typing toggles ----

    fun isShowSuggestionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_SHOW_SUGGESTIONS, Defaults.PREF_SHOW_SUGGESTIONS)

    fun setShowSuggestionsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SHOW_SUGGESTIONS, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isAutoCorrectEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_AUTO_CORRECTION, Defaults.PREF_AUTO_CORRECTION)

    fun setAutoCorrectEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_AUTO_CORRECTION, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isMoreAutoCorrectEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_MORE_AUTO_CORRECTION, Defaults.PREF_MORE_AUTO_CORRECTION)

    fun setMoreAutoCorrectEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_MORE_AUTO_CORRECTION, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getAutoCorrectConfidenceTier(context: Context): AutoCorrectConfidenceTier {
        val raw = prefs(context).getFloat(Settings.PREF_AUTO_CORRECT_CONFIDENCE, Defaults.PREF_AUTO_CORRECT_CONFIDENCE)
        return AutoCorrectConfidenceTier.fromPrefValue(raw)
    }

    fun setAutoCorrectConfidenceTier(context: Context, tier: AutoCorrectConfidenceTier) {
        prefs(context).edit { putFloat(Settings.PREF_AUTO_CORRECT_CONFIDENCE, tier.prefValue) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isBackspaceRevertsAutocorrectEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_BACKSPACE_REVERTS_AUTOCORRECT,
            Defaults.PREF_BACKSPACE_REVERTS_AUTOCORRECT,
        )

    fun setBackspaceRevertsAutocorrectEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_BACKSPACE_REVERTS_AUTOCORRECT, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isNextWordPredictionEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_BIGRAM_PREDICTIONS, Defaults.PREF_BIGRAM_PREDICTIONS)

    fun setNextWordPredictionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_BIGRAM_PREDICTIONS, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isAutoCapEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_AUTO_CAP, Defaults.PREF_AUTO_CAP)

    fun setAutoCapEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_AUTO_CAP, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isDoubleSpacePeriodEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_KEY_USE_DOUBLE_SPACE_PERIOD,
            Defaults.PREF_KEY_USE_DOUBLE_SPACE_PERIOD,
        )

    fun setDoubleSpacePeriodEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_KEY_USE_DOUBLE_SPACE_PERIOD, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isPersonalizedPredictionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_KEY_USE_PERSONALIZED_DICTS,
            Defaults.PREF_KEY_USE_PERSONALIZED_DICTS,
        )

    fun setPersonalizedPredictionsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_KEY_USE_PERSONALIZED_DICTS, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isBlockOffensiveEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE,
            Defaults.PREF_BLOCK_POTENTIALLY_OFFENSIVE,
        )

    fun setBlockOffensiveEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isClipboardSuggestionsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_SUGGEST_CLIPBOARD_CONTENT,
            Defaults.PREF_SUGGEST_CLIPBOARD_CONTENT,
        )

    fun setClipboardSuggestionsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SUGGEST_CLIPBOARD_CONTENT, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isClipboardHistoryEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_ENABLE_CLIPBOARD_HISTORY,
            Defaults.PREF_ENABLE_CLIPBOARD_HISTORY,
        )

    fun setClipboardHistoryEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getClipboardClips(context: Context): List<ClipboardClipItem> =
        ClipboardDao.getInstance(context)?.getAll()?.map { it.toClipboardClipItem() } ?: emptyList()

    fun addManualClip(
        context: Context,
        content: String,
        shortcut: String? = null,
        pinned: Boolean = true,
    ): ClipboardClipItem? =
        ClipboardDao.getInstance(context)?.addManualClip(
            text = content,
            shortcut = shortcut,
            pinned = pinned,
        )?.toClipboardClipItem()

    fun updateClip(
        context: Context,
        id: Long,
        content: String,
        shortcut: String?,
    ): ClipboardClipItem? =
        ClipboardDao.getInstance(context)?.updateClip(
            id = id,
            text = content,
            shortcut = shortcut,
        )?.toClipboardClipItem()

    fun togglePinClip(context: Context, id: Long): Boolean {
        val dao = ClipboardDao.getInstance(context) ?: return false
        if (dao.get(id) == null) return false
        dao.togglePinned(id)
        return true
    }

    fun deleteClip(
        context: Context,
        id: Long,
        allowPinned: Boolean = true,
        deleteFileImmediately: Boolean = false,
    ): ClipboardClipItem? =
        ClipboardDao.getInstance(context)?.deleteClipById(
            id = id,
            allowPinned = allowPinned,
            deleteFileImmediately = deleteFileImmediately,
        )?.toClipboardClipItem()

    fun restoreDeletedClip(context: Context, clip: ClipboardClipItem): Boolean {
        val dao = ClipboardDao.getInstance(context) ?: return false
        return dao.restoreEntry(
            ClipboardHistoryEntry(
                id = clip.id,
                timeStamp = clip.timeStamp,
                isPinned = clip.isPinned,
                text = clip.text,
                filename = clip.filename,
                mimeTypes = clip.mimeTypes,
                shortcut = clip.shortcut,
            ),
        )
    }

    fun finalizeDeletedClipFile(context: Context, clip: ClipboardClipItem) {
        ClipboardDao.getInstance(context)?.deleteOrphanedClipFile(clip.filename)
    }

    fun isValidOptionalShortcut(raw: String?): Boolean =
        ClipboardDao.isValidOptionalShortcut(raw)

    private fun ClipboardHistoryEntry.toClipboardClipItem(): ClipboardClipItem =
        ClipboardClipItem(
            id = id,
            timeStamp = timeStamp,
            isPinned = isPinned,
            text = text,
            shortcut = shortcut,
            hasImage = filename != null,
            filename = filename,
            mimeTypes = mimeTypes,
        )

    fun isScreenshotAutoCaptureEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_SCREENSHOT_AUTO_CAPTURE,
            Defaults.PREF_SCREENSHOT_AUTO_CAPTURE,
        )

    fun setScreenshotAutoCaptureEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SCREENSHOT_AUTO_CAPTURE, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isAiIdleWritingCheckEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_AI_IDLE_WRITING_CHECK,
            Defaults.PREF_AI_IDLE_WRITING_CHECK,
        )

    fun setAiIdleWritingCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_AI_IDLE_WRITING_CHECK, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getScreenshotAccessState(context: Context): ScreenshotAccessState =
        ScreenshotPermissionHelper.getAccessState(context)

    fun isScreenshotAutoCaptureActive(context: Context): Boolean =
        isScreenshotAutoCaptureEnabled(context) && ScreenshotPermissionHelper.hasFullAccess(context)

    fun getClipboardRetentionMinutes(context: Context): Int {
        val raw = prefs(context).getInt(
            Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME,
            Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME,
        )
        return if (raw <= 0 || raw == 121) CLIPBOARD_RETENTION_KEEP_FOREVER else raw
    }

    fun setClipboardRetentionMinutes(context: Context, minutes: Int) {
        val normalized = when {
            minutes <= 0 || minutes == 121 -> CLIPBOARD_RETENTION_KEEP_FOREVER
            minutes == CLIPBOARD_RETENTION_1_HOUR -> CLIPBOARD_RETENTION_1_HOUR
            minutes == CLIPBOARD_RETENTION_24_HOURS -> CLIPBOARD_RETENTION_24_HOURS
            minutes == CLIPBOARD_RETENTION_7_DAYS -> CLIPBOARD_RETENTION_7_DAYS
            else -> minutes
        }
        prefs(context).edit { putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, normalized) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isSuggestEmojisEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_SUGGEST_EMOJIS, Defaults.PREF_SUGGEST_EMOJIS)

    fun setSuggestEmojisEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SUGGEST_EMOJIS, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isAutoSpacingEnabled(context: Context): Boolean =
        prefs(context).getBoolean(
            Settings.PREF_AUTOSPACE_AFTER_SUGGESTION,
            Defaults.PREF_AUTOSPACE_AFTER_SUGGESTION,
        )

    fun setAutoSpacingEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit {
            putBoolean(Settings.PREF_AUTOSPACE_AFTER_SUGGESTION, enabled)
            putBoolean(Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION, enabled)
        }
        RhemaLatinIME.requestLiveReload()
    }

    // ---- Toolbar & 7-icon customization ----

    fun isToolbarEnabled(context: Context): Boolean {
        val mode = runCatching { Settings.readToolbarMode(prefs(context)) }.getOrDefault(ToolbarMode.EXPANDABLE)
        return mode != ToolbarMode.SUGGESTION_STRIP && mode != ToolbarMode.HIDDEN
    }

    fun setToolbarEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit {
            putString(
                Settings.PREF_TOOLBAR_MODE,
                if (enabled) ToolbarMode.EXPANDABLE.name else ToolbarMode.SUGGESTION_STRIP.name,
            )
            putBoolean(Settings.PREF_AUTO_SHOW_TOOLBAR, enabled)
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun getToolbarKeys(context: Context): List<ToolbarKey> =
        getEnabledToolbarKeys(prefs(context)).filterNot { it == ToolbarKey.MORE_TOOLS }

    fun getAvailableToolbarKeys(): List<ToolbarKey> =
        ToolbarKey.entries.filterNot {
            it == ToolbarKey.CLOSE_HISTORY ||
                it == ToolbarKey.BACKGROUND_GATHERING ||
                it == ToolbarKey.MORE_TOOLS
        }

    fun setToolbarKeys(context: Context, keys: List<ToolbarKey>) {
        val allowed = getAvailableToolbarKeys().toSet()
        val enabled = keys.filter { it in allowed }.distinct().take(MAX_TOOLBAR_ICONS)
        val disabled = getAvailableToolbarKeys().filterNot { it in enabled }
        val serialized = (enabled.map { "${it.name}${Separators.KV}true" } +
            disabled.map { "${it.name}${Separators.KV}false" })
            .joinToString(Separators.ENTRY)
        prefs(context).edit { putString(Settings.PREF_TOOLBAR_KEYS, serialized) }
        val switcher = runCatching { KeyboardSwitcher.getInstance() }.getOrNull()
        if (switcher?.hasActiveSuggestionStrip() == true) {
            switcher.refreshToolbarKeysInPlace()
        } else {
            RhemaLatinIME.requestLiveReload()
        }
    }

    // ---- Themes, High-Contrast, Theme Park Custom Colors & Key Cap Style ----

    fun isHighContrastEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_HIGH_CONTRAST_ENABLED, Defaults.PREF_HIGH_CONTRAST_ENABLED)

    fun setHighContrastEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_HIGH_CONTRAST_ENABLED, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getHighContrastPalette(context: Context): HighContrastPalette =
        HighContrastPalette.fromKey(
            prefs(context).getString(Settings.PREF_HIGH_CONTRAST_PALETTE, Defaults.PREF_HIGH_CONTRAST_PALETTE)
        )

    fun setHighContrastPalette(context: Context, palette: HighContrastPalette) {
        prefs(context).edit { putString(Settings.PREF_HIGH_CONTRAST_PALETTE, palette.key) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getThemeMode(context: Context): OneUiThemeMode =
        OneUiThemeMode.fromKey(
            prefs(context).getString(Settings.PREF_ONEUI_THEME_MODE, Defaults.PREF_ONEUI_THEME_MODE)
        )

    fun setThemeMode(context: Context, mode: OneUiThemeMode) {
        val themeColorKey = when (mode) {
            OneUiThemeMode.DARK, OneUiThemeMode.SYSTEM -> KeyboardTheme.THEME_ONEUI_DARK
            OneUiThemeMode.SOLID_DARK -> KeyboardTheme.THEME_ONEUI_SOLID_DARK
            OneUiThemeMode.LIGHT -> KeyboardTheme.THEME_ONEUI_LIGHT
            OneUiThemeMode.SOLID_LIGHT -> KeyboardTheme.THEME_ONEUI_SOLID_LIGHT
            OneUiThemeMode.CUSTOM -> KeyboardTheme.THEME_ONEUI_CUSTOM
        }
        prefs(context).edit {
            putString(Settings.PREF_ONEUI_THEME_MODE, mode.key)
            putString(Settings.PREF_THEME_COLORS, themeColorKey)
            putString(Settings.PREF_THEME_COLORS_NIGHT, themeColorKey)
            putString(Settings.PREF_THEME_STYLE, KeyboardTheme.STYLE_ROUNDED)
            putString(Settings.PREF_ICON_STYLE, KeyboardTheme.STYLE_ROUNDED)
            putBoolean(Settings.PREF_THEME_DAY_NIGHT, false)
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun getCustomThemeColors(context: Context): CustomThemeColors {
        val sharedPrefs = prefs(context)
        val parsed = CustomThemeColors.fromJson(
            sharedPrefs.getString(Settings.PREF_CUSTOM_THEME_JSON, Defaults.PREF_CUSTOM_THEME_JSON)
        )
        return if (sharedPrefs.contains(Settings.PREF_KEY_FILL_ALPHA_PERCENT)) {
            parsed.copy(keyFillAlphaPercent = getKeyFillAlphaPercent(context)).normalized()
        } else {
            parsed.normalized()
        }
    }

    fun setCustomThemeColors(context: Context, colors: CustomThemeColors) {
        val normalized = colors.normalized()
        prefs(context).edit {
            putString(Settings.PREF_CUSTOM_THEME_JSON, normalized.toJson())
            putInt(Settings.PREF_KEY_FILL_ALPHA_PERCENT, normalized.keyFillAlphaPercent)
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun getKeyCapStyle(context: Context): OneUiKeyCapStyle =
        getCustomThemeColors(context).keyCapStyle

    fun setKeyCapStyle(context: Context, style: OneUiKeyCapStyle) {
        val updated = getCustomThemeColors(context).copy(keyCapStyle = style).normalized()
        prefs(context).edit {
            putString(Settings.PREF_CUSTOM_THEME_JSON, updated.toJson())
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun getKeyFillAlphaPercent(context: Context): Int =
        prefs(context).getInt(Settings.PREF_KEY_FILL_ALPHA_PERCENT, Defaults.PREF_KEY_FILL_ALPHA_PERCENT)
            .coerceIn(CustomThemeColors.MIN_ALPHA_PERCENT, CustomThemeColors.MAX_ALPHA_PERCENT)

    fun setKeyFillAlphaPercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(CustomThemeColors.MIN_ALPHA_PERCENT, CustomThemeColors.MAX_ALPHA_PERCENT)
        val sharedPrefs = prefs(context)
        val currentCustom = CustomThemeColors.fromJson(
            sharedPrefs.getString(Settings.PREF_CUSTOM_THEME_JSON, Defaults.PREF_CUSTOM_THEME_JSON)
        )
        val updatedCustom = currentCustom.copy(keyFillAlphaPercent = clamped).normalized()
        sharedPrefs.edit {
            putInt(Settings.PREF_KEY_FILL_ALPHA_PERCENT, clamped)
            putString(Settings.PREF_CUSTOM_THEME_JSON, updatedCustom.toJson())
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun getFloatingAlphaPercent(context: Context): Int =
        prefs(context).getInt(Settings.PREF_FLOATING_ALPHA_PERCENT, Defaults.PREF_FLOATING_ALPHA_PERCENT)
            .coerceIn(MIN_FLOATING_ALPHA_PERCENT, MAX_FLOATING_ALPHA_PERCENT)

    fun setFloatingAlphaPercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(MIN_FLOATING_ALPHA_PERCENT, MAX_FLOATING_ALPHA_PERCENT)
        prefs(context).edit { putInt(Settings.PREF_FLOATING_ALPHA_PERCENT, clamped) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getTransparencyStyle(context: Context): KeyboardTransparencyStyle =
        KeyboardTransparencyStyle.fromKey(
            prefs(context).getString(Settings.PREF_TRANSPARENCY_STYLE, Defaults.PREF_TRANSPARENCY_STYLE),
        )

    fun setTransparencyStyle(context: Context, style: KeyboardTransparencyStyle) {
        prefs(context).edit { putString(Settings.PREF_TRANSPARENCY_STYLE, style.key) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isAutoBalanceContrastEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_AUTO_BALANCE_CONTRAST, Defaults.PREF_AUTO_BALANCE_CONTRAST)

    fun setAutoBalanceContrastEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_AUTO_BALANCE_CONTRAST, enabled) }
    }

    fun getCustomThemeSlots(context: Context): List<CustomThemeSlot?> =
        CustomThemeSlotsCodec.fromJson(
            prefs(context).getString(Settings.PREF_CUSTOM_THEME_SLOTS_JSON, Defaults.PREF_CUSTOM_THEME_SLOTS_JSON),
        )

    fun getActiveCustomThemeSlot(context: Context): Int {
        val raw = prefs(context).getInt(Settings.PREF_ACTIVE_CUSTOM_THEME_SLOT, Defaults.PREF_ACTIVE_CUSTOM_THEME_SLOT)
        return if (raw in 0 until CUSTOM_THEME_SLOT_COUNT) raw else -1
    }

    fun saveCustomThemeSlot(
        context: Context,
        slotIndex: Int,
        colors: CustomThemeColors,
        name: String? = null,
    ): Boolean {
        if (slotIndex !in 0 until CUSTOM_THEME_SLOT_COUNT) return false
        val slots = getCustomThemeSlots(context).toMutableList()
        val resolvedName = name?.trim()?.takeIf { it.isNotEmpty() } ?: "Slot ${slotIndex + 1}"
        slots[slotIndex] = CustomThemeSlot(
            index = slotIndex,
            name = resolvedName,
            colors = colors.normalized(),
        )
        prefs(context).edit {
            putString(Settings.PREF_CUSTOM_THEME_SLOTS_JSON, CustomThemeSlotsCodec.toJson(slots))
            putInt(Settings.PREF_ACTIVE_CUSTOM_THEME_SLOT, slotIndex)
        }
        return true
    }

    fun loadCustomThemeSlot(context: Context, slotIndex: Int): CustomThemeSlot? {
        if (slotIndex !in 0 until CUSTOM_THEME_SLOT_COUNT) return null
        val slot = getCustomThemeSlots(context).getOrNull(slotIndex) ?: return null
        setCustomThemeColors(context, slot.colors)
        setThemeMode(context, OneUiThemeMode.CUSTOM)
        prefs(context).edit { putInt(Settings.PREF_ACTIVE_CUSTOM_THEME_SLOT, slotIndex) }
        RhemaLatinIME.requestLiveReload()
        return slot
    }

    fun clearCustomThemeSlot(context: Context, slotIndex: Int): Boolean {
        if (slotIndex !in 0 until CUSTOM_THEME_SLOT_COUNT) return false
        val slots = getCustomThemeSlots(context).toMutableList()
        slots[slotIndex] = null
        val activeSlot = getActiveCustomThemeSlot(context)
        prefs(context).edit {
            putString(Settings.PREF_CUSTOM_THEME_SLOTS_JSON, CustomThemeSlotsCodec.toJson(slots))
            if (activeSlot == slotIndex) {
                putInt(Settings.PREF_ACTIVE_CUSTOM_THEME_SLOT, -1)
            }
        }
        return true
    }

    fun isKeyPressAccentGlowEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_KEY_PRESS_ACCENT_GLOW, Defaults.PREF_KEY_PRESS_ACCENT_GLOW)

    fun setKeyPressAccentGlowEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_KEY_PRESS_ACCENT_GLOW, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    // ---- Portrait & Landscape layout modes ----

    fun getPortraitMode(context: Context): PortraitKeyboardMode {
        val sharedPrefs = prefs(context)
        val folded = isFoldedSafe()
        val floatingActive = if (!isLandscape(context)) {
            isFloatingKeyboardEnabled(context)
        } else {
            sharedPrefs.getBoolean(Settings.PREF_FLOATING_ENABLED_PREFIX + portraitWidthPx(context), false)
        }
        if (floatingActive) return PortraitKeyboardMode.FLOATING
        val split = Settings.readSplitKeyboardEnabled(sharedPrefs, false, folded)
        if (Settings.readOneHandedModeEnabled(sharedPrefs, false, split, folded)) {
            return PortraitKeyboardMode.ONE_HANDED
        }
        return PortraitKeyboardMode.STANDARD
    }

    fun setPortraitMode(context: Context, mode: PortraitKeyboardMode) {
        val sharedPrefs = prefs(context)
        val folded = isFoldedSafe()
        val oneHandedNoSplitKey = createPrefKeyForBooleanSettings(
            Settings.PREF_ONE_HANDED_MODE_PREFIX,
            findIndexOfDefaultSetting(false, false, folded),
            3,
        )
        val oneHandedSplitKey = createPrefKeyForBooleanSettings(
            Settings.PREF_ONE_HANDED_MODE_PREFIX,
            findIndexOfDefaultSetting(false, true, folded),
            3,
        )
        val portraitSplitKey = if (folded) Settings.PREF_ENABLE_SPLIT_KEYBOARD_FOLDED else Settings.PREF_ENABLE_SPLIT_KEYBOARD
        val portraitFloatingKey = if (!isLandscape(context)) {
            Settings.PREF_FLOATING_ENABLED_PREFIX + context.resources.displayMetrics.widthPixels
        } else {
            Settings.PREF_FLOATING_ENABLED_PREFIX + portraitWidthPx(context)
        }
        val portraitFullFloatKey = if (!isLandscape(context)) {
            Settings.PREF_FULL_FLOAT_ENABLED_PREFIX + context.resources.displayMetrics.widthPixels
        } else {
            Settings.PREF_FULL_FLOAT_ENABLED_PREFIX + portraitWidthPx(context)
        }

        if (!isLandscape(context)) {
            setFloatingKeyboardEnabled(context, mode == PortraitKeyboardMode.FLOATING)
        }
        sharedPrefs.edit {
            putBoolean(portraitFloatingKey, mode == PortraitKeyboardMode.FLOATING)
            putBoolean(portraitFullFloatKey, false)
            putBoolean(portraitSplitKey, false)
            putBoolean(oneHandedNoSplitKey, mode == PortraitKeyboardMode.ONE_HANDED)
            putBoolean(oneHandedSplitKey, false)
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun getLandscapeMode(context: Context): LandscapeKeyboardMode {
        val sharedPrefs = prefs(context)
        val folded = isFoldedSafe()
        val floatingActive = if (isLandscape(context)) {
            isFloatingKeyboardEnabled(context)
        } else {
            sharedPrefs.getBoolean(Settings.PREF_FLOATING_ENABLED_PREFIX + landscapeWidthPx(context), false)
        }
        if (floatingActive) return LandscapeKeyboardMode.FLOATING
        if (Settings.readSplitKeyboardEnabled(sharedPrefs, true, folded)) {
            return LandscapeKeyboardMode.SPLIT
        }
        return LandscapeKeyboardMode.STANDARD
    }

    fun setLandscapeMode(context: Context, mode: LandscapeKeyboardMode) {
        val sharedPrefs = prefs(context)
        val folded = isFoldedSafe()
        val landscapeSplitKey = if (folded) {
            Settings.PREF_ENABLE_SPLIT_KEYBOARD_FOLDED_LANDSCAPE
        } else {
            Settings.PREF_ENABLE_SPLIT_KEYBOARD_LANDSCAPE
        }
        val landscapeFloatingKey = if (isLandscape(context)) {
            Settings.PREF_FLOATING_ENABLED_PREFIX + context.resources.displayMetrics.widthPixels
        } else {
            Settings.PREF_FLOATING_ENABLED_PREFIX + landscapeWidthPx(context)
        }
        val landscapeFullFloatKey = if (isLandscape(context)) {
            Settings.PREF_FULL_FLOAT_ENABLED_PREFIX + context.resources.displayMetrics.widthPixels
        } else {
            Settings.PREF_FULL_FLOAT_ENABLED_PREFIX + landscapeWidthPx(context)
        }
        val oneHandedNoSplitKey = createPrefKeyForBooleanSettings(
            Settings.PREF_ONE_HANDED_MODE_PREFIX,
            findIndexOfDefaultSetting(true, false, folded),
            3,
        )
        val oneHandedSplitKey = createPrefKeyForBooleanSettings(
            Settings.PREF_ONE_HANDED_MODE_PREFIX,
            findIndexOfDefaultSetting(true, true, folded),
            3,
        )

        if (isLandscape(context)) {
            setFloatingKeyboardEnabled(context, mode == LandscapeKeyboardMode.FLOATING)
        }
        sharedPrefs.edit {
            putBoolean(landscapeFloatingKey, mode == LandscapeKeyboardMode.FLOATING)
            putBoolean(landscapeFullFloatKey, false)
            putBoolean(landscapeSplitKey, mode == LandscapeKeyboardMode.SPLIT)
            putBoolean(oneHandedNoSplitKey, false)
            putBoolean(oneHandedSplitKey, false)
        }
        RhemaLatinIME.requestLiveReload()
    }

    // ---- Layout & Keys ----

    fun isNumberRowEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_SHOW_NUMBER_ROW, Defaults.PREF_SHOW_NUMBER_ROW)

    fun setNumberRowEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SHOW_NUMBER_ROW, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isKeyBordersEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_THEME_KEY_BORDERS, Defaults.PREF_THEME_KEY_BORDERS)

    fun setKeyBordersEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_THEME_KEY_BORDERS, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isKeyHintsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_SHOW_HINTS, Defaults.PREF_SHOW_HINTS)

    fun setKeyHintsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SHOW_HINTS, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    // ---- Modular Minimalist Chrome & Key Access ----

    fun isDualRowTopBarEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_DUAL_ROW_TOP_BAR, Defaults.PREF_DUAL_ROW_TOP_BAR)

    fun setDualRowTopBarEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_DUAL_ROW_TOP_BAR, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isMinimalHairlineDrawerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_MINIMAL_HAIRLINE_DRAWER, Defaults.PREF_MINIMAL_HAIRLINE_DRAWER)

    fun setMinimalHairlineDrawerEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_MINIMAL_HAIRLINE_DRAWER, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isSpacebarBrandLabelEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_SPACEBAR_BRAND_LABEL, Defaults.PREF_SPACEBAR_BRAND_LABEL)

    fun setSpacebarBrandLabelEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SPACEBAR_BRAND_LABEL, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isCommaMicLongPressEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_COMMA_MIC_LONG_PRESS, Defaults.PREF_COMMA_MIC_LONG_PRESS)

    fun setCommaMicLongPressEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_COMMA_MIC_LONG_PRESS, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isDedicatedEmojiKeyEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_DEDICATED_EMOJI_KEY, Defaults.PREF_SHOW_EMOJI_KEY)

    fun setDedicatedEmojiKeyEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_DEDICATED_EMOJI_KEY, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isEmojiOnEnterKeyEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_EMOJI_ON_ENTER_KEY, Defaults.PREF_EMOJI_ON_ENTER_KEY)

    fun setEmojiOnEnterKeyEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_EMOJI_ON_ENTER_KEY, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isThumbSplitEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_THUMB_SPLIT_ENABLED, Defaults.PREF_THUMB_SPLIT_ENABLED)

    fun setThumbSplitEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_THUMB_SPLIT_ENABLED, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isMinimalChromePresetActive(context: Context): Boolean =
        isDualRowTopBarEnabled(context) &&
            isMinimalHairlineDrawerEnabled(context) &&
            isSpacebarBrandLabelEnabled(context)

    fun applyChromeStylePreset(context: Context, minimal: Boolean) {
        val sharedPrefs = prefs(context)
        val savedToolbarRaw = sharedPrefs.getString(Settings.PREF_TOOLBAR_KEYS, null)
        val isUntouchedToolbar = savedToolbarRaw == null || savedToolbarRaw == defaultToolbarPref
        sharedPrefs.edit {
            putBoolean(Settings.PREF_DUAL_ROW_TOP_BAR, minimal)
            putBoolean(Settings.PREF_MINIMAL_HAIRLINE_DRAWER, minimal)
            putBoolean(Settings.PREF_SPACEBAR_BRAND_LABEL, minimal)
        }
        if (minimal && isUntouchedToolbar) {
            setToolbarKeys(context, MINIMAL_DEFAULT_TOOLBAR_KEYS.take(MAX_MINIMAL_TOOLBAR_ICONS))
        } else {
            RhemaLatinIME.requestLiveReload()
        }
    }

    // ---- Per-Mode Independent Resize Geometry ----

    fun getOneHandHeightScale(context: Context, landscape: Boolean = isLandscape(context)): Float =
        readOneHandHeightScale(context, landscape)

    fun setOneHandHeightScale(context: Context, scale: Float, landscape: Boolean = isLandscape(context)) {
        writeOneHandHeightScale(context, scale, landscape)
        RhemaLatinIME.requestLiveReload()
    }

    fun getOneHandWidthScale(context: Context, landscape: Boolean = isLandscape(context)): Float =
        readOneHandWidthScale(context, landscape)

    fun setOneHandWidthScale(context: Context, scale: Float, landscape: Boolean = isLandscape(context)) {
        writeOneHandWidthScale(context, scale, landscape)
        RhemaLatinIME.requestLiveReload()
    }

    fun getOneHandBottomOffsetDp(context: Context, landscape: Boolean = isLandscape(context)): Int =
        readOneHandBottomOffsetDp(context, landscape)

    fun setOneHandBottomOffsetDp(context: Context, offsetDp: Int, landscape: Boolean = isLandscape(context)) {
        writeOneHandBottomOffsetDp(context, offsetDp, landscape)
        RhemaLatinIME.requestLiveReload()
    }

    fun getThumbHeightScale(context: Context, landscape: Boolean = isLandscape(context)): Float =
        readThumbHeightScale(context, landscape)

    fun setThumbHeightScale(context: Context, scale: Float, landscape: Boolean = isLandscape(context)) {
        writeThumbHeightScale(context, scale, landscape)
        RhemaLatinIME.requestLiveReload()
    }

    fun getThumbBottomOffsetDp(context: Context, landscape: Boolean = isLandscape(context)): Int =
        readThumbBottomOffsetDp(context, landscape)

    fun setThumbBottomOffsetDp(context: Context, offsetDp: Int, landscape: Boolean = isLandscape(context)) {
        writeThumbBottomOffsetDp(context, offsetDp, landscape)
        RhemaLatinIME.requestLiveReload()
    }

    fun getSplitSpacerScale(context: Context, landscape: Boolean = isLandscape(context)): Float =
        Settings.readSplitSpacerScale(prefs(context), landscape, isFoldedSafe())
            .coerceIn(MIN_SPLIT_SPACER_SCALE, MAX_SPLIT_SPACER_SCALE)

    fun setSplitSpacerScale(context: Context, scale: Float, landscape: Boolean = isLandscape(context)) {
        writeSplitSpacerScale(context, scale, landscape, isFoldedSafe())
        RhemaLatinIME.requestLiveReload()
    }

    // ---- Bundled Main Layouts ----

    fun getBundledMainLayouts(context: Context): List<BundledLayoutOption> {
        val bundledNames = runCatching {
            context.assets.list("layouts/main").orEmpty()
                .map { it.substringBeforeLast('.') }
                .toSet()
        }.getOrElse { emptySet() }

        val candidates = listOf(
            BundledLayoutOption("qwerty", "QWERTY", listOf("QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM")),
            BundledLayoutOption("qwertz", "QWERTZ", listOf("QWERTZUIOP", "ASDFGHJKL", "YXCVBNM")),
            BundledLayoutOption("azerty", "AZERTY", listOf("AZERTYUIOP", "QSDFGHJKLM", "WXCVBN")),
            BundledLayoutOption("dvorak", "Dvorak", listOf("',.PYFGCRL", "AOEUIDHTNS", ";QJKXBMWVZ")),
            BundledLayoutOption("colemak", "Colemak", listOf("QWFPGJLUY;", "ARSTDHNEIO", "ZXCVBKM")),
            BundledLayoutOption("colemak_dh", "Colemak-DH", listOf("QWFPBJLUY;", "ARSTGMNEIO", "ZXCDVKH")),
            BundledLayoutOption("workman", "Workman", listOf("QDRWBJFUP;", "ASHTGYNEOI", "ZXMCVKL")),
            BundledLayoutOption("pcqwerty", "PC QWERTY", listOf("1234567890", "QWERTYUIOP", "ASDFGHJKL")),
        )
        return if (bundledNames.isEmpty()) {
            candidates.take(1)
        } else {
            candidates.filter { it.name in bundledNames }
        }
    }

    fun getActiveMainLayoutName(context: Context): String {
        ensureSubtypesInitialized(context)
        return SubtypeSettings.getSelectedSubtype(prefs(context)).mainLayoutNameOrQwerty()
    }

    fun setActiveMainLayoutName(context: Context, layoutName: String): Boolean {
        val validLayouts = getBundledMainLayouts(context)
        if (validLayouts.none { it.name == layoutName }) return false
        ensureSubtypesInitialized(context)
        val sharedPrefs = prefs(context)
        val currentSubtype = SubtypeSettings.getSelectedSubtype(sharedPrefs)
        val fromSettings = currentSubtype.toSettingsSubtype()
        val toSettings = fromSettings.withLayout(LayoutType.MAIN, layoutName)
        if (fromSettings == toSettings) return true

        val targetSubtype = if (toSettings.isSameAsDefault()) {
            SubtypeSettings.getResourceSubtypesForLocale(toSettings.locale)
                .firstOrNull { it.mainLayoutNameOrQwerty() == layoutName }
                ?: toSettings.toAdditionalSubtype()
        } else {
            toSettings.toAdditionalSubtype()
        }

        SubtypeUtilsAdditional.changeAdditionalSubtype(fromSettings, toSettings, context)
        if (!SubtypeSettings.isEnabled(targetSubtype)) {
            SubtypeSettings.addEnabledSubtype(sharedPrefs, targetSubtype)
        }
        SubtypeSettings.setSelectedSubtype(sharedPrefs, targetSubtype)
        if (RichInputMethodManager.isInitialized()) {
            RichInputMethodManager.getInstance().refreshSubtypeCaches()
            RichInputMethodManager.getInstance().onSubtypeChanged(targetSubtype)
        }
        val switcher = runCatching { KeyboardSwitcher.getInstance() }.getOrNull()
        if (switcher?.mainKeyboardView != null) {
            switcher.reloadMainKeyboard()
        } else {
            RhemaLatinIME.requestLiveReload()
        }
        return true
    }

    // ---- Size, Fonts & Feedback ----

    fun getKeyboardHeightScale(context: Context, landscape: Boolean = isLandscape(context)): Float =
        Settings.readHeightScale(prefs(context), landscape, isFoldedSafe())
            .coerceIn(MIN_SCALE, MAX_SCALE)

    fun setKeyboardHeightScale(
        context: Context,
        scale: Float,
        landscape: Boolean = isLandscape(context),
    ) {
        val clamped = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val index = findIndexOfDefaultSetting(landscape, isFoldedSafe())
        val key = createPrefKeyForBooleanSettings(Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX, index, 2)
        prefs(context).edit { putFloat(key, clamped) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getSidePaddingScale(context: Context, landscape: Boolean = isLandscape(context)): Float {
        val sharedPrefs = prefs(context)
        val folded = isFoldedSafe()
        val split = Settings.readSplitKeyboardEnabled(sharedPrefs, landscape, folded)
        return Settings.readSidePaddingScale(sharedPrefs, landscape, split, folded)
            .coerceIn(MIN_SIDE_PADDING_SCALE, MAX_SIDE_PADDING_SCALE)
    }

    fun setSidePaddingScale(
        context: Context,
        scale: Float,
        landscape: Boolean = isLandscape(context),
    ) {
        val clamped = scale.coerceIn(MIN_SIDE_PADDING_SCALE, MAX_SIDE_PADDING_SCALE)
        val sharedPrefs = prefs(context)
        val folded = isFoldedSafe()
        val split = Settings.readSplitKeyboardEnabled(sharedPrefs, landscape, folded)
        val index = findIndexOfDefaultSetting(landscape, split, folded)
        val key = createPrefKeyForBooleanSettings(Settings.PREF_SIDE_PADDING_SCALE_PREFIX, index, 3)
        sharedPrefs.edit { putFloat(key, clamped) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getDockedBottomOffsetDp(
        context: Context,
        landscape: Boolean = isLandscape(context),
    ): Int = readDockedBottomOffsetDp(context, landscape)

    fun setDockedBottomOffsetDp(
        context: Context,
        offsetDp: Int,
        landscape: Boolean = isLandscape(context),
    ) {
        writeDockedBottomOffsetDp(context, offsetDp.coerceIn(MIN_DOCKED_BOTTOM_OFFSET_DP, MAX_DOCKED_BOTTOM_OFFSET_DP), landscape)
        RhemaLatinIME.requestLiveReload()
    }

    fun resetFloatingGeometry(context: Context) {
        resetFloatingGeometryPrefs(context)
        RhemaLatinIME.requestLiveReload()
    }

    fun getFontSizeScale(context: Context): Float =
        prefs(context).getFloat(Settings.PREF_FONT_SCALE, Defaults.PREF_FONT_SCALE)
            .coerceIn(MIN_SCALE, MAX_SCALE)

    fun setFontSizeScale(context: Context, scale: Float) {
        val clamped = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        prefs(context).edit { putFloat(Settings.PREF_FONT_SCALE, clamped) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getEmojiSizeTier(context: Context): EmojiSizeTier {
        val raw = prefs(context).getFloat(Settings.PREF_EMOJI_FONT_SCALE, Defaults.PREF_EMOJI_FONT_SCALE)
        return EmojiSizeTier.fromScale(raw)
    }

    fun setEmojiSizeTier(context: Context, tier: EmojiSizeTier) {
        prefs(context).edit { putFloat(Settings.PREF_EMOJI_FONT_SCALE, tier.scale) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getTouchAndHoldDelayMs(context: Context): Int =
        prefs(context).getInt(Settings.PREF_KEY_LONGPRESS_TIMEOUT, Defaults.PREF_KEY_LONGPRESS_TIMEOUT)

    fun setTouchAndHoldDelayMs(context: Context, delayMs: Int) {
        val normalized = when {
            delayMs <= 250 -> 200
            delayMs <= 400 -> 300
            else -> 500
        }
        prefs(context).edit { putInt(Settings.PREF_KEY_LONGPRESS_TIMEOUT, normalized) }
        RhemaLatinIME.requestLiveReload()
    }

    fun getKeyVibrationLevel(context: Context): KeyVibrationLevel =
        Settings.readVibrationLevel(prefs(context))

    fun setKeyVibrationLevel(context: Context, level: KeyVibrationLevel) {
        prefs(context).edit {
            putString(Settings.PREF_VIBRATION_LEVEL, level.key)
            putBoolean(Settings.PREF_VIBRATE_ON, level != KeyVibrationLevel.OFF)
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun isVibrationEnabled(context: Context): Boolean =
        getKeyVibrationLevel(context) != KeyVibrationLevel.OFF

    fun setVibrationEnabled(context: Context, enabled: Boolean) {
        setKeyVibrationLevel(context, KeyVibrationLevel.fromLegacyBoolean(enabled))
    }

    fun isSoundEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Settings.PREF_SOUND_ON, Defaults.PREF_SOUND_ON)

    fun setSoundEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(Settings.PREF_SOUND_ON, enabled) }
        RhemaLatinIME.requestLiveReload()
    }

    fun isSpacebarCursorControlEnabled(context: Context): Boolean =
        Settings.readHorizontalSpaceSwipe(prefs(context)) == KeyboardActionListener.SwipeAction.MOVE_CURSOR

    fun setSpacebarCursorControlEnabled(context: Context, enabled: Boolean) {
        val swipeAction = if (enabled) {
            KeyboardActionListener.SwipeAction.MOVE_CURSOR
        } else {
            KeyboardActionListener.SwipeAction.NONE
        }
        prefs(context).edit {
            putString(Settings.PREF_SPACE_HORIZONTAL_SWIPE, swipeAction.name)
            putBoolean(Settings.PREF_GESTURE_INPUT, false)
        }
        RhemaLatinIME.requestLiveReload()
    }

    // ---- Reset & Erase ----

    fun resetKeyboardSettings(context: Context) {
        val sharedPrefs = prefs(context)
        sharedPrefs.edit { clear() }
        EmojiVariantPreferences.clear(context)
        Settings.clearCachedBackgroundImages()
        clearCustomToolbarKeyCodes()
        KeyboardPrefsMigration.applyK2Defaults(context)
        if (SubtypeSettings.getAllAvailableSubtypes().isNotEmpty()) {
            SubtypeSettings.reloadEnabledSubtypes(context)
        }
        RhemaLatinIME.requestLiveReload()
    }

    fun erasePersonalizedPredictions(context: Context) {
        PersonalizationHelper.removeAllUserHistoryDictionaries(context)
        RhemaLatinIME.clearPersonalizedHistoryIfActive()
        RhemaLatinIME.requestLiveReload()
    }
}
