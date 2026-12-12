package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.ConnectivityTestResultDto
import com.saltnote.bridge.DiscoveredModelDto
import com.saltnote.bridge.ProviderConfigDto
import com.saltnote.bridge.RouterConfigDto
import com.saltnote.bridge.SaltNoteClient
import kotlin.random.Random

enum class SettingsCategory {
    General,
    AiModels,
    Intelligence,
    StorageAndEditor,
    About,
}

data class ProviderModelEntry(val id: String, val model: String)

data class ProviderConnectionGroup(
    val groupId: String,
    val name: String,
    val kind: String,
    val baseUrl: String,
    val apiKeyRef: String,
    val models: List<ProviderModelEntry>,
)

private fun String.firstNonEmptyLine(): String =
    lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

fun sanitizeProviderBaseUrlForStorage(rawUrl: String): String {
    val line = rawUrl.firstNonEmptyLine()
    return buildString {
        var atTokenStart = true
        for ((index, char) in line.withIndex()) {
            if (atTokenStart && line.startsWith("sk-", index)) break
            atTokenStart = char.isWhitespace()
            if (!atTokenStart && !char.isISOControl()) append(char)
        }
    }.trimEnd('/')
}

fun normalizeSettingsBaseUrl(kind: String, rawUrl: String): String {
    val protocol = kind.trim()
    val firstLine = rawUrl.lineSequence().map { it.trim { char -> char.isWhitespace() || char.isISOControl() } }
        .firstOrNull { it.isNotEmpty() }.orEmpty()
    val cleaned = sanitizeProviderBaseUrlForStorage(firstLine)
    val tailStart = cleaned.indexOfAny(charArrayOf('?', '#')).takeIf { it >= 0 } ?: cleaned.length
    val address = cleaned.substring(0, tailStart)
    val schemeEnd = address.indexOf("://")
    val pathStart = if (schemeEnd < 0) 0 else address.indexOf('/', startIndex = schemeEnd + 3)
    if (pathStart < 0) return cleaned

    val suffixes = when (protocol) {
        "open_ai_compatible" -> listOf("/chat/completions", "/models", "/embeddings")
        "anthropic" -> listOf("/messages", "/models")
        "gemini" -> listOf("/v1beta/models", "/models")
        "ollama_local" -> listOf("/chat/completions", "/models", "/embeddings", "/api/tags")
        else -> emptyList()
    }
    val path = address.substring(pathStart).trimEnd('/')
    val suffix = suffixes.firstOrNull { path.endsWith(it) }
    val endpointBase = (suffix?.let(path::removeSuffix) ?: path).trimEnd('/')
    val connectionBase = if (protocol == "ollama_local") endpointBase.removeSuffix("/v1") else endpointBase
    return address.substring(0, pathStart) + connectionBase.trimEnd('/') + cleaned.substring(tailStart)
}

internal fun extractUrlOrigin(rawUrl: String): String? {
    val cleaned = sanitizeProviderBaseUrlForStorage(rawUrl)
    val schemeEnd = cleaned.indexOf("://")
    if (schemeEnd <= 0) return null
    val scheme = cleaned.substring(0, schemeEnd).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val rest = cleaned.substring(schemeEnd + 3)
    val authorityEnd = rest.indexOfAny(charArrayOf('/', '?', '#')).takeIf { it >= 0 } ?: rest.length
    val authority = rest.substring(0, authorityEnd).trim().lowercase()
    if (authority.isEmpty()) return null
    val normalizedAuthority = when {
        scheme == "http" && authority.endsWith(":80") -> authority.removeSuffix(":80")
        scheme == "https" && authority.endsWith(":443") -> authority.removeSuffix(":443")
        else -> authority
    }
    return "$scheme://$normalizedAuthority"
}

private fun connectionKey(kind: String, baseUrl: String, apiKeyRef: String) =
    Triple(kind.trim(), normalizeSettingsBaseUrl(kind, baseUrl), apiKeyRef.trim())

private fun ProviderConnectionGroup.connectionKey() = connectionKey(kind, baseUrl, apiKeyRef)

