// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

/**
 * Narrow one-way callback boundary from the isolated `:keyboard` IME module up to `:app`.
 *
 * Phase K1 registers a safe no-op/settings stub from `:app`; subsequent phases wire voice dictation
 * and AI toolbar actions without coupling `:keyboard` to `:app` internals.
 */
interface RhemaKeyboardBridge {
    fun onVoiceKeyTapped()
    fun onOpenKeyboardSettings()
    fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int)
    fun onKeyboardHidden()
    fun isVoiceDictationAvailable(): Boolean
    fun onEngineStatusUpdated(status: KeyboardEngineStatus) = Unit

    companion object {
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
