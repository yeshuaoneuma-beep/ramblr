// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.graphics.ColorUtils
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings

/**
 * Compact inline 4-Mode Quick Bar mounted directly in the top strip row:
 * `<` | `Full` | `One-Hand` | `Float` | `Thumb` | `Resize`.
 */
class KeyboardModesBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    var onCloseRequested: (() -> Unit)? = null
    var onModeSelected: ((KeyboardSwitcher.KeyboardDisplayMode) -> Unit)? = null
    var onResizeRequested: (() -> Unit)? = null

    val backButton: ImageButton
    val fullButton: FrameLayout
    val oneHandButton: FrameLayout
    val floatButton: FrameLayout
    val thumbButton: FrameLayout
    val resizeButton: FrameLayout

    private data class ModeSlot(
        val mode: KeyboardSwitcher.KeyboardDisplayMode?,
        val container: FrameLayout,
        val icon: ImageView,
        val label: TextView,
        val checkBadge: ImageView?,
    )

    private val slots: List<ModeSlot>

    init {
        id = R.id.kb_modes_bar
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpPx(4f), dpPx(2f), dpPx(4f), dpPx(2f))

        backButton = ImageButton(context, null, 0).apply {
            id = R.id.kb_modes_back_btn
            layoutParams = LayoutParams(dpPx(30f), dpPx(32f)).apply {
                marginEnd = dpPx(2f)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dpPx(5f), dpPx(5f), dpPx(5f), dpPx(5f))
            setBackgroundColor(Color.TRANSPARENT)
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kb_ic_chevron_left)?.mutate())
            contentDescription = context.getString(R.string.kb_overflow_close)
            isHapticFeedbackEnabled = false
            isSoundEffectsEnabled = false
            setOnClickListener {
                triggerPressHaptic(it)
                onCloseRequested?.invoke()
            }
        }
        addView(backButton)

        val fullSlot = buildSlot(
            id = R.id.kb_modes_full_btn,
            iconRes = R.drawable.kb_ic_mode_full,
            labelText = context.getString(R.string.kb_mode_full),
            mode = KeyboardSwitcher.KeyboardDisplayMode.FULL,
            includeCheck = true,
        )
        val oneHandSlot = buildSlot(
            id = R.id.kb_modes_one_hand_btn,
            iconRes = R.drawable.kb_ic_mode_one_hand,
            labelText = context.getString(R.string.kb_mode_one_hand),
            mode = KeyboardSwitcher.KeyboardDisplayMode.ONE_HAND,
            includeCheck = true,
        )
        val floatSlot = buildSlot(
            id = R.id.kb_modes_float_btn,
            iconRes = R.drawable.kb_ic_mode_float,
            labelText = context.getString(R.string.kb_mode_float),
            mode = KeyboardSwitcher.KeyboardDisplayMode.FLOAT,
            includeCheck = true,
        )
        val thumbSlot = buildSlot(
            id = R.id.kb_modes_thumb_btn,
            iconRes = R.drawable.kb_ic_mode_thumb,
            labelText = context.getString(R.string.kb_mode_thumb),
            mode = KeyboardSwitcher.KeyboardDisplayMode.THUMB,
            includeCheck = true,
        )
        val resizeSlot = buildSlot(
            id = R.id.kb_modes_resize_btn,
            iconRes = R.drawable.kb_ic_keyboard_size,
            labelText = context.getString(R.string.kb_mode_resize),
            mode = null,
            includeCheck = false,
        )

        fullButton = fullSlot.container
        oneHandButton = oneHandSlot.container
        floatButton = floatSlot.container
        thumbButton = thumbSlot.container
        resizeButton = resizeSlot.container

        slots = listOf(fullSlot, oneHandSlot, floatSlot, thumbSlot, resizeSlot)
        slots.forEach { addView(it.container) }

        refreshState(KeyboardSwitcher.KeyboardDisplayMode.FULL)
    }

    private fun buildSlot(
        id: Int,
        iconRes: Int,
        labelText: String,
        mode: KeyboardSwitcher.KeyboardDisplayMode?,
        includeCheck: Boolean,
    ): ModeSlot {
        val container = FrameLayout(context).apply {
            this.id = id
            isClickable = true
            isFocusable = true
            contentDescription = labelText
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dpPx(1f)
                marginEnd = dpPx(1f)
            }
            setOnClickListener {
                triggerPressHaptic(it)
                if (mode != null) {
                    onModeSelected?.invoke(mode)
                } else {
                    onResizeRequested?.invoke()
                }
            }
        }

        val inner = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            setPadding(dpPx(2f), dpPx(2f), dpPx(2f), dpPx(1f))
        }

        val icon = ImageView(context).apply {
            layoutParams = LayoutParams(dpPx(17f), dpPx(17f))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate())
        }
        val label = TextView(context).apply {
            text = labelText
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(1f)
            }
        }
        inner.addView(icon)
        inner.addView(label)
        container.addView(inner)

        val checkBadge = if (includeCheck) {
            ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dpPx(11f), dpPx(11f), Gravity.TOP or Gravity.END).apply {
                    topMargin = dpPx(2f)
                    marginEnd = dpPx(3f)
                }
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dpPx(2f), dpPx(2f), dpPx(2f), dpPx(2f))
                setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kb_ic_check)?.mutate())
                visibility = GONE
            }.also { container.addView(it) }
        } else {
            null
        }

        return ModeSlot(mode, container, icon, label, checkBadge)
    }

    fun refreshState(activeMode: KeyboardSwitcher.KeyboardDisplayMode) {
        val sv = Settings.getValues()
        val colors = sv?.mColors
        val oneUi = colors as? OneUiKeyboardColors
        val bgColor = oneUi?.getDualRowToolbarBackground()
            ?: colors?.get(ColorType.STRIP_BACKGROUND)
            ?: 0xFF17191E.toInt()
        val iconColor = colors?.get(ColorType.TOOL_BAR_KEY) ?: Color.WHITE
        val accentColor = colors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) ?: 0xFF3B6EF6.toInt()
        val hairlineColor = oneUi?.getHairlineDividerColor() ?: ColorUtils.setAlphaComponent(iconColor, 46)

        setBackgroundColor(if (colors?.isGlassTransparencyActive() == true) Color.TRANSPARENT else bgColor)
        backButton.drawable?.mutate()?.colorFilter =
            BlendModeColorFilterCompat.createBlendModeColorFilterCompat(iconColor, BlendModeCompat.SRC_IN)

        for (slot in slots) {
            val isActive = slot.mode != null && slot.mode == activeMode
            slot.container.isSelected = isActive
            val tint = if (isActive) accentColor else iconColor
            slot.icon.drawable?.mutate()?.colorFilter =
                BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN)
            slot.label.setTextColor(if (isActive) tint else ColorUtils.setAlphaComponent(iconColor, 200))
            slot.label.setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)

            slot.container.background = if (isActive) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8f)
                    setColor(ColorUtils.setAlphaComponent(accentColor, 34))
                    setStroke(dpPx(1f).coerceAtLeast(1), hairlineColor)
                }
            } else {
                null
            }

            slot.checkBadge?.let { badge ->
                badge.visibility = if (isActive) VISIBLE else GONE
                if (isActive) {
                    badge.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(accentColor)
                    }
                    badge.drawable?.mutate()?.colorFilter =
                        BlendModeColorFilterCompat.createBlendModeColorFilterCompat(Color.WHITE, BlendModeCompat.SRC_IN)
                }
            }
        }
    }

    private fun triggerPressHaptic(view: View) {
        runCatching {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun dpPx(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
