// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.trevornk.ramblr

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.KeyboardTranslationLanguage
import com.yeshua.rhemacadence.keyboard.KeyboardTranslationResult
import com.yeshua.rhemacadence.keyboard.KeyboardVoiceHost
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge
import com.yeshua.rhemacadence.keyboard.VoiceDictationPhase
import com.yeshua.rhemacadence.keyboard.VoiceDictationUiState
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Narrow internal control interface over [DictationRuntime] so host-bridge unit tests can inject
 * deterministic fakes without touching audio hardware or native transcriber binaries.
 */
internal interface DictationRuntimeControl {
    fun currentState(): RecordingStateMachine.State
    fun isRecording(): Boolean
    fun hasPendingContinue(): Boolean = false
    fun hasPendingReconciliation(): Boolean = false
    fun onTap()
    fun stopAndTranscribe()
    fun cancelRecording(): Boolean
    fun cancelTranscription()
    fun continueLiveSession() = Unit
    fun finishContinueWithPostCleanup() = Unit
    fun finishContinueInsertRaw() = Unit
    fun discardContinueSession() = Unit
    fun chooseReconciliationKeepLive() = Unit
    fun chooseReconciliationUseBatch() = Unit
    fun dismissReconciliation() = Unit
    fun onTrimMemory(level: Int)
    fun onDefaultNetworkChanged()
    fun beginShutdown()
    fun finishShutdownAndReleaseTranscribers()
}

private class RealDictationRuntimeControl(
    private val runtime: DictationRuntime,
) : DictationRuntimeControl {
    override fun currentState(): RecordingStateMachine.State = runtime.currentState()
    override fun isRecording(): Boolean = runtime.isRecording()
    override fun hasPendingContinue(): Boolean = runtime.hasPendingContinue()
    override fun hasPendingReconciliation(): Boolean = runtime.hasPendingReconciliation()
    override fun onTap() = runtime.onTap()
    override fun stopAndTranscribe() = runtime.stopAndTranscribe()
    override fun cancelRecording(): Boolean = runtime.cancelRecording()
    override fun cancelTranscription() = runtime.cancelTranscription()
    override fun continueLiveSession() = runtime.continueLiveSession()
    override fun finishContinueWithPostCleanup() = runtime.finishContinueWithPostCleanup()
    override fun finishContinueInsertRaw() = runtime.finishContinueInsertRaw()
    override fun discardContinueSession() = runtime.discardContinueSession()
    override fun chooseReconciliationKeepLive() = runtime.chooseReconciliationKeepLive()
    override fun chooseReconciliationUseBatch() = runtime.chooseReconciliationUseBatch()
    override fun dismissReconciliation() = runtime.dismissReconciliation()
    override fun onTrimMemory(level: Int) = runtime.onTrimMemory(level)
    override fun onDefaultNetworkChanged() = runtime.onDefaultNetworkChanged()
    override fun beginShutdown() = runtime.beginShutdown()
    override fun finishShutdownAndReleaseTranscribers() = runtime.finishShutdownAndReleaseTranscribers()
}

/**
 * Production `:app` host bridge connecting `:keyboard`'s [com.yeshua.rhemacadence.keyboard.RhemaLatinIME]
 * to Rhema Cadence's unified voice-to-AI [DictationRuntime], [ActiveDictationHostRegistry],
 * [KeyboardAiPolishAdapter], and [KeyboardSettingsActivity].
 *
 * Construction is deliberately lightweight (zero native/network/runtime work in `Application.onCreate()`).
 * [DictationRuntime] is lazily constructed on first voice dictation interaction and torn down
 * cleanly on host destruction without leaking IME instances, audio leases, or native models.
 */
