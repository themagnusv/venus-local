package dev.magnusv.venuslocal.core.device.capability

import dev.magnusv.venuslocal.core.device.Capability
import java.time.LocalDateTime

interface ClockControl : Capability {
    suspend fun setTime(time: LocalDateTime): Result<Unit>
}

interface FactoryReset : Capability {
    val options: List<ResetKind>

    suspend fun reset(kind: ResetKind): Result<Unit>
}

enum class ResetKind { SettingsOnly, Everything }
