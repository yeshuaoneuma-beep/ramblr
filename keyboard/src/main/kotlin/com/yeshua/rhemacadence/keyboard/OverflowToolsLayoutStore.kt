// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils

/**
 * Pure, unit-testable persistence store for user-customized Tools drawer layout
 * (active order, hidden/available tools, non-removable Settings lock, and default reset).
 *
 * Persisted in `Settings.PREF_OVERFLOW_TOOLS_ORDER` (excluded from `Settings.reloadOnChanged`
 * so inline drawer edits never tear down the IME).
 */
object OverflowToolsLayoutStore {

    const val LOCKED_TOOL_ID = "settings"

    private const val SECTION_SEPARATOR = "|"
    private const val HIDDEN_PREFIX = "hidden:"
    private const val ID_SEPARATOR = ","

    data class ResolvedDrawerTools(
        val activeTools: List<OverflowToolItem>,
        val hiddenTools: List<OverflowToolItem>,
    )

    private fun prefs(context: Context): SharedPreferences =
        DeviceProtectedUtils.getSharedPreferences(context)

    fun isRemovable(toolId: String): Boolean = toolId != LOCKED_TOOL_ID

    fun resolve(
        context: Context,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): ResolvedDrawerTools {
        val raw = prefs(context).getString(
            Settings.PREF_OVERFLOW_TOOLS_ORDER,
            Defaults.PREF_OVERFLOW_TOOLS_ORDER,
        )
        return resolveFromSerialized(raw, allTools, extraCatalogTools)
    }

    fun getActiveTools(
        context: Context,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): List<OverflowToolItem> = resolve(context, allTools, extraCatalogTools).activeTools

    fun getHiddenTools(
        context: Context,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): List<OverflowToolItem> = resolve(context, allTools, extraCatalogTools).hiddenTools

    fun resolveFromSerialized(
        serialized: String?,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): ResolvedDrawerTools {
        if (allTools.isEmpty() && extraCatalogTools.isEmpty()) {
            return ResolvedDrawerTools(emptyList(), emptyList())
        }
        val trimmed = serialized?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return ResolvedDrawerTools(activeTools = allTools, hiddenTools = emptyList())
        }

        val byId = LinkedHashMap<String, OverflowToolItem>(allTools.size + extraCatalogTools.size)
        for (tool in extraCatalogTools) {
            byId[tool.id] = tool
        }
        for (tool in allTools) {
            byId[tool.id] = tool
        }
        val activeIds = LinkedHashSet<String>()
        val hiddenIds = LinkedHashSet<String>()

        val hasSectionSep = trimmed.contains(SECTION_SEPARATOR)
        if (hasSectionSep) {
            val parts = trimmed.split(SECTION_SEPARATOR, limit = 2)
            parts[0].split(ID_SEPARATOR).forEach { rawId ->
                val id = rawId.trim()
                if (id.isNotEmpty() && id in byId) {
                    activeIds.add(id)
                }
            }
            val hiddenPart = parts.getOrNull(1).orEmpty().removePrefix(HIDDEN_PREFIX)
            hiddenPart.split(ID_SEPARATOR).forEach { rawId ->
                val id = rawId.trim()
                if (id.isNotEmpty() && id in byId && isRemovable(id) && id !in activeIds) {
                    hiddenIds.add(id)
                }
            }
            // Any newly registered default/extension tool not yet present in saved state stays active.
            // Extra toolbar-origin catalog tools are NOT auto-added unless explicitly persisted.
            for (tool in allTools) {
                if (tool.id !in activeIds && tool.id !in hiddenIds) {
                    activeIds.add(tool.id)
                }
            }
        } else {
            trimmed.split(ID_SEPARATOR).forEach { rawId ->
                val id = rawId.trim()
                if (id.isNotEmpty() && id in byId) {
                    activeIds.add(id)
                }
            }
            for (tool in allTools) {
                if (tool.id !in activeIds && isRemovable(tool.id)) {
                    hiddenIds.add(tool.id)
                }
            }
        }

        // Guarantee non-removable Settings tool is always active so user can never lock themselves out.
        if (LOCKED_TOOL_ID in byId && LOCKED_TOOL_ID !in activeIds) {
            hiddenIds.remove(LOCKED_TOOL_ID)
            activeIds.add(LOCKED_TOOL_ID)
        }

