package com.trevornk.ramblr

import android.content.Context
import com.yeshua.rhemacadence.keyboard.KeyboardAiPolishBridgeRegistry
import com.yeshua.rhemacadence.keyboard.PolishMode
import com.yeshua.rhemacadence.keyboard.PolishResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class KeyboardAiPolishAdapterTest {

    private class FakeEnv(
        var chain: ProviderChain = ProviderChain(emptyList()),
        var cloudCleanupEnabled: Boolean = true,
        var allowLocalFallback: Boolean = true,
        var selectedLocalModel: Model = MUMBLE_CLEANUP_Q4_0_MODEL,
        var localModelPath: String? = null,
        var vocabulary: List<String> = emptyList(),
        var vaultKeys: Map<String, String> = emptyMap(),
        var entryKeys: Map<String, String> = emptyMap(),
        var legacyKeys: Map<ProviderKind, String> = emptyMap(),
    ) : KeyboardAiPolishAdapter.Environment {
        override fun loadChain(): ProviderChain = chain
        override fun isCloudCleanupEnabled(): Boolean = cloudCleanupEnabled
        override fun allowLocalFallback(): Boolean = allowLocalFallback
        override fun selectedLocalModel(): Model = selectedLocalModel
        override fun localModelPath(model: Model): String? = localModelPath
        override fun localSystemPrompt(model: Model): String = LocalCleanupProvider.systemPromptFor(model)
        override fun vocabularyTerms(): List<String> = vocabulary
        override fun vaultCredential(vaultKeyId: String): String = vaultKeys[vaultKeyId].orEmpty()
        override fun entryCredential(entryId: String): String = entryKeys[entryId].orEmpty()
        override fun legacyCredential(kind: ProviderKind): String = legacyKeys[kind].orEmpty()
        override fun temperatureCacheContext(): Context? = null
    }

    private fun openAiOkJson(content: String): String =
        """{"choices":[{"message":{"content":${org.json.JSONObject.quote(content)}}}]}"""

    @Test
    fun `isAvailable matrix supports local-only without auto post-processing, respects CloudFeatureToggle, and rejects unconfigured setups`() {
        // 1. Local model installed ONLY (even with empty chain & cloud off — independent of use_post_processing)
        val localOnlyEnv = FakeEnv(
            chain = ProviderChain(emptyList()),
            cloudCleanupEnabled = false,
            localModelPath = "/models/mumble.gguf",
        )
        val localOnlyAdapter = KeyboardAiPolishAdapter(localOnlyEnv)
        assertTrue(localOnlyAdapter.isAvailable())
        val localPlan = localOnlyAdapter.resolvePlan()
        assertEquals(listOf(CleanupStepGroup.LOCAL_LLM), localPlan.waterfall.steps.map { it.group })

        // 2. Cloud configured with key + CloudFeatureToggle ON + no local model
        val openAiEntry = ProviderChainEntry(kind = ProviderKind.OPENAI, model = "gpt-4o-mini", id = "e1")
        val cloudOnlyEnv = FakeEnv(
            chain = ProviderChain(listOf(openAiEntry)),
            cloudCleanupEnabled = true,
            localModelPath = null,
            entryKeys = mapOf("e1" to "sk-test-valid"),
        )
        val cloudOnlyAdapter = KeyboardAiPolishAdapter(cloudOnlyEnv)
        assertTrue(cloudOnlyAdapter.isAvailable())
        assertEquals(listOf(CleanupStepGroup.OPENAI_DIRECT), cloudOnlyAdapter.resolvePlan().waterfall.steps.map { it.group })

        // 3. Cloud configured with key + CloudFeatureToggle OFF + no local model -> strictly unavailable (no cloud egress!)
        val cloudBlockedEnv = FakeEnv(
            chain = ProviderChain(listOf(openAiEntry)),
            cloudCleanupEnabled = false,
            localModelPath = null,
            entryKeys = mapOf("e1" to "sk-test-valid"),
        )
        val cloudBlockedAdapter = KeyboardAiPolishAdapter(cloudBlockedEnv)
        assertFalse(cloudBlockedAdapter.isAvailable())
        assertTrue(cloudBlockedAdapter.unavailableMessage().contains("Cloud cleanup is off"))

        // 4. Cloud configured with BLANK key + no local model -> unavailable
        val missingKeyEnv = FakeEnv(
            chain = ProviderChain(listOf(openAiEntry)),
            cloudCleanupEnabled = true,
            localModelPath = null,
            entryKeys = mapOf("e1" to "   "),
        )
        assertFalse(KeyboardAiPolishAdapter(missingKeyEnv).isAvailable())

        // 5. Neither local nor cloud configured -> unavailable with default setup message
        val emptyEnv = FakeEnv(
            chain = ProviderChain(emptyList()),
            cloudCleanupEnabled = true,
            localModelPath = null,
        )
        val emptyAdapter = KeyboardAiPolishAdapter(emptyEnv)
        assertFalse(emptyAdapter.isAvailable())
        assertEquals(KeyboardAiPolishBridgeRegistry.DEFAULT_UNAVAILABLE_MESSAGE, emptyAdapter.unavailableMessage())
    }

    @Test
    fun `polishText runs off caller thread, uses local-safe prompt without vocabulary interpolation, and applies VocabularyPostCorrector post-pass`() {
        val callerThreadName = Thread.currentThread().name
        val workerThreadRef = AtomicReference<String>()
        val capturedLocalPrompt = AtomicReference<String>()
        val warmedPaths = mutableListOf<String>()

        val env = FakeEnv(
            chain = ProviderChain(emptyList()),
            cloudCleanupEnabled = false,
            selectedLocalModel = MUMBLE_CLEANUP_Q4_0_MODEL,
            localModelPath = "/models/mumble.gguf",
            vocabulary = listOf("RhemaCadence"),
        )
        val fakeLocal = LocalInferenceEngine { systemPrompt, _, _, _, _ ->
            workerThreadRef.set(Thread.currentThread().name)
            capturedLocalPrompt.set(systemPrompt)
            // Return near-miss spelling so VocabularyPostCorrector fixes it in the post-pass
            LocalInferenceResult.Success("Welcome to RhemaCadense today.")
        }
        val adapter = KeyboardAiPolishAdapter(
            env = env,
            localInference = fakeLocal,
            warmUpFn = { warmedPaths.add(it) },
        )

        // warmUpIfAvailable must NOT run on construction — only on explicit call
        assertTrue(warmedPaths.isEmpty())
        adapter.warmUpIfAvailable()
        assertEquals(listOf("/models/mumble.gguf"), warmedPaths)

        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<PolishResult>()
        adapter.polishText(
            text = "welcome to remacadense today",
            mode = PolishMode.FIX,
            onStatus = {},
            onResult = {
                resultRef.set(it)
                latch.countDown()
            },
        )
        assertTrue(latch.await(5, TimeUnit.SECONDS))

        assertNotEquals("Execution MUST run off caller/UI thread", callerThreadName, workerThreadRef.get())
        assertEquals("kb-ai-polish", workerThreadRef.get())

        val expectedLocalPrompt = LocalCleanupProvider.systemPromptFor(MUMBLE_CLEANUP_Q4_0_MODEL)
        assertEquals(expectedLocalPrompt, capturedLocalPrompt.get())
        assertFalse(
            "Personal vocabulary MUST NOT be interpolated into local LLM prompt",
            capturedLocalPrompt.get().contains("RhemaCadence"),
        )

        val success = resultRef.get() as PolishResult.Success
        assertTrue(success.usedLocalModel)
        assertEquals("Welcome to RhemaCadence today.", success.polishedText)
    }

    @Test
    fun `mode routing sets fidelityGuard properly, reuses CleanupPersonas NATURAL for CLEAN, and keeps checkSafety active on FORMAL and CASUAL`() {
        val fixSpec = KeyboardAiPolishPrompts.specFor(PolishMode.FIX, listOf("Antigravity"))
        assertTrue(fixSpec.fidelityGuard)
        assertTrue(fixSpec.cloudPrompt.contains("Antigravity"))

        val cleanSpec = KeyboardAiPolishPrompts.specFor(PolishMode.CLEAN, emptyList())
        assertTrue(cleanSpec.fidelityGuard)
        assertTrue(
            cleanSpec.cloudPrompt.startsWith(
                PostProcessor.interpolateVocabulary(CleanupPersonas.NATURAL.prompt, emptyList()),
            ),
        )

        val formalSpec = KeyboardAiPolishPrompts.specFor(PolishMode.FORMAL, emptyList())
        assertFalse(formalSpec.fidelityGuard)

        val casualSpec = KeyboardAiPolishPrompts.specFor(PolishMode.CASUAL, emptyList())
        assertFalse(casualSpec.fidelityGuard)

        // End-to-end cloud test: FORMAL rewrites wording freely when safe, but checkSafety still rejects refusal/injection
        val openAiEntry = ProviderChainEntry(kind = ProviderKind.OPENAI, model = "gpt-4o-mini", id = "e1")
        val env = FakeEnv(
            chain = ProviderChain(listOf(openAiEntry)),
            cloudCleanupEnabled = true,
            allowLocalFallback = false,
            localModelPath = null,
            entryKeys = mapOf("e1" to "sk-test-valid"),
        )

        val safeTransport = CleanupHttpTransport { _, _, _, _, _, cb ->
            cb(CleanupHttpOutcome.Ok(openAiOkJson("Good afternoon, could you please send the report when convenient?")))
        }
        val safeAdapter = KeyboardAiPolishAdapter(env = env, transport = safeTransport)
        val okLatch = CountDownLatch(1)
        val okResult = AtomicReference<PolishResult>()
        safeAdapter.polishText("hey send me the report pls", PolishMode.FORMAL, {}, {
            okResult.set(it)
            okLatch.countDown()
        })
        assertTrue(okLatch.await(5, TimeUnit.SECONDS))
        val okSuccess = okResult.get() as PolishResult.Success
        assertFalse("Cloud step must report usedLocalModel = false", okSuccess.usedLocalModel)
        assertEquals("Good afternoon, could you please send the report when convenient?", okSuccess.polishedText)

        // Unsafe conversational AI refusal in FORMAL mode must STILL be caught by checkSafety
        val unsafeTransport = CleanupHttpTransport { _, _, _, _, _, cb ->
            cb(CleanupHttpOutcome.Ok(openAiOkJson("I'm sorry, as an AI language model I cannot assist with that request.")))
        }
        val unsafeAdapter = KeyboardAiPolishAdapter(env = env, transport = unsafeTransport)
        val failLatch = CountDownLatch(1)
        val failResult = AtomicReference<PolishResult>()
        unsafeAdapter.polishText("hey send me the report pls", PolishMode.FORMAL, {}, {
            failResult.set(it)
            failLatch.countDown()
        })
        assertTrue(failLatch.await(5, TimeUnit.SECONDS))
        assertTrue("checkSafety must reject conversational refusal even when fidelityGuard=false", failResult.get() is PolishResult.Failure)
    }

    @Test
    fun `cancel isolates keyboard AI Polish from voice dictation InFlightCall`() {
        val voiceDictationCall = InFlightCall().apply { beginWork() }
        val startedLatch = CountDownLatch(1)
        val resultLatch = CountDownLatch(1)
        val resultRef = AtomicReference<PolishResult>()

        val env = FakeEnv(
            chain = ProviderChain(emptyList()),
            cloudCleanupEnabled = false,
            localModelPath = "/models/mumble.gguf",
        )
        val slowLocal = LocalInferenceEngine { _, _, _, _, isCancelled ->
            startedLatch.countDown()
            val deadline = System.currentTimeMillis() + 3000L
            while (!isCancelled() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            if (isCancelled()) LocalInferenceResult.Cancelled else LocalInferenceResult.Success("too late")
        }
        val worker = Executors.newSingleThreadExecutor { r ->
            Thread(r, "kb-ai-polish").apply { isDaemon = true }
        }
        try {
            val adapter = KeyboardAiPolishAdapter(env = env, worker = worker, localInference = slowLocal)
            adapter.polishText("hello world", PolishMode.FIX, {}, {
                resultRef.set(it)
                resultLatch.countDown()
            })
            assertTrue(startedLatch.await(5, TimeUnit.SECONDS))

            adapter.cancel()
            assertTrue(resultLatch.await(5, TimeUnit.SECONDS))
            assertEquals(PolishResult.Cancelled, resultRef.get())
            assertFalse("Cancelling keyboard AI Polish must NEVER cancel voice dictation", voiceDictationCall.isCancelled)
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun `SHORTER mode routes to CleanupPersonas CONCISE prompt with fidelityGuard false while keeping checkSafety active`() {
        val shorterSpec = KeyboardAiPolishPrompts.specFor(PolishMode.SHORTER, listOf("RhemaCadence"))
        assertFalse(shorterSpec.fidelityGuard)
        assertTrue(
            shorterSpec.cloudPrompt.startsWith(
                PostProcessor.interpolateVocabulary(CleanupPersonas.CONCISE.prompt, listOf("RhemaCadence")),
            ),
        )

        val openAiEntry = ProviderChainEntry(kind = ProviderKind.OPENAI, model = "gpt-4o-mini", id = "e1")
        val env = FakeEnv(
            chain = ProviderChain(listOf(openAiEntry)),
            cloudCleanupEnabled = true,
            allowLocalFallback = false,
            localModelPath = null,
            entryKeys = mapOf("e1" to "sk-test-valid"),
        )

        val safeTransport = CleanupHttpTransport { _, _, _, _, _, cb ->
            cb(CleanupHttpOutcome.Ok(openAiOkJson("Please send the report.")))
        }
        val okLatch = CountDownLatch(1)
        val okResult = AtomicReference<PolishResult>()
        KeyboardAiPolishAdapter(env = env, transport = safeTransport).polishText(
            "Hey I was wondering if you could please send over the report whenever you have a chance",
            PolishMode.SHORTER,
            {},
            {
                okResult.set(it)
                okLatch.countDown()
            },
        )
        assertTrue(okLatch.await(5, TimeUnit.SECONDS))
        val success = okResult.get() as PolishResult.Success
        assertEquals("Please send the report.", success.polishedText)
        assertEquals("OpenAI", success.providerLabel)
        assertFalse(success.usedLocalModel)

        val refusalTransport = CleanupHttpTransport { _, _, _, _, _, cb ->
            cb(CleanupHttpOutcome.Ok(openAiOkJson("I'm sorry, as an AI language model I cannot help with that.")))
        }
        val failLatch = CountDownLatch(1)
        val failResult = AtomicReference<PolishResult>()
        KeyboardAiPolishAdapter(env = env, transport = refusalTransport).polishText(
            "Hey please shorten this",
            PolishMode.SHORTER,
            {},
            {
                failResult.set(it)
                failLatch.countDown()
            },
        )
        assertTrue(failLatch.await(5, TimeUnit.SECONDS))
        assertTrue("checkSafety must reject refusal in SHORTER mode", failResult.get() is PolishResult.Failure)
    }

    @Test
    fun `engineInfo matrix reports local-only, cloud-only, cloud plus local fallback, and unconfigured setups`() {
        // Local only
        val localInfo = KeyboardAiPolishAdapter(
            FakeEnv(
                chain = ProviderChain(emptyList()),
                cloudCleanupEnabled = false,
                localModelPath = "/models/mumble.gguf",
            ),
        ).engineInfo()
        assertTrue(localInfo.isAvailable)
        assertTrue(localInfo.isLocalOnly)
        assertFalse(localInfo.hasLocalFallback)
        assertEquals("On-device", localInfo.providerLabel)

        // Cloud only (Gemini)
        val geminiEntry = ProviderChainEntry(kind = ProviderKind.GEMINI, model = "gemini-2.5-flash", id = "g1")
        val cloudOnlyInfo = KeyboardAiPolishAdapter(
            FakeEnv(
                chain = ProviderChain(listOf(geminiEntry)),
                cloudCleanupEnabled = true,
                allowLocalFallback = false,
                localModelPath = null,
                entryKeys = mapOf("g1" to "gm-key"),
            ),
        ).engineInfo()
        assertTrue(cloudOnlyInfo.isAvailable)
        assertFalse(cloudOnlyInfo.isLocalOnly)
        assertFalse(cloudOnlyInfo.hasLocalFallback)
        assertEquals("Gemini", cloudOnlyInfo.providerLabel)

        // Cloud + On-device fallback (Anthropic + Local)
        val anthropicEntry = ProviderChainEntry(kind = ProviderKind.ANTHROPIC, model = "claude-haiku-4-5", id = "a1")
        val hybridInfo = KeyboardAiPolishAdapter(
            FakeEnv(
                chain = ProviderChain(listOf(anthropicEntry)),
                cloudCleanupEnabled = true,
                allowLocalFallback = true,
                localModelPath = "/models/mumble.gguf",
                entryKeys = mapOf("a1" to "sk-ant-key"),
            ),
        ).engineInfo()
        assertTrue(hybridInfo.isAvailable)
        assertFalse(hybridInfo.isLocalOnly)
        assertTrue(hybridInfo.hasLocalFallback)
        assertEquals("Anthropic + On-device", hybridInfo.providerLabel)

        // Unconfigured
        val unconfigured = KeyboardAiPolishAdapter(
            FakeEnv(chain = ProviderChain(emptyList()), cloudCleanupEnabled = true, localModelPath = null),
        ).engineInfo()
        assertFalse(unconfigured.isAvailable)
        assertEquals("Setup needed", unconfigured.providerLabel)
        assertNotNull(unconfigured.unavailableReason)
    }

    @Test
    fun `sanitizeFailureMessage maps offline, DNS, and network errors to No internet connection`() {
        val networkErrors = listOf(
            "java.net.UnknownHostException: api.openai.com",
            "Unable to resolve host \"api.openai.com\": No address associated with hostname",
            "Network is unreachable",
            "Failed to connect to api.anthropic.com/1.2.3.4:443",
            "Connection refused",
            "java.net.ConnectException: failed",
            "Device is offline",
        )
        for (err in networkErrors) {
            assertEquals(
                "Error '$err' should sanitize to No internet connection",
                "No internet connection",
                KeyboardAiPolishPrompts.sanitizeFailureMessage(err),
            )
        }
    }
}
