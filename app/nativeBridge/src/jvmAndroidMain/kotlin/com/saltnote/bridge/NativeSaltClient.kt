package com.saltnote.bridge

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import uniffi.saltnote_ffi.FfiException
import uniffi.saltnote_ffi.HaloCancelHandle
import uniffi.saltnote_ffi.HaloStreamCallback
import uniffi.saltnote_ffi.InboxCaptureInput
import uniffi.saltnote_ffi.InboxItemView
import uniffi.saltnote_ffi.InboxKind
import uniffi.saltnote_ffi.InboxService
import uniffi.saltnote_ffi.IntelService
import uniffi.saltnote_ffi.MicroSessionPlan
import uniffi.saltnote_ffi.PlatformSecretStore
import uniffi.saltnote_ffi.ReviewCardView
import uniffi.saltnote_ffi.SaltEngine

private val saltJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

actual fun openSaltNoteClient(
    vaultPath: String,
    deviceName: String,
    secretVault: SecretVault,
): SaltNoteClient = NativeSaltNoteClient(vaultPath, deviceName, secretVault)

private class NativeSaltNoteClient(
    override val vaultPath: String,
    deviceName: String,
    override val secretVault: SecretVault,
) : SaltNoteClient {

    private val engine: SaltEngine = SaltEngine.open(
        vaultPath = vaultPath,
        deviceName = deviceName,
        secretStore = object : PlatformSecretStore {
            override fun getSecret(keyRef: String): String {
                return secretVault.getSecret(keyRef)
                    ?: throw FfiException.NotFound("Secret not configured for handle: $keyRef")
            }
        },
    )
    private val inboxService: InboxService = engine.inbox()
    private val intelService: IntelService = engine.intel()

    override fun getSyncRevision(): Long = engine.getSyncRevision().toLong()

    override fun getInboxSyncRevision(): Long = engine.getInboxSyncRevision().toLong()

    override fun getDeviceState(): DeviceStateDto =
        saltJson.decodeFromString(engine.getDeviceStateJson())

    override fun listPages(): List<PageSummaryDto> =
        saltJson.decodeFromString(engine.listPagesJson())

    override fun ensureWelcomePage(): PageMetaDto =
        saltJson.decodeFromString(engine.ensureWelcomePageJson())

    override fun createPage(
        title: String,
        mode: String,
        isPrivate: Boolean,
        tags: List<String>,
        initialMarkdown: String,
    ): PageMetaDto = saltJson.decodeFromString(
        engine.createPage(
            title = title,
            mode = mode,
            isPrivate = isPrivate,
            tagsJson = saltJson.encodeToString(tags),
            initialMarkdown = initialMarkdown,
        ),
    )

    override fun getPageSnapshot(pageId: String): PageSnapshotDto =
        saltJson.decodeFromString(engine.getPageSnapshotJson(pageId))

    override fun updatePageMeta(
        pageId: String,
        title: String?,
        mode: String?,
        isPrivate: Boolean?,
        tags: List<String>?,
    ): PageMetaDto = saltJson.decodeFromString(
        engine.updatePageMeta(
            pageId = pageId,
            title = title,
            mode = mode,
            isPrivate = isPrivate,
            tagsJson = tags?.let { saltJson.encodeToString(it) },
        ),
    )

    override fun updatePageBody(pageId: String, markdown: String) {
        engine.updatePageBody(pageId, markdown)
    }

    override fun deletePage(pageId: String) {
        engine.deletePage(pageId)
    }

    override fun createPageCanvas(pageId: String, title: String?): CanvasSnapshotDto =
        saltJson.decodeFromString(engine.createPageCanvas(pageId, title))

    override fun renamePageCanvas(pageId: String, canvasId: String, title: String) {
        engine.renamePageCanvas(pageId, canvasId, title)
    }

    override fun deletePageCanvas(pageId: String, canvasId: String) {
        engine.deletePageCanvas(pageId, canvasId)
    }

    override fun createPageDocument(
        pageId: String,
        title: String?,
        initialMarkdown: String,
    ): PageDocumentSnapshotDto =
        saltJson.decodeFromString(engine.createPageDocument(pageId, title, initialMarkdown))

    override fun updatePageDocumentBody(pageId: String, docId: String, markdown: String) {
        engine.updatePageDocumentBody(pageId, docId, markdown)
    }

    override fun renamePageDocument(pageId: String, docId: String, title: String) {
        engine.renamePageDocument(pageId, docId, title)
    }

    override fun deletePageDocument(pageId: String, docId: String) {
        engine.deletePageDocument(pageId, docId)
    }

    override fun addPageMaterialLocalLink(
        pageId: String,
        title: String?,
        fileName: String,
        fileExt: String,
        mimeType: String?,
        fileSizeBytes: Long,
        localUriOrPath: String,
        note: String,
    ): PageMaterialDto = saltJson.decodeFromString(
        engine.addPageMaterialLocalLinkJson(
            pageId, title, fileName, fileExt, mimeType, fileSizeBytes.coerceAtLeast(0L).toULong(), localUriOrPath, note,
        ),
    )

    override fun importPageMaterialFile(
        pageId: String,
        sourceFilePath: String,
        title: String?,
        fileName: String?,
        mimeType: String?,
        note: String,
    ): PageMaterialDto = saltJson.decodeFromString(
        engine.importPageMaterialFileJson(pageId, sourceFilePath, title, fileName, mimeType, note),
    )

    override fun convertMaterialToVaultAsset(
        pageId: String,
        materialId: String,
        sourceFilePath: String,
    ): PageMaterialDto = saltJson.decodeFromString(
        engine.convertMaterialToVaultAssetJson(pageId, materialId, sourceFilePath),
    )

    override fun rebindLocalMaterialLink(materialId: String, localUriOrPath: String) {
        engine.rebindLocalMaterialLink(materialId, localUriOrPath)
    }

    override fun updatePageMaterial(
        pageId: String,
        materialId: String,
        title: String?,
        note: String?,
    ): PageMaterialDto = saltJson.decodeFromString(
        engine.updatePageMaterialJson(pageId, materialId, title, note),
    )

    override fun deletePageMaterial(pageId: String, materialId: String) {
        engine.deletePageMaterial(pageId, materialId)
    }

    override fun listPageMaterials(pageId: String): List<MaterialItemViewDto> =
        saltJson.decodeFromString(engine.listPageMaterialsJson(pageId))

    override fun listAllMaterials(): List<MaterialItemViewDto> =
        saltJson.decodeFromString(engine.listAllMaterialsJson())

    override fun getUiPrefs(): LocalUiPrefsDto =
        saltJson.decodeFromString(engine.getUiPrefsJson())

    override fun saveUiPrefs(prefs: LocalUiPrefsDto) {
        engine.saveUiPrefsJson(saltJson.encodeToString(prefs))
    }

    override fun recordPageVisit(
        pageId: String,
        mode: String?,
        canvasId: String?,
        docId: String?,
    ): LocalUiPrefsDto =
        saltJson.decodeFromString(engine.recordPageVisitJson(pageId, mode, canvasId, docId))

    override fun recordCardVisit(cardId: String, pageId: String): LocalUiPrefsDto =
        saltJson.decodeFromString(engine.recordCardVisitJson(cardId, pageId))

    override fun flushDeltas(): Int = engine.flushDeltas().toInt()

    override fun exportMarkdownBackup(targetDir: String): Int =
        engine.exportMarkdownBackup(targetDir).toInt()

    override fun ingestRawStroke(
        pageId: String,
        canvasId: String,
        brushKind: String,
        colorArgb: Long,
        baseWidth: Float,
        points: List<StrokeSample>,
    ): StrokeIngestResponseDto {
        val raw = encodeStrokePointsLe(points)
        val json = engine.ingestRawStroke(
            pageId = pageId,
            canvasId = canvasId,
            brushKind = brushKind,
            colorArgb = colorArgb.toUInt(),
            baseWidth = baseWidth,
            rawPointsLe = raw,
        )
        return saltJson.decodeFromString(json)
    }

    override fun getCanvasStrokes(
        pageId: String,
        canvasId: String,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
    ): List<RenderStrokeDto> = saltJson.decodeFromString(
        engine.getCanvasStrokes(pageId, canvasId, minX, minY, maxX, maxY),
    )

    override fun getCanvasMeshes(
        pageId: String,
        canvasId: String,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        lodZoom: Float,
    ): List<TessellatedMeshDto> = saltJson.decodeFromString(
        engine.getCanvasMeshes(pageId, canvasId, minX, minY, maxX, maxY, lodZoom),
    )

    override fun eraseStrokesAt(
        pageId: String,
        canvasId: String,
        x: Float,
        y: Float,
        radius: Float,
    ): List<String> = engine.eraseStrokesAt(pageId, canvasId, x, y, radius)

    override fun insertCanvasImage(
        pageId: String,
        canvasId: String,
        rawImageBytes: ByteArray,
        x: Float,
        y: Float,
        maxWidth: Float,
    ): CanvasImageNodeDto = saltJson.decodeFromString(
        engine.insertCanvasImage(pageId, canvasId, rawImageBytes, x, y, maxWidth),
    )

    override fun updateCanvasImageTransform(
        pageId: String,
        canvasId: String,
        imageId: String,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        deleted: Boolean,
    ): CanvasImageNodeDto = saltJson.decodeFromString(
        engine.updateCanvasImageTransform(pageId, canvasId, imageId, x, y, width, height, deleted),
    )

    override fun getHaloPresets(): List<HaloPresetDto> =
        saltJson.decodeFromString(engine.getHaloPresetsJson())

    override fun triggerCanvasHalo(
        pageId: String,
        canvasId: String,
        presetId: String,
        lassoPoints: List<StrokeSample>,
        providerId: String?,
        outputLanguageHint: String?,
        listener: HaloStreamListener,
    ): CancelHandle {
        val raw = encodeStrokePointsLe(lassoPoints)
        val handle = engine.triggerCanvasHalo(
            pageId = pageId,
            canvasId = canvasId,
            presetId = presetId,
            lassoPointsLe = raw,
            providerId = providerId,
            outputLanguageHint = outputLanguageHint,
            callback = wrapCallback(listener),
        )
        return NativeCancelHandle(handle)
    }

    override fun triggerTextHalo(
        pageId: String,
        presetId: String,
        anchorOffset: Int,
        selectedText: String,
        providerId: String?,
        outputLanguageHint: String?,
        listener: HaloStreamListener,
    ): CancelHandle {
        val handle = engine.triggerTextHalo(
            pageId = pageId,
            presetId = presetId,
            anchorOffset = anchorOffset.coerceAtLeast(0).toUInt(),
            selectedText = selectedText,
            providerId = providerId,
            outputLanguageHint = outputLanguageHint,
            callback = wrapCallback(listener),
        )
        return NativeCancelHandle(handle)
    }

    override fun triggerTextHaloInDoc(
        pageId: String,
        docId: String,
        presetId: String,
        anchorOffset: Int,
        selectedText: String,
        providerId: String?,
        outputLanguageHint: String?,
        listener: HaloStreamListener,
    ): CancelHandle {
        val handle = engine.triggerTextHaloInDoc(
            pageId = pageId,
            docId = docId,
            presetId = presetId,
            anchorOffset = anchorOffset.coerceAtLeast(0).toUInt(),
            selectedText = selectedText,
            providerId = providerId,
            outputLanguageHint = outputLanguageHint,
            callback = wrapCallback(listener),
        )
        return NativeCancelHandle(handle)
    }

    override fun triggerInboxHalo(
        inboxId: String,
        pageId: String,
        presetId: String,
        providerId: String?,
        outputLanguageHint: String?,
        listener: HaloStreamListener,
    ): CancelHandle {
        val handle = engine.triggerInboxHalo(
            inboxId = inboxId,
            pageId = pageId,
            presetId = presetId,
            providerId = providerId,
            outputLanguageHint = outputLanguageHint,
            callback = wrapCallback(listener),
        )
        return NativeCancelHandle(handle)
    }

    override fun replyHaloThread(
        pageId: String,
        haloId: String,
        userMessage: String,
        quickAction: String?,
        providerId: String?,
        outputLanguageHint: String?,
        listener: HaloStreamListener,
    ): CancelHandle = NativeCancelHandle(
        engine.replyHaloThread(pageId, haloId, userMessage, quickAction, providerId, outputLanguageHint, wrapCallback(listener)),
    )

    override fun crystallizeHaloMisconceptionCards(
        pageId: String,
        haloId: String,
        providerId: String?,
        outputLanguageHint: String?,
    ): List<FlashcardDraftDto> = saltJson.decodeFromString(
        engine.crystallizeHaloMisconceptionCardsJson(pageId, haloId, providerId, outputLanguageHint),
    )

    override fun updateHaloPin(pageId: String, haloId: String, pinX: Float, pinY: Float): HaloAnnotationDto =
        saltJson.decodeFromString(engine.updateHaloPin(pageId, haloId, pinX, pinY))

    override fun fuseHaloIntoBody(pageId: String, haloId: String): String =
        engine.fuseHaloIntoBody(pageId, haloId)

    override fun fuseHaloIntoDocument(pageId: String, haloId: String, docId: String?): String =
        engine.fuseHaloIntoDocument(pageId, haloId, docId)

    override fun toggleHaloCollapsed(pageId: String, haloId: String, collapsed: Boolean) {
        engine.toggleHaloCollapsed(pageId, haloId, collapsed)
    }

    override fun deleteHalo(pageId: String, haloId: String) {
        engine.deleteHalo(pageId, haloId)
    }

    override fun parseFlashcardDrafts(rawOutput: String): List<FlashcardDraftDto> =
        saltJson.decodeFromString(engine.parseFlashcardDraftsJson(rawOutput))

    override fun getRouterConfig(): RouterConfigDto =
        saltJson.decodeFromString(engine.getRouterConfigJson())

    override fun saveRouterConfig(config: RouterConfigDto) {
        engine.saveRouterConfigJson(saltJson.encodeToString(config))
    }

    override fun testProviderConnection(providerId: String): ConnectivityTestResultDto =
        saltJson.decodeFromString(engine.testProviderConnectionJson(providerId))

    override fun searchNotes(query: String, limit: Int): List<SearchHitDto> =
        saltJson.decodeFromString(engine.searchNotesJson(query, limit.coerceIn(1, 200).toUInt()))

    override fun getRelatedNotes(pageId: String, limit: Int): List<RelatedNoteSparkDto> =
        saltJson.decodeFromString(engine.getRelatedNotesJson(pageId, limit.coerceIn(1, 20).toUInt()))

    override fun getLearningInsights(): LearningInsightsSummaryDto =
        saltJson.decodeFromString(engine.getLearningInsightsJson())

    override fun streamWeaknessBriefing(
        scopeType: String,
        scopeKey: String,
        providerId: String?,
        outputLanguageHint: String?,
        listener: HaloStreamListener,
    ): CancelHandle = NativeCancelHandle(
        engine.streamWeaknessBriefing(scopeType, scopeKey, providerId, outputLanguageHint, wrapCallback(listener)),
    )

    override fun syncVaultEmbeddings(providerId: String?): EmbeddingSyncReportDto =
        saltJson.decodeFromString(engine.syncVaultEmbeddingsJson(providerId))

    override fun createFlashcard(
        pageId: String,
        anchorHaloId: String?,
        front: String,
        back: String,
    ): FlashCardDto = saltJson.decodeFromString(
        engine.createFlashcard(pageId, anchorHaloId, front, back),
    )

    override fun createEnrichedFlashcard(
        pageId: String,
        anchorHaloId: String?,
        front: String,
        back: String,
        cardKind: String,
        hintText: String?,
        misconceptionNote: String?,
    ): FlashCardDto = saltJson.decodeFromString(
        engine.createEnrichedFlashcard(pageId, anchorHaloId, front, back, cardKind, hintText, misconceptionNote),
    )

    override fun requestCardHint(
        pageId: String,
        cardId: String,
        forceRefresh: Boolean,
        providerId: String?,
        outputLanguageHint: String?,
    ): CardHintResultDto = saltJson.decodeFromString(
        engine.requestCardHintJson(pageId, cardId, forceRefresh, providerId, outputLanguageHint),
    )

    override fun evaluateFeynmanAnswer(
        pageId: String,
        cardId: String,
        userExplanation: String,
        providerId: String?,
        outputLanguageHint: String?,
    ): FeynmanEvaluationDto = saltJson.decodeFromString(
        engine.evaluateFeynmanAnswerJson(pageId, cardId, userExplanation, providerId, outputLanguageHint),
    )

    override fun generateTransferQuiz(
        pageId: String,
        cardId: String,
        providerId: String?,
        outputLanguageHint: String?,
    ): TransferQuizItemDto = saltJson.decodeFromString(
        engine.generateTransferQuizJson(pageId, cardId, providerId, outputLanguageHint),
    )

    override fun proposeLeechRemediation(
        pageId: String,
        cardId: String,
        providerId: String?,
        outputLanguageHint: String?,
    ): LeechSplitProposalDto = saltJson.decodeFromString(
        engine.proposeLeechRemediationJson(pageId, cardId, providerId, outputLanguageHint),
    )

    override fun applyLeechSplit(
        pageId: String,
        originalCardId: String,
        drafts: List<FlashcardDraftDto>,
        misconceptionNote: String?,
    ): List<FlashCardDto> = saltJson.decodeFromString(
        engine.applyLeechSplitJson(pageId, originalCardId, saltJson.encodeToString(drafts), misconceptionNote),
    )

    override fun updateFlashcard(
        pageId: String,
        cardId: String,
        front: String,
        back: String,
    ): FlashCardDto = saltJson.decodeFromString(
        engine.updateFlashcard(pageId, cardId, front, back),
    )

    override fun deleteFlashcard(pageId: String, cardId: String) {
        engine.deleteFlashcard(pageId, cardId)
    }

    override fun listDueCards(): List<FsrsCardStateDto> =
        saltJson.decodeFromString(engine.listDueCardsJson())

    override fun listAllCards(): List<FsrsCardStateDto> =
        saltJson.decodeFromString(engine.listAllCardsJson())

    override fun submitCardReview(
        pageId: String,
        cardId: String,
        rating: Int,
        durationMs: Int,
    ): FsrsCardStateDto = saltJson.decodeFromString(
        engine.submitCardReview(pageId, cardId, rating.coerceIn(1, 4).toUByte(), durationMs.coerceAtLeast(0).toUInt()),
    )

    override fun getWebDavConfig(): WebDavConfigDto =
        saltJson.decodeFromString(engine.getWebdavConfigJson())

    override fun saveWebDavConfig(config: WebDavConfigDto) {
        engine.saveWebdavConfigJson(saltJson.encodeToString(config))
    }

    override fun syncWebDavNow(isMetered: Boolean): SyncReportDto =
        saltJson.decodeFromString(engine.syncWebdavWithPolicyJson(isMetered))

    override fun startLanP2p(enableMdns: Boolean): LanNodeInfoDto =
        saltJson.decodeFromString(engine.startLanP2p(enableMdns))

    override fun stopLanP2p() {
        engine.stopLanP2p()
    }

    override fun listLanPeers(): List<LanPeerInfoDto> =
        saltJson.decodeFromString(engine.listLanPeersJson())

    override fun syncWithLanPeer(
        host: String,
        port: Int,
        expectedFingerprint: String,
    ): P2pSyncResultDto {
        require(port in 1..65535) { "Invalid LAN peer port: $port" }
        return saltJson.decodeFromString(
            engine.syncWithLanPeerJson(host, port.toUShort(), expectedFingerprint),
        )
    }

    override fun getSyncPrefs(): LocalSyncPrefsDto =
        saltJson.decodeFromString(engine.getSyncPrefsJson())

    override fun saveSyncPrefs(prefs: LocalSyncPrefsDto) {
        engine.saveSyncPrefsJson(saltJson.encodeToString(prefs))
    }

    override fun listPairedPeers(): List<PairedPeerDto> =
        saltJson.decodeFromString(engine.listPairedPeersJson())

    override fun removePairedPeer(deviceId: String) {
        engine.removePairedPeer(deviceId)
    }

    override fun setPairedPeerAutoSync(deviceId: String, enabled: Boolean) {
        engine.setPairedPeerAutoSync(deviceId, enabled)
    }

    override fun rotateLanPairingInfo(): LanNodeInfoDto =
        saltJson.decodeFromString(engine.rotateLanPairingInfoJson())

    override fun refreshLanNetwork(): LanNodeInfoDto? = runCatching {
        saltJson.decodeFromString<LanNodeInfoDto>(engine.refreshLanNetworkJson())
    }.getOrNull()

    override fun pairWithLanPeer(
        host: String,
        port: Int,
        expectedFingerprint: String,
        pairingSecret: String,
    ): P2pSyncResultDto {
        require(port in 1..65535) { "Invalid LAN peer port: $port" }
        return saltJson.decodeFromString(
            engine.pairWithLanPeerJson(host, port.toUShort(), expectedFingerprint, pairingSecret),
        )
    }

    override fun syncAllPairedLanPeers(): LanBatchSyncReportDto =
        saltJson.decodeFromString(engine.syncAllPairedLanPeersJson())

    override fun captureInboxItem(input: InboxCaptureInputDto): String =
        inboxService.captureItem(
            InboxCaptureInput(
                kind = input.kind.toUniffi(),
                textNote = input.textNote,
                primaryMediaBytes = input.primaryMediaBytes,
                primaryMediaExt = input.primaryMediaExt,
                thumbWebpBytes = input.thumbWebpBytes,
                audioDurationMs = input.audioDurationMs.coerceAtLeast(0).toUInt(),
                isPrivate = input.isPrivate,
            ),
        )

    override fun listInboxItems(includeArchived: Boolean, limit: Int): List<InboxItemViewDto> =
        inboxService.listItems(includeArchived, limit.coerceAtLeast(1).toUInt()).map { it.toDto() }

    override suspend fun enrichInboxItem(inboxId: String): InboxItemViewDto =
        inboxService.enrichItem(inboxId).toDto()

    override fun consumeInboxIntoPage(inboxId: String, targetPageId: String, targetBlockId: String) {
        inboxService.consumeIntoPage(inboxId, targetPageId, targetBlockId)
    }

    override fun setInboxItemPrivate(inboxId: String, isPrivate: Boolean): InboxItemViewDto =
        inboxService.setPrivate(inboxId, isPrivate).toDto()

    override fun deleteInboxItem(inboxId: String) {
        inboxService.deleteItem(inboxId)
    }

    override fun suggestInboxTargetPage(inboxId: String): InboxPageSuggestionDto? =
        saltJson.decodeFromString(engine.suggestInboxTargetPageJson(inboxId))

    override suspend fun buildMicroReviewSession(
        budgetSeconds: Int,
        energyLevel: Int,
        rescueMode: Boolean,
    ): MicroSessionPlanDto =
        intelService.buildMicroReviewSession(
            budgetSeconds = budgetSeconds.coerceAtLeast(60).toUInt(),
            energyLevel = energyLevel.coerceIn(1, 3).toUByte(),
            rescueMode = rescueMode,
        ).toDto()

    override suspend fun buildFocusedMicroReviewSession(
        budgetSeconds: Int,
        energyLevel: Int,
        rescueMode: Boolean,
        focusPageId: String?,
        focusTag: String?,
    ): MicroSessionPlanDto =
        intelService.buildFocusedMicroReviewSession(
            budgetSeconds = budgetSeconds.coerceAtLeast(60).toUInt(),
            energyLevel = energyLevel.coerceIn(1, 3).toUByte(),
            rescueMode = rescueMode,
            focusPageId = focusPageId,
            focusTag = focusTag,
        ).toDto()

    override fun redactLogText(raw: String): String = engine.redactLogText(raw)

    private fun wrapCallback(listener: HaloStreamListener): HaloStreamCallback =
        object : HaloStreamCallback {
            override fun onDelta(chunk: String) {
                listener.onDelta(chunk)
            }

            override fun onComplete(fullMarkdown: String, haloJson: String) {
                val parsed = runCatching {
                    saltJson.decodeFromString<HaloAnnotationDto>(haloJson)
                }.getOrNull()
                listener.onComplete(fullMarkdown, parsed)
            }

            override fun onError(code: String, message: String) {
                listener.onError(code, message)
            }
        }
}

