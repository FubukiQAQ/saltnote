package com.saltnote.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.ConnectivityTestResultDto
import com.saltnote.bridge.DiscoveredModelDto
import com.saltnote.bridge.EmbeddingSyncReportDto
import com.saltnote.bridge.LocalUiPrefsDto
import com.saltnote.bridge.ModelDiscoveryResultDto
import com.saltnote.bridge.ProviderConfigDto
import com.saltnote.bridge.RouterConfigDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.SecretVault
import com.saltnote.bridge.WorkflowRunStatus
import com.saltnote.bridge.openSaltNoteClient
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV071BetaStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.screens.SettingsRadioOptionRow
import com.saltnote.ui.screens.SettingsScreen
import com.saltnote.ui.screens.SettingsSelectOption
import com.saltnote.ui.screens.SettingsSelectRow
import com.saltnote.ui.screens.SettingsSelectSection
import com.saltnote.ui.screens.SettingsSwitchRow
import com.saltnote.ui.state.AddProviderDraft
import com.saltnote.ui.state.ModelDiscoveryState
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.ProviderConnectionGroup
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.SettingsCategory
import com.saltnote.ui.state.SettingsState
import com.saltnote.ui.state.generateProviderApiKeyRef
import com.saltnote.ui.state.groupProvidersIntoConnections
import com.saltnote.ui.theme.SaltNoteTheme
import com.saltnote.ui.theme.SaltTheme
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalTestApi::class)
class SettingsV071RegressionTest {
    private val strings = stringsFor(AppLanguage.En)
    private val categories = strings.v05BetaStrings
    private val labels = strings.v071BetaStrings

    @Test
    fun configSecretLanguageAndLocalPrefFailuresPreserveRetryableDrafts() = withWorkflowVault { vault ->
        val secrets = RecordingSecrets()
        vault.openWithSecrets(secrets).use { native ->
            val original = native.getRouterConfig()
            native.saveRouterConfig(original.copy(providers = original.providers.map {
                if (it.id == OPENAI_ID) it.copy(apiKeyRef = "") else it
            }))
            val initialPrefs = native.getUiPrefs()
            native.saveUiPrefs(initialPrefs)
            val wrapped = RecordingClient(native)

            vault.withState(wrapped) {
                awaitState { routerConfig != null }
                val routerFile = routerFile(native.vaultPath)
                val prefsFile = File(native.vaultPath, ".saltnote/local/ui_prefs.json")
                val originalRouter = routerFile.readText()
                val originalPrefs = prefsFile.readText()
                val groupId = onAppThread { settingsState.connectionFor(OPENAI_ID).groupId }
                val draftUrl = "https://retry.example.invalid/v1"
                val keyRef = onAppThread {
                    val ollama = settingsState.connectionFor(OLLAMA_ID)
                    settingsState.setSecretDraft(ollama.groupId, "local-draft")
                    val ollamaRef = settingsState.connectionFor(OLLAMA_ID).apiKeyRef
                    assertTrue(ollamaRef.startsWith("vault://provider_"), "Authenticated Ollama should allocate a unique ref: $ollamaRef")
                    settingsState.setSecretDraft(ollama.groupId, "")
                    assertEquals("", settingsState.connectionFor(OLLAMA_ID).apiKeyRef)
                    settingsState.discardAiChanges()

                    settingsState.updateConnection(groupId) { it.copy(baseUrl = draftUrl) }
                    settingsState.setSecretDraft(groupId, "first-key")
                    settingsState.connectionFor(OPENAI_ID).apiKeyRef
                }
                assertTrue(keyRef.startsWith("vault://provider_openai_"), "Expected unique ref, got $keyRef")

                // Secret-first persistence: if router.json write fails after the fresh key is stored,
                // router.json stays untouched, aiSaveError is shown, and retry persists the config without losing the key.
                wrapped.failRouterSave = true
                assertFalse(saveAiAndWait())
                assertEquals(originalRouter, routerFile.readText())
                assertEquals(1, secrets.writeAttempts.get())
                assertEquals("first-key", secrets.getSecret(keyRef))
                onAppThread {
                    assertNotNull(settingsState.aiSaveError)
                    assertTrue(settingsState.hasUnsavedAiChanges)
                    assertEquals(draftUrl, settingsState.connectionFor(OPENAI_ID).baseUrl)
                    assertEquals(keyRef, settingsState.connectionFor(OPENAI_ID).apiKeyRef)
                    assertNull(settingsState.secretDrafts[groupId])
                }

                wrapped.failRouterSave = false
                assertTrue(saveAiAndWait())
                assertEquals(draftUrl, readRouter(native.vaultPath).provider(OPENAI_ID).baseUrl)
                assertEquals(keyRef, readRouter(native.vaultPath).provider(OPENAI_ID).apiKeyRef)
                assertEquals("first-key", secrets.getSecret(keyRef))
                onAppThread {
                    assertFalse(settingsState.hasUnsavedAiChanges)
                    assertNull(settingsState.aiSaveError)
                    assertNull(settingsState.secretDrafts[groupId])
                }

                val routerAfterAiSave = routerFile.readText()
                val standaloneEpoch = onAppThread { routerSecretEpoch }
                secrets.failSecretPut = true
                onAppThread {
                    settingsState.setSecretDraft(groupId, "standalone-key")
                    saveConnectionSecret(groupId, keyRef, settingsState.secretDrafts.getValue(groupId))
                }
                awaitState { settingsState.secretSaveErrors[groupId] != null }
                onAppThread {
                    assertEquals("standalone-key", settingsState.secretDrafts[groupId])
                    assertEquals(standaloneEpoch, routerSecretEpoch)
                }
                assertEquals("first-key", secrets.getSecret(keyRef))

                secrets.failSecretPut = false
                onAppThread { saveConnectionSecret(groupId, keyRef, settingsState.secretDrafts.getValue(groupId)) }
                awaitState { settingsState.savingSecretGroupIds[groupId] != true }
                onAppThread {
                    assertEquals(standaloneEpoch + 1, routerSecretEpoch)
                    assertNull(settingsState.secretDrafts[groupId])
                    assertNull(settingsState.secretSaveErrors[groupId])
                }
                assertEquals("standalone-key", secrets.getSecret(keyRef))
                assertEquals(routerAfterAiSave, routerFile.readText())

                // If writing the replacement key fails, router.json MUST NOT be updated to activate the new endpoint.
                val combinedEpoch = onAppThread { routerSecretEpoch }
                val secondUrl = "https://config-saved.example.invalid/v1"
                secrets.failSecretPut = true
                val secondKeyRef = onAppThread {
                    settingsState.updateConnection(groupId) { it.copy(baseUrl = secondUrl) }
                    assertEquals("", settingsState.connectionFor(OPENAI_ID).apiKeyRef)
                    settingsState.setSecretDraft(groupId, "combined-key")
                    settingsState.connectionFor(OPENAI_ID).apiKeyRef
                }
                assertNotEquals(keyRef, secondKeyRef)
                assertFalse(saveAiAndWait())
                assertEquals(draftUrl, readRouter(native.vaultPath).provider(OPENAI_ID).baseUrl)
                assertEquals(keyRef, readRouter(native.vaultPath).provider(OPENAI_ID).apiKeyRef)
                assertEquals("standalone-key", secrets.getSecret(keyRef))
                assertNull(secrets.getSecret(secondKeyRef))
                onAppThread {
                    assertEquals("combined-key", settingsState.secretDrafts[groupId])
                    assertNotNull(settingsState.secretSaveErrors[groupId])
                    assertNotNull(settingsState.aiSaveError)
                    assertEquals(combinedEpoch, routerSecretEpoch)
                }
                secrets.failSecretPut = false
                assertTrue(saveAiAndWait())
                assertEquals(secondUrl, readRouter(native.vaultPath).provider(OPENAI_ID).baseUrl)
                assertEquals(secondKeyRef, readRouter(native.vaultPath).provider(OPENAI_ID).apiKeyRef)
                assertEquals("combined-key", secrets.getSecret(secondKeyRef))
                onAppThread {
                    assertEquals(combinedEpoch + 1, routerSecretEpoch)
                    assertNull(settingsState.secretDrafts[groupId])
                    assertNull(settingsState.secretSaveErrors[groupId])
                    assertNull(settingsState.aiSaveError)
                    assertFalse(settingsState.hasUnsavedAiChanges)
                }

                val routerBeforeLanguage = routerFile.readText()
                wrapped.failRouterSave = true
                onAppThread {
                    updateLanguageSettings("ja", "en")
                    assertEquals("ja", uiLanguage)
                    assertEquals("en", aiOutputLanguage)
                }
                awaitState { settingsState.languageSaveError != null }
                assertEquals(routerBeforeLanguage, routerFile.readText())
                wrapped.failRouterSave = false
                onAppThread { retryLanguageSettingsSave() }
                awaitState { settingsState.languageSaveError == null }
                assertEquals("ja", readRouter(native.vaultPath).uiLanguage)
                assertEquals("en", readRouter(native.vaultPath).aiOutputLanguage)

                val autoPair = !initialPrefs.editorAutoPairDelimiters
                wrapped.failUiPrefsSave = true
                onAppThread {
                    setEditorAutoPairDelimiters(autoPair)
                    assertEquals(autoPair, editorAutoPairDelimiters)
                }
                awaitState { settingsState.uiPrefsSaveError != null }
                assertEquals(originalPrefs, prefsFile.readText())
                wrapped.failUiPrefsSave = false
                onAppThread { retryUiPrefsSave() }
                awaitState { settingsState.uiPrefsSaveError == null }
                assertEquals(
                    initialPrefs.copy(editorAutoPairDelimiters = autoPair),
                    Json.decodeFromString<LocalUiPrefsDto>(prefsFile.readText()),
                )
            }
        }
    }

