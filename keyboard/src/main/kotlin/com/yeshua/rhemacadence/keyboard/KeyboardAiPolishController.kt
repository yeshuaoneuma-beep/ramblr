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
    enum class State {
        IDLE,
        MODE_PICKER,
        RUNNING,
        PREVIEW_READY,
        APPLIED,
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
        var currentAppliedSpan: String? = null,
        var restoredViaUndo: Boolean = false,
    )

    private val requestToken = AtomicLong(0L)
    private val panelSessionToken = AtomicLong(0L)

    private var stripView: SuggestionStripView? = null
    private var aiPanelView: KeyboardAiPanelView? = null

    var state: State = State.IDLE
        private set

    private var activeRequestToken: Long = 0L
    private var activePanelSession: Long = 0L
    private var selectedMode: PolishMode? = null
    private var sessionAnchor: PolishSessionAnchor? = null
    private var pendingPreviewText: String? = null
    private var pendingReplacement: String? = null
    private var lastAppliedPreviewText: String = ""
    private var lastProviderLabel: String? = null
    private var statusMessage: String = ""
    private var isSecurityBlocked: Boolean = false
    private var showOpenSettings: Boolean = false
    private var expectingSelfEditSelectionUpdate: Boolean = false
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

        val reqToken = requestToken.incrementAndGet()
        val panelToken = panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        clearSessionData()
        activeRequestToken = reqToken
        activePanelSession = panelToken

        // Security guardrail: refuse BEFORE touching InputConnection or warming up any engine.
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            isSecurityBlocked = true
            showOpenSettings = false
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
        state = State.MODE_PICKER
        renderCurrentState()
        if (aiPanelView != null) {
            host.onShowAiPanel()
        }
    }

    fun onModeSelected(mode: PolishMode) {
        val reqToken = requestToken.incrementAndGet()
        bridgeProvider().cancel()
        expectingSelfEditSelectionUpdate = false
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
            showStatus(reqToken, blockedMsg, keepAnchor = false)
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isAvailable()) {
            isSecurityBlocked = false
            showOpenSettings = true
            showStatus(
                reqToken,
                bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
                keepAnchor = false,
            )
            return
        }

        isSecurityBlocked = false
        showOpenSettings = false

        // Composing-text safety: commit active composing span BEFORE reading target text.
        host.finishComposingText()

        val existingAnchor = sessionAnchor?.takeIf { it.panelSession == activePanelSession }
        val anchor: PolishSessionAnchor = when {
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
        anchor.currentAppliedSpan = null
        anchor.restoredViaUndo = true
        pendingPreviewText = null
        pendingReplacement = null
        lastAppliedPreviewText = ""
        selectedMode = null

        if (aiPanelView != null) {
            state = State.MODE_PICKER
            renderCurrentState()
        } else {
            dismissToIdle(notifyHost = true)
        }
    }

    fun onDismissClicked() {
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
        requestToken.incrementAndGet()
        panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = false)
    }

    /**
     * Forwarded from `LatinIME.onUpdateSelection`.
     * Self-edit callbacks triggered by our own Apply/Undo are safely ignored so `APPLIED` and
     * Undo remain visible; external cursor/selection moves while `RUNNING` cancel cleanly.
     */
    fun onSelectionUpdated(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int) {
        if (state == State.IDLE) return
        if (newSelStart == oldSelStart && newSelEnd == oldSelEnd) return
        if (expectingSelfEditSelectionUpdate) {
            expectingSelfEditSelectionUpdate = false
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
        }
    }

    /**
     * Dismisses cleanly when the user types an ordinary key, or cancels an in-flight polish
     * without swallowing the user's keystroke.
     */
    fun onUserKeyEvent(keyCode: Int) {
        if (state == State.IDLE) return
        if (keyCode == KeyCode.AI_POLISH) return
        requestToken.incrementAndGet()
        panelSessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = false)
    }

    private inline fun performSelfEdit(block: () -> Boolean): Boolean {
        expectingSelfEditSelectionUpdate = true
        val ok = try {
            block()
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            expectingSelfEditSelectionUpdate = false
        }
        return ok
    }

    private fun extractFreshTargetOrNull(): PolishTarget? {
        val selected = host.getSelectedText()
        if (!selected.isNullOrEmpty()) {
            // Whitespace-only selection MUST return Nothing to polish instead of falling through to Surrounding.
            if (selected.isBlank()) return null
            return KeyboardAiPolishTargetExtractor.extract(selected, null, null)
        }
        val before = host.getTextBeforeCursor(KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS)
        val after = host.getTextAfterCursor(KeyboardAiPolishTargetExtractor.MAX_AFTER_CURSOR_CHARS)
        return KeyboardAiPolishTargetExtractor.extract(null, before, after)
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
        selectedMode = null
        pendingPreviewText = null
        pendingReplacement = null
        lastAppliedPreviewText = ""
        lastProviderLabel = null
        isSecurityBlocked = false
        showOpenSettings = false
        expectingSelfEditSelectionUpdate = false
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
            panel.render(
                KeyboardAiPanelView.UiModel(
                    state = state,
                    selectedMode = selectedMode,
                    engineInfo = engineInfo,
                    engineStatus = latestEngineStatus,
                    statusMessage = statusMessage,
                    previewText = pendingPreviewText.orEmpty(),
                    appliedText = lastAppliedPreviewText,
                    providerLabel = lastProviderLabel,
                    canUndoToOriginal = canUndoToOriginal(),
                    isSecurityBlocked = isSecurityBlocked,
                    showOpenSettings = showOpenSettings && !isSecurityBlocked,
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
                        marginEndPx = 0,
                    ) { onModeSelected(PolishMode.CASUAL) },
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
