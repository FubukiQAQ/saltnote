package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.bridge.InboxItemViewDto
import com.saltnote.bridge.InboxKindDto
import com.saltnote.ui.components.AutoSyncStatusPill
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.SaltAssistChip
import com.saltnote.ui.components.SaltEmptyState
import com.saltnote.ui.components.SaltEnergyProgressBar
import com.saltnote.ui.components.SaltEnergySurface
import com.saltnote.ui.components.SaltFacetIcon
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.SaltLuminousOrb
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.components.rememberVaultImageBitmap
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.PlatformVoiceRecorderSession
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.platform.hasMicrophonePermission
import com.saltnote.ui.platform.requestMicrophonePermission
import com.saltnote.ui.platform.startVoiceRecording
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
import kotlinx.coroutines.delay

internal enum class InboxKindFilter {
    All,
    Photo,
    Voice,
    Text,
}

internal fun filterInboxByKind(
    items: List<InboxItemViewDto>,
    filter: InboxKindFilter,
): List<InboxItemViewDto> = when (filter) {
    InboxKindFilter.All -> items
    InboxKindFilter.Photo -> items.filter { it.kind == InboxKindDto.PhotoNote }
    InboxKindFilter.Voice -> items.filter { it.kind == InboxKindDto.VoiceMemo }
    InboxKindFilter.Text -> items.filter { it.kind == InboxKindDto.QuickText || it.kind == InboxKindDto.WebClip }
}

