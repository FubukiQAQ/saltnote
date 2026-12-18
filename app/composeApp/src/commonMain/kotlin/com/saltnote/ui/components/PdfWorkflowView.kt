package com.saltnote.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.bridge.WorkflowDefinition
import com.saltnote.bridge.StudyCardStyle
import com.saltnote.bridge.WorkflowRunStatus
import com.saltnote.ui.i18n.AiOutputLanguage
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV07BetaStrings
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.state.PdfWorkflowState
import com.saltnote.ui.state.isRunning
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
import kotlin.math.roundToInt

@Composable
internal fun PdfWorkflowView(state: PdfWorkflowState, compact: Boolean) {
    if (!state.isOpen) return
    val labels = LocalSaltStrings.current.v07BetaStrings
    Dialog(
        onDismissRequest = state::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            SaltEnergySurface(
                modifier = Modifier.padding(if (compact) 0.dp else 24.dp)
                    .width(minOf(maxWidth, 1180.dp)).height(maxHeight),
                energy = SaltTheme.colors.energyEmerald,
                shape = if (compact) SaltContours.Section else SaltContours.Dialog,
            ) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(labels.generate, style = MaterialTheme.typography.titleLarge)
                            state.material?.material?.title?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        }
                        IconButton(onClick = state::close, enabled = !state.busy && !state.committing) {
                            Icon(Icons.Rounded.Close, labels.close)
                        }
                    }
                    HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
                    PdfWorkflowWorkspace(state, splitReview = isDesktopPlatform() && !compact)
                }
            }
        }
    }
}

@Composable
internal fun PdfWorkflowWorkspace(state: PdfWorkflowState, splitReview: Boolean) {
    val labels = LocalSaltStrings.current.v07BetaStrings
    val run = state.run
    val error = state.errorCode ?: run?.errorCode
    val running = state.committing || run?.status?.isRunning == true || (state.runId != null && run == null)

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (error != null && error != "cancelled") {
            Text(labels.workflowError(error), color = MaterialTheme.colorScheme.error)
            if (error == "conflict" && run?.status == WorkflowRunStatus.ReadyForReview) {
                TextButton(onClick = { state.resume(run.runId) }, enabled = !state.busy) { Text(labels.reloadDraft) }
            }
        }
        when {
            running -> {
                val status = if (state.committing) WorkflowRunStatus.Committing else run?.status ?: WorkflowRunStatus.Extracting
                Text(labels.runStatus(status), style = MaterialTheme.typography.titleMedium)
                SaltEnergyProgressBar(energy = SaltTheme.colors.energyEmerald)
                if (!state.committing && status != WorkflowRunStatus.Committing) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val steps = listOf("pdf.source", "pdf.extract", "study.draft")
                        steps.forEach { type ->
                            val node = run?.definitionSnapshot?.nodes?.firstOrNull { it.nodeType == type }
                            val completed = run?.stepStates?.get(node?.nodeId) == "completed"
                            val active = node != null && node.nodeId == run.currentStep
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (completed) Icon(Icons.Rounded.Check, labels.stepCompleted)
                                Text(
                                    labels.workflowStep(type),
                                    style = if (active) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    TextButton(onClick = state::cancel, enabled = state.runId != null && !state.busy) { Text(labels.cancel) }
                }
            }
            state.choosingReaderRun -> Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(labels.priorRuns, style = MaterialTheme.typography.titleSmall)
                SavedWorkflowRuns(state, labels, enabled = !state.busy)
                Button(onClick = state::startNewReaderRun, modifier = Modifier.heightIn(min = 48.dp), enabled = !state.busy) {
                    Text(LocalSaltStrings.current.v08BetaStrings.newWorkflowRun)
                }
            }
            state.configuring -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                WorkflowConfig(state, labels)
            }
            run?.status == WorkflowRunStatus.ReadyForReview -> WorkflowReview(state, splitReview, labels)
            run?.status == WorkflowRunStatus.Committed -> {
                val receipt = state.receipt?.receipt ?: run.commitReceipt
                Text(
                    if (state.receipt?.indexRefreshPending == true) labels.indexPending else labels.committed,
                    style = MaterialTheme.typography.titleLarge,
                )
                if (receipt?.docId != null) Text(labels.noteCommitted)
                if (receipt != null) Text(labels.cardsCommitted.replace("{count}", receipt.cardIds.size.toString()))
                Button(onClick = state::close) { Text(labels.close) }
            }
            run != null -> Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(labels.runStatus(run.status), style = MaterialTheme.typography.titleMedium)
                val warning = run.warningPages
                if (warning != null) {
                    val skipped = warning.failedPageIndices.joinToString { (it + 1).toString() }
                    Text(labels.skippedPages.replace("{pages}", skipped))
                    if (run.input.confirmedPageIndices == null &&
                        run.status in setOf(WorkflowRunStatus.AwaitingPartialConfirmation, WorkflowRunStatus.Cancelled)
                    ) {
                        val pages = warning.availablePageIndices.joinToString { (it + 1).toString() }
                        val model = state.selectedProvider?.takeIf { it.id == run.input.providerId }?.model
                        if (model != null) Text(labels.disclosure.replace("{pages}", pages).replace("{model}", model))
                        if (run.sourceIsPrivate) Text(labels.privateSource)
                        Button(onClick = state::confirmPartialExtraction, enabled = !state.busy) { Text(labels.confirmPartial) }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = state::configure, enabled = !state.busy) { Text(labels.backToSettings) }
                    if (run.status == WorkflowRunStatus.AwaitingPartialConfirmation) {
                        TextButton(onClick = state::cancel, enabled = !state.busy) { Text(labels.cancel) }
                    }
                    DiscardDraftButton(state, labels)
                }
            }
        }
    }
}

