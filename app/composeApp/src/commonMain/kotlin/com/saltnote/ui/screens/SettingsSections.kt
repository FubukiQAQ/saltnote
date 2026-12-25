package com.saltnote.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.saltnote.ui.components.SaltCrystalLogo
import com.saltnote.ui.components.SaltEnergyProgressBar
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltKeycapHint
import com.saltnote.ui.components.SaltSectionHeader
import com.saltnote.ui.components.SaltSpectrumAccentBar
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.i18n.AiOutputLanguage
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.LOCAL_MATERIAL_STORAGE
import com.saltnote.ui.platform.VAULT_MATERIAL_STORAGE
import com.saltnote.ui.platform.copyTextToClipboard
import com.saltnote.ui.platform.exportMarkdownBackupWithPicker
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.platform.isMacOsPlatform
import com.saltnote.ui.platform.pickVaultDirectory
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.sanitizeProviderBaseUrlForStorage
import com.saltnote.ui.theme.AppearanceMode
import com.saltnote.ui.theme.ReadingFace
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.saltTabularNums

const val SALTNOTE_VERSION_LABEL = "v1.0.1-RC"
const val SALTNOTE_VERSION_NAME = "1.0.1-RC"

@Composable
internal fun GeneralSettingsSection(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val v4 = strings.v4Strings
    val effectiveModeLabel = if (state.resolveDarkTheme()) v4.appearanceDark else v4.appearanceLight
    val shortcutPrefix = if (isMacOsPlatform()) "⌘ + " else "Ctrl + "

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.DarkMode, title = strings.v05BetaStrings.appearanceTitle, energy = energy)
        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsRadioOptionRow(
                title = v4.appearanceFollowSystem,
                description = v4.appearanceFollowingFormat.format(effectiveModeLabel),
                selected = state.appearancePrefs.mode == AppearanceMode.System,
                energy = energy,
                onSelect = { state.setAppearanceMode(AppearanceMode.System) },
            )
            SettingsRadioOptionRow(
                title = v4.appearanceLight,
                description = strings.lightThemeTitle,
                selected = state.appearancePrefs.mode == AppearanceMode.Light,
                energy = energy,
                onSelect = { state.setAppearanceMode(AppearanceMode.Light) },
            )
            SettingsRadioOptionRow(
                title = v4.appearanceDark,
                description = strings.darkThemeTitle,
                selected = state.appearancePrefs.mode == AppearanceMode.Dark,
                energy = energy,
                onSelect = { state.setAppearanceMode(AppearanceMode.Dark) },
            )
        }
        SaltHairlineDivider()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.AutoStories, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(v4.readingFaceTitle, style = MaterialTheme.typography.titleSmall)
        }
        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsRadioOptionRow(
                title = v4.readingFaceSans,
                description = v4.readingFaceSansDesc,
                selected = state.appearancePrefs.reading == ReadingFace.Sans,
                energy = energy,
                onSelect = { state.setReadingFace(ReadingFace.Sans) },
            )
            SettingsRadioOptionRow(
                title = v4.readingFaceSerif,
                description = v4.readingFaceSerifDesc,
                selected = state.appearancePrefs.reading == ReadingFace.Serif,
                energy = energy,
                onSelect = { state.setReadingFace(ReadingFace.Serif) },
            )
        }
        state.appearanceSaveError?.let { error ->
            SettingsInlineErrorRetry(v4.appearanceSessionOnlyError, error, state::retryAppearanceSave)
        }
        if (isDesktopPlatform()) {
            SaltHairlineDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { state.showShortcutCheatsheet = true }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Keyboard, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(strings.cmdShortcutsTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                SaltKeycapHint(keys = "${shortcutPrefix}/")
            }
        }
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Language, title = strings.languageCardTitle, energy = energy)
        val uiOptions = AppLanguage.entries.map { language ->
            SettingsSelectOption(language.code, if (language == AppLanguage.System) strings.langFollowSystem else language.nativeLabel)
        }
        val uiLanguage = uiOptions.firstOrNull { it.value.equals(state.uiLanguage, ignoreCase = true) } ?: uiOptions.first()
        SettingsSelectRow(
            label = strings.uiLanguageLabel,
            selectedValue = uiLanguage.value,
            selectedLabel = uiLanguage.title,
            sections = listOf(SettingsSelectSection(options = uiOptions)),
            description = labels.uiLanguageDescription,
            onSelect = { state.updateLanguageSettings(it, state.aiOutputLanguage) },
        )

        val aiOptions = AiOutputLanguage.entries.map { language ->
            val label = AppLanguage.entries.firstOrNull { it.code == language.code }?.nativeLabel ?: strings.langFollowUi
            SettingsSelectOption(language.code, label)
        }
        val aiLanguage = aiOptions.firstOrNull { it.value.equals(state.aiOutputLanguage, ignoreCase = true) } ?: aiOptions.first()
        SettingsSelectRow(
            label = strings.aiOutputLanguageLabel,
            selectedValue = aiLanguage.value,
            selectedLabel = aiLanguage.title,
            sections = listOf(SettingsSelectSection(options = aiOptions)),
            description = labels.aiOutputLanguageDescription,
            onSelect = { state.updateLanguageSettings(state.uiLanguage, it) },
        )
        state.settingsState.languageSaveError?.let { error ->
            SettingsInlineErrorRetry(labels.languageUnsavedHint, error, state::retryLanguageSettingsSave)
        }
    }
}

