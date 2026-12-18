package com.saltnote.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.FsrsCardStateDto
import com.saltnote.bridge.InboxItemViewDto
import com.saltnote.bridge.InboxKindDto
import com.saltnote.bridge.PageSummaryDto
import com.saltnote.ui.components.AutoSyncStatusPill
import com.saltnote.ui.components.DemoOnboardingCard
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.TodayStudyPlanCard
import com.saltnote.ui.components.MasteryRadarSection
import com.saltnote.ui.components.SaltEmptyState
import com.saltnote.ui.components.SaltEnergySurface
import com.saltnote.ui.components.SaltFacetIcon
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltKeycapHint
import com.saltnote.ui.components.SaltLuminousOrb
import com.saltnote.ui.components.SaltRichInlineText
import com.saltnote.ui.components.SaltSectionHeader
import com.saltnote.ui.components.SaltSpectrumAccentBar
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.components.rememberVaultImageBitmap
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.currentHourOfDay
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WelcomeHomeScreen(
    state: SaltAppState,
    isWideScreen: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    var showNewPageDialog by remember { mutableStateOf(false) }

    val hour = remember { currentHourOfDay() }
    val greeting = when {
        hour < 12 -> strings.welcomeGreetingMorning
        hour < 18 -> strings.welcomeGreetingAfternoon
        else -> strings.welcomeGreetingEvening
    }

    val startMicroReview = {
        state.selectedTab = NavTab.Review
        state.startMicroReviewSession(budgetSeconds = state.microSessionBudgetSecs)
    }

    if (isWideScreen) {
        val recentPages = remember(state.pages.toList(), state.uiPrefs.recentPages) {
            state.recentPagesForHome(6)
        }
        val resumeTarget = recentPages.firstOrNull()
        val unprocessedCount = state.inboxItems.count { it.state == "unprocessed" }

        BoxWithConstraints(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val useTwoColumns = maxWidth >= 900.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 1120.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 28.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val greetingStyle = if (useTwoColumns) {
                        MaterialTheme.typography.headlineLarge
                    } else {
                        MaterialTheme.typography.headlineMedium
                    }
                    Text(
                        text = greeting,
                        style = greetingStyle.copy(lineBreak = LineBreak.Heading),
                    )
                    SaltSpectrumAccentBar(width = 56.dp, height = 4.dp)
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                    maxItemsInEachRow = if (useTwoColumns) 2 else 1,
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PulseStatChip(
                            energy = colors.energyCobalt,
                            label = "${state.pages.size} ${strings.todayPulseNotes}",
                        )
                        PulseStatChip(
                            energy = colors.energyAmber,
                            label = "$unprocessedCount ${strings.todayPulseInbox}",
                        )
                        PulseStatChip(
                            energy = colors.energyEmerald,
                            label = "${state.dueCards.size} ${strings.todayPulseDue}",
                        )
                    }

                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isDesktopPlatform()) {
                            SaltEnergySurface(
                                energy = null,
                                isHighlighted = true,
                                shape = SaltContours.Pill,
                                containerColor = colors.surfaceSection,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(40.dp)
                                        .clickable(role = Role.Button) { state.showCommandPalette = true }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    SaltKeycapHint(keys = "Ctrl+K")
                                }
                            }
                        }

                        if (resumeTarget != null) {
                            FilledTonalButton(
                                onClick = {
                                    state.openPage(pageId = resumeTarget.meta.pageId, switchToNotesTab = true)
                                },
                                shape = SaltContours.Pill,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = colors.energyCobalt.soft,
                                    contentColor = colors.energyCobalt.onSoft,
                                ),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.continueLastNote)
                            }
                        }

                        Button(onClick = { showNewPageDialog = true }, shape = SaltContours.Pill) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.newNote)
                        }

                        if (state.dueCards.isNotEmpty()) {
                            OutlinedButton(
                                onClick = startMicroReview,
                                shape = SaltContours.Pill,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.energyEmerald.onSoft),
                                border = BorderStroke(1.dp, colors.energyEmerald.border),
                            ) {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "${strings.hubReadyStart} (${state.dueCards.size})",
                                    style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                                )
                            }
                        }
                    }
                }

                if (useTwoColumns) {
                    DemoOnboardingCard(state = state)
                    TodayStudyPlanCard(state = state)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1.15f),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            RecentNotesDashboardSection(
                                state = state,
                                recentPages = recentPages,
                                onViewAll = { state.selectedTab = NavTab.Notes },
                            )
                            NewInboxDashboardSection(
                                state = state,
                                onViewAll = { state.selectedTab = NavTab.Hub },
                            )
                        }
                        Column(
                            modifier = Modifier.weight(0.85f),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            RecentCardsDashboardSection(
                                state = state,
                                maxItems = 5,
                                onStartReview = startMicroReview,
                                onViewAll = { state.selectedTab = NavTab.Review },
                            )
                            MasteryRadarSection(
                                state = state,
                                compactMode = false,
                                onStartFocusedReview = state::startFocusedMicroReview,
                                onOpenBriefing = state::startWeaknessBriefing,
                            )
                        }
                    }
                } else {
                    DemoOnboardingCard(state = state)
                    TodayStudyPlanCard(state = state)
                    RecentNotesDashboardSection(
                        state = state,
                        recentPages = recentPages,
                        onViewAll = { state.selectedTab = NavTab.Notes },
                    )
                    RecentCardsDashboardSection(
                        state = state,
                        maxItems = 5,
                        onStartReview = startMicroReview,
                        onViewAll = { state.selectedTab = NavTab.Review },
                    )
                    MasteryRadarSection(
                        state = state,
                        compactMode = false,
                        onStartFocusedReview = state::startFocusedMicroReview,
                        onOpenBriefing = state::startWeaknessBriefing,
                    )
                    NewInboxDashboardSection(
                        state = state,
                        onViewAll = { state.selectedTab = NavTab.Hub },
                    )
                }
            }
        }
    } else {
        // Mobile Compact: Unified Today Hub (Greeting + Single Capture Strip + Micro Review + Recent Notes Carousel + Salt Inbox Stream)
        var previewPhotoItem by remember { mutableStateOf<InboxItemViewDto?>(null) }
        var kindFilter by remember { mutableStateOf(InboxKindFilter.All) }
        val recentPages = remember(state.pages.toList(), state.uiPrefs.recentPages) {
            state.recentPagesForHome(8)
        }
        val filteredInbox = remember(state.inboxItems.toList(), kindFilter) {
            filterInboxByKind(state.inboxItems, kindFilter)
        }

        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 14.dp,
                bottom = 16.dp + LocalSaltCompactBottomBarInset.current,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "mobile-greeting") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = greeting,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    SaltSpectrumAccentBar(width = 44.dp, height = 3.5.dp)
                    Text(
                        text = strings.welcomeSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Single Unified Quick Capture Strip
            item(key = "mobile-capture-strip") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactCaptureActionTile(
                        icon = Icons.Rounded.PhotoCamera,
                        label = strings.capturePhoto,
                        energy = colors.energyCobalt,
                        modifier = Modifier.weight(1f),
                        onClick = { state.showCameraCaptureModal = true },
                    )
                    CompactCaptureActionTile(
                        icon = Icons.Rounded.Mic,
                        label = strings.captureVoice,
                        energy = colors.energyEmerald,
                        modifier = Modifier.weight(1f),
                        onClick = { state.showVoiceCaptureModal = true },
                    )
                    CompactCaptureActionTile(
                        icon = Icons.Rounded.Edit,
                        label = strings.captureText,
                        energy = colors.energyAmber,
                        modifier = Modifier.weight(1f),
                        onClick = { state.showQuickTextCaptureModal = true },
                    )
                    CompactCaptureActionTile(
                        icon = Icons.AutoMirrored.Rounded.NoteAdd,
                        label = strings.newNote,
                        energy = colors.energyMineral,
                        modifier = Modifier.weight(1f),
                        onClick = { showNewPageDialog = true },
                    )
                }
            }

            item(key = "mobile-demo-onboarding") {
                DemoOnboardingCard(state = state)
            }

            item(key = "mobile-today-plan") {
                TodayStudyPlanCard(state = state)
            }

            item(key = "mobile-micro-review") {
                MicroReviewEntryCard(
                    state = state,
                    onStartReview = startMicroReview,
                )
            }

            item(key = "mobile-mastery-radar") {
                MasteryRadarSection(
                    state = state,
                    compactMode = true,
                    onStartFocusedReview = state::startFocusedMicroReview,
                    onOpenBriefing = state::startWeaknessBriefing,
                )
            }

            if (recentPages.isNotEmpty()) {
                item(key = "mobile-recent-notes-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(strings.recentNotesTitle, style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { state.selectedTab = NavTab.Notes }) {
                            Text(strings.viewAllNotes)
                        }
                    }
                }
                item(key = "mobile-recent-notes-carousel") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(recentPages, key = { it.meta.pageId }) { page ->
                            val isJournal = page.meta.mode == "journal"
                            val energy = if (isJournal) colors.energyAmber else colors.energyCobalt
                            Surface(
                                onClick = { state.openPage(page.meta.pageId, switchToNotesTab = true) },
                                shape = SaltContours.Card,
                                color = energy.soft,
                                contentColor = energy.onSoft,
                                modifier = Modifier.width(172.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isJournal) Icons.Rounded.Brush else Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = energy.core,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = page.meta.title.ifBlank {
                                                if (isJournal) strings.journalCanvas else strings.studyNote
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    Text(
                                        text = page.snippet.ifBlank { formatUtcTimestamp(page.meta.updatedAtUtc) },
                                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "mobile-inbox-header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${strings.inboxTitle} (${state.inboxItems.size})",
                            style = MaterialTheme.typography.titleMedium.saltTabularNums(),
                        )
                        AutoSyncStatusPill(
                            status = state.autoSyncStatus,
                            onClick = { state.triggerManualAutoSync() },
                        )
                    }
                    InboxKindFilterBar(
                        selectedFilter = kindFilter,
                        onSelectFilter = { kindFilter = it },
                        showArchived = state.showArchivedInbox,
                        onToggleArchived = { state.toggleShowArchivedInbox(it) },
                    )
                }
            }

            if (filteredInbox.isEmpty()) {
                item(key = "mobile-inbox-empty") {
                    SaltEmptyState(
                        icon = Icons.Rounded.Inbox,
                        message = strings.inboxEmptyHint,
                    )
                }
            } else {
                items(filteredInbox, key = { it.inboxId }) { item ->
                    InboxTimelineCard(
                        item = item,
                        vaultPath = state.client.vaultPath,
                        isEnriching = item.inboxId in state.enrichingInboxIds,
                        isPlaying = state.playingAudioInboxId == item.inboxId,
                        onTogglePrivate = { state.toggleInboxItemPrivate(item) },
                        onEnrich = { state.enrichInboxItem(item.inboxId) },
                        onTogglePlayAudio = { state.togglePlayInboxAudio(item) },
                        onPreviewImage = { previewPhotoItem = item },
                        onConsumeIntoPage = { state.consumeInboxIntoActivePage(item) },
                        onDelete = { state.deleteInboxItem(item.inboxId) },
                    )
                }
            }
        }

        previewPhotoItem?.let { item ->
            val rel = item.primaryAssetPath ?: item.thumbAssetPath
            if (rel != null) {
                InboxImageLightboxDialog(
                    vaultPath = state.client.vaultPath,
                    relPath = rel,
                    caption = item.textNote ?: item.summaryText,
                    onDismiss = { previewPhotoItem = null },
                )
            }
        }
    }

    if (showNewPageDialog) {
        NewPageDialog(
            onDismiss = { showNewPageDialog = false },
            onCreate = { title, mode, isPrivate, tags ->
                showNewPageDialog = false
                state.createNewPage(title, mode, isPrivate, tags, switchToNotesTab = true)
            },
        )
    }
}

