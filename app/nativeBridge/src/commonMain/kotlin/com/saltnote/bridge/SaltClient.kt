package com.saltnote.bridge

/**
 * OS-backed secure secret store (Android Keystore / Windows DPAPI / macOS Keychain / Linux SecretService).
 */
interface SecretVault {
    fun getSecret(keyRef: String): String?
    fun putSecret(keyRef: String, secretValue: String)
    fun deleteSecret(keyRef: String)
    fun hasSecret(keyRef: String): Boolean = !getSecret(keyRef).isNullOrEmpty()
}

interface HaloStreamListener {
    fun onDelta(chunk: String)
    fun onComplete(fullMarkdown: String, halo: HaloAnnotationDto?)
    fun onError(code: String, message: String)
}

interface CancelHandle {
    fun cancel()
    fun isCancelled(): Boolean
}

interface SaltNoteClient : AutoCloseable {
    val vaultPath: String
    val secretVault: SecretVault

    fun getSyncRevision(): Long
    fun getInboxSyncRevision(): Long
    fun getDeviceState(): DeviceStateDto
    fun listPages(): List<PageSummaryDto>
    fun ensureWelcomePage(): PageMetaDto
    fun createPage(
        title: String,
        mode: String = "study",
        isPrivate: Boolean = false,
        tags: List<String> = emptyList(),
        initialMarkdown: String = "",
    ): PageMetaDto

    fun getPageSnapshot(pageId: String): PageSnapshotDto
    fun updatePageMeta(
        pageId: String,
        title: String? = null,
        mode: String? = null,
        isPrivate: Boolean? = null,
        tags: List<String>? = null,
    ): PageMetaDto

    fun updatePageBody(pageId: String, markdown: String)
    fun deletePage(pageId: String)
    fun createPageCanvas(pageId: String, title: String? = null): CanvasSnapshotDto
    fun renamePageCanvas(pageId: String, canvasId: String, title: String)
    fun deletePageCanvas(pageId: String, canvasId: String)
    fun createPageDocument(
        pageId: String,
        title: String? = null,
        initialMarkdown: String = "",
    ): PageDocumentSnapshotDto
    fun updatePageDocumentBody(pageId: String, docId: String, markdown: String)
    fun renamePageDocument(pageId: String, docId: String, title: String)
    fun deletePageDocument(pageId: String, docId: String)
    fun addPageMaterialLocalLink(
        pageId: String,
        title: String? = null,
        fileName: String,
        fileExt: String,
        mimeType: String? = null,
        fileSizeBytes: Long,
        localUriOrPath: String,
        note: String = "",
    ): PageMaterialDto
    fun importPageMaterialFile(
        pageId: String,
        sourceFilePath: String,
        title: String? = null,
        fileName: String? = null,
        mimeType: String? = null,
        note: String = "",
    ): PageMaterialDto
    fun convertMaterialToVaultAsset(pageId: String, materialId: String, sourceFilePath: String): PageMaterialDto
    fun rebindLocalMaterialLink(materialId: String, localUriOrPath: String)
    fun updatePageMaterial(
        pageId: String,
        materialId: String,
        title: String? = null,
        note: String? = null,
    ): PageMaterialDto
    fun deletePageMaterial(pageId: String, materialId: String)
    fun listPageMaterials(pageId: String): List<MaterialItemViewDto>
    fun listAllMaterials(): List<MaterialItemViewDto>
    fun listWorkflowNodeTypes(): List<NodeDescriptor>
    fun listWorkflowTemplates(): List<WorkflowDefinition>
    fun saveWorkflowTemplate(definition: WorkflowDefinition): WorkflowDefinition
    fun deleteWorkflowTemplate(templateId: String)
    fun validateWorkflow(definition: WorkflowDefinition)
    fun startPdfWorkflow(request: StartPdfWorkflowRequest, stagedSourcePath: String? = null, listener: WorkflowProgressListener): String
    fun confirmPartialExtraction(runId: String, confirmedPageIndices: List<Int>, listener: WorkflowProgressListener)
    fun retryWorkflowGeneration(runId: String, override: GenerationOverride, listener: WorkflowProgressListener)
    fun getWorkflowRun(runId: String): WorkflowRun
    fun listWorkflowRuns(materialId: String? = null): List<WorkflowRun>
    fun getWorkflowExtractedPages(runId: String): List<PdfPageText>
    fun extractMaterialPdfPage(materialId: String, stagedSourcePath: String?, pageIndex: Int): PdfPageText
    fun cancelWorkflow(runId: String)
    fun discardWorkflowRun(runId: String)
    fun cleanupWorkflowCache(materialId: String? = null, maxCacheBytes: ULong? = null): CacheCleanup
    fun updateWorkflowReview(runId: String, expectedDraftRevision: UInt, update: WorkflowReviewUpdate): WorkflowRun
    fun commitWorkflowReview(runId: String, expectedDraftRevision: UInt): WorkflowCommitResult
    fun resolveMaterialSource(materialId: String, refId: String, stagedLocalPath: String? = null): ResolvedMaterialSource
    fun getCardMaterialSources(pageId: String, cardId: String): List<CardMaterialSourceSummary>
    fun listMaterialBacklinks(request: ListMaterialBacklinksRequest): ListMaterialBacklinksResult
    fun getMaterialAtlas(request: MaterialAtlasRequestDto): MaterialAtlasSummaryDto
    fun getMaterialAtlasPageDetail(
        materialId: String,
        sourceHash: String,
        pageIndex: Int,
        asOfUtcMs: Long? = null,
        includePrivate: Boolean = false,
    ): AtlasPageDetailDto
    fun attachCardMaterialSources(pageId: String, cardId: String, refIds: List<String>): List<CardMaterialSourceSummary>
    fun rebuildStudyIndex()

