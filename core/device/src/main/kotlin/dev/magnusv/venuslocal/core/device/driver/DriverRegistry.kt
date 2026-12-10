package dev.magnusv.venuslocal.core.device.driver

class DriverRegistry(val drivers: List<DeviceDriver>) {
    init {
        require(drivers.map { it.id }.toSet().size == drivers.size) { "Duplicate driver ids" }
    }

    fun byId(id: String): DeviceDriver? = drivers.firstOrNull { it.id == id }
}
