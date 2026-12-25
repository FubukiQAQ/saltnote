package com.saltnote.ui.theme

import androidx.compose.runtime.Immutable

const val APPEARANCE_KEY_MODE = "appearance.mode"
const val APPEARANCE_KEY_READING = "appearance.reading"

enum class AppearanceMode(val key: String) {
    System("system"),
    Light("light"),
    Dark("dark"),
}

enum class ReadingFace(val key: String) {
    Sans("sans"),
    Serif("serif"),
}

@Immutable
data class AppearancePrefs(
    val mode: AppearanceMode = AppearanceMode.System,
    val reading: ReadingFace = ReadingFace.Sans,
)

fun AppearanceMode.resolve(systemDark: Boolean): Boolean = when (this) {
    AppearanceMode.System -> systemDark
    AppearanceMode.Light -> false
    AppearanceMode.Dark -> true
}

/**
 * Quick-toggle target when tapping the Sun/Moon toggle or command palette action.
 * From `System`, switches explicitly to the opposite of the currently resolved mode.
 */
fun AppearanceMode.toggleFrom(currentResolvedDark: Boolean): AppearanceMode =
    if (currentResolvedDark) AppearanceMode.Light else AppearanceMode.Dark

fun parseAppearanceMode(raw: String?): AppearanceMode = when (raw?.trim()?.lowercase()) {
    AppearanceMode.System.key -> AppearanceMode.System
    AppearanceMode.Light.key -> AppearanceMode.Light
    AppearanceMode.Dark.key -> AppearanceMode.Dark
    else -> AppearanceMode.System
}

fun parseReadingFace(raw: String?): ReadingFace = when (raw?.trim()?.lowercase()) {
    ReadingFace.Sans.key -> ReadingFace.Sans
    ReadingFace.Serif.key -> ReadingFace.Serif
    else -> ReadingFace.Sans
}

interface AppearanceStore {
    fun load(): AppearancePrefs
    fun save(prefs: AppearancePrefs): Result<Unit>
}

class InMemoryAppearanceStore(
    initial: AppearancePrefs = AppearancePrefs(),
    var failSaves: Boolean = false,
) : AppearanceStore {
    private var stored: AppearancePrefs = initial
    var saveCount: Int = 0
        private set

    override fun load(): AppearancePrefs = stored

    override fun save(prefs: AppearancePrefs): Result<Unit> {
        saveCount++
        if (failSaves) {
            return Result.failure(IllegalStateException("Simulated appearance save failure"))
        }
        stored = prefs
        return Result.success(Unit)
    }
}
