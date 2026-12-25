package com.saltnote.ui

import com.saltnote.bridge.FlashcardDraftDto
import com.saltnote.bridge.FsrsCardStateDto
import com.saltnote.bridge.InboxCaptureInputDto
import com.saltnote.bridge.InboxKindDto
import com.saltnote.bridge.LocalSyncPrefsDto
import com.saltnote.bridge.SaltNoteClient
import com.saltnote.bridge.SearchHitDto
import com.saltnote.bridge.SecretVault
import com.saltnote.bridge.StrokeSample
import com.saltnote.bridge.SyncReportDto
import com.saltnote.bridge.openSaltNoteClient
import com.saltnote.ui.state.AutoSyncStateKind
import com.saltnote.ui.state.EditorViewMode
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.AppearanceStore
import com.saltnote.ui.theme.InMemoryAppearanceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SaltAppWorkflowTest {
    @Test
    fun editingAcrossDocumentsAndPagesPersistsSearchAndPortableBackup() = withWorkflowVault { vault ->
        lateinit var lectureId: String
        lateinit var homeworkId: String
        val mainBody = "# 热力学\n\nEntropy describes the accessible states."
        val homeworkBody = "# Homework\n\n测量数据和 calorimeter calibration."
        vault.withState {
            awaitState { activePage != null }
            onAppThread { createNewPage("热力学课堂", "study", isPrivate = true, customTags = listOf(" #物理 ", "#物理")) }
            awaitState { activePage?.meta?.title == "热力学课堂" && editorMode == EditorViewMode.Document }
            lectureId = onAppThread { requireNotNull(activePage).meta.pageId }

            onAppThread {
                onBodyMarkdownEdited(mainBody)
                createDocument("Homework")
            }
            awaitState { activePage?.documents?.any { it.docId == activeDocId && it.title == "Homework" } == true }
            homeworkId = onAppThread { activeDocId }

            onAppThread {
                onBodyMarkdownEdited(homeworkBody)
                updateSearchQuery("calorimeter")
            }
            awaitState { searchHits.any { it.pageId == lectureId } }

            onAppThread { switchDocument("main") }
            awaitState { activeDocId == "main" && editableBody == mainBody }
            onAppThread { createNewPage("Field journal", "journal", isPrivate = false) }
            awaitState { activePage?.meta?.title == "Field journal" && editorMode == EditorViewMode.Canvas }
            onAppThread { openPage(lectureId, targetDocId = homeworkId) }
            awaitState { activeDocId == homeworkId && editableBody == homeworkBody }
            assertEquals(NavTab.Notes, onAppThread { selectedTab })

            val backup = vault.directory.resolve("backup")
            onAppThread { exportMarkdownBackup(backup.absolutePath) }
            awaitState { snackbarMessage?.startsWith(strings.backupExportedToast) == true }
            val exportedNotes = requireNotNull(backup.resolve("pages").listFiles()).map(File::readText)
            assertTrue(exportedNotes.any { mainBody in it && homeworkBody in it })
        }
        vault.open().use { reopened ->
            val saved = reopened.getPageSnapshot(lectureId)
            assertTrue(saved.meta.isPrivate)
            assertEquals(listOf("物理"), saved.meta.tags)
            assertEquals(mainBody, saved.documents.single { it.docId == "main" }.bodyMarkdown)
            assertEquals(homeworkBody, saved.documents.single { it.docId == homeworkId }.bodyMarkdown)
            assertEquals(lectureId, reopened.searchNotes("calorimeter").single().pageId)
        }
    }

    @Test
    fun inboxPhotoAndTextFlowIntoTheChosenCanvasAndDocument() = withWorkflowVault { vault ->
        lateinit var pageId: String
        lateinit var floorPlanId: String
        lateinit var strokeId: String
        lateinit var imageId: String
        lateinit var photoId: String
        lateinit var textId: String
        vault.withState {
            awaitState { activePage != null }
            onAppThread { createNewPage("Museum field notes", "journal", isPrivate = false) }
            awaitState { activePage?.meta?.title == "Museum field notes" }
            pageId = onAppThread { requireNotNull(activePage).meta.pageId }
            onAppThread { createCanvas("Floor plan") }
            awaitState { activeCanvasId != "main" && activePage?.canvases?.any { it.canvasId == activeCanvasId } == true }
            floorPlanId = onAppThread { activeCanvasId }

            val samples = listOf(StrokeSample(32f, 36f, 0.5f, 0), StrokeSample(45f, 44f, 0.8f, 12))
            onAppThread { onCanvasStrokeCompleted(floorPlanId, samples) }
            awaitState { canvasStrokes.any { !it.strokeId.startsWith("pending-") } }
            strokeId = onAppThread { canvasStrokes.single().strokeId }
            onAppThread { onEraserMove(floorPlanId, 38f, 40f, radiusOverride = 25f) }
            awaitState { canvasStrokes.isEmpty() }

            val image = Base64.getDecoder().decode("UklGRh4AAABXRUJQVlA4TBEAAAAvL8AHAAdQwM6Usf+BiOh/AAA=")
            onAppThread { captureInboxPhoto(image, image, isPrivate = false, noteText = "Gallery receipt") }
            awaitState { inboxItems.any { it.kind == InboxKindDto.PhotoNote } }
            val photo = onAppThread { inboxItems.single { it.kind == InboxKindDto.PhotoNote } }
            photoId = photo.inboxId
            onAppThread { consumeInboxIntoActivePage(photo) }
            awaitState { inboxItems.none { it.inboxId == photo.inboxId } && selectedImageId != null }
            imageId = onAppThread { requireNotNull(selectedImageId) }

            onAppThread { switchDocument("main") }
            awaitState { editorMode == EditorViewMode.Document }
            onAppThread { captureInboxText("  Photograph the entrance again.  ", isPrivate = true) }
            awaitState { inboxItems.any { it.kind == InboxKindDto.QuickText } }
            val text = onAppThread { inboxItems.single { it.kind == InboxKindDto.QuickText } }
            textId = text.inboxId
            assertTrue(text.isPrivate)
            assertEquals("Photograph the entrance again.", text.textNote)
            onAppThread { consumeInboxIntoActivePage(text) }
            awaitState { inboxItems.none { it.inboxId == text.inboxId } && "Photograph the entrance again." in editableBody }
        }
        vault.open().use { reopened ->
            val page = reopened.getPageSnapshot(pageId)
            assertTrue(page.canvases.single { it.canvasId == "main" }.images.isEmpty())
            val floorPlan = page.canvases.single { it.canvasId == floorPlanId }
            assertTrue(floorPlan.transforms.single { it.strokeId == strokeId }.deleted)
            assertTrue(reopened.getCanvasStrokes(pageId, floorPlanId, 0f, 0f, 100f, 100f).isEmpty())
            assertEquals(imageId, floorPlan.images.single().imageId)
            assertTrue("Photograph the entrance again." in page.bodyMarkdown)
            val archive = reopened.listInboxItems(includeArchived = true).associateBy { it.inboxId }
            assertEquals(imageId, archive.getValue(photoId).consumedBlockId)
            assertEquals(pageId, archive.getValue(textId).consumedPageId)
        }
    }

    @Test
    fun microReviewRatesTheCardAndReopenRestoresTheScheduleAndRecentVisit() = withWorkflowVault { vault ->
        lateinit var reviewedCardId: String
        vault.withState {
            awaitState { activePage != null }
            onAppThread { createManualFlashcard("What is enthalpy?", "H = U + pV") }
            awaitState { allCards.any { it.front == "What is enthalpy?" } }
            onAppThread { startMicroReviewSession(budgetSeconds = 90, rescueMode = false) }
            awaitState { microSessionPlan?.cards?.size == 1 }
            val card = onAppThread { requireNotNull(microSessionPlan).cards.single() }
            reviewedCardId = card.cardId
            onAppThread { submitMicroCardRating(card, 3) }
            awaitState { isMicroSessionFinished && allCards.any { it.cardId == card.cardId && it.reps == 1 } }
            awaitState { uiPrefs.recentCards.firstOrNull()?.cardId == card.cardId }
        }
        vault.open().use { reopened ->
            val review = reopened.listAllCards().single { it.cardId == reviewedCardId }
            assertEquals(1, review.reps)
            assertTrue(review.dueAtUtc > requireNotNull(review.lastReviewUtc))
            assertTrue(reopened.listDueCards().none { it.cardId == reviewedCardId })
            assertEquals(reviewedCardId, reopened.getUiPrefs().recentCards.first().cardId)
        }
    }

    @Test
    fun offlineLearningStateAndLeechSplitSurviveVaultReopen() = withWorkflowVault { vault ->
        val initial = vault.open()
        val notes = initial.createPage(
            "Linear Algebra", "study", false, listOf("math"),
            "# Eigenvalues\nCompute the characteristic polynomial.",
        )
        val related = initial.createPage(
            "Orthogonal Matrices", "study", false, listOf("math"),
            "# Spectral theorem\nOrthogonal diagonalization uses an orthonormal eigenbasis.",
        )
        val original = initial.createEnrichedFlashcard(
            notes.pageId, null, "Explain the entire eigenvalue derivation.", "Start with the determinant.",
            hintText = "Think of the characteristic polynomial.",
        )
        initial.createFlashcard(related.pageId, null, "What is an eigenbasis?", "A basis of eigenvectors.")
        val inboxId = initial.captureInboxItem(
            InboxCaptureInputDto(kind = InboxKindDto.QuickText, textNote = "Orthogonal diagonalization"),
        )
        val drafts = listOf(
            FlashcardDraftDto("What equation defines an eigenvector?", "Av = lambda v."),
            FlashcardDraftDto("What polynomial finds the eigenvalues?", "det(A - lambda I)."),
        )
        val misconception = "Separate the eigenvector equation from the determinant."

        vault.withState(initial) {
            awaitState {
                haloPresets.any { it.presetId == "builtin.emerald_tutor" } &&
                    learningInsights?.totalCards == 2 && inboxSuggestions[inboxId]?.pageId == related.pageId
            }
            onAppThread { openPage(notes.pageId) }
            awaitState { activePage?.meta?.pageId == notes.pageId && relatedSparks.any { it.pageId == related.pageId } }
            onAppThread { startFocusedMicroReview(notes.pageId, "math", notes.title) }
            awaitState { !isBuildingReviewSession && microSessionPlan?.cards?.singleOrNull()?.cardId == original.cardId }
            assertEquals(notes.title, onAppThread { activeReviewFocusLabel })
            assertEquals(NavTab.Review, onAppThread { selectedTab })

            val card = onAppThread { requireNotNull(microSessionPlan).cards.single() }
            onAppThread { requestCurrentCardHint(card) }
            awaitState { activeCardHint == "Think of the characteristic polynomial." }
            onAppThread { applyLeechSplit(card, drafts, misconception) }
            awaitState {
                isMicroSessionFinished && activeCardHint == null && learningInsights?.totalCards == 3 &&
                    allCards.none { it.cardId == original.cardId }
            }
        }

        vault.open().use { reopened ->
            val replacementCards = reopened.getPageSnapshot(notes.pageId).cards
                .filter { it.cardKind == "atomic_split" }
            assertEquals(drafts.map { it.front }.toSet(), replacementCards.map { it.front }.toSet())
            assertTrue(replacementCards.all { it.misconceptionNote == misconception })
            assertTrue(reopened.listAllCards().none { it.cardId == original.cardId })
            assertEquals(3, reopened.getLearningInsights().totalCards)
            assertEquals(related.pageId, reopened.suggestInboxTargetPage(inboxId)?.pageId)
        }
    }

    @Tag("review-regression")
    @Test
    fun closingImmediatelyAfterTypingSavesTheLastDraft() = withWorkflowVault { vault ->
        val initial = vault.open()
        val page = initial.createPage("Closing a note", "study", false, emptyList(), "Before typing")
        vault.withState(initial) {
            awaitState { activePage?.meta?.pageId == page.pageId }
            onAppThread {
                onBodyMarkdownEdited("Last sentence before closing")
                dispose()
                client.flushDeltas()
            }
        }
        vault.open().use { reopened ->
            assertEquals("Last sentence before closing", reopened.getPageSnapshot(page.pageId).bodyMarkdown)
        }
    }

    @Tag("review-regression")
    @Test
    fun aSearchResponseCannotRepopulateTheResultsAfterTheUserClearsTheQuery() = withWorkflowVault { vault ->
        val initial = vault.open()
        initial.createPage("Glacier notebook", "study", false, emptyList(), "A glacier moves downhill.")
        val searchEntered = CountDownLatch(1)
        val releaseSearch = CountDownLatch(1)
        val delayed = object : SaltNoteClient by initial {
            override fun searchNotes(query: String, limit: Int): List<SearchHitDto> {
                searchEntered.countDown()
                check(releaseSearch.await(5, TimeUnit.SECONDS)) { "Test did not release the search request" }
                return initial.searchNotes(query, limit)
            }
        }

        vault.withState(delayed) {
            awaitState { activePage != null }
            try {
                onAppThread { updateSearchQuery("glacier") }
                assertTrue(searchEntered.await(5, TimeUnit.SECONDS), "Search must reach the client")
                onAppThread { updateSearchQuery("") }
            } finally {
                releaseSearch.countDown()
            }
            withTimeoutOrNull(1_000) { awaitState { searchHits.isNotEmpty() } }
            assertEquals("", onAppThread { searchQuery })
            assertTrue(onAppThread { searchHits.isEmpty() }, "A completed stale request restored cleared results")
        }
    }

    @Tag("review-regression")
    @Test
    fun failedReviewLeavesTheCardAvailableForRetry() = withWorkflowVault { vault ->
        val initial = vault.open()
        val page = initial.createPage("Review retry", "study", false, emptyList(), "Class notes")
        val cardId = initial.createFlashcard(page.pageId, null, "Question", "Answer").cardId
        val failing = object : SaltNoteClient by initial {
            override fun submitCardReview(pageId: String, cardId: String, rating: Int, durationMs: Int): FsrsCardStateDto {
                error("Injected storage failure while recording review")
            }
        }

        vault.withState(failing) {
            awaitState { activePage?.meta?.pageId == page.pageId }
            onAppThread { startMicroReviewSession(budgetSeconds = 90, rescueMode = false) }
            awaitState { microSessionPlan?.cards?.size == 1 }
            onAppThread { submitMicroCardRating(requireNotNull(microSessionPlan).cards.single(), 3) }
            awaitState { isMicroSessionFinished || snackbarMessage != null }

            assertEquals(0, initial.listAllCards().single { it.cardId == cardId }.reps)
            assertFalse(onAppThread { isMicroSessionFinished }, "A failed rating finished the session")
            assertTrue(onAppThread { snackbarMessage != null }, "The app should communicate the save failure")
        }
    }

    @Test
    fun webDavSyncSurfacesReportErrorsAndDisposingFlushesPendingTitle() = withWorkflowVault { vault ->
        val initial = vault.open()
        val page = initial.createPage("Original Title", "study", false, emptyList(), "Body")
        val erroredClient = object : SaltNoteClient by initial {
            override fun syncWebDavNow(isMetered: Boolean): SyncReportDto = SyncReportDto(
                uploadedDeltas = 1,
                errors = listOf("403 Forbidden listing remote manifests"),
            )
        }

        vault.withState(erroredClient) {
            awaitState { activePage?.meta?.pageId == page.pageId }
            onAppThread {
                updatePageTitle("Renamed Before Close")
                triggerWebDavSync()
            }
            awaitState { !isSyncingWebDav && lastSyncReport != null }
            assertEquals(AutoSyncStateKind.Error, onAppThread { autoSyncStatus.kind })
            assertTrue(onAppThread { snackbarMessage.orEmpty().contains("403 Forbidden") })
            onAppThread {
                dispose()
                client.flushDeltas()
            }
        }

        vault.open().use { reopened ->
            assertEquals("Renamed Before Close", reopened.getPageSnapshot(page.pageId).meta.title)
        }
    }
}