    /** Open and read operations perform blocking I/O. Use a worker thread. */
    fun openPdfReader(
        materialId: String,
        expectedHash: String? = null,
        stagedPath: String? = null,
    ): ReaderSessionDto
    fun closePdfReader(sessionId: String)
    fun preparePdfReaderStage(materialId: String, boundUri: String): String
    fun discardPdfReaderStage(stagedPath: String)
    fun readPdfPage(sessionId: String, pageIndex: Int): PdfPageReadResultDto
    fun getPdfPageOverlay(sessionId: String, pageIndex: Int): PdfPageOverlayDto
    fun applyPdfAnnotation(
        sessionId: String, pageIndex: Int, operationId: String, request: ApplyPdfAnnotationRequest,
    ): StudyCommitReceipt
    fun appendPdfInk(
        sessionId: String, pageIndex: Int, operationId: String, strokes: List<PdfInkStrokeInput>,
    ): StudyCommitReceipt
    fun erasePdfInk(
        sessionId: String, pageIndex: Int, operationId: String, request: ErasePdfInkRequest,
    ): StudyCommitReceipt
    fun createMaterialCitation(
        sessionId: String, operationId: String, request: CreateMaterialCitationRequest,
        recheckStagedPath: String? = null,
    ): MaterialCitationResult
    fun commitMaterialExcerpt(
        sessionId: String, operationId: String, request: CommitMaterialExcerptRequest,
        recheckStagedPath: String? = null,
    ): StudyCommitResult
    fun getMaterialLinkedCounts(materialId: String): MaterialLinkedCounts
    /** Resume with the same current page and the previous result's next page index. */
    fun searchPdfText(
        sessionId: String,
        requestId: String,
        query: String,
        currentPageIndex: Int? = null,
        startPageIndex: Int? = null,
        listener: StudyProgressListener,
    ): PdfSearchResultDto
    fun cancelStudyTask(requestId: String)
    fun getReaderPrefs(sessionId: String): ReaderPrefsDto
    fun saveReaderPrefs(sessionId: String, prefs: ReaderPrefsDto): ReaderPrefsDto
    fun parseMaterialLinks(markdown: String): List<ParsedMaterialLinkDto>

