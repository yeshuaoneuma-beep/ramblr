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
    SHORTER,
    FORMAL,
    CASUAL,
}

data class AiPolishEngineInfo(
    val isAvailable: Boolean,
    val providerLabel: String,
    val isLocalOnly: Boolean = false,
    val hasLocalFallback: Boolean = false,
    val unavailableReason: String? = null,
)

sealed class PolishResult {
    data class Success(
        val polishedText: String,
        val usedLocalModel: Boolean,
        val providerLabel: String? = null,
    ) : PolishResult()

    data class Failure(
        val userMessage: String,
    ) : PolishResult()

    object Cancelled : PolishResult()
}

interface KeyboardAiPolishBridge {
    fun isAvailable(): Boolean
    fun unavailableMessage(): String
    fun engineInfo(): AiPolishEngineInfo = if (isAvailable()) {
        AiPolishEngineInfo(
            isAvailable = true,
            providerLabel = "AI ready",
        )
    } else {
        AiPolishEngineInfo(
            isAvailable = false,
            providerLabel = "Setup needed",
            unavailableReason = unavailableMessage(),
        )
    }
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
