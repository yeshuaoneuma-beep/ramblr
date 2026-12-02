/*
* Copyright (C) 2011 The Android Open Source Project
* modified
* SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
*/
package helium314.keyboard.latin.dictionary

import android.content.Context
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import helium314.keyboard.latin.common.LocaleUtils
import helium314.keyboard.latin.utils.DictionaryInfoUtils
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Log
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.LinkedList
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

object DictionaryFactory {
    private val bundledDictsRefreshedForProcess = AtomicBoolean(false)

    internal fun resetProcessRefreshStateForTest() {
        bundledDictsRefreshedForProcess.set(false)
    }
    data class MainDictLoadResult(
        val collection: DictionaryCollection,
        val status: MainDictStatus,
        val error: String?,
    )

    /**
     * Initializes a main dictionary collection for a locale.
     * Uses all dictionaries in cache folder for locale, and adds built-in
     * dictionaries of matching locales if type is not already in cache folder.
     *
     * @return an initialized instance of DictionaryCollection
     */
    // todo:
    //  expose the weight so users can adjust dictionary "importance" (useful for addons like emoji dict)
    //  allow users to block certain dictionaries (not sure how this should work exactly)
    fun createMainDictionaryCollection(context: Context, locale: Locale, useEmojiDict: Boolean): DictionaryCollection =
        createMainDictionaryCollectionWithDiagnostics(context, locale, useEmojiDict).collection

    fun createMainDictionaryCollectionWithDiagnostics(
        context: Context,
        locale: Locale,
        useEmojiDict: Boolean,
    ): MainDictLoadResult {
        if (!JniUtils.isNativeLibraryLoaded()) {
            return MainDictLoadResult(
                collection = emptyCollection(locale),
                status = MainDictStatus.ERROR,
                error = JniUtils.getLoadError() ?: "Native library ${JniUtils.JNI_LIB_NAME} not loaded",
            )
        }

        val dictList = LinkedList<Dictionary>()
        return try {
            val (loaded, invalidFiles, extractionErrors) = loadMainDictsForLocale(context, locale, useEmojiDict, dictList)
            when {
                loaded.isNotEmpty() -> MainDictLoadResult(
                    collection = DictionaryCollection(Dictionary.TYPE_MAIN, locale, loaded, FloatArray(loaded.size) { 1f }),
                    status = MainDictStatus.LOADED,
                    error = null,
                )
                extractionErrors.isNotEmpty() -> MainDictLoadResult(
                    collection = emptyCollection(locale),
                    status = MainDictStatus.ERROR,
                    error = "Failed to extract dictionary: ${extractionErrors.joinToString(", ")}",
                )
                invalidFiles.isNotEmpty() -> MainDictLoadResult(
                    collection = emptyCollection(locale),
                    status = MainDictStatus.INVALID_DICT,
                    error = "Invalid dictionary: ${invalidFiles.joinToString(", ")}",
                )
                else -> MainDictLoadResult(
                    collection = emptyCollection(locale),
                    status = MainDictStatus.MISSING_ASSET,
                    error = "No dictionary asset for ${locale.toLanguageTag()}",
                )
            }
        } catch (e: CancellationException) {
            dictList.forEach { runCatching { it.close() } }
            throw e
        } catch (t: Throwable) {
            dictList.forEach { runCatching { it.close() } }
            Log.e("DictionaryFactory", "Failed to load main dictionary collection for $locale", t)
            MainDictLoadResult(
                collection = emptyCollection(locale),
                status = MainDictStatus.ERROR,
                error = formatThrowable(t),
            )
        }
    }

    fun getMainDictsForLocale(context: Context, locale: Locale, useEmojiDict: Boolean): List<Dictionary> {
        val dictList = LinkedList<Dictionary>()
        return loadMainDictsForLocale(context, locale, useEmojiDict, dictList).dicts
    }

    private data class LoadedDictAttempt(
        val dicts: List<Dictionary>,
        val invalidFiles: List<String>,
        val extractionErrors: List<String>,
    )