    @Test
    fun crossCategoryIsolationReadOnlyTestingAndSavedConfigEmbeddingSync() = withWorkflowVault { vault ->
        SettingsMockServer().use { server ->
            val originalKey = "saved-test-key"
            val secrets = RecordingSecrets(mapOf("vault://openai_api_key" to originalKey))
            vault.openWithSecrets(secrets).use { native ->
                native.createPage(
                    "Vector sync fixture",
                    initialMarkdown = "# Photosynthesis\nPlants convert light into chemical energy.",
                )
                val original = native.getRouterConfig()
                native.saveRouterConfig(
                    original.copy(
                        embeddingModel = "legacy-embedding",
                        providers = original.providers.map {
                            when (it.id) {
                                OPENAI_ID -> it.copy(baseUrl = "${server.url}/v1")
                                OLLAMA_ID -> it.copy(baseUrl = "${server.url}/v1")
                                else -> it
                            }
                        },
                    ),
                )
                val wrapped = RecordingClient(native)

                vault.withState(wrapped) {
                    awaitState { routerConfig != null }
                    val path = native.vaultPath
                    val baseline = readRouter(path)
                    val openAi = baseline.provider(OPENAI_ID)
                    val aiDraftUrl = "https://draft.example.invalid/v1"
                    val whisperDraft = "http://127.0.0.1:18001"
                    val anthropic = onAppThread { settingsState.connectionFor(ANTHROPIC_ID) }
                    val routerWritesBeforeIntelligence = wrapped.routerWriteAttempts.get()
                    val aiDraft = onAppThread {
                        settingsState.selectedCategory = SettingsCategory.AiModels
                        settingsState.updateConnection(settingsState.connectionFor(OPENAI_ID).groupId) { it.copy(baseUrl = aiDraftUrl) }
                        settingsState.defaultTextId = OPENAI_ID
                        settingsState.localWhisperUrl = whisperDraft
                        settingsState.saltRelayEnabled = !baseline.saltRelayEnabled
                        settingsState.setSecretDraft(anthropic.groupId, "unsaved-anthropic-key")
                        settingsState.selectedCategory = SettingsCategory.Intelligence
                        settingsState.vaultGroundingEnabled = !baseline.vaultGroundingEnabled
                        settingsState.selectEmbeddingProvider(OPENAI_ID)
                        settingsState.flattenedProviders
                    }
                    assertTrue(saveIntelligenceAndWait())
                    assertEquals(
                        baseline.copy(
                            vaultGroundingEnabled = !baseline.vaultGroundingEnabled,
                            defaultEmbeddingProvider = OPENAI_ID,
                            embeddingModel = "",
                        ),
                        readRouter(path),
                    )
                    assertEquals(routerWritesBeforeIntelligence + 1, wrapped.routerWriteAttempts.get())
                    assertEquals(0, secrets.writeAttempts.get())
                    onAppThread {
                        assertTrue(settingsState.hasUnsavedAiChanges)
                        assertFalse(settingsState.hasUnsavedIntelligenceChanges)
                        assertEquals(aiDraft, settingsState.flattenedProviders)
                        assertEquals(OPENAI_ID, settingsState.defaultTextId)
                        assertEquals(whisperDraft, settingsState.localWhisperUrl)
                        assertEquals(!baseline.saltRelayEnabled, settingsState.saltRelayEnabled)
                        assertEquals("unsaved-anthropic-key", settingsState.secretDrafts[anthropic.groupId])
                        settingsState.discardAiChanges()
                    }
                    val savedRouter = routerFile(path).readText()
                    val routerWrites = wrapped.routerWriteAttempts.get()
                    val requestCount = server.requests.size
                    val unrelatedDraftUrl = "https://unrelated.example.invalid"
                    onAppThread {
                        settingsState.updateConnection(anthropic.groupId) { it.copy(baseUrl = unrelatedDraftUrl) }
                        settingsState.setSecretDraft(anthropic.groupId, "unrelated-key")
                        testProviderConnectivity(OPENAI_ID)
                    }
                    awaitState { testingProviderId == null && connectivityResults.value.containsKey(OPENAI_ID) }
                    onAppThread {
                        val result = connectivityResults.value.getValue(OPENAI_ID)
                        assertTrue(result.ok, result.message)
                        assertFalse(settingsState.isTestResultStale(OPENAI_ID))
                    }
                    assertEquals(requestCount + 1, server.requests.size)
                    assertEquals("/v1/chat/completions", server.requests.last().path)
                    assertEquals("Bearer $originalKey", server.requests.last().key)
                    assertEquals(savedRouter, routerFile(path).readText())
                    assertEquals(routerWrites, wrapped.routerWriteAttempts.get())
                    assertEquals(0, secrets.writeAttempts.get())
                    assertEquals(originalKey, secrets.getSecret(openAi.apiKeyRef))

                    val syncCalls = wrapped.embeddingSyncCalls.get()
                    val httpCalls = server.requests.size
                    onAppThread {
                        settingsState.selectEmbeddingProvider(OLLAMA_ID)
                        assertTrue(settingsState.hasUnsavedChangesAffectingEmbeddingSync)
                        syncVaultEmbeddings()
                        assertFalse(isSyncingEmbeddings)
                        settingsState.discardIntelligenceChanges()

                        val connection = settingsState.connectionFor(OPENAI_ID)
                        settingsState.updateConnection(connection.groupId) { it.copy(baseUrl = "${server.url}/different/v1") }
                        assertTrue(settingsState.isTestResultStale(OPENAI_ID))
                        assertTrue(settingsState.hasUnsavedChangesForModel(OPENAI_ID))
                        testProviderConnectivity(OPENAI_ID)
                        assertNull(testingProviderId)
                        assertTrue(settingsState.hasUnsavedChangesAffectingEmbeddingSync)
                        syncVaultEmbeddings()
                        assertFalse(isSyncingEmbeddings)

                        settingsState.updateConnection(connection.groupId) { it.copy(baseUrl = connection.baseUrl) }
                        settingsState.selectEmbeddingProvider(OLLAMA_ID)
                    }
                    assertEquals(syncCalls, wrapped.embeddingSyncCalls.get())
                    assertEquals(httpCalls, server.requests.size)
                    assertEquals(routerWrites, wrapped.routerWriteAttempts.get())
                    assertEquals(savedRouter, routerFile(path).readText())
                    assertEquals(0, secrets.writeAttempts.get())

                    assertTrue(saveIntelligenceAndWait())
                    val embeddingConfig = routerFile(path).readText()
                    assertEquals(OLLAMA_ID, readRouter(path).defaultEmbeddingProvider)
                    assertEquals(anthropic.baseUrl, readRouter(path).provider(ANTHROPIC_ID).baseUrl)
                    val embeddingWriteCount = wrapped.routerWriteAttempts.get()
                    onAppThread {
                        assertFalse(settingsState.hasUnsavedChangesAffectingEmbeddingSync)
                        syncVaultEmbeddings()
                    }
                    awaitState { !isSyncingEmbeddings && (lastEmbeddingReport != null || settingsState.lastEmbeddingError != null) }
                    onAppThread {
                        assertNull(settingsState.lastEmbeddingError)
                        val report = requireNotNull(lastEmbeddingReport)
                        assertTrue(report.indexedChunks > 0)
                        assertEquals(0, report.failedChunks)
                        assertEquals(baseline.provider(OLLAMA_ID).model, report.modelId)
                        assertEquals(unrelatedDraftUrl, settingsState.connectionFor(ANTHROPIC_ID).baseUrl)
                        assertEquals("unrelated-key", settingsState.secretDrafts[anthropic.groupId])
                    }
                    assertTrue(server.requests.drop(httpCalls).any { it.path == "/api/embed" })

                    native.createPage(
                        "Unindexed fixture",
                        initialMarkdown = "# Respiration\nCells release energy from glucose.",
                    )
                    server.failEmbeddings = true
                    val callsBeforeFailure = server.requests.size
                    onAppThread { syncVaultEmbeddings() }
                    awaitState { !isSyncingEmbeddings && (lastEmbeddingReport != null || settingsState.lastEmbeddingError != null) }
                    onAppThread {
                        assertTrue(
                            (lastEmbeddingReport?.failedChunks ?: 0) > 0 || !settingsState.lastEmbeddingError.isNullOrBlank(),
                            "HTTP 500 should surface as failed chunks or an embedding error",
                        )
                    }
                    assertTrue(server.requests.drop(callsBeforeFailure).any { it.path == "/api/embed" })
                    assertEquals(embeddingWriteCount, wrapped.routerWriteAttempts.get())
                    assertEquals(embeddingConfig, routerFile(path).readText())
                    assertEquals(0, secrets.writeAttempts.get())
                    assertNull(secrets.getSecret(anthropic.apiKeyRef))
                }
            }
        }
    }

