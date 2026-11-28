// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.view.inputmethod.EditorInfo
import helium314.keyboard.latin.LatinIME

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
}