    // Blank Canvas Active Recall (v0.8-beta Section 7)
    fun startRecall(request: StartRecallRequestDto): RecallAttemptDto
    fun loadRecall(attemptId: String, includeInk: Boolean = true): RecallAttemptDto
    fun listRecalls(request: ListRecallsRequestDto): ListRecallsResultDto
    fun saveRecallAnswer(attemptId: String, request: SaveRecallAnswerRequestDto): RecallAttemptDto
    fun appendRecallInk(attemptId: String, request: AppendRecallInkRequestDto): RecallAttemptDto
    fun eraseRecallInk(attemptId: String, request: EraseRecallInkRequestDto): RecallAttemptDto
    fun revealRecall(attemptId: String, request: RevealRecallRequestDto): RecallAttemptDto
    fun updateRecallReview(attemptId: String, request: UpdateRecallReviewRequestDto): RecallAttemptDto
    fun commitRecallReview(
        attemptId: String,
        sessionId: String? = null,
        request: CommitRecallReviewRequestDto,
    ): RecallCommitResultDto
    fun discardRecall(attemptId: String)
    fun deleteRecallRecord(pageId: String, attemptId: String)
    fun copyRecallInkToCanvas(pageId: String, attemptId: String, title: String? = null): CanvasSnapshotDto
    fun listRecallSimilarCards(
        materialId: String,
        sourceHash: String,
        ranges: List<PageRangeDto>,
        includePrivate: Boolean = false,
    ): List<RecallSimilarCardHintDto>
    fun prepareRecallEvaluation(request: PrepareRecallEvaluationRequestDto): RecallEvaluationManifestDto
    fun evaluateRecall(request: ExecuteRecallEvaluationRequestDto): RecallAttemptDto

    fun getUiPrefs(): LocalUiPrefsDto
    fun saveUiPrefs(prefs: LocalUiPrefsDto)
    fun recordPageVisit(
        pageId: String,
        mode: String? = null,
        canvasId: String? = null,
        docId: String? = null,
    ): LocalUiPrefsDto
    fun recordCardVisit(cardId: String, pageId: String): LocalUiPrefsDto
    fun flushDeltas(): Int
    fun exportMarkdownBackup(targetDir: String): Int

    fun ingestRawStroke(
        pageId: String,
        canvasId: String,
        brushKind: String,
        colorArgb: Long,
        baseWidth: Float,
        points: List<StrokeSample>,
    ): StrokeIngestResponseDto

    fun getCanvasStrokes(
        pageId: String,
        canvasId: String,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
    ): List<RenderStrokeDto>

    fun getCanvasMeshes(
        pageId: String,
        canvasId: String,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        lodZoom: Float,
    ): List<TessellatedMeshDto>

    fun eraseStrokesAt(
        pageId: String,
        canvasId: String,
        x: Float,
        y: Float,
        radius: Float,
    ): List<String>

    fun insertCanvasImage(
        pageId: String,
        canvasId: String,
        rawImageBytes: ByteArray,
        x: Float,
        y: Float,
        maxWidth: Float = 360f,
    ): CanvasImageNodeDto

    fun updateCanvasImageTransform(
        pageId: String,
        canvasId: String,
        imageId: String,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        deleted: Boolean = false,
    ): CanvasImageNodeDto

    fun getHaloPresets(): List<HaloPresetDto>
    fun triggerCanvasHalo(
        pageId: String,
        canvasId: String,
        presetId: String,
        lassoPoints: List<StrokeSample>,
        providerId: String?,
        outputLanguageHint: String? = null,
        listener: HaloStreamListener,
    ): CancelHandle

    fun triggerTextHalo(
        pageId: String,
        presetId: String,
        anchorOffset: Int,
        selectedText: String,
        providerId: String?,
        outputLanguageHint: String? = null,
        listener: HaloStreamListener,
    ): CancelHandle

    fun triggerTextHaloInDoc(
        pageId: String,
        docId: String,
        presetId: String,
        anchorOffset: Int,
        selectedText: String,
        providerId: String?,
        outputLanguageHint: String? = null,
        listener: HaloStreamListener,
    ): CancelHandle

    fun triggerInboxHalo(
        inboxId: String,
        pageId: String,
        presetId: String,
        providerId: String? = null,
        outputLanguageHint: String? = null,
        listener: HaloStreamListener,
    ): CancelHandle

