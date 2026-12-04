package com.trevornk.ramblr

import android.Manifest
import android.app.Application
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.work.Configuration
import androidx.work.WorkManager
import com.yeshua.rhemacadence.keyboard.AutoCorrectConfidenceTier
import com.yeshua.rhemacadence.keyboard.CustomThemeColors
import com.yeshua.rhemacadence.keyboard.EmojiSizeTier
import com.yeshua.rhemacadence.keyboard.HighContrastPalette
import com.yeshua.rhemacadence.keyboard.KeyVibrationLevel
import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.KeyboardSettingsController
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import com.yeshua.rhemacadence.keyboard.OneUiKeyCapStyle
import com.yeshua.rhemacadence.keyboard.OneUiThemeMode
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME
import com.yeshua.rhemacadence.keyboard.ScreenshotAccessState
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.ToolbarKey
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
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardSettingsPolicyTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        DeviceProtectedUtils.getSharedPreferences(app).edit().clear().commit()
        AndroidSettings.Global.putFloat(
            app.contentResolver,
            AndroidSettings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        ClipboardDao.getInstance(app)?.let { dao ->
            dao.clear()
            dao.awaitPendingIoForTest()
        }
        RhemaLatinIME.clearPendingResizeMode()
        RhemaLatinIME.clearSizePreviewLift(notifyListener = false)
        RhemaLatinIME.setSizePreviewLiftListener(null)
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardHostBridge(app, KeyboardAiPolishAdapter(app)))
    }

    @After
    fun tearDown() {
        BaseSettingsActivity.cancelPendingForegroundClear()
        WhisperAccessibilityService.setMainActivityForeground(false)
        DeviceProtectedUtils.getSharedPreferences(app).edit().clear().commit()
        ClipboardDao.getInstance(app)?.let { dao ->
            dao.clear()
            dao.awaitPendingIoForTest()
        }
        RhemaLatinIME.clearPendingResizeMode()
        RhemaLatinIME.clearSizePreviewLift(notifyListener = false)
        RhemaLatinIME.setSizePreviewLiftListener(null)
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardHostBridge(app, KeyboardAiPolishAdapter(app)))
    }

    private fun repoRoot(): File = generateSequence(
        File(requireNotNull(System.getProperty("user.dir"))),
    ) { it.parentFile }
        .first { File(it, "app/src/main/AndroidManifest.xml").isFile }

    private fun View.allViews(): Sequence<View> = sequence {
        yield(this@allViews)
        if (this@allViews is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).allViews())
        }
    }

    private fun View.findClickableRow(title: String): View = allViews().first { v ->
        v.isClickable && v.findViewWithTag<TextView>("title")?.text?.toString() == title
    }

    private fun View.findClickableWithText(label: String): View = allViews().first { v ->
        v.isClickable && v is TextView && v.text?.toString() == label
    }

    @Test
    fun `high contrast mutual exclusion disables theme selection and preserves underlying theme`() {
        assertFalse(KeyboardSettingsPolicy.isThemeSelectionEnabled(highContrastEnabled = true))
        assertTrue(KeyboardSettingsPolicy.isThemeSelectionEnabled(highContrastEnabled = false))
        assertEquals(
            "Turn off High contrast keyboard to select a theme.",
            KeyboardSettingsPolicy.themeRowSubtitle(true, OneUiThemeMode.LIGHT),
        )
        assertEquals(
            "Titanium Light",
            KeyboardSettingsPolicy.themeRowSubtitle(false, OneUiThemeMode.LIGHT),
        )

        val controller = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup()
        val activity = controller.get()
        KeyboardSettingsController.setThemeMode(app, OneUiThemeMode.LIGHT)
        controller.pause().resume()

        // Navigate into Themes -> High Contrast filter
        activity.window.decorView.findClickableRow("Themes").performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME, activity.currentPage)
        activity.window.decorView.findViewWithTag<View>(
            KeyboardSettingsActivity.TAG_THEME_FILTER_PREFIX + KeyboardSettingsPolicy.ThemeGalleryFilter.HIGH_CONTRAST.key,
        ).performClick()

        val hcSwitch = activity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_HIGH_CONTRAST_SWITCH,
        )
        assertNotNull(hcSwitch)
        assertFalse(hcSwitch.isChecked)

        // Turning ON High contrast preserves underlying OneUiThemeMode.LIGHT
        (hcSwitch.parent as View).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(KeyboardSettingsController.isHighContrastEnabled(app))
        assertEquals(OneUiThemeMode.LIGHT, KeyboardSettingsController.getThemeMode(app))

        // Turning OFF High contrast restores Titanium Light intact
        (hcSwitch.parent as View).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(KeyboardSettingsController.isHighContrastEnabled(app))
        assertEquals(OneUiThemeMode.LIGHT, KeyboardSettingsController.getThemeMode(app))
    }

    @Test
    fun `auto replace toggles independently of predictive text without altering PREF_MORE_AUTO_CORRECTION`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.window.decorView.findClickableRow("Typing").performClick()
        assertEquals(KeyboardSettingsActivity.Page.TYPING, activity.currentPage)
        val root = activity.window.decorView
        val predictiveSwitch = root.findViewWithTag<OneUiComponents.CobaltRingToggleView>(KeyboardSettingsActivity.TAG_PREDICTIVE_TEXT_SWITCH)
        val autoReplaceSwitch = root.findViewWithTag<OneUiComponents.CobaltRingToggleView>(KeyboardSettingsActivity.TAG_AUTO_REPLACE_SWITCH)

        assertTrue(Defaults.PREF_MORE_AUTO_CORRECTION)
        assertTrue(KeyboardSettingsController.isShowSuggestionsEnabled(app))
        assertTrue(KeyboardSettingsController.isAutoCorrectEnabled(app))

        (predictiveSwitch.parent as View).performClick()
        assertFalse(KeyboardSettingsController.isShowSuggestionsEnabled(app))
        assertTrue(KeyboardSettingsController.isAutoCorrectEnabled(app))
        assertTrue(Defaults.PREF_MORE_AUTO_CORRECTION)
        assertTrue(
            DeviceProtectedUtils.getSharedPreferences(app)
                .getBoolean(Settings.PREF_MORE_AUTO_CORRECTION, false),
        )

        (autoReplaceSwitch.parent as View).performClick()
        assertFalse(KeyboardSettingsController.isAutoCorrectEnabled(app))
        assertFalse(KeyboardSettingsController.isShowSuggestionsEnabled(app))

        (autoReplaceSwitch.parent as View).performClick()
        assertTrue(KeyboardSettingsController.isAutoCorrectEnabled(app))
        assertFalse(KeyboardSettingsController.isShowSuggestionsEnabled(app))
        assertTrue(Defaults.PREF_MORE_AUTO_CORRECTION)
        assertTrue(
            DeviceProtectedUtils.getSharedPreferences(app)
                .getBoolean(Settings.PREF_MORE_AUTO_CORRECTION, false),
        )
    }

    @Test
    fun `more typing options exposes K24A confidence tiers and backspace reverts autocorrect`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.window.decorView.findClickableRow("Typing").performClick()
        activity.window.decorView.findClickableRow("More typing options").performClick()
        assertEquals(KeyboardSettingsActivity.Page.MORE_TYPING_OPTIONS, activity.currentPage)

        val root = activity.window.decorView
        root.findClickableRow("Aggressive").performClick()
        assertEquals(
            AutoCorrectConfidenceTier.AGGRESSIVE,
            KeyboardSettingsController.getAutoCorrectConfidenceTier(app),
        )

        root.findClickableRow("Modest").performClick()
        assertEquals(
            AutoCorrectConfidenceTier.MODEST,
            KeyboardSettingsController.getAutoCorrectConfidenceTier(app),
        )

        val backspaceSwitch = root.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_BACKSPACE_REVERTS_SWITCH,
        )
        assertNotNull(backspaceSwitch)
        val before = KeyboardSettingsController.isBackspaceRevertsAutocorrectEnabled(app)
        (backspaceSwitch.parent as View).performClick()
        assertEquals(!before, KeyboardSettingsController.isBackspaceRevertsAutocorrectEnabled(app))
    }

    @Test
    fun `elevated engine status row renders toCompactSummary, maxLines 2, non-interactive pill badge, and opens diagnostics dialog`() {
        assertEquals(
            KeyboardSettingsPolicy.EngineHealthState.UNINITIALIZED,
            KeyboardSettingsPolicy.engineHealthState(KeyboardEngineStatus.UNINITIALIZED),
        )
        assertEquals("Not initialized • Tap keyboard to start", KeyboardEngineStatus.UNINITIALIZED.toCompactSummary())
        assertEquals("Idle", KeyboardEngineStatus.UNINITIALIZED.toStatusBadgeLabel())

        val ready = KeyboardEngineStatus(
            jniLoaded = true,
            jniError = null,
            activeLocaleTag = "en-GB",
            activeSubtypeLabel = "English (UK)",
            mainDictStatus = MainDictStatus.LOADED,
            mainDictError = null,
            subDictError = null,
            suggestionsEnabledByUser = true,
            autoCorrectEnabledByUser = true,
            suggestionsActiveForField = true,
            autoCorrectActiveForField = true,
            updatedAtMs = 4242L,
        )
        assertEquals(
            KeyboardSettingsPolicy.EngineHealthState.READY,
            KeyboardSettingsPolicy.engineHealthState(ready),
        )
        assertEquals("Ready • en-GB • Dictionary & suggestions active", ready.toCompactSummary())
        assertEquals("Ready", ready.toStatusBadgeLabel())
        assertEquals(
            KeyboardSettingsPolicy.EngineHealthState.WARNING,
            KeyboardSettingsPolicy.engineHealthState(ready.copy(mainDictStatus = MainDictStatus.LOADING)),
        )
        assertEquals("Loading", ready.copy(mainDictStatus = MainDictStatus.LOADING).toStatusBadgeLabel())
        assertEquals("Attention", ready.copy(mainDictStatus = MainDictStatus.ERROR).toStatusBadgeLabel())

        RhemaKeyboardBridgeRegistry.get().onEngineStatusUpdated(ready)

        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        val decor = activity.window.decorView
        val footer = decor.findViewWithTag<TextView>(
            KeyboardSettingsActivity.TAG_ENGINE_STATUS_FOOTER,
        )
        assertNotNull(footer)
        assertEquals(ready.toCompactSummary(), footer.text.toString())
        assertEquals(2, footer.maxLines)
        assertTrue(decor.allViews().filterIsInstance<TextView>().any { it.text.toString() == "Keyboard engine" })

        val badge = decor.findViewWithTag<View>("engine_status_indicator")
        assertNotNull(badge)
        assertTrue("Engine status badge must be a non-interactive pill TextView", badge is TextView)
        assertEquals("Ready", (badge as TextView).text.toString())
        assertFalse(badge.isClickable)
        assertFalse(badge.isFocusable)

        footer.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        assertTrue(dialog.isShowing)
        val dialogText = dialog.window?.decorView?.allViews()
            ?.filterIsInstance<TextView>()
            ?.joinToString("\n") { it.text.toString() }
            .orEmpty()
        assertTrue(dialogText.contains("English (UK) (en-GB)"))
    }

    @Test
    fun `size and transparency renders 3-way style selector, TEST strip, Show keyboard pill, zero locking Activate toggle, and zero SeekBars`() {
        val controller = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup()
        val activity = controller.get()
        activity.window.decorView.findClickableRow("Layout & keys").performClick()
        activity.window.decorView.findClickableRow("Size and transparency").performClick()
        assertEquals(KeyboardSettingsActivity.Page.SIZE_AND_TRANSPARENCY, activity.currentPage)

        val rendersBeforeActions = activity.renderCount
        val decor = activity.window.decorView

        // Minimal screen: zero SeekBars on settings page (Transparency slider lives on keyboard overlay)
        val seekBars = decor.allViews().filterIsInstance<SeekBar>().toList()
        assertTrue("Size and transparency settings page must have zero SeekBars", seekBars.isEmpty())

        // Zero locking Activate toggle on Size & Transparency screen
        assertTrue(
            "Locking Activate toggle must be removed",
            decor.allViews().filterIsInstance<TextView>().none { it.text.toString() == "Activate" },
        )
        assertFalse("Forced preview lift must never activate", RhemaLatinIME.isSizePreviewLiftActive())

        // In-place 3-way Transparency style pill selector (Frosted | Outlined | Minimal)
        val selector = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SIZE_TRANSPARENCY_STYLE_SELECTOR)
        assertNotNull(selector)
        val frostedPill = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SIZE_STYLE_FROSTED)
        val outlinedPill = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SIZE_STYLE_OUTLINED)
        val minimalPill = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SIZE_STYLE_MINIMAL)
        assertNotNull(frostedPill)
        assertNotNull(outlinedPill)
        assertNotNull(minimalPill)
        assertTrue(frostedPill.isSelected)

        outlinedPill.performClick()
        assertEquals("Style pill selection must update in-place without calling renderPage()", rendersBeforeActions, activity.renderCount)
        assertEquals(KeyboardTransparencyStyle.OUTLINED, KeyboardSettingsController.getTransparencyStyle(app))
        assertTrue(outlinedPill.isSelected)
        assertFalse(frostedPill.isSelected)

        minimalPill.performClick()
        assertEquals(rendersBeforeActions, activity.renderCount)
        assertEquals(KeyboardTransparencyStyle.MINIMAL, KeyboardSettingsController.getTransparencyStyle(app))
        assertTrue(minimalPill.isSelected)

        frostedPill.performClick()
        assertEquals(rendersBeforeActions, activity.renderCount)
        assertEquals(KeyboardTransparencyStyle.FROSTED, KeyboardSettingsController.getTransparencyStyle(app))
        assertTrue(frostedPill.isSelected)

        // Bug 1E: External PREF_TRANSPARENCY_STYLE change (e.g., from inline keyboard overlay)
        // syncs the 3-pill selector live without calling renderPage().
        val rendersBeforeExternalChange = activity.renderCount
        DeviceProtectedUtils.getSharedPreferences(app).edit()
            .putString(Settings.PREF_TRANSPARENCY_STYLE, KeyboardTransparencyStyle.OUTLINED.key)
            .commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            "External transparency style change must sync in-place without calling renderPage()",
            rendersBeforeExternalChange,
            activity.renderCount,
        )
        assertTrue("Outlined pill must sync live on external pref write", outlinedPill.isSelected)
        assertFalse(frostedPill.isSelected)

        DeviceProtectedUtils.getSharedPreferences(app).edit()
            .putString(Settings.PREF_TRANSPARENCY_STYLE, KeyboardTransparencyStyle.MINIMAL.key)
            .commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(rendersBeforeExternalChange, activity.renderCount)
        assertTrue("Minimal pill must sync live on external pref write", minimalPill.isSelected)
        assertFalse(outlinedPill.isSelected)

        // Reset back to Frosted for rest of test
        DeviceProtectedUtils.getSharedPreferences(app).edit()
            .putString(Settings.PREF_TRANSPARENCY_STYLE, KeyboardTransparencyStyle.FROSTED.key)
            .commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(frostedPill.isSelected)

        // TEST strip and Show keyboard bottom pill are mounted
        val testStrip = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SIZE_TEST_STRIP)
        assertNotNull(testStrip)
        assertTrue(testStrip.allViews().filterIsInstance<TextView>().any { it.text.toString() == "TEST" })

        val showKeyboardBtn = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SHOW_RESIZE_KEYBOARD_BTN)
        assertNotNull(showKeyboardBtn)
        showKeyboardBtn.performClick()
        assertTrue("Show keyboard must queue live resize overlay mode", RhemaLatinIME.isPendingResizeMode())
        RhemaLatinIME.clearPendingResizeMode()

        activity.navigateBack()
        assertEquals(KeyboardSettingsActivity.Page.LAYOUT_AND_KEYS, activity.currentPage)
        activity.navigateBack()
        assertEquals(KeyboardSettingsActivity.Page.ROOT, activity.currentPage)
    }

    @Test
    fun `high contrast tile tap, emoji size, and font size reset update in place with global Try FAB`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()

        // High contrast in Themes gallery: Try FAB mounted & tapping an HC card updates in-place
        activity.window.decorView.findClickableRow("Themes").performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME, activity.currentPage)
        assertNotNull(activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_TRY_FAB))
        val hcRendersBefore = activity.renderCount
        val whiteOnBlueTile = activity.window.decorView.findViewWithTag<View>(
            "hc_tile_${HighContrastPalette.WHITE_ON_BLUE.key}",
        )
        assertNotNull(whiteOnBlueTile)
        whiteOnBlueTile.performClick()
        assertEquals("High Contrast tile selection must update in-place", hcRendersBefore, activity.renderCount)
        assertEquals(HighContrastPalette.WHITE_ON_BLUE, KeyboardSettingsController.getHighContrastPalette(app))
        assertTrue(KeyboardSettingsController.isHighContrastEnabled(app))

        activity.navigateBack()
        KeyboardSettingsController.setHighContrastEnabled(app, false)

        // Emoji page: 4-pill Emoji size updates in-place without calling renderPage(), and inline Reset resets Emoji size.
        KeyboardSettingsController.setEmojiSizeTier(app, EmojiSizeTier.DEFAULT)
        val emojiRootRow = activity.window.decorView.findClickableRow("Emoji")
        assertTrue(
            "Emoji root subtitle must display active Emoji size",
            emojiRootRow.findViewWithTag<TextView>("subtitle").text.toString().contains("Size: Default"),
        )
        emojiRootRow.performClick()
        assertEquals(KeyboardSettingsActivity.Page.EMOJI, activity.currentPage)
        assertNotNull(activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_EMOJI_SIZE_SELECTOR))
        val emojiRendersBefore = activity.renderCount

        val smallPill = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_EMOJI_SIZE_SMALL)
        val defaultPill = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_EMOJI_SIZE_DEFAULT)
        val largePill = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_EMOJI_SIZE_LARGE)
        val xlPill = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_EMOJI_SIZE_XL)
        assertNotNull(smallPill)
        assertNotNull(defaultPill)
        assertNotNull(largePill)
        assertNotNull(xlPill)
        assertTrue(defaultPill.isSelected)

        xlPill.performClick()
        assertEquals("Emoji size pill selection must update in-place", emojiRendersBefore, activity.renderCount)
        assertEquals(EmojiSizeTier.XL, KeyboardSettingsController.getEmojiSizeTier(app))
        assertTrue(xlPill.isSelected)
        assertFalse(defaultPill.isSelected)

        smallPill.performClick()
        assertEquals(emojiRendersBefore, activity.renderCount)
        assertEquals(EmojiSizeTier.SMALL, KeyboardSettingsController.getEmojiSizeTier(app))
        assertTrue(smallPill.isSelected)

        largePill.performClick()
        assertEquals(emojiRendersBefore, activity.renderCount)
        assertEquals(EmojiSizeTier.LARGE, KeyboardSettingsController.getEmojiSizeTier(app))
        assertTrue(largePill.isSelected)

        activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_EMOJI_SIZE_RESET_BTN).performClick()
        assertEquals("Emoji size Reset must update in-place", emojiRendersBefore, activity.renderCount)
        assertEquals(EmojiSizeTier.DEFAULT, KeyboardSettingsController.getEmojiSizeTier(app))
        assertTrue(defaultPill.isSelected)
        assertFalse(largePill.isSelected)

        xlPill.performClick()
        activity.navigateBack()
        assertEquals(KeyboardSettingsActivity.Page.ROOT, activity.currentPage)
        assertTrue(
            activity.window.decorView.findClickableRow("Emoji")
                .findViewWithTag<TextView>("subtitle").text.toString().contains("Size: XL"),
        )

        // Font size page under Layout & keys: inline Reset updates in-place
        KeyboardSettingsController.setFontSizeScale(app, 1.25f)
        activity.window.decorView.findClickableRow("Layout & keys").performClick()
        activity.window.decorView.findClickableRow("Font size").performClick()
        assertEquals(KeyboardSettingsActivity.Page.FONT_SIZE, activity.currentPage)
        val fontRendersBefore = activity.renderCount
        activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_FONT_SIZE_RESET_BTN).performClick()
        assertEquals("Font size Reset must update in-place", fontRendersBefore, activity.renderCount)
        assertEquals(1.0f, KeyboardSettingsController.getFontSizeScale(app), 0.001f)
    }

    @Test
    fun `root scrollY is saved before entering subpage, restored on back, and persisted in savedInstanceState`() {
        val controller = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup()
        val activity = controller.get()
        val scrollView = activity.window.decorView.allViews().filterIsInstance<android.widget.ScrollView>().first()

        scrollView.scrollTo(0, 640)
        assertEquals(640, scrollView.scrollY)

        activity.window.decorView.findClickableRow("Layout & keys").performClick()
        assertEquals(KeyboardSettingsActivity.Page.LAYOUT_AND_KEYS, activity.currentPage)
        assertEquals(640, activity.rootScrollY)

        activity.navigateBack()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
        assertEquals(KeyboardSettingsActivity.Page.ROOT, activity.currentPage)
        val restoredScrollView = activity.window.decorView.allViews()
            .filterIsInstance<android.widget.ScrollView>().first()
        assertEquals(640, restoredScrollView.scrollY)

        val outState = Bundle()
        controller.saveInstanceState(outState)
        val recreated = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup(outState).get()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
        assertEquals(640, recreated.rootScrollY)
        val recreatedScrollView = recreated.window.decorView.allViews()
            .filterIsInstance<android.widget.ScrollView>().first()
        assertEquals(640, recreatedScrollView.scrollY)
    }

    @Test
    fun `theme studio auto-activates CUSTOM on edits, smart-seeds preset, and auto-balances WCAG contrast`() {
        // Verify flagship theme names
        assertEquals("Cadence Obsidian", KeyboardSettingsPolicy.themeModeLabel(OneUiThemeMode.DARK))
        assertEquals("Stealth AMOLED", KeyboardSettingsPolicy.themeModeLabel(OneUiThemeMode.SOLID_DARK))
        assertEquals("Titanium Light", KeyboardSettingsPolicy.themeModeLabel(OneUiThemeMode.LIGHT))
        assertEquals("Pure Light", KeyboardSettingsPolicy.themeModeLabel(OneUiThemeMode.SOLID_LIGHT))
        assertEquals("Match system", KeyboardSettingsPolicy.themeModeLabel(OneUiThemeMode.SYSTEM))
        assertEquals("Custom Studio", KeyboardSettingsPolicy.themeModeLabel(OneUiThemeMode.CUSTOM))

        // Verify smart-seeding from stock Light preset preserves Light palette slots
        val seeded = KeyboardSettingsPolicy.seedCustomColorsFromPreset(
            activeMode = OneUiThemeMode.LIGHT,
            isSystemNight = false,
            currentCustom = CustomThemeColors.DEFAULT,
        )
        assertTrue(ColorUtils.calculateLuminance(seeded.surface) > 0.5)
        assertTrue(ColorUtils.calculateLuminance(seeded.keyFill) > 0.8)

        // Verify Auto-balance contrast guarantees >= 7.0:1 on dark & light keys and >= 4.5:1 on midtones & functional
        val poorDark = CustomThemeColors.DEFAULT.copy(
            surface = 0xFF0E1117.toInt(),
            keyFill = 0xFF1D222B.toInt(),
            label = 0xFF282E3A.toInt(),
            functionalKey = 0xFF151922.toInt(),
        )
        val balancedDark = KeyboardSettingsPolicy.autoBalanceContrast(poorDark)
        assertTrue(ColorUtils.calculateContrast(balancedDark.label, balancedDark.keyFill) >= 7.0)
        assertTrue(ColorUtils.calculateContrast(balancedDark.label, balancedDark.functionalKey) >= 4.5)

        val poorLight = CustomThemeColors.DEFAULT.copy(
            surface = 0xFFF2F4F8.toInt(),
            keyFill = 0xFFFFFFFF.toInt(),
            label = 0xFFE5E7EB.toInt(),
            functionalKey = 0xFFDCE1EA.toInt(),
        )
        val balancedLight = KeyboardSettingsPolicy.autoBalanceContrast(poorLight)
        assertTrue(ColorUtils.calculateContrast(balancedLight.label, balancedLight.keyFill) >= 7.0)
        assertTrue(ColorUtils.calculateContrast(balancedLight.label, balancedLight.functionalKey) >= 4.5)

        // End-to-end Theme Studio page: navigate Themes -> Create -> Page.THEME_STUDIO
        KeyboardSettingsController.setThemeMode(app, OneUiThemeMode.SOLID_DARK)
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.window.decorView.findClickableRow("Themes").performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME, activity.currentPage)
        activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_CREATE_BTN).performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME_STUDIO, activity.currentPage)
        assertNotNull(activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_TRY_FAB))

        // Auto-balance contrast renders CobaltRingToggleView, toggles ON/OFF, and auto-activates CUSTOM when turned ON
        val autoBalanceRow = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_AUTO_BALANCE_CONTRAST)
        val autoBalanceToggle = activity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_AUTO_BALANCE_CONTRAST_TOGGLE,
        )
        assertNotNull(autoBalanceRow)
        assertNotNull(autoBalanceToggle)
        assertFalse(autoBalanceToggle.isChecked)
        assertFalse(KeyboardSettingsController.isAutoBalanceContrastEnabled(app))

        autoBalanceRow.performClick()
        assertTrue(autoBalanceToggle.isChecked)
        assertEquals(
            "CobaltRingToggleView must immediately update rendered coreProgress to 1.0f after tap",
            1.0f,
            autoBalanceToggle.renderedCoreProgress,
            0.001f,
        )
        assertTrue(KeyboardSettingsController.isAutoBalanceContrastEnabled(app))
        assertEquals(OneUiThemeMode.CUSTOM, KeyboardSettingsController.getThemeMode(app))

        // Switching tabs & re-rendering editor preserves Auto-balance toggle checked visual state
        activity.window.decorView.findClickableWithText("Key Style").performClick()
        assertTrue(autoBalanceToggle.isChecked)
        assertEquals(1.0f, autoBalanceToggle.renderedCoreProgress, 0.001f)
        activity.window.decorView.findClickableWithText("Color").performClick()
        assertTrue(autoBalanceToggle.isChecked)
        assertEquals(1.0f, autoBalanceToggle.renderedCoreProgress, 0.001f)

        autoBalanceRow.performClick()
        assertFalse(autoBalanceToggle.isChecked)
        assertEquals(0.0f, autoBalanceToggle.renderedCoreProgress, 0.001f)
        assertFalse(KeyboardSettingsController.isAutoBalanceContrastEnabled(app))

        // Pick Glass in Key Style tab -> auto-activates CUSTOM
        KeyboardSettingsController.setThemeMode(app, OneUiThemeMode.LIGHT)
        activity.window.decorView.findClickableWithText("Key Style").performClick()
        val glassChip = activity.window.decorView.allViews().first { v ->
            v.isClickable && v.allViews().filterIsInstance<TextView>().any { it.text.toString() == "Glass" }
        }
        glassChip.performClick()
        assertEquals(OneUiKeyCapStyle.GLASS, KeyboardSettingsController.getKeyCapStyle(app))
        assertEquals(OneUiThemeMode.CUSTOM, KeyboardSettingsController.getThemeMode(app))

        // Adjust Key fill transparency slider -> auto-activates CUSTOM
        KeyboardSettingsController.setThemeMode(app, OneUiThemeMode.DARK)
        val minusBtn = activity.window.decorView.findClickableWithText("\u2212")
        minusBtn.performClick()
        assertEquals(OneUiThemeMode.CUSTOM, KeyboardSettingsController.getThemeMode(app))
        assertTrue(KeyboardSettingsController.getKeyFillAlphaPercent(app) < 100)
    }

    @Test
    fun `color studio blend math and 2-color gradient strand persistence work accurately`() {
        val colorA = 0xFF000000.toInt()
        val colorB = 0xFFFFFFFF.toInt()
        assertEquals(colorA, KeyboardColorStudioSheet.blendColors(colorA, colorB, 0f))
        assertEquals(
            ColorUtils.blendARGB(colorA, colorB, 0.5f) or 0xFF000000.toInt(),
            KeyboardColorStudioSheet.blendColors(colorA, colorB, 0.5f),
        )
        assertEquals(colorB, KeyboardColorStudioSheet.blendColors(colorA, colorB, 1f))

        val gradientColors = CustomThemeColors.DEFAULT.copy(
            surface = 0xFF0A0F1F.toInt(),
            surfaceEndColor = 0xFF1D4ED8.toInt(),
            surfaceGradientEnabled = true,
            keyFill = 0xFF1E293B.toInt(),
            keyFillEndColor = 0xFF334155.toInt(),
            keyFillGradientEnabled = true,
            gradientAngleDegrees = 45,
        )
        KeyboardSettingsController.setCustomThemeColors(app, gradientColors)
        val loaded = KeyboardSettingsController.getCustomThemeColors(app)
        assertTrue(loaded.surfaceGradientEnabled)
        assertEquals(0xFF1D4ED8.toInt(), loaded.surfaceEndColor)
        assertTrue(loaded.keyFillGradientEnabled)
        assertEquals(0xFF334155.toInt(), loaded.keyFillEndColor)
        assertEquals(45, loaded.gradientAngleDegrees)
    }

    @Test
    fun `RhemaKeyboardHostBridge targets KeyboardSettingsActivity while preserving engine status cache`() {
        val bridge = RhemaKeyboardHostBridge(app, KeyboardAiPolishAdapter(app))
        RhemaKeyboardBridgeRegistry.register(bridge)

        val status = KeyboardEngineStatus.UNINITIALIZED.copy(
            jniLoaded = true,
            activeLocaleTag = "en-US",
            activeSubtypeLabel = "English (US)",
            mainDictStatus = MainDictStatus.LOADED,
            updatedAtMs = 999L,
        )
        bridge.onEngineStatusUpdated(status)
        assertEquals(status, bridge.getLatestEngineStatus())
        assertEquals(status, RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus())

        bridge.onOpenKeyboardSettings()
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(KeyboardSettingsActivity::class.java.name, started.component?.className)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)
    }

    @Test
    fun `flat hairline architecture has zero Switch or RadioButton widgets and zero hardcoded sans-serif fonts`() {
        val rootDir = repoRoot()
        val keyboardUiFiles = listOf(
            "app/src/main/kotlin/com/trevornk/ramblr/KeyboardSettingsActivity.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/KeyboardSettingsPickers.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/KeyboardColorStudioSheet.kt",
        )
        val activitySource = File(rootDir, keyboardUiFiles[0]).readText()
        assertFalse("KeyboardSettingsActivity.kt must render flat without oneUiCard()", activitySource.contains("oneUiCard("))

        val switchWordRegex = Regex("""\bSwitch\b""")
        keyboardUiFiles.forEach { rel ->
            val src = File(rootDir, rel).readText()
            listOf("RadioButton", "RadioGroup", "SwitchCompat", "MaterialSwitch").forEach { forbidden ->
                assertFalse("$rel must not mention $forbidden", src.contains(forbidden))
            }
            assertFalse("$rel must not use or mention standalone Switch widget", switchWordRegex.containsMatchIn(src))
        }

        val fontAuditedFiles = keyboardUiFiles + listOf(
            "app/src/main/kotlin/com/trevornk/ramblr/BaseSettingsActivity.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/OneUiComponents.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/CloudProviderActivity.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/ApiKeysVaultActivity.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/DataLogsActivity.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/LiveTranscriptionActivity.kt",
            "app/src/main/kotlin/com/trevornk/ramblr/NotificationsActivity.kt",
        )
        fontAuditedFiles.forEach { rel ->
            val src = File(rootDir, rel).readText()
            assertFalse(
                "$rel must inherit system font instead of hardcoding sans-serif",
                src.contains("Typeface.create(\"sans-serif"),
            )
        }

        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        val rootForbidden = activity.window.decorView.allViews().filter {
            it is RadioButton || it is RadioGroup || it is CompoundButton
        }.toList()
        assertTrue(rootForbidden.isEmpty())

        KeyboardSettingsActivity.Page.entries.forEach { page ->
            activity.navigateTo(page)
            val subForbidden = activity.window.decorView.allViews().filter {
                it is RadioButton || it is RadioGroup || it is CompoundButton
            }.toList()
            assertTrue("Page '$page' must have zero RadioButton/RadioGroup/CompoundButton", subForbidden.isEmpty())
            if (page == KeyboardSettingsActivity.Page.TYPING || page == KeyboardSettingsActivity.Page.CLIPBOARD) {
                assertTrue(
                    "Page '$page' must use CobaltRingToggleView",
                    activity.window.decorView.allViews().any { it is OneUiComponents.CobaltRingToggleView },
                )
            }
        }
    }

    @Test
    fun `preview lift never locks floating or full float keyboard positioning`() {
        RhemaLatinIME.requestSizePreviewLift(true, 320, app.packageName)
        assertFalse(RhemaLatinIME.isSizePreviewLiftActive())
        assertFalse(RhemaLatinIME.isPreviewLiftActiveForPackage(app.packageName))
        assertFalse(RhemaLatinIME.isPreviewLiftActiveForCurrentHost())
    }

    @Test
    fun `clipboard retention row defaults to Keep until cleared and uses flatSingleChoiceDialog with zero RadioButtons`() {
        assertEquals(0, Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME)
        assertEquals("Keep until cleared", KeyboardSettingsPolicy.clipboardRetentionLabel(0))
        assertEquals("Keep until cleared", KeyboardSettingsPolicy.clipboardRetentionLabel(121))
        assertEquals("1 hour", KeyboardSettingsPolicy.clipboardRetentionLabel(60))
        assertEquals("24 hours", KeyboardSettingsPolicy.clipboardRetentionLabel(1440))
        assertEquals("7 days", KeyboardSettingsPolicy.clipboardRetentionLabel(10080))

        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.window.decorView.findClickableRow("Clipboard").performClick()
        assertEquals(KeyboardSettingsActivity.Page.CLIPBOARD, activity.currentPage)
        val retentionRow = activity.window.decorView.findClickableRow("Clipboard retention")
        assertEquals("Keep until cleared", retentionRow.findViewWithTag<TextView>("subtitle").text.toString())

        retentionRow.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(dialog)
        assertTrue(dialog.isShowing)
        val dialogRoot = dialog.window!!.decorView
        assertTrue(
            "Clipboard retention dialog must have ZERO RadioButton/RadioGroup/CompoundButton",
            dialogRoot.allViews().none { it is RadioButton || it is RadioGroup || it is CompoundButton },
        )
        val option24h = dialogRoot.allViews().first { v ->
            v.isClickable && v.allViews().filterIsInstance<TextView>().any { it.text.toString() == "24 hours" }
        }
        option24h.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1440, KeyboardSettingsController.getClipboardRetentionMinutes(app))
        assertEquals("24 hours", retentionRow.findViewWithTag<TextView>("subtitle").text.toString())
    }

    @Test
    fun `screenshot auto-capture defaults OFF, toggles in place with FULL_GRANTED, warns on PARTIAL_LIMITED with App Settings CTA, and handles DENIED without nag loops`() {
        assertFalse(Defaults.PREF_SCREENSHOT_AUTO_CAPTURE)
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureEnabled(app))
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureActive(app))
        assertFalse(KeyboardSettingsPolicy.shouldShowPartialScreenshotWarning(ScreenshotAccessState.DENIED))
        assertFalse(KeyboardSettingsPolicy.shouldShowPartialScreenshotWarning(ScreenshotAccessState.FULL_GRANTED))
        assertTrue(KeyboardSettingsPolicy.shouldShowPartialScreenshotWarning(ScreenshotAccessState.PARTIAL_LIMITED))

        // 1) Default DENIED state: toggle OFF, no partial warning row, zero prompts on launch/resume
        val deniedController = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup()
        val deniedActivity = deniedController.get()
        deniedActivity.window.decorView.findClickableRow("Clipboard").performClick()
        val deniedRoot = deniedActivity.window.decorView
        val deniedToggle = deniedRoot.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_TOGGLE,
        )
        assertNotNull(deniedToggle)
        assertFalse(deniedToggle.isChecked)
        assertEquals(null, deniedRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SCREENSHOT_PARTIAL_WARNING_ROW))
        assertEquals(null, ShadowAlertDialog.getLatestAlertDialog())

        // Resume with DENIED must NOT nag
        deniedController.pause().resume()
        assertEquals(null, ShadowAlertDialog.getLatestAlertDialog())

        // Tapping toggle while DENIED keeps pref false & toggle OFF and launches runtime permission request
        val deniedRow = deniedActivity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_ROW)
        deniedRow.performClick()
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureEnabled(app))
        val deniedToggleAfter = deniedActivity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_TOGGLE,
        )
        assertFalse(deniedToggleAfter.isChecked)
        val permIntent = shadowOf(deniedActivity).nextStartedActivity
        assertNotNull("Tapping toggle under DENIED must launch runtime permissions", permIntent)
        assertEquals("android.content.pm.action.REQUEST_PERMISSIONS", permIntent.action)
        deniedActivity.handleScreenshotPermissionResult()
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureEnabled(app))
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureActive(app))

        // 2) Android 14+ PARTIAL_LIMITED (READ_MEDIA_VISUAL_USER_SELECTED only): warning row + App Settings primary CTA
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val partialController = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup()
        val partialActivity = partialController.get()
        partialActivity.window.decorView.findClickableRow("Clipboard").performClick()
        val partialRoot = partialActivity.window.decorView
        val partialToggle = partialRoot.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_TOGGLE,
        )
        val partialWarningRow = partialRoot.findViewWithTag<View>(
            KeyboardSettingsActivity.TAG_SCREENSHOT_PARTIAL_WARNING_ROW,
        )
        assertNotNull("PARTIAL_LIMITED must show inline partial warning row", partialWarningRow)
        assertFalse("PARTIAL_LIMITED must keep toggle OFF", partialToggle.isChecked)

        partialRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_ROW).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureEnabled(app))
        assertFalse(partialToggle.isChecked)

        val partialDialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("Tapping toggle under PARTIAL_LIMITED must show managed dialog", partialDialog)
        assertTrue(partialDialog.isShowing)
        assertEquals(
            "Open App Settings",
            partialDialog.getButton(DialogInterface.BUTTON_POSITIVE).text.toString(),
        )
        val dialogBody = partialDialog.window?.decorView?.allViews()
            ?.filterIsInstance<TextView>()
            ?.joinToString("\n") { it.text.toString() }
            .orEmpty()
        assertTrue(dialogBody.contains("Photos and videos"))

        // Tapping primary CTA ("Open App Settings") launches ACTION_APPLICATION_DETAILS_SETTINGS
        partialDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val settingsIntent = shadowOf(partialActivity).nextStartedActivity
        assertNotNull(settingsIntent)
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settingsIntent.action)

        // Returning from App Settings after granting FULL access auto-enables opt-in pref on onResume()
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        partialController.pause().resume()
        assertTrue(KeyboardSettingsController.isScreenshotAutoCaptureEnabled(app))
        assertTrue(KeyboardSettingsController.isScreenshotAutoCaptureActive(app))
        val afterResumeRoot = partialActivity.window.decorView
        assertEquals(
            "Partial warning row must disappear once FULL_GRANTED",
            null,
            afterResumeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SCREENSHOT_PARTIAL_WARNING_ROW),
        )
        val fullToggle = afterResumeRoot.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_TOGGLE,
        )
        assertTrue(fullToggle.isChecked)

        // 3) FULL_GRANTED toggle OFF / ON works cleanly in place without re-rendering
        val rendersBefore = partialActivity.renderCount
        val fullRow = afterResumeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_ROW)
        fullRow.performClick()
        assertEquals(rendersBefore, partialActivity.renderCount)
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureEnabled(app))
        assertFalse(fullToggle.isChecked)

        fullRow.performClick()
        assertEquals(rendersBefore, partialActivity.renderCount)
        assertTrue(KeyboardSettingsController.isScreenshotAutoCaptureEnabled(app))
        assertTrue(fullToggle.isChecked)

        // Revoking permission externally reflects OFF gracefully on onResume() with zero prompts
        shadowOf(app).denyPermissions(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        partialController.pause().resume()
        assertFalse(KeyboardSettingsController.isScreenshotAutoCaptureActive(app))
        val revokedToggle = partialActivity.window.decorView.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_SCREENSHOT_AUTO_CAPTURE_TOGGLE,
        )
        assertFalse(revokedToggle.isChecked)
    }

    @Test
    fun `entry points, adjustResize manifest config, back navigation, AI Polish toolbar label, and versionCode 72 are wired`() {
        assertEquals("Writing assistant", KeyboardSettingsPolicy.toolbarKeyLabel(ToolbarKey.AI_POLISH))
        assertTrue(ToolbarKey.AI_POLISH in KeyboardSettingsController.getAvailableToolbarKeys())

        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.window.decorView.findClickableRow("Keyboard settings").performClick()
        val startedFromMain = shadowOf(main).nextStartedActivity
        assertEquals(KeyboardSettingsActivity::class.java.name, startedFromMain.component?.className)

        val settingsActivity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        settingsActivity.window.decorView.findClickableRow("Layout & keys").performClick()
        settingsActivity.window.decorView.findClickableRow("Mode").performClick()
        assertEquals(KeyboardSettingsActivity.Page.MODE, settingsActivity.currentPage)
        settingsActivity.onBackPressedDispatcher.onBackPressed()
        assertEquals(KeyboardSettingsActivity.Page.LAYOUT_AND_KEYS, settingsActivity.currentPage)
        settingsActivity.onBackPressedDispatcher.onBackPressed()
        assertEquals(KeyboardSettingsActivity.Page.ROOT, settingsActivity.currentPage)
        assertFalse(settingsActivity.isFinishing)
        settingsActivity.navigateBack()
        assertTrue(settingsActivity.isFinishing)

        val kbMethodXml = File(repoRoot(), "keyboard/src/main/res/xml/kb_method.xml").readText()
        assertTrue(kbMethodXml.contains("android:settingsActivity=\"com.trevornk.ramblr.KeyboardSettingsActivity\""))

        val androidNs = "http://schemas.android.com/apk/res/android"
        val manifestDoc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(File(repoRoot(), "app/src/main/AndroidManifest.xml"))
        val kbActivityNode = (0 until manifestDoc.getElementsByTagName("activity").length)
            .map { manifestDoc.getElementsByTagName("activity").item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == ".KeyboardSettingsActivity" }
        assertEquals("true", kbActivityNode.getAttributeNS(androidNs, "exported"))
        assertEquals("adjustResize|stateHidden", kbActivityNode.getAttributeNS(androidNs, "windowSoftInputMode"))
        assertEquals(0, kbActivityNode.getElementsByTagName("intent-filter").length)

        @Suppress("DEPRECATION")
        val pkgInfo = app.packageManager.getPackageInfo(app.packageName, 0)
        assertEquals(72L, pkgInfo.longVersionCode)
    }

    @Test
    fun `v71-A vibration level picker, Voice and AI cross-link, preview toolbar spacer, 4-slot persistence, and key-press accent glow work cleanly`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        val root = activity.window.decorView

        // 1) 4-level Key-press vibration picker inside Sound & vibration
        root.findClickableRow("Sound & vibration").performClick()
        val vibRow = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_VIBRATION_LEVEL_ROW)
        assertNotNull(vibRow)
        assertEquals("Off", vibRow.findViewWithTag<TextView>("subtitle").text.toString())
        vibRow.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val vibDialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(vibDialog)
        assertTrue(vibDialog.isShowing)
        val vibDialogRoot = vibDialog.window!!.decorView
        assertTrue(vibDialogRoot.allViews().none { it is RadioButton || it is RadioGroup || it is CompoundButton })
        val strongChoice = vibDialogRoot.allViews().first { v ->
            v.isClickable && v.allViews().filterIsInstance<TextView>().any { it.text.toString() == "Strong" }
        }
        strongChoice.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(KeyVibrationLevel.STRONG, KeyboardSettingsController.getKeyVibrationLevel(app))
        assertEquals("Strong", vibRow.findViewWithTag<TextView>("subtitle").text.toString())
        activity.navigateBack()

        // 2) Voice & AI engines cross-link -> MainActivity with CLEAR_TOP | SINGLE_TOP
        val voiceAiRow = activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_VOICE_AI_ENGINES_ROW)
        assertNotNull(voiceAiRow)
        voiceAiRow.performClick()
        val mainIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(mainIntent)
        assertEquals(MainActivity::class.java.name, mainIntent.component?.className)
        assertTrue((mainIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0)
        assertTrue((mainIntent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)

        // 3) Theme Studio page: preview toolbar spacer + 4 saved slots + Key-press accent glow under Key Style
        activity.window.decorView.findClickableRow("Themes").performClick()
        activity.window.decorView.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_CREATE_BTN).performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME_STUDIO, activity.currentPage)
        val themeRoot = activity.window.decorView

        val spacer = themeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_PREVIEW_TOOLBAR_SPACER)
        assertNotNull("Theme preview toolbar must include flexible spacer aligning icons right", spacer)
        assertEquals(1f, (spacer.layoutParams as android.widget.LinearLayout.LayoutParams).weight, 0.001f)

        // Save Emerald Slate preset into Slot 1, then Sunset Ember into Slot 2, then load Slot 1 back
        val emeraldChip = themeRoot.allViews().first { v ->
            v.isClickable && v.allViews().filterIsInstance<TextView>().any { it.text.toString() == "Emerald Slate" }
        }
        emeraldChip.performClick()
        val emeraldAccent = KeyboardSettingsController.getCustomThemeColors(app).accent
        themeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CUSTOM_SLOT_PREFIX + 0).performClick()
        assertEquals(0, KeyboardSettingsController.getActiveCustomThemeSlot(app))
        assertEquals(emeraldAccent, KeyboardSettingsController.getCustomThemeSlots(app)[0]?.colors?.accent)

        val sunsetChip = themeRoot.allViews().first { v ->
            v.isClickable && v.allViews().filterIsInstance<TextView>().any { it.text.toString() == "Sunset Ember" }
        }
        sunsetChip.performClick()
        val sunsetAccent = KeyboardSettingsController.getCustomThemeColors(app).accent
        assertNotNull(themeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_SAVE_CUSTOM_SLOT_BTN))
        themeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CUSTOM_SLOT_PREFIX + 1).performClick()
        assertEquals(1, KeyboardSettingsController.getActiveCustomThemeSlot(app))
        assertEquals(sunsetAccent, KeyboardSettingsController.getCustomThemeSlots(app)[1]?.colors?.accent)

        // Tap Slot 1 -> reloads Emerald Slate palette and marks Slot 1 active
        themeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CUSTOM_SLOT_PREFIX + 0).performClick()
        assertEquals(0, KeyboardSettingsController.getActiveCustomThemeSlot(app))
        assertEquals(emeraldAccent, KeyboardSettingsController.getCustomThemeColors(app).accent)
        assertEquals(OneUiThemeMode.CUSTOM, KeyboardSettingsController.getThemeMode(app))

        // Key Style tab -> Key-press accent glow toggle persists
        themeRoot.findClickableWithText("Key Style").performClick()
        val glowRow = themeRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_KEY_PRESS_ACCENT_GLOW_ROW)
        val glowToggle = themeRoot.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_KEY_PRESS_ACCENT_GLOW_TOGGLE,
        )
        assertNotNull(glowRow)
        assertNotNull(glowToggle)
        assertFalse(glowToggle.isChecked)
        assertFalse(KeyboardSettingsController.isKeyPressAccentGlowEnabled(app))
        glowRow.performClick()
        assertTrue(glowToggle.isChecked)
        assertTrue(KeyboardSettingsController.isKeyPressAccentGlowEnabled(app))
    }

    @Test
    fun `v71-C AI idle writing check preference defaults OFF and toggles in place with CobaltRingToggleView`() {
        assertFalse(Defaults.PREF_AI_IDLE_WRITING_CHECK)
        assertFalse(KeyboardSettingsController.isAiIdleWritingCheckEnabled(app))

        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.window.decorView.findClickableRow("Typing").performClick()
        val root = activity.window.decorView

        val toggle = root.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_AI_IDLE_WRITING_CHECK_TOGGLE,
        )
        assertNotNull("AI idle writing check CobaltRingToggleView must render in Typing", toggle)
        assertFalse(toggle.isChecked)

        val row = root.findClickableRow("AI writing check while typing")
        val initialRenderCount = activity.renderCount

        row.performClick()
        assertTrue(toggle.isChecked)
        assertTrue(KeyboardSettingsController.isAiIdleWritingCheckEnabled(app))
        assertEquals("Toggling AI writing check must update in place without full re-render", initialRenderCount, activity.renderCount)

        row.performClick()
        assertFalse(toggle.isChecked)
        assertFalse(KeyboardSettingsController.isAiIdleWritingCheckEnabled(app))
    }

    @Test
    fun `v72-A monochrome Category Hub and global Squircle Try FAB morph, open Try bar, and Back closes bar first`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        val decor = activity.window.decorView

        // Monochrome icon tint check on root Category Hub
        val expectedTint = OneUiComponents.monochromeIconColor(activity)
        val icons = decor.allViews().filterIsInstance<ImageView>().filter {
            it.tag != KeyboardSettingsActivity.TAG_TRY_FAB_ICON
        }.toList()
        assertTrue("Category hub must render monochrome icons", icons.isNotEmpty())
        assertTrue(icons.all { it.imageTintList?.defaultColor == expectedTint })

        // Root hub rows present
        val expectedCategories = listOf(
            "Languages",
            "Themes",
            "Typing",
            "Emoji",
            "Voice & AI",
            "Layout & keys",
            "Sound & vibration",
            "Clipboard",
            "Reset",
        )
        expectedCategories.forEach { title ->
            assertNotNull("Root hub must contain category '$title'", decor.findClickableRow(title))
        }

        // Global Squircle FAB is compact on ROOT (Try now label GONE)
        val fab = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_TRY_FAB)
        val fabLabel = decor.findViewWithTag<TextView>(KeyboardSettingsActivity.TAG_TRY_FAB_LABEL)
        val tryBar = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_TRY_BAR)
        val tryInput = decor.findViewWithTag<EditText>(KeyboardSettingsActivity.TAG_TRY_INPUT)
        assertNotNull(fab)
        assertEquals(View.GONE, fabLabel.visibility)
        assertEquals(View.GONE, tryBar.visibility)
        assertEquals("Try out your setup", tryInput.hint.toString())

        // Navigate to Page.THEME -> FAB morphs into extended "Try now" pill
        decor.findClickableRow("Themes").performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME, activity.currentPage)
        assertEquals(View.VISIBLE, fabLabel.visibility)
        assertEquals("Try now", fabLabel.text.toString())

        // Tap FAB -> opens Try bar immediately (scale == 0f), hides label, morphs to down-chevron
        fab.performClick()
        assertTrue(activity.isTryBarOpen)
        assertEquals(View.VISIBLE, tryBar.visibility)
        assertEquals(View.GONE, fabLabel.visibility)
        assertEquals("Close test keyboard", fab.contentDescription.toString())

        // Back closes Try bar FIRST while staying on Page.THEME
        activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(activity.isTryBarOpen)
        assertEquals(View.GONE, tryBar.visibility)
        assertEquals(KeyboardSettingsActivity.Page.THEME, activity.currentPage)
        assertEquals(View.VISIBLE, fabLabel.visibility)

        // Second Back returns to ROOT
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(KeyboardSettingsActivity.Page.ROOT, activity.currentPage)
        assertEquals(View.GONE, fabLabel.visibility)
    }

    @Test
    fun `v72-A Filter-Chip Theme Gallery filters, sheet Reset and Apply, Yours shelf, split Match system, Spotlight, and Create studio work`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        activity.window.decorView.findClickableRow("Themes").performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME, activity.currentPage)
        val decor = activity.window.decorView

        // Verify all 7 filter chips render
        KeyboardSettingsPolicy.ThemeGalleryFilter.entries.forEach { filter ->
            assertNotNull(
                "Filter chip '${filter.label}' must render",
                decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_FILTER_PREFIX + filter.key),
            )
        }

        // All view shows Yours (+ Create custom), split Match system preview, High Contrast, and Spotlight
        assertNotNull(decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_CREATE_CARD))
        assertNotNull(decor.findViewWithTag<View>("split_system_preview"))
        val rendersBeforeSelect = activity.renderCount

        // Tapping a Spotlight preset selects CUSTOM in-place without calling renderPage()
        val spotlightCard = decor.findViewWithTag<View>("spotlight_tile_carbon_cobalt")
        assertNotNull(spotlightCard)
        spotlightCard.performClick()
        assertEquals("Theme selection must stay in-place", rendersBeforeSelect, activity.renderCount)
        assertEquals(OneUiThemeMode.CUSTOM, KeyboardSettingsController.getThemeMode(app))
        assertFalse(KeyboardSettingsController.isHighContrastEnabled(app))
        assertTrue(spotlightCard.isSelected)

        // Tapping an HC card enables High Contrast without overwriting underlying theme mode
        val hcCard = decor.findViewWithTag<View>("hc_tile_${HighContrastPalette.YELLOW_ON_BLACK.key}")
        hcCard.performClick()
        assertTrue(KeyboardSettingsController.isHighContrastEnabled(app))
        assertEquals(HighContrastPalette.YELLOW_ON_BLACK, KeyboardSettingsController.getHighContrastPalette(app))
        assertEquals(OneUiThemeMode.CUSTOM, KeyboardSettingsController.getThemeMode(app))
        assertTrue(hcCard.isSelected)
        assertFalse(spotlightCard.isSelected)

        // Tapping a non-HC card exits High Contrast automatically
        val lightCard = decor.findViewWithTag<View>("theme_tile_${OneUiThemeMode.LIGHT.key}")
        lightCard.performClick()
        assertFalse(KeyboardSettingsController.isHighContrastEnabled(app))
        assertEquals(OneUiThemeMode.LIGHT, KeyboardSettingsController.getThemeMode(app))
        assertTrue(lightCard.isSelected)

        // Filter bottom sheet: choose Spotlight -> Apply Filter -> Reset back to All (ZERO forbidden widgets)
        decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_FILTER_BTN).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val sheet = ShadowDialog.getLatestDialog()
        assertNotNull(sheet)
        assertTrue(sheet.isShowing)
        val sheetRoot = sheet.window!!.decorView
        assertTrue(sheetRoot.allViews().none { it is RadioButton || it is RadioGroup || it is CompoundButton })
        sheetRoot.findViewWithTag<View>("sheet_filter_spotlight").performClick()
        sheetRoot.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_FILTER_SHEET_APPLY).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(KeyboardSettingsPolicy.ThemeGalleryFilter.SPOTLIGHT, activity.selectedThemeFilter)
        assertNull(decor.findViewWithTag<View>("theme_tile_${OneUiThemeMode.LIGHT.key}"))
        assertNotNull(decor.findViewWithTag<View>("spotlight_tile_pure_frost"))

        // Re-open Filter sheet and tap Reset -> restores ALL
        decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_FILTER_BTN).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        ShadowDialog.getLatestDialog()!!.window!!.decorView
            .findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_FILTER_SHEET_RESET).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(KeyboardSettingsPolicy.ThemeGalleryFilter.ALL, activity.selectedThemeFilter)
        assertNotNull(decor.findViewWithTag<View>("theme_tile_${OneUiThemeMode.LIGHT.key}"))

        // Top-bar Create pill opens Page.THEME_STUDIO and Back returns to Page.THEME
        decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_CREATE_BTN).performClick()
        assertEquals(KeyboardSettingsActivity.Page.THEME_STUDIO, activity.currentPage)
        activity.navigateBack()
        assertEquals(KeyboardSettingsActivity.Page.THEME, activity.currentPage)
    }

    @Test
    fun `v72-A Clipboard manager CRUD, validation, pin toggle, swipe Undo delete, empty tips, and bridge deep-link work`() {
        // 1) RhemaKeyboardHostBridge deep-link to Page.CLIPBOARD
        val bridge = RhemaKeyboardHostBridge(app, KeyboardAiPolishAdapter(app))
        bridge.onOpenKeyboardSettingsPage(RhemaKeyboardBridge.SETTINGS_PAGE_CLIPBOARD)
        val deepLinkIntent = shadowOf(app).nextStartedActivity
        assertNotNull(deepLinkIntent)
        assertEquals(KeyboardSettingsActivity::class.java.name, deepLinkIntent.component?.className)
        assertEquals(
            RhemaKeyboardBridge.SETTINGS_PAGE_CLIPBOARD,
            deepLinkIntent.getStringExtra(KeyboardSettingsActivity.EXTRA_INITIAL_PAGE),
        )

        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java, deepLinkIntent).setup().get()
        assertEquals(KeyboardSettingsActivity.Page.CLIPBOARD, activity.currentPage)
        val decor = activity.window.decorView

        // Empty-state tip cards appear when zero clips exist
        assertNotNull(decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CLIPBOARD_EMPTY_TIPS))

        // Remember copied items toggle persists
        val historyToggle = decor.findViewWithTag<OneUiComponents.CobaltRingToggleView>(
            KeyboardSettingsActivity.TAG_CLIPBOARD_HISTORY_TOGGLE,
        )
        assertNotNull(historyToggle)
        val beforeHistory = KeyboardSettingsController.isClipboardHistoryEnabled(app)
        (historyToggle.parent as View).performClick()
        assertEquals(!beforeHistory, KeyboardSettingsController.isClipboardHistoryEnabled(app))
        (historyToggle.parent as View).performClick()
        assertEquals(beforeHistory, KeyboardSettingsController.isClipboardHistoryEnabled(app))

        // + Add a new clip validates blank content and invalid shortcut with spaces, then saves valid clip
        decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CLIPBOARD_ADD_BTN).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val addDialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(addDialog)
        val addRoot = addDialog.window!!.decorView
        val contentInput = addRoot.findViewWithTag<EditText>(KeyboardSettingsActivity.TAG_CLIP_EDITOR_CONTENT)
        val shortcutInput = addRoot.findViewWithTag<EditText>(KeyboardSettingsActivity.TAG_CLIP_EDITOR_SHORTCUT)
        val errorView = addRoot.findViewWithTag<TextView>(KeyboardSettingsActivity.TAG_CLIP_EDITOR_ERROR)

        // Blank content rejected
        addDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertTrue(addDialog.isShowing)
        assertEquals(View.VISIBLE, errorView.visibility)

        // Shortcut containing spaces rejected
        contentInput.setText("221B Baker Street")
        shortcutInput.setText("my addr")
        addDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertTrue(addDialog.isShowing)
        assertEquals(View.VISIBLE, errorView.visibility)

        // Valid content + single-word shortcut saves & dismisses
        shortcutInput.setText("addr")
        addDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        ClipboardDao.getInstance(app)!!.awaitPendingIoForTest()
        assertFalse(addDialog.isShowing)

        val savedClips = KeyboardSettingsController.getClipboardClips(app)
        assertEquals(1, savedClips.size)
        val clip = savedClips.first()
        assertEquals("221B Baker Street", clip.text)
        assertEquals("addr", clip.shortcut)
        assertTrue(clip.isPinned)
        assertNull("Empty tips must disappear once a clip is saved", decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CLIPBOARD_EMPTY_TIPS))

        // Pin/unpin toggle updates clip state
        val pinBtn = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CLIP_PIN_PREFIX + clip.id)
        assertNotNull(pinBtn)
        pinBtn.performClick()
        ClipboardDao.getInstance(app)!!.awaitPendingIoForTest()
        assertFalse(KeyboardSettingsController.getClipboardClips(app).first().isPinned)

        // Swipe-to-delete removes clip and shows inline Undo delete bar immediately -> Undo restores exact clip
        val undoBar = decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CLIPBOARD_UNDO_BAR)
        assertEquals(View.GONE, undoBar.visibility)
        activity.triggerClipSwipeDeleteForTest(clip.id)
        ClipboardDao.getInstance(app)!!.awaitPendingIoForTest()
        assertTrue(KeyboardSettingsController.getClipboardClips(app).isEmpty())
        assertEquals(View.VISIBLE, undoBar.visibility)

        decor.findViewWithTag<View>(KeyboardSettingsActivity.TAG_CLIPBOARD_UNDO_BTN).performClick()
        ClipboardDao.getInstance(app)!!.awaitPendingIoForTest()
        val restored = KeyboardSettingsController.getClipboardClips(app)
        assertEquals(1, restored.size)
        assertEquals(clip.id, restored.first().id)
        assertEquals("221B Baker Street", restored.first().text)
        assertEquals("addr", restored.first().shortcut)
        assertEquals(View.GONE, undoBar.visibility)
    }

    @Test
    fun `v72-A2 uniform monochrome outline icons, muted slate section headers, and monochrome top-bar chrome hold app-wide`() {
        val drawableDir = File(repoRoot(), "app/src/main/res/drawable")
        val iconFiles = drawableDir.listFiles { _, name ->
            (name.startsWith("ic_settings_") || name.startsWith("ic_kb_settings_")) && name.endsWith(".xml")
        }?.sortedBy { it.name }.orEmpty()
        assertTrue("Expected at least 40 settings outline vectors", iconFiles.size >= 40)
        iconFiles.forEach { file ->
            val xml = file.readText()
            assertTrue("${file.name} must use viewportWidth=\"24\"", xml.contains("android:viewportWidth=\"24\""))
            assertTrue("${file.name} must use viewportHeight=\"24\"", xml.contains("android:viewportHeight=\"24\""))
            assertTrue("${file.name} must use strokeWidth=\"1.8\"", xml.contains("android:strokeWidth=\"1.8\""))
            assertTrue("${file.name} must use fillColor=\"#00000000\"", xml.contains("android:fillColor=\"#00000000\""))
            assertFalse("${file.name} must not have solid fillColor=\"#FF000000\"", xml.contains("android:fillColor=\"#FF000000\""))
        }

        // MainActivity section headers use muted slate sectionHeaderColor (not saturated colorPrimary)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val expectedHeaderColor = OneUiComponents.sectionHeaderColor(main)
        val mainPrimary = OneUiComponents.attrColor(main, com.google.android.material.R.attr.colorPrimary)
        assertTrue("Section header color must differ from saturated colorPrimary", expectedHeaderColor != mainPrimary)
        val mainHeader = main.window.decorView.allViews()
            .filterIsInstance<TextView>()
            .first { it.text.toString() == "Speech and text" }
        assertEquals(expectedHeaderColor, mainHeader.currentTextColor)

        // CloudProviderActivity top-bar icon is monochrome and section headers are muted slate
        val cloud = Robolectric.buildActivity(CloudProviderActivity::class.java).setup().get()
        val expectedMonochrome = OneUiComponents.monochromeIconColor(cloud)
        val cloudHeaderColor = OneUiComponents.sectionHeaderColor(cloud)
        val cloudIcons = cloud.window.decorView.allViews().filterIsInstance<ImageView>().toList()
        assertTrue("Cloud providers must render top-bar leading icon", cloudIcons.isNotEmpty())
        assertTrue(cloudIcons.all { it.imageTintList?.defaultColor == expectedMonochrome })
        listOf("Execution order", "Batch providers", "Audio upload").forEach { title ->
            val header = cloud.window.decorView.allViews()
                .filterIsInstance<TextView>()
                .first { it.text.toString() == title }
            assertEquals("Cloud providers header '$title' must use muted slate", cloudHeaderColor, header.currentTextColor)
        }
    }
}
