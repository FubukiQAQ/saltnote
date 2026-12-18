package com.saltnote.bridge

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.SerializationException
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
import uniffi.saltnote_ffi.VaultRecoveryService
import uniffi.saltnote_ffi.StudyProgressListener as NativeStudyProgressListener
import uniffi.saltnote_ffi.WorkflowProgressListener as NativeWorkflowProgressListener

private val saltJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

actual fun openSaltNoteClient(
    vaultPath: String,
    deviceName: String,
    secretVault: SecretVault,
): SaltNoteClient = NativeSaltNoteClient(vaultPath, deviceName, secretVault)

actual fun openVaultRecoveryClient(): VaultRecoveryClient = NativeVaultRecoveryClient()

private class NativeVaultRecoveryClient : VaultRecoveryClient {
    private val service = VaultRecoveryService()

    override fun close() {
        service.close()
    }

    override fun inspectVault(vaultPath: String): VaultInspectionReportDto =
        saltJson.decodeFromString(service.inspectVaultJson(vaultPath))

    override fun createUpgradeCheckpoint(
        vaultPath: String,
        checkpointDir: String,
    ): UpgradeCheckpointInfoDto =
        saltJson.decodeFromString(service.createUpgradeCheckpointJson(vaultPath, checkpointDir))

    override fun rollbackUpgradeCheckpoint(
        vaultPath: String,
        checkpointDir: String,
    ): UpgradeCheckpointInfoDto =
        saltJson.decodeFromString(service.rollbackUpgradeCheckpointJson(vaultPath, checkpointDir))

    override fun verifyBackup(archivePath: String, passphrase: String?): BackupVerifyResultDto =
        saltJson.decodeFromString(service.verifyBackupJson(archivePath, passphrase))

    override fun stageRestore(
        archivePath: String,
        passphrase: String?,
        stagingParentDir: String,
        deviceName: String,
    ): RestoreStageResultDto =
        saltJson.decodeFromString(
            service.stageRestoreJson(archivePath, passphrase, stagingParentDir, deviceName),
        )

