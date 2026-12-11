package com.saltnote.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.ProviderConfigDto
import com.saltnote.bridge.RouterConfigDto
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.SaltCompactSurface
import com.saltnote.ui.components.SaltCrystalLogo
import com.saltnote.ui.components.SaltEnergyProgressBar
import com.saltnote.ui.components.SaltFacetIcon
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.SaltFloatingPill
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltKeycapHint
import com.saltnote.ui.components.SaltLuminousOrb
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
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.platform.pickVaultDirectory
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltExtendedColors
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

private enum class SettingsCategory(val icon: ImageVector) {
    General(Icons.Rounded.Settings),
    AiModels(Icons.Rounded.Key),
    Intelligence(Icons.Rounded.Psychology),
    StorageAndEditor(Icons.Rounded.FolderOpen),
    About(Icons.Rounded.Info);

    fun energy(colors: SaltExtendedColors): SaltEnergyPair = when (this) {
        General -> colors.energyMineral
        AiModels -> colors.energyCobalt
        Intelligence -> colors.energyEmerald
        StorageAndEditor -> colors.energyAmber
        About -> colors.energyCobalt
    }
}

private const val VERSION_LABEL = "v0.7-beta"

@Composable
fun SettingsScreen(state: SaltAppState, isCompact: Boolean = false) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    val colors = SaltTheme.colors
    val currentRouter = state.routerConfig
    val client = state.client
    var selectedCategory by remember { mutableStateOf(SettingsCategory.General) }
    var defaultTextId by remember(client, currentRouter?.defaultTextProvider) {
        mutableStateOf(currentRouter?.defaultTextProvider ?: "ollama-local")
    }
    var defaultVisionId by remember(client, currentRouter?.defaultVisionProvider) {
        mutableStateOf(currentRouter?.defaultVisionProvider ?: "ollama-local")
    }
    var defaultAudioId by remember(client, currentRouter?.defaultAudioProvider) {
        mutableStateOf(currentRouter?.defaultAudioProvider ?: "gemini-byok")
    }
    var localWhisperUrl by remember(client, currentRouter?.localWhisperUrl) {
        mutableStateOf(currentRouter?.localWhisperUrl.orEmpty())
    }
    var saltRelayEnabled by remember(client, currentRouter?.saltRelayEnabled) {
        mutableStateOf(currentRouter?.saltRelayEnabled ?: false)
    }
    var vaultGroundingEnabled by remember(client, currentRouter?.vaultGroundingEnabled) {
        mutableStateOf(currentRouter?.vaultGroundingEnabled ?: true)
    }
    var embeddingProvider by remember(client, currentRouter?.defaultEmbeddingProvider) {
        mutableStateOf(currentRouter?.defaultEmbeddingProvider.orEmpty())
    }
    var embeddingModel by remember(client, currentRouter?.embeddingModel) {
        mutableStateOf(currentRouter?.embeddingModel.orEmpty())
    }
    var editableProviders by remember(client, currentRouter?.providers) {
        mutableStateOf(currentRouter?.providers.orEmpty())
    }
    val keyInputs = remember(client) { mutableStateMapOf<String, String>() }

    val hasUnsavedAiChanges = currentRouter != null && (
        defaultTextId != currentRouter.defaultTextProvider ||
            defaultVisionId != currentRouter.defaultVisionProvider ||
            defaultAudioId != currentRouter.defaultAudioProvider ||
            localWhisperUrl.trim() != currentRouter.localWhisperUrl.trim() ||
            saltRelayEnabled != currentRouter.saltRelayEnabled ||
            vaultGroundingEnabled != currentRouter.vaultGroundingEnabled ||
            embeddingProvider != currentRouter.defaultEmbeddingProvider ||
            embeddingModel.trim() != currentRouter.embeddingModel.trim() ||
            editableProviders != currentRouter.providers
        ) || keyInputs.values.any { it.isNotBlank() }

    fun discardUnsavedAiChanges() {
        currentRouter?.let {
            defaultTextId = it.defaultTextProvider
            defaultVisionId = it.defaultVisionProvider
            defaultAudioId = it.defaultAudioProvider
            localWhisperUrl = it.localWhisperUrl
            saltRelayEnabled = it.saltRelayEnabled
            vaultGroundingEnabled = it.vaultGroundingEnabled
            embeddingProvider = it.defaultEmbeddingProvider
            embeddingModel = it.embeddingModel
            editableProviders = it.providers
        }
        keyInputs.clear()
    }

    fun buildRouterConfigDto() = RouterConfigDto(
        defaultTextProvider = defaultTextId,
        defaultVisionProvider = defaultVisionId,
        defaultAudioProvider = defaultAudioId,
        localWhisperUrl = localWhisperUrl.trim(),
        saltRelayEnabled = saltRelayEnabled,
        uiLanguage = state.uiLanguage,
        aiOutputLanguage = state.aiOutputLanguage,
        providers = editableProviders,
        vaultGroundingEnabled = vaultGroundingEnabled,
        defaultEmbeddingProvider = embeddingProvider,
        embeddingModel = embeddingModel.trim(),
    )

    fun buildSecretSnapshot(): Map<String, String> = buildMap {
        editableProviders.forEach { provider ->
            val draft = keyInputs[provider.id]?.trim().orEmpty()
            if (provider.apiKeyRef.isNotBlank() && draft.isNotEmpty()) put(provider.apiKeyRef, draft)
        }
    }

    fun clearSavedKeyDrafts() {
        editableProviders.forEach { provider ->
            if (provider.apiKeyRef.isNotBlank()) keyInputs.remove(provider.id)
        }
    }

    fun saveAllRouterSettings() {
        state.saveRouterConfig(buildRouterConfigDto(), unsavedSecrets = buildSecretSnapshot())
        clearSavedKeyDrafts()
    }

    fun categoryTitle(category: SettingsCategory) = when (category) {
        SettingsCategory.General -> labels.settingsCategoryGeneral
        SettingsCategory.AiModels -> labels.settingsCategoryAi
        SettingsCategory.Intelligence -> labels.settingsCategoryIntelligence
        SettingsCategory.StorageAndEditor -> labels.settingsCategoryStorageEditor
        SettingsCategory.About -> labels.settingsCategoryAbout
    }

    fun categoryStatus(category: SettingsCategory) = when (category) {
        SettingsCategory.General -> if (state.darkTheme) strings.darkThemeTitle else strings.lightThemeTitle
        SettingsCategory.AiModels -> currentRouter?.providers
            ?.firstOrNull { it.id == currentRouter.defaultTextProvider }
            ?.let { it.model.ifBlank { it.name } }.orEmpty()
        SettingsCategory.Intelligence -> if (vaultGroundingEnabled) labels.groundingOn else labels.groundingOff
        SettingsCategory.StorageAndEditor -> client.vaultPath.trimEnd('/', '\\')
            .substringAfterLast('/').substringAfterLast('\\').ifBlank { client.vaultPath }
        SettingsCategory.About -> VERSION_LABEL
    }

    fun showUnsavedDot(category: SettingsCategory) = category == SettingsCategory.AiModels && hasUnsavedAiChanges

    val banner: @Composable () -> Unit = {
        AnimatedVisibility(visible = selectedCategory == SettingsCategory.AiModels && hasUnsavedAiChanges) {
            UnsavedSettingsBanner(onDiscard = ::discardUnsavedAiChanges, onSave = ::saveAllRouterSettings)
        }
    }

    val details: @Composable ColumnScope.() -> Unit = {
        val categoryEnergy = selectedCategory.energy(colors)
        when (selectedCategory) {
            SettingsCategory.General -> GeneralSettings(state, categoryEnergy)
            SettingsCategory.AiModels -> {
                SaltTonalSection {
                    SaltSectionHeader(
                        icon = Icons.Rounded.Settings,
                        title = labels.settingsDefaultRoutingTitle,
                        energy = categoryEnergy,
                        trailing = {
                            Button(onClick = ::saveAllRouterSettings, enabled = currentRouter != null, shape = SaltContours.Pill) {
                                Text(strings.saveAllConfig)
                            }
                        },
                    )
                    RoutingSelector(strings.defaultTextLabel, editableProviders, defaultTextId, categoryEnergy) { defaultTextId = it }
                    RoutingSelector(strings.defaultVisionLabel, editableProviders, defaultVisionId, categoryEnergy) { defaultVisionId = it }
                    RoutingSelector(strings.defaultAudioLabel, editableProviders, defaultAudioId, categoryEnergy) { defaultAudioId = it }
                }
                SaltTonalSection {
                    SaltSectionHeader(icon = Icons.Rounded.Key, title = labels.settingsProvidersTitle, energy = categoryEnergy)
                    editableProviders.forEach { provider ->
                        key(provider.id) {
                            val hasSavedSecret = remember(client, provider.apiKeyRef, state.routerSecretEpoch) {
                                provider.apiKeyRef.isNotBlank() && client.secretVault.hasSecret(provider.apiKeyRef)
                            }
                            ProviderCardEditor(
                                provider = provider,
                                isDefaultText = defaultTextId == provider.id,
                                isDefaultVision = defaultVisionId == provider.id,
                                isDefaultAudio = defaultAudioId == provider.id,
                                hasSavedSecret = hasSavedSecret,
                                secretDraft = keyInputs[provider.id].orEmpty(),
                                isTesting = state.testingProviderId == provider.id,
                                isTestEnabled = state.testingProviderId == null,
                                testResult = state.connectivityResults.value[provider.id],
                                initiallyExpanded = false,
                                onUpdate = { updated ->
                                    editableProviders = editableProviders.map { if (it.id == updated.id) updated else it }
                                },
                                onSetDefaultText = { defaultTextId = provider.id },
                                onSetDefaultVision = { defaultVisionId = provider.id },
                                onSetDefaultAudio = { defaultAudioId = provider.id },
                                onSecretDraftChange = { keyInputs[provider.id] = it.singleLine() },
                                onSaveSecret = {
                                    state.saveProviderSecret(provider.apiKeyRef, keyInputs[provider.id].orEmpty())
                                    keyInputs.remove(provider.id)
                                },
                                onTestConnectivity = {
                                    state.saveAndTestProvider(buildRouterConfigDto(), provider.id, buildSecretSnapshot())
                                    clearSavedKeyDrafts()
                                },
                            )
                        }
                    }
                }
            }

            SettingsCategory.Intelligence -> {
                SaltTonalSection {
                    SettingsSwitchRow(
                        title = strings.vaultGroundingTitle,
                        subtitle = strings.vaultGroundingSubtitle,
                        icon = Icons.Rounded.Psychology,
                        checked = vaultGroundingEnabled,
                        enabled = currentRouter != null && !state.isSyncingEmbeddings,
                        onCheckedChange = { checked ->
                            currentRouter?.let {
                                vaultGroundingEnabled = checked
                                state.saveRouterConfig(it.copy(vaultGroundingEnabled = checked))
                            }
                        },
                    )
                    Surface(
                        shape = SaltContours.Card,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${strings.privateLabel} · #private", style = MaterialTheme.typography.titleSmall)
                            SettingsSubtitle(labels.groundingPrivacyHint)
                        }
                    }
                }
                SaltTonalSection {
                    SaltSectionHeader(icon = Icons.Rounded.Storage, title = strings.embeddingSectionTitle, energy = categoryEnergy)
                    val eligibleProviders = editableProviders.filter { provider ->
                        provider.baseUrl.isNotBlank() && when (provider.kind) {
                            "ollama_local" -> provider.model.isNotBlank() || embeddingModel.isNotBlank()
                            "open_ai_compatible" -> provider.apiKeyRef.isBlank() ||
                                !keyInputs[provider.id].isNullOrBlank() ||
                                client.secretVault.hasSecret(provider.apiKeyRef)
                            else -> false
                        }
                    }
                    Text(strings.embeddingProviderLabel, style = MaterialTheme.typography.labelLarge)
                    SettingsChipRow {
                        SaltFilterChip(
                            selected = embeddingProvider.isBlank(),
                            onClick = { embeddingProvider = "" },
                            label = { Text(strings.embeddingNoneOption) },
                            energy = categoryEnergy,
                        )
                        eligibleProviders.forEach { provider ->
                            SaltFilterChip(
                                selected = embeddingProvider == provider.id,
                                onClick = { embeddingProvider = provider.id },
                                label = { Text(provider.name) },
                                energy = categoryEnergy,
                            )
                        }
                    }
                    OutlinedTextField(
                        shape = SaltContours.Chip,
                        value = embeddingModel,
                        onValueChange = { embeddingModel = it },
                        label = { Text(strings.embeddingModelLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            shape = SaltContours.Pill,
                            onClick = {
                                currentRouter?.let {
                                    state.saveRouterConfig(
                                        it.copy(
                                            defaultEmbeddingProvider = embeddingProvider,
                                            embeddingModel = embeddingModel.trim(),
                                        ),
                                        unsavedSecrets = buildSecretSnapshot(),
                                    )
                                    clearSavedKeyDrafts()
                                }
                            },
                            enabled = currentRouter != null && !state.isSyncingEmbeddings &&
                                (embeddingProvider != currentRouter.defaultEmbeddingProvider ||
                                    embeddingModel.trim() != currentRouter.embeddingModel.trim()),
                        ) { Text(strings.save) }
                        FilledTonalButton(
                            shape = SaltContours.Pill,
                            onClick = {
                                state.syncVaultEmbeddings(buildRouterConfigDto(), buildSecretSnapshot())
                                clearSavedKeyDrafts()
                            },
                            enabled = !state.isSyncingEmbeddings && eligibleProviders.any {
                                it.id == embeddingProvider && (embeddingModel.isNotBlank() || it.model.isNotBlank())
                            },
                        ) {
                            Text(if (state.isSyncingEmbeddings) strings.embeddingSyncing else strings.embeddingSyncAction)
                        }
                    }
                    state.lastEmbeddingReport?.let { report ->
                        SettingsSubtitle(
                            "${report.modelId} · ${strings.embeddingIndexedLabel} ${report.indexedChunks} · " +
                                "${strings.embeddingSkippedLabel} ${report.skippedChunks} · " +
                                "${strings.embeddingFailedLabel} ${report.failedChunks}",
                        )
                    }
                }
                SaltTonalSection {
                    SettingsSwitchRow(
                        title = strings.saltRelayTitle,
                        subtitle = strings.saltRelaySubtitle,
                        icon = Icons.Rounded.NetworkCheck,
                        checked = saltRelayEnabled,
                        enabled = currentRouter != null,
                        onCheckedChange = { checked ->
                            currentRouter?.let {
                                saltRelayEnabled = checked
                                state.saveRouterConfig(it.copy(saltRelayEnabled = checked))
                            }
                        },
                    )
                    OutlinedTextField(
                        shape = SaltContours.Chip,
                        value = localWhisperUrl,
                        onValueChange = { localWhisperUrl = it.singleLine().replace(" ", "") },
                        label = { Text(strings.localWhisperUrlLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FilledTonalButton(
                        shape = SaltContours.Pill,
                        onClick = {
                            currentRouter?.let {
                                state.saveRouterConfig(
                                    it.copy(localWhisperUrl = localWhisperUrl.trim(), saltRelayEnabled = saltRelayEnabled),
                                )
                            }
                        },
                        enabled = currentRouter != null,
                    ) { Text(strings.save) }
                }
            }
            SettingsCategory.StorageAndEditor -> StorageAndEditorSettings(state, categoryEnergy)
            SettingsCategory.About -> AboutSettings(state, categoryEnergy)
        }
    }

    if (isCompact) {
        Column(Modifier.fillMaxSize()) {
            SettingsChipRow(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                SettingsCategory.entries.forEach { category ->
                    SaltFilterChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(categoryTitle(category)) },
                        energy = category.energy(colors),
                        trailingIcon = if (showUnsavedDot(category)) {
                            { SaltLuminousOrb(colors.energyAmber.core, colors.energyAmber.luminous, pulsing = false) }
                        } else {
                            null
                        },
                    )
                }
            }
            SaltHairlineDivider()
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                banner()
                val compactBottomInset = LocalSaltCompactBottomBarInset.current
                key(selectedCategory) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 16.dp, bottom = 16.dp + compactBottomInset),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        content = details,
                    )
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Row(
                Modifier.widthIn(max = 1080.dp).fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                SaltFloatingPill(
                    modifier = Modifier.width(232.dp),
                    shape = SaltContours.Section,
                    shadowElevation = 3.dp,
                ) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SaltSectionHeader(
                            icon = Icons.Rounded.Settings,
                            title = strings.settingsTitle,
                            energy = colors.energyMineral,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                        SettingsCategory.entries.forEach { category ->
                            SettingsCategoryItem(
                                title = categoryTitle(category),
                                status = categoryStatus(category),
                                icon = category.icon,
                                energy = category.energy(colors),
                                selected = selectedCategory == category,
                                showUnsavedDot = showUnsavedDot(category),
                                onClick = { selectedCategory = category },
                            )
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    banner()
                    key(selectedCategory) {
                        Column(
                            Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            content = details,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryItem(
    title: String,
    status: String,
    icon: ImageVector,
    energy: SaltEnergyPair,
    selected: Boolean,
    showUnsavedDot: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    SaltCompactSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected },
        shape = SaltContours.Chip,
        color = if (selected) energy.soft else Color.Transparent,
        contentColor = if (selected) energy.onSoft else scheme.onSurface,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SaltFacetIcon(icon, energy, containerSize = 30.dp, iconSize = 16.dp, active = selected)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (showUnsavedDot) {
                val amber = SaltTheme.colors.energyAmber
                SaltLuminousOrb(amber.core, amber.luminous, pulsing = false)
            }
        }
    }
}

@Composable
private fun UnsavedSettingsBanner(onDiscard: () -> Unit, onSave: () -> Unit) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    val energy = SaltTheme.colors.energyAmber
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        color = energy.soft,
        contentColor = energy.onSoft,
        shape = SaltContours.Card,
        border = BorderStroke(1.dp, energy.border),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(labels.settingsUnsavedBanner, style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onDiscard,
                    shape = SaltContours.Pill,
                    colors = ButtonDefaults.textButtonColors(contentColor = energy.onSoft),
                ) { Text(labels.settingsDiscardChanges) }
                Button(
                    onClick = onSave,
                    shape = SaltContours.Pill,
                    colors = ButtonDefaults.buttonColors(containerColor = energy.onSoft, contentColor = energy.soft),
                ) { Text(strings.saveAllConfig) }
            }
        }
    }
}

