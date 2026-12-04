// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.ToolbarKey
import kotlin.math.hypot

/**
 * Pure, testable helper for mapping overflow tool IDs to [ToolbarKey]s and mutating toolbar lists
 * during in-window drag-to-swap and reorder customization.
 */
object ToolbarDragSwapHelper {

    data class ToolbarSwapResult(
        val updatedKeys: List<ToolbarKey>,
        val displacedKey: ToolbarKey?,
    )

    fun toolbarKeyForToolId(toolId: String): ToolbarKey? = when (toolId) {
        "ai_polish" -> ToolbarKey.AI_POLISH
        "one_handed" -> ToolbarKey.ONE_HANDED
        "split" -> ToolbarKey.SPLIT
        "floating" -> ToolbarKey.FLOATING
        "dpad" -> ToolbarKey.DPAD
        "undo" -> ToolbarKey.UNDO
        "redo" -> ToolbarKey.REDO
        "autocorrect" -> ToolbarKey.AUTOCORRECT
        "settings" -> ToolbarKey.SETTINGS
        "emoji" -> ToolbarKey.EMOJI
        "clipboard" -> ToolbarKey.CLIPBOARD
        "voice" -> ToolbarKey.VOICE
        "bubble" -> ToolbarKey.BUBBLE
        "translate" -> ToolbarKey.TRANSLATE
        "modes" -> ToolbarKey.MODES
        "layouts" -> ToolbarKey.LAYOUTS
        "themes" -> ToolbarKey.THEMES
        "languages" -> ToolbarKey.LANGUAGES
        "keyboard_size" -> ToolbarKey.RESIZE
        "incognito" -> ToolbarKey.INCOGNITO
        else -> null
    }

    fun toolIdForToolbarKey(key: ToolbarKey): String? = when (key) {
        ToolbarKey.AI_POLISH -> "ai_polish"
        ToolbarKey.ONE_HANDED -> "one_handed"
        ToolbarKey.SPLIT -> "split"
        ToolbarKey.FLOATING -> "floating"
        ToolbarKey.DPAD -> "dpad"
        ToolbarKey.UNDO -> "undo"
        ToolbarKey.REDO -> "redo"
        ToolbarKey.AUTOCORRECT -> "autocorrect"
        ToolbarKey.SETTINGS -> "settings"
        ToolbarKey.EMOJI -> "emoji"
        ToolbarKey.CLIPBOARD -> "clipboard"
        ToolbarKey.VOICE -> "voice"
        ToolbarKey.BUBBLE -> "bubble"
        ToolbarKey.TRANSLATE -> "translate"
        ToolbarKey.MODES -> "modes"
        ToolbarKey.LAYOUTS -> "layouts"
        ToolbarKey.THEMES -> "themes"
        ToolbarKey.LANGUAGES -> "languages"
        ToolbarKey.RESIZE -> "keyboard_size"
        ToolbarKey.INCOGNITO -> "incognito"
        else -> null
    }

    fun swapOrReplaceWithDisplaced(
        currentKeys: List<ToolbarKey>,
        draggedKey: ToolbarKey,
        targetSlotIndex: Int = -1,
        maxIcons: Int = MAX_TOOLBAR_ICONS,
    ): ToolbarSwapResult {
        val cap = maxIcons.coerceAtLeast(1)
        val sanitized = currentKeys
            .filterNot { it == ToolbarKey.MORE_TOOLS }
            .distinct()
            .take(cap)
            .toMutableList()
        if (draggedKey == ToolbarKey.MORE_TOOLS) {
            return ToolbarSwapResult(sanitized, null)
        }
        val existingIndex = sanitized.indexOf(draggedKey)
        if (existingIndex >= 0) {
            if (targetSlotIndex in sanitized.indices && targetSlotIndex != existingIndex) {
                val displaced = sanitized[targetSlotIndex]
                sanitized[targetSlotIndex] = draggedKey
                sanitized[existingIndex] = displaced
            }
            return ToolbarSwapResult(sanitized.take(cap), null)
        }
        if (targetSlotIndex in sanitized.indices) {
            val displaced = sanitized[targetSlotIndex]
            sanitized[targetSlotIndex] = draggedKey
            return ToolbarSwapResult(sanitized.take(cap), displaced)
        }
        if (sanitized.size < cap) {
            sanitized.add(draggedKey)
            return ToolbarSwapResult(sanitized.take(cap), null)
        }
        if (sanitized.isNotEmpty()) {
            val displaced = sanitized[sanitized.lastIndex]
            sanitized[sanitized.lastIndex] = draggedKey
            return ToolbarSwapResult(sanitized.take(cap), displaced)
        }
        return ToolbarSwapResult(listOf(draggedKey), null)
    }

