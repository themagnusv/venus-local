package dev.magnusv.venuslocal.core.hubapi

import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import java.time.DayOfWeek
import java.time.LocalTime

// Model <-> API v2, shared by the server that answers and the app that asks.

fun ScheduleRule.toDto() = RuleDto(
    slot = slot,
    start = start.toString(),
    end = end.toString(),
    days = days.sorted().map { it.name },
    action = action.name,
    powerW = power.watts,
    enabled = enabled,
)

/** The rule for [slot]; fails on times, days or actions that don't parse. */
fun RuleDto.toRule(slot: Int = this.slot) = ScheduleRule(
    slot = slot,
    start = LocalTime.parse(start),
    end = LocalTime.parse(end),
    days = days.map { DayOfWeek.valueOf(it.uppercase()) }.toSet(),
    action = ScheduleAction.entries.firstOrNull { it.name.equals(action, ignoreCase = true) }
        ?: throw IllegalArgumentException("action: one of ${ScheduleAction.entries.joinToString()}"),
    power = Power(powerW),
    enabled = enabled,
)
