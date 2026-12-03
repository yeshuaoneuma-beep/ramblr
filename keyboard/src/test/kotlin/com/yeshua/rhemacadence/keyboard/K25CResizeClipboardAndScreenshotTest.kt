// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.widget.TextViewCompat
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryRecyclerView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryView
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.KeyboardWrapperView
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.readFloatingAlphaPercent
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.settings.setFullFloatKeyboardEnabled
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class K25CResizeClipboardAndScreenshotTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        KeyboardRuntimeInit.ensureInitialized(context)
        Settings.init(context)
        AccessibilityUtils.init(context)
        AudioAndHapticFeedbackManager.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        val textEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(textEditor, false, context.packageName),
        )
        themedContext = ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
        ClipboardHistoryManager.resetSuggestionDismissedForTest()
        ClipboardDao.getInstance(context)?.let { dao ->
            dao.clear()
            dao.awaitPendingIoForTest()
        }
        ClipboardHistoryManager.sweepEphemeralPasteDir(context)
    }

    @After
    fun tearDown() {
        setFullFloatKeyboardEnabled(context, false)
        setFloatingKeyboardEnabled(context, false)
        ClipboardDao.getInstance(context)?.let { dao ->
            dao.listener = null
            dao.clear()
            dao.awaitPendingIoForTest()
        }
        ClipboardHistoryManager.sweepEphemeralPasteDir(context)
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun `bug 1A KeyboardWrapperView onMeasure locks strictly to MainKeyboardView height with resize overlay VISIBLE and dismisses cleanly`() {
        val ime = Robolectric.buildService(TestK25CLatinIME::class.java).create().get()
        val switcher = KeyboardSwitcher.getInstance()
        val inputView = switcher.onCreateInputView(themedContext, false)
        val wrapper = inputView.findViewById<KeyboardWrapperView>(R.id.keyboard_view_wrapper)
        val mainKeyboardView = inputView.findViewById<MainKeyboardView>(R.id.keyboard_view)
        val resizeOverlay = inputView.findViewById<KeyboardResizeOverlayView>(R.id.kb_resize_overlay_view)

        val builder = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), Settings.getValues())
        builder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        builder.setKeyboardGeometry(1080, 620)
        val keyboard = builder.build().getKeyboard(KeyboardElement.EMOJI_SMILEYS)
        mainKeyboardView.setKeyboard(keyboard)
        val expectedKeyboardHeight = keyboard.mOccupiedHeight + mainKeyboardView.paddingTop + mainKeyboardView.paddingBottom
        assertTrue("Expected positive keyboard height", expectedKeyboardHeight in 200..900)

        // Docked mode with AT_MOST full-screen height (2400px) and resize overlay VISIBLE
        switcher.showResizeOverlay()
        assertTrue(switcher.isShowingResizeOverlay())
        assertEquals(View.VISIBLE, resizeOverlay.visibility)
        assertFalse(
            "onEvaluateFullscreenMode must return false while resize overlay is open",
            ime.onEvaluateFullscreenMode(),
        )

        val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.AT_MOST)
        wrapper.measure(widthSpec, heightSpec)
        wrapper.layout(0, 0, wrapper.measuredWidth, wrapper.measuredHeight)

        assertEquals(
            "KeyboardWrapperView must lock strictly to MainKeyboardView height (never blow up to 2400px)",
            expectedKeyboardHeight,
            wrapper.measuredHeight,
        )
        assertEquals(
            "Resize overlay must be measured at EXACTLY keyboard height",
            expectedKeyboardHeight,
            resizeOverlay.measuredHeight,
        )

        // Dismiss resize overlay cleanly restores visibility and hides overlay
        switcher.dismissResizeOverlay()
        assertFalse(switcher.isShowingResizeOverlay())
        assertEquals(View.GONE, resizeOverlay.visibility)
        assertEquals(View.VISIBLE, mainKeyboardView.visibility)
    }

    @Test
    fun `bug 1B and 1C frosted transparency slider sticks on release with transparent scrim and Outlined pill auto-sizes without truncation`() {
        setFloatingKeyboardEnabled(context, true)
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )

        val overlay = KeyboardResizeOverlayView(themedContext)
        val receivedAlphas = mutableListOf<Int>()
        overlay.onFloatingAlphaChanged = { pct -> receivedAlphas.add(pct) }
        overlay.refreshVisualState()

        // Bug 1C: Outlined/Frosted/Minimal pills have uniform auto-size (8..11sp), no ellipsize, includeFontPadding=false
        listOf(overlay.frostedStylePill, overlay.outlinedStylePill, overlay.minimalStylePill).forEach { pill ->
            assertNull("Style pill '${pill.text}' must not ellipsize", pill.ellipsize)
            assertFalse("Style pill '${pill.text}' must disable font padding", pill.includeFontPadding)
            assertEquals(1, pill.maxLines)
            assertEquals(
                TextViewCompat.AUTO_SIZE_TEXT_TYPE_UNIFORM,
                TextViewCompat.getAutoSizeTextType(pill),
            )
            assertEquals(8, TextViewCompat.getAutoSizeMinTextSize(pill) / context.resources.displayMetrics.scaledDensity.toInt().coerceAtLeast(1))
        }
        assertEquals(
            "Compact Floating transparencyCard must use MATCH_PARENT width up to 264dp max",
            LinearLayout.LayoutParams.MATCH_PARENT,
            overlay.transparencyCard.layoutParams.width,
        )

        // Bug 1B: Simulate SeekBar scrub down to 42% and release (onStopTrackingTouch)
        val listenerField = SeekBar::class.java.getDeclaredField("mOnSeekBarChangeListener").apply { isAccessible = true }
        val seekListener = listenerField.get(overlay.transparencySeekBar) as SeekBar.OnSeekBarChangeListener

        seekListener.onStartTrackingTouch(overlay.transparencySeekBar)
        overlay.transparencySeekBar.progress = 42
        seekListener.onProgressChanged(overlay.transparencySeekBar, 42, true)
        seekListener.onStopTrackingTouch(overlay.transparencySeekBar)

        assertEquals("Alpha pref must persist 42% after release", 42, readFloatingAlphaPercent(context))
        assertEquals("SeekBar progress must stay at 42% after release", 42, overlay.transparencySeekBar.progress)
        assertEquals("42%", overlay.transparencyValueText.text.toString())
        assertTrue(receivedAlphas.last() == 42)
        assertEquals(
            "Overlay resting scrim must stay TRANSPARENT when Frosted alpha < 98%",
            Color.TRANSPARENT,
            (overlay.background as ColorDrawable).color,
        )

        // Trailing refreshVisualState() after commit must NOT snap slider back to 100%
        overlay.refreshVisualState()
        assertEquals(42, overlay.transparencySeekBar.progress)
        assertEquals("42%", overlay.transparencyValueText.text.toString())
    }

    @Test
    fun `clipboard Pin and Delete modes are mutually exclusive, bulk multi-select protects pinned items, deletes last item cleanly, and suppresses primaryClip ghosting`() {
        val ime = Robolectric.buildService(TestK25CLatinIME::class.java).create().get()
        val switcher = KeyboardSwitcher.getInstance()
        val inputView = switcher.onCreateInputView(themedContext, false)
        val clipboardHistoryView = inputView.findViewById<ClipboardHistoryView>(R.id.clipboard_history_view)
        val clipboardRecycler = clipboardHistoryView.findViewById<ClipboardHistoryRecyclerView>(R.id.clipboard_list)
        val emptyView = clipboardHistoryView.findViewById<TextView>(R.id.clipboard_empty_view)
        val clipboardStrip = switcher.clipboardStrip

        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        val dao = ClipboardDao.getInstance(context)!!
        dao.addClip(1_000L, pinned = true, text = "Pinned secret")
        dao.addClip(2_000L, pinned = false, text = "Unpinned one")
        dao.addClip(3_000L, pinned = false, text = "Unpinned two")
        dao.awaitPendingIoForTest()

        // Put "Unpinned two" on the active system clipboard to verify anti-ghosting on delete
        val systemClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        systemClipboard.setPrimaryClip(ClipData.newPlainText("clip", "Unpinned two"))

        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        clipboardHistoryView.startClipboardHistory(manager, null, editorInfo, ime.mKeyboardActionListener)
        val adapter = clipboardHistoryView.clipboardAdapter
        assertEquals(3, adapter.itemCount)

        // Enter Pin mode, then tap Trash -> Pin mode turns OFF (strict mutual exclusion)
        val pinBtn = clipboardStrip.findViewById<ImageButton>(R.id.kb_clipboard_pin_mode_btn)
        pinBtn.performClick()
        assertTrue(adapter.isPinEditMode)
        assertFalse(adapter.isDeleteMode)

        val trashBtn = clipboardStrip.findViewById<ImageButton>(R.id.kb_clipboard_trash_btn)
        trashBtn.performClick()
        assertTrue(adapter.isDeleteMode)
        assertFalse("Entering Delete mode must turn off Pin mode", adapter.isPinEditMode)

        // Header transforms into Back + All toggle + disabled Delete action
        val allBtn = clipboardStrip.findViewById<View>(R.id.kb_clipboard_delete_all_btn)
        val deleteActionBtn = clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_delete_action_btn)
        assertNotNull(allBtn)
        assertNotNull(deleteActionBtn)
        assertFalse("Delete action must be disabled when 0 selected", deleteActionBtn.isEnabled)

        // Bind pinned card (position 0) and unpinned card (position 1) to verify UI + longClick + swipe blocking
        val pinnedHolder = adapter.onCreateViewHolder(clipboardRecycler, 0)
        adapter.onBindViewHolder(pinnedHolder, 0)
        assertEquals(0.55f, pinnedHolder.itemView.alpha, 0.001f)
        assertEquals(View.GONE, pinnedHolder.itemView.findViewById<ImageView>(R.id.kb_clipboard_select_checkbox).visibility)
        assertEquals(0, clipboardRecycler.getSwipeDirsForTest(pinnedHolder))

        val unpinnedHolder = adapter.onCreateViewHolder(clipboardRecycler, 1)
        adapter.onBindViewHolder(unpinnedHolder, 1)
        assertEquals(1.0f, unpinnedHolder.itemView.alpha, 0.001f)
        assertEquals(View.VISIBLE, unpinnedHolder.itemView.findViewById<ImageView>(R.id.kb_clipboard_select_checkbox).visibility)
        assertEquals("Swipe-to-delete must be disabled in Delete mode", 0, clipboardRecycler.getSwipeDirsForTest(unpinnedHolder))

        // onLongClick in Delete mode must NEVER pin/unpin
        val unpinnedId = unpinnedHolder.itemView.tag as Long
        unpinnedHolder.onLongClick(unpinnedHolder.itemView)
        assertFalse("onLongClick in Delete mode must NOT pin the item", dao.get(unpinnedId)!!.isPinned)
        assertTrue("onLongClick in Delete mode selects unpinned item", unpinnedId in adapter.selectedIds)

        // Select All selects ONLY the 2 unpinned items (pinned stays protected)
        allBtn.performClick()
        assertEquals(2, adapter.selectedIds.size)
        assertTrue(adapter.areAllUnpinnedSelected())
        val updatedDeleteBtn = clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_delete_action_btn)
        assertTrue(updatedDeleteBtn.isEnabled)
        assertEquals("2 Delete", updatedDeleteBtn.text.toString())

        // Tapping All again deselects all, then tap All again to re-select 2
        clipboardStrip.findViewById<View>(R.id.kb_clipboard_delete_all_btn).performClick()
        assertTrue(adapter.selectedIds.isEmpty())
        clipboardStrip.findViewById<View>(R.id.kb_clipboard_delete_all_btn).performClick()
        assertEquals(2, adapter.selectedIds.size)

        // Tap "[2] Delete" -> shows inline confirmation bar inside header (ZERO AlertDialog!)
        clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_delete_action_btn).performClick()
        val confirmLabel = clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_confirm_label)
        assertNotNull(confirmLabel)
        assertEquals("Delete 2 items?", confirmLabel.text.toString())

        // Confirm Delete -> batch-deletes both unpinned items, keeps pinned item, exits Delete mode, suppresses ghosting
        clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_confirm_delete_btn).performClick()
        dao.awaitPendingIoForTest()

        assertFalse(adapter.isDeleteMode)
        assertEquals(1, dao.count())
        assertEquals("Pinned secret", dao.getAt(0)?.text)

        // Primary clip was cleared & suppressed so stale broadcast cannot ghost "Unpinned two" back in
        manager.onPrimaryClipChanged()
        dao.awaitPendingIoForTest()
        assertEquals("Deleted active clip must NEVER ghost back into history", 1, dao.count())

        // Unpin remaining item and delete the very last item -> reaches 0 items cleanly & shows empty view
        val remainingId = dao.getAt(0)!!.id
        manager.toggleClipPinned(remainingId)
        dao.awaitPendingIoForTest()
        clipboardStrip.findViewById<ImageButton>(R.id.kb_clipboard_trash_btn).performClick()
        clipboardStrip.findViewById<View>(R.id.kb_clipboard_delete_all_btn).performClick()
        clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_delete_action_btn).performClick()
        assertEquals("Delete 1 item?", clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_confirm_label).text.toString())
        clipboardStrip.findViewById<TextView>(R.id.kb_clipboard_confirm_delete_btn).performClick()
        dao.awaitPendingIoForTest()

        assertEquals(0, adapter.itemCount)
        assertEquals(View.VISIBLE, emptyView.visibility)

        clipboardHistoryView.stopClipboardHistory()
        manager.onDestroy()
    }

    @Test
    fun `clipboard retention defaults to 0 non-vanishing, enforces 200 unpinned text cap with unlimited pinned, and persists async IO`() {
        assertEquals(0, Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME)
        val dao = ClipboardDao.getInstance(context)!!
        dao.clear()
        dao.awaitPendingIoForTest()

        // Insert a 30-day-old clip -> under default retention 0 ("Keep until cleared"), clearOldClips MUST keep it
        val thirtyDaysAgo = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
        dao.addClip(thirtyDaysAgo, pinned = false, text = "Very old clip")
        dao.clearOldClips(now = true)
        dao.awaitPendingIoForTest()
        assertEquals(1, dao.count())

        // Insert 5 pinned clips + 210 unpinned text clips -> exactly 5 pinned + 200 newest unpinned remain
        dao.clear()
        dao.awaitPendingIoForTest()
        for (i in 1..5) {
            dao.addClip(10_000L + i, pinned = true, text = "Pinned #$i")
        }
        for (i in 1..210) {
            dao.addClip(20_000L + i, pinned = false, text = "Unpinned #$i")
        }
        dao.awaitPendingIoForTest()

        val all = dao.getAll()
        val pinnedCount = all.count { it.isPinned }
        val unpinnedCount = all.count { !it.isPinned }
        assertEquals("All pinned clips must be retained", 5, pinnedCount)
        assertEquals("Unpinned text clips must be capped strictly at 200", ClipboardDao.MAX_UNPINNED_TEXT_CLIPS, unpinnedCount)
        assertTrue("Newest unpinned #210 must be kept", all.any { it.text == "Unpinned #210" })
        assertFalse("Oldest unpinned #1 must be evicted", all.any { it.text == "Unpinned #1" })
        assertFalse("Oldest unpinned #10 must be evicted", all.any { it.text == "Unpinned #10" })
        assertTrue("Unpinned #11 must be kept", all.any { it.text == "Unpinned #11" })
    }

    @Test
    fun `ephemeral screenshot works when history is OFF, enforces sensitive and MIME gates, deduplicates, stages only on tap, and sweeps cache`() {
        // Turn Clipboard History persistence OFF
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, false)
            putBoolean(Settings.PREF_SUGGEST_CLIPBOARD_CONTENT, true)
        }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo(), false, context.packageName),
        )
        assertFalse(Settings.getValues().mClipboardHistoryEnabled)

        // Seed a stale file in ephemeral_paste/ to verify onCreate() sweeps it
        val ephemeralDir = ClipboardHistoryManager.ephemeralPasteDir(context).apply { mkdirs() }
        val staleFile = File(ephemeralDir, "stale_previous_session.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertTrue(staleFile.exists())

        val ime = Robolectric.buildService(TestK25CLatinIME::class.java).create().get()
        val editText = EditText(context)
        var committedUri: Uri? = null
        var committedFlags = 0
        ime.fakeInputConnection = object : BaseInputConnection(editText, true) {
            override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
                committedUri = inputContentInfo.contentUri
                committedFlags = flags
                return true
            }
        }

        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        assertFalse("onCreate() must sweep stale ephemeral_paste/ files", staleFile.exists())

        val dao = ClipboardDao.getInstance(context)!!
        val daoCountBefore = dao.count()

        // Put a real readable content URI on the system clipboard while IME is hidden/backgrounded
        val sampleBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val shotUri = Uri.parse("content://com.example.screenshots/img_001.png")
        shadowOf(context.contentResolver).registerInputStream(shotUri, ByteArrayInputStream(sampleBytes))

        ime.inputViewShownForTest = false
        val systemClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        systemClipboard.setPrimaryClip(ClipData(ClipDescription("screenshot", arrayOf("image/png")), ClipData.Item(shotUri)))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("No live push while IME is hidden", 0, ime.liveClipboardPushCount)
        ime.inputViewShownForTest = true

        // 1) Blocked in plain text editor (no image/* contentMimeTypes)
        val plainEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        val parent = FrameLayout(themedContext)
        assertFalse(ClipboardHistoryManager.isImageEditorAllowed(plainEditor, "image/png"))
        assertNull("Image chip must NOT appear in plain text field", manager.getClipboardSuggestionView(plainEditor, parent))

        // 2) Blocked in sensitive fields (password, PIN, OTP, no-learning) even if image/* is advertised
        val passwordEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        EditorInfoCompat.setContentMimeTypes(passwordEditor, arrayOf("image/*"))
        assertFalse(ClipboardHistoryManager.isImageEditorAllowed(passwordEditor, "image/png"))
        assertNull(manager.getClipboardSuggestionView(passwordEditor, parent))

        val otpEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hintText = "Enter 6-digit OTP code"
        }
        EditorInfoCompat.setContentMimeTypes(otpEditor, arrayOf("image/*"))
        assertFalse(ClipboardHistoryManager.isImageEditorAllowed(otpEditor, "image/png"))

        val incognitoEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        EditorInfoCompat.setContentMimeTypes(incognitoEditor, arrayOf("image/*"))
        assertFalse(ClipboardHistoryManager.isImageEditorAllowed(incognitoEditor, "image/png"))

        // 3) Allowed in image-capable editor via checkFreshClipboardImageOnInputStart (even with history OFF)
        val imageEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        EditorInfoCompat.setContentMimeTypes(imageEditor, arrayOf("image/*"))
        ime.fakeEditorInfo = imageEditor
        assertTrue(ClipboardHistoryManager.isImageEditorAllowed(imageEditor, "image/png"))

        manager.checkFreshClipboardImageOnInputStart(imageEditor)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("checkFreshClipboardImageOnInputStart must trigger live clipboard suggestion", ime.liveClipboardPushCount >= 1)

        // Privacy-first: ZERO files written to ephemeral_paste/ on passive detection, ZERO writes to ClipboardDao
        assertEquals(daoCountBefore, dao.count())
        assertTrue(
            "Detection must NOT write image to disk passively",
            ephemeralDir.listFiles().orEmpty().isEmpty(),
        )

        val chip = manager.getClipboardSuggestionView(imageEditor, parent)
        assertNotNull("Image chip must appear in image-capable editor even with history OFF", chip)
        assertTrue("Still zero disk writes before tap", ephemeralDir.listFiles().orEmpty().isEmpty())

        // Re-register fresh InputStream for tap staging (previous decode thumbnail read consumed stream)
        shadowOf(context.contentResolver).registerInputStream(shotUri, ByteArrayInputStream(sampleBytes))

        // 4) 1-tap paste -> immediately clears chip, deduplicates, stages to cacheDir/ephemeral_paste/, and commits content
        chip!!.findViewById<TextView>(R.id.clipboard_suggestion_text).performClick()
        assertEquals("Chip must hide immediately on tap", View.GONE, chip.visibility)
        assertTrue("removeExternalSuggestions must be called immediately", ime.removedExternalSuggestionsCount >= 1)
        assertEquals("ClipboardDao must still have zero writes when history is OFF", daoCountBefore, dao.count())

        manager.awaitEphemeralStagingForTest()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            "Tapping Paste must stage image file into cacheDir/ephemeral_paste/",
            ephemeralDir.listFiles().orEmpty().isNotEmpty(),
        )
        assertNotNull("InputConnectionCompat.commitContent must receive staged FileProvider URI", committedUri)
        assertTrue(
            "Staged URI must use non-exported ClipboardContentProvider authority",
            committedUri.toString().contains(".keyboard.clipboard"),
        )
        assertTrue(
            "commitContent must pass INPUT_CONTENT_GRANT_READ_URI_PERMISSION",
            (committedFlags and androidx.core.view.inputmethod.InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0,
        )

        // 5) Deduplication: subsequent focus / checkFreshClipboardImageOnInputStart / duplicate broadcast NEVER re-pops
        val pushesBeforeRepeat = ime.liveClipboardPushCount
        manager.checkFreshClipboardImageOnInputStart(imageEditor)
        manager.onPrimaryClipChanged()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Consumed screenshot must NOT re-push on subsequent focus", pushesBeforeRepeat, ime.liveClipboardPushCount)
        assertNull("Consumed screenshot must NOT rebuild suggestion view", manager.getClipboardSuggestionView(imageEditor, parent))

        // 6) onDestroy() sweeps cacheDir/ephemeral_paste/
        manager.onDestroy()
        assertTrue("onDestroy() must sweep ephemeral_paste/ dir", ephemeralDir.listFiles().orEmpty().isEmpty())
    }

    class TestK25CLatinIME : LatinIME() {
        var liveClipboardPushCount = 0
        var removedExternalSuggestionsCount = 0
        var inputViewShownForTest = true
        var fakeInputConnection: InputConnection? = null
        var fakeEditorInfo: EditorInfo? = null

        @Deprecated("Overrides deprecated LatinIME helper")
        override fun enableHardwareAcceleration(): Boolean = false
        override fun isInputViewShown(): Boolean = inputViewShownForTest
        override fun hasSuggestionStripView(): Boolean = true
        override fun setNeutralSuggestionStrip() {}
        override fun getCurrentInputConnection(): InputConnection? = fakeInputConnection ?: super.getCurrentInputConnection()
        override fun getCurrentInputEditorInfo(): EditorInfo? = fakeEditorInfo ?: super.getCurrentInputEditorInfo()

        override fun onLiveClipboardSuggestionAvailable() {
            liveClipboardPushCount++
        }

        override fun removeExternalSuggestions() {
            removedExternalSuggestionsCount++
            super.removeExternalSuggestions()
        }
    }
}