@Composable
private fun WorkflowConfig(state: PdfWorkflowState, labels: SaltV07BetaStrings) {
    val strings = LocalSaltStrings.current
    val enabled = !state.busy
    val template = state.selectedTemplate
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(labels.configure, style = MaterialTheme.typography.titleMedium)
        WorkflowChoice(labels.template, template?.let(labels::templateLabel), state.templates, labels::templateLabel, enabled, state::selectTemplate)
        if (template != null) {
            WorkflowField(state.templateName, { state.templateName = it }, labels.templateName, enabled)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { state.saveTemplate(true) }, enabled = enabled && state.templateName.isNotBlank()) { Text(labels.cloneTemplate) }
                if (!template.isBuiltin) {
                    TextButton(onClick = { state.saveTemplate(false) }, enabled = enabled && state.templateName.isNotBlank()) { Text(labels.saveTemplate) }
                    TextButton(onClick = state::deleteTemplate, enabled = enabled) { Text(labels.deleteTemplate) }
                }
            }
        }
        OutlinedTextField(
            value = state.pageRange,
            onValueChange = { state.pageRange = it },
            label = { Text(labels.range) },
            supportingText = { Text(labels.rangeHint) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = enabled,
            shape = SaltContours.Chip,
        )
        val languageName: (AiOutputLanguage) -> String = { option ->
            AppLanguage.entries.firstOrNull { it.code == option.code }?.nativeLabel ?: strings.langFollowUi
        }
        val language = AiOutputLanguage.entries.firstOrNull { it.code == state.params.outputLanguage }
        WorkflowChoice(labels.language, language?.let(languageName) ?: state.params.outputLanguage, AiOutputLanguage.entries, languageName, enabled) {
            state.params = state.params.copy(outputLanguage = it.code)
        }
        WorkflowCheck(labels.includeNote, state.params.includeNotes, enabled) { state.params = state.params.copy(includeNotes = it) }
        WorkflowCheck(labels.includeCards, state.params.includeCards, enabled) { selected ->
            state.params = state.params.copy(includeCards = selected, cardCount = state.params.cardCount.coerceIn(1, 30))
        }
        if (state.params.includeCards) {
            WorkflowChoice(labels.cardStyle, labels.styleLabel(state.params.cardStyle), StudyCardStyle.entries, labels::styleLabel, enabled) {
                state.params = state.params.copy(cardStyle = it)
            }
            Text("${labels.cardCount} · ${state.params.cardCount.coerceIn(1, 30)}", style = MaterialTheme.typography.labelLarge.saltTabularNums())
            Slider(
                value = state.params.cardCount.coerceIn(1, 30).toFloat(),
                onValueChange = { state.params = state.params.copy(cardCount = it.roundToInt()) },
                valueRange = 1f..30f,
                steps = 28,
                enabled = enabled,
            )
        }
        WorkflowChoice(
            labels.provider,
            state.selectedProvider?.let { "${it.name} · ${it.model}" },
            state.providers,
            { "${it.name} · ${it.model}" },
            enabled,
        ) {
            state.providerId = it.id
        }
        val model = state.selectedProvider?.model
        Text(
            if (model == null) labels.chooseProvider else labels.disclosure
                .replace("{pages}", state.pageRange.trim().ifEmpty { labels.allPages }).replace("{model}", model),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (state.material?.pageIsPrivate == true || state.run?.sourceIsPrivate == true) {
            Text(labels.privateSource, color = SaltTheme.colors.energyAmber.onSoft)
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = state::start, enabled = enabled && template != null && state.canGenerate) { Text(labels.generate) }
            if (state.canRetry) RetryDraftButton(state, labels, enabled)
            if (state.run != null) TextButton(onClick = state::returnToRun, enabled = enabled) { Text(labels.returnToRun) }
        }
        if (state.availableRuns.isNotEmpty()) {
            Text(labels.priorRuns, style = MaterialTheme.typography.titleSmall)
            SavedWorkflowRuns(state, labels, enabled)
        }
    }
}

