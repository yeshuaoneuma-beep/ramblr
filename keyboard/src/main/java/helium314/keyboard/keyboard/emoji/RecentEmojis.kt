// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import androidx.core.content.edit
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.json.Json

// manages recently used emojis
object RecentEmojis {
    private val prefs get() = Settings.getCurrentContext().prefs()

    private fun isStandaloneRegionalIndicator(emoji: String): Boolean {
        if (emoji.isEmpty()) return false
        return StringUtils.codePointCount(emoji) == 1 && emoji.codePointAt(0) in 0x1F1E6..0x1F1FF
    }

    fun set(emojis: List<String>) {
        val cleaned = emojis.filterNot { it.isEmpty() || isStandaloneRegionalIndicator(it) }
        prefs.edit { putString(Settings.PREF_RECENT_EMOJIS, Json.encodeToString(cleaned)) }
    }

    @JvmStatic
    fun add(emoji: String) {
        if (Settings.getValues()?.mIncognitoModeEnabled == true) return
        if (emoji.isEmpty() || isStandaloneRegionalIndicator(emoji)) return
        val recents = get()
        recents.removeAll { it == emoji }
        recents.add(0, emoji)
        set(recents.take(MAX_COUNT))
    }

    @JvmStatic
    fun addCodepoint(emoji: Int) {
        if (emoji > 0) add(StringUtils.newSingleCodePointString(emoji))
    }

    @JvmStatic
    fun remove(emoji: String) {
        if (emoji.isEmpty()) return
        val recents = get()
        if (recents.removeAll { it == emoji }) set(recents)
    }

    @JvmStatic
    fun removeCodepoint(emoji: Int) {
        if (emoji > 0) remove(StringUtils.newSingleCodePointString(emoji))
    }

    @JvmStatic
    fun clear() {
        set(emptyList())
    }

    @JvmStatic
    fun get(): MutableList<String> {
        val pref = prefs.getString(Settings.PREF_RECENT_EMOJIS, Defaults.PREF_RECENT_EMOJIS)
        if (pref.isNullOrEmpty()) return mutableListOf()
        val parsed = runCatching { Json.decodeFromString<MutableList<String>>(pref) }
            .getOrNull() ?: mutableListOf()
        val cleaned = parsed.filterNotTo(mutableListOf()) { it.isEmpty() || isStandaloneRegionalIndicator(it) }
        if (cleaned.size != parsed.size) {
            set(cleaned)
        }
        return cleaned
    }

    private const val MAX_COUNT = 39 // max for config_emoji_keyboard_max_recents_key_count
}
