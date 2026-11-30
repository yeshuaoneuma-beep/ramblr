// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.common.splitOnWhitespace
import java.util.Locale

/**
 * Fast, offline, zero-dependency emoji search engine for in-IME emoji search.
 * Lazily indexes bundled emoji assets using Unicode character names (`Character.getName`) plus
 * colloquial keyword aliases so queries execute in < 5 ms without requiring an EditText inside IME.
 */
object EmojiSearchEngine {

    private data class EmojiEntry(
        val emoji: String,
        val keywords: String,
        val tokens: List<String>,
    )

    @Volatile
    private var index: List<EmojiEntry>? = null
    private val lock = Any()

    private val ASSET_FILES = listOf(
        "SMILEYS_AND_EMOTION.txt",
        "PEOPLE_AND_BODY.txt",
        "ANIMALS_AND_NATURE.txt",
        "FOOD_AND_DRINK.txt",
        "TRAVEL_AND_PLACES.txt",
        "ACTIVITIES.txt",
        "OBJECTS.txt",
        "SYMBOLS.txt",
        "FLAGS.txt",
    )

    private val POPULAR_FALLBACKS = listOf(
        "😀", "😂", "❤️", "🔥", "👍", "🙏", "🎉", "✨", "😊", "😭", "🥳", "💯",
    )

    private val EXTRA_ALIASES: Map<String, String> = mapOf(
        "😀" to "smile happy grin joy face",
        "😃" to "smile happy grin face",
        "😄" to "smile happy laugh grin",
        "😁" to "grin smile happy teeth",
        "😆" to "laugh haha lol happy",
        "😅" to "sweat laugh nervous relief",
        "🤣" to "rofl laugh lol haha crying",
        "😂" to "laugh lol haha tears joy",
        "🙂" to "smile slight ok",
        "😉" to "wink flirt",
        "😊" to "smile blush warm happy",
        "😇" to "angel halo innocent",
        "🥰" to "love heart hearts adore",
        "😍" to "love heart eyes crush",
        "🤩" to "star wow excited",
        "😘" to "kiss love heart",
        "😋" to "yum delicious food",
        "😎" to "cool sunglasses shades",
        "🥳" to "party celebrate birthday",
        "🤔" to "think hmm wonder",
        "😭" to "cry sad sob tears",
        "😢" to "cry sad tear",
        "😡" to "angry mad rage",
        "🤬" to "angry swear mad",
        "😱" to "shock scream omg",
        "😴" to "sleep tired zzz",
        "🤒" to "sick ill fever",
        "👍" to "thumbs up yes ok good like approve",
        "👎" to "thumbs down no bad dislike",
        "👏" to "clap applause bravo",
        "🙏" to "pray please thanks thank you amen",
        "🤝" to "handshake deal agree",
        "💪" to "muscle strong flex gym",
        "👋" to "wave hello hi bye",
        "❤️" to "heart love red",
        "🧡" to "heart orange love",
        "💛" to "heart yellow love",
        "💚" to "heart green love",
        "💙" to "heart blue love",
        "💜" to "heart purple love",
        "🖤" to "heart black love",
        "🤍" to "heart white love",
        "💔" to "broken heart sad",
        "🔥" to "fire lit flame hot",
        "✨" to "sparkles shine magic stars",
        "⭐" to "star favorite",
        "🌟" to "star glowing",
        "🎉" to "party celebration confetti congrats",
        "🎊" to "party confetti",
        "💯" to "100 hundred perfect score",
        "✅" to "check yes done green",
        "❌" to "cross no cancel wrong",
        "☀️" to "sun sunny weather",
        "🌙" to "moon night sleep",
        "☕" to "coffee tea cafe drink",
        "🍕" to "pizza food",
        "🍔" to "burger food",
        "🎂" to "cake birthday",
        "🚗" to "car drive auto",
        "✈️" to "plane airplane travel flight",
        "🏠" to "house home",
        "🎵" to "music note song",
        "🎶" to "music notes song",
        "🚀" to "rocket launch space",
        "🐶" to "dog puppy pet",
        "🐱" to "cat kitty pet",
        "🌹" to "rose flower love",
        "🧠" to "brain smart mind",
        "👀" to "eyes look see watch",
        "🇺🇸" to "usa america united states flag us",
        "🇬🇧" to "uk britain united kingdom england gb",
    )

    fun isStandaloneRegionalIndicator(emoji: String): Boolean {
        if (StringUtils.codePointCount(emoji) != 1) return false
        val cp = Character.codePointAt(emoji, 0)
        return cp in 0x1F1E6..0x1F1FF
    }

    fun search(context: Context, query: String, limit: Int = 40): List<String> {
        val cleaned = query.trim().lowercase(Locale.US)
        val entries = ensureIndex(context)
        if (cleaned.isEmpty()) {
            return POPULAR_FALLBACKS.filter { !SupportedEmojis.isUnsupported(it) }.take(limit)
        }
        val queryTokens = cleaned.splitOnWhitespace().filter { it.isNotEmpty() }
        if (queryTokens.isEmpty()) return emptyList()

        val prefixMatches = ArrayList<String>(limit)
        val substringMatches = ArrayList<String>(limit)
        for (entry in entries) {
            var allMatched = true
            var startsWithAll = true
            for (qt in queryTokens) {
                if (!entry.keywords.contains(qt)) {
                    allMatched = false
                    break
                }
                if (entry.tokens.none { it.startsWith(qt) }) {
                    startsWithAll = false
                }
            }
            if (!allMatched) continue
            if (startsWithAll) {
                prefixMatches.add(entry.emoji)
            } else {
                substringMatches.add(entry.emoji)
            }
            if (prefixMatches.size >= limit) break
        }
        val combined = ArrayList<String>(minOf(limit, prefixMatches.size + substringMatches.size))
        combined.addAll(prefixMatches)
        for (item in substringMatches) {
            if (combined.size >= limit) break
            combined.add(item)
        }
        return combined
    }

    private fun ensureIndex(context: Context): List<EmojiEntry> {
        index?.let { return it }
        synchronized(lock) {
            index?.let { return it }
            val built = ArrayList<EmojiEntry>(1600)
            val seen = HashSet<String>(1600)
            for (fileName in ASSET_FILES) {
                val lines = runCatching {
                    context.assets.open("emoji/$fileName").reader().use { it.readLines() }
                }.getOrDefault(emptyList())
                for (rawLine in lines) {
                    val base = rawLine.trim().splitOnWhitespace().firstOrNull()?.takeIf { it.isNotEmpty() } ?: continue
                    if (isStandaloneRegionalIndicator(base)) continue
                    if (!seen.add(base)) continue
                    if (SupportedEmojis.isUnsupported(base)) continue
                    val keywords = buildKeywords(base)
                    if (keywords.isEmpty()) continue
                    val tokens = keywords.split(' ').filter { it.isNotEmpty() }
                    built.add(EmojiEntry(base, keywords, tokens))
                }
            }
            index = built
            return built
        }
    }

    private fun buildKeywords(emoji: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < emoji.length) {
            val cp = emoji.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == 0xFE0F || cp == 0x200D || cp in 0x1F3FB..0x1F3FF) continue
            val unicodeName = runCatching { Character.getName(cp) }.getOrNull()
            if (!unicodeName.isNullOrBlank()) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(unicodeName.lowercase(Locale.US).replace('_', ' ').replace('-', ' '))
            }
        }
        EXTRA_ALIASES[emoji]?.let { alias ->
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(alias)
        }
        return sb.toString()
    }
}
