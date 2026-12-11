package dev.magnusv.venuslocal.core.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.device.ConfigSession
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import dev.magnusv.venuslocal.transport.ble.BlePermissions
import kotlinx.coroutines.delay

/**
 * Keeps the device's configuration link open while this composable is on screen and the app is
 * in the foreground. Every screen of a device calls this once at the top.
 */
@Composable
fun HoldConfigLink(device: Device) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(device, owner) {
        var session: ConfigSession? = null
        fun open() { if (session == null) session = device.openConfigSession() }
        fun release() { session?.close(); session = null }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> open()
                Lifecycle.Event.ON_STOP -> release()
                else -> Unit
            }
        }
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) open()
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            release()
        }
    }
}

/**
 * Explains what the Bluetooth link is doing and offers the fix when the user has to act.
 * With [actionableOnly], progress states (connecting, retrying) are left to the header icons.
 */
@Composable
fun ConfigLinkBanner(device: Device, modifier: Modifier = Modifier, actionableOnly: Boolean = false) {
    val state by device.configLink.collectAsStateWithLifecycle()
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    val content: Triple<ImageVector, String, (@Composable () -> Unit)?>? = when (val s = state) {
        ConfigLinkState.Connecting -> Triple(Icons.Rounded.Bluetooth, stringResource(R.string.link_connecting), { BusyIndicator() })
        is ConfigLinkState.Unavailable -> when (s.reason) {
            LinkProblem.PermissionMissing -> Triple(Icons.Rounded.BluetoothDisabled, stringResource(R.string.link_permission)) {
                TextButton({ permissions.launch(BlePermissions.required) }) { Text(stringResource(R.string.link_permission_action)) }
            }
            LinkProblem.RadioOff -> Triple(Icons.Rounded.BluetoothDisabled, stringResource(R.string.link_radio_off)) {
                TextButton({ enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }) { Text(stringResource(R.string.link_radio_action)) }
            }
            LinkProblem.NotFound -> Triple(Icons.Rounded.BluetoothDisabled, stringResource(R.string.link_not_found), null)
            LinkProblem.ConnectionFailed -> Triple(Icons.Rounded.Bluetooth, stringResource(R.string.link_failed), { BusyIndicator() })
        }
        else -> null
    }
    val actionable = (state as? ConfigLinkState.Unavailable)?.reason in setOf(LinkProblem.PermissionMissing, LinkProblem.RadioOff)
    val show = content != null && (!actionableOnly || actionable)
    AnimatedVisibility(show, modifier) {
        content?.let { (icon, text, action) -> Banner(icon, text, action) }
    }
}

/**
 * How the app is reaching the battery right now, as small header icons (like the vendor app):
 * Wi-Fi tinted when it answers, Bluetooth tinted when its link is up, and the home-server icon while
 * settings go over Wi-Fi through the hub (MQTT).
 */
@Composable
fun ConnectionIcons(device: Device) {
    val online by device.online.collectAsStateWithLifecycle()
    val link by device.configLink.collectAsStateWithLifecycle()
    val remote by device.remoteControl.collectAsStateWithLifecycle()
    // Status, not an action: quiet grey, dimmer while a link is still coming up or gone.
    val active = MaterialTheme.colorScheme.onSurfaceVariant
    val idle = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    // Keeps off the screen edge when it's the last thing in the top bar.
    Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (link == ConfigLinkState.Ready || link == ConfigLinkState.Connecting) {
            Icon(
                Icons.Rounded.Bluetooth,
                contentDescription = stringResource(R.string.connection_bluetooth),
                tint = if (link == ConfigLinkState.Ready) active else idle,
                modifier = Modifier.size(20.dp),
            )
        }
        if (remote) {
            Icon(
                Icons.Rounded.Dns,
                contentDescription = stringResource(R.string.connection_remote),
                tint = active,
                modifier = Modifier.size(20.dp),
            )
        }
        Icon(
            if (online) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
            contentDescription = stringResource(if (online) R.string.connection_wifi else R.string.connection_wifi_off),
            tint = if (online) active else idle,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun OfflineBanner(device: Device, modifier: Modifier = Modifier) {
    val online by device.online.collectAsStateWithLifecycle()
    val status by device.status.collectAsStateWithLifecycle()
    val link by device.configLink.collectAsStateWithLifecycle()
    val remote by device.remoteControl.collectAsStateWithLifecycle()
    // Only when no path works for a while; a Wi-Fi hiccup covered by Bluetooth or the hub is shown by the header icons.
    val unreachable = !online && !remote && link != ConfigLinkState.Ready && status != null
    var sustained by remember { mutableStateOf(false) }
    LaunchedEffect(unreachable) {
        sustained = false
        if (unreachable) { delay(OFFLINE_BANNER_DELAY_MILLIS); sustained = true }
    }
    AnimatedVisibility(unreachable && sustained, modifier) {
        Banner(Icons.Rounded.WifiOff, stringResource(R.string.offline), null)
    }
}

@Composable
private fun Banner(icon: ImageVector, text: String, action: (@Composable () -> Unit)?) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            action?.invoke()
        }
    }
}

private const val OFFLINE_BANNER_DELAY_MILLIS = 20_000L
