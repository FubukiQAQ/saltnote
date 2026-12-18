package com.saltnote.bridge

import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import uniffi.saltnote_ffi.FfiException

class SaltV10RcBridgeE2ETest {
    private class MemorySecretVault : SecretVault {
        private val map = mutableMapOf<String, String>()
        var readCount = 0
        override fun getSecret(keyRef: String): String? {
            readCount += 1
            return map[keyRef]
        }

        override fun putSecret(keyRef: String, secretValue: String) {
            map[keyRef] = secretValue
        }

        override fun deleteSecret(keyRef: String) {
            map.remove(keyRef)
        }
    }

    @Test
    fun studyGoalPlannerAndIdempotentReviewRoundTrip() {
        val dir = Files.createTempDirectory("saltnote_kt_v10_plan_").toFile()
        val vault = dir.resolve("vault")
        val secrets = MemorySecretVault()
        try {
            openSaltNoteClient(vault.absolutePath, "Kotlin-v10-Plan", secrets).use { client ->
                val page = client.createPage("Calculus Finals", "study", false, listOf("math"), "# Limits & Derivatives")
                val cardA = client.createFlashcard(page.pageId, null, "Derivative of sin(x)", "cos(x)")
                val cardB = client.createFlashcard(page.pageId, null, "Derivative of ln(x)", "1/x")

                val goal = client.saveStudyGoal(
                    StudyGoalDto(
                        title = "Calculus Final Exam",
                        startDate = "2026-12-01",
                        targetDate = "2026-12-28",
                        zoneId = "UTC",
                        dailyMinutes = 45,
                        scopes = listOf(StudyGoalScopeDto.Page(page.pageId)),
                    ),
                )
                assertTrue(goal.goalId.isNotBlank())
                assertEquals(1L, goal.revision)
                assertEquals(1, client.listStudyGoals().size)

                val nowMs = System.currentTimeMillis() + 60_000L
                val dayWindow = DayWindowDto(
                    localDate = "2026-12-18",
                    weekday = 5,
                    zoneId = "UTC",
                    dayStartUtc = nowMs - 3_600_000L,
                    dayEndUtc = nowMs + 3_600_000L,
                    nowUtc = nowMs,
                )
                val preview = client.previewDayPlan(
                    goalIds = listOf(goal.goalId),
                    dayWindow = dayWindow,
                    budgetSeconds = 45 * 60,
                )
                assertEquals(45 * 60, preview.totalBudgetSeconds)
                assertTrue(preview.tasks.isNotEmpty())

                val reviewTask = preview.tasks.firstOrNull { it.cardIds.isNotEmpty() }
                assertNotNull(reviewTask)
                val session = client.buildPlannerReviewSession(listOf(cardA.cardId, cardB.cardId))
                assertEquals(2, session.cards.size)

                val began = client.beginPlanTask(
                    BeginTaskRequestDto(
                        taskKey = reviewTask!!.taskKey,
                        planFingerprint = preview.planFingerprint,
                        goalIds = reviewTask.goalIds,
                        localDate = dayWindow.localDate,
                        kind = reviewTask.kind,
                        scopeFingerprint = reviewTask.scopeFingerprint,
                        cardIds = reviewTask.cardIds,
                        mistakeIds = reviewTask.mistakeIds,
                    ),
                )
                assertTrue(began.taskInstanceId.isNotBlank())

                val firstReview = client.submitCardReviewWithOp(
                    pageId = page.pageId,
                    cardId = cardA.cardId,
                    rating = 3,
                    durationMs = 4_000,
                    reviewOperationId = "op-card-a-1",
                )
                val duplicateReview = client.submitCardReviewWithOp(
                    pageId = page.pageId,
                    cardId = cardA.cardId,
                    rating = 3,
                    durationMs = 4_000,
                    reviewOperationId = "op-card-a-1",
                )
                assertEquals(firstReview.reps, duplicateReview.reps)
                assertEquals(1, client.listAllCards().single { it.cardId == cardA.cardId }.reps)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun examScoringClosedBookMistakeRetryAndPrivateAiGuard() {
        val dir = Files.createTempDirectory("saltnote_kt_v10_exam_").toFile()
        val vault = dir.resolve("vault")
        val secrets = MemorySecretVault().apply {
            putSecret("openai-byok", "sk-secret-do-not-read")
        }
        try {
            openSaltNoteClient(vault.absolutePath, "Kotlin-v10-Exam", secrets).use { client ->
                val page = client.createPage("Physics Exam", "study", false, listOf("physics"), "# Mechanics")
                val paper = client.saveExamPaper(
                    ExamPaperDto(
                        title = "Midterm 80pt",
                        items = listOf(
                            ExamItemDto(
                                itemId = "q1",
                                itemType = ExamItemTypeDto.SingleChoice,
                                prompt = "SI unit of force?",
                                options = listOf(
                                    ExamOptionDto("a", "Newton"),
                                    ExamOptionDto("b", "Joule"),
                                ),
                                maxPointsMilli = 20_000,
                            ),
                            ExamItemDto(
                                itemId = "q2",
                                itemType = ExamItemTypeDto.MultipleChoice,
                                prompt = "Vector quantities?",
                                options = listOf(
                                    ExamOptionDto("a", "Velocity"),
                                    ExamOptionDto("b", "Force"),
                                    ExamOptionDto("c", "Mass"),
                                ),
                                maxPointsMilli = 20_000,
                            ),
                            ExamItemDto(
                                itemId = "q3",
                                itemType = ExamItemTypeDto.FillBlank,
                                prompt = "g approx (m/s^2)?",
                                maxPointsMilli = 20_000,
                                fillBlankConfig = ExamFillBlankConfigDto(numericToleranceMilli = 100),
                            ),
                            ExamItemDto(
                                itemId = "q4",
                                itemType = ExamItemTypeDto.ShortAnswer,
                                prompt = "State Newton's 2nd law.",
                                maxPointsMilli = 20_000,
                            ),
                            ExamItemDto(
                                itemId = "q5",
                                itemType = ExamItemTypeDto.ShortAnswer,
                                prompt = "Bonus ambiguous question.",
                                maxPointsMilli = 20_000,
                            ),
                        ),
                        keys = listOf(
                            ExamKeyDto("q1", correctOptionIds = listOf("a")),
                            ExamKeyDto("q2", correctOptionIds = listOf("a", "b")),
                            ExamKeyDto("q3", acceptedAnswers = listOf("9.8")),
                            ExamKeyDto(
                                "q4",
                                rubric = listOf(
                                    ExamRubricPointDto("r1", "F = ma", 12_000),
                                    ExamRubricPointDto("r2", "Direction matches net force", 8_000),
                                ),
                            ),
                            ExamKeyDto("q5", explanation = "Ambiguous item to void"),
                        ),
                        reusable = true,
                    ),
                )

                val answering = client.startExam(
                    paperId = paper.paperId,
                    paperVersion = paper.revision,
                    destinationPageId = page.pageId,
                    mode = ExamModeDto.TimedMock,
                    operationId = "start-midterm-1",
                )
                assertEquals(ExamPhaseDto.Answering, answering.attempt.phase)
                assertEquals(5, answering.items.size)

                // Answer q1 right (20), q2 wrong (0), q3 right (20), q4 partial (12), q5 voided => 52 / 80 = 65.00%
                var rev = answering.attempt.revision
                rev = client.saveExamAnswerPatch(
                    answering.attempt.attemptId,
                    "q1",
                    "e1",
                    rev,
                    ExamAnswerPatchDto(selectedIds = listOf("a")),
                ).attempt.revision
                rev = client.saveExamAnswerPatch(
                    answering.attempt.attemptId,
                    "q2",
                    "e2",
                    rev,
                    ExamAnswerPatchDto(selectedIds = listOf("c")),
                ).attempt.revision
                rev = client.saveExamAnswerPatch(
                    answering.attempt.attemptId,
                    "q3",
                    "e3",
                    rev,
                    ExamAnswerPatchDto(text = "9.85"),
                ).attempt.revision
                rev = client.saveExamAnswerPatch(
                    answering.attempt.attemptId,
                    "q4",
                    "e4",
                    rev,
                    ExamAnswerPatchDto(text = "F = ma"),
                ).attempt.revision

                val submitted = client.submitExam(answering.attempt.attemptId, rev)
                val reviewed = client.updateExamReview(
                    attemptId = answering.attempt.attemptId,
                    expectedRevision = submitted.attempt.revision,
                    patch = ExamReviewPatchDto(
                        grades = listOf(
                            ExamGradeDto(
                                itemId = "q4",
                                awardedPointsMilli = 12_000,
                                grader = ExamGraderKindDto.SelfEval,
                                accepted = true,
                            ),
                            ExamGradeDto(
                                itemId = "q5",
                                voided = true,
                                voidReason = "Ambiguous wording",
                                grader = ExamGraderKindDto.ManualAdjusted,
                                accepted = true,
                            ),
                        ),
                        reviewDraft = ExamReviewDraftDto(
                            selectedMistakeItemIds = listOf("q2", "q4"),
                            mistakeReasons = mapOf(
                                "q2" to MistakeReasonDto.ConceptUnclear,
                                "q4" to MistakeReasonDto.MissingSteps,
                            ),
                            cardDrafts = listOf(
                                ExamReviewCardDraftDto(
                                    draftId = "draft-q2",
                                    itemId = "q2",
                                    front = "Which quantities are vectors?",
                                    back = "Velocity and Force (Mass is scalar).",
                                    selected = true,
                                ),
                            ),
                            createCorrectionDocument = true,
                            correctionTitle = "Midterm Corrections",
                        ),
                    ),
                )
                assertEquals(52_000, reviewed.scoreSummary.confirmedPointsMilli)
                assertEquals(80_000, reviewed.scoreSummary.effectiveMaxPointsMilli)
                assertEquals(6500, reviewed.scoreSummary.percentageX100)

                val commit = client.commitExamReview(
                    request = ExamCommitRequestDto(
                        attemptId = answering.attempt.attemptId,
                        expectedRevision = reviewed.attempt.revision,
                        destinationPageId = page.pageId,
                        selectedMistakeItemIds = listOf("q2", "q4"),
                        selectedCardDraftIds = listOf("draft-q2"),
                        createCorrectionDocument = true,
                    ),
                    localDate = "2026-12-18",
                )
                assertEquals(2, commit.receipt.mistakeIds.size)
                assertEquals(1, commit.receipt.cardIds.size)
                assertNotNull(commit.receipt.correctionDocId)
                // Exam commit must never fabricate FSRS ReviewLog entries.
                assertEquals(0, client.listAllCards().sumOf { it.reps })

                val mistakes = client.listMistakes(MistakeFilterDto(includePrivate = true))
                assertEquals(2, mistakes.size)
                assertTrue(mistakes.all { it.stage == MistakeStageDto.PendingRetry })

                // Private page must block exam AI BEFORE reading any provider secret.
                client.updatePageMeta(page.pageId, isPrivate = true)
                val readsBefore = secrets.readCount
                val blocked = assertThrows(WorkflowException::class.java) {
                    client.prepareExamAi(
                        ExamAiActionDto.EvaluateAnswers,
                        ExamAiSelectionDto(
                            providerId = "openai-byok",
                            attemptId = answering.attempt.attemptId,
                            itemIds = listOf("q4"),
                        ),
                    )
                }
                assertEquals("privacy_blocked", blocked.code)
                assertEquals(readsBefore, secrets.readCount)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun trashVersionHistoryAndEncryptedBackupRestoreRoundTrip() {
        val dir = Files.createTempDirectory("saltnote_kt_v10_recovery_").toFile()
        val vault = dir.resolve("vault")
        val backupFile = dir.resolve("vault.saltbackup")
        val stagingParent = dir.resolve("staging").apply { mkdirs() }
        val restoredDir = dir.resolve("restored_vault")
        val secrets = MemorySecretVault()
        try {
            val pageId: String
            openSaltNoteClient(vault.absolutePath, "Kotlin-v10-Backup", secrets).use { client ->
                val page = client.createPage("Organic Chemistry", "study", false, listOf("chem"), "# Alkenes\n\nInitial version.")
                pageId = page.pageId
                val v1 = client.recordVersionSnapshot(
                    pageId = pageId,
                    objectKind = VersionObjectKindDto.Page,
                    objectId = pageId,
                    reason = VersionSnapshotReasonDto.ManualPin,
                    label = "Before revision",
                    pin = true,
                )
                assertNotNull(v1)
                client.updatePageBody(pageId, "# Alkenes\n\nUpdated version with mechanism.")

                val diff = client.previewVersionDiff(v1!!.versionId)
                assertTrue(diff.lines.any { it.kind == "added" || it.kind == "removed" })

                val copied = client.restoreVersion(v1.versionId, VersionRestoreModeDto.RestoreAsCopy)
                assertNotNull(copied.newPageId)
                assertTrue(client.listPages().any { it.meta.pageId == copied.newPageId })

                // Delete the copied page, verify Trash & PreDelete snapshot, then restore from Trash.
                client.deletePage(copied.newPageId!!)
                val trash = client.listTrash()
                val trashed = trash.firstOrNull { it.objectId == copied.newPageId }
                assertNotNull(trashed)
                val restoredTrash = client.restoreDeleted(
                    targetKind = TrashTargetKindDto.Page,
                    pageId = trashed!!.pageId,
                    objectId = trashed.objectId,
                    observedDeletionIds = trashed.activeDeletionIds,
                )
                assertTrue(restoredTrash.remainingDeletionIds.isEmpty())
                assertTrue(client.listPages().any { it.meta.pageId == copied.newPageId })

                val check = client.checkVault(VaultCheckScopeDto.Full)
                assertEquals(2, check.vaultFormatVersion)
                val diag = client.exportDiagnostics()
                assertTrue(diag.correlationId.isNotBlank())
                assertTrue(diag.activePageCount >= 2)

                val backup = client.createBackup(
                    destinationPath = backupFile.absolutePath,
                    options = BackupOptionsDto(encrypt = true, compress = true),
                    passphrase = "correct-horse-battery-staple",
                )
                assertEquals(BackupVerificationStatusDto.Verified, backup.status)
                assertTrue(backup.manifest.historyEntryCount >= 1)
            }

            openVaultRecoveryClient().use { recovery ->
                val inspected = recovery.inspectVault(vault.absolutePath)
                assertEquals(2, inspected.detectedVaultVersion)
                assertTrue(inspected.blockingErrors.isEmpty())

                val verified = recovery.verifyBackup(backupFile.absolutePath, "correct-horse-battery-staple")
                assertTrue(verified.encrypted)
                assertTrue(verified.manifest.isComplete)

                val staged = recovery.stageRestore(
                    archivePath = backupFile.absolutePath,
                    passphrase = "correct-horse-battery-staple",
                    stagingParentDir = stagingParent.absolutePath,
                    deviceName = "Restored-Mac",
                )
                assertTrue(staged.coldReopenVerified)
                assertTrue(staged.rootHashMatched)

                val activated = recovery.activateRestore(staged.restoreId, restoredDir.absolutePath)
                assertTrue(activated.syncDisabledByDefault)
            }

            openSaltNoteClient(restoredDir.absolutePath, "Restored-Mac", secrets).use { restored ->
                val pages = restored.listPages()
                assertTrue(pages.any { it.meta.pageId == pageId })
                val versions = restored.listVersions(pageId)
                assertTrue(versions.isNotEmpty())
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
