package com.trevornk.ramblr

import android.content.Context
import android.content.Intent
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge

/**
 * Phase K1 stub implementation of [RhemaKeyboardBridge].
 * Voice hooks are no-ops until K2 wires Rhema Cadence dictation into `:keyboard`.
 */
class RhemaKeyboardBridgeStub(context: Context) : RhemaKeyboardBridge {
    private val appContext = context.applicationContext ?: context

    override fun onVoiceKeyTapped() = Unit

    override fun onOpenKeyboardSettings() {
        val intent = Intent(appContext, MainActivity::class.java).apply {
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
}
