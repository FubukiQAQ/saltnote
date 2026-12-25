package com.saltnote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.ui.components.CardMaterialDetailDialog
import com.saltnote.ui.components.CardMaterialSourcePickerDialog
import com.saltnote.ui.components.LocalInboxFallbackResolver
import com.saltnote.ui.components.LocalOnOpenImageLightbox
import com.saltnote.ui.components.LocalOnOpenMaterial
import com.saltnote.ui.components.PdfSourcePreviewDialog
import com.saltnote.ui.components.PdfWorkflowView
import com.saltnote.ui.components.StandaloneMaterialBacklinksDialog
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.LocalSyncVersion
import com.saltnote.ui.components.LocalVaultPath
import com.saltnote.ui.components.AddScopeToGoalDialog
import com.saltnote.ui.components.GoalConflictResolutionDialog
import com.saltnote.ui.components.SaltCommandPaletteDialog
import com.saltnote.ui.components.StudyGoalEditorDialog
import com.saltnote.ui.components.TodayStudyPlanCard
import com.saltnote.ui.components.WeekPlanPreviewDialog
import com.saltnote.ui.components.SaltCompactSurface
import com.saltnote.ui.components.SaltCrystalLogo
import com.saltnote.ui.components.SaltEnergySurface
import com.saltnote.ui.components.SaltFloatingPill
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltKeycapHint
import com.saltnote.ui.components.SaltLuminousOrb
import com.saltnote.ui.components.SaltShortcutCheatsheetDialog
import com.saltnote.ui.components.SaltSpectrumAccentBar
import com.saltnote.ui.components.WeaknessBriefingDialog
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.platform.PlatformInboxCameraCaptureDialog
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.platform.isMacOsPlatform
import com.saltnote.ui.platform.pickVaultDirectory
import com.saltnote.ui.platform.rememberPlatformSystemDarkTheme
import com.saltnote.ui.screens.FragmentHubScreen
import com.saltnote.ui.screens.FsrsReviewScreen
import com.saltnote.ui.screens.InboxImageLightboxDialog
import com.saltnote.ui.screens.NewPageDialog
import com.saltnote.ui.screens.NotesWorkspaceScreen
import com.saltnote.ui.screens.QuickCaptureActionSheet
import com.saltnote.ui.screens.QuickTextCaptureDialog
import com.saltnote.ui.screens.QuickVoiceCaptureDialog
import com.saltnote.ui.screens.SettingsScreen
import com.saltnote.ui.screens.SyncScreen
import com.saltnote.ui.screens.VaultSwitchUnsavedDialog
import com.saltnote.ui.screens.WelcomeHomeScreen
import com.saltnote.ui.screens.ExamWorkspace
import com.saltnote.ui.screens.FullBackupDialog
import com.saltnote.ui.screens.MistakesDialog
import com.saltnote.ui.screens.PdfReaderScreen
import com.saltnote.ui.screens.RecallWorkspace
import com.saltnote.ui.screens.SaltAtlasScreen
import com.saltnote.ui.screens.StandaloneRecoveryDialog
import com.saltnote.ui.screens.TrashDialog
import com.saltnote.ui.screens.VaultCheckAndDiagnosticsDialog
import com.saltnote.ui.screens.VersionHistoryDialog
import com.saltnote.ui.state.MaterialStudyWorkspace
import com.saltnote.ui.state.AutoSyncStateKind
import com.saltnote.ui.state.DesktopSidebarMode
import com.saltnote.ui.state.EditorViewMode
import com.saltnote.ui.state.LaunchRoute
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.formatPlatformShortcut
import com.saltnote.ui.state.persistentSidebarWidthDp
import com.saltnote.ui.state.resolveDesktopSidebarMode
import com.saltnote.ui.state.resolveNavigationForWidthChange
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.AppearanceMode
import com.saltnote.ui.theme.ReadingFace
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltExtendedColors
import com.saltnote.ui.theme.SaltMotion
import com.saltnote.ui.theme.SaltNoteTheme
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaltNoteApp(
    state: SaltAppState,
    windowDecorator: (@Composable (content: @Composable () -> Unit) -> Unit)? = null,
) {
    val strings = state.strings
    val systemDark = rememberPlatformSystemDarkTheme()
    LaunchedEffect(systemDark) {
        state.updateSystemDarkTheme(systemDark)
    }

    CompositionLocalProvider(
        LocalSaltStrings provides strings,
        LocalVaultPath provides state.client.vaultPath,
        LocalSyncVersion provides state.syncUiVersion,
        LocalInboxFallbackResolver provides { rel -> state.findInboxThumbFallback(rel) },
        LocalOnOpenImageLightbox provides { rel, cap -> state.lightboxImageRequest = rel to cap },
        LocalOnOpenMaterial provides state::openMaterialLink,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val windowWidthDp = maxWidth.value
            val windowTier = resolveWindowTier(windowWidthDp)
            val isCompact = windowTier == WindowTier.Compact
            val isWideScreen = !isCompact
            val resolvedDark = state.resolveDarkTheme(systemDark)

            SaltNoteTheme(
                darkTheme = resolvedDark,
                readingFace = state.appearancePrefs.reading,
                compactTypography = isCompact,
            ) {
                val snackbarHostState = remember { SnackbarHostState() }

                LaunchedEffect(state.snackbarMessage) {
                    val msg = state.snackbarMessage
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                        state.clearToast()
                    }
                }

                var previousCompact by remember { mutableStateOf(isCompact) }
                LaunchedEffect(windowTier, state.selectedTab) {
                    if (!state.initialTabResolved) {
                        if (state.selectedTab != NavTab.Settings) {
                            state.selectedTab = NavTab.Home
                            state.lastBaseTab = NavTab.Home
                        }
                        state.initialTabResolved = true
                    } else {
                        val decision = resolveNavigationForWidthChange(
                            selectedTab = state.selectedTab,
                            lastBaseTab = state.lastBaseTab,
                            wasCompact = previousCompact,
                            nowCompact = isCompact,
                            showCompactSyncModal = state.showCompactSyncModal,
                            restoreSyncOnWiden = state.restoreSyncOnWiden,
                        )
                        if (decision.selectedTab != state.selectedTab) {
                            state.selectedTab = decision.selectedTab
                        }
                        state.showCompactSyncModal = decision.showCompactSyncModal
                        state.restoreSyncOnWiden = decision.restoreSyncOnWiden
                    }
                    previousCompact = isCompact
                }

                LaunchedEffect(state.pendingLaunchRoute) {
                    if (state.pendingLaunchRoute != LaunchRoute.None) {
                        state.applyLaunchRoute(state.pendingLaunchRoute)
                    }
                }

                val sidebarMode = resolveDesktopSidebarMode(windowWidthDp, state.userSidebarExpandedOverride)

                var shellCompactBottomInset by remember { mutableStateOf(0.dp) }
                val rootAppContent: @Composable () -> Unit = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type != KeyEventType.KeyDown) {
                                return@onPreviewKeyEvent false
                            }
                            if (state.isClosedBookExamActive) {
                                val primaryMod = keyEvent.isCtrlPressed || keyEvent.isMetaPressed
                                if (primaryMod && keyEvent.key in setOf(
                                        Key.K, Key.F, Key.N, Key.E, Key.B, Key.I,
                                        Key.One, Key.Two, Key.Three, Key.Four, Key.Slash,
                                    )
                                ) {
                                    state.notifyMessage(strings.v10RcStrings.exam.closedBookBlockedToast)
                                    return@onPreviewKeyEvent true
                                }
                                return@onPreviewKeyEvent false
                            }
                            if (state.materialStudyState.workspace != null) {
                                return@onPreviewKeyEvent false
                            }
                            val primaryMod = keyEvent.isCtrlPressed || keyEvent.isMetaPressed
                            when {
                                primaryMod && keyEvent.key == Key.K -> {
                                    state.showCommandPalette = !state.showCommandPalette
                                    true
                                }
                                primaryMod && keyEvent.key == Key.Slash -> {
                                    state.showShortcutCheatsheet = !state.showShortcutCheatsheet
                                    true
                                }
                                primaryMod && keyEvent.key == Key.N -> {
                                    state.showGlobalNewPageDialog = true
                                    true
                                }
                                primaryMod && keyEvent.key == Key.One -> {
                                    state.navigateToTab(NavTab.Home, isCompact = isCompact)
                                    true
                                }
                                primaryMod && keyEvent.key == Key.Two -> {
                                    state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                                    true
                                }
                                primaryMod && keyEvent.key == Key.Three -> {
                                    state.navigateToTab(NavTab.Review, isCompact = isCompact)
                                    true
                                }
                                primaryMod && keyEvent.key == Key.Four -> {
                                    state.navigateToTab(NavTab.Hub, isCompact = isCompact)
                                    true
                                }
                                primaryMod && keyEvent.key == Key.Backslash -> {
                                    state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                                    state.toggleVaultSidebarInNotes(isMedium = windowTier == WindowTier.Medium)
                                    true
                                }
                                primaryMod && keyEvent.key == Key.B -> {
                                    state.toggleGlobalSidebar(windowWidthDp)
                                    true
                                }
                                primaryMod && keyEvent.isShiftPressed && keyEvent.key == Key.I -> {
                                    state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                                    state.toggleSaltTrayInNotes(isMedium = windowTier == WindowTier.Medium)
                                    true
                                }
                                primaryMod && keyEvent.key == Key.E -> {
                                    state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                                    state.selectEditorMode(
                                        if (state.editorMode == EditorViewMode.Canvas) {
                                            EditorViewMode.Document
                                        } else {
                                            EditorViewMode.Canvas
                                        },
                                    )
                                    true
                                }
                                keyEvent.key == Key.Escape -> {
                                    when {
                                        state.showCommandPalette -> {
                                            state.showCommandPalette = false
                                            true
                                        }
                                        state.showShortcutCheatsheet -> {
                                            state.showShortcutCheatsheet = false
                                            true
                                        }
                                        sidebarMode == DesktopSidebarMode.ExpandedOverlay -> {
                                            state.userSidebarExpandedOverride = false
                                            state.isNavRailCollapsed = true
                                            true
                                        }
                                        state.isImmersiveEditorMode -> {
                                            state.isCanvasFocusMode = false
                                            state.isDocumentLargeScreenMode = false
                                            true
                                        }
                                        else -> false
                                    }
                                }
                                else -> false
                            }
                        },
                ) {
                    SaltNavigationShell(
                        state = state,
                        windowTier = windowTier,
                        windowWidthDp = windowWidthDp,
                        sidebarMode = sidebarMode,
                        isCompact = isCompact,
                        isWideScreen = isWideScreen,
                        resolvedDark = resolvedDark,
                        onCompactBottomBarInsetChanged = { shellCompactBottomInset = it },
                    )

                val allowGlobalModals = !state.isClosedBookExamActive

                if (allowGlobalModals && state.showCommandPalette) {
                    SaltCommandPaletteDialog(
                        state = state,
                        windowWidthDp = windowWidthDp,
                        windowTier = windowTier,
                        isCompact = isCompact,
                        onNewNote = { state.showGlobalNewPageDialog = true },
                        onDismiss = { state.showCommandPalette = false },
                    )
                }

                if (allowGlobalModals && state.showShortcutCheatsheet) {
                    SaltShortcutCheatsheetDialog(
                        onDismiss = { state.showShortcutCheatsheet = false },
                    )
                }

                if (allowGlobalModals && state.showMobileCaptureSheet) {
                    QuickCaptureActionSheet(
                        onPhoto = {
                            state.showMobileCaptureSheet = false
                            state.showCameraCaptureModal = true
                        },
                        onVoice = {
                            state.showMobileCaptureSheet = false
                            state.showVoiceCaptureModal = true
                        },
                        onQuickText = {
                            state.showMobileCaptureSheet = false
                            state.showQuickTextCaptureModal = true
                        },
                        onNewNote = {
                            state.showMobileCaptureSheet = false
                            state.showGlobalNewPageDialog = true
                        },
                        onDismiss = { state.showMobileCaptureSheet = false },
                    )
                }

                if (allowGlobalModals && state.showGlobalNewPageDialog) {
                    NewPageDialog(
                        isCompact = isCompact,
                        onDismiss = { state.showGlobalNewPageDialog = false },
                        onCreate = { title, mode, isPrivate, tags ->
                            state.showGlobalNewPageDialog = false
                            state.createNewPage(title, mode, isPrivate, tags, switchToNotesTab = true)
                        },
                    )
                }

                MaterialStudyHost(state, compact = isCompact)

                if (allowGlobalModals && state.showCompactSyncModal) {
                    CompactModalSheetDialog(
                        title = strings.syncTitle,
                        onDismiss = state::dismissCompactSyncModal,
                    ) {
                        SyncScreen(state = state)
                    }
                }

                if (allowGlobalModals) {
                    state.pendingVaultSwitchPath?.let { path ->
                        val isSaving = state.settingsState.isSavingAi || state.settingsState.isSavingIntelligence
                        VaultSwitchUnsavedDialog(
                            targetPath = path,
                            isSaving = isSaving,
                            onSaveAndSwitch = state::confirmVaultSwitchSaveAndProceed,
                            onDiscardAndSwitch = state::confirmVaultSwitchDiscardAndProceed,
                            onCancel = state::cancelPendingVaultSwitch,
                        )
                    }
                }

                if (allowGlobalModals && state.showCameraCaptureModal) {
                    PlatformInboxCameraCaptureDialog(
                        onCaptured = { primaryWebp, thumbWebp, isPrivate, noteText ->
                            state.showCameraCaptureModal = false
                            state.captureInboxPhoto(primaryWebp, thumbWebp, isPrivate, noteText)
                        },
                        onDismiss = { state.showCameraCaptureModal = false },
                    )
                }

                if (allowGlobalModals && state.showVoiceCaptureModal) {
                    QuickVoiceCaptureDialog(
                        onCaptured = { clip, isPrivate, noteText ->
                            state.showVoiceCaptureModal = false
                            state.captureInboxVoice(clip, isPrivate, noteText)
                        },
                        onDismiss = { state.showVoiceCaptureModal = false },
                    )
                }

                if (allowGlobalModals && state.showQuickTextCaptureModal) {
                    QuickTextCaptureDialog(
                        onCaptured = { text, isPrivate ->
                            state.showQuickTextCaptureModal = false
                            state.captureInboxText(text, isPrivate)
                        },
                        onDismiss = { state.showQuickTextCaptureModal = false },
                    )
                }

                if (allowGlobalModals) {
                    state.weaknessBriefing?.let { briefing ->
                        WeaknessBriefingDialog(
                            briefing = briefing,
                            onOpenCitation = { pageId ->
                                state.cancelAndCloseWeaknessBriefing()
                                state.openPage(pageId)
                            },
                            onSaveAsSubDoc = state::saveWeaknessBriefingAsSubDocument,
                            onCloseAndCancel = state::cancelAndCloseWeaknessBriefing,
                        )
                    }
                }

                if (allowGlobalModals && state.showOnboarding) {
                    ZeroConfigOnboardingDialog(
                        vaultPath = state.client.vaultPath,
                        onStart = { state.showOnboarding = false },
                        onTryDemo = { state.loadDemoVaultExperience() },
                        onChangeVault = {
                            pickVaultDirectory(
                                initialPath = state.client.vaultPath,
                                strings = strings,
                                onPicked = { picked ->
                                    state.requestSwitchVaultDirectory(picked)
                                    state.showOnboarding = false
                                },
                                onMessage = { msg -> state.notifyMessage(msg) },
                            )
                        },
                    )
                }

                if (allowGlobalModals && state.showGoalEditorDialog) {
                    val prefill = state.prefillGoalDraft
                    StudyGoalEditorDialog(
                        state = state,
                        existing = state.editingGoalDraft,
                        prefillTitle = prefill?.first,
                        prefillScopes = prefill?.second.orEmpty(),
                        onDismiss = {
                            state.showGoalEditorDialog = false
                            state.editingGoalDraft = null
                            state.prefillGoalDraft = null
                        },
                    )
                }
                if (allowGlobalModals) {
                    state.pendingAddScopeRequest?.let { req ->
                        AddScopeToGoalDialog(
                            state = state,
                            request = req,
                            onDismiss = { state.pendingAddScopeRequest = null },
                        )
                    }
                    state.studyPlanState.conflictGoal?.let { conflicted ->
                        GoalConflictResolutionDialog(
                            state = state,
                            goal = conflicted,
                            onDismiss = { state.studyPlanState.conflictGoal = null },
                        )
                    }
                }
                if (allowGlobalModals && state.showPlanDetailSheet) {
                    CompactModalSheetDialog(
                        title = strings.v10RcStrings.plan.todayPlanTitle,
                        onDismiss = { state.showPlanDetailSheet = false },
                    ) {
                        androidx.compose.foundation.layout.Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            TodayStudyPlanCard(state = state)
                        }
                    }
                }
                if (allowGlobalModals && state.showWeekPlanDialog) {
                    WeekPlanPreviewDialog(
                        state = state,
                        onDismiss = { state.showWeekPlanDialog = false },
                    )
                }
                if (allowGlobalModals && state.showMistakesDialog) {
                    MistakesDialog(
                        state = state,
                        onDismiss = { state.showMistakesDialog = false },
                    )
                }
                if (allowGlobalModals && state.showTrashDialog) {
                    TrashDialog(
                        state = state,
                        onDismiss = { state.showTrashDialog = false },
                    )
                }
                if (allowGlobalModals && state.showVersionHistoryDialog) {
                    VersionHistoryDialog(
                        state = state,
                        onDismiss = { state.showVersionHistoryDialog = false },
                    )
                }
                if (allowGlobalModals && state.showFullBackupDialog) {
                    FullBackupDialog(
                        state = state,
                        onDismiss = { state.showFullBackupDialog = false },
                    )
                }
                if (allowGlobalModals && state.showRecoveryWizardDialog) {
                    StandaloneRecoveryDialog(
                        state = state,
                        onDismiss = { state.showRecoveryWizardDialog = false },
                    )
                }
                if (allowGlobalModals && (state.showVaultCheckDialog || state.showDiagnosticsDialog)) {
                    VaultCheckAndDiagnosticsDialog(
                        state = state,
                        onDismiss = {
                            state.showVaultCheckDialog = false
                            state.showDiagnosticsDialog = false
                        },
                    )
                }

                if (allowGlobalModals) {
                    state.lightboxImageRequest?.let { req ->
                        InboxImageLightboxDialog(
                            vaultPath = state.client.vaultPath,
                            relPath = req.first,
                            caption = req.second,
                            onDismiss = { state.lightboxImageRequest = null },
                        )
                    }
                }

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(
                            bottom = if (state.materialStudyState.workspace == null) {
                                shellCompactBottomInset
                            } else {
                                0.dp
                            },
                        ),
                )
            }
        }
                if (windowDecorator != null) {
                    windowDecorator { rootAppContent() }
                } else {
                    rootAppContent()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SaltNavigationShell(
    state: SaltAppState,
    windowTier: WindowTier,
    windowWidthDp: Float,
    sidebarMode: DesktopSidebarMode,
    isCompact: Boolean,
    isWideScreen: Boolean,
    resolvedDark: Boolean,
    onCompactBottomBarInsetChanged: (androidx.compose.ui.unit.Dp) -> Unit,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    val density = LocalDensity.current
    val unprocessedInboxCount = state.inboxItems.count { it.state == "unprocessed" }
    val showCompactTopAndBottomChrome = isCompact &&
        !state.isImmersiveEditorMode &&
        state.selectedTab != NavTab.Settings
    var measuredCompactBottomBarHeight by remember { mutableStateOf(0.dp) }
    val compactBottomBarInset = if (showCompactTopAndBottomChrome) measuredCompactBottomBarHeight else 0.dp

    LaunchedEffect(showCompactTopAndBottomChrome) {
        if (!showCompactTopAndBottomChrome) {
            measuredCompactBottomBarHeight = 0.dp
        }
    }
    LaunchedEffect(compactBottomBarInset) {
        onCompactBottomBarInsetChanged(compactBottomBarInset)
    }

    Scaffold(
        modifier = Modifier.semantics {
            if (state.materialStudyState.workspace != null) hideFromAccessibility()
        },
        containerColor = colors.paper,
        topBar = {
            if (showCompactTopAndBottomChrome) {
                CompactShellTopBar(
                    state = state,
                    resolvedDark = resolvedDark,
                )
            }
        },
    ) { innerPadding ->
        val showDesktopNav = isWideScreen && !state.isImmersiveEditorMode
        val isFullBleedCanvas = isWideScreen &&
            state.selectedTab == NavTab.Notes &&
            state.editorMode == EditorViewMode.Canvas &&
            state.activePage != null
        val targetRailInset = if (showDesktopNav) persistentSidebarWidthDp(sidebarMode).dp else 0.dp
        val railInset by animateDpAsState(
            targetValue = targetRailInset,
            animationSpec = tween(SaltMotion.PanelDurationMs, easing = SaltMotion.EmphasizedDecelerate),
        )

        val contentPadding = when {
            isCompact && state.selectedTab == NavTab.Settings -> Modifier.safeDrawingPadding()
            isCompact && state.isImmersiveEditorMode -> Modifier.padding(innerPadding)
            isCompact -> Modifier.padding(top = innerPadding.calculateTopPadding())
            else -> Modifier.padding(innerPadding)
        }

        Box(modifier = Modifier.fillMaxSize().then(contentPadding)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = if (isFullBleedCanvas) 0.dp else railInset),
            ) {
                CompositionLocalProvider(LocalSaltCompactBottomBarInset provides compactBottomBarInset) {
                    if (state.selectedTab == NavTab.Settings) {
                        SettingsScreen(
                            state = state,
                            isCompact = isCompact,
                            onExitSettings = state::closeSettings,
                        )
                    } else if (isCompact) {
                        when (state.selectedTab) {
                            NavTab.Home, NavTab.Sync ->
                                WelcomeHomeScreen(state = state, isWideScreen = false)
                            NavTab.Hub ->
                                FragmentHubScreen(state = state, isWideScreen = false)
                            NavTab.Notes ->
                                NotesWorkspaceScreen(state = state, windowTier = windowTier)
                            NavTab.Review ->
                                FsrsReviewScreen(state = state, isCompact = true)
                            NavTab.Settings -> Unit
                        }
                    } else {
                        when (state.selectedTab) {
                            NavTab.Home -> WelcomeHomeScreen(state = state, isWideScreen = true)
                            NavTab.Hub -> FragmentHubScreen(state = state, isWideScreen = true)
                            NavTab.Notes -> NotesWorkspaceScreen(
                                state = state,
                                windowTier = windowTier,
                                externalHeaderStartInset = if (isFullBleedCanvas) railInset else 0.dp,
                                externalLeftInset = if (isFullBleedCanvas) railInset else 0.dp,
                            )
                            NavTab.Review -> FsrsReviewScreen(state = state, isCompact = false)
                            NavTab.Sync -> SyncScreen(state = state)
                            NavTab.Settings -> Unit
                        }
                    }
                }
            }

            if (showCompactTopAndBottomChrome) {
                CompactShellBottomBar(
                    state = state,
                    dueCount = state.dueCards.size,
                    unprocessedInboxCount = unprocessedInboxCount,
                    onSelectTab = { state.navigateToTab(it, isCompact = true) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onSizeChanged { size ->
                            measuredCompactBottomBarHeight = with(density) { size.height.toDp() }
                        },
                )
            }

            if (showDesktopNav) {
                if (sidebarMode == DesktopSidebarMode.ExpandedOverlay) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = if (resolvedDark) 0.42f else 0.16f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                state.userSidebarExpandedOverride = false
                                state.isNavRailCollapsed = true
                            },
                    )
                }

                val isExpandedSidebar = sidebarMode == DesktopSidebarMode.ExpandedPersistent ||
                    sidebarMode == DesktopSidebarMode.ExpandedOverlay
                DesktopShellSidebar(
                    state = state,
                    expanded = isExpandedSidebar,
                    isOverlay = sidebarMode == DesktopSidebarMode.ExpandedOverlay,
                    resolvedDark = resolvedDark,
                    dueCount = state.dueCards.size,
                    unprocessedInboxCount = unprocessedInboxCount,
                    onToggleExpand = { state.toggleGlobalSidebar(windowWidthDp) },
                    onSelectTab = { tab ->
                        state.navigateToTab(tab, isCompact = false)
                        if (sidebarMode == DesktopSidebarMode.ExpandedOverlay) {
                            state.userSidebarExpandedOverride = false
                            state.isNavRailCollapsed = true
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun CompactShellTopBar(
    state: SaltAppState,
    resolvedDark: Boolean,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    var appearanceMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.paper)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(SaltContours.Control)
                    .clickable(role = Role.Button) { appearanceMenuExpanded = true }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.selectedTab == NavTab.Home) {
                    SaltCrystalLogo(size = 24.dp)
                    Text(
                        text = "SaltNote",
                        style = SaltTheme.textStyles.brand,
                        color = colors.title,
                        maxLines = 1,
                    )
                } else {
                    Text(
                        text = navTabLabel(state.selectedTab, strings),
                        style = SaltTheme.textStyles.uiTitle,
                        color = colors.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(
                onClick = { state.showCommandPalette = true },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = strings.searchPlaceholder,
                    tint = colors.secondary,
                    modifier = Modifier.size(20.dp),
                )
            }

            IconButton(
                onClick = { state.showMobileCaptureSheet = true },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = strings.quickCaptureTitle,
                    tint = colors.primary,
                    modifier = Modifier.size(22.dp),
                )
            }

            IconButton(
                onClick = { state.navigateToTab(NavTab.Sync, isCompact = true) },
                modifier = Modifier.size(44.dp),
            ) {
                val deferredCount = state.lastSyncReport?.deferredAssets ?: 0
                val syncTint = if (state.autoSyncStatus.kind == AutoSyncStateKind.Syncing) {
                    colors.primary
                } else {
                    colors.secondary
                }
                if (state.isMeteredNetwork || deferredCount > 0) {
                    BadgedBox(
                        badge = { NavStatusBadge(colors.energyAmber, deferredCount.takeIf { it > 0 }) },
                    ) {
                        Icon(
                            imageVector = if (state.isMeteredNetwork) {
                                Icons.Rounded.SignalCellularAlt
                            } else {
                                Icons.Rounded.CloudSync
                            },
                            contentDescription = strings.navSync,
                            tint = syncTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else {
                    Icon(
                        Icons.Rounded.CloudSync,
                        contentDescription = strings.navSync,
                        tint = syncTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Box {
                IconButton(
                    onClick = { appearanceMenuExpanded = true },
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = strings.moreActionsDesc,
                        tint = colors.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = appearanceMenuExpanded,
                    onDismissRequest = { appearanceMenuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (resolvedDark) v4.appearanceSwitchToLight else v4.appearanceSwitchToDark,
                                style = SaltTheme.textStyles.uiBody,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                if (resolvedDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            appearanceMenuExpanded = false
                            state.toggleAppearance()
                        },
                    )
                    if (state.appearancePrefs.mode != AppearanceMode.System) {
                        DropdownMenuItem(
                            text = { Text(v4.appearanceResetToSystem, style = SaltTheme.textStyles.uiBody) },
                            onClick = {
                                appearanceMenuExpanded = false
                                state.resetAppearanceToSystem()
                            },
                        )
                    }
                    SaltHairlineDivider()
                    DropdownMenuItem(
                        text = { Text("${v4.readingFaceTitle} · ${v4.readingFaceSans}", style = SaltTheme.textStyles.uiBody) },
                        trailingIcon = if (state.appearancePrefs.reading == ReadingFace.Sans) {
                            { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp), tint = colors.primary) }
                        } else null,
                        onClick = {
                            appearanceMenuExpanded = false
                            state.setReadingFace(ReadingFace.Sans)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("${v4.readingFaceTitle} · ${v4.readingFaceSerif}", style = SaltTheme.textStyles.uiBody) },
                        trailingIcon = if (state.appearancePrefs.reading == ReadingFace.Serif) {
                            { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp), tint = colors.primary) }
                        } else null,
                        onClick = {
                            appearanceMenuExpanded = false
                            state.setReadingFace(ReadingFace.Serif)
                        },
                    )
                    SaltHairlineDivider()
                    DropdownMenuItem(
                        text = { Text(strings.navSettings, style = SaltTheme.textStyles.uiBody) },
                        leadingIcon = { Icon(Icons.Rounded.Settings, null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            appearanceMenuExpanded = false
                            state.navigateToTab(NavTab.Settings, isCompact = true)
                        },
                    )
                }
            }
        }
        SaltHairlineDivider()
    }
}

@Composable
private fun CompactShellBottomBar(
    state: SaltAppState,
    dueCount: Int,
    unprocessedInboxCount: Int,
    onSelectTab: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    val primaryTabs = listOf(NavTab.Home, NavTab.Notes, NavTab.Hub, NavTab.Review)

    Surface(
        modifier = modifier,
        color = colors.dock,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            SaltHairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .selectableGroup()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                primaryTabs.forEach { tab ->
                    val label = navTabLabel(tab, strings)
                    val isSelected = state.selectedTab == tab
                    val badgeCount = when (tab) {
                        NavTab.Hub -> unprocessedInboxCount
                        NavTab.Review -> dueCount
                        else -> 0
                    }
                    val accessibleLabel = if (badgeCount > 0) {
                        v4.navHubPendingFormat.format(label, badgeCount)
                    } else {
                        label
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(SaltContours.Control)
                            .semantics(mergeDescendants = true) {
                                contentDescription = accessibleLabel
                                selected = isSelected
                            }
                            .selectable(
                                selected = isSelected,
                                role = Role.Tab,
                                onClick = { onSelectTab(tab) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(28.dp)
                                .height(2.dp)
                                .background(if (isSelected) colors.primary else Color.Transparent),
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            CompositionLocalProvider(
                                LocalContentColor provides if (isSelected) colors.onSelected else colors.secondary,
                            ) {
                                NavTabIcon(
                                    tab = tab,
                                    dueCount = dueCount,
                                    inboxUnprocessedCount = unprocessedInboxCount,
                                    isCompact = true,
                                    description = null,
                                )
                            }
                            Text(
                                text = label,
                                style = SaltTheme.textStyles.meta.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (isSelected) colors.onSelected else colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopShellSidebar(
    state: SaltAppState,
    expanded: Boolean,
    isOverlay: Boolean,
    resolvedDark: Boolean,
    dueCount: Int,
    unprocessedInboxCount: Int,
    onToggleExpand: () -> Unit,
    onSelectTab: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    val primaryTabs = listOf(NavTab.Home, NavTab.Notes, NavTab.Hub, NavTab.Review)
    val syncStatusEnergy = when (state.autoSyncStatus.kind) {
        AutoSyncStateKind.Synced -> colors.energyEmerald
        AutoSyncStateKind.Syncing -> colors.energyCobalt
        AutoSyncStateKind.PendingOffline -> colors.energyAmber
        AutoSyncStateKind.Error -> colors.energyCoral
        AutoSyncStateKind.Idle -> colors.energyMineral
    }
    val width = if (expanded) 224.dp else 72.dp
    val searchKey = formatPlatformShortcut("Ctrl+K", isMacOsPlatform())
    var appearanceMenuOpen by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.requiredWidth(width),
        color = colors.nav,
        tonalElevation = 0.dp,
        shadowElevation = if (isOverlay) 12.dp else 0.dp,
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = if (expanded) 12.dp else 8.dp, vertical = 14.dp),
                horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Brand + collapse/expand header
                if (expanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(SaltContours.Control)
                                .clickable(role = Role.Button) { onSelectTab(NavTab.Home) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SaltCrystalLogo(size = 24.dp)
                            Text(
                                text = "SaltNote",
                                style = SaltTheme.textStyles.brand,
                                color = colors.title,
                                maxLines = 1,
                            )
                        }
                        IconButton(
                            onClick = onToggleExpand,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.MenuOpen,
                                contentDescription = strings.toggleSidebarDesc,
                                tint = colors.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SaltCompactSurface(
                            onClick = { onSelectTab(NavTab.Home) },
                            shape = SaltContours.Control,
                            color = Color.Transparent,
                            modifier = Modifier.size(36.dp),
                        ) {
                            SaltCrystalLogo(
                                size = 28.dp,
                                modifier = Modifier.semantics { contentDescription = "SaltNote" },
                            )
                        }
                        IconButton(
                            onClick = onToggleExpand,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Menu,
                                contentDescription = strings.toggleSidebarDesc,
                                tint = colors.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Search bar / button
                if (expanded) {
                    Surface(
                        onClick = { state.showCommandPalette = true },
                        modifier = Modifier.fillMaxWidth().height(36.dp),
                        shape = SaltContours.Control,
                        color = colors.paper,
                        border = BorderStroke(1.dp, colors.border),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Search,
                                contentDescription = null,
                                tint = colors.tertiary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = strings.searchPlaceholder,
                                style = SaltTheme.textStyles.uiBody,
                                color = colors.tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isDesktopPlatform()) {
                                SaltKeycapHint(keys = searchKey)
                            }
                        }
                    }
                } else {
                    IconButton(
                        onClick = { state.showCommandPalette = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = strings.searchPlaceholder,
                            tint = colors.secondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // 4 Primary Navigation Items: Today / Notes / Hub / Review
                Column(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    primaryTabs.forEach { tab ->
                        val label = navTabLabel(tab, strings)
                        val count = when (tab) {
                            NavTab.Hub -> unprocessedInboxCount
                            NavTab.Review -> dueCount
                            else -> 0
                        }
                        DesktopNavRowItem(
                            expanded = expanded,
                            selected = state.selectedTab == tab,
                            label = label,
                            badgeCount = count,
                            onClick = { onSelectTab(tab) },
                            icon = {
                                NavTabIcon(
                                    tab = tab,
                                    dueCount = dueCount,
                                    inboxUnprocessedCount = unprocessedInboxCount,
                                    isCompact = false,
                                    description = null,
                                )
                            },
                        )
                    }
                }

                Spacer(Modifier.weight(1f))
                SaltHairlineDivider()
                Spacer(Modifier.height(4.dp))

                // Bottom utilities: Sync, Trash, Settings, Appearance
                DesktopNavRowItem(
                    expanded = expanded,
                    selected = state.selectedTab == NavTab.Sync,
                    label = strings.navSync,
                    badgeCount = 0,
                    onClick = { onSelectTab(NavTab.Sync) },
                    icon = {
                        Box {
                            Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(19.dp))
                            SaltLuminousOrb(
                                color = syncStatusEnergy.core,
                                luminousColor = syncStatusEnergy.luminous,
                                pulsing = state.autoSyncStatus.kind == AutoSyncStateKind.Syncing,
                                size = 8.dp,
                                modifier = Modifier.align(Alignment.TopEnd),
                            )
                        }
                    },
                )

                if (expanded) {
                    DesktopNavRowItem(
                        expanded = true,
                        selected = false,
                        label = strings.v10RcStrings.recovery.trashTitle,
                        badgeCount = 0,
                        onClick = { state.openTrashViewer() },
                        icon = {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(19.dp))
                        },
                    )
                }

                DesktopNavRowItem(
                    expanded = expanded,
                    selected = state.selectedTab == NavTab.Settings,
                    label = strings.navSettings,
                    badgeCount = 0,
                    onClick = { onSelectTab(NavTab.Settings) },
                    icon = {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(19.dp))
                    },
                )

                // Appearance toggle with explicit target-mode description & reset-to-system menu
                val toggleDesc = if (resolvedDark) v4.appearanceSwitchToLight else v4.appearanceSwitchToDark
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (expanded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Surface(
                                onClick = { state.toggleAppearance() },
                                modifier = Modifier.weight(1f).height(38.dp),
                                shape = SaltContours.Control,
                                color = Color.Transparent,
                                contentColor = colors.secondary,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .semantics { contentDescription = toggleDesc }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = if (resolvedDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = if (resolvedDark) v4.appearanceLight else v4.appearanceDark,
                                        style = SaltTheme.textStyles.uiBody,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (state.appearancePrefs.mode != AppearanceMode.System) {
                                IconButton(
                                    onClick = { appearanceMenuOpen = true },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.MoreVert,
                                        contentDescription = v4.appearanceResetToSystem,
                                        tint = colors.tertiary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        IconButton(
                            onClick = { state.toggleAppearance() },
                            modifier = Modifier.size(40.dp).align(Alignment.Center),
                        ) {
                            Icon(
                                imageVector = if (resolvedDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = toggleDesc,
                                tint = colors.secondary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = appearanceMenuOpen,
                        onDismissRequest = { appearanceMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(v4.appearanceResetToSystem, style = SaltTheme.textStyles.uiBody) },
                            onClick = {
                                appearanceMenuOpen = false
                                state.resetAppearanceToSystem()
                            },
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(colors.divider),
            )
        }
    }
}

@Composable
private fun DesktopNavRowItem(
    expanded: Boolean,
    selected: Boolean,
    label: String,
    badgeCount: Int,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val colors = SaltTheme.colors
    val v4 = LocalSaltStrings.current.v4Strings
    val containerColor = if (selected) colors.selected else Color.Transparent
    val contentColor = if (selected) colors.onSelected else colors.secondary
    val accessibleDesc = if (badgeCount > 0) v4.navHubPendingFormat.format(label, badgeCount) else label

    Surface(
        selected = selected,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                if (badgeCount > 0) contentDescription = accessibleDesc
                role = Role.Tab
                this.selected = selected
            },
        shape = SaltContours.Control,
        color = containerColor,
        contentColor = contentColor,
    ) {
        if (expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    icon()
                }
                Text(
                    text = label,
                    style = SaltTheme.textStyles.uiBody.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (badgeCount > 0) {
                    Surface(
                        shape = SaltContours.Micro,
                        color = if (selected) colors.paper else colors.subtle,
                        contentColor = if (selected) colors.onSelected else colors.secondary,
                    ) {
                        Text(
                            text = badgeCount.toString(),
                            style = SaltTheme.textStyles.meta.saltTabularNums(),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(Modifier.height(22.dp), contentAlignment = Alignment.Center) {
                    CompositionLocalProvider(LocalContentColor provides contentColor) {
                        icon()
                    }
                }
                Text(
                    text = label,
                    style = SaltTheme.textStyles.meta.copy(
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun MaterialStudyHost(state: SaltAppState, compact: Boolean) {
    val workflow = state.pdfWorkflowState
    when (val workspace = state.materialStudyState.workspace) {
        is MaterialStudyWorkspace.Reader -> {
            val reader = workspace.state
            key(reader) {
                PdfReaderScreen(
                    reader, onClose = state::closePdfReader,
                    onOpenExternal = { state.openMaterialWithOtherApp(reader.material) },
                    onRebind = state::rebindReaderMaterial,
                    onViewNewVersion = { state.retryPdfReader(viewNewVersion = true) },
                    onRetry = { state.retryPdfReader() },
                    onGenerate = state::generateFromPdfReader,
                    shortcutsEnabled = !workflow.isOpen && !workflow.sourcePreview.isOpen &&
                        state.activeCardDetail == null && state.pendingCardSourcePicker == null,
                    stylusOnlyMode = state.stylusOnlyMode,
                    onOpenBacklinkNote = state::openBacklinkNote,
                    onOpenBacklinkFlashcard = state::openBacklinkFlashcard,
                    onOpenBacklinkRecall = state::openBacklinkRecall,
                    onOpenAtlas = state::openAtlasFromReader,
                    onReviewCurrentPage = state::startCurrentReaderPageReview,
                    onStartRecall = { state.openRecallFromReader() },
                )
            }
        }
        is MaterialStudyWorkspace.Atlas -> {
            val atlas = workspace.state
            key(atlas) {
                SaltAtlasScreen(
                    state = atlas,
                    onClose = state::closeAtlas,
                    onOpenPage = state::openAtlasPageInReader,
                    onReviewScope = { ranges, label ->
                        state.startMaterialScopedReview(atlas.material, atlas.sourceHash, ranges, label)
                    },
                    onStartRecall = { ranges -> state.openRecallFromAtlas(ranges) },
                    onGenerateMaterials = { rangeText ->
                        state.pdfWorkflowState.open(atlas.material, initialPageRange = rangeText, readerSourceHash = atlas.sourceHash)
                    },
                    onOpenCardDetail = state::openAtlasCardDetail,
                    onAddToPlan = { ranges ->
                        state.requestAddScopeToGoal(
                            scopeItem = com.saltnote.bridge.StudyGoalScopeDto.Material(
                                materialId = atlas.material.material.materialId,
                                sourceHash = atlas.sourceHash,
                                ranges = ranges,
                            ),
                            defaultGoalTitle = atlas.material.material.title.ifBlank { atlas.material.material.fileName },
                            successToast = state.strings.v10RcStrings.plan.addedToPlanToast,
                        )
                    },
                    onOpenMistakes = { state.openMistakesViewer(atlas.material.material.materialId) },
                )
            }
        }
        is MaterialStudyWorkspace.Recall -> {
            val recall = workspace.state
            key(recall) {
                RecallWorkspace(
                    state = recall,
                    stylusOnlyMode = state.stylusOnlyMode,
                    onClose = state::closeRecall,
                    outputLanguageHint = state.activeAppLanguage.code,
                )
            }
        }
        is MaterialStudyWorkspace.Exam -> {
            val exam = workspace.state
            key(exam) {
                ExamWorkspace(
                    state = exam,
                    stylusOnlyMode = state.stylusOnlyMode,
                    outputLanguageHint = state.activeAppLanguage.code,
                    onClose = state::closeExamWorkspace,
                )
            }
        }
        null -> Unit
    }
    state.materialStudyState.standaloneBacklinks?.let { standalone ->
        StandaloneMaterialBacklinksDialog(
            material = standalone.material,
            state = standalone.state,
            onDismiss = state::closeMaterialBacklinks,
            onOpenNote = state::openBacklinkNote,
            onOpenFlashcard = state::openBacklinkFlashcard,
            onOpenPdfAtPage = { pageIdx, refId ->
                state.closeMaterialBacklinks()
                if (refId != null) {
                    state.openMaterialSourceRef(standalone.material.material.materialId, refId)
                } else if (standalone.material.material.kind == "pdf") {
                    state.openMaterial(standalone.material)
                    if (pageIdx != null) state.materialStudyState.reader?.jumpTo(pageIdx)
                } else {
                    state.openMaterialWithOtherApp(standalone.material)
                }
            },
        )
    }
    state.activeCardDetail?.let { detail ->
        CardMaterialDetailDialog(
            request = detail,
            client = state.client,
            onDismiss = { state.activeCardDetail = null },
            onOpenSource = { source -> state.openSelectedCardSource(detail.pageId, detail.cardId, source) },
            onReviewCard = { pageId, cardId -> state.startFocusedReviewFromCardDetail(pageId, cardId) },
            onSourcesAttached = { state.materialStudyState.invalidateBacklinks() },
        )
    }
    state.pendingCardSourcePicker?.let { picker ->
        CardMaterialSourcePickerDialog(
            request = picker,
            onDismiss = { state.pendingCardSourcePicker = null },
            onSelect = { source -> state.openSelectedCardSource(picker.pageId, picker.cardId, source) },
        )
    }
    PdfWorkflowView(workflow, compact = compact)
    PdfSourcePreviewDialog(
        workflow.sourcePreview, compact = compact, onClose = state::closeMaterialSource,
        onRebind = state::rebindPdfPreviewMaterial, onExpand = state::expandMaterialSource,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactModalSheetDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val strings = LocalSaltStrings.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = strings.close)
                        }
                    },
                )
                SaltHairlineDivider()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }
        }
    }
}

private fun navTabLabel(tab: NavTab, strings: SaltStrings): String = when (tab) {
    NavTab.Home -> strings.v4Strings.navToday
    NavTab.Hub -> strings.navInbox
    NavTab.Notes -> strings.navNotes
    NavTab.Review -> strings.navReview
    NavTab.Sync -> strings.navSync
    NavTab.Settings -> strings.navSettings
}

@Composable
private fun NavTabIcon(
    tab: NavTab,
    dueCount: Int,
    inboxUnprocessedCount: Int,
    isCompact: Boolean,
    description: String?,
) {
    val icon: ImageVector = when (tab) {
        NavTab.Home -> Icons.Rounded.Home
        NavTab.Hub -> Icons.Rounded.Inbox
        NavTab.Notes -> Icons.Rounded.EditNote
        NavTab.Review -> Icons.Rounded.Style
        NavTab.Sync -> Icons.Rounded.CloudSync
        NavTab.Settings -> Icons.Rounded.Settings
    }
    val iconModifier = Modifier.size(if (isCompact) 22.dp else 19.dp)
    when {
        isCompact && tab == NavTab.Hub && inboxUnprocessedCount > 0 -> {
            BadgedBox(badge = { NavStatusBadge(SaltTheme.colors.energyAmber, inboxUnprocessedCount) }) {
                Icon(icon, contentDescription = description, modifier = iconModifier)
            }
        }
        isCompact && tab == NavTab.Review && dueCount > 0 -> {
            BadgedBox(badge = { NavStatusBadge(SaltTheme.colors.energyEmerald, dueCount) }) {
                Icon(icon, contentDescription = description, modifier = iconModifier)
            }
        }
        else -> Icon(icon, contentDescription = description, modifier = iconModifier)
    }
}

@Composable
private fun NavStatusBadge(energy: SaltEnergyPair, count: Int?) {
    if (count == null) {
        Badge(containerColor = energy.core)
    } else {
        Badge(containerColor = energy.border, contentColor = energy.onSoft) {
            Text(count.toString(), style = MaterialTheme.typography.labelSmall.saltTabularNums())
        }
    }
}

@Composable
private fun ZeroConfigOnboardingDialog(
    vaultPath: String,
    onStart: () -> Unit,
    onTryDemo: () -> Unit,
    onChangeVault: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val p = strings.v10RcStrings.plan
    AlertDialog(
        onDismissRequest = onStart,
        shape = SaltContours.Dialog,
        icon = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SaltCrystalLogo(size = 44.dp)
                SaltSpectrumAccentBar(width = 56.dp, height = 4.dp)
            }
        },
        title = { Text(strings.onboardingTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = strings.onboardingSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = SaltContours.Card,
                    color = SaltTheme.colors.surfaceSubtle,
                ) {
                    Text(
                        text = vaultPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
                TextButton(onClick = onTryDemo, shape = SaltContours.Pill) {
                    Text(p.tryDemoVaultAction)
                }
            }
        },
        confirmButton = {
            Button(onClick = onStart, shape = SaltContours.Pill) {
                Text(strings.startUsing)
            }
        },
        dismissButton = {
            TextButton(onClick = onChangeVault, shape = SaltContours.Pill) {
                Text(strings.changeDirectory)
            }
        },
    )
}
