package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.preferences.ThemeMode
import com.example.localization.LocalAppStrings
import com.example.localization.stringsFor
import com.example.scanner.barcode.ScanMode
import com.example.ui.SmartScanViewModel
import com.example.ui.components.ScanResultSheet
import com.example.ui.components.iconForContentType
import com.example.ui.navigation.AppRoute
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.NidScannerScreen
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.SmartScanTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: SmartScanViewModel = viewModel()
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            val darkTheme = when (prefs.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            val appStrings = stringsFor(prefs.language)

            CompositionLocalProvider(LocalAppStrings provides appStrings) {
                SmartScanTheme(darkTheme = darkTheme) {
                    SmartScanRootApp(viewModel = viewModel)
                }
            }
        }
    }
}

private data class NavTabItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val route: AppRoute,
    val testTag: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartScanRootApp(viewModel: SmartScanViewModel) {
    val strings = LocalAppStrings.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val scannerState by viewModel.scannerState.collectAsStateWithLifecycle()
    val nidState by viewModel.nidState.collectAsStateWithLifecycle()
    val allHistory by viewModel.allHistory.collectAsStateWithLifecycle()
    val filteredHistory by viewModel.filteredHistory.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()

    val showMessage: (String) -> Unit = { msg ->
        coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
    }

    val navItems = listOf(
        NavTabItem(strings.navHome, Icons.Filled.Home, Icons.Outlined.Home, AppRoute.Home, "nav_home"),
        NavTabItem(strings.navScan, Icons.Filled.QrCodeScanner, Icons.Outlined.QrCodeScanner, AppRoute.Scanner(), "nav_scan"),
        NavTabItem(strings.navNid, Icons.Filled.Badge, Icons.Outlined.Badge, AppRoute.NidScanner, "nav_nid"),
        NavTabItem(strings.navHistory, Icons.Filled.History, Icons.Outlined.History, AppRoute.History, "nav_history"),
        NavTabItem(strings.navSettings, Icons.Filled.Settings, Icons.Outlined.Settings, AppRoute.Settings, "nav_settings")
    )

    val navigateTab: (AppRoute) -> Unit = { destination ->
        if (destination is AppRoute.Scanner) {
            viewModel.setScanMode(ScanMode.ALL)
            navController.navigate(AppRoute.Scanner(ScanMode.ALL.name)) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = false
            }
        } else {
            navController.navigate(destination) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val isHomeActive = currentDestination?.hasRoute<AppRoute.Home>() == true
    val isScannerActive = currentDestination?.hasRoute<AppRoute.Scanner>() == true
    val isNidActive = currentDestination?.hasRoute<AppRoute.NidScanner>() == true
    val isHistoryActive = currentDestination?.hasRoute<AppRoute.History>() == true
    val isSettingsActive = currentDestination?.hasRoute<AppRoute.Settings>() == true

    val isSelected: (AppRoute) -> Boolean = { route ->
        when (route) {
            AppRoute.Home -> isHomeActive
            is AppRoute.Scanner -> isScannerActive
            AppRoute.NidScanner -> isNidActive
            AppRoute.History -> isHistoryActive
            AppRoute.Settings -> isSettingsActive
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        navItems.forEach { item ->
                            val selected = isSelected(item.route)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTab(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label, maxLines = 1) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        navItems.forEach { item ->
                            val selected = isSelected(item.route)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label, maxLines = 1) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = AppRoute.Home
                    ) {
                        composable<AppRoute.Home> {
                            HomeScreen(
                                recentHistory = allHistory,
                                autoZoomEnabled = prefs.autoZoomEnabled,
                                isResultOpen = scannerState.activeResult != null,
                                isScreenActive = isHomeActive,
                                onOpenScanner = { mode ->
                                    viewModel.setScanMode(mode)
                                    navController.navigate(AppRoute.Scanner(mode.name))
                                },
                                onOpenNidScanner = { navigateTab(AppRoute.NidScanner) },
                                onOpenHistory = { navigateTab(AppRoute.History) },
                                onOpenSettings = { navigateTab(AppRoute.Settings) },
                                onGalleryImagePicked = { uri ->
                                    viewModel.scanGalleryImage(uri, ScanMode.ALL)
                                },
                                onLivePreviewDetected = viewModel::onLiveBarcodeDetected,
                                onHistoryItemClick = viewModel::openHistoryItem
                            )
                        }

                        composable<AppRoute.Scanner> { entry ->
                            val route = entry.toRoute<AppRoute.Scanner>()
                            val initialMode = runCatching { ScanMode.valueOf(route.mode) }.getOrDefault(ScanMode.ALL)
                            LaunchedEffect(entry.id, route.mode) {
                                viewModel.setScanMode(initialMode)
                            }
                            ScannerScreen(
                                uiState = scannerState,
                                autoZoomEnabled = prefs.autoZoomEnabled,
                                isScreenActive = isScannerActive,
                                onModeChange = viewModel::setScanMode,
                                onBarcodeDetected = viewModel::onLiveBarcodeDetected,
                                onGalleryImagePicked = { uri -> viewModel.scanGalleryImage(uri) },
                                onShowMessage = showMessage
                            )
                        }

                        composable<AppRoute.NidScanner> {
                            NidScannerScreen(
                                uiState = nidState,
                                isScreenActive = isNidActive,
                                onToggleBarcodeOnlyMode = viewModel::setNidBarcodeOnlyMode,
                                onBarcodeDetected = viewModel::onNidBarcodeDetected,
                                onPickBarcodeImageUri = { uri ->
                                    viewModel.scanNidBarcodeFromUri(uri, strings.noBarcodeInImage)
                                },
                                onClearBarcodeError = viewModel::clearNidBarcodeError,
                                onPickImageUri = viewModel::loadNidFromUri,
                                onCaptureResult = { capture ->
                                    viewModel.setNidSourceBitmap(
                                        bitmap = capture.bitmap,
                                        autoExtract = capture.isAutoCapture,
                                        preDecodedBarcodeText = capture.preDecodedBarcodeText,
                                        preDecodedBarcodeFormat = capture.preDecodedBarcodeFormat
                                    )
                                },
                                onToggleAutoScan = viewModel::toggleNidAutoScan,
                                onUpdateCropQuad = viewModel::updateNidCropQuad,
                                onResetCrop = viewModel::resetNidCropQuad,
                                onRotate90 = viewModel::rotateNidSource90,
                                onToggleEnhance = viewModel::toggleNidEnhance,
                                onRunExtraction = viewModel::runNidExtraction,
                                onUpdateNidField = viewModel::updateNidField,
                                onSaveEncrypted = viewModel::saveNidEncrypted,
                                onClearSession = viewModel::clearNidSession,
                                onDownloadBengaliPack = viewModel::downloadBengaliOcrPack,
                                onShowMessage = showMessage
                            )
                        }

                        composable<AppRoute.History> {
                            HistoryScreen(
                                items = filteredHistory,
                                searchQuery = searchQuery,
                                selectedFilter = historyFilter,
                                onSearchChange = viewModel::setSearchQuery,
                                onFilterChange = viewModel::setHistoryFilter,
                                onToggleFavorite = viewModel::toggleFavorite,
                                onDeleteItem = viewModel::deleteHistoryItem,
                                onClearAll = viewModel::clearAllHistory,
                                onItemClick = viewModel::openHistoryItem,
                                buildExportJson = viewModel::buildExportJson,
                                buildExportCsv = viewModel::buildExportCsv,
                                onShowMessage = showMessage
                            )
                        }

                        composable<AppRoute.Settings> {
                            SettingsScreen(
                                prefs = prefs,
                                nidState = nidState,
                                onThemeChange = viewModel::setThemeMode,
                                onLanguageChange = viewModel::setLanguage,
                                onVibrateChange = viewModel::setVibrate,
                                onBeepChange = viewModel::setBeep,
                                onAutoZoomChange = viewModel::setAutoZoom,
                                onAutoSaveChange = viewModel::setAutoSaveHistory,
                                onEncryptAllChange = viewModel::setEncryptAllHistory,
                                onDownloadBengaliPack = viewModel::downloadBengaliOcrPack,
                                onDeleteAllPersonalData = viewModel::deleteAllPersonalData,
                                onShowMessage = showMessage
                            )
                        }
                    }

                    if (scannerState.isScanningGallery) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = strings.scanningImageProgress,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Multiple Codes Detected in Single Photo Sheet (Global for Home & Scanner)
    if (scannerState.multiDetectedCodes.isNotEmpty()) {
        ModalBottomSheet(onDismissRequest = viewModel::dismissMultiCodes) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.multipleCodesTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = strings.multipleCodesSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(scannerState.multiDetectedCodes) { info ->
                        Card(
                            onClick = { viewModel.selectDetectedCodeFromMulti(info) },
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = iconForContentType(info.result.contentType),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = info.result.displayTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = info.result.rawValue,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                AssistChip(
                                    onClick = { viewModel.selectDetectedCodeFromMulti(info) },
                                    label = { Text(info.result.format.displayName) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    scannerState.galleryMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = viewModel::clearGalleryMessage,
            title = { Text(strings.galleryScanner) },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = viewModel::clearGalleryMessage) {
                    Text("OK")
                }
            }
        )
    }

    scannerState.activeResult?.let { activeResult ->
        ScanResultSheet(
            result = activeResult,
            language = prefs.language,
            isSaved = scannerState.isActiveResultSaved,
            onSaveClick = viewModel::saveActiveResultManually,
            onDismiss = viewModel::dismissScanResult,
            onCopyFeedback = showMessage
        )
    }
}
