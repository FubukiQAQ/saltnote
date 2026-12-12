package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.DiscoveredModelDto
import com.saltnote.ui.components.SaltEnergyProgressBar
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltSectionHeader
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.SaltStrings
import com.saltnote.ui.i18n.SaltV071BetaStrings
import com.saltnote.ui.state.AddProviderDraft
import com.saltnote.ui.state.ConnectionModelPickerDraft
import com.saltnote.ui.state.ModelDiscoveryState
import com.saltnote.ui.state.ProviderConnectionGroup
import com.saltnote.ui.state.ProviderModelEntry
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.defaultBaseUrlForProtocol
import com.saltnote.ui.state.sanitizeProviderBaseUrlForStorage
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltTheme

@Composable
internal fun SettingsAiModelsSection(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val settings = state.settingsState
    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Settings, title = labels.defaultModelsTitle, energy = energy)
        val providersById = settings.flattenedProviders.associateBy { it.id }
        val sections = settings.connections.map { group ->
            val keySaved = rememberSavedConnectionKey(state, group.apiKeyRef)
            SettingsSelectSection(
                header = group.displayHeading(strings),
                options = group.models.map { entry ->
                    val catalogModel = settings.discoveredMetadataForModel(group.groupId, entry.model)
                    val verified = settings.testRecords[entry.id]?.result?.ok == true && !settings.isTestResultStale(entry.id)
                    val status = buildList {
                        add(group.name)
                        if (group.apiKeyRef.isNotBlank() || (!group.isLocalEndpoint() && group.kind != "ollama_local")) {
                            add(if (keySaved) labels.keySavedStatus else labels.keyNotSavedStatus)
                        }
                        addAll(labels.capabilityLabels(catalogModel))
                        if (catalogModel != null) add(labels.catalogListedBadge)
                        if (verified) add(labels.connectivityVerifiedBadge)
                    }
                    SettingsSelectOption(entry.id, entry.model, subtitle = status.joinToString(" · "))
                },
            )
        }

        val routing = listOf(
            Triple(strings.defaultTextLabel, settings.defaultTextId, { id: String -> settings.defaultTextId = id }),
            Triple(strings.defaultVisionLabel, settings.defaultVisionId, { id: String -> settings.defaultVisionId = id }),
            Triple(strings.defaultAudioLabel, settings.defaultAudioId, { id: String -> settings.defaultAudioId = id }),
        )
        routing.forEach { (title, id, update) ->
            val selected = providersById[id]
            SettingsSelectRow(
                label = title,
                selectedValue = id,
                selectedLabel = selected?.let { "${it.name} · ${it.model}" } ?: labels.modelUnavailable,
                sections = sections,
                onSelect = update,
                enabled = providersById.isNotEmpty(),
                isError = selected == null,
                supportingNote = if (selected == null) labels.modelUnavailableHint else null,
            )
        }
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Key, title = labels.providersAndModelsTitle, energy = energy)
        if (settings.addProviderDraft.isOpen) {
            AddProviderCard(state, energy)
        } else {
            FilledTonalButton(
                onClick = { settings.addProviderDraft = AddProviderDraft(isOpen = true) },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text(labels.addProviderAction) }
        }
        settings.connections.forEach { group ->
            key(state.client, group.groupId) {
                ProviderConnectionCard(state, group, energy)
            }
        }
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.NetworkCheck, title = labels.localAndLanSectionTitle, energy = energy)
        SettingsSwitchRow(
            title = strings.saltRelayTitle,
            subtitle = strings.saltRelaySubtitle,
            checked = settings.saltRelayEnabled,
            onCheckedChange = { settings.saltRelayEnabled = it },
        )
        ProviderUrlField(strings.localWhisperUrlLabel, settings.localWhisperUrl) { settings.localWhisperUrl = it }
    }
}