fun groupProvidersIntoConnections(
    providers: List<ProviderConfigDto>,
    existingGroups: List<ProviderConnectionGroup> = emptyList(),
): List<ProviderConnectionGroup> {
    val byConnection = providers.groupBy { connectionKey(it.kind, it.baseUrl, it.apiKeyRef) }
    val existingByModelId = existingGroups.flatMap { group -> group.models.map { it.id to group } }.toMap()
    val existingByKey = existingGroups.groupBy { it.connectionKey() }
    val usedIds = mutableSetOf<String>()
    val matchedIds = mutableMapOf<Triple<String, String, String>, String>()

    for ((key, members) in byConnection) {
        val overlapping = members.mapNotNull { existingByModelId[it.id] }
        val match = overlapping.firstOrNull { it.groupId !in usedIds && it.connectionKey() == key }
            ?: overlapping.firstOrNull { it.groupId !in usedIds }
        if (match != null) {
            matchedIds[key] = match.groupId
            usedIds += match.groupId
        }
    }
    for (key in byConnection.keys - matchedIds.keys) {
        val match = existingByKey[key]?.firstOrNull { it.groupId !in usedIds } ?: continue
        matchedIds[key] = match.groupId
        usedIds += match.groupId
    }

    val reservedIds = existingGroups.mapTo(usedIds) { it.groupId }
    return byConnection.map { (key, members) ->
        val first = members.first()
        val preferredUrlMember = if (key.first == "ollama_local") {
            members.firstOrNull { sanitizeProviderBaseUrlForStorage(it.baseUrl).endsWith("/v1") } ?: first
        } else {
            first
        }
        val groupId = matchedIds[key] ?: uniqueSettingsId("connection-${first.id}", reservedIds)
        reservedIds += groupId
        ProviderConnectionGroup(
            groupId = groupId,
            name = first.name,
            kind = key.first,
            baseUrl = sanitizeProviderBaseUrlForStorage(preferredUrlMember.baseUrl),
            apiKeyRef = key.third,
            models = members.map { ProviderModelEntry(it.id, it.model) },
        )
    }
}

fun flattenConnectionsToProviders(groups: List<ProviderConnectionGroup>): List<ProviderConfigDto> =
    groups.flatMap { group ->
        group.models.map { entry ->
            ProviderConfigDto(
                id = entry.id,
                name = group.name,
                kind = group.kind,
                baseUrl = group.baseUrl,
                model = entry.model,
                apiKeyRef = group.apiKeyRef,
            )
        }
    }

private fun settingsIdPart(value: String): String =
    value.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

private fun uniqueSettingsId(base: String, existing: Set<String>): String {
    var candidate = base
    var suffix = 2
    while (candidate in existing) {
        candidate = "${base}_${suffix++}"
    }
    return candidate
}

fun generateProviderModelId(connectionName: String, remoteModelId: String, existingIds: Set<String>): String {
    val connection = settingsIdPart(connectionName).ifEmpty { "provider" }
    val model = settingsIdPart(remoteModelId).ifEmpty { "model" }
    return uniqueSettingsId("${connection}_$model", existingIds)
}

private const val HEX_DIGITS = "0123456789abcdef"

private fun randomHexSuffix(byteCount: Int = 8): String =
    Random.nextBytes(byteCount).joinToString("") { byte ->
        val value = byte.toInt() and 0xFF
        "${HEX_DIGITS[value ushr 4]}${HEX_DIGITS[value and 0x0F]}"
    }

fun generateProviderApiKeyRef(connectionName: String, existingRefs: Set<String>): String {
    val name = settingsIdPart(connectionName).ifEmpty { "connection" }
    var candidate: String
    do {
        candidate = "vault://provider_${name}_${randomHexSuffix(8)}"
    } while (candidate in existingRefs)
    return candidate
}

fun defaultBaseUrlForProtocol(kind: String): String = when (kind.trim()) {
    "open_ai_compatible" -> "https://api.openai.com/v1"
    "anthropic" -> "https://api.anthropic.com"
    "gemini" -> "https://generativelanguage.googleapis.com"
    "ollama_local" -> "http://127.0.0.1:11434/v1"
    else -> ""
}

internal fun ProviderConfigDto.sanitizedForSettingsWrite(): ProviderConfigDto =
    copy(
        baseUrl = sanitizeProviderBaseUrlForStorage(baseUrl),
        model = model.firstNonEmptyLine().filterNot { it.isISOControl() }.trim(),
        apiKeyRef = apiKeyRef.trim(),
    )

data class ProviderConnectivityFingerprint(
    val kind: String,
    val normalizedBaseUrl: String,
    val model: String,
    val apiKeyRef: String,
    val secretEpoch: Int,
)

