package io.echomuse.app.alarms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.util.TimeZone
import java.util.UUID

/**
 * Offline alarm and timer scheduler backed by [AlarmManager] and private [android.content.SharedPreferences].
 * Wall-clock alarms use [AlarmManager.setAlarmClock]; countdown timers use
 * [AlarmManager.setExactAndAllowWhileIdle], both falling back gracefully if exact-alarm access is absent.
 */
object AlarmScheduler {
    const val MAX_ALARMS = 50
    const val MAX_TIMER_S = 7 * 86_400
    const val SNOOZE_MS = 9 * 60_000L
    const val ACTION_ALARM_FIRE = "io.echomuse.app.ACTION_ALARM_FIRE"
    const val EXTRA_ALARM_ID = "alarm_id"

    private const val TAG = "AlarmScheduler"
    private const val PREFS_NAME = "echomuse_alarms"
    private const val KEY_ALARMS = "alarms_json"
    private const val MAX_LABEL_LEN = 100
    /** Short delay after reboot/clock change because Android 15 restricts sound start from boot broadcasts. */
    private const val SOON_MS = 2_000L

    private val lock = Any()
    private val _alarmsFlow = MutableStateFlow<List<Alarm>>(emptyList())
    val alarmsFlow: StateFlow<List<Alarm>> = _alarmsFlow.asStateFlow()

    @Volatile var onAlarmMissed: (Alarm) -> Unit = {}
    @Volatile var onAlarmTriggered: (Context, Alarm) -> Unit = { ctx, alarm -> AlarmRinger.ring(ctx, alarm) }
    @Volatile internal var clockMs: () -> Long = { System.currentTimeMillis() }
    @Volatile internal var elapsedMs: () -> Long = { SystemClock.elapsedRealtime() }

