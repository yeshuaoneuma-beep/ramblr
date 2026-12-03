// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.internal.keyboard_parser

import android.content.Context
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.Key.KeyParams
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.keyboard.internal.KeyboardParams
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.common.splitOnWhitespace
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.prefs
import java.util.Collections
import kotlin.let
import kotlin.math.sqrt

class EmojiParser(private val params: KeyboardParams, private val context: Context) {

    fun parse(): ArrayList<ArrayList<KeyParams>> {
        if (params.mId.element == KeyboardElement.EMOJI_SMILEYS) {
            val smileysLines = loadEmojiFile("SMILEYS_AND_EMOTION.txt", context)
                .filter { it.isNotBlank() }
            val peopleLines = loadEmojiFile("PEOPLE_AND_BODY.txt", context)
                .filter { it.isNotBlank() }
            loadEmojiDefaultVersionsAndPopupSpecs(context, peopleLines)
            val mergedPeople = peopleLines.map { line ->
                getEmojiDefaultVersion(line.splitOnWhitespace().first())
            }
            return parseEmojis(smileysLines + mergedPeople)
        }
        if (params.mId.element == KeyboardElement.EMOJI_ACTIVITIES) {
            val activitiesLines = loadEmojiFile("ACTIVITIES.txt", context)
            val objectsLines = loadEmojiFile("OBJECTS.txt", context)
            return parseEmojis((activitiesLines + objectsLines).filter { it.isNotBlank() })
        }
        val emojiFileName = getEmojiFileName(params.mId.element)
        val emojiLines = if (emojiFileName == null) {
            listOf( // special template keys for recents category
                StringUtils.newSingleCodePointString(Constants.RECENTS_TEMPLATE_KEY_CODE_0),
                StringUtils.newSingleCodePointString(Constants.RECENTS_TEMPLATE_KEY_CODE_1),
            )
        } else {
            loadEmojiFile(emojiFileName, context).filter { it.isNotBlank() }
        }
        if (params.mId.element == KeyboardElement.EMOJI_PEOPLE) {
            loadEmojiDefaultVersionsAndPopupSpecs(context, emojiLines)
            return parseEmojis(emojiLines.map { line -> getEmojiDefaultVersion(line.splitOnWhitespace().first()) })
        }
        return parseEmojis(emojiLines)
    }

    private fun parseEmojis(emojis: List<String>): ArrayList<ArrayList<KeyParams>> {
        val row = ArrayList<KeyParams>(emojis.size)
        var currentX = params.mLeftPadding.toFloat()
        val currentY = params.mTopPadding.toFloat() // no need to ever change, assignment to rows into rows is done in DynamicGridKeyboard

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
        return KeyParams(
            trimmed,
            trimmed.getCode(),
            if (emojiPopupSpecs[trimmed] != null) EMOJI_HINT_LABEL else null,
            emojiPopupSpecs[trimmed],
            Key.LABEL_FLAGS_FONT_NORMAL,
            params
        )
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
    val categoryBarHeight = (if (compact) 34f else 38f) * density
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

private fun loadEmojiDefaultVersionsAndPopupSpecs(context: Context, category2EmojiLines: List<String>?) {
    val defaultTone = context.prefs().getString(Settings.PREF_EMOJI_SKIN_TONE, Defaults.PREF_EMOJI_SKIN_TONE)
    if (defaultSkinTone == defaultTone) {
        return
    }

    defaultSkinTone = defaultTone
    emojiDefaultVersions.clear()
    emojiNeutralVersions.clear()
    emojiPopupSpecs.clear()
    (category2EmojiLines ?: loadEmojiFile(getEmojiFileName(KeyboardElement.EMOJI_PEOPLE)!!, context))
        .filter { it.isNotBlank() }
        .forEach { line ->
        var split = line.splitOnWhitespace()
        if (defaultSkinTone != "") {
            // adjust PEOPLE_AND_BODY if we have a non-yellow default skin tone
            // find the line containing the skin tone, and swap with first
            val foundIndex = split.indexOfFirst { it.contains(defaultSkinTone!!) }
            if (foundIndex > 0) {
                emojiDefaultVersions[split[0]] = split[foundIndex]
                emojiNeutralVersions[split[foundIndex]] = split[0]
                split = split.toMutableList()
                Collections.swap(split, 0, foundIndex)
            }
        }
        split.drop(1).filterNot { SupportedEmojis.isUnsupported(it) }
            .takeIf { it.isNotEmpty() }?.joinToString(",")?.let { emojiPopupSpecs[split.first()] = it }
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
private val emojiPopupSpecs: MutableMap<String, String> = mutableMapOf()

fun getEmojiDefaultVersion(emoji: String): String = emojiDefaultVersions[emoji] ?: emoji
fun getEmojiNeutralVersion(emoji: String): String = emojiNeutralVersions[emoji] ?: emoji
fun getEmojiPopupSpec(emoji: String): String? = emojiPopupSpecs[emoji]
