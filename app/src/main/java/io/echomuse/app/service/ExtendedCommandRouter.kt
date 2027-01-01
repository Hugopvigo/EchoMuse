package io.echomuse.app.service

import android.content.Context
import android.os.SystemClock
import io.echomuse.app.alarms.AlarmRinger
import io.echomuse.app.alarms.AlarmScheduler
import io.echomuse.app.audio.RadioStreamPlayer
import io.echomuse.app.calls.IncomingCallController
import io.echomuse.app.integrations.EchoMuseConfig
import io.echomuse.app.integrations.EventStore
import io.echomuse.app.integrations.HaMediaController
import io.echomuse.app.integrations.HomeAssistantClient
import io.echomuse.app.integrations.LocalScene
import io.echomuse.app.integrations.SceneRunner
import io.echomuse.app.ui.panels.CardButton
import io.echomuse.app.ui.panels.DisplayCard
import io.echomuse.app.ui.panels.LastCardStore
import io.github.muserooms.muse.protocol.Command
import io.github.muserooms.muse.protocol.CommandFailure
import io.github.muserooms.muse.protocol.JsonType
import io.github.muserooms.muse.protocol.Parameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Unified command router for alarms, incoming Muse calls, interactive cards,
 * Home Assistant, HA Media/Spotify, internet radio, events, and local scenes.
 */