@Composable
private fun AddProviderCard(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val settings = state.settingsState
    val draft = settings.addProviderDraft
    val url = sanitizeProviderBaseUrlForStorage(draft.baseUrl)
    val canConfirm = draft.name.isNotBlank() && url.isNotBlank() &&
        (draft.selectedModelIds.isNotEmpty() || draft.manualModelInput.trim().isNotEmpty())
    val selectedIds = draft.selectedModelIds.toSet()

    SaltTonalSection(containerColor = SaltTheme.colors.surfaceSubtle, contentPadding = 12.dp) {
        ConnectionNameField(draft.name) { settings.addProviderDraft = draft.copy(name = it) }
        ProtocolSelect(draft.kind) { kind ->
            if (kind != draft.kind) {
                settings.addProviderDraft = draft.copy(
                    kind = kind,
                    baseUrl = draft.baseUrl.forProtocolChange(draft.kind, kind),
                    discovery = ModelDiscoveryState(),
                )
            }
        }
        ProviderUrlField(strings.apiUrlLabel, draft.baseUrl) {
            settings.addProviderDraft = draft.copy(baseUrl = it, discovery = ModelDiscoveryState())
        }
        ProviderSecretField(
            value = draft.apiKeyDraft,
            onValueChange = { settings.addProviderDraft = draft.copy(apiKeyDraft = it, discovery = ModelDiscoveryState()) },
            hint = if (draft.kind == "ollama_local") labels.localNoKeyNeeded else null,
        )
        ModelDiscoveryPanel(
            discovery = draft.discovery,
            canFetch = url.isNotBlank(),
            search = draft.catalogSearch,
            onSearch = { settings.addProviderDraft = draft.copy(catalogSearch = it) },
            checkedIds = selectedIds,
            onCheck = { id, checked ->
                settings.addProviderDraft = draft.copy(
                    selectedModelIds = if (checked) (draft.selectedModelIds + id).distinct() else draft.selectedModelIds - id,
                )
            },
            onFetch = state::discoverModelsForNewProvider,
            energy = energy,
        )
        ManualModelEntry(
            value = draft.manualModelInput,
            existingIds = selectedIds,
            onValueChange = { settings.addProviderDraft = draft.copy(manualModelInput = it) },
            onAdd = {
                settings.addProviderDraft = draft.copy(
                    selectedModelIds = draft.selectedModelIds + it,
                    manualModelInput = "",
                )
            },
        )
        if (selectedIds.isNotEmpty()) {
            Text(labels.addedModelsTitle, style = MaterialTheme.typography.titleSmall)
            draft.selectedModelIds.forEach { model ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(model, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    IconButton(
                        onClick = { settings.addProviderDraft = draft.copy(selectedModelIds = draft.selectedModelIds - model) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "${labels.removeModelAction} · $model")
                    }
                }
            }
        }
        if (!canConfirm) SettingsSubtitle(labels.addProviderRequiresModelHint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    settings.commitAddProviderDraft()?.let { settings.expandedConnectionIds[it] = true }
                },
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = canConfirm,
            ) { Text(labels.confirmAddProviderAction) }
            TextButton(
                onClick = { settings.addProviderDraft = AddProviderDraft() },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(strings.cancel) }
        }
    }
}

