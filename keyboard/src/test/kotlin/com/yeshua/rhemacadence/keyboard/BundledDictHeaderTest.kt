// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import helium314.keyboard.latin.common.LocaleUtils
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
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        DictionaryFactory.resetProcessRefreshStateForTest()
    }

    @After
    fun tearDown() {
        File(DictionaryInfoUtils.getWordListCacheDirectory(context)).deleteRecursively()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        DictionaryFactory.resetProcessRefreshStateForTest()
    }

    @Test
    fun `bundled UK, US, and emoji dictionaries have valid v202 binary headers, metadata, and size bounds`() {
        // Upgraded authentic EN-GB experimental v202 dict is ~3.19 MB (> 3 MB floor, strictly < 16 MB).
        assertBundledDictHeader(
            assetFileName = "main_en-GB.dict",
            expectedDictionaryPrefix = "main:",
            expectedDictionaryId = "main:en_gb",
            expectedLocale = "en_GB",
            minBytes = 3_000_000,
        )
        // Authentic EN-US v202 dict is ~2.82 MB with 481k bigrams (strictly < 16 MB).
        assertBundledDictHeader(
            assetFileName = "main_en-US.dict",
            expectedDictionaryPrefix = "main:",
            expectedDictionaryId = "main:en_us",
            expectedLocale = "en_US",
            minBytes = 2_500_000,
        )
        // Authentic CLDR+Signal English emoji v202 dict is ~275 KB (strictly < 16 MB).
        assertBundledDictHeader(
            assetFileName = "emoji_en.dict",
            expectedDictionaryPrefix = "emoji:",
            expectedDictionaryId = "emoji:en",
            expectedLocale = "en",
            minBytes = 200_000,
        )
    }

    @Test
    fun `emoji_en dict matches both Locale UK and Locale US and extracts cleanly`() {
        val bestUk = LocaleUtils.getBestMatch(Locale.UK, listOf("emoji_en.dict")) {
            DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile(it)
        }
        val bestUs = LocaleUtils.getBestMatch(Locale.US, listOf("emoji_en.dict")) {
            DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile(it)
        }
        assertEquals("emoji_en.dict", bestUk)
        assertEquals("emoji_en.dict", bestUs)

        for (locale in listOf(Locale.UK, Locale.US)) {
            val (extracted, nonExtracted) = DictionaryFactory.getAvailableDictsForLocale(locale, context, useEmojiDict = true)
            assertTrue("Expected empty pre-extracted cache for $locale", extracted.isEmpty())
            assertTrue("Main dict must be discoverable for $locale", nonExtracted.any { it.startsWith("main_") })
            assertTrue("emoji_en.dict must be discoverable for $locale", "emoji_en.dict" in nonExtracted)

            val extractedEmoji = DictionaryInfoUtils.extractAssetsDictionary("emoji_en.dict", locale, context)
            assertNotNull("emoji_en.dict should extract cleanly for $locale", extractedEmoji)
            assertEquals("emoji.dict", extractedEmoji!!.name)
            assertTrue(extractedEmoji.isFile)
            assertTrue(extractedEmoji.length() > 200_000L)

            val resolved = DictionaryInfoUtils.getCachedDictForLocaleAndType(locale, Dictionary.TYPE_EMOJI, context)
            assertEquals(extractedEmoji.absolutePath, resolved?.absolutePath)
        }
    }

    @Test
    fun `dictionary info utils extracts locales and uses Direct Boot files dir`() {
        assertEquals(Locale.UK, DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile("main_en-GB.dict"))
        assertEquals(Locale.US, DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile("main_en-US.dict"))
        assertEquals(Locale.ENGLISH, DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile("emoji_en.dict"))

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
    fun `refreshExtractedBundledDictsIfNeeded evicts stale main and emoji dicts while preserving user dicts and blacklists`() {
        val cacheRoot = File(DictionaryInfoUtils.getWordListCacheDirectory(context))
        val ukDir = File(cacheRoot, "en_gb").apply { mkdirs() }
        val usDir = File(cacheRoot, "en_us").apply { mkdirs() }

        val staleUkMain = File(ukDir, "main.dict").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val staleUkEmoji = File(ukDir, "emoji.dict").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val userUkMain = File(ukDir, "main_user.dict").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val userUkEmoji = File(ukDir, "emoji_user.dict").apply { writeBytes(byteArrayOf(10, 11, 12)) }
        val staleUsMain = File(usDir, "main.dict").apply { writeBytes(byteArrayOf(13, 14, 15)) }
        val userHistoryDir = File(DeviceProtectedUtils.getFilesDir(context), "UserHistoryDictionary.en_GB.dict").apply {
            mkdirs()
            File(this, "history.dat").writeText("keep")
        }
        val blacklistFile = File(File(DeviceProtectedUtils.getFilesDir(context), "blacklists").apply { mkdirs() }, "en-GB.txt").apply {
            writeText("badword\n")
        }

        // First call with missing signature must evict ONLY main.dict and emoji.dict.
        val refreshedFirst = DictionaryInfoUtils.refreshExtractedBundledDictsIfNeeded(context)
        assertTrue("First call must refresh stale extracted dicts", refreshedFirst)
        assertFalse(staleUkMain.exists())
        assertFalse(staleUkEmoji.exists())
        assertFalse(staleUsMain.exists())
        assertTrue("main_user.dict MUST be preserved", userUkMain.isFile)
        assertTrue("emoji_user.dict MUST be preserved", userUkEmoji.isFile)
        assertTrue("UserHistoryDictionary MUST be preserved", File(userHistoryDir, "history.dat").isFile)
        assertTrue("blacklists MUST be preserved", blacklistFile.isFile)

        // Freshly extracted files must NOT be deleted on repeat calls once signature matches.
        val freshMain = File(ukDir, "main.dict").apply { writeBytes(byteArrayOf(99, 100)) }
        val freshEmoji = File(ukDir, "emoji.dict").apply { writeBytes(byteArrayOf(101, 102)) }
        val refreshedSecond = DictionaryInfoUtils.refreshExtractedBundledDictsIfNeeded(context)
        assertFalse("Repeat call with matching signature must no-op", refreshedSecond)
        assertTrue(freshMain.isFile)
        assertTrue(freshEmoji.isFile)

        // Simulating a v66 -> v67 upgrade via KeyboardPrefsMigration with old signature refreshes cache.
        DeviceProtectedUtils.getSharedPreferences(context).edit()
            .putString(DictionaryInfoUtils.PREF_BUNDLED_DICTS_SIGNATURE, "epoch=1|main_en-GB.dict;main_en-US.dict")
            .putInt("kb_prefs_migration_version", 99)
            .commit()
        KeyboardPrefsMigration.migrateIfNeeded(context)
        assertFalse("Upgrade migration must evict stale main.dict even when migration version is already current", freshMain.exists())
        assertFalse("Upgrade migration must evict stale emoji.dict even when migration version is already current", freshEmoji.exists())
        assertTrue("Upgrade migration must preserve *_user.dict", userUkMain.isFile)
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
        expectedDictionaryPrefix: String,
        expectedDictionaryId: String,
        expectedLocale: String,
        minBytes: Int,
    ) {
        val bytes = context.assets.open("${DictionaryInfoUtils.ASSETS_DICTIONARY_FOLDER}/$assetFileName").use {
            it.readBytes()
        }
        assertTrue("$assetFileName size ${bytes.size} must exceed $minBytes bytes", bytes.size >= minBytes)
        assertTrue("$assetFileName size ${bytes.size} must be strictly < 16 MB AOSP trie cap", bytes.size < 16 * 1024 * 1024)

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

        val dictId = metadata["dictionary"]
        assertNotNull("$assetFileName missing dictionary header key", dictId)
        assertTrue("$assetFileName dictionary '$dictId' must start with '$expectedDictionaryPrefix'", dictId!!.startsWith(expectedDictionaryPrefix))
        assertEquals(expectedDictionaryId, dictId)
        assertEquals(expectedLocale, metadata["locale"])
    }
}
