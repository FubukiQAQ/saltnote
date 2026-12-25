package com.saltnote.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

enum class SaltActionVariant {
    Primary,
    Secondary,
    Text,
    Danger,
}

@Composable
fun SaltAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: SaltActionVariant = SaltActionVariant.Primary,
    icon: ImageVector? = null,
    trailingKeycap: String? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    compact: Boolean = false,
) {
    val colors = SaltTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val isInteractive = enabled && !loading
    val minHeight = if (compact) 48.dp else 40.dp
    val hPad = if (compact) 18.dp else 16.dp

    val containerColor = when (variant) {
        SaltActionVariant.Primary -> when {
            !isInteractive -> colors.primary.copy(alpha = 0.45f)
            pressed -> colors.primaryHover
            hovered -> colors.primaryHover
            else -> colors.primary
        }
        SaltActionVariant.Secondary -> when {
            !isInteractive -> colors.subtle
            pressed -> colors.body.copy(alpha = 0.10f)
            hovered -> colors.body.copy(alpha = 0.06f)
            else -> colors.card
        }
        SaltActionVariant.Text -> when {
            !isInteractive -> Color.Transparent
            pressed -> colors.body.copy(alpha = 0.10f)
            hovered -> colors.body.copy(alpha = 0.06f)
            else -> Color.Transparent
        }
        SaltActionVariant.Danger -> when {
            !isInteractive -> colors.error.copy(alpha = 0.45f)
            pressed -> colors.error.copy(alpha = 0.88f)
            hovered -> colors.error.copy(alpha = 0.92f)
            else -> colors.error
        }
    }

    val contentColor = when (variant) {
        SaltActionVariant.Primary -> colors.onPrimary
        SaltActionVariant.Secondary -> if (isInteractive) colors.title else colors.tertiary
        SaltActionVariant.Text -> if (isInteractive) colors.link else colors.tertiary
        SaltActionVariant.Danger -> colors.onError
    }

    val borderStroke = when {
        focused -> BorderStroke(2.dp, colors.link)
        variant == SaltActionVariant.Secondary -> BorderStroke(1.dp, if (isInteractive) colors.border else colors.divider)
        else -> null
    }

    Surface(
        onClick = onClick,
        enabled = isInteractive,
        interactionSource = interactionSource,
        modifier = modifier.heightIn(min = minHeight),
        shape = SaltContours.Control,
        color = containerColor,
        contentColor = contentColor,
        border = borderStroke,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = hPad, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = contentColor,
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = contentColor,
                )
            }
            Text(
                text = label,
                style = SaltTheme.textStyles.uiTitle.copy(
                    fontWeight = if (variant == SaltActionVariant.Primary || variant == SaltActionVariant.Danger) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Medium
                    },
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!trailingKeycap.isNullOrBlank()) {
                Surface(
                    shape = SaltContours.Micro,
                    color = contentColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, contentColor.copy(alpha = 0.28f)),
                ) {
                    Text(
                        text = trailingKeycap,
                        style = SaltTheme.textStyles.meta.saltTabularNums(),
                        color = contentColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SaltIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    compact: Boolean = false,
    tint: Color? = null,
) {
    val colors = SaltTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val minTouch = if (compact) 48.dp else 34.dp
    val iconSize = if (compact) 21.dp else 18.dp
    val bg = when {
        !enabled -> Color.Transparent
        selected -> colors.selected
        pressed -> colors.body.copy(alpha = 0.11f)
        hovered -> colors.body.copy(alpha = 0.06f)
        else -> Color.Transparent
    }
    val fg = tint ?: when {
        !enabled -> colors.tertiary.copy(alpha = 0.6f)
        selected -> colors.onSelected
        else -> colors.secondary
    }

    Box(
        modifier = modifier
            .sizeIn(minWidth = minTouch, minHeight = minTouch)
            .clip(SaltContours.Control)
            .background(bg)
            .then(if (focused) Modifier.border(2.dp, colors.link, SaltContours.Control) else Modifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                this.contentDescription = contentDescription
                if (selected) this.selected = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun SaltSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    clearDescription: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    shortcutHint: String? = null,
    onEscape: (() -> Unit)? = null,
) {
    val colors = SaltTheme.colors
    val minHeight = if (compact) 48.dp else 36.dp
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight),
        shape = SaltContours.Control,
        color = colors.paper,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = colors.secondary,
                modifier = Modifier.size(17.dp),
            )
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = SaltTheme.textStyles.uiBody,
                        color = colors.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = SaltTheme.textStyles.uiBody.copy(color = colors.title),
                    cursorBrush = SolidColor(colors.link),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                                if (value.isNotEmpty()) {
                                    onValueChange("")
                                    true
                                } else if (onEscape != null) {
                                    onEscape()
                                    true
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                        },
                )
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(if (compact) 36.dp else 24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = clearDescription,
                        tint = colors.secondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else if (!shortcutHint.isNullOrBlank()) {
                SaltKeycapHint(keys = shortcutHint)
            }
        }
    }
}

