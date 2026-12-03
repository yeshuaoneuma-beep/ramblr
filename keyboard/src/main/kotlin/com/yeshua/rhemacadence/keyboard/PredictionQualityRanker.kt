// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.utils.SuggestionResults
import java.text.Normalizer
import java.util.Locale

/**
 * Pure, zero-I/O, <0.1ms ranking and auto-correction quality guard preventing:
 * 1. Short ALL-CAPS acronym hijacks (`doi -> DOI`, `sti -> STI`, `sl -> SL/SLP`, `bri -> BRI`, `wor -> WOR`)
 *    when the user did NOT intentionally type ALL-CAPS.
 * 2. Spatial 1-letter substitutions (`tod -> God/for`) outranking everyday prefix completions (`today`).
 * 3. Unrelated 1-letter substitutions (`Fire -> Dire`) hijacking or auto-correcting valid typed words.
 * 4. 2-letter non-contraction hijacks (`Hy -> By`) while preserving ContractionRanker (`im -> I'm`).
 */
object PredictionQualityRanker {

    const val DEMOTED_CORRECTION_MAX_SCORE = 25_000
    private const val ACRONYM_DEMOTED_MAX_SCORE = 15_000
    private const val PREFIX_LIFT_GAP = 10_000

    private val EVERYDAY_EN_PREFIXES: Map<String, String> = mapOf(
        "sl" to "slow",
        "tod" to "today",
        "tom" to "tomorrow",
        "ton" to "tonight",
        "doi" to "doing",
        "sti" to "still",
        "slo" to "slow",
        "bri" to "bring",
        "wor" to "work",
        "com" to "come",
        "som" to "some",
        "bec" to "because",
        "abo" to "about",
        "thr" to "through",
        "sho" to "should",
        "wou" to "would",
        "cou" to "could",
        "bef" to "before",
        "aft" to "after",
        "tho" to "though",
        "whi" to "which",
        "whe" to "where",
        "peo" to "people",
        "mor" to "morning",
        "eve" to "evening",
        "tha" to "thank",
        "ple" to "please",
        "sor" to "sorry",
        "hel" to "hello",
        "fri" to "friend",
        "fam" to "family",
    )

    /**
     * Returns true ONLY when [typedWord] has >= 2 letters and ALL letters are uppercase.
     * Single-letter capitals ("I") and mixed/lowercase ("doi", "Doi", "sti", "Sti") return false.
     */
    @JvmStatic
    fun isTypedAllCaps(typedWord: String?): Boolean {
        if (typedWord.isNullOrEmpty() || typedWord.length < 2) return false
        var letterCount = 0
        for (i in 0 until typedWord.length) {
            val ch = typedWord[i]
            if (Character.isLetter(ch)) {
                letterCount++
                if (!Character.isUpperCase(ch)) return false
            }
        }
        return letterCount >= 2
    }

    /**
     * Returns true when [candidateWord] has length 2..4, contains letters only, and ALL letters
     * are uppercase (e.g. DOI, STI, SL, SLP, BRI, WOR).
     */
    @JvmStatic
    fun isShortAllCapsAcronym(candidateWord: String?): Boolean {
        if (candidateWord.isNullOrEmpty()) return false
        val len = candidateWord.length
        if (len !in 2..4) return false
        for (i in 0 until len) {
            val ch = candidateWord[i]
            if (!Character.isLetter(ch) || !Character.isUpperCase(ch)) {
                return false
            }
        }
        return true
    }

    /**
     * Returns true if [candidateWord] is a pure case, diacritic, or apostrophe refinement of
     * [typedWord] (e.g. "cafe" -> "café", "monday" -> "Monday", "dont" -> "don't").
     */
    @JvmStatic
    fun isPureSameWordRefinement(
        typedWord: String?,
        candidateWord: String?,
        locale: Locale?,
    ): Boolean {
        if (typedWord.isNullOrEmpty() || candidateWord.isNullOrEmpty()) return false
        val loc = locale ?: Locale.US
        return normalizeBaseLetters(typedWord, loc) == normalizeBaseLetters(candidateWord, loc)
    }

    private fun normalizeBaseLetters(word: String, locale: Locale): String {
        var needsUnicodeNormalize = false
        for (i in 0 until word.length) {
            if (word[i].code > 0x7F) {
                needsUnicodeNormalize = true
                break
            }
        }
        val source = if (needsUnicodeNormalize) {
            Normalizer.normalize(word, Normalizer.Form.NFD)
        } else {
            word
        }
        val sb = StringBuilder(source.length)
        for (i in 0 until source.length) {
            val ch = source[i]
            if (ch == '\'' || ch == '\u2019') continue
            if (needsUnicodeNormalize && Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) {
                continue
            }
            sb.append(ch)
        }
        return sb.toString().lowercase(locale)
    }

