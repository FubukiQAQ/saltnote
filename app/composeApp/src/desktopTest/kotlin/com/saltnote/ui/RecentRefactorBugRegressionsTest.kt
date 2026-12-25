package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.DayPlanPreviewDto
import com.saltnote.bridge.ExamAttemptDto
import com.saltnote.bridge.ExamModeDto
import com.saltnote.bridge.ExamPhaseDto
import com.saltnote.bridge.StudyGoalDto
import com.saltnote.bridge.StudyGoalScopeDto
import com.saltnote.bridge.StudyGoalStatusDto
import com.saltnote.ui.components.DocumentEditorView
import com.saltnote.ui.components.MdBlock
import com.saltnote.ui.components.parseMarkdownBlocks
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.screens.FsrsReviewScreen
import com.saltnote.ui.state.DocumentLayoutMode
import com.saltnote.ui.state.GoalPrivacyStatus
import com.saltnote.ui.state.HomeNextAction
import com.saltnote.ui.state.LaunchRoute
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.deriveHomeUiState
import com.saltnote.ui.state.resolveGoalSafeSummaries
import com.saltnote.ui.theme.SaltNoteTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class RecentRefactorBugRegressionsTest {

    @Test
    fun resolveGoalSafeSummariesFailsClosedWhenMaterialBacklinksQueryFailed() {
        val goal = StudyGoalDto(
            goalId = "g-1",
            title = "Sensitive Physics Goal",
            status = StudyGoalStatusDto.Active,
            startDate = "2026-12-25",
            dailyMinutes = 30,
            scopes = listOf(StudyGoalScopeDto.Material(materialId = "mat-1", sourceHash = "")),
        )
        val summaries = resolveGoalSafeSummaries(
            goals = listOf(goal),
            pages = emptyList(),
            materials = emptyList(),
            failedMaterialIds = setOf("mat-1"),
        )
        val summary = requireNotNull(summaries["g-1"])
        assertEquals(GoalPrivacyStatus.Unknown, summary.privacy)
        assertNull(summary.publicTitle)
        assertTrue(summary.isPrivateOrUnknown)
    }

    @Test
    fun deriveHomeUiStateLocalizesExamModesInsteadOfRawEnumNames() {
        val zhStrings = stringsFor(AppLanguage.ZhCn)
        val modes = listOf(
            ExamModeDto.QuickQuiz to zhStrings.v10RcStrings.exam.modeQuickQuiz,
            ExamModeDto.TimedMock to zhStrings.v10RcStrings.exam.modeTimedMock,
            ExamModeDto.MistakeRetry to zhStrings.v10RcStrings.exam.modeMistakeRetry,
            ExamModeDto.Custom to zhStrings.v10RcStrings.exam.modeCustomPaper,
        )
        for ((mode, expectedLabel) in modes) {
            val attempt = ExamAttemptDto(
                attemptId = "att-${mode.name}",
                paperId = "p-1",
                paperVersion = 1,
                destinationPageId = "page-1",
                mode = mode,
                phase = ExamPhaseDto.Answering,
                startedAtUtc = 100L,
                revision = 1L,
            )
            val home = deriveHomeUiState(
                unfinishedExamAttempts = listOf(attempt),
                dayPreview = DayPlanPreviewDto(localDate = "2026-12-25"),
                activeGoals = emptyList(),
                conflictingGoals = emptyList(),
                isLoadingPlan = false,
                planError = null,
                planLastUpdatedUtc = 100L,
                goalSafeTitle = { _, h -> h },
                isGoalPrivateOrUnknown = { false },
                dueCards = emptyList(),
                microSessionBudgetSecs = 300,
                recentNotes = emptyList(),
                inboxItems = emptyList(),
                strings = zhStrings,
            )
            val resume = home.nextAction as HomeNextAction.ResumeExam
            assertTrue(resume.meta.contains(expectedLabel), "Expected '$expectedLabel' in '${resume.meta}'")
            assertFalse(resume.meta.contains(mode.name), "Raw enum name '${mode.name}' leaked into '${resume.meta}'")
        }
    }

    @Test
    fun inlineMathAtParagraphStartDoesNotSwallowFollowingDocumentBlocks() {
        val md = """
            ${'$'}${'$'}a^2 + b^2 = c^2${'$'}${'$'} is the Pythagorean theorem.

            ## Next Heading
            Final paragraph text.

            \[x = 1\] inline bracket math followed by text.

            ### Third Heading
        """.trimIndent()
        val blocks = parseMarkdownBlocks(md.lines())
        assertTrue(blocks.any { it is MdBlock.Heading && it.text == "Next Heading" }, "Heading was swallowed: $blocks")
        assertTrue(blocks.any { it is MdBlock.Heading && it.text == "Third Heading" }, "Third heading was swallowed: $blocks")
        assertTrue(blocks.any { it is MdBlock.Paragraph && it.text.contains("Final paragraph text") })
    }

    @Test
    fun stateLifecyclePrivacyIsolationAndPanelExclusionRegressions() = withWorkflowVault { vault ->
        vault.withState {
            val state = this
            awaitState { activePage != null && routerConfig != null }

            // 1. Medium-tier panel toggles enforce mutual exclusion
            onAppThread {
                state.showVaultSidebar = true
                state.showSaltTray = false
                state.showNotesInspector = false
                state.toggleSaltTrayInNotes(isMedium = true)
            }
            assertTrue(onAppThread { state.showSaltTray })
            assertFalse(onAppThread { state.showVaultSidebar })
            onAppThread { state.toggleVaultSidebarInNotes(isMedium = true) }
            assertTrue(onAppThread { state.showVaultSidebar })
            assertFalse(onAppThread { state.showSaltTray })

            // 2. openMistakesViewer() resets materialId filter set previously from Atlas
            onAppThread { state.openMistakesViewer(materialId = "mat-abc") }
            assertEquals("mat-abc", onAppThread { state.mistakeState.filterMaterialId })
            onAppThread { state.openMistakesViewer() }
            assertNull(onAppThread { state.mistakeState.filterMaterialId })

            // 3. openExamWorkspace dismisses global modal overlays so exam is never hidden underneath
            onAppThread {
                state.showPlanDetailSheet = true
                state.showCommandPalette = true
                state.showMistakesDialog = true
                state.openExamWorkspace(mode = ExamModeDto.QuickQuiz)
            }
            assertFalse(onAppThread { state.showPlanDetailSheet })
            assertFalse(onAppThread { state.showCommandPalette })
            assertFalse(onAppThread { state.showMistakesDialog })
            onAppThread { state.closeExamWorkspace() }

            // 4. togglePagePrivate refreshes studyPlanState privacy summary to Private
            val pageId = requireNotNull(onAppThread { state.activePage?.meta?.pageId })
            onAppThread {
                state.studyPlanState.saveGoal(
                    goal = StudyGoalDto(
                        title = "Secret Biology Goal",
                        status = StudyGoalStatusDto.Active,
                        startDate = "2026-12-25",
                        dailyMinutes = 30,
                        scopes = listOf(StudyGoalScopeDto.Page(pageId)),
                    ),
                    successToast = "ok",
                )
            }
            awaitState { studyPlanState.goals.any { it.title == "Secret Biology Goal" } }
            val goalId = onAppThread { studyPlanState.goals.first { it.title == "Secret Biology Goal" }.goalId }
            awaitState { studyPlanState.safeGoalSummary(goalId)?.privacy == GoalPrivacyStatus.Public }
            onAppThread { state.togglePagePrivate() }
            awaitState { studyPlanState.safeGoalSummary(goalId)?.privacy == GoalPrivacyStatus.Private }

            // 5. Updating & deleting active flashcard updates microSessionPlan immediately
            onAppThread { state.createManualFlashcard("Front-Old", "Back-Old") }
            awaitState { allCards.any { it.front == "Front-Old" } }
            onAppThread { state.startMicroReviewSession() }
            awaitState { microSessionPlan?.cards?.any { it.front == "Front-Old" } == true }
            val cardId = onAppThread { microSessionPlan!!.cards.first { it.front == "Front-Old" }.cardId }
            onAppThread { state.updateFlashcard(pageId, cardId, "Front-New", "Back-New") }
            awaitState { microSessionPlan?.cards?.any { it.cardId == cardId && it.front == "Front-New" } == true }
            onAppThread { state.deleteFlashcard(pageId, cardId) }
            awaitState { microSessionPlan?.cards?.none { it.cardId == cardId } == true }

            // 6. LaunchRoute respects closed-book exam guard (when inactive it navigates normally)
            onAppThread { state.applyLaunchRoute(LaunchRoute.CameraCapture) }
            assertTrue(onAppThread { state.showCameraCaptureModal })
            onAppThread { state.showCameraCaptureModal = false }
        }
    }

    @Test
    fun mobileFullscreenEditorKeepsExitButtonVisibleAndPreservesSplitPreference() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val strings = stringsFor(AppLanguage.En)
            val page = client.createPage(
                title = "Long Mobile Fullscreen Document Title",
                mode = "study",
                isPrivate = false,
                tags = listOf("study"),
                initialMarkdown = "# Heading\n\nBody text",
            )
            var currentLayout = DocumentLayoutMode.Split
            var autoFocus = true
            var largeScreen = true

            runDesktopComposeUiTest(width = 360, height = 800) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme(compactTypography = true) {
                            DocumentEditorView(
                                client = client,
                                pageId = page.pageId,
                                pageTitle = "Long Mobile Fullscreen Document Title",
                                markdown = "# Heading\n\nBody text",
                                syncVersion = 0L,
                                stylusOnlyMode = false,
                                onToggleStylusOnly = {},
                                onMarkdownChange = {},
                                onInsertInlineCanvas = {},
                                onTriggerTextHalo = { _, _, _ -> },
                                onInlineStrokePersisted = {},
                                layoutMode = currentLayout,
                                onLayoutModeChange = { currentLayout = it },
                                isLargeScreenMode = largeScreen,
                                onToggleLargeScreenMode = { largeScreen = !largeScreen },
                                isCompact = true,
                                autoFocusNewDoc = autoFocus,
                                onAutoFocusConsumed = { autoFocus = false },
                            )
                        }
                    }
                }
                waitForIdle()
                // autoFocusNewDoc must NOT permanently clobber Split preference
                assertEquals(DocumentLayoutMode.Split, currentLayout)
                assertFalse(autoFocus)

                // Exit Fullscreen button must stay pinned inside 360dp viewport
                val exitBtn = onNodeWithContentDescription(strings.exitLargeScreenMode)
                exitBtn.assertIsDisplayed()
                val bounds = exitBtn.getUnclippedBoundsInRoot()
                assertTrue(bounds.right <= 360.dp, "Exit button clipped off right edge: $bounds")
                assertTrue(bounds.right - bounds.left >= 16.dp, "Exit button squeezed too narrow: $bounds")
            }
        }
    }

    @Test
    fun compactReviewHeaderKeepsNewCardAndSessionSettingsInside360dp() = withWorkflowVault { vault ->
        vault.withState {
            val state = this
            val strings = stringsFor(AppLanguage.En)
            awaitState { routerConfig != null }
            onAppThread { state.navigateToTab(NavTab.Review, isCompact = true) }

            runDesktopComposeUiTest(width = 360, height = 800) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme(compactTypography = true) {
                            FsrsReviewScreen(state = state, isCompact = true)
                        }
                    }
                }
                waitForIdle()
                val newCardBtn = onNodeWithContentDescription(strings.newCard)
                newCardBtn.assertIsDisplayed()
                val newCardBounds = newCardBtn.getUnclippedBoundsInRoot()
                assertTrue(newCardBounds.right <= 360.dp, "New card button overflowed 360dp: $newCardBounds")

                val settingsBtn = onNodeWithContentDescription(strings.reviewSessionSettings)
                settingsBtn.assertIsDisplayed()
                val settingsBounds = settingsBtn.getUnclippedBoundsInRoot()
                assertTrue(settingsBounds.right <= 360.dp, "Session settings overflowed 360dp: $settingsBounds")
            }
        }
    }
}
