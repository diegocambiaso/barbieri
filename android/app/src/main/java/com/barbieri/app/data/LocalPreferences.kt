package com.barbieri.app.data

import android.content.Context
import com.barbieri.app.BuildConfig
import java.io.File

class LocalPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("barbieri_prefs", Context.MODE_PRIVATE)

    var lastSelfiePath: String?
        get() {
            val saved = prefs.getString(KEY_LAST_SELFIE, null) ?: return null
            return if (File(saved).exists()) saved else null
        }
        set(value) {
            prefs.edit().putString(KEY_LAST_SELFIE, value).apply()
        }

    var customApiBaseUrl: String
        get() = prefs.getString(KEY_CUSTOM_API_URL, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CUSTOM_API_URL, value.trim().trimEnd('/')).apply()
        }

    fun effectiveApiBaseUrl(): String {
        val custom = customApiBaseUrl.trim().trimEnd('/')
        if (custom.startsWith("https://") || custom.startsWith("http://")) {
            return custom
        }
        return BuildConfig.API_BASE_URL.trimEnd('/')
    }

    fun clearLastSelfie() {
        lastSelfiePath?.let { path ->
            runCatching { File(path).delete() }
        }
        prefs.edit().remove(KEY_LAST_SELFIE).apply()
    }

    companion object {
        private const val KEY_LAST_SELFIE = "last_selfie_path"
        private const val KEY_CUSTOM_API_URL = "custom_api_base_url"
    }
}
