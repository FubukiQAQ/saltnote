package com.saltnote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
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
import com.saltnote.ui.components.GoalConflictResolutionDialog
import com.saltnote.ui.components.SaltCommandPaletteDialog
import com.saltnote.ui.components.StudyGoalEditorDialog
import com.saltnote.ui.components.WeekPlanPreviewDialog
import com.saltnote.ui.components.SaltCompactSurface
import com.saltnote.ui.components.SaltCrystalLogo
import com.saltnote.ui.components.SaltEnergySurface
import com.saltnote.ui.components.SaltFloatingPill
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltLuminousOrb
import com.saltnote.ui.components.SaltShortcutCheatsheetDialog
import com.saltnote.ui.components.SaltSpectrumAccentBar
import com.saltnote.ui.components.WeaknessBriefingDialog
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.platform.PlatformInboxCameraCaptureDialog
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.platform.pickVaultDirectory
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
import com.saltnote.ui.state.EditorViewMode
import com.saltnote.ui.state.LaunchRoute
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltExtendedColors
import com.saltnote.ui.theme.SaltMotion
import com.saltnote.ui.theme.SaltNoteTheme
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaltNoteApp(state: SaltAppState) {
    val strings = state.strings
    CompositionLocalProvider(
        LocalSaltStrings provides strings,
        LocalVaultPath provides state.client.vaultPath,
        LocalSyncVersion provides state.syncUiVersion,
        LocalInboxFallbackResolver provides { rel -> state.findInboxThumbFallback(rel) },
        LocalOnOpenImageLightbox provides { rel, cap -> state.lightboxImageRequest = rel to cap },
        LocalOnOpenMaterial provides state::openMaterialLink,
    ) {
        SaltNoteTheme(darkTheme = state.darkTheme) {
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(state.snackbarMessage) {
                val msg = state.snackbarMessage
                if (!msg.isNullOrBlank()) {
                    snackbarHostState.showSnackbar(msg)
                    state.clearToast()
                }
            }

            BoxWithConstraints(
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
                                state.selectedTab = NavTab.Home
                                true
                            }
                            primaryMod && keyEvent.key == Key.Two -> {
                                state.selectedTab = NavTab.Notes
                                true
                            }
                            primaryMod && keyEvent.key == Key.Three -> {
                                state.selectedTab = NavTab.Review
                                true
                            }
                            primaryMod && keyEvent.key == Key.Four -> {
                                state.selectedTab = NavTab.Hub
                                true
                            }
                            primaryMod && keyEvent.key == Key.Backslash -> {
                                state.selectedTab = NavTab.Notes
                                state.showVaultSidebar = !state.showVaultSidebar
                                true
                            }
                            primaryMod && keyEvent.key == Key.B -> {
                                state.isNavRailCollapsed = !state.isNavRailCollapsed
                                true
                            }
                            primaryMod && keyEvent.isShiftPressed && keyEvent.key == Key.I -> {
                                state.selectedTab = NavTab.Notes
                                state.showSaltTray = !state.showSaltTray
                                true
                            }
                            primaryMod && keyEvent.key == Key.E -> {
                                state.selectedTab = NavTab.Notes
                                state.selectEditorMode(if (state.editorMode == EditorViewMode.Canvas) {
                                    EditorViewMode.Document
                                } else {
                                    EditorViewMode.Canvas
                                })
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
                val windowTier = resolveWindowTier(maxWidth.value)
                val isCompact = windowTier == WindowTier.Compact
                val isWideScreen = !isCompact
                val unprocessedInboxCount = state.inboxItems.count { it.state == "unprocessed" }
                val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val showCompactBottomBar = isCompact && !state.isImmersiveEditorMode && state.selectedTab != NavTab.Settings
                val compactBottomBarInset = if (showCompactBottomBar) 84.dp + navBarBottom else 0.dp

                LaunchedEffect(windowTier, state.selectedTab) {
                    if (!state.initialTabResolved) {
                        if (state.selectedTab != NavTab.Settings) state.selectedTab = NavTab.Home
                        state.initialTabResolved = true
                    } else if (isCompact && state.selectedTab == NavTab.Hub) {
                        // Compact merges Home + Salt Inbox into Today Hub
                        state.selectedTab = NavTab.Home
                    } else if (isCompact && state.selectedTab == NavTab.Sync) {
                        state.selectedTab = NavTab.Home
                    }
                }

                LaunchedEffect(state.pendingLaunchRoute) {
                    if (state.pendingLaunchRoute != LaunchRoute.None) {
                        state.applyLaunchRoute(state.pendingLaunchRoute)
                    }
                }

                Scaffold(
                    modifier = Modifier.semantics {
                        if (state.materialStudyState.workspace != null) hideFromAccessibility()
                    },
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = {
                        SnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = compactBottomBarInset))
                    },
                    topBar = {
                        if (showCompactBottomBar) {
                            val colors = SaltTheme.colors
                            val isTodayHub = state.selectedTab == NavTab.Home || state.selectedTab == NavTab.Hub
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.background,
                                ),
                                title = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (isTodayHub) SaltCrystalLogo(size = 24.dp)
                                        Text(
                                            text = when (state.selectedTab) {
                                                NavTab.Home, NavTab.Hub -> strings.navTodayHub
                                                NavTab.Review -> strings.reviewTitle
                                                NavTab.Notes -> strings.navNotes
                                                NavTab.Sync, NavTab.Settings -> "SaltNote"
                                            },
                                            style = MaterialTheme.typography.titleLarge,
                                        )
                                    }
                                },
                                actions = {
                                    SaltFloatingPill(
                                        shape = SaltContours.Pill,
                                        shadowElevation = 3.dp,
                                        modifier = Modifier.padding(end = 10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (isTodayHub) {
                                                IconButton(
                                                    onClick = { state.showMobileCaptureSheet = true },
                                                    modifier = Modifier.size(36.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Add,
                                                        contentDescription = strings.quickCaptureTitle,
                                                        modifier = Modifier.size(20.dp),
                                                        tint = colors.energyAmber.core,
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { state.showCompactSyncModal = true },
                                                modifier = Modifier.size(36.dp),
                                            ) {
                                                val deferredCount = state.lastSyncReport?.deferredAssets ?: 0
                                                val syncTint = if (state.autoSyncStatus.kind == AutoSyncStateKind.Syncing) {
                                                    colors.energyCobalt.core
                                                } else {
                                                    colors.energyMineral.core
                                                }
                                                if (state.isMeteredNetwork || deferredCount > 0) {
                                                    BadgedBox(
                                                        badge = {
                                                            NavStatusBadge(colors.energyAmber, deferredCount.takeIf { it > 0 })
                                                        },
                                                    ) {
                                                        Icon(
                                                            imageVector = if (state.isMeteredNetwork) {
                                                                Icons.Rounded.SignalCellularAlt
                                                            } else {
                                                                Icons.Rounded.CloudSync
                                                            },
                                                            contentDescription = strings.navSync,
                                                            modifier = Modifier.size(20.dp),
                                                            tint = syncTint,
                                                        )
                                                    }
                                                } else {
                                                    Icon(
                                                        Icons.Rounded.CloudSync,
                                                        contentDescription = strings.navSync,
                                                        modifier = Modifier.size(20.dp),
                                                        tint = syncTint,
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { state.openSettings(showCategoryListOnSinglePane = true) },
                                                modifier = Modifier.size(36.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Settings,
                                                    contentDescription = strings.navSettings,
                                                    modifier = Modifier.size(20.dp),
                                                    tint = colors.energyMineral.core,
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    },
                ) { innerPadding ->
                    val showExpandedRail = isWideScreen && !state.isImmersiveEditorMode && !state.isNavRailCollapsed
                    val showCollapsedRailStub = isWideScreen && !state.isImmersiveEditorMode && state.isNavRailCollapsed
                    val isFullBleedCanvas = isWideScreen &&
                        state.selectedTab == NavTab.Notes &&
                        state.editorMode == EditorViewMode.Canvas &&
                        state.activePage != null
                    val railHeaderStartInset by animateDpAsState(
                        targetValue = when {
                            !isWideScreen || state.isImmersiveEditorMode -> 0.dp
                            state.isNavRailCollapsed -> 64.dp
                            else -> 106.dp
                        },
                        animationSpec = tween(SaltMotion.PanelDurationMs, easing = SaltMotion.EmphasizedDecelerate),
                    )
                    val railFullHeightInset by animateDpAsState(
                        targetValue = when {
                            !isWideScreen || state.isImmersiveEditorMode || state.isNavRailCollapsed -> 0.dp
                            else -> 106.dp
                        },
                        animationSpec = tween(SaltMotion.PanelDurationMs, easing = SaltMotion.EmphasizedDecelerate),
                    )

                    val contentPadding = when {
                        isCompact && state.selectedTab == NavTab.Settings -> Modifier.safeDrawingPadding()
                        isCompact -> Modifier.padding(top = innerPadding.calculateTopPadding())
                        else -> Modifier.padding(innerPadding)
                    }
                    Box(
                        modifier = Modifier.fillMaxSize().then(contentPadding),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = if (isFullBleedCanvas) 0.dp else railHeaderStartInset),
                        ) {
                            CompositionLocalProvider(LocalSaltCompactBottomBarInset provides compactBottomBarInset) {
                                if (state.selectedTab == NavTab.Settings) {
                                    SettingsScreen(state = state, isCompact = isCompact, onExitSettings = state::closeSettings)
                                } else if (isCompact) {
                                    when (state.selectedTab) {
                                        NavTab.Home, NavTab.Hub, NavTab.Sync ->
                                            WelcomeHomeScreen(state = state, isWideScreen = false)
                                        NavTab.Review -> FsrsReviewScreen(state = state, isCompact = true)
                                        NavTab.Notes -> NotesWorkspaceScreen(state = state, windowTier = windowTier)
                                        NavTab.Settings -> Unit
                                    }
                                } else {
                                    when (state.selectedTab) {
                                        NavTab.Home -> WelcomeHomeScreen(state = state, isWideScreen = true)
                                        NavTab.Hub -> FragmentHubScreen(state = state, isWideScreen = true)
                                        NavTab.Notes -> NotesWorkspaceScreen(
                                            state = state,
                                            windowTier = windowTier,
                                            externalHeaderStartInset = if (isFullBleedCanvas) railHeaderStartInset else 0.dp,
                                            externalLeftInset = if (isFullBleedCanvas) railFullHeightInset else 0.dp,
                                        )
                                        NavTab.Review -> FsrsReviewScreen(state = state, isCompact = false)
                                        NavTab.Sync -> SyncScreen(state = state)
                                        NavTab.Settings -> Unit
                                    }
                                }
                            }
                        }

                        if (showCompactBottomBar) {
                            val compactTabs = listOf(NavTab.Home, NavTab.Review, NavTab.Notes)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                SaltFloatingPill(
                                    shape = SaltContours.Pill,
                                    shadowElevation = 8.dp,
                                    modifier = Modifier.widthIn(max = 420.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        compactTabs.forEach { tab ->
                                            val label = if (tab == NavTab.Home) strings.navTodayHub else navTabLabel(tab, strings)
                                            val selected = state.selectedTab == tab ||
                                                (tab == NavTab.Home && state.selectedTab == NavTab.Hub)
                                            FloatingCompactNavPillItem(
                                                selected = selected,
                                                label = label,
                                                energy = SaltTheme.colors.navEnergy(tab),
                                                onClick = { state.selectedTab = tab },
                                                icon = {
                                                    NavTabIcon(
                                                        tab = tab,
                                                        dueCount = state.dueCards.size,
                                                        inboxUnprocessedCount = unprocessedInboxCount,
                                                        isCompact = true,
                                                        description = label,
                                                    )
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showExpandedRail,
                            enter = SaltMotion.floatingPanelEnter(Alignment.Start),
                            exit = SaltMotion.floatingPanelExit(Alignment.Start),
                            modifier = Modifier.align(Alignment.TopStart),
                        ) {
                            val primaryWideTabs = listOf(NavTab.Home, NavTab.Notes, NavTab.Hub, NavTab.Review)
                            val colors = SaltTheme.colors
                            val syncStatusEnergy = when (state.autoSyncStatus.kind) {
                                AutoSyncStateKind.Synced -> colors.energyEmerald
                                AutoSyncStateKind.Syncing -> colors.energyCobalt
                                AutoSyncStateKind.PendingOffline -> colors.energyAmber
                                AutoSyncStateKind.Error -> colors.energyCoral
                                AutoSyncStateKind.Idle -> colors.energyMineral
                            }
                            Box(
                                modifier = Modifier
                                    .requiredWidth(114.dp)
                                    .fillMaxHeight()
                                    .padding(12.dp),
                            ) {
                                SaltFloatingPill(
                                    shape = SaltContours.Dialog,
                                    shadowElevation = 6.dp,
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 8.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            SaltCompactSurface(
                                                onClick = { state.selectedTab = NavTab.Home },
                                                shape = RoundedCornerShape(10.dp),
                                                color = Color.Transparent,
                                                modifier = Modifier.size(36.dp),
                                            ) {
                                                SaltCrystalLogo(
                                                    size = 36.dp,
                                                    modifier = Modifier.semantics { contentDescription = "SaltNote" },
                                                )
                                            }
                                            IconButton(
                                                onClick = { state.isNavRailCollapsed = true },
                                                modifier = Modifier.size(26.dp),
                                            ) {
                                                Icon(
                                                    Icons.AutoMirrored.Rounded.MenuOpen,
                                                    contentDescription = strings.toggleSidebarDesc,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }

                                        if (isDesktopPlatform()) {
                                            SaltEnergySurface(
                                                energy = null,
                                                isHighlighted = true,
                                                shape = SaltContours.Pill,
                                                containerColor = colors.surfaceSection,
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .clickable(role = Role.Button) { state.showCommandPalette = true }
                                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Search,
                                                        contentDescription = strings.searchPlaceholder,
                                                        modifier = Modifier.size(14.dp),
                                                        tint = colors.energyCobalt.core,
                                                    )
                                                    Text(
                                                        text = "⌘K",
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            fontFamily = SaltTheme.fonts.mono,
                                                        ).saltTabularNums(),
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        }

                                        primaryWideTabs.forEach { tab ->
                                            val label = navTabLabel(tab, strings)
                                            FloatingRailNavItem(
                                                selected = state.selectedTab == tab,
                                                label = label,
                                                energy = colors.navEnergy(tab),
                                                onClick = { state.selectedTab = tab },
                                                icon = {
                                                    NavTabIcon(
                                                        tab = tab,
                                                        dueCount = state.dueCards.size,
                                                        inboxUnprocessedCount = unprocessedInboxCount,
                                                        isCompact = false,
                                                        description = label,
                                                    )
                                                },
                                            )
                                        }

                                        Spacer(Modifier.weight(1f))

                                        FloatingRailNavItem(
                                            selected = state.selectedTab == NavTab.Sync,
                                            label = strings.navSync,
                                            energy = colors.navEnergy(NavTab.Sync),
                                            onClick = { state.selectedTab = NavTab.Sync },
                                            icon = {
                                                Box {
                                                    Icon(
                                                        Icons.Rounded.CloudSync,
                                                        contentDescription = strings.navSync,
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                    SaltLuminousOrb(
                                                        color = syncStatusEnergy.core,
                                                        luminousColor = syncStatusEnergy.luminous,
                                                        pulsing = state.autoSyncStatus.kind == AutoSyncStateKind.Syncing,
                                                        size = 9.dp,
                                                        modifier = Modifier.align(Alignment.TopEnd),
                                                    )
                                                }
                                            },
                                        )

                                        SaltCompactSurface(
                                            onClick = { state.darkTheme = !state.darkTheme },
                                            shape = SaltContours.Pill,
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (state.darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                                contentDescription = strings.cmdToggleDarkTheme,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }

                                        FloatingRailNavItem(
                                            selected = state.selectedTab == NavTab.Settings,
                                            label = strings.navSettings,
                                            energy = colors.navEnergy(NavTab.Settings),
                                            onClick = { state.openSettings() },
                                            icon = {
                                                Icon(
                                                    Icons.Rounded.Settings,
                                                    contentDescription = strings.navSettings,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showCollapsedRailStub,
                            enter = SaltMotion.floatingStubEnter(),
                            exit = SaltMotion.floatingStubExit(),
                            modifier = Modifier.align(Alignment.TopStart),
                        ) {
                            Box(modifier = Modifier.padding(12.dp)) {
                                SaltFloatingPill(
                                    shape = SaltContours.Pill,
                                    shadowElevation = 6.dp,
                                ) {
                                    IconButton(
                                        onClick = { state.isNavRailCollapsed = false },
                                        modifier = Modifier
                                            .padding(3.dp)
                                            .size(36.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Menu,
                                            contentDescription = strings.toggleSidebarDesc,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.showCommandPalette) {
                    SaltCommandPaletteDialog(
                        state = state,
                        onNewNote = { state.showGlobalNewPageDialog = true },
                        onDismiss = { state.showCommandPalette = false },
                    )
                }

                if (state.showShortcutCheatsheet) {
                    SaltShortcutCheatsheetDialog(
                        onDismiss = { state.showShortcutCheatsheet = false },
                    )
                }

                if (state.showMobileCaptureSheet) {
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

                if (state.showGlobalNewPageDialog) {
                    NewPageDialog(
                        onDismiss = { state.showGlobalNewPageDialog = false },
                        onCreate = { title, mode, isPrivate, tags ->
                            state.showGlobalNewPageDialog = false
                            state.createNewPage(title, mode, isPrivate, tags, switchToNotesTab = true)
                        },
                    )
                }

                MaterialStudyHost(state, compact = isCompact)

                if (state.showCompactSyncModal) {
                    CompactModalSheetDialog(
                        title = strings.syncTitle,
                        onDismiss = { state.showCompactSyncModal = false },
                    ) {
                        SyncScreen(state = state)
                    }
                }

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

                if (state.showCameraCaptureModal) {
                    PlatformInboxCameraCaptureDialog(
                        onCaptured = { primaryWebp, thumbWebp, isPrivate, noteText ->
                            state.showCameraCaptureModal = false
                            state.captureInboxPhoto(primaryWebp, thumbWebp, isPrivate, noteText)
                        },
                        onDismiss = { state.showCameraCaptureModal = false },
                    )
                }

                if (state.showVoiceCaptureModal) {
                    QuickVoiceCaptureDialog(
                        onCaptured = { clip, isPrivate, noteText ->
                            state.showVoiceCaptureModal = false
                            state.captureInboxVoice(clip, isPrivate, noteText)
                        },
                        onDismiss = { state.showVoiceCaptureModal = false },
                    )
                }

                if (state.showQuickTextCaptureModal) {
                    QuickTextCaptureDialog(
                        onCaptured = { text, isPrivate ->
                            state.showQuickTextCaptureModal = false
                            state.captureInboxText(text, isPrivate)
                        },
                        onDismiss = { state.showQuickTextCaptureModal = false },
                    )
                }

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

                if (state.showOnboarding) {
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

                if (state.showGoalEditorDialog) {
                    StudyGoalEditorDialog(
                        state = state,
                        existing = state.editingGoalDraft,
                        onDismiss = {
                            state.showGoalEditorDialog = false
                            state.editingGoalDraft = null
                        },
                    )
                }
                state.studyPlanState.conflictGoal?.let { conflicted ->
                    GoalConflictResolutionDialog(
                        state = state,
                        goal = conflicted,
                        onDismiss = { state.studyPlanState.conflictGoal = null },
                    )
                }
                if (state.showWeekPlanDialog) {
                    WeekPlanPreviewDialog(
                        state = state,
                        onDismiss = { state.showWeekPlanDialog = false },
                    )
                }
                if (state.showMistakesDialog) {
                    MistakesDialog(
                        state = state,
                        onDismiss = { state.showMistakesDialog = false },
                    )
                }
                if (state.showTrashDialog) {
                    TrashDialog(
                        state = state,
                        onDismiss = { state.showTrashDialog = false },
                    )
                }
                if (state.showVersionHistoryDialog) {
                    VersionHistoryDialog(
                        state = state,
                        onDismiss = { state.showVersionHistoryDialog = false },
                    )
                }
                if (state.showFullBackupDialog) {
                    FullBackupDialog(
                        state = state,
                        onDismiss = { state.showFullBackupDialog = false },
                    )
                }
                if (state.showRecoveryWizardDialog) {
                    StandaloneRecoveryDialog(
                        state = state,
                        onDismiss = { state.showRecoveryWizardDialog = false },
                    )
                }
                if (state.showVaultCheckDialog || state.showDiagnosticsDialog) {
                    VaultCheckAndDiagnosticsDialog(
                        state = state,
                        onDismiss = {
                            state.showVaultCheckDialog = false
                            state.showDiagnosticsDialog = false
                        },
                    )
                }

                state.lightboxImageRequest?.let { req ->
                    InboxImageLightboxDialog(
                        vaultPath = state.client.vaultPath,
                        relPath = req.first,
                        caption = req.second,
                        onDismiss = { state.lightboxImageRequest = null },
                    )
                }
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
                        state.studyPlanState.addScopeToActiveOrNewGoal(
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
    NavTab.Home -> strings.navHome
    NavTab.Hub -> strings.navInbox
    NavTab.Notes -> strings.navNotes
    NavTab.Review -> strings.navReview
    NavTab.Sync -> strings.navSync
    NavTab.Settings -> strings.navSettings
}

private fun SaltExtendedColors.navEnergy(tab: NavTab): SaltEnergyPair = when (tab) {
    NavTab.Home, NavTab.Notes -> energyCobalt
    NavTab.Hub -> energyAmber
    NavTab.Review -> energyEmerald
    NavTab.Sync, NavTab.Settings -> energyMineral
}

@Composable
private fun NavTabIcon(
    tab: NavTab,
    dueCount: Int,
    inboxUnprocessedCount: Int,
    isCompact: Boolean,
    description: String,
) {
    val icon: ImageVector = when (tab) {
        NavTab.Home -> Icons.Rounded.Home
        NavTab.Hub -> Icons.Rounded.Inbox
        NavTab.Notes -> Icons.Rounded.EditNote
        NavTab.Review -> Icons.Rounded.Style
        NavTab.Sync -> Icons.Rounded.CloudSync
        NavTab.Settings -> Icons.Rounded.Settings
    }
    val iconModifier = if (isCompact) Modifier.size(18.dp) else Modifier
    when {
        (tab == NavTab.Hub || (tab == NavTab.Home && isCompact)) && inboxUnprocessedCount > 0 -> {
            BadgedBox(badge = { NavStatusBadge(SaltTheme.colors.energyAmber, inboxUnprocessedCount) }) {
                Icon(icon, contentDescription = description, modifier = iconModifier)
            }
        }
        tab == NavTab.Review && dueCount > 0 -> {
            BadgedBox(
                badge = {
                    NavStatusBadge(SaltTheme.colors.energyEmerald, dueCount.takeUnless { isCompact })
                },
            ) {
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
private fun FloatingRailNavItem(
    selected: Boolean,
    label: String,
    energy: SaltEnergyPair,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    SaltCompactSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Pill,
        color = if (selected) energy.soft else Color.Transparent,
        contentColor = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(Modifier.height(25.dp), contentAlignment = Alignment.Center) { icon() }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.25.sp,
                ),
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = LocalContentColor.current,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FloatingCompactNavPillItem(
    selected: Boolean,
    label: String,
    energy: SaltEnergyPair,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    SaltCompactSurface(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        shape = SaltContours.Pill,
        color = if (selected) energy.soft else Color.Transparent,
        contentColor = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.15.sp,
                ),
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = LocalContentColor.current,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
