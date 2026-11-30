// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.latin

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import helium314.keyboard.keyboard.KeyboardActionListener
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings

/**
 * Container around the main/emoji/clipboard keyboard views, hosting:
 * - Samsung One UI matte 2-icon One-Handed side dock rail (`kb_one_handed_rail`)
 * - Overflow tools drawer (`kb_overflow_tools_view`)
 * - Interactive on-keyboard resize overlay (`kb_resize_overlay_view`)
 */
class KeyboardWrapperView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0,
) : FrameLayout(context, attrs, defStyle), View.OnClickListener {

    var keyboardActionListener: KeyboardActionListener? = null

    private var oneHandedRail: LinearLayout? = null
    private var expandFullBtn: ImageButton? = null
    private var flipSideBtn: ImageButton? = null

    var oneHandedModeEnabled = false
        set(enabled) {
            field = enabled
            updateViewsVisibility()
            requestLayout()
        }

    var oneHandedGravity = Gravity.NO_GRAVITY
        set(value) {
            field = value
            updateSwitchButtonSide()
            requestLayout()
        }

    @SuppressLint("ClickableViewAccessibility")
    override fun onFinishInflate() {
        super.onFinishInflate()
        // Keep legacy 3 buttons strictly GONE so no black void or 4-way/resize clutter ever appears.
        findViewById<View?>(R.id.btn_stop_one_handed_mode)?.visibility = GONE
        findViewById<View?>(R.id.btn_switch_one_handed_mode)?.visibility = GONE
        findViewById<View?>(R.id.btn_resize_one_handed_mode)?.visibility = GONE
        findViewById<View?>(R.id.backgroundGatheringIndicator)?.visibility = GONE

        oneHandedRail = findViewById(R.id.kb_one_handed_rail)
        expandFullBtn = findViewById(R.id.kb_one_handed_expand_btn)
        flipSideBtn = findViewById(R.id.kb_one_handed_flip_btn)

        oneHandedRail?.visibility = GONE
        expandFullBtn?.setOnClickListener(this)
        flipSideBtn?.setOnClickListener(this)
        expandFullBtn?.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kb_ic_expand_full)?.mutate())

        applyOneHandedRailTheme()
        updateSwitchButtonSide()
    }

    fun applyOneHandedRailTheme() {
        val colors = Settings.getValues()?.mColors ?: return
        val rail = oneHandedRail ?: return
        val oneUiColors = colors as? OneUiKeyboardColors
        val railFill = oneUiColors?.getSideDockRailColor() ?: run {
            val canvas = colors.get(ColorType.MAIN_BACKGROUND)
            if (ColorUtils.calculateLuminance(canvas) < 0.45) 0xFF24262B.toInt() else 0xFFDDE1E8.toInt()
        }
        val isHighContrast = oneUiColors?.spec?.isHighContrast == true
        rail.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(railFill)
            if (isHighContrast) {
                val strokeColor = oneUiColors?.spec?.keyBorder ?: colors.get(ColorType.TOOL_BAR_KEY)
                setStroke((1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1), strokeColor)
            }
        }
        expandFullBtn?.let {
            colors.setColor(it, ColorType.ONE_HANDED_MODE_BUTTON)
            colors.setBackground(it, ColorType.ONE_HANDED_MODE_BUTTON)
        }
        flipSideBtn?.let {
            colors.setColor(it, ColorType.ONE_HANDED_MODE_BUTTON)
            colors.setBackground(it, ColorType.ONE_HANDED_MODE_BUTTON)
        }
    }

    @SuppressLint("RtlHardcoded")
    fun switchOneHandedModeSide() {
        oneHandedGravity = if (oneHandedGravity == Gravity.LEFT) Gravity.RIGHT else Gravity.LEFT
    }

    private fun updateViewsVisibility() {
        oneHandedRail?.visibility = if (oneHandedModeEnabled) VISIBLE else GONE
        if (oneHandedModeEnabled) {
            applyOneHandedRailTheme()
            updateSwitchButtonSide()
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun updateSwitchButtonSide() {
        val btn = flipSideBtn ?: return
        val dockedLeft = oneHandedGravity == Gravity.LEFT
        // When docked right, show chevron-left to move left; when docked left, show chevron-right to move right.
        val iconRes = if (dockedLeft) R.drawable.kb_ic_chevron_right else R.drawable.kb_ic_chevron_left
        btn.setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate())
        btn.contentDescription = context.getString(
            if (dockedLeft) R.string.kb_one_handed_switch_right else R.string.kb_one_handed_switch_left,
        )
        Settings.getValues()?.mColors?.setColor(btn, ColorType.ONE_HANDED_MODE_BUTTON)
    }

    override fun onClick(view: View) {
        when (view.id) {
            R.id.kb_one_handed_expand_btn -> {
                keyboardActionListener?.onCodeInput(
                    KeyCode.TOGGLE_ONE_HANDED_MODE,
                    Constants.NOT_A_COORDINATE,
                    Constants.NOT_A_COORDINATE,
                    false,
                )
            }
            R.id.kb_one_handed_flip_btn -> {
                keyboardActionListener?.onCodeInput(
                    KeyCode.SWITCH_ONE_HANDED_MODE,
                    Constants.NOT_A_COORDINATE,
                    Constants.NOT_A_COORDINATE,
                    false,
                )
            }
        }
    }

    @SuppressLint("RtlHardcoded")
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top

        if (!oneHandedModeEnabled) {
            super.onLayout(changed, left, top, right, bottom)
            layoutFullOverlays(width, height)
            return
        }

        val isLeftGravity = oneHandedGravity == Gravity.LEFT
        val keyboardView = KeyboardSwitcher.getInstance().visibleKeyboardView
        val kbWidth = keyboardView?.measuredWidth ?: width
        val kbHeight = keyboardView?.measuredHeight ?: height
        val spareWidth = (width - kbWidth).coerceAtLeast(0)

        val keyboardLeft = if (isLeftGravity) 0 else spareWidth
        keyboardView?.layout(
            keyboardLeft,
            0,
            keyboardLeft + kbWidth,
            kbHeight,
        )

        val rail = oneHandedRail
        if (rail != null && rail.visibility == VISIBLE && spareWidth > 0) {
            val railLeft = if (isLeftGravity) kbWidth else 0
            rail.measure(
                MeasureSpec.makeMeasureSpec(spareWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(kbHeight, MeasureSpec.EXACTLY),
            )
            rail.layout(railLeft, 0, railLeft + spareWidth, kbHeight)
        }

        layoutFullOverlays(width, kbHeight.coerceAtLeast(height))
    }

    private fun layoutFullOverlays(width: Int, height: Int) {
        val overflowPanel = findViewById<View?>(R.id.kb_overflow_tools_view)
        if (overflowPanel != null && overflowPanel.visibility == VISIBLE) {
            overflowPanel.measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            overflowPanel.layout(0, 0, width, height)
        }
        val resizeOverlay = findViewById<View?>(R.id.kb_resize_overlay_view)
        if (resizeOverlay != null && resizeOverlay.visibility == VISIBLE) {
            resizeOverlay.measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            resizeOverlay.layout(0, 0, width, height)
        }
    }
}
