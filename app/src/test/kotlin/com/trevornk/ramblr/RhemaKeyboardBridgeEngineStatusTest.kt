// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.trevornk.ramblr

import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RhemaKeyboardBridgeEngineStatusTest {

    @After
    fun tearDown() {
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardBridgeStub(RuntimeEnvironment.getApplication()))
    }

    @Test
    fun `stub defaults to UNINITIALIZED and caches latest KeyboardEngineStatus`() {
        val app = RuntimeEnvironment.getApplication()
        val stub = RhemaKeyboardBridgeStub(app)
        RhemaKeyboardBridgeRegistry.register(stub)

        assertEquals(KeyboardEngineStatus.UNINITIALIZED, stub.getLatestEngineStatus())
        assertEquals(KeyboardEngineStatus.UNINITIALIZED, RhemaKeyboardBridgeStub.getCurrentEngineStatus())

        val ready = KeyboardEngineStatus(
            jniLoaded = true,
            jniError = null,
            activeLocaleTag = "en-GB",
            activeSubtypeLabel = "English (UK)",
            mainDictStatus = MainDictStatus.LOADED,
            mainDictError = null,
            subDictError = null,
            suggestionsEnabledByUser = true,
            autoCorrectEnabledByUser = true,
            suggestionsActiveForField = true,
            autoCorrectActiveForField = false,
            updatedAtMs = 123456789L,
        )

        RhemaKeyboardBridgeRegistry.get().onEngineStatusUpdated(ready)

        assertEquals(ready, stub.getLatestEngineStatus())
        assertEquals(ready, RhemaKeyboardBridgeStub.getCurrentEngineStatus())

        val degraded = ready.copy(
            mainDictStatus = MainDictStatus.ERROR,
            mainDictError = "Corrupt dictionary",
            updatedAtMs = 123456999L,
        )
        stub.onEngineStatusUpdated(degraded)
        assertEquals(degraded, RhemaKeyboardBridgeStub.getCurrentEngineStatus())
    }

    @Test
    fun `NO_OP bridge accepts status updates safely and current status falls back to UNINITIALIZED`() {
        RhemaKeyboardBridgeRegistry.reset()
        val noOp = RhemaKeyboardBridgeRegistry.get()
        assertSame(com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge.NO_OP, noOp)

        noOp.onEngineStatusUpdated(
            KeyboardEngineStatus.UNINITIALIZED.copy(jniLoaded = true, mainDictStatus = MainDictStatus.LOADED, updatedAtMs = 1L),
        )
        assertEquals(KeyboardEngineStatus.UNINITIALIZED, RhemaKeyboardBridgeStub.getCurrentEngineStatus())
    }
}
