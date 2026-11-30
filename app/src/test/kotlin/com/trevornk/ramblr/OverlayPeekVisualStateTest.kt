package com.trevornk.ramblr

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.view.View
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * K2.4C (Section A2) regression suite locking collapsed/peeked floating overlay visual state:
 * - Unpeeked: edgeDockPillView is INVISIBLE / alpha=0f while button is VISIBLE / alpha=1f.
 * - Peeked: edgeDockPillView is VISIBLE / alpha=1f (higher elevation than button), accent bar is VISIBLE / alpha=1f,
 *   and button + bubbleSoundwave + bubbleHaloRing are INVISIBLE / alpha=0f.
 * - Root overlayView remains permanently View.VISIBLE.
 * - Asynchronous callbacks (stopPulse, applyButtonAppearance, applyOverlayAppearance, onIdleUi)
 *   never unhide the circular button or hide the vertical center accent bar while peeked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlayPeekVisualStateTest {

    class TestService : WhisperAccessibilityService()

    private class FakeRecordingEngine(
        cacheDir: File,
        private val stateMachine: RecordingStateMachine,
    ) : RecordingEngine(cacheDir, stateMachine) {
        override fun start(onFinished: (Result) -> Unit, onChunk: (ByteArray, Int) -> Unit): Boolean =
            stateMachine.tryStartRecording()

        override fun awaitTeardown(timeoutMs: Long): Boolean = true
        override fun isReaderTeardownPending(): Boolean = false
    }

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        app.getSharedPreferences("ramblr", Context.MODE_PRIVATE).edit().clear().commit()
        WhisperAccessibilityService.setMainActivityForeground(false)
        WhisperAccessibilityService.setOverlayForceVisibleOverride(false)
        ActiveDictationHostRegistry.resetForTest()
    }

    @After
    fun tearDown() {
        ActiveDictationHostRegistry.resetForTest()
        WhisperAccessibilityService.setMainActivityForeground(false)
        WhisperAccessibilityService.setOverlayForceVisibleOverride(false)
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        app.getSharedPreferences("ramblr", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun buildService(): TestService {
        val service = Robolectric.buildService(TestService::class.java, null).create().get()
        val runtimeListener = WhisperAccessibilityService::class.java.getDeclaredField("runtimeListener")
            .apply { isAccessible = true }.get(service) as RuntimeListener
        val runtime = DictationRuntime(
            app,
            runtimeListener,
            InMemoryDictationSessionLeaseRegistry(),
            cloudLiveFactory = { null },
        ) { cacheDir, stateMachine -> FakeRecordingEngine(cacheDir, stateMachine) }
        WhisperAccessibilityService::class.java.getDeclaredField("runtimeInstance")
            .apply { isAccessible = true }.set(service, runtime)
        WhisperAccessibilityService::class.java.getDeclaredMethod("showOverlay")
            .apply { isAccessible = true }.invoke(service)
        idle()
        return service
    }

    private fun getField(service: WhisperAccessibilityService, name: String): Any? =
        WhisperAccessibilityService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service)

    @Test
    fun `peeked edge dock hides circular button cleanly and keeps accent bar visible across appearance callbacks`() {
        val service = buildService()
        try {
            val overlay = getField(service, "overlayView") as View
            val button = getField(service, "button") as View
            val pill = service.edgeDockPillView!!
            val accentBar = service.edgeDockAccentBar!!
            val soundwave = service.bubbleSoundwave!!
            val halo = service.bubbleHaloRing!!
            val isPeekedField = WhisperAccessibilityService::class.java.getDeclaredField("isPeeked")
                .apply { isAccessible = true }

            // Initial unpeeked state: button visible, pill invisible, root overlay VISIBLE
            assertEquals(View.VISIBLE, overlay.visibility)
            assertEquals(View.VISIBLE, button.visibility)
            assertEquals(1f, button.alpha, 0.001f)
            assertEquals(View.INVISIBLE, pill.visibility)
            assertEquals(0f, pill.alpha, 0.001f)
            assertTrue("Edge dock pill must sit above circular button", pill.elevation > button.elevation)

            // Transition to peeked state
            WhisperAccessibilityService::class.java.getDeclaredMethod("attemptAutoPeek")
                .apply { isAccessible = true }.invoke(service)
            idle()

            assertTrue(isPeekedField.getBoolean(service))
            assertEquals(View.VISIBLE, overlay.visibility)
            assertEquals(View.VISIBLE, pill.visibility)
            assertEquals(1f, pill.alpha, 0.001f)
            assertEquals(View.VISIBLE, accentBar.visibility)
            assertEquals(1f, accentBar.alpha, 0.001f)
            assertEquals(View.INVISIBLE, button.visibility)
            assertEquals(0f, button.alpha, 0.001f)
            assertEquals(View.INVISIBLE, soundwave.visibility)
            assertEquals(0f, soundwave.alpha, 0.001f)
            assertEquals(View.INVISIBLE, halo.visibility)
            assertEquals(0f, halo.alpha, 0.001f)

            // Invoke stopPulse, applyButtonAppearance, applyOverlayAppearance, and onIdleUi while peeked
            WhisperAccessibilityService::class.java.getDeclaredMethod("stopPulse")
                .apply { isAccessible = true }.invoke(service)
            WhisperAccessibilityService::class.java.getDeclaredMethod("applyButtonAppearance", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(service, 0xFF3E78FF.toInt())
            service.applyOverlayAppearance()
            (getField(service, "runtimeListener") as RuntimeListener).onIdleUi()
            idle()

            assertTrue(isPeekedField.getBoolean(service))
            assertEquals(View.VISIBLE, overlay.visibility)
            assertEquals(View.VISIBLE, pill.visibility)
            assertEquals(1f, pill.alpha, 0.001f)
            assertEquals(View.VISIBLE, accentBar.visibility)
            assertEquals(1f, accentBar.alpha, 0.001f)
            assertEquals(View.INVISIBLE, button.visibility)
            assertEquals(0f, button.alpha, 0.001f)
            assertEquals(View.INVISIBLE, soundwave.visibility)
            assertEquals(View.INVISIBLE, halo.visibility)

            // Restoring from peek restores circular button and hides pill
            service.restoreFromPeekIfPeeked()
            idle()

            assertFalse(isPeekedField.getBoolean(service))
            assertEquals(View.VISIBLE, overlay.visibility)
            assertEquals(View.VISIBLE, button.visibility)
            assertEquals(1f, button.alpha, 0.001f)
            assertEquals(View.INVISIBLE, pill.visibility)
            assertEquals(0f, pill.alpha, 0.001f)

            // Re-peek then tear down via removeOverlay: isPeeked resets to false
            WhisperAccessibilityService::class.java.getDeclaredMethod("attemptAutoPeek")
                .apply { isAccessible = true }.invoke(service)
            idle()
            assertTrue(isPeekedField.getBoolean(service))

            WhisperAccessibilityService::class.java.getDeclaredMethod("removeOverlay")
                .apply { isAccessible = true }.invoke(service)
            assertFalse(isPeekedField.getBoolean(service))
            assertNotNull(service)
        } finally {
            service.onDestroy()
        }
    }
}