@Composable
fun <T> SaltSegment(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = SaltTheme.colors
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    if (compact) {
        Row(
            modifier = modifier
                .selectableGroup()
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown || options.isEmpty()) return@onPreviewKeyEvent false
                    when (ev.key) {
                        Key.DirectionLeft -> {
                            onSelect(options[(selectedIdx - 1 + options.size) % options.size].first)
                            true
                        }
                        Key.DirectionRight -> {
                            onSelect(options[(selectedIdx + 1) % options.size].first)
                            true
                        }
                        else -> false
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { (value, label) ->
                val isSelected = value == selected
                Column(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(SaltContours.Control)
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            onClick = { onSelect(value) },
                        )
                        .padding(horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = label,
                        style = SaltTheme.textStyles.uiBody.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isSelected) colors.link else colors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(24.dp)
                            .height(2.dp)
                            .background(if (isSelected) colors.link else Color.Transparent, SaltContours.Micro),
                    )
                }
            }
        }
    } else {
        Surface(
            modifier = modifier.selectableGroup(),
            shape = SaltContours.Control,
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.divider),
        ) {
            Row(
                modifier = Modifier
                    .padding(3.dp)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown || options.isEmpty()) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.DirectionLeft -> {
                                onSelect(options[(selectedIdx - 1 + options.size) % options.size].first)
                                true
                            }
                            Key.DirectionRight -> {
                                onSelect(options[(selectedIdx + 1) % options.size].first)
                                true
                            }
                            else -> false
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                options.forEach { (value, label) ->
                    val isSelected = value == selected
                    Box(
                        modifier = Modifier
                            .then(if (compact) Modifier.weight(1f, fill = false) else Modifier)
                            .heightIn(min = 30.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (isSelected) colors.paper else Color.Transparent)
                            .then(
                                if (isSelected) {
                                    Modifier.border(1.dp, colors.divider, RoundedCornerShape(5.dp))
                                } else {
                                    Modifier
                                },
                            )
                            .selectable(
                                selected = isSelected,
                                role = Role.Tab,
                                onClick = { onSelect(value) },
                            )
                            .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = SaltTheme.textStyles.meta.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (isSelected) colors.onSelected else colors.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SaltSection(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    showBottomDivider: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = SaltTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = SaltTheme.textStyles.uiTitle,
                color = colors.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (trailing != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    content = trailing,
                )
            }
        }
        content()
        if (showBottomDivider) {
            Spacer(Modifier.height(12.dp))
            SaltHairlineDivider()
        }
    }
}

@Composable
fun SaltNoteRow(
    title: String,
    typeLabel: String,
    timestamp: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    isPrivate: Boolean = false,
    compact: Boolean = false,
    previewContent: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = SaltTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (compact) 74.dp else 82.dp)
                .background(if (hovered) colors.subtle.copy(alpha = 0.6f) else Color.Transparent)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 12.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
        ) {
            if (previewContent != null) {
                Surface(
                    shape = SaltContours.Micro,
                    color = colors.subtle,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.size(
                        width = if (compact) 64.dp else 80.dp,
                        height = if (compact) 50.dp else 58.dp,
                    ),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        previewContent()
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = SaltTheme.textStyles.uiTitle,
                        color = colors.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isPrivate) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = colors.caution,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = typeLabel,
                        style = SaltTheme.textStyles.meta,
                        color = colors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text("·", style = SaltTheme.textStyles.meta, color = colors.tertiary)
                        Text(
                            text = subtitle,
                            style = SaltTheme.textStyles.meta,
                            color = colors.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
            if (timestamp.isNotBlank()) {
                Text(
                    text = timestamp,
                    style = SaltTheme.textStyles.meta.saltTabularNums(),
                    color = colors.tertiary,
                    maxLines = 1,
                )
            }
            trailing?.invoke()
        }
        SaltHairlineDivider()
    }
}

