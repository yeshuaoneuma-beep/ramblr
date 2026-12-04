// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.graphics.ColorUtils
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * Controller for 1-tap Keyboard AI Polish supporting both the full-area [KeyboardAiPanelView]
 * (production IME panel with multi-preset Undo to true pre-AI original) and the compact inline
 * [SuggestionStripView] fallback when no panel view is attached.
 *
 * Security & lifecycle guarantees:
 * - Checks [KeyboardSensitiveFieldGuard.isSensitiveEditor] and incognito mode FIRST before
 *   finishing composing text, reading [android.view.inputmethod.InputConnection], warming up the
 *   model, or calling the bridge.
 * - Explicit user tap only (zero background inference).
 * - Separate monotonic `requestToken` (per preset tap/cancel) and `panelSessionToken` (per panel
 *   open/dismiss/lifecycle reset) so multi-preset comparisons preserve the true pre-AI original
 *   for 1-tap Undo while dropping stale async callbacks.
 * - Self-edit-safe `onSelectionUpdated` handling so our own Apply/Undo edit never dismisses
 *   `APPLIED` or hides Undo, while external cursor moves while `RUNNING` cancel cleanly.
 * - Zero `Log.*` calls containing user text, prompts, or outputs.
 */
class KeyboardAiPolishController @JvmOverloads constructor(
    private val host: EditorHost,
    private val bridgeProvider: () -> KeyboardAiPolishBridge = { KeyboardAiPolishBridgeRegistry.get() },
) {
    enum class PanelTab {
        REVIEW,
        REWRITE,
    }

    enum class State {
        IDLE,
        MODE_PICKER,
        RUNNING,
        PREVIEW_READY,
        APPLIED,
        REVIEW_READY,
        STATUS,
    }

    interface EditorHost {
        fun currentEditorInfo(): EditorInfo?
        fun finishComposingText()
        fun getSelectedText(): CharSequence?
        fun getTextBeforeCursor(maxChars: Int): CharSequence?
        fun getTextAfterCursor(maxChars: Int): CharSequence?
        fun replaceSelection(replacement: CharSequence): Boolean
        fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean
        fun postToUiThread(action: Runnable)
        fun getSelectionRange(): IntRange? = null
        fun setSelection(start: Int, end: Int): Boolean = false
        fun postDelayedToUiThread(action: Runnable, delayMs: Long) {}
        fun removeUiThreadCallbacks(action: Runnable) {}
        fun isIdleWritingCheckEnabled(): Boolean = Settings.getValues()?.mAiIdleWritingCheckEnabled == true
        fun isVoiceOverlayActive(): Boolean = false
        fun currentLocaleTag(): String? = Settings.getValues()?.mLocale?.toLanguageTag()
        fun onStripDismissed() {}
        fun onShowAiPanel() {}
        fun onDismissAiPanel() {}
        fun onOpenSettingsRequested() {}
    }

    private data class PolishSessionAnchor(
        val panelSession: Long,
        val initialTarget: PolishTarget,
        val originalSourceText: String,
        val originalRawSpan: String,
        var hasApplied: Boolean = false,
        var appliedViaSurgicalReview: Boolean = false,
        var currentAppliedSpan: String? = null,
        var restoredViaUndo: Boolean = false,
    )

    private data class AppliedReviewEdit(
        val absStart: Int,
        val originalText: String,
        val replacementText: String,
    )

    private data class CachedIdleReview(
        val hash: String,
        val sourceText: String,
        val target: PolishTarget.Surrounding,
        val suggestions: List<WritingSuggestion>,
        val providerLabel: String?,
    )

    private data class ReviewSession(
        val panelSession: Long,
        val initialSuggestions: List<WritingSuggestion>,
        val remainingSuggestions: MutableList<WritingSuggestion>,
        var currentIndex: Int = 0,
        var currentSourceText: String,
        val sourceStartInEditor: Int?,
        var surgicalSelectionVerified: Boolean,
        var activeSpanHighlighted: Boolean = false,
        var providerLabel: String? = null,
        val undoStack: MutableList<AppliedReviewEdit> = mutableListOf(),
    )

    private val requestToken = AtomicLong(0L)
    private val panelSessionToken = AtomicLong(0L)
    private val idleRequestToken = AtomicLong(0L)
    private val idleDebounceRunnable = Runnable { runIdleWritingCheckIfEligible() }

    private var stripView: SuggestionStripView? = null
    private var aiPanelView: KeyboardAiPanelView? = null

    var state: State = State.IDLE
        private set

    var activeTab: PanelTab = PanelTab.REWRITE
        private set

    private var activeRequestToken: Long = 0L
    private var activePanelSession: Long = 0L
    private var selectedMode: PolishMode? = null
    private var sessionAnchor: PolishSessionAnchor? = null
    private var reviewSession: ReviewSession? = null
    private var lastIdleCheckedHash: String? = null
    private var cachedIdleReview: CachedIdleReview? = null
    private var pendingPreviewText: String? = null
    private var pendingReplacement: String? = null
    private var lastAppliedPreviewText: String = ""
    private var lastProviderLabel: String? = null
    private var statusMessage: String = ""
    private var isSecurityBlocked: Boolean = false
    private var showOpenSettings: Boolean = false
    private var showJumpToRewrite: Boolean = false
    private var pendingSelfEditSelectionUpdates: Int = 0
    private var lastSelfSelectionTarget: IntRange? = null
    private var latestEngineStatus: KeyboardEngineStatus = KeyboardEngineStatus.UNINITIALIZED

    fun attachSuggestionStripView(view: SuggestionStripView?) {
        stripView = view
        if (view != null) {
            if (aiPanelView != null) {
                if (view.isAiPolishOverlayActive()) {
                    view.setAiPolishOverlayView(null)
                }
            } else if (state != State.IDLE) {
                renderCurrentState()
            } else if (view.isAiPolishOverlayActive()) {
                view.setAiPolishOverlayView(null)
            }
        }
    }

    fun attachAiPanelView(panelView: KeyboardAiPanelView?) {
        aiPanelView = panelView
        if (panelView != null) {
            stripView?.setAiPolishOverlayView(null)
            panelView.onModeSelected = { mode -> onModeSelected(mode) }
            panelView.onApplyClicked = { onApplyClicked() }
            panelView.onUndoClicked = { onUndoClicked() }
            panelView.onCancelClicked = { onCancelRunningClicked() }
            panelView.onCloseClicked = { onDismissClicked() }
            panelView.onOpenSettingsClicked = {
                onDismissClicked()
                host.onOpenSettingsRequested()
            }
            panelView.onTabSelected = { tab -> onTabSelected(tab) }
            panelView.onReviewAcceptClicked = { onReviewAcceptClicked() }
            panelView.onReviewIgnoreClicked = { onReviewIgnoreClicked() }
            panelView.onReviewPrevClicked = { onReviewPrevClicked() }
            panelView.onReviewNextClicked = { onReviewNextClicked() }
            panelView.onJumpToRewriteClicked = { onTabSelected(PanelTab.REWRITE) }
            if (state != State.IDLE) {
                renderCurrentState()
            }
        }
    }

    fun onEngineStatusUpdated(status: KeyboardEngineStatus) {
        latestEngineStatus = status
        if (aiPanelView != null && state != State.IDLE) {
            renderCurrentState()
        }
    }

    /**
     * Strip Priority Guard: while AI Polish is active in any non-IDLE state, passive suggestion
     * refreshes, neutral strip resets, and live clipboard pushes must not overwrite it.
     */
    fun isStripPriorityActive(): Boolean = state != State.IDLE

    fun currentSessionToken(): Long = requestToken.get()

    fun currentPanelSessionToken(): Long = panelSessionToken.get()

    fun canUndoToOriginal(): Boolean =
        sessionAnchor?.let { it.hasApplied && it.currentAppliedSpan != null } == true

    private fun securityBlockMessage(): String? {
        if (Settings.getValues()?.mIncognitoModeEnabled == true) {
            return str(R.string.kb_ai_polish_incognito_blocked, "Disabled in incognito mode")
        }
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(host.currentEditorInfo())) {
            return str(R.string.kb_ai_polish_sensitive_blocked, "Disabled in sensitive fields")
        }
        return null
    }

    /**
     * Triggered strictly by an explicit user tap on the AI Polish tool tile or toolbar icon.
     * In panel mode, tapping again while open toggles the panel closed cleanly.
     */
    fun onAiPolishInvoked() {
        if (aiPanelView != null && state != State.IDLE) {
            onDismissClicked()
            return
        }

        cancelIdleWritingCheck(clearBadge = true)
        val reqToken = requestToken.incrementAndGet()
        val panelToken = panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        clearSessionData()
        activeRequestToken = reqToken
        activePanelSession = panelToken
        activeTab = PanelTab.REWRITE

        // Security guardrail: refuse BEFORE touching InputConnection or warming up any engine.
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showJumpToRewrite = false
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            if (aiPanelView != null) {
                host.onShowAiPanel()
            }
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isAvailable()) {
            isSecurityBlocked = false
            showOpenSettings = true
            showJumpToRewrite = false
            showStatus(
                reqToken,
                bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
                keepAnchor = false,
            )
            if (aiPanelView != null) {
                host.onShowAiPanel()
            }
            return
        }

        // Speculative on-device model warm-up ONLY on explicit user tap.
        bridge.warmUpIfAvailable()
        isSecurityBlocked = false
        showOpenSettings = false
        showJumpToRewrite = false
        state = State.MODE_PICKER
        renderCurrentState()
        if (aiPanelView != null) {
            host.onShowAiPanel()
        }
    }

    fun onIdleBadgeTapped() {
        val cached = cachedIdleReview
        cancelIdleWritingCheck(clearBadge = true)
        val reqToken = requestToken.incrementAndGet()
        val panelToken = panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        clearSessionData()
        activeRequestToken = reqToken
        activePanelSession = panelToken
        activeTab = PanelTab.REVIEW

        // Security guardrail FIRST before touching InputConnection.
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showJumpToRewrite = false
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            if (aiPanelView != null) {
                host.onShowAiPanel()
            }
            return
        }

        host.finishComposingText()
        val extracted = extractFreshTargetWithBeforeLen()
        if (extracted == null) {
            showOpenSettings = false
            showJumpToRewrite = false
            showStatus(reqToken, str(R.string.kb_ai_polish_nothing_to_polish, "Nothing to polish"), keepAnchor = false)
            if (aiPanelView != null) {
                host.onShowAiPanel()
            }
            return
        }

        val (liveTarget, beforeLen) = extracted
        val anchor = createAnchor(panelToken, liveTarget)
        sessionAnchor = anchor
        val resolvedStart = resolveSourceStartInEditor(liveTarget, beforeLen)

        if (cached != null && cached.sourceText == liveTarget.originalText) {
            val session = ReviewSession(
                panelSession = panelToken,
                initialSuggestions = cached.suggestions.toList(),
                remainingSuggestions = cached.suggestions.toMutableList(),
                currentIndex = 0,
                currentSourceText = anchor.originalSourceText,
                sourceStartInEditor = resolvedStart,
                surgicalSelectionVerified = resolvedStart != null,
                providerLabel = cached.providerLabel,
            )
            reviewSession = session
            lastProviderLabel = cached.providerLabel
            isSecurityBlocked = false
            showOpenSettings = false
            showJumpToRewrite = false
            state = State.REVIEW_READY
            if (session.remainingSuggestions.isNotEmpty()) {
                highlightActiveSuggestion()
            }
            renderCurrentState()
            if (aiPanelView != null) {
                host.onShowAiPanel()
            }
            return
        }

        if (aiPanelView != null) {
            host.onShowAiPanel()
        }
        startForegroundReview(preExtracted = extracted)
    }

    fun onTabSelected(tab: PanelTab) {
        if (state == State.IDLE || tab == activeTab) return
        pendingSelfEditSelectionUpdates = 0
        lastSelfSelectionTarget = null

        if (tab == PanelTab.REVIEW) {
            requestToken.incrementAndGet()
            bridgeProvider().cancel()
            pendingPreviewText = null
            pendingReplacement = null
            activeTab = PanelTab.REVIEW
            showJumpToRewrite = false

            val blockedMsg = securityBlockMessage()
            if (blockedMsg != null) {
                isSecurityBlocked = true
                showOpenSettings = false
                showStatus(requestToken.get(), blockedMsg, keepAnchor = false)
                return
            }

            val currentReview = reviewSession?.takeIf { it.panelSession == activePanelSession }
            val currentAnchor = sessionAnchor?.takeIf { it.panelSession == activePanelSession }
            if (currentReview != null &&
                (currentAnchor == null ||
                    !currentAnchor.hasApplied ||
                    currentAnchor.appliedViaSurgicalReview)
            ) {
                isSecurityBlocked = false
                showOpenSettings = false
                state = State.REVIEW_READY
                if (currentReview.remainingSuggestions.isNotEmpty()) {
                    highlightActiveSuggestion()
                }
                renderCurrentState()
                return
            }

            val bridge = bridgeProvider()
            if (!bridge.isAvailable()) {
                isSecurityBlocked = false
                showOpenSettings = true
                showJumpToRewrite = false
                showStatus(
                    requestToken.get(),
                    bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
                    keepAnchor = sessionAnchor?.hasApplied == true,
                )
                return
            }
            if (!bridge.isStructuredReviewAvailable()) {
                isSecurityBlocked = false
                showOpenSettings = true
                showJumpToRewrite = true
                showStatus(
                    requestToken.get(),
                    str(
                        R.string.kb_ai_review_local_only_notice,
                        "Span-by-span review requires a cloud AI provider. Use Rewrite for on-device polishing.",
                    ),
                    keepAnchor = sessionAnchor?.hasApplied == true,
                )
                return
            }

            val cached = cachedIdleReview
            if (cached != null) {
                host.finishComposingText()
                val extracted = extractFreshTargetWithBeforeLen()
                if (extracted != null && cached.sourceText == extracted.first.originalText) {
                    val (liveTarget, beforeLen) = extracted
                    val anchor = currentAnchor ?: createAnchor(activePanelSession, liveTarget)
                    sessionAnchor = anchor
                    val resolvedStart = resolveSourceStartInEditor(liveTarget, beforeLen)
                    val session = ReviewSession(
                        panelSession = activePanelSession,
                        initialSuggestions = cached.suggestions.toList(),
                        remainingSuggestions = cached.suggestions.toMutableList(),
                        currentIndex = 0,
                        currentSourceText = anchor.originalSourceText,
                        sourceStartInEditor = resolvedStart,
                        surgicalSelectionVerified = resolvedStart != null,
                        providerLabel = cached.providerLabel,
                    )
                    reviewSession = session
                    lastProviderLabel = cached.providerLabel
                    isSecurityBlocked = false
                    showOpenSettings = false
                    showJumpToRewrite = false
                    state = State.REVIEW_READY
                    if (session.remainingSuggestions.isNotEmpty()) {
                        highlightActiveSuggestion()
                    }
                    renderCurrentState()
                    return
                }
                startForegroundReview(preExtracted = extracted)
                return
            }

            startForegroundReview()
            return
        }

        // Switching to Tab 2 (REWRITE)
        requestToken.incrementAndGet()
        bridgeProvider().cancel()
        activeTab = PanelTab.REWRITE
        showJumpToRewrite = false

        // If Tab 1 highlighted a single suggestion span without applying, collapse selection back
        // to the end of the block so Rewrite targets the full block rather than the highlighted word.
        reviewSession?.let { session ->
            val start = session.sourceStartInEditor
            if (session.activeSpanHighlighted && start != null && session.surgicalSelectionVerified) {
                val end = start + session.currentSourceText.length
                performSelfEdit(end..end) { host.setSelection(end, end) }
                session.activeSpanHighlighted = false
            }
        }

        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showStatus(requestToken.get(), blockedMsg, keepAnchor = false)
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isAvailable()) {
            isSecurityBlocked = false
            showOpenSettings = true
            showStatus(
                requestToken.get(),
                bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
                keepAnchor = sessionAnchor?.hasApplied == true,
            )
            return
        }

        isSecurityBlocked = false
        showOpenSettings = false
        val anchor = sessionAnchor?.takeIf { it.panelSession == activePanelSession }
        state = if (lastAppliedPreviewText.isNotBlank() && anchor?.hasApplied == true && !anchor.appliedViaSurgicalReview) {
            State.APPLIED
        } else {
            State.MODE_PICKER
        }
        renderCurrentState()
    }

    private fun startForegroundReview(preExtracted: Pair<PolishTarget, Int>? = null) {
        val reqToken = requestToken.incrementAndGet()
        bridgeProvider().cancel()
        pendingSelfEditSelectionUpdates = 0
        lastSelfSelectionTarget = null
        activeRequestToken = reqToken
        if (activePanelSession == 0L) {
            activePanelSession = panelSessionToken.incrementAndGet()
        }

        // S1 check FIRST before touching IC.
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showJumpToRewrite = false
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isAvailable()) {
            isSecurityBlocked = false
            showOpenSettings = true
            showJumpToRewrite = false
            showStatus(
                reqToken,
                bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
                keepAnchor = sessionAnchor?.hasApplied == true,
            )
            return
        }

        if (!bridge.isStructuredReviewAvailable()) {
            isSecurityBlocked = false
            showOpenSettings = true
            showJumpToRewrite = true
            showStatus(
                reqToken,
                str(
                    R.string.kb_ai_review_local_only_notice,
                    "Span-by-span review requires a cloud AI provider. Use Rewrite for on-device polishing.",
                ),
                keepAnchor = sessionAnchor?.hasApplied == true,
            )
            return
        }

        isSecurityBlocked = false
        showOpenSettings = false
        showJumpToRewrite = false

        val extracted: Pair<PolishTarget, Int>? = preExtracted ?: run {
            host.finishComposingText()
            extractFreshTargetWithBeforeLen()
        }
        if (extracted == null) {
            showStatus(
                reqToken,
                str(R.string.kb_ai_polish_nothing_to_polish, "Nothing to polish"),
                keepAnchor = sessionAnchor?.hasApplied == true,
            )
            return
        }

        val (liveTarget, beforeLen) = extracted
        val existingAnchor = sessionAnchor?.takeIf { it.panelSession == activePanelSession }
        val anchor = if (existingAnchor != null && (existingAnchor.hasApplied || existingAnchor.restoredViaUndo)) {
            existingAnchor
        } else {
            createAnchor(activePanelSession, liveTarget)
        }
        sessionAnchor = anchor
        val resolvedStart = resolveSourceStartInEditor(liveTarget, beforeLen)
        val sourceTextToReview = if (anchor.hasApplied) liveTarget.originalText else anchor.originalSourceText

        statusMessage = str(R.string.kb_ai_review_checking, "Checking writing…")
        state = State.RUNNING
        renderCurrentState()

        bridge.reviewText(
            text = sourceTextToReview,
            localeTag = host.currentLocaleTag(),
            isBackground = false,
            onStatus = { progress ->
                host.postToUiThread {
                    if (requestToken.get() != reqToken || state != State.RUNNING) return@postToUiThread
                    statusMessage = progress.ifBlank { str(R.string.kb_ai_review_checking, "Checking writing…") }
                    renderCurrentState()
                }
            },
            onComplete = { result ->
                host.postToUiThread {
                    if (requestToken.get() != reqToken || state != State.RUNNING) return@postToUiThread
                    handleForegroundReviewResult(reqToken, anchor, resolvedStart, sourceTextToReview, result)
                }
            },
        )
    }

    private fun handleForegroundReviewResult(
        reqToken: Long,
        anchor: PolishSessionAnchor,
        resolvedStart: Int?,
        reviewedText: String,
        result: WritingReviewResult,
    ) {
        if (requestToken.get() != reqToken || panelSessionToken.get() != anchor.panelSession) return
        when (result) {
            is WritingReviewResult.Cancelled -> {
                if (anchor.hasApplied) {
                    state = State.REVIEW_READY
                    renderCurrentState()
                } else {
                    dismissToIdle(notifyHost = true)
                }
            }
            is WritingReviewResult.Failure -> {
                showOpenSettings = !bridgeProvider().isAvailable()
                showJumpToRewrite = true
                showStatus(
                    reqToken,
                    result.userMessage.ifBlank {
                        str(R.string.kb_ai_review_parse_error, "Could not parse writing suggestions — try Rewrite")
                    },
                    keepAnchor = anchor.hasApplied,
                )
            }
            is WritingReviewResult.Success -> {
                val session = ReviewSession(
                    panelSession = anchor.panelSession,
                    initialSuggestions = result.suggestions.toList(),
                    remainingSuggestions = result.suggestions.toMutableList(),
                    currentIndex = 0,
                    currentSourceText = reviewedText,
                    sourceStartInEditor = resolvedStart,
                    surgicalSelectionVerified = resolvedStart != null,
                    providerLabel = result.providerLabel,
                )
                reviewSession = session
                lastProviderLabel = result.providerLabel
                showJumpToRewrite = false
                showOpenSettings = false
                state = State.REVIEW_READY
                if (session.remainingSuggestions.isNotEmpty()) {
                    highlightActiveSuggestion()
                }
                renderCurrentState()
            }
        }
    }

    private fun highlightActiveSuggestion() {
        val session = reviewSession ?: return
        val s = session.remainingSuggestions.getOrNull(session.currentIndex) ?: return
        val sourceStart = session.sourceStartInEditor
        if (!session.surgicalSelectionVerified || sourceStart == null) {
            session.activeSpanHighlighted = false
            return
        }
        val absStart = sourceStart + s.startOffset
        val absEnd = sourceStart + s.endOffset
        val ok = performSelfEdit(absStart..absEnd) { host.setSelection(absStart, absEnd) }
        val actual = if (ok) host.getSelectedText()?.toString() else null
        if (actual == s.originalText) {
            session.activeSpanHighlighted = true
        } else {
            session.surgicalSelectionVerified = false
            session.activeSpanHighlighted = false
        }
    }

    fun onReviewAcceptClicked() {
        val session = reviewSession
        val anchor = sessionAnchor
        if (state != State.REVIEW_READY ||
            session == null ||
            anchor == null ||
            panelSessionToken.get() != anchor.panelSession
        ) {
            return
        }
        val suggestion = session.remainingSuggestions.getOrNull(session.currentIndex) ?: return
        val reqToken = requestToken.incrementAndGet()
        activeRequestToken = reqToken

        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showJumpToRewrite = false
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            return
        }

        host.finishComposingText()

        if (suggestion.startOffset < 0 ||
            suggestion.endOffset > session.currentSourceText.length ||
            suggestion.startOffset >= suggestion.endOffset ||
            session.currentSourceText.substring(suggestion.startOffset, suggestion.endOffset) != suggestion.originalText
        ) {
            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = anchor.hasApplied)
            return
        }

        val updatedSourceText = session.currentSourceText.replaceRange(
            suggestion.startOffset,
            suggestion.endOffset,
            suggestion.replacementText,
        )
        val updatedRawSpan = formatRawSpanForAnchor(anchor, updatedSourceText)

        val usedSurgicalPath: Boolean
        var appliedAbsStart = -1

        val sourceStart = session.sourceStartInEditor
        if (session.surgicalSelectionVerified && sourceStart != null) {
            val absStart = sourceStart + suggestion.startOffset
            val absEnd = sourceStart + suggestion.endOffset
            var liveSelected = host.getSelectedText()?.toString()
            if (liveSelected != suggestion.originalText) {
                val reselected = performSelfEdit(absStart..absEnd) { host.setSelection(absStart, absEnd) }
                liveSelected = if (reselected) host.getSelectedText()?.toString() else null
            }
            if (liveSelected != suggestion.originalText) {
                showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = anchor.hasApplied)
                return
            }
            val newCursor = absStart + suggestion.replacementText.length
            val replaced = performSelfEdit(newCursor..newCursor) { host.replaceSelection(suggestion.replacementText) }
            if (!replaced) {
                showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = anchor.hasApplied)
                return
            }
            usedSurgicalPath = true
            appliedAbsStart = absStart
        } else {
            // Verified whole-block fallback for WebViews / editors where setSelection cannot be verified
            val appliedOk = when {
                anchor.hasApplied -> {
                    val currentSpan = anchor.currentAppliedSpan
                    if (currentSpan == null || !host.getSelectedText().isNullOrEmpty()) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = anchor.hasApplied)
                        return
                    }
                    val liveBefore = host.getTextBeforeCursor(currentSpan.length)?.toString().orEmpty()
                    if (liveBefore != currentSpan) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = anchor.hasApplied)
                        return
                    }
                    performSelfEdit { host.replaceSurrounding(currentSpan.length, 0, updatedRawSpan) }
                }
                anchor.restoredViaUndo -> {
                    val rawSpan = anchor.originalRawSpan
                    if (!host.getSelectedText().isNullOrEmpty()) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                        return
                    }
                    val liveBefore = host.getTextBeforeCursor(rawSpan.length)?.toString().orEmpty()
                    if (liveBefore != rawSpan) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                        return
                    }
                    performSelfEdit { host.replaceSurrounding(rawSpan.length, 0, updatedRawSpan) }
                }
                else -> when (val target = anchor.initialTarget) {
                    is PolishTarget.Selection -> {
                        val liveSelected = host.getSelectedText()?.toString()
                        if (liveSelected != target.originalText) {
                            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                            return
                        }
                        performSelfEdit { host.replaceSelection(updatedRawSpan) }
                    }
                    is PolishTarget.Surrounding -> {
                        if (!host.getSelectedText().isNullOrEmpty()) {
                            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                            return
                        }
                        val liveBefore = if (target.deleteBeforeCount > 0) {
                            host.getTextBeforeCursor(target.deleteBeforeCount)?.toString().orEmpty()
                        } else {
                            ""
                        }
                        val liveAfter = if (target.deleteAfterCount > 0) {
                            host.getTextAfterCursor(target.deleteAfterCount)?.toString().orEmpty()
                        } else {
                            ""
                        }
                        if (liveBefore.length != target.deleteBeforeCount ||
                            liveAfter.length != target.deleteAfterCount ||
                            (liveBefore + liveAfter) != target.expectedSpanText
                        ) {
                            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                            return
                        }
                        performSelfEdit {
                            host.replaceSurrounding(target.deleteBeforeCount, target.deleteAfterCount, updatedRawSpan)
                        }
                    }
                }
            }
            if (!appliedOk) {
                showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = anchor.hasApplied)
                return
            }
            usedSurgicalPath = false
        }

        val delta = suggestion.replacementText.length - suggestion.originalText.length
        session.currentSourceText = updatedSourceText
        session.undoStack.add(AppliedReviewEdit(appliedAbsStart, suggestion.originalText, suggestion.replacementText))
        anchor.hasApplied = true
        anchor.appliedViaSurgicalReview = usedSurgicalPath
        anchor.currentAppliedSpan = updatedRawSpan
        anchor.restoredViaUndo = false

        val acceptedIdx = session.currentIndex
        val shifted = mutableListOf<WritingSuggestion>()
        for (i in session.remainingSuggestions.indices) {
            if (i == acceptedIdx) continue
            val item = session.remainingSuggestions[i]
            val overlaps = item.startOffset < suggestion.endOffset && item.endOffset > suggestion.startOffset
            if (overlaps) continue
            if (item.startOffset >= suggestion.endOffset) {
                shifted.add(
                    item.copy(
                        startOffset = item.startOffset + delta,
                        endOffset = item.endOffset + delta,
                    ),
                )
            } else {
                shifted.add(item)
            }
        }
        session.remainingSuggestions.clear()
        session.remainingSuggestions.addAll(shifted)
        session.currentIndex = acceptedIdx.coerceIn(0, (session.remainingSuggestions.size - 1).coerceAtLeast(0))

        cachedIdleReview = null
        lastIdleCheckedHash = computeNormalizedHash(session.currentSourceText)
        stripView?.setWritingReviewBadge(0, null)

        state = State.REVIEW_READY
        if (session.remainingSuggestions.isNotEmpty()) {
            highlightActiveSuggestion()
        } else {
            session.activeSpanHighlighted = false
        }
        renderCurrentState()
    }

    fun onReviewIgnoreClicked() {
        val session = reviewSession ?: return
        if (state != State.REVIEW_READY || session.remainingSuggestions.isEmpty()) return
        val idx = session.currentIndex.coerceIn(0, session.remainingSuggestions.lastIndex)
        session.remainingSuggestions.removeAt(idx)
        session.currentIndex = idx.coerceIn(0, (session.remainingSuggestions.size - 1).coerceAtLeast(0))
        if (session.remainingSuggestions.isNotEmpty()) {
            highlightActiveSuggestion()
        } else {
            session.activeSpanHighlighted = false
        }
        renderCurrentState()
    }

    fun onReviewPrevClicked() {
        val session = reviewSession ?: return
        if (state != State.REVIEW_READY || session.currentIndex <= 0) return
        session.currentIndex--
        highlightActiveSuggestion()
        renderCurrentState()
    }

    fun onReviewNextClicked() {
        val session = reviewSession ?: return
        if (state != State.REVIEW_READY || session.currentIndex >= session.remainingSuggestions.lastIndex) return
        session.currentIndex++
        highlightActiveSuggestion()
        renderCurrentState()
    }

    fun onModeSelected(mode: PolishMode) {
        val reqToken = requestToken.incrementAndGet()
        bridgeProvider().cancel()
        pendingSelfEditSelectionUpdates = 0
        lastSelfSelectionTarget = null
        pendingPreviewText = null
        pendingReplacement = null
        activeRequestToken = reqToken
        if (activePanelSession == 0L) {
            activePanelSession = panelSessionToken.incrementAndGet()
        }

        // Defense-in-depth sensitive & incognito check BEFORE touching InputConnection.
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showJumpToRewrite = false
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isAvailable()) {
            isSecurityBlocked = false
            showOpenSettings = true
            showJumpToRewrite = false
            showStatus(
                reqToken,
                bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
                keepAnchor = false,
            )
            return
        }

        isSecurityBlocked = false
        showOpenSettings = false
        showJumpToRewrite = false

        // Composing-text safety: commit active composing span BEFORE reading target text.
        host.finishComposingText()

        val existingAnchor = sessionAnchor?.takeIf { it.panelSession == activePanelSession }
        val existingReview = reviewSession?.takeIf { it.panelSession == activePanelSession }
        val anchor: PolishSessionAnchor = when {
            existingAnchor != null && existingAnchor.hasApplied &&
                existingAnchor.appliedViaSurgicalReview &&
                existingReview?.sourceStartInEditor != null &&
                existingReview.surgicalSelectionVerified -> {
                // Always polish true pre-AI original to prevent telephone-game degradation;
                // exact live block verification runs when Apply is tapped.
                existingAnchor
            }
            existingAnchor != null && existingAnchor.hasApplied -> {
                val appliedSpan = existingAnchor.currentAppliedSpan
                if (appliedSpan == null || !host.getSelectedText().isNullOrEmpty()) {
                    showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                    return
                }
                val liveBefore = host.getTextBeforeCursor(appliedSpan.length)?.toString().orEmpty()
                if (liveBefore != appliedSpan) {
                    showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                    return
                }
                // Always polish true pre-AI original to prevent telephone-game degradation.
                existingAnchor
            }
            existingAnchor != null && existingAnchor.restoredViaUndo -> {
                val rawSpan = existingAnchor.originalRawSpan
                if (!host.getSelectedText().isNullOrEmpty() ||
                    host.getTextBeforeCursor(rawSpan.length)?.toString().orEmpty() != rawSpan
                ) {
                    val fresh = extractFreshTargetOrNull()
                    if (fresh == null) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_nothing_to_polish, "Nothing to polish"), keepAnchor = false)
                        return
                    }
                    createAnchor(activePanelSession, fresh)
                } else {
                    existingAnchor
                }
            }
            else -> {
                val fresh = extractFreshTargetOrNull()
                if (fresh == null) {
                    showStatus(reqToken, str(R.string.kb_ai_polish_nothing_to_polish, "Nothing to polish"), keepAnchor = false)
                    return
                }
                createAnchor(activePanelSession, fresh)
            }
        }

        sessionAnchor = anchor
        selectedMode = mode
        statusMessage = str(R.string.kb_ai_polish_running, "Polishing…")
        state = State.RUNNING
        renderCurrentState()

        bridge.polishText(
            text = anchor.originalSourceText,
            mode = mode,
            onStatus = { progress ->
                host.postToUiThread {
                    if (requestToken.get() != reqToken || state != State.RUNNING) return@postToUiThread
                    statusMessage = progress.ifBlank { str(R.string.kb_ai_polish_running, "Polishing…") }
                    renderCurrentState()
                }
            },
            onResult = { result ->
                host.postToUiThread {
                    if (requestToken.get() != reqToken || state != State.RUNNING) return@postToUiThread
                    handlePolishResult(reqToken, anchor, result)
                }
            },
        )
    }

    fun onCancelRunningClicked() {
        requestToken.incrementAndGet()
        bridgeProvider().cancel()
        pendingPreviewText = null
        pendingReplacement = null
        val anchor = sessionAnchor
        if (anchor != null && anchor.hasApplied && anchor.panelSession == panelSessionToken.get()) {
            statusMessage = str(R.string.kb_ai_polish_applied, "Applied")
            state = State.APPLIED
            renderCurrentState()
            return
        }
        dismissToIdle(notifyHost = true)
    }

    fun onApplyClicked() {
        val reqToken = activeRequestToken
        val anchor = sessionAnchor
        val replacement = pendingReplacement
        if (state != State.PREVIEW_READY ||
            anchor == null ||
            replacement == null ||
            requestToken.get() != reqToken ||
            panelSessionToken.get() != anchor.panelSession
        ) {
            dismissToIdle(notifyHost = true)
            return
        }

        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            return
        }

        // Commit any composing text before stale-text check and mutation.
        host.finishComposingText()

        val activeReview = reviewSession?.takeIf { it.panelSession == anchor.panelSession }
        if (anchor.hasApplied &&
            anchor.appliedViaSurgicalReview &&
            activeReview?.sourceStartInEditor != null &&
            activeReview.surgicalSelectionVerified
        ) {
            val blockStart = activeReview.sourceStartInEditor
            val blockEnd = blockStart + activeReview.currentSourceText.length
            val selOk = performSelfEdit(blockStart..blockEnd) { host.setSelection(blockStart, blockEnd) }
            val liveSelected = if (selOk) host.getSelectedText()?.toString() else null
            if (liveSelected != activeReview.currentSourceText) {
                showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                return
            }
            val trimmed = pendingPreviewText?.trim().orEmpty().ifBlank { replacement.trim() }
            val newCursor = blockStart + trimmed.length
            val appliedOk = performSelfEdit(newCursor..newCursor) { host.replaceSelection(trimmed) }
            if (!appliedOk) {
                showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                return
            }
            activeReview.currentSourceText = trimmed
            activeReview.remainingSuggestions.clear()
            activeReview.currentIndex = 0
            activeReview.activeSpanHighlighted = false
            anchor.hasApplied = true
            anchor.appliedViaSurgicalReview = true
            anchor.currentAppliedSpan = formatRawSpanForAnchor(anchor, trimmed)
            anchor.restoredViaUndo = false
            lastAppliedPreviewText = trimmed
            pendingPreviewText = null
            pendingReplacement = null
            statusMessage = str(R.string.kb_ai_polish_applied, "Applied")
            state = State.APPLIED
            renderCurrentState()
            return
        }

        val appliedOk = when {
            anchor.hasApplied -> {
                val currentSpan = anchor.currentAppliedSpan
                if (currentSpan == null || !host.getSelectedText().isNullOrEmpty()) {
                    showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                    return
                }
                val liveBefore = host.getTextBeforeCursor(currentSpan.length)?.toString().orEmpty()
                if (liveBefore != currentSpan) {
                    showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                    return
                }
                performSelfEdit { host.replaceSurrounding(currentSpan.length, 0, replacement) }
            }
            anchor.restoredViaUndo -> {
                val rawSpan = anchor.originalRawSpan
                if (!host.getSelectedText().isNullOrEmpty()) {
                    showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                    return
                }
                val liveBefore = host.getTextBeforeCursor(rawSpan.length)?.toString().orEmpty()
                if (liveBefore != rawSpan) {
                    showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                    return
                }
                performSelfEdit { host.replaceSurrounding(rawSpan.length, 0, replacement) }
            }
            else -> when (val target = anchor.initialTarget) {
                is PolishTarget.Selection -> {
                    val liveSelected = host.getSelectedText()?.toString()
                    if (liveSelected != target.originalText) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                        return
                    }
                    performSelfEdit { host.replaceSelection(replacement) }
                }
                is PolishTarget.Surrounding -> {
                    if (!host.getSelectedText().isNullOrEmpty()) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                        return
                    }
                    val liveBefore = if (target.deleteBeforeCount > 0) {
                        host.getTextBeforeCursor(target.deleteBeforeCount)?.toString().orEmpty()
                    } else {
                        ""
                    }
                    val liveAfter = if (target.deleteAfterCount > 0) {
                        host.getTextAfterCursor(target.deleteAfterCount)?.toString().orEmpty()
                    } else {
                        ""
                    }
                    if (liveBefore.length != target.deleteBeforeCount ||
                        liveAfter.length != target.deleteAfterCount ||
                        (liveBefore + liveAfter) != target.expectedSpanText
                    ) {
                        showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                        return
                    }
                    performSelfEdit {
                        host.replaceSurrounding(target.deleteBeforeCount, target.deleteAfterCount, replacement)
                    }
                }
            }
        }

        if (!appliedOk) {
            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
            return
        }

        anchor.hasApplied = true
        anchor.currentAppliedSpan = replacement
        anchor.restoredViaUndo = false
        lastAppliedPreviewText = pendingPreviewText ?: replacement.trim()
        pendingPreviewText = null
        pendingReplacement = null
        statusMessage = str(R.string.kb_ai_polish_applied, "Applied")
        state = State.APPLIED
        renderCurrentState()
    }

    fun onUndoClicked() {
        val anchor = sessionAnchor
        val appliedSpan = anchor?.currentAppliedSpan
        if (anchor == null ||
            !anchor.hasApplied ||
            appliedSpan == null ||
            panelSessionToken.get() != anchor.panelSession
        ) {
            dismissToIdle(notifyHost = true)
            return
        }

        val reqToken = requestToken.incrementAndGet()
        bridgeProvider().cancel()
        activeRequestToken = reqToken

        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            return
        }

        host.finishComposingText()

        val activeReview = reviewSession?.takeIf { it.panelSession == anchor.panelSession }
        if (anchor.appliedViaSurgicalReview &&
            activeReview?.sourceStartInEditor != null &&
            activeReview.surgicalSelectionVerified
        ) {
            val blockStart = activeReview.sourceStartInEditor
            val blockEnd = blockStart + activeReview.currentSourceText.length
            val selOk = performSelfEdit(blockStart..blockEnd) { host.setSelection(blockStart, blockEnd) }
            val liveSelected = if (selOk) host.getSelectedText()?.toString() else null
            if (liveSelected != activeReview.currentSourceText) {
                showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                return
            }
            val restoredCursor = blockStart + anchor.originalSourceText.length
            val restoredOk = performSelfEdit(restoredCursor..restoredCursor) {
                host.replaceSelection(anchor.originalSourceText)
            }
            if (!restoredOk) {
                showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
                return
            }

            anchor.hasApplied = false
            anchor.appliedViaSurgicalReview = false
            anchor.currentAppliedSpan = null
            anchor.restoredViaUndo = false
            activeReview.currentSourceText = anchor.originalSourceText
            activeReview.remainingSuggestions.clear()
            activeReview.remainingSuggestions.addAll(activeReview.initialSuggestions)
            activeReview.currentIndex = 0
            activeReview.undoStack.clear()
            activeReview.activeSpanHighlighted = false
            pendingPreviewText = null
            pendingReplacement = null
            lastAppliedPreviewText = ""
            selectedMode = null

            if (activeTab == PanelTab.REVIEW) {
                state = State.REVIEW_READY
                if (activeReview.remainingSuggestions.isNotEmpty()) {
                    highlightActiveSuggestion()
                }
                renderCurrentState()
            } else if (aiPanelView != null) {
                state = State.MODE_PICKER
                renderCurrentState()
            } else {
                dismissToIdle(notifyHost = true)
            }
            return
        }

        if (!host.getSelectedText().isNullOrEmpty()) {
            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
            return
        }

        val liveBefore = host.getTextBeforeCursor(appliedSpan.length)?.toString().orEmpty()
        if (liveBefore != appliedSpan) {
            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
            return
        }

        val restoredOk = performSelfEdit {
            host.replaceSurrounding(appliedSpan.length, 0, anchor.originalRawSpan)
        }
        if (!restoredOk) {
            showStatus(reqToken, str(R.string.kb_ai_polish_text_changed, "Text changed"), keepAnchor = false)
            return
        }

        anchor.hasApplied = false
        anchor.appliedViaSurgicalReview = false
        anchor.currentAppliedSpan = null
        anchor.restoredViaUndo = true
        if (activeReview != null) {
            activeReview.currentSourceText = anchor.originalSourceText
            activeReview.remainingSuggestions.clear()
            activeReview.remainingSuggestions.addAll(activeReview.initialSuggestions)
            activeReview.currentIndex = 0
            activeReview.undoStack.clear()
            activeReview.activeSpanHighlighted = false
        }
        pendingPreviewText = null
        pendingReplacement = null
        lastAppliedPreviewText = ""
        selectedMode = null

        if (activeTab == PanelTab.REVIEW && activeReview != null) {
            state = State.REVIEW_READY
            renderCurrentState()
        } else if (aiPanelView != null) {
            state = State.MODE_PICKER
            renderCurrentState()
        } else {
            dismissToIdle(notifyHost = true)
        }
    }

    fun onDismissClicked() {
        cancelIdleWritingCheck(clearBadge = true)
        requestToken.incrementAndGet()
        panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = true)
    }

    /**
     * Called on ALL IME lifecycle transitions: `onStartInput`, `onStartInputView`,
     * `onFinishInputView`, `onWindowHidden`, and `onDestroy`.
     */
    fun onLifecycleSessionReset() {
        cancelIdleWritingCheck(clearBadge = true)
        lastIdleCheckedHash = null
        cachedIdleReview = null
        reviewSession = null
        activeTab = PanelTab.REWRITE
        requestToken.incrementAndGet()
        panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = false)
    }

    fun cancelIdleWritingCheck(clearBadge: Boolean = true) {
        host.removeUiThreadCallbacks(idleDebounceRunnable)
        idleRequestToken.incrementAndGet()
        bridgeProvider().cancelIdleReview()
        if (clearBadge) {
            stripView?.setWritingReviewBadge(0, null)
        }
    }

    fun onUserTypingActivity() {
        if (state != State.IDLE) return
        host.removeUiThreadCallbacks(idleDebounceRunnable)
        if (!host.isIdleWritingCheckEnabled() || host.isVoiceOverlayActive() || securityBlockMessage() != null) {
            return
        }
        host.postDelayedToUiThread(idleDebounceRunnable, IDLE_DEBOUNCE_MS)
    }

    private fun runIdleWritingCheckIfEligible() {
        if (state != State.IDLE) return
        if (!host.isIdleWritingCheckEnabled()) return
        if (host.isVoiceOverlayActive()) return
        if (securityBlockMessage() != null) return
        val bridge = bridgeProvider()
        if (!bridge.isStructuredReviewAvailable()) return

        // Never disturb an active text selection or commit composing spans during idle checks.
        if (!host.getSelectedText().isNullOrEmpty()) return
        val before = host.getTextBeforeCursor(KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS)
        val after = host.getTextAfterCursor(KeyboardAiPolishTargetExtractor.MAX_AFTER_CURSOR_CHARS)
        val target = KeyboardAiPolishTargetExtractor.extract(null, before, after) as? PolishTarget.Surrounding ?: return
        val candidateText = target.originalText.trim()
        val nonWsCount = candidateText.count { !it.isWhitespace() }
        val wordCount = candidateText.split(WHITESPACE_REGEX).count { token -> token.any { it.isLetterOrDigit() } }
        if (nonWsCount < MIN_IDLE_NON_WS_CHARS || wordCount < MIN_IDLE_WORDS) return

        val normalizedHash = computeNormalizedHash(candidateText)
        if (normalizedHash == lastIdleCheckedHash) {
            val cached = cachedIdleReview
            if (cached != null && cached.hash == normalizedHash && cached.suggestions.isNotEmpty()) {
                stripView?.setWritingReviewBadge(cached.suggestions.size) { onIdleBadgeTapped() }
            }
            return
        }

        val token = idleRequestToken.incrementAndGet()
        bridge.reviewText(
            text = candidateText,
            localeTag = host.currentLocaleTag(),
            isBackground = true,
            onStatus = {},
            onComplete = { result ->
                host.postToUiThread {
                    handleIdleReviewResult(token, normalizedHash, target, result)
                }
            },
        )
    }

    private fun handleIdleReviewResult(
        token: Long,
        normalizedHash: String,
        target: PolishTarget.Surrounding,
        result: WritingReviewResult,
    ) {
        if (idleRequestToken.get() != token ||
            state != State.IDLE ||
            !host.isIdleWritingCheckEnabled() ||
            host.isVoiceOverlayActive() ||
            securityBlockMessage() != null
        ) {
            return
        }
        when (result) {
            is WritingReviewResult.Success -> {
                if (!host.getSelectedText().isNullOrEmpty()) return
                val liveBefore = host.getTextBeforeCursor(KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS)
                val liveAfter = host.getTextAfterCursor(KeyboardAiPolishTargetExtractor.MAX_AFTER_CURSOR_CHARS)
                val liveTarget = KeyboardAiPolishTargetExtractor.extract(null, liveBefore, liveAfter) as? PolishTarget.Surrounding
                    ?: return
                val liveHash = computeNormalizedHash(liveTarget.originalText.trim())
                if (liveHash != normalizedHash) return

                lastIdleCheckedHash = normalizedHash
                if (result.suggestions.isNotEmpty()) {
                    cachedIdleReview = CachedIdleReview(
                        hash = normalizedHash,
                        sourceText = result.sourceText.ifBlank { target.originalText },
                        target = liveTarget,
                        suggestions = result.suggestions.toList(),
                        providerLabel = result.providerLabel,
                    )
                    stripView?.setWritingReviewBadge(result.suggestions.size) { onIdleBadgeTapped() }
                } else {
                    cachedIdleReview = null
                    stripView?.setWritingReviewBadge(0, null)
                }
            }
            is WritingReviewResult.Failure,
            is WritingReviewResult.Cancelled -> {
                stripView?.setWritingReviewBadge(0, null)
            }
        }
    }

    /**
     * Forwarded from `LatinIME.onUpdateSelection`.
     * Self-edit callbacks triggered by our own Apply/Undo/Highlight are safely ignored so `APPLIED`,
     * `REVIEW_READY`, and Undo remain visible; external cursor/selection moves while `RUNNING`
     * cancel cleanly, and external selection moves while `IDLE` cancel idle writing checks.
     */
    @JvmOverloads
    fun onSelectionUpdated(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        isExpectedTypingUpdate: Boolean = false,
    ) {
        if (newSelStart == oldSelStart && newSelEnd == oldSelEnd) return
        if (pendingSelfEditSelectionUpdates > 0) {
            val target = lastSelfSelectionTarget
            if (target != null && newSelStart == target.first && newSelEnd == target.last) {
                pendingSelfEditSelectionUpdates = 0
                lastSelfSelectionTarget = null
            } else {
                pendingSelfEditSelectionUpdates--
                if (pendingSelfEditSelectionUpdates == 0) {
                    lastSelfSelectionTarget = null
                }
            }
            return
        }
        if (state == State.IDLE) {
            if (!isExpectedTypingUpdate) {
                cancelIdleWritingCheck(clearBadge = true)
            }
            return
        }
        if (state == State.RUNNING) {
            val reqToken = requestToken.incrementAndGet()
            activeRequestToken = reqToken
            bridgeProvider().cancel()
            showStatus(
                reqToken,
                str(R.string.kb_ai_polish_selection_changed, "Selection changed"),
                keepAnchor = sessionAnchor?.hasApplied == true,
            )
            return
        }
        if (state == State.REVIEW_READY) {
            reviewSession?.activeSpanHighlighted = false
        }
    }

    /**
     * Dismisses cleanly when the user types an ordinary key, or cancels an in-flight polish /
     * idle check without swallowing the user's keystroke.
     */
    fun onUserKeyEvent(keyCode: Int) {
        if (keyCode == KeyCode.AI_POLISH) return
        cachedIdleReview = null
        cancelIdleWritingCheck(clearBadge = true)
        if (state == State.IDLE) return
        requestToken.incrementAndGet()
        panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = false)
    }

    private inline fun performSelfEdit(expectedTarget: IntRange? = null, block: () -> Boolean): Boolean {
        pendingSelfEditSelectionUpdates++
        lastSelfSelectionTarget = expectedTarget
        val ok = try {
            block()
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            pendingSelfEditSelectionUpdates = (pendingSelfEditSelectionUpdates - 1).coerceAtLeast(0)
            if (pendingSelfEditSelectionUpdates == 0) {
                lastSelfSelectionTarget = null
            }
        }
        return ok
    }

    private fun extractFreshTargetOrNull(): PolishTarget? = extractFreshTargetWithBeforeLen()?.first

    private fun extractFreshTargetWithBeforeLen(): Pair<PolishTarget, Int>? {
        val selected = host.getSelectedText()
        if (!selected.isNullOrEmpty()) {
            // Whitespace-only selection MUST return Nothing to polish instead of falling through to Surrounding.
            if (selected.isBlank()) return null
            val target = KeyboardAiPolishTargetExtractor.extract(selected, null, null) ?: return null
            return target to 0
        }
        val before = host.getTextBeforeCursor(KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS)
        val after = host.getTextAfterCursor(KeyboardAiPolishTargetExtractor.MAX_AFTER_CURSOR_CHARS)
        val target = KeyboardAiPolishTargetExtractor.extract(null, before, after) ?: return null
        val beforeLen = before?.length?.coerceAtMost(KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS) ?: 0
        return target to beforeLen
    }

    private fun resolveSourceStartInEditor(target: PolishTarget, beforeLen: Int): Int? {
        val selRange = host.getSelectionRange() ?: return null
        return when (target) {
            is PolishTarget.Selection -> {
                if ((selRange.last - selRange.first) == target.originalText.length) selRange.first else null
            }
            is PolishTarget.Surrounding -> {
                if (selRange.first != selRange.last) return null
                val reliable = beforeLen >= KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS ||
                    beforeLen == selRange.first
                if (!reliable) return null
                val candidate = selRange.first + target.leadingWhitespace.length - target.deleteBeforeCount
                if (candidate >= 0) candidate else null
            }
        }
    }

    private fun formatRawSpanForAnchor(anchor: PolishSessionAnchor, updatedText: String): String =
        when (val initial = anchor.initialTarget) {
            is PolishTarget.Surrounding -> initial.formatReplacement(updatedText)
            is PolishTarget.Selection -> preserveOuterWhitespace(initial.originalText, updatedText)
        }

    private fun createAnchor(panelSession: Long, target: PolishTarget): PolishSessionAnchor {
        val rawSpan = when (target) {
            is PolishTarget.Selection -> target.originalText
            is PolishTarget.Surrounding -> target.expectedSpanText
        }
        return PolishSessionAnchor(
            panelSession = panelSession,
            initialTarget = target,
            originalSourceText = target.originalText,
            originalRawSpan = rawSpan,
        )
    }

    private fun handlePolishResult(reqToken: Long, anchor: PolishSessionAnchor, result: PolishResult) {
        if (requestToken.get() != reqToken || panelSessionToken.get() != anchor.panelSession) return
        when (result) {
            is PolishResult.Cancelled -> {
                if (anchor.hasApplied) {
                    statusMessage = str(R.string.kb_ai_polish_applied, "Applied")
                    state = State.APPLIED
                    renderCurrentState()
                } else {
                    dismissToIdle(notifyHost = true)
                }
            }
            is PolishResult.Failure -> {
                showOpenSettings = !bridgeProvider().isAvailable()
                showStatus(
                    reqToken,
                    result.userMessage.ifBlank { "AI Polish failed" },
                    keepAnchor = anchor.hasApplied,
                )
            }
            is PolishResult.Success -> {
                val trimmed = result.polishedText.trim()
                if (trimmed.isEmpty()) {
                    showStatus(reqToken, "AI Polish returned empty text", keepAnchor = anchor.hasApplied)
                    return
                }
                val replacement = when (val initial = anchor.initialTarget) {
                    is PolishTarget.Surrounding -> initial.formatReplacement(trimmed)
                    is PolishTarget.Selection -> preserveOuterWhitespace(initial.originalText, trimmed)
                }
                sessionAnchor = anchor
                pendingPreviewText = trimmed
                pendingReplacement = replacement
                lastProviderLabel = result.providerLabel ?: if (result.usedLocalModel) "On-device" else null
                state = State.PREVIEW_READY
                renderCurrentState()
            }
        }
    }

    private fun showStatus(reqToken: Long, message: String, keepAnchor: Boolean) {
        if (requestToken.get() != reqToken) return
        pendingPreviewText = null
        pendingReplacement = null
        if (!keepAnchor) {
            sessionAnchor = null
            selectedMode = null
            lastAppliedPreviewText = ""
        }
        statusMessage = message
        state = State.STATUS
        renderCurrentState()
    }

    private fun dismissToIdle(notifyHost: Boolean) {
        val wasActive = state != State.IDLE
        clearSessionData()
        statusMessage = ""
        state = State.IDLE
        stripView?.setAiPolishOverlayView(null)
        if (aiPanelView != null) {
            host.onDismissAiPanel()
        }
        if (notifyHost && wasActive) {
            host.onStripDismissed()
        }
    }

    private fun clearSessionData() {
        sessionAnchor = null
        reviewSession = null
        selectedMode = null
        pendingPreviewText = null
        pendingReplacement = null
        lastAppliedPreviewText = ""
        lastProviderLabel = null
        isSecurityBlocked = false
        showOpenSettings = false
        showJumpToRewrite = false
        pendingSelfEditSelectionUpdates = 0
        lastSelfSelectionTarget = null
    }

    private fun renderCurrentState() {
        val panel = aiPanelView
        if (panel != null) {
            stripView?.setAiPolishOverlayView(null)
            if (state == State.IDLE) return
            val engineInfo = if (isSecurityBlocked) {
                AiPolishEngineInfo(isAvailable = false, providerLabel = "Protected")
            } else {
                bridgeProvider().engineInfo()
            }
            val currentReview = reviewSession?.takeIf { it.panelSession == activePanelSession }
            val suggestions = currentReview?.remainingSuggestions?.toList().orEmpty()
            val reviewBadgeCount = currentReview?.remainingSuggestions?.size
                ?: cachedIdleReview?.suggestions?.size
                ?: 0
            panel.render(
                KeyboardAiPanelView.UiModel(
                    state = state,
                    selectedMode = selectedMode,
                    engineInfo = engineInfo,
                    engineStatus = latestEngineStatus,
                    statusMessage = statusMessage,
                    previewText = pendingPreviewText.orEmpty(),
                    appliedText = lastAppliedPreviewText,
                    providerLabel = currentReview?.providerLabel ?: lastProviderLabel,
                    canUndoToOriginal = canUndoToOriginal(),
                    isSecurityBlocked = isSecurityBlocked,
                    showOpenSettings = showOpenSettings && !isSecurityBlocked,
                    activeTab = activeTab,
                    reviewSuggestions = suggestions,
                    reviewIndex = currentReview?.currentIndex ?: 0,
                    reviewBadgeCount = reviewBadgeCount,
                    isSurgicalHighlightVerified = currentReview?.surgicalSelectionVerified ?: true,
                    showJumpToRewrite = showJumpToRewrite && !isSecurityBlocked,
                ),
            )
            return
        }

        val strip = stripView ?: return
        if (state == State.IDLE) {
            strip.setAiPolishOverlayView(null)
            return
        }
        val content = buildOverlayView(strip)
        strip.setAiPolishOverlayView(content)
    }

    private fun buildOverlayView(strip: SuggestionStripView): View {
        val context = strip.context
        val density = context.resources.displayMetrics.density
        val settingsValues = Settings.getValues()
        val colors = settingsValues?.mColors
        val compact = settingsValues != null &&
            (settingsValues.mOneHandedModeEnabled || (settingsValues.mIsFloatingKeyboard && !settingsValues.mIsFullFloatKeyboard))
        val isHighContrast = (colors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        val stripBg = colors?.get(ColorType.STRIP_BACKGROUND) ?: 0xFF1E222A.toInt()
        val preferredText = colors?.get(ColorType.SUGGESTED_WORD) ?: Color.WHITE
        val labelColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(preferredText, stripBg)
        val accentColor = colors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) ?: 0xFF2563EB.toInt()
        val badgeColor = colors?.getToolbarIconBadgeColor()
            ?: if (isHighContrast) colors?.get(ColorType.KEY_BACKGROUND) ?: Color.BLACK
            else ColorUtils.blendARGB(ColorUtils.setAlphaComponent(stripBg, 0xFF), labelColor, 0.14f)

        val primaryBg = if (isHighContrast) badgeColor else ColorUtils.setAlphaComponent(accentColor, 0xFF)
        val primaryText = if (isHighContrast) {
            KeyboardOverflowPanelView.resolveContrastSafeTextColor(accentColor, badgeColor)
        } else {
            KeyboardOverflowPanelView.bestBlackOrWhiteOn(primaryBg)
        }
        val secondaryBg = if (isHighContrast) {
            badgeColor
        } else {
            ColorUtils.blendARGB(ColorUtils.setAlphaComponent(stripBg, 0xFF), labelColor, 0.14f)
        }
        val secondaryText = KeyboardOverflowPanelView.resolveContrastSafeTextColor(labelColor, secondaryBg)

        val textSp = if (compact) 11.5f else 12.5f
        val pillPadH = ((if (compact) 7f else 10f) * density).toInt()
        val pillPadV = ((if (compact) 3f else 4f) * density).toInt()
        val pillHeight = ((if (compact) 26f else 30f) * density).toInt()
        val gapPx = ((if (compact) 4f else 6f) * density).toInt()
        val cornerRadiusPx = 13f * density

        fun makePillDrawable(fill: Int, strokeColor: Int, strokeDp: Float): StateListDrawable {
            val strokePx = if (strokeDp > 0f) (strokeDp * density).toInt().coerceAtLeast(1) else 0
            val pressedFill = if (ColorUtils.calculateLuminance(fill) < 0.35) {
                ColorUtils.blendARGB(fill, Color.WHITE, 0.18f)
            } else {
                ColorUtils.blendARGB(fill, Color.BLACK, 0.14f)
            }
            val normal = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(fill)
                if (strokePx > 0) setStroke(strokePx, strokeColor)
            }
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(pressedFill)
                if (strokePx > 0) setStroke(strokePx, strokeColor)
            }
            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressed)
                addState(intArrayOf(), normal)
            }
        }

        fun makePillButton(
            id: Int,
            label: String,
            primary: Boolean,
            marginEndPx: Int = gapPx,
            onClick: () -> Unit,
        ): TextView {
            val bgFill = if (primary) primaryBg else secondaryBg
            val fgColor = if (primary) primaryText else secondaryText
            return TextView(context).apply {
                this.id = id
                text = label
                setTextColor(fgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                if (primary) setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                gravity = Gravity.CENTER
                setPadding(pillPadH, pillPadV, pillPadH, pillPadV)
                background = makePillDrawable(
                    fill = bgFill,
                    strokeColor = if (isHighContrast) fgColor else Color.TRANSPARENT,
                    strokeDp = if (isHighContrast) 1.1f else 0f,
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    pillHeight,
                ).apply {
                    marginEnd = marginEndPx
                }
                setOnClickListener { view ->
                    performClickHaptic(view)
                    onClick()
                }
            }
        }

        fun makeCloseButton(): ImageButton {
            val sizePx = ((if (compact) 28f else 32f) * density).toInt()
            val padPx = ((if (compact) 5f else 6f) * density).toInt()
            return ImageButton(context, null, 0).apply {
                id = R.id.kb_ai_polish_close_btn
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(padPx, padPx, padPx, padPx)
                contentDescription = str(R.string.kb_ai_polish_close, "Close AI Polish")
                background = makePillDrawable(
                    fill = secondaryBg,
                    strokeColor = if (isHighContrast) secondaryText else Color.TRANSPARENT,
                    strokeDp = if (isHighContrast) 1f else 0f,
                )
                val icon = ContextCompat.getDrawable(context, R.drawable.kb_ic_close)?.mutate()
                icon?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    secondaryText,
                    BlendModeCompat.SRC_IN,
                )
                setImageDrawable(icon)
                setOnClickListener { view ->
                    performClickHaptic(view)
                    onDismissClicked()
                }
            }
        }

        val root = LinearLayout(context).apply {
            id = R.id.kb_ai_polish_strip
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            setPadding((2f * density).toInt(), 0, (2f * density).toInt(), 0)
        }

        when (state) {
            State.MODE_PICKER -> {
                val scroll = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isFillViewport = false
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                val modeRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        Gravity.CENTER_VERTICAL,
                    )
                }
                modeRow.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_mode_fix_btn,
                        label = str(R.string.kb_ai_polish_mode_fix, "Fix"),
                        primary = false,
                    ) { onModeSelected(PolishMode.FIX) },
                )
                modeRow.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_mode_clean_btn,
                        label = str(R.string.kb_ai_polish_mode_clean, "Clean"),
                        primary = false,
                    ) { onModeSelected(PolishMode.CLEAN) },
                )
                modeRow.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_mode_shorter_btn,
                        label = str(R.string.kb_ai_polish_mode_shorter, "Shorter"),
                        primary = false,
                    ) { onModeSelected(PolishMode.SHORTER) },
                )
                modeRow.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_mode_formal_btn,
                        label = str(R.string.kb_ai_polish_mode_formal, "Formal"),
                        primary = false,
                    ) { onModeSelected(PolishMode.FORMAL) },
                )
                modeRow.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_mode_casual_btn,
                        label = str(R.string.kb_ai_polish_mode_casual, "Casual"),
                        primary = false,
                    ) { onModeSelected(PolishMode.CASUAL) },
                )
                modeRow.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_mode_confident_btn,
                        label = str(R.string.kb_ai_polish_mode_confident, "Confident"),
                        primary = false,
                    ) { onModeSelected(PolishMode.CONFIDENT) },
                )
                modeRow.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_mode_warm_btn,
                        label = str(R.string.kb_ai_polish_mode_warm, "Warm"),
                        primary = false,
                        marginEndPx = 0,
                    ) { onModeSelected(PolishMode.WARM) },
                )
                scroll.addView(modeRow)
                root.addView(scroll)
                root.addView(makeCloseButton())
            }

            State.RUNNING -> {
                val spinnerSize = ((if (compact) 16f else 18f) * density).toInt()
                val progress = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                    id = R.id.kb_ai_polish_progress
                    isIndeterminate = true
                    indeterminateDrawable?.mutate()?.colorFilter =
                        BlendModeColorFilterCompat.createBlendModeColorFilterCompat(accentColor, BlendModeCompat.SRC_IN)
                    layoutParams = LinearLayout.LayoutParams(spinnerSize, spinnerSize).apply {
                        marginEnd = gapPx
                    }
                }
                val label = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = statusMessage.ifBlank { str(R.string.kb_ai_polish_running, "Polishing…") }
                    setTextColor(labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                root.addView(progress)
                root.addView(label)
                root.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_cancel_btn,
                        label = str(R.string.kb_ai_polish_cancel, "Cancel"),
                        primary = false,
                        marginEndPx = 0,
                    ) { onCancelRunningClicked() },
                )
            }

            State.PREVIEW_READY -> {
                val preview = TextView(context).apply {
                    id = R.id.kb_ai_polish_preview_text
                    text = pendingPreviewText.orEmpty().replace('\n', ' ')
                    setTextColor(labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                root.addView(preview)
                root.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_apply_btn,
                        label = str(R.string.kb_ai_polish_apply, "Apply"),
                        primary = true,
                    ) { onApplyClicked() },
                )
                root.addView(makeCloseButton())
            }

            State.APPLIED -> {
                val appliedLabel = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = str(R.string.kb_ai_polish_applied, "Applied")
                    setTextColor(labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                root.addView(appliedLabel)
                root.addView(
                    makePillButton(
                        id = R.id.kb_ai_polish_undo_btn,
                        label = str(R.string.kb_ai_polish_undo, "Undo"),
                        primary = false,
                    ) { onUndoClicked() },
                )
                root.addView(makeCloseButton())
            }

            State.REVIEW_READY -> {
                val activeSuggestion = reviewSession?.let { s ->
                    s.remainingSuggestions.getOrNull(s.currentIndex)
                }
                val reviewLabel = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = activeSuggestion?.replacementText
                        ?: str(R.string.kb_ai_review_all_clear, "Looks great • No writing issues found")
                    setTextColor(labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                root.addView(reviewLabel)
                if (activeSuggestion != null) {
                    root.addView(
                        makePillButton(
                            id = R.id.kb_ai_review_accept_btn,
                            label = str(R.string.kb_ai_polish_apply, "Apply"),
                            primary = true,
                        ) { onReviewAcceptClicked() },
                    )
                }
                root.addView(makeCloseButton())
            }

            State.STATUS -> {
                val msg = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = statusMessage
                    setTextColor(labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                root.addView(msg)
                root.addView(makeCloseButton())
            }

            State.IDLE -> Unit
        }

        return root
    }

    private fun performClickHaptic(view: View) {
        runCatching {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
        }
    }

    private fun str(@StringRes resId: Int, fallback: String): String {
        val ctx: Context = aiPanelView?.context ?: stripView?.context ?: return fallback
        return runCatching { ctx.getString(resId) }.getOrDefault(fallback)
    }

    companion object {
        const val IDLE_DEBOUNCE_MS = 2_700L
        const val MIN_IDLE_WORDS = 4
        const val MIN_IDLE_NON_WS_CHARS = 18

        private val WHITESPACE_REGEX = Regex("\\s+")

        internal fun computeNormalizedHash(text: String): String {
            val normalized = text.trim().replace(WHITESPACE_REGEX, " ")
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            return sb.toString()
        }

        internal fun preserveOuterWhitespace(original: String, polishedTrimmed: String): String {
            val firstNonWs = original.indexOfFirst { !it.isWhitespace() }
            if (firstNonWs < 0) return polishedTrimmed
            val lastNonWs = original.indexOfLast { !it.isWhitespace() }
            val leading = original.substring(0, firstNonWs)
            val trailing = original.substring(lastNonWs + 1)
            return leading + polishedTrimmed + trailing
        }
    }
}
