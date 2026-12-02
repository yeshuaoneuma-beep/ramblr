// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.TextView
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.R
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.common.Constants.Separators
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.defaultToolbarPref
import helium314.keyboard.latin.utils.getCodeForToolbarKey
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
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
class KeyboardAiPolishTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context
    private lateinit var stripView: SuggestionStripView

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        KeyboardAiPolishBridgeRegistry.resetForTest()
        Settings.init(context)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )
        themedContext = ContextThemeWrapper(context, KeyboardTheme.getKeyboardTheme(context).mStyleId)
        val container = LayoutInflater.from(themedContext).inflate(R.layout.strip_container, null, false)
        stripView = container.findViewById(R.id.suggestion_strip_view)
        stripView.layout(0, 0, 1080, 120)
    }

    @After
    fun tearDown() {
        KeyboardAiPolishBridgeRegistry.resetForTest()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private class FakeEditorHost(
        var editorInfo: EditorInfo? = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT },
        var beforeCursor: String = "",
        var afterCursor: String = "",
        var selectedText: String? = null,
    ) : KeyboardAiPolishController.EditorHost {
        val callLog = mutableListOf<String>()
        var stripDismissedCount = 0

        override fun currentEditorInfo(): EditorInfo? = editorInfo

        override fun finishComposingText() {
            callLog.add("finishComposingText")
        }

        override fun getSelectedText(): CharSequence? {
            callLog.add("getSelectedText")
            return selectedText
        }

        override fun getTextBeforeCursor(maxChars: Int): CharSequence? {
            callLog.add("getTextBeforeCursor")
            return if (beforeCursor.length > maxChars) beforeCursor.takeLast(maxChars) else beforeCursor
        }

        override fun getTextAfterCursor(maxChars: Int): CharSequence? {
            callLog.add("getTextAfterCursor")
            return if (afterCursor.length > maxChars) afterCursor.take(maxChars) else afterCursor
        }

        override fun replaceSelection(replacement: CharSequence): Boolean {
            callLog.add("replaceSelection")
            if (selectedText == null) return false
            selectedText = null
            beforeCursor += replacement.toString()
            return true
        }

        override fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean {
            callLog.add("replaceSurrounding")
            if (beforeLength > beforeCursor.length || afterLength > afterCursor.length) return false
            beforeCursor = beforeCursor.dropLast(beforeLength) + replacement.toString()
            afterCursor = afterCursor.drop(afterLength)
            return true
        }

        override fun postToUiThread(action: Runnable) {
            action.run()
        }

        override fun onStripDismissed() {
            stripDismissedCount++
        }
    }

    private class FakeBridge(
        var available: Boolean = true,
        var unavailableMsg: String = KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE,
    ) : KeyboardAiPolishBridge {
        var warmUpCount = 0
        var cancelCount = 0
        var lastText: String? = null
        var lastMode: PolishMode? = null
        var pendingOnStatus: ((String) -> Unit)? = null
        var pendingOnResult: ((PolishResult) -> Unit)? = null

        override fun isAvailable(): Boolean = available
        override fun unavailableMessage(): String = unavailableMsg
        override fun warmUpIfAvailable() {
            warmUpCount++
        }

        override fun polishText(
            text: String,
            mode: PolishMode,
            onStatus: (String) -> Unit,
            onResult: (PolishResult) -> Unit,
        ) {
            lastText = text
            lastMode = mode
            pendingOnStatus = onStatus
            pendingOnResult = onResult
        }

        override fun cancel() {
            cancelCount++
        }
    }

    @Test
    fun `KeyboardSensitiveFieldGuard fails closed on null, all 4 password types, no-learning flag, and OTP hints without false positives`() {
        // Fail closed on null
        assertTrue(KeyboardSensitiveFieldGuard.isSensitiveEditor(null))

        // All 4 password input variations
        val passwordTypes = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )
        for (type in passwordTypes) {
            assertTrue(
                "Password type $type must be blocked",
                KeyboardSensitiveFieldGuard.isSensitiveEditor(EditorInfo().apply { inputType = type }),
            )
        }

        // IME_FLAG_NO_PERSONALIZED_LEARNING
        assertTrue(
            KeyboardSensitiveFieldGuard.isSensitiveEditor(
                EditorInfo().apply {
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                },
            ),
        )

        // Sensitive OTP/PIN/passcode/2FA/CVV hints and labels
        val sensitiveHints = listOf(
            "Enter OTP",
            "6-digit PIN",
            "Passcode",
            "One-time code",
            "One time password",
            "Verification code",
            "2FA token",
            "MFA code",
            "Card CVV",
            "CVC",
        )
        for (hint in sensitiveHints) {
            assertTrue(
                "hintText '$hint' must be blocked",
                KeyboardSensitiveFieldGuard.isSensitiveEditor(
                    EditorInfo().apply {
                        inputType = InputType.TYPE_CLASS_TEXT
                        hintText = hint
                    },
                ),
            )
            assertTrue(
                "label '$hint' must be blocked",
                KeyboardSensitiveFieldGuard.isSensitiveEditor(
                    EditorInfo().apply {
                        inputType = InputType.TYPE_CLASS_TEXT
                        label = hint
                    },
                ),
            )
        }

        // Non-false-positive ordinary hints
        val safeHints = listOf(
            "Share your opinion",
            "Shipping address",
            "Spin the wheel",
            "Pine tree notes",
            "Pinned message",
            "Stop by later",
            "Message",
        )
        for (hint in safeHints) {
            assertFalse(
                "Ordinary hint '$hint' must NOT false-positive",
                KeyboardSensitiveFieldGuard.isSensitiveEditor(
                    EditorInfo().apply {
                        inputType = InputType.TYPE_CLASS_TEXT
                        hintText = hint
                    },
                ),
            )
        }
    }

    @Test
    fun `KeyboardAiPolishTargetExtractor handles selection, short surrounding whitespace preservation, and long paragraph or sentence clamping`() {
        // 1. Selection
        val sel = KeyboardAiPolishTargetExtractor.extract("  teh wrld  ", "ignored", "ignored")
        assertTrue(sel is PolishTarget.Selection)
        assertEquals("  teh wrld  ", sel!!.originalText)

        // 2. Blank -> null
        assertNull(KeyboardAiPolishTargetExtractor.extract("", "   \n  ", "   "))

        // 3. Short surrounding (<= 400 chars) preserves outer whitespace cleanly
        val shortTarget = KeyboardAiPolishTargetExtractor.extract(null, "  hello ", "wrld  ") as PolishTarget.Surrounding
        assertEquals("hello wrld", shortTarget.originalText)
        assertEquals(6, shortTarget.deleteBeforeCount) // "hello "
        assertEquals(4, shortTarget.deleteAfterCount) // "wrld"
        assertEquals("hello wrld", shortTarget.expectedSpanText)
        assertEquals("Hello world.", shortTarget.formatReplacement("Hello world."))

        // 3b. Cursor after trailing spaces preserves trailing spaces via expectedSpanText/formatReplacement
        val trailingWsTarget = KeyboardAiPolishTargetExtractor.extract(null, "  hello wrld  ", "") as PolishTarget.Surrounding
        assertEquals("hello wrld", trailingWsTarget.originalText)
        assertEquals(12, trailingWsTarget.deleteBeforeCount) // "hello wrld  "
        assertEquals(0, trailingWsTarget.deleteAfterCount)
        assertEquals("hello wrld  ", trailingWsTarget.expectedSpanText)
        assertEquals("Hello world.  ", trailingWsTarget.formatReplacement("Hello world."))

        // 4. Long multi-paragraph text (> 400 chars) extracts only the enclosing paragraph (<= 600 chars)
        val para1 = "First paragraph filler text. ".repeat(15).trim() // ~435 chars
        val para2Before = "This is teh "
        val para2After = "second paragraph."
        val longParaTarget = KeyboardAiPolishTargetExtractor.extract(
            null,
            "$para1\n$para2Before",
            "$para2After\nThird paragraph.",
        ) as PolishTarget.Surrounding
        assertEquals("This is teh second paragraph.", longParaTarget.originalText)
        assertEquals(para2Before.length, longParaTarget.deleteBeforeCount)
        assertEquals(para2After.length, longParaTarget.deleteAfterCount)

        // 5. Very long single paragraph (> 600 chars) narrows to enclosing sentence (<= 600 chars)
        val longSentencePrefix = "Intro sentence that is quite long. ".repeat(18) // > 600 chars
        val targetSentBefore = "Please fix "
        val targetSentAfter = "this sentnce."
        val sentenceTarget = KeyboardAiPolishTargetExtractor.extract(
            null,
            longSentencePrefix + targetSentBefore,
            targetSentAfter + " Another trailing sentence.",
        ) as PolishTarget.Surrounding
        assertEquals("Please fix this sentnce.", sentenceTarget.originalText)
        assertEquals(targetSentBefore.length, sentenceTarget.deleteBeforeCount)
        assertEquals(targetSentAfter.length, sentenceTarget.deleteAfterCount)
        assertTrue(sentenceTarget.originalText.length <= KeyboardAiPolishTargetExtractor.MAX_EXTRACTED_CHARS)
    }

    @Test
    fun `sensitive field refuses BEFORE touching InputConnection or warming up bridge`() {
        val host = FakeEditorHost(
            editorInfo = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            },
            beforeCursor = "SuperSecret123!",
        )
        val bridge = FakeBridge(available = true)
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachSuggestionStripView(stripView)

        controller.onAiPolishInvoked()

        assertEquals(KeyboardAiPolishController.State.STATUS, controller.state)
        assertTrue("ZERO InputConnection reads or finishComposingText calls allowed on sensitive field", host.callLog.isEmpty())
        assertEquals("Bridge warmUp must NEVER be called on sensitive field", 0, bridge.warmUpCount)
        assertNull("Bridge polishText must NEVER be called on sensitive field", bridge.lastText)
        val statusText = stripView.findViewById<TextView>(R.id.kb_ai_polish_status_text)
        assertNotNull(statusText)
        assertEquals("Disabled in sensitive fields", statusText.text.toString())
    }

    @Test
    fun `unavailable bridge shows inline setup message without warm-up`() {
        val host = FakeEditorHost(beforeCursor = "hello wrld")
        val bridge = FakeBridge(available = false, unavailableMsg = "Set up an on-device model or cloud key in Settings")
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachSuggestionStripView(stripView)

        controller.onAiPolishInvoked()

        assertEquals(KeyboardAiPolishController.State.STATUS, controller.state)
        assertEquals(0, bridge.warmUpCount)
        assertTrue(host.callLog.isEmpty())
        val status = stripView.findViewById<TextView>(R.id.kb_ai_polish_status_text)
        assertEquals("Set up an on-device model or cloud key in Settings", status.text.toString())
    }

    @Test
    fun `full inline state machine supports composing finish, strip priority guard, Cancel, Apply, and Undo`() {
        val host = FakeEditorHost(beforeCursor = "  teh ", afterCursor = "wrld  ")
        val bridge = FakeBridge(available = true)
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachSuggestionStripView(stripView)

        // 1. Open MODE_PICKER -> calls warmUpIfAvailable once
        controller.onAiPolishInvoked()
        assertEquals(KeyboardAiPolishController.State.MODE_PICKER, controller.state)
        assertEquals(1, bridge.warmUpCount)
        assertTrue(controller.isStripPriorityActive())
        assertTrue(stripView.isAiPolishOverlayActive())

        // Strip Priority Guard: passive suggestion refreshes, clipboard pushes, and toolbar resets MUST NOT clobber active overlay
        val passiveSuggestions = SuggestedWords(
            ArrayList(listOf(SuggestedWordInfo("passive", "", 100, SuggestedWordInfo.KIND_CORRECTION, Dictionary.DICTIONARY_HARDCODED, 0, 0))),
            null,
            null,
            false,
            false,
            false,
            SuggestedWords.INPUT_STYLE_TYPING,
            1,
        )
        stripView.setSuggestions(passiveSuggestions, false)
        stripView.setExternalSuggestionView(TextView(themedContext).apply { text = "Clipboard item" }, true)
        stripView.setToolbarVisibility(true)
        assertTrue("Overlay must survive passive refreshes", stripView.isAiPolishOverlayActive())
        assertNotNull(stripView.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn))
        assertEquals(View.VISIBLE, stripView.findViewById<FrameLayout>(R.id.kb_command_center_slot).visibility)

        // 2. Tap Fix -> finishes composing text BEFORE reading InputConnection -> RUNNING -> Cancel
        stripView.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.RUNNING, controller.state)
        assertEquals("finishComposingText", host.callLog.first())
        assertEquals("teh wrld", bridge.lastText)
        assertEquals(PolishMode.FIX, bridge.lastMode)

        val cancelsBefore = bridge.cancelCount
        stripView.findViewById<View>(R.id.kb_ai_polish_cancel_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.IDLE, controller.state)
        assertTrue(bridge.cancelCount > cancelsBefore)
        assertFalse(stripView.isAiPolishOverlayActive())

        // 3. Full happy path: MODE_PICKER -> Clean -> RUNNING -> PREVIEW_READY -> Apply -> APPLIED -> Undo
        host.callLog.clear()
        controller.onAiPolishInvoked()
        stripView.findViewById<View>(R.id.kb_ai_polish_mode_clean_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.RUNNING, controller.state)
        assertEquals(PolishMode.CLEAN, bridge.lastMode)

        bridge.pendingOnResult!!.invoke(PolishResult.Success("The world.", usedLocalModel = true))
        assertEquals(KeyboardAiPolishController.State.PREVIEW_READY, controller.state)
        assertEquals("The world.", stripView.findViewById<TextView>(R.id.kb_ai_polish_preview_text).text.toString())

        stripView.findViewById<View>(R.id.kb_ai_polish_apply_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.APPLIED, controller.state)
        assertEquals("  The world.", host.beforeCursor)
        assertEquals("  ", host.afterCursor)

        // Undo restores exact original text byte-for-byte
        stripView.findViewById<View>(R.id.kb_ai_polish_undo_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.IDLE, controller.state)
        assertEquals("  teh wrld", host.beforeCursor)
        assertEquals("  ", host.afterCursor)
    }

    @Test
    fun `stale text check refuses Apply and Undo when editor text changed`() {
        val host = FakeEditorHost(beforeCursor = "teh wrld", afterCursor = "")
        val bridge = FakeBridge(available = true)
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachSuggestionStripView(stripView)

        controller.onAiPolishInvoked()
        stripView.findViewById<View>(R.id.kb_ai_polish_mode_formal_btn).performClick()
        bridge.pendingOnResult!!.invoke(PolishResult.Success("The world.", usedLocalModel = false))
        assertEquals(KeyboardAiPolishController.State.PREVIEW_READY, controller.state)

        // Mutate editor behind the scenes before Apply
        host.beforeCursor = "something completely different"
        stripView.findViewById<View>(R.id.kb_ai_polish_apply_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.STATUS, controller.state)
        assertEquals("Text changed", stripView.findViewById<TextView>(R.id.kb_ai_polish_status_text).text.toString())
        assertEquals("something completely different", host.beforeCursor)

        // Now Apply cleanly, then mutate before Undo -> Undo must refuse!
        host.beforeCursor = "teh wrld"
        controller.onAiPolishInvoked()
        stripView.findViewById<View>(R.id.kb_ai_polish_mode_casual_btn).performClick()
        bridge.pendingOnResult!!.invoke(PolishResult.Success("the world!", usedLocalModel = true))
        stripView.findViewById<View>(R.id.kb_ai_polish_apply_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.APPLIED, controller.state)
        assertEquals("the world!", host.beforeCursor)

        host.beforeCursor = "the world! extra"
        stripView.findViewById<View>(R.id.kb_ai_polish_undo_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.STATUS, controller.state)
        assertEquals("Text changed", stripView.findViewById<TextView>(R.id.kb_ai_polish_status_text).text.toString())
        assertEquals("the world! extra", host.beforeCursor)
    }

    @Test
    fun `lifecycle session reset increments token, cancels bridge, and drops late callbacks to prevent cross-app leakage`() {
        val host = FakeEditorHost(beforeCursor = "draft in app A")
        val bridge = FakeBridge(available = true)
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachSuggestionStripView(stripView)

        controller.onAiPolishInvoked()
        stripView.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.RUNNING, controller.state)
        val tokenDuringRun = controller.currentSessionToken()
        val staleCallback = bridge.pendingOnResult!!

        // User switches to App B -> lifecycle reset fires
        host.beforeCursor = "sensitive note in app B"
        val cancelsBefore = bridge.cancelCount
        controller.onLifecycleSessionReset()

        assertTrue(controller.currentSessionToken() > tokenDuringRun)
        assertTrue(bridge.cancelCount > cancelsBefore)
        assertEquals(KeyboardAiPolishController.State.IDLE, controller.state)
        assertFalse(stripView.isAiPolishOverlayActive())

        // Late result from App A arrives after switch -> MUST be dropped with zero UI or IC writes
        staleCallback.invoke(PolishResult.Success("Draft in App A.", usedLocalModel = true))
        assertEquals(KeyboardAiPolishController.State.IDLE, controller.state)
        assertFalse(stripView.isAiPolishOverlayActive())
        assertEquals("sensitive note in app B", host.beforeCursor)
    }

    @Test
    fun `AI Polish toolbar key, keycode, icon, and drag-swap mapping are wired and disabled by default`() {
        assertEquals(KeyCode.AI_POLISH, getCodeForToolbarKey(ToolbarKey.AI_POLISH))
        assertTrue(KeyCode.isIsBlockedWhenLocked(KeyCode.AI_POLISH))
        assertEquals(ToolbarKey.AI_POLISH, ToolbarDragSwapHelper.toolbarKeyForToolId("ai_polish"))
        assertTrue(
            "AI_POLISH must be disabled by default in defaultToolbarPref",
            defaultToolbarPref.contains("AI_POLISH${Separators.KV}false"),
        )
        assertFalse(defaultToolbarPref.contains("AI_POLISH${Separators.KV}true"))
        assertFalse(ToolbarKey.AI_POLISH in getEnabledToolbarKeys(DeviceProtectedUtils.getSharedPreferences(context)))

        KeyboardIconsSet.instance.loadIcons(context)
        assertNotNull(KeyboardIconsSet.instance.getNewDrawable(ToolbarKey.AI_POLISH.name, context))
    }
}