    override fun activateRestore(restoreId: String, finalDir: String): RestoreActivationResultDto =
        saltJson.decodeFromString(service.activateRestoreJson(restoreId, finalDir))
}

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

    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            engine.shutdownPdfReaders()
        } finally {
            runCatching { inboxService.close() }
            runCatching { intelService.close() }
            engine.close()
        }
    }

    private fun workflowListener(listener: WorkflowProgressListener): NativeWorkflowProgressListener {
        val clientClosed = closed
        return object : NativeWorkflowProgressListener {
            override fun onProgress(runId: String, stepId: String, status: String) {
                if (clientClosed.get()) return
                try {
                    listener.onProgress(runId, stepId, status)
                } catch (_: Exception) {
                    // Progress is advisory and can arrive on a Rust worker thread.
                }
            }
        }
    }

    private inline fun <T> workflow(action: () -> T): T {
        try {
            return action()
        } catch (error: FfiException) {
            throw WorkflowException(error.wireCode(), error.message)
        }
    }

    private fun FfiException.wireCode(): String = when (this) {
        is FfiException.PdfExtraction -> code
        is FfiException.Conflict -> "conflict"
        is FfiException.InvalidInput -> "invalid_input"
        is FfiException.InvalidStudyDraft -> "invalid_study_draft"
        is FfiException.PrivacyBlocked -> "privacy_blocked"
        is FfiException.NotFound -> "not_found"
        is FfiException.Cancelled -> "cancelled"
        is FfiException.Internal -> "internal"
    }

    private inline fun <T> reader(action: () -> T): T {
        try {
            return action()
        } catch (error: FfiException) {
            throw ReaderException(error.wireCode(), error.message)
        }
    }

    override fun listWorkflowNodeTypes(): List<NodeDescriptor> = workflow {
        saltJson.decodeFromString(engine.listWorkflowNodeTypesJson())
    }

    override fun listWorkflowTemplates(): List<WorkflowDefinition> = workflow {
        saltJson.decodeFromString(engine.listWorkflowTemplatesJson())
    }

    override fun saveWorkflowTemplate(definition: WorkflowDefinition): WorkflowDefinition = workflow {
        saltJson.decodeFromString(engine.saveWorkflowTemplateJson(saltJson.encodeToString(definition)))
    }

    override fun deleteWorkflowTemplate(templateId: String) = workflow { engine.deleteWorkflowTemplate(templateId) }

    override fun validateWorkflow(definition: WorkflowDefinition) = workflow {
        engine.validateWorkflowJson(saltJson.encodeToString(definition))
    }

    override fun startPdfWorkflow(request: StartPdfWorkflowRequest, stagedSourcePath: String?, listener: WorkflowProgressListener): String =
        workflow { engine.startPdfWorkflow(saltJson.encodeToString(request), stagedSourcePath, workflowListener(listener)) }

    override fun confirmPartialExtraction(runId: String, confirmedPageIndices: List<Int>, listener: WorkflowProgressListener) = workflow {
        engine.confirmPartialExtraction(runId, confirmedPageIndices.map(::workflowPageIndex), workflowListener(listener))
    }

    override fun retryWorkflowGeneration(runId: String, override: GenerationOverride, listener: WorkflowProgressListener) = workflow {
        engine.retryWorkflowGeneration(runId, saltJson.encodeToString(override), workflowListener(listener))
    }

    override fun getWorkflowRun(runId: String): WorkflowRun = workflow {
        saltJson.decodeFromString(engine.getWorkflowRunJson(runId))
    }

    override fun listWorkflowRuns(materialId: String?): List<WorkflowRun> = workflow {
        saltJson.decodeFromString(engine.listWorkflowRunsJson(materialId))
    }

    override fun getWorkflowExtractedPages(runId: String): List<PdfPageText> = workflow {
        saltJson.decodeFromString(engine.getWorkflowExtractedPagesJson(runId))
    }

    override fun extractMaterialPdfPage(materialId: String, stagedSourcePath: String?, pageIndex: Int): PdfPageText = workflow {
        saltJson.decodeFromString(engine.extractMaterialPdfPageJson(materialId, stagedSourcePath, workflowPageIndex(pageIndex)))
    }

    override fun cancelWorkflow(runId: String) = workflow { engine.cancelWorkflow(runId) }

    override fun discardWorkflowRun(runId: String) = workflow { engine.discardWorkflowRun(runId) }

    override fun cleanupWorkflowCache(materialId: String?, maxCacheBytes: ULong?): CacheCleanup = workflow {
        saltJson.decodeFromString(engine.cleanupWorkflowCacheJson(materialId, maxCacheBytes))
    }

    override fun updateWorkflowReview(runId: String, expectedDraftRevision: UInt, update: WorkflowReviewUpdate): WorkflowRun = workflow {
        saltJson.decodeFromString(engine.updateWorkflowReviewJson(runId, expectedDraftRevision, saltJson.encodeToString(update)))
    }

    override fun commitWorkflowReview(runId: String, expectedDraftRevision: UInt): WorkflowCommitResult = workflow {
        saltJson.decodeFromString(engine.commitWorkflowReviewJson(runId, expectedDraftRevision))
    }

    override fun resolveMaterialSource(materialId: String, refId: String, stagedLocalPath: String?): ResolvedMaterialSource = workflow {
        saltJson.decodeFromString(engine.resolveMaterialSourceJson(materialId, refId, stagedLocalPath))
    }

    override fun getCardMaterialSources(pageId: String, cardId: String): List<CardMaterialSourceSummary> = workflow {
        saltJson.decodeFromString(engine.getCardMaterialSourcesJson(pageId, cardId))
    }

    override fun listMaterialBacklinks(request: ListMaterialBacklinksRequest): ListMaterialBacklinksResult = workflow {
        saltJson.decodeFromString(engine.listMaterialBacklinksJson(saltJson.encodeToString(request)))
    }

    override fun getMaterialAtlas(request: MaterialAtlasRequestDto): MaterialAtlasSummaryDto = workflow {
        saltJson.decodeFromString(engine.getMaterialAtlasJson(saltJson.encodeToString(request)))
    }

    override fun getMaterialAtlasPageDetail(
        materialId: String,
        sourceHash: String,
        pageIndex: Int,
        asOfUtcMs: Long?,
        includePrivate: Boolean,
    ): AtlasPageDetailDto = workflow {
        saltJson.decodeFromString(
            engine.getMaterialAtlasPageDetailJson(
                materialId,
                sourceHash,
                pageIndex.toUInt(),
                asOfUtcMs,
                includePrivate,
            ),
        )
    }

    override fun attachCardMaterialSources(
        pageId: String,
        cardId: String,
        refIds: List<String>,
    ): List<CardMaterialSourceSummary> = workflow {
        saltJson.decodeFromString(engine.attachCardMaterialSources(pageId, cardId, refIds))
    }

    override fun rebuildStudyIndex() = workflow { engine.rebuildStudyIndex() }

    private fun workflowPageIndex(index: Int): UInt {
        require(index >= 0)
        return index.toUInt()
    }

    override fun openPdfReader(materialId: String, expectedHash: String?, stagedPath: String?): ReaderSessionDto = reader {
        saltJson.decodeFromString(engine.openPdfReaderJson(materialId, expectedHash, stagedPath))
    }

    override fun closePdfReader(sessionId: String) = reader { engine.closePdfReader(sessionId) }

    override fun preparePdfReaderStage(materialId: String, boundUri: String): String = reader {
        engine.preparePdfReaderStage(materialId, boundUri)
    }

    override fun discardPdfReaderStage(stagedPath: String) {
        if (!closed.get()) reader { engine.discardPdfReaderStage(stagedPath) }
    }

    override fun readPdfPage(sessionId: String, pageIndex: Int): PdfPageReadResultDto = reader {
        saltJson.decodeFromString(engine.readPdfPageJson(sessionId, pageIndex.readerPageIndex()))
    }

    override fun getPdfPageOverlay(sessionId: String, pageIndex: Int): PdfPageOverlayDto = reader {
        saltJson.decodeFromString(engine.getPdfPageOverlayJson(sessionId, pageIndex.readerPageIndex()))
    }

    override fun applyPdfAnnotation(
        sessionId: String, pageIndex: Int, operationId: String, request: ApplyPdfAnnotationRequest,
    ): StudyCommitReceipt = reader {
        saltJson.decodeFromString(engine.applyPdfAnnotationJson(
            sessionId, pageIndex.readerPageIndex(), operationId, encodeStudyRequest(request),
        ))
    }

    override fun appendPdfInk(
        sessionId: String, pageIndex: Int, operationId: String, strokes: List<PdfInkStrokeInput>,
    ): StudyCommitReceipt = reader {
        saltJson.decodeFromString(engine.appendPdfInkJson(
            sessionId, pageIndex.readerPageIndex(), operationId, encodeStudyRequest(strokes),
        ))
    }

    override fun erasePdfInk(
        sessionId: String, pageIndex: Int, operationId: String, request: ErasePdfInkRequest,
    ): StudyCommitReceipt = reader {
        saltJson.decodeFromString(engine.erasePdfInkJson(
            sessionId, pageIndex.readerPageIndex(), operationId, encodeStudyRequest(request),
        ))
    }

    override fun createMaterialCitation(
        sessionId: String, operationId: String, request: CreateMaterialCitationRequest, recheckStagedPath: String?,
    ): MaterialCitationResult = reader {
        saltJson.decodeFromString(engine.createMaterialCitationJson(
            sessionId, operationId, encodeStudyRequest(request), recheckStagedPath,
        ))
    }

    override fun commitMaterialExcerpt(
        sessionId: String, operationId: String, request: CommitMaterialExcerptRequest, recheckStagedPath: String?,
    ): StudyCommitResult = reader {
        saltJson.decodeFromString(engine.commitMaterialExcerptJson(
            sessionId, operationId, encodeStudyRequest(request), recheckStagedPath,
        ))
    }

    override fun getMaterialLinkedCounts(materialId: String): MaterialLinkedCounts = reader {
        saltJson.decodeFromString(engine.getMaterialLinkedCountsJson(materialId))
    }

    private inline fun <reified T> encodeStudyRequest(request: T): String = try {
        saltJson.encodeToString(request)
    } catch (_: SerializationException) {
        throw ReaderException("invalid_input", "Invalid PDF study request")
    }

    override fun searchPdfText(
        sessionId: String,
        requestId: String,
        query: String,
        currentPageIndex: Int?,
        startPageIndex: Int?,
        listener: StudyProgressListener,
    ): PdfSearchResultDto = reader {
        val nativeListener = object : NativeStudyProgressListener {
            override fun onSearchProgress(requestId: String, progressJson: String) {
                if (closed.get()) return
                try {
                    listener.onSearchProgress(requestId, saltJson.decodeFromString(progressJson))
                } catch (_: Exception) {
                    // Progress is advisory.
                }
            }
        }
        saltJson.decodeFromString(engine.searchPdfTextJson(
            sessionId, requestId, query, currentPageIndex?.readerPageIndex(),
            startPageIndex?.readerPageIndex(), nativeListener,
        ))
    }

    override fun cancelStudyTask(requestId: String) = reader { engine.cancelStudyTask(requestId) }

    override fun getReaderPrefs(sessionId: String): ReaderPrefsDto = reader {
        saltJson.decodeFromString(engine.getReaderPrefsJson(sessionId))
    }

    override fun saveReaderPrefs(sessionId: String, prefs: ReaderPrefsDto): ReaderPrefsDto = reader {
        if (prefs.viewport.pageIndex < 0 || prefs.bookmarks.any { it.pageIndex < 0 } ||
            prefs.namedRanges.any { range -> range.ranges.any { it.startPage < 0 || it.endPage < 0 } }
        ) {
            throw ReaderException("invalid_input", "PDF page indices must be nonnegative")
        }
        if (listOf(prefs.viewport.zoom, prefs.viewport.centerX, prefs.viewport.centerY).any { !it.isFinite() }) {
            throw ReaderException("invalid_input", "Invalid reader viewport")
        }
        saltJson.decodeFromString(engine.saveReaderPrefsJson(sessionId, saltJson.encodeToString(prefs)))
    }

    override fun parseMaterialLinks(markdown: String): List<ParsedMaterialLinkDto> = reader {
        saltJson.decodeFromString(engine.parseMaterialLinksJson(markdown))
    }

    override fun startRecall(request: StartRecallRequestDto): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.startRecallJson(encodeStudyRequest(request)))
    }

    override fun loadRecall(attemptId: String, includeInk: Boolean): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.loadRecallJson(attemptId, includeInk))
    }

    override fun listRecalls(request: ListRecallsRequestDto): ListRecallsResultDto = reader {
        saltJson.decodeFromString(engine.listRecallsJson(encodeStudyRequest(request)))
    }

    override fun saveRecallAnswer(
        attemptId: String,
        request: SaveRecallAnswerRequestDto,
    ): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.saveRecallAnswerJson(attemptId, encodeStudyRequest(request)))
    }

    override fun appendRecallInk(
        attemptId: String,
        request: AppendRecallInkRequestDto,
    ): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.appendRecallInkJson(attemptId, encodeStudyRequest(request)))
    }

    override fun eraseRecallInk(
        attemptId: String,
        request: EraseRecallInkRequestDto,
    ): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.eraseRecallInkJson(attemptId, encodeStudyRequest(request)))
    }

    override fun revealRecall(
        attemptId: String,
        request: RevealRecallRequestDto,
    ): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.revealRecallJson(attemptId, encodeStudyRequest(request)))
    }

    override fun updateRecallReview(
        attemptId: String,
        request: UpdateRecallReviewRequestDto,
    ): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.updateRecallReviewJson(attemptId, encodeStudyRequest(request)))
    }

    override fun commitRecallReview(
        attemptId: String,
        sessionId: String?,
        request: CommitRecallReviewRequestDto,
    ): RecallCommitResultDto = reader {
        saltJson.decodeFromString(
            engine.commitRecallReviewJson(attemptId, sessionId, encodeStudyRequest(request)),
        )
    }

    override fun discardRecall(attemptId: String) = reader {
        engine.discardRecall(attemptId)
    }

    override fun deleteRecallRecord(pageId: String, attemptId: String) = reader {
        engine.deleteRecallRecord(pageId, attemptId)
    }

    override fun copyRecallInkToCanvas(
        pageId: String,
        attemptId: String,
        title: String?,
    ): CanvasSnapshotDto = reader {
        saltJson.decodeFromString(engine.copyRecallInkToCanvasJson(pageId, attemptId, title))
    }

    override fun listRecallSimilarCards(
        materialId: String,
        sourceHash: String,
        ranges: List<PageRangeDto>,
        includePrivate: Boolean,
    ): List<RecallSimilarCardHintDto> = reader {
        saltJson.decodeFromString(
            engine.listRecallSimilarCardsJson(
                materialId,
                sourceHash,
                encodeStudyRequest(ranges),
                includePrivate,
            ),
        )
    }

    override fun prepareRecallEvaluation(
        request: PrepareRecallEvaluationRequestDto,
    ): RecallEvaluationManifestDto = reader {
        saltJson.decodeFromString(engine.prepareRecallEvaluationJson(encodeStudyRequest(request)))
    }

    override fun evaluateRecall(
        request: ExecuteRecallEvaluationRequestDto,
    ): RecallAttemptDto = reader {
        saltJson.decodeFromString(engine.evaluateRecallJson(encodeStudyRequest(request)))
    }

    private fun Int.readerPageIndex(): UInt {
        if (this < 0) throw ReaderException("invalid_input", "PDF page index must be nonnegative")
        return toUInt()
    }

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

    override fun discoverProviderModels(
        kind: String,
        baseUrl: String,
        apiKeyRef: String,
        apiKeyOverride: String?,
    ): ModelDiscoveryResultDto =
        saltJson.decodeFromString(engine.discoverProviderModelsJson(kind, baseUrl, apiKeyRef, apiKeyOverride))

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

    override suspend fun buildMaterialReviewSession(
        request: MaterialReviewSessionRequestDto,
    ): MicroSessionPlanDto =
        intelService.buildMaterialReviewSession(saltJson.encodeToString(request)).toDto()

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

    // ========================================================================
    // v1.0-RC: Study Goals, Planner & Idempotent Review
    // ========================================================================

    override fun listStudyGoals(): List<StudyGoalDto> = workflow {
        saltJson.decodeFromString(engine.listStudyGoalsJson())
    }

    override fun saveStudyGoal(goal: StudyGoalDto, expectedRevision: Long?): StudyGoalDto = workflow {
        saltJson.decodeFromString(
            engine.saveStudyGoalJson(saltJson.encodeToString(goal), expectedRevision?.toULong()),
        )
    }

    override fun resolveGoalConflict(
        goalId: String,
        expectedParentRevisions: List<Long>,
        choice: GoalConflictChoiceDto,
    ): StudyGoalDto = workflow {
        saltJson.decodeFromString(
            engine.resolveGoalConflictJson(
                goalId,
                saltJson.encodeToString(expectedParentRevisions),
                saltJson.encodeToString(choice),
            ),
        )
    }

    override fun previewDayPlan(
        goalIds: List<String>,
        dayWindow: DayWindowDto,
        budgetSeconds: Int?,
    ): DayPlanPreviewDto = workflow {
        saltJson.decodeFromString(
            engine.previewDayPlanJson(
                saltJson.encodeToString(goalIds),
                saltJson.encodeToString(dayWindow),
                budgetSeconds?.toUInt(),
            ),
        )
    }

    override fun previewWeekPlan(
        goalIds: List<String>,
        dayWindows: List<DayWindowDto>,
        budgetSeconds: Int?,
    ): WeekPlanPreviewDto = workflow {
        saltJson.decodeFromString(
            engine.previewWeekPlanJson(
                saltJson.encodeToString(goalIds),
                saltJson.encodeToString(dayWindows),
                budgetSeconds?.toUInt(),
            ),
        )
    }

    override fun beginPlanTask(request: BeginTaskRequestDto): TaskInstanceDto = workflow {
        saltJson.decodeFromString(engine.beginPlanTaskJson(saltJson.encodeToString(request)))
    }

    override fun recordPlanEvent(event: PlanEventDto): PlanEventDto = workflow {
        saltJson.decodeFromString(engine.recordPlanEventJson(saltJson.encodeToString(event)))
    }

    override fun listPlanEvents(localDate: String?): List<PlanEventDto> = workflow {
        saltJson.decodeFromString(engine.listPlanEventsJson(localDate))
    }

    override fun buildPlannerReviewSession(
        cardIds: List<String>,
        asOfUtcMs: Long?,
    ): MicroSessionPlanDto = workflow {
        saltJson.decodeFromString(
            engine.buildPlannerReviewSessionJson(saltJson.encodeToString(cardIds), asOfUtcMs),
        )
    }

    override fun submitCardReviewWithOp(
        pageId: String,
        cardId: String,
        rating: Int,
        durationMs: Int,
        reviewOperationId: String,
    ): FsrsCardStateDto = workflow {
        saltJson.decodeFromString(
            engine.submitCardReviewWithOp(
                pageId,
                cardId,
                rating.toUByte(),
                durationMs.coerceAtLeast(0).toUInt(),
                reviewOperationId,
            ),
        )
    }

    // ========================================================================
    // v1.0-RC: Salt Exam & Mistake Book
    // ========================================================================

    override fun buildExamPaper(recipe: ExamPaperBuildRecipeDto, seed: Long): ExamPaperBuildResultDto = workflow {
        saltJson.decodeFromString(
            engine.buildExamPaperJson(saltJson.encodeToString(recipe), seed.toULong()),
        )
    }

    override fun saveExamPaper(paper: ExamPaperDto, expectedRevision: Long?): ExamPaperDto = workflow {
        saltJson.decodeFromString(
            engine.saveExamPaperJson(saltJson.encodeToString(paper), expectedRevision?.toULong()),
        )
    }

    override fun listExamPapers(reusableOnly: Boolean): List<ExamPaperDto> = workflow {
        saltJson.decodeFromString(engine.listExamPapersJson(reusableOnly))
    }

    override fun startExam(
        paperId: String,
        paperVersion: Long,
        destinationPageId: String,
        mode: ExamModeDto,
        goalIds: List<String>,
        taskInstanceId: String?,
        operationId: String,
    ): ExamAnsweringViewDto = workflow {
        saltJson.decodeFromString(
            engine.startExamJson(
                paperId,
                paperVersion.toULong(),
                destinationPageId,
                saltJson.encodeToString(mode),
                saltJson.encodeToString(goalIds),
                taskInstanceId,
                operationId,
            ),
        )
    }

    override fun listExamAttempts(): List<ExamAttemptDto> = workflow {
        saltJson.decodeFromString(engine.listExamAttemptsJson())
    }

    override fun loadExamAnswering(attemptId: String, itemId: String?): ExamAnsweringViewDto = workflow {
        saltJson.decodeFromString(engine.loadExamAnsweringJson(attemptId, itemId))
    }

    override fun saveExamAnswerPatch(
        attemptId: String,
        itemId: String,
        editId: String,
        baseRevision: Long,
        patch: ExamAnswerPatchDto,
    ): ExamAnsweringViewDto = workflow {
        saltJson.decodeFromString(
            engine.saveExamAnswerPatchJson(
                attemptId,
                itemId,
                editId,
                baseRevision.toULong(),
                saltJson.encodeToString(patch),
            ),
        )
    }

    override fun pauseExam(attemptId: String, pause: Boolean): ExamAttemptDto = workflow {
        saltJson.decodeFromString(engine.pauseExamJson(attemptId, pause))
    }

    override fun submitExam(attemptId: String, expectedRevision: Long): ExamReviewViewDto = workflow {
        saltJson.decodeFromString(engine.submitExamJson(attemptId, expectedRevision.toULong()))
    }

    override fun loadExamReview(attemptId: String): ExamReviewViewDto = workflow {
        saltJson.decodeFromString(engine.loadExamReviewJson(attemptId))
    }

    override fun updateExamReview(
        attemptId: String,
        patch: ExamReviewPatchDto,
        expectedRevision: Long,
    ): ExamReviewViewDto = workflow {
        saltJson.decodeFromString(
            engine.updateExamReviewJson(
                attemptId,
                saltJson.encodeToString(patch),
                expectedRevision.toULong(),
            ),
        )
    }

    override fun abandonExamDraft(attemptId: String) = workflow {
        engine.abandonExamDraft(attemptId)
    }

    override fun getExamReceipt(pageId: String, attemptId: String): ExamReceiptDto? = workflow {
        saltJson.decodeFromString(engine.getExamReceiptJson(pageId, attemptId))
    }

    override fun listExamRecords(pageId: String?): List<ExamRecordDto> = workflow {
        saltJson.decodeFromString(engine.listExamRecordsJson(pageId))
    }

    override fun commitExamReview(request: ExamCommitRequestDto, localDate: String): ExamCommitResultDto = workflow {
        saltJson.decodeFromString(
            engine.commitExamReviewJson(saltJson.encodeToString(request), localDate),
        )
    }

    override fun prepareExamAi(action: ExamAiActionDto, selection: ExamAiSelectionDto): ExamAiPreviewDto = workflow {
        saltJson.decodeFromString(
            engine.prepareExamAiJson(
                saltJson.encodeToString(action),
                saltJson.encodeToString(selection),
            ),
        )
    }

    override fun executeExamAiGenerate(previewToken: String, requestId: String): ExamAiGenerateOutputDto = workflow {
        saltJson.decodeFromString(engine.executeExamAiJson(previewToken, requestId))
    }

    override fun executeExamAiEvaluate(previewToken: String, requestId: String): ExamAiEvaluateOutputDto = workflow {
        saltJson.decodeFromString(engine.executeExamAiJson(previewToken, requestId))
    }

    override fun cancelExamAi(requestId: String) = workflow {
        engine.cancelExamAi(requestId)
    }

    override fun listMistakes(filter: MistakeFilterDto): List<MistakeSummaryDto> = workflow {
        saltJson.decodeFromString(engine.listMistakesJson(saltJson.encodeToString(filter)))
    }

    override fun startMistakeRetry(
        mistakeIds: List<String>,
        destinationPageId: String,
        seed: Long,
        operationId: String,
    ): ExamAnsweringViewDto = workflow {
        saltJson.decodeFromString(
            engine.startMistakeRetryJson(
                saltJson.encodeToString(mistakeIds),
                destinationPageId,
                seed.toULong(),
                operationId,
            ),
        )
    }

    override fun recordMistakeAction(action: MistakeActionRequestDto) = workflow {
        engine.recordMistakeActionJson(saltJson.encodeToString(action))
        Unit
    }

    // ========================================================================
    // v1.0-RC: Trash, Version History, Backup & Vault Diagnostics
    // ========================================================================

    override fun listTrash(): List<TrashItemSummaryDto> = workflow {
        saltJson.decodeFromString(engine.listTrashJson())
    }

    override fun restoreDeleted(
        targetKind: TrashTargetKindDto,
        pageId: String,
        objectId: String,
        observedDeletionIds: List<String>,
    ): RestoreDeletedResultDto = workflow {
        saltJson.decodeFromString(
            engine.restoreDeletedJson(
                saltJson.encodeToString(targetKind),
                pageId,
                objectId,
                saltJson.encodeToString(observedDeletionIds),
            ),
        )
    }

    override fun deleteFlashcardWithReason(
        pageId: String,
        cardId: String,
        reason: TrashDeletionReasonDto,
    ) = workflow {
        engine.deleteFlashcardWithReason(pageId, cardId, saltJson.encodeToString(reason))
    }

    override fun recordVersionSnapshot(
        pageId: String,
        objectKind: VersionObjectKindDto,
        objectId: String,
        reason: VersionSnapshotReasonDto,
        label: String?,
        pin: Boolean,
    ): VersionHistoryEntryDto? = workflow {
        saltJson.decodeFromString(
            engine.recordVersionSnapshotJson(
                pageId,
                saltJson.encodeToString(objectKind),
                objectId,
                saltJson.encodeToString(reason),
                label,
                pin,
            ),
        )
    }

    override fun listVersions(
        pageId: String,
        objectKind: VersionObjectKindDto?,
        objectId: String?,
    ): List<VersionHistoryEntryDto> = workflow {
        saltJson.decodeFromString(
            engine.listVersionsJson(
                pageId,
                objectKind?.let { saltJson.encodeToString(it) },
                objectId,
            ),
        )
    }

    override fun previewVersionDiff(versionId: String): VersionDiffPreviewDto = workflow {
        saltJson.decodeFromString(engine.previewVersionDiffJson(versionId))
    }

    override fun restoreVersion(
        versionId: String,
        mode: VersionRestoreModeDto,
        expectedCurrentHash: String?,
    ): VersionRestoreResultDto = workflow {
        saltJson.decodeFromString(
            engine.restoreVersionJson(
                versionId,
                saltJson.encodeToString(mode),
                expectedCurrentHash,
            ),
        )
    }

    override fun pinVersion(versionId: String, pinned: Boolean, label: String?) = workflow {
        engine.pinVersionJson(versionId, pinned, label)
        Unit
    }

    override fun purgeLocalHistory(): Int = workflow {
        val raw = engine.purgeLocalHistoryJson()
        val map = saltJson.decodeFromString<Map<String, Int>>(raw)
        map["purged"] ?: 0
    }

    override fun checkVault(scope: VaultCheckScopeDto): VaultCheckReportDto = workflow {
        saltJson.decodeFromString(engine.checkVaultJson(saltJson.encodeToString(scope)))
    }

    override fun rebuildDerivedIndexes(): VaultCheckReportDto = workflow {
        saltJson.decodeFromString(engine.rebuildDerivedIndexesJson())
    }

    override fun createBackup(
        destinationPath: String,
        options: BackupOptionsDto,
        passphrase: String?,
    ): BackupResultDto = workflow {
        saltJson.decodeFromString(
            engine.createBackupJson(
                destinationPath,
                saltJson.encodeToString(options),
                passphrase,
            ),
        )
    }

    override fun exportDiagnostics(): DiagnosticReportDto = workflow {
        saltJson.decodeFromString(engine.exportDiagnosticsJson())
    }

    override fun checkWebDavRemote(): WebDavRemoteCheckResultDto = workflow {
        saltJson.decodeFromString(engine.checkWebdavRemoteJson())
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
    materialId = materialId,
    materialSourceRefId = materialSourceRefId,
    materialPageIndex = materialPageIndex?.toInt(),
)
