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

private val LEADING_SPACE_BLOCKED_BEFORE = setOf('(', '[', '{', '"', '\'', '\u201C', '\u2018', '\n')
private val LEADING_SPACE_BLOCKED_FIRST = setOf(',', '.', '!', '?', ';', ':', ')', ']', '}')

/**
 * Pure helper determining whether dictated text needs a single leading space to separate it from
 * the character immediately before the cursor.
 */
internal fun computeSmartLeadingSpace(charBeforeCursor: Char?, textToCommit: String): String {
    if (charBeforeCursor == null) return ""
    if (charBeforeCursor.isWhitespace() || charBeforeCursor in LEADING_SPACE_BLOCKED_BEFORE) return ""
    val first = textToCommit.firstOrNull() ?: return ""
    if (first.isWhitespace() || first in LEADING_SPACE_BLOCKED_FIRST) return ""
    return " "
}

/**
 * Inline One UI voice dictation controller hosted in [SuggestionStripView]'s `commandCenterSlot`.
 *
 * Security & lifecycle guarantees:
 * - Hard-blocks voice dictation, continue, finish, keep-live, and use-batch actions in sensitive
 *   editors ([KeyboardSensitiveFieldGuard.isSensitiveEditor]) and incognito mode
 *   (`Settings.getValues()?.mIncognitoModeEnabled == true`) BEFORE crossing the bridge or touching
 *   [android.view.inputmethod.InputConnection].
 * - Captures a monotonic `voiceSessionToken` + editor identity (`packageName`, `fieldId`, `inputType`)
 *   at dictation start and re-verifies S1 + session token + active editor before committing text.
 * - Inserts smart leading space when dictating after existing non-whitespace text, tracking the exact
 *   committed span for `"Polished • Raw"` 1-tap undo with stale-text verification.
 * - Reuses active dictation views in place across 20 Hz audioLevel ticks and
 *   `RECORDING -> TRANSCRIBING -> CLEANING` transitions without rebuilding the view tree or
 *   restarting animators.
 * - Cancels active dictation and invalidates `voiceSessionToken` immediately on hide, destroy, or
 *   editor switch so mic, lease, and dictated text never leak across apps.
 */