class RhemaKeyboardHostBridge internal constructor(
    context: Context,
    private val aiPolishAdapter: KeyboardAiPolishAdapter,
    private val leaseRegistry: DictationSessionLeaseRegistry = ProcessDictationSessionLeaseRegistry,
    private val runtimeFactory: ((Context, RuntimeListener, DictationSessionLeaseRegistry) -> DictationRuntimeControl)? = null,
    private val registerActiveHost: (DictationHostHandle) -> Unit = ActiveDictationHostRegistry::register,
    private val unregisterActiveHost: (DictationHostHandle) -> Unit = ActiveDictationHostRegistry::unregister,
    private val recordHistory: ((DictationHistoryEntry) -> Unit)? = null,
    private val postToMain: (() -> Unit) -> Unit = { action ->
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            Handler(Looper.getMainLooper()).post(action)
        }
    },
    private val setKeyboardVisibleCallback: (Boolean) -> Unit = WhisperAccessibilityService::setRhemaKeyboardVisible,
    private val isBubbleAvailableCallback: () -> Boolean = WhisperAccessibilityService::isBubbleAvailable,
    private val isBubbleParkedCallback: (Context) -> Boolean = WhisperAccessibilityService::isBubbleParked,
    private val setBubbleParkedCallback: (Context, Boolean) -> Boolean = WhisperAccessibilityService::setBubbleParked,
    private val addBubbleParkedListenerCallback: ((Boolean) -> Unit) -> Unit =
        WhisperAccessibilityService::addBubbleParkedListener,
    private val removeBubbleParkedListenerCallback: ((Boolean) -> Unit) -> Unit =
        WhisperAccessibilityService::removeBubbleParkedListener,
    private val showBubbleUnavailableNotice: (String) -> Unit = { message ->
        Toast.makeText(context.applicationContext ?: context, message, Toast.LENGTH_SHORT).show()
    },
) : RhemaKeyboardBridge {

    constructor(context: Context, aiPolishAdapter: KeyboardAiPolishAdapter) : this(
        context = context,
        aiPolishAdapter = aiPolishAdapter,
        leaseRegistry = ProcessDictationSessionLeaseRegistry,
    )

    private val appContext: Context = context.applicationContext ?: context
    private val historyStore by lazy { DictationHistoryStore.forContext(appContext) }

    @Volatile
    private var latestEngineStatus: KeyboardEngineStatus = KeyboardEngineStatus.UNINITIALIZED

    @Volatile
    private var voiceHostRef: WeakReference<KeyboardVoiceHost>? = null

    @Volatile
    private var currentPackageName: String? = null

    @Volatile
    private var currentInputType: Int = 0

    @Volatile
    private var currentImeOptions: Int = 0

    @Volatile
    private var currentUiState: VoiceDictationUiState = VoiceDictationUiState()

    @Volatile
    private var pendingErrorStatusOnIdle: Boolean = false

    @Volatile
    private var suppressUserMessagesDuringCancel: Boolean = false

    private val lifecycleLock = Any()
    private var runtimeControl: DictationRuntimeControl? = null
    private var nativeInitialization: ImeNativeRuntimeTaskQueue.Initialization? = null
    private var modelReadyReload: ImeModelReadyReload? = null
    private var activeHostHandle: DictationHostHandle? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var bubbleParkedListener: ((Boolean) -> Unit)? = null
    private var migrationsRun: Boolean = false
    private val activeTranslateCall = AtomicReference<InFlightCall?>(null)
    private val translateCursor = CleanupWaterfallCursor()
    private val translateExecutor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "rhema-kb-inline-translate").apply { isDaemon = true }
        }
    }

    override fun isVoiceDictationAvailable(): Boolean = true

    override fun getLatestEngineStatus(): KeyboardEngineStatus = latestEngineStatus

    override fun onEngineStatusUpdated(status: KeyboardEngineStatus) {
        latestEngineStatus = status
    }

    override fun onOpenKeyboardSettings() {
        val intent = Intent(appContext, KeyboardSettingsActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        appContext.startActivity(intent)
    }

    override fun onOpenKeyboardSettingsPage(pageKey: String) {
        val intent = Intent(appContext, KeyboardSettingsActivity::class.java).apply {
            putExtra(KeyboardSettingsActivity.EXTRA_INITIAL_PAGE, pageKey)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        appContext.startActivity(intent)
    }

    override fun attachVoiceHost(host: KeyboardVoiceHost?) {
        synchronized(lifecycleLock) {
            if (host == null) {
                voiceHostRef = null
                unregisterActiveHostLocked()
                return
            }
            voiceHostRef = WeakReference(host)
            registerActiveHostLocked()
            registerNetworkCallbackLocked()
        }
    }

    override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) {
        currentPackageName = packageName
        currentInputType = inputType
        currentImeOptions = imeOptions
        cancelInlineTranslation()
        if (isBlockedEditor()) {
            cancelActiveDictationInternal(pushIdle = false)
        }
    }

    override fun onVoiceKeyTapped() {
        val host = voiceHostRef?.get() ?: return
        if (isBlockedEditor()) {
            cancelActiveDictationInternal(pushIdle = false)
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = "Voice disabled in sensitive fields",
                    isError = true,
                ),
            )
            return
        }

        val currentRuntime = synchronized(lifecycleLock) { runtimeControl }
        val isStartingFresh = currentRuntime == null ||
            (currentRuntime.currentState() == RecordingStateMachine.State.IDLE &&
                !currentRuntime.hasPendingContinue() &&
                !currentRuntime.hasPendingReconciliation())
        if (isStartingFresh) {
            val pkg = host.currentEditorPackageName() ?: currentPackageName
            if (PerAppExclusionStore.isExcluded(appContext, pkg)) {
                pushUiState(
                    VoiceDictationUiState(
                        phase = VoiceDictationPhase.STATUS,
                        statusText = "Dictation paused for this app",
                        isError = false,
                    ),
                )
                return
            }
        }

        pendingErrorStatusOnIdle = false
        val control = ensureRuntime()
        control.onTap()
    }

    override fun onVoiceCancelRequested() {
        cancelActiveDictationInternal(pushIdle = true)
    }

    override fun onVoiceContinueLiveRequested() {
        if (voiceHostRef?.get() == null) return
        if (isBlockedEditor()) {
            cancelActiveDictationInternal(pushIdle = false)
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = "Voice disabled in sensitive fields",
                    isError = true,
                ),
            )
            return
        }
        val control = synchronized(lifecycleLock) { runtimeControl } ?: return
        if (!control.hasPendingContinue()) return
        pendingErrorStatusOnIdle = false
        control.continueLiveSession()
    }

    override fun onVoiceFinishPausedRequested() {
        if (voiceHostRef?.get() == null) return
        if (isBlockedEditor()) {
            cancelActiveDictationInternal(pushIdle = false)
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = "Voice disabled in sensitive fields",
                    isError = true,
                ),
            )
            return
        }
        val control = synchronized(lifecycleLock) { runtimeControl } ?: return
        if (!control.hasPendingContinue()) return
        pendingErrorStatusOnIdle = false
        if (LiveTranscriptionConfigStore.load(appContext).postCleanupEnabled) {
            control.finishContinueWithPostCleanup()
        } else {
            control.finishContinueInsertRaw()
        }
    }

    override fun onVoiceKeepLiveRequested() {
        if (voiceHostRef?.get() == null) return
        if (isBlockedEditor()) {
            cancelActiveDictationInternal(pushIdle = false)
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = "Voice disabled in sensitive fields",
                    isError = true,
                ),
            )
            return
        }
        val control = synchronized(lifecycleLock) { runtimeControl } ?: return
        if (!control.hasPendingReconciliation()) return
        pendingErrorStatusOnIdle = false
        control.chooseReconciliationKeepLive()
    }

    override fun onVoiceUseBatchRequested() {
        if (voiceHostRef?.get() == null) return
        if (isBlockedEditor()) {
            cancelActiveDictationInternal(pushIdle = false)
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = "Voice disabled in sensitive fields",
                    isError = true,
                ),
            )
            return
        }
        val control = synchronized(lifecycleLock) { runtimeControl } ?: return
        if (!control.hasPendingReconciliation()) return
        pendingErrorStatusOnIdle = false
        control.chooseReconciliationUseBatch()
    }

    override fun onKeyboardShown() {
        setKeyboardVisibleCallback(true)
    }

    override fun onKeyboardHidden() {
        setKeyboardVisibleCallback(false)
        cancelInlineTranslation()
        cancelActiveDictationInternal(pushIdle = true)
    }

    override fun isFloatingBubbleParked(): Boolean = isBubbleParkedCallback(appContext)

    override fun isFloatingBubbleAvailable(): Boolean = isBubbleAvailableCallback()

    override fun onToggleFloatingBubbleParked(): Boolean {
        if (!isBubbleAvailableCallback()) {
            postToMain { showBubbleUnavailableNotice(BUBBLE_UNAVAILABLE_NOTICE) }
            return false
        }
        val targetParked = !isBubbleParkedCallback(appContext)
        return setBubbleParkedCallback(appContext, targetParked)
    }

    override fun setBubbleParkedStateListener(listener: ((Boolean) -> Unit)?) {
        synchronized(lifecycleLock) {
            bubbleParkedListener?.let { prev -> removeBubbleParkedListenerCallback(prev) }
            bubbleParkedListener = listener
            if (listener != null) {
                addBubbleParkedListenerCallback(listener)
            }
        }
    }

    override fun onHostTrimMemory(level: Int) {
        val control = synchronized(lifecycleLock) { runtimeControl }
        control?.onTrimMemory(level)
    }

    override fun onHostDestroyed() {
        setKeyboardVisibleCallback(false)
        cancelInlineTranslation()
        val controlToTeardown: DictationRuntimeControl?
        val initToTeardown: ImeNativeRuntimeTaskQueue.Initialization?
        synchronized(lifecycleLock) {
            voiceHostRef = null
            bubbleParkedListener?.let { prev -> removeBubbleParkedListenerCallback(prev) }
            bubbleParkedListener = null
            unregisterActiveHostLocked()
            unregisterNetworkCallbackLocked()
            modelReadyReload?.let { reload ->
                modelReadyReload = null
                ProcessActiveImeModelReadyReload.unregister(reload)
            }
            controlToTeardown = runtimeControl
            initToTeardown = nativeInitialization
            runtimeControl = null
            nativeInitialization = null
            pendingErrorStatusOnIdle = false
            currentUiState = VoiceDictationUiState()
        }

        if (controlToTeardown != null) {
            runCatching { controlToTeardown.beginShutdown() }
            if (initToTeardown != null) {
                ProcessImeNativeRuntimeTasks.enqueueTeardown(initToTeardown) {
                    runCatching { controlToTeardown.finishShutdownAndReleaseTranscribers() }
                }
            } else {
                runCatching { controlToTeardown.finishShutdownAndReleaseTranscribers() }
            }
        }
    }

    internal fun isBlockedEditor(): Boolean {
        val host = voiceHostRef?.get()
        if (host != null && host.isSensitiveOrIncognitoEditor()) return true
        val policy = imeEditorPolicy(currentInputType, currentImeOptions)
        if (!policy.allowsDictation) return true
        if ((currentImeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true
        return false
    }

    internal fun allowsTranscriptRetentionForCurrentEditor(): Boolean {
        if (isBlockedEditor()) return false
        return imeEditorPolicy(currentInputType, currentImeOptions).allowsRetention
    }

    private fun cancelActiveDictationInternal(pushIdle: Boolean) {
        val control = synchronized(lifecycleLock) { runtimeControl }
        pendingErrorStatusOnIdle = false
        if (control != null) {
            suppressUserMessagesDuringCancel = true
            try {
                when {
                    control.hasPendingContinue() -> runCatching { control.discardContinueSession() }
                    control.hasPendingReconciliation() -> runCatching { control.dismissReconciliation() }
                    else -> when (control.currentState()) {
                        RecordingStateMachine.State.RECORDING -> runCatching { control.cancelRecording() }
                        RecordingStateMachine.State.TRANSCRIBING -> runCatching { control.cancelTranscription() }
                        RecordingStateMachine.State.IDLE -> Unit
                    }
                }
            } finally {
                suppressUserMessagesDuringCancel = false
            }
        }
        if (pushIdle) {
            pushUiState(VoiceDictationUiState(phase = VoiceDictationPhase.IDLE))
        }
    }

    private fun ensureRuntime(): DictationRuntimeControl {
        synchronized(lifecycleLock) {
            runtimeControl?.let { return it }

            if (!migrationsRun) {
                migrationsRun = true
                runCatching { CustomPersonaStore.ensureLegacySeeded(appContext) }
                runCatching { ProviderChainMigration.runIfNeeded(appContext) }
                runCatching { ProviderAccountMigration.runIfNeeded(appContext) }
            }

            val listener = createRuntimeListener()
            val injected = runtimeFactory
            val created: DictationRuntimeControl = if (injected != null) {
                injected(appContext, listener, leaseRegistry)
            } else {
                val realRuntime = DictationRuntime(
                    context = appContext,
                    listener = listener,
                    leaseRegistry = leaseRegistry,
                    cloudLiveFactory = { CloudLiveWiring.factoryOrNull(appContext) },
                    backgroundWork = BackgroundTranscriptionService.work(appContext),
                )
                val init = ProcessImeNativeRuntimeTasks.enqueueInitialization(
                    local = realRuntime::initLocalModel,
                    streaming = realRuntime::initStreamingModel,
                )
                nativeInitialization = init
                val reload = ProcessImeNativeRuntimeTasks.newModelReadyReload(
                    initialization = init,
                    reloadLocal = realRuntime::initLocalModel,
                    reloadStreaming = realRuntime::initStreamingModel,
                )
                modelReadyReload = reload
                ProcessActiveImeModelReadyReload.register(reload)
                RealDictationRuntimeControl(realRuntime)
            }

            runtimeControl = created
            registerNetworkCallbackLocked()
            return created
        }
    }

    private fun createRuntimeListener(): RuntimeListener = object : RuntimeListener {
        override fun wantsAudioLevel(): Boolean = true

        override fun onAudioLevel(level: Float) {
            val current = currentUiState
            if (current.phase != VoiceDictationPhase.RECORDING) return
            pushUiState(current.copy(audioLevel = level.coerceIn(0f, 1f)))
        }

        override fun onUserMessage(message: String) {
            if (suppressUserMessagesDuringCancel || message.isBlank()) return
            pendingErrorStatusOnIdle = true
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = message,
                    isError = true,
                ),
            )
        }

        override fun onRecordingStartRequested() {
            pendingErrorStatusOnIdle = false
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.RECORDING,
                    statusText = "Listening…",
                ),
            )
        }

        override fun onRecordingStartFailed() {
            pendingErrorStatusOnIdle = true
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = "Microphone unavailable",
                    isError = true,
                ),
            )
        }

        override fun onRecordingStarted() {
            pendingErrorStatusOnIdle = false
            val preservedPartial = if (currentUiState.phase == VoiceDictationPhase.RECORDING) {
                currentUiState.partialText
            } else {
                ""
            }
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.RECORDING,
                    statusText = "Listening…",
                    partialText = preservedPartial,
                ),
            )
        }

        override fun onRecordingCountdown(remainingMs: Long) {
            val current = currentUiState
            if (current.phase != VoiceDictationPhase.RECORDING) return
            pushUiState(
                current.copy(
                    countdownText = RecordingCountdown.formatRemaining(remainingMs),
                ),
            )
        }

        override fun onCloudLiveConnecting() {
            pendingErrorStatusOnIdle = false
            val preservedPartial = if (currentUiState.phase == VoiceDictationPhase.RECORDING) {
                currentUiState.partialText
            } else {
                ""
            }
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.RECORDING,
                    statusText = "Connecting…",
                    partialText = preservedPartial,
                    isLiveConnected = false,
                    isLiveDisconnected = false,
                ),
            )
        }

        override fun onCloudLiveConnected() {
            val current = currentUiState
            if (current.phase != VoiceDictationPhase.RECORDING) return
            pushUiState(
                current.copy(
                    statusText = "Listening…",
                    isLiveConnected = true,
                    isLiveDisconnected = false,
                ),
            )
        }

        override fun onCloudLiveCutoffWarning(remainingMs: Long) {
            val current = currentUiState
            if (current.phase != VoiceDictationPhase.RECORDING) return
            pushUiState(
                current.copy(
                    countdownText = RecordingCountdown.formatRemaining(remainingMs),
                ),
            )
        }

        override fun onCloudLiveDisconnected(event: LiveDisconnectEvent) {
            val current = currentUiState
            if (current.phase != VoiceDictationPhase.RECORDING) return
            val status = if (event.reason == CloudLiveFailureReason.SESSION_LIMIT.name.lowercase(Locale.US)) {
                "Live limit (9:00) • Recording batch"
            } else {
                "Live dropped • Recording batch"
            }
            pushUiState(
                current.copy(
                    statusText = status,
                    isLiveConnected = false,
                    isLiveDisconnected = true,
                ),
            )
        }

        override fun onCloudLivePausedForContinue(
            accumulatedLiveText: String,
            event: LiveDisconnectEvent,
        ) {
            pendingErrorStatusOnIdle = false
            val status = if (event.reason == CloudLiveFailureReason.SESSION_LIMIT.name.lowercase(Locale.US)) {
                "Live limit (9:00) • Paused"
            } else {
                "Live paused"
            }
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.LIVE_PAUSED,
                    statusText = status,
                    partialText = accumulatedLiveText,
                    isLiveDisconnected = true,
                    canInsertPaused = accumulatedLiveText.isNotBlank(),
                ),
            )
        }

        override fun onCloudLiveContinued(preservedPrefix: String) {
            pendingErrorStatusOnIdle = false
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.RECORDING,
                    statusText = "Connecting…",
                    partialText = preservedPrefix,
                    isLiveConnected = false,
                    isLiveDisconnected = false,
                ),
            )
        }

        override fun supportsInteractiveLiveReconciliation(): Boolean =
            voiceHostRef?.get() != null && !isBlockedEditor()

        override fun onLiveReconciliationReady(liveText: String, batchPending: Boolean) {
            pendingErrorStatusOnIdle = false
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.LIVE_RECONCILIATION,
                    statusText = if (batchPending) "Preparing batch…" else "Choose transcript",
                    partialText = liveText,
                    isLiveDisconnected = true,
                    canUseBatch = !batchPending,
                ),
            )
        }

        override fun onLiveReconciliationBatchReady(liveText: String, batchText: String) {
            pendingErrorStatusOnIdle = false
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.LIVE_RECONCILIATION,
                    statusText = "Batch ready",
                    partialText = batchText,
                    isLiveDisconnected = true,
                    canUseBatch = true,
                ),
            )
        }

        override fun onEnterTranscribingUi() {
            pendingErrorStatusOnIdle = false
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.TRANSCRIBING,
                    statusText = "Transcribing…",
                ),
            )
        }

        override fun onCleaningStarted() {
            pendingErrorStatusOnIdle = false
            pushUiState(
                VoiceDictationUiState(
                    phase = VoiceDictationPhase.CLEANING,
                    statusText = "Cleaning…",
                ),
            )
        }

        override fun onStageStatus(statusText: String) {
            if (statusText.isBlank()) return
            val current = currentUiState
            if (current.phase == VoiceDictationPhase.RECORDING ||
                current.phase == VoiceDictationPhase.TRANSCRIBING ||
                current.phase == VoiceDictationPhase.CLEANING
            ) {
                pushUiState(current.copy(statusText = statusText))
            }
        }

        override fun onIdleUi() {
            if (pendingErrorStatusOnIdle) {
                pendingErrorStatusOnIdle = false
                return
            }
            pushUiState(VoiceDictationUiState(phase = VoiceDictationPhase.IDLE))
        }

        override fun onStreamingTeardown() = Unit

        override fun onStreamingPartial(text: String) {
            val current = currentUiState
            if (current.phase != VoiceDictationPhase.RECORDING) return
            pushUiState(current.copy(partialText = text))
        }

        override fun onCloudLiveInterim(text: String, bufferOnly: Boolean) {
            val current = currentUiState
            if (current.phase != VoiceDictationPhase.RECORDING) return
            pushUiState(current.copy(partialText = text))
        }

        override fun deliverText(
            text: String,
            rawText: String?,
            paidFallbackGroup: CleanupStepGroup?,
            cleanupError: String?,
            feedbackDurationMs: Long,
        ) {
            deliverText(text, rawText, paidFallbackGroup, cleanupError, feedbackDurationMs, liveText = null)
        }

        override fun deliverText(
            text: String,
            rawText: String?,
            paidFallbackGroup: CleanupStepGroup?,
            cleanupError: String?,
            feedbackDurationMs: Long,
            liveText: String?,
        ) {
            val host = voiceHostRef?.get()
            if (host == null || isBlockedEditor() || host.isSensitiveOrIncognitoEditor()) {
                return
            }
            val committed = host.commitDictatedText(text = text, rawText = rawText)
            if (committed) {
                runCatching { DictationHaptics.forContext(appContext).onTextInserted() }
                if (allowsTranscriptRetentionForCurrentEditor()) {
                    val entry = DictationHistoryEntry(
                        timestamp = System.currentTimeMillis(),
                        rawText = rawText ?: text,
                        cleanedText = if (rawText != null) text else null,
                        paidFallbackGroup = paidFallbackGroup,
                        liveText = liveText,
                        insertedSource = if (rawText != null) "cleaned" else "raw",
                    )
                    persistHistoryEntry(entry)
                }
                if (!cleanupError.isNullOrBlank()) {
                    pendingErrorStatusOnIdle = true
                    pushUiState(
                        VoiceDictationUiState(
                            phase = VoiceDictationPhase.STATUS,
                            statusText = "Cleanup unavailable • Raw text inserted",
                            isError = false,
                        ),
                    )
                }
            }
        }

        override fun foregroundPackageName(): String? =
            voiceHostRef?.get()?.currentEditorPackageName() ?: currentPackageName

        override fun allowsTranscriptRetention(): Boolean = allowsTranscriptRetentionForCurrentEditor()

        override fun translationTarget(): String? = KeyboardTranslation.target(appContext)?.englishName
    }

    private fun persistHistoryEntry(entry: DictationHistoryEntry) {
        val overrideRecorder = recordHistory
        if (overrideRecorder != null) {
            overrideRecorder(entry)
            return
        }
        val enabled = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DICTATION_HISTORY_ENABLED, true)
        if (!enabled) return
        ImeHistoryWriteExecutor.execute {
            runCatching { historyStore.upsert(entry) }
                .onFailure { Log.w(TAG, "Failed to persist keyboard dictation history") }
        }
    }

    private fun pushUiState(state: VoiceDictationUiState) {
        currentUiState = state
        val host = voiceHostRef?.get() ?: return
        postToMain {
            voiceHostRef?.get()?.onVoiceStateChanged(state)
        }
    }

    private fun registerActiveHostLocked() {
        unregisterActiveHostLocked()
        val handle = object : DictationHostHandle {
            override val kind: DictationHostKind = DictationHostKind.IME

            override fun currentState(): RecordingStateMachine.State =
                synchronized(lifecycleLock) { runtimeControl?.currentState() }
                    ?: RecordingStateMachine.State.IDLE

            override fun canStartFromIdle(): Boolean =
                voiceHostRef?.get() != null && !isBlockedEditor()

            override fun requestToggleRecording(): Boolean {
                if (voiceHostRef?.get() == null) return false
                postToMain {
                    val control = synchronized(lifecycleLock) { runtimeControl }
                    when (control?.currentState() ?: RecordingStateMachine.State.IDLE) {
                        RecordingStateMachine.State.IDLE -> onVoiceKeyTapped()
                        RecordingStateMachine.State.RECORDING -> control?.stopAndTranscribe()
                        RecordingStateMachine.State.TRANSCRIBING -> Unit
                    }
                }
                return true
            }

            override fun requestCancelActive(): Boolean {
                val control = synchronized(lifecycleLock) { runtimeControl }
                val hasActivePending = control != null &&
                    (control.hasPendingContinue() || control.hasPendingReconciliation())
                if (voiceHostRef?.get() == null && control == null && !hasActivePending) {
                    return false
                }
                postToMain { onVoiceCancelRequested() }
                return true
            }
        }
        activeHostHandle = handle
        registerActiveHost(handle)
    }

    private fun unregisterActiveHostLocked() {
        activeHostHandle?.let { unregisterActiveHost(it) }
        activeHostHandle = null
    }

    private fun registerNetworkCallbackLocked() {
        if (networkCallback != null) return
        val cm = runCatching { appContext.getSystemService(ConnectivityManager::class.java) }.getOrNull() ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                aiPolishAdapter.onNetworkChanged()
                synchronized(lifecycleLock) { runtimeControl }?.onDefaultNetworkChanged()
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }.onFailure {
            Log.w(TAG, "Could not register network callback for keyboard bridge")
        }
    }

    private fun unregisterNetworkCallbackLocked() {
        val callback = networkCallback ?: return
        networkCallback = null
        runCatching {
            appContext.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        }.onFailure {
            Log.w(TAG, "Could not unregister network callback for keyboard bridge")
        }
    }

    // ---- Inline Translate Bridge (reusing KeyboardTranslation + KeyboardTranslationRouting) ----

    override fun getTranslationLanguages(): List<KeyboardTranslationLanguage> =
        KeyboardTranslation.ALL.map { lang ->
            KeyboardTranslationLanguage(
                code = lang.code,
                englishName = lang.englishName,
                nativeName = lang.nativeName,
            )
        }

    override fun getInlineTranslateSourceCode(): String {
        val raw = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_INLINE_TRANSLATE_SOURCE, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return raw?.takeIf { KeyboardTranslation.byCode(it) != null } ?: "auto"
    }

    override fun setInlineTranslateSourceCode(code: String) {
        val trimmed = code.trim()
        val normalized = if (trimmed.isEmpty() || trimmed.equals("auto", ignoreCase = true)) {
            null
        } else {
            trimmed.takeIf { KeyboardTranslation.byCode(it) != null }
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            if (normalized == null) remove(KEY_INLINE_TRANSLATE_SOURCE) else putString(KEY_INLINE_TRANSLATE_SOURCE, normalized)
        }.apply()
    }

    override fun getInlineTranslateTargetCode(): String {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val explicit = prefs.getString(KEY_INLINE_TRANSLATE_TARGET, null)
            ?.trim()
            ?.takeIf { KeyboardTranslation.byCode(it) != null }
        if (explicit != null) return explicit
        val dictationTarget = KeyboardTranslation.target(appContext)?.code
        if (dictationTarget != null) return dictationTarget
        val chosenFirst = KeyboardTranslation.chosen(appContext).firstOrNull()?.code
        if (chosenFirst != null) return chosenFirst
        return DEFAULT_INLINE_TRANSLATE_TARGET
    }

    override fun setInlineTranslateTargetCode(code: String) {
        val normalized = code.trim().takeIf { KeyboardTranslation.byCode(it) != null } ?: return
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_INLINE_TRANSLATE_TARGET, normalized)
            .apply()
    }

    override fun isInlineTranslateAvailable(): Boolean =
        KeyboardTranslationReadiness.cloudReady(appContext) && !KeyboardTranslationReadiness.consentMissing(appContext)

    override fun translateInlineText(
        text: String,
        sourceCode: String,
        targetCode: String,
        onResult: (KeyboardTranslationResult) -> Unit,
    ) {
        if (isBlockedEditor()) {
            onResult(KeyboardTranslationResult.Failure("Translate disabled in sensitive fields"))
            return
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            onResult(KeyboardTranslationResult.Failure("Type text to translate"))
            return
        }
        val targetLang = KeyboardTranslation.byCode(targetCode)
        if (targetLang == null) {
            onResult(KeyboardTranslationResult.Failure("Unsupported target language"))
            return
        }
        val route = KeyboardTranslationReadiness.route(appContext, targetLang.englishName)
        if (route !is KeyboardTranslationRouting.Route.Cloud) {
            val message = if (route is KeyboardTranslationRouting.Route.Unavailable) {
                runCatching { appContext.getString(KeyboardTranslationRouting.messageRes(route.reason)) }
                    .getOrDefault("Set up a cloud AI provider in Settings")
            } else {
                "Set up a cloud AI provider in Settings"
            }
            onResult(KeyboardTranslationResult.Failure(message))
            return
        }

        val call = InFlightCall()
        activeTranslateCall.getAndSet(call)?.cancel()

        val sourceLang = if (sourceCode.isBlank() || sourceCode.equals("auto", ignoreCase = true)) {
            null
        } else {
            KeyboardTranslation.byCode(sourceCode)
        }
        val vocab = runCatching {
            val raw = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("custom_vocabulary_terms", VocabularyTerms.DEFAULT_SERIALIZED)
            VocabularyTerms.parse(raw)
        }.getOrDefault(emptyList())
        val basePrompt = KeyboardTranslationRouting.prompt(
            cleanupEnabled = false,
            stylePrompt = "",
            vocabulary = vocab,
            languageName = targetLang.englishName,
        )
        val prompt = if (sourceLang != null) {
            "The input text is in ${sourceLang.englishName}.\n$basePrompt"
        } else {
            basePrompt
        }

        translateExecutor.execute {
            if (call.isCancelled || isBlockedEditor()) {
                activeTranslateCall.compareAndSet(call, null)
                onResult(KeyboardTranslationResult.Cancelled)
                return@execute
            }
            try {
                CleanupWaterfallExecutor.execute(
                    text = trimmed,
                    prompt = prompt,
                    waterfall = route.waterfall,
                    cursor = translateCursor,
                    cancelHolder = call,
                    credentialLookup = { slot ->
                        ProviderCredentialStore.getLegacyByKind(
                            appContext,
                            ProviderChainRuntime.providerKindForCleanupSlot(slot),
                        )
                    },
                    entryCredentialLookup = { entryId -> ProviderCredentialStore.get(appContext, entryId) },
                    vaultCredentialLookup = { vaultKeyId -> ApiKeyVaultStore.resolveSecret(appContext, vaultKeyId) },
                    transport = RealCleanupHttpTransport,
                    localInference = RealLocalInferenceEngine,
                    localModelPath = { null },
                    localVocabulary = emptyList(),
                    vocabularyTerms = vocab,
                    nowMs = System::currentTimeMillis,
                    benchmarkContext = null,
                    temperatureCacheContext = appContext,
                    benchmarkCorrelationId = null,
                    fidelityGuard = false,
                    bypassOutputGuard = true,
                    onStageStatus = {},
                ) { result ->
                    activeTranslateCall.compareAndSet(call, null)
                    val translated = result.text?.trim()
                    when {
                        call.isCancelled || result.error.equals("Cleanup cancelled", ignoreCase = true) -> {
                            onResult(KeyboardTranslationResult.Cancelled)
                        }
                        !translated.isNullOrEmpty() -> {
                            onResult(KeyboardTranslationResult.Success(translated))
                        }
                        else -> {
                            onResult(
                                KeyboardTranslationResult.Failure(
                                    KeyboardAiPolishPrompts.sanitizeFailureMessage(result.error),
                                ),
                            )
                        }
                    }
                }
            } catch (_: Throwable) {
                activeTranslateCall.compareAndSet(call, null)
                if (call.isCancelled) {
                    onResult(KeyboardTranslationResult.Cancelled)
                } else {
                    onResult(KeyboardTranslationResult.Failure("Translation failed"))
                }
            }
        }
    }

    override fun cancelInlineTranslation() {
        activeTranslateCall.getAndSet(null)?.cancel()
    }

    companion object {
        private const val TAG = "RhemaKeyboardBridge"
        private const val PREFS_NAME = "ramblr"
        private const val KEY_DICTATION_HISTORY_ENABLED = "dictation_history_enabled"
        internal const val KEY_INLINE_TRANSLATE_SOURCE = "kb_inline_translate_source"
        internal const val KEY_INLINE_TRANSLATE_TARGET = "kb_inline_translate_target"
        private const val DEFAULT_INLINE_TRANSLATE_TARGET = "es"
        internal const val BUBBLE_UNAVAILABLE_NOTICE = "Floating bubble off • Enable in Rhema Cadence"
    }
}
