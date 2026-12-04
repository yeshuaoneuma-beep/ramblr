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
 * Inline One UI voice dictation controller hosted in [SuggestionStripView]'s `commandCenterSlot`.
 *
 * Security & lifecycle guarantees:
 * - Hard-blocks voice dictation in sensitive editors ([KeyboardSensitiveFieldGuard.isSensitiveEditor])
 *   and incognito mode (`Settings.getValues()?.mIncognitoModeEnabled == true`) BEFORE crossing the
 *   bridge or touching [android.view.inputmethod.InputConnection].
 * - Captures a monotonic `voiceSessionToken` + editor identity (`packageName`, `fieldId`, `inputType`)
 *   at dictation start and re-verifies S1 + session token + active editor before committing text.
 * - Offers a 1-tap `"Polished • Raw"` undo pill when cleaned text differs from raw transcript,
 *   with stale-text verification before restoring `rawText`.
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

    private val voiceSessionToken = AtomicLong(0L)
    private var stripView: SuggestionStripView? = null

    var uiState: VoiceDictationUiState = VoiceDictationUiState()
        private set

    private var activeSessionToken: Long = 0L
    private var capturedEditor: EditorIdentity? = null
    private var pendingRawUndo: RawUndoRecord? = null

    fun attachSuggestionStripView(view: SuggestionStripView?) {
        stripView = view
        if (view != null) {
            if (isStripPriorityActive()) {
                renderCurrentState()
            } else if (view.isVoiceOverlayActive()) {
                view.setVoiceOverlayView(null)
            }
        }
    }

    fun isStripPriorityActive(): Boolean =
        uiState.phase != VoiceDictationPhase.IDLE || pendingRawUndo != null

    fun isDictationActive(): Boolean =
        uiState.phase == VoiceDictationPhase.RECORDING ||
            uiState.phase == VoiceDictationPhase.TRANSCRIBING ||
            uiState.phase == VoiceDictationPhase.CLEANING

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
            if (isDictationActive()) {
                bridgeProvider().onVoiceCancelRequested()
            }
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
            return
        }

        // If already recording, a second voice tap stops recording (keeps the active session token).
        if (uiState.phase == VoiceDictationPhase.RECORDING) {
            bridgeProvider().onVoiceKeyTapped()
            return
        }

        // Ignore duplicate taps while transcribing or cleaning.
        if (uiState.phase == VoiceDictationPhase.TRANSCRIBING ||
            uiState.phase == VoiceDictationPhase.CLEANING
        ) {
            return
        }

        // Starting a fresh dictation session.
        pendingRawUndo = null
        activeSessionToken = voiceSessionToken.incrementAndGet()
        capturedEditor = captureEditorIdentity(host.currentEditorInfo())
        bridgeProvider().onVoiceKeyTapped()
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
                uiState = state
                if (pendingRawUndo != null) {
                    renderCurrentState()
                } else {
                    stripView?.setVoiceOverlayView(null)
                    host.onVoiceStripDismissed()
                }
                return@postToUiThread
            }

            if (isSensitiveOrIncognitoEditor()) {
                if (state.phase == VoiceDictationPhase.RECORDING ||
                    state.phase == VoiceDictationPhase.TRANSCRIBING ||
                    state.phase == VoiceDictationPhase.CLEANING
                ) {
                    bridgeProvider().onVoiceCancelRequested()
                }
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
        val committed = host.commitText(text)
        if (!committed) return false

        if (!rawText.isNullOrEmpty() && rawText != text) {
            pendingRawUndo = RawUndoRecord(
                token = token,
                committedText = text,
                rawText = rawText,
            )
            uiState = VoiceDictationUiState(phase = VoiceDictationPhase.IDLE)
            renderCurrentState()
        } else {
            pendingRawUndo = null
            uiState = VoiceDictationUiState(phase = VoiceDictationPhase.IDLE)
            stripView?.setVoiceOverlayView(null)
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
        uiState = VoiceDictationUiState(phase = VoiceDictationPhase.IDLE)
        pendingRawUndo = null
        stripView?.setVoiceOverlayView(null)
        if (notifyHost && wasActive) {
            host.onVoiceStripDismissed()
        }
    }

    private fun renderCurrentState() {
        val strip = stripView ?: return
        if (!isStripPriorityActive()) {
            strip.setVoiceOverlayView(null)
            return
        }
        strip.setVoiceOverlayView(buildOverlayView(strip))
    }

    private fun buildOverlayView(strip: SuggestionStripView): View {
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
            fillOverride: Int? = null,
            marginEndPx: Int = gapPx,
            onClick: () -> Unit,
        ): TextView {
            val bgFill = fillOverride ?: if (primary) primaryBg else secondaryBg
            val fgColor = if (fillOverride != null) {
                KeyboardOverflowPanelView.bestBlackOrWhiteOn(fillOverride)
            } else if (primary) {
                primaryText
            } else {
                secondaryText
            }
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
                id = R.id.kb_voice_close_btn
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(padPx, padPx, padPx, padPx)
                contentDescription = str(R.string.kb_voice_close, "Close voice")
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
            VoiceDictationPhase.RECORDING -> {
                val dotSize = ((if (compact) 9f else 11f) * density).toInt()
                val levelScale = 1f + (uiState.audioLevel.coerceIn(0f, 1f) * 0.35f)
                val indicator = View(context).apply {
                    id = R.id.kb_voice_indicator
                    layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                        marginEnd = gapPx
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(RECORDING_RED)
                    }
                    scaleX = levelScale
                    scaleY = levelScale
                }
                val displayText = buildString {
                    when {
                        uiState.partialText.isNotBlank() -> append(uiState.partialText)
                        uiState.statusText.isNotBlank() -> append(uiState.statusText)
                        else -> append(str(R.string.kb_voice_listening, "Listening…"))
                    }
                    if (!uiState.countdownText.isNullOrBlank()) {
                        append(" • ")
                        append(uiState.countdownText)
                    }
                }
                val label = TextView(context).apply {
                    id = R.id.kb_voice_status_text
                    text = displayText
                    setTextColor(labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                root.addView(indicator)
                root.addView(label)
                root.addView(
                    makePillButton(
                        id = R.id.kb_voice_stop_btn,
                        label = str(R.string.kb_voice_stop, "Stop"),
                        primary = true,
                        fillOverride = if (isHighContrast) null else RECORDING_RED,
                    ) { onVoiceKeyTapped() },
                )
                root.addView(
                    makePillButton(
                        id = R.id.kb_voice_cancel_btn,
                        label = str(R.string.kb_voice_cancel, "Cancel"),
                        primary = false,
                        marginEndPx = 0,
                    ) { onCancelClicked() },
                )
            }

            VoiceDictationPhase.TRANSCRIBING,
            VoiceDictationPhase.CLEANING -> {
                val spinnerSize = ((if (compact) 16f else 18f) * density).toInt()
                val progress = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                    id = R.id.kb_voice_progress
                    isIndeterminate = true
                    indeterminateDrawable?.mutate()?.colorFilter =
                        BlendModeColorFilterCompat.createBlendModeColorFilterCompat(accentColor, BlendModeCompat.SRC_IN)
                    layoutParams = LinearLayout.LayoutParams(spinnerSize, spinnerSize).apply {
                        marginEnd = gapPx
                    }
                }
                val defaultLabel = if (uiState.phase == VoiceDictationPhase.CLEANING) {
                    str(R.string.kb_voice_cleaning, "Cleaning…")
                } else {
                    str(R.string.kb_voice_transcribing, "Transcribing…")
                }
                val label = TextView(context).apply {
                    id = R.id.kb_voice_status_text
                    text = uiState.statusText.ifBlank { defaultLabel }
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
                        id = R.id.kb_voice_cancel_btn,
                        label = str(R.string.kb_voice_cancel, "Cancel"),
                        primary = false,
                        marginEndPx = 0,
                    ) { onCancelClicked() },
                )
            }

            VoiceDictationPhase.STATUS -> {
                val label = TextView(context).apply {
                    id = R.id.kb_voice_status_text
                    text = uiState.statusText
                    setTextColor(labelColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = gapPx
                    }
                }
                root.addView(label)
                root.addView(makeCloseButton())
            }

            VoiceDictationPhase.IDLE -> {
                if (pendingRawUndo != null) {
                    val undoBtn = makePillButton(
                        id = R.id.kb_voice_undo_raw_btn,
                        label = str(R.string.kb_voice_polished_raw, "Polished • Raw"),
                        primary = false,
                        marginEndPx = gapPx,
                    ) { onUndoRawClicked() }
                    val spacer = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    }
                    root.addView(undoBtn)
                    root.addView(spacer)
                    root.addView(makeCloseButton())
                }
            }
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

    companion object {
        private const val RECORDING_RED = 0xFFEF4444.toInt()
    }
}
