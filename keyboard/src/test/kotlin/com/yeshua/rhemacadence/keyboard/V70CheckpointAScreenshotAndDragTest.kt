// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.inputmethod.EditorInfoCompat
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.InputView
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.ToolbarKey
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import java.time.Duration
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V70CheckpointAScreenshotAndDragTest {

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
        RhemaKeyboardBridgeRegistry.register(
            object : RhemaKeyboardBridge {
                override fun isVoiceDictationAvailable(): Boolean = true
                override fun onVoiceKeyTapped() {}
                override fun onOpenKeyboardSettings() {}
                override fun onEditorChanged(packageName: String?, inputType: Int, imeOptions: Int) {}
                override fun onKeyboardHidden() {}
                override fun onEngineStatusUpdated(status: KeyboardEngineStatus) {}
            },
        )
        val textEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(textEditor, false, context.packageName),
        )
        themedContext = ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
        ClipboardHistoryManager.resetSuggestionDismissedForTest()
        ClipboardHistoryManager.sweepEphemeralPasteDir(context)
        clearFileProviderCacheForRobolectric()
        FakeMediaStoreProvider.reset()
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.READ_EXTERNAL_STORAGE,
        )
    }

    @After
    fun tearDown() {
        RhemaKeyboardBridgeRegistry.reset()
        FakeMediaStoreProvider.reset()
        ClipboardHistoryManager.sweepEphemeralPasteDir(context)
        clearFileProviderCacheForRobolectric()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private fun clearFileProviderCacheForRobolectric() {
        runCatching {
            val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    private fun registerFakeMediaStore() {
        val info = ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
            name = FakeMediaStoreProvider::class.java.name
        }
        Robolectric.buildContentProvider(FakeMediaStoreProvider::class.java).create(info)
    }

    private fun imageAcceptingEditor(): EditorInfo = EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT
        EditorInfoCompat.setContentMimeTypes(this, arrayOf("image/*"))
    }

    private fun buildLaidOutInputView(): Triple<InputView, SuggestionStripView, KeyboardOverflowPanelView> {
        Robolectric.buildService(TestV70LatinIME::class.java).create().get()
        val switcher = KeyboardSwitcher.getInstance()
        val inputView = switcher.onCreateInputView(themedContext, false) as InputView
        val mainKeyboardView = inputView.findViewById<MainKeyboardView>(R.id.keyboard_view)!!
        val builder = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), Settings.getValues())
        builder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        builder.setKeyboardGeometry(1080, 620)
        mainKeyboardView.setKeyboard(builder.build().getKeyboard(KeyboardElement.EMOJI_SMILEYS))
        val strip = inputView.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)!!
        val drawer = inputView.findViewById<KeyboardOverflowPanelView>(R.id.kb_overflow_tools_view)!!
        strip.setToolbarVisibility(true)
        drawer.refreshTools()

        // Attach to a real Activity window so Android's View.getLocationOnScreen() computes true screen coordinates.
        val hostActivity = Robolectric.buildActivity(Activity::class.java).setup().get()
        hostActivity.setContentView(inputView, FrameLayout.LayoutParams(1080, 900))
        shadowOf(Looper.getMainLooper()).idle()
        layoutInputView(inputView)
        return Triple(inputView, strip, drawer)
    }

    private fun layoutInputView(inputView: InputView) {
        val wSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY)
        inputView.measure(wSpec, hSpec)
        inputView.layout(0, 0, 1080, 900)
    }

    private fun centerOnScreen(view: View): Pair<Float, Float> {
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return (loc[0] + view.width * 0.5f) to (loc[1] + view.height * 0.5f)
    }

    private fun dispatchDragSequence(
        inputView: InputView,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
    ) {
        val t0 = SystemClock.uptimeMillis()
        val move1 = MotionEvent.obtain(t0, t0 + 20, MotionEvent.ACTION_MOVE, (fromX + toX) * 0.5f, (fromY + toY) * 0.5f, 0)
        val move2 = MotionEvent.obtain(t0, t0 + 40, MotionEvent.ACTION_MOVE, toX, toY, 0)
        val up = MotionEvent.obtain(t0, t0 + 60, MotionEvent.ACTION_UP, toX, toY, 0)
        try {
            inputView.dispatchTouchEvent(move1)
            inputView.dispatchTouchEvent(move2)
            inputView.dispatchTouchEvent(up)
        } finally {
            move1.recycle()
            move2.recycle()
            up.recycle()
        }
    }

    // ---- 1. ScreenshotPermissionHelper across API 30, 32, 33, 34, 35 ----

    @Test
    fun `ScreenshotPermissionHelper classifies FULL, PARTIAL, DENIED and required permissions across API 30 to 35`() {
        // API 30 & 32 -> READ_EXTERNAL_STORAGE
        for (sdk in listOf(Build.VERSION_CODES.R, Build.VERSION_CODES.S_V2)) {
            assertEquals(
                ScreenshotAccessState.FULL_GRANTED,
                ScreenshotPermissionHelper.classifyAccessState(sdk, false, false, true),
            )
            assertEquals(
                ScreenshotAccessState.DENIED,
                ScreenshotPermissionHelper.classifyAccessState(sdk, true, true, false),
            )
            assertArrayEquals(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                ScreenshotPermissionHelper.requiredRuntimePermissions(sdk),
            )
        }

        // API 33 -> READ_MEDIA_IMAGES only
        assertEquals(
            ScreenshotAccessState.FULL_GRANTED,
            ScreenshotPermissionHelper.classifyAccessState(Build.VERSION_CODES.TIRAMISU, true, false, false),
        )
        assertEquals(
            ScreenshotAccessState.DENIED,
            ScreenshotPermissionHelper.classifyAccessState(Build.VERSION_CODES.TIRAMISU, false, true, true),
        )
        assertArrayEquals(
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES),
            ScreenshotPermissionHelper.requiredRuntimePermissions(Build.VERSION_CODES.TIRAMISU),
        )

        // API 34 & 35 -> FULL vs PARTIAL_LIMITED vs DENIED
        for (sdk in listOf(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, Build.VERSION_CODES.VANILLA_ICE_CREAM)) {
            assertEquals(
                ScreenshotAccessState.FULL_GRANTED,
                ScreenshotPermissionHelper.classifyAccessState(sdk, true, true, false),
            )
            assertEquals(
                ScreenshotAccessState.FULL_GRANTED,
                ScreenshotPermissionHelper.classifyAccessState(sdk, true, false, false),
            )
            assertEquals(
                ScreenshotAccessState.PARTIAL_LIMITED,
                ScreenshotPermissionHelper.classifyAccessState(sdk, false, true, false),
            )
            assertEquals(
                ScreenshotAccessState.DENIED,
                ScreenshotPermissionHelper.classifyAccessState(sdk, false, false, true),
            )
            assertArrayEquals(
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                ),
                ScreenshotPermissionHelper.requiredRuntimePermissions(sdk),
            )
        }
    }

    // ---- 2. MediaStore detection: opt-in OFF, PARTIAL/DENIED no-op, Samsung + AOSP paths, pending retry cap, off-main-thread hidden capture, dedup, S1 gates, revocation ----

    @Test
    fun `isScreenshotMediaRow matches Samsung One UI and AOSP screenshot paths and ignores camera photos`() {
        assertTrue(ClipboardHistoryManager.isScreenshotMediaRow("IMG_001.png", "DCIM/Screenshots/", "Screenshots"))
        assertTrue(ClipboardHistoryManager.isScreenshotMediaRow("IMG_002.png", "Pictures/Screenshots/", "Screenshots"))
        assertTrue(ClipboardHistoryManager.isScreenshotMediaRow("Screenshot_20261204.jpg", "DCIM/Other/", "Other"))
        assertTrue(ClipboardHistoryManager.isScreenshotMediaRow("capture.png", "DCIM/Other/", "Screenshots"))
        assertFalse(ClipboardHistoryManager.isScreenshotMediaRow("IMG_20261204.jpg", "DCIM/Camera/", "Camera"))
        assertFalse(ClipboardHistoryManager.isScreenshotMediaRow("photo.png", "Pictures/WhatsApp/", "WhatsApp"))
    }

    @Test
    fun `MediaStore screenshot capture stays OFF by default and no-ops under PARTIAL_LIMITED or DENIED`() {
        registerFakeMediaStore()
        val nowSec = System.currentTimeMillis() / 1000L
        FakeMediaStoreProvider.rows = listOf(
            FakeMediaRow(101L, "Screenshot_1.png", "image/png", nowSec, nowSec, 2048L, "DCIM/Screenshots/", "Screenshots", 0),
        )

        val ime = Robolectric.buildService(TestV70LatinIME::class.java).create().get()
        val editor = imageAcceptingEditor()
        ime.fakeEditorInfo = editor
        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()

        // Default opt-in OFF -> observer inactive & zero queries
        assertFalse(Defaults.PREF_SCREENSHOT_AUTO_CAPTURE)
        assertFalse(manager.isScreenshotObserverActive())
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, FakeMediaStoreProvider.queryCount.get())
        assertFalse(manager.hasEphemeralScreenshot())

        // Opt-in ON with DENIED -> still inactive & zero queries
        KeyboardSettingsController.setScreenshotAutoCaptureEnabled(context, true)
        manager.syncScreenshotObserverState()
        assertFalse(manager.isScreenshotObserverActive())
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        assertEquals(0, FakeMediaStoreProvider.queryCount.get())

        // Opt-in ON with PARTIAL_LIMITED -> still inactive & zero queries
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(ScreenshotAccessState.PARTIAL_LIMITED, ScreenshotPermissionHelper.getAccessState(context))
        manager.syncScreenshotObserverState()
        assertFalse(manager.isScreenshotObserverActive())
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        assertEquals(0, FakeMediaStoreProvider.queryCount.get())

        manager.onDestroy()
    }

    @Test
    fun `hidden-keyboard screenshot queries off main thread on open, handles pending rows with bounded retries, deduplicates, enforces S1 gates, and cleans up on revocation`() {
        registerFakeMediaStore()
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        KeyboardSettingsController.setScreenshotAutoCaptureEnabled(context, true)

        val ime = Robolectric.buildService(TestV70LatinIME::class.java).create().get()
        val editor = imageAcceptingEditor()
        ime.fakeEditorInfo = editor
        val editText = EditText(context)
        ime.fakeInputConnection = object : BaseInputConnection(editText, true) {
            override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean = true
        }

        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        assertTrue("Observer must activate when opt-in ON + FULL_GRANTED", manager.isScreenshotObserverActive())

        val nowSec = System.currentTimeMillis() / 1000L

        // 1) Hidden keyboard: onScreenshotMediaChanged must NOT query MediaStore in background
        ime.inputViewShownForTest = false
        FakeMediaStoreProvider.rows = listOf(
            FakeMediaRow(201L, "IMG_camera.jpg", "image/jpeg", nowSec, nowSec, 4096L, "DCIM/Camera/", "Camera", 0),
            FakeMediaRow(202L, "Screenshot_samsung.png", "image/png", nowSec, nowSec, 4096L, "DCIM/Screenshots/", "Screenshots", 0),
        )
        manager.onScreenshotMediaChangedForTest()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        manager.awaitMediaStoreQueryForTest()
        assertEquals("Must not query MediaStore while keyboard is hidden", 0, FakeMediaStoreProvider.queryCount.get())

        // 2) Keyboard opens -> checkFreshClipboardImageOnInputStart runs MediaStore query OFF main thread and surfaces Samsung screenshot
        ime.inputViewShownForTest = true
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("MediaStore query must execute off the main thread", FakeMediaStoreProvider.sawOffMainThreadQuery.get())
        assertTrue("Samsung DCIM/Screenshots row must be surfaced as ephemeral candidate", manager.hasEphemeralScreenshot())
        assertTrue(ime.liveClipboardPushCount >= 1)

        // 3) S1 sensitive / incognito / plain-text editors NEVER render the screenshot chip
        val parent = FrameLayout(themedContext)
        val plainEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        assertNull(manager.getClipboardSuggestionView(plainEditor, parent))
        val passwordEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            EditorInfoCompat.setContentMimeTypes(this, arrayOf("image/*"))
        }
        assertNull(manager.getClipboardSuggestionView(passwordEditor, parent))
        val incognitoEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            EditorInfoCompat.setContentMimeTypes(this, arrayOf("image/*"))
        }
        assertNull(manager.getClipboardSuggestionView(incognitoEditor, parent))

        // 4) Render in allowed image editor & tap Paste -> consumes mediaId + URI so it NEVER re-pops
        val shotUri202 = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "202")
        val samplePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        shadowOf(context.contentResolver).registerInputStream(shotUri202, ByteArrayInputStream(samplePng))
        val chip = manager.getClipboardSuggestionView(editor, parent)
        assertNotNull(chip)
        shadowOf(context.contentResolver).registerInputStream(shotUri202, ByteArrayInputStream(samplePng))
        chip!!.findViewById<TextView>(R.id.clipboard_suggestion_text).performClick()
        manager.awaitEphemeralStagingForTest()
        shadowOf(Looper.getMainLooper()).idle()

        val pushesAfterPaste = ime.liveClipboardPushCount
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("Consumed screenshot mediaId=202 must never re-pop", manager.hasEphemeralScreenshot())
        assertEquals(pushesAfterPaste, ime.liveClipboardPushCount)

        // 5) Newer AOSP Pictures/Screenshots row with fresh ID=203 DOES appear
        FakeMediaStoreProvider.rows = listOf(
            FakeMediaRow(203L, "Screenshot_aosp.png", "image/png", nowSec + 1, nowSec + 1, 8192L, "Pictures/Screenshots/", "Screenshots", 0),
        )
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Newer AOSP screenshot with fresh mediaId=203 must surface", manager.hasEphemeralScreenshot())
        manager.dismissCurrentClipboardSuggestion()
        assertFalse(manager.hasEphemeralScreenshot())

        // 6) Pending row (IS_PENDING == 1 / SIZE == 0) skips & triggers strictly bounded retries (max 2 retries -> 3 total queries)
        FakeMediaStoreProvider.queryCount.set(0)
        FakeMediaStoreProvider.rows = listOf(
            FakeMediaRow(204L, "Screenshot_pending.png", "image/png", nowSec + 2, nowSec + 2, 0L, "DCIM/Screenshots/", "Screenshots", 1),
        )
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("Pending screenshot row must not be surfaced", manager.hasEphemeralScreenshot())

        // Advance through retry 1 (600ms), retry 2 (1200ms), and far beyond -> strictly capped at 1 + 2 = 3 queries
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1300))
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5000))
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            "Pending retries must be strictly bounded to 1 initial + 2 retries",
            1 + ClipboardHistoryManager.MAX_PENDING_SCREENSHOT_RETRIES,
            FakeMediaStoreProvider.queryCount.get(),
        )

        // 7) SecurityException / mid-session permission revocation immediately unregisters observer & clears candidate
        FakeMediaStoreProvider.throwSecurityException = true
        manager.checkFreshClipboardImageOnInputStart(editor)
        manager.awaitMediaStoreQueryForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("SecurityException must immediately unregister screenshot observer", manager.isScreenshotObserverActive())

        // Re-sync after external permission revocation also keeps observer OFF and clears candidate
        FakeMediaStoreProvider.throwSecurityException = false
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        manager.syncScreenshotObserverState()
        assertFalse(manager.isScreenshotObserverActive())
        assertFalse(manager.hasEphemeralScreenshot())

        manager.onDestroy()
    }

    // ---- 3. Top toolbar drag-reordering with drawer CLOSED and OPEN + synthetic ACTION_CANCEL safety + MORE_TOOLS lock ----

    @Test
    fun `top toolbar EMOJI CLIPBOARD VOICE reorder works with drawer CLOSED and OPEN, synthetic ACTION_CANCEL does not self-kill, MORE_TOOLS stays pinned, and closed-drawer long-press fallback fires`() {
        val (inputView, strip, drawer) = buildLaidOutInputView()
        val controller = inputView.toolbarDragSwapController
        assertNotNull(controller)

        val recordedCodes = mutableListOf<Int>()
        strip.setListener(
            object : SuggestionStripView.Listener {
                override fun pickSuggestionManually(word: SuggestedWords.SuggestedWordInfo?) {}
                override fun onCodeInput(primaryCode: Int, x: Int, y: Int, isKeyRepeat: Boolean) {
                    recordedCodes.add(primaryCode)
                }
                override fun removeSuggestion(word: String?) {}
                override fun removeExternalSuggestions() {}
                override fun onSwipeDownOnToolbar() {}
            },
            inputView,
        )

        // Ensure default 3 keys: EMOJI, CLIPBOARD, VOICE
        assertEquals(
            listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE),
            KeyboardSettingsController.getToolbarKeys(context),
        )
        val toolbarGroup = strip.findViewById<LinearLayout>(R.id.toolbar)
        assertEquals(3, toolbarGroup.childCount)

        // MORE_TOOLS is strictly non-draggable
        controller.beginToolbarDrag(ToolbarKey.MORE_TOOLS, strip.findViewById(R.id.kb_tools_pill_btn), 20f, 20f)
        assertFalse("MORE_TOOLS must never start a toolbar drag", controller.isDragging)

        // 1) Drawer CLOSED: drag VOICE to EMOJI slot -> [VOICE, EMOJI, CLIPBOARD]
        drawer.visibility = View.GONE
        strip.setToolsPanelOpen(false)
        layoutInputView(inputView)

        val voiceBtn = toolbarGroup.findViewWithTag<View>(ToolbarKey.VOICE)
        val emojiBtn = toolbarGroup.findViewWithTag<View>(ToolbarKey.EMOJI)
        assertNotNull(voiceBtn)
        assertNotNull(emojiBtn)
        val (voiceX, voiceY) = centerOnScreen(voiceBtn)
        val (emojiX, emojiY) = centerOnScreen(emojiBtn)

        controller.beginToolbarDrag(ToolbarKey.VOICE, voiceBtn, voiceX, voiceY)
        assertTrue("Synthetic ACTION_CANCEL must NOT self-kill drag", controller.isDragging)
        assertEquals("Dragged sourceView must dim to 0.35f", 0.35f, voiceBtn.alpha, 0.01f)

        dispatchDragSequence(inputView, voiceX, voiceY, emojiX, emojiY)
        assertFalse(controller.isDragging)
        assertEquals("SourceView alpha must restore to 1.0f after drop", 1.0f, voiceBtn.alpha, 0.01f)
        assertEquals(
            listOf(ToolbarKey.VOICE, ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD),
            KeyboardSettingsController.getToolbarKeys(context),
        )

        // 2) Drawer CLOSED: long-press CLIPBOARD without moving beyond slop -> triggers long-click fallback (CLIPBOARD_PASTE)
        layoutInputView(inputView)
        val clipBtn = toolbarGroup.findViewWithTag<View>(ToolbarKey.CLIPBOARD)
        val (clipX, clipY) = centerOnScreen(clipBtn)
        controller.beginToolbarDrag(ToolbarKey.CLIPBOARD, clipBtn, clipX, clipY)
        assertTrue(controller.isDragging)
        val tNow = SystemClock.uptimeMillis()
        val upSameSpot = MotionEvent.obtain(tNow, tNow + 10, MotionEvent.ACTION_UP, clipX, clipY, 0)
        try {
            inputView.dispatchTouchEvent(upSameSpot)
        } finally {
            upSameSpot.recycle()
        }
        assertTrue(
            "Closed-drawer release without moving must preserve CLIPBOARD long-press paste fallback",
            KeyCode.CLIPBOARD_PASTE in recordedCodes,
        )

        // 3) Drawer OPEN: reorder EMOJI to last slot -> [VOICE, CLIPBOARD, EMOJI]
        drawer.visibility = View.VISIBLE
        strip.setToolsPanelOpen(true)
        layoutInputView(inputView)
        val emojiBtnOpen = toolbarGroup.findViewWithTag<View>(ToolbarKey.EMOJI)
        val clipBtnOpen = toolbarGroup.findViewWithTag<View>(ToolbarKey.CLIPBOARD)
        val (eX, eY) = centerOnScreen(emojiBtnOpen)
        val (cX, cY) = centerOnScreen(clipBtnOpen)
        controller.beginToolbarDrag(ToolbarKey.EMOJI, emojiBtnOpen, eX, eY)
        assertTrue(controller.isDragging)
        dispatchDragSequence(inputView, eX, eY, cX, cY)
        assertEquals(
            listOf(ToolbarKey.VOICE, ToolbarKey.CLIPBOARD, ToolbarKey.EMOJI),
            KeyboardSettingsController.getToolbarKeys(context),
        )
    }

    // ---- 4. Bidirectional Drawer <-> Toolbar swap, rescuing displaced keys, empty toolbar drop, 7-icon cap ----

    @Test
    fun `bidirectional Drawer and Toolbar swaps rescue displaced toolbar-origin tools, restore cleanly, handle empty toolbar drop, and clamp to 7 without MORE_TOOLS`() {
        // Pure helper assertions: MAX_TOOLBAR_ICONS = 7, MORE_TOOLS excluded, displaced key returned
        val full7 = listOf(
            ToolbarKey.EMOJI,
            ToolbarKey.CLIPBOARD,
            ToolbarKey.VOICE,
            ToolbarKey.UNDO,
            ToolbarKey.REDO,
            ToolbarKey.DPAD,
            ToolbarKey.SETTINGS,
        )
        val clamped = ToolbarDragSwapHelper.swapOrReplaceWithDisplaced(full7, ToolbarKey.AI_POLISH, targetSlotIndex = -1)
        assertEquals(MAX_TOOLBAR_ICONS, clamped.updatedKeys.size)
        assertEquals(ToolbarKey.SETTINGS, clamped.displacedKey)
        assertFalse(ToolbarKey.MORE_TOOLS in clamped.updatedKeys)

        val moreToolsNoOp = ToolbarDragSwapHelper.swapOrReplaceWithDisplaced(full7, ToolbarKey.MORE_TOOLS, targetSlotIndex = 0)
        assertEquals(full7, moreToolsNoOp.updatedKeys)
        assertNull(moreToolsNoOp.displacedKey)

        // End-to-end View swap: drag UNDO from drawer onto VOICE slot on toolbar -> rescues VOICE into drawer
        val (inputView, strip, drawer) = buildLaidOutInputView()
        val controller = inputView.toolbarDragSwapController
        drawer.visibility = View.VISIBLE
        strip.setToolsPanelOpen(true)
        drawer.refreshTools()
        layoutInputView(inputView)

        val toolbarGroup = strip.findViewById<LinearLayout>(R.id.toolbar)
        val voiceBtn = toolbarGroup.findViewWithTag<View>(ToolbarKey.VOICE)
        val (voiceX, voiceY) = centerOnScreen(voiceBtn)
        val undoItem = KeyboardOverflowToolsRegistry.getDefaultTools().first { it.id == "undo" }
        val undoCell = View(themedContext)

        controller.beginDrawerDrag(ToolbarKey.UNDO, undoItem, undoCell, 100f, 500f)
        dispatchDragSequence(inputView, 100f, 500f, voiceX, voiceY)

        assertEquals(
            listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.UNDO),
            KeyboardSettingsController.getToolbarKeys(context),
        )
        // VOICE was rescued into OverflowToolsLayoutStore and survives fresh resolve (IME restart)!
        val activeAfterRescue = OverflowToolsLayoutStore.resolve(context).activeTools.map { it.id }
        assertTrue("Displaced VOICE must be rescued into OverflowToolsLayoutStore", "voice" in activeAfterRescue)

        // Drag VOICE back from drawer onto empty space on toolbar (or onto UNDO slot) -> restores VOICE and removes temporary drawer entry
        layoutInputView(inputView)
        val undoBtnOnBar = toolbarGroup.findViewWithTag<View>(ToolbarKey.UNDO)
        val (undoX, undoY) = centerOnScreen(undoBtnOnBar)
        val voiceItem = KeyboardOverflowToolsRegistry.getToolbarOriginTools().first { it.id == "voice" }
        controller.beginDrawerDrag(ToolbarKey.VOICE, voiceItem, View(themedContext), 100f, 500f)
        dispatchDragSequence(inputView, 100f, 500f, undoX, undoY)

        assertEquals(
            listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE),
            KeyboardSettingsController.getToolbarKeys(context),
        )
        assertFalse(
            "Returning VOICE to toolbar must remove its temporary drawer entry",
            OverflowToolsLayoutStore.resolve(context).activeTools.any { it.id == "voice" },
        )

        // Dragging EMOJI from toolbar into drawer removes EMOJI from toolbar and inserts it into drawer
        layoutInputView(inputView)
        val emojiBtn = toolbarGroup.findViewWithTag<View>(ToolbarKey.EMOJI)
        val (eX, eY) = centerOnScreen(emojiBtn)
        val (drawerX, drawerY) = centerOnScreen(drawer)
        controller.beginToolbarDrag(ToolbarKey.EMOJI, emojiBtn, eX, eY)
        dispatchDragSequence(inputView, eX, eY, drawerX, drawerY)

        assertEquals(
            listOf(ToolbarKey.CLIPBOARD, ToolbarKey.VOICE),
            KeyboardSettingsController.getToolbarKeys(context),
        )
        assertTrue(
            "EMOJI dragged to drawer must persist in OverflowToolsLayoutStore",
            OverflowToolsLayoutStore.resolve(context).activeTools.any { it.id == "emoji" },
        )

        // Dropping a drawer tool onto an EMPTY toolbar strip appends it cleanly
        KeyboardSettingsController.setToolbarKeys(context, emptyList())
        strip.refreshToolbarKeys()
        layoutInputView(inputView)
        assertEquals(0, toolbarGroup.childCount)
        val stripLoc = IntArray(2)
        strip.getLocationOnScreen(stripLoc)
        val emptyStripX = stripLoc[0] + strip.width * 0.75f
        val emptyStripY = stripLoc[1] + strip.height * 0.5f

        val redoItem = KeyboardOverflowToolsRegistry.getDefaultTools().first { it.id == "redo" }
        controller.beginDrawerDrag(ToolbarKey.REDO, redoItem, View(themedContext), 100f, 500f)
        dispatchDragSequence(inputView, 100f, 500f, emptyStripX, emptyStripY)
        assertEquals(listOf(ToolbarKey.REDO), KeyboardSettingsController.getToolbarKeys(context))
    }

    // ---- 5. Free-flowing overflow drawer reordering in BOTH normal paged mode AND Edit Tools mode ----

    @Test
    fun `overflow drawer reorders freely in normal paged mode including drawer-only tools and cross-page slots, and in Edit Tools mode, persisting across restart`() {
        val (inputView, strip, drawer) = buildLaidOutInputView()
        val controller = inputView.toolbarDragSwapController
        drawer.visibility = View.VISIBLE
        strip.setToolsPanelOpen(true)
        drawer.refreshTools()
        layoutInputView(inputView)

        assertFalse("Must start in normal paged mode", drawer.isToolsEditMode)
        val page0Cells = drawer.getNormalModeCellsForPageForTest(0)
        assertTrue("Page 0 must track rendered tool cells with global indices", page0Cells.size == 8)

        // 1) Normal mode: drag drawer-only tool "full_float" (toolbarKey == null, global index 4) to slot 0
        val fullFloatPair = page0Cells.first { (_, v) -> v.tag == "full_float" }
        val slot0Pair = page0Cells.first { (idx, _) -> idx == 0 }
        val fullFloatItem = KeyboardOverflowToolsRegistry.getDefaultTools().first { it.id == "full_float" }
        assertNull(ToolbarDragSwapHelper.toolbarKeyForToolId("full_float"))
        val (ffX, ffY) = centerOnScreen(fullFloatPair.second)
        val (s0X, s0Y) = centerOnScreen(slot0Pair.second)

        controller.beginDrawerDrag(null, fullFloatItem, fullFloatPair.second, ffX, ffY)
        assertTrue("Drawer-only tool (full_float) must be draggable in normal mode", controller.isDragging)
        dispatchDragSequence(inputView, ffX, ffY, s0X, s0Y)

        val afterNormalReorder = OverflowToolsLayoutStore.resolve(context).activeTools.map { it.id }
        assertEquals("full_float must move to global index 0 in normal mode", "full_float", afterNormalReorder[0])

        // 2) Cross-page normal mode: drag "keyboard_size" (drawer-only, on page 0) to page 1 global slot
        drawer.refreshTools()
        layoutInputView(inputView)
        val kbSizeItem = KeyboardOverflowToolsRegistry.getDefaultTools().first { it.id == "keyboard_size" }
        val kbSizeStartIdx = drawer.indexOfActiveTool("keyboard_size")
        assertTrue(kbSizeStartIdx in 0..7)
        val kbSizeCell = drawer.getNormalModeCellsForPageForTest(0).first { (_, v) -> v.tag == "keyboard_size" }.second
        val (ksX, ksY) = centerOnScreen(kbSizeCell)

        controller.beginDrawerDrag(null, kbSizeItem, kbSizeCell, ksX, ksY)
        assertTrue(controller.isDragging)

        // Switch to page 1 via edge auto-paging (hover within 40dp of right edge for 450ms)
        val drawerLoc = IntArray(2)
        drawer.getLocationOnScreen(drawerLoc)
        val rightEdgeX = drawerLoc[0] + drawer.width - 10f
        val drawerMidY = drawerLoc[1] + drawer.height * 0.5f
        val tEdge = SystemClock.uptimeMillis()
        val edgeMove = MotionEvent.obtain(tEdge, tEdge + 10, MotionEvent.ACTION_MOVE, rightEdgeX, drawerMidY, 0)
        try {
            inputView.dispatchTouchEvent(edgeMove)
        } finally {
            edgeMove.recycle()
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals("Hovering on right edge for 450ms must auto-flip to page 1", 1, drawer.getCurrentPageIndex())
        drawer.setCurrentPageForTest(1)
        shadowOf(Looper.getMainLooper()).idle()
        layoutInputView(inputView)
        val page1Cells = drawer.getNormalModeCellsForPageForTest(1)
        assertTrue("Page 1 must have global indices >= 8", page1Cells.isNotEmpty() && page1Cells.all { it.first >= 8 })
        val targetPage1Cell = page1Cells.last()
        val (rawP1X, rawP1Y) = centerOnScreen(targetPage1Cell.second)
        val p1X = rawP1X.coerceIn(drawerLoc[0] + 1f, drawerLoc[0] + drawer.width - 1f)
        val p1Y = rawP1Y.coerceIn(drawerLoc[1] + 1f, drawerLoc[1] + drawer.height - 1f)
        dispatchDragSequence(inputView, ksX, ksY, p1X, p1Y)

        val afterCrossPage = OverflowToolsLayoutStore.resolve(context).activeTools.map { it.id }
        assertTrue(
            "keyboard_size must land on page 1 (global index >= 8), actual order=$afterCrossPage",
            afterCrossPage.indexOf("keyboard_size") >= 8,
        )

        // 3) Edit Tools mode: reordering still works cleanly and persists across restart
        drawer.enterEditMode()
        layoutInputView(inputView)
        assertTrue(drawer.isToolsEditMode)
        val firstEditItem = OverflowToolsLayoutStore.getActiveTools(context)[0]
        val secondEditCell = drawer.findViewWithTag<View>("edit_active_${OverflowToolsLayoutStore.getActiveTools(context)[2].id}")
        val firstEditCell = drawer.findViewWithTag<View>("edit_active_${firstEditItem.id}")
        assertNotNull(firstEditCell)
        assertNotNull(secondEditCell)
        val (e0X, e0Y) = centerOnScreen(firstEditCell)
        val (e2X, e2Y) = centerOnScreen(secondEditCell)
        controller.beginDrawerDrag(ToolbarDragSwapHelper.toolbarKeyForToolId(firstEditItem.id), firstEditItem, firstEditCell, e0X, e0Y)
        dispatchDragSequence(inputView, e0X, e0Y, e2X, e2Y)

        val afterEditReorder = OverflowToolsLayoutStore.resolve(context).activeTools.map { it.id }
        assertEquals(firstEditItem.id, afterEditReorder[2])
        assertTrue("settings must remain locked/active", "settings" in afterEditReorder)
    }

    // ---- 6. Minimal & Outlined transparency defaults untouched ----

    @Test
    fun `Minimal and Outlined transparency defaults remain untouched`() {
        assertEquals(KeyboardTransparencyStyle.FROSTED.key, Defaults.PREF_TRANSPARENCY_STYLE)
        assertEquals(100, Defaults.PREF_FLOATING_ALPHA_PERCENT)
        assertEquals(KeyboardTransparencyStyle.FROSTED, KeyboardSettingsController.getTransparencyStyle(context))
        assertEquals(100, KeyboardSettingsController.getFloatingAlphaPercent(context))
    }

    // ---- Helpers / Fakes ----

    data class FakeMediaRow(
        val id: Long,
        val displayName: String,
        val mimeType: String,
        val dateAddedSec: Long,
        val dateModifiedSec: Long,
        val sizeBytes: Long,
        val relativePath: String,
        val bucketDisplayName: String,
        val isPending: Int,
    )

    class FakeMediaStoreProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            queryCount.incrementAndGet()
            if (Looper.myLooper() != Looper.getMainLooper()) {
                sawOffMainThreadQuery.set(true)
            }
            if (throwSecurityException) {
                throw SecurityException("Permission revoked")
            }
            val cols = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.IS_PENDING,
            )
            val cursor = MatrixCursor(cols)
            for (r in rows) {
                cursor.addRow(
                    arrayOf<Any>(
                        r.id,
                        r.displayName,
                        r.mimeType,
                        r.dateAddedSec,
                        r.dateModifiedSec,
                        r.sizeBytes,
                        r.bucketDisplayName,
                        r.relativePath,
                        r.isPending,
                    ),
                )
            }
            return cursor
        }

        override fun getType(uri: Uri): String = "image/png"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        companion object {
            @Volatile
            var rows: List<FakeMediaRow> = emptyList()
            @Volatile
            var throwSecurityException: Boolean = false
            val queryCount = AtomicInteger(0)
            val sawOffMainThreadQuery = AtomicBoolean(false)

            fun reset() {
                rows = emptyList()
                throwSecurityException = false
                queryCount.set(0)
                sawOffMainThreadQuery.set(false)
            }
        }
    }

    class TestV70LatinIME : LatinIME() {
        var liveClipboardPushCount = 0
        var inputViewShownForTest = true
        var fakeInputConnection: InputConnection? = null
        var fakeEditorInfo: EditorInfo? = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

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
    }
}