@Composable
private fun ProviderConnectionCard(state: SaltAppState, group: ProviderConnectionGroup, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val settings = state.settingsState
    val groupId = group.groupId
    val expanded = settings.expandedConnectionIds[groupId] == true
    val keySaved = rememberSavedConnectionKey(state, group.apiKeyRef)
    val isLocal = group.isLocalEndpoint()
    val saltColors = SaltTheme.colors

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Card,
        color = saltColors.surfaceSubtle,
        border = BorderStroke(1.dp, saltColors.cardBorderSubtle),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { settings.expandedConnectionIds[groupId] = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(group.name, style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SettingsBadge(labels.protocolLabel(group.kind), energy)
                        SettingsBadge(group.locationLabel(strings), if (isLocal) saltColors.energyEmerald else energy)
                        if (group.apiKeyRef.isNotBlank()) {
                            SettingsBadge(
                                if (keySaved) labels.keySavedStatus else labels.keyNotSavedStatus,
                                if (keySaved) saltColors.energyEmerald else saltColors.energyAmber,
                            )
                        }
                        SettingsBadge(labels.modelsCountFormat.replace("{count}", group.models.size.toString()), energy)
                    }
                }
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) strings.collapseDetails else strings.expandDetails,
                )
            }

            if (expanded) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SaltHairlineDivider()
                    ConnectionNameField(group.name) { name -> settings.updateConnection(groupId) { it.copy(name = name) } }
                    ProtocolSelect(group.kind) { kind ->
                        settings.updateConnection(groupId) {
                            it.copy(kind = kind, baseUrl = it.baseUrl.forProtocolChange(it.kind, kind))
                        }
                    }
                    ProviderUrlField(strings.apiUrlLabel, group.baseUrl) { url ->
                        settings.updateConnection(groupId) { it.copy(baseUrl = url) }
                    }

                    run {
                        val secret = settings.secretDrafts[groupId].orEmpty()
                        val saving = settings.isSavingAi || settings.savingSecretGroupIds[groupId] == true
                        val error = settings.secretSaveErrors[groupId]
                        val secretHint = when {
                            keySaved -> labels.keySavedStatus
                            group.kind == "ollama_local" -> labels.localNoKeyNeeded
                            else -> labels.keyNotSavedStatus
                        }
                        ProviderSecretField(
                            value = secret,
                            onValueChange = { settings.setSecretDraft(groupId, it) },
                            hint = secretHint,
                            error = error,
                        )
                        if (secret.isNotBlank() || group.apiKeyRef.isNotBlank() || group.kind != "ollama_local") {
                            FilledTonalButton(
                                onClick = { state.saveConnectionSecret(groupId, group.apiKeyRef, secret) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                enabled = secret.isNotBlank() && group.apiKeyRef.isNotBlank() && !saving,
                                shape = SaltContours.Pill,
                            ) { Text(strings.saveKeyAction) }
                        }
                    }

                    SaltHairlineDivider()
                    ConnectionModelPicker(state, group, energy)

                    SaltHairlineDivider()
                    Text(labels.addedModelsTitle, style = MaterialTheme.typography.titleSmall)
                    group.models.forEachIndexed { index, entry ->
                        key(entry.id) {
                            if (index > 0) SaltHairlineDivider()
                            val siblingIds = group.models.filter { it.id != entry.id }.mapTo(mutableSetOf()) { it.model.trim() }
                            AddedModelRow(state, groupId, entry, siblingIds, energy)
                        }
                    }

                    SaltHairlineDivider()
                    TextButton(
                        onClick = { settings.removeConnection(groupId) },
                        modifier = Modifier.heightIn(min = 48.dp),
                        enabled = !settings.isSavingAi && settings.savingSecretGroupIds[groupId] != true,
                    ) { Text(labels.removeProviderAction, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

@Composable
private fun ConnectionModelPicker(state: SaltAppState, group: ProviderConnectionGroup, energy: SaltEnergyPair) {
    val labels = LocalSaltStrings.current.v071BetaStrings
    val settings = state.settingsState
    val groupId = group.groupId
    val discovery = settings.discoveredCatalogs[groupId] ?: ModelDiscoveryState()
    val draft = settings.connectionModelPickerDrafts[groupId] ?: ConnectionModelPickerDraft()
    val addedIds = group.models.mapTo(mutableSetOf()) { it.model.trim() }
    val selected = discovery.models.map { it.id }.filter { it in draft.checkedCatalogIds && it !in addedIds }
    ModelDiscoveryPanel(
        discovery = discovery,
        canFetch = sanitizeProviderBaseUrlForStorage(group.baseUrl).isNotBlank(),
        search = draft.catalogSearch,
        onSearch = { settings.connectionModelPickerDrafts[groupId] = draft.copy(catalogSearch = it) },
        checkedIds = draft.checkedCatalogIds,
        addedIds = addedIds,
        onCheck = { id, checked ->
            settings.connectionModelPickerDrafts[groupId] = draft.copy(
                checkedCatalogIds = if (checked) draft.checkedCatalogIds + id else draft.checkedCatalogIds - id,
            )
        },
        onFetch = { state.discoverModelsForConnection(groupId) },
        energy = energy,
    )
    if (discovery.models.isNotEmpty()) {
        FilledTonalButton(
            onClick = {
                settings.addModelsToConnection(groupId, selected)
                settings.connectionModelPickerDrafts[groupId] = draft.copy(checkedCatalogIds = emptySet())
            },
            modifier = Modifier.heightIn(min = 48.dp),
            enabled = selected.isNotEmpty(),
            shape = SaltContours.Pill,
        ) { Text(labels.addSelectedModelsAction) }
    }
    ManualModelEntry(
        value = draft.manualModelInput,
        existingIds = addedIds,
        onValueChange = { settings.connectionModelPickerDrafts[groupId] = draft.copy(manualModelInput = it) },
        onAdd = {
            settings.addModelsToConnection(groupId, listOf(it))
            settings.connectionModelPickerDrafts[groupId] = draft.copy(
                manualModelInput = "",
                checkedCatalogIds = draft.checkedCatalogIds - it,
            )
        },
    )
}

@Composable
private fun ModelDiscoveryPanel(
    discovery: ModelDiscoveryState,
    canFetch: Boolean,
    search: String,
    onSearch: (String) -> Unit,
    checkedIds: Set<String>,
    onCheck: (String, Boolean) -> Unit,
    onFetch: () -> Unit,
    energy: SaltEnergyPair,
    addedIds: Set<String> = emptySet(),
) {
    val labels = LocalSaltStrings.current.v071BetaStrings
    FilledTonalButton(
        onClick = onFetch,
        modifier = Modifier.heightIn(min = 48.dp),
        enabled = canFetch && !discovery.isLoading,
        shape = SaltContours.Pill,
    ) { Text(if (discovery.isLoading) labels.fetchingModelsAction else labels.fetchModelsAction) }
    if (discovery.isLoading) SaltEnergyProgressBar(Modifier.progressSemantics(), energy = energy)
    discovery.errorMessage?.let {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(labels.discoveryFailedManualHint, color = MaterialTheme.colorScheme.error)
            if (it.isNotBlank()) SettingsSubtitle(it)
        }
    }
    if (discovery.fetched && discovery.models.isEmpty()) SettingsSubtitle(labels.emptyCatalogHint)
    if (discovery.truncated) SettingsSubtitle(labels.truncatedCatalogHint)
    if (discovery.models.isEmpty()) return

    Text(labels.discoveredModelsTitle, style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(
        value = search,
        onValueChange = onSearch,
        label = { Text(labels.searchModelsPlaceholder) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        singleLine = true,
        shape = SaltContours.Chip,
    )
    val query = search.trim()
    val results = discovery.models.filter {
        it.id.contains(query, ignoreCase = true) || it.displayName?.contains(query, ignoreCase = true) == true
    }
    if (results.isEmpty()) {
        SettingsSubtitle(labels.noMatchingModelsHint)
        return
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Chip,
        border = BorderStroke(1.dp, SaltTheme.colors.cardBorderSubtle),
    ) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 248.dp)) {
            items(results, key = { it.id }) { candidate ->
                val isAdded = candidate.id in addedIds
                val isChecked = isAdded || candidate.id in checkedIds
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = isChecked, enabled = !isAdded, role = Role.Checkbox) {
                            onCheck(candidate.id, it)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(checked = isChecked, onCheckedChange = null, enabled = !isAdded)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(candidate.id, style = MaterialTheme.typography.bodyMedium)
                        candidate.displayName?.takeIf { it.isNotBlank() && it != candidate.id }?.let {
                            SettingsSubtitle(it)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            labels.capabilityLabels(candidate).forEach { SettingsBadge(it, energy) }
                            if (isAdded) SettingsBadge(labels.alreadyAddedBadge, SaltTheme.colors.energyEmerald)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddedModelRow(
    state: SaltAppState,
    groupId: String,
    entry: ProviderModelEntry,
    siblingModelIds: Set<String>,
    energy: SaltEnergyPair,
) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val settings = state.settingsState
    val colors = SaltTheme.colors
    val metadata = settings.discoveredMetadataForModel(groupId, entry.model)
    val hasDraft = settings.hasUnsavedChangesForModel(entry.id)
    val isTesting = state.testingProviderId == entry.id
    var isEditingModel by remember(entry.id) { mutableStateOf(false) }
    var modelDraft by remember(entry.id, entry.model) { mutableStateOf(entry.model) }
    val trimmedDraft = modelDraft.trim()
    val isDuplicate = trimmedDraft in siblingModelIds

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (isEditingModel) {
            OutlinedTextField(
                value = modelDraft,
                onValueChange = { modelDraft = it.filterNot(Char::isISOControl) },
                label = { Text(strings.modelNameLabel) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                singleLine = true,
                shape = SaltContours.Chip,
                isError = isDuplicate,
                supportingText = if (isDuplicate) ({ Text(labels.duplicateModelError) }) else null,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = {
                        settings.updateModelId(groupId, entry.id, trimmedDraft)
                        isEditingModel = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    enabled = trimmedDraft.isNotEmpty() && !isDuplicate && !settings.isSavingAi,
                    shape = SaltContours.Pill,
                ) { Text(strings.done) }
                TextButton(
                    onClick = {
                        modelDraft = entry.model
                        isEditingModel = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(strings.cancel) }
            }
        } else {
            Text(entry.model, style = MaterialTheme.typography.titleSmall)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (entry.id == settings.defaultTextId) SettingsBadge(strings.defaultTextChip, energy)
            if (entry.id == settings.defaultVisionId) SettingsBadge(strings.defaultVisionChip, energy)
            if (entry.id == settings.defaultAudioId) SettingsBadge(strings.defaultAudioChip, energy)
            labels.capabilityLabels(metadata).forEach { SettingsBadge(it, energy) }
            if (metadata != null) SettingsBadge(labels.catalogListedBadge, colors.energyMineral)
        }
        settings.testRecords[entry.id]?.result?.let { result ->
            val stale = settings.isTestResultStale(entry.id)
            if (result.ok && !stale) SettingsBadge(labels.connectivityVerifiedBadge, colors.energyEmerald)
            Text(
                "${result.message} · ${result.latencyMs} ms",
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    !result.ok -> MaterialTheme.colorScheme.error
                    stale -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> colors.success
                },
            )
            if (stale) SettingsSubtitle(labels.connectivityStaleHint)
        }
        if (isTesting) SaltEnergyProgressBar(Modifier.progressSemantics(), energy = energy)
        if (hasDraft) SettingsSubtitle(labels.saveBeforeTestHint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { state.testProviderConnectivity(entry.id) },
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = !hasDraft && state.testingProviderId == null,
                shape = SaltContours.Pill,
            ) { Text(if (isTesting) strings.testingAction else strings.testConnectionAction) }
            if (!isEditingModel) {
                TextButton(
                    onClick = {
                        modelDraft = entry.model
                        isEditingModel = true
                    },
                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                        contentDescription = "${labels.editModelAction} · ${entry.model}"
                    },
                    enabled = !settings.isSavingAi && settings.savingSecretGroupIds[groupId] != true,
                ) { Text(labels.editModelAction) }
            }
            TextButton(
                onClick = { settings.removeModelFromConnection(groupId, entry.id) },
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    contentDescription = "${labels.removeModelAction} · ${entry.model}"
                },
                enabled = !settings.isSavingAi && settings.savingSecretGroupIds[groupId] != true,
            ) { Text(labels.removeModelAction) }
        }
    }
}

@Composable
private fun ManualModelEntry(
    value: String,
    existingIds: Set<String>,
    onValueChange: (String) -> Unit,
    onAdd: (String) -> Unit,
) {
    val labels = LocalSaltStrings.current.v071BetaStrings
    val model = value.trim()
    val isDuplicate = model in existingIds
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { onValueChange(it.filterNot(Char::isISOControl)) },
            label = { Text(labels.manualModelLabel) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            singleLine = true,
            shape = SaltContours.Chip,
            isError = isDuplicate,
            supportingText = if (isDuplicate) ({ Text(labels.duplicateModelError) }) else null,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        )
        FilledTonalButton(
            onClick = { onAdd(model) },
            modifier = Modifier.heightIn(min = 48.dp),
            enabled = model.isNotBlank() && !isDuplicate,
            shape = SaltContours.Pill,
        ) { Text(labels.addModelAction) }
    }
}

@Composable
private fun ConnectionNameField(name: String, onNameChange: (String) -> Unit) {
    OutlinedTextField(
        value = name,
        onValueChange = { onNameChange(it.filterNot(Char::isISOControl)) },
        label = { Text(LocalSaltStrings.current.v071BetaStrings.providerConnectionNameLabel) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = SaltContours.Chip,
        singleLine = true,
    )
}

@Composable
private fun ProviderUrlField(label: String, url: String, onUrlChange: (String) -> Unit) {
    OutlinedTextField(
        value = url,
        onValueChange = onUrlChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = SaltContours.Chip,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
    )
}

@Composable
private fun ProtocolSelect(kind: String, onSelect: (String) -> Unit) {
    val labels = LocalSaltStrings.current.v071BetaStrings
    val protocols = listOf("open_ai_compatible", "anthropic", "gemini", "ollama_local")
    SettingsSelectRow(
        label = labels.protocolTypeLabel,
        selectedValue = kind,
        selectedLabel = labels.protocolLabel(kind),
        sections = listOf(SettingsSelectSection(options = protocols.map { SettingsSelectOption(it, labels.protocolLabel(it)) })),
        onSelect = onSelect,
    )
}

@Composable
private fun ProviderSecretField(value: String, onValueChange: (String) -> Unit, hint: String?, error: String? = null) {
    val strings = LocalSaltStrings.current
    var showSecret by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.replace("\n", "").replace("\r", "")) },
        label = { Text(strings.apiKeyLabel) },
        supportingText = (error ?: hint)?.let { text -> { Text(text) } },
        isError = error != null,
        trailingIcon = {
            IconButton(
                onClick = { showSecret = !showSecret },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    if (showSecret) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (showSecret) strings.hideSecretDesc else strings.showSecretDesc,
                )
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = SaltContours.Chip,
    )
}

