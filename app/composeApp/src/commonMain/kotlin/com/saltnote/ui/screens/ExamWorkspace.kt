package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.*
import com.saltnote.ui.components.PageTransform
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.StrokeGeometry
import com.saltnote.ui.components.StudyInkSurface
import com.saltnote.ui.components.StudyInkTool
import com.saltnote.ui.i18n.ExamStrings
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.PlatformBackHandler
import com.saltnote.ui.state.EXAM_INK_CANVAS_HEIGHT
import com.saltnote.ui.state.EXAM_INK_CANVAS_WIDTH
import com.saltnote.ui.state.ExamState
import com.saltnote.ui.state.ExamWorkspaceStep
import com.saltnote.ui.state.argbLongToColor
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamWorkspace(
    state: ExamState,
    stylusOnlyMode: Boolean,
    outputLanguageHint: String,
    onClose: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val e = strings.v10RcStrings.exam

    PlatformBackHandler(enabled = true) {
        if (state.isClosedBookActive) {
            state.requestSubmitConfirm()
        } else {
            onClose()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = state.answeringView?.paperTitle
                                    ?: state.reviewView?.paper?.title
                                    ?: e.examWorkspaceTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.isClosedBookActive) {
                                Surface(
                                    shape = SaltContours.Pill,
                                    color = SaltTheme.colors.energyCoral.soft,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.Lock,
                                            contentDescription = null,
                                            tint = SaltTheme.colors.energyCoral.core,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            e.closedBookBadge,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = SaltTheme.colors.energyCoral.onSoft,
                                        )
                                    }
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Rounded.Close, contentDescription = strings.close)
                        }
                    },
                    actions = {
                        if (state.step == ExamWorkspaceStep.Answering) {
                            state.remainingMs?.let { rem ->
                                val isPaused = state.answeringView?.attempt?.pausedAtUtc != null
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = formatCountdownMs(rem),
                                        style = MaterialTheme.typography.titleSmall.saltTabularNums(),
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    )
                                    IconButton(onClick = state::togglePauseTimer) {
                                        Icon(
                                            if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                            contentDescription = if (isPaused) e.resumeTimerAction else e.pauseTimerAction,
                                        )
                                    }
                                }
                            }
                            Button(
                                onClick = state::requestSubmitConfirm,
                                shape = SaltContours.Pill,
                            ) {
                                Text(e.submitExamAction)
                            }
                        }
                    },
                )
            },
        ) { innerPadding ->
            Box(Modifier.fillMaxSize().padding(innerPadding)) {
                when (state.step) {
                    ExamWorkspaceStep.Setup -> ExamSetupView(state = state, outputLanguageHint = outputLanguageHint)
                    ExamWorkspaceStep.Answering -> ExamAnsweringBody(state = state, stylusOnlyMode = stylusOnlyMode)
                    ExamWorkspaceStep.Review -> ExamReviewBody(state = state, outputLanguageHint = outputLanguageHint, onClose = onClose)
                }
            }
        }
    }

    // Submit confirmation dialog
    if (state.showSubmitConfirm) {
        val view = state.answeringView
        AlertDialog(
            onDismissRequest = { state.showSubmitConfirm = false },
            shape = SaltContours.Dialog,
            title = { Text(e.submitConfirmTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(e.submitConfirmSummary)
                    if (view != null) {
                        Text(
                            "${e.unansweredBadge}: ${view.unansweredCount} · ${e.flaggedBadge}: ${view.flaggedCount}",
                            style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                            color = SaltTheme.colors.energyAmber.core,
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = state::submitExamNow, shape = SaltContours.Pill) {
                    Text(e.confirmSubmitAction)
                }
            },
            dismissButton = {
                TextButton(onClick = { state.showSubmitConfirm = false }, shape = SaltContours.Pill) {
                    Text(strings.cancel)
                }
            },
        )
    }

    // Mandatory AI Preview & Confirm Dialog (Section 6.7)
    state.aiPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = state::cancelAi,
            shape = SaltContours.Dialog,
            title = { Text(e.aiPreviewTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Provider: ${preview.providerName} (${preview.modelId})", style = MaterialTheme.typography.labelLarge)
                    Text("Endpoint: ${preview.endpointUrl}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Items: ${preview.itemIds.size} · Evidence: ${preview.evidenceCount} · Images: ${preview.imageCount} · Chars: ${preview.textChars}",
                        style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                    )
                    if (preview.effectiveIsPrivate) {
                        Text(
                            e.aiPrivateBlockedHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = SaltTheme.colors.energyAmber.core,
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = state::confirmAiExecution, shape = SaltContours.Pill) {
                    Text(e.aiPreviewConfirmAction)
                }
            },
            dismissButton = {
                TextButton(onClick = state::cancelAi, shape = SaltContours.Pill) {
                    Text(e.aiPreviewCancelAction)
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExamSetupView(
    state: ExamState,
    outputLanguageHint: String,
) {
    val e = LocalSaltStrings.current.v10RcStrings.exam
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                ExamModeDto.QuickQuiz to e.modeQuickQuiz,
                ExamModeDto.TimedMock to e.modeTimedMock,
                ExamModeDto.MistakeRetry to e.modeMistakeRetry,
                ExamModeDto.Custom to e.modeCustomPaper,
            ).forEach { (mode, label) ->
                SaltFilterChip(
                    selected = state.setupMode == mode,
                    onClick = {
                        state.setupMode = mode
                        if (mode == ExamModeDto.TimedMock && state.setupTimeLimitMinutes == 0) {
                            state.setupTimeLimitMinutes = 30
                        }
                    },
                    label = { Text(label) },
                )
            }
        }

        OutlinedTextField(
            value = state.setupTitle,
            onValueChange = { state.setupTitle = it },
            label = { Text(e.paperTitleLabel) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        var itemCountText by remember { mutableStateOf(state.setupItemCount.toString()) }
        var timeLimitText by remember { mutableStateOf(state.setupTimeLimitMinutes.toString()) }
        LaunchedEffect(state.setupTimeLimitMinutes) {
            if (timeLimitText.toIntOrNull() != state.setupTimeLimitMinutes && timeLimitText.isNotEmpty()) {
                timeLimitText = state.setupTimeLimitMinutes.toString()
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = itemCountText,
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }.take(3)
                    itemCountText = digits
                    digits.toIntOrNull()?.let { parsed ->
                        state.setupItemCount = parsed.coerceIn(1, 50)
                    }
                },
                label = { Text(e.itemCountLabel) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = timeLimitText,
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }.take(3)
                    timeLimitText = digits
                    digits.toIntOrNull()?.let { parsed ->
                        state.setupTimeLimitMinutes = parsed.coerceIn(0, 240)
                    }
                },
                label = { Text(e.timeLimitMinutesLabel) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !state.busy,
                onClick = state::buildOfflinePaperAndStart,
                shape = SaltContours.Pill,
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(4.dp))
                Text(e.buildOfflinePaperAction)
            }
            OutlinedButton(
                enabled = !state.aiBusy,
                onClick = { state.prepareAi(ExamAiActionDto.GenerateItems, outputLanguage = outputLanguageHint) },
                shape = SaltContours.Pill,
            ) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(e.aiGenerateItemsAction)
            }
        }

        state.errorMessage?.let { err ->
            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        if (state.activeAttempts.isNotEmpty()) {
            Text(e.unfinishedAttemptsTitle, style = MaterialTheme.typography.titleMedium)
            state.activeAttempts.forEach { attempt ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = SaltContours.Card,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${attempt.mode.name} · ${attempt.phase.name}", style = MaterialTheme.typography.titleSmall)
                            Text("rev ${attempt.revision}", style = MaterialTheme.typography.labelSmall)
                        }
                        FilledTonalButton(
                            onClick = { state.resumeAttempt(attempt.attemptId) },
                            shape = SaltContours.Pill,
                        ) { Text(e.resumeAttemptAction) }
                        IconButton(onClick = { state.abandonAttempt(attempt.attemptId) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = e.abandonDraftAction)
                        }
                    }
                }
            }
        }

        if (state.reusablePapers.isNotEmpty()) {
            Text(e.reusablePapersTitle, style = MaterialTheme.typography.titleMedium)
            state.reusablePapers.forEach { paper ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = SaltContours.Card,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(paper.title, style = MaterialTheme.typography.titleSmall)
                            Text("${paper.items.size} ${e.itemCountLabel}", style = MaterialTheme.typography.labelSmall.saltTabularNums())
                        }
                        FilledTonalButton(
                            onClick = { state.startSavedPaper(paper) },
                            shape = SaltContours.Pill,
                        ) { Text(e.startExamAction) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExamAnsweringBody(
    state: ExamState,
    stylusOnlyMode: Boolean,
) {
    val e = LocalSaltStrings.current.v10RcStrings.exam
    val view = state.answeringView ?: return
    val item = state.currentItem ?: return
    val currentAnswer = view.currentAnswer

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 840.dp
        Row(modifier = Modifier.fillMaxSize()) {
            if (isWide) {
                Surface(
                    modifier = Modifier.width(240.dp).fillMaxHeight(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    ExamItemNavigator(
                        items = view.items,
                        progress = view.itemProgress,
                        activeIndex = state.activeItemIndex,
                        onSelect = state::selectItem,
                        e = e,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!isWide) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        view.items.forEachIndexed { idx, itm ->
                            val prog = view.itemProgress.firstOrNull { p -> p.itemId == itm.itemId }
                            val tag = buildString {
                                append("#${idx + 1}")
                                if (prog?.answered == true) append(" ✓")
                                if (prog?.flagged == true) append(" ⚑")
                            }
                            SaltFilterChip(
                                selected = idx == state.activeItemIndex,
                                onClick = { state.selectItem(idx) },
                                label = { Text(tag) },
                            )
                        }
                    }
                }

                // Item header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Q${state.activeItemIndex + 1} / ${view.items.size} · ${formatPointsMilli(item.maxPointsMilli)} pt",
                        style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                        color = SaltTheme.colors.energyCobalt.core,
                    )
                    OutlinedButton(
                        onClick = state::toggleFlagCurrentItem,
                        shape = SaltContours.Pill,
                    ) {
                        Icon(
                            Icons.Rounded.Flag,
                            contentDescription = null,
                            tint = if (currentAnswer?.flagged == true) SaltTheme.colors.energyAmber.core else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(if (currentAnswer?.flagged == true) e.flaggedBadge else e.flagQuestionAction)
                    }
                }

                // Prompt card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = SaltContours.Block,
                    color = SaltTheme.colors.card,
                    border = BorderStroke(1.dp, SaltTheme.colors.divider),
                ) {
                    Text(
                        text = item.prompt,
                        style = SaltTheme.textStyles.activeReading(SaltTheme.readingFace),
                        color = SaltTheme.colors.title,
                        modifier = Modifier.padding(16.dp),
                    )
                }

                // Answer controls by item type
                when (item.itemType) {
                    ExamItemTypeDto.SingleChoice -> {
                        val selected = currentAnswer?.selectedIds.orEmpty().toSet()
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            item.options.forEach { opt ->
                                Surface(
                                    onClick = { state.selectOption(opt.id, multiSelect = false) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = SaltContours.Card,
                                    border = BorderStroke(
                                        1.dp,
                                        if (opt.id in selected) SaltTheme.colors.energyCobalt.core else SaltTheme.colors.cardBorderSubtle,
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = opt.id in selected,
                                            onClick = { state.selectOption(opt.id, multiSelect = false) },
                                        )
                                        Text("${opt.id.uppercase()}. ${opt.text}", style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                    ExamItemTypeDto.MultipleChoice -> {
                        val selected = currentAnswer?.selectedIds.orEmpty().toSet()
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            item.options.forEach { opt ->
                                Surface(
                                    onClick = { state.selectOption(opt.id, multiSelect = true) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = SaltContours.Card,
                                    border = BorderStroke(
                                        1.dp,
                                        if (opt.id in selected) SaltTheme.colors.energyCobalt.core else SaltTheme.colors.cardBorderSubtle,
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = opt.id in selected,
                                            onCheckedChange = { state.selectOption(opt.id, multiSelect = true) },
                                        )
                                        Text("${opt.id.uppercase()}. ${opt.text}", style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                    ExamItemTypeDto.FillBlank, ExamItemTypeDto.ShortAnswer, ExamItemTypeDto.Comprehensive -> {
                        OutlinedTextField(
                            value = state.draftText,
                            onValueChange = state::updateDraftText,
                            label = { Text(e.answerTextPlaceholder) },
                            minLines = if (item.itemType == ExamItemTypeDto.FillBlank) 1 else 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(onClick = state::commitDraftText, shape = SaltContours.Pill) {
                                Text(LocalSaltStrings.current.save)
                            }
                            Text(e.inkAnswerHint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        // Reusable StudyInkSurface scratchpad + undo/redo
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SaltFilterChip(
                                selected = state.inkTool == StudyInkTool.Pen,
                                onClick = { state.inkTool = StudyInkTool.Pen },
                                label = { Text(LocalSaltStrings.current.toolPen) },
                            )
                            SaltFilterChip(
                                selected = state.inkTool == StudyInkTool.Eraser,
                                onClick = { state.inkTool = StudyInkTool.Eraser },
                                label = { Text(LocalSaltStrings.current.toolEraser) },
                            )
                            IconButton(enabled = state.canUndoInk, onClick = state::undoInk) {
                                Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                            }
                            IconButton(enabled = state.canRedoInk, onClick = state::redoInk) {
                                Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                            }
                            Icon(Icons.Rounded.Draw, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        ExamInkPad(
                            strokes = state.currentStrokes.map { it.toRenderStroke() },
                            tool = state.inkTool,
                            color = argbLongToColor(state.inkColor),
                            width = state.inkWidth,
                            stylusOnlyMode = stylusOnlyMode,
                            onStrokeCompleted = state::addInkPaths,
                            onEraserMove = { pt -> state.eraseInkAt(pt) },
                            onInkingChanged = { state.isInking = it },
                            modifier = Modifier.fillMaxWidth().height(220.dp),
                        )
                    }
                }

                // Bottom Previous / Next bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    OutlinedButton(
                        enabled = state.activeItemIndex > 0,
                        onClick = { state.selectItem(state.activeItemIndex - 1) },
                        shape = SaltContours.Pill,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(e.previousItemAction)
                    }
                    if (state.activeItemIndex + 1 < view.items.size) {
                        Button(
                            onClick = { state.selectItem(state.activeItemIndex + 1) },
                            shape = SaltContours.Pill,
                        ) {
                            Text(e.nextItemAction)
                            Spacer(Modifier.size(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    } else {
                        Button(
                            onClick = state::requestSubmitConfirm,
                            shape = SaltContours.Pill,
                        ) {
                            Icon(Icons.Rounded.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(e.submitExamAction)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExamItemNavigator(
    items: List<ExamItemDto>,
    progress: List<ExamItemProgressDto>,
    activeIndex: Int,
    onSelect: (Int) -> Unit,
    e: ExamStrings,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(items.indices.toList()) { idx ->
            val item = items[idx]
            val prog = progress.firstOrNull { it.itemId == item.itemId }
            val selected = idx == activeIndex
            Surface(
                onClick = { onSelect(idx) },
                modifier = Modifier.fillMaxWidth(),
                shape = SaltContours.Card,
                color = if (selected) SaltTheme.colors.energyCobalt.soft else Color.Transparent,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (prog?.answered == true) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = if (prog?.answered == true) e.answeredBadge else e.unansweredBadge,
                        tint = if (prog?.answered == true) SaltTheme.colors.energyEmerald.core else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text("Q${idx + 1}", style = MaterialTheme.typography.labelLarge.saltTabularNums())
                        Text(
                            if (prog?.answered == true) e.answeredBadge else e.unansweredBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (prog?.flagged == true) {
                        Icon(
                            Icons.Rounded.Flag,
                            contentDescription = e.flaggedBadge,
                            tint = SaltTheme.colors.energyAmber.core,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExamReviewBody(
    state: ExamState,
    outputLanguageHint: String,
    onClose: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val e = strings.v10RcStrings.exam
    val review = state.reviewView ?: return
    val summary = review.scoreSummary
    val pctText = summary.percentageX100?.let { "${it / 100}%" } ?: "—"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Score banner
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = SaltContours.Card,
            color = SaltTheme.colors.surfaceSection,
            border = BorderStroke(1.dp, SaltTheme.colors.energyCobalt.border),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(e.scoreSummaryTitle, style = MaterialTheme.typography.labelLarge, color = SaltTheme.colors.energyCobalt.core)
                Text(
                    "${formatPointsMilli(summary.confirmedPointsMilli)} / ${formatPointsMilli(summary.effectiveMaxPointsMilli)} · $pctText",
                    style = MaterialTheme.typography.headlineMedium.saltTabularNums(),
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${e.voidedCountLabel}: ${summary.voidedItemCount} · ${e.pendingGradeCountLabel}: ${summary.pendingItemCount}",
                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val subjectiveIds = review.paper.items
                        .filter { it.itemType == ExamItemTypeDto.ShortAnswer || it.itemType == ExamItemTypeDto.Comprehensive }
                        .map { it.itemId }
                    if (subjectiveIds.isNotEmpty() && review.receipt == null) {
                        OutlinedButton(
                            enabled = !state.aiBusy,
                            onClick = {
                                state.prepareAi(
                                    action = ExamAiActionDto.EvaluateAnswers,
                                    itemIds = subjectiveIds,
                                    outputLanguage = outputLanguageHint,
                                )
                            },
                            shape = SaltContours.Pill,
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(e.aiEvaluateAnswersAction)
                        }
                    }
                    if (state.pendingIndexRefresh) {
                        FilledTonalButton(onClick = state::retryIndexRefresh, shape = SaltContours.Pill) {
                            Text(e.indexPendingRetryAction)
                        }
                    }
                }
            }
        }

        // Per-item review cards
        review.paper.items.forEachIndexed { idx, item ->
            val key = review.paper.keys.firstOrNull { it.itemId == item.itemId }
            val ans = review.answers.firstOrNull { it.itemId == item.itemId }
            val grade = review.grades.firstOrNull { it.itemId == item.itemId }
                ?: ExamGradeDto(itemId = item.itemId)
            val suggestion = state.aiSuggestionsByItem[item.itemId]
            val inMistakes = item.itemId in review.reviewDraft.selectedMistakeItemIds

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = SaltContours.Card,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Q${idx + 1} · ${formatPointsMilli(grade.awardedPointsMilli ?: 0)} / ${formatPointsMilli(item.maxPointsMilli)}",
                            style = MaterialTheme.typography.titleSmall.saltTabularNums(),
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (review.receipt == null) {
                            TextButton(
                                onClick = {
                                    state.updateReviewGrade(
                                        grade.copy(
                                            voided = !grade.voided,
                                            voidReason = if (!grade.voided) "User voided" else null,
                                            grader = ExamGraderKindDto.ManualAdjusted,
                                            accepted = true,
                                        ),
                                    )
                                },
                            ) {
                                Icon(Icons.Rounded.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(if (grade.voided) e.unvoidItemAction else e.voidItemAction)
                            }
                        }
                    }
                    Text(item.prompt, style = MaterialTheme.typography.bodyMedium)
                    val studentAnswerText = ans?.selectedIds?.takeIf { it.isNotEmpty() }?.joinToString(", ")
                        ?: ans?.text?.takeIf { it.isNotBlank() }
                        ?: "(blank)"
                    Text("Answer: $studentAnswerText", style = MaterialTheme.typography.bodySmall)

                    // Official Key (visible ONLY in review phase)
                    if (key != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SaltContours.Card,
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(e.officialKeyTitle, style = MaterialTheme.typography.labelMedium, color = SaltTheme.colors.energyEmerald.core)
                                val keyAns = (key.correctOptionIds + key.acceptedAnswers).joinToString(" / ")
                                if (keyAns.isNotBlank()) Text(keyAns, style = MaterialTheme.typography.bodySmall)
                                if (key.explanation.isNotBlank()) Text(key.explanation, style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        // Rubric self-evaluation toggles for subjective items
                        if (key.rubric.isNotEmpty() && !grade.voided) {
                            Text(e.rubricTitle, style = MaterialTheme.typography.labelMedium)
                            key.rubric.forEach { pt ->
                                val mark = grade.rubricMarks.firstOrNull { it.pointId == pt.pointId }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text("${pt.description} (${formatPointsMilli(pt.maxPointsMilli)})", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    listOf(
                                        RubricMarkStatusDto.Covered to e.rubricCovered,
                                        RubricMarkStatusDto.Partial to e.rubricPartial,
                                        RubricMarkStatusDto.Missing to e.rubricMissing,
                                    ).forEach { (status, label) ->
                                        SaltFilterChip(
                                            selected = mark?.status == status,
                                            enabled = review.receipt == null,
                                            onClick = {
                                                val awarded = when (status) {
                                                    RubricMarkStatusDto.Covered -> pt.maxPointsMilli
                                                    RubricMarkStatusDto.Partial -> pt.maxPointsMilli / 2
                                                    else -> 0
                                                }
                                                val updatedMarks = grade.rubricMarks.filterNot { it.pointId == pt.pointId } +
                                                    ExamRubricMarkDto(pt.pointId, status, awarded)
                                                val totalAwarded = updatedMarks.sumOf { it.awardedPointsMilli }.coerceAtMost(item.maxPointsMilli)
                                                state.updateReviewGrade(
                                                    grade.copy(
                                                        awardedPointsMilli = totalAwarded,
                                                        rubricMarks = updatedMarks,
                                                        grader = ExamGraderKindDto.SelfEval,
                                                        accepted = true,
                                                    ),
                                                )
                                            },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // AI suggestion card (never auto-committed)
                    if (suggestion != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SaltContours.Card,
                            color = SaltTheme.colors.energyCobalt.soft,
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "AI: ${formatPointsMilli(suggestion.suggestedPointsMilli)} pt — ${suggestion.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SaltTheme.colors.energyCobalt.onSoft,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { state.acceptAiSuggestion(item.itemId) },
                                        shape = SaltContours.Pill,
                                    ) { Text(e.aiAcceptSuggestionAction) }
                                    TextButton(
                                        onClick = { state.ignoreAiSuggestion(item.itemId) },
                                        shape = SaltContours.Pill,
                                    ) { Text(e.aiIgnoreSuggestionAction) }
                                }
                            }
                        }
                    }

                    // Mistake book toggle + reason selector
                    if (!grade.voided && review.receipt == null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Switch(
                                checked = inMistakes,
                                onCheckedChange = { checked ->
                                    state.updateReviewDraft { draft ->
                                        val nextIds = if (checked) {
                                            (draft.selectedMistakeItemIds + item.itemId).distinct()
                                        } else {
                                            draft.selectedMistakeItemIds - item.itemId
                                        }
                                        val nextReasons = if (checked && item.itemId !in draft.mistakeReasons) {
                                            draft.mistakeReasons + (item.itemId to MistakeReasonDto.ConceptUnclear)
                                        } else {
                                            draft.mistakeReasons
                                        }
                                        draft.copy(
                                            selectedMistakeItemIds = nextIds,
                                            mistakeReasons = nextReasons,
                                        )
                                    }
                                },
                            )
                            Text(e.addToMistakesToggle, style = MaterialTheme.typography.bodySmall)
                        }
                        if (inMistakes) {
                            val selectedReason = review.reviewDraft.mistakeReasons[item.itemId]
                                ?: MistakeReasonDto.ConceptUnclear
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    MistakeReasonDto.ConceptUnclear to e.reasonConceptUnclear,
                                    MistakeReasonDto.MissingSteps to e.reasonMissingSteps,
                                    MistakeReasonDto.MisreadPrompt to e.reasonMisreadPrompt,
                                    MistakeReasonDto.CalculationError to e.reasonCalculationError,
                                ).forEach { (reason, label) ->
                                    SaltFilterChip(
                                        selected = selectedReason == reason,
                                        onClick = {
                                            state.updateReviewDraft { draft ->
                                                draft.copy(
                                                    mistakeReasons = draft.mistakeReasons + (item.itemId to reason),
                                                )
                                            }
                                        },
                                        label = { Text(label) },
                                    )
                                }
                            }
                        }
                    }

                    // Flashcard draft toggles bound to this item
                    val itemCardDrafts = review.reviewDraft.cardDrafts.filter { it.itemId == item.itemId }
                    if (itemCardDrafts.isNotEmpty() && review.receipt == null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            itemCardDrafts.forEach { cardDraft ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Checkbox(
                                        checked = cardDraft.selected,
                                        onCheckedChange = { checked ->
                                            state.updateReviewDraft { draft ->
                                                draft.copy(
                                                    cardDrafts = draft.cardDrafts.map { c ->
                                                        if (c.draftId == cardDraft.draftId) c.copy(selected = checked) else c
                                                    },
                                                )
                                            }
                                        },
                                    )
                                    Text(
                                        "${e.createFlashcardToggle}: ${cardDraft.front}",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Correction document toggle & Commit button
        if (review.receipt == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(
                    checked = review.reviewDraft.createCorrectionDocument,
                    onCheckedChange = { checked ->
                        state.updateReviewDraft { it.copy(createCorrectionDocument = checked) }
                    },
                )
                Text(e.createCorrectionDocToggle)
            }
            Button(
                enabled = !state.busy,
                onClick = { state.commitExamReview(e.examCommittedToast) },
                shape = SaltContours.Pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(e.commitExamReviewAction)
            }
        } else {
            Button(
                onClick = onClose,
                shape = SaltContours.Pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(strings.done)
            }
        }
    }
}

@Composable
private fun ExamInkPad(
    strokes: List<RenderStrokeDto>,
    tool: StudyInkTool?,
    color: Color,
    width: Float,
    stylusOnlyMode: Boolean,
    onStrokeCompleted: (List<List<StrokeSample>>) -> Unit,
    onEraserMove: (Offset) -> Unit,
    onInkingChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val transform = remember(boxSize) {
        if (boxSize.width <= 0 || boxSize.height <= 0) {
            PageTransform(Offset.Zero, 0f, Size(EXAM_INK_CANVAS_WIDTH, EXAM_INK_CANVAS_HEIGHT))
        } else {
            val sx = boxSize.width / EXAM_INK_CANVAS_WIDTH
            val sy = boxSize.height / EXAM_INK_CANVAS_HEIGHT
            val scale = minOf(sx, sy).coerceAtLeast(0.05f)
            val ox = (boxSize.width - EXAM_INK_CANVAS_WIDTH * scale) * 0.5f
            val oy = (boxSize.height - EXAM_INK_CANVAS_HEIGHT * scale) * 0.5f
            PageTransform(Offset(ox, oy), scale, Size(EXAM_INK_CANVAS_WIDTH, EXAM_INK_CANVAS_HEIGHT))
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
            tool = tool,
            color = color,
            width = width,
            stylusOnlyMode = stylusOnlyMode,
            onStrokeCompleted = onStrokeCompleted,
            onEraserMove = onEraserMove,
            onInkingChanged = onInkingChanged,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun PdfInkStrokeDto.toRenderStroke(): RenderStrokeDto =
    StrokeGeometry.buildOptimisticRenderStroke(
        tempId = strokeId,
        brush = brushKind,
        colorArgb = colorArgb,
        baseWidth = baseWidth,
        points = points.map { StrokeSample(it.x, it.y, it.pressure, it.dtMs) },
    )

internal fun formatPointsMilli(milli: Int): String {
    val whole = milli / 1000
    val frac = (kotlin.math.abs(milli) % 1000) / 100
    return if (frac == 0) "$whole" else "$whole.$frac"
}

private fun formatCountdownMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "${min.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}"
}
