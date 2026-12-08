package com.saltnote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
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
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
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
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.ui.components.LocalInboxFallbackResolver
import com.saltnote.ui.components.LocalOnOpenImageLightbox
import com.saltnote.ui.components.LocalOnOpenMaterial
import com.saltnote.ui.components.LocalSyncVersion
import com.saltnote.ui.components.LocalVaultPath
import com.saltnote.ui.components.SaltCommandPaletteDialog
import com.saltnote.ui.components.SaltCompactSurface
import com.saltnote.ui.components.SaltFloatingPill
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltKeycapHint
import com.saltnote.ui.components.SaltPanelDurationMs
import com.saltnote.ui.components.SaltShortcutCheatsheetDialog
import com.saltnote.ui.components.saltPanelEnter
import com.saltnote.ui.components.saltPanelExit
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
import com.saltnote.ui.screens.WelcomeHomeScreen
import com.saltnote.ui.state.AutoSyncStateKind
import com.saltnote.ui.state.EditorViewMode
import com.saltnote.ui.state.LaunchRoute
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.components.WeaknessBriefingDialog
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.SaltNoteTheme
import com.saltnote.ui.theme.SaltTheme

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
        LocalOnOpenMaterial provides state::openMaterialById,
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
                        if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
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

                LaunchedEffect(windowTier) {
                    if (!state.initialTabResolved) {
                        state.selectedTab = NavTab.Home
                        state.initialTabResolved = true
                    } else if (isCompact && state.selectedTab == NavTab.Hub) {
                        // Compact merges Home + Salt Inbox into Today Hub
                        state.selectedTab = NavTab.Home
                    } else if (isCompact && (state.selectedTab == NavTab.Sync || state.selectedTab == NavTab.Settings)) {
                        state.selectedTab = NavTab.Home
                    }
                }

                LaunchedEffect(state.pendingLaunchRoute) {
                    if (state.pendingLaunchRoute != LaunchRoute.None) {
                        state.applyLaunchRoute(state.pendingLaunchRoute)
                    }
                }

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        if (isCompact && !state.isImmersiveEditorMode) {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.background,
                                ),
                                title = {
                                    Text(
                                        text = when (state.selectedTab) {
                                            NavTab.Home, NavTab.Hub -> strings.navTodayHub
                                            NavTab.Review -> strings.reviewTitle
                                            NavTab.Notes -> strings.navNotes
                                            NavTab.Sync, NavTab.Settings -> "SaltNote"
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                },
                                actions = {
                                    SaltFloatingPill(
                                        shape = RoundedCornerShape(50),
                                        shadowElevation = 3.dp,
                                        modifier = Modifier.padding(end = 10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (state.selectedTab == NavTab.Home || state.selectedTab == NavTab.Hub) {
                                                IconButton(
                                                    onClick = { state.showMobileCaptureSheet = true },
                                                    modifier = Modifier.size(36.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Add,
                                                        contentDescription = strings.quickCaptureTitle,
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { state.showCompactSyncModal = true },
                                                modifier = Modifier.size(36.dp),
                                            ) {
                                                val deferredCount = state.lastSyncReport?.deferredAssets ?: 0
                                                if (state.isMeteredNetwork || deferredCount > 0) {
                                                    BadgedBox(
                                                        badge = {
                                                            Badge {
                                                                if (deferredCount > 0) {
                                                                    Text(deferredCount.toString())
                                                                }
                                                            }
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
                                                        )
                                                    }
                                                } else {
                                                    Icon(
                                                        Icons.Rounded.CloudSync,
                                                        contentDescription = strings.navSync,
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { state.showCompactSettingsModal = true },
                                                modifier = Modifier.size(36.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Settings,
                                                    contentDescription = strings.navSettings,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    },
                    bottomBar = {
                        if (isCompact && !state.isImmersiveEditorMode) {
                            val compactTabs = listOf(NavTab.Home, NavTab.Review, NavTab.Notes)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                SaltFloatingPill(
                                    shape = RoundedCornerShape(50),
                                    shadowElevation = 6.dp,
                                    modifier = Modifier.widthIn(max = 420.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        compactTabs.forEach { tab ->
                                            val label = if (tab == NavTab.Home) strings.navTodayHub else navTabLabel(tab, strings)
                                            val selected = state.selectedTab == tab ||
                                                (tab == NavTab.Home && state.selectedTab == NavTab.Hub)
                                            FloatingCompactNavPillItem(
                                                selected = selected,
                                                label = label,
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
                            else -> 104.dp
                        },
                        animationSpec = tween(SaltPanelDurationMs, easing = FastOutSlowInEasing),
                    )
                    val railFullHeightInset by animateDpAsState(
                        targetValue = when {
                            !isWideScreen || state.isImmersiveEditorMode || state.isNavRailCollapsed -> 0.dp
                            else -> 104.dp
                        },
                        animationSpec = tween(SaltPanelDurationMs, easing = FastOutSlowInEasing),
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = if (isFullBleedCanvas) 0.dp else railHeaderStartInset),
                        ) {
                            if (isCompact) {
                                when (state.selectedTab) {
                                    NavTab.Home, NavTab.Hub, NavTab.Sync, NavTab.Settings ->
                                        WelcomeHomeScreen(state = state, isWideScreen = false)
                                    NavTab.Review -> FsrsReviewScreen(state = state, isCompact = true)
                                    NavTab.Notes -> NotesWorkspaceScreen(state = state, windowTier = windowTier)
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
                                    NavTab.Settings -> SettingsScreen(state = state, isCompact = false)
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showExpandedRail,
                            enter = saltPanelEnter(Alignment.Start),
                            exit = saltPanelExit(Alignment.Start),
                            modifier = Modifier.align(Alignment.TopStart),
                        ) {
                            val primaryWideTabs = listOf(NavTab.Home, NavTab.Notes, NavTab.Hub, NavTab.Review)
                            val syncDotColor = when (state.autoSyncStatus.kind) {
                                AutoSyncStateKind.Synced -> SaltTheme.colors.success
                                AutoSyncStateKind.Syncing -> MaterialTheme.colorScheme.primary
                                AutoSyncStateKind.PendingOffline -> SaltTheme.colors.warning
                                AutoSyncStateKind.Error -> MaterialTheme.colorScheme.error
                                AutoSyncStateKind.Idle -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            }
                            Box(
                                modifier = Modifier
                                    .requiredWidth(104.dp)
                                    .fillMaxHeight()
                                    .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                            ) {
                                SaltFloatingPill(
                                    shape = RoundedCornerShape(26.dp),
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
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(38.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.AutoStories,
                                                    contentDescription = "SaltNote",
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(20.dp),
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
                                            SaltCompactSurface(
                                                onClick = { state.showCommandPalette = true },
                                                shape = RoundedCornerShape(50),
                                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                                border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.Search,
                                                        contentDescription = strings.searchPlaceholder,
                                                        modifier = Modifier.size(13.dp),
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                    SaltKeycapHint(keys = "⌘K")
                                                }
                                            }
                                        }

                                        primaryWideTabs.forEach { tab ->
                                            val label = navTabLabel(tab, strings)
                                            FloatingRailNavItem(
                                                selected = state.selectedTab == tab,
                                                label = label,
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
                                            onClick = { state.selectedTab = NavTab.Sync },
                                            icon = {
                                                Box {
                                                    Icon(
                                                        Icons.Rounded.CloudSync,
                                                        contentDescription = strings.navSync,
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .size(7.dp)
                                                            .clip(CircleShape)
                                                            .background(syncDotColor),
                                                    )
                                                }
                                            },
                                        )

                                        SaltCompactSurface(
                                            onClick = { state.darkTheme = !state.darkTheme },
                                            shape = RoundedCornerShape(50),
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
                                            onClick = { state.selectedTab = NavTab.Settings },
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
                            enter = saltPanelEnter(Alignment.Start),
                            exit = saltPanelExit(Alignment.Start),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 12.dp, top = 12.dp),
                        ) {
                            SaltFloatingPill(
                                shape = RoundedCornerShape(50),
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

                if (state.showCompactSyncModal) {
                    CompactModalSheetDialog(
                        title = strings.syncTitle,
                        onDismiss = { state.showCompactSyncModal = false },
                    ) {
                        SyncScreen(state = state)
                    }
                }

                if (state.showCompactSettingsModal) {
                    CompactModalSheetDialog(
                        title = strings.settingsTitle,
                        onDismiss = { state.showCompactSettingsModal = false },
                    ) {
                        SettingsScreen(state = state, isCompact = true)
                    }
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
                        onChangeVault = {
                            pickVaultDirectory(
                                initialPath = state.client.vaultPath,
                                strings = strings,
                                onPicked = { picked ->
                                    state.switchVaultDirectory(picked)
                                    state.showOnboarding = false
                                },
                                onMessage = { msg -> state.notifyMessage(msg) },
                            )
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
    when {
        tab == NavTab.Hub && inboxUnprocessedCount > 0 -> {
            BadgedBox(badge = { Badge { Text(inboxUnprocessedCount.toString()) } }) {
                Icon(icon, contentDescription = description)
            }
        }
        tab == NavTab.Home && isCompact && inboxUnprocessedCount > 0 -> {
            BadgedBox(badge = { Badge { Text(inboxUnprocessedCount.toString()) } }) {
                Icon(icon, contentDescription = description)
            }
        }
        tab == NavTab.Review && dueCount > 0 -> {
            BadgedBox(
                badge = {
                    if (isCompact) {
                        // Gentle dot without intimidating large overdue numbers
                        Badge()
                    } else {
                        Badge { Text(dueCount.toString()) }
                    }
                },
            ) {
                Icon(icon, contentDescription = description)
            }
        }
        else -> Icon(icon, contentDescription = description)
    }
}

@Composable
private fun FloatingRailNavItem(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        SaltCompactSurface(
            onClick = onClick,
            shape = RoundedCornerShape(50),
            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            contentColor = if (selected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(width = 52.dp, height = 32.dp),
        ) {
            icon()
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FloatingCompactNavPillItem(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    SaltCompactSurface(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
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
    onChangeVault: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    AlertDialog(
        onDismissRequest = onStart,
        icon = { Icon(Icons.Rounded.Shield, contentDescription = null) },
        title = { Text(strings.onboardingTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.onboardingSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = vaultPath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onStart) {
                Text(strings.startUsing)
            }
        },
        dismissButton = {
            TextButton(onClick = onChangeVault) {
                Text(strings.changeDirectory)
            }
        },
    )
}
