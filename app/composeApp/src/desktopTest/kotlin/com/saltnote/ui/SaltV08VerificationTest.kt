package com.saltnote.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.SecretVault
import com.saltnote.bridge.openSaltNoteClient
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV08BetaStrings
import com.saltnote.ui.i18n.SaltV08RecallStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.CachedPdfRenderSession
import com.saltnote.ui.platform.openPdfRenderSession
import com.saltnote.ui.screens.SettingsScreen
import com.saltnote.ui.screens.SyncScreen
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltNoteTheme
import com.sun.management.UnixOperatingSystemMXBean
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import androidx.compose.runtime.CompositionLocalProvider
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files

@OptIn(ExperimentalTestApi::class)
class SaltV08VerificationTest {
    private class DummySecretVault : SecretVault {
        override fun getSecret(keyRef: String): String? = null
        override fun putSecret(keyRef: String, secretValue: String) = Unit
        override fun deleteSecret(keyRef: String) = Unit
    }

    @Test
    fun v08StringsCompleteAcrossAllFiveLanguages() {
        val locales = listOf(
            AppLanguage.ZhCn,
            AppLanguage.ZhTw,
            AppLanguage.En,
            AppLanguage.Ja,
            AppLanguage.Ko,
        )
        val enV08 = stringsFor(AppLanguage.En).v08BetaStrings
        val enRecall = enV08.recall

        val v08StringGetters = SaltV08BetaStrings::class.java.declaredMethods
            .filter { it.parameterCount == 0 && it.returnType == String::class.java && it.name.startsWith("get") }
        val recallStringGetters = SaltV08RecallStrings::class.java.declaredMethods
            .filter { it.parameterCount == 0 && it.returnType == String::class.java && it.name.startsWith("get") }
        assertTrue(v08StringGetters.size >= 100, "Expected v0.8 string getters, found ${v08StringGetters.size}")
        assertTrue(recallStringGetters.size >= 70, "Expected v0.8 recall string getters, found ${recallStringGetters.size}")

        for (lang in locales) {
            val v08 = stringsFor(lang).v08BetaStrings
            val recall = v08.recall
            var localizedDiffs = 0
            for (m in v08StringGetters) {
                val value = m.invoke(v08) as String
                assertTrue(value.isNotBlank(), "${lang.code} SaltV08BetaStrings.${m.name} must not be blank")
                if (lang != AppLanguage.En && value != (m.invoke(enV08) as String)) {
                    localizedDiffs++
                }
            }
            for (m in recallStringGetters) {
                val value = m.invoke(recall) as String
                assertTrue(value.isNotBlank(), "${lang.code} SaltV08RecallStrings.${m.name} must not be blank")
                if (lang != AppLanguage.En && value != (m.invoke(enRecall) as String)) {
                    localizedDiffs++
                }
            }
            if (lang != AppLanguage.En) {
                assertTrue(
                    localizedDiffs >= 120,
                    "${lang.code} must be genuinely localized, got only $localizedDiffs differing strings",
                )
            }
        }
    }

