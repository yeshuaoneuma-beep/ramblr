// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.Event
import helium314.keyboard.event.InputTransaction
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.keyboard_parser.getEmojiKeyDimensions
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.CapsMode
import helium314.keyboard.latin.DictionaryFacilitatorImpl
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.NgramContext
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.Suggest
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.WordComposer
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.inputlogic.InputLogic
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.settings.setFullFloatKeyboardEnabled
import helium314.keyboard.latin.suggestions.SuggestionStripViewAccessor
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.ToolbarKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class K25CToolsEmojiAndSmartPunctuationTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context
    private lateinit var testKeyboard: Keyboard

    private class FakeLatinIME : LatinIME() {
        var fakeInputConnection: InputConnection? = null
        var fakeEditorInfo: EditorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

        override fun getCurrentInputConnection(): InputConnection? = fakeInputConnection
        override fun getCurrentInputEditorInfo(): EditorInfo = fakeEditorInfo
    }

    private class InMemoryInputConnection(initialText: String) : BaseInputConnection(View(RuntimeEnvironment.getApplication()), true) {
        private val buffer = SpannableStringBuilder(initialText)
        init {
            setSelection(buffer.length, buffer.length)
        }
        override fun getEditable(): Editable = buffer
        val text: String get() = buffer.toString()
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

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        File(DeviceProtectedUtils.getFilesDir(context), "blacklists").deleteRecursively()
        KeyboardOverflowToolsRegistry.clearExtensionTools()
        Settings.init(context)
        AccessibilityUtils.init(context)
        AudioAndHapticFeedbackManager.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        RichInputMethodManager.init(context)
        val textEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(textEditor, false, context.packageName),
        )
        themedContext = ContextThemeWrapper(context, KeyboardTheme.getKeyboardTheme(context).mStyleId)
        val builder = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), null)
        builder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        builder.setKeyboardGeometry(1080, 600)
        testKeyboard = builder.build().getKeyboard(KeyboardElement.EMOJI_SMILEYS)
    }

    @After
    fun tearDown() {
        KeyboardOverflowToolsRegistry.clearExtensionTools()
        File(DeviceProtectedUtils.getFilesDir(context), "blacklists").deleteRecursively()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private fun View.allViews(): Sequence<View> = sequence {
        yield(this@allViews)
        if (this@allViews is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).allViews())
        }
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

    // ---- WORKSTREAM 1: OverflowToolsLayoutStore & KeyboardOverflowPanelView '+' editor ----

    @Test
    fun `OverflowToolsLayoutStore supports remove, add back, reorder, settings lock, persistence, and Reset`() {
        val defaults = KeyboardOverflowToolsRegistry.getAllTools()
        val initial = OverflowToolsLayoutStore.resolve(context)
        assertEquals(defaults.map { it.id }, initial.activeTools.map { it.id })
        assertTrue(initial.hiddenTools.isEmpty())

        // Settings is strictly non-removable
        assertFalse(OverflowToolsLayoutStore.isRemovable("settings"))
        assertFalse(OverflowToolsLayoutStore.removeTool(context, "settings"))
        assertTrue(OverflowToolsLayoutStore.getActiveTools(context).any { it.id == "settings" })

        // Even corrupted saved pref omitting "settings" always restores "settings" in activeTools
        val forced = OverflowToolsLayoutStore.resolveFromSerialized("undo,redo|hidden:settings,ai_polish")
        assertTrue(forced.activeTools.any { it.id == "settings" })
        assertFalse(forced.hiddenTools.any { it.id == "settings" })

        // Remove two tools -> move to Available/hidden & persist across reload
        assertTrue(OverflowToolsLayoutStore.removeTool(context, "undo"))
        assertTrue(OverflowToolsLayoutStore.removeTool(context, "redo"))
        val afterRemove = OverflowToolsLayoutStore.resolve(context)
        assertFalse(afterRemove.activeTools.any { it.id == "undo" })
        assertFalse(afterRemove.activeTools.any { it.id == "redo" })
        assertEquals(listOf("undo", "redo"), afterRemove.hiddenTools.map { it.id })

        // Reorder first active tool to index 2 -> persists across reload
        val firstId = afterRemove.activeTools[0].id
        assertTrue(OverflowToolsLayoutStore.reorderTool(context, 0, 2))
        assertEquals(firstId, OverflowToolsLayoutStore.getActiveTools(context)[2].id)

        // Add "undo" back from Available buttons
        assertTrue(OverflowToolsLayoutStore.addTool(context, "undo"))
        val afterAdd = OverflowToolsLayoutStore.resolve(context)
        assertTrue(afterAdd.activeTools.any { it.id == "undo" })
        assertEquals(listOf("redo"), afterAdd.hiddenTools.map { it.id })

        // Customize toolbar keys too, then Reset restores BOTH drawer AND top toolbar to defaults
        KeyboardSettingsController.setToolbarKeys(context, listOf(ToolbarKey.UNDO, ToolbarKey.REDO))
        assertEquals(listOf(ToolbarKey.UNDO, ToolbarKey.REDO), KeyboardSettingsController.getToolbarKeys(context))

        OverflowToolsLayoutStore.resetToDefaults(context)
        val afterReset = OverflowToolsLayoutStore.resolve(context)
        assertEquals(defaults.map { it.id }, afterReset.activeTools.map { it.id })
        assertTrue(afterReset.hiddenTools.isEmpty())
        assertEquals(
            listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE),
            KeyboardSettingsController.getToolbarKeys(context),
        )
    }

    @Test
    fun `KeyboardOverflowPanelView inline Edit Tools mode removes, adds back, resets, exits on Done, and resets on dismiss`() {
        val panel = KeyboardOverflowPanelView(themedContext)
        panel.refreshTools()

        assertFalse(panel.isToolsEditMode)
        assertEquals(Color.TRANSPARENT, (panel.background as ColorDrawable).color)
        assertEquals(2, panel.getPageCount()) // 11 default tools + 1 '+' tile = 12 tiles -> 2 pages

        // Enter Edit Tools mode
        panel.enterEditMode()
        assertTrue(panel.isToolsEditMode)
        assertEquals(Color.TRANSPARENT, (panel.background as ColorDrawable).color)
        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.kb_overflow_edit_container).visibility)

        // Removable tool has red '-' badge; "settings" does NOT
        assertNotNull(panel.findViewWithTag<View>("edit_remove_undo"))
        assertNull(panel.findViewWithTag<View>("edit_remove_settings"))

        // Tap removable tool ("undo") -> moves into Available buttons tray
        panel.findViewWithTag<View>("edit_active_undo").performClick()
        assertFalse(OverflowToolsLayoutStore.getActiveTools(context).any { it.id == "undo" })
        val availChip = panel.findViewWithTag<View>("edit_available_undo")
        assertNotNull(availChip)

        // Tap Available chip -> adds "undo" right back into active drawer
        availChip.performClick()
        assertTrue(OverflowToolsLayoutStore.getActiveTools(context).any { it.id == "undo" })
        assertNull(panel.findViewWithTag<View>("edit_available_undo"))

        // Remove "redo" and customize toolbar, then tap Reset button
        panel.findViewWithTag<View>("edit_active_redo").performClick()
        KeyboardSettingsController.setToolbarKeys(context, listOf(ToolbarKey.UNDO))
        panel.findViewById<View>(R.id.kb_overflow_edit_reset_btn).performClick()
        assertTrue(OverflowToolsLayoutStore.getHiddenTools(context).isEmpty())
        assertEquals(
            listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE),
            KeyboardSettingsController.getToolbarKeys(context),
        )

        // Tap Done button -> exits Edit Tools mode back to normal drawer
        panel.findViewById<View>(R.id.kb_overflow_edit_done_btn).performClick()
        assertFalse(panel.isToolsEditMode)
        assertEquals(View.GONE, panel.findViewById<View>(R.id.kb_overflow_edit_container).visibility)

        // Dismissing drawer ALWAYS resets isToolsEditMode = false
        panel.enterEditMode()
        assertTrue(panel.isToolsEditMode)
        panel.visibility = View.GONE
        assertFalse(panel.isToolsEditMode)
    }

    // ---- WORKSTREAM 2: EmojiSizeTier & EmojiParser.getEmojiKeyDimensions ----

    @Test
    fun `EmojiSizeTier persists all four tiers and scales EmojiParser dimensions safely across modes`() {
        assertEquals(EmojiSizeTier.DEFAULT, KeyboardSettingsController.getEmojiSizeTier(context))

        val widthsByTier = mutableMapOf<EmojiSizeTier, Float>()
        val heightsByTier = mutableMapOf<EmojiSizeTier, Float>()
        val dummyParams = KeyboardParams()

        // Docked mode: monotonic scaling Small < Default < Large < XL
        setFloatingKeyboardEnabled(context, false)
        for (tier in EmojiSizeTier.entries) {
            KeyboardSettingsController.setEmojiSizeTier(context, tier)
            assertEquals(tier, KeyboardSettingsController.getEmojiSizeTier(context))
            Settings.getInstance().loadSettings(
                context,
                Locale.US,
                InputAttributes(EditorInfo(), false, context.packageName),
            )
            val (w, h) = getEmojiKeyDimensions(dummyParams, context)
            widthsByTier[tier] = w
            heightsByTier[tier] = h
        }
        assertTrue(widthsByTier[EmojiSizeTier.SMALL]!! < widthsByTier[EmojiSizeTier.DEFAULT]!!)
        assertTrue(widthsByTier[EmojiSizeTier.DEFAULT]!! < widthsByTier[EmojiSizeTier.LARGE]!!)
        assertTrue(widthsByTier[EmojiSizeTier.LARGE]!! < widthsByTier[EmojiSizeTier.XL]!!)
        assertTrue(heightsByTier[EmojiSizeTier.SMALL]!! < heightsByTier[EmojiSizeTier.DEFAULT]!!)
        assertTrue(heightsByTier[EmojiSizeTier.DEFAULT]!! < heightsByTier[EmojiSizeTier.LARGE]!!)

        // Compact Floating mode at XL: safely clamps so at least 4-5 columns fit and rows fit vertically
        setFloatingKeyboardEnabled(context, true)
        KeyboardSettingsController.setEmojiSizeTier(context, EmojiSizeTier.XL)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )
        val compactSv = Settings.getValues()
        assertTrue(compactSv.isCompactWidthMode())
        val compactActiveWidth = ResourceUtils.getKeyboardWidth(context, compactSv).toFloat()
        val (compactW, compactH) = getEmojiKeyDimensions(dummyParams, context)
        val fittingCols = compactActiveWidth / compactW
        assertTrue("Expected at least 4.5 columns in compact mode at XL, got $fittingCols", fittingCols >= 4.5f)
        val secondaryH = ResourceUtils.getSecondaryKeyboardHeight(context.resources, compactSv).toFloat()
        assertTrue("Cell height $compactH must not clip vertically inside $secondaryH", compactH < secondaryH * 0.45f)

        // Full Float mode at XL also scales cleanly
        setFullFloatKeyboardEnabled(context, true)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )
        val fullFloatWidth = ResourceUtils.getKeyboardWidth(context, Settings.getValues()).toFloat()
        val (fullW, fullH) = getEmojiKeyDimensions(dummyParams, context)
        assertTrue("Full float must fit >= 5 columns at XL", fullFloatWidth / fullW >= 5.0f)
        assertTrue(fullH > 0f)
    }

    // ---- WORKSTREAM 3A: Expanded Word-to-Emoji Suggestions & Never Auto-Corrects ----

    @Test
    fun `EmojiWordSuggestionMap maps everyday words and DictionaryFacilitatorImpl never marks emojis for auto-correction`() {
        assertEquals(listOf("👑", "👸"), EmojiWordSuggestionMap.lookup("queen"))
        assertEquals(listOf("👑", "👸"), EmojiWordSuggestionMap.lookup("QUEEN"))
        assertEquals(listOf("👑", "🤴"), EmojiWordSuggestionMap.lookup("king"))
        assertEquals(listOf("👑"), EmojiWordSuggestionMap.lookup("crown"))
        assertEquals(listOf("❤️", "🥰"), EmojiWordSuggestionMap.lookup("love"))
        assertEquals(listOf("☕"), EmojiWordSuggestionMap.lookup("coffee"))
        assertEquals(listOf("🙏"), EmojiWordSuggestionMap.lookup("pray"))
        assertEquals(listOf("🙏", "✨"), EmojiWordSuggestionMap.lookup("bless"))
        assertEquals(listOf("🌙", "😴"), EmojiWordSuggestionMap.lookup("goodnight"))
        assertEquals(listOf("🐐"), EmojiWordSuggestionMap.lookup("goat"))
        assertEquals(listOf("💯"), EmojiWordSuggestionMap.lookup("100"))
        assertTrue(EmojiWordSuggestionMap.lookup("nonexistentwordxyz").isEmpty())

        val fakeMain = FakeDictionary(
            dictType = Dictionary.TYPE_MAIN,
            locale = Locale.US,
            validWords = setOf("queen", "queens"),
            suggestionsProvider = { typed ->
                if (typed.equals("queen", ignoreCase = true)) {
                    listOf(
                        SuggestedWordInfo(
                            "queen",
                            "",
                            500_000,
                            SuggestedWordInfo.KIND_CORRECTION,
                            Dictionary.DICTIONARY_USER_SHORTCUT,
                            SuggestedWordInfo.NOT_AN_INDEX,
                            SuggestedWordInfo.NOT_A_CONFIDENCE,
                        ),
                        SuggestedWordInfo(
                            "queens",
                            "",
                            450_000,
                            SuggestedWordInfo.KIND_CORRECTION,
                            Dictionary.DICTIONARY_USER_SHORTCUT,
                            SuggestedWordInfo.NOT_AN_INDEX,
                            SuggestedWordInfo.NOT_A_CONFIDENCE,
                        ),
                    )
                } else emptyList()
            },
        )

        val facilitator = DictionaryFacilitatorImpl()
        facilitator.configureForUnitTest(Locale.US, fakeMain, context)

        // When mSuggestEmojis == true -> injects 👑 and 👸 with KIND_CORRECTION ONLY
        KeyboardSettingsController.setSuggestEmojisEnabled(context, true)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, context.packageName),
        )
        val results = facilitator.getSuggestionResults(
            ComposedData(InputPointers(1), false, "queen"),
            NgramContext.EMPTY_PREV_WORDS_INFO,
            testKeyboard,
            SettingsValuesForSuggestion(true, false),
            Suggest.SESSION_ID_TYPING,
            SuggestedWords.INPUT_STYLE_TYPING,
        )
        val crownInfo = results.firstOrNull { it.mWord == "👑" }
        assertNotNull("Expected 👑 to be injected for 'queen'", crownInfo)
        assertEquals(SuggestedWordInfo.KIND_CORRECTION, crownInfo!!.mKindAndFlags)
        assertFalse(crownInfo.isAppropriateForAutoCorrection)
        assertFalse(crownInfo.isKindOf(SuggestedWordInfo.KIND_SHORTCUT))
        assertFalse(crownInfo.isKindOf(SuggestedWordInfo.KIND_WHITELIST))

        // Suggest NEVER marks any emoji candidate for auto-correction on Space
        val suggest = Suggest(facilitator)
        val suggestedWords = suggest.getSuggestedWords(
            composeWord("queen"),
            NgramContext.EMPTY_PREV_WORDS_INFO,
            testKeyboard,
            SettingsValuesForSuggestion(true, false),
            true,
            SuggestedWords.INPUT_STYLE_TYPING,
            SuggestedWords.NOT_A_SEQUENCE_NUMBER,
        )
        assertFalse("Emoji suggestions must NEVER trigger auto-correct on Space", suggestedWords.mWillAutoCorrect)

        // When mSuggestEmojis == false -> no mapped emojis injected
        KeyboardSettingsController.setSuggestEmojisEnabled(context, false)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, context.packageName),
        )
        val disabledResults = facilitator.getSuggestionResults(
            ComposedData(InputPointers(1), false, "queen"),
            NgramContext.EMPTY_PREV_WORDS_INFO,
            testKeyboard,
            SettingsValuesForSuggestion(true, false),
            Suggest.SESSION_ID_TYPING,
            SuggestedWords.INPUT_STYLE_TYPING,
        )
        assertNull(disabledResults.firstOrNull { it.mWord == "👑" })
    }

    // ---- WORKSTREAM 3B: Snappier Suggestion Delay ----

    @Test
    fun `config_delay_in_milliseconds_to_update_suggestions is tightened to 25ms`() {
        assertEquals(
            25,
            context.resources.getInteger(R.integer.config_delay_in_milliseconds_to_update_suggestions),
        )
    }

    // ---- WORKSTREAM 3C: Smart '?' Punctuation Advisor & InputLogic Space Absorption ----

    @Test
    fun `SmartPunctuationAdvisor detects interrogatives, rejects statements, and stays OFF in sensitive and non-text fields`() {
        // Interrogatives -> true
        val questions = listOf(
            "are they done ",
            "is he coming ",
            "what time ",
            "did you ",
            "can we ",
            "how are you ",
            "where are you",
            "when is it ",
            "why did that happen ",
            "who is there ",
            "have you eaten ",
            "do you want coffee ",
            "would you mind ",
            "could you help ",
            "will you join ",
            "should i go ",
            "what's up ",
            "aren't you coming ",
            "am i late ",
            "you're coming, right ",
            "pretty nice, huh ",
            "hey, did you see that ",
            "Good morning. Are they done ",
        )
        for (q in questions) {
            assertTrue("Expected question for '$q'", SmartPunctuationAdvisor.isLikelyQuestion(q))
        }

        // Statements, single words, and already-punctuated clauses -> false
        val nonQuestions = listOf(
            "",
            "   ",
            "hello",
            "what",
            "they are done",
            "they are done ",
            "i am happy ",
            "are they done?",
            "are they done? ",
            "are they done.",
            "is he coming!",
            "are they done\n",
        )
        for (s in nonQuestions) {
            assertFalse("Expected non-question for '$s'", SmartPunctuationAdvisor.isLikelyQuestion(s))
        }

        // Allowed in standard text editor
        assertTrue(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }))

        // Strictly OFF in sensitive / password / PIN / OTP / no-learning / URL / email / number / phone editors
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(null))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hintText = "Enter 6-digit OTP code"
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }))
        assertFalse(SmartPunctuationAdvisor.isAllowedForEditor(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_PHONE
        }))
    }

    @Test
    fun `picking smart question chip after trailing space absorbs space to produce exact question mark with mWillAutoCorrect false`() {
        val normalEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

        // Injecting '?' when next-word predictions exist puts '?' at index 2 with mWillAutoCorrect == false
        val pred0 = SuggestedWordInfo(
            "yet", "", 200, SuggestedWordInfo.KIND_PREDICTION,
            Dictionary.DICTIONARY_USER_SHORTCUT, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE,
        )
        val pred1 = SuggestedWordInfo(
            "with", "", 180, SuggestedWordInfo.KIND_PREDICTION,
            Dictionary.DICTIONARY_USER_SHORTCUT, SuggestedWordInfo.NOT_AN_INDEX, SuggestedWordInfo.NOT_A_CONFIDENCE,
        )
        val basePredictions = SuggestedWords(
            arrayListOf(pred0, pred1), null, null, false, false, false,
            SuggestedWords.INPUT_STYLE_PREDICTION, SuggestedWords.NOT_A_SEQUENCE_NUMBER,
        )
        val injected = SmartPunctuationAdvisor.injectSmartQuestionChip(basePredictions, "are they done ", normalEditor)
        assertNotNull(injected)
        assertFalse(injected!!.mWillAutoCorrect)
        assertEquals(3, injected.size())
        assertEquals("yet", injected.getWord(0))
        assertEquals("with", injected.getWord(1))
        assertEquals("?", injected.getWord(2))
        assertTrue(SmartPunctuationAdvisor.isSmartPunctuationChip(injected.getInfo(2)))

        // Empty predictions fallback returns ["?", ".", "!"] with mWillAutoCorrect == false
        val fallback = SmartPunctuationAdvisor.injectSmartQuestionChip(null, "are they done ", normalEditor)
        assertNotNull(fallback)
        assertFalse(fallback!!.mWillAutoCorrect)
        assertEquals(listOf("?", ".", "!"), (0 until fallback.size()).map { fallback.getWord(it) })

        // End-to-end InputLogic.onPickSuggestionManually absorbs trailing space after "are they done " -> "are they done?"
        val service = Robolectric.buildService(FakeLatinIME::class.java).create().get()
        val ic = InMemoryInputConnection("are they done ")
        service.fakeInputConnection = ic
        service.fakeEditorInfo = normalEditor

        var neutralStripCalled = false
        val accessor = object : SuggestionStripViewAccessor {
            override fun setNeutralSuggestionStrip() {
                neutralStripCalled = true
            }
            override fun showSuggestionStrip() = Unit
            override fun setSuggestions(suggestedWords: SuggestedWords) = Unit
        }
        val inputLogic = InputLogic(service, accessor, DictionaryFacilitatorImpl())
        val sv = Settings.getValues()
        inputLogic.startInput(null, sv)
        inputLogic.setSuggestedWords(injected)

        val questionChip = injected.getInfo(2)
        val tx = inputLogic.onPickSuggestionManually(
            sv,
            questionChip,
            CapsMode.OFF,
            "Latn",
            service.mHandler,
        )

        assertEquals("are they done?", ic.text)
        assertTrue(neutralStripCalled)
        assertEquals(InputTransaction.SHIFT_UPDATE_NOW, tx.requiredShiftUpdate)
        assertTrue(inputLogic.mSuggestedWords.isEmpty)
    }
}
