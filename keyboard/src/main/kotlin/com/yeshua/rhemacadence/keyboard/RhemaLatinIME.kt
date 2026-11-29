// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.view.inputmethod.EditorInfo
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Log

/**
 * Rhema Cadence full software keyboard IME backed by HeliBoard's [LatinIME].
 */
class RhemaLatinIME : LatinIME() {

    override fun onCreate() {
        KeyboardRuntimeInit.ensureInitialized(applicationContext)
        super.onCreate()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        RhemaKeyboardBridgeRegistry.get().onEditorChanged(
            packageName = attribute?.packageName,
            inputType = attribute?.inputType ?: 0,
            imeOptions = attribute?.imeOptions ?: 0,
        )
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        RhemaKeyboardBridgeRegistry.get().onKeyboardHidden()
    }

    override fun onVoiceInputKeyTapped() {
        val bridge = RhemaKeyboardBridgeRegistry.get()
        if (bridge.isVoiceDictationAvailable()) {
            bridge.onVoiceKeyTapped()
        } else {
            super.onVoiceInputKeyTapped()
        }
    }

    override fun launchSettings() {
        super.launchSettings()
        RhemaKeyboardBridgeRegistry.get().onOpenKeyboardSettings()
    }

    override fun onEngineStatusChanged() {
        runCatching {
            val facilitator = getDictionaryFacilitator()
            val settingsValues = Settings.getValues()
            val prefs = runCatching { DeviceProtectedUtils.getSharedPreferences(this) }.getOrNull()
            val currentSubtype = if (RichInputMethodManager.isInitialized()) {
                runCatching { RichInputMethodManager.getInstance().currentSubtype }.getOrNull()
            } else {
                null
            }
            val localeTag = currentSubtype?.locale?.toLanguageTag()
                ?.takeIf { it.isNotBlank() }
                ?: settingsValues?.mLocale?.toLanguageTag()?.takeIf { it.isNotBlank() }
                ?: facilitator.mainLocale.toLanguageTag()
            val subtypeLabel = currentSubtype?.fullDisplayName.orEmpty()

            val resetError = mLastFacilitatorResetError
            val facilitatorStatus = facilitator.getMainDictStatus()
            val mainDictStatus = if (facilitatorStatus == MainDictStatus.UNKNOWN && !resetError.isNullOrBlank()) {
                MainDictStatus.ERROR
            } else {
                facilitatorStatus
            }
            val mainDictError = facilitator.getLastMainDictError() ?: resetError

            val suggestionsEnabledByUser = prefs?.getBoolean(
                Settings.PREF_SHOW_SUGGESTIONS,
                Defaults.PREF_SHOW_SUGGESTIONS,
            ) ?: Defaults.PREF_SHOW_SUGGESTIONS
            val autoCorrectEnabledByUser = settingsValues?.mAutoCorrectionEnabledPerUserSettings
                ?: prefs?.getBoolean(Settings.PREF_AUTO_CORRECTION, Defaults.PREF_AUTO_CORRECTION)
                ?: Defaults.PREF_AUTO_CORRECTION

            val status = KeyboardEngineStatus(
                jniLoaded = JniUtils.isNativeLibraryLoaded(),
                jniError = JniUtils.getLoadError(),
                activeLocaleTag = localeTag,
                activeSubtypeLabel = subtypeLabel,
                mainDictStatus = mainDictStatus,
                mainDictError = mainDictError,
                subDictError = facilitator.getLastSubDictError(),
                suggestionsEnabledByUser = suggestionsEnabledByUser,
                autoCorrectEnabledByUser = autoCorrectEnabledByUser,
                suggestionsActiveForField = settingsValues?.mSuggestionsEnabled ?: false,
                autoCorrectActiveForField = settingsValues?.mAutoCorrectEnabled ?: false,
                updatedAtMs = System.currentTimeMillis(),
            )
            RhemaKeyboardBridgeRegistry.get().onEngineStatusUpdated(status)
        }.onFailure { t ->
            Log.w("RhemaLatinIME", "Failed to publish KeyboardEngineStatus", t)
        }
    }
}