internal class ExtendedCommandRouter(
    private val appContext: () -> Context?,
    private val haClient: () -> HomeAssistantClient?,
    private val haMedia: () -> HaMediaController?,
    private val eventStore: EventStore,
    private val sceneRunner: () -> SceneRunner?,
    private val configProvider: () -> EchoMuseConfig,
    private val focusController: FocusSessionController? = null,
    private val ownerGuard: () -> Boolean = { true },
) {
    private val _activeCardFlow = MutableStateFlow<DisplayCard?>(null)
    val activeCardFlow: StateFlow<DisplayCard?> = _activeCardFlow.asStateFlow()

    private data class DedupEntry(val atElapsedMs: Long, val response: String)
    private val recentIdempotent = LinkedHashMap<String, DedupEntry>()

    fun showLocalCard(card: DisplayCard) {
        LastCardStore.keep(card)
        _activeCardFlow.value = card
    }

    fun dismissActiveCard() {
        _activeCardFlow.value = null
    }

    fun onCardButtonClicked(cardId: String, buttonId: String) {
        val payload = JSONObject()
            .put("card_id", cardId)
            .put("button_id", buttonId)
        eventStore.emit("card.button_clicked", payload, requestForward = true)
    }

    fun buildMuseCommands(guard: suspend (String, JSONObject) -> JSONObject): List<Command> = listOf(
        Command(
            name = "alarm.set",
            description = "Set a local offline alarm on the Echo Show (HH:MM 24h), optionally repeating on days and with 20-minute sunrise glow.",
            required = mapOf("time" to Parameter(JsonType.STRING, "24-hour time HH:MM")),
            optional = mapOf(
                "days" to Parameter(JsonType.STRING, "Comma-separated weekdays (mon,tue,wed,thu,fri,sat,sun). Omit for one-shot."),
                "label" to Parameter(JsonType.STRING, "Short label up to 100 chars."),
                "sunrise" to Parameter(JsonType.BOOLEAN, "True to enable 20-minute progressive sunrise glow before ringing."),
            ),
        ) { params -> guard("alarm.set", params) },
        Command(
            name = "timer.set",
            description = "Start a local offline countdown timer in seconds (1 to 604800).",
            required = mapOf("seconds" to Parameter(JsonType.INTEGER, "Duration in seconds (1..604800).")),
            optional = mapOf("label" to Parameter(JsonType.STRING, "Short label.")),
        ) { params -> guard("timer.set", params) },
        Command(
            name = "alarm.list",
            description = "List all scheduled local alarms and timers and any currently ringing alarms.",
        ) { params -> guard("alarm.list", params) },
        Command(
            name = "alarm.delete",
            description = "Delete a scheduled alarm or timer by id.",
            required = mapOf("id" to Parameter(JsonType.STRING, "Alarm or timer ID.")),
        ) { params -> guard("alarm.delete", params) },
        Command(
            name = "alarm.stop",
            description = "Stop any currently ringing alarm or timer on the device.",
        ) { params -> guard("alarm.stop", params) },
        Command(
            name = "call.request",
            description = "Ring this Echo Show and display the reason so the user can choose to Answer or Decline. Microphone stays OFF until answered.",
            required = mapOf("reason" to Parameter(JsonType.STRING, "Short reason shown on screen (1..200 chars).")),
            optional = mapOf("video" to Parameter(JsonType.BOOLEAN, "True to request a video call.")),
        ) { params -> guard("call.request", params) },
        Command(
            name = "screen.show",
            description = "Display an interactive card on screen with title, text, optional HTTPS image URL, buttons JSON array, and ttl_s.",
            optional = mapOf(
                "title" to Parameter(JsonType.STRING, "Card title."),
                "text" to Parameter(JsonType.STRING, "Card body text."),
                "image" to Parameter(JsonType.STRING, "Optional HTTPS image URL."),
                "buttons" to Parameter(JsonType.STRING, "Optional JSON array of {id,label} button objects."),
                "ttl_s" to Parameter(JsonType.INTEGER, "How long to keep card in seconds (default 300, max 43200)."),
            ),
        ) { params -> guard("screen.show", params) },
        Command(
            name = "screen.clear",
            description = "Dismiss the current interactive card and clear the last standby card.",
        ) { params -> guard("screen.clear", params) },
        Command(
            name = "screen.status",
            description = "Return whether an interactive card is currently shown on screen.",
        ) { params -> guard("screen.status", params) },
        Command(
            name = "home.status",
            description = "Check Home Assistant connection status and whether local actions are enabled.",
        ) { params -> guard("home.status", params) },
        Command(
            name = "home.states",
            description = "Read a specific Home Assistant entity state (or summary if omitted).",
            optional = mapOf("entity_id" to Parameter(JsonType.STRING, "Exact entity_id like weather.forecast_home or light.desk.")),
        ) { params -> guard("home.states", params) },
        Command(
            name = "home.call",
            description = "Call a Home Assistant service on 1..20 explicit entity_ids (requires local opt-in).",
            required = mapOf(
                "domain" to Parameter(JsonType.STRING, "HA domain, e.g. light, switch, scene, climate."),
                "service" to Parameter(JsonType.STRING, "HA service, e.g. turn_on, turn_off, toggle."),
                "entity_id" to Parameter(JsonType.STRING, "Comma-separated explicit entity IDs."),
            ),
            optional = mapOf("data" to Parameter(JsonType.STRING, "Optional JSON object of extra service parameters.")),
        ) { params -> guard("home.call", params) },
        Command(
            name = "ha.media_play",
            description = "Play music, playlist, or Spotify URI via the configured Home Assistant media_player (Spotify / Music Assistant).",
            required = mapOf("content_id" to Parameter(JsonType.STRING, "Spotify URI, search query, or media URL.")),
            optional = mapOf(
                "content_type" to Parameter(JsonType.STRING, "Media content type (default: music)."),
                "entity_id" to Parameter(JsonType.STRING, "Optional media_player.* override."),
            ),
        ) { params -> guard("ha.media_play", params) },
        Command(
            name = "radio.play",
            description = "Play an internet radio stream directly on the Echo Show speaker by direct URL or station name query.",
            optional = mapOf(
                "url" to Parameter(JsonType.STRING, "Direct HTTP/HTTPS stream URL."),
                "query" to Parameter(JsonType.STRING, "Station name to search on Radio Browser."),
                "name" to Parameter(JsonType.STRING, "Display name for the station."),
            ),
        ) { params -> guard("radio.play", params) },
        Command(
            name = "radio.stop",
            description = "Stop local internet radio playback on the Echo Show.",
        ) { params -> guard("radio.stop", params) },
        Command(
            name = "events.list",
            description = "List recent local device and Home Assistant events.",
        ) { params -> guard("events.list", params) },
        Command(
            name = "automation.list",
            description = "List saved local offline automation scenes.",
        ) { params -> guard("automation.list", params) },
        Command(
            name = "automation.run",
            description = "Run a saved local scene by id.",
            required = mapOf("id" to Parameter(JsonType.STRING, "Scene id.")),
        ) { params -> guard("automation.run", params) },
        Command(
            name = "focus.start",
            description = "Start a Focus / Pomodoro block on the Echo Show screen with automatic call DND.",
            optional = mapOf(
                "minutes" to Parameter(JsonType.INTEGER, "Focus duration in minutes (default 25, max 180)."),
                "break_minutes" to Parameter(JsonType.INTEGER, "Break duration in minutes (default 5)."),
                "label" to Parameter(JsonType.STRING, "Optional task or focus goal label."),
            ),
        ) { params -> guard("focus.start", params) },
        Command(
            name = "focus.stop",
            description = "Stop the active Focus / Pomodoro session.",
        ) { params -> guard("focus.stop", params) },
        Command(
            name = "focus.status",
            description = "Get the current Focus / Pomodoro timer status.",
        ) { params -> guard("focus.status", params) },
    )

    suspend fun execute(name: String, params: JSONObject): JSONObject {
        if (!ownerGuard()) throw CommandFailure("unpaired", "unpaired")
        val ctx = appContext() ?: throw CommandFailure("unavailable", "device unavailable")
        val isIdempotentGuarded = name in IDEMPOTENCY_GUARDED_COMMANDS
        val dedupKey = if (isIdempotentGuarded) "$name|${params}" else null
        if (dedupKey != null) {
            val now = SystemClock.elapsedRealtime()
            val cached = synchronized(recentIdempotent) {
                recentIdempotent.entries.removeAll { (_, v) -> now - v.atElapsedMs > IDEMPOTENCY_WINDOW_MS }
                recentIdempotent[dedupKey]?.response
            }
            if (cached != null) {
                return JSONObject(cached).put("deduplicated", true)
            }
        }
        return try {
            val result = withTimeout(COMMAND_TIMEOUT_MS) {
                when (name) {
                "alarm.set" -> {
                    val time = params.optString("time", "").trim()
                    val days = parseCsv(params.optString("days", ""))
                    val label = params.optString("label", "")
                    val sunrise = params.optBoolean("sunrise", false)
                    val alarm = AlarmScheduler.setAlarm(ctx, time, days, label, sunrise)
                    alarm.describe(System.currentTimeMillis())
                        .put("exact", AlarmScheduler.canScheduleExact(ctx))
                }
                "timer.set" -> {
                    val seconds = params.optInt("seconds", -1)
                    val label = params.optString("label", "")
                    val timer = AlarmScheduler.setTimer(ctx, seconds, label)
                    timer.describe(System.currentTimeMillis())
                        .put("exact", AlarmScheduler.canScheduleExact(ctx))
                }
                "alarm.list" -> {
                    val now = System.currentTimeMillis()
                    val items = JSONArray().apply {
                        AlarmScheduler.all(ctx).forEach { put(it.describe(now)) }
                    }
                    val ringing = JSONArray().apply {
                        AlarmRinger.ringingFlow.value.forEach { put(it.describe(now)) }
                    }
                    JSONObject().put("alarms", items).put("ringing", ringing)
                }
                "alarm.delete" -> {
                    val id = params.optString("id", "").trim()
                    val deleted = AlarmScheduler.delete(ctx, id)
                    JSONObject().put("deleted", deleted).put("id", id)
                }
                "alarm.stop" -> {
                    val stopped = AlarmRinger.stop(ctx)
                    JSONObject().put("stopped", stopped)
                }
                "call.request" -> {
                    val reason = params.optString("reason", "")
                    val video = params.optBoolean("video", false)
                    IncomingCallController.request(ctx, reason, video)
                }
                "screen.show" -> {
                    val title = sanitizeDisplayText(params.optString("title", "")).trim().take(120)
                    val text = sanitizeDisplayText(params.optString("text", "")).trim().take(1000)
                    val image = params.optString("image", "").trim().takeIf { raw ->
                        raw.startsWith("https://", ignoreCase = true) && isSafePublicHttpUrl(raw, requireHttps = true)
                    }
                    val ttlSec = params.optInt("ttl_s", 300).coerceIn(5, 43_200)
                    val buttons = parseButtons(params.opt("buttons"))
                    val card = DisplayCard(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        text = text,
                        imageUrl = image,
                        buttons = buttons,
                        expiresAtElapsedMs = SystemClock.elapsedRealtime() + ttlSec * 1000L,
                    )
                    LastCardStore.keep(card)
                    _activeCardFlow.value = card
                    JSONObject()
                        .put("id", card.id)
                        .put("shown", true)
                        .put("ttl_s", ttlSec)
                }
                "screen.clear" -> {
                    _activeCardFlow.value = null
                    LastCardStore.clear()
                    JSONObject().put("cleared", true)
                }
                "screen.status" -> {
                    val now = SystemClock.elapsedRealtime()
                    val active = _activeCardFlow.value?.takeIf { it.expiresAtElapsedMs > now }
                    JSONObject()
                        .put("visible", active != null)
                        .put("card_id", active?.id ?: "")
                        .put("title", active?.title ?: "")
                }
                "home.status" -> {
                    val ha = haClient() ?: throw CommandFailure("unavailable", "Home Assistant client unavailable")
                    val cfg = configProvider()
                    val configured = cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()
                    val res = if (configured) {
                        runCatching { ha.status() }.getOrElse {
                            JSONObject().put("ok", false).put("error", "unreachable")
                        }
                    } else {
                        JSONObject().put("ok", false).put("error", "not configured")
                    }
                    res.put("configured", configured)
                        .put("ws_connected", ha.connectedFlow.value)
                        .put("actions_enabled", cfg.haActionsEnabled)
                }
                "home.states" -> {
                    val ha = haClient() ?: throw CommandFailure("unavailable", "Home Assistant not configured")
                    val entityId = params.optString("entity_id", "").takeIf { it.isNotBlank() }
                    if (entityId != null) {
                        ha.getStates(entityId)
                    } else {
                        val raw = ha.getStates(null)
                        val arr = raw.optJSONArray("states") ?: JSONArray()
                        val summary = JSONArray()
                        val cap = minOf(arr.length(), MAX_HOME_SUMMARY_ENTITIES)
                        for (i in 0 until cap) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val attrs = obj.optJSONObject("attributes")
                            summary.put(
                                JSONObject()
                                    .put("entity_id", obj.optString("entity_id"))
                                    .put("state", obj.optString("state"))
                                    .put("friendly_name", attrs?.optString("friendly_name").orEmpty()),
                            )
                        }
                        JSONObject()
                            .put("count", arr.length())
                            .put("truncated", arr.length() > cap)
                            .put("states", summary)
                    }
                }
                "home.call" -> {
                    val ha = haClient() ?: throw CommandFailure("unavailable", "Home Assistant not configured")
                    val domain = params.optString("domain", "")
                    val service = params.optString("service", "")
                    val entityId = params.optString("entity_id", "")
                    val dataRaw = params.opt("data")
                    val dataObj = when (dataRaw) {
                        is JSONObject -> dataRaw
                        is String -> dataRaw.trim().takeIf { it.isNotEmpty() }?.let { JSONObject(it) }
                        else -> null
                    }
                    ha.callService(domain, service, entityId, dataObj)
                }
                "ha.media_play" -> {
                    val media = haMedia() ?: throw CommandFailure("unavailable", "Home Assistant media unavailable")
                    val contentId = params.optString("content_id", "").trim()
                    val contentType = params.optString("content_type", "music").trim().ifEmpty { "music" }
                    val target = params.optString("entity_id", "").trim().takeIf { it.isNotEmpty() }
                    media.playMedia(contentId, contentType, target)
                }
                "radio.play" -> {
                    val directUrl = params.optString("url", "").trim()
                    val query = params.optString("query", "").trim()
                    val nameHint = params.optString("name", "").trim()
                    if (directUrl.isNotEmpty()) {
                        if (!isSafePublicHttpUrl(directUrl, requireHttps = false)) {
                            throw CommandFailure("invalid_params", "Blocked invalid or non-public radio stream URL")
                        }
                        RadioStreamPlayer.play(ctx, directUrl, nameHint.ifEmpty { "Radio" })
                        JSONObject()
                            .put("status", "playing")
                            .put("name", nameHint.ifEmpty { redactUrlForOutput(directUrl) })
                            .put("url", redactUrlForOutput(directUrl))
                    } else if (query.isNotEmpty()) {
                        val stations = RadioStreamPlayer.searchRadioBrowser(query, limit = 3)
                        val pick = stations.firstOrNull { isSafePublicHttpUrl(it.url, requireHttps = false) }
                            ?: throw CommandFailure("not_found", "No radio station found for '$query'")
                        RadioStreamPlayer.play(ctx, pick.url, pick.name)
                        JSONObject()
                            .put("status", "playing")
                            .put("name", pick.name)
                            .put("url", redactUrlForOutput(pick.url))
                    } else {
                        throw CommandFailure("invalid_params", "Provide either url or query")
                    }
                }
                "radio.stop" -> {
                    RadioStreamPlayer.stop()
                    JSONObject().put("stopped", true)
                }
                "events.list" -> {
                    val arr = JSONArray()
                    eventStore.list(30).forEach { ev ->
                        arr.put(
                            JSONObject()
                                .put("id", ev.id)
                                .put("type", ev.type)
                                .put("timestamp_ms", ev.timestampMs)
                                .put("payload", ev.payload)
                        )
                    }
                    JSONObject().put("events", arr)
                }
                "automation.list" -> {
                    val runner = sceneRunner() ?: throw CommandFailure("unavailable", "SceneRunner unavailable")
                    val arr = JSONArray()
                    runner.list().forEach { sc ->
                        arr.put(
                            JSONObject()
                                .put("id", sc.id)
                                .put("actions_count", sc.actions.size)
                                .put("trigger_event", sc.triggerEvent ?: "")
                                .put("trigger_time", sc.triggerTime ?: "")
                        )
                    }
                    JSONObject().put("scenes", arr)
                }
                "automation.run" -> {
                    val runner = sceneRunner() ?: throw CommandFailure("unavailable", "SceneRunner unavailable")
                    val id = params.optString("id", "").trim()
                    runner.run(id)
                }
                "focus.start" -> {
                    val fc = focusController ?: throw CommandFailure("unavailable", "Focus controller unavailable")
                    val mins = params.optInt("minutes", 25).coerceIn(1, 180)
                    val breakMins = params.optInt("break_minutes", 5).coerceIn(1, 60)
                    val label = sanitizeDisplayText(params.optString("label", "")).trim()
                    fc.startFocus(mins, breakMins, label)
                    fc.toStatusJson()
                }
                "focus.stop" -> {
                    val fc = focusController ?: throw CommandFailure("unavailable", "Focus controller unavailable")
                    fc.stop()
                    fc.toStatusJson()
                }
                "focus.status" -> {
                    val fc = focusController ?: throw CommandFailure("unavailable", "Focus controller unavailable")
                    fc.toStatusJson()
                }
                else -> throw CommandFailure("unsupported", "unknown extended command: $name")
                }
            }
            if (dedupKey != null) {
                synchronized(recentIdempotent) {
                    if (recentIdempotent.size >= 32) {
                        recentIdempotent.remove(recentIdempotent.keys.first())
                    }
                    recentIdempotent[dedupKey] = DedupEntry(SystemClock.elapsedRealtime(), result.toString())
                }
            }
            result
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            throw CommandFailure("timeout", "command timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: CommandFailure) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw CommandFailure("invalid_params", sanitizeErrorMessage(e.message, "invalid parameters"))
        } catch (e: IllegalStateException) {
            throw CommandFailure("rejected", sanitizeErrorMessage(e.message, "action rejected"))
        } catch (e: SecurityException) {
            throw CommandFailure("forbidden", sanitizeErrorMessage(e.message, "action forbidden"))
        } catch (_: Exception) {
            throw CommandFailure("failed", "command execution failed")
        }
    }

    private fun redactUrlForOutput(rawUrl: String): String = runCatching {
        val uri = java.net.URI(rawUrl)
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        "${uri.scheme}://${uri.host}$portPart${uri.rawPath.orEmpty()}"
    }.getOrDefault("")

    private fun sanitizeErrorMessage(raw: String?, fallback: String): String {
        val msg = raw?.trim().orEmpty()
        if (msg.isEmpty() || msg.contains("://") || msg.contains("Bearer", ignoreCase = true)) {
            return fallback
        }
        return msg.take(160)
    }

    private fun isSafePublicHttpUrl(rawUrl: String, requireHttps: Boolean): Boolean {
        val uri = runCatching { java.net.URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (requireHttps && scheme != "https") return false
        if (!requireHttps && scheme != "http" && scheme != "https") return false
        if (uri.rawUserInfo != null || uri.userInfo != null) return false
        val rawHost = uri.host?.lowercase() ?: return false
        val host = rawHost.removePrefix("[").removeSuffix("]")
        if (host.isBlank() || host == "localhost" || host == "::1" || host.endsWith(".local")) return false
        if (isPrivateOrSpecialHostLiteral(host)) return false
        val addresses = runCatching { java.net.InetAddress.getAllByName(host) }.getOrNull() ?: return false
        if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
            return false
        }
        return true
    }

    private companion object {
        const val COMMAND_TIMEOUT_MS = 20_000L
        const val IDEMPOTENCY_WINDOW_MS = 5_000L
        const val MAX_HOME_SUMMARY_ENTITIES = 100
        val IDEMPOTENCY_GUARDED_COMMANDS = setOf("alarm.set", "timer.set", "call.request")
    }

    private fun isPrivateOrSpecialHostLiteral(host: String): Boolean {
        if (host.startsWith("0.") || host == "0.0.0.0" ||
            host.startsWith("127.") ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host.startsWith("169.254.") ||
            host.startsWith("fc") || host.startsWith("fd") ||
            host.startsWith("fe80:") || host.startsWith("::ffff:")
        ) {
            return true
        }
        val parts = host.split('.')
        if (parts.size == 4) {
            val a = parts[0].toIntOrNull()
            val b = parts[1].toIntOrNull()
            if (a == 172 && b != null && b in 16..31) return true
            if (a == 100 && b != null && b in 64..127) return true
        }
        return false
    }

    private fun isPublicAddress(addr: java.net.InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return false
        }
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0 || b0 == 127 || b0 == 10) return false
            if (b0 == 100 && b1 in 64..127) return false
            if (b0 == 172 && b1 in 16..31) return false
            if (b0 == 192 && b1 == 168) return false
            if (b0 == 169 && b1 == 254) return false
        } else if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return false // fc00::/7 ULA
        }
        return true
    }

    private fun parseCsv(raw: String): List<String> =
        raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    private fun parseButtons(raw: Any?): List<CardButton> {
        val array = when (raw) {
            is JSONArray -> raw
            is String -> raw.trim().takeIf { it.startsWith("[") }?.let { runCatching { JSONArray(it) }.getOrNull() }
            else -> null
        } ?: return emptyList()
        val list = ArrayList<CardButton>(minOf(array.length(), 4))
        for (i in 0 until minOf(array.length(), 4)) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val label = obj.optString("label", "").trim()
            if (id.isNotEmpty() && label.isNotEmpty()) {
                list.add(CardButton(id, label))
            }
        }
        return list
    }
}
