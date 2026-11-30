// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ToolbarClampingTest {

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
    fun `default toolbar has clean K2_4A right-side actions without duplicate MORE_TOOLS and MAX_TOOLBAR_ICONS is 7`() {
        assertEquals(7, MAX_TOOLBAR_ICONS)
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val defaults = getEnabledToolbarKeys(prefs)
        assertEquals(
            listOf(
                ToolbarKey.EMOJI,
                ToolbarKey.CLIPBOARD,
                ToolbarKey.VOICE,
            ),
            defaults,
        )
        assertFalse(ToolbarKey.MORE_TOOLS in defaults)
        assertFalse(ToolbarKey.MORE_TOOLS in KeyboardSettingsController.getAvailableToolbarKeys())
    }

    @Test
    fun `getEnabledToolbarKeys excludes MORE_TOOLS and clamps more than 7 enabled keys in pref string`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val raw = listOf(
            ToolbarKey.EMOJI,
            ToolbarKey.CLIPBOARD,
            ToolbarKey.ONE_HANDED,
            ToolbarKey.VOICE,
            ToolbarKey.SETTINGS,
            ToolbarKey.MORE_TOOLS,
            ToolbarKey.UNDO,
            ToolbarKey.REDO,
            ToolbarKey.DPAD,
            ToolbarKey.NUMPAD,
        ).joinToString(Separators.ENTRY) { "${it.name}${Separators.KV}true" }

        prefs.edit().putString(Settings.PREF_TOOLBAR_KEYS, raw).commit()

        val resolved = getEnabledToolbarKeys(prefs)
        assertEquals(7, resolved.size)
        assertFalse(ToolbarKey.MORE_TOOLS in resolved)
        assertEquals(
            listOf(
                ToolbarKey.EMOJI,
                ToolbarKey.CLIPBOARD,
                ToolbarKey.ONE_HANDED,
                ToolbarKey.VOICE,
                ToolbarKey.SETTINGS,
                ToolbarKey.UNDO,
                ToolbarKey.REDO,
            ),
            resolved,
        )
    }

    @Test
    fun `KeyboardSettingsController setToolbarKeys deduplicates, excludes internal and MORE_TOOLS keys, and clamps to 7`() {
        KeyboardSettingsController.setToolbarKeys(
            context,
            listOf(
                ToolbarKey.CLOSE_HISTORY,
                ToolbarKey.MORE_TOOLS,
                ToolbarKey.EMOJI,
                ToolbarKey.EMOJI,
                ToolbarKey.CLIPBOARD,
                ToolbarKey.VOICE,
                ToolbarKey.UNDO,
                ToolbarKey.REDO,
                ToolbarKey.SPLIT,
                ToolbarKey.FLOATING,
                ToolbarKey.SETTINGS,
            ),
        )

        val saved = KeyboardSettingsController.getToolbarKeys(context)
        assertEquals(7, saved.size)
        assertFalse(ToolbarKey.CLOSE_HISTORY in saved)
        assertFalse(ToolbarKey.MORE_TOOLS in saved)
        assertEquals(
            listOf(
                ToolbarKey.EMOJI,
                ToolbarKey.CLIPBOARD,
                ToolbarKey.VOICE,
                ToolbarKey.UNDO,
                ToolbarKey.REDO,
                ToolbarKey.SPLIT,
                ToolbarKey.FLOATING,
            ),
            saved,
        )
    }
}
