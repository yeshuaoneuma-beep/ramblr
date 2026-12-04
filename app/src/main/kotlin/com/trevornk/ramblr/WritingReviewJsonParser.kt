// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.trevornk.ramblr

import com.yeshua.rhemacadence.keyboard.WritingSuggestion
import com.yeshua.rhemacadence.keyboard.WritingSuggestionCategory
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

sealed class WritingReviewParseResult {
    data class Parsed(val suggestions: List<WritingSuggestion>) : WritingReviewParseResult()
    object InvalidFormat : WritingReviewParseResult()
}

/**
 * Pure Kotlin parser & offset grounder for structured cloud writing-review JSON responses.
 * Zero Android dependencies, zero reflection, zero logging.
 */
object WritingReviewJsonParser {
    const val MAX_SUGGESTIONS = 8
    const val MAX_REASON_CHARS = 80

    private const val MODEL_OFFSET_TOLERANCE = 4
    private val WHITESPACE_REGEX = Regex("\\s+")

    private data class GroundedCandidate(
        val startOffset: Int,
        val endOffset: Int,
        val originalText: String,
        val replacementText: String,
        val category: WritingSuggestionCategory,
        val reason: String,
    )

    fun parse(sourceText: String, rawResponse: String): WritingReviewParseResult {
        val cleaned = stripCodeFences(rawResponse)
        if (cleaned.isEmpty()) return WritingReviewParseResult.InvalidFormat

        val jsonArray = extractSuggestionsArray(cleaned) ?: return WritingReviewParseResult.InvalidFormat
        if (sourceText.isEmpty()) {
            return WritingReviewParseResult.Parsed(emptyList())
        }

        val accepted = mutableListOf<GroundedCandidate>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val original = readNonBlankString(obj, "original", "originalText") ?: continue
            val replacement = readNonBlankString(obj, "replacement", "replacementText", "suggestion") ?: continue
            if (original == replacement) continue

            val modelStart = readOptionalNonNegativeInt(obj, "startOffset")
            val start = groundOffset(sourceText, original, modelStart, accepted) ?: continue
            val end = start + original.length
            if (end > sourceText.length) continue
            if (overlapsAny(start, end, accepted)) continue

            val category = normalizeCategory(obj.optString("category", ""))
            val reason = normalizeReason(obj.optString("reason", ""), category)
            accepted.add(
                GroundedCandidate(
                    startOffset = start,
                    endOffset = end,
                    originalText = original,
                    replacementText = replacement,
                    category = category,
                    reason = reason,
                ),
            )
        }

        val sorted = accepted
            .sortedBy { it.startOffset }
            .take(MAX_SUGGESTIONS)
            .mapIndexed { idx, item ->
                WritingSuggestion(
                    id = "s_${idx}_${item.startOffset}_${item.endOffset}",
                    startOffset = item.startOffset,
                    endOffset = item.endOffset,
                    originalText = item.originalText,
                    replacementText = item.replacementText,
                    category = item.category,
                    reason = item.reason,
                )
            }

