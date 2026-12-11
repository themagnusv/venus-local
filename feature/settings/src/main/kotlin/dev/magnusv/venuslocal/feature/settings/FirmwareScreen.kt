package dev.magnusv.venuslocal.feature.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.RowDivider
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.component.ToggleRow
import dev.magnusv.venuslocal.core.designsystem.component.ValueRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.device.capability.FirmwareImage
import dev.magnusv.venuslocal.core.device.capability.FirmwareProblem
import dev.magnusv.venuslocal.core.device.capability.FirmwareProgress
import dev.magnusv.venuslocal.core.device.capability.FirmwareRelease
import dev.magnusv.venuslocal.core.device.capability.FirmwareUpdate
import dev.magnusv.venuslocal.core.device.capability.FirmwareVersion
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.ChangeSubject
import dev.magnusv.venuslocal.core.device.change.isBusy
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import dev.magnusv.venuslocal.core.ui.message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Installed firmware, published updates and installing one, from the archive or a picked file.
 * The install itself runs in the device's change queue, so leaving this screen doesn't stop it.
 */
@Composable
internal fun FirmwareScreen(directory: DeviceDirectory, deviceId: String, onBack: () -> Unit) = WithDevice(directory, deviceId) { device, changes ->
    HoldConfigLink(device)
    val capabilities by device.capabilities.collectAsStateWithLifecycle()
    val update = capabilities.get<FirmwareUpdate>()
    val details = capabilities.get<DeviceDetails>()
    val inFlight by changes.inFlight.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val installed = update?.installed?.collectAsStateWithLifecycle()?.value
    val progress = update?.progress?.collectAsStateWithLifecycle()?.value
    val otherParts = details?.firmware?.collectAsStateWithLifecycle()?.value?.components.orEmpty().filter { it.name != "Control" }
    val busy = inFlight.isBusy(ChangeSubject.Firmware)

    var releases by remember { mutableStateOf<Result<List<FirmwareRelease>>?>(null) }
    var showTest by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<FirmwareRelease?>(null) }
    var downloading by remember { mutableStateOf<FirmwareRelease?>(null) }
    var readingFile by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<FirmwareImage?>(null) }
    var problem by remember { mutableStateOf<FirmwareProblem?>(null) }
    var downloadFailed by remember { mutableStateOf(false) }

    LaunchedEffect(update) { if (update != null && releases == null) releases = update.releases() }

    // The phone must not sleep mid-transfer: the link would go with it.
    val view = LocalView.current
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    fun install(image: FirmwareImage) {
        changes.submit(Change.InstallFirmware(image))
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || update == null) return@rememberLauncherForActivityResult
        readingFile = true
        scope.launch {
            val image = runCatching { readFile(context, uri) }.getOrNull()?.let { (name, bytes) -> update.inspect(name, bytes) }
            readingFile = false
            when {
                image == null -> problem = FirmwareProblem.NotFirmware
                image.problem != null -> problem = image.problem
                else -> pending = image
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.firmware_title), onBack = onBack) { ConnectionIcons(device) } },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ConfigLinkBanner(device, actionableOnly = true)
            if (progress != null) ProgressCard(progress)

            SectionCard(title = stringResource(R.string.firmware_installed)) {
                ValueRow(stringResource(R.string.firmware_main), installed?.toString() ?: "…")
                otherParts.forEach { ValueRow(it.name, it.version) }
            }

            if (update != null) {
                SectionCard(title = stringResource(R.string.firmware_available)) {
                    when (val list = releases) {
                        null -> SettingRow(stringResource(R.string.firmware_looking)) { BusyIndicator() }
                        else -> list.fold(
                            onSuccess = { all ->
                                val shown = all.filter { showTest || !it.beta }
                                if (shown.isEmpty()) SettingRow(stringResource(R.string.firmware_none))
                                shown.forEach { release ->
                                    ReleaseRow(release, installed, downloading == release, enabled = !busy && downloading == null) { chosen = release }
                                }
                            },
                            onFailure = {
                                SettingRow(
                                    stringResource(R.string.firmware_offline),
                                    description = stringResource(R.string.firmware_offline_desc),
                                    onClick = { releases = null; scope.launch { releases = update.releases() } },
                                ) { Text(stringResource(R.string.firmware_retry), color = MaterialTheme.colorScheme.primary) }
                            },
                        )
                    }
                    RowDivider()
                    ToggleRow(stringResource(R.string.firmware_show_test), showTest, { showTest = it }, description = stringResource(R.string.firmware_show_test_desc))
                }
                SectionCard {
                    NavigationRow(
                        stringResource(R.string.firmware_from_file),
                        onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                        icon = Icons.Rounded.FileOpen,
                        description = stringResource(R.string.firmware_from_file_desc),
                        enabled = !busy && !readingFile,
                        testTag = "firmware.file",
                    )
                }
            }
            Text(
                stringResource(R.string.firmware_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }

    chosen?.let { release ->
        InstallDialog(
            version = release.version,
            installed = installed,
            beta = release.beta,
            notes = release.notes,
            onDismiss = { chosen = null },
            onConfirm = {
                chosen = null
                downloading = release
                scope.launch {
                    val result = update?.download(release)
                    downloading = null
                    val image = result?.getOrNull()
                    when {
                        image == null -> downloadFailed = true
                        image.problem != null -> problem = image.problem
                        else -> install(image)
                    }
                }
            },
        )
    }
    pending?.let { image ->
        InstallDialog(
            version = image.version,
            installed = installed,
            beta = image.version?.beta == true,
            notes = null,
            onDismiss = { pending = null },
            onConfirm = { pending = null; install(image) },
        )
    }
    problem?.let {
        MessageDialog(stringResource(R.string.firmware_problem_title), stringResource(it.text())) { problem = null }
    }
    if (downloadFailed) {
        MessageDialog(stringResource(R.string.firmware_problem_title), stringResource(R.string.firmware_download_failed)) { downloadFailed = false }
    }
}

