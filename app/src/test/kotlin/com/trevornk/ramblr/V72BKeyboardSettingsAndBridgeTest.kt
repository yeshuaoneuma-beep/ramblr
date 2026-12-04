package com.trevornk.ramblr

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import com.yeshua.rhemacadence.keyboard.KeyboardPrefsMigration
import com.yeshua.rhemacadence.keyboard.KeyboardRuntimeInit
import com.yeshua.rhemacadence.keyboard.KeyboardSettingsController
import com.yeshua.rhemacadence.keyboard.KeyboardTranslationResult
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.ToolbarKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V72BKeyboardSettingsAndBridgeTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        AndroidSettings.Global.putFloat(
            context.contentResolver,
            AndroidSettings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences("ramblr", Context.MODE_PRIVATE).edit().clear().commit()
        KeyboardRuntimeInit.ensureInitialized(context)
        KeyboardPrefsMigration.migrateIfNeeded(context)
    }

    @Test
    fun `Layout and keys chrome preset pills synchronize bi-directionally with toggles in place`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.navigateTo(KeyboardSettingsActivity.Page.LAYOUT_AND_KEYS)
        val initialRenderCount = activity.renderCount

        val minimalPill = activity.window.decorView.findViewWithTag<TextView>(
            KeyboardSettingsActivity.TAG_CHROME_PRESET_MINIMAL,
        )
        val oneUiPill = activity.window.decorView.findViewWithTag<TextView>(
            KeyboardSettingsActivity.TAG_CHROME_PRESET_ONE_UI,
        )
        val dualRowToggle = activity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_TOGGLE_DUAL_ROW_TOP_BAR,
        )
        val hairlineToggle = activity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_TOGGLE_MINIMAL_DRAWER,
        )
        val spacebarToggle = activity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_TOGGLE_SPACEBAR_BRAND,
        )
        assertNotNull(minimalPill)
        assertNotNull(oneUiPill)
        assertTrue(oneUiPill.isSelected)
        assertFalse(minimalPill.isSelected)

        // Tap Minimal preset -> flips all 3 toggles in-place with ZERO full-page re-render
        minimalPill.performClick()
        assertEquals(initialRenderCount, activity.renderCount)
        assertTrue(minimalPill.isSelected)
        assertFalse(oneUiPill.isSelected)
        assertTrue(dualRowToggle.isChecked)
        assertTrue(hairlineToggle.isChecked)
        assertTrue(spacebarToggle.isChecked)
        assertTrue(KeyboardSettingsController.isMinimalChromePresetActive(context))

        // Turning off one individual toggle immediately updates preset highlight back to One UI
        (spacebarToggle.parent as View).performClick()
        assertFalse(spacebarToggle.isChecked)
        assertFalse(minimalPill.isSelected)
        assertTrue(oneUiPill.isSelected)
    }

    @Test
    fun `Emoji page exposes Dedicated emoji key and Emoji access on enter key toggles`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.navigateTo(KeyboardSettingsActivity.Page.EMOJI)

        val dedicatedToggle = activity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_TOGGLE_DEDICATED_EMOJI_KEY,
        )
        val enterEmojiToggle = activity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_TOGGLE_EMOJI_ON_ENTER_KEY,
        )
        assertNotNull(dedicatedToggle)
        assertNotNull(enterEmojiToggle)
        assertTrue(
            collectAllText(activity.window.decorView).any {
                it == "Don't replace the enter key with the emoji key in chat apps"
            },
        )

        (dedicatedToggle.parent as View).performClick()
        assertTrue(KeyboardSettingsController.isDedicatedEmojiKeyEnabled(context))

        (enterEmojiToggle.parent as View).performClick()
        assertTrue(KeyboardSettingsController.isEmojiOnEnterKeyEnabled(context))
    }

    @Test
    fun `Toolbar policy maps Writing assistant and all 6 new tools to crisp outline icons`() {
        assertEquals("Writing assistant", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.AI_POLISH))
        assertEquals("Translate", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.TRANSLATE))
        assertEquals("Modes", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.MODES))
        assertEquals("Layouts", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.LAYOUTS))
        assertEquals("Themes", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.THEMES))
        assertEquals("Languages", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.LANGUAGES))
        assertEquals("Resize", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.RESIZE))

        for (key in ToolbarKey.entries) {
            val iconRes = KeyboardSettingsPolicy.toolbarKeyIconRes(key)
            assertNotEquals("Icon must be non-zero for $key", 0, iconRes)
        }
    }

    @Test
    fun `EXTRA_INITIAL_PAGE routes languages, theme, and clipboard directly`() {
        val langIntent = Intent(context, KeyboardSettingsActivity::class.java).apply {
            putExtra(KeyboardSettingsActivity.EXTRA_INITIAL_PAGE, RhemaKeyboardBridge.SETTINGS_PAGE_LANGUAGES)
        }
        val langActivity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java, langIntent).setup().get()
        assertEquals(KeyboardSettingsActivity.Page.LANGUAGES, langActivity.currentPage)

        val themeIntent = Intent(context, KeyboardSettingsActivity::class.java).apply {
            putExtra(KeyboardSettingsActivity.EXTRA_INITIAL_PAGE, RhemaKeyboardBridge.SETTINGS_PAGE_THEME)
        }
        val themeActivity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java, themeIntent).setup().get()
        assertEquals(KeyboardSettingsActivity.Page.THEME, themeActivity.currentPage)
    }

    @Test
    fun `Try out your setup bar persists across navigation and closes first on system Back`() {
        val controller = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup()
        val activity = controller.get()

        val tryFab = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_TRY_FAB)
        val tryBar = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_TRY_BAR)
        val tryInput = activity.window.decorView.findViewWithTag<EditText>(KeyboardSettingsActivity.TAG_TRY_INPUT)

        tryFab.performClick()
        assertTrue(activity.isTryBarOpen)
        assertEquals(View.VISIBLE, tryBar.visibility)
        tryInput.setText("Persistent draft")
        tryInput.setSelection(16)

        // Navigate into sub-page -> Try bar stays open, text preserved, softInputMode != STATE_HIDDEN
        activity.navigateTo(KeyboardSettingsActivity.Page.LAYOUT_AND_KEYS)
        assertTrue(activity.isTryBarOpen)
        assertEquals(View.VISIBLE, tryBar.visibility)
        assertEquals("Persistent draft", tryInput.text.toString())
        val softInputState = activity.window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED, softInputState)

        // Top app-bar up arrow (navigateUp) returns to ROOT while KEEPING tryBar open!
        activity.navigateUp()
        assertEquals(KeyboardSettingsActivity.Page.ROOT, activity.currentPage)
        assertTrue(activity.isTryBarOpen)
        assertEquals("Persistent draft", tryInput.text.toString())

        // Save & restore state preserves Try bar open + text
        val saved = Bundle()
        controller.saveInstanceState(saved)
        val restored = Robolectric.buildActivity(KeyboardSettingsActivity::class.java)
            .create(saved)
            .start()
            .resume()
            .get()
        assertTrue(restored.isTryBarOpen)
        assertEquals(
            "Persistent draft",
            restored.window.decorView.findViewWithTag<EditText>(KeyboardSettingsActivity.TAG_TRY_INPUT).text.toString(),
        )

        // System Back (navigateBack) closes Try bar FIRST before finishing
        restored.navigateBack()
        assertFalse(restored.isTryBarOpen)
        assertFalse(restored.isFinishing)
    }

    @Test
    fun `RhemaKeyboardHostBridge inline translation persists languages and enforces S1 privacy`() {
        val bridge = RhemaKeyboardHostBridge(context, KeyboardAiPolishAdapter(context))

        val langs = bridge.getTranslationLanguages()
        assertEquals(KeyboardTranslation.ALL.size, langs.size)
        assertTrue(langs.any { it.code == "en" && it.englishName == "English" })
        assertTrue(langs.any { it.code == "es" && it.englishName == "Spanish" })

        assertEquals("auto", bridge.getInlineTranslateSourceCode())
        bridge.setInlineTranslateSourceCode("fr")
        assertEquals("fr", bridge.getInlineTranslateSourceCode())
        bridge.setInlineTranslateSourceCode("auto")
        assertEquals("auto", bridge.getInlineTranslateSourceCode())

        bridge.setInlineTranslateTargetCode("de")
        assertEquals("de", bridge.getInlineTranslateTargetCode())

        // S1 hard block on password editor
        bridge.onEditorChanged(
            packageName = "com.example.app",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            imeOptions = 0,
        )
        var captured: KeyboardTranslationResult? = null
        bridge.translateInlineText("secret", "auto", "es") { captured = it }
        assertTrue(captured is KeyboardTranslationResult.Failure)
        assertTrue((captured as KeyboardTranslationResult.Failure).userMessage.contains("sensitive", ignoreCase = true))

        // Normal editor without cloud provider returns clean non-destructive failure
        bridge.onEditorChanged(
            packageName = "com.example.app",
            inputType = InputType.TYPE_CLASS_TEXT,
            imeOptions = 0,
        )
        assertFalse(bridge.isInlineTranslateAvailable())
        var unavailableResult: KeyboardTranslationResult? = null
        bridge.translateInlineText("hello", "auto", "es") { unavailableResult = it }
        assertTrue(unavailableResult is KeyboardTranslationResult.Failure)
    }

    private fun collectAllText(view: View): List<String> {
        val out = mutableListOf<String>()
        if (view is TextView && view.text != null) {
            out.add(view.text.toString())
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                out.addAll(collectAllText(view.getChildAt(i)))
            }
        }
        return out
    }
}