    @Test
    fun rapidCrossCategorySavesVaultSwitchConfirmationAndStaleCallbackIsolation() = withWorkflowVault { vault ->
        val vaultB = Files.createTempDirectory(vault.directory.toPath(), "vault-b-").toString()
        val secrets = RecordingSecrets()
        openSaltNoteClient(vaultB, "Workflow tests", secrets).use { vault.prepare(it) }
        val originalVaultB = routerFile(vaultB).readText()
        vault.openWithSecrets(secrets).use { native ->
            val vaultA = native.vaultPath
            val gate = CountDownLatch(1)
            val pendingCalls = CountDownLatch(2)
            val wrapped = object : SaltNoteClient by native {
                @Volatile var blockCallbacks = false

                private fun awaitRelease() {
                    if (!blockCallbacks) return
                    pendingCalls.countDown()
                    check(gate.await(15, TimeUnit.SECONDS)) { "Timed out waiting for the vault switch" }
                }

                override fun testProviderConnection(providerId: String): ConnectivityTestResultDto {
                    awaitRelease()
                    return ConnectivityTestResultDto(true, 1, "Vault A connectivity")
                }

                override fun discoverProviderModels(
                    kind: String,
                    baseUrl: String,
                    apiKeyRef: String,
                    apiKeyOverride: String?,
                ): ModelDiscoveryResultDto {
                    awaitRelease()
                    return ModelDiscoveryResultDto(listOf(DiscoveredModelDto("vault-a-model")))
                }
            }

            val switchedClients = mutableListOf<SaltNoteClient>()
            try {
                vault.withState(wrapped) {
                    try {
                        awaitState { routerConfig != null }
                        val baseline = readRouter(vaultA)
                        val whisperUrl = "http://127.0.0.1:18002"
                        val aiSaved = CompletableDeferred<Boolean>()
                        val intelligenceSaved = CompletableDeferred<Boolean>()
                        onAppThread {
                            settingsState.localWhisperUrl = whisperUrl
                            settingsState.saltRelayEnabled = !baseline.saltRelayEnabled
                            settingsState.vaultGroundingEnabled = !baseline.vaultGroundingEnabled
                            settingsState.selectEmbeddingProvider(OLLAMA_ID)
                            updateLanguageSettings("zh-CN", "ja")
                            saveAiSettings { aiSaved.complete(it) }
                            saveIntelligenceSettings { intelligenceSaved.complete(it) }
                        }
                        withTimeout(8_000) {
                            assertTrue(aiSaved.await())
                            assertTrue(intelligenceSaved.await())
                        }
                        assertEquals(
                            baseline.copy(
                                uiLanguage = "zh-CN",
                                aiOutputLanguage = "ja",
                                localWhisperUrl = whisperUrl,
                                saltRelayEnabled = !baseline.saltRelayEnabled,
                                vaultGroundingEnabled = !baseline.vaultGroundingEnabled,
                                defaultEmbeddingProvider = OLLAMA_ID,
                            ),
                            readRouter(vaultA),
                        )
                        onAppThread {
                            assertFalse(settingsState.hasAnyUnsavedChanges)
                            assertNull(settingsState.languageSaveError)
                        }

                        val groupId = onAppThread { settingsState.connectionFor(OPENAI_ID).groupId }
                        val switchDraftUrl = "http://127.0.0.1:18003"
                        var savedUrlAtSwitch: String? = null
                        onAppThread {
                            testProviderConnectivity(OPENAI_ID)
                            discoverModelsForConnection(groupId)
                        }
                        awaitState {
                            settingsState.testRecords.containsKey(OPENAI_ID) &&
                                settingsState.discoveredCatalogs[groupId]?.fetched == true
                        }
                        onAppThread {
                            settingsState.localWhisperUrl = switchDraftUrl
                            settingsState.addProviderDraft = AddProviderDraft(
                                isOpen = true,
                                name = "Unfinished Vault A connection",
                                apiKeyDraft = "unfinished-key",
                            )
                            requestSwitchVaultDirectory(vaultB, persistPath = {})
                            assertEquals(vaultB, pendingVaultSwitchPath)
                            assertEquals(vaultA, client.vaultPath)
                            cancelPendingVaultSwitch()
                            assertNull(pendingVaultSwitchPath)
                            assertEquals(vaultA, client.vaultPath)
                            assertEquals(switchDraftUrl, settingsState.localWhisperUrl)
                            assertEquals("unfinished-key", settingsState.addProviderDraft.apiKeyDraft)
                            assertTrue(settingsState.hasUnsavedAiChanges)
                            assertTrue(settingsState.hasUnfinishedAddProviderDraft)

                            // Incomplete AddProviderDraft (missing model) blocks Save & Switch instead of silently dropping it.
                            requestSwitchVaultDirectory(vaultB, persistPath = {})
                            confirmVaultSwitchSaveAndProceed()
                        }
                        awaitState { settingsState.aiSaveError != null && pendingVaultSwitchPath == null }
                        onAppThread {
                            assertEquals(vaultA, client.vaultPath)
                            assertEquals("unfinished-key", settingsState.addProviderDraft.apiKeyDraft)
                            // Supplying a model allows Save & Switch to commit + save + switch cleanly.
                            settingsState.addProviderDraft = settingsState.addProviderDraft.copy(
                                selectedModelIds = listOf("vault-a-custom-model"),
                            )
                            settingsState.aiSaveError = null
                        }
                        assertEquals(whisperUrl, readRouter(vaultA).localWhisperUrl)

                        wrapped.blockCallbacks = true
                        val lateJobs = onAppThread {
                            val before = appJobs()
                            testProviderConnectivity(OPENAI_ID)
                            discoverModelsForConnection(groupId)
                            (appJobs() - before).also { assertEquals(2, it.size) }
                        }
                        assertTrue(pendingCalls.await(8, TimeUnit.SECONDS), "Both Vault A calls should be in flight")
                        onAppThread {
                            requestSwitchVaultDirectory(vaultB) {
                                savedUrlAtSwitch = readRouter(vaultA).localWhisperUrl
                            }
                            confirmVaultSwitchSaveAndProceed()
                        }
                        awaitState { client.vaultPath == vaultB && routerConfig != null }
                        switchedClients += onAppThread { client }
                        assertEquals(switchDraftUrl, savedUrlAtSwitch)
                        assertEquals(switchDraftUrl, readRouter(vaultA).localWhisperUrl)
                        assertTrue(readRouter(vaultA).providers.any { it.model == "vault-a-custom-model" })
                        assertEquals(readRouter(vaultB), onAppThread { settingsState.savedRouterConfig })
                        onAppThread { assertCleanVaultSettings() }

                        gate.countDown()
                        withTimeout(8_000) { lateJobs.joinAll() }
                        onAppThread {
                            assertEquals(vaultB, client.vaultPath)
                            assertCleanVaultSettings()
                        }

                        onAppThread {
                            settingsState.vaultGroundingEnabled = !settingsState.vaultGroundingEnabled
                            settingsState.selectEmbeddingProvider(OPENAI_ID)
                            requestSwitchVaultDirectory(vaultA, persistPath = {})
                            assertEquals(vaultA, pendingVaultSwitchPath)
                            assertEquals(vaultB, client.vaultPath)
                            confirmVaultSwitchDiscardAndProceed()
                        }
                        awaitState { client.vaultPath == vaultA && routerConfig != null }
                        onAppThread {
                            assertEquals(switchDraftUrl, settingsState.localWhisperUrl)
                            assertCleanVaultSettings()
                        }
                        assertEquals(originalVaultB, routerFile(vaultB).readText())
                    } finally {
                        gate.countDown()
                        val current = onAppThread { client }
                        if (current !== wrapped && current !in switchedClients) switchedClients += current
                    }
                }
            } finally {
                switchedClients.forEach { it.close() }
            }
        }
    }

