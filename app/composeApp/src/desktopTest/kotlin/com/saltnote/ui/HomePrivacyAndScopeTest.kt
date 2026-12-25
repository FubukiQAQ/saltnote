package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.DayPlanPreviewDto
import com.saltnote.bridge.ExamAttemptDto
import com.saltnote.bridge.ExamModeDto
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.PageMaterialDto
import com.saltnote.bridge.PageMetaDto
import com.saltnote.bridge.PageRangeDto
import com.saltnote.bridge.PageSummaryDto
import com.saltnote.bridge.PlannedTaskDto
import com.saltnote.bridge.PlannedTaskKindDto
import com.saltnote.bridge.PlannedTaskStatusDto
import com.saltnote.bridge.ReviewCardViewDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.StudyGoalDto
import com.saltnote.bridge.StudyGoalScopeDto
import com.saltnote.bridge.StudyGoalStatusDto
import com.saltnote.ui.components.AddScopeToGoalDialog
import com.saltnote.ui.components.StudyGoalEditorDialog
import com.saltnote.ui.components.TodayStudyPlanCard
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.currentDayWindow
import com.saltnote.ui.screens.WelcomeHomeScreen
import com.saltnote.ui.state.GoalPrivacyStatus
import com.saltnote.ui.state.HomeNextAction
import com.saltnote.ui.state.HomePlanState
import com.saltnote.ui.state.PendingAddScopeRequest
import com.saltnote.ui.state.deriveHomeUiState
import com.saltnote.ui.state.mergeStudyGoalScopes
import com.saltnote.ui.state.resolveGoalSafeSummaries
import com.saltnote.ui.theme.SaltNoteTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalTestApi::class)
class HomePrivacyAndScopeTest {

