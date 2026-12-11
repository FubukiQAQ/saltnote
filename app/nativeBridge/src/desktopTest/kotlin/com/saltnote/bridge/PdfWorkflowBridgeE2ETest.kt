package com.saltnote.bridge

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PdfWorkflowBridgeE2ETest {
    @TempDir
    lateinit var directory: File

    @Test
    fun partialPdfReviewCommitAndCitationCrossUniFfi() {
        val pdf = workflowPdf(directory.resolve("lecture.pdf"))
        val source = LinkedBlockingQueue<List<Int>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.use {
                val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
                val input = request.getValue("messages").jsonArray[1].jsonObject.getValue("content").jsonPrimitive.content
                val paragraphs = Json.parseToJsonElement(input).jsonObject.getValue("paragraphs").jsonArray
                source.add(paragraphs.map { it.jsonObject.getValue("page_number").jsonPrimitive.int }.distinct())
                val id = paragraphs.first().jsonObject.getValue("paragraph_id").jsonPrimitive.content
                val draft = buildJsonObject {
                    putJsonObject("note") {
                        put("title", "Lecture notes")
                        putJsonArray("sections") {
                            add(buildJsonObject {
                                put("heading", "Principle")
                                put("body_markdown", "The concept in the source.")
                                putJsonArray("source_paragraph_ids") { add(kotlinx.serialization.json.JsonPrimitive(id)) }
                            })
                        }
                    }
                    put("cards", buildJsonArray {
                        repeat(5) { index ->
                            add(buildJsonObject {
                                put("front", "Question ${index + 1}")
                                put("back", "Answer ${index + 1}")
                                putJsonArray("source_paragraph_ids") { add(kotlinx.serialization.json.JsonPrimitive(id)) }
                            })
                        }
                    })
                }
                val reply = buildJsonObject {
                    putJsonArray("choices") {
                        add(buildJsonObject { putJsonObject("message") { put("content", draft.toString()) } })
                    }
                }.toString().encodeToByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, reply.size.toLong())
                exchange.responseBody.write(reply)
            }
        }
        server.start()
        val vault = directory.resolve("vault")
        val secrets = object : SecretVault {
            override fun getSecret(keyRef: String): String = "test-key"
            override fun putSecret(keyRef: String, secretValue: String) = Unit
            override fun deleteSecret(keyRef: String) = Unit
        }
        try {
            val (pageId, receipt, materialId) = openSaltNoteClient(vault.absolutePath, "Workflow Test", secrets).use { client ->
                val page = client.createPage("Lecture")
                val item = client.addPageMaterialLocalLink(
                    page.pageId, fileName = pdf.name, fileExt = "pdf", fileSizeBytes = pdf.length(),
                    localUriOrPath = pdf.absolutePath,
                )
                client.saveRouterConfig(client.getRouterConfig().copy(
                    defaultTextProvider = "mock",
                    providers = listOf(ProviderConfigDto("mock", "Mock", "open_ai_compatible",
                        "http://127.0.0.1:${server.address.port}/v1", "mock-model", "vault://mock")),
                ))

                assertEquals(listOf("pdf.source", "pdf.extract", "study.draft"), client.listWorkflowNodeTypes().map { it.nodeType })
                val builtin = client.listWorkflowTemplates().first()
                client.validateWorkflow(builtin)
                val template = client.saveWorkflowTemplate(builtin.copy(name = "My lecture"))
                assertFalse(template.isBuiltin)
                assertEquals(2u, client.saveWorkflowTemplate(template).revision)
                assertTrue(client.listWorkflowTemplates().any { it.templateId == template.templateId })

                val events = LinkedBlockingQueue<Triple<String, String, String>>()
                val listener = WorkflowProgressListener { id, step, status -> events.add(Triple(id, step, status)) }
                val runId = client.startPdfWorkflow(StartPdfWorkflowRequest(item.materialId, templateId = template.templateId), listener = listener)
                fun awaitStatus(status: String): WorkflowRun {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                    while (System.nanoTime() < deadline) {
                        val event = events.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        assertEquals(runId, event.first)
                        assertTrue(event.second.isNotBlank())
                        if (event.third == status) return client.getWorkflowRun(runId)
                        assertTrue(event.third in setOf("extracting", "generating"), client.getWorkflowRun(runId).errorMessage)
                    }
                    error("No $status callback. Current run: ${client.getWorkflowRun(runId)}")
                }

                val partial = awaitStatus("awaiting_partial_confirmation")
                assertEquals(WorkflowRunStatus.AwaitingPartialConfirmation, partial.status)
                assertEquals(listOf(0), partial.warningPages?.failedPageIndices)
                assertTrue(source.isEmpty())
                assertEquals(PdfPageStatus.NoTextLayer, client.getWorkflowExtractedPages(runId).first().status)
                client.confirmPartialExtraction(runId, listOf(1, 2, 3), listener)
                val generated = awaitStatus("ready_for_review")
                assertEquals(listOf(2, 3, 4), source.poll(1, TimeUnit.SECONDS))
                assertEquals(5, generated.draftBundle?.cards?.size)
                client.retryWorkflowGeneration(runId, GenerationOverride(providerId = "mock"), listener)
                val retried = awaitStatus("ready_for_review")
                assertEquals(listOf(2, 3, 4), source.poll(1, TimeUnit.SECONDS))
                assertTrue(retried.draftRevision > generated.draftRevision)
                assertEquals(runId, client.listWorkflowRuns(item.materialId).single().runId)

                val updated = client.updateWorkflowReview(runId, retried.draftRevision, WorkflowReviewUpdate(
                    sections = listOf(SectionReviewEdit(0, bodyMarkdown = "Heliolattice study principle")),
                    cards = listOf(CardReviewEdit(0, front = "Edited question"), CardReviewEdit(3, selected = false), CardReviewEdit(4, selected = false)),
                ))
                val conflict = assertThrows(WorkflowException::class.java) {
                    client.commitWorkflowReview(runId, retried.draftRevision)
                }
                assertEquals("conflict", conflict.code)
                val result = client.commitWorkflowReview(runId, updated.draftRevision)
                assertFalse(result.indexRefreshPending, result.indexRefreshError)
                assertEquals(result.receipt, client.commitWorkflowReview(runId, updated.draftRevision).receipt)
                assertEquals(3, result.receipt.cardIds.size)
                assertTrue(client.searchNotes("Heliolattice").any { it.pageId == page.pageId })
                val summary = client.getCardMaterialSources(page.pageId, result.receipt.cardIds.first()).single()
                val resolved = client.resolveMaterialSource(item.materialId, summary.refId)
                assertEquals(MaterialSourceStatus.Ready, resolved.status)
                assertEquals(1, resolved.pageIndex)
                assertEquals(summary.paragraphId, resolved.paragraphId)
                assertEquals(summary.paragraphId, client.extractMaterialPdfPage(item.materialId, null, 1).paragraphs.first().paragraphId)
                assertTrue(resolved.paragraphs.any { it.paragraphId == summary.paragraphId })
                val session = kotlinx.coroutines.runBlocking { client.buildMicroReviewSession(rescueMode = false) }
                assertTrue(session.cards.any { it.cardId == result.receipt.cardIds.first() &&
                    it.materialId == item.materialId && it.materialSourceRefId == summary.refId && it.materialPageIndex == 1 })
                client.deleteWorkflowTemplate(template.templateId)
                assertFalse(client.listWorkflowTemplates().any { it.templateId == template.templateId })
                assertEquals(0uL, client.cleanupWorkflowCache(maxCacheBytes = 0uL).remainingBytes)
                Triple(page.pageId, result.receipt, item.materialId)
            }
            openSaltNoteClient(vault.absolutePath, "Workflow Test", secrets).use { reopened ->
                val snapshot = reopened.getPageSnapshot(pageId)
                assertEquals(listOf(receipt.docId), snapshot.documents.filter { it.docId != "main" }.map { it.docId })
                assertEquals(receipt.cardIds.toSet(), reopened.listDueCards().map { it.cardId }.toSet())
                assertEquals("Edited question", snapshot.cards.single { it.cardId == receipt.cardIds.first() }.front)
                val ref = reopened.getCardMaterialSources(pageId, receipt.cardIds.first()).single()
                pdf.appendText("% New version\n")
                assertEquals(MaterialSourceStatus.VersionChanged, reopened.resolveMaterialSource(materialId, ref.refId).status)
                assertTrue(pdf.delete())
                val missing = reopened.resolveMaterialSource(materialId, ref.refId)
                assertEquals(MaterialSourceStatus.MissingFile, missing.status)
                assertEquals(ref.excerpt, missing.excerpt)
                assertNotNull(missing.pageIndex)
                reopened.discardWorkflowRun(receipt.runId)
                assertTrue(reopened.listWorkflowRuns(materialId).isEmpty())
            }
        } finally {
            server.stop(0)
        }
    }

    private fun workflowPdf(file: File): File {
        val objects = mutableListOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [4 0 R 6 0 R 8 0 R 10 0 R] /Count 4 >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        )
        for (index in 0..3) {
            val streamId = objects.size + 2
            val stream = if (index == 0) "" else "BT /F1 14 Tf 40 700 Td (Lecture source for page ${index + 1}.) Tj ET\n"
            objects += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents $streamId 0 R >>"
            objects += "<< /Length ${stream.length} >>\nstream\n${stream}endstream"
        }
        val pdf = StringBuilder("%PDF-1.4\n")
        val offsets = objects.mapIndexed { index, value ->
            val offset = pdf.length
            pdf.append("${index + 1} 0 obj\n$value\nendobj\n")
            offset
        }
        val crossReference = pdf.length
        pdf.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { pdf.append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
        pdf.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$crossReference\n%%EOF\n")
        file.writeText(pdf.toString())
        return file
    }
}
