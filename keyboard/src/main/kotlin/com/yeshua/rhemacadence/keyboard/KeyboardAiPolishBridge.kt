// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

/**
 * Strict one-way `:keyboard` bridge contract for 1-tap Keyboard AI Polish.
 * `:app` registers its concrete adapter at process startup via [KeyboardAiPolishBridgeRegistry];
 * `:keyboard` never imports or references `:app`.
 */
enum class PolishMode {
    FIX,
    CLEAN,
    FORMAL,
    CASUAL,
}

sealed class PolishResult {
    data class Success(
        val polishedText: String,
        val usedLocalModel: Boolean,
    ) : PolishResult()

    data class Failure(
        val userMessage: String,
    ) : PolishResult()

    object Cancelled : PolishResult()
}

interface KeyboardAiPolishBridge {
    fun isAvailable(): Boolean
    fun unavailableMessage(): String
    fun warmUpIfAvailable() {}
    fun polishText(
        text: String,
        mode: PolishMode,
        onStatus: (String) -> Unit,
        onResult: (PolishResult) -> Unit,
    )
    fun cancel()
}

object KeyboardAiPolishBridgeRegistry {
    const val DEFAULT_UNAVAILABLE_MESSAGE = "Set up an on-device model or cloud key in Settings"

    val NO_OP: KeyboardAiPolishBridge = object : KeyboardAiPolishBridge {
        override fun isAvailable(): Boolean = false
        override fun unavailableMessage(): String = DEFAULT_UNAVAILABLE_MESSAGE
        override fun polishText(
            text: String,
            mode: PolishMode,
            onStatus: (String) -> Unit,
            onResult: (PolishResult) -> Unit,
        ) {
            onResult(PolishResult.Failure(DEFAULT_UNAVAILABLE_MESSAGE))
        }

        override fun cancel() {}
    }

    @Volatile
    private var bridge: KeyboardAiPolishBridge = NO_OP

    @JvmStatic
    fun get(): KeyboardAiPolishBridge = bridge

    @JvmStatic
    fun register(instance: KeyboardAiPolishBridge) {
        bridge = instance
    }

    @JvmStatic
    fun resetForTest() {
        bridge = NO_OP
    }
}