    @Test
    fun responsiveWidthsCommandPaletteFullExitRemountAndResizePreserveState() = withWorkflowVault { vault ->
        vault.open().use { native ->
            vault.withState(native) {
                awaitState { routerConfig != null }
                val state = this
                val phoneDraft = "http://127.0.0.1:18004"
                runDesktopComposeUiTest(width = 360, height = 780) {
                    setContent { SaltNoteApp(state) }
                    dismissOnboarding(state)
                    openSettingsFromPalette(state)
                    assertCategoryList()
                    onNodeWithContentDescription(labels.exitSettings).assertIsDisplayed()
                    onNodeWithText(labels.defaultModelsTitle).assertDoesNotExist()

                    onNode(hasText(categories.settingsCategoryAi) and hasClickAction()).performClick()
                    whisperField().performScrollTo().performTextReplacement(phoneDraft)
                    onNodeWithText(labels.aiUnsavedBanner).assertIsDisplayed()
                    onNodeWithContentDescription(labels.backToCategories).performClick()
                    assertCategoryList()
                    onNodeWithContentDescription(labels.unsavedBadge).assertIsDisplayed()
                    onNodeWithContentDescription(labels.exitSettings).performClick()
                    onNodeWithContentDescription(labels.exitSettings).assertDoesNotExist()
                    onNodeWithText(labels.aiServicesSummary).assertDoesNotExist()
                    runOnIdle { assertEquals(NavTab.Home, state.selectedTab) }

                    openSettingsFromPalette(state)
                    assertCategoryList()
                    onNode(hasText(categories.settingsCategoryAi) and hasClickAction()).performClick()
                    onNodeWithText(labels.aiUnsavedBanner).assertIsDisplayed()
                    onNode(hasSetTextAction() and hasText(phoneDraft)).performScrollTo().assertIsDisplayed()
                }

                onAppThread {
                    closeSettings()
                    settingsState.discardAiChanges()
                }
                runDesktopComposeUiTest(width = 680, height = 800) {
                    setContent { SaltNoteApp(state) }
                    onNodeWithContentDescription(strings.toggleSidebarDesc).assertIsDisplayed()
                    onNode(hasClickAction() and hasText(strings.navSettings)).performClick()
                    assertCategoryList()
                    onNodeWithText(strings.languageCardTitle).assertDoesNotExist()

                    onNode(hasText(categories.settingsCategoryGeneral) and hasClickAction()).performClick()
                    onNodeWithContentDescription(labels.backToCategories).assertIsDisplayed()
                    onNodeWithText(strings.languageCardTitle).assertIsDisplayed()
                    onNodeWithText(labels.aiServicesSummary).assertDoesNotExist()
                    onNodeWithContentDescription(labels.backToCategories).performClick()
                    assertCategoryList()
                }

                val containerWidth = mutableStateOf(1200.dp)
                val resizeDraft = "http://127.0.0.1:18005"
                runDesktopComposeUiTest(width = 1200, height = 800) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme {
                                Box(Modifier.width(containerWidth.value)) { SettingsScreen(state) }
                            }
                        }
                    }
                    assertCategoryList()
                    onNodeWithText(strings.languageCardTitle).assertIsDisplayed()
                    onNode(hasText(categories.settingsCategoryAi) and hasClickAction()).performClick()
                    onNodeWithText(labels.localAndLanSectionTitle).performScrollTo().assertIsDisplayed()
                    whisperField().performScrollTo().performTextReplacement(resizeDraft)
                    onNodeWithText(labels.aiUnsavedBanner).assertIsDisplayed()

                    runOnIdle { containerWidth.value = 420.dp }
                    onNodeWithContentDescription(labels.backToCategories).assertIsDisplayed()
                    onNodeWithText(labels.aiServicesSummary).assertDoesNotExist()
                    onNode(hasSetTextAction() and hasText(resizeDraft)).performScrollTo().assertIsDisplayed()
                    onNodeWithContentDescription(labels.backToCategories).performClick()
                    assertCategoryList()
                    onNodeWithContentDescription(labels.unsavedBadge).assertIsDisplayed()

                    runOnIdle { containerWidth.value = 1200.dp }
                    assertCategoryList()
                    onNodeWithContentDescription(labels.backToCategories).assertDoesNotExist()
                    onNodeWithText(labels.aiUnsavedBanner).assertIsDisplayed()
                    onNode(hasSetTextAction() and hasText(resizeDraft)).performScrollTo().assertIsDisplayed()
                }
                assertEquals("", readRouter(native.vaultPath).localWhisperUrl)
            }
        }
    }

    @Test
    fun selectRowKeyboardFocusReturnEscapeHierarchyAndAccessibleSwitches() = withWorkflowVault { vault ->
        val selected = mutableStateOf("first")
        val selections = mutableListOf<String>()
        val toggled = mutableStateOf(false)
        val longProvider = "Provider " + "P".repeat(51)
        val longModel = "Model " + "M".repeat(54)
        val sections = listOf(
            SettingsSelectSection(
                header = longProvider,
                options = listOf(
                    SettingsSelectOption("first", longModel, subtitle = longProvider),
                    SettingsSelectOption("disabled", "Unavailable option", enabled = false, disabledReason = "Requires an API key"),
                ),
            ),
            SettingsSelectSection("Another connection", listOf(SettingsSelectOption("next", "Next enabled model"))),
        )

        runDesktopComposeUiTest(width = 1200, height = 800) {
            setContent {
                CompositionLocalProvider(LocalSaltStrings provides strings) {
                    SaltNoteTheme {
                        Column(Modifier.width(420.dp)) {
                            SettingsSelectRow(
                                label = "Default model",
                                selectedValue = selected.value,
                                selectedLabel = if (selected.value == "first") longModel else "Next enabled model",
                                sections = sections,
                                onSelect = {
                                    selections += it
                                    selected.value = it
                                },
                            )
                            SettingsSwitchRow("Enable test option", toggled.value, { toggled.value = it }, subtitle = "Switch description")
                            SettingsRadioOptionRow("Store locally", "Radio description", true, SaltTheme.colors.energyAmber, {})
                        }
                    }
                }
            }
            val trigger = onNode(hasText("Default model") and hasClickAction())
            trigger.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
            trigger.performKeyInput { pressKey(Key.Enter) }
            val first = onNode(hasText(longModel) and hasClickAction())
            first.assertIsDisplayed().assertIsFocused()
            onAllNodes(hasText(longProvider), useUnmergedTree = true).assertCountEquals(2)
            onNodeWithText("Another connection").assertIsDisplayed()
            onNode(hasText("Unavailable option") and hasText("Requires an API key")).assertIsDisplayed().assertIsNotEnabled()
            first.performKeyInput { pressKey(Key.DirectionDown) }
            val next = onNode(hasText("Next enabled model") and hasClickAction())
            next.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            next.assertDoesNotExist()
            trigger.assertIsFocused()
            runOnIdle { assertEquals(listOf("next"), selections) }

            trigger.performKeyInput { pressKey(Key.Spacebar) }
            next.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            next.assertDoesNotExist()
            trigger.assertIsFocused()
            runOnIdle { assertEquals(listOf("next"), selections) }

            val switchRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
            onAllNodes(switchRole, useUnmergedTree = true).assertCountEquals(1)
            val switch = onNode(switchRole and hasText("Enable test option") and hasClickAction())
            switch.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            switch.performClick().assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and
                    hasText("Store locally") and hasClickAction(),
            ).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        }

        vault.open().use { native ->
            val original = native.getRouterConfig()
            native.saveRouterConfig(original.copy(defaultTextProvider = "missing-model"))
            vault.withState(native) {
                awaitState { routerConfig != null }
                val state = this
                runDesktopComposeUiTest(width = 1200, height = 800) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme { Box(Modifier.width(520.dp)) { SettingsScreen(state) } }
                        }
                    }
                    onNode(hasText(categories.settingsCategoryAi) and hasClickAction()).performClick()
                    val trigger = onNode(hasText(strings.defaultTextLabel) and hasClickAction())
                    trigger.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, labels.modelUnavailable))
                    runOnIdle { assertEquals("missing-model", state.settingsState.defaultTextId) }
                    trigger.performSemanticsAction(SemanticsActions.RequestFocus).performKeyInput { pressKey(Key.Enter) }
                    val ollama = onNode(hasText(original.provider(OLLAMA_ID).model) and hasClickAction())
                    ollama.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                    ollama.assertDoesNotExist()
                    onNodeWithText(labels.defaultModelsTitle).assertIsDisplayed()
                    trigger.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
                    assertCategoryList()
                    onNodeWithText(labels.defaultModelsTitle).assertDoesNotExist()

                    onNode(hasText(categories.settingsCategoryAi) and hasClickAction()).performClick()
                    trigger.performClick()
                    ollama.performScrollTo().performClick()
                    trigger.assert(
                        SemanticsMatcher.expectValue(
                            SemanticsProperties.StateDescription,
                            "${original.provider(OLLAMA_ID).name} · ${original.provider(OLLAMA_ID).model}",
                        ),
                    )
                    runOnIdle { assertEquals(OLLAMA_ID, state.settingsState.defaultTextId) }
                }
                assertEquals("missing-model", readRouter(native.vaultPath).defaultTextProvider)
            }
        }
    }

    @Test
    fun providerConnectionDiscoveryMultiModelDefaultsAndLegacyPdfCompatibility() = withWorkflowVault { vault ->
        SettingsMockServer().use { server ->
            val secrets = RecordingSecrets()
            val gateway = "${server.url}/gateway/openai/v1"
            vault.openWithSecrets(secrets).use { native ->
                val wrapped = RecordingClient(native)
                vault.withState(wrapped) {
                    awaitState { routerConfig != null }
                    val routerBeforeDiscovery = routerFile(native.vaultPath).readText()
                    val writesBeforeDiscovery = wrapped.routerWriteAttempts.get()
                    val discovered = discoverNewProvider(
                        AddProviderDraft(isOpen = true, name = "Gateway", baseUrl = gateway, apiKeyDraft = "draft-secret-123"),
                    )
                    assertTrue(discovered.fetched, discovered.errorMessage)
                    assertEquals(listOf("alpha-text", "beta-vision"), discovered.models.map { it.id })
                    assertTrue(discovered.models.all { it.capabilities.isEmpty() })
                    assertEquals("Bearer draft-secret-123", server.requests.single { it.path == "/gateway/openai/v1/models" }.key)
                    assertEquals(0, secrets.writeAttempts.get())
                    assertEquals(writesBeforeDiscovery, wrapped.routerWriteAttempts.get())
                    assertEquals(routerBeforeDiscovery, routerFile(native.vaultPath).readText())

                    val groupId = onAppThread {
                        settingsState.addProviderDraft = settingsState.addProviderDraft.copy(selectedModelIds = discovered.models.map { it.id })
                        requireNotNull(settingsState.commitAddProviderDraft())
                    }
                    assertTrue(saveAiAndWait())
                    val (alpha, beta) = onAppThread {
                        val models = settingsState.connections.single { it.groupId == groupId }.models
                        settingsState.addModelsToConnection(groupId, listOf(" alpha-text ", "beta-vision"))
                        settingsState.updateModelId(groupId, models[1].id, "alpha-text")
                        assertEquals(models, settingsState.connections.single { it.groupId == groupId }.models)
                        settingsState.defaultTextId = models[0].id
                        settingsState.defaultVisionId = models[1].id
                        models
                    }
                    assertTrue(saveAiAndWait())
                    onAppThread { testProviderConnectivity(alpha.id) }
                    awaitState { connectivityResults.value.containsKey(alpha.id) && testingProviderId == null }
                    onAppThread {
                        val result = connectivityResults.value.getValue(alpha.id)
                        assertTrue(result.ok, result.message)
                    }
                    val secretRef = readRouter(native.vaultPath).provider(alpha.id).apiKeyRef
                    assertEquals("draft-secret-123", secrets.getSecret(secretRef))
                    assertEquals(1, secrets.writeAttempts.get())
                    assertFalse("draft-secret-123" in routerFile(native.vaultPath).readText())

                    val state = this
                    onAppThread { settingsState.selectedCategory = SettingsCategory.AiModels }
                    runDesktopComposeUiTest(width = 1200, height = 800) {
                        setContent {
                            CompositionLocalProvider(LocalSaltStrings provides strings) {
                                SaltNoteTheme { SettingsScreen(state) }
                            }
                        }
                        onNode(hasText(strings.defaultTextLabel) and hasClickAction()).performClick()
                        onNode(hasText("alpha-text") and hasText(labels.capabilityUnverified, substring = true) and hasClickAction())
                            .performScrollTo().assertIsDisplayed()
                    }

                    val ollama = discoverNewProvider(
                        AddProviderDraft(isOpen = true, name = "Ollama gateway", kind = "ollama_local", baseUrl = "${server.url}/ollama/v1"),
                    )
                    assertTrue(ollama.fetched, ollama.errorMessage)
                    assertEquals(listOf("qwen2.5:7b"), ollama.models.map { it.id })
                    val anthropic = discoverNewProvider(
                        AddProviderDraft(
                            isOpen = true, name = "Anthropic gateway", kind = "anthropic", baseUrl = "${server.url}/anthropic",
                            apiKeyDraft = "anthropic-draft",
                        ),
                    )
                    assertTrue(anthropic.fetched, anthropic.errorMessage)
                    assertEquals(listOf("claude-first", "claude-second"), anthropic.models.map { it.id })
                    assertEquals(
                        listOf("limit=100", "limit=100&after_id=claude-first"),
                        server.requests.filter { it.path == "/anthropic/v1/models" }.map { it.query },
                    )
                    val gemini = discoverNewProvider(
                        AddProviderDraft(
                            isOpen = true, name = "Gemini gateway", kind = "gemini", baseUrl = "${server.url}/gemini",
                            apiKeyDraft = "gemini-draft",
                        ),
                    )
                    assertTrue(gemini.fetched, gemini.errorMessage)
                    assertEquals(listOf("gemini-first", "gemini-second"), gemini.models.map { it.id })
                    assertEquals(listOf("embedding"), gemini.models.last().capabilities)
                    assertEquals(
                        listOf("pageSize=100", "pageSize=100&pageToken=gemini-next"),
                        server.requests.filter { it.path == "/gemini/v1beta/models" }.map { it.query },
                    )

                    for (endpoint in listOf("empty", "forbidden")) {
                        val result = discoverNewProvider(
                            AddProviderDraft(isOpen = true, name = "$endpoint gateway", baseUrl = "${server.url}/$endpoint/v1"),
                        )
                        assertTrue(result.models.isEmpty())
                        if (endpoint == "empty") {
                            assertTrue(result.fetched)
                            assertNull(result.errorMessage)
                        } else {
                            assertFalse(result.fetched)
                            assertTrue(result.errorMessage.orEmpty().contains("403"), result.errorMessage)
                        }
                        onAppThread {
                            settingsState.addProviderDraft = settingsState.addProviderDraft.copy(manualModelInput = "$endpoint-manual")
                            val manualGroup = requireNotNull(settingsState.commitAddProviderDraft())
                            val connection = settingsState.connections.single { it.groupId == manualGroup }
                            assertEquals("$endpoint-manual", connection.models.single().model)
                        }
                    }
                    assertTrue(saveAiAndWait())
                    assertEquals(1, secrets.writeAttempts.get())
                    val disk = readRouter(native.vaultPath)
                    assertEquals(alpha.id, disk.defaultTextProvider)
                    assertEquals(beta.id, disk.defaultVisionProvider)
                    assertNotEquals(disk.defaultTextProvider, disk.defaultVisionProvider)
                    val manualModels = disk.providers.map { it.model }.filter { it.endsWith("-manual") }.toSet()
                    assertEquals(setOf("empty-manual", "forbidden-manual"), manualModels)
                }
            }

            vault.openWithSecrets(secrets).use { reopened ->
                val persisted = reopened.getRouterConfig()
                val flat = persisted.providers.filter { it.baseUrl == gateway }
                assertEquals(2, flat.size)
                assertEquals(2, flat.map { it.id }.distinct().size)
                assertEquals(1, flat.map { Triple(it.kind, it.baseUrl, it.apiKeyRef) }.distinct().size)
                assertEquals(setOf("alpha-text", "beta-vision"), flat.map { it.model }.toSet())
                val grouped = groupProvidersIntoConnections(persisted.providers).single { it.baseUrl == gateway }
                assertEquals(flat.map { it.id }, grouped.models.map { it.id })
                assertEquals("alpha-text", persisted.provider(persisted.defaultTextProvider).model)
                assertEquals("beta-vision", persisted.provider(persisted.defaultVisionProvider).model)
            }

            assertLegacyPdfCompatibility(vault, server)
        }
    }

    @Test
    fun allFiveV071LocalizationPacksAreCompleteAndValid() {
        val languages = listOf(AppLanguage.ZhCn, AppLanguage.ZhTw, AppLanguage.En, AppLanguage.Ja, AppLanguage.Ko)
        val translations = languages.associateWith { stringsFor(it).v071BetaStrings }
        val fields = SaltV071BetaStrings::class.java.declaredFields.filter { it.type == String::class.java }
        assertTrue(fields.isNotEmpty())
        val placeholders = mapOf(
            "switchVaultUnsavedMessage" to listOf("{path}"),
            "legacyEmbeddingModelNote" to listOf("{model}"),
            "modelsCountFormat" to listOf("{count}"),
        )
        val token = Regex("""\{[^{}]+}""")
        for (field in fields) {
            field.isAccessible = true
            for ((language, pack) in translations) {
                val value = field.get(pack) as String
                assertTrue(value.isNotBlank(), "${language.code}: ${field.name}")
                assertEquals(
                    placeholders[field.name].orEmpty(),
                    token.findAll(value).map { it.value }.toList(),
                    "${language.code}: ${field.name}",
                )
            }
        }
        assertTrue(placeholders.keys.all { name -> fields.any { it.name == name } })
        assertEquals(5, translations.values.distinct().size)
        assertEquals(5, translations.values.map { it.aiServicesSummary }.distinct().size)
        assertEquals(5, translations.values.map { it.capabilityUnverified }.distinct().size)
    }

    @Test
    fun crossVaultKeyHandlesOriginChangeClearingAndUnauthenticatedOrAuthenticatedConnections() = withWorkflowVault { vault ->
        SettingsMockServer().use { server ->
            val sharedSecrets = RecordingSecrets(mapOf("vault://openai_api_key" to "original-openai-secret"))
            val vaultADir = vault.directory.resolve("vault-a").apply { mkdirs() }
            val vaultBDir = vault.directory.resolve("vault-b").apply { mkdirs() }

            // 1. Identically-named connections across two Vaults generate distinct secret handles.
            val refA = generateProviderApiKeyRef("Work", emptySet())
            val refB = generateProviderApiKeyRef("Work", emptySet())
            assertNotEquals(refA, refB)
            assertTrue(refA.startsWith("vault://provider_work_"))
            assertTrue(refB.startsWith("vault://provider_work_"))

            openSaltNoteClient(vaultADir.absolutePath, "Vault A", sharedSecrets).use { clientA ->
                openSaltNoteClient(vaultBDir.absolutePath, "Vault B", sharedSecrets).use { clientB ->
                    vault.withState(clientA) {
                        awaitState { routerConfig != null }
                        onAppThread {
                            settingsState.addProviderDraft = AddProviderDraft(
                                isOpen = true,
                                name = "Work",
                                kind = "open_ai_compatible",
                                baseUrl = "${server.url}/gateway/openai/v1",
                                apiKeyDraft = "vault-a-secret",
                                selectedModelIds = listOf("alpha-text"),
                            )
                            assertNotNull(settingsState.commitAddProviderDraft())
                        }
                        assertTrue(saveAiAndWait())
                    }
                    vault.withState(clientB) {
                        awaitState { routerConfig != null }
                        onAppThread {
                            settingsState.addProviderDraft = AddProviderDraft(
                                isOpen = true,
                                name = "Work",
                                kind = "open_ai_compatible",
                                baseUrl = "${server.url}/gateway/openai/v1",
                                apiKeyDraft = "vault-b-secret",
                                selectedModelIds = listOf("alpha-text"),
                            )
                            assertNotNull(settingsState.commitAddProviderDraft())
                        }
                        assertTrue(saveAiAndWait())
                    }
                    val savedRefA = readRouter(vaultADir.absolutePath).providers.single { it.name == "Work" }.apiKeyRef
                    val savedRefB = readRouter(vaultBDir.absolutePath).providers.single { it.name == "Work" }.apiKeyRef
                    assertNotEquals(savedRefA, savedRefB)
                    assertEquals("vault-a-secret", sharedSecrets.getSecret(savedRefA))
                    assertEquals("vault-b-secret", sharedSecrets.getSecret(savedRefB))
                }
            }

            // 2. Origin/protocol change clears inherited apiKeyRef so discovery NEVER leaks the old key to a new host.
            // 3. Unauthenticated OpenAI-compatible keeps apiKeyRef="" and authenticated Ollama saves & sends Bearer auth.
            vault.openWithSecrets(sharedSecrets).use { native ->
                vault.withState(native) {
                    awaitState { routerConfig != null }
                    val openAiGroupId = onAppThread { settingsState.connectionFor(OPENAI_ID).groupId }
                    onAppThread {
                        // Same-origin path edit preserves inherited apiKeyRef.
                        settingsState.updateConnection(openAiGroupId) { it.copy(baseUrl = "https://api.openai.com/proxy/v1") }
                        assertEquals("vault://openai_api_key", settingsState.connectionFor(OPENAI_ID).apiKeyRef)

                        // Origin change to local mock server MUST clear inherited apiKeyRef before discovery.
                        settingsState.updateConnection(openAiGroupId) { it.copy(baseUrl = "${server.url}/gateway/openai/v1") }
                        assertEquals("", settingsState.connectionFor(OPENAI_ID).apiKeyRef)
                        discoverModelsForConnection(openAiGroupId)
                    }
                    awaitState { settingsState.discoveredCatalogs[openAiGroupId]?.isLoading == false }
                    val discoveryReq = server.requests.last { it.path == "/gateway/openai/v1/models" }
                    assertNull(discoveryReq.key, "Origin change must not leak saved OpenAI key to the new host")

                    onAppThread {
                        settingsState.discardAiChanges()
                        // Protocol change also clears inherited apiKeyRef.
                        settingsState.updateConnection(openAiGroupId) { it.copy(kind = "gemini") }
                        assertEquals("", settingsState.connectionFor(OPENAI_ID).apiKeyRef)
                        settingsState.discardAiChanges()

                        // Unauthenticated OpenAI-compatible (local LM Studio/vLLM) keeps apiKeyRef="" and works after save.
                        settingsState.addProviderDraft = AddProviderDraft(
                            isOpen = true,
                            name = "Local vLLM",
                            kind = "open_ai_compatible",
                            baseUrl = "${server.url}/v1",
                            apiKeyDraft = "",
                            manualModelInput = "local-llm",
                        )
                        val localOpenAiGroup = requireNotNull(settingsState.commitAddProviderDraft())
                        assertEquals("", settingsState.connections.single { it.groupId == localOpenAiGroup }.apiKeyRef)

                        // Authenticated Ollama proxy allocates unique apiKeyRef and sends Bearer on discovery & test.
                        settingsState.addProviderDraft = AddProviderDraft(
                            isOpen = true,
                            name = "Auth Ollama",
                            kind = "ollama_local",
                            baseUrl = "${server.url}/ollama",
                            apiKeyDraft = "ollama-proxy-token",
                            manualModelInput = "qwen2.5:7b",
                        )
                        val authOllamaGroup = requireNotNull(settingsState.commitAddProviderDraft())
                        assertTrue(settingsState.connections.single { it.groupId == authOllamaGroup }.apiKeyRef.startsWith("vault://provider_auth_ollama_"))
                    }
                    assertTrue(saveAiAndWait())
                    val localOpenAiId = readRouter(native.vaultPath).providers.single { it.name == "Local vLLM" }.id
                    val authOllama = readRouter(native.vaultPath).providers.single { it.name == "Auth Ollama" }
                    assertEquals("", readRouter(native.vaultPath).provider(localOpenAiId).apiKeyRef)
                    assertEquals("ollama-proxy-token", sharedSecrets.getSecret(authOllama.apiKeyRef))

                    onAppThread { testProviderConnectivity(localOpenAiId) }
                    awaitState { testingProviderId == null && connectivityResults.value.containsKey(localOpenAiId) }
                    onAppThread {
                        assertTrue(connectivityResults.value.getValue(localOpenAiId).ok)
                    }
                    assertNull(server.requests.last { it.path == "/v1/chat/completions" }.key)

                    val authOllamaGroupId = onAppThread { settingsState.connectionFor(authOllama.id).groupId }
                    onAppThread { discoverModelsForConnection(authOllamaGroupId) }
                    awaitState { settingsState.discoveredCatalogs[authOllamaGroupId]?.isLoading == false }
                    assertEquals("Bearer ollama-proxy-token", server.requests.last { it.path == "/ollama/api/tags" }.key)
                }
            }
        }
    }

    @Test
    fun preBaselineProtectionGroupedUrlEquivalenceAndMergedGroupMigration() = withWorkflowVault { vault ->
        val secrets = RecordingSecrets(mapOf("vault://openai_api_key" to "test-key"))
        vault.openWithSecrets(secrets).use { native ->
            val original = native.getRouterConfig()
            val secondOpenAi = ProviderConfigDto(
                id = "openai-second",
                name = "OpenAI",
                kind = "open_ai_compatible",
                baseUrl = "https://api.openai.com/v1/chat/completions",
                model = "gpt-4o",
                apiKeyRef = "vault://openai_api_key",
            )
            val ollamaRoot = ProviderConfigDto(
                id = "ollama-root",
                name = "Local Ollama",
                kind = "ollama_local",
                baseUrl = "http://127.0.0.1:11434",
                model = "llama3.2",
                apiKeyRef = "",
            )
            native.saveRouterConfig(original.copy(providers = listOf(ollamaRoot) + original.providers + secondOpenAi))

            // 1. Pre-baseline edits cannot mark AI/Intelligence dirty or wipe existing providers on initial syncBaseline.
            val settings = SettingsState(native)
            settings.localWhisperUrl = "http://127.0.0.1:19999"
            settings.vaultGroundingEnabled = false
            assertFalse(settings.hasUnsavedAiChanges)
            assertFalse(settings.hasUnsavedIntelligenceChanges)
            assertFalse(settings.hasUnsavedChangesAffectingEmbeddingSync)

            val savedConfig = native.getRouterConfig()
            settings.syncBaseline(native, savedConfig)
            assertEquals(savedConfig, settings.savedRouterConfig)
            assertEquals("", settings.localWhisperUrl)
            assertEquals(savedConfig.vaultGroundingEnabled, settings.vaultGroundingEnabled)
            assertTrue(settings.flattenedProviders.size >= 4)

            // 2. Grouped /v1 and /v1/chat/completions models share one group with hasUnsavedChangesForModel == false,
            //    and Ollama grouping prefers /v1 over bare root.
            assertFalse(settings.hasUnsavedChangesForModel(OPENAI_ID))
            assertFalse(settings.hasUnsavedChangesForModel("openai-second"))
            val ollamaGroup = settings.connectionFor(OLLAMA_ID)
            assertTrue(ollamaGroup.baseUrl.endsWith("/v1"), "Expected /v1 preference, got ${ollamaGroup.baseUrl}")
            assertFalse(settings.hasUnsavedChangesForModel("ollama-root"))
            assertFalse(settings.hasUnsavedChangesForModel(OLLAMA_ID))

            // 3. Merging two connections on save migrates/prunes vanished groupId drafts & errors.
            val extraGroupId = run {
                settings.addProviderDraft = AddProviderDraft(
                    isOpen = true,
                    name = "OpenAI Merge",
                    kind = "open_ai_compatible",
                    baseUrl = "https://merge.example.invalid/v1",
                    selectedModelIds = listOf("gpt-4.1-mini"),
                )
                requireNotNull(settings.commitAddProviderDraft())
            }
            val mergedModelId = settings.connections.single { it.groupId == extraGroupId }.models.single().id
            settings.secretDrafts[extraGroupId] = "ephemeral-merge-draft"
            settings.secretSaveErrors[extraGroupId] = "ephemeral-error"
            val mergedConfig = savedConfig.copy(
                providers = savedConfig.providers + ProviderConfigDto(
                    id = mergedModelId,
                    name = "OpenAI",
                    kind = "open_ai_compatible",
                    baseUrl = "https://api.openai.com/v1",
                    model = "gpt-4.1-mini",
                    apiKeyRef = "vault://openai_api_key",
                ),
            )
            settings.applyAiSaveSuccess(native, mergedConfig)
            assertFalse(settings.secretDrafts.containsKey(extraGroupId))
            assertFalse(settings.secretSaveErrors.containsKey(extraGroupId))
            val survivingOpenAiGroupId = settings.connectionFor(OPENAI_ID).groupId
            assertEquals("ephemeral-merge-draft", settings.secretDrafts[survivingOpenAiGroupId])
            assertEquals("ephemeral-error", settings.secretSaveErrors[survivingOpenAiGroupId])
        }
    }

    @Test
    fun uiRegressionsInPlaceModelEditStaleBadgeLegacyEmbeddingManualConfirmAndCompactExit() = withWorkflowVault { vault ->
        SettingsMockServer().use { server ->
            val secrets = RecordingSecrets(mapOf("vault://openai_api_key" to "ui-test-key"))
            vault.openWithSecrets(secrets).use { native ->
                val original = native.getRouterConfig()
                native.saveRouterConfig(
                    original.copy(
                        defaultEmbeddingProvider = OPENAI_ID,
                        embeddingModel = "legacy-embed-v1",
                        providers = original.providers.map {
                            if (it.id == OPENAI_ID) it.copy(baseUrl = "${server.url}/v1") else it
                        },
                    ),
                )
                vault.withState(native) {
                    awaitState { routerConfig != null }
                    val state = this
                    val openAiGroupId = onAppThread { settingsState.connectionFor(OPENAI_ID).groupId }

                    // 1. Re-selecting the same embedding provider preserves legacy embeddingModel override.
                    onAppThread {
                        settingsState.selectEmbeddingProvider(OPENAI_ID)
                        assertEquals("legacy-embed-v1", settingsState.embeddingModel)
                        assertFalse(settingsState.hasUnsavedIntelligenceChanges)
                        settingsState.selectEmbeddingProvider(OLLAMA_ID)
                        assertEquals("", settingsState.embeddingModel)
                        assertTrue(settingsState.hasUnsavedIntelligenceChanges)
                        settingsState.selectEmbeddingProvider(OPENAI_ID)
                        assertEquals("legacy-embed-v1", settingsState.embeddingModel)
                        assertFalse(settingsState.hasUnsavedIntelligenceChanges)
                    }

                    // 2. Test connectivity, verify badge shown, then edit model ID in place preserving local ID -> badge hidden + stale hint shown.
                    onAppThread {
                        testProviderConnectivity(OPENAI_ID)
                        settingsState.selectedCategory = SettingsCategory.AiModels
                        settingsState.expandedConnectionIds[openAiGroupId] = true
                    }
                    awaitState { testingProviderId == null && settingsState.testRecords.containsKey(OPENAI_ID) }

                    runDesktopComposeUiTest(width = 1200, height = 800) {
                        setContent {
                            CompositionLocalProvider(LocalSaltStrings provides strings) {
                                SaltNoteTheme { SettingsScreen(state) }
                            }
                        }
                        onNodeWithText(labels.connectivityVerifiedBadge).performScrollTo().assertIsDisplayed()
                        onNode(hasText(labels.editModelAction) and hasClickAction()).performScrollTo().performClick()
                        onNode(hasSetTextAction() and hasText(strings.modelNameLabel)).performScrollTo()
                            .performTextReplacement("gpt-4.1-in-place")
                        onNode(hasText(strings.done) and hasClickAction()).performScrollTo().performClick()

                        runOnIdle {
                            val updatedEntry = state.settingsState.connectionFor(OPENAI_ID).models.single()
                            assertEquals(OPENAI_ID, updatedEntry.id)
                            assertEquals("gpt-4.1-in-place", updatedEntry.model)
                            assertTrue(state.settingsState.isTestResultStale(OPENAI_ID))
                        }
                        onNodeWithText(labels.connectivityVerifiedBadge).assertDoesNotExist()
                        onNodeWithText(labels.connectivityStaleHint).performScrollTo().assertIsDisplayed()

                        // 3. AddProviderCard enables Confirm directly from manualModelInput and commits it.
                        runOnIdle { state.settingsState.expandedConnectionIds[openAiGroupId] = false }
                        onNode(hasText(labels.addProviderAction) and hasClickAction()).performScrollTo().performClick()
                        onNode(hasSetTextAction() and hasText(labels.providerConnectionNameLabel)).performScrollTo()
                            .performTextReplacement("Direct Manual")
                        onNode(hasSetTextAction() and hasText(labels.manualModelLabel)).performScrollTo()
                            .performTextReplacement("direct-manual-model")
                        val confirmBtn = onNode(hasText(labels.confirmAddProviderAction) and hasClickAction())
                        confirmBtn.performScrollTo().assertIsEnabled().performClick()
                        runOnIdle {
                            assertTrue(state.settingsState.flattenedProviders.any { it.name == "Direct Manual" && it.model == "direct-manual-model" })
                        }

                        // 4. Intelligence section shows effective legacy embedding model in trigger label.
                        onNode(hasText(categories.settingsCategoryIntelligence) and hasClickAction()).performClick()
                        val embedTrigger = onNode(hasText(strings.embeddingModelLabel) and hasClickAction())
                        embedTrigger.assert(
                            SemanticsMatcher.expectValue(
                                SemanticsProperties.StateDescription,
                                "${original.provider(OPENAI_ID).name} · legacy-embed-v1",
                            ),
                        )
                    }

                    // 5. Compact exit from Settings after coming from wide NavTab.Sync redirects cleanly to NavTab.Home,
                    //    and Escape on single-pane category list exits Settings.
                    onAppThread {
                        settingsState.discardAiChanges()
                        selectedTab = NavTab.Sync
                        openSettings(showCategoryListOnSinglePane = true)
                        // Re-invoking openSettings while already in detail keeps detail open.
                        settingsState.compactShowingDetail = true
                        openSettings(showCategoryListOnSinglePane = true)
                        assertTrue(settingsState.compactShowingDetail)
                        settingsState.compactShowingDetail = false
                    }
                    runDesktopComposeUiTest(width = 360, height = 780) {
                        setContent { SaltNoteApp(state) }
                        dismissOnboarding(state)
                        assertCategoryList()
                        onNode(hasText(categories.settingsCategoryGeneral) and hasClickAction())
                            .performSemanticsAction(SemanticsActions.RequestFocus)
                            .performKeyInput { pressKey(Key.Escape) }
                        runOnIdle { assertEquals(NavTab.Home, state.selectedTab) }
                    }
                }
            }
        }
    }

    private suspend fun assertLegacyPdfCompatibility(vault: WorkflowVault, server: SettingsMockServer) {
        val legacy = WorkflowVault(vault.directory.resolve("legacy").apply { mkdirs() })
        val secrets = RecordingSecrets(mapOf("vault://openai_api_key" to "legacy-key"))
        val legacyModel = "text-embedding-3-small"
        val (materialId, runId) = legacy.openWithSecrets(secrets).use { native ->
            val original = native.getRouterConfig()
            native.saveRouterConfig(
                original.copy(
                    defaultTextProvider = OPENAI_ID,
                    defaultVisionProvider = OPENAI_ID,
                    defaultEmbeddingProvider = OPENAI_ID,
                    embeddingModel = legacyModel,
                    providers = original.providers.map { if (it.id == OPENAI_ID) it.copy(baseUrl = "${server.url}/legacy/v1") else it },
                ),
            )
            val source = legacy.directory.resolve("legacy.pdf")
            writeFixturePdf(source)
            val page = native.createPage("Legacy PDF")
            val material = native.importPageMaterialFile(page.pageId, source.absolutePath)
            var savedRunId: String? = null
            legacy.withState(native) {
                awaitState { routerConfig != null && allMaterials.any { it.material.materialId == material.materialId } }
                onAppThread { openPdfWorkflowForMaterial(allMaterials.single { it.material.materialId == material.materialId }) }
                awaitState { !pdfWorkflowState.busy && pdfWorkflowState.canGenerate }
                onAppThread {
                    assertEquals(OPENAI_ID, pdfWorkflowState.selectedProvider?.id)
                    pdfWorkflowState.params = pdfWorkflowState.params.copy(includeCards = false)
                    pdfWorkflowState.start()
                }
                awaitState {
                    pdfWorkflowState.run?.status in setOf(WorkflowRunStatus.ReadyForReview, WorkflowRunStatus.Failed) ||
                        pdfWorkflowState.errorCode != null
                }
                onAppThread {
                    assertEquals(WorkflowRunStatus.ReadyForReview, pdfWorkflowState.run?.status, pdfWorkflowState.run?.errorMessage)
                    savedRunId = pdfWorkflowState.runId
                }
            }
            material.materialId to requireNotNull(savedRunId)
        }

        legacy.openWithSecrets(secrets).use { reopened ->
            legacy.withState(reopened) {
                awaitState { routerConfig != null && allMaterials.any { it.material.materialId == materialId } }
                onAppThread {
                    assertEquals(OPENAI_ID, settingsState.defaultTextId)
                    assertEquals(OPENAI_ID, settingsState.defaultVisionId)
                    assertEquals(legacyModel, settingsState.embeddingModel)
                    settingsState.localWhisperUrl = "http://127.0.0.1:18006"
                }
                assertTrue(saveAiAndWait())
                assertEquals(legacyModel, readRouter(reopened.vaultPath).embeddingModel)

                onAppThread { openPdfWorkflowForMaterial(allMaterials.single { it.material.materialId == materialId }) }
                awaitState { !pdfWorkflowState.busy && pdfWorkflowState.canGenerate }
                onAppThread { pdfWorkflowState.resume(runId) }
                awaitState { !pdfWorkflowState.busy && pdfWorkflowState.runId == runId }
                onAppThread {
                    assertEquals(OPENAI_ID, pdfWorkflowState.run?.input?.providerId)
                    assertEquals(OPENAI_ID, pdfWorkflowState.selectedProvider?.id)
                    assertEquals("Legacy PDF study draft", pdfWorkflowState.review?.note?.title)
                    assertEquals(OPENAI_ID, settingsState.connectionFor(OPENAI_ID).models.single().id)
                    assertEquals(legacyModel, settingsState.embeddingModel)
                    settingsState.selectEmbeddingProvider(OLLAMA_ID)
                    assertEquals("", settingsState.embeddingModel)
                }
                assertEquals(legacyModel, readRouter(reopened.vaultPath).embeddingModel)
                assertTrue(saveIntelligenceAndWait())
                assertEquals("", readRouter(reopened.vaultPath).embeddingModel)
            }
        }
    }

    private fun ComposeUiTest.assertCategoryList() {
        val expected = listOf(
            categories.settingsCategoryGeneral to labels.generalSummary,
            categories.settingsCategoryAi to labels.aiServicesSummary,
            categories.settingsCategoryIntelligence to labels.intelligenceSummary,
            categories.settingsCategoryStorageEditor to labels.storageEditorSummary,
            categories.settingsCategoryAbout to com.saltnote.ui.screens.SALTNOTE_VERSION_LABEL,
        )
        expected.forEach { (title, summary) ->
            onNode(hasText(title) and hasText(summary) and hasClickAction()).assertIsDisplayed()
        }
    }

    private fun ComposeUiTest.dismissOnboarding(state: SaltAppState) {
        if (runOnIdle { state.showOnboarding }) onNodeWithText(strings.startUsing).performClick()
    }

    private fun ComposeUiTest.openSettingsFromPalette(state: SaltAppState) {
        runOnIdle { state.showCommandPalette = true }
        val inPalette = hasAnyAncestor(isDialog())
        onNode(hasSetTextAction() and inPalette).performTextReplacement(strings.navSettings)
        val settingsAction = SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(AnnotatedString(strings.navSettings)))
        onNode(settingsAction and hasClickAction() and inPalette).performClick()
        runOnIdle {
            assertEquals(NavTab.Settings, state.selectedTab)
            assertFalse(state.showCommandPalette)
        }
    }

    private fun ComposeUiTest.whisperField() = onNode(hasSetTextAction() and hasText(strings.localWhisperUrlLabel))

    private companion object {
        const val OPENAI_ID = "openai-byok"
        const val OLLAMA_ID = "ollama-local"
        const val ANTHROPIC_ID = "anthropic-byok"
    }
}