private class NativeCancelHandle(private val handle: HaloCancelHandle) : CancelHandle {
    override fun cancel() = handle.cancel()
    override fun isCancelled(): Boolean = handle.isCancelled()
}

private fun InboxKindDto.toUniffi(): InboxKind = when (this) {
    InboxKindDto.QuickText -> InboxKind.QUICK_TEXT
    InboxKindDto.PhotoNote -> InboxKind.PHOTO_NOTE
    InboxKindDto.VoiceMemo -> InboxKind.VOICE_MEMO
    InboxKindDto.WebClip -> InboxKind.WEB_CLIP
}

private fun InboxKind.toDto(): InboxKindDto = when (this) {
    InboxKind.QUICK_TEXT -> InboxKindDto.QuickText
    InboxKind.PHOTO_NOTE -> InboxKindDto.PhotoNote
    InboxKind.VOICE_MEMO -> InboxKindDto.VoiceMemo
    InboxKind.WEB_CLIP -> InboxKindDto.WebClip
}

private fun InboxItemView.toDto(): InboxItemViewDto = InboxItemViewDto(
    inboxId = inboxId,
    kind = kind.toDto(),
    createdAtUtc = createdAtUtc,
    isPrivate = isPrivate,
    state = state,
    textNote = textNote,
    transcriptText = transcriptText,
    summaryText = summaryText,
    autoTags = autoTags,
    transcriptStatus = transcriptStatus,
    thumbAssetPath = thumbAssetPath,
    primaryAssetPath = primaryAssetPath,
    audioDurationMs = audioDurationMs.toInt(),
    consumedPageId = consumedPageId,
    consumedBlockId = consumedBlockId,
)

private fun MicroSessionPlan.toDto(): MicroSessionPlanDto = MicroSessionPlanDto(
    sessionId = sessionId,
    budgetSeconds = budgetSeconds.toInt(),
    estimatedSeconds = estimatedSeconds.toInt(),
    cards = cards.map { it.toDto() },
    totalDueCount = totalDueCount.toInt(),
)

private fun ReviewCardView.toDto(): ReviewCardViewDto = ReviewCardViewDto(
    cardId = cardId,
    pageId = pageId,
    anchorHaloId = anchorHaloId,
    front = front,
    back = back,
    stability = stability,
    difficulty = difficulty,
    reps = reps.toInt(),
    lapses = lapses.toInt(),
    state = state.toInt(),
    lastReviewUtc = lastReviewUtc,
    dueAtUtc = dueAtUtc,
    retrievability = retrievability,
    sourcePageTitle = sourcePageTitle,
    sliceAssetPath = sliceAssetPath,
    contextExcerpt = contextExcerpt,
)
