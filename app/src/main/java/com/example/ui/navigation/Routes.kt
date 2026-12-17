package com.example.ui.navigation

import com.example.scanner.barcode.ScanMode
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
    @Serializable
    data object Home : AppRoute

    @Serializable
    data class Scanner(val mode: String = ScanMode.ALL.name) : AppRoute

    @Serializable
    data object NidScanner : AppRoute

    @Serializable
    data object History : AppRoute

    @Serializable
    data object Settings : AppRoute
}
