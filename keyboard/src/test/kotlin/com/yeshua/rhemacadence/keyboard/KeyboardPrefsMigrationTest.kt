// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.settings.findIndexOfDefaultSetting
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.ToolbarMode
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardPrefsMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    @After
    fun tearDown() {
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun `K1 to K2 migration applies One UI Dark defaults and preserves K2_1 autocorrect policy`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit()
            .putString(Settings.PREF_THEME_STYLE, KeyboardTheme.STYLE_MATERIAL)
            .putString(Settings.PREF_THEME_COLORS, KeyboardTheme.THEME_LIGHT)
            .putBoolean(Settings.PREF_THEME_KEY_BORDERS, false)
            .putBoolean(Settings.PREF_SHOW_NUMBER_ROW, false)
            .putBoolean(Settings.PREF_AUTO_SHOW_TOOLBAR, false)
            .commit()

        KeyboardPrefsMigration.migrateIfNeeded(context)

        assertEquals(
            KeyboardPrefsMigration.CURRENT_MIGRATION_VERSION,
            prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0),
        )
        assertEquals(KeyboardTheme.STYLE_ROUNDED, prefs.getString(Settings.PREF_THEME_STYLE, null))
        assertTrue(prefs.getBoolean(Settings.PREF_THEME_KEY_BORDERS, false))
        assertFalse(prefs.getBoolean(Settings.PREF_THEME_DAY_NIGHT, true))
        assertEquals(KeyboardTheme.THEME_ONEUI_DARK, prefs.getString(Settings.PREF_THEME_COLORS, null))
        assertEquals(OneUiThemeMode.DARK.key, prefs.getString(Settings.PREF_ONEUI_THEME_MODE, null))
        assertFalse(prefs.getBoolean(Settings.PREF_HIGH_CONTRAST_ENABLED, true))
        assertTrue(prefs.getBoolean(Settings.PREF_SHOW_NUMBER_ROW, false))
        assertFalse(Defaults.PREF_SHOW_HINTS)
        assertFalse(prefs.getBoolean(Settings.PREF_SHOW_HINTS, true))
        assertEquals(ToolbarMode.EXPANDABLE.name, prefs.getString(Settings.PREF_TOOLBAR_MODE, null))
        assertTrue(prefs.getBoolean(Settings.PREF_AUTO_SHOW_TOOLBAR, false))
        assertTrue(prefs.getBoolean(Settings.PREF_AUTO_HIDE_TOOLBAR, false))
        assertTrue(Defaults.PREF_MORE_AUTO_CORRECTION)
        assertTrue(prefs.getBoolean(Settings.PREF_MORE_AUTO_CORRECTION, false))
        assertTrue(prefs.getBoolean(Settings.PREF_SHOW_SUGGESTIONS, false))
        assertTrue(prefs.getBoolean(Settings.PREF_AUTO_CORRECTION, false))
        assertTrue(prefs.getBoolean(Settings.PREF_BIGRAM_PREDICTIONS, false))

        val toolbarKeys = getEnabledToolbarKeys(prefs)
        assertEquals(listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE), toolbarKeys)
    }

    @Test
    fun `incremental v2 to v3 migration turns off corner hints and updates toolbar without clobbering user prefs`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit()
            .putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 2)
            .putString(Settings.PREF_ONEUI_THEME_MODE, OneUiThemeMode.SOLID_LIGHT.key)
            .putBoolean(Settings.PREF_SHOW_HINTS, true)
            .putBoolean(Settings.PREF_SHOW_SUGGESTIONS, false)
            .putBoolean(Settings.PREF_AUTO_CORRECTION, false)
            .putBoolean(Settings.PREF_SHOW_NUMBER_ROW, false)
            .putString(Settings.PREF_TOOLBAR_KEYS, "EMOJI,true;CLIPBOARD,true;ONE_HANDED,true;VOICE,true;SETTINGS,true;MORE_TOOLS,true")
            .commit()

        KeyboardPrefsMigration.migrateIfNeeded(context)

        assertEquals(KeyboardPrefsMigration.CURRENT_MIGRATION_VERSION, prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0))
        assertEquals(6, prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0))
        assertFalse(prefs.getBoolean(Settings.PREF_SHOW_HINTS, true))
        assertEquals(listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE), getEnabledToolbarKeys(prefs))

        // User preferences must remain untouched.
        assertEquals(OneUiThemeMode.SOLID_LIGHT, KeyboardSettingsController.getThemeMode(context))
        assertFalse(KeyboardSettingsController.isShowSuggestionsEnabled(context))
        assertFalse(KeyboardSettingsController.isAutoCorrectEnabled(context))
        assertFalse(KeyboardSettingsController.isNumberRowEnabled(context))
    }

    @Test
    fun `incremental v3 to v4 migration clears legacy floating geometry without clobbering user prefs`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit()
            .putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 3)
            .putString(Settings.PREF_ONEUI_THEME_MODE, OneUiThemeMode.DARK.key)
            .putFloat("floating_width_portrait", 0.99f)
            .putFloat("floating_height_landscape", 0.99f)
            .putBoolean(Settings.PREF_SHOW_NUMBER_ROW, false)
            .putInt(Settings.PREF_FLOATING_ALPHA_PERCENT, 85)
            .commit()

        KeyboardPrefsMigration.migrateIfNeeded(context)

        assertEquals(6, prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0))
        assertFalse(prefs.contains("floating_width_portrait"))
        assertFalse(prefs.contains("floating_height_landscape"))
        assertEquals(OneUiThemeMode.DARK, KeyboardSettingsController.getThemeMode(context))
        assertFalse(KeyboardSettingsController.isNumberRowEnabled(context))
        assertEquals(85, prefs.getInt(Settings.PREF_FLOATING_ALPHA_PERCENT, 100))
    }

    @Test
    fun `incremental v4 to v5 migration strips stale one_handed_mode_scale keys without clobbering user prefs`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit()
            .putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 4)
            .putFloat("one_handed_mode_scale_false_false_false", 1.85f)
            .putFloat("one_handed_mode_scale_true_false_false", 1.60f)
            .putString(Settings.PREF_ONEUI_THEME_MODE, OneUiThemeMode.LIGHT.key)
            .putInt(Settings.PREF_FLOATING_ALPHA_PERCENT, 70)
            .commit()

        KeyboardPrefsMigration.migrateIfNeeded(context)

        assertEquals(6, prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0))
        assertFalse(prefs.contains("one_handed_mode_scale_false_false_false"))
        assertFalse(prefs.contains("one_handed_mode_scale_true_false_false"))
        assertEquals(OneUiThemeMode.LIGHT, KeyboardSettingsController.getThemeMode(context))
        assertEquals(70, prefs.getInt(Settings.PREF_FLOATING_ALPHA_PERCENT, 100))
    }

    @Test
    fun `incremental v5 to v6 migration upgrades legacy 10-minute clipboard retention to 0 while preserving custom retention`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit()
            .putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 5)
            .putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 10)
            .commit()

        KeyboardPrefsMigration.migrateIfNeeded(context)

        assertEquals(6, prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0))
        assertEquals(0, prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, -1))

        // Custom retention (e.g. 60 min) must NOT be clobbered
        prefs.edit()
            .putInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 5)
            .putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 60)
            .commit()

        KeyboardPrefsMigration.migrateIfNeeded(context)

        assertEquals(6, prefs.getInt(Settings.PREF_RHEMA_KB_MIGRATION_VERSION, 0))
        assertEquals(60, prefs.getInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, -1))
    }

    @Test
    fun `migration is idempotent and preserves subsequent user edits`() {
        KeyboardPrefsMigration.migrateIfNeeded(context)

        KeyboardSettingsController.setThemeMode(context, OneUiThemeMode.SOLID_LIGHT)
        KeyboardSettingsController.setNumberRowEnabled(context, false)
        KeyboardSettingsController.setKeyBordersEnabled(context, false)
        KeyboardSettingsController.setHighContrastPalette(context, HighContrastPalette.WHITE_ON_BLUE)
        KeyboardSettingsController.setHighContrastEnabled(context, true)
        KeyboardSettingsController.setKeyFillAlphaPercent(context, 70)
        KeyboardSettingsController.setSpacebarCursorControlEnabled(context, false)

        KeyboardPrefsMigration.migrateIfNeeded(context)

        assertEquals(OneUiThemeMode.SOLID_LIGHT, KeyboardSettingsController.getThemeMode(context))
        assertFalse(KeyboardSettingsController.isNumberRowEnabled(context))
        assertFalse(KeyboardSettingsController.isKeyBordersEnabled(context))
        assertTrue(KeyboardSettingsController.isHighContrastEnabled(context))
        assertEquals(HighContrastPalette.WHITE_ON_BLUE, KeyboardSettingsController.getHighContrastPalette(context))
        assertEquals(70, KeyboardSettingsController.getKeyFillAlphaPercent(context))
        assertFalse(KeyboardSettingsController.isSpacebarCursorControlEnabled(context))
        assertFalse(
            DeviceProtectedUtils.getSharedPreferences(context)
                .getBoolean(Settings.PREF_GESTURE_INPUT, true),
        )
    }

    @Test
    fun `resetKeyboardSettings restores K2 defaults cleanly`() {
        KeyboardPrefsMigration.migrateIfNeeded(context)
        KeyboardSettingsController.setThemeMode(context, OneUiThemeMode.LIGHT)
        KeyboardSettingsController.setNumberRowEnabled(context, false)
        KeyboardSettingsController.setHighContrastEnabled(context, true)
        KeyboardSettingsController.setKeyboardHeightScale(context, 1.25f, landscape = false)

        KeyboardSettingsController.resetKeyboardSettings(context)

        assertEquals(OneUiThemeMode.DARK, KeyboardSettingsController.getThemeMode(context))
        assertTrue(KeyboardSettingsController.isNumberRowEnabled(context))
        assertFalse(KeyboardSettingsController.isHighContrastEnabled(context))
        assertEquals(1.0f, KeyboardSettingsController.getKeyboardHeightScale(context, landscape = false), 0.001f)
    }

    @Test
    fun `controller writes HeliBoard height scale and portrait landscape mode keys`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        KeyboardSettingsController.setKeyboardHeightScale(context, 1.25f, landscape = false)
        val expectedHeightKey = createPrefKeyForBooleanSettings(
            Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX,
            findIndexOfDefaultSetting(false, false),
            2,
        )
        assertEquals(1.25f, prefs.getFloat(expectedHeightKey, 0f), 0.001f)

        KeyboardSettingsController.setKeyboardHeightScale(context, 2.5f, landscape = false)
        assertEquals(1.30f, KeyboardSettingsController.getKeyboardHeightScale(context, landscape = false), 0.001f)

        KeyboardSettingsController.setKeyboardHeightScale(context, 0.3f, landscape = false)
        assertEquals(0.80f, KeyboardSettingsController.getKeyboardHeightScale(context, landscape = false), 0.001f)

        KeyboardSettingsController.setPortraitMode(context, PortraitKeyboardMode.ONE_HANDED)
        KeyboardSettingsController.setLandscapeMode(context, LandscapeKeyboardMode.SPLIT)
        assertEquals(PortraitKeyboardMode.ONE_HANDED, KeyboardSettingsController.getPortraitMode(context))
        assertEquals(LandscapeKeyboardMode.SPLIT, KeyboardSettingsController.getLandscapeMode(context))

        KeyboardSettingsController.setPortraitMode(context, PortraitKeyboardMode.FLOATING)
        assertEquals(PortraitKeyboardMode.FLOATING, KeyboardSettingsController.getPortraitMode(context))
    }
}
