// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardId
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardMode
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryRecyclerView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryView
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.writeOneHandBottomOffsetDp
import helium314.keyboard.latin.settings.writeOneHandHeightScale
import helium314.keyboard.latin.settings.writeThumbHeightScale
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.MAX_MINIMAL_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.ToolbarKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V72BChromeAndToolsTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        AndroidSettings.Global.putFloat(
            context.contentResolver,
            AndroidSettings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        KeyboardRuntimeInit.ensureInitialized(context)
        KeyboardPrefsMigration.migrateIfNeeded(context)
        Settings.init(context)
        AccessibilityUtils.init(context)
        AudioAndHapticFeedbackManager.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        RichInputMethodManager.init(context)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, context.packageName),
        )
        themedContext = ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
        KeyboardIconsSet.instance.loadIcons(themedContext)
        RhemaKeyboardBridgeRegistry.reset()
        ClipboardDao.getInstance(context)?.let { dao ->
            dao.clear()
            dao.awaitPendingIoForTest()
        }
    }

    @After
    fun tearDown() {
        RhemaKeyboardBridgeRegistry.reset()
        ClipboardDao.getInstance(context)?.let { dao ->
            dao.listener = null
            dao.clear()
            dao.awaitPendingIoForTest()
        }
    }

    @Test
    fun `chrome style preset seeds 6 icons when untouched and preserves custom toolbar`() {
        assertFalse(KeyboardSettingsController.isMinimalChromePresetActive(context))

        // First-tap Minimal on untouched toolbar seeds the 6 minimalist icons
        KeyboardSettingsController.applyChromeStylePreset(context, minimal = true)
        assertTrue(KeyboardSettingsController.isMinimalChromePresetActive(context))
        assertTrue(KeyboardSettingsController.isDualRowTopBarEnabled(context))
        assertTrue(KeyboardSettingsController.isMinimalHairlineDrawerEnabled(context))
        assertTrue(KeyboardSettingsController.isSpacebarBrandLabelEnabled(context))
        assertEquals(
            KeyboardSettingsController.MINIMAL_DEFAULT_TOOLBAR_KEYS.take(MAX_MINIMAL_TOOLBAR_ICONS),
            KeyboardSettingsController.getToolbarKeys(context),
        )

        // Switching back to One UI disables the 3 chrome toggles
        KeyboardSettingsController.applyChromeStylePreset(context, minimal = false)
        assertFalse(KeyboardSettingsController.isMinimalChromePresetActive(context))
        assertFalse(KeyboardSettingsController.isDualRowTopBarEnabled(context))

        // Customizing toolbar and toggling Minimal preserves user's custom icons
        val custom = listOf(ToolbarKey.EMOJI, ToolbarKey.UNDO, ToolbarKey.REDO)
        KeyboardSettingsController.setToolbarKeys(context, custom)
        KeyboardSettingsController.applyChromeStylePreset(context, minimal = true)
        assertEquals(custom, KeyboardSettingsController.getToolbarKeys(context))
    }

    @Test
    fun `dual row top bar collapses cleanly and live voice row 1 keeps predictions active`() {
        KeyboardSettingsController.applyChromeStylePreset(context, minimal = true)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, context.packageName),
        )
        val stripView = SuggestionStripView(themedContext, null)
        assertTrue(stripView.isDualRowModeActive())
        val expandedHeight = stripView.getDesiredStripHeightPx()

        // Collapse via Row 2 far-left chevron button
        val collapseBtn = stripView.findViewById<View>(R.id.kb_toolbar_collapse_btn)
        assertEquals(View.VISIBLE, collapseBtn.visibility)
        collapseBtn.performClick()
        assertTrue(stripView.isDualRowCollapsed())
        val collapsedHeight = stripView.getDesiredStripHeightPx()
        assertTrue("Collapsed strip height ($collapsedHeight) must be smaller than expanded ($expandedHeight)", collapsedHeight < expandedHeight)

        // Expand again
        collapseBtn.performClick()
        assertFalse(stripView.isDualRowCollapsed())
        assertEquals(expandedHeight, stripView.getDesiredStripHeightPx())

        // Live voice bar mounts in Row 1, keeping Row 2 predictions live underneath
        val voiceOverlay = View(themedContext)
        stripView.setVoiceRow1OverlayView(voiceOverlay)
        assertTrue(stripView.isVoiceRow1OverlayActive())
        assertFalse(stripView.isVoiceOccupyingPredictionSlot())
        stripView.setVoiceRow1OverlayView(null)
        assertFalse(stripView.isVoiceRow1OverlayActive())
    }

    @Test
    fun `4-column hairline drawer and full-panel customise your toolbar reorder without duplicates`() {
        KeyboardSettingsController.applyChromeStylePreset(context, minimal = true)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, context.packageName),
        )
        val panel = KeyboardOverflowPanelView(themedContext)
        panel.refreshTools()

        val minimalContainer = panel.findViewById<View>(R.id.kb_overflow_minimal_container)
        val reorderBtn = panel.findViewById<View>(R.id.kb_overflow_reorder_btn)
        val reorderContainer = panel.findViewById<View>(R.id.kb_overflow_reorder_container)
        assertEquals(View.VISIBLE, minimalContainer.visibility)
        assertEquals(View.GONE, reorderContainer.visibility)

        // Open full-panel Customise your toolbar
        reorderBtn.performClick()
        assertEquals(View.VISIBLE, reorderContainer.visibility)
        assertEquals(View.GONE, minimalContainer.visibility)

        // Reorder slot 0 -> slot 2 in live draft
        val beforeKeys = KeyboardSettingsController.getToolbarKeys(context)
        assertTrue(beforeKeys.size == 6)
        assertTrue(panel.performReorderTopSlotForTest(0, 2))
        val afterReorderDraft = panel.getReorderDraftPinnedForTest()
        assertEquals(beforeKeys[0], afterReorderDraft[2])
        assertEquals(afterReorderDraft.distinct().size, afterReorderDraft.size)

        // Unpin slot 5 back to drawer, then pin a drawer tool into slot 5
        assertTrue(panel.performUnpinTopSlotForTest(5))
        assertEquals(5, panel.getReorderDraftPinnedForTest().size)
        assertTrue(panel.performPinDrawerToolForTest("settings", 5))
        val afterPinDraft = panel.getReorderDraftPinnedForTest()
        assertTrue(ToolbarKey.SETTINGS in afterPinDraft)
        assertEquals(afterPinDraft.distinct().size, afterPinDraft.size)

        // Tap Done commits draft cleanly and returns to hairline drawer
        panel.findViewById<View>(R.id.kb_reorder_done_btn).performClick()
        assertEquals(View.GONE, reorderContainer.visibility)
        assertEquals(View.VISIBLE, minimalContainer.visibility)
        val persisted = KeyboardSettingsController.getToolbarKeys(context)
        assertEquals(beforeKeys[0], persisted[2])
        assertTrue(ToolbarKey.SETTINGS in persisted)
        assertEquals(persisted.distinct().size, persisted.size)
    }

    @Test
    fun `per-mode resize isolates full, one-hand, and thumb geometry and exposes white Done pill`() {
        val overlay = KeyboardResizeOverlayView(themedContext)

        // Verify Done pill is high-contrast white StateListDrawable (preserving K2.4C contract)
        val doneBg = overlay.doneButton.background
        assertTrue(doneBg is StateListDrawable)
        val currentDrawable = (doneBg as StateListDrawable).current
        assertTrue(currentDrawable is GradientDrawable)
        assertEquals(Color.WHITE, (currentDrawable as GradientDrawable).color?.defaultColor)

        // Baseline Full height = 1.0f
        assertEquals(1.0f, KeyboardSettingsController.getKeyboardHeightScale(context, false), 0.001f)

        // Switch to One-Hand mode and resize height + bottom offset
        Settings.getInstance().writeOneHandedModeEnabled(true)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        overlay.refreshVisualState()
        assertEquals(KeyboardResizeOverlayView.ResizeMode.ONE_HAND, overlay.resolveActiveResizeMode())
        overlay.applyModeHeightScaleForTest(1.20f)
        writeOneHandBottomOffsetDp(context, 24, false)
        assertEquals(1.20f, KeyboardSettingsController.getOneHandHeightScale(context, false), 0.001f)
        assertEquals(24, KeyboardSettingsController.getOneHandBottomOffsetDp(context, false))
        // Full mode MUST remain untouched!
        assertEquals(1.0f, KeyboardSettingsController.getKeyboardHeightScale(context, false), 0.001f)
        assertEquals(0, KeyboardSettingsController.getDockedBottomOffsetDp(context, false))

        // Switch to Thumb mode: center split-gap handle visible + spacer scale independent
        Settings.getInstance().writeOneHandedModeEnabled(false)
        KeyboardSettingsController.setThumbSplitEnabled(context, true)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        overlay.refreshVisualState()
        assertEquals(KeyboardResizeOverlayView.ResizeMode.THUMB, overlay.resolveActiveResizeMode())
        assertTrue(overlay.isThumbSplitHandleVisibleForTest())
        overlay.applyModeHeightScaleForTest(0.90f)
        overlay.applySplitSpacerScaleForTest(1.50f)
        assertEquals(0.90f, KeyboardSettingsController.getThumbHeightScale(context, false), 0.001f)
        assertEquals(1.50f, KeyboardSettingsController.getSplitSpacerScale(context, false), 0.01f)
        // One-Hand & Full MUST remain untouched!
        assertEquals(1.20f, KeyboardSettingsController.getOneHandHeightScale(context, false), 0.001f)
        assertEquals(1.0f, KeyboardSettingsController.getKeyboardHeightScale(context, false), 0.001f)

        // Reset in Thumb mode resets ONLY Thumb, NOT One-Hand!
        overlay.resetGeometryInPlace()
        assertEquals(Defaults.PREF_THUMB_HEIGHT_SCALE, KeyboardSettingsController.getThumbHeightScale(context, false), 0.001f)
        assertEquals(1.0f, KeyboardSettingsController.getSplitSpacerScale(context, false), 0.01f)
        assertEquals(1.20f, KeyboardSettingsController.getOneHandHeightScale(context, false), 0.001f)
    }

    @Test
    fun `inline layouts panel lists bundled layouts, switches active layout, and routes Add to languages`() {
        val openedPages = mutableListOf<String>()
        RhemaKeyboardBridgeRegistry.register(
            object : RhemaKeyboardBridge {
                override fun onVoiceKeyTapped() = Unit
                override fun onOpenKeyboardSettings() = Unit
                override fun onOpenKeyboardSettingsPage(pageKey: String) {
                    openedPages.add(pageKey)
                }
                override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) = Unit
                override fun onKeyboardHidden() = Unit
                override fun isVoiceDictationAvailable(): Boolean = false
            },
        )
        val layouts = KeyboardSettingsController.getBundledMainLayouts(context)
        assertTrue(layouts.any { it.name == "qwerty" })
        assertTrue(layouts.size >= 4)

        val panel = KeyboardLayoutsPanelView(themedContext)
        panel.refreshLayouts()
        val cardsRow = panel.findViewById<LinearLayout>(R.id.kb_layouts_cards_row)
        assertEquals(layouts.size, cardsRow.childCount)

        // Tap Colemak or AZERTY card and verify persistence
        val targetLayout = layouts.first { it.name != "qwerty" }
        val targetCard = (0 until cardsRow.childCount)
            .map { cardsRow.getChildAt(it) }
            .first { it.tag == targetLayout.name }
        targetCard.performClick()
        assertEquals(targetLayout.name, KeyboardSettingsController.getActiveMainLayoutName(context))

        // Tap Add button -> routes to SETTINGS_PAGE_LANGUAGES
        panel.findViewById<View>(R.id.kb_layouts_add_btn).performClick()
        assertEquals(listOf(RhemaKeyboardBridge.SETTINGS_PAGE_LANGUAGES), openedPages)
    }

    @Test
    fun `spacebar brand precedence, comma mic long press, period popups, and emoji enter key work`() {
        // Spacebar brand precedence: customText > brandLabel > localeLabel
        assertEquals(
            "Custom",
            MainKeyboardView.resolveSpacebarLabel("Custom", true, "Rhema Cadence", "Rhema", true, "EN (US)"),
        )
        assertEquals(
            "Rhema Cadence",
            MainKeyboardView.resolveSpacebarLabel("", true, "Rhema Cadence", "Rhema", true, "EN (US)"),
        )
        assertEquals(
            "Rhema",
            MainKeyboardView.resolveSpacebarLabel("", true, "Rhema Cadence", "Rhema", false, "EN (US)"),
        )
        assertEquals(
            "EN (US)",
            MainKeyboardView.resolveSpacebarLabel("", false, "Rhema Cadence", "Rhema", true, "EN (US)"),
        )

        // Build alphabet keyboard with comma mic long press ON + emoji on enter key ON
        KeyboardSettingsController.setCommaMicLongPressEnabled(context, true)
        KeyboardSettingsController.setEmojiOnEnterKeyEnabled(context, true)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, context.packageName),
        )
        val sv = Settings.getValues()
        assertTrue(sv.mCommaMicLongPressEnabled)
        assertTrue(sv.mEmojiOnEnterKey)

        val layoutSet = KeyboardLayoutSet.Builder(
            themedContext,
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT },
            sv,
        )
            .setKeyboardGeometry(1080, 700)
            .setSubtype(RichInputMethodManager.getInstance().currentSubtype)
            .build()
        val alphaKeyboard = layoutSet.getKeyboard(KeyboardElement.ALPHABET)

        val commaKey = alphaKeyboard.sortedKeys.firstOrNull { it.code == Constants.CODE_COMMA }
        assertNotNull("Comma key must exist on alphabet layout", commaKey)
        assertTrue("Comma key must auto-fire voice on long press", commaKey!!.hasNoPanelAutoPopupKey())
        assertEquals(KeyCode.VOICE_INPUT, commaKey.popupKeys?.firstOrNull()?.mCode)

        val periodKey = alphaKeyboard.sortedKeys.firstOrNull { it.code == Constants.CODE_PERIOD }
        assertNotNull("Period key must exist on alphabet layout", periodKey)
        val periodPopupLabels = periodKey!!.popupKeys?.mapNotNull { it.mLabel }?.toSet().orEmpty()
        assertTrue("Period popups must contain !", "!" in periodPopupLabels)
        assertTrue("Period popups must contain ?", "?" in periodPopupLabels)

        val enterKey = alphaKeyboard.sortedKeys.firstOrNull { it.code == Constants.CODE_ENTER }
        assertNotNull("Enter key must stay Enter (never replaced with Emoji)", enterKey)
        val enterPopupCodes = enterKey!!.popupKeys?.map { it.mCode }?.toSet().orEmpty()
        assertTrue("Enter long-press must expose Emoji when toggle is ON", KeyCode.EMOJI in enterPopupCodes)
    }

    @Test
    fun `inline translate bar hard-blocks sensitive and incognito editors and supports verified undo`() {
        var editorText = "Hello world"
        var editorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        var incognito = false
        var icTouched = false
        var bridgeCalled = false

        var sourceCode = "auto"
        var targetCode = "es"
        val fakeBridge = object : RhemaKeyboardBridge {
            override fun onVoiceKeyTapped() = Unit
            override fun onOpenKeyboardSettings() = Unit
            override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) = Unit
            override fun onKeyboardHidden() = Unit
            override fun isVoiceDictationAvailable(): Boolean = false
            override fun getTranslationLanguages() = listOf(
                KeyboardTranslationLanguage("en", "English", "English"),
                KeyboardTranslationLanguage("es", "Spanish", "Español"),
                KeyboardTranslationLanguage("fr", "French", "Français"),
            )
            override fun getInlineTranslateSourceCode(): String = sourceCode
            override fun setInlineTranslateSourceCode(code: String) { sourceCode = code }
            override fun getInlineTranslateTargetCode(): String = targetCode
            override fun setInlineTranslateTargetCode(code: String) { targetCode = code }
            override fun isInlineTranslateAvailable(): Boolean = true
            override fun translateInlineText(
                text: String,
                sourceCode: String,
                targetCode: String,
                onResult: (KeyboardTranslationResult) -> Unit,
            ) {
                bridgeCalled = true
                onResult(KeyboardTranslationResult.Success("Hola mundo"))
            }
        }

        val stripView = SuggestionStripView(themedContext, null)
        val controller = KeyboardTranslateController(
            host = object : KeyboardTranslateController.EditorHost {
                override fun currentEditorInfo(): EditorInfo? = editorInfo
                override fun isIncognitoEnabled(): Boolean = incognito
                override fun finishComposingText() { icTouched = true }
                override fun getSelectedText(): CharSequence? { icTouched = true; return null }
                override fun getTextBeforeCursor(maxChars: Int): CharSequence? { icTouched = true; return editorText }
                override fun getTextAfterCursor(maxChars: Int): CharSequence? { icTouched = true; return "" }
                override fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean {
                    editorText = editorText.dropLast(beforeLength) + replacement.toString()
                    return true
                }
                override fun postToUiThread(action: Runnable) { action.run() }
                override fun onTranslateBarDismissed() = Unit
            },
            bridgeProvider = { fakeBridge },
        )
        controller.attachSuggestionStripView(stripView)
        controller.openTranslateBar()

        // 1. Password field hard-blocked BEFORE touching IC or bridge
        val actionBtn = stripView.findViewById<TextView>(R.id.kb_translate_action_btn)
        actionBtn.performClick()
        assertFalse("IC must not be read in sensitive editor", icTouched)
        assertFalse("Bridge must not be called in sensitive editor", bridgeCalled)

        // 2. Incognito hard-blocked BEFORE touching IC or bridge
        editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        incognito = true
        actionBtn.performClick()
        assertFalse("IC must not be read in incognito mode", icTouched)
        assertFalse("Bridge must not be called in incognito mode", bridgeCalled)

        // 3. Normal editor: swap languages works, Translate commits, Undo restores exact original text
        incognito = false
        stripView.findViewById<View>(R.id.kb_translate_swap_btn).performClick()
        assertEquals("es", sourceCode)
        assertEquals("en", targetCode)
        sourceCode = "auto"
        targetCode = "es"

        actionBtn.performClick()
        assertTrue(bridgeCalled)
        assertEquals("Hola mundo", editorText)
        assertEquals("Undo", actionBtn.text.toString())

        actionBtn.performClick()
        assertEquals("Hello world", editorText)
        assertEquals("Translate", actionBtn.text.toString())
    }

    @Test
    fun `swiping last clip keeps recycler visible with in-place white Undo delete card and restores cleanly`() {
        val ime = Robolectric.buildService(TestV72ALatinIME::class.java).create().get()
        val switcher = KeyboardSwitcher.getInstance()
        val inputView = switcher.onCreateInputView(themedContext, false)
        val clipboardHistoryView = inputView.findViewById<ClipboardHistoryView>(R.id.clipboard_history_view)
        val clipboardRecycler = clipboardHistoryView.findViewById<ClipboardHistoryRecyclerView>(R.id.clipboard_list)

        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        val dao = ClipboardDao.getInstance(context)!!
        val soleClip = dao.addManualClip("Last clip text", shortcut = "lc", pinned = false, timestamp = 1_000L)!!
        dao.awaitPendingIoForTest()

        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        clipboardHistoryView.startClipboardHistory(manager, null, editorInfo, ime.mKeyboardActionListener)
        val adapter = clipboardHistoryView.clipboardAdapter
        assertEquals(1, adapter.itemCount)

        // Swipe the sole clip -> RecyclerView stays VISIBLE with 1 item (the in-place white Undo card)
        clipboardRecycler.swipeForTest(0)
        dao.awaitPendingIoForTest()
        assertEquals(0, dao.count())
        assertEquals(1, adapter.itemCount)
        assertTrue(adapter.isUndoSlotPosition(0))
        assertEquals(View.VISIBLE, clipboardRecycler.visibility)

        // Undo card slot is NOT swipeable
        val holder = adapter.onCreateViewHolder(clipboardRecycler, 0)
        adapter.onBindViewHolder(holder, 0)
        val bg = holder.itemView.background as? GradientDrawable
        assertEquals(Color.WHITE, bg?.color?.defaultColor)

        // Tapping Undo delete restores the exact clip
        holder.itemView.findViewById<View>(R.id.kb_clipboard_undo_btn).performClick()
        dao.awaitPendingIoForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, dao.count())
        assertEquals("Last clip text", dao.get(soleClip.id)?.text)
        assertFalse(adapter.hasPendingUndoSlot())

        clipboardHistoryView.stopClipboardHistory()
        manager.onDestroy()
    }
}
