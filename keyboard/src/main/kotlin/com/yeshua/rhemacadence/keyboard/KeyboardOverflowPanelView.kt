// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.graphics.ColorUtils
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.ToolbarKey
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Shared portrait/tablet gate for Split keyboard mode:
 * supported ONLY in landscape orientation or when display width >= 600dp.
 */
fun isSplitLayoutSupported(context: Context): Boolean =
    ResourceUtils.isSplitLayoutSupported(context)

/**
 * Metadata and action descriptor for an item rendered inside [KeyboardOverflowPanelView].
 */
data class OverflowToolItem(
    val id: String,
    @StringRes val labelRes: Int,
    val labelFallback: String = "",
    val iconName: String,
    val keyCode: Int,
    val isActiveProvider: ((Context) -> Boolean)? = null,
    val onInvoke: ((Context) -> Unit)? = null,
    val isEnabledProvider: ((Context) -> Boolean)? = null,
)

/**
 * Registry of K2.4A trimmed default keyboard overflow tools (9 tools in a clean 3x3 / 4-col grid)
 * plus an extension seam for Phase K3/K4 tools.
 */
object KeyboardOverflowToolsRegistry {
    private val extensionTools = CopyOnWriteArrayList<OverflowToolItem>()

    fun registerExtensionTool(item: OverflowToolItem) {
        extensionTools.removeAll { it.id == item.id }
        extensionTools.add(item)
    }

    fun unregisterExtensionTool(id: String) {
        extensionTools.removeAll { it.id == id }
    }

    fun clearExtensionTools() {
        extensionTools.clear()
    }

    fun getDefaultTools(): List<OverflowToolItem> = listOf(
        OverflowToolItem(
            id = "one_handed",
            labelRes = R.string.kb_overflow_tool_one_handed,
            labelFallback = "One-handed",
            iconName = ToolbarKey.ONE_HANDED.name.lowercase(Locale.US),
            keyCode = KeyCode.TOGGLE_ONE_HANDED_MODE,
            isActiveProvider = { Settings.getValues()?.mOneHandedModeEnabled == true },
        ),
        OverflowToolItem(
            id = "split",
            labelRes = R.string.kb_overflow_tool_split,
            labelFallback = "Split",
            iconName = ToolbarKey.SPLIT.name.lowercase(Locale.US),
            keyCode = KeyCode.SPLIT_LAYOUT,
            isActiveProvider = {
                isSplitLayoutSupported(it) && Settings.getValues()?.mIsSplitKeyboardEnabled == true
            },
            isEnabledProvider = { isSplitLayoutSupported(it) },
        ),
        OverflowToolItem(
            id = "floating",
            labelRes = R.string.kb_overflow_tool_floating,
            labelFallback = "Floating",
            iconName = ToolbarKey.FLOATING.name.lowercase(Locale.US),
            keyCode = KeyCode.TOGGLE_FLOATING_WINDOW,
            isActiveProvider = { Settings.getValues()?.mIsFloatingKeyboard == true },
        ),
        OverflowToolItem(
            id = "keyboard_size",
            labelRes = R.string.kb_overflow_tool_keyboard_size,
            labelFallback = "Keyboard size",
            iconName = KeyboardIconsSet.NAME_KEYBOARD_SIZE,
            keyCode = KeyCode.UNSPECIFIED,
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingResizeOverlay() },
            onInvoke = { KeyboardSwitcher.getInstance().showResizeOverlay() },
        ),
        OverflowToolItem(
            id = "dpad",
            labelRes = R.string.kb_overflow_tool_dpad,
            labelFallback = "Text editing",
            iconName = ToolbarKey.DPAD.name.lowercase(Locale.US),
            keyCode = KeyCode.DPAD,
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingKeyboardId(KeyboardElement.DPAD) },
        ),
        OverflowToolItem(
            id = "undo",
            labelRes = R.string.kb_overflow_tool_undo,
            labelFallback = "Undo",
            iconName = ToolbarKey.UNDO.name.lowercase(Locale.US),
            keyCode = KeyCode.UNDO,
        ),
        OverflowToolItem(
            id = "redo",
            labelRes = R.string.kb_overflow_tool_redo,
            labelFallback = "Redo",
            iconName = ToolbarKey.REDO.name.lowercase(Locale.US),
            keyCode = KeyCode.REDO,
        ),
        OverflowToolItem(
            id = "autocorrect",
            labelRes = R.string.kb_overflow_tool_autocorrect,
            labelFallback = "Autocorrect",
            iconName = ToolbarKey.AUTOCORRECT.name.lowercase(Locale.US),
            keyCode = KeyCode.TOGGLE_AUTOCORRECT,
            isActiveProvider = { Settings.getValues()?.mAutoCorrectionEnabledPerUserSettings == true },
        ),
        OverflowToolItem(
            id = "settings",
            labelRes = R.string.kb_overflow_tool_settings,
            labelFallback = "Settings",
            iconName = ToolbarKey.SETTINGS.name.lowercase(Locale.US),
            keyCode = KeyCode.SETTINGS,
        ),
    )

    fun getAllTools(): List<OverflowToolItem> = getDefaultTools() + extensionTools
}

