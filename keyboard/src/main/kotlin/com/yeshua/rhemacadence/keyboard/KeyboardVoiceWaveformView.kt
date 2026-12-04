// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Compact theme-aware 5-bar vertical audio waveform view for the inline voice dictation pill.
 *
 * Pre-allocates [paint] and [barRect] so `onDraw` performs zero per-frame allocations, applies
 * exponential rise/fall smoothing (`RISE_MS = 90f`, `FALL_MS = 210f`), and strictly honors
 * `ANIMATOR_DURATION_SCALE == 0f` by never scheduling repeating frame callbacks in reduced motion.
 */
internal class KeyboardVoiceWaveformView(context: Context) : View(context) {

    var barColor: Int = DEFAULT_BAR_COLOR
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val barRect = RectF()

    private var active = false
    private var targetLevel = 0f
    private var smoothedLevel = 0f
    private var lastFrameMs = 0L
    private var reducedMotion = false
    private var frameScheduled = false

    private val frameRunnable = Runnable {
        frameScheduled = false
        if (active && !reducedMotion) {
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    fun setActive(on: Boolean) {
        val currentReducedMotion = isReducedMotion()
        if (active == on && reducedMotion == currentReducedMotion) {
            if (on && !reducedMotion && !frameScheduled) {
                scheduleNextFrame()
            }
            return
        }
        active = on
        reducedMotion = currentReducedMotion
        if (!on) {
            targetLevel = 0f
            smoothedLevel = 0f
            lastFrameMs = 0L
        }
        removeCallbacks(frameRunnable)
        frameScheduled = false
        if (on && !reducedMotion) {
            scheduleNextFrame()
        }
        invalidate()
    }

    fun push(level: Float) {
        targetLevel = level.coerceIn(0f, 1f)
        if (!active) return
        if (isReducedMotion()) {
            reducedMotion = true
            removeCallbacks(frameRunnable)
            frameScheduled = false
            smoothedLevel = targetLevel
            invalidate()
        } else if (!frameScheduled) {
            scheduleNextFrame()
        }
    }

    fun stop() {
        active = false
        targetLevel = 0f
        smoothedLevel = 0f
        lastFrameMs = 0L
        removeCallbacks(frameRunnable)
        frameScheduled = false
        invalidate()
    }

    internal fun isAnimatingForTest(): Boolean = active && !reducedMotion && frameScheduled

    private fun isReducedMotion(): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    private fun scheduleNextFrame() {
        if (!active || reducedMotion || frameScheduled) return
        if (isReducedMotion()) {
            reducedMotion = true
            return
        }
        val now = SystemClock.uptimeMillis()
        val elapsed = if (lastFrameMs == 0L) FRAME_INTERVAL_MS else (now - lastFrameMs).coerceAtLeast(0L)
        val delay = (FRAME_INTERVAL_MS - elapsed).coerceIn(1L, FRAME_INTERVAL_MS)
        frameScheduled = true
        postDelayed(frameRunnable, delay)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        frameScheduled = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        if (availW <= 0f || availH <= 0f) return

        val now = SystemClock.uptimeMillis()
        val animate = active && !reducedMotion && !isReducedMotion()
        val seconds = if (animate) {
            val dt = if (lastFrameMs == 0L) 16f else (now - lastFrameMs).coerceIn(0L, 100L).toFloat()
            lastFrameMs = now
            val tau = if (targetLevel > smoothedLevel) RISE_MS else FALL_MS
            smoothedLevel += (targetLevel - smoothedLevel) * (1f - exp(-dt / tau))
            now / 1000f
        } else {
            0f
        }

        val barCount = BASE_RATIOS.size
        val density = resources.displayMetrics.density
        val barWidth = (availW / (barCount + (barCount - 1) * GAP_RATIO)).coerceAtLeast(1.8f * density)
        val gap = barWidth * GAP_RATIO
        val totalW = barWidth * barCount + gap * (barCount - 1)
        val startX = paddingLeft + (availW - totalW) / 2f
        val centerY = paddingTop + availH / 2f
        val maxBarH = availH * 0.90f
        val radius = barWidth / 2f

        paint.color = barColor
        for (i in 0 until barCount) {
            val baseRatio = BASE_RATIOS[i]
            val ratio = if (animate) {
                val wave = 0.5f + 0.5f * sin(2.0 * PI * (seconds * BAR_FREQS[i] + BAR_PHASES[i])).toFloat()
                val dynamicBoost = (0.14f + smoothedLevel * 0.86f) * (0.28f + 0.72f * wave)
                (baseRatio * 0.42f + dynamicBoost * 0.78f).coerceIn(0.22f, 1.0f)
            } else {
                baseRatio
            }
            val h = (maxBarH * ratio).coerceAtLeast(barWidth)
            val left = startX + i * (barWidth + gap)
            barRect.set(left, centerY - h / 2f, left + barWidth, centerY + h / 2f)
            canvas.drawRoundRect(barRect, radius, radius, paint)
        }

        if (animate) {
            scheduleNextFrame()
        }
    }

    companion object {
        const val DEFAULT_BAR_COLOR = Color.WHITE
        private val BASE_RATIOS = floatArrayOf(0.36f, 0.72f, 1.00f, 0.64f, 0.42f)
        private val BAR_FREQS = floatArrayOf(1.8f, 2.3f, 2.65f, 2.15f, 1.95f)
        private val BAR_PHASES = floatArrayOf(0.0f, 0.22f, 0.47f, 0.71f, 0.89f)
        private const val GAP_RATIO = 0.78f
        private const val RISE_MS = 90f
        private const val FALL_MS = 210f
        private const val FRAME_INTERVAL_MS = 33L
    }
}