@Composable
fun FragmentHubScreen(
    state: SaltAppState,
    isWideScreen: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    var previewPhotoItem by remember { mutableStateOf<InboxItemViewDto?>(null) }
    var kindFilter by remember { mutableStateOf(InboxKindFilter.All) }

    val filteredItems = remember(state.inboxItems.toList(), kindFilter) {
        filterInboxByKind(state.inboxItems, kindFilter)
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val compactBottomInset = LocalSaltCompactBottomBarInset.current
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = if (isWideScreen) 960.dp else 680.dp),
            contentPadding = PaddingValues(
                start = if (isWideScreen) 24.dp else 16.dp,
                end = if (isWideScreen) 24.dp else 16.dp,
                top = if (isWideScreen) 20.dp else 12.dp,
                bottom = (if (isWideScreen) 20.dp else 12.dp) + if (isWideScreen) 0.dp else compactBottomInset,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "hub-header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SaltFacetIcon(
                            icon = Icons.Rounded.Inbox,
                            energy = extColors.energyAmber,
                            containerSize = 36.dp,
                            iconSize = 19.dp,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = strings.inboxTitle,
                                style = if (isWideScreen) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                text = "${state.inboxItems.size} ${strings.notesCountSuffix}",
                                style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    AutoSyncStatusPill(
                        status = state.autoSyncStatus,
                        onClick = { state.triggerManualAutoSync() },
                    )
                }
            }

            if (!isWideScreen) {
                item(key = "hub-micro-review") {
                    MicroReviewEntryCard(
                        state = state,
                        onStartReview = {
                            state.selectedTab = NavTab.Review
                            state.startMicroReviewSession(budgetSeconds = state.microSessionBudgetSecs)
                        },
                    )
                }
            }

            // Single Capture Strip
            item(key = "hub-quick-capture") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = { state.showCameraCaptureModal = true },
                        shape = SaltContours.Pill,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = extColors.energyCobalt.soft,
                            contentColor = extColors.energyCobalt.onSoft,
                        ),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Rounded.CameraAlt, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.capturePhoto, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = { state.showVoiceCaptureModal = true },
                        shape = SaltContours.Pill,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = extColors.energyEmerald.soft,
                            contentColor = extColors.energyEmerald.onSoft,
                        ),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Rounded.Mic, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.captureVoice, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = { state.showQuickTextCaptureModal = true },
                        shape = SaltContours.Pill,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = extColors.energyAmber.soft,
                            contentColor = extColors.energyAmber.onSoft,
                        ),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Rounded.EditNote, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.captureText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // Kind filter + Archived toggle
            item(key = "hub-filter-bar") {
                InboxKindFilterBar(
                    selectedFilter = kindFilter,
                    onSelectFilter = { kindFilter = it },
                    showArchived = state.showArchivedInbox,
                    onToggleArchived = { state.toggleShowArchivedInbox(it) },
                )
            }

            if (filteredItems.isEmpty()) {
                item(key = "hub-inbox-empty") {
                    SaltEmptyState(
                        icon = Icons.Rounded.Inbox,
                        message = strings.inboxEmptyHint,
                    )
                }
            } else {
                items(filteredItems, key = { it.inboxId }) { item ->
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

@Composable
internal fun MicroReviewEntryCard(
    state: SaltAppState,
    onStartReview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    SaltTonalSection(
        modifier = modifier,
        contentPadding = 16.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                SaltFacetIcon(Icons.Rounded.Style, extColors.energyEmerald)
                Column {
                    Text(strings.hubMicroReviewTitle, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (state.dueCards.isEmpty()) {
                            strings.hubNoCardsDue
                        } else {
                            "${(state.microSessionBudgetSecs / 60).coerceAtLeast(1)} min · ${strings.microSessionRescueMode}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.dueCards.isNotEmpty()) {
                SaltLuminousOrb(extColors.energyEmerald.core, extColors.energyEmerald.luminous, pulsing = false)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(180 to "3m", 300 to "5m", 600 to "10m").forEach { (secs, label) ->
                SaltFilterChip(
                    selected = state.microSessionBudgetSecs == secs,
                    onClick = { state.microSessionBudgetSecs = secs },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium.saltTabularNums()) },
                    energy = extColors.energyEmerald,
                )
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onStartReview,
                shape = SaltContours.Pill,
                enabled = state.dueCards.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = extColors.energyEmerald.soft,
                    contentColor = extColors.energyEmerald.onSoft,
                ),
            ) {
                Icon(Icons.Rounded.Bolt, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.hubReadyStart)
            }
        }
    }
}

@Composable
internal fun InboxKindFilterBar(
    selectedFilter: InboxKindFilter,
    onSelectFilter: (InboxKindFilter) -> Unit,
    showArchived: Boolean,
    onToggleArchived: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clipToBounds()
                .horizontalScroll(rememberScrollState())
                .padding(end = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                InboxKindFilter.All to strings.filterKindAll,
                InboxKindFilter.Photo to strings.filterKindPhoto,
                InboxKindFilter.Voice to strings.filterKindVoice,
                InboxKindFilter.Text to strings.filterKindText,
            ).forEach { (kind, label) ->
                SaltFilterChip(
                    selected = selectedFilter == kind,
                    onClick = { onSelectFilter(kind) },
                    label = { Text(label) },
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = strings.inboxShowArchived,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Switch(
                checked = showArchived,
                onCheckedChange = onToggleArchived,
            )
        }
    }
}

@Composable
internal fun InboxTimelineCard(
    item: InboxItemViewDto,
    vaultPath: String,
    isEnriching: Boolean,
    isPlaying: Boolean,
    onTogglePrivate: () -> Unit,
    onEnrich: () -> Unit,
    onTogglePlayAudio: () -> Unit,
    onPreviewImage: () -> Unit,
    onConsumeIntoPage: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val kindEnergy = when (item.kind) {
        InboxKindDto.PhotoNote -> extColors.energyCobalt
        InboxKindDto.VoiceMemo -> extColors.energyEmerald
        else -> extColors.energyAmber
    }
    val thumbPath = item.thumbAssetPath ?: if (item.kind == InboxKindDto.PhotoNote) item.primaryAssetPath else null
    val fallbackPath = if (item.kind == InboxKindDto.PhotoNote) item.primaryAssetPath else null
    val thumbBmp = rememberVaultImageBitmap(
        vaultPath = vaultPath,
        primaryRelPath = thumbPath,
        fallbackRelPath = fallbackPath,
    )

    SaltEnergySurface(
        modifier = Modifier.fillMaxWidth(),
        energy = kindEnergy,
        isEnergized = isEnriching,
        isHighlighted = false,
        shape = SaltContours.Card,
        containerColor = extColors.surfaceSection,
        showTopAura = isEnriching,
    ) {
        Column {
            if (isEnriching) {
                SaltEnergyProgressBar(Modifier.progressSemantics(), energy = kindEnergy, height = 3.dp)
            }
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val kindIcon = when (item.kind) {
                        InboxKindDto.PhotoNote -> Icons.Rounded.CameraAlt
                        InboxKindDto.VoiceMemo -> Icons.Rounded.GraphicEq
                        else -> Icons.Rounded.EditNote
                    }
                    SaltFacetIcon(kindIcon, kindEnergy)
                    Text(
                        text = formatUtcTimestamp(item.createdAtUtc),
                        style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onTogglePrivate, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = if (item.isPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            contentDescription = strings.privateLabel,
                            tint = if (item.isPrivate) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = strings.confirmDelete,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                if (thumbBmp != null) {
                    Image(
                        bitmap = thumbBmp,
                        contentDescription = item.textNote ?: strings.capturePhoto,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(168.dp)
                            .clip(SaltContours.Chip)
                            .clickable { onPreviewImage() },
                    )
                }

                if (item.kind == InboxKindDto.VoiceMemo) {
                    Surface(
                        color = extColors.surfaceSubtle,
                        shape = SaltContours.Chip,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            IconButton(onClick = onTogglePlayAudio, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) strings.audioPause else strings.audioPlay,
                                    tint = kindEnergy.core,
                                )
                            }
                            val secs = (item.audioDurationMs / 1000).coerceAtLeast(1)
                            Text(
                                text = "${secs}s · Opus",
                                style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                item.textNote?.takeIf { it.isNotBlank() }?.let { note ->
                    Text(note, style = MaterialTheme.typography.bodyMedium)
                }

                item.summaryText?.takeIf { it.isNotBlank() }?.let { summary ->
                    Surface(
                        color = kindEnergy.soft.copy(alpha = if (extColors.isDark) 0.55f else 0.72f),
                        contentColor = kindEnergy.onSoft,
                        shape = SaltContours.Chip,
                        border = BorderStroke(1.dp, kindEnergy.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                item.transcriptText?.takeIf { it.isNotBlank() }?.let { transcript ->
                    Text(
                        text = transcript,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (item.autoTags.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.autoTags.take(3).forEach { tag ->
                            Surface(
                                color = kindEnergy.soft,
                                contentColor = kindEnergy.onSoft,
                                shape = SaltContours.Badge,
                            ) {
                                Text(
                                    text = "#$tag",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val statusLabel = when {
                        isEnriching || item.transcriptStatus == "processing" -> strings.inboxStatusProcessing
                        item.transcriptStatus == "waiting_for_lan_relay" -> strings.inboxStatusWaitingLan
                        item.transcriptStatus == "completed" -> strings.inboxStatusCompleted
                        item.transcriptStatus == "failed" -> strings.inboxStatusFailed
                        item.transcriptStatus == "pending" -> strings.inboxStatusPending
                        else -> null
                    }
                    SaltAssistChip(
                        onClick = onEnrich,
                        enabled = !isEnriching,
                        label = { Text(statusLabel ?: strings.inboxEnrichAction) },
                        leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(14.dp)) },
                        energy = kindEnergy,
                    )
                    Spacer(Modifier.weight(1f))
                    if (item.state == "unprocessed") {
                        TextButton(onClick = onConsumeIntoPage, shape = SaltContours.Pill) {
                            Text(strings.insertIntoPage)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun QuickCaptureActionSheet(
    onPhoto: () -> Unit,
    onVoice: () -> Unit,
    onQuickText: () -> Unit,
    onNewNote: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(strings.quickCaptureSheetTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SheetCaptureTile(
                        icon = Icons.Rounded.PhotoCamera,
                        label = strings.capturePhoto,
                        energy = extColors.energyCobalt,
                        onClick = onPhoto,
                        modifier = Modifier.weight(1f),
                    )
                    SheetCaptureTile(
                        icon = Icons.Rounded.Mic,
                        label = strings.captureVoice,
                        energy = extColors.energyEmerald,
                        onClick = onVoice,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SheetCaptureTile(
                        icon = Icons.Rounded.Edit,
                        label = strings.captureText,
                        energy = extColors.energyAmber,
                        onClick = onQuickText,
                        modifier = Modifier.weight(1f),
                    )
                    SheetCaptureTile(
                        icon = Icons.AutoMirrored.Rounded.NoteAdd,
                        label = strings.newNote,
                        energy = extColors.energyMineral,
                        onClick = onNewNote,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.close) }
        },
    )
}

@Composable
private fun SheetCaptureTile(
    icon: ImageVector,
    label: String,
    energy: SaltEnergyPair,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(78.dp),
        shape = SaltContours.Card,
        color = energy.soft,
        contentColor = energy.onSoft,
        border = BorderStroke(1.dp, energy.border),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            SaltFacetIcon(icon, energy)
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun QuickVoiceCaptureDialog(
    initialPrivate: Boolean = false,
    onCaptured: (com.saltnote.ui.platform.RecordedAudioClip, Boolean, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    var hasPermission by remember { mutableStateOf(hasMicrophonePermission()) }
    var isPrivate by remember { mutableStateOf(initialPrivate) }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableStateOf(0) }
    var noteText by remember { mutableStateOf("") }
    var recorderSession by remember { mutableStateOf<PlatformVoiceRecorderSession?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun stopRecording() {
        isRecording = false
        val clip = recorderSession?.stopAndRead()
        recorderSession = null
        if (clip != null) {
            onCaptured(clip, isPrivate, noteText.trim().ifBlank { null })
        } else {
            errorMsg = "Recording was empty"
        }
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            requestMicrophonePermission { granted ->
                hasPermission = granted
            }
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            elapsedSec = 0
            while (isRecording) {
                delay(1_000L)
                elapsedSec++
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            recorderSession?.cancel()
        }
    }

    AlertDialog(
        shape = SaltContours.Dialog,
        onDismissRequest = {
            recorderSession?.cancel()
            onDismiss()
        },
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(strings.captureVoice)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        tint = if (isPrivate) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!hasPermission) {
                    Text(strings.micPermissionPrompt, style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(
                        shape = SaltContours.Pill,
                        onClick = {
                            requestMicrophonePermission { granted -> hasPermission = granted }
                        },
                    ) { Text(strings.grantMicPermission) }
                } else {
                    val recordingEnergy = if (isRecording) extColors.energyCoral else extColors.energyEmerald
                    SaltEnergySurface(
                        modifier = Modifier.size(84.dp),
                        energy = recordingEnergy,
                        isEnergized = isRecording,
                        isHighlighted = true,
                        shape = CircleShape,
                        containerColor = recordingEnergy.soft,
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize().clip(CircleShape).clickable(
                                role = Role.Button,
                                onClickLabel = if (isRecording) strings.voiceRecordStop else strings.voiceRecordStart,
                            ) {
                                if (isRecording) {
                                    stopRecording()
                                } else {
                                    errorMsg = null
                                    val session = startVoiceRecording { err -> errorMsg = err }
                                    if (session != null) {
                                        recorderSession = session
                                        isRecording = true
                                    }
                                }
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = null,
                                tint = recordingEnergy.onSoft,
                                modifier = Modifier.size(36.dp),
                            )
                        }
                    }

                    val mins = elapsedSec / 60
                    val secs = elapsedSec % 60
                    val timeLabel = "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
                    Text(
                        text = if (isRecording) "$timeLabel · ${strings.voiceRecordingHint}" else strings.voiceRecordStart,
                        style = MaterialTheme.typography.titleSmall.saltTabularNums(),
                    )

                    OutlinedTextField(
                        value = noteText,
                        shape = SaltContours.Chip,
                        onValueChange = { noteText = it },
                        label = { Text(strings.captureText) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (isRecording) {
                Button(onClick = ::stopRecording, shape = SaltContours.Pill) { Text(strings.voiceRecordStop) }
            }
        },
        dismissButton = {
            TextButton(
                shape = SaltContours.Pill,
                onClick = {
                    recorderSession?.cancel()
                    onDismiss()
                },
            ) { Text(strings.cancel) }
        },
    )
}

@Composable
fun QuickTextCaptureDialog(
    initialPrivate: Boolean = false,
    onCaptured: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    var text by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(initialPrivate) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(strings.captureText)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        tint = if (isPrivate) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                }
            }
        },
        text = {
            OutlinedTextField(
                value = text,
                shape = SaltContours.Chip,
                onValueChange = { text = it },
                placeholder = { Text(strings.editorPlaceholder) },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                enabled = text.isNotBlank(),
                shape = SaltContours.Pill,
                onClick = { onCaptured(text, isPrivate) },
            ) { Text(strings.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.cancel) }
        },
    )
}

@Composable
fun InboxImageLightboxDialog(
    vaultPath: String,
    relPath: String,
    caption: String?,
    onDismiss: () -> Unit,
) {
    val bmp = rememberVaultImageBitmap(vaultPath = vaultPath, primaryRelPath = relPath)
    var scale by remember(relPath) { mutableStateOf(1f) }
    var offsetX by remember(relPath) { mutableStateOf(0f) }
    var offsetY by remember(relPath) { mutableStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = Color.Black.copy(alpha = 0.92f),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .pointerInput(relPath) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            if (scale <= 1.02f) {
                                offsetX = 0f
                                offsetY = 0f
                            } else {
                                offsetX += pan.x
                                offsetY += pan.y
                            }
                        }
                    },
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = caption,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY,
                            ),
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = Color.White)
                }
                caption?.takeIf { it.isNotBlank() }?.let { txt ->
                    Surface(
                        color = Color.Black.copy(alpha = 0.6f),
                        shape = SaltContours.Chip,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(20.dp),
                    ) {
                        Text(
                            text = txt,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
