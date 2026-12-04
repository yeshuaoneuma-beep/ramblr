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
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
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
        KeyboardRuntimeInit.ensureInitialized(context)
        Settings.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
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
        var showPanelCount = 0
        var dismissPanelCount = 0
        var openSettingsCount = 0
        var onEditCallback: (() -> Unit)? = null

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
            onEditCallback?.invoke()
            return true
        }

        override fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean {
            callLog.add("replaceSurrounding")
            if (beforeLength > beforeCursor.length || afterLength > afterCursor.length) return false
            beforeCursor = beforeCursor.dropLast(beforeLength) + replacement.toString()
            afterCursor = afterCursor.drop(afterLength)
            onEditCallback?.invoke()
            return true
        }

        override fun postToUiThread(action: Runnable) {
            action.run()
        }

        override fun onStripDismissed() {
            stripDismissedCount++
        }

        override fun onShowAiPanel() {
            showPanelCount++
        }

        override fun onDismissAiPanel() {
            dismissPanelCount++
        }

        override fun onOpenSettingsRequested() {
            openSettingsCount++
        }
    }

    private class FakeBridge(
        var available: Boolean = true,
        var unavailableMsg: String = KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE,
        var customEngineInfo: AiPolishEngineInfo? = null,
    ) : KeyboardAiPolishBridge {
        var warmUpCount = 0
        var cancelCount = 0
        var lastText: String? = null
        var lastMode: PolishMode? = null
        var pendingOnStatus: ((String) -> Unit)? = null
        var pendingOnResult: ((PolishResult) -> Unit)? = null

        override fun isAvailable(): Boolean = available
        override fun unavailableMessage(): String = unavailableMsg
        override fun engineInfo(): AiPolishEngineInfo = customEngineInfo ?: super.engineInfo()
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

    @Test
    fun `KeyboardSensitiveFieldGuard blocks credit card and security code cues without false positives`() {
        val cardHints = listOf(
            "Credit card number",
            "Debit card",
            "Card number",
            "Security code",
        )
        for (hint in cardHints) {
            assertTrue(
                "Card hint '$hint' must be blocked",
                KeyboardSensitiveFieldGuard.isSensitiveEditor(
                    EditorInfo().apply {
                        inputType = InputType.TYPE_CLASS_TEXT
                        hintText = hint
                    },
                ),
            )
        }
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
                "Safe hint '$hint' must not be blocked",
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
    fun `incognito mode blocks AI Polish BEFORE touching InputConnection or warming up bridge`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit().putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true).commit()
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )

        val panel = KeyboardAiPanelView(themedContext)
        val host = FakeEditorHost(beforeCursor = "private incognito draft")
        val bridge = FakeBridge(available = true)
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachSuggestionStripView(stripView)
        controller.attachAiPanelView(panel)

        controller.onAiPolishInvoked()

        assertEquals(KeyboardAiPolishController.State.STATUS, controller.state)
        assertTrue("Zero IC calls allowed in incognito", host.callLog.isEmpty())
        assertEquals(0, bridge.warmUpCount)
        assertNull(bridge.lastText)
        assertEquals(1, host.showPanelCount)
        assertEquals("Disabled in incognito mode", panel.findViewById<TextView>(R.id.kb_ai_polish_status_text).text.toString())
        assertNull("Open Settings button must NEVER show when S1-blocked", panel.findViewById(R.id.kb_ai_polish_settings_btn))
        assertFalse(panel.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn).isEnabled)
    }

    @Test
    fun `KeyboardAiPanelView renders across Light, Dark, High-Contrast, Outlined, Minimal, and Compact modes with engine badge and Open Settings`() {
        val panel = KeyboardAiPanelView(themedContext)
        val modesToTest = listOf(
            Triple(OneUiThemeMode.LIGHT, KeyboardTransparencyStyle.FROSTED, false),
            Triple(OneUiThemeMode.DARK, KeyboardTransparencyStyle.FROSTED, false),
            Triple(OneUiThemeMode.DARK, KeyboardTransparencyStyle.OUTLINED, false),
            Triple(OneUiThemeMode.DARK, KeyboardTransparencyStyle.MINIMAL, true),
        )
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        for ((themeMode, style, compact) in modesToTest) {
            prefs.edit()
                .putString(Settings.PREF_ONEUI_THEME_MODE, themeMode.key)
                .putBoolean(Settings.PREF_HIGH_CONTRAST_ENABLED, false)
                .putString(Settings.PREF_TRANSPARENCY_STYLE, style.key)
                .putBoolean(Settings.PREF_ONE_HANDED_MODE_PREFIX + "portrait", compact)
                .commit()
            Settings.getInstance().loadSettings(
                context,
                Locale.US,
                InputAttributes(EditorInfo(), false, context.packageName),
            )
            panel.render(
                KeyboardAiPanelView.UiModel(
                    state = KeyboardAiPolishController.State.MODE_PICKER,
                    engineInfo = AiPolishEngineInfo(
                        isAvailable = true,
                        providerLabel = "OpenAI + On-device",
                        hasLocalFallback = true,
                    ),
                    engineStatus = KeyboardEngineStatus.UNINITIALIZED.copy(
                        jniLoaded = true,
                        mainDictStatus = MainDictStatus.LOADED,
                        updatedAtMs = 1L,
                    ),
                ),
            )
            panel.refreshThemeColors()
            assertEquals("Fix Grammar", panel.findViewById<TextView>(R.id.kb_ai_polish_mode_fix_btn).text.toString())
            assertEquals("Shorter", panel.findViewById<TextView>(R.id.kb_ai_polish_mode_shorter_btn).text.toString())
            assertEquals("Professional", panel.findViewById<TextView>(R.id.kb_ai_polish_mode_formal_btn).text.toString())
            assertEquals("Casual", panel.findViewById<TextView>(R.id.kb_ai_polish_mode_casual_btn).text.toString())
            val pill = panel.findViewById<android.widget.LinearLayout>(R.id.kb_ai_polish_engine_pill)
            assertNotNull(pill)
            val pillLabel = (0 until pill.childCount)
                .map { pill.getChildAt(it) }
                .filterIsInstance<TextView>()
                .first()
                .text
                .toString()
            assertTrue("Engine pill should combine provider + readiness: $pillLabel", pillLabel.contains("OpenAI + On-device") && pillLabel.contains("Ready"))
        }

        // High-Contrast palette + unconfigured Open Settings button
        prefs.edit().putBoolean(Settings.PREF_HIGH_CONTRAST_ENABLED, true).commit()
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )
        var settingsClicked = false
        panel.onOpenSettingsClicked = { settingsClicked = true }
        panel.render(
            KeyboardAiPanelView.UiModel(
                state = KeyboardAiPolishController.State.STATUS,
                engineInfo = AiPolishEngineInfo(false, "Setup needed", unavailableReason = "Add key"),
                statusMessage = "Set up an on-device model or cloud key in Settings",
                showOpenSettings = true,
                isSecurityBlocked = false,
            ),
        )
        val settingsBtn = panel.findViewById<View>(R.id.kb_ai_polish_settings_btn)
        assertNotNull("Open Settings button must show when unconfigured", settingsBtn)
        settingsBtn.performClick()
        assertTrue(settingsClicked)
    }

    @Test
    fun `panel multi-preset workflow supports Preview A to Preview B, Casual Apply to Professional Apply to Undo true original, and Undo to re-Apply`() {
        val panel = KeyboardAiPanelView(themedContext)
        val host = FakeEditorHost(beforeCursor = "hey can u send the doc pls", afterCursor = "")
        val bridge = FakeBridge(
            available = true,
            customEngineInfo = AiPolishEngineInfo(isAvailable = true, providerLabel = "OpenAI"),
        )
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachSuggestionStripView(stripView)
        controller.attachAiPanelView(panel)

        // Open panel
        controller.onAiPolishInvoked()
        assertEquals(KeyboardAiPolishController.State.MODE_PICKER, controller.state)
        assertEquals(1, host.showPanelCount)
        assertFalse("Panel mode must not attach compact strip overlay", stripView.isAiPolishOverlayActive())

        // Preview A (Fix Grammar) -> Preview B (Shorter) before applying
        panel.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn).performClick()
        assertEquals(PolishMode.FIX, bridge.lastMode)
        assertEquals("hey can u send the doc pls", bridge.lastText)
        bridge.pendingOnResult!!.invoke(PolishResult.Success("Hey, can you send the doc, please?", false, "OpenAI"))
        assertEquals(KeyboardAiPolishController.State.PREVIEW_READY, controller.state)

        panel.findViewById<View>(R.id.kb_ai_polish_mode_shorter_btn).performClick()
        assertEquals(PolishMode.SHORTER, bridge.lastMode)
        assertEquals("hey can u send the doc pls", bridge.lastText)
        bridge.pendingOnResult!!.invoke(PolishResult.Success("Please send the doc.", false, "OpenAI"))
        assertEquals(KeyboardAiPolishController.State.PREVIEW_READY, controller.state)

        // Switch to Casual -> Apply #1
        panel.findViewById<View>(R.id.kb_ai_polish_mode_casual_btn).performClick()
        assertEquals(PolishMode.CASUAL, bridge.lastMode)
        assertEquals("hey can u send the doc pls", bridge.lastText)
        bridge.pendingOnResult!!.invoke(PolishResult.Success("Hey, mind sending the doc?", false, "OpenAI"))
        panel.findViewById<View>(R.id.kb_ai_polish_apply_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.APPLIED, controller.state)
        assertEquals("Hey, mind sending the doc?", host.beforeCursor)
        assertTrue(controller.canUndoToOriginal())

        // Now tap Professional -> MUST polish true pre-AI original ("hey can u send the doc pls"), NOT Casual text!
        panel.findViewById<View>(R.id.kb_ai_polish_mode_formal_btn).performClick()
        assertEquals(PolishMode.FORMAL, bridge.lastMode)
        assertEquals("hey can u send the doc pls", bridge.lastText)
        // Cancel while running on 2nd preset -> returns to APPLIED so Undo stays available!
        panel.findViewById<View>(R.id.kb_ai_polish_cancel_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.APPLIED, controller.state)
        assertTrue(controller.canUndoToOriginal())

        // Tap Professional again -> Apply #2 -> replaces Casual with Professional
        panel.findViewById<View>(R.id.kb_ai_polish_mode_formal_btn).performClick()
        bridge.pendingOnResult!!.invoke(PolishResult.Success("Could you please send the document?", false, "OpenAI"))
        panel.findViewById<View>(R.id.kb_ai_polish_apply_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.APPLIED, controller.state)
        assertEquals("Could you please send the document?", host.beforeCursor)

        // Undo / Original MUST restore the exact TRUE pre-AI original!
        panel.findViewById<View>(R.id.kb_ai_polish_undo_btn).performClick()
        assertEquals("hey can u send the doc pls", host.beforeCursor)
        assertEquals(KeyboardAiPolishController.State.MODE_PICKER, controller.state)
        assertFalse(controller.canUndoToOriginal())

        // Re-Apply in the same panel session after Undo!
        panel.findViewById<View>(R.id.kb_ai_polish_mode_shorter_btn).performClick()
        assertEquals("hey can u send the doc pls", bridge.lastText)
        bridge.pendingOnResult!!.invoke(PolishResult.Success("Send the doc please.", true, "On-device"))
        panel.findViewById<View>(R.id.kb_ai_polish_apply_btn).performClick()
        assertEquals("Send the doc please.", host.beforeCursor)
        assertEquals(KeyboardAiPolishController.State.APPLIED, controller.state)

        // Repeat tap on AI Polish toggles panel closed cleanly
        controller.onAiPolishInvoked()
        assertEquals(KeyboardAiPolishController.State.IDLE, controller.state)
        assertTrue(host.dismissPanelCount >= 1)
    }

    @Test
    fun `self-edit onSelectionUpdated preserves APPLIED and Undo while external cursor move cancels RUNNING and whitespace-only selection reports Nothing to polish`() {
        val panel = KeyboardAiPanelView(themedContext)
        val host = FakeEditorHost(beforeCursor = "teh wrld", afterCursor = "", selectedText = "   \t  ")
        val bridge = FakeBridge(available = true)
        val controller = KeyboardAiPolishController(host) { bridge }
        controller.attachAiPanelView(panel)

        // 1. Whitespace-only selection MUST report "Nothing to polish" instead of falling through to Surrounding
        controller.onAiPolishInvoked()
        panel.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.STATUS, controller.state)
        assertEquals("Nothing to polish", panel.findViewById<TextView>(R.id.kb_ai_polish_status_text).text.toString())
        assertNull(bridge.lastText)

        // 2. External selection move while RUNNING cancels bridge and shows "Selection changed"
        host.selectedText = null
        controller.onDismissClicked()
        controller.onAiPolishInvoked()
        panel.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn).performClick()
        assertEquals(KeyboardAiPolishController.State.RUNNING, controller.state)
        val cancelsBefore = bridge.cancelCount
        controller.onSelectionUpdated(8, 8, 2, 2)
        assertTrue(bridge.cancelCount > cancelsBefore)
        assertEquals(KeyboardAiPolishController.State.STATUS, controller.state)
        assertEquals("Selection changed", panel.findViewById<TextView>(R.id.kb_ai_polish_status_text).text.toString())

        // 3. Self-edit onSelectionUpdated (both sync inside edit and async after edit) preserves APPLIED + Undo
        panel.findViewById<View>(R.id.kb_ai_polish_mode_fix_btn).performClick()
        bridge.pendingOnResult!!.invoke(PolishResult.Success("The world.", true, "On-device"))
        panel.findViewById<View>(R.id.kb_ai_polish_apply_btn).performClick()
        // Simulate Android async onUpdateSelection right after replaceSurrounding
        controller.onSelectionUpdated(8, 8, 10, 10)
        assertEquals(KeyboardAiPolishController.State.APPLIED, controller.state)
        assertTrue(controller.canUndoToOriginal())
        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.kb_ai_polish_undo_btn).visibility)
    }
}
