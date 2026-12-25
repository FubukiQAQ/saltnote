package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saltnote.bridge.FlashcardDraftDto
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.loadImageBitmapFromVault
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private val markdownJson = Json { ignoreUnknownKeys = true }

val LocalVaultPath = staticCompositionLocalOf<String?> { null }
val LocalSyncVersion = staticCompositionLocalOf<Long> { 0L }
val LocalInboxFallbackResolver = staticCompositionLocalOf<((String) -> String?)?> { null }
val LocalOnOpenImageLightbox = staticCompositionLocalOf<((relPath: String, caption: String?) -> Unit)?> { null }

internal object VaultImageBitmapCache {
    private const val MAX_ENTRIES = 32
    private val map = LinkedHashMap<String, ImageBitmap>(MAX_ENTRIES, 0.75f, true)

    fun get(key: String): ImageBitmap? = synchronized(map) { map[key] }

    fun put(key: String, bmp: ImageBitmap) = synchronized(map) {
        map[key] = bmp
        if (map.size > MAX_ENTRIES) {
            val oldest = map.entries.firstOrNull()?.key
            if (oldest != null) map.remove(oldest)
        }
    }
}

/**
 * Loads a vault-relative image asynchronously on [Dispatchers.IO] with LRU caching,
 * optional fallback path (e.g. thumbnail -> full photo), and automatic retry on [LocalSyncVersion] bumps.
 */
@Composable
fun rememberVaultImageBitmap(
    vaultPath: String?,
    primaryRelPath: String?,
    fallbackRelPath: String? = null,
): ImageBitmap? {
    val syncVersion = LocalSyncVersion.current
    val normPrimary = remember(primaryRelPath) { primaryRelPath?.let(::normalizeVaultImageRelPath) }
    val normFallback = remember(fallbackRelPath) {
        fallbackRelPath?.let(::normalizeVaultImageRelPath)?.takeIf { it != normPrimary }
    }
    val bitmap by produceState<ImageBitmap?>(
        initialValue = run {
            if (vaultPath != null) {
                normPrimary?.let { VaultImageBitmapCache.get("$vaultPath|$it") }
                    ?: normFallback?.let { VaultImageBitmapCache.get("$vaultPath|$it") }
            } else {
                null
            }
        },
        key1 = vaultPath,
        key2 = normPrimary,
        key3 = Triple(normFallback, syncVersion, Unit),
    ) {
        if (vaultPath == null || (normPrimary == null && normFallback == null)) {
            value = null
            return@produceState
        }
        if (normPrimary != null) {
            val primaryKey = "$vaultPath|$normPrimary"
            val cached = VaultImageBitmapCache.get(primaryKey)
            if (cached != null) {
                value = cached
                return@produceState
            }
            val loaded = withContext(Dispatchers.IO) {
                loadImageBitmapFromVault(vaultPath, normPrimary)
            }
            if (loaded != null) {
                VaultImageBitmapCache.put(primaryKey, loaded)
                value = loaded
                return@produceState
            }
        }
        if (normFallback != null) {
            val fbKey = "$vaultPath|$normFallback"
            val cachedFb = VaultImageBitmapCache.get(fbKey)
            if (cachedFb != null) {
                value = cachedFb
                return@produceState
            }
            val loadedFb = withContext(Dispatchers.IO) {
                loadImageBitmapFromVault(vaultPath, normFallback)
            }
            if (loadedFb != null) {
                VaultImageBitmapCache.put(fbKey, loadedFb)
                value = loadedFb
                return@produceState
            }
        }
        value = null
    }
    return bitmap
}

private sealed interface MarkdownImageState {
    data object Loading : MarkdownImageState
    data class Ready(
        val bitmap: ImageBitmap,
        val resolvedPath: String,
        val isThumbFallback: Boolean,
    ) : MarkdownImageState
    data object Missing : MarkdownImageState
}

/**
 * Convenience composable for rendering a full Markdown + LaTeX string
 * (used in Salt Halo popups, FSRS flashcards, and document split preview).
 */
internal fun stripDuplicateLeadingH1(
    blocks: List<MdBlock>,
    pageTitle: String?,
): List<MdBlock> {
    val cleanTitle = pageTitle?.trim()?.takeIf { it.isNotEmpty() } ?: return blocks
    val firstIdx = blocks.indexOfFirst { it !is MdBlock.SpacerBlock }
    if (firstIdx < 0) return blocks
    val first = blocks[firstIdx]
    return if (first is MdBlock.Heading && first.level == 1 && first.text.trim().equals(cleanTitle, ignoreCase = true)) {
        blocks.filterIndexed { idx, _ -> idx != firstIdx }
    } else {
        blocks
    }
}

private val ChapterPrefixRegex = Regex("^(\\d+(?:\\.\\d+)*\\.?|第[0-9一二三四五六七八九十百]+[章节课讲])\\s+(.+)$")

@Composable
fun MarkdownContent(
    markdown: String,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    dedupeHeadingTitle: String? = null,
) {
    val lines = remember(markdown) { markdown.lines() }
    MarkdownLinesPreview(
        lines = lines,
        compact = compact,
        modifier = modifier,
        dedupeHeadingTitle = dedupeHeadingTitle,
    )
}

@Composable
fun MarkdownLinesPreview(
    lines: List<String>,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    dedupeHeadingTitle: String? = null,
) {
    val blocks = remember(lines, dedupeHeadingTitle) {
        stripDuplicateLeadingH1(parseMarkdownBlocks(lines), dedupeHeadingTitle)
    }
    MarkdownBlocksColumn(blocks = blocks, compact = compact, modifier = modifier)
}

