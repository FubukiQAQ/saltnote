package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.platform.isMacOsPlatform
import com.saltnote.ui.state.EditorViewMode
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.theme.AppearanceMode
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltExtendedColors
import com.saltnote.ui.theme.SaltTheme

data class CommandPaletteAction(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val shortcut: String? = null,
    val isNote: Boolean = false,
)

internal fun filterCommandPaletteItems(
    query: String,
    actions: List<CommandPaletteAction>,
): List<CommandPaletteAction> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return actions
    val terms = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return actions.filter { item ->
        val haystack = "${item.title} ${item.subtitle}".lowercase()
        terms.all { term -> haystack.contains(term) }
    }
}

internal fun learningCommandPaletteItems(strings: SaltStrings): List<CommandPaletteAction> = listOf(
    CommandPaletteAction("action:socratic_tutor", strings.cmdSocraticTutor, strings.navNotes),
    CommandPaletteAction("action:weakness_briefing", strings.cmdWeaknessBriefing, strings.masteryRadarTitle),
    CommandPaletteAction("action:focused_weak_review", strings.cmdFocusedWeakReview, strings.navReview),
)

@Composable
fun SaltCommandPaletteDialog(
    state: SaltAppState,
    onNewNote: () -> Unit,
    onDismiss: () -> Unit,
    windowWidthDp: Float = 1280f,
    windowTier: WindowTier = WindowTier.Expanded,
    isCompact: Boolean = false,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val labels = strings.v05BetaStrings
    var query by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableStateOf(0) }
    val focusRequester = remember { FocusRequester() }

    val pages = state.pages.toList()
    val materials = state.allMaterials.toList()
    val dueCount = state.dueCards.size
    val modPrefix = if (isMacOsPlatform()) "⌘" else "Ctrl+"
    val v4 = strings.v4Strings
    val isDarkResolved = state.resolveDarkTheme()
    val appearanceMode = state.appearancePrefs.mode
    val baseActions = remember(strings, pages, materials, dueCount, isDarkResolved, appearanceMode, modPrefix) {
        buildList {
            add(CommandPaletteAction("action:new_note", strings.cmdNewNote, strings.navNotes, "${modPrefix}N"))
            add(
                CommandPaletteAction(
                    id = "action:toggle_theme",
                    title = strings.cmdToggleDarkTheme,
                    subtitle = if (isDarkResolved) v4.appearanceSwitchToLight else v4.appearanceSwitchToDark,
                ),
            )
            if (appearanceMode != AppearanceMode.System) {
                add(
                    CommandPaletteAction(
                        id = "action:reset_theme_system",
                        title = v4.appearanceResetToSystem,
                        subtitle = v4.appearanceModeTitle,
                    ),
                )
            }
            add(CommandPaletteAction("action:toggle_mode", strings.cmdSwitchCanvasDoc, strings.navNotes, "${modPrefix}E"))
            add(CommandPaletteAction("action:open_materials", labels.cmdOpenMaterials, strings.navNotes))
            add(CommandPaletteAction("action:add_material", labels.cmdAddMaterial, labels.modeMaterials))
            add(CommandPaletteAction("action:toggle_nav", strings.toggleSidebarDesc, v4.navToday, "${modPrefix}B"))
            add(CommandPaletteAction("action:toggle_sidebar", strings.cmdToggleSidebar, strings.navNotes, "${modPrefix}\\"))
            add(CommandPaletteAction("action:toggle_tray", strings.cmdToggleSaltTray, strings.saltTrayTitle, "${modPrefix}Shift+I"))
            add(CommandPaletteAction("action:start_review", strings.cmdStartMicroReview, "$dueCount ${strings.todayPulseDue}", "${modPrefix}3"))
            addAll(learningCommandPaletteItems(strings))
            val rel = strings.v10RcStrings.release
            add(CommandPaletteAction("action:study_goal", rel.cmdStudyGoalTitle, strings.v10RcStrings.plan.todayPlanTitle))
            add(CommandPaletteAction("action:start_exam", rel.cmdStartExamTitle, strings.v10RcStrings.exam.examWorkspaceTitle))
            add(CommandPaletteAction("action:mistakes_book", rel.cmdMistakesTitle, strings.v10RcStrings.exam.mistakesBookTitle))
            add(CommandPaletteAction("action:trash", rel.cmdTrashTitle, strings.v10RcStrings.recovery.trashTitle))
            add(CommandPaletteAction("action:version_history", rel.cmdVersionHistoryTitle, strings.v10RcStrings.recovery.versionHistoryTitle))
            add(CommandPaletteAction("action:full_backup", rel.cmdFullBackupTitle, strings.v10RcStrings.recovery.fullBackupSectionTitle))
            add(CommandPaletteAction("action:restore_backup", rel.cmdRestoreBackupTitle, strings.v10RcStrings.recovery.recoveryWizardTitle))
            add(CommandPaletteAction("action:vault_check", rel.cmdVaultCheckTitle, strings.v10RcStrings.recovery.vaultCheckTitle))
            add(CommandPaletteAction("action:sync_now", strings.cmdTriggerSync, strings.syncTitle))
            add(CommandPaletteAction("nav:home", v4.navToday, "", "${modPrefix}1"))
            add(CommandPaletteAction("nav:notes", strings.navNotes, "", "${modPrefix}2"))
            add(CommandPaletteAction("nav:hub", strings.navInbox, "", "${modPrefix}4"))
            add(CommandPaletteAction("nav:sync", strings.navSync))
            add(CommandPaletteAction("nav:settings", strings.navSettings))
            add(CommandPaletteAction("action:shortcuts", strings.cmdShortcutsTitle, "", "${modPrefix}/"))

            pages.forEach { page ->
                val title = page.meta.title.ifBlank {
                    if (page.meta.mode == "journal") strings.journalCanvas else strings.studyNote
                }
                val tags = page.meta.tags.take(3).joinToString(" ") { "#$it" }
                val sub = listOf(
                    if (page.meta.mode == "journal") strings.filterJournal else strings.filterStudy,
                    tags,
                ).filter { it.isNotBlank() }.joinToString(" · ")
                add(
                    CommandPaletteAction(
                        id = "note:${page.meta.pageId}",
                        title = title,
                        subtitle = sub,
                        isNote = true,
                    ),
                )
            }
            materials.forEach { item ->
                val material = item.material
                add(
                    CommandPaletteAction(
                        id = "material:${material.materialId}",
                        title = material.displayTitle(),
                        subtitle = listOf(
                            if (material.kind == "pdf") strings.v08BetaStrings.openReader else "",
                            item.pageTitle, material.fileName,
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                    ),
                )
            }
        }
    }

    val filtered = remember(query, baseActions) {
        filterCommandPaletteItems(query, baseActions)
    }

    LaunchedEffect(filtered.size) {
        if (selectedIndex >= filtered.size) {
            selectedIndex = (filtered.size - 1).coerceAtLeast(0)
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
    }

    fun executeAction(action: CommandPaletteAction) {
        onDismiss()
        when {
            action.id == "action:new_note" -> onNewNote()
            action.id == "action:toggle_theme" -> state.toggleAppearance()
            action.id == "action:reset_theme_system" -> state.resetAppearanceToSystem()
            action.id == "action:toggle_mode" -> {
                state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                state.selectEditorMode(if (state.editorMode == EditorViewMode.Canvas) {
                    EditorViewMode.Document
                } else {
                    EditorViewMode.Canvas
                })
            }
            action.id == "action:open_materials" -> {
                state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                state.selectEditorMode(EditorViewMode.Materials)
            }
            action.id == "action:add_material" -> {
                state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                state.selectEditorMode(EditorViewMode.Materials)
                if (state.activePage == null) state.notifyMessage(strings.recentNotesEmpty)
                else state.addMaterialToActivePage()
            }
            action.id == "action:toggle_nav" -> {
                state.toggleGlobalSidebar(windowWidthDp)
            }
            action.id == "action:toggle_sidebar" -> {
                state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                state.toggleVaultSidebarInNotes(isMedium = windowTier == WindowTier.Medium)
            }
            action.id == "action:toggle_tray" -> {
                state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                state.toggleSaltTrayInNotes(isMedium = windowTier == WindowTier.Medium)
            }
            action.id == "action:start_review" -> {
                state.navigateToTab(NavTab.Review, isCompact = isCompact)
                state.startMicroReviewSession(budgetSeconds = state.microSessionBudgetSecs)
            }
            action.id == "action:socratic_tutor" -> {
                if (state.activePage == null) {
                    state.notifyMessage(strings.recentNotesEmpty)
                } else {
                    state.navigateToTab(NavTab.Notes, isCompact = isCompact)
                    when (state.editorMode) {
                        EditorViewMode.Canvas -> state.selectTool("halo_emerald")
                        EditorViewMode.Document, EditorViewMode.Materials -> {
                            state.selectEditorMode(EditorViewMode.Document)
                            val payload = resolveDocumentTextHaloPayload(
                                TextFieldValue(state.editableBody, state.activeDocumentSelection),
                            )
                            state.triggerTextHalo("builtin.emerald_tutor", payload.selectedText, payload.anchorOffset)
                        }
                    }
                }
            }
            action.id == "action:weakness_briefing" ->
                state.startWeaknessBriefing("global", "", strings.weaknessBriefingTitle)
            action.id == "action:focused_weak_review" -> {
                val insights = state.learningInsights
                val topic = (insights?.weakestPages.orEmpty() + insights?.weakestTags.orEmpty())
                    .filter { it.dueCount > 0 }
                    .minByOrNull { it.avgRetrievability }
                if (topic == null) {
                    state.notifyMessage(strings.hubNoCardsDue)
                } else {
                    state.startFocusedMicroReview(topic.pageId, topic.key.takeIf { topic.isTag }, topic.label)
                }
            }
            action.id == "action:study_goal" -> {
                state.editingGoalDraft = null
                state.showGoalEditorDialog = true
            }
            action.id == "action:start_exam" -> state.openExamWorkspace(com.saltnote.bridge.ExamModeDto.QuickQuiz)
            action.id == "action:mistakes_book" -> state.openMistakesViewer()
            action.id == "action:trash" -> state.openTrashViewer()
            action.id == "action:version_history" -> state.openVersionHistoryForActivePage()
            action.id == "action:full_backup" -> state.showFullBackupDialog = true
            action.id == "action:restore_backup" -> state.showRecoveryWizardDialog = true
            action.id == "action:vault_check" -> {
                state.maintenanceState.runVaultCheck(com.saltnote.bridge.VaultCheckScopeDto.Quick)
                state.showVaultCheckDialog = true
            }
            action.id == "action:sync_now" -> state.triggerManualAutoSync()
            action.id == "action:shortcuts" -> state.showShortcutCheatsheet = true
            action.id == "nav:home" -> state.navigateToTab(NavTab.Home, isCompact = isCompact)
            action.id == "nav:notes" -> state.navigateToTab(NavTab.Notes, isCompact = isCompact)
            action.id == "nav:hub" -> state.navigateToTab(NavTab.Hub, isCompact = isCompact)
            action.id == "nav:sync" -> state.navigateToTab(NavTab.Sync, isCompact = isCompact)
            action.id == "nav:settings" -> state.openSettings(showCategoryListOnSinglePane = true)
            action.id.startsWith("material:") -> state.openMaterialById(action.id.removePrefix("material:"))
            action.id.startsWith("note:") -> {
                val pageId = action.id.removePrefix("note:")
                state.openPage(pageId = pageId, switchToNotesTab = true)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 48.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            SaltEnergySurface(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.Escape -> {
                                onDismiss()
                                true
                            }
                            Key.DirectionDown -> {
                                if (filtered.isNotEmpty()) {
                                    selectedIndex = (selectedIndex + 1) % filtered.size
                                }
                                true
                            }
                            Key.DirectionUp -> {
                                if (filtered.isNotEmpty()) {
                                    selectedIndex = (selectedIndex - 1 + filtered.size) % filtered.size
                                }
                                true
                            }
                            Key.Enter -> {
                                filtered.getOrNull(selectedIndex)?.let(::executeAction)
                                true
                            }
                            else -> false
                        }
                    },
                energy = null,
                isEnergized = query.isNotBlank(),
                isHighlighted = true,
                shape = SaltContours.Dialog,
                containerColor = colors.floatingChromeBg,
                shadowElevation = 14.dp,
                showTopAura = true,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SaltCrystalLogo(size = 22.dp)
                        Box(modifier = Modifier.weight(1f)) {
                            if (query.isEmpty()) {
                                Text(
                                    text = strings.commandPalettePlaceholder,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = {
                                    query = it
                                    selectedIndex = 0
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                            )
                        }
                        SaltKeycapHint(keys = "Esc")
                    }
                    SaltHairlineDivider()

                    if (filtered.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.commandPaletteEmpty,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 380.dp)
                                .padding(vertical = 6.dp),
                        ) {
                            itemsIndexed(filtered, key = { _, item -> item.id }) { idx, item ->
                                val selected = idx == selectedIndex
                                val energy = colors.commandActionEnergy(item)
                                SaltCompactSurface(
                                    onClick = { executeAction(item) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                    shape = SaltContours.Chip,
                                    color = if (selected) energy.soft else Color.Transparent,
                                    contentColor = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurface,
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        SaltFacetIcon(
                                            icon = commandActionIcon(item),
                                            energy = energy,
                                            containerSize = 30.dp,
                                            iconSize = 16.dp,
                                            active = selected,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (item.subtitle.isNotBlank()) {
                                                Text(
                                                    text = item.subtitle,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        item.shortcut?.let { SaltKeycapHint(keys = it) }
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

private fun SaltExtendedColors.commandActionEnergy(item: CommandPaletteAction): SaltEnergyPair = when {
    item.id.startsWith("material:") -> energyAmber
    else -> when (item.id) {
        "action:open_materials", "action:add_material", "action:toggle_tray", "nav:hub" -> energyAmber
        "action:socratic_tutor", "action:weakness_briefing", "action:start_review", "action:focused_weak_review" -> energyEmerald
        "action:toggle_theme", "action:reset_theme_system", "action:shortcuts", "action:toggle_nav", "nav:settings" -> energyMineral
        else -> energyCobalt
    }
}

private fun commandActionIcon(item: CommandPaletteAction): ImageVector = when {
    item.isNote -> Icons.Rounded.Description
    item.id == "action:new_note" || item.id == "action:add_material" -> Icons.Rounded.Add
    item.id == "action:open_materials" || item.id.startsWith("material:") -> Icons.Rounded.FolderOpen
    item.id == "action:toggle_theme" || item.id == "action:reset_theme_system" -> Icons.Rounded.DarkMode
    item.id == "action:toggle_mode" -> Icons.Rounded.SwapHoriz
    item.id == "action:toggle_sidebar" || item.id == "action:toggle_tray" -> Icons.AutoMirrored.Rounded.ViewSidebar
    item.id == "action:socratic_tutor" -> Icons.Rounded.Psychology
    item.id == "action:weakness_briefing" -> Icons.Rounded.Insights
    item.id == "action:start_review" || item.id == "action:focused_weak_review" -> Icons.Rounded.Bolt
    item.id == "action:sync_now" || item.id == "nav:sync" -> Icons.Rounded.CloudSync
    item.id == "action:shortcuts" -> Icons.Rounded.Keyboard
    item.id == "nav:home" -> Icons.Rounded.AutoStories
    item.id == "nav:notes" -> Icons.Rounded.Draw
    item.id == "nav:hub" -> Icons.Rounded.Inbox
    item.id == "nav:settings" -> Icons.Rounded.Settings
    else -> Icons.Rounded.Style
}

@Composable
fun SaltShortcutCheatsheetDialog(
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth()
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            shape = SaltContours.Dialog,
            color = colors.floatingChromeBg,
            border = BorderStroke(1.dp, colors.floatingChromeBorder),
            shadowElevation = 10.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SaltFacetIcon(Icons.Rounded.Keyboard, colors.energyCobalt)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(strings.cmdShortcutsTitle, style = MaterialTheme.typography.titleMedium)
                            SaltSpectrumAccentBar(width = 40.dp, height = 3.dp)
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = strings.close, modifier = Modifier.size(18.dp))
                    }
                }

                SaltHairlineDivider()

                val mod = if (isMacOsPlatform()) "⌘ + " else "Ctrl + "
                ShortcutGroupSection(
                    title = strings.cmdSectionActions,
                    rows = listOf(
                        strings.commandPalettePlaceholder.substringBefore("…") to "${mod}K",
                        strings.cmdNewNote to "${mod}N",
                        strings.v4Strings.navToday + " / " + strings.navNotes + " / " + strings.navReview + " / " + strings.navInbox to "${mod}1..4",
                        strings.toggleSidebarDesc to "${mod}B",
                        strings.cmdToggleSidebar to "${mod}\\",
                        strings.cmdToggleSaltTray to "${mod}Shift + I",
                        strings.cmdSwitchCanvasDoc to "${mod}E",
                        strings.cmdShortcutsTitle to "${mod}/",
                    ),
                )

                ShortcutGroupSection(
                    title = strings.modeCanvas,
                    rows = listOf(
                        "${strings.toolPen} / ${strings.toolHighlighter} / ${strings.toolEraser} / ${strings.toolSelectImage}" to "P / H / E / V",
                        strings.defaultPaletteLabel to "1 .. 5",
                        strings.resetViewportDesc to "${mod}0",
                    ),
                )

                ShortcutGroupSection(
                    title = strings.reviewTitle,
                    rows = listOf(
                        strings.showAnswer to "Space",
                        "${strings.ratingAgain} / ${strings.ratingHard} / ${strings.ratingGood} / ${strings.ratingEasy}" to "1 / 2 / 3 / 4",
                    ),
                )
            }
        }
    }
}

@Composable
private fun ShortcutGroupSection(
    title: String,
    rows: List<Pair<String, String>>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { (label, keys) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    SaltKeycapHint(keys = keys)
                }
            }
        }
    }
}
