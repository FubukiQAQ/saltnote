package com.saltnote.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.state.AutoSyncStateKind
import com.saltnote.ui.state.AutoSyncStatus
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltMotion
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

val LocalSaltCompactBottomBarInset = staticCompositionLocalOf { 0.dp }

/**
 * Material 3 FilterChip hardened against Compose Multiplatform / Skia hover-shadow artifacts.
 */
@Composable
fun SaltFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    selectedContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    selectedLabelColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    energy: SaltEnergyPair? = null,
) {
    val selectedInk = energy?.onSoft ?: selectedLabelColor
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier,
        enabled = enabled,
        shape = SaltContours.Pill,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = SaltTheme.colors.surfaceSection,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedContainerColor = energy?.soft ?: selectedContainerColor,
            selectedLabelColor = selectedInk,
            selectedLeadingIconColor = selectedInk,
            selectedTrailingIconColor = selectedInk,
        ),
        elevation = FilterChipDefaults.filterChipElevation(
            elevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            draggedElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = selected,
            borderColor = SaltTheme.colors.hairlineDivider,
            selectedBorderColor = energy?.border ?: Color.Transparent,
            borderWidth = 1.dp,
        ),
    )
}

/**
 * Material 3 AssistChip with solid surface container and zero hover-elevation shadow bleed.
 */
@Composable
fun SaltAssistChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    border: BorderStroke? = null,
    energy: SaltEnergyPair? = null,
) {
    AssistChip(
        onClick = onClick,
        label = label,
        modifier = modifier,
        enabled = enabled,
        shape = SaltContours.Pill,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = energy?.soft ?: SaltTheme.colors.surfaceSection,
            labelColor = energy?.onSoft ?: MaterialTheme.colorScheme.onSurface,
            leadingIconContentColor = energy?.onSoft ?: MaterialTheme.colorScheme.primary,
            trailingIconContentColor = energy?.onSoft ?: MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        elevation = AssistChipDefaults.assistChipElevation(
            elevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            draggedElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        border = border ?: AssistChipDefaults.assistChipBorder(
            enabled = enabled,
            borderColor = energy?.border ?: SaltTheme.colors.hairlineDivider,
            borderWidth = 1.dp,
        ),
    )
}

const val SaltPanelDurationMs: Int = SaltMotion.PanelDurationMs

fun saltPanelEnter(expandFrom: Alignment.Horizontal): EnterTransition =
    SaltMotion.panelEnter(expandFrom)

fun saltPanelExit(shrinkTowards: Alignment.Horizontal): ExitTransition =
    SaltMotion.panelExit(shrinkTowards)

@Composable
fun SaltFloatingPill(
    modifier: Modifier = Modifier,
    shape: Shape = SaltContours.Pill,
    shadowElevation: Dp = 4.dp,
    borderColor: Color = SaltTheme.colors.floatingChromeBorder,
    containerColor: Color = SaltTheme.colors.floatingChromeBg,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor.opaqueForSaltShadow(shadowElevation),
        shadowElevation = shadowElevation,
        tonalElevation = 0.dp,
        border = BorderStroke(1.dp, borderColor),
        content = content,
    )
}

@Composable
fun SaltTonalSection(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    containerColor: Color = SaltTheme.colors.surfaceSection,
    borderColor: Color = SaltTheme.colors.cardBorderSubtle,
    contentPadding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun SaltSectionHeader(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) = SaltSectionHeader(icon, title, modifier, badgeText, energy = null, trailing = trailing)

@Composable
fun SaltSectionHeader(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    energy: SaltEnergyPair? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
        ) {
            if (energy != null) {
                SaltFacetIcon(icon = icon, energy = energy)
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!badgeText.isNullOrBlank()) {
                Surface(
                    shape = SaltContours.Pill,
                    color = energy?.soft ?: MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall.saltTabularNums(),
                        color = energy?.onSoft ?: MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailing,
            )
        }
    }
}

@Composable
fun SaltEmptyState(
    icon: ImageVector,
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SaltTheme.colors.surfaceSubtle, SaltContours.Card)
            .padding(horizontal = 16.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SaltFacetIcon(
            icon = icon,
            energy = SaltTheme.colors.energyMineral,
            active = false,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun SaltKeycapHint(
    keys: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = SaltContours.Badge,
        color = SaltTheme.colors.surfaceSubtle,
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
    ) {
        Text(
            text = keys,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = SaltTheme.fonts.mono,
            ).saltTabularNums(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun SaltHairlineDivider(
    modifier: Modifier = Modifier,
) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = SaltTheme.colors.hairlineDivider,
    )
}

/**
 * Compact clickable Surface without Material 3's 48.dp minimumInteractiveComponentSize inflation,
 * keeping pills, segmented tabs, and floating toolbar chips sleek and consistently padded.
 */
@Composable
fun SaltCompactSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = SaltContours.Chip,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    border: BorderStroke? = null,
    shadowElevation: Dp = 0.dp,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = color.opaqueForSaltShadow(shadowElevation),
        contentColor = contentColor,
        border = border,
        shadowElevation = shadowElevation,
        tonalElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = contentAlignment,
        ) {
            content()
        }
    }
}

@Composable
fun <T> SaltSegmentedPill(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = SaltContours.Pill,
        color = SaltTheme.colors.surfaceSubtle,
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { (value, label) ->
                val isSelected = value == selected
                SaltCompactSurface(
                    onClick = { onSelect(value) },
                    shape = SaltContours.Pill,
                    color = if (isSelected) SaltTheme.colors.surfaceSection else Color.Transparent,
                    border = if (isSelected) BorderStroke(1.dp, SaltTheme.colors.hairlineDivider) else null,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

/**
 * Calm, unobtrusive status pill displaying background Salt Inbox / Vault auto-sync state.
 * Tapping triggers an immediate best-effort sync pass.
 */
@Composable
fun AutoSyncStatusPill(
    status: AutoSyncStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val isSyncing = status.kind == AutoSyncStateKind.Syncing
    val (label, energy) = when (status.kind) {
        AutoSyncStateKind.Syncing -> strings.autoSyncStatusSyncing to colors.energyCobalt
        AutoSyncStateKind.Synced -> strings.autoSyncStatusSynced to colors.energyEmerald
        AutoSyncStateKind.PendingOffline -> strings.autoSyncStatusPending to colors.energyAmber
        AutoSyncStateKind.Error -> strings.autoSyncStatusError to colors.energyCoral
        AutoSyncStateKind.Idle -> strings.autoSyncStatusIdle to colors.energyMineral
    }
    SaltCompactSurface(
        onClick = onClick,
        modifier = modifier,
        shape = SaltContours.Pill,
        color = colors.surfaceSection,
        border = BorderStroke(1.dp, colors.hairlineDivider),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SaltLuminousOrb(
                color = energy.core,
                luminousColor = energy.luminous,
                pulsing = isSyncing,
                size = 11.dp,
                modifier = if (isSyncing) Modifier.progressSemantics() else Modifier,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun SaltRenameItemDialog(
    title: String,
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    var name by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(strings.nameLabel) },
                singleLine = true,
                shape = SaltContours.Chip,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.trim().isNotEmpty(),
                shape = SaltContours.Pill,
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) {
                Text(strings.cancel)
            }
        },
    )
}

@Composable
internal fun SaltConfirmDeleteDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(title) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = SaltContours.Pill,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(strings.confirmDelete)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Pill) {
                Text(strings.cancel)
            }
        },
    )
}
