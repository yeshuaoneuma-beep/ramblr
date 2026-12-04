// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.ToolbarKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnifiedToolbarDrawerPoolTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        KeyboardOverflowToolsRegistry.clearExtensionTools()
        Settings.init(context)
        AccessibilityUtils.init(context)
        AudioAndHapticFeedbackManager.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )
        themedContext = ContextThemeWrapper(context, KeyboardTheme.getKeyboardTheme(context).mStyleId)
    }

    @After
    fun tearDown() {
        RhemaKeyboardBridgeRegistry.reset()
        KeyboardOverflowToolsRegistry.clearExtensionTools()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun `unpinning VOICE puts mic in overflow drawer automatically and pinning SETTINGS or AI_POLISH prevents duplication`() {
        // Default toolbar pins EMOJI, CLIPBOARD, VOICE -> none of them appear in drawer
        val initialDrawerIds = OverflowToolsLayoutStore.getActiveTools(context).map { it.id }
        assertFalse("emoji" in initialDrawerIds)
        assertFalse("clipboard" in initialDrawerIds)
        assertFalse("voice" in initialDrawerIds)
        assertTrue("settings" in initialDrawerIds)
        assertTrue("ai_polish" in initialDrawerIds)

        // Unpin VOICE from toolbar -> voice automatically appears in overflow drawer
        KeyboardSettingsController.setToolbarKeys(context, listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD))
        val afterUnpinVoice = OverflowToolsLayoutStore.getActiveTools(context).map { it.id }
        assertTrue("Unpinned VOICE must appear in drawer", "voice" in afterUnpinVoice)
        assertFalse("emoji" in afterUnpinVoice)
        assertFalse("clipboard" in afterUnpinVoice)

        // Pin SETTINGS and AI_POLISH on toolbar -> zero duplication in drawer (active or hidden)
        KeyboardSettingsController.setToolbarKeys(
            context,
            listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.SETTINGS, ToolbarKey.AI_POLISH),
        )
        val afterPinSettings = OverflowToolsLayoutStore.resolve(context)
        assertFalse("Pinned settings must not duplicate in active drawer", afterPinSettings.activeTools.any { it.id == "settings" })
        assertFalse("Pinned settings must not appear in hidden drawer", afterPinSettings.hiddenTools.any { it.id == "settings" })
        assertFalse("Pinned ai_polish must not duplicate in active drawer", afterPinSettings.activeTools.any { it.id == "ai_polish" })
        assertTrue("Unpinned voice stays available in drawer", afterPinSettings.activeTools.any { it.id == "voice" })

        // Unpin SETTINGS -> immediately returns to drawer and remains non-removable
        KeyboardSettingsController.setToolbarKeys(context, listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE))
        val afterUnpinSettings = OverflowToolsLayoutStore.getActiveTools(context).map { it.id }
        assertTrue("Unpinned settings must return to drawer", "settings" in afterUnpinSettings)
        assertFalse("Unpinned settings remains non-removable", OverflowToolsLayoutStore.removeTool(context, "settings"))
    }

    @Test
    fun `1-for-1 toolbar and drawer swap preserves MAX_TOOLBAR_ICONS cap with zero duplicates and zero lost tools`() {
        val fullSeven = listOf(
            ToolbarKey.EMOJI,
            ToolbarKey.CLIPBOARD,
            ToolbarKey.VOICE,
            ToolbarKey.AI_POLISH,
            ToolbarKey.UNDO,
            ToolbarKey.REDO,
            ToolbarKey.SETTINGS,
        )
        KeyboardSettingsController.setToolbarKeys(context, fullSeven)
        assertEquals(MAX_TOOLBAR_ICONS, KeyboardSettingsController.getToolbarKeys(context).size)

        val drawerBefore = OverflowToolsLayoutStore.getActiveTools(context).map { it.id }
        val dpadIndexBefore = drawerBefore.indexOf("dpad")
        assertTrue(dpadIndexBefore >= 0)
        assertFalse("settings" in drawerBefore)
        assertFalse("ai_polish" in drawerBefore)

        // Swap drawer's "dpad" onto toolbar slot 6 (displacing SETTINGS)
        val swapResult = ToolbarDragSwapHelper.swapOrReplaceWithDisplaced(
            currentKeys = KeyboardSettingsController.getToolbarKeys(context),
            draggedKey = ToolbarKey.DPAD,
            targetSlotIndex = 6,
        )
        assertEquals(MAX_TOOLBAR_ICONS, swapResult.updatedKeys.size)
        assertEquals(ToolbarKey.SETTINGS, swapResult.displacedKey)
        KeyboardSettingsController.setToolbarKeys(context, swapResult.updatedKeys)
        OverflowToolsLayoutStore.swapToolAt(
            context = context,
            outgoingToolId = "dpad",
            incomingToolId = ToolbarDragSwapHelper.toolIdForToolbarKey(swapResult.displacedKey!!),
            fallbackIndex = dpadIndexBefore,
        )

        val toolbarAfter = KeyboardSettingsController.getToolbarKeys(context)
        val drawerAfter = OverflowToolsLayoutStore.getActiveTools(context).map { it.id }
        assertEquals(MAX_TOOLBAR_ICONS, toolbarAfter.size)
        assertTrue(ToolbarKey.DPAD in toolbarAfter)
        assertFalse(ToolbarKey.SETTINGS in toolbarAfter)
        assertFalse("dpad" in drawerAfter)
        assertEquals("Displaced SETTINGS must land at vacated dpad slot", dpadIndexBefore, drawerAfter.indexOf("settings"))

        // Zero overlap between pinned toolbar and drawer
        val pinnedIds = OverflowToolsLayoutStore.getPinnedToolIds(context)
        assertTrue((pinnedIds intersect drawerAfter.toSet()).isEmpty())
    }

    @Test
    fun `KeyboardOverflowPanelView anchors page grids at Gravity_TOP and renders single-line header hint`() {
        val panel = KeyboardOverflowPanelView(themedContext)
        panel.refreshTools()

        val wSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY)
        panel.measure(wSpec, hSpec)
        panel.layout(0, 0, 1080, 640)

        val headerHint = panel.findViewById<TextView>(R.id.kb_overflow_header_hint)
        assertNotNull("Expected kb_overflow_header_hint header TextView", headerHint)
        assertEquals(View.VISIBLE, headerHint.visibility)
        assertEquals("Tools • Hold & drag to pin", headerHint.text.toString())
        assertEquals(1, headerHint.maxLines)

        val pager = panel.findViewById<ViewPager2>(R.id.kb_overflow_pager)
        assertNotNull(pager)
        val recycler = pager.getChildAt(0) as RecyclerView
        assertTrue("Expected bound page view inside ViewPager2", recycler.childCount > 0)
        val pageGrid = recycler.getChildAt(0) as LinearLayout
        assertEquals(
            "Overflow page grid must anchor at Gravity.TOP",
            Gravity.TOP,
            pageGrid.gravity and Gravity.VERTICAL_GRAVITY_MASK,
        )
    }

    @Test
    fun `bubble tool integrates into unified toolbar-drawer pool without duplicates and reflects parked state`() {
        // Default toolbar keeps EMOJI, CLIPBOARD, VOICE unchanged; bubble starts in drawer
        val defaults = KeyboardSettingsController.getToolbarKeys(context)
        assertEquals(listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE), defaults)
        assertTrue(ToolbarKey.BUBBLE in KeyboardSettingsController.getAvailableToolbarKeys())
        assertEquals(ToolbarKey.BUBBLE, ToolbarDragSwapHelper.toolbarKeyForToolId("bubble"))
        assertEquals("bubble", ToolbarDragSwapHelper.toolIdForToolbarKey(ToolbarKey.BUBBLE))
        assertTrue("bubble" in OverflowToolsLayoutStore.getActiveTools(context).map { it.id })

        // Pin BUBBLE to toolbar -> disappears from overflow drawer (zero duplication)
        KeyboardSettingsController.setToolbarKeys(
            context,
            listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE, ToolbarKey.BUBBLE),
        )
        assertFalse("bubble" in OverflowToolsLayoutStore.getActiveTools(context).map { it.id })
        assertFalse("bubble" in OverflowToolsLayoutStore.resolve(context).hiddenTools.map { it.id })

        // Parked state updates both overflow active provider and top-bar indicator
        var parked = false
        RhemaKeyboardBridgeRegistry.register(
            object : RhemaKeyboardBridge {
                override fun onVoiceKeyTapped() = Unit
                override fun onOpenKeyboardSettings() = Unit
                override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) = Unit
                override fun onKeyboardHidden() = Unit
                override fun isVoiceDictationAvailable(): Boolean = true
                override fun isFloatingBubbleParked(): Boolean = parked
            },
        )
        val bubbleTool = KeyboardOverflowToolsRegistry.getDefaultTools().first { it.id == "bubble" }
        assertFalse(bubbleTool.isActiveProvider?.invoke(context) == true)

        val container = LayoutInflater.from(themedContext).inflate(R.layout.strip_container, null, false)
        val stripView = container.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val bubbleButton = stripView.findViewWithTag<ImageButton>(ToolbarKey.BUBBLE)
        assertNotNull("Expected pinned ToolbarKey.BUBBLE button in SuggestionStripView", bubbleButton)
        assertFalse(bubbleButton.isActivated)

        parked = true
        assertTrue(bubbleTool.isActiveProvider?.invoke(context) == true)
        stripView.refreshBubbleToolbarIndicator()
        assertTrue("Pinned Bubble toolbar key must highlight as activated when parked", bubbleButton.isActivated)
    }
}
