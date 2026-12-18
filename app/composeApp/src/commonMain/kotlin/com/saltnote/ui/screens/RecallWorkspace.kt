package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.*
import com.saltnote.ui.components.PageTransform
import com.saltnote.ui.components.StrokeGeometry
import com.saltnote.ui.components.StudyInkSurface
import com.saltnote.ui.components.StudyInkTool
import com.saltnote.ui.components.displayTitle
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.platform.PlatformBackHandler
import com.saltnote.ui.platform.decodeBase64ImageBitmap
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.state.InkSaveStatus
import com.saltnote.ui.state.RECALL_CANVAS_HEIGHT
import com.saltnote.ui.state.RECALL_CANVAS_WIDTH
import com.saltnote.ui.state.RecallCompactTab
import com.saltnote.ui.state.RecallState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.formatInitialRanges
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

private val RECALL_INK_COLORS = listOf(
    0xFF1F2937L,
    0xFF006B58L,
    0xFF2563EBL,
    0xFFDC2626L,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecallWorkspace(
    state: RecallState,
    stylusOnlyMode: Boolean,
    onClose: () -> Unit,
    outputLanguageHint: String? = null,
    onRequestAiCompare: (() -> Unit)? = { state.openAiCompareDialog(outputLanguageHint) },
    aiExtraContent: (@Composable () -> Unit)? = null,
) {
    val labels = LocalSaltStrings.current.v08BetaStrings
    var findingDialogDraft by remember(state) { mutableStateOf<FindingEditorState?>(null) }

    PlatformBackHandler(
        enabled = !state.showExitGuard && !state.showBlankConfirm && !state.showHintModal &&
            !state.showCommitDialog && !state.showDeleteRecordConfirm &&
            !state.showAiPreviewDialog && findingDialogDraft == null,
    ) {
        state.requestBackOrExit(onClose)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tier = resolveWindowTier(maxWidth.value)
        val expanded = tier != WindowTier.Compact
        Surface(
            modifier = Modifier.fillMaxSize().testTag("recall-workspace"),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize()) {
                RecallTopBar(
                    state = state,
                    labels = labels,
                    onBack = { state.requestBackOrExit(onClose) },
                )
                HorizontalDivider(color = SaltTheme.colors.hairlineDivider)

                if (state.revisionConflict) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        shape = SaltContours.Card,
                        color = SaltTheme.colors.energyCoral.soft,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                labels.recallRevisionConflict,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = state::reloadCurrentAttempt,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("recall-reload-btn"),
                            ) {
                                Text(labels.recallReloadDraft)
                            }
                        }
                    }
                }

                state.errorMessage?.let { msg ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        shape = SaltContours.Card,
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                val attempt = state.activeAttempt
                when {
                    attempt == null -> RecallSetupAndHistoryView(
                        state = state,
                        labels = labels,
                        expanded = expanded,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    attempt.phase == RecallPhaseDto.Answering -> RecallAnsweringView(
                        state = state,
                        labels = labels,
                        expanded = expanded,
                        stylusOnlyMode = stylusOnlyMode,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    else -> RecallRevealedAndReviewView(
                        state = state,
                        attempt = attempt,
                        labels = labels,
                        expanded = expanded,
                        onAddFinding = { pageIdx, excerpt, anchor ->
                            findingDialogDraft = FindingEditorState(
                                findingId = null,
                                kind = RecallFindingKindDto.Missing,
                                pageIndex = pageIdx,
                                excerpt = excerpt,
                                anchor = anchor,
                                explanation = "",
                                correction = "",
                                createCard = false,
                                cardFront = "",
                                cardBack = "",
                            )
                        },
                        onEditFinding = { f ->
                            findingDialogDraft = FindingEditorState(
                                findingId = f.findingId,
                                kind = f.kind,
                                pageIndex = f.evidencePageIndex,
                                excerpt = f.evidenceExcerpt,
                                anchor = f.evidenceAnchor,
                                explanation = f.explanation,
                                correction = f.correction,
                                createCard = f.cardDraft?.selected == true,
                                cardFront = f.cardDraft?.front.orEmpty(),
                                cardBack = f.cardDraft?.back.orEmpty(),
                                originalSource = f.source,
                                isPendingAiSuggestion = false,
                            )
                        },
                        onEditAiSuggestion = { f ->
                            findingDialogDraft = FindingEditorState(
                                findingId = f.findingId,
                                kind = f.kind,
                                pageIndex = f.evidencePageIndex,
                                excerpt = f.evidenceExcerpt,
                                anchor = f.evidenceAnchor,
                                explanation = f.explanation,
                                correction = f.correction,
                                createCard = f.cardDraft != null,
                                cardFront = f.cardDraft?.front.orEmpty(),
                                cardBack = f.cardDraft?.back.orEmpty(),
                                originalSource = RecallFindingSourceDto.AiEdited,
                                isPendingAiSuggestion = true,
                            )
                        },
                        onRequestAiCompare = onRequestAiCompare,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (state.showBlankConfirm) {
        AlertDialog(
            modifier = Modifier.testTag("recall-blank-confirm"),
            onDismissRequest = state::dismissBlankConfirm,
            shape = SaltContours.Dialog,
            title = { Text(labels.recallBlankConfirmTitle) },
            text = { Text(labels.recallBlankConfirmMessage) },
            confirmButton = {
                Button(
                    onClick = state::confirmBlankReveal,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-blank-confirm-yes"),
                ) { Text(labels.recallRevealAction) }
            },
            dismissButton = {
                TextButton(
                    onClick = state::dismissBlankConfirm,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(labels.cancel) }
            },
        )
    }

    if (state.showExitGuard) {
        AlertDialog(
            modifier = Modifier.testTag("recall-exit-guard"),
            onDismissRequest = state::dismissExitGuard,
            shape = SaltContours.Dialog,
            title = { Text(labels.recallExitGuardTitle) },
            text = { Text(labels.recallExitGuardMessage) },
            confirmButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = { state.discardActiveDraft(onClose) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-exit-discard"),
                    ) {
                        Text(labels.recallDiscardDraft, color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedButton(
                        onClick = { state.saveDraftAndExit(onClose) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-exit-save-draft"),
                    ) {
                        Text(labels.recallSaveDraftAndExit)
                    }
                    Button(
                        onClick = state::dismissExitGuard,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-exit-continue"),
                    ) {
                        Text(labels.recallContinueAnswering)
                    }
                }
            },
        )
    }

    if (state.showHintModal) {
        AlertDialog(
            modifier = Modifier.testTag("recall-hint-dialog"),
            onDismissRequest = state::closeHintModal,
            shape = SaltContours.Dialog,
            title = { Text(labels.recallHintDialogTitle) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        labels.recallHintWarning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (state.hintLoading) {
                        Text(labels.loadingText, style = MaterialTheme.typography.bodySmall)
                    } else if (state.hintSnippets.isEmpty()) {
                        Text(labels.noTextLayer, style = MaterialTheme.typography.bodySmall)
                    } else {
                        state.hintSnippets.forEach { (pageIdx, snippet) ->
                            Surface(
                                shape = SaltContours.Card,
                                color = SaltTheme.colors.surfaceSubtle,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        labels.pageLabel.replace("{page}", (pageIdx + 1).toString()),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    Text(snippet.ifBlank { labels.noTextLayer }, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = state::closeHintModal,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-hint-close"),
                ) { Text(labels.close) }
            },
        )
    }

    findingDialogDraft?.let { editor ->
        RecallFindingEditorDialog(
            initial = editor,
            labels = labels,
            onDismiss = { findingDialogDraft = null },
            onSave = { updated ->
                if (updated.findingId == null) {
                    state.addManualFinding(
                        kind = updated.kind,
                        pageIndex = updated.pageIndex,
                        excerpt = updated.excerpt,
                        anchor = updated.anchor,
                        explanation = updated.explanation,
                        correction = updated.correction,
                        createCard = updated.createCard,
                        cardFront = updated.cardFront,
                        cardBack = updated.cardBack,
                    )
                } else if (updated.isPendingAiSuggestion) {
                    state.adoptEditedAiSuggestion(
                        originalFindingId = updated.findingId,
                        kind = updated.kind,
                        pageIndex = updated.pageIndex,
                        excerpt = updated.excerpt,
                        anchor = updated.anchor,
                        explanation = updated.explanation,
                        correction = updated.correction,
                        createCard = updated.createCard,
                        cardFront = updated.cardFront,
                        cardBack = updated.cardBack,
                    )
                } else {
                    state.updateFinding(updated.findingId) { existing ->
                        val nextSource = if (existing.source == RecallFindingSourceDto.AiAdopted) {
                            RecallFindingSourceDto.AiEdited
                        } else existing.source
                        existing.copy(
                            kind = updated.kind,
                            source = nextSource,
                            explanation = updated.explanation.trim(),
                            correction = updated.correction.trim(),
                            accepted = true,
                            cardDraft = if (updated.createCard && updated.cardFront.isNotBlank() && updated.cardBack.isNotBlank()) {
                                (existing.cardDraft ?: RecallCardDraftDto(front = "", back = "")).copy(
                                    front = updated.cardFront.trim(),
                                    back = updated.cardBack.trim(),
                                    selected = true,
                                    targetAnchor = updated.anchor ?: existing.cardDraft?.targetAnchor,
                                )
                            } else {
                                existing.cardDraft?.copy(selected = false)
                            },
                        )
                    }
                }
                findingDialogDraft = null
            },
        )
    }

    if (state.showCommitDialog) {
        RecallCommitPreviewDialog(
            state = state,
            labels = labels,
            onDismiss = state::dismissCommitPreview,
            onConfirm = { state.commitToVault(labels.recallCommittedBanner) },
        )
    }

    if (state.showDeleteRecordConfirm) {
        AlertDialog(
            modifier = Modifier.testTag("recall-delete-record-dialog"),
            onDismissRequest = state::dismissDeleteSavedRecord,
            shape = SaltContours.Dialog,
            title = { Text(labels.recallDeleteRecordAction) },
            text = { Text(labels.recallDeleteRecordConfirm) },
            confirmButton = {
                Button(
                    onClick = state::confirmDeleteSavedRecord,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-delete-record-confirm"),
                ) {
                    Text(labels.recallDeleteRecordAction)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = state::dismissDeleteSavedRecord,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(labels.cancel) }
            },
        )
    }

    if (state.showAiPreviewDialog) {
        RecallAiPreviewDialog(
            state = state,
            labels = labels,
            outputLanguageHint = outputLanguageHint,
        )
    }

    aiExtraContent?.invoke()
}

@Composable
private fun RecallTopBar(
    state: RecallState,
    labels: SaltV08BetaStrings,
    onBack: () -> Unit,
) {
    val attempt = state.activeAttempt
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(48.dp).testTag("recall-back-btn"),
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, labels.back)
        }
        Column(Modifier.weight(1f)) {
            Text(
                "${labels.recallTitle} · ${state.material.material.displayTitle()}",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (attempt != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val phaseBadge = when (attempt.phase) {
                        RecallPhaseDto.Answering -> labels.recallClosedBookBadge
                        RecallPhaseDto.Saved -> labels.saved
                        else -> labels.recallFrozenHint
                    }
                    Text(
                        "$phaseBadge · ${formatInitialRanges(attempt.scope.pageRanges)}",
                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (attempt.assisted) {
                        Surface(
                            shape = SaltContours.Pill,
                            color = SaltTheme.colors.energyAmber.soft,
                        ) {
                            Text(
                                labels.atlasAssistedTag,
                                style = MaterialTheme.typography.labelSmall,
                                color = SaltTheme.colors.energyAmber.onSoft,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
        if (attempt != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(end = 8.dp),
            ) {
                Icon(Icons.Rounded.Timer, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    formatDurationMmSs(state.elapsedMs, attempt.timerSeconds),
                    style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                    modifier = Modifier.testTag("recall-timer-display"),
                )
                if (attempt.phase != RecallPhaseDto.Saved) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        when (state.saveStatus) {
                            InkSaveStatus.Saving -> labels.saving
                            InkSaveStatus.Saved -> labels.saved
                            InkSaveStatus.Retry -> labels.retry
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("recall-save-status"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallSetupAndHistoryView(
    state: RecallState,
    labels: SaltV08BetaStrings,
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val content: @Composable (Modifier) -> Unit = { colMod ->
        Column(
            modifier = colMod.verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = SaltContours.Card,
                color = SaltTheme.colors.surfaceSubtle,
                border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(labels.recallNewAction, style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = state.setupRangeText,
                        onValueChange = { state.setupRangeText = it },
                        label = { Text(labels.recallScopePagesLabel) },
                        supportingText = { Text(labels.recallScopeHint) },
                        isError = state.setupError != null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("recall-scope-input"),
                    )
                    OutlinedTextField(
                        value = state.setupQuestion,
                        onValueChange = { state.setupQuestion = it },
                        label = { Text(labels.recallQuestionLabel) },
                        placeholder = { Text(labels.recallQuestionPlaceholder) },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("recall-question-input"),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            labels.recallTimerLabel,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 4.dp),
                        )
                        listOf(null, 2, 5, 10).forEach { mins ->
                            val isSelected = state.setupTimerMinutes == mins
                            val text = if (mins == null) labels.recallTimerOff else labels.recallTimerMinutes.replace("{min}", mins.toString())
                            Surface(
                                shape = SaltContours.Pill,
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else SaltTheme.colors.cardBorderSubtle),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { selected = isSelected }
                                    .clickable { state.setupTimerMinutes = mins },
                            ) {
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
                                    Text(text, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    Button(
                        onClick = { state.startNewRecall() },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("recall-start-btn"),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(labels.recallStartAction)
                    }
                }
            }

            if (state.drafts.isNotEmpty()) {
                Text(labels.recallDraftsSection, style = MaterialTheme.typography.titleSmall)
                state.drafts.forEach { draft ->
                    RecallSummaryRow(
                        summary = draft,
                        labels = labels,
                        actionLabel = labels.recallResumeAction,
                        tag = "recall-resume-${draft.attemptId}",
                        onClick = { state.openAttempt(draft.attemptId) },
                    )
                }
            }

            Text(labels.recallHistorySection, style = MaterialTheme.typography.titleSmall)
            if (state.history.isEmpty()) {
                Text(
                    labels.recallHistoryEmpty,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val grouped = state.history.groupBy { it.sourceHash }
                grouped.forEach { (hash, records) ->
                    if (grouped.size > 1) {
                        Text(
                            hash.take(12),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    records.forEach { rec ->
                        RecallSummaryRow(
                            summary = rec,
                            labels = labels,
                            actionLabel = labels.atlasViewOriginal,
                            tag = "recall-history-${rec.attemptId}",
                            onClick = { state.openAttempt(rec.attemptId) },
                        )
                    }
                }
            }
        }
    }

    if (expanded) {
        Box(modifier, contentAlignment = Alignment.TopCenter) {
            content(Modifier.fillMaxHeight().fillMaxWidth(0.75f))
        }
    } else {
        content(modifier)
    }
}

@Composable
private fun RecallSummaryRow(
    summary: RecallAttemptSummaryDto,
    labels: SaltV08BetaStrings,
    actionLabel: String,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = SaltContours.Card,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                if (summary.isSavedInVault) Icons.Rounded.History else Icons.Rounded.Create,
                null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    summary.question.ifBlank {
                        "${labels.recallTitle} · ${formatInitialRanges(summary.scope.pageRanges)}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildList {
                        add(labels.pageLabel.replace("{page}", formatInitialRanges(summary.scope.pageRanges)))
                        add(formatUtcTimestamp(summary.updatedAtUtc))
                        if (summary.assisted) add(labels.atlasAssistedTag)
                        if (summary.missingCount > 0 || summary.cardCount > 0) {
                            add(
                                labels.atlasRecallGapsAndCards
                                    .replace("{gaps}", summary.missingCount.toString())
                                    .replace("{cards}", summary.cardCount.toString()),
                            )
                        }
                    }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(actionLabel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallAnsweringView(
    state: RecallState,
    labels: SaltV08BetaStrings,
    expanded: Boolean,
    stylusOnlyMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val attempt = state.activeAttempt ?: return
    Column(modifier.fillMaxSize()) {
        // Closed-book toolbar (strictly zero source preview, annotations, backlinks, or Halo)
        Surface(
            color = SaltTheme.colors.surfaceSubtle,
            modifier = Modifier.fillMaxWidth(),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = SaltContours.Pill,
                    color = SaltTheme.colors.energyCobalt.soft,
                    modifier = Modifier.align(Alignment.CenterVertically),
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Lock, null, Modifier.size(14.dp), tint = SaltTheme.colors.energyCobalt.onSoft)
                        Text(
                            labels.recallClosedBookBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = SaltTheme.colors.energyCobalt.onSoft,
                            modifier = Modifier.testTag("recall-closed-book-badge"),
                        )
                    }
                }
                ToolToggleChip(
                    label = labels.penTool,
                    selected = state.inkTool == StudyInkTool.Pen,
                    tag = "recall-tool-pen",
                    onClick = { state.inkTool = StudyInkTool.Pen },
                )
                ToolToggleChip(
                    label = labels.eraserTool,
                    selected = state.inkTool == StudyInkTool.Eraser,
                    tag = "recall-tool-eraser",
                    onClick = { state.inkTool = StudyInkTool.Eraser },
                )
                RECALL_INK_COLORS.forEach { argb ->
                    val chosen = state.inkColor == argb && state.inkTool == StudyInkTool.Pen
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clickable {
                                state.inkColor = argb
                                state.inkTool = StudyInkTool.Pen
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = SaltContours.Pill,
                            color = Color(argb),
                            border = BorderStroke(if (chosen) 2.5.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else Color.White),
                            modifier = Modifier.size(if (chosen) 24.dp else 18.dp),
                        ) {}
                    }
                }
                IconButton(
                    onClick = state::undoInk,
                    enabled = state.canUndo,
                    modifier = Modifier.size(48.dp).testTag("recall-undo-btn"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, labels.undo)
                }
                IconButton(
                    onClick = state::redoInk,
                    enabled = state.canRedo,
                    modifier = Modifier.size(48.dp).testTag("recall-redo-btn"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Redo, labels.redo)
                }
                OutlinedButton(
                    onClick = state::openExplicitHint,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-hint-btn"),
                ) {
                    Icon(Icons.Rounded.Lightbulb, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(labels.recallViewHint)
                }
                Button(
                    onClick = state::requestReveal,
                    enabled = !state.busy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-reveal-btn"),
                ) {
                    Icon(Icons.Rounded.Visibility, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(labels.recallRevealAction)
                }
            }
        }

        if (attempt.question.isNotBlank()) {
            Text(
                attempt.question,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        val renderStrokes = remember(state.strokes) {
            state.strokes.map { s ->
                StrokeGeometry.buildOptimisticRenderStroke(
                    s.strokeId, s.brushKind, s.colorArgb, s.baseWidth,
                    s.points.map { StrokeSample(it.x, it.y, it.pressure, it.dtMs) },
                )
            }
        }

        if (expanded) {
            Row(Modifier.weight(1f).fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RecallInkPad(
                    strokes = renderStrokes,
                    tool = state.inkTool,
                    color = Color(state.inkColor),
                    width = state.inkWidth,
                    stylusOnlyMode = stylusOnlyMode,
                    onStrokeCompleted = state::commitInkPaths,
                    onEraserMove = { state.eraseAt(it) },
                    onInkingChanged = { state.isInking = it },
                    modifier = Modifier.weight(1.25f).fillMaxHeight().testTag("recall-blank-canvas"),
                )
                OutlinedTextField(
                    value = state.answerText,
                    onValueChange = state::updateAnswerText,
                    placeholder = { Text(labels.recallAnswerPlaceholder) },
                    modifier = Modifier.weight(1f).fillMaxHeight().testTag("recall-answer-input"),
                )
            }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecallInkPad(
                    strokes = renderStrokes,
                    tool = state.inkTool,
                    color = Color(state.inkColor),
                    width = state.inkWidth,
                    stylusOnlyMode = stylusOnlyMode,
                    onStrokeCompleted = state::commitInkPaths,
                    onEraserMove = { state.eraseAt(it) },
                    onInkingChanged = { state.isInking = it },
                    modifier = Modifier.weight(1.2f).fillMaxWidth().testTag("recall-blank-canvas"),
                )
                OutlinedTextField(
                    value = state.answerText,
                    onValueChange = state::updateAnswerText,
                    placeholder = { Text(labels.recallAnswerPlaceholder) },
                    modifier = Modifier.weight(0.9f).fillMaxWidth().testTag("recall-answer-input"),
                )
            }
        }
    }
}

@Composable
private fun RecallInkPad(
    strokes: List<RenderStrokeDto>,
    tool: StudyInkTool?,
    color: Color,
    width: Float,
    stylusOnlyMode: Boolean,
    onStrokeCompleted: (List<List<StrokeSample>>) -> Unit = {},
    onEraserMove: (Offset) -> Unit = {},
    onInkingChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val transform = remember(boxSize) {
        if (boxSize.width <= 0 || boxSize.height <= 0) {
            PageTransform(Offset.Zero, 0f, Size(RECALL_CANVAS_WIDTH, RECALL_CANVAS_HEIGHT))
        } else {
            val sx = boxSize.width / RECALL_CANVAS_WIDTH
            val sy = boxSize.height / RECALL_CANVAS_HEIGHT
            val scale = minOf(sx, sy).coerceAtLeast(0.05f)
            val ox = (boxSize.width - RECALL_CANVAS_WIDTH * scale) * 0.5f
            val oy = (boxSize.height - RECALL_CANVAS_HEIGHT * scale) * 0.5f
            PageTransform(Offset(ox, oy), scale, Size(RECALL_CANVAS_WIDTH, RECALL_CANVAS_HEIGHT))
        }
    }
    Surface(
        shape = SaltContours.Card,
        color = Color(0xFFFFFDF8),
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
        modifier = modifier.onSizeChanged { boxSize = it },
    ) {
        StudyInkSurface(
            transform = transform,
            strokes = strokes,
            modifier = Modifier.fillMaxSize(),
            tool = tool,
            color = color,
            width = width,
            stylusOnlyMode = stylusOnlyMode,
            onStrokeCompleted = onStrokeCompleted,
            onEraserMove = onEraserMove,
            onInkingChanged = onInkingChanged,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallRevealedAndReviewView(
    state: RecallState,
    attempt: RecallAttemptDto,
    labels: SaltV08BetaStrings,
    expanded: Boolean,
    onAddFinding: (pageIndex: Int?, excerpt: String?, anchor: PdfAnchorInput?) -> Unit,
    onEditFinding: (RecallFindingDto) -> Unit,
    onEditAiSuggestion: (RecallFindingDto) -> Unit,
    onRequestAiCompare: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        // Action Bar
        Surface(color = SaltTheme.colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.isRevealedOrReviewing) {
                    FilledTonalButton(
                        onClick = {
                            onAddFinding(state.activeSourcePageIndex, null, PdfAnchorInput.Page(state.activeSourcePageIndex))
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-add-finding-btn"),
                    ) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(labels.recallAddFinding)
                    }
                    if (onRequestAiCompare != null) {
                        OutlinedButton(
                            onClick = onRequestAiCompare,
                            enabled = !state.busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("recall-ai-compare-btn"),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(labels.recallAiCompareAction)
                        }
                    }
                    Button(
                        onClick = {
                            val title = "${labels.recallTitle} · ${formatInitialRanges(attempt.scope.pageRanges)}"
                            state.openCommitPreview(title)
                        },
                        enabled = !state.busy && !state.sourceUnavailable,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-open-commit-btn"),
                    ) {
                        Icon(Icons.Rounded.Save, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(labels.recallCommitAction)
                    }
                } else if (state.isSaved) {
                    if (state.strokes.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { state.copyInkToCanvas(labels.recallInkCopied) },
                            enabled = !state.busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("recall-copy-ink-btn"),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(labels.recallCopyInkToCanvas)
                        }
                    }
                    OutlinedButton(
                        onClick = state::repracticeCurrentScope,
                        enabled = !state.busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-repractice-btn"),
                    ) {
                        Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(labels.recallRepracticeAction)
                    }
                    TextButton(
                        onClick = state::requestDeleteSavedRecord,
                        enabled = !state.busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-delete-record-btn"),
                    ) {
                        Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(4.dp))
                        Text(labels.recallDeleteRecordAction, color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(
                        onClick = state::backToSetupList,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(labels.recallHistorySection)
                    }
                }

                if (state.previousAttempt != null) {
                    ToolToggleChip(
                        label = labels.recallComparePreviousToggle,
                        selected = state.comparePreviousEnabled,
                        tag = "recall-compare-prev-toggle",
                        onClick = state::toggleComparePrevious,
                    )
                }
            }
        }

        if (expanded) {
            Row(Modifier.weight(1f).fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RecallFrozenAnswerPane(
                    state = state,
                    labels = labels,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                RecallSourcePane(
                    state = state,
                    attempt = attempt,
                    labels = labels,
                    onTagParagraph = { pageIdx, para, read ->
                        val hash = read.paragraphHashes[para.paragraphId]
                        val anchor = if (hash != null) {
                            PdfAnchorInput.Paragraph(pageIdx, para.paragraphId, para.text, read.extractorVersion, hash)
                        } else {
                            PdfAnchorInput.Page(pageIdx, para.text.take(80))
                        }
                        onAddFinding(pageIdx, para.text, anchor)
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                RecallComparePane(
                    state = state,
                    labels = labels,
                    onEditFinding = onEditFinding,
                    onEditAiSuggestion = onEditAiSuggestion,
                    onSwitchAiModel = { onRequestAiCompare?.invoke() },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        } else {
            val tabIndex = when (state.compactTab) {
                RecallCompactTab.Answer -> 0
                RecallCompactTab.Source -> 1
                RecallCompactTab.Compare -> 2
            }
            PrimaryTabRow(selectedTabIndex = tabIndex) {
                Tab(
                    selected = tabIndex == 0,
                    onClick = { state.compactTab = RecallCompactTab.Answer },
                    text = { Text(labels.recallFrozenAnswerTab, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-tab-answer"),
                )
                Tab(
                    selected = tabIndex == 1,
                    onClick = { state.compactTab = RecallCompactTab.Source },
                    text = { Text(labels.recallSourceTab, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-tab-source"),
                )
                Tab(
                    selected = tabIndex == 2,
                    onClick = { state.compactTab = RecallCompactTab.Compare },
                    text = { Text(labels.recallCompareTab, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-tab-compare"),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(10.dp)) {
                when (state.compactTab) {
                    RecallCompactTab.Answer -> RecallFrozenAnswerPane(state, labels, Modifier.fillMaxSize())
                    RecallCompactTab.Source -> RecallSourcePane(
                        state = state,
                        attempt = attempt,
                        labels = labels,
                        onTagParagraph = { pageIdx, para, read ->
                            val hash = read.paragraphHashes[para.paragraphId]
                            val anchor = if (hash != null) {
                                PdfAnchorInput.Paragraph(pageIdx, para.paragraphId, para.text, read.extractorVersion, hash)
                            } else {
                                PdfAnchorInput.Page(pageIdx, para.text.take(80))
                            }
                            onAddFinding(pageIdx, para.text, anchor)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    RecallCompactTab.Compare -> RecallComparePane(
                        state = state,
                        labels = labels,
                        onEditFinding = onEditFinding,
                        onEditAiSuggestion = onEditAiSuggestion,
                        onSwitchAiModel = { onRequestAiCompare?.invoke() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecallFrozenAnswerPane(
    state: RecallState,
    labels: SaltV08BetaStrings,
    modifier: Modifier = Modifier,
) {
    val renderStrokes = remember(state.strokes) {
        state.strokes.map { s ->
            StrokeGeometry.buildOptimisticRenderStroke(
                s.strokeId, s.brushKind, s.colorArgb, s.baseWidth,
                s.points.map { StrokeSample(it.x, it.y, it.pressure, it.dtMs) },
            )
        }
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "${labels.recallFrozenAnswerTab} · ${labels.recallFrozenHint}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("recall-frozen-header"),
        )
        if (renderStrokes.isNotEmpty()) {
            RecallInkPad(
                strokes = renderStrokes,
                tool = null,
                color = Color.Black,
                width = 4f,
                stylusOnlyMode = false,
                modifier = Modifier.fillMaxWidth().height(260.dp).testTag("recall-frozen-canvas"),
            )
        }
        Surface(
            shape = SaltContours.Card,
            color = SaltTheme.colors.surfaceSubtle,
            border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                state.answerText.ifBlank { "—" },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(12.dp).testTag("recall-frozen-text"),
            )
        }
        if (state.comparePreviousEnabled && state.previousAttempt != null) {
            val prev = state.previousAttempt!!
            HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.AutoMirrored.Rounded.CompareArrows, null, Modifier.size(16.dp))
                Text(
                    "${labels.recallPreviousAttemptTitle} (${formatUtcTimestamp(prev.updatedAtUtc)})",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag("recall-previous-compare-header"),
                )
            }
            val prevRender = remember(prev.strokes) {
                prev.strokes.map { s ->
                    StrokeGeometry.buildOptimisticRenderStroke(
                        s.strokeId, s.brushKind, s.colorArgb, s.baseWidth,
                        s.points.map { StrokeSample(it.x, it.y, it.pressure, it.dtMs) },
                    )
                }
            }
            if (prevRender.isNotEmpty()) {
                RecallInkPad(
                    strokes = prevRender,
                    tool = null,
                    color = Color.Black,
                    width = 4f,
                    stylusOnlyMode = false,
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                )
            }
            Surface(
                shape = SaltContours.Card,
                color = SaltTheme.colors.surfaceSubtle,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(prev.answerText.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallSourcePane(
    state: RecallState,
    attempt: RecallAttemptDto,
    labels: SaltV08BetaStrings,
    onTagParagraph: (pageIndex: Int, paragraph: PdfParagraph, read: PdfPageReadResultDto) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pages = remember(attempt.scope) { attempt.scope.pageIndices() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            pages.forEach { pageIdx ->
                ToolToggleChip(
                    label = labels.pageLabel.replace("{page}", (pageIdx + 1).toString()),
                    selected = state.activeSourcePageIndex == pageIdx,
                    tag = "recall-source-page-${pageIdx + 1}",
                    onClick = { state.selectSourcePage(pageIdx) },
                )
            }
            if (state.isRevealedOrReviewing && state.sourcePageBitmap != null) {
                OutlinedButton(
                    onClick = {
                        state.addSourceCropFromCurrentPage(
                            NormalizedRectDto(0.05f, 0.05f, 0.95f, 0.95f),
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-crop-region-btn"),
                ) {
                    Text(labels.recallAiCropRegionAction)
                }
                state.selectedSourceCrops
                    .filter { it.pageIndex == state.activeSourcePageIndex }
                    .forEach { crop ->
                        Surface(
                            shape = SaltContours.Pill,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { state.removeSourceCrop(crop.evidenceId) },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(crop.evidenceId, style = MaterialTheme.typography.labelSmall)
                                Icon(Icons.Rounded.Close, labels.close, Modifier.size(14.dp))
                            }
                        }
                    }
            }
        }
        if (state.sourceUnavailable) {
            Surface(
                shape = SaltContours.Card,
                color = SaltTheme.colors.energyAmber.soft,
                modifier = Modifier.fillMaxWidth().testTag("recall-source-unavailable"),
            ) {
                Text(
                    labels.recallSourceUnavailable,
                    style = MaterialTheme.typography.bodySmall,
                    color = SaltTheme.colors.energyAmber.onSoft,
                    modifier = Modifier.padding(12.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.sourcePageBitmap?.let { rendered ->
                    item(key = "bitmap-${state.activeSourcePageIndex}") {
                        Surface(
                            shape = SaltContours.Card,
                            border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Image(
                                bitmap = rendered.bitmap,
                                contentDescription = labels.pageLabel.replace("{page}", (state.activeSourcePageIndex + 1).toString()),
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                val read = state.sourcePageRead
                if (state.sourcePageLoading && read == null) {
                    item { Text(labels.loadingPage, style = MaterialTheme.typography.bodySmall) }
                } else if (read != null) {
                    items(read.pageText.paragraphs, key = { it.paragraphId }) { para ->
                        val evKey = "e${state.activeSourcePageIndex}_${para.paragraphId}"
                        val checkedForAi = evKey in state.selectedEvidenceParagraphs
                        Surface(
                            shape = SaltContours.Card,
                            color = if (checkedForAi) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else SaltTheme.colors.surfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (checkedForAi) MaterialTheme.colorScheme.primary else SaltTheme.colors.cardBorderSubtle,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = state.isRevealedOrReviewing) {
                                    onTagParagraph(state.activeSourcePageIndex, para, read)
                                }
                                .testTag("recall-source-para-${para.paragraphId}"),
                        ) {
                            Row(
                                Modifier.padding(10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (state.isRevealedOrReviewing) {
                                    Checkbox(
                                        checked = checkedForAi,
                                        onCheckedChange = { state.toggleEvidenceParagraph(state.activeSourcePageIndex, para) },
                                        modifier = Modifier.testTag("recall-ev-check-${para.paragraphId}"),
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(para.text, style = MaterialTheme.typography.bodySmall)
                                    if (state.isRevealedOrReviewing) {
                                        Text(
                                            "+ ${labels.recallAddFinding}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallComparePane(
    state: RecallState,
    labels: SaltV08BetaStrings,
    onEditFinding: (RecallFindingDto) -> Unit,
    onEditAiSuggestion: (RecallFindingDto) -> Unit,
    onSwitchAiModel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pendingAi = state.pendingAiSuggestions
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.aiErrorCode?.let { code ->
            item(key = "ai-error-banner") {
                Surface(
                    shape = SaltContours.Card,
                    color = SaltTheme.colors.energyCoral.soft,
                    modifier = Modifier.fillMaxWidth().testTag("recall-ai-error-banner"),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            recallAiErrorText(code, state.aiErrorDetail, labels),
                            style = MaterialTheme.typography.bodySmall,
                            color = SaltTheme.colors.energyCoral.onSoft,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = onSwitchAiModel,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text(labels.recallAiSwitchModel) }
                            TextButton(
                                onClick = { state.dismissAiPreviewDialog() },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text(labels.recallAiContinueManually) }
                        }
                    }
                }
            }
        }
        if (pendingAi.isNotEmpty() && state.isRevealedOrReviewing) {
            item(key = "ai-suggestions-header") {
                val modelTag = state.activeAttempt?.evaluation?.modelName.orEmpty()
                Text(
                    "${labels.recallAiCompareAction}${if (modelTag.isNotBlank()) " · $modelTag" else ""}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            items(pendingAi, key = { "ai:${it.findingId}" }) { suggestion ->
                RecallAiSuggestionCard(
                    finding = suggestion,
                    labels = labels,
                    onAdopt = { state.adoptAiSuggestion(suggestion) },
                    onEdit = { onEditAiSuggestion(suggestion) },
                    onIgnore = { state.ignoreAiSuggestion(suggestion.findingId) },
                )
            }
        }
        if (state.similarCards.isNotEmpty()) {
            item(key = "similar-cards") {
                Surface(
                    shape = SaltContours.Card,
                    color = SaltTheme.colors.surfaceSubtle,
                    border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
                    modifier = Modifier.fillMaxWidth().testTag("recall-similar-cards"),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            labels.recallSimilarCardsTitle.replace("{count}", state.similarCards.size.toString()),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            labels.recallSimilarCardsHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.similarCards.take(5).forEach { card ->
                            Text(
                                "• p.${card.pageIndex + 1}: ${card.front}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        if (state.reviewDraft.findings.isEmpty()) {
            item(key = "empty-findings") {
                Surface(
                    shape = SaltContours.Card,
                    color = SaltTheme.colors.surfaceSubtle,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        labels.recallAddFinding,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        } else {
            items(state.reviewDraft.findings, key = { it.findingId }) { finding ->
                RecallFindingCard(
                    finding = finding,
                    editable = state.isRevealedOrReviewing,
                    labels = labels,
                    onAdoptToggle = { accepted ->
                        state.updateFinding(finding.findingId) { it.copy(accepted = accepted) }
                    },
                    onEdit = { onEditFinding(finding) },
                    onRemove = { state.removeFinding(finding.findingId) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallFindingCard(
    finding: RecallFindingDto,
    editable: Boolean,
    labels: SaltV08BetaStrings,
    onAdoptToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val kindLabel = when (finding.kind) {
        RecallFindingKindDto.Recalled -> labels.recallFindingRecalled
        RecallFindingKindDto.Partial -> labels.recallFindingPartial
        RecallFindingKindDto.Incorrect -> labels.recallFindingIncorrect
        RecallFindingKindDto.Missing -> labels.recallFindingMissing
        RecallFindingKindDto.Uncertain -> labels.recallFindingUncertain
    }
    val sourceLabel = when (finding.source) {
        RecallFindingSourceDto.Manual -> labels.recallSourceManual
        RecallFindingSourceDto.AiAdopted -> labels.recallSourceAiAdopted
        RecallFindingSourceDto.AiEdited -> labels.recallSourceAiEdited
    }
    val badgeBg = when (finding.kind) {
        RecallFindingKindDto.Recalled -> SaltTheme.colors.energyEmerald.soft
        RecallFindingKindDto.Missing, RecallFindingKindDto.Incorrect -> SaltTheme.colors.energyCoral.soft
        RecallFindingKindDto.Partial -> SaltTheme.colors.energyAmber.soft
        RecallFindingKindDto.Uncertain -> SaltTheme.colors.surfaceSubtle
    }
    Surface(
        shape = SaltContours.Card,
        color = if (finding.accepted) MaterialTheme.colorScheme.surface else SaltTheme.colors.surfaceSubtle.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
        modifier = Modifier.fillMaxWidth().testTag("recall-finding-${finding.findingId}"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(shape = SaltContours.Pill, color = badgeBg) {
                    Text(kindLabel, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
                Surface(shape = SaltContours.Pill, color = SaltTheme.colors.surfaceSubtle) {
                    Text(sourceLabel, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
                finding.evidencePageIndex?.let { p ->
                    Text(
                        labels.pageLabel.replace("{page}", (p + 1).toString()),
                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!finding.evidenceExcerpt.isNullOrBlank()) {
                Text(
                    "${labels.recallCompareEvidenceLabel}: ${finding.evidenceExcerpt}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (finding.explanation.isNotBlank()) {
                Text(finding.explanation, style = MaterialTheme.typography.bodyMedium)
            }
            if (finding.correction.isNotBlank()) {
                Text(finding.correction, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            finding.cardDraft?.takeIf { it.selected }?.let { card ->
                Surface(shape = SaltContours.Chip, color = SaltTheme.colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(8.dp)) {
                        Text("Q: ${card.front}", style = MaterialTheme.typography.labelMedium)
                        Text("A: ${card.back}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (editable) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { onAdoptToggle(!finding.accepted) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-finding-adopt-${finding.findingId}"),
                    ) {
                        Text(if (finding.accepted) labels.recallIgnoreAction else labels.recallAdoptAction)
                    }
                    TextButton(
                        onClick = onEdit,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("recall-finding-edit-${finding.findingId}"),
                    ) {
                        Icon(Icons.Rounded.Edit, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(labels.recallEditAction)
                    }
                    TextButton(
                        onClick = onRemove,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Close, null, Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}

private data class FindingEditorState(
    val findingId: String?,
    val kind: RecallFindingKindDto,
    val pageIndex: Int?,
    val excerpt: String?,
    val anchor: PdfAnchorInput?,
    val explanation: String,
    val correction: String,
    val createCard: Boolean,
    val cardFront: String,
    val cardBack: String,
    val originalSource: RecallFindingSourceDto = RecallFindingSourceDto.Manual,
    val isPendingAiSuggestion: Boolean = false,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallFindingEditorDialog(
    initial: FindingEditorState,
    labels: SaltV08BetaStrings,
    onDismiss: () -> Unit,
    onSave: (FindingEditorState) -> Unit,
) {
    var kind by remember(initial) { mutableStateOf(initial.kind) }
    var explanation by remember(initial) { mutableStateOf(initial.explanation) }
    var correction by remember(initial) { mutableStateOf(initial.correction) }
    var createCard by remember(initial) { mutableStateOf(initial.createCard) }
    var cardFront by remember(initial) { mutableStateOf(initial.cardFront) }
    var cardBack by remember(initial) { mutableStateOf(initial.cardBack) }

    AlertDialog(
        modifier = Modifier.testTag("recall-finding-dialog"),
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(labels.recallAddFinding) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        RecallFindingKindDto.Recalled to labels.recallFindingRecalled,
                        RecallFindingKindDto.Partial to labels.recallFindingPartial,
                        RecallFindingKindDto.Incorrect to labels.recallFindingIncorrect,
                        RecallFindingKindDto.Missing to labels.recallFindingMissing,
                        RecallFindingKindDto.Uncertain to labels.recallFindingUncertain,
                    ).forEach { (k, label) ->
                        ToolToggleChip(
                            label = label,
                            selected = kind == k,
                            tag = "recall-kind-${k.name.lowercase()}",
                            onClick = { kind = k },
                        )
                    }
                }
                OutlinedTextField(
                    value = explanation,
                    onValueChange = { explanation = it },
                    label = { Text(labels.recallExplanationLabel) },
                    modifier = Modifier.fillMaxWidth().testTag("recall-finding-explanation-input"),
                )
                OutlinedTextField(
                    value = correction,
                    onValueChange = { correction = it },
                    label = { Text(labels.recallCorrectionLabel) },
                    modifier = Modifier.fillMaxWidth().testTag("recall-finding-correction-input"),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(labels.recallGenerateCardToggle, style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = createCard,
                        onCheckedChange = { createCard = it },
                        modifier = Modifier.testTag("recall-finding-card-toggle"),
                    )
                }
                if (createCard) {
                    OutlinedTextField(
                        value = cardFront,
                        onValueChange = { cardFront = it },
                        label = { Text(labels.cardFront) },
                        modifier = Modifier.fillMaxWidth().testTag("recall-finding-card-front"),
                    )
                    OutlinedTextField(
                        value = cardBack,
                        onValueChange = { cardBack = it },
                        label = { Text(labels.cardBack) },
                        modifier = Modifier.fillMaxWidth().testTag("recall-finding-card-back"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            kind = kind,
                            explanation = explanation,
                            correction = correction,
                            createCard = createCard,
                            cardFront = cardFront,
                            cardBack = cardBack,
                        ),
                    )
                },
                enabled = !createCard || (cardFront.isNotBlank() && cardBack.isNotBlank()),
                modifier = Modifier.heightIn(min = 48.dp).testTag("recall-finding-save-btn"),
            ) {
                Text(labels.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(labels.cancel)
            }
        },
    )
}

@Composable
private fun RecallCommitPreviewDialog(
    state: RecallState,
    labels: SaltV08BetaStrings,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val draft = state.reviewDraft
    val acceptedCount = draft.findings.count { it.accepted }
    val selectedCardCount = draft.findings.count { it.accepted && it.cardDraft?.selected == true } +
        draft.selectedCards.count { it.selected }

    AlertDialog(
        modifier = Modifier.testTag("recall-commit-dialog"),
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(labels.recallCommitTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = true, onCheckedChange = null, enabled = false)
                    Text("${labels.recallSaveRecallOption} ($acceptedCount)", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = draft.saveCorrectionDoc,
                        onCheckedChange = { enabled ->
                            state.setCorrectionDocEnabled(enabled, draft.correctionDocTitle.ifBlank { labels.recallTitle })
                        },
                        modifier = Modifier.testTag("recall-commit-doc-checkbox"),
                    )
                    Text(labels.recallSaveCorrectionDocOption, style = MaterialTheme.typography.bodyMedium)
                }
                if (draft.saveCorrectionDoc) {
                    OutlinedTextField(
                        value = draft.correctionDocTitle,
                        onValueChange = { state.updateCorrectionDoc(it, draft.correctionDocBody) },
                        label = { Text(labels.recallCorrectionDocTitleLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("recall-commit-doc-title"),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = selectedCardCount > 0, onCheckedChange = null, enabled = false)
                    Text(
                        labels.recallSaveSelectedCardsOption.replace("{count}", selectedCardCount.toString()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (state.similarCards.isNotEmpty() && selectedCardCount > 0) {
                    Text(
                        labels.recallSimilarCardsHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !state.busy && (!draft.saveCorrectionDoc || draft.correctionDocTitle.isNotBlank()),
                modifier = Modifier.heightIn(min = 48.dp).testTag("recall-confirm-commit-btn"),
            ) {
                Icon(Icons.Rounded.Check, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(labels.recallCommitAction)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(labels.cancel)
            }
        },
    )
}

@Composable
private fun ToolToggleChip(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = SaltContours.Pill,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else SaltTheme.colors.cardBorderSubtle),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected }
            .clickable(onClick = onClick)
            .testTag(tag),
    ) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun formatDurationMmSs(elapsedMs: Long, timerSeconds: Int?): String {
    val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val elapsed = "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
    return if (timerSeconds != null && timerSeconds > 0) {
        val tm = timerSeconds / 60
        val ts = timerSeconds % 60
        "$elapsed / ${tm.toString().padStart(2, '0')}:${ts.toString().padStart(2, '0')}"
    } else elapsed
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallAiSuggestionCard(
    finding: RecallFindingDto,
    labels: SaltV08BetaStrings,
    onAdopt: () -> Unit,
    onEdit: () -> Unit,
    onIgnore: () -> Unit,
) {
    val kindLabel = when (finding.kind) {
        RecallFindingKindDto.Recalled -> labels.recallFindingRecalled
        RecallFindingKindDto.Partial -> labels.recallFindingPartial
        RecallFindingKindDto.Incorrect -> labels.recallFindingIncorrect
        RecallFindingKindDto.Missing -> labels.recallFindingMissing
        RecallFindingKindDto.Uncertain -> labels.recallFindingUncertain
    }
    Surface(
        shape = SaltContours.Card,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().testTag("recall-ai-suggestion-${finding.findingId}"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                Surface(shape = SaltContours.Pill, color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(kindLabel, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
                finding.evidencePageIndex?.let { p ->
                    Text(
                        labels.pageLabel.replace("{page}", (p + 1).toString()),
                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val evidenceDesc = buildList {
                if (finding.evidenceIds.isNotEmpty()) add(finding.evidenceIds.joinToString(", "))
                if (finding.answerParts.isNotEmpty()) add(finding.answerParts.joinToString(", "))
            }.joinToString(" ← ")
            if (evidenceDesc.isNotBlank() || !finding.evidenceExcerpt.isNullOrBlank()) {
                Text(
                    "${labels.recallCompareEvidenceLabel}: ${finding.evidenceExcerpt ?: evidenceDesc}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(finding.explanation, style = MaterialTheme.typography.bodyMedium)
            if (finding.correction.isNotBlank()) {
                Text(finding.correction, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            finding.cardDraft?.let { card ->
                Surface(shape = SaltContours.Chip, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(8.dp)) {
                        Text("Q: ${card.front}", style = MaterialTheme.typography.labelMedium)
                        Text("A: ${card.back}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = onAdopt,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-ai-adopt-${finding.findingId}"),
                ) { Text(labels.recallAdoptAction) }
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-ai-edit-${finding.findingId}"),
                ) { Text(labels.recallEditAction) }
                TextButton(
                    onClick = onIgnore,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-ai-ignore-${finding.findingId}"),
                ) { Text(labels.recallIgnoreAction) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecallAiPreviewDialog(
    state: RecallState,
    labels: SaltV08BetaStrings,
    outputLanguageHint: String?,
) {
    val manifest = state.aiManifest
    AlertDialog(
        modifier = Modifier.testTag("recall-ai-preview-dialog"),
        onDismissRequest = state::dismissAiPreviewDialog,
        shape = SaltContours.Dialog,
        title = { Text(labels.recallAiPreviewTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.aiProviders.isEmpty()) {
                    Text(labels.recallAiNoProviderConfigured, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(labels.recallAiModelLabel, style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.aiProviders.forEach { provider ->
                            ToolToggleChip(
                                label = "${provider.name} · ${provider.model}",
                                selected = state.selectedAiProviderId == provider.id,
                                tag = "recall-ai-provider-${provider.id}",
                                onClick = { state.selectAiProvider(provider.id, outputLanguageHint) },
                            )
                        }
                    }

                    if (state.selectedEvidenceParagraphs.isEmpty() && state.selectedSourceCrops.isEmpty()) {
                        Text(
                            labels.recallAiSelectEvidenceHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        val read = state.sourcePageRead
                        if (read != null && read.pageText.paragraphs.isNotEmpty()) {
                            read.pageText.paragraphs.take(6).forEach { para ->
                                val key = "e${state.activeSourcePageIndex}_${para.paragraphId}"
                                val checked = key in state.selectedEvidenceParagraphs
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            state.toggleEvidenceParagraph(state.activeSourcePageIndex, para)
                                            state.prepareAiPreview(outputLanguageHint)
                                        },
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = {
                                            state.toggleEvidenceParagraph(state.activeSourcePageIndex, para)
                                            state.prepareAiPreview(outputLanguageHint)
                                        },
                                        modifier = Modifier.testTag("recall-ai-quick-ev-${para.paragraphId}"),
                                    )
                                    Text(
                                        para.text,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    state.aiErrorCode?.let { code ->
                        Surface(
                            shape = SaltContours.Card,
                            color = SaltTheme.colors.energyCoral.soft,
                            modifier = Modifier.fillMaxWidth().testTag("recall-ai-dialog-error"),
                        ) {
                            Text(
                                recallAiErrorText(code, state.aiErrorDetail, labels),
                                style = MaterialTheme.typography.bodySmall,
                                color = SaltTheme.colors.energyCoral.onSoft,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    if (state.aiPreparing) {
                        Text(labels.loading, style = MaterialTheme.typography.bodySmall)
                    } else if (state.aiEvaluating) {
                        Text(
                            labels.recallAiEvaluating,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("recall-ai-evaluating-status"),
                        )
                    } else if (manifest != null) {
                        val pagesText = manifest.pageIndices.joinToString(", ") { (it + 1).toString() }.ifBlank { "—" }
                        val kb = ((manifest.totalImageBytes + 1023) / 1024).coerceAtLeast(0)
                        Surface(
                            shape = SaltContours.Card,
                            color = SaltTheme.colors.surfaceSubtle,
                            modifier = Modifier.fillMaxWidth().testTag("recall-ai-manifest-summary"),
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "${manifest.providerDisplayName} · ${manifest.modelId}",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Text(
                                    labels.recallAiScopeSummary
                                        .replace("{pages}", pagesText)
                                        .replace("{paragraphs}", manifest.paragraphCount.toString())
                                        .replace("{chars}", manifest.totalTextChars.toString())
                                        .replace("{images}", manifest.totalImageCount.toString())
                                        .replace("{kb}", kb.toString()),
                                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                )
                                if (manifest.answerTextPreview.isNotBlank()) {
                                    Text(
                                        manifest.answerTextPreview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (manifest.previewImages.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                manifest.previewImages.forEach { item ->
                                    val bmp = remember(item.imageBase64) { decodeBase64ImageBitmap(item.imageBase64) }
                                    Surface(
                                        shape = SaltContours.Card,
                                        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
                                        modifier = Modifier.width(120.dp).testTag("recall-ai-slice-${item.partId}"),
                                    ) {
                                        Column(Modifier.padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp,
                                                    contentDescription = item.partId,
                                                    contentScale = ContentScale.Fit,
                                                    modifier = Modifier.fillMaxWidth().height(80.dp),
                                                )
                                            }
                                            Text(
                                                "${item.partId} (${item.widthPx}×${item.heightPx})",
                                                style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (state.aiEvaluating) {
                OutlinedButton(
                    onClick = state::cancelAiEvaluation,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-ai-cancel-btn"),
                ) { Text(labels.cancel) }
            } else if (manifest != null) {
                Button(
                    onClick = state::executeAiEvaluation,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-ai-confirm-send-btn"),
                ) { Text(labels.recallAiStartEvalAction) }
            } else if (state.selectedAiProviderId != null && (state.selectedEvidenceParagraphs.isNotEmpty() || state.selectedSourceCrops.isNotEmpty())) {
                Button(
                    onClick = { state.prepareAiPreview(outputLanguageHint) },
                    enabled = !state.aiPreparing,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("recall-ai-refresh-preview-btn"),
                ) { Text(labels.retry) }
            }
        },
        dismissButton = {
            TextButton(
                onClick = state::dismissAiPreviewDialog,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(labels.recallAiContinueManually) }
        },
    )
}

private fun recallAiErrorText(code: String, detail: String?, labels: SaltV08BetaStrings): String = when (code) {
    "vision_unsupported" -> labels.recallAiVisionUnsupported
    "privacy_blocked" -> labels.recallAiPrivateBlocked
    "input_limit_exceeded" -> labels.recallAiInputLimitExceeded
    "conflict" -> labels.recallAiTokenExpired
    else -> detail?.takeIf { it.isNotBlank() } ?: labels.recallAiContinueManually
}
