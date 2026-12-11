package dev.magnusv.venuslocal.core.device.change

import dev.magnusv.venuslocal.core.device.capability.FirmwareImage
import dev.magnusv.venuslocal.core.device.capability.ResetKind
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.core.model.WorkMode
import java.time.LocalDateTime
import kotlin.time.Duration

/**
 * Something the user asked a device to do. Changes are plain data, so any screen can show what is
 * in progress and describe the outcome, wherever the change was started.
 */
sealed interface Change {
    /** What the change affects. While waiting, a change is replaced by a newer one for the same subject. */
    val subject: ChangeSubject

    data class SelectMode(val mode: WorkMode) : Change {
        override val subject get() = ChangeSubject.Mode
    }

    data class SetToggle(val setting: SettingId, val on: Boolean) : Change {
        override val subject get() = ChangeSubject.Value(setting)
    }

    /** For number and choice settings. */
    data class SetNumber(val setting: SettingId, val value: Int) : Change {
        override val subject get() = ChangeSubject.Value(setting)
    }

    data class SaveRule(val rule: ScheduleRule) : Change {
        override val subject get() = ChangeSubject.Rule(rule.slot)
    }

    data class DeleteRule(val slot: Int) : Change {
        override val subject get() = ChangeSubject.Rule(slot)
    }

    /** [power] positive = discharge to the house, negative = charge from the grid. */
    data class StartTimedRun(val power: Power, val duration: Duration) : Change {
        override val subject get() = ChangeSubject.TimedRun
    }

    data object StopTimedRun : Change {
        override val subject get() = ChangeSubject.TimedRun
    }

    data class SetClock(val time: LocalDateTime) : Change {
        override val subject get() = ChangeSubject.Clock
    }

    data class Reset(val kind: ResetKind) : Change {
        override val subject get() = ChangeSubject.Reset
    }

    /** Holds the whole queue while it runs: nothing else may reach the battery meanwhile. */
    class InstallFirmware(val image: FirmwareImage) : Change {
        override val subject get() = ChangeSubject.Firmware
    }
}

sealed interface ChangeSubject {
    data object Mode : ChangeSubject
    data class Value(val setting: SettingId) : ChangeSubject
    data class Rule(val slot: Int) : ChangeSubject
    data object TimedRun : ChangeSubject
    data object Clock : ChangeSubject
    data object Reset : ChangeSubject
    data object Firmware : ChangeSubject
}

/** A waiting change was replaced by a newer one for the same subject before it ran. */
class ChangeSupersededException(val by: Change) : Exception("Replaced by $by")