data class ProviderTestRecord(
    val result: ConnectivityTestResultDto,
    val fingerprint: ProviderConnectivityFingerprint,
)

data class ModelDiscoveryState(
    val isLoading: Boolean = false,
    val models: List<DiscoveredModelDto> = emptyList(),
    val truncated: Boolean = false,
    val errorMessage: String? = null,
    val fetched: Boolean = false,
)

data class AddProviderDraft(
    val isOpen: Boolean = false,
    val name: String = "",
    val kind: String = "open_ai_compatible",
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKeyDraft: String = "",
    val selectedModelIds: List<String> = emptyList(),
    val manualModelInput: String = "",
    val discovery: ModelDiscoveryState = ModelDiscoveryState(),
    val catalogSearch: String = "",
)

internal data class ConnectionModelPickerDraft(
    val manualModelInput: String = "",
    val catalogSearch: String = "",
    val checkedCatalogIds: Set<String> = emptySet(),
)

private val defaultSettingsConfig = RouterConfigDto(
    defaultTextProvider = "ollama-local",
    defaultVisionProvider = "ollama-local",
    providers = emptyList(),
)

internal fun RouterConfigDto.withAiSettingsFrom(draft: RouterConfigDto): RouterConfigDto =
    copy(
        defaultTextProvider = draft.defaultTextProvider,
        defaultVisionProvider = draft.defaultVisionProvider,
        defaultAudioProvider = draft.defaultAudioProvider,
        providers = draft.providers,
        localWhisperUrl = draft.localWhisperUrl,
        saltRelayEnabled = draft.saltRelayEnabled,
    )

internal fun RouterConfigDto.withIntelligenceSettingsFrom(draft: RouterConfigDto): RouterConfigDto =
    copy(
        vaultGroundingEnabled = draft.vaultGroundingEnabled,
        defaultEmbeddingProvider = draft.defaultEmbeddingProvider,
        embeddingModel = draft.embeddingModel,
    )

class SettingsState internal constructor(initialClient: SaltNoteClient) {
    private var boundClient = initialClient

    var selectedCategory by mutableStateOf(SettingsCategory.General)
    var compactShowingDetail by mutableStateOf(false)

    var savedRouterConfig by mutableStateOf<RouterConfigDto?>(null)

    var defaultTextId by mutableStateOf(defaultSettingsConfig.defaultTextProvider)
    var defaultVisionId by mutableStateOf(defaultSettingsConfig.defaultVisionProvider)
    var defaultAudioId by mutableStateOf(defaultSettingsConfig.defaultAudioProvider)
    var connections by mutableStateOf<List<ProviderConnectionGroup>>(emptyList())
    var localWhisperUrl by mutableStateOf("")
    var saltRelayEnabled by mutableStateOf(false)
    val secretDrafts = mutableStateMapOf<String, String>()
    val discoveredCatalogs = mutableStateMapOf<String, ModelDiscoveryState>()
    internal val connectionModelPickerDrafts = mutableStateMapOf<String, ConnectionModelPickerDraft>()
    var addProviderDraft by mutableStateOf(AddProviderDraft())
    val expandedConnectionIds = mutableStateMapOf<String, Boolean>()

    var vaultGroundingEnabled by mutableStateOf(true)
    var embeddingProviderId by mutableStateOf("")
    var embeddingModel by mutableStateOf("")

    var isSavingAi by mutableStateOf(false)
    var aiSaveError by mutableStateOf<String?>(null)
    var isSavingIntelligence by mutableStateOf(false)
    var intelligenceSaveError by mutableStateOf<String?>(null)
    val savingSecretGroupIds = mutableStateMapOf<String, Boolean>()
    val secretSaveErrors = mutableStateMapOf<String, String>()
    var languageSaveError by mutableStateOf<String?>(null)
    var uiPrefsSaveError by mutableStateOf<String?>(null)
    var lastEmbeddingError by mutableStateOf<String?>(null)

    val secretKeyEpochs = mutableStateMapOf<String, Int>()
    val testRecords = mutableStateMapOf<String, ProviderTestRecord>()

    val flattenedProviders: List<ProviderConfigDto>
        get() = flattenConnectionsToProviders(connections)

    internal fun snapshotAiSettings(): RouterConfigDto = defaultSettingsConfig.copy(
        defaultTextProvider = defaultTextId,
        defaultVisionProvider = defaultVisionId,
        defaultAudioProvider = defaultAudioId,
        providers = flattenedProviders,
        localWhisperUrl = localWhisperUrl,
        saltRelayEnabled = saltRelayEnabled,
    )

