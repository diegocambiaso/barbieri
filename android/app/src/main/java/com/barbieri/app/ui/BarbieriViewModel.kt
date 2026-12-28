package com.barbieri.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.barbieri.app.AppContainer
import com.barbieri.app.data.BarberSpec
import com.barbieri.app.data.CatalogData
import com.barbieri.app.data.FavoriteComboEntity
import com.barbieri.app.data.ImageUtils
import com.barbieri.app.data.StyleItem
import com.barbieri.app.data.TryOnHistoryEntity
import com.barbieri.app.data.TryOnModifiers
import com.barbieri.app.data.canRunTryOn
import com.barbieri.app.data.formatBarberSpecSummary
import com.barbieri.app.ui.screens.ResultUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private data class UndoSnapshot(
    val afterImagePath: String,
    val interactionId: String?
)

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data class Success(val service: String, val model: String) : ConnectionTestState
    data class Error(val message: String) : ConnectionTestState
}

class BarbieriViewModel(
    application: Application,
    private val container: AppContainer
) : AndroidViewModel(application) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val catalog: CatalogData = container.catalogLoader.load()

    private val _selectedHaircut = MutableStateFlow(
        catalog.haircuts.firstOrNull { !it.isKeepCurrent } ?: catalog.haircuts.firstOrNull()
    )
    val selectedHaircut: StateFlow<StyleItem?> = _selectedHaircut.asStateFlow()

    private val _selectedBeard = MutableStateFlow(
        catalog.beards.firstOrNull { it.id == "short_boxed" }
            ?: catalog.beards.firstOrNull { !it.isKeepCurrent }
            ?: catalog.beards.firstOrNull()
    )
    val selectedBeard: StateFlow<StyleItem?> = _selectedBeard.asStateFlow()

    private val _modifiers = MutableStateFlow(TryOnModifiers())
    val modifiers: StateFlow<TryOnModifiers> = _modifiers.asStateFlow()

    private val _lastSelfiePath = MutableStateFlow(container.preferences.lastSelfiePath)
    val lastSelfiePath: StateFlow<String?> = _lastSelfiePath.asStateFlow()

    private val _customApiUrl = MutableStateFlow(container.preferences.customApiBaseUrl)
    val customApiUrl: StateFlow<String> = _customApiUrl.asStateFlow()

    private val _connectionTestState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val connectionTestState: StateFlow<ConnectionTestState> = _connectionTestState.asStateFlow()

    val favorites: StateFlow<List<FavoriteComboEntity>> = container.dao.observeFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val history: StateFlow<List<TryOnHistoryEntity>> = container.dao.observeHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _resultState = MutableStateFlow(ResultUiState())
    val resultState: StateFlow<ResultUiState> = _resultState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    private val undoStack = ArrayDeque<UndoSnapshot>()
    private var activeHistoryId: Long? = null

    fun selectHaircut(style: StyleItem) {
        _selectedHaircut.value = style
    }

    fun selectBeard(style: StyleItem) {
        _selectedBeard.value = style
    }

    fun updateModifiers(updated: TryOnModifiers) {
        _modifiers.value = updated
    }

    fun canCurrentSelectionRun(): Boolean =
        canRunTryOn(_selectedHaircut.value, _selectedBeard.value, _modifiers.value)

    fun isCurrentComboFavorite(list: List<FavoriteComboEntity>): Boolean {
        val h = _selectedHaircut.value ?: return false
        val b = _selectedBeard.value ?: return false
        val m = _modifiers.value
        return list.any {
            it.haircutId == h.id &&
                it.beardId == b.id &&
                it.fadeType == m.fadeType &&
                it.topLength == m.topLength &&
                it.hairColor == m.hairColor &&
                it.freeNote == m.freeNote.trim()
        }
    }

    fun toggleFavorite() {
        val h = _selectedHaircut.value ?: return
        val b = _selectedBeard.value ?: return
        val m = _modifiers.value
        val note = m.freeNote.trim()
        viewModelScope.launch {
            if (isCurrentComboFavorite(favorites.value)) {
                container.dao.deleteMatchingFavorite(h.id, b.id, m.fadeType, m.topLength, m.hairColor, note)
                _snackbarEvents.emit("Combinación quitada de favoritos")
            } else {
                container.dao.insertFavorite(
                    FavoriteComboEntity(
                        haircutId = h.id,
                        beardId = b.id,
                        fadeType = m.fadeType,
                        topLength = m.topLength,
                        hairColor = m.hairColor,
                        freeNote = note
                    )
                )
                _snackbarEvents.emit("Guardada en favoritos")
            }
        }
    }

    fun applyFavorite(combo: FavoriteComboEntity) {
        catalog.haircuts.find { it.id == combo.haircutId }?.let { _selectedHaircut.value = it }
        catalog.beards.find { it.id == combo.beardId }?.let { _selectedBeard.value = it }
        _modifiers.value = TryOnModifiers(
            fadeType = combo.fadeType,
            topLength = combo.topLength,
            hairColor = combo.hairColor,
            freeNote = combo.freeNote
        )
        viewModelScope.launch { _snackbarEvents.emit("Combinación aplicada") }
    }

    fun deleteFavorite(combo: FavoriteComboEntity) {
        viewModelScope.launch {
            container.dao.deleteFavorite(combo)
            _snackbarEvents.emit("Favorito eliminado")
        }
    }

    fun runTryOn(photoPath: String) {
        val haircut = _selectedHaircut.value ?: return
        val beard = _selectedBeard.value ?: return
        val mods = _modifiers.value

        container.preferences.lastSelfiePath = photoPath
        _lastSelfiePath.value = photoPath
        undoStack.clear()
        activeHistoryId = null

        _resultState.value = ResultUiState(
            isLoading = true,
            beforeImagePath = photoPath,
            afterImagePath = null,
            interactionId = null,
            barberSpec = null,
            errorMessage = null,
            canUndo = false
        )

        viewModelScope.launch {
            try {
                val photoBase64 = withContext(Dispatchers.IO) {
                    ImageUtils.fileToBase64Jpeg(File(photoPath))
                }
                val response = container.apiClient.generateTryOn(
                    photoBase64 = photoBase64,
                    haircutId = haircut.id,
                    beardId = beard.id,
                    modifiers = mods
                )
                val savedResult = withContext(Dispatchers.IO) {
                    ImageUtils.saveBase64Image(
                        getApplication(),
                        response.imageBase64,
                        response.mimeType,
                        prefix = "result"
                    )
                }
                val insertedId = container.dao.insertHistory(
                    TryOnHistoryEntity(
                        haircutId = haircut.id,
                        beardId = beard.id,
                        haircutName = haircut.name,
                        beardName = beard.name,
                        fadeType = mods.fadeType,
                        topLength = mods.topLength,
                        hairColor = mods.hairColor,
                        freeNote = mods.freeNote.trim(),
                        beforeImagePath = photoPath,
                        afterImagePath = savedResult.absolutePath,
                        interactionId = response.interactionId,
                        barberSpecJson = json.encodeToString(response.barberSpec)
                    )
                )
                activeHistoryId = insertedId
                _resultState.value = ResultUiState(
                    isLoading = false,
                    beforeImagePath = photoPath,
                    afterImagePath = savedResult.absolutePath,
                    interactionId = response.interactionId,
                    barberSpec = response.barberSpec,
                    errorMessage = null,
                    canUndo = false
                )
            } catch (e: Exception) {
                _resultState.value = ResultUiState(
                    isLoading = false,
                    beforeImagePath = photoPath,
                    afterImagePath = null,
                    errorMessage = e.message ?: "Error al generar la vista previa."
                )
            }
        }
    }

    fun retryLastTryOn() {
        val path = _resultState.value.beforeImagePath.ifBlank { _lastSelfiePath.value.orEmpty() }
        if (path.isNotBlank() && File(path).exists()) {
            runTryOn(path)
        }
    }

    fun refineCurrent(instruction: String) {
        val current = _resultState.value
        val currentAfter = current.afterImagePath ?: return
        if (current.isRefining) return

        _resultState.value = current.copy(isRefining = true, errorMessage = null)

        viewModelScope.launch {
            try {
                val fallbackB64 = withContext(Dispatchers.IO) {
                    runCatching { ImageUtils.fileToBase64Jpeg(File(currentAfter)) }.getOrNull()
                }
                val response = container.apiClient.refineTryOn(
                    previousInteractionId = current.interactionId,
                    instruction = instruction,
                    fallbackImageBase64 = fallbackB64
                )
                val refinedFile = withContext(Dispatchers.IO) {
                    ImageUtils.saveBase64Image(
                        getApplication(),
                        response.imageBase64,
                        response.mimeType,
                        prefix = "refine"
                    )
                }
                undoStack.addLast(
                    UndoSnapshot(
                        afterImagePath = currentAfter,
                        interactionId = current.interactionId
                    )
                )
                activeHistoryId?.let { histId ->
                    container.dao.updateHistoryResult(histId, refinedFile.absolutePath, response.interactionId)
                }
                _resultState.value = current.copy(
                    isRefining = false,
                    afterImagePath = refinedFile.absolutePath,
                    interactionId = response.interactionId,
                    errorMessage = null,
                    canUndo = undoStack.isNotEmpty()
                )
            } catch (e: Exception) {
                _resultState.value = current.copy(
                    isRefining = false,
                    errorMessage = e.message ?: "No se pudo aplicar el retoque."
                )
            }
        }
    }

    fun undoRefine() {
        val prev = undoStack.removeLastOrNull() ?: return
        val current = _resultState.value
        activeHistoryId?.let { histId ->
            viewModelScope.launch {
                container.dao.updateHistoryResult(histId, prev.afterImagePath, prev.interactionId.orEmpty())
            }
        }
        _resultState.value = current.copy(
            afterImagePath = prev.afterImagePath,
            interactionId = prev.interactionId,
            errorMessage = null,
            canUndo = undoStack.isNotEmpty()
        )
    }

    fun openHistoryEntry(entry: TryOnHistoryEntity) {
        undoStack.clear()
        activeHistoryId = entry.id
        val parsedSpec = runCatching {
            json.decodeFromString<BarberSpec>(entry.barberSpecJson)
        }.getOrNull()
        _resultState.value = ResultUiState(
            isLoading = false,
            isRefining = false,
            beforeImagePath = entry.beforeImagePath,
            afterImagePath = entry.afterImagePath,
            interactionId = entry.interactionId.ifBlank { null },
            barberSpec = parsedSpec,
            errorMessage = null,
            canUndo = false
        )
    }

    fun deleteHistoryEntry(entry: TryOnHistoryEntity) {
        viewModelScope.launch {
            container.dao.deleteHistory(entry)
            withContext(Dispatchers.IO) {
                if (entry.afterImagePath != _lastSelfiePath.value) {
                    runCatching { File(entry.afterImagePath).delete() }
                }
            }
            _snackbarEvents.emit("Prueba eliminada")
        }
    }

    fun savePhotoToGallery() {
        val path = _resultState.value.afterImagePath ?: return
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { ImageUtils.saveToDeviceGallery(getApplication(), File(path), "barbieri_look") }.getOrNull()
            }
            _snackbarEvents.emit(
                if (saved != null) "Foto guardada en Pictures/Barbieri" else "No se pudo guardar la foto"
            )
        }
    }

    fun sharePhoto() {
        val path = _resultState.value.afterImagePath ?: return
        val spec = _resultState.value.barberSpec
        val text = spec?.let { "Mi próximo look en Barbieri: ${it.title}" }
        runCatching {
            ImageUtils.shareImageFile(getApplication(), File(path), text)
        }.onFailure {
            viewModelScope.launch { _snackbarEvents.emit("No se pudo abrir el menú de compartir") }
        }
    }

    fun saveBarberCardToGallery() {
        val path = _resultState.value.afterImagePath ?: return
        val spec = _resultState.value.barberSpec ?: return
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    val cardFile = ImageUtils.renderBarberCardPng(getApplication(), path, spec)
                    ImageUtils.saveToDeviceGallery(getApplication(), cardFile, "barbieri_ficha")
                }.getOrNull()
            }
            _snackbarEvents.emit(
                if (uri != null) "Ficha técnica guardada en Pictures/Barbieri" else "No se pudo guardar la ficha"
            )
        }
    }

    fun shareBarberCard() {
        val path = _resultState.value.afterImagePath ?: return
        val spec = _resultState.value.barberSpec ?: return
        viewModelScope.launch {
            val cardFile = withContext(Dispatchers.IO) {
                runCatching { ImageUtils.renderBarberCardPng(getApplication(), path, spec) }.getOrNull()
            }
            if (cardFile != null) {
                runCatching {
                    ImageUtils.shareImageFile(
                        getApplication(),
                        cardFile,
                        formatBarberSpecSummary(spec)
                    )
                }.onFailure {
                    _snackbarEvents.emit("No se pudo compartir la ficha técnica")
                }
            } else {
                _snackbarEvents.emit("No se pudo generar la imagen de la ficha")
            }
        }
    }

    fun testConnection(urlInput: String) {
        _connectionTestState.value = ConnectionTestState.Testing
        viewModelScope.launch {
            try {
                val res = container.apiClient.checkHealth(urlInput)
                _connectionTestState.value = ConnectionTestState.Success(
                    service = res.service,
                    model = res.model
                )
            } catch (e: Exception) {
                _connectionTestState.value = ConnectionTestState.Error(
                    e.message ?: "No se pudo conectar con el servidor."
                )
            }
        }
    }

    fun resetConnectionTest() {
        _connectionTestState.value = ConnectionTestState.Idle
    }

    fun updateCustomApiUrl(url: String) {
        container.preferences.customApiBaseUrl = url
        _customApiUrl.value = container.preferences.customApiBaseUrl
        viewModelScope.launch {
            _snackbarEvents.emit(
                if (url.isBlank()) "Restaurado servidor por defecto" else "URL del servidor actualizada"
            )
        }
    }

    fun clearLastSelfie() {
        container.preferences.clearLastSelfie()
        _lastSelfiePath.value = null
        viewModelScope.launch { _snackbarEvents.emit("Última foto eliminada") }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            container.dao.clearAllHistory()
            _snackbarEvents.emit("Historial local eliminado")
        }
    }

    class Factory(
        private val application: Application,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return BarbieriViewModel(application, container) as T
        }
    }
}