    @Test
    fun resolveGoalSafeSummariesFailsClosedAndDetectsPrivacyIndependentOfBudgetShares() {
        val publicPage = PageSummaryDto(
            meta = PageMetaDto(pageId = "p-pub", title = "Thermodynamics", isPrivate = false, tags = listOf("physics")),
            snippet = "",
        )
        val privatePage = PageSummaryDto(
            meta = PageMetaDto(pageId = "p-priv", title = "Personal Diary", isPrivate = true, tags = listOf("journal")),
            snippet = "",
        )
        val privateMaterial = MaterialItemViewDto(
            material = PageMaterialDto(
                materialId = "m-priv",
                pageId = "p-priv",
                kind = "pdf",
                title = "Private PDF",
                fileName = "private.pdf",
                fileExt = "pdf",
                mimeType = "application/pdf",
                assetHash = "hash-priv",
                createdAtUtc = 1L,
                updatedAtUtc = 1L,
            ),
            pageTitle = "Personal Diary",
            pageIsPrivate = true,
        )
        val publicMaterial = MaterialItemViewDto(
            material = PageMaterialDto(
                materialId = "m-pub",
                pageId = "p-pub",
                kind = "pdf",
                title = "Public PDF",
                fileName = "public.pdf",
                fileExt = "pdf",
                mimeType = "application/pdf",
                assetHash = "hash-pub",
                createdAtUtc = 1L,
                updatedAtUtc = 1L,
            ),
            pageTitle = "Thermodynamics",
            pageIsPrivate = false,
        )
        val cardOnPrivatePage = ReviewCardViewDto(
            cardId = "c-1",
            pageId = "p-priv",
            front = "Q",
            back = "A",
            materialId = "m-pub",
        )

        val gPublic = StudyGoalDto(
            goalId = "g-pub",
            title = "Public Physics",
            startDate = "2026-01-01",
            scopes = listOf(StudyGoalScopeDto.Page("p-pub")),
        )
        val gPrivatePage = StudyGoalDto(
            goalId = "g-priv-page",
            title = "Secret Page Goal",
            startDate = "2026-01-01",
            activeWeekdays = listOf(7), // Inactive day, absent from budget shares
            scopes = listOf(StudyGoalScopeDto.Page("p-priv")),
        )
        val gPrivateTag = StudyGoalDto(
            goalId = "g-priv-tag",
            title = "Secret Tag Goal",
            startDate = "2026-01-01",
            scopes = listOf(StudyGoalScopeDto.Tag("journal")),
        )
        val gPrivateMat = StudyGoalDto(
            goalId = "g-priv-mat",
            title = "Secret Material Goal",
            startDate = "2026-01-01",
            scopes = listOf(StudyGoalScopeDto.Material("m-priv", "hash-priv")),
        )
        val gPrivateCardMat = StudyGoalDto(
            goalId = "g-priv-card-mat",
            title = "Secret Card Source Goal",
            startDate = "2026-01-01",
            scopes = listOf(StudyGoalScopeDto.Material("m-pub", "hash-pub")),
        )

        val allGoals = listOf(gPublic, gPrivatePage, gPrivateTag, gPrivateMat, gPrivateCardMat)
        val hidden = "Hidden study goal"

        // Empty budgetShares simulates filtered-out or inactive-weekday goals
        val summaries = resolveGoalSafeSummaries(
            goals = allGoals,
            pages = listOf(publicPage, privatePage),
            materials = listOf(publicMaterial, privateMaterial),
            cards = listOf(cardOnPrivatePage),
            budgetShares = emptyList(),
        )
        assertEquals(GoalPrivacyStatus.Public, summaries.getValue("g-pub").privacy)
        assertEquals("Public Physics", summaries.getValue("g-pub").displayTitle(hidden))

        listOf("g-priv-page", "g-priv-tag", "g-priv-mat", "g-priv-card-mat").forEach { gid ->
            val summary = summaries.getValue(gid)
            assertEquals(GoalPrivacyStatus.Private, summary.privacy, "Expected $gid to be Private")
            assertNull(summary.publicTitle, "Private goal $gid must not store raw publicTitle")
            assertEquals(hidden, summary.displayTitle(hidden))
        }

        // Fail closed when local metadata is unavailable (loading/error)
        val unknownSummaries = resolveGoalSafeSummaries(
            goals = allGoals,
            pages = null,
            materials = null,
            cards = null,
            budgetShares = emptyList(),
        )
        allGoals.forEach { goal ->
            val summary = unknownSummaries.getValue(goal.goalId)
            assertEquals(GoalPrivacyStatus.Unknown, summary.privacy)
            assertNull(summary.publicTitle)
            assertEquals(hidden, summary.displayTitle(hidden))
        }
    }

    @Test
    fun mergeStudyGoalScopesPreservesTagsSourceHashAndMaterialRanges() {
        val original = listOf(
            StudyGoalScopeDto.Page("p1"),
            StudyGoalScopeDto.Tag("thermodynamics"),
            StudyGoalScopeDto.Material(
                materialId = "m1",
                sourceHash = "sha256-original-hash",
                ranges = listOf(PageRangeDto(startPage = 2, endPage = 6), PageRangeDto(startPage = 10, endPage = 12)),
            ),
        )
        // Unchanged selection must produce item-for-item equal list
        val unchanged = mergeStudyGoalScopes(
            originalScopes = original,
            selectedPageIds = setOf("p1"),
            selectedMaterialIds = setOf("m1"),
            availableMaterialsById = emptyMap(),
        )
        assertEquals(original, unchanged)

        // Adding a new page preserves Tag and Material sourceHash + ranges
        val withExtraPage = mergeStudyGoalScopes(
            originalScopes = original,
            selectedPageIds = setOf("p1", "p2"),
            selectedMaterialIds = setOf("m1"),
            availableMaterialsById = emptyMap(),
        )
        assertEquals(original + StudyGoalScopeDto.Page("p2"), withExtraPage)
    }

