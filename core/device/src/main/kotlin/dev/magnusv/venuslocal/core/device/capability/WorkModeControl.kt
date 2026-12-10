package dev.magnusv.venuslocal.core.device.capability

import dev.magnusv.venuslocal.core.device.Capability
import dev.magnusv.venuslocal.core.model.WorkMode
import kotlinx.coroutines.flow.StateFlow

interface WorkModeControl : Capability {
    val supported: List<WorkMode>
    val current: StateFlow<WorkMode?>

    suspend fun select(mode: WorkMode): Result<Unit>
}
