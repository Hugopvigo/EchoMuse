package io.echomuse.app.integrations

import org.json.JSONArray
import org.json.JSONObject
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicLong

data class DeviceEvent(
    val id: String,
    val type: String,
    val payload: JSONObject,
    val timestampMs: Long,
    val forwarded: Boolean = false,
)

class EventStore(
    private val maxEvents: Int = 200,
    private val dedupWindowMs: Long = 2_000L,
    private val forwardMinIntervalMs: Long = 5_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val seq = AtomicLong(0L)
    private val events = ArrayDeque<DeviceEvent>()
    private val pendingForwardIds = ArrayDeque<String>()
    private val lastSeenByKey = HashMap<String, Long>()
    private var lastForwardMs: Long? = null
    @Volatile var onForwardRequested: (() -> Unit)? = null

    fun emit(type: String, payload: JSONObject, requestForward: Boolean = false): DeviceEvent? = synchronized(lock) {
        val cleanType = type.trim()
        if (cleanType.isEmpty()) return null
        val now = clockMs()
        val key = "$cleanType|${canonicalize(payload)}"
        val previous = lastSeenByKey[key]
        if (previous != null && (now - previous) in 0 until dedupWindowMs) {
            return null
        }
        lastSeenByKey[key] = now
        if (lastSeenByKey.size > maxEvents * 2) {
            lastSeenByKey.entries.removeAll { (_, ts) -> (now - ts) >= dedupWindowMs || (now - ts) < 0 }
        }
        val copyPayload = JSONObject(payload.toString())
        val event = DeviceEvent(
            id = "evt-${seq.incrementAndGet()}",
            type = cleanType,
            payload = copyPayload,
            timestampMs = now,
            forwarded = false,
        )
        events.addLast(event)
        while (events.size > maxEvents) {
            val evicted = events.removeFirst()
            pendingForwardIds.remove(evicted.id)
        }
        if (requestForward) {
            pendingForwardIds.addLast(event.id)
            while (pendingForwardIds.size > maxEvents) {
                pendingForwardIds.removeFirst()
            }
            onForwardRequested?.invoke()
        }
        event
    }

    fun list(limit: Int = 50): List<DeviceEvent> = synchronized(lock) {
        if (limit <= 0) return emptyList()
        val capped = minOf(limit, events.size)
        val result = ArrayList<DeviceEvent>(capped)
        var i = events.size - 1
        while (i >= 0 && result.size < capped) {
            result.add(events[i])
            i--
        }
        result
    }

    fun nextToForward(): DeviceEvent? = synchronized(lock) {
        val now = clockMs()
        val last = lastForwardMs
        if (last != null && (now - last) in 0 until forwardMinIntervalMs) {
            return null
        }
        while (pendingForwardIds.isNotEmpty()) {
            val id = pendingForwardIds.first()
            val match = events.firstOrNull { it.id == id }
            if (match == null || match.forwarded) {
                pendingForwardIds.removeFirst()
                continue
            }
            return match
        }
        null
    }

    fun markForwarded(id: String) = synchronized(lock) {
        val index = events.indexOfFirst { it.id == id }
        if (index >= 0) {
            val existing = events[index]
            if (!existing.forwarded) {
                events[index] = existing.copy(forwarded = true)
            }
        }
        pendingForwardIds.remove(id)
        lastForwardMs = clockMs()
    }

    fun clear() = synchronized(lock) {
        events.clear()
        pendingForwardIds.clear()
        lastSeenByKey.clear()
        lastForwardMs = null
    }

    private fun canonicalize(value: Any?): String = when (value) {
        is JSONObject -> {
            val sorted = TreeMap<String, String>()
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                sorted[key] = canonicalize(value.opt(key))
            }
            sorted.entries.joinToString(",", "{", "}") { (k, v) -> "$k:$v" }
        }
        is JSONArray -> {
            val items = ArrayList<String>(value.length())
            for (i in 0 until value.length()) {
                items.add(canonicalize(value.opt(i)))
            }
            items.joinToString(",", "[", "]")
        }
        null -> "null"
        else -> value.toString()
    }
}
