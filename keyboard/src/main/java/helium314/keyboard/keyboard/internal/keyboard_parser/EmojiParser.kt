// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.internal.keyboard_parser

import android.content.Context
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.Key.KeyParams
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.emoji.EmojiVariantPreferences
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.common.splitOnWhitespace
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs

class EmojiParser(private val params: KeyboardParams, private val context: Context) {

    fun parse(): ArrayList<ArrayList<KeyParams>> {
        if (params.mId.element == KeyboardElement.EMOJI_SMILEYS) {
            val smileysLines = loadEmojiFile("SMILEYS_AND_EMOTION.txt", context)
                .filter { it.isNotBlank() }
            val peopleLines = loadEmojiFile("PEOPLE_AND_BODY.txt", context)
                .filter { it.isNotBlank() }
            loadEmojiDefaultVersionsAndPopupSpecs(context, peopleLines)
            val resolvedSmileys = smileysLines.map { line ->
                getPreferredOrDefaultEmoji(context, line.splitOnWhitespace().first())
            }
            val mergedPeople = peopleLines.map { line ->
                getPreferredOrDefaultEmoji(context, line.splitOnWhitespace().first())
            }
            return parseEmojis(resolvedSmileys + mergedPeople)
        }
        if (params.mId.element == KeyboardElement.EMOJI_ACTIVITIES) {
            loadEmojiDefaultVersionsAndPopupSpecs(context)
            val activitiesLines = loadEmojiFile("ACTIVITIES.txt", context)
            val objectsLines = loadEmojiFile("OBJECTS.txt", context)
            val combined = (activitiesLines + objectsLines)
                .filter { it.isNotBlank() }
                .map { line -> getPreferredOrDefaultEmoji(context, line.splitOnWhitespace().first()) }
            return parseEmojis(combined)
        }
        val emojiFileName = getEmojiFileName(params.mId.element)
        if (emojiFileName == null) {
            val templateLines = listOf( // special template keys for recents category
                StringUtils.newSingleCodePointString(Constants.RECENTS_TEMPLATE_KEY_CODE_0),
                StringUtils.newSingleCodePointString(Constants.RECENTS_TEMPLATE_KEY_CODE_1),
            )
            return parseEmojis(templateLines)
        }
        val emojiLines = loadEmojiFile(emojiFileName, context).filter { it.isNotBlank() }
        if (params.mId.element == KeyboardElement.EMOJI_EMOTICONS) {
            return parseEmojis(emojiLines)
        }
        if (params.mId.element == KeyboardElement.EMOJI_PEOPLE) {
            loadEmojiDefaultVersionsAndPopupSpecs(context, emojiLines)
        } else {
            loadEmojiDefaultVersionsAndPopupSpecs(context)
        }
        val resolved = emojiLines.map { line ->
            getPreferredOrDefaultEmoji(context, line.splitOnWhitespace().first())
        }
        return parseEmojis(resolved)
    }

    private fun parseEmojis(emojis: List<String>): ArrayList<ArrayList<KeyParams>> {
        val row = ArrayList<KeyParams>(emojis.size)
        var currentX = params.mLeftPadding.toFloat()
        val currentY = params.mTopPadding.toFloat() // no need to ever change, assignment to rows is done in DynamicGridKeyboard

        val (keyWidth, keyHeight) = getEmojiKeyDimensions(params, context)

        emojis.forEach { emoji ->
            val keyParams = parseEmojiKeyNew(emoji) ?: return@forEach
            keyParams.xPos = currentX
            keyParams.yPos = currentY
            keyParams.mAbsoluteWidth = keyWidth
            keyParams.mAbsoluteHeight = keyHeight
            currentX += keyParams.mAbsoluteWidth
            row.add(keyParams)
        }
        return arrayListOf(row)
    }

    private fun parseEmojiKeyNew(emoji: String): KeyParams? {
        val trimmed = emoji.trim()
        if (trimmed.isEmpty()) return null
        if (StringUtils.codePointCount(trimmed) == 1) {
            val cp = trimmed.codePointAt(0)
            // Strip standalone Regional Indicator symbols (U+1F1E6..U+1F1FF); real flag sequences are 2+ codepoints.
            if (cp in 0x1F1E6..0x1F1FF) return null
        }
        if (SupportedEmojis.isUnsupported(trimmed)) return null
        val popupSpec = getEmojiPopupSpec(trimmed)
        return KeyParams(
            trimmed,
            trimmed.getCode(),
            if (popupSpec != null) EMOJI_HINT_LABEL else null,
            popupSpec,
            Key.LABEL_FLAGS_FONT_NORMAL,
            params
        )
    }

    companion object {
        @JvmStatic
        fun hasEmojiVariants(emoji: String?): Boolean =
            !emoji.isNullOrEmpty() && getEmojiPopupSpec(emoji) != null
    }
}

