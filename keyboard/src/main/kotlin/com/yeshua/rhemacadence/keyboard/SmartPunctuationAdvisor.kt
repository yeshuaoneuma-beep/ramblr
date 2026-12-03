// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.utils.InputTypeUtils
import java.util.Locale

/**
 * Pure, zero-I/O, <0.1ms advisor for 1-tap opt-in smart '?' and quick punctuation suggestions
 * when the user finishes typing an English interrogative clause.
 *
 * Strictly gated OFF in sensitive/password/PIN/OTP/no-learning editors and URL/URI/email/number/phone fields.
 * Never enables auto-correction (`mWillAutoCorrect` is always `false`).
 */
object SmartPunctuationAdvisor {

    const val MAX_CLAUSE_LOOKBACK_CHARS = 120

    private val SMART_PUNCTUATION_CHARS = charArrayOf('?', '!', '.', ',')
    private val TERMINAL_OR_CLAUSE_END_PUNCT = setOf('.', '?', '!', ',', ';', ':')
    private val SENTENCE_BOUNDARY_CHARS = charArrayOf('.', '?', '!', '\n', '\r', ';')

    private val WH_STARTERS = setOf(
        "what", "where", "when", "why", "who", "whom", "whose", "which", "how",
        "what's", "whats", "where's", "wheres", "who's", "whos", "how's", "hows",
        "when's", "whens", "why's", "whys",
    )

    private val AUX_STARTERS = setOf(
        "are", "is", "was", "were",
        "do", "does", "did",
        "can", "could",
        "will", "would",
        "shall", "should",
        "have", "has", "had",
        "may", "might",
        "aren't", "arent",
        "isn't", "isnt",
        "wasn't", "wasnt",
        "weren't", "werent",
        "don't", "dont",
        "doesn't", "doesnt",
        "didn't", "didnt",
        "won't", "wont",
        "can't", "cant",
        "couldn't", "couldnt",
        "wouldn't", "wouldnt",
        "shouldn't", "shouldnt",
        "haven't", "havent",
        "hasn't", "hasnt",
        "hadn't", "hadnt",
    )

    private val QUESTION_TAGS = setOf("right", "huh", "eh")

    @JvmStatic
    fun isAllowedForEditor(editorInfo: EditorInfo?): Boolean {
        if (editorInfo == null) return false
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(editorInfo)) return false