@Composable
internal fun IntelligenceSettingsSection(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val settings = state.settingsState

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Psychology, title = labels.vaultGroundingSectionTitle, energy = energy)
        SettingsSwitchRow(
            title = labels.vaultGroundingSwitchTitle,
            subtitle = strings.vaultGroundingSubtitle,
            checked = settings.vaultGroundingEnabled,
            onCheckedChange = { settings.vaultGroundingEnabled = it },
        )
        Surface(
            shape = SaltContours.Card,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${strings.privateLabel} · #private", style = MaterialTheme.typography.titleSmall)
                SettingsSubtitle(strings.v05BetaStrings.groundingPrivacyHint)
            }
        }
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Storage, title = labels.embeddingAndIndexSectionTitle, energy = energy)
        val selectedId = settings.embeddingProviderId.trim()
        val selectedProvider = settings.flattenedProviders.firstOrNull { it.id == selectedId }
        val unavailable = selectedId.isNotEmpty() && (selectedProvider == null || !supportsEmbeddings(selectedProvider.kind))
        val none = SettingsSelectOption("", strings.embeddingNoneOption)
        val groups = settings.connections.filter { supportsEmbeddings(it.kind) }.map { group ->
            val hasSavedKey = rememberSavedConnectionKey(state, group.apiKeyRef)
            val missingKey = group.apiKeyRef.isNotBlank() &&
                !hasSavedKey && settings.secretDrafts[group.groupId].isNullOrBlank()
            val missingUrl = sanitizeProviderBaseUrlForStorage(group.baseUrl).isBlank()
            SettingsSelectSection(
                header = group.displayHeading(strings),
                options = group.models.map { entry ->
                    SettingsSelectOption(
                        value = entry.id,
                        title = entry.model,
                        subtitle = group.name,
                        enabled = !missingKey && !missingUrl,
                        disabledReason = when {
                            missingKey -> labels.embeddingKeyMissingHint
                            missingUrl -> labels.addProviderRequiresModelHint
                            else -> null
                        },
                    )
                },
            )
        }
        val selectedOption = groups.asSequence().flatMap { it.options.asSequence() }.firstOrNull { it.value == selectedId }
        val effectiveSelectedModel = settings.embeddingModel.trim().ifBlank { selectedProvider?.model.orEmpty() }
        SettingsSelectRow(
            label = strings.embeddingModelLabel,
            selectedValue = selectedId,
            selectedLabel = when {
                selectedId.isEmpty() -> none.title
                unavailable -> labels.modelUnavailable
                else -> selectedProvider?.let { "${it.name} · $effectiveSelectedModel" } ?: labels.modelUnavailable
            },
            sections = listOf(SettingsSelectSection(options = listOf(none))) + groups,
            onSelect = settings::selectEmbeddingProvider,
            isError = unavailable || selectedOption?.enabled == false,
            supportingNote = when {
                selectedId.isEmpty() -> labels.embeddingDisabledModeHint
                unavailable -> labels.modelUnavailableHint
                else -> selectedOption?.disabledReason
            },
        )
        if (settings.embeddingModel.isNotBlank()) {
            SettingsSubtitle(labels.legacyEmbeddingModelNote.replace("{model}", settings.embeddingModel))
        }

        val saved = settings.savedRouterConfig
        val savedProviderId = saved?.defaultEmbeddingProvider.orEmpty().trim()
        val savedProvider = saved?.providers?.firstOrNull { it.id == savedProviderId && savedProviderId.isNotEmpty() }
        val savedModel = saved?.embeddingModel.orEmpty().ifBlank { savedProvider?.model.orEmpty() }
        val hasSavedKey = rememberSavedConnectionKey(state, savedProvider?.apiKeyRef.orEmpty())
        val savedReady = savedProvider != null && supportsEmbeddings(savedProvider.kind) &&
            savedProvider.baseUrl.isNotBlank() && savedModel.isNotBlank() &&
            (savedProvider.apiKeyRef.isBlank() || hasSavedKey)
        val requiresSave = settings.hasUnsavedChangesAffectingEmbeddingSync

        if (requiresSave) {
            SettingsSubtitle(labels.saveSettingsFirstAction)
        } else if (savedProvider != null && supportsEmbeddings(savedProvider.kind) &&
            savedProvider.apiKeyRef.isNotBlank() && !hasSavedKey
        ) {
            SettingsSubtitle(labels.embeddingKeyMissingHint)
        }
        FilledTonalButton(
            onClick = state::syncVaultEmbeddings,
            modifier = Modifier.heightIn(min = 48.dp),
            shape = SaltContours.Pill,
            enabled = savedReady && !requiresSave && !state.isSyncingEmbeddings,
        ) { Text(labels.embeddingSyncAction) }

        if (state.isSyncingEmbeddings) {
            Text(labels.embeddingSyncingStatus, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            SaltEnergyProgressBar(Modifier.progressSemantics(), energy = energy)
        }
        state.lastEmbeddingReport?.let { report ->
            SettingsSubtitle(
                "${report.modelId} · ${strings.embeddingIndexedLabel} ${report.indexedChunks} · " +
                    "${strings.embeddingSkippedLabel} ${report.skippedChunks} · " +
                    "${strings.embeddingFailedLabel} ${report.failedChunks}",
            )
        }
        settings.lastEmbeddingError?.let { error ->
            Surface(
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = SaltContours.Card,
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(labels.embeddingSyncFailedTitle, style = MaterialTheme.typography.titleSmall)
                    Text(error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun supportsEmbeddings(protocol: String): Boolean =
    protocol.trim() in setOf("open_ai_compatible", "ollama_local")

@Composable
internal fun StorageAndEditorSettingsSection(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val shared = strings.v05BetaStrings
    val vaultPath = state.client.vaultPath
    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.FolderOpen, title = labels.vaultAndBackupSectionTitle, energy = energy)
        Text(strings.vaultDirectoryTitle, style = MaterialTheme.typography.labelLarge)
        SettingsSubtitle(vaultPath)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = {
                    copyTextToClipboard(vaultPath)
                    state.notifyMessage(shared.pathCopiedToast)
                },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text(shared.copyPathAction) }
            FilledTonalButton(
                onClick = {
                    pickVaultDirectory(
                        initialPath = vaultPath,
                        strings = strings,
                        onPicked = { state.requestSwitchVaultDirectory(it) },
                        onMessage = state::notifyMessage,
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text(strings.switchAction) }
            FilledTonalButton(
                onClick = { exportMarkdownBackupWithPicker(state.client, vaultPath, strings, state::notifyMessage) },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text(strings.exportMarkdownBackup) }
        }
        SettingsSubtitle(strings.v08BetaStrings.markdownExportStudyNotice)
        SaltHairlineDivider()
        val rec = strings.v10RcStrings.recovery
        val lastVerifiedText = state.maintenanceState.lastVerifiedBackupUtc?.let(::formatUtcTimestamp)
            ?: rec.neverBackedUpLabel
        val lastSyncText = state.autoSyncStatus.lastSyncedUtcMs.takeIf { it > 0L }?.let(::formatUtcTimestamp) ?: "-"
        Text(rec.fullBackupSectionTitle, style = MaterialTheme.typography.labelLarge)
        SettingsSubtitle("${rec.lastVerifiedBackupLabel}: $lastVerifiedText  ·  ${rec.lastSyncTimeLabel}: $lastSyncText")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { state.showFullBackupDialog = true },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text(rec.createFullBackupAction) }
            FilledTonalButton(
                onClick = { state.showRecoveryWizardDialog = true },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text(rec.restoreFromBackupAction) }
            FilledTonalButton(
                onClick = {
                    state.maintenanceState.runVaultCheck(com.saltnote.bridge.VaultCheckScopeDto.Quick)
                    state.showVaultCheckDialog = true
                },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text(rec.vaultCheckAction) }
            FilledTonalButton(
                onClick = state::openTrashViewer,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = SaltContours.Pill,
            ) { Text("${rec.trashAction} (${state.maintenanceState.trashItems.size})") }
        }
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Storage, title = labels.attachmentsAndPdfCacheSectionTitle, energy = energy)
        Text(shared.materialsDefaultModeLabel, style = MaterialTheme.typography.labelLarge)
        SettingsSubtitle(labels.defaultMaterialStorageCommandHint)
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsRadioOptionRow(
                title = shared.storageLocalLinkBadge,
                description = shared.materialsDefaultLocalDesc,
                selected = state.defaultMaterialStorageMode == LOCAL_MATERIAL_STORAGE,
                energy = energy,
                onSelect = { state.setDefaultMaterialStorageMode(LOCAL_MATERIAL_STORAGE) },
            )
            SettingsRadioOptionRow(
                title = shared.storageVaultSyncedBadge,
                description = shared.materialsDefaultVaultDesc,
                selected = state.defaultMaterialStorageMode == VAULT_MATERIAL_STORAGE,
                energy = energy,
                onSelect = { state.setDefaultMaterialStorageMode(VAULT_MATERIAL_STORAGE) },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(
                onClick = state::cleanupPdfWorkflowCache,
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = !state.isCleaningPdfCache,
                shape = SaltContours.Pill,
            ) { Text(labels.clearPdfExtractionCacheAction) }
            SettingsSubtitle(labels.clearPdfExtractionCacheHint)
        }
        val localCount = state.allMaterials.count { it.material.storageMode == LOCAL_MATERIAL_STORAGE }
        val vaultCount = state.allMaterials.count { it.material.storageMode == VAULT_MATERIAL_STORAGE }
        SettingsSubtitle(
            "${shared.materialsStatsPrefix} · ${shared.materialFilterAll} ${state.allMaterials.size} · " +
                "${shared.storageLocalLinkBadge} $localCount · ${shared.storageVaultSyncedBadge} $vaultCount",
        )
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Edit, title = labels.editorDefaultsSectionTitle, energy = energy)
        SettingsSwitchRow(
            title = shared.autoPairDelimitersTitle,
            subtitle = shared.autoPairDelimitersSubtitle,
            checked = state.editorAutoPairDelimiters,
            onCheckedChange = state::setEditorAutoPairDelimiters,
        )
        SaltHairlineDivider()
        SettingsSwitchRow(
            title = shared.defaultStylusOnlyTitle,
            subtitle = shared.defaultStylusOnlySubtitle,
            checked = state.defaultStylusOnlyMode,
            onCheckedChange = state::setDefaultStylusOnlyMode,
        )
        SaltHairlineDivider()
        val layouts = listOf(
            SettingsSelectOption("split", strings.layoutSplit),
            SettingsSelectOption("edit_only", strings.layoutEditOnly),
            SettingsSelectOption("preview_only", strings.layoutPreviewOnly),
        )
        val layout = layouts.firstOrNull { it.value == state.defaultDocumentLayout } ?: layouts.first()
        SettingsSelectRow(
            label = shared.defaultDocLayoutTitle,
            selectedValue = layout.value,
            selectedLabel = layout.title,
            sections = listOf(SettingsSelectSection(options = layouts)),
            onSelect = state::setDefaultDocumentLayout,
        )
        state.settingsState.uiPrefsSaveError?.let { error ->
            SettingsInlineErrorRetry(labels.localPrefsUnsavedHint, error, state::retryUiPrefsSave)
        }
    }
}