private fun WorkflowVault.openWithSecrets(secrets: SecretVault): SaltNoteClient =
    openSaltNoteClient(directory.resolve("vault").absolutePath, "Workflow tests", secrets)

private fun routerFile(vaultPath: String) = File(vaultPath, ".saltnote/config/router.json")

private fun readRouter(vaultPath: String): RouterConfigDto = Json.decodeFromString(routerFile(vaultPath).readText())

private fun RouterConfigDto.provider(id: String) = providers.single { it.id == id }

private fun SettingsState.connectionFor(providerId: String): ProviderConnectionGroup =
    connections.single { group -> group.models.any { it.id == providerId } }

private suspend fun SaltAppState.saveAiAndWait(): Boolean {
    val complete = CompletableDeferred<Boolean>()
    onAppThread { saveAiSettings { complete.complete(it) } }
    return withTimeout(8_000) { complete.await() }
}

private suspend fun SaltAppState.saveIntelligenceAndWait(): Boolean {
    val complete = CompletableDeferred<Boolean>()
    onAppThread { saveIntelligenceSettings { complete.complete(it) } }
    return withTimeout(8_000) { complete.await() }
}

private suspend fun SaltAppState.discoverNewProvider(draft: AddProviderDraft): ModelDiscoveryState {
    onAppThread {
        settingsState.addProviderDraft = draft
        discoverModelsForNewProvider()
    }
    awaitState { !settingsState.addProviderDraft.discovery.isLoading }
    return onAppThread { settingsState.addProviderDraft.discovery }
}

