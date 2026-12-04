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
        var pendingContinue = false
        var pendingReconciliation = false
        var continueLiveCount = 0
        var finishContinueCleanupCount = 0
        var finishContinueRawCount = 0
        var discardContinueCount = 0
        var keepLiveCount = 0
        var useBatchCount = 0
        var dismissReconciliationCount = 0
        var emitCancelMessage = false
        var trimMemoryLevels = mutableListOf<Int>()
        var beginShutdownCount = 0
        var finishShutdownCount = 0

        override fun currentState(): RecordingStateMachine.State = state
        override fun isRecording(): Boolean = state == RecordingStateMachine.State.RECORDING
        override fun hasPendingContinue(): Boolean = pendingContinue
        override fun hasPendingReconciliation(): Boolean = pendingReconciliation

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
            if (emitCancelMessage) {
                listener.onUserMessage("Transcription cancelled")
            }
        }

        override fun continueLiveSession() {
            continueLiveCount++
            pendingContinue = false
            state = RecordingStateMachine.State.RECORDING
            listener.onCloudLiveContinued("preserved prefix")
        }

        override fun finishContinueWithPostCleanup() {
            finishContinueCleanupCount++
            pendingContinue = false
            state = RecordingStateMachine.State.TRANSCRIBING
            listener.onEnterTranscribingUi()
        }

        override fun finishContinueInsertRaw() {
            finishContinueRawCount++
            pendingContinue = false
            state = RecordingStateMachine.State.IDLE
        }

        override fun discardContinueSession() {
            discardContinueCount++
            pendingContinue = false
            state = RecordingStateMachine.State.IDLE
            if (emitCancelMessage) {
                listener.onUserMessage("Recording discarded")
            }
        }

        override fun chooseReconciliationKeepLive() {
            keepLiveCount++
            pendingReconciliation = false
            state = RecordingStateMachine.State.IDLE
        }

        override fun chooseReconciliationUseBatch() {
            useBatchCount++
            pendingReconciliation = false
            state = RecordingStateMachine.State.IDLE
        }

        override fun dismissReconciliation() {
            dismissReconciliationCount++
            pendingReconciliation = false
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

    @Test
    fun `forwards audioLevel, live connect-disconnect dual-audio batch fallback, and sanitized cleanup-failure fallback`() {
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
        val voiceHost = FakeVoiceHost()
        bridge.attachVoiceHost(voiceHost)
        bridge.onEditorChanged("com.example.notes", InputType.TYPE_CLASS_TEXT, 0)

        bridge.onVoiceKeyTapped()
        val control = createdControl!!
        assertTrue(control.listener.wantsAudioLevel())
        assertTrue(control.listener.supportsInteractiveLiveReconciliation())

        // Connecting -> Connected -> Live interim + 20 Hz audio level
        control.listener.onCloudLiveConnecting()
        assertEquals("Connecting…", voiceHost.states.last().statusText)
        assertFalse(voiceHost.states.last().isLiveConnected)

        control.listener.onCloudLiveConnected()
        assertTrue(voiceHost.states.last().isLiveConnected)
        assertFalse(voiceHost.states.last().isLiveDisconnected)

        control.listener.onCloudLiveInterim("live spoken words", bufferOnly = false)
        control.listener.onAudioLevel(0.75f)
        assertEquals(0.75f, voiceHost.states.last().audioLevel, 0.001f)
        assertEquals("live spoken words", voiceHost.states.last().partialText)

        // Cutoff warning + disconnect preserves partial text & flips amber disconnected state
        control.listener.onCloudLiveCutoffWarning(45_000L)
        assertEquals("0:45", voiceHost.states.last().countdownText)
        control.listener.onCloudLiveDisconnected(
            LiveDisconnectEvent(reason = CloudLiveFailureReason.NETWORK_ERROR.name.lowercase(), elapsedSec = 120),
        )
        assertTrue(voiceHost.states.last().isLiveDisconnected)
        assertEquals("Live dropped • Recording batch", voiceHost.states.last().statusText)
        assertEquals("live spoken words", voiceHost.states.last().partialText)

        control.listener.onCloudLiveDisconnected(
            LiveDisconnectEvent(reason = CloudLiveFailureReason.SESSION_LIMIT.name.lowercase(), elapsedSec = 540),
        )
        assertEquals("Live limit (9:00) • Recording batch", voiceHost.states.last().statusText)

        // Cleanup-failure fallback: delivers raw text + sanitized status notice without leaking raw error or transcript
        control.listener.deliverText(
            text = "raw private transcript",
            rawText = null,
            paidFallbackGroup = null,
            cleanupError = "HTTP 503 upstream provider key=secret raw body",
            feedbackDurationMs = 1500L,
            liveText = "live spoken words",
        )
        assertEquals(listOf("raw private transcript" to null), voiceHost.delivered)
        val fallbackState = voiceHost.states.last()
        assertEquals(VoiceDictationPhase.STATUS, fallbackState.phase)
        assertEquals("Cleanup unavailable • Raw text inserted", fallbackState.statusText)
        assertFalse(fallbackState.statusText.contains("503"))
        assertFalse(fallbackState.statusText.contains("raw private transcript"))

        // Subsequent onIdleUi() must not wipe the cleanup-fallback status pill
        control.listener.onIdleUi()
        assertEquals(VoiceDictationPhase.STATUS, voiceHost.states.last().phase)
    }

    @Test
    fun `CONTINUE_LIVE_SESSION pause-resume-finish-discard and ASK_ME reconciliation avoid lease leaks and suppress cancel toast`() {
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
        val voiceHost = FakeVoiceHost()
        bridge.attachVoiceHost(voiceHost)
        bridge.onEditorChanged("com.example.notes", InputType.TYPE_CLASS_TEXT, 0)

        bridge.onVoiceKeyTapped()
        val control = createdControl!!
        control.emitCancelMessage = true

        // 1. Paused for Continue -> Continue resumes with preserved prefix
        control.state = RecordingStateMachine.State.IDLE
        control.pendingContinue = true
        control.listener.onCloudLivePausedForContinue(
            "accumulated live words",
            LiveDisconnectEvent(reason = CloudLiveFailureReason.NETWORK_ERROR.name.lowercase(), elapsedSec = 60),
        )
        assertEquals(VoiceDictationPhase.LIVE_PAUSED, voiceHost.states.last().phase)
        assertTrue(voiceHost.states.last().canInsertPaused)

        bridge.onVoiceContinueLiveRequested()
        assertEquals(1, control.continueLiveCount)
        assertEquals(VoiceDictationPhase.RECORDING, voiceHost.states.last().phase)
        assertEquals("preserved prefix", voiceHost.states.last().partialText)

        // 2. Finish paused honors Live Post-Cleanup OFF (raw insert) vs ON (post-cleanup)
        LiveTranscriptionConfigStore.save(app, LiveTranscriptionConfig(postCleanupEnabled = false))
        control.state = RecordingStateMachine.State.IDLE
        control.pendingContinue = true
        bridge.onVoiceFinishPausedRequested()
        assertEquals(1, control.finishContinueRawCount)
        assertEquals(0, control.finishContinueCleanupCount)

        LiveTranscriptionConfigStore.save(app, LiveTranscriptionConfig(postCleanupEnabled = true))
        control.pendingContinue = true
        bridge.onVoiceFinishPausedRequested()
        assertEquals(1, control.finishContinueCleanupCount)

        // 3. Hide during pending continue discards continue session (no lease leak) and suppresses cancel error toast
        control.state = RecordingStateMachine.State.IDLE
        control.pendingContinue = true
        bridge.onKeyboardHidden()
        assertEquals(1, control.discardContinueCount)
        assertEquals(VoiceDictationPhase.IDLE, voiceHost.states.last().phase)
        assertFalse("Cancel toast must be suppressed on explicit cancel/hide", voiceHost.states.last().isError)

        // 4. ASK_ME reconciliation: Keep live, Use batch, and dismiss on cancel
        control.pendingReconciliation = true
        control.listener.onLiveReconciliationReady("live draft", batchPending = true)
        assertEquals(VoiceDictationPhase.LIVE_RECONCILIATION, voiceHost.states.last().phase)
        assertFalse(voiceHost.states.last().canUseBatch)

        control.listener.onLiveReconciliationBatchReady("live draft", "better batch text")
        assertTrue(voiceHost.states.last().canUseBatch)
        assertEquals("better batch text", voiceHost.states.last().partialText)

        bridge.onVoiceKeepLiveRequested()
        assertEquals(1, control.keepLiveCount)

        control.pendingReconciliation = true
        bridge.onVoiceUseBatchRequested()
        assertEquals(1, control.useBatchCount)

        control.pendingReconciliation = true
        bridge.onVoiceCancelRequested()
        assertEquals(1, control.dismissReconciliationCount)
        assertEquals(VoiceDictationPhase.IDLE, voiceHost.states.last().phase)
    }

    @Test
    fun `forwards keyboard visibility and handles bubble park-unpark toggle plus unavailable notice safely`() {
        val app = RuntimeEnvironment.getApplication()
        val visibilityEvents = mutableListOf<Boolean>()
        val notices = mutableListOf<String>()
        var bubbleAvailable = false
        var parkedState = false
        val listeners = mutableSetOf<(Boolean) -> Unit>()

        val bridge = RhemaKeyboardHostBridge(
            context = app,
            aiPolishAdapter = KeyboardAiPolishAdapter(app),
            postToMain = { it() },
            setKeyboardVisibleCallback = { visibilityEvents.add(it) },
            isBubbleAvailableCallback = { bubbleAvailable },
            isBubbleParkedCallback = { parkedState },
            setBubbleParkedCallback = { _, parked ->
                parkedState = parked
                listeners.forEach { it(parked) }
                true
            },
            addBubbleParkedListenerCallback = { listeners.add(it) },
            removeBubbleParkedListenerCallback = { listeners.remove(it) },
            showBubbleUnavailableNotice = { notices.add(it) },
        )

        val observedParked = mutableListOf<Boolean>()
        bridge.setBubbleParkedStateListener { observedParked.add(it) }

        bridge.onKeyboardShown()
        bridge.onKeyboardHidden()
        assertEquals(listOf(true, false), visibilityEvents)

        // Service unavailable -> returns false, shows concise notice, never flips parked state
        assertFalse(bridge.isFloatingBubbleAvailable())
        assertFalse(bridge.onToggleFloatingBubbleParked())
        assertFalse(bridge.isFloatingBubbleParked())
        assertEquals(listOf(RhemaKeyboardHostBridge.BUBBLE_UNAVAILABLE_NOTICE), notices)

        // Service available -> parks and unparks cleanly and notifies registered listener
        bubbleAvailable = true
        assertTrue(bridge.isFloatingBubbleAvailable())
        assertTrue(bridge.onToggleFloatingBubbleParked())
        assertTrue(bridge.isFloatingBubbleParked())
        assertTrue(bridge.onToggleFloatingBubbleParked())
        assertFalse(bridge.isFloatingBubbleParked())
        assertEquals(listOf(true, false), observedParked)

        // Destroy marks keyboard hidden and unregisters listener
        bridge.onHostDestroyed()
        assertEquals(listOf(true, false, false), visibilityEvents)
        assertTrue(listeners.isEmpty())
    }
}