    @Test
    fun markdownExportStudyNoticeDisplayedInSettingsAndSync() {
        val dir = Files.createTempDirectory("saltnote-v08-export-notice-").toFile()
        val client = openSaltNoteClient(File(dir, "vault").absolutePath, "ExportNoticeTest", DummySecretVault())
        try {
            val state = SaltAppState(client, "ExportNoticeTest")
            val strings = stringsFor(AppLanguage.En)
            val labels = strings.v05BetaStrings
            val notice = strings.v08BetaStrings.markdownExportStudyNotice

            runDesktopComposeUiTest(width = 1100, height = 820) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme { SettingsScreen(state = state, isCompact = false) }
                    }
                }
                onNode(hasText(labels.settingsCategoryStorageEditor) and hasClickAction())
                    .performScrollTo()
                    .performClick()
                onNodeWithText(notice).performScrollTo().assertIsDisplayed()
            }

            runDesktopComposeUiTest(width = 1100, height = 820) {
                setContent {
                    CompositionLocalProvider(LocalSaltStrings provides strings) {
                        SaltNoteTheme { SyncScreen(state = state) }
                    }
                }
                onNodeWithText(notice).performScrollTo().assertIsDisplayed()
            }
            state.dispose()
        } finally {
            client.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun pdfRender300PageColdOpen100TurnsPrefetchBudgetAndCleanup() {
        runBlocking {
            val dir = Files.createTempDirectory("saltnote-v08-pdf-bench-").toFile()
            val vaultDir = File(dir, "vault")
            val pdfFile = File(dir, "textbook_300p.pdf")
            write300PageTextbookPdf(pdfFile)

            val client = openSaltNoteClient(vaultDir.absolutePath, "DesktopBench", DummySecretVault())
            try {
                val page = client.createPage("300p Benchmark")
                val material = client.importPageMaterialFile(page.pageId, pdfFile.absolutePath, "Networks 300p")

                // 1. Cold open (Rust openPdfReader + PDFBox openPdfRenderSession + page 0 bitmap render + page 0 text)
                val coldMs = mutableListOf<Double>()
                repeat(5) {
                    val startNs = System.nanoTime()
                    val session = client.openPdfReader(material.materialId)
                    val renderer = openPdfRenderSession(session.renderPath)
                    assertNotNull(renderer)
                    try {
                        val bmp = renderer!!.renderPage(0, 1000)
                        assertNotNull(bmp)
                        assertTrue(bmp!!.byteCount > 0)
                        val text = client.readPdfPage(session.sessionId, 0)
                        assertTrue(text.pageText.paragraphs.isNotEmpty())
                    } finally {
                        renderer!!.close()
                        client.closePdfReader(session.sessionId)
                    }
                    coldMs += (System.nanoTime() - startNs) / 1_000_000.0
                }

                val osBean = ManagementFactory.getOperatingSystemMXBean() as? UnixOperatingSystemMXBean
                val fdBefore = osBean?.openFileDescriptorCount ?: -1L

                // 2. 100 consecutive page turns measuring prefetch miss vs prefetch hit + 64 MiB cache budget
                val session = client.openPdfReader(material.materialId)
                val renderer = openPdfRenderSession(session.renderPath)
                assertNotNull(renderer)
                val cachedSession = renderer as CachedPdfRenderSession
                val prefetchMissMs = mutableListOf<Double>()
                val prefetchHitMs = mutableListOf<Double>()
                var peakCacheBytes = 0L

                try {
                    renderer.setVisiblePage(0)
                    assertNotNull(renderer.renderPage(0, 1000))
                    assertNotNull(renderer.renderPage(1, 1000))

                    for (p in 1..100) {
                        renderer.setVisiblePage(p)
                        val hitStart = System.nanoTime()
                        val hitPage = renderer.renderPage(p, 1000)
                        prefetchHitMs += (System.nanoTime() - hitStart) / 1_000_000.0
                        assertNotNull(hitPage)
                        assertTrue(hitPage!!.byteCount > 0)

                        val missStart = System.nanoTime()
                        val nextPage = renderer.renderPage(p + 1, 1000)
                        prefetchMissMs += (System.nanoTime() - missStart) / 1_000_000.0
                        assertNotNull(nextPage)
                        assertTrue(nextPage!!.byteCount > 0)

                        val curBytes = cachedSession.cachedByteCount()
                        if (curBytes > peakCacheBytes) peakCacheBytes = curBytes
                        assertTrue(
                            curBytes <= 64L * 1024 * 1024,
                            "Desktop PDF bitmap cache exceeded 64 MiB budget: $curBytes",
                        )
                    }
                } finally {
                    renderer.close()
                    client.closePdfReader(session.sessionId)
                }

                val fdAfter = osBean?.openFileDescriptorCount ?: -1L
                val fdDelta = if (fdBefore >= 0 && fdAfter >= 0) fdAfter - fdBefore else 0L

                val snapDir = File(vaultDir, ".saltnote/local/reader_snapshots")
                val leftoverPayloads = snapDir.walkTopDown()
                    .filter { it.isFile && it.name != ".lock" }
                    .count()
                assertEquals(0, leftoverPayloads, "Reader snapshots must be reclaimed after close")

                val coldP50 = percentile(coldMs, 0.50)
                val coldP95 = percentile(coldMs, 0.95)
                val hitP50 = percentile(prefetchHitMs, 0.50)
                val hitP95 = percentile(prefetchHitMs, 0.95)
                val missP50 = percentile(prefetchMissMs, 0.50)
                val missP95 = percentile(prefetchMissMs, 0.95)

                println(
                    "[v0.8-desktop-pdf-bench] 300p PDF (${pdfFile.length() / 1024} KiB): " +
                        "cold_open P50=${"%.1f".format(coldP50)}ms P95=${"%.1f".format(coldP95)}ms; " +
                        "100_turns prefetch_hit P50=${"%.3f".format(hitP50)}ms P95=${"%.3f".format(hitP95)}ms; " +
                        "prefetch_miss P50=${"%.1f".format(missP50)}ms P95=${"%.1f".format(missP95)}ms; " +
                        "peak_cache=${"%.2f".format(peakCacheBytes / (1024.0 * 1024.0))} MiB (limit 64 MiB); " +
                        "fd_delta=$fdDelta; leftover_snapshots=$leftoverPayloads",
                )

                assertTrue(coldP95 <= 3_000.0, "Cold open P95 exceeded 3000 ms: $coldP95")
                assertTrue(hitP95 <= 150.0, "Prefetch hit P95 exceeded 150 ms: $hitP95")
                assertTrue(fdDelta <= 16L, "Possible file descriptor leak after 100 page turns: delta=$fdDelta")
            } finally {
                client.close()
                dir.deleteRecursively()
            }
        }
    }

    private fun write300PageTextbookPdf(out: File) {
        PDDocument().use { doc ->
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            for (idx in 0 until 300) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(font, 11f)
                    cs.newLineAtOffset(54f, 730f)
                    cs.showText("Chapter ${(idx / 30) + 1} - Page ${idx + 1}: Transport Layer Reliability & Flow Control")
                    cs.newLineAtOffset(0f, -20f)
                    cs.showText("Sliding window sender advances on cumulative ACK and retransmits after timeout or 3 dup ACKs.")
                    cs.newLineAtOffset(0f, -20f)
                    cs.showText("Congestion control adjusts cwnd and ssthresh between slow start and congestion avoidance.")
                    cs.endText()
                }
            }
            doc.save(out)
        }
    }

    private fun percentile(values: List<Double>, p: Double): Double {
        val sorted = values.sorted()
        val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }
}