@Composable
private fun GeneralSettings(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.DarkMode, title = strings.v05BetaStrings.appearanceTitle, energy = energy)
        SettingsSwitchRow(
            title = strings.darkThemeTitle,
            checked = state.darkTheme,
            onCheckedChange = { state.darkTheme = it },
        )
        if (isDesktopPlatform()) {
            SaltHairlineDivider()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { state.showShortcutCheatsheet = true }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Keyboard, null, tint = MaterialTheme.colorScheme.primary)
                Text(strings.cmdShortcutsTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                SaltKeycapHint(keys = "Ctrl + /")
            }
        }
    }
    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Language, title = strings.languageCardTitle, energy = energy)
        Text(strings.uiLanguageLabel, style = MaterialTheme.typography.labelLarge)
        SettingsChipRow {
            AppLanguage.entries.forEach { lang ->
                SaltFilterChip(
                    selected = state.uiLanguage.equals(lang.code, ignoreCase = true),
                    onClick = { state.updateLanguageSettings(lang.code, state.aiOutputLanguage) },
                    label = { Text(if (lang == AppLanguage.System) strings.langFollowSystem else lang.nativeLabel) },
                    energy = energy,
                )
            }
        }
        Text(strings.aiOutputLanguageLabel, style = MaterialTheme.typography.labelLarge)
        SettingsChipRow {
            AiOutputLanguage.entries.forEach { lang ->
                val label = AppLanguage.entries.firstOrNull { it.code == lang.code }?.nativeLabel ?: strings.langFollowUi
                SaltFilterChip(
                    selected = state.aiOutputLanguage.equals(lang.code, ignoreCase = true),
                    onClick = { state.updateLanguageSettings(state.uiLanguage, lang.code) },
                    label = { Text(label) },
                    energy = energy,
                )
            }
        }
    }
}

