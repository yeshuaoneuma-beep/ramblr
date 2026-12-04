package com.trevornk.ramblr

import android.content.Context
import android.content.Intent
import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry

/**
 * Phase K1/K2.1 implementation of [RhemaKeyboardBridge].
 * Voice hooks remain no-ops until voice dictation wiring lands, while [KeyboardEngineStatus]
 * snapshots from `:keyboard` are cached thread-safely for Settings/diagnostics.
 */
class RhemaKeyboardBridgeStub(context: Context) : RhemaKeyboardBridge {
    private val appContext = context.applicationContext ?: context

    @Volatile
    private var latestEngineStatus: KeyboardEngineStatus = KeyboardEngineStatus.UNINITIALIZED

    override fun getLatestEngineStatus(): KeyboardEngineStatus = latestEngineStatus

    override fun onVoiceKeyTapped() = Unit

    override fun onOpenKeyboardSettings() {
        val intent = Intent(appContext, KeyboardSettingsActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        appContext.startActivity(intent)
    }

    override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) = Unit

    override fun onKeyboardHidden() = Unit

    override fun isVoiceDictationAvailable(): Boolean = false

    override fun onEngineStatusUpdated(status: KeyboardEngineStatus) {
        latestEngineStatus = status
    }

    companion object {
        fun getCurrentEngineStatus(): KeyboardEngineStatus {
            val bridge = RhemaKeyboardBridgeRegistry.get()
            val fromBridge = bridge.getLatestEngineStatus()
            if (fromBridge != KeyboardEngineStatus.UNINITIALIZED) {
                return fromBridge
            }
            return (bridge as? RhemaKeyboardBridgeStub)?.getLatestEngineStatus()
                ?: KeyboardEngineStatus.UNINITIALIZED
        }
    }
}
