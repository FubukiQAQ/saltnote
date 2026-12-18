package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.MaterialLinkedCounts
import com.saltnote.bridge.PageMaterialDto
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV05BetaStrings
import com.saltnote.ui.platform.LOCAL_MATERIAL_STORAGE
import com.saltnote.ui.platform.VAULT_MATERIAL_STORAGE
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltExtendedColors
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException

private enum class MaterialFilter {
    All, Pdf, Ppt, Word, Excel, Other;

    fun label(strings: SaltV05BetaStrings): String = when (this) {
        All -> strings.materialFilterAll
        Pdf -> strings.materialFilterPdf
        Ppt -> strings.materialFilterPpt
        Word -> strings.materialFilterWord
        Excel -> strings.materialFilterExcel
        Other -> strings.materialFilterOther
    }

    fun energy(colors: SaltExtendedColors): SaltEnergyPair = when (this) {
        All, Other -> colors.energyMineral
        Pdf -> colors.energyCoral
        Ppt -> colors.energyAmber
        Word -> colors.energyCobalt
        Excel -> colors.energyEmerald
    }
}

private fun PageMaterialDto.formatGroup(): MaterialFilter = when (kind) {
    "pdf" -> MaterialFilter.Pdf
    "ppt" -> MaterialFilter.Ppt
    "docx" -> MaterialFilter.Word
    "xlsx" -> MaterialFilter.Excel
    else -> MaterialFilter.Other
}

internal fun PageMaterialDto.displayTitle(): String = title.ifBlank { fileName }

internal fun materialMarkdownLink(material: PageMaterialDto): String = buildString {
    append('[')
    material.displayTitle().forEach { char ->
        if (char == '\\' || char == '[' || char == ']') append('\\')
        append(if (char == '\n' || char == '\r') ' ' else char)
    }
    append("]($MATERIAL_LINK_SCHEME")
    append(material.materialId)
    append(')')
}