    @Test
    fun filteringToPublicGoalAndRefreshFailureNeverExposePrivateGoalTitle() = withWorkflowVault { vault ->
        val strings = stringsFor(AppLanguage.En)
        val p = strings.v10RcStrings.plan
        val secretTitle = "TopSecretPrivateGoalNameXYZ"
        val publicTitle = "Public Calculus Plan"
        val failNextRefresh = AtomicBoolean(false)

        val initial = vault.open()
        val pubPage = initial.createPage("Calculus Ch1", "study", false, listOf("math"), "# Limits")
        val privPage = initial.createPage("Secret Note", "study", true, listOf("secret"), "# Private")
        val today = currentDayWindow().localDate
        val inactiveWeekday = ((currentDayWindow().weekday % 7) + 1)

        initial.saveStudyGoal(
            StudyGoalDto(
                title = publicTitle,
                status = StudyGoalStatusDto.Active,
                startDate = today,
                dailyMinutes = 30,
                scopes = listOf(StudyGoalScopeDto.Page(pubPage.pageId)),
            ),
            expectedRevision = null,
        )
        initial.saveStudyGoal(
            StudyGoalDto(
                title = secretTitle,
                status = StudyGoalStatusDto.Active,
                startDate = today,
                dailyMinutes = 30,
                activeWeekdays = listOf(inactiveWeekday),
                scopes = listOf(StudyGoalScopeDto.Page(privPage.pageId)),
            ),
            expectedRevision = null,
        )

        val wrapped = object : SaltNoteClient by initial {
            override fun previewDayPlan(
                goalIds: List<String>,
                dayWindow: com.saltnote.bridge.DayWindowDto,
                budgetSeconds: Int?,
            ) = if (failNextRefresh.get()) {
                error("Injected refresh failure")
            } else {
                initial.previewDayPlan(goalIds, dayWindow, budgetSeconds)
            }
        }

        vault.withState(wrapped) {
            val state = this
            awaitState { studyPlanState.goals.size == 2 && studyPlanState.dayPreview != null && !studyPlanState.isLoading }

            runDesktopComposeUiTest(width = 900, height = 820) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme { TodayStudyPlanCard(state = state) }
                    }
                }
                // All goals view: public shown, secret masked
                onNodeWithText(publicTitle).assertIsDisplayed()
                assertEquals(0, onAllNodesWithText(secretTitle, substring = true).fetchSemanticsNodes().size)
                assertTrue(onAllNodesWithText(p.hiddenStudyGoalLabel).fetchSemanticsNodes().isNotEmpty())

                // Transition: All -> Public filter
                onNodeWithText(publicTitle).performClick()
                waitUntil(timeoutMillis = 8_000) { !state.studyPlanState.isLoading && state.studyPlanState.selectedGoalIds.size == 1 }
                assertEquals(0, onAllNodesWithText(secretTitle, substring = true).fetchSemanticsNodes().size)

                // Transition: Public -> All
                onNodeWithText(p.allGoalsChip).performClick()
                waitUntil(timeoutMillis = 8_000) { !state.studyPlanState.isLoading && state.studyPlanState.selectedGoalIds.isEmpty() }
                assertEquals(0, onAllNodesWithText(secretTitle, substring = true).fetchSemanticsNodes().size)