@Composable
private fun PulseStatChip(
    energy: SaltEnergyPair,
    label: String,
) {
    Surface(
        shape = SaltContours.Pill,
        color = SaltTheme.colors.surfaceSubtle,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SaltLuminousOrb(
                color = energy.core,
                luminousColor = energy.luminous,
                pulsing = false,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CompactCaptureActionTile(
    icon: ImageVector,
    label: String,
    energy: SaltEnergyPair,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(72.dp),
        shape = SaltContours.Card,
        color = energy.soft,
        contentColor = energy.onSoft,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.Start,
        ) {
            SaltFacetIcon(
                icon = icon,
                energy = energy,
                containerSize = 30.dp,
                iconSize = 17.dp,
                modifier = Modifier.semantics { contentDescription = label },
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentNotesDashboardSection(
    state: SaltAppState,
    recentPages: List<PageSummaryDto>,
    onViewAll: () -> Unit,
) {
    val strings = LocalSaltStrings.current

    SaltTonalSection {
        SaltSectionHeader(
            icon = Icons.Rounded.Description,
            title = strings.recentNotesTitle,
            energy = SaltTheme.colors.energyCobalt,
            trailing = {
                TextButton(onClick = onViewAll) {
                    Text(strings.viewAllNotes)
                }
            },
        )
        if (recentPages.isEmpty()) {
            SaltEmptyState(icon = Icons.Rounded.EditNote, message = strings.recentNotesEmpty)
        } else {
            Column {
                recentPages.forEachIndexed { idx, page ->
                    if (idx > 0) SaltHairlineDivider()
                    RecentNoteFlatRow(
                        page = page,
                        onClick = {
                            state.openPage(pageId = page.meta.pageId, switchToNotesTab = true)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentNoteFlatRow(
    page: PageSummaryDto,
    onClick: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val isJournal = page.meta.mode == "journal"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SaltContours.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (isJournal) Icons.Rounded.Brush else Icons.Rounded.Description,
                contentDescription = null,
                tint = colors.energyCobalt.core,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = page.meta.title.ifBlank { if (isJournal) strings.journalCanvas else strings.studyNote },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (page.meta.isPrivate) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = strings.privateLabel,
                    tint = colors.energyCoral.core,
                    modifier = Modifier.size(14.dp),
                )
            }
            if (page.canvases.size > 1) {
                MiniCountPill(label = "${page.canvases.size}C")
            }
            if (page.documents.size > 1) {
                MiniCountPill(label = "${page.documents.size}D")
            }
            Text(
                text = formatUtcTimestamp(page.meta.updatedAtUtc),
                style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (page.snippet.isNotBlank()) {
            Text(
                text = page.snippet.replace('\n', ' ').trim(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 24.dp),
            )
        }
    }
}

@Composable
private fun RecentCardsDashboardSection(
    state: SaltAppState,
    maxItems: Int,
    onStartReview: () -> Unit,
    onViewAll: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val energy = SaltTheme.colors.energyEmerald
    val cards = remember(state.dueCards.toList(), state.allCards.toList(), state.uiPrefs.recentCards) {
        state.recentCardsForHome(maxItems)
    }
    val pageTitles = remember(state.pages.toList()) {
        state.pages.associate { it.meta.pageId to it.meta.title }
    }

    SaltTonalSection {
        SaltSectionHeader(
            icon = Icons.Rounded.Style,
            title = strings.recentCardsTitle,
            badgeText = "${state.dueCards.size} ${strings.dueTodayLabel}",
            energy = energy,
            trailing = {
                TextButton(onClick = onViewAll) {
                    Text(strings.viewAllCards)
                }
            },
        )
        if (cards.isEmpty()) {
            SaltEmptyState(icon = Icons.Rounded.Style, message = strings.recentCardsEmpty)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cards.forEach { card ->
                    HomeFlipCardItem(
                        card = card,
                        pageTitle = pageTitles[card.pageId].orEmpty().ifBlank { strings.studyNote },
                        onFlipped = { state.recordCardVisit(card.cardId, card.pageId) },
                    )
                }
                if (state.dueCards.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = onStartReview,
                        modifier = Modifier.fillMaxWidth(),
                        shape = SaltContours.Pill,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = energy.soft,
                            contentColor = energy.onSoft,
                        ),
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "${strings.hubReadyStart} (${state.dueCards.size})",
                            style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeFlipCardItem(
    card: FsrsCardStateDto,
    pageTitle: String,
    onFlipped: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val energy = colors.energyEmerald
    var revealed by remember(card.cardId) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clip(SaltContours.Card)
            .clickable {
                revealed = !revealed
                onFlipped()
            },
        shape = SaltContours.Card,
        color = if (revealed) energy.soft else colors.surfaceSubtle,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pageTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = energy.onSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Flip,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = strings.flipCardHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SaltRichInlineText(
                input = card.front,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                codeBg = MaterialTheme.colorScheme.surfaceContainerHighest,
                codeFg = MaterialTheme.colorScheme.onSurface,
                linkColor = MaterialTheme.colorScheme.primary,
            )

            AnimatedVisibility(visible = revealed) {
                Surface(
                    color = colors.surfaceSection,
                    shape = SaltContours.Badge,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    SaltRichInlineText(
                        input = card.back,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        codeBg = MaterialTheme.colorScheme.surfaceContainerHighest,
                        codeFg = MaterialTheme.colorScheme.onSurface,
                        linkColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NewInboxDashboardSection(
    state: SaltAppState,
    onViewAll: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val unprocessed = remember(state.inboxItems.toList()) {
        state.inboxItems.filter { it.state == "unprocessed" }.take(6)
    }

    SaltTonalSection {
        SaltSectionHeader(
            icon = Icons.Rounded.Inbox,
            title = strings.newInboxTitle,
            badgeText = if (unprocessed.isNotEmpty()) "${unprocessed.size}" else null,
            energy = SaltTheme.colors.energyAmber,
            trailing = {
                TextButton(onClick = onViewAll) {
                    Text(strings.viewAllInbox)
                }
            },
        )
        if (unprocessed.isEmpty()) {
            SaltEmptyState(icon = Icons.Rounded.Inbox, message = strings.newInboxEmpty)
        } else {
            Column {
                unprocessed.forEachIndexed { idx, item ->
                    if (idx > 0) SaltHairlineDivider()
                    HomeInboxFlatRow(
                        item = item,
                        vaultPath = state.client.vaultPath,
                        onOpenPhoto = { rel ->
                            state.lightboxImageRequest = rel to item.textNote
                        },
                        onConsumeIntoNote = {
                            state.consumeInboxIntoRecentOrActivePage(item)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeInboxFlatRow(
    item: InboxItemViewDto,
    vaultPath: String,
    onOpenPhoto: (String) -> Unit,
    onConsumeIntoNote: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val energy = SaltTheme.colors.energyAmber
    val relPath = item.thumbAssetPath ?: item.primaryAssetPath
    val previewBmp = rememberVaultImageBitmap(
        vaultPath = vaultPath,
        primaryRelPath = if (item.kind == InboxKindDto.PhotoNote) relPath else null,
        fallbackRelPath = if (item.kind == InboxKindDto.PhotoNote) item.primaryAssetPath else null,
    )

    val titleText = when (item.kind) {
        InboxKindDto.PhotoNote -> item.textNote?.takeIf { it.isNotBlank() }
            ?: item.transcriptText?.takeIf { it.isNotBlank() }
            ?: strings.capturePhoto
        InboxKindDto.VoiceMemo -> {
            val secs = (item.audioDurationMs / 1000).coerceAtLeast(1)
            val snippet = item.summaryText?.takeIf { it.isNotBlank() }
                ?: item.transcriptText?.takeIf { it.isNotBlank() }
                ?: item.textNote.orEmpty()
            if (snippet.isNotBlank()) "${secs}s · $snippet" else "${strings.captureVoice} (${secs}s)"
        }
        InboxKindDto.QuickText, InboxKindDto.WebClip ->
            item.textNote?.takeIf { it.isNotBlank() }
                ?: item.summaryText?.takeIf { it.isNotBlank() }
                ?: strings.captureText
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (item.kind == InboxKindDto.PhotoNote && previewBmp != null) {
            val clickPath = item.primaryAssetPath ?: relPath
            Image(
                bitmap = previewBmp,
                contentDescription = item.textNote,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .clip(SaltContours.Badge)
                    .clickable {
                        if (!clickPath.isNullOrBlank()) onOpenPhoto(clickPath)
                    },
            )
        } else {
            SaltFacetIcon(
                icon = when (item.kind) {
                    InboxKindDto.PhotoNote -> Icons.Rounded.Image
                    InboxKindDto.VoiceMemo -> Icons.Rounded.Mic
                    InboxKindDto.QuickText, InboxKindDto.WebClip -> Icons.Rounded.Edit
                },
                energy = energy,
                containerSize = 38.dp,
                iconSize = 18.dp,
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.bodyMedium.saltTabularNums(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatUtcTimestamp(item.createdAtUtc),
                style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        FilledTonalButton(
            onClick = onConsumeIntoNote,
            shape = SaltContours.Pill,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = energy.soft, contentColor = energy.onSoft),
        ) {
            Text(strings.consumeIntoRecentNote, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun MiniCountPill(label: String) {
    val energy = SaltTheme.colors.energyCobalt
    Surface(
        shape = SaltContours.Badge,
        color = energy.soft,
        contentColor = energy.onSoft,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.saltTabularNums(),
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}
