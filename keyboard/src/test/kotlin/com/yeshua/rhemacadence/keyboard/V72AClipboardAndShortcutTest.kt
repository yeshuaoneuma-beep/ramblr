// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.edit
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryRecyclerView
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryView
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.database.Database
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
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
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V72AClipboardAndShortcutTest {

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
        RhemaKeyboardBridgeRegistry.reset()
    }

    @After
    fun tearDown() {
        RhemaKeyboardBridgeRegistry.reset()
        ClipboardDao.getInstance(context)?.let { dao ->
            dao.listener = null
            dao.clear()
            dao.awaitPendingIoForTest()
        }
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun `genuine SQLite v3 to v4 upgrade adds SHORTCUT column and preserves all pinned and unpinned clips`() {
        val dbName = "test_v3_upgrade_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)
        try {
            // Create a genuine version-3 SQLite database with the pre-v72 schema
            val legacyHelper = object : SQLiteOpenHelper(context, dbName, null, 3) {
                override fun onCreate(db: SQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE CLIPBOARD (
                            ID INTEGER PRIMARY KEY,
                            TIMESTAMP INTEGER NOT NULL,
                            PINNED TINYINT NOT NULL,
                            TEXT TEXT,
                            FILE TEXT,
                            MIME_TYPE TEXT
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        "INSERT INTO CLIPBOARD (ID, TIMESTAMP, PINNED, TEXT, FILE, MIME_TYPE) VALUES (1, 1000, 1, 'Pinned v3 clip', NULL, NULL)",
                    )
                    db.execSQL(
                        "INSERT INTO CLIPBOARD (ID, TIMESTAMP, PINNED, TEXT, FILE, MIME_TYPE) VALUES (2, 2000, 0, 'Unpinned v3 clip', NULL, NULL)",
                    )
                }

                override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }
            legacyHelper.writableDatabase.close()
            legacyHelper.close()

            // Open with Database v4 -> triggers real onUpgrade(3 -> 4)
            val upgradedDb = Database.openIsolatedForTest(context, dbName)
            try {
                val columns = mutableSetOf<String>()
                upgradedDb.readableDatabase.rawQuery("PRAGMA table_info(CLIPBOARD)", null).use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    while (c.moveToNext()) {
                        columns.add(c.getString(nameIdx).uppercase(Locale.US))
                    }
                }
                assertTrue("SHORTCUT column must exist after v3->v4 upgrade", "SHORTCUT" in columns)

                val dao = ClipboardDao.createForTest(upgradedDb)
                assertEquals(2, dao.count())
                val pinned = dao.get(1L)
                val unpinned = dao.get(2L)
                assertNotNull(pinned)
                assertNotNull(unpinned)
                assertTrue(pinned!!.isPinned)
                assertEquals("Pinned v3 clip", pinned.text)
                assertNull(pinned.shortcut)
                assertFalse(unpinned!!.isPinned)
                assertEquals("Unpinned v3 clip", unpinned.text)

                // Verify new shortcut persistence works on the upgraded table
                val updated = dao.updateClip(1L, "Pinned v3 clip", "home")
                dao.awaitPendingIoForTest()
                assertEquals("home", updated?.shortcut)

                // Reload fresh DAO from disk to prove SQLite persisted SHORTCUT
                val reloadedDao = ClipboardDao.createForTest(upgradedDb)
                assertEquals("home", reloadedDao.get(1L)?.shortcut)
            } finally {
                upgradedDb.close()
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `shortcut normalization, case-insensitive lookup, uniqueness, and pinned-never-expire invariants hold`() {
        assertTrue(ClipboardDao.isValidOptionalShortcut(null))
        assertTrue(ClipboardDao.isValidOptionalShortcut(""))
        assertTrue(ClipboardDao.isValidOptionalShortcut("   "))
        assertTrue(ClipboardDao.isValidOptionalShortcut("addr"))
        assertFalse(ClipboardDao.isValidOptionalShortcut("my addr"))
        assertFalse(ClipboardDao.isValidOptionalShortcut("a\tb"))
        assertNull(ClipboardDao.normalizeShortcut("   "))
        assertNull(ClipboardDao.normalizeShortcut("two words"))
        assertEquals("addr", ClipboardDao.normalizeShortcut("  addr  "))
        assertEquals(ClipboardDao.MAX_SHORTCUT_LENGTH, ClipboardDao.normalizeShortcut("a".repeat(50))?.length)

        val dao = ClipboardDao.getInstance(context)!!
        val first = dao.addManualClip("123 Main Street", shortcut = "addr", pinned = true)
        val second = dao.addManualClip("456 Oak Avenue", shortcut = "ADDR", pinned = true)
        dao.awaitPendingIoForTest()

        assertNotNull(first)
        assertNotNull(second)
        // Assigning case-insensitively matching shortcut "ADDR" to second clears it from first
        assertNull("Conflicting shortcut must be cleared from older clip", dao.get(first!!.id)?.shortcut)
        assertEquals("ADDR", dao.get(second!!.id)?.shortcut)

        // Case-insensitive lookup resolves to second
        assertEquals(second.id, dao.findByShortcut("addr")?.id)
        assertEquals(second.id, dao.findByShortcut("AdDr")?.id)
        assertNull(dao.findByShortcut("bad space"))

        // Pinned-never-expire invariant even with 1-hour retention and 30-day-old timestamps
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putInt(Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME, 60)
        }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, context.packageName),
        )
        val thirtyDaysAgo = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
        val oldPinned = dao.addManualClip("Forever pinned", shortcut = "sig", pinned = true, timestamp = thirtyDaysAgo)!!
        val oldUnpinned = dao.addManualClip("Old unpinned", shortcut = "tmp", pinned = false, timestamp = thirtyDaysAgo)!!
        dao.awaitPendingIoForTest()

        dao.clearOldClips(now = true)
        dao.awaitPendingIoForTest()

        assertNotNull("Pinned clip must NEVER expire", dao.get(oldPinned.id))
        assertEquals("sig", dao.get(oldPinned.id)?.shortcut)
        assertNull("Expired unpinned clip must be pruned", dao.get(oldUnpinned.id))
    }

    @Test
    fun `shortcut expansion enforces S1 privacy gates, respects strip priority, and atomically replaces typed token`() {
        val dao = ClipboardDao.getInstance(context)!!
        dao.addManualClip("123 Rhema Way, London", shortcut = "addr", pinned = true)
        dao.awaitPendingIoForTest()

        val ime = Robolectric.buildService(TestV72ALatinIME::class.java).create().get()
        val manager = ime.getClipboardHistoryManager()
        val normalEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

        // S1 hard-blocking: null, password, OTP, no-learning, and incognito
        assertNull("Null editor must fail closed", manager.resolveShortcutExpansion("addr", null))
        assertNull(
            "Password editor must block shortcut expansion",
            manager.resolveShortcutExpansion(
                "addr",
                EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD },
            ),
        )
        assertNull(
            "OTP editor must block shortcut expansion",
            manager.resolveShortcutExpansion(
                "addr",
                EditorInfo().apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    hintText = "Enter 6-digit OTP code"
                },
            ),
        )
        assertNull(
            "No-learning editor must block shortcut expansion",
            manager.resolveShortcutExpansion(
                "addr",
                EditorInfo().apply {
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                },
            ),
        )

        // Normal editor resolves shortcut
        val resolved = manager.resolveShortcutExpansion("ADDR", normalEditor)
        assertNotNull(resolved)
        assertEquals("123 Rhema Way, London", resolved?.text)

        // Incognito mode hard-blocks shortcut expansion
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true)
        }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(normalEditor, false, context.packageName),
        )
        assertNull(
            "Incognito mode must block shortcut expansion",
            manager.resolveShortcutExpansion("addr", normalEditor),
        )

        // Restore non-incognito and test SuggestionStripView priority + atomic replacement
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false)
        }
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(normalEditor, false, context.packageName),
        )

        val strip = SuggestionStripView(themedContext, null)
        var accepted = false
        strip.setClipboardShortcutExpansion("addr", "123 Rhema Way, London") {
            accepted = true
        }
        assertTrue(strip.isClipboardShortcutVisible())
        assertEquals(
            "123 Rhema Way, London",
            strip.findViewById<TextView>(R.id.kb_clipboard_shortcut_text).text.toString(),
        )

        // Priority: Voice overlay > AI Polish overlay > AI Panel > Clipboard shortcut
        val voiceDummy = View(themedContext)
        strip.setVoiceOverlayView(voiceDummy)
        assertFalse("Voice overlay must take priority over shortcut chip", strip.isClipboardShortcutVisible())
        strip.setVoiceOverlayView(null)
        assertTrue(strip.isClipboardShortcutVisible())

        val aiDummy = View(themedContext)
        strip.setAiPolishOverlayView(aiDummy)
        assertFalse("AI Polish overlay must take priority over shortcut chip", strip.isClipboardShortcutVisible())
        strip.setAiPolishOverlayView(null)
        assertTrue(strip.isClipboardShortcutVisible())

        strip.setAiPanelOpen(true)
        assertFalse("Open AI Panel must take priority over shortcut chip", strip.isClipboardShortcutVisible())
        strip.setAiPanelOpen(false)
        assertTrue(strip.isClipboardShortcutVisible())

        // Tapping chip invokes onAccept
        strip.findViewById<View>(R.id.kb_clipboard_shortcut_chip).performClick()
        assertTrue(accepted)

        // Dismiss button clears shortcut chip
        strip.findViewById<View>(R.id.kb_clipboard_shortcut_dismiss).performClick()
        assertFalse(strip.isClipboardShortcutVisible())

        // End-to-end LatinIME setSuggestions -> tap chip -> atomic token replacement
        ime.editorInfoForTest = normalEditor
        ime.beforeCursorText = "addr"
        ime.setSuggestionStripForTest(strip)
        val typedInfo = SuggestedWords.SuggestedWordInfo(
            "addr",
            "",
            0,
            SuggestedWords.SuggestedWordInfo.KIND_TYPED,
            null,
            SuggestedWords.SuggestedWordInfo.NOT_AN_INDEX,
            SuggestedWords.SuggestedWordInfo.NOT_A_CONFIDENCE,
        )
        val words = SuggestedWords(
            arrayListOf(typedInfo),
            null,
            typedInfo,
            true,
            false,
            false,
            SuggestedWords.INPUT_STYLE_TYPING,
            1,
        )
        ime.setSuggestions(words)
        assertTrue("LatinIME must surface clipboard shortcut chip when typed word matches", strip.isClipboardShortcutVisible())

        strip.findViewById<View>(R.id.kb_clipboard_shortcut_chip).performClick()
        assertEquals(4, ime.lastReplacedBeforeLen)
        assertEquals(0, ime.lastReplacedAfterLen)
        assertEquals("123 Rhema Way, London", ime.lastReplacementText)
        assertFalse("Chip must clear after applying expansion", strip.isClipboardShortcutVisible())
    }

    @Test
    fun `in-keyboard ClipboardHistoryView Manage button calls bridge and swipe-to-delete supports instant Undo delete`() {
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

        val ime = Robolectric.buildService(TestV72ALatinIME::class.java).create().get()
        val switcher = KeyboardSwitcher.getInstance()
        val inputView = switcher.onCreateInputView(themedContext, false)
        val clipboardHistoryView = inputView.findViewById<ClipboardHistoryView>(R.id.clipboard_history_view)
        val clipboardRecycler = clipboardHistoryView.findViewById<ClipboardHistoryRecyclerView>(R.id.clipboard_list)
        val clipboardStrip = switcher.clipboardStrip

        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        val dao = ClipboardDao.getInstance(context)!!
        val pinned = dao.addManualClip("Pinned address", shortcut = "addr", pinned = true, timestamp = 1_000L)!!
        val unpinned = dao.addManualClip("Temporary snippet", shortcut = "tmp", pinned = false, timestamp = 2_000L)!!
        dao.awaitPendingIoForTest()

        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        clipboardHistoryView.startClipboardHistory(manager, null, editorInfo, ime.mKeyboardActionListener)
        val adapter = clipboardHistoryView.clipboardAdapter
        assertEquals(2, adapter.itemCount)

        // Verify shortcut badge renders on entry with shortcut
        val pinnedHolder = adapter.onCreateViewHolder(clipboardRecycler, 0)
        adapter.onBindViewHolder(pinnedHolder, 0)
        val badge = pinnedHolder.itemView.findViewById<TextView>(R.id.kb_clipboard_shortcut_badge)
        assertEquals(View.VISIBLE, badge.visibility)
        assertEquals("addr", badge.text.toString())

        // Verify Manage button calls bridge with SETTINGS_PAGE_CLIPBOARD
        val manageBtn = clipboardStrip.findViewById<View>(R.id.kb_clipboard_manage_btn)
        assertNotNull("Manage button must exist in normal clipboard header", manageBtn)
        manageBtn.performClick()
        assertEquals(listOf(RhemaKeyboardBridge.SETTINGS_PAGE_CLIPBOARD), openedPages)

        // Safe when bridge is NO_OP
        RhemaKeyboardBridgeRegistry.reset()
        manageBtn.performClick()

        // Swipe-to-delete unpinned item (index 1) -> replaces swiped slot in-place with high-contrast white Undo delete card
        assertFalse(adapter.hasPendingUndoSlot())
        clipboardRecycler.swipeForTest(1)
        dao.awaitPendingIoForTest()
        assertEquals(1, dao.count())
        assertNull(dao.get(unpinned.id))
        assertTrue(adapter.hasPendingUndoSlot())
        assertEquals(1, adapter.pendingUndoPosition)
        assertEquals(2, adapter.itemCount)

        val undoHolder = adapter.onCreateViewHolder(clipboardRecycler, 0)
        adapter.onBindViewHolder(undoHolder, 1)
        val undoCard = undoHolder.itemView.findViewById<View>(R.id.kb_clipboard_undo_card)
        val undoBtn = undoHolder.itemView.findViewById<View>(R.id.kb_clipboard_undo_btn)
        assertEquals(View.VISIBLE, undoCard.visibility)

        // Tap Undo delete -> restores exact entry (same ID, text, shortcut) and clears undo slot immediately
        undoBtn.performClick()
        dao.awaitPendingIoForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, dao.count())
        val restored = dao.get(unpinned.id)
        assertNotNull("Restored clip must keep original ID", restored)
        assertEquals("Temporary snippet", restored?.text)
        assertEquals("tmp", restored?.shortcut)
        assertEquals(pinned.id, dao.get(pinned.id)?.id)
        assertFalse(adapter.hasPendingUndoSlot())

        clipboardHistoryView.stopClipboardHistory()
        manager.onDestroy()
    }
}

