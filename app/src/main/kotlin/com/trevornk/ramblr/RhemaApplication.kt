package com.trevornk.ramblr

import android.app.Application
import com.yeshua.rhemacadence.keyboard.KeyboardAiPolishBridgeRegistry
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry

/**
 * Application entry point for Rhema Cadence.
 * Registers [KeyboardAiPolishAdapter] and [RhemaKeyboardHostBridge] at process startup so
 * [com.yeshua.rhemacadence.keyboard.RhemaLatinIME] receives live host bridges even on a cold IME boot.
 */
class RhemaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val aiPolishAdapter = KeyboardAiPolishAdapter(this)
        KeyboardAiPolishBridgeRegistry.register(aiPolishAdapter)
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardHostBridge(this, aiPolishAdapter))
    }
}