    private fun loadMainDictsForLocale(
        context: Context,
        locale: Locale,
        useEmojiDict: Boolean,
        dictList: MutableList<Dictionary>,
    ): LoadedDictAttempt {
        if (bundledDictsRefreshedForProcess.compareAndSet(false, true)) {
            DictionaryInfoUtils.refreshExtractedBundledDictsIfNeeded(context)
        }
        val invalidFiles = mutableListOf<String>()
        val extractionErrors = mutableListOf<String>()
        val (extracted, nonExtracted) = getAvailableDictsForLocale(locale, context, useEmojiDict)
        extracted.sortedBy { !it.name.endsWith(DictionaryInfoUtils.USER_DICTIONARY_SUFFIX) }.forEach { file ->
            // we sort to have user dicts first, so they have priority over internal dicts of the same type
            if (!file.isFile) return@forEach
            if (!checkAndAddDictionaryToListIfNewType(file, dictList, locale)) {
                invalidFiles.add(file.name)
            }
        }
        nonExtracted.forEach { filename ->
            val type = filename.substringBefore("_")
            if (dictList.any { it.mDictType == type }) return@forEach
            val extractedFile = DictionaryInfoUtils.extractAssetsDictionary(filename, locale, context)
            if (extractedFile == null) {
                extractionErrors.add(filename)
                return@forEach
            }
            if (!checkAndAddDictionaryToListIfNewType(extractedFile, dictList, locale)) {
                invalidFiles.add(extractedFile.name)
            }
        }
        return LoadedDictAttempt(dictList, invalidFiles, extractionErrors)
    }

    fun getAvailableDictsForLocale(locale: Locale, context: Context, useEmojiDict: Boolean): Pair<Array<out File>, List<String>> {
        var cachedDicts = DictionaryInfoUtils.getCachedDictsForLocale(locale, context)
        if (!useEmojiDict) {
            cachedDicts = cachedDicts.filter {
                it.name != "${Dictionary.TYPE_EMOJI}.dict" && it.name.substringBefore("_") != Dictionary.TYPE_EMOJI
            }.toTypedArray()
        }

        val nonExtractedDicts = mutableListOf<String>()
        DictionaryInfoUtils.getAssetsDictionaryList(context)
            // file name is <type>_<language tag>.dict
            ?.groupBy { it.substringBefore("_") }
            ?.forEach { (dictType, dicts) ->
                if (!useEmojiDict && dictType == Dictionary.TYPE_EMOJI) {
                    return@forEach
                }
                if (cachedDicts.any { it.name == "$dictType.dict" })
                    return@forEach // dictionary is already extracted (can't be old because of cleanup on upgrade)
                val bestMatch = LocaleUtils.getBestMatch(locale, dicts) {
                    DictionaryInfoUtils.extractLocaleFromAssetsDictionaryFile(it)
                } ?: return@forEach
                nonExtractedDicts.add(bestMatch)
            }
        return cachedDicts to nonExtractedDicts
    }

    /**
     * add dictionary created from [file] to [dicts]
     * if [file] cannot be loaded it is deleted (unless JNI library is unavailable)
     * if the dictionary type already exists in [dicts], the [file] is skipped
     * @return true if [file] was loaded or intentionally skipped as duplicate, false if loading failed
     */
    private fun checkAndAddDictionaryToListIfNewType(file: File, dicts: MutableList<Dictionary>, locale: Locale): Boolean {
        val dictionary = getDictionary(file, locale) ?: return false
        if (dicts.any { it.mDictType == dictionary.mDictType }) {
            dictionary.close()
            return true
        }
        dicts.add(dictionary)
        return true
    }

    @JvmStatic
    fun getDictionary(
        file: File,
        locale: Locale
    ): Dictionary? {
        if (!file.isFile) return null
        if (!JniUtils.isNativeLibraryLoaded()) {
            Log.w("DictionaryFactory", "Native library unavailable; skipping ${file.name}")
            return null
        }
        val header = DictionaryInfoUtils.getDictionaryFileHeaderOrNull(file)
        if (header == null) {
            killDictionary(file)
            return null
        }
        val dictType = header.mIdString.split(":").first()
        val readOnlyBinaryDictionary = ReadOnlyBinaryDictionary(
            file.absolutePath, 0, file.length(), false, locale, dictType
        )

        if (readOnlyBinaryDictionary.isValidDictionary) {
            if (locale.language == "ko") {
                // Use KoreanDictionary for Korean locale
                return KoreanDictionary(readOnlyBinaryDictionary)
            }
            return readOnlyBinaryDictionary
        }
        readOnlyBinaryDictionary.close()
        killDictionary(file)
        return null
    }

    private fun emptyCollection(locale: Locale): DictionaryCollection =
        DictionaryCollection(Dictionary.TYPE_MAIN, locale, emptyList(), FloatArray(0))

    private fun formatThrowable(t: Throwable): String {
        val msg = t.message?.trim()
        return if (msg.isNullOrEmpty()) t.javaClass.simpleName else "${t.javaClass.simpleName}: $msg"
    }

    private fun killDictionary(file: File) {
        Log.e("DictionaryFactory", "could not load dictionary ${file.parentFile?.name}/${file.name}, deleting")
        file.delete()
    }
}
