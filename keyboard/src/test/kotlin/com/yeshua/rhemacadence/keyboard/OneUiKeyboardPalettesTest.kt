// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import androidx.core.graphics.ColorUtils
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
        // v71-A: Accented primary Enter key with contrast-safe white icon; calm neutral active Shift with accent icon.
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiDarkSpec.actionFill)
        assertEquals(0xFF1D4ED8.toInt(), OneUiKeyboardPalettes.OneUiDarkSpec.actionPressedFill)
        assertEquals(0xFF3B82F6.toInt(), OneUiKeyboardPalettes.OneUiDarkSpec.actionBorder)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiDarkSpec.actionIcon)
        assertEquals(OneUiKeyboardPalettes.OneUiDarkSpec.functionalFill, OneUiKeyboardPalettes.OneUiDarkSpec.activeShiftFill)
        assertEquals(OneUiKeyboardPalettes.OneUiDarkSpec.accent, OneUiKeyboardPalettes.OneUiDarkSpec.activeShiftIcon)

        assertEquals(0xFF000000.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.canvasBackground)
        assertEquals(0xFF1C1E24.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.keyFill)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.actionFill)
        assertEquals(0xFF1D4ED8.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.actionPressedFill)
        assertEquals(0xFF3B82F6.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.actionBorder)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiSolidDarkSpec.actionIcon)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidDarkSpec.functionalFill, OneUiKeyboardPalettes.OneUiSolidDarkSpec.activeShiftFill)
        assertEquals(OneUiKeyboardPalettes.OneUiSolidDarkSpec.accent, OneUiKeyboardPalettes.OneUiSolidDarkSpec.activeShiftIcon)

        assertEquals(0xFFECEEF2.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.canvasBackground)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.keyFill)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.actionFill)
        assertEquals(0xFF1D4ED8.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.actionPressedFill)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.actionBorder)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.actionIcon)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiLightSpec.activeShiftIcon)

        assertEquals(0xFFF5F6F8.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.canvasBackground)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.stripBackground)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.actionFill)
        assertEquals(0xFF1D4ED8.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.actionPressedFill)
        assertEquals(0xFF2563EB.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.actionBorder)
        assertEquals(0xFFFFFFFF.toInt(), OneUiKeyboardPalettes.OneUiSolidLightSpec.actionIcon)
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
        assertEquals(custom.accent, spec.actionFill)
        assertEquals(OneUiKeyboardPalettes.bestBlackOrWhiteOn(custom.accent), spec.actionIcon)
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

    @Test
    fun `accented Enter key uses bestBlackOrWhiteOn for bright vs dark custom accents and stays legible in Outlined and Minimal Light`() {
        assertEquals(Color.BLACK, OneUiKeyboardPalettes.bestBlackOrWhiteOn(0xFFFACC15.toInt()))
        assertEquals(Color.WHITE, OneUiKeyboardPalettes.bestBlackOrWhiteOn(0xFF2563EB.toInt()))

        val brightYellowCustom = CustomThemeColors.DEFAULT.copy(accent = 0xFFFACC15.toInt()).toPaletteSpec()
        assertEquals(0xFFFACC15.toInt(), brightYellowCustom.actionFill)
        assertEquals(Color.BLACK, brightYellowCustom.actionIcon)

        val darkCobaltCustom = CustomThemeColors.DEFAULT.copy(accent = 0xFF2563EB.toInt()).toPaletteSpec()
        assertEquals(0xFF2563EB.toInt(), darkCobaltCustom.actionFill)
        assertEquals(Color.WHITE, darkCobaltCustom.actionIcon)

        // Transparent Outlined/Minimal/0% Frosted on Light theme must lift action icon for >= 4.5:1 legibility
        val lightSpec = OneUiKeyboardPalettes.OneUiLightSpec
        for (style in listOf(KeyboardTransparencyStyle.OUTLINED, KeyboardTransparencyStyle.MINIMAL)) {
            val transparentLight = OneUiKeyboardColors(
                context = context,
                spec = lightSpec,
                hasKeyBorders = true,
                transparencyStyle = style,
            )
            val iconColor = transparentLight.get(ColorType.ACTION_KEY_ICON)
            val contrast = ColorUtils.calculateContrast(iconColor, lightSpec.canvasBackground)
            assertTrue("Expected legible Enter icon in $style Light (contrast=$contrast)", contrast >= 4.5)
        }
        val frostedZeroLight = OneUiKeyboardColors(
            context = context,
            spec = lightSpec,
            hasKeyBorders = true,
            surfaceGlassAlphaPercent = 0,
            transparencyStyle = KeyboardTransparencyStyle.FROSTED,
        )
        assertTrue(
            ColorUtils.calculateContrast(frostedZeroLight.get(ColorType.ACTION_KEY_ICON), lightSpec.canvasBackground) >= 4.5,
        )
    }

    @Test
    fun `machined 3-layer key depth card applies to dark and custom themes while exempting High-Contrast, Outlined, Minimal, and low Frosted`() {
        fun restingCardDrawable(colors: OneUiKeyboardColors): android.graphics.drawable.Drawable {
            val v = View(context)
            colors.setBackground(v, ColorType.KEY_BACKGROUND)
            val sld = v.background as StateListDrawable
            sld.state = intArrayOf()
            return (sld.current as InsetDrawable).drawable!!
        }

        // Dark DEFAULT with borders -> 3-layer machined card (lip + top highlight + face)
        val darkDefault = OneUiKeyboardColors(context, OneUiKeyboardPalettes.OneUiDarkSpec, hasKeyBorders = true)
        val darkCard = restingCardDrawable(darkDefault)
        assertTrue("Dark DEFAULT resting key must use 3-layer machined card", darkCard is LayerDrawable)
        assertEquals(3, (darkCard as LayerDrawable).numberOfLayers)

        // Custom SOFT_DEPTH with borders -> 3-layer machined card
        val customSoft = CustomThemeColors.DEFAULT.copy(keyCapStyle = OneUiKeyCapStyle.SOFT_DEPTH).toPaletteSpec()
        val customColors = OneUiKeyboardColors(context, customSoft, hasKeyBorders = true)
        val customCard = restingCardDrawable(customColors)
        assertTrue(customCard is LayerDrawable)
        assertEquals(3, (customCard as LayerDrawable).numberOfLayers)

        // High-Contrast WhiteOnBlack -> exempt (single GradientDrawable, NOT 3-layer)
        val hcColors = OneUiKeyboardColors(context, OneUiKeyboardPalettes.WhiteOnBlackSpec, hasKeyBorders = true)
        val hcCard = restingCardDrawable(hcColors)
        assertTrue("High-Contrast must remain exempt from machined 3-layer card", hcCard is GradientDrawable)

        // Frosted < 45% -> exempt (single GradientDrawable)
        val lowFrosted = OneUiKeyboardColors(
            context,
            OneUiKeyboardPalettes.OneUiDarkSpec,
            hasKeyBorders = true,
            surfaceGlassAlphaPercent = 30,
            transparencyStyle = KeyboardTransparencyStyle.FROSTED,
        )
        assertTrue(restingCardDrawable(lowFrosted) is GradientDrawable)
    }

    @Test
    fun `CustomThemeSlotsCodec round-trips 4 slots and handles blank or malformed JSON safely`() {
        val empty = CustomThemeSlotsCodec.fromJson("")
        assertEquals(4, empty.size)
        assertTrue(empty.all { it == null })

        val corrupt = CustomThemeSlotsCodec.fromJson("{not-valid-json")
        assertEquals(4, corrupt.size)
        assertTrue(corrupt.all { it == null })

        val slot0Colors = CustomThemeColors.DEFAULT.copy(surface = 0xFF102030.toInt(), accent = 0xFFEF4444.toInt())
        val slot2Colors = CustomThemeColors.DEFAULT.copy(
            surface = 0xFFF1F5F9.toInt(),
            keyFill = 0xFFFFFFFF.toInt(),
            accent = 0xFF10B981.toInt(),
            keyCapStyle = OneUiKeyCapStyle.PILL_FILLED,
            keyFillAlphaPercent = 85,
        )
        val encoded = CustomThemeSlotsCodec.toJson(
            listOf(
                CustomThemeSlot(0, "Slot 1", slot0Colors),
                null,
                CustomThemeSlot(2, "Emerald", slot2Colors),
                null,
            ),
        )
        val decoded = CustomThemeSlotsCodec.fromJson(encoded)
        assertEquals(4, decoded.size)
        assertNotNull(decoded[0])
        assertNull(decoded[1])
        assertNotNull(decoded[2])
        assertNull(decoded[3])
        assertEquals(slot0Colors.accent, decoded[0]!!.colors.accent)
        assertEquals("Emerald", decoded[2]!!.name)
        assertEquals(OneUiKeyCapStyle.PILL_FILLED, decoded[2]!!.colors.keyCapStyle)
        assertEquals(85, decoded[2]!!.colors.keyFillAlphaPercent)
    }
}
