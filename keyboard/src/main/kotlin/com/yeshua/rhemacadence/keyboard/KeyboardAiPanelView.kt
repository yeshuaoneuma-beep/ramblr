// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.ColorInt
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

/**
 * Full-area in-keyboard AI Polish panel hosted inside [helium314.keyboard.latin.KeyboardWrapperView].
 *
 * Design & visual guarantees:
 * - Root background is strictly [Color.TRANSPARENT] so `mMainKeyboardFrame`'s active palette,
 *   frosted-glass alpha, or 0% Outlined/Minimal canvas spans seamlessly without double-painting.
 * - Contrast-safe foreground resolution (>= 4.5:1) across Light, Dark, Custom, and all 4
 *   High-Contrast themes via [KeyboardOverflowPanelView.resolveContrastSafeTextColor] and
 *   [KeyboardOverflowPanelView.bestBlackOrWhiteOn].
 * - Responsive sizing for Docked, One-Handed, Compact Floating, and Full Float modes.
 */
class KeyboardAiPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    data class UiModel(
        val state: KeyboardAiPolishController.State = KeyboardAiPolishController.State.IDLE,
        val selectedMode: PolishMode? = null,
        val engineInfo: AiPolishEngineInfo = AiPolishEngineInfo(
            isAvailable = false,
            providerLabel = "Setup needed",
        ),
        val engineStatus: KeyboardEngineStatus = KeyboardEngineStatus.UNINITIALIZED,
        val statusMessage: String = "",
        val previewText: String = "",
        val appliedText: String = "",
        val providerLabel: String? = null,
        val canUndoToOriginal: Boolean = false,
        val isSecurityBlocked: Boolean = false,
        val showOpenSettings: Boolean = false,
    )

    var onModeSelected: ((PolishMode) -> Unit)? = null
    var onApplyClicked: (() -> Unit)? = null
    var onUndoClicked: (() -> Unit)? = null
    var onCancelClicked: (() -> Unit)? = null
    var onCloseClicked: (() -> Unit)? = null
    var onOpenSettingsClicked: (() -> Unit)? = null

    private var lastModel: UiModel = UiModel()
    private val contentRoot: LinearLayout

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = true
        contentRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(contentRoot)
    }

    fun render(model: UiModel) {
        lastModel = model
        rebuildUi(model)
    }

    fun refreshThemeColors() {
        setBackgroundColor(Color.TRANSPARENT)
        rebuildUi(lastModel)
    }

    private data class Palette(
        @ColorInt val textColor: Int,
        @ColorInt val secondaryTextColor: Int,
        @ColorInt val accentColor: Int,
        @ColorInt val primaryFill: Int,
        @ColorInt val primaryText: Int,
        @ColorInt val chipFill: Int,
        @ColorInt val chipText: Int,
        @ColorInt val chipStroke: Int,
        @ColorInt val cardFill: Int,
        @ColorInt val cardStroke: Int,
        @ColorInt val pillFill: Int,
        @ColorInt val pillText: Int,
        @ColorInt val shadowColor: Int,
        val transparencyStyle: KeyboardTransparencyStyle,
        val isHighContrast: Boolean,
        val needsShadow: Boolean,
        val compact: Boolean,
    )

    private fun resolvePalette(): Palette {
        val settingsValues = Settings.getValues()
        val colors = settingsValues?.mColors
        val oneUi = colors as? OneUiKeyboardColors
        val compact = settingsValues?.isCompactWidthMode() == true
        val isHighContrast = oneUi?.spec?.isHighContrast == true
        val transparencyStyle = colors?.getTransparencyStyle() ?: KeyboardTransparencyStyle.FROSTED
        val effectiveGlassAlpha = oneUi?.effectiveSurfaceGlassAlphaPercent ?: 100
        val needsShadow = colors?.needsAdaptiveContrastShadow() == true

        val canvasOpaque = ColorUtils.setAlphaComponent(
            oneUi?.spec?.canvasBackground ?: colors?.get(ColorType.MAIN_BACKGROUND) ?: 0xFF161920.toInt(),
            0xFF,
        )
        val preferredText = oneUi?.spec?.keyText ?: colors?.get(ColorType.KEY_TEXT) ?: Color.WHITE
        val accentRaw = oneUi?.spec?.accent
            ?: colors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
            ?: 0xFF2563EB.toInt()
        val keyFillOpaque = ColorUtils.setAlphaComponent(
            oneUi?.spec?.keyFill ?: colors?.get(ColorType.KEY_BACKGROUND) ?: ColorUtils.blendARGB(canvasOpaque, preferredText, 0.10f),
            0xFF,
        )
        val badgeOpaque = ColorUtils.setAlphaComponent(
            colors?.getToolbarIconBadgeColor() ?: ColorUtils.blendARGB(canvasOpaque, preferredText, 0.14f),
            0xFF,
        )
        val isDark = ColorUtils.calculateLuminance(canvasOpaque) < 0.45

        val textColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(preferredText, canvasOpaque)
        val secondaryTextColor = ColorUtils.blendARGB(textColor, canvasOpaque, 0.22f).let { candidate ->
            KeyboardOverflowPanelView.resolveContrastSafeTextColor(candidate, canvasOpaque)
        }
        val shadowColor = if (ColorUtils.calculateLuminance(textColor) >= 0.45) 0xCC000000.toInt() else 0xCCFFFFFF.toInt()
        val wireframeStroke = ColorUtils.setAlphaComponent(textColor, if (isHighContrast) 0xFF else 0xA8)

        val primaryFill = when {
            isHighContrast -> badgeOpaque
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> Color.TRANSPARENT
            transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> ColorUtils.setAlphaComponent(accentRaw, 0xCC)
            else -> ColorUtils.setAlphaComponent(accentRaw, 0xFF)
        }
        val primaryText = when {
            isHighContrast -> KeyboardOverflowPanelView.resolveContrastSafeTextColor(accentRaw, badgeOpaque)
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED ->
                KeyboardOverflowPanelView.resolveContrastSafeTextColor(accentRaw, canvasOpaque)
            else -> KeyboardOverflowPanelView.bestBlackOrWhiteOn(ColorUtils.setAlphaComponent(accentRaw, 0xFF))
        }

        val glassScale = (effectiveGlassAlpha / 100f).coerceIn(0f, 1f)
        val chipFill = when {
            isHighContrast -> badgeOpaque
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED ||
                transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> Color.TRANSPARENT
            effectiveGlassAlpha < 98 -> ColorUtils.setAlphaComponent(
                badgeOpaque,
                (170 * glassScale).toInt().coerceIn(48, 220),
            )
            else -> badgeOpaque
        }
        val chipRefSurface = if (Color.alpha(chipFill) >= 180) ColorUtils.setAlphaComponent(chipFill, 0xFF) else canvasOpaque
        val chipText = KeyboardOverflowPanelView.resolveContrastSafeTextColor(textColor, chipRefSurface)
        val chipStroke = when {
            isHighContrast -> textColor
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> wireframeStroke
            transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> ColorUtils.setAlphaComponent(textColor, 0x55)
            else -> ColorUtils.setAlphaComponent(textColor, if (isDark) 0x26 else 0x1E)
        }

        val cardFill = when {
            isHighContrast -> badgeOpaque
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED ||
                transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> Color.TRANSPARENT
            effectiveGlassAlpha < 98 -> ColorUtils.setAlphaComponent(
                keyFillOpaque,
                (190 * glassScale).toInt().coerceIn(56, 235),
            )
            else -> keyFillOpaque
        }
        val cardStroke = when {
            isHighContrast -> textColor
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> wireframeStroke
            transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> Color.TRANSPARENT
            else -> ColorUtils.setAlphaComponent(textColor, if (isDark) 0x24 else 0x1A)
        }

        val pillFill = when {
            isHighContrast -> badgeOpaque
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED ||
                transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> Color.TRANSPARENT
            else -> ColorUtils.setAlphaComponent(badgeOpaque, if (effectiveGlassAlpha < 98) 140 else 210)
        }
        val pillRefSurface = if (Color.alpha(pillFill) >= 160) ColorUtils.setAlphaComponent(pillFill, 0xFF) else canvasOpaque
        val pillText = KeyboardOverflowPanelView.resolveContrastSafeTextColor(textColor, pillRefSurface)

        return Palette(
            textColor = textColor,
            secondaryTextColor = secondaryTextColor,
            accentColor = accentRaw,
            primaryFill = primaryFill,
            primaryText = primaryText,
            chipFill = chipFill,
            chipText = chipText,
            chipStroke = chipStroke,
            cardFill = cardFill,
            cardStroke = cardStroke,
            pillFill = pillFill,
            pillText = pillText,
            shadowColor = shadowColor,
            transparencyStyle = transparencyStyle,
            isHighContrast = isHighContrast,
            needsShadow = needsShadow,
            compact = compact,
        )
    }

    private fun rebuildUi(model: UiModel) {
        contentRoot.removeAllViews()
        setBackgroundColor(Color.TRANSPARENT)
        val palette = resolvePalette()
        val padH = dp(if (palette.compact) 8 else 12)
        val padV = dp(if (palette.compact) 6 else 8)
        contentRoot.setPadding(padH, padV, padH, padV)

        // 1. Header bar: Title + Live Engine/Provider Readiness Pill + Undo / Original + Close
        contentRoot.addView(buildHeaderBar(model, palette))

        // 2. 1-Tap Preset Chips row (Fix Grammar, Shorter, Professional, Casual)
        contentRoot.addView(buildPresetChipsRow(model, palette))

        // 3. Scrollable Body Card (layout_weight = 1)
        contentRoot.addView(buildBodyCard(model, palette))
    }

    private fun buildHeaderBar(model: UiModel, palette: Palette): LinearLayout {
        val gap = dp(if (palette.compact) 5 else 8)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(if (palette.compact) 5 else 7)
            }
        }

        val title = TextView(context).apply {
            id = R.id.kb_ai_polish_header_title
            text = str(R.string.kb_ai_polish_panel_title, "AI Polish")
            setTextColor(palette.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact) 13f else 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            applyAdaptiveShadow(this, palette)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = gap
            }
        }
        header.addView(title)

        // Live Engine / Provider Readiness Pill
        val enginePill = buildEngineReadinessPill(model, palette).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = gap
            }
        }
        header.addView(enginePill)

        // Flexible spacer
        header.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            },
        )

        // Undo / Original button in header whenever canUndoToOriginal == true
        val undoBtn = buildActionButton(
            id = R.id.kb_ai_polish_undo_btn,
            label = str(R.string.kb_ai_polish_undo_original, "Undo / Original"),
            primary = false,
            palette = palette,
            compactHeight = true,
        ) {
            onUndoClicked?.invoke()
        }.apply {
            visibility = if (model.canUndoToOriginal) View.VISIBLE else View.GONE
            (layoutParams as LinearLayout.LayoutParams).marginEnd = gap
        }
        header.addView(undoBtn)

        // Close button
        val closeSize = dp(if (palette.compact) 28 else 32)
        val closePad = dp(if (palette.compact) 5 else 6)
        val closeBtn = ImageButton(context, null, 0).apply {
            id = R.id.kb_ai_polish_close_btn
            layoutParams = LinearLayout.LayoutParams(closeSize, closeSize)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(closePad, closePad, closePad, closePad)
            contentDescription = str(R.string.kb_ai_polish_close, "Close AI Polish")
            background = makePillDrawable(
                fill = palette.chipFill,
                strokeColor = palette.chipStroke,
                strokeDp = if (palette.isHighContrast || palette.transparencyStyle == KeyboardTransparencyStyle.OUTLINED) 1.1f else 0f,
                cornerDp = 16f,
            )
            val icon = ContextCompat.getDrawable(context, R.drawable.kb_ic_close)?.mutate()
            icon?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                palette.chipText,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(icon)
            setOnClickListener { view ->
                performClickHaptic(view)
                onCloseClicked?.invoke()
            }
        }
        header.addView(closeBtn)

        return header
    }

    private fun buildEngineReadinessPill(model: UiModel, palette: Palette): LinearLayout {
        val pill = LinearLayout(context).apply {
            id = R.id.kb_ai_polish_engine_pill
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(if (palette.compact) 6 else 8), dp(3), dp(if (palette.compact) 6 else 8), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpFloat(10f)
                setColor(palette.pillFill)
                val strokeW = when {
                    palette.isHighContrast -> dp(1)
                    palette.transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> dp(1)
                    else -> 0
                }
                if (strokeW > 0) {
                    setStroke(strokeW, palette.chipStroke)
                }
            }
        }

        val dotColor = resolveReadinessDotColor(model)
        val dotSize = dp(if (palette.compact) 6 else 7)
        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginEnd = dp(5)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        }
        pill.addView(dot)

        val pillText = TextView(context).apply {
            text = formatEnginePillText(model)
            setTextColor(palette.pillText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact) 10.5f else 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            applyAdaptiveShadow(this, palette)
        }
        pill.addView(pillText)

        return pill
    }

    private fun buildPresetChipsRow(model: UiModel, palette: Palette): HorizontalScrollView {
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(if (palette.compact) 6 else 8)
            }
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val chipsEnabled = !model.isSecurityBlocked && model.engineInfo.isAvailable
        val presets = listOf(
            Triple(R.id.kb_ai_polish_mode_fix_btn, str(R.string.kb_ai_polish_mode_fix_grammar, "Fix Grammar"), PolishMode.FIX),
            Triple(R.id.kb_ai_polish_mode_shorter_btn, str(R.string.kb_ai_polish_mode_shorter, "Shorter"), PolishMode.SHORTER),
            Triple(R.id.kb_ai_polish_mode_formal_btn, str(R.string.kb_ai_polish_mode_professional, "Professional"), PolishMode.FORMAL),
            Triple(R.id.kb_ai_polish_mode_casual_btn, str(R.string.kb_ai_polish_mode_casual, "Casual"), PolishMode.CASUAL),
        )

        val gap = dp(if (palette.compact) 5 else 7)
        presets.forEachIndexed { idx, (btnId, label, mode) ->
            val isSelected = model.selectedMode == mode
            val isFixPrimary = mode == PolishMode.FIX && (model.selectedMode == null || isSelected)
            val useAccent = isSelected || isFixPrimary
            val chip = buildPresetChip(
                id = btnId,
                label = label,
                accented = useAccent,
                selected = isSelected,
                enabled = chipsEnabled,
                palette = palette,
                marginEndPx = if (idx < presets.lastIndex) gap else 0,
            ) {
                onModeSelected?.invoke(mode)
            }
            row.addView(chip)
        }

        scroll.addView(row)
        return scroll
    }

    private fun buildPresetChip(
        id: Int,
        label: String,
        accented: Boolean,
        selected: Boolean,
        enabled: Boolean,
        palette: Palette,
        marginEndPx: Int,
        onClick: () -> Unit,
    ): TextView {
        val fill = if (accented) palette.primaryFill else palette.chipFill
        val fg = if (accented) palette.primaryText else palette.chipText
        val strokeColor = when {
            palette.isHighContrast -> fg
            selected -> palette.accentColor
            accented && palette.transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> palette.accentColor
            else -> palette.chipStroke
        }
        val strokeDp = when {
            palette.isHighContrast -> 1.3f
            selected -> 1.5f
            palette.transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> 1.1f
            palette.transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> 0.8f
            else -> 0.8f
        }
        val padH = dp(if (palette.compact) 10 else 13)
        val padV = dp(if (palette.compact) 5 else 6)
        val heightPx = dp(if (palette.compact) 30 else 34)

        return TextView(context).apply {
            this.id = id
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact) 11.5f else 12.5f)
            if (accented || selected) {
                setTypeface(typeface, Typeface.BOLD)
            }
            maxLines = 1
            gravity = Gravity.CENTER
            isSelected = selected
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.42f
            setPadding(padH, padV, padH, padV)
            if (!accented || palette.transparencyStyle != KeyboardTransparencyStyle.FROSTED) {
                applyAdaptiveShadow(this, palette)
            }
            background = makePillDrawable(
                fill = fill,
                strokeColor = strokeColor,
                strokeDp = strokeDp,
                cornerDp = 17f,
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                heightPx,
            ).apply {
                marginEnd = marginEndPx
            }
            setOnClickListener { view ->
                if (!isEnabled) return@setOnClickListener
                performClickHaptic(view)
                onClick()
            }
        }
    }

    private fun buildBodyCard(model: UiModel, palette: Palette): ScrollView {
        val scroll = ScrollView(context).apply {
            id = R.id.kb_ai_polish_body_scroll
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpFloat(14f)
                setColor(palette.cardFill)
                val strokeW = when {
                    palette.isHighContrast -> dp(1)
                    palette.transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> dp(1)
                    palette.transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> 0
                    else -> dp(1)
                }
                if (strokeW > 0 && palette.cardStroke != Color.TRANSPARENT) {
                    setStroke(strokeW, palette.cardStroke)
                }
            }
        }

        val cardBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = dp(if (palette.compact) 10 else 12)
            setPadding(pad, pad, pad, pad)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val textSp = if (palette.compact) 12.5f else 13.5f
        val bodyTextColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(
            palette.textColor,
            if (Color.alpha(palette.cardFill) >= 160) ColorUtils.setAlphaComponent(palette.cardFill, 0xFF)
            else palette.cardFill.takeIf { Color.alpha(it) > 0 } ?: 0xFF161920.toInt(),
        ).let { resolved ->
            if (palette.transparencyStyle != KeyboardTransparencyStyle.FROSTED) palette.textColor else resolved
        }

        when (model.state) {
            KeyboardAiPolishController.State.IDLE,
            KeyboardAiPolishController.State.MODE_PICKER -> {
                cardBody.gravity = Gravity.CENTER
                val prompt = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = str(
                        R.string.kb_ai_polish_ready_prompt,
                        "Tap Fix Grammar or a tone preset to polish your text",
                    )
                    setTextColor(palette.secondaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    gravity = Gravity.CENTER
                    applyAdaptiveShadow(this, palette)
                }
                cardBody.addView(prompt)
            }

            KeyboardAiPolishController.State.RUNNING -> {
                cardBody.gravity = Gravity.CENTER_VERTICAL
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                val spinnerSize = dp(if (palette.compact) 18 else 22)
                val progress = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                    id = R.id.kb_ai_polish_progress
                    isIndeterminate = true
                    indeterminateDrawable?.mutate()?.colorFilter =
                        BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                            palette.accentColor,
                            BlendModeCompat.SRC_IN,
                        )
                    layoutParams = LinearLayout.LayoutParams(spinnerSize, spinnerSize).apply {
                        marginEnd = dp(10)
                    }
                }
                val status = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = model.statusMessage.ifBlank { str(R.string.kb_ai_polish_running, "Polishing…") }
                    setTextColor(bodyTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    applyAdaptiveShadow(this, palette)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                val cancelBtn = buildActionButton(
                    id = R.id.kb_ai_polish_cancel_btn,
                    label = str(R.string.kb_ai_polish_cancel, "Cancel"),
                    primary = false,
                    palette = palette,
                ) {
                    onCancelClicked?.invoke()
                }
                row.addView(progress)
                row.addView(status)
                row.addView(cancelBtn)
                cardBody.addView(row)
            }

            KeyboardAiPolishController.State.PREVIEW_READY -> {
                cardBody.gravity = Gravity.TOP
                val preview = TextView(context).apply {
                    id = R.id.kb_ai_polish_preview_text
                    text = model.previewText
                    setTextColor(bodyTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    setLineSpacing(dpFloat(2f), 1.0f)
                    applyAdaptiveShadow(this, palette)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = dp(10)
                    }
                }
                cardBody.addView(preview)

                val footer = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                val sourceLabel = TextView(context).apply {
                    id = R.id.kb_ai_polish_provider_label
                    text = model.providerLabel?.takeIf { it.isNotBlank() } ?: model.engineInfo.providerLabel
                    setTextColor(palette.secondaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact) 11f else 11.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    applyAdaptiveShadow(this, palette)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                val applyBtn = buildActionButton(
                    id = R.id.kb_ai_polish_apply_btn,
                    label = str(R.string.kb_ai_polish_apply, "Apply"),
                    primary = true,
                    palette = palette,
                ) {
                    onApplyClicked?.invoke()
                }
                footer.addView(sourceLabel)
                footer.addView(applyBtn)
                cardBody.addView(footer)
            }

            KeyboardAiPolishController.State.APPLIED -> {
                cardBody.gravity = Gravity.TOP
                val confirm = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = str(R.string.kb_ai_polish_applied, "Applied")
                    setTextColor(palette.accentColor.let { accent ->
                        if (palette.isHighContrast) palette.textColor else accent
                    })
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact) 11.5f else 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    applyAdaptiveShadow(this, palette)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = dp(4)
                    }
                }
                cardBody.addView(confirm)

                if (model.appliedText.isNotBlank()) {
                    val appliedPreview = TextView(context).apply {
                        id = R.id.kb_ai_polish_preview_text
                        text = model.appliedText
                        setTextColor(bodyTextColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                        setLineSpacing(dpFloat(2f), 1.0f)
                        applyAdaptiveShadow(this, palette)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            bottomMargin = dp(10)
                        }
                    }
                    cardBody.addView(appliedPreview)
                }

                val footer = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                val sourceLabel = TextView(context).apply {
                    id = R.id.kb_ai_polish_provider_label
                    text = model.providerLabel?.takeIf { it.isNotBlank() } ?: model.engineInfo.providerLabel
                    setTextColor(palette.secondaryTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact) 11f else 11.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    applyAdaptiveShadow(this, palette)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                footer.addView(sourceLabel)

                if (model.canUndoToOriginal) {
                    val undoAction = buildActionButton(
                        id = View.generateViewId(),
                        label = str(R.string.kb_ai_polish_undo_original, "Undo / Original"),
                        primary = true,
                        palette = palette,
                    ) {
                        onUndoClicked?.invoke()
                    }
                    footer.addView(undoAction)
                }
                cardBody.addView(footer)
            }

            KeyboardAiPolishController.State.STATUS -> {
                cardBody.gravity = Gravity.CENTER
                val statusMsg = TextView(context).apply {
                    id = R.id.kb_ai_polish_status_text
                    text = model.statusMessage
                    setTextColor(bodyTextColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
                    gravity = Gravity.CENTER
                    applyAdaptiveShadow(this, palette)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (model.showOpenSettings && !model.isSecurityBlocked) {
                            bottomMargin = dp(10)
                        }
                    }
                }
                cardBody.addView(statusMsg)

                if (model.showOpenSettings && !model.isSecurityBlocked) {
                    val settingsBtn = buildActionButton(
                        id = R.id.kb_ai_polish_settings_btn,
                        label = str(R.string.kb_ai_polish_open_settings, "Open Settings"),
                        primary = true,
                        palette = palette,
                    ) {
                        onOpenSettingsClicked?.invoke()
                    }.apply {
                        (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL
                    }
                    cardBody.addView(settingsBtn)
                }
            }
        }

        scroll.addView(cardBody)
        return scroll
    }

    private fun buildActionButton(
        id: Int,
        label: String,
        primary: Boolean,
        palette: Palette,
        compactHeight: Boolean = false,
        onClick: () -> Unit,
    ): TextView {
        val fill = if (primary) palette.primaryFill else palette.chipFill
        val fg = if (primary) palette.primaryText else palette.chipText
        val strokeColor = when {
            palette.isHighContrast -> fg
            primary && palette.transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> palette.accentColor
            else -> palette.chipStroke
        }
        val strokeDp = when {
            palette.isHighContrast -> 1.2f
            palette.transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> 1.1f
            !primary -> 0.8f
            else -> 0f
        }
        val padH = dp(if (palette.compact || compactHeight) 10 else 14)
        val padV = dp(if (palette.compact || compactHeight) 4 else 6)
        val minH = dp(if (palette.compact || compactHeight) 28 else 34)

        return TextView(context).apply {
            this.id = id
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (palette.compact || compactHeight) 11.5f else 12.5f)
            if (primary) setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            gravity = Gravity.CENTER
            minHeight = minH
            setPadding(padH, padV, padH, padV)
            if (!primary || palette.transparencyStyle != KeyboardTransparencyStyle.FROSTED) {
                applyAdaptiveShadow(this, palette)
            }
            background = makePillDrawable(
                fill = fill,
                strokeColor = strokeColor,
                strokeDp = strokeDp,
                cornerDp = 16f,
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            setOnClickListener { view ->
                performClickHaptic(view)
                onClick()
            }
        }
    }

    private fun resolveReadinessDotColor(model: UiModel): Int = when {
        model.isSecurityBlocked -> 0xFF9CA3AF.toInt()
        !model.engineInfo.isAvailable -> 0xFFF59E0B.toInt()
        model.engineStatus != KeyboardEngineStatus.UNINITIALIZED &&
            (!model.engineStatus.jniLoaded ||
                model.engineStatus.mainDictStatus == MainDictStatus.ERROR ||
                model.engineStatus.mainDictStatus == MainDictStatus.INVALID_DICT ||
                model.engineStatus.mainDictStatus == MainDictStatus.MISSING_ASSET) -> 0xFFF59E0B.toInt()
        else -> 0xFF22C55E.toInt()
    }

    private fun formatEnginePillText(model: UiModel): String {
        val provider = model.engineInfo.providerLabel.ifBlank {
            str(R.string.kb_ai_polish_engine_setup_needed, "Setup needed")
        }
        if (model.isSecurityBlocked) {
            return "Protected"
        }
        val status = model.engineStatus
        if (status == KeyboardEngineStatus.UNINITIALIZED) {
            return provider
        }
        val engineSuffix = when {
            !status.jniLoaded -> "Engine offline"
            status.mainDictStatus == MainDictStatus.LOADED -> "Ready"
            status.mainDictStatus == MainDictStatus.LOADING -> "Loading"
            else -> "Degraded"
        }
        return "$provider • $engineSuffix"
    }

    private fun makePillDrawable(
        @ColorInt fill: Int,
        @ColorInt strokeColor: Int,
        strokeDp: Float,
        cornerDp: Float,
    ): StateListDrawable {
        val strokePx = if (strokeDp > 0f && strokeColor != Color.TRANSPARENT) {
            dpFloat(strokeDp).toInt().coerceAtLeast(1)
        } else {
            0
        }
        val radius = dpFloat(cornerDp)
        val pressedFill = if (Color.alpha(fill) < 20) {
            ColorUtils.setAlphaComponent(strokeColor.takeIf { it != Color.TRANSPARENT } ?: Color.WHITE, 36)
        } else if (ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(fill, 0xFF)) < 0.35) {
            ColorUtils.blendARGB(fill, Color.WHITE, 0.18f)
        } else {
            ColorUtils.blendARGB(fill, Color.BLACK, 0.14f)
        }
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }
        val pressed = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pressedFill)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private fun applyAdaptiveShadow(tv: TextView, palette: Palette) {
        if (palette.needsShadow && !palette.isHighContrast) {
            tv.setShadowLayer(dpFloat(2.5f), 0f, dpFloat(0.8f), palette.shadowColor)
        } else {
            tv.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    private fun performClickHaptic(view: View) {
        runCatching {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
        }
    }

    private fun str(@StringRes resId: Int, fallback: String): String =
        runCatching { context.getString(resId) }.getOrDefault(fallback)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun dpFloat(value: Float): Float =
        value * resources.displayMetrics.density
}
