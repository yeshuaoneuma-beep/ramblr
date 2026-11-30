// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.content.edit
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.settings.findIndexOfDefaultSetting
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.FoldableUtils
import kotlin.math.abs

/**
 * Samsung One UI-style interactive on-keyboard resize overlay mounted directly over the typing grid.
 * Supports smooth live vertical height dragging (80%..130%), horizontal side-padding dragging,
 * amber/red limit cues with haptic tick, in-place Reset, and Done — all strictly IN-PLACE without
 * tearing down or re-inflating the InputView mid-drag.
 */
class KeyboardResizeOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onGeometryChanged: (() -> Unit)? = null
    var onDoneRequested: (() -> Unit)? = null

    private enum class ActiveEdge {
        NONE,
        TOP,
        LEFT,
        RIGHT,
    }

    private var activeEdge = ActiveEdge.NONE
    private var atLimit = false
    private var lastLimitHapticTriggered = false
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var startHeightScale = DEFAULT_HEIGHT_SCALE
    private var startSidePaddingScale = DEFAULT_SIDE_PADDING_SCALE
    private var lastAppliedHeightScale = DEFAULT_HEIGHT_SCALE
    private var lastAppliedSidePaddingScale = DEFAULT_SIDE_PADDING_SCALE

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

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        setBackgroundColor(COLOR_SCRIM)

        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }

        resetButton = createPillButton(
            id = R.id.kb_resize_reset_btn,
            label = context.getString(R.string.kb_resize_reset),
            bgColor = COLOR_PILL_DARK,
            pressedColor = COLOR_PILL_DARK_PRESSED,
            textColor = Color.WHITE,
        ).apply {
            setOnClickListener {
                runCatching {
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                }
                resetGeometryInPlace()
            }
        }

        doneButton = createPillButton(
            id = R.id.kb_resize_done_btn,
            label = context.getString(R.string.kb_resize_done),
            bgColor = COLOR_COBALT,
            pressedColor = COLOR_COBALT_PRESSED,
            textColor = Color.WHITE,
        ).apply {
            setOnClickListener {
                runCatching {
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                }
                onDoneRequested?.invoke()
            }
        }

        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(14f), 1)
        }
        buttonRow.addView(resetButton)
        buttonRow.addView(spacer)
        buttonRow.addView(doneButton)
        addView(buttonRow)
    }

    private fun createPillButton(
        id: Int,
        label: String,
        @ColorInt bgColor: Int,
        @ColorInt pressedColor: Int,
        @ColorInt textColor: Int,
    ): TextView = TextView(context).apply {
        this.id = id
        text = label
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        minWidth = dpPx(84f)
        minHeight = dpPx(38f)
        setPadding(dpPx(20f), dpPx(8f), dpPx(20f), dpPx(8f))
        isClickable = true
        isFocusable = true
        background = buildPillDrawable(bgColor, pressedColor)
    }

    private fun buildPillDrawable(@ColorInt normal: Int, @ColorInt pressed: Int): StateListDrawable {
        val radius = dp(20f)
        val normalShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(normal)
            setStroke(dpPx(1f).coerceAtLeast(1), 0x44FFFFFF)
        }
        val pressedShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pressed)
            setStroke(dpPx(1f).coerceAtLeast(1), 0x66FFFFFF)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedShape)
            addState(intArrayOf(), normalShape)
        }
    }

    fun refreshVisualState() {
        activeEdge = ActiveEdge.NONE
        atLimit = false
        lastLimitHapticTriggered = false
        val landscape = isLandscape()
        lastAppliedHeightScale = KeyboardSettingsController.getKeyboardHeightScale(context, landscape)
        lastAppliedSidePaddingScale = KeyboardSettingsController.getSidePaddingScale(context, landscape)
        invalidate()
    }

    fun resetGeometryInPlace() {
        val landscape = isLandscape()
        writeGeometryInPlace(
            heightScale = DEFAULT_HEIGHT_SCALE,
            sidePaddingScale = DEFAULT_SIDE_PADDING_SCALE,
            landscape = landscape,
        )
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

    @SuppressLint("ClickableViewAccessibility")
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
                val landscape = isLandscape()
                startHeightScale = KeyboardSettingsController.getKeyboardHeightScale(context, landscape)
                startSidePaddingScale = KeyboardSettingsController.getSidePaddingScale(context, landscape)
                lastAppliedHeightScale = startHeightScale
                lastAppliedSidePaddingScale = startSidePaddingScale
                atLimit = false
                lastLimitHapticTriggered = false
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeEdge == ActiveEdge.NONE) return true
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
                            writeGeometryInPlace(clamped, lastAppliedSidePaddingScale, landscape)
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
                            writeGeometryInPlace(lastAppliedHeightScale, clamped, landscape)
                        }
                    }

                    ActiveEdge.NONE -> Unit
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

    private fun updateLimitState(hitLimit: Boolean) {
        atLimit = hitLimit
        if (hitLimit && !lastLimitHapticTriggered) {
            lastLimitHapticTriggered = true
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } else if (!hitLimit) {
            lastLimitHapticTriggered = false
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

    private fun writeGeometryInPlace(heightScale: Float, sidePaddingScale: Float, landscape: Boolean) {
        val clampedHeight = heightScale.coerceIn(MIN_HEIGHT_SCALE, MAX_HEIGHT_SCALE)
        val clampedSide = sidePaddingScale.coerceIn(MIN_SIDE_PADDING_SCALE, MAX_SIDE_PADDING_SCALE)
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
        onGeometryChanged?.invoke() ?: KeyboardSwitcher.getInstance().reloadKeyboardInPlace()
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

        private const val COLOR_SCRIM = 0x88000000.toInt()
        private const val COLOR_COBALT = 0xFF2563EB.toInt()
        private const val COLOR_COBALT_PRESSED = 0xFF1D4ED8.toInt()
        private const val COLOR_LIMIT_ALERT = 0xFFEF4444.toInt()
        private const val COLOR_PILL_DARK = 0xE61F232B.toInt()
        private const val COLOR_PILL_DARK_PRESSED = 0xFF313744.toInt()
    }
}