    internal fun snapshotIntelligenceSettings(): RouterConfigDto = defaultSettingsConfig.copy(
        vaultGroundingEnabled = vaultGroundingEnabled,
        defaultEmbeddingProvider = embeddingProviderId,
        embeddingModel = embeddingModel,
    )

    val hasUnsavedAiChanges: Boolean
        get() {
            val saved = savedRouterConfig ?: return false
            // Compare against the same grouped view used to initialize the draft, including legacy interleaved records.
            val savedProviders = flattenConnectionsToProviders(groupProvidersIntoConnections(saved.providers))
            return defaultTextId != saved.defaultTextProvider ||
                defaultVisionId != saved.defaultVisionProvider ||
                defaultAudioId != saved.defaultAudioProvider ||
                localWhisperUrl.trim() != saved.localWhisperUrl.trim() ||
                saltRelayEnabled != saved.saltRelayEnabled ||
                flattenedProviders.map { it.sanitizedForSettingsWrite() } !=
                savedProviders.map { it.sanitizedForSettingsWrite() } ||
                secretDrafts.values.any { it.isNotBlank() }
        }

    val hasUnsavedIntelligenceChanges: Boolean
        get() {
            val saved = savedRouterConfig ?: return false
            return vaultGroundingEnabled != saved.vaultGroundingEnabled ||
                embeddingProviderId.trim() != saved.defaultEmbeddingProvider.trim() ||
                embeddingModel.trim() != saved.embeddingModel.trim()
        }

    val hasUnfinishedAddProviderDraft: Boolean
        get() {
            val draft = addProviderDraft
            if (!draft.isOpen) return false
            val defaultUrl = defaultBaseUrlForProtocol(draft.kind)
            return draft.name.isNotBlank() ||
                draft.apiKeyDraft.isNotBlank() ||
                draft.selectedModelIds.isNotEmpty() ||
                draft.manualModelInput.isNotBlank() ||
                (draft.baseUrl.trim().isNotEmpty() && draft.baseUrl.trim() != defaultUrl)
        }

    val hasAnyUnsavedChanges: Boolean
        get() = hasUnsavedAiChanges || hasUnsavedIntelligenceChanges || hasUnfinishedAddProviderDraft

    val hasUnsavedChangesAffectingEmbeddingSync: Boolean
        get() {
            val saved = savedRouterConfig ?: return false
            val savedProviderId = saved.defaultEmbeddingProvider.trim()
            return embeddingProviderId.trim() != savedProviderId ||
                embeddingModel.trim() != saved.embeddingModel.trim() ||
                (savedProviderId.isNotEmpty() && hasUnsavedChangesForModel(savedProviderId))
        }

    fun hasUnsavedChangesForModel(providerId: String): Boolean {
        val saved = savedRouterConfig?.providers?.firstOrNull { it.id == providerId }
            ?.sanitizedForSettingsWrite() ?: return true
        val connection = connections.firstOrNull { group -> group.models.any { it.id == providerId } } ?: return true
        val model = connection.models.first { it.id == providerId }
        val draft = saved.copy(
            kind = connection.kind,
            baseUrl = connection.baseUrl,
            model = model.model,
            apiKeyRef = connection.apiKeyRef,
        ).sanitizedForSettingsWrite()
        val kindChanged = draft.kind.trim() != saved.kind.trim()
        val endpointChanged = normalizeSettingsBaseUrl(draft.kind, draft.baseUrl) !=
            normalizeSettingsBaseUrl(saved.kind, saved.baseUrl)
        val modelChanged = draft.model != saved.model
        val keyRefChanged = draft.apiKeyRef != saved.apiKeyRef
        return kindChanged || endpointChanged || modelChanged || keyRefChanged ||
            !secretDrafts[connection.groupId].isNullOrBlank()
    }

    fun currentSavedFingerprint(providerId: String): ProviderConnectivityFingerprint? {
        val provider = savedRouterConfig?.providers?.firstOrNull { it.id == providerId }
            ?.sanitizedForSettingsWrite() ?: return null
        return ProviderConnectivityFingerprint(
            kind = provider.kind.trim(),
            normalizedBaseUrl = normalizeSettingsBaseUrl(provider.kind, provider.baseUrl),
            model = provider.model,
            apiKeyRef = provider.apiKeyRef,
            secretEpoch = secretKeyEpochs[provider.apiKeyRef] ?: 0,
        )
    }

