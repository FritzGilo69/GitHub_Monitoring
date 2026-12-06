package com.fritz.gilomonitor

import android.content.Context
import androidx.compose.runtime.compositionLocalOf

enum class GitMonThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark");

    companion object {
        fun fromStored(value: String?): GitMonThemeMode =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

object GitMonUiPreferences {
    private const val FILE = "gitmon_ui"
    private const val THEME = "theme"
    private const val COMPACT = "compact_layout"

    fun loadTheme(context: Context): GitMonThemeMode = GitMonThemeMode.fromStored(
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(THEME, null)
    )

    fun loadCompact(context: Context): Boolean = context
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)
        .getBoolean(COMPACT, true)

    fun saveTheme(context: Context, mode: GitMonThemeMode) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(THEME, mode.name).apply()
    }

    fun saveCompact(context: Context, compact: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(COMPACT, compact).apply()
    }
}

val LocalGitMonCompact = compositionLocalOf { true }
