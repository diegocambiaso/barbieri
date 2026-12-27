package com.barbieri.app.data

import android.content.Context
import kotlinx.serialization.json.Json

class CatalogAssetLoader(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cached: CatalogData? = null

    fun load(): CatalogData {
        cached?.let { return it }
        val text = context.assets.open("catalog/catalog.json").bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
        return json.decodeFromString<CatalogData>(text).also { cached = it }
    }
}
