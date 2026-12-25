package com.saltnote.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.state.DesktopSidebarMode
import com.saltnote.ui.state.DocumentLayoutMode
import com.saltnote.ui.state.NavTab
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.state.WindowTier
import com.saltnote.ui.state.formatPlatformShortcut
import com.saltnote.ui.state.persistentSidebarWidthDp
import com.saltnote.ui.state.resolveDesktopSidebarMode
import com.saltnote.ui.state.resolveDocumentSplitLayout
import com.saltnote.ui.state.resolveHomeLayout
import com.saltnote.ui.state.resolveNavigationForWidthChange
import com.saltnote.ui.state.resolveWindowTier
import com.saltnote.ui.theme.InMemoryAppearanceStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WindowPolicyTest {

    @Test
    fun windowTierAndSidebarBreakpointsMatchSection02() {
        assertEquals(WindowTier.Compact, resolveWindowTier(599f))
        assertEquals(WindowTier.Medium, resolveWindowTier(600f))
        assertEquals(WindowTier.Medium, resolveWindowTier(959f))
        assertEquals(WindowTier.Expanded, resolveWindowTier(960f))

        assertEquals(DesktopSidebarMode.CompactBottomBar, resolveDesktopSidebarMode(599f, null))
        assertEquals(DesktopSidebarMode.NarrowIconRail, resolveDesktopSidebarMode(600f, null))
        assertEquals(DesktopSidebarMode.NarrowIconRail, resolveDesktopSidebarMode(960f, null))
        assertEquals(DesktopSidebarMode.ExpandedOverlay, resolveDesktopSidebarMode(960f, true))
        assertEquals(DesktopSidebarMode.ExpandedPersistent, resolveDesktopSidebarMode(1200f, null))
        assertEquals(DesktopSidebarMode.NarrowIconRail, resolveDesktopSidebarMode(1200f, false))

        assertEquals(0f, persistentSidebarWidthDp(DesktopSidebarMode.CompactBottomBar))
        assertEquals(72f, persistentSidebarWidthDp(DesktopSidebarMode.NarrowIconRail))
        assertEquals(72f, persistentSidebarWidthDp(DesktopSidebarMode.ExpandedOverlay))
        assertEquals(224f, persistentSidebarWidthDp(DesktopSidebarMode.ExpandedPersistent))
    }

    @Test
    fun documentSplitBoundaries651_652_653PreserveMinimum320dpPanesAndSavedRatio() {
        val ratios = listOf(0.28f, 0.5f, 0.72f)
        for (saved in ratios) {
            // 651 dp -> single pane (editing keeps EditOnly, reading keeps PreviewOnly)
            val edit651 = resolveDocumentSplitLayout(651f, WindowTier.Expanded, DocumentLayoutMode.Split, saved, isNewOrEditing = true)
            assertEquals(DocumentLayoutMode.EditOnly, edit651.mode)
            assertEquals(saved, edit651.splitRatio)

            val preview651 = resolveDocumentSplitLayout(651f, WindowTier.Expanded, DocumentLayoutMode.Split, saved, isNewOrEditing = false)
            assertEquals(DocumentLayoutMode.PreviewOnly, preview651.mode)
            assertEquals(saved, preview651.splitRatio)

            // 652 dp -> split clamped to exact 0.5 -> both panes 320 dp
            val split652 = resolveDocumentSplitLayout(652f, WindowTier.Expanded, DocumentLayoutMode.Split, saved, isNewOrEditing = false)
            assertEquals(DocumentLayoutMode.Split, split652.mode)
            assertEquals(0.5f, split652.splitRatio, 1e-4f)
            val avail652 = 652f - 12f
            assertEquals(320f, avail652 * split652.splitRatio, 0.01f)
            assertEquals(320f, avail652 * (1f - split652.splitRatio), 0.01f)

            // 653 dp -> neither pane drops below 320 dp
            val split653 = resolveDocumentSplitLayout(653f, WindowTier.Expanded, DocumentLayoutMode.Split, saved, isNewOrEditing = false)
            assertEquals(DocumentLayoutMode.Split, split653.mode)
            val avail653 = 653f - 12f
            assertTrue(avail653 * split653.splitRatio >= 319.99f, "left pane < 320 at 653 for saved=$saved")
            assertTrue(avail653 * (1f - split653.splitRatio) >= 319.99f, "right pane < 320 at 653 for saved=$saved")

            // Widening back to 1200 dp restores saved preference untouched
            val wide = resolveDocumentSplitLayout(1200f, WindowTier.Expanded, DocumentLayoutMode.Split, saved, isNewOrEditing = false)
            assertEquals(DocumentLayoutMode.Split, wide.mode)
            assertEquals(saved, wide.splitRatio, 1e-4f)
        }
    }

    @Test
    fun homeLayoutSwitchesToTwoColumnOnlyWhenMainAndPlanMeetMinimums() {
        assertFalse(resolveHomeLayout(780f).showSidePlanRail)
        assertFalse(resolveHomeLayout(887f).showSidePlanRail)
        val ok = resolveHomeLayout(888f)
        assertTrue(ok.showSidePlanRail)
        assertTrue(888f - ok.sidePlanWidthDp - ok.columnGapDp >= 560f)
        assertTrue(ok.sidePlanWidthDp >= 280f)
    }

    @Test
    fun hubPreservedAndSyncRestoresOrRespectsDismissAcrossCompactTransitions() {
        // Hub stays Hub across 600 -> 599 -> 600
        val hubNarrow = resolveNavigationForWidthChange(
            selectedTab = NavTab.Hub,
            lastBaseTab = NavTab.Hub,
            wasCompact = false,
            nowCompact = true,
            showCompactSyncModal = false,
            restoreSyncOnWiden = false,
        )
        assertEquals(NavTab.Hub, hubNarrow.selectedTab)
        assertFalse(hubNarrow.showCompactSyncModal)

        // Sync becomes compact modal and restores on widen if not dismissed
        val syncNarrow = resolveNavigationForWidthChange(
            selectedTab = NavTab.Sync,
            lastBaseTab = NavTab.Notes,
            wasCompact = false,
            nowCompact = true,
            showCompactSyncModal = false,
            restoreSyncOnWiden = false,
        )
        assertEquals(NavTab.Notes, syncNarrow.selectedTab)
        assertTrue(syncNarrow.showCompactSyncModal)
        assertTrue(syncNarrow.restoreSyncOnWiden)

        val syncWideRestored = resolveNavigationForWidthChange(
            selectedTab = syncNarrow.selectedTab,
            lastBaseTab = NavTab.Notes,
            wasCompact = true,
            nowCompact = false,
            showCompactSyncModal = true,
            restoreSyncOnWiden = true,
        )
        assertEquals(NavTab.Sync, syncWideRestored.selectedTab)
        assertFalse(syncWideRestored.showCompactSyncModal)

        // User dismissed modal -> widening does NOT jump back to Sync
        val syncWideDismissed = resolveNavigationForWidthChange(
            selectedTab = syncNarrow.selectedTab,
            lastBaseTab = NavTab.Notes,
            wasCompact = true,
            nowCompact = false,
            showCompactSyncModal = false,
            restoreSyncOnWiden = false,
        )
        assertEquals(NavTab.Notes, syncWideDismissed.selectedTab)
        assertFalse(syncWideDismissed.showCompactSyncModal)
    }

    @Test
    fun platformShortcutFormattingAdaptsForMacAndWindows() {
        assertEquals("⌘K", formatPlatformShortcut("Ctrl+K", isMacOs = true))
        assertEquals("Ctrl+K", formatPlatformShortcut("Ctrl+K", isMacOs = false))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun navigationShellKeepsFourTabsAndPreservesHubAcross599And600Resize() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val state = SaltAppState(client, "Desktop-WindowPolicy", appearanceStore = InMemoryAppearanceStore())
            state.uiLanguage = AppLanguage.ZhCn.code
            val strings = stringsFor(AppLanguage.ZhCn)
            try {
                val widthState = mutableStateOf(640.dp)
                runDesktopComposeUiTest(width = 700, height = 800) {
                    setContent {
                        Box(Modifier.width(widthState.value)) {
                            SaltNoteApp(state)
                        }
                    }
                    waitUntil(timeoutMillis = 8_000) { state.routerConfig != null }
                    runOnIdle { state.showOnboarding = false }
                    val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
                    // Four visible tabs exist in wide rail
                    onNode(isTab and hasText(strings.v4Strings.navToday)).assertIsDisplayed()
                    onNode(isTab and hasText(strings.navNotes)).assertIsDisplayed()
                    onNode(isTab and hasText(strings.navInbox)).assertIsDisplayed()
                    onNode(isTab and hasText(strings.navReview)).assertIsDisplayed()

                    // Switch to Hub, shrink to 599dp Compact -> Hub must NOT redirect to Home
                    onNode(isTab and hasText(strings.navInbox) and hasClickAction()).performClick()
                    runOnIdle { assertEquals(NavTab.Hub, state.selectedTab) }

                    widthState.value = 599.dp
                    waitForIdle()
                    assertEquals(NavTab.Hub, state.selectedTab)
                    onNode(isTab and hasText(strings.v4Strings.navToday)).assertIsDisplayed()
                    onNode(isTab and hasText(strings.navNotes)).assertIsDisplayed()
                    onNode(isTab and hasText(strings.navInbox)).assertIsDisplayed()
                    onNode(isTab and hasText(strings.navReview)).assertIsDisplayed()

                    // Widen back to 600dp -> Hub still selected
                    widthState.value = 600.dp
                    waitForIdle()
                    assertEquals(NavTab.Hub, state.selectedTab)
                }
            } finally {
                state.dispose()
            }
        }
    }
}
