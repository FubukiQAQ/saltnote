package com.saltnote.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MergeType
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.state.ActiveCrystalBubble
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.energyForHaloPreset
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SaltHaloCrystalOverlay(
    bubble: ActiveCrystalBubble,
    onToggleCollapse: () -> Unit,
    onDeleteHalo: () -> Unit = {},
    onCloseAndCancel: () -> Unit,
    onFuseIntoBody: () -> Unit,
    onImportCards: () -> Unit,
    onRemoveDraftCard: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    onSendFollowUp: (String) -> Unit = {},
    onQuickAction: (String) -> Unit = {},
    onCrystallizeCards: () -> Unit = {},
    onOpenCitation: (String) -> Unit = {},
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val energy = extColors.energyForHaloPreset(bubble.presetId)
    val isGlacierCard = bubble.presetId == "builtin.glacier_card"
    val isEmeraldTutor = bubble.presetId == "builtin.emerald_tutor"
    val canContinue = !bubble.isStreaming && bubble.errorMessage == null && bubble.persistedHalo != null
    val controlsEnabled = !bubble.isExtractingMisconception && !bubble.isImportingCards
    var followUp by remember(bubble.persistedHalo?.haloId) { mutableStateOf("") }
    val presetDisplayName = when (bubble.presetId) {
        "builtin.amber_expand" -> strings.haloAmberShort
        "builtin.glacier_card" -> strings.haloGlacierShort
        "builtin.mineral_ocr" -> strings.haloMineralShort
        "builtin.emerald_tutor" -> strings.haloEmeraldShort
        else -> bubble.presetName
    }
    var showRawFallback by remember(bubble.presetId, bubble.persistedHalo?.haloId) { mutableStateOf(false) }

    SaltEnergySurface(
        modifier = modifier.widthIn(min = 300.dp, max = 460.dp),
        energy = energy,
        isEnergized = bubble.isStreaming,
        isHighlighted = !bubble.isStreaming && bubble.errorMessage == null,
        shape = SaltContours.Section,
        containerColor = extColors.floatingChromeBg,
        shadowElevation = 12.dp,
        showTopAura = true,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(energy.soft.copy(alpha = 0.55f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SaltFacetIcon(
                    icon = when {
                        isEmeraldTutor -> Icons.Rounded.Psychology
                        isGlacierCard -> Icons.Rounded.Style
                        else -> Icons.Rounded.AutoAwesome
                    },
                    energy = energy,
                    containerSize = 30.dp,
                    iconSize = 16.dp,
                    active = true,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = presetDisplayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = energy.onSoft,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                SaltLuminousOrb(
                    color = energy.core,
                    luminousColor = energy.luminous,
                    pulsing = bubble.isStreaming,
                    size = 9.dp,
                )
                Spacer(Modifier.width(6.dp))
                if (!bubble.isStreaming && bubble.persistedHalo != null) {
                    IconButton(onClick = onDeleteHalo, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = strings.deleteHaloDesc,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
                IconButton(onClick = onToggleCollapse, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = if (bubble.isCollapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                        contentDescription = strings.collapseBubbleDesc,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onCloseAndCancel, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = strings.closeAndCancelBubbleDesc,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (bubble.isStreaming) {
                SaltEnergyProgressBar(
                    modifier = Modifier.progressSemantics(),
                    energy = energy,
                    height = 3.5.dp,
                )
            } else {
                SaltHairlineDivider()
            }

            AnimatedVisibility(visible = !bubble.isCollapsed) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (bubble.errorMessage != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Text(
                                    text = bubble.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    } else {
                        val scroll = rememberScrollState()
                        val showHistory = bubble.thread.size > 1
                        LaunchedEffect(bubble.markdown, bubble.thread.size) {
                            if (showHistory) scroll.scrollTo(scroll.maxValue)
                        }
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(scroll),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (showHistory) {
                                bubble.thread.forEachIndexed { index, turn ->
                                    if (!(isGlacierCard && index == 1 && turn.role == "assistant")) {
                                        if (turn.role == "user") {
                                            Surface(
                                                modifier = Modifier.align(Alignment.End),
                                                shape = SaltContours.Card,
                                                color = energy.soft,
                                            ) {
                                                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                                    Text(
                                                        strings.haloUserTurnLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = energy.onSoft,
                                                    )
                                                    Text(turn.content, style = MaterialTheme.typography.bodySmall)
                                                }
                                            }
                                        } else {
                                            MarkdownContent(turn.content, compact = true)
                                        }
                                    }
                                }
                            }
                            if ((showHistory && bubble.isStreaming) || (!showHistory && !isGlacierCard)) {
                                if (bubble.markdown.isBlank() && bubble.isStreaming) {
                                    Text(strings.generatingEllipsis, style = MaterialTheme.typography.bodySmall)
                                } else if (bubble.markdown.isNotBlank()) {
                                    MarkdownContent(bubble.markdown, compact = true)
                                }
                            }

                            if ((isGlacierCard && !bubble.isStreaming) ||
                                (isEmeraldTutor && bubble.cardDrafts.isNotEmpty())
                            ) {
                                CrystalDraftCards(
                                    bubble = bubble,
                                    onRemoveDraftCard = onRemoveDraftCard,
                                    energy = energy,
                                )
                                if (isGlacierCard && bubble.cardDrafts.isEmpty() && bubble.markdown.isNotBlank()) {
                                    TextButton(
                                        onClick = { showRawFallback = !showRawFallback },
                                        shape = SaltContours.Pill,
                                    ) {
                                        Text(if (showRawFallback) strings.hideRawOutput else strings.viewRawOutput)
                                    }
                                    if (showRawFallback) {
                                        Text(
                                            bubble.markdown,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = SaltTheme.fonts.mono),
                                        )
                                    }
                                }
                            } else if (isGlacierCard && !showHistory) {
                                Text(strings.extractingCardsEllipsis, style = MaterialTheme.typography.bodySmall)
                            }
                            LearningCitationChips(
                                bubble.citations + bubble.thread.flatMap { it.citations },
                                onOpenCitation,
                            )
                        }
                    }

                    if (canContinue) {
                        if (!isGlacierCard) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (isEmeraldTutor) {
                                    SaltAssistChip(
                                        onClick = { onQuickAction("next_hint") },
                                        enabled = controlsEnabled,
                                        label = { Text(strings.haloQuickNextHint) },
                                        energy = energy,
                                    )
                                    SaltAssistChip(
                                        onClick = { onQuickAction("reveal_solution") },
                                        enabled = controlsEnabled,
                                        label = { Text(strings.haloQuickRevealSolution) },
                                        energy = energy,
                                    )
                                    SaltAssistChip(
                                        onClick = onCrystallizeCards,
                                        enabled = controlsEnabled,
                                        label = {
                                            Text(if (bubble.isExtractingMisconception) strings.crystallizingCards
                                                else strings.crystallizeMisconceptionCards)
                                        },
                                        energy = energy,
                                    )
                                } else {
                                    listOf(
                                        "example" to strings.haloQuickExample,
                                        "simplify" to strings.haloQuickSimplify,
                                        "quiz" to strings.haloQuickQuiz,
                                    ).forEach { (action, label) ->
                                        SaltAssistChip(
                                            onClick = { onQuickAction(action) },
                                            label = { Text(label) },
                                            energy = energy,
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OutlinedTextField(
                                value = followUp,
                                onValueChange = { followUp = it },
                                placeholder = { Text(strings.haloFollowUpPlaceholder) },
                                maxLines = 3,
                                enabled = controlsEnabled,
                                modifier = Modifier.weight(1f),
                                shape = SaltContours.Card,
                            )
                            IconButton(
                                enabled = controlsEnabled && followUp.isNotBlank(),
                                onClick = {
                                    onSendFollowUp(followUp.trim())
                                    followUp = ""
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, strings.haloSendDesc, tint = energy.core)
                            }
                        }
                    }

                    if (!bubble.isStreaming && bubble.errorMessage == null && bubble.markdown.isNotBlank()) {
                        val showImport = (isGlacierCard || isEmeraldTutor) && bubble.cardDrafts.isNotEmpty()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (showImport) {
                                Button(
                                    onClick = onImportCards,
                                    enabled = !bubble.cardsImported && controlsEnabled,
                                    shape = SaltContours.Pill,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = energy.core,
                                        contentColor = if (energy.core.luminance() > 0.179f) Color.Black else Color.White,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Style, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (bubble.cardsImported) strings.importedToFsrs else strings.importToFsrs)
                                }
                            }
                            FilledTonalButton(
                                onClick = onFuseIntoBody,
                                enabled = controlsEnabled && !bubble.fused && bubble.persistedHalo != null,
                                shape = SaltContours.Pill,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = energy.soft,
                                    contentColor = energy.onSoft,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.MergeType, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                val label = when {
                                    showImport && bubble.fused -> strings.insertedBodyShort
                                    showImport -> strings.insertBodyShort
                                    bubble.fused -> strings.fusedIntoBody
                                    else -> strings.fuseIntoBody
                                }
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CrystalDraftCards(
    bubble: ActiveCrystalBubble,
    onRemoveDraftCard: (Int) -> Unit,
    energy: SaltEnergyPair,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    if (bubble.cardDrafts.isEmpty()) {
        Text(strings.noValidCardsMessage, style = MaterialTheme.typography.bodySmall)
        return
    }
    Text(
        "${strings.extractedCardsPrefix}${bubble.cardDrafts.size}${strings.extractedCardsSuffix}",
        style = MaterialTheme.typography.labelMedium.saltTabularNums(),
        color = energy.core,
    )
    bubble.cardDrafts.forEachIndexed { index, draft ->
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = SaltContours.Chip,
            color = extColors.surfaceSubtle,
            border = BorderStroke(1.dp, extColors.cardBorderSubtle),
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${strings.cardPrefix}${index + 1}",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                        color = energy.core,
                    )
                    if (!bubble.cardsImported && !bubble.isImportingCards && !bubble.isStreaming &&
                        !bubble.isExtractingMisconception && bubble.cardDrafts.size > 1
                    ) {
                        IconButton(onClick = { onRemoveDraftCard(index) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, strings.removeDraftCardDesc, Modifier.size(16.dp))
                        }
                    }
                }
                MarkdownContent(draft.front, compact = true)
                SaltHairlineDivider()
                MarkdownContent(draft.back, compact = true)
            }
        }
    }
}
