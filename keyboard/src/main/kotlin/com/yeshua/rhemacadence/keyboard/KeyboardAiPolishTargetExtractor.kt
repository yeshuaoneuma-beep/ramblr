// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

/**
 * Pure, unit-testable target-text extractor for 1-tap Keyboard AI Polish.
 *
 * Rules:
 * - Non-blank selection -> [PolishTarget.Selection] with exact [selectedText].
 * - Otherwise inspects [textBeforeCursor] (up to [MAX_BEFORE_CURSOR_CHARS]) +
 *   [textAfterCursor] (up to [MAX_AFTER_CURSOR_CHARS]):
 *   - Blank -> `null`
 *   - Total trimmed length <= [FULL_SURROUNDING_THRESHOLD] (400) -> targets entire trimmed content,
 *     preserving outer whitespace with exact [PolishTarget.Surrounding.deleteBeforeCount] /
 *     [PolishTarget.Surrounding.deleteAfterCount].
 *   - Longer -> extracts the current paragraph (or enclosing sentence if the paragraph exceeds
 *     [MAX_EXTRACTED_CHARS] = 600 chars) bounded to <= [MAX_EXTRACTED_CHARS] with exact
 *     delete counts spanning the cursor.
 */
sealed class PolishTarget {
    abstract val originalText: String

    data class Selection(
        override val originalText: String,
    ) : PolishTarget()

    data class Surrounding(
        override val originalText: String,
        val deleteBeforeCount: Int,
        val deleteAfterCount: Int,
        val leadingWhitespace: String = "",
        val trailingWhitespace: String = "",
    ) : PolishTarget() {
        /** Exact raw editor span covered by [cursor - deleteBeforeCount, cursor + deleteAfterCount). */
        val expectedSpanText: String
            get() = leadingWhitespace + originalText + trailingWhitespace

        /** Formats polished text while preserving any outer whitespace captured across the cursor. */
        fun formatReplacement(polishedText: String): String =
            leadingWhitespace + polishedText + trailingWhitespace
    }
}

object KeyboardAiPolishTargetExtractor {
    const val MAX_BEFORE_CURSOR_CHARS = 1000
    const val MAX_AFTER_CURSOR_CHARS = 500
    const val FULL_SURROUNDING_THRESHOLD = 400
    const val MAX_EXTRACTED_CHARS = 600

    fun extract(
        selectedText: CharSequence?,
        textBeforeCursor: CharSequence?,
        textAfterCursor: CharSequence?,
    ): PolishTarget? {
        if (!selectedText.isNullOrBlank()) {
            return PolishTarget.Selection(originalText = selectedText.toString())
        }

        val rawBefore = textBeforeCursor?.toString().orEmpty()
        val before = if (rawBefore.length > MAX_BEFORE_CURSOR_CHARS) {
            rawBefore.takeLast(MAX_BEFORE_CURSOR_CHARS)
        } else {
            rawBefore
        }

        val rawAfter = textAfterCursor?.toString().orEmpty()
        val after = if (rawAfter.length > MAX_AFTER_CURSOR_CHARS) {
            rawAfter.take(MAX_AFTER_CURSOR_CHARS)
        } else {
            rawAfter
        }

        val combined = before + after
        if (combined.isBlank()) return null

        val cursor = before.length
        val fullRange = trimBounds(combined, 0, combined.length) ?: return null
        val fullTrimLen = fullRange.second - fullRange.first

        val targetRange = if (fullTrimLen <= FULL_SURROUNDING_THRESHOLD) {
            fullRange
        } else {
            extractParagraphOrSentence(combined, cursor) ?: fullRange
        }

        val targetStart = targetRange.first
        val targetEnd = targetRange.second
        if (targetEnd <= targetStart) return null

        // Surrounding deletion always spans a contiguous range containing `cursor`.
        val spanStart = minOf(targetStart, cursor)
        val spanEnd = maxOf(targetEnd, cursor)

        return PolishTarget.Surrounding(
            originalText = combined.substring(targetStart, targetEnd),
            deleteBeforeCount = cursor - spanStart,
            deleteAfterCount = spanEnd - cursor,
            leadingWhitespace = combined.substring(spanStart, targetStart),
            trailingWhitespace = combined.substring(targetEnd, spanEnd),
        )
    }

    private fun extractParagraphOrSentence(text: String, cursor: Int): Pair<Int, Int>? {
        val paraBounds = findEnclosingOrNearestParagraph(text, cursor) ?: return null
        val pStart = paraBounds.first
        val pEnd = paraBounds.second
        if (pEnd - pStart <= MAX_EXTRACTED_CHARS) {
            return paraBounds
        }

        val relCursor = cursor.coerceIn(pStart, pEnd)
        val sentenceBounds = findEnclosingSentence(text, pStart, pEnd, relCursor)
        if (sentenceBounds != null && sentenceBounds.second - sentenceBounds.first <= MAX_EXTRACTED_CHARS) {
            return sentenceBounds
        }

        val windowSource = sentenceBounds ?: paraBounds
        return clampToWindow(text, windowSource.first, windowSource.second, relCursor)
    }