// Capture the two launched jobs so the assertion runs after their main-thread callbacks have finished.
private fun SaltAppState.appJobs(): Set<Job> {
    val field = SaltAppState::class.java.getDeclaredField("scope").apply { isAccessible = true }
    val scope = field.get(this) as CoroutineScope
    return checkNotNull(scope.coroutineContext[Job]).children.toSet()
}

private fun SaltAppState.assertCleanVaultSettings() {
    assertNull(pendingVaultSwitchPath)
    assertFalse(settingsState.hasAnyUnsavedChanges)
    assertTrue(settingsState.secretDrafts.isEmpty())
    assertEquals(AddProviderDraft(), settingsState.addProviderDraft)
    assertTrue(connectivityResults.value.isEmpty())
    assertTrue(settingsState.testRecords.isEmpty())
    assertTrue(settingsState.discoveredCatalogs.isEmpty())
    assertNull(testingProviderId)
}

private class RecordingSecrets(initial: Map<String, String> = emptyMap()) : SecretVault {
    private val entries = ConcurrentHashMap(initial)
    val writeAttempts = AtomicInteger()
    @Volatile var failSecretPut = false

    override fun getSecret(keyRef: String): String? = entries[keyRef]

    override fun putSecret(keyRef: String, secretValue: String) {
        writeAttempts.incrementAndGet()
        check(!failSecretPut) { "Injected secret write failure" }
        entries[keyRef] = secretValue
    }

