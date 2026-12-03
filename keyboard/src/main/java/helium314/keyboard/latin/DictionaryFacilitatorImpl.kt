/*
 * Copyright (C) 2013 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package helium314.keyboard.latin

import android.Manifest
import android.content.Context
import android.provider.UserDictionary
import android.util.LruCache
import com.yeshua.rhemacadence.keyboard.ContractionRanker
import com.yeshua.rhemacadence.keyboard.EmojiWordSuggestionMap
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import com.yeshua.rhemacadence.keyboard.PredictionQualityRanker
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.latin.DictionaryFacilitator.DictionaryInitializationListener
import helium314.keyboard.latin.NgramContext.WordInfo
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.common.decapitalize
import helium314.keyboard.latin.common.mightBeEmoji
import helium314.keyboard.latin.common.splitOnWhitespace
import helium314.keyboard.latin.dictionary.AppsBinaryDictionary
import helium314.keyboard.latin.dictionary.ContactsBinaryDictionary
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.dictionary.DictionaryFactory
import helium314.keyboard.latin.dictionary.DictionaryStats
import helium314.keyboard.latin.dictionary.ExpandableBinaryDictionary
import helium314.keyboard.latin.dictionary.UserBinaryDictionary
import helium314.keyboard.latin.permissions.PermissionsUtil
import helium314.keyboard.latin.personalization.UserHistoryDictionary
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.InputTypeUtils
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.SuggestionResults
import helium314.keyboard.latin.utils.getSecondaryLocales
import helium314.keyboard.latin.utils.locale
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Facilitates interaction with different kinds of dictionaries. Provides APIs
 * to instantiate and select the correct dictionaries (based on language and settings),
 * update entries and fetch suggestions.
 *
 *
 * Currently AndroidSpellCheckerService and LatinIME both use DictionaryFacilitator as
 * a client for interacting with dictionaries.
 */
class DictionaryFacilitatorImpl : DictionaryFacilitator {
    private var dictionaryGroups = listOf(DictionaryGroup())

    @Volatile
    private var mLatchForWaitingLoadingMainDictionaries = CountDownLatch(0)

    // The library does not deal well with ngram history for auto-capitalized words, so we adjust
    // the ngram context to store next word suggestions for such cases.
    // todo: this is awful, find a better solution / workaround
    //  or remove completely? not sure if it's actually an improvement
    //  should be fixed in the library, but that's not feasible with current user-provides-library approach
    //  added in 12cbd43bda7d0f0cd73925e9cf836de751c32ed0 / https://github.com/HeliBorg/HeliBoard/issues/135
    private var tryChangingWords = false
    private var changeFrom = ""
    private var changeTo = ""

    // todo: write cache never set, and never read (only written)
    //  tried to use read cache for a while, but small performance improvements are not worth the work,
    //  see https://github.com/HeliBorg/HeliBoard/issues/307
    private var mValidSpellingWordReadCache: LruCache<String, Boolean>? = null
    private var mValidSpellingWordWriteCache: LruCache<String, Boolean>? = null

    private val scope = CoroutineScope(Dispatchers.Default)

    @Volatile
    private var lastMainDictStatus: MainDictStatus = MainDictStatus.UNKNOWN

    @Volatile
    private var lastMainDictError: String? = null

    @Volatile
    private var lastSubDictError: String? = null

    @Volatile
    private var lastUsedEmojiDict: Boolean? = null

    private val activeMainDictLoads = AtomicInteger(0)
    private val loadGeneration = AtomicLong(0L)

    override fun getMainDictStatus(): MainDictStatus = lastMainDictStatus

    override fun getLastMainDictError(): String? = lastMainDictError

    override fun getLastSubDictError(): String? = lastSubDictError

    override fun setValidSpellingWordReadCache(cache: LruCache<String, Boolean>) {
        mValidSpellingWordReadCache = cache
    }

    override fun setValidSpellingWordWriteCache(cache: LruCache<String, Boolean>) {
        mValidSpellingWordWriteCache = cache
    }

    // judging by usage before adding multilingual typing, this should check primary group locale only
    override fun isForLocale(locale: Locale?): Boolean {
        return locale != null && locale == dictionaryGroups[0].locale
    }

    override fun onStartInput() {
    }

    override fun onFinishInput() {
        for (dictGroup in dictionaryGroups) {
            DictionaryFacilitator.ALL_DICTIONARY_TYPES.forEach { dictGroup.getDict(it)?.onFinishInput() }
        }
    }

    override fun isActive(): Boolean {
        return dictionaryGroups[0].locale.language.isNotEmpty()
    }

    override fun getMainLocale(): Locale {
        return dictionaryGroups[0].locale
    }

    override fun getCurrentLocale(): Locale {
        return currentlyPreferredDictionaryGroup.locale
    }

    override fun usesSameSettings(locales: List<Locale>, contacts: Boolean, apps: Boolean, personalization: Boolean): Boolean {
        if (lastMainDictStatus == MainDictStatus.ERROR &&
            JniUtils.isNativeLibraryLoaded() &&
            activeMainDictLoads.get() == 0
        ) {
            return false
        }
        val wantEmoji = Settings.getValues()?.mSuggestEmojis ?: Defaults.PREF_SUGGEST_EMOJIS
        if (lastUsedEmojiDict != null && lastUsedEmojiDict != wantEmoji) {
            return false
        }
        val dictGroup = dictionaryGroups[0] // settings are the same for all groups
        return contacts == dictGroup.hasDict(Dictionary.TYPE_CONTACTS)
                && apps == dictGroup.hasDict(Dictionary.TYPE_APPS)
                && personalization == dictGroup.hasDict(Dictionary.TYPE_USER_HISTORY)
                && locales.size == dictionaryGroups.size
                && locales.none { findDictionaryGroupWithLocale(dictionaryGroups, it) == null }
    }

    // -------------- managing (loading & closing) dictionaries ------------