                // Transition: Refresh failure must still never expose secret title (and masks uncertain titles)
                failNextRefresh.set(true)
                runOnIdle { state.studyPlanState.refresh() }
                waitUntil(timeoutMillis = 8_000) { !state.studyPlanState.isLoading && state.studyPlanState.errorMessage != null }
                assertEquals(0, onAllNodesWithText(secretTitle, substring = true).fetchSemanticsNodes().size)
                assertEquals(0, onAllNodesWithText(publicTitle, substring = true).fetchSemanticsNodes().size)
            }
        }
    }

    @Test
    fun goalEditorRoundTripPreservesNonEditableTagAndMaterialRangeScopes() = withWorkflowVault { vault ->
        val strings = stringsFor(AppLanguage.En)
        val p = strings.v10RcStrings.plan
        val initial = vault.open()
        val page = initial.createPage("Linear Algebra", "study", false, listOf("math"), "# Matrices")
        val today = currentDayWindow().localDate
        val originalScopes = listOf(
            StudyGoalScopeDto.Page(page.pageId),
            StudyGoalScopeDto.Tag("math"),
            StudyGoalScopeDto.Material(
                materialId = "mat-preserved-1",
                sourceHash = "sha256-keep-me",
                ranges = listOf(PageRangeDto(startPage = 3, endPage = 8)),
            ),
        )
        val savedGoal = initial.saveStudyGoal(
            StudyGoalDto(
                title = "Midterm Prep",
                status = StudyGoalStatusDto.Active,
                startDate = today,
                dailyMinutes = 45,
                scopes = originalScopes,
            ),
            expectedRevision = null,
        )

        vault.withState(initial) {
            val state = this
            awaitState { studyPlanState.goals.any { it.goalId == savedGoal.goalId } }
            val loadedGoal = onAppThread { studyPlanState.goals.single { it.goalId == savedGoal.goalId } }

            runDesktopComposeUiTest(width = 800, height = 800) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme {
                            StudyGoalEditorDialog(state = state, existing = loadedGoal, onDismiss = {})
                        }
                    }
                }
                // Verify preserved tag scope summary is displayed
                onNodeWithText("#math").assertIsDisplayed()
                // Edit only dailyMinutes and save
                onNode(hasSetTextAction() and hasText(p.goalDailyMinutesLabel)).performTextReplacement("60")
                onNodeWithText(strings.save).performClick()
                waitUntil(timeoutMillis = 8_000) {
                    state.studyPlanState.goals.firstOrNull { it.goalId == savedGoal.goalId }?.dailyMinutes == 60
                }
            }

            val reloaded = initial.listStudyGoals().single { it.goalId == savedGoal.goalId }
            assertEquals(60, reloaded.dailyMinutes)
            assertEquals(originalScopes, reloaded.scopes)
        }
    }

    @Test
    fun addScopeToGoalDisambiguatesZeroAndMultipleGoalsWithSafeTitles() = withWorkflowVault { vault ->
        val strings = stringsFor(AppLanguage.En)
        val p = strings.v10RcStrings.plan
        val initial = vault.open()
        val pubPage = initial.createPage("Physics", "study", false, listOf("physics"), "# Work")
        val privPage = initial.createPage("Private", "study", true, listOf("priv"), "# Secret")
        val targetPage = initial.createPage("New Chapter", "study", false, listOf("physics"), "# Entropy")

        vault.withState(initial) {
            val state = this
            awaitState { pages.size == 3 }

            // 0 active goals -> opens prefilled editor
            onAppThread {
                requestAddScopeToGoal(
                    scopeItem = StudyGoalScopeDto.Page(targetPage.pageId),
                    defaultGoalTitle = "Entropy Goal",
                    successToast = p.addedToPlanToast,
                )
            }
            assertTrue(onAppThread { showGoalEditorDialog })
            assertEquals("Entropy Goal", onAppThread { prefillGoalDraft?.first })
            assertEquals(listOf(StudyGoalScopeDto.Page(targetPage.pageId)), onAppThread { prefillGoalDraft?.second })
            onAppThread {
                showGoalEditorDialog = false
                prefillGoalDraft = null
            }

            // 2 active goals (1 public + 1 private) + 1 paused goal
            val today = currentDayWindow().localDate
            val pubGoal = initial.saveStudyGoal(
                StudyGoalDto(title = "Physics Exam", startDate = today, scopes = listOf(StudyGoalScopeDto.Page(pubPage.pageId))),
                null,
            )
            initial.saveStudyGoal(
                StudyGoalDto(title = "SecretGoalHidden99", startDate = today, scopes = listOf(StudyGoalScopeDto.Page(privPage.pageId))),
                null,
            )
            initial.saveStudyGoal(
                StudyGoalDto(
                    title = "Paused Archive",
                    status = StudyGoalStatusDto.Paused,
                    startDate = today,
                    scopes = listOf(StudyGoalScopeDto.Page(pubPage.pageId)),
                ),
                null,
            )
            onAppThread { studyPlanState.refresh() }
            awaitState { studyPlanState.goals.size == 3 && !studyPlanState.isLoading }

            val req = PendingAddScopeRequest(
                scopeItem = StudyGoalScopeDto.Page(targetPage.pageId),
                defaultGoalTitle = "Entropy Goal",
                successToast = p.addedToPlanToast,
            )
            runDesktopComposeUiTest(width = 800, height = 800) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme { AddScopeToGoalDialog(state = state, request = req, onDismiss = {}) }
                    }
                }
                onNodeWithText("Physics Exam").assertIsDisplayed()
                assertEquals(0, onAllNodesWithText("SecretGoalHidden99", substring = true).fetchSemanticsNodes().size)
                assertTrue(onAllNodesWithText(p.hiddenStudyGoalLabel).fetchSemanticsNodes().isNotEmpty())
                // Paused/Completed/Archived section entry is present
                onNodeWithText("${p.otherGoalsSectionLabel} (1)").assertIsDisplayed()
                // Select public goal and confirm
                onNodeWithText("Physics Exam").performClick()
                onNodeWithText(p.addToSelectedGoalAction).performClick()
                waitUntil(timeoutMillis = 8_000) {
                    initial.listStudyGoals().first { it.goalId == pubGoal.goalId }.scopes
                        .contains(StudyGoalScopeDto.Page(targetPage.pageId))
                }
            }
            val updated = initial.listStudyGoals().first { it.goalId == pubGoal.goalId }
            assertNotNull(updated.scopes.firstOrNull { it == StudyGoalScopeDto.Page(targetPage.pageId) })
        }
    }

    @Test
    fun homeUiStateEnforcesNextActionPriorityZeroBudgetOverBudgetAndErrorSeparation() {
        val strings = stringsFor(AppLanguage.ZhCn)
        val p = strings.v10RcStrings.plan
        val activeGoal = StudyGoalDto(goalId = "g-1", title = "Public Goal", startDate = "2026-01-01")
        val privateTask = PlannedTaskDto(
            taskKey = "t-priv",
            kind = PlannedTaskKindDto.Reading,
            status = PlannedTaskStatusDto.Pending,
            goalIds = listOf("g-priv"),
            estimatedSeconds = 600,
            title = "SecretMedicalNotes",
            reason = "",
            isPrivate = false,
        )
        val zeroBudgetPreview = DayPlanPreviewDto(
            localDate = "2026-01-01",
            totalBudgetSeconds = 0,
            completedSeconds = 0,
            tasks = listOf(privateTask),
        )

        // 1. Private goal task is masked even when task.isPrivate == false, and zero budget handled safely
        val maskedState = deriveHomeUiState(
            unfinishedExamAttempts = emptyList(),
            dayPreview = zeroBudgetPreview,
            activeGoals = listOf(activeGoal),
            conflictingGoals = emptyList(),
            isLoadingPlan = false,
            planError = null,
            planLastUpdatedUtc = 100L,
            goalSafeTitle = { id, fallback -> if (id == "g-priv") fallback else "Public Goal" },
            isGoalPrivateOrUnknown = { it == "g-priv" },
            dueCards = emptyList(),
            microSessionBudgetSecs = 300,
            recentNotes = emptyList(),
            inboxItems = emptyList(),
            strings = strings,
        )
        val nextTask = maskedState.nextAction as HomeNextAction.PlannedTask
        assertEquals(p.privateGoalFoldedLabel, nextTask.safeTitle)
        assertTrue(nextTask.isPrivate)
        val zeroPlan = (maskedState.planState as HomePlanState.Active).summary
        assertEquals(false, zeroPlan.hasScheduledBudget)
        assertEquals(0f, zeroPlan.clampedProgress)

        // 2. Over-budget clamps progress bar to 1.0f while preserving actual completed minutes, and Error retains cached summary
        val overPreview = DayPlanPreviewDto(
            localDate = "2026-01-01",
            totalBudgetSeconds = 1800,
            completedSeconds = 2700,
            tasks = emptyList(),
        )
        val errState = deriveHomeUiState(
            unfinishedExamAttempts = emptyList(),
            dayPreview = overPreview,
            activeGoals = listOf(activeGoal),
            conflictingGoals = emptyList(),
            isLoadingPlan = false,
            planError = "SQLite busy",
            planLastUpdatedUtc = 200L,
            goalSafeTitle = { _, _ -> "Public Goal" },
            isGoalPrivateOrUnknown = { false },
            dueCards = emptyList(),
            microSessionBudgetSecs = 300,
            recentNotes = emptyList(),
            inboxItems = emptyList(),
            strings = strings,
        )
        val errPlan = errState.planState as HomePlanState.Error
        val cached = requireNotNull(errPlan.cachedSummary)
        assertEquals(1f, cached.clampedProgress)
        assertEquals(45, cached.doneMinutes)
        assertEquals(30, cached.totalBudgetMinutes)

        // 3. Unfinished exam takes highest priority over planned task
        val examAttempt = ExamAttemptDto(
            attemptId = "att-1",
            paperId = "p-1",
            paperVersion = 1,
            destinationPageId = "page-1",
            mode = ExamModeDto.QuickQuiz,
            phase = com.saltnote.bridge.ExamPhaseDto.Answering,
            startedAtUtc = 100L,
            revision = 1L,
        )
        val examState = deriveHomeUiState(
            unfinishedExamAttempts = listOf(examAttempt),
            dayPreview = zeroBudgetPreview,
            activeGoals = listOf(activeGoal),
            conflictingGoals = emptyList(),
            isLoadingPlan = false,
            planError = null,
            planLastUpdatedUtc = 100L,
            goalSafeTitle = { _, _ -> "Public Goal" },
            isGoalPrivateOrUnknown = { false },
            dueCards = emptyList(),
            microSessionBudgetSecs = 300,
            recentNotes = emptyList(),
            inboxItems = emptyList(),
            strings = strings,
        )
        assertTrue(examState.nextAction is HomeNextAction.ResumeExam)
    }

    @Test
    fun compactTodayHomeDisplaysPrimaryActionWithinFirstScreenAt360x800() = withWorkflowVault { vault ->
        vault.withState {
            val state = this
            val strings = stringsFor(AppLanguage.ZhCn)
            awaitState { activePage != null }
            runDesktopComposeUiTest(width = 360, height = 800) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme(compactTypography = true) {
                            WelcomeHomeScreen(state = state, isWideScreen = false)
                        }
                    }
                }
                onNodeWithText(strings.v4Strings.navToday).assertIsDisplayed()
                onNodeWithText(strings.v4Strings.nextStepEyebrow).assertIsDisplayed()
                val cta = onNodeWithText(strings.v4Strings.continueNoteAction)
                cta.assertIsDisplayed()
                val bounds = cta.getUnclippedBoundsInRoot()
                assertTrue(bounds.right > bounds.left, "CTA width must be non-zero")
                assertTrue(bounds.bottom > bounds.top, "CTA height must be non-zero")
                assertTrue(bounds.bottom <= 760.dp, "Primary CTA must fit inside 360x800 first screen, bottom=${bounds.bottom}")
                onNodeWithText(strings.v10RcStrings.plan.todayPlanTitle).assertIsDisplayed()
            }
        }
    }
}
