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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.InboxItemViewDto
import com.saltnote.bridge.InboxKindDto
import com.saltnote.bridge.PageSummaryDto
import com.saltnote.bridge.PlanEventKindDto
import com.saltnote.bridge.PlannedTaskDto
import com.saltnote.bridge.PlannedTaskKindDto
import com.saltnote.ui.components.AutoSyncStatusPill
import com.saltnote.ui.components.DemoOnboardingCard
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.SaltAction
import com.saltnote.ui.components.SaltActionVariant
import com.saltnote.ui.components.SaltCalloutTone
import com.saltnote.ui.components.SaltFeedbackBanner
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltLinearProgress
import com.saltnote.ui.components.SaltNoteRow
import com.saltnote.ui.components.SaltSection
import com.saltnote.ui.components.rememberVaultImageBitmap
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.currentDayWindow
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.state.HomeNextAction
import com.saltnote.ui.state.HomePlanState
import com.saltnote.ui.state.HomePlanSummary
import com.saltnote.ui.state.HomeUiState
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.deriveHomeUiState
import com.saltnote.ui.state.resolveHomeLayout
import com.saltnote.ui.theme.SaltContours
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
    val v4 = strings.v4Strings
    val p = strings.v10RcStrings.plan
    val colors = SaltTheme.colors
    var showNewPageDialog by remember { mutableStateOf(false) }

    val todayWindow = remember { currentDayWindow() }
    val recentPages = remember(state.pages.toList(), state.uiPrefs.recentPages, isWideScreen) {
        state.recentPagesForHome(if (isWideScreen) 6 else 3)
    }
    val planState = state.studyPlanState
    val homeState = deriveHomeUiState(
        unfinishedExamAttempts = state.unfinishedExamAttempts,
        dayPreview = planState.dayPreview,
        activeGoals = planState.activeGoals,
        conflictingGoals = planState.conflictingGoals,
        isLoadingPlan = planState.isLoading,
        planError = planState.errorMessage,
        planLastUpdatedUtc = planState.lastUpdatedUtc,
        goalSafeTitle = planState::safeGoalTitle,
        isGoalPrivateOrUnknown = planState::isGoalPrivateOrUnknown,
        dueCards = state.dueCards.toList(),
        microSessionBudgetSecs = state.microSessionBudgetSecs,
        recentNotes = recentPages,
        inboxItems = state.inboxItems.toList(),
        strings = strings,
    )

    val startMicroReview = {
        state.navigateToTab(NavTab.Review, isCompact = !isWideScreen)
        state.startMicroReviewSession(budgetSeconds = state.microSessionBudgetSecs)
    }

    val openGoalCreator = {
        state.editingGoalDraft = null
        state.prefillGoalDraft = null
        state.showGoalEditorDialog = true
    }

    val executeNextAction: () -> Unit = {
        when (val next = homeState.nextAction) {
            is HomeNextAction.ResumeExam -> state.openExamWorkspace(resumeAttemptId = next.attempt.attemptId)
            is HomeNextAction.PlannedTask -> state.executePlannedTask(next.task)
            is HomeNextAction.StartMicroReview -> startMicroReview()
            is HomeNextAction.ContinueNote -> state.openPage(pageId = next.page.meta.pageId, switchToNotesTab = true)
            HomeNextAction.CreateFirstNote -> showNewPageDialog = true
        }
    }

    if (isWideScreen) {
        BoxWithConstraints(
            modifier = modifier.fillMaxSize().background(colors.paper),
            contentAlignment = Alignment.TopCenter,
        ) {
            val contentWidthDp = (maxWidth.value - 64f).coerceAtLeast(320f)
            val layoutMetrics = resolveHomeLayout(contentWidthDp)

            Column(
                modifier = Modifier
                    .widthIn(max = 1140.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 32.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                // Header row: Today Serif title + subtle ink underline + Date + Quick actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = v4.navToday,
                            style = SaltTheme.textStyles.todayTitle,
                            color = colors.title,
                        )
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .height(3.dp)
                                .background(colors.primary, SaltContours.Micro)
                                .clearAndSetSemantics {},
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = todayWindow.localDate,
                            style = SaltTheme.textStyles.meta.saltTabularNums(),
                            color = colors.tertiary,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AutoSyncStatusPill(
                            status = state.autoSyncStatus,
                            onClick = { state.triggerManualAutoSync() },
                        )
                        SaltAction(
                            label = strings.captureText,
                            variant = SaltActionVariant.Secondary,
                            icon = Icons.Rounded.Edit,
                            onClick = { state.showQuickTextCaptureModal = true },
                        )
                        SaltAction(
                            label = strings.newNote,
                            variant = SaltActionVariant.Secondary,
                            icon = Icons.Rounded.Add,
                            onClick = { showNewPageDialog = true },
                        )
                    }
                }

                DemoOnboardingCard(state = state)

                if (layoutMetrics.showSidePlanRail) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(layoutMetrics.columnGapDp.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        // Main left column: Next Action + Recent Notes
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(28.dp),
                        ) {
                            HomeNextActionHero(
                                homeState = homeState,
                                compact = false,
                                onPrimaryClick = executeNextAction,
                                onConfirmReading = { task ->
                                    planState.recordTaskOutcome(task, PlanEventKindDto.ManualReadingConfirmed)
                                },
                            )
                            SaltHairlineDivider()
                            HomeRecentNotesSection(
                                notes = homeState.recentNotes,
                                compact = false,
                                onOpenNote = { pageId -> state.openPage(pageId, switchToNotesTab = true) },
                                onViewAll = { state.navigateToTab(NavTab.Notes, isCompact = false) },
                            )
                        }

                        // Right side column: Study Plan Rail + Salt Hub Preview + Review Shortcut
                        Column(
                            modifier = Modifier.width(layoutMetrics.sidePlanWidthDp.dp),
                            verticalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            HomePlanRailCard(
                                state = state,
                                homeState = homeState,
                                todayDate = todayWindow.localDate,
                                compact = false,
                                onOpenPlanDetail = { state.showPlanDetailSheet = true },
                                onCreateGoal = openGoalCreator,
                                onExecuteTask = { state.executePlannedTask(it) },
                                onRetryPlan = { planState.refresh() },
                            )

                            HomeInboxPreviewSection(
                                state = state,
                                homeState = homeState,
                                onViewAll = { state.navigateToTab(NavTab.Hub, isCompact = false) },
                            )

                            if (homeState.dueCount > 0) {
                                Surface(
                                    onClick = startMicroReview,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = SaltContours.Block,
                                    color = colors.subtle,
                                    border = BorderStroke(1.dp, colors.divider),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = strings.navReview,
                                                style = SaltTheme.textStyles.uiTitle,
                                                color = colors.title,
                                            )
                                            Text(
                                                text = "${homeState.dueCount} ${strings.todayPulseDue}",
                                                style = SaltTheme.textStyles.meta.saltTabularNums(),
                                                color = colors.secondary,
                                            )
                                        }
                                        Icon(
                                            Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = v4.startReviewAction,
                                            tint = colors.link,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Medium single-column layout (600..887dp content width)
                    Column(
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        HomeNextActionHero(
                            homeState = homeState,
                            compact = false,
                            onPrimaryClick = executeNextAction,
                            onConfirmReading = { task ->
                                planState.recordTaskOutcome(task, PlanEventKindDto.ManualReadingConfirmed)
                            },
                        )

                        HomePlanSummaryStrip(
                            homeState = homeState,
                            compact = false,
                            onOpenPlanDetail = { state.showPlanDetailSheet = true },
                            onCreateGoal = openGoalCreator,
                            onRetryPlan = { planState.refresh() },
                        )

                        HomeRecentNotesSection(
                            notes = homeState.recentNotes,
                            compact = false,
                            onOpenNote = { pageId -> state.openPage(pageId, switchToNotesTab = true) },
                            onViewAll = { state.navigateToTab(NavTab.Notes, isCompact = false) },
                        )

                        HomeInboxPreviewSection(
                            state = state,
                            homeState = homeState,
                            onViewAll = { state.navigateToTab(NavTab.Hub, isCompact = false) },
                        )
                    }
                }
            }
        }
    } else {
        // Mobile Compact: Clean single-column task-first Today screen
        // First screen at 360x800 cleanly shows: Today + Date, Next Action + Primary CTA, Plan summary strip
        LazyColumn(
            modifier = modifier.fillMaxSize().background(colors.paper),
            contentPadding = PaddingValues(
                start = 18.dp,
                end = 18.dp,
                top = 14.dp,
                bottom = 20.dp + LocalSaltCompactBottomBarInset.current,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(key = "compact-today-header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = v4.navToday,
                            style = SaltTheme.textStyles.todayTitle,
                            color = colors.title,
                        )
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(2.5.dp)
                                .background(colors.primary, SaltContours.Micro)
                                .clearAndSetSemantics {},
                        )
                    }
                    Text(
                        text = todayWindow.localDate,
                        style = SaltTheme.textStyles.meta.saltTabularNums(),
                        color = colors.tertiary,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }

            if (state.hasDemoVaultContent || (state.showDemoOnboardingBanner && planState.goals.isEmpty() && state.pages.size <= 2)) {
                item(key = "compact-demo-banner") {
                    DemoOnboardingCard(state = state)
                }
            }

            item(key = "compact-next-action") {
                HomeNextActionHero(
                    homeState = homeState,
                    compact = true,
                    onPrimaryClick = executeNextAction,
                    onConfirmReading = { task ->
                        planState.recordTaskOutcome(task, PlanEventKindDto.ManualReadingConfirmed)
                    },
                )
            }

            item(key = "compact-plan-summary") {
                HomePlanSummaryStrip(
                    homeState = homeState,
                    compact = true,
                    onOpenPlanDetail = { state.showPlanDetailSheet = true },
                    onCreateGoal = openGoalCreator,
                    onRetryPlan = { planState.refresh() },
                )
            }

            item(key = "compact-recent-notes") {
                HomeRecentNotesSection(
                    notes = homeState.recentNotes,
                    compact = true,
                    onOpenNote = { pageId -> state.openPage(pageId, switchToNotesTab = true) },
                    onViewAll = { state.navigateToTab(NavTab.Notes, isCompact = true) },
                )
            }

            item(key = "compact-hub-entry") {
                HomeInboxCompactEntry(
                    homeState = homeState,
                    onOpenHub = { state.navigateToTab(NavTab.Hub, isCompact = true) },
                )
            }
        }
    }

    if (showNewPageDialog) {
        NewPageDialog(
            isCompact = !isWideScreen,
            onDismiss = { showNewPageDialog = false },
            onCreate = { title, mode, isPrivate, tags ->
                showNewPageDialog = false
                state.createNewPage(title, mode, isPrivate, tags, switchToNotesTab = true)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeNextActionHero(
    homeState: HomeUiState,
    compact: Boolean,
    onPrimaryClick: () -> Unit,
    onConfirmReading: (PlannedTaskDto) -> Unit,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val p = strings.v10RcStrings.plan
    val e = strings.v10RcStrings.exam
    val colors = SaltTheme.colors

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
    ) {
        Text(
            text = v4.nextStepEyebrow,
            style = SaltTheme.textStyles.meta.copy(fontWeight = FontWeight.SemiBold),
            color = colors.link,
        )

        when (val next = homeState.nextAction) {
            is HomeNextAction.ResumeExam -> {
                Text(
                    text = next.title,
                    style = SaltTheme.textStyles.taskTitle,
                    color = colors.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = next.meta,
                    style = SaltTheme.textStyles.meta,
                    color = colors.secondary,
                )
                Spacer(Modifier.height(2.dp))
                SaltAction(
                    label = e.resumeAttemptAction,
                    icon = Icons.Rounded.Quiz,
                    variant = SaltActionVariant.Primary,
                    compact = compact,
                    modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
                    onClick = onPrimaryClick,
                )
            }
            is HomeNextAction.PlannedTask -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = next.safeTitle,
                        style = SaltTheme.textStyles.taskTitle,
                        color = colors.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (next.isPrivate) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = strings.privateLabel,
                            tint = colors.caution,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (next.meta.isNotBlank()) {
                    Text(
                        text = next.meta,
                        style = SaltTheme.textStyles.meta.saltTabularNums(),
                        color = colors.secondary,
                    )
                }
                Spacer(Modifier.height(2.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    SaltAction(
                        label = p.startTaskAction,
                        icon = Icons.Rounded.PlayArrow,
                        variant = SaltActionVariant.Primary,
                        compact = compact,
                        modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
                        onClick = onPrimaryClick,
                    )
                    if (next.task.kind == PlannedTaskKindDto.Reading) {
                        SaltAction(
                            label = p.completeReadingAction,
                            icon = Icons.Rounded.CheckCircleOutline,
                            variant = SaltActionVariant.Secondary,
                            compact = compact,
                            onClick = { onConfirmReading(next.task) },
                        )
                    }
                }
            }
            is HomeNextAction.StartMicroReview -> {
                Text(
                    text = strings.hubMicroReviewTitle,
                    style = SaltTheme.textStyles.taskTitle,
                    color = colors.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaParts = buildList {
                    add("${next.dueCount} ${strings.todayPulseDue}")
                    next.estimatedMinutes?.let {
                        add(v4.reviewApproxMinFormat.replace("%d", it.toString()))
                    }
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                    color = colors.secondary,
                )
                Spacer(Modifier.height(2.dp))
                SaltAction(
                    label = v4.startReviewAction,
                    icon = Icons.Rounded.Bolt,
                    variant = SaltActionVariant.Primary,
                    compact = compact,
                    modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
                    onClick = onPrimaryClick,
                )
            }
            is HomeNextAction.ContinueNote -> {
                Text(
                    text = next.displayTitle,
                    style = SaltTheme.textStyles.taskTitle,
                    color = colors.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${next.meta} · ${formatUtcTimestamp(next.page.meta.updatedAtUtc)}",
                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                    color = colors.secondary,
                )
                Spacer(Modifier.height(2.dp))
                SaltAction(
                    label = v4.continueNoteAction,
                    icon = Icons.AutoMirrored.Rounded.ArrowForward,
                    variant = SaltActionVariant.Primary,
                    compact = compact,
                    modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
                    onClick = onPrimaryClick,
                )
            }
            HomeNextAction.CreateFirstNote -> {
                Text(
                    text = strings.welcomeSubtitle,
                    style = SaltTheme.textStyles.taskTitle,
                    color = colors.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = v4.todayNoTaskSubtitle,
                    style = SaltTheme.textStyles.uiBody,
                    color = colors.secondary,
                )
                Spacer(Modifier.height(2.dp))
                SaltAction(
                    label = strings.newNote,
                    icon = Icons.Rounded.Add,
                    variant = SaltActionVariant.Primary,
                    compact = compact,
                    modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
                    onClick = onPrimaryClick,
                )
            }
        }
    }
}

@Composable
private fun HomePlanRailCard(
    state: SaltAppState,
    homeState: HomeUiState,
    todayDate: String,
    compact: Boolean,
    onOpenPlanDetail: () -> Unit,
    onCreateGoal: () -> Unit,
    onExecuteTask: (PlannedTaskDto) -> Unit,
    onRetryPlan: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val p = strings.v10RcStrings.plan
    val colors = SaltTheme.colors

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Block,
        color = colors.subtle,
        border = BorderStroke(1.dp, colors.divider),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = p.todayPlanTitle,
                    style = SaltTheme.textStyles.uiTitle,
                    color = colors.title,
                )
                SaltAction(
                    label = p.allPlanDetailAction,
                    variant = SaltActionVariant.Text,
                    onClick = onOpenPlanDetail,
                )
            }

            when (val ps = homeState.planState) {
                HomePlanState.Loading -> {
                    Text(
                        text = strings.v08BetaStrings.loading,
                        style = SaltTheme.textStyles.meta,
                        color = colors.tertiary,
                    )
                    SaltLinearProgress(progress = 0.25f, fillColor = colors.track)
                }
                is HomePlanState.Error -> {
                    SaltFeedbackBanner(
                        message = p.planLoadErrorRetry,
                        detail = ps.lastUpdatedUtc?.let { formatUtcTimestamp(it) } ?: ps.message,
                        tone = SaltCalloutTone.Error,
                        actionLabel = v4.retryAction,
                        onAction = onRetryPlan,
                    )
                    ps.cachedSummary?.let { cached ->
                        PlanProgressBlock(summary = cached)
                    }
                }
                HomePlanState.NoGoals -> {
                    Text(
                        text = p.noActiveGoalHint,
                        style = SaltTheme.textStyles.uiBody,
                        color = colors.secondary,
                    )
                    SaltAction(
                        label = v4.createFirstGoalAction,
                        icon = Icons.Rounded.Add,
                        variant = SaltActionVariant.Secondary,
                        compact = compact,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onCreateGoal,
                    )
                }
                is HomePlanState.Active -> {
                    val summary = ps.summary
                    PlanProgressBlock(summary = summary)
                    if (summary.hasConflict) {
                        SaltFeedbackBanner(
                            message = "${p.goalConflictTitle} · ${summary.conflictTitle ?: p.hiddenStudyGoalLabel}",
                            tone = SaltCalloutTone.Warning,
                            actionLabel = p.allPlanDetailAction,
                            onAction = onOpenPlanDetail,
                        )
                    }
                    if (summary.allDone) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircleOutline,
                                contentDescription = null,
                                tint = colors.success,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = v4.todayAllDoneTitle,
                                style = SaltTheme.textStyles.uiBody,
                                color = colors.success,
                            )
                        }
                    } else if (summary.pendingTasks.isNotEmpty()) {
                        SaltHairlineDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            summary.pendingTasks.take(3).forEach { task ->
                                val masked = task.isPrivate || task.goalIds.any { state.studyPlanState.isGoalPrivateOrUnknown(it) }
                                val safeTitle = if (masked) p.privateGoalFoldedLabel else task.title
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(SaltContours.Control)
                                        .clickable(role = Role.Button) { onExecuteTask(task) }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = safeTitle,
                                        style = SaltTheme.textStyles.uiBody,
                                        color = colors.body,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (task.estimatedSeconds > 0) {
                                        Text(
                                            text = "~${(task.estimatedSeconds / 60).coerceAtLeast(1)}m",
                                            style = SaltTheme.textStyles.meta.saltTabularNums(),
                                            color = colors.tertiary,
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

@Composable
private fun HomePlanSummaryStrip(
    homeState: HomeUiState,
    compact: Boolean,
    onOpenPlanDetail: () -> Unit,
    onCreateGoal: () -> Unit,
    onRetryPlan: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val p = strings.v10RcStrings.plan
    val colors = SaltTheme.colors

    Surface(
        onClick = onOpenPlanDetail,
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Block,
        color = colors.subtle,
        border = BorderStroke(1.dp, colors.divider),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = p.todayPlanTitle,
                    style = SaltTheme.textStyles.uiTitle,
                    color = colors.title,
                )
                when (val ps = homeState.planState) {
                    is HomePlanState.Active -> {
                        val s = ps.summary
                        val text = if (s.hasScheduledBudget) {
                            "${s.doneMinutes}m / ${s.totalBudgetMinutes}m"
                        } else {
                            p.unscheduledBudgetLabel
                        }
                        Text(
                            text = text,
                            style = SaltTheme.textStyles.meta.saltTabularNums(),
                            color = colors.secondary,
                        )
                    }
                    HomePlanState.Loading -> Text(
                        text = strings.v08BetaStrings.loading,
                        style = SaltTheme.textStyles.meta,
                        color = colors.tertiary,
                    )
                    is HomePlanState.Error -> Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = v4.retryAction,
                        tint = colors.error,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable(role = Role.Button, onClick = onRetryPlan),
                    )
                    HomePlanState.NoGoals -> Text(
                        text = v4.createFirstGoalAction,
                        style = SaltTheme.textStyles.meta.copy(fontWeight = FontWeight.Medium),
                        color = colors.link,
                        modifier = Modifier.clickable(role = Role.Button, onClick = onCreateGoal),
                    )
                }
            }

            when (val ps = homeState.planState) {
                is HomePlanState.Active -> {
                    SaltLinearProgress(
                        progress = ps.summary.clampedProgress,
                        fillColor = if (ps.summary.allDone) colors.success else colors.primary,
                    )
                    if (ps.summary.hasConflict) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.WarningAmber, null, tint = colors.caution, modifier = Modifier.size(15.dp))
                            Text(
                                text = "${p.goalConflictTitle} · ${ps.summary.conflictTitle ?: p.hiddenStudyGoalLabel}",
                                style = SaltTheme.textStyles.meta,
                                color = colors.caution,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                is HomePlanState.Error -> {
                    Text(
                        text = p.planLoadErrorRetry,
                        style = SaltTheme.textStyles.meta,
                        color = colors.error,
                    )
                }
                HomePlanState.NoGoals -> {
                    Text(
                        text = p.noActiveGoalHint,
                        style = SaltTheme.textStyles.meta,
                        color = colors.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HomePlanState.Loading -> {
                    SaltLinearProgress(progress = 0.2f, fillColor = colors.track)
                }
            }
        }
    }
}

@Composable
private fun PlanProgressBlock(summary: HomePlanSummary) {
    val p = LocalSaltStrings.current.v10RcStrings.plan
    val colors = SaltTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val budgetText = if (summary.hasScheduledBudget) {
                "${summary.doneMinutes}m / ${summary.totalBudgetMinutes}m"
            } else {
                p.unscheduledBudgetLabel
            }
            Text(
                text = budgetText,
                style = SaltTheme.textStyles.meta.saltTabularNums(),
                color = colors.secondary,
            )
            summary.daysRemainingMin?.let { days ->
                val badge = if (days <= 0L) p.targetDatePassed else p.daysRemainingFormat.replace("%d", days.toString())
                Text(
                    text = badge,
                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                    color = colors.link,
                )
            }
        }
        SaltLinearProgress(
            progress = summary.clampedProgress,
            fillColor = if (summary.allDone) colors.success else colors.primary,
        )
    }
}

@Composable
private fun HomeRecentNotesSection(
    notes: List<PageSummaryDto>,
    compact: Boolean,
    onOpenNote: (String) -> Unit,
    onViewAll: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    SaltSection(
        title = strings.recentNotesTitle,
        trailing = {
            SaltAction(
                label = strings.viewAllNotes,
                variant = SaltActionVariant.Text,
                onClick = onViewAll,
            )
        },
    ) {
        if (notes.isEmpty()) {
            Text(
                text = strings.recentNotesEmpty,
                style = SaltTheme.textStyles.uiBody,
                color = colors.tertiary,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        } else {
            Column {
                notes.forEach { page ->
                    val isJournal = page.meta.mode == "journal"
                    val title = page.meta.title.ifBlank {
                        if (isJournal) strings.journalCanvas else strings.studyNote
                    }
                    val typeLabel = if (isJournal) strings.filterJournal else strings.filterStudy
                    val subtitle = if (page.meta.isPrivate) {
                        strings.privateLabel
                    } else {
                        page.meta.tags.take(2).joinToString(" ") { "#$it" }
                            .ifBlank { page.snippet.replace('\n', ' ').trim() }
                    }
                    SaltNoteRow(
                        title = title,
                        typeLabel = typeLabel,
                        subtitle = subtitle.takeIf { it.isNotBlank() },
                        timestamp = formatUtcTimestamp(page.meta.updatedAtUtc),
                        isPrivate = page.meta.isPrivate,
                        compact = compact,
                        onClick = { onOpenNote(page.meta.pageId) },
                        previewContent = {
                            Icon(
                                imageVector = if (isJournal) Icons.Rounded.Brush else Icons.Rounded.Description,
                                contentDescription = null,
                                tint = colors.secondary,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeInboxPreviewSection(
    state: SaltAppState,
    homeState: HomeUiState,
    onViewAll: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    SaltSection(
        title = "${strings.navInbox}${if (homeState.unprocessedInboxCount > 0) " (${homeState.unprocessedInboxCount})" else ""}",
        trailing = {
            SaltAction(
                label = strings.viewAllInbox,
                variant = SaltActionVariant.Text,
                onClick = onViewAll,
            )
        },
    ) {
        if (homeState.inboxPreview.isEmpty()) {
            Text(
                text = strings.newInboxEmpty,
                style = SaltTheme.textStyles.meta,
                color = colors.tertiary,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                homeState.inboxPreview.forEach { item ->
                    HomeInboxPreviewRow(
                        item = item,
                        vaultPath = state.client.vaultPath,
                        onOpenPhoto = { rel -> state.lightboxImageRequest = rel to item.textNote },
                        onConsume = { state.consumeInboxIntoRecentOrActivePage(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeInboxPreviewRow(
    item: InboxItemViewDto,
    vaultPath: String,
    onOpenPhoto: (String) -> Unit,
    onConsume: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val relPath = item.thumbAssetPath ?: item.primaryAssetPath
    val previewBmp = rememberVaultImageBitmap(
        vaultPath = vaultPath,
        primaryRelPath = if (item.kind == InboxKindDto.PhotoNote && !item.isPrivate) relPath else null,
        fallbackRelPath = if (item.kind == InboxKindDto.PhotoNote && !item.isPrivate) item.primaryAssetPath else null,
    )
    val titleText = when {
        item.isPrivate -> strings.privateLabel
        item.kind == InboxKindDto.PhotoNote ->
            item.textNote?.takeIf { it.isNotBlank() } ?: item.transcriptText?.takeIf { it.isNotBlank() } ?: strings.capturePhoto
        item.kind == InboxKindDto.VoiceMemo -> {
            val secs = (item.audioDurationMs / 1000).coerceAtLeast(1)
            val snippet = item.summaryText?.takeIf { it.isNotBlank() }
                ?: item.transcriptText?.takeIf { it.isNotBlank() }
                ?: item.textNote.orEmpty()
            if (snippet.isNotBlank()) "${secs}s · $snippet" else "${strings.captureVoice} (${secs}s)"
        }
        else -> item.textNote?.takeIf { it.isNotBlank() } ?: item.summaryText?.takeIf { it.isNotBlank() } ?: strings.captureText
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Control,
        color = colors.card,
        border = BorderStroke(1.dp, colors.divider),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (previewBmp != null) {
                Image(
                    bitmap = previewBmp,
                    contentDescription = titleText,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(SaltContours.Micro)
                        .clickable {
                            val clickPath = item.primaryAssetPath ?: relPath
                            if (!clickPath.isNullOrBlank()) onOpenPhoto(clickPath)
                        },
                )
            } else {
                Icon(
                    imageVector = when {
                        item.isPrivate -> Icons.Rounded.Lock
                        item.kind == InboxKindDto.PhotoNote -> Icons.Rounded.Image
                        item.kind == InboxKindDto.VoiceMemo -> Icons.Rounded.Mic
                        else -> Icons.Rounded.Edit
                    },
                    contentDescription = null,
                    tint = colors.secondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = titleText,
                    style = SaltTheme.textStyles.uiBody,
                    color = colors.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatUtcTimestamp(item.createdAtUtc),
                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                    color = colors.tertiary,
                )
            }
            SaltAction(
                label = strings.insertIntoPage,
                variant = SaltActionVariant.Text,
                onClick = onConsume,
            )
        }
    }
}

@Composable
private fun HomeInboxCompactEntry(
    homeState: HomeUiState,
    onOpenHub: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val v4 = strings.v4Strings
    val colors = SaltTheme.colors
    Surface(
        onClick = onOpenHub,
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Block,
        color = colors.subtle,
        border = BorderStroke(1.dp, colors.divider),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Rounded.Inbox,
                contentDescription = null,
                tint = colors.secondary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.navInbox,
                    style = SaltTheme.textStyles.uiTitle,
                    color = colors.title,
                )
                Text(
                    text = if (homeState.unprocessedInboxCount > 0) {
                        "${homeState.unprocessedInboxCount} ${v4.inboxPendingSuffix}"
                    } else {
                        strings.newInboxEmpty
                    },
                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                    color = colors.secondary,
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = strings.viewAllInbox,
                tint = colors.link,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
