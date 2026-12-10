package dev.magnusv.venuslocal.server.hub.db

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** An event's values as stored: JSON text, null when there are none. */
internal object EventParams {
    private val serializer = MapSerializer(String.serializer(), String.serializer())

    fun encode(params: Map<String, String>): String? = params.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(serializer, it) }

    fun decode(text: String?): Map<String, String> = text?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
}
