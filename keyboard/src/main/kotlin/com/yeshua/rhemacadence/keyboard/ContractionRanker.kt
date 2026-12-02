// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import java.util.Locale

/**
 * Pure O(1) (<0.1ms, zero disk I/O) unambiguous English contraction ranker.
 *
 * Maps ONLY everyday un-apostrophized inputs that do not collide with common standalone English
 * words. Real-word collisions (`ill`, `were`, `hell`, `well`, `shed`, `wed`, `lets`, `its`, `id`,
 * `shell`) are strictly excluded.
 */
object ContractionRanker {

    const val CONTRACTION_PROMOTED_SCORE = 1_500_000

    private val UNAMBIGUOUS_CONTRACTIONS: Map<String, String> = mapOf(
        "im" to "I'm",
        "ive" to "I've",
        "dont" to "don't",
        "cant" to "can't",
        "wont" to "won't",
        "didnt" to "didn't",
        "doesnt" to "doesn't",
        "isnt" to "isn't",
        "arent" to "aren't",
        "wasnt" to "wasn't",
        "werent" to "weren't",
        "havent" to "haven't",
        "hasnt" to "hasn't",
        "hadnt" to "hadn't",
        "couldnt" to "couldn't",
        "wouldnt" to "wouldn't",
        "shouldnt" to "shouldn't",
        "youre" to "you're",
        "youve" to "you've",
        "youll" to "you'll",
        "theyve" to "they've",
        "theyre" to "they're",
        "theyll" to "they'll",
        "weve" to "we've",
        "thats" to "that's",
        "whats" to "what's",
        "whos" to "who's",
        "heres" to "here's",
        "theres" to "there's",
        "hes" to "he's",
        "shes" to "she's",
        "itll" to "it'll",
        "aint" to "ain't",
        "yall" to "y'all",
        "shouldve" to "should've",
        "couldve" to "could've",
        "wouldve" to "would've",
    )

    @JvmStatic
    fun suggest(typedWord: String, locale: Locale?): String? {
        if (locale == null || !locale.language.equals("en", ignoreCase = true)) {
            return null
        }
        val len = typedWord.length
        if (len < 2 || len > 10) {
            return null
        }
        var allUpper = true
        for (i in 0 until len) {
            val ch = typedWord[i]
            val isUpper = ch in 'A'..'Z'
            val isLower = ch in 'a'..'z'
            if (!isUpper && !isLower) {
                return null
            }
            if (!isUpper) {
                allUpper = false
            }
        }
        val lower = typedWord.lowercase(Locale.US)
        val base = UNAMBIGUOUS_CONTRACTIONS[lower] ?: return null
        if (allUpper && len >= 3) {
            return base.uppercase(Locale.US)
        }
        if (base[0] in 'A'..'Z') {
            return base
        }
        if (typedWord[0] in 'A'..'Z') {
            return base.replaceFirstChar { it.uppercaseChar() }
        }
        return base
    }

    @JvmStatic
    fun isPromotedContraction(typedWord: String, candidateWord: String?, locale: Locale?): Boolean {
        if (candidateWord.isNullOrEmpty()) return false
        val expected = suggest(typedWord, locale) ?: return false
        return expected == candidateWord
    }
}
