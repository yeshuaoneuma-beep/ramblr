// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.view.inputmethod.EditorInfo
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.getDisplayContext
import java.lang.ref.WeakReference

/**
 * Rhema Cadence full software keyboard IME backed by HeliBoard's [LatinIME].
 */
class RhemaLatinIME : LatinIME() {

    private val liveReloadRunnable = Runnable { performLiveReload() }

    override fun onCreate() {
        KeyboardRuntimeInit.ensureInitialized(applicationContext)
        super.onCreate()
        activeInstance = WeakReference(this)
    }

    override fun onDestroy() {
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        mHandler.removeCallbacks(liveReloadRunnable)
        super.onDestroy()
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

    private fun performLiveReload() {
        runCatching {
            KeyboardIconsSet.needsReload = true
            KeyboardIconsSet.instance.loadIcons(this)
            if (RichInputMethodManager.isInitialized()) {
                RichInputMethodManager.getInstance().refreshSubtypeCaches()
            }
            loadSettings()
            mKeyboardSwitcher.markThemeNeedsReloadOnly()
            if (isInputViewShown) {
                mKeyboardSwitcher.updateKeyboardTheme(getDisplayContext())
                if (mKeyboardSwitcher.mainKeyboardView != null) {
                    mKeyboardSwitcher.reloadMainKeyboard()
                    refreshSuggestionStripAfterLiveReload()
                }
            }
        }.onFailure { t ->
            Log.w("RhemaLatinIME", "Live reload failed", t)
        }
    }

    private fun postClearPersonalizedHistory() {
        mHandler.post {
            runCatching { clearPersonalizedHistory() }
                .onFailure { t -> Log.w("RhemaLatinIME", "Failed to clear personalized history", t) }
        }
    }

    companion object {
        @Volatile
        private var activeInstance: WeakReference<RhemaLatinIME>? = null

        @JvmStatic
        fun requestLiveReload() {
            val ime = activeInstance?.get()
            if (ime == null) {
                KeyboardSwitcher.getInstance().markThemeNeedsReloadOnly()
                return
            }
            ime.mHandler.removeCallbacks(ime.liveReloadRunnable)
            ime.mHandler.post(ime.liveReloadRunnable)
        }

        internal fun clearPersonalizedHistoryIfActive() {
            activeInstance?.get()?.postClearPersonalizedHistory()
        }
    }
}