        val activeList = activeIds.mapNotNull { byId[it] }
        val hiddenList = hiddenIds.mapNotNull { byId[it] }
        return ResolvedDrawerTools(activeTools = activeList, hiddenTools = hiddenList)
    }

    fun serialize(activeIds: List<String>, hiddenIds: List<String>): String {
        val cleanActive = activeIds.distinct()
        val activeSet = cleanActive.toSet()
        val cleanHidden = hiddenIds.filter { isRemovable(it) && it !in activeSet }.distinct()
        return cleanActive.joinToString(ID_SEPARATOR) +
            SECTION_SEPARATOR + HIDDEN_PREFIX +
            cleanHidden.joinToString(ID_SEPARATOR)
    }

    fun removeTool(
        context: Context,
        toolId: String,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): Boolean {
        if (!isRemovable(toolId)) return false
        val current = resolve(context, allTools, extraCatalogTools)
        if (current.activeTools.none { it.id == toolId }) return false
        val nextActive = current.activeTools.map { it.id }.filterNot { it == toolId }
        val nextHidden = (current.hiddenTools.map { it.id } + toolId).distinct()
        save(context, nextActive, nextHidden)
        return true
    }

    fun addTool(
        context: Context,
        toolId: String,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): Boolean {
        val current = resolve(context, allTools, extraCatalogTools)
        if (current.activeTools.any { it.id == toolId }) return false
        val known = allTools.any { it.id == toolId } || extraCatalogTools.any { it.id == toolId }
        if (!known) return false
        val nextActive = current.activeTools.map { it.id } + toolId
        val nextHidden = current.hiddenTools.map { it.id }.filterNot { it == toolId }
        save(context, nextActive, nextHidden)
        return true
    }

    fun insertToolAt(
        context: Context,
        toolId: String,
        targetIndex: Int = -1,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): Boolean {
        val known = allTools.any { it.id == toolId } || extraCatalogTools.any { it.id == toolId }
        if (!known) return false
        val current = resolve(context, allTools, extraCatalogTools)
        val activeIds = current.activeTools.map { it.id }.toMutableList()
        val hiddenIds = current.hiddenTools.map { it.id }.filterNot { it == toolId }
        val existingIdx = activeIds.indexOf(toolId)
        if (existingIdx >= 0) {
            if (targetIndex >= 0) {
                activeIds.removeAt(existingIdx)
                val clamped = targetIndex.coerceIn(0, activeIds.size)
                activeIds.add(clamped, toolId)
            }
        } else {
            if (targetIndex in 0..activeIds.size) {
                activeIds.add(targetIndex, toolId)
            } else {
                activeIds.add(toolId)
            }
        }
        save(context, activeIds, hiddenIds)
        return true
    }

    fun removeToolbarOriginTool(
        context: Context,
        toolId: String,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): Boolean {
        val isToolbarOriginOnly = extraCatalogTools.any { it.id == toolId } &&
            allTools.none { it.id == toolId }
        if (!isToolbarOriginOnly) return false
        val current = resolve(context, allTools, extraCatalogTools)
        val inActive = current.activeTools.any { it.id == toolId }
        val inHidden = current.hiddenTools.any { it.id == toolId }
        if (!inActive && !inHidden) return false
        val nextActive = current.activeTools.map { it.id }.filterNot { it == toolId }
        val nextHidden = current.hiddenTools.map { it.id }.filterNot { it == toolId }
        save(context, nextActive, nextHidden)
        return true
    }

    fun reorderTool(
        context: Context,
        fromIndex: Int,
        toIndex: Int,
        allTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getAllTools(),
        extraCatalogTools: List<OverflowToolItem> = KeyboardOverflowToolsRegistry.getToolbarOriginTools(),
    ): Boolean {
        val current = resolve(context, allTools, extraCatalogTools)
        val activeIds = current.activeTools.map { it.id }.toMutableList()
        if (fromIndex !in activeIds.indices || toIndex !in activeIds.indices || fromIndex == toIndex) {
            return false
        }
        val moved = activeIds.removeAt(fromIndex)
        activeIds.add(toIndex, moved)
        save(context, activeIds, current.hiddenTools.map { it.id })
        return true
    }

    fun resetToDefaults(context: Context) {
        prefs(context).edit {
            putString(Settings.PREF_OVERFLOW_TOOLS_ORDER, Defaults.PREF_OVERFLOW_TOOLS_ORDER)
            putString(Settings.PREF_TOOLBAR_KEYS, Defaults.PREF_TOOLBAR_KEYS)
        }
    }

    private fun save(context: Context, activeIds: List<String>, hiddenIds: List<String>) {
        prefs(context).edit {
            putString(Settings.PREF_OVERFLOW_TOOLS_ORDER, serialize(activeIds, hiddenIds))
        }
    }
}
