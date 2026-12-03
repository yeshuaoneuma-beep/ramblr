// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.annotation.SuppressLint
import android.content.Context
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
import android.view.ViewGroup
import android.widget.FrameLayout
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
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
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
 * Registry of K2.5 default keyboard overflow tools (11 tools: AI Polish + 10 K2.4D tools)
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
            id = "ai_polish",
            labelRes = R.string.kb_overflow_tool_ai_polish,
            labelFallback = "AI Polish",
            iconName = ToolbarKey.AI_POLISH.name.lowercase(Locale.US),
            keyCode = KeyCode.AI_POLISH,
        ),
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
            isActiveProvider = {
                val sv = Settings.getValues()
                sv?.mIsFloatingKeyboard == true && !sv.mIsFullFloatKeyboard
            },
        ),
        OverflowToolItem(
            id = "full_float",
            labelRes = R.string.kb_overflow_tool_full_float,
            labelFallback = "Full float",
            iconName = KeyboardIconsSet.NAME_FULL_FLOAT,
            keyCode = KeyCode.UNSPECIFIED,
            isActiveProvider = { Settings.getValues()?.mIsFullFloatKeyboard == true },
            onInvoke = { KeyboardSwitcher.getInstance().toggleFullFloatMode() },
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
 * - Unified 4 cols x 2 rows (8 tools/page) across ALL modes (Docked, One-Handed, Compact Floating, Full Float)
 * - Native ViewPager2 horizontal paging with smooth fling velocity, snapping, and visible page indicator dots
 * - Proportional badge/icon/label sizing in compact width modes (One-Handed & Compact Floating)
 * - 350ms long-press drag-to-swap onto the right-side toolbar, immediately yielding to ViewPager2 on horizontal swipe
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

    private val viewPager: ViewPager2
    private val pageDotsRow: LinearLayout
    private val dragHandler = Handler(Looper.getMainLooper())
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var currentPageIndex = 0
    private var totalPages = 1
    private var activeDotColor = 0xFF2563EB.toInt()
    private var inactiveDotColor = 0x669CA3AF

    private data class RenderConfig(
        val iconsSet: KeyboardIconsSet,
        @ColorInt val textColor: Int,
        @ColorInt val iconColor: Int,
        @ColorInt val badgeColor: Int,
        @ColorInt val activeRingColor: Int,
        @ColorInt val wireframeOutlineColor: Int,
        val transparencyStyle: KeyboardTransparencyStyle,
        val effectiveGlassAlphaPercent: Int,
        val needsAdaptiveShadow: Boolean,
        val isHighContrast: Boolean,
        val compact: Boolean,
    )

    private var pagesData: List<List<OverflowToolItem>> = emptyList()
    private var renderConfig: RenderConfig? = null

    private inner class PageViewHolder(val pageGrid: LinearLayout) : RecyclerView.ViewHolder(pageGrid)

    private inner class PagesAdapter : RecyclerView.Adapter<PageViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
            val grid = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            return PageViewHolder(grid)
        }

        override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
            val pageTools = pagesData.getOrNull(position) ?: return
            val cfg = renderConfig ?: return
            bindPageGrid(holder.pageGrid, pageTools, cfg)
        }

        override fun getItemCount(): Int = pagesData.size
    }

    private val pagesAdapter = PagesAdapter()

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            currentPageIndex = position.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
            updatePageDotsColor()
        }
    }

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

        viewPager = ViewPager2(context).apply {
            id = R.id.kb_overflow_pager
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            offscreenPageLimit = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            adapter = pagesAdapter
            registerOnPageChangeCallback(pageChangeCallback)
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

        container.addView(viewPager)
        container.addView(pageDotsRow)
        addView(container)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        dragHandler.removeCallbacksAndMessages(null)
    }

    fun getPageCount(): Int = totalPages

    fun getCurrentPageIndex(): Int = currentPageIndex

    fun resolveColumnCount(): Int = UNIFIED_COLUMN_COUNT

    fun refreshTools() {
        val sv = Settings.getValues()
        val colors: Colors = sv?.mColors ?: KeyboardTheme.getColorsForCurrentTheme(context)
        val iconsSet = KeyboardIconsSet.instance
        iconsSet.loadIcons(context)

        val oneUiColors = colors as? OneUiKeyboardColors
        val isHighContrast = oneUiColors?.spec?.isHighContrast == true
        val transparencyStyle = colors.getTransparencyStyle()
        val effectiveGlassAlpha = oneUiColors?.effectiveSurfaceGlassAlphaPercent ?: 100
        val needsAdaptiveShadow = colors.needsAdaptiveContrastShadow()
        val compact = sv?.isCompactWidthMode() == true
        val surfaceColor = oneUiColors?.spec?.canvasBackground ?: colors.get(ColorType.MAIN_BACKGROUND)
        val textColor = resolveContrastSafeTextColor(
            preferred = colors.get(ColorType.SUGGESTED_WORD),
            surfaceColor = surfaceColor,
        )
        val badgeColor = colors.getToolbarIconBadgeColor() ?: colors.get(ColorType.TOOL_BAR_EXPAND_KEY_BACKGROUND)
        val iconSurface = if (transparencyStyle == KeyboardTransparencyStyle.FROSTED && effectiveGlassAlpha >= 45) {
            badgeColor
        } else {
            surfaceColor
        }
        val iconColor = resolveContrastSafeTextColor(
            preferred = colors.get(ColorType.TOOL_BAR_KEY),
            surfaceColor = iconSurface,
        )
        val accentColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
        val activeAccentColor = if (isHighContrast) {
            resolveContrastSafeTextColor(preferred = accentColor, surfaceColor = iconSurface)
        } else {
            accentColor
        }
        val wireframeOutlineColor = oneUiColors?.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL)
            ?: iconColor
        activeDotColor = activeAccentColor
        inactiveDotColor = ColorUtils.setAlphaComponent(textColor, 90)

        // Never double-paint MAIN_BACKGROUND over mMainKeyboardFrame; keep drawer container transparent.
        setBackgroundColor(Color.TRANSPARENT)

        val pages = KeyboardOverflowToolsRegistry.getAllTools().chunked(TOOLS_PER_PAGE)
        pagesData = pages
        renderConfig = RenderConfig(
            iconsSet = iconsSet,
            textColor = textColor,
            iconColor = iconColor,
            badgeColor = badgeColor,
            activeRingColor = activeAccentColor,
            wireframeOutlineColor = wireframeOutlineColor,
            transparencyStyle = transparencyStyle,
            effectiveGlassAlphaPercent = effectiveGlassAlpha,
            needsAdaptiveShadow = needsAdaptiveShadow,
            isHighContrast = isHighContrast,
            compact = compact,
        )
        totalPages = pages.size.coerceAtLeast(1)
        currentPageIndex = currentPageIndex.coerceIn(0, totalPages - 1)

        // Reset adapter state cleanly so updated sizing/active rings render immediately.
        pagesAdapter.notifyDataSetChanged()
        viewPager.setCurrentItem(currentPageIndex, false)
        rebuildPageDots()
    }

    private fun bindPageGrid(
        pageGrid: LinearLayout,
        pageTools: List<OverflowToolItem>,
        cfg: RenderConfig,
    ) {
        pageGrid.removeAllViews()
        val gridPad = dp(if (cfg.compact) 6 else 10)
        val gridBottomPad = dp(if (cfg.compact) 4 else 6)
        pageGrid.setPadding(gridPad, gridPad, gridPad, gridBottomPad)

        val rowGap = dp(if (cfg.compact) 4 else 6)
        var index = 0
        while (index < pageTools.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = rowGap
                }
            }
            for (col in 0 until UNIFIED_COLUMN_COUNT) {
                if (index < pageTools.size) {
                    val item = pageTools[index]
                    row.addView(buildToolCell(item = item, cfg = cfg))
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

    private fun buildToolCell(item: OverflowToolItem, cfg: RenderConfig): View {
        val toolEnabled = item.isEnabledProvider?.invoke(context) ?: true
        val active = toolEnabled && (item.isActiveProvider?.invoke(context) == true)

        val badgeSizeDp = if (cfg.compact) 35 else 42
        val iconSizeDp = if (cfg.compact) 18 else 22
        val labelSp = if (cfg.compact) 10.5f else 11.5f
        val cellPadH = dp(if (cfg.compact) 2 else 4)
        val cellPadV = dp(if (cfg.compact) 4 else 5)

        val density = resources.displayMetrics.density
        val cellPressedOverlay = if (cfg.transparencyStyle == KeyboardTransparencyStyle.FROSTED && cfg.effectiveGlassAlphaPercent >= 45) {
            pressedTint(cfg.badgeColor)
        } else {
            ColorUtils.setAlphaComponent(cfg.activeRingColor, 38)
        }

        val cell = LinearLayout(context).apply {
            tag = item.id
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isEnabled = toolEnabled
            isClickable = toolEnabled
            isFocusable = toolEnabled
            alpha = if (toolEnabled) 1.0f else DISABLED_ALPHA
            setPadding(cellPadH, cellPadV, cellPadH, cellPadV)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (toolEnabled) {
                background = buildRoundedOverlay(Color.TRANSPARENT, cellPressedOverlay, 12f)
            }
        }

        val badgeNormalFill: Int
        val badgePressedFill: Int
        val badgeStrokePx: Int
        val badgeStrokeColor: Int
        when (cfg.transparencyStyle) {
            KeyboardTransparencyStyle.OUTLINED -> {
                badgeNormalFill = Color.TRANSPARENT
                badgePressedFill = ColorUtils.setAlphaComponent(cfg.activeRingColor, 58)
                badgeStrokePx = ((if (active) 1.5f else 1.25f) * density).toInt().coerceAtLeast(1)
                badgeStrokeColor = if (active) cfg.activeRingColor else cfg.wireframeOutlineColor
            }
            KeyboardTransparencyStyle.MINIMAL -> {
                badgeNormalFill = Color.TRANSPARENT
                badgePressedFill = ColorUtils.setAlphaComponent(cfg.activeRingColor, 56)
                badgeStrokePx = if (active) (1.5f * density).toInt().coerceAtLeast(1) else 0
                badgeStrokeColor = if (active) cfg.activeRingColor else Color.TRANSPARENT
            }
            KeyboardTransparencyStyle.FROSTED -> {
                if (cfg.isHighContrast || cfg.effectiveGlassAlphaPercent >= 98) {
                    badgeNormalFill = cfg.badgeColor
                    badgePressedFill = pressedTint(cfg.badgeColor)
                    badgeStrokePx = if (active) (1.5f * density).toInt().coerceAtLeast(1) else if (cfg.isHighContrast) 1 else 0
                    badgeStrokeColor = if (active) cfg.activeRingColor else cfg.iconColor
                } else if (cfg.effectiveGlassAlphaPercent <= 0) {
                    badgeNormalFill = Color.TRANSPARENT
                    badgePressedFill = ColorUtils.setAlphaComponent(cfg.activeRingColor, 56)
                    badgeStrokePx = if (active) (1.5f * density).toInt().coerceAtLeast(1) else 0
                    badgeStrokeColor = if (active) cfg.activeRingColor else Color.TRANSPARENT
                } else {
                    val scaledAlpha = ((Color.alpha(cfg.badgeColor) * cfg.effectiveGlassAlphaPercent) / 100f)
                        .toInt().coerceIn(0, 255)
                    badgeNormalFill = ColorUtils.setAlphaComponent(cfg.badgeColor, scaledAlpha)
                    badgePressedFill = ColorUtils.setAlphaComponent(pressedTint(cfg.badgeColor), (scaledAlpha + 48).coerceAtMost(255))
                    val rimAlpha = ((cfg.effectiveGlassAlphaPercent / 25f).coerceIn(0f, 1f) * 140f).toInt()
                    badgeStrokePx = if (active) (1.5f * density).toInt().coerceAtLeast(1) else if (rimAlpha > 0) (1f * density).toInt().coerceAtLeast(1) else 0
                    badgeStrokeColor = if (active) cfg.activeRingColor else ColorUtils.setAlphaComponent(cfg.iconColor, rimAlpha)
                }
            }
        }

        val iconFrame = FrameLayout(context).apply {
            tag = "tool_badge_${item.id}"
            layoutParams = LinearLayout.LayoutParams(dp(badgeSizeDp), dp(badgeSizeDp)).apply {
                bottomMargin = dp(if (cfg.compact) 3 else 4)
            }
            background = buildCircleBadgeDrawable(
                normal = badgeNormalFill,
                pressed = badgePressedFill,
                strokeWidthPx = badgeStrokePx,
                strokeColor = badgeStrokeColor,
            )
        }

        val iconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LayoutParams(dp(iconSizeDp), dp(iconSizeDp), Gravity.CENTER)
            val drawable = cfg.iconsSet.getNewDrawable(item.iconName, context)
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                if (active) cfg.activeRingColor else cfg.iconColor,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(drawable)
        }
        iconFrame.addView(iconView)

        val labelText = runCatching { context.getString(item.labelRes) }
            .getOrElse { item.labelFallback }
        val resolvedLabelColor = if (active && !cfg.isHighContrast) cfg.activeRingColor else cfg.textColor
        val labelView = TextView(context).apply {
            text = labelText
            setTextColor(resolvedLabelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp)
            setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            if (cfg.needsAdaptiveShadow) {
                val isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(resolvedLabelColor, 0xFF)) >= 0.45
                setShadowLayer(2.5f * density, 0f, 0.8f * density, if (isLight) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
            }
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
                    if (!dragStarted) {
                        val dx = abs(event.rawX - downRawX)
                        val dy = abs(event.rawY - downRawY)
                        if (dx > touchSlopPx * 0.6f || hypot(dx.toDouble(), dy.toDouble()) > touchSlopPx * 0.75f) {
                            dragRunnable?.let { dragHandler.removeCallbacks(it) }
                            dragRunnable = null
                        }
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
        private const val UNIFIED_COLUMN_COUNT = 4
        private const val TOOLS_PER_PAGE = 8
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