@Composable
private fun ProgressCard(progress: FirmwareProgress) {
    val context = LocalContext.current
    SectionCard(contentPadding = PaddingValues(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val text = when (progress) {
                FirmwareProgress.Connecting -> stringResource(R.string.firmware_progress_connecting)
                is FirmwareProgress.Sending -> stringResource(R.string.firmware_progress_sending, (progress.fraction * 100).toInt())
                FirmwareProgress.Installing -> stringResource(R.string.firmware_progress_installing)
                is FirmwareProgress.Done -> progress.version?.let { stringResource(R.string.firmware_progress_done_version, it.toString()) }
                    ?: stringResource(R.string.firmware_progress_done)
                is FirmwareProgress.Failed -> progress.reason.message(context)
            }
            Text(text, style = MaterialTheme.typography.bodyLarge)
            when (progress) {
                is FirmwareProgress.Sending -> LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                FirmwareProgress.Connecting, FirmwareProgress.Installing -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> Unit
            }
            if (progress is FirmwareProgress.Sending || progress == FirmwareProgress.Connecting) {
                Text(
                    stringResource(R.string.firmware_progress_keep),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReleaseRow(release: FirmwareRelease, installed: FirmwareVersion?, downloading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val status = when {
        installed == null -> null
        release.version == installed -> R.string.firmware_status_installed
        release.version.special -> R.string.firmware_status_special
        else -> when (release.version.newerThan(installed)) {
            true -> R.string.firmware_status_newer
            false -> R.string.firmware_status_older
            null -> null
        }
    }
    val title = stringResource(if (release.beta) R.string.firmware_version_test else R.string.firmware_version, release.version.toString())
    val description = listOfNotNull(release.date, status?.let { stringResource(it) }).joinToString(" · ").ifEmpty { null }
    if (downloading) {
        SettingRow(title, description = stringResource(R.string.firmware_downloading)) { BusyIndicator() }
    } else {
        NavigationRow(title, onClick, description = description, enabled = enabled, testTag = "firmware.release.${release.version.code}")
    }
}

@Composable
private fun InstallDialog(
    version: FirmwareVersion?,
    installed: FirmwareVersion?,
    beta: Boolean,
    notes: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val warnings = listOfNotNull(
        notes,
        when {
            version == null || installed == null -> null
            version == installed -> stringResource(R.string.firmware_confirm_same)
            version.newerThan(installed) == false -> stringResource(R.string.firmware_confirm_older, installed.toString())
            else -> null
        },
        if (beta) stringResource(R.string.firmware_confirm_test) else null,
        stringResource(R.string.firmware_confirm_body),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(version?.let { stringResource(R.string.firmware_confirm_title, it.toString()) } ?: stringResource(R.string.firmware_confirm_title_unknown))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                warnings.forEach { Text(it) }
            }
        },
        confirmButton = { TextButton(onConfirm) { Text(stringResource(R.string.firmware_install)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun MessageDialog(title: String, body: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.firmware_ok)) } },
    )
}

private fun FirmwareProblem.text() = when (this) {
    FirmwareProblem.NotFirmware -> R.string.firmware_problem_not_firmware
    FirmwareProblem.OtherPart -> R.string.firmware_problem_other_part
    FirmwareProblem.OtherModel -> R.string.firmware_problem_other_model
    FirmwareProblem.Corrupted -> R.string.firmware_problem_corrupted
}

/** Name and content of a picked file; images are a few hundred kilobytes. */
private suspend fun readFile(context: Context, uri: Uri): Pair<String?, ByteArray> = withContext(Dispatchers.IO) {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            require(out.size() <= MAX_FILE_BYTES) { "File too large" }
        }
        out.toByteArray()
    } ?: error("Can't open $uri")
    name to bytes
}

private const val MAX_FILE_BYTES = 4 * 1024 * 1024