    @JvmStatic
    fun isDemotedCandidate(info: SuggestedWordInfo?): Boolean =
        info != null && info.mScore <= DEMOTED_CORRECTION_MAX_SCORE && !info.isEmoji

    @JvmStatic
    fun lookupEverydayEnglishPrefix(typedWord: String, locale: Locale?): String? {
        if (locale == null || !locale.language.equals("en", ignoreCase = true)) return null
        if (typedWord.length < 2 || isTypedAllCaps(typedWord)) return null
        for (i in 0 until typedWord.length) {
            val ch = typedWord[i]
            if (ch !in 'a'..'z' && ch !in 'A'..'Z') return null
        }
        val lower = typedWord.lowercase(Locale.US)
        val completion = EVERYDAY_EN_PREFIXES[lower] ?: return null
        return if (typedWord[0] in 'A'..'Z') {
            completion.replaceFirstChar { it.uppercaseChar() }
        } else {
            completion
        }
    }

    /**
     * Re-ranks [suggestionResults] in-place in O(N) (<0.1ms, zero I/O).
     */
    fun refineSuggestionResults(
        suggestionResults: SuggestionResults,
        typedWord: String,
        isBatchMode: Boolean,
        locale: Locale,
        isTypedValidNonAcronymWord: Boolean,
        isBlacklisted: (String) -> Boolean,
        fallbackDict: Dictionary?,
    ) {
        if (isBatchMode || typedWord.isEmpty()) return

        val typedAllCaps = isTypedAllCaps(typedWord)
        val typedLower = typedWord.lowercase(locale)
        val snapshot = ArrayList<SuggestedWordInfo>(suggestionResults)

        // Pass 1: Determine baseline scores for non-acronym candidates & spatial noise.
        var minNonAcronymScore = Int.MAX_VALUE
        var maxSpatialScore = 0
        var minCompletionOrEmojiScore = Int.MAX_VALUE
        var hasHighRankedPrefixCompletion = false

        for (i in snapshot.indices) {
            val info = snapshot[i]
            val word = info.mWord
            val isAcronym = !typedAllCaps && isShortAllCapsAcronym(word) && word != typedWord
            val isContraction = ContractionRanker.isPromotedContraction(typedWord, word, locale)
            val wordLower = word.lowercase(locale)
            val isPrefixCompletion = !info.isEmoji && !isAcronym &&
                wordLower.startsWith(typedLower) && wordLower.length > typedLower.length
            val isExactOrRefinement = isPureSameWordRefinement(typedWord, word, locale)

            if (!isAcronym && !info.isEmoji && !isExactOrRefinement) {
                if (info.mScore < minNonAcronymScore) minNonAcronymScore = info.mScore
            }
            if (!isAcronym && !info.isEmoji && !isPrefixCompletion && !isContraction && !isExactOrRefinement) {
                if (info.mScore > maxSpatialScore) maxSpatialScore = info.mScore
            }
            if ((isPrefixCompletion || info.isEmoji) && info.mScore < minCompletionOrEmojiScore) {
                minCompletionOrEmojiScore = info.mScore
            }
            if (isPrefixCompletion && i < 2) {
                hasHighRankedPrefixCompletion = true
            }
        }

        val acronymCeiling = if (minNonAcronymScore == Int.MAX_VALUE) {
            ACRONYM_DEMOTED_MAX_SCORE
        } else {
            minOf(ACRONYM_DEMOTED_MAX_SCORE, (minNonAcronymScore - 1_000).coerceAtLeast(100))
        }

        val validWordDemoteCeiling = if (minCompletionOrEmojiScore == Int.MAX_VALUE) {
            DEMOTED_CORRECTION_MAX_SCORE
        } else {
            minOf(DEMOTED_CORRECTION_MAX_SCORE, (minCompletionOrEmojiScore - 1_000).coerceAtLeast(100))
        }

        // Pass 2: Transform candidates (acronym demotion, prefix lift, valid-word protection).
        val refined = ArrayList<SuggestedWordInfo>(snapshot.size + 1)
        var acronymOrdinal = 0
        var demotedOrdinal = 0
        var prefixOrdinal = 0
        var hasAnyPrefixCompletion = false

        for (info in snapshot) {
            val word = info.mWord
            val wordLower = word.lowercase(locale)
            val isContraction = ContractionRanker.isPromotedContraction(typedWord, word, locale)
            val isAcronym = !typedAllCaps && isShortAllCapsAcronym(word) && word != typedWord
            val isPrefixCompletion = !info.isEmoji && !isAcronym &&
                wordLower.startsWith(typedLower) && wordLower.length > typedLower.length
            val isExactOrRefinement = isPureSameWordRefinement(typedWord, word, locale)

            val updated: SuggestedWordInfo = when {
                isContraction -> info
                info.isEmoji -> info
                isAcronym -> {
                    val demotedScore = (acronymCeiling - acronymOrdinal).coerceAtLeast(1)
                    acronymOrdinal++
                    stripAutoCorrectAndRescore(info, demotedScore)
                }
                isTypedValidNonAcronymWord && !isPrefixCompletion && !isExactOrRefinement -> {
                    // Valid typed word (e.g. "Fire"): demote unrelated 1-letter substitutions ("Dire")
                    // strictly below completions and emoji, and strip auto-correct flag.
                    val demotedScore = (validWordDemoteCeiling - demotedOrdinal).coerceAtLeast(1)
                    demotedOrdinal++
                    stripAutoCorrectAndRescore(info, demotedScore)
                }
                !isTypedValidNonAcronymWord && typedWord.length >= 3 && isPrefixCompletion -> {
                    hasAnyPrefixCompletion = true
                    val liftedScore = if (maxSpatialScore > 0) {
                        maxOf(info.mScore, maxSpatialScore + PREFIX_LIFT_GAP - prefixOrdinal)
                    } else {
                        info.mScore
                    }
                    prefixOrdinal++
                    // Never force auto-correction onto ambiguous prefix completions.
                    stripAutoCorrectAndRescore(info, liftedScore)
                }
                isPrefixCompletion -> {
                    hasAnyPrefixCompletion = true
                    info
                }
                else -> info
            }
            refined.add(updated)
        }

        // Pass 3: O(1) English everyday prefix safety-net injection (non-autocorrect KIND_COMPLETION).
        if (!isTypedValidNonAcronymWord && !typedAllCaps && (!hasAnyPrefixCompletion || !hasHighRankedPrefixCompletion)) {
            val safetyCandidate = lookupEverydayEnglishPrefix(typedWord, locale)
            if (safetyCandidate != null &&
                !isBlacklisted(safetyCandidate) &&
                refined.none { it.mWord.equals(safetyCandidate, ignoreCase = true) }
            ) {
                val highestNonContractionScore = refined
                    .filterNot { ContractionRanker.isPromotedContraction(typedWord, it.mWord, locale) }
                    .maxOfOrNull { it.mScore } ?: 0
                val safetyScore = maxOf(highestNonContractionScore + PREFIX_LIFT_GAP, 400_000)
                val sourceDict = fallbackDict ?: Dictionary.DICTIONARY_USER_SHORTCUT
                refined.add(
                    SuggestedWordInfo(
                        safetyCandidate,
                        "",
                        safetyScore,
                        SuggestedWordInfo.KIND_COMPLETION,
                        sourceDict,
                        SuggestedWordInfo.NOT_AN_INDEX,
                        SuggestedWordInfo.NOT_A_CONFIDENCE,
                    ),
                )
            }
        }

        suggestionResults.clear()
        suggestionResults.addAll(refined)
        suggestionResults.mRawSuggestions?.let { raw ->
            raw.clear()
            raw.addAll(refined)
        }
    }

    private fun stripAutoCorrectAndRescore(info: SuggestedWordInfo, newScore: Int): SuggestedWordInfo {
        val withoutAutoCorrect = info.mKindAndFlags and
            SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION.inv()
        val kind = withoutAutoCorrect and 0xFF
        val safeKindAndFlags = if (kind == SuggestedWordInfo.KIND_WHITELIST) {
            (withoutAutoCorrect and 0xFF.inv()) or SuggestedWordInfo.KIND_CORRECTION
        } else {
            withoutAutoCorrect
        }
        if (safeKindAndFlags == info.mKindAndFlags && newScore == info.mScore) {
            return info
        }
        return SuggestedWordInfo(
            info.mWord,
            info.mPrevWordsContext,
            newScore,
            safeKindAndFlags,
            info.mSourceDict,
            info.mIndexOfTouchPointOfSecondWord,
            info.mAutoCommitFirstWordConfidence,
        )
    }
}