@Composable
private fun MarkdownBlocksColumn(
    blocks: List<MdBlock>,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val extColors = SaltTheme.colors
    val textStyles = SaltTheme.textStyles
    val readingFace = SaltTheme.readingFace
    val codeBg = extColors.subtle
    val codeFg = extColors.title
    val linkColor = extColors.link
    val bodyStyle = textStyles.activeReading(readingFace)
    val spacing = if (compact) 8.dp else 10.dp

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> textStyles.noteTitle
                        2 -> textStyles.chapter
                        3 -> textStyles.uiTitle
                        else -> textStyles.uiTitle
                    }
                    val chapterMatch = if (block.level == 2) ChapterPrefixRegex.matchEntire(block.text.trim()) else null
                    if (chapterMatch != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = chapterMatch.groupValues[1],
                                style = textStyles.chapterNumber,
                                color = extColors.link,
                            )
                            SaltRichInlineText(
                                input = chapterMatch.groupValues[2],
                                style = style,
                                color = extColors.title,
                                codeBg = codeBg,
                                codeFg = codeFg,
                                linkColor = linkColor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        SaltRichInlineText(
                            input = block.text,
                            style = style,
                            color = extColors.title,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            linkColor = linkColor,
                            modifier = Modifier.padding(top = if (block.level <= 2) 8.dp else 4.dp),
                        )
                    }
                }

                is MdBlock.Paragraph -> {
                    SaltRichInlineText(
                        input = block.text,
                        style = bodyStyle,
                        color = extColors.body,
                        codeBg = codeBg,
                        codeFg = codeFg,
                        linkColor = linkColor,
                    )
                }

                is MdBlock.BulletItem -> {
                    val indentDp = (block.indentLevel * 16 + 4).dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = indentDp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = if (block.indentLevel == 0) "•" else "◦",
                            style = bodyStyle,
                            color = extColors.link,
                            modifier = Modifier.width(16.dp),
                        )
                        SaltRichInlineText(
                            input = block.text,
                            style = bodyStyle,
                            color = extColors.body,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            linkColor = linkColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MdBlock.OrderedItem -> {
                    val indentDp = (block.indentLevel * 16).dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = indentDp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "${block.number}.",
                            style = bodyStyle,
                            fontWeight = FontWeight.Medium,
                            color = extColors.link,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        SaltRichInlineText(
                            input = block.text,
                            style = bodyStyle,
                            color = extColors.body,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            linkColor = linkColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MdBlock.Blockquote -> {
                    Surface(
                        color = extColors.note,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(
                            topStart = 2.dp,
                            bottomStart = 2.dp,
                            topEnd = 8.dp,
                            bottomEnd = 8.dp,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(extColors.caution),
                            )
                            MarkdownBlocksColumn(
                                blocks = block.children,
                                compact = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }
                }

                is MdBlock.Callout -> {
                    CalloutBlockCard(callout = block)
                }

                is MdBlock.MathBlock -> {
                    SaltBlockMath(
                        latex = block.latex,
                        textColor = extColors.formula,
                        fontSize = if (compact) 17.sp else 19.sp,
                    )
                }

                is MdBlock.CodeBlock -> {
                    Surface(
                        color = extColors.subtle,
                        shape = SaltContours.Block,
                        border = BorderStroke(1.dp, extColors.divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (block.lang.isNotBlank()) {
                                Surface(
                                    color = extColors.panel,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = block.lang.lowercase(),
                                        style = textStyles.meta.copy(fontFamily = SaltTheme.fonts.mono),
                                        color = extColors.secondary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(12.dp),
                            ) {
                                Text(
                                    text = block.code,
                                    style = textStyles.code,
                                    color = extColors.body,
                                )
                            }
                        }
                    }
                }

                is MdBlock.Table -> {
                    MarkdownTableCard(
                        table = block,
                        compact = compact,
                        codeBg = codeBg,
                        codeFg = codeFg,
                        linkColor = linkColor,
                    )
                }

                is MdBlock.Image -> {
                    MarkdownImageBlock(
                        alt = block.alt,
                        rawPath = block.path,
                        compact = compact,
                    )
                }

                MdBlock.Divider -> HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                MdBlock.SpacerBlock -> Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun MarkdownImageBlock(
    alt: String,
    rawPath: String,
    compact: Boolean,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val vaultPath = LocalVaultPath.current
    val syncVersion = LocalSyncVersion.current
    val fallbackResolver = LocalInboxFallbackResolver.current
    val onOpenLightbox = LocalOnOpenImageLightbox.current
    val normPath = remember(rawPath) { normalizeVaultImageRelPath(rawPath) }

    val imageState by produceState<MarkdownImageState>(
        initialValue = run {
            if (vaultPath != null && normPath != null) {
                VaultImageBitmapCache.get("$vaultPath|$normPath")?.let { bmp ->
                    MarkdownImageState.Ready(bmp, normPath, isThumbFallback = false)
                } ?: MarkdownImageState.Loading
            } else {
                MarkdownImageState.Missing
            }
        },
        key1 = vaultPath,
        key2 = normPath,
        key3 = syncVersion,
    ) {
        if (vaultPath == null || normPath == null) {
            value = MarkdownImageState.Missing
            return@produceState
        }
        val primaryKey = "$vaultPath|$normPath"
        val cachedPrimary = VaultImageBitmapCache.get(primaryKey)
        if (cachedPrimary != null) {
            value = MarkdownImageState.Ready(cachedPrimary, normPath, isThumbFallback = false)
            return@produceState
        }
        val primaryBmp = withContext(Dispatchers.IO) {
            loadImageBitmapFromVault(vaultPath, normPath)
        }
        if (primaryBmp != null) {
            VaultImageBitmapCache.put(primaryKey, primaryBmp)
            value = MarkdownImageState.Ready(primaryBmp, normPath, isThumbFallback = false)
            return@produceState
        }
        val fallbackRel = fallbackResolver?.invoke(normPath)?.let(::normalizeVaultImageRelPath)
        if (fallbackRel != null) {
            val fbKey = "$vaultPath|$fallbackRel"
            val cachedFb = VaultImageBitmapCache.get(fbKey)
            if (cachedFb != null) {
                value = MarkdownImageState.Ready(cachedFb, fallbackRel, isThumbFallback = true)
                return@produceState
            }
            val fbBmp = withContext(Dispatchers.IO) {
                loadImageBitmapFromVault(vaultPath, fallbackRel)
            }
            if (fbBmp != null) {
                VaultImageBitmapCache.put(fbKey, fbBmp)
                value = MarkdownImageState.Ready(fbBmp, fallbackRel, isThumbFallback = true)
                return@produceState
            }
        }
        value = MarkdownImageState.Missing
    }

    val cleanAlt = alt.trim()
    val caption = cleanAlt.takeIf { it.isNotBlank() && it != "Salt Inbox" }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (val st = imageState) {
            MarkdownImageState.Loading -> {
                Surface(
                    color = extColors.surfaceSubtle,
                    shape = SaltContours.Card,
                    border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(112.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = strings.imageLoadingHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is MarkdownImageState.Ready -> {
                val aspect = (st.bitmap.width.toFloat() / st.bitmap.height.coerceAtLeast(1).toFloat())
                    .coerceIn(0.35f, 3.5f)
                Surface(
                    color = extColors.surfaceSubtle,
                    shape = SaltContours.Card,
                    border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SaltContours.Card)
                        .clickable(enabled = onOpenLightbox != null) {
                            onOpenLightbox?.invoke(st.resolvedPath, caption)
                        },
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Image(
                            bitmap = st.bitmap,
                            contentDescription = cleanAlt.ifBlank { strings.capturePhoto },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(aspect, matchHeightConstraintsFirst = false)
                                .heightIn(min = 96.dp, max = if (compact) 280.dp else 440.dp),
                        )
                        if (st.isThumbFallback) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                                shape = SaltContours.Pill,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.CloudSync,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Text(
                                        text = strings.imageSyncingFallbackHint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }
                        if (onOpenLightbox != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                                shape = SaltContours.Pill,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ZoomIn,
                                    contentDescription = strings.tapToZoomImage,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .padding(6.dp)
                                        .size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            MarkdownImageState.Missing -> {
                Surface(
                    color = extColors.surfaceSubtle,
                    shape = SaltContours.Card,
                    border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BrokenImage,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = caption ?: strings.imageMissingHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (caption != null) "${strings.imageMissingHint} · $rawPath" else rawPath,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (caption != null && imageState is MarkdownImageState.Ready) {
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CalloutBlockCard(callout: MdBlock.Callout) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    val (energy, icon, defaultTitle) = when (callout.kind) {
        CalloutKind.SaltAmber -> Triple(extColors.energyAmber, Icons.Rounded.AutoAwesome, strings.calloutAmberTitle)
        CalloutKind.SaltGlacier -> Triple(extColors.energyCobalt, Icons.Rounded.Style, strings.calloutGlacierTitle)
        CalloutKind.SaltMineral -> Triple(extColors.energyMineral, Icons.Rounded.DocumentScanner, strings.calloutMineralTitle)
        CalloutKind.SaltEmerald -> Triple(extColors.energyEmerald, Icons.Rounded.Psychology, strings.calloutEmeraldTitle)
        CalloutKind.Tip -> Triple(extColors.energyEmerald, Icons.Rounded.Lightbulb, strings.calloutTipTitle)
        CalloutKind.Warning -> Triple(extColors.energyAmber, Icons.Rounded.Warning, strings.calloutWarningTitle)
        CalloutKind.Note -> Triple(extColors.energyCobalt, Icons.Rounded.Info, strings.calloutNoteTitle)
    }
    val displayTitle = if (callout.hasCustomTitle && callout.title.isNotBlank()) callout.title else defaultTitle

    Surface(
        color = energy.soft.copy(alpha = if (extColors.isDark) 0.58f else 0.78f),
        shape = SaltContours.Card,
        border = BorderStroke(1.dp, energy.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(Brush.verticalGradient(listOf(energy.core, energy.intersection, energy.luminous))),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = energy.core,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = energy.onSoft,
                    )
                }

                if (callout.legacyCards.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        callout.legacyCards.forEachIndexed { idx, card ->
                            OutlinedCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = SaltContours.Chip,
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "Q${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = energy.onSoft,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    MarkdownContent(markdown = card.front, compact = true)
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                                    MarkdownContent(markdown = card.back, compact = true)
                                }
                            }
                        }
                    }
                } else if (callout.children.isNotEmpty()) {
                    MarkdownBlocksColumn(
                        blocks = callout.children,
                        compact = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableCard(
    table: MdBlock.Table,
    compact: Boolean,
    codeBg: Color,
    codeFg: Color,
    linkColor: Color,
) {
    val extColors = SaltTheme.colors
    val cellStyle = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    Surface(
        shape = SaltContours.Card,
        border = BorderStroke(1.dp, extColors.cardBorderSubtle),
        color = extColors.surfaceSubtle,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(extColors.surfaceSection)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                table.headers.forEach { header ->
                    SaltRichInlineText(
                        input = header,
                        style = cellStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        codeBg = codeBg,
                        codeFg = codeFg,
                        linkColor = linkColor,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            table.rows.forEach { row ->
                HorizontalDivider(color = extColors.cardBorderSubtle)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (c in 0 until table.headers.size) {
                        val cell = row.getOrElse(c) { "" }
                        SaltRichInlineText(
                            input = cell,
                            style = cellStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                            codeBg = codeBg,
                            codeFg = codeFg,
                            linkColor = linkColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

internal enum class CalloutKind {
    SaltAmber,
    SaltGlacier,
    SaltMineral,
    SaltEmerald,
    Note,
    Tip,
    Warning,
}

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class BulletItem(val indentLevel: Int, val text: String) : MdBlock
    data class OrderedItem(val indentLevel: Int, val number: String, val text: String) : MdBlock
    data class Blockquote(val children: List<MdBlock>) : MdBlock
    data class Callout(
        val kind: CalloutKind,
        val title: String,
        val children: List<MdBlock>,
        val legacyCards: List<FlashcardDraftDto> = emptyList(),
        val hasCustomTitle: Boolean = false,
    ) : MdBlock
    data class CodeBlock(val lang: String, val code: String) : MdBlock
    data class MathBlock(val latex: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data class Image(val alt: String, val path: String) : MdBlock
    data object Divider : MdBlock
    data object SpacerBlock : MdBlock
}

private val headingRegex = Regex("""^(#{1,6})\s+(.*)$""")
private val orderedItemRegex = Regex("""^(\d+)\.\s+(.*)$""")
private val bulletItemRegex = Regex("""^[-*+]\s+(.*)$""")
private val calloutHeaderRegex = Regex("""^\[!([a-zA-Z0-9_-]+)\]\s*(.*)$""")
private val legacyHaloHeaderRegex = Regex("""^\*\*Salt\s+Halo\s*\(([^)]+)\)\*\*\s*$""", RegexOption.IGNORE_CASE)
private val tableSeparatorRegex = Regex("""^\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)+\|?$""")

internal fun parseMarkdownBlocks(lines: List<String>): List<MdBlock> {
    val result = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val leadingSpaces = raw.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 4 else 1 }
        val indentLevel = (leadingSpaces / 2).coerceAtMost(4)
        val trimmed = raw.trim()

        if (trimmed.isEmpty()) {
            if (result.lastOrNull() != MdBlock.SpacerBlock && result.isNotEmpty()) {
                result.add(MdBlock.SpacerBlock)
            }
            i++
            continue
        }

        // 1. Display Math Block: `$$ ... $$` (single-line or multi-line)
        if (trimmed.startsWith("$$")) {
            val afterOpen = trimmed.removePrefix("$$").trim()
            if (afterOpen.endsWith("$$") && afterOpen.length >= 2) {
                val expr = afterOpen.removeSuffix("$$").trim()
                if (expr.isNotEmpty()) {
                    result.add(MdBlock.MathBlock(expr))
                }
                i++
                continue
            }
            if (!afterOpen.contains("$$")) {
                val mathLines = mutableListOf<String>()
                if (afterOpen.isNotEmpty()) mathLines.add(afterOpen)
                i++
                while (i < lines.size) {
                    val cur = lines[i].trim()
                    if (cur.endsWith("$$")) {
                        val beforeClose = cur.removeSuffix("$$").trim()
                        if (beforeClose.isNotEmpty()) mathLines.add(beforeClose)
                        i++
                        break
                    }
                    mathLines.add(lines[i])
                    i++
                }
                val joined = mathLines.joinToString("\n").trim()
                if (joined.isNotEmpty()) result.add(MdBlock.MathBlock(joined))
                continue
            }
        }

        // 2. Display Math Block: `\[ ... \]` (single-line or multi-line)
        if (trimmed.startsWith("\\[")) {
            val afterOpen = trimmed.removePrefix("\\[").trim()
            if (afterOpen.endsWith("\\]") && afterOpen.length >= 2) {
                val expr = afterOpen.removeSuffix("\\]").trim()
                if (expr.isNotEmpty()) result.add(MdBlock.MathBlock(expr))
                i++
                continue
            }
            if (!afterOpen.contains("\\]")) {
                val mathLines = mutableListOf<String>()
                if (afterOpen.isNotEmpty()) mathLines.add(afterOpen)
                i++
                while (i < lines.size) {
                    val cur = lines[i].trim()
                    if (cur.endsWith("\\]")) {
                        val beforeClose = cur.removeSuffix("\\]").trim()
                        if (beforeClose.isNotEmpty()) mathLines.add(beforeClose)
                        i++
                        break
                    }
                    mathLines.add(lines[i])
                    i++
                }
                val joined = mathLines.joinToString("\n").trim()
                if (joined.isNotEmpty()) result.add(MdBlock.MathBlock(joined))
                continue
            }
        }

        // 3. Fenced Code Block (including ```latex / ```math / ```tex rendered as MathBlock!)
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            val code = codeLines.joinToString("\n")
            val lowerLang = lang.lowercase()
            if (lowerLang == "latex" || lowerLang == "math" || lowerLang == "tex") {
                val trimmedMath = code.trim()
                if (trimmedMath.isNotEmpty()) {
                    result.add(MdBlock.MathBlock(trimmedMath))
                }
            } else {
                result.add(MdBlock.CodeBlock(lang, code))
            }
            if (i < lines.size) i++
            continue
        }

        // 4. Divider
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            result.add(MdBlock.Divider)
            i++
            continue
        }

        // 5. Headings H1..H6
        val headingMatch = headingRegex.find(trimmed)
        if (headingMatch != null) {
            result.add(MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2]))
            i++
            continue
        }

        // 6. Blockquotes & Semantic Salt Halo Callouts (recursive!)
        if (trimmed.startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                val stripped = lines[i].trimStart().removePrefix(">").let { rest ->
                    if (rest.startsWith(" ")) rest.substring(1) else rest
                }
                quoteLines.add(stripped)
                i++
            }
            result.add(buildQuoteOrCallout(quoteLines))
            continue
        }

        // 7. GFM Pipe Table
        if (trimmed.contains("|") && i + 1 < lines.size && tableSeparatorRegex.matches(lines[i + 1].trim())) {
            val headers = splitTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().contains("|") && lines[i].trim().isNotEmpty()) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            if (headers.isNotEmpty()) {
                result.add(MdBlock.Table(headers, rows))
                continue
            }
        }

        // 8. Unordered list item (including task list `[ ]` / `[x]`)
        val bullet = bulletItemRegex.find(trimmed)
        if (bullet != null) {
            val content = bullet.groupValues[1]
                .replace(Regex("""^\[x\]\s+""", RegexOption.IGNORE_CASE), "☑ ")
                .replace(Regex("""^\[\s\]\s+"""), "☐ ")
            result.add(MdBlock.BulletItem(indentLevel, content))
            i++
            continue
        }

        // 9. Ordered list item
        val ordered = orderedItemRegex.find(trimmed)
        if (ordered != null) {
            result.add(MdBlock.OrderedItem(indentLevel, ordered.groupValues[1], ordered.groupValues[2]))
            i++
            continue
        }

        result.addAll(splitParagraphAndImages(trimmed))
        i++
    }
    return result
}

internal fun normalizeVaultImageRelPath(raw: String): String? {
    var cleaned = raw.trim()
    if (cleaned.isEmpty()) return null
    if (cleaned.startsWith("<")) {
        val close = cleaned.indexOf('>')
        if (close <= 1) return null
        cleaned = cleaned.substring(1, close).trim()
    } else {
        val quoteIdx = listOf(cleaned.indexOf(" \""), cleaned.indexOf(" '"))
            .filter { it >= 0 }
            .minOrNull()
        if (quoteIdx != null) {
            cleaned = cleaned.substring(0, quoteIdx).trim()
        }
    }
    cleaned = cleaned.replace('\\', '/').replace("%20", " ").trim()
    while (cleaned.startsWith("./")) {
        cleaned = cleaned.removePrefix("./")
    }
    cleaned = cleaned.trimStart('/')
    if (cleaned.isEmpty()) return null
    if (cleaned.contains("://") || cleaned.startsWith("data:", ignoreCase = true)) {
        return null
    }
    val segments = cleaned.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
        return null
    }
    return cleaned
}

private fun splitParagraphAndImages(line: String): List<MdBlock> {
    if (!line.contains("![")) {
        return listOf(MdBlock.Paragraph(line))
    }
    val out = mutableListOf<MdBlock>()
    var cursor = 0
    val n = line.length
    while (cursor < n) {
        val imgStart = line.indexOf("![", cursor)
        if (imgStart < 0) {
            val tail = line.substring(cursor).trim()
            if (tail.isNotEmpty()) out.add(MdBlock.Paragraph(tail))
            break
        }
        val closeBracket = line.indexOf(']', imgStart + 2)
        if (closeBracket < 0) {
            val rest = line.substring(cursor).trim()
            if (rest.isNotEmpty()) out.add(MdBlock.Paragraph(rest))
            break
        }
        if (closeBracket + 1 >= n || line[closeBracket + 1] != '(') {
            // Not a valid `![alt](path)` image syntax; preserve as text up through `]` and keep scanning.
            val chunk = line.substring(cursor, closeBracket + 1).trim()
            if (chunk.isNotEmpty()) out.add(MdBlock.Paragraph(chunk))
            cursor = closeBracket + 1
            continue
        }
        val sep = closeBracket
        val closeParen = line.indexOf(')', sep + 2)
        if (closeParen < 0) {
            val rest = line.substring(cursor).trim()
            if (rest.isNotEmpty()) out.add(MdBlock.Paragraph(rest))
            break
        }
        val before = line.substring(cursor, imgStart).trim()
        if (before.isNotEmpty()) {
            out.add(MdBlock.Paragraph(before))
        }
        val alt = line.substring(imgStart + 2, sep).trim()
        val target = line.substring(sep + 2, closeParen).trim()
        if (target.isNotEmpty()) {
            out.add(MdBlock.Image(alt = alt, path = target))
        } else {
            val rawSlice = line.substring(imgStart, closeParen + 1).trim()
            if (rawSlice.isNotEmpty()) out.add(MdBlock.Paragraph(rawSlice))
        }
        cursor = closeParen + 1
    }
    return if (out.isEmpty()) listOf(MdBlock.Paragraph(line)) else out
}

private fun buildQuoteOrCallout(quoteLines: List<String>): MdBlock {
    val firstNonEmptyIdx = quoteLines.indexOfFirst { it.isNotBlank() }
    if (firstNonEmptyIdx < 0) {
        return MdBlock.Blockquote(emptyList())
    }
    val firstLine = quoteLines[firstNonEmptyIdx].trim()
    val restLines = quoteLines.drop(firstNonEmptyIdx + 1)

    // Pattern A: New semantic callout `[!salt-amber] ...`, `[!NOTE] ...`, etc.
    val calloutMatch = calloutHeaderRegex.find(firstLine)
    if (calloutMatch != null) {
        val tag = calloutMatch.groupValues[1].lowercase()
        val customTitle = calloutMatch.groupValues[2].trim()
        val (kind, defaultTitle) = when (tag) {
            "salt-amber", "amber" -> CalloutKind.SaltAmber to "琥珀黄 · 概念扩充"
            "salt-glacier", "glacier" -> CalloutKind.SaltGlacier to "冰川蓝 · 提炼闪卡"
            "salt-mineral", "mineral" -> CalloutKind.SaltMineral to "矿石灰 · 笔迹清洗 OCR"
            "salt-emerald", "emerald" -> CalloutKind.SaltEmerald to "翡翠绿 · 苏格拉底诊断"
            "tip" -> CalloutKind.Tip to "提示"
            "warning", "caution" -> CalloutKind.Warning to "注意"
            else -> CalloutKind.Note to "批注"
        }
        val legacyCards = if (kind == CalloutKind.SaltGlacier) {
            tryExtractLegacyFlashcards(restLines.joinToString("\n"))
        } else {
            emptyList()
        }
        return MdBlock.Callout(
            kind = kind,
            title = customTitle.ifBlank { defaultTitle },
            children = if (legacyCards.isEmpty()) parseMarkdownBlocks(restLines) else emptyList(),
            legacyCards = legacyCards,
            hasCustomTitle = customTitle.isNotBlank(),
        )
    }

    // Pattern B: Legacy v0.1-alpha format `**Salt Halo (builtin.amber_expand)**`
    val legacyMatch = legacyHaloHeaderRegex.find(firstLine)
    if (legacyMatch != null) {
        val presetId = legacyMatch.groupValues[1].trim().lowercase()
        val isBuiltin = presetId.contains("amber") || presetId.contains("glacier") ||
            presetId.contains("mineral") || presetId.contains("emerald")
        val (kind, title) = when {
            presetId.contains("amber") -> CalloutKind.SaltAmber to "琥珀黄 · 概念扩充"
            presetId.contains("glacier") -> CalloutKind.SaltGlacier to "冰川蓝 · 提炼闪卡"
            presetId.contains("mineral") -> CalloutKind.SaltMineral to "矿石灰 · 笔迹清洗 OCR"
            presetId.contains("emerald") -> CalloutKind.SaltEmerald to "翡翠绿 · 苏格拉底诊断"
            else -> CalloutKind.SaltAmber to "Salt Halo · $presetId"
        }
        val legacyCards = if (kind == CalloutKind.SaltGlacier) {
            tryExtractLegacyFlashcards(restLines.joinToString("\n"))
        } else {
            emptyList()
        }
        return MdBlock.Callout(
            kind = kind,
            title = title,
            children = if (legacyCards.isEmpty()) parseMarkdownBlocks(restLines) else emptyList(),
            legacyCards = legacyCards,
            hasCustomTitle = !isBuiltin,
        )
    }

    // Standard recursive blockquote (supports headings, lists, code blocks, LaTeX, nested quotes!)
    return MdBlock.Blockquote(parseMarkdownBlocks(quoteLines))
}

private fun tryExtractLegacyFlashcards(raw: String): List<FlashcardDraftDto> {
    val trimmed = raw.trim()
    val start = trimmed.indexOf('[')
    val end = trimmed.lastIndexOf(']')
    if (start < 0 || end <= start) return emptyList()
    val candidate = trimmed.substring(start, end + 1)
    return runCatching {
        markdownJson.decodeFromString<List<FlashcardDraftDto>>(candidate)
            .filter { it.front.isNotBlank() && it.back.isNotBlank() }
    }.getOrDefault(emptyList())
}

private fun splitTableRow(line: String): List<String> =
    line.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split("|")
        .map { it.trim() }

val LocalOnOpenMaterial = staticCompositionLocalOf<((target: String) -> Unit)?> { null }
internal const val MATERIAL_LINK_SCHEME = "salt-material://"

internal data class MaterialLinkTarget(val materialId: String, val refId: String?)

internal fun parseMaterialLink(rawTarget: String): MaterialLinkTarget? {
    val target = rawTarget.trim()
    val value = if (target.startsWith(MATERIAL_LINK_SCHEME, ignoreCase = true)) {
        target.drop(MATERIAL_LINK_SCHEME.length)
    } else {
        target
    }
    val queryIdx = value.indexOf('?')
    val materialId = if (queryIdx >= 0) value.substring(0, queryIdx) else value
    val refId = if (queryIdx >= 0) {
        val params = value.substring(queryIdx + 1)
        if (!params.startsWith("ref=")) return null
        params.removePrefix("ref=")
    } else {
        null
    }
    if (!isValidMaterialLinkId(materialId)) return null
    if (refId != null && !isValidMaterialLinkId(refId)) return null
    return MaterialLinkTarget(materialId, refId)
}

internal fun parseMaterialDestinationStrict(destination: String): MaterialLinkTarget? {
    if (!destination.startsWith(MATERIAL_LINK_SCHEME, ignoreCase = true)) return null
    val value = destination.drop(MATERIAL_LINK_SCHEME.length)
    val queryIdx = value.indexOf('?')
    val materialId = if (queryIdx >= 0) value.substring(0, queryIdx) else value
    val refId = if (queryIdx >= 0) {
        val params = value.substring(queryIdx + 1)
        if (!params.startsWith("ref=")) return null
        params.removePrefix("ref=")
    } else {
        null
    }
    if (!isValidMaterialLinkId(materialId)) return null
    if (refId != null && !isValidMaterialLinkId(refId)) return null
    return MaterialLinkTarget(materialId, refId)
}

private fun isValidMaterialLinkId(id: String): Boolean {
    if (id.isEmpty()) return false
    for (ch in id) {
        if (ch.isWhitespace() || ch.isISOControl() || ch in "/\\#?&=:<>()") return false
    }
    if ('%' !in id) return true
    val bytes = ArrayList<Byte>(id.length)
    var index = 0
    while (index < id.length) {
        val ch = id[index]
        if (ch == '%') {
            val high = id.getOrNull(index + 1)?.digitToIntOrNull(16) ?: return false
            val low = id.getOrNull(index + 2)?.digitToIntOrNull(16) ?: return false
            bytes.add(((high shl 4) or low).toByte())
            index += 3
        } else {
            val utf8 = ch.toString().encodeToByteArray()
            for (b in utf8) bytes.add(b)
            index++
        }
    }
    val decoded = runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
        ?: return false
    return decoded.isNotBlank() && decoded.none(Char::isISOControl)
}

internal fun extractMaterialLinksFromMarkdown(markdown: String): List<com.saltnote.bridge.ParsedMaterialLinkDto> {
    val results = mutableListOf<com.saltnote.bridge.ParsedMaterialLinkDto>()
    val lines = splitLinesWithOffsets(markdown)
    var inFence = false
    var fenceChar = ' '
    var fenceLen = 0
    var prevBlankOrStart = true

    for ((lineStart, rawLine) in lines) {
        val lineNoCrLf = rawLine.trimEnd('\r', '\n')
        val trimmedStart = lineNoCrLf.trimStart(' ')
        val leadingSpaces = lineNoCrLf.length - trimmedStart.length
        if (inFence) {
            if (leadingSpaces <= 3 && trimmedStart.startsWith(fenceChar.toString().repeat(fenceLen)) &&
                trimmedStart.all { it == fenceChar || it == ' ' || it == '\t' }
            ) {
                inFence = false
                prevBlankOrStart = true
            }
            continue
        }
        if (leadingSpaces <= 3 && (trimmedStart.startsWith("```") || trimmedStart.startsWith("~~~"))) {
            val ch = trimmedStart[0]
            var count = 0
            while (count < trimmedStart.length && trimmedStart[count] == ch) count++
            val info = trimmedStart.substring(count)
            if (ch != '`' || '`' !in info) {
                inFence = true
                fenceChar = ch
                fenceLen = count
                prevBlankOrStart = false
                continue
            }
        }
        val isBlank = lineNoCrLf.isBlank()
        if (!isBlank && prevBlankOrStart && (leadingSpaces >= 4 || lineNoCrLf.startsWith('\t'))) {
            // Indented code block.
            continue
        }
        prevBlankOrStart = isBlank
        if (isBlank) continue

        // Scan inline content skipping code spans, escaped characters, and images.
        var i = 0
        val n = lineNoCrLf.length
        while (i < n) {
            when (val ch = lineNoCrLf[i]) {
                '\\' -> {
                    i += if (i + 1 < n) 2 else 1
                }
                '`' -> {
                    var tickLen = 0
                    while (i + tickLen < n && lineNoCrLf[i + tickLen] == '`') tickLen++
                    val close = findClosingBackticks(lineNoCrLf, i + tickLen, tickLen)
                    i = if (close >= 0) close + tickLen else i + tickLen
                }
                '!' -> {
                    if (i + 1 < n && lineNoCrLf[i + 1] == '[') {
                        val afterImg = findInlineLinkEnd(lineNoCrLf, i + 1)?.second
                        i = afterImg ?: (i + 2)
                    } else {
                        i++
                    }
                }
                '[' -> {
                    val parsed = findInlineLinkEnd(lineNoCrLf, i)
                    if (parsed != null) {
                        val (dest, nextIdx) = parsed
                        val target = parseMaterialDestinationStrict(dest)
                        if (target != null) {
                            val absUtf16 = lineStart + i
                            val scalarOffset = utf16ToScalarOffset(markdown, absUtf16)
                            results.add(
                                com.saltnote.bridge.ParsedMaterialLinkDto(
                                    materialId = target.materialId,
                                    refId = target.refId,
                                    charOffset = scalarOffset,
                                ),
                            )
                        }
                        i = nextIdx
                    } else {
                        i++
                    }
                }
                else -> i++
            }
        }
    }
    return results
}

private fun splitLinesWithOffsets(text: String): List<Pair<Int, String>> {
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<Pair<Int, String>>()
    var start = 0
    var i = 0
    while (i < text.length) {
        if (text[i] == '\n') {
            out.add(start to text.substring(start, i + 1))
            start = i + 1
        }
        i++
    }
    if (start < text.length) out.add(start to text.substring(start))
    return out
}

private fun findClosingBackticks(line: String, start: Int, count: Int): Int {
    var i = start
    while (i < line.length) {
        if (line[i] == '`') {
            var run = 0
            while (i + run < line.length && line[i + run] == '`') run++
            if (run == count) return i
            i += run
        } else {
            i++
        }
    }
    return -1
}

private fun findInlineLinkEnd(line: String, openBracket: Int): Pair<String, Int>? {
    var i = openBracket + 1
    var depth = 1
    while (i < line.length && depth > 0) {
        when (line[i]) {
            '\\' -> i += 2
            '`' -> {
                var run = 0
                while (i + run < line.length && line[i + run] == '`') run++
                val close = findClosingBackticks(line, i + run, run)
                i = if (close >= 0) close + run else i + run
            }
            '[' -> {
                depth++
                i++
            }
            ']' -> {
                depth--
                i++
            }
            else -> i++
        }
    }
    if (depth != 0 || i >= line.length || line[i] != '(') return null
    val destStart = i + 1
    var j = destStart
    var parenDepth = 0
    while (j < line.length) {
        val c = line[j]
        if (c == '\\' || c == '&') {
            // Escaped or entity-decoded destinations are never literal material schemes (matching pulldown-cmark Borrowed check).
            if (c == '\\') return null
        }
        when (c) {
            '(' -> parenDepth++
            ')' -> {
                if (parenDepth == 0) {
                    val rawDest = line.substring(destStart, j)
                    // Reject angle-bracketed or whitespace-padded destinations if literal check rejects them; trim optional title
                    val destOnly = rawDest.trim()
                    if (' ' in destOnly || '\t' in destOnly) {
                        val firstPart = destOnly.substringBefore(' ').substringBefore('\t')
                        val rest = destOnly.substring(firstPart.length).trim()
                        if ((rest.startsWith('"') && rest.endsWith('"')) || (rest.startsWith('\'') && rest.endsWith('\''))) {
                            return firstPart to (j + 1)
                        }
                        return null
                    }
                    return rawDest to (j + 1)
                }
                parenDepth--
            }
        }
        j++
    }
    return null
}

private fun utf16ToScalarOffset(text: String, utf16Index: Int): Int {
    val limit = utf16Index.coerceIn(0, text.length)
    var scalars = 0
    var i = 0
    while (i < limit) {
        val ch = text[i]
        if (ch.isHighSurrogate() && i + 1 < limit && text[i + 1].isLowSurrogate()) {
            i += 2
        } else {
            i++
        }
        scalars++
    }
    return scalars
}

internal fun AnnotatedString.Builder.appendMarkdownLink(
    label: String,
    url: String,
    linkColor: Color,
    onOpenMaterial: ((String) -> Unit)?,
) {
    val style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    if (parseMaterialDestinationStrict(url) != null) {
        withLink(
            LinkAnnotation.Clickable(
                tag = "salt-material",
                styles = TextLinkStyles(style = style.copy(fontWeight = FontWeight.Medium)),
            ) { onOpenMaterial?.invoke(url.drop(MATERIAL_LINK_SCHEME.length)) },
        ) { append(label) }
    } else {
        pushStyle(style)
        append(label)
        pop()
    }
}

internal fun AnnotatedString.Builder.appendMarkdownLinkAt(
    input: String,
    start: Int,
    linkColor: Color,
    onOpenMaterial: ((String) -> Unit)?,
): Int? {
    val label = StringBuilder()
    var end = start + 1
    while (end < input.length && input[end] != ']') {
        val char = input[end++]
        val next = input.getOrNull(end)
        if (char == '\\' && (next == '\\' || next == '[' || next == ']')) {
            label.append(next)
            end++
        } else {
            label.append(char)
        }
    }
    if (label.isEmpty() || input.getOrNull(end + 1) != '(') return null
    val urlEnd = input.indexOf(')', end + 2)
    if (urlEnd <= end + 2) return null
    appendMarkdownLink(label.toString(), input.substring(end + 2, urlEnd), linkColor, onOpenMaterial)
    return urlEnd + 1
}

/**
 * Pure non-math inline Markdown span parser (`**bold**`, `__bold__`, `*italic*`, `~~strike~~`, `` `code` ``, `[label](url)`).
 */
fun parseInlineMarkdown(
    input: String,
    codeBg: Color,
    codeFg: Color,
    linkColor: Color,
    monoFontFamily: FontFamily = FontFamily.Monospace,
    onOpenMaterial: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    val n = input.length
    while (i < n) {
        if (input[i] == '`') {
            val end = input.indexOf('`', i + 1)
            if (end > i + 1) {
                val content = input.substring(i + 1, end)
                pushStyle(
                    SpanStyle(
                        fontFamily = monoFontFamily,
                        background = codeBg,
                        color = codeFg,
                    ),
                )
                append(" $content ")
                pop()
                i = end + 1
                continue
            }
        }

        if (i + 1 < n && ((input[i] == '*' && input[i + 1] == '*') || (input[i] == '_' && input[i + 1] == '_'))) {
            val delim = input.substring(i, i + 2)
            val end = input.indexOf(delim, i + 2)
            if (end > i + 2) {
                val inner = input.substring(i + 2, end)
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(parseInlineMarkdown(inner, codeBg, codeFg, linkColor, monoFontFamily, onOpenMaterial))
                pop()
                i = end + 2
                continue
            }
        }

        if (i + 1 < n && input[i] == '~' && input[i + 1] == '~') {
            val end = input.indexOf("~~", i + 2)
            if (end > i + 2) {
                val inner = input.substring(i + 2, end)
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(parseInlineMarkdown(inner, codeBg, codeFg, linkColor, monoFontFamily, onOpenMaterial))
                pop()
                i = end + 2
                continue
            }
        }

        if (input[i] == '*' && (i + 1 >= n || input[i + 1] != ' ')) {
            val end = input.indexOf('*', i + 1)
            if (end > i + 1 && input[end - 1] != ' ') {
                val inner = input.substring(i + 1, end)
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(parseInlineMarkdown(inner, codeBg, codeFg, linkColor, monoFontFamily, onOpenMaterial))
                pop()
                i = end + 1
                continue
            }
        }

        if (input[i] == '!' && i + 1 < n && input[i + 1] == '[') {
            val end = findInlineLinkEnd(input, i + 1)?.second
            if (end != null) {
                append(input.substring(i, end))
                i = end
                continue
            }
        }

        if (input[i] == '[') {
            val end = appendMarkdownLinkAt(input, i, linkColor, onOpenMaterial)
            if (end != null) {
                i = end
                continue
            }
        }

        append(input[i])
        i++
    }
}
