// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import helium314.keyboard.latin.DictionaryFacilitator
import helium314.keyboard.latin.DictionaryFacilitatorImpl
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.utils.DictionaryInfoUtils
import helium314.keyboard.latin.utils.JniUtils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SuggestionDefaultsAndEngineStatusTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        File(DictionaryInfoUtils.getWordListCacheDirectory(context)).deleteRecursively()
    }

    @Test
    fun `suggestion and autocorrect defaults match K2_1 policy`() {
        assertTrue(Defaults.PREF_SHOW_SUGGESTIONS)
        assertTrue(Defaults.PREF_AUTO_CORRECTION)
        assertTrue(Defaults.PREF_MORE_AUTO_CORRECTION)
        assertTrue(Defaults.PREF_BIGRAM_PREDICTIONS)
        assertFalse(Defaults.PREF_ALWAYS_SHOW_SUGGESTIONS)
    }

    @Test
    fun `footer summary formats uninitialized, native error, dict states, field gates, and sub-dict warnings`() {
        assertEquals("Engine: Not initialized", KeyboardEngineStatus.UNINITIALIZED.toFooterSummary())

        val noJni = KeyboardEngineStatus.UNINITIALIZED.copy(
            jniLoaded = false,
            jniError = "UnsatisfiedLinkError: missing libjni_latinime.so",
            updatedAtMs = 1L,
        )
        assertEquals(
            "Engine: Native library unavailable (UnsatisfiedLinkError: missing libjni_latinime.so)",
            noJni.toFooterSummary(),
        )

        val ready = KeyboardEngineStatus(
            jniLoaded = true,
            jniError = null,
            activeLocaleTag = "en-US",
            activeSubtypeLabel = "English (US)",
            mainDictStatus = MainDictStatus.LOADED,
            mainDictError = null,
            subDictError = null,
            suggestionsEnabledByUser = true,
            autoCorrectEnabledByUser = true,
            suggestionsActiveForField = true,
            autoCorrectActiveForField = true,
            updatedAtMs = 100L,
        )
        val readySummary = ready.toFooterSummary()
        assertTrue(readySummary.contains("Engine: Ready"))
        assertTrue(readySummary.contains("English (US) (en-US)"))
        assertTrue(readySummary.contains("Dict: Loaded"))
        assertTrue(readySummary.contains("Suggestions: On • Auto-correct: On"))

        val pausedSuggestions = ready.copy(suggestionsActiveForField = false, autoCorrectActiveForField = false)
        assertTrue(pausedSuggestions.toFooterSummary().contains("Suggestions: Paused for field"))

        val pausedAutoCorrect = ready.copy(autoCorrectActiveForField = false)
        assertTrue(pausedAutoCorrect.toFooterSummary().contains("Suggestions: On • Auto-correct: Paused for field"))

        val userOff = ready.copy(suggestionsEnabledByUser = false, suggestionsActiveForField = false)
        assertTrue(userOff.toFooterSummary().contains("Suggestions: Off"))

        val autoCorrectOff = ready.copy(autoCorrectEnabledByUser = false, autoCorrectActiveForField = false)
        assertTrue(autoCorrectOff.toFooterSummary().contains("Suggestions: On • Auto-correct: Off"))

        val missingAsset = ready.copy(mainDictStatus = MainDictStatus.MISSING_ASSET, subDictError = "user: SecurityException")
        val missingSummary = missingAsset.toFooterSummary()
        assertTrue(missingSummary.contains("Engine: Degraded"))
        assertTrue(missingSummary.contains("Dict: Missing asset"))
        assertTrue(missingSummary.contains("Sub-dict warning: user: SecurityException"))

        val invalidDict = ready.copy(mainDictStatus = MainDictStatus.INVALID_DICT, mainDictError = "bad header")
        assertTrue(invalidDict.toFooterSummary().contains("Dict: Invalid (bad header)"))

        val loadError = ready.copy(mainDictStatus = MainDictStatus.ERROR, mainDictError = "IO failed")
        assertTrue(loadError.toFooterSummary().contains("Dict: Error (IO failed)"))

        val loading = ready.copy(mainDictStatus = MainDictStatus.LOADING)
        val loadingSummary = loading.toFooterSummary()
        assertTrue(loadingSummary.contains("Engine: Loading"))
        assertTrue(loadingSummary.contains("Dict: Loading"))
    }

    @Test
    fun `facilitator completes main dict latch and records error without deadlock when JNI is unavailable`() {
        assertFalse(JniUtils.isNativeLibraryLoaded())
        val facilitator = DictionaryFacilitatorImpl()
        val lastAvailability = AtomicBoolean(true)
        val callbackLatch = CountDownLatch(1)
        try {
            facilitator.resetDictionaries(
                context,
                Locale.US,
                false,
                false,
                false,
                false,
                "",
                DictionaryFacilitator.DictionaryInitializationListener { available ->
                    lastAvailability.set(available)
                    if (!available) {
                        callbackLatch.countDown()
                    }
                },
            )
            facilitator.waitForLoadingMainDictionaries(5, TimeUnit.SECONDS)
            assertTrue(callbackLatch.await(2, TimeUnit.SECONDS))
            assertTrue(facilitator.isForLocale(Locale.US))
            assertFalse(facilitator.hasAtLeastOneInitializedMainDictionary())
            assertFalse(lastAvailability.get())
            assertEquals(MainDictStatus.ERROR, facilitator.getMainDictStatus())
            assertFalse(facilitator.getLastMainDictError().isNullOrBlank())
        } finally {
            facilitator.closeDictionaries()
        }
    }

    @Test
    fun `facilitator survives One UI UserDictionary SecurityException and records subDictError`() {
        val restrictedContext = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver {
                throw SecurityException("Samsung One UI UserDictionary denied")
            }
        }
        val facilitator = DictionaryFacilitatorImpl()
        try {
            facilitator.resetDictionaries(
                restrictedContext,
                Locale.US,
                false,
                false,
                false,
                false,
                "",
                null,
            )
            facilitator.waitForLoadingMainDictionaries(5, TimeUnit.SECONDS)

            assertTrue(facilitator.isForLocale(Locale.US))
            val subDictError = facilitator.getLastSubDictError()
            assertNotNull(subDictError)
            assertTrue(subDictError!!.contains("SecurityException"))
            assertTrue(subDictError.contains("Samsung One UI UserDictionary denied"))
            assertEquals(MainDictStatus.ERROR, facilitator.getMainDictStatus())
            assertFalse(facilitator.getLastMainDictError().isNullOrBlank())
        } finally {
            facilitator.closeDictionaries()
        }
    }
}
