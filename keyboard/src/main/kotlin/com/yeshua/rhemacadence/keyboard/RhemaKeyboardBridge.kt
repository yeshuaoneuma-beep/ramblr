// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

/**
 * Pure `:keyboard` voice dictation UI phase emitted by the `:app` host bridge.
 */
enum class VoiceDictationPhase {
    IDLE,
    RECORDING,
    TRANSCRIBING,
    CLEANING,
    STATUS,
    LIVE_PAUSED,
    LIVE_RECONCILIATION,
}

/**
 * Immutable UI snapshot pushed from `:app` into `:keyboard`'s [KeyboardVoiceHost].
 */
data class VoiceDictationUiState(
    val phase: VoiceDictationPhase = VoiceDictationPhase.IDLE,
    val statusText: String = "",
    val partialText: String = "",
    val countdownText: String? = null,
    val audioLevel: Float = 0f,
    val isError: Boolean = false,
    val isLiveConnected: Boolean = false,
    val isLiveDisconnected: Boolean = false,
    val canInsertPaused: Boolean = false,
    val canUseBatch: Boolean = false,
)

/**
 * Active IME voice surface attached to [RhemaKeyboardBridge] while [RhemaLatinIME] is alive.
 * `:app` communicates back to `:keyboard` strictly through this narrow interface.
 */
interface KeyboardVoiceHost {
    fun onVoiceStateChanged(state: VoiceDictationUiState)
    fun commitDictatedText(text: String, rawText: String? = null): Boolean
    fun isSensitiveOrIncognitoEditor(): Boolean
    fun currentEditorPackageName(): String?
}

/**
 * Pure `:keyboard` descriptor of a supported inline translation language.
 */
data class KeyboardTranslationLanguage(
    val code: String,
    val englishName: String,
    val nativeName: String,
)

/**
 * Pure `:keyboard` result type returned asynchronously from [RhemaKeyboardBridge.translateInlineText].
 */
sealed class KeyboardTranslationResult {
    data class Success(val translatedText: String) : KeyboardTranslationResult()
    data class Failure(val userMessage: String) : KeyboardTranslationResult()
    data object Cancelled : KeyboardTranslationResult()
}

/**
 * Narrow one-way callback boundary from the isolated `:keyboard` IME module up to `:app`.
 *
 * `:app` registers its concrete host bridge at process startup via [RhemaKeyboardBridgeRegistry];
 * `:keyboard` never imports or references `:app`.
 */
interface RhemaKeyboardBridge {
    fun onVoiceKeyTapped()
    fun onOpenKeyboardSettings()
    fun onOpenKeyboardSettingsPage(pageKey: String) {
        onOpenKeyboardSettings()
    }
    fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int)
    fun onKeyboardShown() = Unit
    fun onKeyboardHidden()
    fun isVoiceDictationAvailable(): Boolean
    fun onEngineStatusUpdated(status: KeyboardEngineStatus) = Unit
    fun getLatestEngineStatus(): KeyboardEngineStatus = KeyboardEngineStatus.UNINITIALIZED
    fun attachVoiceHost(host: KeyboardVoiceHost?) = Unit
    fun onVoiceCancelRequested() = Unit
    fun onVoiceContinueLiveRequested() = Unit
    fun onVoiceFinishPausedRequested() = Unit
    fun onVoiceKeepLiveRequested() = Unit
    fun onVoiceUseBatchRequested() = Unit
    fun isFloatingBubbleParked(): Boolean = false
    fun isFloatingBubbleAvailable(): Boolean = false
    fun onToggleFloatingBubbleParked(): Boolean = false
    fun setBubbleParkedStateListener(listener: ((Boolean) -> Unit)?) = Unit
    fun getTranslationLanguages(): List<KeyboardTranslationLanguage> = emptyList()
    fun getInlineTranslateSourceCode(): String = "auto"
    fun setInlineTranslateSourceCode(code: String) = Unit
    fun getInlineTranslateTargetCode(): String = "en"
    fun setInlineTranslateTargetCode(code: String) = Unit
    fun isInlineTranslateAvailable(): Boolean = false
    fun translateInlineText(
        text: String,
        sourceCode: String,
        targetCode: String,
        onResult: (KeyboardTranslationResult) -> Unit,
    ) {
        onResult(KeyboardTranslationResult.Failure("Translation is not configured"))
    }
    fun cancelInlineTranslation() = Unit
    fun onHostTrimMemory(level: Int) = Unit
    fun onHostDestroyed() = Unit

    companion object {
        const val SETTINGS_PAGE_CLIPBOARD = "clipboard"
        const val SETTINGS_PAGE_THEME = "theme"
        const val SETTINGS_PAGE_LANGUAGES = "languages"

        val NO_OP: RhemaKeyboardBridge = object : RhemaKeyboardBridge {
            override fun onVoiceKeyTapped() = Unit
            override fun onOpenKeyboardSettings() = Unit
            override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) = Unit
            override fun onKeyboardHidden() = Unit
            override fun isVoiceDictationAvailable(): Boolean = false
        }
    }
}

/**
 * Process-wide registry holding the active [RhemaKeyboardBridge].
 * Defaults to [RhemaKeyboardBridge.NO_OP] so `:keyboard` never crashes if `:app` has not
 * registered a host implementation.
 */
object RhemaKeyboardBridgeRegistry {
    @Volatile
    private var current: RhemaKeyboardBridge = RhemaKeyboardBridge.NO_OP

    fun register(bridge: RhemaKeyboardBridge) {
        current = bridge
    }

    fun reset() {
        current = RhemaKeyboardBridge.NO_OP
    }

    fun get(): RhemaKeyboardBridge = current
}
