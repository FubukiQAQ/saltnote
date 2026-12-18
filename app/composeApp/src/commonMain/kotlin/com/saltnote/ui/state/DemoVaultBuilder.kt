package com.saltnote.ui.state

import com.saltnote.bridge.*
import com.saltnote.ui.platform.currentDayWindow
import com.saltnote.ui.platform.currentTimeZoneId
import com.saltnote.ui.platform.deleteTempFileQuietly
import com.saltnote.ui.platform.writeTempFileBytes

const val DEMO_VAULT_TAG = "saltnote-demo"

data class DemoVaultArtifacts(
    val pageId: String,
    val materialId: String,
    val goalId: String,
    val paperId: String,
    val cardIds: List<String>,
)

/**
 * Generates a compact, strictly valid 2-page PDF 1.4 handout completely offline
 * (compatible with both Android PdfRenderer and Desktop Apache PDFBox).
 */
internal fun generateDemoHandoutPdfBytes(): ByteArray {
    val page1Stream = """
        BT
        /F1 18 Tf
        54 740 Td
        (SaltNote Demo Handout - Thermodynamics Essentials) Tj
        0 -28 Td
        /F1 12 Tf
        (Page 1: First Law of Thermodynamics) Tj
        0 -20 Td
        (Internal energy change: dU = Q - W for a closed system.) Tj
        0 -18 Td
        (Isothermal ideal gas process: dU = 0, so heat absorbed equals work done.) Tj
        0 -18 Td
        (Adiabatic process: Q = 0, so dU = -W.) Tj
        ET
        0.15 0.35 0.72 RG
        2 w
        54 560 480 90 re S
        BT
        /F1 11 Tf
        72 615 Td
        (System Boundary: Heat Q enters  -->  Delta U = Q - W  -->  Work W leaves) Tj
        0 -22 Td
        (Key Exam Trap: Sign convention for W done BY system vs ON system.) Tj
        ET
    """.trimIndent()

    val page2Stream = """
        BT
        /F1 18 Tf
        54 740 Td
        (Page 2: Second Law & Carnot Efficiency) Tj
        0 -28 Td
        /F1 12 Tf
        (Carnot maximum efficiency: eta = 1 - T_cold / T_hot (Kelvin).) Tj
        0 -20 Td
        (Entropy of an isolated system never decreases: dS_total >= 0.) Tj
        0 -18 Td
        (Example: T_hot = 600 K, T_cold = 300 K => eta_max = 50%.) Tj
        ET
    """.trimIndent()

    val objects = listOf(
        "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
        "2 0 obj\n<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>\nendobj\n",
        "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 7 0 R >> >> /Contents 4 0 R >>\nendobj\n",
        "4 0 obj\n<< /Length ${page1Stream.encodeToByteArray().size} >>\nstream\n$page1Stream\nendstream\nendobj\n",
        "5 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 7 0 R >> >> /Contents 6 0 R >>\nendobj\n",
        "6 0 obj\n<< /Length ${page2Stream.encodeToByteArray().size} >>\nstream\n$page2Stream\nendstream\nendobj\n",
        "7 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
    )

    val out = StringBuilder()
    out.append("%PDF-1.4\n")
    val offsets = mutableListOf<Int>()
    for (obj in objects) {
        offsets.add(out.toString().encodeToByteArray().size)
        out.append(obj)
    }
    val xrefOffset = out.toString().encodeToByteArray().size
    out.append("xref\n0 ${objects.size + 1}\n")
    out.append("0000000000 65535 f \n")
    for (offset in offsets) {
        out.append(offset.toString().padStart(10, '0')).append(" 00000 n \n")
    }
    out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
    return out.toString().encodeToByteArray()
}

/**
 * Populates a self-contained, deletable demo study loop:
 * - 1 study note tagged `saltnote-demo`
 * - 1 imported 2-page PDF handout with diagram
 * - 3 flashcards sourced to the note
 * - 1 active study goal targeting 14 days from today
 * - 1 offline reusable Salt Exam quick quiz
 */
