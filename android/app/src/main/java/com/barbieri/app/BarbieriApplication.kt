package com.barbieri.app

import android.app.Application
import com.barbieri.app.data.BarbieriApiClient
import com.barbieri.app.data.BarbieriDatabase
import com.barbieri.app.data.CatalogAssetLoader
import com.barbieri.app.data.LocalPreferences

class AppContainer(application: Application) {
    val catalogLoader = CatalogAssetLoader(application)
    val preferences = LocalPreferences(application)
    val database = BarbieriDatabase.getInstance(application)
    val dao = database.dao()
    val apiClient = BarbieriApiClient(preferences)
}

class BarbieriApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
