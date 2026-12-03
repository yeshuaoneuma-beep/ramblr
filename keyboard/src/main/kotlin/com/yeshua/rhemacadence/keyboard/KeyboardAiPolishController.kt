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
 * Inline controller & compact strip UI for 1-tap Keyboard AI Polish inside [SuggestionStripView].
 *
 * Security & lifecycle guarantees:
 * - Checks [KeyboardSensitiveFieldGuard.isSensitiveEditor] FIRST before finishing composing text,
 *   reading [android.view.inputmethod.InputConnection], warming up the model, or calling the bridge.
 * - Explicit user tap only (zero background inference).
 * - Monotonic [AtomicLong] session token invalidated on every IME lifecycle boundary
 *   (`onStartInput`, `onStartInputView`, `onFinishInputView`, `onWindowHidden`, `onDestroy`) and
 *   verified on the UI thread before every UI update or text edit.
 * - Stale-text verification before both Apply and Undo so cursor moves or concurrent edits are
 *   never overwritten.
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
    }

    private data class UndoRecord(
        val token: Long,
        val appliedText: String,
        val originalSpanText: String,
    )

    private val sessionToken = AtomicLong(0L)
    private var stripView: SuggestionStripView? = null

    var state: State = State.IDLE
        private set

    private var activeToken: Long = 0L
    private var activeTarget: PolishTarget? = null
    private var pendingPreviewText: String? = null
    private var pendingReplacement: String? = null
    private var statusMessage: String = ""
    private var undoRecord: UndoRecord? = null

    fun attachSuggestionStripView(view: SuggestionStripView?) {
        stripView = view
        if (view != null) {
            if (state != State.IDLE) {
                renderCurrentState()
            } else if (view.isAiPolishOverlayActive()) {
                view.setAiPolishOverlayView(null)
            }
        }
    }

    /**
     * Strip Priority Guard: while AI Polish is visible in any non-IDLE state, passive suggestion
     * refreshes, neutral strip resets, and live clipboard pushes must not overwrite it.
     */
    fun isStripPriorityActive(): Boolean = state != State.IDLE

    fun currentSessionToken(): Long = sessionToken.get()

    private fun isBlockedBySecurityOrIncognito(): Boolean {
        if (Settings.getValues()?.mIncognitoModeEnabled == true) return true
        return KeyboardSensitiveFieldGuard.isSensitiveEditor(host.currentEditorInfo())
    }

    /**
     * Triggered strictly by an explicit user tap on the AI Polish tool tile or toolbar icon.
     */
    fun onAiPolishInvoked() {
        val token = sessionToken.incrementAndGet()
        bridgeProvider().cancel()
        clearPendingData()
        activeToken = token

        // Security guardrail: refuse BEFORE touching InputConnection or warming up any engine.
        if (isBlockedBySecurityOrIncognito()) {
            showStatus(token, str(R.string.kb_ai_polish_sensitive_blocked, "Disabled in sensitive fields"))
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isAvailable()) {
            showStatus(
                token,
                bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
            )
            return
        }

        // Speculative on-device model warm-up ONLY on explicit user tap.
        bridge.warmUpIfAvailable()
        state = State.MODE_PICKER
        renderCurrentState()
    }

    fun onModeSelected(mode: PolishMode) {
        val token = sessionToken.incrementAndGet()
        bridgeProvider().cancel()
        clearPendingData()
        activeToken = token

        // Defense-in-depth sensitive & incognito check before touching InputConnection.
        if (isBlockedBySecurityOrIncognito()) {
            showStatus(token, str(R.string.kb_ai_polish_sensitive_blocked, "Disabled in sensitive fields"))
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isAvailable()) {
            showStatus(
                token,
                bridge.unavailableMessage().ifBlank { KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE },
            )
            return
        }

        // Composing-text safety: commit active composing span BEFORE reading target text.
        host.finishComposingText()

        val selected = host.getSelectedText()
        val target = if (!selected.isNullOrBlank()) {
            KeyboardAiPolishTargetExtractor.extract(selected, null, null)
        } else {
            val before = host.getTextBeforeCursor(KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS)
            val after = host.getTextAfterCursor(KeyboardAiPolishTargetExtractor.MAX_AFTER_CURSOR_CHARS)
            KeyboardAiPolishTargetExtractor.extract(null, before, after)
        }

        if (target == null) {
            showStatus(token, str(R.string.kb_ai_polish_nothing_to_polish, "Nothing to polish"))
            return
        }

        activeTarget = target
        statusMessage = str(R.string.kb_ai_polish_running, "Polishing…")
        state = State.RUNNING
        renderCurrentState()

        bridge.polishText(
            text = target.originalText,
            mode = mode,
            onStatus = { progress ->
                host.postToUiThread {
                    if (sessionToken.get() != token || state != State.RUNNING) return@postToUiThread
                    statusMessage = progress.ifBlank { str(R.string.kb_ai_polish_running, "Polishing…") }
                    renderCurrentState()
                }
            },
            onResult = { result ->
                host.postToUiThread {
                    if (sessionToken.get() != token || state != State.RUNNING) return@postToUiThread
                    handlePolishResult(token, target, result)
                }
            },
        )
    }

    fun onCancelRunningClicked() {
        sessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = true)
    }

    fun onApplyClicked() {
        val token = activeToken
        val target = activeTarget
        val replacement = pendingReplacement
        if (state != State.PREVIEW_READY || target == null || replacement == null || sessionToken.get() != token) {
            dismissToIdle(notifyHost = true)
            return
        }

        if (isBlockedBySecurityOrIncognito()) {
            showStatus(token, str(R.string.kb_ai_polish_sensitive_blocked, "Disabled in sensitive fields"))
            return
        }

        // Commit any composing text before stale-text check and mutation.
        host.finishComposingText()

        val appliedOk = when (target) {
            is PolishTarget.Selection -> {
                val liveSelected = host.getSelectedText()?.toString()
                if (liveSelected != target.originalText) {
                    showStatus(token, str(R.string.kb_ai_polish_text_changed, "Text changed"))
                    return
                }
                host.replaceSelection(replacement)
            }
            is PolishTarget.Surrounding -> {
                if (!host.getSelectedText().isNullOrEmpty()) {
                    showStatus(token, str(R.string.kb_ai_polish_text_changed, "Text changed"))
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
                    showStatus(token, str(R.string.kb_ai_polish_text_changed, "Text changed"))
                    return
                }
                host.replaceSurrounding(target.deleteBeforeCount, target.deleteAfterCount, replacement)
            }
        }

        if (!appliedOk) {
            showStatus(token, str(R.string.kb_ai_polish_text_changed, "Text changed"))
            return
        }

        val originalSpan = when (target) {
            is PolishTarget.Selection -> target.originalText
            is PolishTarget.Surrounding -> target.expectedSpanText
        }
        activeTarget = null
        pendingPreviewText = null
        pendingReplacement = null
        undoRecord = UndoRecord(
            token = token,
            appliedText = replacement,
            originalSpanText = originalSpan,
        )
        state = State.APPLIED
        renderCurrentState()
    }

    fun onUndoClicked() {
        val record = undoRecord
        if (state != State.APPLIED || record == null || sessionToken.get() != record.token) {
            dismissToIdle(notifyHost = true)
            return
        }

        if (isBlockedBySecurityOrIncognito()) {
            showStatus(record.token, str(R.string.kb_ai_polish_sensitive_blocked, "Disabled in sensitive fields"))
            return
        }

        host.finishComposingText()

        if (!host.getSelectedText().isNullOrEmpty()) {
            showStatus(record.token, str(R.string.kb_ai_polish_text_changed, "Text changed"))
            return
        }

        val liveBefore = host.getTextBeforeCursor(record.appliedText.length)?.toString().orEmpty()
        if (liveBefore != record.appliedText) {
            showStatus(record.token, str(R.string.kb_ai_polish_text_changed, "Text changed"))
            return
        }

        val restoredOk = host.replaceSurrounding(record.appliedText.length, 0, record.originalSpanText)
        if (!restoredOk) {
            showStatus(record.token, str(R.string.kb_ai_polish_text_changed, "Text changed"))
            return
        }

        dismissToIdle(notifyHost = true)
    }

    fun onDismissClicked() {
        sessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = true)
    }

    /**
     * Called on ALL IME lifecycle transitions: `onStartInput`, `onStartInputView`,
     * `onFinishInputView`, `onWindowHidden`, and `onDestroy`.
     */
    fun onLifecycleSessionReset() {
        sessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = false)
    }

    /**
     * Dismisses the inline strip cleanly when the user types an ordinary key, or cancels an
     * in-flight polish without swallowing the user's keystroke.
     */
    fun onUserKeyEvent(keyCode: Int) {
        if (state == State.IDLE) return
        if (keyCode == KeyCode.AI_POLISH) return
        sessionToken.incrementAndGet()
        bridgeProvider().cancel()
        dismissToIdle(notifyHost = false)
    }

    private fun handlePolishResult(token: Long, target: PolishTarget, result: PolishResult) {
        if (sessionToken.get() != token) return
        when (result) {
            is PolishResult.Cancelled -> dismissToIdle(notifyHost = true)
            is PolishResult.Failure -> {
                showStatus(token, result.userMessage.ifBlank { "AI Polish failed" })
            }
            is PolishResult.Success -> {
                val trimmed = result.polishedText.trim()
                if (trimmed.isEmpty()) {
                    showStatus(token, "AI Polish returned empty text")
                    return
                }
                val replacement = when (target) {
                    is PolishTarget.Surrounding -> target.formatReplacement(trimmed)
                    is PolishTarget.Selection -> preserveOuterWhitespace(target.originalText, trimmed)
                }
                activeTarget = target
                pendingPreviewText = trimmed
                pendingReplacement = replacement
                state = State.PREVIEW_READY
                renderCurrentState()
            }
        }
    }

    private fun showStatus(token: Long, message: String) {
        if (sessionToken.get() != token) return
        clearPendingData()
        statusMessage = message
        state = State.STATUS
        renderCurrentState()
    }

    private fun dismissToIdle(notifyHost: Boolean) {
        val wasActive = state != State.IDLE
        clearPendingData()
        statusMessage = ""
        state = State.IDLE
        stripView?.setAiPolishOverlayView(null)
        if (notifyHost && wasActive) {
            host.onStripDismissed()
        }
    }

    private fun clearPendingData() {
        activeTarget = null
        pendingPreviewText = null
        pendingReplacement = null
        undoRecord = null
    }

    private fun renderCurrentState() {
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
        val ctx: Context = stripView?.context ?: return fallback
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
