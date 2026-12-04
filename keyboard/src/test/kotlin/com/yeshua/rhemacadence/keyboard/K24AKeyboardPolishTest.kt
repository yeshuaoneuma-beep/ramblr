// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import androidx.core.graphics.ColorUtils
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.internal.keyboard_parser.LocaleKeyboardInfos
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.LanguageOnSpacebarUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class K24AKeyboardPolishTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        Settings.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        KeyboardOverflowToolsRegistry.clearExtensionTools()
        RhemaLatinIME.clearPendingResizeMode()
    }

    @After
    fun tearDown() {
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        KeyboardOverflowToolsRegistry.clearExtensionTools()
        RhemaLatinIME.clearPendingResizeMode()
    }

    @Test
    fun `KeyboardOverflowToolsRegistry exposes exact 12 default tools without incognito or numpad`() {
        val tools = KeyboardOverflowToolsRegistry.getDefaultTools()
        assertEquals(12, tools.size)
        assertEquals(
            listOf(
                "ai_polish",
                "one_handed",
                "split",
                "floating",
                "full_float",
                "keyboard_size",
                "dpad",
                "undo",
                "redo",
                "autocorrect",
                "settings",
                "bubble",
            ),
            tools.map { it.id },
        )
        assertFalse(tools.any { it.id == "incognito" || it.id == "numpad" })

        val splitTool = tools.first { it.id == "split" }
        assertNotNull(splitTool.isEnabledProvider)

        val sizeTool = tools.first { it.id == "keyboard_size" }
        assertNotNull(sizeTool.onInvoke)
    }

    @Test
    fun `Split layout gate disables Split in narrow portrait and enables in landscape or wide viewports`() {
        val narrowPortraitConfig = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 390
        }
        val narrowCtx = context.createConfigurationContext(narrowPortraitConfig)
        narrowCtx.resources.displayMetrics.density = 3f
        narrowCtx.resources.displayMetrics.widthPixels = (390 * 3)
        assertFalse(isSplitLayoutSupported(narrowCtx))

        val splitTool = KeyboardOverflowToolsRegistry.getDefaultTools().first { it.id == "split" }
        assertEquals(false, splitTool.isEnabledProvider?.invoke(narrowCtx))

        val landscapeConfig = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
            screenWidthDp = 800
        }
        val landscapeCtx = context.createConfigurationContext(landscapeConfig)
        landscapeCtx.resources.displayMetrics.density = 3f
        landscapeCtx.resources.displayMetrics.widthPixels = (800 * 3)
        assertTrue(isSplitLayoutSupported(landscapeCtx))
        assertEquals(true, splitTool.isEnabledProvider?.invoke(landscapeCtx))

        val tabletPortraitConfig = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 640
        }
        val tabletCtx = context.createConfigurationContext(tabletPortraitConfig)
        tabletCtx.resources.displayMetrics.density = 2f
        tabletCtx.resources.displayMetrics.widthPixels = (640 * 2)
        assertTrue(isSplitLayoutSupported(tabletCtx))
        assertEquals(true, splitTool.isEnabledProvider?.invoke(tabletCtx))
    }

    @Test
    fun `High-Contrast overflow drawer text and active-badge icons maintain at least 4_5 to 1 contrast on all 4 palettes`() {
        HighContrastPalette.entries.forEach { palette ->
            val spec = OneUiKeyboardPalettes.highContrastSpec(palette)
            val colors = OneUiKeyboardColors(context, spec, hasKeyBorders = true)
            val surface = colors.get(ColorType.MAIN_BACKGROUND)
            val labelColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(
                preferred = colors.get(ColorType.SUGGESTED_WORD),
                surfaceColor = surface,
            )
            val labelContrast = ColorUtils.calculateContrast(labelColor, surface)
            assertTrue(
                "Palette $palette drawer label contrast $labelContrast must be >= 4.5",
                labelContrast >= 4.5,
            )

            val accent = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
            val activeIconTint = KeyboardOverflowPanelView.bestBlackOrWhiteOn(accent)
            val activeContrast = ColorUtils.calculateContrast(activeIconTint, accent)
            assertTrue(
                "Palette $palette active badge icon contrast $activeContrast must be >= 4.5",
                activeContrast >= 4.5,
            )
        }
    }

    @Test
    fun `KeyboardSettingsController exposes K2_4A typing confidence, backspace revert, floating alpha, side padding, and hints`() {
        // Default values
        assertEquals(AutoCorrectConfidenceTier.BALANCED, KeyboardSettingsController.getAutoCorrectConfidenceTier(context))
        assertEquals(0.24f, Defaults.PREF_AUTO_CORRECT_CONFIDENCE, 0.001f)
        assertTrue(KeyboardSettingsController.isBackspaceRevertsAutocorrectEnabled(context))
        assertEquals(100, KeyboardSettingsController.getFloatingAlphaPercent(context))
        assertEquals(0.0f, KeyboardSettingsController.getSidePaddingScale(context, landscape = false), 0.001f)
        assertFalse(KeyboardSettingsController.isKeyHintsEnabled(context))

        // Auto-correct confidence tiers
        KeyboardSettingsController.setAutoCorrectConfidenceTier(context, AutoCorrectConfidenceTier.MODEST)
        assertEquals(AutoCorrectConfidenceTier.MODEST, KeyboardSettingsController.getAutoCorrectConfidenceTier(context))
        assertEquals(
            0.08f,
            DeviceProtectedUtils.getSharedPreferences(context).getFloat(Settings.PREF_AUTO_CORRECT_CONFIDENCE, 0f),
            0.001f,
        )

        KeyboardSettingsController.setAutoCorrectConfidenceTier(context, AutoCorrectConfidenceTier.AGGRESSIVE)
        assertEquals(AutoCorrectConfidenceTier.AGGRESSIVE, KeyboardSettingsController.getAutoCorrectConfidenceTier(context))
        assertEquals(
            0.50f,
            DeviceProtectedUtils.getSharedPreferences(context).getFloat(Settings.PREF_AUTO_CORRECT_CONFIDENCE, 0f),
            0.001f,
        )

        // Backspace reverts autocorrect
        KeyboardSettingsController.setBackspaceRevertsAutocorrectEnabled(context, false)
        assertFalse(KeyboardSettingsController.isBackspaceRevertsAutocorrectEnabled(context))
        KeyboardSettingsController.setBackspaceRevertsAutocorrectEnabled(context, true)
        assertTrue(KeyboardSettingsController.isBackspaceRevertsAutocorrectEnabled(context))

        // Frosted-glass alpha clamp 0..100
        KeyboardSettingsController.setFloatingAlphaPercent(context, -10)
        assertEquals(0, KeyboardSettingsController.getFloatingAlphaPercent(context))
        KeyboardSettingsController.setFloatingAlphaPercent(context, 10)
        assertEquals(10, KeyboardSettingsController.getFloatingAlphaPercent(context))
        KeyboardSettingsController.setFloatingAlphaPercent(context, 150)
        assertEquals(100, KeyboardSettingsController.getFloatingAlphaPercent(context))
        KeyboardSettingsController.setFloatingAlphaPercent(context, 68)
        assertEquals(68, KeyboardSettingsController.getFloatingAlphaPercent(context))

        // Side padding scale clamp 0..1.5
        KeyboardSettingsController.setSidePaddingScale(context, -0.5f, landscape = false)
        assertEquals(0.0f, KeyboardSettingsController.getSidePaddingScale(context, landscape = false), 0.001f)
        KeyboardSettingsController.setSidePaddingScale(context, 3.0f, landscape = false)
        assertEquals(1.5f, KeyboardSettingsController.getSidePaddingScale(context, landscape = false), 0.001f)
        KeyboardSettingsController.setSidePaddingScale(context, 0.75f, landscape = false)
        assertEquals(0.75f, KeyboardSettingsController.getSidePaddingScale(context, landscape = false), 0.001f)

        // Corner hints can be re-enabled cleanly
        KeyboardSettingsController.setKeyHintsEnabled(context, true)
        assertTrue(KeyboardSettingsController.isKeyHintsEnabled(context))
    }

    @Test
    fun `spacebar locale label, !#1 symbol key, and system font inheritance follow K2_4A rules`() {
        assertEquals("EN (UK)", LanguageOnSpacebarUtils.formatConciseLocaleLabel(Locale.UK))
        assertEquals("EN (US)", LanguageOnSpacebarUtils.formatConciseLocaleLabel(Locale.US))
        assertEquals("FR (FR)", LanguageOnSpacebarUtils.formatConciseLocaleLabel(Locale.FRANCE))
        assertEquals("ES", LanguageOnSpacebarUtils.formatConciseLocaleLabel(Locale.forLanguageTag("es")))

        val localeInfos = LocaleKeyboardInfos(null, Locale.US)
        assertEquals("!#1", localeInfos.labelSymbol)

        assertNull(KeyboardTypeface.customTypeface())
        assertEquals(Typeface.DEFAULT, KeyboardTypeface.resolve("a", Typeface.DEFAULT))
        assertEquals(Typeface.DEFAULT_BOLD, KeyboardTypeface.resolve("ABC", Typeface.DEFAULT_BOLD))
    }

    @Test
    fun `backgroundGatheringIndicator is always GONE and requestResizeMode pending lifecycle works`() {
        // Crash-safe no-op when called before input view creation
        KeyboardSwitcher.getInstance().setBackgroundGatheringIndicator(true, true, true)

        // Verify XML defaults to View.GONE
        val themed = android.view.ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
        Settings.getInstance().loadSettings(context)
        val frame = LayoutInflater.from(themed).inflate(R.layout.main_keyboard_frame, null)
        val dot = frame.findViewById<View>(R.id.backgroundGatheringIndicator)
        assertNotNull(dot)
        assertEquals(View.GONE, dot.visibility)

        // Verify resize overlay and one-handed rail are mounted cleanly and initially GONE
        val resizeOverlay = frame.findViewById<KeyboardResizeOverlayView>(R.id.kb_resize_overlay_view)
        assertNotNull(resizeOverlay)
        assertEquals(View.GONE, resizeOverlay.visibility)
        val oneHandedRail = frame.findViewById<View>(R.id.kb_one_handed_rail)
        assertNotNull(oneHandedRail)
        assertEquals(View.GONE, oneHandedRail.visibility)

        // Verify resize overlay Reset resets height/side padding in-place without dismissing, and Done triggers callback
        KeyboardSettingsController.setKeyboardHeightScale(context, 1.25f, landscape = false)
        KeyboardSettingsController.setSidePaddingScale(context, 0.8f, landscape = false)
        var geometryReloadCount = 0
        var doneCount = 0
        resizeOverlay.visibility = View.VISIBLE
        resizeOverlay.onGeometryChanged = { geometryReloadCount++ }
        resizeOverlay.onDoneRequested = { doneCount++ }

        resizeOverlay.resetButton.performClick()
        assertEquals(1, geometryReloadCount)
        assertEquals(0, doneCount)
        assertEquals(View.VISIBLE, resizeOverlay.visibility)
        assertEquals(1.0f, KeyboardSettingsController.getKeyboardHeightScale(context, landscape = false), 0.001f)
        assertEquals(0.0f, KeyboardSettingsController.getSidePaddingScale(context, landscape = false), 0.001f)

        resizeOverlay.doneButton.performClick()
        assertEquals(1, doneCount)

        // Verify RhemaLatinIME pending resize mode one-shot lifecycle
        assertFalse(RhemaLatinIME.isPendingResizeMode())
        RhemaLatinIME.requestResizeMode(true)
        assertTrue(RhemaLatinIME.isPendingResizeMode())
        assertTrue(RhemaLatinIME.consumePendingResizeMode())
        assertFalse(RhemaLatinIME.isPendingResizeMode())
        assertFalse(RhemaLatinIME.consumePendingResizeMode())

        RhemaLatinIME.requestResizeMode(true)
        assertTrue(RhemaLatinIME.isPendingResizeMode())
        RhemaLatinIME.requestResizeMode(false)
        assertFalse(RhemaLatinIME.isPendingResizeMode())
    }
}
