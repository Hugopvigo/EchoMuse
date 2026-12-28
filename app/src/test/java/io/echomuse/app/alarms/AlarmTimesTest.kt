package io.echomuse.app.alarms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AlarmTimesTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val madrid = TimeZone.getTimeZone("Europe/Madrid")

    private fun instant(zone: TimeZone, year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long {
        return Calendar.getInstance(zone).apply {
            clear()
            set(year, month - 1, day, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test fun parseTimeAcceptsStrict24HourFormat() {
        assertEquals(0 to 0, AlarmTimes.parseTime("00:00"))
        assertEquals(7 to 5, AlarmTimes.parseTime("07:05"))
        assertEquals(23 to 59, AlarmTimes.parseTime("23:59"))
    }

    @Test fun parseTimeRejectsInvalidFormats() {
        val invalid = listOf("", "7:05", "24:00", "12:60", "-1:00", "07:05 ", " 07:05", "07:05:00", "ab:cd")
        for (raw in invalid) {
            val threw = try {
                AlarmTimes.parseTime(raw)
                false
            } catch (_: IllegalArgumentException) {
                true
            }
            assertTrue("Expected IllegalArgumentException for '$raw'", threw)
        }
    }

    @Test fun parseDaysAndDayNamesRoundTripCanonicalOrder() {
        val parsed = AlarmTimes.parseDays(listOf("FRI", "mon", "Wed", "mon"))
        assertEquals(setOf(Calendar.MONDAY, Calendar.WEDNESDAY, Calendar.FRIDAY), parsed)
        assertEquals(listOf("mon", "wed", "fri"), AlarmTimes.dayNames(parsed))
        assertEquals(emptySet<Int>(), AlarmTimes.parseDays(emptyList()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseDaysRejectsUnknownDay() {
        AlarmTimes.parseDays(listOf("mon", "funday"))
    }

    @Test fun nextOccurrenceRollsOverSameDayAndWeekdays() {
        // Wednesday 2026-06-10 08:00 UTC
        val now = instant(utc, 2026, 6, 10, 8, 0)

        // Later same day
        assertEquals(
            instant(utc, 2026, 6, 10, 9, 30),
            AlarmTimes.nextOccurrence(9, 30, emptySet(), now, utc),
        )
        // Exact match rolls to next day
        assertEquals(
            instant(utc, 2026, 6, 11, 8, 0),
            AlarmTimes.nextOccurrence(8, 0, emptySet(), now, utc),
        )
        // Earlier same day rolls to next day
        assertEquals(
            instant(utc, 2026, 6, 11, 7, 0),
            AlarmTimes.nextOccurrence(7, 0, emptySet(), now, utc),
        )
        // Weekday wrap: only Mondays -> 2026-06-15
        assertEquals(
            instant(utc, 2026, 6, 15, 7, 30),
            AlarmTimes.nextOccurrence(7, 30, setOf(Calendar.MONDAY), now, utc),
        )
    }

    @Test fun nextOccurrencePreservesWallClockAcrossDstTransitions() {
        // Europe/Madrid springs forward on 2026-03-29 (02:00 -> 03:00 CET->CEST)
        val beforeSpring = instant(madrid, 2026, 3, 28, 10, 0)
        val springAlarm = AlarmTimes.nextOccurrence(7, 0, emptySet(), beforeSpring, madrid)
        val springCal = Calendar.getInstance(madrid).apply { timeInMillis = springAlarm }
        assertEquals(2026, springCal.get(Calendar.YEAR))
        assertEquals(Calendar.MARCH, springCal.get(Calendar.MONTH))
        assertEquals(29, springCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(7, springCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, springCal.get(Calendar.MINUTE))
        // 20 hours instead of 21 because the night lost an hour
        assertEquals(20 * 3_600_000L, springAlarm - beforeSpring)

        // Europe/Madrid falls back on 2026-10-25 (03:00 -> 02:00 CEST->CET)
        val beforeFall = instant(madrid, 2026, 10, 24, 10, 0)
        val fallAlarm = AlarmTimes.nextOccurrence(7, 0, emptySet(), beforeFall, madrid)
        val fallCal = Calendar.getInstance(madrid).apply { timeInMillis = fallAlarm }
        assertEquals(25, fallCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(7, fallCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, fallCal.get(Calendar.MINUTE))
        // 22 hours instead of 21 because the night gained an hour
        assertEquals(22 * 3_600_000L, fallAlarm - beforeFall)
    }

    @Test fun dueStatusRespectsMissedWindow() {
        val target = 1_000_000L
        assertEquals(AlarmTimes.Due.WAIT, AlarmTimes.dueStatus(target, target, target - 1))
        assertEquals(AlarmTimes.Due.RING, AlarmTimes.dueStatus(target, target, target))
        assertEquals(AlarmTimes.Due.RING, AlarmTimes.dueStatus(target, target, target + 5 * 60_000L))
        assertEquals(AlarmTimes.Due.RING, AlarmTimes.dueStatus(target, target, target + AlarmTimes.MISSED_WINDOW_MS))
        assertEquals(AlarmTimes.Due.MISSED, AlarmTimes.dueStatus(target, target, target + AlarmTimes.MISSED_WINDOW_MS + 1))

        // If meantMs is still in the future (clock jumped backward), keep waiting.
        assertEquals(AlarmTimes.Due.WAIT, AlarmTimes.dueStatus(target - 60_000L, target + 60_000L, target))
    }

    @Test fun sunriseProgressInterpolatesAcross20MinuteWindow() {
        val now = 10_000_000L
        val nonSunrise = Alarm("a", "Regular", 7, 0, emptySet(), now + 5 * 60_000L, sunrise = false)
        val sunriseTimer = Alarm("t", "Timer", null, 0, emptySet(), now + 5 * 60_000L, sunrise = true)
        assertEquals(0f, AlarmTimes.sunriseProgress(emptyList(), now), 0.0001f)
        assertEquals(0f, AlarmTimes.sunriseProgress(listOf(nonSunrise, sunriseTimer), now), 0.0001f)

        val far = Alarm("f", "Far", 7, 0, emptySet(), now + 25 * 60_000L, sunrise = true)
        assertEquals(0f, AlarmTimes.sunriseProgress(listOf(far), now), 0.0001f)

        val start = Alarm("s", "Start", 7, 0, emptySet(), now + 20 * 60_000L, sunrise = true)
        assertEquals(0f, AlarmTimes.sunriseProgress(listOf(start), now), 0.0001f)

        val mid = Alarm("m", "Mid", 7, 0, emptySet(), now + 10 * 60_000L, sunrise = true)
        assertEquals(0.5f, AlarmTimes.sunriseProgress(listOf(far, mid), now), 0.0001f)

        val due = Alarm("d", "Due", 7, 0, emptySet(), now, sunrise = true)
        assertEquals(1f, AlarmTimes.sunriseProgress(listOf(mid, due), now), 0.0001f)

        val past = Alarm("p", "Past", 7, 0, emptySet(), now - 1_000L, sunrise = true)
        assertEquals(0f, AlarmTimes.sunriseProgress(listOf(past), now), 0.0001f)
        assertEquals(0.5f, AlarmTimes.sunriseProgress(listOf(past, mid), now), 0.0001f)
    }

    @Test fun alarmJsonRoundTripPreservesSunriseAndTimerFlag() {
        val alarm = Alarm("id-1", "Wake up", 7, 30, setOf(Calendar.MONDAY, Calendar.FRIDAY), 5_000_000L, zone = "UTC", sunrise = true)
        val restored = Alarm.fromJson(alarm.toJson())
        assertEquals(alarm, restored)
        assertFalse(restored.isTimer)
        assertTrue(restored.sunrise)
        val desc = restored.describe(4_990_000L)
        assertEquals("07:30", desc.getString("time"))
        assertEquals(10L, desc.getLong("rings_in_s"))
        assertTrue(desc.getBoolean("sunrise"))

        val timer = Alarm("id-2", "Tea", null, 0, emptySet(), 6_000_000L, elapsedAt = 9_000L, boot = 3)
        val restoredTimer = Alarm.fromJson(timer.toJson())
        assertEquals(timer, restoredTimer)
        assertTrue(restoredTimer.isTimer)
        assertTrue(restoredTimer.enabled)
        assertEquals("timer", restoredTimer.describe(5_990_000L).getString("kind"))
        assertTrue(restoredTimer.describe(5_990_000L).getBoolean("enabled"))
    }

    @Test fun disabledAlarmsExcludedFromSunriseAndRoundTripInJson() {
        val now = 10_000_000L
        val disabled = Alarm(
            id = "dis-1",
            label = "Off sunrise",
            hour = 7,
            minute = 0,
            days = setOf(Calendar.MONDAY),
            at = now + 5 * 60_000L,
            sunrise = true,
            enabled = false,
        )
        assertEquals(0f, AlarmTimes.sunriseProgress(listOf(disabled), now), 0.0001f)

        val restored = Alarm.fromJson(disabled.toJson())
        assertEquals(disabled, restored)
        assertFalse(restored.enabled)
        assertFalse(restored.describe(now).getBoolean("enabled"))

        // Backward compatibility: legacy JSON without "enabled" defaults to true
        val legacyJson = disabled.toJson().apply { remove("enabled") }
        assertTrue(Alarm.fromJson(legacyJson).enabled)
    }
}
