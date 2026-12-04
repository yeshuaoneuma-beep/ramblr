package com.trevornk.ramblr

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME

/**
 * Single source of truth for checking whether the unified Rhema Cadence keyboard
 * ([RhemaLatinIME]) is enabled or selected as default, plus one-time cleanup of the
 * retired legacy voice-keyboard theme preference.
 */
object RhemaKeyboardAvailability {
    const val LEGACY_KEYBOARD_THEME_KEY = "keyboard_theme"
    private const val PREFS_NAME = "ramblr"

    fun componentName(context: Context): ComponentName =
        ComponentName(context, RhemaLatinIME::class.java)

    fun isEnabled(context: Context): Boolean {
        val manager = context.getSystemService(InputMethodManager::class.java) ?: return false
        return manager.enabledInputMethodList.any {
            it.packageName == context.packageName && it.serviceName == RhemaLatinIME::class.java.name
        }
    }

    fun status(context: Context): VoiceKeyboardStatus {
        val defaultIme = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        )
        val isDefault = defaultIme != null && componentEquals(
            defaultIme,
            componentName(context).flattenToString(),
        )
        return resolveVoiceKeyboardStatus(isEnabled = isEnabled(context), isDefault = isDefault)
    }

    fun migrateLegacyPrefsIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(LEGACY_KEYBOARD_THEME_KEY)) {
            prefs.edit().remove(LEGACY_KEYBOARD_THEME_KEY).apply()
        }
    }
}
