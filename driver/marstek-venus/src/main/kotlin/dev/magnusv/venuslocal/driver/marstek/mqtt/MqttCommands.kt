package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec

/** Request payloads for the battery's MQTT topic; formats and test results in docs/mqtt-protocol.md. */
internal object MqttCommands {
    const val STATUS = "cd=01"

    /** `wor_m` codes: 0 self-consumption, 1 manual, 5 AI (which needs `nl=1`). */
    fun workMode(mode: Int) = if (mode == AI) "cd=2,md=$AI,nl=1" else "cd=2,md=$mode"

    /** One schedule slot; times must be zero-padded or the battery shifts the minutes. */
    fun slot(rule: ScheduleRule): String {
        val bt = "%02d:%02d".format(rule.start.hour, rule.start.minute)
        val et = "%02d:%02d".format(rule.end.hour, rule.end.minute)
        return "cd=3,md=1,nm=${rule.slot},bt=$bt,et=$et,wk=${ScheduleCodec.maskOf(rule.days)},vv=${ScheduleCodec.rawPower(rule)},as=${flag(rule.enabled)}"
    }

    /** Month 1-12 (hm2mqtt's doc says 0-11; the battery echoed 11 for November). */
    fun time(t: java.time.LocalDateTime) = "cd=4,yy=${t.year},mm=${t.monthValue},rr=${t.dayOfMonth},hh=${t.hour},mn=${t.minute}"

    fun depthOfDischarge(percent: Int) = "cd=56,dod=$percent"
    fun chargeLimit(watts: Int) = "cd=16,cp=$watts"
    fun powerClass(watts: Int) = "cd=15,vs=$watts"
    fun backupPower(on: Boolean) = "cd=11,bc=${flag(on)}"
    fun led(on: Boolean) = "cd=59,led=${flag(on)}"
    fun bluetooth(on: Boolean) = "cd=55,adv=${flag(on)}"
    fun localApi(on: Boolean, port: Int) = "cd=30,api=${flag(on)},port=$port"
    fun surplusFeedIn(on: Boolean) = "cd=43,full_d=${flag(on)}"
    fun peakShaving(on: Boolean, watts: Int) = if (on) "cd=63,as=1,vv=$watts" else "cd=63,as=0"

    const val SELF_CONSUMPTION = 0
    const val MANUAL = 1
    const val AI = 5

    private fun flag(on: Boolean) = if (on) 1 else 0
}