    fun isTestResultStale(providerId: String): Boolean {
        val record = testRecords[providerId] ?: return false
        return hasUnsavedChangesForModel(providerId) || currentSavedFingerprint(providerId) != record.fingerprint
    }

    fun bumpSecretEpoch(apiKeyRef: String) {
        secretKeyEpochs[apiKeyRef] = (secretKeyEpochs[apiKeyRef] ?: 0) + 1
    }

    fun isModelInDiscoveredCatalog(groupId: String, remoteModelId: String): Boolean =
        discoveredMetadataForModel(groupId, remoteModelId) != null

    fun discoveredMetadataForModel(groupId: String, remoteModelId: String): DiscoveredModelDto? =
        discoveredCatalogs[groupId]?.models?.firstOrNull { it.id == remoteModelId.trim() }

    fun updateConnection(groupId: String, transform: (ProviderConnectionGroup) -> ProviderConnectionGroup) {
        val previous = connections.firstOrNull { it.groupId == groupId } ?: return
        var credentialsInvalidated = false
        connections = connections.map { group ->
            if (group.groupId != groupId) return@map group
            val updated = transform(group).copy(groupId = groupId, models = group.models)
            val protocolChanged = updated.kind.trim() != group.kind.trim()
            val originChanged = extractUrlOrigin(updated.baseUrl) != extractUrlOrigin(group.baseUrl)
            if ((protocolChanged || originChanged) &&
                updated.apiKeyRef.trim() == group.apiKeyRef.trim() &&
                (group.apiKeyRef.trim().isVaultKeyRef() || !secretDrafts[groupId].isNullOrBlank())
            ) {
                credentialsInvalidated = true
                updated.copy(apiKeyRef = "")
            } else {
                updated
            }
        }
        if (credentialsInvalidated) {
            secretDrafts.remove(groupId)
            secretSaveErrors.remove(groupId)
        }
        val current = connections.first { it.groupId == groupId }
        if (current.connectionKey() != previous.connectionKey()) {
            discoveredCatalogs.remove(groupId)
            connectionModelPickerDrafts[groupId]?.let {
                connectionModelPickerDrafts[groupId] = it.copy(checkedCatalogIds = emptySet())
            }
        }
    }

    fun addModelsToConnection(groupId: String, remoteModelIds: List<String>) {
        val existingIds = existingModelIds()
        connections = connections.map { group ->
            if (group.groupId != groupId) return@map group
            val existingModels = group.models.mapTo(mutableSetOf()) { it.model.trim() }
            val additions = remoteModelIds.map { it.trim() }.filter { it.isNotEmpty() && existingModels.add(it) }.map { model ->
                val id = generateProviderModelId(group.name, model, existingIds)
                existingIds += id
                ProviderModelEntry(id, model)
            }
            group.copy(models = group.models + additions)
        }
    }

    fun updateModelId(groupId: String, entryId: String, newRemoteModelId: String) {
        val model = newRemoteModelId.trim()
        if (model.isEmpty()) return
        connections = connections.map { group ->
            if (group.groupId != groupId || group.models.any { it.id != entryId && it.model.trim() == model }) {
                group
            } else {
                group.copy(models = group.models.map { if (it.id == entryId) it.copy(model = model) else it })
            }
        }
    }

    fun removeModelFromConnection(groupId: String, entryId: String) {
        val group = connections.firstOrNull { it.groupId == groupId } ?: return
        val remaining = group.models.filterNot { it.id == entryId }
        if (remaining.isEmpty()) {
            removeConnection(groupId)
        } else {
            connections = connections.map { if (it.groupId == groupId) it.copy(models = remaining) else it }
        }
    }

    fun removeConnection(groupId: String) {
        connections = connections.filterNot { it.groupId == groupId }
        secretDrafts.remove(groupId)
        discoveredCatalogs.remove(groupId)
        connectionModelPickerDrafts.remove(groupId)
        expandedConnectionIds.remove(groupId)
        secretSaveErrors.remove(groupId)
    }

