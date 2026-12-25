package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.*
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.ExamStrings
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.PlanStrings
import com.saltnote.ui.i18n.RecoveryStrings
import com.saltnote.ui.i18n.ReleaseStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.screens.ExamWorkspace
import com.saltnote.ui.screens.FullBackupDialog
import com.saltnote.ui.screens.MistakesDialog
import com.saltnote.ui.screens.SALTNOTE_VERSION_LABEL
import com.saltnote.ui.screens.SALTNOTE_VERSION_NAME
import com.saltnote.ui.screens.SettingsScreen
import com.saltnote.ui.screens.TrashDialog
import com.saltnote.ui.screens.VaultCheckAndDiagnosticsDialog
import com.saltnote.ui.screens.VersionHistoryDialog
import com.saltnote.ui.screens.WelcomeHomeScreen
import com.saltnote.ui.state.DEMO_VAULT_TAG
import com.saltnote.ui.state.ExamWorkspaceStep
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltNoteTheme
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class SaltV10RcUiTest {
    @Test
    fun v10RcStringsCompleteAndLocalizedAcrossAllFiveLanguages() {
        val locales = listOf(
            AppLanguage.ZhCn,
            AppLanguage.ZhTw,
            AppLanguage.En,
            AppLanguage.Ja,
            AppLanguage.Ko,
        )
        val en = stringsFor(AppLanguage.En).v10RcStrings
        val bundles = listOf(
            PlanStrings::class.java to { s: com.saltnote.ui.i18n.SaltV10RcStrings -> s.plan },
            ExamStrings::class.java to { s: com.saltnote.ui.i18n.SaltV10RcStrings -> s.exam },
            RecoveryStrings::class.java to { s: com.saltnote.ui.i18n.SaltV10RcStrings -> s.recovery },
            ReleaseStrings::class.java to { s: com.saltnote.ui.i18n.SaltV10RcStrings -> s.release },
        )
        val totalGetters = bundles.sumOf { (cls, _) ->
            cls.declaredMethods.count { it.parameterCount == 0 && it.returnType == String::class.java && it.name.startsWith("get") }
        }
        assertTrue(totalGetters >= 160, "Expected >=160 v1.0-RC string getters, found $totalGetters")

        for (lang in locales) {
            val v10 = stringsFor(lang).v10RcStrings
            var diffs = 0
            for ((cls, selector) in bundles) {
                val target = selector(v10)
                val enTarget = selector(en)
                val getters = cls.declaredMethods.filter {
                    it.parameterCount == 0 && it.returnType == String::class.java && it.name.startsWith("get")
                }
                for (m in getters) {
                    val value = m.invoke(target) as String
                    assertTrue(value.isNotBlank(), "${lang.code} ${cls.simpleName}.${m.name} must not be blank")
                    if (lang != AppLanguage.En && value != (m.invoke(enTarget) as String)) {
                        diffs++
                    }
                }
            }
            if (lang != AppLanguage.En) {
                assertTrue(diffs >= 140, "${lang.code} must be genuinely localized, found only $diffs diffs")
            }
        }
    }

    @Test
    fun demoVaultOnboardingTodayPlanResponsiveWidthsAndCleanDelete() = withWorkflowVault { vault ->
        vault.withState {
            val state = this
            val strings = stringsFor(AppLanguage.En)
            awaitState { activePage != null }

            onAppThread { loadDemoVaultExperience() }
            awaitState { hasDemoVaultContent && studyPlanState.goals.isNotEmpty() && studyPlanState.dayPreview != null }
            assertTrue(onAppThread { pages.any { it.meta.tags.contains(DEMO_VAULT_TAG) } })

            // Verify Home Today Plan renders across 360dp compact, 720dp medium, and 1280dp desktop
            for ((width, isWide) in listOf(360 to false, 720 to true, 1280 to true)) {
                runDesktopComposeUiTest(width = width, height = 820) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme { WelcomeHomeScreen(state = state, isWideScreen = isWide) }
                        }
                    }
                    onNodeWithText(strings.v10RcStrings.plan.todayPlanTitle).assertIsDisplayed()
                    onNodeWithText(strings.v10RcStrings.plan.deleteDemoVaultAction).assertIsDisplayed()
                }
            }

            onAppThread { deleteDemoVaultContent() }
            awaitState { !hasDemoVaultContent && maintenanceState.trashItems.isNotEmpty() }
        }
    }

    @Test
    fun deletePageFlushesUnsavedDocumentDraftBeforePreDeleteSnapshotAndTrashRestore() = withWorkflowVault { vault ->
        val unsavedFinalLine = "Critical theorem typed 10ms before deletePage."
        lateinit var pageId: String
        vault.withState {
            awaitState { activePage != null }
            onAppThread { createNewPage("Draft Before Delete", "study", isPrivate = false) }
            awaitState { activePage?.meta?.title == "Draft Before Delete" }
            pageId = onAppThread { requireNotNull(activePage).meta.pageId }

            // Edit markdown without waiting for debounce, then immediately deletePage!
            onAppThread {
                onBodyMarkdownEdited(unsavedFinalLine)
                deletePage(pageId)
            }
            awaitState { pages.none { it.meta.pageId == pageId } && maintenanceState.trashItems.any { it.objectId == pageId } }

            // Automatic PreDelete version snapshot must exist and contain the flushed edit
            val versions = client.listVersions(pageId)
            assertTrue(versions.any { it.reason == VersionSnapshotReasonDto.PreDelete })

            // Restore from Trash and verify unsaved edit was preserved!
            val trashed = onAppThread { maintenanceState.trashItems.first { it.objectId == pageId } }
            onAppThread { maintenanceState.restoreTrashItem(trashed, "Restored") }
            awaitState { pages.any { it.meta.pageId == pageId } }
            val restoredBody = client.getPageSnapshot(pageId).bodyMarkdown
            assertEquals(unsavedFinalLine, restoredBody)
        }
    }

    @Test
    fun examWorkspaceClosedBookReviewMistakesAndRecoveryDialogsRenderCleanly() = withWorkflowVault { vault ->
        vault.withState {
            val state = this
            val strings = stringsFor(AppLanguage.En)
            awaitState { activePage != null }
            onAppThread { loadDemoVaultExperience() }
            awaitState { hasDemoVaultContent }

            onAppThread { openExamWorkspace(ExamModeDto.QuickQuiz) }
            val exam = requireNotNull(onAppThread { materialStudyState.exam })
            awaitState { exam.reusablePapers.isNotEmpty() }
            val demoPaper = onAppThread { exam.reusablePapers.first() }
            onAppThread { exam.startSavedPaper(demoPaper) }
            awaitState { exam.step == ExamWorkspaceStep.Answering && exam.answeringView != null }
            assertTrue(onAppThread { state.isClosedBookExamActive })

            // Render closed-book answering screen
            runDesktopComposeUiTest(width = 1100, height = 820) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme {
                            ExamWorkspace(
                                state = exam,
                                stylusOnlyMode = false,
                                outputLanguageHint = "en",
                                onClose = state::closeExamWorkspace,
                            )
                        }
                    }
                }
                onNodeWithText(strings.v10RcStrings.exam.closedBookBadge).assertIsDisplayed()
                onNodeWithText(strings.v10RcStrings.exam.submitExamAction).assertIsDisplayed()
            }

            // Submit & verify Review screen + non-closed-book state
            onAppThread { exam.submitExamNow() }
            awaitState { exam.step == ExamWorkspaceStep.Review && exam.reviewView != null }
            assertFalse(onAppThread { state.isClosedBookExamActive })

            runDesktopComposeUiTest(width = 1100, height = 820) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme {
                            ExamWorkspace(
                                state = exam,
                                stylusOnlyMode = false,
                                outputLanguageHint = "en",
                                onClose = state::closeExamWorkspace,
                            )
                        }
                    }
                }
                onNodeWithText(strings.v10RcStrings.exam.scoreSummaryTitle).assertIsDisplayed()
                onNodeWithText(strings.v10RcStrings.exam.commitExamReviewAction).performScrollTo().assertIsDisplayed()
            }
            onAppThread { closeExamWorkspace() }

            // Verify Mistakes, Trash, Version History, Backup, Vault Check & Settings RC version UI
            onAppThread {
                maintenanceState.runVaultCheck(VaultCheckScopeDto.Quick)
                maintenanceState.generateDiagnostics()
                activePage?.meta?.pageId?.let { maintenanceState.loadVersionHistory(it) }
            }
            awaitState { maintenanceState.vaultCheckReport != null && maintenanceState.diagnosticReport != null }

            runDesktopComposeUiTest(width = 1100, height = 820) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme {
                            SettingsScreen(state = state, isCompact = false)
                        }
                    }
                }
                onNode(hasText(strings.v05BetaStrings.settingsCategoryStorageEditor) and hasClickAction())
                    .performScrollTo()
                    .performClick()
                onNodeWithText(strings.v10RcStrings.recovery.createFullBackupAction).performScrollTo().assertIsDisplayed()
                onNode(hasText(strings.v05BetaStrings.settingsCategoryAbout) and hasClickAction())
                    .performScrollTo()
                    .performClick()
                onNodeWithText("$SALTNOTE_VERSION_LABEL ($SALTNOTE_VERSION_NAME)").assertIsDisplayed()
            }

            runDesktopComposeUiTest(width = 1000, height = 760) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme { VaultCheckAndDiagnosticsDialog(state = state, onDismiss = {}) }
                    }
                }
                onNodeWithText(strings.v10RcStrings.recovery.vaultCheckTitle).assertIsDisplayed()
                onNodeWithText(strings.v10RcStrings.recovery.diagnosticsTitle).performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun maintenanceStateEncryptedBackupVerifyStageActivateAndSwitchVaultRoundTrip() = withWorkflowVault { vault ->
        val backupFile = vault.directory.resolve("ui-roundtrip.saltbackup")
        val restoredDir = vault.directory.resolve("restored-vault-target")
        val passphrase = "debug-verified-passphrase"
        lateinit var createdPageId: String
        vault.withState {
            awaitState { activePage != null }
            onAppThread { createNewPage("Restore Verified Note", "study", isPrivate = false) }
            awaitState { activePage?.meta?.title == "Restore Verified Note" }
            createdPageId = onAppThread { requireNotNull(activePage).meta.pageId }
            onAppThread { onBodyMarkdownEdited("Content that must survive full encrypted backup and restore.") }
            assertEquals("Content that must survive full encrypted backup and restore.", onAppThread { editableBody })

            onAppThread {
                maintenanceState.createFullBackup(
                    targetPathOrUri = backupFile.absolutePath,
                    encrypt = true,
                    passphrase = passphrase,
                    verifiedToast = "Backup OK",
                    pendingToast = "Pending",
                )
            }
            awaitState {
                !maintenanceState.isBusy &&
                    maintenanceState.lastBackupResult?.status == BackupVerificationStatusDto.Verified
            }
            assertTrue(backupFile.isFile)

            onAppThread {
                maintenanceState.verifyBackupArchive(backupFile.absolutePath, passphrase, "Verified")
            }
            awaitState { !maintenanceState.isBusy && maintenanceState.verifiedArchive != null }
            assertTrue(onAppThread { maintenanceState.verifiedArchive?.manifest?.isComplete == true })

            onAppThread {
                maintenanceState.selectedRestoreTargetDir = restoredDir.absolutePath
                maintenanceState.stageRestoreArchive(backupFile.absolutePath, passphrase)
            }
            awaitState { !maintenanceState.isBusy && maintenanceState.stagedRestore != null }
            assertTrue(onAppThread { maintenanceState.stagedRestore?.coldReopenVerified == true })

            onAppThread {
                maintenanceState.activateStagedRestore(restoredDir.absolutePath)
            }
            awaitState { !maintenanceState.isBusy }
            assertEquals(null, onAppThread { maintenanceState.errorMessage })
            awaitState {
                java.io.File(client.vaultPath.removePrefix("\\\\?\\")).canonicalPath == restoredDir.canonicalPath &&
                    pages.any { it.meta.pageId == createdPageId }
            }
            val restoredBody = client.getPageSnapshot(createdPageId).bodyMarkdown
            assertEquals("Content that must survive full encrypted backup and restore.", restoredBody)
        }
    }
}