    fun replyHaloThread(
        pageId: String,
        haloId: String,
        userMessage: String,
        quickAction: String? = null,
        providerId: String? = null,
        outputLanguageHint: String? = null,
        listener: HaloStreamListener,
    ): CancelHandle

    fun crystallizeHaloMisconceptionCards(
        pageId: String,
        haloId: String,
        providerId: String? = null,
        outputLanguageHint: String? = null,
    ): List<FlashcardDraftDto>

    fun updateHaloPin(pageId: String, haloId: String, pinX: Float, pinY: Float): HaloAnnotationDto

    fun fuseHaloIntoBody(pageId: String, haloId: String): String
    fun fuseHaloIntoDocument(pageId: String, haloId: String, docId: String? = null): String
    fun toggleHaloCollapsed(pageId: String, haloId: String, collapsed: Boolean)
    fun deleteHalo(pageId: String, haloId: String)
    fun parseFlashcardDrafts(rawOutput: String): List<FlashcardDraftDto>

    fun getRouterConfig(): RouterConfigDto
    fun saveRouterConfig(config: RouterConfigDto)
    fun testProviderConnection(providerId: String): ConnectivityTestResultDto
    fun discoverProviderModels(
        kind: String,
        baseUrl: String,
        apiKeyRef: String = "",
        apiKeyOverride: String? = null,
    ): ModelDiscoveryResultDto

    fun searchNotes(query: String, limit: Int = 30): List<SearchHitDto>
    fun getRelatedNotes(pageId: String, limit: Int = 3): List<RelatedNoteSparkDto>
    fun getLearningInsights(): LearningInsightsSummaryDto

    fun streamWeaknessBriefing(
        scopeType: String,
        scopeKey: String,
        providerId: String? = null,
        outputLanguageHint: String? = null,
        listener: HaloStreamListener,
    ): CancelHandle

    fun syncVaultEmbeddings(providerId: String? = null): EmbeddingSyncReportDto

    fun createFlashcard(
        pageId: String,
        anchorHaloId: String?,
        front: String,
        back: String,
    ): FlashCardDto

    fun createEnrichedFlashcard(
        pageId: String,
        anchorHaloId: String?,
        front: String,
        back: String,
        cardKind: String = "standard",
        hintText: String? = null,
        misconceptionNote: String? = null,
    ): FlashCardDto

    fun requestCardHint(
        pageId: String,
        cardId: String,
        forceRefresh: Boolean = false,
        providerId: String? = null,
        outputLanguageHint: String? = null,
    ): CardHintResultDto

    fun evaluateFeynmanAnswer(
        pageId: String,
        cardId: String,
        userExplanation: String,
        providerId: String? = null,
        outputLanguageHint: String? = null,
    ): FeynmanEvaluationDto

    fun generateTransferQuiz(
        pageId: String,
        cardId: String,
        providerId: String? = null,
        outputLanguageHint: String? = null,
    ): TransferQuizItemDto

    fun proposeLeechRemediation(
        pageId: String,
        cardId: String,
        providerId: String? = null,
        outputLanguageHint: String? = null,
    ): LeechSplitProposalDto

    fun applyLeechSplit(
        pageId: String,
        originalCardId: String,
        drafts: List<FlashcardDraftDto>,
        misconceptionNote: String? = null,
    ): List<FlashCardDto>

    fun updateFlashcard(
        pageId: String,
        cardId: String,
        front: String,
        back: String,
    ): FlashCardDto

    fun deleteFlashcard(pageId: String, cardId: String)

    fun listDueCards(): List<FsrsCardStateDto>
    fun listAllCards(): List<FsrsCardStateDto>
    fun submitCardReview(
        pageId: String,
        cardId: String,
        rating: Int,
        durationMs: Int,
    ): FsrsCardStateDto

    fun getWebDavConfig(): WebDavConfigDto
    fun saveWebDavConfig(config: WebDavConfigDto)
    fun syncWebDavNow(isMetered: Boolean = false): SyncReportDto

    fun startLanP2p(enableMdns: Boolean = true): LanNodeInfoDto
    fun stopLanP2p()
    fun listLanPeers(): List<LanPeerInfoDto>
    fun syncWithLanPeer(host: String, port: Int, expectedFingerprint: String): P2pSyncResultDto

