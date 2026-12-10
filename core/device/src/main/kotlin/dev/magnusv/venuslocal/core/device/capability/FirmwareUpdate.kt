package dev.magnusv.venuslocal.core.device.capability

import dev.magnusv.venuslocal.core.device.Capability
import kotlinx.coroutines.flow.StateFlow

/**
 * Installs new main (control) firmware on the battery. Other parts (battery management, inverter)
 * are never offered: a failed update there can't be recovered by the user.
 */
interface FirmwareUpdate : Capability {
    /** Version the battery runs now; null until known. */
    val installed: StateFlow<FirmwareVersion?>

    /** The running install, or how the last one ended; null if none ran since the app started. */
    val progress: StateFlow<FirmwareProgress?>

    /** Published versions for this battery, newest first. Needs internet on the phone. */
    suspend fun releases(): Result<List<FirmwareRelease>>

    /** Downloads [release] and checks it like a picked file. */
    suspend fun download(release: FirmwareRelease): Result<FirmwareImage>

    /** Checks a file the user picked. Problems are reported in [FirmwareImage.problem]. */
    fun inspect(fileName: String?, bytes: ByteArray): FirmwareImage

    /** Sends [image] to the battery and waits until it has restarted. Fails with [FirmwareException]. */
    suspend fun install(image: FirmwareImage): Result<Unit>
}

/**
 * A firmware version as the battery reports it: three digits for releases (148), four for test
 * versions (1511 = 151.1). Codes from 400 to 999 are builds made outside that line (401: for
 * Ukraine only); they are neither newer nor older than the numbered releases.
 */
data class FirmwareVersion(val code: Int) : Comparable<FirmwareVersion> {
    val beta: Boolean get() = code >= 1000

    val special: Boolean get() = code in 400..999

    /** The release line: 151 for both 151 and 151.1. */
    val major: Int get() = if (beta) code / 10 else code

    // Special builds rank below every release (code * 10 >= 1000), so lists show them last.
    private val rank get() = if (beta || special) code else code * 10

    /** List order only; use [newerThan] to tell whether something is an update. */
    override fun compareTo(other: FirmwareVersion) = rank.compareTo(other.rank)

    /** Whether this is newer than [other]; null if they differ and either is a special build. */
    fun newerThan(other: FirmwareVersion): Boolean? = when {
        this == other -> false
        special || other.special -> null
        else -> this > other
    }

    override fun toString() = if (beta) "${code / 10}.${code % 10}" else code.toString()

    companion object {
        fun parse(text: String?): FirmwareVersion? = text?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let(::FirmwareVersion)
    }
}

data class FirmwareRelease(
    val version: FirmwareVersion,
    val beta: Boolean,
    /** ISO date, as published. */
    val date: String?,
    val notes: String?,
    val url: String,
    val size: Long?,
    val sha256: String?,
)

/** A firmware file, checked and ready to install unless [problem] says otherwise. */
class FirmwareImage(
    val fileName: String?,
    val bytes: ByteArray,
    /** From the release or the file name; null if neither tells. */
    val version: FirmwareVersion?,
    val problem: FirmwareProblem?,
)

enum class FirmwareProblem {
    /** Not a firmware image at all, or damaged. */
    NotFirmware,

    /** Firmware for another part of the battery (battery management, inverter, solar). */
    OtherPart,

    /** Firmware for another battery model. */
    OtherModel,

    /** The download doesn't match the published checksum. */
    Corrupted,
}

sealed interface FirmwareProgress {
    data object Connecting : FirmwareProgress

    data class Sending(val sentBytes: Int, val totalBytes: Int) : FirmwareProgress {
        val fraction: Float get() = if (totalBytes == 0) 0f else sentBytes.toFloat() / totalBytes
    }

    /** The battery checks the image, installs it and restarts. */
    data object Installing : FirmwareProgress

    /** [version] is what the battery reports after its restart; null if it couldn't be read. */
    data class Done(val version: FirmwareVersion?) : FirmwareProgress

    data class Failed(val reason: FirmwareFailure) : FirmwareProgress
}

enum class FirmwareFailure {
    /** The Bluetooth link was lost or too limited for an update. Nothing was installed. */
    Bluetooth,

    /** The battery didn't answer during the transfer. Nothing was installed. */
    NoAnswer,

    /** The battery refused the update or the image. Its current firmware keeps running. */
    Refused,

    /** The battery restarted but still reports the old version. */
    NotApplied,
}

class FirmwareException(val reason: FirmwareFailure, message: String, cause: Throwable? = null) : Exception(message, cause)