@Composable
fun SaltLinearProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 5.dp,
    fillColor: Color = SaltTheme.colors.primary,
    trackColor: Color = SaltTheme.colors.track,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(SaltContours.Pill)
            .background(trackColor)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
            },
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(SaltContours.Pill)
                    .background(fillColor),
            )
        }
    }
}

@Composable
fun SaltSegmentedReviewProgress(
    totalCount: Int,
    completedCount: Int,
    currentIndex: Int,
    modifier: Modifier = Modifier,
) {
    val colors = SaltTheme.colors
    val safeTotal = totalCount.coerceAtLeast(1)
    val safeCompleted = completedCount.coerceIn(0, safeTotal)
    if (safeTotal > 24) {
        SaltLinearProgress(
            progress = safeCompleted.toFloat() / safeTotal.toFloat(),
            fillColor = colors.progressDone,
            trackColor = colors.track,
            modifier = modifier,
        )
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(safeCompleted.toFloat(), 0f..safeTotal.toFloat(), safeTotal)
            },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (i in 0 until safeTotal) {
            val segColor = when {
                i < safeCompleted -> colors.progressDone
                i == currentIndex -> colors.link
                else -> colors.track
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(segColor),
            )
        }
    }
}

enum class SaltCalloutTone {
    Note,
    Info,
    Success,
    Warning,
    Error,
}

@Composable
fun SaltCallout(
    title: String,
    modifier: Modifier = Modifier,
    tone: SaltCalloutTone = SaltCalloutTone.Note,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = SaltTheme.colors
    val (bg, accent, titleColor, icon) = when (tone) {
        SaltCalloutTone.Note -> QuadCallout(colors.note, colors.caution, colors.onNote, Icons.Rounded.Info)
        SaltCalloutTone.Info -> QuadCallout(colors.selected, colors.link, colors.onSelected, Icons.Rounded.Info)
        SaltCalloutTone.Success -> QuadCallout(colors.ratingEasyBg, colors.success, colors.ratingEasyFg, Icons.Rounded.CheckCircleOutline)
        SaltCalloutTone.Warning -> QuadCallout(colors.ratingHardBg, colors.caution, colors.ratingHardFg, Icons.Rounded.WarningAmber)
        SaltCalloutTone.Error -> QuadCallout(colors.ratingAgainBg, colors.error, colors.ratingAgainFg, Icons.Rounded.ErrorOutline)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp, topEnd = 8.dp, bottomEnd = 8.dp),
        color = bg,
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(accent),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = titleColor, modifier = Modifier.size(16.dp))
                    Text(
                        text = title,
                        style = SaltTheme.textStyles.uiBody.copy(fontWeight = FontWeight.SemiBold),
                        color = titleColor,
                    )
                }
                content()
            }
        }
    }
}

private data class QuadCallout(
    val bg: Color,
    val accent: Color,
    val titleColor: Color,
    val icon: ImageVector,
)

@Composable
fun SaltFeedbackBanner(
    message: String,
    modifier: Modifier = Modifier,
    tone: SaltCalloutTone = SaltCalloutTone.Warning,
    detail: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = SaltTheme.colors
    val (bg, border, fg) = when (tone) {
        SaltCalloutTone.Error -> Triple(colors.ratingAgainBg, colors.ratingAgainBorder, colors.ratingAgainFg)
        SaltCalloutTone.Warning, SaltCalloutTone.Note -> Triple(colors.ratingHardBg, colors.ratingHardBorder, colors.ratingHardFg)
        SaltCalloutTone.Success -> Triple(colors.ratingEasyBg, colors.ratingEasyBorder, colors.ratingEasyFg)
        SaltCalloutTone.Info -> Triple(colors.ratingGoodBg, colors.ratingGoodBorder, colors.ratingGoodFg)
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = SaltContours.Block,
        color = bg,
        border = BorderStroke(1.dp, border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = message,
                    style = SaltTheme.textStyles.uiBody.copy(fontWeight = FontWeight.Medium),
                    color = fg,
                )
                if (!detail.isNullOrBlank()) {
                    Text(
                        text = detail,
                        style = SaltTheme.textStyles.meta,
                        color = fg.copy(alpha = 0.85f),
                    )
                }
            }
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel, color = fg, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
