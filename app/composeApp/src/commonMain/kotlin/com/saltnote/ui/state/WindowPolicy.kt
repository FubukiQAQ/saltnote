package com.saltnote.ui.state

import androidx.compose.runtime.Immutable

enum class DesktopSidebarMode {
    CompactBottomBar,
    NarrowIconRail,
    ExpandedOverlay,
    ExpandedPersistent,
}

fun resolveDesktopSidebarMode(
    windowWidthDp: Float,
    userExpandedOverride: Boolean?,
): DesktopSidebarMode = when {
    windowWidthDp < 600f -> DesktopSidebarMode.CompactBottomBar
    windowWidthDp < 1200f -> if (userExpandedOverride == true) {
        DesktopSidebarMode.ExpandedOverlay
    } else {
        DesktopSidebarMode.NarrowIconRail
    }
    else -> if (userExpandedOverride == false) {
        DesktopSidebarMode.NarrowIconRail
    } else {
        DesktopSidebarMode.ExpandedPersistent
    }
}

fun persistentSidebarWidthDp(mode: DesktopSidebarMode): Float = when (mode) {
    DesktopSidebarMode.CompactBottomBar -> 0f
    DesktopSidebarMode.NarrowIconRail -> 72f
    DesktopSidebarMode.ExpandedOverlay -> 72f
    DesktopSidebarMode.ExpandedPersistent -> 224f
}

@Immutable
data class EffectiveDocumentLayout(
    val mode: DocumentLayoutMode,
    val splitRatio: Float,
)

/**
 * Section 02 split layout calculation inside `DocumentContentBody`.
 * Divider is 12 dp; each pane requires at least 320 dp (`W >= 652` for split).
 * Never mutates the caller's saved preference ratio.
 */
fun resolveDocumentSplitLayout(
    contentWidthDp: Float,
    tier: WindowTier,
    requested: DocumentLayoutMode,
    savedRatio: Float,
    isNewOrEditing: Boolean,
): EffectiveDocumentLayout {
    val safeSaved = savedRatio.coerceIn(0.28f, 0.72f)
    if (requested != DocumentLayoutMode.Split) {
        return EffectiveDocumentLayout(requested, safeSaved)
    }
    val available = contentWidthDp - 12f
    if (contentWidthDp >= 652f && tier != WindowTier.Compact && available >= 640f) {
        val lower = maxOf(0.28f, 320f / available)
        val upper = minOf(0.72f, 1f - 320f / available)
        val effectiveRatio = if (lower >= upper) 0.5f else safeSaved.coerceIn(lower, upper)
        return EffectiveDocumentLayout(DocumentLayoutMode.Split, effectiveRatio)
    }
    val fallbackMode = if (isNewOrEditing) DocumentLayoutMode.EditOnly else DocumentLayoutMode.PreviewOnly
    return EffectiveDocumentLayout(fallbackMode, safeSaved)
}

@Immutable
data class HomeLayoutMetrics(
    val showSidePlanRail: Boolean,
    val sidePlanWidthDp: Float,
    val columnGapDp: Float,
)

/**
 * Section 02 Today home layout: side plan rail (296..336 dp) only when
 * main column stays >= 560 dp and plan rail >= 280 dp.
 */
fun resolveHomeLayout(contentWidthDp: Float): HomeLayoutMetrics {
    val gap = if (contentWidthDp >= 1040f) 40f else 32f
    val rail = if (contentWidthDp >= 1040f) 324f else 296f
    val mainCol = contentWidthDp - rail - gap
    return if (mainCol >= 560f && rail >= 280f) {
        HomeLayoutMetrics(showSidePlanRail = true, sidePlanWidthDp = rail, columnGapDp = gap)
    } else {
        HomeLayoutMetrics(showSidePlanRail = false, sidePlanWidthDp = 0f, columnGapDp = 0f)
    }
}

@Immutable
data class InspectorPaneLayout(
    val canDockPersistently: Boolean,
    val widthDp: Float,
)

fun resolveInspectorPaneLayout(
    workspaceWidthDp: Float,
    requestedSplit: Boolean,
): InspectorPaneLayout {
    val inspectorWidth = 268f
    val minRemaining = if (requestedSplit) 684f else 560f
    return InspectorPaneLayout(
        canDockPersistently = (workspaceWidthDp - inspectorWidth) >= minRemaining,
        widthDp = inspectorWidth,
    )
}

@Immutable
data class WidthTransitionNavDecision(
    val selectedTab: NavTab,
    val showCompactSyncModal: Boolean,
    val restoreSyncOnWiden: Boolean,
)

/**
 * Preserves `NavTab.Hub` across Compact <-> Wide resizes.
 * Converts `NavTab.Sync` to compact modal on narrow screens and restores it on widen
 * unless the user explicitly dismissed the modal.
 */
fun resolveNavigationForWidthChange(
    selectedTab: NavTab,
    lastBaseTab: NavTab,
    wasCompact: Boolean,
    nowCompact: Boolean,
    showCompactSyncModal: Boolean,
    restoreSyncOnWiden: Boolean,
): WidthTransitionNavDecision {
    val safeBase = lastBaseTab.takeIf { it != NavTab.Sync && it != NavTab.Settings } ?: NavTab.Home
    if (nowCompact) {
        if (selectedTab == NavTab.Sync) {
            return WidthTransitionNavDecision(
                selectedTab = safeBase,
                showCompactSyncModal = true,
                restoreSyncOnWiden = true,
            )
        }
        return WidthTransitionNavDecision(
            selectedTab = selectedTab,
            showCompactSyncModal = showCompactSyncModal,
            restoreSyncOnWiden = restoreSyncOnWiden,
        )
    }
    if (wasCompact && restoreSyncOnWiden && showCompactSyncModal) {
        return WidthTransitionNavDecision(
            selectedTab = NavTab.Sync,
            showCompactSyncModal = false,
            restoreSyncOnWiden = false,
        )
    }
    return WidthTransitionNavDecision(
        selectedTab = selectedTab,
        showCompactSyncModal = false,
        restoreSyncOnWiden = false,
    )
}

fun formatPlatformShortcut(keys: String, isMacOs: Boolean): String =
    if (isMacOs) keys.replace("Ctrl + ", "⌘").replace("Ctrl+", "⌘") else keys
