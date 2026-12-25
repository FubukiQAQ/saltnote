package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.saltnote.ui.components.SaltCompactSurface
import com.saltnote.ui.components.SaltEnergyProgressBar
import com.saltnote.ui.components.SaltFacetIcon
import com.saltnote.ui.components.SaltFloatingPill
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltLuminousOrb
import com.saltnote.ui.components.SaltSectionHeader
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.PlatformBackHandler
import com.saltnote.ui.platform.isDesktopPlatform
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.SettingsCategory
import com.saltnote.ui.state.SettingsState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme

private val noSettingsExit: () -> Unit = {}

@Composable
fun SettingsScreen(state: SaltAppState, isCompact: Boolean = false, onExitSettings: () -> Unit = noSettingsExit) {
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    val settings = state.settingsState
    val colors = SaltTheme.colors
    val selected = settings.selectedCategory
    val showExitButton = isCompact || onExitSettings !== noSettingsExit

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val isSinglePane = maxWidth < 720.dp
        var wasSinglePane by remember { mutableStateOf(isSinglePane) }
        val shrinkingToSinglePane = !wasSinglePane && isSinglePane
        val showingCategoryList = isSinglePane && !settings.compactShowingDetail && !shrinkingToSinglePane
        LaunchedEffect(isSinglePane) {
            if (shrinkingToSinglePane) settings.compactShowingDetail = true
            wasSinglePane = isSinglePane
        }

        if (isSinglePane) {
            PlatformBackHandler(enabled = true) {
                if (showingCategoryList) onExitSettings() else settings.compactShowingDetail = false
            }
        }

        val backFocus = remember { FocusRequester() }
        val categoryFocus = remember { FocusRequester() }
        var detailHasFocus by remember { mutableStateOf(false) }
        Row(
            modifier = Modifier
                .widthIn(max = 1080.dp)
                .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    if (isSinglePane && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        when {
                            settings.compactShowingDetail -> {
                                settings.compactShowingDetail = false
                                true
                            }
                            showingCategoryList && showExitButton -> {
                                onExitSettings()
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .padding(horizontal = if (isSinglePane) 12.dp else 24.dp, vertical = if (isSinglePane) 0.dp else 20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (!isSinglePane) {
                Surface(
                    modifier = Modifier.width(232.dp),
                    shape = SaltContours.Block,
                    color = colors.panel,
                    border = BorderStroke(1.dp, colors.divider),
                    shadowElevation = 0.dp,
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
                                category = category,
                                isSelected = selected == category,
                                isDirty = settings.categoryIsDirty(category),
                                showChevron = false,
                                onClick = { settings.selectedCategory = category },
                            )
                        }
                    }
                }
            }

            if (showingCategoryList) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    SettingsNavigationBar(
                        title = strings.settingsTitle,
                        showExit = showExitButton,
                        onNavigate = onExitSettings,
                    )
                    SaltHairlineDivider()
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SettingsCategory.entries.forEach { category ->
                            SettingsCategoryItem(
                                category = category,
                                isSelected = false,
                                isDirty = settings.categoryIsDirty(category),
                                showChevron = true,
                                modifier = if (category == selected) Modifier.focusRequester(categoryFocus) else Modifier,
                                onClick = {
                                    settings.selectedCategory = category
                                    settings.compactShowingDetail = true
                                },
                            )
                        }
                    }
                }
                LaunchedEffect(Unit) {
                    if (isDesktopPlatform()) {
                        withFrameNanos { }
                        runCatching { categoryFocus.requestFocus() }
                    }
                }
            } else {
                Column(
                    Modifier.weight(1f).widthIn(max = 760.dp).fillMaxHeight()
                        .onFocusChanged { detailHasFocus = it.hasFocus }
                        .focusGroup(),
                ) {
                    if (isSinglePane) {
                        SettingsNavigationBar(
                            title = selected.title(strings),
                            showExit = false,
                            showBack = true,
                            buttonModifier = Modifier.focusRequester(backFocus),
                            onNavigate = { settings.compactShowingDetail = false },
                        )
                        SaltHairlineDivider()
                        LaunchedEffect(Unit) {
                            if (isDesktopPlatform() && !detailHasFocus) {
                                withFrameNanos { }
                                runCatching { backFocus.requestFocus() }
                            }
                        }
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(top = if (isSinglePane) 12.dp else 0.dp),
                    ) {
                        SettingsCategoryBanner(state, selected)
                    }
                    key(state.client, selected) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                                .padding(top = if (isSinglePane) 12.dp else 8.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            val energy = selected.energy(colors)
                            when (selected) {
                                SettingsCategory.General -> GeneralSettingsSection(state, energy)
                                SettingsCategory.AiModels -> if (settings.savedRouterConfig == null) {
                                    SaltTonalSection {
                                        SaltEnergyProgressBar(Modifier.progressSemantics(), energy = energy)
                                    }
                                } else {
                                    SettingsAiModelsSection(state, energy)
                                }
                                SettingsCategory.Intelligence -> if (settings.savedRouterConfig == null) {
                                    SaltTonalSection {
                                        SaltEnergyProgressBar(Modifier.progressSemantics(), energy = energy)
                                    }
                                } else {
                                    IntelligenceSettingsSection(state, energy)
                                }
                                SettingsCategory.StorageAndEditor -> StorageAndEditorSettingsSection(state, energy)
                                SettingsCategory.About -> AboutSettingsSection(state, energy)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsNavigationBar(
    title: String,
    showExit: Boolean,
    onNavigate: () -> Unit,
    showBack: Boolean = false,
    buttonModifier: Modifier = Modifier,
) {
    val labels = LocalSaltStrings.current.v071BetaStrings
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (showBack || showExit) {
            IconButton(
                onClick = onNavigate,
                modifier = buttonModifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    if (showBack) Icons.AutoMirrored.Rounded.ArrowBack else Icons.Rounded.Close,
                    contentDescription = if (showBack) labels.backToCategories else labels.exitSettings,
                )
            }
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun SettingsCategoryItem(
    category: SettingsCategory,
    isSelected: Boolean,
    isDirty: Boolean,
    showChevron: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalSaltStrings.current
    val colors = SaltTheme.colors
    val energy = category.energy(colors)
    SaltCompactSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().semantics { selected = isSelected },
        shape = SaltContours.Control,
        color = if (isSelected) colors.selected else Color.Transparent,
        contentColor = if (isSelected) colors.onSelected else colors.body,
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SaltFacetIcon(category.icon, energy, containerSize = 30.dp, iconSize = 16.dp, active = isSelected)
            Column(Modifier.weight(1f)) {
                Text(category.title(strings), style = MaterialTheme.typography.titleSmall)
                Text(category.summary(strings), style = MaterialTheme.typography.bodySmall)
            }
            if (isDirty) {
                val amber = colors.energyAmber
                SaltLuminousOrb(
                    amber.core, amber.luminous, pulsing = false,
                    modifier = Modifier.semantics { contentDescription = strings.v071BetaStrings.unsavedBadge },
                )
            }
            if (showChevron) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
        }
    }
}

private fun SettingsState.categoryIsDirty(category: SettingsCategory): Boolean = when (category) {
    SettingsCategory.AiModels -> hasUnsavedAiChanges || aiSaveError != null
    SettingsCategory.Intelligence -> hasUnsavedIntelligenceChanges || intelligenceSaveError != null
    else -> false
}

@Composable
private fun SettingsCategoryBanner(state: SaltAppState, category: SettingsCategory) {
    val settings = state.settingsState
    val strings = LocalSaltStrings.current
    val labels = strings.v071BetaStrings
    when (category) {
        SettingsCategory.AiModels -> if (settings.categoryIsDirty(category)) {
            UnsavedSettingsBanner(
                message = labels.aiUnsavedBanner,
                errorMessage = settings.aiSaveError,
                isSaving = settings.isSavingAi,
                saveLabel = labels.saveCategoryAction,
                discardLabel = strings.v05BetaStrings.settingsDiscardChanges,
                onDiscard = settings::discardAiChanges,
                onSave = { state.saveAiSettings() },
            )
        }
        SettingsCategory.Intelligence -> if (settings.categoryIsDirty(category)) {
            UnsavedSettingsBanner(
                message = labels.intelligenceUnsavedBanner,
                errorMessage = settings.intelligenceSaveError,
                isSaving = settings.isSavingIntelligence,
                saveLabel = labels.saveCategoryAction,
                discardLabel = strings.v05BetaStrings.settingsDiscardChanges,
                onDiscard = settings::discardIntelligenceChanges,
                onSave = { state.saveIntelligenceSettings() },
            )
        }
        else -> Unit
    }
}