    override fun resetDictionaries(
        context: Context,
        newLocale: Locale,
        useContactsDict: Boolean,
        useAppsDict: Boolean,
        usePersonalizedDicts: Boolean,
        forceReloadMainDictionary: Boolean,
        dictNamePrefix: String,
        listener: DictionaryInitializationListener?
    ) {
        Log.i(TAG, "resetDictionaries, force reloading main dictionary: $forceReloadMainDictionary")
        lastSubDictError = null

        val locales = getUsedLocales(newLocale, context)

        val subDictTypesToUse = listOfNotNull(
            Dictionary.TYPE_USER,
            if (useAppsDict) Dictionary.TYPE_APPS else null,
            if (usePersonalizedDicts) Dictionary.TYPE_USER_HISTORY else null,
            if (useContactsDict && PermissionsUtil.checkAllPermissionsGranted(context, Manifest.permission.READ_CONTACTS))
                Dictionary.TYPE_CONTACTS else null
        )

        val wantEmoji = Settings.getValues()?.mSuggestEmojis ?: Defaults.PREF_SUGGEST_EMOJIS
        val forceReloadMain = forceReloadMainDictionary || (lastUsedEmojiDict != null && lastUsedEmojiDict != wantEmoji)

        val (newDictionaryGroups, existingDictsToCleanup) =
            getNewDictGroupsAndDictsToCleanup(locales, subDictTypesToUse, forceReloadMain, dictNamePrefix, context)
        lastUsedEmojiDict = wantEmoji

        // Replace Dictionaries.
        val oldDictionaryGroups: List<DictionaryGroup>
        synchronized(this) {
            oldDictionaryGroups = dictionaryGroups
            dictionaryGroups = newDictionaryGroups
            if (hasAtLeastOneUninitializedMainDictionary()) {
                asyncReloadUninitializedMainDictionaries(context, locales, listener)
            } else if (hasAtLeastOneInitializedMainDictionary()) {
                lastMainDictStatus = MainDictStatus.LOADED
                lastMainDictError = null
            }
        }

        listener?.onUpdateMainDictionaryAvailability(hasAtLeastOneInitializedMainDictionary())

        // Clean up old dictionaries.
        existingDictsToCleanup.forEach { (locale, dictTypes) ->
            val dictGroupToCleanup = findDictionaryGroupWithLocale(oldDictionaryGroups, locale) ?: return@forEach
            for (dictType in dictTypes) {
                dictGroupToCleanup.closeDict(dictType)
            }
        }

        mValidSpellingWordWriteCache?.evictAll()
        mValidSpellingWordReadCache?.evictAll()
    }

    /** creates dictionaryGroups for [newLocales] with given [newSubDictTypes], trying to re-use existing dictionaries.
     * returns the new dictionaryGroups and unused dictionary types by locale */
    private fun getNewDictGroupsAndDictsToCleanup(
        newLocales: Collection<Locale>,
        newSubDictTypes: Collection<String>,
        forceReload: Boolean,
        dictNamePrefix: String,
        context: Context
    ): Pair<List<DictionaryGroup>, Map<Locale, List<String>>> {
        // Gather all dictionaries by locale. We may remove some from the list later.
        val existingDictsToCleanup = HashMap<Locale, MutableList<String>>()
        for (dictGroup in dictionaryGroups) {
            existingDictsToCleanup[dictGroup.locale] = DictionaryFacilitator.ALL_DICTIONARY_TYPES
                .filterTo(mutableListOf()) { dictGroup.hasDict(it) }
        }

        // create new dictionary groups and remove dictionaries to re-use from existingDictsToCleanup
        val newDictionaryGroups = mutableListOf<DictionaryGroup>()
        for (locale in newLocales) {
            // get existing dictionary group for new locale
            val oldDictGroupForLocale = findDictionaryGroupWithLocale(dictionaryGroups, locale)
            val dictTypesToCleanupForLocale = existingDictsToCleanup[locale]

            // create new or re-use already loaded main dict
            val mainDict: Dictionary?
            if (forceReload || oldDictGroupForLocale == null
                || oldDictGroupForLocale.getDict(Dictionary.TYPE_MAIN)?.isInitialized != true
            ) {
                mainDict = null // null main dicts will be loaded later in asyncReloadUninitializedMainDictionaries
            } else {
                mainDict = oldDictGroupForLocale.getDict(Dictionary.TYPE_MAIN)
                dictTypesToCleanupForLocale?.remove(Dictionary.TYPE_MAIN)
            }

            // create new or re-use already loaded sub-dicts
            val subDicts: MutableMap<String, ExpandableBinaryDictionary> = HashMap()
            for (subDictType in newSubDictTypes) {
                val subDict: ExpandableBinaryDictionary
                if (forceReload || oldDictGroupForLocale == null
                    || !oldDictGroupForLocale.hasDict(subDictType)
                ) {
                    // Create a new dictionary.
                    subDict = createSubDict(subDictType, context, locale, null, dictNamePrefix) ?: continue
                } else {
                    // Reuse the existing dictionary.
                    subDict = oldDictGroupForLocale.getSubDict(subDictType) ?: continue
                    dictTypesToCleanupForLocale?.remove(subDictType)
                }
                subDicts[subDictType] = subDict
            }
            val newDictGroup = DictionaryGroup(locale, mainDict, subDicts, context)
            newDictionaryGroups.add(newDictGroup)
        }
        return newDictionaryGroups to existingDictsToCleanup
    }

    private fun asyncReloadUninitializedMainDictionaries(
        context: Context, locales: Collection<Locale>, listener: DictionaryInitializationListener?
    ) {
        val generation = loadGeneration.incrementAndGet()
        activeMainDictLoads.incrementAndGet()
        lastMainDictStatus = MainDictStatus.LOADING
        lastMainDictError = null
        val latchForWaitingLoadingMainDictionary = CountDownLatch(1)
        mLatchForWaitingLoadingMainDictionaries = latchForWaitingLoadingMainDictionary
        scope.launch {
            val pendingResults = mutableListOf<Pair<DictionaryGroup, DictionaryFactory.MainDictLoadResult>>()
            try {
                val useEmojiDict = Settings.getValues()?.mSuggestEmojis ?: Defaults.PREF_SUGGEST_EMOJIS
                val currentGroups = synchronized(this@DictionaryFacilitatorImpl) { dictionaryGroups }
                for (locale in locales) {
                    val dictionaryGroup = findDictionaryGroupWithLocale(currentGroups, locale)
                    if (dictionaryGroup == null) {
                        Log.w(TAG, "Expected a dictionary group for $locale but none found")
                        continue
                    }
                    if (dictionaryGroup.getDict(Dictionary.TYPE_MAIN)?.isInitialized == true) {
                        continue
                    }
                    val loadResult = DictionaryFactory.createMainDictionaryCollectionWithDiagnostics(
                        context, locale, useEmojiDict
                    )
                    pendingResults.add(dictionaryGroup to loadResult)
                }
                synchronized(this@DictionaryFacilitatorImpl) {
                    if (generation == loadGeneration.get()) {
                        pendingResults.forEach { (dictGroup, loadResult) ->
                            dictGroup.setMainDict(loadResult.collection)
                        }
                        if (hasAtLeastOneInitializedMainDictionary()) {
                            lastMainDictStatus = MainDictStatus.LOADED
                            lastMainDictError = null
                        } else {
                            val failure = selectPrimaryFailure(pendingResults.map { it.second })
                            lastMainDictStatus = failure?.status ?: MainDictStatus.ERROR
                            lastMainDictError = failure?.error ?: "Main dictionary not initialized"
                        }
                    } else {
                        pendingResults.forEach { (_, loadResult) ->
                            runCatching { loadResult.collection.close() }
                        }
                    }
                }
            } catch (e: CancellationException) {
                pendingResults.forEach { (_, loadResult) ->
                    runCatching { loadResult.collection.close() }
                }
                throw e
            } catch (e: Throwable) {
                pendingResults.forEach { (_, loadResult) ->
                    runCatching { loadResult.collection.close() }
                }
                Log.e(TAG, "could not initialize main dictionaries for $locales", e)
                synchronized(this@DictionaryFacilitatorImpl) {
                    if (generation == loadGeneration.get()) {
                        lastMainDictStatus = MainDictStatus.ERROR
                        lastMainDictError = formatThrowable(e)
                    }
                }
            } finally {
                activeMainDictLoads.decrementAndGet()
                try {
                    listener?.onUpdateMainDictionaryAvailability(hasAtLeastOneInitializedMainDictionary())
                } catch (e: Throwable) {
                    Log.e(TAG, "onUpdateMainDictionaryAvailability listener failed", e)
                } finally {
                    latchForWaitingLoadingMainDictionary.countDown()
                }
            }
        }
    }

