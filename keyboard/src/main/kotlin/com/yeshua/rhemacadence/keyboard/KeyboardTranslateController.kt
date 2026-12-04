// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
 * Controller and Two-Row Inline Translate Bar for `:keyboard`.
 *
 * Security & privacy invariants (S1):
 * - Sensitive editors ([KeyboardSensitiveFieldGuard.isSensitiveEditor]) and incognito mode are
 *   hard-blocked BEFORE touching `InputConnection` or crossing [RhemaKeyboardBridge].
 * - Zero logging of user text or translated text.
 * - Monotonic [translateSessionToken] discards any stale async completion across editor changes,
 *   keyboard hide, dismissal, or re-invocation.
 */
class KeyboardTranslateController(
    private val host: EditorHost,
    private val bridgeProvider: () -> RhemaKeyboardBridge = { RhemaKeyboardBridgeRegistry.get() },
) {
    interface EditorHost {
        fun currentEditorInfo(): android.view.inputmethod.EditorInfo?
        fun isIncognitoEnabled(): Boolean = Settings.getValues()?.mIncognitoModeEnabled == true
        fun finishComposingText()
        fun getSelectedText(): CharSequence?
        fun getTextBeforeCursor(maxChars: Int): CharSequence?
        fun getTextAfterCursor(maxChars: Int): CharSequence?
        fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean
        fun postToUiThread(action: Runnable)
        fun onTranslateBarDismissed()
    }

    private enum class PickerMode { NONE, SOURCE, TARGET }

    private data class PendingUndo(
        val originalText: String,
        val committedText: String,
        val leadingWhitespace: String,
        val trailingWhitespace: String,
    )

    private val translateSessionToken = AtomicLong(0L)
    private var stripView: SuggestionStripView? = null
    private var translateBarView: LinearLayout? = null
    private var sourceBtn: TextView? = null
    private var swapBtn: ImageButton? = null
    private var targetBtn: TextView? = null
    private var pickerScroll: HorizontalScrollView? = null
    private var pickerRow: LinearLayout? = null
    private var closeBtn: ImageButton? = null
    private var pillText: TextView? = null
    private var actionBtn: TextView? = null

    private var isBarOpen = false
    private var isTranslating = false
    private var pickerMode = PickerMode.NONE
    private var pendingUndo: PendingUndo? = null
    private var statusMessage: String? = null
    private var statusIsError: Boolean = false

    fun attachSuggestionStripView(view: SuggestionStripView?) {
        if (stripView === view) return
        if (isBarOpen) {
            stripView?.setInlineRow1BarView(null, false)
        }
        stripView = view
        translateBarView = null
        if (isBarOpen && view != null) {
            mountBar(view)
        }
    }

    fun isTranslateBarOpen(): Boolean = isBarOpen

    fun toggleTranslateBar() {
        if (isBarOpen) {
            dismissTranslateBar()
        } else {
            openTranslateBar()
        }
    }

    fun openTranslateBar() {
        val strip = stripView ?: return
        isBarOpen = true
        isTranslating = false
        pickerMode = PickerMode.NONE
        pendingUndo = null
        statusMessage = null
        statusIsError = false
        val blockedMsg = resolvePrivacyBlockMessage(strip.context)
        if (blockedMsg != null) {
            statusMessage = blockedMsg
            statusIsError = true
        }
        mountBar(strip)
    }

    fun dismissTranslateBar() {
        if (!isBarOpen && !isTranslating) return
        translateSessionToken.incrementAndGet()
        bridgeProvider().cancelInlineTranslation()
        isBarOpen = false
        isTranslating = false
        pickerMode = PickerMode.NONE
        pendingUndo = null
        statusMessage = null
        statusIsError = false
        stripView?.setInlineRow1BarView(null, false)
        host.onTranslateBarDismissed()
    }

    fun onEditorChanged() {
        if (isBarOpen || isTranslating) {
            dismissTranslateBar()
        } else {
            translateSessionToken.incrementAndGet()
            bridgeProvider().cancelInlineTranslation()
        }
    }

    fun onFinishInputView() {
        dismissTranslateBar()
    }

    fun onWindowHidden() {
        dismissTranslateBar()
    }

    fun onDestroy() {
        translateSessionToken.incrementAndGet()
        bridgeProvider().cancelInlineTranslation()
        isBarOpen = false
        isTranslating = false
        pendingUndo = null
        stripView = null
        translateBarView = null
    }

    fun onUserTypingActivity() {
        if (!isBarOpen) return
        if (pendingUndo != null || statusMessage != null) {
            pendingUndo = null
            statusMessage = null
            statusIsError = false
            refreshUi()
        }
    }

    private fun resolvePrivacyBlockMessage(context: Context): String? {
        if (host.isIncognitoEnabled()) {
            return context.getString(R.string.kb_translate_incognito_blocked)
        }
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(host.currentEditorInfo())) {
            return context.getString(R.string.kb_translate_sensitive_blocked)
        }
        return null
    }

    private fun mountBar(strip: SuggestionStripView) {
        val bar = translateBarView ?: buildBarView(strip.context).also { translateBarView = it }
        refreshUi()
        strip.setInlineRow1BarView(bar, twoRowHeight = true)
    }

    private fun buildBarView(context: Context): LinearLayout {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float) = v * density
        fun dpPx(v: Float) = (v * density + 0.5f).toInt()

        val root = LinearLayout(context).apply {
            id = R.id.kb_translate_bar
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(8f), dpPx(4f), dpPx(8f), dpPx(4f))
        }

        // Row A: [Source] [⇄] [Target]
        val rowA = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpPx(34f),
            )
        }

        val src = TextView(context).apply {
            id = R.id.kb_translate_source_btn
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dpPx(10f), dpPx(4f), dpPx(10f), dpPx(4f))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, dpPx(30f), 1f)
            setOnClickListener {
                triggerPressHaptic(it)
                pickerMode = if (pickerMode == PickerMode.SOURCE) PickerMode.NONE else PickerMode.SOURCE
                refreshUi()
            }
        }
        sourceBtn = src

        val swap = ImageButton(context, null, 0).apply {
            id = R.id.kb_translate_swap_btn
            layoutParams = LinearLayout.LayoutParams(dpPx(34f), dpPx(30f)).apply {
                marginStart = dpPx(4f)
                marginEnd = dpPx(4f)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dpPx(6f), dpPx(6f), dpPx(6f), dpPx(6f))
            setBackgroundColor(Color.TRANSPARENT)
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kb_ic_swap_horiz)?.mutate())
            contentDescription = context.getString(R.string.kb_translate_swap_desc)
            isHapticFeedbackEnabled = false
            isSoundEffectsEnabled = false
            setOnClickListener {
                triggerPressHaptic(it)
                swapLanguages()
            }
        }
        swapBtn = swap

        val dst = TextView(context).apply {
            id = R.id.kb_translate_target_btn
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dpPx(10f), dpPx(4f), dpPx(10f), dpPx(4f))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, dpPx(30f), 1f)
            setOnClickListener {
                triggerPressHaptic(it)
                pickerMode = if (pickerMode == PickerMode.TARGET) PickerMode.NONE else PickerMode.TARGET
                refreshUi()
            }
        }
        targetBtn = dst

        rowA.addView(src)
        rowA.addView(swap)
        rowA.addView(dst)
        root.addView(rowA)

        // Expandable inline horizontal language chip picker (no modal dialog)
        val scroll = HorizontalScrollView(context).apply {
            id = R.id.kb_translate_lang_picker_scroll
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpPx(34f),
            ).apply {
                topMargin = dpPx(2f)
                bottomMargin = dpPx(2f)
            }
        }
        val chips = LinearLayout(context).apply {
            id = R.id.kb_translate_lang_picker_row
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scroll.addView(chips)
        pickerScroll = scroll
        pickerRow = chips
        root.addView(scroll)

        // Row B: [<] [Type to translate pill] [Translate / Undo]
        val rowB = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpPx(36f),
            ).apply {
                topMargin = dpPx(2f)
            }
        }

        val close = ImageButton(context, null, 0).apply {
            id = R.id.kb_translate_close_btn
            layoutParams = LinearLayout.LayoutParams(dpPx(32f), dpPx(32f)).apply {
                marginEnd = dpPx(6f)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dpPx(6f), dpPx(6f), dpPx(6f), dpPx(6f))
            setBackgroundColor(Color.TRANSPARENT)
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kb_ic_chevron_left)?.mutate())
            contentDescription = context.getString(R.string.kb_overflow_close)
            isHapticFeedbackEnabled = false
            isSoundEffectsEnabled = false
            setOnClickListener {
                triggerPressHaptic(it)
                dismissTranslateBar()
            }
        }
        closeBtn = close

        val pill = TextView(context).apply {
            id = R.id.kb_translate_pill_text
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dpPx(10f), dpPx(5f), dpPx(10f), dpPx(5f))
            compoundDrawablePadding = dpPx(6f)
            layoutParams = LinearLayout.LayoutParams(0, dpPx(30f), 1f).apply {
                marginEnd = dpPx(6f)
            }
            text = context.getString(R.string.kb_translate_hint)
        }
        pillText = pill

        val action = TextView(context).apply {
            id = R.id.kb_translate_action_btn
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dpPx(12f), dpPx(5f), dpPx(12f), dpPx(5f))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dpPx(30f),
            )
            setOnClickListener {
                triggerPressHaptic(it)
                onActionButtonClicked()
            }
        }
        actionBtn = action

        rowB.addView(close)
        rowB.addView(pill)
        rowB.addView(action)
        root.addView(rowB)

        return root
    }

    private fun swapLanguages() {
        val bridge = bridgeProvider()
        val languages = bridge.getTranslationLanguages()
        val currentSource = bridge.getInlineTranslateSourceCode()
        val currentTarget = bridge.getInlineTranslateTargetCode()
        val isAutoSource = currentSource.isBlank() || currentSource.equals("auto", ignoreCase = true)
        val newSource = currentTarget
        val newTarget = if (!isAutoSource) {
            currentSource
        } else {
            languages.firstOrNull { !it.code.equals(currentTarget, ignoreCase = true) }?.code
                ?: if (currentTarget.equals("en", ignoreCase = true)) "es" else "en"
        }
        bridge.setInlineTranslateSourceCode(newSource)
        bridge.setInlineTranslateTargetCode(newTarget)
        pickerMode = PickerMode.NONE
        refreshUi()
    }

    private fun onActionButtonClicked() {
        val strip = stripView ?: return
        val context = strip.context

        // If Undo is active, perform verified 1-tap undo immediately.
        val undo = pendingUndo
        if (undo != null) {
            performUndo(undo)
            return
        }

        if (isTranslating) {
            translateSessionToken.incrementAndGet()
            bridgeProvider().cancelInlineTranslation()
            isTranslating = false
            statusMessage = null
            statusIsError = false
            refreshUi()
            return
        }

        // S1 hard privacy gate BEFORE touching InputConnection or crossing the bridge!
        val blockedMsg = resolvePrivacyBlockMessage(context)
        if (blockedMsg != null) {
            statusMessage = blockedMsg
            statusIsError = true
            refreshUi()
            return
        }

        val bridge = bridgeProvider()
        if (!bridge.isInlineTranslateAvailable()) {
            statusMessage = context.getString(R.string.kb_translate_unavailable)
            statusIsError = true
            refreshUi()
            return
        }

        host.finishComposingText()
        val selected = host.getSelectedText()
        val before = host.getTextBeforeCursor(KeyboardAiPolishTargetExtractor.MAX_BEFORE_CURSOR_CHARS)
        val after = host.getTextAfterCursor(KeyboardAiPolishTargetExtractor.MAX_AFTER_CURSOR_CHARS)
        val target = KeyboardAiPolishTargetExtractor.extract(selected, before, after)
        if (target == null || target.originalText.isBlank()) {
            statusMessage = context.getString(R.string.kb_translate_nothing_to_translate)
            statusIsError = false
            refreshUi()
            return
        }

        val token = translateSessionToken.incrementAndGet()
        isTranslating = true
        pickerMode = PickerMode.NONE
        pendingUndo = null
        statusMessage = context.getString(R.string.kb_translate_running)
        statusIsError = false
        refreshUi()

        val sourceCode = bridge.getInlineTranslateSourceCode()
        val targetCode = bridge.getInlineTranslateTargetCode()

        bridge.translateInlineText(
            text = target.originalText,
            sourceCode = sourceCode,
            targetCode = targetCode,
        ) { result ->
            host.postToUiThread {
                if (translateSessionToken.get() != token || !isBarOpen) {
                    return@postToUiThread
                }
                isTranslating = false
                when (result) {
                    is KeyboardTranslationResult.Success -> {
                        val recheckBlock = resolvePrivacyBlockMessage(context)
                        if (recheckBlock != null) {
                            statusMessage = recheckBlock
                            statusIsError = true
                            refreshUi()
                            return@postToUiThread
                        }
                        val applied = applyTranslationIfUnchanged(target, result.translatedText)
                        if (applied != null) {
                            pendingUndo = applied
                            statusMessage = null
                            statusIsError = false
                        } else {
                            statusMessage = context.getString(R.string.kb_translate_nothing_to_translate)
                            statusIsError = false
                        }
                        refreshUi()
                    }
                    is KeyboardTranslationResult.Failure -> {
                        statusMessage = result.userMessage.ifBlank {
                            context.getString(R.string.kb_translate_unavailable)
                        }
                        statusIsError = true
                        refreshUi()
                    }
                    is KeyboardTranslationResult.Cancelled -> {
                        statusMessage = null
                        statusIsError = false
                        refreshUi()
                    }
                }
            }
        }
    }

    private fun applyTranslationIfUnchanged(
        target: PolishTarget,
        translatedText: String,
    ): PendingUndo? {
        val trimmed = translatedText.trim()
        if (trimmed.isEmpty()) return null
        return when (target) {
            is PolishTarget.Selection -> {
                val liveSelected = host.getSelectedText()?.toString()
                if (liveSelected != target.originalText) return null
                val ok = host.replaceSurrounding(0, 0, trimmed)
                if (ok) PendingUndo(target.originalText, trimmed, "", "") else null
            }
            is PolishTarget.Surrounding -> {
                val liveBefore = host.getTextBeforeCursor(target.deleteBeforeCount)?.toString().orEmpty()
                val liveAfter = host.getTextAfterCursor(target.deleteAfterCount)?.toString().orEmpty()
                if (liveBefore + liveAfter != target.expectedSpanText) return null
                val formatted = target.formatReplacement(trimmed)
                val ok = host.replaceSurrounding(target.deleteBeforeCount, target.deleteAfterCount, formatted)
                if (ok) {
                    PendingUndo(
                        originalText = target.originalText,
                        committedText = formatted,
                        leadingWhitespace = target.leadingWhitespace,
                        trailingWhitespace = target.trailingWhitespace,
                    )
                } else {
                    null
                }
            }
        }
    }

    private fun performUndo(undo: PendingUndo) {
        val strip = stripView ?: return
        if (resolvePrivacyBlockMessage(strip.context) != null) {
            pendingUndo = null
            refreshUi()
            return
        }
        val expectedLength = undo.committedText.length
        val liveBefore = host.getTextBeforeCursor(expectedLength)?.toString().orEmpty()
        if (liveBefore == undo.committedText) {
            val restored = undo.leadingWhitespace + undo.originalText + undo.trailingWhitespace
            host.replaceSurrounding(expectedLength, 0, restored)
        }
        pendingUndo = null
        statusMessage = null
        statusIsError = false
        refreshUi()
    }

    private fun refreshUi() {
        val bar = translateBarView ?: return
        val context = bar.context
        val density = context.resources.displayMetrics.density
        val sv = Settings.getValues()
        val colors = sv?.mColors
        val oneUi = colors as? OneUiKeyboardColors
        val bgColor = oneUi?.getDualRowToolbarBackground()
            ?: colors?.get(ColorType.STRIP_BACKGROUND)
            ?: 0xFF17191E.toInt()
        val textColor = colors?.get(ColorType.KEY_TEXT) ?: Color.WHITE
        val iconColor = colors?.get(ColorType.TOOL_BAR_KEY) ?: textColor
        val accentColor = colors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) ?: 0xFF3B6EF6.toInt()
        val hairline = oneUi?.getHairlineDividerColor() ?: ColorUtils.setAlphaComponent(textColor, 46)
        val pillSurface = colors?.get(ColorType.FUNCTIONAL_KEY_BACKGROUND) ?: 0xFF232730.toInt()

        bar.setBackgroundColor(if (colors?.isGlassTransparencyActive() == true) Color.TRANSPARENT else bgColor)

        val bridge = bridgeProvider()
        val languages = bridge.getTranslationLanguages()
        val sourceCode = bridge.getInlineTranslateSourceCode()
        val targetCode = bridge.getInlineTranslateTargetCode()

        val isAutoSource = sourceCode.isBlank() || sourceCode.equals("auto", ignoreCase = true)
        val sourceLabel = if (isAutoSource) {
            context.getString(R.string.kb_translate_auto)
        } else {
            languages.firstOrNull { it.code.equals(sourceCode, ignoreCase = true) }?.englishName
                ?: sourceCode.uppercase()
        }
        val targetLabel = languages.firstOrNull { it.code.equals(targetCode, ignoreCase = true) }?.englishName
            ?: targetCode.uppercase()

        sourceBtn?.apply {
            text = sourceLabel
            setTextColor(if (pickerMode == PickerMode.SOURCE) accentColor else textColor)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(if (pickerMode == PickerMode.SOURCE) ColorUtils.setAlphaComponent(accentColor, 32) else Color.TRANSPARENT)
                setStroke((1f * density).toInt().coerceAtLeast(1), if (pickerMode == PickerMode.SOURCE) accentColor else hairline)
            }
        }
        targetBtn?.apply {
            text = targetLabel
            setTextColor(if (pickerMode == PickerMode.TARGET) accentColor else textColor)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(if (pickerMode == PickerMode.TARGET) ColorUtils.setAlphaComponent(accentColor, 32) else Color.TRANSPARENT)
                setStroke((1f * density).toInt().coerceAtLeast(1), if (pickerMode == PickerMode.TARGET) accentColor else hairline)
            }
        }
        swapBtn?.drawable?.mutate()?.colorFilter =
            BlendModeColorFilterCompat.createBlendModeColorFilterCompat(iconColor, BlendModeCompat.SRC_IN)
        closeBtn?.drawable?.mutate()?.colorFilter =
            BlendModeColorFilterCompat.createBlendModeColorFilterCompat(iconColor, BlendModeCompat.SRC_IN)

        // Expandable inline language chip picker
        val scroll = pickerScroll
        val row = pickerRow
        if (scroll != null && row != null) {
            if (pickerMode == PickerMode.NONE) {
                scroll.visibility = View.GONE
            } else {
                scroll.visibility = View.VISIBLE
                row.removeAllViews()
                if (pickerMode == PickerMode.SOURCE) {
                    row.addView(
                        buildLanguageChip(
                            context = context,
                            label = context.getString(R.string.kb_translate_auto),
                            selected = isAutoSource,
                            textColor = textColor,
                            accentColor = accentColor,
                            hairline = hairline,
                            density = density,
                        ) {
                            bridge.setInlineTranslateSourceCode("auto")
                            pickerMode = PickerMode.NONE
                            refreshUi()
                        },
                    )
                }
                for (lang in languages) {
                    val selected = if (pickerMode == PickerMode.SOURCE) {
                        lang.code.equals(sourceCode, ignoreCase = true)
                    } else {
                        lang.code.equals(targetCode, ignoreCase = true)
                    }
                    row.addView(
                        buildLanguageChip(
                            context = context,
                            label = lang.englishName,
                            selected = selected,
                            textColor = textColor,
                            accentColor = accentColor,
                            hairline = hairline,
                            density = density,
                        ) {
                            if (pickerMode == PickerMode.SOURCE) {
                                bridge.setInlineTranslateSourceCode(lang.code)
                            } else {
                                bridge.setInlineTranslateTargetCode(lang.code)
                            }
                            pickerMode = PickerMode.NONE
                            refreshUi()
                        },
                    )
                }
            }
        }

        // Row B pill + action button
        pillText?.apply {
            text = statusMessage ?: context.getString(R.string.kb_translate_hint)
            val tint = when {
                statusIsError -> 0xFFFCA5A5.toInt()
                statusMessage != null -> textColor
                else -> ColorUtils.setAlphaComponent(textColor, 165)
            }
            setTextColor(tint)
            val glyph = ContextCompat.getDrawable(context, R.drawable.kb_ic_translate)?.mutate()
            val iconPx = (14f * density + 0.5f).toInt()
            glyph?.setBounds(0, 0, iconPx, iconPx)
            glyph?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN)
            setCompoundDrawablesRelative(glyph, null, null, null)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 15f * density
                setColor(pillSurface)
                setStroke((1f * density).toInt().coerceAtLeast(1), hairline)
            }
        }

        actionBtn?.apply {
            val isUndo = pendingUndo != null
            text = when {
                isUndo -> context.getString(R.string.kb_translate_undo)
                isTranslating -> context.getString(R.string.kb_overflow_close)
                else -> context.getString(R.string.kb_translate_action)
            }
            setTextColor(if (isUndo) 0xFF111318.toInt() else Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(if (isUndo) Color.WHITE else accentColor)
            }
        }
    }

    private fun buildLanguageChip(
        context: Context,
        label: String,
        selected: Boolean,
        textColor: Int,
        accentColor: Int,
        hairline: Int,
        density: Float,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(if (selected) Color.WHITE else textColor)
        setPadding((10f * density).toInt(), (4f * density).toInt(), (10f * density).toInt(), (4f * density).toInt())
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            (28f * density).toInt(),
        ).apply {
            marginEnd = (6f * density).toInt()
        }
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(if (selected) accentColor else Color.TRANSPARENT)
            setStroke((1f * density).toInt().coerceAtLeast(1), if (selected) accentColor else hairline)
        }
        setOnClickListener {
            triggerPressHaptic(it)
            onClick()
        }
    }

    private fun triggerPressHaptic(view: View) {
        runCatching {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
        }
    }
}
