// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.clipboard.ClipboardAdapter
import helium314.keyboard.keyboard.emoji.EmojiPalettesView
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.DictionaryFacilitatorImpl
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.KeyboardWrapperView
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.NgramContext
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.Suggest
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.WordComposer
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.settings.readFloatingAlphaPercent
import helium314.keyboard.latin.settings.readTransparencyStyle
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.settings.setFullFloatKeyboardEnabled
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.FloatingKeyboardUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class K25BTransparencyDrawersAndPredictionTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context
    private lateinit var testKeyboard: Keyboard

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        File(DeviceProtectedUtils.getFilesDir(context), "blacklists").deleteRecursively()
        KeyboardRuntimeInit.ensureInitialized(context)
        Settings.init(context)
        AccessibilityUtils.init(context)
        AudioAndHapticFeedbackManager.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        val textEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(textEditor, false, context.packageName),
        )
        themedContext = ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
        val builder = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), null)
        builder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        builder.setKeyboardGeometry(1080, 600)
        testKeyboard = builder.build().getKeyboard(KeyboardElement.EMOJI_SMILEYS)
    }

    @After
    fun tearDown() {
        setFullFloatKeyboardEnabled(context, false)
        setFloatingKeyboardEnabled(context, false)
        AndroidSettings.Global.putFloat(context.contentResolver, AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1.0f)
        File(DeviceProtectedUtils.getFilesDir(context), "blacklists").deleteRecursively()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private fun composeWord(word: String): WordComposer {
        val composer = WordComposer()
        for (cp in word.codePoints().toArray()) {
            val event = Event.createSoftwareKeypressEvent(
                cp,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false,
            )
            composer.applyProcessedEvent(composer.processEvent(event))
        }
        return composer
    }

    private class FakeDictionary(
        dictType: String,
        locale: Locale,
        private val validWords: Set<String> = emptySet(),
        private val suggestionsProvider: (String) -> List<SuggestedWordInfo> = { emptyList() },
    ) : Dictionary(dictType, locale) {
        override fun isInitialized(): Boolean = true

        override fun getSuggestions(
            composedData: ComposedData,
            ngramContext: NgramContext,
            proximityInfoHandle: Long,
            settingsValuesForSuggestion: SettingsValuesForSuggestion,
            sessionId: Int,
            weightForLocale: Float,
            inOutWeightOfLangModelVsSpatialModel: FloatArray,
        ): ArrayList<SuggestedWordInfo> = ArrayList(suggestionsProvider(composedData.mTypedWord))

        override fun isInDictionary(word: String): Boolean = validWords.any { it.equals(word, ignoreCase = true) }
    }

    @Test
    fun `three transparency modes render Frosted 0_100, Outlined wireframe with HC and Custom colors, and Minimal letters-only`() {
        val darkSpec = OneUiKeyboardPalettes.oneUiSpec(OneUiThemeMode.DARK, isSystemNight = true)
        val lightSpec = OneUiKeyboardPalettes.oneUiSpec(OneUiThemeMode.LIGHT, isSystemNight = false)

        // 1) Frosted 0% -> genuinely see-through, zero leftover box, adaptive shadow ON
        val frostedZero = OneUiKeyboardColors(
            context = context,
            spec = darkSpec,
            hasKeyBorders = true,
            surfaceGlassAlphaPercent = 0,
            transparencyStyle = KeyboardTransparencyStyle.FROSTED,
        )
        assertEquals(0, frostedZero.effectiveSurfaceGlassAlphaPercent)
        assertTrue(frostedZero.isGlassTransparencyActive())
        assertTrue(frostedZero.needsAdaptiveContrastShadow())
        assertEquals(Color.TRANSPARENT, frostedZero.get(ColorType.MAIN_BACKGROUND))
        assertEquals(Color.TRANSPARENT, frostedZero.get(ColorType.STRIP_BACKGROUND))
        val frostedZeroKey = View(themedContext)
        frostedZero.setBackground(frostedZeroKey, ColorType.KEY_BACKGROUND)
        val zeroStateList = frostedZeroKey.background as StateListDrawable
        zeroStateList.state = intArrayOf()
        val zeroInset = zeroStateList.current as InsetDrawable
        assertTrue("0% Frosted resting key must be pure ColorDrawable(TRANSPARENT)", zeroInset.drawable is ColorDrawable)
        assertEquals(Color.TRANSPARENT, (zeroInset.drawable as ColorDrawable).color)

        // Frosted 60% -> glass active, adaptive shadow OFF (>= 45%)
        val frostedMid = OneUiKeyboardColors(
            context = context,
            spec = darkSpec,
            hasKeyBorders = true,
            surfaceGlassAlphaPercent = 60,
            transparencyStyle = KeyboardTransparencyStyle.FROSTED,
        )
        assertTrue(frostedMid.isGlassTransparencyActive())
        assertFalse(frostedMid.needsAdaptiveContrastShadow())
        assertTrue(Color.alpha(frostedMid.get(ColorType.MAIN_BACKGROUND)) in 130..175)

        // 2) Outlined (Wireframe) -> 0% backdrop + 2-layer halo/outline stroke + tap glow + HC/Custom outline resolution
        val outlinedDark = OneUiKeyboardColors(
            context = context,
            spec = darkSpec,
            hasKeyBorders = false,
            surfaceGlassAlphaPercent = 100,
            transparencyStyle = KeyboardTransparencyStyle.OUTLINED,
        )
        assertEquals(0, outlinedDark.effectiveSurfaceGlassAlphaPercent)
        assertTrue(outlinedDark.isGlassTransparencyActive())
        assertTrue(outlinedDark.needsAdaptiveContrastShadow())
        assertEquals(Color.TRANSPARENT, outlinedDark.get(ColorType.MAIN_BACKGROUND))
        assertEquals(Color.TRANSPARENT, outlinedDark.get(ColorType.STRIP_BACKGROUND))
        assertEquals(OneUiKeyboardColors.WIREFRAME_DARK_OUTLINE, outlinedDark.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL))

        val outlinedKeyView = View(themedContext)
        outlinedDark.setBackground(outlinedKeyView, ColorType.KEY_BACKGROUND)
        val outlinedStates = outlinedKeyView.background as StateListDrawable
        outlinedStates.state = intArrayOf()
        val restingOutlined = (outlinedStates.current as InsetDrawable).drawable
        assertTrue("Outlined resting key must use 2-layer halo + crisp wireframe stroke", restingOutlined is LayerDrawable)
        val outlinedLayer = restingOutlined as LayerDrawable
        assertEquals(2, outlinedLayer.numberOfLayers)
        assertEquals(Color.TRANSPARENT, (outlinedLayer.getDrawable(1) as GradientDrawable).color?.defaultColor)

        outlinedStates.state = intArrayOf(android.R.attr.state_pressed)
        val pressedOutlined = (outlinedStates.current as InsetDrawable).drawable as GradientDrawable
        assertTrue("Outlined pressed key must show soft translucent tap glow", Color.alpha(pressedOutlined.color!!.defaultColor) in 40..80)

        // Standard light wireframe outline color
        val outlinedLight = OneUiKeyboardColors(
            context = context,
            spec = lightSpec,
            hasKeyBorders = true,
            transparencyStyle = KeyboardTransparencyStyle.OUTLINED,
        )
        assertEquals(OneUiKeyboardColors.WIREFRAME_LIGHT_OUTLINE, outlinedLight.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL))

        // HC palettes outline resolution
        val hcWhiteOnBlack = OneUiKeyboardColors(
            context = context,
            spec = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.WHITE_ON_BLACK),
            hasKeyBorders = true,
            transparencyStyle = KeyboardTransparencyStyle.OUTLINED,
        )
        assertEquals(0xFFFFFFFF.toInt(), hcWhiteOnBlack.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL))
        assertEquals(0xFFF7E34D.toInt(), hcWhiteOnBlack.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.FUNCTIONAL))

        val hcBlackOnYellow = OneUiKeyboardColors(
            context = context,
            spec = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.BLACK_ON_YELLOW),
            hasKeyBorders = true,
            transparencyStyle = KeyboardTransparencyStyle.OUTLINED,
        )
        assertEquals(0xFFF7E34D.toInt(), hcBlackOnYellow.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL))

        val hcWhiteOnBlue = OneUiKeyboardColors(
            context = context,
            spec = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.WHITE_ON_BLUE),
            hasKeyBorders = true,
            transparencyStyle = KeyboardTransparencyStyle.OUTLINED,
        )
        assertEquals(0xFF0A24F4.toInt(), hcWhiteOnBlue.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL))

        val hcYellowOnBlack = OneUiKeyboardColors(
            context = context,
            spec = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.YELLOW_ON_BLACK),
            hasKeyBorders = true,
            transparencyStyle = KeyboardTransparencyStyle.OUTLINED,
        )
        assertEquals(0xFFF7E34D.toInt(), hcYellowOnBlack.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL))

        // Custom Studio outline resolution
        val customSpec = CustomThemeColors.DEFAULT.copy(
            border = 0xFF38BDF8.toInt(),
            accent = 0xFFF97316.toInt(),
        ).toPaletteSpec()
        val outlinedCustom = OneUiKeyboardColors(
            context = context,
            spec = customSpec,
            hasKeyBorders = true,
            transparencyStyle = KeyboardTransparencyStyle.OUTLINED,
        )
        assertEquals(0xFF38BDF8.toInt(), outlinedCustom.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL))
        assertEquals(0xFFF97316.toInt(), outlinedCustom.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.ACTIVE_SHIFT))

        // 3) Minimal (Letters Only) -> 0% backdrop, 0% resting fill, 0dp resting outline, pressed glow on tap
        val minimalDark = OneUiKeyboardColors(
            context = context,
            spec = darkSpec,
            hasKeyBorders = true,
            surfaceGlassAlphaPercent = 100,
            transparencyStyle = KeyboardTransparencyStyle.MINIMAL,
        )
        assertEquals(0, minimalDark.effectiveSurfaceGlassAlphaPercent)
        assertTrue(minimalDark.isGlassTransparencyActive())
        assertTrue(minimalDark.needsAdaptiveContrastShadow())
        assertEquals(Color.TRANSPARENT, minimalDark.get(ColorType.MAIN_BACKGROUND))

        val minimalKeyView = View(themedContext)
        minimalDark.setBackground(minimalKeyView, ColorType.KEY_BACKGROUND)
        val minimalStates = minimalKeyView.background as StateListDrawable
        minimalStates.state = intArrayOf()
        val restingMinimal = (minimalStates.current as InsetDrawable).drawable
        assertTrue("Minimal resting key must be pure ColorDrawable(TRANSPARENT)", restingMinimal is ColorDrawable)
        assertEquals(Color.TRANSPARENT, (restingMinimal as ColorDrawable).color)

        minimalStates.state = intArrayOf(android.R.attr.state_pressed)
        val pressedMinimal = (minimalStates.current as InsetDrawable).drawable as GradientDrawable
        assertTrue("Minimal pressed key must show soft tap glow", Color.alpha(pressedMinimal.color!!.defaultColor) in 40..80)

        // Floating card elevation = 0f in Outlined/Minimal/0% Frosted (no grey shadow box)
        KeyboardSettingsController.setTransparencyStyle(context, KeyboardTransparencyStyle.OUTLINED)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))
        val floatingFrame = FrameLayout(themedContext)
        FloatingKeyboardUtils.applyFloatingCardAppearance(floatingFrame, isDragging = false, inDockZone = false)
        assertEquals(0f, floatingFrame.elevation, 0.001f)
        assertEquals(1.0f, floatingFrame.alpha, 0.001f)
    }

    @Test
    fun `side rail matches active surface with zero hardcoded grey slab and drawers stay consistent across all modes`() {
        val darkSpec = OneUiKeyboardPalettes.oneUiSpec(OneUiThemeMode.DARK, isSystemNight = true)
        val lightSpec = OneUiKeyboardPalettes.oneUiSpec(OneUiThemeMode.LIGHT, isSystemNight = false)

        val darkFrosted = OneUiKeyboardColors(context, darkSpec, hasKeyBorders = true, surfaceGlassAlphaPercent = 100)
        assertEquals(darkSpec.canvasBackground, darkFrosted.getSideDockRailColor())
        assertNotEquals(0xFF24262B.toInt(), darkFrosted.getSideDockRailColor())

        val lightFrosted = OneUiKeyboardColors(context, lightSpec, hasKeyBorders = true, surfaceGlassAlphaPercent = 100)
        assertEquals(lightSpec.canvasBackground, lightFrosted.getSideDockRailColor())
        assertNotEquals(0xFFDDE1E8.toInt(), lightFrosted.getSideDockRailColor())

        val outlined = OneUiKeyboardColors(context, darkSpec, hasKeyBorders = true, transparencyStyle = KeyboardTransparencyStyle.OUTLINED)
        assertEquals(Color.TRANSPARENT, outlined.getSideDockRailColor())

        val minimal = OneUiKeyboardColors(context, darkSpec, hasKeyBorders = true, transparencyStyle = KeyboardTransparencyStyle.MINIMAL)
        assertEquals(Color.TRANSPARENT, minimal.getSideDockRailColor())

        // KeyboardWrapperView keeps kb_one_handed_rail background Color.TRANSPARENT
        val inflated = LayoutInflater.from(themedContext).inflate(R.layout.main_keyboard_frame, null, false)
        val wrapper = inflated.findViewById<KeyboardWrapperView>(R.id.keyboard_view_wrapper)
        wrapper.applyOneHandedRailTheme()
        val rail = inflated.findViewById<LinearLayout>(R.id.kb_one_handed_rail)
        assertEquals(Color.TRANSPARENT, (rail.background as ColorDrawable).color)

        // Tools drawer never double-paints MAIN_BACKGROUND
        KeyboardSettingsController.setTransparencyStyle(context, KeyboardTransparencyStyle.OUTLINED)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))
        val overflowPanel = KeyboardOverflowPanelView(themedContext)
        overflowPanel.refreshTools()
        assertEquals(Color.TRANSPARENT, (overflowPanel.background as ColorDrawable).color)

        // Clipboard cards respect Outlined & Minimal transparent fills while 100% Frosted stays opaque
        val outlinedClipBg = ClipboardAdapter.createCardBackground(context, outlined)
        assertEquals(Color.TRANSPARENT, outlinedClipBg.color?.defaultColor)

        val minimalClipBg = ClipboardAdapter.createCardBackground(context, minimal)
        assertEquals(Color.TRANSPARENT, minimalClipBg.color?.defaultColor)

        val opaqueClipBg = ClipboardAdapter.createCardBackground(context, darkFrosted)
        assertEquals(255, Color.alpha(opaqueClipBg.color!!.defaultColor))

        // Emoji delete button follows Outlined / Minimal styles cleanly
        val emojiView = LayoutInflater.from(themedContext).inflate(R.layout.emoji_palettes_view, null, false) as EmojiPalettesView
        val delBtn = emojiView.findViewById<ImageButton>(R.id.kb_emoji_delete_btn)
        assertNotNull(delBtn)
    }

    @Test
    fun `Tools drawer hides MainKeyboardView as INVISIBLE on open, restores VISIBLE on close and dismissImmediate, and handles rapid re-taps`() {
        AndroidSettings.Global.putFloat(context.contentResolver, AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 0f)
        Robolectric.buildService(TestDrawerLatinIME::class.java).create().get()
        val switcher = KeyboardSwitcher.getInstance()
        val inputView = switcher.onCreateInputView(themedContext, false)
        val mainKeyboardView = inputView.findViewById<MainKeyboardView>(R.id.keyboard_view)
        val overflowTools = inputView.findViewById<KeyboardOverflowPanelView>(R.id.kb_overflow_tools_view)
        val wrapper = inputView.findViewById<KeyboardWrapperView>(R.id.keyboard_view_wrapper)

        assertTrue("KeyboardWrapperView must clip children so Tools slides from under strip", wrapper.clipChildren)
        assertEquals(View.VISIBLE, mainKeyboardView.visibility)
        assertEquals(View.GONE, overflowTools.visibility)

        // Open Tools drawer -> MainKeyboardView becomes INVISIBLE (zero bleed-through, exact height preserved)
        switcher.toggleOverflowToolsPanel()
        assertTrue(switcher.isShowingOverflowToolsPanel())
        assertEquals(View.VISIBLE, overflowTools.visibility)
        assertEquals(0f, overflowTools.translationY, 0.001f)
        assertEquals(1f, overflowTools.alpha, 0.001f)
        assertEquals(View.INVISIBLE, mainKeyboardView.visibility)

        // Close Tools drawer synchronously when ANIMATOR_DURATION_SCALE == 0f -> MainKeyboardView restored VISIBLE
        switcher.toggleOverflowToolsPanel()
        assertFalse(switcher.isShowingOverflowToolsPanel())
        assertEquals(View.GONE, overflowTools.visibility)
        assertEquals(View.VISIBLE, mainKeyboardView.visibility)

        // Rapid re-tap open -> dismissImmediate restores VISIBLE cleanly
        switcher.toggleOverflowToolsPanel()
        assertEquals(View.INVISIBLE, mainKeyboardView.visibility)
        switcher.dismissOverflowToolsPanelImmediate()
        assertFalse(switcher.isShowingOverflowToolsPanel())
        assertEquals(View.GONE, overflowTools.visibility)
        assertEquals(View.VISIBLE, mainKeyboardView.visibility)

        // Rapid re-tap during active animation (ANIMATOR_DURATION_SCALE == 1f) stays consistent
        AndroidSettings.Global.putFloat(context.contentResolver, AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1f)
        switcher.toggleOverflowToolsPanel()
        assertTrue(switcher.isShowingOverflowToolsPanel())
        assertEquals(View.INVISIBLE, mainKeyboardView.visibility)
        // Tap to begin close, then immediately tap again mid-close to re-open
        switcher.toggleOverflowToolsPanel()
        assertFalse(switcher.isShowingOverflowToolsPanel())
        assertEquals("MainKeyboardView must remain INVISIBLE while closing to prevent bleed-through", View.INVISIBLE, mainKeyboardView.visibility)
        switcher.toggleOverflowToolsPanel()
        assertTrue("Rapid re-tap mid-close must immediately re-open Tools drawer", switcher.isShowingOverflowToolsPanel())
        assertEquals(View.VISIBLE, overflowTools.visibility)
        assertEquals(View.INVISIBLE, mainKeyboardView.visibility)
        switcher.dismissOverflowToolsPanelImmediate()
        assertEquals(View.VISIBLE, mainKeyboardView.visibility)
    }

    @Test
    fun `KeyboardResizeOverlayView 3-way selector, 0_100 SeekBar, Reset to Frosted 100, and non-overlapping vertical layout in Full Float`() {
        setFullFloatKeyboardEnabled(context, true)
        KeyboardSettingsController.setFloatingAlphaPercent(context, 15)
        KeyboardSettingsController.setTransparencyStyle(context, KeyboardTransparencyStyle.OUTLINED)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))

        val overlay = KeyboardResizeOverlayView(themedContext)
        var alphaCallbacks = 0
        overlay.onFloatingAlphaChanged = { alphaCallbacks++ }
        overlay.refreshVisualState()

        assertEquals(100, overlay.transparencySeekBar.max)
        assertTrue(overlay.outlinedStylePill.isSelected)
        assertFalse("SeekBar must be disabled in Outlined mode", overlay.transparencySeekBar.isEnabled)
        assertEquals("0%", overlay.transparencyValueText.text.toString())

        // Tap Minimal pill
        overlay.minimalStylePill.performClick()
        assertEquals(KeyboardTransparencyStyle.MINIMAL, readTransparencyStyle(context))
        assertTrue(overlay.minimalStylePill.isSelected)
        assertFalse(overlay.transparencySeekBar.isEnabled)
        assertEquals("0%", overlay.transparencyValueText.text.toString())

        // Tap Frosted pill -> SeekBar re-enabled at saved 15%
        overlay.frostedStylePill.performClick()
        assertEquals(KeyboardTransparencyStyle.FROSTED, readTransparencyStyle(context))
        assertTrue(overlay.frostedStylePill.isSelected)
        assertTrue(overlay.transparencySeekBar.isEnabled)
        assertEquals("15%", overlay.transparencyValueText.text.toString())
        assertTrue(alphaCallbacks >= 2)

        // Non-overlapping vertical layout in Full Float (measure & layout)
        val widthSpec = View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY)
        overlay.measure(widthSpec, heightSpec)
        overlay.layout(0, 0, 1000, 640)
        assertTrue(
            "Floating header bottom (${overlay.floatingHeaderRow.bottom}) must not overlap transparency card top (${overlay.transparencyCard.top})",
            overlay.floatingHeaderRow.bottom <= overlay.transparencyCard.top,
        )
        val buttonParent = overlay.resetButton.parent as View
        assertTrue(
            "Transparency card bottom (${overlay.transparencyCard.bottom}) must not overlap Reset/Done row top (${buttonParent.top})",
            overlay.transparencyCard.bottom <= buttonParent.top,
        )

        // Reset restores Frosted + 100%
        overlay.outlinedStylePill.performClick()
        assertEquals(KeyboardTransparencyStyle.OUTLINED, readTransparencyStyle(context))
        overlay.resetGeometryInPlace()
        assertEquals(KeyboardTransparencyStyle.FROSTED, readTransparencyStyle(context))
        assertEquals(100, readFloatingAlphaPercent(context))
        assertTrue(overlay.frostedStylePill.isSelected)
        assertEquals("100%", overlay.transparencyValueText.text.toString())
    }

    @Test
    fun `PredictionQualityRanker and Suggest fix acronym hijacks, everyday prefixes, valid word protection, and 2-letter guard`() {
        val settings = SettingsValuesForSuggestion(false, false)

        fun runSuggest(
            typed: String,
            validWords: Set<String>,
            candidates: List<SuggestedWordInfo>,
            blacklisted: List<String> = emptyList(),
        ): SuggestedWords {
            val facilitator = DictionaryFacilitatorImpl()
            val mainDict = FakeDictionary(
                dictType = Dictionary.TYPE_MAIN,
                locale = Locale.US,
                validWords = validWords,
                suggestionsProvider = { candidates },
            )
            facilitator.configureForUnitTest(Locale.US, mainDict, context)
            for (word in blacklisted) {
                facilitator.removeWord(word)
            }
            facilitator.awaitBlacklistPersistenceForTest()
            val suggest = Suggest(facilitator)
            suggest.setAutoCorrectionThreshold(0.185f)
            return suggest.getSuggestedWords(
                wordComposer = composeWord(typed),
                ngramContext = NgramContext.EMPTY_PREV_WORDS_INFO,
                keyboard = testKeyboard,
                settingsValuesForSuggestion = settings,
                isCorrectionEnabled = true,
                inputStyle = SuggestedWords.INPUT_STYLE_TYPING,
                sequenceNumber = 1,
            )
        }

        val mainRef = FakeDictionary(Dictionary.TYPE_MAIN, Locale.US)
        val emojiRef = FakeDictionary(Dictionary.TYPE_EMOJI, Locale.ENGLISH)
        fun autoCorr(word: String, score: Int) = SuggestedWordInfo(
            word, "", score,
            SuggestedWordInfo.KIND_CORRECTION or SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION,
            mainRef, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE,
        )
        fun completion(word: String, score: Int) = SuggestedWordInfo(
            word, "", score,
            SuggestedWordInfo.KIND_COMPLETION,
            mainRef, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE,
        )

        // 1) doi -> doing outranks DOI, DOI demoted & no-autocorrect
        val doiRes = runSuggest("doi", setOf("DOI", "doing"), listOf(autoCorr("DOI", 1_200_000), completion("doing", 300_000)))
        assertFalse("doi must NEVER auto-correct to DOI", doiRes.mWillAutoCorrect)
        val doiWords = (1 until doiRes.size()).map { doiRes.getWord(it) }
        assertEquals("doing", doiWords.first())
        val doiAcronymInfo = (1 until doiRes.size()).map { doiRes.getInfo(it) }.first { it.mWord == "DOI" }
        assertFalse(doiAcronymInfo.isAppropriateForAutoCorrection)

        // 2) sti -> still, sl/slo -> slow, bri -> bring, wor -> work
        val stiRes = runSuggest("sti", setOf("STI", "still"), listOf(autoCorr("STI", 1_100_000), completion("still", 250_000)))
        assertFalse(stiRes.mWillAutoCorrect)
        assertEquals("still", stiRes.getWord(1))

        val slRes = runSuggest("sl", setOf("SL", "SLP", "slow"), listOf(autoCorr("SL", 1_100_000), autoCorr("SLP", 900_000), completion("slow", 220_000)))
        assertFalse(slRes.mWillAutoCorrect)
        assertEquals("slow", slRes.getWord(1))

        val sloRes = runSuggest("slo", setOf("SLO", "slow"), listOf(autoCorr("SLO", 1_100_000)))
        assertFalse(sloRes.mWillAutoCorrect)
        assertEquals("slow", sloRes.getWord(1))

        val briRes = runSuggest("bri", setOf("BRI", "bring"), listOf(autoCorr("BRI", 1_100_000), completion("bring", 260_000)))
        assertFalse(briRes.mWillAutoCorrect)
        assertEquals("bring", briRes.getWord(1))

        val worRes = runSuggest("wor", setOf("WOR", "work", "word"), listOf(autoCorr("WOR", 1_100_000), completion("work", 280_000), completion("word", 240_000)))
        assertFalse(worRes.mWillAutoCorrect)
        assertEquals("work", worRes.getWord(1))

        // 3) tod -> today outranks God/for without auto-correct hijack
        val todRes = runSuggest("tod", setOf("God", "for", "today"), listOf(autoCorr("God", 1_100_000), autoCorr("for", 950_000), completion("today", 200_000)))
        assertFalse("Ambiguous prefix 'tod' must not hijack Space", todRes.mWillAutoCorrect)
        assertEquals("today", todRes.getWord(1))

        // Capitalized prefix safety-net preserves initial capitalization ("Tod" -> "Today")
        val todCapRes = runSuggest("Tod", setOf("God", "for"), listOf(autoCorr("God", 1_100_000), autoCorr("for", 950_000)))
        assertFalse(todCapRes.mWillAutoCorrect)
        assertEquals("Today", todCapRes.getWord(1))

        // 4) Explicit ALL-CAPS DOI is preserved
        assertTrue(PredictionQualityRanker.isTypedAllCaps("DOI"))
        assertFalse(PredictionQualityRanker.isTypedAllCaps("Doi"))
        assertFalse(PredictionQualityRanker.isTypedAllCaps("I"))
        val capsDoiRes = runSuggest("DOI", setOf("DOI", "doing"), listOf(autoCorr("DOI", 1_200_000), completion("doing", 300_000)))
        assertTrue((0 until capsDoiRes.size()).any { capsDoiRes.getWord(it) == "DOI" })

        // 5) Valid word "Fire" never auto-corrects to "Dire", and "Dire" is demoted below completions & emoji
        val fireEmoji = SuggestedWordInfo(
            "🔥", "", 350_000,
            SuggestedWordInfo.KIND_SHORTCUT or SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION,
            emojiRef, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE,
        )
        val fireRes = runSuggest(
            "Fire",
            setOf("fire", "dire", "fireplace"),
            listOf(autoCorr("Dire", 1_400_000), completion("Fireplace", 400_000), fireEmoji),
        )
        assertFalse("Valid word 'Fire' must NEVER auto-correct to 'Dire'", fireRes.mWillAutoCorrect)
        val fireOrder = (1 until fireRes.size()).map { fireRes.getWord(it) }
        val fireplaceIdx = fireOrder.indexOf("Fireplace")
        val emojiIdx = fireOrder.indexOf("🔥")
        val direIdx = fireOrder.indexOf("Dire")
        assertTrue("Expected Fireplace in $fireOrder", fireplaceIdx >= 0)
        assertTrue("Expected 🔥 in $fireOrder", emojiIdx >= 0)
        assertTrue("Expected Dire demoted below Fireplace ($fireplaceIdx vs $direIdx)", direIdx < 0 || fireplaceIdx < direIdx)
        assertTrue("Expected Dire demoted below 🔥 ($emojiIdx vs $direIdx)", direIdx < 0 || emojiIdx < direIdx)

        // 6) 2-letter "Hy" never auto-corrects to "By" while "im" -> "I'm" and "dont" -> "don't" still auto-correct
        val hyRes = runSuggest("Hy", setOf("by"), listOf(autoCorr("By", 1_400_000)))
        assertFalse("2-letter non-contraction 'Hy' must NEVER auto-correct to 'By'", hyRes.mWillAutoCorrect)
        assertTrue("'By' remains tappable in the strip", (1 until hyRes.size()).any { itWord -> hyRes.getWord(itWord) == "By" })

        val imRes = runSuggest("im", setOf("I'm"), emptyList())
        assertTrue("'im' -> \"I'm\" must still auto-correct", imRes.mWillAutoCorrect)
        assertEquals("I'm", imRes.getWord(1))

        val dontRes = runSuggest("dont", setOf("don't"), emptyList())
        assertTrue("'dont' -> \"don't\" must still auto-correct", dontRes.mWillAutoCorrect)
        assertEquals("don't", dontRes.getWord(1))

        // 7) Emoji for "fire" never auto-corrects
        val fireEmojiOnly = runSuggest("fire", setOf("fire"), listOf(fireEmoji))
        assertFalse(fireEmojiOnly.mWillAutoCorrect)
        assertTrue((0 until fireEmojiOnly.size()).any { fireEmojiOnly.getWord(it) == "🔥" })

        // 8) Blacklisted safety-net word remains suppressed
        val blacklistedTod = runSuggest("tod", setOf("God"), listOf(completion("God", 900_000)), blacklisted = listOf("today"))
        assertTrue(
            "Blacklisted 'today' must remain suppressed even from safety-net",
            (0 until blacklistedTod.size()).none { blacklistedTod.getWord(it).equals("today", ignoreCase = true) },
        )
    }

    @Test
    fun `shift and active icon contrast floor lifts dark accent #345782 on #25272C to at least 4_5 WCAG contrast`() {
        val darkAccent = 0xFF345782.toInt()
        val darkFunctionalSurface = 0xFF25272C.toInt()
        val rawContrast = ColorUtils.calculateContrast(darkAccent, darkFunctionalSurface)
        assertTrue("Precondition: raw #345782 on #25272C is below 4.5:1 (was $rawContrast)", rawContrast < 4.5)

        val lifted = OneUiKeyboardPalettes.liftAccentForSurface(darkAccent, darkFunctionalSurface, minContrast = 4.5)
        val liftedContrast = ColorUtils.calculateContrast(lifted, darkFunctionalSurface)
        assertTrue("Lifted accent contrast must be >= 4.5:1 (was $liftedContrast)", liftedContrast >= 4.5)

        // Preserves blue hue closely
        val rawHsl = FloatArray(3)
        val liftedHsl = FloatArray(3)
        ColorUtils.colorToHSL(darkAccent, rawHsl)
        ColorUtils.colorToHSL(lifted, liftedHsl)
        assertEquals("Hue must be preserved when lifting lightness", rawHsl[0], liftedHsl[0], 5f)

        // End-to-end through CustomThemeColors.toPaletteSpec() and OneUiKeyboardColors
        val custom = CustomThemeColors.DEFAULT.copy(
            surface = 0xFF14161A.toInt(),
            functionalKey = darkFunctionalSurface,
            accent = darkAccent,
        )
        val spec = custom.toPaletteSpec()
        assertTrue(ColorUtils.calculateContrast(spec.activeShiftIcon, darkFunctionalSurface) >= 4.5)
        assertTrue(ColorUtils.calculateContrast(spec.suggestionAutoCorrectText, spec.stripBackground) >= 4.5)

        val colors = OneUiKeyboardColors(context, spec, hasKeyBorders = true)
        assertTrue(ColorUtils.calculateContrast(colors.get(ColorType.SHIFT_KEY_ICON), darkFunctionalSurface) >= 4.5)
        assertTrue(ColorUtils.calculateContrast(colors.get(ColorType.EMOJI_CATEGORY_SELECTED), spec.stripBackground) >= 4.5)
        assertTrue(ColorUtils.calculateContrast(colors.get(ColorType.CLIPBOARD_PIN), spec.stripBackground) >= 4.5)
        assertTrue(ColorUtils.calculateContrast(colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND), spec.stripBackground) >= 4.5)
    }

    class TestDrawerLatinIME : LatinIME() {
        override fun enableHardwareAcceleration(): Boolean = false
        override fun isInputViewShown(): Boolean = true
        override fun hasSuggestionStripView(): Boolean = true
        override fun setNeutralSuggestionStrip() {}
    }
}
