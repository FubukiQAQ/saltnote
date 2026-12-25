package com.saltnote.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.bridge.FsrsCardStateDto
import com.saltnote.bridge.ReviewCardViewDto
import com.saltnote.ui.components.MarkdownContent
import com.saltnote.ui.components.LearningCitationChips
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.RelatedSparkChip
import com.saltnote.bridge.RelatedNoteSparkDto
import com.saltnote.ui.components.SaltAction
import com.saltnote.ui.components.SaltActionVariant
import com.saltnote.ui.components.SaltAssistChip
import com.saltnote.ui.components.SaltEmptyState
import com.saltnote.ui.components.SaltEnergyProgressBar
import com.saltnote.ui.components.SaltEnergySurface
import com.saltnote.ui.components.SaltFacetIcon
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.SaltFloatingPill
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltIconAction
import com.saltnote.ui.components.SaltKeycapHint
import com.saltnote.ui.components.SaltSegment
import com.saltnote.ui.components.SaltSegmentedPill
import com.saltnote.ui.components.SaltSegmentedReviewProgress
import com.saltnote.ui.components.SaltSpectrumAccentBar
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.components.rememberVaultImageBitmap
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Single density-aware swipe rating resolver shared by border tint, hover preview badge, and onDragEnd commit.
 * Mapping follows Section 04/09: Left = 1 (Again), Right = 3 (Good), Up = 4 (Easy).
 */
internal fun resolveSwipeRating(
    dragXDp: Float,
    dragYDp: Float,
    revealed: Boolean,
    enabled: Boolean,
): Int? {
    if (!enabled || !revealed) return null
    val upThresholdDp = 84f
    val horizontalThresholdDp = 96f
    return when {
        dragYDp < -upThresholdDp && abs(dragYDp) > abs(dragXDp) -> 4
        dragXDp > horizontalThresholdDp -> 3
        dragXDp < -horizontalThresholdDp -> 1
        else -> null
    }
}

