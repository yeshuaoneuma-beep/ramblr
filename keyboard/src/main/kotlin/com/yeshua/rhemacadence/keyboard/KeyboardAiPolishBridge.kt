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
    CONFIDENT,
    WARM,
}

enum class WritingSuggestionCategory {
    CORRECTNESS,
    CLARITY,
    PUNCTUATION,
    TONE,
}

data class WritingSuggestion(
    val id: String,
    val startOffset: Int,
    val endOffset: Int,
    val originalText: String,
    val replacementText: String,
    val category: WritingSuggestionCategory,
    val reason: String,
)

sealed class WritingReviewResult {
    data class Success(
        val sourceText: String,
        val suggestions: List<WritingSuggestion>,
        val usedLocalModel: Boolean,
        val providerLabel: String? = null,
    ) : WritingReviewResult()

    data class Failure(
        val userMessage: String,
    ) : WritingReviewResult()

    object Cancelled : WritingReviewResult()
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

    fun isStructuredReviewAvailable(): Boolean = isAvailable() && !engineInfo().isLocalOnly

    fun reviewText(
        text: String,
        localeTag: String?,
        isBackground: Boolean = false,
        onStatus: (String) -> Unit,
        onComplete: (WritingReviewResult) -> Unit,
    ) {
        if (!isAvailable()) {
            onComplete(WritingReviewResult.Failure(unavailableMessage()))
        } else {
            onComplete(WritingReviewResult.Failure("Span-by-span review requires a cloud AI provider"))
        }
    }

    fun cancelIdleReview() {}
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
