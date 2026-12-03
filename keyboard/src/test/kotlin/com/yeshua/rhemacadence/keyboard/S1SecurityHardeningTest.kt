// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.PersistableBundle
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.inputmethod.EditorInfoCompat
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.compat.ClipboardManagerCompat
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Settings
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
import java.io.InputStream
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class S1SecurityHardeningTest {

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
        loadNormalTextSettings()
        themedContext = ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
        ClipboardHistoryManager.resetSuggestionDismissedForTest()
        ClipboardDao.getInstance(context)?.let { dao ->
            dao.listener = null
            dao.clear()
            dao.awaitPendingIoForTest()
        }
        ClipboardHistoryManager.sweepEphemeralPasteDir(context)
    }

    @After
    fun tearDown() {
        ClipboardDao.getInstance(context)?.let { dao ->
            dao.listener = null
            dao.clear()
            dao.awaitPendingIoForTest()
        }
        ClipboardHistoryManager.sweepEphemeralPasteDir(context)
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private fun loadNormalTextSettings(editorInfo: EditorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }) {
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(editorInfo, false, context.packageName),
        )
    }

    private fun repoRoot(): File = generateSequence(
        File(requireNotNull(System.getProperty("user.dir"))),
    ) { it.parentFile }
        .first { File(it, "keyboard/src/main/AndroidManifest.xml").isFile && File(it, "PRIVACY.md").isFile }

    // 1. Clip sensitivity detection: API 33+ EXTRA_IS_SENSITIVE, legacy string boolean true, AND int 1
    @Test
    fun `1 getClipSensitivity detects API33 EXTRA_IS_SENSITIVE, legacy boolean true, and integer 1, returning false otherwise`() {
        assertFalse(ClipboardManagerCompat.getClipSensitivity(null))

        val plainDesc = ClipDescription("plain", arrayOf("text/plain"))
        assertFalse(ClipboardManagerCompat.getClipSensitivity(plainDesc))

        val falseBoolDesc = ClipDescription("false_bool", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", false)
            }
        }
        assertFalse(ClipboardManagerCompat.getClipSensitivity(falseBoolDesc))

        val zeroIntDesc = ClipDescription("zero_int", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply {
                putInt("android.content.extra.IS_SENSITIVE", 0)
            }
        }
        assertFalse(ClipboardManagerCompat.getClipSensitivity(zeroIntDesc))

        val api33BoolDesc = ClipDescription("api33_bool", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        assertTrue(ClipboardManagerCompat.getClipSensitivity(api33BoolDesc))

        val legacyBoolDesc = ClipDescription("legacy_bool", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        assertTrue(ClipboardManagerCompat.getClipSensitivity(legacyBoolDesc))

        val intOneDesc = ClipDescription("oem_int_1", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply {
                putInt("android.content.extra.IS_SENSITIVE", 1)
            }
        }
        assertTrue("Integer 1 sensitivity flag must be detected", ClipboardManagerCompat.getClipSensitivity(intOneDesc))
    }

    // 2. isClipSensitive dead-code regression for password input types when ClipDescription extras are absent/false
    @Test
    fun `2 isClipSensitive returns true for password input types even when ClipDescription extras are absent or false`() {
        val ime = Robolectric.buildService(TestS1LatinIME::class.java).create().get()
        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ordinary", "hello"))

        val passwordInputTypes = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )
        passwordInputTypes.forEach { inputType ->
            assertTrue(
                "Password inputType=0x${inputType.toString(16)} must be treated as sensitive even without clip extras",
                manager.isClipSensitive(inputType),
            )
        }
        assertFalse("Normal text inputType without sensitive clip extras must be false", manager.isClipSensitive(InputType.TYPE_CLASS_TEXT))

        // Sensitive clip extra returns true even on normal text inputType
        val sensitiveClip = ClipData.newPlainText("pw", "s3cr3t").apply {
            description.extras = PersistableBundle().apply { putInt("android.content.extra.IS_SENSITIVE", 1) }
        }
        clipboard.setPrimaryClip(sensitiveClip)
        assertTrue(manager.isClipSensitive(InputType.TYPE_CLASS_TEXT))

        manager.onDestroy()
    }

    // 3. fetchPrimaryClip never writes EXTRA_IS_SENSITIVE or incognito/password/OTP clips into ClipboardDao
    @Test
    fun `3 fetchPrimaryClip never persists EXTRA_IS_SENSITIVE or incognito, password, or OTP editor clips into ClipboardDao`() {
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ENABLE_CLIPBOARD_HISTORY, true)
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false)
        }
        val normalEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        loadNormalTextSettings(normalEditor)

        val ime = Robolectric.buildService(TestS1LatinIME::class.java).create().get()
        ime.fakeEditorInfo = normalEditor
        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()

        val dao = ClipboardDao.getInstance(context)!!
        dao.clear()
        dao.awaitPendingIoForTest()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        // A) EXTRA_IS_SENSITIVE boolean true -> never persisted
        val sensitiveBoolClip = ClipData.newPlainText("pw", "MyPassword123!").apply {
            description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        clipboard.setPrimaryClip(sensitiveBoolClip)
        manager.fetchPrimaryClip()
        dao.awaitPendingIoForTest()
        assertEquals("EXTRA_IS_SENSITIVE (boolean) clip must never persist", 0, dao.count())

        // B) EXTRA_IS_SENSITIVE int 1 -> never persisted
        val sensitiveIntClip = ClipData.newPlainText("pw2", "AnotherSecret456!").apply {
            description.extras = PersistableBundle().apply { putInt("android.content.extra.IS_SENSITIVE", 1) }
        }
        clipboard.setPrimaryClip(sensitiveIntClip)
        manager.fetchPrimaryClip()
        dao.awaitPendingIoForTest()
        assertEquals("EXTRA_IS_SENSITIVE (int 1) clip must never persist", 0, dao.count())

        // C) Password editor -> never persisted
        val passwordEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        ime.fakeEditorInfo = passwordEditor
        loadNormalTextSettings(passwordEditor)
        clipboard.setPrimaryClip(ClipData.newPlainText("pw3", "CopiedFromPasswordField"))
        manager.fetchPrimaryClip()
        dao.awaitPendingIoForTest()
        assertEquals("Clip copied in password editor must never persist", 0, dao.count())

        // D) OTP editor -> never persisted
        val otpEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hintText = "Enter 6-digit OTP"
        }
        ime.fakeEditorInfo = otpEditor
        loadNormalTextSettings(otpEditor)
        clipboard.setPrimaryClip(ClipData.newPlainText("otp", "847291"))
        manager.fetchPrimaryClip()
        dao.awaitPendingIoForTest()
        assertEquals("Clip copied in OTP editor must never persist", 0, dao.count())

        // E) Manual Always Incognito -> never persisted
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true)
        }
        ime.fakeEditorInfo = normalEditor
        loadNormalTextSettings(normalEditor)
        assertTrue(Settings.getValues().mIncognitoModeEnabled)
        clipboard.setPrimaryClip(ClipData.newPlainText("incog", "IncognitoNote"))
        manager.fetchPrimaryClip()
        dao.awaitPendingIoForTest()
        assertEquals("Clip copied while Always Incognito is ON must never persist", 0, dao.count())

        // F) Control: normal clip in normal editor with incognito OFF persists cleanly
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false)
        }
        ime.fakeEditorInfo = normalEditor
        loadNormalTextSettings(normalEditor)
        clipboard.setPrimaryClip(ClipData.newPlainText("ok", "NormalPublicClip"))
        manager.fetchPrimaryClip()
        dao.awaitPendingIoForTest()
        assertEquals("Normal clip in non-sensitive editor should persist", 1, dao.count())
        assertEquals("NormalPublicClip", dao.getAt(0)?.text)

        manager.onDestroy()
    }

    // 4. getClipboardSuggestionView returns null in password/PIN/OTP/no-learning/Always Incognito & never leaks secret length
    @Test
    fun `4 getClipboardSuggestionView fails closed in sensitive and incognito editors and never leaks secret length`() {
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_SUGGEST_CLIPBOARD_CONTENT, true)
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false)
        }
        val normalEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        loadNormalTextSettings(normalEditor)

        val ime = Robolectric.buildService(TestS1LatinIME::class.java).create().get()
        ime.fakeEditorInfo = normalEditor
        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        val parent = FrameLayout(themedContext)

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("plain", "Hello world"))
        ClipboardHistoryManager.resetSuggestionDismissedForTest()

        // Sanity: allowed in normal editor
        assertNotNull(manager.getClipboardSuggestionView(normalEditor, parent))

        val blockedEditors = listOf(
            "null" to null,
            "password" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD },
            "pin" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD },
            "otp" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "Enter OTP code" },
            "2fa" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "2FA token" },
            "cvv" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER; hintText = "CVV" },
            "no_learning" to EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            },
        )
        blockedEditors.forEach { (label, editor) ->
            assertNull(
                "Clipboard suggestion pill must be null in $label editor",
                manager.getClipboardSuggestionView(editor, parent),
            )
        }

        // Manual Always Incognito blocks even normal editor
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, true)
        }
        loadNormalTextSettings(normalEditor)
        assertNull(
            "Clipboard suggestion pill must be null when PREF_ALWAYS_INCOGNITO_MODE is enabled",
            manager.getClipboardSuggestionView(normalEditor, parent),
        )

        // Sensitive clip in normal editor: suppressed (returns null) and never leaks secret length via "*".repeat(...)
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false)
        }
        loadNormalTextSettings(normalEditor)
        val secretClip = ClipData.newPlainText("pw", "Exact16CharSecrt").apply {
            description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        clipboard.setPrimaryClip(secretClip)
        ClipboardHistoryManager.resetSuggestionDismissedForTest()
        val sensitiveView = manager.getClipboardSuggestionView(normalEditor, parent)
        if (sensitiveView != null) {
            val pillText = sensitiveView.findViewById<TextView>(R.id.clipboard_suggestion_text).text.toString()
            assertFalse("Sensitive pill must never leak secret length with asterisks", pillText == "*".repeat(16))
        } else {
            assertNull(sensitiveView)
        }

        val chmSource = File(repoRoot(), "keyboard/src/main/java/helium314/keyboard/latin/ClipboardHistoryManager.kt").readText()
        assertFalse(
            "ClipboardHistoryManager.kt must not contain password-length side channel '\"*\".repeat('",
            chmSource.contains("\"*\" .repeat(") || chmSource.contains("\"*\"" + ".repeat("),
        )

        manager.onDestroy()
    }

    // 5. ClipboardDao.clear() reports real pre-clear count; addClipUri rejects non-image MIMEs & avoids ".null"
    @Test
    fun `5 ClipboardDao clear reports real count and addClipUri enforces image allowlist, safe extensions, and streaming cap`() {
        val dao = ClipboardDao.getInstance(context)!!
        dao.clear()
        dao.awaitPendingIoForTest()

        dao.addClip(1000L, false, "clip 1")
        dao.addClip(2000L, false, "clip 2")
        dao.addClip(3000L, true, "clip 3")
        dao.awaitPendingIoForTest()
        assertEquals(3, dao.count())

        var removedPosition = -1
        var removedCount = -1
        dao.listener = object : ClipboardDao.Listener {
            override fun onClipInserted(position: Int) {}
            override fun onClipsRemoved(position: Int, count: Int) {
                removedPosition = position
                removedCount = count
            }
            override fun onClipMoved(oldPosition: Int, newPosition: Int) {}
        }

        dao.clear()
        dao.awaitPendingIoForTest()
        assertEquals(0, removedPosition)
        assertEquals("clear() must report pre-clear count (3), not 0", 3, removedCount)
        dao.listener = null

        // Non-image MIMEs must be rejected
        val pdfUri = Uri.parse("content://com.example.test/doc.pdf")
        shadowOf(context.contentResolver).registerInputStream(pdfUri, ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)))
        dao.addClipUri(4000L, false, pdfUri, ClipDescription("pdf", arrayOf("application/pdf")), context)
        dao.awaitPendingIoForTest()
        assertEquals("Non-image MIME application/pdf must be rejected", 0, dao.count())

        val binUri = Uri.parse("content://com.example.test/raw.bin")
        shadowOf(context.contentResolver).registerInputStream(binUri, ByteArrayInputStream(byteArrayOf(5, 6, 7)))
        dao.addClipUri(4001L, false, binUri, ClipDescription("bin", arrayOf("application/octet-stream")), context)
        dao.awaitPendingIoForTest()
        assertEquals("Non-image MIME application/octet-stream must be rejected", 0, dao.count())

        // Unknown image/* subtype must produce safe sanitized extension (NEVER ".null")
        val weirdImgUri = Uri.parse("content://com.example.test/weird")
        shadowOf(context.contentResolver).registerInputStream(weirdImgUri, ByteArrayInputStream(byteArrayOf(9, 8, 7, 6)))
        dao.addClipUri(5000L, false, weirdImgUri, ClipDescription("img", arrayOf("image/x-custom+weird")), context)
        dao.awaitPendingIoForTest()
        assertEquals(1, dao.count())
        val savedName = dao.getAt(0)?.filename
        assertNotNull(savedName)
        assertFalse("Saved filename must never end with .null: $savedName", savedName!!.endsWith(".null"))
        assertTrue("Saved filename must end with safe alphanumeric extension: $savedName", Regex("""\.[a-z0-9]{1,8}$""").containsMatchIn(savedName))
        assertFalse("Temp file must never be created in filesDir/temp_clip", File(context.filesDir, "temp_clip").exists())

        // Oversized stream (exceeds 1 MB configured limit) must be rejected during streaming copy
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putInt(Settings.PREF_CLIPBOARD_FILES_SIZE_LIMIT, 1) // 1 MB cap
        }
        val hugeUri = Uri.parse("content://com.example.test/huge.png")
        shadowOf(context.contentResolver).registerInputStream(hugeUri, repeatingByteStream(1_500_000L))
        dao.addClipUri(6000L, false, hugeUri, ClipDescription("huge", arrayOf("image/png")), context)
        dao.awaitPendingIoForTest()
        assertEquals("Oversized image stream exceeding byte cap must be rejected", 1, dao.count())
    }

    // 6. KeyboardAiPolishController refuses before touching InputConnection or bridge for sensitive & Always Incognito
    @Test
    fun `6 KeyboardAiPolishController refuses before InputConnection or bridge for password, PIN, OTP, no-learning, and Always Incognito`() {
        val cases = listOf(
            "password" to Pair(
                false,
                EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD },
            ),
            "pin" to Pair(
                false,
                EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD },
            ),
            "otp" to Pair(
                false,
                EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "Enter 2FA OTP code" },
            ),
            "cvv" to Pair(
                false,
                EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER; label = "CVV" },
            ),
            "no_learning" to Pair(
                false,
                EditorInfo().apply {
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                },
            ),
            "manual_always_incognito" to Pair(
                true,
                EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT },
            ),
        )

        cases.forEach { (name, pair) ->
            val (alwaysIncognito, editorInfo) = pair
            DeviceProtectedUtils.getSharedPreferences(context).edit {
                putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, alwaysIncognito)
            }
            loadNormalTextSettings(editorInfo)

            val host = RecordingEditorHost(editorInfo = editorInfo)
            val bridge = RecordingPolishBridge()
            val controller = KeyboardAiPolishController(host) { bridge }

            controller.onAiPolishInvoked()
            assertEquals("$name: onAiPolishInvoked must show STATUS", KeyboardAiPolishController.State.STATUS, controller.state)
            assertTrue("$name: ZERO InputConnection calls allowed on invoke", host.calls.isEmpty())
            assertEquals("$name: warmUp must not be called", 0, bridge.warmUpCount)
            assertEquals("$name: polishText must not be called", 0, bridge.polishCount)

            controller.onModeSelected(PolishMode.FIX)
            assertEquals("$name: onModeSelected must show STATUS", KeyboardAiPolishController.State.STATUS, controller.state)
            assertTrue("$name: ZERO InputConnection calls allowed on mode select", host.calls.isEmpty())
            assertEquals("$name: polishText must not be called on mode select", 0, bridge.polishCount)
        }
    }

    // 7. SettingsValues.mIncognitoModeEnabled becomes true for OTP/2FA/CVV/PIN editors
    @Test
    fun `7 SettingsValues mIncognitoModeEnabled is true for OTP, 2FA, PIN, and CVV editors and false for ordinary text`() {
        DeviceProtectedUtils.getSharedPreferences(context).edit {
            putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, false)
        }

        val ordinaryEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hintText = "Write a message"
        }
        loadNormalTextSettings(ordinaryEditor)
        assertFalse("Ordinary editor must not force incognito", Settings.getValues().mIncognitoModeEnabled)

        val sensitiveEditors = listOf(
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "Enter OTP" },
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "2FA verification code" },
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER; hintText = "Card CVV" },
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER; label = "4-digit PIN" },
        )
        sensitiveEditors.forEach { editor ->
            loadNormalTextSettings(editor)
            assertTrue(
                "Sensitive editor (hint=${editor.hintText}, label=${editor.label}) must force mIncognitoModeEnabled=true",
                Settings.getValues().mIncognitoModeEnabled,
            )
            assertTrue(
                "Sensitive editor must also disable dictionary learning (mNoLearning=true)",
                Settings.getValues().mInputAttributes.mNoLearning,
            )
        }
    }

    // 8. ephemeral_paste/ staging rejects non-image MIME, >12 MB streaming copy, uses UUID inside canonical dir, and sweeps
    @Test
    fun `8 ephemeral_paste staging enforces image allowlist, 12MB cap, canonical UUID path, and lifecycle plus failed commit sweeps`() {
        val ime = Robolectric.buildService(TestS1LatinIME::class.java).create().get()
        val manager = ClipboardHistoryManager(ime)
        manager.onCreate()
        val ephemeralDir = ClipboardHistoryManager.ephemeralPasteDir(context)

        // A) Reject non-image MIME
        val pdfUri = Uri.parse("content://com.example.shots/../../evil.pdf")
        shadowOf(context.contentResolver).registerInputStream(pdfUri, ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        assertNull(
            "Non-image MIME must be rejected by copyImageToEphemeralCache",
            manager.copyImageToEphemeralCache(pdfUri, "application/pdf"),
        )
        assertTrue(ephemeralDir.listFiles().orEmpty().isEmpty())

        // B) Reject >12 MB streaming copy
        val hugeUri = Uri.parse("content://com.example.shots/huge.png")
        shadowOf(context.contentResolver).registerInputStream(
            hugeUri,
            repeatingByteStream(ClipboardHistoryManager.MAX_EPHEMERAL_IMAGE_BYTES + 1024L),
        )
        assertNull(
            ">12 MB stream must be rejected by copyImageToEphemeralCache",
            manager.copyImageToEphemeralCache(hugeUri, "image/png"),
        )
        assertTrue("Overflow staging must clean up partial file", ephemeralDir.listFiles().orEmpty().isEmpty())

        // C) Valid image with traversal-like URI path writes strictly inside canonical cacheDir/ephemeral_paste/ with generated UUID name
        val traversalUri = Uri.parse("content://com.example.shots/..%2F..%2Fevil.sh")
        val samplePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        shadowOf(context.contentResolver).registerInputStream(traversalUri, ByteArrayInputStream(samplePng))
        val staged = manager.copyImageToEphemeralCache(traversalUri, "image/png")
        assertNotNull(staged)
        val stagedFile = staged!!.first
        assertEquals(ephemeralDir.canonicalFile, stagedFile.canonicalFile.parentFile)
        assertFalse("Generated filename must ignore untrusted DISPLAY_NAME/traversal", stagedFile.name.contains("evil"))
        assertFalse(stagedFile.name.contains(".."))
        assertTrue(
            "Staged filename must use generated UUID prefix",
            Regex("""^ephemeral_\d+_[0-9a-f-]{36}\.png$""").matches(stagedFile.name),
        )

        // D) onWindowHidden() sweeps ephemeral_paste/
        assertTrue(stagedFile.exists())
        manager.onWindowHidden()
        assertFalse("onWindowHidden() must sweep ephemeral_paste/ leftovers", stagedFile.exists())

        // E) Failed commitContent() deletes staged file immediately
        val imageEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        EditorInfoCompat.setContentMimeTypes(imageEditor, arrayOf("image/*"))
        ime.fakeEditorInfo = imageEditor
        val editText = EditText(context)
        ime.fakeInputConnection = object : BaseInputConnection(editText, true) {
            override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean = false
        }
        val shotUri = Uri.parse("content://com.example.shots/fail_commit.png")
        shadowOf(context.contentResolver).registerInputStream(shotUri, ByteArrayInputStream(samplePng))
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData(ClipDescription("shot", arrayOf("image/png")), ClipData.Item(shotUri)))
        ClipboardHistoryManager.resetSuggestionDismissedForTest()
        val parent = FrameLayout(themedContext)
        val chip = manager.getClipboardSuggestionView(imageEditor, parent)
        assertNotNull(chip)
        shadowOf(context.contentResolver).registerInputStream(shotUri, ByteArrayInputStream(samplePng))
        chip!!.findViewById<TextView>(R.id.clipboard_suggestion_text).performClick()
        manager.awaitEphemeralStagingForTest()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Failed commitContent() must delete staged ephemeral file immediately",
            ephemeralDir.listFiles().orEmpty().isEmpty(),
        )

        // F) onCreate() & onDestroy() sweep leftovers
        val leftover1 = File(ephemeralDir.apply { mkdirs() }, "leftover1.png").apply { writeBytes(byteArrayOf(1)) }
        manager.onDestroy()
        assertFalse("onDestroy() must sweep ephemeral_paste/", leftover1.exists())

        val leftover2 = File(ephemeralDir.apply { mkdirs() }, "leftover2.png").apply { writeBytes(byteArrayOf(2)) }
        manager.onCreate()
        assertFalse("onCreate() must sweep ephemeral_paste/", leftover2.exists())
        manager.onDestroy()
    }

    // 9. Manifest, IPC, and audited Log.* regression assertions
    @Test
    fun `9 manifest, provider paths, dynamic IPC receivers, Log debug gate, and audited Log leak sites stay hardened`() {
        val root = repoRoot()
        val androidNs = "http://schemas.android.com/apk/res/android"
        val docBuilder = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()

        // A) RhemaLatinIME enforces BIND_INPUT_METHOD & ClipboardContentProvider is exported=false + grantUriPermissions=true
        val kbManifest = docBuilder.parse(File(root, "keyboard/src/main/AndroidManifest.xml"))
        val services = (0 until kbManifest.getElementsByTagName("service").length)
            .map { kbManifest.getElementsByTagName("service").item(it) as Element }
        val imeService = services.single { it.getAttributeNS(androidNs, "name") == "com.yeshua.rhemacadence.keyboard.RhemaLatinIME" }
        assertEquals("android.permission.BIND_INPUT_METHOD", imeService.getAttributeNS(androidNs, "permission"))

        val providers = (0 until kbManifest.getElementsByTagName("provider").length)
            .map { kbManifest.getElementsByTagName("provider").item(it) as Element }
        val clipProvider = providers.single { it.getAttributeNS(androidNs, "name") == "helium314.keyboard.latin.database.ClipboardContentProvider" }
        assertEquals("false", clipProvider.getAttributeNS(androidNs, "exported"))
        assertEquals("true", clipProvider.getAttributeNS(androidNs, "grantUriPermissions"))

        // B) clipboard_provider_path.xml has ONLY clipboard/ and ephemeral_paste/ (no "." root)
        val pathsDoc = docBuilder.parse(File(root, "keyboard/src/main/res/xml/clipboard_provider_path.xml"))
        val rootChildren = (0 until pathsDoc.documentElement.childNodes.length)
            .map { pathsDoc.documentElement.childNodes.item(it) }
            .filterIsInstance<Element>()
        val declaredPaths = rootChildren.map { it.tagName to it.getAttribute("path") }
        assertEquals(
            listOf("files-path" to "clipboard/", "cache-path" to "ephemeral_paste/"),
            declaredPaths,
        )
        assertTrue("Provider paths must never expose '.' root", declaredPaths.none { it.second == "." || it.second == "./" })

        // C) LatinIME dynamic receivers: NEW_DICTIONARY_INTENT_ACTION uses RECEIVER_NOT_EXPORTED,
        //    mDictionaryDumpBroadcastReceiver is gated on BuildConfig.DEBUG, no cursor offset Log.i
        val latinImeSrc = File(root, "keyboard/src/main/java/helium314/keyboard/latin/LatinIME.java").readText()
        assertFalse("LatinIME.java must not use RECEIVER_EXPORTED", latinImeSrc.contains("RECEIVER_EXPORTED"))
        assertTrue(
            "NEW_DICTIONARY_INTENT_ACTION must register with RECEIVER_NOT_EXPORTED",
            latinImeSrc.contains("registerReceiver(this, mDictionaryPackInstallReceiver, newDictFilter, ContextCompat.RECEIVER_NOT_EXPORTED)"),
        )
        assertTrue(
            "mDictionaryDumpBroadcastReceiver must be gated on BuildConfig.DEBUG",
            Regex("""if\s*\(\s*BuildConfig\.DEBUG\s*\)\s*\{[^}]*mDictionaryDumpBroadcastReceiver""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(latinImeSrc),
        )
        assertFalse(
            "LatinIME.java must not log cursor offsets via Log.i",
            latinImeSrc.contains("Cursor position ="),
        )

        // D) Log.kt gates d() and v() on BuildConfig.DEBUG
        val logKtSrc = File(root, "keyboard/src/main/java/helium314/keyboard/latin/utils/Log.kt").readText()
        assertTrue(logKtSrc.contains("if (!BuildConfig.DEBUG) return"))

        // E) Audited release-active Log.* leak sites contain zero raw text/word/codepoint interpolations
        val richIcSrc = File(root, "keyboard/src/main/java/helium314/keyboard/latin/RichInputConnection.java").readText()
        assertFalse(richIcSrc.contains("did set \" + text"))

        val expandDictSrc = File(root, "keyboard/src/main/java/helium314/keyboard/latin/dictionary/ExpandableBinaryDictionary.java").readText()
        assertFalse(expandDictSrc.contains("word: \" + word"))
        assertFalse(expandDictSrc.contains("NgramContext: \" + ngramContext"))
        assertFalse(expandDictSrc.contains("entry: \" + word"))

        val ver4Src = File(root, "keyboard/src/main/java/helium314/keyboard/latin/makedict/Ver4DictEncoder.java").readText()
        assertFalse(ver4Src.contains("entry for \" + wordProperty.mWord"))
        assertFalse(ver4Src.contains("ngramContext + \" -> \" + word1.mWord"))

        val inputLogicSrc = File(root, "keyboard/src/main/java/helium314/keyboard/latin/inputlogic/InputLogic.java").readText()
        assertFalse(inputLogicSrc.contains("codepoint \"+event.getCodePoint()"))
        assertFalse(inputLogicSrc.contains("commitChosenWord() : [\" + chosenWord"))
        assertFalse(inputLogicSrc.contains("NgramContext = \" + ngramContext"))

        val spellSrc = File(root, "keyboard/src/main/java/helium314/keyboard/latin/spellcheck/AndroidWordLevelSpellCheckerSession.kt").readText()
        assertFalse(spellSrc.contains("[\$text] is a valid word"))
        assertFalse(spellSrc.contains("[\$text] is NOT a valid word"))
        assertFalse(spellSrc.contains("Suggestions =\$builder"))

        val suggestSrc = File(root, "keyboard/src/main/java/helium314/keyboard/latin/Suggest.kt").readText()
        assertFalse(suggestSrc.contains("reduced score of \${first.mWord}"))
        assertFalse(suggestSrc.contains("replaced batch word \$pseudoTypedWordInfo"))
    }

    private fun repeatingByteStream(totalLength: Long): InputStream = object : InputStream() {
        private var remaining = totalLength
        override fun read(): Int {
            if (remaining <= 0L) return -1
            remaining--
            return 0x41
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            b.fill(0x41, off, off + toRead)
            remaining -= toRead
            return toRead
        }
    }

    private class RecordingEditorHost(
        private val editorInfo: EditorInfo?,
    ) : KeyboardAiPolishController.EditorHost {
        val calls = mutableListOf<String>()
        override fun currentEditorInfo(): EditorInfo? = editorInfo
        override fun finishComposingText() { calls.add("finishComposingText") }
        override fun getSelectedText(): CharSequence? { calls.add("getSelectedText"); return "secret" }
        override fun getTextBeforeCursor(maxChars: Int): CharSequence? { calls.add("getTextBeforeCursor"); return "secret" }
        override fun getTextAfterCursor(maxChars: Int): CharSequence? { calls.add("getTextAfterCursor"); return "" }
        override fun replaceSelection(replacement: CharSequence): Boolean { calls.add("replaceSelection"); return true }
        override fun replaceSurrounding(beforeLength: Int, afterLength: Int, replacement: CharSequence): Boolean {
            calls.add("replaceSurrounding"); return true
        }
        override fun postToUiThread(action: Runnable) { action.run() }
    }

    private class RecordingPolishBridge : KeyboardAiPolishBridge {
        var warmUpCount = 0
        var polishCount = 0
        override fun isAvailable(): Boolean = true
        override fun unavailableMessage(): String = ""
        override fun warmUpIfAvailable() { warmUpCount++ }
        override fun polishText(
            text: String,
            mode: PolishMode,
            onStatus: (String) -> Unit,
            onResult: (PolishResult) -> Unit,
        ) {
            polishCount++
        }
        override fun cancel() {}
    }

    class TestS1LatinIME : LatinIME() {
        var fakeEditorInfo: EditorInfo? = null
        var fakeInputConnection: InputConnection? = null

        @Deprecated("Overrides deprecated LatinIME helper")
        override fun enableHardwareAcceleration(): Boolean = false
        override fun isInputViewShown(): Boolean = true
        override fun hasSuggestionStripView(): Boolean = true
        override fun setNeutralSuggestionStrip() {}
        override fun getCurrentInputEditorInfo(): EditorInfo? = fakeEditorInfo ?: super.getCurrentInputEditorInfo()
        override fun getCurrentInputConnection(): InputConnection? = fakeInputConnection ?: super.getCurrentInputConnection()
    }
}
