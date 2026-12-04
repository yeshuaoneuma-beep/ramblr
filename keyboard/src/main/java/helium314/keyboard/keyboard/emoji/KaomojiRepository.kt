// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.Context
import java.nio.charset.StandardCharsets

/**
 * Loads and caches curated classic emoticons & kaomoji from `assets/emoji/EMOTICONS.txt`.
 */
object KaomojiRepository {
    private const val ASSET_PATH = "emoji/EMOTICONS.txt"

    @Volatile
    private var cached: List<String>? = null
    private val lock = Any()

    @JvmStatic
    fun loadAll(context: Context): List<String> {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val unique = LinkedHashSet<String>(64)
            runCatching {
                context.assets.open(ASSET_PATH).bufferedReader(StandardCharsets.UTF_8).use { reader ->
                    reader.lineSequence().forEach { raw ->
                        val item = raw.trim()
                        if (item.isNotEmpty()) {
                            unique.add(item)
                        }
                    }
                }
            }
            val result = unique.toList()
            cached = result
            return result
        }
    }
}
