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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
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
import helium314.keyboard.latin.utils.MAX_MINIMAL_TOOLBAR_ICONS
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
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingAiPolishPanel() },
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
        OverflowToolItem(
            id = "bubble",
            labelRes = R.string.kb_overflow_tool_bubble,
            labelFallback = "Bubble",
            iconName = ToolbarKey.BUBBLE.name.lowercase(Locale.US),
            keyCode = KeyCode.TOGGLE_BUBBLE_PARK,
            isActiveProvider = { RhemaKeyboardBridgeRegistry.get().isFloatingBubbleParked() },
        ),
    )

    fun getAllTools(): List<OverflowToolItem> = getDefaultTools() + extensionTools

    fun getMinimalDrawerExtraTools(): List<OverflowToolItem> = listOf(
        OverflowToolItem(
            id = "translate",
            labelRes = R.string.kb_overflow_tool_translate,
            labelFallback = "Translate",
            iconName = ToolbarKey.TRANSLATE.name.lowercase(Locale.US),
            keyCode = KeyCode.KEYBOARD_TRANSLATE,
        ),
        OverflowToolItem(
            id = "modes",
            labelRes = R.string.kb_overflow_tool_modes,
            labelFallback = "Modes",
            iconName = ToolbarKey.MODES.name.lowercase(Locale.US),
            keyCode = KeyCode.KEYBOARD_MODES,
        ),
        OverflowToolItem(
            id = "layouts",
            labelRes = R.string.kb_overflow_tool_layouts,
            labelFallback = "Layouts",
            iconName = ToolbarKey.LAYOUTS.name.lowercase(Locale.US),
            keyCode = KeyCode.KEYBOARD_LAYOUTS,
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingLayoutsPanel() },
        ),
        OverflowToolItem(
            id = "themes",
            labelRes = R.string.kb_overflow_tool_themes,
            labelFallback = "Themes",
            iconName = ToolbarKey.THEMES.name.lowercase(Locale.US),
            keyCode = KeyCode.KEYBOARD_THEMES,
        ),
        OverflowToolItem(
            id = "languages",
            labelRes = R.string.kb_overflow_tool_languages,
            labelFallback = "Languages",
            iconName = ToolbarKey.LANGUAGES.name.lowercase(Locale.US),
            keyCode = KeyCode.KEYBOARD_LANGUAGES,
        ),
        OverflowToolItem(
            id = "incognito",
            labelRes = R.string.kb_overflow_tool_incognito,
            labelFallback = "Incognito",
            iconName = ToolbarKey.INCOGNITO.name.lowercase(Locale.US),
            keyCode = KeyCode.TOGGLE_INCOGNITO_MODE,
            isActiveProvider = { Settings.getValues()?.mIncognitoModeEnabled == true },
        ),
    )

    fun getMinimalAllTools(): List<OverflowToolItem> {
        val byId = LinkedHashMap<String, OverflowToolItem>()
        val preferredOrder = listOf(
            "themes", "modes", "layouts", "keyboard_size",
            "settings", "incognito", "languages", "translate",
            "ai_polish", "dpad", "undo", "redo",
            "autocorrect", "bubble", "one_handed", "split",
            "floating", "full_float",
        )
        val pool = (getMinimalDrawerExtraTools() + getAllTools()).associateBy { it.id }
        for (id in preferredOrder) {
            pool[id]?.let { byId[id] = it }
        }
        for ((id, item) in pool) {
            if (id !in byId) byId[id] = item
        }
        return byId.values.toList()
    }

    fun getToolbarOriginTools(): List<OverflowToolItem> = listOf(
        OverflowToolItem(
            id = "emoji",
            labelRes = R.string.kb_overflow_tool_emoji,
            labelFallback = "Emoji",
            iconName = ToolbarKey.EMOJI.name.lowercase(Locale.US),
            keyCode = KeyCode.EMOJI,
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingEmojiPalettes() },
        ),
        OverflowToolItem(
            id = "clipboard",
            labelRes = R.string.kb_overflow_tool_clipboard,
            labelFallback = "Clipboard",
            iconName = ToolbarKey.CLIPBOARD.name.lowercase(Locale.US),
            keyCode = KeyCode.CLIPBOARD,
            isActiveProvider = { KeyboardSwitcher.getInstance().isShowingClipboardHistory() },
        ),
        OverflowToolItem(
            id = "voice",
            labelRes = R.string.kb_overflow_tool_voice,
            labelFallback = "Voice",
            iconName = ToolbarKey.VOICE.name.lowercase(Locale.US),
            keyCode = KeyCode.VOICE_INPUT,
        ),
    )

    fun getAllKnownTools(): List<OverflowToolItem> = getMinimalAllTools() + getToolbarOriginTools()
}

/**
 * Responsive One UI overflow tools drawer hosted inside `KeyboardWrapperView`:
 * - Unified 4 cols x 2 rows (8 tools/page) across ALL modes (Docked, One-Handed, Compact Floating, Full Float)
 * - Native ViewPager2 horizontal paging with smooth fling velocity, snapping, and visible page indicator dots
 * - Trailing '+' tile opening inline Edit Tools mode (remove, add back from Available buttons, reorder, Reset, Done)
 * - Proportional badge/icon/label sizing in compact width modes (One-Handed & Compact Floating)
 * - 350ms long-press drag-to-swap onto the right-side toolbar or drag-to-reorder inside Edit Tools mode
 */
