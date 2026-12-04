package com.fritz.gilomonitor.data

import android.content.Context

object RepositoryStore {
    private const val PREFS = "gitmon_repositories"
    fun all(context: Context): List<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getStringSet("names", emptySet()).orEmpty().toList().sorted()

    fun add(context: Context, raw: String): Boolean {
        val value = raw.trim().removeSuffix(".git").trimEnd('/')
            .removePrefix("https://github.com/").removePrefix("http://github.com/")
        if (!value.matches(Regex("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}")) ||
            value.split('/').any { it == "." || it == ".." }) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty().toMutableSet()
        if (names.any { it.equals(value, true) }) return false
        names.add(value)
        prefs.edit().putStringSet("names", names).apply()
        return true
    }

    fun remove(context: Context, fullName: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty().toMutableSet()
        names.removeAll { it.equals(fullName, true) }
        val editor = prefs.edit().putStringSet("names", names)
        // Clear every repository-scoped cached value, not just the dashboard status.
        // Exact suffix matching prevents deleting data for similarly named repositories.
        prefs.all.keys.filter { it.endsWith(":$fullName") }
            .forEach(editor::remove)
        editor.apply()
    }

    fun state(context: Context, fullName: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("state:$fullName", "NO_RECENT_BUILDS") ?: "NO_RECENT_BUILDS"
}
