// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import helium314.keyboard.latin.dictionary.Dictionary
import java.util.Locale

/**
 * O(1), zero-I/O, <0.1ms English word-to-emoji suggestion map.
 *
 * Suggestions injected from this map MUST always use `KIND_CORRECTION` only
 * (never `KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION`, `KIND_SHORTCUT`, or `KIND_WHITELIST`)
 * so emojis are strictly 1-tap opt-in and never auto-correct on Space.
 */
object EmojiWordSuggestionMap {

    /**
     * Dedicated [Dictionary.TYPE_EMOJI] placeholder dictionary so `Suggest.shouldBeAutoCorrected()`
     * and `DictionaryFacilitatorImpl.sanitizeEmojiSuggestionInfo()` treat injected emojis uniformly.
     */
    val DICTIONARY: Dictionary = Dictionary.PhonyDictionary(Dictionary.TYPE_EMOJI)

    val WORD_TO_EMOJIS: Map<String, List<String>> = mapOf(
        // Royalty & praise
        "queen" to listOf("👑", "👸"),
        "king" to listOf("👑", "🤴"),
        "crown" to listOf("👑"),

        // Love & emotions
        "love" to listOf("❤️", "🥰"),
        "heart" to listOf("❤️", "💖"),
        "happy" to listOf("😊", "😄"),
        "sad" to listOf("😢", "😔"),
        "cry" to listOf("😭", "😢"),
        "laugh" to listOf("😂", "🤣"),
        "angry" to listOf("😡", "😠"),
        "cool" to listOf("😎", "🔥"),
        "fire" to listOf("🔥"),
        "star" to listOf("⭐", "🌟"),
        "smile" to listOf("😊", "😀"),
        "lol" to listOf("😂", "🤣"),
        "haha" to listOf("😂", "😄"),
        "omg" to listOf("😱", "😳"),
        "wow" to listOf("😮", "🤩"),

        // Money & blessings & manners
        "money" to listOf("💰", "💸"),
        "pray" to listOf("🙏"),
        "bless" to listOf("🙏", "✨"),
        "thank" to listOf("🙏", "😊"),
        "thanks" to listOf("🙏", "😊"),
        "sorry" to listOf("😔", "🙏"),
        "please" to listOf("🙏", "🥺"),
        "church" to listOf("⛪", "🙏"),
        "peace" to listOf("✌️", "🕊️"),

        // Daily life, sleep & food
        "sleep" to listOf("😴", "🛌"),
        "tired" to listOf("😴", "😫"),
        "coffee" to listOf("☕"),
        "tea" to listOf("🍵", "☕"),
        "water" to listOf("💧", "🚰"),
        "food" to listOf("🍽️", "🍕"),
        "eat" to listOf("🍽️", "🍕"),
        "pizza" to listOf("🍕"),
        "burger" to listOf("🍔"),
        "cake" to listOf("🎂"),
        "gift" to listOf("🎁"),
        "birthday" to listOf("🎂", "🎉"),
        "party" to listOf("🎉", "🥳"),
        "celebrate" to listOf("🎉", "🥳"),
        "congrats" to listOf("🎉", "🥳"),

        // Music, tech, transport & places
        "music" to listOf("🎵", "🎶"),
        "phone" to listOf("📱", "📞"),
        "call" to listOf("📱", "📞"),
        "car" to listOf("🚗"),
        "plane" to listOf("✈️"),
        "rocket" to listOf("🚀"),
        "home" to listOf("🏠"),
        "work" to listOf("💼", "💻"),
        "book" to listOf("📖", "📚"),
        "time" to listOf("⏰", "🕒"),
        "idea" to listOf("💡"),
        "brain" to listOf("🧠"),

        // Weather & nature
        "sun" to listOf("☀️"),
        "moon" to listOf("🌙"),
        "rain" to listOf("🌧️", "☔"),
        "snow" to listOf("❄️", "☃️"),
        "hot" to listOf("🔥", "🥵"),
        "cold" to listOf("🥶", "❄️"),
        "rainbow" to listOf("🌈"),
        "sparkles" to listOf("✨"),
        "beach" to listOf("🏖️", "🌊"),
        "mountain" to listOf("⛰️", "🏔️"),
        "tree" to listOf("🌳", "🌲"),
        "world" to listOf("🌍", "🌎"),
        "rose" to listOf("🌹"),
        "flower" to listOf("🌸", "💐"),
        "goodnight" to listOf("🌙", "😴"),
        "morning" to listOf("☀️", "☕"),

        // People, creatures & characters
        "babe" to listOf("❤️", "😘"),
        "baby" to listOf("👶", "🥰"),
        "angel" to listOf("😇"),
        "devil" to listOf("😈"),
        "ghost" to listOf("👻"),
        "goat" to listOf("🐐"),
        "dog" to listOf("🐶"),
        "cat" to listOf("🐱"),
        "sick" to listOf("🤒", "🤢"),
        "skull" to listOf("💀"),
        "clown" to listOf("🤡"),
        "nerd" to listOf("🤓"),
        "shrug" to listOf("🤷"),
        "salute" to listOf("🫡"),

        // Gestures, status & expressions
        "strong" to listOf("💪"),
        "muscle" to listOf("💪"),
        "win" to listOf("🏆", "🎉"),
        "check" to listOf("✅"),
        "done" to listOf("✅", "👍"),
        "yes" to listOf("👍", "✅"),
        "no" to listOf("❌", "👎"),
        "ok" to listOf("👌", "👍"),
        "clap" to listOf("👏"),
        "eyes" to listOf("👀"),
        "think" to listOf("🤔"),
        "wink" to listOf("😉"),
        "kiss" to listOf("😘"),
        "hug" to listOf("🤗"),
        "wave" to listOf("👋"),
        "hello" to listOf("👋", "😊"),
        "hi" to listOf("👋"),
        "bye" to listOf("👋"),
        "awesome" to listOf("🔥", "🤩"),
        "perfect" to listOf("💯", "👌"),
        "100" to listOf("💯"),
        "diamond" to listOf("💎"),
        "ring" to listOf("💍"),
    )

    @JvmStatic
    fun lookup(word: String?): List<String> {
        if (word.isNullOrEmpty()) return emptyList()
        return WORD_TO_EMOJIS[word.lowercase(Locale.US)] ?: emptyList()
    }
}
