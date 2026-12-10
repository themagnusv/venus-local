package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.capability.FirmwareException
import dev.magnusv.venuslocal.core.device.capability.FirmwareFailure
import dev.magnusv.venuslocal.core.device.capability.FirmwareImage
import dev.magnusv.venuslocal.core.device.capability.FirmwareProblem
import dev.magnusv.venuslocal.core.device.capability.FirmwareProgress
import dev.magnusv.venuslocal.core.device.capability.FirmwareRelease
import dev.magnusv.venuslocal.core.device.capability.FirmwareUpdate
import dev.magnusv.venuslocal.core.device.capability.FirmwareVersion
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.ble.HmSession
import dev.magnusv.venuslocal.driver.marstek.hm.DeviceInfo
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.ota.FirmwareAnalysis
import dev.magnusv.venuslocal.driver.marstek.ota.FirmwareArchive
import dev.magnusv.venuslocal.driver.marstek.ota.OtaTransfer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Control firmware over Bluetooth. One per device, outside the rebuilt capabilities: an install
 * ends with a new firmware version, which rebuilds them, and its progress must survive that.
 */
internal class VenusFirmwareUpdate(
    private val ctx: VenusContext,
    private val archive: FirmwareArchive = FirmwareArchive(),
    private val log: (String) -> Unit = {},
) : FirmwareUpdate {
    override val installed: StateFlow<FirmwareVersion?> = ctx.firmware
        .map { FirmwareVersion.parse(it.toString()) }
        .stateIn(ctx.scope, SharingStarted.Eagerly, FirmwareVersion.parse(ctx.firmware.value.toString()))

    private val _progress = MutableStateFlow<FirmwareProgress?>(null)
    override val progress: StateFlow<FirmwareProgress?> = _progress.asStateFlow()

    override suspend fun releases(): Result<List<FirmwareRelease>> = runCatching { archive.releases(ctx.model) }

    override suspend fun download(release: FirmwareRelease): Result<FirmwareImage> = runCatching {
        val bytes = try {
            archive.download(release)
        } catch (e: FirmwareArchive.CorruptDownload) {
            log("Firmware download: ${e.message}")
            return@runCatching FirmwareImage(release.url.substringAfterLast('/'), ByteArray(0), release.version, FirmwareProblem.Corrupted)
        }
        inspect(release.url.substringAfterLast('/'), bytes, release.version)
    }

    override fun inspect(fileName: String?, bytes: ByteArray): FirmwareImage = inspect(fileName, bytes, null)

    private fun inspect(fileName: String?, bytes: ByteArray, version: FirmwareVersion?): FirmwareImage {
        val analysis = FirmwareAnalysis.of(bytes)
        val problem = analysis.problemFor(ctx.model)
        log("Firmware file ${fileName ?: "?"}: ${bytes.size} B, part ${analysis.part}, model ${analysis.model}" + (problem?.let { ", refused: $it" } ?: ""))
        return FirmwareImage(fileName, bytes, version ?: FirmwareAnalysis.versionFromName(fileName), problem)
    }

    override suspend fun install(image: FirmwareImage): Result<Unit> = runCatching {
        // Checked again here: whatever reaches this point is flashed, and the battery doesn't check.
        val analysis = FirmwareAnalysis.of(image.bytes)
        val problem = image.problem ?: analysis.problemFor(ctx.model)
        require(problem == null) { "Not installable: $problem" }
        val part = requireNotNull(analysis.part)
        val bluetooth = ctx.bluetooth ?: throw FirmwareException(FirmwareFailure.Bluetooth, "No Bluetooth")
        val before = installed.value

        _progress.value = FirmwareProgress.Connecting
        // Held across the restart, so the link comes back by itself afterwards.
        val lease = bluetooth.acquire()
        try {
            val session = try {
                bluetooth.withSession { session ->
                    log("Firmware update: ${image.fileName} (${image.bytes.size} B), $before -> ${image.version ?: "?"}")
                    session.exclusive { port ->
                        OtaTransfer(port).run(image.bytes, part) { sent ->
                            _progress.value = FirmwareProgress.Sending(sent, image.bytes.size)
                        }
                    }
                    session
                }
            } catch (e: LinkException) {
                throw FirmwareException(FirmwareFailure.Bluetooth, e.message ?: "Link failed", e)
            }
            _progress.value = FirmwareProgress.Installing
            val after = awaitRestart(session)
            log("Firmware update: battery reports ${after ?: "no version"}")
            after?.let { ctx.noteFirmware(it.code) }
            if (after != null && image.version != null && after != image.version && after == before) {
                throw FirmwareException(FirmwareFailure.NotApplied, "Still on $after")
            }
            _progress.value = FirmwareProgress.Done(after)
        } catch (e: Throwable) {
            log("Firmware update failed: $e")
            _progress.value = FirmwareProgress.Failed((e as? FirmwareException)?.reason ?: FirmwareFailure.Bluetooth)
            throw e
        } finally {
            lease.close()
        }
    }

    /**
     * After an accepted image the battery installs it and restarts, which drops the link. The held
     * lease reconnects it; the version is then read back. Null if it can't be read in time.
     */
    private suspend fun awaitRestart(old: HmSession): FirmwareVersion? {
        val dropped = withTimeoutOrNull(RESTART_MILLIS) { old.connected.first { !it } } != null
        if (!dropped) log("Firmware update: link still up ${RESTART_MILLIS / 1000} s after the transfer")
        return withTimeoutOrNull(RECONNECT_MILLIS) {
            var version = readVersion()
            while (version == null) {
                delay(POLL_MILLIS)
                version = readVersion()
            }
            version
        }
    }

    private suspend fun readVersion(): FirmwareVersion? {
        val session = ctx.bluetooth?.session?.value?.takeIf { it.connected.value } ?: return null
        return runCatching { DeviceInfo.parse(session.request(HmCommand.DEVICE_INFO))["dev_ver"] }.getOrNull()
            ?.let(FirmwareVersion::parse)
    }

    private companion object {
        const val RESTART_MILLIS = 90_000L
        const val RECONNECT_MILLIS = 240_000L
        const val POLL_MILLIS = 3_000L
    }
}
