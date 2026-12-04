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
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardActionListener
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings

/**
 * Container around the main/emoji/clipboard keyboard views, hosting:
 * - Samsung One UI matte 2-icon One-Handed side dock rail (`kb_one_handed_rail`)
 * - Overflow tools drawer (`kb_overflow_tools_view`, strictly confined inside the keyboard column)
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

    var resizeOverlayActive = false
        set(active) {
            if (field == active) return
            field = active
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
        // Keep rail container transparent so mMainKeyboardFrame's exact active surface color,
        // 2-color gradient, Frosted glass alpha, or 0% Outlined/Minimal transparency spans seamlessly.
        rail.setBackgroundColor(Color.TRANSPARENT)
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
        val showRail = oneHandedModeEnabled && !resizeOverlayActive
        oneHandedRail?.visibility = if (showRail) VISIBLE else GONE
        if (showRail) {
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
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
                keyboardActionListener?.onCodeInput(
                    KeyCode.TOGGLE_ONE_HANDED_MODE,
                    Constants.NOT_A_COORDINATE,
                    Constants.NOT_A_COORDINATE,
                    false,
                )
            }
            R.id.kb_one_handed_flip_btn -> {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
                keyboardActionListener?.onCodeInput(
                    KeyCode.SWITCH_ONE_HANDED_MODE,
                    Constants.NOT_A_COORDINATE,
                    Constants.NOT_A_COORDINATE,
                    false,
                )
            }
        }
    }

    private fun resolvePrimaryContentView(): View? {
        val emojiView = findViewById<View?>(R.id.emoji_palettes_view)
        if (emojiView != null && emojiView.visibility == VISIBLE) {
            return emojiView
        }
        val clipboardView = findViewById<View?>(R.id.clipboard_history_view)
        if (clipboardView != null && clipboardView.visibility == VISIBLE) {
            return clipboardView
        }
        val mainKeyboardView = findViewById<View?>(R.id.keyboard_view)
        if (mainKeyboardView != null && mainKeyboardView.visibility != GONE) {
            return mainKeyboardView
        }
        return mainKeyboardView
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val primary = resolvePrimaryContentView()
        if (primary == null) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        // Measure the active primary keyboard content view FIRST so overlay children
        // (kb_resize_overlay_view, kb_overflow_tools_view, kb_one_handed_rail) can NEVER
        // inflate KeyboardWrapperView height in docked AT_MOST mode.
        measureChildWithMargins(primary, widthMeasureSpec, 0, heightMeasureSpec, 0)

        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val primaryW = primary.measuredWidth + paddingLeft + paddingRight
        val wrapperWidth = when (widthMode) {
            MeasureSpec.EXACTLY -> widthSize
            MeasureSpec.AT_MOST -> if (oneHandedModeEnabled) widthSize else primaryW.coerceAtMost(widthSize).coerceAtLeast(suggestedMinimumWidth)
            else -> primaryW.coerceAtLeast(suggestedMinimumWidth)
        }

        val primaryH = primary.measuredHeight + paddingTop + paddingBottom
        val wrapperHeight = resolveSize(primaryH.coerceAtLeast(suggestedMinimumHeight), heightMeasureSpec)

        val innerWidth = (wrapperWidth - paddingLeft - paddingRight).coerceAtLeast(0)
        val innerHeight = (wrapperHeight - paddingTop - paddingBottom).coerceAtLeast(0)
        val kbColumnWidth = primary.measuredWidth.coerceIn(0, innerWidth)
        val spareWidth = (innerWidth - kbColumnWidth).coerceAtLeast(0)

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child === primary || child.visibility == GONE) continue
            when (child.id) {
                R.id.kb_resize_overlay_view -> {
                    child.measure(
                        MeasureSpec.makeMeasureSpec(innerWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(innerHeight, MeasureSpec.EXACTLY),
                    )
                }
                R.id.kb_overflow_tools_view,
                R.id.kb_ai_polish_panel_view,
                R.id.kb_layouts_panel_view -> {
                    val targetWidth = if (oneHandedModeEnabled) kbColumnWidth else innerWidth
                    child.measure(
                        MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(innerHeight, MeasureSpec.EXACTLY),
                    )
                }
                R.id.kb_one_handed_rail -> {
                    child.measure(
                        MeasureSpec.makeMeasureSpec(spareWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(innerHeight, MeasureSpec.EXACTLY),
                    )
                }
                else -> {
                    measureChildWithMargins(
                        child,
                        MeasureSpec.makeMeasureSpec(innerWidth, MeasureSpec.AT_MOST),
                        0,
                        MeasureSpec.makeMeasureSpec(innerHeight, MeasureSpec.AT_MOST),
                        0,
                    )
                }
            }
        }

        setMeasuredDimension(wrapperWidth, wrapperHeight)
    }

    @SuppressLint("RtlHardcoded")
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top

        if (!oneHandedModeEnabled) {
            super.onLayout(changed, left, top, right, bottom)
            layoutOverlays(0, width, width, height)
            return
        }

        val isLeftGravity = oneHandedGravity == Gravity.LEFT
        val keyboardView = KeyboardSwitcher.getInstance().visibleKeyboardView
        val kbWidth = (keyboardView?.measuredWidth ?: width).coerceAtMost(width)
        val kbHeight = (keyboardView?.measuredHeight ?: height).coerceAtLeast(0)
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

        // Confine Tools drawer strictly inside the One-Handed keyboard column so the full-height
        // matte side rail remains completely visible and interactive beside it.
        layoutOverlays(keyboardLeft, kbWidth, width, kbHeight.coerceAtLeast(height))
    }

    private fun layoutOverlays(keyboardLeft: Int, kbWidth: Int, fullWidth: Int, height: Int) {
        val overflowPanel = findViewById<View?>(R.id.kb_overflow_tools_view)
        if (overflowPanel != null && overflowPanel.visibility == VISIBLE) {
            val targetWidth = if (oneHandedModeEnabled) kbWidth else fullWidth
            val targetLeft = if (oneHandedModeEnabled) keyboardLeft else 0
            overflowPanel.measure(
                MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            overflowPanel.layout(targetLeft, 0, targetLeft + targetWidth, height)
        }
        val aiPolishPanel = findViewById<View?>(R.id.kb_ai_polish_panel_view)
        if (aiPolishPanel != null && aiPolishPanel.visibility == VISIBLE) {
            val targetWidth = if (oneHandedModeEnabled) kbWidth else fullWidth
            val targetLeft = if (oneHandedModeEnabled) keyboardLeft else 0
            aiPolishPanel.measure(
                MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            aiPolishPanel.layout(targetLeft, 0, targetLeft + targetWidth, height)
        }
        val layoutsPanel = findViewById<View?>(R.id.kb_layouts_panel_view)
        if (layoutsPanel != null && layoutsPanel.visibility == VISIBLE) {
            val targetWidth = if (oneHandedModeEnabled) kbWidth else fullWidth
            val targetLeft = if (oneHandedModeEnabled) keyboardLeft else 0
            layoutsPanel.measure(
                MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            layoutsPanel.layout(targetLeft, 0, targetLeft + targetWidth, height)
        }
        val resizeOverlay = findViewById<View?>(R.id.kb_resize_overlay_view)
        if (resizeOverlay != null && resizeOverlay.visibility == VISIBLE) {
            resizeOverlay.measure(
                MeasureSpec.makeMeasureSpec(fullWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
            )
            resizeOverlay.layout(0, 0, fullWidth, height)
        }
    }
}