    fun setSecretDraft(groupId: String, value: String) {
        val clean = value.replace("\n", "").replace("\r", "")
        val group = connections.firstOrNull { it.groupId == groupId } ?: return
        if (clean.isNotBlank()) {
            if (group.apiKeyRef.isBlank()) {
                val ref = generateProviderApiKeyRef(group.name, existingKeyRefs())
                updateConnection(groupId) { it.copy(apiKeyRef = ref) }
            }
            secretDrafts[groupId] = clean
        } else {
            secretDrafts.remove(groupId)
            val currentRef = group.apiKeyRef.trim()
            val refSavedInRouter = savedRouterConfig?.providers?.any { it.apiKeyRef.trim() == currentRef } == true
            val refWrittenInSession = (secretKeyEpochs[currentRef] ?: 0) > 0
            if (currentRef.isNotEmpty() && !refSavedInRouter && !refWrittenInSession) {
                updateConnection(groupId) { it.copy(apiKeyRef = "") }
            }
        }
        secretSaveErrors.remove(groupId)
    }

    fun commitAddProviderDraft(): String? {
        val draft = addProviderDraft
        val name = draft.name.trim()
        val kind = draft.kind.trim()
        val baseUrl = sanitizeProviderBaseUrlForStorage(draft.baseUrl)
        val models = (draft.selectedModelIds + draft.manualModelInput).map { it.trim() }
            .filter { it.isNotEmpty() }.distinct()
        if (name.isEmpty() || baseUrl.isEmpty() || models.isEmpty()) return null

        val keyRef = if (draft.apiKeyDraft.isBlank()) {
            ""
        } else {
            generateProviderApiKeyRef(name, existingKeyRefs())
        }
        val existingIds = existingModelIds()
        val entries = models.map { model ->
            val id = generateProviderModelId(name, model, existingIds)
            existingIds += id
            ProviderModelEntry(id, model)
        }
        val reservedGroupIds = connections.mapTo(mutableSetOf()) { it.groupId }
        reservedGroupIds.addAll(savingSecretGroupIds.keys)
        val groupId = uniqueSettingsId("connection-${entries.first().id}", reservedGroupIds)
        connections += ProviderConnectionGroup(groupId, name, kind, baseUrl, keyRef, entries)
        if (draft.apiKeyDraft.isNotBlank()) setSecretDraft(groupId, draft.apiKeyDraft)
        if (draft.discovery.fetched) discoveredCatalogs[groupId] = draft.discovery
        addProviderDraft = AddProviderDraft()
        return groupId
    }

    private fun String.isVaultKeyRef(): Boolean =
        startsWith("vault://") && removePrefix("vault://").isNotBlank() && none { it.isWhitespace() || it.isISOControl() }

    private fun existingKeyRefs(): Set<String> = buildSet {
        connections.forEach { add(it.apiKeyRef.trim()) }
        savedRouterConfig?.providers?.forEach { add(it.apiKeyRef.trim()) }
    }

    private fun existingModelIds(): MutableSet<String> = mutableSetOf<String>().apply {
        connections.forEach { group -> group.models.forEach { add(it.id) } }
        savedRouterConfig?.providers?.forEach { add(it.id) }
    }

    fun discardAiChanges() {
        val previousGroups = connections.associateBy { it.groupId }
        loadAiFields(savedRouterConfig ?: defaultSettingsConfig)
        val validCatalogIds = connections.filter { group ->
            group.connectionKey() == previousGroups[group.groupId]?.connectionKey()
        }.mapTo(mutableSetOf()) { it.groupId }
        discoveredCatalogs.keys.retainAll(validCatalogIds)
        connectionModelPickerDrafts.clear()
        secretDrafts.clear()
        aiSaveError = null
        secretSaveErrors.clear()
        addProviderDraft = AddProviderDraft()
    }

    fun discardIntelligenceChanges() {
        loadIntelligenceFields(savedRouterConfig ?: defaultSettingsConfig)
        intelligenceSaveError = null
    }

    fun selectEmbeddingProvider(providerId: String) {
        val normalized = providerId.trim()
        if (normalized == embeddingProviderId.trim()) return
        embeddingProviderId = normalized
        val saved = savedRouterConfig
        embeddingModel = if (saved != null && normalized.isNotEmpty() && normalized == saved.defaultEmbeddingProvider.trim()) {
            saved.embeddingModel
        } else {
            ""
        }
    }

    fun syncBaseline(source: SaltNoteClient, config: RouterConfigDto) {
        if (source !== boundClient) return
        val isInitialLoad = savedRouterConfig == null
        val keepAiDraft = !isInitialLoad && hasUnsavedAiChanges
        val keepIntelligenceDraft = !isInitialLoad && hasUnsavedIntelligenceChanges
        savedRouterConfig = config
        if (!keepAiDraft) loadAiFields(config)
        if (!keepIntelligenceDraft) loadIntelligenceFields(config)
    }