        val inputType = editorInfo.inputType
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        if (inputClass == InputType.TYPE_CLASS_NUMBER ||
            inputClass == InputType.TYPE_CLASS_PHONE ||
            inputClass == InputType.TYPE_CLASS_DATETIME
        ) {
            return false
        }
        if (inputType != InputType.TYPE_NULL && inputClass != InputType.TYPE_CLASS_TEXT) {
            return false
        }
        if (InputTypeUtils.isUriOrEmailType(inputType)) {
            return false
        }
        if (inputClass == InputType.TYPE_CLASS_TEXT) {
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (variation == InputType.TYPE_TEXT_VARIATION_URI ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_FILTER
            ) {
                return false
            }
        }
        return true
    }

    /**
     * Extracts the active pre-cursor clause (up to the last 120 chars after the latest sentence boundary).
     * Returns empty string when blank or when the clause already ends with punctuation.
     */
    @JvmStatic
    fun extractActiveClause(textBeforeCursor: CharSequence?): String {
        if (textBeforeCursor.isNullOrEmpty()) return ""
        val len = textBeforeCursor.length
        val start = (len - MAX_CLAUSE_LOOKBACK_CHARS).coerceAtLeast(0)
        val slice = textBeforeCursor.subSequence(start, len).toString()
        if (slice.isEmpty()) return ""

        // If cursor sits right after a newline, there is no active clause.
        val lastRaw = slice.last()
        if (lastRaw == '\n' || lastRaw == '\r') return ""

        val trimmedEnd = slice.trimEnd()
        if (trimmedEnd.isEmpty()) return ""
        if (trimmedEnd.last() in TERMINAL_OR_CLAUSE_END_PUNCT) return ""

        var boundaryIdx = -1
        for (i in trimmedEnd.lastIndex downTo 0) {
            if (trimmedEnd[i] in SENTENCE_BOUNDARY_CHARS) {
                boundaryIdx = i
                break
            }
        }
        val clause = if (boundaryIdx >= 0) {
            trimmedEnd.substring(boundaryIdx + 1)
        } else {
            trimmedEnd
        }
        return clause.trim()
    }

    @JvmStatic
    fun isLikelyQuestion(textBeforeCursor: CharSequence?): Boolean {
        val clause = extractActiveClause(textBeforeCursor)
        if (clause.isEmpty()) return false

        // Question tags such as "you're coming, right", "pretty good, huh", "cold today, eh"
        val lastCommaIdx = clause.lastIndexOf(',')
        if (lastCommaIdx > 0 && lastCommaIdx < clause.lastIndex) {
            val beforeComma = clause.substring(0, lastCommaIdx).trim()
            val afterComma = normalizeToken(clause.substring(lastCommaIdx + 1).trim())
            if (beforeComma.isNotEmpty() && afterComma in QUESTION_TAGS) {
                return true
            }
            // Also support conversational openers before an interrogative, e.g. "hey, are you coming"
            val afterCommaClause = clause.substring(lastCommaIdx + 1).trim()
            if (isInterrogativePhrase(afterCommaClause)) {
                return true
            }
        }

        return isInterrogativePhrase(clause)
    }

    private fun isInterrogativePhrase(clause: String): Boolean {
        val rawTokens = clause.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (rawTokens.size < 2) return false

        val first = normalizeToken(rawTokens[0])
        val second = normalizeToken(rawTokens[1])
        if (first.isEmpty() || second.isEmpty()) return false

        if (first in WH_STARTERS) return true
        if (first in AUX_STARTERS) return true
        if (first == "am" && second == "i") return true
        return false
    }

    private fun normalizeToken(raw: String): String {
        val normalizedQuote = raw.replace('\u2019', '\'').replace('\u2018', '\'')
        val stripped = normalizedQuote.trim('"', '(', ')', '[', ']', '{', '}', '\u201C', '\u201D', ' ')
        return stripped.lowercase(Locale.US)
    }

    @JvmStatic
    fun isSmartPunctuationChip(info: SuggestedWordInfo?): Boolean {
        if (info == null) return false
        if (!info.isKindOf(SuggestedWordInfo.KIND_HARDCODED)) return false
        if (info.mSourceDict != Dictionary.DICTIONARY_HARDCODED) return false
        val word = info.mWord
        return word.length == 1 && word[0] in SMART_PUNCTUATION_CHARS
    }

    @JvmStatic
    fun createSmartPunctuationInfo(symbol: String): SuggestedWordInfo = SuggestedWordInfo(
        symbol,
        "",
        SuggestedWordInfo.MAX_SCORE,
        SuggestedWordInfo.KIND_HARDCODED,
        Dictionary.DICTIONARY_HARDCODED,
        SuggestedWordInfo.NOT_AN_INDEX,
        SuggestedWordInfo.NOT_A_CONFIDENCE,
    )

    /**
     * Injects a 1-tap '?' chip into [baseSuggestions] when [textBeforeCursor] is a likely question
     * and [editorInfo] is permitted.
     *
     * - When >= 2 next-word predictions exist, inserts '?' at index 2 so normal predictions remain in center/left slots.
     * - When fewer than 2 predictions exist, appends '?' at the end of those predictions.
     * - When predictions are empty, returns `["?", ".", "!"]`.
     * - Strictly sets `mWillAutoCorrect = false`.
     */
    @JvmStatic
    fun injectSmartQuestionChip(
        baseSuggestions: SuggestedWords?,
        textBeforeCursor: CharSequence?,
        editorInfo: EditorInfo?,
    ): SuggestedWords? {
        if (!isAllowedForEditor(editorInfo)) return baseSuggestions
        if (!isLikelyQuestion(textBeforeCursor)) return baseSuggestions

        val questionInfo = createSmartPunctuationInfo("?")
        if (baseSuggestions == null || baseSuggestions.isEmpty) {
            val fallbackList = arrayListOf(
                questionInfo,
                createSmartPunctuationInfo("."),
                createSmartPunctuationInfo("!"),
            )
            return SuggestedWords(
                fallbackList,
                null,
                null,
                false,
                false,
                false,
                SuggestedWords.INPUT_STYLE_PREDICTION,
                SuggestedWords.NOT_A_SEQUENCE_NUMBER,
            )
        }

        val updatedList = ArrayList<SuggestedWordInfo>(baseSuggestions.size() + 1)
        for (i in 0 until baseSuggestions.size()) {
            val existing = baseSuggestions.getInfo(i)
            if (existing.mWord != "?") {
                updatedList.add(existing)
            }
        }
        val insertIndex = minOf(2, updatedList.size)
        updatedList.add(insertIndex, questionInfo)

        return SuggestedWords(
            updatedList,
            baseSuggestions.mRawSuggestions,
            baseSuggestions.mTypedWordInfo,
            baseSuggestions.mTypedWordValid,
            false, // NEVER auto-correct smart punctuation on Space
            baseSuggestions.mIsObsoleteSuggestions,
            SuggestedWords.INPUT_STYLE_PREDICTION,
            baseSuggestions.mSequenceNumber,
        )
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