/**
 * Responsive 3-column (portrait/floating) / 4-column (landscape/wide) One UI overflow tools drawer
 * hosted inside KeyboardWrapperView. No redundant header row; high-contrast-safe label contrast.
 */
class KeyboardOverflowPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onToolSelected: ((OverflowToolItem) -> Unit)? = null
    var onDismissRequested: (() -> Unit)? = null

    private val gridContainer: LinearLayout

    init {
        isClickable = true
        isFocusable = true

        gridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(12), dp(10), dp(10))
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
            )
        }

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
            addView(gridContainer)
        }
        addView(scrollView)
    }

    fun refreshTools() {
        val colors: Colors = Settings.getValues()?.mColors ?: KeyboardTheme.getColorsForCurrentTheme(context)
        val iconsSet = KeyboardIconsSet.instance
        iconsSet.loadIcons(context)

        val surfaceColor = colors.get(ColorType.MAIN_BACKGROUND)
        val textColor = resolveContrastSafeTextColor(
            preferred = colors.get(ColorType.SUGGESTED_WORD),
            surfaceColor = surfaceColor,
        )
        val badgeColor = colors.getToolbarIconBadgeColor() ?: colors.get(ColorType.TOOL_BAR_EXPAND_KEY_BACKGROUND)
        val iconColor = resolveContrastSafeTextColor(
            preferred = colors.get(ColorType.TOOL_BAR_KEY),
            surfaceColor = badgeColor,
        )
        val accentColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
        val activeIconColor = bestBlackOrWhiteOn(accentColor)

        colors.setBackground(this, ColorType.MAIN_BACKGROUND)

        val columnCount = resolveColumnCount()
        gridContainer.removeAllViews()
        val tools = KeyboardOverflowToolsRegistry.getAllTools()
        var index = 0
        while (index < tools.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp(8)
                }
            }
            for (col in 0 until columnCount) {
                if (index < tools.size) {
                    val item = tools[index]
                    row.addView(
                        buildToolCell(
                            item = item,
                            iconsSet = iconsSet,
                            textColor = textColor,
                            iconColor = iconColor,
                            badgeColor = badgeColor,
                            accentColor = accentColor,
                            activeIconColor = activeIconColor,
                        ),
                    )
                    index++
                } else {
                    val spacer = Space(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    row.addView(spacer)
                }
            }
            gridContainer.addView(row)
        }
    }

    private fun resolveColumnCount(): Int {
        val isFloating = Settings.getValues()?.mIsFloatingKeyboard == true
        if (isFloating) return NARROW_COLUMN_COUNT
        val config = resources.configuration
        val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        return if (isLandscape || widthDp >= 600f) WIDE_COLUMN_COUNT else NARROW_COLUMN_COUNT
    }

    private fun buildToolCell(
        item: OverflowToolItem,
        iconsSet: KeyboardIconsSet,
        @ColorInt textColor: Int,
        @ColorInt iconColor: Int,
        @ColorInt badgeColor: Int,
        @ColorInt accentColor: Int,
        @ColorInt activeIconColor: Int,
    ): View {
        val toolEnabled = item.isEnabledProvider?.invoke(context) ?: true
        val active = toolEnabled && (item.isActiveProvider?.invoke(context) == true)

        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isEnabled = toolEnabled
            isClickable = toolEnabled
            isFocusable = toolEnabled
            alpha = if (toolEnabled) 1.0f else DISABLED_ALPHA
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (toolEnabled) {
                background = buildRoundedOverlay(Color.TRANSPARENT, pressedTint(badgeColor), 12f)
            }
        }

        val badgeBg = if (active) accentColor else badgeColor
        val iconFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                bottomMargin = dp(5)
            }
            background = buildCircleBadgeDrawable(badgeBg, pressedTint(badgeBg))
        }

        val iconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LayoutParams(dp(22), dp(22), Gravity.CENTER)
            val drawable = iconsSet.getNewDrawable(item.iconName, context)
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                if (active) activeIconColor else iconColor,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(drawable)
        }
        iconFrame.addView(iconView)

        val labelText = runCatching { context.getString(item.labelRes) }
            .getOrElse { item.labelFallback }
        val labelView = TextView(context).apply {
            text = labelText
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        cell.contentDescription = labelText
        cell.addView(iconFrame)
        cell.addView(labelView)
        if (toolEnabled) {
            cell.setOnClickListener {
                runCatching {
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                }
                onToolSelected?.invoke(item)
            }
        }
        return cell
    }

    private fun buildCircleBadgeDrawable(@ColorInt normal: Int, @ColorInt pressed: Int): StateListDrawable {
        val normalShape = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(normal)
        }
        val pressedShape = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(pressed)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedShape)
            addState(intArrayOf(), normalShape)
        }
    }

    private fun buildRoundedOverlay(@ColorInt normal: Int, @ColorInt pressed: Int, cornerDp: Float): StateListDrawable {
        val radius = cornerDp * resources.displayMetrics.density
        val normalDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(normal)
        }
        val pressedDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pressed)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedDrawable)
            addState(intArrayOf(), normalDrawable)
        }
    }

    @ColorInt
    private fun pressedTint(@ColorInt base: Int): Int {
        val isDark = ColorUtils.calculateLuminance(base) < 0.35
        return if (isDark) ColorUtils.blendARGB(base, Color.WHITE, 0.18f)
        else ColorUtils.blendARGB(base, Color.BLACK, 0.14f)
    }

    private fun dp(dpValue: Int): Int =
        (dpValue * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val NARROW_COLUMN_COUNT = 3
        private const val WIDE_COLUMN_COUNT = 4
        private const val DISABLED_ALPHA = 0.35f
        const val MIN_CONTRAST_RATIO = 4.5

        @ColorInt
        fun resolveContrastSafeTextColor(@ColorInt preferred: Int, @ColorInt surfaceColor: Int): Int {
            val opaqueSurface = ColorUtils.setAlphaComponent(surfaceColor, 0xFF)
            val opaquePreferred = ColorUtils.setAlphaComponent(preferred, 0xFF)
            if (ColorUtils.calculateContrast(opaquePreferred, opaqueSurface) >= MIN_CONTRAST_RATIO) {
                return opaquePreferred
            }
            return bestBlackOrWhiteOn(opaqueSurface)
        }

        @ColorInt
        fun bestBlackOrWhiteOn(@ColorInt background: Int): Int {
            val opaqueBg = ColorUtils.setAlphaComponent(background, 0xFF)
            val blackContrast = ColorUtils.calculateContrast(Color.BLACK, opaqueBg)
            val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, opaqueBg)
            return if (blackContrast >= whiteContrast) Color.BLACK else Color.WHITE
        }
    }
}
