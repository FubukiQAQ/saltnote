package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.saltnote.bridge.WorkflowCommitResult
import com.saltnote.bridge.CardMaterialSourceSummary
import com.saltnote.bridge.CancelHandle
import com.saltnote.bridge.CanvasSnapshotDto
import com.saltnote.bridge.EmbeddingSyncReportDto
import com.saltnote.bridge.FeynmanEvaluationDto
import com.saltnote.bridge.HaloCitationDto
import com.saltnote.bridge.HaloTurnDto
import com.saltnote.bridge.InboxPageSuggestionDto
import com.saltnote.bridge.LeechSplitProposalDto
import com.saltnote.bridge.LearningInsightsSummaryDto
import com.saltnote.bridge.RelatedNoteSparkDto
import com.saltnote.bridge.TransferQuizItemDto
import com.saltnote.bridge.ConnectivityTestResultDto
import com.saltnote.bridge.DEFAULT_PEN_PALETTE_ARGB
import com.saltnote.bridge.DeviceStateDto
import com.saltnote.bridge.FlashcardDraftDto
import com.saltnote.bridge.FsrsCardStateDto
import com.saltnote.bridge.HaloAnnotationDto
import com.saltnote.bridge.HaloPresetDto
import com.saltnote.bridge.HaloStreamListener
import com.saltnote.bridge.InboxCaptureInputDto
import com.saltnote.bridge.InboxItemViewDto
import com.saltnote.bridge.InboxKindDto
import com.saltnote.bridge.LanNodeInfoDto
import com.saltnote.bridge.LanPeerInfoDto
import com.saltnote.bridge.LocalSyncPrefsDto
import com.saltnote.bridge.LocalUiPrefsDto
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.MicroSessionPlanDto
import com.saltnote.bridge.PageSnapshotDto
import com.saltnote.bridge.PageSummaryDto
import com.saltnote.bridge.PairedPeerDto
import com.saltnote.bridge.RenderStrokeDto
import com.saltnote.bridge.ReviewCardViewDto
import com.saltnote.bridge.RouterConfigDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.SearchHitDto
import com.saltnote.bridge.StrokeSample
import com.saltnote.bridge.SyncReportDto
import com.saltnote.bridge.WebDavConfigDto
import com.saltnote.bridge.openSaltNoteClient
import kotlin.jvm.JvmName
import kotlin.math.roundToInt
import com.saltnote.ui.components.LanPairingCodec
import com.saltnote.ui.components.QuickFormatAction
import com.saltnote.ui.components.StrokeGeometry
import com.saltnote.ui.components.applyQuickFormat
import com.saltnote.ui.components.materialMarkdownLink
import com.saltnote.ui.components.parseMaterialLink
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.i18n.resolveAiOutputLanguageCode
import com.saltnote.ui.i18n.resolveAppLanguage
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.PlatformAudioPlaybackHandle
import com.saltnote.ui.platform.LOCAL_MATERIAL_STORAGE
import com.saltnote.ui.platform.MAX_VAULT_MATERIAL_BYTES
import com.saltnote.ui.platform.MaterialFileTooLargeException
import com.saltnote.ui.platform.PlatformNetworkState
import com.saltnote.ui.platform.RecordedAudioClip
import com.saltnote.ui.platform.VAULT_MATERIAL_STORAGE
import com.saltnote.ui.platform.currentNetworkState
import com.saltnote.ui.platform.deleteStagedMaterialFile
import com.saltnote.ui.platform.materialMissingMessage
import com.saltnote.ui.platform.observeNetworkState
import com.saltnote.ui.platform.openMaterialExternally
import com.saltnote.ui.platform.pickMaterialFile
import com.saltnote.ui.platform.playVaultAudio
import com.saltnote.ui.platform.readVaultAssetBytes
import com.saltnote.ui.platform.revealMaterialInFolder
import com.saltnote.ui.platform.saveLastVaultDirectory
import com.saltnote.ui.platform.setLanMulticastLock
import com.saltnote.ui.platform.stageMaterialSourceFile
import com.saltnote.ui.platform.systemLanguageTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class NavTab(val label: String) {
    Home("首页"),
    Hub("盐池"),
    Notes("笔记"),
    Review("复习"),
    Sync("同步"),
    Settings("设置"),
}

enum class LaunchRoute {
    None,
    CameraCapture,
    VoiceCapture,
    MicroReview,
}

enum class EditorViewMode(val label: String, internal val visitKey: String) {
    Canvas("画布模式", "canvas"),
    Document("文档模式", "document"),
    Materials("资料夹", "materials"),
}

enum class DocumentLayoutMode {
    EditOnly,
    Split,
    PreviewOnly,
}

enum class WindowTier {
    Compact,
    Medium,
    Expanded,
}

fun resolveWindowTier(widthDp: Float): WindowTier = when {
    widthDp < 600f -> WindowTier.Compact
    widthDp < 960f -> WindowTier.Medium
    else -> WindowTier.Expanded
}

enum class CanvasPaperPattern {
    DotGrid,
    Grid,
    Lined,
    Blank,
}

enum class CanvasPaperTone {
    Auto,
    SaltWhite,
    WarmIvory,
    KraftPaper,
}

enum class CanvasDockEdge {
    Top,
    Start,
    End,
}

fun argbLongToColor(argb: Long): Color = Color(argb and 0xFFFFFFFFL)