    fun swapOrAppendToToolbar(
        currentKeys: List<ToolbarKey>,
        draggedKey: ToolbarKey,
        targetSlotIndex: Int = -1,
        maxIcons: Int = MAX_TOOLBAR_ICONS,
    ): List<ToolbarKey> =
        swapOrReplaceWithDisplaced(currentKeys, draggedKey, targetSlotIndex, maxIcons).updatedKeys

    fun reorderToolbarKey(
        currentKeys: List<ToolbarKey>,
        draggedKey: ToolbarKey,
        targetSlotIndex: Int,
        maxIcons: Int = MAX_TOOLBAR_ICONS,
    ): List<ToolbarKey> {
        val cap = maxIcons.coerceAtLeast(1)
        val sanitized = currentKeys
            .filterNot { it == ToolbarKey.MORE_TOOLS }
            .distinct()
            .take(cap)
            .toMutableList()
        if (draggedKey == ToolbarKey.MORE_TOOLS) return sanitized
        val fromIndex = sanitized.indexOf(draggedKey)
        if (fromIndex < 0 || sanitized.size <= 1) return sanitized
        val clampedTarget = targetSlotIndex.coerceIn(0, sanitized.lastIndex)
        if (clampedTarget == fromIndex) return sanitized
        sanitized.removeAt(fromIndex)
        sanitized.add(clampedTarget, draggedKey)
        return sanitized.take(cap)
    }

    fun removeFromToolbar(
        currentKeys: List<ToolbarKey>,
        draggedKey: ToolbarKey,
    ): List<ToolbarKey> =
        currentKeys.filterNot { it == draggedKey || it == ToolbarKey.MORE_TOOLS }
}

/**
 * Lightweight in-window touch drag controller hosted by `InputView` for:
 * - Reordering top toolbar keys (`TOOLBAR -> TOOLBAR`) whether the Tools drawer is open or closed
 * - Bidirectional swapping between the overflow Tools drawer and top toolbar (`DRAWER <-> TOOLBAR`)
 * - Free-flowing reordering inside the Tools drawer in both normal paged mode and Edit Tools mode
 */
