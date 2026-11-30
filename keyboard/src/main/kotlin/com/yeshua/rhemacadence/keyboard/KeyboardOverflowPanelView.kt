// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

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
 * Registry of K2.4 trimmed default keyboard overflow tools (9 tools)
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
 * Responsive One UI overflow tools drawer hosted inside `KeyboardWrapperView`:
 * - 4 cols x 2 rows (8 tools/page) in standard portrait & landscape with smooth horizontal paging + dots
 * - 3 cols x 3 rows (9 tools/page) in narrow One-Handed / Floating mode
 * - Calm dark matte circular icon badges (never loud solid blue fill on active tiles)
 * - 350ms long-press drag-to-swap onto the right-side toolbar
 */
@SuppressLint("ClickableViewAccessibility")
class KeyboardOverflowPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    fun interface DrawerDragHandler {
        fun onDrawerToolDragStart(key: ToolbarKey, item: OverflowToolItem, sourceView: View, rawX: Float, rawY: Float)
    }

    var onToolSelected: ((OverflowToolItem) -> Unit)? = null
    var onDismissRequested: (() -> Unit)? = null
    var toolbarDragHandler: DrawerDragHandler? = null

    private val pagerScrollView: HorizontalScrollView
    private val pagesRow: LinearLayout
    private val pageDotsRow: LinearLayout
    private val dragHandler = Handler(Looper.getMainLooper())
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var currentPageIndex = 0
    private var totalPages = 1
    private var lastLayoutWidth = 0
    private var activeDotColor = 0xFF2563EB.toInt()
    private var inactiveDotColor = 0x669CA3AF

    init {
        isClickable = true
        isFocusable = true

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }

        pagesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.MATCH_PARENT,
            )
        }

        pagerScrollView = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            addView(pagesRow)
            setOnTouchListener { _, event ->
                if (totalPages <= 1) return@setOnTouchListener false
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    val pageWidth = width.takeIf { it > 0 } ?: return@setOnTouchListener false
                    val targetPage = (scrollX.toFloat() / pageWidth).roundToInt().coerceIn(0, totalPages - 1)
                    post { snapToPage(targetPage, smooth = true) }
                }
                false
            }
        }

        pageDotsRow = LinearLayout(context).apply {
            id = R.id.kb_overflow_page_dots
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(8))
            visibility = GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        container.addView(pagerScrollView)
        container.addView(pageDotsRow)
        addView(container)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        dragHandler.removeCallbacksAndMessages(null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != lastLayoutWidth) {
            lastLayoutWidth = w
            resizePageContainers(w)
            snapToPage(currentPageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0)), smooth = false)
        }
    }

    private fun resizePageContainers(pageWidth: Int) {
        for (i in 0 until pagesRow.childCount) {
            val page = pagesRow.getChildAt(i)
            val lp = page.layoutParams as? LinearLayout.LayoutParams ?: continue
            if (lp.width != pageWidth) {
                lp.width = pageWidth
                page.layoutParams = lp
            }
        }
    }

    fun getPageCount(): Int = totalPages

    fun refreshTools() {
        val colors: Colors = Settings.getValues()?.mColors ?: KeyboardTheme.getColorsForCurrentTheme(context)
        val iconsSet = KeyboardIconsSet.instance
        iconsSet.loadIcons(context)

        val isHighContrast = (colors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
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
        val activeAccentColor = if (isHighContrast) {
            resolveContrastSafeTextColor(preferred = accentColor, surfaceColor = badgeColor)
        } else {
            accentColor
        }
        activeDotColor = activeAccentColor
        inactiveDotColor = ColorUtils.setAlphaComponent(textColor, 90)

        colors.setBackground(this, ColorType.MAIN_BACKGROUND)

        val columnCount = resolveColumnCount()
        val toolsPerPage = if (columnCount == NARROW_COLUMN_COUNT) NARROW_TOOLS_PER_PAGE else WIDE_TOOLS_PER_PAGE
        val pageWidth = resolvePageWidth()
        val pages = KeyboardOverflowToolsRegistry.getAllTools().chunked(toolsPerPage)
        totalPages = pages.size.coerceAtLeast(1)
        currentPageIndex = currentPageIndex.coerceIn(0, totalPages - 1)

        pagesRow.removeAllViews()
        pages.forEach { pageTools ->
            val pageGrid = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(pageWidth, LinearLayout.LayoutParams.MATCH_PARENT)
            }
            var index = 0
            while (index < pageTools.size) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = dp(6)
                    }
                }
                for (col in 0 until columnCount) {
                    if (index < pageTools.size) {
                        val item = pageTools[index]
                        row.addView(
                            buildToolCell(
                                item = item,
                                iconsSet = iconsSet,
                                textColor = textColor,
                                iconColor = iconColor,
                                badgeColor = badgeColor,
                                activeRingColor = activeAccentColor,
                                isHighContrast = isHighContrast,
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
                pageGrid.addView(row)
            }
            pagesRow.addView(pageGrid)
        }

        rebuildPageDots()
        post { snapToPage(currentPageIndex, smooth = false) }
    }

    private fun resolvePageWidth(): Int {
        if (width > 0) return width
        if (lastLayoutWidth > 0) return lastLayoutWidth
        val sv = Settings.getValues()
        if (sv != null) {
            return runCatching { ResourceUtils.getKeyboardWidth(context, sv) }
                .getOrElse { resources.displayMetrics.widthPixels }
                .coerceAtLeast(1)
        }
        return resources.displayMetrics.widthPixels.coerceAtLeast(1)
    }

    private fun rebuildPageDots() {
        pageDotsRow.removeAllViews()
        if (totalPages <= 1) {
            pageDotsRow.isVisible = false
            return
        }
        pageDotsRow.isVisible = true
        val dotSize = dp(6)
        val dotGap = dp(6)
        for (i in 0 until totalPages) {
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    if (i > 0) marginStart = dotGap
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (i == currentPageIndex) activeDotColor else inactiveDotColor)
                }
            }
            pageDotsRow.addView(dot)
        }
    }

    private fun updatePageDotsColor() {
        for (i in 0 until pageDotsRow.childCount) {
            val bg = pageDotsRow.getChildAt(i).background as? GradientDrawable ?: continue
            bg.setColor(if (i == currentPageIndex) activeDotColor else inactiveDotColor)
        }
    }

    private fun snapToPage(pageIndex: Int, smooth: Boolean) {
        currentPageIndex = pageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        updatePageDotsColor()
        val pageWidth = pagerScrollView.width.takeIf { it > 0 } ?: resolvePageWidth()
        val targetX = currentPageIndex * pageWidth
        if (smooth) {
            pagerScrollView.smoothScrollTo(targetX, 0)
        } else {
            pagerScrollView.scrollTo(targetX, 0)
        }
    }

    fun resolveColumnCount(): Int {
        val sv = Settings.getValues()
        if (sv?.mIsFloatingKeyboard == true || sv?.mOneHandedModeEnabled == true) {
            return NARROW_COLUMN_COUNT
        }
        return WIDE_COLUMN_COUNT
    }

    private fun buildToolCell(
        item: OverflowToolItem,
        iconsSet: KeyboardIconsSet,
        @ColorInt textColor: Int,
        @ColorInt iconColor: Int,
        @ColorInt badgeColor: Int,
        @ColorInt activeRingColor: Int,
        isHighContrast: Boolean,
    ): View {
        val toolEnabled = item.isEnabledProvider?.invoke(context) ?: true
        val active = toolEnabled && (item.isActiveProvider?.invoke(context) == true)

        val cell = LinearLayout(context).apply {
            tag = item.id
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isEnabled = toolEnabled
            isClickable = toolEnabled
            isFocusable = toolEnabled
            alpha = if (toolEnabled) 1.0f else DISABLED_ALPHA
            setPadding(dp(4), dp(5), dp(4), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (toolEnabled) {
                background = buildRoundedOverlay(Color.TRANSPARENT, pressedTint(badgeColor), 12f)
            }
        }

        // Calm dark matte circular icon badge for ALL tiles; active state uses crisp 1.5dp ring + accent tint.
        val iconFrame = FrameLayout(context).apply {
            tag = "tool_badge_${item.id}"
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                bottomMargin = dp(4)
            }
            val strokePx = if (active) (1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1) else if (isHighContrast) 1 else 0
            val strokeColor = if (active) activeRingColor else iconColor
            background = buildCircleBadgeDrawable(
                normal = badgeColor,
                pressed = pressedTint(badgeColor),
                strokeWidthPx = strokePx,
                strokeColor = strokeColor,
            )
        }

        val iconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LayoutParams(dp(22), dp(22), Gravity.CENTER)
            val drawable = iconsSet.getNewDrawable(item.iconName, context)
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                if (active) activeRingColor else iconColor,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(drawable)
        }
        iconFrame.addView(iconView)

        val labelText = runCatching { context.getString(item.labelRes) }
            .getOrElse { item.labelFallback }
        val labelView = TextView(context).apply {
            text = labelText
            setTextColor(if (active && !isHighContrast) activeRingColor else textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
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
            val toolbarKey = ToolbarDragSwapHelper.toolbarKeyForToolId(item.id)
            if (toolbarKey != null) {
                attachDrawerTileDragSupport(cell, toolbarKey, item)
            }
        }
        return cell
    }

    private fun attachDrawerTileDragSupport(
        cell: View,
        toolbarKey: ToolbarKey,
        item: OverflowToolItem,
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var dragStarted = false
        var dragRunnable: Runnable? = null

        cell.setOnTouchListener { v, event ->
            val handler = toolbarDragHandler ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragStarted = false
                    val pending = Runnable {
                        dragStarted = true
                        v.isPressed = false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        runCatching {
                            AudioAndHapticFeedbackManager.getInstance()
                                .performHapticFeedback(v, HapticEvent.KEY_LONG_PRESS)
                        }
                        handler.onDrawerToolDragStart(toolbarKey, item, v, downRawX, downRawY)
                    }
                    dragRunnable = pending
                    dragHandler.postDelayed(pending, DRAG_HOLD_TIMEOUT_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragStarted &&
                        hypot((event.rawX - downRawX).toDouble(), (event.rawY - downRawY).toDouble()) > touchSlopPx
                    ) {
                        dragRunnable?.let { dragHandler.removeCallbacks(it) }
                        dragRunnable = null
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragRunnable?.let { dragHandler.removeCallbacks(it) }
                    dragRunnable = null
                    if (dragStarted) {
                        dragStarted = false
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun buildCircleBadgeDrawable(
        @ColorInt normal: Int,
        @ColorInt pressed: Int,
        strokeWidthPx: Int = 0,
        @ColorInt strokeColor: Int = Color.TRANSPARENT,
    ): StateListDrawable {
        val normalShape = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(normal)
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }
        val pressedShape = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(pressed)
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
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
        private const val NARROW_TOOLS_PER_PAGE = 9
        private const val WIDE_TOOLS_PER_PAGE = 8
        private const val DISABLED_ALPHA = 0.35f
        private const val DRAG_HOLD_TIMEOUT_MS = 350L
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
