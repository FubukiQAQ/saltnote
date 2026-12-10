package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.InboxItemViewDto
import com.saltnote.bridge.InboxKindDto
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.energyForHaloPreset
import com.saltnote.ui.theme.saltTabularNums

/**
 * Collapsible right-side Salt Tray (盐池抽屉) for Tablet & Desktop workspaces.
 * Supports one-click insertion into the active Canvas/Markdown note AND long-press direct Salt Halo extraction.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SaltTrayDrawer(
    state: SaltAppState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val unprocessed = remember(state.inboxItems.toList()) {
        state.inboxItems.filter { it.state == "unprocessed" }
    }
    var haloTargetItem by remember { mutableStateOf<InboxItemViewDto?>(null) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SaltFacetIcon(Icons.Rounded.Inbox, extColors.energyAmber, containerSize = 28.dp, iconSize = 15.dp)
                    Text(strings.saltTrayTitle, style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${unprocessed.size} ${strings.notesCountSuffix}",
                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AutoSyncStatusPill(
                        status = state.autoSyncStatus,
                        onClick = { state.triggerManualAutoSync() },
                    )
                }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = strings.close, modifier = Modifier.size(18.dp))
            }
        }
        SaltHairlineDivider()

        if (unprocessed.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                SaltEmptyState(
                    icon = Icons.Rounded.Inbox,
                    message = strings.inboxEmptyHint,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(unprocessed, key = { it.inboxId }) { item ->
                    val primaryRel = item.thumbAssetPath
                        ?: if (item.kind == InboxKindDto.PhotoNote) item.primaryAssetPath else null
                    val fallbackRel = if (item.kind == InboxKindDto.PhotoNote) item.primaryAssetPath else null
                    val bmp = rememberVaultImageBitmap(
                        vaultPath = state.client.vaultPath,
                        primaryRelPath = primaryRel,
                        fallbackRelPath = fallbackRel,
                    )
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SaltContours.Card)
                            .combinedClickable(
                                onClick = { state.consumeInboxIntoActivePage(item) },
                                onLongClick = {
                                    if (item.kind == InboxKindDto.PhotoNote) {
                                        haloTargetItem = item
                                    }
                                },
                            ),
                        shape = SaltContours.Card,
                        color = extColors.surfaceSection,
                        border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val (icon, energy) = when (item.kind) {
                                    InboxKindDto.PhotoNote -> Icons.Rounded.CameraAlt to extColors.energyCobalt
                                    InboxKindDto.VoiceMemo -> Icons.Rounded.GraphicEq to extColors.energyEmerald
                                    else -> Icons.Rounded.EditNote to extColors.energyAmber
                                }
                                SaltFacetIcon(icon, energy, containerSize = 24.dp, iconSize = 15.dp)
                                Text(
                                    text = formatUtcTimestamp(item.createdAtUtc).takeLast(5),
                                    style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (item.isPrivate) {
                                    Icon(
                                        Icons.Rounded.Lock,
                                        contentDescription = strings.privateLabel,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { state.deleteInboxItem(item.inboxId) },
                                    modifier = Modifier.size(22.dp),
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(14.dp))
                                }
                            }

                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = item.textNote,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(104.dp)
                                        .clip(SaltContours.Badge),
                                )
                            }

                            if (item.kind == InboxKindDto.VoiceMemo) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    val isPlaying = state.playingAudioInboxId == item.inboxId
                                    IconButton(
                                        onClick = { state.togglePlayInboxAudio(item) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = extColors.energyEmerald.core,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    val secs = (item.audioDurationMs / 1000).coerceAtLeast(1)
                                    Text("${secs}s", style = MaterialTheme.typography.labelMedium.saltTabularNums())
                                }
                            }

                            val displaySnippet = item.textNote
                                ?: item.summaryText
                                ?: item.transcriptText
                            displaySnippet?.takeIf { it.isNotBlank() }?.let { txt ->
                                Text(
                                    text = txt,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            state.inboxSuggestions[item.inboxId]?.let { suggestion ->
                                val consume = { state.consumeInboxIntoSuggestedPage(item, suggestion) }
                                SaltAssistChip(
                                    onClick = consume,
                                    label = {
                                        Text(
                                            text = strings.inboxSuggestedPagePrefix + suggestion.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth().semantics {
                                        onClick(label = strings.inboxConsumeSuggested) {
                                            consume()
                                            true
                                        }
                                    },
                                    trailingIcon = { Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(14.dp)) },
                                    energy = extColors.energyCobalt,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = { state.consumeInboxIntoActivePage(item) },
                                    modifier = Modifier.weight(1f),
                                    shape = SaltContours.Pill,
                                ) {
                                    Text(strings.insertIntoPage, style = MaterialTheme.typography.labelMedium)
                                }
                                if (item.kind == InboxKindDto.PhotoNote) {
                                    IconButton(
                                        onClick = { haloTargetItem = item },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.AutoAwesome,
                                            contentDescription = strings.haloExtractPromptTitle,
                                            tint = extColors.energyMineral.core,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    haloTargetItem?.let { target ->
        AlertDialog(
            onDismissRequest = { haloTargetItem = null },
            shape = SaltContours.Dialog,
            title = { Text(strings.haloExtractPromptTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val presets = listOf(
                        "builtin.mineral_ocr" to strings.calloutMineralTitle,
                        "builtin.glacier_card" to strings.calloutGlacierTitle,
                        "builtin.amber_expand" to strings.calloutAmberTitle,
                        "builtin.emerald_tutor" to strings.socraticTutorChip,
                    )
                    presets.forEach { (presetId, label) ->
                        val energy = extColors.energyForHaloPreset(presetId)
                        FilledTonalButton(
                            onClick = {
                                state.triggerInboxDirectHalo(target, presetId)
                                haloTargetItem = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = SaltContours.Pill,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = energy.soft,
                                contentColor = energy.onSoft,
                            ),
                        ) {
                            SaltLuminousOrb(energy.core, energy.luminous, pulsing = false, size = 10.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { haloTargetItem = null }, shape = SaltContours.Pill) { Text(strings.cancel) }
            },
        )
    }
}
