package dev.magnusv.venuslocal.feature.mode

import dev.magnusv.venuslocal.core.designsystem.format.wattsLabel
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

internal fun ScheduleRule.timeText() = "${start.format(timeFormat)} – ${end.format(timeFormat)}"

/** Days of the week in the order the user's locale expects (Monday-first in most of Europe). */
internal fun localeWeek(locale: Locale = Locale.getDefault()): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return (0 until 7).map { first.plus(it.toLong()) }
}

internal fun DayOfWeek.short(locale: Locale = Locale.getDefault()) = getDisplayName(TextStyle.SHORT, locale)

@Composable
internal fun daysText(days: Set<DayOfWeek>): String = when (days) {
    DayOfWeek.entries.toSet() -> stringResource(R.string.rule_every_day)
    setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY) -> stringResource(R.string.rule_weekdays)
    setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> stringResource(R.string.rule_weekends)
    else -> localeWeek().filter { it in days }.joinToString(", ") { it.short() }
}

@Composable
internal fun ScheduleAction.label(): String = stringResource(
    when (this) {
        ScheduleAction.Charge -> R.string.rule_charge
        ScheduleAction.Discharge -> R.string.rule_discharge
        ScheduleAction.SelfConsumption -> R.string.rule_self
    },
)

@Composable
internal fun ScheduleRule.summary(): String = buildString {
    append(action.label())
    if (action != ScheduleAction.SelfConsumption) append(" ").append(wattsLabel(power.watts))
    append(" · ")
    append(daysText(days))
}
