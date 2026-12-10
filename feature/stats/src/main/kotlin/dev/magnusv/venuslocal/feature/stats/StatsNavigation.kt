package dev.magnusv.venuslocal.feature.stats

import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubLive
import kotlinx.serialization.Serializable

/** The statistics menu with its previews. */
@Serializable
data class StatsHomeRoute(val deviceId: String)

/** One history page; [page] is a [StatsPage] name. */
@Serializable
data class StatsPageRoute(val deviceId: String, val page: String)

@Serializable
data object LiveLogRoute

@Serializable
data object HubSetupRoute

/** The pages behind the statistics menu. */
enum class StatsPage { Energy, Power, Temperature, Cells, Signal, Events, Log }

/** History screens. Their data comes from the home hub, not from the battery. */
fun NavGraphBuilder.statsScreens(
    directory: DeviceDirectory,
    hub: HubConnection,
    hubLive: HubLive,
    network: LocalNetwork,
    onBack: () -> Unit,
    onOpenHubSetup: () -> Unit,
    onOpenPage: (deviceId: String, page: StatsPage) -> Unit,
) {
    composable<StatsHomeRoute> { entry ->
        val id = entry.toRoute<StatsHomeRoute>().deviceId
        StatsHomeScreen(directory, hub, hubLive, id, onBack, onOpenHubSetup) { onOpenPage(id, it) }
    }
    composable<StatsPageRoute> { entry ->
        val route = entry.toRoute<StatsPageRoute>()
        val id = route.deviceId
        // A page reads the hub as it opens; the shared numbers (dashboard, menu) catch up at the same moment.
        LaunchedEffect(id) { hubLive.refresh(id) }
        when (StatsPage.valueOf(route.page)) {
            StatsPage.Energy -> StatisticsScreen(directory, hub, id, onBack, onOpenHubSetup)
            StatsPage.Power -> PowerScreen(directory, hub, id, onBack, onOpenHubSetup)
            StatsPage.Temperature -> TemperatureScreen(directory, hub, id, onBack, onOpenHubSetup)
            StatsPage.Cells -> CellsScreen(directory, hub, id, onBack, onOpenHubSetup)
            StatsPage.Signal -> SignalScreen(directory, hub, id, onBack, onOpenHubSetup)
            StatsPage.Events -> EventsScreen(directory, hub, id, onBack, onOpenHubSetup)
            StatsPage.Log -> LiveLogScreen(hub, onBack)
        }
    }
    composable<LiveLogRoute> { LiveLogScreen(hub, onBack) }
    composable<HubSetupRoute> { HubSetupScreen(hub, network, onBack) }
}
