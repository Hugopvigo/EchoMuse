package io.echomuse.app.service

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.ZonedDateTime

data class ScheduledNotice(
    val name: String,
    val prompt: String,
    val showHour: Int,
    val showMinute: Int,
    val durationMinutes: Int = 180,
    val days: Set<Int> = emptySet(),
    val lastSentDate: String = "",
)

/**
 * Pure Kotlin scheduled notice store & evaluator (no WebView).
 *
 * Persists up to [MAX_SCHEDULES] notices in `<filesDir>/notices.json` and evaluates
 * which notices are due (10 minutes before `showHour:showMinute`, up to 60 minutes after
 * `showHour:showMinute`, once per scheduled date).
 */
class NoticeScheduler(
    filesDir: File,
) {
    companion object {
        const val MAX_SCHEDULES = 8
        const val LEAD_MINUTES = 10L
        const val MAX_MISSED_MINUTES = 60L
        private const val FILE_NAME = "notices.json"
        private val NAME_REGEX = Regex("^[a-z0-9_-]{1,32}$")

        fun isValidName(name: String): Boolean = NAME_REGEX.matches(name)
    }

    private val lock = Any()
    private val storageFile = File(filesDir, FILE_NAME)
    private val schedules = LinkedHashMap<String, ScheduledNotice>()

    init {
        loadFromDisk()
    }

    fun add(notice: ScheduledNotice): ScheduledNotice = synchronized(lock) {
        require(isValidName(notice.name)) {
            "Notice name must match ^[a-z0-9_-]{1,32}$: '${notice.name}'"
        }
        val cleanPrompt = notice.prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "Notice prompt must not be blank" }
        require(notice.showHour in 0..23) { "showHour must be in 0..23" }
        require(notice.showMinute in 0..59) { "showMinute must be in 0..59" }
        require(notice.durationMinutes in 1..1440) { "durationMinutes must be in 1..1440" }
        require(notice.days.all { it in 1..7 }) { "days must use ISO DayOfWeek values 1..7" }

        val isUpdate = schedules.containsKey(notice.name)
        if (!isUpdate && schedules.size >= MAX_SCHEDULES) {
            throw IllegalStateException("Maximum of $MAX_SCHEDULES scheduled notices reached")
        }

        val normalized = notice.copy(
            prompt = cleanPrompt,
            lastSentDate = notice.lastSentDate.trim(),
        )
        schedules[normalized.name] = normalized
        saveToDisk()
        normalized
    }

    fun remove(name: String): Boolean = synchronized(lock) {
        val removed = schedules.remove(name) != null
        if (removed) {
            saveToDisk()
        }
        removed
    }

    fun list(): List<ScheduledNotice> = synchronized(lock) {
        schedules.values.toList()
    }

    /**
     * Marks [name] as sent for the scheduled date corresponding to [nowZoned] (or [dateIso]).
     */
    fun markSent(name: String, dateIso: String): Boolean = synchronized(lock) {
        val existing = schedules[name] ?: return false
        schedules[name] = existing.copy(lastSentDate = dateIso.trim())
        saveToDisk()
        true
    }

    fun markSent(name: String, nowZoned: ZonedDateTime): Boolean = synchronized(lock) {
        val existing = schedules[name] ?: return false
        val targetDate = dueTargetDate(existing, nowZoned) ?: nowZoned.toLocalDate().toString()
        schedules[name] = existing.copy(lastSentDate = targetDate)
        saveToDisk()
        true
    }

    /**
     * Returns all schedules currently due at [nowZoned].
     *
     * A schedule triggers [LEAD_MINUTES] (10 min) before `showHour:showMinute`, remains due
     * until [MAX_MISSED_MINUTES] (60 min) after `showHour:showMinute`, respects `days`
     * (ISO 1=Mon..7=Sun, empty = daily), and fires at most once per scheduled date.
     */
    fun dueNotices(nowZoned: ZonedDateTime): List<ScheduledNotice> = synchronized(lock) {
        schedules.values.filter { notice -> dueTargetDate(notice, nowZoned) != null }
    }

    private fun dueTargetDate(notice: ScheduledNotice, nowZoned: ZonedDateTime): String? {
        val baseDate = nowZoned.toLocalDate()
        // Check yesterday, today, and tomorrow to handle midnight wrap cleanly
        // (e.g., showTime 00:05 triggers at 23:55, or showTime 23:50 is still valid at 00:20).
        for (offsetDays in -1L..1L) {
            val targetDate = baseDate.plusDays(offsetDays)
            if (notice.days.isNotEmpty() && targetDate.dayOfWeek.value !in notice.days) {
                continue
            }
            val showAt = targetDate.atTime(notice.showHour, notice.showMinute).atZone(nowZoned.zone)
            val triggerAt = showAt.minusMinutes(LEAD_MINUTES)
            val deadlineAt = showAt.plusMinutes(MAX_MISSED_MINUTES)

            val notBeforeTrigger = !nowZoned.isBefore(triggerAt)
            val notAfterDeadline = !nowZoned.isAfter(deadlineAt)
            if (notBeforeTrigger && notAfterDeadline) {
                val targetIso = targetDate.toString()
                return if (notice.lastSentDate == targetIso) null else targetIso
            }
        }
        return null
    }

    private fun loadFromDisk() {
        if (!storageFile.isFile) return
        val raw = runCatching { storageFile.readText(Charsets.UTF_8) }.getOrNull() ?: return
        if (raw.isBlank()) return
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return
        schedules.clear()
        for (i in 0 until array.length()) {
            if (schedules.size >= MAX_SCHEDULES) break
            val obj = array.optJSONObject(i) ?: continue
            val notice = parseNotice(obj) ?: continue
            schedules[notice.name] = notice
        }
    }

    private fun saveToDisk() {
        val array = JSONArray()
        for (notice in schedules.values) {
            array.put(
                JSONObject()
                    .put("name", notice.name)
                    .put("prompt", notice.prompt)
                    .put("showHour", notice.showHour)
                    .put("showMinute", notice.showMinute)
                    .put("durationMinutes", notice.durationMinutes)
                    .put("days", JSONArray(notice.days.sorted()))
                    .put("lastSentDate", notice.lastSentDate),
            )
        }
        storageFile.parentFile?.mkdirs()
        val tmp = File(storageFile.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(array.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(array.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun parseNotice(obj: JSONObject): ScheduledNotice? {
        val name = obj.optString("name", "").trim()
        val prompt = obj.optString("prompt", "").trim()
        val showHour = obj.optInt("showHour", -1)
        val showMinute = obj.optInt("showMinute", -1)
        val durationMinutes = obj.optInt("durationMinutes", 180)
        if (!isValidName(name) || prompt.isEmpty()) return null
        if (showHour !in 0..23 || showMinute !in 0..59 || durationMinutes !in 1..1440) return null

        val daysArray = obj.optJSONArray("days")
        val days = LinkedHashSet<Int>()
        if (daysArray != null) {
            for (j in 0 until daysArray.length()) {
                val d = daysArray.optInt(j, -1)
                if (d in 1..7) days.add(d)
            }
        }
        return ScheduledNotice(
            name = name,
            prompt = prompt,
            showHour = showHour,
            showMinute = showMinute,
            durationMinutes = durationMinutes,
            days = days,
            lastSentDate = obj.optString("lastSentDate", "").trim(),
        )
    }
}
