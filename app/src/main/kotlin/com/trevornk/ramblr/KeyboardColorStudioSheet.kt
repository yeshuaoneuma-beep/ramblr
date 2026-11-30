package com.trevornk.ramblr

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.yeshua.rhemacadence.keyboard.CustomThemeColors
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import kotlin.math.roundToInt

/**
 * Pure-Android Color Spectrum & Blending Studio bottom sheet for Theme Park keyboard customisation.
 *
 * Features:
 * - Spectrum tab: continuous 2D Saturation x Value plane + 360-degree rainbow Hue bar + quick swatches.
 * - Blend tab: two tappable Color A / Color B wells, live gradient-track Blend ratio (0%..100%) slider,
 *   and optional 2-color gradient strand with angle selector (Horizontal 0, Diagonal 45, Vertical 90)
 *   for Surface and Key fill slots.
 * - Live preview header with editable #RRGGBB hex input and inline validation.
 */
object KeyboardColorStudioSheet {

    private const val LP_MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private const val LP_WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    data class ColorStudioResult(
        @ColorInt val color: Int,
        @ColorInt val endColor: Int,
        val gradientEnabled: Boolean,
        val gradientAngleDegrees: Int,
    )

    private val QUICK_SWATCHES = intArrayOf(
        0xFF000000.toInt(),
        0xFF121316.toInt(),
        0xFF1E2026.toInt(),
        0xFF2B2E36.toInt(),
        0xFF3B4252.toInt(),
        0xFFFFFFFF.toInt(),
        0xFFF1F5F9.toInt(),
        0xFF2563EB.toInt(),
        0xFF0EA5E9.toInt(),
        0xFF10B981.toInt(),
        0xFFF59E0B.toInt(),
        0xFFEF4444.toInt(),
        0xFF8B5CF6.toInt(),
        0xFFEC4899.toInt(),
    )

    @ColorInt
    fun blendColors(@ColorInt colorA: Int, @ColorInt colorB: Int, ratio: Float): Int {
        val opaqueA = colorA or 0xFF000000.toInt()
        val opaqueB = colorB or 0xFF000000.toInt()
        return ColorUtils.blendARGB(opaqueA, opaqueB, ratio.coerceIn(0f, 1f)) or 0xFF000000.toInt()
    }

    @ColorInt
    fun hsvToOpaqueColor(hue: Float, saturation: Float, value: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        return Color.HSVToColor(floatArrayOf(h, saturation.coerceIn(0f, 1f), value.coerceIn(0f, 1f))) or
            0xFF000000.toInt()
    }

    fun colorToHsv(@ColorInt color: Int): FloatArray {
        val out = FloatArray(3)
        Color.colorToHSV(color or 0xFF000000.toInt(), out)
        return out
    }

