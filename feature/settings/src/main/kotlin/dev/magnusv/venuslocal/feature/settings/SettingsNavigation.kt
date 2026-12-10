package dev.magnusv.venuslocal.feature.settings

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data class SettingsRoute(val deviceId: String)

@Serializable
data class DeviceDetailsRoute(val deviceId: String)

@Serializable
data class FirmwareRoute(val deviceId: String)

@Serializable
data class WifiRoute(val deviceId: String)

@Serializable
data class GridLimitRoute(val deviceId: String)

@Serializable
data object AboutRoute

fun NavGraphBuilder.settingsScreens(
    directory: DeviceDirectory,
    hub: HubConnection,
    onBack: () -> Unit,
    onOpenMode: (deviceId: String) -> Unit,
    onOpenDetails: (deviceId: String) -> Unit,
    onOpenFirmware: (deviceId: String) -> Unit,
    onOpenWifi: (deviceId: String) -> Unit,
    onOpenGridLimit: (deviceId: String) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenStatistics: (deviceId: String) -> Unit,
    onOpenLiveLog: () -> Unit,
    onOpenHomeServer: () -> Unit,
    /** Testing switch: also offer controls not yet verified on hardware. */
    untested: StateFlow<Boolean>,
    onUntestedChange: (Boolean) -> Unit,
) {
    composable<SettingsRoute> { entry ->
        val id = entry.toRoute<SettingsRoute>().deviceId
        SettingsScreen(
            directory, hub, id, onBack,
            SettingsNavigation(
                onOpenMode = { onOpenMode(id) },
                onOpenDetails = { onOpenDetails(id) },
                onOpenFirmware = { onOpenFirmware(id) },
                onOpenWifi = { onOpenWifi(id) },
                onOpenGridLimit = { onOpenGridLimit(id) },
                onOpenAbout = onOpenAbout,
                onOpenStatistics = { onOpenStatistics(id) },
                onOpenLiveLog = onOpenLiveLog,
                onOpenHomeServer = onOpenHomeServer,
            ),
        )
    }
    composable<AboutRoute> { AboutScreen(onBack, untested, onUntestedChange) }
    composable<WifiRoute> { entry -> WifiScreen(directory, entry.toRoute<WifiRoute>().deviceId, onBack) }
    composable<GridLimitRoute> { entry -> GridLimitScreen(directory, entry.toRoute<GridLimitRoute>().deviceId, onBack) }
    composable<FirmwareRoute> { entry -> FirmwareScreen(directory, entry.toRoute<FirmwareRoute>().deviceId, onBack) }
    composable<DeviceDetailsRoute> { entry ->
        DeviceDetailsScreen(directory, entry.toRoute<DeviceDetailsRoute>().deviceId, onBack)
    }
}
