package dev.magnusv.venuslocal.feature.dashboard

import androidx.activity.compose.BackHandler
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.hubapi.HubLive
import kotlinx.serialization.Serializable

@Serializable
data class DashboardRoute(val deviceId: String)

fun NavGraphBuilder.dashboardScreen(
    directory: DeviceDirectory,
    hubLive: HubLive,
    onBack: () -> Unit,
    onOpenSettings: (deviceId: String) -> Unit,
    onOpenMode: (deviceId: String) -> Unit,
    onOpenStatistics: (deviceId: String) -> Unit,
    onOpenEnergy: (deviceId: String) -> Unit,
    onOpenTemperature: (deviceId: String) -> Unit,
) {
    composable<DashboardRoute> { entry ->
        val route = entry.toRoute<DashboardRoute>()
        // System Back behaves like the top-bar arrow: to the battery list, not out of the app.
        BackHandler(onBack = onBack)
        DashboardScreen(
            directory = directory,
            hubLive = hubLive,
            deviceId = route.deviceId,
            onBack = onBack,
            onOpenSettings = { onOpenSettings(route.deviceId) },
            onOpenMode = { onOpenMode(route.deviceId) },
            stats = DashboardStats(
                open = { onOpenStatistics(route.deviceId) },
                energy = { onOpenEnergy(route.deviceId) },
                temperature = { onOpenTemperature(route.deviceId) },
            ),
        )
    }
}
