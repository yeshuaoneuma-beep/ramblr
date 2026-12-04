// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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

/**
 * Inline visual Layouts picker panel hosted inside KeyboardWrapperView:
 * - Top bar: `<` | `Layouts` | `Add` (routes to `:app` `Page.LANGUAGES` via bridge)
 * - Center: Horizontally scrollable miniature keyboard thumbnail cards for bundled main layouts
 * - Bottom: Active language tab strip (`English (UK)` / `English (US)`) with active underline
 */
class KeyboardLayoutsPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    var onDismissRequested: (() -> Unit)? = null
    var onLayoutSelected: ((String) -> Unit)? = null
    var onLanguageSelected: ((String) -> Unit)? = null

    val backButton: ImageButton
    val titleText: TextView
    val addButton: TextView
    val cardsRow: LinearLayout
    val languageTabsRow: LinearLayout

    private val headerDivider: View
    private val bottomDivider: View

    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true

        // Top bar
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(8f), dpPx(6f), dpPx(12f), dpPx(6f))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dpPx(42f))
        }
        backButton = ImageButton(context, null, 0).apply {
            id = R.id.kb_layouts_back_btn
            layoutParams = LayoutParams(dpPx(34f), dpPx(34f))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dpPx(7f), dpPx(7f), dpPx(7f), dpPx(7f))
            setBackgroundColor(Color.TRANSPARENT)
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kb_ic_chevron_left)?.mutate())
            contentDescription = context.getString(R.string.kb_overflow_close)
            isHapticFeedbackEnabled = false
            isSoundEffectsEnabled = false
            setOnClickListener {
                triggerPressHaptic(it)
                onDismissRequested?.invoke()
            }
        }
        titleText = TextView(context).apply {
            text = context.getString(R.string.kb_layouts_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dpPx(4f)
            }
        }
        addButton = TextView(context).apply {
            id = R.id.kb_layouts_add_btn
            text = context.getString(R.string.kb_layouts_add)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dpPx(12f), dpPx(5f), dpPx(12f), dpPx(5f))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                triggerPressHaptic(it)
                RhemaKeyboardBridgeRegistry.get()
                    .onOpenKeyboardSettingsPage(RhemaKeyboardBridge.SETTINGS_PAGE_LANGUAGES)
                onDismissRequested?.invoke()
            }
        }
        header.addView(backButton)
        header.addView(titleText)
        header.addView(addButton)
        addView(header)

        headerDivider = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 1)
        }
        addView(headerDivider)

        // Center horizontally scrollable thumbnail cards
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dpPx(10f), dpPx(10f), dpPx(10f), dpPx(10f))
            clipToPadding = false
        }
        cardsRow = LinearLayout(context).apply {
            id = R.id.kb_layouts_cards_row
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        scroll.addView(cardsRow)
        addView(scroll)

        bottomDivider = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 1)
        }
        addView(bottomDivider)

        // Bottom language tab strip
        languageTabsRow = LinearLayout(context).apply {
            id = R.id.kb_layouts_lang_tabs
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dpPx(38f))
            setPadding(dpPx(8f), 0, dpPx(8f), 0)
        }
        addView(languageTabsRow)
    }

    fun refreshLayouts() {
        val sv = Settings.getValues()
        val colors = sv?.mColors
        val oneUi = colors as? OneUiKeyboardColors
        val panelBg = if (colors?.isGlassTransparencyActive() == true) {
            Color.TRANSPARENT
        } else {
            colors?.get(ColorType.MAIN_BACKGROUND) ?: 0xFF14161B.toInt()
        }
        val textColor = colors?.get(ColorType.KEY_TEXT) ?: Color.WHITE
        val iconColor = colors?.get(ColorType.TOOL_BAR_KEY) ?: textColor
        val accentColor = colors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) ?: 0xFF3B6EF6.toInt()
        val cardSurface = colors?.get(ColorType.FUNCTIONAL_KEY_BACKGROUND) ?: 0xFF20242C.toInt()
        val keySurface = colors?.get(ColorType.KEY_BACKGROUND) ?: 0xFF2D323E.toInt()
        val hairline = oneUi?.getHairlineDividerColor() ?: ColorUtils.setAlphaComponent(textColor, 46)

        setBackgroundColor(panelBg)
        headerDivider.setBackgroundColor(hairline)
        bottomDivider.setBackgroundColor(hairline)

        backButton.drawable?.mutate()?.colorFilter =
            BlendModeColorFilterCompat.createBlendModeColorFilterCompat(iconColor, BlendModeCompat.SRC_IN)
        titleText.setTextColor(textColor)
        addButton.setTextColor(textColor)
        addButton.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14f)
            setColor(Color.TRANSPARENT)
            setStroke(dpPx(1f).coerceAtLeast(1), hairline)
        }

        val layouts = KeyboardSettingsController.getBundledMainLayouts(context)
        val activeLayoutName = KeyboardSettingsController.getActiveMainLayoutName(context)
        cardsRow.removeAllViews()

        for (layout in layouts) {
            val isSelected = layout.name == activeLayoutName
            val card = buildLayoutThumbnailCard(
                option = layout,
                isSelected = isSelected,
                cardSurface = cardSurface,
                keySurface = keySurface,
                textColor = textColor,
                accentColor = accentColor,
                hairlineColor = hairline,
            )
            cardsRow.addView(card)
        }

        refreshLanguageTabs(textColor, accentColor)
    }

    private fun buildLayoutThumbnailCard(
        option: BundledLayoutOption,
        isSelected: Boolean,
        cardSurface: Int,
        keySurface: Int,
        textColor: Int,
        accentColor: Int,
        hairlineColor: Int,
    ): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            tag = option.name
            this.isSelected = isSelected
            isClickable = true
            isFocusable = true
            contentDescription = option.displayName
            layoutParams = LayoutParams(dpPx(134f), LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dpPx(10f)
            }
            setPadding(dpPx(6f), dpPx(6f), dpPx(6f), dpPx(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f)
                setColor(cardSurface)
                setStroke(
                    dpPx(if (isSelected) 1.5f else 1f).coerceAtLeast(1),
                    if (isSelected) accentColor else hairlineColor,
                )
            }
            setOnClickListener {
                triggerPressHaptic(it)
                if (KeyboardSettingsController.setActiveMainLayoutName(context, option.name)) {
                    onLayoutSelected?.invoke(option.name)
                    refreshLayouts()
                }
            }
        }

        val thumbFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dpPx(78f))
        }
        val wireframe = MiniKeyboardWireframeView(
            context = context,
            rows = option.previewRows,
            keyFillColor = keySurface,
            keyTextColor = textColor,
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        thumbFrame.addView(wireframe)

        if (isSelected) {
            val checkOverlay = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dpPx(26f), dpPx(26f), Gravity.CENTER)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dpPx(5f), dpPx(5f), dpPx(5f), dpPx(5f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                    setStroke(dpPx(1.5f).coerceAtLeast(1), accentColor)
                }
                val checkDrawable = ContextCompat.getDrawable(context, R.drawable.kb_ic_check)?.mutate()
                checkDrawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    0xFF111318.toInt(),
                    BlendModeCompat.SRC_IN,
                )
                setImageDrawable(checkDrawable)
            }
            thumbFrame.addView(checkOverlay)
        }
        card.addView(thumbFrame)

        val label = TextView(context).apply {
            text = option.displayName
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (isSelected) textColor else ColorUtils.setAlphaComponent(textColor, 200))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(6f)
            }
        }
        card.addView(label)
        return card
    }

    private fun refreshLanguageTabs(textColor: Int, accentColor: Int) {
        languageTabsRow.removeAllViews()
        val tags = KeyboardSettingsController.getAvailableLanguageTags()
        val activeTag = KeyboardSettingsController.getActiveLanguageTag(context)

        for (tag in tags) {
            val isActive = tag.equals(activeTag, ignoreCase = true)
            val label = when {
                tag.equals("en-GB", ignoreCase = true) -> "English (UK)"
                tag.equals("en-US", ignoreCase = true) -> "English (US)"
                else -> tag
            }
            val tab = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                this.tag = tag
                isSelected = isActive
                isClickable = true
                isFocusable = true
                layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    triggerPressHaptic(it)
                    KeyboardSettingsController.setActiveLanguageTag(context, tag)
                    onLanguageSelected?.invoke(tag)
                    refreshLayouts()
                }
            }
            val text = TextView(context).apply {
                this.text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isActive) textColor else ColorUtils.setAlphaComponent(textColor, 155))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val indicator = View(context).apply {
                layoutParams = LayoutParams(dpPx(48f), dpPx(2f))
                setBackgroundColor(if (isActive) accentColor else Color.TRANSPARENT)
            }
            tab.addView(text)
            tab.addView(indicator)
            languageTabsRow.addView(tab)
        }
    }

    private class MiniKeyboardWireframeView(
        context: Context,
        private val rows: List<String>,
        keyFillColor: Int,
        keyTextColor: Int,
    ) : View(context) {
        private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = keyFillColor
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(keyTextColor, 225)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val gap = resources.displayMetrics.density * 2f
            val totalRows = 4
            val rowH = (h - gap * (totalRows + 1)) / totalRows
            val radius = resources.displayMetrics.density * 2.5f
            textPaint.textSize = (rowH * 0.56f).coerceIn(6f, 18f)
            val textOffset = -(textPaint.descent() + textPaint.ascent()) * 0.5f

            for (rowIdx in 0 until minOf(3, rows.size)) {
                val chars = rows[rowIdx]
                if (chars.isEmpty()) continue
                val rowTop = gap + rowIdx * (rowH + gap)
                val insetFrac = when (rowIdx) {
                    1 -> 0.04f
                    2 -> 0.11f
                    else -> 0f
                }
                val usableW = w * (1f - 2f * insetFrac)
                val startX = w * insetFrac + gap
                val count = chars.length
                val keyW = ((usableW - gap * (count + 1)) / count).coerceAtLeast(2f)

                for (i in 0 until count) {
                    val left = startX + i * (keyW + gap)
                    rect.set(left, rowTop, left + keyW, rowTop + rowH)
                    canvas.drawRoundRect(rect, radius, radius, keyPaint)
                    canvas.drawText(
                        chars[i].toString(),
                        rect.centerX(),
                        rect.centerY() + textOffset,
                        textPaint,
                    )
                }
            }

            // Bottom miniature spacebar row
            val spaceTop = gap + 3 * (rowH + gap)
            val spaceLeft = w * 0.24f
            val spaceRight = w * 0.76f
            rect.set(gap, spaceTop, spaceLeft - gap, spaceTop + rowH)
            canvas.drawRoundRect(rect, radius, radius, keyPaint)
            rect.set(spaceLeft, spaceTop, spaceRight, spaceTop + rowH)
            canvas.drawRoundRect(rect, radius, radius, keyPaint)
            rect.set(spaceRight + gap, spaceTop, w - gap, spaceTop + rowH)
            canvas.drawRoundRect(rect, radius, radius, keyPaint)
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