class KeyboardVoiceController @JvmOverloads constructor(
    private val host: EditorHost,
    private val bridgeProvider: () -> RhemaKeyboardBridge = { RhemaKeyboardBridgeRegistry.get() },
) : KeyboardVoiceHost {

    interface EditorHost {
        fun currentEditorInfo(): EditorInfo?
        fun finishComposingText()
        fun commitText(text: CharSequence): Boolean
        fun getSelectedText(): CharSequence?
        fun getTextBeforeCursor(maxChars: Int): CharSequence?
        fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean
        fun postToUiThread(action: Runnable)
        fun onVoiceStripDismissed() {}
    }

    private data class EditorIdentity(
        val packageName: String?,
        val fieldId: Int,
        val inputType: Int,
    )

    private data class RawUndoRecord(
        val token: Long,
        val committedText: String,
        val rawText: String,
    )

    private data class ActiveDictationViews(
        val strip: SuggestionStripView,
        val root: LinearLayout,
        val waveform: KeyboardVoiceWaveformView,
        val textScroll: HorizontalScrollView,
        val statusText: TextView,
        val stopContainer: FrameLayout,
        val ringView: KeyboardVoiceRingView,
        val stopGlyph: View,
        val cancelBtn: ImageButton,
        val localePill: TextView?,
        val isDualRow: Boolean,
        val compact: Boolean,
        val stripBg: Int,
        val isHighContrast: Boolean,
        val recordingColor: Int,
        val disconnectedColor: Int,
        val processingColor: Int,
    )

    private val voiceSessionToken = AtomicLong(0L)
    private var stripView: SuggestionStripView? = null
    private var activeDictationViews: ActiveDictationViews? = null

    var uiState: VoiceDictationUiState = VoiceDictationUiState()
        private set

    private var activeSessionToken: Long = 0L
    private var capturedEditor: EditorIdentity? = null
    private var pendingRawUndo: RawUndoRecord? = null

    fun attachSuggestionStripView(view: SuggestionStripView?) {
        if (stripView !== view) {
            clearActiveDictationViews()
        }
        stripView = view
        if (view != null) {
            if (isStripPriorityActive()) {
                renderCurrentState()
            } else if (view.isVoiceOverlayActive()) {
                view.setVoiceOverlayView(null)
                view.setVoiceRow1OverlayView(null)
            }
        }
    }

    fun isStripPriorityActive(): Boolean =
        uiState.phase != VoiceDictationPhase.IDLE || pendingRawUndo != null

    fun isVoiceOccupyingPredictionSlot(): Boolean {
        if (!isStripPriorityActive()) return false
        if (stripView?.isDualRowModeActive() == true) {
            return uiState.phase == VoiceDictationPhase.IDLE && pendingRawUndo != null
        }
        return true
    }

    fun isDictationActive(): Boolean =
        uiState.phase == VoiceDictationPhase.RECORDING ||
            uiState.phase == VoiceDictationPhase.TRANSCRIBING ||
            uiState.phase == VoiceDictationPhase.CLEANING ||
            uiState.phase == VoiceDictationPhase.LIVE_PAUSED ||
            uiState.phase == VoiceDictationPhase.LIVE_RECONCILIATION

    fun currentSessionToken(): Long = voiceSessionToken.get()

    override fun isSensitiveOrIncognitoEditor(): Boolean {
        if (Settings.getValues()?.mIncognitoModeEnabled == true) return true
        return KeyboardSensitiveFieldGuard.isSensitiveEditor(host.currentEditorInfo())
    }

    override fun currentEditorPackageName(): String? = host.currentEditorInfo()?.packageName

    private fun securityBlockMessage(): String? {
        if (Settings.getValues()?.mIncognitoModeEnabled == true) {
            return str(R.string.kb_voice_incognito_blocked, "Voice disabled in incognito mode")
        }
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(host.currentEditorInfo())) {
            return str(R.string.kb_voice_sensitive_blocked, "Voice disabled in sensitive fields")
        }
        return null
    }

    private fun handleSecurityBlock(blockedMsg: String, cancelBridgeIfActive: Boolean) {
        if (cancelBridgeIfActive && isDictationActive()) {
            bridgeProvider().onVoiceCancelRequested()
        }
        clearActiveDictationViews()
        voiceSessionToken.incrementAndGet()
        activeSessionToken = 0L
        capturedEditor = null
        pendingRawUndo = null
        uiState = VoiceDictationUiState(
            phase = VoiceDictationPhase.STATUS,
            statusText = blockedMsg,
            isError = true,
        )
        renderCurrentState()
    }

    private fun captureEditorIdentity(info: EditorInfo?): EditorIdentity? {
        if (info == null) return null
        return EditorIdentity(
            packageName = info.packageName,
            fieldId = info.fieldId,
            inputType = info.inputType,
        )
    }

    fun onVoiceKeyTapped() {
        // S1 guardrail: check sensitive/incognito FIRST, before crossing the bridge.
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            handleSecurityBlock(blockedMsg, cancelBridgeIfActive = true)
            return
        }

        // If already recording, a second voice tap stops recording (keeps the active session token).
        if (uiState.phase == VoiceDictationPhase.RECORDING) {
            bridgeProvider().onVoiceKeyTapped()
            return
        }

        // Tapping voice key while Live is paused resumes Continue Live cleanly.
        if (uiState.phase == VoiceDictationPhase.LIVE_PAUSED) {
            onContinueLiveClicked()
            return
        }

        // Ignore duplicate taps while transcribing, cleaning, or reconciling.
        if (uiState.phase == VoiceDictationPhase.TRANSCRIBING ||
            uiState.phase == VoiceDictationPhase.CLEANING ||
            uiState.phase == VoiceDictationPhase.LIVE_RECONCILIATION
        ) {
            return
        }

        // Starting a fresh dictation session.
        pendingRawUndo = null
        activeSessionToken = voiceSessionToken.incrementAndGet()
        capturedEditor = captureEditorIdentity(host.currentEditorInfo())
        bridgeProvider().onVoiceKeyTapped()
    }

    fun onContinueLiveClicked() {
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            handleSecurityBlock(blockedMsg, cancelBridgeIfActive = true)
            return
        }
        bridgeProvider().onVoiceContinueLiveRequested()
    }

    fun onFinishPausedClicked() {
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            handleSecurityBlock(blockedMsg, cancelBridgeIfActive = true)
            return
        }
        bridgeProvider().onVoiceFinishPausedRequested()
    }

    fun onKeepLiveClicked() {
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            handleSecurityBlock(blockedMsg, cancelBridgeIfActive = true)
            return
        }
        bridgeProvider().onVoiceKeepLiveRequested()
    }

    fun onUseBatchClicked() {
        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            handleSecurityBlock(blockedMsg, cancelBridgeIfActive = true)
            return
        }
        bridgeProvider().onVoiceUseBatchRequested()
    }

    fun onCancelClicked() {
        val wasActive = isDictationActive()
        voiceSessionToken.incrementAndGet()
        activeSessionToken = 0L
        capturedEditor = null
        pendingRawUndo = null
        if (wasActive) {
            bridgeProvider().onVoiceCancelRequested()
        }
        dismissToIdle(notifyHost = true)
    }

    fun onDismissClicked() {
        if (isDictationActive()) {
            onCancelClicked()
            return
        }
        pendingRawUndo = null
        dismissToIdle(notifyHost = true)
    }

    fun onUndoRawClicked() {
        val record = pendingRawUndo
        if (record == null || voiceSessionToken.get() != record.token) {
            pendingRawUndo = null
            dismissToIdle(notifyHost = true)
            return
        }

        val blockedMsg = securityBlockMessage()
        if (blockedMsg != null) {
            pendingRawUndo = null
            clearActiveDictationViews()
            uiState = VoiceDictationUiState(
                phase = VoiceDictationPhase.STATUS,
                statusText = blockedMsg,
                isError = true,
            )
            renderCurrentState()
            return
        }

        host.finishComposingText()

        if (!host.getSelectedText().isNullOrEmpty()) {
            pendingRawUndo = null
            clearActiveDictationViews()
            uiState = VoiceDictationUiState(
                phase = VoiceDictationPhase.STATUS,
                statusText = str(R.string.kb_ai_polish_text_changed, "Text changed"),
                isError = true,
            )
            renderCurrentState()
            return
        }

        val liveBefore = host.getTextBeforeCursor(record.committedText.length)?.toString().orEmpty()
        if (liveBefore != record.committedText) {
            pendingRawUndo = null
            clearActiveDictationViews()
            uiState = VoiceDictationUiState(
                phase = VoiceDictationPhase.STATUS,
                statusText = str(R.string.kb_ai_polish_text_changed, "Text changed"),
                isError = true,
            )
            renderCurrentState()
            return
        }

        val restoredOk = host.replaceSurrounding(record.committedText.length, 0, record.rawText)
        pendingRawUndo = null
        if (!restoredOk) {
            clearActiveDictationViews()
            uiState = VoiceDictationUiState(
                phase = VoiceDictationPhase.STATUS,
                statusText = str(R.string.kb_ai_polish_text_changed, "Text changed"),
                isError = true,
            )
            renderCurrentState()
            return
        }

        dismissToIdle(notifyHost = true)
    }

    override fun onVoiceStateChanged(state: VoiceDictationUiState) {
        host.postToUiThread {
            if (state.phase == VoiceDictationPhase.IDLE) {
                clearActiveDictationViews()
                uiState = state
                if (pendingRawUndo != null) {
                    renderCurrentState()
                } else {
                    stripView?.setVoiceOverlayView(null)
                    stripView?.setVoiceRow1OverlayView(null)
                    host.onVoiceStripDismissed()
                }
                return@postToUiThread
            }

            if (isSensitiveOrIncognitoEditor()) {
                if (isPhaseActive(state.phase)) {
                    bridgeProvider().onVoiceCancelRequested()
                }
                clearActiveDictationViews()
                voiceSessionToken.incrementAndGet()
                activeSessionToken = 0L
                capturedEditor = null
                pendingRawUndo = null
                uiState = VoiceDictationUiState(
                    phase = VoiceDictationPhase.STATUS,
                    statusText = securityBlockMessage() ?: str(R.string.kb_voice_sensitive_blocked, "Voice disabled in sensitive fields"),
                    isError = true,
                )
                renderCurrentState()
                return@postToUiThread
            }

            // Drop stale updates from cancelled/expired dictation sessions.
            if (activeSessionToken == 0L || activeSessionToken != voiceSessionToken.get()) {
                if (state.phase == VoiceDictationPhase.STATUS) {
                    clearActiveDictationViews()
                    uiState = state
                    renderCurrentState()
                }
                return@postToUiThread
            }

            uiState = state
            renderCurrentState()
        }
    }

    override fun commitDictatedText(text: String, rawText: String?): Boolean {
        if (text.isEmpty()) return false
        if (isSensitiveOrIncognitoEditor()) return false
        val token = activeSessionToken
        if (token == 0L || token != voiceSessionToken.get()) return false

        val expected = capturedEditor ?: return false
        val current = captureEditorIdentity(host.currentEditorInfo()) ?: return false
        if (current != expected) return false

        host.finishComposingText()
        val prevChar = host.getTextBeforeCursor(1)?.lastOrNull()
        val prefix = computeSmartLeadingSpace(prevChar, text)
        val committedText = prefix + text
        val committed = host.commitText(committedText)
        if (!committed) return false

        clearActiveDictationViews()
        if (!rawText.isNullOrEmpty() && rawText != text) {
            val undoRaw = if (prefix.isNotEmpty() && !rawText.first().isWhitespace()) prefix + rawText else rawText
            pendingRawUndo = RawUndoRecord(
                token = token,
                committedText = committedText,
                rawText = undoRaw,
            )
            uiState = VoiceDictationUiState(phase = VoiceDictationPhase.IDLE)
            renderCurrentState()
        } else {
            pendingRawUndo = null
            uiState = VoiceDictationUiState(phase = VoiceDictationPhase.IDLE)
            stripView?.setVoiceOverlayView(null)
            stripView?.setVoiceRow1OverlayView(null)
            host.onVoiceStripDismissed()
        }
        return true
    }

    fun onEditorChanged(editorInfo: EditorInfo?) {
        val nextIdentity = captureEditorIdentity(editorInfo)
        val sensitiveNow = Settings.getValues()?.mIncognitoModeEnabled == true ||
            KeyboardSensitiveFieldGuard.isSensitiveEditor(editorInfo)
        val switchedEditor = capturedEditor != null && nextIdentity != capturedEditor

        if (sensitiveNow || switchedEditor) {
            teardownActiveSession(cancelBridge = isDictationActive(), notifyHost = false)
        } else if (pendingRawUndo != null || uiState.phase == VoiceDictationPhase.STATUS) {
            teardownActiveSession(cancelBridge = false, notifyHost = false)
        }
    }

    fun onFinishInputView() {
        teardownActiveSession(cancelBridge = isDictationActive(), notifyHost = false)
    }

    fun onWindowHidden() {
        teardownActiveSession(cancelBridge = isDictationActive(), notifyHost = false)
    }

    fun onDestroy() {
        teardownActiveSession(cancelBridge = isDictationActive(), notifyHost = false)
    }

    fun onUserKeyEvent(keyCode: Int) {
        if (keyCode == KeyCode.VOICE_INPUT) return
        if (pendingRawUndo != null || uiState.phase == VoiceDictationPhase.STATUS) {
            pendingRawUndo = null
            dismissToIdle(notifyHost = false)
        }
    }

    private fun isPhaseActive(phase: VoiceDictationPhase): Boolean =
        phase == VoiceDictationPhase.RECORDING ||
            phase == VoiceDictationPhase.TRANSCRIBING ||
            phase == VoiceDictationPhase.CLEANING ||
            phase == VoiceDictationPhase.LIVE_PAUSED ||
            phase == VoiceDictationPhase.LIVE_RECONCILIATION

    private fun isInPlaceReusablePhase(phase: VoiceDictationPhase): Boolean =
        phase == VoiceDictationPhase.RECORDING ||
            phase == VoiceDictationPhase.TRANSCRIBING ||
            phase == VoiceDictationPhase.CLEANING

    private fun clearActiveDictationViews() {
        activeDictationViews?.let { views ->
            views.waveform.stop()
            views.ringView.stop()
        }
        activeDictationViews = null
    }

    private fun teardownActiveSession(cancelBridge: Boolean, notifyHost: Boolean) {
        voiceSessionToken.incrementAndGet()
        activeSessionToken = 0L
        capturedEditor = null
        pendingRawUndo = null
        if (cancelBridge) {
            bridgeProvider().onVoiceCancelRequested()
        }
        dismissToIdle(notifyHost = notifyHost)
    }

    private fun dismissToIdle(notifyHost: Boolean) {
        val wasActive = isStripPriorityActive()
        clearActiveDictationViews()
        uiState = VoiceDictationUiState(phase = VoiceDictationPhase.IDLE)
        pendingRawUndo = null
        stripView?.setVoiceOverlayView(null)
        stripView?.setVoiceRow1OverlayView(null)
        if (notifyHost && wasActive) {
            host.onVoiceStripDismissed()
        }
    }

    private fun renderCurrentState() {
        val strip = stripView ?: return
        if (!isStripPriorityActive()) {
            clearActiveDictationViews()
            strip.setVoiceOverlayView(null)
            strip.setVoiceRow1OverlayView(null)
            return
        }
        val dualRow = strip.isDualRowModeActive()
        if (isInPlaceReusablePhase(uiState.phase)) {
            renderActiveDictationInPlace(strip, dualRow)
            return
        }
        clearActiveDictationViews()
        val overlay = buildNonActiveOverlayView(strip)
        if (dualRow && uiState.phase != VoiceDictationPhase.IDLE) {
            strip.setVoiceOverlayView(null)
            strip.setVoiceRow1OverlayView(overlay)
        } else {
            strip.setVoiceRow1OverlayView(null)
            strip.setVoiceOverlayView(overlay)
        }
    }

    private data class StripPalette(
        val density: Float,
        val compact: Boolean,
        val isHighContrast: Boolean,
        val stripBg: Int,
        val labelColor: Int,
        val accentColor: Int,
        val primaryBg: Int,
        val primaryText: Int,
        val secondaryBg: Int,
        val secondaryText: Int,
        val textSp: Float,
        val pillPadH: Int,
        val pillPadV: Int,
        val pillHeight: Int,
        val gapPx: Int,
        val cornerRadiusPx: Float,
    )

    private fun resolvePalette(strip: SuggestionStripView): StripPalette {
        val context = strip.context
        val density = context.resources.displayMetrics.density
        val settingsValues = Settings.getValues()
        val colors = settingsValues?.mColors
        val compact = settingsValues?.isCompactWidthMode() == true
        val isHighContrast = (colors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        val stripBg = colors?.get(ColorType.STRIP_BACKGROUND) ?: 0xFF1E222A.toInt()
        val preferredText = colors?.get(ColorType.SUGGESTED_WORD) ?: Color.WHITE
        val labelColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(preferredText, stripBg)
        val accentColor = colors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) ?: 0xFF2563EB.toInt()
        val badgeColor = colors?.getToolbarIconBadgeColor()
            ?: if (isHighContrast) colors.get(ColorType.KEY_BACKGROUND)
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

        return StripPalette(
            density = density,
            compact = compact,
            isHighContrast = isHighContrast,
            stripBg = stripBg,
            labelColor = labelColor,
            accentColor = accentColor,
            primaryBg = primaryBg,
            primaryText = primaryText,
            secondaryBg = secondaryBg,
            secondaryText = secondaryText,
            textSp = if (compact) 11.5f else 12.5f,
            pillPadH = ((if (compact) 7f else 10f) * density).toInt(),
            pillPadV = ((if (compact) 3f else 4f) * density).toInt(),
            pillHeight = ((if (compact) 26f else 30f) * density).toInt(),
            gapPx = ((if (compact) 4f else 6f) * density).toInt(),
            cornerRadiusPx = 13f * density,
        )
    }

    private fun renderActiveDictationInPlace(strip: SuggestionStripView, dualRow: Boolean) {
        val palette = resolvePalette(strip)
        val existing = activeDictationViews
        val mounted = if (dualRow) strip.isVoiceRow1OverlayActive() else strip.isVoiceOccupyingPredictionSlot()
        if (existing != null &&
            existing.strip === strip &&
            existing.isDualRow == dualRow &&
            existing.compact == palette.compact &&
            existing.stripBg == palette.stripBg &&
            existing.isHighContrast == palette.isHighContrast &&
            mounted &&
            existing.root.parent != null
        ) {
            updateActiveDictationViews(existing)
            return
        }

        clearActiveDictationViews()
        val created = buildActiveDictationViews(strip, palette, dualRow)
        activeDictationViews = created
        updateActiveDictationViews(created)
        if (dualRow) {
            strip.setVoiceOverlayView(null)
            strip.setVoiceRow1OverlayView(created.root)
        } else {
            strip.setVoiceRow1OverlayView(null)
            strip.setVoiceOverlayView(created.root)
        }
    }

    private fun buildActiveDictationViews(
        strip: SuggestionStripView,
        palette: StripPalette,
        dualRow: Boolean,
    ): ActiveDictationViews {
        val context = strip.context
        val density = palette.density
        val opaqueStripBg = ColorUtils.setAlphaComponent(palette.stripBg, 0xFF)

        val recordingColor = if (palette.isHighContrast) {
            KeyboardOverflowPanelView.resolveContrastSafeTextColor(KeyboardVoiceRingView.COLOR_EMERALD, opaqueStripBg)
        } else {
            KeyboardVoiceRingView.COLOR_EMERALD
        }
        val disconnectedColor = if (palette.isHighContrast) {
            KeyboardOverflowPanelView.resolveContrastSafeTextColor(KeyboardVoiceRingView.COLOR_AMBER, opaqueStripBg)
        } else {
            KeyboardVoiceRingView.COLOR_AMBER
        }
        val processingColor = if (palette.isHighContrast) {
            KeyboardOverflowPanelView.resolveContrastSafeTextColor(palette.accentColor, opaqueStripBg)
        } else {
            KeyboardVoiceRingView.COLOR_COBALT
        }
        val waveformColor = if (palette.isHighContrast) {
            KeyboardOverflowPanelView.resolveContrastSafeTextColor(palette.accentColor, opaqueStripBg)
        } else if (ColorUtils.calculateContrast(palette.accentColor, opaqueStripBg) >= 3.0) {
            palette.accentColor
        } else {
            palette.labelColor
        }

        val root = LinearLayout(context).apply {
            id = R.id.kb_voice_strip
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            setPadding((2f * density).toInt(), 0, (2f * density).toInt(), 0)
        }

        val waveWidth = ((if (palette.compact) 22f else 26f) * density).toInt()
        val waveHeight = ((if (palette.compact) 18f else 20f) * density).toInt()
        val waveform = KeyboardVoiceWaveformView(context).apply {
            id = R.id.kb_voice_indicator
            barColor = waveformColor
            layoutParams = LinearLayout.LayoutParams(waveWidth, waveHeight).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = palette.gapPx
            }
        }

        val (textScroll, statusText) = createAutoScrollTextContainer(context, palette)

        val ringSizePx = ((if (palette.compact) 30f else 32f) * density).toInt()
        val stopGlyphSizePx = ((if (palette.compact) 10f else 11f) * density).toInt()

        val ringView = KeyboardVoiceRingView(context).apply {
            id = R.id.kb_voice_progress
            this.recordingColor = recordingColor
            this.disconnectedColor = disconnectedColor
            this.processingColor = processingColor
            this.trackColor = ColorUtils.setAlphaComponent(palette.labelColor, 52)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }

        val stopGlyph = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2.5f * density
                setColor(recordingColor)
            }
            layoutParams = FrameLayout.LayoutParams(stopGlyphSizePx, stopGlyphSizePx, Gravity.CENTER)
        }

        val stopContainer = FrameLayout(context).apply {
            id = R.id.kb_voice_stop_btn
            layoutParams = LinearLayout.LayoutParams(ringSizePx, ringSizePx).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = palette.gapPx
            }
            addView(ringView)
            addView(stopGlyph)
            setOnClickListener { view ->
                if (!isClickable) return@setOnClickListener
                performClickHaptic(view)
                onVoiceKeyTapped()
            }
        }

        val cancelBtn = makeCircularIconButton(
            context = context,
            palette = palette,
            id = R.id.kb_voice_cancel_btn,
            sizeDp = if (palette.compact) 28f else 30f,
            contentDesc = str(R.string.kb_voice_cancel, "Cancel"),
            iconRes = if (dualRow) R.drawable.kb_ic_chevron_left else R.drawable.kb_ic_close,
        ) { onCancelClicked() }

        var localePill: TextView? = null
        if (dualRow) {
            (cancelBtn.layoutParams as? LinearLayout.LayoutParams)?.marginEnd = palette.gapPx
            val localeCode = (Settings.getValues()?.mLocale?.language ?: "en")
                .uppercase(java.util.Locale.US)
                .take(2)
                .ifBlank { "EN" }
            val pill = TextView(context).apply {
                id = R.id.kb_voice_locale_pill
                text = localeCode
                setTextColor(palette.secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact) 10.5f else 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                val padH = ((if (palette.compact) 6f else 8f) * density).toInt()
                setPadding(padH, (2f * density).toInt(), padH, (2f * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(palette.secondaryBg)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    ((if (palette.compact) 22f else 24f) * density).toInt(),
                ).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = palette.gapPx
                }
            }
            localePill = pill
            (stopContainer.layoutParams as? LinearLayout.LayoutParams)?.marginEnd = 0
            root.addView(cancelBtn)
            root.addView(pill)
            root.addView(textScroll)
            root.addView(waveform)
            root.addView(stopContainer)
        } else {
            root.addView(waveform)
            root.addView(textScroll)
            root.addView(stopContainer)
            root.addView(cancelBtn)
        }

        return ActiveDictationViews(
            strip = strip,
            root = root,
            waveform = waveform,
            textScroll = textScroll,
            statusText = statusText,
            stopContainer = stopContainer,
            ringView = ringView,
            stopGlyph = stopGlyph,
            cancelBtn = cancelBtn,
            localePill = localePill,
            isDualRow = dualRow,
            compact = palette.compact,
            stripBg = palette.stripBg,
            isHighContrast = palette.isHighContrast,
            recordingColor = recordingColor,
            disconnectedColor = disconnectedColor,
            processingColor = processingColor,
        )
    }

    private fun updateActiveDictationViews(views: ActiveDictationViews) {
        val isRecording = uiState.phase == VoiceDictationPhase.RECORDING
        if (isRecording) {
            views.waveform.visibility = View.VISIBLE
            views.waveform.setActive(true)
            views.waveform.push(uiState.audioLevel)

            val hasLiveWords = uiState.partialText.isNotBlank()
            val displayText = buildString {
                when {
                    hasLiveWords -> append(uiState.partialText)
                    uiState.statusText.isNotBlank() -> {
                        if (views.isDualRow && uiState.statusText == "Listening…") {
                            append(str(R.string.kb_voice_speak_now, "Speak now"))
                        } else {
                            append(uiState.statusText)
                        }
                    }
                    else -> append(
                        if (views.isDualRow) str(R.string.kb_voice_speak_now, "Speak now")
                        else str(R.string.kb_voice_listening, "Listening…"),
                    )
                }
                if (!uiState.countdownText.isNullOrBlank()) {
                    append(" • ")
                    append(uiState.countdownText)
                }
            }
            views.statusText.ellipsize = if (hasLiveWords) null else TextUtils.TruncateAt.END
            if (views.statusText.text.toString() != displayText) {
                views.statusText.text = displayText
            }
            scrollToTrailingEdge(views.textScroll)
            views.textScroll.post { scrollToTrailingEdge(views.textScroll) }

            val ringMode = if (uiState.isLiveDisconnected) {
                KeyboardVoiceRingView.Mode.LIVE_DISCONNECTED_AMBER
            } else {
                KeyboardVoiceRingView.Mode.RECORDING_EMERALD
            }
            views.ringView.setMode(ringMode)
            (views.stopGlyph.background as? GradientDrawable)?.setColor(
                if (uiState.isLiveDisconnected) views.disconnectedColor else views.recordingColor,
            )
            views.stopGlyph.visibility = View.VISIBLE
            views.stopContainer.isClickable = true
            views.stopContainer.isEnabled = true
            views.stopContainer.contentDescription = str(R.string.kb_voice_stop, "Stop")
        } else {
            views.waveform.stop()
            views.waveform.visibility = View.GONE

            val defaultLabel = if (uiState.phase == VoiceDictationPhase.CLEANING) {
                str(R.string.kb_voice_cleaning, "Cleaning…")
            } else {
                str(R.string.kb_voice_transcribing, "Transcribing…")
            }
            val displayText = uiState.statusText.ifBlank { defaultLabel }
            views.statusText.ellipsize = TextUtils.TruncateAt.END
            if (views.statusText.text.toString() != displayText) {
                views.statusText.text = displayText
            }

            views.ringView.setMode(KeyboardVoiceRingView.Mode.PROCESSING_BLUE)
            views.stopGlyph.visibility = View.GONE
            views.stopContainer.isClickable = false
            views.stopContainer.isEnabled = false
            views.stopContainer.contentDescription = defaultLabel
        }
    }

    private fun createAutoScrollTextContainer(
        context: Context,
        palette: StripPalette,
    ): Pair<HorizontalScrollView, TextView> {
        val scrollView = HorizontalScrollView(context).apply {
            id = R.id.kb_voice_text_scroll
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((16f * palette.density).toInt())
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f,
            ).apply {
                marginEnd = palette.gapPx
            }
        }
        val textView = TextView(context).apply {
            id = R.id.kb_voice_status_text
            setTextColor(palette.labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, palette.textSp)
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                scrollToTrailingEdge(scrollView)
            }
        }
        scrollView.addView(textView)
        return scrollView to textView
    }

    private fun scrollToTrailingEdge(scrollView: HorizontalScrollView) {
        val isRtl = scrollView.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val direction = if (isRtl) View.FOCUS_LEFT else View.FOCUS_RIGHT
        scrollView.fullScroll(direction)
        val child = scrollView.getChildAt(0) ?: return
        if (scrollView.width > 0) {
            val maxScroll = (child.width - scrollView.width + scrollView.paddingLeft + scrollView.paddingRight)
                .coerceAtLeast(0)
            scrollView.scrollTo(if (isRtl) 0 else maxScroll, 0)
        }
    }

    private fun makePillDrawable(
        palette: StripPalette,
        fill: Int,
        strokeColor: Int,
        strokeDp: Float,
    ): StateListDrawable {
        val strokePx = if (strokeDp > 0f) (strokeDp * palette.density).toInt().coerceAtLeast(1) else 0
        val pressedFill = if (ColorUtils.calculateLuminance(fill) < 0.35) {
            ColorUtils.blendARGB(fill, Color.WHITE, 0.18f)
        } else {
            ColorUtils.blendARGB(fill, Color.BLACK, 0.14f)
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = palette.cornerRadiusPx
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }
        val pressed = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = palette.cornerRadiusPx
            setColor(pressedFill)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private fun makePillButton(
        context: Context,
        palette: StripPalette,
        id: Int,
        label: String,
        primary: Boolean,
        fillOverride: Int? = null,
        marginEndPx: Int = palette.gapPx,
        onClick: () -> Unit,
    ): TextView {
        val bgFill = fillOverride ?: if (primary) palette.primaryBg else palette.secondaryBg
        val fgColor = if (fillOverride != null) {
            KeyboardOverflowPanelView.bestBlackOrWhiteOn(fillOverride)
        } else if (primary) {
            palette.primaryText
        } else {
            palette.secondaryText
        }
        return TextView(context).apply {
            this.id = id
            text = label
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, palette.textSp)
            if (primary) setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(palette.pillPadH, palette.pillPadV, palette.pillPadH, palette.pillPadV)
            background = makePillDrawable(
                palette = palette,
                fill = bgFill,
                strokeColor = if (palette.isHighContrast) fgColor else Color.TRANSPARENT,
                strokeDp = if (palette.isHighContrast) 1.1f else 0f,
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                palette.pillHeight,
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = marginEndPx
            }
            setOnClickListener { view ->
                performClickHaptic(view)
                onClick()
            }
        }
    }

    private fun makeCircularIconButton(
        context: Context,
        palette: StripPalette,
        id: Int,
        sizeDp: Float,
        contentDesc: String,
        iconRes: Int = R.drawable.kb_ic_close,
        onClick: () -> Unit,
    ): ImageButton {
        val sizePx = (sizeDp * palette.density).toInt()
        val padPx = ((if (palette.compact) 5f else 6f) * palette.density).toInt()
        val circleBg = StateListDrawable().apply {
            val pressedFill = if (ColorUtils.calculateLuminance(palette.secondaryBg) < 0.35) {
                ColorUtils.blendARGB(palette.secondaryBg, Color.WHITE, 0.18f)
            } else {
                ColorUtils.blendARGB(palette.secondaryBg, Color.BLACK, 0.14f)
            }
            val strokePx = if (palette.isHighContrast) (1f * palette.density).toInt().coerceAtLeast(1) else 0
            val normal = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.secondaryBg)
                if (strokePx > 0) setStroke(strokePx, palette.secondaryText)
            }
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(pressedFill)
                if (strokePx > 0) setStroke(strokePx, palette.secondaryText)
            }
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
        return ImageButton(context, null, 0).apply {
            this.id = id
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(padPx, padPx, padPx, padPx)
            contentDescription = contentDesc
            background = circleBg
            val icon = ContextCompat.getDrawable(context, iconRes)?.mutate()
            icon?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                palette.secondaryText,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(icon)
            setOnClickListener { view ->
                performClickHaptic(view)
                onClick()
            }
        }
    }

    private fun buildNonActiveOverlayView(strip: SuggestionStripView): View {
        val context = strip.context
        val palette = resolvePalette(strip)
        val density = palette.density

        val root = LinearLayout(context).apply {
            id = R.id.kb_voice_strip
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            setPadding((2f * density).toInt(), 0, (2f * density).toInt(), 0)
        }

        when (uiState.phase) {
            VoiceDictationPhase.LIVE_PAUSED -> {
                val dotSize = ((if (palette.compact) 9f else 10f) * density).toInt()
                val amberDot = View(context).apply {
                    id = R.id.kb_voice_indicator
                    layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = palette.gapPx
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(KeyboardVoiceRingView.COLOR_AMBER)
                    }
                }
                val (scroll, textView) = createAutoScrollTextContainer(context, palette)
                val hasWords = uiState.partialText.isNotBlank()
                textView.ellipsize = if (hasWords) null else TextUtils.TruncateAt.END
                textView.text = uiState.partialText.ifBlank {
                    uiState.statusText.ifBlank { str(R.string.kb_voice_live_paused, "Live paused") }
                }
                scrollToTrailingEdge(scroll)
                scroll.post { scrollToTrailingEdge(scroll) }

                root.addView(amberDot)
                root.addView(scroll)
                root.addView(
                    makePillButton(
                        context = context,
                        palette = palette,
                        id = R.id.kb_voice_continue_btn,
                        label = str(R.string.kb_voice_continue, "Continue"),
                        primary = true,
                    ) { onContinueLiveClicked() },
                )
                if (uiState.canInsertPaused) {
                    root.addView(
                        makePillButton(
                            context = context,
                            palette = palette,
                            id = R.id.kb_voice_insert_paused_btn,
                            label = str(R.string.kb_voice_insert, "Insert"),
                            primary = false,
                        ) { onFinishPausedClicked() },
                    )
                }
                root.addView(
                    makeCircularIconButton(
                        context = context,
                        palette = palette,
                        id = R.id.kb_voice_cancel_btn,
                        sizeDp = if (palette.compact) 28f else 30f,
                        contentDesc = str(R.string.kb_voice_cancel, "Cancel"),
                    ) { onCancelClicked() },
                )
            }

            VoiceDictationPhase.LIVE_RECONCILIATION -> {
                val dotSize = ((if (palette.compact) 9f else 10f) * density).toInt()
                val amberDot = View(context).apply {
                    id = R.id.kb_voice_indicator
                    layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = palette.gapPx
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(KeyboardVoiceRingView.COLOR_AMBER)
                    }
                }
                val (scroll, textView) = createAutoScrollTextContainer(context, palette)
                val hasWords = uiState.partialText.isNotBlank()
                textView.ellipsize = if (hasWords) null else TextUtils.TruncateAt.END
                textView.text = uiState.partialText.ifBlank {
                    uiState.statusText.ifBlank { str(R.string.kb_voice_choose_transcript, "Choose transcript") }
                }
                scrollToTrailingEdge(scroll)
                scroll.post { scrollToTrailingEdge(scroll) }

                root.addView(amberDot)
                root.addView(scroll)
                root.addView(
                    makePillButton(
                        context = context,
                        palette = palette,
                        id = R.id.kb_voice_keep_live_btn,
                        label = str(R.string.kb_voice_keep_live, "Keep live"),
                        primary = false,
                    ) { onKeepLiveClicked() },
                )
                root.addView(
                    makePillButton(
                        context = context,
                        palette = palette,
                        id = R.id.kb_voice_use_batch_btn,
                        label = if (uiState.canUseBatch) {
                            str(R.string.kb_voice_use_batch, "Use batch")
                        } else {
                            str(R.string.kb_voice_preparing_batch, "Batch…")
                        },
                        primary = uiState.canUseBatch,
                    ) { onUseBatchClicked() },
                )
                root.addView(
                    makeCircularIconButton(
                        context = context,
                        palette = palette,
                        id = R.id.kb_voice_cancel_btn,
                        sizeDp = if (palette.compact) 28f else 30f,
                        contentDesc = str(R.string.kb_voice_cancel, "Cancel"),
                    ) { onCancelClicked() },
                )
            }

            VoiceDictationPhase.STATUS -> {
                val label = TextView(context).apply {
                    id = R.id.kb_voice_status_text
                    text = uiState.statusText
                    setTextColor(palette.labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, palette.textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = palette.gapPx
                    }
                }
                root.addView(label)
                root.addView(
                    makeCircularIconButton(
                        context = context,
                        palette = palette,
                        id = R.id.kb_voice_close_btn,
                        sizeDp = if (palette.compact) 28f else 32f,
                        contentDesc = str(R.string.kb_voice_close, "Close voice"),
                    ) { onDismissClicked() },
                )
            }

            VoiceDictationPhase.IDLE -> {
                if (pendingRawUndo != null) {
                    val undoBtn = makePillButton(
                        context = context,
                        palette = palette,
                        id = R.id.kb_voice_undo_raw_btn,
                        label = str(R.string.kb_voice_polished_raw, "Polished • Raw"),
                        primary = false,
                        marginEndPx = palette.gapPx,
                    ) { onUndoRawClicked() }
                    val spacer = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    }
                    root.addView(undoBtn)
                    root.addView(spacer)
                    root.addView(
                        makeCircularIconButton(
                            context = context,
                            palette = palette,
                            id = R.id.kb_voice_close_btn,
                            sizeDp = if (palette.compact) 28f else 32f,
                            contentDesc = str(R.string.kb_voice_close, "Close voice"),
                        ) { onDismissClicked() },
                    )
                }
            }

            VoiceDictationPhase.RECORDING,
            VoiceDictationPhase.TRANSCRIBING,
            VoiceDictationPhase.CLEANING -> Unit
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
        val ctx: Context = stripView?.context ?: return fallback
        return runCatching { ctx.getString(resId) }.getOrDefault(fallback)
    }
}