@SuppressLint("ClickableViewAccessibility")
class KeyboardOverflowPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    fun interface DrawerDragHandler {
        fun onDrawerToolDragStart(key: ToolbarKey?, item: OverflowToolItem, sourceView: View, rawX: Float, rawY: Float)
    }

    var onToolSelected: ((OverflowToolItem) -> Unit)? = null
    var onDismissRequested: (() -> Unit)? = null
    var toolbarDragHandler: DrawerDragHandler? = null

    var isToolsEditMode: Boolean = false
        private set

    var isMinimalReorderMode: Boolean = false
        private set

    private val normalContainer: LinearLayout
    private val headerHintView: TextView
    private val viewPager: ViewPager2
    private val pageDotsRow: LinearLayout
    private val editContainer: LinearLayout
    private val minimalContainer: LinearLayout
    private val reorderContainer: FrameLayout
    private val reorderContentColumn: LinearLayout
    private val reorderDragOverlay: FrameLayout
    private val dragHandler = Handler(Looper.getMainLooper())
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // Working draft for Minimal full-panel "Customise your toolbar" 6-tile drag-and-drop editor
    private var reorderDraftPinned: MutableList<ToolbarKey> = ArrayList()
    private var reorderDraftDrawer: MutableList<OverflowToolItem> = ArrayList()
    private var reorderPinnedRowRef: LinearLayout? = null
    private var reorderDrawerScrollRef: ScrollView? = null
    private val reorderTopTileViews: MutableList<View> = ArrayList()
    private val reorderDrawerTileViews: MutableList<Pair<Int, View>> = ArrayList()
    private var activeReorderGhost: View? = null
    private var activeReorderDragFromTop: Boolean = false
    private var activeReorderDragIndex: Int = -1
    private var activeReorderDragKey: ToolbarKey? = null
    private var activeReorderDragItem: OverflowToolItem? = null
    private var activeReorderSourceView: View? = null
    private var isReorderDragging: Boolean = false

    private var currentPageIndex = 0
    private var totalPages = 1
    private var activeDotColor = 0xFF2563EB.toInt()
    private var inactiveDotColor = 0x669CA3AF

    private var editActiveCellViews: MutableList<View> = ArrayList()
    private val normalModeCellsByPage: MutableMap<Int, List<Pair<Int, View>>> = HashMap()
    private val normalModeAddTileByPage: MutableMap<Int, View> = HashMap()
    private var editActiveTools: List<OverflowToolItem> = emptyList()
    private var highlightedReorderIndex: Int = -1
    private var highlightedReorderView: View? = null
    private var pendingEdgePageDirection: Int = 0
    private var edgePageRunnable: Runnable? = null

    private sealed interface DrawerTile {
        data class Tool(val item: OverflowToolItem) : DrawerTile
        data object AddTile : DrawerTile
    }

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

    private var pagesData: List<List<DrawerTile>> = emptyList()
    private var renderConfig: RenderConfig? = null

    private inner class PageViewHolder(val pageGrid: LinearLayout) : RecyclerView.ViewHolder(pageGrid)

    private inner class PagesAdapter : RecyclerView.Adapter<PageViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
            val grid = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.TOP
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            return PageViewHolder(grid)
        }

        override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
            val pageTiles = pagesData.getOrNull(position) ?: return
            val cfg = renderConfig ?: return
            bindPageGrid(holder.pageGrid, pageTiles, cfg, position)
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

        normalContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }

        headerHintView = TextView(context).apply {
            id = R.id.kb_overflow_header_hint
            text = runCatching { context.getString(R.string.kb_overflow_drag_hint_header) }
                .getOrElse { "Tools \u2022 Hold & drag to pin" }
            setBackgroundColor(Color.TRANSPARENT)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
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

        normalContainer.addView(headerHintView)
        normalContainer.addView(viewPager)
        normalContainer.addView(pageDotsRow)

        editContainer = LinearLayout(context).apply {
            id = R.id.kb_overflow_edit_container
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            visibility = GONE
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }

        minimalContainer = LinearLayout(context).apply {
            id = R.id.kb_overflow_minimal_container
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            visibility = GONE
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }

        reorderContainer = FrameLayout(context).apply {
            id = R.id.kb_overflow_reorder_container
            setBackgroundColor(Color.TRANSPARENT)
            visibility = GONE
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }
        reorderContentColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }
        reorderDragOverlay = FrameLayout(context).apply {
            isClickable = false
            isFocusable = false
            clipChildren = false
            clipToPadding = false
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        }
        reorderContainer.addView(reorderContentColumn)
        reorderContainer.addView(reorderDragOverlay)

        addView(normalContainer)
        addView(editContainer)
        addView(minimalContainer)
        addView(reorderContainer)
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        if (visibility != VISIBLE) {
            resetEditModeOnHide()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility != VISIBLE) {
            resetEditModeOnHide()
        }
    }

    private fun resetEditModeOnHide() {
        cancelDragEdgePaging()
        cancelMinimalReorderDrag()
        dragHandler.removeCallbacksAndMessages(null)
        clearReorderDropHighlight()
        reorderContainer.animate().cancel()
        if (isMinimalReorderMode) {
            isMinimalReorderMode = false
            reorderContainer.visibility = GONE
            reorderContainer.alpha = 1f
            reorderContainer.translationY = 0f
        }
        if (isToolsEditMode) {
            isToolsEditMode = false
            editContainer.visibility = GONE
            normalContainer.visibility = if (Settings.getValues()?.mMinimalHairlineDrawer == true) GONE else VISIBLE
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelDragEdgePaging()
        cancelMinimalReorderDrag()
        dragHandler.removeCallbacksAndMessages(null)
        reorderContainer.animate().cancel()
        isToolsEditMode = false
        isMinimalReorderMode = false
        clearReorderDropHighlight()
        normalModeCellsByPage.clear()
        normalModeAddTileByPage.clear()
    }

    fun getPageCount(): Int = totalPages

    fun getCurrentPageIndex(): Int = currentPageIndex

    internal fun setCurrentPageForTest(pageIndex: Int) {
        val target = pageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        currentPageIndex = target
        viewPager.setCurrentItem(target, false)
        updatePageDotsColor()
    }

    internal fun getNormalModeCellsForPageForTest(pageIndex: Int): List<Pair<Int, View>> =
        normalModeCellsByPage[pageIndex].orEmpty()

    fun resolveColumnCount(): Int = UNIFIED_COLUMN_COUNT

    fun enterEditMode() {
        if (!isToolsEditMode) {
            cancelDragEdgePaging()
            clearReorderDropHighlight()
            isToolsEditMode = true
            refreshTools()
        }
    }

    fun exitEditMode(refresh: Boolean = true) {
        cancelDragEdgePaging()
        clearReorderDropHighlight()
        if (isToolsEditMode) {
            isToolsEditMode = false
            if (refresh) {
                refreshTools()
            } else {
                editContainer.visibility = GONE
                normalContainer.visibility = VISIBLE
            }
        }
    }

    fun indexOfActiveTool(toolId: String): Int {
        val idx = editActiveTools.indexOfFirst { it.id == toolId }
        if (idx >= 0) return idx
        return OverflowToolsLayoutStore.getActiveTools(context).indexOfFirst { it.id == toolId }
    }

    private fun activeDropCandidates(): List<Pair<Int, View>> =
        if (isToolsEditMode) {
            editActiveCellViews.mapIndexed { idx, view -> idx to view }
        } else {
            normalModeCellsByPage[currentPageIndex].orEmpty()
        }

    fun resolveReorderDropIndex(rawX: Float, rawY: Float): Int =
        resolveDropIndexInternal(rawX, rawY, appendIndexForAddTile = (editActiveTools.size - 1).coerceAtLeast(0))

    fun resolveInsertDropIndex(rawX: Float, rawY: Float): Int =
        resolveDropIndexInternal(rawX, rawY, appendIndexForAddTile = editActiveTools.size)

    private fun resolveDropIndexInternal(
        rawX: Float,
        rawY: Float,
        appendIndexForAddTile: Int,
    ): Int {
        val candidates = activeDropCandidates()
        val addTile = if (!isToolsEditMode) normalModeAddTileByPage[currentPageIndex] else null
        if (candidates.isEmpty() && addTile == null) return -1

        val loc = IntArray(2)
        var bestIndex = -1
        var bestDist = Float.MAX_VALUE

        for ((globalIdx, cell) in candidates) {
            if (cell.width <= 0 || cell.height <= 0) continue
            cell.getLocationOnScreen(loc)
            val left = loc[0].toFloat()
            val top = loc[1].toFloat()
            val right = left + cell.width
            val bottom = top + cell.height
            if (rawX in left..right && rawY in top..bottom) {
                return globalIdx
            }
            val cx = (left + right) * 0.5f
            val cy = (top + bottom) * 0.5f
            val dist = hypot((rawX - cx).toDouble(), (rawY - cy).toDouble()).toFloat()
            if (dist < bestDist) {
                bestDist = dist
                bestIndex = globalIdx
            }
        }

        if (addTile != null && addTile.width > 0 && addTile.height > 0) {
            addTile.getLocationOnScreen(loc)
            val left = loc[0].toFloat()
            val top = loc[1].toFloat()
            val right = left + addTile.width
            val bottom = top + addTile.height
            if (rawX in left..right && rawY in top..bottom) {
                return appendIndexForAddTile
            }
            val cx = (left + right) * 0.5f
            val cy = (top + bottom) * 0.5f
            val dist = hypot((rawX - cx).toDouble(), (rawY - cy).toDouble()).toFloat()
            if (dist < bestDist) {
                bestIndex = appendIndexForAddTile
            }
        }
        return bestIndex
    }

    fun highlightReorderDropSlot(rawX: Float, rawY: Float): Int {
        val targetIndex = resolveReorderDropIndex(rawX, rawY)
        val cell = activeDropCandidates().firstOrNull { it.first == targetIndex }?.second
            ?: if (!isToolsEditMode && targetIndex == (editActiveTools.size - 1).coerceAtLeast(0)) {
                normalModeAddTileByPage[currentPageIndex]
            } else {
                null
            }
        if (targetIndex == highlightedReorderIndex && cell === highlightedReorderView) return targetIndex
        clearReorderDropHighlight()
        highlightedReorderIndex = targetIndex
        highlightedReorderView = cell
        val cfg = renderConfig ?: return targetIndex
        if (cell != null) {
            val density = resources.displayMetrics.density
            cell.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(ColorUtils.setAlphaComponent(cfg.activeRingColor, 42))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), cfg.activeRingColor)
            }
        }
        return targetIndex
    }

    fun clearReorderDropHighlight() {
        val prevView = highlightedReorderView
        highlightedReorderIndex = -1
        highlightedReorderView = null
        if (prevView != null) {
            val cfg = renderConfig
            if (cfg != null) {
                val cellPressedOverlay = if (cfg.transparencyStyle == KeyboardTransparencyStyle.FROSTED && cfg.effectiveGlassAlphaPercent >= 45) {
                    pressedTint(cfg.badgeColor)
                } else {
                    ColorUtils.setAlphaComponent(cfg.activeRingColor, 38)
                }
                prevView.background = buildRoundedOverlay(Color.TRANSPARENT, cellPressedOverlay, 12f)
            } else {
                prevView.background = null
            }
        }
    }

    fun handleDragEdgePaging(rawX: Float, rawY: Float) {
        if (isToolsEditMode || totalPages <= 1 || visibility != VISIBLE) {
            cancelDragEdgePaging()
            return
        }
        if (viewPager.width <= 0 || viewPager.height <= 0) {
            cancelDragEdgePaging()
            return
        }
        val loc = IntArray(2)
        viewPager.getLocationOnScreen(loc)
        val left = loc[0].toFloat()
        val top = loc[1].toFloat()
        val right = left + viewPager.width
        val bottom = top + viewPager.height
        if (rawY < top || rawY > bottom) {
            cancelDragEdgePaging()
            return
        }
        val edgeWidthPx = dp(EDGE_PAGING_ZONE_DP).toFloat()
        val direction = when {
            rawX in left..(left + edgeWidthPx) && currentPageIndex > 0 -> -1
            rawX in (right - edgeWidthPx)..right && currentPageIndex < totalPages - 1 -> 1
            else -> 0
        }
        if (direction == 0) {
            cancelDragEdgePaging()
            return
        }
        if (direction == pendingEdgePageDirection && edgePageRunnable != null) {
            return
        }
        cancelDragEdgePaging()
        pendingEdgePageDirection = direction
        val runnable = Runnable {
            edgePageRunnable = null
            pendingEdgePageDirection = 0
            if (isToolsEditMode || visibility != VISIBLE) return@Runnable
            val targetPage = (currentPageIndex + direction).coerceIn(0, (totalPages - 1).coerceAtLeast(0))
            if (targetPage != currentPageIndex) {
                clearReorderDropHighlight()
                currentPageIndex = targetPage
                viewPager.setCurrentItem(targetPage, true)
                updatePageDotsColor()
            }
        }
        edgePageRunnable = runnable
        dragHandler.postDelayed(runnable, EDGE_PAGING_DELAY_MS)
    }

    fun cancelDragEdgePaging() {
        edgePageRunnable?.let { dragHandler.removeCallbacks(it) }
        edgePageRunnable = null
        pendingEdgePageDirection = 0
    }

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

        val cfg = RenderConfig(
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
        renderConfig = cfg

        val headerColor = if (cfg.isHighContrast) cfg.textColor else ColorUtils.setAlphaComponent(cfg.textColor, 178)
        headerHintView.apply {
            text = runCatching { context.getString(R.string.kb_overflow_drag_hint_header) }
                .getOrElse { "Tools \u2022 Hold & drag to pin" }
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(headerColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 10f else 11f)
            setPadding(dp(if (cfg.compact) 10 else 14), dp(if (cfg.compact) 4 else 6), dp(if (cfg.compact) 10 else 14), dp(2))
            applyAdaptiveShadow(this, headerColor, cfg)
        }

        val useMinimalDrawer = sv?.mMinimalHairlineDrawer == true
        if (useMinimalDrawer) {
            normalContainer.visibility = GONE
            editContainer.visibility = GONE
            if (isMinimalReorderMode) {
                minimalContainer.visibility = GONE
                reorderContainer.visibility = VISIBLE
                renderMinimalReorderView(cfg)
            } else {
                reorderContainer.visibility = GONE
                minimalContainer.visibility = VISIBLE
                renderMinimalHairlineDrawer(cfg)
            }
            return
        }

        minimalContainer.visibility = GONE
        reorderContainer.visibility = GONE
        isMinimalReorderMode = false

        val resolved = OverflowToolsLayoutStore.resolve(context)
        editActiveTools = resolved.activeTools

        val normalTiles: List<DrawerTile> = resolved.activeTools.map { DrawerTile.Tool(it) } + DrawerTile.AddTile
        val pages = normalTiles.chunked(TOOLS_PER_PAGE)
        pagesData = pages
        totalPages = pages.size.coerceAtLeast(1)
        currentPageIndex = currentPageIndex.coerceIn(0, totalPages - 1)

        if (isToolsEditMode) {
            normalContainer.visibility = GONE
            editContainer.visibility = VISIBLE
            renderEditModeView(resolved, cfg)
        } else {
            editContainer.visibility = GONE
            normalContainer.visibility = VISIBLE
            clearReorderDropHighlight()
            normalModeCellsByPage.clear()
            normalModeAddTileByPage.clear()
            pagesAdapter.notifyDataSetChanged()
            viewPager.setCurrentItem(currentPageIndex, false)
            rebuildPageDots()
        }
    }

    // ---- Minimal 4-Column Hairline Drawer & Full-Panel "Customise your toolbar" Editor ----

    private fun resolveMinimalDrawerTools(): List<OverflowToolItem> {
        val minimalAll = KeyboardOverflowToolsRegistry.getMinimalAllTools()
        val extras = KeyboardOverflowToolsRegistry.getToolbarOriginTools()
        val pinnedIds = KeyboardSettingsController.getToolbarKeys(context)
            .take(MAX_MINIMAL_TOOLBAR_ICONS)
            .mapNotNull { ToolbarDragSwapHelper.toolIdForToolbarKey(it) }
            .toSet()
        val raw = helium314.keyboard.latin.utils.DeviceProtectedUtils.getSharedPreferences(context)
            .getString(Settings.PREF_OVERFLOW_TOOLS_ORDER, helium314.keyboard.latin.settings.Defaults.PREF_OVERFLOW_TOOLS_ORDER)
        return OverflowToolsLayoutStore.resolveFromSerialized(
            serialized = raw,
            allTools = minimalAll,
            extraCatalogTools = extras,
            pinnedToolIds = pinnedIds,
        ).activeTools
    }

    private fun resolveHairlineColor(cfg: RenderConfig): Int {
        val oneUi = Settings.getValues()?.mColors as? OneUiKeyboardColors
        return oneUi?.getHairlineDividerColor() ?: ColorUtils.setAlphaComponent(cfg.textColor, 34)
    }

    private fun renderMinimalHairlineDrawer(cfg: RenderConfig) {
        minimalContainer.removeAllViews()
        val tools = resolveMinimalDrawerTools()
        editActiveTools = tools
        val hairlineColor = resolveHairlineColor(cfg)
        val density = resources.displayMetrics.density

        // Top centered white-outlined rounded pill "Reorder items"
        val topBar = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val pillStrokeColor = if (cfg.isHighContrast) cfg.textColor else ColorUtils.setAlphaComponent(cfg.textColor, 180)
        val reorderBtn = TextView(context).apply {
            id = R.id.kb_overflow_reorder_btn
            text = runCatching { context.getString(R.string.kb_overflow_reorder_items) }.getOrDefault("Reorder items")
            setTextColor(cfg.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 11.5f else 12.5f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(16), dp(6), dp(16), dp(6))
            background = buildPillStateDrawable(
                normal = Color.TRANSPARENT,
                pressed = ColorUtils.setAlphaComponent(cfg.textColor, 32),
                strokeWidthPx = (1.1f * density).toInt().coerceAtLeast(1),
                strokeColor = pillStrokeColor,
                cornerDp = 18f,
            )
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            setOnClickListener { view ->
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
                enterMinimalReorderMode()
            }
        }
        topBar.addView(reorderBtn)
        minimalContainer.addView(topBar)

        // Subtle horizontal hairline below top bar
        minimalContainer.addView(View(context).apply {
            setBackgroundColor(hairlineColor)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        // Vertically scrolling 4-column flat hairline grid (monochrome icon + 1-line label, no medallions)
        val scroll = ScrollView(context).apply {
            id = R.id.kb_overflow_minimal_scroll
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val cellHeight = dp(if (cfg.compact) 68 else 76)
        var idx = 0
        while (idx < tools.size) {
            if (idx > 0) {
                grid.addView(View(context).apply {
                    setBackgroundColor(hairlineColor)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                })
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, cellHeight)
            }
            for (col in 0 until UNIFIED_COLUMN_COUNT) {
                if (col > 0) {
                    row.addView(View(context).apply {
                        setBackgroundColor(hairlineColor)
                        layoutParams = LinearLayout.LayoutParams(1, LinearLayout.LayoutParams.MATCH_PARENT)
                    })
                }
                if (idx < tools.size) {
                    val item = tools[idx]
                    val cell = buildMinimalHairlineToolCell(item, cfg)
                    row.addView(cell)
                    idx++
                } else {
                    row.addView(Space(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    })
                }
            }
            grid.addView(row)
        }
        scroll.addView(grid)
        minimalContainer.addView(scroll)
    }

    private fun buildMinimalHairlineToolCell(item: OverflowToolItem, cfg: RenderConfig): LinearLayout {
        val enabled = item.isEnabledProvider?.invoke(context) ?: true
        val active = enabled && (item.isActiveProvider?.invoke(context) ?: false)
        val label = runCatching { context.getString(item.labelRes) }
            .getOrElse { item.labelFallback.ifEmpty { item.id } }

        val cell = LinearLayout(context).apply {
            tag = item.id
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = enabled
            isFocusable = enabled
            isEnabled = enabled
            alpha = if (enabled) 1f else DISABLED_ALPHA
            setPadding(dp(4), dp(8), dp(4), dp(8))
            background = buildRoundedOverlay(
                normal = if (active) ColorUtils.setAlphaComponent(cfg.activeRingColor, 24) else Color.TRANSPARENT,
                pressed = ColorUtils.setAlphaComponent(cfg.textColor, 26),
                cornerDp = 0f,
            )
            contentDescription = label
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { view ->
                if (!enabled) return@setOnClickListener
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
                onToolSelected?.invoke(item)
            }
        }

        val iconSize = dp(if (cfg.compact) 20 else 22)
        val iconTint = if (active) cfg.activeRingColor else cfg.iconColor
        val iconView = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                bottomMargin = dp(6)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val drawable = cfg.iconsSet.getNewDrawable(item.iconName, context)
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                iconTint,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(drawable)
        }

        val labelView = TextView(context).apply {
            text = label
            setTextColor(if (active) cfg.activeRingColor else cfg.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 10.5f else 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            applyAdaptiveShadow(this, currentTextColor, cfg)
        }

        cell.addView(iconView)
        cell.addView(labelView)
        return cell
    }

    fun enterMinimalReorderMode() {
        val cfg = renderConfig ?: run {
            refreshTools()
            renderConfig
        } ?: return
        isMinimalReorderMode = true
        reorderDraftPinned = KeyboardSettingsController.getToolbarKeys(context)
            .filterNot { it == ToolbarKey.MORE_TOOLS }
            .distinct()
            .take(MAX_MINIMAL_TOOLBAR_ICONS)
            .toMutableList()
        reorderDraftDrawer = resolveMinimalDrawerTools().toMutableList()

        minimalContainer.visibility = GONE
        reorderContainer.visibility = VISIBLE
        renderMinimalReorderView(cfg)

        reorderContainer.animate().cancel()
        if (KeyboardMotionUtil.areAnimationsEnabled(context)) {
            val glidePx = KeyboardMotionUtil.PANEL_GLIDE_DP * resources.displayMetrics.density
            reorderContainer.alpha = 0f
            reorderContainer.translationY = glidePx
            reorderContainer.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(KeyboardMotionUtil.DURATION_PANEL_ENTER_MS)
                .setInterpolator(KeyboardMotionUtil.ENTER_INTERPOLATOR)
                .start()
        } else {
            reorderContainer.alpha = 1f
            reorderContainer.translationY = 0f
        }
    }

    fun exitMinimalReorderMode(commit: Boolean) {
        cancelMinimalReorderDrag()
        if (commit) {
            KeyboardSettingsController.setToolbarKeys(context, reorderDraftPinned.take(MAX_MINIMAL_TOOLBAR_ICONS))
            OverflowToolsLayoutStore.saveActiveOrder(context, reorderDraftDrawer.map { it.id })
            runCatching { KeyboardSwitcher.getInstance().refreshToolbarKeysInPlace() }
        }
        isMinimalReorderMode = false
        reorderContainer.animate().cancel()
        if (KeyboardMotionUtil.areAnimationsEnabled(context)) {
            val glidePx = KeyboardMotionUtil.PANEL_GLIDE_DP * resources.displayMetrics.density
            reorderContainer.animate()
                .alpha(0f)
                .translationY(glidePx)
                .setDuration(KeyboardMotionUtil.DURATION_PANEL_EXIT_MS)
                .setInterpolator(KeyboardMotionUtil.EXIT_INTERPOLATOR)
                .withEndAction {
                    reorderContainer.visibility = GONE
                    reorderContainer.alpha = 1f
                    reorderContainer.translationY = 0f
                    refreshTools()
                }
                .start()
        } else {
            reorderContainer.visibility = GONE
            reorderContainer.alpha = 1f
            reorderContainer.translationY = 0f
            refreshTools()
        }
    }

    private fun renderMinimalReorderView(cfg: RenderConfig) {
        reorderContentColumn.removeAllViews()
        reorderTopTileViews.clear()
        reorderDrawerTileViews.clear()
        val hairlineColor = resolveHairlineColor(cfg)
        val density = resources.displayMetrics.density

        // Header: [<] | Customise your toolbar | [Done]
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val backBtn = ImageView(context).apply {
            id = R.id.kb_reorder_back_btn
            val size = dp(32)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(6)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(5), dp(5), dp(5), dp(5))
            isClickable = true
            isFocusable = true
            contentDescription = runCatching { context.getString(R.string.kb_overflow_close) }.getOrDefault("Back")
            val icon = ContextCompat.getDrawable(context, R.drawable.kb_ic_chevron_left)?.mutate()
            icon?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(cfg.iconColor, BlendModeCompat.SRC_IN)
            setImageDrawable(icon)
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                exitMinimalReorderMode(commit = false)
            }
        }
        val titleView = TextView(context).apply {
            text = runCatching { context.getString(R.string.kb_reorder_title) }.getOrDefault("Customise your toolbar")
            setTextColor(cfg.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 13f else 14.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val doneBtn = TextView(context).apply {
            id = R.id.kb_reorder_done_btn
            text = runCatching { context.getString(R.string.kb_reorder_done) }.getOrDefault("Done")
            setTextColor(cfg.activeRingColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 12.5f else 13.5f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = buildRoundedOverlay(Color.TRANSPARENT, ColorUtils.setAlphaComponent(cfg.activeRingColor, 32), 12f)
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                exitMinimalReorderMode(commit = true)
            }
        }
        header.addView(backBtn)
        header.addView(titleView)
        header.addView(doneBtn)
        reorderContentColumn.addView(header)

        // Top zone: 6 hairline-bordered icon-only tiles (NO text labels underneath; far-right ... is excluded)
        val pinnedRow = LinearLayout(context).apply {
            id = R.id.kb_reorder_pinned_row
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(52),
            )
        }
        reorderPinnedRowRef = pinnedRow
        val tileGap = dp(6)
        val slotStrokePx = (1f * density).toInt().coerceAtLeast(1)
        val occupiedStroke = if (cfg.isHighContrast) cfg.textColor else ColorUtils.setAlphaComponent(cfg.textColor, 72)
        val emptyStroke = ColorUtils.setAlphaComponent(cfg.textColor, 36)

        for (slotIdx in 0 until MAX_MINIMAL_TOOLBAR_ICONS) {
            val pinnedKey = reorderDraftPinned.getOrNull(slotIdx)
            val tile = FrameLayout(context).apply {
                tag = pinnedKey?.name ?: "empty_slot_$slotIdx"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (slotIdx > 0) marginStart = tileGap
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(if (pinnedKey != null) ColorUtils.setAlphaComponent(cfg.textColor, 12) else Color.TRANSPARENT)
                    setStroke(slotStrokePx, if (pinnedKey != null) occupiedStroke else emptyStroke)
                }
            }
            if (pinnedKey != null) {
                val iconView = ImageView(context).apply {
                    val iconSz = dp(20)
                    layoutParams = LayoutParams(iconSz, iconSz, Gravity.CENTER)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    val d = cfg.iconsSet.getNewDrawable(pinnedKey.name, context)
                    d?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(cfg.iconColor, BlendModeCompat.SRC_IN)
                    setImageDrawable(d)
                }
                tile.addView(iconView)
                attachMinimalReorderTouchListener(tile, fromTop = true, index = slotIdx, key = pinnedKey, item = null, cfg = cfg)
            }
            reorderTopTileViews.add(tile)
            pinnedRow.addView(tile)
        }
        reorderContentColumn.addView(pinnedRow)

        // Prompt strip
        val promptView = TextView(context).apply {
            text = runCatching { context.getString(R.string.kb_reorder_prompt) }
                .getOrDefault("Drag icons to reorder or add to the toolbar")
            setTextColor(ColorUtils.setAlphaComponent(cfg.textColor, 175))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 10.5f else 11.5f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(2), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        reorderContentColumn.addView(promptView)
        reorderContentColumn.addView(View(context).apply {
            setBackgroundColor(hairlineColor)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        // Bottom zone: 4-column hairline grid of unpinned drawer tools
        val drawerScroll = ScrollView(context).apply {
            id = R.id.kb_reorder_drawer_scroll
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        reorderDrawerScrollRef = drawerScroll
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val cellHeight = dp(if (cfg.compact) 62 else 68)
        var idx = 0
        while (idx < reorderDraftDrawer.size) {
            if (idx > 0) {
                grid.addView(View(context).apply {
                    setBackgroundColor(hairlineColor)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                })
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, cellHeight)
            }
            for (col in 0 until UNIFIED_COLUMN_COUNT) {
                if (col > 0) {
                    row.addView(View(context).apply {
                        setBackgroundColor(hairlineColor)
                        layoutParams = LinearLayout.LayoutParams(1, LinearLayout.LayoutParams.MATCH_PARENT)
                    })
                }
                if (idx < reorderDraftDrawer.size) {
                    val toolIndex = idx
                    val item = reorderDraftDrawer[toolIndex]
                    val cell = buildMinimalHairlineToolCell(item, cfg).apply {
                        setOnClickListener(null)
                    }
                    val tk = ToolbarDragSwapHelper.toolbarKeyForToolId(item.id)
                    attachMinimalReorderTouchListener(cell, fromTop = false, index = toolIndex, key = tk, item = item, cfg = cfg)
                    reorderDrawerTileViews.add(toolIndex to cell)
                    row.addView(cell)
                    idx++
                } else {
                    row.addView(Space(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    })
                }
            }
            grid.addView(row)
        }
        drawerScroll.addView(grid)
        reorderContentColumn.addView(drawerScroll)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachMinimalReorderTouchListener(
        view: View,
        fromTop: Boolean,
        index: Int,
        key: ToolbarKey?,
        item: OverflowToolItem?,
        cfg: RenderConfig,
    ) {
        var downX = 0f
        var downY = 0f
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isReorderDragging) {
                        val dist = hypot((event.rawX - downX).toDouble(), (event.rawY - downY).toDouble())
                        if (dist > touchSlopPx * 0.5f) {
                            startMinimalReorderDrag(fromTop, index, key, item, v, event.rawX, event.rawY, cfg)
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    } else {
                        updateMinimalReorderGhost(event.rawX, event.rawY)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isReorderDragging) {
                        finishMinimalReorderDrag(event.rawX, event.rawY, cfg)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelMinimalReorderDrag()
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                else -> false
            }
        }
    }

    private fun startMinimalReorderDrag(
        fromTop: Boolean,
        index: Int,
        key: ToolbarKey?,
        item: OverflowToolItem?,
        sourceView: View,
        rawX: Float,
        rawY: Float,
        cfg: RenderConfig,
    ) {
        cancelMinimalReorderDrag()
        val iconName = key?.name ?: item?.iconName ?: return
        isReorderDragging = true
        activeReorderDragFromTop = fromTop
        activeReorderDragIndex = index
        activeReorderDragKey = key
        activeReorderDragItem = item
        activeReorderSourceView = sourceView
        sourceView.alpha = 0.30f

        // Circular drag glow halo behind the lifted icon
        val density = resources.displayMetrics.density
        val haloSizePx = dp(52)
        val ghost = FrameLayout(context).apply {
            tag = "kb_reorder_drag_glow_halo"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = haloSizePx * 0.5f
                colors = intArrayOf(
                    ColorUtils.setAlphaComponent(cfg.activeRingColor, 110),
                    ColorUtils.setAlphaComponent(Color.WHITE, 36),
                    Color.TRANSPARENT,
                )
            }
            val icon = ImageView(context).apply {
                val sz = dp(24)
                layoutParams = LayoutParams(sz, sz, Gravity.CENTER)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val d = cfg.iconsSet.getNewDrawable(iconName, context)
                d?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(cfg.iconColor, BlendModeCompat.SRC_IN)
                setImageDrawable(d)
            }
            addView(icon)
        }
        activeReorderGhost = ghost
        reorderDragOverlay.addView(ghost, LayoutParams(haloSizePx, haloSizePx))
        updateMinimalReorderGhost(rawX, rawY)
        AudioAndHapticFeedbackManager.getInstance()
            .performHapticFeedback(sourceView, HapticEvent.KEY_LONG_PRESS)
    }

    private fun updateMinimalReorderGhost(rawX: Float, rawY: Float) {
        val ghost = activeReorderGhost ?: return
        val loc = IntArray(2)
        reorderDragOverlay.getLocationOnScreen(loc)
        val size = ghost.layoutParams.width.coerceAtLeast(1)
        ghost.x = rawX - loc[0] - size * 0.5f
        ghost.y = rawY - loc[1] - size * 0.5f
    }

    private fun finishMinimalReorderDrag(rawX: Float, rawY: Float, cfg: RenderConfig) {
        val fromTop = activeReorderDragFromTop
        val fromIndex = activeReorderDragIndex
        val key = activeReorderDragKey
        val item = activeReorderDragItem
        cancelMinimalReorderDrag()

        val pinnedRow = reorderPinnedRowRef
        val drawerScroll = reorderDrawerScrollRef
        val inTopZone = pinnedRow != null && isRawPointInView(pinnedRow, rawX, rawY, extraYPx = dp(12))
        val inDrawerZone = drawerScroll != null && isRawPointInView(drawerScroll, rawX, rawY, extraYPx = dp(8))

        var mutated = false
        if (fromTop && inTopZone) {
            val targetSlot = resolveTopSlotIndex(rawX)
            if (targetSlot >= 0) {
                mutated = reorderDraftTopSlot(fromIndex, targetSlot)
            }
        } else if (fromTop && inDrawerZone) {
            mutated = unpinDraftTopSlot(fromIndex)
        } else if (!fromTop && inTopZone && key != null && item != null) {
            val targetSlot = resolveTopSlotIndex(rawX)
            mutated = pinDraftDrawerTool(item.id, targetSlot)
        } else if (!fromTop && inDrawerZone && fromIndex in reorderDraftDrawer.indices) {
            val targetDrawerIdx = resolveMinimalDrawerTargetIndex(rawX, rawY)
            if (targetDrawerIdx in reorderDraftDrawer.indices && targetDrawerIdx != fromIndex) {
                val moved = reorderDraftDrawer.removeAt(fromIndex)
                reorderDraftDrawer.add(targetDrawerIdx, moved)
                mutated = true
            }
        }
        if (mutated) {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS)
            renderMinimalReorderView(cfg)
        }
    }

    private fun cancelMinimalReorderDrag() {
        activeReorderSourceView?.alpha = 1f
        activeReorderSourceView = null
        activeReorderGhost?.let { (it.parent as? ViewGroup)?.removeView(it) }
        activeReorderGhost = null
        isReorderDragging = false
        activeReorderDragFromTop = false
        activeReorderDragIndex = -1
        activeReorderDragKey = null
        activeReorderDragItem = null
    }

    private fun isRawPointInView(view: View, rawX: Float, rawY: Float, extraYPx: Int = 0): Boolean {
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] - extraYPx && rawY <= loc[1] + view.height + extraYPx
    }

    private fun resolveTopSlotIndex(rawX: Float): Int {
        val loc = IntArray(2)
        var best = -1
        var bestDist = Float.MAX_VALUE
        reorderTopTileViews.forEachIndexed { idx, tile ->
            tile.getLocationOnScreen(loc)
            val cx = loc[0] + tile.width * 0.5f
            val dist = abs(rawX - cx)
            if (dist < bestDist) {
                bestDist = dist
                best = idx
            }
        }
        return best
    }

    private fun resolveMinimalDrawerTargetIndex(rawX: Float, rawY: Float): Int {
        val loc = IntArray(2)
        var best = -1
        var bestDist = Float.MAX_VALUE
        for ((idx, cell) in reorderDrawerTileViews) {
            cell.getLocationOnScreen(loc)
            val cx = loc[0] + cell.width * 0.5f
            val cy = loc[1] + cell.height * 0.5f
            val dist = hypot((rawX - cx).toDouble(), (rawY - cy).toDouble()).toFloat()
            if (dist < bestDist) {
                bestDist = dist
                best = idx
            }
        }
        return best
    }

    private fun reorderDraftTopSlot(fromSlot: Int, toSlot: Int): Boolean {
        if (fromSlot !in reorderDraftPinned.indices) return false
        val clampedTo = toSlot.coerceIn(0, reorderDraftPinned.lastIndex)
        if (clampedTo == fromSlot) return false
        val moved = reorderDraftPinned.removeAt(fromSlot)
        reorderDraftPinned.add(clampedTo, moved)
        return true
    }

    private fun pinDraftDrawerTool(toolId: String, targetSlot: Int): Boolean {
        val drawerIdx = reorderDraftDrawer.indexOfFirst { it.id == toolId }
        if (drawerIdx < 0) return false
        val toolbarKey = ToolbarDragSwapHelper.toolbarKeyForToolId(toolId) ?: return false
        val swap = ToolbarDragSwapHelper.swapOrReplaceWithDisplaced(
            currentKeys = reorderDraftPinned,
            draggedKey = toolbarKey,
            targetSlotIndex = targetSlot,
            maxIcons = MAX_MINIMAL_TOOLBAR_ICONS,
        )
        reorderDraftPinned = swap.updatedKeys.toMutableList()
        reorderDraftDrawer.removeAt(drawerIdx)
        val displacedId = swap.displacedKey?.let { ToolbarDragSwapHelper.toolIdForToolbarKey(it) }
        if (displacedId != null && reorderDraftDrawer.none { it.id == displacedId }) {
            val displacedItem = KeyboardOverflowToolsRegistry.getAllKnownTools().firstOrNull { it.id == displacedId }
            if (displacedItem != null) {
                reorderDraftDrawer.add(drawerIdx.coerceIn(0, reorderDraftDrawer.size), displacedItem)
            }
        }
        return true
    }

    private fun unpinDraftTopSlot(slotIndex: Int): Boolean {
        if (slotIndex !in reorderDraftPinned.indices) return false
        val removedKey = reorderDraftPinned.removeAt(slotIndex)
        val toolId = ToolbarDragSwapHelper.toolIdForToolbarKey(removedKey)
        if (toolId != null && reorderDraftDrawer.none { it.id == toolId }) {
            val item = KeyboardOverflowToolsRegistry.getAllKnownTools().firstOrNull { it.id == toolId }
            if (item != null) {
                reorderDraftDrawer.add(0, item)
            }
        }
        return true
    }

    internal fun performReorderTopSlotForTest(fromSlot: Int, toSlot: Int): Boolean {
        if (!isMinimalReorderMode) return false
        val ok = reorderDraftTopSlot(fromSlot, toSlot)
        if (ok) renderConfig?.let { renderMinimalReorderView(it) }
        return ok
    }

    internal fun performPinDrawerToolForTest(toolId: String, targetSlot: Int): Boolean {
        if (!isMinimalReorderMode) return false
        val ok = pinDraftDrawerTool(toolId, targetSlot)
        if (ok) renderConfig?.let { renderMinimalReorderView(it) }
        return ok
    }

    internal fun performUnpinTopSlotForTest(slotIndex: Int): Boolean {
        if (!isMinimalReorderMode) return false
        val ok = unpinDraftTopSlot(slotIndex)
        if (ok) renderConfig?.let { renderMinimalReorderView(it) }
        return ok
    }

    internal fun getReorderDraftPinnedForTest(): List<ToolbarKey> = reorderDraftPinned.toList()

    internal fun getReorderDraftDrawerIdsForTest(): List<String> = reorderDraftDrawer.map { it.id }

    private fun renderEditModeView(
        resolved: OverflowToolsLayoutStore.ResolvedDrawerTools,
        cfg: RenderConfig,
    ) {
        editContainer.removeAllViews()
        editContainer.setBackgroundColor(Color.TRANSPARENT)
        editActiveCellViews = ArrayList(resolved.activeTools.size)
        highlightedReorderIndex = -1

        val padH = dp(if (cfg.compact) 6 else 10)
        val padTop = dp(if (cfg.compact) 4 else 6)
        val padBottom = dp(if (cfg.compact) 4 else 6)
        editContainer.setPadding(padH, padTop, padH, padBottom)

        // 1. Active drawer grid (scrollable 4-column grid with red "-" badges & long-press reorder/toolbar swap)
        val activeScroll = ScrollView(context).apply {
            id = R.id.kb_overflow_edit_active_scroll
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val activeGrid = LinearLayout(context).apply {
            id = R.id.kb_overflow_edit_active_grid
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
            )
        }

        val rowGap = dp(if (cfg.compact) 2 else 4)
        var idx = 0
        while (idx < resolved.activeTools.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = rowGap
                }
            }
            for (col in 0 until UNIFIED_COLUMN_COUNT) {
                if (idx < resolved.activeTools.size) {
                    val item = resolved.activeTools[idx]
                    val cell = buildEditActiveToolCell(item, cfg)
                    editActiveCellViews.add(cell)
                    row.addView(cell)
                    idx++
                } else {
                    row.addView(Space(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                }
            }
            activeGrid.addView(row)
        }
        activeScroll.addView(activeGrid)
        editContainer.addView(activeScroll)

        // Subtle divider between active drawer and Available buttons tray
        editContainer.addView(View(context).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(cfg.textColor, 40))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1,
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(3)
            }
        })

        // 2. Middle tray: "Available buttons" header + horizontal scrollable row of hidden tools
        val availHeader = TextView(context).apply {
            id = R.id.kb_overflow_edit_available_header
            text = runCatching { context.getString(R.string.kb_overflow_edit_available) }
                .getOrElse { "Available buttons" }
            setTextColor(ColorUtils.setAlphaComponent(cfg.textColor, 210))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 10f else 11f)
            setTypeface(null, Typeface.BOLD)
            applyAdaptiveShadow(this, cfg.textColor, cfg)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(4)
                bottomMargin = dp(2)
            }
        }
        editContainer.addView(availHeader)

        val availScroll = HorizontalScrollView(context).apply {
            id = R.id.kb_overflow_edit_available_scroll
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val availRow = LinearLayout(context).apply {
            id = R.id.kb_overflow_edit_available_row
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
            )
        }
        if (resolved.hiddenTools.isEmpty()) {
            availRow.addView(TextView(context).apply {
                text = runCatching { context.getString(R.string.kb_overflow_edit_available_empty) }
                    .getOrElse { "All buttons are in the drawer" }
                setTextColor(ColorUtils.setAlphaComponent(cfg.textColor, 150))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 10.5f else 11.5f)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                applyAdaptiveShadow(this, cfg.textColor, cfg)
            })
        } else {
            for (hiddenItem in resolved.hiddenTools) {
                availRow.addView(buildAvailableToolChip(hiddenItem, cfg))
            }
        }
        availScroll.addView(availRow)
        editContainer.addView(availScroll)

        // 3. Bottom action bar: "Reset" and "Done"
        val actionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(2), dp(4), dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val resetBtn = buildEditActionButton(
            id = R.id.kb_overflow_edit_reset_btn,
            label = runCatching { context.getString(R.string.kb_overflow_edit_reset) }.getOrElse { "Reset" },
            primary = false,
            cfg = cfg,
        ) {
            runCatching {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            }
            OverflowToolsLayoutStore.resetToDefaults(context)
            runCatching { KeyboardSwitcher.getInstance().refreshToolbarKeysInPlace() }
            refreshTools()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
        }
        val doneBtn = buildEditActionButton(
            id = R.id.kb_overflow_edit_done_btn,
            label = runCatching { context.getString(R.string.kb_overflow_edit_done) }.getOrElse { "Done" },
            primary = true,
            cfg = cfg,
        ) {
            runCatching {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            }
            exitEditMode(refresh = true)
        }

        actionBar.addView(resetBtn)
        actionBar.addView(doneBtn)
        editContainer.addView(actionBar)
    }

    private fun buildEditActiveToolCell(item: OverflowToolItem, cfg: RenderConfig): View {
        val removable = OverflowToolsLayoutStore.isRemovable(item.id)
        val badgeSizeDp = if (cfg.compact) 30 else 34
        val iconSizeDp = if (cfg.compact) 15 else 18
        val minusSizeDp = if (cfg.compact) 15 else 17
        val labelSp = if (cfg.compact) 9.5f else 10.5f
        val density = resources.displayMetrics.density

        val cellPressedOverlay = if (cfg.transparencyStyle == KeyboardTransparencyStyle.FROSTED && cfg.effectiveGlassAlphaPercent >= 45) {
            pressedTint(cfg.badgeColor)
        } else {
            ColorUtils.setAlphaComponent(cfg.activeRingColor, 38)
        }

        val cell = LinearLayout(context).apply {
            tag = "edit_active_${item.id}"
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            setPadding(dp(2), dp(2), dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            background = buildRoundedOverlay(Color.TRANSPARENT, cellPressedOverlay, 12f)
        }

        val badgeHostSize = dp(badgeSizeDp + 10)
        val badgeHostHeight = dp(badgeSizeDp + 4)
        val badgeHost = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(badgeHostSize, badgeHostHeight).apply {
                bottomMargin = dp(2)
            }
        }

        val iconFrame = createIconBadgeFrame(
            itemIconName = item.iconName,
            fallbackDrawableRes = null,
            badgeTag = "tool_badge_${item.id}",
            badgeSizeDp = badgeSizeDp,
            iconSizeDp = iconSizeDp,
            active = false,
            cfg = cfg,
        ).apply {
            layoutParams = LayoutParams(dp(badgeSizeDp), dp(badgeSizeDp), Gravity.CENTER)
        }
        badgeHost.addView(iconFrame)

        if (removable) {
            val removeBadge = TextView(context).apply {
                tag = "edit_remove_${item.id}"
                text = "\u2212"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 10f else 11f)
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
                gravity = Gravity.CENTER
                contentDescription = runCatching {
                    val toolLabel = context.getString(item.labelRes)
                    context.getString(R.string.kb_overflow_edit_remove_desc, toolLabel)
                }.getOrElse { "Remove ${item.labelFallback}" }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(REMOVE_BADGE_RED)
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.WHITE)
                }
                layoutParams = LayoutParams(dp(minusSizeDp), dp(minusSizeDp), Gravity.TOP or Gravity.END)
            }
            badgeHost.addView(removeBadge)
        }

        val labelText = runCatching { context.getString(item.labelRes) }
            .getOrElse { item.labelFallback }
        val labelView = TextView(context).apply {
            text = labelText
            setTextColor(cfg.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp)
            applyAdaptiveShadow(this, cfg.textColor, cfg)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        cell.contentDescription = labelText
        cell.addView(badgeHost)
        cell.addView(labelView)

        if (removable) {
            cell.setOnClickListener {
                runCatching {
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                }
                if (OverflowToolsLayoutStore.removeTool(context, item.id)) {
                    refreshTools()
                }
            }
        }

        val toolbarKey = ToolbarDragSwapHelper.toolbarKeyForToolId(item.id)
        attachDrawerTileDragSupport(cell, toolbarKey, item)
        return cell
    }

    private fun buildAvailableToolChip(item: OverflowToolItem, cfg: RenderConfig): View {
        val density = resources.displayMetrics.density
        val labelText = runCatching { context.getString(item.labelRes) }
            .getOrElse { item.labelFallback }

        val chipFill: Int
        val chipPressed: Int
        val strokePx: Int
        val strokeColor: Int
        when (cfg.transparencyStyle) {
            KeyboardTransparencyStyle.OUTLINED -> {
                chipFill = Color.TRANSPARENT
                chipPressed = ColorUtils.setAlphaComponent(cfg.activeRingColor, 58)
                strokePx = (1.25f * density).toInt().coerceAtLeast(1)
                strokeColor = cfg.wireframeOutlineColor
            }
            KeyboardTransparencyStyle.MINIMAL -> {
                chipFill = Color.TRANSPARENT
                chipPressed = ColorUtils.setAlphaComponent(cfg.activeRingColor, 56)
                strokePx = (1f * density).toInt().coerceAtLeast(1)
                strokeColor = ColorUtils.setAlphaComponent(cfg.iconColor, 110)
            }
            KeyboardTransparencyStyle.FROSTED -> {
                if (cfg.isHighContrast || cfg.effectiveGlassAlphaPercent >= 98) {
                    chipFill = cfg.badgeColor
                    chipPressed = pressedTint(cfg.badgeColor)
                    strokePx = if (cfg.isHighContrast) (1.2f * density).toInt().coerceAtLeast(1) else 0
                    strokeColor = cfg.iconColor
                } else if (cfg.effectiveGlassAlphaPercent <= 0) {
                    chipFill = Color.TRANSPARENT
                    chipPressed = ColorUtils.setAlphaComponent(cfg.activeRingColor, 56)
                    strokePx = (1f * density).toInt().coerceAtLeast(1)
                    strokeColor = ColorUtils.setAlphaComponent(cfg.iconColor, 120)
                } else {
                    val scaledAlpha = ((Color.alpha(cfg.badgeColor) * cfg.effectiveGlassAlphaPercent) / 100f)
                        .toInt().coerceIn(0, 255)
                    chipFill = ColorUtils.setAlphaComponent(cfg.badgeColor, scaledAlpha)
                    chipPressed = ColorUtils.setAlphaComponent(pressedTint(cfg.badgeColor), (scaledAlpha + 48).coerceAtMost(255))
                    strokePx = (1f * density).toInt().coerceAtLeast(1)
                    strokeColor = ColorUtils.setAlphaComponent(cfg.iconColor, 120)
                }
            }
        }

        val chip = LinearLayout(context).apply {
            tag = "edit_available_${item.id}"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(5), dp(10), dp(5))
            background = buildPillStateDrawable(chipFill, chipPressed, strokePx, strokeColor, 16f)
            contentDescription = runCatching {
                context.getString(R.string.kb_overflow_edit_add_desc, labelText)
            }.getOrElse { "Add $labelText" }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(6)
            }
        }

        val iconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val iconPx = dp(if (cfg.compact) 14 else 16)
            layoutParams = LinearLayout.LayoutParams(iconPx, iconPx).apply {
                marginEnd = dp(5)
            }
            val drawable = cfg.iconsSet.getNewDrawable(item.iconName, context)
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                cfg.iconColor,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(drawable)
        }

        val textView = TextView(context).apply {
            text = "+ $labelText"
            setTextColor(cfg.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 10.5f else 11.5f)
            applyAdaptiveShadow(this, cfg.textColor, cfg)
            maxLines = 1
        }

        chip.addView(iconView)
        chip.addView(textView)
        chip.setOnClickListener {
            runCatching {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            }
            if (OverflowToolsLayoutStore.addTool(context, item.id)) {
                refreshTools()
            }
        }
        return chip
    }

    private fun buildEditActionButton(
        id: Int,
        label: String,
        primary: Boolean,
        cfg: RenderConfig,
        onClick: (View) -> Unit,
    ): TextView {
        val density = resources.displayMetrics.density
        val fill: Int
        val pressed: Int
        val strokePx: Int
        val strokeColor: Int
        val labelColor: Int

        if (primary) {
            if (cfg.isHighContrast) {
                fill = cfg.badgeColor
                pressed = pressedTint(cfg.badgeColor)
                strokePx = (1.5f * density).toInt().coerceAtLeast(1)
                strokeColor = cfg.activeRingColor
                labelColor = resolveContrastSafeTextColor(cfg.activeRingColor, fill)
            } else {
                fill = ColorUtils.setAlphaComponent(cfg.activeRingColor, 0xFF)
                pressed = pressedTint(fill)
                strokePx = 0
                strokeColor = Color.TRANSPARENT
                labelColor = bestBlackOrWhiteOn(fill)
            }
        } else {
            when (cfg.transparencyStyle) {
                KeyboardTransparencyStyle.OUTLINED -> {
                    fill = Color.TRANSPARENT
                    pressed = ColorUtils.setAlphaComponent(cfg.activeRingColor, 54)
                    strokePx = (1.25f * density).toInt().coerceAtLeast(1)
                    strokeColor = cfg.wireframeOutlineColor
                    labelColor = cfg.textColor
                }
                KeyboardTransparencyStyle.MINIMAL -> {
                    fill = Color.TRANSPARENT
                    pressed = ColorUtils.setAlphaComponent(cfg.activeRingColor, 54)
                    strokePx = (1f * density).toInt().coerceAtLeast(1)
                    strokeColor = ColorUtils.setAlphaComponent(cfg.textColor, 110)
                    labelColor = cfg.textColor
                }
                KeyboardTransparencyStyle.FROSTED -> {
                    if (cfg.isHighContrast || cfg.effectiveGlassAlphaPercent >= 98) {
                        fill = cfg.badgeColor
                        pressed = pressedTint(cfg.badgeColor)
                        strokePx = if (cfg.isHighContrast) (1.2f * density).toInt().coerceAtLeast(1) else 0
                        strokeColor = cfg.iconColor
                        labelColor = resolveContrastSafeTextColor(cfg.textColor, fill)
                    } else if (cfg.effectiveGlassAlphaPercent <= 0) {
                        fill = Color.TRANSPARENT
                        pressed = ColorUtils.setAlphaComponent(cfg.activeRingColor, 54)
                        strokePx = (1f * density).toInt().coerceAtLeast(1)
                        strokeColor = ColorUtils.setAlphaComponent(cfg.textColor, 120)
                        labelColor = cfg.textColor
                    } else {
                        val scaledAlpha = ((Color.alpha(cfg.badgeColor) * cfg.effectiveGlassAlphaPercent) / 100f)
                            .toInt().coerceIn(0, 255)
                        fill = ColorUtils.setAlphaComponent(cfg.badgeColor, scaledAlpha)
                        pressed = ColorUtils.setAlphaComponent(pressedTint(cfg.badgeColor), (scaledAlpha + 48).coerceAtMost(255))
                        strokePx = (1f * density).toInt().coerceAtLeast(1)
                        strokeColor = ColorUtils.setAlphaComponent(cfg.iconColor, 120)
                        labelColor = cfg.textColor
                    }
                }
            }
        }

        return TextView(context).apply {
            this.id = id
            text = label
            setTextColor(labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (cfg.compact) 11.5f else 12.5f)
            setTypeface(null, if (primary) Typeface.BOLD else Typeface.NORMAL)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = buildPillStateDrawable(fill, pressed, strokePx, strokeColor, 14f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            setOnClickListener { onClick(it) }
        }
    }

    private fun bindPageGrid(
        pageGrid: LinearLayout,
        pageTiles: List<DrawerTile>,
        cfg: RenderConfig,
        pageIndex: Int,
    ) {
        pageGrid.removeAllViews()
        val pageCells = ArrayList<Pair<Int, View>>(pageTiles.size)
        var addTileView: View? = null
        val gridPad = dp(if (cfg.compact) 6 else 10)
        val gridTopPad = dp(if (cfg.compact) 4 else 6)
        val gridBottomPad = dp(if (cfg.compact) 4 else 6)
        pageGrid.setPadding(gridPad, gridTopPad, gridPad, gridBottomPad)

        val rowGap = dp(if (cfg.compact) 4 else 6)
        var index = 0
        while (index < pageTiles.size) {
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
                if (index < pageTiles.size) {
                    val tile = pageTiles[index]
                    val cell = when (tile) {
                        is DrawerTile.Tool -> {
                            val built = buildToolCell(item = tile.item, cfg = cfg)
                            pageCells.add((pageIndex * TOOLS_PER_PAGE + index) to built)
                            built
                        }
                        DrawerTile.AddTile -> {
                            val built = buildAddTileCell(cfg = cfg)
                            addTileView = built
                            built
                        }
                    }
                    row.addView(cell)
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
        normalModeCellsByPage[pageIndex] = pageCells
        if (addTileView != null) {
            normalModeAddTileByPage[pageIndex] = addTileView
        } else {
            normalModeAddTileByPage.remove(pageIndex)
        }
    }

    private fun buildAddTileCell(cfg: RenderConfig): View {
        val badgeSizeDp = if (cfg.compact) 35 else 42
        val iconSizeDp = if (cfg.compact) 18 else 22
        val labelSp = if (cfg.compact) 10.5f else 11.5f
        val cellPadH = dp(if (cfg.compact) 2 else 4)
        val cellPadV = dp(if (cfg.compact) 4 else 5)

        val cellPressedOverlay = if (cfg.transparencyStyle == KeyboardTransparencyStyle.FROSTED && cfg.effectiveGlassAlphaPercent >= 45) {
            pressedTint(cfg.badgeColor)
        } else {
            ColorUtils.setAlphaComponent(cfg.activeRingColor, 38)
        }

        val cell = LinearLayout(context).apply {
            id = R.id.kb_overflow_add_tile
            tag = ADD_TILE_TAG
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(cellPadH, cellPadV, cellPadH, cellPadV)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            background = buildRoundedOverlay(Color.TRANSPARENT, cellPressedOverlay, 12f)
        }

        val iconFrame = createIconBadgeFrame(
            itemIconName = KeyboardIconsSet.NAME_ADD,
            fallbackDrawableRes = R.drawable.kb_ic_add,
            badgeTag = "tool_badge_$ADD_TILE_TAG",
            badgeSizeDp = badgeSizeDp,
            iconSizeDp = iconSizeDp,
            active = false,
            cfg = cfg,
        )

        val labelText = runCatching { context.getString(R.string.kb_overflow_add_tool) }
            .getOrElse { "Edit" }
        val labelView = TextView(context).apply {
            text = labelText
            setTextColor(cfg.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp)
            applyAdaptiveShadow(this, cfg.textColor, cfg)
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
        cell.setOnClickListener {
            runCatching {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            }
            enterEditMode()
        }
        return cell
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

    private fun createIconBadgeFrame(
        itemIconName: String,
        fallbackDrawableRes: Int?,
        badgeTag: String,
        badgeSizeDp: Int,
        iconSizeDp: Int,
        active: Boolean,
        cfg: RenderConfig,
    ): FrameLayout {
        val density = resources.displayMetrics.density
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
            tag = badgeTag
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
            val drawable = cfg.iconsSet.getNewDrawable(itemIconName, context)
                ?: fallbackDrawableRes?.let { ContextCompat.getDrawable(context, it)?.mutate() }
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                if (active) cfg.activeRingColor else cfg.iconColor,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(drawable)
        }
        iconFrame.addView(iconView)
        return iconFrame
    }

    private fun buildToolCell(item: OverflowToolItem, cfg: RenderConfig): View {
        val toolEnabled = item.isEnabledProvider?.invoke(context) ?: true
        val active = toolEnabled && (item.isActiveProvider?.invoke(context) == true)

        val badgeSizeDp = if (cfg.compact) 35 else 42
        val iconSizeDp = if (cfg.compact) 18 else 22
        val labelSp = if (cfg.compact) 10.5f else 11.5f
        val cellPadH = dp(if (cfg.compact) 2 else 4)
        val cellPadV = dp(if (cfg.compact) 4 else 5)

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

        val iconFrame = createIconBadgeFrame(
            itemIconName = item.iconName,
            fallbackDrawableRes = null,
            badgeTag = "tool_badge_${item.id}",
            badgeSizeDp = badgeSizeDp,
            iconSizeDp = iconSizeDp,
            active = active,
            cfg = cfg,
        )

        val labelText = runCatching { context.getString(item.labelRes) }
            .getOrElse { item.labelFallback }
        val resolvedLabelColor = if (active && !cfg.isHighContrast) cfg.activeRingColor else cfg.textColor
        val labelView = TextView(context).apply {
            text = labelText
            setTextColor(resolvedLabelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp)
            setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            applyAdaptiveShadow(this, resolvedLabelColor, cfg)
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
            attachDrawerTileDragSupport(cell, toolbarKey, item)
        }
        return cell
    }

    private fun applyAdaptiveShadow(view: TextView, @ColorInt resolvedLabelColor: Int, cfg: RenderConfig) {
        if (cfg.needsAdaptiveShadow) {
            val density = resources.displayMetrics.density
            val isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(resolvedLabelColor, 0xFF)) >= 0.45
            view.setShadowLayer(2.5f * density, 0f, 0.8f * density, if (isLight) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
        } else {
            view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    private fun attachDrawerTileDragSupport(
        cell: View,
        toolbarKey: ToolbarKey?,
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

    private fun buildPillStateDrawable(
        @ColorInt normal: Int,
        @ColorInt pressed: Int,
        strokeWidthPx: Int,
        @ColorInt strokeColor: Int,
        cornerDp: Float,
    ): StateListDrawable {
        val radius = cornerDp * resources.displayMetrics.density
        val normalShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(normal)
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }
        val pressedShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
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
        private const val EDGE_PAGING_ZONE_DP = 40
        private const val EDGE_PAGING_DELAY_MS = 450L
        private const val REMOVE_BADGE_RED = 0xFFEF4444.toInt()
        const val ADD_TILE_TAG = "kb_overflow_add_tile"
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