@Composable
internal fun AboutSettingsSection(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Info, title = labels.aboutTitle, energy = energy)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SaltCrystalLogo(size = 44.dp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("SaltNote", style = MaterialTheme.typography.headlineSmall)
                SaltSpectrumAccentBar(width = 60.dp, height = 4.dp)
            }
        }
        AboutValue(labels.aboutVersionLabel, "$SALTNOTE_VERSION_LABEL ($SALTNOTE_VERSION_NAME)")
        AboutValue(labels.aboutLicenseLabel, "Apache-2.0")
        SettingsSubtitle(labels.aboutArchitectureSummary)
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Storage, title = labels.deviceInfoTitle, energy = energy)
        AboutValue(labels.deviceNameLabel, state.deviceState.deviceName)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AboutValue(labels.deviceIdLabel, state.deviceState.deviceId, Modifier.weight(1f))
            IconButton(
                onClick = { copyTextToClipboard(state.deviceState.deviceId) },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                enabled = state.deviceState.deviceId.isNotBlank(),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = labels.copyDeviceIdAction)
            }
        }
        AboutValue(labels.platformLabel, if (isDesktopPlatform()) "Desktop (JVM)" else "Android")
        SaltHairlineDivider()
        AboutValue(
            labels.vaultStatsLabel,
            "${strings.navNotes} ${state.pages.size} · ${strings.totalCardsLabel} ${state.allCards.size} · " +
                "${labels.modeMaterials} ${state.allMaterials.size} · ${strings.pairedDevicesLabel} ${state.pairedPeers.size}",
        )
    }
}

@Composable
private fun AboutValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.bodySmall.saltTabularNums(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun VaultSwitchUnsavedDialog(
    targetPath: String,
    isSaving: Boolean,
    onSaveAndSwitch: () -> Unit,
    onDiscardAndSwitch: () -> Unit,
    onCancel: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    AlertDialog(
        onDismissRequest = { if (!isSaving) onCancel() },
        title = { Text(labels.switchVaultUnsavedTitle) },
        text = {
            Text(
                labels.switchVaultUnsavedMessage.replace("{path}", targetPath),
                Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            Button(
                onClick = onSaveAndSwitch,
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = !isSaving,
            ) { Text(labels.saveAndSwitchAction) }
        },
        dismissButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp), enabled = !isSaving) {
                    Text(strings.cancel)
                }
                TextButton(onClick = onDiscardAndSwitch, modifier = Modifier.heightIn(min = 48.dp), enabled = !isSaving) {
                    Text(labels.discardAndSwitchAction)
                }
            }
        },
    )
}
