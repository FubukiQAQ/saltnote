package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.PageMaterialDto
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltV05BetaStrings
import com.saltnote.ui.platform.LOCAL_MATERIAL_STORAGE
import com.saltnote.ui.platform.VAULT_MATERIAL_STORAGE
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.theme.SaltTheme
import kotlin.math.roundToLong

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
    val pageId = state.activePage?.meta?.pageId
    var filter by remember(pageId) { mutableStateOf(MaterialFilter.All) }
    var search by remember(pageId) { mutableStateOf("") }
    var editing by remember(pageId) { mutableStateOf<MaterialItemViewDto?>(null) }
    var deleting by remember(pageId) { mutableStateOf<MaterialItemViewDto?>(null) }
    val items = state.pageMaterials.toList()
    val filtered = remember(items, filter, search) { filterMaterials(items, filter, search) }
    val columns = if (windowTier == WindowTier.Expanded) 2 else 1

    Column(
        modifier = modifier.fillMaxSize().padding(if (windowTier == WindowTier.Compact) 12.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { state.addMaterialToActivePage(LOCAL_MATERIAL_STORAGE) }) {
                Icon(Icons.Rounded.Link, null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                Text(labels.addMaterialLocalLink)
            }
            FilledTonalButton(onClick = { state.addMaterialToActivePage(VAULT_MATERIAL_STORAGE) }) {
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
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(labels.deleteMaterialAction) },
            text = { Text(labels.deleteMaterialConfirm) },
            confirmButton = {
                TextButton(onClick = {
                    state.deleteMaterial(item)
                    deleting = null
                }) { Text(strings.confirmDelete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(strings.cancel) } },
        )
    }
}

@Composable
fun SidebarAllMaterialsView(
    materials: List<MaterialItemViewDto>,
    onOpenMaterial: (MaterialItemViewDto) -> Unit,
    onOpenPage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    var filter by remember { mutableStateOf(MaterialFilter.All) }
    var search by remember { mutableStateOf("") }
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
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                            MaterialCardHeading(item.material)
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
                        }
                    }
                }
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
    OutlinedTextField(
        value = search,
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
    var showMenu by remember { mutableStateOf(false) }
    SaltCompactSurface(
        onClick = { state.openMaterial(item) },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MaterialCardHeading(material)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { state.openMaterial(item) }) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, labels.openMaterialAction)
                }
                IconButton(onClick = { state.insertMaterialLinkIntoActiveDoc(item) }) {
                    Icon(Icons.Rounded.Link, labels.insertMaterialLinkAction)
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
private fun MaterialCardHeading(material: PageMaterialDto) {
    val colors = SaltTheme.colors
    val (accent, background) = when (material.formatGroup()) {
        MaterialFilter.Pdf -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
        MaterialFilter.Ppt -> colors.haloAmber to colors.haloAmberSoft
        MaterialFilter.Word -> colors.haloGlacier to colors.haloGlacierSoft
        MaterialFilter.Excel -> colors.haloEmerald to colors.haloEmeraldSoft
        else -> colors.haloMineral to colors.haloMineralSoft
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MaterialBadge(
            material.fileExt.take(8).uppercase().ifBlank { LocalSaltStrings.current.v05BetaStrings.materialFilterOther },
            accent,
            background,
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
                style = MaterialTheme.typography.bodySmall,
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
    val (label, accent, background) = when {
        material.storageMode == VAULT_MATERIAL_STORAGE && item.vaultAssetReady ->
            Triple(labels.storageVaultSyncedBadge, colors.haloEmerald, colors.haloEmeraldSoft)
        material.storageMode == VAULT_MATERIAL_STORAGE ->
            Triple(labels.materialPendingSyncBadge, colors.haloAmber, colors.haloAmberSoft)
        item.localUriOrPath.isNullOrBlank() && material.sourceDeviceName.isNotBlank() ->
            Triple("${labels.materialOnlyOnDevicePrefix} · ${material.sourceDeviceName}", colors.haloMineral, colors.haloMineralSoft)
        else -> Triple(labels.storageLocalLinkBadge, colors.haloMineral, colors.haloMineralSoft)
    }
    MaterialBadge(label, accent, background)
}

@Composable
private fun MaterialBadge(label: String, accent: Color, background: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = background) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = accent,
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
        title = { Text(labels.editMaterialDialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(labels.materialTitleLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(labels.materialNoteLabel) },
                    placeholder = { Text(labels.materialNotePlaceholder) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { Button(onClick = { onSave(title.trim(), note) }, enabled = title.isNotBlank()) { Text(strings.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(strings.cancel) } },
    )
}
