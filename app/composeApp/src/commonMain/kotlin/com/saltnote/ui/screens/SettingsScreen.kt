package com.saltnote.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.ProviderConfigDto
import com.saltnote.bridge.RouterConfigDto
import com.saltnote.ui.components.SaltFilterChip
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltKeycapHint
import com.saltnote.ui.components.SaltSectionHeader
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.i18n.AiOutputLanguage
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.platform.pickVaultDirectory
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltTheme

@Composable
fun SettingsScreen(state: SaltAppState) {
    val strings = LocalSaltStrings.current
    val currentRouter = state.routerConfig
    var defaultTextId by remember(currentRouter) { mutableStateOf(currentRouter?.defaultTextProvider ?: "ollama-local") }
    var defaultVisionId by remember(currentRouter) { mutableStateOf(currentRouter?.defaultVisionProvider ?: "ollama-local") }
    var defaultAudioId by remember(currentRouter) { mutableStateOf(currentRouter?.defaultAudioProvider ?: "gemini-byok") }
    var localWhisperUrl by remember(currentRouter) { mutableStateOf(currentRouter?.localWhisperUrl ?: "") }
    var saltRelayEnabled by remember(currentRouter) { mutableStateOf(currentRouter?.saltRelayEnabled ?: false) }
    var vaultGroundingEnabled by remember(currentRouter?.vaultGroundingEnabled) {
        mutableStateOf(currentRouter?.vaultGroundingEnabled ?: true)
    }
    var embeddingProvider by remember(currentRouter?.defaultEmbeddingProvider) {
        mutableStateOf(currentRouter?.defaultEmbeddingProvider.orEmpty())
    }
    var embeddingModel by remember(currentRouter?.embeddingModel) {
        mutableStateOf(currentRouter?.embeddingModel.orEmpty())
    }
    var showEmbeddings by remember { mutableStateOf(false) }
    var editableProviders by remember(currentRouter) {
        mutableStateOf(currentRouter?.providers ?: emptyList())
    }
    val keyInputs = remember { mutableStateMapOf<String, String>() }

    fun buildRouterConfigDto(): RouterConfigDto = RouterConfigDto(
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

    fun buildSecretSnapshot(): Map<String, String> {
        val out = mutableMapOf<String, String>()
        editableProviders.forEach { p ->
            val draft = keyInputs[p.id]?.trim().orEmpty()
            if (p.apiKeyRef.isNotBlank() && draft.isNotEmpty()) {
                out[p.apiKeyRef] = draft
            }
        }
        return out
    }

    fun clearSavedKeyDrafts() {
        editableProviders.forEach { p ->
            if (!keyInputs[p.id].isNullOrBlank()) {
                keyInputs.remove(p.id)
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 860.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(strings.settingsTitle, style = MaterialTheme.typography.headlineMedium)

            // Vault & Appearance Section
            SaltTonalSection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.FolderOpen, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(strings.vaultDirectoryTitle, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = state.client.vaultPath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            pickVaultDirectory(
                                initialPath = state.client.vaultPath,
                                strings = strings,
                                onPicked = { chosen -> state.switchVaultDirectory(chosen) },
                                onMessage = { msg -> state.notifyMessage(msg) },
                            )
                        },
                    ) { Text(strings.switchAction) }
                }

                SaltHairlineDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.DarkMode, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(strings.darkThemeTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Switch(checked = state.darkTheme, onCheckedChange = { state.darkTheme = it })
                }

                if (isDesktopPlatform()) {
                    SaltHairlineDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { state.showShortcutCheatsheet = true }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Keyboard, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(strings.cmdShortcutsTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        SaltKeycapHint(keys = "Ctrl + /")
                    }
                }
            }

            // Language Settings Section
            SaltTonalSection {
                SaltSectionHeader(icon = Icons.Rounded.Language, title = strings.languageCardTitle)

                Text(
                    text = strings.uiLanguageLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppLanguage.entries.forEach { lang ->
                        val label = if (lang == AppLanguage.System) strings.langFollowSystem else lang.nativeLabel
                        SaltFilterChip(
                            selected = state.uiLanguage.equals(lang.code, ignoreCase = true),
                            onClick = {
                                state.updateLanguageSettings(lang.code, state.aiOutputLanguage)
                            },
                            label = { Text(label) },
                        )
                    }
                }

                Text(
                    text = strings.aiOutputLanguageLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AiOutputLanguage.entries.forEach { lang ->
                        val label = when (lang) {
                            AiOutputLanguage.FollowUi -> strings.langFollowUi
                            AiOutputLanguage.ZhCn -> AppLanguage.ZhCn.nativeLabel
                            AiOutputLanguage.ZhTw -> AppLanguage.ZhTw.nativeLabel
                            AiOutputLanguage.En -> AppLanguage.En.nativeLabel
                            AiOutputLanguage.Ja -> AppLanguage.Ja.nativeLabel
                            AiOutputLanguage.Ko -> AppLanguage.Ko.nativeLabel
                        }
                        SaltFilterChip(
                            selected = state.aiOutputLanguage.equals(lang.code, ignoreCase = true),
                            onClick = {
                                state.updateLanguageSettings(state.uiLanguage, lang.code)
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }

            // AI Providers & SaltRelay Section (Accordion Provider Cards)
            SaltTonalSection {
                SaltSectionHeader(
                    icon = Icons.Rounded.Key,
                    title = strings.aiConfigTitle,
                    trailing = {
                        Button(
                            onClick = {
                                val secrets = buildSecretSnapshot()
                                state.saveRouterConfig(
                                    buildRouterConfigDto(),
                                    unsavedSecrets = secrets,
                                )
                                clearSavedKeyDrafts()
                            },
                        ) { Text(strings.saveAllConfig) }
                    },
                )

                val activeTextName = editableProviders.firstOrNull { it.id == defaultTextId }?.let { "${it.name} · ${it.model}" } ?: defaultTextId
                val activeVisionName = editableProviders.firstOrNull { it.id == defaultVisionId }?.let { "${it.name} · ${it.model}" } ?: defaultVisionId
                val activeAudioName = editableProviders.firstOrNull { it.id == defaultAudioId }?.let { "${it.name} · ${it.model}" } ?: defaultAudioId
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${strings.defaultTextLabel}: $activeTextName", style = MaterialTheme.typography.bodySmall)
                        Text("${strings.defaultVisionLabel}: $activeVisionName", style = MaterialTheme.typography.bodySmall)
                        Text("${strings.defaultAudioLabel}: $activeAudioName", style = MaterialTheme.typography.bodySmall)
                    }
                }

                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(strings.vaultGroundingTitle, style = MaterialTheme.typography.titleSmall)
                                Text(strings.vaultGroundingSubtitle, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = vaultGroundingEnabled,
                                enabled = !state.isSyncingEmbeddings,
                                onCheckedChange = { checked ->
                                    vaultGroundingEnabled = checked
                                    state.saveRouterConfig(buildRouterConfigDto(), buildSecretSnapshot())
                                    clearSavedKeyDrafts()
                                },
                            )
                        }
                        SaltHairlineDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable { showEmbeddings = !showEmbeddings }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(strings.embeddingSectionTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Icon(
                                if (showEmbeddings) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                if (showEmbeddings) strings.collapseDetails else strings.expandDetails,
                                Modifier.size(18.dp),
                            )
                        }
                        AnimatedVisibility(visible = showEmbeddings) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val embeddingProviders = editableProviders.filter { provider ->
                                    provider.baseUrl.isNotBlank() && when (provider.kind) {
                                        "ollama_local" -> provider.model.isNotBlank() || embeddingModel.isNotBlank()
                                        "open_ai_compatible" ->
                                            provider.apiKeyRef.isBlank() ||
                                                !keyInputs[provider.id].isNullOrBlank() ||
                                                state.client.secretVault.hasSecret(provider.apiKeyRef)
                                        else -> false
                                    }
                                }
                                Text(strings.embeddingProviderLabel, style = MaterialTheme.typography.labelMedium)
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    SaltFilterChip(
                                        selected = embeddingProvider.isBlank(),
                                        onClick = { embeddingProvider = "" },
                                        label = { Text(strings.embeddingNoneOption) },
                                    )
                                    embeddingProviders.forEach { provider ->
                                        SaltFilterChip(
                                            selected = embeddingProvider == provider.id,
                                            onClick = { embeddingProvider = provider.id },
                                            label = { Text(provider.name) },
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = embeddingModel,
                                    onValueChange = { embeddingModel = it },
                                    label = { Text(strings.embeddingModelLabel) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                FilledTonalButton(
                                    onClick = {
                                        state.syncVaultEmbeddings(buildRouterConfigDto(), buildSecretSnapshot())
                                        clearSavedKeyDrafts()
                                    },
                                    enabled = !state.isSyncingEmbeddings &&
                                        embeddingProviders.any {
                                            it.id == embeddingProvider && (embeddingModel.isNotBlank() || it.model.isNotBlank())
                                        },
                                ) {
                                    Text(if (state.isSyncingEmbeddings) strings.embeddingSyncing else strings.embeddingSyncAction)
                                }
                                state.lastEmbeddingReport?.let { report ->
                                    Text(
                                        "${report.modelId} · ${strings.embeddingIndexedLabel} ${report.indexedChunks} · " +
                                            "${strings.embeddingSkippedLabel} ${report.skippedChunks} · " +
                                            "${strings.embeddingFailedLabel} ${report.failedChunks}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // SaltRelay LAN Compute Relay & Local Whisper Endpoint
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, SaltTheme.colors.hairlineDivider),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(strings.saltRelayTitle, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = strings.saltRelaySubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = saltRelayEnabled,
                                onCheckedChange = { checked ->
                                    saltRelayEnabled = checked
                                    val secrets = buildSecretSnapshot()
                                    state.saveRouterConfig(
                                        buildRouterConfigDto().copy(saltRelayEnabled = checked),
                                        unsavedSecrets = secrets,
                                    )
                                    clearSavedKeyDrafts()
                                },
                            )
                        }

                        OutlinedTextField(
                            value = localWhisperUrl,
                            onValueChange = { raw ->
                                localWhisperUrl = raw.replace("\n", "").replace("\r", "").replace(" ", "")
                            },
                            label = { Text(strings.localWhisperUrlLabel) },
                            placeholder = { Text("http://127.0.0.1:8080/v1/audio/transcriptions") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Done,
                                keyboardType = KeyboardType.Uri,
                                autoCorrectEnabled = false,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                editableProviders.forEachIndexed { idx, provider ->
                    val savedSecret = remember(provider.apiKeyRef, state.routerSecretEpoch) {
                        provider.apiKeyRef.isNotBlank() &&
                            state.client.secretVault.hasSecret(provider.apiKeyRef)
                    }
                    ProviderCardEditor(
                        provider = provider,
                        isDefaultText = defaultTextId == provider.id,
                        isDefaultVision = defaultVisionId == provider.id,
                        isDefaultAudio = defaultAudioId == provider.id,
                        hasSavedSecret = savedSecret,
                        secretDraft = keyInputs[provider.id].orEmpty(),
                        isTesting = state.testingProviderId == provider.id,
                        testResult = state.connectivityResults.value[provider.id],
                        initiallyExpanded = defaultTextId == provider.id || defaultVisionId == provider.id || defaultAudioId == provider.id,
                        onUpdate = { updated ->
                            editableProviders = editableProviders.toMutableList().also { it[idx] = updated }
                        },
                        onSetDefaultText = {
                            defaultTextId = provider.id
                            val secrets = buildSecretSnapshot()
                            state.saveRouterConfig(
                                buildRouterConfigDto(),
                                unsavedSecrets = secrets,
                            )
                            clearSavedKeyDrafts()
                        },
                        onSetDefaultVision = {
                            defaultVisionId = provider.id
                            val secrets = buildSecretSnapshot()
                            state.saveRouterConfig(
                                buildRouterConfigDto(),
                                unsavedSecrets = secrets,
                            )
                            clearSavedKeyDrafts()
                        },
                        onSetDefaultAudio = {
                            defaultAudioId = provider.id
                            val secrets = buildSecretSnapshot()
                            state.saveRouterConfig(
                                buildRouterConfigDto(),
                                unsavedSecrets = secrets,
                            )
                            clearSavedKeyDrafts()
                        },
                        onSecretDraftChange = { raw ->
                            keyInputs[provider.id] = raw.replace("\n", "").replace("\r", "")
                        },
                        onSaveSecret = {
                            val secret = keyInputs[provider.id].orEmpty()
                            state.saveRouterConfig(
                                buildRouterConfigDto(),
                                unsavedSecrets = mapOf(provider.apiKeyRef to secret),
                            )
                            keyInputs.remove(provider.id)
                        },
                        onTestConnectivity = {
                            val secrets = buildSecretSnapshot()
                            state.saveAndTestProvider(
                                cfg = buildRouterConfigDto(),
                                providerId = provider.id,
                                unsavedSecrets = secrets,
                            )
                            clearSavedKeyDrafts()
                        },
                    )
                }
            }
        }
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

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, extColors.hairlineDivider),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(provider.name, style = MaterialTheme.typography.titleSmall)
                        if (provider.apiKeyRef.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (hasSavedSecret) extColors.success else MaterialTheme.colorScheme.outlineVariant),
                            )
                        }
                    }
                    Text(
                        text = provider.model.ifBlank { provider.baseUrl },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SaltFilterChip(
                        selected = isDefaultText,
                        onClick = onSetDefaultText,
                        label = { Text(strings.defaultTextChip) },
                    )
                    SaltFilterChip(
                        selected = isDefaultVision,
                        onClick = onSetDefaultVision,
                        label = { Text(strings.defaultVisionChip) },
                    )
                    SaltFilterChip(
                        selected = isDefaultAudio,
                        onClick = onSetDefaultAudio,
                        label = { Text(strings.defaultAudioChip) },
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) strings.collapseDetails else strings.expandDetails,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SaltHairlineDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = provider.baseUrl,
                            onValueChange = { raw ->
                                val cleaned = raw.replace("\n", "").replace("\r", "").replace(" ", "")
                                onUpdate(provider.copy(baseUrl = cleaned))
                            },
                            label = { Text(strings.apiUrlLabel) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Next,
                                keyboardType = KeyboardType.Uri,
                                autoCorrectEnabled = false,
                            ),
                            modifier = Modifier.weight(1.4f),
                        )
                        OutlinedTextField(
                            value = provider.model,
                            onValueChange = { raw ->
                                val cleaned = raw.replace("\n", "").replace("\r", "")
                                onUpdate(provider.copy(model = cleaned))
                            },
                            label = { Text(strings.modelNameLabel) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Next,
                                autoCorrectEnabled = false,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (provider.apiKeyRef.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = secretDraft,
                                onValueChange = onSecretDraftChange,
                                label = { Text(strings.apiKeyLabel) },
                                placeholder = if (hasSavedSecret) {
                                    { Text(strings.savedPlaceholder) }
                                } else {
                                    null
                                },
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
                            FilledTonalButton(onClick = onSaveSecret) {
                                Text(strings.saveKeyAction)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onTestConnectivity,
                            enabled = !isTesting,
                        ) {
                            if (isTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.Rounded.NetworkCheck, null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (isTesting) strings.testingAction else strings.testConnectionAction)
                        }
                        if (testResult != null) {
                            Icon(
                                imageVector = if (testResult.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                contentDescription = null,
                                tint = if (testResult.ok) extColors.success else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "${testResult.message} (${testResult.latencyMs}ms)",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (testResult.ok) extColors.success else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}