    fun show(
        context: Context,
        title: String,
        @ColorInt initialColor: Int,
        supportsGradient: Boolean = false,
        @ColorInt initialEndColor: Int = initialColor,
        initialGradientEnabled: Boolean = false,
        initialGradientAngleDegrees: Int = 0,
        onApply: (ColorStudioResult) -> Unit,
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val primaryText = OneUiComponents.attrColor(context, android.R.attr.textColorPrimary)
        val secondaryText = OneUiComponents.attrColor(context, android.R.attr.textColorSecondary)
        val accent = OneUiComponents.attrColor(context, com.google.android.material.R.attr.colorPrimary)
        val dangerColor = ContextCompat.getColor(context, R.color.oneui_danger_red)
        val pillSurface = ContextCompat.getColor(context, R.color.oneui_pill_surface)
        val borderColor = ContextCompat.getColor(context, R.color.oneui_card_border)

        val startOpaque = initialColor or 0xFF000000.toInt()
        val endOpaque = if (initialGradientEnabled && supportsGradient) {
            initialEndColor or 0xFF000000.toInt()
        } else {
            ColorUtils.blendARGB(startOpaque, accent, 0.45f) or 0xFF000000.toInt()
        }

        var selectedTab = if (supportsGradient && initialGradientEnabled) 1 else 0
        var spectrumColor = startOpaque
        var colorA = startOpaque
        var colorB = endOpaque
        var activeWell = 0 // 0 = Color A, 1 = Color B
        var blendRatio = 0.5f
        var gradientEnabled = supportsGradient && initialGradientEnabled
        var gradientAngle = CustomThemeColors.normalizeGradientAngle(initialGradientAngleDegrees)
        var updatingHexProgrammatically = false

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet_surface)
            setPadding(0, dp(context, 18), 0, dp(context, 16))
        }

        // Header: title + Cancel / Apply actions
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), 0, dp(context, 16), dp(context, 10))
        }
        headerRow.addView(TextView(context).apply {
            text = title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        })

        val cancelBtn = TextView(context).apply {
            text = "Cancel"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(secondaryText)
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
            setOnClickListener {
                UiTapHaptics.tick(this)
                dialog.dismiss()
            }
        }
        val applyBtn = TextView(context).apply {
            text = "Apply"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(dp(context, 12), dp(context, 8), dp(context, 10), dp(context, 8))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
        }
        headerRow.addView(cancelBtn)
        headerRow.addView(applyBtn)
        root.addView(headerRow)

        // Live preview pill + editable #RRGGBB hex input
        val previewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 24), dp(context, 4), dp(context, 24), dp(context, 8))
        }
        val previewPill = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 72), dp(context, 38)).apply {
                marginEnd = dp(context, 14)
            }
        }
        val hexInput = EditText(context).apply {
            hint = "#RRGGBB"
            textSize = 15f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = OneUiComponents.flatUnderlineBg(context)
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        }
        previewRow.addView(previewPill)
        previewRow.addView(hexInput)
        root.addView(previewRow)

        val errorText = TextView(context).apply {
            text = "Enter a valid 6-digit hex color (e.g. #2563EB)"
            textSize = 12f
            setTextColor(dangerColor)
            visibility = View.GONE
            setPadding(dp(context, 24), 0, dp(context, 24), dp(context, 6))
        }
        root.addView(errorText)

        // Two-pill tab toggle: Spectrum | Blend
        val tabHost = FrameLayout(context)
        val bodyHost = FrameLayout(context)
        root.addView(tabHost)

        val bodyScroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
            addView(bodyHost)
        }
        root.addView(bodyScroll)

        fun currentEffectiveColor(): Int = when {
            selectedTab == 0 -> spectrumColor
            gradientEnabled -> colorA
            else -> blendColors(colorA, colorB, blendRatio)
        }

        fun currentHexTargetColor(): Int = when {
            selectedTab == 0 -> spectrumColor
            activeWell == 0 -> colorA
            else -> colorB
        }

        fun syncHexInput(@ColorInt color: Int) {
            val formatted = KeyboardSettingsPolicy.formatHexColor(color)
            if (hexInput.text?.toString().equals(formatted, ignoreCase = true)) return
            updatingHexProgrammatically = true
            hexInput.setText(formatted)
            hexInput.setSelection(formatted.length)
            updatingHexProgrammatically = false
            errorText.visibility = View.GONE
        }

        fun updatePreviewPill() {
            val radius = dp(context, 19).toFloat()
            val strokePx = dp(context, 1).coerceAtLeast(1)
            val stroke = OneUiComponents.hairlineColor(context)
            previewPill.background = if (selectedTab == 1 && supportsGradient && gradientEnabled) {
                GradientDrawable(
                    OneUiKeyboardColors.gradientOrientation(gradientAngle),
                    intArrayOf(colorA, colorB),
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setStroke(strokePx, stroke)
                }
            } else {
                OneUiComponents.roundedBg(
                    fillColor = currentEffectiveColor(),
                    radiusPx = radius,
                    strokeWidthPx = strokePx,
                    strokeColor = stroke,
                )
            }
        }

        // References updated when the active tab is rendered so hex edits can sync pickers live
        var syncActiveTabPickers: ((Int) -> Unit)? = null

        fun buildQuickSwatchStrip(onPick: (Int) -> Unit): LinearLayout {
            val stripHost = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 24), dp(context, 10), dp(context, 24), dp(context, 4))
            }
            val row1 = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                    bottomMargin = dp(context, 8)
                }
            }
            val row2 = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
            }
            QUICK_SWATCHES.forEachIndexed { idx, color ->
                val targetRow = if (idx < 7) row1 else row2
                val holder = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(context, 36), 1f)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        UiTapHaptics.tick(this)
                        onPick(color)
                    }
                }
                holder.addView(View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                        setStroke(1, OneUiComponents.hairlineColor(context))
                    }
                    layoutParams = FrameLayout.LayoutParams(dp(context, 26), dp(context, 26), Gravity.CENTER)
                })
                targetRow.addView(holder)
            }
            stripHost.addView(row1)
            stripHost.addView(row2)
            return stripHost
        }

        fun renderTab() {
            tabHost.removeAllViews()
            tabHost.addView(
                KeyboardSettingsPickers.buildTwoPillTabToggle(
                    context = context,
                    leftLabel = "Spectrum",
                    rightLabel = "Blend",
                    selectedIndex = selectedTab,
                ) { next ->
                    if (selectedTab != next) {
                        selectedTab = next
                        if (selectedTab == 0) {
                            gradientEnabled = false
                        }
                        renderTab()
                    }
                },
            )

            bodyHost.removeAllViews()
            if (selectedTab == 0) {
                val panel = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val hsv = colorToHsv(spectrumColor)
                val satValPlane = SatValPlaneView(context).apply {
                    setHsv(hsv[0], hsv[1], hsv[2])
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 180)).apply {
                        marginStart = dp(context, 24)
                        marginEnd = dp(context, 24)
                        bottomMargin = dp(context, 12)
                    }
                }
                val hueBar = HueBarView(context).apply {
                    setHue(hsv[0])
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 32)).apply {
                        marginStart = dp(context, 24)
                        marginEnd = dp(context, 24)
                    }
                }
                satValPlane.onColorChanged = { c ->
                    spectrumColor = c
                    updatePreviewPill()
                    syncHexInput(c)
                }
                hueBar.onHueChanged = { h ->
                    satValPlane.setHue(h)
                    spectrumColor = satValPlane.currentColor()
                    updatePreviewPill()
                    syncHexInput(spectrumColor)
                }
                syncActiveTabPickers = { color ->
                    val nextHsv = colorToHsv(color)
                    hueBar.setHue(nextHsv[0])
                    satValPlane.setHsv(nextHsv[0], nextHsv[1], nextHsv[2])
                }

                panel.addView(satValPlane)
                panel.addView(hueBar)
                panel.addView(buildQuickSwatchStrip { picked ->
                    spectrumColor = picked
                    syncActiveTabPickers?.invoke(picked)
                    updatePreviewPill()
                    syncHexInput(picked)
                })
                bodyHost.addView(panel)
                syncHexInput(spectrumColor)
            } else {
                val panel = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }

                // Color A and Color B tappable wells
                val wellsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(context, 24), dp(context, 4), dp(context, 24), dp(context, 10))
                }

                lateinit var wellACard: LinearLayout
                lateinit var wellBCard: LinearLayout
                lateinit var wellASwatch: View
                lateinit var wellBSwatch: View
                lateinit var wellAHex: TextView
                lateinit var wellBHex: TextView
                lateinit var blendSeekBar: SeekBar
                lateinit var blendRatioLabel: TextView
                lateinit var inlineHueBar: HueBarView
                lateinit var inlineSatVal: SatValPlaneView

                fun updateBlendTrack() {
                    val trackBg = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(colorA, colorB),
                    ).apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(context, 6).toFloat()
                        setStroke(1, OneUiComponents.hairlineColor(context))
                    }
                    blendSeekBar.progressDrawable = trackBg
                    val blended = blendColors(colorA, colorB, blendRatio)
                    blendSeekBar.thumbTintList = ColorStateList.valueOf(blended)
                }

                fun updateWellAppearance() {
                    fun styleWell(card: LinearLayout, swatch: View, hexView: TextView, color: Int, active: Boolean) {
                        card.background = OneUiComponents.roundedBg(
                            fillColor = pillSurface,
                            radiusPx = dp(context, 14).toFloat(),
                            strokeWidthPx = dp(context, if (active) 2 else 1).coerceAtLeast(1),
                            strokeColor = if (active) accent else borderColor,
                        )
                        swatch.background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(color)
                            setStroke(1, OneUiComponents.hairlineColor(context))
                        }
                        hexView.text = KeyboardSettingsPolicy.formatHexColor(color)
                    }
                    styleWell(wellACard, wellASwatch, wellAHex, colorA, activeWell == 0)
                    styleWell(wellBCard, wellBSwatch, wellBHex, colorB, activeWell == 1)
                    updateBlendTrack()
                    updatePreviewPill()
                }

                fun buildWell(wellIdx: Int, label: String): Triple<LinearLayout, View, TextView> {
                    val card = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
                        layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                            if (wellIdx == 0) marginEnd = dp(context, 10)
                        }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            UiTapHaptics.tick(this)
                            activeWell = wellIdx
                            val targetColor = if (activeWell == 0) colorA else colorB
                            val h = colorToHsv(targetColor)
                            inlineHueBar.setHue(h[0])
                            inlineSatVal.setHsv(h[0], h[1], h[2])
                            syncHexInput(targetColor)
                            updateWellAppearance()
                        }
                    }
                    val swatch = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)).apply {
                            marginEnd = dp(context, 10)
                        }
                    }
                    val col = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
                    }
                    col.addView(TextView(context).apply {
                        text = label
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(secondaryText)
                    })
                    val hexLabel = TextView(context).apply {
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(primaryText)
                    }
                    col.addView(hexLabel)
                    card.addView(swatch)
                    card.addView(col)
                    return Triple(card, swatch, hexLabel)
                }

                val (aCard, aSw, aHx) = buildWell(0, "Color A")
                val (bCard, bSw, bHx) = buildWell(1, "Color B")
                wellACard = aCard
                wellASwatch = aSw
                wellAHex = aHx
                wellBCard = bCard
                wellBSwatch = bSw
                wellBHex = bHx
                wellsRow.addView(wellACard)
                wellsRow.addView(wellBCard)
                panel.addView(wellsRow)

                // Compact inline Hue + Sat/Val picker for the selected well (A or B)
                val initialWellColor = if (activeWell == 0) colorA else colorB
                val wellHsv = colorToHsv(initialWellColor)
                inlineSatVal = SatValPlaneView(context).apply {
                    setHsv(wellHsv[0], wellHsv[1], wellHsv[2])
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 110)).apply {
                        marginStart = dp(context, 24)
                        marginEnd = dp(context, 24)
                        bottomMargin = dp(context, 8)
                    }
                }
                inlineHueBar = HueBarView(context).apply {
                    setHue(wellHsv[0])
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 26)).apply {
                        marginStart = dp(context, 24)
                        marginEnd = dp(context, 24)
                    }
                }

                fun assignActiveWellColor(@ColorInt nextColor: Int) {
                    if (activeWell == 0) colorA = nextColor else colorB = nextColor
                    updateWellAppearance()
                    syncHexInput(nextColor)
                }

                inlineSatVal.onColorChanged = { c -> assignActiveWellColor(c) }
                inlineHueBar.onHueChanged = { h ->
                    inlineSatVal.setHue(h)
                    assignActiveWellColor(inlineSatVal.currentColor())
                }
                syncActiveTabPickers = { color ->
                    val nextHsv = colorToHsv(color)
                    inlineHueBar.setHue(nextHsv[0])
                    inlineSatVal.setHsv(nextHsv[0], nextHsv[1], nextHsv[2])
                    updateWellAppearance()
                }

                panel.addView(inlineSatVal)
                panel.addView(inlineHueBar)

                // Blend ratio slider with live Color A -> Color B gradient track
                val blendHeader = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(context, 24), dp(context, 12), dp(context, 24), dp(context, 4))
                }
                blendHeader.addView(TextView(context).apply {
                    text = "Blend ratio"
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(primaryText)
                    layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
                })
                blendRatioLabel = TextView(context).apply {
                    text = "${(blendRatio * 100f).roundToInt()}%"
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accent)
                }
                blendHeader.addView(blendRatioLabel)
                panel.addView(blendHeader)

                blendSeekBar = SeekBar(context).apply {
                    max = 100
                    progress = (blendRatio * 100f).roundToInt()
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(context, 36)).apply {
                        marginStart = dp(context, 20)
                        marginEnd = dp(context, 20)
                    }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            blendRatio = (progress / 100f).coerceIn(0f, 1f)
                            blendRatioLabel.text = "$progress%"
                            updatePreviewPill()
                            if (fromUser) {
                                val blended = blendColors(colorA, colorB, blendRatio)
                                thumbTintList = ColorStateList.valueOf(blended)
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                        override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                    })
                }
                panel.addView(blendSeekBar)

                // Optional 2-color gradient strand (Surface and Key fill only)
                if (supportsGradient) {
                    panel.addView(OneUiComponents.hairlineDivider(context, 24, 24))
                    val directionRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(dp(context, 24), dp(context, 4), dp(context, 24), dp(context, 8))
                    }
                    val angleOptions = listOf(
                        0 to "Horizontal 0\u00b0",
                        45 to "Diagonal 45\u00b0",
                        90 to "Vertical 90\u00b0",
                    )
                    val anglePills = mutableListOf<Pair<Int, TextView>>()
                    fun refreshAnglePills() {
                        directionRow.visibility = if (gradientEnabled) View.VISIBLE else View.GONE
                        anglePills.forEach { (angle, pill) ->
                            val isSelected = angle == gradientAngle
                            pill.setTextColor(primaryText)
                            pill.typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            pill.background = OneUiComponents.roundedBg(
                                fillColor = pillSurface,
                                radiusPx = dp(context, 16).toFloat(),
                                strokeWidthPx = if (isSelected) OneUiComponents.dpFloat(context, 1.5f) else 1,
                                strokeColor = if (isSelected) accent else OneUiComponents.hairlineColor(context),
                            )
                        }
                    }
                    angleOptions.forEachIndexed { idx, (angle, label) ->
                        val pill = TextView(context).apply {
                            text = label
                            textSize = 12f
                            gravity = Gravity.CENTER
                            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
                            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                                if (idx < angleOptions.lastIndex) marginEnd = dp(context, 8)
                            }
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                UiTapHaptics.tick(this)
                                gradientAngle = angle
                                refreshAnglePills()
                                updatePreviewPill()
                            }
                        }
                        anglePills += angle to pill
                        directionRow.addView(pill)
                    }

                    val (gradToggleRow, _) = KeyboardSettingsPickers.switchRow(
                        context = context,
                        title = "Use as 2-color gradient strand",
                        subtitle = "Flow smoothly from Color A to Color B",
                        checked = gradientEnabled,
                    ) { enabled ->
                        gradientEnabled = enabled
                        refreshAnglePills()
                        updatePreviewPill()
                    }
                    panel.addView(gradToggleRow)
                    panel.addView(directionRow)
                    refreshAnglePills()
                }

                panel.addView(buildQuickSwatchStrip { picked ->
                    assignActiveWellColor(picked)
                    val h = colorToHsv(picked)
                    inlineHueBar.setHue(h[0])
                    inlineSatVal.setHsv(h[0], h[1], h[2])
                })

                bodyHost.addView(panel)
                updateWellAppearance()
                syncHexInput(currentHexTargetColor())
            }
            updatePreviewPill()
        }

        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingHexProgrammatically) return
                val parsed = KeyboardSettingsPolicy.parseHexColor(s?.toString().orEmpty())
                if (parsed != null) {
                    errorText.visibility = View.GONE
                    if (selectedTab == 0) {
                        spectrumColor = parsed
                    } else if (activeWell == 0) {
                        colorA = parsed
                    } else {
                        colorB = parsed
                    }
                    syncActiveTabPickers?.invoke(parsed)
                    updatePreviewPill()
                }
            }
        })

        applyBtn.setOnClickListener { btn ->
            val hexText = hexInput.text?.toString().orEmpty()
            val parsed = KeyboardSettingsPolicy.parseHexColor(hexText)
            if (parsed == null) {
                errorText.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (selectedTab == 0) {
                spectrumColor = parsed
            } else if (activeWell == 0) {
                colorA = parsed
            } else {
                colorB = parsed
            }
            UiTapHaptics.tick(btn)
            dialog.dismiss()
            val result = if (selectedTab == 1 && supportsGradient && gradientEnabled) {
                ColorStudioResult(
                    color = colorA,
                    endColor = colorB,
                    gradientEnabled = true,
                    gradientAngleDegrees = CustomThemeColors.normalizeGradientAngle(gradientAngle),
                )
            } else {
                val chosen = if (selectedTab == 0) spectrumColor else blendColors(colorA, colorB, blendRatio)
                ColorStudioResult(
                    color = chosen,
                    endColor = chosen,
                    gradientEnabled = false,
                    gradientAngleDegrees = gradientAngle,
                )
            }
            onApply(result)
        }

        renderTab()

        val baseBottom = dp(context, 16)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(0, dp(context, 18), 0, baseBottom + maxOf(imeBottom, navBottom))
            insets
        }

        dialog.setContentView(root)
        dialog.setOnShowListener {
            dialog.window?.setDimAmount(0.6f)
            dialog.window?.navigationBarColor = OneUiComponents.resColor(context, R.color.popup_surface)
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                sheet.setBackgroundColor(Color.TRANSPARENT)
                val behavior = BottomSheetBehavior.from(sheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
            ViewCompat.requestApplyInsets(root)
        }
        dialog.show()
        return dialog
    }

    /**
     * Continuous 2D Saturation (X: 0..1) x Value/Brightness (Y: 1..0) color plane for the active Hue.
     */
    internal class SatValPlaneView(context: Context) : View(context) {
        private var hue: Float = 220f
        private var sat: Float = 0.7f
        private var value: Float = 0.9f
        var onColorChanged: ((Int) -> Unit)? = null

        private val planePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density
            color = OneUiComponents.hairlineColor(context)
        }
        private val thumbOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 2.4f
            color = Color.WHITE
        }
        private val thumbInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 1.2f
            color = 0xAA000000.toInt()
        }
        private val bounds = RectF()
        private val cornerPx = context.resources.displayMetrics.density * 12f
        private val thumbRadiusPx = context.resources.displayMetrics.density * 9f

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        fun setHue(newHue: Float) {
            hue = ((newHue % 360f) + 360f) % 360f
            rebuildShader()
            invalidate()
        }

        fun setHsv(newHue: Float, newSat: Float, newVal: Float) {
            hue = ((newHue % 360f) + 360f) % 360f
            sat = newSat.coerceIn(0f, 1f)
            value = newVal.coerceIn(0f, 1f)
            rebuildShader()
            invalidate()
        }

        @ColorInt
        fun currentColor(): Int = hsvToOpaqueColor(hue, sat, value)

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            bounds.set(0f, 0f, w.toFloat(), h.toFloat())
            rebuildShader()
        }

        private fun rebuildShader() {
            if (width <= 0 || height <= 0) return
            val pureHue = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
            val satShader = LinearGradient(
                0f, 0f, width.toFloat(), 0f,
                Color.WHITE, pureHue, Shader.TileMode.CLAMP,
            )
            val valShader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP,
            )
            planePaint.shader = ComposeShader(satShader, valShader, PorterDuff.Mode.MULTIPLY)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            if (planePaint.shader == null) rebuildShader()
            canvas.drawRoundRect(bounds, cornerPx, cornerPx, planePaint)
            canvas.drawRoundRect(bounds, cornerPx, cornerPx, borderPaint)

            val cx = (sat * width).coerceIn(thumbRadiusPx, (width - thumbRadiusPx).coerceAtLeast(thumbRadiusPx))
            val cy = ((1f - value) * height).coerceIn(thumbRadiusPx, (height - thumbRadiusPx).coerceAtLeast(thumbRadiusPx))
            canvas.drawCircle(cx, cy, thumbRadiusPx, thumbOuterPaint)
            canvas.drawCircle(cx, cy, thumbRadiusPx - context.resources.displayMetrics.density * 1.4f, thumbInnerPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0 || height <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    sat = (event.x / width.toFloat()).coerceIn(0f, 1f)
                    value = (1f - (event.y / height.toFloat())).coerceIn(0f, 1f)
                    invalidate()
                    onColorChanged?.invoke(currentColor())
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    /**
     * Continuous 360-degree rainbow Hue slider bar.
     */
    internal class HueBarView(context: Context) : View(context) {
        private var hue: Float = 220f
        var onHueChanged: ((Float) -> Unit)? = null

        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density
            color = OneUiComponents.hairlineColor(context)
        }
        private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 2.5f
            color = Color.WHITE
        }
        private val barRect = RectF()
        private val hueColors = intArrayOf(
            Color.RED,
            Color.YELLOW,
            Color.GREEN,
            Color.CYAN,
            Color.BLUE,
            Color.MAGENTA,
            Color.RED,
        )

        fun setHue(newHue: Float) {
            hue = ((newHue % 360f) + 360f) % 360f
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val padV = h * 0.22f
            barRect.set(0f, padV, w.toFloat(), h - padV)
            barPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), 0f,
                hueColors, null, Shader.TileMode.CLAMP,
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            val radius = barRect.height() / 2f
            canvas.drawRoundRect(barRect, radius, radius, barPaint)
            canvas.drawRoundRect(barRect, radius, radius, borderPaint)

            val thumbRadius = (height * 0.42f).coerceAtLeast(8f)
            val cx = ((hue / 360f) * width).coerceIn(thumbRadius, (width - thumbRadius).coerceAtLeast(thumbRadius))
            val cy = height / 2f
            thumbFillPaint.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
            canvas.drawCircle(cx, cy, thumbRadius, thumbFillPaint)
            canvas.drawCircle(cx, cy, thumbRadius, thumbRingPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    hue = ((event.x / width.toFloat()).coerceIn(0f, 1f) * 360f).coerceIn(0f, 359.9f)
                    invalidate()
                    onHueChanged?.invoke(hue)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