class ToolbarDragSwapController(
    private val hostRoot: FrameLayout,
    private val stripView: SuggestionStripView?,
    private val drawerView: KeyboardOverflowPanelView?,
) {
    private enum class SourceZone {
        DRAWER,
        TOOLBAR,
    }

    var isDragging: Boolean = false
        private set

    private var activeKey: ToolbarKey? = null
    private var activeDrawerItem: OverflowToolItem? = null
    private var activeDrawerFromIndex: Int = -1
    private var sourceZone: SourceZone = SourceZone.DRAWER
    private var draggedSourceView: View? = null
    private var ghostView: FrameLayout? = null
    private var startRawX: Float = 0f
    private var startRawY: Float = 0f
    private var hasMovedBeyondSlop: Boolean = false
    private val touchSlopPx: Float = ViewConfiguration.get(hostRoot.context).scaledTouchSlop.toFloat()

    fun beginDrawerDrag(key: ToolbarKey, sourceView: View, rawX: Float, rawY: Float) {
        beginDrag(key, null, SourceZone.DRAWER, sourceView, rawX, rawY)
    }

    fun beginDrawerDrag(key: ToolbarKey?, item: OverflowToolItem, sourceView: View, rawX: Float, rawY: Float) {
        beginDrag(key, item, SourceZone.DRAWER, sourceView, rawX, rawY)
    }

    fun beginToolbarDrag(key: ToolbarKey, sourceView: View, rawX: Float, rawY: Float) {
        if (key == ToolbarKey.MORE_TOOLS) return
        beginDrag(key, null, SourceZone.TOOLBAR, sourceView, rawX, rawY)
    }

    private fun beginDrag(
        key: ToolbarKey?,
        drawerItem: OverflowToolItem?,
        origin: SourceZone,
        sourceView: View,
        rawX: Float,
        rawY: Float,
    ) {
        if (origin == SourceZone.TOOLBAR && key == ToolbarKey.MORE_TOOLS) return
        val iconName = key?.name ?: drawerItem?.iconName ?: return
        cancelDrag()

        // Cancel active touch targets (ViewPager2 / ScrollView / pressed button / pending long-press)
        // BEFORE setting isDragging = true so InputView.dispatchTouchEvent routes the cancel down to
        // children cleanly and subsequent MOVE/UP events go directly to this controller.
        val now = SystemClock.uptimeMillis()
        val cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try {
            hostRoot.dispatchTouchEvent(cancelEvent)
        } finally {
            cancelEvent.recycle()
        }

        activeKey = key
        activeDrawerItem = drawerItem
        activeDrawerFromIndex = if (origin == SourceZone.DRAWER && drawerItem != null) {
            drawerView?.indexOfActiveTool(drawerItem.id) ?: -1
        } else {
            -1
        }
        sourceZone = origin
        startRawX = rawX
        startRawY = rawY
        hasMovedBeyondSlop = false
        isDragging = true

        draggedSourceView = sourceView
        sourceView.alpha = SOURCE_DRAG_ALPHA

        val ghost = buildGhostBadge(hostRoot.context, iconName)
        ghostView = ghost
        val sizePx = (44f * hostRoot.resources.displayMetrics.density).toInt()
        hostRoot.addView(ghost, FrameLayout.LayoutParams(sizePx, sizePx))
        positionGhost(ghost, rawX, rawY)
        updateHoverFeedback(rawX, rawY)
    }

    fun onInterceptTouchEvent(event: MotionEvent): Boolean = isDragging

    fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isDragging) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!hasMovedBeyondSlop &&
                    hypot((event.rawX - startRawX).toDouble(), (event.rawY - startRawY).toDouble()) > touchSlopPx
                ) {
                    hasMovedBeyondSlop = true
                }
                ghostView?.let { positionGhost(it, event.rawX, event.rawY) }
                updateHoverFeedback(event.rawX, event.rawY)
                return true
            }
            MotionEvent.ACTION_UP -> {
                handleDrop(event.rawX, event.rawY)
                cancelDrag()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelDrag()
                return true
            }
        }
        return true
    }

    private fun updateHoverFeedback(rawX: Float, rawY: Float) {
        val toolbarVerticalSlopPx = (TOOLBAR_REORDER_VERTICAL_SLOP_DP * hostRoot.resources.displayMetrics.density).toInt()
        if (sourceZone == SourceZone.DRAWER) {
            if (activeKey != null && stripView?.isPointInsideToolbarDropZone(rawX, rawY) == true) {
                drawerView?.cancelDragEdgePaging()
                drawerView?.clearReorderDropHighlight()
                stripView.highlightToolbarDropSlot(rawX, rawY, preferNearest = false)
            } else if (isPointInsideView(drawerView, rawX, rawY)) {
                stripView?.clearToolbarDropHighlight()
                drawerView?.handleDragEdgePaging(rawX, rawY)
                drawerView?.highlightReorderDropSlot(rawX, rawY)
            } else {
                drawerView?.cancelDragEdgePaging()
                stripView?.clearToolbarDropHighlight()
                drawerView?.clearReorderDropHighlight()
            }
        } else {
            if (isPointInsideView(drawerView, rawX, rawY)) {
                stripView?.clearToolbarDropHighlight()
                drawerView?.handleDragEdgePaging(rawX, rawY)
                drawerView?.highlightReorderDropSlot(rawX, rawY)
            } else if (stripView?.isPointInsideToolbarDropZone(rawX, rawY, verticalSlopPx = toolbarVerticalSlopPx) == true) {
                drawerView?.cancelDragEdgePaging()
                drawerView?.clearReorderDropHighlight()
                stripView.highlightToolbarDropSlot(
                    rawX = rawX,
                    rawY = rawY,
                    preferNearest = true,
                    verticalSlopPx = toolbarVerticalSlopPx,
                )
            } else {
                drawerView?.cancelDragEdgePaging()
                stripView?.clearToolbarDropHighlight()
                drawerView?.clearReorderDropHighlight()
            }
        }
    }

    private fun handleDrop(rawX: Float, rawY: Float) {
        val ctx = hostRoot.context
        val key = activeKey
        val toolbarVerticalSlopPx = (TOOLBAR_REORDER_VERTICAL_SLOP_DP * hostRoot.resources.displayMetrics.density).toInt()

        if (sourceZone == SourceZone.DRAWER && key != null && stripView?.isPointInsideToolbarDropZone(rawX, rawY) == true) {
            val current = KeyboardSettingsController.getToolbarKeys(ctx)
            val directHitKey = stripView.resolveToolbarDirectHitSlotKey(rawX)
            val targetSlot = if (directHitKey != null) current.indexOf(directHitKey) else -1
            val swapResult = ToolbarDragSwapHelper.swapOrReplaceWithDisplaced(current, key, targetSlot)
            KeyboardSettingsController.setToolbarKeys(ctx, swapResult.updatedKeys)

            // Perform a true 1-for-1 unified-pool drawer swap for any displaced top-bar tool.
            val outgoingToolId = activeDrawerItem?.id ?: ToolbarDragSwapHelper.toolIdForToolbarKey(key)
            val displacedToolId = swapResult.displacedKey?.let { ToolbarDragSwapHelper.toolIdForToolbarKey(it) }
            if (outgoingToolId != null) {
                OverflowToolsLayoutStore.swapToolAt(
                    context = ctx,
                    outgoingToolId = outgoingToolId,
                    incomingToolId = displacedToolId,
                    fallbackIndex = activeDrawerFromIndex,
                )
            }

            stripView.refreshToolbarKeys()
            drawerView?.refreshTools()
            runCatching { KeyboardSwitcher.getInstance().refreshToolbarKeysInPlace() }
            performDropHaptic()
        } else if (sourceZone == SourceZone.DRAWER && isPointInsideView(drawerView, rawX, rawY)) {
            val fromIndex = activeDrawerFromIndex
            val targetIndex = drawerView?.resolveReorderDropIndex(rawX, rawY) ?: -1
            if (fromIndex >= 0 && targetIndex >= 0 && targetIndex != fromIndex) {
                if (OverflowToolsLayoutStore.reorderTool(ctx, fromIndex, targetIndex)) {
                    drawerView?.refreshTools()
                    performDropHaptic()
                }
            }
        } else if (sourceZone == SourceZone.TOOLBAR && key != null && isPointInsideView(drawerView, rawX, rawY)) {
            val current = KeyboardSettingsController.getToolbarKeys(ctx)
            val updated = ToolbarDragSwapHelper.removeFromToolbar(current, key)
            KeyboardSettingsController.setToolbarKeys(ctx, updated)
            val toolId = ToolbarDragSwapHelper.toolIdForToolbarKey(key)
            if (toolId != null) {
                val dropIndex = drawerView?.resolveInsertDropIndex(rawX, rawY) ?: -1
                OverflowToolsLayoutStore.insertToolAt(ctx, toolId, dropIndex)
            }
            stripView?.refreshToolbarKeys()
            drawerView?.refreshTools()
            runCatching { KeyboardSwitcher.getInstance().refreshToolbarKeysInPlace() }
            performDropHaptic()
        } else if (sourceZone == SourceZone.TOOLBAR && key != null) {
            val drawerVisible = drawerView?.visibility == View.VISIBLE
            if (!hasMovedBeyondSlop && !drawerVisible) {
                stripView?.triggerToolbarKeyLongClickFallback(key)
                return
            }
            if (stripView?.isPointInsideToolbarDropZone(rawX, rawY, verticalSlopPx = toolbarVerticalSlopPx) == true) {
                val current = KeyboardSettingsController.getToolbarKeys(ctx)
                val targetKey = stripView.resolveToolbarNearestSlotKey(rawX)
                val targetSlot = if (targetKey != null) current.indexOf(targetKey) else -1
                if (targetSlot >= 0) {
                    val updated = ToolbarDragSwapHelper.reorderToolbarKey(current, key, targetSlot)
                    if (updated != current) {
                        KeyboardSettingsController.setToolbarKeys(ctx, updated)
                        stripView.refreshToolbarKeys()
                        runCatching { KeyboardSwitcher.getInstance().refreshToolbarKeysInPlace() }
                        performDropHaptic()
                    }
                }
            }
        }
    }

    private fun performDropHaptic() {
        runCatching {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, hostRoot, HapticEvent.KEY_PRESS)
        }
    }

    fun cancelDrag() {
        draggedSourceView?.alpha = 1.0f
        draggedSourceView = null
        isDragging = false
        activeKey = null
        activeDrawerItem = null
        activeDrawerFromIndex = -1
        hasMovedBeyondSlop = false
        stripView?.clearToolbarDropHighlight()
        drawerView?.cancelDragEdgePaging()
        drawerView?.clearReorderDropHighlight()
        ghostView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        ghostView = null
    }

    private fun positionGhost(ghost: View, rawX: Float, rawY: Float) {
        val hostLoc = IntArray(2)
        hostRoot.getLocationOnScreen(hostLoc)
        val size = ghost.layoutParams.width.coerceAtLeast(1)
        ghost.x = (rawX - hostLoc[0] - size * 0.5f)
        ghost.y = (rawY - hostLoc[1] - size * 0.65f)
    }

    private fun isPointInsideView(view: View?, rawX: Float, rawY: Float): Boolean {
        if (view == null || view.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] && rawY <= loc[1] + view.height
    }

    private fun buildGhostBadge(context: Context, iconName: String): FrameLayout {
        val density = context.resources.displayMetrics.density
        val colors = Settings.getValues()?.mColors
        val accent = colors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) ?: 0xFF2563EB.toInt()
        val fill = colors?.getToolbarIconBadgeColor() ?: 0xFF232730.toInt()
        val iconColor = colors?.get(ColorType.TOOL_BAR_KEY) ?: Color.WHITE

        val badge = FrameLayout(context).apply {
            elevation = 10f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), accent)
            }
        }
        val icon = ImageView(context).apply {
            val size = (22f * density).toInt()
            layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val drawable = KeyboardIconsSet.instance.getNewDrawable(iconName, context)
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                iconColor,
                BlendModeCompat.SRC_IN,
            )
            setImageDrawable(drawable)
        }
        badge.addView(icon)
        return badge
    }

    companion object {
        private const val SOURCE_DRAG_ALPHA = 0.35f
        private const val TOOLBAR_REORDER_VERTICAL_SLOP_DP = 12f
    }
}