internal fun createDemoVaultExperience(client: SaltNoteClient): DemoVaultArtifacts {
    val d = "$"
    val body = """
        # Thermodynamics Essentials (Demo)

        > Tagged `#$DEMO_VAULT_TAG` — delete anytime from Home or Trash.

        ## First Law
        For a closed system, internal energy change satisfies ${d}\Delta U = Q - W${d}.
        - **Isothermal ideal gas**: ${d}\Delta U = 0 \Rightarrow Q = W${d}.
        - **Adiabatic process**: ${d}Q = 0 \Rightarrow \Delta U = -W${d}.

        ## Second Law & Carnot Efficiency
        Maximum efficiency between reservoirs at ${d}T_{\text{hot}}${d} and ${d}T_{\text{cold}}${d} (in Kelvin):
        ${d}${d}\eta_{\max} = 1 - \frac{T_{\text{cold}}}{T_{\text{hot}}}${d}${d}
    """.trimIndent()

    val page = client.createPage(
        title = "Thermodynamics Essentials (Demo)",
        mode = "study",
        isPrivate = false,
        tags = listOf(DEMO_VAULT_TAG, "physics"),
        initialMarkdown = body,
    )

    val pdfPath = writeTempFileBytes("saltnote_demo_", ".pdf", generateDemoHandoutPdfBytes())
    val material = try {
        client.importPageMaterialFile(
            pageId = page.pageId,
            sourceFilePath = pdfPath,
            title = "Thermodynamics Demo Handout (2p)",
            fileName = "thermodynamics_demo_handout.pdf",
            mimeType = "application/pdf",
            note = "Sample 2-page handout for reading, recall, and exam practice.",
        )
    } finally {
        deleteTempFileQuietly(pdfPath)
    }

    val card1 = client.createFlashcard(
        pageId = page.pageId,
        anchorHaloId = null,
        front = "State the First Law of Thermodynamics for a closed system (work done BY system).",
        back = "Delta U = Q - W (isothermal ideal gas: Q = W; adiabatic: Delta U = -W).",
    )
    val card2 = client.createFlashcard(
        pageId = page.pageId,
        anchorHaloId = null,
        front = "Write the Carnot maximum thermal efficiency formula and temperature unit.",
        back = "eta_max = 1 - T_cold / T_hot, where temperatures MUST be in Kelvin.",
    )
    val card3 = client.createFlashcard(
        pageId = page.pageId,
        anchorHaloId = null,
        front = "What is the Carnot efficiency for T_hot = 600 K and T_cold = 300 K?",
        back = "eta_max = 1 - 300/600 = 50%.",
    )

    val today = currentDayWindow()
    val targetWindow = currentDayWindow(dayOffset = 14)
    val goal = client.saveStudyGoal(
        StudyGoalDto(
            title = "Demo: Thermodynamics Quiz Prep",
            status = StudyGoalStatusDto.Active,
            startDate = today.localDate,
            targetDate = targetWindow.localDate,
            zoneId = currentTimeZoneId(),
            dailyMinutes = 30,
            scopes = listOf(StudyGoalScopeDto.Page(page.pageId)),
        ),
    )

    val paper = client.saveExamPaper(
        ExamPaperDto(
            title = "Demo Quick Quiz: Thermodynamics",
            timeLimitS = 300,
            items = listOf(
                ExamItemDto(
                    itemId = "demo-q1",
                    itemType = ExamItemTypeDto.SingleChoice,
                    prompt = "In an adiabatic process (Q = 0) with work W done BY a closed system, what is Delta U?",
                    options = listOf(
                        ExamOptionDto("a", "Delta U = -W"),
                        ExamOptionDto("b", "Delta U = +W"),
                        ExamOptionDto("c", "Delta U = 0"),
                    ),
                    maxPointsMilli = 20_000,
                    evidenceIds = listOf("demo-ev1"),
                ),
                ExamItemDto(
                    itemId = "demo-q2",
                    itemType = ExamItemTypeDto.FillBlank,
                    prompt = "Carnot efficiency (%) for T_hot = 600 K and T_cold = 300 K:",
                    maxPointsMilli = 20_000,
                    evidenceIds = listOf("demo-ev1"),
                    fillBlankConfig = ExamFillBlankConfigDto(numericToleranceMilli = 100),
                ),
                ExamItemDto(
                    itemId = "demo-q3",
                    itemType = ExamItemTypeDto.ShortAnswer,
                    prompt = "Explain why Carnot temperatures must be expressed in Kelvin rather than Celsius.",
                    maxPointsMilli = 20_000,
                    evidenceIds = listOf("demo-ev1"),
                ),
            ),
            keys = listOf(
                ExamKeyDto("demo-q1", correctOptionIds = listOf("a"), explanation = "From Delta U = Q - W with Q = 0, Delta U = -W."),
                ExamKeyDto("demo-q2", acceptedAnswers = listOf("50", "50%", "0.5"), explanation = "1 - 300/600 = 0.5 = 50%."),
                ExamKeyDto(
                    "demo-q3",
                    rubric = listOf(
                        ExamRubricPointDto("r1", "Absolute zero scale preserves thermodynamic ratios", 10_000),
                        ExamRubricPointDto("r2", "Celsius zero is arbitrary and causes division-by-zero / negative ratios", 10_000),
                    ),
                    explanation = "Thermodynamic efficiency relies on the absolute Kelvin temperature scale.",
                ),
            ),
            evidences = listOf(
                ExamEvidenceDto(
                    evidenceId = "demo-ev1",
                    ownerPageId = page.pageId,
                    materialId = material.materialId,
                    excerpt = "dU = Q - W; eta = 1 - T_cold / T_hot (Kelvin)",
                ),
            ),
            reusable = true,
        ),
    )

    client.flushDeltas()
    return DemoVaultArtifacts(
        pageId = page.pageId,
        materialId = material.materialId,
        goalId = goal.goalId,
        paperId = paper.paperId,
        cardIds = listOf(card1.cardId, card2.cardId, card3.cardId),
    )
}
