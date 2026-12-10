package dev.magnusv.venuslocal.core.hubapi

/** Every hub API call as it finishes, for the app's live log. Off (null) unless the app sets it. */
object HubTraffic {
    /** [outcome] is `ok` or what went wrong; [body] is what was sent, if anything. */
    data class Call(val method: String, val path: String, val body: String?, val outcome: String, val millis: Long)

    @Volatile
    var tap: ((Call) -> Unit)? = null
}
