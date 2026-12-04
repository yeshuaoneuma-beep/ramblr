// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

/**
 * Status of the primary locale dictionary for the active keyboard subtype.
 */
enum class MainDictStatus {
    UNKNOWN,
    LOADING,
    LOADED,
    MISSING_ASSET,
    INVALID_DICT,
    ERROR,
}

/**
 * Immutable one-way diagnostic snapshot emitted by `:keyboard` for `:app` Settings/diagnostics.
 */
data class KeyboardEngineStatus(
    val jniLoaded: Boolean,
    val jniError: String?,
    val activeLocaleTag: String,
    val activeSubtypeLabel: String,
    val mainDictStatus: MainDictStatus,
    val mainDictError: String?,
    val subDictError: String?,
    val suggestionsEnabledByUser: Boolean,
    val autoCorrectEnabledByUser: Boolean,
    val suggestionsActiveForField: Boolean,
    val autoCorrectActiveForField: Boolean,
    val updatedAtMs: Long,
) {
    /**
     * Formats a concise single-line summary suitable for a Settings footer.
     */
    fun toFooterSummary(): String {
        if (this == UNINITIALIZED ||
            (updatedAtMs == 0L && !jniLoaded && jniError == null && mainDictStatus == MainDictStatus.UNKNOWN)
        ) {
            return "Engine: Not initialized"
        }

        if (!jniLoaded) {
            val detail = jniError?.trim().takeIf { !it.isNullOrEmpty() }
            return if (detail != null) {
                "Engine: Native library unavailable ($detail)"
            } else {
                "Engine: Native library unavailable"
            }
        }

        val parts = mutableListOf<String>()
        parts += when (mainDictStatus) {
            MainDictStatus.LOADED -> "Engine: Ready"
            MainDictStatus.LOADING -> "Engine: Loading"
            MainDictStatus.UNKNOWN,
            MainDictStatus.MISSING_ASSET,
            MainDictStatus.INVALID_DICT,
            MainDictStatus.ERROR -> "Engine: Degraded"
        }

        val label = activeSubtypeLabel.trim()
        val tag = activeLocaleTag.trim()
        when {
            label.isNotEmpty() && tag.isNotEmpty() -> {
                if (label.equals(tag, ignoreCase = true) || label.contains(tag, ignoreCase = true)) {
                    parts += label
                } else {
                    parts += "$label ($tag)"
                }
            }
            label.isNotEmpty() -> parts += label
            tag.isNotEmpty() -> parts += tag
        }

        val dictDetail = mainDictError?.trim().takeIf { !it.isNullOrEmpty() }
        parts += when (mainDictStatus) {
            MainDictStatus.LOADED -> "Dict: Loaded"
            MainDictStatus.LOADING -> "Dict: Loading"
            MainDictStatus.MISSING_ASSET -> "Dict: Missing asset"
            MainDictStatus.INVALID_DICT -> if (dictDetail != null) "Dict: Invalid ($dictDetail)" else "Dict: Invalid"
            MainDictStatus.ERROR -> if (dictDetail != null) "Dict: Error ($dictDetail)" else "Dict: Error"
            MainDictStatus.UNKNOWN -> "Dict: Unknown"
        }

        parts += when {
            !suggestionsEnabledByUser -> "Suggestions: Off"
            !suggestionsActiveForField -> "Suggestions: Paused for field"
            !autoCorrectEnabledByUser -> "Suggestions: On • Auto-correct: Off"
            !autoCorrectActiveForField -> "Suggestions: On • Auto-correct: Paused for field"
            else -> "Suggestions: On • Auto-correct: On"
        }

        val subWarning = subDictError?.trim().takeIf { !it.isNullOrEmpty() }
        if (subWarning != null) {
            parts += "Sub-dict warning: $subWarning"
        }

        return parts.joinToString(" • ")
    }

    private fun isUninitializedState(): Boolean =
        this == UNINITIALIZED ||
            (updatedAtMs == 0L && !jniLoaded && jniError == null && mainDictStatus == MainDictStatus.UNKNOWN)

    /**
     * Formats a concise, human-friendly summary designed to wrap cleanly up to 2 lines
     * in Keyboard Settings without clipping mid-word.
     */
    fun toCompactSummary(): String {
        if (isUninitializedState()) {
            return "Not initialized \u2022 Tap keyboard to start"
        }
        val locale = activeLocaleTag.trim().ifEmpty { activeSubtypeLabel.trim() }.ifEmpty { null }
        if (!jniLoaded) {
            return listOfNotNull("Attention needed", locale, "Native library unavailable")
                .joinToString(" \u2022 ")
        }
        return when (mainDictStatus) {
            MainDictStatus.LOADED -> {
                val detail = when {
                    !suggestionsEnabledByUser -> "Dictionary ready \u2022 Suggestions off"
                    !suggestionsActiveForField -> "Dictionary ready \u2022 Paused for field"
                    else -> "Dictionary & suggestions active"
                }
                listOfNotNull("Ready", locale, detail).joinToString(" \u2022 ")
            }
            MainDictStatus.LOADING -> {
                listOfNotNull("Loading", locale, "Loading dictionary\u2026").joinToString(" \u2022 ")
            }
            MainDictStatus.MISSING_ASSET,
            MainDictStatus.INVALID_DICT,
            MainDictStatus.ERROR,
            MainDictStatus.UNKNOWN -> {
                listOfNotNull("Attention needed", locale, "Dictionary unavailable").joinToString(" \u2022 ")
            }
        }
    }

    /**
     * Short non-interactive pill badge label paired with [toCompactSummary].
     */
    fun toStatusBadgeLabel(): String = when {
        isUninitializedState() -> "Idle"
        !jniLoaded -> "Attention"
        mainDictStatus == MainDictStatus.LOADED -> "Ready"
        mainDictStatus == MainDictStatus.LOADING -> "Loading"
        else -> "Attention"
    }

    companion object {
        val UNINITIALIZED = KeyboardEngineStatus(
            jniLoaded = false,
            jniError = null,
            activeLocaleTag = "",
            activeSubtypeLabel = "",
            mainDictStatus = MainDictStatus.UNKNOWN,
            mainDictError = null,
            subDictError = null,
            suggestionsEnabledByUser = false,
            autoCorrectEnabledByUser = false,
            suggestionsActiveForField = false,
            autoCorrectActiveForField = false,
            updatedAtMs = 0L,
        )
    }
}
