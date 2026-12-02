// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.DictionaryFacilitatorImpl
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.NgramContext
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.Suggest
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.WordComposer
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.CoordinateUtils
import helium314.keyboard.latin.common.InputPointers
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.DeviceProtectedUtils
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
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class K25SuggestionsAndBlacklistTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context
    private lateinit var testKeyboard: Keyboard

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        File(DeviceProtectedUtils.getFilesDir(context), "blacklists").deleteRecursively()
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
        themedContext = ContextThemeWrapper(context, KeyboardTheme.getKeyboardTheme(context).mStyleId)
        val builder = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), null)
        builder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        builder.setKeyboardGeometry(1080, 600)
        testKeyboard = builder.build().getKeyboard(KeyboardElement.EMOJI_SMILEYS)
    }

    @After
    fun tearDown() {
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
    fun `ContractionRanker maps all 37 unambiguous English contractions with crisp casing and excludes real words`() {
        val expectedMappings = mapOf(
            "im" to "I'm",
            "ive" to "I've",
            "dont" to "don't",
            "cant" to "can't",
            "wont" to "won't",
            "didnt" to "didn't",
            "doesnt" to "doesn't",
            "isnt" to "isn't",
            "arent" to "aren't",
            "wasnt" to "wasn't",
            "werent" to "weren't",
            "havent" to "haven't",
            "hasnt" to "hasn't",
            "hadnt" to "hadn't",
            "couldnt" to "couldn't",
            "wouldnt" to "wouldn't",
            "shouldnt" to "shouldn't",
            "youre" to "you're",
            "youve" to "you've",
            "youll" to "you'll",
            "theyve" to "they've",
            "theyre" to "they're",
            "theyll" to "they'll",
            "weve" to "we've",
            "thats" to "that's",
            "whats" to "what's",
            "whos" to "who's",
            "heres" to "here's",
            "theres" to "there's",
            "hes" to "he's",
            "shes" to "she's",
            "itll" to "it'll",
            "aint" to "ain't",
            "yall" to "y'all",
            "shouldve" to "should've",
            "couldve" to "could've",
            "wouldve" to "would've",
        )
        assertEquals(37, expectedMappings.size)

        for ((raw, expected) in expectedMappings) {
            assertEquals("Failed for '$raw' (en-US)", expected, ContractionRanker.suggest(raw, Locale.US))
            assertEquals("Failed for '$raw' (en-GB)", expected, ContractionRanker.suggest(raw, Locale.UK))
        }

        // Crisp casing rules
        assertEquals("I'm", ContractionRanker.suggest("im", Locale.US))
        assertEquals("I'm", ContractionRanker.suggest("Im", Locale.US))
        assertEquals("I'm", ContractionRanker.suggest("IM", Locale.US))
        assertEquals("I've", ContractionRanker.suggest("ive", Locale.US))
        assertEquals("I've", ContractionRanker.suggest("Ive", Locale.US))
        assertEquals("I'VE", ContractionRanker.suggest("IVE", Locale.US))
        assertEquals("don't", ContractionRanker.suggest("dont", Locale.US))
        assertEquals("Don't", ContractionRanker.suggest("Dont", Locale.US))
        assertEquals("DON'T", ContractionRanker.suggest("DONT", Locale.US))
        assertEquals("Can't", ContractionRanker.suggest("Cant", Locale.US))
        assertEquals("CAN'T", ContractionRanker.suggest("CANT", Locale.US))

        // Real-word collisions MUST strictly be excluded
        val forbidden = listOf("ill", "were", "hell", "well", "shed", "wed", "lets", "its", "id", "shell")
        for (word in forbidden) {
            assertNull("Real word '$word' must NEVER map to a contraction", ContractionRanker.suggest(word, Locale.US))
            assertNull(
                "Capitalized real word '${word.replaceFirstChar { it.uppercase() }}' must NEVER map",
                ContractionRanker.suggest(word.replaceFirstChar { it.uppercase() }, Locale.US),
            )
            assertNull(
                "Uppercase real word '${word.uppercase()}' must NEVER map",
                ContractionRanker.suggest(word.uppercase(), Locale.US),
            )
        }

        // Non-English locales MUST return null
        assertNull(ContractionRanker.suggest("dont", Locale.FRENCH))
        assertNull(ContractionRanker.suggest("im", Locale.GERMAN))
        assertNull(ContractionRanker.suggest("dont", null))
    }

    @Test
    fun `contraction promotion preserves raw typed word and enables auto-correction unless blacklisted or blocked`() {
        val facilitator = DictionaryFacilitatorImpl()
        val mainDict = FakeDictionary(Dictionary.TYPE_MAIN, Locale.US, validWords = setOf("don't", "I'm"))
        facilitator.configureForUnitTest(Locale.US, mainDict, context)

        val suggest = Suggest(facilitator)
        suggest.setAutoCorrectionThreshold(0.185f)

        val composer = composeWord("dont")
        val settings = SettingsValuesForSuggestion(
            /* blockPotentiallyOffensive = */ false,
            /* spaceAwareGesture = */ false,
        )
        val result = suggest.getSuggestedWords(
            wordComposer = composer,
            ngramContext = NgramContext.EMPTY_PREV_WORDS_INFO,
            keyboard = testKeyboard,
            settingsValuesForSuggestion = settings,
            isCorrectionEnabled = true,
            inputStyle = SuggestedWords.INPUT_STYLE_TYPING,
            sequenceNumber = 1,
        )

        assertTrue("Promoted contraction must allow auto-correct on Space", result.mWillAutoCorrect)
        assertEquals("Raw typed word must remain intact in typed slot", "dont", result.mTypedWordInfo?.mWord)
        assertEquals("Top correction must be don't", "don't", result.getWord(1))
        assertTrue(result.getInfo(1).isKindOf(SuggestedWordInfo.KIND_CORRECTION))
        assertTrue(result.getInfo(1).isAppropriateForAutoCorrection)

        // Batch mode must NOT promote contractions
        val batchData = ComposedData(InputPointers(1), true, "dont")
        val batchResults = facilitator.getSuggestionResults(
            batchData,
            NgramContext.EMPTY_PREV_WORDS_INFO,
            testKeyboard,
            settings,
            0,
            SuggestedWords.INPUT_STYLE_TAIL_BATCH,
        )
        assertTrue(batchResults.none { it.mWord == "don't" })

        // Blacklisting "don't" suppresses contraction promotion
        facilitator.removeWord("Don't")
        facilitator.awaitBlacklistPersistenceForTest()
        val afterBlacklist = facilitator.getSuggestionResults(
            ComposedData(InputPointers(1), false, "dont"),
            NgramContext.EMPTY_PREV_WORDS_INFO,
            testKeyboard,
            settings,
            0,
            SuggestedWords.INPUT_STYLE_TYPING,
        )
        assertTrue("Blacklisted contraction must not be promoted", afterBlacklist.none { it.mWord.equals("don't", ignoreCase = true) })
    }

    @Test
    fun `blacklist is thread-safe, case-insensitive, works without mainDict, and persists across reloads`() {
        // Seed a legacy mixed-case blacklist file before loading facilitator
        val blacklistDir = File(DeviceProtectedUtils.getFilesDir(context), "blacklists").apply { mkdirs() }
        File(blacklistDir, "${Locale.US.toLanguageTag()}.txt").writeText("LegacyBadWord\n  MixedCase  \n")

        val facilitator = DictionaryFacilitatorImpl()
        // Intentionally pass mainDict = null to verify removeWord never returns early when mainDict is null!
        facilitator.configureForUnitTest(Locale.US, null, context)

        assertTrue(facilitator.isWordBlacklisted("legacybadword"))
        assertTrue(facilitator.isWordBlacklisted("LEGACYBADWORD"))
        assertTrue(facilitator.isWordBlacklisted("mixedcase"))

        // Concurrent thread-safe additions
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(20)
        for (i in 0 until 20) {
            pool.execute {
                try {
                    facilitator.removeWord("SpamWord$i")
                } finally {
                    latch.countDown()
                }
            }
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        pool.shutdown()
        facilitator.awaitBlacklistPersistenceForTest()

        for (i in 0 until 20) {
            assertTrue("Expected spamword$i blacklisted", facilitator.isWordBlacklisted("spamword$i"))
            assertTrue("Expected SPAMWORD$i blacklisted", facilitator.isWordBlacklisted("SPAMWORD$i"))
        }

        // Reload in a brand-new DictionaryFacilitatorImpl and verify persistence + filtering
        val reloaded = DictionaryFacilitatorImpl()
        val fakeMain = FakeDictionary(
            dictType = Dictionary.TYPE_MAIN,
            locale = Locale.US,
            validWords = setOf("SpamWord5", "hello"),
            suggestionsProvider = {
                listOf(
                    SuggestedWordInfo("SpamWord5", "", 900_000, SuggestedWordInfo.KIND_CORRECTION, Dictionary.DICTIONARY_HARDCODED, 0, 0),
                    SuggestedWordInfo("hello", "", 500_000, SuggestedWordInfo.KIND_CORRECTION, Dictionary.DICTIONARY_HARDCODED, 0, 0),
                )
            },
        )
        reloaded.configureForUnitTest(Locale.US, fakeMain, context)

        assertTrue(reloaded.isWordBlacklisted("spamword5"))
        assertFalse("Blacklisted word must fail isValidSpellingWord", reloaded.isValidSpellingWord("SpamWord5"))
        assertTrue(reloaded.isValidSpellingWord("hello"))

        val results = reloaded.getSuggestionResults(
            ComposedData(InputPointers(1), false, "hel"),
            NgramContext.EMPTY_PREV_WORDS_INFO,
            testKeyboard,
            SettingsValuesForSuggestion(false, false),
            0,
            SuggestedWords.INPUT_STYLE_TYPING,
        )
        assertTrue("Blacklisted word must be filtered out of suggestions", results.none { it.mWord.equals("SpamWord5", ignoreCase = true) })
        assertTrue(results.any { it.mWord == "hello" })

        // removeFromBlacklist clears case-insensitively
        reloaded.removeFromBlacklistForTest("SPAMWORD5")
        assertFalse(reloaded.isWordBlacklisted("spamword5"))
        assertTrue(reloaded.isValidSuggestionWord("SpamWord5"))
    }

    @Test
    fun `emoji dictionary suggestions never trigger auto-correction and toggle updates usesSameSettings live`() {
        val facilitator = DictionaryFacilitatorImpl()
        val emojiSource = FakeDictionary(Dictionary.TYPE_EMOJI, Locale.ENGLISH)
        val mainWithEmojiCandidate = FakeDictionary(
            dictType = Dictionary.TYPE_MAIN,
            locale = Locale.US,
            validWords = setOf("fire"),
            suggestionsProvider = {
                listOf(
                    SuggestedWordInfo(
                        "🔥",
                        "",
                        SuggestedWordInfo.MAX_SCORE,
                        SuggestedWordInfo.KIND_SHORTCUT or SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION,
                        emojiSource,
                        SuggestedWordInfo.NOT_AN_INDEX,
                        SuggestedWordInfo.NOT_A_CONFIDENCE,
                    ),
                )
            },
        )
        facilitator.configureForUnitTest(Locale.US, mainWithEmojiCandidate, context)

        val suggest = Suggest(facilitator)
        suggest.setAutoCorrectionThreshold(0.185f)
        val composer = composeWord("fire")

        val suggested = suggest.getSuggestedWords(
            wordComposer = composer,
            ngramContext = NgramContext.EMPTY_PREV_WORDS_INFO,
            keyboard = testKeyboard,
            settingsValuesForSuggestion = SettingsValuesForSuggestion(false, false),
            isCorrectionEnabled = true,
            inputStyle = SuggestedWords.INPUT_STYLE_TYPING,
            sequenceNumber = 1,
        )

        assertFalse("Pressing Space on 'fire' must NEVER auto-correct into 🔥", suggested.mWillAutoCorrect)
        val emojiInfo = (0 until suggested.size()).map { suggested.getInfo(it) }.firstOrNull { it.mWord == "🔥" }
        assertNotNull("Emoji must still surface as a tap-to-pick suggestion", emojiInfo)
        assertFalse("Emoji candidate must NEVER carry auto-correction flag", emojiInfo!!.isAppropriateForAutoCorrection)

        // Verify live PREF_SUGGEST_EMOJIS toggle invalidates usesSameSettings
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit(commit = true) { putBoolean(Settings.PREF_SUGGEST_EMOJIS, true) }
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))
        facilitator.resetDictionaries(context, Locale.US, false, false, false, false, "", null)
        assertTrue(facilitator.usesSameSettings(listOf(Locale.US), false, false, false))

        prefs.edit(commit = true) { putBoolean(Settings.PREF_SUGGEST_EMOJIS, false) }
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))
        assertFalse(
            "Toggling PREF_SUGGEST_EMOJIS must force DictionaryFacilitator reload without restarting IME",
            facilitator.usesSameSettings(listOf(Locale.US), false, false, false),
        )
    }

    @Test
    fun `InputAttributes disables learning on all 4 password types and IME_FLAG_NO_PERSONALIZED_LEARNING`() {
        val passwordInputTypes = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )
        for (type in passwordInputTypes) {
            val info = EditorInfo().apply { inputType = type }
            val attrs = InputAttributes(info, false, context.packageName)
            assertTrue("Expected password field for inputType=$type", attrs.mIsPasswordField)
            assertTrue("Expected mNoLearning=true for password inputType=$type", attrs.mNoLearning)
        }

        // Non-text editor with IME_FLAG_NO_PERSONALIZED_LEARNING must also set mNoLearning = true
        val numNoLearn = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        assertTrue(InputAttributes(numNoLearn, false, context.packageName).mNoLearning)

        val textNoLearn = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        assertTrue(InputAttributes(textNoLearn, false, context.packageName).mNoLearning)
    }

    @Test
    fun `SuggestionStripView shows inline long-press removal bar without AlertDialog and respects non-removable chips`() {
        val inflater = LayoutInflater.from(themedContext)
        val container = inflater.inflate(R.layout.strip_container, null, false)
        val hostRoot = android.widget.FrameLayout(themedContext).apply {
            addView(container)
            addView(MainKeyboardView(themedContext, null).apply { id = R.id.keyboard_view })
        }
        val stripView = container.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        stripView.layout(0, 0, 1080, 120)

        val removedWords = mutableListOf<String>()
        stripView.setListener(
            object : SuggestionStripView.Listener {
                override fun pickSuggestionManually(word: SuggestedWordInfo?) {}
                override fun onCodeInput(primaryCode: Int, x: Int, y: Int, isKeyRepeat: Boolean) {}
                override fun removeSuggestion(word: String?) {
                    if (word != null) removedWords.add(word)
                }
                override fun removeExternalSuggestions() {}
                override fun onSwipeDownOnToolbar() {}
            },
            hostRoot,
        )

        val mainFake = FakeDictionary(Dictionary.TYPE_MAIN, Locale.US)
        val infos = ArrayList(
            listOf(
                SuggestedWordInfo("helo", "", 100, SuggestedWordInfo.KIND_TYPED, Dictionary.DICTIONARY_USER_TYPED, 0, 0),
                SuggestedWordInfo("hello", "", 95, SuggestedWordInfo.KIND_CORRECTION, mainFake, 0, 0),
                SuggestedWordInfo("helo", "", 0, SuggestedWordInfo.KIND_TYPED, Dictionary.DICTIONARY_USER_TYPED, 0, 0),
                SuggestedWordInfo("helpful", "", 80, SuggestedWordInfo.KIND_PREDICTION, mainFake, 0, 0),
            ),
        )
        val suggestedWords = SuggestedWords(
            infos,
            infos,
            infos[0],
            true,
            false,
            false,
            SuggestedWords.INPUT_STYLE_TYPING,
            1,
        )
        stripView.setSuggestions(suggestedWords, false)

        val suggestionsStrip = stripView.findViewById<LinearLayout>(R.id.suggestions_strip)
        val chips = (0 until suggestionsStrip.childCount)
            .mapNotNull { suggestionsStrip.getChildAt(it) as? TextView }
        val typedChip = chips.first { it.text.toString() == "helo" }
        val removableChip = chips.first { it.text.toString() == "hello" }

        // Long-pressing KIND_TYPED chip must NOT open inline removal bar
        typedChip.performLongClick()
        assertFalse(stripView.isInlineRemovalBarVisible())
        assertNull("Must NEVER launch AlertDialog", ShadowAlertDialog.getLatestAlertDialog())

        // Long-pressing removable suggestion shows inline confirmation bar directly in strip (NO AlertDialog)
        removableChip.performLongClick()
        assertTrue("Inline removal bar must be visible", stripView.isInlineRemovalBarVisible())
        assertNull("Must NEVER launch AlertDialog", ShadowAlertDialog.getLatestAlertDialog())
        val label = stripView.findViewById<TextView>(R.id.kb_inline_removal_label)
        assertNotNull(label)
        assertTrue(label.text.toString().contains("hello"))

        // Cancel dismisses without calling removeSuggestion
        stripView.findViewById<View>(R.id.kb_inline_removal_cancel_btn).performClick()
        assertFalse(stripView.isInlineRemovalBarVisible())
        assertTrue(removedWords.isEmpty())

        // Long-press again and confirm Remove -> calls listener.removeSuggestion and removes chip
        val removableChipAgain = (0 until suggestionsStrip.childCount)
            .mapNotNull { suggestionsStrip.getChildAt(it) as? TextView }
            .first { it.text.toString() == "hello" }
        removableChipAgain.performLongClick()
        assertTrue(stripView.isInlineRemovalBarVisible())

        stripView.findViewById<View>(R.id.kb_inline_removal_confirm_btn).performClick()
        assertFalse(stripView.isInlineRemovalBarVisible())
        assertEquals(listOf("hello"), removedWords)
        val remainingTexts = (0 until suggestionsStrip.childCount)
            .mapNotNull { suggestionsStrip.getChildAt(it) as? TextView }
            .map { it.text.toString() }
        assertFalse("Removed word must vanish from strip immediately", "hello" in remainingTexts)

        // Verify hardcoded/punctuation suggestions are NOT removable
        assertFalse(
            stripView.isRemovableSuggestion(
                SuggestedWordInfo(".", "", 10, SuggestedWordInfo.KIND_HARDCODED, Dictionary.DICTIONARY_HARDCODED, 0, 0),
            ),
        )
    }
}