    fun getSyncPrefs(): LocalSyncPrefsDto
    fun saveSyncPrefs(prefs: LocalSyncPrefsDto)
    fun listPairedPeers(): List<PairedPeerDto>
    fun removePairedPeer(deviceId: String)
    fun setPairedPeerAutoSync(deviceId: String, enabled: Boolean)
    fun rotateLanPairingInfo(): LanNodeInfoDto
    fun refreshLanNetwork(): LanNodeInfoDto?
    fun pairWithLanPeer(
        host: String,
        port: Int,
        expectedFingerprint: String,
        pairingSecret: String,
    ): P2pSyncResultDto

    fun syncAllPairedLanPeers(): LanBatchSyncReportDto

    // Salt Inbox & Micro-Session FSRS (v0.2-alpha)
    fun captureInboxItem(input: InboxCaptureInputDto): String
    fun listInboxItems(includeArchived: Boolean = false, limit: Int = 50): List<InboxItemViewDto>
    suspend fun enrichInboxItem(inboxId: String): InboxItemViewDto
    fun consumeInboxIntoPage(inboxId: String, targetPageId: String, targetBlockId: String)
    fun setInboxItemPrivate(inboxId: String, isPrivate: Boolean): InboxItemViewDto
    fun deleteInboxItem(inboxId: String)
    fun suggestInboxTargetPage(inboxId: String): InboxPageSuggestionDto?

    suspend fun buildMicroReviewSession(
        budgetSeconds: Int = 300,
        energyLevel: Int = 2,
        rescueMode: Boolean = true,
    ): MicroSessionPlanDto

    suspend fun buildFocusedMicroReviewSession(
        budgetSeconds: Int = 300,
        energyLevel: Int = 2,
        rescueMode: Boolean = true,
        focusPageId: String? = null,
        focusTag: String? = null,
    ): MicroSessionPlanDto

    suspend fun buildMaterialReviewSession(
        request: MaterialReviewSessionRequestDto,
    ): MicroSessionPlanDto

    fun redactLogText(raw: String): String

    // ========================================================================
    // v1.0-RC: Study Goals, Planner & Idempotent Review
    // ========================================================================
    fun listStudyGoals(): List<StudyGoalDto>
    fun saveStudyGoal(goal: StudyGoalDto, expectedRevision: Long? = null): StudyGoalDto
    fun resolveGoalConflict(
        goalId: String,
        expectedParentRevisions: List<Long>,
        choice: GoalConflictChoiceDto,
    ): StudyGoalDto
    fun previewDayPlan(
        goalIds: List<String> = emptyList(),
        dayWindow: DayWindowDto,
        budgetSeconds: Int? = null,
    ): DayPlanPreviewDto
    fun previewWeekPlan(
        goalIds: List<String> = emptyList(),
        dayWindows: List<DayWindowDto>,
        budgetSeconds: Int? = null,
    ): WeekPlanPreviewDto
    fun beginPlanTask(request: BeginTaskRequestDto): TaskInstanceDto
    fun recordPlanEvent(event: PlanEventDto): PlanEventDto
    fun listPlanEvents(localDate: String? = null): List<PlanEventDto>
    fun buildPlannerReviewSession(
        cardIds: List<String>,
        asOfUtcMs: Long? = null,
    ): MicroSessionPlanDto
    fun submitCardReviewWithOp(
        pageId: String,
        cardId: String,
        rating: Int,
        durationMs: Int = 0,
        reviewOperationId: String,
    ): FsrsCardStateDto