@Composable
private fun SavedWorkflowRuns(state: PdfWorkflowState, labels: SaltV07BetaStrings, enabled: Boolean) {
    state.availableRuns.forEach { run ->
        TextButton(onClick = { state.resume(run.runId) }, modifier = Modifier.heightIn(min = 48.dp), enabled = enabled) {
            val range = run.input.pageRange ?: labels.allPages
            Text("${labels.resume} · ${labels.runStatus(run.status)} · $range · ${run.input.providerId}")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkflowReview(state: PdfWorkflowState, split: Boolean, labels: SaltV07BetaStrings) {
    var sourceTab by remember(state.runId) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (split) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                WorkflowDraftEditor(state, labels, Modifier.weight(1f), onCitation = state::jumpToCitation)
                PdfSourcePreview(state.draftPreview, Modifier.weight(1f))
            }
        } else {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = !sourceTab, onClick = { sourceTab = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text(labels.review) }
                SegmentedButton(selected = sourceTab, onClick = { sourceTab = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text(labels.source) }
            }
            if (sourceTab) PdfSourcePreview(state.draftPreview, Modifier.weight(1f))
            else WorkflowDraftEditor(state, labels, Modifier.weight(1f), onCitation = {
                state.jumpToCitation(it)
                sourceTab = true
            })
        }
        HorizontalDivider(color = SaltTheme.colors.hairlineDivider)
        Text(if (state.dirty) labels.draftDirty else labels.draftSaved, style = MaterialTheme.typography.labelSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = state::commit, enabled = !state.busy && state.canCommit) { Text(labels.commit) }
            TextButton(onClick = state::saveReview, enabled = !state.busy && state.dirty) { Text(labels.saveDraft) }
            TextButton(onClick = state::configure, enabled = !state.busy) { Text(labels.backToSettings) }
            DiscardDraftButton(state, labels)
        }
    }
}

@Composable
private fun WorkflowDraftEditor(
    state: PdfWorkflowState,
    labels: SaltV07BetaStrings,
    modifier: Modifier,
    onCitation: (String) -> Unit,
) {
    val draft = state.review ?: return
    val citations = remember(state.extractedPages) {
        state.extractedPages.flatMap { page -> page.paragraphs.map { it.paragraphId to page.pageIndex } }.toMap()
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val note = draft.note
        if (note != null) {
            item {
                Column {
                    Text(labels.notesOnly, style = MaterialTheme.typography.titleMedium)
                    WorkflowCheck(labels.includeNote, note.selected, !state.busy, state::selectNote)
                    WorkflowField(note.title, state::editTitle, labels.title, !state.busy)
                }
            }
            itemsIndexed(note.sections, key = { index, _ -> "section-$index" }) { index, section ->
                SaltEnergySurface(shape = SaltContours.Card, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        WorkflowCheck(labels.includeSection, section.selected, !state.busy) { selected ->
                            state.editSection(index) { it.copy(selected = selected) }
                        }
                        WorkflowField(section.heading, { value -> state.editSection(index) { it.copy(heading = value) } }, labels.heading, !state.busy)
                        WorkflowField(section.bodyMarkdown, { value -> state.editSection(index) { it.copy(bodyMarkdown = value) } }, labels.body, !state.busy, singleLine = false)
                        CitationChips(section.sourceParagraphIds, citations, labels, onCitation)
                    }
                }
            }
        }
        if (draft.cards.isNotEmpty()) item { Text(labels.cardsOnly, style = MaterialTheme.typography.titleMedium) }
        itemsIndexed(draft.cards, key = { index, _ -> "card-$index" }) { index, card ->
            SaltEnergySurface(shape = SaltContours.Card, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorkflowCheck(labels.includeCard, card.selected, !state.busy) { selected ->
                        state.editCard(index) { it.copy(selected = selected) }
                    }
                    WorkflowField(card.front, { value -> state.editCard(index) { it.copy(front = value) } }, labels.front, !state.busy, singleLine = false)
                    WorkflowField(card.back, { value -> state.editCard(index) { it.copy(back = value) } }, labels.back, !state.busy, singleLine = false)
                    CitationChips(card.sourceParagraphIds, citations, labels, onCitation)
                }
            }
        }
    }
}