private fun filterMaterials(
    materials: List<MaterialItemViewDto>,
    filter: MaterialFilter,
    search: String,
): List<MaterialItemViewDto> {
    val query = search.trim()
    return materials.filter { item ->
        val material = item.material
        (filter == MaterialFilter.All || material.formatGroup() == filter) &&
            (query.isEmpty() || listOf(material.title, material.fileName, material.note, item.pageTitle)
                .any { it.contains(query, ignoreCase = true) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageMaterialsView(state: SaltAppState, windowTier: WindowTier, modifier: Modifier = Modifier) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    val isCompact = windowTier == WindowTier.Compact
    val compactBottomInset = LocalSaltCompactBottomBarInset.current
    val pageId = state.activePage?.meta?.pageId
    var filter by remember(pageId) { mutableStateOf(MaterialFilter.All) }
    var search by remember(pageId) { mutableStateOf("") }
    var editing by remember(pageId) { mutableStateOf<MaterialItemViewDto?>(null) }
    var deleting by remember(pageId) { mutableStateOf<MaterialItemViewDto?>(null) }
    val items = state.pageMaterials.toList()
    val filtered = remember(items, filter, search) { filterMaterials(items, filter, search) }
    val columns = if (windowTier == WindowTier.Expanded) 2 else 1

    val screenPadding = if (isCompact) {
        PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 0.dp)
    } else {
        PaddingValues(20.dp)
    }
    Column(
        modifier = modifier.fillMaxSize().padding(screenPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { state.addMaterialToActivePage(LOCAL_MATERIAL_STORAGE) },
                shape = SaltContours.Pill,
            ) {
                Icon(Icons.Rounded.Link, null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                Text(labels.addMaterialLocalLink)
            }
            FilledTonalButton(
                onClick = { state.addMaterialToActivePage(VAULT_MATERIAL_STORAGE) },
                shape = SaltContours.Pill,
            ) {
                Icon(Icons.Rounded.CloudUpload, null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                Text(labels.importMaterialToVault)
            }
        }
        MaterialSearchControls(search, { search = it }, filter, { filter = it })
        if (filtered.isEmpty()) {
            SaltEmptyState(
                icon = Icons.Rounded.FolderOpen,
                message = if (items.isEmpty()) labels.materialsEmptyHint else labels.allMaterialsEmptyHint,
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = if (isCompact) 14.dp + compactBottomInset else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                gridItems(filtered, key = { it.material.materialId }) { item ->
                    PageMaterialCard(item, state, onEdit = { editing = item }, onDelete = { deleting = item })
                }
            }
        }
    }

    editing?.let { item ->
        EditMaterialDialog(item.material, onDismiss = { editing = null }) { title, note ->
            state.updateMaterialMetadata(item, title, note)
            editing = null
        }
    }
    deleting?.let { item ->
        MaterialDeleteWarning(state, item) { deleting = null }
    }
}

@Composable
fun SidebarAllMaterialsView(
    materials: List<MaterialItemViewDto>,
    onOpenMaterial: (MaterialItemViewDto) -> Unit,
    onOpenExternal: (MaterialItemViewDto) -> Unit,
    onOpenPage: (String) -> Unit,
    onPdfWorkflow: (MaterialItemViewDto, Boolean) -> Unit,
    pendingPdfRuns: Set<String>,
    modifier: Modifier = Modifier,
    materialState: SaltAppState? = null,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    var filter by remember { mutableStateOf(MaterialFilter.All) }
    var search by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<MaterialItemViewDto?>(null) }
    val filtered = remember(materials, filter, search) { filterMaterials(materials, filter, search) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MaterialSearchControls(search, { search = it }, filter, { filter = it })
        if (filtered.isEmpty()) {
            SaltEmptyState(Icons.Rounded.FolderOpen, strings.v05BetaStrings.allMaterialsEmptyHint)
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filtered, key = { it.material.materialId }) { item ->
                    SaltCompactSurface(
                        onClick = { onOpenMaterial(item) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = SaltContours.Card,
                        color = colors.surfaceSubtle,
                        border = BorderStroke(1.dp, colors.cardBorderSubtle),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                            MaterialCardHeading(item.material, onClick = { onOpenMaterial(item) })
                            SaltAssistChip(
                                onClick = { onOpenPage(item.material.pageId) },
                                label = {
                                    Text(
                                        text = item.pageTitle.ifBlank { strings.v05BetaStrings.notesTabLabel },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = if (item.pageIsPrivate) {
                                    { Icon(Icons.Rounded.Lock, strings.privateLabel, Modifier.size(14.dp)) }
                                } else {
                                    null
                                },
                            )
                            if (item.material.kind == "pdf") {
                                TextButton({ onOpenExternal(item) }, Modifier.heightIn(min = 48.dp)) {
                                    Text(strings.v08BetaStrings.openExternal)
                                }
                            }
                            PdfMaterialActions(
                                item = item,
                                hasDraft = item.material.materialId in pendingPdfRuns,
                                hasRecallDraft = materialState?.pendingRecallMaterials?.contains(item.material.materialId) == true,
                                open = onPdfWorkflow,
                                openRecall = materialState?.let { ms -> { m, resume -> ms.openRecallFromMaterial(m, resume) } },
                            )
                            if (materialState != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(
                                        onClick = { materialState.openMaterialBacklinks(item) },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(strings.v08BetaStrings.viewBacklinks)
                                    }
                                    TextButton({ deleting = item }, Modifier.heightIn(min = 48.dp)) {
                                        Text(strings.v05BetaStrings.deleteMaterialAction)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { item ->
        if (materialState != null) MaterialDeleteWarning(materialState, item) { deleting = null }
    }
}

@Composable
internal fun MaterialDeleteWarning(state: SaltAppState, item: MaterialItemViewDto, onDismiss: () -> Unit) {
    val strings = LocalSaltStrings.current
    val labels = strings.v08BetaStrings
    var retry by remember(item) { mutableStateOf(0) }
    val counts by produceState<Result<MaterialLinkedCounts>?>(null, item, retry) {
        value = null
        value = try {
            Result.success(state.materialLinkedCounts(item))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    AlertDialog(
        modifier = Modifier.testTag("material-delete-warning"),
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(strings.v05BetaStrings.deleteMaterialAction) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.v05BetaStrings.deleteMaterialConfirm)
                val linked = counts?.getOrNull()
                if (linked != null) Text(
                    labels.linkedCounts.replace("{notes}", linked.noteCount.toString())
                        .replace("{cards}", linked.cardCount.toString())
                        .replace("{annotations}", linked.annotationCount.toString())
                        .replace("{ink}", linked.inkPageCount.toString())
                        .replace("{recalls}", linked.recallCount.toString()),
                    Modifier.testTag("material-linked-counts"),
                ) else Text(if (counts == null) labels.loading else labels.linkedCountsFailed)
                Text(labels.deleteLinkedWarning)
            }
        },
        confirmButton = {
            if (counts?.isFailure == true) TextButton({ retry++ }) { Text(labels.retry) }
            else TextButton(
                onClick = { state.deleteMaterial(item); onDismiss() },
                enabled = counts?.isSuccess == true,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(strings.confirmDelete, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(onDismiss, Modifier.heightIn(min = 48.dp)) { Text(strings.cancel) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PdfMaterialActions(
    item: MaterialItemViewDto,
    hasDraft: Boolean,
    hasRecallDraft: Boolean = false,
    open: (MaterialItemViewDto, Boolean) -> Unit,
    openRecall: ((MaterialItemViewDto, Boolean) -> Unit)? = null,
) {
    if (item.material.kind != "pdf") return
    val labels = LocalSaltStrings.current.v07BetaStrings
    val v08 = LocalSaltStrings.current.v08BetaStrings
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { open(item, false) }, shape = SaltContours.Pill) { Text(labels.generate) }
        if (hasDraft) {
            TextButton(onClick = { open(item, true) }, shape = SaltContours.Pill) { Text(labels.resume) }
        }
        if (openRecall != null) {
            TextButton(
                onClick = { openRecall(item, hasRecallDraft) },
                shape = SaltContours.Pill,
                modifier = Modifier.heightIn(min = 48.dp).testTag("material-recall-${item.material.materialId}"),
            ) {
                Text(if (hasRecallDraft) v08.recallResumeAction else v08.recallTitle)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MaterialSearchControls(
    search: String,
    onSearchChange: (String) -> Unit,
    filter: MaterialFilter,
    onFilterChange: (MaterialFilter) -> Unit,
) {
    val labels = LocalSaltStrings.current.v05BetaStrings
    val colors = SaltTheme.colors
    OutlinedTextField(
        value = search,
        shape = SaltContours.Chip,
        onValueChange = onSearchChange,
        singleLine = true,
        label = { Text(labels.materialSearchPlaceholder) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MaterialFilter.entries.forEach { kind ->
            SaltFilterChip(
                selected = filter == kind,
                onClick = { onFilterChange(kind) },
                label = { Text(kind.label(labels), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                energy = kind.energy(colors),
            )
        }
    }
}

@Composable
private fun PageMaterialCard(
    item: MaterialItemViewDto,
    state: SaltAppState,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    val material = item.material
    val colors = SaltTheme.colors
    var showMenu by remember { mutableStateOf(false) }
    SaltCompactSurface(
        onClick = { state.openMaterial(item) },
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Card,
        color = colors.surfaceSection,
        border = BorderStroke(1.dp, colors.cardBorderSubtle),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MaterialCardHeading(material, onClick = { state.openMaterial(item) })
            MaterialStorageBadge(item)
            if (material.note.isNotBlank()) {
                Text(
                    text = material.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PdfMaterialActions(
                item = item,
                hasDraft = material.materialId in state.pdfWorkflowState.pendingMaterialIds,
                hasRecallDraft = material.materialId in state.pendingRecallMaterials,
                open = state::openPdfWorkflowForMaterial,
                openRecall = state::openRecallFromMaterial,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { state.openMaterialWithOtherApp(item) }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        if (material.kind == "pdf") strings.v08BetaStrings.openExternal else labels.openMaterialAction,
                    )
                }
                IconButton(onClick = { state.insertMaterialLinkIntoActiveDoc(item) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Link, labels.insertMaterialLinkAction)
                }
                TextButton(
                    onClick = { state.openMaterialBacklinks(item) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("material-backlinks-${material.materialId}"),
                ) {
                    Text(strings.v08BetaStrings.viewBacklinks)
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Rounded.MoreVert, strings.moreActionsDesc)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        MaterialMenuItem(labels.editMaterialAction, onDismiss = { showMenu = false }, onClick = onEdit)
                        if (material.storageMode == LOCAL_MATERIAL_STORAGE) {
                            MaterialMenuItem(
                                labels.convertToVaultAction,
                                enabled = !item.localUriOrPath.isNullOrBlank(),
                                onDismiss = { showMenu = false },
                                onClick = { state.convertMaterialToVaultAsset(item) },
                            )
                            MaterialMenuItem(
                                labels.relinkLocalFileAction,
                                onDismiss = { showMenu = false },
                                onClick = { state.rebindMaterialLocalLink(item) },
                            )
                        }
                        if (isDesktopPlatform()) {
                            MaterialMenuItem(
                                labels.revealInFolderAction,
                                onDismiss = { showMenu = false },
                                onClick = { state.revealMaterial(item) },
                            )
                        }
                        SaltHairlineDivider()
                        MaterialMenuItem(
                            labels.deleteMaterialAction,
                            color = MaterialTheme.colorScheme.error,
                            onDismiss = { showMenu = false },
                            onClick = onDelete,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialMenuItem(
    label: String,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    color: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label, color = color) },
        enabled = enabled,
        onClick = {
            onDismiss()
            onClick()
        },
    )
}

@Composable
private fun MaterialCardHeading(material: PageMaterialDto, onClick: (() -> Unit)? = null) {
    val energy = material.formatGroup().energy(SaltTheme.colors)
    Row(
        modifier = if (onClick != null) Modifier.fillMaxWidth().clickable(onClick = onClick) else Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MaterialBadge(
            material.fileExt.take(8).uppercase().ifBlank { LocalSaltStrings.current.v05BetaStrings.materialFilterOther },
            energy,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = material.displayTitle(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${material.fileName} · ${formatMaterialSize(material.fileSizeBytes)}",
                style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MaterialStorageBadge(item: MaterialItemViewDto) {
    val labels = LocalSaltStrings.current.v05BetaStrings
    val colors = SaltTheme.colors
    val material = item.material
    val (label, energy) = when {
        material.storageMode == VAULT_MATERIAL_STORAGE && item.vaultAssetReady ->
            labels.storageVaultSyncedBadge to colors.energyEmerald
        material.storageMode == VAULT_MATERIAL_STORAGE ->
            labels.materialPendingSyncBadge to colors.energyAmber
        item.localUriOrPath.isNullOrBlank() && material.sourceDeviceName.isNotBlank() ->
            "${labels.materialOnlyOnDevicePrefix} · ${material.sourceDeviceName}" to colors.energyMineral
        else -> labels.storageLocalLinkBadge to colors.energyMineral
    }
    MaterialBadge(label, energy, shape = SaltContours.Pill)
}

@Composable
private fun MaterialBadge(label: String, energy: SaltEnergyPair, shape: Shape = SaltContours.Badge) {
    Surface(
        shape = shape,
        color = energy.soft,
        contentColor = energy.onSoft,
        border = BorderStroke(1.dp, energy.border),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatMaterialSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
    var size = bytes / 1024.0
    var unit = 0
    while (size >= 1024 && unit < units.lastIndex) {
        size /= 1024
        unit++
    }
    val tenths = (size * 10).roundToLong()
    return "${tenths / 10}.${tenths % 10} ${units[unit]}"
}

@Composable
private fun EditMaterialDialog(material: PageMaterialDto, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    var title by remember(material.materialId) { mutableStateOf(material.displayTitle()) }
    var note by remember(material.materialId) { mutableStateOf(material.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(labels.editMaterialDialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    shape = SaltContours.Chip,
                    onValueChange = { title = it },
                    label = { Text(labels.materialTitleLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    shape = SaltContours.Chip,
                    onValueChange = { note = it },
                    label = { Text(labels.materialNoteLabel) },
                    placeholder = { Text(labels.materialNotePlaceholder) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title.trim(), note) },
                enabled = title.isNotBlank(),
                shape = SaltContours.Pill,
            ) { Text(strings.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss, shape = SaltContours.Pill) { Text(strings.cancel) } },
    )
}
