// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.R
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class KeyboardVoiceControllerTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context
    private lateinit var stripView: SuggestionStripView

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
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
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private class FakeVoiceEditorHost(
        var editorInfo: EditorInfo? = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 101
            inputType = InputType.TYPE_CLASS_TEXT
        },
        var beforeCursor: String = "",
        var selectedText: String? = null,
    ) : KeyboardVoiceController.EditorHost {
        val callLog = mutableListOf<String>()
        var dismissedCount = 0

        override fun currentEditorInfo(): EditorInfo? = editorInfo
        override fun finishComposingText() {
            callLog.add("finishComposingText")
        }

        override fun commitText(text: CharSequence): Boolean {
            callLog.add("commitText")
            beforeCursor += text.toString()
            return true
        }

        override fun getSelectedText(): CharSequence? = selectedText

        override fun getTextBeforeCursor(maxChars: Int): CharSequence? =
            if (beforeCursor.length > maxChars) beforeCursor.takeLast(maxChars) else beforeCursor

        override fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean {
            callLog.add("replaceSurrounding")
            if (beforeLength > beforeCursor.length) return false
            beforeCursor = beforeCursor.dropLast(beforeLength) + replacement.toString()
            return true
        }

        override fun postToUiThread(action: Runnable) {
            action.run()
        }

        override fun onVoiceStripDismissed() {
            dismissedCount++
        }
    }

    private class FakeVoiceBridge : RhemaKeyboardBridge {
        var voiceTapCount = 0
        var cancelCount = 0

        override fun onVoiceKeyTapped() {
            voiceTapCount++
        }

        override fun onOpenKeyboardSettings() = Unit
        override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) = Unit
        override fun onKeyboardHidden() = Unit
        override fun isVoiceDictationAvailable(): Boolean = true
        override fun onVoiceCancelRequested() {
            cancelCount++
        }
    }

    @Test
    fun `S1 blocks sensitive fields and incognito mode BEFORE calling bridge`() {
        val sensitiveHost = FakeVoiceEditorHost(
            editorInfo = EditorInfo().apply {
                packageName = "com.bank.app"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            },
        )
        val bridge = FakeVoiceBridge()
        val controller = KeyboardVoiceController(sensitiveHost) { bridge }
        controller.attachSuggestionStripView(stripView)

        controller.onVoiceKeyTapped()
        assertEquals("Bridge must NEVER be called in password field", 0, bridge.voiceTapCount)
        assertEquals(VoiceDictationPhase.STATUS, controller.uiState.phase)
        assertEquals("Voice disabled in sensitive fields", stripView.findViewById<TextView>(R.id.kb_voice_status_text).text.toString())
        assertFalse("commitDictatedText must refuse on sensitive editor", controller.commitDictatedText("secret"))
        assertTrue(sensitiveHost.callLog.isEmpty())

        // Incognito mode on normal text field
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit().putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true).commit()
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )
        val incognitoHost = FakeVoiceEditorHost()
        val incognitoController = KeyboardVoiceController(incognitoHost) { bridge }
        incognitoController.attachSuggestionStripView(stripView)

        incognitoController.onVoiceKeyTapped()
        assertEquals("Bridge must NEVER be called in incognito mode", 0, bridge.voiceTapCount)
        assertEquals("Voice disabled in incognito mode", stripView.findViewById<TextView>(R.id.kb_voice_status_text).text.toString())
        assertFalse(incognitoController.commitDictatedText("incognito text"))
    }

    @Test
    fun `renders RECORDING, TRANSCRIBING, CLEANING pills with strip priority guard and supports 1-tap Raw undo with stale check`() {
        val host = FakeVoiceEditorHost()
        val bridge = FakeVoiceBridge()
        val controller = KeyboardVoiceController(host) { bridge }
        controller.attachSuggestionStripView(stripView)

        controller.onVoiceKeyTapped()
        assertEquals(1, bridge.voiceTapCount)

        // RECORDING state with partial & countdown
        controller.onVoiceStateChanged(
            VoiceDictationUiState(
                phase = VoiceDictationPhase.RECORDING,
                statusText = "Listening…",
                partialText = "hello there",
                countdownText = "2:55",
            ),
        )
        assertTrue(controller.isStripPriorityActive())
        assertTrue(stripView.isVoiceOverlayActive())
        assertNotNull(stripView.findViewById<View>(R.id.kb_voice_indicator))
        assertTrue(stripView.findViewById<TextView>(R.id.kb_voice_status_text).text.toString().contains("hello there"))
        assertTrue(stripView.findViewById<TextView>(R.id.kb_voice_status_text).text.toString().contains("2:55"))

        // Strip Priority Guard: passive suggestions cannot overwrite voice overlay
        val passiveSuggestions = SuggestedWords(
            ArrayList(listOf(SuggestedWordInfo("passive", "", 100, SuggestedWordInfo.KIND_CORRECTION, Dictionary.DICTIONARY_HARDCODED, 0, 0))),
            null, null, false, false, false, SuggestedWords.INPUT_STYLE_TYPING, 1,
        )
        stripView.setSuggestions(passiveSuggestions, false)
        assertTrue(stripView.isVoiceOverlayActive())

        // Tap Stop button -> calls bridge.onVoiceKeyTapped()
        stripView.findViewById<View>(R.id.kb_voice_stop_btn).performClick()
        assertEquals(2, bridge.voiceTapCount)

        // TRANSCRIBING -> CLEANING
        controller.onVoiceStateChanged(VoiceDictationUiState(phase = VoiceDictationPhase.TRANSCRIBING, statusText = "Transcribing…"))
        assertNotNull(stripView.findViewById<View>(R.id.kb_voice_progress))
        assertEquals("Transcribing…", stripView.findViewById<TextView>(R.id.kb_voice_status_text).text.toString())

        controller.onVoiceStateChanged(VoiceDictationUiState(phase = VoiceDictationPhase.CLEANING, statusText = "Retrying Gemini…"))
        assertEquals("Retrying Gemini…", stripView.findViewById<TextView>(R.id.kb_voice_status_text).text.toString())

        // Deliver polished text with rawText -> shows "Polished • Raw" pill
        assertTrue(controller.commitDictatedText(text = "Hello, world.", rawText = "um hello world"))
        assertEquals("Hello, world.", host.beforeCursor)
        val rawBtn = stripView.findViewById<TextView>(R.id.kb_voice_undo_raw_btn)
        assertNotNull(rawBtn)
        assertEquals("Polished • Raw", rawBtn.text.toString())

        // Tap "Polished • Raw" -> restores exact raw transcript
        rawBtn.performClick()
        assertEquals("um hello world", host.beforeCursor)
        assertFalse(controller.isStripPriorityActive())
        assertFalse(stripView.isVoiceOverlayActive())

        // Stale-text verification refuses Raw undo when user edited text
        host.beforeCursor = ""
        controller.onVoiceKeyTapped()
        controller.onVoiceStateChanged(VoiceDictationUiState(phase = VoiceDictationPhase.RECORDING))
        assertTrue(controller.commitDictatedText(text = "Clean text.", rawText = "raw text"))
        host.beforeCursor = "Clean text. edited"
        stripView.findViewById<View>(R.id.kb_voice_undo_raw_btn).performClick()
        assertEquals("Clean text. edited", host.beforeCursor)
        assertEquals("Text changed", stripView.findViewById<TextView>(R.id.kb_voice_status_text).text.toString())
    }

    @Test
    fun `cancel, window hide, and editor switch cancel active dictation and invalidate session token`() {
        val host = FakeVoiceEditorHost()
        val bridge = FakeVoiceBridge()
        val controller = KeyboardVoiceController(host) { bridge }
        controller.attachSuggestionStripView(stripView)

        // 1. Cancel button cancels bridge and invalidates token
        controller.onVoiceKeyTapped()
        val token1 = controller.currentSessionToken()
        controller.onVoiceStateChanged(VoiceDictationUiState(phase = VoiceDictationPhase.RECORDING))
        stripView.findViewById<View>(R.id.kb_voice_cancel_btn).performClick()
        assertEquals(1, bridge.cancelCount)
        assertTrue(controller.currentSessionToken() > token1)
        assertFalse(controller.commitDictatedText("late text after cancel"))
        assertEquals("", host.beforeCursor)

        // 2. Window hide cancels active dictation
        controller.onVoiceKeyTapped()
        controller.onVoiceStateChanged(VoiceDictationUiState(phase = VoiceDictationPhase.TRANSCRIBING))
        controller.onWindowHidden()
        assertEquals(2, bridge.cancelCount)
        assertFalse(controller.commitDictatedText("late text after hide"))
        assertEquals("", host.beforeCursor)

        // 3. Editor switch to a different app cancels active dictation and blocks delivery
        controller.onVoiceKeyTapped()
        controller.onVoiceStateChanged(VoiceDictationUiState(phase = VoiceDictationPhase.RECORDING))
        val otherEditor = EditorInfo().apply {
            packageName = "com.other.app"
            fieldId = 202
            inputType = InputType.TYPE_CLASS_TEXT
        }
        host.editorInfo = otherEditor
        controller.onEditorChanged(otherEditor)
        assertEquals(3, bridge.cancelCount)
        assertFalse(controller.commitDictatedText("leaked cross-app text"))
        assertEquals("", host.beforeCursor)
    }
}
