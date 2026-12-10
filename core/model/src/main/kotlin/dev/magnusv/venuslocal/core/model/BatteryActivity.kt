package dev.magnusv.venuslocal.core.model

/** What the battery is doing right now, in words a user understands. */
enum class BatteryActivity {
    Standby,
    Charging,
    Discharging,
    /** Powering the backup socket because the grid is gone. */
    Backup,
    Sleeping,
    Updating,
    Bypass,
}
