package dev.magnusv.venuslocal.core.ui

import android.content.Context
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.FirmwareException
import dev.magnusv.venuslocal.core.device.capability.FirmwareFailure
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.ChangeSupersededException
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.setting.SettingQueuedException
import dev.magnusv.venuslocal.core.device.setting.SettingRejectedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Progress and results of device changes, whichever screen started them. Placed once in the app
 * shell, so leaving a screen never hides how its change ended.
 */
@Composable
fun ChangeMessageHost(directory: DeviceDirectory, modifier: Modifier = Modifier) {
    val host = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(directory) {
        var progress: Job? = null
        directory.changeEvents.collect { event ->
            // A finished change ends its progress message even when the result itself says nothing.
            progress?.cancel()
            progress = null
            val text = event.message(context) ?: return@collect
            host.currentSnackbarData?.dismiss()
            val shown = launch {
                host.showSnackbar(
                    text,
                    duration = when {
                        event is DeviceChanges.Event.Started -> SnackbarDuration.Indefinite
                        // Instructions need time to read; short confirmations don't.
                        text.length > LONG_TEXT -> SnackbarDuration.Long
                        else -> SnackbarDuration.Short
                    },
                )
            }
            if (event is DeviceChanges.Event.Started) progress = shown
        }
    }
    SnackbarHost(host, modifier)
}

private const val LONG_TEXT = 80

/** Null when there's nothing worth saying: settings show their progress in place. */
internal fun DeviceChanges.Event.message(context: Context): String? = when (this) {
    is DeviceChanges.Event.Started -> change.progressText(context)
    is DeviceChanges.Event.Finished -> result.fold(
        onSuccess = { change.successText(context) },
        onFailure = { change.failureText(context, it) },
    )
}

private fun Change.progressText(context: Context): String? = when (this) {
    is Change.SelectMode -> context.getString(R.string.change_mode_running, context.getString(mode.labelRes))
    is Change.SaveRule -> context.getString(R.string.change_rule_saving)
    is Change.DeleteRule -> context.getString(R.string.change_rule_deleting)
    is Change.StartTimedRun -> context.getString(R.string.change_run_starting)
    Change.StopTimedRun -> context.getString(R.string.change_run_stopping)
    is Change.SetClock -> context.getString(R.string.change_clock_running)
    is Change.Reset -> context.getString(R.string.change_reset_running)
    is Change.InstallFirmware -> context.getString(R.string.change_firmware_running)
    is Change.SetToggle, is Change.SetNumber -> null
}

private fun Change.successText(context: Context): String? = when (this) {
    is Change.SelectMode -> context.getString(R.string.change_mode_done, context.getString(mode.labelRes))
    is Change.SaveRule -> context.getString(R.string.change_rule_saved)
    is Change.DeleteRule -> context.getString(R.string.change_rule_deleted)
    is Change.StartTimedRun -> context.getString(R.string.change_run_started)
    Change.StopTimedRun -> context.getString(R.string.change_run_stopped)
    is Change.SetClock -> context.getString(R.string.change_clock_done)
    is Change.Reset -> context.getString(R.string.change_reset_done)
    is Change.InstallFirmware -> context.getString(R.string.change_firmware_done)
    is Change.SetToggle, is Change.SetNumber -> null
}

private fun Change.failureText(context: Context, error: Throwable): String? {
    val res = when (error) {
        // Replaced by a newer choice, or the device was closed: nothing failed from the user's view.
        is ChangeSupersededException, is CancellationException -> return null
        is FirmwareException -> return error.reason.message(context)
        is LinkException -> R.string.change_error_bluetooth
        is SettingQueuedException -> R.string.change_error_queued
        is SettingRejectedException -> R.string.change_error_not_applied
        else -> when (this) {
            is Change.SelectMode -> R.string.change_mode_failed
            is Change.SaveRule, is Change.DeleteRule -> R.string.change_rule_failed
            is Change.StartTimedRun -> R.string.change_run_failed
            Change.StopTimedRun -> R.string.change_run_stop_failed
            is Change.SetToggle, is Change.SetNumber -> R.string.change_setting_failed
            is Change.SetClock, is Change.Reset, is Change.InstallFirmware -> R.string.change_failed
        }
    }
    return context.getString(res)
}

/** What a failed firmware update means for the user; also shown on the firmware screen. */
fun FirmwareFailure.message(context: Context): String = context.getString(
    when (this) {
        FirmwareFailure.Bluetooth -> R.string.change_firmware_failed_link
        FirmwareFailure.NoAnswer -> R.string.change_firmware_failed_silent
        FirmwareFailure.Refused -> R.string.change_firmware_failed_refused
        FirmwareFailure.NotApplied -> R.string.change_firmware_failed_not_applied
    },
)