@Composable
internal fun rememberSavedConnectionKey(state: SaltAppState, keyRef: String): Boolean {
    val client = state.client
    val ref = keyRef.trim()
    return remember(client, ref, state.routerSecretEpoch) {
        ref.isNotEmpty() && runCatching { client.secretVault.hasSecret(ref) }.getOrDefault(false)
    }
}

internal fun ProviderConnectionGroup.displayHeading(strings: SaltStrings): String =
    "$name · ${strings.v071BetaStrings.protocolLabel(kind)} · ${locationLabel(strings)}"

private fun ProviderConnectionGroup.locationLabel(strings: SaltStrings): String =
    if (isLocalEndpoint()) strings.v05BetaStrings.providerLocalBadge else strings.v05BetaStrings.providerCloudBadge

private fun ProviderConnectionGroup.isLocalEndpoint(): Boolean {
    if (kind == "ollama_local") return true
    val authority = baseUrl.trim().substringAfter("://", "").substringBefore('/').substringAfterLast('@')
    val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    if (host.equals("localhost", ignoreCase = true) || host == "[::1]") return true
    val octets = host.split('.')
    if (octets.size != 4) return false
    val ipv4 = octets.map { it.toIntOrNull()?.takeIf { octet -> octet in 0..255 } ?: return false }
    return when (ipv4[0]) {
        10, 127 -> true
        172 -> ipv4[1] in 16..31
        192 -> ipv4[1] == 168
        else -> false
    }
}

private fun String.forProtocolChange(previous: String, next: String): String =
    if (this == defaultBaseUrlForProtocol(previous)) defaultBaseUrlForProtocol(next) else this

private fun SaltV071BetaStrings.protocolLabel(kind: String): String = when (kind) {
    "open_ai_compatible" -> protocolOpenAiCompatible
    "anthropic" -> protocolAnthropic
    "gemini" -> protocolGemini
    "ollama_local" -> protocolOllama
    else -> kind
}

private fun SaltV071BetaStrings.capabilityLabels(model: DiscoveredModelDto?): List<String> {
    val capabilities = model?.capabilities.orEmpty().mapNotNull {
        when (it) {
            "text" -> capabilityText
            "embedding" -> capabilityEmbedding
            "vision" -> capabilityVision
            "audio" -> capabilityAudio
            else -> null
        }
    }
    return capabilities.distinct().ifEmpty { listOf(capabilityUnverified) }
}