    override fun deleteSecret(keyRef: String) {
        writeAttempts.incrementAndGet()
        entries.remove(keyRef)
    }
}

private class RecordingClient(private val native: SaltNoteClient) : SaltNoteClient by native {
    val routerWriteAttempts = AtomicInteger()
    val embeddingSyncCalls = AtomicInteger()
    @Volatile var failRouterSave = false
    @Volatile var failUiPrefsSave = false

    override fun saveRouterConfig(config: RouterConfigDto) {
        routerWriteAttempts.incrementAndGet()
        check(!failRouterSave) { "Injected router write failure" }
        native.saveRouterConfig(config)
    }

    override fun saveUiPrefs(prefs: LocalUiPrefsDto) {
        check(!failUiPrefsSave) { "Injected UI prefs write failure" }
        native.saveUiPrefs(prefs)
    }

    override fun syncVaultEmbeddings(providerId: String?): EmbeddingSyncReportDto {
        embeddingSyncCalls.incrementAndGet()
        return native.syncVaultEmbeddings(providerId)
    }
}

private fun writeFixturePdf(path: File) {
    PDDocument().use { document ->
        val page = PDPage()
        document.addPage(page)
        PDPageContentStream(document, page).use { stream ->
            stream.beginText()
            stream.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
            stream.newLineAtOffset(45f, 740f)
            stream.showText("A legacy SaltNote study draft uses the original OpenAI provider identifier.")
            stream.endText()
        }
        document.save(path)
    }
}

