package dev.magnusv.venuslocal.feature.devices

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data object DevicesRoute

@Serializable
data object AddDeviceRoute

fun NavGraphBuilder.devicesScreens(
    directory: DeviceDirectory,
    onOpenDevice: (deviceId: String) -> Unit,
    onAddDevice: () -> Unit,
    onAdded: (deviceId: String) -> Unit,
    onBack: () -> Unit,
    /** Whether a home server is set up; the search then asks it instead of the network. */
    hasHub: StateFlow<Boolean>,
    onOpenHubSetup: () -> Unit,
) {
    composable<DevicesRoute> { DevicesScreen(directory, onOpenDevice, onAddDevice) }
    composable<AddDeviceRoute> { AddDeviceScreen(directory, hasHub, onAdded, onBack, onOpenHubSetup) }
}
