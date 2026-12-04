package com.trevornk.ramblr

import android.content.Intent
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RhemaKeyboardBridgeTest {

    @After
    fun tearDown() {
        // Restore process-startup bridge so sibling tests stay unaffected
        val app = RuntimeEnvironment.getApplication()
        val aiAdapter = KeyboardAiPolishAdapter(app)
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardHostBridge(app, aiAdapter))
    }

    @Test
    fun `registry defaults to NO_OP on reset and supports register`() {
        RhemaKeyboardBridgeRegistry.reset()
        val noOp = RhemaKeyboardBridgeRegistry.get()
        assertSame(RhemaKeyboardBridge.NO_OP, noOp)
        assertFalse(noOp.isVoiceDictationAvailable())
        noOp.onVoiceKeyTapped()
        noOp.onOpenKeyboardSettings()
        noOp.onEditorChanged("com.example", 1, 2)
        noOp.onKeyboardHidden()

        var voiceTapped = false
        val custom = object : RhemaKeyboardBridge {
            override fun onVoiceKeyTapped() {
                voiceTapped = true
            }

            override fun onOpenKeyboardSettings() = Unit
            override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) = Unit
            override fun onKeyboardHidden() = Unit
            override fun isVoiceDictationAvailable(): Boolean = true
        }
        RhemaKeyboardBridgeRegistry.register(custom)
        assertSame(custom, RhemaKeyboardBridgeRegistry.get())
        assertTrue(RhemaKeyboardBridgeRegistry.get().isVoiceDictationAvailable())
        RhemaKeyboardBridgeRegistry.get().onVoiceKeyTapped()
        assertTrue(voiceTapped)
    }

    @Test
    fun `application startup registers RhemaKeyboardHostBridge`() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(app is RhemaApplication)
        assertTrue(RhemaKeyboardBridgeRegistry.get() is RhemaKeyboardHostBridge)
        assertTrue(RhemaKeyboardBridgeRegistry.get().isVoiceDictationAvailable())
    }

    @Test
    fun `stub returns false for voice availability and opens KeyboardSettingsActivity with NEW_TASK`() {
        val app = RuntimeEnvironment.getApplication()
        val stub = RhemaKeyboardBridgeStub(app)
        assertFalse(stub.isVoiceDictationAvailable())
        stub.onVoiceKeyTapped()
        stub.onEditorChanged("com.example.editor", 1, 0)
        stub.onKeyboardHidden()

        stub.onOpenKeyboardSettings()

        val startedIntent = shadowOf(app).nextStartedActivity
        assertNotNull("onOpenKeyboardSettings should start KeyboardSettingsActivity", startedIntent)
        assertEquals(KeyboardSettingsActivity::class.java.name, startedIntent.component?.className)
        assertTrue((startedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }
}
