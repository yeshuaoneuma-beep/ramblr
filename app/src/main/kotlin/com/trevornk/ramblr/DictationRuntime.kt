package com.trevornk.ramblr

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Host seam for [DictationRuntime] (#143 Phase 1): the minimal set of callbacks the extracted
 * dictation engine needs from whatever component is hosting it. Today the only implementation
 * lives in [WhisperAccessibilityService] (and, via inheritance, [SystemControlsAccessibilityService]);
 * a future IME host (#143 Phase 3) provides its own.
 *
 * The three UI-state callbacks ([onRecordingStarted], [onEnterTranscribingUi], [onIdleUi]) map
 * 1:1 onto the states the overlay ring already distinguishes (RECORDING red, TRANSCRIBING busy,
 * IDLE). The remaining callbacks are the host-owned pieces of the pipeline the runtime
 * orchestrates around: pre-recording teardown of host delivery state, streaming-preview
 * bookkeeping (the host owns the injected-node references), text delivery (the host owns the
 * injection/preview apparatus), and the foreground-package read (an accessibility API only an
 * a11y host can answer; an IME host may return null).
 *
 * Threading: every callback except [foregroundPackageName] is invoked on the main thread.
 * [foregroundPackageName] is invoked from the runtime's background transcription threads,
 * exactly as [WhisperAccessibilityService.currentForegroundPackageName] was called from
 * `handleTranscriptionResult`'s background thread before the extraction.
 */
interface RuntimeListener {
    /** Host-visible operational message (permission, busy lease, errors, limits). Main thread. */
    fun onUserMessage(message: String) {}

    /** Cleanup has begun after transcription. Main thread. */
    fun onCleaningStarted() {}

    /** Emitted only when STT or Cleanup retries or fails over (never on happy-path 1st attempt). Main thread. */
    fun onStageStatus(statusText: String) {}

    /** Recording is about to start (permission + warm-ups already done): the host must resolve
     *  any still-pending preview and reset its per-recording streaming/delivery state, exactly
     *  as the pre-extraction `startRecording` prologue did. Main thread. */
    fun onRecordingStartRequested()

    /** The recorder failed to start (mic busy). Mirrors the pre-extraction failure path's
     *  `endStreamingSession()` call. Main thread. */
    fun onRecordingStartFailed()

    /** Recording is live: show the RECORDING ring state (red + pulse). Main thread. */
    fun onRecordingStarted()

    /** Non-intrusive recording countdown cue starting at 7:00 (3:00 remaining before the
     *  10:00 cap) while in RECORDING. Main thread. */
    fun onRecordingCountdown(remainingMs: Long) {}

    /** The pipeline entered TRANSCRIBING: show the busy ring state (grey + spinner). Main
     *  thread (called from `stopAndTranscribe` / the max-duration mint, both main-thread). */
    fun onEnterTranscribingUi()

    /** The pipeline is back at IDLE: show the idle ring state. Called from `resetToIdle`'s
     *  always-runs funnel, immediately before [onStreamingTeardown]. Main thread. */
    fun onIdleUi()

    /** The host part of the pre-extraction `teardownStreamingPreview()`: flush the previous
     *  pending streaming handoff and move the live streaming session (if any) into the pending
     *  handoff slot. The runtime ends the streaming recognizer's session right after this
     *  returns, preserving the original ordering. Main thread. */
    fun onStreamingTeardown()

    /** A new streaming-preview hypothesis is available (#29). The host decides whether/where to
     *  surface it (live field partial or feedback bubble). Main thread (posted). */
    fun onStreamingPartial(text: String)

    /** Provider-neutral cloud-live interim. IME may render it generation-safely; accessibility
     * deliberately inherits this no-op and remains final-only. Main thread. */
    fun onCloudLiveInterim(text: String) {}

    /** Cloud-live interim with [bufferOnly] indicating Live Post-Cleanup is ON (never touch target field). Main thread. */
    fun onCloudLiveInterim(text: String, bufferOnly: Boolean) {
        if (!bufferOnly) onCloudLiveInterim(text)
    }

    /** Emitted when Cloud Live begins connecting for an active recording (before setupComplete). Main thread. */
    fun onCloudLiveConnecting() {}

    /** Emitted once when Cloud Live setupComplete confirms the session is connected. Main thread. */
    fun onCloudLiveConnected() {}

    /** Emitted when Cloud Live pauses in `CONTINUE_LIVE_SESSION` mode after disconnect/cutoff/timeout. Main thread. */
    fun onCloudLivePausedForContinue(accumulatedLiveText: String, event: LiveDisconnectEvent) {}

    /** Emitted when the user resumes a paused `CONTINUE_LIVE_SESSION` dictation with a fresh Live session. Main thread. */
    fun onCloudLiveContinued(preservedPrefix: String) {}

    /** Emitted when a Cloud Live session enters the final 60s before its proactive 9:00 cutoff. Main thread. */
    fun onCloudLiveCutoffWarning(remainingMs: Long) {}

    /** Emitted once when Cloud Live disconnects mid-recording while local capture continues for Batch handoff. Main thread. */
    fun onCloudLiveDisconnected(event: LiveDisconnectEvent) {}

    /** Whether this host supports an interactive `ASK_ME` Live vs Batch prompt (e.g. Live Window). */
    fun supportsInteractiveLiveReconciliation(): Boolean = false

    /** Emitted when `ASK_ME` disconnect policy keeps Live text open on Stop while Batch prepares. Main thread. */
    fun onLiveReconciliationReady(liveText: String, batchPending: Boolean) {}

    /** Emitted once background Batch transcription (+ cleanup) completes for an active `ASK_ME` prompt. Main thread. */
    fun onLiveReconciliationBatchReady(liveText: String, batchText: String) {}

    /**
     * A finished dictation result is ready to deliver. The host owns delivery: the a11y host
     * routes this through its candidate-scan injection (or preview-before-inject when [rawText]
     * is non-null and the toggle is on -- the exact pre-extraction branch). Invoked on the main
     * thread with the runtime's guard already checked; `resetToIdle` runs immediately after this
     * returns, preserving the original inject-then-reset ordering.
     *
     * [rawText] is non-null exactly when cleanup ran and succeeded (then [text] is the cleaned
     * candidate); [cleanupError] is non-null exactly when cleanup ran and failed (then [text] is
     * the raw transcript being injected as the fallback).
     */
    fun deliverText(
        text: String,
        rawText: String?,
        paidFallbackGroup: CleanupStepGroup?,
        cleanupError: String?,
        feedbackDurationMs: Long,
    )

    /** Phase 3B.2 overload carrying optional captured [liveText] so hosts can offer a `Use live` swap chip. */
    fun deliverText(
        text: String,
        rawText: String?,
        paidFallbackGroup: CleanupStepGroup?,
        cleanupError: String?,
        feedbackDurationMs: Long,
        liveText: String?,
    ) {
        deliverText(text, rawText, paidFallbackGroup, cleanupError, feedbackDurationMs)
    }

    /** Best-effort package name of the foreground app, for per-app persona resolution (#103).
     *  May be called from background threads. An IME host may return null. */
    fun foregroundPackageName(): String?

    /** Whether this host/session permits retention of transcript-bearing diagnostics. */
    fun allowsTranscriptRetention(): Boolean = true

    /** The "Translate to" setting: English name of the language this dictation should be
     *  translated into, or null to keep the spoken language. Read once, when cleanup starts. Only
     *  hosts that insert into a text field (the voice keyboard and the floating icon) return
     *  non-null; any thread. */
    fun translationTarget(): String? = null

    /** A requested translation could not run and the dictation goes in untranslated: the one-time
     *  off-device consent is missing ([consentMissing]) or there is no cloud step with a key.
     *  Return true when the host shows that itself (the floating icon's bubble); false makes the
     *  runtime show the default message (a toast, which the keyboard mirrors into its panel).
     *  Main thread. */
    fun onTranslationUnavailable(consentMissing: Boolean): Boolean = false

    /** Whether the host animates a mic level. Only then does the recorder's reader thread measure
     *  loudness at all; the floating ring never pays for it. */
    fun wantsAudioLevel(): Boolean = false

    /** Mic loudness from 0 (silence) to 1, about 20 times a second while recording. Main thread.
     *  Only called when [wantsAudioLevel] is true. */
    fun onAudioLevel(level: Float) {}

    /**
     * #284: a dictation ended without any text to deliver (nothing heard, provider/chain error,
     * timeout). Invoked on the main thread immediately BEFORE the [onIdleUi] funnel for that
     * dictation, so a host can still tell whether the user could see it. Never invoked for a
     * user-initiated cancel. The runtime has already shown its own toast; a host adds a
     * notification only when the user can no longer see the field the dictation was for.
     * Carries a coarse [BackgroundFailure], never the raw error (those can echo provider bodies).
     */
    fun onDictationFailed(failure: BackgroundFailure) {}
}

/**
 * Test seams for the native recognizer slots (#305): creation, release, and the off-main hop.
 * The defaults are exactly the production behavior (`LocalTranscriber.create`, `release()`, and
 * a plain `thread {}`); tests substitute fakes and a manually drained executor so the
 * release-vs-reload ordering is deterministic instead of a thread-scheduling coin flip.
 */
internal class TranscriberHooks(
    val createLocal: (Context, String) -> LocalTranscriber? = { ctx, name -> LocalTranscriber.create(ctx, name) },
    val releaseLocal: (LocalTranscriber) -> Unit = { it.release() },
    /** Unsegmented batch decode (#310: lets a test prove a lazily loaded recognizer is the one
     *  that actually transcribes; the real [LocalTranscriber] needs a native model). */
    val decodeLocal: (LocalTranscriber, FloatArray, Int) -> String = { t, samples, rate -> t.transcribe(samples, rate) },
    val openVad: ((Context) -> VadHandle?)? = null,
    val createStreaming: (Context, Model) -> StreamingTranscriber? = { ctx, model -> StreamingTranscriber.create(ctx, model) },
    val releaseStreaming: (StreamingTranscriber) -> Unit = { it.release() },
    val runOffMain: (() -> Unit) -> Unit = { work -> thread { work() } },
)

/**
 * The service-independent dictation engine (#143 Phase 1): record -> transcribe -> clean ->
 * deliver, extracted verbatim from [WhisperAccessibilityService] so a future IME host can drive
 * the same pipeline without an accessibility service. Pure refactor: every method body below was
 * moved from the service with names, comments, threading, and behavior intact -- the only edits
 * are the mechanical ones the move forces (`this`-as-Context becomes [context], host UI/delivery
 * calls become [listener] callbacks).
 *
 * The runtime owns: the recording state machine, the recording engine + optional per-recording
 * sessions (silence auto-stop VAD #108, AAC encoder #109), the transcription guard/token/
 * watchdog/pipeline-timing lifecycle, local + cloud transcription dispatch, the cleanup
 * waterfall invocation, junk/no-speech gating (#192), the transcriber slots and their trim/warm
 * lifecycle, and the streaming recognizer slot (decode only -- the host owns where partials go).
 *
 * The host keeps: overlay/ring UI, all text injection and preview/undo/clipboard state, history
 * recording (which happens at delivery time, inside the host's injection funnel), and
 * accessibility-only reads.
 *
 * Threading contract (as found, unchanged):
 *  - [onTap], [startRecording], [stopAndTranscribe], [cancelTranscription], [resetToIdle]:
 *    main thread.
 *  - The engine's `onFinished` -> [onRecordingFinished]: RecordingEngine reader thread.
 *  - [continueTranscription]: reader thread, or a fresh `thread {}` from the main-thread token
 *    resolutions.
 *  - [handleTranscriptionResult]: whatever background thread the transcriber's callback used;
 *    every UI/delivery mutation hops to [handler].
 *  - [reset]: any thread (hops).
 *  - [shutdown]: main thread (the host's onDestroy).
 *
 * [context] is whatever Context the host is (the service passes itself); the runtime only uses
 * Context-level APIs (prefs, cacheDir, system services, Toast), never service-only ones.
 */
class DictationRuntime internal constructor(
    private val context: Context,
    private val listener: RuntimeListener,
    private val leaseRegistry: DictationSessionLeaseRegistry = ProcessDictationSessionLeaseRegistry,
    /**
     * Explicit internal seam: yields null in every shipped host until the user opts in, so this
     * slice changes no default or provider catalog. Deliberately a *provider* re-invoked at the
     * start of every [beginCloudLiveAttempt] rather than a resolved value captured once at
     * construction time -- [WhisperAccessibilityService] and the keyboard host bridge can each keep a
     * single [DictationRuntime] alive across many dictations (the accessibility host in
     * particular holds one for its whole process lifetime), and [CloudLiveWiring.factoryOrNull]
     * reads live preferences (opt-in toggle, cloud/local choice, Gemini credential). Resolving it
     * once at construction meant flipping the toggle or rotating the API key mid-session had no
     * effect until the host was torn down and rebuilt -- a live preference change silently didn't
     * take effect. Re-reading it per attempt makes every dictation see current preferences,
     * exactly like every other pref this runtime already reads live (e.g. `use_local`).
     */
    private val cloudLiveFactory: () -> CloudLiveTranscriptionSessionFactory? = { null },
    /** Test-only observation seam proving the preserved-PCM batch path is claimed once. */
    private val onCloudLiveBatchFallback: () -> Unit = {},
    /** Captured once per runtime: capacity is stable during a process, while this keeps Android's
     *  ActivityManager calls out of the pure sequencing decisions and test seams. */
    private val deviceMemoryTier: DeviceMemoryTier = DeviceMemoryTierDetector.tier(context),
    /** #284: asked to keep the process at foreground priority from the moment the host reports the
     *  user is leaving ([holdForLeavingHost]) until the pipeline is terminal. Lazy: a dictation
     *  that stays in its field never touches it. [BackgroundWork.None] (the default) changes
     *  nothing. */
    private val backgroundWork: BackgroundWork = BackgroundWork.None,
    /** Test seam for the recognizer slots (#305); the default is the production behavior. */
    private val transcriberHooks: TranscriberHooks = TranscriberHooks(),
    /** #385: start/stop haptic tick. Lazy-safe: with the setting off (the default) it never touches the vibrator. */
    private val haptics: HapticFeedback = DictationHaptics.forContext(context),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val transcriptionRetryBackoffMs: Long = TranscriptionChain.CLOUD_STT_RETRY_BACKOFF_MS,
    private val localSttBudgetMs: Long = TranscriptionChain.LOCAL_STT_BUDGET_MS,
    private val cloudLiveSessionCutoffMs: Long = CLOUD_LIVE_SESSION_CUTOFF_MS,
    private val elapsedRealtimeMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val recordingCountdownStartMs: Long = RECORDING_COUNTDOWN_START_MS,
    private val recordingCapMs: Long = RECORDING_CAP_MS,
    private val recordingCountdownTickMs: Long = RECORDING_COUNTDOWN_TICK_MS,
    private val liveDisconnectListener: LiveDisconnectListener? = null,
    private val liveConfigProvider: () -> LiveTranscriptionConfig = { LiveTranscriptionConfigStore.load(context) },
    private val geminiInteractionsClient: GeminiInteractionsTranscriberClient = GeminiInteractionsTranscriberClient(),
    private val reconciliationTimeoutMs: Long = RECONCILIATION_TIMEOUT_MS,
    private val cloudLiveCutoffWarningMs: Long = CLOUD_LIVE_CUTOFF_WARNING_MS,
    /** Test seam: lets host-side unit tests substitute a fake engine at the capture boundary.
     *  The default is exactly the pre-extraction construction. */
    private val engineFactory: (File, RecordingStateMachine) -> RecordingEngine =
        { cacheDir, stateMachine -> RecordingEngine(cacheDir, stateMachine) },
) {

    companion object {
        private const val TAG = "PhoneWhisper"
        private const val SAMPLE_RATE = 16000
        const val BUSY_MESSAGE = "Rhema Cadence is already dictating from another input surface"
        private const val NO_SPEECH_MESSAGE = "No speech detected"

        /** Backstop: 180s Cloud STT + 180s Local STT + 120s Cloud Cleanup + 300s Local Cleanup + 30s margin. */
        internal const val WATCHDOG_TIMEOUT_MS = 810_000L
        /** Idle timeout for `ASK_ME` interactive Live vs Batch reconciliation so a lease never wedges. */
        internal const val RECONCILIATION_TIMEOUT_MS = 30_000L
        private const val CLOUD_LIVE_FINAL_WAIT_MS = 10_500L
        /** Proactive 9:00 cutoff ahead of Gemini Live's 10-minute WebSocket limit. */
        internal const val CLOUD_LIVE_SESSION_CUTOFF_MS = GeminiCloudLiveTranscriptionClient.DEFAULT_MAX_SESSION_MS

        internal fun appendLiveSegments(prefix: String, segment: String): String =
            stitchLiveEditSegments(prefix = prefix, spoken = segment, suffix = "")

        private val EDIT_CLOSING_PUNCT = setOf(',', '.', '!', '?', ';', ':', ')', ']', '}', '\u2026', '%')
        private val EDIT_OPENING_CHARS = setOf('(', '[', '{', '\u201C', '\n', '\r')

        private fun joinEditBoundary(left: String, right: String): String {
            if (left.isEmpty()) return right
            if (right.isEmpty()) return left
            val lLast = left.last()
            val rFirst = right.first()
            return if (rFirst in EDIT_CLOSING_PUNCT || rFirst == '\n' || lLast in EDIT_OPENING_CHARS) {
                "$left$right"
            } else {
                "$left $right"
            }
        }

        /**
         * Composes prefix + newly spoken segment + suffix around a cursor or selection inside
         * the Live preview editor, normalizing single-space boundaries without gluing words or
         * splitting closing punctuation.
         */
        internal fun stitchLiveEditSegments(prefix: String, spoken: String, suffix: String): String {
            val p = prefix.trim(' ', '\t', '\r').trimStart('\n')
            val m = spoken.trim()
            val s = suffix.trim(' ', '\t', '\r').trimEnd('\n')
            val left = if (p.isBlank()) m else joinEditBoundary(p, m)
            val combined = if (s.isBlank()) left else joinEditBoundary(left, s)
            return combined.trim()
        }
        /** Final 60s pre-cutoff tick starting at 8:00 (480s). */
        internal const val CLOUD_LIVE_CUTOFF_WARNING_MS = 60_000L
        /** 7:00 mark into the 10:00 recording cap (3:00 remaining). */
        internal const val RECORDING_COUNTDOWN_START_MS = 420_000L
        internal const val RECORDING_CAP_MS = RecordingEngine.MAX_DURATION_MS
        internal const val RECORDING_COUNTDOWN_TICK_MS = 1_000L

        private val transcriptionRetryScheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "stt-retry").apply { isDaemon = true }
        }

        /**
         * #305: how long the runtime may sit IDLE before the on-device recognizers are released.
         * Mirrors [LocalCleanupModelSlot.IDLE_UNLOAD_MS]. Uniform across device tiers: the
         * reporter's 8 GB phone is a CAPABLE-tier device, so gating by tier would not help.
         */
        internal const val TRANSCRIBER_IDLE_UNLOAD_MS = 5 * 60 * 1000L

        internal fun providerDisplayName(kind: ProviderKind): String = when (kind) {
            ProviderKind.OPENAI -> "OpenAI"
            ProviderKind.GEMINI -> "Gemini"
            ProviderKind.ANTHROPIC -> "Anthropic"
            ProviderKind.OMNIROUTE -> "OmniRoute"
            ProviderKind.LOCAL -> "on-device"
        }

        internal fun isCloudSttEligible(
            useLocal: Boolean,
            allowCloudFallback: Boolean,
            chain: ProviderChain,
            isConfigured: (ProviderChainEntry) -> Boolean,
        ): Boolean {
            if (useLocal && !allowCloudFallback) return false
            return ProviderChainRuntime.transcriptionCandidates(chain, allowLocalFallback = false).any { entry ->
                (entry.kind == ProviderKind.OPENAI ||
                    (entry.kind == ProviderKind.GEMINI &&
                        GeminiTranscriberClient.supportsAudioTranscription(entry.transcriptionModel))) &&
                    isConfigured(entry)
            }
        }

        internal fun hostsToWarmForDictation(
            chain: ProviderChain,
            useLocal: Boolean,
            allowCloudFallback: Boolean,
            postProcessingEnabled: Boolean,
            cloudCleanupEnabled: Boolean,
            isConfigured: (ProviderChainEntry) -> Boolean,
        ): Set<String> {
            val transcriptionCandidates = if (!useLocal || allowCloudFallback) {
                ProviderChainRuntime.transcriptionCandidates(chain, allowLocalFallback = false)
            } else {
                emptyList()
            }
            val cleanupChain = if (postProcessingEnabled) {
                ProviderChainRuntime.effectiveChainForCleanup(chain, cloudCleanupEnabled, allowLocalFallback = false)
            } else {
                ProviderChain(emptyList())
            }
            return NetworkWarmup.hostsToWarm(transcriptionCandidates, cleanupChain, isConfigured)
        }
    }

    private val stateMachine = RecordingStateMachine()

    @Volatile private var recordingEngine: RecordingEngine? = null
    @Volatile private var sessionLease: DictationSessionLease? = null
    @Volatile private var shuttingDown = false
    @Volatile private var shutdownLeaseAwaitingReader: DictationSessionLease? = null

    private class CloudLiveAttempt(
        val lease: DictationSessionLease,
        val config: LiveTranscriptionConfig,
        val startedAtMs: Long,
    ) {
        var session: CloudLiveTranscriptionSession? = null
        var terminal: CloudLiveTerminal? = null
        var recordingResult: RecordingEngine.Result? = null
        var token: Int = 0
        var claimed = false
        var disconnectAlertEmitted: Boolean = false
        @Volatile var liveStreamEnded = false
        var finalWait: Runnable? = null
        var sessionCutoff: Runnable? = null
        var sessionCutoffWarning: Runnable? = null
        /** Newest [CloudLiveTiming] seen from any callback (#233 item 10). Main-thread only, same
         *  as every other field here. Kept so a fallback that happens because NO terminal ever
         *  arrived can still report that setup landed and interims flowed -- otherwise the most
         *  interesting failure on a real device (mid-stream drop) would log nothing but nulls. */
        var lastTiming: CloudLiveTiming? = null
        /** Latest non-blank normalized live interim/final text captured during this attempt. */
        var latestLiveText: String? = null
        /** Display-only spacing repair for this attempt's interims; see [CloudInterimNormalizer]. */
        val interimText = CloudInterimNormalizer()
    }

    private class PendingLiveReconciliation(
        val token: Int,
        val lease: DictationSessionLease,
        val liveText: String,
        var batchReady: Boolean = false,
        var batchText: String? = null,
        var batchRawText: String? = null,
        var paidFallbackGroup: CleanupStepGroup? = null,
        var cleanupError: String? = null,
        var feedbackDurationMs: Long = 2000L,
        var userQueuedUseBatch: Boolean = false,
    )

    private class PendingLiveContinue(
        val lease: DictationSessionLease,
        val config: LiveTranscriptionConfig,
        val accumulatedLiveText: String,
        val startedAtMs: Long,
        val disconnectEvent: LiveDisconnectEvent,
        val suffixText: String = "",
    )

    @Volatile private var cloudLiveAttempt: CloudLiveAttempt? = null
    @Volatile private var pendingReconciliation: PendingLiveReconciliation? = null
    @Volatile private var pendingLiveContinue: PendingLiveContinue? = null
    @Volatile private var preservedLivePrefix: String = ""
    @Volatile private var preservedLiveSuffix: String = ""
    private var reconciliationTimeoutRunnable: Runnable? = null
    /** Captured non-blank live text / raw STT text for the in-flight post-recording pipeline so
     *  a 3-second cancel hold during fallback or cleanup can preserve already-recognized text. */
    @Volatile private var inFlightLiveText: String? = null
    @Volatile private var inFlightRawSttText: String? = null

    internal fun hasPendingReconciliation(): Boolean = pendingReconciliation != null

    internal fun hasPendingContinue(): Boolean = pendingLiveContinue != null

    private fun combinedLiveText(attempt: CloudLiveAttempt?): String? =
        stitchLiveEditSegments(preservedLivePrefix, attempt?.latestLiveText.orEmpty(), preservedLiveSuffix)
            .takeIf { it.isNotBlank() }

    /** Releases only the exact session captured by the caller; stale callbacks are harmless. */
    private fun releaseSessionLease(lease: DictationSessionLease?) {
        if (lease == null) return
        synchronized(this) {
            if (sessionLease !== lease) return
            sessionLease = null
        }
        // #284: the session is over on every path (including discarded handoffs that never reach
        // resetToIdle), so the process-hold ends with it. Idempotent.
        endBackgroundHold()
        leaseRegistry.release(lease)
    }

    /** Non-null only while a recording with silence-based auto-stop (#108, mode 1) active is in
     *  progress -- see [startRecording]/[onRecordingFinished]. Zero-cost when the feature is off
     *  or the VAD model isn't installed: this field simply stays null, no [SilenceAutoStopSession]
     *  (and therefore no native [com.k2fsa.sherpa.onnx.Vad]) is ever created. */
    @Volatile private var silenceAutoStopSession: SilenceAutoStopSession? = null

    /** Non-null only while a recording with compressed-upload encoding (#109) active is in
     *  progress -- see [startRecording]/[onRecordingFinished]. Zero-cost when [CompressedUploadToggle]
     *  is off: this field simply stays null, no [AacEncoderSession] (and therefore no MediaCodec/
     *  MediaMuxer) is ever created. */
    @Volatile private var aacEncoderSession: AacEncoderSession? = null

    private val guard = TranscriptionGuard()

    /**
     * Bounded partial wakelock across the recording+transcription window (M6 audit, 2026-08-26).
     * Screen-off long dictations otherwise risk the CPU being throttled mid local decode (the
     * multi-minute sherpa path), and OEM battery managers are quicker to silence the mic for an
     * app holding no wakelock. Lazily created once (PowerManager.newWakeLock), then reused for
     * every dictation; non-reference-counted so acquire/release are idempotent under the rapid
     * cancel->restart races #193 documents -- a re-acquire simply refreshes the timeout, and a
     * second release is a no-op instead of a RuntimeException.
     *
     * Deliberately minimal scope: a full foregroundServiceType="microphone" FGS migration is the
     * robust fix for OEM mic silencing and is tracked as future work in #204 -- this is the
     * bounded, low-risk slice of it.
     */
    private var transcriptionWakeLock: android.os.PowerManager.WakeLock? = null

    /** Leak backstop for [transcriptionWakeLock]: recording caps at 10 min and worst-case
     *  post-recording pipeline caps at 810 s (13.5 min), so 25 min comfortably covers one
     *  dictation while guaranteeing the OS drops the lock even if every release path were missed. */
    private val TRANSCRIPTION_WAKELOCK_TIMEOUT_MS = 25 * 60 * 1000L

    /** Acquires (or refreshes) the bounded partial wakelock for a dictation that just started
     *  recording. Main thread only (called from [startRecording]). Any failure is swallowed:
     *  a wakelock is an optimization for screen-off reliability, never worth failing a
     *  dictation over. */
    private fun acquireTranscriptionWakeLock() {
        runCatching {
            val lock = transcriptionWakeLock ?: (context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "ramblr:transcription")
                .apply { setReferenceCounted(false) }
                .also { transcriptionWakeLock = it }
            lock.acquire(TRANSCRIPTION_WAKELOCK_TIMEOUT_MS)
        }.onFailure { Log.w(TAG, "Couldn't acquire transcription wakelock", it) }
    }

    /** Releases the wakelock at a pipeline terminal state. isHeld-guarded (and the lock is
     *  non-reference-counted), so calling this from multiple teardown paths -- [resetToIdle]'s
     *  always-runs funnel and [shutdown]'s belt-and-suspenders -- is safe. */
    private fun releaseTranscriptionWakeLock() {
        runCatching {
            transcriptionWakeLock?.takeIf { it.isHeld }?.release()
        }.onFailure { Log.w(TAG, "Couldn't release transcription wakelock", it) }
    }

    /** #284: true between [holdForLeavingHost] and [endBackgroundHold]. One flag per runtime keeps
     *  begin/end balanced however many terminal paths fire (resetToIdle, shutdown, cancel). */
    private val backgroundHeld = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * #284, lazy hold: the host calls this on the main thread at the instant it learns the user is
     * leaving the field (the IME's onFinishInput / onWindowHidden), and only then does a
     * transcription in flight ask for the foreground-service hold. The stay-in-field path never
     * reaches here, so it shows no notification, status icon or active-apps entry. No-op unless a
     * transcription is actually in flight. Failure is swallowed: an unprotected dictation is
     * exactly what shipped before #284, never worth failing over.
     */
    fun holdForLeavingHost() {
        if (stateMachine.current() != RecordingStateMachine.State.TRANSCRIBING) return
        if (!backgroundHeld.compareAndSet(false, true)) return
        runCatching {
            backgroundWork.begin {
                if (Looper.myLooper() == Looper.getMainLooper()) cancelTranscription()
                else handler.post { cancelTranscription() }
            }
        }.onFailure { Log.w(TAG, "Couldn't begin background hold", it) }
    }

    /** Idempotent: safe from every terminal path. */
    private fun endBackgroundHold() {
        if (!backgroundHeld.compareAndSet(true, false)) return
        runCatching { backgroundWork.end() }.onFailure { Log.w(TAG, "Couldn't end background hold", it) }
    }

    /** Reports a no-text terminal outcome to the host, if this dictation is still the live one. */
    private fun reportFailure(failure: BackgroundFailure) {
        runCatching { listener.onDictationFailed(failure) }
            .onFailure { Log.w(TAG, "onDictationFailed threw", it) }
    }

    /** Per-process-launch unique prefix for [correlationIdFor] (real bug fix, 2026-07-17):
     *  [guard]'s underlying token is an in-process [java.util.concurrent.atomic.AtomicInteger]
     *  that always restarts at 1 on a fresh accessibility-service process (app update, OS memory
     *  pressure eviction, device reboot, or the user toggling the service off/on) -- all of which
     *  happen routinely on Android, not edge cases. Benchmark log analysis confirmed this
     *  collides real, unrelated dictations recorded hours or days apart under the identical
     *  "tok-1"/"tok-3"/etc correlationId, silently corrupting any per-dictation grouping done
     *  against [BenchmarkLogger]'s data. This value is captured once when the runtime is
     *  actually created and folded into every correlationId it mints, so IDs are unique across
     *  restarts while [guard]/[TranscriptionGuard] itself is untouched -- its only real job is
     *  same-process staleness detection via [TranscriptionGuard.isCurrent], which needs no
     *  cross-process uniqueness at all. */
    private val processLaunchId = System.currentTimeMillis()
    private fun correlationIdFor(token: Int) = "tok-$processLaunchId-$token"

    private val inFlightCall = InFlightCall()
    private val cleanupCursor = CleanupWaterfallCursor()

    /** Signature of the cleanup waterfall the [cleanupCursor]'s index was last recorded against, so
     *  a chain edit in Settings (which reshapes the step list) resets the position-based cursor
     *  rather than resuming at a now-different step (M3). */
    private var lastCleanupWaterfallSignature: String? = null
    /** Separate from [cleanupCursor]: a translation runs on a cloud-only copy of the waterfall,
     *  so the shared cursor's step index would point at a different step there. */
    private val translationCursor = CleanupWaterfallCursor()
    private var lastTranslationWaterfallSignature: String? = null
    private val livePostCleanupCursor = CleanupWaterfallCursor()
    private var lastLivePostCleanupWaterfallSignature: String? = null

    @Volatile private var activeToken: Int = 0

    /** #115: wall-clock markers for the current dictation's user-perceived, stop-tap-to-injection
     *  timeline. Started the instant [activeToken] is minted (stop tap, or the max-duration
     *  auto-stop path's synthetic "stop") and consumed once in the host's `finishInjection` to
     *  write the end-to-end [PipelineStage] benchmark line. Every non-happy-path exit -- no
     *  speech detected, long-press cancel, watchdog timeout, transcription-chain failure --
     *  abandons the timeline instead of leaving it populated (H2, #192), so a later, unrelated
     *  injectText() call (e.g. the feedback bubble's raw-text retry) can never attribute stale
     *  timing to itself. A single slot (not a per-token map) is safe here because exactly one
     *  dictation is ever in flight at a time -- [guard]/[activeToken] already enforce that
     *  invariant everywhere else. Internal so the host's injection funnel can consume it. */
    internal val pipelineTiming = PipelineTimingSlot()

    private val handler = Handler(Looper.getMainLooper())

    /** The currently-armed transcription watchdog (#L14), held so it can be removed on normal
     *  completion/teardown instead of one accumulating in the handler queue per dictation. */
    private var watchdogRunnable: Runnable? = null

    /** Pending 7:00->10:00 recording countdown tick runnable, cancelled on stop/cancel/reset/shutdown. */
    @Volatile private var recordingCountdownRunnable: Runnable? = null

    /** Single monotonic post-recording deadline anchored once when recording stops (normal stop
     *  or max-duration stop). Never extended/reset on [holdForLeavingHost] or stage transitions;
     *  cleared on [resetToIdle] / [beginShutdown]. */
    @Volatile internal var postRecordingDeadlineAtElapsedMs: Long = 0L
        private set

    // Local transcription engine (loaded lazily)
    private val transcriberSlot = TranscriberSlot<LocalTranscriber> { transcriberHooks.releaseLocal(it) }
    private val transcriberLifecycle = TranscriberLifecycle(transcriberSlot)

    // Streaming live-preview engine (#29) — only loaded when the opt-in setting is on and the
    // streaming model is installed (see initStreamingModel/shouldUseStreamingPreview). Kept loaded
    // across back-to-back recordings like transcriberSlot (both are released after
    // TRANSCRIBER_IDLE_UNLOAD_MS idle, #305); only its per-recording OnlineStream is torn down
    // between dictations (see StreamingTranscriber.beginSession/endSession).
    private val streamingTranscriberSlot = TranscriberSlot<StreamingTranscriber> { transcriberHooks.releaseStreaming(it) }
    private val streamingTranscriberLifecycle = TranscriberLifecycle(streamingTranscriberSlot)

    // Set by onTrimMemory (#98) or the idle unload (#305) when both transcriber slots were released;
    // cleared once warmUpTranscribersIfTrimmed reloads them. Avoids reloading on every single
    // recording start -- only after a real release actually emptied the slots. Always set on the
    // main thread BEFORE the off-main release is dispatched, so a startRecording that follows is
    // guaranteed to see it and reload.
    @Volatile private var transcribersTrimmed = false

    // Constrained devices release only the batch recognizer between local ASR and local cleanup.
    // Its next recording-start reload is deliberately separate from transcribersTrimmed so an
    // optional streaming recognizer is not needlessly churned by this sequencing policy.
    @Volatile private var batchTranscriberReleasedForCleanup = false

    /** Current [RecordingStateMachine.State] of the pipeline. */
    fun currentState(): RecordingStateMachine.State = stateMachine.current()

    fun isRecording(): Boolean = stateMachine.isRecording()

    /** The primary reset trigger for [cleanupCursor], per ADR-0001 (#61) -- see the host's
     *  network-callback registration for when this fires. */
    internal fun onDefaultNetworkChanged() {
        cleanupCursor.reset()
        translationCursor.reset()
        livePostCleanupCursor.reset()
    }

    // #280: serializes batch-model loads so a dictation that stops while a load is still in
    // progress (the recording-start reload after a trim, a settings-change reload, or the
    // service-connect load) waits for that load instead of seeing an empty slot.
    private val localModelLoadLock = Any()

    /**
     * The preload entry point (service connect, IME show, post-trim / post-cleanup reload,
     * settings and download reloads). Preloads the batch recognizer only when `use_local` is on
     * (#310, [BatchRecognizerPolicy]); otherwise it loads nothing and drops a recognizer left over
     * from before the user switched to cloud. A LOCAL fallback candidate in a cloud-first chain is
     * not preloaded: [awaitLocalTranscriber] loads it on demand through [initLocalModelLocked],
     * which bypasses this gate by design.
     */
    internal fun initLocalModel() = synchronized(localModelLoadLock) {
        if (batchRecognizerCanBeUsed()) {
            initLocalModelLocked()
        } else {
            releaseUnusedBatchRecognizerLocked()
        }
    }

    private fun batchRecognizerCanBeUsed(): Boolean = BatchRecognizerPolicy.canBeUsed(
        useLocal = prefs().getBoolean("use_local", true),
    )

    private fun releaseUnusedBatchRecognizerLocked() {
        Log.i(TAG, "On-device batch recognizer not preloaded: use_local is off")
        val release = transcriberLifecycle.beginRelease() ?: return
        transcriberLifecycle.releaseIfCurrent(release)
    }

    /**
     * Re-evaluates the preload after `use_local` changed: loads when it newly can be used,
     * releases when it no longer can, and otherwise leaves a loaded recognizer alone.
     * Off-main only.
     */
    internal fun syncBatchRecognizerWithSettings() = synchronized(localModelLoadLock) {
        if (shuttingDown) return@synchronized
        if (!batchRecognizerCanBeUsed()) {
            releaseUnusedBatchRecognizerLocked()
        } else if (transcriberSlot.get() == null) {
            initLocalModelLocked()
        }
    }

    // #310: use_local is written from several screens, so watching the pref here is what
    // guarantees "switch to local" loads the model. SharedPreferences
    // holds listeners weakly, hence the field; unregistered in [beginShutdown].
    private val batchPolicyPrefsListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in BatchRecognizerPolicy.DEPENDENT_PREF_KEYS && !shuttingDown) {
                transcriberHooks.runOffMain { syncBatchRecognizerWithSettings() }
            }
        }

    init {
        prefs().registerOnSharedPreferenceChangeListener(batchPolicyPrefsListener)
    }

    private fun initLocalModelLocked() {
        val initialization = transcriberLifecycle.beginInitialization() ?: return
        val modelName = prefs().getString("model_name", "") ?: ""
        val newTranscriber = if (modelName.isBlank()) {
            // Auto-detect first available model
            val models = LocalTranscriber.availableModels(context)
            if (models.isNotEmpty()) {
                Log.i(TAG, "Auto-detected model: ${models.first()}")
                transcriberHooks.createLocal(context, models.first())
            } else null
        } else {
            transcriberHooks.createLocal(context, modelName)
        }
        // Swap in the new transcriber, then release the old one — waiting for any transcription
        // still in flight on it — so switching models never holds more than one native recognizer.
        val installed = transcriberLifecycle.install(initialization, newTranscriber)
        if (installed && newTranscriber != null) {
            Log.i(TAG, "Local transcription ready")
            armIdleUnloadAfterLoad()
        } else if (installed) {
            Log.i(TAG, "No local model found, will use API")
        }
    }

    /** Reload local model (called from MainActivity when settings change) */
    fun reloadModel() { thread { initLocalModel() } }

    /**
     * (Re)loads the streaming live-preview model (#29), gated on both the opt-in setting and the
     * streaming model being installed (see [shouldUseStreamingPreview]). Called from MainActivity
     * when either changes, mirroring [reloadModel]'s pattern for the offline model.
     */
    internal fun initStreamingModel() {
        val initialization = streamingTranscriberLifecycle.beginInitialization() ?: return
        val archive = prefs().getString("streaming_model_name", STREAMING_MODEL.archive) ?: STREAMING_MODEL.archive
        val model = ModelDownloader.resolveActiveModel(STREAMING_MODEL_CATALOG, archive)
        val enabled = shouldUseStreamingPreview(
            settingEnabled = prefs().getBoolean("streaming_preview_enabled", false),
            streamingModelInstalled = StreamingTranscriber.isAvailable(context, model)
        )
        val newTranscriber = if (enabled) transcriberHooks.createStreaming(context, model) else null
        val installed = streamingTranscriberLifecycle.install(initialization, newTranscriber)
        if (installed) {
            Log.i(TAG, if (newTranscriber != null) "Streaming preview ready" else "Streaming preview unavailable")
            if (newTranscriber != null) armIdleUnloadAfterLoad()
        }
    }

    /** Reload the streaming preview model (called from MainActivity when the toggle or the
     *  streaming model's install state changes). */
    fun reloadStreamingModel() { thread { initStreamingModel() } }

    /**
     * Under memory pressure, drop the cached local-cleanup model (#74) -- it's a pure cache, and
     * the next dictation reloads it. RUNNING_LOW is the threshold; every higher-numbered level
     * (RUNNING_CRITICAL, plus the UI_HIDDEN/BACKGROUND/MODERATE/COMPLETE band, which all signal
     * at least as much pressure or less foreground relevance) qualifies too.
     *
     * The transcriber slots ARE released here too, as of #98: see the host's onTrimMemory
     * override, which delegates the raw level here; the threshold check and slot release live
     * here exactly as they did in the service body. [warmUpTranscribersIfTrimmed] reloads them
     * the next time recording starts.
     *
     * This is NOT the only release trigger (#305): on API 34+ only UI_HIDDEN and BACKGROUND are
     * delivered and a process held by a bound accessibility service never reaches BACKGROUND,
     * so this path alone left ~800 MB of recognizers resident forever. The runtime therefore
     * also releases them after [TRANSCRIBER_IDLE_UNLOAD_MS] idle -- see [unloadTranscribersIfIdle].
     */
    fun onTrimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            LocalCleanupModelHolder.releaseAsync()
            // #280: UI_HIDDEN is not memory pressure -- Android sends it every time this
            // process's activities leave the screen (e.g. closing Ramblr's settings), and on
            // API 34+ it is one of only two levels still delivered at all. Dropping the batch/
            // streaming recognizers on it meant almost every first dictation after visiting
            // settings started with an empty slot. Keep the (much larger) cleanup-model release
            // above as-is; only the transcribers are exempt.
            if (!TranscriberTrimPolicy.shouldReleaseTranscribers(level)) return
            transcribersTrimmed = true
            releaseTranscribersOffMain()
        }
    }

    /**
     * Releases both recognizers off the main thread without being able to clobber a newer load.
     *
     * replace(null) takes the slot's write lock, which blocks until any in-flight transcription
     * (a full batch on a background thread, up to a 10-minute recording) finishes, so doing it
     * inline would ANR the accessibility service -- hence the hop (H3), mirroring reloadModel().
     * The hop opens a window, though: the caller has already set [transcribersTrimmed], so a
     * startRecording that lands before the hopped work runs spawns a reload, and an unconditional
     * replace(null) running after that reload installs would null the fresh model and
     * reintroduce #280's empty slot. So the release is *claimed* here, synchronously, via
     * [TranscriberLifecycle.beginRelease] (a generation), and the hopped work only drops the slot
     * if no newer initialization has begun since. A reload always begins after this claim (it is
     * spawned by a startRecording that observes [transcribersTrimmed]), so it either supersedes
     * the release or runs entirely after it -- never before it.
     *
     * [onReleased] runs off-main once at least one slot was actually released.
     */
    private fun releaseTranscribersOffMain(onReleased: () -> Unit = {}) {
        val batch = transcriberLifecycle.beginRelease()
        val streaming = streamingTranscriberLifecycle.beginRelease()
        transcriberHooks.runOffMain {
            val batchReleased = batch != null && transcriberLifecycle.releaseIfCurrent(batch)
            val streamingReleased = streaming != null && streamingTranscriberLifecycle.releaseIfCurrent(streaming)
            if (batchReleased || streamingReleased) onReleased()
        }
    }

    // --- Idle unload (#305) ---

    /** Pending idle-unload timer, or null. Mutated on the main thread (and by shutdown). */
    @Volatile private var idleUnloadRunnable: Runnable? = null

    /** (Re)starts the idle window. Main thread only. A shut-down runtime never arms it. */
    private fun scheduleIdleUnload() {
        cancelIdleUnload()
        if (shuttingDown) return
        val runnable = Runnable {
            idleUnloadRunnable = null
            unloadTranscribersIfIdle()
        }
        idleUnloadRunnable = runnable
        handler.postDelayed(runnable, TRANSCRIBER_IDLE_UNLOAD_MS)
    }

    private fun cancelIdleUnload() {
        idleUnloadRunnable?.let { handler.removeCallbacks(it) }
        idleUnloadRunnable = null
    }

    internal fun hasPendingIdleUnload(): Boolean = idleUnloadRunnable != null

    /** Arms the idle window if the runtime is genuinely idle (no state, no session lease). Main only. */
    private fun scheduleIdleUnloadIfIdle() {
        if (stateMachine.current() == RecordingStateMachine.State.IDLE && sessionLease == null) {
            scheduleIdleUnload()
        }
    }

    /**
     * A recognizer finished loading (service connect, settings reload, IME show, post-release
     * reload). Called from the loading thread; hops to main because the state machine is main-
     * owned. If the runtime is idle the load starts the idle window; if a dictation is already
     * running, [resetToIdle] arms it when that dictation ends.
     */
    private fun armIdleUnloadAfterLoad() {
        handler.post { scheduleIdleUnloadIfIdle() }
    }

    /**
     * Idle-window expiry, main thread. Releases the recognizers only if the runtime is still
     * IDLE with no session lease (never during RECORDING/TRANSCRIBING or while a background
     * transcription holds the session). [transcribersTrimmed] is set here, on main, before the
     * release is dispatched -- see [releaseTranscribersOffMain] for why that ordering matters.
     * Both recognizers are released together and [warmUpTranscribersIfTrimmed] reloads both, so
     * a [batchTranscriberReleasedForCleanup] pending from constrained-device sequencing is
     * simply subsumed (warmUp clears both flags; no double reload, no skipped reload).
     */
    private fun unloadTranscribersIfIdle() {
        if (shuttingDown) return
        if (stateMachine.current() != RecordingStateMachine.State.IDLE) return
        if (sessionLease != null) {
            // IDLE but the session is still held (e.g. reader teardown pending): look again later.
            scheduleIdleUnload()
            return
        }
        if (transcriberSlot.get() == null && streamingTranscriberSlot.get() == null) return
        transcribersTrimmed = true
        releaseTranscribersOffMain {
            Log.i(TAG, "Released on-device recognizers after ${TRANSCRIBER_IDLE_UNLOAD_MS / 60_000} idle minutes")
        }
    }

    // --- State machine ---

    fun onTap() {
        val pendingContinue = pendingLiveContinue
        if (pendingContinue != null) {
            if (pendingContinue.accumulatedLiveText.isBlank()) {
                pendingLiveContinue = null
                pipelineTiming.abandon()
                toast(NO_SPEECH_MESSAGE)
                resetToIdle(pendingContinue.lease)
            } else if (pendingContinue.config.postCleanupEnabled) {
                finishContinueWithPostCleanup()
            } else {
                finishContinueInsertRaw()
            }
            return
        }
        if (pendingReconciliation != null) {
            dismissReconciliation()
            startRecording()
            return
        }
        when (stateMachine.current()) {
            RecordingStateMachine.State.IDLE -> startRecording()
            RecordingStateMachine.State.RECORDING -> stopAndTranscribe()
            RecordingStateMachine.State.TRANSCRIBING -> {}
        }
    }

    internal fun startRecording() {
        val lease = leaseRegistry.tryAcquire()
        if (lease == null) {
            toast(BUSY_MESSAGE)
            return
        }
        sessionLease = lease
        preservedLivePrefix = ""
        preservedLiveSuffix = ""
        pendingLiveContinue = null
        startRecordingWithLease(lease, continuingPrefix = null)
    }

    private fun startRecordingWithLease(
        lease: DictationSessionLease,
        continuingPrefix: String?,
        continuingSuffix: String = "",
    ): Boolean {
        // #305: activity -- the idle window is over. Cancelled BEFORE warmUpTranscribersIfTrimmed
        // so a timer that already fired is the only release that can precede the reload.
        cancelIdleUnload()
        var recordingStarted = false
        var liveAttempt: CloudLiveAttempt? = null
        try {
            if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                toast("Grant audio permission in Rhema Cadence app"); return false
            }

            if (continuingPrefix != null) {
                recordingEngine?.let { prev ->
                    if (prev.isReaderTeardownPending()) prev.awaitTeardown(250L)
                }
            }

            warmUpLocalCleanupModelIfNeeded()
            warmUpTranscribersIfTrimmed()
            warmUpCloudConnectionsIfNeeded()

            if (continuingPrefix == null) {
                // Host-owned pre-recording teardown: resolve a still-pending preview (#40), end the
                // previous streaming session, flush the pending handoff, and reset the live-preview
                // bubble throttle -- verbatim the pre-extraction startRecording prologue, now behind the
                // listener seam because every one of those pieces is host delivery state.
                listener.onRecordingStartRequested()
            } else {
                preservedLivePrefix = continuingPrefix
                preservedLiveSuffix = continuingSuffix
                runCatching {
                    listener.onCloudLiveContinued(stitchLiveEditSegments(continuingPrefix, "", continuingSuffix))
                }
            }
            liveAttempt = beginCloudLiveAttempt(lease)
            val streamingActive = liveAttempt == null && streamingTranscriberSlot.get() != null
            if (streamingActive) streamingTranscriberSlot.use { it.beginSession() }

        // Silence-based auto-stop (#108, mode 1): additive and opt-in -- a session (and the
        // native Vad it owns) is only ever created when the toggle is on AND the model is
        // actually installed. Either condition being false means zero VAD instantiation and
        // byte-for-byte identical recording behavior to before this feature existed.
            val autoStopSession = if (SilenceAutoStopToggle.isEnabled(context)) {
            ModelDownloader.vadModelFile(context, SILERO_VAD_MODEL)?.let { modelFile ->
                try {
                    SilenceAutoStopSession(
                        modelFile = modelFile,
                        thresholdMs = SilenceAutoStopThreshold.millisOrDefault(context),
                        onSilenceThresholdExceeded = { handler.post { stopAndTranscribe() } },
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to start silence auto-stop VAD session", e)
                    null
                }
            }
        } else null
            silenceAutoStopSession = autoStopSession

        // Compressed-upload AAC encoding (#109): additive and opt-in -- only created when
        // CompressedUploadToggle is on AND a configured cloud STT candidate can actually receive
        // the encoded upload (local-only mode never uploads audio).
            val aacSession = if (CompressedUploadToggle.isEnabled(context) && isCloudSttEligibleForCurrentSettings()) {
            try {
                AacEncoderSession(context.cacheDir)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start AAC encoder session", t)
                null
            }
        } else null
            aacEncoderSession = aacSession

            val existingOnChunk: (ByteArray, Int) -> Unit = when {
            streamingActive && autoStopSession != null && aacSession != null -> { buf, len ->
                handleStreamingChunk(buf, len)
                autoStopSession.onChunk(buf, len)
                aacSession.onChunk(buf, len)
            }
            streamingActive && autoStopSession != null -> { buf, len ->
                handleStreamingChunk(buf, len)
                autoStopSession.onChunk(buf, len)
            }
            streamingActive && aacSession != null -> { buf, len ->
                handleStreamingChunk(buf, len)
                aacSession.onChunk(buf, len)
            }
            autoStopSession != null && aacSession != null -> { buf, len ->
                autoStopSession.onChunk(buf, len)
                aacSession.onChunk(buf, len)
            }
            streamingActive -> ::handleStreamingChunk
            autoStopSession != null -> autoStopSession::onChunk
            aacSession != null -> aacSession::onChunk
            else -> { _, _ -> }
        }
            val onChunk: (ByteArray, Int) -> Unit = if (liveAttempt == null) existingOnChunk else { buf, len ->
                existingOnChunk(buf, len)
                // Cloud live is an optional tee. Its contract copies before returning; failure or
                // the 9:00 cutoff ends only the live stream and never interrupts the PCM file write.
                if (!liveAttempt.liveStreamEnded) {
                    runCatching { liveAttempt.session?.sendPcm(buf, len) }
                }
            }

            // Loudness for a host that animates the mic (the voice keyboard): measured on the reader
            // thread, posted at most ~20 times a second, and dropped once this recording is no
            // longer the live one. Hosts that do not ask for it get the original callback untouched.
            val levelMeter = if (listener.wantsAudioLevel()) AudioLevelMeter() else null
            val meteredOnChunk: (ByteArray, Int) -> Unit = if (levelMeter == null) onChunk else { buf, len ->
                onChunk(buf, len)
                levelMeter.offer(buf, len, android.os.SystemClock.uptimeMillis())?.let { level ->
                    handler.post { if (stateMachine.isRecording()) listener.onAudioLevel(level) }
                }
            }

            val engine = engineFactory(context.cacheDir, stateMachine)
            val started = engine.start(
            onFinished = { result ->
                // H1 (#193): release the per-recording LOCALS captured by this closure, never the
                // fields. A reader stalled in AudioRecord.read() can outlive a rapid
                // cancel->restart; by the time its onFinished runs, the fields already hold the
                // NEW recording's sessions, and releasing those would kill the new recording's
                // silence auto-stop and finalize its AAC encoder mid-recording. The fields are
                // only nulled when they still reference these exact instances -- the same
                // identity-guard pattern onRecordingFinished uses for `recordingEngine === engine`.
                autoStopSession?.release()
                if (silenceAutoStopSession === autoStopSession) silenceAutoStopSession = null
                val compressedFile = aacSession?.finish()
                aacSession?.release()
                if (aacEncoderSession === aacSession) aacEncoderSession = null
                val finalResult = if (compressedFile != null) result.copy(compressedFile = compressedFile) else result
                onRecordingFinished(engine, finalResult, lease)
            },
            onChunk = meteredOnChunk
        )
            if (!started) {
            // End the streaming session so a failed recorder start doesn't leak the OnlineStream
            // opened by beginSession() above until the next recording (L11).
            if (streamingActive) listener.onRecordingStartFailed()
            autoStopSession?.release()
            silenceAutoStopSession = null
            aacSession?.release()
            aacEncoderSession = null
            toast("Couldn't start recording — mic busy?")
                return false
            }

            recordingStarted = true
            recordingEngine = engine
        // M6: recording is genuinely live -- open the bounded wakelock window that spans
        // recording + transcription; resetToIdle (the terminal-state funnel) closes it.
        // Placed after the `started` check so a failed recorder start never acquires.
            acquireTranscriptionWakeLock()
            listener.onRecordingStarted()
            if (liveAttempt != null) {
                runCatching { listener.onCloudLiveConnecting() }
            }
            startRecordingCountdown(lease)
            // #385: only now -- engine.start succeeded and the UI already knows -- so a failed
            // start never ticks and vibration never sits ahead of recording on the start path.
            // Accepted: the buzz can land in the first ~25 ms of the clip, and (on stop) in at
            // most one read buffer of the tail.
            haptics.onRecordingStarted()
            return true
        } finally {
            if (!recordingStarted) {
                cancelRecordingCountdown()
                cancelCloudLiveAttempt(liveAttempt)
                if (continuingPrefix == null) {
                    releaseSessionLease(lease)
                    // #305: a start that fails never reaches resetToIdle; the window must not stay cancelled.
                    scheduleIdleUnloadIfIdle()
                }
            }
        }
    }

    private fun beginCloudLiveAttempt(lease: DictationSessionLease): CloudLiveAttempt? {
        val factory = cloudLiveFactory() ?: return null
        val config = liveConfigProvider()
        val attempt = CloudLiveAttempt(lease, config = config, startedAtMs = nowMs())
        return try {
            attempt.session = factory.create(object : CloudLiveTranscriptionListener {
                override fun onConnected() {
                    handler.post {
                        if (cloudLiveAttempt !== attempt || sessionLease !== lease || attempt.claimed) return@post
                        runCatching { listener.onCloudLiveConnected() }
                    }
                }

                override fun onInterim(text: String, timing: CloudLiveTiming) {
                    handler.post {
                        if (cloudLiveAttempt !== attempt) return@post
                        // #233 item 10: record the marks even when this interim isn't shown (a
                        // claimed/stopped attempt still produced real setup + first-interim
                        // timing, and that is exactly what the device trial needs to read back).
                        attempt.lastTiming = timing
                        if (sessionLease === lease &&
                            stateMachine.current() == RecordingStateMachine.State.RECORDING && !attempt.claimed) {
                            // Gemini's cumulative interims intermittently lose the space at a revised
                            // seam; repair it once here so field, bubble and IME all show the same text.
                            val normalized = attempt.interimText.normalize(text)
                            if (normalized.isNotBlank()) {
                                attempt.latestLiveText = normalized
                            }
                            val combined = stitchLiveEditSegments(preservedLivePrefix, normalized, preservedLiveSuffix)
                            listener.onCloudLiveInterim(
                                combined,
                                bufferOnly = attempt.config.postCleanupEnabled,
                            )
                        }
                    }
                }

                override fun onTerminal(result: CloudLiveTerminal) {
                    attempt.liveStreamEnded = true
                    handler.post {
                        if (cloudLiveAttempt !== attempt || sessionLease !== lease || attempt.claimed) return@post
                        attempt.sessionCutoff?.let(handler::removeCallbacks)
                        attempt.sessionCutoff = null
                        attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
                        attempt.sessionCutoffWarning = null
                        if (attempt.terminal == null) {
                            attempt.terminal = result
                            attempt.lastTiming = result.timing
                            if (result is CloudLiveTerminal.Success && result.text.isNotBlank()) {
                                attempt.latestLiveText = result.text.trim()
                            }
                        }
                        if (result is CloudLiveTerminal.Failure &&
                            result.reason != CloudLiveFailureReason.CANCELLED &&
                            stateMachine.current() == RecordingStateMachine.State.RECORDING
                        ) {
                            if (attempt.config.recoveryMode == LiveRecoveryMode.CONTINUE_LIVE_SESSION) {
                                pauseLiveForContinue(attempt, result)
                                return@post
                            }
                            notifyMidRecordingLiveDisconnect(attempt, result)
                        }
                        resolveCloudLiveAttempt(attempt)
                    }
                }
            })
            // Overwriting the field is the LAST reference anyone holds to an incumbent, so it must
            // be cancelled first -- otherwise a rapid abandon->restart leaves an authenticated,
            // still-open microphone socket with no owner and no armed timeout (its catch block
            // below already got this right).
            cancelCloudLiveAttempt()
            cloudLiveAttempt = attempt
            val session = requireNotNull(attempt.session)
            session.connect()
            if (!session.startActivity()) throw IllegalStateException("Cloud-live start rejected")
            val cutoff = Runnable {
                attempt.sessionCutoff = null
                handleCloudLiveSessionCutoff(attempt)
            }
            attempt.sessionCutoff = cutoff
            handler.postDelayed(cutoff, cloudLiveSessionCutoffMs)
            val warningDelayMs = cloudLiveSessionCutoffMs - cloudLiveCutoffWarningMs
            if (warningDelayMs > 0L && cloudLiveCutoffWarningMs > 0L) {
                val cutoffAtElapsedMs = elapsedRealtimeMs() + cloudLiveSessionCutoffMs
                val tickMs = recordingCountdownTickMs.coerceAtLeast(1L)
                val warningTick = object : Runnable {
                    override fun run() {
                        if (attempt.sessionCutoffWarning !== this) return
                        if (shuttingDown || cloudLiveAttempt !== attempt || sessionLease !== lease ||
                            stateMachine.current() != RecordingStateMachine.State.RECORDING ||
                            attempt.liveStreamEnded || attempt.claimed
                        ) {
                            attempt.sessionCutoffWarning = null
                            return
                        }
                        val remainingMs = (cutoffAtElapsedMs - elapsedRealtimeMs()).coerceAtLeast(0L)
                        if (remainingMs <= 0L) {
                            attempt.sessionCutoffWarning = null
                            return
                        }
                        runCatching { listener.onCloudLiveCutoffWarning(remainingMs) }
                        handler.postDelayed(this, minOf(tickMs, remainingMs))
                    }
                }
                attempt.sessionCutoffWarning = warningTick
                handler.postDelayed(warningTick, warningDelayMs)
            }
            attempt
        } catch (e: Exception) {
            // Never fails the dictation -- cloud-live is an optional tee -- but a silent catch here
            // meant a misconfigured endpoint, bad model id or blank key (all init `require`s)
            // disabled the feature with zero diagnostics. Control flow is unchanged; this only
            // makes the cause visible.
            Log.w(TAG, "Cloud-live attempt could not start; continuing with the batch pipeline", e)
            attempt.sessionCutoff?.let(handler::removeCallbacks)
            attempt.sessionCutoff = null
            attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
            attempt.sessionCutoffWarning = null
            attempt.liveStreamEnded = true
            if (cloudLiveAttempt === attempt) cloudLiveAttempt = null
            attempt.session?.let { session -> runCatching { session.cancel(); session.close() } }
            null
        }
    }

    /**
     * Proactive 9:00 cutoff for Cloud Live streaming sessions: closes the live WebSocket cleanly
     * without stopping [RecordingEngine] or dropping recorded PCM so recording can continue up to
     * the 10-minute cap and fall back cleanly to the standard batch transcription chain on stop.
     */
    private fun handleCloudLiveSessionCutoff(attempt: CloudLiveAttempt) {
        if (cloudLiveAttempt !== attempt || sessionLease !== attempt.lease || attempt.claimed) return
        if (attempt.terminal != null) return
        attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
        attempt.sessionCutoffWarning = null
        attempt.liveStreamEnded = true
        val timing = attempt.lastTiming ?: CloudLiveTiming(connectStartedAtMs = nowMs())
        val failure = CloudLiveTerminal.Failure(
            reason = CloudLiveFailureReason.SESSION_LIMIT,
            message = "Live transcription session limit reached (9:00)",
            timing = timing,
        )
        attempt.terminal = failure
        attempt.lastTiming = timing
        Log.i(TAG, "Cloud-live 9:00 cutoff reached; closing live stream")
        if (stateMachine.current() == RecordingStateMachine.State.RECORDING) {
            if (attempt.config.recoveryMode == LiveRecoveryMode.CONTINUE_LIVE_SESSION) {
                pauseLiveForContinue(attempt, failure)
                return
            }
            notifyMidRecordingLiveDisconnect(attempt, failure)
        }
        runCatching { attempt.session?.close() }
        resolveCloudLiveAttempt(attempt)
    }

    /**
     * Mid-recording pause for [LiveRecoveryMode.CONTINUE_LIVE_SESSION]: stops the mic immediately
     * while retaining [sessionLease] and accumulated Live text so the user can explicitly choose
     * Continue, Cleanup, Insert, or Discard. Never auto-runs cleanup or auto-inserts on a timer.
     */
    private fun pauseLiveForContinue(
        attempt: CloudLiveAttempt,
        failure: CloudLiveTerminal.Failure,
    ) {
        val accumulated = stitchLiveEditSegments(
            preservedLivePrefix,
            attempt.latestLiveText.orEmpty(),
            preservedLiveSuffix,
        )
        preservedLivePrefix = ""
        preservedLiveSuffix = ""
        attempt.claimed = true
        attempt.liveStreamEnded = true
        attempt.finalWait?.let(handler::removeCallbacks)
        attempt.finalWait = null
        attempt.sessionCutoff?.let(handler::removeCallbacks)
        attempt.sessionCutoff = null
        attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
        attempt.sessionCutoffWarning = null
        if (cloudLiveAttempt === attempt) cloudLiveAttempt = null
        runCatching { attempt.session?.close() }
        cancelRecordingCountdown()

        val elapsedSec = ((nowMs() - attempt.startedAtMs).coerceAtLeast(0L) / 1000L).toInt()
        val event = LiveDisconnectEvent(
            reason = failure.reason.name.lowercase(),
            elapsedSec = elapsedSec,
            continuingLocalRecording = false,
            errorCode = failure.errorCode,
        )
        pendingLiveContinue = PendingLiveContinue(
            lease = attempt.lease,
            config = attempt.config,
            accumulatedLiveText = accumulated,
            startedAtMs = attempt.startedAtMs,
            disconnectEvent = event,
        )
        // Stop active RecordingEngine immediately so mic releases; onRecordingFinished(discarded)
        // preserves sessionLease while pendingLiveContinue holds it.
        stateMachine.reset()
        notifyMidRecordingLiveDisconnect(attempt, failure, continuingLocalRecording = false, presetEvent = event)
        runCatching { listener.onCloudLivePausedForContinue(accumulated, event) }
    }

    /** Main-thread smart disconnect notification: fires once per attempt. */
    private fun notifyMidRecordingLiveDisconnect(
        attempt: CloudLiveAttempt,
        failure: CloudLiveTerminal.Failure,
        continuingLocalRecording: Boolean = true,
        presetEvent: LiveDisconnectEvent? = null,
    ) {
        if (attempt.disconnectAlertEmitted) return
        attempt.disconnectAlertEmitted = true
        val elapsedSec = presetEvent?.elapsedSec
            ?: ((nowMs() - attempt.startedAtMs).coerceAtLeast(0L) / 1000L).toInt()
        val event = presetEvent ?: LiveDisconnectEvent(
            reason = failure.reason.name.lowercase(),
            elapsedSec = elapsedSec,
            continuingLocalRecording = continuingLocalRecording,
            errorCode = failure.errorCode,
        )
        DiagnosticErrorLog.record(
            context = context,
            stage = "stt_live",
            provider = "GEMINI_LIVE",
            model = attempt.config.modelId,
            httpCode = failure.errorCode,
            detail = "${failure.reason.name}: ${failure.message}",
        )
        runCatching {
            val title = if (failure.reason == CloudLiveFailureReason.SESSION_LIMIT) {
                "Live session reached 9:00 limit"
            } else {
                "Live transcription disconnected"
            }
            val body = if (!continuingLocalRecording) {
                if (failure.reason == CloudLiveFailureReason.SESSION_LIMIT) {
                    "Live paused at 9:00 with Continue, Cleanup, Insert, and Discard controls."
                } else {
                    "Live connection dropped and paused with Continue, Cleanup, Insert, and Discard controls."
                }
            } else if (failure.reason == CloudLiveFailureReason.SESSION_LIMIT) {
                "Switched seamlessly to Batch transcription from your local recording."
            } else {
                "Connection dropped during dictation; continued recording for Batch transcription."
            }
            AppNotificationStore.record(
                context = context,
                category = AppNotificationCategory.LIVE_DISCONNECT,
                title = title,
                body = body,
            )
        }
        runCatching { liveDisconnectListener?.onLiveDisconnect(event) }
        runCatching { listener.onCloudLiveDisconnected(event) }
        if (attempt.config.smartDisconnectAlertEnabled) {
            val alert = if (!continuingLocalRecording) {
                if (failure.reason == CloudLiveFailureReason.SESSION_LIMIT) {
                    "Live limit reached (9:00) · Paused"
                } else {
                    "Live disconnected · Paused"
                }
            } else if (failure.reason == CloudLiveFailureReason.SESSION_LIMIT) {
                "Live limit reached (9:00) · Still recording (Batch)"
            } else {
                "Live disconnected · Still recording (Batch)"
            }
            runCatching { backgroundWork.updateStatus(alert) }
            runCatching { listener.onStageStatus(alert) }
            toast(alert)
        }
        if (attempt.config.smartDisconnectHapticEnabled) {
            runCatching { haptics.onLiveDisconnected() }
        }
    }

    /** Flips shared state; the reader thread notices, drains, tears down and hands off via [onRecordingFinished]. */
    internal fun stopAndTranscribe() {
        val lease = sessionLease ?: return
        if (!stateMachine.tryStartTranscribing()) return
        cancelRecordingCountdown()
        // #385: the one stop path for the ring/IME/tile/automation taps AND silence auto-stop
        // (which posts here). Discard-while-recording (3-second hold) routes through cancelRecording()
        // and deliberately does not play the stop tick; shutdown / keyboard dismissal likewise.
        haptics.onRecordingStopped()
        activeToken = guard.start()
        val deadline = elapsedRealtimeMs() + WATCHDOG_TIMEOUT_MS
        postRecordingDeadlineAtElapsedMs = deadline
        cloudLiveAttempt?.takeIf { it.lease === lease }?.let { attempt ->
            combinedLiveText(attempt)?.let { inFlightLiveText = it }
            if (!attempt.liveStreamEnded) {
                runCatching { attempt.session?.endActivity() }
            }
        }
        pipelineTiming.start(PipelineTiming(stopTapAtMs = System.currentTimeMillis(), correlationId = correlationIdFor(activeToken)))
        armWatchdog(activeToken, lease, deadline)
        listener.onEnterTranscribingUi()
    }

    /**
     * Pre-warms the local cleanup model (#95) at recording start on capable devices, so its cold
     * GGUF load (mmap + first-touch page faults on a several-hundred-MB file) overlaps with the
     * user still talking and the transcription that follows rather than consuming
     * [CLEANUP_WATERFALL_HARD_CAP_MS]'s cleanup budget -- see [LocalCleanupModelHolder.warmUpAsync].
     *
     * The F-Droid Redmi Note 8T reviewer measured 1.58 GB VmRSS on a 3.6 GB device while the
     * ~1 GB cleanup model overlapped batch ASR. [LocalCleanupPrewarmDecision] therefore defers
     * only that speculative load on constrained hardware; capable devices retain the exact former
     * behavior because a cold GGUF load has consumed the entire cleanup waterfall budget in use.
     *
     * Deliberately checked (not unconditional): only bothers when cleanup is actually enabled
     * and the configured waterfall would use LOCAL_LLM for at least one step, since otherwise
     * this would resident-load a multi-hundred-MB model into memory for a dictation that will
     * never touch it (e.g. cleanup off, or an all-cloud waterfall).
     */
    private fun resolveSttCredential(entry: ProviderChainEntry): String =
        entry.vaultKeyId?.takeIf { it.isNotBlank() }?.let { ApiKeyVaultStore.resolveSecret(context, it) }?.ifBlank { null }
            ?: ProviderCredentialStore.getOrLegacy(context, entry)

    private fun sttAccountKeyFor(entry: ProviderChainEntry): String? = when {
        entry.kind == ProviderKind.LOCAL -> null
        !entry.vaultKeyId.isNullOrBlank() -> "vault:${entry.vaultKeyId}"
        !entry.presetId.isNullOrBlank() -> "preset:${entry.presetId.lowercase()}"
        else -> "kind:${entry.kind.name}:${entry.baseUrlOverride?.let(PostProcessor::normalizeBaseUrl) ?: ""}"
    }

    private fun isCloudSttEligibleForCurrentSettings(): Boolean = isCloudSttEligible(
        useLocal = prefs().getBoolean("use_local", true),
        allowCloudFallback = DictationModeToggle.allowCloudFallback(context),
        chain = ProviderChainStore.load(context),
        isConfigured = { resolveSttCredential(it).isNotBlank() },
    )

    private fun warmUpLocalCleanupModelIfNeeded() {
        if (!LocalCleanupPrewarmDecision.shouldWarmUp(deviceMemoryTier)) return
        if (!PostProcessingToggle.shouldRunCleanup(PostProcessingToggle.isEnabled(context))) return
        val providerChain = ProviderChainStore.load(context)
        val selectedModel = LocalCleanupProvider.selectedModel(context)
        val modelFile = ModelDownloader.localCleanupModelFile(context, selectedModel) ?: return
        val effectiveChain = ProviderChainRuntime.effectiveChainForCleanup(
            chain = providerChain,
            cloudEnabled = CloudFeatureToggle.cleanupEnabled(context),
            allowLocalFallback = DictationModeToggle.allowLocalFallback(context),
            localModelAvailable = true,
            localModelArchive = selectedModel.archive,
        )
        if (!effectiveChain.usesLocalLlm()) return
        LocalCleanupModelHolder.warmUpAsync(modelFile.absolutePath)
    }

    /**
     * Reloads the batch (and, if enabled, streaming) transcriber if [onTrimMemory] released them
     * under memory pressure (#98) or [unloadTranscribersIfIdle] released them after idling (#305), or reloads only batch ASR after constrained-device cleanup
     * sequencing. Both paths run when recording starts so their smaller model loads overlap with
     * the user speaking rather than adding transcription-time latency.
     */
    private fun warmUpTranscribersIfTrimmed() {
        if (transcribersTrimmed) {
            transcribersTrimmed = false
            batchTranscriberReleasedForCleanup = false
            transcriberHooks.runOffMain { initLocalModel() }
            transcriberHooks.runOffMain { initStreamingModel() }
        } else if (batchTranscriberReleasedForCleanup) {
            batchTranscriberReleasedForCleanup = false
            transcriberHooks.runOffMain { initLocalModel() }
        }
    }

    /**
     * Pre-warms DNS/TCP/TLS for whatever cloud host(s) this dictation would actually call (#100
     * perceived-latency follow-up), the same "pay the cost while the user is still talking"
     * timing [warmUpLocalCleanupModelIfNeeded]/[warmUpTranscribersIfTrimmed] already use. Reads
     * the same [ProviderChainStore]/[CloudFeatureToggle] state the real transcription and cleanup
     * call sites resolve against, so this only opens connections a real call could actually use.
     *
     * The [ProviderCredentialStore] gate (#168) is what makes that last sentence true: without
     * it this warmed a host for a provider that has no key, which both real call paths refuse to
     * contact, so a Local-mode user with cleanup off and no key still opened a TLS connection to
     * api.openai.com on every dictation.
     */
    private fun warmUpCloudConnectionsIfNeeded() {
        val hosts = hostsToWarmForDictation(
            chain = ProviderChainStore.load(context),
            useLocal = prefs().getBoolean("use_local", true),
            allowCloudFallback = DictationModeToggle.allowCloudFallback(context),
            postProcessingEnabled = PostProcessingToggle.shouldRunCleanup(PostProcessingToggle.isEnabled(context)),
            cloudCleanupEnabled = CloudFeatureToggle.cleanupEnabled(context),
            isConfigured = { resolveSttCredential(it).isNotBlank() },
        )
        NetworkWarmup.warmUpAsync(hosts)
    }

    /**
     * Unified 3-second hold while RECORDING (Phase 3B.1):
     * - If Cloud Live already cut mid-recording and captured non-blank live text, stop recording,
     *   discard remaining audio, and deliver the captured live text immediately.
     * - Otherwise delegate to [cancelRecording] for a true Batch discard.
     */
    fun cancelOrKeepLiveRecording(): Boolean {
        if (stateMachine.current() != RecordingStateMachine.State.RECORDING) return false
        val lease = sessionLease ?: return false
        val attempt = cloudLiveAttempt?.takeIf { it.lease === lease }
        val liveText = attempt?.takeIf { it.liveStreamEnded }?.let(::combinedLiveText)
        if (liveText != null) {
            cancelRecordingCountdown()
            cancelCloudLiveAttempt(attempt)
            inFlightLiveText = null
            inFlightRawSttText = null
            haptics.onCancelDiscard()
            listener.deliverText(
                finalizeForDelivery(liveText),
                rawText = null,
                paidFallbackGroup = null,
                cleanupError = null,
                feedbackDurationMs = 2000,
            )
            toast("Recording stopped \u2014 kept live text")
            resetToIdle(lease)
            return true
        }
        return cancelRecording()
    }

    /** 3-second hold while RECORDING: discard the active recording and return to idle without transcribing. */
    fun cancelRecording(): Boolean {
        if (stateMachine.current() != RecordingStateMachine.State.RECORDING) return false
        val lease = sessionLease ?: return false
        cancelRecordingCountdown()
        haptics.onCancelDiscard()
        pipelineTiming.abandon()
        resetToIdle(lease)
        toast("Recording discarded")
        return true
    }

    /** Explicit true discard action (e.g. Live Window `Discard` button): never keeps live text. */
    fun forceDiscardRecording(): Boolean = cancelRecording()

    /**
     * Finishes immediately using already-captured Live text while RECORDING (active streaming OR
     * post-cut recording), while paused in `CONTINUE_LIVE_SESSION`, or while TRANSCRIBING
     * (cancelling in-flight Batch). Inserts raw captured Live text immediately, skipping Post-Cleanup.
     */
    fun finishWithCapturedLiveText() {
        if (pendingLiveContinue != null) {
            finishContinueInsertRaw()
            return
        }
        when (stateMachine.current()) {
            RecordingStateMachine.State.RECORDING -> {
                val lease = sessionLease ?: return
                val attempt = cloudLiveAttempt?.takeIf { it.lease === lease }
                val liveText = stitchLiveEditSegments(
                    preservedLivePrefix,
                    attempt?.latestLiveText.orEmpty(),
                    preservedLiveSuffix,
                ).takeIf { it.isNotBlank() } ?: return
                cancelRecordingCountdown()
                cancelCloudLiveAttempt(attempt)
                inFlightLiveText = null
                inFlightRawSttText = null
                haptics.onRecordingStopped()
                listener.deliverText(
                    finalizeForDelivery(liveText),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000L,
                    liveText = null,
                )
                resetToIdle(lease)
            }
            RecordingStateMachine.State.TRANSCRIBING -> {
                if (pendingReconciliation != null) {
                    chooseReconciliationKeepLive()
                    return
                }
                val lease = sessionLease ?: return
                val liveText = (cloudLiveAttempt?.takeIf { it.lease === lease }?.let(::combinedLiveText) ?: inFlightLiveText)
                    ?.takeIf { it.isNotBlank() } ?: return
                inFlightCall.cancel()
                cancelCloudLiveAttempt()
                listener.deliverText(
                    finalizeForDelivery(liveText),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000L,
                    liveText = null,
                )
                resetToIdle(lease)
            }
            RecordingStateMachine.State.IDLE -> Unit
        }
    }

    /** Explicit `Continue` action in [LiveRecoveryMode.CONTINUE_LIVE_SESSION]: starts a fresh
     *  RecordingEngine + brand-new CloudLiveAttempt on the same lease, appending below preserved text. */
    fun continueLiveSession() {
        val pending = pendingLiveContinue ?: return
        if (sessionLease !== pending.lease) return
        pendingLiveContinue = null
        val started = startRecordingWithLease(
            pending.lease,
            continuingPrefix = pending.accumulatedLiveText,
            continuingSuffix = pending.suffixText,
        )
        if (!started) {
            // Preserve the user's captured text if mic failed to reopen.
            pendingLiveContinue = pending
            preservedLivePrefix = ""
            preservedLiveSuffix = ""
            runCatching { listener.onCloudLivePausedForContinue(pending.accumulatedLiveText, pending.disconnectEvent) }
        }
    }

    /**
     * Pauses an active Cloud Live streaming session cleanly for inline editing inside the Live
     * Window without triggering a disconnect alert/error or releasing [sessionLease].
     */
    fun pauseLiveForEdit(): String? {
        pendingLiveContinue?.let { return it.accumulatedLiveText }
        if (stateMachine.current() != RecordingStateMachine.State.RECORDING) return null
        val lease = sessionLease ?: return null
        val attempt = cloudLiveAttempt?.takeIf { it.lease === lease }
        val accumulated = stitchLiveEditSegments(
            preservedLivePrefix,
            attempt?.latestLiveText.orEmpty(),
            preservedLiveSuffix,
        )
        if (accumulated.isBlank()) return null

        if (attempt != null) {
            attempt.claimed = true
            attempt.liveStreamEnded = true
            attempt.finalWait?.let(handler::removeCallbacks)
            attempt.finalWait = null
            attempt.sessionCutoff?.let(handler::removeCallbacks)
            attempt.sessionCutoff = null
            attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
            attempt.sessionCutoffWarning = null
            if (cloudLiveAttempt === attempt) cloudLiveAttempt = null
            runCatching { attempt.session?.close() }
        }
        cancelRecordingCountdown()
        preservedLivePrefix = ""
        preservedLiveSuffix = ""
        haptics.reset()

        val cfg = attempt?.config ?: liveConfigProvider()
        val startedAt = attempt?.startedAtMs ?: nowMs()
        val elapsedSec = ((nowMs() - startedAt).coerceAtLeast(0L) / 1000L).toInt()
        pendingLiveContinue = PendingLiveContinue(
            lease = lease,
            config = cfg,
            accumulatedLiveText = accumulated,
            startedAtMs = startedAt,
            disconnectEvent = LiveDisconnectEvent(
                reason = "user_edit_pause",
                elapsedSec = elapsedSec,
                continuingLocalRecording = false,
            ),
            suffixText = "",
        )
        stateMachine.reset()
        return accumulated
    }

    /** Persists edited transcript text back into the paused Live continuation state. */
    fun commitEditedLiveText(editedText: String) {
        val pending = pendingLiveContinue ?: return
        if (sessionLease !== pending.lease) return
        pendingLiveContinue = PendingLiveContinue(
            lease = pending.lease,
            config = pending.config,
            accumulatedLiveText = editedText.trim(),
            startedAtMs = pending.startedAtMs,
            disconnectEvent = pending.disconnectEvent,
            suffixText = "",
        )
    }

    /**
     * Resumes Live dictation at the cursor or selection range `[selectionStart, selectionEnd]`
     * inside [fullText], stitching newly spoken words between prefix and suffix.
     */
    fun continueLiveAtCursor(fullText: String, selectionStart: Int, selectionEnd: Int) {
        val pending = pendingLiveContinue ?: return
        if (sessionLease !== pending.lease) return
        val safeStart = minOf(selectionStart, selectionEnd).coerceIn(0, fullText.length)
        val safeEnd = maxOf(selectionStart, selectionEnd).coerceIn(safeStart, fullText.length)
        val prefix = fullText.substring(0, safeStart)
        val suffix = fullText.substring(safeEnd)
        val fallbackPending = PendingLiveContinue(
            lease = pending.lease,
            config = pending.config,
            accumulatedLiveText = stitchLiveEditSegments(prefix, "", suffix),
            startedAtMs = pending.startedAtMs,
            disconnectEvent = pending.disconnectEvent,
            suffixText = suffix,
        )
        pendingLiveContinue = null
        val started = startRecordingWithLease(
            pending.lease,
            continuingPrefix = prefix,
            continuingSuffix = suffix,
        )
        if (!started) {
            pendingLiveContinue = fallbackPending
            preservedLivePrefix = ""
            preservedLiveSuffix = ""
            runCatching {
                listener.onCloudLivePausedForContinue(
                    fallbackPending.accumulatedLiveText,
                    fallbackPending.disconnectEvent,
                )
            }
        }
    }

    /** Commits [editedText] and finishes through standard cleanup/raw insertion + History. */
    fun finishContinueFromEdit(editedText: String) {
        commitEditedLiveText(editedText)
        val pending = pendingLiveContinue ?: return
        if (sessionLease !== pending.lease) return
        if (pending.accumulatedLiveText.isBlank()) {
            pendingLiveContinue = null
            pipelineTiming.abandon()
            toast(NO_SPEECH_MESSAGE)
            resetToIdle(pending.lease)
            return
        }
        if (pending.config.postCleanupEnabled) {
            finishContinueWithPostCleanup()
        } else {
            finishContinueInsertRaw()
        }
    }

    /** Explicit `Cleanup` action in [LiveRecoveryMode.CONTINUE_LIVE_SESSION]: runs Live Post-Cleanup
     *  over the accumulated Live text and delivers on completion. */
    fun finishContinueWithPostCleanup() {
        val pending = pendingLiveContinue ?: return
        if (sessionLease !== pending.lease) return
        pendingLiveContinue = null
        val accumulated = pending.accumulatedLiveText.trim()
        if (accumulated.isBlank()) {
            pipelineTiming.abandon()
            toast(NO_SPEECH_MESSAGE)
            resetToIdle(pending.lease)
            return
        }
        stateMachine.tryStartTranscribingFromIdle()
        val token = guard.start()
        activeToken = token
        val deadline = elapsedRealtimeMs() + WATCHDOG_TIMEOUT_MS
        postRecordingDeadlineAtElapsedMs = deadline
        inFlightLiveText = accumulated
        val now = System.currentTimeMillis()
        pipelineTiming.start(PipelineTiming(stopTapAtMs = now, correlationId = correlationIdFor(token), drainAtMs = now))
        armWatchdog(token, pending.lease, deadline)
        listener.onEnterTranscribingUi()
        thread {
            handleLiveTranscriptionResult(
                text = accumulated,
                token = token,
                lease = pending.lease,
                config = pending.config.copy(postCleanupEnabled = true),
            )
        }
    }

    /** Explicit `Insert` raw action in [LiveRecoveryMode.CONTINUE_LIVE_SESSION]: delivers accumulated
     *  Live text immediately without Post-Cleanup and releases the lease cleanly. */
    fun finishContinueInsertRaw() {
        val pending = pendingLiveContinue ?: return
        if (sessionLease !== pending.lease) return
        pendingLiveContinue = null
        val accumulated = pending.accumulatedLiveText.trim()
        if (accumulated.isBlank()) {
            pipelineTiming.abandon()
            toast(NO_SPEECH_MESSAGE)
            resetToIdle(pending.lease)
            return
        }
        listener.deliverText(
            finalizeForDelivery(accumulated),
            rawText = null,
            paidFallbackGroup = null,
            cleanupError = null,
            feedbackDurationMs = 2000L,
            liveText = null,
        )
        resetToIdle(pending.lease)
    }

    /** Explicit `Discard` action in [LiveRecoveryMode.CONTINUE_LIVE_SESSION]: drops accumulated text
     *  and releases the lease cleanly. */
    fun discardContinueSession() {
        val pending = pendingLiveContinue ?: return
        if (sessionLease !== pending.lease) return
        pendingLiveContinue = null
        pipelineTiming.abandon()
        resetToIdle(pending.lease)
        toast("Recording discarded")
    }

    /** `ASK_ME` reconciliation: keep captured Live text immediately, cancelling any in-flight Batch work. */
    fun chooseReconciliationKeepLive() {
        val rec = pendingReconciliation ?: return
        pendingReconciliation = null
        cancelReconciliationTimeout()
        inFlightCall.cancel()
        listener.deliverText(
            finalizeForDelivery(rec.liveText),
            rawText = null,
            paidFallbackGroup = null,
            cleanupError = null,
            feedbackDurationMs = 2000L,
            liveText = null,
        )
        resetToIdle(rec.lease)
    }

    /** `ASK_ME` reconciliation: commit Batch text (immediately if ready, or queue auto-commit once ready). */
    fun chooseReconciliationUseBatch() {
        val rec = pendingReconciliation ?: return
        if (rec.batchReady && rec.batchText != null) {
            pendingReconciliation = null
            cancelReconciliationTimeout()
            listener.deliverText(
                rec.batchText!!,
                rawText = rec.batchRawText,
                paidFallbackGroup = rec.paidFallbackGroup,
                cleanupError = rec.cleanupError,
                feedbackDurationMs = rec.feedbackDurationMs,
                liveText = rec.liveText,
            )
            resetToIdle(rec.lease)
        } else {
            rec.userQueuedUseBatch = true
        }
    }

    /** `ASK_ME` reconciliation: dismiss card / release lease cleanly without leaving a dangling session. */
    fun dismissReconciliation() {
        val rec = pendingReconciliation ?: return
        pendingReconciliation = null
        cancelReconciliationTimeout()
        inFlightCall.cancel()
        pipelineTiming.abandon()
        resetToIdle(rec.lease)
    }

    private fun armReconciliationTimeout(rec: PendingLiveReconciliation) {
        cancelReconciliationTimeout()
        if (shuttingDown) return
        val runnable = Runnable {
            reconciliationTimeoutRunnable = null
            val active = pendingReconciliation
            if (active !== rec || sessionLease !== rec.lease || !guard.isCurrent(rec.token)) return@Runnable
            pendingReconciliation = null
            inFlightCall.cancel()
            val batchText = active.batchText
            if (active.batchReady && batchText != null) {
                listener.deliverText(
                    batchText,
                    rawText = active.batchRawText,
                    paidFallbackGroup = active.paidFallbackGroup,
                    cleanupError = active.cleanupError,
                    feedbackDurationMs = active.feedbackDurationMs,
                    liveText = active.liveText,
                )
            } else {
                listener.deliverText(
                    finalizeForDelivery(active.liveText),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000L,
                    liveText = null,
                )
            }
            resetToIdle(active.lease)
        }
        reconciliationTimeoutRunnable = runnable
        handler.postDelayed(runnable, reconciliationTimeoutMs.coerceAtLeast(1L))
    }

    private fun cancelReconciliationTimeout() {
        reconciliationTimeoutRunnable?.let(handler::removeCallbacks)
        reconciliationTimeoutRunnable = null
    }

    private fun deliverToListener(
        text: String,
        rawText: String?,
        paidFallbackGroup: CleanupStepGroup?,
        cleanupError: String?,
        feedbackDurationMs: Long,
        liveText: String?,
    ) {
        if (liveText != null) {
            listener.deliverText(
                text,
                rawText = rawText,
                paidFallbackGroup = paidFallbackGroup,
                cleanupError = cleanupError,
                feedbackDurationMs = feedbackDurationMs,
                liveText = liveText,
            )
        } else {
            listener.deliverText(
                text,
                rawText = rawText,
                paidFallbackGroup = paidFallbackGroup,
                cleanupError = cleanupError,
                feedbackDurationMs = feedbackDurationMs,
            )
        }
    }

    private fun deliverBatchResultOrHoldForReconciliation(
        token: Int,
        lease: DictationSessionLease,
        text: String,
        rawText: String?,
        paidFallbackGroup: CleanupStepGroup?,
        cleanupError: String?,
        feedbackDurationMs: Long,
    ) {
        val rec = pendingReconciliation?.takeIf { it.token == token && it.lease === lease }
        if (rec != null) {
            if (rec.userQueuedUseBatch) {
                pendingReconciliation = null
                cancelReconciliationTimeout()
                deliverToListener(
                    text,
                    rawText = rawText,
                    paidFallbackGroup = paidFallbackGroup,
                    cleanupError = cleanupError,
                    feedbackDurationMs = feedbackDurationMs,
                    liveText = rec.liveText,
                )
                resetToIdle(lease)
            } else {
                rec.batchReady = true
                rec.batchText = text
                rec.batchRawText = rawText
                rec.paidFallbackGroup = paidFallbackGroup
                rec.cleanupError = cleanupError
                rec.feedbackDurationMs = feedbackDurationMs
                armReconciliationTimeout(rec)
                listener.onLiveReconciliationBatchReady(rec.liveText, text)
            }
            return
        }
        val capturedLive = inFlightLiveText?.takeIf { it.isNotBlank() }
        deliverToListener(
            text,
            rawText = rawText,
            paidFallbackGroup = paidFallbackGroup,
            cleanupError = cleanupError,
            feedbackDurationMs = feedbackDurationMs,
            liveText = capturedLive,
        )
        resetToIdle(lease)
    }

    /** Fallback for Batch STT failure/no-speech while an `ASK_ME` reconciliation holds captured Live text. */
    private fun recoverReconciliationWithLiveText(token: Int, lease: DictationSessionLease): Boolean {
        val rec = pendingReconciliation?.takeIf { it.token == token && it.lease === lease } ?: return false
        pendingReconciliation = null
        cancelReconciliationTimeout()
        listener.deliverText(
            finalizeForDelivery(rec.liveText),
            rawText = null,
            paidFallbackGroup = null,
            cleanupError = null,
            feedbackDurationMs = 2000L,
            liveText = null,
        )
        resetToIdle(lease)
        return true
    }

    /** Unified 3-second hold while TRANSCRIBING/CLEANING: abort in-flight work, keeping captured
     *  Live text or raw STT text when available, or pure cancel otherwise. */
    fun cancelTranscription() {
        if (stateMachine.current() != RecordingStateMachine.State.TRANSCRIBING) return
        val lease = sessionLease ?: return
        val capturedLive = (cloudLiveAttempt?.takeIf { it.lease === lease }?.let(::combinedLiveText) ?: inFlightLiveText)
            ?.takeIf { it.isNotBlank() }
        val capturedRaw = inFlightRawSttText?.takeIf { it.isNotBlank() }
        inFlightCall.cancel()
        cancelCloudLiveAttempt()
        haptics.onCancelDiscard()
        when {
            capturedLive != null -> {
                listener.deliverText(
                    finalizeForDelivery(capturedLive),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000,
                )
                toast("Cancelled \u2014 kept live text")
            }
            capturedRaw != null -> {
                listener.deliverText(
                    finalizeForDelivery(capturedRaw),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000,
                )
                toast("Cleanup cancelled \u2014 inserted raw text")
            }
            else -> {
                // H2 (#192): this dictation will never reach finishInjection, so drop its timeline now --
                // otherwise the next unrelated injection would consume it as its own.
                pipelineTiming.abandon()
                toast("Transcription cancelled")
            }
        }
        resetToIdle(lease)
    }

    /** Backstop for a callback that never arrives (stalled socket, hung local model, etc). See #20. */
    private fun armWatchdog(
        token: Int,
        lease: DictationSessionLease,
        deadlineAtElapsedMs: Long = postRecordingDeadlineAtElapsedMs,
    ) {
        cancelWatchdog()
        val delayMs = if (deadlineAtElapsedMs != 0L) {
            (deadlineAtElapsedMs - elapsedRealtimeMs()).coerceAtLeast(0L)
        } else {
            WATCHDOG_TIMEOUT_MS
        }
        val runnable = Runnable {
            watchdogRunnable = null
            if (guard.isCurrent(token)) {
                inFlightCall.cancel()
                // H2 (#192): a timed-out dictation never reaches finishInjection; drop its
                // timeline so a later unrelated injection can't consume it.
                pipelineTiming.abandon()
                reportFailure(BackgroundFailure.TIMED_OUT)
                resetToIdle(lease)
                toast("Transcription timed out")
            }
        }
        watchdogRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun cancelWatchdog() {
        watchdogRunnable?.let { handler.removeCallbacks(it) }
        watchdogRunnable = null
    }

    private fun startRecordingCountdown(lease: DictationSessionLease) {
        cancelRecordingCountdown()
        if (shuttingDown || recordingCapMs <= recordingCountdownStartMs) return
        val startedAt = elapsedRealtimeMs()
        val startMs = recordingCountdownStartMs
        val capMs = recordingCapMs
        val tickMs = recordingCountdownTickMs.coerceAtLeast(1L)
        val runnable = object : Runnable {
            override fun run() {
                if (recordingCountdownRunnable !== this) return
                if (shuttingDown || sessionLease !== lease || stateMachine.current() != RecordingStateMachine.State.RECORDING) {
                    cancelRecordingCountdown()
                    return
                }
                val elapsed = (elapsedRealtimeMs() - startedAt).coerceAtLeast(0L)
                val remainingMs = (capMs - elapsed).coerceIn(0L, capMs - startMs)
                listener.onRecordingCountdown(remainingMs)
                if (remainingMs <= 0L) {
                    recordingCountdownRunnable = null
                    return
                }
                handler.postDelayed(this, minOf(tickMs, remainingMs))
            }
        }
        recordingCountdownRunnable = runnable
        handler.postDelayed(runnable, startMs.coerceAtLeast(0L))
    }

    private fun cancelRecordingCountdown() {
        recordingCountdownRunnable?.let { handler.removeCallbacks(it) }
        recordingCountdownRunnable = null
    }

    /** Common teardown for every path back to IDLE: normal completion, cancel, or watchdog. */
    internal fun resetToIdle(expectedLease: DictationSessionLease) {
        if (sessionLease !== expectedLease) return
        try {
            cancelRecordingCountdown()
            cancelReconciliationTimeout()
            pendingReconciliation = null
            pendingLiveContinue = null
            preservedLivePrefix = ""
            preservedLiveSuffix = ""
            haptics.reset()
            cancelCloudLiveAttempt()
            inFlightLiveText = null
            inFlightRawSttText = null
            cancelWatchdog()
            postRecordingDeadlineAtElapsedMs = 0L
            guard.cancel()
            activeToken = 0
            // M6: the pipeline is terminal here -- injection finished, cancel, watchdog, or error
            // (reset(msg) funnels here too) -- so the recording+transcription wakelock window ends.
            // isHeld-guarded and non-reference-counted, so the paths where no dictation was running
            // (e.g. preview-before-inject's early resetToIdle) are harmless no-ops or early releases
            // that the next startRecording() re-acquires.
            releaseTranscriptionWakeLock()
            // #284: the pipeline is terminal, so the foreground-service hold ends with the wakelock.
            endBackgroundHold()
            // #115: deliberately NOT abandoned here. resetToIdle runs immediately after beginPreview()
            // too (preview-before-inject, #40) -- well before the real injectText() call that resolves
            // the preview, possibly seconds later on a timeout. Abandoning here would silently drop
            // pipeline timing for every previewed dictation. Instead each non-happy-path exit
            // (cancel, watchdog, no-speech, reset(msg)) calls pipelineTiming.abandon() itself (H2,
            // #192), and the happy path consumes exactly once in the host's finishInjection().
            stateMachine.reset()
            listener.onIdleUi()
            teardownStreamingPreview()
        } finally {
            // Cancellation can reach IDLE while AudioRecord's reader is still draining. Its exact
            // lease stays held until onRecordingFinished confirms the microphone is released.
            if (recordingEngine?.isReaderTeardownPending() != true) {
                releaseSessionLease(expectedLease)
            }
        }
        // #305: back to IDLE (only reached when the lease matched) -- start the idle window. Armed
        // even when the lease is still held for a draining reader (cancel while recording): that
        // lease is later released by onRecordingFinished's discarded path, which never arms the
        // timer, and unloadTranscribersIfIdle re-arms itself while it still finds the lease held.
        if (stateMachine.current() == RecordingStateMachine.State.IDLE) scheduleIdleUnload()
    }

    /** The runtime half of streaming teardown. Host/UI cleanup is always delivered on main; native
     *  stream release stays on the caller so asynchronous shutdown never routes UI callbacks from
     *  its worker thread. */
    private fun teardownStreamingPreview() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener.onStreamingTeardown()
        } else {
            handler.post { listener.onStreamingTeardown() }
        }
        streamingTranscriberSlot.use { it.endSession() }
    }

    /** Called on the reader thread once the AudioRecord has been drained and released. */
    private fun onRecordingFinished(
        engine: RecordingEngine,
        result: RecordingEngine.Result,
        lease: DictationSessionLease,
    ) {
        // Clear the reference only if it still points at THIS engine (H2): a late old-session
        // handoff must not null out the *new* engine's reference, or shutdown would skip its
        // teardown and leave the new reader keeping the mic hot after the service appears off.
        if (recordingEngine === engine) recordingEngine = null
        if (result.discarded) {
            result.pcmFile?.delete()
            result.compressedFile?.delete()
            // In CONTINUE_LIVE_SESSION pause (or a new resumed RecordingEngine on the same lease),
            // the mic was intentionally paused/restarted while keeping sessionLease alive.
            if (pendingLiveContinue?.lease === lease ||
                (recordingEngine != null && recordingEngine !== engine && sessionLease === lease)
            ) {
                return
            }
            // The attempt is abandoned with it: nothing downstream will ever claim or time it out
            // (setupTimeout is cancelled once setup lands, finalTimeout is only armed by
            // endActivity, and stopAndTranscribe never ran), so without this the authenticated
            // microphone socket stays open with no reference held anywhere.
            cancelCloudLiveAttemptForLeaseOnMain(lease)
            // During shutdown the host deliberately keeps ownership until reader teardown AND
            // cancellation finish below. Every other discarded handoff can release immediately.
            if (!shuttingDown) {
                releaseSessionLease(lease)
            } else if (shutdownLeaseAwaitingReader === lease) {
                shutdownLeaseAwaitingReader = null
                releaseSessionLease(lease)
            }
            return // service destroyed / recording forced off — nothing to transcribe
        }

        // #115: mark stop-tap -> reader-drain/PCM-handoff the instant it actually happens, on
        // this reader thread, rather than waiting for the main-thread token resolution below --
        // resolveLateRecordingOnMain's hop can add a real, variable delay that would otherwise be
        // silently folded into this measurement.
        pipelineTiming.markDrained(System.currentTimeMillis())

        val token = when {
            activeToken != 0 && guard.isCurrent(activeToken) -> activeToken
            result.stopReason == RecordingEngine.StopReason.MAX_DURATION -> {
                startMaxDurationTranscription(result, lease)
                return
            }
            else -> {
                // No valid token from this thread's view — but that view can be stale (#66): the
                // stop tap mints the token on the main thread *after* the RECORDING->TRANSCRIBING
                // CAS this reader thread reacted to, so deciding to discard here could silently
                // drop a real dictation. Resolve on the main thread instead, where token/state
                // are authoritative — mirroring startMaxDurationTranscription's pattern.
                handler.post { resolveLateRecordingOnMain(result, lease) }
                return
            }
        }
        continueWithCloudLiveOrBatch(result, token, lease)
    }

    /** Main-thread resolution for a recording that finished without a token (#66/#90) — see
     *  [resolveLateRecording] for the decision table. */
    private fun resolveLateRecordingOnMain(
        result: RecordingEngine.Result,
        lease: DictationSessionLease,
    ) {
        val token = activeToken
        when (resolveLateRecording(token, guard.isCurrent(token), stateMachine.current())) {
            LateRecordingResolution.CONTINUE_TRANSCRIPTION -> thread { continueWithCloudLiveOrBatch(result, token, lease) }
            LateRecordingResolution.DISCARD -> {
                // Abandoned without reaching resetToIdle: the attempt would otherwise keep an
                // authenticated, un-timed-out microphone socket open with no owner.
                cloudLiveAttempt?.takeIf { it.lease === lease }?.let(::cancelCloudLiveAttempt)
                result.pcmFile?.delete()
                result.compressedFile?.delete()
                releaseSessionLease(lease)
            }
            LateRecordingResolution.DISCARD_AND_RESET -> {
                // Mic error mid-recording (#90): the reader thread self-claimed TRANSCRIBING but
                // no transcription will run and no watchdog was armed — without this reset the
                // overlay stays stuck in TRANSCRIBING with taps as no-ops forever.
                result.pcmFile?.delete()
                result.compressedFile?.delete()
                resetRecordingError(
                    result.errorMessage?.let { "Recording error: $it" } ?: "Recording stopped unexpectedly",
                    lease,
                )
            }
        }
    }

    /**
     * The reader thread can hit the duration cap without a UI tap, so no token exists yet. Mint
     * that token on the main thread with a fresh state check; if the user/service already reset to
     * IDLE, discard the temp file instead of resurrecting a cancelled transcription.
     */
    private fun startMaxDurationTranscription(
        result: RecordingEngine.Result,
        lease: DictationSessionLease,
    ) {
        handler.post {
            cancelRecordingCountdown()
            if (stateMachine.current() != RecordingStateMachine.State.TRANSCRIBING || activeToken != 0) {
                // Same abandon-without-resetToIdle shape as the other discard paths.
                cloudLiveAttempt?.takeIf { it.lease === lease }?.let(::cancelCloudLiveAttempt)
                result.pcmFile?.delete()
                result.compressedFile?.delete()
                releaseSessionLease(lease)
                return@post
            }
            // #385: max-duration cap stop gets the stop tick (ERROR stops deliberately do not).
            haptics.onRecordingStopped()
            val token = guard.start()
            activeToken = token
            val deadline = elapsedRealtimeMs() + WATCHDOG_TIMEOUT_MS
            postRecordingDeadlineAtElapsedMs = deadline
            cloudLiveAttempt?.takeIf { it.lease === lease }?.let { attempt ->
                combinedLiveText(attempt)?.let { inFlightLiveText = it }
                if (!attempt.liveStreamEnded) {
                    runCatching { attempt.session?.endActivity() }
                }
            }
            // #115: max-duration auto-stop has no real user "stop tap" -- the cap itself is the
            // trigger -- so anchor the timeline here instead, at the moment this app-side decided
            // the dictation is over. drainAtMs is set to the same instant since the drain already
            // happened (this whole branch runs after onRecordingFinished already returned) before
            // any pipelineTiming existed to record it against.
            val nowMs = System.currentTimeMillis()
            pipelineTiming.start(PipelineTiming(stopTapAtMs = nowMs, correlationId = correlationIdFor(token), drainAtMs = nowMs))
            armWatchdog(token, lease, deadline)
            listener.onEnterTranscribingUi()
            toast("Recording limit reached (10 min) — transcribing…")
            thread { continueWithCloudLiveOrBatch(result, token, lease) }
        }
    }

    private fun continueWithCloudLiveOrBatch(
        result: RecordingEngine.Result,
        token: Int,
        lease: DictationSessionLease,
    ) {
        val attempt = cloudLiveAttempt
        if (attempt == null || attempt.lease !== lease) {
            continueTranscription(result, token, lease)
            return
        }
        handler.post {
            if (cloudLiveAttempt !== attempt || sessionLease !== lease || !guard.isCurrent(token)) {
                // This attempt can never be claimed now (recordingResult was never set and no
                // finalWait was armed, so resolveCloudLiveAttempt would bail forever) -- cancel it
                // rather than leaving an inert, still-open authenticated socket behind.
                cancelCloudLiveAttempt(attempt)
                result.pcmFile?.delete()
                result.compressedFile?.delete()
                return@post
            }
            attempt.recordingResult = result
            attempt.token = token
            resolveCloudLiveAttempt(attempt)
            if (!attempt.claimed && attempt.finalWait == null) {
                val timeout = Runnable {
                    attempt.finalWait = null
                    // No terminal ever arrived within the bounded wait -- the mid-stream drop /
                    // wedged-socket case, which reports no CloudLiveFailureReason of its own
                    // (#233 item 10). Distinguished from BATCH_SERVED_LIVE_FAILED so a device
                    // trial can tell "the session told us it broke" from "it went silent".
                    if (cloudLiveAttempt === attempt && !attempt.claimed) {
                        startCloudLiveBatchFallback(
                            attempt,
                            if (attempt.terminal == null) CloudLiveOutcome.BATCH_SERVED_NO_TERMINAL
                            else CloudLiveOutcome.BATCH_SERVED_LIVE_FAILED,
                        )
                    }
                }
                attempt.finalWait = timeout
                handler.postDelayed(timeout, CLOUD_LIVE_FINAL_WAIT_MS)
            }
        }
    }

    /** Main-thread arbitration point: preserved PCM is owned by exactly one of live success or the
     * unchanged batch pipeline. A terminal event alone cannot claim it until reader handoff. */
    private fun resolveCloudLiveAttempt(attempt: CloudLiveAttempt) {
        val result = attempt.recordingResult ?: return
        val terminal = attempt.terminal ?: return
        if (attempt.claimed || cloudLiveAttempt !== attempt || sessionLease !== attempt.lease) return
        when (terminal) {
            is CloudLiveTerminal.Success -> {
                val combinedText = stitchLiveEditSegments(preservedLivePrefix, terminal.text, preservedLiveSuffix)
                val hasPreservedText = preservedLivePrefix.isNotBlank() || preservedLiveSuffix.isNotBlank()
                // #306: a live final that is just the vocabulary list is not a transcript --
                // take the batch fallback, which re-checks the audio and its own output.
                if (combinedText.isBlank() ||
                    (!hasPreservedText && (result.pcmFile == null || isBelowMinimumDuration(result.pcmFile.length(), SAMPLE_RATE))) ||
                    VocabularyEchoGuard.isEcho(combinedText, vocabularyTerms())) {
                    startCloudLiveBatchFallback(attempt, CloudLiveOutcome.BATCH_SERVED_UNUSABLE_FINAL)
                    return
                }
                attempt.claimed = true
                attempt.liveStreamEnded = true
                attempt.finalWait?.let(handler::removeCallbacks)
                attempt.finalWait = null
                attempt.sessionCutoff?.let(handler::removeCallbacks)
                attempt.sessionCutoff = null
                attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
                attempt.sessionCutoffWarning = null
                cloudLiveAttempt = null
                runCatching { attempt.session?.close() }
                result.pcmFile?.delete()
                result.compressedFile?.delete()
                logCloudLiveAttempt(attempt, CloudLiveOutcome.LIVE_DELIVERED)
                thread { handleLiveTranscriptionResult(combinedText, attempt.token, attempt.lease, attempt.config) }
            }
            is CloudLiveTerminal.Failure -> startCloudLiveBatchFallback(attempt, CloudLiveOutcome.BATCH_SERVED_LIVE_FAILED)
        }
    }

    /**
     * Writes this attempt's timing + outcome to the existing per-dictation [BenchmarkLogger] line
     * (#233 Phase 1 item 10).
     *
     * The reason this exists at all: the live->batch fallback is lossless, so on a real device a
     * live failure and a live success look identical from the outside -- the same text is
     * delivered the same way either way. Without a durable record, nobody can tell whether live
     * ever ran, which makes the device acceptance gate unfalsifiable.
     *
     * Correlated by [correlationIdFor] on the attempt's own token, i.e. the exact id the
     * transcription/cleanup/pipeline lines for this same dictation already use -- no second id
     * scheme. Emitted as its own JSONL line (not folded into another call site's line) because
     * live resolution happens strictly before the batch/cleanup lines are written and a line is
     * self-contained by design; a reader groups on correlationId, which is what that key is for.
     *
     * Length-only, like the rest of this log: durations, enum names and booleans, never the
     * interim or final text. Failure-isolated -- [BenchmarkLogger.log] already wraps its I/O in
     * runCatching on a daemon executor, and the extra runCatching here means even a malformed
     * derivation can't take the delivery path down with it.
     */
    private fun logCloudLiveAttempt(attempt: CloudLiveAttempt, outcome: CloudLiveOutcome) {
        runCatching {
            BenchmarkLogger.log(
                context = context,
                correlationId = correlationIdFor(attempt.token),
                cloudLive = cloudLiveBenchmarkStage(outcome, attempt.terminal, attempt.lastTiming),
            )
        }.onFailure { Log.w(TAG, "Couldn't record cloud-live benchmark timing", it) }
    }

    private fun startCloudLiveBatchFallback(attempt: CloudLiveAttempt, outcome: CloudLiveOutcome) {
        val result = attempt.recordingResult ?: return
        if (attempt.claimed || cloudLiveAttempt !== attempt || sessionLease !== attempt.lease) return
        attempt.claimed = true
        attempt.liveStreamEnded = true
        val capturedLiveText = stitchLiveEditSegments(
            preservedLivePrefix,
            attempt.latestLiveText.orEmpty(),
            preservedLiveSuffix,
        ).takeIf { it.isNotBlank() }
        if (capturedLiveText != null) inFlightLiveText = capturedLiveText
        attempt.finalWait?.let(handler::removeCallbacks)
        attempt.finalWait = null
        attempt.sessionCutoff?.let(handler::removeCallbacks)
        attempt.sessionCutoff = null
        attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
        attempt.sessionCutoffWarning = null
        cloudLiveAttempt = null
        runCatching { attempt.session?.close() }
        val failure = attempt.terminal as? CloudLiveTerminal.Failure
        if (failure != null && !attempt.disconnectAlertEmitted) {
            DiagnosticErrorLog.record(
                context = context,
                stage = "stt_live",
                provider = "GEMINI_LIVE",
                model = attempt.config.modelId,
                httpCode = failure.errorCode,
                detail = "${failure.reason.name}: ${failure.message}",
            )
        }
        val usableLiveText = capturedLiveText?.takeIf { !VocabularyEchoGuard.isEcho(it, vocabularyTerms()) }
        if (attempt.config.recoveryMode == LiveRecoveryMode.CONTINUE_LIVE_SESSION) {
            // CONTINUE_LIVE_SESSION strictly disables parallel Batch STT fallback.
            result.pcmFile?.delete()
            result.compressedFile?.delete()
            if (listener.supportsInteractiveLiveReconciliation()) {
                cancelWatchdog()
                guard.cancel()
                activeToken = 0
                postRecordingDeadlineAtElapsedMs = 0L
                stateMachine.reset()
                val elapsedSec = ((nowMs() - attempt.startedAtMs).coerceAtLeast(0L) / 1000L).toInt()
                val event = LiveDisconnectEvent(
                    reason = failure?.reason?.name?.lowercase() ?: "final_timeout",
                    elapsedSec = elapsedSec,
                    continuingLocalRecording = false,
                    errorCode = failure?.errorCode,
                )
                val accumulated = usableLiveText.orEmpty()
                preservedLivePrefix = ""
                preservedLiveSuffix = ""
                pendingLiveContinue = PendingLiveContinue(
                    lease = attempt.lease,
                    config = attempt.config,
                    accumulatedLiveText = accumulated,
                    startedAtMs = attempt.startedAtMs,
                    disconnectEvent = event,
                )
                runCatching { listener.onCloudLivePausedForContinue(accumulated, event) }
            } else if (usableLiveText != null) {
                logCloudLiveAttempt(attempt, CloudLiveOutcome.LIVE_DELIVERED)
                thread { handleLiveTranscriptionResult(usableLiveText, attempt.token, attempt.lease, attempt.config) }
            } else {
                reset("Live transcription failed", attempt.token, attempt.lease)
            }
            return
        }
        when (attempt.config.disconnectPolicy) {
            LiveDisconnectPolicy.KEEP_LIVE_ONLY -> {
                if (usableLiveText != null) {
                    result.pcmFile?.delete()
                    result.compressedFile?.delete()
                    logCloudLiveAttempt(attempt, CloudLiveOutcome.LIVE_DELIVERED)
                    thread { handleLiveTranscriptionResult(usableLiveText, attempt.token, attempt.lease, attempt.config) }
                    return
                }
            }
            LiveDisconnectPolicy.ASK_ME -> {
                if (usableLiveText != null && listener.supportsInteractiveLiveReconciliation()) {
                    val rec = PendingLiveReconciliation(
                        token = attempt.token,
                        lease = attempt.lease,
                        liveText = usableLiveText,
                    )
                    pendingReconciliation = rec
                    armReconciliationTimeout(rec)
                    listener.onLiveReconciliationReady(usableLiveText, batchPending = true)
                }
            }
            LiveDisconnectPolicy.AUTO_REPLACE_WITH_BATCH -> Unit
        }
        logCloudLiveAttempt(attempt, outcome)
        onCloudLiveBatchFallback()
        thread { continueTranscription(result, attempt.token, attempt.lease) }
    }

    private fun cancelCloudLiveAttempt(attempt: CloudLiveAttempt? = cloudLiveAttempt) {
        if (attempt == null) return
        if (cloudLiveAttempt === attempt) cloudLiveAttempt = null
        attempt.claimed = true
        attempt.liveStreamEnded = true
        combinedLiveText(attempt)?.let { inFlightLiveText = it }
        attempt.finalWait?.let(handler::removeCallbacks)
        attempt.finalWait = null
        attempt.sessionCutoff?.let(handler::removeCallbacks)
        attempt.sessionCutoff = null
        attempt.sessionCutoffWarning?.let(handler::removeCallbacks)
        attempt.sessionCutoffWarning = null
        attempt.session?.let { session -> runCatching { session.cancel(); session.close() } }
    }

    /**
     * Cancels the live attempt belonging to [lease] from a path that abandons its recording
     * without reaching [resetToIdle] -- the reader thread's `discarded` handoff, and the
     * main-thread late/max-duration resolutions that discard.
     *
     * Lease-compared (never the bare field) so a stalled old reader's late handoff can't tear down
     * the attempt of the *new* dictation the user has already started -- the same identity guard
     * `recordingEngine === engine` uses. Hops to main because [cancelCloudLiveAttempt] touches
     * handler callbacks and the field the main-looper arbitration owns; already-on-main callers
     * just see a queued no-op after the field is cleared.
     */
    private fun cancelCloudLiveAttemptForLeaseOnMain(lease: DictationSessionLease) {
        handler.post { cloudLiveAttempt?.takeIf { it.lease === lease }?.let(::cancelCloudLiveAttempt) }
    }

    private fun continueTranscription(
        result: RecordingEngine.Result,
        token: Int,
        lease: DictationSessionLease,
    ) {
        val file = result.pcmFile
        if (file == null) { reset("No audio captured", token, lease); return }
        if (result.errorMessage != null) Log.e(TAG, "Recording ended with error: ${result.errorMessage}")

        // M3a (#192): a recording under the minimum duration floor (~300ms of PCM) cannot contain
        // usable speech -- discard it with the existing "No speech detected" UX *before* paying
        // for a full local decode or cloud upload that would only ever produce a blank transcript.
        if (isBelowMinimumDuration(file.length(), SAMPLE_RATE)) {
            Log.i(TAG, "Recording below ${MIN_RECORDING_DURATION_MS}ms floor (${file.length()} bytes); discarding")
            file.delete()
            result.compressedFile?.delete()
            reset(NO_SPEECH_MESSAGE, token, lease)
            return
        }

        val useLocal = prefs().getBoolean("use_local", true)
        val allowCloudFallback = DictationModeToggle.allowCloudFallback(context)
        // #109: the compressed .m4a (when the toggle was on and AacEncoderSession's encode
        // succeeded) only ever matters to a cloud upload -- the local transcriber reads raw PCM
        // samples directly, never a file upload, so it's discarded (never uploaded) on that path.
        val compressedFile = result.compressedFile

        // #280: wait for an in-progress (or needed) load of an installed model before deciding
        // the local model is unavailable. Safe to block: continueTranscription always runs on
        // a background thread.
        val localReady = useLocal && awaitLocalTranscriber()

        when {
            localReady -> {
                compressedFile?.delete()
                transcribeLocal(file, token, lease)
            }
            // #98 UX follow-up: previously this fell straight through to transcribeApi() whenever
            // the local model wasn't loaded yet, regardless of *why* -- including the real-world
            // case of a fresh install where onboarding's model download is still in progress.
            // Since a local-mode user typically never entered a cloud API key, that produced a
            // confusing "Set API key in Ramblr app" error with no connection to the actual cause,
            // making the whole dictation feature look silently broken during exactly the moment
            // (onboarding's "Try it out" step) a new user is forming their first impression.
            // Give an honest, specific message instead of misrouting to a path that was never
            // configured -- unless #100's "fall back to cloud if on-device fails" toggle is on,
            // in which case a not-yet-downloaded local model is exactly the case that toggle
            // exists for.
            useLocal && allowCloudFallback -> {
                runCatching {
                    AppNotificationStore.record(
                        context = context,
                        category = AppNotificationCategory.FALLBACK,
                        title = "Fell back to cloud transcription",
                        body = "On-device speech model was unavailable; switched to your cloud provider chain.",
                    )
                }
                transcribeApi(file, token, compressedFile, lease)
            }
            useLocal -> {
                compressedFile?.delete()
                file.delete()
                reset(localUnavailableMessage(), token, lease)
            }
            else -> transcribeApi(file, token, compressedFile, lease)
        }
    }

    /**
     * Returns true once the batch transcriber is loaded, loading it first if a model is
     * installed but the slot is empty (trimmed, failed earlier, or a load is still running --
     * in which case this blocks on [localModelLoadLock] until that load finishes). Never call
     * from the main thread: a cold load of a 0.6B model takes seconds.
     */
    private fun awaitLocalTranscriber(): Boolean {
        if (transcriberSlot.get() != null) return true
        synchronized(localModelLoadLock) {
            if (transcriberSlot.get() != null) return true
            if (LocalTranscriber.availableModels(context).isEmpty()) return false
            initLocalModelLocked()
        }
        return transcriberSlot.get() != null
    }

    /** #280: user-facing reason the local model can't run, instead of always blaming a download. */
    private fun localUnavailableMessage(): String = LocalModelUnavailability.message(
        installed = LocalTranscriber.availableModels(context).isNotEmpty(),
        downloadInFlight = MODEL_CATALOG.any { transcriptionDownloadInFlight(it) },
    )

    private fun transcriptionDownloadInFlight(model: Model): Boolean = try {
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(ModelDownloadWorker.workName(model.archive))
            .get()
            .any { !it.state.isFinished }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read model download state for ${model.archive}", e)
        false
    }

    /**
     * Current WorkManager state of [model]'s download, or null when no work has ever been
     * enqueued for it (#139).
     *
     * Queried synchronously because [transcribeLocal] already runs on its own background thread
     * -- never call this from the main thread. Any failure resolves to null, which makes
     * [VadModelProvisioning.shouldFetch] fall through to enqueueing; `ExistingWorkPolicy.KEEP`
     * then collapses the duplicate, so the safe direction is preserved.
     */
    private fun vadDownloadStateFor(model: Model): WorkInfo.State? = try {
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(ModelDownloadWorker.workName(model.archive))
            .get()
            .firstOrNull { !it.state.isFinished }
            ?.state
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read VAD download state; treating as not in flight", e)
        null
    }

    /**
     * Decodes the recording one VAD-detected speech segment at a time when the Silero VAD model
     * is available (#132), falling back to the original whole-file decode when it isn't.
     *
     * The segmented path is what keeps peak memory bounded by utterance length: the old path read
     * the take into one FloatArray and handed all of it to a single `OfflineStream`, which drove
     * ~2GB RSS on a 5:52 dictation and got the process OOM-killed before any text or error could
     * reach the user. Contrary to this method's previous doc comment, that FloatArray was never
     * the dominant allocation (~22MB for a 6-minute take) -- the single-shot native decode was.
     *
     * The fallback is deliberate rather than a hard failure: the VAD model is an optional ~1-2MB
     * download today (see [SILERO_VAD_MODEL]), so a user who has never enabled silence auto-stop
     * would otherwise lose local transcription entirely. Short takes are unaffected either way.
     * Since #139 this path also provisions that model itself, so the fallback is a transient
     * state for local-transcription users rather than a permanent one.
     *
     * PCM lifetime (M5 audit, 2026-08-26): [file] is deleted here on success (the transcript
     * exists, nothing downstream needs audio) and on failure of the *direct* pure-local path
     * ([onChainFailure] null -- nothing could retry, so keeping it would only leak cache). When
     * the provider-chain walk calls this as a candidate it passes [onChainFailure], taking the
     * failure-path PCM lifetime for itself: the file is kept alive so the next candidate can
     * still transcribe it, and [transcribeApi]'s `advanceOrGiveUp` deletes it once the chain is
     * exhausted -- the [TranscriptionChain.shouldDeletePcm] contract.
     */
    private sealed class BoundedLocalDecode {
        data class Text(val value: String) : BoundedLocalDecode()
        object Unloaded : BoundedLocalDecode()
    }

    private fun transcribeLocal(
        file: File,
        token: Int,
        lease: DictationSessionLease,
        budgetMs: Long = localSttBudgetMs,
        onChainFailure: ((String) -> Unit)? = null,
    ) {
        thread {
            // Benchmark-log timing starts before the read/decode too, so a failure there (rare,
            // but possible on a corrupt/truncated PCM file) still gets an honest latency instead
            // of one measured from a t0 that never ran (GH #100 benchmark logger).
            val benchmarkStartMs = System.currentTimeMillis()
            val deadlineAtMs = nowMs() + budgetMs
            try {
                val vad: VadHandle? = if (transcriberHooks.openVad != null) {
                    transcriberHooks.openVad.invoke(context)
                } else {
                    val vadModelFile = ModelDownloader.vadModelFile(context, SILERO_VAD_MODEL)
                    // #139: provision the VAD model for local transcription itself, rather than
                    // leaving it to the unrelated silence-auto-stop toggle (#108). Without this the
                    // segmented decode below is unreachable for anyone who never enabled that
                    // feature, silently pinning them to the unsegmented path #132 was filed to fix.
                    // Asynchronous by design: this take still falls back below, and a later one gets
                    // segmented decode once the ~644KB download lands.
                    if (VadModelProvisioning.shouldFetch(
                            modelInstalled = vadModelFile != null,
                            downloadInFlight = ModelDownloadWorker.isInFlight(
                                vadDownloadStateFor(SILERO_VAD_MODEL)
                            ),
                        )
                    ) {
                        Log.i(TAG, "VAD model missing — enqueueing download for segmented decode (#139)")
                        ModelDownloadWorker.enqueue(context, SILERO_VAD_MODEL)
                    }
                    vadModelFile?.let { SherpaVadHandle.create(it) }
                }

                // Lock safety: acquire transcriberSlot.use INSIDE the bounded executor call so if
                // a native decode hangs past deadlineAtMs, the abandoned executor thread continues
                // holding the read lock and recognizer.release() cannot use-after-free native memory.
                val decodeBounded: (FloatArray, Int, Long?) -> String = { samples, rate, remainingMs ->
                    val remaining = remainingMs ?: (deadlineAtMs - nowMs())
                    val outcome = LocalTranscriber.decodeWithDeadline(remaining) {
                        transcriberSlot.use { transcriber ->
                            BoundedLocalDecode.Text(transcriberHooks.decodeLocal(transcriber, samples, rate))
                        } ?: BoundedLocalDecode.Unloaded
                    }
                    when (outcome) {
                        BoundedLocalDecode.Unloaded -> throw IllegalStateException("Local model was unloaded during transcription")
                        is BoundedLocalDecode.Text -> outcome.value
                    }
                }

                val t0 = System.currentTimeMillis()
                val durationSeconds = (file.length() / 2 / SAMPLE_RATE).toInt()
                val text = try {
                    if (vad != null) {
                        LocalTranscriber.transcribeFileSegmented(
                            file = file,
                            vad = vad,
                            sampleRate = SAMPLE_RATE,
                            deadlineAtMs = deadlineAtMs,
                            nowMs = nowMs,
                            isCancelled = { !guard.isCurrent(token) },
                            decodeSegment = decodeBounded,
                        )
                    } else {
                        Log.i(TAG, "VAD model unavailable — decoding unsegmented in 25s chunks (#132)")
                        LocalTranscriber.transcribeFileUnsegmentedChunked(
                            file = file,
                            sampleRate = SAMPLE_RATE,
                            deadlineAtMs = deadlineAtMs,
                            nowMs = nowMs,
                            isCancelled = { !guard.isCurrent(token) },
                            decodeChunk = decodeBounded,
                        )
                    }
                } finally {
                    (vad as? AutoCloseable)?.close()
                }
                // Success: the transcript exists, so no candidate (chain or otherwise) needs the
                // audio anymore -- mirrors the delete-on-success the cloud candidates do (M5).
                file.delete()
                val ms = System.currentTimeMillis() - t0
                Log.i(TAG, "Local transcription: ${ms}ms, ${durationSeconds}s audio")
                BenchmarkLogger.log(
                    context = context,
                    correlationId = correlationIdFor(token),
                    transcription = BenchmarkStage(
                        provider = ProviderKind.LOCAL.name,
                        model = localTranscriptionModelId(),
                        latencyMs = System.currentTimeMillis() - benchmarkStartMs,
                        success = true,
                    ),
                    rawTextLength = text.length,
                )
                if (listener.allowsTranscriptRetention()) QualityLogger.log(
                    context = context,
                    correlationId = correlationIdFor(token),
                    transcription = QualityStage(
                        provider = ProviderKind.LOCAL.name,
                        model = localTranscriptionModelId(),
                    ),
                    rawText = text,
                )

                handleTranscriptionResult(text, token, lease)
            } catch (_: LocalTranscriptionCancelledException) {
                file.delete()
            } catch (e: Exception) {
                Log.e(TAG, "Local transcription failed", e)
                DiagnosticErrorLog.record(
                    context = context,
                    stage = "stt",
                    provider = ProviderKind.LOCAL.name,
                    model = localTranscriptionModelId(),
                    detail = e.toString(),
                )
                BenchmarkLogger.log(
                    context = context,
                    correlationId = correlationIdFor(token),
                    transcription = BenchmarkStage(
                        provider = ProviderKind.LOCAL.name,
                        model = localTranscriptionModelId(),
                        latencyMs = System.currentTimeMillis() - benchmarkStartMs,
                        success = false,
                        // #138: this catch already had the reason and sent it only to logcat,
                        // which rotates within hours while this file is the durable artifact.
                        error = sanitizeError(e.toString()),
                    ),
                )
                if (listener.allowsTranscriptRetention()) QualityLogger.log(
                    context = context,
                    correlationId = correlationIdFor(token),
                    transcription = QualityStage(
                        provider = ProviderKind.LOCAL.name,
                        model = localTranscriptionModelId(),
                    ),
                )
                if (onChainFailure != null) {
                    // Chain-candidate path (M5): the PCM is deliberately NOT deleted -- the walk
                    // owns its lifetime now (see kdoc above), so the next candidate can still
                    // upload it. advanceOrGiveUp hops to main, re-checks the guard, and either
                    // advances or deletes the audio and surfaces this error at chain exhaustion.
                    onChainFailure(
                        if (e is LocalTranscriptionTimeoutException) {
                            e.message ?: "Local transcription timed out"
                        } else {
                            "Local error: ${e.message}"
                        }
                    )
                } else {
                    // Direct pure-local path (continueTranscription): no chain walk owns the PCM
                    // and nothing can retry without one, so delete it here and report honestly.
                    // Cloud fallback for this path is only wired at the "model not loaded yet"
                    // branch in continueTranscription -- a post-load failure this late is rare
                    // and re-recording is cheap.
                    file.delete()
                    handler.post {
                        if (!guard.isCurrent(token)) return@post // cancelled or watchdog already reset the UI
                        if (recoverReconciliationWithLiveText(token, lease)) {
                            toast("Batch failed \u2014 kept live text")
                            return@post
                        }
                        if (e is LocalTranscriptionTimeoutException) {
                            toast(e.message ?: "Local transcription timed out")
                            reportFailure(BackgroundFailure.TIMED_OUT)
                        } else {
                            toast("Local error: ${e.message}")
                            reportFailure(BackgroundFailure.FAILED)
                        }
                        resetToIdle(lease)
                    }
                }
            }
        }
    }

    /** The on-device transcription model currently selected via [TranscriptionActivity] (a
     *  separate model-picker system from [ProviderChainEntry.transcriptionModel] -- see that
     *  field's kdoc). Read straight from the same "model_name" preference key
     *  [ModelDownloader]/[TranscriptionActivity] use, so benchmark-log entries reflect the real
     *  active local model rather than guessing at a chain entry that doesn't apply to LOCAL. */
    private fun localTranscriptionModelId(): String = prefs().getString("model_name", "") ?: ""

    /** The user's personal vocabulary terms (#26/#114), read from the same "custom_vocabulary_terms"
     *  prefs key [BehaviorActivity] writes -- shared by both the cleanup-stage prompt interpolation
     *  below and the transcription-stage prompt biasing (OpenAI/Gemini) in [transcribeApi]. */
    private fun vocabularyTerms(): List<String> =
        VocabularyTerms.parse(prefs().getString("custom_vocabulary_terms", VocabularyTerms.DEFAULT_SERIALIZED))

    /**
     * The last step before [RuntimeListener.deliverText] on every code path in
     * [handleTranscriptionResult] (#248): applies Snippets to whatever text is about to be
     * delivered. Runs after cleanup and after [VocabularyPostCorrector] (which already executed
     * inside [PostProcessor.processProviderChain]'s LOCAL step before this text reached here),
     * so a configured expansion is guaranteed verbatim against whatever the cleanup waterfall
     * actually produced -- see [SnippetExpander]'s kdoc for the explicit, tested limitation this
     * implies when cleanup rewrites a trigger phrase beyond case/punctuation.
     *
     * Before expansion, [ShortUtterancePunctuation] drops the trailing period of a <=3-word
     * transcript. It runs on the transcript only, never on a snippet's expansion: expanded text
     * is the user's own authored content (an email address, a sign-off ending in a period) and
     * must arrive verbatim. A snippet trigger still matches, since [SnippetExpander] already
     * ignores trailing punctuation. History records the delivered (post-strip) text.
     *
     * Deliberately NOT applied to `rawText` (the raw-transcript "tap to undo cleanup" side
     * channel) or to the no-speech/junk-gate early returns before this point -- those already
     * skip this call entirely by construction. Every dictation host funnels through this single
     * runtime method, so this one call site is the entire production integration; no per-host
     * duplication is possible.
     */
    private fun resolveSpokenEmojisIfEnabled(text: String): String =
        PostProcessor.prepareCleanupInput(text, CleanupModifiersPrefs.isSpokenEmojiCommandsEnabled(context))

    internal fun finalizeForDelivery(text: String): String =
        SnippetRuntimeSupport.expand(
            context,
            ShortUtterancePunctuation.stripTrailingPeriod(resolveSpokenEmojisIfEnabled(text)),
        )

    private fun emitStageStatus(token: Int, statusText: String) {
        handler.post {
            if (!guard.isCurrent(token)) return@post
            runCatching { backgroundWork.updateStatus(statusText) }
            runCatching { listener.onStageStatus(statusText) }
        }
    }

    private fun transcribeApi(
        file: File,
        token: Int,
        compressedFile: File? = null,
        lease: DictationSessionLease,
    ) {
        val chain = ProviderChainStore.load(context)
        val allowLocalFallback = DictationModeToggle.allowLocalFallback(context)
        val candidates = ProviderChainRuntime.transcriptionCandidates(
            chain = chain,
            allowLocalFallback = allowLocalFallback,
            localModelAvailable = LocalTranscriber.availableModels(context).isNotEmpty(),
        )
        if (candidates.isEmpty()) {
            file.delete()
            compressedFile?.delete()
            reset("No transcription provider configured", token, lease)
            return
        }

        // Keep transcription cloud-first and provider-neutral: walk configured cloud STT
        // candidates (with usable credentials and audio-capable models) before falling back sequentially to LOCAL.
        val usableCloudCandidates = candidates.filter { entry ->
            entry.transcriptionModel != ProviderChainEntry.SKIP_MODEL_ID &&
                (entry.kind == ProviderKind.OPENAI ||
                    (entry.kind == ProviderKind.GEMINI && GeminiTranscriberClient.supportsAudioTranscription(entry.transcriptionModel))) &&
                TranscriptionChain.precheck(
                    entry.kind,
                    hasCredential = resolveSttCredential(entry).isNotBlank(),
                    localModelLoaded = false,
                ) == TranscriptionChain.Precheck.CALL
        }
        val localCandidate = candidates.firstOrNull { it.kind == ProviderKind.LOCAL }
        if (usableCloudCandidates.isEmpty() && localCandidate == null) {
            file.delete()
            compressedFile?.delete()
            reset("Set API key in Rhema Cadence app", token, lease)
            return
        }

        val budgetedCloudCandidates = mutableListOf<ProviderChainEntry>()
        val rawAttemptCaps = mutableListOf<Int>()
        val slotAccountKeys = mutableListOf<String?>()
        var remainingBudget = AttemptBudgetCalculator.MAX_CLOUD_ATTEMPTS_PER_LANE
        for (entry in usableCloudCandidates) {
            if (remainingBudget <= 0) break
            val cap = entry.sttAttempts.coerceIn(
                AttemptBudgetCalculator.MIN_SLOT_ATTEMPTS,
                remainingBudget,
            )
            budgetedCloudCandidates += entry
            rawAttemptCaps += cap
            slotAccountKeys += sttAccountKeyFor(entry)
            remainingBudget -= cap
        }
        val useExplicitBudget = budgetedCloudCandidates.size >= AttemptBudgetCalculator.MAX_CLOUD_ATTEMPTS_PER_LANE ||
            budgetedCloudCandidates.any {
                it.sttAttempts > AttemptBudgetCalculator.MIN_SLOT_ATTEMPTS || !it.vaultKeyId.isNullOrBlank()
            }
        val slotAttemptCaps = if (useExplicitBudget) rawAttemptCaps else null

        inFlightCall.beginWork()
        val cancelsAtStart = inFlightCall.cancelCount

        // M5: which compressed .m4a copy (if any) the walk still holds. A LOCAL candidate never
        // uploads, so its branch deletes the compressed copy and nulls this.
        var remainingCompressedFile: File? = compressedFile
        var lastFailedProvider: ProviderKind? = null
        var anyCloudAttempted = false
        val audioDurationMs = file.length() / 32L
        val walk = TranscriptionChain.Walk(
            cloudCandidates = budgetedCloudCandidates,
            localCandidate = localCandidate,
            startedAtMs = nowMs(),
            isCompressedUpload = remainingCompressedFile != null,
            audioDurationMs = audioDurationMs,
            backoffMs = transcriptionRetryBackoffMs,
            localBudgetMs = localSttBudgetMs,
            slotAttemptCaps = slotAttemptCaps,
            slotAccountKeys = slotAccountKeys,
        )

        fun isStaleOrCancelled(): Boolean =
            !guard.isCurrent(token) || inFlightCall.isCancelled || inFlightCall.cancelCount != cancelsAtStart

        fun cleanupAudio() {
            file.delete()
            remainingCompressedFile?.delete()
            remainingCompressedFile = null
        }

        fun dispatchNext() {
            if (isStaleOrCancelled()) {
                cleanupAudio()
                return
            }
            when (val step = walk.nextStep(nowMs())) {
                is TranscriptionChain.Step.RunCloud -> {
                    val prevFailed = lastFailedProvider
                    if (prevFailed != null) {
                        val status = if (prevFailed == step.entry.kind) {
                            "${providerDisplayName(step.entry.kind)} busy — retrying…"
                        } else {
                            "${providerDisplayName(prevFailed)} failed — trying ${providerDisplayName(step.entry.kind)}…"
                        }
                        emitStageStatus(token, status)
                    }
                    anyCloudAttempted = true
                    val runAttempt = {
                        dispatchCloudStep(
                            step = step,
                            file = file,
                            compressedFile = remainingCompressedFile,
                            token = token,
                            walk = walk,
                            cancelsAtStart = cancelsAtStart,
                            onSuccessOrNoSpeech = { transcript ->
                                cleanupAudio()
                                handleTranscriptionResult(transcript, token, lease)
                            },
                            onCancelled = { cleanupAudio() },
                            onFailure = { errorKind, errorMsg, httpCode, retryAfterMs ->
                                lastFailedProvider = step.entry.kind
                                walk.recordCloudFailure(errorKind, errorMsg, httpCode, retryAfterMs)
                                dispatchNext()
                            },
                        )
                    }
                    if (step.backoffMs > 0L) {
                        transcriptionRetryScheduler.schedule(runAttempt, step.backoffMs, TimeUnit.MILLISECONDS)
                    } else {
                        thread { runAttempt() }
                    }
                }
                is TranscriptionChain.Step.RunLocal -> {
                    if (anyCloudAttempted) {
                        emitStageStatus(token, "Cloud unavailable — trying on-device…")
                        runCatching {
                            AppNotificationStore.record(
                                context = context,
                                category = AppNotificationCategory.FALLBACK,
                                title = "Fell back to on-device transcription",
                                body = "Cloud transcription failed; switched to your on-device speech model.",
                            )
                        }
                    }
                    thread {
                        if (isStaleOrCancelled()) {
                            cleanupAudio()
                            return@thread
                        }
                        val localLoaded = awaitLocalTranscriber()
                        if (TranscriptionChain.precheck(ProviderKind.LOCAL, hasCredential = false, localModelLoaded = localLoaded) == TranscriptionChain.Precheck.SKIP) {
                            walk.recordLocalFailure(localUnavailableMessage())
                            dispatchNext()
                            return@thread
                        }
                        Log.i(TAG, "Transcription via ProviderChain provider=${step.entry.kind}")
                        remainingCompressedFile?.delete()
                        remainingCompressedFile = null
                        transcribeLocal(file, token, lease, budgetMs = step.budgetMs, onChainFailure = { error ->
                            lastFailedProvider = ProviderKind.LOCAL
                            walk.recordLocalFailure(error)
                            dispatchNext()
                        })
                    }
                }
                is TranscriptionChain.Step.Exhausted -> {
                    cleanupAudio()
                    reset("Error: ${step.lastError ?: "transcription failed"}", token, lease)
                }
            }
        }

        dispatchNext()
    }

    private fun dispatchCloudStep(
        step: TranscriptionChain.Step.RunCloud,
        file: File,
        compressedFile: File?,
        token: Int,
        walk: TranscriptionChain.Walk,
        cancelsAtStart: Int,
        onSuccessOrNoSpeech: (String?) -> Unit,
        onCancelled: () -> Unit,
        onFailure: (CloudErrorKind, String?, Int?, Long?) -> Unit,
    ) {
        fun isCancelledOrStale(): Boolean =
            !guard.isCurrent(token) || inFlightCall.isCancelled || inFlightCall.cancelCount != cancelsAtStart

        if (isCancelledOrStale()) {
            onCancelled()
            return
        }
        val pcmBytes = file.length()
        val compressedBytes = compressedFile?.length() ?: 0L
        val timeoutMs = TranscriptionChain.cloudAttemptTimeoutMs(
            deadlineAtMs = walk.cloudDeadlineAtMs,
            nowMs = nowMs(),
            isCompressedUpload = compressedFile != null,
            audioDurationMs = pcmBytes / 32L,
        )
        if (timeoutMs == null) {
            onFailure(CloudErrorKind.TEMPORARY_BUSY, "Cloud transcription exceeded time budget", null, null)
            return
        }

        val entry = step.entry
        val apiKey = resolveSttCredential(entry)
        when (entry.kind) {
            ProviderKind.OPENAI -> {
                Log.i(TAG, "Cloud transcription via ProviderChain provider=${entry.kind} (attempt ${step.attemptNumber}, revisit=${step.isRevisit})")
                val model = entry.transcriptionModel?.ifBlank { null } ?: TranscriberClient.DEFAULT_MODEL
                val transcribeStartMs = System.currentTimeMillis()
                TranscriberClient.transcribe(
                    file, apiKey, inFlightCall,
                    baseUrl = entry.baseUrlOverride ?: PostProcessor.DEFAULT_BASE_URL,
                    model = model,
                    vocabularyTerms = vocabularyTerms(),
                    compressedFile = compressedFile,
                    language = DictationLanguage.languageOrNull(context),
                    callTimeoutMs = timeoutMs,
                ) { result ->
                    val roundTripMs = System.currentTimeMillis() - transcribeStartMs
                    Log.i(TAG, "OpenAI transcription HTTP round-trip took ${roundTripMs}ms")
                    val success = result.text != null && result.text.isNotBlank()
                    BenchmarkLogger.log(
                        context = context,
                        correlationId = correlationIdFor(token),
                        transcription = BenchmarkStage(
                            provider = entry.kind.name,
                            model = model,
                            latencyMs = roundTripMs,
                            success = success,
                            compressedUpload = compressedFile != null,
                            error = sanitizeError(result.error),
                        ),
                        rawTextLength = result.text?.length,
                    )
                    if (listener.allowsTranscriptRetention()) QualityLogger.log(
                        context = context,
                        correlationId = correlationIdFor(token),
                        transcription = QualityStage(
                            provider = entry.kind.name,
                            model = model,
                        ),
                        rawText = result.text,
                    )
                    when {
                        isCancelledOrStale() -> onCancelled()
                        result.isCancelled -> {
                            val timeoutMsg = result.error?.takeIf { it.isNotBlank() } ?: "timeout"
                            DiagnosticErrorLog.record(
                                context = context,
                                stage = "stt",
                                provider = entry.kind.name,
                                model = model,
                                httpCode = result.httpCode,
                                detail = timeoutMsg,
                            )
                            onFailure(CloudErrorKind.TEMPORARY_BUSY, timeoutMsg, result.httpCode, result.retryAfterMs)
                        }
                        success -> onSuccessOrNoSpeech(result.text)
                        isNoSpeechTranscript(result.text, result.error) -> {
                            DiagnosticErrorLog.record(
                                context = context,
                                stage = "stt",
                                provider = entry.kind.name,
                                model = model,
                                httpCode = result.httpCode,
                                detail = "no speech (${result.dropReason ?: "empty_transcript"}, pcmBytes=$pcmBytes, compressedBytes=$compressedBytes)",
                            )
                            onSuccessOrNoSpeech(null)
                        }
                        else -> {
                            val err = result.error ?: "empty transcript"
                            DiagnosticErrorLog.record(
                                context = context,
                                stage = "stt",
                                provider = entry.kind.name,
                                model = model,
                                httpCode = result.httpCode,
                                detail = err,
                            )
                            onFailure(result.errorKind, err, result.httpCode, result.retryAfterMs)
                        }
                    }
                }
            }
            ProviderKind.GEMINI -> {
                val geminiModel = entry.transcriptionModel?.ifBlank { null } ?: GeminiTranscriberClient.DEFAULT_MODEL
                if (!GeminiTranscriberClient.supportsAudioTranscription(geminiModel)) {
                    Log.w(TAG, "Skipping text-only Gemini/Gemma model for audio transcription: $geminiModel")
                    DiagnosticErrorLog.record(
                        context = context,
                        stage = "stt",
                        provider = entry.kind.name,
                        model = geminiModel,
                        detail = "Model $geminiModel does not support audio transcription",
                    )
                    onFailure(CloudErrorKind.PERMANENT_OR_QUOTA, "Model $geminiModel does not support audio transcription", null, null)
                    return
                }
                if (!GeminiTranscriberClient.canInlineAudio(file, compressedFile)) {
                    if (GeminiTranscriberClient.isDedicatedTranscribeModel(geminiModel) && entry.baseUrlOverride.isNullOrBlank()) {
                        Log.i(TAG, "Cloud transcription via Gemini Interactions API provider=${entry.kind} model=$geminiModel (attempt ${step.attemptNumber})")
                        val tempWavFile: File?
                        val uploadFile: File
                        val uploadMime: String
                        if (compressedFile != null) {
                            tempWavFile = null
                            uploadFile = compressedFile
                            uploadMime = "audio/mp4"
                        } else {
                            tempWavFile = try {
                                File.createTempFile("ramblr_gem_int_", ".wav", context.cacheDir).also { wav ->
                                    wav.outputStream().buffered().use { out ->
                                        out.write(WavWriter.header(file.length(), SAMPLE_RATE, 1, 16))
                                        file.inputStream().buffered().use { input -> input.copyTo(out) }
                                    }
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed to prepare WAV for Gemini Interactions API", e)
                                DiagnosticErrorLog.record(
                                    context = context,
                                    stage = "stt",
                                    provider = entry.kind.name,
                                    model = geminiModel,
                                    detail = "Failed to prepare WAV for Gemini Interactions API: ${e.message}",
                                )
                                onFailure(CloudErrorKind.PERMANENT_OR_QUOTA, e.message ?: "Failed to prepare WAV", null, null)
                                return
                            }
                            uploadFile = tempWavFile
                            uploadMime = "audio/wav"
                        }
                        val geminiStartMs = System.currentTimeMillis()
                        val languageCodes = listOfNotNull(DictationLanguage.geminiLiveCode(DictationLanguage.languageOrNull(context)))
                        val cleanVocabulary = vocabularyTerms()
                            .filter { it.isNotBlank() }
                            .take(GeminiInteractionsTranscriberClient.MAX_CUSTOM_VOCABULARY)
                        try {
                            geminiInteractionsClient.transcribe(
                                audioFile = uploadFile,
                                mimeType = uploadMime,
                                apiKey = apiKey,
                                model = geminiModel,
                                customVocabulary = cleanVocabulary,
                                languageCodes = languageCodes,
                                cancelHolder = inFlightCall,
                                callTimeoutMs = timeoutMs,
                            ) { result ->
                                try {
                                    val success = result.text != null && result.text.isNotBlank()
                                    BenchmarkLogger.log(
                                        context = context,
                                        correlationId = correlationIdFor(token),
                                        transcription = BenchmarkStage(
                                            provider = entry.kind.name,
                                            model = geminiModel,
                                            latencyMs = System.currentTimeMillis() - geminiStartMs,
                                            success = success,
                                            compressedUpload = compressedFile != null,
                                            error = sanitizeError(result.error),
                                        ),
                                        rawTextLength = result.text?.length,
                                    )
                                    if (listener.allowsTranscriptRetention()) QualityLogger.log(
                                        context = context,
                                        correlationId = correlationIdFor(token),
                                        transcription = QualityStage(
                                            provider = entry.kind.name,
                                            model = geminiModel,
                                        ),
                                        rawText = result.text,
                                    )
                                    when {
                                        isCancelledOrStale() -> onCancelled()
                                        result.isCancelled -> {
                                            val timeoutMsg = result.error?.takeIf { it.isNotBlank() } ?: "timeout"
                                            DiagnosticErrorLog.record(
                                                context = context,
                                                stage = "stt",
                                                provider = entry.kind.name,
                                                model = geminiModel,
                                                httpCode = result.httpCode,
                                                detail = timeoutMsg,
                                            )
                                            onFailure(CloudErrorKind.TEMPORARY_BUSY, timeoutMsg, result.httpCode, null)
                                        }
                                        success -> onSuccessOrNoSpeech(result.text)
                                        isNoSpeechTranscript(result.text, result.error) -> {
                                            DiagnosticErrorLog.record(
                                                context = context,
                                                stage = "stt",
                                                provider = entry.kind.name,
                                                model = geminiModel,
                                                httpCode = result.httpCode,
                                                detail = "no speech (empty_transcript, pcmBytes=$pcmBytes, compressedBytes=$compressedBytes)",
                                            )
                                            onSuccessOrNoSpeech(null)
                                        }
                                        else -> {
                                            val err = result.error ?: "empty transcript"
                                            DiagnosticErrorLog.record(
                                                context = context,
                                                stage = "stt",
                                                provider = entry.kind.name,
                                                model = geminiModel,
                                                httpCode = result.httpCode,
                                                detail = err,
                                            )
                                            onFailure(result.errorKind, err, result.httpCode, null)
                                        }
                                    }
                                } finally {
                                    tempWavFile?.delete()
                                }
                            }
                        } catch (e: Throwable) {
                            tempWavFile?.delete()
                            throw e
                        }
                        return
                    }
                    Log.w(TAG, "Recording too large for Gemini inline audio (pcm=${file.length()}, compressed=${compressedFile?.length()}); trying next candidate")
                    DiagnosticErrorLog.record(
                        context = context,
                        stage = "stt",
                        provider = entry.kind.name,
                        model = geminiModel,
                        detail = "Recording too large for Gemini transcription",
                    )
                    onFailure(CloudErrorKind.PERMANENT_OR_QUOTA, "Recording too large for Gemini transcription", null, null)
                    return
                }
                Log.i(TAG, "Cloud transcription via ProviderChain provider=${entry.kind} (attempt ${step.attemptNumber}, revisit=${step.isRevisit})")
                val geminiEndpoint = entry.baseUrlOverride?.takeIf { it.isNotBlank() }
                    ?.let { GeminiCleanupProvider.endpointUrl(geminiModel, it) }
                    ?: GeminiCleanupProvider.endpointUrl(geminiModel)
                val geminiStartMs = System.currentTimeMillis()
                // Pass retryDelaysMs = emptyList() so retries are controlled centrally under the
                // shared 180 s cloud STT budget instead of double-retrying inside GeminiTranscriberClient.
                GeminiTranscriberClient.transcribe(
                    file, apiKey, geminiModel, inFlightCall,
                    vocabularyTerms = vocabularyTerms(),
                    compressedFile = compressedFile,
                    language = DictationLanguage.languageOrNull(context),
                    endpoint = geminiEndpoint,
                    retryDelaysMs = emptyList(),
                    callTimeoutMs = timeoutMs,
                ) { result ->
                    val success = result.text != null && result.text.isNotBlank()
                    BenchmarkLogger.log(
                        context = context,
                        correlationId = correlationIdFor(token),
                        transcription = BenchmarkStage(
                            provider = entry.kind.name,
                            model = geminiModel,
                            latencyMs = System.currentTimeMillis() - geminiStartMs,
                            success = success,
                            compressedUpload = compressedFile != null,
                            error = sanitizeError(result.error),
                        ),
                        rawTextLength = result.text?.length,
                    )
                    if (listener.allowsTranscriptRetention()) QualityLogger.log(
                        context = context,
                        correlationId = correlationIdFor(token),
                        transcription = QualityStage(
                            provider = entry.kind.name,
                            model = geminiModel,
                        ),
                        rawText = result.text,
                    )
                    when {
                        isCancelledOrStale() -> onCancelled()
                        result.isCancelled -> {
                            val timeoutMsg = result.error?.takeIf { it.isNotBlank() } ?: "timeout"
                            DiagnosticErrorLog.record(
                                context = context,
                                stage = "stt",
                                provider = entry.kind.name,
                                model = geminiModel,
                                httpCode = result.httpCode,
                                detail = timeoutMsg,
                            )
                            onFailure(CloudErrorKind.TEMPORARY_BUSY, timeoutMsg, result.httpCode, result.retryAfterMs)
                        }
                        success -> onSuccessOrNoSpeech(result.text)
                        isNoSpeechTranscript(result.text, result.error) -> {
                            DiagnosticErrorLog.record(
                                context = context,
                                stage = "stt",
                                provider = entry.kind.name,
                                model = geminiModel,
                                httpCode = result.httpCode,
                                detail = "no speech (${result.dropReason ?: "empty_transcript"}, pcmBytes=$pcmBytes, compressedBytes=$compressedBytes)",
                            )
                            onSuccessOrNoSpeech(null)
                        }
                        else -> {
                            val err = result.error ?: "empty transcript"
                            DiagnosticErrorLog.record(
                                context = context,
                                stage = "stt",
                                provider = entry.kind.name,
                                model = geminiModel,
                                httpCode = result.httpCode,
                                detail = err,
                            )
                            onFailure(result.errorKind, err, result.httpCode, result.retryAfterMs)
                        }
                    }
                }
            }
            else -> onFailure(CloudErrorKind.PERMANENT_OR_QUOTA, "Unsupported cloud transcription provider ${entry.kind}", null, null)
        }
    }

    /**
     * On constrained devices, discard batch ASR before entering a waterfall that can load the
     * ~1 GB local cleanup model. The F-Droid Redmi Note 8T review measured their simultaneous
     * residency as a 1.58 GB VmRSS peak; serializing them turns that component of the peak into
     * max(ASR, cleanup). [TranscriberSlot.replace] can wait on a read-locked transcription, so
     * this is always dispatched off main. The lifecycle remains live (no shutdown/invalidation),
     * preserving its generation-gated initialization behavior for the recording-start reload.
     */
    private fun releaseBatchTranscriberBeforeLocalCleanupIfNeeded(
        cleanupWaterfall: CleanupWaterfall,
        afterRelease: () -> Unit,
    ) {
        if (!LocalCleanupPrewarmDecision.shouldReleaseBatchTranscriberBeforeCleanup(
                tier = deviceMemoryTier,
                cleanupUsesLocalLlm = cleanupWaterfall.usesLocalLlm(),
            )
        ) {
            afterRelease()
            return
        }
        thread {
            transcriberSlot.replace(null)
            batchTranscriberReleasedForCleanup = true
            afterRelease()
        }
    }

    /** Dedicated Live transcription delivery path: respects Live Post-Cleanup ON/OFF independently of Batch Cleanup. */
    private fun handleLiveTranscriptionResult(
        text: String?,
        token: Int,
        lease: DictationSessionLease,
        config: LiveTranscriptionConfig,
    ) {
        if (text.isNullOrBlank()) {
            pipelineTiming.abandon()
            handler.post {
                if (!guard.isCurrent(token)) return@post
                toast(NO_SPEECH_MESSAGE)
                reportFailure(BackgroundFailure.NO_SPEECH)
                resetToIdle(lease)
            }
            return
        }
        inFlightLiveText = text
        if (listener.allowsTranscriptRetention()) {
            QualityLogger.log(
                context = context,
                correlationId = correlationIdFor(token),
                transcription = QualityStage("GEMINI_LIVE", config.modelId),
                rawText = text,
            )
        }

        val spokenEmojiEnabled = CleanupModifiersPrefs.isSpokenEmojiCommandsEnabled(context)
        val preparedText = PostProcessor.prepareCleanupInput(text, spokenEmojiEnabled)

        if (!config.postCleanupEnabled || isJunkTranscript(preparedText)) {
            handler.post {
                if (!guard.isCurrent(token)) return@post
                listener.deliverText(
                    finalizeForDelivery(preparedText),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000,
                )
                resetToIdle(lease)
            }
            return
        }

        val liveWaterfall = ProviderChainRuntime.livePostCleanupWaterfallFor(config)
        if (liveWaterfall.steps.isEmpty()) {
            Log.i(TAG, "Live post-cleanup enabled with no active locked slots; delivering raw live transcript")
            handler.post {
                if (!guard.isCurrent(token)) return@post
                listener.deliverText(
                    finalizeForDelivery(preparedText),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000,
                )
                resetToIdle(lease)
            }
            return
        }

        val waterfallSignature = cleanupWaterfallSignature(liveWaterfall)
        if (waterfallSignature != lastLivePostCleanupWaterfallSignature) {
            livePostCleanupCursor.reset()
            lastLivePostCleanupWaterfallSignature = waterfallSignature
        }

        val savedPrompt = PostProcessor.effectiveSavedPrompt(
            prefs().getString("post_processing_prompt", null),
            prefs().getString("cleanup_style", null),
        )
        val perAppPersonaKey = if (PerAppPersonaToggle.isEnabled(context)) {
            PerAppPersonaStore.personaKeyFor(context, listener.foregroundPackageName())
        } else {
            null
        }
        val rawPrompt = perAppPersonaKey
            ?.let { CleanupPersonas.promptForExplicitSelection(PersonaRegistry.resolve(context, it)) }
            ?: savedPrompt
        val vocabulary = vocabularyTerms()
        val prompt = PostProcessor.withCleanupModifiers(
            prompt = PostProcessor.withKeepLanguage(PostProcessor.interpolateVocabulary(rawPrompt, vocabulary)),
            smartSelfCorrection = CleanupModifiersPrefs.isSmartSelfCorrectionEnabled(context),
            spokenEmojiCommands = spokenEmojiEnabled,
        )

        if (!guard.isCurrent(token)) return
        handler.post { if (guard.isCurrent(token)) listener.onCleaningStarted() }
        Log.i(TAG, "Live post-cleanup via ${liveWaterfall.steps.size} locked slot(s): ${liveWaterfall.steps.map { it.group }}")
        CleanupWaterfallExecutor.execute(
            text = preparedText,
            prompt = prompt,
            waterfall = liveWaterfall,
            cursor = livePostCleanupCursor,
            cancelHolder = inFlightCall,
            credentialLookup = { slot ->
                ProviderCredentialStore.getLegacyByKind(context, ProviderChainRuntime.providerKindForCleanupSlot(slot))
            },
            entryCredentialLookup = { entryId -> ProviderCredentialStore.get(context, entryId) },
            vaultCredentialLookup = { vaultKeyId -> ApiKeyVaultStore.resolveSecret(context, vaultKeyId) },
            vocabularyTerms = vocabulary,
            temperatureCacheContext = context.applicationContext,
            benchmarkContext = context.takeIf { listener.allowsTranscriptRetention() },
            benchmarkCorrelationId = correlationIdFor(token),
            fidelityGuard = PostProcessor.preservesWording(prompt),
            onStageStatus = { status -> emitStageStatus(token, status) },
            onStepFailure = { step, httpCode, detail ->
                DiagnosticErrorLog.record(
                    context = context,
                    stage = "cleanup_live",
                    provider = step.group.name,
                    model = step.model,
                    httpCode = httpCode,
                    detail = detail,
                )
            },
        ) { result ->
            handler.post {
                if (!guard.isCurrent(token)) return@post
                if (result.text != null && result.text.isNotBlank()) {
                    val servingGroup = recordProviderChainCleanupSuccess(liveWaterfall, livePostCleanupCursor)
                    val paidFallbackGroup = servingGroup?.takeIf { it.isPaidFallback() }
                    listener.deliverText(
                        finalizeForDelivery(result.text),
                        rawText = text,
                        paidFallbackGroup = paidFallbackGroup,
                        cleanupError = null,
                        feedbackDurationMs = 2000,
                        liveText = text,
                    )
                } else {
                    val reason = result.error?.takeIf { it.isNotBlank() } ?: "unknown error"
                    Log.w(TAG, "Live post-cleanup failed, delivering raw live transcript: $reason")
                    listener.deliverText(
                        finalizeForDelivery(text),
                        rawText = null,
                        paidFallbackGroup = null,
                        cleanupError = reason,
                        feedbackDurationMs = 4000,
                    )
                }
                resetToIdle(lease)
            }
        }
    }

    /** Test seam retaining the existing token-only API; stale tokens never borrow a newer lease. */
    internal fun handleTranscriptionResult(text: String?, token: Int) {
        val lease = sessionLease ?: return
        if (activeToken != token || !guard.isCurrent(token)) return
        handleTranscriptionResult(text, token, lease)
    }

    private fun handleTranscriptionResult(
        text: String?,
        token: Int,
        lease: DictationSessionLease,
    ) {
        if (text.isNullOrBlank()) {
            // H2 (#192): a no-speech dictation never reaches finishInjection -- abandon its
            // timing so a later unrelated injection (e.g. feedback-bubble raw-text retry) can't
            // consume it and write a garbage benchmark line.
            handler.post {
                if (!guard.isCurrent(token)) return@post
                if (recoverReconciliationWithLiveText(token, lease)) {
                    toast("Batch found no speech \u2014 kept live text")
                    return@post
                }
                pipelineTiming.abandon()
                toast("No speech detected")
                reportFailure(BackgroundFailure.NO_SPEECH)
                resetToIdle(lease)
            }
            return
        }
        inFlightRawSttText = text
        val spokenEmojiEnabled = CleanupModifiersPrefs.isSpokenEmojiCommandsEnabled(context)
        val preparedText = PostProcessor.prepareCleanupInput(text, spokenEmojiEnabled)

        // M3b (#192): a non-blank but content-free transcript (ASR hallucinations like "." or
        // "you"-length fragments) has nothing for a cleanup model to improve -- running the full
        // waterfall (network calls, LOCAL_LLM load) on it is pure waste. Inject it raw directly.
        if (isJunkTranscript(preparedText)) {
            Log.i(TAG, "Transcript is content-free (len=${preparedText.length}); skipping cleanup waterfall")
            handler.post {
                if (!guard.isCurrent(token)) return@post
                deliverBatchResultOrHoldForReconciliation(
                    token = token,
                    lease = lease,
                    text = finalizeForDelivery(preparedText),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000,
                )
            }
            return
        }

        val cleanupEnabled = PostProcessingToggle.shouldRunCleanup(PostProcessingToggle.isEnabled(context))
        // Dictation translation, keyboard and floating icon (see KeyboardTranslationRouting): done by the first cloud cleanup step
        // that has a key -- never by an on-device step, which ignores the prompt -- and when nothing
        // can translate the dictation goes in untranslated with the reason shown in the panel.
        val requestedTranslation = listener.translationTarget()
        val translationRoute = KeyboardTranslationRouting.route(
            target = requestedTranslation,
            effectiveChain = if (requestedTranslation == null) ProviderChain(emptyList()) else KeyboardTranslationReadiness.effectiveChain(context),
            consentMissing = requestedTranslation != null && KeyboardTranslationReadiness.consentMissing(context),
            hasCredential = { KeyboardTranslationReadiness.hasCredential(context, it) },
        )
        if (translationRoute is KeyboardTranslationRouting.Route.Unavailable) {
            if (!listener.onTranslationUnavailable(translationRoute.reason == KeyboardTranslationRouting.Reason.CONSENT_MISSING)) {
                toast(context.getString(KeyboardTranslationRouting.messageRes(translationRoute.reason)))
            }
        }
        val translation = translationRoute as? KeyboardTranslationRouting.Route.Cloud
        val usePostProcessing = cleanupEnabled || translation != null

        if (usePostProcessing) {
            // Phase 3 (#95): "Use cloud for Cleanup" toggle on the new unified Cloud screen --
            // applied here as a pure filter ahead of cleanup resolution so this call site is the
            // only place that needs to know about it; everything downstream (cleanupWaterfallFor,
            // shouldUseCleanupExecutor, processProviderChain) keeps operating on a plain
            // ProviderChain exactly as Phase 2 verified.
            // A translation runs on its own cloud-only chain (and its own cursor, since the shared
            // cursor's step index belongs to the full waterfall).
            val selectedLocalCleanupModel = LocalCleanupProvider.selectedModel(context)
            val localCleanupAvailable = ModelDownloader.localCleanupModelFile(context, selectedLocalCleanupModel) != null
            val providerChain = translation?.chain ?: ProviderChainRuntime.effectiveChainForCleanup(
                chain = ProviderChainStore.load(context),
                cloudEnabled = CloudFeatureToggle.cleanupEnabled(context),
                allowLocalFallback = DictationModeToggle.allowLocalFallback(context),
                localModelAvailable = localCleanupAvailable,
                localModelArchive = selectedLocalCleanupModel.archive,
            )
            val cleanupWaterfall = translation?.waterfall ?: ProviderChainRuntime.cleanupWaterfallFor(providerChain)
            val activeCursor = if (translation != null) translationCursor else cleanupCursor

            // Reset the position-based waterfall cursor whenever the chain reshapes since the last
            // cleanup (add/remove/reorder/toggle in Settings), so a cached raw index can't resume at
            // a step that now occupies a different position -- which would skip newly-added free/
            // local steps and mis-attribute success to the wrong step (M3).
            val waterfallSignature = cleanupWaterfallSignature(cleanupWaterfall)
            if (translation != null) {
                if (waterfallSignature != lastTranslationWaterfallSignature) {
                    translationCursor.reset()
                    lastTranslationWaterfallSignature = waterfallSignature
                }
            } else if (waterfallSignature != lastCleanupWaterfallSignature) {
                cleanupCursor.reset()
                lastCleanupWaterfallSignature = waterfallSignature
            }

            // A zero-step provider chain means the user explicitly removed every executable cleanup
            // step: cleanup is disabled, so inject raw instead of falling back to any legacy store.
            if (cleanupWaterfall.steps.isEmpty()) {
                handler.post {
                    if (!guard.isCurrent(token)) return@post
                    deliverBatchResultOrHoldForReconciliation(
                        token = token,
                        lease = lease,
                        text = finalizeForDelivery(text),
                        rawText = null,
                        paidFallbackGroup = null,
                        cleanupError = null,
                        feedbackDurationMs = 2000,
                    )
                }
                return
            }

            // A single-OpenAI chain has exactly one required credential and no other step to fall
            // through to, so a missing key is worth failing fast on here, before the executor makes
            // a network call it can only fail. Real multi-step chains resolve credentials inside
            // CleanupWaterfallExecutor and can fall through past an unconfigured cloud step to
            // another provider (including LOCAL). Note this is only a pre-flight check -- since
            // #105 every chain, this one included, is executed by CleanupWaterfallExecutor.
            // (A translation chain only holds steps that already have a key.)
            val cleanupCapableEntries = providerChain.capableEntriesFor(needsTranscription = false)
            if (translation == null && !ProviderChainRuntime.shouldUseCleanupExecutor(providerChain) &&
                cleanupCapableEntries.firstOrNull()?.let { ProviderCredentialStore.getOrLegacy(context, it) }.isNullOrBlank()) {
                handler.post {
                    if (!guard.isCurrent(token)) return@post
                    toast("Post-processing needs API key. Using raw text.")
                    deliverBatchResultOrHoldForReconciliation(
                        token = token,
                        lease = lease,
                        text = finalizeForDelivery(text),
                        rawText = null,
                        paidFallbackGroup = null,
                        cleanupError = null,
                        feedbackDurationMs = 2000,
                    )
                }
                return
            }

            val savedPrompt = PostProcessor.effectiveSavedPrompt(prefs().getString("post_processing_prompt", null), prefs().getString("cleanup_style", null))
            val perAppPersonaKey = if (PerAppPersonaToggle.isEnabled(context)) {
                PerAppPersonaStore.personaKeyFor(context, listener.foregroundPackageName())
            } else {
                null
            }
            val rawPrompt = perAppPersonaKey
                ?.let { CleanupPersonas.promptForExplicitSelection(PersonaRegistry.resolve(context, it)) }
                ?: savedPrompt
            val vocabulary = vocabularyTerms()
            val basePrompt = if (translation != null && requestedTranslation != null) {
                // The keyboard asked for a translation: the language clause replaces the
                // keep-language rule below, and the fidelity guard is off for the call (see processProviderChain).
                KeyboardTranslationRouting.prompt(cleanupEnabled, rawPrompt, vocabulary, requestedTranslation)
            } else {
                // #290: keep cleanup in the transcript's language (see KEEP_LANGUAGE_CLAUSE).
                PostProcessor.withKeepLanguage(PostProcessor.interpolateVocabulary(rawPrompt, vocabulary))
            }
            val prompt = if (cleanupEnabled) {
                PostProcessor.withCleanupModifiers(
                    prompt = basePrompt,
                    smartSelfCorrection = CleanupModifiersPrefs.isSmartSelfCorrectionEnabled(context),
                    spokenEmojiCommands = spokenEmojiEnabled,
                )
            } else {
                basePrompt
            }

            if (!guard.isCurrent(token)) return
            handler.post { if (guard.isCurrent(token)) listener.onCleaningStarted() }
            Log.i(TAG, "Cleanup via ProviderChain entries=${providerChain.entries.map { it.kind }} executableSteps=${cleanupWaterfall.steps.map { it.group }}")
            releaseBatchTranscriberBeforeLocalCleanupIfNeeded(cleanupWaterfall) {
                PostProcessor.processProviderChain(
                    text = preparedText,
                    prompt = prompt,
                    chain = providerChain,
                    cursor = activeCursor,
                    cancelHolder = inFlightCall,
                    credentialLookup = { kind -> ProviderCredentialStore.getLegacyByKind(context, kind) },
                    entryCredentialLookup = { entryId -> ProviderCredentialStore.get(context, entryId) },
                    vaultCredentialLookup = { vaultKeyId -> ApiKeyVaultStore.resolveSecret(context, vaultKeyId) },
                    localModelPath = { ModelDownloader.localCleanupModelFile(context, LocalCleanupProvider.selectedModel(context))?.absolutePath },
                    localPrompt = LocalCleanupProvider.selectedSystemPrompt(context),
                    // #182 option 2: local cleanup applies the same terms as a deterministic
                    // post-pass over its output instead of in its prompt (which broke LFM2.5).
                    localVocabulary = vocabulary,
                    vocabularyTerms = vocabulary,
                    temperatureCacheContext = context.applicationContext,
                    benchmarkContext = context.takeIf { listener.allowsTranscriptRetention() },
                    benchmarkCorrelationId = correlationIdFor(token),
                    // Translated output shares no words with the transcript, so the wording guard
                    // would reject every translation.
                    fidelityGuard = translation == null && PostProcessor.preservesWording(prompt),
                    onStageStatus = { status -> emitStageStatus(token, status) },
                    onStepFailure = { step, httpCode, detail ->
                        DiagnosticErrorLog.record(
                            context = context,
                            stage = "cleanup",
                            provider = step.group.name,
                            model = step.model,
                            httpCode = httpCode,
                            detail = detail,
                        )
                    },
                ) { result ->
                    handler.post {
                        if (!guard.isCurrent(token)) return@post // cancelled or watchdog already reset the UI
                        if (result.text != null && result.text.isNotBlank()) {
                            // #325: a chunked on-device cleanup that left some chunks raw still counts
                            // as success (the cleaned text is delivered); note it in the log so the
                            // mixed result is diagnosable. Counts only, never text.
                            result.partial?.let { Log.w(TAG, "Local cleanup was partial: ${it.cleanedChunks}/${it.totalChunks} chunks cleaned, the rest delivered raw") }
                            val servingGroup = recordProviderChainCleanupSuccess(cleanupWaterfall, activeCursor)
                            val paidFallbackGroup = servingGroup?.takeIf { it.isPaidFallback() }
                            // #248: Snippets expand AFTER cleanup and AFTER vocabulary correction
                            // (VocabularyPostCorrector already ran inside processProviderChain's
                            // LOCAL step), on the text actually about to be delivered -- never on
                            // rawText, which exists only as the "tap to undo cleanup" raw transcript
                            // and must stay the literal, unexpanded ASR output.
                            deliverBatchResultOrHoldForReconciliation(
                                token = token,
                                lease = lease,
                                text = finalizeForDelivery(result.text),
                                rawText = text,
                                paidFallbackGroup = paidFallbackGroup,
                                cleanupError = null,
                                feedbackDurationMs = 2000,
                            )
                        } else {
                            // Log + surface the real failure reason (bad/missing key, HTTP status,
                            // network error, etc.) instead of a generic "cleanup failed" that gives
                            // the user and any future debugging nothing to go on (#98, Trevor hit
                            // this directly: OpenAI key rejected/failed with zero visible reason).
                            // result.error already carries this from PostProcessor.Result/
                            // CleanupStepOutcome -- it was just being discarded here.
                            val reason = result.error?.takeIf { it.isNotBlank() } ?: "unknown error"
                            Log.w(TAG, "Cleanup failed, injecting raw text: $reason")
                            // #175: pass the raw error, not a finished message -- the host's
                            // injectText() builds the user-facing notice once the injection method is
                            // known, so it can state the truth about the clipboard and keep executor
                            // diagnostics (nested prefixes, provider error bodies) out of a floating
                            // overlay.
                            deliverBatchResultOrHoldForReconciliation(
                                token = token,
                                lease = lease,
                                text = finalizeForDelivery(text),
                                rawText = null,
                                paidFallbackGroup = null,
                                cleanupError = reason,
                                feedbackDurationMs = 4000,
                            )
                        }
                    }
                }
            }

        } else {
            handler.post {
                if (!guard.isCurrent(token)) return@post
                deliverBatchResultOrHoldForReconciliation(
                    token = token,
                    lease = lease,
                    text = finalizeForDelivery(text),
                    rawText = null,
                    paidFallbackGroup = null,
                    cleanupError = null,
                    feedbackDurationMs = 2000,
                )
            }
        }
    }

    /** Marks whichever provider-chain cleanup step just served this cleanup call as healthy (#32), so the
     *  Settings status dot reflects real usage, not just a Test-button press, and returns that
     *  step's group so callers can attribute the result for dictation history's "paid fallback"
     *  badge (#33). Which step that was isn't threaded through [PostProcessor.processProviderChain]'s
     *  callback, so it's inferred from [cleanupCursor]'s last-known-good index instead -- safe to
     *  read immediately after a success since [CleanupWaterfallCursor.recordSuccess] was just
     *  called with "now", well inside the idle-expiry window [CleanupWaterfallCursor.startIndex]
     *  checks. A total-waterfall failure is deliberately not attributed to any one step here,
     *  since several steps may have failed for different reasons -- the Settings "Test" button is
     *  the deterministic way to pin down which. */
    private fun recordProviderChainCleanupSuccess(executableWaterfall: CleanupWaterfall, cursor: CleanupWaterfallCursor = cleanupCursor): CleanupStepGroup? {
        val succeededIndex = cursor.startIndex(System.currentTimeMillis())
        val step = executableWaterfall.steps.getOrNull(succeededIndex) ?: return null
        CleanupStepStatusStore.record(context, step, CleanupStepHealth.SUCCESS)
        return step.group
    }

    /** Safe to call from any thread; both token and lease bind the reset to its originating session. */
    private fun reset(msg: String, token: Int, expectedLease: DictationSessionLease) {
        if (!guard.isCurrent(token) || sessionLease !== expectedLease) return
        handler.post {
            if (!guard.isCurrent(token) || sessionLease !== expectedLease) return@post
            if (recoverReconciliationWithLiveText(token, expectedLease)) {
                toast("Batch failed \u2014 kept live text")
                return@post
            }
            toast(msg)
            // H2 (#192): every reset(msg) call site is a terminal error/give-up exit (no audio, chain
            // exhausted, recording error, ...) after which no finishInjection will run for this
            // dictation -- abandon its timing so it can't be misattributed to a later injection.
            pipelineTiming.abandon()
            reportFailure(if (msg == NO_SPEECH_MESSAGE) BackgroundFailure.NO_SPEECH else BackgroundFailure.FAILED)
            resetToIdle(expectedLease)
        }
    }

    /** Tokenless recorder-error reset, still compare-bound to the exact recording lease. */
    private fun resetRecordingError(msg: String, expectedLease: DictationSessionLease) {
        if (sessionLease !== expectedLease) return
        toast(msg)
        pipelineTiming.abandon()
        handler.post {
            if (sessionLease !== expectedLease) return@post
            reportFailure(BackgroundFailure.FAILED)
            resetToIdle(expectedLease)
        }
    }

    // --- Streaming preview (#29) ---

    /**
     * Runs on [RecordingEngine]'s reader thread (see [RecordingEngine.start]'s `onChunk`): converts
     * the raw PCM chunk and feeds it to the streaming recognizer, then hops to the main thread only
     * if there's a new hypothesis to potentially show. Decoding happens on every chunk regardless of
     * whether the result ends up injected — the host's `maybeInjectPartial` is what throttles actual
     * UI/field updates, not this.
     */
    private fun handleStreamingChunk(buf: ByteArray, len: Int) {
        val samples = PcmFileBuffer.bytesToFloatArray(buf, len)
        val text = streamingTranscriberSlot.use { it.acceptChunk(samples, SAMPLE_RATE) } ?: return
        handler.post { listener.onStreamingPartial(text) }
    }

    // --- Host lifecycle hooks ---

    /**
     * Terminal teardown for the host's onDestroy, running the runtime-owned pieces of the
     * pre-extraction `WhisperAccessibilityService.onDestroy` in their exact original order (the
     * host interleaves its own pieces around this call -- see the service's onDestroy).
     */
    /** Synchronous invalidation phase: no waits, and every late callback fails closed immediately. */
    fun beginShutdown() {
        synchronized(this) {
            if (shuttingDown) return
            shuttingDown = true
            transcriberLifecycle.beginShutdown()
            streamingTranscriberLifecycle.beginShutdown()
        }
        prefs().unregisterOnSharedPreferenceChangeListener(batchPolicyPrefsListener)
        cancelIdleUnload()
        cancelRecordingCountdown()
        cancelReconciliationTimeout()
        pendingReconciliation = null
        pendingLiveContinue = null
        preservedLivePrefix = ""
        haptics.reset()
        val lease = sessionLease
        if (recordingEngine != null) shutdownLeaseAwaitingReader = lease
        cancelCloudLiveAttempt()
        inFlightLiveText = null
        inFlightRawSttText = null
        inFlightCall.cancel()
        stateMachine.reset()
        cancelWatchdog()
        postRecordingDeadlineAtElapsedMs = 0L
        guard.cancel()
        activeToken = 0
        pipelineTiming.abandon()
        endBackgroundHold()
    }

    /** Compatibility path for the accessibility host; IME uses the split async path below. */
    fun shutdown() {
        beginShutdown()
        finishShutdown()
    }

    /** Blocking audio/native teardown phase. Never invoke this directly from an IME callback. */
    private fun finishShutdown() {
        val lease = sessionLease
        val engine = recordingEngine
        if (engine != null) shutdownLeaseAwaitingReader = lease
        // Cancel transcription work before waiting for capture teardown. If the reader times out,
        // its eventual callback can now release ownership knowing both terminal conditions hold.
        inFlightCall.cancel()
        var readerTeardownCompleted = engine == null
        try {
            // If a recording is in progress, force the reader thread off RECORDING/TRANSCRIBING so
            // it tears down the AudioRecord and discards buffered PCM instead of leaking the mic or
            // silently continuing to record after the service appears off. reset() runs
            // unconditionally (H2): even if recordingEngine reads null here, a late old-session
            // handoff could have raced our read of it while a reader is still live, so we must always
            // walk the shared state machine out of RECORDING/TRANSCRIBING.
            stateMachine.reset()
            readerTeardownCompleted = engine?.awaitTeardown() ?: true
            recordingEngine = null
            // Belt-and-suspenders alongside the release already wired into startRecording's onFinished
            // (#108): awaitTeardown above blocks until the reader thread's onFinished has run, so this
            // is normally already null, but a stray VAD session must never survive service teardown.
            silenceAutoStopSession?.release()
            silenceAutoStopSession = null
            // Belt-and-suspenders alongside the release already wired into startRecording's onFinished
            // (#109): awaitTeardown above blocks until the reader thread's onFinished has run, so this
            // is normally already null, but a stray encoder session must never survive service teardown
            // and leave a partial .m4a temp file behind.
            aacEncoderSession?.release()
            aacEncoderSession = null
            cancelWatchdog()
            guard.cancel()
        } finally {
            // A timed-out reader keeps the lease until its onFinished callback confirms AudioRecord
            // teardown. Otherwise release now; active capture never migrates to another destination.
            if (readerTeardownCompleted) {
                if (shutdownLeaseAwaitingReader === lease) shutdownLeaseAwaitingReader = null
                releaseSessionLease(lease)
            }
        }
        // M6 belt-and-suspenders: service teardown is terminal for any in-flight dictation, and
        // resetToIdle may never run for it. isHeld-guarded, so a no-dictation destroy is a no-op.
        releaseTranscriptionWakeLock()
        // The cancel above makes any in-flight local completion abort at its next piece check
        // (#83), so the holder's daemon thread can close the cached ~1 GB cleanup model promptly
        // without this main-thread teardown waiting on it (#74).
        LocalCleanupModelHolder.releaseAsync()
        teardownStreamingPreview()
    }

    /** Blocking IME teardown stage; callers must serialize it off main before any new model load. */
    internal fun finishShutdownAndReleaseTranscribers() {
        finishShutdown()
        transcriberLifecycle.releaseInstalled()
        streamingTranscriberLifecycle.releaseInstalled()
    }

    /** IME teardown compatibility helper for non-serialized hosts. */
    fun finishShutdownAsync() {
        thread { finishShutdownAndReleaseTranscribers() }
    }

    /**
     * Releases the native transcriber recognizers (M7) at host teardown: like onTrimMemory,
     * replace(null) can block on an in-flight transcription, so it runs off the main thread.
     * Without this, a service destroy/recreate in the same process (accessibility toggle off/on)
     * leaves the old instance's recognizers (batch model up to 465MB) resident alongside the new
     * ones until process death. Called by the host's onDestroy after it has flushed its pending
     * streaming handoff -- the same position the `thread { ... replace(null) ... }` block held in
     * the pre-extraction onDestroy.
     */
    fun releaseTranscribersAsync() {
        transcriberLifecycle.beginShutdown()
        streamingTranscriberLifecycle.beginShutdown()
        thread {
            transcriberLifecycle.releaseInstalled()
            streamingTranscriberLifecycle.releaseInstalled()
        }
    }

    private fun prefs() = context.getSharedPreferences("ramblr", Context.MODE_PRIVATE)

    private fun toast(msg: String) {
        handler.post {
            if (shuttingDown) return@post
            listener.onUserMessage(msg)
            runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
        }
    }
}
