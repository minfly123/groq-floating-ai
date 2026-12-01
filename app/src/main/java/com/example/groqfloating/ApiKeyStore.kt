package com.example.groqfloating

import android.content.Context

class ApiKeyStore(context: Context) {

    private val prefs = context.getSharedPreferences("groq_prefs", Context.MODE_PRIVATE)

    fun saveApiKey(apiKey: String) {
        prefs.edit().putString("GROQ_API_KEY", apiKey.trim()).apply()
    }

    fun getApiKey(): String? {
        return prefs.getString("GROQ_API_KEY", null)
    }
}
