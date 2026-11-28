package com.trevornk.ramblr

import android.app.Application
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry

/**
 * Application entry point for Rhema Cadence.
 * Registers [RhemaKeyboardBridgeStub] at process startup so [com.yeshua.rhemacadence.keyboard.RhemaLatinIME]
 * receives the host bridge even on a cold IME boot.
 */
class RhemaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardBridgeStub(this))
    }
}
