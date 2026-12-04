// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.trevornk.ramblr

import android.content.Context
import com.yeshua.rhemacadence.keyboard.AiPolishEngineInfo
import com.yeshua.rhemacadence.keyboard.KeyboardAiPolishBridge
import com.yeshua.rhemacadence.keyboard.KeyboardAiPolishBridgeRegistry
import com.yeshua.rhemacadence.keyboard.PolishMode
import com.yeshua.rhemacadence.keyboard.PolishResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure, unit-testable on-demand waterfall planner for 1-tap Keyboard AI Polish.
 *
 * Explicitly independent of automatic post-dictation cleanup (`use_post_processing`): tapping
 * AI Polish in the keyboard constructs a valid step list from an installed on-device cleanup
 * model and/or enabled cloud cleanup entries with non-blank credentials, strictly honoring
 * [CloudFeatureToggle.cleanupEnabled] so disabled cloud egress is never used.
 */
internal object KeyboardAiPolishPlanner {
    data class Plan(
        val waterfall: CleanupWaterfall,
        val unavailableMessage: String? = null,
    ) {
        val isAvailable: Boolean get() = waterfall.steps.isNotEmpty()
    }

    fun resolve(
        chain: ProviderChain,
        cloudCleanupEnabled: Boolean,
        allowLocalFallback: Boolean,
        localModelPath: String?,
        localModelArchive: String,
        hasCloudCredential: (CleanupStep) -> Boolean,
    ): Plan {
        val localAvailable = !localModelPath.isNullOrBlank()
        val allSteps = ProviderChainRuntime.cleanupWaterfallFor(chain).steps

        val runnableCloudSteps = if (cloudCleanupEnabled) {
            allSteps.filter { it.group != CleanupStepGroup.LOCAL_LLM && hasCloudCredential(it) }
        } else {
            emptyList()
        }

        val steps = mutableListOf<CleanupStep>()
        for (step in allSteps) {
            if (step.group == CleanupStepGroup.LOCAL_LLM) {
                if (localAvailable && (allowLocalFallback || runnableCloudSteps.isEmpty())) {
                    steps.add(step)
                }
            } else if (cloudCleanupEnabled && hasCloudCredential(step)) {
                steps.add(step)
            }
        }

        if (localAvailable && steps.none { it.group == CleanupStepGroup.LOCAL_LLM }) {
            if (allowLocalFallback || steps.isEmpty()) {
                steps.add(
                    CleanupStep(
                        group = CleanupStepGroup.LOCAL_LLM,
                        model = localModelArchive,
                    ),
                )
            }
        }

        if (steps.isEmpty()) {
            val cloudGateBlocked = !cloudCleanupEnabled &&
                allSteps.any { it.group != CleanupStepGroup.LOCAL_LLM && hasCloudCredential(it) }
            val message = if (cloudGateBlocked) {
                "Cloud cleanup is off and no on-device model is installed"
            } else {
                KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE
            }
            return Plan(CleanupWaterfall(emptyList()), message)
        }

        return Plan(CleanupWaterfall(steps), null)
    }
}

/**
 * Pure prompt & guard router for each [PolishMode].
 *
 * - [PolishMode.FIX]: concise grammar, spelling, and punctuation fixes preserving exact wording/tone
 *   (`fidelityGuard = true`).
 * - [PolishMode.CLEAN]: reuses [CleanupPersonas.NATURAL.prompt] (`fidelityGuard = true`).
 * - [PolishMode.FORMAL]: clear, polite professional tone preserving meaning without inventing facts
 *   (`fidelityGuard = false`; `CloudCleanupFidelityGuard.checkSafety` still runs in the executor).
 * - [PolishMode.CASUAL]: natural relaxed phrasing preserving meaning
 *   (`fidelityGuard = false`; `CloudCleanupFidelityGuard.checkSafety` still runs in the executor).
 *
 * On-device llama.cpp steps ALWAYS receive [LocalCleanupProvider.systemPromptFor] (never
 * interpolated with personal vocabulary); personal vocabulary is applied strictly post-pass via
 * `localVocabulary` / `VocabularyPostCorrector`.
 */
internal object KeyboardAiPolishPrompts {
    const val FIX_PROMPT =
        "Fix spelling, grammar, capitalization, and punctuation in the user's text while keeping their exact wording, tone, and meaning. " +
            PostProcessor.VOCABULARY_PLACEHOLDER +
            " Return only the corrected text with no commentary or quotes."

