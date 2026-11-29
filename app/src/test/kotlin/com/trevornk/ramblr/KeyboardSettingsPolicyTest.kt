package com.trevornk.ramblr

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.work.Configuration
import androidx.work.WorkManager
import com.yeshua.rhemacadence.keyboard.KeyboardEngineStatus
import com.yeshua.rhemacadence.keyboard.KeyboardSettingsController
import com.yeshua.rhemacadence.keyboard.MainDictStatus
import com.yeshua.rhemacadence.keyboard.OneUiThemeMode
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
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
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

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
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardBridgeStub(app))
    }

    @After
    fun tearDown() {
        DeviceProtectedUtils.getSharedPreferences(app).edit().clear().commit()
        RhemaKeyboardBridgeRegistry.register(RhemaKeyboardBridgeStub(app))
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

    @Test
    fun `high contrast mutual exclusion disables theme selection and preserves underlying theme`() {
        assertFalse(KeyboardSettingsPolicy.isThemeSelectionEnabled(highContrastEnabled = true))
        assertTrue(KeyboardSettingsPolicy.isThemeSelectionEnabled(highContrastEnabled = false))
        assertEquals(
            "Turn off High contrast keyboard to select a theme.",
            KeyboardSettingsPolicy.themeRowSubtitle(true, OneUiThemeMode.LIGHT),
        )
        assertEquals(
            "One UI Light",
            KeyboardSettingsPolicy.themeRowSubtitle(false, OneUiThemeMode.LIGHT),
        )

        val controller = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup()
        val activity = controller.get()
        KeyboardSettingsController.setThemeMode(app, OneUiThemeMode.LIGHT)
        controller.pause().resume()

        val root = activity.window.decorView
        val themeRow = root.findViewWithTag<View>(KeyboardSettingsActivity.TAG_THEME_ROW)
        val hcSwitch = root.findViewWithTag<SwitchCompat>(KeyboardSettingsActivity.TAG_HIGH_CONTRAST_SWITCH)

        assertTrue(themeRow.isEnabled)
        assertEquals("One UI Light", themeRow.findViewWithTag<TextView>("subtitle").text.toString())

        hcSwitch.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(KeyboardSettingsController.isHighContrastEnabled(app))
        assertFalse(themeRow.isEnabled)
        assertEquals(
            "Turn off High contrast keyboard to select a theme.",
            themeRow.findViewWithTag<TextView>("subtitle").text.toString(),
        )

        themeRow.performClick()
        assertEquals(KeyboardSettingsActivity.Page.ROOT, activity.currentPage)

        hcSwitch.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(KeyboardSettingsController.isHighContrastEnabled(app))
        assertTrue(themeRow.isEnabled)
        assertEquals("One UI Light", themeRow.findViewWithTag<TextView>("subtitle").text.toString())
        assertEquals(OneUiThemeMode.LIGHT, KeyboardSettingsController.getThemeMode(app))
    }

    @Test
    fun `auto replace toggles independently of predictive text without altering PREF_MORE_AUTO_CORRECTION`() {
        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        val root = activity.window.decorView
        val predictiveSwitch = root.findViewWithTag<SwitchCompat>(KeyboardSettingsActivity.TAG_PREDICTIVE_TEXT_SWITCH)
        val autoReplaceSwitch = root.findViewWithTag<SwitchCompat>(KeyboardSettingsActivity.TAG_AUTO_REPLACE_SWITCH)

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
    fun `engine status footer renders toFooterSummary and opens diagnostics dialog`() {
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
        RhemaKeyboardBridgeRegistry.get().onEngineStatusUpdated(ready)

        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        val footer = activity.window.decorView.findViewWithTag<TextView>(
            KeyboardSettingsActivity.TAG_ENGINE_STATUS_FOOTER,
        )
        assertNotNull(footer)
        assertEquals(ready.toFooterSummary(), footer.text.toString())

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
    fun `RhemaKeyboardBridgeStub targets KeyboardSettingsActivity while preserving engine status cache`() {
        val stub = RhemaKeyboardBridgeStub(app)
        RhemaKeyboardBridgeRegistry.register(stub)

        val status = KeyboardEngineStatus.UNINITIALIZED.copy(
            jniLoaded = true,
            activeLocaleTag = "en-US",
            activeSubtypeLabel = "English (US)",
            mainDictStatus = MainDictStatus.LOADED,
            updatedAtMs = 999L,
        )
        stub.onEngineStatusUpdated(status)
        assertEquals(status, stub.getLatestEngineStatus())
        assertEquals(status, RhemaKeyboardBridgeStub.getCurrentEngineStatus())

        stub.onOpenKeyboardSettings()
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(KeyboardSettingsActivity::class.java.name, started.component?.className)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)
    }

    @Test
    fun `zero RadioButton or RadioGroup references or widgets exist in keyboard settings files and views`() {
        val rootDir = repoRoot()
        val activitySource = File(rootDir, "app/src/main/kotlin/com/trevornk/ramblr/KeyboardSettingsActivity.kt").readText()
        val pickersSource = File(rootDir, "app/src/main/kotlin/com/trevornk/ramblr/KeyboardSettingsPickers.kt").readText()

        listOf("RadioButton", "RadioGroup").forEach { forbidden ->
            assertFalse("KeyboardSettingsActivity.kt must not mention $forbidden", activitySource.contains(forbidden))
            assertFalse("KeyboardSettingsPickers.kt must not mention $forbidden", pickersSource.contains(forbidden))
        }

        val activity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        val rootRadios = activity.window.decorView.allViews().filter { it is RadioButton || it is RadioGroup }.toList()
        assertTrue(rootRadios.isEmpty())

        listOf("Theme", "Mode", "High contrast keyboard", "Keyboard toolbar", "Keyboard swipe controls").forEach { title ->
            activity.window.decorView.findClickableRow(title).performClick()
            val subRadios = activity.window.decorView.allViews().filter { it is RadioButton || it is RadioGroup }.toList()
            assertTrue("Sub-page '$title' must have zero RadioButton/RadioGroup", subRadios.isEmpty())
            activity.navigateBack()
        }
    }

    @Test
    fun `entry points, back navigation, and versionCode 63 are wired`() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        main.window.decorView.findClickableRow("Keyboard settings").performClick()
        val startedFromMain = shadowOf(main).nextStartedActivity
        assertEquals(KeyboardSettingsActivity::class.java.name, startedFromMain.component?.className)

        val settingsActivity = Robolectric.buildActivity(KeyboardSettingsActivity::class.java).setup().get()
        settingsActivity.window.decorView.findClickableRow("Mode").performClick()
        assertEquals(KeyboardSettingsActivity.Page.MODE, settingsActivity.currentPage)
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
        assertEquals(0, kbActivityNode.getElementsByTagName("intent-filter").length)

        @Suppress("DEPRECATION")
        val pkgInfo = app.packageManager.getPackageInfo(app.packageName, 0)
        assertEquals(63L, pkgInfo.longVersionCode)
    }
}