    private fun findEnclosingOrNearestParagraph(text: String, cursor: Int): Pair<Int, Int>? {
        val lineStart = if (cursor <= 0) {
            0
        } else {
            val prevNl = text.lastIndexOf('\n', cursor - 1)
            if (prevNl < 0) 0 else prevNl + 1
        }
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }

        trimBounds(text, lineStart, lineEnd)?.let { return it }

        // Cursor sits on a blank line: prefer the nearest non-blank paragraph before cursor.
        var searchEnd = (lineStart - 1).coerceAtLeast(0)
        while (searchEnd > 0) {
            val prevNl = text.lastIndexOf('\n', searchEnd - 1)
            val prevStart = if (prevNl < 0) 0 else prevNl + 1
            trimBounds(text, prevStart, searchEnd)?.let { return it }
            searchEnd = prevStart - 1
        }

        // Otherwise take the nearest non-blank paragraph after cursor.
        var searchStart = (lineEnd + 1).coerceAtMost(text.length)
        while (searchStart < text.length) {
            val nextNl = text.indexOf('\n', searchStart).let { if (it < 0) text.length else it }
            trimBounds(text, searchStart, nextNl)?.let { return it }
            searchStart = nextNl + 1
        }

        return null
    }

    private fun findEnclosingSentence(
        text: String,
        pStart: Int,
        pEnd: Int,
        relCursor: Int,
    ): Pair<Int, Int>? {
        val sentences = ArrayList<Pair<Int, Int>>()
        var segStart = pStart
        var i = pStart
        while (i < pEnd) {
            val ch = text[i]
            if (ch == '.' || ch == '!' || ch == '?') {
                var end = i + 1
                while (end < pEnd && (text[end] == '.' || text[end] == '!' || text[end] == '?' ||
                        text[end] == '"' || text[end] == '\'' || text[end] == ')')
                ) {
                    end++
                }
                if (end == pEnd || text[end].isWhitespace()) {
                    trimBounds(text, segStart, end)?.let { sentences.add(it) }
                    segStart = end
                    i = end
                    continue
                }
            }
            i++
        }
        if (segStart < pEnd) {
            trimBounds(text, segStart, pEnd)?.let { sentences.add(it) }
        }
        if (sentences.isEmpty()) return null

        // Exact hit: cursor inside or directly on the boundary of a sentence.
        for (bounds in sentences) {
            if (relCursor >= bounds.first && relCursor <= bounds.second) {
                return bounds
            }
        }

        // Cursor sits in whitespace between sentences: prefer the preceding sentence if present.
        var preceding: Pair<Int, Int>? = null
        for (bounds in sentences) {
            if (bounds.second <= relCursor) {
                preceding = bounds
            } else {
                break
            }
        }
        return preceding ?: sentences.first()
    }

    private fun clampToWindow(
        text: String,
        rangeStart: Int,
        rangeEnd: Int,
        relCursor: Int,
    ): Pair<Int, Int>? {
        if (rangeEnd - rangeStart <= MAX_EXTRACTED_CHARS) {
            return trimBounds(text, rangeStart, rangeEnd)
        }
        val clampedCursor = relCursor.coerceIn(rangeStart, rangeEnd)
        val maxStart = (rangeEnd - MAX_EXTRACTED_CHARS).coerceAtLeast(rangeStart)
        var winStart = (clampedCursor - MAX_EXTRACTED_CHARS / 2).coerceIn(rangeStart, maxStart)
        var winEnd = (winStart + MAX_EXTRACTED_CHARS).coerceAtMost(rangeEnd)

        // Snap start forward to a word boundary without moving past cursor.
        if (winStart > rangeStart && !text[winStart - 1].isWhitespace() && !text[winStart].isWhitespace()) {
            var s = winStart
            while (s < clampedCursor && !text[s].isWhitespace()) s++
            while (s < clampedCursor && text[s].isWhitespace()) s++
            if (s < winEnd) winStart = s
        }

        // Snap end backward to a word boundary without moving before cursor.
        if (winEnd < rangeEnd && !text[winEnd - 1].isWhitespace() && !text[winEnd].isWhitespace()) {
            var e = winEnd
            while (e > clampedCursor && !text[e - 1].isWhitespace()) e--
            while (e > clampedCursor && text[e - 1].isWhitespace()) e--
            if (e > winStart) winEnd = e
        }

        return trimBounds(text, winStart, winEnd)
            ?: trimBounds(text, clampedCursor.coerceAtMost(rangeEnd - 1), (clampedCursor + MAX_EXTRACTED_CHARS).coerceAtMost(rangeEnd))
    }

    private fun trimBounds(text: String, start: Int, end: Int): Pair<Int, Int>? {
        var s = start.coerceIn(0, text.length)
        var e = end.coerceIn(s, text.length)
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        return if (s < e) s to e else null
    }
}
