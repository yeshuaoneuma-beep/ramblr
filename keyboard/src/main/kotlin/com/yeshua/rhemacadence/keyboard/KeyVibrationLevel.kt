// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

/**
 * 4-level tactile key-press vibration intensities (Off / Light / Medium / Strong)
 * with monotonic duration (ms) and VibrationEffect amplitude (0..255) mappings.
 */
enum class KeyVibrationLevel(
    val key: String,
    val label: String,
    val keyPressDurationMs: Long,
    val keyPressAmplitude: Int,
    val longPressDurationMs: Long,
    val longPressAmplitude: Int,
    val gestureDurationMs: Long,
    val gestureAmplitude: Int,
) {
    OFF("off", "Off", 0L, 0, 0L, 0, 0L, 0),
    LIGHT("light", "Light", 8L, 65, 14L, 105, 5L, 45),
    MEDIUM("medium", "Medium", 14L, 155, 24L, 200, 8L, 105),
    STRONG("strong", "Strong", 22L, 255, 34L, 255, 12L, 185);

    companion object {
        @JvmStatic
        fun fromKey(key: String?): KeyVibrationLevel =
            entries.firstOrNull { it.key == key } ?: OFF

        @JvmStatic
        fun fromLegacyBoolean(enabled: Boolean): KeyVibrationLevel =
            if (enabled) MEDIUM else OFF
    }
}
