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
        val app = RuntimeEnvironment.getApplication()
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardHostBridge(app, KeyboardAiPolishAdapter(app)))
    }

    @Test
    fun `host bridge defaults to UNINITIALIZED and caches latest KeyboardEngineStatus`() {
        val app = RuntimeEnvironment.getApplication()
        val bridge = RhemaKeyboardHostBridge(app, KeyboardAiPolishAdapter(app))
        RhemaKeyboardBridgeRegistry.register(bridge)

        assertEquals(KeyboardEngineStatus.UNINITIALIZED, bridge.getLatestEngineStatus())
        assertEquals(KeyboardEngineStatus.UNINITIALIZED, RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus())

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

        assertEquals(ready, bridge.getLatestEngineStatus())
        assertEquals(ready, RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus())

        val degraded = ready.copy(
            mainDictStatus = MainDictStatus.ERROR,
            mainDictError = "Corrupt dictionary",
            updatedAtMs = 123456999L,
        )
        bridge.onEngineStatusUpdated(degraded)
        assertEquals(degraded, RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus())
    }

    @Test
    fun `NO_OP bridge accepts status updates safely and current status falls back to UNINITIALIZED`() {
        RhemaKeyboardBridgeRegistry.reset()
        val noOp = RhemaKeyboardBridgeRegistry.get()
        assertSame(com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge.NO_OP, noOp)

        noOp.onEngineStatusUpdated(
            KeyboardEngineStatus.UNINITIALIZED.copy(jniLoaded = true, mainDictStatus = MainDictStatus.LOADED, updatedAtMs = 1L),
        )
        assertEquals(KeyboardEngineStatus.UNINITIALIZED, RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus())
    }
}
