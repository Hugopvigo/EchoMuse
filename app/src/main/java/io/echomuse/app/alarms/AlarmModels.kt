package io.echomuse.app.alarms

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** An alarm for a time of day, or with [hour] null a one-shot countdown (a timer or snooze). */
data class Alarm(
    val id: String,
    val label: String,
    val hour: Int?,
    val minute: Int,
    val days: Set<Int>,
    /** Epoch ms when it is scheduled to ring next. */
    val at: Long,
    /** Elapsed-realtime target and boot count for clock-independent timers. */
    val elapsedAt: Long = 0L,
    val boot: Int = 0,
    /** Wall-clock instant the alarm was originally meant for, in [zone]. */
    val meant: Long = at,
    val zone: String = "",
    /** Gradually ramps screen warmth/brightness during the 20 minutes before firing. */
    val sunrise: Boolean = false,
    /** Whether the alarm is currently armed in AlarmManager. */
    val enabled: Boolean = true,
) {
    val isTimer: Boolean get() = hour == null

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("hour", hour ?: JSONObject.NULL)
        .put("minute", minute)
        .put("days", JSONArray(days.sorted()))
        .put("at", at)
        .put("elapsed_at", elapsedAt)
        .put("boot", boot)
        .put("meant", meant)
        .put("zone", zone)
        .put("sunrise", sunrise)
        .put("enabled", enabled)

    fun describe(nowMs: Long): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("kind", if (isTimer) "timer" else "alarm")
        .put("enabled", enabled)
        .apply {
            if (hour != null) {
                put("time", String.format(Locale.ROOT, "%02d:%02d", hour, minute))
                put("days", JSONArray(AlarmTimes.dayNames(days)))
                put("sunrise", sunrise)
            }
            put("rings_at", formatIso(at))
            put("rings_in_s", (at - nowMs).coerceAtLeast(0L) / 1000L)
        }

    companion object {
        internal fun formatIso(atMs: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZZZZZ", Locale.ROOT).format(Date(atMs))

        fun fromJson(json: JSONObject): Alarm {
            val daysArray = json.optJSONArray("days")
            val days = if (daysArray != null) {
                (0 until daysArray.length()).map { daysArray.getInt(it) }.toSet()
            } else {
                emptySet()
            }
            val at = json.getLong("at")
            return Alarm(
                id = json.getString("id"),
                label = json.optString("label", ""),
                hour = if (json.isNull("hour")) null else json.getInt("hour"),
                minute = json.getInt("minute"),
                days = days,
                at = at,
                elapsedAt = json.optLong("elapsed_at", 0L),
                boot = json.optInt("boot", 0),
                meant = json.optLong("meant", at),
                zone = json.optString("zone", ""),
                sunrise = json.optBoolean("sunrise", false),
                enabled = json.optBoolean("enabled", true),
            )
        }
    }
}

object AlarmTimes {
    enum class Due { WAIT, RING, MISSED }

    const val MISSED_WINDOW_MS = 10 * 60_000L
    const val SUNRISE_WINDOW_MS = 20 * 60_000L

    private val TIME_REGEX = Regex("^([01]\\d|2[0-3]):([0-5]\\d)$")

    private val DAY_ORDER: List<Pair<String, Int>> = listOf(
        "mon" to Calendar.MONDAY,
        "tue" to Calendar.TUESDAY,
        "wed" to Calendar.WEDNESDAY,
        "thu" to Calendar.THURSDAY,
        "fri" to Calendar.FRIDAY,
        "sat" to Calendar.SATURDAY,
        "sun" to Calendar.SUNDAY,
    )

    private val DAY_NAME_TO_CALENDAR: Map<String, Int> = DAY_ORDER.toMap()

    /** Strictly parses a 24-hour `HH:MM` string. */
    fun parseTime(raw: String): Pair<Int, Int> {
        val match = TIME_REGEX.matchEntire(raw)
            ?: throw IllegalArgumentException("time must be strict 24h HH:MM")
        return match.groupValues[1].toInt() to match.groupValues[2].toInt()
    }

    /** Parses weekday tokens (`mon`..`sun`) into [Calendar] weekday constants. */
    fun parseDays(raw: List<String>): Set<Int> {
        val result = mutableSetOf<Int>()
        for (item in raw) {
            val key = item.trim().lowercase(Locale.ROOT)
            val day = DAY_NAME_TO_CALENDAR[key]
                ?: throw IllegalArgumentException("unknown day: $item")
            result.add(day)
        }
        return result
    }

    /** Converts [Calendar] weekday constants back to canonical `mon`..`sun` order. */
    fun dayNames(days: Set<Int>): List<String> =
        DAY_ORDER.mapNotNull { (name, calDay) -> if (calDay in days) name else null }

    /**
     * Computes the next wall-clock occurrence strictly after [nowMs] in [zone],
     * preserving local hour/minute across DST transitions.
     */
    fun nextOccurrence(hour: Int, minute: Int, days: Set<Int>, nowMs: Long, zone: TimeZone): Long {
        require(hour in 0..23) { "hour must be 0..23" }
        require(minute in 0..59) { "minute must be 0..59" }
        require(days.all { it in Calendar.SUNDAY..Calendar.SATURDAY }) { "invalid calendar day" }

        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = nowMs
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        if (cal.timeInMillis <= nowMs) {
            advanceOneDay(cal, hour, minute)
        }
        if (days.isNotEmpty()) {
            var guard = 0
            while (cal.get(Calendar.DAY_OF_WEEK) !in days && guard < 8) {
                advanceOneDay(cal, hour, minute)
                guard++
            }
        }
        return cal.timeInMillis
    }

    private fun advanceOneDay(cal: Calendar, hour: Int, minute: Int) {
        cal.add(Calendar.DAY_OF_MONTH, 1)
        // Re-apply wall-clock fields so a DST spring-forward gap does not shift subsequent days.
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
    }

    /**
     * Evaluates whether an alarm due at [meantMs] (currently scheduled at [atMs]) should
     * wait, ring (within [MISSED_WINDOW_MS] late), or be marked missed.
     */
    fun dueStatus(atMs: Long, meantMs: Long, nowMs: Long): Due {
        val targetMs = if (meantMs > 0L) meantMs else atMs
        if (nowMs < targetMs) return Due.WAIT
        val lateMs = nowMs - targetMs
        return if (lateMs <= MISSED_WINDOW_MS) Due.RING else Due.MISSED
    }

    /**
     * Returns `0f` if no upcoming sunrise alarm is within [SUNRISE_WINDOW_MS] of [nowMs],
     * otherwise smoothly interpolates `0f..1f` as [nowMs] approaches the earliest one.
     */
    fun sunriseProgress(alarms: List<Alarm>, nowMs: Long): Float {
        val earliest = alarms
            .asSequence()
            .filter { it.enabled && it.sunrise && !it.isTimer && it.at >= nowMs }
            .minByOrNull { it.at }
            ?: return 0f
        val remainingMs = earliest.at - nowMs
        if (remainingMs > SUNRISE_WINDOW_MS) return 0f
        return (1f - remainingMs.toFloat() / SUNRISE_WINDOW_MS.toFloat()).coerceIn(0f, 1f)
    }
}
