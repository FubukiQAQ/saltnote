package com.saltnote.bridge

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import uniffi.saltnote_ffi.FfiException
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

class DesktopBridgeE2ETest {

    private class InMemorySecretVault : SecretVault {
        private val map = mutableMapOf<String, String>()
        private val accesses = AtomicInteger()
        val accessCount: Int get() = accesses.get()

        fun snapshot(): Map<String, String> = map.toMap()

        override fun getSecret(keyRef: String): String? {
            accesses.incrementAndGet()
            return map[keyRef]
        }

        override fun putSecret(keyRef: String, secretValue: String) {
            accesses.incrementAndGet()
            map[keyRef] = secretValue
        }
        override fun deleteSecret(keyRef: String) {
            accesses.incrementAndGet()
            map.remove(keyRef)
        }
    }

    @Test
    fun modelDiscoveryUsesDraftCredentialsAndLeavesVaultUnchanged() {
        val tempVault = Files.createTempDirectory("saltnote_kt_discovery_").toFile()
        try {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            try {
                val requests = LinkedBlockingQueue<Triple<String, String, String?>>()
                fun serveCatalog(path: String, body: String) {
                    server.createContext(path) { exchange ->
                        requests.add(Triple(
                            exchange.requestMethod,
                            exchange.requestURI.toString(),
                            exchange.requestHeaders.getFirst("Authorization"),
                        ))
                        exchange.responseHeaders.set("Content-Type", "application/json")
                        val bytes = body.toByteArray()
                        exchange.sendResponseHeaders(200, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                    }
                }
                serveCatalog(
                    "/gateway/openai/v1/models",
                    """{"data":[{"id":"gateway-chat","display_name":"Gateway Chat","owned_by":"gateway","capabilities":["text"]}]}""",
                )
                serveCatalog("/ollama/api/tags", """{"models":[{"name":"local:latest"},{"model":"fallback:latest"}]}""")
                server.start()

                val secrets = InMemorySecretVault()
                val keyRef = "vault://openai_api_key"
                secrets.putSecret(keyRef, "saved-key")
                val routerFile = tempVault.resolve(".saltnote/config/router.json")
                val baseUrl = "http://127.0.0.1:${server.address.port}"
                openSaltNoteClient(tempVault.absolutePath, "Kotlin discovery test", secrets).use { client ->
                    val routerBefore = routerFile.readBytes()
                    val modifiedBefore = Files.getLastModifiedTime(routerFile.toPath())
                    val secretsBefore = secrets.snapshot()
                    val secretAccessesBefore = secrets.accessCount

                    val openAi = client.discoverProviderModels(
                        kind = "open_ai_compatible",
                        baseUrl = "$baseUrl/gateway/openai/v1/",
                        apiKeyRef = keyRef,
                        apiKeyOverride = "kotlin-draft-key",
                    )
                    val gatewayModel = DiscoveredModelDto("gateway-chat", "Gateway Chat", listOf("text"), "gateway")
                    assertEquals(ModelDiscoveryResultDto(listOf(gatewayModel)), openAi)
                    val ollama = client.discoverProviderModels(kind = "ollama_local", baseUrl = "$baseUrl/ollama/v1")
                    val localModels = listOf(DiscoveredModelDto("local:latest"), DiscoveredModelDto("fallback:latest"))
                    assertEquals(ModelDiscoveryResultDto(localModels), ollama)
                    assertEquals(Triple("GET", "/gateway/openai/v1/models", "Bearer kotlin-draft-key"), requests.poll())
                    assertEquals(Triple("GET", "/ollama/api/tags", null), requests.poll())
                    assertTrue(requests.isEmpty())
                    assertArrayEquals(routerBefore, routerFile.readBytes())
                    assertEquals(modifiedBefore, Files.getLastModifiedTime(routerFile.toPath()))
                    assertEquals(secretsBefore, secrets.snapshot())
                    assertEquals(secretAccessesBefore, secrets.accessCount)
                }
            } finally {
                server.stop(0)
            }
        } finally {
            tempVault.deleteRecursively()
        }
    }

    @Test
    fun kotlinToRustUniFfiFullLoopAndPrivacyAudit() {
        val tempVault = Files.createTempDirectory("saltnote_kt_e2e_").toFile()
        try {
            val secrets = InMemorySecretVault()
            secrets.putSecret("vault://openai_api_key", "sk-TEST-ONLY-NEVER-DISK-99999")
            val client = openSaltNoteClient(
                vaultPath = tempVault.absolutePath,
                deviceName = "Kotlin-Desktop-Test",
                secretVault = secrets,
            )

            // 1. Welcome page + physical Vault structure
            val welcome = client.ensureWelcomePage()
            assertTrue(File(tempVault, "pages").isDirectory)
            assertTrue(File(tempVault, "assets").isDirectory)
            assertTrue(File(tempVault, ".saltnote/config/router.json").isFile)
            assertTrue(File(tempVault, ".saltnote/config/halo_presets.json").isFile)
            assertTrue(File(tempVault, ".saltnote/local/index.sqlite").isFile)

            // 2. Binary 16-byte LE stroke ingestion -> R-Tree query
            val pts = (0 until 20).map { i ->
                StrokeSample(x = 50f + i * 5f, y = 80f + i * 2f, pressure = 0.7f, dtMs = 4)
            }
            val ingested = client.ingestRawStroke(
                pageId = welcome.pageId,
                canvasId = "main",
                brushKind = "pen",
                colorArgb = 0xFF191C1EL,
                baseWidth = 3f,
                points = pts,
            )
            assertTrue(ingested.renderStroke.pointsXyp.size >= 12)
            val strokes = client.getCanvasStrokes(welcome.pageId, "main", 0f, 0f, 500f, 500f)
            assertEquals(1, strokes.size)

            // 3. FTS5 + prefix + CJK + symbol search
            val hits = client.searchNotes("Salt", 10)
            assertTrue(hits.any { it.pageId == welcome.pageId })
            assertTrue(client.searchNotes("双模记录", 10).any { it.pageId == welcome.pageId })
            assertTrue(client.searchNotes("#private", 10).any { it.pageId == welcome.pageId })

            // 4. FSRS card create, review, edit & tombstone delete
            val card = client.createFlashcard(welcome.pageId, null, "Loro CRDT 作用？", "多端离线无冲突协同")
            assertTrue(client.listDueCards().any { it.cardId == card.cardId })
            val afterReview = client.submitCardReview(welcome.pageId, card.cardId, 3, 2200)
            assertEquals(1, afterReview.reps)
            val updatedCard = client.updateFlashcard(welcome.pageId, card.cardId, "Loro CRDT 优势？", "零冲突离线合并")
            assertEquals("Loro CRDT 优势？", updatedCard.front)
            assertTrue(client.listAllCards().any { it.cardId == card.cardId && it.front == "Loro CRDT 优势？" && it.reps == 1 })
            client.deleteFlashcard(welcome.pageId, card.cardId)
            assertFalse(client.listAllCards().any { it.cardId == card.cardId })

            // 4b. Page creation, tag update & tombstone deletion
            val tempNote = client.createPage("待删临时页", "study", false, listOf("临时"), "临时正文")
            assertTrue(client.listPages().any { it.meta.pageId == tempNote.pageId })
            client.deletePage(tempNote.pageId)
            assertFalse(client.listPages().any { it.meta.pageId == tempNote.pageId })
            assertTrue(client.searchNotes("临时正文", 10).isEmpty())

            // 5. #private page hard-blocks cloud provider across UniFFI boundary + RouterConfig language persistence
            val rcfg = client.getRouterConfig()
            val updatedCfg = rcfg.copy(uiLanguage = "en", aiOutputLanguage = "ja")
            client.saveRouterConfig(updatedCfg)
            val reloadedCfg = client.getRouterConfig()
            assertEquals("en", reloadedCfg.uiLanguage)
            assertEquals("ja", reloadedCfg.aiOutputLanguage)

            client.updatePageMeta(welcome.pageId, isPrivate = true)
            assertThrows(Exception::class.java) {
                client.triggerTextHalo(
                    pageId = welcome.pageId,
                    presetId = "builtin.amber_expand",
                    anchorOffset = 0,
                    selectedText = "private text",
                    providerId = "openai-byok",
                    outputLanguageHint = "zh-CN",
                    listener = object : HaloStreamListener {
                        override fun onDelta(chunk: String) = Unit
                        override fun onComplete(fullMarkdown: String, halo: HaloAnnotationDto?) = Unit
                        override fun onError(code: String, message: String) = Unit
                    },
                )
            }

            // 6. Flush deltas and verify ZERO plaintext API key leakage across entire Vault!
            client.flushDeltas()
            tempVault.walkTopDown().filter { it.isFile }.forEach { f ->
                val text = runCatching { f.readText() }.getOrDefault("")
                assertFalse(text.contains("sk-TEST-ONLY"), "Plaintext API key leaked into ${f.absolutePath}")
            }

            // 7. Standard Markdown export backup
            val backupDir = Files.createTempDirectory("saltnote_md_backup_").toFile()
            try {
                val exportedCount = client.exportMarkdownBackup(backupDir.absolutePath)
                assertTrue(exportedCount >= 1)
                assertTrue(File(backupDir, "pages").listFiles().orEmpty().any { it.extension == "md" })
            } finally {
                backupDir.deleteRecursively()
            }
        } finally {
            tempVault.deleteRecursively()
        }
    }

    @Test
    fun desktopDpapiSecretVaultRoundtrip() {
        val os = System.getProperty("os.name").lowercase()
        if (!os.contains("win")) return
        val vault = DesktopSecretVault()
        val keyRef = "vault://unit_test_dpapi_key"
        val secret = "sk-dpapi-roundtrip-check-42"
        try {
            vault.putSecret(keyRef, secret)
            assertEquals(secret, vault.getSecret(keyRef))
        } finally {
            vault.deleteSecret(keyRef)
        }
    }

    @Test
    fun desktopSecretVaultPropagatesMacAndLinuxWriteFailuresWithoutLeakingSecrets() {
        val secret = "sk-never-echo-in-exception-999"
        val macFailing = DesktopSecretVault(osNameOverride = "Mac OS X") { _, _ ->
            DesktopSecretVault.CommandOutcome(
                exitCode = 36,
                output = "security: keychain locked for $secret",
            )
        }
        val macError = assertThrows(IllegalStateException::class.java) {
            macFailing.putSecret("vault://openai", secret)
        }
        assertFalse(macError.message.orEmpty().contains(secret))
        assertTrue(macError.message.orEmpty().contains("[REDACTED]"))

        // macOS delete treats exit 44 (errSecItemNotFound) as idempotent success.
        val macNotFoundDelete = DesktopSecretVault(osNameOverride = "Mac OS X") { _, _ ->
            DesktopSecretVault.CommandOutcome(exitCode = 44, output = "could not be found")
        }
        macNotFoundDelete.deleteSecret("vault://missing")

        val linuxFailing = DesktopSecretVault(osNameOverride = "Linux") { _, stdin ->
            assertEquals(secret, stdin)
            DesktopSecretVault.CommandOutcome(
                exitCode = 1,
                output = "secret-tool: cannot unlock keyring for $secret",
            )
        }
        val linuxError = assertThrows(IllegalStateException::class.java) {
            linuxFailing.putSecret("vault://openai", secret)
        }
        assertFalse(linuxError.message.orEmpty().contains(secret))
        assertTrue(linuxError.message.orEmpty().contains("[REDACTED]"))

        val linuxMissingBinary = DesktopSecretVault(osNameOverride = "Linux") { _, _ ->
            throw java.io.IOException("Cannot run program \"secret-tool\": $secret")
        }
        val launchError = assertThrows(IllegalStateException::class.java) {
            linuxMissingBinary.putSecret("vault://openai", secret)
        }
        assertFalse(launchError.message.orEmpty().contains(secret))
        assertTrue(launchError.message.orEmpty().contains("[REDACTED]"))
    }

    @Test
    fun inboxServiceAndMicroReviewSessionRoundtripOverUniFfi() = runBlocking {
        val tempVault = Files.createTempDirectory("saltnote_kt_v02_").toFile()
        try {
            val secrets = InMemorySecretVault()
            val client = openSaltNoteClient(
                vaultPath = tempVault.absolutePath,
                deviceName = "Kotlin-Phone-Test",
                secretVault = secrets,
            )

            val page = client.createPage("高数复习", "study", false, listOf("math"), "# 格林公式")
            val inboxId = client.captureInboxItem(
                InboxCaptureInputDto(
                    kind = InboxKindDto.VoiceMemo,
                    textNote = "课后思考",
                    primaryMediaBytes = "FAKE_OGG_OPUS".toByteArray(),
                    primaryMediaExt = "ogg",
                    thumbWebpBytes = null,
                    audioDurationMs = 7_500,
                    isPrivate = true,
                ),
            )
            assertTrue(inboxId.startsWith("inbx_"))

            val items = client.listInboxItems(includeArchived = false, limit = 20)
            assertEquals(1, items.size)
            assertEquals("waiting_for_lan_relay", items[0].transcriptStatus)

            // Async UniFFI enrich_item on #private offline must remain waiting_for_lan_relay
            val enriched = client.enrichInboxItem(inboxId)
            assertEquals("waiting_for_lan_relay", enriched.transcriptStatus)

            client.consumeInboxIntoPage(inboxId, page.pageId, "blk_target")
            assertTrue(client.listInboxItems(includeArchived = false, limit = 20).isEmpty())
            assertEquals("archived", client.listInboxItems(includeArchived = true, limit = 20)[0].state)

            // Micro-session plan over async IntelService
            client.createFlashcard(page.pageId, null, "格林公式条件？", "闭合光滑边界 + 偏导连续")
            val plan = client.buildMicroReviewSession(budgetSeconds = 300, energyLevel = 2, rescueMode = true)
            assertEquals(300, plan.budgetSeconds)
            assertEquals(1, plan.totalDueCount)
            assertEquals(1, plan.cards.size)
            assertEquals("高数复习", plan.cards[0].sourcePageTitle)
        } finally {
            tempVault.deleteRecursively()
        }
    }

    @Test
    fun learningFeaturesAndPrivacyOverUniFfi(): Unit = runBlocking {
        val tempVault = Files.createTempDirectory("saltnote_kt_v05_").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            val client = openSaltNoteClient(tempVault.absolutePath, "Kotlin-v05-Test", InMemorySecretVault())
            assertTrue(client.getHaloPresets().any { it.presetId == "builtin.emerald_tutor" })
            val page = client.createPage("Linear Algebra", "study", false, listOf("math"), "# Eigenvalues")
            val related = client.createPage("Matrix Notes", "study", false, listOf("math"), "")
            client.createPageDocument(related.pageId, "Diagonalization", "Characteristic polynomial factorization")

            val card = client.createEnrichedFlashcard(
                page.pageId, null, "How do you find an eigenvalue?", "Solve the characteristic equation.",
                hintText = "Start with the determinant.",
            )
            client.createFlashcard(related.pageId, null, "What factors the polynomial?", "Its roots.")
            assertEquals(2, client.getLearningInsights().totalCards)
            assertEquals(listOf("math"), client.getRelatedNotes(page.pageId).first { it.pageId == related.pageId }.sharedTags)
            val inboxId = client.captureInboxItem(
                InboxCaptureInputDto(InboxKindDto.QuickText, textNote = "Characteristic polynomial factorization"),
            )
            assertEquals(related.pageId, client.suggestInboxTargetPage(inboxId)?.pageId)
            assertEquals(CardHintResultDto("Start with the determinant.", true), client.requestCardHint(page.pageId, card.cardId))

            val split = client.applyLeechSplit(
                page.pageId, card.cardId,
                listOf(FlashcardDraftDto("What equation gives eigenvalues?", "det(A − λI) = 0")),
                misconceptionNote = "Distinguish eigenvectors from eigenvalues.",
            ).single()
            assertEquals("atomic_split", split.cardKind)
            assertFalse(client.listAllCards().any { it.cardId == card.cardId })
            val plan = client.buildFocusedMicroReviewSession(focusPageId = page.pageId, focusTag = "#MATH")
            assertEquals(listOf(split.cardId), plan.cards.map { it.cardId })

            val response = "data: {\"choices\":[{\"delta\":{\"content\":\"Start with the determinant.\"}}]}\n\ndata: [DONE]\n\n"
            server.createContext("/v1/chat/completions") { exchange ->
                exchange.requestBody.use { it.readBytes() }
                val bytes = response.toByteArray()
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            val router = client.getRouterConfig()
            client.saveRouterConfig(
                router.copy(
                    providers = router.providers + ProviderConfigDto(
                        "test-loopback", "Test loopback", "open_ai_compatible",
                        "http://127.0.0.1:${server.address.port}/v1", "test-model", "",
                    ),
                ),
            )
            val completed = CompletableDeferred<HaloAnnotationDto>()
            val listener = object : HaloStreamListener {
                override fun onDelta(chunk: String) = Unit
                override fun onComplete(fullMarkdown: String, halo: HaloAnnotationDto?) {
                    if (halo == null) {
                        completed.completeExceptionally(AssertionError("Missing Halo payload"))
                    } else {
                        completed.complete(halo)
                    }
                }

                override fun onError(code: String, message: String) {
                    completed.completeExceptionally(AssertionError("$code $message"))
                }
            }
            client.triggerTextHalo(
                page.pageId, "builtin.emerald_tutor", 0, "Eigenvalues",
                providerId = "test-loopback", listener = listener,
            )
            val halo = withTimeout(5_000) { completed.await() }
            assertEquals(listOf("user", "assistant"), halo.thread.map { it.role })
            assertEquals(1, halo.thread.last().hintLevel)

            client.updatePageMeta(page.pageId, isPrivate = true)
            assertThrows(FfiException.PrivacyBlocked::class.java) {
                client.evaluateFeynmanAnswer(page.pageId, split.cardId, "Private explanation", providerId = "openai-byok")
            }
            assertThrows(FfiException.PrivacyBlocked::class.java) {
                client.replyHaloThread(page.pageId, halo.haloId, "", quickAction = "next_hint", providerId = "openai-byok", listener = listener)
            }
            assertThrows(FfiException.PrivacyBlocked::class.java) {
                client.streamWeaknessBriefing("page", page.pageId, providerId = "openai-byok", listener = listener)
            }
        } finally {
            server.stop(0)
            tempVault.deleteRecursively()
        }
    }

    @Test
    fun materialsDualModeLifecycleAndStrictSelectionTextHalo(): Unit = runBlocking {
        val directory = Files.createTempDirectory("saltnote_kt_v05_beta_").toFile()
        val vault = directory.resolve("vault")
        val secrets = InMemorySecretVault()
        fun open() = openSaltNoteClient(vault.absolutePath, "Kotlin-v05-Beta-Test", secrets)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var client: SaltNoteClient? = null
        var reopened: SaltNoteClient? = null
        try {
            client = open()
            val mainParagraph = "MainDocumentOnlyParagraph"
            val heading = "# UnselectedHeading"
            val priorParagraph = "EarlierUnselectedParagraph"
            val selectedText = "The selected reaction"
            val nearbyParagraph = "NearbyAnchorContext"
            val docBody = "$heading\n\n$priorParagraph\n\n$selectedText\n\n$nearbyParagraph"
            val page = client.createPage("Materials lifecycle", "study", false, emptyList(), "# Main\n\n$mainParagraph")
            val doc = client.createPageDocument(page.pageId, "Lab notes", docBody)

            val slides = directory.resolve("lecture.pptx").apply { writeText("Example slides") }
            val handout = directory.resolve("handout.pdf").apply { writeText("%PDF-1.7\nExample handout") }
            val linked = client.addPageMaterialLocalLink(
                pageId = page.pageId,
                fileName = slides.name,
                fileExt = slides.extension,
                fileSizeBytes = slides.length(),
                localUriOrPath = slides.absolutePath,
                note = "Lecture notes",
            )
            assertTrue(client.flushDeltas() > 0)
            val retainedLink = client.addPageMaterialLocalLink(
                pageId = page.pageId,
                title = "Local reference",
                fileName = slides.name,
                fileExt = slides.extension,
                fileSizeBytes = slides.length(),
                localUriOrPath = slides.absolutePath,
            )
            assertEquals("local_link", linked.storageMode)
            assertEquals(slides.absolutePath, client.listPageMaterials(page.pageId).first().localUriOrPath)
            val bindings = Json.parseToJsonElement(vault.resolve(".saltnote/local/material_links.json").readText()).jsonObject
            assertEquals(slides.absolutePath, bindings.getValue(linked.materialId).jsonObject
                .getValue("local_uri_or_path").jsonPrimitive.content)

            assertTrue(client.flushDeltas() > 0)
            val snapshot = client.getPageSnapshot(page.pageId)
            assertEquals(setOf(linked.materialId, retainedLink.materialId), snapshot.materials.map { it.materialId }.toSet())
            assertFalse(Json.encodeToString(snapshot).contains(Json.encodeToString(slides.absolutePath).trim('"')))
            val deltas = vault.resolve(".saltnote/sync/deltas").walkTopDown()
                .filter { it.isFile && it.extension == "delta" }
                .map { Json.parseToJsonElement(it.readText()).jsonObject }
                .filter { it.getValue("page_id").jsonPrimitive.content == page.pageId }
                .toList()
            // The first packet carries the Loro snapshot, and the next carries incremental updates.
            assertEquals(2, deltas.size)
            deltas.forEach { delta ->
                val payload = delta.getValue("loro_bytes").jsonArray.map { it.jsonPrimitive.int.toByte() }.toByteArray()
                assertFalse(payload.decodeToString().contains(slides.absolutePath), "Local path leaked into Loro data")
            }

            val imported = client.importPageMaterialFile(page.pageId, handout.absolutePath)
            val converted = client.convertMaterialToVaultAsset(page.pageId, linked.materialId, slides.absolutePath)
            assertEquals(linked.materialId, converted.materialId)
            assertEquals(linked.note, converted.note)
            listOf(imported to handout, converted to slides).forEach { (material, source) ->
                val bytes = source.readBytes()
                val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                val path = requireNotNull(material.assetRelPath)
                assertEquals("vault_asset", material.storageMode)
                assertEquals(hash, material.assetHash)
                assertEquals("assets/${hash.take(2)}/${hash.take(16)}.${source.extension}", path)
                assertArrayEquals(bytes, vault.resolve(path).readBytes())
            }

            val updated = client.updatePageMaterial(page.pageId, converted.materialId, "Lecture slides", "Read chapter 3")
            assertEquals("Lecture slides", updated.title)
            assertEquals("Read chapter 3", updated.note)
            listOf(client.listPageMaterials(page.pageId), client.listAllMaterials()).forEach { views ->
                assertEquals(3, views.size)
                val view = views.single { it.material.materialId == updated.materialId }
                assertEquals(updated, view.material)
                assertTrue(view.vaultAssetReady)
                assertEquals(slides.absolutePath, view.localUriOrPath)
                assertEquals(null, views.single { it.material.materialId == imported.materialId }.localUriOrPath)
            }

            client.deletePageMaterial(page.pageId, imported.materialId)
            val remainingIds = setOf(updated.materialId, retainedLink.materialId)
            assertEquals(remainingIds, client.listAllMaterials().map { it.material.materialId }.toSet())
            assertTrue(client.flushDeltas() > 0)
            client.close()
            client = null
            reopened = open()
            assertEquals(remainingIds, reopened.listAllMaterials().map { it.material.materialId }.toSet())
            val reopenedViews = reopened.listPageMaterials(page.pageId).associateBy { it.material.materialId }
            assertEquals(remainingIds, reopenedViews.keys)
            assertEquals(updated, reopenedViews.getValue(updated.materialId).material)
            assertTrue(reopenedViews.getValue(updated.materialId).vaultAssetReady)
            assertEquals(slides.absolutePath, reopenedViews.getValue(updated.materialId).localUriOrPath)
            assertEquals(retainedLink, reopenedViews.getValue(retainedLink.materialId).material)
            assertEquals(slides.absolutePath, reopenedViews.getValue(retainedLink.materialId).localUriOrPath)

            val requests = LinkedBlockingQueue<String>()
            server.createContext("/v1/chat/completions") { exchange ->
                requests.add(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                val response = "data: {\"choices\":[{\"delta\":{\"content\":\"Try an example.\"}}]}\n\ndata: [DONE]\n\n"
                val bytes = response.toByteArray()
                exchange.responseHeaders.set("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            val router = reopened.getRouterConfig()
            val provider = ProviderConfigDto(
                "test-loopback", "Test loopback", "open_ai_compatible",
                "http://127.0.0.1:${server.address.port}/v1", "test-model", "",
            )
            reopened.saveRouterConfig(router.copy(providers = router.providers + provider, vaultGroundingEnabled = false))

            suspend fun requestTextHalo(selection: String, anchorOffset: Int): String {
                val complete = CompletableDeferred<Unit>()
                reopened.triggerTextHaloInDoc(
                    pageId = page.pageId,
                    docId = doc.docId,
                    presetId = "builtin.amber_expand",
                    anchorOffset = anchorOffset,
                    selectedText = selection,
                    providerId = provider.id,
                    listener = object : HaloStreamListener {
                        override fun onDelta(chunk: String) = Unit
                        override fun onComplete(fullMarkdown: String, halo: HaloAnnotationDto?) {
                            complete.complete(Unit)
                        }

                        override fun onError(code: String, message: String) {
                            complete.completeExceptionally(AssertionError("$code $message"))
                        }
                    },
                )
                withTimeout(5_000) { complete.await() }
                return Json.parseToJsonElement(requests.remove()).jsonObject.getValue("messages").jsonArray
                    .joinToString("\n") { it.jsonObject.getValue("content").jsonPrimitive.content }
            }

            val selectedRequest = requestTextHalo(selectedText, docBody.indexOf(selectedText))
            assertTrue(selectedRequest.contains(selectedText))
            listOf(heading.removePrefix("# "), priorParagraph, nearbyParagraph, mainParagraph).forEach {
                assertFalse(selectedRequest.contains(it), "Unexpected document context: $it")
            }
            val contextRequest = requestTextHalo("", docBody.indexOf(nearbyParagraph) + 5)
            assertTrue(contextRequest.contains(nearbyParagraph))
            assertFalse(contextRequest.contains(mainParagraph))
        } finally {
            runCatching { reopened?.close() }
            runCatching { client?.close() }
            server.stop(0)
            directory.deleteRecursively()
        }
    }

    @Test
    fun lanPairingAndPairedBatchInboxSyncOverUniFfi() {
        val phoneDir = Files.createTempDirectory("saltnote_kt_lan_phone_").toFile()
        val pcDir = Files.createTempDirectory("saltnote_kt_lan_pc_").toFile()
        try {
            val phone = openSaltNoteClient(
                vaultPath = phoneDir.absolutePath,
                deviceName = "Kotlin-Phone",
                secretVault = InMemorySecretVault(),
            )
            val pc = openSaltNoteClient(
                vaultPath = pcDir.absolutePath,
                deviceName = "Kotlin-PC",
                secretVault = InMemorySecretVault(),
            )

            val pcInfo = pc.startLanP2p(enableMdns = false)
            assertTrue(pcInfo.pairingToken.length >= 16)
            assertEquals(6, pcInfo.pairingPin.length)

            val pairRes = phone.pairWithLanPeer(
                host = "127.0.0.1",
                port = pcInfo.port,
                expectedFingerprint = pcInfo.fingerprint,
                pairingSecret = pcInfo.pairingToken,
            )
            assertEquals(pcInfo.deviceId, pairRes.peerDeviceId)
            assertEquals(1, phone.listPairedPeers().size)
            assertEquals(1, pc.listPairedPeers().size)

            val inboxId = phone.captureInboxItem(
                InboxCaptureInputDto(
                    kind = InboxKindDto.PhotoNote,
                    textNote = "黑板推导自动同步测试",
                    primaryMediaBytes = "FAKE_WEBP_PHOTO".toByteArray(),
                    primaryMediaExt = "webp",
                    thumbWebpBytes = "FAKE_THUMB".toByteArray(),
                    isPrivate = false,
                ),
            )
            assertTrue(inboxId.startsWith("inbx_"))

            val batch = phone.syncAllPairedLanPeers()
            assertEquals(1, batch.succeededPeers)
            assertEquals(1, batch.totalSentPackets)
            assertEquals(2, batch.totalSentAssets)
            assertEquals(1, pc.listInboxItems(includeArchived = false, limit = 20).size)
            assertTrue(pc.getInboxSyncRevision() >= 1L)

            val prefs = phone.getSyncPrefs().copy(mirrorWebdavAfterLan = true)
            phone.saveSyncPrefs(prefs)
            assertTrue(phone.getSyncPrefs().mirrorWebdavAfterLan)

            phone.stopLanP2p()
            pc.stopLanP2p()
        } finally {
            phoneDir.deleteRecursively()
            pcDir.deleteRecursively()
        }
    }

    @Test
    fun multiCanvasMultiDocSearchAndUiPrefsRoundtripOverUniFfi() {
        val tempVault = Files.createTempDirectory("saltnote_kt_v03_").toFile()
        try {
            val client = openSaltNoteClient(
                vaultPath = tempVault.absolutePath,
                deviceName = "Kotlin-v03-Test",
                secretVault = InMemorySecretVault(),
            )
            val page = client.createPage("有机化学", "study", false, listOf("chem"), "# 第一部分")
            val c2 = client.createPageCanvas(page.pageId, "合成路线草稿")
            assertTrue(c2.canvasId.startsWith("cvs_"))
            client.renamePageCanvas(page.pageId, c2.canvasId, "机理推导")

            val d2 = client.createPageDocument(page.pageId, "反应机理附页", "傅克酰基化反应与亲电取代")
            assertTrue(d2.docId.startsWith("doc_"))
            client.updatePageDocumentBody(page.pageId, d2.docId, "傅克酰基化反应与重排抑制")
            client.renamePageDocument(page.pageId, d2.docId, "重点机理")

            val snap = client.getPageSnapshot(page.pageId)
            assertEquals(2, snap.canvases.count { !it.isInline })
            assertEquals(2, snap.documents.size)
            assertEquals("机理推导", snap.canvases.first { it.canvasId == c2.canvasId }.title)
            assertEquals("重点机理", snap.documents.first { it.docId == d2.docId }.title)
            assertTrue(snap.documents.first { it.docId == d2.docId }.bodyMarkdown.contains("重排抑制"))

            // FTS5 search must hit text inside secondary sub-document
            val hits = client.searchNotes("重排抑制", 10)
            assertTrue(hits.any { it.pageId == page.pageId })

            // Local UI prefs & recent visits
            val initialPrefs = client.getUiPrefs()
            assertEquals(5, initialPrefs.penPaletteArgb.size)
            val updatedPalette = initialPrefs.penPaletteArgb.toMutableList().apply {
                this[1] = 0xFFFF6B6BL
            }
            client.saveUiPrefs(
                initialPrefs.copy(
                    penPaletteArgb = updatedPalette,
                    recentCustomColorsArgb = listOf(0xFFFF6B6BL),
                ),
            )
            client.recordPageVisit(page.pageId, "study", c2.canvasId, d2.docId)
            val card = client.createFlashcard(page.pageId, null, "傅克反应催化剂？", "无水 AlCl3")
            val prefsAfter = client.recordCardVisit(card.cardId, page.pageId)
            assertEquals(0xFFFF6B6BL, prefsAfter.penPaletteArgb[1])
            assertEquals(page.pageId, prefsAfter.recentPages.first().pageId)
            assertEquals(d2.docId, prefsAfter.recentPages.first().lastDocId)
            assertEquals(card.cardId, prefsAfter.recentCards.first().cardId)

            // Deleting secondary canvas & doc leaves primary intact
            client.deletePageCanvas(page.pageId, c2.canvasId)
            client.deletePageDocument(page.pageId, d2.docId)
            val summary = client.listPages().first { it.meta.pageId == page.pageId }
            assertEquals(1, summary.canvases.size)
            assertEquals(1, summary.documents.size)
        } finally {
            tempVault.deleteRecursively()
        }
    }
}