@Composable
private fun StorageAndEditorSettings(state: SaltAppState, energy: SaltEnergyPair) {
    val strings = LocalSaltStrings.current
    val labels = strings.v05BetaStrings
    val vaultPath = state.client.vaultPath
    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.FolderOpen, title = strings.vaultDirectoryTitle, energy = energy)
        SettingsSubtitle(vaultPath)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(shape = SaltContours.Pill, onClick = {
                copyTextToClipboard(vaultPath)
                state.notifyMessage(labels.pathCopiedToast)
            }) { Text(labels.copyPathAction) }
            FilledTonalButton(shape = SaltContours.Pill, onClick = {
                pickVaultDirectory(
                    initialPath = vaultPath,
                    strings = strings,
                    onPicked = { state.switchVaultDirectory(it) },
                    onMessage = state::notifyMessage,
                )
            }) { Text(strings.switchAction) }
            FilledTonalButton(shape = SaltContours.Pill, onClick = {
                exportMarkdownBackupWithPicker(state.client, vaultPath, strings, state::notifyMessage)
            }) { Text(strings.exportMarkdownBackup) }
        }
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Storage, title = labels.materialsPrefsTitle, energy = energy)
        Text(labels.materialsDefaultModeLabel, style = MaterialTheme.typography.labelLarge)
        MaterialStorageOption(
            label = labels.storageLocalLinkBadge,
            description = labels.materialsDefaultLocalDesc,
            selected = state.defaultMaterialStorageMode == LOCAL_MATERIAL_STORAGE,
            energy = energy,
            onSelect = { state.setDefaultMaterialStorageMode(LOCAL_MATERIAL_STORAGE) },
        )
        MaterialStorageOption(
            label = labels.storageVaultSyncedBadge,
            description = labels.materialsDefaultVaultDesc,
            selected = state.defaultMaterialStorageMode == VAULT_MATERIAL_STORAGE,
            energy = energy,
            onSelect = { state.setDefaultMaterialStorageMode(VAULT_MATERIAL_STORAGE) },
        )
        FilledTonalButton(
            onClick = state::cleanupPdfWorkflowCache,
            enabled = !state.isCleaningPdfCache,
            shape = SaltContours.Pill,
        ) { Text(strings.v07BetaStrings.cleanup) }
        val localCount = state.allMaterials.count { it.material.storageMode == LOCAL_MATERIAL_STORAGE }
        val vaultCount = state.allMaterials.count { it.material.storageMode == VAULT_MATERIAL_STORAGE }
        SettingsSubtitle(
            "${labels.materialsStatsPrefix} · ${labels.materialFilterAll} ${state.allMaterials.size} · " +
                "${labels.storageLocalLinkBadge} $localCount · ${labels.storageVaultSyncedBadge} $vaultCount",
        )
    }

    SaltTonalSection {
        SaltSectionHeader(icon = Icons.Rounded.Edit, title = labels.editorPrefsTitle, energy = energy)
        SettingsSwitchRow(
            title = labels.autoPairDelimitersTitle,
            subtitle = labels.autoPairDelimitersSubtitle,
            checked = state.editorAutoPairDelimiters,
            onCheckedChange = state::setEditorAutoPairDelimiters,
        )
        SaltHairlineDivider()
        SettingsSwitchRow(
            title = labels.defaultStylusOnlyTitle,
            subtitle = labels.defaultStylusOnlySubtitle,
            checked = state.defaultStylusOnlyMode,
            onCheckedChange = state::setDefaultStylusOnlyMode,
        )
        SaltHairlineDivider()
        Text(labels.defaultDocLayoutTitle, style = MaterialTheme.typography.labelLarge)
        SettingsChipRow {
            val layouts = listOf(
                "split" to strings.layoutSplit,
                "edit_only" to strings.layoutEditOnly,
                "preview_only" to strings.layoutPreviewOnly,
            )
            layouts.forEach { (layout, label) ->
                SaltFilterChip(
                    selected = state.defaultDocumentLayout == layout,
                    onClick = { state.setDefaultDocumentLayout(layout) },
                    label = { Text(label) },
                    energy = energy,
                )
            }
        }
    }
}

