// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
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
import helium314.keyboard.latin.utils.ToolbarKey
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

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
)

/**
 * Registry of default K2.2 keyboard overflow tools plus an extension seam for Phase K4 tools.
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
            isActiveProvider = { Settings.getValues()?.mIsSplitKeyboardEnabled == true },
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
            id = "dpad",
            labelRes = R.string.kb_overflow_tool_dpad,
            labelFallback = "Text editing",
            iconName = ToolbarKey.DPAD.name.lowercase(Locale.US),
            keyCode = KeyCode.DPAD,
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingKeyboardId(KeyboardElement.DPAD) },
        ),
        OverflowToolItem(
            id = "numpad",
            labelRes = R.string.kb_overflow_tool_numpad,
            labelFallback = "Number pad",
            iconName = ToolbarKey.NUMPAD.name.lowercase(Locale.US),
            keyCode = KeyCode.NUMPAD,
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingKeyboardId(KeyboardElement.NUMPAD) },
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
            id = "incognito",
            labelRes = R.string.kb_overflow_tool_incognito,
            labelFallback = "Incognito",
            iconName = ToolbarKey.INCOGNITO.name.lowercase(Locale.US),
            keyCode = KeyCode.TOGGLE_INCOGNITO_MODE,
            isActiveProvider = { Settings.getValues()?.mIncognitoModeEnabled == true },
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
 * 4-column One UI overflow tool drawer overlay hosted inside KeyboardWrapperView.
 */
class KeyboardOverflowPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onToolSelected: ((OverflowToolItem) -> Unit)? = null
    var onDismissRequested: (() -> Unit)? = null

    private val rootColumn: LinearLayout
    private val titleView: TextView
    private val closeButton: ImageButton
    private val gridContainer: LinearLayout

    init {
        isClickable = true
        isFocusable = true

        rootColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(6)
            }
        }

        titleView = TextView(context).apply {
            text = context.getString(R.string.kb_overflow_tools_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        }

        closeButton = ImageButton(context, null, 0).apply {
            contentDescription = context.getString(R.string.kb_overflow_close)
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                onDismissRequested?.invoke()
            }
        }

        headerRow.addView(titleView)
        headerRow.addView(closeButton)
        rootColumn.addView(headerRow)

        gridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            addView(gridContainer)
        }
        rootColumn.addView(scrollView)
        addView(rootColumn)
    }

    fun refreshTools() {
        val colors: Colors = Settings.getValues()?.mColors ?: KeyboardTheme.getColorsForCurrentTheme(context)
        val iconsSet = KeyboardIconsSet.instance
        iconsSet.loadIcons(context)

        val surfaceColor = colors.get(ColorType.MAIN_BACKGROUND)
        val textColor = colors.get(ColorType.KEY_TEXT)
        val iconColor = colors.get(ColorType.TOOL_BAR_KEY)
        val badgeColor = colors.getToolbarIconBadgeColor() ?: colors.get(ColorType.TOOL_BAR_EXPAND_KEY_BACKGROUND)
        val accentColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
        val activeIconColor = colors.get(ColorType.ACTION_KEY_ICON)

        setBackgroundColor(surfaceColor)
        titleView.setTextColor(textColor)

        closeButton.background = buildCircleBadgeDrawable(badgeColor, pressedTint(badgeColor))
        val closeDrawable = iconsSet.getNewDrawable(ToolbarKey.CLOSE_HISTORY.name.lowercase(Locale.US), context)
        closeDrawable?.let {
            colors.setColor(it, ColorType.TOOL_BAR_KEY)
            closeButton.setImageDrawable(it)
        }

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
            for (col in 0 until COLUMN_COUNT) {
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

    private fun buildToolCell(
        item: OverflowToolItem,
        iconsSet: KeyboardIconsSet,
        @ColorInt textColor: Int,
        @ColorInt iconColor: Int,
        @ColorInt badgeColor: Int,
        @ColorInt accentColor: Int,
        @ColorInt activeIconColor: Int,
    ): View {
        val active = item.isActiveProvider?.invoke(context) == true
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            background = buildRoundedOverlay(Color.TRANSPARENT, pressedTint(badgeColor), 12f)
        }

        val badgeBg = if (active) accentColor else badgeColor
        val iconFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                bottomMargin = dp(4)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        cell.contentDescription = labelText
        cell.addView(iconFrame)
        cell.addView(labelView)
        cell.setOnClickListener {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            onToolSelected?.invoke(item)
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
        private const val COLUMN_COUNT = 4
    }
}
