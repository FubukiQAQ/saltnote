package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.state.SettingsCategory
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltExtendedColors
import com.saltnote.ui.theme.SaltTheme

data class SettingsSelectOption<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
    val badge: String? = null,
    val enabled: Boolean = true,
    val disabledReason: String? = null,
)

data class SettingsSelectSection<T>(
    val header: String? = null,
    val options: List<SettingsSelectOption<T>>,
)

@Composable
fun <T> SettingsSelectRow(
    label: String,
    selectedValue: T,
    selectedLabel: String,
    sections: List<SettingsSelectSection<T>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    supportingNote: String? = null,
    enabled: Boolean = true,
    isError: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val saltColors = SaltTheme.colors
    val triggerFocusRequester = remember { FocusRequester() }
    var triggerFocused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var restoreTriggerFocus by remember { mutableStateOf(false) }
    val options = sections.flatMap { it.options }
    val enabledValues = options.filter { it.enabled }.map { it.value }
    val itemFocus = remember(enabledValues) { enabledValues.associateWith { FocusRequester() } }
    val fallbackFocus = remember { FocusRequester() }
    var focusedIndex by remember { mutableStateOf(-1) }

    LaunchedEffect(expanded) {
        if (!expanded && restoreTriggerFocus) {
            withFrameNanos { }
            if (enabled) runCatching { triggerFocusRequester.requestFocus() }
            restoreTriggerFocus = false
        }
    }

    fun openMenu() {
        restoreTriggerFocus = true
        expanded = true
    }

    fun choose(value: T) {
        expanded = false
        onSelect(value)
    }

    Box(modifier.fillMaxWidth()) {
        val borderColor = when {
            isError -> colors.error
            triggerFocused || expanded -> saltColors.link
            else -> saltColors.controlLine
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = SaltContours.Control,
            color = saltColors.paper,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(SaltContours.Control)
                    .semantics { stateDescription = selectedLabel }
                    .focusRequester(triggerFocusRequester)
                    .onFocusChanged { triggerFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (enabled && event.type == KeyEventType.KeyDown && event.key in listOf(
                                Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionDown,
                            )
                        ) {
                            openMenu()
                            true
                        } else {
                            false
                        }
                    }
                    .focusable(enabled)
                    // Clickable contributes semantics and pointer input. The explicit target above owns focus.
                    .focusProperties { canFocus = false }
                    .clickable(enabled = enabled, role = Role.Button) {
                        if (expanded) expanded = false else openMenu()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    description?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        selectedLabel,
                        modifier = Modifier.clearAndSetSemantics { },
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isError) colors.error else colors.onSurface,
                    )
                    supportingNote?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) colors.error else colors.onSurfaceVariant,
                        )
                    }
                }
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 360.dp).widthIn(min = 240.dp, max = 420.dp),
            properties = PopupProperties(focusable = true),
        ) {
            val fallbackModifier = if (enabledValues.isEmpty()) {
                Modifier.focusRequester(fallbackFocus).focusable()
            } else {
                Modifier
            }
            Column(
                Modifier.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Escape -> {
                            expanded = false
                            true
                        }
                        Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                            if (focusedIndex in enabledValues.indices) choose(enabledValues[focusedIndex])
                            true
                        }
                        Key.DirectionUp, Key.DirectionDown, Key.Tab -> {
                            if (enabledValues.isNotEmpty()) {
                                val backwards = event.key == Key.DirectionUp ||
                                    (event.key == Key.Tab && event.isShiftPressed)
                                val nextIndex = when {
                                    focusedIndex !in enabledValues.indices -> if (backwards) enabledValues.lastIndex else 0
                                    backwards && focusedIndex == 0 -> enabledValues.lastIndex
                                    !backwards && focusedIndex == enabledValues.lastIndex -> 0
                                    backwards -> focusedIndex - 1
                                    else -> focusedIndex + 1
                                }
                                runCatching { itemFocus.getValue(enabledValues[nextIndex]).requestFocus() }
                            }
                            true
                        }
                        else -> false
                    }
                }.then(fallbackModifier),
            ) {
                sections.forEachIndexed { sectionIndex, section ->
                    if (sectionIndex > 0) {
                        SaltHairlineDivider(modifier = Modifier.padding(vertical = 4.dp))
                    }
                    section.header?.let { header ->
                        Text(
                            header,
                            Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    section.options.forEach { option ->
                        val isSelected = option.value == selectedValue
                        val focusModifier = itemFocus[option.value]?.let { requester ->
                            Modifier.focusRequester(requester).onFocusChanged {
                                if (it.isFocused) focusedIndex = enabledValues.indexOf(option.value)
                            }
                        } ?: Modifier
                        DropdownMenuItem(
                            text = {
                                Column(
                                    Modifier.padding(vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(option.title)
                                    option.subtitle?.let { SettingsSubtitle(it) }
                                    if (!option.enabled) option.disabledReason?.let { SettingsSubtitle(it) }
                                    option.badge?.let { SettingsBadge(it, saltColors.energyCobalt) }
                                }
                            },
                            onClick = { choose(option.value) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .background(if (isSelected) saltColors.energyCobalt.soft else Color.Transparent)
                                .semantics { selected = isSelected }
                                .then(focusModifier),
                            enabled = option.enabled,
                            trailingIcon = if (isSelected) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.primary) }
                            } else {
                                null
                            },
                        )
                    }
                }
            }

            LaunchedEffect(expanded, enabledValues) {
                if (expanded) {
                    val initialFocus = itemFocus[selectedValue] ?: itemFocus.values.firstOrNull()
                    withFrameNanos { }
                    runCatching { (initialFocus ?: fallbackFocus).requestFocus() }
                }
            }
        }
    }
}

