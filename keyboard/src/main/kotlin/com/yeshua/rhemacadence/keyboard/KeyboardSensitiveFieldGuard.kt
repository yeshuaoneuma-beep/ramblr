// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Fail-closed guard identifying sensitive text editors (passwords, PINs, OTP/2FA/CVV fields, and
 * no-personalized-learning / incognito fields) where Keyboard AI Polish MUST refuse before touching
 * the [android.view.inputmethod.InputConnection].
 */
object KeyboardSensitiveFieldGuard {

    private val SENSITIVE_HINT_REGEX = Regex(
        pattern = """\b(?:otp|passcode|pin|one[- ]?time[- ]?(?:code|password)|verification\s+code|2fa|mfa|cvv|cvc|(?:credit|debit)\s+card|card\s+number|security\s+code)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    @JvmStatic
    fun isSensitiveEditor(editorInfo: EditorInfo?): Boolean {
        // Fail closed when EditorInfo is missing.
        if (editorInfo == null) return true

        if ((editorInfo.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) {
            return true
        }

        val inputType = editorInfo.inputType
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        if (inputClass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                )
        ) {
            return true
        }

        if (inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) {
            return true
        }

        if (matchesSensitiveMetadata(editorInfo.hintText) || matchesSensitiveMetadata(editorInfo.label)) {
            return true
        }

        return false
    }

    internal fun matchesSensitiveMetadata(value: CharSequence?): Boolean {
        if (value.isNullOrBlank()) return false
        return SENSITIVE_HINT_REGEX.containsMatchIn(value)
    }
}