    // ========================================================================
    // v1.0-RC: Salt Exam & Mistake Book
    // ========================================================================
    fun buildExamPaper(recipe: ExamPaperBuildRecipeDto, seed: Long): ExamPaperBuildResultDto
    fun saveExamPaper(paper: ExamPaperDto, expectedRevision: Long? = null): ExamPaperDto
    fun listExamPapers(reusableOnly: Boolean = false): List<ExamPaperDto>
    fun startExam(
        paperId: String,
        paperVersion: Long,
        destinationPageId: String,
        mode: ExamModeDto,
        goalIds: List<String> = emptyList(),
        taskInstanceId: String? = null,
        operationId: String,
    ): ExamAnsweringViewDto
    fun listExamAttempts(): List<ExamAttemptDto>
    fun loadExamAnswering(attemptId: String, itemId: String? = null): ExamAnsweringViewDto
    fun saveExamAnswerPatch(
        attemptId: String,
        itemId: String,
        editId: String,
        baseRevision: Long,
        patch: ExamAnswerPatchDto,
    ): ExamAnsweringViewDto
    fun pauseExam(attemptId: String, pause: Boolean): ExamAttemptDto
    fun submitExam(attemptId: String, expectedRevision: Long): ExamReviewViewDto
    fun loadExamReview(attemptId: String): ExamReviewViewDto
    fun updateExamReview(
        attemptId: String,
        patch: ExamReviewPatchDto,
        expectedRevision: Long,
    ): ExamReviewViewDto
    fun abandonExamDraft(attemptId: String)
    fun getExamReceipt(pageId: String, attemptId: String): ExamReceiptDto?
    fun listExamRecords(pageId: String? = null): List<ExamRecordDto>
    fun commitExamReview(request: ExamCommitRequestDto, localDate: String): ExamCommitResultDto
    fun prepareExamAi(action: ExamAiActionDto, selection: ExamAiSelectionDto): ExamAiPreviewDto
    fun executeExamAiGenerate(previewToken: String, requestId: String): ExamAiGenerateOutputDto
    fun executeExamAiEvaluate(previewToken: String, requestId: String): ExamAiEvaluateOutputDto
    fun cancelExamAi(requestId: String)
    fun listMistakes(filter: MistakeFilterDto = MistakeFilterDto()): List<MistakeSummaryDto>
    fun startMistakeRetry(
        mistakeIds: List<String>,
        destinationPageId: String,
        seed: Long,
        operationId: String,
    ): ExamAnsweringViewDto
    fun recordMistakeAction(action: MistakeActionRequestDto)

    // ========================================================================
    // v1.0-RC: Trash, Version History, Backup & Vault Diagnostics
    // ========================================================================
    fun listTrash(): List<TrashItemSummaryDto>
    fun restoreDeleted(
        targetKind: TrashTargetKindDto,
        pageId: String,
        objectId: String,
        observedDeletionIds: List<String>,
    ): RestoreDeletedResultDto
    fun deleteFlashcardWithReason(
        pageId: String,
        cardId: String,
        reason: TrashDeletionReasonDto,
    )
    fun recordVersionSnapshot(
        pageId: String,
        objectKind: VersionObjectKindDto,
        objectId: String,
        reason: VersionSnapshotReasonDto,
        label: String? = null,
        pin: Boolean = false,
    ): VersionHistoryEntryDto?
    fun listVersions(
        pageId: String,
        objectKind: VersionObjectKindDto? = null,
        objectId: String? = null,
    ): List<VersionHistoryEntryDto>
    fun previewVersionDiff(versionId: String): VersionDiffPreviewDto
    fun restoreVersion(
        versionId: String,
        mode: VersionRestoreModeDto = VersionRestoreModeDto.RestoreAsCopy,
        expectedCurrentHash: String? = null,
    ): VersionRestoreResultDto
    fun pinVersion(versionId: String, pinned: Boolean, label: String? = null)
    fun purgeLocalHistory(): Int
    fun checkVault(scope: VaultCheckScopeDto = VaultCheckScopeDto.Quick): VaultCheckReportDto
    fun rebuildDerivedIndexes(): VaultCheckReportDto
    fun createBackup(
        destinationPath: String,
        options: BackupOptionsDto = BackupOptionsDto(),
        passphrase: String? = null,
    ): BackupResultDto
    fun exportDiagnostics(): DiagnosticReportDto
    fun checkWebDavRemote(): WebDavRemoteCheckResultDto
}

expect fun openSaltNoteClient(
    vaultPath: String,
    deviceName: String,
    secretVault: SecretVault,
): SaltNoteClient