    fun init(context: Context) {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            _alarmsFlow.value = readAllLocked(app)
        }
        restore(app)
    }

    fun all(context: Context): List<Alarm> {
        val app = context.applicationContext ?: context
        return synchronized(lock) { readAllLocked(app) }
    }

    fun next(context: Context): Alarm? = all(context).firstOrNull { it.enabled }

    fun setAlarm(
        context: Context,
        time: String,
        days: List<String>,
        label: String,
        sunrise: Boolean = false,
    ): Alarm {
        val app = context.applicationContext ?: context
        val (hour, minute) = AlarmTimes.parseTime(time)
        val parsedDays = AlarmTimes.parseDays(days)
        val cleanLabel = validateLabel(label)
        val zone = TimeZone.getDefault()
        val at = AlarmTimes.nextOccurrence(hour, minute, parsedDays, clockMs(), zone)
        val alarm = Alarm(
            id = UUID.randomUUID().toString(),
            label = cleanLabel,
            hour = hour,
            minute = minute,
            days = parsedDays,
            at = at,
            meant = at,
            zone = zone.id,
            sunrise = sunrise,
        )
        return add(app, alarm, snoozed = false)
    }

    fun setTimer(context: Context, seconds: Int, label: String): Alarm {
        val app = context.applicationContext ?: context
        require(seconds in 1..MAX_TIMER_S) { "seconds must be 1..$MAX_TIMER_S" }
        val cleanLabel = validateLabel(label)
        return add(app, createOneShot(app, cleanLabel, seconds * 1000L), snoozed = false)
    }

    fun delete(context: Context, id: String): Boolean {
        val app = context.applicationContext ?: context
        val removed = synchronized(lock) {
            val current = readAllLocked(app)
            val target = current.firstOrNull { it.id == id } ?: return false
            writeAllLocked(app, current.filterNot { it.id == id })
            target
        }
        cancelAlarmIntent(app, removed.id)
        return true
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean): Alarm? {
        val app = context.applicationContext ?: context
        val updated = synchronized(lock) {
            val current = readAllLocked(app)
            val target = current.firstOrNull { it.id == id } ?: return null
            val next = if (!enabled) {
                target.copy(enabled = false)
            } else if (!target.isTimer && target.hour != null) {
                val zone = TimeZone.getDefault()
                val nextAt = AlarmTimes.nextOccurrence(target.hour, target.minute, target.days, clockMs(), zone)
                target.copy(enabled = true, at = nextAt, meant = nextAt, zone = zone.id)
            } else {
                target.copy(enabled = true)
            }
            writeAllLocked(app, current.map { if (it.id == id) next else it })
            next
        }
        if (enabled) {
            schedulePlatformAlarm(app, updated, updated.at)
        } else {
            cancelAlarmIntent(app, updated.id)
        }
        return updated
    }

    fun snooze(context: Context, alarms: List<Alarm>) {
        val app = context.applicationContext ?: context
        alarms.forEach { alarm ->
            add(app, createOneShot(app, alarm.label, SNOOZE_MS), snoozed = true)
        }
    }

    fun fired(context: Context, id: String) {
        val app = context.applicationContext ?: context
        var toTrigger: Alarm? = null
        var toMiss: Alarm? = null

        synchronized(lock) {
            val alarm = readAllLocked(app).firstOrNull { it.id == id } ?: return
            if (!alarm.enabled) return
            when (val outcome = evaluateLocked(app, alarm)) {
                is EvalResult.Missed -> {
                    settleLocked(app, outcome.alarm)
                    toMiss = outcome.alarm
                }
                is EvalResult.Ring -> {
                    settleLocked(app, outcome.alarm)
                    toTrigger = outcome.alarm
                }
                is EvalResult.Reschedule -> {
                    updateAndScheduleLocked(app, alarm, outcome.alarm)
                }
            }
        }

        toMiss?.let { onAlarmMissed(it) }
        toTrigger?.let { onAlarmTriggered(app, it) }
    }

    fun restore(context: Context) {
        val app = context.applicationContext ?: context
        val missedAlarms = mutableListOf<Alarm>()

        synchronized(lock) {
            val snapshot = readAllLocked(app)
            for (alarm in snapshot) {
                if (!alarm.enabled) {
                    cancelAlarmIntent(app, alarm.id)
                    continue
                }
                when (val outcome = evaluateLocked(app, alarm)) {
                    is EvalResult.Missed -> {
                        settleLocked(app, outcome.alarm)
                        missedAlarms.add(outcome.alarm)
                    }
                    is EvalResult.Ring -> {
                        // Re-arm slightly in the future rather than starting audio directly from boot/time broadcasts.
                        schedulePlatformAlarm(app, outcome.alarm, clockMs() + SOON_MS)
                    }
                    is EvalResult.Reschedule -> {
                        updateAndScheduleLocked(app, alarm, outcome.alarm)
                    }
                }
            }
            _alarmsFlow.value = readAllLocked(app)
        }

        missedAlarms.forEach { onAlarmMissed(it) }
    }

    fun canScheduleExact(context: Context): Boolean {
        val am = alarmManager(context) ?: return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
    }

    private sealed class EvalResult {
        data class Ring(val alarm: Alarm) : EvalResult()
        data class Missed(val alarm: Alarm) : EvalResult()
        data class Reschedule(val alarm: Alarm) : EvalResult()
    }

    private fun evaluateLocked(app: Context, alarm: Alarm): EvalResult {
        val now = clockMs()
        if (alarm.isTimer) {
            val adjustedAt = if (alarm.boot == bootCount(app) && alarm.elapsedAt > 0L) {
                now + (alarm.elapsedAt - elapsedMs())
            } else {
                alarm.at
            }
            val moved = alarm.copy(at = adjustedAt, meant = adjustedAt)
            return when (AlarmTimes.dueStatus(adjustedAt, adjustedAt, now)) {
                AlarmTimes.Due.MISSED -> EvalResult.Missed(moved)
                AlarmTimes.Due.RING -> EvalResult.Ring(moved)
                AlarmTimes.Due.WAIT -> EvalResult.Reschedule(moved)
            }
        }
        return when (AlarmTimes.dueStatus(alarm.at, alarm.meant, now)) {
            AlarmTimes.Due.MISSED -> EvalResult.Missed(alarm.copy(at = alarm.meant))
            AlarmTimes.Due.RING -> EvalResult.Ring(alarm)
            AlarmTimes.Due.WAIT -> {
                val zone = TimeZone.getDefault()
                val nextAt = AlarmTimes.nextOccurrence(alarm.hour!!, alarm.minute, alarm.days, now, zone)
                val updated = if (zone.id == alarm.zone) {
                    alarm.copy(at = nextAt)
                } else {
                    alarm.copy(at = nextAt, meant = nextAt, zone = zone.id)
                }
                EvalResult.Reschedule(updated)
            }
        }
    }

    private fun updateAndScheduleLocked(app: Context, before: Alarm, after: Alarm) {
        if (after != before) {
            val updated = readAllLocked(app).map { if (it.id == after.id) after else it }
            writeAllLocked(app, updated)
        }
        schedulePlatformAlarm(app, after, after.at)
    }

    private fun settleLocked(app: Context, alarm: Alarm) {
        cancelAlarmIntent(app, alarm.id)
        val remaining = readAllLocked(app).filterNot { it.id == alarm.id }
        if (alarm.isTimer || alarm.days.isEmpty()) {
            writeAllLocked(app, remaining)
            return
        }
        val zone = TimeZone.getDefault()
        val nextAt = AlarmTimes.nextOccurrence(alarm.hour!!, alarm.minute, alarm.days, clockMs(), zone)
        val nextAlarm = alarm.copy(at = nextAt, meant = nextAt, zone = zone.id)
        writeAllLocked(app, remaining + nextAlarm)
        schedulePlatformAlarm(app, nextAlarm, nextAt)
    }

    private fun add(app: Context, alarm: Alarm, snoozed: Boolean): Alarm {
        synchronized(lock) {
            val current = readAllLocked(app)
            require(snoozed || current.size < MAX_ALARMS) { "at most $MAX_ALARMS alarms and timers" }
            writeAllLocked(app, current + alarm)
        }
        schedulePlatformAlarm(app, alarm, alarm.at)
        return alarm
    }

    private fun createOneShot(app: Context, label: String, inMs: Long): Alarm {
        val targetAt = clockMs() + inMs
        return Alarm(
            id = UUID.randomUUID().toString(),
            label = label,
            hour = null,
            minute = 0,
            days = emptySet(),
            at = targetAt,
            elapsedAt = elapsedMs() + inMs,
            boot = bootCount(app),
            meant = targetAt,
            sunrise = false,
        )
    }

    private fun validateLabel(label: String): String {
        require(label.length <= MAX_LABEL_LEN) { "label must be $MAX_LABEL_LEN characters or less" }
        return label.trim()
    }

    private fun readAllLocked(app: Context): List<Alarm> = try {
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs?.getString(KEY_ALARMS, "[]") ?: "[]"
        val array = JSONArray(raw)
        (0 until array.length()).map { Alarm.fromJson(array.getJSONObject(it)) }.sortedBy { it.at }
    } catch (e: Exception) {
        Log.w(TAG, "Failed reading alarms: ${e.javaClass.simpleName}")
        emptyList()
    }

    private fun writeAllLocked(app: Context, alarms: List<Alarm>) {
        val sorted = alarms.sortedBy { it.at }
        val array = JSONArray().apply { sorted.forEach { put(it.toJson()) } }
        val committed = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ALARMS, array.toString())
            .commit()
        check(committed) { "could not persist alarms" }
        _alarmsFlow.value = sorted
    }

    private fun bootCount(app: Context): Int = try {
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)
    } catch (_: Exception) {
        0
    }

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    private fun fireIntent(app: Context, id: String): PendingIntent {
        val intent = Intent(app, AlarmReceiver::class.java)
            .setAction(ACTION_ALARM_FIRE)
            .setData(Uri.parse("alarm:$id"))
            .putExtra(EXTRA_ALARM_ID, id)
        return PendingIntent.getBroadcast(
            app,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun showIntent(app: Context): PendingIntent? {
        val launch = app.packageManager?.getLaunchIntentForPackage(app.packageName) ?: return null
        return PendingIntent.getActivity(
            app,
            0,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelAlarmIntent(app: Context, id: String) {
        alarmManager(app)?.cancel(fireIntent(app, id))
    }

    private fun schedulePlatformAlarm(app: Context, alarm: Alarm, atMs: Long) {
        val am = alarmManager(app) ?: return
        val operation = fireIntent(app, alarm.id)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (exact) {
                if (alarm.isTimer) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, operation)
                } else {
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(atMs, showIntent(app)), operation)
                }
                return
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Exact alarm denied, falling back: ${e.message}")
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, operation)
    }
}
