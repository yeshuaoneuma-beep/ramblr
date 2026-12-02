package com.trevornk.ramblr

import android.app.Application
import com.yeshua.rhemacadence.keyboard.KeyboardAiPolishBridgeRegistry
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry

/**
 * Application entry point for Rhema Cadence.
 * Registers [RhemaKeyboardBridgeStub] and [KeyboardAiPolishAdapter] at process startup so
 * [com.yeshua.rhemacadence.keyboard.RhemaLatinIME] receives host bridges even on a cold IME boot.
 */
class RhemaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardBridgeStub(this))
        KeyboardAiPolishBridgeRegistry.register(KeyboardAiPolishAdapter(this))
    }
}
