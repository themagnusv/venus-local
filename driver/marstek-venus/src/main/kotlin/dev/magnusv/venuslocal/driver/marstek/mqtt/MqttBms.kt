package dev.magnusv.venuslocal.driver.marstek.mqtt

/**
 * Parsed answer to `cd=14` (BMS details) on the MQTT request topic, in plain units. Fields a firmware
 * doesn't report stay null (lists empty); [raw] keeps every pair. Units: docs/mqtt-protocol.md.
 */
data class MqttBms(
    val raw: Map<String, String>,
    val voltageV: Double?,
    /** + charging, − discharging. */
    val currentA: Double?,
    val soc: Int?,
    val capacityWh: Int?,
    /** The voltage the BMS charges the pack up to. */
    val chargeVoltageV: Double?,
    /** `b_tem`, whole °C. */
    val bmsTempC: Double?,
    /** `b_mot`: the power switches (MOSFETs). */
    val mosfetTempC: Double?,
    /** `b_tp1..4`: sensors on the cells. */
    val cellTempsC: List<Double>,
    /** `b_vo1..16`, in order. */
    val cellsMv: List<Int>,
    val errorCode: Int?,
    val warningCode: Int?,
) {
    /** The pack's temperature: the warmest cell sensor, else the BMS's own reading. */
    val temperatureC: Double? get() = cellTempsC.maxOrNull() ?: bmsTempC

    companion object {
        /** Null unless [payload] is a `cd=14` answer. */
        fun parse(payload: String): MqttBms? {
            val raw = payload.trim().split(',').mapNotNull { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) null else pair.substring(0, eq).trim() to pair.substring(eq + 1).trim()
            }.toMap()
            if (raw["cd"]?.toIntOrNull() != 14) return null
            fun int(key: String) = raw[key]?.toIntOrNull()
            fun scaled(key: String, factor: Double) = int(key)?.let { it * factor }
            // Numbered fields run from 1 without gaps; stop at the first one missing.
            fun series(prefix: String) = generateSequence(1) { it + 1 }.map { raw["$prefix$it"]?.toIntOrNull() }.takeWhile { it != null }.map { it!! }.toList()
            return MqttBms(
                raw = raw,
                voltageV = scaled("b_vol", 0.01),
                currentA = scaled("b_cur", 0.1),
                soc = int("b_soc"),
                capacityWh = int("b_cap"),
                chargeVoltageV = scaled("b_chv", 0.1),
                bmsTempC = int("b_tem")?.toDouble(),
                mosfetTempC = scaled("b_mot", 0.1),
                cellTempsC = series("b_tp").map { it * 0.1 },
                cellsMv = series("b_vo"),
                errorCode = int("b_err"),
                warningCode = int("b_war"),
            )
        }
    }
}