    const val FORMAL_PROMPT =
        "Rewrite the user's text in a clear, polite, professional tone while preserving the exact meaning and facts. " +
            "Do not invent facts or answer questions in the text. " +
            PostProcessor.VOCABULARY_PLACEHOLDER +
            " Return only the rewritten text with no commentary or quotes."

    const val CASUAL_PROMPT =
        "Rewrite the user's text in natural, relaxed, conversational phrasing while preserving the exact meaning. " +
            "Do not invent facts or answer questions in the text. " +
            PostProcessor.VOCABULARY_PLACEHOLDER +
            " Return only the rewritten text with no commentary or quotes."

    data class Spec(
        val cloudPrompt: String,
        val fidelityGuard: Boolean,
    )

    fun specFor(mode: PolishMode, vocabulary: List<String>): Spec {
        val rawPrompt = when (mode) {
            PolishMode.FIX -> FIX_PROMPT
            PolishMode.CLEAN -> CleanupPersonas.NATURAL.prompt
            PolishMode.SHORTER -> CleanupPersonas.CONCISE.prompt
            PolishMode.FORMAL -> FORMAL_PROMPT
            PolishMode.CASUAL -> CASUAL_PROMPT
        }
        val fidelityGuard = when (mode) {
            PolishMode.FIX, PolishMode.CLEAN -> true
            PolishMode.SHORTER, PolishMode.FORMAL, PolishMode.CASUAL -> false
        }
        val cloudPrompt = PostProcessor.withKeepLanguage(
            PostProcessor.interpolateVocabulary(rawPrompt, vocabulary),
        )
        return Spec(cloudPrompt = cloudPrompt, fidelityGuard = fidelityGuard)
    }

    fun sanitizeFailureMessage(rawError: String?): String {
        val msg = rawError?.lowercase().orEmpty()
        return when {
            msg.contains("unknownhost") ||
                msg.contains("unable to resolve host") ||
                msg.contains("no address associated") ||
                msg.contains("network is unreachable") ||
                msg.contains("failed to connect") ||
                msg.contains("connection refused") ||
                msg.contains("connectexception") ||
                msg.contains("offline") ->
                "No internet connection"
            msg.contains("timeout") || msg.contains("timed out") || msg.contains("budget") ->
                "AI Polish timed out"
            msg.contains("rejected") ->
                "Could not polish safely"
            msg.contains("401") || msg.contains("403") || msg.contains("unauthorized") || msg.contains("api key") ->
                "Check your AI API key in Settings"
            msg.contains("429") || msg.contains("rate limit") || msg.contains("quota") ->
                "AI provider is busy — try again"
            else -> "AI Polish failed"
        }
    }
}

/**
 * `:app` concrete adapter implementing `:keyboard`'s [KeyboardAiPolishBridge].
 *
 * Isolation guarantees:
 * - Runs on its own dedicated single-thread daemon [ExecutorService] (`"kb-ai-polish"`), never
 *   blocking the IME UI thread.
 * - Owns a dedicated [CleanupWaterfallCursor] and per-request [InFlightCall], 100% isolated from
 *   voice dictation.
 * - Zero logging of user text, prompts, polished output, or API keys.
 */
