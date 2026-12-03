// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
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
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.ToolbarKey

/**
 * Pure, testable helper for mapping overflow tool IDs to [ToolbarKey]s and mutating toolbar lists
 * during in-window drag-to-swap customization.
 */
object ToolbarDragSwapHelper {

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
        else -> null
    }

    fun swapOrAppendToToolbar(
        currentKeys: List<ToolbarKey>,
        draggedKey: ToolbarKey,
        targetSlotIndex: Int = -1,
    ): List<ToolbarKey> {
        if (draggedKey == ToolbarKey.MORE_TOOLS) return currentKeys.filterNot { it == ToolbarKey.MORE_TOOLS }
        val sanitized = currentKeys.filterNot { it == ToolbarKey.MORE_TOOLS }.distinct().toMutableList()
        val existingIndex = sanitized.indexOf(draggedKey)
        if (existingIndex >= 0) {
            if (targetSlotIndex in sanitized.indices && targetSlotIndex != existingIndex) {
                val displaced = sanitized[targetSlotIndex]
                sanitized[targetSlotIndex] = draggedKey
                sanitized[existingIndex] = displaced
            }
            return sanitized.take(MAX_TOOLBAR_ICONS)
        }
        if (targetSlotIndex in sanitized.indices) {
            sanitized[targetSlotIndex] = draggedKey
        } else if (sanitized.size < MAX_TOOLBAR_ICONS) {
            sanitized.add(draggedKey)
        } else if (sanitized.isNotEmpty()) {
            sanitized[sanitized.lastIndex] = draggedKey
        }
        return sanitized.take(MAX_TOOLBAR_ICONS)
    }

    fun removeFromToolbar(
        currentKeys: List<ToolbarKey>,
        draggedKey: ToolbarKey,
    ): List<ToolbarKey> =
        currentKeys.filterNot { it == draggedKey || it == ToolbarKey.MORE_TOOLS }
}

/**
 * Lightweight in-window touch-intercept drag controller hosted by `InputView` for swapping tools
 * between `KeyboardOverflowPanelView` and `SuggestionStripView` without cross-window `startDragAndDrop`.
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
    private var ghostView: FrameLayout? = null

    fun beginDrawerDrag(key: ToolbarKey, sourceView: View, rawX: Float, rawY: Float) {
        beginDrag(key, null, SourceZone.DRAWER, sourceView, rawX, rawY)
    }

    fun beginDrawerDrag(key: ToolbarKey?, item: OverflowToolItem, sourceView: View, rawX: Float, rawY: Float) {
        beginDrag(key, item, SourceZone.DRAWER, sourceView, rawX, rawY)
    }

    fun beginToolbarDrag(key: ToolbarKey, sourceView: View, rawX: Float, rawY: Float) {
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
        cancelDrag()
        activeKey = key
        activeDrawerItem = drawerItem
        activeDrawerFromIndex = if (origin == SourceZone.DRAWER && drawerItem != null) {
            drawerView?.indexOfActiveTool(drawerItem.id) ?: -1
        } else {
            -1
        }
        sourceZone = origin
        isDragging = true
        val iconName = key?.name ?: drawerItem?.iconName ?: return
        val ghost = buildGhostBadge(hostRoot.context, iconName)
        ghostView = ghost
        val sizePx = (44f * hostRoot.resources.displayMetrics.density).toInt()
        hostRoot.addView(ghost, FrameLayout.LayoutParams(sizePx, sizePx))
        positionGhost(ghost, rawX, rawY)
        updateHoverFeedback(rawX, rawY)
        sourceView.parent?.requestDisallowInterceptTouchEvent(true)
    }

    fun onInterceptTouchEvent(event: MotionEvent): Boolean = isDragging

    fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isDragging) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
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
        if (sourceZone == SourceZone.DRAWER) {
            if (activeKey != null && stripView?.isPointInsideToolbarDropZone(rawX, rawY) == true) {
                drawerView?.clearReorderDropHighlight()
                stripView.highlightToolbarDropSlot(rawX, rawY)
            } else if (drawerView?.isToolsEditMode == true && isPointInsideView(drawerView, rawX, rawY)) {
                stripView?.clearToolbarDropHighlight()
                drawerView.highlightReorderDropSlot(rawX, rawY)
            } else {
                stripView?.clearToolbarDropHighlight()
                drawerView?.clearReorderDropHighlight()
            }
        } else {
            stripView?.clearToolbarDropHighlight()
            drawerView?.clearReorderDropHighlight()
        }
    }

    private fun handleDrop(rawX: Float, rawY: Float) {
        val ctx = hostRoot.context
        val key = activeKey
        if (sourceZone == SourceZone.DRAWER && key != null && stripView?.isPointInsideToolbarDropZone(rawX, rawY) == true) {
            val current = KeyboardSettingsController.getToolbarKeys(ctx)
            val targetSlot = stripView.resolveToolbarDropSlotIndex(rawX)
            val updated = ToolbarDragSwapHelper.swapOrAppendToToolbar(current, key, targetSlot)
            KeyboardSettingsController.setToolbarKeys(ctx, updated)
            runCatching { KeyboardSwitcher.getInstance().refreshToolbarKeysInPlace() }
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, hostRoot, HapticEvent.KEY_PRESS)
        } else if (sourceZone == SourceZone.DRAWER && drawerView?.isToolsEditMode == true && isPointInsideView(drawerView, rawX, rawY)) {
            val fromIndex = activeDrawerFromIndex
            val targetIndex = drawerView.resolveReorderDropIndex(rawX, rawY)
            if (fromIndex >= 0 && targetIndex >= 0 && targetIndex != fromIndex) {
                if (OverflowToolsLayoutStore.reorderTool(ctx, fromIndex, targetIndex)) {
                    drawerView.refreshTools()
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, hostRoot, HapticEvent.KEY_PRESS)
                }
            }
        } else if (sourceZone == SourceZone.TOOLBAR && key != null && isPointInsideView(drawerView, rawX, rawY)) {
            val current = KeyboardSettingsController.getToolbarKeys(ctx)
            val updated = ToolbarDragSwapHelper.removeFromToolbar(current, key)
            KeyboardSettingsController.setToolbarKeys(ctx, updated)
            runCatching { KeyboardSwitcher.getInstance().refreshToolbarKeysInPlace() }
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, hostRoot, HapticEvent.KEY_PRESS)
        }
    }

    fun cancelDrag() {
        isDragging = false
        activeKey = null
        activeDrawerItem = null
        activeDrawerFromIndex = -1
        stripView?.clearToolbarDropHighlight()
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
}
