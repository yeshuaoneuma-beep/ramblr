// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.DictionaryInfoUtils
import helium314.keyboard.latin.utils.ToolbarMode
import helium314.keyboard.latin.utils.defaultToolbarPref

/**
 * Idempotent preference migration upgrading K1/K2 installs to K2.4C One UI defaults while
 * preserving K2.1 suggestions/autocorrect policies and subsequent user edits.
 */
object KeyboardPrefsMigration {
    const val CURRENT_MIGRATION_VERSION = 6

    fun migrateIfNeeded(context: Context) {
        DictionaryInfoUtils.refreshExtractedBundledDictsIfNeeded(context)
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val currentVersion = prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0)
        if (currentVersion >= CURRENT_MIGRATION_VERSION) {
            return
        }
        when (currentVersion) {
            2 -> {
                migrateV2ToV3(context)
                migrateV3ToV4(context)
                migrateV4ToV5(context)
                migrateV5ToV6(context)
            }
            3 -> {
                migrateV3ToV4(context)
                migrateV4ToV5(context)
                migrateV5ToV6(context)
            }
            4 -> {
                migrateV4ToV5(context)
                migrateV5ToV6(context)
            }
            5 -> migrateV5ToV6(context)
            else -> applyK2Defaults(context)
        }
    }

    private fun migrateV2ToV3(context: Context) {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit {
            putBoolean(Settings.PREF_SHOW_HINTS, Defaults.PREF_SHOW_HINTS)
            putString(Settings.PREF_TOOLBAR_KEYS, defaultToolbarPref)
            putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 3)
        }
    }

    private fun migrateV3ToV4(context: Context) {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val legacyFloatingSizeKeys = prefs.all.keys.filter {
            it.startsWith(Settings.PREF_FLOATING_WIDTH_PREFIX) ||
                it.startsWith(Settings.PREF_FLOATING_HEIGHT_PREFIX)
        }
        prefs.edit {
            legacyFloatingSizeKeys.forEach { remove(it) }
            putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 4)
        }
    }

    private fun migrateV4ToV5(context: Context) {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val staleOneHandedScaleKeys = prefs.all.keys.filter {
            it.startsWith(Settings.PREF_ONE_HANDED_SCALE_PREFIX)
        }
        prefs.edit {
            staleOneHandedScaleKeys.forEach { remove(it) }
            putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 5)
        }
    }

    private fun migrateV5ToV6(context: Context) {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val currentRetention = prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 10)
        prefs.edit {
            if (!prefs.contains(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME) || currentRetention == 10) {
                putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME)
            }
            putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, CURRENT_MIGRATION_VERSION)
        }
    }

    fun applyK2Defaults(context: Context) {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val staleOneHandedScaleKeys = prefs.all.keys.filter {
            it.startsWith(Settings.PREF_ONE_HANDED_SCALE_PREFIX)
        }
        prefs.edit {
            staleOneHandedScaleKeys.forEach { remove(it) }
            putString(Settings.PREF_THEME_STYLE, KeyboardTheme.STYLE_ROUNDED)
            putString(Settings.PREF_ICON_STYLE, KeyboardTheme.STYLE_ROUNDED)
            putBoolean(Settings.PREF_THEME_KEY_BORDERS, true)
            putBoolean(Settings.PREF_THEME_DAY_NIGHT, false)
            putString(Settings.PREF_THEME_COLORS, KeyboardTheme.THEME_ONEUI_DARK)
            putString(Settings.PREF_THEME_COLORS_NIGHT, KeyboardTheme.THEME_ONEUI_DARK)
            putString(Settings.PREF_ONEUI_THEME_MODE, OneUiThemeMode.DARK.key)
            putBoolean(Settings.PREF_HIGH_CONTRAST_ENABLED, false)
            putString(Settings.PREF_HIGH_CONTRAST_PALETTE, HighContrastPalette.BLACK_ON_YELLOW.key)
            putInt(Settings.PREF_KEY_FILL_ALPHA_PERCENT, 100)
            putInt(Settings.PREF_FLOATING_ALPHA_PERCENT, Defaults.PREF_FLOATING_ALPHA_PERCENT)
            putBoolean(Settings.PREF_SHOW_NUMBER_ROW, true)
            putBoolean(Settings.PREF_SHOW_HINTS, Defaults.PREF_SHOW_HINTS)
            putString(Settings.PREF_TOOLBAR_MODE, ToolbarMode.EXPANDABLE.name)
            putBoolean(Settings.PREF_AUTO_SHOW_TOOLBAR, true)
            putBoolean(Settings.PREF_AUTO_HIDE_TOOLBAR, true)
            putString(Settings.PREF_TOOLBAR_KEYS, defaultToolbarPref)

            // Preserve K2.1 suggestions & autocorrect policy and non-vanishing clipboard retention.
            putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME)
            putBoolean(Settings.PREF_SHOW_SUGGESTIONS, true)
            putBoolean(Settings.PREF_AUTO_CORRECTION, true)
            putBoolean(Settings.PREF_MORE_AUTO_CORRECTION, Defaults.PREF_MORE_AUTO_CORRECTION)
            putBoolean(Settings.PREF_BIGRAM_PREDICTIONS, true)

            putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, CURRENT_MIGRATION_VERSION)
        }
    }
}
