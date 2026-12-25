package com.saltnote.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.saltnote.bridge.StrokeSample
import com.saltnote.ui.components.CalloutKind
import com.saltnote.ui.components.CommandPaletteAction
import com.saltnote.ui.components.LanPairingCodec
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.MdBlock
import com.saltnote.ui.components.StrokeGeometry
import com.saltnote.ui.components.colorToHexString
import com.saltnote.ui.components.colorToHsv
import com.saltnote.ui.components.filterCommandPaletteItems
import com.saltnote.ui.components.learningCommandPaletteItems
import com.saltnote.ui.components.hsvToColor
import com.saltnote.ui.components.normalizeVaultImageRelPath
import com.saltnote.ui.components.parseDocumentOutlineHeadings
import com.saltnote.ui.components.parseHexColorOrNull
import com.saltnote.ui.components.parseMarkdownBlocks
import com.saltnote.ui.components.resolveAdaptiveInlineStrokeColor
import com.saltnote.ui.components.stripMathDelimiters
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.SaltV05BetaStrings
import com.saltnote.ui.i18n.SaltV4Strings
import com.saltnote.ui.i18n.resolveAiOutputLanguageCode
import com.saltnote.ui.i18n.resolveAppLanguage
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.ReadingFace
import com.saltnote.ui.theme.SaltExtendedColors
import com.saltnote.ui.theme.SaltFontFamilies
import com.saltnote.ui.theme.SaltNoteTheme
import com.saltnote.ui.theme.SaltTextStyles
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.energyForHaloPreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SaltUiComponentsTest {

    @Test
    fun v05BetaStringsCoverAllFiveLocales() {
        val locales = AppLanguage.entries.filter { it != AppLanguage.System }
        assertEquals(5, locales.size)
        val values = locales.map { stringsFor(it).v05BetaStrings }
        val fields = SaltV05BetaStrings::class.java.declaredFields.filter { it.type == String::class.java }
        assertTrue(fields.isNotEmpty())
        locales.zip(values).forEach { (locale, labels) ->
            fields.forEach { field ->
                field.isAccessible = true
                assertTrue((field.get(labels) as String).isNotBlank(), "$locale ${field.name} is blank")
            }
        }
        assertEquals(5, values.map { it.modeMaterials }.distinct().size)
        assertEquals(
            listOf("常规", "一般", "General", "一般", "일반"),
            values.map { it.settingsCategoryGeneral },
        )
        assertEquals(5, values.map { it.settingsCategoryStorageEditor }.distinct().size)
        assertEquals(5, values.map { it.settingsCategoryIntelligence }.distinct().size)
        assertEquals(5, values.map { it.autoPairDelimitersTitle }.distinct().size)
    }

    @Test
    fun parseMarkdownHandlesNewAndLegacySaltHaloCalloutsRecursively() {
        val md = """
            > [!salt-amber] 琥珀黄 · 概念扩充
            >
            > ### 核心公式
            > - 欧拉公式：${'$'}e^{i\pi} + 1 = 0${'$'}
            >
            > ${'$'}${'$'}
            > \int_0^\infty e^{-x^2} dx = \frac{\sqrt{\pi}}{2}
            > ${'$'}${'$'}

            > **Salt Halo (builtin.glacier_card)**
            >
            > ```json
            > [{"front":"${'$'}F = ma${'$'} 是什么定律？","back":"牛顿第二定律"}]
            > ```

            > **Salt Halo (builtin.mineral_ocr)**
            >
            > ```latex
            > \nabla \cdot \mathbf{E} = \frac{\rho}{\varepsilon_0}
            > ```
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md.lines())
        val callouts = blocks.filterIsInstance<MdBlock.Callout>()
        assertEquals(3, callouts.size)

        // 1. New Amber Callout recursively parsed into Heading + Bullet + MathBlock
        val amber = callouts[0]
        assertEquals(CalloutKind.SaltAmber, amber.kind)
        assertTrue(amber.children.any { it is MdBlock.Heading && it.level == 3 })
        assertTrue(amber.children.any { it is MdBlock.BulletItem })
        assertTrue(amber.children.any { it is MdBlock.MathBlock && it.latex.contains("\\frac{\\sqrt{\\pi}}{2}") })

        // 2. Legacy Glacier Callout auto-recovers JSON flashcards instead of displaying raw JSON
        val glacier = callouts[1]
        assertEquals(CalloutKind.SaltGlacier, glacier.kind)
        assertEquals("冰川蓝 · 提炼闪卡", glacier.title)
        assertEquals(1, glacier.legacyCards.size)
        assertEquals("牛顿第二定律", glacier.legacyCards[0].back)

        // 3. Legacy Mineral OCR Callout parses fenced ```latex block as MathBlock
        val mineral = callouts[2]
        assertEquals(CalloutKind.SaltMineral, mineral.kind)
        assertEquals("矿石灰 · 笔迹清洗 OCR", mineral.title)
        assertTrue(mineral.children.any { it is MdBlock.MathBlock && it.latex.contains("\\varepsilon_0") })
    }

    @Test
    fun parsesEmeraldTagsAndLegacyTutorCallouts() {
        listOf("[!salt-emerald]", "[!emerald]", "**Salt Halo (builtin.emerald_tutor)**").forEach { marker ->
            val callout = parseMarkdownBlocks(listOf("> $marker", ">", "> ### Try a smaller example"))
                .filterIsInstance<MdBlock.Callout>().single()
            assertEquals(CalloutKind.SaltEmerald, callout.kind)
            assertEquals("翡翠绿 · 苏格拉底诊断", callout.title)
            assertTrue(callout.children.single() is MdBlock.Heading)
        }
    }

    @Test
    fun v05StringsCoverAllFiveLocales() {
        AppLanguage.entries.forEach { language ->
            val s = stringsFor(language).v05Strings
            val values = listOf(
                s.haloEmeraldShort,
                s.haloEmeraldHint,
                s.calloutEmeraldTitle,
                s.socraticTutorChip,
                s.haloFollowUpPlaceholder,
                s.haloSendDesc,
                s.haloQuickNextHint,
                s.haloQuickRevealSolution,
                s.haloQuickExample,
                s.haloQuickSimplify,
                s.haloQuickQuiz,
                s.crystallizeMisconceptionCards,
                s.crystallizingCards,
                s.haloCitationsTitle,
                s.haloUserTurnLabel,
                s.activeRecallHintAction,
                s.activeRecallHintTitle,
                s.activeRecallFeynmanAction,
                s.activeRecallFeynmanPlaceholder,
                s.activeRecallFeynmanSubmit,
                s.activeRecallFeynmanScorePrefix,
                s.activeRecallAdoptRatingPrefix,
                s.activeRecallStrengths,
                s.activeRecallGaps,
                s.activeRecallTransferQuizAction,
                s.activeRecallTransferReveal,
                s.leechBadgeLabel,
                s.leechRemediateAction,
                s.leechDialogTitle,
                s.leechDiagnosisLabel,
                s.leechMnemonicLabel,
                s.leechApplySplit,
                s.leechAppliedToast,
                s.focusedReviewPrefix,
                s.clearFocusAction,
                s.masteryRadarTitle,
                s.masteryAvgRetention,
                s.masteryReviewed7d,
                s.masteryCriticalCount,
                s.masteryLeechCount,
                s.masteryEmptyHint,
                s.weakestTopicsTitle,
                s.startFocusedReview,
                s.openWeaknessBriefing,
                s.weaknessBriefingTitle,
                s.saveAsSubDocument,
                s.savedAsSubDocumentToast,
                s.relatedSparksTitle,
                s.relatedSparksEmpty,
                s.inboxSuggestedPagePrefix,
                s.inboxConsumeSuggested,
                s.cmdSocraticTutor,
                s.cmdWeaknessBriefing,
                s.cmdFocusedWeakReview,
                s.vaultGroundingTitle,
                s.vaultGroundingSubtitle,
                s.embeddingSectionTitle,
                s.embeddingProviderLabel,
                s.embeddingModelLabel,
                s.embeddingSyncAction,
                s.embeddingSyncing,
                s.embeddingSyncedToast,
                s.embeddingNoneOption,
                s.embeddingIndexedLabel,
                s.embeddingSkippedLabel,
                s.embeddingFailedLabel,
            )
            assertTrue(values.all { it.isNotBlank() }, "Missing v0.5 translation for $language")
        }
        assertEquals(5, AppLanguage.entries.map { stringsFor(it).v05Strings.cmdSocraticTutor }.distinct().size)
        assertEquals("Tutor", stringsFor(AppLanguage.En).haloEmeraldShort)
        assertEquals("诊断", stringsFor(AppLanguage.ZhCn).haloEmeraldShort)
    }

    @Test
    fun commandPaletteFindsAllThreeLearningActions() {
        val actions = learningCommandPaletteItems(stringsFor(AppLanguage.En))
        val queries = mapOf(
            "socratic tutor" to "action:socratic_tutor",
            "AI weakness briefing" to "action:weakness_briefing",
            "review weakest topic" to "action:focused_weak_review",
        )
        queries.forEach { (query, id) ->
            assertEquals(id, filterCommandPaletteItems(query, actions).single().id)
        }
    }

    @Test
    fun parseMarkdownSupportsTablesAndBracketDisplayMath() {
        val md = """
            | 符号 | 含义 |
            | --- | --- |
            | ${'$'}\alpha${'$'} | 学习率 |

            \[
            x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}
            \]
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md.lines())
        val table = blocks.filterIsInstance<MdBlock.Table>().single()
        assertEquals(listOf("符号", "含义"), table.headers)
        assertEquals(1, table.rows.size)

        val math = blocks.filterIsInstance<MdBlock.MathBlock>().single()
        assertTrue(math.latex.contains("\\sqrt{b^2 - 4ac}"))
        assertEquals("E = mc^2", stripMathDelimiters("$$ E = mc^2 $$"))
    }

    @Test
    fun strokeGeometryMaintainsUnifiedWidthAndOptimisticDto() {
        val wPenLight = StrokeGeometry.worldWidth("pen", 4f, 0.2f)
        val wPenHeavy = StrokeGeometry.worldWidth("pen", 4f, 0.9f)
        assertTrue(wPenHeavy > wPenLight)
        assertEquals(12f, StrokeGeometry.worldWidth("highlighter", 4f, 0.2f))
        assertEquals(12f, StrokeGeometry.worldWidth("highlighter", 4f, 1.0f))
        assertEquals(6f, StrokeGeometry.worldWidth("highlighter", 1.5f, 0.5f))

        val pts = listOf(
            StrokeSample(10f, 20f, 0.5f, 0),
            StrokeSample(30f, 40f, 0.8f, 4),
        )
        val dto = StrokeGeometry.buildOptimisticRenderStroke("pending-1", "pen", 0xFF191C1EL, 3f, pts)
        assertEquals("pending-1", dto.strokeId)
        assertEquals(6, dto.pointsXyp.size)
        assertTrue(dto.bbox.minX < 10f && dto.bbox.maxX > 30f)
    }

    @Test
    fun lanPairingCodecRoundtripsAndRejectsInvalidInput() {
        val uri = LanPairingCodec.encode(
            host = "192.168.1.88",
            port = 47821,
            fingerprint = "0123456789abcdef0123456789abcdef",
            deviceName = "Pixel Tablet",
            token = "aabbccddeeff00112233445566778899",
            deviceId = "01JDF8K2M9P3Q7R1S5T8V0W2X4",
        )
        assertTrue(uri.startsWith("saltnote://pair?"))
        val parsed = LanPairingCodec.parse(uri)
        assertNotNull(parsed)
        assertEquals("192.168.1.88", parsed!!.host)
        assertEquals(47821, parsed.port)
        assertEquals("0123456789abcdef0123456789abcdef", parsed.fingerprint)
        assertEquals("Pixel Tablet", parsed.deviceName)
        assertEquals("aabbccddeeff00112233445566778899", parsed.token)
        assertEquals("01JDF8K2M9P3Q7R1S5T8V0W2X4", parsed.deviceId)
        assertNull(LanPairingCodec.parse("https://example.com"))

        // Verify ZXing QR matrix generation with width=0, height=0 produces valid minimal matrix
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 0, 0, hints)
        assertTrue(matrix.width >= 21 && matrix.width == matrix.height)
    }

    @Test
    fun languageResolutionAndMinimalistStringsWork() {
        assertEquals(AppLanguage.ZhCn, resolveAppLanguage("system", "zh-CN"))
        assertEquals(AppLanguage.ZhTw, resolveAppLanguage("system", "zh-TW"))
        assertEquals(AppLanguage.ZhTw, resolveAppLanguage("system", "zh-Hant-HK"))
        assertEquals(AppLanguage.Ja, resolveAppLanguage("system", "ja-JP"))
        assertEquals(AppLanguage.Ko, resolveAppLanguage("system", "ko-KR"))
        assertEquals(AppLanguage.En, resolveAppLanguage("system", "fr-FR"))
        assertEquals(AppLanguage.En, resolveAppLanguage("en", "zh-CN"))

        assertEquals("zh-TW", resolveAiOutputLanguageCode("follow_ui", "system", "zh-TW"))
        assertEquals("ja", resolveAiOutputLanguageCode("follow_ui", "ja", "en-US"))
        assertEquals("en", resolveAiOutputLanguageCode("en", "zh-CN", "zh-CN"))

        val enStrings = stringsFor(AppLanguage.En)
        assertEquals("Settings", enStrings.settingsTitle)
        assertEquals("API Key", enStrings.apiKeyLabel)
        assertEquals("LAN Sync", enStrings.lanSyncTitle)

        val zhStrings = stringsFor(AppLanguage.ZhCn)
        assertEquals("设置", zhStrings.settingsTitle)
        assertEquals("API Key", zhStrings.apiKeyLabel)
        assertEquals("局域网同步", zhStrings.lanSyncTitle)
    }

    @Test
    fun v02LocalizedStringsCoverAllLanguages() {
        val languages = listOf(
            AppLanguage.ZhCn,
            AppLanguage.ZhTw,
            AppLanguage.En,
            AppLanguage.Ja,
            AppLanguage.Ko,
        )
        languages.forEach { lang ->
            val s = stringsFor(lang)
            val required = listOf(
                s.navInbox,
                s.hubTitle,
                s.hubMicroReviewTitle,
                s.capturePhoto,
                s.captureVoice,
                s.captureText,
                s.inboxTitle,
                s.saltTrayTitle,
                s.insertIntoPage,
                s.haloExtractPromptTitle,
                s.microSessionRescueMode,
                s.microSessionGeekSwipe,
                s.microSessionSwipeHint,
                s.microSessionCompleteTitle,
                s.slicePreviewTitle,
                s.enterFullPage,
                s.compactCanvasPreviewHint,
                s.compactMarkdownEdit,
                s.meteredNetworkWarning,
                s.unmeteredNetworkBanner,
                s.deferredAssetsPrefix,
                s.defaultAudioLabel,
                s.defaultAudioChip,
                s.saltRelayTitle,
                s.localWhisperUrlLabel,
                s.relayBadgeLabel,
                s.micPermissionPrompt,
                s.grantMicPermission,
                s.autoSyncSettingsTitle,
                s.lanAutoStartLabel,
                s.autoSyncCaptureLabel,
                s.autoSyncEditLabel,
                s.autoSyncWebdavLabel,
                s.mirrorWebdavAfterLanLabel,
                s.pairingPinLabel,
                s.refreshPinDesc,
                s.pairedDevicesLabel,
                s.noPairedDevicesHint,
                s.onlineLabel,
                s.offlineLabel,
                s.unpairAction,
                s.pairAction,
                s.enterPinDialogTitle,
                s.enterPinLabel,
                s.pairAndSyncAction,
                s.autoSyncStatusIdle,
                s.autoSyncStatusSyncing,
                s.autoSyncStatusSynced,
                s.autoSyncStatusPending,
                s.autoSyncStatusError,
                s.pairSuccessToast,
                s.pairRemovedToast,
                s.pairTokenRequiredToast,
                s.inboxThumbFallbackToast,
            )
            assertTrue(
                required.all { it.isNotBlank() },
                "All v0.2 strings must be non-blank for language $lang",
            )
        }
        assertEquals("Inbox", stringsFor(AppLanguage.En).navInbox)
        assertEquals("盐池", stringsFor(AppLanguage.ZhCn).navInbox)
        assertEquals("鹽池", stringsFor(AppLanguage.ZhTw).navInbox)
    }

    @Test
    fun markdownImageParserAndPathNormalizerHandleVaultAssetsSafely() {
        val md = """
            Intro paragraph
            ![Receipt Photo](./assets/inbox/abc123.webp "Receipt")
            Before ![Inline Clip](assets\photo%201.png) after
            ![Traversal](../secret.png)
            ![Remote](https://example.com/pic.png)
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md.lines())
        val images = blocks.filterIsInstance<MdBlock.Image>()
        assertEquals(4, images.size)
        assertEquals("Receipt Photo", images[0].alt)
        assertEquals("assets/inbox/abc123.webp", normalizeVaultImageRelPath(images[0].path))
        assertEquals("Inline Clip", images[1].alt)
        assertEquals("assets/photo 1.png", normalizeVaultImageRelPath(images[1].path))
        assertNull(normalizeVaultImageRelPath(images[2].path))
        assertNull(normalizeVaultImageRelPath(images[3].path))

        val paragraphs = blocks.filterIsInstance<MdBlock.Paragraph>()
        assertTrue(paragraphs.any { it.text == "Intro paragraph" })
        assertTrue(paragraphs.any { it.text == "Before" })
        assertTrue(paragraphs.any { it.text == "after" })

        // Empty latex fence produces no empty MathBlock; unclosed `![` before a regular link stays text
        val edgeCases = parseMarkdownBlocks(
            listOf(
                "```latex",
                "   ",
                "```",
                "Prefix ![unclosed] and [Normal Link](https://example.com)",
            ),
        )
        assertTrue(edgeCases.filterIsInstance<MdBlock.MathBlock>().isEmpty())
        assertTrue(edgeCases.filterIsInstance<MdBlock.Image>().isEmpty())
    }

    @Test
    fun customPenColorHsvAndHexRoundtripIsAccurate() {
        val parsed = parseHexColorOrNull("  #1a657a  ")
        assertNotNull(parsed)
        assertEquals("#1A657A", colorToHexString(parsed!!))

        val noHash = parseHexColorOrNull("c62828")
        assertNotNull(noHash)
        assertEquals("#C62828", colorToHexString(noHash!!))

        assertNull(parseHexColorOrNull("#GGGGGG"))
        assertNull(parseHexColorOrNull("#123"))

        val (h, s, v) = colorToHsv(parsed)
        val roundtrip = hsvToColor(h, s, v)
        assertEquals("#1A657A", colorToHexString(roundtrip))
    }

    @Test
    fun v03LocalizedStringsCoverAllLanguages() {
        val languages = listOf(
            AppLanguage.ZhCn,
            AppLanguage.ZhTw,
            AppLanguage.En,
            AppLanguage.Ja,
            AppLanguage.Ko,
        )
        languages.forEach { lang ->
            val s = stringsFor(lang)
            val required = listOf(
                s.navHome,
                s.welcomeGreetingMorning,
                s.welcomeGreetingAfternoon,
                s.welcomeGreetingEvening,
                s.welcomeSubtitle,
                s.recentNotesTitle,
                s.recentNotesEmpty,
                s.recentCardsTitle,
                s.recentCardsEmpty,
                s.newInboxTitle,
                s.newInboxEmpty,
                s.quickCaptureTitle,
                s.viewAllNotes,
                s.viewAllCards,
                s.viewAllInbox,
                s.consumeIntoRecentNote,
                s.openWorkspace,
                s.flipCardHint,
                s.toggleSidebarDesc,
                s.moreActionsDesc,
                s.largeScreenMode,
                s.exitLargeScreenMode,
                s.focusMode,
                s.exitFocusMode,
                s.collapseToolbarDesc,
                s.expandToolbarDesc,
                s.brushSettingsDesc,
                s.layoutEditOnly,
                s.layoutSplit,
                s.layoutPreviewOnly,
                s.escToExitHint,
                s.customColorTitle,
                s.customColorHint,
                s.hexColorLabel,
                s.hexInvalidError,
                s.defaultPaletteLabel,
                s.curatedPaletteLabel,
                s.recentColorsLabel,
                s.resetDefaultPalette,
                s.applyColor,
                s.defaultMainCanvasTitle,
                s.defaultMainDocTitle,
                s.newCanvas,
                s.newDocument,
                s.renameCanvas,
                s.renameDocument,
                s.deleteCanvas,
                s.deleteDocument,
                s.deleteCanvasConfirm,
                s.deleteDocumentConfirm,
                s.cannotDeleteLastCanvas,
                s.cannotDeleteLastDoc,
                s.canvasesSection,
                s.documentsSection,
                s.nameLabel,
                s.imageLoadingHint,
                s.imageSyncingFallbackHint,
                s.imageMissingHint,
                s.tapToZoomImage,
            )
            assertTrue(
                required.all { it.isNotBlank() },
                "All v0.3 strings must be non-blank for language $lang",
            )
        }
        assertEquals("Home", stringsFor(AppLanguage.En).navHome)
        assertEquals("首页", stringsFor(AppLanguage.ZhCn).navHome)
        assertEquals("首頁", stringsFor(AppLanguage.ZhTw).navHome)
    }

    @Test
    fun windowTierBreakpointsMatchAdaptiveShell() {
        assertEquals(WindowTier.Compact, resolveWindowTier(390f))
        assertEquals(WindowTier.Compact, resolveWindowTier(599f))
        assertEquals(WindowTier.Medium, resolveWindowTier(600f))
        assertEquals(WindowTier.Medium, resolveWindowTier(959f))
        assertEquals(WindowTier.Expanded, resolveWindowTier(960f))
        assertEquals(WindowTier.Expanded, resolveWindowTier(1280f))
    }

    @Test
    fun remasterLocalizedStringsCoverAllLanguages() {
        val languages = listOf(
            AppLanguage.ZhCn,
            AppLanguage.ZhTw,
            AppLanguage.En,
            AppLanguage.Ja,
            AppLanguage.Ko,
        )
        languages.forEach { lang ->
            val s = stringsFor(lang)
            val required = listOf(
                s.navTodayHub,
                s.quickCaptureSheetTitle,
                s.continueLastNote,
                s.todayPulseNotes,
                s.todayPulseInbox,
                s.todayPulseDue,
                s.commandPalettePlaceholder,
                s.commandPaletteEmpty,
                s.cmdSectionActions,
                s.cmdSectionNotes,
                s.cmdNewNote,
                s.cmdToggleDarkTheme,
                s.cmdToggleSidebar,
                s.cmdToggleSaltTray,
                s.cmdSwitchCanvasDoc,
                s.cmdTriggerSync,
                s.cmdStartMicroReview,
                s.cmdShortcutsTitle,
                s.paperStyleTitle,
                s.paperPatternDot,
                s.paperPatternGrid,
                s.paperPatternLined,
                s.paperPatternBlank,
                s.paperToneAuto,
                s.paperToneSalt,
                s.paperToneIvory,
                s.paperToneKraft,
                s.dockPositionLabel,
                s.dockTop,
                s.dockLeft,
                s.dockRight,
                s.outlineTitle,
                s.outlineEmpty,
                s.formatHeading,
                s.formatBold,
                s.formatList,
                s.formatMath,
                s.formatCode,
                s.saltHaloToolsLabel,
                s.reviewSessionSettings,
                s.searchCardsPlaceholder,
                s.shortcutsHintReview,
                s.shortcutsHintGlobal,
                s.advancedManualConnect,
                s.filterKindAll,
                s.filterKindPhoto,
                s.filterKindVoice,
                s.filterKindText,
                s.providerConfigured,
                s.providerUnconfigured,
                s.expandDetails,
                s.collapseDetails,
                s.lightThemeTitle,
            )
            assertTrue(
                required.all { it.isNotBlank() },
                "All remaster strings must be non-blank for language $lang",
            )
        }
    }

    @Test
    fun parseDocumentOutlineHeadingsIgnoresCodeFences() {
        val md = """
            # SaltNote Architecture
            Intro text
            ```kotlin
            # Not a heading inside code
            ```
            ## Dual Canvas
            ### Paper Presets
            #### Ignored level 4
        """.trimIndent()
        val headings = parseDocumentOutlineHeadings(md)
        assertEquals(3, headings.size)
        assertEquals(1, headings[0].level)
        assertEquals("SaltNote Architecture", headings[0].text)
        assertEquals(2, headings[1].level)
        assertEquals("Dual Canvas", headings[1].text)
        assertEquals(3, headings[2].level)
        assertEquals("Paper Presets", headings[2].text)
    }

    @Test
    fun filterCommandPaletteItemsSupportsMultiTermMatching() {
        val actions = listOf(
            CommandPaletteAction("a1", "New Note", "Notes", "Ctrl+N"),
            CommandPaletteAction("a2", "Toggle Dark Paper", "Settings"),
            CommandPaletteAction("n1", "Linear Algebra Lecture", "Study · #math", isNote = true),
        )
        assertEquals(3, filterCommandPaletteItems("", actions).size)
        val mathNotes = filterCommandPaletteItems("algebra math", actions)
        assertEquals(1, mathNotes.size)
        assertEquals("n1", mathNotes[0].id)
        assertTrue(filterCommandPaletteItems("nonexistent", actions).isEmpty())
    }

    @Test
    fun designLanguageV2EnergyTokensCoverPresetsAndThemes() = assertForDesignLanguageThemes { colors ->
        val expected = mapOf(
            "builtin.amber_expand" to colors.energyAmber,
            "builtin.glacier_card" to colors.energyCobalt,
            "builtin.mineral_ocr" to colors.energyMineral,
            "builtin.emerald_tutor" to colors.energyEmerald,
        )
        val actual = expected.keys.associateWith { colors.energyForHaloPreset(it) }
        assertEquals(expected, actual)
        assertEquals(4, actual.values.toSet().size)
        assertEquals(5, colors.spectrum.size)
        assertEquals(5, colors.spectrum.toSet().size)
    }

    @Test
    fun designLanguageV2EnergyLabelsMeetWcagAaContrast() = assertForDesignLanguageThemes { colors ->
        val palettes = mapOf(
            "Cobalt" to colors.energyCobalt,
            "Amber" to colors.energyAmber,
            "Emerald" to colors.energyEmerald,
            "Coral" to colors.energyCoral,
            "Mineral" to colors.energyMineral,
        )
        palettes.forEach { (name, energy) ->
            val theme = if (colors.isDark) "Dark" else "Light"
            assertEquals(1f, energy.soft.alpha, "$theme $name soft must be opaque")
            assertEquals(1f, energy.onSoft.alpha, "$theme $name onSoft must be opaque")
            val contrast = contrastRatio(energy.onSoft, energy.soft)
            assertTrue(contrast >= 4.5, "$theme $name soft/onSoft contrast is $contrast:1, expected at least 4.5:1")
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun inlineCanvasAdaptiveStrokeColorAdaptsAcrossThemes() {
        for (darkTheme in listOf(false, true)) {
            runDesktopComposeUiTest(width = 1, height = 1) {
                lateinit var scheme: ColorScheme
                setContent {
                    SaltNoteTheme(darkTheme = darkTheme) {
                        val themeScheme = MaterialTheme.colorScheme
                        SideEffect { scheme = themeScheme }
                    }
                }
                runOnIdle {
                    val theme = if (darkTheme) "Dark" else "Light"
                    val pen = resolveAdaptiveInlineStrokeColor("pen", scheme.onSurface)
                    assertEquals(scheme.onSurface, pen, "$theme pen ink")
                    val contrast = contrastRatio(pen, scheme.surfaceContainerLowest)
                    assertTrue(contrast >= 7.0, "$theme inline pen contrast is $contrast:1, expected at least 7.0:1")

                    val highlighter = resolveAdaptiveInlineStrokeColor("highlighter", scheme.onSurface)
                    assertEquals(scheme.onSurface, highlighter.copy(alpha = 1f), "$theme highlighter ink")
                    assertEquals(
                        StrokeGeometry.HIGHLIGHTER_ALPHA,
                        highlighter.alpha,
                        1f / 255f,
                        "$theme highlighter alpha",
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun saltThemeProvidesBundledFontFamiliesAndCompactInsetDefault() = runDesktopComposeUiTest(width = 1, height = 1) {
        lateinit var fonts: SaltFontFamilies
        var compactInset = Dp.Unspecified
        setContent {
            SaltNoteTheme {
                val themeFonts = SaltTheme.fonts
                val inset = LocalSaltCompactBottomBarInset.current
                SideEffect {
                    fonts = themeFonts
                    compactInset = inset
                }
            }
        }
        runOnIdle {
            assertTrue(fonts.ui is FontListFontFamily, "UI family should load bundled fonts")
            assertTrue(fonts.mono is FontListFontFamily, "Monospace family should load bundled fonts")
            assertNotEquals(fonts.ui, fonts.mono)
            assertEquals(0.dp, compactInset)
        }
    }

    @Test
    fun v4StringsCoverAllFiveLocales() {
        val locales = AppLanguage.entries.filter { it != AppLanguage.System }
        assertEquals(5, locales.size)
        val fields = SaltV4Strings::class.java.declaredFields.filter { it.type == String::class.java }
        assertTrue(fields.isNotEmpty())
        locales.forEach { locale ->
            val v4 = stringsFor(locale).v4Strings
            fields.forEach { field ->
                field.isAccessible = true
                assertTrue((field.get(v4) as String).isNotBlank(), "$locale v4Strings.${field.name} is blank")
            }
        }
        assertEquals("Today", stringsFor(AppLanguage.En).v4Strings.navToday)
        assertEquals("今日", stringsFor(AppLanguage.ZhCn).v4Strings.navToday)
    }

    @Test
    fun section04ThemeTokensMeetContrastStandards() = assertForDesignLanguageThemes { colors ->
        val theme = if (colors.isDark) "Dark" else "Light"
        val textPairs = listOf(
            "title/paper" to (colors.title to colors.paper),
            "body/paper" to (colors.body to colors.paper),
            "body/card" to (colors.body to colors.card),
            "secondary/paper" to (colors.secondary to colors.paper),
            "tertiary/nav" to (colors.tertiary to colors.nav),
            "secondary/overlay" to (colors.secondary to colors.overlay),
            "onPrimary/primary" to (colors.onPrimary to colors.primary),
            "link/paper" to (colors.link to colors.paper),
            "onSelected/selected" to (colors.onSelected to colors.selected),
            "onNote/note" to (colors.onNote to colors.note),
            "formula/paper" to (colors.formula to colors.paper),
            "success/card" to (colors.success to colors.card),
            "error/paper" to (colors.error to colors.paper),
            "againFg/againBg" to (colors.ratingAgainFg to colors.ratingAgainBg),
            "hardFg/hardBg" to (colors.ratingHardFg to colors.ratingHardBg),
            "goodFg/goodBg" to (colors.ratingGoodFg to colors.ratingGoodBg),
            "easyFg/easyBg" to (colors.ratingEasyFg to colors.ratingEasyBg),
        )
        textPairs.forEach { (label, pair) ->
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue(ratio >= 4.5, "$theme $label contrast is $ratio:1, expected >= 4.5:1")
        }

        val graphicPairs = listOf(
            "controlLine/paper" to (colors.controlLine to colors.paper),
            "curve/paper" to (colors.curve to colors.paper),
            "progressDone/track" to (colors.progressDone to colors.track),
            "link/track" to (colors.link to colors.track),
        )
        graphicPairs.forEach { (label, pair) ->
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue(ratio >= 3.0, "$theme $label contrast is $ratio:1, expected >= 3.0:1")
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun saltTextStylesSupportDesktopCompactAndReadingFaces() {
        for (compact in listOf(false, true)) {
            runDesktopComposeUiTest(width = 1, height = 1) {
                lateinit var styles: SaltTextStyles
                lateinit var face: ReadingFace
                setContent {
                    SaltNoteTheme(readingFace = ReadingFace.Serif, compactTypography = compact) {
                        val s = SaltTheme.textStyles
                        val f = SaltTheme.readingFace
                        SideEffect {
                            styles = s
                            face = f
                        }
                    }
                }
                runOnIdle {
                    assertEquals(ReadingFace.Serif, face)
                    assertEquals(styles.readingSerif, styles.activeReading(ReadingFace.Serif))
                    assertEquals(styles.reading, styles.activeReading(ReadingFace.Sans))
                    assertTrue(styles.todayTitle.fontSize.value > styles.uiBody.fontSize.value)
                    assertTrue(styles.question.fontSize.value >= 18f)
                }
            }
        }
    }

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val foregroundLuminance = foreground.luminance()
        val backgroundLuminance = background.luminance()
        return (maxOf(foregroundLuminance, backgroundLuminance) + 0.05) /
            (minOf(foregroundLuminance, backgroundLuminance) + 0.05)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun assertForDesignLanguageThemes(assertions: (SaltExtendedColors) -> Unit) {
        for (darkTheme in listOf(false, true)) {
            runDesktopComposeUiTest(width = 1, height = 1) {
                lateinit var colors: SaltExtendedColors
                setContent {
                    SaltNoteTheme(darkTheme = darkTheme) {
                        val themeColors = SaltTheme.colors
                        SideEffect { colors = themeColors }
                    }
                }
                runOnIdle {
                    assertEquals(darkTheme, colors.isDark)
                    assertions(colors)
                }
            }
        }
    }
}
