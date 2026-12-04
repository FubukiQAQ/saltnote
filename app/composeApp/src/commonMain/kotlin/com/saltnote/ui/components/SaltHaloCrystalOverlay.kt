package com.saltnote.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.state.ActiveCrystalBubble
import com.saltnote.ui.theme.SaltTheme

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
    val accent = when (bubble.presetId) {
        "builtin.amber_expand" -> extColors.haloAmber
        "builtin.glacier_card" -> extColors.haloGlacier
        "builtin.mineral_ocr" -> extColors.haloMineral
        "builtin.emerald_tutor" -> extColors.haloEmerald
        else -> MaterialTheme.colorScheme.primary
    }
    val softAccent = when (bubble.presetId) {
        "builtin.amber_expand" -> extColors.haloAmberSoft
        "builtin.glacier_card" -> extColors.haloGlacierSoft
        "builtin.mineral_ocr" -> extColors.haloMineralSoft
        "builtin.emerald_tutor" -> extColors.haloEmeraldSoft
        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    }
    var showRawFallback by remember(bubble.presetId, bubble.persistedHalo?.haloId) { mutableStateOf(false) }

    val pulseTransition = rememberInfiniteTransition(label = "halo-crystal-pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo-border-alpha",
    )
    val activeBorderAlpha = if (bubble.isStreaming) pulseAlpha else 0.72f

    Surface(
        modifier = modifier.widthIn(min = 300.dp, max = 460.dp),
        shape = MaterialTheme.shapes.large,
        color = extColors.floatingChromeBg,
        shadowElevation = 10.dp,
        border = BorderStroke(1.5.dp, accent.copy(alpha = activeBorderAlpha)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Subtle Salt Crystal top aura header
            Surface(
                color = softAccent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Rotated diamond Salt Crystal motif
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .rotate(45f)
                            .clip(RoundedCornerShape(2.dp))
                            .background(accent),
                    )
                    Spacer(Modifier.width(10.dp))
                    Icon(
                        imageVector = when {
                            isEmeraldTutor -> Icons.Rounded.Psychology
                            isGlacierCard -> Icons.Rounded.Style
                            else -> Icons.Rounded.AutoAwesome
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = presetDisplayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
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
            }

            if (bubble.isStreaming) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = accent,
                    trackColor = softAccent,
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
                                                shape = MaterialTheme.shapes.medium,
                                                color = softAccent,
                                            ) {
                                                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                                    Text(strings.haloUserTurnLabel, style = MaterialTheme.typography.labelSmall)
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
                                    accent = accent,
                                )
                                if (isGlacierCard && bubble.cardDrafts.isEmpty() && bubble.markdown.isNotBlank()) {
                                    TextButton(onClick = { showRawFallback = !showRawFallback }) {
                                        Text(if (showRawFallback) strings.hideRawOutput else strings.viewRawOutput)
                                    }
                                    if (showRawFallback) {
                                        Text(
                                            bubble.markdown,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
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
                                    )
                                    SaltAssistChip(
                                        onClick = { onQuickAction("reveal_solution") },
                                        enabled = controlsEnabled,
                                        label = { Text(strings.haloQuickRevealSolution) },
                                    )
                                    SaltAssistChip(
                                        onClick = onCrystallizeCards,
                                        enabled = controlsEnabled,
                                        label = {
                                            Text(if (bubble.isExtractingMisconception) strings.crystallizingCards
                                                else strings.crystallizeMisconceptionCards)
                                        },
                                    )
                                } else {
                                    listOf(
                                        "example" to strings.haloQuickExample,
                                        "simplify" to strings.haloQuickSimplify,
                                        "quiz" to strings.haloQuickQuiz,
                                    ).forEach { (action, label) ->
                                        SaltAssistChip(onClick = { onQuickAction(action) }, label = { Text(label) })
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
                            )
                            IconButton(
                                enabled = controlsEnabled && followUp.isNotBlank(),
                                onClick = {
                                    onSendFollowUp(followUp.trim())
                                    followUp = ""
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Send, strings.haloSendDesc, tint = accent)
                            }
                        }
                    }

                    if (!bubble.isStreaming && bubble.errorMessage == null && bubble.markdown.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if ((isGlacierCard || isEmeraldTutor) && bubble.cardDrafts.isNotEmpty()) {
                                Button(
                                    onClick = onImportCards,
                                    enabled = !bubble.cardsImported && controlsEnabled,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Style, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (bubble.cardsImported) strings.importedToFsrs else strings.importToFsrs)
                                }
                                FilledTonalButton(
                                    onClick = onFuseIntoBody,
                                    enabled = controlsEnabled && !bubble.fused && bubble.persistedHalo != null,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.MergeType, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (bubble.fused) strings.insertedBodyShort else strings.insertBodyShort)
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = onFuseIntoBody,
                                    enabled = controlsEnabled && !bubble.fused && bubble.persistedHalo != null,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.MergeType, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (bubble.fused) strings.fusedIntoBody else strings.fuseIntoBody)
                                }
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
    accent: androidx.compose.ui.graphics.Color,
) {
    val strings = LocalSaltStrings.current
    if (bubble.cardDrafts.isEmpty()) {
        Text(strings.noValidCardsMessage, style = MaterialTheme.typography.bodySmall)
        return
    }
    Text(
        "${strings.extractedCardsPrefix}${bubble.cardDrafts.size}${strings.extractedCardsSuffix}",
        style = MaterialTheme.typography.labelMedium,
        color = accent,
    )
    bubble.cardDrafts.forEachIndexed { index, draft ->
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${strings.cardPrefix}${index + 1}", Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium, color = accent)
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
