package com.fritz.gilomonitor.security

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class TokenStore(context: Context) {
    private val preferences = EncryptedSharedPreferences.create(
        context,
        "gitmon_encrypted_auth",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
    fun getToken(): String? = preferences.getString("github_token", null)
    fun saveToken(token: String) {
        require(token.isNotBlank()) { "Token cannot be empty" }
        preferences.edit().putString("github_token", token.trim()).apply()
    }
    fun clearToken() { preferences.edit().remove("github_token").apply() }
    fun isConnected(): Boolean = !getToken().isNullOrBlank()
}
