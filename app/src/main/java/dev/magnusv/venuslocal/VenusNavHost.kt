package dev.magnusv.venuslocal

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.feature.dashboard.DashboardRoute
import dev.magnusv.venuslocal.feature.dashboard.dashboardScreen
import dev.magnusv.venuslocal.feature.devices.AddDeviceRoute
import dev.magnusv.venuslocal.feature.devices.DevicesRoute
import dev.magnusv.venuslocal.feature.devices.devicesScreens
import dev.magnusv.venuslocal.feature.mode.ModeRoute
import dev.magnusv.venuslocal.feature.mode.RuleRoute
import dev.magnusv.venuslocal.feature.mode.modeScreens
import dev.magnusv.venuslocal.feature.settings.DeviceDetailsRoute
import dev.magnusv.venuslocal.feature.settings.AboutRoute
import dev.magnusv.venuslocal.feature.settings.FirmwareRoute
import dev.magnusv.venuslocal.feature.settings.GridLimitRoute
import dev.magnusv.venuslocal.feature.settings.WifiRoute
import dev.magnusv.venuslocal.feature.settings.SettingsRoute
import dev.magnusv.venuslocal.feature.settings.settingsScreens
import dev.magnusv.venuslocal.feature.stats.HubSetupRoute
import dev.magnusv.venuslocal.feature.stats.LiveLogRoute
import dev.magnusv.venuslocal.feature.stats.StatsHomeRoute
import dev.magnusv.venuslocal.feature.stats.StatsPage
import dev.magnusv.venuslocal.feature.stats.StatsPageRoute
import dev.magnusv.venuslocal.feature.stats.statsScreens
import dev.magnusv.venuslocal.core.data.PreferencesTestingSwitch
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubLive
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private const val MOTION_MILLIS = 280

@Composable
fun VenusNavHost(directory: DeviceDirectory, hub: HubConnection, hubLive: HubLive, network: LocalNetwork, testing: PreferencesTestingSwitch) {
    val scope = rememberCoroutineScope()
    val nav = rememberNavController()
    val hasHub = remember { hub.settings.map { it != null }.stateIn(scope, SharingStarted.Eagerly, hub.settings.value != null) }
    // Straight to the battery when there's exactly one; to setup when there's none.
    val start: Any = remember {
        val saved = directory.saved.value
        when (saved.size) {
            0 -> AddDeviceRoute
            1 -> DashboardRoute(saved.single().id)
            else -> DevicesRoute
        }
    }

    NavHost(
        nav,
        startDestination = start,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        // Screens slide in from the side they lead to and settle back the same way.
        enterTransition = { slideInHorizontally(tween(MOTION_MILLIS)) { it / 4 } + fadeIn(tween(MOTION_MILLIS)) },
        exitTransition = { slideOutHorizontally(tween(MOTION_MILLIS)) { -it / 8 } + fadeOut(tween(MOTION_MILLIS / 2)) },
        popEnterTransition = { slideInHorizontally(tween(MOTION_MILLIS)) { -it / 8 } + fadeIn(tween(MOTION_MILLIS)) },
        popExitTransition = { slideOutHorizontally(tween(MOTION_MILLIS)) { it / 4 } + fadeOut(tween(MOTION_MILLIS / 2)) },
    ) {
        devicesScreens(
            directory = directory,
            onOpenDevice = { nav.navigate(DashboardRoute(it)) },
            onAddDevice = { nav.navigate(AddDeviceRoute) },
            onAdded = { id ->
                nav.navigate(DashboardRoute(id)) {
                    popUpTo(nav.graph.id) { inclusive = true }
                }
            },
            onBack = { nav.popBackStack() },
            hasHub = hasHub,
            onOpenHubSetup = { nav.navigate(HubSetupRoute) },
        )
        dashboardScreen(
            directory = directory,
            hubLive = hubLive,
            onBack = {
                if (!nav.popBackStack()) {
                    nav.navigate(DevicesRoute) { popUpTo(nav.graph.id) { inclusive = true } }
                }
            },
            onOpenSettings = { nav.navigate(SettingsRoute(it)) },
            onOpenMode = { nav.navigate(ModeRoute(it)) },
            onOpenStatistics = { nav.navigate(StatsHomeRoute(it)) },
            onOpenEnergy = { nav.navigate(StatsPageRoute(it, StatsPage.Energy.name)) },
            onOpenTemperature = { nav.navigate(StatsPageRoute(it, StatsPage.Temperature.name)) },
        )
        settingsScreens(
            directory = directory,
            hub = hub,
            onBack = { nav.popBackStack() },
            onOpenMode = { nav.navigate(ModeRoute(it)) },
            onOpenDetails = { nav.navigate(DeviceDetailsRoute(it)) },
            onOpenFirmware = { nav.navigate(FirmwareRoute(it)) },
            onOpenWifi = { nav.navigate(WifiRoute(it)) },
            onOpenGridLimit = { nav.navigate(GridLimitRoute(it)) },
            onOpenAbout = { nav.navigate(AboutRoute) },
            onOpenStatistics = { nav.navigate(StatsHomeRoute(it)) },
            onOpenLiveLog = { nav.navigate(LiveLogRoute) },
            onOpenHomeServer = { nav.navigate(HubSetupRoute) },
            untested = testing.enabled,
            onUntestedChange = { on -> scope.launch { testing.set(on) } },
        )
        statsScreens(
            directory = directory,
            hub = hub,
            hubLive = hubLive,
            network = network,
            onBack = { nav.popBackStack() },
            onOpenHubSetup = { nav.navigate(HubSetupRoute) },
            onOpenPage = { id, page -> nav.navigate(if (page == StatsPage.Log) LiveLogRoute else StatsPageRoute(id, page.name)) },
        )
        modeScreens(
            directory = directory,
            onBack = { nav.popBackStack() },
            onEditRule = { id, slot, isNew -> nav.navigate(RuleRoute(id, slot, isNew)) },
        )
    }
}
