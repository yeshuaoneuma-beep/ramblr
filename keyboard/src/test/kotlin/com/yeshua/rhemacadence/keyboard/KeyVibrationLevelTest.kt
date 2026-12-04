// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.os.Vibrator
import android.view.View
import android.view.inputmethod.EditorInfo
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowVibrator
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyVibrationLevelTest {

    private lateinit var context: Context
    private lateinit var vibrator: Vibrator

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        ShadowVibrator.reset()
        vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        shadowOf(vibrator).setHasVibrator(true)
        shadowOf(vibrator).setHasAmplitudeControl(true)
        Settings.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        AudioAndHapticFeedbackManager.init(context)
        AudioAndHapticFeedbackManager.getInstance().onRingerModeChanged(false)
    }

    @After
    fun tearDown() {
        AudioAndHapticFeedbackManager.getInstance().onRingerModeChanged(false)
        ShadowVibrator.reset()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private fun resetVibratorRecording(hasAmplitudeControl: Boolean) {
        ShadowVibrator.reset()
        shadowOf(vibrator).setHasVibrator(true)
        shadowOf(vibrator).setHasAmplitudeControl(hasAmplitudeControl)
    }

    @Test
    fun `four vibration levels have monotonic durations and amplitudes and clean parsing`() {
        assertEquals(4, KeyVibrationLevel.entries.size)
        assertEquals(KeyVibrationLevel.OFF, KeyVibrationLevel.fromKey(null))
        assertEquals(KeyVibrationLevel.OFF, KeyVibrationLevel.fromKey("unknown"))
        assertEquals(KeyVibrationLevel.OFF, KeyVibrationLevel.fromKey("off"))
        assertEquals(KeyVibrationLevel.LIGHT, KeyVibrationLevel.fromKey("light"))
        assertEquals(KeyVibrationLevel.MEDIUM, KeyVibrationLevel.fromKey("medium"))
        assertEquals(KeyVibrationLevel.STRONG, KeyVibrationLevel.fromKey("strong"))
        assertEquals(KeyVibrationLevel.OFF, KeyVibrationLevel.fromLegacyBoolean(false))
        assertEquals(KeyVibrationLevel.MEDIUM, KeyVibrationLevel.fromLegacyBoolean(true))

        val levels = listOf(
            KeyVibrationLevel.OFF,
            KeyVibrationLevel.LIGHT,
            KeyVibrationLevel.MEDIUM,
            KeyVibrationLevel.STRONG,
        )
        for (i in 0 until levels.lastIndex) {
            val curr = levels[i]
            val next = levels[i + 1]
            assertTrue("keyPressDurationMs must strictly increase", curr.keyPressDurationMs < next.keyPressDurationMs)
            assertTrue("keyPressAmplitude must strictly increase", curr.keyPressAmplitude < next.keyPressAmplitude)
            assertTrue("longPressDurationMs must strictly increase", curr.longPressDurationMs < next.longPressDurationMs)
            assertTrue("longPressAmplitude must be non-decreasing", curr.longPressAmplitude <= next.longPressAmplitude)
            assertTrue("gestureDurationMs must strictly increase", curr.gestureDurationMs < next.gestureDurationMs)
            assertTrue("gestureAmplitude must strictly increase", curr.gestureAmplitude < next.gestureAmplitude)
        }
        assertEquals(Defaults.PREF_VIBRATION_LEVEL, KeyVibrationLevel.OFF.key)
    }

    @Test
    fun `legacy vibrate_on boolean migrates seamlessly to OFF or MEDIUM and controller stays backwards-compatible`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        assertEquals(KeyVibrationLevel.OFF, Settings.readVibrationLevel(prefs))
        assertFalse(KeyboardSettingsController.isVibrationEnabled(context))

        // Legacy boolean true without PREF_VIBRATION_LEVEL -> MEDIUM
        prefs.edit().putBoolean(Settings.PREF_VIBRATE_ON, true).commit()
        assertEquals(KeyVibrationLevel.MEDIUM, Settings.readVibrationLevel(prefs))
        assertEquals(KeyVibrationLevel.MEDIUM, KeyboardSettingsController.getKeyVibrationLevel(context))
        assertTrue(KeyboardSettingsController.isVibrationEnabled(context))

        // Legacy boolean false without PREF_VIBRATION_LEVEL -> OFF
        prefs.edit().putBoolean(Settings.PREF_VIBRATE_ON, false).commit()
        assertEquals(KeyVibrationLevel.OFF, Settings.readVibrationLevel(prefs))
        assertFalse(KeyboardSettingsController.isVibrationEnabled(context))

        // Explicit level overrides legacy boolean and keeps PREF_VIBRATE_ON synced
        KeyboardSettingsController.setKeyVibrationLevel(context, KeyVibrationLevel.STRONG)
        assertEquals(KeyVibrationLevel.STRONG, KeyboardSettingsController.getKeyVibrationLevel(context))
        assertTrue(prefs.getBoolean(Settings.PREF_VIBRATE_ON, false))
        assertTrue(KeyboardSettingsController.isVibrationEnabled(context))

        KeyboardSettingsController.setVibrationEnabled(context, false)
        assertEquals(KeyVibrationLevel.OFF, KeyboardSettingsController.getKeyVibrationLevel(context))
        assertFalse(prefs.getBoolean(Settings.PREF_VIBRATE_ON, true))

        KeyboardSettingsController.setVibrationEnabled(context, true)
        assertEquals(KeyVibrationLevel.MEDIUM, KeyboardSettingsController.getKeyVibrationLevel(context))
        assertTrue(prefs.getBoolean(Settings.PREF_VIBRATE_ON, false))
    }

    @Test
    fun `AudioAndHapticFeedbackManager honors amplitude control, fallback, DND, NO_HAPTICS, and preview`() {
        val manager = AudioAndHapticFeedbackManager.getInstance()
        val dummyView = View(context)

        // OFF -> never vibrates
        resetVibratorRecording(hasAmplitudeControl = true)
        KeyboardSettingsController.setKeyVibrationLevel(context, KeyVibrationLevel.OFF)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))
        manager.onSettingsChanged(Settings.getValues())
        manager.performHapticFeedback(dummyView, HapticEvent.KEY_PRESS)
        assertFalse(shadowOf(vibrator).isVibrating)

        // LIGHT with amplitude control -> exact 8ms
        resetVibratorRecording(hasAmplitudeControl = true)
        KeyboardSettingsController.setKeyVibrationLevel(context, KeyVibrationLevel.LIGHT)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))
        manager.onSettingsChanged(Settings.getValues())
        manager.performHapticFeedback(dummyView, HapticEvent.KEY_PRESS)
        assertTrue(shadowOf(vibrator).isVibrating)
        assertEquals(KeyVibrationLevel.LIGHT.keyPressDurationMs, shadowOf(vibrator).milliseconds)

        // LONG PRESS at STRONG -> 34ms
        resetVibratorRecording(hasAmplitudeControl = true)
        KeyboardSettingsController.setKeyVibrationLevel(context, KeyVibrationLevel.STRONG)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(EditorInfo(), false, context.packageName))
        manager.onSettingsChanged(Settings.getValues())
        manager.performHapticFeedback(dummyView, HapticEvent.KEY_LONG_PRESS)
        assertTrue(shadowOf(vibrator).isVibrating)
        assertEquals(KeyVibrationLevel.STRONG.longPressDurationMs, shadowOf(vibrator).milliseconds)

        // GESTURE_MOVE at STRONG -> 12ms
        resetVibratorRecording(hasAmplitudeControl = true)
        manager.performHapticFeedback(dummyView, HapticEvent.GESTURE_MOVE)
        assertTrue(shadowOf(vibrator).isVibrating)
        assertEquals(KeyVibrationLevel.STRONG.gestureDurationMs, shadowOf(vibrator).milliseconds)

        // NO_HAPTICS -> suppressed
        resetVibratorRecording(hasAmplitudeControl = true)
        manager.performHapticFeedback(dummyView, HapticEvent.NO_HAPTICS)
        assertFalse(shadowOf(vibrator).isVibrating)

        // DND mode -> suppressed when PREF_VIBRATE_IN_DND_MODE is false
        resetVibratorRecording(hasAmplitudeControl = true)
        manager.onRingerModeChanged(true)
        manager.performHapticFeedback(dummyView, HapticEvent.KEY_PRESS)
        assertFalse(shadowOf(vibrator).isVibrating)
        manager.onRingerModeChanged(false)

        // Preview pulse: no-op for OFF, fires 14ms for MEDIUM
        resetVibratorRecording(hasAmplitudeControl = true)
        manager.previewVibrationLevel(context, KeyVibrationLevel.OFF)
        assertFalse(shadowOf(vibrator).isVibrating)
        manager.previewVibrationLevel(context, KeyVibrationLevel.MEDIUM)
        assertTrue(shadowOf(vibrator).isVibrating)
        assertEquals(KeyVibrationLevel.MEDIUM.keyPressDurationMs, shadowOf(vibrator).milliseconds)

        // Device WITHOUT amplitude control -> still vibrates cleanly with fallback duration 22ms
        resetVibratorRecording(hasAmplitudeControl = false)
        manager.performHapticFeedback(dummyView, HapticEvent.KEY_PRESS)
        assertTrue(shadowOf(vibrator).isVibrating)
        assertEquals(KeyVibrationLevel.STRONG.keyPressDurationMs, shadowOf(vibrator).milliseconds)

        // Settings.onSharedPreferenceChanged updates AudioAndHapticFeedbackManager live
        resetVibratorRecording(hasAmplitudeControl = true)
        DeviceProtectedUtils.getSharedPreferences(context).edit()
            .putString(Settings.PREF_VIBRATION_LEVEL, KeyVibrationLevel.LIGHT.key)
            .commit()
        manager.performHapticFeedback(dummyView, HapticEvent.KEY_PRESS)
        assertTrue(shadowOf(vibrator).isVibrating)
        assertEquals(KeyVibrationLevel.LIGHT.keyPressDurationMs, shadowOf(vibrator).milliseconds)
    }
}
