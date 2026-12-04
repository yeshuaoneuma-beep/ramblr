// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Compact circular ring drawn around the inline voice pill's right-side action button.
 *
 * Modes:
 * - [Mode.RECORDING_EMERALD]: pulsing emerald ring while actively recording.
 * - [Mode.LIVE_DISCONNECTED_AMBER]: solid amber ring when Live disconnects and batch capture continues.
 * - [Mode.PROCESSING_BLUE]: rotating cobalt-blue 110-degree sweep arc on a subtle track ring while
 *   transcribing or cleaning.
 *
 * Strictly checks `ANIMATOR_DURATION_SCALE == 0f` before starting any [ValueAnimator] so reduced
 * motion and Robolectric tests never spin infinite frame loops.
 */
internal class KeyboardVoiceRingView(context: Context) : View(context) {

    enum class Mode {
        RECORDING_EMERALD,
        LIVE_DISCONNECTED_AMBER,
        PROCESSING_BLUE,
    }

    var recordingColor: Int = COLOR_EMERALD
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var disconnectedColor: Int = COLOR_AMBER
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var processingColor: Int = COLOR_COBALT
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var trackColor: Int = DEFAULT_TRACK_COLOR
        set(value) {
            if (field != value) {
                field = value
                trackPaint.color = value
                invalidate()
            }
        }

    private var mode: Mode = Mode.RECORDING_EMERALD
    private var pulseAlpha = 255
    private var sweepAngleOffset = 0f
    private var activeAnimator: ValueAnimator? = null

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = DEFAULT_TRACK_COLOR
    }
    private val arcRect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    fun setMode(newMode: Mode) {
        val modeChanged = mode != newMode
        mode = newMode
        if (modeChanged || (activeAnimator == null && shouldAnimate(newMode))) {
            cancelAnimator()
            when (newMode) {
                Mode.RECORDING_EMERALD -> startPulseIfAllowed()
                Mode.LIVE_DISCONNECTED_AMBER -> {
                    pulseAlpha = 255
                    sweepAngleOffset = 0f
                }
                Mode.PROCESSING_BLUE -> startSweepIfAllowed()
            }
        }
        invalidate()
    }

    fun stop() {
        cancelAnimator()
        pulseAlpha = 255
        sweepAngleOffset = 0f
        invalidate()
    }

    internal fun currentModeForTest(): Mode = mode

    internal fun isAnimatingForTest(): Boolean = activeAnimator?.isRunning == true

    private fun shouldAnimate(targetMode: Mode): Boolean =
        (targetMode == Mode.RECORDING_EMERALD || targetMode == Mode.PROCESSING_BLUE) && !isReducedMotion()

    private fun isReducedMotion(): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    private fun cancelAnimator() {
        activeAnimator?.cancel()
        activeAnimator = null
    }

    private fun startPulseIfAllowed() {
        if (isReducedMotion()) {
            pulseAlpha = 255
            return
        }
        activeAnimator = ValueAnimator.ofInt(PULSE_MIN_ALPHA, 255).apply {
            duration = PULSE_DURATION_MS
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                pulseAlpha = anim.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    private fun startSweepIfAllowed() {
        if (isReducedMotion()) {
            sweepAngleOffset = 0f
            return
        }
        activeAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = SWEEP_DURATION_MS
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                sweepAngleOffset = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        cancelAnimator()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val strokePx = (2.2f * density).coerceAtLeast(2f)
        val inset = strokePx / 2f + 1f * density
        if (w <= inset * 2f || h <= inset * 2f) return
        arcRect.set(inset, inset, w - inset, h - inset)

        when (mode) {
            Mode.RECORDING_EMERALD -> {
                ringPaint.color = recordingColor
                ringPaint.alpha = pulseAlpha
                ringPaint.strokeWidth = strokePx
                canvas.drawOval(arcRect, ringPaint)
            }
            Mode.LIVE_DISCONNECTED_AMBER -> {
                ringPaint.color = disconnectedColor
                ringPaint.alpha = 255
                ringPaint.strokeWidth = strokePx
                canvas.drawOval(arcRect, ringPaint)
            }
            Mode.PROCESSING_BLUE -> {
                trackPaint.color = trackColor
                trackPaint.strokeWidth = strokePx
                canvas.drawOval(arcRect, trackPaint)
                ringPaint.color = processingColor
                ringPaint.alpha = 255
                ringPaint.strokeWidth = strokePx
                canvas.drawArc(arcRect, -90f + sweepAngleOffset, SWEEP_DEGREES, false, ringPaint)
            }
        }
    }

    companion object {
        const val COLOR_EMERALD = 0xFF22C55E.toInt()
        const val COLOR_AMBER = 0xFFF59E0B.toInt()
        const val COLOR_COBALT = 0xFF3B82F6.toInt()
        private const val DEFAULT_TRACK_COLOR = 0x33FFFFFF
        private const val PULSE_MIN_ALPHA = 135
        private const val PULSE_DURATION_MS = 900L
        private const val SWEEP_DURATION_MS = 1_100L
        private const val SWEEP_DEGREES = 110f
    }
}
