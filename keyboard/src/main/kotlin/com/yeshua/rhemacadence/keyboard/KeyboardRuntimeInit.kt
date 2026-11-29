// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.os.Build
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.checkVersionUpgrade
import helium314.keyboard.latin.define.DebugFlags
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.transferOldPinnedClips
import helium314.keyboard.latin.utils.FoldableUtils
import helium314.keyboard.latin.utils.LayoutUtilsCustom
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.upgradeToolbarPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Idempotent runtime initialization for `:keyboard`, replacing HeliBoard's standalone [Application]
 * startup class (`App.kt`). Safe to call repeatedly from [RhemaLatinIME.onCreate].
 */
object KeyboardRuntimeInit {
    private val initialized = AtomicBoolean(false)

    fun ensureInitialized(context: Context) {
        val appContext = context.applicationContext ?: context
        if (!initialized.compareAndSet(false, true)) {
            return
        }
        try {
            DebugFlags.init(appContext)
            FoldableUtils.init(appContext)
            Settings.init(appContext)
            SubtypeSettings.init(appContext)

            CoroutineScope(Dispatchers.Default).launch {
                runCatching {
                    SupportedEmojis.load(appContext)
                    LayoutUtilsCustom.removeMissingLayouts(appContext)
                    val packageInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
                    @Suppress("DEPRECATION")
                    Log.i(
                        "startup",
                        "Initialized :keyboard in ${appContext.applicationInfo.processName} " +
                            "version ${packageInfo.versionName} (${packageInfo.versionCode}) " +
                            "on Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
                    )
                }.onFailure { t ->
                    Log.w("startup", "Non-critical background keyboard init failed", t)
                }
            }

            RichInputMethodManager.init(appContext)
            checkVersionUpgrade(appContext)
            if (BuildConfig.DEBUG) {
                upgradeToolbarPrefs(appContext.prefs())
            }
            KeyboardPrefsMigration.migrateIfNeeded(appContext)
            transferOldPinnedClips(appContext)
            Defaults.initDynamicDefaults(appContext)
        } catch (t: Throwable) {
            initialized.set(false)
            throw t
        }
    }
}