@Composable
private fun MaterialStorageOption(
    label: String,
    description: String,
    selected: Boolean,
    energy: SaltEnergyPair,
    onSelect: () -> Unit,
) {
    SaltCompactSurface(
        onClick = onSelect,
        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected },
        shape = SaltContours.Chip,
        color = if (selected) energy.soft else SaltTheme.colors.surfaceSubtle,
        contentColor = if (selected) energy.onSoft else MaterialTheme.colorScheme.onSurface,
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AboutSettings(state: SaltAppState, energy: SaltEnergyPair) {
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
        AboutValue(labels.aboutVersionLabel, "$VERSION_LABEL (0.7.0-beta)")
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
                enabled = state.deviceState.deviceId.isNotBlank(),
            ) {
                Icon(Icons.Rounded.ContentCopy, labels.copyDeviceIdAction)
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
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.saltTabularNums(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            subtitle?.let { SettingsSubtitle(it) }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun SettingsSubtitle(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SettingsChipRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun RoutingSelector(
    title: String,
    providers: List<ProviderConfigDto>,
    selectedId: String,
    energy: SaltEnergyPair,
    onSelect: (String) -> Unit,
) {
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge)
        SettingsChipRow {
            providers.forEach { provider ->
                SaltFilterChip(
                    selected = selectedId == provider.id,
                    onClick = { onSelect(provider.id) },
                    label = { Text(provider.name) },
                    energy = energy,
                )
            }
        }
    }
}

@Composable
private fun SettingsBadge(label: String, energy: SaltEnergyPair) {
    Surface(
        shape = SaltContours.Badge,
        color = energy.soft,
        contentColor = energy.onSoft,
    ) {
        Text(label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
    }
}

private fun String.singleLine(): String = replace("\n", "").replace("\r", "")

private fun ProviderConfigDto.isLocalEndpoint(): Boolean {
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


@Composable
private fun ProviderCardEditor(
    provider: ProviderConfigDto,
    isDefaultText: Boolean,
    isDefaultVision: Boolean,
    isDefaultAudio: Boolean,
    hasSavedSecret: Boolean,
    secretDraft: String,
    isTesting: Boolean,
    isTestEnabled: Boolean,
    testResult: com.saltnote.bridge.ConnectivityTestResultDto?,
    initiallyExpanded: Boolean,
    onUpdate: (ProviderConfigDto) -> Unit,
    onSetDefaultText: () -> Unit,
    onSetDefaultVision: () -> Unit,
    onSetDefaultAudio: () -> Unit,
    onSecretDraftChange: (String) -> Unit,
    onSaveSecret: () -> Unit,
    onTestConnectivity: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    var showSecret by remember(provider.id) { mutableStateOf(false) }
    var expanded by remember(provider.id) { mutableStateOf(initiallyExpanded) }

    val roles = listOf(
        Triple(strings.defaultTextChip, isDefaultText, onSetDefaultText),
        Triple(strings.defaultVisionChip, isDefaultVision, onSetDefaultVision),
        Triple(strings.defaultAudioChip, isDefaultAudio, onSetDefaultAudio),
    )
    val labels = strings.v05BetaStrings
    val isLocal = provider.isLocalEndpoint()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SaltContours.Card,
        color = extColors.surfaceSubtle,
        border = BorderStroke(1.dp, extColors.cardBorderSubtle),
    ) {
        Column {
            SaltCompactSurface(
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth(),
                color = Color.Transparent,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(provider.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
                            if (provider.apiKeyRef.isNotBlank()) {
                                SaltLuminousOrb(
                                    color = if (hasSavedSecret) extColors.energyEmerald.core else MaterialTheme.colorScheme.outlineVariant,
                                    pulsing = false,
                                    size = 7.dp,
                                    modifier = Modifier.semantics {
                                        contentDescription = if (hasSavedSecret) strings.savedPlaceholder else labels.providerKeyMissing
                                    },
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SettingsBadge(
                                label = if (isLocal) labels.providerLocalBadge else labels.providerCloudBadge,
                                energy = if (isLocal) extColors.energyEmerald else extColors.energyCobalt,
                            )
                            roles.forEach { (label, active) ->
                                if (active) SettingsBadge(label, extColors.energyCobalt)
                            }
                        }
                        testResult?.let { result ->
                            val statusColor = if (result.ok) extColors.success else MaterialTheme.colorScheme.error
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    if (result.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                    null, modifier = Modifier.size(15.dp), tint = statusColor,
                                )
                                Text(
                                    "${result.message} (${result.latencyMs} ms)",
                                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                    color = statusColor,
                                )
                            }
                        }
                    }
                    Icon(
                        if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        if (expanded) strings.collapseDetails else strings.expandDetails,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SaltHairlineDivider()
                    if (isTesting) {
                        SaltEnergyProgressBar(Modifier.progressSemantics(), energy = extColors.energyCobalt, height = 3.dp)
                    }
                    OutlinedTextField(
                        shape = SaltContours.Chip,
                        value = provider.baseUrl,
                        onValueChange = { onUpdate(provider.copy(baseUrl = it.singleLine().replace(" ", ""))) },
                        label = { Text(strings.apiUrlLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Next,
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        shape = SaltContours.Chip,
                        value = provider.model,
                        onValueChange = { onUpdate(provider.copy(model = it.singleLine())) },
                        label = { Text(strings.modelNameLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (provider.apiKeyRef.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                shape = SaltContours.Chip,
                                value = secretDraft,
                                onValueChange = onSecretDraftChange,
                                label = { Text(strings.apiKeyLabel) },
                                placeholder = if (hasSavedSecret) {
                                    { Text(strings.savedPlaceholder) }
                                } else {
                                    null
                                },
                                supportingText = { Text(labels.vaultKeyManagedHint) },
                                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showSecret = !showSecret }) {
                                        Icon(
                                            imageVector = if (showSecret) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = if (showSecret) strings.hideSecretDesc else strings.showSecretDesc,
                                        )
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    imeAction = ImeAction.Done,
                                    keyboardType = KeyboardType.Password,
                                    autoCorrectEnabled = false,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(onClick = onSaveSecret, enabled = secretDraft.isNotBlank(), shape = SaltContours.Pill) {
                                Text(strings.saveKeyAction)
                            }
                        }
                    }

                    SettingsChipRow {
                        roles.forEach { (label, active, onSelect) ->
                            SaltFilterChip(
                                selected = active,
                                onClick = onSelect,
                                label = { Text(label) },
                                energy = extColors.energyCobalt,
                            )
                        }
                    }
                    FilledTonalButton(onClick = onTestConnectivity, enabled = isTestEnabled, shape = SaltContours.Pill) {
                        Icon(Icons.Rounded.NetworkCheck, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isTesting) strings.testingAction else strings.testConnectionAction)
                    }
                }
            }
        }
    }
}
