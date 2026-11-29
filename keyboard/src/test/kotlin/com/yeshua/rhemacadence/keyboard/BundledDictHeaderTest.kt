// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryFactory
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.DictionaryInfoUtils
import helium314.keyboard.latin.utils.JniUtils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BundledDictHeaderTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        File(DictionaryInfoUtils.getWordListCacheDirectory(context)).deleteRecursively()
    }

    @After
    fun tearDown() {
        File(DictionaryInfoUtils.getWordListCacheDirectory(context)).deleteRecursively()
    }

    @Test
    fun `bundled UK and US dictionaries have valid v202 binary headers and metadata`() {
        assertBundledDictHeader("main_en-GB.dict", expectedDictionaryId = "main:en_gb", expectedLocale = "en_GB")
        assertBundledDictHeader("main_en-US.dict", expectedDictionaryId = "main:en_us", expectedLocale = "en_US")
    }

    @Test
    fun `dictionary info utils extracts locales and uses Direct Boot files dir`() {
        assertEquals(Locale.UK, DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile("main_en-GB.dict"))
        assertEquals(Locale.US, DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile("main_en-US.dict"))

        val expectedCacheDir = File(DeviceProtectedUtils.getFilesDir(context), "dicts").absolutePath
        assertEquals(expectedCacheDir, DictionaryInfoUtils.getWordListCacheDirectory(context))
    }

    @Test
    fun `getCachedDictForLocaleAndType resolves extracted main dot dict`() {
        val extracted = DictionaryInfoUtils.extractAssetsDictionary("main_en-US.dict", Locale.US, context)
        assertNotNull("main_en-US.dict should extract cleanly", extracted)
        assertEquals("main.dict", extracted!!.name)
        assertTrue(extracted.isFile)
        assertTrue(extracted.length() > 1024L)

        val resolved = DictionaryInfoUtils.getCachedDictForLocaleAndType(Locale.US, Dictionary.TYPE_MAIN, context)
        assertEquals(extracted.absolutePath, resolved?.absolutePath)
    }

    @Test
    fun `emoji dict exclusion filters both emoji dot dict and emoji underscore files`() {
        val localeDirPath = DictionaryInfoUtils.getCacheDirectoryForLocale(Locale.US, context)
        assertNotNull(localeDirPath)
        val localeDir = File(localeDirPath!!)
        val mainDict = File(localeDir, "main.dict").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val emojiDict = File(localeDir, "emoji.dict").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val emojiUserDict = File(localeDir, "emoji_user.dict").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val (extractedWithoutEmoji, nonExtractedWithoutEmoji) =
            DictionaryFactory.getAvailableDictsForLocale(Locale.US, context, useEmojiDict = false)
        val namesWithoutEmoji = extractedWithoutEmoji.map { it.name }.toSet()
        assertTrue(mainDict.name in namesWithoutEmoji)
        assertFalse(emojiDict.name in namesWithoutEmoji)
        assertFalse(emojiUserDict.name in namesWithoutEmoji)
        assertTrue(nonExtractedWithoutEmoji.none { it.substringBefore("_") == Dictionary.TYPE_EMOJI })

        val (extractedWithEmoji, _) =
            DictionaryFactory.getAvailableDictsForLocale(Locale.US, context, useEmojiDict = true)
        val namesWithEmoji = extractedWithEmoji.map { it.name }.toSet()
        assertTrue(emojiDict.name in namesWithEmoji)
        assertTrue(emojiUserDict.name in namesWithEmoji)
    }

    @Test
    fun `getDictionary returns null without deleting file when JNI is unavailable`() {
        assertFalse("Host Robolectric JVM should not load Android arm64 libjni_latinime", JniUtils.isNativeLibraryLoaded())
        assertNotNull(JniUtils.getLoadError())

        val extracted = DictionaryInfoUtils.extractAssetsDictionary("main_en-US.dict", Locale.US, context)
        assertNotNull(extracted)
        assertTrue(extracted!!.isFile)

        val loaded = DictionaryFactory.getDictionary(extracted, Locale.US)
        assertNull(loaded)
        assertTrue("Dictionary file must NOT be deleted when native JNI library is unavailable", extracted.isFile)
    }

    private fun assertBundledDictHeader(
        assetFileName: String,
        expectedDictionaryId: String,
        expectedLocale: String,
    ) {
        val bytes = context.assets.open("${DictionaryInfoUtils.ASSETS_DICTIONARY_FOLDER}/$assetFileName").use {
            it.readBytes()
        }
        assertTrue("$assetFileName must exceed 1024 bytes", bytes.size > 1024)

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = buffer.int
        val version = buffer.short.toInt() and 0xFFFF
        buffer.short // options
        val headerSize = buffer.int

        assertEquals("Unexpected magic for $assetFileName", 0x9BC13AFE.toInt(), magic)
        assertEquals("Unexpected format version for $assetFileName", 202, version)
        assertTrue("Invalid header size $headerSize for $assetFileName", headerSize in 13..bytes.size)

        val rawMetadata = bytes.copyOfRange(12, headerSize).toString(Charsets.UTF_8)
        val tokens = rawMetadata.split('\u001f').filter { it.isNotEmpty() }
        val metadata = mutableMapOf<String, String>()
        var index = 0
        while (index + 1 < tokens.size) {
            metadata[tokens[index]] = tokens[index + 1]
            index += 2
        }

        assertEquals(expectedDictionaryId, metadata["dictionary"])
        assertEquals(expectedLocale, metadata["locale"])
    }
}
