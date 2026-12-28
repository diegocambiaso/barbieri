package com.barbieri.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.barbieri.app.data.canRunTryOn
import com.barbieri.app.ui.BarbieriViewModel
import com.barbieri.app.ui.components.BarberCardSheet
import com.barbieri.app.ui.components.ModifiersSheet
import com.barbieri.app.ui.screens.CameraCaptureScreen
import com.barbieri.app.ui.screens.CatalogScreen
import com.barbieri.app.ui.screens.SavedScreen
import com.barbieri.app.ui.screens.SettingsSheet
import com.barbieri.app.ui.screens.TryOnResultScreen
import com.barbieri.app.ui.theme.BarbieriTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val app = application as BarbieriApplication
        setContent {
            BarbieriTheme {
                val vm: BarbieriViewModel = viewModel(
                    factory = BarbieriViewModel.Factory(app, app.container)
                )
                BarbieriApp(viewModel = vm)
            }
        }
    }
}

private object Routes {
    const val EXPLORE = "explore"
    const val SAVED = "saved"
    const val CAMERA = "camera"
    const val RESULT = "result"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BarbieriApp(viewModel: BarbieriViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Routes.EXPLORE

    val selectedHaircut by viewModel.selectedHaircut.collectAsStateWithLifecycle()
    val selectedBeard by viewModel.selectedBeard.collectAsStateWithLifecycle()
    val modifiers by viewModel.modifiers.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val lastSelfiePath by viewModel.lastSelfiePath.collectAsStateWithLifecycle()
    val customApiUrl by viewModel.customApiUrl.collectAsStateWithLifecycle()
    val connectionTestState by viewModel.connectionTestState.collectAsStateWithLifecycle()
    val resultState by viewModel.resultState.collectAsStateWithLifecycle()

    var showModifiersSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showBarberCardSheet by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val isTopLevel = currentRoute == Routes.EXPLORE || currentRoute == Routes.SAVED

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (isTopLevel) {
                TopAppBar(
                    title = {
                        Text(
                            text = "Barbieri",
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    },
                    actions = {
                        IconButton(onClick = { showSettingsSheet = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Ajustes y privacidad",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        bottomBar = {
            if (isTopLevel) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    NavigationBarItem(
                        selected = currentRoute == Routes.EXPLORE,
                        onClick = {
                            navController.navigate(Routes.EXPLORE) {
                                popUpTo(Routes.EXPLORE) { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                        icon = { Icon(Icons.Outlined.ContentCut, contentDescription = null) },
                        label = { Text("Explorar") },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SAVED,
                        onClick = {
                            navController.navigate(Routes.SAVED) {
                                popUpTo(Routes.EXPLORE)
                                launchSingleTop = true
                            }
                        },
                        icon = { Icon(Icons.Outlined.BookmarkBorder, contentDescription = null) },
                        label = { Text("Guardados") },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.EXPLORE,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            composable(Routes.EXPLORE) {
                val allowed = canRunTryOn(selectedHaircut, selectedBeard, modifiers)
                CatalogScreen(
                    catalog = viewModel.catalog,
                    selectedHaircut = selectedHaircut,
                    selectedBeard = selectedBeard,
                    modifiers = modifiers,
                    canTryOn = allowed,
                    isFavorite = viewModel.isCurrentComboFavorite(favorites),
                    onSelectHaircut = viewModel::selectHaircut,
                    onSelectBeard = viewModel::selectBeard,
                    onOpenModifiers = { showModifiersSheet = true },
                    onToggleFavorite = viewModel::toggleFavorite,
                    onTryOnClick = { navController.navigate(Routes.CAMERA) }
                )
            }

            composable(Routes.SAVED) {
                SavedScreen(
                    catalog = viewModel.catalog,
                    history = history,
                    favorites = favorites,
                    onOpenHistory = { entry ->
                        viewModel.openHistoryEntry(entry)
                        navController.navigate(Routes.RESULT)
                    },
                    onDeleteHistory = viewModel::deleteHistoryEntry,
                    onApplyFavorite = { fav ->
                        viewModel.applyFavorite(fav)
                        navController.navigate(Routes.EXPLORE) {
                            popUpTo(Routes.EXPLORE) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onDeleteFavorite = viewModel::deleteFavorite,
                    onGoExplore = {
                        navController.navigate(Routes.EXPLORE) {
                            popUpTo(Routes.EXPLORE) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                )
            }

            composable(Routes.CAMERA) {
                CameraCaptureScreen(
                    selectedHaircut = selectedHaircut,
                    selectedBeard = selectedBeard,
                    lastSelfiePath = lastSelfiePath,
                    onPhotoConfirmed = { photoPath ->
                        viewModel.runTryOn(photoPath)
                        navController.navigate(Routes.RESULT)
                    },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(Routes.RESULT) {
                TryOnResultScreen(
                    state = resultState,
                    quickRefinements = viewModel.catalog.quickRefinements,
                    onRetry = viewModel::retryLastTryOn,
                    onChangePhoto = {
                        navController.popBackStack(Routes.CAMERA, inclusive = false)
                    },
                    onRefine = viewModel::refineCurrent,
                    onUndoRefine = viewModel::undoRefine,
                    onOpenBarberCard = { showBarberCardSheet = true },
                    onSavePhoto = viewModel::savePhotoToGallery,
                    onSharePhoto = viewModel::sharePhoto,
                    onTryAnotherStyle = {
                        navController.navigate(Routes.EXPLORE) {
                            popUpTo(Routes.EXPLORE) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onOpenSettings = { showSettingsSheet = true },
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }

    if (showModifiersSheet) {
        ModifiersSheet(
            catalog = viewModel.catalog,
            modifiers = modifiers,
            onUpdateModifiers = viewModel::updateModifiers,
            onDismiss = { showModifiersSheet = false }
        )
    }

    if (showSettingsSheet) {
        SettingsSheet(
            currentCustomUrl = customApiUrl,
            defaultApiUrl = BuildConfig.API_BASE_URL,
            connectionTestState = connectionTestState,
            onTestConnection = viewModel::testConnection,
            onResetConnectionTest = viewModel::resetConnectionTest,
            onSaveCustomUrl = viewModel::updateCustomApiUrl,
            onClearLastSelfie = viewModel::clearLastSelfie,
            onClearHistory = viewModel::clearAllHistory,
            onDismiss = { showSettingsSheet = false }
        )
    }

    if (showBarberCardSheet) {
        resultState.barberSpec?.let { spec ->
            BarberCardSheet(
                spec = spec,
                onShareCard = {
                    showBarberCardSheet = false
                    viewModel.shareBarberCard()
                },
                onSaveCard = {
                    showBarberCardSheet = false
                    viewModel.saveBarberCardToGallery()
                },
                onDismiss = { showBarberCardSheet = false }
            )
        }
    }
}
