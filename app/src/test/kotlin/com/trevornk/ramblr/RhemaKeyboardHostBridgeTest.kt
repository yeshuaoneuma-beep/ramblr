// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.trevornk.ramblr

import android.content.Intent
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.KeyboardVoiceHost
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import com.yeshua.rhemacadence.keyboard.VoiceDictationPhase
import com.yeshua.rhemacadence.keyboard.VoiceDictationUiState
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RhemaKeyboardHostBridgeTest {

    private class FakeRuntimeControl(
        val listener: RuntimeListener,
    ) : DictationRuntimeControl {
        var state: RecordingStateMachine.State = RecordingStateMachine.State.IDLE
        var tapCount = 0
        var stopCount = 0
        var cancelRecordingCount = 0
        var cancelTranscriptionCount = 0
        var trimMemoryLevels = mutableListOf<Int>()
        var beginShutdownCount = 0
        var finishShutdownCount = 0

        override fun currentState(): RecordingStateMachine.State = state
        override fun isRecording(): Boolean = state == RecordingStateMachine.State.RECORDING

        override fun onTap() {
            tapCount++
            if (state == RecordingStateMachine.State.IDLE) {
                state = RecordingStateMachine.State.RECORDING
                listener.onRecordingStarted()
            } else if (state == RecordingStateMachine.State.RECORDING) {
                state = RecordingStateMachine.State.TRANSCRIBING
                listener.onEnterTranscribingUi()
            }
        }

        override fun stopAndTranscribe() {
            stopCount++
            state = RecordingStateMachine.State.TRANSCRIBING
            listener.onEnterTranscribingUi()
        }

        override fun cancelRecording(): Boolean {
            cancelRecordingCount++
            state = RecordingStateMachine.State.IDLE
            return true
        }

        override fun cancelTranscription() {
            cancelTranscriptionCount++
            state = RecordingStateMachine.State.IDLE
        }

        override fun onTrimMemory(level: Int) {
            trimMemoryLevels.add(level)
        }

        override fun onDefaultNetworkChanged() = Unit

        override fun beginShutdown() {
            beginShutdownCount++
        }

        override fun finishShutdownAndReleaseTranscribers() {
            finishShutdownCount++
        }
    }

    private class FakeVoiceHost(
        var sensitive: Boolean = false,
        var pkg: String? = "com.example.notes",
    ) : KeyboardVoiceHost {
        val states = mutableListOf<VoiceDictationUiState>()
        val delivered = mutableListOf<Pair<String, String?>>()

        override fun onVoiceStateChanged(state: VoiceDictationUiState) {
            states.add(state)
        }

        override fun commitDictatedText(text: String, rawText: String?): Boolean {
            delivered.add(text to rawText)
            return true
        }

        override fun isSensitiveOrIncognitoEditor(): Boolean = sensitive
        override fun currentEditorPackageName(): String? = pkg
    }

    @Before
    fun setUp() {
        ActiveDictationHostRegistry.resetForTest()
    }

    @After
    fun tearDown() {
        ActiveDictationHostRegistry.resetForTest()
        val app = RuntimeEnvironment.getApplication()
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardHostBridge(app, KeyboardAiPolishAdapter(app)))
    }

    @Test
    fun `unified voice dictation routes lifecycle states, delivers text, records history, and registers ActiveDictationHostRegistry`() {
        val app = RuntimeEnvironment.getApplication()
        val aiAdapter = KeyboardAiPolishAdapter(app)
        var createdControl: FakeRuntimeControl? = null
        val recordedHistory = mutableListOf<DictationHistoryEntry>()

        val bridge = RhemaKeyboardHostBridge(
            context = app,
            aiPolishAdapter = aiAdapter,
            runtimeFactory = { _, listener, _ ->
                FakeRuntimeControl(listener).also { createdControl = it }
            },
            recordHistory = { recordedHistory.add(it) },
            postToMain = { it() },
        )

        // Lazy construction: runtime is NOT created until first voice interaction
        assertNull("Runtime must be lazily constructed", createdControl)
        assertTrue(bridge.isVoiceDictationAvailable())

        val voiceHost = FakeVoiceHost()
        bridge.attachVoiceHost(voiceHost)
        bridge.onEditorChanged("com.example.notes", InputType.TYPE_CLASS_TEXT, 0)

        // ActiveDictationHostRegistry now has an IME host handle
        val activeHost = ActiveDictationHostRegistry.resolveActiveHost()
        assertNotNull(activeHost)
        assertEquals(DictationHostKind.IME, activeHost!!.first.kind)
        assertEquals(RecordingStateMachine.State.IDLE, activeHost.second)

        // Tap voice -> lazily creates runtime and enters RECORDING
        bridge.onVoiceKeyTapped()
        val control = createdControl
        assertNotNull(control)
        assertEquals(1, control!!.tapCount)
        assertEquals(VoiceDictationPhase.RECORDING, voiceHost.states.last().phase)

        // Streaming partial, countdown, transcribing, cleaning, and delivery
        control.listener.onStreamingPartial("hello world")
        assertEquals("hello world", voiceHost.states.last().partialText)
        control.listener.onRecordingCountdown(125_000L)
        assertEquals("2:05", voiceHost.states.last().countdownText)

        bridge.onVoiceKeyTapped()
        assertEquals(VoiceDictationPhase.TRANSCRIBING, voiceHost.states.last().phase)
        control.listener.onCleaningStarted()
        assertEquals(VoiceDictationPhase.CLEANING, voiceHost.states.last().phase)
        control.listener.onStageStatus("Retrying OpenAI…")
        assertEquals("Retrying OpenAI…", voiceHost.states.last().statusText)

        control.listener.deliverText(
            text = "Hello, world.",
            rawText = "hello world",
            paidFallbackGroup = null,
            cleanupError = null,
            feedbackDurationMs = 1200L,
        )
        assertEquals(listOf("Hello, world." to "hello world"), voiceHost.delivered)
        assertEquals(1, recordedHistory.size)
        assertEquals("Hello, world.", recordedHistory.first().cleanedText)
        assertEquals("hello world", recordedHistory.first().rawText)
        assertTrue(control.listener.allowsTranscriptRetention())
    }

    @Test
    fun `S1 blocks voice tap, transcript retention, and text delivery in sensitive or no-learning editors`() {
        val app = RuntimeEnvironment.getApplication()
        var createdControl: FakeRuntimeControl? = null
        val recordedHistory = mutableListOf<DictationHistoryEntry>()

        val bridge = RhemaKeyboardHostBridge(
            context = app,
            aiPolishAdapter = KeyboardAiPolishAdapter(app),
            runtimeFactory = { _, listener, _ ->
                FakeRuntimeControl(listener).also { createdControl = it }
            },
            recordHistory = { recordedHistory.add(it) },
            postToMain = { it() },
        )

        val voiceHost = FakeVoiceHost(sensitive = true, pkg = "com.bank.app")
        bridge.attachVoiceHost(voiceHost)
        bridge.onEditorChanged(
            "com.bank.app",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            0,
        )

        bridge.onVoiceKeyTapped()
        assertNull("Runtime must NEVER be created/invoked for sensitive fields", createdControl)
        assertEquals(VoiceDictationPhase.STATUS, voiceHost.states.last().phase)
        assertTrue(voiceHost.states.last().isError)
        assertFalse(bridge.allowsTranscriptRetentionForCurrentEditor())

        // Now start in normal editor, then switch to no-learning/incognito before delivery -> cancels & blocks delivery
        voiceHost.sensitive = false
        bridge.onEditorChanged("com.example.notes", InputType.TYPE_CLASS_TEXT, 0)
        bridge.onVoiceKeyTapped()
        val control = createdControl!!
        assertEquals(RecordingStateMachine.State.RECORDING, control.state)

        // Editor flips to IME_FLAG_NO_PERSONALIZED_LEARNING -> cancels active dictation & refuses delivery
        bridge.onEditorChanged("com.example.incognito", InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertEquals(1, control.cancelRecordingCount)
        assertFalse(control.listener.allowsTranscriptRetention())

        control.listener.deliverText("leaked", null, null, null, 0L)
        assertTrue("Text must NEVER be delivered to sensitive/incognito editor", voiceHost.delivered.isEmpty())
        assertTrue("History must NEVER be recorded for sensitive/incognito editor", recordedHistory.isEmpty())
    }

    @Test
    fun `hide, trimMemory, destroy teardown, settings launch, and engine status forwarding work cleanly`() {
        val app = RuntimeEnvironment.getApplication()
        var createdControl: FakeRuntimeControl? = null

        val bridge = RhemaKeyboardHostBridge(
            context = app,
            aiPolishAdapter = KeyboardAiPolishAdapter(app),
            runtimeFactory = { _, listener, _ ->
                FakeRuntimeControl(listener).also { createdControl = it }
            },
            postToMain = { it() },
        )
        RhemaKeyboardBridgeRegistry.register(bridge)

        // Engine status forwarding through RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus()
        val readyStatus = KeyboardEngineStatus.UNINITIALIZED.copy(
            jniLoaded = true,
            activeLocaleTag = "en-US",
            mainDictStatus = MainDictStatus.LOADED,
            updatedAtMs = 42L,
        )
        bridge.onEngineStatusUpdated(readyStatus)
        assertEquals(readyStatus, bridge.getLatestEngineStatus())
        assertEquals(readyStatus, RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus())

        // Settings launch
        bridge.onOpenKeyboardSettings()
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(KeyboardSettingsActivity::class.java.name, started.component?.className)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)

        // Active session -> hide cancels recording -> trimMemory forwards -> destroy tears down & unregisters host
        val voiceHost = FakeVoiceHost()
        bridge.attachVoiceHost(voiceHost)
        bridge.onEditorChanged("com.example.notes", InputType.TYPE_CLASS_TEXT, 0)
        bridge.onVoiceKeyTapped()
        val control = createdControl!!
        assertEquals(RecordingStateMachine.State.RECORDING, control.state)

        bridge.onKeyboardHidden()
        assertEquals(1, control.cancelRecordingCount)
        assertEquals(VoiceDictationPhase.IDLE, voiceHost.states.last().phase)

        bridge.onHostTrimMemory(15)
        assertEquals(listOf(15), control.trimMemoryLevels)

        bridge.onHostDestroyed()
        assertEquals(1, control.beginShutdownCount)
        assertEquals(1, control.finishShutdownCount)
        assertNull("ActiveDictationHostRegistry IME handle must be unregistered on destroy", ActiveDictationHostRegistry.resolveActiveHost())
    }
}
