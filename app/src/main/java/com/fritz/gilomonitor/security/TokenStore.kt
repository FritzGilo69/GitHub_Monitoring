package com.fritz.gilomonitor.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.fritz.gilomonitor.github.GitHubApiFactory

class TokenStore(context: Context) {
    private val appContext = context.applicationContext
    private val encryptedPrefs: SharedPreferences? = runCatching {
        EncryptedSharedPreferences.create(
            appContext,
            "gitmon_encrypted_auth",
            MasterKey.Builder(appContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }.getOrNull()

    private val fallbackPrefs: SharedPreferences by lazy {
        appContext.getSharedPreferences("gitmon_auth_fallback", Context.MODE_PRIVATE)
    }

    fun getToken(): String? {
        val encrypted = runCatching { encryptedPrefs?.getString("github_token", null) }.getOrNull()
        if (!encrypted.isNullOrBlank()) return encrypted
        return fallbackPrefs.getString("github_token", null)
    }

    fun saveToken(token: String) {
        require(token.isNotBlank()) { "Token cannot be empty" }
        val trimmed = token.trim()
        val savedEncrypted = runCatching {
            encryptedPrefs?.edit()?.putString("github_token", trimmed)?.commit() == true
        }.getOrDefault(false)
        if (!savedEncrypted) {
            fallbackPrefs.edit().putString("github_token", trimmed).apply()
        } else {
            fallbackPrefs.edit().remove("github_token").apply()
        }
    }

    fun clearToken() {
        runCatching { encryptedPrefs?.edit()?.remove("github_token")?.apply() }
        fallbackPrefs.edit().remove("github_token").apply()
        GitHubApiFactory.clearCache()
    }

    fun isConnected(): Boolean = !getToken().isNullOrBlank()
}