@Composable
fun FsrsReviewScreen(
    state: SaltAppState,
    isCompact: Boolean = false,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    val compactBottomInset = LocalSaltCompactBottomBarInset.current
    var showAllCards by remember { mutableStateOf(false) }
    var showSessionSettings by remember { mutableStateOf(false) }
    var showMoreStudyMenu by remember { mutableStateOf(false) }
    var showCreateCardDialog by remember { mutableStateOf(false) }
    var editingCard by remember { mutableStateOf<FsrsCardStateDto?>(null) }
    var deletingCard by remember { mutableStateOf<FsrsCardStateDto?>(null) }

    val anyDialogOpen = showCreateCardDialog ||
        editingCard != null ||
        deletingCard != null ||
        state.leechTargetCard != null ||
        state.activeSlicePreviewCard != null ||
        state.showCommandPalette ||
        state.showShortcutCheatsheet

    LaunchedEffect(state.activeReviewFocusLabel) {
        if (state.activeReviewFocusLabel != null) showAllCards = false
    }

    LaunchedEffect(state.microSessionPlan, state.dueCards.size) {
        if (state.microSessionPlan == null && !state.isMicroSessionFinished && !state.isBuildingReviewSession) {
            state.startMicroReviewSession()
        }
    }

    val screenPadding = if (isCompact) {
        PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = if (showAllCards) 0.dp else 12.dp + compactBottomInset,
        )
    } else {
        PaddingValues(horizontal = 24.dp, vertical = 18.dp)
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(if (showAllCards) colors.paper else colors.reviewBase),
        contentAlignment = Alignment.TopCenter,
    ) {
        val showInlineStudyButtons = !isCompact && maxWidth >= 780.dp
        val showCompactNewCardIconOnly = maxWidth < 460.dp
        Column(
            modifier = Modifier
                .widthIn(max = 872.dp)
                .fillMaxSize()
                .padding(screenPadding),
            verticalArrangement = Arrangement.spacedBy(if (isCompact) 10.dp else 14.dp),
        ) {
            // Calm Unified Header: Mode Segment + More Study + Session Settings + New Card
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 8.dp),
            ) {
                SaltSegment(
                    options = listOf(
                        false to strings.hubMicroReviewTitle,
                        true to "${strings.allCardsLabel} (${state.allCards.size})",
                    ),
                    selected = showAllCards,
                    onSelect = { wantAll ->
                        showAllCards = wantAll
                        if (!wantAll && state.microSessionPlan == null && !state.isMicroSessionFinished && !state.isBuildingReviewSession) {
                            state.startMicroReviewSession()
                        }
                    },
                    compact = isCompact,
                    modifier = if (isCompact) Modifier.weight(1f, fill = false) else Modifier,
                )

                if (!isCompact) {
                    Spacer(Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(0.01f, fill = true))
                }

                if (showInlineStudyButtons) {
                    SaltAction(
                        label = strings.v10RcStrings.exam.startExamAction,
                        variant = SaltActionVariant.Secondary,
                        onClick = { state.openExamWorkspace(com.saltnote.bridge.ExamModeDto.QuickQuiz) },
                    )
                    SaltAction(
                        label = "${strings.v10RcStrings.exam.mistakesBookTitle} (${state.mistakeState.openMistakeCount})",
                        variant = SaltActionVariant.Secondary,
                        onClick = { state.openMistakesViewer() },
                    )
                } else {
                    Box {
                        SaltIconAction(
                            icon = Icons.Rounded.Quiz,
                            contentDescription = v4.reviewMoreStudyAction,
                            compact = isCompact,
                            onClick = { showMoreStudyMenu = true },
                        )
                        DropdownMenu(
                            expanded = showMoreStudyMenu,
                            onDismissRequest = { showMoreStudyMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(strings.v10RcStrings.exam.startExamAction) },
                                onClick = {
                                    showMoreStudyMenu = false
                                    state.openExamWorkspace(com.saltnote.bridge.ExamModeDto.QuickQuiz)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("${strings.v10RcStrings.exam.mistakesBookTitle} (${state.mistakeState.openMistakeCount})") },
                                onClick = {
                                    showMoreStudyMenu = false
                                    state.openMistakesViewer()
                                },
                            )
                        }
                    }
                }

                if (!showAllCards) {
                    Box {
                        SaltIconAction(
                            icon = Icons.Rounded.Tune,
                            contentDescription = strings.reviewSessionSettings,
                            selected = showSessionSettings,
                            compact = isCompact,
                            onClick = { showSessionSettings = true },
                        )
                        DropdownMenu(
                            expanded = showSessionSettings,
                            onDismissRequest = { showSessionSettings = false },
                        ) {
                            Column(
                                modifier = Modifier
                                    .widthIn(min = 240.dp, max = 280.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(strings.reviewSessionSettings, style = SaltTheme.textStyles.uiTitle, color = colors.title)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(180 to "3m", 300 to "5m", 600 to "10m").forEach { (secs, tag) ->
                                        SaltFilterChip(
                                            selected = state.microSessionBudgetSecs == secs,
                                            onClick = { state.startMicroReviewSession(budgetSeconds = secs) },
                                            label = { Text(tag, style = SaltTheme.textStyles.meta.saltTabularNums()) },
                                        )
                                    }
                                }
                                SaltHairlineDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            state.startMicroReviewSession(rescueMode = !state.microSessionRescueMode)
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(strings.microSessionRescueMode, style = SaltTheme.textStyles.uiBody, color = colors.body)
                                    Switch(
                                        checked = state.microSessionRescueMode,
                                        onCheckedChange = { state.startMicroReviewSession(rescueMode = it) },
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { state.geekSwipeEnabled = !state.geekSwipeEnabled },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(strings.microSessionGeekSwipe, style = SaltTheme.textStyles.uiBody, color = colors.body)
                                    Switch(
                                        checked = state.geekSwipeEnabled,
                                        onCheckedChange = { state.geekSwipeEnabled = it },
                                    )
                                }
                            }
                        }
                    }
                }

                if (showCompactNewCardIconOnly) {
                    SaltIconAction(
                        icon = Icons.Rounded.Add,
                        contentDescription = strings.newCard,
                        compact = isCompact,
                        onClick = { showCreateCardDialog = true },
                    )
                } else {
                    SaltAction(
                        label = strings.newCard,
                        icon = Icons.Rounded.Add,
                        variant = SaltActionVariant.Secondary,
                        onClick = { showCreateCardDialog = true },
                    )
                }
            }

            if (!showAllCards) {
                state.activeReviewFocusLabel?.let { label ->
                    SaltAssistChip(
                        onClick = { state.startMicroReviewSession() },
                        label = { Text(strings.focusedReviewPrefix + label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Icon(Icons.Rounded.Close, strings.clearFocusAction, Modifier.size(16.dp)) },
                    )
                }
                MicroReviewWorkspace(
                    state = state,
                    isCompact = isCompact,
                    keyboardActive = !anyDialogOpen,
                    onEditCard = { card -> editingCard = card.toFsrsCardStateDto() },
                    onDeleteCard = { card -> deletingCard = card.toFsrsCardStateDto() },
                    onOpenAllCards = { showAllCards = true },
                    onStopToday = {
                        state.microSessionPlan = null
                        state.isMicroSessionFinished = false
                        state.selectedTab = NavTab.Home
                    },
                    modifier = Modifier.weight(1f),
                )
            } else {
                AllCardsManagerView(
                    state = state,
                    onEditCard = { editingCard = it },
                    onDeleteCard = { deletingCard = it },
                    contentPadding = PaddingValues(bottom = if (isCompact) 16.dp + compactBottomInset else 0.dp),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    state.leechTargetCard?.let { card ->
        LeechRemediationDialog(state, card)
    }

    state.activeSlicePreviewCard?.let { sliceCard ->
        LaunchedEffect(state.client, sliceCard.pageId) {
            state.refreshSliceRelatedSparks(sliceCard.pageId)
        }
        SlicePreviewDialog(
            vaultPath = state.client.vaultPath,
            card = sliceCard,
            sparks = state.sliceRelatedSparks,
            onOpenRelated = { pageId ->
                state.activeSlicePreviewCard = null
                state.openPage(pageId)
            },
            onDismiss = { state.activeSlicePreviewCard = null },
            onEnterFullPage = { state.jumpToCardAnchor(sliceCard) },
        )
    }

    if (showCreateCardDialog) {
        FlashcardEditorDialog(
            title = strings.newCard,
            initialFront = "",
            initialBack = "",
            onDismiss = { showCreateCardDialog = false },
            onSave = { f, b ->
                state.createManualFlashcard(f, b)
                showCreateCardDialog = false
            },
        )
    }

    editingCard?.let { card ->
        FlashcardEditorDialog(
            title = strings.editCard,
            initialFront = card.front,
            initialBack = card.back,
            onDismiss = { editingCard = null },
            onSave = { f, b ->
                state.updateFlashcard(card.pageId, card.cardId, f, b)
                editingCard = null
            },
        )
    }

    deletingCard?.let { card ->
        AlertDialog(
            shape = SaltContours.Dialog,
            onDismissRequest = { deletingCard = null },
            title = { Text(strings.deleteCardTitle) },
            text = { Text(strings.deleteCardConfirm) },
            confirmButton = {
                Button(
                    shape = SaltContours.Pill,
                    onClick = {
                        state.deleteFlashcard(card.pageId, card.cardId)
                        deletingCard = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(strings.confirmDelete) }
            },
            dismissButton = {
                TextButton(onClick = { deletingCard = null }, shape = SaltContours.Pill) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun MicroReviewWorkspace(
    state: SaltAppState,
    isCompact: Boolean,
    keyboardActive: Boolean,
    onEditCard: (ReviewCardViewDto) -> Unit,
    onDeleteCard: (ReviewCardViewDto) -> Unit,
    onOpenAllCards: () -> Unit,
    onStopToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val plan = state.microSessionPlan
    val currentCard = if (!state.isMicroSessionFinished) {
        plan?.cards?.getOrNull(state.microSessionIndex)
    } else {
        null
    }
    val reviewFocusRequester = remember { FocusRequester() }

    LaunchedEffect(keyboardActive, currentCard?.cardId) {
        if (keyboardActive && currentCard != null && isDesktopPlatform()) {
            runCatching { reviewFocusRequester.requestFocus() }
        }
    }

    if (plan == null || state.isBuildingReviewSession) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (state.isBuildingReviewSession) {
                SaltEnergyProgressBar(
                    modifier = Modifier.widthIn(max = 320.dp).progressSemantics(),
                    energy = extColors.energyEmerald,
                )
            } else {
                FilledTonalButton(
                    onClick = { state.startMicroReviewSession() },
                    shape = SaltContours.Pill,
                ) {
                    Text(strings.hubReadyStart)
                }
            }
        }
        return
    }

    if (currentCard == null) {
        val hasAnyCardsDue = state.dueCards.isNotEmpty()
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            SaltTonalSection(
                modifier = Modifier.widthIn(max = 540.dp),
                shape = SaltContours.Dialog,
                contentPadding = 28.dp,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SaltFacetIcon(
                        icon = Icons.Rounded.CheckCircle,
                        energy = extColors.energyEmerald,
                        containerSize = 56.dp,
                        iconSize = 30.dp,
                    )
                    SaltSpectrumAccentBar(energy = extColors.energyEmerald, width = 52.dp, height = 4.dp)
                    Text(
                        text = if (plan.cards.isEmpty() && !hasAnyCardsDue) {
                            strings.hubNoCardsDue
                        } else {
                            strings.microSessionCompleteTitle
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (plan.cards.isNotEmpty()) {
                        Surface(
                            color = extColors.energyEmerald.soft,
                            contentColor = extColors.energyEmerald.onSoft,
                            shape = SaltContours.Pill,
                        ) {
                            Text(
                                text = "${plan.cards.size} / ${plan.cards.size}",
                                style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (hasAnyCardsDue) {
                            Button(
                                onClick = { state.startMicroReviewSession(budgetSeconds = 180) },
                                shape = SaltContours.Pill,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(strings.microSessionAnotherRound)
                            }
                        } else {
                            Button(
                                shape = SaltContours.Pill,
                                onClick = onOpenAllCards,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(strings.allCardsLabel)
                            }
                        }
                        FilledTonalButton(
                            shape = SaltContours.Pill,
                            onClick = onStopToday,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(strings.microSessionStopToday)
                        }
                    }
                }
            }
        }
        return
    }

    val totalCards = plan.cards.size.coerceAtLeast(1)
    val doneCards = state.microSessionIndex.coerceIn(0, totalCards)
    val remainingFraction = (totalCards - doneCards).toFloat() / totalCards.toFloat()
    val estMinutesLeft = if (plan.estimatedSeconds > 0) {
        ceil((plan.estimatedSeconds * remainingFraction) / 60.0).toInt().coerceAtLeast(1)
    } else {
        null
    }
    val retention = (currentCard.retrievability * 100.0).roundToInt()
    val v4 = strings.v4Strings
    val density = LocalDensity.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(reviewFocusRequester)
            .focusable()
            .onKeyEvent { ev ->
                if (!keyboardActive || ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (ev.isCtrlPressed || ev.isMetaPressed || ev.isAltPressed) return@onKeyEvent false
                if (state.feynmanExpanded || state.isSubmittingMicroRating) return@onKeyEvent false
                if (!state.currentCardRevealed) {
                    if (ev.key == Key.Spacebar || ev.key == Key.Enter) {
                        state.revealCurrentCard(currentCard.toFsrsCardStateDto())
                        true
                    } else {
                        false
                    }
                } else {
                    when (ev.key) {
                        Key.One -> { state.submitMicroCardRating(currentCard, 1); true }
                        Key.Two -> { state.submitMicroCardRating(currentCard, 2); true }
                        Key.Three -> { state.submitMicroCardRating(currentCard, 3); true }
                        Key.Four -> { state.submitMicroCardRating(currentCard, 4); true }
                        else -> false
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Segmented Session Progress Header
        Column(
            modifier = Modifier.widthIn(max = 872.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val timePart = estMinutesLeft?.let { " · ${v4.reviewApproxMinFormat.replace("%d", it.toString())}" }.orEmpty()
                Text(
                    text = "${(doneCards + 1).coerceAtMost(totalCards)} / $totalCards$timePart",
                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                    color = extColors.secondary,
                )
                Surface(
                    color = extColors.subtle,
                    contentColor = extColors.secondary,
                    border = BorderStroke(1.dp, extColors.divider),
                    shape = SaltContours.Micro,
                ) {
                    Text(
                        text = if (currentCard.reps == 0) v4.reviewNewCardBadge else "R $retention%",
                        style = SaltTheme.textStyles.meta.saltTabularNums(),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            SaltSegmentedReviewProgress(
                totalCount = totalCards,
                completedCount = doneCards,
                currentIndex = doneCards,
            )
        }

        // Card Area gets remaining space AFTER bottom actions measure intrinsically (prevents cropping on short screens!)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = currentCard,
                label = "fsrs-card-transition",
            ) { card ->
                var dragXPx by remember(card.cardId) { mutableStateOf(0f) }
                var dragYPx by remember(card.cardId) { mutableStateOf(0f) }
                val animX by animateFloatAsState(dragXPx)
                val animY by animateFloatAsState(dragYPx)
                val dragXDp = with(density) { dragXPx.toDp().value }
                val dragYDp = with(density) { dragYPx.toDp().value }

                val pendingSwipeRating = resolveSwipeRating(
                    dragXDp = dragXDp,
                    dragYDp = dragYDp,
                    revealed = state.currentCardRevealed,
                    enabled = state.geekSwipeEnabled && !state.isSubmittingMicroRating,
                )

                val swipeBorderColor = when (pendingSwipeRating) {
                    1 -> extColors.ratingAgainFg
                    3 -> extColors.ratingGoodFg
                    4 -> extColors.ratingEasyFg
                    else -> extColors.border
                }

                val maxDragXPx = with(density) { 240.dp.toPx() }
                val maxDragUpPx = with(density) { 200.dp.toPx() }
                val maxDragDownPx = with(density) { 80.dp.toPx() }

                Surface(
                    modifier = Modifier
                        .widthIn(max = 872.dp)
                        .fillMaxSize()
                        .offset { IntOffset(animX.roundToInt(), animY.roundToInt()) }
                        .graphicsLayer {
                            val animXDp = with(density) { animX.toDp().value }
                            rotationZ = (animXDp / 24f).coerceIn(-12f, 12f)
                        }
                        .pointerInput(card.cardId, state.currentCardRevealed, state.geekSwipeEnabled, state.isSubmittingMicroRating, maxDragXPx) {
                            if (!state.geekSwipeEnabled || !state.currentCardRevealed || state.isSubmittingMicroRating) return@pointerInput
                            detectDragGestures(
                                onDragEnd = {
                                    val rating = resolveSwipeRating(
                                        dragXDp = with(density) { dragXPx.toDp().value },
                                        dragYDp = with(density) { dragYPx.toDp().value },
                                        revealed = state.currentCardRevealed,
                                        enabled = state.geekSwipeEnabled && !state.isSubmittingMicroRating,
                                    )
                                    dragXPx = 0f
                                    dragYPx = 0f
                                    if (rating != null) {
                                        state.submitMicroCardRating(card, rating)
                                    }
                                },
                                onDragCancel = {
                                    dragXPx = 0f
                                    dragYPx = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragXPx = (dragXPx + dragAmount.x).coerceIn(-maxDragXPx, maxDragXPx)
                                    dragYPx = (dragYPx + dragAmount.y).coerceIn(-maxDragUpPx, maxDragDownPx)
                                },
                            )
                        }
                        .clickable(enabled = !state.currentCardRevealed) {
                            state.revealCurrentCard(card.toFsrsCardStateDto())
                        },
                    shape = SaltContours.Study,
                    color = extColors.card,
                    border = BorderStroke(
                        width = if (pendingSwipeRating != null) 2.dp else 1.dp,
                        color = swipeBorderColor,
                    ),
                    shadowElevation = 1.dp,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(if (isCompact) 18.dp else 28.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = card.sourcePageTitle.ifBlank { strings.viewSourceNote },
                                    style = SaltTheme.textStyles.meta,
                                    color = extColors.tertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    val hasSliceOrContext =
                                        !card.sliceAssetPath.isNullOrBlank() ||
                                            !card.contextExcerpt.isNullOrBlank()
                                    val hasMaterialSource = card.materialId != null && card.materialSourceRefId != null
                                    SaltAction(
                                        label = when {
                                            hasMaterialSource -> strings.v07BetaStrings.viewSource
                                            hasSliceOrContext -> strings.slicePreviewTitle
                                            else -> v4.openOriginalNoteAction
                                        },
                                        variant = SaltActionVariant.Text,
                                        onClick = {
                                            if (hasMaterialSource) {
                                                state.openCardMaterialSource(card)
                                            } else if (hasSliceOrContext) {
                                                state.recordCardVisit(card.cardId, card.pageId)
                                                state.activeSlicePreviewCard = card
                                            } else {
                                                state.jumpToCardAnchor(card)
                                            }
                                        },
                                    )
                                    var cardMenuOpen by remember(card.cardId) { mutableStateOf(false) }
                                    Box {
                                        IconButton(
                                            onClick = { cardMenuOpen = true },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.MoreVert,
                                                contentDescription = v4.reviewCardMoreActions,
                                                tint = extColors.secondary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        DropdownMenu(expanded = cardMenuOpen, onDismissRequest = { cardMenuOpen = false }) {
                                            DropdownMenuItem(
                                                text = { Text(strings.editCard) },
                                                leadingIcon = { Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp)) },
                                                onClick = {
                                                    cardMenuOpen = false
                                                    state.recordCardVisit(card.cardId, card.pageId)
                                                    onEditCard(card)
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(strings.deleteCard, color = extColors.error) },
                                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = extColors.error, modifier = Modifier.size(16.dp)) },
                                                onClick = {
                                                    cardMenuOpen = false
                                                    onDeleteCard(card)
                                                },
                                            )
                                        }
                                    }
                                }
                            }

                            if (card.lapses >= 2 || (card.reps >= 3 && card.difficulty >= 7.8)) {
                                SaltAssistChip(
                                    onClick = { state.requestLeechRemediation(card) },
                                    label = { Text(strings.leechBadgeLabel) },
                                    energy = extColors.energyCoral,
                                    trailingIcon = { Icon(Icons.Rounded.Tune, strings.leechRemediateAction, Modifier.size(16.dp)) },
                                )
                            }

                            SaltHairlineDivider()

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                val isShortPlainPrompt = card.front.length <= 90 &&
                                    !card.front.contains('\n') &&
                                    !card.front.contains('$') &&
                                    !card.front.contains('#') &&
                                    !card.front.contains("```")
                                Box(
                                    modifier = Modifier.widthIn(max = 650.dp).fillMaxWidth(),
                                    contentAlignment = if (isShortPlainPrompt && !state.currentCardRevealed) Alignment.Center else Alignment.TopStart,
                                ) {
                                    if (isShortPlainPrompt) {
                                        Text(
                                            text = card.front,
                                            style = SaltTheme.textStyles.question,
                                            color = extColors.title,
                                            textAlign = if (state.currentCardRevealed) TextAlign.Start else TextAlign.Center,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = if (state.currentCardRevealed) 4.dp else 18.dp),
                                        )
                                    } else {
                                        MarkdownContent(
                                            markdown = card.front,
                                            compact = isCompact,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }

                                // Strictly keep answer out of composition/semantics until explicitly revealed
                                if (state.currentCardRevealed) {
                                    Column(
                                        modifier = Modifier.widthIn(max = 650.dp).fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        SaltHairlineDivider()
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(extColors.ratingEasyBg.copy(alpha = 0.35f), SaltContours.Block)
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                        ) {
                                            MarkdownContent(
                                                markdown = card.back,
                                                compact = isCompact,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                        card.sliceAssetPath?.let { sliceRel ->
                                            val thumb = rememberVaultImageBitmap(
                                                vaultPath = state.client.vaultPath,
                                                primaryRelPath = sliceRel,
                                            )
                                            if (thumb != null) {
                                                OutlinedCard(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { state.activeSlicePreviewCard = card },
                                                    shape = SaltContours.Block,
                                                    border = BorderStroke(1.dp, extColors.divider),
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(10.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    ) {
                                                        Image(
                                                            bitmap = thumb,
                                                            contentDescription = strings.slicePreviewTitle,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier
                                                                .size(56.dp)
                                                                .clip(SaltContours.Micro),
                                                        )
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                strings.slicePreviewTitle,
                                                                style = SaltTheme.textStyles.uiTitle,
                                                                color = extColors.title,
                                                            )
                                                            card.contextExcerpt?.takeIf { it.isNotBlank() }?.let { ex ->
                                                                Text(
                                                                    text = ex,
                                                                    style = SaltTheme.textStyles.meta,
                                                                    color = extColors.secondary,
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
                                } else if (card.cardId == currentCard.cardId) {
                                    Box(modifier = Modifier.widthIn(max = 650.dp).fillMaxWidth()) {
                                        ActiveRecallTools(state, card)
                                    }
                                    Text(
                                        text = strings.microSessionTapToFlip,
                                        style = SaltTheme.textStyles.meta,
                                        color = extColors.tertiary,
                                    )
                                }
                            }
                        }

                        pendingSwipeRating?.let { rating ->
                            val (label, containerColor, textColor) = when (rating) {
                                1 -> Triple(strings.ratingAgain, extColors.ratingAgainBg, extColors.ratingAgainFg)
                                4 -> Triple(strings.ratingEasy, extColors.ratingEasyBg, extColors.ratingEasyFg)
                                else -> Triple(strings.ratingGood, extColors.ratingGoodBg, extColors.ratingGoodFg)
                            }
                            Surface(
                                color = containerColor,
                                border = BorderStroke(1.dp, textColor),
                                shape = SaltContours.Control,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 56.dp),
                            ) {
                                Text(
                                    text = label,
                                    style = SaltTheme.textStyles.uiTitle,
                                    color = textColor,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Reveal / Rating Dock: measured intrinsically FIRST so actions stay visible on short screens
        Column(
            modifier = Modifier
                .widthIn(max = 872.dp)
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!state.currentCardRevealed) {
                SaltAction(
                    label = strings.showAnswer,
                    icon = Icons.Rounded.Visibility,
                    variant = SaltActionVariant.Primary,
                    trailingKeycap = if (!isCompact && isDesktopPlatform()) "Space" else null,
                    compact = isCompact,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    onClick = { state.revealCurrentCard(currentCard.toFsrsCardStateDto()) },
                )
            } else {
                if (isCompact && state.geekSwipeEnabled) {
                    Text(
                        text = strings.microSessionSwipeHint,
                        style = SaltTheme.textStyles.meta,
                        color = extColors.tertiary,
                    )
                }
                val isSubmitting = state.isSubmittingMicroRating
                val submittingVal = state.submittingMicroRatingValue
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val useTwoByTwoGrid = maxWidth < 360.dp ||
                        density.fontScale >= 1.35f ||
                        (isCompact && maxWidth < 400.dp && density.fontScale > 1.15f)
                    val showKeycaps = !isCompact && isDesktopPlatform()
                    if (useTwoByTwoGrid) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ReviewRatingButton(
                                    label = strings.ratingAgain,
                                    keycap = if (showKeycaps) "1" else null,
                                    bg = extColors.ratingAgainBg,
                                    fg = extColors.ratingAgainFg,
                                    borderColor = extColors.ratingAgainBorder,
                                    enabled = !isSubmitting,
                                    loading = isSubmitting && submittingVal == 1,
                                    onClick = { state.submitMicroCardRating(currentCard, 1) },
                                    modifier = Modifier.weight(1f),
                                )
                                ReviewRatingButton(
                                    label = strings.ratingHard,
                                    keycap = if (showKeycaps) "2" else null,
                                    bg = extColors.ratingHardBg,
                                    fg = extColors.ratingHardFg,
                                    borderColor = extColors.ratingHardBorder,
                                    enabled = !isSubmitting,
                                    loading = isSubmitting && submittingVal == 2,
                                    onClick = { state.submitMicroCardRating(currentCard, 2) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ReviewRatingButton(
                                    label = strings.ratingGood,
                                    keycap = if (showKeycaps) "3" else null,
                                    bg = extColors.ratingGoodBg,
                                    fg = extColors.ratingGoodFg,
                                    borderColor = extColors.ratingGoodBorder,
                                    enabled = !isSubmitting,
                                    loading = isSubmitting && submittingVal == 3,
                                    onClick = { state.submitMicroCardRating(currentCard, 3) },
                                    modifier = Modifier.weight(1f),
                                )
                                ReviewRatingButton(
                                    label = strings.ratingEasy,
                                    keycap = if (showKeycaps) "4" else null,
                                    bg = extColors.ratingEasyBg,
                                    fg = extColors.ratingEasyFg,
                                    borderColor = extColors.ratingEasyBorder,
                                    enabled = !isSubmitting,
                                    loading = isSubmitting && submittingVal == 4,
                                    onClick = { state.submitMicroCardRating(currentCard, 4) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ReviewRatingButton(
                                label = strings.ratingAgain,
                                keycap = if (showKeycaps) "1" else null,
                                bg = extColors.ratingAgainBg,
                                fg = extColors.ratingAgainFg,
                                borderColor = extColors.ratingAgainBorder,
                                enabled = !isSubmitting,
                                loading = isSubmitting && submittingVal == 1,
                                onClick = { state.submitMicroCardRating(currentCard, 1) },
                                modifier = Modifier.weight(1f),
                            )
                            ReviewRatingButton(
                                label = strings.ratingHard,
                                keycap = if (showKeycaps) "2" else null,
                                bg = extColors.ratingHardBg,
                                fg = extColors.ratingHardFg,
                                borderColor = extColors.ratingHardBorder,
                                enabled = !isSubmitting,
                                loading = isSubmitting && submittingVal == 2,
                                onClick = { state.submitMicroCardRating(currentCard, 2) },
                                modifier = Modifier.weight(1f),
                            )
                            ReviewRatingButton(
                                label = strings.ratingGood,
                                keycap = if (showKeycaps) "3" else null,
                                bg = extColors.ratingGoodBg,
                                fg = extColors.ratingGoodFg,
                                borderColor = extColors.ratingGoodBorder,
                                enabled = !isSubmitting,
                                loading = isSubmitting && submittingVal == 3,
                                onClick = { state.submitMicroCardRating(currentCard, 3) },
                                modifier = Modifier.weight(1f),
                            )
                            ReviewRatingButton(
                                label = strings.ratingEasy,
                                keycap = if (showKeycaps) "4" else null,
                                bg = extColors.ratingEasyBg,
                                fg = extColors.ratingEasyFg,
                                borderColor = extColors.ratingEasyBorder,
                                enabled = !isSubmitting,
                                loading = isSubmitting && submittingVal == 4,
                                onClick = { state.submitMicroCardRating(currentCard, 4) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (!isCompact && isDesktopPlatform()) {
                Text(
                    text = strings.shortcutsHintReview,
                    style = SaltTheme.textStyles.meta,
                    color = extColors.tertiary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveRecallTools(state: SaltAppState, card: ReviewCardViewDto) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    var hintExpanded by remember(card.cardId) { mutableStateOf(false) }
    var quizExpanded by remember(card.cardId) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SaltFilterChip(
                selected = hintExpanded,
                onClick = {
                    hintExpanded = !hintExpanded
                    if (hintExpanded) state.requestCurrentCardHint(card)
                },
                label = { Text(strings.activeRecallHintAction) },
                energy = extColors.energyEmerald,
            )
            SaltFilterChip(
                selected = state.feynmanExpanded,
                onClick = { state.feynmanExpanded = !state.feynmanExpanded },
                label = { Text(strings.activeRecallFeynmanAction) },
                energy = extColors.energyEmerald,
            )
            SaltFilterChip(
                selected = quizExpanded,
                onClick = {
                    quizExpanded = !quizExpanded
                    if (quizExpanded) state.generateCurrentCardTransferQuiz(card)
                },
                label = { Text(strings.activeRecallTransferQuizAction) },
                energy = extColors.energyEmerald,
            )
        }

        if (hintExpanded) {
            val hint = state.activeCardHint?.takeIf { it.isNotBlank() }
            if (state.isLoadingCardHint || hint != null) {
                ActiveRecallPanel(isLoading = state.isLoadingCardHint) {
                    Text(strings.activeRecallHintTitle, style = MaterialTheme.typography.labelLarge)
                    if (hint != null) MarkdownContent(hint, compact = true)
                }
            }
        }

        if (state.feynmanExpanded) {
            OutlinedTextField(
                shape = SaltContours.Chip,
                value = state.feynmanInput,
                onValueChange = { state.feynmanInput = it },
                placeholder = { Text(strings.activeRecallFeynmanPlaceholder) },
                minLines = 2,
                maxLines = 5,
                enabled = !state.isEvaluatingFeynman,
                modifier = Modifier.fillMaxWidth(),
            )
            FilledTonalButton(
                onClick = { state.submitFeynmanExplanation(card) },
                shape = SaltContours.Pill,
                enabled = state.feynmanInput.isNotBlank() && !state.isEvaluatingFeynman,
            ) {
                Text(strings.activeRecallFeynmanSubmit)
            }
            val evaluation = state.feynmanEvaluation
            if (state.isEvaluatingFeynman || evaluation != null) {
                ActiveRecallPanel(isLoading = state.isEvaluatingFeynman) {
                    if (evaluation != null) {
                        Text(
                            text = "${strings.activeRecallFeynmanScorePrefix}${evaluation.masteryScore} / 100",
                            style = MaterialTheme.typography.titleSmall.saltTabularNums(),
                        )
                        if (evaluation.strengths.isNotEmpty()) {
                            Text(strings.activeRecallStrengths, style = MaterialTheme.typography.labelLarge)
                            evaluation.strengths.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                        if (evaluation.gaps.isNotEmpty()) {
                            Text(strings.activeRecallGaps, style = MaterialTheme.typography.labelLarge)
                            evaluation.gaps.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                        MarkdownContent(evaluation.coachFeedbackMarkdown, compact = true)
                        evaluation.mnemonicHook?.takeIf { it.isNotBlank() }?.let {
                            Text(strings.leechMnemonicLabel, style = MaterialTheme.typography.labelLarge)
                            MarkdownContent(it, compact = true)
                        }
                        LearningCitationChips(evaluation.citations) { pageId -> state.openPage(pageId) }
                        val rating = when (evaluation.suggestedRating) {
                            1 -> strings.ratingAgain
                            2 -> strings.ratingHard
                            3 -> strings.ratingGood
                            4 -> strings.ratingEasy
                            else -> null
                        }
                        if (rating != null) {
                            SaltAssistChip(
                                onClick = { state.adoptFeynmanRating(card, evaluation.suggestedRating) },
                                enabled = !state.isEvaluatingFeynman,
                                label = { Text(strings.activeRecallAdoptRatingPrefix + rating) },
                            )
                        }
                    }
                }
            }
        }

        if (quizExpanded) {
            val quiz = state.activeTransferQuiz
            if (state.isLoadingTransferQuiz || quiz != null) {
                ActiveRecallPanel(isLoading = state.isLoadingTransferQuiz) {
                    if (quiz != null) {
                        MarkdownContent(quiz.questionMarkdown, compact = true)
                        if (state.transferQuizAnswerRevealed) {
                            SaltHairlineDivider()
                            MarkdownContent(quiz.answerMarkdown, compact = true)
                        } else {
                            if (quiz.hintMarkdown.isNotBlank()) MarkdownContent(quiz.hintMarkdown, compact = true)
                            TextButton(onClick = { state.transferQuizAnswerRevealed = true }, shape = SaltContours.Pill) {
                                Text(strings.activeRecallTransferReveal)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveRecallPanel(isLoading: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val extColors = SaltTheme.colors
    SaltEnergySurface(
        modifier = Modifier.fillMaxWidth(),
        energy = extColors.energyEmerald,
        isEnergized = isLoading,
        isHighlighted = true,
        shape = SaltContours.Card,
        containerColor = extColors.surfaceSubtle,
        showTopAura = true,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isLoading) {
                SaltEnergyProgressBar(Modifier.progressSemantics(), energy = extColors.energyEmerald)
            }
            content()
        }
    }
}

@Composable
private fun LeechRemediationDialog(state: SaltAppState, card: ReviewCardViewDto) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val proposal = state.activeLeechProposal
    val drafts = remember(card.cardId, proposal) {
        mutableStateListOf(*proposal?.replacementCards.orEmpty().toTypedArray())
    }
    AlertDialog(
        shape = SaltContours.Dialog,
        onDismissRequest = state::dismissLeechDialog,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SaltFacetIcon(Icons.Rounded.Tune, extColors.energyCoral)
                Text(strings.leechDialogTitle)
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.isLoadingLeechProposal || state.isApplyingLeechSplit) {
                    SaltEnergyProgressBar(Modifier.progressSemantics(), energy = extColors.energyCoral)
                }
                state.leechErrorMessage?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error)
                    if (proposal == null) {
                        TextButton(onClick = { state.requestLeechRemediation(card) }, shape = SaltContours.Pill) {
                            Text(strings.leechRemediateAction)
                        }
                    }
                }
                if (proposal != null) {
                    Text(strings.leechDiagnosisLabel, style = MaterialTheme.typography.labelLarge)
                    MarkdownContent(proposal.diagnosis, compact = true)
                    if (proposal.mnemonic.isNotBlank()) {
                        Text(strings.leechMnemonicLabel, style = MaterialTheme.typography.labelLarge)
                        MarkdownContent(proposal.mnemonic, compact = true)
                    }
                    drafts.forEachIndexed { index, draft ->
                        SaltTonalSection(shape = SaltContours.Card, contentPadding = 10.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${strings.cardPrefix}${index + 1}",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                                )
                                IconButton(
                                    onClick = { drafts.removeAt(index) },
                                    enabled = drafts.size > 1 && !state.isApplyingLeechSplit,
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, strings.removeDraftCardDesc)
                                }
                            }
                            OutlinedTextField(
                                shape = SaltContours.Chip,
                                value = draft.front,
                                onValueChange = { drafts[index] = draft.copy(front = it) },
                                label = { Text(strings.cardFrontLabel) },
                                enabled = !state.isApplyingLeechSplit,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                shape = SaltContours.Chip,
                                value = draft.back,
                                onValueChange = { drafts[index] = draft.copy(back = it) },
                                label = { Text(strings.cardBackLabel) },
                                enabled = !state.isApplyingLeechSplit,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (proposal != null) {
                FilledTonalButton(
                    shape = SaltContours.Pill,
                    onClick = { state.applyLeechSplit(card, drafts.toList(), proposal.diagnosis) },
                    enabled = !state.isApplyingLeechSplit && drafts.isNotEmpty() &&
                        drafts.all { it.front.isNotBlank() && it.back.isNotBlank() },
                ) {
                    Text(strings.leechApplySplit)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = state::dismissLeechDialog, enabled = !state.isApplyingLeechSplit, shape = SaltContours.Pill) {
                Text(strings.cancel)
            }
        },
    )
}

@Composable
private fun ReviewRatingButton(
    label: String,
    bg: Color,
    fg: Color,
    borderColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    keycap: String? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = SaltContours.Control,
        color = if (enabled) bg else bg.copy(alpha = 0.55f),
        contentColor = fg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.height(54.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
            }
            Text(
                text = label,
                style = SaltTheme.textStyles.uiTitle.copy(fontWeight = FontWeight.SemiBold),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!keycap.isNullOrBlank()) {
                Surface(
                    shape = SaltContours.Micro,
                    color = fg.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, fg.copy(alpha = 0.28f)),
                ) {
                    Text(
                        text = keycap,
                        style = SaltTheme.textStyles.meta.saltTabularNums(),
                        color = fg,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlicePreviewDialog(
    vaultPath: String,
    card: ReviewCardViewDto,
    sparks: List<RelatedNoteSparkDto>,
    onOpenRelated: (String) -> Unit,
    onDismiss: () -> Unit,
    onEnterFullPage: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val sliceBitmap = rememberVaultImageBitmap(
        vaultPath = vaultPath,
        primaryRelPath = card.sliceAssetPath,
    )
    var zoom by remember(card.cardId) { mutableStateOf(1f) }
    var panX by remember(card.cardId) { mutableStateOf(0f) }
    var panY by remember(card.cardId) { mutableStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            shape = SaltContours.Dialog,
            tonalElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(strings.slicePreviewTitle, style = MaterialTheme.typography.titleMedium)
                        if (card.sourcePageTitle.isNotBlank()) {
                            Text(
                                text = card.sourcePageTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, strings.close)
                    }
                }

                if (sliceBitmap != null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(SaltContours.Card)
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                            .clipToBounds()
                            .pointerInput(card.cardId) {
                                detectTransformGestures { _, pan, z, _ ->
                                    zoom = (zoom * z).coerceIn(1f, 4.5f)
                                    if (zoom <= 1.02f) {
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        panX += pan.x
                                        panY += pan.y
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = sliceBitmap,
                            contentDescription = strings.slicePreviewTitle,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = zoom
                                    scaleY = zoom
                                    translationX = panX
                                    translationY = panY
                                },
                        )
                    }
                }

                card.contextExcerpt?.takeIf { it.isNotBlank() }?.let { excerpt ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = SaltContours.Card,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MarkdownContent(
                                markdown = excerpt,
                                compact = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                if (sparks.isNotEmpty()) {
                    Column {
                        Text(strings.relatedSparksTitle, style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            sparks.take(2).forEach { spark -> RelatedSparkChip(spark, onOpenRelated) }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        shape = SaltContours.Pill,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(strings.close)
                    }
                    Button(
                        shape = SaltContours.Pill,
                        onClick = onEnterFullPage,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.enterFullPage)
                    }
                }
            }
        }
    }
}

@Composable
private fun AllCardsManagerView(
    state: SaltAppState,
    onEditCard: (FsrsCardStateDto) -> Unit,
    onDeleteCard: (FsrsCardStateDto) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    var cardQuery by remember { mutableStateOf("") }

    val filteredCards = remember(state.allCards.toList(), cardQuery) {
        val q = cardQuery.trim().lowercase()
        if (q.isEmpty()) {
            state.allCards.toList()
        } else {
            state.allCards.filter {
                it.front.lowercase().contains(q) || it.back.lowercase().contains(q)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatMetricCard(
                label = strings.dueTodayLabel,
                value = state.dueCards.size.toString(),
                modifier = Modifier.weight(1f),
            )
            StatMetricCard(
                label = strings.totalCardsLabel,
                value = state.allCards.size.toString(),
                modifier = Modifier.weight(1f),
            )
            val avgStab = if (state.allCards.isEmpty()) {
                0.0
            } else {
                state.allCards.map { it.stability }.average()
            }
            StatMetricCard(
                label = strings.avgIntervalLabel,
                value = "${((avgStab * 10).toInt() / 10.0)} ${strings.daysUnit}",
                modifier = Modifier.weight(1f),
            )
        }

        // Compact Search Bar
        Surface(
            shape = SaltContours.Chip,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, extColors.hairlineDivider),
            modifier = Modifier.fillMaxWidth().height(42.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (cardQuery.isEmpty()) {
                        Text(
                            text = strings.searchCardsPlaceholder,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = cardQuery,
                        onValueChange = { cardQuery = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (cardQuery.isNotEmpty()) {
                    IconButton(onClick = { cardQuery = "" }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, strings.clearSearch, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }

        if (filteredCards.isEmpty()) {
            SaltEmptyState(
                icon = Icons.Rounded.Style,
                message = strings.recentCardsEmpty,
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filteredCards, key = { it.cardId }) { card ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SaltContours.Card,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, extColors.hairlineDivider),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Style, null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                MarkdownContent(markdown = card.front, compact = true)
                                Text(
                                    text = "${strings.nextReviewPrefix}${formatUtcTimestamp(card.dueAtUtc)} · ${strings.reviewsCountPrefix}${card.reps}${strings.reviewsCountSuffix}",
                                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onEditCard(card) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.Edit, strings.editCard, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onDeleteCard(card) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    strings.deleteCard,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            val hasMaterialSource by produceState(false, state.client, card.pageId, card.cardId) {
                                value = state.findCardMaterialSource(card) != null
                            }
                            TextButton(
                                onClick = {
                                    if (hasMaterialSource) state.openCardMaterialSource(card)
                                    else state.jumpToCardAnchor(card)
                                },
                                shape = SaltContours.Pill,
                            ) {
                                Text(if (hasMaterialSource) strings.v07BetaStrings.viewSource else strings.sourceNoteShort)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ReviewCardViewDto.toFsrsCardStateDto(): FsrsCardStateDto = FsrsCardStateDto(
    cardId = cardId,
    pageId = pageId,
    anchorHaloId = anchorHaloId,
    front = front,
    back = back,
    stability = stability,
    difficulty = difficulty,
    reps = reps,
    lapses = lapses,
    state = state,
    lastReviewUtc = lastReviewUtc,
    dueAtUtc = dueAtUtc,
)

@Composable
private fun FlashcardEditorDialog(
    title: String,
    initialFront: String,
    initialBack: String,
    onDismiss: () -> Unit,
    onSave: (front: String, back: String) -> Unit,
) {
    val strings = LocalSaltStrings.current
    var front by remember(initialFront) { mutableStateOf(initialFront) }
    var back by remember(initialBack) { mutableStateOf(initialBack) }

    AlertDialog(
        shape = SaltContours.Dialog,
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    shape = SaltContours.Chip,
                    value = front,
                    onValueChange = { front = it },
                    label = { Text(strings.cardFrontLabel) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    shape = SaltContours.Chip,
                    value = back,
                    onValueChange = { back = it },
                    label = { Text(strings.cardBackLabel) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                shape = SaltContours.Pill,
                onClick = { onSave(front, back) },
                enabled = front.isNotBlank() && back.isNotBlank(),
            ) { Text(strings.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.cancel) }
        },
    )
}

@Composable
private fun StatMetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = SaltContours.Card,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.headlineSmall.saltTabularNums(), color = MaterialTheme.colorScheme.primary)
        }
    }
}
