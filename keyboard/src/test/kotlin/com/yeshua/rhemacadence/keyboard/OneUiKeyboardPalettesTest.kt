// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OneUiKeyboardPalettesTest {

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
    fun `all 4 high-contrast palettes match exact hex colors and full-alpha spacebar text`() {
        val blackOnYellow = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.BLACK_ON_YELLOW)
        assertEquals(0xFF000000.toInt(), blackOnYellow.canvasBackground)
        assertEquals(0xFF000000.toInt(), blackOnYellow.stripBackground)
        assertEquals(0xFFF7E34D.toInt(), blackOnYellow.toolbarIcon)
        assertEquals(0xFF1C1C1E.toInt(), blackOnYellow.toolbarBadge)
        assertEquals(0xFFE6A832.toInt(), blackOnYellow.numberRowFill)
        assertEquals(0xFFC98F22.toInt(), blackOnYellow.numberRowPressedFill)
        assertEquals(0xFF000000.toInt(), blackOnYellow.numberRowText)
        assertEquals(0xFFF7E34D.toInt(), blackOnYellow.keyFill)
        assertEquals(0xFFDEC935.toInt(), blackOnYellow.keyPressedFill)
        assertEquals(0xFF000000.toInt(), blackOnYellow.keyText)
        assertEquals(0xFF262626.toInt(), blackOnYellow.keyHintText)
        assertEquals(0xFFF7E34D.toInt(), blackOnYellow.spacebarFill)
        assertEquals(0xFF000000.toInt(), blackOnYellow.spacebarText)
        assertEquals(255, Color.alpha(blackOnYellow.spacebarText))
        assertEquals(0xFFFFFFFF.toInt(), blackOnYellow.functionalFill)
        assertEquals(0xFFD9D9D9.toInt(), blackOnYellow.functionalPressedFill)
        assertEquals(0xFF000000.toInt(), blackOnYellow.functionalText)
        assertEquals(0xFFFFFFFF.toInt(), blackOnYellow.actionFill)
        assertEquals(0xFF000000.toInt(), blackOnYellow.actionIcon)
        assertEquals(0xFFFFFFFF.toInt(), blackOnYellow.activeShiftFill)
        assertEquals(0xFF000000.toInt(), blackOnYellow.activeShiftIcon)
        assertNull(blackOnYellow.keyBorder)
        assertTrue(blackOnYellow.isHighContrast)

        val whiteOnBlack = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.WHITE_ON_BLACK)
        assertEquals(0xFF000000.toInt(), whiteOnBlack.canvasBackground)
        assertEquals(0xFF121212.toInt(), whiteOnBlack.stripBackground)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlack.toolbarIcon)
        assertEquals(0xFF2A2A2A.toInt(), whiteOnBlack.toolbarBadge)
        assertEquals(0xFF000000.toInt(), whiteOnBlack.keyFill)
        assertEquals(0xFF262626.toInt(), whiteOnBlack.keyPressedFill)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlack.keyBorder)
        assertEquals(1.5f, whiteOnBlack.keyBorderWidthDp, 0.01f)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlack.keyText)
        assertEquals(0xFFCCCCCC.toInt(), whiteOnBlack.keyHintText)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlack.spacebarText)
        assertEquals(255, Color.alpha(whiteOnBlack.spacebarText))
        assertEquals(0xFF000000.toInt(), whiteOnBlack.functionalFill)
        assertEquals(0xFFF7E34D.toInt(), whiteOnBlack.functionalBorder)
        assertEquals(1.5f, whiteOnBlack.functionalBorderWidthDp, 0.01f)
        assertEquals(0xFFF7E34D.toInt(), whiteOnBlack.functionalText)
        assertEquals(0xFFF7E34D.toInt(), whiteOnBlack.actionIcon)
        assertEquals(0xFFF7E34D.toInt(), whiteOnBlack.activeShiftFill)
        assertEquals(0xFFDEC935.toInt(), whiteOnBlack.activeShiftPressedFill)
        assertEquals(0xFFF7E34D.toInt(), whiteOnBlack.activeShiftBorder)
        assertEquals(0xFF000000.toInt(), whiteOnBlack.activeShiftIcon)
        assertTrue(whiteOnBlack.forceBorders)
        assertTrue(whiteOnBlack.punctuationUsesNormalKeyStyle)

        val yellowOnBlack = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.YELLOW_ON_BLACK)
        assertEquals(0xFFE6E8EC.toInt(), yellowOnBlack.canvasBackground)
        assertEquals(0xFFF1F3F6.toInt(), yellowOnBlack.stripBackground)
        assertEquals(0xFF202124.toInt(), yellowOnBlack.toolbarIcon)
        assertEquals(0xFFDCE0E6.toInt(), yellowOnBlack.toolbarBadge)
        assertEquals(0xFF000000.toInt(), yellowOnBlack.keyFill)
        assertEquals(0xFF262626.toInt(), yellowOnBlack.keyPressedFill)
        assertNull(yellowOnBlack.keyBorder)
        assertEquals(0xFFF7E34D.toInt(), yellowOnBlack.keyText)
        assertEquals(0xFFD9C53B.toInt(), yellowOnBlack.keyHintText)
        assertEquals(0xFFF7E34D.toInt(), yellowOnBlack.spacebarText)
        assertEquals(255, Color.alpha(yellowOnBlack.spacebarText))
        assertEquals(0xFF000000.toInt(), yellowOnBlack.functionalFill)
        assertEquals(0xFFFFFFFF.toInt(), yellowOnBlack.functionalText)
        assertEquals(0xFFFFFFFF.toInt(), yellowOnBlack.actionIcon)
        assertEquals(0xFF000000.toInt(), yellowOnBlack.activeShiftFill)
        assertEquals(0xFFF7E34D.toInt(), yellowOnBlack.activeShiftIcon)

        val whiteOnBlue = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.WHITE_ON_BLUE)
        assertEquals(0xFFE6E8EC.toInt(), whiteOnBlue.canvasBackground)
        assertEquals(0xFFF2F3F5.toInt(), whiteOnBlue.stripBackground)
        assertEquals(0xFF5F6368.toInt(), whiteOnBlue.toolbarIcon)
        assertEquals(0xFFE2E4E8.toInt(), whiteOnBlue.toolbarBadge)
        assertEquals(0xFF0A24F4.toInt(), whiteOnBlue.keyFill)
        assertEquals(0xFF061AC0.toInt(), whiteOnBlue.keyPressedFill)
        assertNull(whiteOnBlue.keyBorder)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlue.keyText)
        assertEquals(0xFFDCE4FF.toInt(), whiteOnBlue.keyHintText)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlue.spacebarText)
        assertEquals(255, Color.alpha(whiteOnBlue.spacebarText))
        assertEquals(0xFF000000.toInt(), whiteOnBlue.functionalFill)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlue.functionalText)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlue.actionIcon)
        assertEquals(0xFF000000.toInt(), whiteOnBlue.activeShiftFill)
        assertEquals(0xFFFFFFFF.toInt(), whiteOnBlue.activeShiftIcon)
        assertTrue(whiteOnBlue.punctuationUsesNormalKeyStyle)
    }

    @Test
    fun `OneUiKeyboardColors keeps high contrast 100 percent opaque and provides special key drawables`() {
        val colors = OneUiKeyboardColors(
            context = context,
            spec = OneUiKeyboardPalettes.WhiteOnBlackSpec.copy(
                keyFillAlphaPercent = 45,
                keyCapStyle = OneUiKeyCapStyle.GLASS,
            ),
            hasKeyBorders = false,
        )

        assertEquals(100, colors.effectiveFillAlphaPercent)
        assertEquals(OneUiKeyCapStyle.DEFAULT, colors.effectiveKeyCapStyle)
        assertTrue(colors.useExactPaletteTextColors())
        assertTrue(colors.useNormalKeyStyleForPunctuation())
        assertEquals(0xFF2A2A2A.toInt(), colors.getToolbarIconBadgeColor())
        assertEquals(0xFFFFFFFF.toInt(), colors.get(ColorType.SPACE_BAR_TEXT))
        assertEquals(0xFF000000.toInt(), colors.get(ColorType.SHIFT_KEY_ICON))
        assertEquals(0xFFF7E34D.toInt(), colors.get(ColorType.ACTION_KEY_ICON))
        assertNotNull(colors.selectActiveShiftBackground(context))
        assertNotNull(colors.selectNumberRowKeyBackground(context))
    }

    @Test
    fun `calibrated One UI stock palettes match specs and KeyboardTheme preserves underlying theme on HC toggle`() {
        assertEquals(0xFF121316.toInt(), OneUiKeyboardPalettes.OneUiDarkSpec.canvasBackground)
        assertEquals(0xFF2B2E36.toInt(), OneUiKeyboardPalettes.OneUiDarkSpec.keyFill)
        // K2.4A: Calm neutral Enter & active Shift on standard palettes (never loud solid blue block).
        assertEquals(OneUiKeyboardPalettes.OneUiDarkSpec.functionalFill, OneUiKeyboardPalettes.OneUiDarkSpec.actionFill)
        assertEquals(OneUiKeyboardPalettes.OneUiDarkSpec.keyText, OneUiKeyboardPalettes.OneUiDarkSpec.actionIcon)
        assertEquals(OneUiKeyboardPalettes.OneUiDarkSpec.functionalFill, OneUiKeyboardPalettes.OneUiDarkSpec.activeShiftFill)
        assertEquals(OneUiKeyboardPalettes.OneUiDarkSpec.accent, OneUiKeyboardPalettes.OneUiDarkSpec.activeShiftIcon)

        assertEquals(0xFF000000.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.canvasBackground)
        assertEquals(0xFF1C1E24.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.keyFill)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidDarkSpec.functionalFill, OneUiKeyboardPalettes.OneUiSolidDarkSpec.actionFill)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidDarkSpec.keyText, OneUiKeyboardPalettes.OneUiSolidDarkSpec.actionIcon)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidDarkSpec.functionalFill, OneUiKeyboardPalettes.OneUiSolidDarkSpec.activeShiftFill)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidDarkSpec.accent, OneUiKeyboardPalettes.OneUiSolidDarkSpec.activeShiftIcon)

        assertEquals(0xFFECEEF2.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.canvasBackground)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.keyFill)
        assertEquals(OneUiKeyboardPalettes.OneUiLightSpec.functionalFill, OneUiKeyboardPalettes.OneUiLightSpec.actionFill)
        assertEquals(OneUiKeyboardPalettes.OneUiLightSpec.functionalText, OneUiKeyboardPalettes.OneUiLightSpec.actionIcon)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.activeShiftIcon)

        assertEquals(0xFFF5F6F8.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.canvasBackground)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.stripBackground)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidLightSpec.functionalFill, OneUiKeyboardPalettes.OneUiSolidLightSpec.actionFill)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidLightSpec.functionalText, OneUiKeyboardPalettes.OneUiSolidLightSpec.actionIcon)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.activeShiftIcon)

        KeyboardSettingsController.setThemeMode(context, OneUiThemeMode.LIGHT)
        KeyboardSettingsController.setHighContrastPalette(context, HighContrastPalette.WHITE_ON_BLACK)
        KeyboardSettingsController.setHighContrastEnabled(context, true)

        val hcColors = KeyboardTheme.getColorsForCurrentTheme(context) as OneUiKeyboardColors
        assertEquals(OneUiKeyboardPalettes.WhiteOnBlackSpec, hcColors.spec)
        assertEquals(OneUiThemeMode.LIGHT, KeyboardSettingsController.getThemeMode(context))

        KeyboardSettingsController.setHighContrastEnabled(context, false)
        val restoredColors = KeyboardTheme.getColorsForCurrentTheme(context) as OneUiKeyboardColors
        assertEquals(0xFFECEEF2.toInt(), restoredColors.spec.canvasBackground)
    }

    @Test
    fun `CustomThemeColors supports 2-color gradient strands JSON round-trip and suppresses gradients in High Contrast`() {
        val custom = CustomThemeColors(
            surface = 0xFF0E172A.toInt(),
            keyFill = 0xFF1E293B.toInt(),
            label = 0xFFF8FAFC.toInt(),
            functionalKey = 0xFF172033.toInt(),
            border = 0xFF334155.toInt(),
            accent = 0xFF2563EB.toInt(),
            keyCapStyle = OneUiKeyCapStyle.DEFAULT,
            keyFillAlphaPercent = 75,
            surfaceEndColor = 0xFF1E1B4B.toInt(),
            keyFillEndColor = 0xFF312E81.toInt(),
            surfaceGradientEnabled = true,
            keyFillGradientEnabled = true,
            gradientAngleDegrees = 135,
        )

        val roundTrip = CustomThemeColors.fromJson(custom.toJson())
        assertEquals(custom.surfaceEndColor, roundTrip.surfaceEndColor)
        assertEquals(custom.keyFillEndColor, roundTrip.keyFillEndColor)
        assertTrue(roundTrip.surfaceGradientEnabled)
        assertTrue(roundTrip.keyFillGradientEnabled)
        assertEquals(135, roundTrip.gradientAngleDegrees)

        val spec = roundTrip.toPaletteSpec()
        assertEquals(custom.functionalKey, spec.actionFill)
        assertEquals(custom.functionalKey, spec.activeShiftFill)
        assertEquals(
            OneUiKeyboardPalettes.liftAccentForSurface(custom.accent, custom.functionalKey, 4.5),
            spec.activeShiftIcon,
        )
        assertEquals(custom.surfaceEndColor, spec.canvasGradientEnd)
        assertEquals(custom.keyFillEndColor, spec.keyFillGradientEnd)

        val colors = OneUiKeyboardColors(context, spec, hasKeyBorders = true)
        assertTrue(colors.hasCanvasGradient)
        assertTrue(colors.hasKeyFillGradient)
        assertEquals(75, colors.effectiveFillAlphaPercent)
        assertEquals(255, Color.alpha(colors.get(ColorType.KEY_TEXT)))

        val mainView = View(context)
        colors.setBackground(mainView, ColorType.MAIN_BACKGROUND)
        assertTrue(mainView.background is GradientDrawable)

        val keyView = View(context)
        colors.setBackground(keyView, ColorType.KEY_BACKGROUND)
        assertNotNull(keyView.background)

        // Backwards-compatible legacy K2.2 JSON without gradient fields defaults gradients OFF.
        val legacyJson = """{"surface":-15592682,"keyFill":-13947338,"label":-723206,"functionalKey":-14802906,"border":-12828338,"accent":-14326805,"keyCapStyle":"glass","keyFillAlphaPercent":80}"""
        val legacyParsed = CustomThemeColors.fromJson(legacyJson)
        assertFalse(legacyParsed.surfaceGradientEnabled)
        assertFalse(legacyParsed.keyFillGradientEnabled)
        assertEquals(legacyParsed.surface, legacyParsed.surfaceEndColor)
        assertEquals(legacyParsed.keyFill, legacyParsed.keyFillEndColor)

        // High-Contrast strictly suppresses gradients even if gradient fields are copied onto spec.
        val hcWithGradients = OneUiKeyboardColors(
            context = context,
            spec = OneUiKeyboardPalettes.WhiteOnBlackSpec.copy(
                canvasGradientEnd = 0xFF333333.toInt(),
                keyFillGradientEnd = 0xFF444444.toInt(),
            ),
            hasKeyBorders = true,
        )
        assertFalse(hcWithGradients.hasCanvasGradient)
        assertFalse(hcWithGradients.hasKeyFillGradient)
    }

    @Test
    fun `Theme Park CustomThemeColors serializes safely with all 7 key cap styles and clamped alpha`() {
        OneUiKeyCapStyle.entries.forEach { style ->
            val original = CustomThemeColors(
                surface = 0xFF112233.toInt(),
                keyFill = 0xFF223344.toInt(),
                label = 0xFFFAFAFA.toInt(),
                functionalKey = 0xFF1A2530.toInt(),
                border = 0xFF556677.toInt(),
                accent = 0xFF3388FF.toInt(),
                keyCapStyle = style,
                keyFillAlphaPercent = 140,
            )
            val parsed = CustomThemeColors.fromJson(original.toJson())
            assertEquals(100, parsed.keyFillAlphaPercent)
            assertEquals(style, parsed.keyCapStyle)
            assertEquals(original.surface, parsed.surface)
            assertEquals(original.keyFill, parsed.keyFill)
            assertEquals(original.label, parsed.label)
            assertEquals(original.functionalKey, parsed.functionalKey)
            assertEquals(original.border, parsed.border)
            assertEquals(original.accent, parsed.accent)

            val colors = OneUiKeyboardColors(context, parsed.toPaletteSpec(overrideAlphaPercent = 20), hasKeyBorders = true)
            assertEquals(30, colors.effectiveFillAlphaPercent)
            assertEquals(style, colors.effectiveKeyCapStyle)
            val dummy = View(context)
            colors.setBackground(dummy, ColorType.KEY_BACKGROUND)
            assertNotNull(dummy.background)
        }

        val partial = CustomThemeColors.fromJson("""{"surface":"#101214","keyCapStyle":"glass","keyFillAlphaPercent":5}""")
        assertEquals(0xFF101214.toInt(), partial.surface)
        assertEquals(CustomThemeColors.DEFAULT.keyFill, partial.keyFill)
        assertEquals(OneUiKeyCapStyle.GLASS, partial.keyCapStyle)
        assertEquals(30, partial.keyFillAlphaPercent)

        assertEquals(CustomThemeColors.DEFAULT, CustomThemeColors.fromJson("not-json"))
    }

    @Test
    fun `SYSTEM theme mode tracks night configuration changes`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit().putString(Settings.PREF_ONEUI_THEME_MODE, OneUiThemeMode.SYSTEM.key).commit()

        val lightCfg = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
        }
        val lightCtx = context.createConfigurationContext(lightCfg)
        val nightCfg = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val nightCtx = context.createConfigurationContext(nightCfg)

        val colors = KeyboardTheme.getColorsForCurrentTheme(lightCtx) as OneUiKeyboardColors
        assertEquals(OneUiKeyboardPalettes.OneUiLightSpec.canvasBackground, colors.spec.canvasBackground)
        assertFalse(colors.haveColorsChanged(lightCtx))
        assertTrue(colors.haveColorsChanged(nightCtx))
    }
}