@Composable
fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            subtitle?.let { SettingsSubtitle(it) }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun SettingsRadioOptionRow(
    title: String,
    description: String,
    selected: Boolean,
    energy: SaltEnergyPair,
    onSelect: () -> Unit,
    enabled: Boolean = true,
) {
    Surface(
        shape = SaltContours.Control,
        color = if (selected) SaltTheme.colors.selected else SaltTheme.colors.subtle,
        contentColor = if (selected) SaltTheme.colors.onSelected else SaltTheme.colors.body,
        border = BorderStroke(1.dp, if (selected) SaltTheme.colors.link else SaltTheme.colors.divider),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect,
            ).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun UnsavedSettingsBanner(
    message: String,
    errorMessage: String?,
    isSaving: Boolean,
    saveLabel: String,
    discardLabel: String,
    onDiscard: () -> Unit,
    onSave: () -> Unit,
) {
    val energy = SaltTheme.colors.energyAmber
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = energy.soft,
        contentColor = energy.onSoft,
        shape = SaltContours.Card,
        border = BorderStroke(1.dp, energy.border),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(message, style = MaterialTheme.typography.titleSmall)
            errorMessage?.let {
                Text(
                    "${LocalSaltStrings.current.v071BetaStrings.saveFailedTitle} · $it",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onDiscard,
                    modifier = Modifier.heightIn(min = 48.dp),
                    enabled = !isSaving,
                    shape = SaltContours.Control,
                    colors = ButtonDefaults.textButtonColors(contentColor = energy.onSoft),
                ) { Text(discardLabel) }
                Button(
                    onClick = onSave,
                    modifier = Modifier.heightIn(min = 48.dp),
                    enabled = !isSaving,
                    shape = SaltContours.Control,
                    colors = ButtonDefaults.buttonColors(containerColor = energy.onSoft, contentColor = energy.soft),
                ) { Text(saveLabel) }
            }
        }
    }
}

@Composable
fun SettingsInlineErrorRetry(
    message: String,
    errorMessage: String,
    onRetry: () -> Unit,
) {
    val labels = LocalSaltStrings.current.v071BetaStrings
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = SaltContours.Card,
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(labels.saveFailedTitle, style = MaterialTheme.typography.titleSmall)
                Text(message, style = MaterialTheme.typography.bodySmall)
                if (errorMessage.isNotBlank()) Text(errorMessage, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(
                onClick = onRetry,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) { Text(labels.retryAction) }
        }
    }
}

@Composable
internal fun SettingsBadge(label: String, energy: SaltEnergyPair) {
    Surface(shape = SaltContours.Badge, color = energy.soft, contentColor = energy.onSoft) {
        Text(label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun SettingsSubtitle(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal val SettingsCategory.icon: ImageVector
    get() = when (this) {
        SettingsCategory.General -> Icons.Rounded.Settings
        SettingsCategory.AiModels -> Icons.Rounded.Key
        SettingsCategory.Intelligence -> Icons.Rounded.Psychology
        SettingsCategory.StorageAndEditor -> Icons.Rounded.FolderOpen
        SettingsCategory.About -> Icons.Rounded.Info
    }

internal fun SettingsCategory.energy(colors: SaltExtendedColors): SaltEnergyPair = when (this) {
    SettingsCategory.General -> colors.energyMineral
    SettingsCategory.AiModels -> colors.energyCobalt
    SettingsCategory.Intelligence -> colors.energyEmerald
    SettingsCategory.StorageAndEditor -> colors.energyAmber
    SettingsCategory.About -> colors.energyCobalt
}

internal fun SettingsCategory.title(strings: SaltStrings): String = with(strings.v05BetaStrings) {
    when (this@title) {
        SettingsCategory.General -> settingsCategoryGeneral
        SettingsCategory.AiModels -> settingsCategoryAi
        SettingsCategory.Intelligence -> settingsCategoryIntelligence
        SettingsCategory.StorageAndEditor -> settingsCategoryStorageEditor
        SettingsCategory.About -> settingsCategoryAbout
    }
}

internal fun SettingsCategory.summary(strings: SaltStrings): String = with(strings.v071BetaStrings) {
    when (this@summary) {
        SettingsCategory.General -> generalSummary
        SettingsCategory.AiModels -> aiServicesSummary
        SettingsCategory.Intelligence -> intelligenceSummary
        SettingsCategory.StorageAndEditor -> storageEditorSummary
        SettingsCategory.About -> SALTNOTE_VERSION_LABEL
    }
}
