package com.trevornk.ramblr

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.provider.Settings
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import androidx.work.Configuration
import androidx.work.WorkManager
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME
import org.junit.After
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/**
 * Checkpoint C (v70) regression suite verifying:
 * 1. Exactly one IME (`RhemaLatinIME`) is registered in the merged manifest and the legacy
 *    voice-only IME class is absent at runtime.
 * 2. Scope 1 services (`WhisperAccessibilityService`, `SystemControlsAccessibilityService`,
 *    `RamblrQsTileService`, `KeyboardSettingsActivity`) remain intact in the merged manifest.
 * 3. Legacy preference migration cleans `keyboard_theme` while preserving shared translation and
 *    onboarding prefs without re-showing onboarding or crashing.
 * 4. [RhemaKeyboardAvailability] targets `RhemaLatinIME` and never treats the retired legacy IME
 *    component as default.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyKeyboardRetirementTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        app.getSharedPreferences("ramblr", Context.MODE_PRIVATE).edit().clear().commit()
        Settings.Secure.putString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "")
    }

    @After
    fun tearDown() {
        BaseSettingsActivity.cancelPendingForegroundClear()
        WhisperAccessibilityService.setMainActivityForeground(false)
        app.getSharedPreferences("ramblr", Context.MODE_PRIVATE).edit().clear().commit()
        Settings.Secure.putString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "")
    }

    @Test
    fun `merged manifest registers only RhemaLatinIME as an IME and legacy IME class is absent`() {
        val pm = app.packageManager
        val pkgInfo = pm.getPackageInfo(
            app.packageName,
            PackageManager.GET_SERVICES or PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        val allServices = pkgInfo.services.orEmpty()
        val imeServicesByPermission = allServices.filter {
            it.permission == Manifest.permission.BIND_INPUT_METHOD
        }
        assertEquals(
            "Expected exactly one BIND_INPUT_METHOD service in merged manifest",
            listOf(RhemaLatinIME::class.java.name),
            imeServicesByPermission.map { it.name },
        )

        val resolvedImes = pm.queryIntentServices(
            Intent("android.view.InputMethod").setPackage(app.packageName),
            PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        assertEquals(
            "Expected exactly one android.view.InputMethod intent service",
            listOf(RhemaLatinIME::class.java.name),
            resolvedImes.map { it.serviceInfo.name },
        )

        val retiredClassName = "com.trevornk.ramblr." + "RamblrImeService"
        assertTrue(
            "No manifest service may match retired legacy IME class",
            allServices.none { it.name == retiredClassName },
        )

        var classNotFound = false
        try {
            Class.forName(retiredClassName)
        } catch (_: ClassNotFoundException) {
            classNotFound = true
        }
        assertTrue("Retired legacy IME class must not exist on classpath", classNotFound)
    }

    @Test
    fun `Scope 1 accessibility, QS tile, and keyboard settings components remain in merged manifest`() {
        val pm = app.packageManager
        val flags = PackageManager.MATCH_DISABLED_COMPONENTS

        val whisperInfo: ServiceInfo = pm.getServiceInfo(
            ComponentName(app, WhisperAccessibilityService::class.java),
            flags,
        )
        assertEquals(Manifest.permission.BIND_ACCESSIBILITY_SERVICE, whisperInfo.permission)
        assertTrue("WhisperAccessibilityService must stay enabled", whisperInfo.enabled)

        val systemControlsInfo: ServiceInfo = pm.getServiceInfo(
            ComponentName(app, SystemControlsAccessibilityService::class.java),
            flags,
        )
        assertEquals(Manifest.permission.BIND_ACCESSIBILITY_SERVICE, systemControlsInfo.permission)

        val qsTileInfo: ServiceInfo = pm.getServiceInfo(
            ComponentName(app, RamblrQsTileService::class.java),
            flags,
        )
        assertEquals(Manifest.permission.BIND_QUICK_SETTINGS_TILE, qsTileInfo.permission)

        val kbSettingsInfo = pm.getActivityInfo(
            ComponentName(app, KeyboardSettingsActivity::class.java),
            flags,
        )
        assertNotNull(kbSettingsInfo)
        assertEquals(KeyboardSettingsActivity::class.java.name, kbSettingsInfo.name)
    }

    @Test
    fun `booting MainActivity and InvocationActivity migrates legacy keyboard_theme without disturbing shared prefs or onboarding`() {
        val prefs = app.getSharedPreferences("ramblr", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("onboarding_setup_mode", "VOICE_KEYBOARD")
            .putBoolean("onboarding_complete", true)
            .putString("keyboard_theme", "dark")
            .putString("keyboard_translate_to", "es")
            .putString("translation_languages", "es,fr")
            .commit()

        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertNotNull(main)
        assertNull(
            "Onboarding intro dialog must not re-show for already-onboarded VOICE_KEYBOARD user",
            ShadowAlertDialog.getLatestAlertDialog(),
        )

        assertFalse("Legacy keyboard_theme pref must be removed", prefs.contains("keyboard_theme"))
        assertEquals("es", prefs.getString("keyboard_translate_to", null))
        assertEquals("es,fr", prefs.getString("translation_languages", null))
        assertEquals("VOICE_KEYBOARD", prefs.getString("onboarding_setup_mode", null))

        val invocationIntent = InvocationActivity.intent(app, InvocationActivity.Section.KEYBOARD)
        val invocation = Robolectric.buildActivity(InvocationActivity::class.java, invocationIntent).setup().get()
        assertNotNull(invocation)
        assertFalse(invocation.isFinishing)
    }

    @Test
    fun `RhemaKeyboardAvailability targets RhemaLatinIME and ignores retired legacy IME default`() {
        val expectedComponent = ComponentName(app, RhemaLatinIME::class.java)
        assertEquals(expectedComponent, RhemaKeyboardAvailability.componentName(app))

        val imm = app.getSystemService(InputMethodManager::class.java)!!
        val serviceInfo = app.packageManager.getServiceInfo(expectedComponent, PackageManager.GET_META_DATA)
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            this.serviceInfo = serviceInfo
        }
        shadowOf(imm).setEnabledInputMethodInfoList(listOf(InputMethodInfo(app, resolveInfo)))
        assertTrue(RhemaKeyboardAvailability.isEnabled(app))

        // Retired legacy IME stored as DEFAULT_INPUT_METHOD must NOT report DEFAULT.
        val legacyComponent = "${app.packageName}/.RamblrImeService"
        Settings.Secure.putString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, legacyComponent)
        val statusWithLegacyDefault = RhemaKeyboardAvailability.status(app)
        assertNotEquals(VoiceKeyboardStatus.DEFAULT, statusWithLegacyDefault)
        assertEquals(VoiceKeyboardStatus.ENABLED_NOT_DEFAULT, statusWithLegacyDefault)

        // Actual RhemaLatinIME component stored as DEFAULT_INPUT_METHOD reports DEFAULT.
        Settings.Secure.putString(
            app.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
            expectedComponent.flattenToString(),
        )
        assertEquals(VoiceKeyboardStatus.DEFAULT, RhemaKeyboardAvailability.status(app))
    }
}