        return WritingReviewParseResult.Parsed(sorted)
    }

    private fun stripCodeFences(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            val firstNewline = text.indexOf('\n')
            if (firstNewline >= 0) {
                text = text.substring(firstNewline + 1)
            } else {
                text = text.removePrefix("```")
            }
            text = text.trimEnd()
            if (text.endsWith("```")) {
                text = text.substring(0, text.length - 3)
            }
            text = text.trim()
        }
        return text
    }

    private fun extractSuggestionsArray(cleaned: String): JSONArray? {
        if (cleaned.startsWith("[")) {
            return try {
                JSONArray(cleaned)
            } catch (_: Throwable) {
                null
            }
        }
        if (cleaned.startsWith("{")) {
            val obj = try {
                JSONObject(cleaned)
            } catch (_: Throwable) {
                return null
            }
            val keys = arrayOf("suggestions", "edits", "issues")
            for (key in keys) {
                val arr = obj.optJSONArray(key)
                if (arr != null) return arr
            }
        }
        return null
    }

    private fun readNonBlankString(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.opt(key) as? String ?: continue
            if (value.isNotBlank()) return value
        }
        return null
    }

    private fun readOptionalNonNegativeInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key) ?: return null
        val parsed = when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        } ?: return null
        return if (parsed >= 0) parsed else null
    }

    private fun groundOffset(
        sourceText: String,
        original: String,
        modelStart: Int?,
        accepted: List<GroundedCandidate>,
    ): Int? {
        // 1. Direct exact modelStart verification if valid and non-overlapping.
        if (modelStart != null &&
            modelStart >= 0 &&
            modelStart + original.length <= sourceText.length &&
            sourceText.startsWith(original, modelStart) &&
            isBoundaryCompatible(sourceText, modelStart, original) &&
            !overlapsAny(modelStart, modelStart + original.length, accepted)
        ) {
            return modelStart
        }

        // 2. Find all exact occurrences in sourceText, enforcing word boundaries for alphanumeric spans.
        val allMatches = mutableListOf<Int>()
        val wholeWordMatches = mutableListOf<Int>()
        var searchFrom = 0
        while (searchFrom <= sourceText.length - original.length) {
            val idx = sourceText.indexOf(original, searchFrom)
            if (idx < 0) break
            allMatches.add(idx)
            if (isBoundaryCompatible(sourceText, idx, original)) {
                wholeWordMatches.add(idx)
            }
            searchFrom = idx + 1
        }

        val requiresWholeWord = original.first().isLetterOrDigit() && original.last().isLetterOrDigit()
        val candidates = if (requiresWholeWord) {
            wholeWordMatches
        } else if (wholeWordMatches.isNotEmpty()) {
            wholeWordMatches
        } else {
            allMatches
        }

        if (candidates.isEmpty()) return null

        // 3. Single unambiguous match.
        if (candidates.size == 1) {
            val only = candidates[0]
            return if (!overlapsAny(only, only + original.length, accepted)) only else null
        }

        // 4. Multiple matches: accept ONLY if modelStart uniquely identifies one within +/- 4 chars.
        if (modelStart != null) {
            val nearby = candidates.filter { abs(it - modelStart) <= MODEL_OFFSET_TOLERANCE }
            if (nearby.size == 1) {
                val chosen = nearby[0]
                return if (!overlapsAny(chosen, chosen + original.length, accepted)) chosen else null
            }
        }

        return null
    }

    private fun isBoundaryCompatible(sourceText: String, start: Int, original: String): Boolean {
        val end = start + original.length
        if (original.first().isLetterOrDigit() && start > 0 && sourceText[start - 1].isLetterOrDigit()) {
            return false
        }
        if (original.last().isLetterOrDigit() && end < sourceText.length && sourceText[end].isLetterOrDigit()) {
            return false
        }
        return true
    }

    private fun overlapsAny(start: Int, end: Int, accepted: List<GroundedCandidate>): Boolean =
        accepted.any { start < it.endOffset && end > it.startOffset }

    private fun normalizeCategory(raw: String): WritingSuggestionCategory =
        when (raw.trim().uppercase()) {
            "CORRECTNESS", "GRAMMAR", "SPELLING", "TYPO" -> WritingSuggestionCategory.CORRECTNESS
            "CLARITY", "CONCISENESS", "WORDING", "STYLE" -> WritingSuggestionCategory.CLARITY
            "PUNCTUATION", "CAPITALIZATION" -> WritingSuggestionCategory.PUNCTUATION
            "TONE", "FORMALITY", "POLITENESS" -> WritingSuggestionCategory.TONE
            else -> WritingSuggestionCategory.CLARITY
        }

    private fun normalizeReason(raw: String, category: WritingSuggestionCategory): String {
        val collapsed = raw.trim().replace(WHITESPACE_REGEX, " ")
        if (collapsed.isEmpty()) {
            return when (category) {
                WritingSuggestionCategory.CORRECTNESS -> "Fix spelling or grammar"
                WritingSuggestionCategory.CLARITY -> "Improve clarity"
                WritingSuggestionCategory.PUNCTUATION -> "Fix punctuation or capitalization"
                WritingSuggestionCategory.TONE -> "Refine tone"
            }
        }
        if (collapsed.length <= MAX_REASON_CHARS) {
            return collapsed
        }
        return collapsed.take(MAX_REASON_CHARS - 1).trimEnd() + "…"
    }
}
