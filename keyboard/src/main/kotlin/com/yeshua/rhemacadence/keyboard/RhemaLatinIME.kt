// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.os.Handler
import android.os.Looper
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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
        clearSizePreviewLift(notifyListener = true)
        mHandler.removeCallbacks(liveReloadRunnable)
        super.onDestroy()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        // Ironclad auto-reset: switching to any other app/package immediately cancels preview lift.
        if (previewLiftActive.get()) {
            val hostPkg = previewLiftHostPackage.get()
            if (hostPkg.isNullOrBlank() || attribute?.packageName != hostPkg) {
                clearSizePreviewLift(notifyListener = true)
            }
        }
        super.onStartInput(attribute, restarting)
        RhemaKeyboardBridgeRegistry.get().onEditorChanged(
            packageName = attribute?.packageName,
            inputType = attribute?.inputType ?: 0,
            imeOptions = attribute?.imeOptions ?: 0,
        )
    }

    override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(editorInfo, restarting)
        if (consumePendingResizeMode()) {
            mHandler.post { mKeyboardSwitcher.showResizeOverlay() }
        }
        if (isPreviewLiftActiveForPackage(editorInfo?.packageName)) {
            mHandler.post { mKeyboardSwitcher.applySizePreviewLiftState() }
        } else if (previewLiftActive.get()) {
            clearSizePreviewLift(notifyListener = true)
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (isInputViewShown && consumePendingResizeMode()) {
            mKeyboardSwitcher.showResizeOverlay()
        }
        if (isInputViewShown && isPreviewLiftActiveForCurrentHost()) {
            mKeyboardSwitcher.applySizePreviewLiftState()
        }
    }

    override fun onWindowHidden() {
        pendingResizeMode.set(false)
        clearSizePreviewLift(notifyListener = true)
        mKeyboardSwitcher.dismissResizeOverlay()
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
            if (mKeyboardSwitcher.isShowingResizeOverlay()) {
                // Critical in-place reload rule: never tear down InputView while resize overlay is mounted.
                loadSettings()
                mKeyboardSwitcher.reloadKeyboardInPlace()
                return
            }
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

    private fun setResizeModeActive(enabled: Boolean) {
        if (enabled) {
            mKeyboardSwitcher.showResizeOverlay()
        } else {
            mKeyboardSwitcher.dismissResizeOverlay()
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

        private val pendingResizeMode = AtomicBoolean(false)

        // Ephemeral in-memory Lift-to-Test state (NEVER persisted to SharedPreferences).
        private val previewLiftActive = AtomicBoolean(false)
        private val previewLiftTargetTopPx = AtomicInteger(0)
        private val previewLiftHostPackage = AtomicReference<String?>(null)

        @Volatile
        private var sizePreviewLiftListenerRef: WeakReference<((Boolean) -> Unit)>? = null

        @JvmStatic
        fun setSizePreviewLiftListener(listener: ((Boolean) -> Unit)?) {
            sizePreviewLiftListenerRef = if (listener != null) WeakReference(listener) else null
        }

        @JvmStatic
        fun requestSizePreviewLift(active: Boolean, targetTopPx: Int, hostPackage: String?) {
            if (active) {
                previewLiftTargetTopPx.set(targetTopPx.coerceAtLeast(0))
                previewLiftHostPackage.set(hostPackage)
                previewLiftActive.set(true)
                val ime = activeInstance?.get()
                if (ime != null && ime.isInputViewShown) {
                    ime.mHandler.post { ime.mKeyboardSwitcher.applySizePreviewLiftState() }
                }
            } else {
                clearSizePreviewLift(notifyListener = false)
            }
        }

        @JvmStatic
        fun clearSizePreviewLift(notifyListener: Boolean = true) {
            val wasActive = previewLiftActive.getAndSet(false)
            previewLiftTargetTopPx.set(0)
            previewLiftHostPackage.set(null)
            val ime = activeInstance?.get()
            if (ime != null) {
                ime.mHandler.post { ime.mKeyboardSwitcher.applySizePreviewLiftState() }
            }
            if (wasActive && notifyListener) {
                val listener = sizePreviewLiftListenerRef?.get()
                if (listener != null) {
                    val mainLooper = Looper.getMainLooper()
                    if (Looper.myLooper() == mainLooper) {
                        listener.invoke(false)
                    } else {
                        Handler(mainLooper).post { listener.invoke(false) }
                    }
                }
            }
        }

        @JvmStatic
        fun isSizePreviewLiftActive(): Boolean = previewLiftActive.get()

        @JvmStatic
        fun getPreviewLiftTargetTopPx(): Int = previewLiftTargetTopPx.get()

        @JvmStatic
        fun getPreviewLiftHostPackage(): String? = previewLiftHostPackage.get()

        @JvmStatic
        fun isPreviewLiftActiveForPackage(packageName: String?): Boolean {
            if (!previewLiftActive.get()) return false
            val host = previewLiftHostPackage.get()
            return !host.isNullOrBlank() && host == packageName
        }

        @JvmStatic
        fun isPreviewLiftActiveForCurrentHost(): Boolean {
            if (!previewLiftActive.get()) return false
            val pkg = activeInstance?.get()?.currentInputEditorInfo?.packageName
            return isPreviewLiftActiveForPackage(pkg)
        }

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

        /**
         * Requests interactive on-keyboard resize mode.
         * If the IME is currently visible, enters/exits immediately; otherwise queues a one-shot
         * pending flag consumed on next IME open (and cleared on hide).
         */
        @JvmStatic
        fun requestResizeMode(enabled: Boolean) {
            val ime = activeInstance?.get()
            if (ime != null && ime.isInputViewShown) {
                pendingResizeMode.set(false)
                ime.mHandler.post { ime.setResizeModeActive(enabled) }
            } else {
                pendingResizeMode.set(enabled)
            }
        }

        @JvmStatic
        fun isPendingResizeMode(): Boolean = pendingResizeMode.get()

        @JvmStatic
        fun consumePendingResizeMode(): Boolean = pendingResizeMode.getAndSet(false)

        @JvmStatic
        fun clearPendingResizeMode() {
            pendingResizeMode.set(false)
        }

        internal fun clearPersonalizedHistoryIfActive() {
            activeInstance?.get()?.postClearPersonalizedHistory()
        }
    }
}