    fun applyAiSaveSuccess(source: SaltNoteClient, saved: RouterConfigDto, preserveDraft: Boolean = false) {
        if (source !== boundClient) return
        savedRouterConfig = saved
        if (!preserveDraft) loadAiFields(saved)
        aiSaveError = null
    }

    fun applyIntelligenceSaveSuccess(source: SaltNoteClient, saved: RouterConfigDto, preserveDraft: Boolean = false) {
        if (source !== boundClient) return
        savedRouterConfig = saved
        if (!preserveDraft) loadIntelligenceFields(saved)
        intelligenceSaveError = null
    }

    fun bindClient(next: SaltNoteClient) {
        if (next === boundClient) return
        boundClient = next
        savedRouterConfig = null
        connections = emptyList()
        discardAiChanges()
        discardIntelligenceChanges()
        compactShowingDetail = false
        discoveredCatalogs.clear()
        expandedConnectionIds.clear()
        savingSecretGroupIds.clear()
        testRecords.clear()
        secretKeyEpochs.clear()
        isSavingAi = false
        isSavingIntelligence = false
        languageSaveError = null
        uiPrefsSaveError = null
        lastEmbeddingError = null
    }

    private fun loadAiFields(config: RouterConfigDto) {
        val previousGroups = connections
        val nextGroups = groupProvidersIntoConnections(config.providers, previousGroups)
        defaultTextId = config.defaultTextProvider
        defaultVisionId = config.defaultVisionProvider
        defaultAudioId = config.defaultAudioProvider
        connections = nextGroups
        localWhisperUrl = config.localWhisperUrl
        saltRelayEnabled = config.saltRelayEnabled
        migrateGroupScopedState(previousGroups, nextGroups)
    }

    private fun migrateGroupScopedState(
        previousGroups: List<ProviderConnectionGroup>,
        nextGroups: List<ProviderConnectionGroup>,
    ) {
        val nextIds = nextGroups.mapTo(mutableSetOf()) { it.groupId }
        val nextByModelId = nextGroups.flatMap { group -> group.models.map { it.id to group.groupId } }.toMap()
        val nextByKey = nextGroups.associateBy { it.connectionKey() }

        for (oldGroup in previousGroups) {
            if (oldGroup.groupId in nextIds) continue
            val targetId = oldGroup.models.firstNotNullOfOrNull { nextByModelId[it.id] }
                ?: nextByKey[oldGroup.connectionKey()]?.groupId
            if (targetId != null) {
                val oldDraft = secretDrafts.remove(oldGroup.groupId)
                if (!oldDraft.isNullOrBlank() && secretDrafts[targetId].isNullOrBlank()) {
                    secretDrafts[targetId] = oldDraft
                }
                val oldError = secretSaveErrors.remove(oldGroup.groupId)
                if (!oldError.isNullOrBlank() && secretSaveErrors[targetId].isNullOrBlank()) {
                    secretSaveErrors[targetId] = oldError
                }
                if (expandedConnectionIds.remove(oldGroup.groupId) == true) {
                    expandedConnectionIds[targetId] = true
                }
                val oldCatalog = discoveredCatalogs.remove(oldGroup.groupId)
                val targetGroup = nextGroups.firstOrNull { it.groupId == targetId }
                if (oldCatalog != null && targetGroup != null &&
                    targetGroup.connectionKey() == oldGroup.connectionKey() &&
                    !discoveredCatalogs.containsKey(targetId)
                ) {
                    discoveredCatalogs[targetId] = oldCatalog
                }
                connectionModelPickerDrafts.remove(oldGroup.groupId)
            }
        }
        secretDrafts.keys.retainAll(nextIds)
        secretSaveErrors.keys.retainAll(nextIds)
        expandedConnectionIds.keys.retainAll(nextIds)
        discoveredCatalogs.keys.retainAll(nextIds)
        connectionModelPickerDrafts.keys.retainAll(nextIds)
    }

    private fun loadIntelligenceFields(config: RouterConfigDto) {
        vaultGroundingEnabled = config.vaultGroundingEnabled
        embeddingProviderId = config.defaultEmbeddingProvider
        embeddingModel = config.embeddingModel
    }
}