@Composable
private fun CitationChips(
    ids: List<String>,
    citations: Map<String, Int>,
    labels: SaltV07BetaStrings,
    onCitation: (String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ids.forEach { id ->
            val page = citations[id]
            if (page != null) SaltAssistChip(
                onClick = { onCitation(id) },
                label = { Text(labels.citationPage.replace("{page}", (page + 1).toString())) },
            )
        }
    }
}

@Composable
private fun RetryDraftButton(state: PdfWorkflowState, labels: SaltV07BetaStrings, enabled: Boolean) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(
        onClick = { confirm = true },
        enabled = enabled && state.canGenerate,
    ) { Text(labels.retry) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val confirmed = state.run?.input?.confirmedPageIndices
                    val pages = confirmed?.joinToString { (it + 1).toString() }
                        ?: state.pageRange.trim().ifEmpty { labels.allPages }
                    val model = state.selectedProvider?.model.orEmpty()
                    Text(labels.disclosure.replace("{pages}", pages).replace("{model}", model))
                    if (state.review != null) Text(labels.retryWarning)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    state.retry()
                }) { Text(labels.retry) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(labels.cancel) } },
        )
    }
}

@Composable
private fun DiscardDraftButton(state: PdfWorkflowState, labels: SaltV07BetaStrings) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(onClick = { confirm = true }, enabled = !state.busy) { Text(labels.discard) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            text = { Text(labels.discardWarning) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    state.discard()
                }) { Text(labels.discard) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(labels.cancel) } },
        )
    }
}

@Composable
private fun WorkflowCheck(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun WorkflowField(value: String, change: (String) -> Unit, label: String, enabled: Boolean, singleLine: Boolean = true) {
    OutlinedTextField(
        value, change, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = enabled,
        singleLine = singleLine, minLines = if (singleLine) 1 else 2, maxLines = if (singleLine) 1 else 8,
        shape = SaltContours.Chip,
    )
}

@Composable
private fun <T> WorkflowChoice(
    label: String,
    current: String?,
    choices: List<T>,
    choiceLabel: (T) -> String,
    enabled: Boolean,
    onChoice: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        if (choices.isNotEmpty()) {
            Box {
                TextButton(onClick = { expanded = true }, enabled = enabled) { Text(current ?: label) }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    choices.forEach { choice ->
                        DropdownMenuItem(text = { Text(choiceLabel(choice)) }, onClick = {
                            expanded = false
                            onChoice(choice)
                        })
                    }
                }
            }
        }
    }
}

private fun SaltV07BetaStrings.templateLabel(template: WorkflowDefinition) = when (template.templateId) {
    "builtin.pdf_study_notes_and_cards" -> notesAndCards
    "builtin.pdf_notes_only" -> notesOnly
    "builtin.pdf_cards_only" -> cardsOnly
    else -> template.name
}

private fun SaltV07BetaStrings.styleLabel(style: StudyCardStyle) = when (style) {
    StudyCardStyle.Qa -> qa
    StudyCardStyle.Cloze -> cloze
    StudyCardStyle.Concept -> concept
}

private fun SaltV07BetaStrings.runStatus(status: WorkflowRunStatus) = when (status) {
    WorkflowRunStatus.Extracting -> extracting
    WorkflowRunStatus.AwaitingPartialConfirmation -> partial
    WorkflowRunStatus.Generating -> generating
    WorkflowRunStatus.ReadyForReview -> ready
    WorkflowRunStatus.Committing -> committing
    WorkflowRunStatus.Committed -> committed
    WorkflowRunStatus.Failed -> failed
    WorkflowRunStatus.Cancelled -> cancelled
    WorkflowRunStatus.Interrupted -> interrupted
}

private fun SaltV07BetaStrings.workflowStep(nodeType: String) = when (nodeType) {
    "pdf.source" -> sourceStep
    "pdf.extract" -> extractStep
    else -> draftStep
}

private fun SaltV07BetaStrings.workflowError(code: String) = when (code) {
    "no_text_layer" -> noText
    "partial_extraction" -> partial
    "encrypted" -> encrypted
    "corrupted" -> corrupted
    "budget_exceeded" -> budgetExceeded
    "file_missing" -> sourceMissing
    "source_version_changed" -> sourceChanged
    "not_found" -> sourceNotFound
    "privacy_blocked" -> privacyBlocked
    "conflict" -> conflict
    "invalid_study_draft" -> invalidDraft
    "network" -> networkError
    "invalid_input" -> invalidInput
    "secret_not_found" -> secretMissing
    "rate_limited" -> rateLimited
    else -> operationFailed
}