class TestV72ALatinIME : LatinIME() {
    var editorInfoForTest: EditorInfo? = null
    var beforeCursorText: String = ""
    var lastReplacedBeforeLen: Int = -1
    var lastReplacedAfterLen: Int = -1
    var lastReplacementText: String? = null

    override fun onCreate() {
        helium314.keyboard.latin.RichInputMethodManager.init(this)
        val richImmField = LatinIME::class.java.getDeclaredField("mRichImm")
        richImmField.isAccessible = true
        richImmField.set(this, helium314.keyboard.latin.RichInputMethodManager.getInstance())
        Settings.getInstance().loadSettings(
            this,
            Locale.US,
            InputAttributes(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }, false, packageName),
        )
        KeyboardSwitcher.init(this)
        getClipboardHistoryManager().onCreate()
    }

    fun setSuggestionStripForTest(strip: SuggestionStripView) {
        val field = LatinIME::class.java.getDeclaredField("mSuggestionStripView")
        field.isAccessible = true
        field.set(this, strip)
    }

    override fun onEvaluateInputViewShown(): Boolean = true

    override fun getCurrentInputEditorInfo(): EditorInfo? = editorInfoForTest ?: super.getCurrentInputEditorInfo()

    override fun getTextBeforeCursorForBridge(maxChars: Int): CharSequence =
        beforeCursorText.takeLast(maxChars)

    override fun replaceSurroundingForBridge(
        beforeLength: Int,
        afterLength: Int,
        replacement: CharSequence,
    ): Boolean {
        lastReplacedBeforeLen = beforeLength
        lastReplacedAfterLen = afterLength
        lastReplacementText = replacement.toString()
        return true
    }

    override fun getCurrentInputConnection(): InputConnection =
        BaseInputConnection(EditText(this), true)
}