fun getEmojiKeyDimensions(params: KeyboardParams, context: Context): Pair<Float, Float> {
    val sv = Settings.getValues()
    val density = context.resources.displayMetrics.density
    val activeWidth = if (sv != null) {
        ResourceUtils.getKeyboardWidth(context, sv).toFloat()
    } else {
        ResourceUtils.getDefaultKeyboardWidth(context).toFloat()
    }
    val compact = sv?.isCompactWidthMode() == true
    val emojiScale = (sv?.mFontSizeMultiplierEmoji ?: Defaults.PREF_EMOJI_FONT_SCALE).coerceIn(0.75f, 1.50f)

    val baseWidth = (activeWidth / 8f).coerceAtLeast(32f * density)
    val minKeyWidth = 26f * density
    // Guarantee at least 4-5 columns fit even in compact width modes (One-Handed / Compact Floating) at XL.
    val maxKeyWidth = (activeWidth / if (compact) 4.6f else 5.0f).coerceAtLeast(minKeyWidth)

    val activeSecondaryHeight = if (sv != null) {
        ResourceUtils.getSecondaryKeyboardHeight(context.resources, sv).toFloat()
    } else {
        ResourceUtils.getDefaultKeyboardHeight(context.resources, false).toFloat()
    }
    val categoryBarHeight = (if (compact) 36f else 40f) * density
    val availableGridHeight = (activeSecondaryHeight - categoryBarHeight).coerceAtLeast(120f * density)
    val baseHeight = (availableGridHeight / 4.2f).coerceAtLeast(36f * density)
    val minKeyHeight = 30f * density
    // Guarantee rows never clip vertically even on short landscape or compact floating keyboards at XL.
    val maxKeyHeight = (availableGridHeight / 2.6f).coerceAtLeast(minKeyHeight)

    val applyKeyFit = sv == null || sv.mEmojiKeyFit
    val keyWidth = if (applyKeyFit) {
        (baseWidth * emojiScale).coerceIn(minKeyWidth, maxKeyWidth)
    } else {
        baseWidth.coerceIn(minKeyWidth, maxKeyWidth)
    }
    val keyHeight = if (applyKeyFit) {
        (baseHeight * emojiScale).coerceIn(minKeyHeight, maxKeyHeight)
    } else {
        baseHeight.coerceIn(minKeyHeight, maxKeyHeight)
    }
    return keyWidth to keyHeight
}

fun String.getCode(): Int =
    if (StringUtils.codePointCount(this) != 1) KeyCode.MULTIPLE_CODE_POINTS
    else Character.codePointAt(this, 0)

fun loadEmojiDefaultVersionsAndPopupSpecs(context: Context) {
    loadEmojiDefaultVersionsAndPopupSpecs(context, null)
}

private val VARIANT_SCAN_FILES = listOf(
    "PEOPLE_AND_BODY.txt",
    "SMILEYS_AND_EMOTION.txt",
    "ACTIVITIES.txt",
    "OBJECTS.txt",
    "ANIMALS_AND_NATURE.txt",
    "FOOD_AND_DRINK.txt",
    "TRAVEL_AND_PLACES.txt",
    "SYMBOLS.txt",
    "FLAGS.txt",
)

private val FITZPATRICK_MODIFIERS = listOf(
    "\uD83C\uDFFB", // U+1F3FB Light
    "\uD83C\uDFFC", // U+1F3FC Medium-Light
    "\uD83C\uDFFD", // U+1F3FD Medium
    "\uD83C\uDFFE", // U+1F3FE Medium-Dark
    "\uD83C\uDFFF", // U+1F3FF Dark
)

private val STANDARD_FITZPATRICK_BASES = setOf(
    "👍", "👎", "👌", "✌️", "👋", "🤚", "🖐️", "✋", "🖖", "🤞",
    "🤘", "🤙", "👈", "👉", "👆", "🖕", "👇", "☝️", "✊", "👊",
    "🤛", "🤜", "👏", "🙌", "👐", "🤲", "🤝", "🙏", "✍️", "💅",
    "🤳", "💪", "👂", "👃", "👶", "👧", "🧒", "👦", "👩", "🧑",
    "👨", "👵", "🧓", "👴", "👼", "🎅", "🤶", "👸", "🤴", "💃",
    "🕺", "🏃", "🚶", "🏊", "🏄", "🚴", "🏋️", "🤸", "⛹️", "🏌️",
    "🏇", "🏂", "🧗", "🧘",
)

private fun buildFitzpatrickVariants(baseEmoji: String): List<String> {
    val stripped = baseEmoji.replace("\uFE0F", "")
    val result = ArrayList<String>(6)
    result.add(baseEmoji)
    for (mod in FITZPATRICK_MODIFIERS) {
        val variant = stripped + mod
        if (!SupportedEmojis.isUnsupported(variant)) {
            result.add(variant)
        }
    }
    return result
}

