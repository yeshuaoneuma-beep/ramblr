// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors

/**
 * Adaptive RecyclerView grid for complete, single-line classic emoticons & kaomoji.
 * Short kaomoji pack tightly (4/row normal, 3/row compact), medium kaomoji span wider
 * (3/row normal, 2/row compact), and wide kaomoji get generous half/full width with
 * uniform auto-sizing so glyphs never clip or wrap awkwardly.
 */
internal class KaomojiGridAdapter(
    private var items: List<String>,
    private var colors: Colors,
    private val listener: OnKaomojiSelectedListener,
) : RecyclerView.Adapter<KaomojiGridAdapter.ViewHolder>() {

    fun interface OnKaomojiSelectedListener {
        fun onKaomojiSelected(kaomoji: String)
    }

    class ViewHolder(val textView: TextView) : RecyclerView.ViewHolder(textView)

    fun refreshThemeColors(newColors: Colors) {
        colors = newColors
        notifyDataSetChanged()
    }

    fun updateItems(newItems: List<String>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val ctx = parent.context
        val density = ctx.resources.displayMetrics.density
        val tv = TextView(ctx).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            val padH = (6f * density + 0.5f).toInt()
            val padV = (4f * density + 0.5f).toInt()
            setPadding(padH, padV, padH, padV)
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                10,
                15,
                1,
                TypedValue.COMPLEX_UNIT_SP,
            )
            val margin = (3f * density + 0.5f).toInt()
            val cellHeight = (42f * density + 0.5f).toInt()
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                cellHeight,
            ).apply {
                setMargins(margin, margin, margin, margin)
            }
            isClickable = true
            isFocusable = true
        }
        return ViewHolder(tv)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val kaomoji = items[position]
        val tv = holder.textView
        tv.text = kaomoji
        tv.contentDescription = kaomoji
        applyCellTheme(tv)
        tv.setOnClickListener {
            listener.onKaomojiSelected(kaomoji)
        }
    }

    private fun applyCellTheme(tv: TextView) {
        val density = tv.resources.displayMetrics.density
        val oneUi = colors as? OneUiKeyboardColors
        val isHighContrast = oneUi?.spec?.isHighContrast == true
        val style = colors.getTransparencyStyle()
        val glassAlpha = oneUi?.effectiveSurfaceGlassAlphaPercent ?: 100
        val textColor = colors.get(ColorType.EMOJI_KEY_TEXT)
        val accentColor = colors.get(ColorType.EMOJI_CATEGORY_SELECTED)
        val isLightText = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(textColor, 0xFF)) >= 0.45

        tv.setTextColor(textColor)
        if (colors.needsAdaptiveContrastShadow()) {
            val shadowColor = if (isLightText) 0xCC000000.toInt() else 0xCCFFFFFF.toInt()
            tv.setShadowLayer(2.5f * density, 0f, 0.8f * density, shadowColor)
        } else {
            tv.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        val radiusPx = 10f * density
        val normalBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val pressedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }

        when {
            style == KeyboardTransparencyStyle.OUTLINED -> {
                val wireColor = oneUi?.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL) ?: textColor
                normalBg.setColor(Color.TRANSPARENT)
                normalBg.setStroke(maxOf(1, (1.25f * density).toInt()), wireColor)
                pressedBg.setColor(ColorUtils.setAlphaComponent(accentColor, 56))
                pressedBg.setStroke(maxOf(1, (1.5f * density).toInt()), accentColor)
            }
            style == KeyboardTransparencyStyle.MINIMAL -> {
                normalBg.setColor(Color.TRANSPARENT)
                pressedBg.setColor(ColorUtils.setAlphaComponent(accentColor, 48))
                pressedBg.setStroke(maxOf(1, (1f * density).toInt()), ColorUtils.setAlphaComponent(accentColor, 140))
            }
            isHighContrast -> {
                normalBg.setColor(Color.TRANSPARENT)
                val borderColor = oneUi.spec.keyBorder ?: textColor
                normalBg.setStroke(maxOf(1, (1.25f * density).toInt()), borderColor)
                pressedBg.setColor(ColorUtils.setAlphaComponent(accentColor, 72))
                pressedBg.setStroke(maxOf(1, (1.5f * density).toInt()), accentColor)
            }
            glassAlpha <= 0 -> {
                normalBg.setColor(Color.TRANSPARENT)
                pressedBg.setColor(ColorUtils.setAlphaComponent(accentColor, 48))
            }
            else -> {
                val subtleCard = if (isLightText) {
                    ColorUtils.setAlphaComponent(Color.WHITE, (18 * glassAlpha / 100).coerceIn(6, 20))
                } else {
                    ColorUtils.setAlphaComponent(Color.BLACK, (14 * glassAlpha / 100).coerceIn(5, 16))
                }
                val pressedCard = if (isLightText) {
                    ColorUtils.setAlphaComponent(Color.WHITE, (44 * glassAlpha / 100).coerceIn(18, 48))
                } else {
                    ColorUtils.setAlphaComponent(Color.BLACK, (32 * glassAlpha / 100).coerceIn(14, 36))
                }
                normalBg.setColor(subtleCard)
                pressedBg.setColor(pressedCard)
            }
        }

        val stateBg = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedBg)
            addState(intArrayOf(), normalBg)
        }
        tv.background = stateBg
    }

    fun createLayoutManager(context: Context, compact: Boolean): GridLayoutManager {
        val spanCount = if (compact) 6 else 12
        return GridLayoutManager(context, spanCount).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    val text = items.getOrNull(position) ?: return if (compact) 2 else 3
                    val len = text.length
                    return if (compact) {
                        when {
                            len <= 5 -> 2
                            len <= 10 -> 3
                            else -> 6
                        }
                    } else {
                        when {
                            len <= 5 -> 3
                            len <= 10 -> 4
                            else -> 6
                        }
                    }
                }
            }
        }
    }
}
