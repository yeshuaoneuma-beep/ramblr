// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.Context
import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.json.Json

/**
 * Persists per-emoji sticky variant selections (e.g. skin tone choices) in device-protected
 * SharedPreferences as a compact JSON map (`baseEmoji -> variantEmoji`).
 *
 * Strictly honors S1 privacy & Incognito mode: never logs emoji text and never writes when
 * incognito is active.
 */
object EmojiVariantPreferences {
    private val lock = Any()

    @Volatile
    private var cachedRaw: String? = null

    @Volatile
    private var cachedMap: Map<String, String> = emptyMap()

    private fun loadMapLocked(context: Context): Map<String, String> {
        val raw = context.prefs().getString(
            Settings.PREF_EMOJI_PREFERRED_VARIANTS,
            Defaults.PREF_EMOJI_PREFERRED_VARIANTS,
        ) ?: Defaults.PREF_EMOJI_PREFERRED_VARIANTS
        if (raw == cachedRaw) {
            return cachedMap
        }
        val parsed = if (raw.isEmpty()) {
            emptyMap()
        } else {
            runCatching { Json.decodeFromString<Map<String, String>>(raw) }
                .getOrDefault(emptyMap())
        }
        cachedRaw = raw
        cachedMap = parsed
        return parsed
    }

    @JvmStatic
    fun getPreferredVariant(context: Context, baseEmoji: String): String? {
        if (baseEmoji.isEmpty()) return null
        val map = synchronized(lock) { loadMapLocked(context) }
        val preferred = map[baseEmoji] ?: return null
        if (preferred.isEmpty() || SupportedEmojis.isUnsupported(preferred)) {
            return null
        }
        return preferred
    }

    @JvmStatic
    fun setPreferredVariant(
        context: Context,
        baseEmoji: String,
        variantEmoji: String,
        isIncognito: Boolean,
    ): Boolean {
        if (isIncognito || Settings.getValues()?.mIncognitoModeEnabled == true) {
            return false
        }
        if (baseEmoji.isEmpty() || variantEmoji.isEmpty()) {
            return false
        }
        if (SupportedEmojis.isUnsupported(variantEmoji)) {
            return false
        }
        synchronized(lock) {
            val current = loadMapLocked(context)
            val updated = LinkedHashMap<String, String>(current.size + 1)
            updated.putAll(current)
            updated[baseEmoji] = variantEmoji
            val encoded = Json.encodeToString(updated)
            context.prefs().edit {
                putString(Settings.PREF_EMOJI_PREFERRED_VARIANTS, encoded)
            }
            cachedRaw = encoded
            cachedMap = updated
            KeyboardLayoutSet.clearEmojiKeyboardCache()
            return true
        }
    }

    @JvmStatic
    fun getAll(context: Context): Map<String, String> =
        synchronized(lock) { HashMap(loadMapLocked(context)) }

    @JvmStatic
    fun clear(context: Context) {
        synchronized(lock) {
            context.prefs().edit {
                remove(Settings.PREF_EMOJI_PREFERRED_VARIANTS)
            }
            cachedRaw = null
            cachedMap = emptyMap()
            KeyboardLayoutSet.clearEmojiKeyboardCache()
        }
    }
}