private fun loadEmojiDefaultVersionsAndPopupSpecs(context: Context, peopleEmojiLines: List<String>?) {
    val defaultTone = context.prefs().getString(Settings.PREF_EMOJI_SKIN_TONE, Defaults.PREF_EMOJI_SKIN_TONE)
    if (defaultSkinTone == defaultTone && emojiAllVariants.isNotEmpty()) {
        return
    }

    defaultSkinTone = defaultTone
    emojiDefaultVersions.clear()
    emojiNeutralVersions.clear()
    emojiAllVariants.clear()

    val filesToScan = VARIANT_SCAN_FILES
    for (fileName in filesToScan) {
        val lines = if (fileName == "PEOPLE_AND_BODY.txt" && peopleEmojiLines != null) {
            peopleEmojiLines
        } else {
            runCatching { loadEmojiFile(fileName, context) }.getOrDefault(emptyList())
        }
        lines.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                val rawTokens = line.splitOnWhitespace().filter { it.isNotEmpty() }
                if (rawTokens.isEmpty()) return@forEach
                val baseEmoji = rawTokens.first()
                if (SupportedEmojis.isUnsupported(baseEmoji)) return@forEach

                val variants = LinkedHashSet<String>()
                if (rawTokens.size > 1) {
                    variants.add(baseEmoji)
                    for (token in rawTokens.drop(1)) {
                        if (!SupportedEmojis.isUnsupported(token)) {
                            variants.add(token)
                        }
                    }
                    // Ensure all 5 Fitzpatrick tones are present if this is a standard skin-tone emoji.
                    if (baseEmoji in STANDARD_FITZPATRICK_BASES) {
                        variants.addAll(buildFitzpatrickVariants(baseEmoji))
                    }
                } else if (baseEmoji in STANDARD_FITZPATRICK_BASES) {
                    variants.addAll(buildFitzpatrickVariants(baseEmoji))
                }

                if (variants.size <= 1) return@forEach

                val variantList = variants.toList()
                emojiAllVariants[baseEmoji] = variantList
                for (variant in variantList) {
                    emojiNeutralVersions[variant] = baseEmoji
                }

                if (!defaultSkinTone.isNullOrEmpty()) {
                    val found = variantList.firstOrNull { it != baseEmoji && it.contains(defaultSkinTone!!) }
                    if (found != null) {
                        emojiDefaultVersions[baseEmoji] = found
                    }
                }
            }
    }
}

private fun getEmojiFileName(category: KeyboardElement) = when (category) {
    KeyboardElement.EMOJI_SMILEYS -> "SMILEYS_AND_EMOTION.txt"
    KeyboardElement.EMOJI_PEOPLE -> "PEOPLE_AND_BODY.txt"
    KeyboardElement.EMOJI_NATURE -> "ANIMALS_AND_NATURE.txt"
    KeyboardElement.EMOJI_FOOD -> "FOOD_AND_DRINK.txt"
    KeyboardElement.EMOJI_TRAVEL_PLACES -> "TRAVEL_AND_PLACES.txt"
    KeyboardElement.EMOJI_ACTIVITIES -> "ACTIVITIES.txt"
    KeyboardElement.EMOJI_OBJECTS -> "OBJECTS.txt"
    KeyboardElement.EMOJI_SYMBOLS -> "SYMBOLS.txt"
    KeyboardElement.EMOJI_FLAGS -> "FLAGS.txt"
    KeyboardElement.EMOJI_EMOTICONS -> "EMOTICONS.txt"
    else -> null
}

private fun loadEmojiFile(emojiFileName: String, context: Context): List<String> =
    context.assets.open("emoji/$emojiFileName").reader().use { it.readLines() }

const val EMOJI_HINT_LABEL = "◥"

private var defaultSkinTone: String? = null
private val emojiDefaultVersions: MutableMap<String, String> = mutableMapOf()
private val emojiNeutralVersions: MutableMap<String, String> = mutableMapOf()
private val emojiAllVariants: MutableMap<String, List<String>> = mutableMapOf()

fun getEmojiDefaultVersion(emoji: String): String = emojiDefaultVersions[emoji] ?: emoji

fun getEmojiNeutralVersion(emoji: String): String = emojiNeutralVersions[emoji] ?: emoji

fun getEmojiPopupSpec(emoji: String): String? {
    val neutral = getEmojiNeutralVersion(emoji)
    return emojiAllVariants[neutral]?.takeIf { it.size > 1 }?.joinToString(",")
}

fun hasEmojiVariants(emoji: String?): Boolean = EmojiParser.hasEmojiVariants(emoji)

fun getPreferredOrDefaultEmoji(context: Context, baseEmoji: String): String {
    val neutral = getEmojiNeutralVersion(baseEmoji)
    val preferred = EmojiVariantPreferences.getPreferredVariant(context, neutral)
    if (preferred != null && !SupportedEmojis.isUnsupported(preferred)) {
        val allowed = emojiAllVariants[neutral]
        if (allowed != null && preferred in allowed) {
            return preferred
        }
    }
    return getEmojiDefaultVersion(neutral)
}
