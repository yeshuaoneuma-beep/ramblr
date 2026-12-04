// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Looper
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.inputmethod.EditorInfoCompat
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.emoji.RecentEmojis
import helium314.keyboard.keyboard.internal.KeyPreviewView
import helium314.keyboard.latin.CapsMode
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.createPrefKeyForBooleanSettings
import helium314.keyboard.latin.settings.findIndexOfDefaultSetting
import helium314.keyboard.latin.settings.readFloatingAlphaPercent
import helium314.keyboard.latin.settings.readFloatingWidth
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.settings.setFloatingSize
import helium314.keyboard.latin.settings.setFullFloatKeyboardEnabled
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.FloatingKeyboardUtils
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.ScriptUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class K24DTactileGlassAndModesTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        KeyboardRuntimeInit.ensureInitialized(context)
        Settings.init(context)
        AccessibilityUtils.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        themedContext = ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
        ClipboardHistoryManager.resetSuggestionDismissedForTest()
    }

    @After
    fun tearDown() {
        setFullFloatKeyboardEnabled(context, false)
        setFloatingKeyboardEnabled(context, false)
        RhemaLatinIME.clearSizePreviewLift(notifyListener = false)
        RhemaLatinIME.setSizePreviewLiftListener(null)
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun `One-Handed mode locks exact 75_25 split ignoring stale one_handed_mode_scale prefs`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        val staleKey = createPrefKeyForBooleanSettings(
            Settings.PREF_ONE_HANDED_SCALE_PREFIX,
            findIndexOfDefaultSetting(false, false, false),
            3,
        )
        val enabledKey = createPrefKeyForBooleanSettings(
            Settings.PREF_ONE_HANDED_MODE_PREFIX,
            findIndexOfDefaultSetting(false, false, false),
            3,
        )
        prefs.edit {
            putBoolean(enabledKey, true)
            // Stale multiplier from an older build that previously shrank keyboard to ~54%.
            putFloat(staleKey, 1.84f)
        }

        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        val sv = Settings.getValues()
        assertTrue(sv.mOneHandedModeEnabled)
        assertEquals(0.75f, sv.mOneHandedModeScale, 0.0001f)
        assertTrue(sv.isCompactWidthMode())

        val defaultWidth = ResourceUtils.getDefaultKeyboardWidth(context)
        assertEquals((defaultWidth * 0.75f).toInt(), ResourceUtils.getKeyboardWidth(context, sv))
    }

    @Test
    fun `Tools drawer uses unified 4x2 ViewPager2 paging in all modes and includes Full float with 98 percent max width`() {
        val allTools = KeyboardOverflowToolsRegistry.getDefaultTools()
        assertEquals(12, allTools.size)
        assertTrue(allTools.any { it.id == "ai_polish" })
        val floatingIdx = allTools.indexOfFirst { it.id == "floating" }
        val fullFloatIdx = allTools.indexOfFirst { it.id == "full_float" }
        assertTrue(floatingIdx >= 0)
        assertEquals("Full float must sit immediately next to Floating", floatingIdx + 1, fullFloatIdx)

        val panel = KeyboardOverflowPanelView(themedContext)
        assertNotNull(panel.findViewById<View>(R.id.kb_overflow_pager))
        val dots = panel.findViewById<LinearLayout>(R.id.kb_overflow_page_dots)

        // 1) Docked
        panel.refreshTools()
        assertEquals(4, panel.resolveColumnCount())
        assertEquals(2, panel.getPageCount())
        assertEquals(View.VISIBLE, dots.visibility)
        assertEquals(2, dots.childCount)

        // 2) Compact Floating (73% default, max 88%)
        setFloatingKeyboardEnabled(context, true)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        assertTrue(Settings.getValues().isCompactWidthMode())
        val dm = context.resources.displayMetrics
        setFloatingSize(context, dm.widthPixels, 500)
        assertEquals((dm.widthPixels * 0.88f).toInt(), readFloatingWidth(context))
        panel.refreshTools()
        assertEquals(4, panel.resolveColumnCount())
        assertEquals(2, panel.getPageCount())
        assertEquals(View.VISIBLE, dots.visibility)

        // 3) Full Float (~97% default, max 98%, NOT compact width mode)
        setFullFloatKeyboardEnabled(context, true)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        val fullFloatSv = Settings.getValues()
        assertTrue(fullFloatSv.mIsFloatingKeyboard)
        assertTrue(fullFloatSv.mIsFullFloatKeyboard)
        assertFalse(fullFloatSv.isCompactWidthMode())
        val portraitW = minOf(dm.widthPixels, dm.heightPixels)
        assertEquals((portraitW * 0.97f).toInt(), readFloatingWidth(context))
        setFloatingSize(context, dm.widthPixels, 500)
        assertEquals((dm.widthPixels * 0.98f).toInt(), readFloatingWidth(context))
        panel.refreshTools()
        assertEquals(4, panel.resolveColumnCount())
        assertEquals(2, panel.getPageCount())
        assertEquals(View.VISIBLE, dots.visibility)

        // Confirm immediate dismiss API exists on KeyboardSwitcher for stranded-drawer fix
        KeyboardSwitcher.getInstance().dismissOverflowToolsPanelImmediate()
    }

    @Test
    fun `frosted glass routes alpha 0_100 via OneUiKeyboardColors keeping View alpha 1_0 and High Contrast 100 percent opaque`() {
        KeyboardSettingsController.setFloatingAlphaPercent(context, -15)
        assertEquals(0, readFloatingAlphaPercent(context))
        assertEquals(0, KeyboardSettingsController.getFloatingAlphaPercent(context))

        KeyboardSettingsController.setFloatingAlphaPercent(context, 10)
        assertEquals(10, readFloatingAlphaPercent(context))
        assertEquals(10, KeyboardSettingsController.getFloatingAlphaPercent(context))

        val darkSpec = OneUiKeyboardPalettes.oneUiSpec(OneUiThemeMode.DARK, isSystemNight = true)
        val glassColors = OneUiKeyboardColors(
            context = context,
            spec = darkSpec,
            hasKeyBorders = true,
            surfaceGlassAlphaPercent = 30,
        )
        assertTrue(glassColors.isGlassTransparencyActive())
        assertTrue(Color.alpha(glassColors.get(ColorType.MAIN_BACKGROUND)) < 100)
        assertTrue(Color.alpha(glassColors.get(ColorType.STRIP_BACKGROUND)) < 100)
        assertTrue(Color.alpha(glassColors.getSideDockRailColor()) < 100)
        // Labels and icons remain 100% crisp opaque
        assertEquals(255, Color.alpha(glassColors.get(ColorType.KEY_TEXT)))
        assertEquals(255, Color.alpha(glassColors.get(ColorType.TOOL_BAR_KEY)))

        // Key preview pooled drawable reuse (Workstream 7)
        val preview = KeyPreviewView(themedContext, null)
        glassColors.setBackground(preview, ColorType.KEY_PREVIEW_BACKGROUND)
        val firstBg = preview.background
        assertTrue(firstBg is GradientDrawable)
        glassColors.setBackground(preview, ColorType.KEY_PREVIEW_BACKGROUND)
        assertSame("Pooled KeyPreviewView must reuse GradientDrawable per theme", firstBg, preview.background)

        // High-Contrast invariant: forced 100% opaque with zero glass transparency
        val hcSpec = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.BLACK_ON_YELLOW)
        val hcColors = OneUiKeyboardColors(
            context = context,
            spec = hcSpec,
            hasKeyBorders = true,
            surfaceGlassAlphaPercent = 25,
        )
        assertFalse(hcColors.isGlassTransparencyActive())
        assertEquals(100, hcColors.effectiveSurfaceGlassAlphaPercent)
        assertEquals(255, Color.alpha(hcColors.get(ColorType.MAIN_BACKGROUND)))
        assertEquals(255, Color.alpha(hcColors.get(ColorType.STRIP_BACKGROUND)))

        // FloatingKeyboardUtils must NEVER lower View.alpha below 1.0f
        val frame = FrameLayout(themedContext).apply {
            background = ColorDrawable(Color.BLACK)
            alpha = 0.4f
        }
        FloatingKeyboardUtils.applyFloatingCardAppearance(frame, isDragging = false, inDockZone = false)
        assertEquals(1.0f, frame.alpha, 0.0001f)
        FloatingKeyboardUtils.applyFloatingResizeAlphaIsolation(frame, 25, false)
        assertEquals(1.0f, frame.alpha, 0.0001f)
    }

    @Test
    fun `KeyboardResizeOverlayView resetGeometryInPlace resets height, side padding, offset, floating, and glass opacity`() {
        KeyboardSettingsController.setKeyboardHeightScale(context, 1.25f)
        KeyboardSettingsController.setSidePaddingScale(context, 1.0f)
        KeyboardSettingsController.setDockedBottomOffsetDp(context, 48)
        KeyboardSettingsController.setFloatingAlphaPercent(context, 40)

        val overlay = KeyboardResizeOverlayView(themedContext)
        var callbackCount = 0
        overlay.onGeometryChanged = { callbackCount++ }
        overlay.refreshVisualState()
        assertEquals(View.VISIBLE, overlay.transparencyCard.visibility)
        assertEquals(View.VISIBLE, overlay.movePuckButton.visibility)

        overlay.resetGeometryInPlace()

        assertTrue(callbackCount >= 1)
        assertEquals(1.0f, KeyboardSettingsController.getKeyboardHeightScale(context), 0.001f)
        assertEquals(0.0f, KeyboardSettingsController.getSidePaddingScale(context), 0.001f)
        assertEquals(0, KeyboardSettingsController.getDockedBottomOffsetDp(context))
        assertEquals(100, KeyboardSettingsController.getFloatingAlphaPercent(context))
    }

    @Test
    fun `RecentEmojis strips stale standalone Regional Indicator symbols while keeping full flag sequences`() {
        val prefs = DeviceProtectedUtils.getSharedPreferences(context)
        // Simulate v64 stale recents containing standalone Regional Indicator B (U+1F1E7) and A (U+1F1E6)
        prefs.edit {
            putString(Settings.PREF_RECENT_EMOJIS, """["🇧","🔥","🇦","🇺🇸"]""")
        }

        val cleaned = RecentEmojis.get()
        assertEquals(listOf("🔥", "🇺🇸"), cleaned)

        // Adding a standalone regional indicator is ignored; valid emoji is prepended
        RecentEmojis.add("🇧")
        assertEquals(listOf("🔥", "🇺🇸"), RecentEmojis.get())
        RecentEmojis.add("🙏")
        assertEquals(listOf("🙏", "🔥", "🇺🇸"), RecentEmojis.get())
    }

    @Test
    fun `ClipboardHistoryManager pushes live on clip change, falls back gracefully on unreadable image, and tears down observer cleanly`() {
        val ime = Robolectric.buildService(TestLatinIME::class.java).create().get()
        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        assertFalse("Screenshot ContentObserver must stay inactive by default (opt-in OFF)", manager.isScreenshotObserverActive())
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES)
        KeyboardSettingsController.setScreenshotAutoCaptureEnabled(context, true)
        manager.syncScreenshotObserverState()
        assertTrue("Screenshot ContentObserver should register when opt-in is enabled with full access", manager.isScreenshotObserverActive())

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("text", "  Bubu  "))
        manager.onPrimaryClipChanged()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("onPrimaryClipChanged must push live suggestion pill immediately", ime.liveClipboardPushCount >= 1)

        val parent = FrameLayout(themedContext)
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        val textChip = manager.getClipboardSuggestionView(editorInfo, parent)
        assertNotNull(textChip)
        val textTv = textChip!!.findViewById<TextView>(R.id.clipboard_suggestion_text)
        assertEquals("Bubu", textTv.text.toString())

        // Image clip whose URI cannot be decoded into a thumbnail must STILL render Paste chip in image-accepting editor (no null kill)
        val imageEditorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        EditorInfoCompat.setContentMimeTypes(imageEditorInfo, arrayOf("image/*"))
        val fakeUri = Uri.parse("content://com.example.nonexistent/screenshots/shot1.png")
        val imageClip = ClipData(ClipDescription("screenshot", arrayOf("image/png")), ClipData.Item(fakeUri))
        clipboard.setPrimaryClip(imageClip)
        manager.onPrimaryClipChanged()
        shadowOf(Looper.getMainLooper()).idle()
        val imageChip = manager.getClipboardSuggestionView(imageEditorInfo, parent)
        assertNotNull("Image clip must fall back to icon + Paste instead of returning null", imageChip)
        assertEquals(
            context.getString(R.string.kb_paste_label),
            imageChip!!.findViewById<TextView>(R.id.clipboard_suggestion_text).text.toString(),
        )

        // Ephemeral screenshot candidate must NEVER persist into ClipboardDao when PREF_CLIPBOARD_USE_FILES is OFF
        val daoCountBefore = ClipboardDao.getInstance(context)?.count() ?: 0
        manager.setEphemeralScreenshotCandidate(fakeUri, "image/png", System.currentTimeMillis())
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(manager.hasEphemeralScreenshot())
        assertEquals(daoCountBefore, ClipboardDao.getInstance(context)?.count() ?: 0)

        manager.dismissCurrentClipboardSuggestion()
        assertFalse(manager.hasEphemeralScreenshot())

        manager.onDestroy()
        assertFalse("Screenshot ContentObserver must unregister cleanly in onDestroy", manager.isScreenshotObserverActive())
    }

    @Test
    fun `manual suggestion tap inserts immediate visible space, swaps punctuation cleanly, and avoids double space on next letter`() {
        val ime = Robolectric.buildService(TestLatinIME::class.java).create().get()
        val editText = EditText(context)
        val editorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            packageName = context.packageName
        }
        val fakeConnection = object : BaseInputConnection(editText, true) {
            override fun getEditable() = editText.editableText
        }
        ime.fakeInputConnection = fakeConnection
        ime.fakeEditorInfo = editorInfo
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(editorInfo, false, context.packageName))

        val sv = Settings.getValues()
        assertTrue(sv.mAutospaceAfterSuggestion)
        assertTrue(sv.shouldInsertSpacesAutomatically())

        val inputLogicField = LatinIME::class.java.getDeclaredField("mInputLogic").apply { isAccessible = true }
        val inputLogic = inputLogicField.get(ime) as helium314.keyboard.latin.inputlogic.InputLogic

        fun resetField() {
            editText.setText("")
            editText.setSelection(0)
            inputLogic.startInput("", sv)
        }

        fun pickWord(word: String) {
            val info = SuggestedWordInfo(word, "", 100, SuggestedWordInfo.KIND_CORRECTION, null, 0, 0)
            inputLogic.onPickSuggestionManually(sv, info, CapsMode.OFF, ScriptUtils.SCRIPT_LATIN, ime.mHandler)
        }

        fun typeChar(ch: Char) {
            val ev = Event.createSoftwareKeypressEvent(
                ch.code,
                0,
                Constants.NOT_A_COORDINATE,
                Constants.NOT_A_COORDINATE,
                false,
            )
            inputLogic.onCodeInput(sv, ev, CapsMode.OFF, ScriptUtils.SCRIPT_LATIN, ime.mHandler)
        }

        // 1) Immediate visible space after manual pick, and no double-space on next letter
        resetField()
        pickWord("hello")
        assertEquals("hello ", editText.text.toString())
        typeChar('a')
        assertEquals("hello a", editText.text.toString())

        // 2) Punctuation space-swap for '.', ',', '?', '!'
        for (punct in listOf('.', ',', '?', '!')) {
            resetField()
            pickWord("word")
            assertEquals("word ", editText.text.toString())
            typeChar(punct)
            assertEquals("Punctuation '$punct' must swap with auto-inserted space", "word$punct ", editText.text.toString())
        }
    }

    class TestLatinIME : LatinIME() {
        var liveClipboardPushCount = 0
        var fakeInputConnection: InputConnection? = null
        var fakeEditorInfo: EditorInfo? = null

        override fun isInputViewShown(): Boolean = true
        override fun hasSuggestionStripView(): Boolean = true
        override fun setNeutralSuggestionStrip() { /* no-op in headless test */ }
        override fun getCurrentInputConnection(): InputConnection? = fakeInputConnection ?: super.getCurrentInputConnection()
        override fun getCurrentInputEditorInfo(): EditorInfo? = fakeEditorInfo ?: super.getCurrentInputEditorInfo()

        override fun onLiveClipboardSuggestionAvailable() {
            liveClipboardPushCount++
        }
    }
}