fun colorToArgbLong(color: Color): Long {
    val a = ((color.alpha * 255f).roundToInt() and 0xFF).toLong()
    val r = ((color.red * 255f).roundToInt() and 0xFF).toLong()
    val g = ((color.green * 255f).roundToInt() and 0xFF).toLong()
    val b = ((color.blue * 255f).roundToInt() and 0xFF).toLong()
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

enum class AutoSyncStateKind {
    Idle,
    Syncing,
    Synced,
    PendingOffline,
    Error,
}

data class AutoSyncStatus(
    val kind: AutoSyncStateKind = AutoSyncStateKind.Idle,
    val lastSyncedUtcMs: Long = 0L,
    val detail: String = "",
)

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

data class ActiveCrystalBubble(
    val presetId: String,
    val presetName: String,
    val accentHex: String,
    val isStreaming: Boolean = false,
    val isCollapsed: Boolean = false,
    val markdown: String = "",
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val persistedHalo: HaloAnnotationDto? = null,
    val cardDrafts: List<FlashcardDraftDto> = emptyList(),
    val fused: Boolean = false,
    val cardsImported: Boolean = false,
    val thread: List<HaloTurnDto> = emptyList(),
    val citations: List<HaloCitationDto> = emptyList(),
    val isExtractingMisconception: Boolean = false,
    val isImportingCards: Boolean = false,
)

data class WeaknessBriefingState(
    val scopeType: String,
    val scopeKey: String,
    val title: String,
    val isStreaming: Boolean = false,
    val markdown: String = "",
    val citations: List<HaloCitationDto> = emptyList(),
    val errorMessage: String? = null,
    val savedDocId: String? = null,
    val isSaving: Boolean = false,
)

class SaltAppState(
    initialClient: SaltNoteClient,
    private val deviceName: String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val uiPrefsMutex = Mutex()
    private val routerConfigMutex = Mutex()
    private val providerSecretMutex = Mutex()
    private val syncMutex = Mutex()
    private var uiPrefsWriteVersion = 0L
    private var pendingUiPrefsRetry: LocalUiPrefsDto? = null
    private var routerConfigWriteVersion = 0L
    private var languageWriteSeq = 0L
    private var isSavingLanguage = false
    private var discoveryGeneration = 0L
    private var materialsRefreshId = 0L
    private var searchJob: Job? = null
    private var searchRequestId = 0L
    private var strokeLoadRequestId = 0L

    var client: SaltNoteClient by mutableStateOf(initialClient)
        private set

    val pdfWorkflowState = PdfWorkflowState(initialClient, ::refreshAfterWorkflowCommit)
    val settingsState = SettingsState(initialClient)
    private var switchingVault = false
    var pendingVaultSwitchPath by mutableStateOf<String?>(null)
        private set
    private var pendingVaultSwitchPersist: ((String) -> Unit)? = null
    private var sourceOpenRequest = 0L
    var isCleaningPdfCache by mutableStateOf(false)
        private set

    var darkTheme by mutableStateOf(false)
    var showOnboarding by mutableStateOf(false)
    var selectedTab by mutableStateOf(NavTab.Home)
    var previousNonSettingsTab by mutableStateOf(NavTab.Home)
        private set
    var initialTabResolved by mutableStateOf(false)
    var editorMode by mutableStateOf(EditorViewMode.Canvas)

    // v0.2-alpha & v0.3-alpha Adaptive Modals, Workspace Layout & Immersive Modes
    var showSaltTray by mutableStateOf(false)
    var showVaultSidebar by mutableStateOf(true)
    var sidebarAutoResolved by mutableStateOf(false)
    var isDocumentLargeScreenMode by mutableStateOf(false)
    var isCanvasFocusMode by mutableStateOf(false)
    val isImmersiveEditorMode: Boolean
        get() = selectedTab == NavTab.Notes && (
            (editorMode == EditorViewMode.Document && isDocumentLargeScreenMode) ||
                (editorMode == EditorViewMode.Canvas && isCanvasFocusMode)
            )
    var isCanvasDockCollapsed by mutableStateOf(false)
    var documentLayoutMode by mutableStateOf(DocumentLayoutMode.Split)
    var showCameraCaptureModal by mutableStateOf(false)
    var showVoiceCaptureModal by mutableStateOf(false)
    var showQuickTextCaptureModal by mutableStateOf(false)
    var showCompactSyncModal by mutableStateOf(false)
    var pendingLaunchRoute by mutableStateOf(LaunchRoute.None)
    var lightboxImageRequest by mutableStateOf<Pair<String, String?>?>(null)

    // UI Remaster state (Paper Studio + PC Command Palette + Mobile Capture Sheet)
    var canvasPaperPattern by mutableStateOf(CanvasPaperPattern.DotGrid)
    var canvasPaperTone by mutableStateOf(CanvasPaperTone.Auto)
    var canvasDockEdge by mutableStateOf(CanvasDockEdge.Top)
    var documentSplitRatio by mutableStateOf(0.5f)
    var showCommandPalette by mutableStateOf(false)
    var showShortcutCheatsheet by mutableStateOf(false)
    var showMobileCaptureSheet by mutableStateOf(false)
    var showGlobalNewPageDialog by mutableStateOf(false)
    var isNavRailCollapsed by mutableStateOf(false)

    var snackbarMessage by mutableStateOf<String?>(null)
    var deviceState by mutableStateOf(DeviceStateDto())

    // Multi-language settings
    var uiLanguage by mutableStateOf("system")
    var aiOutputLanguage by mutableStateOf("follow_ui")

    val activeAppLanguage: AppLanguage
        get() = resolveAppLanguage(uiLanguage, systemLanguageTag())

    val strings: SaltStrings
        get() = stringsFor(activeAppLanguage)

    val effectiveAiLanguageCode: String
        get() = resolveAiOutputLanguageCode(aiOutputLanguage, uiLanguage, systemLanguageTag())

    // Notes & Search
    val pages = mutableStateListOf<PageSummaryDto>()
    var activePage by mutableStateOf<PageSnapshotDto?>(null)
    var editableBody by mutableStateOf("")
    var activeDocumentSelection by mutableStateOf(TextRange.Zero)
    val pageMaterials = mutableStateListOf<MaterialItemViewDto>()
    val allMaterials = mutableStateListOf<MaterialItemViewDto>()
    var modeFilter by mutableStateOf<String?>(null)
    var tagFilter by mutableStateOf<String?>(null)
    var searchQuery by mutableStateOf("")
    val searchHits = mutableStateListOf<SearchHitDto>()
    private var optimisticStrokeSeq: Long = 0L

    // Canvas & Multi-Document State
    var activeCanvasId by mutableStateOf("main")
    var activeDocId by mutableStateOf("main")
    var selectedTool by mutableStateOf("pen")
    var selectedImageId by mutableStateOf<String?>(null)
    var uiPrefs by mutableStateOf(LocalUiPrefsDto())
    @set:JvmName("updateEditorAutoPairDelimitersState")
    var editorAutoPairDelimiters by mutableStateOf(true)
        private set
    @set:JvmName("updateDefaultMaterialStorageModeState")
    var defaultMaterialStorageMode by mutableStateOf(LOCAL_MATERIAL_STORAGE)
        private set
    @set:JvmName("updateDefaultStylusOnlyModeState")
    var defaultStylusOnlyMode by mutableStateOf(false)
        private set
    @set:JvmName("updateDefaultDocumentLayoutState")
    var defaultDocumentLayout by mutableStateOf("split")
        private set
    val penPalette = mutableStateListOf<Color>(
        *DEFAULT_PEN_PALETTE_ARGB.map(::argbLongToColor).toTypedArray(),
    )
    var selectedColorSlotIndex by mutableStateOf(0)
    val recentCustomColors = mutableStateListOf<Color>()
    var inkColor by mutableStateOf(Color(0xFF191C1E))
    var strokeWidth by mutableStateOf(3.2f)
    var stylusOnlyMode by mutableStateOf(false)
    var panX by mutableStateOf(0f)
    var panY by mutableStateOf(0f)
    var zoom by mutableStateOf(1f)
    val canvasStrokes = mutableStateListOf<RenderStrokeDto>()
    var syncUiVersion by mutableStateOf(0L)
    private val canvasViewports = mutableMapOf<Pair<String, String>, Triple<Float, Float, Float>>()
    private val inboxThumbFallbackByPrimary = mutableMapOf<String, String>()

    // Salt Halo State
    val haloPresets = mutableStateListOf<HaloPresetDto>()
    var activeCrystal by mutableStateOf<ActiveCrystalBubble?>(null)
    private var activeCancelHandle: CancelHandle? = null
    private var haloRequestId = 0L
    private var pageOpenRequestId = 0L

    // FSRS Review & v0.2 Micro-Session State
    val dueCards = mutableStateListOf<FsrsCardStateDto>()
    val allCards = mutableStateListOf<FsrsCardStateDto>()
    var currentCardRevealed by mutableStateOf(false)
    private var cardShownAtMs: Long = System.currentTimeMillis()
    var microSessionPlan by mutableStateOf<MicroSessionPlanDto?>(null)
    var microSessionIndex by mutableStateOf(0)
    var microSessionBudgetSecs by mutableStateOf(300)
    var microSessionRescueMode by mutableStateOf(true)
    var microSessionEnergyLevel by mutableStateOf(2)
    var geekSwipeEnabled by mutableStateOf(true)
    var isMicroSessionFinished by mutableStateOf(false)
    var activeSlicePreviewCard by mutableStateOf<ReviewCardViewDto?>(null)

    var activeCardHint by mutableStateOf<String?>(null)
        private set
    var isLoadingCardHint by mutableStateOf(false)
        private set
    var feynmanExpanded by mutableStateOf(false)
    var feynmanInput by mutableStateOf("")
    var feynmanEvaluation by mutableStateOf<FeynmanEvaluationDto?>(null)
        private set
    var isEvaluatingFeynman by mutableStateOf(false)
        private set
    var activeTransferQuiz by mutableStateOf<TransferQuizItemDto?>(null)
        private set
    var isLoadingTransferQuiz by mutableStateOf(false)
        private set
    var transferQuizAnswerRevealed by mutableStateOf(false)
    var leechTargetCard by mutableStateOf<ReviewCardViewDto?>(null)
        private set
    var activeLeechProposal by mutableStateOf<LeechSplitProposalDto?>(null)
        private set
    var isLoadingLeechProposal by mutableStateOf(false)
        private set
    var leechErrorMessage by mutableStateOf<String?>(null)
        private set
    var isApplyingLeechSplit by mutableStateOf(false)
        private set
    var activeReviewFocusLabel by mutableStateOf<String?>(null)
        private set
    var isBuildingReviewSession by mutableStateOf(false)
        private set
    var learningInsights by mutableStateOf<LearningInsightsSummaryDto?>(null)
        private set
    var relatedSparks by mutableStateOf<List<RelatedNoteSparkDto>>(emptyList())
        private set
    var sliceRelatedSparks by mutableStateOf<List<RelatedNoteSparkDto>>(emptyList())
        private set
    var weaknessBriefing by mutableStateOf<WeaknessBriefingState?>(null)
        private set
    var isSyncingEmbeddings by mutableStateOf(false)
        private set
    var lastEmbeddingReport by mutableStateOf<EmbeddingSyncReportDto?>(null)
        private set
    val inboxSuggestions = mutableStateMapOf<String, InboxPageSuggestionDto>()
    private var reviewSessionRequestId = 0L
    private var recallRequestId = 0L
    private var leechRequestId = 0L
    private var submittingMicroCardId: String? = null
    private var briefingCancelHandle: CancelHandle? = null
    private var briefingRequestId = 0L
    private var insightsJob: Job? = null
    private var relatedSparksJob: Job? = null
    private var sliceSparksJob: Job? = null
    private var inboxSuggestionsJob: Job? = null

    // Salt Inbox (盐池) State
    val inboxItems = mutableStateListOf<InboxItemViewDto>()
    var showArchivedInbox by mutableStateOf(false)
    val enrichingInboxIds = mutableStateListOf<String>()
    var playingAudioInboxId by mutableStateOf<String?>(null)
    private var activeAudioHandle: PlatformAudioPlaybackHandle? = null

    // Settings / BYOK / Sync / Metered Guard / Auto-Sync
    var routerConfig by mutableStateOf<RouterConfigDto?>(null)
    var routerSecretEpoch by mutableStateOf(0)
    var testingProviderId by mutableStateOf<String?>(null)
    val connectivityResults = mutableStateOf<Map<String, ConnectivityTestResultDto>>(emptyMap())
    var webDavConfig by mutableStateOf(WebDavConfigDto())
    var syncPrefs by mutableStateOf(LocalSyncPrefsDto())
    var networkState by mutableStateOf(currentNetworkState())
    var isMeteredNetwork by mutableStateOf(networkState.isMetered)
    var isSyncingWebDav by mutableStateOf(false)
    var isSyncingLan by mutableStateOf(false)
    var lastSyncReport by mutableStateOf<SyncReportDto?>(null)
    var lanNodeInfo by mutableStateOf<LanNodeInfoDto?>(null)
    val lanPeers = mutableStateListOf<LanPeerInfoDto>()
    val pairedPeers = mutableStateListOf<PairedPeerDto>()
    var autoSyncStatus by mutableStateOf(AutoSyncStatus())

    private var bodySaveJob: Job? = null
    private var pendingBodyDirty: Boolean = false
    private var pendingBodyPageId: String? = null
    private var pendingBodyDocId: String? = null
    private var pendingBodyText: String? = null
    private var titleSaveJob: Job? = null
    private var pendingTitlePageId: String? = null
    private var pendingTitleValue: String? = null
    private var periodicFlushJob: Job? = null
    private var lanObserverJob: Job? = null
    private var autoSyncJob: Job? = null
    private var isAutoSyncExecuting: Boolean = false
    private var localDirtyEpoch: Long = 0L
    private var lastSyncedEpoch: Long = 0L
    private var networkObserverDispose: (() -> Unit)? = null
    private var lastObservedSyncRevision: Long = 0L
    private var lastObservedInboxRevision: Long = 0L
    private var knownOnlinePairedIds: Set<String> = emptySet()

    init {
        bootstrapVault(checkOnboarding = true)
        startPeriodicDeltaFlusher()
        networkObserverDispose = observeNetworkState { newState ->
            scope.launch {
                val prev = networkState
                networkState = newState
                isMeteredNetwork = newState.isMetered

                val becameOnline = !prev.isOnline && newState.isOnline
                val becameUnmetered = prev.isMetered && !newState.isMetered
                val becameWifi = !prev.isWifiOrEthernet && newState.isWifiOrEthernet

                if (newState.isWifiOrEthernet) {
                    if (lanNodeInfo != null) {
                        val refreshed = withContext(Dispatchers.IO) { client.refreshLanNetwork() }
                        if (refreshed != null) {
                            lanNodeInfo = refreshed
                        }
                    } else if (syncPrefs.lanAutoStart) {
                        toggleLanP2p(true, silent = true)
                    }
                }

                if (becameOnline || becameUnmetered || becameWifi) {
                    if (localDirtyEpoch > lastSyncedEpoch || (lastSyncReport?.deferredAssets ?: 0) > 0) {
                        scheduleAutoSync(isCapture = true, forceNow = true)
                    }
                    retryPendingInboxEnrichments()
                }
            }
        }
    }

    fun applyLaunchRoute(route: LaunchRoute) {
        if (route == LaunchRoute.None) return
        pendingLaunchRoute = LaunchRoute.None
        when (route) {
            LaunchRoute.CameraCapture -> showCameraCaptureModal = true
            LaunchRoute.VoiceCapture -> showVoiceCaptureModal = true
            LaunchRoute.MicroReview -> {
                selectedTab = NavTab.Review
                startMicroReviewSession()
            }
            LaunchRoute.None -> Unit
        }
    }

    fun onExternalVaultMutated() {
        refreshInboxOnly()
        refreshCardsOnly()
        refreshMaterials()
        scheduleAutoSync(isCapture = true)
    }

    fun onAppResumed() {
        refreshInboxOnly()
        refreshPairedPeersOnly()
        if (localDirtyEpoch > lastSyncedEpoch) {
            scheduleAutoSync(isCapture = true, forceNow = true)
        }
    }

    fun triggerManualAutoSync() {
        scheduleAutoSync(isCapture = true, forceNow = true)
    }

    private fun scheduleAutoSync(isCapture: Boolean, forceNow: Boolean = false) {
        if (!forceNow) {
            if (isCapture && !syncPrefs.autoSyncOnCapture) return
            if (!isCapture && !syncPrefs.autoSyncOnEdit) return
        }
        localDirtyEpoch++
        if (autoSyncJob?.isActive == true) {
            if (isAutoSyncExecuting) {
                // Active pass will see localDirtyEpoch > targetEpoch and coalesce automatically
                return
            }
            if (forceNow || isCapture) {
                autoSyncJob?.cancel()
            } else {
                return
            }
        }
        val initialDelayMs = when {
            forceNow -> 0L
            isCapture -> 400L
            else -> 4_000L
        }
        autoSyncJob = scope.launch {
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
            }
            runAutoSyncLoop()
        }
    }

    private suspend fun runAutoSyncLoop() {
        while (scope.isActive && lastSyncedEpoch < localDirtyEpoch) {
            val targetEpoch = localDirtyEpoch
            val hasPaired = pairedPeers.any { it.autoSync }
            val canWebDav = webDavConfig.enabled && syncPrefs.autoSyncWebdav
            if (!hasPaired && !canWebDav) {
                lastSyncedEpoch = targetEpoch
                autoSyncStatus = AutoSyncStatus(AutoSyncStateKind.Idle)
                break
            }

            flushPendingBodyImmediately()
            withContext(Dispatchers.IO) {
                runCatching { client.flushDeltas() }
            }

            val net = networkState
            if (!net.isOnline) {
                autoSyncStatus = AutoSyncStatus(AutoSyncStateKind.PendingOffline)
                break
            }
            if (!net.isWifiOrEthernet && !canWebDav) {
                autoSyncStatus = AutoSyncStatus(AutoSyncStateKind.PendingOffline)
                break
            }

            isAutoSyncExecuting = true
            autoSyncStatus = AutoSyncStatus(AutoSyncStateKind.Syncing)
            val source = client
            var lanSucceeded = false
            var webDavSucceeded = false
            try {
                syncMutex.withLock {
                    if (source !== client) return@withLock
                    if (net.isWifiOrEthernet && hasPaired) {
                        if (lanNodeInfo == null && syncPrefs.lanAutoStart) {
                            setLanMulticastLock(true)
                            val started = withContext(Dispatchers.IO) {
                                runCatching { source.startLanP2p(enableMdns = true) }.getOrNull()
                            }
                            if (source === client && started != null) {
                                lanNodeInfo = started
                                startLanObserver()
                            } else if (started == null) {
                                setLanMulticastLock(false)
                            }
                        }
                        val lanReport = withContext(Dispatchers.IO) {
                            runCatching { source.syncAllPairedLanPeers() }.getOrNull()
                        }
                        if (source === client && lanReport != null && lanReport.succeededPeers > 0) {
                            lanSucceeded = true
                            if (lanReport.totalReceivedPackets > 0 || lanReport.totalReceivedAssets > 0) {
                                syncUiVersion++
                                lastObservedSyncRevision = withContext(Dispatchers.IO) {
                                    runCatching { source.getSyncRevision() }.getOrDefault(lastObservedSyncRevision)
                                }
                                lastObservedInboxRevision = withContext(Dispatchers.IO) {
                                    runCatching { source.getInboxSyncRevision() }.getOrDefault(lastObservedInboxRevision)
                                }
                                refreshAll()
                                activePage?.meta?.pageId?.let { reloadCurrentPageInPlace(it) }
                            }
                        }
                    }

                    val shouldRunWebDav = canWebDav && (!lanSucceeded || net.isMetered || syncPrefs.mirrorWebdavAfterLan)
                    if (source === client && shouldRunWebDav) {
                        val davReport = withContext(Dispatchers.IO) {
                            runCatching { source.syncWebDavNow(isMetered = net.isMetered) }.getOrNull()
                        }
                        if (source === client && davReport != null) {
                            lastSyncReport = davReport
                            webDavSucceeded = davReport.errors.isEmpty()
                            if (davReport.downloadedDeltas > 0 || davReport.downloadedAssets > 0) {
                                syncUiVersion++
                                refreshAll()
                                activePage?.meta?.pageId?.let { reloadCurrentPageInPlace(it) }
                            }
                        }
                    }
                }
            } finally {
                isAutoSyncExecuting = false
            }

            if (lanSucceeded || webDavSucceeded) {
                lastSyncedEpoch = targetEpoch
                refreshPairedPeersOnly()
                autoSyncStatus = AutoSyncStatus(
                    kind = AutoSyncStateKind.Synced,
                    lastSyncedUtcMs = System.currentTimeMillis(),
                )
            } else {
                autoSyncStatus = AutoSyncStatus(
                    kind = if (net.isWifiOrEthernet && hasPaired && !canWebDav) {
                        AutoSyncStateKind.PendingOffline
                    } else {
                        AutoSyncStateKind.Error
                    },
                )
                break
            }
        }
    }

    private fun startPeriodicDeltaFlusher() {
        periodicFlushJob?.cancel()
        periodicFlushJob = scope.launch {
            while (isActive) {
                delay(8_000L)
                withContext(Dispatchers.IO) {
                    runCatching { client.flushDeltas() }
                }
            }
        }
    }

    private fun startLanObserver() {
        lanObserverJob?.cancel()
        lanObserverJob = scope.launch {
            while (isActive && lanNodeInfo != null) {
                val (peers, paired, rev, inboxRev) = withContext(Dispatchers.IO) {
                    val p = runCatching { client.listLanPeers() }.getOrDefault(emptyList())
                    val pr = runCatching { client.listPairedPeers() }.getOrDefault(pairedPeers.toList())
                    val r = runCatching { client.getSyncRevision() }.getOrDefault(lastObservedSyncRevision)
                    val ir = runCatching { client.getInboxSyncRevision() }.getOrDefault(lastObservedInboxRevision)
                    listOf(p, pr, r, ir)
                }.let {
                    @Suppress("UNCHECKED_CAST")
                    Quad(
                        it[0] as List<LanPeerInfoDto>,
                        it[1] as List<PairedPeerDto>,
                        it[2] as Long,
                        it[3] as Long,
                    )
                }

                lanPeers.clear()
                lanPeers.addAll(peers)
                pairedPeers.clear()
                pairedPeers.addAll(paired)

                val currentOnlinePaired = peers.filter { it.isPaired }.map { it.deviceId }.toSet()
                val newlyOnlinePaired = currentOnlinePaired - knownOnlinePairedIds
                knownOnlinePairedIds = currentOnlinePaired
                if (newlyOnlinePaired.isNotEmpty() && syncPrefs.autoSyncOnCapture) {
                    scheduleAutoSync(isCapture = true, forceNow = true)
                }

                if (rev > lastObservedSyncRevision) {
                    val revDelta = rev - lastObservedSyncRevision
                    val inboxDelta = (inboxRev - lastObservedInboxRevision).coerceAtLeast(0L)
                    lastObservedSyncRevision = rev
                    lastObservedInboxRevision = inboxRev
                    syncUiVersion = maxOf(syncUiVersion + 1L, rev)
                    if (inboxDelta > 0L && inboxDelta == revDelta) {
                        refreshInboxOnly()
                    } else {
                        refreshAll()
                        activePage?.meta?.pageId?.let { reloadCurrentPageInPlace(it) }
                        showToast(strings.lanIncomingSyncToast)
                    }
                }
                if (peers.any { it.relayAvailable && it.isPaired } &&
                    inboxItems.any { it.transcriptStatus == "waiting_for_lan_relay" }
                ) {
                    retryPendingInboxEnrichments()
                }
                delay(1_800L)
            }
        }
    }

    private fun bootstrapVault(checkOnboarding: Boolean) {
        scope.launch {
            val source = client
            val prefsVersion = uiPrefsWriteVersion
            val isFirstLaunch = withContext(Dispatchers.IO) {
                val existing = source.listPages()
                if (existing.isEmpty()) {
                    source.ensureWelcomePage()
                    true
                } else {
                    false
                }
            }
            val (rev, inboxRev, prefs, paired, loadedUiPrefs) = withContext(Dispatchers.IO) {
                listOf(
                    runCatching { source.getSyncRevision() }.getOrDefault(0L),
                    runCatching { source.getInboxSyncRevision() }.getOrDefault(0L),
                    runCatching { source.getSyncPrefs() }.getOrDefault(LocalSyncPrefsDto()),
                    runCatching { source.listPairedPeers() }.getOrDefault(emptyList()),
                    runCatching { source.getUiPrefs() }.getOrDefault(LocalUiPrefsDto()),
                )
            }
            if (source !== client) return@launch
            @Suppress("UNCHECKED_CAST")
            run {
                lastObservedSyncRevision = rev as Long
                lastObservedInboxRevision = inboxRev as Long
                syncPrefs = prefs as LocalSyncPrefsDto
                pairedPeers.clear()
                pairedPeers.addAll(paired as List<PairedPeerDto>)
                if (prefsVersion == uiPrefsWriteVersion && pendingUiPrefsRetry == null) {
                    applyUiPrefs(loadedUiPrefs as LocalUiPrefsDto, applyEditorDefaults = true)
                }
            }

            if (checkOnboarding && isFirstLaunch) {
                showOnboarding = true
            }
            refreshAllSyncSnapshot()
            if (source !== client) return@launch
            val preferredId = uiPrefs.recentPages
                .firstOrNull { rp -> pages.any { it.meta.pageId == rp.pageId } }
                ?.pageId
                ?: pages.firstOrNull()?.meta?.pageId
            if (preferredId != null) {
                openPage(
                    pageId = preferredId,
                    switchToNotesTab = false,
                    recordVisit = false,
                )
            }
            if ((prefs as LocalSyncPrefsDto).lanAutoStart && networkState.isWifiOrEthernet && lanNodeInfo == null) {
                toggleLanP2p(true, silent = true)
            }
        }
    }

    private fun applyUiPrefs(prefs: LocalUiPrefsDto, applyEditorDefaults: Boolean = false) {
        uiPrefs = prefs
        editorAutoPairDelimiters = prefs.editorAutoPairDelimiters
        defaultMaterialStorageMode = prefs.defaultMaterialStorageMode
        defaultStylusOnlyMode = prefs.defaultStylusOnlyMode
        defaultDocumentLayout = prefs.defaultDocumentLayout
        if (applyEditorDefaults) {
            stylusOnlyMode = defaultStylusOnlyMode
            documentLayoutMode = when (defaultDocumentLayout) {
                "edit_only" -> DocumentLayoutMode.EditOnly
                "preview_only" -> DocumentLayoutMode.PreviewOnly
                else -> DocumentLayoutMode.Split
            }
        }
        val defaults = DEFAULT_PEN_PALETTE_ARGB.map(::argbLongToColor)
        val mergedPalette = (0 until 5).map { idx ->
            prefs.penPaletteArgb.getOrNull(idx)?.let(::argbLongToColor) ?: defaults[idx]
        }
        penPalette.clear()
        penPalette.addAll(mergedPalette)
        recentCustomColors.clear()
        recentCustomColors.addAll(prefs.recentCustomColorsArgb.map(::argbLongToColor))
        if (selectedColorSlotIndex !in 0..4) {
            selectedColorSlotIndex = 0
        }
        inkColor = penPalette[selectedColorSlotIndex]
    }

    private suspend fun refreshAllSyncSnapshot() {
        val source = client
        val routerVer = routerConfigWriteVersion
        val (first, second, third, allInbox) = withContext(Dispatchers.IO) {
            val dev = runCatching { source.getDeviceState() }.getOrDefault(DeviceStateDto())
            val list = runCatching { source.listPages() }.getOrDefault(emptyList())
            val presets = runCatching { source.getHaloPresets() }.getOrDefault(emptyList())
            val due = runCatching { source.listDueCards() }.getOrDefault(emptyList())
            val all = runCatching { source.listAllCards() }.getOrDefault(emptyList())
            val rcfg = runCatching { source.getRouterConfig() }.getOrNull()
            val dav = runCatching { source.getWebDavConfig() }.getOrDefault(WebDavConfigDto())
            val inbox = runCatching { source.listInboxItems(showArchivedInbox, 80) }.getOrDefault(emptyList())
            val prefs = runCatching { source.getSyncPrefs() }.getOrDefault(LocalSyncPrefsDto())
            val paired = runCatching { source.listPairedPeers() }.getOrDefault(emptyList())
            val fullInbox = runCatching { source.listInboxItems(true, 200) }.getOrDefault(inbox)
            Quad(
                Triple(dev, list, presets),
                Triple(due, all, rcfg),
                Quad(dav, inbox, prefs, paired),
                fullInbox,
            )
        }
        if (source !== client) return
        deviceState = first.first
        pages.clear()
        pages.addAll(first.second)
        haloPresets.clear()
        haloPresets.addAll(first.third)
        dueCards.clear()
        dueCards.addAll(second.first)
        allCards.clear()
        allCards.addAll(second.second)
        val rcfg = second.third
        if (routerVer == routerConfigWriteVersion && rcfg != null) {
            routerConfig = rcfg
            if (!isSavingLanguage && settingsState.languageSaveError == null) {
                uiLanguage = rcfg.uiLanguage.ifBlank { "system" }
                aiOutputLanguage = rcfg.aiOutputLanguage.ifBlank { "follow_ui" }
            }
            settingsState.syncBaseline(source, rcfg)
        }
        webDavConfig = third.first
        inboxItems.clear()
        inboxItems.addAll(third.second)
        syncPrefs = third.third
        pairedPeers.clear()
        pairedPeers.addAll(third.fourth)
        updateInboxThumbFallbackMap(allInbox)
        loadMaterials()
        refreshLearningInsights()
        refreshInboxSuggestions(third.second)
    }

    private fun updateInboxThumbFallbackMap(items: List<InboxItemViewDto>) {
        inboxThumbFallbackByPrimary.clear()
        items.forEach { item ->
            val primary = item.primaryAssetPath?.trim()?.removePrefix("./")?.trimStart('/')
            val thumb = item.thumbAssetPath?.trim()?.removePrefix("./")?.trimStart('/')
            if (!primary.isNullOrBlank() && !thumb.isNullOrBlank()) {
                inboxThumbFallbackByPrimary[primary] = thumb
            }
        }
    }

    fun findInboxThumbFallback(primaryRelPath: String): String? {
        val norm = primaryRelPath.trim().replace('\\', '/').removePrefix("./").trimStart('/')
        return inboxThumbFallbackByPrimary[norm]
    }

    fun requestSwitchVaultDirectory(
        newVaultPath: String,
        persistPath: (String) -> Unit = ::saveLastVaultDirectory,
    ) {
        if (switchingVault || client.vaultPath == newVaultPath) return
        if (settingsState.hasAnyUnsavedChanges) {
            pendingVaultSwitchPath = newVaultPath
            pendingVaultSwitchPersist = persistPath
        } else {
            cancelPendingVaultSwitch()
            switchVaultDirectory(newVaultPath, persistPath)
        }
    }

    fun cancelPendingVaultSwitch() {
        pendingVaultSwitchPath = null
        pendingVaultSwitchPersist = null
    }

    fun confirmVaultSwitchDiscardAndProceed() {
        val target = pendingVaultSwitchPath ?: return
        val persist = pendingVaultSwitchPersist ?: return
        cancelPendingVaultSwitch()
        settingsState.discardAiChanges()
        settingsState.discardIntelligenceChanges()
        switchVaultDirectory(target, persist)
    }

    fun confirmVaultSwitchSaveAndProceed() {
        val target = pendingVaultSwitchPath ?: return
        val persist = pendingVaultSwitchPersist ?: return
        if (settingsState.isSavingAi || settingsState.isSavingIntelligence) return
        val source = client
        scope.launch {
            if (source !== client || pendingVaultSwitchPath != target || pendingVaultSwitchPersist !== persist) return@launch
            if (settingsState.hasUnfinishedAddProviderDraft) {
                val committed = settingsState.commitAddProviderDraft()
                if (committed == null) {
                    val message = strings.v071BetaStrings.addProviderRequiresModelHint
                    settingsState.aiSaveError = message
                    cancelPendingVaultSwitch()
                    showToast(message)
                    return@launch
                }
            }
            val aiSaved = !settingsState.hasUnsavedAiChanges || saveAiSettingsAwait()
            if (source !== client || pendingVaultSwitchPath != target || pendingVaultSwitchPersist !== persist) return@launch
            val intelligenceSaved = aiSaved &&
                (!settingsState.hasUnsavedIntelligenceChanges || saveIntelligenceSettingsAwait())
            if (source !== client || pendingVaultSwitchPath != target || pendingVaultSwitchPersist !== persist) return@launch
            cancelPendingVaultSwitch()
            if (intelligenceSaved && !settingsState.hasAnyUnsavedChanges) {
                switchVaultDirectory(target, persist)
            }
        }
    }

    fun switchVaultDirectory(newVaultPath: String) = requestSwitchVaultDirectory(newVaultPath)

    internal fun switchVaultDirectory(newVaultPath: String, persistPath: (String) -> Unit) {
        if (switchingVault || client.vaultPath == newVaultPath) return
        switchingVault = true
        val source = client
        sourceOpenRequest++
        isCleaningPdfCache = false
        pdfWorkflowState.bindClient(null)
        scope.launch {
            flushPendingBodyImmediately()
            lanObserverJob?.cancel()
            autoSyncJob?.cancel()
            runCatching {
                withContext(Dispatchers.IO) {
                    source.stopLanP2p()
                    source.flushDeltas()
                    openSaltNoteClient(newVaultPath, deviceName, source.secretVault)
                }
            }.onSuccess { newClient ->
                setLanMulticastLock(false)
                lanNodeInfo = null
                lanPeers.clear()
                pairedPeers.clear()
                knownOnlinePairedIds = emptySet()
                localDirtyEpoch = 0L
                lastSyncedEpoch = 0L
                autoSyncStatus = AutoSyncStatus()
                persistPath(newVaultPath)
                stopInboxAudioPlayback()
                client = newClient
                discoveryGeneration++
                pendingUiPrefsRetry = null
                cancelPendingVaultSwitch()
                routerConfig = null
                routerSecretEpoch++
                isSavingLanguage = false
                uiLanguage = "system"
                aiOutputLanguage = "follow_ui"
                settingsState.bindClient(newClient)
                pdfWorkflowState.bindClient(newClient)
                switchingVault = false
                activePage = null
                editableBody = ""
                activeDocumentSelection = TextRange.Zero
                bodySaveJob?.cancel()
                bodySaveJob = null
                pendingBodyDirty = false
                pendingBodyPageId = null
                pendingBodyDocId = null
                pendingBodyText = null
                titleSaveJob?.cancel()
                titleSaveJob = null
                pendingTitlePageId = null
                pendingTitleValue = null
                searchJob?.cancel()
                searchJob = null
                searchRequestId++
                searchQuery = ""
                searchHits.clear()
                strokeLoadRequestId++
                canvasStrokes.clear()
                pages.clear()
                dueCards.clear()
                allCards.clear()
                inboxItems.clear()
                enrichingInboxIds.clear()
                lastSyncReport = null
                connectivityResults.value = emptyMap()
                testingProviderId = null
                isSyncingWebDav = false
                isSyncingLan = false
                pageMaterials.clear()
                allMaterials.clear()
                activeCanvasId = "main"
                activeDocId = "main"
                canvasViewports.clear()
                inboxThumbFallbackByPrimary.clear()
                selectedImageId = null
                closeCrystalBubble()
                cancelAndCloseWeaknessBriefing()
                reviewSessionRequestId++
                isBuildingReviewSession = false
                resetActiveRecallState()
                isApplyingLeechSplit = false
                dismissLeechDialog()
                activeReviewFocusLabel = null
                learningInsights = null
                relatedSparks = emptyList()
                sliceRelatedSparks = emptyList()
                inboxSuggestions.clear()
                lastEmbeddingReport = null
                isSyncingEmbeddings = false
                microSessionPlan = null
                isMicroSessionFinished = false
                activeSlicePreviewCard = null
                isDocumentLargeScreenMode = false
                isCanvasFocusMode = false
                bootstrapVault(checkOnboarding = false)
                showToast(strings.vaultSwitchedToast)
            }.onFailure { err ->
                pdfWorkflowState.bindClient(client)
                pdfWorkflowState.refreshPendingRuns()
                switchingVault = false
                showToast("${strings.vaultSwitchFailedPrefix}${err.message}")
            }
        }
    }

    fun refreshAll() {
        scope.launch {
            val source = client
            refreshAllSyncSnapshot()
            uiPrefsMutex.withLock {
                if (source !== client) return@withLock
                val writeVersion = uiPrefsWriteVersion
                val loadedUiPrefs = withContext(Dispatchers.IO) {
                    runCatching { source.getUiPrefs() }.getOrNull()
                }
                if (source === client && writeVersion == uiPrefsWriteVersion &&
                    pendingUiPrefsRetry == null && loadedUiPrefs != null
                ) {
                    applyUiPrefs(loadedUiPrefs)
                }
            }
        }
    }

    fun flushPendingDraftsBlocking() {
        bodySaveJob?.cancel()
        bodySaveJob = null
        val source = client
        val pid = pendingBodyPageId ?: activePage?.meta?.pageId
        val did = pendingBodyDocId ?: activeDocId
        val snapshotBody = pendingBodyText ?: editableBody
        if (pendingBodyDirty && pid != null) {
            pendingBodyDirty = false
            pendingBodyPageId = null
            pendingBodyDocId = null
            pendingBodyText = null
            runCatching { source.updatePageDocumentBody(pid, did, snapshotBody) }
        }
        titleSaveJob?.cancel()
        titleSaveJob = null
        val titlePid = pendingTitlePageId
        val titleSnapshot = pendingTitleValue
        if (titlePid != null && titleSnapshot != null) {
            pendingTitlePageId = null
            pendingTitleValue = null
            runCatching { source.updatePageMeta(titlePid, title = titleSnapshot) }
        }
    }

    private suspend fun flushPendingBodyImmediately() {
        bodySaveJob?.cancel()
        bodySaveJob = null
        val source = client
        val pid = pendingBodyPageId ?: activePage?.meta?.pageId
        val did = pendingBodyDocId ?: activeDocId
        if (pendingBodyDirty && pid != null) {
            val snapshotBody = pendingBodyText ?: editableBody
            pendingBodyDirty = false
            pendingBodyPageId = null
            pendingBodyDocId = null
            pendingBodyText = null
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                runCatching { source.updatePageDocumentBody(pid, did, snapshotBody) }
            }
        }
        titleSaveJob?.cancel()
        titleSaveJob = null
        val titlePid = pendingTitlePageId
        val titleSnapshot = pendingTitleValue
        if (titlePid != null && titleSnapshot != null) {
            pendingTitlePageId = null
            pendingTitleValue = null
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                runCatching { source.updatePageMeta(titlePid, title = titleSnapshot) }
            }
        }
    }

    private suspend fun reloadCurrentPageInPlace(pageId: String) {
        val source = client
        val snap = withContext(Dispatchers.IO) {
            runCatching { source.getPageSnapshot(pageId) }.getOrNull()
        } ?: return
        if (client !== source || activePage?.meta?.pageId != pageId) return
        activePage = snap
        refreshRelatedSparksForPage(pageId)
        val standalone = snap.canvases.filter { !it.isInline && !it.deleted }
        if (snap.canvases.none { it.canvasId == activeCanvasId && !it.deleted }) {
            activeCanvasId = standalone.firstOrNull()?.canvasId ?: "main"
        }
        val activeDocs = snap.documents.filter { !it.deleted }
        if (activeDocs.none { it.docId == activeDocId }) {
            activeDocId = activeDocs.firstOrNull()?.docId ?: "main"
            activeDocumentSelection = TextRange.Zero
        }
        if (!pendingBodyDirty) {
            editableBody = activeDocs.firstOrNull { it.docId == activeDocId }?.bodyMarkdown
                ?: snap.bodyMarkdown
        }
        reloadCanvasStrokes(activeCanvasId)
    }

    fun openPage(
        pageId: String,
        targetHaloId: String? = null,
        initialMode: EditorViewMode? = null,
        targetCanvasId: String? = null,
        targetDocId: String? = null,
        switchToNotesTab: Boolean = true,
        recordVisit: Boolean = true,
    ) {
        activePage?.meta?.pageId?.let { curPid ->
            canvasViewports[curPid to activeCanvasId] = Triple(panX, panY, zoom)
        }
        val source = client
        val requestId = ++pageOpenRequestId
        scope.launch {
            flushPendingBodyImmediately()
            val snap = withContext(Dispatchers.IO) {
                runCatching { source.flushDeltas() }
                runCatching { source.getPageSnapshot(pageId) }.getOrNull()
            } ?: return@launch
            if (client !== source || requestId != pageOpenRequestId) return@launch

            val priorVisit = uiPrefs.recentPages.firstOrNull { it.pageId == pageId }
            val standaloneCanvases = snap.canvases.filter { !it.isInline && !it.deleted }
            val nextCanvasId = targetCanvasId?.takeIf { cid ->
                snap.canvases.any { it.canvasId == cid && !it.deleted }
            } ?: priorVisit?.lastCanvasId?.takeIf { cid ->
                standaloneCanvases.any { it.canvasId == cid }
            } ?: standaloneCanvases.firstOrNull()?.canvasId ?: "main"

            val activeDocs = snap.documents.filter { !it.deleted }
            val nextDocId = targetDocId?.takeIf { did ->
                activeDocs.any { it.docId == did }
            } ?: priorVisit?.lastDocId?.takeIf { did ->
                activeDocs.any { it.docId == did }
            } ?: activeDocs.firstOrNull()?.docId ?: "main"

            val resolvedMode = when {
                initialMode != null -> initialMode
                targetCanvasId != null -> EditorViewMode.Canvas
                targetDocId != null -> EditorViewMode.Document
                else -> EditorViewMode.entries.firstOrNull { it.visitKey == priorVisit?.lastMode }
                    ?: if (snap.meta.mode == "journal") EditorViewMode.Canvas else EditorViewMode.Document
            }

            if (activePage?.meta?.pageId != pageId) {
                closeCrystalBubble()
                relatedSparks = emptyList()
            }
            if (activePage?.meta?.pageId != pageId || activeDocId != nextDocId) {
                activeDocumentSelection = TextRange.Zero
            }
            activePage = snap
            updatePageMaterials()
            refreshRelatedSparksForPage(pageId)
            activeCanvasId = nextCanvasId
            activeDocId = nextDocId
            editableBody = activeDocs.firstOrNull { it.docId == nextDocId }?.bodyMarkdown
                ?: snap.bodyMarkdown
            selectedImageId = null
            if (selectedTool == "select") selectedTool = "pen"
            editorMode = resolvedMode

            val (vpX, vpY, vpZ) = canvasViewports[pageId to nextCanvasId] ?: Triple(0f, 0f, 1f)
            panX = vpX
            panY = vpY
            zoom = vpZ

            if (switchToNotesTab) {
                selectedTab = NavTab.Notes
            }
            reloadCanvasStrokes(nextCanvasId)

            if (recordVisit) {
                recordVisitInBackground(
                    pageId = pageId,
                    mode = resolvedMode.visitKey,
                    canvasId = nextCanvasId,
                    docId = nextDocId,
                )
            }

            if (targetHaloId != null) {
                val halo = snap.halos.firstOrNull { it.haloId == targetHaloId }
                if (halo != null) {
                    if (!halo.canvasId.isNullOrBlank()) {
                        editorMode = EditorViewMode.Canvas
                        if (halo.canvasId != activeCanvasId) {
                            switchCanvas(halo.canvasId!!)
                        }
                    } else if (!halo.docId.isNullOrBlank()) {
                        editorMode = EditorViewMode.Document
                        if (halo.docId != activeDocId) {
                            switchDocument(halo.docId!!)
                        }
                    }
                    openPersistedHaloBubble(halo)
                }
            }
        }
    }

    private fun recordVisitInBackground(
        pageId: String,
        mode: String?,
        canvasId: String?,
        docId: String?,
    ) {
        recordRecentVisit { it.recordPageVisit(pageId, mode, canvasId, docId) }
    }

    fun recordCardVisit(cardId: String, pageId: String) {
        if (cardId.isBlank() || pageId.isBlank()) return
        recordRecentVisit { it.recordCardVisit(cardId, pageId) }
    }

    private fun recordRecentVisit(record: (SaltNoteClient) -> LocalUiPrefsDto) {
        val source = client
        scope.launch {
            uiPrefsMutex.withLock {
                if (source !== client) return@withLock
                val updated = withContext(Dispatchers.IO) { runCatching { record(source) }.getOrNull() }
                if (source === client && updated != null) {
                    uiPrefs = uiPrefs.copy(recentPages = updated.recentPages, recentCards = updated.recentCards)
                }
            }
        }
    }

    fun recentPagesForHome(limit: Int = 6): List<PageSummaryDto> {
        val byId = pages.associateBy { it.meta.pageId }
        val result = ArrayList<PageSummaryDto>(limit)
        val seen = HashSet<String>()
        for (visit in uiPrefs.recentPages) {
            val summary = byId[visit.pageId] ?: continue
            if (seen.add(summary.meta.pageId)) {
                result.add(summary)
                if (result.size >= limit) return result
            }
        }
        for (summary in pages) {
            if (seen.add(summary.meta.pageId)) {
                result.add(summary)
                if (result.size >= limit) break
            }
        }
        return result
    }

    fun recentCardsForHome(limit: Int = 5): List<FsrsCardStateDto> {
        val dueById = dueCards.associateBy { it.cardId }
        val allById = allCards.associateBy { it.cardId }
        val result = ArrayList<FsrsCardStateDto>(limit)
        val seen = HashSet<String>()
        for (visit in uiPrefs.recentCards) {
            val card = dueById[visit.cardId] ?: allById[visit.cardId] ?: continue
            if (seen.add(card.cardId)) {
                result.add(card)
                if (result.size >= limit) return result
            }
        }
        for (card in dueCards) {
            if (seen.add(card.cardId)) {
                result.add(card)
                if (result.size >= limit) return result
            }
        }
        for (card in allCards) {
            if (seen.add(card.cardId)) {
                result.add(card)
                if (result.size >= limit) break
            }
        }
        return result
    }

    fun selectPenColorSlot(index: Int) {
        if (index !in penPalette.indices) return
        selectedColorSlotIndex = index
        inkColor = penPalette[index]
        if (selectedTool.startsWith("halo_") || selectedTool == "eraser" || selectedTool == "pan" || selectedTool == "select") {
            selectedTool = "pen"
        }
    }

    fun updatePenColorSlot(index: Int, color: Color) {
        if (index !in 0..4) return
        val argb = colorToArgbLong(color)
        val normalizedColor = argbLongToColor(argb)
        penPalette[index] = normalizedColor
        selectedColorSlotIndex = index
        inkColor = normalizedColor
        if (selectedTool.startsWith("halo_") || selectedTool == "eraser" || selectedTool == "pan" || selectedTool == "select") {
            selectedTool = "pen"
        }
        recentCustomColors.removeAll { colorToArgbLong(it) == argb }
        recentCustomColors.add(0, normalizedColor)
        while (recentCustomColors.size > 8) {
            recentCustomColors.removeAt(recentCustomColors.lastIndex)
        }
        persistCurrentPalettePrefs()
    }

    fun resetPenPaletteDefaults() {
        val defaults = DEFAULT_PEN_PALETTE_ARGB.map(::argbLongToColor)
        penPalette.clear()
        penPalette.addAll(defaults)
        inkColor = penPalette.getOrElse(selectedColorSlotIndex) { defaults.first() }
        persistCurrentPalettePrefs()
    }

    private fun persistCurrentPalettePrefs() {
        persistUiPrefs(uiPrefs.copy(
            penPaletteArgb = penPalette.take(5).map(::colorToArgbLong),
            recentCustomColorsArgb = recentCustomColors.take(8).map(::colorToArgbLong),
        ))
    }

    fun setEditorAutoPairDelimiters(enabled: Boolean) {
        editorAutoPairDelimiters = enabled
        persistUiPrefs(uiPrefs.copy(editorAutoPairDelimiters = enabled))
    }

    fun setDefaultMaterialStorageMode(mode: String) {
        if (mode != LOCAL_MATERIAL_STORAGE && mode != VAULT_MATERIAL_STORAGE) return
        defaultMaterialStorageMode = mode
        persistUiPrefs(uiPrefs.copy(defaultMaterialStorageMode = mode))
    }

    fun setDefaultStylusOnlyMode(enabled: Boolean) {
        defaultStylusOnlyMode = enabled
        persistUiPrefs(uiPrefs.copy(defaultStylusOnlyMode = enabled))
    }

    fun setDefaultDocumentLayout(layout: String) {
        if (layout != "split" && layout != "edit_only" && layout != "preview_only") return
        defaultDocumentLayout = layout
        persistUiPrefs(uiPrefs.copy(defaultDocumentLayout = layout))
    }

    private fun persistUiPrefs(nextPrefs: LocalUiPrefsDto) {
        uiPrefs = nextPrefs
        val targetVersion = ++uiPrefsWriteVersion
        val source = client
        pendingUiPrefsRetry = nextPrefs
        scope.launch {
            uiPrefsMutex.withLock {
                if (source !== client || targetVersion != uiPrefsWriteVersion) return@withLock
                val prefs = uiPrefs
                val result = runCatching { withContext(Dispatchers.IO) { source.saveUiPrefs(prefs) } }
                if (source !== client || targetVersion != uiPrefsWriteVersion) return@withLock
                result.onSuccess {
                    settingsState.uiPrefsSaveError = null
                    pendingUiPrefsRetry = null
                }.onFailure {
                    val message = it.message ?: strings.requestFailed
                    settingsState.uiPrefsSaveError = message
                    showToast("${strings.saveFailedPrefix}$message")
                }
            }
        }
    }

    fun retryUiPrefsSave() {
        val prefs = pendingUiPrefsRetry ?: uiPrefs
        persistUiPrefs(prefs.copy(recentPages = uiPrefs.recentPages, recentCards = uiPrefs.recentCards))
    }

    fun selectEditorMode(mode: EditorViewMode) {
        if (mode == editorMode) return
        editorMode = mode
        activePage?.meta?.pageId?.let { recordVisitInBackground(it, mode.visitKey, activeCanvasId, activeDocId) }
    }

    // ------------------------------------------------------------------------
    // Multi-Canvas & Multi-Document Management (v0.3-alpha)
    // ------------------------------------------------------------------------

    fun switchCanvas(canvasId: String) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        if (canvasId == activeCanvasId && editorMode == EditorViewMode.Canvas) return
        canvasViewports[pid to activeCanvasId] = Triple(panX, panY, zoom)
        activeCanvasId = canvasId
        selectedImageId = null
        if (selectedTool == "select") selectedTool = "pen"
        editorMode = EditorViewMode.Canvas
        val (vpX, vpY, vpZ) = canvasViewports[pid to canvasId] ?: Triple(0f, 0f, 1f)
        panX = vpX
        panY = vpY
        zoom = vpZ
        reloadCanvasStrokes(canvasId)
        recordVisitInBackground(pid, "canvas", canvasId, activeDocId)
    }

    fun createCanvas(title: String? = null) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        val standaloneCount = page.canvases.count { !it.isInline && !it.deleted }
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: "${strings.canvasesSection} ${standaloneCount + 1}"
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.createPageCanvas(pid, resolvedTitle)
                }
            }.onSuccess { created ->
                canvasViewports[pid to activeCanvasId] = Triple(panX, panY, zoom)
                activeCanvasId = created.canvasId
                editorMode = EditorViewMode.Canvas
                panX = 0f
                panY = 0f
                zoom = 1f
                reloadCurrentPageInPlace(pid)
                refreshPageListOnly()
                recordVisitInBackground(pid, "canvas", created.canvasId, activeDocId)
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun renameCanvas(canvasId: String, newTitle: String) {
        val pid = activePage?.meta?.pageId ?: return
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.renamePageCanvas(pid, canvasId, clean)
                }
            }.onSuccess {
                reloadCurrentPageInPlace(pid)
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.updateFailedPrefix}${err.message}")
            }
        }
    }

    fun deleteCanvas(canvasId: String) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        val remaining = page.canvases.filter { !it.isInline && !it.deleted && it.canvasId != canvasId }
        if (remaining.isEmpty()) {
            showToast(strings.cannotDeleteLastCanvas)
            return
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.deletePageCanvas(pid, canvasId)
                }
            }.onSuccess {
                canvasViewports.remove(pid to canvasId)
                if (activeCanvasId == canvasId) {
                    activeCanvasId = remaining.first().canvasId
                    val (vpX, vpY, vpZ) = canvasViewports[pid to activeCanvasId] ?: Triple(0f, 0f, 1f)
                    panX = vpX
                    panY = vpY
                    zoom = vpZ
                }
                reloadCurrentPageInPlace(pid)
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.deleteFailedPrefix}${err.message}")
            }
        }
    }

    fun switchDocument(docId: String) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        val source = client
        scope.launch {
            flushPendingBodyImmediately()
            val refreshed = withContext(Dispatchers.IO) {
                runCatching { source.getPageSnapshot(pid) }.getOrNull()
            } ?: page
            if (source !== client || activePage?.meta?.pageId != pid) return@launch
            activePage = refreshed
            val targetDoc = refreshed.documents.firstOrNull { !it.deleted && it.docId == docId }
                ?: refreshed.documents.firstOrNull { !it.deleted }
                ?: return@launch
            if (activeDocId != targetDoc.docId) activeDocumentSelection = TextRange.Zero
            activeDocId = targetDoc.docId
            editableBody = targetDoc.bodyMarkdown
            editorMode = EditorViewMode.Document
            recordVisitInBackground(pid, "document", activeCanvasId, targetDoc.docId)
        }
    }

    fun createDocument(title: String? = null) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        val docCount = page.documents.count { !it.deleted }
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: "${strings.documentsSection} ${docCount + 1}"
        scope.launch {
            flushPendingBodyImmediately()
            runCatching {
                withContext(Dispatchers.IO) {
                    client.createPageDocument(pid, resolvedTitle, "# $resolvedTitle\n\n")
                }
            }.onSuccess { created ->
                activeDocId = created.docId
                activeDocumentSelection = TextRange.Zero
                editableBody = created.bodyMarkdown
                editorMode = EditorViewMode.Document
                reloadCurrentPageInPlace(pid)
                refreshPageListOnly()
                recordVisitInBackground(pid, "document", activeCanvasId, created.docId)
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun renameDocument(docId: String, newTitle: String) {
        val pid = activePage?.meta?.pageId ?: return
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        scope.launch {
            flushPendingBodyImmediately()
            runCatching {
                withContext(Dispatchers.IO) {
                    client.renamePageDocument(pid, docId, clean)
                }
            }.onSuccess {
                reloadCurrentPageInPlace(pid)
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.updateFailedPrefix}${err.message}")
            }
        }
    }

    fun deleteDocument(docId: String) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        val remaining = page.documents.filter { !it.deleted && it.docId != docId }
        if (remaining.isEmpty()) {
            showToast(strings.cannotDeleteLastDoc)
            return
        }
        scope.launch {
            if (activeDocId == docId) {
                bodySaveJob?.cancel()
                pendingBodyDirty = false
                pendingBodyPageId = null
                pendingBodyDocId = null
            } else {
                flushPendingBodyImmediately()
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    client.deletePageDocument(pid, docId)
                }
            }.onSuccess {
                if (activeDocId == docId) {
                    val next = remaining.first()
                    activeDocId = next.docId
                    activeDocumentSelection = TextRange.Zero
                    editableBody = next.bodyMarkdown
                }
                reloadCurrentPageInPlace(pid)
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.deleteFailedPrefix}${err.message}")
            }
        }
    }

    fun createNewPage(
        title: String,
        mode: String,
        isPrivate: Boolean,
        customTags: List<String> = emptyList(),
        switchToNotesTab: Boolean = true,
    ) {
        scope.launch {
            flushPendingBodyImmediately()
            val cleanedTags = customTags.map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
            val finalTags = if (cleanedTags.isNotEmpty()) {
                cleanedTags
            } else {
                listOf(if (mode == "journal") strings.filterJournal else strings.filterStudy)
            }
            val fallbackTitle = if (mode == "journal") strings.journalCanvas else strings.studyNote
            val resolvedTitle = title.ifBlank { fallbackTitle }
            val created = withContext(Dispatchers.IO) {
                client.createPage(
                    title = resolvedTitle,
                    mode = mode,
                    isPrivate = isPrivate,
                    tags = finalTags,
                    initialMarkdown = "# $resolvedTitle\n\n",
                )
            }
            refreshAll()
            val targetMode = if (mode == "journal") EditorViewMode.Canvas else EditorViewMode.Document
            openPage(
                pageId = created.pageId,
                initialMode = targetMode,
                switchToNotesTab = switchToNotesTab,
            )
            scheduleAutoSync(isCapture = false)
        }
    }

    fun updatePageTags(newTags: List<String>) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        val source = client
        val cleaned = newTags.map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { source.updatePageMeta(pid, tags = cleaned) }
            }
            if (source !== client) return@launch
            saved.onSuccess {
                activePage?.takeIf { it.meta.pageId == pid }?.let { cur ->
                    activePage = cur.copy(meta = cur.meta.copy(tags = cleaned))
                }
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.updateFailedPrefix}${err.message}")
            }
        }
    }

    fun deletePage(pageId: String) {
        scope.launch {
            if (activePage?.meta?.pageId == pageId) {
                bodySaveJob?.cancel()
                pendingBodyDirty = false
                pendingBodyPageId = null
                pendingBodyDocId = null
                pendingBodyText = null
                if (pendingTitlePageId == pageId) {
                    titleSaveJob?.cancel()
                    pendingTitlePageId = null
                    pendingTitleValue = null
                }
                closeCrystalBubble()
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    client.deletePage(pageId)
                    client.flushDeltas()
                }
            }.onSuccess {
                refreshAll()
                val remaining = withContext(Dispatchers.IO) {
                    runCatching { client.listPages() }.getOrDefault(emptyList())
                }
                pages.clear()
                pages.addAll(remaining)
                if (activePage?.meta?.pageId == pageId) {
                    val nextId = remaining.firstOrNull()?.meta?.pageId
                    if (nextId != null) {
                        openPage(nextId)
                    } else {
                        activePage = null
                        activeDocumentSelection = TextRange.Zero
                        pageMaterials.clear()
                        selectedImageId = null
                        editableBody = ""
                        canvasStrokes.clear()
                    }
                }
                refreshCardsOnly()
                showToast(strings.noteDeletedToast)
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.deleteFailedPrefix}${err.message}")
            }
        }
    }

    fun notifyInlineStrokePersisted() {
        val pid = activePage?.meta?.pageId ?: return
        val source = client
        scope.launch {
            val refreshed = withContext(Dispatchers.IO) {
                runCatching { source.getPageSnapshot(pid) }.getOrNull()
            }
            if (source === client && refreshed != null && activePage?.meta?.pageId == pid) {
                activePage = refreshed
            }
            if (source === client) refreshPageListOnly()
        }
    }

    fun updatePageTitle(newTitle: String) {
        val cur = activePage ?: return
        val pid = cur.meta.pageId
        val source = client
        activePage = cur.copy(meta = cur.meta.copy(title = newTitle))
        pendingTitlePageId = pid
        pendingTitleValue = newTitle
        titleSaveJob?.cancel()
        titleSaveJob = scope.launch {
            delay(350L)
            val persisted = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                runCatching { source.updatePageMeta(pid, title = newTitle) }
            }
            if (pendingTitlePageId == pid && pendingTitleValue == newTitle) {
                pendingTitlePageId = null
                pendingTitleValue = null
            }
            if (source !== client) return@launch
            persisted.onSuccess {
                refreshPageListOnly()
                refreshMaterials()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.updateFailedPrefix}${err.message}")
            }
        }
    }

    fun togglePagePrivate() {
        val page = activePage ?: return
        val pid = page.meta.pageId
        val source = client
        val next = !page.meta.isPrivate
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { source.updatePageMeta(pid, isPrivate = next) }
            }
            if (source !== client) return@launch
            saved.onSuccess {
                activePage?.takeIf { it.meta.pageId == pid }?.let { cur ->
                    activePage = cur.copy(meta = cur.meta.copy(isPrivate = next))
                }
                refreshPageListOnly()
                refreshMaterials()
                showToast(if (next) strings.privateSetToast else strings.privateUnsetToast)
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.updateFailedPrefix}${err.message}")
            }
        }
    }

    fun onBodyMarkdownEdited(newMarkdown: String) {
        editableBody = newMarkdown
        val pid = activePage?.meta?.pageId ?: return
        val did = activeDocId
        val source = client
        pendingBodyDirty = true
        pendingBodyPageId = pid
        pendingBodyDocId = did
        pendingBodyText = newMarkdown
        // Optimistically update activePage.documents so switching tabs or snapshots stays consistent
        activePage?.let { cur ->
            activePage = cur.copy(
                bodyMarkdown = if (did == "main") newMarkdown else cur.bodyMarkdown,
                documents = cur.documents.map { d ->
                    if (d.docId == did) d.copy(bodyMarkdown = newMarkdown) else d
                },
            )
        }
        bodySaveJob?.cancel()
        bodySaveJob = scope.launch {
            delay(800L)
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                runCatching { source.updatePageDocumentBody(pid, did, newMarkdown) }
            }
            if (pendingBodyPageId == pid && pendingBodyDocId == did && pendingBodyText == newMarkdown) {
                pendingBodyDirty = false
                pendingBodyPageId = null
                pendingBodyDocId = null
                pendingBodyText = null
            }
            if (source !== client) return@launch
            refreshPageListOnly()
            scheduleAutoSync(isCapture = false)
        }
    }

    fun insertInlineCanvasBlock() {
        val inlineId = "inline-${System.currentTimeMillis() % 100000}"
        val block = "\n\n```salt-canvas\n{\"canvas_id\":\"$inlineId\",\"height\":240}\n```\n\n"
        onBodyMarkdownEdited(editableBody + block)
    }

    fun refreshMaterials() {
        scope.launch { loadMaterials() }
    }

    private suspend fun loadMaterials() {
        val source = client
        val requestId = ++materialsRefreshId
        val items = withContext(Dispatchers.IO) {
            runCatching { source.listAllMaterials() }.getOrNull()
        } ?: return
        if (source === client && requestId == materialsRefreshId) {
            allMaterials.clear()
            allMaterials.addAll(items)
            updatePageMaterials()
            pdfWorkflowState.refreshPendingRuns()
            activePage?.let { page ->
                val materials = pageMaterials.map { it.material }
                if (page.materials != materials) activePage = page.copy(materials = materials)
            }
        }
    }

    private fun updatePageMaterials() {
        val pageId = activePage?.meta?.pageId
        val items = allMaterials.filter { it.material.pageId == pageId }
            .sortedWith(compareBy({ it.material.sortOrder }, { it.material.materialId }))
        pageMaterials.clear()
        pageMaterials.addAll(items)
    }

    fun addMaterialToActivePage(storageMode: String = defaultMaterialStorageMode) {
        val pageId = activePage?.meta?.pageId ?: return
        val source = client
        val labels = strings.v05BetaStrings
        val importToVault = storageMode == VAULT_MATERIAL_STORAGE
        pickMaterialFile(strings, onPicked = { picked ->
            if (source === client) {
                mutateMaterial(
                    successMessage = if (importToVault) labels.materialImportedToast else labels.materialAddedToast,
                    failureMessage = strings.saveFailedPrefix,
                ) {
                    if (importToVault) {
                        withStagedMaterial(picked.localUriOrPath, picked.fileExt, picked.sizeBytes) { path ->
                            importPageMaterialFile(pageId, path, fileName = picked.displayName, mimeType = picked.mimeType)
                        }
                    } else {
                        addPageMaterialLocalLink(
                            pageId = pageId,
                            title = picked.displayName.substringBeforeLast('.').ifBlank { picked.displayName },
                            fileName = picked.displayName,
                            fileExt = picked.fileExt,
                            mimeType = picked.mimeType,
                            fileSizeBytes = picked.sizeBytes,
                            localUriOrPath = picked.localUriOrPath,
                        )
                    }
                }
            }
        }, onError = ::showToast)
    }

    fun convertMaterialToVaultAsset(item: MaterialItemViewDto) {
        if (item.material.storageMode != LOCAL_MATERIAL_STORAGE) return
        val path = item.localUriOrPath ?: run {
            showToast(materialMissingMessage(item, strings))
            return
        }
        val material = item.material
        mutateMaterial(strings.v05BetaStrings.materialConvertedToast, strings.updateFailedPrefix) {
            // A relinked file can differ in size from the original. The import checks the current file.
            withStagedMaterial(path, material.fileExt) { localPath ->
                convertMaterialToVaultAsset(material.pageId, material.materialId, localPath)
            }
        }
    }

    fun rebindMaterialLocalLink(item: MaterialItemViewDto, onRebound: () -> Unit = {}) {
        if (item.material.storageMode != LOCAL_MATERIAL_STORAGE) return
        val source = client
        pickMaterialFile(strings, onPicked = { picked ->
            if (source === client) {
                mutateMaterial(strings.v05BetaStrings.materialRelinkedToast, strings.updateFailedPrefix, sync = false, onSuccess = onRebound) {
                    rebindLocalMaterialLink(item.material.materialId, picked.localUriOrPath)
                }
            }
        }, onError = ::showToast)
    }

    fun updateMaterialMetadata(item: MaterialItemViewDto, title: String, note: String) {
        val material = item.material
        mutateMaterial(strings.v05BetaStrings.materialUpdatedToast, strings.updateFailedPrefix) {
            updatePageMaterial(material.pageId, material.materialId, title, note)
        }
    }

    fun deleteMaterial(item: MaterialItemViewDto) {
        val material = item.material
        mutateMaterial(strings.v05BetaStrings.materialDeletedToast, strings.deleteFailedPrefix) {
            deletePageMaterial(material.pageId, material.materialId)
        }
    }

    private fun withStagedMaterial(
        localUriOrPath: String,
        fileExt: String,
        sizeBytes: Long = 0L,
        action: (String) -> Unit,
    ) {
        if (sizeBytes > MAX_VAULT_MATERIAL_BYTES) throw MaterialFileTooLargeException()
        val (path, temporary) = stageMaterialSourceFile(localUriOrPath, fileExt)
            ?: throw MaterialSourceUnavailableException()
        try {
            action(path)
        } finally {
            if (temporary) deleteStagedMaterialFile(path)
        }
    }

    private class MaterialSourceUnavailableException : Exception()

    private fun mutateMaterial(
        successMessage: String,
        failureMessage: String,
        sync: Boolean = true,
        onSuccess: () -> Unit = {},
        action: SaltNoteClient.() -> Unit,
    ) {
        val source = client
        scope.launch {
            try {
                withContext(Dispatchers.IO) { source.action() }
                if (source !== client) return@launch
                if (sync) {
                    refreshPageListOnly()
                    scheduleAutoSync(isCapture = false)
                }
                loadMaterials()
                if (source === client && !switchingVault) {
                    onSuccess()
                    showToast(successMessage)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (source !== client) return@launch
                val message = error.message.orEmpty()
                val labels = strings.v05BetaStrings
                showToast(when {
                    error is MaterialFileTooLargeException || message.contains("100 MiB limit") -> labels.materialFileTooLargeError
                    error is MaterialSourceUnavailableException -> labels.materialFileMissingHint
                    else -> failureMessage + message
                })
            }
        }
    }

    fun openMaterial(item: MaterialItemViewDto) {
        val source = client
        val labels = strings
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                var message: String? = null
                openMaterialExternally(source.vaultPath, item, labels) { message = it }
                message
            }
            if (source === client && error != null) showToast(error)
        }
    }

    fun openMaterialById(materialId: String) {
        val item = allMaterials.firstOrNull { it.material.materialId == materialId }
        if (item != null) {
            openMaterial(item)
        } else {
            val source = client
            scope.launch {
                val refreshed = withContext(Dispatchers.IO) {
                    runCatching { source.listAllMaterials() }.getOrNull()
                        ?.firstOrNull { it.material.materialId == materialId }
                }
                if (source !== client) return@launch
                if (refreshed != null) openMaterial(refreshed)
                else showToast(strings.v05BetaStrings.materialFileMissingHint)
            }
        }
    }

    fun openPdfWorkflowForMaterial(item: MaterialItemViewDto, resumeLatest: Boolean = false) {
        if (!switchingVault) pdfWorkflowState.open(item, resumeLatest)
    }

    fun openMaterialLink(rawTarget: String) {
        val target = parseMaterialLink(rawTarget) ?: return
        val refId = target.refId
        if (refId == null) openMaterialById(target.materialId)
        else openMaterialSourceRef(target.materialId, refId)
    }

    fun openMaterialSourceRef(materialId: String, refId: String) {
        if (switchingVault) return
        sourceOpenRequest++
        pdfWorkflowState.sourcePreview.openReference(client, materialId, refId)
    }

    fun closeMaterialSource() {
        sourceOpenRequest++
        pdfWorkflowState.sourcePreview.close()
    }

    fun openCardMaterialSource(card: ReviewCardViewDto) {
        if (switchingVault) return
        val materialId = card.materialId ?: return
        val refId = card.materialSourceRefId ?: return
        sourceOpenRequest++
        recordCardVisit(card.cardId, card.pageId)
        pdfWorkflowState.sourcePreview.openReference(client, materialId, refId, fallbackPage = card.materialPageIndex)
    }

    suspend fun findCardMaterialSource(card: FsrsCardStateDto): CardMaterialSourceSummary? {
        if (switchingVault) return null
        val source = client
        val found = withContext(Dispatchers.IO) {
            runCatching { source.getCardMaterialSources(card.pageId, card.cardId).firstOrNull() }.getOrNull()
        }
        return found.takeIf { source === client && !switchingVault }
    }

    fun openCardMaterialSource(card: FsrsCardStateDto) {
        if (switchingVault) return
        val request = ++sourceOpenRequest
        val source = client
        scope.launch {
            val found = findCardMaterialSource(card)
            if (request != sourceOpenRequest || source !== client) return@launch
            if (found == null) {
                showToast(strings.v07BetaStrings.sourceNotFound)
            } else {
                recordCardVisit(card.cardId, card.pageId)
                pdfWorkflowState.sourcePreview.openReference(source, found.materialId, found.refId, fallback = found)
            }
        }
    }

    fun rebindPdfPreviewMaterial(item: MaterialItemViewDto) {
        val request = sourceOpenRequest
        rebindMaterialLocalLink(item) {
            if (request == sourceOpenRequest) pdfWorkflowState.sourcePreview.refreshReference()
        }
    }

    fun cleanupPdfWorkflowCache() {
        if (isCleaningPdfCache || switchingVault) return
        val source = client
        isCleaningPdfCache = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { source.cleanupWorkflowCache(maxCacheBytes = 0uL) } }
            if (switchingVault || source !== client) return@launch
            isCleaningPdfCache = false
            showToast(if (result.isSuccess) strings.v07BetaStrings.cacheCleared else strings.v07BetaStrings.operationFailed)
        }
    }

    private fun refreshAfterWorkflowCommit(source: SaltNoteClient, result: WorkflowCommitResult) {
        if (switchingVault || source !== client) return
        if (result.indexRefreshPending) showToast(strings.v07BetaStrings.indexPending)
        scheduleAutoSync(isCapture = false)
        scope.launch {
            val pageId = activePage?.meta?.pageId
            val (updatedPages, snapshot, cards) = withContext(Dispatchers.IO) {
                Triple(
                    runCatching { source.listPages() }.getOrNull(),
                    pageId?.let { runCatching { source.getPageSnapshot(it) }.getOrNull() },
                    Pair(
                        runCatching { source.listDueCards() }.getOrNull(),
                        runCatching { source.listAllCards() }.getOrNull(),
                    ),
                )
            }
            if (switchingVault || source !== client) return@launch
            updatedPages?.let {
                pages.clear()
                pages.addAll(it)
            }
            if (snapshot != null && activePage?.meta?.pageId == pageId) activePage = snapshot
            cards.first?.let {
                dueCards.clear()
                dueCards.addAll(it)
            }
            cards.second?.let {
                allCards.clear()
                allCards.addAll(it)
            }
            refreshLearningInsights()
        }
    }

    fun revealMaterial(item: MaterialItemViewDto) {
        val source = client
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                var message: String? = null
                revealMaterialInFolder(source.vaultPath, item) { message = it }
                message
            }
            if (source === client && error != null) {
                showToast(error.ifBlank { strings.v05BetaStrings.materialOpenFailedPrefix })
            }
        }
    }

    fun insertMaterialLinkIntoActiveDoc(item: MaterialItemViewDto) {
        if (activePage == null) return
        val current = TextFieldValue(editableBody, activeDocumentSelection)
        val next = applyQuickFormat(current, QuickFormatAction.InsertSnippet(materialMarkdownLink(item.material)))
        activeDocumentSelection = next.selection
        onBodyMarkdownEdited(next.text)
        selectEditorMode(EditorViewMode.Document)
        showToast(strings.v05BetaStrings.materialLinkInsertedToast)
    }

    fun updateSearchQuery(query: String) {
        searchQuery = query
        val requestId = ++searchRequestId
        searchJob?.cancel()
        searchJob = null
        if (query.isBlank()) {
            searchHits.clear()
            return
        }
        val source = client
        searchJob = scope.launch {
            // Ensure latest typed edits are indexed before searching
            flushPendingBodyImmediately()
            val hits = withContext(Dispatchers.IO) {
                runCatching { source.searchNotes(query, 30) }.getOrDefault(emptyList())
            }
            if (source === client && requestId == searchRequestId && searchQuery == query) {
                searchHits.clear()
                searchHits.addAll(hits)
            }
        }
    }

    // ------------------------------------------------------------------------
    // Canvas WYSIWYG Ink, Eraser, Image Insert & Salt Halo Lasso
    // ------------------------------------------------------------------------

    fun updatePanZoom(dx: Float, dy: Float, zoomFactor: Float, pivotX: Float, pivotY: Float) {
        val newZoom = (zoom * zoomFactor).coerceIn(0.25f, 4.0f)
        val actualFactor = newZoom / zoom
        panX = pivotX - (pivotX - panX) * actualFactor + dx
        panY = pivotY - (pivotY - panY) * actualFactor + dy
        zoom = newZoom
    }

    fun resetViewport() {
        panX = 0f
        panY = 0f
        zoom = 1f
        reloadCanvasStrokes()
    }

    fun reloadCanvasStrokes(canvasId: String = activeCanvasId) {
        val pid = activePage?.meta?.pageId ?: return
        val source = client
        val requestId = ++strokeLoadRequestId
        scope.launch {
            val strokes = withContext(Dispatchers.IO) {
                runCatching {
                    source.getCanvasStrokes(
                        pageId = pid,
                        canvasId = canvasId,
                        minX = -50_000f,
                        minY = -50_000f,
                        maxX = 50_000f,
                        maxY = 50_000f,
                    )
                }.getOrDefault(emptyList())
            }
            if (source === client &&
                requestId == strokeLoadRequestId &&
                activePage?.meta?.pageId == pid &&
                canvasId == activeCanvasId
            ) {
                canvasStrokes.clear()
                canvasStrokes.addAll(strokes)
            }
        }
    }

    fun onCanvasStrokeCompleted(canvasId: String, points: List<StrokeSample>, forcedBrush: String? = null) {
        val pid = activePage?.meta?.pageId ?: return
        if (points.isEmpty()) return

        val effectiveTool = forcedBrush ?: selectedTool
        val haloPresetId = when (effectiveTool) {
            "halo_amber" -> "builtin.amber_expand"
            "halo_glacier" -> "builtin.glacier_card"
            "halo_mineral" -> "builtin.mineral_ocr"
            "halo_emerald" -> "builtin.emerald_tutor"
            else -> null
        }
        if (haloPresetId != null) {
            triggerCanvasHalo(pid, canvasId, haloPresetId, points)
            return
        }

        val effectiveColor = when (effectiveTool) {
            "highlighter" -> if (inkColor == Color(0xFF191C1E)) Color(0xFFF5C242) else inkColor
            else -> inkColor
        }
        val argb = (
            ((effectiveColor.alpha * 255).toInt() and 0xFF).toLong() shl 24 or
                (((effectiveColor.red * 255).toInt() and 0xFF).toLong() shl 16) or
                (((effectiveColor.green * 255).toInt() and 0xFF).toLong() shl 8) or
                ((effectiveColor.blue * 255).toInt() and 0xFF).toLong()
            )
        val width = strokeWidth

        // Synchronously insert optimistic dry-ink stroke on Main thread BEFORE wet ink clears -> zero blink!
        val tempId = "pending-main-${++optimisticStrokeSeq}"
        if (canvasId == activeCanvasId) {
            val optimistic = StrokeGeometry.buildOptimisticRenderStroke(
                tempId = tempId,
                brush = effectiveTool,
                colorArgb = argb,
                baseWidth = width,
                points = points,
            )
            canvasStrokes.add(optimistic)
        }

        val source = client
        scope.launch {
            val ingested = withContext(Dispatchers.IO) {
                runCatching {
                    source.ingestRawStroke(pid, canvasId, effectiveTool, argb, width, points)
                }.getOrNull()
            }
            if (source !== client) return@launch
            val sameCanvas = activePage?.meta?.pageId == pid && canvasId == activeCanvasId
            if (ingested != null) {
                if (sameCanvas) {
                    val idx = canvasStrokes.indexOfFirst { it.strokeId == tempId }
                    if (idx >= 0) {
                        canvasStrokes[idx] = ingested.renderStroke
                    } else {
                        canvasStrokes.add(ingested.renderStroke)
                    }
                }
                val refreshed = withContext(Dispatchers.IO) {
                    runCatching { source.getPageSnapshot(pid) }.getOrNull()
                }
                if (source === client && refreshed != null && activePage?.meta?.pageId == pid) {
                    activePage = refreshed
                }
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            } else if (sameCanvas) {
                canvasStrokes.removeAll { it.strokeId == tempId }
            }
        }
    }

    fun onEraserMove(canvasId: String, worldX: Float, worldY: Float, radiusOverride: Float? = null) {
        val pid = activePage?.meta?.pageId ?: return
        val source = client
        val radius = radiusOverride ?: (16f / zoom.coerceAtLeast(0.5f))
        scope.launch {
            val erased = withContext(Dispatchers.IO) {
                runCatching {
                    source.eraseStrokesAt(pid, canvasId, worldX, worldY, radius)
                }.getOrDefault(emptyList())
            }
            if (source !== client) return@launch
            if (erased.isNotEmpty()) {
                if (activePage?.meta?.pageId == pid && canvasId == activeCanvasId) {
                    canvasStrokes.removeAll { it.strokeId in erased }
                }
                val refreshed = withContext(Dispatchers.IO) {
                    runCatching { source.getPageSnapshot(pid) }.getOrNull()
                }
                if (source === client && refreshed != null && activePage?.meta?.pageId == pid) {
                    activePage = refreshed
                }
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            }
        }
    }

    fun selectTool(tool: String) {
        selectedTool = tool
        if (tool != "select") {
            selectedImageId = null
        }
    }

    fun insertImageToActiveCanvas(rawBytes: ByteArray) {
        val pid = activePage?.meta?.pageId ?: return
        val targetMaxWidth = 340f
        val baseX = (96f - panX) / zoom
        val baseY = (96f - panY) / zoom
        val existing = activePage?.canvases
            ?.firstOrNull { it.canvasId == activeCanvasId }
            ?.images
            ?.filter { !it.deleted }
            .orEmpty()
        var worldX = baseX
        var worldY = baseY
        var attempts = 0
        while (attempts < 32) {
            val collisions = existing.filter { img ->
                val pad = 20f
                worldX < img.x + img.width + pad &&
                    worldX + targetMaxWidth + pad > img.x &&
                    worldY < img.y + img.height + pad &&
                    worldY + targetMaxWidth + pad > img.y
            }
            if (collisions.isEmpty()) break
            worldY = collisions.maxOf { it.y + it.height } + 24f
            attempts++
        }
        val source = client
        val targetCanvasId = activeCanvasId
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    source.insertCanvasImage(pid, targetCanvasId, rawBytes, worldX, worldY, targetMaxWidth)
                }
            }.onSuccess { inserted ->
                if (source !== client) return@launch
                if (activePage?.meta?.pageId == pid) {
                    val refreshed = withContext(Dispatchers.IO) { runCatching { source.getPageSnapshot(pid) }.getOrNull() }
                    if (source === client && refreshed != null && activePage?.meta?.pageId == pid) {
                        activePage = refreshed
                        if (activeCanvasId == targetCanvasId) {
                            selectedImageId = inserted.imageId
                            selectedTool = "select"
                        }
                    }
                }
                showToast(strings.imageInsertedToast)
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                if (source === client) showToast("${strings.imageInsertFailedPrefix}${err.message}")
            }
        }
    }

    fun updateCanvasImageTransform(
        imageId: String,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        deleted: Boolean = false,
    ) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        activePage = page.copy(
            canvases = page.canvases.map { canvas ->
                if (canvas.canvasId == activeCanvasId) {
                    canvas.copy(
                        images = canvas.images.map { img ->
                            if (img.imageId == imageId) {
                                img.copy(x = x, y = y, width = width, height = height, deleted = deleted)
                            } else {
                                img
                            }
                        },
                    )
                } else {
                    canvas
                }
            },
        )
        if (deleted && selectedImageId == imageId) {
            selectedImageId = null
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.updateCanvasImageTransform(
                        pageId = pid,
                        canvasId = activeCanvasId,
                        imageId = imageId,
                        x = x,
                        y = y,
                        width = width,
                        height = height,
                        deleted = deleted,
                    )
                }
            }.onSuccess { updated ->
                val cur = activePage
                if (cur != null && cur.meta.pageId == pid) {
                    activePage = cur.copy(
                        canvases = cur.canvases.map { canvas ->
                            if (canvas.canvasId == activeCanvasId) {
                                canvas.copy(
                                    images = canvas.images.map { if (it.imageId == updated.imageId) updated else it },
                                )
                            } else {
                                canvas
                            }
                        },
                    )
                }
                refreshPageListOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.updateFailedPrefix}${err.message}")
                reloadCurrentPageInPlace(pid)
            }
        }
    }

    fun moveHaloPin(haloId: String, pinX: Float, pinY: Float) {
        val page = activePage ?: return
        val pid = page.meta.pageId
        activePage = page.copy(
            halos = page.halos.map { h ->
                if (h.haloId == haloId) h.copy(pinX = pinX, pinY = pinY) else h
            },
        )
        activeCrystal?.let { cur ->
            if (cur.persistedHalo?.haloId == haloId) {
                activeCrystal = cur.copy(persistedHalo = cur.persistedHalo.copy(pinX = pinX, pinY = pinY))
            }
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.updateHaloPin(pid, haloId, pinX, pinY)
                }
            }.onFailure {
                reloadCurrentPageInPlace(pid)
            }
        }
    }

    // ------------------------------------------------------------------------
    // Salt Halo Streaming, Cancel, Fuse & FSRS Card Import
    // ------------------------------------------------------------------------

    private fun triggerCanvasHalo(
        pageId: String,
        canvasId: String,
        presetId: String,
        lassoPoints: List<StrokeSample>,
    ) {
        startHaloStream(pageId, newCrystalBubble(presetId), flushBody = true) { source, language, listener ->
            source.triggerCanvasHalo(pageId, canvasId, presetId, lassoPoints, null, language, listener)
        }
    }

    fun triggerTextHalo(presetId: String, selectedText: String, anchorOffset: Int = editableBody.length) {
        val pageId = activePage?.meta?.pageId ?: return
        val docId = activeDocId
        startHaloStream(pageId, newCrystalBubble(presetId), flushBody = true) { source, language, listener ->
            source.triggerTextHaloInDoc(pageId, docId, presetId, anchorOffset, selectedText, null, language, listener)
        }
    }

    private fun newCrystalBubble(presetId: String): ActiveCrystalBubble {
        val preset = haloPresets.firstOrNull { it.presetId == presetId }
        return ActiveCrystalBubble(
            presetId = presetId,
            presetName = preset?.name ?: presetId,
            accentHex = preset?.colorHex ?: "#F5C242",
        )
    }

    private fun startHaloStream(
        pageId: String,
        bubble: ActiveCrystalBubble,
        previous: ActiveCrystalBubble? = null,
        flushBody: Boolean = false,
        request: (SaltNoteClient, String, HaloStreamListener) -> CancelHandle,
    ) {
        cancelActiveCrystalStream()
        val requestId = haloRequestId
        val source = client
        val language = effectiveAiLanguageCode
        activeCrystal = bubble.copy(isStreaming = true, errorCode = null, errorMessage = null)
        val listener = buildHaloStreamListener(pageId, bubble.presetId, requestId, source, previous)
        scope.launch {
            if (flushBody) flushPendingBodyImmediately()
            if (requestId != haloRequestId) return@launch
            runCatching {
                withContext(Dispatchers.IO) { request(source, language, listener) }
            }.onSuccess { handle ->
                if (requestId == haloRequestId && activeCrystal?.isStreaming == true) {
                    activeCancelHandle = handle
                } else {
                    handle.cancel()
                }
            }.onFailure { error ->
                val code = if (isPrivacyBlocked(error)) "PRIVACY_BLOCKED" else "ROUTER_ERROR"
                listener.onError(code, error.message ?: strings.requestFailed)
            }
        }
    }

    private fun buildHaloStreamListener(
        pageId: String,
        presetId: String,
        requestId: Long,
        source: SaltNoteClient,
        previous: ActiveCrystalBubble?,
    ): HaloStreamListener = object : HaloStreamListener {
        override fun onDelta(chunk: String) {
            scope.launch {
                val current = activeCrystal ?: return@launch
                if (requestId != haloRequestId || !current.isStreaming) return@launch
                activeCrystal = current.copy(markdown = current.markdown + chunk)
            }
        }

        override fun onComplete(fullMarkdown: String, halo: HaloAnnotationDto?) {
            scope.launch {
                if (requestId != haloRequestId) return@launch
                val drafts = if (presetId == "builtin.glacier_card" && previous == null) {
                    withContext(Dispatchers.IO) {
                        runCatching { source.parseFlashcardDrafts(fullMarkdown) }.getOrDefault(emptyList())
                    }
                } else {
                    previous?.cardDrafts.orEmpty()
                }
                if (requestId != haloRequestId) return@launch
                val current = activeCrystal ?: return@launch
                activeCrystal = current.copy(
                    isStreaming = false,
                    markdown = fullMarkdown,
                    persistedHalo = halo ?: previous?.persistedHalo,
                    thread = halo?.thread.orEmpty(),
                    citations = halo?.citations.orEmpty(),
                    cardDrafts = drafts,
                    fused = halo?.fused ?: current.fused,
                )
                activeCancelHandle = null
                if (halo != null) {
                    reloadCurrentPageInPlace(pageId)
                    if (source === client) scheduleAutoSync(isCapture = false)
                }
            }
        }

        override fun onError(code: String, message: String) {
            scope.launch {
                if (requestId != haloRequestId) return@launch
                val displayMessage = if (code == "PRIVACY_BLOCKED") strings.privateBlockError else message
                activeCancelHandle = null
                if (previous != null) {
                    activeCrystal = previous.copy(isCollapsed = activeCrystal?.isCollapsed ?: previous.isCollapsed)
                    showToast(displayMessage)
                } else {
                    activeCrystal = activeCrystal?.copy(
                        isStreaming = false,
                        errorCode = code,
                        errorMessage = displayMessage,
                    )
                }
            }
        }
    }

    fun openPersistedHaloBubble(halo: HaloAnnotationDto) {
        cancelActiveCrystalStream()
        val requestId = haloRequestId
        val source = client
        activeCrystal = newCrystalBubble(halo.presetId).copy(
            isCollapsed = halo.collapsed,
            markdown = halo.responseMarkdown,
            persistedHalo = halo,
            thread = halo.thread,
            citations = halo.citations,
            fused = halo.fused,
        )
        if (halo.presetId == "builtin.glacier_card") {
            scope.launch {
                val initialOutput = halo.thread.firstOrNull { it.role == "assistant" }?.content ?: halo.responseMarkdown
                val drafts = withContext(Dispatchers.IO) {
                    runCatching { source.parseFlashcardDrafts(initialOutput) }.getOrDefault(emptyList())
                }
                if (haloRequestId == requestId) activeCrystal = activeCrystal?.copy(cardDrafts = drafts)
            }
        }
    }

    fun sendHaloFollowUp(userMessage: String, quickAction: String? = null) {
        val current = activeCrystal ?: return
        val halo = current.persistedHalo ?: return
        if (current.isStreaming || current.isExtractingMisconception || current.isImportingCards) return
        val displayMessage = when (quickAction) {
            "next_hint" -> strings.haloQuickNextHint
            "reveal_solution" -> strings.haloQuickRevealSolution
            "example" -> strings.haloQuickExample
            "simplify" -> strings.haloQuickSimplify
            "quiz" -> strings.haloQuickQuiz
            else -> userMessage.trim()
        }
        if (displayMessage.isBlank()) return
        val history = current.thread.ifEmpty {
            listOf(HaloTurnDto(halo.haloId, "assistant", current.markdown, createdAtUtc = halo.createdAtUtc))
        }
        val optimistic = HaloTurnDto(
            turnId = "pending-${haloRequestId + 1}",
            role = "user",
            content = displayMessage,
            createdAtUtc = System.currentTimeMillis(),
        )
        startHaloStream(
            halo.pageId,
            current.copy(markdown = "", thread = history + optimistic),
            previous = current,
        ) { source, language, listener ->
            source.replyHaloThread(halo.pageId, halo.haloId, displayMessage, quickAction, null, language, listener)
        }
    }

    fun crystallizeMisconceptionCards() {
        val current = activeCrystal ?: return
        val halo = current.persistedHalo ?: return
        if (current.isStreaming || current.isExtractingMisconception || current.isImportingCards) return
        val requestId = haloRequestId
        val source = client
        val language = effectiveAiLanguageCode
        activeCrystal = current.copy(isExtractingMisconception = true)
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    source.crystallizeHaloMisconceptionCards(
                        halo.pageId, halo.haloId, providerId = null, outputLanguageHint = language,
                    )
                }
            }
            if (requestId != haloRequestId) return@launch
            activeCrystal = activeCrystal?.copy(isExtractingMisconception = false)
            result.onSuccess { drafts ->
                activeCrystal = activeCrystal?.copy(cardDrafts = drafts, cardsImported = false)
            }.onFailure { showToast(learningErrorMessage(it)) }
        }
    }

    fun toggleCrystalCollapsed() {
        val cur = activeCrystal ?: return
        val next = !cur.isCollapsed
        activeCrystal = cur.copy(isCollapsed = next)
        val halo = cur.persistedHalo ?: return
        scope.launch(Dispatchers.IO) {
            runCatching { client.toggleHaloCollapsed(halo.pageId, halo.haloId, next) }
        }
    }

    fun closeCrystalBubble() {
        cancelActiveCrystalStream()
        activeCrystal = null
    }

    fun deleteActiveCrystalHalo() {
        val cur = activeCrystal ?: return
        val halo = cur.persistedHalo ?: return
        cancelActiveCrystalStream()
        activeCrystal = null
        activePage?.let { page ->
            if (page.meta.pageId == halo.pageId) {
                activePage = page.copy(
                    halos = page.halos.filterNot { it.haloId == halo.haloId },
                )
            }
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.deleteHalo(halo.pageId, halo.haloId)
                }
            }.onSuccess {
                refreshPageListOnly()
                showToast(strings.haloDeletedToast)
            }.onFailure { err ->
                showToast("${strings.deleteFailedPrefix}${err.message}")
                reloadCurrentPageInPlace(halo.pageId)
            }
        }
    }

    private fun cancelActiveCrystalStream() {
        haloRequestId++
        activeCancelHandle?.cancel()
        activeCancelHandle = null
    }

    fun fuseActiveCrystalIntoBody() {
        val cur = activeCrystal ?: return
        val halo = cur.persistedHalo ?: return
        val targetDocId = halo.docId ?: activeDocId
        scope.launch {
            flushPendingBodyImmediately()
            val updatedBody = withContext(Dispatchers.IO) {
                runCatching { client.fuseHaloIntoDocument(halo.pageId, halo.haloId, targetDocId) }.getOrNull()
            }
            if (updatedBody != null) {
                if (activePage?.meta?.pageId == halo.pageId && activeDocId == targetDocId) {
                    editableBody = updatedBody
                }
                activeCrystal = cur.copy(fused = true, isCollapsed = true)
                reloadCurrentPageInPlace(halo.pageId)
                refreshPageListOnly()
                showToast(strings.fusedToast)
                scheduleAutoSync(isCapture = false)
            }
        }
    }

    fun removeCrystalDraftCard(index: Int) {
        val cur = activeCrystal ?: return
        if (index !in cur.cardDrafts.indices) return
        activeCrystal = cur.copy(
            cardDrafts = cur.cardDrafts.filterIndexed { i, _ -> i != index },
        )
    }

    fun importCrystalDraftCardsToFsrs() {
        val current = activeCrystal ?: return
        val pageId = current.persistedHalo?.pageId ?: activePage?.meta?.pageId ?: return
        if (current.cardDrafts.isEmpty() || current.cardsImported || current.isImportingCards ||
            current.isStreaming || current.isExtractingMisconception
        ) return

        val source = client
        val requestId = haloRequestId
        activeCrystal = current.copy(isImportingCards = true)
        scope.launch {
            var imported = 0
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    for (draft in current.cardDrafts) {
                        if (current.presetId == "builtin.emerald_tutor") {
                            source.createEnrichedFlashcard(
                                pageId, current.persistedHalo?.haloId, draft.front, draft.back,
                                cardKind = "misconception",
                            )
                        } else {
                            source.createFlashcard(pageId, current.persistedHalo?.haloId, draft.front, draft.back)
                        }
                        imported++
                    }
                }
            }
            if (source !== client) return@launch
            if (requestId == haloRequestId) {
                activeCrystal = activeCrystal?.copy(
                    cardsImported = result.isSuccess,
                    isImportingCards = false,
                    cardDrafts = if (result.isSuccess) current.cardDrafts else current.cardDrafts.drop(imported),
                )
            }
            if (imported > 0) {
                refreshCardsOnly()
                scheduleAutoSync(isCapture = false)
            }
            result.onSuccess {
                showToast("${strings.addedCardsToastPrefix}$imported${strings.addedCardsToastSuffix}")
            }.onFailure { showToast("${strings.saveFailedPrefix}${it.message}") }
        }
    }

    // ------------------------------------------------------------------------
    // FSRS Spaced Repetition Actions
    // ------------------------------------------------------------------------

    fun createManualFlashcard(front: String, back: String) {
        val pid = activePage?.meta?.pageId ?: pages.firstOrNull()?.meta?.pageId ?: return
        if (front.isBlank() || back.isBlank()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                client.createFlashcard(pid, null, front.trim(), back.trim())
            }
            refreshCardsOnly()
            showToast(strings.cardAddedToast)
            scheduleAutoSync(isCapture = false)
        }
    }

    fun updateFlashcard(pageId: String, cardId: String, front: String, back: String) {
        if (front.isBlank() || back.isBlank()) return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.updateFlashcard(pageId, cardId, front.trim(), back.trim())
                }
            }.onSuccess {
                refreshCardsOnly()
                if (activePage?.meta?.pageId == pageId) {
                    reloadCurrentPageInPlace(pageId)
                }
                showToast(strings.cardUpdatedToast)
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.updateFailedPrefix}${err.message}")
            }
        }
    }

    fun deleteFlashcard(pageId: String, cardId: String) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.deleteFlashcard(pageId, cardId)
                }
            }.onSuccess {
                currentCardRevealed = false
                refreshCardsOnly()
                if (activePage?.meta?.pageId == pageId) {
                    reloadCurrentPageInPlace(pageId)
                }
                showToast(strings.cardDeletedToast)
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.deleteFailedPrefix}${err.message}")
            }
        }
    }

    fun revealCurrentCard(card: FsrsCardStateDto? = null) {
        currentCardRevealed = true
        card?.let { recordCardVisit(it.cardId, it.pageId) }
    }

    fun submitReviewRating(card: FsrsCardStateDto, rating: Int) {
        val elapsedMs = (System.currentTimeMillis() - cardShownAtMs).coerceIn(500L, 600_000L).toInt()
        val source = client
        recordCardVisit(card.cardId, card.pageId)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { source.submitCardReview(card.pageId, card.cardId, rating, elapsedMs) }
            }
            if (source !== client) return@launch
            result.onSuccess {
                currentCardRevealed = false
                cardShownAtMs = System.currentTimeMillis()
                refreshCardsOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun jumpToCardAnchor(card: FsrsCardStateDto) {
        recordCardVisit(card.cardId, card.pageId)
        selectedTab = NavTab.Notes
        openPage(card.pageId, targetHaloId = card.anchorHaloId)
    }

    // ------------------------------------------------------------------------
    // Settings, WebDAV Sync, LAN P2P & Markdown Backup
    // ------------------------------------------------------------------------

    fun openSettings(showCategoryListOnSinglePane: Boolean = true) {
        if (selectedTab != NavTab.Settings) {
            previousNonSettingsTab = selectedTab
            settingsState.compactShowingDetail = !showCategoryListOnSinglePane
            selectedTab = NavTab.Settings
        }
    }

    fun closeSettings() {
        if (selectedTab == NavTab.Settings) {
            selectedTab = previousNonSettingsTab.takeIf { it != NavTab.Settings } ?: NavTab.Home
        }
    }

    private fun sanitizeRouterConfigForWrite(cfg: RouterConfigDto): RouterConfigDto =
        cfg.copy(
            localWhisperUrl = sanitizeProviderBaseUrlForStorage(cfg.localWhisperUrl),
            defaultEmbeddingProvider = cfg.defaultEmbeddingProvider.trim(),
            embeddingModel = cfg.embeddingModel.trim(),
            providers = cfg.providers.map { it.sanitizedForSettingsWrite() },
        )

    private suspend fun persistMergedRouterConfig(
        source: SaltNoteClient,
        merge: (RouterConfigDto) -> RouterConfigDto,
    ): Result<RouterConfigDto> = routerConfigMutex.withLock {
        val result = runCatching {
            val latest = routerConfig.takeIf { source === client }
                ?: withContext(Dispatchers.IO) { source.getRouterConfig() }
            val clean = sanitizeRouterConfigForWrite(merge(latest))
            withContext(Dispatchers.IO) { source.saveRouterConfig(clean) }
            clean
        }
        result.onSuccess {
            if (source === client) {
                routerConfigWriteVersion++
                routerConfig = it
            }
        }
    }

    fun updateLanguageSettings(newUiLang: String, newAiLang: String) {
        val normalizedUi = newUiLang.trim().ifBlank { "system" }
        val normalizedAi = newAiLang.trim().ifBlank { "follow_ui" }
        uiLanguage = normalizedUi
        aiOutputLanguage = normalizedAi
        val source = client
        val seq = ++languageWriteSeq
        isSavingLanguage = true
        scope.launch {
            val result = persistMergedRouterConfig(source) { base ->
                base.copy(uiLanguage = normalizedUi, aiOutputLanguage = normalizedAi)
            }
            if (source !== client || seq != languageWriteSeq) return@launch
            isSavingLanguage = false
            result.onSuccess { saved ->
                settingsState.languageSaveError = null
                settingsState.syncBaseline(source, saved)
            }.onFailure {
                val message = it.message ?: strings.requestFailed
                settingsState.languageSaveError = message
                showToast("${strings.saveFailedPrefix}$message")
            }
        }
    }

    fun retryLanguageSettingsSave() {
        updateLanguageSettings(uiLanguage, aiOutputLanguage)
    }

    private data class ConnectionSecretDraft(val groupId: String, val keyRef: String, val value: String)

    fun saveAiSettings(onComplete: ((Boolean) -> Unit)? = null) {
        val source = client
        scope.launch {
            if (source !== client) return@launch
            val saved = saveAiSettingsAwait()
            if (source === client) onComplete?.invoke(saved)
        }
    }

    internal suspend fun saveAiSettingsAwait(): Boolean {
        if (settingsState.isSavingAi || settingsState.savedRouterConfig == null) return false
        val source = client
        val draft = settingsState.snapshotAiSettings()
        val secrets = settingsState.connections.mapNotNull { group ->
            val secret = settingsState.secretDrafts[group.groupId]
            if (secret.isNullOrBlank() || group.apiKeyRef.isBlank()) {
                null
            } else {
                ConnectionSecretDraft(group.groupId, group.apiKeyRef.trim(), secret)
            }
        }

        settingsState.isSavingAi = true
        settingsState.aiSaveError = null
        try {
            var secretFailure: String? = null
            for (secret in secrets) {
                val result = persistProviderSecret(source, secret.keyRef, secret.value)
                result.onSuccess {
                    if (source === client) {
                        applySecretSaveSuccess(secret.keyRef)
                        clearSubmittedSecretDraft(secret.groupId, secret.keyRef, secret.value)
                    }
                }.onFailure {
                    val message = it.message ?: strings.requestFailed
                    if (secretFailure == null) secretFailure = message
                    if (source === client) {
                        val targetGroupId = resolveActiveGroupId(secret.groupId, secret.keyRef) ?: secret.groupId
                        settingsState.secretSaveErrors[targetGroupId] = message
                    }
                }
            }
            if (secretFailure != null) {
                if (source === client) {
                    settingsState.aiSaveError = secretFailure
                    showToast("${strings.saveFailedPrefix}$secretFailure")
                }
                return false
            }

            val configResult = persistMergedRouterConfig(source) { it.withAiSettingsFrom(draft) }
            val saved = configResult.getOrElse {
                if (source === client) {
                    val message = it.message ?: strings.requestFailed
                    settingsState.aiSaveError = message
                    showToast("${strings.saveFailedPrefix}$message")
                }
                return false
            }
            if (source === client) {
                settingsState.applyAiSaveSuccess(
                    source,
                    saved,
                    preserveDraft = settingsState.snapshotAiSettings() != draft,
                )
                settingsState.aiSaveError = null
                showToast(strings.configSavedToast)
            }
            return true
        } finally {
            if (source === client) settingsState.isSavingAi = false
        }
    }

    fun saveIntelligenceSettings(onComplete: ((Boolean) -> Unit)? = null) {
        val source = client
        scope.launch {
            if (source !== client) return@launch
            val saved = saveIntelligenceSettingsAwait()
            if (source === client) onComplete?.invoke(saved)
        }
    }

    internal suspend fun saveIntelligenceSettingsAwait(): Boolean {
        if (settingsState.isSavingIntelligence || settingsState.savedRouterConfig == null) return false
        val source = client
        val draft = settingsState.snapshotIntelligenceSettings()
        settingsState.isSavingIntelligence = true
        settingsState.intelligenceSaveError = null
        try {
            val result = persistMergedRouterConfig(source) { it.withIntelligenceSettingsFrom(draft) }
            if (source === client) {
                result.onSuccess { saved ->
                    settingsState.applyIntelligenceSaveSuccess(
                        source,
                        saved,
                        preserveDraft = settingsState.snapshotIntelligenceSettings() != draft,
                    )
                    showToast(strings.configSavedToast)
                }.onFailure {
                    val message = it.message ?: strings.requestFailed
                    settingsState.intelligenceSaveError = message
                    showToast("${strings.saveFailedPrefix}$message")
                }
            }
            return result.isSuccess
        } finally {
            if (source === client) settingsState.isSavingIntelligence = false
        }
    }

    private suspend fun persistProviderSecret(
        source: SaltNoteClient,
        keyRef: String,
        plainSecret: String,
    ): Result<Unit> = providerSecretMutex.withLock {
        runCatching {
            val cleanSecret = plainSecret.replace("\r", "").replace("\n", "").trim()
            withContext(Dispatchers.IO) {
                if (cleanSecret.isBlank()) {
                    source.secretVault.deleteSecret(keyRef)
                } else {
                    source.secretVault.putSecret(keyRef, cleanSecret)
                }
            }
        }
    }

    private fun applySecretSaveSuccess(keyRef: String) {
        routerSecretEpoch++
        settingsState.bumpSecretEpoch(keyRef)
    }

    private fun resolveActiveGroupId(groupId: String, keyRef: String): String? =
        settingsState.connections.firstOrNull { it.groupId == groupId }?.groupId
            ?: settingsState.connections.firstOrNull { it.apiKeyRef.trim() == keyRef }?.groupId

    private fun clearSubmittedSecretDraft(groupId: String, keyRef: String, plainSecret: String) {
        val targetId = resolveActiveGroupId(groupId, keyRef) ?: groupId
        val current = settingsState.connections.firstOrNull { it.groupId == targetId }
        if (settingsState.secretDrafts[targetId] == plainSecret && (current == null || current.apiKeyRef.trim() == keyRef)) {
            settingsState.secretDrafts.remove(targetId)
        }
        if (targetId != groupId && settingsState.secretDrafts[groupId] == plainSecret) {
            settingsState.secretDrafts.remove(groupId)
        }
        settingsState.secretSaveErrors.remove(targetId)
        settingsState.secretSaveErrors.remove(groupId)
    }

    fun saveProviderSecret(keyRef: String, plainSecret: String) {
        val ref = keyRef.trim()
        if (ref.isEmpty()) return
        val source = client
        scope.launch {
            val result = persistProviderSecret(source, ref, plainSecret)
            if (source !== client) return@launch
            result.onSuccess {
                applySecretSaveSuccess(ref)
                showToast(strings.keySavedToast)
            }.onFailure {
                showToast("${strings.saveFailedPrefix}${it.message ?: strings.requestFailed}")
            }
        }
    }

    fun saveConnectionSecret(groupId: String, keyRef: String, plainSecret: String) {
        val ref = keyRef.trim()
        if (ref.isEmpty() || settingsState.savingSecretGroupIds[groupId] == true) return
        val source = client
        settingsState.savingSecretGroupIds[groupId] = true
        settingsState.secretSaveErrors.remove(groupId)
        scope.launch {
            val result = persistProviderSecret(source, ref, plainSecret)
            if (source !== client) return@launch
            settingsState.savingSecretGroupIds.remove(groupId)
            result.onSuccess {
                applySecretSaveSuccess(ref)
                clearSubmittedSecretDraft(groupId, ref, plainSecret)
                showToast(strings.keySavedToast)
            }.onFailure {
                val message = it.message ?: strings.requestFailed
                settingsState.secretSaveErrors[groupId] = message
                showToast("${strings.saveFailedPrefix}$message")
            }
        }
    }

    fun discoverModelsForConnection(groupId: String) {
        val group = settingsState.connections.firstOrNull { it.groupId == groupId } ?: return
        val catalogs = settingsState.discoveredCatalogs
        if (catalogs[groupId]?.isLoading == true) return
        val secret = settingsState.secretDrafts[groupId]?.trim()?.takeIf { it.isNotEmpty() }
        val source = client
        val generation = discoveryGeneration
        val loading = ModelDiscoveryState(isLoading = true)
        catalogs[groupId] = loading
        scope.launch {
            val result = discoverModels(source, group.kind, group.baseUrl, group.apiKeyRef, secret)
            if (source !== client || generation != discoveryGeneration || catalogs[groupId] !== loading) return@launch
            val current = settingsState.connections.firstOrNull { it.groupId == groupId }
            if (current == null || current.kind != group.kind || current.baseUrl != group.baseUrl ||
                current.apiKeyRef != group.apiKeyRef ||
                settingsState.secretDrafts[groupId]?.trim()?.takeIf { it.isNotEmpty() } != secret
            ) {
                catalogs.remove(groupId)
            } else {
                catalogs[groupId] = result
            }
        }
    }

    fun discoverModelsForNewProvider() {
        val draft = settingsState.addProviderDraft
        if (draft.discovery.isLoading) return
        val source = client
        val generation = discoveryGeneration
        val loading = ModelDiscoveryState(isLoading = true)
        settingsState.addProviderDraft = draft.copy(discovery = loading)
        scope.launch {
            val result = discoverModels(
                source,
                draft.kind,
                draft.baseUrl,
                keyRef = "",
                secret = draft.apiKeyDraft.trim().takeIf { it.isNotEmpty() },
            )
            if (source !== client || generation != discoveryGeneration) return@launch
            val current = settingsState.addProviderDraft
            if (current.discovery !== loading) return@launch
            val sameConnection = current.kind == draft.kind && current.baseUrl == draft.baseUrl &&
                current.apiKeyDraft.trim() == draft.apiKeyDraft.trim()
            settingsState.addProviderDraft = current.copy(discovery = if (sameConnection) result else ModelDiscoveryState())
        }
    }

    private suspend fun discoverModels(
        source: SaltNoteClient,
        kind: String,
        baseUrl: String,
        keyRef: String,
        secret: String?,
    ): ModelDiscoveryState = runCatching {
        withContext(Dispatchers.IO) {
            source.discoverProviderModels(kind.trim(), baseUrl, keyRef.trim(), apiKeyOverride = secret)
        }
    }.fold(
        onSuccess = { ModelDiscoveryState(models = it.models, truncated = it.truncated, fetched = true) },
        onFailure = { ModelDiscoveryState(errorMessage = it.message ?: strings.requestFailed) },
    )

    fun testProviderConnectivity(providerId: String) {
        if (testingProviderId != null || settingsState.hasUnsavedChangesForModel(providerId)) return
        val source = client
        val provider = routerConfig?.providers?.firstOrNull { it.id == providerId } ?: return
        val fingerprint = settingsState.currentSavedFingerprint(providerId) ?: return
        testingProviderId = providerId
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { source.testProviderConnection(provider.id) } }
            if (source !== client) return@launch
            val response = result.getOrElse { ConnectivityTestResultDto(false, 0, it.message ?: strings.connectionFailed) }
            settingsState.testRecords[providerId] = ProviderTestRecord(response, fingerprint)
            connectivityResults.value = connectivityResults.value + (providerId to response)
            testingProviderId = null
        }
    }

    fun saveWebDavConfig(cfg: WebDavConfigDto, optionalPassword: String?) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (!optionalPassword.isNullOrBlank() && cfg.passwordKeyRef.isNotBlank()) {
                        client.secretVault.putSecret(cfg.passwordKeyRef, optionalPassword)
                    }
                    client.saveWebDavConfig(cfg)
                }
            }.onSuccess {
                webDavConfig = cfg
                showToast(strings.webdavSavedToast)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun triggerWebDavSync() {
        if (isSyncingWebDav) return
        val source = client
        isSyncingWebDav = true
        scope.launch {
            try {
                flushPendingBodyImmediately()
                val res = syncMutex.withLock {
                    if (source !== client) return@withLock null
                    runCatching {
                        withContext(Dispatchers.IO) { source.syncWebDavNow(isMetered = isMeteredNetwork) }
                    }
                } ?: return@launch
                if (source !== client) return@launch
                res.onSuccess { report ->
                    lastSyncReport = report
                    lastObservedSyncRevision = withContext(Dispatchers.IO) {
                        runCatching { source.getSyncRevision() }.getOrDefault(lastObservedSyncRevision)
                    }
                    lastObservedInboxRevision = withContext(Dispatchers.IO) {
                        runCatching { source.getInboxSyncRevision() }.getOrDefault(lastObservedInboxRevision)
                    }
                    syncUiVersion++
                    refreshAll()
                    activePage?.meta?.pageId?.let { reloadCurrentPageInPlace(it) }
                    if (report.errors.isNotEmpty()) {
                        autoSyncStatus = AutoSyncStatus(AutoSyncStateKind.Error)
                        showToast("${strings.syncFailedPrefix}${report.errors.first()}")
                    } else {
                        autoSyncStatus = AutoSyncStatus(
                            kind = AutoSyncStateKind.Synced,
                            lastSyncedUtcMs = System.currentTimeMillis(),
                        )
                        val deferredSuffix = if (report.deferredAssets > 0) " · ⏳${report.deferredAssets}" else ""
                        showToast("${strings.lanSyncedToast} (↑${report.uploadedDeltas} · ↓${report.downloadedDeltas}$deferredSuffix)")
                    }
                }.onFailure { err ->
                    autoSyncStatus = AutoSyncStatus(AutoSyncStateKind.Error)
                    showToast("${strings.syncFailedPrefix}${err.message}")
                }
            } finally {
                if (source === client) isSyncingWebDav = false
            }
        }
    }

    fun toggleLanP2p(enable: Boolean, silent: Boolean = false) {
        scope.launch {
            if (enable) {
                setLanMulticastLock(true)
                runCatching {
                    withContext(Dispatchers.IO) { client.startLanP2p(enableMdns = true) }
                }.onSuccess { info ->
                    lanNodeInfo = info
                    lastObservedSyncRevision = withContext(Dispatchers.IO) {
                        runCatching { client.getSyncRevision() }.getOrDefault(lastObservedSyncRevision)
                    }
                    lastObservedInboxRevision = withContext(Dispatchers.IO) {
                        runCatching { client.getInboxSyncRevision() }.getOrDefault(lastObservedInboxRevision)
                    }
                    refreshLanPeers()
                    refreshPairedPeersOnly()
                    startLanObserver()
                    if (!silent) {
                        showToast(strings.lanSyncStartedToast)
                    }
                }.onFailure { err ->
                    setLanMulticastLock(false)
                    if (!silent) {
                        showToast("${strings.syncFailedPrefix}${err.message}")
                    }
                }
            } else {
                lanObserverJob?.cancel()
                withContext(Dispatchers.IO) { client.stopLanP2p() }
                setLanMulticastLock(false)
                lanNodeInfo = null
                lanPeers.clear()
                knownOnlinePairedIds = emptySet()
                if (!silent) {
                    showToast(strings.lanSyncStoppedToast)
                }
            }
        }
    }

    fun refreshLanPeers() {
        scope.launch {
            val (peers, paired) = withContext(Dispatchers.IO) {
                val p = runCatching { client.listLanPeers() }.getOrDefault(emptyList())
                val pr = runCatching { client.listPairedPeers() }.getOrDefault(pairedPeers.toList())
                p to pr
            }
            lanPeers.clear()
            lanPeers.addAll(peers)
            pairedPeers.clear()
            pairedPeers.addAll(paired)
        }
    }

    fun refreshPairedPeersOnly() {
        scope.launch {
            val paired = withContext(Dispatchers.IO) {
                runCatching { client.listPairedPeers() }.getOrDefault(pairedPeers.toList())
            }
            pairedPeers.clear()
            pairedPeers.addAll(paired)
        }
    }

    fun saveSyncPrefs(prefs: LocalSyncPrefsDto) {
        syncPrefs = prefs
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.saveSyncPrefs(prefs) }
            }.onSuccess {
                if (prefs.lanAutoStart && networkState.isWifiOrEthernet && lanNodeInfo == null) {
                    toggleLanP2p(true, silent = true)
                }
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun rotateLanPairingInfo() {
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { client.rotateLanPairingInfo() }.getOrNull()
            }
            if (updated != null) {
                lanNodeInfo = updated
            }
        }
    }

    fun removePairedPeer(deviceId: String) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.removePairedPeer(deviceId) }
            }.onSuccess {
                refreshPairedPeersOnly()
                refreshLanPeers()
                showToast(strings.pairRemovedToast)
            }
        }
    }

    fun setPairedPeerAutoSync(deviceId: String, enabled: Boolean) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.setPairedPeerAutoSync(deviceId, enabled) }
            }.onSuccess {
                refreshPairedPeersOnly()
            }
        }
    }

    fun pairWithLanPeer(host: String, port: Int, fingerprint: String, pairingSecret: String) {
        if (isSyncingLan) return
        val source = client
        isSyncingLan = true
        scope.launch {
            try {
                flushPendingBodyImmediately()
                val res = syncMutex.withLock {
                    if (source !== client) return@withLock null
                    runCatching {
                        withContext(Dispatchers.IO) {
                            source.flushDeltas()
                            source.pairWithLanPeer(host, port, fingerprint, pairingSecret)
                        }
                    }
                } ?: return@launch
                if (source !== client) return@launch
                res.onSuccess { syncRes ->
                    lastObservedSyncRevision = withContext(Dispatchers.IO) {
                        runCatching { source.getSyncRevision() }.getOrDefault(lastObservedSyncRevision)
                    }
                    lastObservedInboxRevision = withContext(Dispatchers.IO) {
                        runCatching { source.getInboxSyncRevision() }.getOrDefault(lastObservedInboxRevision)
                    }
                    syncUiVersion++
                    refreshAll()
                    refreshLanPeers()
                    activePage?.meta?.pageId?.let { reloadCurrentPageInPlace(it) }
                    autoSyncStatus = AutoSyncStatus(
                        kind = AutoSyncStateKind.Synced,
                        lastSyncedUtcMs = System.currentTimeMillis(),
                    )
                    val suffix = if (syncRes.sentPackets + syncRes.sentAssets + syncRes.receivedPackets + syncRes.receivedAssets > 0) {
                        " (↑${syncRes.sentPackets + syncRes.sentAssets} · ↓${syncRes.receivedPackets + syncRes.receivedAssets})"
                    } else {
                        ""
                    }
                    showToast("${strings.pairSuccessToast}$suffix")
                }.onFailure { err ->
                    showToast("${strings.syncFailedPrefix}${err.message}")
                }
            } finally {
                if (source === client) isSyncingLan = false
            }
        }
    }

    fun connectFromPairingPayload(raw: String): Boolean {
        val parsed = LanPairingCodec.parse(raw)
        if (parsed == null) {
            showToast(strings.invalidPairingToast)
            return false
        }
        if (parsed.token.isNotBlank()) {
            pairWithLanPeer(parsed.host, parsed.port, parsed.fingerprint, parsed.token)
            return true
        }
        val alreadyPaired = pairedPeers.any {
            it.certFingerprint.equals(parsed.fingerprint, ignoreCase = true)
        }
        if (alreadyPaired) {
            syncWithLanPeer(parsed.host, parsed.port, parsed.fingerprint)
            return true
        }
        showToast(strings.pairTokenRequiredToast)
        return false
    }

    fun syncWithLanPeer(host: String, port: Int, fingerprint: String) {
        if (isSyncingLan) return
        val source = client
        isSyncingLan = true
        scope.launch {
            try {
                flushPendingBodyImmediately()
                val res = syncMutex.withLock {
                    if (source !== client) return@withLock null
                    runCatching {
                        withContext(Dispatchers.IO) {
                            source.flushDeltas()
                            source.syncWithLanPeer(host, port, fingerprint)
                        }
                    }
                } ?: return@launch
                if (source !== client) return@launch
                res.onSuccess { syncRes ->
                    lastObservedSyncRevision = withContext(Dispatchers.IO) {
                        runCatching { source.getSyncRevision() }.getOrDefault(lastObservedSyncRevision)
                    }
                    lastObservedInboxRevision = withContext(Dispatchers.IO) {
                        runCatching { source.getInboxSyncRevision() }.getOrDefault(lastObservedInboxRevision)
                    }
                    syncUiVersion++
                    refreshAll()
                    activePage?.meta?.pageId?.let { reloadCurrentPageInPlace(it) }
                    autoSyncStatus = AutoSyncStatus(
                        kind = AutoSyncStateKind.Synced,
                        lastSyncedUtcMs = System.currentTimeMillis(),
                    )
                    val msg = if (syncRes.sentPackets == 0 && syncRes.receivedPackets == 0 && syncRes.sentAssets == 0 && syncRes.receivedAssets == 0) {
                        strings.lanUpToDateToast
                    } else {
                        "${strings.lanSyncedToast} (↑${syncRes.sentPackets + syncRes.sentAssets} · ↓${syncRes.receivedPackets + syncRes.receivedAssets})"
                    }
                    showToast(msg)
                }.onFailure { err ->
                    showToast("${strings.syncFailedPrefix}${err.message}")
                }
            } finally {
                if (source === client) isSyncingLan = false
            }
        }
    }

    fun exportMarkdownBackup(targetDir: String) {
        scope.launch {
            flushPendingBodyImmediately()
            runCatching {
                withContext(Dispatchers.IO) { client.exportMarkdownBackup(targetDir) }
            }.onSuccess { count ->
                showToast("${strings.backupExportedToast} ($count)")
            }.onFailure { err ->
                showToast("${strings.backupFailedPrefix}${err.message}")
            }
        }
    }

    fun notifyMessage(msg: String) {
        showToast(msg)
    }

    fun clearToast() {
        snackbarMessage = null
    }

    private fun showToast(msg: String) {
        snackbarMessage = msg
    }

    private fun refreshPageListOnly() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { client.listPages() }.getOrDefault(emptyList())
            }
            pages.clear()
            pages.addAll(list)
        }
    }

    private fun refreshCardsOnly() {
        scope.launch {
            val (due, all) = withContext(Dispatchers.IO) {
                val d = runCatching { client.listDueCards() }.getOrDefault(emptyList())
                val a = runCatching { client.listAllCards() }.getOrDefault(emptyList())
                d to a
            }
            dueCards.clear()
            dueCards.addAll(due)
            allCards.clear()
            allCards.addAll(all)
            refreshLearningInsights()
        }
    }

    // ------------------------------------------------------------------------
    // Salt Inbox (盐池) & Micro-Session FSRS Actions (v0.2-alpha)
    // ------------------------------------------------------------------------

    fun refreshInboxOnly() {
        scope.launch {
            val (list, allList) = withContext(Dispatchers.IO) {
                val filtered = runCatching { client.listInboxItems(showArchivedInbox, 80) }.getOrDefault(emptyList())
                val all = if (showArchivedInbox) {
                    filtered
                } else {
                    runCatching { client.listInboxItems(true, 200) }.getOrDefault(filtered)
                }
                filtered to all
            }
            inboxItems.clear()
            inboxItems.addAll(list)
            updateInboxThumbFallbackMap(allList)
            refreshInboxSuggestions(list)
        }
    }

    fun toggleShowArchivedInbox(show: Boolean) {
        showArchivedInbox = show
        refreshInboxOnly()
    }

    fun captureInboxText(text: String, isPrivate: Boolean, kind: InboxKindDto = InboxKindDto.QuickText) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.captureInboxItem(
                        InboxCaptureInputDto(
                            kind = kind,
                            textNote = cleaned,
                            isPrivate = isPrivate,
                        ),
                    )
                }
            }.onSuccess {
                refreshInboxOnly()
                showToast(strings.inboxCapturedToast)
                scheduleAutoSync(isCapture = true)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun captureInboxPhoto(
        primaryWebp: ByteArray,
        thumbWebp: ByteArray,
        isPrivate: Boolean,
        noteText: String?,
    ) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.captureInboxItem(
                        InboxCaptureInputDto(
                            kind = InboxKindDto.PhotoNote,
                            textNote = noteText?.trim()?.ifBlank { null },
                            primaryMediaBytes = primaryWebp,
                            primaryMediaExt = "webp",
                            thumbWebpBytes = thumbWebp,
                            audioDurationMs = 0,
                            isPrivate = isPrivate,
                        ),
                    )
                }
            }.onSuccess {
                refreshInboxOnly()
                showToast(strings.inboxCapturedToast)
                scheduleAutoSync(isCapture = true)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun captureInboxVoice(clip: RecordedAudioClip, isPrivate: Boolean, noteText: String?) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.captureInboxItem(
                        InboxCaptureInputDto(
                            kind = InboxKindDto.VoiceMemo,
                            textNote = noteText?.trim()?.ifBlank { null },
                            primaryMediaBytes = clip.bytes,
                            primaryMediaExt = clip.ext,
                            thumbWebpBytes = null,
                            audioDurationMs = clip.durationMs,
                            isPrivate = isPrivate,
                        ),
                    )
                }
            }.onSuccess { newId ->
                refreshInboxOnly()
                showToast(strings.inboxCapturedToast)
                scheduleAutoSync(isCapture = true)
                enrichInboxItem(newId)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun enrichInboxItem(inboxId: String) {
        if (inboxId in enrichingInboxIds) return
        enrichingInboxIds.add(inboxId)
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.enrichInboxItem(inboxId)
                }
            }.onSuccess {
                refreshInboxOnly()
                scheduleAutoSync(isCapture = true)
            }.onFailure {
                refreshInboxOnly()
            }
            enrichingInboxIds.remove(inboxId)
        }
    }

    fun retryPendingInboxEnrichments() {
        val candidates = inboxItems.filter {
            it.state == "unprocessed" &&
                (it.transcriptStatus == "pending" || it.transcriptStatus == "waiting_for_lan_relay")
        }
        candidates.forEach { enrichInboxItem(it.inboxId) }
    }

    fun toggleInboxItemPrivate(item: InboxItemViewDto) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    client.setInboxItemPrivate(item.inboxId, !item.isPrivate)
                }
            }.onSuccess {
                refreshInboxOnly()
                scheduleAutoSync(isCapture = true)
            }
        }
    }

    fun deleteInboxItem(inboxId: String) {
        if (playingAudioInboxId == inboxId) {
            stopInboxAudioPlayback()
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.deleteInboxItem(inboxId) }
            }.onSuccess {
                refreshInboxOnly()
                scheduleAutoSync(isCapture = true)
            }
        }
    }

    fun togglePlayInboxAudio(item: InboxItemViewDto) {
        val rel = item.primaryAssetPath ?: return
        if (playingAudioInboxId == item.inboxId) {
            stopInboxAudioPlayback()
            return
        }
        stopInboxAudioPlayback()
        playingAudioInboxId = item.inboxId
        activeAudioHandle = playVaultAudio(
            vaultPath = client.vaultPath,
            relPath = rel,
            onCompleted = {
                scope.launch {
                    if (playingAudioInboxId == item.inboxId) {
                        playingAudioInboxId = null
                        activeAudioHandle = null
                    }
                }
            },
            onError = { msg ->
                scope.launch {
                    playingAudioInboxId = null
                    activeAudioHandle = null
                    showToast(msg)
                }
            },
        )
    }

    fun stopInboxAudioPlayback() {
        activeAudioHandle?.stop()
        activeAudioHandle = null
        playingAudioInboxId = null
    }

    fun consumeInboxIntoActivePage(item: InboxItemViewDto) {
        val page = activePage
        if (page == null) {
            val firstId = pages.firstOrNull()?.meta?.pageId ?: return
            openPage(firstId)
            return
        }
        val pid = page.meta.pageId
        scope.launch {
            flushPendingBodyImmediately()
            var usedThumbFallback = false
            runCatching {
                if (editorMode == EditorViewMode.Canvas &&
                    item.kind == InboxKindDto.PhotoNote &&
                    (!item.primaryAssetPath.isNullOrBlank() || !item.thumbAssetPath.isNullOrBlank())
                ) {
                    val primaryBytes = item.primaryAssetPath?.takeIf { it.isNotBlank() }?.let { rel ->
                        withContext(Dispatchers.IO) { readVaultAssetBytes(client.vaultPath, rel) }
                    }
                    val thumbBytes = if (primaryBytes == null) {
                        item.thumbAssetPath?.takeIf { it.isNotBlank() }?.let { rel ->
                            withContext(Dispatchers.IO) { readVaultAssetBytes(client.vaultPath, rel) }
                        }
                    } else {
                        null
                    }
                    val rawBytes = primaryBytes ?: thumbBytes
                    if (rawBytes == null) {
                        scheduleAutoSync(isCapture = true, forceNow = true)
                        error(strings.inboxThumbFallbackToast)
                    }
                    usedThumbFallback = (primaryBytes == null)
                    val inserted = withContext(Dispatchers.IO) {
                        val node = client.insertCanvasImage(
                            pageId = pid,
                            canvasId = activeCanvasId,
                            rawImageBytes = rawBytes,
                            x = (96f - panX) / zoom,
                            y = (96f - panY) / zoom,
                            maxWidth = 360f,
                        )
                        client.consumeInboxIntoPage(item.inboxId, pid, node.imageId)
                        node
                    }
                    selectedImageId = inserted.imageId
                    reloadCurrentPageInPlace(pid)
                } else {
                    val hasPrimaryAsset = item.kind == InboxKindDto.PhotoNote &&
                        !item.primaryAssetPath.isNullOrBlank()
                    if (hasPrimaryAsset) {
                        val primaryBytes = withContext(Dispatchers.IO) {
                            readVaultAssetBytes(client.vaultPath, item.primaryAssetPath!!)
                        }
                        if (primaryBytes == null) {
                            usedThumbFallback = true
                            scheduleAutoSync(isCapture = true, forceNow = true)
                        }
                    }
                    val blockId = "inbx_blk_${System.currentTimeMillis()}"
                    val blockMd = buildInboxMarkdownInsert(item)
                    val updatedMd = if (editableBody.isBlank()) {
                        blockMd
                    } else {
                        "${editableBody.trimEnd()}\n\n$blockMd\n"
                    }
                    withContext(Dispatchers.IO) {
                        client.updatePageDocumentBody(pid, activeDocId, updatedMd)
                        client.consumeInboxIntoPage(item.inboxId, pid, blockId)
                    }
                    editableBody = updatedMd
                    reloadCurrentPageInPlace(pid)
                }
            }.onSuccess {
                refreshInboxOnly()
                refreshPageListOnly()
                showToast(if (usedThumbFallback) strings.inboxThumbFallbackToast else strings.inboxConsumedToast)
                scheduleAutoSync(isCapture = true)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun consumeInboxIntoRecentOrActivePage(item: InboxItemViewDto) {
        val targetPid = recentPagesForHome().firstOrNull()?.meta?.pageId
            ?: activePage?.meta?.pageId
            ?: pages.firstOrNull()?.meta?.pageId
        if (targetPid == null) {
            showToast(strings.recentNotesEmpty)
            return
        }
        consumeInboxIntoPage(item, targetPid)
    }

    fun consumeInboxIntoSuggestedPage(item: InboxItemViewDto, suggestion: InboxPageSuggestionDto) {
        if (inboxItems.none { it.inboxId == item.inboxId && it.state == "unprocessed" }) return
        consumeInboxIntoPage(item, suggestion.pageId, openTarget = true)
    }

    private fun consumeInboxIntoPage(
        item: InboxItemViewDto,
        targetPid: String,
        openTarget: Boolean = false,
    ) {
        if (activePage?.meta?.pageId == targetPid) {
            if (openTarget) {
                showSaltTray = false
                selectedTab = NavTab.Notes
            }
            consumeInboxIntoActivePage(item)
            return
        }
        scope.launch {
            flushPendingBodyImmediately()
            var usedThumbFallback = false
            runCatching {
                val snap = withContext(Dispatchers.IO) { client.getPageSnapshot(targetPid) }
                val targetDoc = snap.documents.firstOrNull { !it.deleted }
                val targetDocId = targetDoc?.docId ?: "main"
                val baseBody = targetDoc?.bodyMarkdown ?: snap.bodyMarkdown
                if (item.kind == InboxKindDto.PhotoNote && !item.primaryAssetPath.isNullOrBlank()) {
                    val primaryBytes = withContext(Dispatchers.IO) {
                        readVaultAssetBytes(client.vaultPath, item.primaryAssetPath!!)
                    }
                    if (primaryBytes == null) {
                        usedThumbFallback = true
                        scheduleAutoSync(isCapture = true, forceNow = true)
                    }
                }
                val blockId = "inbx_blk_${System.currentTimeMillis()}"
                val blockMd = buildInboxMarkdownInsert(item)
                val updatedMd = if (baseBody.isBlank()) {
                    blockMd
                } else {
                    "${baseBody.trimEnd()}\n\n$blockMd\n"
                }
                withContext(Dispatchers.IO) {
                    client.updatePageDocumentBody(targetPid, targetDocId, updatedMd)
                    client.consumeInboxIntoPage(item.inboxId, targetPid, blockId)
                }
                recordVisitInBackground(targetPid, "document", null, targetDocId)
            }.onSuccess {
                if (openTarget) {
                    showSaltTray = false
                    openPage(targetPid, initialMode = EditorViewMode.Document)
                } else {
                    reloadCurrentPageInPlace(targetPid)
                }
                refreshInboxOnly()
                refreshPageListOnly()
                showToast(if (usedThumbFallback) strings.inboxThumbFallbackToast else strings.inboxConsumedToast)
                scheduleAutoSync(isCapture = true)
            }.onFailure { err ->
                showToast("${strings.saveFailedPrefix}${err.message}")
            }
        }
    }

    fun triggerInboxDirectHalo(item: InboxItemViewDto, presetId: String) {
        val pageId = activePage?.meta?.pageId ?: pages.firstOrNull()?.meta?.pageId ?: return
        startHaloStream(pageId, newCrystalBubble(presetId)) { source, language, listener ->
            source.triggerInboxHalo(item.inboxId, pageId, presetId, null, language, listener)
        }
    }

    private fun buildInboxMarkdownInsert(item: InboxItemViewDto): String = buildString {
        when (item.kind) {
            InboxKindDto.PhotoNote -> {
                val imgPath = item.primaryAssetPath ?: item.thumbAssetPath
                if (!imgPath.isNullOrBlank()) {
                    val safeAlt = (item.textNote ?: "Salt Inbox")
                        .replace('\r', ' ')
                        .replace('\n', ' ')
                        .replace('[', '(')
                        .replace(']', ')')
                        .trim()
                        .take(80)
                        .ifBlank { "Salt Inbox" }
                    append("![$safeAlt]($imgPath)\n")
                }
                item.textNote?.takeIf { it.isNotBlank() }?.let { append("> $it\n") }
                item.transcriptText?.takeIf { it.isNotBlank() }?.let {
                    append("\n> [!salt-mineral] ${strings.calloutMineralTitle}\n> ${it.replace("\n", "\n> ")}\n")
                }
            }
            InboxKindDto.VoiceMemo -> {
                val secs = (item.audioDurationMs / 1000).coerceAtLeast(1)
                append("> [!note] 🎙️ ${strings.captureVoice} (${secs}s)\n")
                item.summaryText?.takeIf { it.isNotBlank() }?.let {
                    append("> **${it}**\n>\n")
                }
                item.transcriptText?.takeIf { it.isNotBlank() }?.let {
                    append("> ${it.replace("\n", "\n> ")}\n")
                } ?: item.textNote?.takeIf { it.isNotBlank() }?.let {
                    append("> $it\n")
                }
            }
            InboxKindDto.QuickText, InboxKindDto.WebClip -> {
                val txt = item.textNote ?: item.summaryText ?: ""
                append("> $txt\n")
            }
        }
    }.trimEnd()

    fun startMicroReviewSession(
        budgetSeconds: Int = microSessionBudgetSecs,
        energyLevel: Int = microSessionEnergyLevel,
        rescueMode: Boolean = microSessionRescueMode,
    ) {
        microSessionBudgetSecs = budgetSeconds
        microSessionEnergyLevel = energyLevel
        microSessionRescueMode = rescueMode
        buildReviewSession(null) { source ->
            source.buildMicroReviewSession(budgetSeconds, energyLevel, rescueMode)
        }
    }

    fun startFocusedMicroReview(focusPageId: String?, focusTag: String?, label: String) {
        val budget = microSessionBudgetSecs
        val energy = microSessionEnergyLevel
        val rescue = microSessionRescueMode
        buildReviewSession(label) { source ->
            source.buildFocusedMicroReviewSession(budget, energy, rescue, focusPageId, focusTag)
        }
        selectedTab = NavTab.Review
    }

    private fun buildReviewSession(
        focusLabel: String?,
        build: suspend (SaltNoteClient) -> MicroSessionPlanDto,
    ) {
        val source = client
        val requestId = ++reviewSessionRequestId
        val previousFocus = activeReviewFocusLabel.takeUnless { isBuildingReviewSession }
        activeReviewFocusLabel = focusLabel
        isBuildingReviewSession = true
        resetActiveRecallState()
        dismissLeechDialog()
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { build(source) } }
            if (requestId != reviewSessionRequestId || source !== client) return@launch
            isBuildingReviewSession = false
            result.onSuccess { plan ->
                microSessionPlan = plan
                microSessionIndex = 0
                isMicroSessionFinished = plan.cards.isEmpty()
                currentCardRevealed = false
                cardShownAtMs = System.currentTimeMillis()
            }.onFailure {
                activeReviewFocusLabel = previousFocus
                showToast(learningErrorMessage(it))
            }
        }
    }

    private fun isCurrentMicroCard(card: ReviewCardViewDto): Boolean =
        !isBuildingReviewSession && !isMicroSessionFinished &&
            microSessionPlan?.cards?.getOrNull(microSessionIndex)?.cardId == card.cardId

    fun submitMicroCardRating(card: ReviewCardViewDto, rating: Int) {
        if (!isCurrentMicroCard(card) || submittingMicroCardId != null || isApplyingLeechSplit) return
        val source = client
        val sessionRequest = reviewSessionRequestId
        val elapsedMs = (System.currentTimeMillis() - cardShownAtMs).coerceIn(500L, 600_000L).toInt()
        submittingMicroCardId = card.cardId
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { source.submitCardReview(card.pageId, card.cardId, rating, elapsedMs) }
            }
            submittingMicroCardId = null
            if (source !== client) return@launch
            result.onSuccess {
                recordCardVisit(card.cardId, card.pageId)
                if (sessionRequest == reviewSessionRequestId && isCurrentMicroCard(card)) {
                    dismissLeechDialog()
                    resetActiveRecallState()
                    currentCardRevealed = false
                    cardShownAtMs = System.currentTimeMillis()
                    val cardCount = microSessionPlan?.cards?.size ?: 0
                    if (microSessionIndex + 1 < cardCount) {
                        microSessionIndex++
                    } else {
                        isMicroSessionFinished = true
                    }
                }
                refreshCardsOnly()
                scheduleAutoSync(isCapture = false)
            }.onFailure { showToast("${strings.saveFailedPrefix}${it.message}") }
        }
    }

    private fun resetActiveRecallState() {
        recallRequestId++
        activeCardHint = null
        isLoadingCardHint = false
        feynmanExpanded = false
        feynmanInput = ""
        feynmanEvaluation = null
        isEvaluatingFeynman = false
        activeTransferQuiz = null
        isLoadingTransferQuiz = false
        transferQuizAnswerRevealed = false
    }

    fun requestCurrentCardHint(card: ReviewCardViewDto, forceRefresh: Boolean = false) {
        if (isLoadingCardHint || (!forceRefresh && activeCardHint != null)) return
        requestActiveRecall(
            card,
            setLoading = { isLoadingCardHint = it },
            request = { source, language ->
                source.requestCardHint(card.pageId, card.cardId, forceRefresh, outputLanguageHint = language)
            },
            onResult = {
                activeCardHint = it.hintText
                if (!it.cached) scheduleAutoSync(isCapture = false)
            },
        )
    }

    fun submitFeynmanExplanation(card: ReviewCardViewDto) {
        val explanation = feynmanInput.trim()
        if (isEvaluatingFeynman || explanation.isBlank()) return
        requestActiveRecall(
            card,
            setLoading = { isEvaluatingFeynman = it },
            request = { source, language ->
                source.evaluateFeynmanAnswer(card.pageId, card.cardId, explanation, outputLanguageHint = language)
            },
            onResult = { feynmanEvaluation = it },
        )
    }

    fun adoptFeynmanRating(card: ReviewCardViewDto, rating: Int) {
        if (rating in 1..4) submitMicroCardRating(card, rating)
    }

    fun generateCurrentCardTransferQuiz(card: ReviewCardViewDto) {
        if (isLoadingTransferQuiz || activeTransferQuiz != null) return
        requestActiveRecall(
            card,
            setLoading = { isLoadingTransferQuiz = it },
            request = { source, language ->
                source.generateTransferQuiz(card.pageId, card.cardId, outputLanguageHint = language)
            },
            onResult = {
                activeTransferQuiz = it
                transferQuizAnswerRevealed = false
            },
        )
    }

    private fun <T> requestActiveRecall(
        card: ReviewCardViewDto,
        setLoading: (Boolean) -> Unit,
        request: (SaltNoteClient, String) -> T,
        onResult: (T) -> Unit,
    ) {
        if (!isCurrentMicroCard(card)) return
        val requestId = recallRequestId
        val source = client
        val language = effectiveAiLanguageCode
        setLoading(true)
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { request(source, language) } }
            if (requestId != recallRequestId || source !== client) return@launch
            setLoading(false)
            if (isCurrentMicroCard(card)) result.onSuccess(onResult).onFailure { showToast(learningErrorMessage(it)) }
        }
    }

    fun requestLeechRemediation(card: ReviewCardViewDto) {
        if (isLoadingLeechProposal || isApplyingLeechSplit) return
        val requestId = ++leechRequestId
        val source = client
        val language = effectiveAiLanguageCode
        leechTargetCard = card
        activeLeechProposal = null
        leechErrorMessage = null
        isLoadingLeechProposal = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    source.proposeLeechRemediation(card.pageId, card.cardId, outputLanguageHint = language)
                }
            }
            if (requestId != leechRequestId || source !== client) return@launch
            isLoadingLeechProposal = false
            result.onSuccess { activeLeechProposal = it }
                .onFailure { leechErrorMessage = learningErrorMessage(it) }
        }
    }

    fun applyLeechSplit(card: ReviewCardViewDto, drafts: List<FlashcardDraftDto>, misconceptionNote: String?) {
        if (isApplyingLeechSplit || submittingMicroCardId == card.cardId ||
            drafts.isEmpty() || drafts.any { it.front.isBlank() || it.back.isBlank() }
        ) return

        val source = client
        isApplyingLeechSplit = true
        leechErrorMessage = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    source.applyLeechSplit(card.pageId, card.cardId, drafts, misconceptionNote)
                }
            }
            if (source !== client) return@launch
            isApplyingLeechSplit = false
            result.onSuccess {
                dismissLeechDialog()
                microSessionPlan?.let { plan ->
                    val removed = plan.cards.indexOfFirst { it.cardId == card.cardId }
                    if (removed >= 0) {
                        val remaining = plan.cards.filterNot { it.cardId == card.cardId }
                        microSessionPlan = plan.copy(cards = remaining)
                        when {
                            removed < microSessionIndex -> microSessionIndex--
                            removed == microSessionIndex -> {
                                resetActiveRecallState()
                                currentCardRevealed = false
                                cardShownAtMs = System.currentTimeMillis()
                            }
                        }
                        if (microSessionIndex >= remaining.size) isMicroSessionFinished = true
                    }
                }
                refreshCardsOnly()
                reloadCurrentPageInPlace(card.pageId)
                showToast(strings.leechAppliedToast)
                scheduleAutoSync(isCapture = false)
            }.onFailure {
                val message = learningErrorMessage(it)
                if (leechTargetCard?.cardId == card.cardId) leechErrorMessage = message else showToast(message)
            }
        }
    }

    fun dismissLeechDialog() {
        if (isApplyingLeechSplit) return
        leechRequestId++
        leechTargetCard = null
        activeLeechProposal = null
        leechErrorMessage = null
        isLoadingLeechProposal = false
    }

    fun refreshLearningInsights() {
        insightsJob?.cancel()
        val source = client
        insightsJob = scope.launch {
            val insights = runCatching { withContext(Dispatchers.IO) { source.getLearningInsights() } }
            if (isActive && source === client) insights.onSuccess { learningInsights = it }
        }
    }

    fun refreshRelatedSparksForPage(pageId: String) {
        relatedSparksJob?.cancel()
        val source = client
        relatedSparksJob = scope.launch {
            val sparks = runCatching { withContext(Dispatchers.IO) { source.getRelatedNotes(pageId) } }
            if (isActive && source === client && activePage?.meta?.pageId == pageId) {
                relatedSparks = sparks.getOrDefault(emptyList())
            }
        }
    }

    fun refreshSliceRelatedSparks(pageId: String) {
        sliceSparksJob?.cancel()
        sliceRelatedSparks = emptyList()
        val source = client
        sliceSparksJob = scope.launch {
            val sparks = runCatching { withContext(Dispatchers.IO) { source.getRelatedNotes(pageId, limit = 2) } }
            if (isActive && source === client && activeSlicePreviewCard?.pageId == pageId) {
                sliceRelatedSparks = sparks.getOrDefault(emptyList())
            }
        }
    }

    private fun refreshInboxSuggestions(items: List<InboxItemViewDto>) {
        inboxSuggestionsJob?.cancel()
        val source = client
        val candidates = items.filter { it.state == "unprocessed" }
        inboxSuggestions.keys.retainAll(candidates.map { it.inboxId }.toSet())
        inboxSuggestionsJob = scope.launch {
            val suggestions = withContext(Dispatchers.IO) {
                candidates.mapNotNull { item ->
                    runCatching { source.suggestInboxTargetPage(item.inboxId) }.getOrNull()?.let {
                        item.inboxId to it
                    }
                }.toMap()
            }
            if (source !== client) return@launch
            inboxSuggestions.clear()
            inboxSuggestions.putAll(suggestions)
        }
    }

    fun startWeaknessBriefing(scopeType: String, scopeKey: String, title: String) {
        cancelAndCloseWeaknessBriefing()
        val requestId = briefingRequestId
        val source = client
        val language = effectiveAiLanguageCode
        weaknessBriefing = WeaknessBriefingState(scopeType, scopeKey, title, isStreaming = true)
        val listener = object : HaloStreamListener {
            override fun onDelta(chunk: String) {
                scope.launch {
                    val current = weaknessBriefing ?: return@launch
                    if (requestId == briefingRequestId && current.isStreaming) {
                        weaknessBriefing = current.copy(markdown = current.markdown + chunk)
                    }
                }
            }

            override fun onComplete(fullMarkdown: String, halo: HaloAnnotationDto?) {
                scope.launch {
                    if (requestId != briefingRequestId) return@launch
                    briefingCancelHandle = null
                    weaknessBriefing = weaknessBriefing?.copy(
                        isStreaming = false, markdown = fullMarkdown, citations = halo?.citations.orEmpty(),
                    )
                }
            }

            override fun onError(code: String, message: String) {
                scope.launch {
                    if (requestId != briefingRequestId) return@launch
                    briefingCancelHandle = null
                    weaknessBriefing = weaknessBriefing?.copy(
                        isStreaming = false,
                        errorMessage = if (code == "PRIVACY_BLOCKED") strings.privateBlockError else message,
                    )
                }
            }
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    source.streamWeaknessBriefing(scopeType, scopeKey, outputLanguageHint = language, listener = listener)
                }
            }.onSuccess { handle ->
                if (requestId == briefingRequestId && weaknessBriefing?.isStreaming == true) {
                    briefingCancelHandle = handle
                } else {
                    handle.cancel()
                }
            }.onFailure { error ->
                val code = if (isPrivacyBlocked(error)) "PRIVACY_BLOCKED" else "ROUTER_ERROR"
                listener.onError(code, learningErrorMessage(error))
            }
        }
    }

    fun cancelAndCloseWeaknessBriefing() {
        briefingRequestId++
        briefingCancelHandle?.cancel()
        briefingCancelHandle = null
        weaknessBriefing = null
    }

    fun saveWeaknessBriefingAsSubDocument() {
        val briefing = weaknessBriefing ?: return
        if (briefing.isStreaming || briefing.isSaving || briefing.savedDocId != null ||
            briefing.errorMessage != null || briefing.markdown.isBlank()
        ) return
        val targetPageId = if (briefing.scopeType == "page") {
            briefing.scopeKey
        } else {
            activePage?.meta?.pageId ?: learningInsights?.weakestPages?.firstOrNull()?.pageId
        }
        if (targetPageId.isNullOrBlank()) {
            showToast(strings.recentNotesEmpty)
            return
        }
        val source = client
        val requestId = briefingRequestId
        weaknessBriefing = briefing.copy(isSaving = true)
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    source.createPageDocument(targetPageId, briefing.title, briefing.markdown)
                }
            }
            if (source !== client) return@launch
            if (requestId == briefingRequestId) {
                weaknessBriefing = weaknessBriefing?.copy(
                    isSaving = false, savedDocId = result.getOrNull()?.docId,
                )
            }
            result.onSuccess {
                refreshPageListOnly()
                reloadCurrentPageInPlace(targetPageId)
                showToast(strings.savedAsSubDocumentToast)
                scheduleAutoSync(isCapture = false)
            }.onFailure { showToast("${strings.saveFailedPrefix}${it.message}") }
        }
    }

    fun syncVaultEmbeddings() {
        if (isSyncingEmbeddings || settingsState.hasUnsavedChangesAffectingEmbeddingSync) return
        val source = client
        isSyncingEmbeddings = true
        lastEmbeddingReport = null
        settingsState.lastEmbeddingError = null
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { source.syncVaultEmbeddings() } }
            if (source !== client) return@launch
            isSyncingEmbeddings = false
            result.onSuccess {
                lastEmbeddingReport = it
                showToast(strings.embeddingSyncedToast)
            }.onFailure {
                val message = learningErrorMessage(it)
                settingsState.lastEmbeddingError = message
                showToast(message)
            }
        }
    }

    private fun isPrivacyBlocked(error: Throwable): Boolean =
        error::class.simpleName == "PrivacyBlocked" ||
            error.message?.contains("PrivacyBlocked", ignoreCase = true) == true ||
            error.message?.contains("#private", ignoreCase = true) == true

    private fun learningErrorMessage(error: Throwable): String =
        if (isPrivacyBlocked(error)) strings.privateBlockError else error.message ?: strings.requestFailed

    fun jumpToCardAnchor(card: ReviewCardViewDto) {
        recordCardVisit(card.cardId, card.pageId)
        activeSlicePreviewCard = null
        selectedTab = NavTab.Notes
        openPage(card.pageId, targetHaloId = card.anchorHaloId)
    }

    fun dispose() {
        pdfWorkflowState.dispose()
        flushPendingDraftsBlocking()
        closeCrystalBubble()
        cancelAndCloseWeaknessBriefing()
        searchJob?.cancel()
        searchJob = null
        scope.cancel()
        stopInboxAudioPlayback()
        bodySaveJob?.cancel()
        titleSaveJob?.cancel()
        periodicFlushJob?.cancel()
        lanObserverJob?.cancel()
        autoSyncJob?.cancel()
        networkObserverDispose?.invoke()
        networkObserverDispose = null
        setLanMulticastLock(false)
        runCatching { client.stopLanP2p() }
    }
}