private class SettingsMockServer : AutoCloseable {
    data class Request(val path: String, val query: String?, val key: String?)

    val requests = CopyOnWriteArrayList<Request>()
    @Volatile var failEmbeddings = false

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            exchange.use {
                val path = it.requestURI.path
                val query = it.requestURI.query
                requests += Request(path, query, it.requestHeaders.getFirst("Authorization"))
                val body = it.requestBody.bufferedReader().use { reader -> reader.readText() }
                when (path) {
                    "/v1/chat/completions", "/gateway/openai/v1/chat/completions" ->
                        it.respond(200, """{"choices":[{"message":{"content":"pong"}}]}""")
                    "/legacy/v1/chat/completions" -> it.respond(200, studyDraftResponse(body))
                    "/api/embed", "/v1/embeddings" -> {
                        if (failEmbeddings) {
                            it.respond(500, """{"error":{"message":"Fixture embedding service failed"}}""")
                        } else {
                            val count = Json.parseToJsonElement(body).jsonObject.getValue("input").jsonArray.size
                            val entries = (0 until count).joinToString(",") { index ->
                                if (path == "/api/embed") "[1.0,0.0]" else """{"index":$index,"embedding":[1.0,0.0]}"""
                            }
                            val field = if (path == "/api/embed") "embeddings" else "data"
                            it.respond(200, """{"$field":[$entries]}""")
                        }
                    }
                    "/gateway/openai/v1/models" -> it.respond(200, """{"data":[{"id":"alpha-text"},{"id":"beta-vision"}]}""")
                    "/ollama/api/tags" -> it.respond(200, """{"models":[{"name":"qwen2.5:7b"}]}""")
                    "/anthropic/v1/models" -> {
                        val response = if (query == "limit=100") {
                            """{"data":[{"id":"claude-first"}],"has_more":true,"last_id":"claude-first"}"""
                        } else {
                            """{"data":[{"id":"claude-second"}],"has_more":false}"""
                        }
                        it.respond(200, response)
                    }
                    "/gemini/v1beta/models" -> {
                        val response = if (query == "pageSize=100") {
                            """{"models":[{"name":"models/gemini-first"}],"nextPageToken":"gemini-next"}"""
                        } else {
                            """{"models":[{"name":"models/gemini-second","supportedGenerationMethods":["embedContent"]}]}"""
                        }
                        it.respond(200, response)
                    }
                    "/empty/v1/models" -> it.respond(200, """{"data":[]}""")
                    "/forbidden/v1/models" -> it.respond(403, """{"error":{"message":"Model list denied"}}""")
                    else -> it.respond(404, """{"error":{"message":"Unexpected fixture endpoint"}}""")
                }
            }
        }
        start()
    }

    val url get() = "http://127.0.0.1:${server.address.port}"

    override fun close() = server.stop(0)

    private fun HttpExchange.respond(status: Int, body: String) {
        val bytes = body.encodeToByteArray()
        responseHeaders.set("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private fun studyDraftResponse(request: String): String {
        val messages = Json.parseToJsonElement(request).jsonObject.getValue("messages").jsonArray
        val content = messages[1].jsonObject.getValue("content").jsonPrimitive.content
        val paragraphs = Json.parseToJsonElement(content).jsonObject.getValue("paragraphs").jsonArray
        val reference = paragraphs.first().jsonObject.getValue("paragraph_id")
        val draft = """
            {
              "note": {
                "title": "Legacy PDF study draft",
                "sections": [{"heading":"Source","body_markdown":"A saved study note.","source_paragraph_ids":[$reference]}]
              },
              "cards": []
            }
        """.trimIndent()
        val message = buildJsonObject { put("content", draft) }
        return """{"choices":[{"message":$message}]}"""
    }
}
