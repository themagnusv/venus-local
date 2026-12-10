package dev.magnusv.venuslocal.core.device.link

sealed interface ConfigLinkState {
    /** Nobody needs the config channel right now. */
    data object Idle : ConfigLinkState
    data object Connecting : ConfigLinkState
    data object Ready : ConfigLinkState
    data class Unavailable(val reason: LinkProblem) : ConfigLinkState
}

enum class LinkProblem {
    /** The app lacks the runtime permission; the UI should ask for it. */
    PermissionMissing,
    /** The phone's radio is switched off. */
    RadioOff,
    /** Nothing answered at the known address. */
    NotFound,
    /** Device found but the connection broke or timed out. */
    ConnectionFailed,
}

class LinkException(val problem: LinkProblem, message: String? = null, cause: Throwable? = null) :
    Exception(message ?: problem.name, cause)
