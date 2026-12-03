// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.settings.findIndexOfDefaultSetting
import helium314.keyboard.latin.settings.readDockedBottomOffsetDp
import helium314.keyboard.latin.settings.readFloatingAlphaPercent
import helium314.keyboard.latin.settings.readFloatingHeight
import helium314.keyboard.latin.settings.readFloatingWidth
import helium314.keyboard.latin.settings.readTransparencyStyle
import helium314.keyboard.latin.settings.resetFloatingGeometry
import helium314.keyboard.latin.settings.setFloatingSize
import helium314.keyboard.latin.settings.writeDockedBottomOffsetDp
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.FoldableUtils
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Samsung One UI-style interactive on-keyboard resize overlay mounted directly over the typing grid.
 *
 * - **Docked mode**: cobalt bounding frame + top/left/right handles + center 48dp circular 4-way
 *   move puck (adjusting docked bottom offset 0..80dp) + wide matte dark charcoal Reset & Done pills.
 * - **Floating mode**: `< Keyboard size` top header + cobalt frame & top/left/right handles +
 *   centered dark matte `Transparency` card (35%..100% SeekBar with alpha isolation) + wide matte
 *   dark charcoal Reset & Done pills.
 */
@SuppressLint("ClickableViewAccessibility")
class KeyboardResizeOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onGeometryChanged: (() -> Unit)? = null
    var onDoneRequested: (() -> Unit)? = null
    var onFloatingAlphaChanged: ((Int) -> Unit)? = null

    private enum class ActiveEdge {
        NONE,
        TOP,
        LEFT,
        RIGHT,
    }

    private var activeEdge = ActiveEdge.NONE
    private var isDraggingPuck = false
    private var atLimit = false
    private var lastLimitHapticTriggered = false
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f

    private var startHeightScale = DEFAULT_HEIGHT_SCALE
    private var startSidePaddingScale = DEFAULT_SIDE_PADDING_SCALE
    private var lastAppliedHeightScale = DEFAULT_HEIGHT_SCALE
    private var lastAppliedSidePaddingScale = DEFAULT_SIDE_PADDING_SCALE

    private var startDockedOffsetDp = 0
    private var lastAppliedDockedOffsetDp = 0

    private var startFloatingWidth = 0
    private var startFloatingHeight = 0
    private var lastAppliedFloatingWidth = 0
    private var lastAppliedFloatingHeight = 0
    private var floatingModeActive = false
    private var suppressSeekBarCallbacks = false
    private var isScrubbingTransparency = false
    private var lastAppliedAlphaPercent = MAX_ALPHA_PERCENT
    private var pendingCommittedAlphaPercent: Int? = null
    private var transparencyCardMaxWidthPx = 0

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = COLOR_COBALT
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = COLOR_COBALT
    }
    private val borderRect = RectF()
    private val handleRect = RectF()

    val resetButton: TextView
    val doneButton: TextView
    val movePuckButton: FrameLayout
    val floatingHeaderRow: LinearLayout
    val floatingBackButton: ImageButton
    val transparencyCard: LinearLayout
    val transparencyStyleRow: LinearLayout
    val frostedStylePill: TextView
    val outlinedStylePill: TextView
    val minimalStylePill: TextView
    val transparencyValueText: TextView
    val transparencySeekBar: SeekBar
    private val transparencyModeNote: TextView
    private val buttonRow: LinearLayout
    private val contentColumn: LinearLayout
    private var currentTransparencyStyle: KeyboardTransparencyStyle = KeyboardTransparencyStyle.FROSTED

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        transparencyCardMaxWidthPx = dpPx(264f)
        setBackgroundColor(COLOR_SCRIM_OPAQUE_RESTING)

        // Single clean vertical layout inside FrameLayout to eliminate any sibling overlap.
        contentColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpPx(16f), dpPx(16f), dpPx(16f), dpPx(10f))
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }

        // Top: Floating-mode compact header (< Keyboard size)
        floatingHeaderRow = LinearLayout(context).apply {
            id = R.id.kb_resize_floating_header
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(8f), dpPx(4f), dpPx(12f), dpPx(4f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f)
                setColor(COLOR_CARD_DARK)
                setStroke(dpPx(1f).coerceAtLeast(1), COLOR_PILL_STROKE)
            }
            visibility = GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        floatingBackButton = ImageButton(context, null, 0).apply {
            id = R.id.kb_resize_floating_back_btn
            layoutParams = LinearLayout.LayoutParams(dpPx(28f), dpPx(28f)).apply {
                marginEnd = dpPx(6f)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dpPx(4f), dpPx(4f), dpPx(4f), dpPx(4f))
            background = buildCircleRippleDrawable()
            val icon = ContextCompat.getDrawable(context, R.drawable.kb_ic_chevron_left)?.mutate()
            icon?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                Color.WHITE,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(icon)
            contentDescription = context.getString(R.string.kb_resize_done)
            setOnClickListener {
                triggerPressHaptic(it)
                onDoneRequested?.invoke()
            }
        }
        val floatingTitle = TextView(context).apply {
            text = context.getString(R.string.kb_resize_floating_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        floatingHeaderRow.addView(floatingBackButton)
        floatingHeaderRow.addView(floatingTitle)
        contentColumn.addView(floatingHeaderRow)

        // Flexible upper spacer
        contentColumn.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        })

        // Center: Compact inline 3-mode Transparency Studio card (Frosted | Outlined | Minimal + 0%..100% slider)
        transparencyCard = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxW = transparencyCardMaxWidthPx
                val specW = MeasureSpec.getSize(widthMeasureSpec)
                val specMode = MeasureSpec.getMode(widthMeasureSpec)
                val cappedSpec = if (maxW > 0 && specW > maxW) {
                    MeasureSpec.makeMeasureSpec(
                        maxW,
                        if (specMode == MeasureSpec.UNSPECIFIED) MeasureSpec.AT_MOST else specMode,
                    )
                } else {
                    widthMeasureSpec
                }
                super.onMeasure(cappedSpec, heightMeasureSpec)
            }
        }.apply {
            id = R.id.kb_resize_transparency_card
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(8f), dpPx(8f), dpPx(8f), dpPx(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f)
                setColor(COLOR_CARD_DARK)
                setStroke(dpPx(1f).coerceAtLeast(1), COLOR_PILL_STROKE)
            }
            visibility = VISIBLE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        // Row 1: Compact 3-way segmented pill selector (Frosted | Outlined | Minimal)
        transparencyStyleRow = LinearLayout(context).apply {
            id = R.id.kb_resize_style_selector
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpPx(2f), dpPx(2f), dpPx(2f), dpPx(2f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(11f)
                setColor(COLOR_SEGMENT_TRACK)
                setStroke(dpPx(1f).coerceAtLeast(1), COLOR_PILL_STROKE)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dpPx(6f)
            }
        }
        frostedStylePill = createStyleSegmentPill(
            id = R.id.kb_resize_style_frosted,
            label = context.getString(R.string.kb_transparency_style_frosted),
            style = KeyboardTransparencyStyle.FROSTED,
        )
        outlinedStylePill = createStyleSegmentPill(
            id = R.id.kb_resize_style_outlined,
            label = context.getString(R.string.kb_transparency_style_outlined),
            style = KeyboardTransparencyStyle.OUTLINED,
        )
        minimalStylePill = createStyleSegmentPill(
            id = R.id.kb_resize_style_minimal,
            label = context.getString(R.string.kb_transparency_style_minimal),
            style = KeyboardTransparencyStyle.MINIMAL,
        )
        transparencyStyleRow.addView(frostedStylePill)
        transparencyStyleRow.addView(outlinedStylePill)
        transparencyStyleRow.addView(minimalStylePill)
        transparencyCard.addView(transparencyStyleRow)

        // Row 2: Transparency label + live percentage value
        val transparencyLabelRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val transparencyLabel = TextView(context).apply {
            text = context.getString(R.string.kb_resize_transparency_label)
            setTextColor(0xFFE5E7EB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        transparencyValueText = TextView(context).apply {
            id = R.id.kb_resize_transparency_value
            text = "100%"
            setTextColor(0xFF60A5FA.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
        }
        transparencyLabelRow.addView(transparencyLabel)
        transparencyLabelRow.addView(transparencyValueText)
        transparencyCard.addView(transparencyLabelRow)

        // Row 3: 0%..100% SeekBar with live-scrub scrim reveal
        transparencySeekBar = SeekBar(context).apply {
            id = R.id.kb_resize_transparency_seekbar
            max = MAX_ALPHA_PERCENT - MIN_ALPHA_PERCENT
            progress = max
            progressTintList = ColorStateList.valueOf(COLOR_COBALT)
            thumbTintList = ColorStateList.valueOf(COLOR_COBALT)
            progressBackgroundTintList = ColorStateList.valueOf(0x44FFFFFF)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dpPx(2f)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = (MIN_ALPHA_PERCENT + progress).coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT)
                    transparencyValueText.text = "$pct%"
                    if (!fromUser || suppressSeekBarCallbacks) return
                    pendingCommittedAlphaPercent = pct
                    writeFloatingAlphaInPlace(pct, forceCommit = false)
                    updateRestingScrim(isScrubbing = isScrubbingTransparency)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    isScrubbingTransparency = true
                    triggerPressHaptic(this@KeyboardResizeOverlayView)
                    setLiveScrubReveal(active = true)
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val finalPct = (MIN_ALPHA_PERCENT + (seekBar?.progress ?: progress))
                        .coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT)
                    isScrubbingTransparency = false
                    pendingCommittedAlphaPercent = finalPct
                    transparencyValueText.text = "$finalPct%"
                    writeFloatingAlphaInPlace(finalPct, forceCommit = true)
                    setLiveScrubReveal(active = false)
                    triggerLimitTickHaptic()
                }
            })
        }
        transparencyCard.addView(transparencySeekBar)

        transparencyModeNote = TextView(context).apply {
            text = context.getString(R.string.kb_resize_transparency_hc_note)
            setTextColor(0xFF9CA3AF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dpPx(2f)
            }
        }
        transparencyCard.addView(transparencyModeNote)
        contentColumn.addView(transparencyCard)

        // Flexible lower spacer
        contentColumn.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        })

        // Bottom: Single horizontal action row: [Reset] [40dp Cobalt 4-Way Move Puck in docked] [Done]
        buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        resetButton = createPillButton(
            id = R.id.kb_resize_reset_btn,
            label = context.getString(R.string.kb_resize_reset),
        ).apply {
            setOnClickListener {
                triggerPressHaptic(it)
                resetGeometryInPlace()
            }
        }

        // Docked-mode 40dp Cobalt circular 4-way move puck centered inline between Reset and Done.
        movePuckButton = FrameLayout(context).apply {
            id = R.id.kb_resize_move_puck
            elevation = dp(4f)
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.kb_resize_move_puck_desc)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_COBALT)
                setStroke(dpPx(1.5f).coerceAtLeast(1), 0x44FFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(dpPx(40f), dpPx(40f)).apply {
                marginStart = dpPx(10f)
                marginEnd = dpPx(10f)
            }
            val puckIcon = ImageView(context).apply {
                layoutParams = LayoutParams(dpPx(20f), dpPx(20f), Gravity.CENTER)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val d = ContextCompat.getDrawable(context, R.drawable.kb_ic_move_4way)?.mutate()
                d?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    Color.WHITE,
                    BlendModeCompat.SRC_IN,
                )
                setImageDrawable(d)
            }
            addView(puckIcon)
        }
        attachMovePuckDragListener()

        doneButton = createPillButton(
            id = R.id.kb_resize_done_btn,
            label = context.getString(R.string.kb_resize_done),
        ).apply {
            setOnClickListener {
                triggerPressHaptic(it)
                onDoneRequested?.invoke()
            }
        }

        buttonRow.addView(resetButton)
        buttonRow.addView(movePuckButton)
        buttonRow.addView(doneButton)
        contentColumn.addView(buttonRow)
        addView(contentColumn)
    }

    private fun createStyleSegmentPill(
        id: Int,
        label: String,
        style: KeyboardTransparencyStyle,
    ): TextView = TextView(context).apply {
        this.id = id
        text = label
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = null
        includeFontPadding = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setPadding(dpPx(2f), dpPx(5f), dpPx(2f), dpPx(5f))
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            this,
            8,
            11,
            1,
            TypedValue.COMPLEX_UNIT_SP,
        )
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(0, dpPx(28f), 1f)
        setOnClickListener {
            triggerPressHaptic(it)
            selectTransparencyStyleInPlace(style)
        }
    }

    private fun selectTransparencyStyleInPlace(style: KeyboardTransparencyStyle) {
        currentTransparencyStyle = style
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit { putString(Settings.PREF_TRANSPARENCY_STYLE, style.key) }
        val isHighContrast = (Settings.getValues()?.mColors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        syncTransparencyControls(style = style, isHighContrast = isHighContrast)
        onFloatingAlphaChanged?.invoke(readFloatingAlphaPercent(context))
    }

    private fun resolveRestingScrimColor(): Int {
        val isHighContrast = (Settings.getValues()?.mColors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        if (isHighContrast) return COLOR_SCRIM_OPAQUE_RESTING
        if (currentTransparencyStyle != KeyboardTransparencyStyle.FROSTED) {
            return Color.TRANSPARENT
        }
        val activeAlpha = pendingCommittedAlphaPercent ?: readFloatingAlphaPercent(context)
        return if (activeAlpha >= 98) COLOR_SCRIM_OPAQUE_RESTING else Color.TRANSPARENT
    }

    private fun updateRestingScrim(isScrubbing: Boolean) {
        setBackgroundColor(if (isScrubbing) Color.TRANSPARENT else resolveRestingScrimColor())
    }

    private fun setLiveScrubReveal(active: Boolean) {
        if (active) {
            setBackgroundColor(Color.TRANSPARENT)
            floatingHeaderRow.alpha = 0.12f
            buttonRow.alpha = 0.12f
        } else {
            updateRestingScrim(isScrubbing = false)
            floatingHeaderRow.alpha = 1.0f
            buttonRow.alpha = 1.0f
        }
    }

    private fun syncStyleSelectorPills(selected: KeyboardTransparencyStyle) {
        val pills = listOf(
            KeyboardTransparencyStyle.FROSTED to frostedStylePill,
            KeyboardTransparencyStyle.OUTLINED to outlinedStylePill,
            KeyboardTransparencyStyle.MINIMAL to minimalStylePill,
        )
        for ((style, pill) in pills) {
            val isSelected = style == selected
            pill.isSelected = isSelected
            pill.setTextColor(if (isSelected) Color.WHITE else 0xFFB8C0CC.toInt())
            pill.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            pill.background = if (isSelected) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(9f)
                    setColor(COLOR_COBALT)
                }
            } else {
                null
            }
        }
    }

    private fun syncTransparencyControls(style: KeyboardTransparencyStyle, isHighContrast: Boolean) {
        currentTransparencyStyle = style
        syncStyleSelectorPills(style)

        val sliderEnabled = (style == KeyboardTransparencyStyle.FROSTED) && !isHighContrast
        val savedPercent = readFloatingAlphaPercent(context)
        val effectiveFrostedPercent = pendingCommittedAlphaPercent?.takeIf { isScrubbingTransparency }
            ?: savedPercent
        if (!isScrubbingTransparency && pendingCommittedAlphaPercent == savedPercent) {
            pendingCommittedAlphaPercent = null
        }
        val displayedPercent = when {
            style != KeyboardTransparencyStyle.FROSTED -> 0
            isHighContrast -> MAX_ALPHA_PERCENT
            else -> effectiveFrostedPercent
        }
        lastAppliedAlphaPercent = displayedPercent

        if (!isScrubbingTransparency) {
            suppressSeekBarCallbacks = true
            transparencySeekBar.isEnabled = sliderEnabled
            transparencySeekBar.alpha = if (sliderEnabled) 1.0f else 0.38f
            transparencySeekBar.progress = (displayedPercent - MIN_ALPHA_PERCENT).coerceIn(0, MAX_ALPHA_PERCENT - MIN_ALPHA_PERCENT)
            transparencyValueText.text = "$displayedPercent%"
            suppressSeekBarCallbacks = false
        }
        updateRestingScrim(isScrubbing = isScrubbingTransparency)

        when {
            style == KeyboardTransparencyStyle.OUTLINED -> {
                transparencyModeNote.text = context.getString(
                    R.string.kb_resize_transparency_mode_note,
                    context.getString(R.string.kb_transparency_style_outlined),
                )
                transparencyModeNote.isVisible = true
            }
            style == KeyboardTransparencyStyle.MINIMAL -> {
                transparencyModeNote.text = context.getString(
                    R.string.kb_resize_transparency_mode_note,
                    context.getString(R.string.kb_transparency_style_minimal),
                )
                transparencyModeNote.isVisible = true
            }
            isHighContrast -> {
                transparencyModeNote.text = context.getString(R.string.kb_resize_transparency_hc_note)
                transparencyModeNote.isVisible = true
            }
            else -> {
                transparencyModeNote.isVisible = false
            }
        }
    }

    private fun attachMovePuckDragListener() {
        movePuckButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isDraggingPuck = true
                    dragStartRawY = event.rawY
                    startDockedOffsetDp = readDockedBottomOffsetDp(context, isLandscape())
                    lastAppliedDockedOffsetDp = startDockedOffsetDp
                    atLimit = false
                    lastLimitHapticTriggered = false
                    triggerPressHaptic(v)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isDraggingPuck) return@setOnTouchListener false
                    val deltaDp = ((dragStartRawY - event.rawY) / resources.displayMetrics.density).roundToInt()
                    val rawOffset = startDockedOffsetDp + deltaDp
                    val clampedOffset = rawOffset.coerceIn(MIN_DOCKED_OFFSET_DP, MAX_DOCKED_OFFSET_DP)
                    val hitLimit = rawOffset <= MIN_DOCKED_OFFSET_DP || rawOffset >= MAX_DOCKED_OFFSET_DP
                    updateLimitState(hitLimit)
                    if (clampedOffset != lastAppliedDockedOffsetDp) {
                        lastAppliedDockedOffsetDp = clampedOffset
                        writeDockedBottomOffsetDp(context, clampedOffset, isLandscape())
                        notifyGeometryChanged()
                    }
                    invalidate()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDraggingPuck = false
                    atLimit = false
                    lastLimitHapticTriggered = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    true
                }
                else -> false
            }
        }
    }

    private fun createPillButton(id: Int, label: String): TextView = TextView(context).apply {
        this.id = id
        text = label
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        minWidth = dpPx(112f)
        minHeight = dpPx(42f)
        setPadding(dpPx(22f), dpPx(8f), dpPx(22f), dpPx(8f))
        isClickable = true
        isFocusable = true
        background = buildPillDrawable(COLOR_PILL_MATTE, COLOR_PILL_MATTE_PRESSED)
    }

    private fun buildPillDrawable(@ColorInt normal: Int, @ColorInt pressed: Int): StateListDrawable {
        val radius = dp(22f)
        val normalShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(normal)
            setStroke(dpPx(1f).coerceAtLeast(1), COLOR_PILL_STROKE)
        }
        val pressedShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pressed)
            setStroke(dpPx(1f).coerceAtLeast(1), 0x55FFFFFF)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedShape)
            addState(intArrayOf(), normalShape)
        }
    }

    private fun buildCircleRippleDrawable(): StateListDrawable {
        val normal = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
        }
        val pressed = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x33FFFFFF)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    fun refreshVisualState() {
        activeEdge = ActiveEdge.NONE
        isDraggingPuck = false
        atLimit = false
        lastLimitHapticTriggered = false
        setLiveScrubReveal(active = isScrubbingTransparency)
        val landscape = isLandscape()
        val sv = Settings.getValues()
        floatingModeActive = sv?.mIsFloatingKeyboard == true
        val compactFloating = sv?.isCompactWidthMode() == true
        val isHighContrast = (sv?.mColors as? OneUiKeyboardColors)?.spec?.isHighContrast == true

        lastAppliedHeightScale = KeyboardSettingsController.getKeyboardHeightScale(context, landscape)
        lastAppliedSidePaddingScale = KeyboardSettingsController.getSidePaddingScale(context, landscape)
        lastAppliedDockedOffsetDp = readDockedBottomOffsetDp(context, landscape)
        lastAppliedFloatingWidth = readFloatingWidth(context)
        lastAppliedFloatingHeight = readFloatingHeight(context)

        floatingHeaderRow.isVisible = floatingModeActive
        transparencyCard.isVisible = true
        movePuckButton.isVisible = !floatingModeActive

        // Responsive outer/card padding and width: MATCH_PARENT up to 264dp max in Compact Floating
        // (8dp outer + 8dp card horizontal padding) so Frosted | Outlined | Minimal never truncate.
        val outerH = dpPx(if (compactFloating) 8f else 16f)
        val outerTop = dpPx(if (compactFloating) 10f else 16f)
        val outerBottom = dpPx(if (compactFloating) 8f else 10f)
        contentColumn.setPadding(outerH, outerTop, outerH, outerBottom)
        val cardH = dpPx(if (compactFloating) 8f else 12f)
        transparencyCard.setPadding(cardH, dpPx(8f), cardH, dpPx(8f))
        transparencyCardMaxWidthPx = dpPx(264f)
        (transparencyCard.layoutParams as? LinearLayout.LayoutParams)?.let { cardLp ->
            val targetW = if (compactFloating) LinearLayout.LayoutParams.MATCH_PARENT else dpPx(264f)
            if (cardLp.width != targetW) {
                cardLp.width = targetW
                transparencyCard.layoutParams = cardLp
            }
        }

        val activeStyle = readTransparencyStyle(context)
        syncTransparencyControls(style = activeStyle, isHighContrast = isHighContrast)

        val resetLp = resetButton.layoutParams as? LinearLayout.LayoutParams
        val doneLp = doneButton.layoutParams as? LinearLayout.LayoutParams
        if (floatingModeActive) {
            resetButton.minWidth = dpPx(if (compactFloating) 84f else 96f)
            resetButton.minHeight = dpPx(36f)
            doneButton.minWidth = dpPx(if (compactFloating) 84f else 96f)
            doneButton.minHeight = dpPx(36f)
            resetLp?.marginEnd = dpPx(6f)
            doneLp?.marginStart = dpPx(6f)
        } else {
            resetButton.minWidth = dpPx(96f)
            resetButton.minHeight = dpPx(38f)
            doneButton.minWidth = dpPx(96f)
            doneButton.minHeight = dpPx(38f)
            resetLp?.marginEnd = 0
            doneLp?.marginStart = 0
        }
        resetButton.layoutParams = resetLp
        doneButton.layoutParams = doneLp
        invalidate()
    }

    fun resetGeometryInPlace() {
        val landscape = isLandscape()
        val isFloating = floatingModeActive || Settings.getValues()?.mIsFloatingKeyboard == true
        val isHighContrast = (Settings.getValues()?.mColors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        isScrubbingTransparency = false
        pendingCommittedAlphaPercent = null
        resetFloatingGeometry(context)
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit {
            putString(Settings.PREF_TRANSPARENCY_STYLE, KeyboardTransparencyStyle.FROSTED.key)
            if (!isHighContrast) {
                putInt(Settings.PREF_FLOATING_ALPHA_PERCENT, MAX_ALPHA_PERCENT)
            }
        }
        syncTransparencyControls(style = KeyboardTransparencyStyle.FROSTED, isHighContrast = isHighContrast)
        onFloatingAlphaChanged?.invoke(MAX_ALPHA_PERCENT)

        if (isFloating) {
            lastAppliedFloatingWidth = readFloatingWidth(context)
            lastAppliedFloatingHeight = readFloatingHeight(context)
            notifyGeometryChanged()
        } else {
            writeGeometryInPlace(
                heightScale = DEFAULT_HEIGHT_SCALE,
                sidePaddingScale = DEFAULT_SIDE_PADDING_SCALE,
                dockedBottomOffsetDp = 0,
                landscape = landscape,
            )
        }
        atLimit = false
        lastLimitHapticTriggered = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val stroke = dp(2f)
        val inset = stroke * 0.5f + dp(2f)
        borderRect.set(inset, inset, w - inset, h - inset)

        val borderColor = if (atLimit) COLOR_LIMIT_ALERT else COLOR_COBALT
        borderPaint.strokeWidth = stroke
        borderPaint.color = borderColor
        canvas.drawRoundRect(borderRect, dp(10f), dp(10f), borderPaint)

        // Top pill handle (vertical height)
        val topW = dp(48f)
        val topH = dp(6f)
        handlePaint.color = if (activeEdge == ActiveEdge.TOP && atLimit) COLOR_LIMIT_ALERT else COLOR_COBALT
        handleRect.set((w - topW) * 0.5f, inset - topH * 0.25f + dp(2f), (w + topW) * 0.5f, inset + topH * 0.75f + dp(2f))
        canvas.drawRoundRect(handleRect, topH * 0.5f, topH * 0.5f, handlePaint)

        // Left pill handle (horizontal width / side padding)
        val sideW = dp(6f)
        val sideH = dp(44f)
        handlePaint.color = if (activeEdge == ActiveEdge.LEFT && atLimit) COLOR_LIMIT_ALERT else COLOR_COBALT
        handleRect.set(inset + dp(1f), (h - sideH) * 0.5f, inset + dp(1f) + sideW, (h + sideH) * 0.5f)
        canvas.drawRoundRect(handleRect, sideW * 0.5f, sideW * 0.5f, handlePaint)

        // Right pill handle (horizontal width / side padding)
        handlePaint.color = if (activeEdge == ActiveEdge.RIGHT && atLimit) COLOR_LIMIT_ALERT else COLOR_COBALT
        handleRect.set(w - inset - dp(1f) - sideW, (h - sideH) * 0.5f, w - inset - dp(1f), (h + sideH) * 0.5f)
        canvas.drawRoundRect(handleRect, sideW * 0.5f, sideW * 0.5f, handlePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val edge = hitTestEdge(event.x, event.y)
                activeEdge = edge
                if (edge == ActiveEdge.NONE) {
                    return true
                }
                dragStartRawX = event.rawX
                dragStartRawY = event.rawY
                floatingModeActive = Settings.getValues()?.mIsFloatingKeyboard == true
                if (floatingModeActive) {
                    startFloatingWidth = readFloatingWidth(context)
                    startFloatingHeight = readFloatingHeight(context)
                    lastAppliedFloatingWidth = startFloatingWidth
                    lastAppliedFloatingHeight = startFloatingHeight
                } else {
                    val landscape = isLandscape()
                    startHeightScale = KeyboardSettingsController.getKeyboardHeightScale(context, landscape)
                    startSidePaddingScale = KeyboardSettingsController.getSidePaddingScale(context, landscape)
                    lastAppliedHeightScale = startHeightScale
                    lastAppliedSidePaddingScale = startSidePaddingScale
                }
                atLimit = false
                lastLimitHapticTriggered = false
                triggerPressHaptic(this)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeEdge == ActiveEdge.NONE) return true
                if (floatingModeActive) {
                    handleFloatingEdgeDrag(event)
                } else {
                    handleDockedEdgeDrag(event)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeEdge = ActiveEdge.NONE
                atLimit = false
                lastLimitHapticTriggered = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleFloatingEdgeDrag(event: MotionEvent) {
        val dm = resources.displayMetrics
        val screenWidth = dm.widthPixels
        val portraitWidth = minOf(dm.widthPixels, dm.heightPixels)
        val isFullFloat = Settings.getValues()?.mIsFullFloatKeyboard == true
        val minW = if (isFullFloat) {
            (portraitWidth * 0.88f).toInt().coerceAtLeast((dm.density * 230f).toInt())
        } else {
            (portraitWidth * 0.62f).toInt().coerceAtLeast((dm.density * 230f).toInt())
        }
        val maxW = if (isFullFloat) {
            (screenWidth * 0.98f).toInt().coerceAtLeast(minW)
        } else {
            (screenWidth * 0.88f).toInt().coerceAtLeast(minW)
        }
        val minH = (dm.density * 165f).toInt().coerceAtLeast(165)
        val maxH = (dm.heightPixels * 0.60f).toInt().coerceAtLeast(minH)

        when (activeEdge) {
            ActiveEdge.TOP -> {
                val dy = (dragStartRawY - event.rawY).roundToInt()
                val rawH = startFloatingHeight + dy
                val clampedH = rawH.coerceIn(minH, maxH)
                val hitLimit = rawH <= minH || rawH >= maxH
                updateLimitState(hitLimit)
                if (abs(clampedH - lastAppliedFloatingHeight) >= 2) {
                    lastAppliedFloatingHeight = clampedH
                    setFloatingSize(context, lastAppliedFloatingWidth, clampedH)
                    notifyGeometryChanged()
                }
            }
            ActiveEdge.LEFT, ActiveEdge.RIGHT -> {
                val dx = (event.rawX - dragStartRawX).roundToInt()
                val outwardDx = if (activeEdge == ActiveEdge.LEFT) -dx else dx
                val rawW = startFloatingWidth + outwardDx
                val clampedW = rawW.coerceIn(minW, maxW)
                val hitLimit = rawW <= minW || rawW >= maxW
                updateLimitState(hitLimit)
                if (abs(clampedW - lastAppliedFloatingWidth) >= 2) {
                    lastAppliedFloatingWidth = clampedW
                    setFloatingSize(context, clampedW, lastAppliedFloatingHeight)
                    notifyGeometryChanged()
                }
            }
            ActiveEdge.NONE -> Unit
        }
    }

    private fun handleDockedEdgeDrag(event: MotionEvent) {
        val landscape = isLandscape()
        when (activeEdge) {
            ActiveEdge.TOP -> {
                // Dragging upward (negative dy) increases keyboard height.
                val dy = dragStartRawY - event.rawY
                val baseHeightPx = (height.takeIf { it > 0 }?.toFloat() ?: dp(240f)).coerceAtLeast(dp(160f))
                val rawScale = startHeightScale + (dy / baseHeightPx) * 0.75f
                val clamped = rawScale.coerceIn(MIN_HEIGHT_SCALE, MAX_HEIGHT_SCALE)
                val hitLimit = rawScale <= MIN_HEIGHT_SCALE || rawScale >= MAX_HEIGHT_SCALE
                updateLimitState(hitLimit)
                if (abs(clamped - lastAppliedHeightScale) >= 0.01f) {
                    lastAppliedHeightScale = clamped
                    writeGeometryInPlace(
                        heightScale = clamped,
                        sidePaddingScale = lastAppliedSidePaddingScale,
                        dockedBottomOffsetDp = lastAppliedDockedOffsetDp,
                        landscape = landscape,
                    )
                }
            }

            ActiveEdge.LEFT, ActiveEdge.RIGHT -> {
                val dx = event.rawX - dragStartRawX
                // Dragging inward increases side padding; outward decreases side padding.
                val inwardDx = if (activeEdge == ActiveEdge.LEFT) dx else -dx
                val maxTravelPx = (width * 0.22f).coerceAtLeast(dp(48f))
                val rawScale = startSidePaddingScale + (inwardDx / maxTravelPx) * MAX_SIDE_PADDING_SCALE
                val clamped = rawScale.coerceIn(MIN_SIDE_PADDING_SCALE, MAX_SIDE_PADDING_SCALE)
                val hitLimit = rawScale <= MIN_SIDE_PADDING_SCALE || rawScale >= MAX_SIDE_PADDING_SCALE
                updateLimitState(hitLimit)
                if (abs(clamped - lastAppliedSidePaddingScale) >= 0.02f) {
                    lastAppliedSidePaddingScale = clamped
                    writeGeometryInPlace(
                        heightScale = lastAppliedHeightScale,
                        sidePaddingScale = clamped,
                        dockedBottomOffsetDp = lastAppliedDockedOffsetDp,
                        landscape = landscape,
                    )
                }
            }

            ActiveEdge.NONE -> Unit
        }
    }

    private fun writeFloatingAlphaInPlace(percent: Int, forceCommit: Boolean = false) {
        val clamped = percent.coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT)
        if (!forceCommit && clamped == lastAppliedAlphaPercent) return
        lastAppliedAlphaPercent = clamped
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        prefs.edit(commit = forceCommit) { putInt(Settings.PREF_FLOATING_ALPHA_PERCENT, clamped) }
        onFloatingAlphaChanged?.invoke(clamped)
    }

    private fun updateLimitState(hitLimit: Boolean) {
        atLimit = hitLimit
        if (hitLimit && !lastLimitHapticTriggered) {
            lastLimitHapticTriggered = true
            triggerLimitTickHaptic()
        } else if (!hitLimit) {
            lastLimitHapticTriggered = false
        }
    }

    private fun triggerPressHaptic(view: View) {
        runCatching {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
        }
    }

    private fun triggerLimitTickHaptic() {
        runCatching {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticFeedback(this, HapticEvent.GESTURE_MOVE)
        }
    }

    private fun hitTestEdge(x: Float, y: Float): ActiveEdge {
        val edgeSlop = dp(42f)
        return when {
            y <= edgeSlop -> ActiveEdge.TOP
            x <= edgeSlop -> ActiveEdge.LEFT
            x >= width - edgeSlop -> ActiveEdge.RIGHT
            else -> ActiveEdge.NONE
        }
    }

    private fun writeGeometryInPlace(
        heightScale: Float,
        sidePaddingScale: Float,
        dockedBottomOffsetDp: Int,
        landscape: Boolean,
    ) {
        val clampedHeight = heightScale.coerceIn(MIN_HEIGHT_SCALE, MAX_HEIGHT_SCALE)
        val clampedSide = sidePaddingScale.coerceIn(MIN_SIDE_PADDING_SCALE, MAX_SIDE_PADDING_SCALE)
        val clampedOffset = dockedBottomOffsetDp.coerceIn(MIN_DOCKED_OFFSET_DP, MAX_DOCKED_OFFSET_DP)
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val folded = runCatching { FoldableUtils.isFolded }.getOrDefault(false)
        val split = Settings.readSplitKeyboardEnabled(prefs, landscape, folded)
        val heightKey = createPrefKeyForBooleanSettings(
            Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX,
            findIndexOfDefaultSetting(landscape, folded),
            2,
        )
        val sideKey = createPrefKeyForBooleanSettings(
            Settings.PREF_SIDE_PADDING_SCALE_PREFIX,
            findIndexOfDefaultSetting(landscape, split, folded),
            3,
        )
        prefs.edit {
            putFloat(heightKey, clampedHeight)
            putFloat(sideKey, clampedSide)
        }
        writeDockedBottomOffsetDp(context, clampedOffset, landscape)
        lastAppliedHeightScale = clampedHeight
        lastAppliedSidePaddingScale = clampedSide
        lastAppliedDockedOffsetDp = clampedOffset
        notifyGeometryChanged()
    }

    private fun notifyGeometryChanged() {
        val customCallback = onGeometryChanged
        if (customCallback != null) {
            customCallback.invoke()
        } else {
            KeyboardSwitcher.getInstance().reloadKeyboardInPlace()
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun dpPx(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val MIN_HEIGHT_SCALE = 0.80f
        const val MAX_HEIGHT_SCALE = 1.30f
        const val DEFAULT_HEIGHT_SCALE = 1.0f
        const val MIN_SIDE_PADDING_SCALE = 0.0f
        const val MAX_SIDE_PADDING_SCALE = 1.5f
        const val DEFAULT_SIDE_PADDING_SCALE = 0.0f
        const val MIN_DOCKED_OFFSET_DP = 0
        const val MAX_DOCKED_OFFSET_DP = 80
        const val MIN_ALPHA_PERCENT = 0
        const val MAX_ALPHA_PERCENT = 100

        private const val COLOR_SCRIM_OPAQUE_RESTING = 0x3810131A.toInt()
        private const val COLOR_COBALT = 0xFF2563EB.toInt()
        private const val COLOR_LIMIT_ALERT = 0xFFEF4444.toInt()
        private const val COLOR_CARD_DARK = 0xFF1C1E24.toInt()
        private const val COLOR_SEGMENT_TRACK = 0xFF12141A.toInt()
        private const val COLOR_PILL_MATTE = 0xFF252830.toInt()
        private const val COLOR_PILL_MATTE_PRESSED = 0xFF343844.toInt()
        private const val COLOR_PILL_STROKE = 0x33FFFFFF
    }
}
