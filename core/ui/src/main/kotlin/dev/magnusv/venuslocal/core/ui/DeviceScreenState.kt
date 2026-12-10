package dev.magnusv.venuslocal.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.designsystem.component.MessagePanel

/**
 * Resolves a device id for a screen, together with the queue its changes go through; shows a calm
 * message if the device was removed meanwhile.
 */
@Composable
fun WithDevice(directory: DeviceDirectory, id: String, content: @Composable (Device, DeviceChanges) -> Unit) {
    val device = remember(directory, id) { directory.device(id) }
    val changes = remember(directory, id) { directory.changes(id) }
    if (device == null || changes == null) MessagePanel(stringResource(R.string.device_removed)) else content(device, changes)
}