    override fun closeDictionaries() {
        onFinishInput() // the dictionaries will save updates to file
        val dictionaryGroupsToClose: List<DictionaryGroup>
        synchronized(this) {
            loadGeneration.incrementAndGet()
            lastUsedEmojiDict = null
            dictionaryGroupsToClose = dictionaryGroups
            dictionaryGroups = listOf(DictionaryGroup())
        }
        for (dictionaryGroup in dictionaryGroupsToClose) {
            for (dictType in DictionaryFacilitator.ALL_DICTIONARY_TYPES) {
                dictionaryGroup.closeDict(dictType)
            }
        }
    }

    private fun createSubDict(
        dictType: String, context: Context, locale: Locale, dictFile: File?, dictNamePrefix: String
    ): ExpandableBinaryDictionary? {
        return try {
            when (dictType) {
                Dictionary.TYPE_USER_HISTORY -> UserHistoryDictionary.getDictionary(context, locale, dictFile, dictNamePrefix)
                Dictionary.TYPE_USER -> UserBinaryDictionary.getDictionary(context, locale, dictFile, dictNamePrefix)
                Dictionary.TYPE_CONTACTS -> ContactsBinaryDictionary.getDictionary(context, locale, dictFile, dictNamePrefix)
                Dictionary.TYPE_APPS -> AppsBinaryDictionary.getDictionary(context, locale, dictFile, dictNamePrefix)
                else -> throw IllegalArgumentException("unknown dictionary type $dictType")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordSubDictError(dictType, e)
            null
        } catch (e: LinkageError) {
            recordSubDictError(dictType, e)
            null
        }
    }

    private fun recordSubDictError(dictType: String, error: Throwable) {
        Log.e(TAG, "Cannot create dictionary: $dictType", error)
        val entry = "$dictType: ${formatThrowable(error)}"
        val previous = lastSubDictError
        lastSubDictError = if (previous.isNullOrBlank()) entry else "$previous; $entry"
    }

    // The main dictionaries are loaded asynchronously. Don't cache the return value of these methods.
    override fun hasAtLeastOneInitializedMainDictionary(): Boolean =
        dictionaryGroups.any { it.getDict(Dictionary.TYPE_MAIN)?.isInitialized == true }

    override fun hasAtLeastOneUninitializedMainDictionary(): Boolean =
        dictionaryGroups.any { it.getDict(Dictionary.TYPE_MAIN)?.isInitialized != true }

    @Throws(InterruptedException::class)
    override fun waitForLoadingMainDictionaries(timeout: Long, unit: TimeUnit) {
        mLatchForWaitingLoadingMainDictionaries.await(timeout, unit)
    }

    // -------------- actual dictionary stuff like getting suggestions ------------

    override fun addToUserHistory(
        suggestion: String, wasAutoCapitalized: Boolean, ngramContext: NgramContext,
        timeStampInSeconds: Long, blockPotentiallyOffensive: Boolean
    ) {
        // Update the spelling cache before learning. Words that are not yet added to user history
        // and appear in no other language model are not considered valid.
        putWordIntoValidSpellingWordCache("addToUserHistory", suggestion)

        val words = suggestion.splitOnWhitespace().dropLastWhile { it.isEmpty() }

        // increase / decrease confidence
        if (words.size == 1) // ignore if more than a single word, which only happens with (badly working) spaceAwareGesture
            adjustConfidences(suggestion, wasAutoCapitalized)

        // Add word to user dictionary if it is in no other dictionary except user history dictionary (i.e. typed again).
        val sv = Settings.getValues()
        if (sv.mAddToPersonalDictionary // require the opt-in
            && sv.mAutoCorrectEnabled == sv.mAutoCorrectionEnabledPerUserSettings // don't add if user wants autocorrect but input field does not, see https://github.com/HeliBorg/HeliBoard/issues/427#issuecomment-1905438000
            && dictionaryGroups[0].hasDict(Dictionary.TYPE_USER_HISTORY) // require personalized suggestions
            && !wasAutoCapitalized // we can't be 100% sure about what the user intended to type, so better don't add it
            && words.size == 1 // only single words
        ) {
            addToPersonalDictionaryIfInvalidButInHistory(suggestion)
        }

        var ngramContextForCurrentWord = ngramContext
        val preferredGroup = currentlyPreferredDictionaryGroup
        for (i in words.indices) {
            val currentWord = words[i]
            val wasCurrentWordAutoCapitalized = (i == 0) && wasAutoCapitalized
            // add to history for preferred dictionary group, to avoid mixing languages in history
            addWordToUserHistory(
                preferredGroup, ngramContextForCurrentWord, currentWord,
                wasCurrentWordAutoCapitalized, timeStampInSeconds.toInt(), blockPotentiallyOffensive
            )
            ngramContextForCurrentWord = ngramContextForCurrentWord.getNextNgramContext(WordInfo(currentWord))

            // remove manually entered blacklisted words from blacklist for likely matching languages
            dictionaryGroups.filter { it.confidence == preferredGroup.confidence }.forEach {
                it.removeFromBlacklist(currentWord)
            }
        }
    }

    private fun addWordToUserHistory(
        dictionaryGroup: DictionaryGroup, ngramContext: NgramContext, word: String, wasAutoCapitalized: Boolean,
        timeStampInSeconds: Int, blockPotentiallyOffensive: Boolean
    ) {
        val userHistoryDictionary = dictionaryGroup.getSubDict(Dictionary.TYPE_USER_HISTORY) ?: return

        val mainFreq = dictionaryGroup.getDict(Dictionary.TYPE_MAIN)?.getFrequency(word) ?: Dictionary.NOT_A_PROBABILITY
        if (mainFreq == 0 && blockPotentiallyOffensive)
            return
        if (tryChangingWords)
            tryChangingWords = ngramContext.changeWordIfAfterBeginningOfSentence(changeFrom, changeTo)

        val wordToUse: String
        // Check for isBeginningOfSentenceContext too, because not all text fields auto-capitalize in this case.
        // Even if the user capitalizes manually, they most likely don't want the capitalized form suggested.
        if (wasAutoCapitalized || ngramContext.isBeginningOfSentenceContext) {
            val decapitalizedWord = word.decapitalize(dictionaryGroup.locale) // try undoing auto-capitalization
            if (isValidWord(word, DictionaryFacilitator.ALL_DICTIONARY_TYPES, dictionaryGroup)
                && !isValidWord(decapitalizedWord, DictionaryFacilitator.ALL_DICTIONARY_TYPES, dictionaryGroup)
            ) {
                // If the word was auto-capitalized and exists only as a capitalized word in the
                // dictionary, then we must not downcase it before registering it. For example,
                // the name of the contacts in start-of-sentence position would come here with the
                // wasAutoCapitalized flag: if we downcase it, we'd register a lower-case version
                // of that contact's name which would end up popping in suggestions.
                wordToUse = word
            } else {
                // If however the word is not in the dictionary, or exists as a de-capitalized word
                // only, then we consider that was a lower-case word that had been auto-capitalized.
                wordToUse = decapitalizedWord
                tryChangingWords = true
                changeFrom = word
                changeTo = wordToUse
            }
        } else {
            // HACK: We'd like to avoid adding the capitalized form of common words to the User
            // History dictionary in order to avoid suggesting them until the dictionary
            // consolidation is done.
            // TODO: Remove this hack when ready.
            val lowerCasedWord = word.lowercase(dictionaryGroup.locale)
            val lowerCaseFreqInMainDict = dictionaryGroup.getDict(Dictionary.TYPE_MAIN)?.getFrequency(lowerCasedWord)
                ?: Dictionary.NOT_A_PROBABILITY
            wordToUse = if (mainFreq < lowerCaseFreqInMainDict
                && lowerCaseFreqInMainDict >= CAPITALIZED_FORM_MAX_PROBABILITY_FOR_INSERT
            ) {
                // Use lower cased word as the word can be a distracter of the popular word.
                lowerCasedWord
            } else {
                word
            }
        }
        // We demote unrecognized words (frequency <= 0) by specifying them as "invalid".
        // We don't add words with 0-frequency (assuming they would be profanity etc.).
        val isValid = mainFreq > 0
        UserHistoryDictionary.addToDictionary(userHistoryDictionary, ngramContext, wordToUse, isValid, timeStampInSeconds)
    }

    private fun addToPersonalDictionaryIfInvalidButInHistory(word: String) {
        if (word.length <= 1) return
        val dictionaryGroup = clearlyPreferredDictionaryGroup ?: return
        val userDict = dictionaryGroup.getSubDict(Dictionary.TYPE_USER) ?: return
        val userHistoryDict = dictionaryGroup.getSubDict(Dictionary.TYPE_USER_HISTORY) ?: return
        if (isValidWord(word, DictionaryFacilitator.ALL_DICTIONARY_TYPES, dictionaryGroup))
            return // valid word, no reason to auto-add it to personal dict
        if (userDict.isInDictionary(word))
            return // should never happen, but better be safe

        // User history always reports words as invalid, so we check the frequency instead.
        // Testing shows that after 2 times adding, the frequency is 111, and then rises slowly with usage (values vary slightly).
        // 120 is after 3 uses of the word, so we simply require more than that. todo: Could be made configurable.
        // Words added to dictionaries (user and history) seem to be found only after some delay.
        // This is not too bad, but it delays adding in case a user wants to fill a dictionary using this functionality
        if (userHistoryDict.getFrequency(word) > 120) {
            scope.launch {
                // adding can throw IllegalArgumentException: Unknown URL content://user_dictionary/words
                // https://stackoverflow.com/q/41474623 https://github.com/AnySoftKeyboard/AnySoftKeyboard/issues/490
                // apparently some devices don't have a dictionary? or it's just sporadic hiccups?
                runCatching { UserDictionary.Words.addWord(userDict.mContext, word, 250, null, dictionaryGroup.locale) }
            }
        }
    }

    private fun putWordIntoValidSpellingWordCache(caller: String, originalWord: String) {
        if (mValidSpellingWordWriteCache == null)
            return

        val lowerCaseWord = originalWord.lowercase(currentLocale)
        val lowerCaseValid = isValidSpellingWord(lowerCaseWord)
        mValidSpellingWordWriteCache?.put(lowerCaseWord, lowerCaseValid)

        val capitalWord = StringUtils.capitalizeFirstAndDowncaseRest(originalWord, currentLocale)
        val capitalValid = if (lowerCaseValid) {
            true // The lower case form of the word is valid, so the upper case must be valid.
        } else {
            isValidSpellingWord(capitalWord)
        }
        mValidSpellingWordWriteCache?.put(capitalWord, capitalValid)
    }

    override fun adjustConfidences(word: String, wasAutoCapitalized: Boolean) {
        if (dictionaryGroups.size == 1 || word.contains(Constants.WORD_SEPARATOR))
            return

        // if suggestion was auto-capitalized, check against both the suggestion and the de-capitalized suggestion
        val decapitalizedSuggestion = if (wasAutoCapitalized) word.decapitalize(currentLocale) else word
        val validWord = dictionaryGroups.map { isValidWord(word, DictionaryFacilitator.ALL_DICTIONARY_TYPES, it) }
        dictionaryGroups.forEach {
            if (isValidWord(word, DictionaryFacilitator.ALL_DICTIONARY_TYPES, it)) {
                it.increaseConfidence()
                return@forEach
            }
            // also increase confidence if suggestion was auto-capitalized and the lowercase variant it valid
            if (wasAutoCapitalized && isValidWord(decapitalizedSuggestion, DictionaryFacilitator.ALL_DICTIONARY_TYPES, it)) {
                it.increaseConfidence()
            } else {
                it.decreaseConfidence()
                if (validWord.any { it })
                    it.decreaseConfidence() // if the word is valid in another language decrease confidence even more
            }
        }
    }

    /** the dictionaryGroup with most confidence, first group when tied  */
    private val currentlyPreferredDictionaryGroup: DictionaryGroup get() = dictionaryGroups.maxBy { it.confidence }

    /** the only dictionary group, or the dictionaryGroup confidence >= DictionaryGroup.MAX_CONFIDENCE if all others have 0 */
    private val clearlyPreferredDictionaryGroup: DictionaryGroup? get() {
        if (dictionaryGroups.size == 1) return dictionaryGroups.first() // confidence not used if we only have a single group

        val preferred = currentlyPreferredDictionaryGroup
        if (preferred.confidence < DictionaryGroup.MAX_CONFIDENCE) return null
        if (dictionaryGroups.any { it.confidence > 0 && it !== preferred })
            return null
        return preferred
    }

    override fun unlearnFromUserHistory(word: String, ngramContext: NgramContext,
                    timeStampInSeconds: Long, event: DictionaryFacilitator.UnlearnEvent) {
        // TODO: Decide whether or not to remove the word on BACKSPACE.
        if (event != DictionaryFacilitator.UnlearnEvent.BACKSPACE) {
            currentlyPreferredDictionaryGroup.getSubDict(Dictionary.TYPE_USER_HISTORY)?.removeUnigramEntryDynamically(word)
        }

        // Update the spelling cache after unlearning. Words that are removed from user history
        // and appear in no other language model are not considered valid.
        putWordIntoValidSpellingWordCache("unlearnFromUserHistory", word.lowercase(Locale.getDefault()))
    }

    // TODO: Revise the way to fusion suggestion results.
    override fun getSuggestionResults(
        composedData: ComposedData, ngramContext: NgramContext, keyboard: Keyboard,
        settingsValuesForSuggestion: SettingsValuesForSuggestion, sessionId: Int, inputStyle: Int
    ): SuggestionResults {
        val proximityInfoHandle = keyboard.proximityInfo.nativeProximityInfo
        val weightOfLangModelVsSpatialModel = floatArrayOf(Dictionary.NOT_A_WEIGHT_OF_LANG_MODEL_VS_SPATIAL_MODEL)

        val waitForOtherDicts = if (dictionaryGroups.size == 1) null else CountDownLatch(dictionaryGroups.size - 1)
        val suggestionsArray = Array<List<SuggestedWordInfo>?>(dictionaryGroups.size) { null }
        for (i in 1..dictionaryGroups.lastIndex) {
            scope.launch {
                suggestionsArray[i] = getSuggestions(composedData, ngramContext, settingsValuesForSuggestion, sessionId,
                    proximityInfoHandle, weightOfLangModelVsSpatialModel, dictionaryGroups[i])
                waitForOtherDicts?.countDown()
            }
        }
        suggestionsArray[0] = getSuggestions(composedData, ngramContext, settingsValuesForSuggestion, sessionId,
            proximityInfoHandle, weightOfLangModelVsSpatialModel, dictionaryGroups[0])
        val suggestionResults = SuggestionResults(
            SuggestedWords.MAX_SUGGESTIONS, ngramContext.isBeginningOfSentenceContext, false
        )
        waitForOtherDicts?.await()

        suggestionsArray.forEach {
            if (it == null) return@forEach
            suggestionResults.addAll(it)
            suggestionResults.mRawSuggestions?.addAll(it)
        }

        includeAtLeastTwoWordSuggestions(suggestionResults, suggestionsArray, composedData.mTypedWord)
        promoteContractionIfEligible(suggestionResults, composedData)
        refineSuggestionQuality(suggestionResults, composedData)
        injectMappedEmojiSuggestions(suggestionResults, composedData)

        return suggestionResults
    }

    private fun injectMappedEmojiSuggestions(
        suggestionResults: SuggestionResults,
        composedData: ComposedData,
    ) {
        if (Settings.getValues()?.mSuggestEmojis != true) return
        if (composedData.mIsBatchMode) return
        val typedWord = composedData.mTypedWord
        if (typedWord.isEmpty()) return
        if (!mainLocale.language.equals("en", ignoreCase = true)) return

        val mappedEmojis = EmojiWordSuggestionMap.lookup(typedWord)
        if (mappedEmojis.isEmpty()) return

        val topNonEmojiScore = suggestionResults
            .filterNot { it.isEmoji }
            .maxOfOrNull { it.mScore }
            ?: 100_000
        var nextScore = (topNonEmojiScore - 10).coerceAtLeast(1000)

        for (emoji in mappedEmojis) {
            if (isBlacklisted(emoji) || SupportedEmojis.isUnsupported(emoji)) continue
            if (suggestionResults.any { it.mWord == emoji }) continue
            val info = SuggestedWordInfo(
                emoji,
                "",
                nextScore,
                SuggestedWordInfo.KIND_CORRECTION,
                EmojiWordSuggestionMap.DICTIONARY,
                SuggestedWordInfo.NOT_AN_INDEX,
                SuggestedWordInfo.NOT_A_CONFIDENCE,
            )
            suggestionResults.add(info)
            suggestionResults.mRawSuggestions?.add(info)
            nextScore = (nextScore - 1).coerceAtLeast(1)
        }
    }

    private fun isTypedValidNonAcronymWord(typedWord: String, suggestionResults: SuggestionResults): Boolean {
        if (typedWord.length < 2 || isBlacklisted(typedWord)) return false
        val typedAllCaps = PredictionQualityRanker.isTypedAllCaps(typedWord)
        val locale = mainLocale
        val lower = typedWord.lowercase(locale)
        val dictValid = isValidWord(lower, DictionaryFacilitator.ALL_DICTIONARY_TYPES, dictionaryGroups[0]) ||
            isValidWord(typedWord, DictionaryFacilitator.ALL_DICTIONARY_TYPES, dictionaryGroups[0])
        if (!dictValid) return false
        if (!typedAllCaps && typedWord.length in 2..4) {
            // If suggestions contain an ALL-CAPS acronym matching typedWord (e.g. "DOI") without a non-acronym exact match,
            // do not treat the acronym entry as a valid everyday word.
            val hasUpperAcronym = suggestionResults.any {
                PredictionQualityRanker.isShortAllCapsAcronym(it.mWord) && it.mWord.equals(typedWord, ignoreCase = true)
            }
            val hasNonAcronymExact = suggestionResults.any {
                !PredictionQualityRanker.isShortAllCapsAcronym(it.mWord) && it.mWord.equals(typedWord, ignoreCase = true)
            }
            if (hasUpperAcronym && !hasNonAcronymExact) {
                return false
            }
        }
        return true
    }

    private fun refineSuggestionQuality(
        suggestionResults: SuggestionResults,
        composedData: ComposedData,
    ) {
        if (composedData.mIsBatchMode) return
        val typedWord = composedData.mTypedWord
        if (typedWord.isEmpty()) return
        val isTypedValid = isTypedValidNonAcronymWord(typedWord, suggestionResults)
        val fallbackDict = dictionaryGroups.firstOrNull()?.getDict(Dictionary.TYPE_MAIN)
            ?: Dictionary.DICTIONARY_USER_SHORTCUT
        PredictionQualityRanker.refineSuggestionResults(
            suggestionResults = suggestionResults,
            typedWord = typedWord,
            isBatchMode = composedData.mIsBatchMode,
            locale = mainLocale,
            isTypedValidNonAcronymWord = isTypedValid,
            isBlacklisted = { word -> isBlacklisted(word) },
            fallbackDict = fallbackDict,
        )
    }

    private fun isContractionAllowedForCurrentEditor(): Boolean {
        val sv = Settings.getValues() ?: return true
        val attrs = sv.mInputAttributes
        if (attrs.mNoLearning || attrs.mIsPasswordField || !attrs.mIsGeneralTextInput) {
            return false
        }
        if (InputTypeUtils.isUriOrEmailType(attrs.mInputType)) {
            return false
        }
        return true
    }

    private fun promoteContractionIfEligible(
        suggestionResults: SuggestionResults,
        composedData: ComposedData,
    ) {
        if (composedData.mIsBatchMode) return
        val typedWord = composedData.mTypedWord
        if (typedWord.isEmpty()) return
        val locale = mainLocale
        if (!locale.language.equals("en", ignoreCase = true)) return
        if (!isContractionAllowedForCurrentEditor()) return

        val contraction = ContractionRanker.suggest(typedWord, locale) ?: return
        if (isBlacklisted(contraction)) return

        suggestionResults.removeIf { it.mWord == contraction }
        suggestionResults.mRawSuggestions?.removeAll { it.mWord == contraction }

        val topScore = suggestionResults.firstOrNull()?.mScore ?: 0
        val boostedScore = maxOf(topScore + 1000, ContractionRanker.CONTRACTION_PROMOTED_SCORE)
        val sourceDict = dictionaryGroups.firstOrNull()?.getDict(Dictionary.TYPE_MAIN)
            ?: Dictionary.DICTIONARY_USER_SHORTCUT
        val promoted = SuggestedWordInfo(
            contraction,
            "",
            boostedScore,
            SuggestedWordInfo.KIND_CORRECTION or SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION,
            sourceDict,
            SuggestedWordInfo.NOT_AN_INDEX,
            SuggestedWordInfo.NOT_A_CONFIDENCE,
        )
        suggestionResults.add(promoted)
        suggestionResults.mRawSuggestions?.add(promoted)
    }

    private fun getSuggestions(
        composedData: ComposedData, ngramContext: NgramContext,
        settingsValuesForSuggestion: SettingsValuesForSuggestion, sessionId: Int,
        proximityInfoHandle: Long, weightOfLangModelVsSpatialModel: FloatArray, dictGroup: DictionaryGroup
    ): List<SuggestedWordInfo> {
        val suggestions = ArrayList<SuggestedWordInfo>()
        val weightForLocale = dictGroup.getWeightForLocale(dictionaryGroups, composedData.mIsBatchMode)
        for (dictType in DictionaryFacilitator.ALL_DICTIONARY_TYPES) {
            val dictionary = dictGroup.getDict(dictType) ?: continue
            val dictionarySuggestions = dictionary.getSuggestions(composedData, ngramContext, proximityInfoHandle,
                settingsValuesForSuggestion, sessionId, weightForLocale, weightOfLangModelVsSpatialModel
            ) ?: continue

            // For some reason "garbage" words are produced when glide typing. For user history
            // and main dictionaries we can filter them out by checking whether the dictionary
            // actually contains the word. But personal and addon dictionaries may contain shortcuts,
            // which do not pass an isInDictionary check (e.g. emojis).
            // (if the main dict contains shortcuts to non-words, this will break!)
            val checkForGarbage = composedData.mIsBatchMode && (dictType == Dictionary.TYPE_USER_HISTORY || dictType == Dictionary.TYPE_MAIN)

            for (info in dictionarySuggestions) {
                val word = info.word
                if (isBlacklisted(word) || SupportedEmojis.isUnsupported(word)) // don't add blacklisted words and unsupported emojis
                    continue
                if (checkForGarbage
                    // consider the user might use custom main dictionary containing shortcuts
                    //  assume this is unlikely to happen, and take care about common shortcuts that are not actual words (emoji, symbols)
                    && word.length > 2 // should exclude most symbol shortcuts
                    && info.mSourceDict.mDictType == dictType // dictType is always main, but info.mSourceDict.mDictType contains the actual dict (main dict is a dictionary group)
                    && !mightBeEmoji(word) // simplified check for performance reasons
                    && !dictionary.isInDictionary(word)
                )
                    continue

                if (word.length == 1 && info.mSourceDict.mDictType == Dictionary.TYPE_EMOJI && !StringUtils.mightBeEmoji(word[0].code))
                    continue

                suggestions.add(sanitizeEmojiSuggestionInfo(info))
            }
        }
        return suggestions
    }

    // Spell checker is using this, and has its own instance of DictionaryFacilitatorImpl,
    // meaning that it always has default mConfidence. So we cannot choose to only check preferred
    // locale, and instead simply return true if word is in any of the available dictionaries
    override fun isValidSpellingWord(word: String): Boolean {
        mValidSpellingWordReadCache?.get(word)?.let { return it }
        val result = dictionaryGroups.any { isValidWord(word, DictionaryFacilitator.ALL_DICTIONARY_TYPES, it) }
        mValidSpellingWordReadCache?.put(word, result)
        return result
    }

    // this is unused, so leave it for now (redirecting to isValidWord seems to defeat the purpose...)
    override fun isValidSuggestionWord(word: String): Boolean {
        return isValidWord(word, DictionaryFacilitator.ALL_DICTIONARY_TYPES, dictionaryGroups[0])
    }

    // todo: move into dictionaryGroup?
    private fun isValidWord(word: String, dictionariesToCheck: Array<String>, dictionaryGroup: DictionaryGroup): Boolean {
        if (word.isEmpty() || dictionaryGroup.isBlacklisted(word)) return false
        return dictionariesToCheck.any { dictionaryGroup.getDict(it)?.isValidWord(word) == true }
    }

    private fun isBlacklisted(word: String): Boolean = dictionaryGroups.any { it.isBlacklisted(word) }

    internal fun isWordBlacklisted(word: String): Boolean = isBlacklisted(word)

    internal fun removeFromBlacklistForTest(word: String) {
        dictionaryGroups.forEach { it.removeFromBlacklist(word) }
    }

    internal fun awaitBlacklistPersistenceForTest() {
        dictionaryGroups.forEach { it.awaitBlacklistPersistenceForTest() }
    }

    internal fun configureForUnitTest(locale: Locale, mainDict: Dictionary?, context: Context?) {
        synchronized(this) {
            dictionaryGroups = listOf(DictionaryGroup(locale, mainDict, emptyMap(), context))
            lastMainDictStatus = if (mainDict?.isInitialized == true) MainDictStatus.LOADED else MainDictStatus.UNKNOWN
        }
    }

    override fun removeWord(word: String) {
        for (dictionaryGroup in dictionaryGroups) {
            dictionaryGroup.removeWord(word)
        }
    }

    override fun clearUserHistoryDictionary(context: Context) {
        for (dictionaryGroup in dictionaryGroups) {
            dictionaryGroup.getSubDict(Dictionary.TYPE_USER_HISTORY)?.clear()
        }
    }

    override fun localesAndConfidences(): String? {
        if (dictionaryGroups.size < 2) return null
        return dictionaryGroups.joinToString(", ") { "${it.locale} ${it.confidence}" }
    }

    override fun dumpDictionaryForDebug(dictName: String) {
        val dictToDump = dictionaryGroups[0].getSubDict(dictName)
        if (dictToDump == null) {
            Log.e(TAG, ("Cannot dump $dictName. The dictionary is not being used for suggestion or cannot be dumped."))
            return
        }
        dictToDump.dumpAllWordsForDebug()
    }

    override fun getDictionaryStats(context: Context): List<DictionaryStats> =
        DictionaryFacilitator.DYNAMIC_DICTIONARY_TYPES.flatMap { dictType ->
            dictionaryGroups.mapNotNull { it.getSubDict(dictType)?.dictionaryStats }
        }

    override fun dump(context: Context) = getDictionaryStats(context).joinToString("\n")

    companion object {
        private val TAG = DictionaryFacilitatorImpl::class.java.simpleName

        // HACK: This threshold is being used when adding a capitalized entry in the User History dictionary.
        private const val CAPITALIZED_FORM_MAX_PROBABILITY_FOR_INSERT = 140

        private fun formatThrowable(t: Throwable): String {
            val msg = t.message?.trim()
            return if (msg.isNullOrEmpty()) t.javaClass.simpleName else "${t.javaClass.simpleName}: $msg"
        }

        private fun selectPrimaryFailure(
            results: List<DictionaryFactory.MainDictLoadResult>
        ): DictionaryFactory.MainDictLoadResult? {
            if (results.isEmpty()) return null
            val rank = { status: MainDictStatus ->
                when (status) {
                    MainDictStatus.ERROR -> 3
                    MainDictStatus.INVALID_DICT -> 2
                    MainDictStatus.MISSING_ASSET -> 1
                    MainDictStatus.UNKNOWN,
                    MainDictStatus.LOADING,
                    MainDictStatus.LOADED -> 0
                }
            }
            return results.maxByOrNull { rank(it.status) }
        }

        private fun findDictionaryGroupWithLocale(dictGroups: List<DictionaryGroup>?, locale: Locale): DictionaryGroup? {
            return dictGroups?.firstOrNull { it.locale == locale }
        }

        private fun getUsedLocales(mainLocale: Locale, context: Context): Collection<Locale> {
            val locales = hashSetOf(mainLocale)
            try {
                // adding secondary locales is a bit tricky since they depend on the subtype
                // but usually this is called with the selected subtype locale
                val selectedSubtype = SubtypeSettings.getSelectedSubtype(context.prefs())
                if (selectedSubtype.locale() == mainLocale) {
                    locales.addAll(getSecondaryLocales(selectedSubtype.extraValue))
                } else {
                    // probably we're called from the spell checker when using a different app as keyboard
                    // so best bet is adding all secondary locales for matching main locale
                    SubtypeSettings.getEnabledSubtypes(false).forEach {
                        if (it.locale() == mainLocale)
                            locales.addAll(getSecondaryLocales(it.extraValue))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "SubtypeSettings unavailable while resolving used locales for $mainLocale", e)
            }
            return locales
        }

        /** Include at least two non-emoji, non-typed word results if possible, so that the first two shown suggestions can be non-emoji */
        private fun includeAtLeastTwoWordSuggestions(
            suggestionResults: SuggestionResults,
            suggestionsArray: Array<List<SuggestedWordInfo>?>,
            typedWord: String
        ) {
            if (suggestionResults.size <= 2) return
            var nonEmojiNonTypedWordCount = 0
            suggestionResults.forEach {
                if (isEmojiOrTypedWord(it, typedWord)) return@forEach
                ++nonEmojiNonTypedWordCount
                if (nonEmojiNonTypedWordCount >= 2) return
            }
            val allResults = SuggestionResults(Int.MAX_VALUE, false, false)
            suggestionsArray.forEach {
                if (it == null) return@forEach
                allResults.addAll(it)
            }
            var addedWord: String? = null
            for (i in 0 until 2 - nonEmojiNonTypedWordCount) {
                val firstNonEmojiNonTypedWord = allResults.firstOrNull {
                    !suggestionResults.contains(it) && !isEmojiOrTypedWord(it, typedWord)
                        && addedWord?.compareTo(it.word, true) != 0
                } ?: continue
                // The conditions above guarantee that there are at least two EmojiOrTypedWord items
                val lastEmojiOrTypedWord = suggestionResults.last { isEmojiOrTypedWord(it, typedWord) }
                suggestionResults.remove(lastEmojiOrTypedWord)
                suggestionResults.add(firstNonEmojiNonTypedWord)
                addedWord = firstNonEmojiNonTypedWord.word
            }
        }

        private fun isEmojiOrTypedWord(info: SuggestedWordInfo, typedWord: String): Boolean =
            info.isEmoji || info.word.compareTo(typedWord, true) == 0

        /**
         * Ensures emoji suggestions from [Dictionary.TYPE_EMOJI] are NEVER marked appropriate
         * for auto-correction and cannot trigger Space auto-correct via KIND_SHORTCUT/KIND_WHITELIST.
         */
        internal fun sanitizeEmojiSuggestionInfo(info: SuggestedWordInfo): SuggestedWordInfo {
            if (info.mSourceDict?.mDictType != Dictionary.TYPE_EMOJI) return info
            val withoutAutoCorrect = info.mKindAndFlags and
                SuggestedWordInfo.KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION.inv()
            val kind = withoutAutoCorrect and 0xFF
            val safeKindAndFlags = if (
                kind == SuggestedWordInfo.KIND_SHORTCUT ||
                kind == SuggestedWordInfo.KIND_WHITELIST
            ) {
                (withoutAutoCorrect and 0xFF.inv()) or SuggestedWordInfo.KIND_CORRECTION
            } else {
                withoutAutoCorrect
            }
            if (safeKindAndFlags == info.mKindAndFlags) return info
            return SuggestedWordInfo(
                info.mWord,
                info.mPrevWordsContext,
                info.mScore,
                safeKindAndFlags,
                info.mSourceDict,
                info.mIndexOfTouchPointOfSecondWord,
                info.mAutoCommitFirstWordConfidence,
            )
        }
    }
}

/** A group of dictionaries that work together for a single language. */
private class DictionaryGroup(
    val locale: Locale = Locale(""),
    private var mainDict: Dictionary? = null,
    subDicts: Map<String, ExpandableBinaryDictionary> = emptyMap(),
    context: Context? = null
) {
    private val subDicts: ConcurrentHashMap<String, ExpandableBinaryDictionary> = ConcurrentHashMap(subDicts)

    /** Removes a word from all dynamic dictionaries in this group and unconditionally blacklists its lowercased form. */
    fun removeWord(word: String) {
        if (word.isBlank()) return
        val normalized = normalizeWord(word)
        val dynamicTypes = arrayOf(
            Dictionary.TYPE_USER_HISTORY,
            Dictionary.TYPE_USER,
            Dictionary.TYPE_CONTACTS,
            Dictionary.TYPE_APPS,
        )
        for (dictType in dynamicTypes) {
            val subDict = getSubDict(dictType) ?: continue
            subDict.removeUnigramEntryDynamically(word)
            if (normalized != word) {
                subDict.removeUnigramEntryDynamically(normalized)
            }
        }
        addToBlacklist(normalized)
    }

    // --------------- Confidence for multilingual typing -------------------

    // Confidence that the most probable language is actually the language the user is
    // typing in. For now, this is simply the number of times a word from this language
    // has been committed in a row, with an exception when typing a single word not contained
    // in this language.
    var confidence = 1

    // allow to go above max confidence, for better determination of currently preferred language
    // when decreasing confidence or getting weight factor, limit to maximum
    fun increaseConfidence() {
        confidence += 1
    }

    // If confidence is above max, drop to max confidence. This does not change weights and
    // allows conveniently typing single words not in the dictionary without affecting suggestions
    // however, when the word is valid in a different active language, this is called twice to allow for better switching
    fun decreaseConfidence() {
        if (confidence > MAX_CONFIDENCE) confidence = MAX_CONFIDENCE
        else if (confidence > 0) {
            confidence -= 1
        }
    }

    fun getWeightForLocale(groups: List<DictionaryGroup>, isGesturing: Boolean) =
        getWeightForLocale(groups, if (isGesturing) 0.05f else 0.15f)

    // might need some more tuning
    fun getWeightForLocale(groups: List<DictionaryGroup>, step: Float): Float {
        if (groups.size == 1) return 1f
        if (confidence < 2) return 1f - step * (MAX_CONFIDENCE - confidence)
        for (group in groups) {
            if (group !== this && group.confidence >= confidence) return 1f - step / 2f
        }
        return 1f
    }

    // --------------- Blacklist -------------------

    private val scope = CoroutineScope(Dispatchers.IO)
    private val blacklistFileLock = Any()
    private val pendingBlacklistWriteJobs = ConcurrentHashMap.newKeySet<Job>()

    private fun effectiveLocale(): Locale =
        if (locale.language.isNotEmpty()) locale else Locale.ROOT

    private fun normalizeWord(word: String): String =
        word.trim().lowercase(effectiveLocale())

    // words cannot be (permanently) removed from some dictionaries, so we use a blacklist for "removing" words
    private val blacklistFile = context?.let { ctx ->
        runCatching {
            val baseDir = DeviceProtectedUtils.getFilesDir(ctx)
            val file = File(baseDir.absolutePath + File.separator + "blacklists" + File.separator + locale.toLanguageTag() + ".txt")
            if (file.isDirectory) file.delete() // this apparently was an issue in some versions
            if (file.parentFile?.exists() == true || file.parentFile?.mkdirs() == true) file
            else null
        }.getOrNull()
    }

    private val blacklist: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply {
        val file = blacklistFile ?: return@apply
        if (!file.isFile) return@apply
        synchronized(blacklistFileLock) {
            try {
                file.readLines().forEach { line ->
                    val normalized = normalizeWord(line)
                    if (normalized.isNotEmpty()) {
                        add(normalized)
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Exception while trying to read blacklist from ${file.name}", e)
            }
        }
    }

    fun isBlacklisted(word: String): Boolean {
        if (word.isBlank()) return false
        return blacklist.contains(normalizeWord(word))
    }

    fun addToBlacklist(word: String) {
        val normalized = normalizeWord(word)
        if (normalized.isEmpty()) return
        if (!blacklist.add(normalized) || blacklistFile == null) return
        persistBlacklistAsync()
    }

    fun removeFromBlacklist(word: String) {
        val normalized = normalizeWord(word)
        val removedNorm = normalized.isNotEmpty() && blacklist.remove(normalized)
        val removedExact = blacklist.remove(word)
        if ((!removedNorm && !removedExact) || blacklistFile == null) return
        persistBlacklistAsync()
    }

    private fun persistBlacklistAsync() {
        val file = blacklistFile ?: return
        val job = scope.launch {
            synchronized(blacklistFileLock) {
                try {
                    if (file.isDirectory) file.delete()
                    file.parentFile?.mkdirs()
                    val snapshot = blacklist.toList().sorted()
                    if (snapshot.isEmpty()) {
                        file.writeText("")
                    } else {
                        file.writeText(snapshot.joinToString("\n") + "\n")
                    }
                } catch (e: IOException) {
                    Log.e(TAG, "Exception while trying to persist blacklist ${file.name}", e)
                }
            }
        }
        pendingBlacklistWriteJobs.add(job)
        job.invokeOnCompletion { pendingBlacklistWriteJobs.remove(job) }
    }

    fun awaitBlacklistPersistenceForTest() {
        runBlocking {
            while (true) {
                val jobs = pendingBlacklistWriteJobs.toList()
                if (jobs.isEmpty()) break
                jobs.forEach { it.join() }
            }
        }
    }

    // --------------- Dictionary handling -------------------

    fun setMainDict(newMainDict: Dictionary?) {
        // Close old dictionary if exists. Main dictionary can be assigned multiple times.
        val oldDict = mainDict
        mainDict = newMainDict
        if (oldDict != null && newMainDict !== oldDict)
            oldDict.close()
    }

    fun getDict(dictType: String): Dictionary? {
        if (dictType == Dictionary.TYPE_MAIN) {
            return mainDict
        }
        return getSubDict(dictType)
    }

    fun getSubDict(dictType: String): ExpandableBinaryDictionary? {
        return subDicts[dictType]
    }

    fun hasDict(dictType: String): Boolean {
        if (dictType == Dictionary.TYPE_MAIN) {
            return mainDict != null
        }
        return subDicts.containsKey(dictType)
    }

    fun closeDict(dictType: String) {
        val dict = if (Dictionary.TYPE_MAIN == dictType) {
            mainDict
        } else {
            subDicts.remove(dictType)
        }
        dict?.close()
    }

    companion object {
        private val TAG = DictionaryGroup::class.java.simpleName
        const val MAX_CONFIDENCE = 2
    }
}