class KeyboardAiPolishAdapter internal constructor(
    private val env: Environment,
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kb-ai-polish").apply { isDaemon = true }
    },
    private val transport: CleanupHttpTransport = RealCleanupHttpTransport,
    private val localInference: LocalInferenceEngine = RealLocalInferenceEngine,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val warmUpFn: (String) -> Unit = { path -> LocalCleanupModelHolder.warmUpAsync(path) },
) : KeyboardAiPolishBridge {

    internal interface Environment {
        fun loadChain(): ProviderChain
        fun isCloudCleanupEnabled(): Boolean
        fun allowLocalFallback(): Boolean
        fun selectedLocalModel(): Model
        fun localModelPath(model: Model): String?
        fun localSystemPrompt(model: Model): String
        fun vocabularyTerms(): List<String>
        fun vaultCredential(vaultKeyId: String): String
        fun entryCredential(entryId: String): String
        fun legacyCredential(kind: ProviderKind): String
        fun temperatureCacheContext(): Context?
    }

    constructor(context: Context) : this(AndroidEnvironment(context.applicationContext))

    private val cursor = CleanupWaterfallCursor()
    private val lastWaterfallSignature = AtomicReference<String?>(null)
    private val activeCall = AtomicReference<InFlightCall?>(null)

    override fun isAvailable(): Boolean = resolvePlan().isAvailable

    override fun unavailableMessage(): String =
        resolvePlan().unavailableMessage ?: KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE

    override fun engineInfo(): AiPolishEngineInfo {
        val plan = resolvePlan()
        if (!plan.isAvailable) {
            return AiPolishEngineInfo(
                isAvailable = false,
                providerLabel = "Setup needed",
                isLocalOnly = false,
                hasLocalFallback = false,
                unavailableReason = plan.unavailableMessage
                    ?: KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE,
            )
        }
        val steps = plan.waterfall.steps
        val hasLocal = steps.any { it.group == CleanupStepGroup.LOCAL_LLM }
        val firstCloud = steps.firstOrNull { it.group != CleanupStepGroup.LOCAL_LLM }
        val isLocalOnly = firstCloud == null && hasLocal
        val hasLocalFallback = firstCloud != null && hasLocal
        val label = when {
            isLocalOnly -> "On-device"
            firstCloud != null && hasLocal -> "${providerLabelFor(firstCloud.group)} + On-device"
            firstCloud != null -> providerLabelFor(firstCloud.group)
            else -> "On-device"
        }
        return AiPolishEngineInfo(
            isAvailable = true,
            providerLabel = label,
            isLocalOnly = isLocalOnly,
            hasLocalFallback = hasLocalFallback,
            unavailableReason = null,
        )
    }

    fun onNetworkChanged() {
        cursor.reset()
    }

    override fun warmUpIfAvailable() {
        val model = env.selectedLocalModel()
        val path = env.localModelPath(model)?.takeIf { it.isNotBlank() } ?: return
        warmUpFn(path)
    }

    override fun polishText(
        text: String,
        mode: PolishMode,
        onStatus: (String) -> Unit,
        onResult: (PolishResult) -> Unit,
    ) {
        val call = InFlightCall()
        activeCall.getAndSet(call)?.cancel()

        val plan = resolvePlan()
        if (!plan.isAvailable) {
            activeCall.compareAndSet(call, null)
            onResult(
                PolishResult.Failure(
                    plan.unavailableMessage ?: KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE,
                ),
            )
            return
        }

        val signature = cleanupWaterfallSignature(plan.waterfall)
        if (lastWaterfallSignature.getAndSet(signature) != signature) {
            cursor.reset()
        }

        val localModel = env.selectedLocalModel()
        val localModelPath = env.localModelPath(localModel)
        // On-device prompt safety: always use LocalCleanupProvider's model-safe prompt without
        // personal vocabulary interpolation; VocabularyPostCorrector applies vocabulary post-pass.
        val localPrompt = env.localSystemPrompt(localModel)
        val vocabulary = env.vocabularyTerms()
        val promptSpec = KeyboardAiPolishPrompts.specFor(mode, vocabulary)

        worker.execute {
            if (call.isCancelled) {
                activeCall.compareAndSet(call, null)
                onResult(PolishResult.Cancelled)
                return@execute
            }

            try {
                CleanupWaterfallExecutor.execute(
                    text = text,
                    prompt = promptSpec.cloudPrompt,
                    waterfall = plan.waterfall,
                    cursor = cursor,
                    cancelHolder = call,
                    credentialLookup = { slot ->
                        env.legacyCredential(ProviderChainRuntime.providerKindForCleanupSlot(slot))
                    },
                    entryCredentialLookup = { entryId -> env.entryCredential(entryId) },
                    vaultCredentialLookup = { vaultKeyId -> env.vaultCredential(vaultKeyId) },
                    transport = transport,
                    localInference = localInference,
                    localModelPath = { localModelPath },
                    localPrompt = localPrompt,
                    localVocabulary = vocabulary,
                    vocabularyTerms = vocabulary,
                    nowMs = nowMs,
                    benchmarkContext = null,
                    temperatureCacheContext = env.temperatureCacheContext(),
                    benchmarkCorrelationId = null,
                    fidelityGuard = promptSpec.fidelityGuard,
                    onStageStatus = { status ->
                        if (!call.isCancelled) {
                            onStatus(status)
                        }
                    },
                ) { result ->
                    activeCall.compareAndSet(call, null)
                    val polished = result.text?.trim()
                    when {
                        call.isCancelled || result.error.equals("Cleanup cancelled", ignoreCase = true) -> {
                            onResult(PolishResult.Cancelled)
                        }
                        !polished.isNullOrEmpty() -> {
                            val winningIndex = cursor.startIndex(nowMs())
                            val winningStep = plan.waterfall.steps.getOrNull(winningIndex)
                            val usedLocal = winningStep?.group == CleanupStepGroup.LOCAL_LLM
                            val label = winningStep?.let { providerLabelFor(it.group) }
                                ?: if (usedLocal) "On-device" else null
                            onResult(
                                PolishResult.Success(
                                    polishedText = polished,
                                    usedLocalModel = usedLocal,
                                    providerLabel = label,
                                ),
                            )
                        }
                        else -> {
                            onResult(
                                PolishResult.Failure(
                                    KeyboardAiPolishPrompts.sanitizeFailureMessage(result.error),
                                ),
                            )
                        }
                    }
                }
            } catch (_: Throwable) {
                activeCall.compareAndSet(call, null)
                if (call.isCancelled) {
                    onResult(PolishResult.Cancelled)
                } else {
                    onResult(PolishResult.Failure("AI Polish failed"))
                }
            }
        }
    }

    override fun cancel() {
        activeCall.getAndSet(null)?.cancel()
    }

    internal fun resolvePlan(): KeyboardAiPolishPlanner.Plan {
        val chain = env.loadChain()
        val localModel = env.selectedLocalModel()
        val localPath = env.localModelPath(localModel)
        return KeyboardAiPolishPlanner.resolve(
            chain = chain,
            cloudCleanupEnabled = env.isCloudCleanupEnabled(),
            allowLocalFallback = env.allowLocalFallback(),
            localModelPath = localPath,
            localModelArchive = localModel.archive,
            hasCloudCredential = { step -> resolveStepCredential(step).isNotBlank() },
        )
    }

    private fun resolveStepCredential(step: CleanupStep): String {
        if (!step.vaultKeyId.isNullOrBlank()) {
            val vaultKey = env.vaultCredential(step.vaultKeyId)
            if (vaultKey.isNotBlank()) return vaultKey
        }
        if (step.entryId.isNotBlank()) {
            val entryKey = env.entryCredential(step.entryId)
            if (entryKey.isNotBlank()) return entryKey
        }
        val slot = step.credentialSlot() ?: return ""
        return env.legacyCredential(ProviderChainRuntime.providerKindForCleanupSlot(slot))
    }

    companion object {
        internal fun providerLabelFor(group: CleanupStepGroup): String = when (group) {
            CleanupStepGroup.LOCAL_LLM -> "On-device"
            CleanupStepGroup.OPENAI_DIRECT -> "OpenAI"
            CleanupStepGroup.GEMINI_DIRECT -> "Gemini"
            CleanupStepGroup.ANTHROPIC_DIRECT -> "Anthropic"
            CleanupStepGroup.OMNIROUTE -> "OmniRoute"
        }
    }

    private class AndroidEnvironment(private val appContext: Context) : Environment {
        override fun loadChain(): ProviderChain = ProviderChainStore.load(appContext)

        override fun isCloudCleanupEnabled(): Boolean = CloudFeatureToggle.cleanupEnabled(appContext)

        override fun allowLocalFallback(): Boolean = DictationModeToggle.allowLocalFallback(appContext)

        override fun selectedLocalModel(): Model = LocalCleanupProvider.selectedModel(appContext)

        override fun localModelPath(model: Model): String? =
            ModelDownloader.localCleanupModelFile(appContext, model)?.absolutePath

        override fun localSystemPrompt(model: Model): String =
            if (model.localSystemPrompt != null) {
                LocalCleanupProvider.selectedSystemPrompt(appContext)
            } else {
                LocalCleanupProvider.systemPromptFor(model)
            }

        override fun vocabularyTerms(): List<String> {
            val raw = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_VOCABULARY_TERMS, VocabularyTerms.DEFAULT_SERIALIZED)
            return VocabularyTerms.parse(raw)
        }

        override fun vaultCredential(vaultKeyId: String): String =
            ApiKeyVaultStore.resolveSecret(appContext, vaultKeyId)

        override fun entryCredential(entryId: String): String =
            ProviderCredentialStore.get(appContext, entryId)

        override fun legacyCredential(kind: ProviderKind): String =
            ProviderCredentialStore.getLegacyByKind(appContext, kind)

        override fun temperatureCacheContext(): Context = appContext

        private companion object {
            const val PREFS_NAME = "ramblr"
            const val KEY_VOCABULARY_TERMS = "custom_vocabulary_terms"
        }
    }
}
