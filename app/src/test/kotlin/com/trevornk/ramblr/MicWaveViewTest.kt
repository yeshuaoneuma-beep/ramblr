package com.trevornk.ramblr

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Unit tests for [MicWaveView] / [MicWaveMotion]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MicWaveViewTest {

    @Test fun `levels are clamped and the newest one wins`() {
        val wave = MicWaveView(RuntimeEnvironment.getApplication())
        wave.setActive(true)
        wave.push(0.2f)
        assertEquals(0.2f, wave.targetForTest(), 0f)
        wave.push(1.4f)
        assertEquals(1f, wave.targetForTest(), 0f)
        wave.push(-3f)
        assertEquals(0f, wave.targetForTest(), 0f)
    }

    @Test fun `stopping forgets the level so the next recording starts flat`() {
        val wave = MicWaveView(RuntimeEnvironment.getApplication())
        wave.setActive(true)
        wave.push(0.8f)
        wave.setActive(false)
        wave.setActive(true)
        assertEquals(0f, wave.targetForTest(), 0f)
    }

    @Test fun `system animations off makes the wave static`() {
        val app = RuntimeEnvironment.getApplication()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val wave = MicWaveView(app)
        wave.setActive(true)
        assertTrue(wave.reducedMotionForTest())
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        wave.setActive(false)
        wave.setActive(true)
        assertFalse(wave.reducedMotionForTest())
    }
}