internal fun withWorkflowVault(test: suspend (WorkflowVault) -> Unit) {
    val directory = Files.createTempDirectory("saltnote-workflow-").toFile()
    try {
        runBlocking { test(WorkflowVault(directory)) }
    } finally {
        directory.deleteRecursively()
    }
}

internal class WorkflowVault(val directory: File) {
    private val secrets = object : SecretVault {
        override fun getSecret(keyRef: String): String? = null
        override fun putSecret(keyRef: String, secretValue: String) = Unit
        override fun deleteSecret(keyRef: String) = Unit
    }

    fun open(): SaltNoteClient = openSaltNoteClient(directory.resolve("vault").absolutePath, "Workflow tests", secrets)

    fun prepare(client: SaltNoteClient) {
        client.saveSyncPrefs(LocalSyncPrefsDto(lanAutoStart = false, autoSyncOnCapture = false, autoSyncOnEdit = false))
        client.saveRouterConfig(client.getRouterConfig().copy(uiLanguage = "en"))
    }

    suspend fun withState(
        client: SaltNoteClient = open(),
        appearanceStore: AppearanceStore = InMemoryAppearanceStore(),
        test: suspend SaltAppState.() -> Unit,
    ) {
        prepare(client)
        val state = withContext(Dispatchers.Main.immediate) {
            SaltAppState(client, "Workflow tests", appearanceStore = appearanceStore)
        }
        try {
            state.test()
        } finally {
            state.onAppThread { dispose() }?.join()
            state.awaitScopeIdle()
            runCatching { state.client.close() }
            runCatching { client.close() }
        }
    }
}

internal suspend fun <T> SaltAppState.onAppThread(block: SaltAppState.() -> T): T =
    withContext(Dispatchers.Main.immediate) { block() }

internal suspend fun SaltAppState.awaitState(condition: SaltAppState.() -> Boolean) {
    withTimeout(8_000) {
        while (!onAppThread(condition)) delay(15)
    }
}
