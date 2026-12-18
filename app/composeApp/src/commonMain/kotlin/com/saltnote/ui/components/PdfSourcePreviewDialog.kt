package com.saltnote.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.bridge.AnchorKindDto
import com.saltnote.bridge.MaterialItemViewDto
import com.saltnote.bridge.MaterialSourceStatus
import com.saltnote.bridge.ReaderViewportPrefsDto
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.state.PdfSourcePreviewState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltMotion
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@Composable
internal fun PdfSourcePreviewDialog(
    state: PdfSourcePreviewState,
    compact: Boolean,
    onClose: () -> Unit,
    onRebind: (MaterialItemViewDto) -> Unit,
    onExpand: () -> Unit,
) {
    if (!state.isOpen) return
    val labels = LocalSaltStrings.current.v07BetaStrings
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            SaltEnergySurface(
                modifier = Modifier.padding(if (compact) 0.dp else 24.dp)
                    .width(minOf(maxWidth, 1000.dp)).height(maxHeight),
                energy = SaltTheme.colors.energyEmerald,
                shape = if (compact) SaltContours.Section else SaltContours.Dialog,
            ) {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            state.material?.material?.title ?: labels.source,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, labels.close) }
                    }
                    if (state.readerRequest != null) {
                        TextButton(onClick = onExpand, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(LocalSaltStrings.current.v08BetaStrings.expandReader)
                        }
                    }
                    PdfSourcePreview(state, Modifier.weight(1f), onRebind)
                }
            }
        }
    }
}

@Composable
internal fun PdfSourcePreview(
    state: PdfSourcePreviewState,
    modifier: Modifier = Modifier,
    onRebind: ((MaterialItemViewDto) -> Unit)? = null,
) {
    val labels = LocalSaltStrings.current.v07BetaStrings
    val pageIndex = state.pageIndex
    val pageCount = state.pageCount
    val pageLabel = pageIndex?.let { index ->
        (if (pageCount != null) labels.pageOf else labels.pageOnly)
            .replace("{page}", (index + 1).toString()).replace("{total}", pageCount.toString())
    }
    val statusMessage = when (state.status) {
        MaterialSourceStatus.Ready, null -> null
        MaterialSourceStatus.MissingFile -> labels.sourceMissing
        MaterialSourceStatus.VersionChanged -> labels.sourceChanged
        MaterialSourceStatus.VaultAssetPending -> labels.assetPending
        MaterialSourceStatus.NotFound -> labels.sourceNotFound
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { state.navigate(-1) }, enabled = pageCount != null && (pageIndex ?: 0) > 0) {
                Icon(Icons.Rounded.ChevronLeft, labels.prevPage)
            }
            if (pageLabel != null) Text(pageLabel, style = MaterialTheme.typography.labelLarge.saltTabularNums())
            IconButton(
                onClick = { state.navigate(1) },
                enabled = pageCount != null && pageIndex != null && pageIndex + 1 < pageCount,
            ) { Icon(Icons.Rounded.ChevronRight, labels.nextPage) }
            IconButton(onClick = { state.setPreviewZoom(state.zoom - 0.25f) }, enabled = pageCount != null && state.zoom > 0.75f) {
                Icon(Icons.Rounded.Remove, labels.zoomOut)
            }
            TextButton(
                onClick = { state.setPreviewZoom(1f) },
                enabled = pageCount != null,
                modifier = Modifier.semantics { contentDescription = labels.resetZoom },
            ) { Text("${(state.zoom * 100).toInt()}%", style = MaterialTheme.typography.labelLarge.saltTabularNums()) }
            IconButton(onClick = { state.setPreviewZoom(state.zoom + 0.25f) }, enabled = pageCount != null && state.zoom < 2f) {
                Icon(Icons.Rounded.Add, labels.zoomIn)
            }
        }
        if (state.isLoading) Text(labels.sourceLoading, style = MaterialTheme.typography.bodySmall)
        if (statusMessage != null) Text(statusMessage, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.renderFailed) Text(labels.renderFailed, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val item = state.material
        if (onRebind != null && item?.material?.storageMode == "local_link" &&
            state.status in setOf(MaterialSourceStatus.MissingFile, MaterialSourceStatus.VersionChanged)
        ) {
            TextButton(onClick = { onRebind(item) }) { Text(labels.rebind) }
        }

        val image = state.bitmaps[pageIndex]
        val citation = state.readerRequest?.resolvedSource?.takeIf { it.pageIndex == pageIndex }
        val detail = citation?.anchorDetail
        val geometry = detail?.geometry
        val aligned = geometry?.matchesBitmap(image) == true
        val region = if (aligned) alignedRegion(detail, geometry, citation.anchorFallbackReason) else null
        if (detail?.kind == AnchorKindDto.Region && (citation.anchorFallbackReason != null || image != null && region == null)) {
            Text(LocalSaltStrings.current.v08BetaStrings.anchorFallback, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (image != null) {
            val color = SaltTheme.colors.energyEmerald.core
            PdfPageViewport(
                bitmap = image,
                viewport = ReaderViewportPrefsDto(pageIndex ?: 0, state.zoom, state.centerX, state.centerY),
                contentDescription = pageLabel,
                modifier = Modifier.fillMaxWidth().weight(1f).clip(SaltContours.Chip).background(SaltTheme.colors.surfaceSubtle),
                aspectRatio = geometry?.aspectRatio?.takeIf { region != null },
                zoomRange = 0.75f..2f,
                onViewportChange = state::updatePreviewViewport,
                onPageSwipe = state::navigate,
            ) { transform ->
                if (region != null && transform.scale > 0f) {
                    Canvas(Modifier.fillMaxSize().testTag("pdf-preview-region")) {
                        val rect = transform.toViewport(region)
                        drawRect(color.copy(alpha = 0.15f), rect.topLeft, rect.size)
                        drawRect(color, rect.topLeft, rect.size, style = Stroke(2.dp.toPx()))
                    }
                }
            }
        }

        val excerpt = state.excerpt?.takeIf { it.isNotBlank() }
        val note = state.readerRequest?.resolvedSource?.annotationNote
        val paragraphs = state.paragraphs
        val highlighted = state.highlightedParagraphId
        if (excerpt != null || note != null || paragraphs.isNotEmpty()) {
            val listState = rememberLazyListState()
            LaunchedEffect(pageIndex, paragraphs, highlighted) {
                val at = paragraphs.indexOfFirst { it.paragraphId == highlighted }
                val hasStoredText = excerpt != null || note != null
                listState.scrollToItem(if (at < 0) 0 else at + if (hasStoredText) 1 else 0)
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (excerpt != null || note != null) item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (excerpt != null) {
                            Text(labels.excerpt, style = MaterialTheme.typography.labelLarge)
                            Text(excerpt, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (note != null) {
                            Text(LocalSaltStrings.current.v08BetaStrings.annotationNote, style = MaterialTheme.typography.labelLarge)
                            Text(note, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                items(paragraphs, key = { it.paragraphId }) { paragraph ->
                    val selectedParagraph = paragraph.paragraphId == highlighted
                    val energy = SaltTheme.colors.energyEmerald
                    val color by animateColorAsState(
                        if (selectedParagraph) energy.soft else Color.Transparent,
                        tween(SaltMotion.QuickToggleMs, easing = SaltMotion.StandardEasing),
                    )
                    Text(
                        paragraph.text,
                        Modifier.fillMaxWidth().background(color, SaltContours.Chip)
                            .semantics { selected = selectedParagraph }.padding(8.dp),
                        color = if (selectedParagraph) energy.onSoft else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
