package com.saltnote.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.saltnote.bridge.openSaltNoteClient
import com.saltnote.ui.i18n.AppLanguage
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.FileAppearanceStore
import com.saltnote.ui.screens.SettingsScreen
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.AppearanceMode
import com.saltnote.ui.theme.AppearancePrefs
import com.saltnote.ui.theme.InMemoryAppearanceStore
import com.saltnote.ui.theme.ReadingFace
import com.saltnote.ui.theme.SaltNoteTheme
import com.saltnote.ui.theme.parseAppearanceMode
import com.saltnote.ui.theme.parseReadingFace
import com.saltnote.ui.theme.resolve
import com.saltnote.ui.theme.toggleFrom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class AppearanceResolverTest {

    @Test
    fun appearanceModeResolveAndQuickToggleWorkAcrossSystemStates() {
        assertFalse(AppearanceMode.System.resolve(systemDark = false))
        assertTrue(AppearanceMode.System.resolve(systemDark = true))
        assertFalse(AppearanceMode.Light.resolve(systemDark = true))
        assertTrue(AppearanceMode.Dark.resolve(systemDark = false))

        assertEquals(AppearanceMode.Dark, AppearanceMode.System.toggleFrom(currentResolvedDark = false))
        assertEquals(AppearanceMode.Light, AppearanceMode.System.toggleFrom(currentResolvedDark = true))
        assertEquals(AppearanceMode.Dark, AppearanceMode.Light.toggleFrom(currentResolvedDark = false))
        assertEquals(AppearanceMode.Light, AppearanceMode.Dark.toggleFrom(currentResolvedDark = true))
    }

    @Test
    fun corruptedStoredValuesFallbackToSafeDefaults() {
        assertEquals(AppearanceMode.System, parseAppearanceMode(null))
        assertEquals(AppearanceMode.System, parseAppearanceMode(""))
        assertEquals(AppearanceMode.System, parseAppearanceMode("invalid-mode"))
        assertEquals(AppearanceMode.Dark, parseAppearanceMode(" DARK "))
        assertEquals(AppearanceMode.Light, parseAppearanceMode("light"))

        assertEquals(ReadingFace.Sans, parseReadingFace(null))
        assertEquals(ReadingFace.Sans, parseReadingFace("comic-sans"))
        assertEquals(ReadingFace.Serif, parseReadingFace("Serif"))
    }

    @Test
    fun fileAppearanceStoreRoundTripsAndRecoversFromCorruptedFile() {
        val tempDir = Files.createTempDirectory("saltnote-appearance-test").toFile()
        try {
            val file = File(tempDir, "appearance.properties")
            val store = FileAppearanceStore { file }

            // Missing file -> defaults
            assertEquals(AppearancePrefs(AppearanceMode.System, ReadingFace.Sans), store.load())

            // Persist & reload
            val desired = AppearancePrefs(AppearanceMode.Dark, ReadingFace.Serif)
            assertTrue(store.save(desired).isSuccess)
            assertEquals(desired, FileAppearanceStore { file }.load())

            // Rapid sequential writes -> last write wins
            assertTrue(store.save(AppearancePrefs(AppearanceMode.Light, ReadingFace.Sans)).isSuccess)
            assertTrue(store.save(AppearancePrefs(AppearanceMode.System, ReadingFace.Serif)).isSuccess)
            assertEquals(AppearancePrefs(AppearanceMode.System, ReadingFace.Serif), FileAppearanceStore { file }.load())

            // Corrupted content -> safe fallback
            file.writeText("appearance.mode=neon\nappearance.reading=papyrus\n")
            assertEquals(AppearancePrefs(AppearanceMode.System, ReadingFace.Sans), FileAppearanceStore { file }.load())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun appearanceSaveFailureRetainsSessionStateAndAllowsRetry() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val store = InMemoryAppearanceStore(
                initial = AppearancePrefs(AppearanceMode.System, ReadingFace.Sans),
                failSaves = true,
            )
            val state = SaltAppState(client, "Desktop-Appearance", appearanceStore = store)
            try {
                state.updateSystemDarkTheme(false)
                assertFalse(state.resolveDarkTheme())

                // Switching while store fails keeps session value and reports inline error
                state.toggleAppearance()
                assertEquals(AppearanceMode.Dark, state.appearancePrefs.mode)
                assertTrue(state.resolveDarkTheme())
                assertNotNull(state.appearanceSaveError)
                assertEquals(state.strings.v4Strings.appearanceSessionOnlyError, state.snackbarMessage)

                // System theme change does not override manual mode
                state.updateSystemDarkTheme(false)
                assertTrue(state.resolveDarkTheme())

                // Retry after store recovers persists and clears error
                store.failSaves = false
                state.retryAppearanceSave()
                assertNull(state.appearanceSaveError)
                assertEquals(AppearanceMode.Dark, store.load().mode)

                // Reset back to System follows live system signal again
                state.resetAppearanceToSystem()
                assertEquals(AppearanceMode.System, state.appearancePrefs.mode)
                state.updateSystemDarkTheme(true)
                assertTrue(state.resolveDarkTheme())
                state.updateSystemDarkTheme(false)
                assertFalse(state.resolveDarkTheme())
            } finally {
                state.dispose()
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun settingsGeneralAllowsThreeWayAppearanceAndReadingFaceSelection() = withWorkflowVault { vault ->
        vault.open().use { client ->
            val store = InMemoryAppearanceStore()
            val state = SaltAppState(client, "Desktop-AppearanceUI", appearanceStore = store)
            val strings = stringsFor(AppLanguage.ZhCn)
            try {
                runDesktopComposeUiTest(width = 1000, height = 760) {
                    setContent {
                        CompositionLocalProvider(LocalSaltStrings provides strings) {
                            SaltNoteTheme(
                                darkTheme = state.resolveDarkTheme(),
                                readingFace = state.appearancePrefs.reading,
                            ) {
                                SettingsScreen(state = state, isCompact = false)
                            }
                        }
                    }
                    val v4 = strings.v4Strings
                    onNodeWithText(v4.appearanceFollowSystem).assertIsDisplayed()
                    onNodeWithText(v4.appearanceLight).assertIsDisplayed()
                    onNodeWithText(v4.appearanceDark).assertIsDisplayed()
                    onNodeWithText(strings.darkThemeTitle).assertIsDisplayed()

                    onNode(hasText(v4.appearanceDark) and hasClickAction()).performScrollTo().performClick()
                    runOnIdle {
                        assertEquals(AppearanceMode.Dark, state.appearancePrefs.mode)
                        assertEquals(AppearanceMode.Dark, store.load().mode)
                    }

                    onNode(hasText(v4.readingFaceSerif) and hasClickAction()).performScrollTo().performClick()
                    runOnIdle {
                        assertEquals(ReadingFace.Serif, state.appearancePrefs.reading)
                        assertEquals(ReadingFace.Serif, store.load().reading)
                    }
                }
            } finally {
                state.dispose()
            }
        }
    }
}
