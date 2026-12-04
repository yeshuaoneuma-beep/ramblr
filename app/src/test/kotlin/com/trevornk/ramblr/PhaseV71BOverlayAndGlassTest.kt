package com.trevornk.ramblr

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.cardview.widget.CardView
import com.google.android.material.materialswitch.MaterialSwitch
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhaseV71BOverlayAndGlassTest {

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("ramblr", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        WhisperAccessibilityService.setRhemaKeyboardVisible(false)
        WhisperAccessibilityService.setMainActivityForeground(false)
    }

    @After
    fun tearDown() {
        WhisperAccessibilityService.setRhemaKeyboardVisible(false)
        WhisperAccessibilityService.setMainActivityForeground(false)
        WhisperAccessibilityService.instance = null
    }

    private fun View.allViews(): Sequence<View> = sequence {
        yield(this@allViews)
        if (this@allViews is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).allViews())
        }
    }

    @Test
    fun `parkDropZoneBounds and isInParkDropZone accurately detect bottom-center drop target`() {
        val zone = parkDropZoneBounds(
            screenLeft = 0,
            screenW = 1080,
            screenH = 2400,
            zoneWidth = 360,
            zoneHeight = 100,
            bottomMargin = 80,
            hitPaddingPx = 40,
        )
        assertEquals(320, zone.left)
        assertEquals(760, zone.right)
        assertEquals(2180, zone.top)
        assertEquals(2360, zone.bottom)

        // Centered ring dropped inside bottom-center drop zone -> true
        assertTrue(isInParkDropZone(ringX = 480, ringY = 2210, ringSize = 120, zone = zone))
        // Ring near top or far edge -> false
        assertFalse(isInParkDropZone(ringX = 10, ringY = 1000, ringSize = 120, zone = zone))
        assertFalse(isInParkDropZone(ringX = 940, ringY = 2210, ringSize = 120, zone = zone))
    }

    @Test
    fun `resolveLiveWindowGlassStyle scales 0, 50, and 100 percent cleanly for dark and light modes`() {
        val dark0 = resolveLiveWindowGlassStyle(0, 0xFF141418.toInt(), 0xFF26262C.toInt(), isDarkMode = true)
        assertEquals(255, dark0.backdropAlpha)
        assertEquals(0xFF141418.toInt(), dark0.backdropColor)
        assertEquals(0xFF26262C.toInt(), dark0.borderColor)
        assertEquals(0f, dark0.adaptiveShadowRadiusDp, 0.001f)
        assertEquals(255, Color.alpha(dark0.secondaryButtonFillColor))

        val dark50 = resolveLiveWindowGlassStyle(50, 0xFF141418.toInt(), 0xFF26262C.toInt(), isDarkMode = true)
        assertTrue(dark50.backdropAlpha in 120..135)
        assertTrue(dark50.adaptiveShadowRadiusDp in 1.5f..3.5f)
        assertTrue(Color.alpha(dark50.secondaryButtonFillColor) >= 135)

        val dark100 = resolveLiveWindowGlassStyle(100, 0xFF141418.toInt(), 0xFF26262C.toInt(), isDarkMode = true)
        assertEquals(0, dark100.backdropAlpha)
        assertEquals(0, Color.alpha(dark100.backdropColor))
        assertTrue("Glass rim border must remain visible at 100%", Color.alpha(dark100.borderColor) >= 100)
        assertTrue("Secondary button backing must keep readable floor", Color.alpha(dark100.secondaryButtonFillColor) >= 135)
        assertEquals(3.5f, dark100.adaptiveShadowRadiusDp, 0.001f)

        val light100 = resolveLiveWindowGlassStyle(100, 0xFFFFFFFF.toInt(), 0xFFE5E7EB.toInt(), isDarkMode = false)
        assertEquals(0, light100.backdropAlpha)
        assertTrue(Color.alpha(light100.borderColor) >= 100)
        assertTrue(Color.alpha(light100.secondaryButtonFillColor) >= 135)
        assertEquals(3.5f, light100.adaptiveShadowRadiusDp, 0.001f)
    }

    @Test
    fun `WhisperAccessibilityService live window glass chrome never mutates view or window alpha or visibility`() {
        val service = Robolectric.buildService(WhisperAccessibilityService::class.java, null).create().get()
        WhisperAccessibilityService::class.java.getDeclaredMethod("showOverlay")
            .apply { isAccessible = true }.invoke(service)
        WhisperAccessibilityService::class.java.getDeclaredMethod("ensureLiveWindowAttached")
            .apply { isAccessible = true }.invoke(service)

        val winView = service.liveWindowView
        val winParams = service.liveWindowParams
        assertNotNull(winView)
        assertNotNull(winParams)
        winView!!.alpha = 1f
        winParams!!.alpha = 1f

        OverlayAppearancePrefs.setLiveWindowTransparencyPercent(service, 100)
        service.applyLiveWindowTransparency()
        shadowOf(Looper.getMainLooper()).idle()

        // BLASTSyncEngine & AOD invariants: never View.GONE, never mutate liveWindowView.alpha or liveWindowParams.alpha
        assertEquals(View.VISIBLE, winView.visibility)
        assertEquals(1f, winView.alpha, 0f)
        assertEquals(1f, winParams.alpha, 0f)
        val bg = winView.background as? GradientDrawable
        assertNotNull("Expected GradientDrawable backdrop on liveWindowView", bg)
        assertEquals(0, Color.alpha(bg!!.color!!.defaultColor))
    }

    @Test
    fun `OverlayAppearanceActivity persists auto-hide switch, restore parked row, and 0-100 glass slider with flat hairline UI`() {
        val app = RuntimeEnvironment.getApplication()
        OverlayAppearancePrefs.setBubbleParked(app, true)

        val activity = Robolectric.buildActivity(OverlayAppearanceActivity::class.java).setup().get()
        val root = activity.window.decorView

        assertTrue("Zero RadioButton allowed", root.allViews().none { it is RadioButton })
        assertTrue("Zero RadioGroup allowed", root.allViews().none { it is RadioGroup })
        assertTrue("Zero CardView allowed", root.allViews().none { it is CardView })

        // Auto-hide switch row toggles and persists
        val autoHideRow = root.allViews().first { v ->
            v.isClickable && v.findViewWithTag<TextView>("title")?.text?.toString() == "Auto-hide while Rhema keyboard is open"
        }
        assertFalse(OverlayAppearancePrefs.isAutoHideWhileKeyboardOpen(app))
        autoHideRow.performClick()
        assertTrue(OverlayAppearancePrefs.isAutoHideWhileKeyboardOpen(app))
        val autoHideSwitch = autoHideRow.allViews().filterIsInstance<MaterialSwitch>().first()
        assertTrue(autoHideSwitch.isChecked)

        // Restore parked bubble row is visible while parked, hides after restore
        val restoreRow = root.allViews().first { v ->
            v.isClickable && v.findViewWithTag<TextView>("title")?.text?.toString() == "Restore parked bubble"
        }
        assertEquals(View.VISIBLE, restoreRow.visibility)
        restoreRow.performClick()
        assertFalse(OverlayAppearancePrefs.isBubbleParked(app))
        assertEquals(View.GONE, restoreRow.visibility)

        // Live window glass transparency slider updates readout and persists
        val seekBar = root.findViewWithTag<SeekBar>("live_window_glass_seekbar")
        val readout = root.findViewWithTag<TextView>("live_window_glass_readout")
        assertNotNull(seekBar)
        assertNotNull(readout)
        assertEquals("0% · Solid glass", readout.text.toString())

        seekBar.progress = 100
        assertEquals(100, OverlayAppearancePrefs.getLiveWindowTransparencyPercent(app))
        assertEquals("100% · Crystal-clear glass", readout.text.toString())
    }

    @Test
    fun `LiveTranscriptionActivity glass slider updates in place without rebuilding view tree and uses zero RadioButton or CardView`() {
        val app = RuntimeEnvironment.getApplication()
        val activity = Robolectric.buildActivity(LiveTranscriptionActivity::class.java).setup().get()
        val root = activity.window.decorView

        assertTrue("Zero RadioButton allowed", root.allViews().none { it is RadioButton })
        assertTrue("Zero RadioGroup allowed", root.allViews().none { it is RadioGroup })
        assertTrue("Zero CardView allowed", root.allViews().none { it is CardView })

        val seekBar = root.findViewWithTag<SeekBar>("live_window_glass_seekbar")
        val readout = root.findViewWithTag<TextView>("live_window_glass_readout")
        assertNotNull(seekBar)
        assertNotNull(readout)
        assertEquals(100, seekBar.max)

        seekBar.progress = 72
        assertEquals(72, OverlayAppearancePrefs.getLiveWindowTransparencyPercent(app))
        assertEquals("72% · Frosted glass", readout.text.toString())
        assertTrue("SeekBar must stay mounted in place while dragging", seekBar === root.findViewWithTag<SeekBar>("live_window_glass_seekbar"))
    }
}
